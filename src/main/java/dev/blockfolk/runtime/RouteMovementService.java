package dev.blockfolk.runtime;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.bukkit.Location;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import dev.blockfolk.model.MovementProfile;
import dev.blockfolk.model.NpcDefinition;
import dev.blockfolk.model.NpcInstance;
import dev.blockfolk.model.NpcRoute;
import dev.blockfolk.model.RouteLayout;
import dev.blockfolk.model.RoutePoint;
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
    }

    public void resetProgress(NpcInstance instance) {
        progressByInstance.remove(instance.getId());
        instanceRegistry.stopNavigating(instance);
    }

    private void tick() {
        Set<UUID> activeInstances = new HashSet<>();
        for (NpcInstance instance : instanceRegistry.findActive()) {
            activeInstances.add(instance.getId());
            move(instance);
        }
        progressByInstance.keySet().retainAll(activeInstances);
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
        if (route == null || !route.isOwnedBy(definition.getKey()) || route.getPoints().isEmpty()) {
            stop(instance);
            return;
        }
        Location current = instance.getLocation();
        if (current.getWorld() == null
                || !route.getPoints().getFirst().worldName().equals(current.getWorld().getName())) {
            stop(instance);
            return;
        }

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

    private void stop(NpcInstance instance) {
        // A Turn Around without an active route has nothing to reverse.
        behaviourService.consumeRouteReverse(instance);
        if (progressByInstance.remove(instance.getId()) != null) {
            instanceRegistry.stopNavigating(instance);
        }
    }

}
