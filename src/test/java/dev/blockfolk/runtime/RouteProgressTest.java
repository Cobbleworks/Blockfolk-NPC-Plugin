package dev.blockfolk.runtime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;

import org.bukkit.Location;
import org.bukkit.World;
import org.junit.jupiter.api.Test;

import dev.blockfolk.model.BehaviourAction;
import dev.blockfolk.model.BehaviourActionType;
import dev.blockfolk.model.RouteLayout;
import dev.blockfolk.model.RouteMode;
import dev.blockfolk.model.RoutePoint;

class RouteProgressTest {

    private static final World WORLD = (World) Proxy.newProxyInstance(World.class.getClassLoader(),
            new Class<?>[]{World.class}, (proxy, method, arguments) -> switch (method.getName()) {
                case "getName", "toString" -> "world";
                case "hashCode" -> 1;
                case "equals" -> proxy == arguments[0];
                default -> throw new UnsupportedOperationException(method.getName());
            });

    /** A straight street: x = 0, 10, 20, 30, 40. */
    private final List<RoutePoint> street = List.of(point(0, 0), point(10, 0), point(20, 0), point(30, 0),
            point(40, 0));
    /** A 20x20 square with a point every 10 blocks. */
    private final List<RoutePoint> square = List.of(point(0, 0), point(10, 0), point(20, 0), point(20, 10),
            point(20, 20), point(10, 20), point(0, 20), point(0, 10));

    @Test
    void lineJoinedMidRouteVisitsEveryPointBackAndForth() {
        // Regression: starting near x=20 used to order 20,10,0,30,40 and skip
        // x=30 for good once Go Back was put on both ends.
        RouteProgress progress = progress(street, at(21, 0));

        assertEquals(List.of(20, 30, 40, 30, 20, 10, 0, 10, 20, 30, 40, 30), walk(progress, 12));
    }

    @Test
    void lineHeadsForTheFartherEndFirst() {
        assertEquals(List.of(10, 20, 30, 40, 30), walk(progress(street, at(9, 0)), 5));
        assertEquals(List.of(30, 20, 10, 0, 10), walk(progress(street, at(31, 0)), 5));
    }

    @Test
    void lineHeadsForTheEndThatPausesTheRoute() {
        List<RoutePoint> points = new ArrayList<>(street);
        points.set(0,
                points.get(0).withActions(List.of(new BehaviourAction(BehaviourActionType.STOP_NAVIGATION, null))));

        // The farther end would be x=40; the pausing end wins.
        assertEquals(List.of(10, 0, 10, 20), walk(progress(points, at(9, 0)), 4));
    }

    @Test
    void closedShapeLoops() {
        RouteProgress progress = progress(square, at(0, 0));

        List<String> visited = walkXz(progress, 9);

        assertEquals(List.of("0,0", "0,10", "0,20", "10,20", "20,20", "20,10", "20,0", "10,0", "0,0"), visited);
    }

    @Test
    void unreachableClosingLegTurnsTheLoopIntoALine() {
        RouteProgress progress = progress(square, at(0, 0));
        walkXz(progress, 8); // reaches 10,0, the far end; next target is 0,0
        assertTrue(progress.onClosingLeg());

        progress.stalled(at(10, 0));

        assertEquals("20,0", xz(progress.targetPoint()));
        assertFalse(progress.onClosingLeg());
        // Back at the first end it turns again instead of retrying the gap.
        assertEquals(List.of("20,0", "20,10", "20,20", "10,20", "0,20", "0,10", "0,0", "0,10"), walkXz(progress, 8));
    }

    @Test
    void turnAroundOnAPointWalksBackTheWayItCame() {
        RouteProgress progress = progress(street, at(1, 0));
        assertEquals(List.of(0, 10, 20), walk(progress, 3));

        progress.reverse(at(20, 0));

        assertEquals(List.of(10, 0, 10), walk(progress, 3));
    }

    @Test
    void turnAroundAtALineEndKeepsWalkingBack() {
        RouteProgress progress = progress(street, at(1, 0));
        walk(progress, 5); // reached x=40, already turned toward 30

        progress.reverse(at(40, 0));

        assertEquals(30, progress.targetPoint().x());
    }

