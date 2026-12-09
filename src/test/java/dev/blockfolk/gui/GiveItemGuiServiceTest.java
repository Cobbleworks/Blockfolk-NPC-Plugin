package dev.blockfolk.gui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockConstruction;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.InventoryView;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.junit.jupiter.api.Test;

import dev.blockfolk.input.ChatInputService;
import dev.blockfolk.model.GiveItem;
import dev.blockfolk.runtime.DeliveryItem;
import dev.blockfolk.util.UiText;
import net.kyori.adventure.text.Component;

class GiveItemGuiServiceTest {

    @Test
    void leftClickSwitchesBetweenEverythingAndTheInventoryPickerAndShiftClickTypes() {
        ChatInputService input = mock(ChatInputService.class);
        GiveItemGuiService gui = new GiveItemGuiService(input, null, null);
        Player player = mock(Player.class);
        GiveItem configured = new GiveItem("bread", 3, GiveItem.DROP);
        List<GiveItem> saved = new ArrayList<>();
        List<Inventory> menus = new ArrayList<>();
        try (var bukkit = mockStatic(Bukkit.class);
                var deliveryItems = mockStatic(DeliveryItem.class);
                var itemStacks = mockConstruction(ItemStack.class, (stack, context) -> {
                    ItemMeta meta = mock(ItemMeta.class);
                    when(stack.clone()).thenReturn(stack);
                    when(stack.getItemMeta()).thenReturn(meta);
                })) {
            deliveryItems.when(() -> DeliveryItem.name("bread")).thenReturn("Bread");
            bukkit.when(() -> Bukkit.createInventory(any(InventoryHolder.class), eq(27), any(Component.class)))
                    .thenAnswer(call -> {
                        Inventory menu = mock(Inventory.class);
                        when(menu.getHolder()).thenReturn(call.getArgument(0));
                        when(menu.getSize()).thenReturn(27);
                        menus.add(menu);
                        return menu;
                    });
            gui.edit(player, configured, null, null, saved::add, ignored -> {
            });

            gui.onClick(click(player, menus.getLast(), 11, ClickType.LEFT));
            assertEquals(List.of(configured.withItem(null)), saved);

            gui.onClick(click(player, menus.getLast(), 11, ClickType.LEFT));
            Inventory picker = menus.getLast();
            bukkit.verify(
                    () -> Bukkit.createInventory(any(InventoryHolder.class), eq(27), eq(UiText.title("Item to Give"))));
            verify(picker, never()).setItem(eq(ItemPickerMenu.LEFT_SLOT), any(ItemStack.class));
            verify(picker, never()).setItem(eq(ItemPickerMenu.RIGHT_SLOT), any(ItemStack.class));
            assertEquals(List.of(configured.withItem(null)), saved);
            verifyNoInteractions(input);

            new ItemPickerMenu().onClick(click(player, picker, ItemPickerMenu.BACK_SLOT, ClickType.LEFT));
            gui.onClick(click(player, menus.getLast(), 11, ClickType.SHIFT_LEFT));
            verify(input).request(eq(player), eq("Type the item to give (such as bread):"), any(), any(Runnable.class));
        }
    }

    private static InventoryClickEvent click(Player player, Inventory menu, int slot, ClickType type) {
        InventoryView view = mock(InventoryView.class);
        when(view.getTopInventory()).thenReturn(menu);
        InventoryClickEvent event = mock(InventoryClickEvent.class);
        when(event.getView()).thenReturn(view);
        when(event.getWhoClicked()).thenReturn(player);
        when(event.getRawSlot()).thenReturn(slot);
        when(event.getClick()).thenReturn(type);
        when(event.isShiftClick()).thenReturn(type.isShiftClick());
        return event;
    }
}
