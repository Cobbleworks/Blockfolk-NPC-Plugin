package dev.blockfolk.gui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.function.BiPredicate;

import org.junit.jupiter.api.Test;

import dev.blockfolk.model.NpcDefinition;
import dev.blockfolk.model.NpcRoute;

class RouteBrowserModelTest {

    private static final BiPredicate<String, NpcRoute> NO_ZONES = (npcKey, zone) -> false;

    @Test
    void npcFoldersAlsoListTheZonesTheNpcUses() {
        NpcRoute patrol = owned("Patrol", "guard");
        NpcRoute market = NpcRoute.createZone("City/Market");
        NpcRoute field = NpcRoute.createZone("Field");
        NpcDefinition guard = NpcDefinition.create("Guard");
        NpcDefinition farmer = NpcDefinition.create("Farmer");
        List<NpcRoute> routes = List.of(market, patrol, field);
        BiPredicate<String, NpcRoute> uses = (npcKey, zone) -> npcKey.equals("farmer")
                || npcKey.equals("guard") && zone == market;

        assertEquals(List.of("patrol", "zones/city/market"),
                RouteBrowserModel.entries(routes, List.of(guard, farmer), "npc:guard", uses).stream()
                        .map(RouteBrowserModel.Entry::label).toList());
        List<RouteBrowserModel.Entry> root = RouteBrowserModel.entries(routes, List.of(guard, farmer), "", uses);
        assertEquals(List.of("Zones", "Guard", "Farmer"), root.stream().map(RouteBrowserModel.Entry::label).toList());
        assertEquals(2, root.get(1).childCount());
        assertEquals(2, root.get(2).childCount());
    }

    @Test
    void groupsRoutesByOwnerEvenWhenNoActionReferencesThem() {
        NpcRoute patrol = owned("Patrol", "guard");
        NpcRoute sharedName = owned("Village/Shared", "merchant");
        NpcRoute legacy = NpcRoute.create("Unused");
        NpcDefinition guard = NpcDefinition.create("Guard");
        NpcDefinition merchant = NpcDefinition.create("Merchant");
        NpcDefinition stationary = NpcDefinition.create("Stationary");

        List<RouteBrowserModel.Entry> root = RouteBrowserModel.entries(List.of(patrol, sharedName, legacy),
                List.of(guard, merchant, stationary), "", NO_ZONES);
        assertEquals(List.of("Zones", "Guard", "Merchant", "unused"),
                root.stream().map(RouteBrowserModel.Entry::label).toList());
        assertTrue(root.get(0).zonesFolder());
        assertTrue(root.get(1).npcFolder());
        assertTrue(root.get(2).npcFolder());
        assertFalse(root.get(3).folder());
        assertEquals(1, root.get(1).childCount());
        assertEquals(1, root.get(2).childCount());
    }

    @Test
    void eachNpcFolderOnlyContainsItsOwnRoutes() {
        NpcRoute patrol = owned("Patrol", "guard");
        NpcRoute market = owned("Market", "merchant");
        List<NpcDefinition> definitions = List.of(NpcDefinition.create("Guard"), NpcDefinition.create("Merchant"));

        assertEquals(List.of("patrol"),
                RouteBrowserModel.entries(List.of(patrol, market), definitions, "npc:guard", NO_ZONES).stream()
                        .map(RouteBrowserModel.Entry::label).toList());
        assertEquals(List.of("market"),
                RouteBrowserModel.entries(List.of(patrol, market), definitions, "npc:merchant", NO_ZONES).stream()
                        .map(RouteBrowserModel.Entry::label).toList());
    }

    @Test
    void zonesLiveInTheirOwnFolderNotAtTheRootOrUnderNpcs() {
        NpcRoute patrol = owned("Patrol", "guard");
        NpcRoute market = new NpcRoute("zones/market", true);
        NpcRoute legacyZone = new NpcRoute("guard/square", true);
        List<NpcRoute> routes = List.of(patrol, market, legacyZone);
        List<NpcDefinition> definitions = List.of(NpcDefinition.create("Guard"));

        List<RouteBrowserModel.Entry> root = RouteBrowserModel.entries(routes, definitions, "", NO_ZONES);
        assertEquals(List.of("Zones", "Guard"), root.stream().map(RouteBrowserModel.Entry::label).toList());
        assertEquals(2, root.getFirst().childCount());
        assertEquals(List.of("zones/market", "guard/square"),
                RouteBrowserModel.entries(routes, definitions, RouteBrowserModel.ZONES_FOLDER, NO_ZONES).stream()
                        .map(RouteBrowserModel.Entry::label).toList());
        assertEquals(List.of("patrol"), RouteBrowserModel.entries(routes, definitions, "npc:guard", NO_ZONES).stream()
                .map(RouteBrowserModel.Entry::label).toList());
    }

    @Test
    void zoneGroupsComeFirstThenUngroupedZones() {
        NpcRoute square = NpcRoute.createZone("City/Marktplatz-Zone");
        NpcRoute entry = NpcRoute.createZone("City/Street-Entry");
        NpcRoute docks = NpcRoute.createZone("City/Harbour/Docks");
        NpcRoute field = NpcRoute.createZone("Field");
        NpcRoute forest = NpcRoute.createZone("Forest/Clearing");
        List<NpcRoute> routes = List.of(field, square, entry, docks, forest);

        List<RouteBrowserModel.Entry> zones = RouteBrowserModel.entries(routes, List.of(),
                RouteBrowserModel.ZONES_FOLDER, NO_ZONES);
        assertEquals(List.of("city", "forest", "zones/field"),
                zones.stream().map(RouteBrowserModel.Entry::label).toList());
        assertTrue(zones.get(0).zoneGroup());
        assertFalse(zones.get(0).zonesFolder());
        assertEquals(3, zones.get(0).childCount());
        assertEquals(1, zones.get(1).childCount());
        assertEquals(5, RouteBrowserModel.entries(routes, List.of(), "", NO_ZONES).getFirst().childCount());

        String city = zones.get(0).path();
        assertEquals(List.of("harbour", "zones/city/marktplatz-zone", "zones/city/street-entry"), RouteBrowserModel
                .entries(routes, List.of(), city, NO_ZONES).stream().map(RouteBrowserModel.Entry::label).toList());
        assertEquals("Zones/city", "Zones/" + RouteBrowserModel.zoneGroup(city));
        assertEquals(RouteBrowserModel.ZONES_FOLDER, RouteBrowserModel.parent(city));
        assertEquals(city, RouteBrowserModel.parent(RouteBrowserModel.zoneGroupFolder("city/harbour")));
        assertEquals("", RouteBrowserModel.parent(RouteBrowserModel.ZONES_FOLDER));
        assertEquals("", RouteBrowserModel.parent("npc:guard"));
    }

    @Test
    void routePickerBackLeadsUpAGroupThenToItsTopLevel() {
        String city = RouteBrowserModel.zoneGroupFolder("city");
        assertEquals("", RouteBrowserModel.pickerParent(city));
        assertEquals(city, RouteBrowserModel.pickerParent(RouteBrowserModel.zoneGroupFolder("city/harbour")));

        NpcRoute docks = NpcRoute.createZone("City/Harbour/Docks");
        NpcRoute field = NpcRoute.createZone("Field");
        assertEquals(List.of("city", "zones/field"), RouteBrowserModel.zoneEntries(List.of(field, docks), "").stream()
                .map(RouteBrowserModel.Entry::label).toList());
    }

    private static NpcRoute owned(String name, String owner) {
        NpcRoute route = NpcRoute.create(name);
        route.setOwnerKey(owner);
        return route;
    }
}
