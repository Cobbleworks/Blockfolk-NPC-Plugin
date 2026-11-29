package dev.blockfolk.runtime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.OptionalInt;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

import dev.blockfolk.model.RoutePoint;
import dev.blockfolk.model.ZoneShape;

class ZoneWanderTest {

    private static final ZoneWander.Ground FLAT = (x, z, min, max, preferred) -> OptionalInt.of(64);
    private static final List<RoutePoint> SQUARE = square(0, 0, 60);

    private static List<RoutePoint> square(int x, int z, int size) {
        return List.of(new RoutePoint("world", x, 63, z), new RoutePoint("world", x + size, 63, z),
                new RoutePoint("world", x + size, 63, z + size), new RoutePoint("world", x, 63, z + size));
    }

    private static ZoneWander wander(List<RoutePoint> corners, long seed) {
        return new ZoneWander("plaza", corners, new Random(seed));
    }

    private static void waitUntilReady(ZoneWander wander) {
        for (int tick = 0; tick < 1000 && !wander.ready(); tick++) {
        }
    }

    private static double distance(ZoneWander.Spot spot, double x, double z) {
        return Math.sqrt(spot.horizontalDistanceSquared(x, z));
    }

    @Test
    void picksSpotsInsideTheZoneAtAWalkingDistance() {
        ZoneShape shape = ZoneShape.of(SQUARE);
        int usualHops = 0;
        for (long seed = 0; seed < 80; seed++) {
            ZoneWander.Spot spot = wander(SQUARE, seed).chooseTarget(shape, 30.5, 64, 30.5, FLAT);

            assertNotNull(spot);
            assertTrue(shape.contains(spot.x(), spot.z()));
            assertEquals(64, spot.y());
            double distance = distance(spot, 30.5, 30.5);
            assertTrue(distance >= ZoneWander.MIN_HOP && distance <= ZoneWander.MAX_ROAM, "hop " + distance);
            if (distance <= ZoneWander.MAX_HOP)
                usualHops++;
        }
        // Most hops are short; a few are longer walks.
        assertTrue(usualHops >= 60, "usual hops " + usualHops);
    }

    @Test
    void hugeZonesStayWithinWalkingRangeAndCheckLittleGround() {
        List<RoutePoint> huge = square(-1000, -1000, 2000);
        ZoneShape shape = ZoneShape.of(huge);
        for (long seed = 0; seed < 50; seed++) {
            AtomicInteger lookups = new AtomicInteger();
            ZoneWander.Spot spot = wander(huge, seed).chooseTarget(shape, 0.5, 64, 0.5, (x, z, min, max, preferred) -> {
                lookups.incrementAndGet();
                return OptionalInt.of(64);
            });

            assertNotNull(spot);
            assertTrue(distance(spot, 0.5, 0.5) <= ZoneWander.MAX_ROAM);
            assertTrue(lookups.get() <= 12, "ground lookups " + lookups.get());
        }
    }

    @Test
    void thinWindingZonesStillFindSpots() {
        // An L-shaped street, 4 blocks wide, in a 200x200 bounding box.
        List<RoutePoint> street = List.of(new RoutePoint("world", 0, 63, 0), new RoutePoint("world", 200, 63, 0),
                new RoutePoint("world", 200, 63, 4), new RoutePoint("world", 4, 63, 4),
                new RoutePoint("world", 4, 63, 200), new RoutePoint("world", 0, 63, 200));
        ZoneShape shape = ZoneShape.of(street);
        for (long seed = 0; seed < 50; seed++) {
            ZoneWander.Spot spot = wander(street, seed).chooseTarget(shape, 100.5, 64, 2.5, FLAT);

            assertNotNull(spot, "seed " + seed);
            assertTrue(shape.contains(spot.x(), spot.z()));
        }
    }

    @Test
    void tinyZonesFallBackToAnySpotInside() {
        List<RoutePoint> tiny = square(0, 0, 4);
        ZoneShape shape = ZoneShape.of(tiny);

        ZoneWander.Spot spot = wander(tiny, 5).chooseTarget(shape, 0.5, 64, 0.5, FLAT);

        assertNotNull(spot);
        assertTrue(shape.contains(spot.x(), spot.z()));
    }

