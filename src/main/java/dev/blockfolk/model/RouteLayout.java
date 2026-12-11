package dev.blockfolk.model;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

import org.bukkit.Location;

/**
 * How a route is walked, derived only from its drawn points. The order is the
 * shortest line through all points and does not depend on where an NPC starts,
 * so an NPC joining mid-route never skips points.
 *
 * <p>
 * The line counts as a loop when its two ends lie about as close together as
 * neighbouring points do ({@link #LOOP_GAP_FACTOR}, stricter for three points),
 * i.e. the drawn shape is closed. Otherwise NPCs walk to an end and turn back.
 * A Turn Around action on an end point keeps a closed shape from looping.
 *
 * <p>
 * That is {@link RouteMode#AUTO}. Other modes override the shape: Loop, Back
 * and forth, and the directional Once and There and back, whose Start is index
 * 0 and End the last index. Every mode but Auto may be reversed, which swaps
 * Start and End (and a loop's direction).
 */
public final class RouteLayout {

    /**
     * A route loops when its end-to-start gap is at most this many median steps.
     */
    public static final double LOOP_GAP_FACTOR = 2.0;
    /**
     * With three points the median step is the mean of the two steps, which by the
     * triangle inequality is always at least half the gap, so every triangle would
     * loop. Equilateral (gap = step) loops; an L-bend (gap = 1.41 steps) and
     * anything straighter walks back and forth.
     */
    public static final double TRIANGLE_GAP_FACTOR = 1.25;
    /** 2-opt passes are cheap for routes of this size and fix most crossings. */
    private static final int MAX_IMPROVEMENT_PASSES = 50;
    private static final Comparator<RoutePoint> POINT_ORDER = Comparator.comparing(RoutePoint::worldName)
            .thenComparingInt(RoutePoint::x).thenComparingInt(RoutePoint::y).thenComparingInt(RoutePoint::z);

    private final List<RoutePoint> points;
    private final boolean closedShape;
    private final RouteMode mode;

    private RouteLayout(List<RoutePoint> points, boolean closedShape, RouteMode mode) {
        this.points = List.copyOf(points);
        this.closedShape = closedShape;
        this.mode = mode;
    }

    public static RouteLayout of(List<RoutePoint> points) {
        return of(points, RouteMode.AUTO, false);
    }

    public static RouteLayout of(List<RoutePoint> points, RouteMode mode, boolean reversed) {
        List<RoutePoint> ordered = order(points);
        RouteMode effective = mode == null ? RouteMode.AUTO : mode;
        if (reversed && effective != RouteMode.AUTO)
            java.util.Collections.reverse(ordered);
        return new RouteLayout(ordered, isClosedShape(ordered), effective);
    }

    public RouteMode mode() {
        return mode;
    }

    /** Once or There and back: the walk runs from index 0 to the last and stops. */
    public boolean directional() {
        return mode.directional();
    }

    /** Points in walking order; index 0 and the last index are the line's ends. */
    public List<RoutePoint> points() {
        return points;
    }

    public int size() {
        return points.size();
    }

    /** Whether the drawn shape is closed according to the gap rule. */
    public boolean closedShape() {
        return closedShape;
    }

    /**
     * Whether NPCs continue from the last point to the first. In Auto mode, false
     * for open shapes and for closed shapes with Turn Around on an end point.
     */
    public boolean loops() {
        return switch (mode) {
            case AUTO -> closedShape && !hasTurnAround(points.getFirst()) && !hasTurnAround(points.getLast());
            case LOOP -> points.size() >= 3;
            default -> false;
        };
    }

    public boolean isEnd(int index) {
        return points.size() > 1 && (index == 0 || index == points.size() - 1);
    }

    /** The point an NPC at this location joins the route at. */
    public int entryIndex(Location location) {
        int best = 0;
        double bestDistance = Double.POSITIVE_INFINITY;
        for (int index = 0; index < points.size(); index++) {
            double distance = points.get(index).distanceSquared(location);
            if (distance < bestDistance) {
                bestDistance = distance;
                best = index;
            }
        }
        return best;
    }

    /**
     * The direction (+1 or -1) an NPC continues in after joining at this point.
     * Loops run forward. On a line, an NPC heads for the end that pauses the route
     * when exactly one end does, and otherwise for the farther end, so it walks as
     * much of the route as possible before turning. Directional routes always head
     * for their End.
     */
    public int entryDirection(int entryIndex) {
        if (loops() || directional() || points.size() < 2)
            return 1;
        boolean firstPauses = hasPause(points.getFirst());
        boolean lastPauses = hasPause(points.getLast());
        if (firstPauses != lastPauses)
            return lastPauses ? 1 : -1;
        double towardFirst = 0;
        for (int index = 0; index < entryIndex; index++)
            towardFirst += distance(points.get(index), points.get(index + 1));
        double towardLast = 0;
        for (int index = entryIndex; index < points.size() - 1; index++)
            towardLast += distance(points.get(index), points.get(index + 1));
        return towardLast >= towardFirst ? 1 : -1;
    }

