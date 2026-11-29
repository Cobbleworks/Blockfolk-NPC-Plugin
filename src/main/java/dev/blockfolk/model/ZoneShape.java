package dev.blockfolk.model;

import java.util.List;

/**
 * The area of a zone: the outline through its corner points in their stored
 * order, seen from above. Height is not drawn; NPCs may stand anywhere from
 * {@link #VERTICAL_MARGIN} blocks below the lowest corner to as far above the
 * highest one, so a zone on a hillside needs no height setting.
 */
public final class ZoneShape {

    /** Fewer corners than this enclose no area. */
    public static final int MIN_CORNERS = 3;
    /** How far feet may be below the lowest or above the highest corner. */
    public static final int VERTICAL_MARGIN = 4;

    private final double[] xs;
    private final double[] zs;
    private final int minX;
    private final int maxX;
    private final int minZ;
    private final int maxZ;
    private final int minFeetY;
    private final int maxFeetY;

    private ZoneShape(List<RoutePoint> corners) {
        int count = corners.size();
        xs = new double[count];
        zs = new double[count];
        int lowX = Integer.MAX_VALUE, highX = Integer.MIN_VALUE;
        int lowZ = Integer.MAX_VALUE, highZ = Integer.MIN_VALUE;
        int lowY = Integer.MAX_VALUE, highY = Integer.MIN_VALUE;
        for (int index = 0; index < count; index++) {
            RoutePoint corner = corners.get(index);
            // Corners are block positions; the outline runs through their centres.
            xs[index] = corner.x() + 0.5;
            zs[index] = corner.z() + 0.5;
            lowX = Math.min(lowX, corner.x());
            highX = Math.max(highX, corner.x());
            lowZ = Math.min(lowZ, corner.z());
            highZ = Math.max(highZ, corner.z());
            lowY = Math.min(lowY, corner.y());
            highY = Math.max(highY, corner.y());
        }
        minX = lowX;
        maxX = highX;
        minZ = lowZ;
        maxZ = highZ;
        // A corner is the block clicked, so standing on it puts the feet one higher.
        minFeetY = lowY + 1 - VERTICAL_MARGIN;
        maxFeetY = highY + 1 + VERTICAL_MARGIN;
    }

    /** The shape of these corners, or null when they enclose no area yet. */
    public static ZoneShape of(List<RoutePoint> corners) {
        return corners.size() < MIN_CORNERS ? null : new ZoneShape(corners);
    }

    /** Whether the centre of block column (x, z) lies inside the outline. */
    public boolean contains(int blockX, int blockZ) {
        return contains(blockX + 0.5, blockZ + 0.5);
    }

    /** Even-odd ray casting; points on an edge count as inside. */
    public boolean contains(double x, double z) {
        if (x < minX || x > maxX + 1 || z < minZ || z > maxZ + 1)
            return false;
        boolean inside = false;
        int count = xs.length;
        for (int index = 0, previous = count - 1; index < count; previous = index++) {
            double ax = xs[previous], az = zs[previous], bx = xs[index], bz = zs[index];
            if (onSegment(x, z, ax, az, bx, bz))
                return true;
            if ((az > z) != (bz > z) && x < (bx - ax) * (z - az) / (bz - az) + ax)
                inside = !inside;
        }
        return inside;
    }

    public boolean allowsFeetY(int feetY) {
        return feetY >= minFeetY && feetY <= maxFeetY;
    }

    public int minX() {
        return minX;
    }

    public int maxX() {
        return maxX;
    }

    public int minZ() {
        return minZ;
    }

    public int maxZ() {
        return maxZ;
    }

    public int minFeetY() {
        return minFeetY;
    }

    public int maxFeetY() {
        return maxFeetY;
    }

    /** The point on the outline closest to (x, z), as {x, z}. */
    public double[] nearestOutlinePoint(double x, double z) {
        double bestX = xs[0], bestZ = zs[0], bestDistance = Double.POSITIVE_INFINITY;
        int count = xs.length;
        for (int index = 0, previous = count - 1; index < count; previous = index++) {
            double ax = xs[previous], az = zs[previous], dx = xs[index] - ax, dz = zs[index] - az;
            double lengthSquared = dx * dx + dz * dz;
            double t = lengthSquared == 0 ? 0 : ((x - ax) * dx + (z - az) * dz) / lengthSquared;
            t = Math.max(0, Math.min(1, t));
            double px = ax + t * dx, pz = az + t * dz;
            double distance = (px - x) * (px - x) + (pz - z) * (pz - z);
            if (distance < bestDistance) {
                bestDistance = distance;
                bestX = px;
                bestZ = pz;
            }
        }
        return new double[] { bestX, bestZ };
    }

    /**
     * How much farther than the nearest edge the closing edge (last corner back to
     * the first) may be and still take a new corner, as a squared distance ratio
     * (1.25 times as far).
     */
    private static final double TRACE_SLACK_SQUARED = 1.5625;

    /**
     * Where a new corner goes in the outline.
     * <p>
     * Outlines are usually traced click by click, so a corner continues from the
     * last one (it is appended, on the edge back to the first corner) when that
     * edge is about as near as any. Otherwise it goes after the corner that starts
     * the edge it lies closest to, so a corner added later bends the nearest edge
     * out instead of cutting across the zone. Below three corners it is appended.
     * <p>
     * Nearest-edge alone fails while tracing: until the way back is clicked, the
     * outline is a thin sliver whose edges lie almost on top of each other, and a
     * new corner would land before the previous one and cross the outline.
     */
    public static int insertionIndex(List<RoutePoint> corners, RoutePoint added) {
        int count = corners.size();
        if (count < MIN_CORNERS - 1)
            return count;
        double x = added.x(), z = added.z();
        int best = count;
        double bestDistance = Double.POSITIVE_INFINITY;
        for (int index = 0; index < count; index++) {
            RoutePoint from = corners.get(index);
            RoutePoint to = corners.get((index + 1) % count);
            double distance = segmentDistanceSquared(x, z, from.x(), from.z(), to.x(), to.z());
            // Ties (a corner nearest an existing corner is as near both its edges)
            // go to the later edge, so the closing edge wins them.
            if (distance <= bestDistance + 1e-9) {
                bestDistance = distance;
                best = index + 1;
            }
        }
        RoutePoint last = corners.getLast(), first = corners.getFirst();
        double closing = segmentDistanceSquared(x, z, last.x(), last.z(), first.x(), first.z());
        return closing <= bestDistance * TRACE_SLACK_SQUARED + 1e-9 ? count : best;
    }

    private static boolean onSegment(double x, double z, double ax, double az, double bx, double bz) {
        return segmentDistanceSquared(x, z, ax, az, bx, bz) < 1e-9;
    }

    static double segmentDistanceSquared(double x, double z, double ax, double az, double bx, double bz) {
        double dx = bx - ax, dz = bz - az;
        double lengthSquared = dx * dx + dz * dz;
        double t = lengthSquared == 0 ? 0 : ((x - ax) * dx + (z - az) * dz) / lengthSquared;
        t = Math.max(0, Math.min(1, t));
        double px = ax + t * dx - x, pz = az + t * dz - z;
        return px * px + pz * pz;
    }
}
