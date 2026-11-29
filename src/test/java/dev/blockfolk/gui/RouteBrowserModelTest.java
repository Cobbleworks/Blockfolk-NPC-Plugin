package dev.blockfolk.gui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

import dev.blockfolk.model.NpcDefinition;
import dev.blockfolk.model.NpcRoute;

class RouteBrowserModelTest {

    @Test
    void groupsRoutesByOwnerEvenWhenNoActionReferencesThem() {
        NpcRoute patrol = owned("Patrol", "guard");
        NpcRoute sharedName = owned("Village/Shared", "merchant");
        NpcRoute legacy = NpcRoute.create("Unused");
        NpcDefinition guard = NpcDefinition.create("Guard");
        NpcDefinition merchant = NpcDefinition.create("Merchant");
        NpcDefinition stationary = NpcDefinition.create("Stationary");

        List<RouteBrowserModel.Entry> root = RouteBrowserModel.entries(List.of(patrol, sharedName, legacy),
                List.of(guard, merchant, stationary), "");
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

        assertEquals(List.of("patrol"), RouteBrowserModel.entries(List.of(patrol, market), definitions, "npc:guard")
                .stream().map(RouteBrowserModel.Entry::label).toList());
        assertEquals(List.of("market"), RouteBrowserModel.entries(List.of(patrol, market), definitions, "npc:merchant")
                .stream().map(RouteBrowserModel.Entry::label).toList());
    }

    @Test
    void zonesLiveInTheirOwnFolderNotAtTheRootOrUnderNpcs() {
        NpcRoute patrol = owned("Patrol", "guard");
        NpcRoute market = new NpcRoute("zones/market", true);
        NpcRoute legacyZone = new NpcRoute("guard/square", true);
        List<NpcRoute> routes = List.of(patrol, market, legacyZone);
        List<NpcDefinition> definitions = List.of(NpcDefinition.create("Guard"));

        List<RouteBrowserModel.Entry> root = RouteBrowserModel.entries(routes, definitions, "");
        assertEquals(List.of("Zones", "Guard"), root.stream().map(RouteBrowserModel.Entry::label).toList());
        assertEquals(2, root.getFirst().childCount());
        assertEquals(List.of("zones/market", "guard/square"),
                RouteBrowserModel.entries(routes, definitions, RouteBrowserModel.ZONES_FOLDER).stream()
                        .map(RouteBrowserModel.Entry::label).toList());
        assertEquals(List.of("patrol"), RouteBrowserModel.entries(routes, definitions, "npc:guard").stream()
                .map(RouteBrowserModel.Entry::label).toList());
    }

    private static NpcRoute owned(String name, String owner) {
        NpcRoute route = NpcRoute.create(name);
        route.setOwnerKey(owner);
        return route;
    }
}