    /** A Pause Route action at the top level of a point's actions. */
    public static boolean hasPause(RoutePoint point) {
        return point.actions().stream().anyMatch(action -> action.type() == BehaviourActionType.STOP_NAVIGATION);
    }

    /** A Turn Around action at the top level of a point's actions. */
    public static boolean hasTurnAround(RoutePoint point) {
        return point.actions().stream().anyMatch(action -> action.type() == BehaviourActionType.GO_BACK);
    }

    static boolean isClosedShape(List<RoutePoint> ordered) {
        if (ordered.size() < 3)
            return false;
        double[] steps = new double[ordered.size() - 1];
        for (int index = 0; index < steps.length; index++)
            steps[index] = distance(ordered.get(index), ordered.get(index + 1));
        Arrays.sort(steps);
        double median = steps.length % 2 == 1
                ? steps[steps.length / 2]
                : (steps[steps.length / 2 - 1] + steps[steps.length / 2]) / 2.0;
        double factor = ordered.size() == 3 ? TRIANGLE_GAP_FACTOR : LOOP_GAP_FACTOR;
        return distance(ordered.getFirst(), ordered.getLast()) <= factor * median;
    }

    /**
     * Approximates the shortest open path through all points: the best
     * nearest-neighbour chain from every start, then 2-opt segment reversals. The
     * result begins at the end that sorts first, so it is deterministic.
     */
    static List<RoutePoint> order(List<RoutePoint> source) {
        List<RoutePoint> points = new ArrayList<>(source);
        points.sort(POINT_ORDER);
        int count = points.size();
        if (count <= 2)
            return points;
        double[][] distances = new double[count][count];
        for (int a = 0; a < count; a++)
            for (int b = a + 1; b < count; b++)
                distances[a][b] = distances[b][a] = distance(points.get(a), points.get(b));

        int[] best = null;
        double bestLength = Double.POSITIVE_INFINITY;
        for (int start = 0; start < count; start++) {
            int[] chain = nearestNeighbourChain(distances, start);
            double length = length(distances, chain);
            if (length < bestLength - 1e-9) {
                bestLength = length;
                best = chain;
            }
        }
        improve(distances, best);
        if (best[count - 1] < best[0])
            reverse(best, 0, count - 1);
        List<RoutePoint> ordered = new ArrayList<>(count);
        for (int index : best)
            ordered.add(points.get(index));
        return ordered;
    }

    private static int[] nearestNeighbourChain(double[][] distances, int start) {
        int count = distances.length;
        int[] chain = new int[count];
        boolean[] used = new boolean[count];
        chain[0] = start;
        used[start] = true;
        for (int position = 1; position < count; position++) {
            int previous = chain[position - 1];
            int next = -1;
            for (int candidate = 0; candidate < count; candidate++) {
                // Points are pre-sorted, so the lower index wins ties.
                if (!used[candidate] && (next < 0 || distances[previous][candidate] < distances[previous][next] - 1e-9))
                    next = candidate;
            }
            chain[position] = next;
            used[next] = true;
        }
        return chain;
    }

    /** Open-path 2-opt: reversing [i..j] replaces edges (i-1,i) and (j,j+1). */
    private static void improve(double[][] distances, int[] chain) {
        int count = chain.length;
        for (int pass = 0; pass < MAX_IMPROVEMENT_PASSES; pass++) {
            boolean improved = false;
            for (int i = 0; i < count - 1; i++) {
                for (int j = i + 1; j < count; j++) {
                    double before = 0;
                    double after = 0;
                    if (i > 0) {
                        before += distances[chain[i - 1]][chain[i]];
                        after += distances[chain[i - 1]][chain[j]];
                    }
                    if (j < count - 1) {
                        before += distances[chain[j]][chain[j + 1]];
                        after += distances[chain[i]][chain[j + 1]];
                    }
                    if (after < before - 1e-9) {
                        reverse(chain, i, j);
                        improved = true;
                    }
                }
            }
            if (!improved)
                return;
        }
    }

    private static void reverse(int[] chain, int from, int to) {
        while (from < to) {
            int swap = chain[from];
            chain[from++] = chain[to];
            chain[to--] = swap;
        }
    }

    private static double length(double[][] distances, int[] chain) {
        double total = 0;
        for (int index = 0; index + 1 < chain.length; index++)
            total += distances[chain[index]][chain[index + 1]];
        return total;
    }

    static double distance(RoutePoint first, RoutePoint second) {
        return Math.sqrt(first.distanceSquared(second));
    }
}
