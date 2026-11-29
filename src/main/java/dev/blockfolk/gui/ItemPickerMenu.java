package dev.blockfolk.gui;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;

import dev.blockfolk.util.LegacyText;
import dev.blockfolk.util.UiText;

/**
 * A small menu for choosing an item by clicking it in your own inventory. The
 * item stays where it is; the caller gets a copy of one. Used wherever an item
 * is picked by example, such as a delivery task's item or a scene's icon.
 *
 * <p>
 * The menu carries everything it needs, so callers just {@link #open} it; one
 * instance has to be registered as a listener to handle the clicks.
 */
public final class ItemPickerMenu implements Listener {

    public static final int INFO_SLOT = 4;
    /** Free slots for the caller's own buttons, either side of the item. */
    public static final int LEFT_SLOT = 11;
    public static final int ITEM_SLOT = 13;
    public static final int RIGHT_SLOT = 15;
    public static final int BACK_SLOT = 22;

    /** A caller's extra button; {@code click} gets the clicking player. */
    public record Button(ItemStack icon, BiConsumer<Player, InventoryClickEvent> click) {
    }

    /**
     * What to show and do. {@code current} is the item chosen so far, or null;
     * {@code currentName} and {@code currentLore} describe it. {@code picked} gets
     * a single copy of the clicked item. {@code left} and {@code right} may be
     * null.
     */
    public record Request(String title, ItemStack current, String currentName, List<String> currentLore, Button left,
            Button right, BiConsumer<Player, ItemStack> picked, Consumer<Player> back, String backTo) {
    }

    private record PickerHolder(Request request) implements InventoryHolder {

        @Override
        public Inventory getInventory() {
            return null;
        }
    }

    public static void open(Player player, Request request) {
        Inventory inventory = Bukkit.createInventory(new PickerHolder(request), 27, UiText.title(request.title()));
        inventory.setItem(INFO_SLOT,
                GuiItems.item(Material.BOOK, "Choose an Item",
                        List.of(LegacyText.GRAY + "Click an item in your inventory below.",
                                LegacyText.GRAY + "It stays in your inventory; only",
                                LegacyText.GRAY + "what it looks like is copied.")));
        if (request.current() == null) {
            inventory.setItem(ITEM_SLOT, GuiItems.item(Material.LIGHT_GRAY_STAINED_GLASS_PANE, "No item yet",
                    List.of(LegacyText.GRAY + "Click an item in your inventory")));
        } else {
            List<String> lore = new ArrayList<>(request.currentLore());
            if (!lore.isEmpty())
                lore.add("");
            lore.add(LegacyText.GRAY + "Click another item in your");
            lore.add(LegacyText.GRAY + "inventory to change it");
            inventory.setItem(ITEM_SLOT,
                    GuiItems.item(request.current(), LegacyText.GOLD + request.currentName(), lore));
        }
        if (request.left() != null)
            inventory.setItem(LEFT_SLOT, request.left().icon());
        if (request.right() != null)
            inventory.setItem(RIGHT_SLOT, request.right().icon());
        inventory.setItem(BACK_SLOT, GuiItems.back(request.backTo()));
        player.openInventory(inventory);
    }

    @EventHandler
    public void onClick(InventoryClickEvent event) {
        if (!(event.getView().getTopInventory().getHolder() instanceof PickerHolder holder)
                || !(event.getWhoClicked() instanceof Player player))
            return;
        // Nothing moves: picking an item only reads it.
        event.setCancelled(true);
        Request request = holder.request();
        int slot = event.getRawSlot();
        int topSize = event.getView().getTopInventory().getSize();
        if (slot >= topSize || slot == ITEM_SLOT) {
            ItemStack clicked = slot >= topSize ? event.getCurrentItem() : event.getCursor();
            if (clicked == null || clicked.getType().isAir())
                return;
            ItemStack copy = clicked.clone();
            copy.setAmount(1);
            GuiItems.click(player);
            request.picked().accept(player, copy);
            return;
        }
        Button button = slot == LEFT_SLOT ? request.left() : slot == RIGHT_SLOT ? request.right() : null;
        if (button != null)
            button.click().accept(player, event);
        else if (slot == BACK_SLOT)
            request.back().accept(player);
    }

    @EventHandler
    public void onDrag(InventoryDragEvent event) {
        if (event.getView().getTopInventory().getHolder() instanceof PickerHolder)
            event.setCancelled(true);
    }
}