    @Test
    void turnAroundPartWayAlongALegReturnsToThePointItLeft() {
        RouteProgress progress = progress(street, at(1, 0));
        walk(progress, 2); // reached 10, heading to 20

        progress.reverse(at(15, 0));

        assertEquals(List.of(10, 0, 10), walk(progress, 3));
    }

    @Test
    void turnAroundOnAnEndPointStopsAClosedShapeFromLooping() {
        List<RoutePoint> points = new ArrayList<>(square);
        // The layout runs (0,0) ... (10,0): put Turn Around on the (10,0) end.
        points.set(1, points.get(1).withActions(List.of(new BehaviourAction(BehaviourActionType.GO_BACK, null))));

        RouteProgress progress = progress(points, at(20, 20));
        List<String> visited = walkXz(progress, 6);

        assertEquals(List.of("20,20", "10,20", "0,20", "0,10", "0,0", "0,10"), visited);
    }

    @Test
    void failedLegSkipsToTheNearestReachablePoint() {
        RouteProgress progress = progress(street, at(1, 0));
        walk(progress, 2); // reached 10, heading to 20

        progress.stalled(at(10, 0));

        assertEquals(0, progress.targetPoint().x());
        progress.arrived();
        assertEquals(10, progress.targetPoint().x());
    }

    @Test
    void exhaustsAlternativesBeforeWaitingToRetry() {
        List<RoutePoint> points = List.of(point(0, 0), point(10, 0), point(20, 0));
        RouteProgress progress = progress(points, at(1, 0));
        progress.arrived(); // reached 0, heading to 10

        progress.stalled(at(0, 0));
        assertEquals(20, progress.targetPoint().x());
        progress.stalled(at(0, 0));
        for (int tick = 0; tick < 99; tick++) {
            assertFalse(progress.ready(at(0, 0)));
        }
        assertTrue(progress.ready(at(0, 0)));
        assertEquals(10, progress.targetPoint().x());
    }

    @Test
    void onePointRouteStaysHandledAfterArriving() {
        RouteProgress progress = progress(List.of(point(5, 5)), at(0, 0));

        progress.arrived();

        assertTrue(progress.targetHandled());
        assertEquals(5, progress.targetPoint().x());
    }

    @Test
    void onceWalksToTheEndAndStops() {
        RouteProgress progress = progress(street, RouteMode.ONCE, false, at(0, 0));
        progress.departFrom(at(0, 0));

        assertEquals(List.of(10, 20, 30, 40), walkUntilFinished(progress));
        assertTrue(progress.targetHandled());
        assertEquals(40, progress.targetPoint().x());
    }

    @Test
    void onceJoinedMidRouteStillHeadsForTheEnd() {
        // The farther end would be x=0; a Once route always goes to its End.
        assertEquals(List.of(30, 40), walkUntilFinished(progress(street, RouteMode.ONCE, false, at(31, 0))));
    }

    @Test
    void flippedOnceRunsTheOtherWay() {
        RouteProgress progress = progress(street, RouteMode.ONCE, true, at(40, 0));
        progress.departFrom(at(40, 0));

        assertEquals(List.of(30, 20, 10, 0), walkUntilFinished(progress));
    }

    @Test
    void onceStartedAtItsEndIsAlreadyDone() {
        RouteProgress progress = progress(street, RouteMode.ONCE, false, at(40, 0));
        progress.departFrom(at(40, 0));

        assertTrue(progress.finished());
    }

    @Test
    void thereAndBackReturnsToTheStartAndStops() {
        RouteProgress progress = progress(street, RouteMode.THERE_AND_BACK, false, at(0, 0));
        progress.departFrom(at(0, 0));

        assertEquals(List.of(10, 20, 30, 40, 30, 20, 10, 0), walkUntilFinished(progress));
    }

