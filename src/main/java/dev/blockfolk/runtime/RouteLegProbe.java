package dev.blockfolk.runtime;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Pig;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import dev.blockfolk.model.NpcRoute;
import dev.blockfolk.model.RouteLayout;
import dev.blockfolk.model.RoutePoint;

/**
 * Checks whether the legs of routes being edited can be walked, so the editor
 * preview can mark unreachable legs before any NPC tries them. One hidden
 * navigator visits the start of a leg, lands, and asks the pathfinder for a
 * full path to the leg's end; legs are checked one at a time, in both
 * directions, and rechecked every few seconds while the editor shard is held.
 */
public final class RouteLegProbe {

    /** A navigator needs ground under it before Minecraft plans a path. */
    private static final int MIN_LANDING_TICKS = 2;
    private static final int LANDING_TIMEOUT_TICKS = 20;
    private static final long RECHECK_MILLIS = 4000L;
    private static final int IDLE_TICKS_BEFORE_REMOVAL = 40;

    private record Leg(NpcRoute route, List<RoutePoint> sourcePoints, RoutePoint from, RoutePoint to) {
    }

    private final JavaPlugin plugin;
    private final NativeNpcNavigationService navigationService;
    private final RouteLegStore store;
    private List<NpcRoute> watched = List.of();
    private BukkitTask task;
    private Pig probe;
    private Leg pending;
    private int waitedTicks;
    private int idleTicks;
    private int cursor;

    public RouteLegProbe(JavaPlugin plugin, NativeNpcNavigationService navigationService, RouteLegStore store) {
        this.plugin = plugin;
        this.navigationService = navigationService;
        this.store = store;
    }

    public void start() {
        stop();
        task = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 1L, 1L);
    }

    public void stop() {
        if (task != null) {
            task.cancel();
            task = null;
        }
        watched = List.of();
        pending = null;
        removeProbe();
    }

    /**
     * The routes whose legs should be checked now; an empty set pauses the probe.
     */
    public void watch(Collection<NpcRoute> routes) {
        watched = List.copyOf(routes);
    }

    private void tick() {
        if (watched.isEmpty()) {
            pending = null;
            if (probe != null && ++idleTicks >= IDLE_TICKS_BEFORE_REMOVAL)
                removeProbe();
            return;
        }
        idleTicks = 0;
        if (pending != null)
            continueLeg();
        else
            startNextLeg();
    }

    private void startNextLeg() {
        List<Leg> legs = legs();
        for (int offset = 0; offset < legs.size(); offset++) {
            int index = (cursor + offset) % legs.size();
            Leg leg = legs.get(index);
            long age = store.age(leg.route().getKey(), leg.sourcePoints(), leg.from(), leg.to());
            if (age >= 0 && age < RECHECK_MILLIS)
                continue;
            Location start = leg.from().toWalkingLocation();
            if (start == null || !loadedBetween(start, leg.to()))
                continue;
            cursor = index + 1;
            if (!placeProbe(start))
                return;
            pending = leg;
            waitedTicks = 0;
            return;
        }
    }

    private void continueLeg() {
        Leg leg = pending;
        if (probe == null || !probe.isValid() || !watched.contains(leg.route())
                || !leg.route().getPoints().equals(leg.sourcePoints())) {
            pending = null;
            return;
        }
        waitedTicks++;
        boolean landed = probe.isOnGround() || probe.isInWater() || probe.isInLava();
        if (waitedTicks >= MIN_LANDING_TICKS && landed) {
            Location target = leg.to().toWalkingLocation();
            if (target != null && target.getWorld() == probe.getWorld()) {
                store.record(leg.route().getKey(), leg.sourcePoints(), leg.from(), leg.to(),
                        navigationService.canReach(probe, target));
            }
            pending = null;
        } else if (waitedTicks > LANDING_TIMEOUT_TICKS) {
            // The point has nothing to stand on; leave the leg unknown.
            pending = null;
        }
    }

    private List<Leg> legs() {
        List<Leg> legs = new ArrayList<>();
        for (NpcRoute route : watched) {
            List<RoutePoint> source = route.getPoints();
            // Zones have no legs; NPCs wander anywhere inside the outline.
            if (route.isZone() || source.size() < 2)
                continue;
            RouteLayout layout = route.layout();
            List<RoutePoint> points = layout.points();
            for (int index = 0; index + 1 < points.size(); index++) {
                legs.add(new Leg(route, source, points.get(index), points.get(index + 1)));
                legs.add(new Leg(route, source, points.get(index + 1), points.get(index)));
            }
            if (layout.loops()) {
                legs.add(new Leg(route, source, points.getLast(), points.getFirst()));
                legs.add(new Leg(route, source, points.getFirst(), points.getLast()));
            }
        }
        return legs;
    }

    private boolean placeProbe(Location start) {
        if (probe != null && probe.isValid() && probe.getWorld() == start.getWorld()) {
            probe.getPathfinder().stopPathfinding();
            probe.setVelocity(new org.bukkit.util.Vector());
            return probe.teleport(start);
        }
        removeProbe();
        try {
            probe = navigationService.spawnProbe(start);
            return true;
        } catch (RuntimeException exception) {
            plugin.getLogger()
                    .warning("Could not create the route editor's reachability probe: " + exception.getMessage());
            probe = null;
            return false;
        }
    }

    private void removeProbe() {
        if (probe != null) {
            probe.remove();
            probe = null;
        }
        idleTicks = 0;
    }

    /**
     * Minecraft cannot plan through unloaded chunks and would report a false
     * "unreachable", so only check legs whose whole straight line is loaded.
     */
    private static boolean loadedBetween(Location start, RoutePoint end) {
        World world = start.getWorld();
        double dx = end.x() + 0.5 - start.getX();
        double dz = end.z() + 0.5 - start.getZ();
        int samples = Math.max(1, (int) Math.ceil(Math.sqrt(dx * dx + dz * dz) / 8.0));
        for (int sample = 0; sample <= samples; sample++) {
            double x = start.getX() + dx * sample / samples;
            double z = start.getZ() + dz * sample / samples;
            if (!world.isChunkLoaded((int) Math.floor(x) >> 4, (int) Math.floor(z) >> 4))
                return false;
        }
        return true;
    }
}
