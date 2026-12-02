package dev.blockfolk.gui;

import java.util.List;

import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;

import dev.blockfolk.model.LootTier;
import dev.blockfolk.model.NpcInventory;
import dev.blockfolk.util.LegacyText;

/**
 * Shows an NPC inventory as its four drop-chance rows, each led by its tier
 * icon, in the first {@link NpcInventory#LAYOUT_SIZE} slots of a menu.
 */
public final class InventoryRows {

    private InventoryRows() {
    }

    /** Puts the tier icons and {@code contents} into {@code inventory}. */
    public static void fill(Inventory inventory, ItemStack[] contents) {
        ItemStack[] layout = NpcInventory.toLayout(contents);
        for (int index = 0; index < layout.length; index++) {
            if (!LootTier.isRowStarterSlot(index))
                inventory.setItem(index, layout[index]);
        }
        for (LootTier tier : LootTier.values())
            inventory.setItem(tier.rowStarterSlot(), tierIcon(tier));
    }

    /** The inventory {@code inventory} shows, tier icons left out. */
    public static ItemStack[] read(Inventory inventory) {
        ItemStack[] layout = new ItemStack[NpcInventory.LAYOUT_SIZE];
        for (int index = 0; index < layout.length; index++) {
            if (!LootTier.isRowStarterSlot(index))
                layout[index] = inventory.getItem(index);
        }
        return NpcInventory.fromLayout(layout);
    }

    /** Whether a top-inventory raw slot shows a tier icon rather than an item. */
    public static boolean isIconSlot(int rawSlot) {
        return LootTier.isRowStarterSlot(rawSlot);
    }

    static ItemStack tierIcon(LootTier tier) {
        return GuiItems.item(tier.icon(), tier.displayName(),
                List.of(LegacyText.GRAY + "Starting items placed in this row",
                        LegacyText.GRAY + "drop at a " + LegacyText.WHITE + tier.dropChancePercent() + "%"
                                + LegacyText.GRAY + " chance on death",
                        LegacyText.DARK_GRAY + "Items the NPC gains always drop"));
    }
}
