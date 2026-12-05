package dev.blockfolk.gui;

import java.util.List;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import dev.blockfolk.util.LegacyText;
import dev.blockfolk.util.UiText;

/**
 * Choosing the icon of a browser group (a location or scene group) through the
 * {@link ItemPickerMenu}; groups without one show a chest.
 */
final class GroupIconPicker {

    private GroupIconPicker() {
    }

    /** A group's icon: the chosen one, or the default chest. */
    static ItemStack icon(ItemStack chosen) {
        return chosen == null ? new ItemStack(Material.CHEST) : chosen;
    }

    /**
     * Opens the picker for a group. {@code chosen} is its current custom icon or
     * null; {@code store} saves a picked icon, or null to reset; afterwards the
     * player goes {@code back}.
     */
    static void open(Player player, String label, String shownIn, ItemStack chosen,
            BiConsumer<Player, ItemStack> store, Consumer<Player> back, String backTo) {
        BiConsumer<Player, ItemStack> apply = (clicker, icon) -> {
            store.accept(clicker, icon);
            clicker.sendMessage(UiText.info(icon == null ? "Group icon reset." : "Group icon set."));
            back.accept(clicker);
        };
        ItemPickerMenu.Button reset = chosen == null
                ? null
                : new ItemPickerMenu.Button(
                        GuiItems.item(Material.CHEST, "Default Icon",
                                List.of(LegacyText.GRAY + "Go back to the chest", "",
                                        GuiItems.hint("Click", "reset"))),
                        (clicker, event) -> apply.accept(clicker, null));
        ItemPickerMenu.open(player, new ItemPickerMenu.Request("Group Icon", icon(chosen), label,
                List.of(LegacyText.GRAY + "Shown wherever this group", LegacyText.GRAY + "is listed in " + shownIn),
                null, reset, apply, back, backTo));
    }
}
