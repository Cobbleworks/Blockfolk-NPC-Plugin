package dev.blockfolk.gui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.bukkit.Location;
import org.bukkit.World;
import org.junit.jupiter.api.Test;

import dev.blockfolk.model.NpcInstance;

class VariantGuiServiceTest {

    @Test
    void firstVariantIsMainAndTheOthersAreNumberedFromOne() {
        World world = mock(World.class);
        when(world.getName()).thenReturn("town");
        NpcInstance main = new NpcInstance(UUID.randomUUID(), "guard", new Location(world, 0, 64, 0));
        NpcInstance second = new NpcInstance(UUID.randomUUID(), "guard", new Location(world, 0, 64, 0));

        assertEquals("Main", VariantGuiService.variantName(main, 0));
        assertEquals("Variant 1", VariantGuiService.variantName(second, 1));
        second.setLabel("North Gate");
        assertEquals("North Gate", VariantGuiService.variantName(second, 1));
    }

    @Test
    void nearestVariantsInTheViewersWorldComeFirstAndOtherWorldsKeepTheirOrder() {
        World town = mock(World.class);
        World nether = mock(World.class);
        Location viewer = new Location(town, 0, 64, 0);
        Map<String, Location> where = Map.of(
                "far", new Location(town, 100, 64, 0),
                "netherA", new Location(nether, 1, 64, 0),
                "near", new Location(town, 5, 64, 0),
                "netherB", new Location(nether, 0, 64, 0),
                "mid", new Location(town, 0, 64, 30));

        List<String> sorted = VariantGuiService.nearestFirst(List.of("far", "netherA", "near", "netherB", "mid"),
                where::get, viewer);

        assertEquals(List.of("near", "mid", "far", "netherA", "netherB"), sorted);
    }

    @Test
    void distanceTextNamesTheWorldWhenItIsNotTheViewers() {
        World town = mock(World.class);
        World nether = mock(World.class);
        Location viewer = new Location(town, 0, 64, 0);

        assertEquals("12 blocks away", VariantGuiService.distanceText(new Location(town, 12, 64, 0), "town", viewer));
        assertEquals("Right here", VariantGuiService.distanceText(new Location(town, 1, 64, 0), "town", viewer));
        assertEquals("In nether", VariantGuiService.distanceText(new Location(nether, 0, 64, 0), "nether", viewer));
        assertEquals("In nether", VariantGuiService.distanceText(null, "nether", viewer));
    }
}
