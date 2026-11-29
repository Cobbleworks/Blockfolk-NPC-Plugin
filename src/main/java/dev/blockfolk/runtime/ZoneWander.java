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
 * Spots are picked around the NPC, not across the whole zone, so a zone of any
 * size or shape costs the same and never asks the pathfinder for a long path:
 * <ul>
 * <li>Most hops go {@link #MIN_HOP}..{@link #MAX_HOP} blocks, to the sampled
 * spot farthest from the spots visited recently, so NPCs cross the area over
 * time instead of shuffling around in one corner.
 * <li>Now and then ({@link #ROAM_CHANCE}) a longer walk of up to
 * {@link #MAX_ROAM} blocks carries the NPC to another part of a big zone.
 * <li>Zones too small or thin for the ring fall back to sampling the whole
 * zone, still within {@link #MAX_ROAM}.
 * <li>An NPC outside walks to the nearest part of the zone, in steps of
 * {@link #ENTRY_STEP} blocks when it is far away.
 * </ul>
 */
final class ZoneWander {

    /** Usual walking distance to the next spot, in blocks. */
    static final double MIN_HOP = 6.0;
    static final double MAX_HOP = 28.0;
    /** The longest walk inside a zone; bigger zones are crossed in several hops. */
    static final double MAX_ROAM = 56.0;
    /** One pick in this many is a longer walk. */
    static final int ROAM_CHANCE = 8;
    /** How far an NPC outside the zone walks toward it at a time. */
    static final double ENTRY_STEP = 48.0;
    /** Spots closer than this to the NPC are not worth walking to. */
    private static final double MIN_MOVE = 2.0;
    /**
     * Random positions tried per pick; checking them against the outline is cheap.
     */
    private static final int ATTEMPTS = 64;
    /** Positions inside the outline whose ground is looked up per pick. */
    private static final int GROUND_CHECKS = 12;
    /** Entry spots are looked for this close to the nearest outline point. */
    private static final double ENTRY_RADIUS = 8.0;
    /** How far up or down an entry step may be from the NPC's feet. */
    private static final int STEP_HEIGHT_RANGE = 12;
    /** Sideways offset per failed step, to find a way around obstacles. */
    private static final double STEP_DETOUR = 8.0;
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
        /**
         * The standable feet height within the range that is closest to
         * {@code preferredFeetY}, if any.
         */
        OptionalInt feetY(int x, int z, int minFeetY, int maxFeetY, int preferredFeetY);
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
    /** Whether the target is a step toward the zone rather than a spot in it. */
    private boolean stepping;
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

    /** Whether the current target is a step on the way into the zone. */
    boolean stepping() {
        return stepping;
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

    /**
     * Picks the next target for an NPC standing at (x, feetY, z), or waits a moment
     * when no spot was found.
     */
    Spot chooseTarget(ZoneShape shape, double x, int feetY, double z, Ground ground) {
        stepping = false;
        if (!shape.contains(x, z)) {
            target = enter(shape, x, feetY, z, ground);
        } else {
            target = null;
            if (random.nextInt(ROAM_CHANCE) == 0)
                target = around(shape, x, z, x, z, MAX_HOP, MAX_ROAM, ground, true);
            if (target == null)
                target = around(shape, x, z, x, z, MIN_HOP, MAX_HOP, ground, true);
            if (target == null)
                target = anywhere(shape, x, z, ground);
        }
        if (target == null)
            waitTicks = NO_SPOT_RETRY_TICKS;
        return target;
    }

    void arrived() {
        Spot reached = target;
        target = null;
        stalls = 0;
        if (stepping) {
            // Only a step on the way in: keep walking.
            stepping = false;
            waitTicks = 0;
            return;
        }
        if (reached != null) {
            recent.addLast(reached);
            while (recent.size() > RECENT_SPOTS)
                recent.removeFirst();
        }
        waitTicks = MIN_LINGER_TICKS + random.nextInt(MAX_LINGER_TICKS - MIN_LINGER_TICKS + 1);
    }

    /** The target is unreachable: try another soon, and back off if many fail. */
    void stalled() {
        target = null;
        stepping = false;
        stalls++;
        waitTicks = stalls >= STALLS_BEFORE_BACKOFF ? BACKOFF_TICKS : STALL_RETRY_TICKS;
        if (stalls >= STALLS_BEFORE_BACKOFF)
            stalls = 0;
    }

    /** Turn Around in a zone: drop the current target and pick another now. */
    void retarget() {
        target = null;
        stepping = false;
        waitTicks = 0;
    }

    /**
     * A spot inside the zone in the ring between {@code minDistance} and
     * {@code maxDistance} around (centreX, centreZ). With {@code novel}, the one
     * farthest from where the NPC has been; otherwise the one nearest the NPC.
     */
    private Spot around(ZoneShape shape, double npcX, double npcZ, double centreX, double centreZ, double minDistance,
            double maxDistance, Ground ground, boolean novel) {
        double minSquared = minDistance * minDistance, maxSquared = maxDistance * maxDistance;
        Spot best = null;
        double bestScore = Double.NEGATIVE_INFINITY;
        int checked = 0;
        for (int attempt = 0; attempt < ATTEMPTS && checked < GROUND_CHECKS; attempt++) {
            // Uniform over the ring's area, not bunched at its centre.
            double angle = random.nextDouble() * Math.PI * 2;
            double radius = Math.sqrt(minSquared + random.nextDouble() * (maxSquared - minSquared));
            int columnX = (int) Math.floor(centreX + Math.cos(angle) * radius);
            int columnZ = (int) Math.floor(centreZ + Math.sin(angle) * radius);
            if (!shape.contains(columnX, columnZ))
                continue;
            checked++;
            Spot spot = groundSpot(shape, columnX, columnZ, ground);
            if (spot == null)
                continue;
            double score = novel ? novelty(spot, npcX, npcZ) : -spot.horizontalDistanceSquared(npcX, npcZ);
            if (score > bestScore) {
                best = spot;
                bestScore = score;
            }
        }
        return best;
    }

    /** For zones too small or thin for the ring: any spot inside, within reach. */
    private Spot anywhere(ZoneShape shape, double x, double z, Ground ground) {
        Spot best = null;
        double bestScore = Double.NEGATIVE_INFINITY;
        double minMove = MIN_MOVE * MIN_MOVE, maxRoam = MAX_ROAM * MAX_ROAM;
        int checked = 0;
        for (int attempt = 0; attempt < ATTEMPTS && checked < GROUND_CHECKS; attempt++) {
            int columnX = shape.minX() + random.nextInt(shape.maxX() - shape.minX() + 1);
            int columnZ = shape.minZ() + random.nextInt(shape.maxZ() - shape.minZ() + 1);
            if (!shape.contains(columnX, columnZ))
                continue;
            double dx = columnX + 0.5 - x, dz = columnZ + 0.5 - z;
            double distance = dx * dx + dz * dz;
            if (distance < minMove || distance > maxRoam)
                continue;
            checked++;
            Spot spot = groundSpot(shape, columnX, columnZ, ground);
            if (spot == null)
                continue;
            double score = novelty(spot, x, z);
            if (score > bestScore) {
                best = spot;
                bestScore = score;
            }
        }
        return best;
    }

    /**
     * Toward the nearest part of the zone: a spot just inside it when close,
     * otherwise a step of {@link #ENTRY_STEP} blocks in its direction. After failed
     * steps the step swerves sideways to find a way around.
     */
    private Spot enter(ZoneShape shape, double x, int feetY, double z, Ground ground) {
        double[] edge = shape.nearestOutlinePoint(x, z);
        double dx = edge[0] - x, dz = edge[1] - z;
        double distance = Math.sqrt(dx * dx + dz * dz);
        if (distance > ENTRY_STEP) {
            double ux = dx / distance, uz = dz / distance;
            double detour = stalls == 0 ? 0 : (random.nextBoolean() ? 1 : -1) * stalls * STEP_DETOUR;
            double stepX = x + ux * ENTRY_STEP - uz * detour, stepZ = z + uz * ENTRY_STEP + ux * detour;
            Spot step = stepSpot(stepX, stepZ, feetY, ground);
            if (step != null) {
                stepping = true;
                return step;
            }
        }
        Spot inside = around(shape, x, z, edge[0], edge[1], 0.0, ENTRY_RADIUS, ground, false);
        return inside != null ? inside : anywhereNearest(shape, x, z, ground);
    }

    /** Ground near a step position, at about the NPC's height. */
    private Spot stepSpot(double stepX, double stepZ, int feetY, Ground ground) {
        for (int attempt = 0; attempt < 6; attempt++) {
            double spread = attempt == 0 ? 0 : 4;
            int columnX = (int) Math.floor(stepX + (random.nextDouble() * 2 - 1) * spread);
            int columnZ = (int) Math.floor(stepZ + (random.nextDouble() * 2 - 1) * spread);
            OptionalInt feet = ground.feetY(columnX, columnZ, feetY - STEP_HEIGHT_RANGE, feetY + STEP_HEIGHT_RANGE,
                    feetY);
            if (feet.isPresent())
                return new Spot(columnX, feet.getAsInt(), columnZ);
        }
        return null;
    }

    /** Last resort for entering: the sampled spot nearest the NPC. */
    private Spot anywhereNearest(ZoneShape shape, double x, double z, Ground ground) {
        Spot best = null;
        double bestDistance = Double.POSITIVE_INFINITY;
        int checked = 0;
        for (int attempt = 0; attempt < ATTEMPTS && checked < GROUND_CHECKS; attempt++) {
            int columnX = shape.minX() + random.nextInt(shape.maxX() - shape.minX() + 1);
            int columnZ = shape.minZ() + random.nextInt(shape.maxZ() - shape.minZ() + 1);
            if (!shape.contains(columnX, columnZ))
                continue;
            checked++;
            Spot spot = groundSpot(shape, columnX, columnZ, ground);
            if (spot != null && spot.horizontalDistanceSquared(x, z) < bestDistance) {
                best = spot;
                bestDistance = spot.horizontalDistanceSquared(x, z);
            }
        }
        return best;
    }

    /** The lowest standable spot in the column within the zone's height. */
    private static Spot groundSpot(ZoneShape shape, int x, int z, Ground ground) {
        OptionalInt feet = ground.feetY(x, z, shape.minFeetY(), shape.maxFeetY(), shape.minFeetY());
        return feet.isEmpty() ? null : new Spot(x, feet.getAsInt(), z);
    }

    /** Distance to the closest of the NPC's position and its recent spots. */
    private double novelty(Spot spot, double x, double z) {
        double closest = spot.horizontalDistanceSquared(x, z);
        for (Spot visited : recent)
            closest = Math.min(closest, spot.horizontalDistanceSquared(visited.x() + 0.5, visited.z() + 0.5));
        return closest;
    }
}
