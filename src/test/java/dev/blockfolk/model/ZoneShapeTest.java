package dev.blockfolk.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

class ZoneShapeTest {

    private static List<RoutePoint> corners(int... xz) {
        List<RoutePoint> corners = new ArrayList<>();
        for (int index = 0; index < xz.length; index += 2)
            corners.add(new RoutePoint("world", xz[index], 64, xz[index + 1]));
        return corners;
    }

    @Test
    void fewerThanThreeCornersEncloseNothing() {
        assertNull(ZoneShape.of(corners(0, 0, 10, 0)));
    }

    @Test
    void squareContainsItsInsideAndEdgesOnly() {
        ZoneShape shape = ZoneShape.of(corners(0, 0, 10, 0, 10, 10, 0, 10));

        assertTrue(shape.contains(5, 5));
        assertTrue(shape.contains(0, 0));
        assertTrue(shape.contains(10, 5));
        assertFalse(shape.contains(11, 5));
        assertFalse(shape.contains(5, -1));
    }

    @Test
    void lShapeExcludesTheMissingCorner() {
        // An L: the square from (10,10) to (20,20) is cut away.
        ZoneShape shape = ZoneShape.of(corners(0, 0, 20, 0, 20, 10, 10, 10, 10, 20, 0, 20));

        assertTrue(shape.contains(5, 15));
        assertTrue(shape.contains(15, 5));
        assertFalse(shape.contains(15, 15));
    }

    @Test
    void heightFollowsTheCornersWithAMargin() {
        List<RoutePoint> corners = List.of(new RoutePoint("world", 0, 60, 0), new RoutePoint("world", 10, 70, 0),
                new RoutePoint("world", 0, 65, 10));
        ZoneShape shape = ZoneShape.of(corners);

        assertEquals(61 - ZoneShape.VERTICAL_MARGIN, shape.minFeetY());
        assertEquals(71 + ZoneShape.VERTICAL_MARGIN, shape.maxFeetY());
        assertTrue(shape.allowsFeetY(61));
        assertFalse(shape.allowsFeetY(71 + ZoneShape.VERTICAL_MARGIN + 1));
    }

    private static NpcRoute squareZone() {
        NpcRoute zone = new NpcRoute("plaza", true);
        for (RoutePoint corner : corners(0, 0, 10, 0, 10, 10, 0, 10))
            zone.addCorner(corner);
        return zone;
    }

    @Test
    void cornersClickedInAnyOrderFormTheSquare() {
        NpcRoute zone = new NpcRoute("plaza", true);
        // Clicked crosswise: appending would give a bow tie.
        for (RoutePoint corner : corners(0, 0, 10, 10, 10, 0, 0, 10))
            zone.addCorner(corner);

        ZoneShape shape = zone.zoneShape();
        assertTrue(shape.contains(5, 2));
        assertTrue(shape.contains(2, 5));
        assertTrue(shape.contains(8, 5));
        assertTrue(shape.contains(5, 8));
    }

    @Test
    void tracingAStreetKeepsTheClickOrder() {
        // Down one curb of a long, slightly crooked street, then back up the
        // other: each click continues the outline from the corner before it.
        List<RoutePoint> clicks = corners(0, 0, 4, 1, 9, 0, 13, 1, 18, 0, 22, 0, 27, 1, 31, 0, 36, 1, 40, 0, 40, 8, 36,
                9, 31, 8, 27, 8, 22, 9, 18, 8, 13, 9, 9, 8, 4, 9, 0, 8);
        NpcRoute zone = new NpcRoute("street", true);
        for (RoutePoint corner : clicks)
            zone.addCorner(corner);

        assertEquals(clicks, zone.getPoints());
        ZoneShape shape = zone.zoneShape();
        for (int x = 2; x <= 38; x += 4)
            assertTrue(shape.contains(x, 4), "street middle at x=" + x);
        assertFalse(shape.contains(20, 12));
    }

    @Test
    void tracingAStraightLineAppends() {
        NpcRoute zone = new NpcRoute("lane", true);
        List<RoutePoint> clicks = corners(0, 0, 5, 0, 10, 0, 15, 0, 20, 0);
        for (RoutePoint corner : clicks)
            zone.addCorner(corner);

        assertEquals(clicks, zone.getPoints());
    }

    @Test
    void newCornerBendsTheNearestEdge() {
        NpcRoute zone = squareZone();

        // Just outside the edge (0,0)-(10,0): that edge bends out to it.
        zone.addCorner(new RoutePoint("world", 5, 64, -4));

        ZoneShape shape = zone.zoneShape();
        assertTrue(shape.contains(5, -2));
        assertTrue(shape.contains(5, 5));
        assertTrue(shape.contains(1, 9));
        assertFalse(shape.contains(0, -3));
    }

    @Test
    void anyEdgeCanBend() {
        for (int[] outside : new int[][]{{-4, 5}, {14, 5}, {5, 14}, {5, -4}}) {
            NpcRoute zone = squareZone();
            zone.addCorner(new RoutePoint("world", outside[0], 64, outside[1]));

            ZoneShape shape = zone.zoneShape();
            int halfwayX = (outside[0] + 5) / 2, halfwayZ = (outside[1] + 5) / 2;
            assertTrue(shape.contains(halfwayX, halfwayZ), "bent toward " + outside[0] + "," + outside[1]);
            assertTrue(shape.contains(5, 5));
            assertEquals(5, zone.getPoints().size());
        }
    }

    @Test
    void routesHaveNoZoneShape() {
        NpcRoute route = new NpcRoute("street");
        for (RoutePoint point : corners(0, 0, 10, 0, 10, 10))
            route.addPoint(point);

        assertFalse(route.isZone());
        assertNull(route.zoneShape());
    }

    @Test
    void copyKeepsKindAndCornerOrder() {
        NpcRoute zone = new NpcRoute("guard/plaza", true);
        zone.setDisplayName("Plaza");
        for (RoutePoint corner : corners(0, 0, 10, 0, 10, 10, 0, 10))
            zone.addPoint(corner);

        NpcRoute copy = zone.copyAs("plaza-copy", "other");

        assertTrue(copy.isZone());
        assertEquals("Plaza", copy.getDisplayName());
        assertFalse(copy.isOwnedBy("other"));
        assertEquals(zone.getPoints(), copy.getPoints());
    }

    @Test
    void zonesAreGlobalAndUsableByEveryNpc() {
        NpcRoute zone = new NpcRoute("zones/market", true);
        zone.setOwnerKey("baker");
        NpcRoute route = new NpcRoute("baker/rounds");
        route.setOwnerKey("baker");

        assertNull(zone.getOwnerKey());
        assertTrue(zone.isUsableBy("baker"));
        assertTrue(zone.isUsableBy("guard"));
        assertTrue(route.isUsableBy("baker"));
        assertFalse(route.isUsableBy("guard"));
    }

    @Test
    void nearestOutlinePointLiesOnTheClosestEdge() {
        ZoneShape shape = ZoneShape.of(corners(0, 0, 10, 0, 10, 10, 0, 10));

        double[] point = shape.nearestOutlinePoint(-20, 5.5);

        assertEquals(0.5, point[0], 1e-9);
        assertEquals(5.5, point[1], 1e-9);
    }
}
