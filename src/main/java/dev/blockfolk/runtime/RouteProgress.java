package dev.blockfolk.runtime;

import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.IntStream;

import org.bukkit.Location;

import dev.blockfolk.model.RouteLayout;
import dev.blockfolk.model.RoutePoint;

/**
 * Tracks an NPC's position on a route and decides where it walks next.
 *
 * <p>
 * An NPC joins at the nearest point and walks the {@link RouteLayout} order. At
 * an end of a loop it continues to the other end. At an end of a line, or of a
 * loop whose closing leg turned out to be unwalkable, it turns around and walks
 * the points back. Unreachable points are skipped in favour of the nearest one
 * still reachable.
 *
 * <p>
 * Directional routes (Once, There and back) may only turn as often as their mode
 * allows; at the next line end the walk is {@link #finished()} and the NPC
 * stands still until the route is started again or turned around.
 */
final class RouteProgress {

    private static final int RETRY_TICKS = 5 * 20;
    /** Closer than this to the last point reached, the NPC still stands on it. */
    private static final double AT_POINT_SQUARED = 1.5 * 1.5;

    private final String routeKey;
    private final List<RoutePoint> sourcePoints;
    private final RouteLayout layout;
    private final List<RoutePoint> points;
    private final Set<Integer> failedTargets = new HashSet<>();
    private int targetIndex;
    private int lastReachedIndex = -1;
    /** The point the current leg starts at, or -1 when joined from elsewhere. */
    private int legFromIndex = -1;
    private int direction;
    private int arrivalDirection;
    private int retryTicks;
    private boolean targetHandled;
    private boolean closingLegBlocked;
    /** Line-end turns left before a directional walk is done; -1 is unlimited. */
    private int turnsLeft;
    private boolean finished;

    RouteProgress(String routeKey, List<RoutePoint> sourcePoints, RouteLayout layout, Location start) {
        this.routeKey = routeKey;
        this.sourcePoints = List.copyOf(sourcePoints);
        this.layout = layout;
        this.points = layout.points();
        this.turnsLeft = layout.mode().turns();
        this.targetIndex = layout.entryIndex(start);
        this.direction = layout.entryDirection(targetIndex);
        this.arrivalDirection = direction;
    }

    /**
     * Whether this progress still describes the route: same key, points and the
     * same layout (a changed mode or direction starts over).
     */
    boolean matches(String candidateRouteKey, List<RoutePoint> candidatePoints, RouteLayout candidateLayout) {
        return routeKey.equals(candidateRouteKey) && sourcePoints.equals(candidatePoints)
                && layout.mode() == candidateLayout.mode() && layout.points().equals(candidateLayout.points());
    }

    /**
     * Sets off from the joining point when the NPC already stands on it: the
     * point counts as left, not reached, so its actions (a Pause Route at home,
     * say) do not run and the NPC heads on. One-point routes are left alone, as
     * their only point is also their goal.
     */
    void departFrom(Location current) {
        if (finished || lastReachedIndex >= 0 || points.size() < 2
                || points.get(targetIndex).distanceSquared(current) > AT_POINT_SQUARED)
            return;
        lastReachedIndex = targetIndex;
        arrivalDirection = direction;
        advanceFrom(targetIndex);
    }

    /** A directional walk that reached its last stop. */
    boolean finished() {
        return finished;
    }

    boolean directional() {
        return layout.directional();
    }

    RoutePoint targetPoint() {
        return points.get(targetIndex);
    }

    /**
     * Where the current leg started, or null when the NPC joined from elsewhere.
     */
    RoutePoint legStart() {
        return legFromIndex < 0 ? null : points.get(legFromIndex);
    }

    /** Whether the NPC is walking from one end of a loop to the other. */
    boolean onClosingLeg() {
        int last = points.size() - 1;
        return layout.loops() && points.size() >= 3 && legFromIndex >= 0
                && (legFromIndex == 0 && targetIndex == last || legFromIndex == last && targetIndex == 0);
    }

