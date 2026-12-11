package dev.blockfolk.repository;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.File;
import java.util.List;
import java.util.logging.Logger;

import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import dev.blockfolk.model.BehaviourAction;
import dev.blockfolk.model.BehaviourActionType;
import dev.blockfolk.model.BehaviourEvent;
import dev.blockfolk.model.NpcDefinition;
import dev.blockfolk.model.NpcRoute;
import dev.blockfolk.model.RouteMode;
import dev.blockfolk.model.RoutePoint;

class RouteRepositoryTest {

    @TempDir
    File dataFolder;

    private RouteRepository repository() {
        JavaPlugin plugin = mock(JavaPlugin.class);
        when(plugin.getDataFolder()).thenReturn(dataFolder);
        when(plugin.getLogger()).thenReturn(Logger.getLogger("RouteRepositoryTest"));
        return new RouteRepository(plugin);
    }

    private static NpcRoute route(String key, String owner, List<BehaviourAction> pointActions) {
        NpcRoute route = new NpcRoute(key);
        route.setOwnerKey(owner);
        route.addPoint(new RoutePoint("world", 0, 64, 0, pointActions));
        return route;
    }

    @Test
    void copiesPointAtEachOtherAndThePresetKeepsItsRoutes() {
        RouteRepository routes = repository();
        routes.save(route("day", "guard", List.of(new BehaviourAction(BehaviourActionType.SET_ROUTE, "night"))));
        routes.save(route("night", "guard", List.of()));
        NpcDefinition guard = new NpcDefinition("guard");
        guard.setBehaviourActions(BehaviourEvent.MORNING,
                List.of(new BehaviourAction(BehaviourActionType.SET_ROUTE, "day")));
        guard.setBehaviourActions(BehaviourEvent.EVENING,
                List.of(new BehaviourAction(BehaviourActionType.SET_ROUTE, "night")));
        NpcDefinition detached = guard.copyAs("Night Guard");

        routes.copyOwnedRoutes(guard, detached);

        assertEquals("day-night-guard", detached.getBehaviourActions(BehaviourEvent.MORNING).getFirst().value());
        assertEquals("night-night-guard", detached.getBehaviourActions(BehaviourEvent.EVENING).getFirst().value());
        // A waypoint in the copied day route that switched to night now switches to the
        // copied night.
        assertEquals("night-night-guard",
                routes.find("day-night-guard").orElseThrow().getPoints().getFirst().actions().getFirst().value());
        // The preset keeps its own routes untouched.
        assertEquals("day", guard.getBehaviourActions(BehaviourEvent.MORNING).getFirst().value());
    }

    @Test
    void plainDuplicationPointsAtTheMatchingCopies() {
        RouteRepository routes = repository();
        routes.save(route("patrol", "guard", List.of()));
        NpcDefinition guard = new NpcDefinition("guard");
        guard.setBehaviourActions(BehaviourEvent.SPAWN,
                List.of(new BehaviourAction(BehaviourActionType.SET_ROUTE, "patrol")));
        NpcDefinition copy = guard.copyAs("Guard Two");

        routes.copyOwnedRoutes(guard, copy);

        assertEquals("patrol-guard-two", copy.getBehaviourActions(BehaviourEvent.SPAWN).getFirst().value());
    }

    @Test
    void routeModeAndDirectionSurviveReloads() {
        RouteRepository routes = repository();
        NpcRoute errand = route("villager/errand", "villager", List.of());
        errand.setMode(RouteMode.THERE_AND_BACK);
        errand.setReversed(true);
        routes.save(errand);
        routes.save(route("villager/patrol", "villager", List.of()));
        routes.flush();

        RouteRepository reloaded = repository();
        reloaded.loadAll();

        NpcRoute loaded = reloaded.find("villager/errand").orElseThrow();
        assertEquals(RouteMode.THERE_AND_BACK, loaded.getMode());
        assertEquals(true, loaded.isReversed());
        NpcRoute patrol = reloaded.find("villager/patrol").orElseThrow();
        assertEquals(RouteMode.AUTO, patrol.getMode());
        assertEquals(false, patrol.isReversed());
    }

