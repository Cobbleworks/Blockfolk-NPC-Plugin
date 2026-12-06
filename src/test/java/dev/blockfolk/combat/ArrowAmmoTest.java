package dev.blockfolk.combat;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.Test;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ArrowAmmoTest {

    @Test
    void findsTheFirstTippedOrSpectralArrowAndSkipsPlainOnes() {
        ItemStack[] contents = { item(Material.ARROW), null, item(Material.BREAD), item(Material.SPECTRAL_ARROW),
                item(Material.TIPPED_ARROW) };
        assertEquals(3, ArrowAmmo.findSlot(contents));
    }

    @Test
    void plainArrowsAloneAreNotAmmo() {
        assertEquals(-1, ArrowAmmo.findSlot(new ItemStack[] { item(Material.ARROW), null }));
        assertEquals(-1, ArrowAmmo.findSlot(null));
    }

    private static ItemStack item(Material type) {
        ItemStack item = mock(ItemStack.class);
        when(item.getType()).thenReturn(type);
        when(item.isEmpty()).thenReturn(false);
        return item;
    }
}