    /** A blocked closing leg makes the NPC treat the loop as a line. */
    void setClosingLegBlocked(boolean blocked) {
        closingLegBlocked = blocked;
    }

    boolean targetHandled() {
        return targetHandled;
    }

    void setTargetPending() {
        targetHandled = false;
    }

    boolean ready(Location current) {
        if (retryTicks == 0) {
            return true;
        }
        if (--retryTicks > 0) {
            return false;
        }
        failedTargets.clear();
        chooseNearest(current);
        return true;
    }

    void arrived() {
        lastReachedIndex = targetIndex;
        arrivalDirection = direction;
        failedTargets.clear();
        advanceFrom(lastReachedIndex);
    }

    /**
     * Turn Around: walk back the way the NPC came. Standing on the point it last
     * reached, it heads for the point before; part-way along a leg, it returns to
     * the point it left. Before any point was reached, only the direction flips.
     */
    void reverse(Location current) {
        failedTargets.clear();
        // Turning a finished walk around walks it back the other way.
        finished = false;
        if (lastReachedIndex < 0) {
            direction = -direction;
            return;
        }
        if (points.get(lastReachedIndex).distanceSquared(current) <= AT_POINT_SQUARED) {
            direction = -arrivalDirection;
            advanceFrom(lastReachedIndex);
        } else {
            direction = -direction;
            targetIndex = lastReachedIndex;
            legFromIndex = -1;
            targetHandled = false;
        }
    }

    void stalled(Location current) {
        if (onClosingLeg()) {
            // "No way through to the start, so walk the points back." The
            // caller records the blocked leg so later laps turn right away.
            closingLegBlocked = true;
            int end = legFromIndex;
            direction = -direction;
            advanceFrom(end);
            return;
        }
        failedTargets.add(targetIndex);
        if (!chooseNearest(current)) {
            // All alternatives failed. Wait before trying them again, so an
            // obstructed route cannot request a new path every server tick.
            retryTicks = RETRY_TICKS;
        }
    }

    private boolean loops() {
        return layout.loops() && !closingLegBlocked;
    }

    /**
     * Targets the next point from {@code index}, turning around at a line's end.
     */
    private void advanceFrom(int index) {
        int next = step(index, direction);
        if (next < 0 && turnsLeft == 0) {
            finished = true;
            targetIndex = index;
            legFromIndex = index;
            targetHandled = true;
            return;
        }
        if (next < 0) {
            if (turnsLeft > 0)
                turnsLeft--;
            direction = -direction;
            next = step(index, direction);
        }
        if (next < 0)
            next = index; // A one-point route has nowhere else to go.
        targetIndex = next;
        legFromIndex = index;
        targetHandled = next == index;
    }

    private int step(int index, int stepDirection) {
        int count = points.size();
        int next = index + stepDirection;
        if (next >= 0 && next < count)
            return next;
        return count >= 3 && loops() ? Math.floorMod(next, count) : -1;
    }

    private boolean chooseNearest(Location current) {
        int previous = lastReachedIndex;
        int candidate = IntStream.range(0, points.size())
                .filter(index -> index != previous && !failedTargets.contains(index)).boxed()
                .min(Comparator.comparingDouble((Integer index) -> points.get(index).distanceSquared(current))
                        .thenComparingInt(Integer::intValue))
                .orElse(-1);
        if (candidate < 0) {
            return false;
        }
        if (previous < 0) {
            direction = layout.entryDirection(candidate);
        } else if (layout.directional()) {
            // Keep heading for the goal; a detour does not change the walk.
        } else if (loops()) {
            int count = points.size();
            int forward = Math.floorMod(candidate - previous, count);
            int backward = Math.floorMod(previous - candidate, count);
            if (forward < backward) {
                direction = 1;
            } else if (backward < forward) {
                direction = -1;
            }
        } else {
            direction = candidate > previous ? 1 : -1;
        }
        targetIndex = candidate;
        legFromIndex = -1;
        targetHandled = false;
        return true;
    }
}
