package dev.blockfolk.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;

import org.junit.jupiter.api.Test;

class RouteLayoutTest {

    @Test
    void modesOverrideTheShape() {
        List<RoutePoint> street = points(0, 0, 10, 0, 20, 0, 30, 0);
        List<RoutePoint> square = points(0, 0, 10, 0, 10, 10, 0, 10);

        assertTrue(RouteLayout.of(street, RouteMode.LOOP, false).loops());
        assertFalse(RouteLayout.of(square, RouteMode.BACK_AND_FORTH, false).loops());
        assertFalse(RouteLayout.of(square, RouteMode.ONCE, false).loops());
        assertFalse(RouteLayout.of(points(0, 0, 5, 0), RouteMode.LOOP, false).loops());
    }

    @Test
    void directionalRoutesHeadForTheirEndAndCanBeFlipped() {
        List<RoutePoint> street = points(0, 0, 10, 0, 20, 0, 30, 0);
        RouteLayout once = RouteLayout.of(street, RouteMode.ONCE, false);
        RouteLayout flipped = RouteLayout.of(street, RouteMode.ONCE, true);

        assertTrue(once.directional());
        assertEquals(1, once.entryDirection(3));
        assertEquals(List.of(30, 20, 10, 0), flipped.points().stream().map(RoutePoint::x).toList());
        // Auto routes have no direction to flip.
        assertEquals(List.of(0, 10, 20, 30),
                RouteLayout.of(street, RouteMode.AUTO, true).points().stream().map(RoutePoint::x).toList());
    }

    @Test
    void storedModeNamesRoundTrip() {
        for (RouteMode mode : RouteMode.values())
            assertEquals(mode, RouteMode.fromStored(mode.storedName()));
        assertEquals(RouteMode.AUTO, RouteMode.fromStored(null));
        assertEquals(RouteMode.AUTO, RouteMode.fromStored("sideways"));
        assertEquals(RouteMode.THERE_AND_BACK, RouteMode.fromStored("THERE_AND_BACK"));
    }

    @Test
    void straightStreetIsALine() {
        RouteLayout layout = RouteLayout.of(points(0, 0, 40, 0, 10, 0, 30, 0, 20, 0));

        assertFalse(layout.closedShape());
        assertEquals(List.of(0, 10, 20, 30, 40), layout.points().stream().map(RoutePoint::x).toList());
    }

    @Test
    void closedSquareLoops() {
        RouteLayout layout = RouteLayout.of(points(0, 0, 10, 0, 20, 0, 20, 10, 20, 20, 10, 20, 0, 20, 0, 10));

        assertTrue(layout.closedShape());
        assertTrue(layout.loops());
    }

    @Test
    void uShapeWithEndsCloseTogetherLoops() {
        // Street around a block: ends 15 apart, points every 8-10.
        RouteLayout layout = RouteLayout.of(points(0, 0, 0, 10, 0, 20, 8, 25, 16, 20, 16, 10, 15, 0));

        assertTrue(layout.closedShape());
    }

    @Test
    void longOpenArcIsALine() {
        RouteLayout layout = RouteLayout.of(points(0, 0, 10, 2, 20, 6, 30, 12, 40, 20));

        assertFalse(layout.closedShape());
    }

    @Test
    void threePointsLoopOnlyAsATriangle() {
        assertTrue(RouteLayout.of(points(0, 0, 10, 0, 5, 9)).closedShape());
        assertFalse(RouteLayout.of(points(0, 0, 10, 0, 10, 10)).closedShape());
        assertFalse(RouteLayout.of(points(0, 0, 10, 0, 20, 0)).closedShape());
    }

    @Test
    void twoPointsAreALine() {
        assertFalse(RouteLayout.of(points(0, 0, 3, 0)).closedShape());
    }

    @Test
    void turnAroundOnAnEndStopsAClosedShapeLooping() {
        List<RoutePoint> square = new ArrayList<>(points(0, 0, 10, 0, 10, 10, 0, 10));
        RouteLayout plain = RouteLayout.of(square);
        RoutePoint end = plain.points().getLast();
        square.replaceAll(point -> point.isSameBlock(end)
                ? point.withActions(List.of(new BehaviourAction(BehaviourActionType.GO_BACK, null)))
                : point);

        RouteLayout withTurn = RouteLayout.of(square);

        assertTrue(withTurn.closedShape());
        assertFalse(withTurn.loops());
    }

    @Test
    void orderDoesNotDependOnPlacementOrder() {
        List<RoutePoint> zigzag = points(0, 0, 8, 3, 16, 0, 24, 3, 32, 0, 40, 3, 48, 0);
        RouteLayout expected = RouteLayout.of(zigzag);
        Random random = new Random(7);
        for (int attempt = 0; attempt < 20; attempt++) {
            List<RoutePoint> shuffled = new ArrayList<>(zigzag);
            Collections.shuffle(shuffled, random);
            assertEquals(expected.points(), RouteLayout.of(shuffled).points());
        }
        assertEquals(List.of(0, 8, 16, 24, 32, 40, 48), expected.points().stream().map(RoutePoint::x).toList());
    }

    @Test
    void entryDirectionPrefersPausingEndThenFartherEnd() {
        List<RoutePoint> street = new ArrayList<>(points(0, 0, 10, 0, 20, 0, 30, 0));
        RouteLayout plain = RouteLayout.of(street);
        assertEquals(1, plain.entryDirection(1));
        assertEquals(-1, plain.entryDirection(2));

        street.set(0,
                street.get(0).withActions(List.of(new BehaviourAction(BehaviourActionType.STOP_NAVIGATION, null))));
        RouteLayout pausing = RouteLayout.of(street);
        assertEquals(-1, pausing.entryDirection(1));
        assertEquals(-1, pausing.entryDirection(2));
    }

    private static List<RoutePoint> points(int... xz) {
        List<RoutePoint> points = new ArrayList<>();
        for (int index = 0; index < xz.length; index += 2)
            points.add(new RoutePoint("world", xz[index], 64, xz[index + 1]));
        return points;
    }
}