    @Test
    void zonesKeepTheirKindAndCornerOrderAcrossReloads() {
        RouteRepository routes = repository();
        NpcRoute zone = new NpcRoute("villager/square", true);
        zone.setOwnerKey("villager");
        zone.addPoint(new RoutePoint("world", 0, 64, 0));
        zone.addPoint(new RoutePoint("world", 10, 64, 0));
        zone.addPoint(new RoutePoint("world", 10, 64, 10));
        zone.addPoint(new RoutePoint("world", 0, 64, 10));
        routes.save(zone);
        routes.save(route("villager/street", "villager", List.of()));
        routes.flush();

        RouteRepository reloaded = repository();
        reloaded.loadAll();

        NpcRoute loaded = reloaded.find("villager/square").orElseThrow();
        assertEquals(true, loaded.isZone());
        assertEquals(zone.getPoints(), loaded.getPoints());
        assertEquals(false, reloaded.find("villager/street").orElseThrow().isZone());
    }

    @Test
    void zoneGroupsSurviveReloadsAndOldSlashNamesBecomeGroups() throws Exception {
        java.nio.file.Files.writeString(new File(dataFolder, "routes.yml").toPath(), """
                routes:
                  zones/city/market:
                    display-name: city/Market
                    kind: zone
                    points: {}
                """);
        RouteRepository routes = repository();
        routes.loadAll();
        NpcRoute legacy = routes.find("zones/city/market").orElseThrow();
        assertEquals("city", legacy.getFolder());
        assertEquals("Market", legacy.getDisplayName());

        legacy.rename("harbour/Market");
        routes.save(legacy);
        routes.flush();
        RouteRepository reloaded = repository();
        reloaded.loadAll();
        assertEquals("harbour", reloaded.find("zones/city/market").orElseThrow().getFolder());
    }

    @Test
    void zonesFromBeforeTheyWereGlobalLoseTheirOwner() throws Exception {
        java.nio.file.Files.writeString(new File(dataFolder, "routes.yml").toPath(), """
                routes:
                  villager/square:
                    display-name: Square
                    owner: villager
                    kind: zone
                    points: {}
                """);
        RouteRepository routes = repository();
        routes.loadAll();

        NpcRoute zone = routes.find("villager/square").orElseThrow();
        assertEquals(true, zone.isZone());
        assertEquals(null, zone.getOwnerKey());
    }

    @Test
    void ownershipMigrationLeavesZonesGlobal() {
        RouteRepository routes = repository();
        routes.save(new NpcRoute("zones/market", true));
        NpcDefinition baker = new NpcDefinition("baker");
        baker.setBehaviourActions(BehaviourEvent.MORNING,
                List.of(new BehaviourAction(BehaviourActionType.SET_ROUTE, "zones/market")));
        NpcDefinition guard = new NpcDefinition("guard");
        guard.setBehaviourActions(BehaviourEvent.MORNING,
                List.of(new BehaviourAction(BehaviourActionType.SET_ROUTE, "zones/market")));

        routes.migrateOwnership(List.of(baker, guard), ignored -> {
        });

        assertEquals(1, routes.findAll().size());
        assertEquals(null, routes.find("zones/market").orElseThrow().getOwnerKey());
        assertEquals("zones/market", guard.getBehaviourActions(BehaviourEvent.MORNING).getFirst().value());
    }

    @Test
    void detachingKeepsPointingAtTheSharedZone() {
        RouteRepository routes = repository();
        routes.save(new NpcRoute("zones/market", true));
        NpcDefinition baker = new NpcDefinition("baker");
        baker.setBehaviourActions(BehaviourEvent.MORNING,
                List.of(new BehaviourAction(BehaviourActionType.SET_ROUTE, "zones/market")));
        NpcDefinition detached = baker.copyAs("Night Baker");

        routes.copyOwnedRoutes(baker, detached);

        assertEquals(1, routes.findAll().size());
        assertEquals("zones/market", detached.getBehaviourActions(BehaviourEvent.MORNING).getFirst().value());
    }
}
