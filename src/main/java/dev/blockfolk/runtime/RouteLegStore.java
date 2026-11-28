package dev.blockfolk.runtime;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.LongSupplier;

import dev.blockfolk.model.RoutePoint;

/**
 * Remembers which legs between route points a navigator could or could not
 * walk. NPCs record legs they walk or fail at runtime, and the route editor's
 * probe checks every leg while the editor shard is held. Results expire, so a
 * leg that was blocked by a closed door or a builder gets tried again, and all
 * results of a route are dropped when its points move.
 */
public final class RouteLegStore {

    /** How long a result stays valid before the leg counts as unknown again. */
    static final long RESULT_LIFETIME_MILLIS = 10L * 60L * 1000L;

    public enum Reach {
        REACHABLE, BLOCKED, UNKNOWN
    }

    private record Leg(int fromX, int fromY, int fromZ, int toX, int toY, int toZ) {
        static Leg of(RoutePoint from, RoutePoint to) {
            return new Leg(from.x(), from.y(), from.z(), to.x(), to.y(), to.z());
        }
    }

    private record Result(boolean reachable, long recordedAt) {
    }

    private static final class RouteEntry {
        private final List<RoutePoint> shape;
        private final Map<Leg, Result> results = new HashMap<>();

        private RouteEntry(List<RoutePoint> shape) {
            this.shape = shape;
        }
    }

    private final Map<String, RouteEntry> routes = new HashMap<>();
    private final LongSupplier clock;

    public RouteLegStore() {
        this(System::currentTimeMillis);
    }

    RouteLegStore(LongSupplier clock) {
        this.clock = clock;
    }

    public void record(String routeKey, List<RoutePoint> points, RoutePoint from, RoutePoint to, boolean reachable) {
        entry(routeKey, points, true).results.put(Leg.of(from, to), new Result(reachable, clock.getAsLong()));
    }

    public Reach status(String routeKey, List<RoutePoint> points, RoutePoint from, RoutePoint to) {
        RouteEntry entry = entry(routeKey, points, false);
        Result result = entry == null ? null : entry.results.get(Leg.of(from, to));
        if (result == null || clock.getAsLong() - result.recordedAt() > RESULT_LIFETIME_MILLIS)
            return Reach.UNKNOWN;
        return result.reachable() ? Reach.REACHABLE : Reach.BLOCKED;
    }

    public boolean isBlocked(String routeKey, List<RoutePoint> points, RoutePoint from, RoutePoint to) {
        return status(routeKey, points, from, to) == Reach.BLOCKED;
    }

    /** Milliseconds since this leg was last checked, or -1 if never/expired. */
    public long age(String routeKey, List<RoutePoint> points, RoutePoint from, RoutePoint to) {
        RouteEntry entry = entry(routeKey, points, false);
        Result result = entry == null ? null : entry.results.get(Leg.of(from, to));
        if (result == null)
            return -1;
        long age = clock.getAsLong() - result.recordedAt();
        return age > RESULT_LIFETIME_MILLIS ? -1 : age;
    }

    public void forget(String routeKey) {
        routes.remove(routeKey);
    }

    private RouteEntry entry(String routeKey, List<RoutePoint> points, boolean create) {
        RouteEntry entry = routes.get(routeKey);
        if (entry != null && !sameShape(entry.shape, points)) {
            routes.remove(routeKey);
            entry = null;
        }
        if (entry == null && create) {
            entry = new RouteEntry(points.stream().map(point -> point.withActions(List.of())).toList());
            routes.put(routeKey, entry);
        }
        return entry;
    }

    /** Waypoint actions do not affect walking, so only block positions count. */
    private static boolean sameShape(List<RoutePoint> stored, List<RoutePoint> current) {
        if (stored.size() != current.size())
            return false;
        for (int index = 0; index < stored.size(); index++) {
            if (!stored.get(index).isSameBlock(current.get(index)))
                return false;
        }
        return true;
    }
}
