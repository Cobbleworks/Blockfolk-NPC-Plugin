package dev.blockfolk.model;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NpcRouteTest {
    @Test
    void ownsRoutesIndependentlyOfActionsAndRepointsWaypointActions() {
        NpcRoute route = NpcRoute.create("Patrol");
        route.setOwnerKey("Guard");
        route.addPoint(
                new RoutePoint("world", 0, 64, 0, List.of(new BehaviourAction(BehaviourActionType.SET_ROUTE, "Next"))));

        assertTrue(route.isOwnedBy("guard"));
        assertEquals(java.util.Set.of("next"), route.getReferencedRouteKeys());
        route.replaceRouteReferences("next", "guard/next");
        assertEquals(java.util.Set.of("guard/next"), route.getReferencedRouteKeys());
    }

    @Test
    void layoutIgnoresPlacementOrderAndStartPosition() {
        NpcRoute route = NpcRoute.create("Patrol");
        RoutePoint ten = new RoutePoint("world", 10, 64, 0);
        RoutePoint zero = new RoutePoint("world", 0, 64, 0);
        RoutePoint five = new RoutePoint("world", 5, 64, 0);
        RoutePoint two = new RoutePoint("world", 2, 64, 0);
        List.of(ten, zero, five, two).forEach(route::addPoint);

        assertEquals(List.of(zero, two, five, ten), route.layout().points());
        assertFalse(route.layout().loops());
    }

    @Test
    void layoutIsRecomputedWhenPointsChange() {
        NpcRoute route = NpcRoute.create("Patrol");
        RoutePoint first = new RoutePoint("world", 0, 64, 0);
        RoutePoint second = new RoutePoint("world", 10, 64, 0);
        route.addPoint(first);
        route.addPoint(second);
        RouteLayout before = route.layout();

        RoutePoint waiting = first.withActions(List.of(new BehaviourAction(BehaviourActionType.WAIT, "10.0")));
        route.replacePoint(first, waiting);

        assertEquals(List.of(waiting, second), route.layout().points());
        assertTrue(before != route.layout());
    }

    @Test
    void ignoresDuplicatePointsAndRejectsCrossWorldPoints() {
        NpcRoute route = NpcRoute.create("Patrol");
        RoutePoint point = new RoutePoint("world", 1, 64, 1);

        assertTrue(route.addPoint(point));
        assertFalse(route.addPoint(point));
        assertThrows(IllegalArgumentException.class, () -> route.addPoint(new RoutePoint("nether", 1, 64, 1)));
    }

    @Test
    void identifiesPointsByBlockWhenActionMetadataChanges() {
        NpcRoute route = NpcRoute.create("Patrol");
        RoutePoint regular = new RoutePoint("world", 1, 64, 1);
        route.addPoint(regular);

        RoutePoint withAction = regular.withActions(List.of(new BehaviourAction(BehaviourActionType.WAIT, "10.0")));
        assertTrue(route.replacePoint(regular, withAction));
        assertEquals(withAction.actions(), route.findPoint(regular).orElseThrow().actions());
        assertFalse(route.addPoint(regular));
        assertTrue(route.removePoint(regular));
    }

    @Test
    void routePointDefensivelyCopiesWaypointActions() {
        List<BehaviourAction> source = new java.util.ArrayList<>();
        source.add(new BehaviourAction(BehaviourActionType.WAIT, "2.5"));
        RoutePoint point = new RoutePoint("world", 1, 64, 1, source);

        source.clear();

        assertEquals(List.of(new BehaviourAction(BehaviourActionType.WAIT, "2.5")), point.actions());
        assertThrows(UnsupportedOperationException.class,
                () -> point.actions().add(new BehaviourAction(BehaviourActionType.JUMP, null)));
    }

    @Test
    void acceptsGroupedRouteNamesAndRejectsMalformedGroups() {
        NpcRoute route = NpcRoute.create("Village/Night_Patrol");

        assertEquals("village/night_patrol", route.getKey());
        assertEquals("Village/Night_Patrol", route.getDisplayName());
        assertThrows(IllegalArgumentException.class, () -> NpcRoute.create("village//patrol"));
        assertThrows(IllegalArgumentException.class, () -> NpcRoute.create("../patrol"));
    }

    @Test
    void zonesGroupWithSlashesAndMoveOnRenameWhileTheKeyStays() {
        NpcRoute zone = NpcRoute.createZone("City/Marktplatz-Zone");
        assertEquals("zones/city/marktplatz-zone", zone.getKey());
        assertEquals("city", zone.getFolder());
        assertEquals("Marktplatz-Zone", zone.getDisplayName());

        zone.rename("Market");
        assertEquals("city", zone.getFolder());
        assertEquals("Market", zone.getDisplayName());

        zone.rename("Harbour/Docks/Market");
        assertEquals("harbour/docks", zone.getFolder());

        zone.rename("/Market");
        assertEquals("", zone.getFolder());
        assertEquals("zones/city/marktplatz-zone", zone.getKey());
        assertThrows(IllegalArgumentException.class, () -> zone.rename("city/"));
        assertEquals("", NpcRoute.createZone("Square").getFolder());
    }

    @Test
    void routesHaveNoGroupAndKeepSlashesInTheirName() {
        NpcRoute route = NpcRoute.create("Patrol");
        route.setFolder("city");
        route.rename("Night/Patrol");
        assertEquals("", route.getFolder());
        assertEquals("Night/Patrol", route.getDisplayName());
    }
}
