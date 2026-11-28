package dev.blockfolk.runtime;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.Test;

import dev.blockfolk.model.BehaviourAction;
import dev.blockfolk.model.BehaviourActionType;
import dev.blockfolk.model.RoutePoint;

class RouteLegStoreTest {

    private final RoutePoint first = new RoutePoint("world", 0, 64, 0);
    private final RoutePoint second = new RoutePoint("world", 10, 64, 0);
    private final List<RoutePoint> points = List.of(first, second);
    private final AtomicLong now = new AtomicLong();
    private final RouteLegStore store = new RouteLegStore(now::get);

    @Test
    void legsAreDirectional() {
        store.record("route", points, first, second, false);

        assertEquals(RouteLegStore.Reach.BLOCKED, store.status("route", points, first, second));
        assertEquals(RouteLegStore.Reach.UNKNOWN, store.status("route", points, second, first));
    }

    @Test
    void resultsExpire() {
        store.record("route", points, first, second, false);

        now.set(RouteLegStore.RESULT_LIFETIME_MILLIS + 1);

        assertEquals(RouteLegStore.Reach.UNKNOWN, store.status("route", points, first, second));
    }

    @Test
    void movingPointsDropsResultsButActionsDoNot() {
        store.record("route", points, first, second, true);
        List<RoutePoint> withAction = List.of(
                first.withActions(List.of(new BehaviourAction(BehaviourActionType.WAIT, "2"))), second);
        assertEquals(RouteLegStore.Reach.REACHABLE, store.status("route", withAction, first, second));

        List<RoutePoint> moved = List.of(first, new RoutePoint("world", 12, 64, 0));
        assertEquals(RouteLegStore.Reach.UNKNOWN, store.status("route", moved, first, second));
        assertEquals(RouteLegStore.Reach.UNKNOWN, store.status("route", points, first, second));
    }
}
