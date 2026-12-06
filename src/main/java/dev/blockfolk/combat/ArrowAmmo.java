package dev.blockfolk.combat;

import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;

/**
 * Special arrows an archer NPC shoots from its inventory. Plain arrows are
 * endless, so only tipped and spectral arrows are taken from the inventory and
 * used up.
 */
public final class ArrowAmmo {

    private ArrowAmmo() {
    }

    public static boolean isSpecialArrow(ItemStack item) {
        return item != null && !item.isEmpty()
                && (item.getType() == Material.TIPPED_ARROW || item.getType() == Material.SPECTRAL_ARROW);
    }

    /** The first inventory slot holding a tipped or spectral arrow; -1 if none. */
    public static int findSlot(ItemStack[] contents) {
        if (contents == null)
            return -1;
        for (int slot = 0; slot < contents.length; slot++) {
            if (isSpecialArrow(contents[slot]))
                return slot;
        }
        return -1;
    }
}
