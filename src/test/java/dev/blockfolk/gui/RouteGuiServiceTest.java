package dev.blockfolk.gui;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockConstruction;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryAction;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryType.SlotType;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.InventoryView;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitScheduler;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import dev.blockfolk.model.NpcRoute;
import dev.blockfolk.model.RoutePoint;
import dev.blockfolk.repository.NpcDefinitionRepository;
import dev.blockfolk.repository.RouteRepository;
import dev.blockfolk.util.UiText;
import net.kyori.adventure.text.Component;

class RouteGuiServiceTest {

    @Test
    void rightClickTeleportsToTheDisplayedZonesFirstCornerAcrossWorlds() {
        NpcRoute market = NpcRoute.createZone("Market");
        market.addCorner(new RoutePoint("town", -12, 67, 45));
        market.addCorner(new RoutePoint("town", 10, 70, 50));
        NpcRoute farm = NpcRoute.createZone("Farm");
        RouteRepository routes = mock(RouteRepository.class);
        when(routes.findAll()).thenReturn(List.of(market, farm));
        when(routes.find(market.getKey())).thenReturn(Optional.of(market));
        JavaPlugin plugin = mock(JavaPlugin.class);
        when(plugin.namespace()).thenReturn("blockfolk");
        RouteGuiService gui = new RouteGuiService(plugin, routes, null, mock(NpcDefinitionRepository.class), null, null,
                null);
        Player player = mock(Player.class);
        World world = mock(World.class);
        when(player.getWorld()).thenReturn(mock(World.class));
        when(player.isOnline()).thenReturn(true);
        BukkitScheduler scheduler = mock(BukkitScheduler.class);
        Location destination = new Location(world, -11.5, 68, 45.5);
        CompletableFuture<Boolean> teleport = new CompletableFuture<>();
        when(player.teleportAsync(destination)).thenReturn(teleport);
        ArgumentCaptor<Inventory> menus = ArgumentCaptor.forClass(Inventory.class);

        try (var bukkit = mockStatic(Bukkit.class);
                var itemStacks = mockConstruction(ItemStack.class, (stack, context) -> {
                    when(stack.clone()).thenReturn(stack);
                    when(stack.getItemMeta()).thenReturn(mock(ItemMeta.class));
                })) {
            bukkit.when(() -> Bukkit.createInventory(any(InventoryHolder.class), eq(54), any(Component.class)))
                    .thenAnswer(call -> {
                        Inventory menu = mock(Inventory.class);
                        when(menu.getHolder()).thenReturn(call.getArgument(0));
                        when(menu.getSize()).thenReturn(54);
                        return menu;
                    });
            bukkit.when(Bukkit::getScheduler).thenReturn(scheduler);
            bukkit.when(() -> Bukkit.getWorld("town")).thenReturn(world);

            gui.openRoutes(player);
            verify(player).openInventory(menus.capture());
            clickFirstSlot(gui, player, menus.getValue(), ClickType.LEFT);
            verify(player, times(2)).openInventory(menus.capture());
            Inventory zonesMenu = menus.getValue();

            when(routes.findAll()).thenReturn(List.of(farm, market));
            clickFirstSlot(gui, player, zonesMenu, ClickType.RIGHT);
            ArgumentCaptor<Runnable> action = ArgumentCaptor.forClass(Runnable.class);
            verify(scheduler).runTask(eq(plugin), action.capture());
            verify(player, never()).teleportAsync(any(Location.class));
            action.getValue().run();
            verify(player).closeInventory();
            verify(player).teleportAsync(destination);
            Component success = UiText.success("Teleported to the first corner of 'Market'.");
            verify(player, never()).sendMessage(success);
            teleport.complete(true);
            verify(player).sendMessage(success);
        }
    }

    private static void clickFirstSlot(RouteGuiService gui, Player player, Inventory menu, ClickType type) {
        InventoryView view = mock(InventoryView.class);
        when(view.getTopInventory()).thenReturn(menu);
        when(player.getOpenInventory()).thenReturn(view);
        InventoryClickEvent event = new InventoryClickEvent(view, SlotType.CONTAINER, 0, type, InventoryAction.NOTHING);
        when(view.getPlayer()).thenReturn(player);
        gui.onInventoryClick(event);
    }
}
