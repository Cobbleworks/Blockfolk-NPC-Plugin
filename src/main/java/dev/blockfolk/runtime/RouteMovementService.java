package dev.blockfolk.runtime;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.BooleanSupplier;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Tag;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import dev.blockfolk.model.BehaviourAction;
import dev.blockfolk.model.BehaviourActionType;
import dev.blockfolk.model.MovementProfile;
import dev.blockfolk.model.NpcDefinition;
import dev.blockfolk.model.NpcInstance;
import dev.blockfolk.model.NpcRoute;
import dev.blockfolk.model.RouteLayout;
import dev.blockfolk.model.RouteMode;
import dev.blockfolk.model.RoutePoint;
import dev.blockfolk.model.ZoneShape;
import dev.blockfolk.repository.NpcDefinitionRepository;
import dev.blockfolk.repository.RouteRepository;

public final class RouteMovementService {

    private final JavaPlugin plugin;
    private final NpcDefinitionRepository definitionRepository;
    private final RouteRepository routeRepository;
    private final NpcInstanceRegistry instanceRegistry;
    private final NpcCombatService combatService;
    private final NpcBehaviourService behaviourService;
    private final RouteLegStore legStore;
    private final Map<UUID, RouteProgress> progressByInstance = new HashMap<>();
    private final Map<UUID, ZoneWander> wanderByInstance = new HashMap<>();
    private final Map<UUID, SceneWalk> sceneWalks = new HashMap<>();
    private BukkitTask task;

    public RouteMovementService(JavaPlugin plugin, NpcDefinitionRepository definitionRepository,
            RouteRepository routeRepository, NpcInstanceRegistry instanceRegistry, NpcCombatService combatService,
            NpcBehaviourService behaviourService, RouteLegStore legStore) {
        this.plugin = plugin;
        this.definitionRepository = definitionRepository;
        this.routeRepository = routeRepository;
        this.instanceRegistry = instanceRegistry;
        this.combatService = combatService;
        this.behaviourService = behaviourService;
        this.legStore = legStore;
    }

