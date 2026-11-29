package dev.blockfolk.runtime;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.OptionalInt;
import java.util.random.RandomGenerator;

import dev.blockfolk.model.RoutePoint;
import dev.blockfolk.model.ZoneShape;

/**
 * An NPC wandering inside a zone: it walks to a spot, lingers a few seconds,
 * and picks the next one.
 *
 * <p>
 * Spots are sampled at random, but the pick prefers ones a fair walk away
 * ({@link #MIN_HOP}..{@link #MAX_HOP} blocks) and far from the spots it visited
 * recently. NPCs therefore cross the whole area over time instead of shuffling
 * around in one corner. An NPC outside the zone heads for the nearest sampled
 * spot inside it.
 */
final class ZoneWander {

    /** Preferred walking distance to the next spot, in blocks. */
    static final double MIN_HOP = 6.0;
    static final double MAX_HOP = 28.0;
    /** Spots closer than this to the NPC are not worth walking to. */
    private static final double MIN_MOVE = 2.0;
    private static final int SAMPLES = 16;
    private static final int RECENT_SPOTS = 5;
    static final int MIN_LINGER_TICKS = 2 * 20;
    static final int MAX_LINGER_TICKS = 8 * 20;
    /** Initial delay, so NPCs loaded together do not all start at once. */
    private static final int MAX_START_DELAY_TICKS = 3 * 20;
    private static final int STALL_RETRY_TICKS = 10;
    private static final int STALLS_BEFORE_BACKOFF = 3;
    private static final int BACKOFF_TICKS = 5 * 20;
    private static final int NO_SPOT_RETRY_TICKS = 2 * 20;

    /** Finds the feet height of a spot to stand on in a block column. */
    @FunctionalInterface
    interface Ground {
        OptionalInt feetY(int x, int z, int minFeetY, int maxFeetY);
    }

    record Spot(int x, int y, int z) {
        double horizontalDistanceSquared(double otherX, double otherZ) {
            double dx = x + 0.5 - otherX, dz = z + 0.5 - otherZ;
            return dx * dx + dz * dz;
        }
    }

    private final String routeKey;
    private final List<RoutePoint> corners;
    private final RandomGenerator random;
    private final Deque<Spot> recent = new ArrayDeque<>();
    private Spot target;
    private int waitTicks;
    private int stalls;

    ZoneWander(String routeKey, List<RoutePoint> corners, RandomGenerator random) {
        this.routeKey = routeKey;
        this.corners = List.copyOf(corners);
        this.random = random;
        this.waitTicks = random.nextInt(MAX_START_DELAY_TICKS + 1);
    }

    boolean matches(String candidateKey, List<RoutePoint> candidateCorners) {
        return routeKey.equals(candidateKey) && corners.equals(candidateCorners);
    }

    /**
     * The spot being walked to, or null while lingering or before the first pick.
     */
    Spot target() {
        return target;
    }

    /**
     * Counts down a linger or retry delay. Returns true once the NPC should walk,
     * i.e. it has a target or should pick one now.
     */
    boolean ready() {
        if (waitTicks > 0) {
            waitTicks--;
            return false;
        }
        return true;
    }

    /** Picks the next target, or waits a moment when no spot was found. */
    Spot chooseTarget(ZoneShape shape, double x, double z, Ground ground) {
        target = pick(shape, x, z, ground);
        if (target == null)
            waitTicks = NO_SPOT_RETRY_TICKS;
        return target;
    }

    void arrived() {
        if (target != null) {
            recent.addLast(target);
            while (recent.size() > RECENT_SPOTS)
                recent.removeFirst();
        }
        target = null;
        stalls = 0;
        waitTicks = MIN_LINGER_TICKS + random.nextInt(MAX_LINGER_TICKS - MIN_LINGER_TICKS + 1);
    }

    /** The target is unreachable: try another soon, and back off if many fail. */
    void stalled() {
        target = null;
        stalls++;
        waitTicks = stalls >= STALLS_BEFORE_BACKOFF ? BACKOFF_TICKS : STALL_RETRY_TICKS;
        if (stalls >= STALLS_BEFORE_BACKOFF)
            stalls = 0;
    }

    /** Turn Around in a zone: drop the current target and pick another now. */
    void retarget() {
        target = null;
        waitTicks = 0;
    }

    private Spot pick(ZoneShape shape, double x, double z, Ground ground) {
        boolean inside = shape.contains(x, z);
        Spot best = null;
        double bestScore = Double.NEGATIVE_INFINITY;
        boolean bestInBand = false;
        double minHop = MIN_HOP * MIN_HOP, maxHop = MAX_HOP * MAX_HOP, minMove = MIN_MOVE * MIN_MOVE;
        for (int sample = 0; sample < SAMPLES; sample++) {
            int columnX = shape.minX() + random.nextInt(shape.maxX() - shape.minX() + 1);
            int columnZ = shape.minZ() + random.nextInt(shape.maxZ() - shape.minZ() + 1);
            if (!shape.contains(columnX, columnZ))
                continue;
            OptionalInt feet = ground.feetY(columnX, columnZ, shape.minFeetY(), shape.maxFeetY());
            if (feet.isEmpty())
                continue;
            Spot spot = new Spot(columnX, feet.getAsInt(), columnZ);
            double distance = spot.horizontalDistanceSquared(x, z);
            if (!inside) {
                // Walk in at the nearest spot; wandering starts from there.
                if (best == null || -distance > bestScore) {
                    best = spot;
                    bestScore = -distance;
                }
                continue;
            }
            if (distance < minMove)
                continue;
            boolean inBand = distance >= minHop && distance <= maxHop;
            double score = novelty(spot, x, z);
            if (best == null || inBand && !bestInBand || inBand == bestInBand && score > bestScore) {
                best = spot;
                bestScore = score;
                bestInBand = inBand;
            }
        }
        return best;
    }

    /** Distance to the closest of the NPC's position and its recent spots. */
    private double novelty(Spot spot, double x, double z) {
        double closest = spot.horizontalDistanceSquared(x, z);
        for (Spot visited : recent)
            closest = Math.min(closest, spot.horizontalDistanceSquared(visited.x() + 0.5, visited.z() + 0.5));
        return closest;
    }
}