    @Test
    void npcNearbyWalksInAtTheNearSide() {
        ZoneShape shape = ZoneShape.of(SQUARE);
        ZoneWander wander = wander(SQUARE, 7);

        ZoneWander.Spot spot = wander.chooseTarget(shape, -20.0, 64, 30.0, FLAT);

        assertNotNull(spot);
        assertFalse(wander.stepping());
        assertTrue(shape.contains(spot.x(), spot.z()));
        assertTrue(spot.x() <= 8, "entered at x " + spot.x());
    }

    @Test
    void npcFarAwayWalksTowardTheZoneInSteps() {
        ZoneShape shape = ZoneShape.of(SQUARE);
        ZoneWander wander = wander(SQUARE, 7);
        double x = -300.5, z = 30.5;

        ZoneWander.Spot step = wander.chooseTarget(shape, x, 70, z, FLAT);

        assertNotNull(step);
        assertTrue(wander.stepping());
        assertTrue(Math.abs(distance(step, x, z) - ZoneWander.ENTRY_STEP) <= 6, "step " + distance(step, x, z));
        assertTrue(step.x() > x, "stepped toward the zone");

        // A step is not a stop: the NPC walks on right away.
        wander.arrived();
        assertTrue(wander.ready());
    }

    @Test
    void stepsUseGroundNearTheNpcsHeight() {
        ZoneShape shape = ZoneShape.of(SQUARE);
        List<int[]> asked = new ArrayList<>();
        wander(SQUARE, 1).chooseTarget(shape, -300.5, 90, 30.5, (x, z, min, max, preferred) -> {
            asked.add(new int[] { min, max, preferred });
            return OptionalInt.of(preferred);
        });

        assertEquals(90, asked.getFirst()[2]);
        assertTrue(asked.getFirst()[0] < 90 && asked.getFirst()[1] > 90);
    }

    @Test
    void wanderingCoversTheWholeArea() {
        ZoneShape shape = ZoneShape.of(SQUARE);
        ZoneWander wander = wander(SQUARE, 3);
        double x = 5.5, z = 5.5;
        Set<Integer> quadrants = new HashSet<>();
        for (int hop = 0; hop < 25; hop++) {
            waitUntilReady(wander);
            ZoneWander.Spot spot = wander.chooseTarget(shape, x, 64, z, FLAT);
            x = spot.x() + 0.5;
            z = spot.z() + 0.5;
            quadrants.add((spot.x() < 30 ? 0 : 1) + (spot.z() < 30 ? 0 : 2));
            wander.arrived();
        }
        assertEquals(4, quadrants.size());
    }

    @Test
    void lingersAfterArriving() {
        ZoneWander wander = wander(SQUARE, 1);
        waitUntilReady(wander);
        wander.chooseTarget(ZoneShape.of(SQUARE), 30.5, 64, 30.5, FLAT);
        wander.arrived();

        assertNull(wander.target());
        int waited = 0;
        while (!wander.ready())
            waited++;
        assertTrue(waited >= ZoneWander.MIN_LINGER_TICKS && waited <= ZoneWander.MAX_LINGER_TICKS);
    }

    @Test
    void noStandableGroundYieldsNoTarget() {
        ZoneWander wander = wander(SQUARE, 1);
        waitUntilReady(wander);

        assertNull(wander.chooseTarget(ZoneShape.of(SQUARE), 30.5, 64, 30.5,
                (x, z, min, max, preferred) -> OptionalInt.empty()));
        assertFalse(wander.ready());
    }

    @Test
    void retargetDropsTheTargetAndWalksOnRightAway() {
        ZoneWander wander = wander(SQUARE, 1);
        waitUntilReady(wander);
        wander.chooseTarget(ZoneShape.of(SQUARE), 30.5, 64, 30.5, FLAT);

        wander.retarget();

        assertNull(wander.target());
        assertTrue(wander.ready());
    }

    @Test
    void zoneSpotsAreAskedForTheLowestGroundWithinTheZoneHeight() {
        ZoneShape shape = ZoneShape.of(SQUARE);
        List<int[]> asked = new ArrayList<>();
        wander(SQUARE, 2).chooseTarget(shape, 30.5, 64, 30.5, (x, z, min, max, preferred) -> {
            asked.add(new int[] { min, max, preferred });
            return OptionalInt.of(64);
        });
        assertFalse(asked.isEmpty());
        assertEquals(shape.minFeetY(), asked.getFirst()[0]);
        assertEquals(shape.maxFeetY(), asked.getFirst()[1]);
        assertEquals(shape.minFeetY(), asked.getFirst()[2]);
    }
}