    public void start() {
        stop();
        task = org.bukkit.Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 1L, 1L);
    }

    public void stop() {
        if (task != null) {
            task.cancel();
            task = null;
        }
        progressByInstance.clear();
        wanderByInstance.clear();
        sceneWalks.clear();
    }

    public void resetProgress(NpcInstance instance) {
        progressByInstance.remove(instance.getId());
        wanderByInstance.remove(instance.getId());
        instanceRegistry.stopNavigating(instance);
    }

    /**
     * A scene walks a route once, holding its row until the walk ends, when the
     * route is Once or There and back, or an Auto route with one unambiguous
     * stopping waypoint. Other routes are only assigned.
     */
    boolean walkSceneRoute(NpcInstance instance, String routeKey, BooleanSupplier alive, Runnable continuation) {
        if (routeKey == null || sceneWalks.containsKey(instance.getId()))
            return false;
        NpcRoute route = routeRepository.find(routeKey).orElse(null);
        if (route == null || route.isZone() || !route.isUsableBy(instance.getDefinitionKey()))
            return false;
        List<RoutePoint> points = route.getPoints();
        if (points.isEmpty())
            return false;
        RouteLayout layout = route.layout();
        if (!layout.directional()) {
            if (layout.mode() != RouteMode.AUTO)
                return false;
            long pauses = points.stream().flatMap(point -> point.actions().stream())
                    .filter(action -> action.type() == BehaviourActionType.STOP_NAVIGATION).limit(2).count();
            if (pauses != 1)
                return false;
        }
        Location start = instanceRegistry.currentLocation(instance);
        RouteProgress progress = new RouteProgress(route.getKey(), points, layout, start);
        // Starting on the stop sets off from it, so A-B with the stop on A walks
        // there and back instead of ending on the spot.
        progress.departFrom(start);
        sceneWalks.put(instance.getId(),
                new SceneWalk(route.getKey(), progress, points.size() * 2 + 2, alive, continuation));
        return true;
    }

    void cancelSceneWalk(NpcInstance instance) {
        SceneWalk walk = sceneWalks.get(instance.getId());
        if (walk != null)
            finishSceneWalk(instance, walk);
    }

    private void finishSceneWalk(NpcInstance instance, SceneWalk walk) {
        if (sceneWalks.remove(instance.getId(), walk)) {
            behaviourService.consumeRouteReverse(instance);
            walk.continuation.run();
        }
    }

    private void tick() {
        Set<UUID> activeInstances = new HashSet<>();
        for (NpcInstance instance : instanceRegistry.findActive()) {
            activeInstances.add(instance.getId());
            move(instance);
        }
        // Kept while the NPC's chunk is unloaded: it heads on to the same waypoint
        // afterwards, and a finished Once or There and back walk stays finished.
        progressByInstance.keySet().removeIf(id -> !activeInstances.contains(id) && instanceRegistry.findById(id)
                .filter(instance -> !instance.isAwaitingRespawn()).isEmpty());
        wanderByInstance.keySet().retainAll(activeInstances);
    }

    private void move(NpcInstance instance) {
        SceneWalk walk = sceneWalks.get(instance.getId());
        if (walk != null && !walk.alive.getAsBoolean()) {
            stop(instance, walk);
            return;
        }
        if (instanceRegistry.isRiding(instance)) {
            // The vehicle carries the NPC. Progress is reset when the ride
            // ends, so the route resumes from the nearest waypoint there.
            return;
        }
        if (combatService.isEngaged(instance) || behaviourService.isFollowing(instance)
                || behaviourService.isMovingTo(instance) || behaviourService.isBooked(instance)
                || (walk == null
                        ? behaviourService.isRunningWaypointActions(instance) || behaviourService.isInScene(instance)
                        : walk.runningWaypointActions)) {
            // Another runtime activity temporarily owns navigation. Keep the
            // route target so the NPC resumes toward the same next waypoint.
            return;
        }
        if (walk == null
                ? behaviourService.isNavigationPaused(instance)
                : behaviourService.isExternalNavigationPaused(instance)) {
            // STOP_NAVIGATION is temporary state, not a disabled route. In
            // particular, a waypoint's stop/wait/start sequence has already
            // advanced targetIndex, and removing progress here would select
            // the waypoint just reached again when navigation resumes.
            return;
        }
        NpcDefinition definition = definitionRepository.find(instance.getDefinitionKey()).orElse(null);
        if (definition == null) {
            stop(instance, walk);
            return;
        }
        MovementProfile movement = walk == null
                ? behaviourService.movementFor(instance, definition)
                : MovementProfile.routing(walk.routeKey, behaviourService.walkingSpeedFor(instance, definition));
        if (!movement.enabled()) {
            stop(instance, walk);
            return;
        }
        NpcRoute route = routeRepository.find(movement.routeKey()).orElse(null);
        if (route == null || !route.isUsableBy(definition.getKey())) {
            stop(instance, walk);
            return;
        }
        List<RoutePoint> sourcePoints = route.getPoints();
        Location current = instance.getLocation();
        if (sourcePoints.isEmpty() || current.getWorld() == null
                || !sourcePoints.getFirst().worldName().equals(current.getWorld().getName())) {
            stop(instance, walk);
            return;
        }
        if (walk != null && (route.isZone() || !walk.progress.matches(route.getKey(), sourcePoints, route.layout()))) {
            stop(instance, walk);
            return;
        }
        // Set Route or Resume Route since the last tick: a fresh or finished walk
        // sets off from where the NPC stands.
        boolean startRequested = walk == null && behaviourService.consumeRouteStart(instance);
        if (route.isZone()) {
            progressByInstance.remove(instance.getId());
            wander(instance, route, movement, current);
            return;
        }
        if (walk == null)
            wanderByInstance.remove(instance.getId());

        RouteProgress progress = walk == null ? progressByInstance.get(instance.getId()) : walk.progress;
        RouteLayout layout = route.layout();
        if (walk == null && (progress == null || !progress.matches(route.getKey(), sourcePoints, layout)
                || startRequested && progress.finished())) {
            progress = new RouteProgress(route.getKey(), sourcePoints, layout, current);
            // An NPC spawning onto an Auto route keeps arriving at the point it
            // stands on, as it always did; walks that were started, and
            // directional routes, set off from it instead.
            if (startRequested || layout.directional())
                progress.departFrom(current);
            progressByInstance.put(instance.getId(), progress);
        }
        if (layout.loops()) {
            RoutePoint first = layout.points().getFirst();
            RoutePoint last = layout.points().getLast();
            progress.setClosingLegBlocked(legStore.isBlocked(route.getKey(), sourcePoints, last, first)
                    || legStore.isBlocked(route.getKey(), sourcePoints, first, last));
        }
        if (behaviourService.consumeRouteReverse(instance)) {
            instanceRegistry.stopNavigating(instance);
            progress.reverse(instance.getLocation());
        }
        if (progress.finished()) {
            // A Once or There and back walk is done: stand still until the route
            // is started again or turned around.
            if (walk != null)
                finishSceneWalk(instance, walk);
            return;
        }

        if (!progress.ready(instance.getLocation())) {
            return;
        }
        RoutePoint targetPoint = progress.targetPoint();
        if (progress.targetHandled()) {
            // A one-point route has no different next index. Keep its action
            // from firing every tick while the NPC remains on the point, but
            // allow the route to bring the NPC back after it is displaced.
            if (targetPoint.distanceSquared(current) <= 1.0) {
                return;
            }
            progress.setTargetPending();
        }
        Location target = targetPoint.toWalkingLocation();
        if (target == null || !current.getWorld().equals(target.getWorld())) {
            stop(instance, walk);
            return;
        }

        NativeNpcNavigationService.NavigationStatus status = instanceRegistry.navigate(instance, target,
                movement.walkingSpeed());
        RoutePoint legStart = progress.legStart();
        if (status == NativeNpcNavigationService.NavigationStatus.ARRIVED) {
            instanceRegistry.stopNavigating(instance);
            if (legStart != null)
                legStore.record(route.getKey(), sourcePoints, legStart, targetPoint, true);
            progress.arrived();
            if (walk == null)
                behaviourService.triggerWaypointActions(targetPoint.actions(), instance);
            else
                runSceneWaypoint(instance, definition, walk, targetPoint);
        } else if (status == NativeNpcNavigationService.NavigationStatus.STALLED) {
            instanceRegistry.stopNavigating(instance);
            // A failure right at the leg's start is the leg itself; one further
            // along may be a passing obstacle, except on a loop's closing leg,
            // where the NPC gives up on looping either way.
            if (legStart != null && (progress.onClosingLeg() || legStart.distanceSquared(current) <= 4.0))
                legStore.record(route.getKey(), sourcePoints, legStart, targetPoint, false);
            if (walk != null && !progress.onClosingLeg())
                finishSceneWalk(instance, walk);
            else
                progress.stalled(instance.getLocation());
        }
    }

    private void runSceneWaypoint(NpcInstance instance, NpcDefinition definition, SceneWalk walk, RoutePoint point) {
        // A directional walk ends by itself; on an Auto route the Pause Route
        // marks the end. Either way, nothing may pause the scene's walk.
        boolean directional = walk.progress.directional();
        boolean atStop = !directional && RouteLayout.hasPause(point);
        List<BehaviourAction> actions = point.actions();
        if (atStop || directional)
            actions = actions.stream().filter(action -> action.type() != BehaviourActionType.STOP_NAVIGATION).toList();
        walk.runningWaypointActions = true;
        behaviourService.runSceneWaypointActions(actions, instance, definition,
                () -> sceneWalks.get(instance.getId()) == walk && walk.alive.getAsBoolean(), () -> {
                    walk.runningWaypointActions = false;
                    // A normal route can turn back once before reaching the stop.
                    // Waypoint actions can also send it in circles.
                    if (atStop || walk.progress.finished() || --walk.remainingArrivals == 0)
                        finishSceneWalk(instance, walk);
                });
    }

    private void wander(NpcInstance instance, NpcRoute route, MovementProfile movement, Location current) {
        ZoneShape shape = route.zoneShape();
        if (shape == null) {
            // Fewer than three corners enclose nothing to wander in yet.
            stop(instance);
            return;
        }
        List<RoutePoint> corners = route.getPoints();
        ZoneWander wander = wanderByInstance.get(instance.getId());
        if (wander == null || !wander.matches(route.getKey(), corners)) {
            instanceRegistry.stopNavigating(instance);
            wander = new ZoneWander(route.getKey(), corners, ThreadLocalRandom.current());
            wanderByInstance.put(instance.getId(), wander);
        }
        if (behaviourService.consumeRouteReverse(instance)) {
            instanceRegistry.stopNavigating(instance);
            wander.retarget();
        }
        if (!wander.ready())
            return;
        World world = current.getWorld();
        ZoneWander.Spot spot = wander.target();
        if (spot == null) {
            spot = wander.chooseTarget(shape, current.getX(), current.getBlockY(), current.getBlockZ(), (x, z, minFeetY,
                    maxFeetY, preferredFeetY) -> feetY(world, x, z, minFeetY, maxFeetY, preferredFeetY));
            if (spot == null)
                return;
        }
        Location target = new Location(world, spot.x() + 0.5, spot.y(), spot.z() + 0.5);
        NativeNpcNavigationService.NavigationStatus status = instanceRegistry.navigate(instance, target,
                movement.walkingSpeed());
        if (status == NativeNpcNavigationService.NavigationStatus.ARRIVED) {
            instanceRegistry.stopNavigating(instance);
            wander.arrived();
        } else if (status == NativeNpcNavigationService.NavigationStatus.STALLED) {
            instanceRegistry.stopNavigating(instance);
            wander.stalled();
        }
    }

    /**
     * The spot in the column an NPC can stand on (a solid, harmless floor with two
     * free blocks above) closest to {@code preferredFeetY}. Zones prefer their
     * lowest height, so ground floors and streets win over roofs; steps toward a
     * zone prefer the NPC's own height. Unloaded chunks yield nothing.
     */
    private static OptionalInt feetY(World world, int x, int z, int minFeetY, int maxFeetY, int preferredFeetY) {
        if (world == null || !world.isChunkLoaded(x >> 4, z >> 4))
            return OptionalInt.empty();
        int low = Math.max(minFeetY, world.getMinHeight() + 1);
        int high = Math.min(maxFeetY, world.getMaxHeight() - 2);
        int preferred = Math.max(low, Math.min(high, preferredFeetY));
        for (int offset = 0; offset <= high - low; offset++) {
            int below = preferred - offset, above = preferred + offset;
            if (below >= low && canStand(world, x, below, z))
                return OptionalInt.of(below);
            if (offset > 0 && above <= high && canStand(world, x, above, z))
                return OptionalInt.of(above);
        }
        return OptionalInt.empty();
    }

    private static boolean canStand(World world, int x, int feet, int z) {
        return standable(world.getBlockAt(x, feet - 1, z).getType()) && free(world.getBlockAt(x, feet, z))
                && free(world.getBlockAt(x, feet + 1, z));
    }

    private static boolean standable(Material floor) {
        return floor.isSolid() && floor != Material.MAGMA_BLOCK && floor != Material.CACTUS
                && floor != Material.CAMPFIRE && floor != Material.SOUL_CAMPFIRE && !Tag.FENCES.isTagged(floor)
                && !Tag.WALLS.isTagged(floor) && !Tag.FENCE_GATES.isTagged(floor);
    }

    private static boolean free(Block block) {
        return block.isPassable() && !block.isLiquid() && block.getType() != Material.FIRE
                && block.getType() != Material.SOUL_FIRE && block.getType() != Material.COBWEB
                && block.getType() != Material.POWDER_SNOW;
    }

    private void stop(NpcInstance instance, SceneWalk walk) {
        if (walk != null) {
            instanceRegistry.stopNavigating(instance);
            finishSceneWalk(instance, walk);
        } else {
            stop(instance);
        }
    }

    private void stop(NpcInstance instance) {
        // A Turn Around without an active route has nothing to reverse.
        behaviourService.consumeRouteReverse(instance);
        boolean hadRoute = progressByInstance.remove(instance.getId()) != null;
        if (wanderByInstance.remove(instance.getId()) != null || hadRoute) {
            instanceRegistry.stopNavigating(instance);
        }
    }

    private static final class SceneWalk {
        private final String routeKey;
        private final RouteProgress progress;
        private final BooleanSupplier alive;
        private final Runnable continuation;
        private boolean runningWaypointActions;
        private int remainingArrivals;

        private SceneWalk(String routeKey, RouteProgress progress, int remainingArrivals, BooleanSupplier alive,
                Runnable continuation) {
            this.routeKey = routeKey;
            this.progress = progress;
            this.remainingArrivals = remainingArrivals;
            this.alive = alive;
            this.continuation = continuation;
        }
    }

}