    @Test
    void turnAroundOnAFinishedOnceWalksItBack() {
        RouteProgress progress = progress(street, RouteMode.ONCE, false, at(0, 0));
        progress.departFrom(at(0, 0));
        walkUntilFinished(progress);

        progress.reverse(at(40, 0));

        assertFalse(progress.finished());
        assertEquals(List.of(30, 20, 10, 0), walkUntilFinished(progress));
    }

    @Test
    void autoSpawnOnAPausePointStillArrivesThere() {
        List<RoutePoint> points = pausedAtStart(street);
        RouteProgress progress = progress(points, at(0, 0));

        // No departFrom: the NPC arrives at x=0 first, where Pause Route runs.
        assertEquals(0, progress.targetPoint().x());
    }

    @Test
    void autoStartedOnAPausePointSetsOffAndComesBack() {
        List<RoutePoint> points = pausedAtStart(street);
        RouteProgress progress = progress(points, at(0, 0));

        progress.departFrom(at(0, 0));

        assertEquals(List.of(10, 20, 30, 40, 30, 20, 10, 0), walk(progress, 8));
        assertFalse(progress.finished());
    }

    @Test
    void departFromAwayFromThePointChangesNothing() {
        RouteProgress progress = progress(street, RouteMode.ONCE, false, at(4, 0));

        progress.departFrom(at(4, 0));

        assertEquals(0, progress.targetPoint().x());
    }

    @Test
    void loopModeLoopsAnOpenShape() {
        RouteProgress progress = progress(street, RouteMode.LOOP, false, at(0, 0));

        assertEquals(List.of(0, 10, 20, 30, 40, 0, 10), walk(progress, 7));
    }

    @Test
    void backAndForthModeKeepsAClosedShapeFromLooping() {
        RouteProgress progress = progress(square, RouteMode.BACK_AND_FORTH, false, at(20, 20));

        assertEquals(List.of("20,20", "10,20", "0,20", "0,10", "0,0", "0,10"), walkXz(progress, 6));
    }

    @Test
    void aChangedModeNoLongerMatches() {
        RouteProgress progress = progress(street, at(0, 0));

        assertTrue(progress.matches("route", street, RouteLayout.of(street)));
        assertFalse(progress.matches("route", street, RouteLayout.of(street, RouteMode.ONCE, false)));
    }

    private static List<RoutePoint> pausedAtStart(List<RoutePoint> source) {
        List<RoutePoint> points = new ArrayList<>(source);
        points.set(0,
                points.get(0).withActions(List.of(new BehaviourAction(BehaviourActionType.STOP_NAVIGATION, null))));
        return points;
    }

    private static List<Integer> walkUntilFinished(RouteProgress progress) {
        List<Integer> visited = new ArrayList<>();
        for (int step = 0; step < 50 && !progress.finished(); step++) {
            visited.add(progress.targetPoint().x());
            progress.arrived();
        }
        assertTrue(progress.finished());
        return visited;
    }

    private static RouteProgress progress(List<RoutePoint> points, Location start) {
        return new RouteProgress("route", points, RouteLayout.of(points), start);
    }

    private static RouteProgress progress(List<RoutePoint> points, RouteMode mode, boolean reversed,
            Location start) {
        return new RouteProgress("route", points, RouteLayout.of(points, mode, reversed), start);
    }

    /**
     * Arrives at the next {@code count} targets and returns their x coordinates.
     */
    private static List<Integer> walk(RouteProgress progress, int count) {
        List<Integer> visited = new ArrayList<>();
        for (int step = 0; step < count; step++) {
            visited.add(progress.targetPoint().x());
            progress.arrived();
        }
        return visited;
    }

    private static List<String> walkXz(RouteProgress progress, int count) {
        List<String> visited = new ArrayList<>();
        for (int step = 0; step < count; step++) {
            visited.add(xz(progress.targetPoint()));
            progress.arrived();
        }
        return visited;
    }

    private static String xz(RoutePoint point) {
        return point.x() + "," + point.z();
    }

    private static RoutePoint point(int x, int z) {
        return new RoutePoint("world", x, 64, z);
    }

    private static Location at(double x, double z) {
        return new Location(WORLD, x + 0.5, 65, z + 0.5);
    }
}
