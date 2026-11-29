package dev.blockfolk.runtime;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Tag;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import dev.blockfolk.model.MovementProfile;
import dev.blockfolk.model.NpcDefinition;
import dev.blockfolk.model.NpcInstance;
import dev.blockfolk.model.NpcRoute;
import dev.blockfolk.model.RouteLayout;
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
    }

    public void resetProgress(NpcInstance instance) {
        progressByInstance.remove(instance.getId());
        wanderByInstance.remove(instance.getId());
        instanceRegistry.stopNavigating(instance);
    }

    private void tick() {
        Set<UUID> activeInstances = new HashSet<>();
        for (NpcInstance instance : instanceRegistry.findActive()) {
            activeInstances.add(instance.getId());
            move(instance);
        }
        progressByInstance.keySet().retainAll(activeInstances);
        wanderByInstance.keySet().retainAll(activeInstances);
    }

    private void move(NpcInstance instance) {
        if (instanceRegistry.isRiding(instance)) {
            // The vehicle carries the NPC. Progress is reset when the ride
            // ends, so the route resumes from the nearest waypoint there.
            return;
        }
        if (combatService.isEngaged(instance) || behaviourService.isFollowing(instance)
                || behaviourService.isMovingTo(instance) || behaviourService.isRunningWaypointActions(instance)
                || behaviourService.isInScene(instance) || behaviourService.isBooked(instance)) {
            // Another runtime activity temporarily owns navigation. Keep the
            // route target so the NPC resumes toward the same next waypoint.
            return;
        }
        if (behaviourService.isNavigationPaused(instance)) {
            // STOP_NAVIGATION is temporary state, not a disabled route. In
            // particular, a waypoint's stop/wait/start sequence has already
            // advanced targetIndex, and removing progress here would select
            // the waypoint just reached again when navigation resumes.
            return;
        }
        NpcDefinition definition = definitionRepository.find(instance.getDefinitionKey()).orElse(null);
        if (definition == null) {
            stop(instance);
            return;
        }
        MovementProfile movement = behaviourService.movementFor(instance, definition);
        if (!movement.enabled()) {
            stop(instance);
            return;
        }
        NpcRoute route = routeRepository.find(movement.routeKey()).orElse(null);
        if (route == null || !route.isUsableBy(definition.getKey()) || route.getPoints().isEmpty()) {
            stop(instance);
            return;
        }
        Location current = instance.getLocation();
        if (current.getWorld() == null
                || !route.getPoints().getFirst().worldName().equals(current.getWorld().getName())) {
            stop(instance);
            return;
        }
        if (route.isZone()) {
            progressByInstance.remove(instance.getId());
            wander(instance, route, movement, current);
            return;
        }
        wanderByInstance.remove(instance.getId());

        RouteProgress progress = progressByInstance.get(instance.getId());
        List<RoutePoint> sourcePoints = route.getPoints();
        RouteLayout layout = route.layout();
        if (progress == null || !progress.matches(route.getKey(), sourcePoints)) {
            progress = new RouteProgress(route.getKey(), sourcePoints, layout, instance.getLocation());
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
            stop(instance);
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
            behaviourService.triggerWaypointActions(targetPoint.actions(), instance);
        } else if (status == NativeNpcNavigationService.NavigationStatus.STALLED) {
            instanceRegistry.stopNavigating(instance);
            // A failure right at the leg's start is the leg itself; one further
            // along may be a passing obstacle, except on a loop's closing leg,
            // where the NPC gives up on looping either way.
            if (legStart != null && (progress.onClosingLeg() || legStart.distanceSquared(current) <= 4.0))
                legStore.record(route.getKey(), sourcePoints, legStart, targetPoint, false);
            progress.stalled(instance.getLocation());
        }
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
            spot = wander.chooseTarget(shape, current.getX(), current.getBlockY(), current.getZ(),
                    (x, z, minFeetY, maxFeetY, preferredFeetY) -> feetY(world, x, z, minFeetY, maxFeetY,
                            preferredFeetY));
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
     * The spot in the column an NPC can stand on (a solid, harmless floor with
     * two free blocks above) closest to {@code preferredFeetY}. Zones prefer
     * their lowest height, so ground floors and streets win over roofs; steps
     * toward a zone prefer the NPC's own height. Unloaded chunks yield nothing.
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

    private void stop(NpcInstance instance) {
        // A Turn Around without an active route has nothing to reverse.
        behaviourService.consumeRouteReverse(instance);
        boolean hadRoute = progressByInstance.remove(instance.getId()) != null;
        if (wanderByInstance.remove(instance.getId()) != null || hadRoute) {
            instanceRegistry.stopNavigating(instance);
        }
    }

}
