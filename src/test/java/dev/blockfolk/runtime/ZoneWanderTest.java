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

import org.junit.jupiter.api.Test;

import dev.blockfolk.model.RoutePoint;
import dev.blockfolk.model.ZoneShape;

class ZoneWanderTest {

    private static final ZoneWander.Ground FLAT = (x, z, min, max) -> OptionalInt.of(64);
    private static final List<RoutePoint> SQUARE = List.of(new RoutePoint("world", 0, 63, 0),
            new RoutePoint("world", 60, 63, 0), new RoutePoint("world", 60, 63, 60),
            new RoutePoint("world", 0, 63, 60));

    private static ZoneWander wander(long seed) {
        return new ZoneWander("plaza", SQUARE, new Random(seed));
    }

    private static void waitUntilReady(ZoneWander wander) {
        for (int tick = 0; tick < 1000 && !wander.ready(); tick++) {
        }
    }

    @Test
    void picksSpotsInsideTheZoneAtAWalkingDistance() {
        ZoneShape shape = ZoneShape.of(SQUARE);
        for (long seed = 0; seed < 50; seed++) {
            ZoneWander wander = wander(seed);
            ZoneWander.Spot spot = wander.chooseTarget(shape, 30.5, 30.5, FLAT);

            assertNotNull(spot);
            assertTrue(shape.contains(spot.x(), spot.z()));
            assertEquals(64, spot.y());
            double distance = Math.sqrt(spot.horizontalDistanceSquared(30.5, 30.5));
            assertTrue(distance >= ZoneWander.MIN_HOP && distance <= ZoneWander.MAX_HOP, "hop " + distance);
        }
    }

    @Test
    void npcOutsideWalksInAtTheNearSide() {
        ZoneShape shape = ZoneShape.of(SQUARE);
        ZoneWander wander = wander(7);

        ZoneWander.Spot spot = wander.chooseTarget(shape, -40.0, 30.0, FLAT);

        assertNotNull(spot);
        assertTrue(spot.x() < 30, "entered at x " + spot.x());
    }

    @Test
    void wanderingCoversTheWholeArea() {
        ZoneShape shape = ZoneShape.of(SQUARE);
        ZoneWander wander = wander(3);
        double x = 5.5, z = 5.5;
        Set<Integer> quadrants = new HashSet<>();
        for (int hop = 0; hop < 20; hop++) {
            waitUntilReady(wander);
            ZoneWander.Spot spot = wander.chooseTarget(shape, x, z, FLAT);
            x = spot.x() + 0.5;
            z = spot.z() + 0.5;
            quadrants.add((spot.x() < 30 ? 0 : 1) + (spot.z() < 30 ? 0 : 2));
            wander.arrived();
        }
        assertEquals(4, quadrants.size());
    }

    @Test
    void lingersAfterArriving() {
        ZoneWander wander = wander(1);
        waitUntilReady(wander);
        wander.chooseTarget(ZoneShape.of(SQUARE), 30.5, 30.5, FLAT);
        wander.arrived();

        assertNull(wander.target());
        int waited = 0;
        while (!wander.ready())
            waited++;
        assertTrue(waited >= ZoneWander.MIN_LINGER_TICKS && waited <= ZoneWander.MAX_LINGER_TICKS);
    }

    @Test
    void noStandableGroundYieldsNoTarget() {
        ZoneWander wander = wander(1);
        waitUntilReady(wander);

        assertNull(wander.chooseTarget(ZoneShape.of(SQUARE), 30.5, 30.5, (x, z, min, max) -> OptionalInt.empty()));
        assertFalse(wander.ready());
    }

    @Test
    void retargetDropsTheTargetAndWalksOnRightAway() {
        ZoneWander wander = wander(1);
        waitUntilReady(wander);
        wander.chooseTarget(ZoneShape.of(SQUARE), 30.5, 30.5, FLAT);

        wander.retarget();

        assertNull(wander.target());
        assertTrue(wander.ready());
    }

    @Test
    void groundIsAskedWithinTheZoneHeight() {
        ZoneShape shape = ZoneShape.of(SQUARE);
        List<int[]> asked = new ArrayList<>();
        wander(2).chooseTarget(shape, 30.5, 30.5, (x, z, min, max) -> {
            asked.add(new int[] { min, max });
            return OptionalInt.of(64);
        });
        assertFalse(asked.isEmpty());
        assertEquals(shape.minFeetY(), asked.getFirst()[0]);
        assertEquals(shape.maxFeetY(), asked.getFirst()[1]);
    }
}
