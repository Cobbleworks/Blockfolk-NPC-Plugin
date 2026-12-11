package dev.blockfolk.gui;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.BiConsumer;
import java.util.function.Function;
import java.util.function.Predicate;

import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.entity.Display;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;

import dev.blockfolk.input.ChatInputService;
import dev.blockfolk.model.ActionLocation;
import dev.blockfolk.model.NamedLocation;
import dev.blockfolk.model.NpcDefinition;
import dev.blockfolk.model.BehaviourAction;
import dev.blockfolk.model.NpcRoute;
import dev.blockfolk.model.RouteLayout;
import dev.blockfolk.model.RouteMode;
import dev.blockfolk.model.RoutePoint;
import dev.blockfolk.model.ZoneShape;
import dev.blockfolk.repository.NpcDefinitionRepository;
import dev.blockfolk.repository.LocationRepository;
import dev.blockfolk.repository.RouteRepository;
import dev.blockfolk.runtime.NpcInstanceRegistry;
import dev.blockfolk.runtime.NpcBehaviourService;
import dev.blockfolk.runtime.RouteLegProbe;
import dev.blockfolk.runtime.RouteLegStore;
import dev.blockfolk.util.LegacyText;
import dev.blockfolk.util.UiText;
import net.kyori.adventure.text.Component;

public final class RouteGuiService implements Listener {

    private static final int PAGE_SIZE = 45;
    /** Return folder marking a location browser opened from the main menu. */
    private static final String MAIN_MENU_RETURN = "\u0000main";
    private static final double PATH_PARTICLE_SPACING = 0.6;
    private static final double LOCATION_LABEL_RANGE_SQUARED = 64.0 * 64.0;
    private static final Color PATH_COLOR = Color.fromRGB(120, 210, 255);
    private static final Color PATH_DIRECTION_COLOR = Color.fromRGB(75, 255, 145);
    /** The leg from a loop's last point back to its first. */
    private static final Color LOOP_CLOSING_COLOR = Color.fromRGB(255, 120, 220);
    private static final Color BLOCKED_COLOR = Color.fromRGB(255, 55, 55);
    /** From the editing player to the point an NPC standing there would join at. */
    private static final Color ENTRY_COLOR = Color.fromRGB(240, 240, 240);
    /** A zone's outline and corners. */
    private static final Color ZONE_EDGE_COLOR = Color.fromRGB(255, 215, 70);
    private static final Color ZONE_CORNER_COLOR = Color.fromRGB(255, 140, 20);
    /** The slot next to Create Route in browsers and pickers. */
    public static final int CREATE_ZONE_SLOT = 52;
    private static final double ENTRY_PARTICLE_SPACING = 1.2;
    private static final int LABEL_SUMMARY_LENGTH = 34;
    private final JavaPlugin plugin;
    private final RouteRepository routeRepository;
    private final LocationRepository locationRepository;
    private final NpcDefinitionRepository definitionRepository;
    private final NpcInstanceRegistry instanceRegistry;
    private final ChatInputService chatInputService;
    private final Consumer<Player> mainGuiOpener;
    private final NamespacedKey wandRouteKey;
    private final NamespacedKey wandTokenKey;
    private final NamespacedKey reorderLocationKey;
    private final NamespacedKey locationWandTokenKey;
    private final Map<UUID, EditSession> editSessions = new HashMap<>();
    private final Map<UUID, LocationEditSession> locationEditSessions = new HashMap<>();
    private final Map<UUID, Map<String, TextDisplay>> locationLabels = new HashMap<>();
    private final Map<UUID, Map<String, TextDisplay>> routeLabels = new HashMap<>();
    private RouteLegStore legStore;
    private RouteLegProbe legProbe;
    private Function<BehaviourAction, String> actionSummarizer = action -> action.type().displayName();
    private Predicate<Player> locationPreviewActive = ignored -> false;
    private WaypointActionOpener waypointActionOpener;
    private BiConsumer<Player, NpcDefinition> npcMenuOpener;
    private BukkitTask markerTask;
    private NpcBehaviourService behaviourService;

    public RouteGuiService(JavaPlugin plugin, RouteRepository routeRepository, LocationRepository locationRepository,
            NpcDefinitionRepository definitionRepository, NpcInstanceRegistry instanceRegistry,
            ChatInputService chatInputService, Consumer<Player> mainGuiOpener) {
        this.plugin = plugin;
        this.routeRepository = routeRepository;
        this.locationRepository = locationRepository;
        this.definitionRepository = definitionRepository;
        this.instanceRegistry = instanceRegistry;
        this.chatInputService = chatInputService;
        this.mainGuiOpener = mainGuiOpener;
        this.wandRouteKey = new NamespacedKey(plugin, "route-editor-route");
        this.wandTokenKey = new NamespacedKey(plugin, "route-editor-token");
        this.reorderLocationKey = new NamespacedKey(plugin, "reorder-location");
        this.locationWandTokenKey = new NamespacedKey(plugin, "location-editor-token");
    }

    public void setWaypointActionOpener(WaypointActionOpener waypointActionOpener) {
        this.waypointActionOpener = waypointActionOpener;
    }

    private dev.blockfolk.repository.SceneRepository sceneRepository;

    /** Lets route deletion also clean Set Route actions out of scene roles. */
    public void setSceneRepository(dev.blockfolk.repository.SceneRepository sceneRepository) {
        this.sceneRepository = sceneRepository;
    }

    public void setBehaviourService(NpcBehaviourService behaviourService) {
        this.behaviourService = behaviourService;
    }

    /**
     * Leg reachability shown in the editor preview, and the probe that checks legs
     * of routes whose editor shard is held.
     */
    public void setRouteLegs(RouteLegStore legStore, RouteLegProbe legProbe) {
        this.legStore = legStore;
        this.legProbe = legProbe;
    }

    /**
     * One-line action descriptions for the waypoint labels in the editor preview.
     */
    public void setActionSummarizer(Function<BehaviourAction, String> actionSummarizer) {
        if (actionSummarizer != null)
            this.actionSummarizer = actionSummarizer;
    }

    public void setNpcMenuOpener(BiConsumer<Player, NpcDefinition> npcMenuOpener) {
        this.npcMenuOpener = npcMenuOpener;
    }

    /**
     * Players matching this predicate temporarily see all global location markers,
     * e.g. while choosing a Move To target with the waypoint compass.
     */
    public void setLocationPreviewActive(Predicate<Player> locationPreviewActive) {
        this.locationPreviewActive = locationPreviewActive == null ? ignored -> false : locationPreviewActive;
    }

    public void openRoutes(Player player) {
        openRoutes(player, "", 0, null);
    }

    public void openNpcRoutes(Player player, String npcKey) {
        if (definitionRepository.find(npcKey).isEmpty()) {
            player.sendMessage(UiText.error("That NPC no longer exists."));
            return;
        }
        openRoutes(player, "npc:" + npcKey, 0, npcKey);
    }

    public void start() {
        if (markerTask != null) {
            markerTask.cancel();
        }
        markerTask = Bukkit.getScheduler().runTaskTimer(plugin, this::showRoutePoints, 0L, 10L);
        if (legProbe != null)
            legProbe.start();
    }

    public void openRoutes(Player player, int requestedPage) {
        openRoutes(player, "", requestedPage, null);
    }

    /**
     * Asks for a name, creates a route owned by the NPC (or a global zone, for
     * which the NPC only decides where Back leads), and hands the player the editor
     * shard for it.
     */
    public void createRoute(Player player, String ownerKey, boolean zone, Consumer<NpcRoute> onCreated,
            Consumer<Player> onFinished) {
        createRoute(player, ownerKey, zone, "", onCreated, onFinished);
    }

    /** As above; a zone named without a group lands in {@code zoneGroup}. */
    public void createRoute(Player player, String ownerKey, boolean zone, String zoneGroup,
            Consumer<NpcRoute> onCreated, Consumer<Player> onFinished) {
        if (!zone && (ownerKey == null || definitionRepository.find(ownerKey).isEmpty())) {
            player.sendMessage(UiText.error("That NPC no longer exists."));
            return;
        }
        Runnable reopen = () -> {
            if (onFinished != null)
                onFinished.accept(player);
            else if (zone)
                openRoutes(player, RouteBrowserModel.zoneGroupFolder(zoneGroup), 0, null);
            else
                openNpcRoutes(player, ownerKey);
        };
        String kind = zone ? "zone" : "route";
        String prompt = zone
                ? "Enter the zone name (use / for groups, e.g. city/market-square):"
                : "Enter the route name:";
        chatInputService.request(player, prompt, value -> {
            if (!zone && definitionRepository.find(ownerKey).isEmpty()) {
                player.sendMessage(UiText.error("That NPC no longer exists."));
                return;
            }
            try {
                NpcRoute route;
                if (zone) {
                    route = NpcRoute
                            .createZone(zoneGroup.isEmpty() || value.contains("/") ? value : zoneGroup + "/" + value);
                } else {
                    route = new NpcRoute(ownerKey + "/" + NpcRoute.normalizeKey(value));
                    route.setDisplayName(value);
                }
                if (routeRepository.find(route.getKey()).isPresent()) {
                    player.sendMessage(UiText.error("A " + kind + " with that name already exists."));
                    reopen.run();
                    return;
                }
                route.setOwnerKey(zone ? null : ownerKey);
                routeRepository.save(route);
                onCreated.accept(route);
                beginEditing(player, route, onFinished);
            } catch (IllegalArgumentException exception) {
                player.sendMessage(UiText.error(exception.getMessage()));
                reopen.run();
            }
        }, reopen);
    }

    private void openRoutes(Player player, String folder, int requestedPage, String returnNpcKey) {
        finishEditing(player, false);
        List<RouteBrowserModel.Entry> entries = routeEntries(folder);
        int pages = Math.max(1, (entries.size() + PAGE_SIZE - 1) / PAGE_SIZE);
        int page = Math.max(0, Math.min(requestedPage, pages - 1));
        String title = routeBrowserTitle(folder);
        int from = page * PAGE_SIZE;
        int to = Math.min(from + PAGE_SIZE, entries.size());
        List<RouteBrowserModel.Entry> pageEntries = List.copyOf(entries.subList(from, to));
        Inventory inventory = Bukkit.createInventory(new RoutesHolder(folder, page, returnNpcKey, pageEntries), 54,
                UiText.title(title));
        for (int slot = 0; slot < pageEntries.size(); slot++) {
            RouteBrowserModel.Entry entry = pageEntries.get(slot);
            if (entry.folder()) {
                List<String> folderLore = new ArrayList<>();
                boolean zoneFolder = entry.zonesFolder() || entry.zoneGroup();
                folderLore.add(LegacyText.GRAY + "" + entry.childCount() + (zoneFolder ? " zone(s)" : " route(s)"));
                if (entry.npcFolder())
                    folderLore.add(LegacyText.DARK_GRAY + "Routes owned by this NPC,");
                folderLore.add(LegacyText.DARK_GRAY + "and the zones it walks in");
                if (entry.zonesFolder()) {
                    folderLore.add(LegacyText.DARK_GRAY + "Areas NPCs wander around in,");
                    folderLore.add(LegacyText.DARK_GRAY + "shared by every NPC");
                }
                if (entry.zoneGroup())
                    folderLore.add(LegacyText.DARK_GRAY + "Zone group " + RouteBrowserModel.zoneGroup(entry.path()));
                folderLore.add("");
                folderLore.add(GuiItems.hint("Click", "open"));
                ItemStack folderIcon = item(
                        entry.npcFolder() ? Material.PLAYER_HEAD : entry.zonesFolder() ? Material.MAP : Material.CHEST,
                        entry.label(), folderLore);
                if (entry.npcFolder()) {
                    definitionRepository.find(RouteBrowserModel.npcKey(entry.path()))
                            .ifPresent(definition -> NpcHeadUtil.applySkin(folderIcon, definition));
                }
                inventory.setItem(slot, folderIcon);
                continue;
            }
            NpcRoute route = entry.route();
            int pointCount = route.getPoints().size();
            List<String> routeLore = new ArrayList<>();
            routeLore.add(LegacyText.DARK_GRAY + "Key: " + route.getKey());
            if (route.isZone()) {
                routeLore.add(LegacyText.YELLOW + "Zone " + LegacyText.GRAY + "- NPCs wander around inside");
                routeLore.add(LegacyText.GRAY + "Corners: " + LegacyText.WHITE + pointCount
                        + (route.zoneShape() == null ? LegacyText.RED + " (needs at least 3)" : ""));
                routeLore.add(LegacyText.GRAY + "Used by: " + LegacyText.WHITE + usersOf(route) + " preset(s)");
                if (RouteBrowserModel.isNpcFolder(folder)) {
                    routeLore.add(LegacyText.AQUA + "Assigned to " + routeBrowserLabel(folder) + LegacyText.GRAY
                            + " (shared zone,");
                    routeLore.add(LegacyText.GRAY + "find it under Zones"
                            + (route.getFolder().isEmpty() ? ")" : "/" + route.getFolder() + ")"));
                }
            } else {
                routeLore.add(LegacyText.GRAY + "Points: " + LegacyText.WHITE + pointCount);
                routeLore.add(LegacyText.GRAY + "Walks: " + LegacyText.WHITE + modeLabel(route));
                routeLore.add(LegacyText.DARK_GRAY + route.getMode().description());
            }
            routeLore.add("");
            routeLore.add(GuiItems.hint("Left-click",
                    route.isZone() ? "edit corners in the world" : "edit points in the world"));
            if (!route.isZone())
                routeLore.add(GuiItems.hint("Shift-left-click", "change how NPCs walk it"));
            if (pointCount > 0)
                routeLore.add(GuiItems.hint("Right-click",
                        route.isZone() ? "teleport to the first corner" : "teleport to the first waypoint"));
            routeLore.add(GuiItems.hint("Middle-click", route.isZone() ? "rename or move to a group" : "rename"));
            routeLore.add(GuiItems.danger("Shift-right-click", "delete"));
            inventory.setItem(slot, routeItem(route, routeLore));
        }
        String npcKey = npcKeyForFolder(folder, returnNpcKey);
        if (entries.isEmpty())
            inventory.setItem(22,
                    RouteBrowserModel.isZonesFolder(folder)
                            ? GuiItems.empty("No Zones Yet", "Use Create Zone below; / in a name makes groups")
                            : GuiItems.empty("No Routes Yet",
                                    npcKey != null
                                            ? "Use Create Route below to add one"
                                            : "Open an NPC's routes to create one"));
        if (page > 0)
            inventory.setItem(GuiItems.PREVIOUS_SLOT, GuiItems.previousPage(page, pages));
        inventory.setItem(46,
                item(Material.LODESTONE, "Locations",
                        List.of(LegacyText.GRAY + "Named global positions for movement actions", "",
                                GuiItems.hint("Click", "open locations"))));
        inventory.setItem(48,
                item(Material.COMPASS, "Route Overview",
                        List.of(LegacyText.GRAY + "Routes: " + LegacyText.WHITE + routeRepository.findAll().size(),
                                LegacyText.GRAY + "View: " + LegacyText.WHITE + routeBrowserLabel(folder),
                                LegacyText.DARK_GRAY + "NPCs join at their nearest point. Closed",
                                LegacyText.DARK_GRAY + "shapes loop, open ones walk back and forth",
                                LegacyText.DARK_GRAY + "In a zone, NPCs wander around the outlined",
                                LegacyText.DARK_GRAY + "area. Zones are shared by every NPC")));
        inventory.setItem(GuiItems.BACK_SLOT,
                GuiItems.back(returnNpcKey != null && folder.equals("npc:" + returnNpcKey)
                        ? "the NPC menu"
                        : folder.isEmpty()
                                ? "the main menu"
                                : RouteBrowserModel.parent(folder).isEmpty()
                                        ? "all routes"
                                        : routeBrowserLabel(RouteBrowserModel.parent(folder))));
        if (npcKey != null)
            inventory.setItem(GuiItems.CREATE_SLOT, GuiItems.create("Create Route",
                    "Owned by " + routeBrowserLabel("npc:" + npcKey), "Then place its points in the world"));
        String zoneGroup = RouteBrowserModel.zoneGroup(folder);
        inventory.setItem(CREATE_ZONE_SLOT, createZoneItem(
                zoneGroup.isEmpty() ? "Shared by every NPC" : "In the group " + zoneGroup + ", shared by every NPC"));
        if (page + 1 < pages)
            inventory.setItem(GuiItems.NEXT_SLOT, GuiItems.nextPage(page, pages));
        GuiLayout.fillMainBar(inventory);
        player.openInventory(inventory);
    }

    public void openLocations(Player player) {
        openLocations(player, "", 0, "", 0, null);
    }

    /** Opens the location browser with Back leading to the main menu. */
    public void openLocationsFromMain(Player player) {
        openLocations(player, "", 0, MAIN_MENU_RETURN, 0, null);
    }

    /** The NPC whose routes a folder shows, or {@code null} outside NPC folders. */
    private String npcKeyForFolder(String folder, String returnNpcKey) {
        if (RouteBrowserModel.isZonesFolder(folder))
            return null;
        if (RouteBrowserModel.isNpcFolder(folder))
            return RouteBrowserModel.npcKey(folder);
        return folder.isEmpty() ? null : returnNpcKey;
    }

    private void openLocations(Player player, String folder, int requestedPage, String returnFolder, int returnPage,
            String returnNpcKey) {
        finishEditing(player, false);
        finishLocationEditing(player);
        List<LocationBrowserModel.Entry> entries = locationEntries(folder);
        int pages = Math.max(1, (entries.size() + PAGE_SIZE - 1) / PAGE_SIZE);
        int page = Math.max(0, Math.min(requestedPage, pages - 1));
        String title = folder.isEmpty() ? "Global Locations" : "Locations: " + locationFolderLabel(folder);
        Inventory inventory = Bukkit.createInventory(
                new LocationsHolder(folder, page, returnFolder, returnPage, returnNpcKey), 54, UiText.title(title));
        int from = page * PAGE_SIZE;
        int to = Math.min(from + PAGE_SIZE, entries.size());
        for (int index = from; index < to; index++) {
            LocationBrowserModel.Entry entry = entries.get(index);
            if (entry.folder()) {
                inventory.setItem(index - from,
                        GuiItems.item(LocationBrowserModel.groupIcon(locationRepository, entry.path()),
                                LegacyText.GOLD + entry.label(),
                                List.of(LegacyText.GRAY + "" + entry.childCount() + " location(s)",
                                        LegacyText.DARK_GRAY + entry.path(), "", GuiItems.hint("Left-click", "open"),
                                        GuiItems.hint("Right-click", "choose the icon"))));
                continue;
            }
            NamedLocation named = entry.location();
            inventory.setItem(index - from,
                    locationItem(named, entry.label(), List.of(LegacyText.DARK_GRAY + "Key: " + named.key(),
                            LegacyText.GRAY + named.location().display(), "", GuiItems.hint("Left-click", "teleport"),
                            GuiItems.hint("Middle-click", "set icon from main hand"),
                            GuiItems.danger("Shift-right-click", "delete"))));
        }
        if (entries.isEmpty())
            inventory.setItem(22, GuiItems.empty("No Locations Yet", "Use Edit Locations below to place one"));
        if (page > 0)
            inventory.setItem(GuiItems.PREVIOUS_SLOT, GuiItems.previousPage(page, pages));
        inventory.setItem(48, item(Material.COMPASS, "Location Overview",
                List.of(LegacyText.GRAY + "Locations: " + LegacyText.WHITE + locationRepository.findAll().size(),
                        LegacyText.GRAY + "Group: " + LegacyText.WHITE
                                + (folder.isEmpty() ? "Root" : locationFolderLabel(folder)),
                        LegacyText.DARK_GRAY + "Movement actions can target saved locations", "",
                        GuiItems.hint("Click", "reorder locations"))));
        inventory.setItem(GuiItems.BACK_SLOT,
                GuiItems.back(!folder.isEmpty()
                        ? "the parent group"
                        : MAIN_MENU_RETURN.equals(returnFolder) ? "the main menu" : "routes"));
        inventory.setItem(GuiItems.CREATE_SLOT,
                item(Material.AMETHYST_SHARD, "Edit Locations",
                        List.of(LegacyText.GRAY + "Left-click a block, then enter a name",
                                LegacyText.GRAY + "Use / in names to create groups", "",
                                GuiItems.hint("Click", "get the location editor"))));
        if (page + 1 < pages)
            inventory.setItem(GuiItems.NEXT_SLOT, GuiItems.nextPage(page, pages));
        GuiLayout.fillMainBar(inventory);
        player.openInventory(inventory);
    }

    private void openLocationReorder(Player player, LocationsHolder back) {
        List<String> keys = locationRepository.findAll().stream().map(NamedLocation::key).toList();
        openLocationReorder(player, new ReorderLocationsHolder(new ArrayList<>(keys), back), 0);
    }

    private void openLocationReorder(Player player, ReorderLocationsHolder holder, int requestedPage) {
        int pages = Math.max(1, (holder.keys.size() + PAGE_SIZE - 1) / PAGE_SIZE);
        holder.page = Math.max(0, Math.min(requestedPage, pages - 1));
        Inventory inventory = Bukkit.createInventory(holder, 54, UiText.title("Reorder Locations"));
        renderLocationReorder(inventory, holder);
        player.openInventory(inventory);
        ReorderSupport.restoreCursor(player, holder, this::reorderLocationItem);
    }

    private void renderLocationReorder(Inventory inventory, ReorderLocationsHolder holder) {
        inventory.clear();
        int pages = Math.max(1, (holder.keys.size() + PAGE_SIZE - 1) / PAGE_SIZE);
        int from = holder.page * PAGE_SIZE;
        int to = Math.min(from + PAGE_SIZE, holder.keys.size());
        for (int index = from; index < to; index++) {
            String key = holder.keys.get(index);
            if (key.equals(holder.selectedKey))
                continue;
            NamedLocation location = locationRepository.find(key).orElse(null);
            if (location != null)
                inventory.setItem(index - from, reorderLocationItem(location, index));
        }
        if (holder.page > 0)
            inventory.setItem(45, GuiItems.previousPage(holder.page, pages));
        inventory.setItem(48, item(Material.LIME_CONCRETE, "Save Order", List.of(
                LegacyText.GRAY + "Apply this order to the locations browser", "", GuiItems.hint("Click", "save"))));
        inventory.setItem(50,
                item(Material.RED_CONCRETE, "Cancel", List.of(LegacyText.GRAY + "Discard all ordering changes")));
        if (holder.page + 1 < pages)
            inventory.setItem(53, GuiItems.nextPage(holder.page, pages));
        GuiLayout.fillMainBar(inventory);
    }

    private ItemStack reorderLocationItem(NamedLocation location, int index) {
        ItemStack icon = locationItem(location, location.displayName(),
                List.of(LegacyText.DARK_GRAY + location.key(),
                        LegacyText.GRAY + "Position: " + LegacyText.WHITE + (index + 1),
                        LegacyText.YELLOW + "Pick up and drop to move"));
        ItemMeta meta = icon.getItemMeta();
        meta.getPersistentDataContainer().set(reorderLocationKey, PersistentDataType.STRING, location.key());
        icon.setItemMeta(meta);
        return icon;
    }

    private ItemStack reorderLocationItem(String key, int index) {
        return locationRepository.find(key).map(location -> reorderLocationItem(location, index)).orElse(null);
    }

    public void stop() {
        if (markerTask != null) {
            markerTask.cancel();
            markerTask = null;
        }
        for (UUID playerId : List.copyOf(editSessions.keySet())) {
            Player player = Bukkit.getPlayer(playerId);
            if (player != null) {
                finishEditing(player, false);
            }
        }
        editSessions.clear();
        for (UUID playerId : List.copyOf(locationEditSessions.keySet())) {
            Player player = Bukkit.getPlayer(playerId);
            if (player != null)
                finishLocationEditing(player);
        }
        locationEditSessions.clear();
        if (legProbe != null)
            legProbe.stop();
        for (UUID playerId : List.copyOf(routeLabels.keySet()))
            removeRouteLabels(playerId);
        for (UUID playerId : List.copyOf(locationLabels.keySet())) {
            removeLocationLabels(playerId);
        }
    }

    @EventHandler
    public void onInventoryClick(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)) {
            return;
        }
        InventoryHolder holder = event.getView().getTopInventory().getHolder();
        if (holder instanceof RoutesHolder routesHolder) {
            event.setCancelled(true);
            if (!isTopInventoryClick(event)) {
                return;
            }
            handleRoutesClick(event, player, routesHolder);
        } else if (holder instanceof ReorderLocationsHolder reorderHolder) {
            event.setCancelled(true);
            handleLocationReorderClick(event, player, reorderHolder);
        } else if (holder instanceof DeleteRouteHolder deleteHolder) {
            event.setCancelled(true);
            if (isTopInventoryClick(event)) {
                handleDeleteClick(event, player, deleteHolder);
            }
        } else if (holder instanceof LocationsHolder locationsHolder) {
            event.setCancelled(true);
            if (isTopInventoryClick(event)) {
                handleLocationsClick(event, player, locationsHolder);
            }
        }
    }

    @EventHandler
    public void onInventoryDrag(InventoryDragEvent event) {
        InventoryHolder holder = event.getView().getTopInventory().getHolder();
        if (holder instanceof RoutesHolder || holder instanceof ReorderLocationsHolder
                || holder instanceof DeleteRouteHolder || holder instanceof LocationsHolder) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onInventoryClose(InventoryCloseEvent event) {
        if (event.getInventory().getHolder() instanceof ReorderLocationsHolder) {
            ReorderSupport.clearCursor(event.getPlayer(), reorderLocationKey);
        }
    }

    @EventHandler
    public void onRoutePointClick(PlayerInteractEvent event) {
        if (event.getHand() != EquipmentSlot.HAND) {
            return;
        }
        Player player = event.getPlayer();
        EditSession session = validSession(player, event.getItem());
        if (session == null) {
            return;
        }
        Action action = event.getAction();
        if (event.getClickedBlock() == null
                || (action != Action.LEFT_CLICK_BLOCK && action != Action.RIGHT_CLICK_BLOCK)) {
            return;
        }
        event.setCancelled(true);
        NpcRoute route = routeRepository.find(session.routeKey()).orElse(null);
        if (route == null) {
            finishEditing(player, false);
            player.sendMessage(UiText.error("That route no longer exists."));
            return;
        }

        RoutePoint point = RoutePoint.fromBlock(event.getClickedBlock());
        boolean changed = false;
        if (route.isZone()) {
            changed = editZoneCorner(player, route, point, action);
        } else if (action == Action.LEFT_CLICK_BLOCK) {
            try {
                changed = route.addPoint(point);
                if (changed) {
                    player.sendMessage(UiText.success("Added route point " + route.getPoints().size() + "."));
                } else {
                    RoutePoint existing = route.findPoint(point).orElseThrow();
                    player.sendMessage(UiText
                            .warning("That block is already a route point. Actions: " + actionSummary(existing) + "."));
                }
            } catch (IllegalArgumentException exception) {
                player.sendMessage(UiText.error("A route cannot contain blocks from different worlds."));
                return;
            }
        } else if (player.isSneaking()) {
            changed = route.removePoint(point);
            player.sendMessage(UiText.info(changed ? "Removed route point." : "That block is not a route point."));
        } else {
            RoutePoint existing = route.findPoint(point).orElse(null);
            if (existing == null) {
                player.sendMessage(UiText.warning("That block is not a route point."));
                return;
            }
            if (waypointActionOpener == null) {
                player.sendMessage(UiText.error("The waypoint action editor is not available."));
                return;
            }
            waypointActionOpener.open(player, route.getKey(), existing);
            return;
        }
        if (changed) {
            routeRepository.save(route);
            player.spawnParticle(Particle.END_ROD, point.x() + 0.5, point.y() + 1.1, point.z() + 0.5, 8, 0.2, 0.2, 0.2,
                    0.0);
            player.playSound(player.getLocation(), Sound.BLOCK_AMETHYST_BLOCK_PLACE, 0.7f,
                    action == Action.RIGHT_CLICK_BLOCK ? 0.7f : 1.2f);
        }
    }

    /**
     * Left-click adds a corner, shift-right-click removes one; corners have no
     * actions.
     */
    private boolean editZoneCorner(Player player, NpcRoute zone, RoutePoint corner, Action action) {
        if (action == Action.LEFT_CLICK_BLOCK) {
            try {
                if (!zone.addCorner(corner)) {
                    player.sendMessage(UiText.warning("That block is already a corner of this zone."));
                    return false;
                }
            } catch (IllegalArgumentException exception) {
                player.sendMessage(UiText.error("A zone cannot have corners in different worlds."));
                return false;
            }
            int missing = ZoneShape.MIN_CORNERS - zone.getPoints().size();
            player.sendMessage(UiText.success("Added zone corner " + zone.getPoints().size() + "."
                    + (missing > 0 ? " Add " + missing + " more to enclose an area." : "")));
            return true;
        }
        if (player.isSneaking()) {
            boolean removed = zone.removePoint(corner);
            player.sendMessage(
                    UiText.info(removed ? "Removed zone corner." : "That block is not a corner of this zone."));
            return removed;
        }
        player.sendMessage(UiText.info("Zone corners have no actions. NPCs wander anywhere inside the outline."));
        return false;
    }

    @EventHandler
    public void onLocationPointClick(PlayerInteractEvent event) {
        if (event.getHand() != EquipmentSlot.HAND || event.getClickedBlock() == null
                || (event.getAction() != Action.LEFT_CLICK_BLOCK && event.getAction() != Action.RIGHT_CLICK_BLOCK)) {
            return;
        }
        Player player = event.getPlayer();
        LocationEditSession session = validLocationSession(player, event.getItem());
        if (session == null)
            return;
        event.setCancelled(true);
        ActionLocation position = ActionLocation.above(event.getClickedBlock());
        NamedLocation existing = locationRepository.findAll().stream()
                .filter(named -> named.location().equals(position)).findFirst().orElse(null);
        if (event.getAction() == Action.RIGHT_CLICK_BLOCK) {
            if (existing == null) {
                player.sendMessage(UiText.info("That block is not a global location."));
                return;
            }
            locationRepository.delete(existing);
            showLocations(player);
            player.sendMessage(UiText.success("Deleted global location '" + existing.displayName() + "'."));
            player.spawnParticle(Particle.DUST, position.toLocation(), 10, 0.22, 0.08, 0.22, 0.0,
                    new Particle.DustOptions(Color.fromRGB(70, 255, 120), 1.5f));
            player.playSound(player.getLocation(), Sound.BLOCK_AMETHYST_BLOCK_PLACE, 0.7f, 0.7f);
            return;
        }
        if (existing != null && !player.isSneaking()) {
            player.sendMessage(UiText.info("Global location: '" + existing.displayName() + "'."));
            return;
        }
        chatInputService.request(player,
                existing == null
                        ? "Enter a name for this global location:"
                        : "Enter a new name to replace '" + existing.displayName() + "':",
                value -> {
                    if (!session.equals(locationEditSessions.get(player.getUniqueId()))) {
                        return;
                    }
                    try {
                        String name = session.folder().isEmpty() || value.contains("/")
                                ? value
                                : locationFolderDisplayPath(session.folder()) + "/" + value;
                        NamedLocation named = NamedLocation.create(name, position);
                        if (existing == null) {
                            if (locationRepository.find(named.key()).isPresent()) {
                                player.sendMessage(UiText.error("A location with that key already exists."));
                                return;
                            }
                            if (locationRepository.findAll().stream()
                                    .anyMatch(location -> location.location().equals(position))) {
                                player.sendMessage(UiText.error("That block already has a global location."));
                                return;
                            }
                            locationRepository.save(named);
                            player.sendMessage(UiText.success("Saved global location '" + named.displayName() + "'."));
                        } else {
                            locationRepository.replace(existing,
                                    new NamedLocation(named.key(), named.displayName(), position, existing.icon()));
                            player.sendMessage(UiText.success("Replaced global location '" + existing.displayName()
                                    + "' with '" + named.displayName() + "'."));
                        }
                        player.spawnParticle(Particle.DUST, position.toLocation(), 10, 0.22, 0.08, 0.22, 0.0,
                                new Particle.DustOptions(Color.fromRGB(70, 255, 120), 1.5f));
                        player.playSound(player.getLocation(), Sound.BLOCK_AMETHYST_BLOCK_PLACE, 0.7f, 1.2f);
                        player.sendMessage(UiText.prompt(
                                "Left-click to add, shift-left-click to replace, or drop the shard to finish."));
                        showLocations(player);
                    } catch (IllegalArgumentException exception) {
                        player.sendMessage(UiText.error(exception.getMessage()));
                    }
                });
    }

    @EventHandler
    public void onWandDrop(PlayerDropItemEvent event) {
        Player player = event.getPlayer();
        LocationEditSession locationSession = validLocationSession(player, event.getItemDrop().getItemStack());
        if (locationSession != null) {
            event.getItemDrop().remove();
            locationEditSessions.remove(player.getUniqueId());
            removeLocationLabels(player.getUniqueId());
            chatInputService.cancel(player);
            player.sendMessage(UiText.success("Finished editing global locations."));
            Bukkit.getScheduler().runTask(plugin,
                    () -> openLocations(player, locationSession.folder(), locationSession.page(),
                            locationSession.returnFolder(), locationSession.returnPage(),
                            locationSession.returnNpcKey()));
            return;
        }
        EditSession session = validSession(player, event.getItemDrop().getItemStack());
        if (session == null) {
            return;
        }
        event.getItemDrop().remove();
        editSessions.remove(player.getUniqueId());
        removeRouteLabels(player.getUniqueId());
        boolean zone = routeRepository.find(session.routeKey()).map(NpcRoute::isZone).orElse(false);
        player.sendMessage(UiText.success("Finished editing the " + (zone ? "zone" : "route") + "."));
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (player.isOnline()) {
                if (session.onFinished() == null)
                    openRoutes(player);
                else
                    session.onFinished().accept(player);
            }
        });
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        finishEditing(event.getPlayer(), false);
        finishLocationEditing(event.getPlayer());
    }

    private void handleRoutesClick(InventoryClickEvent event, Player player, RoutesHolder holder) {
        String folder = holder.folder();
        int page = holder.page();
        String returnNpcKey = holder.returnNpcKey();
        if (event.getRawSlot() == GuiItems.BACK_SLOT) {
            if (returnNpcKey != null) {
                definitionRepository.find(returnNpcKey).ifPresentOrElse(
                        definition -> npcMenuOpener.accept(player, definition), () -> mainGuiOpener.accept(player));
            } else if (folder.isEmpty())
                mainGuiOpener.accept(player);
            else
                openRoutes(player, RouteBrowserModel.parent(folder), 0, null);
            return;
        }
        if (event.getRawSlot() == 46) {
            openLocations(player, "", 0, folder, page, returnNpcKey);
            return;
        }
        if (event.getRawSlot() == GuiItems.CREATE_SLOT) {
            String npcKey = npcKeyForFolder(folder, returnNpcKey);
            if (npcKey != null)
                createRoute(player, npcKey, false,
                        route -> player.sendMessage(UiText.success("Created route '" + route.getDisplayName() + "'.")),
                        p -> openRoutes(p, folder, page, returnNpcKey));
            return;
        }
        if (event.getRawSlot() == CREATE_ZONE_SLOT) {
            // Zones are listed in the Zones folder, wherever they were created. A name
            // without a group lands in the group being browsed.
            String[] created = {RouteBrowserModel.zoneGroup(folder)};
            createRoute(player, null, true, created[0], route -> {
                created[0] = route.getFolder();
                player.sendMessage(UiText.success("Created zone '" + route.getDisplayName() + "'"
                        + (route.getFolder().isEmpty() ? "." : " in the group " + route.getFolder() + ".")));
            }, p -> openRoutes(p, RouteBrowserModel.zoneGroupFolder(created[0]), 0, returnNpcKey));
            return;
        }
        if (event.getRawSlot() == GuiItems.PREVIOUS_SLOT) {
            if (page > 0)
                openRoutes(player, folder, page - 1, returnNpcKey);
            return;
        }
        if (event.getRawSlot() == GuiItems.NEXT_SLOT) {
            openRoutes(player, folder, page + 1, returnNpcKey);
            return;
        }
        int slot = event.getRawSlot();
        if (slot >= holder.entries().size()) {
            return;
        }
        RouteBrowserModel.Entry entry = holder.entries().get(slot);
        if (entry.folder()) {
            openRoutes(player, entry.path(), 0, returnNpcKey);
            return;
        }
        NpcRoute route = routeRepository.find(entry.path()).orElse(null);
        if (route == null) {
            player.sendMessage(UiText.error("That " + entry.route().kindName() + " no longer exists."));
            return;
        }
        if (event.getClick() == ClickType.MIDDLE) {
            String routeKey = route.getKey();
            String prompt = route.isZone()
                    ? "Enter a new zone name, a group/name to move it, or /name to take it out of its group:"
                    : "Enter a new route name:";
            chatInputService.request(player, prompt, value -> {
                NpcRoute current = routeRepository.find(routeKey).orElse(null);
                if (current == null) {
                    player.sendMessage(UiText.error("That " + route.kindName() + " no longer exists."));
                    openRoutes(player, folder, page, returnNpcKey);
                    return;
                }
                String oldFolder = current.getFolder();
                try {
                    current.rename(value);
                    routeRepository.save(current);
                    player.sendMessage(UiText.success(
                            (current.isZone() ? "Zone" : "Route") + " renamed to '" + current.getDisplayName() + "'"
                                    + (current.getFolder().equals(oldFolder)
                                            ? "."
                                            : current.getFolder().isEmpty()
                                                    ? " and moved out of its group."
                                                    : " and moved to the group " + current.getFolder() + ".")));
                } catch (IllegalArgumentException exception) {
                    player.sendMessage(UiText.error(exception.getMessage()));
                }
                // Follow a zone into its new group.
                boolean moved = current.isZone() && !current.getFolder().equals(oldFolder);
                openRoutes(player, moved ? RouteBrowserModel.zoneGroupFolder(current.getFolder()) : folder,
                        moved ? 0 : page, returnNpcKey);
            }, () -> openRoutes(player, folder, page, returnNpcKey));
        } else if (event.isRightClick() && event.isShiftClick()) {
            openDeleteConfirmation(player, route, folder, page, returnNpcKey);
        } else if (event.isLeftClick() && event.isShiftClick() && !route.isZone()) {
            route.setMode(route.getMode().next());
            routeRepository.save(route);
            player.sendMessage(UiText.success("'" + route.getDisplayName() + "' now walks: " + modeLabel(route)
                    + ". " + route.getMode().description() + "."));
            openRoutes(player, folder, page, returnNpcKey);
        } else if (event.getClick() == ClickType.RIGHT) {
            Bukkit.getScheduler().runTask(plugin, () -> {
                if (player.isOnline() && player.getOpenInventory().getTopInventory().getHolder() == holder)
                    teleportToFirstPoint(player, route);
            });
        } else if (event.isLeftClick()) {
            beginEditing(player, route, p -> openRoutes(p, folder, page, returnNpcKey));
        }
    }

    private void teleportToFirstPoint(Player player, NpcRoute route) {
        List<RoutePoint> points = route.getPoints();
        String pointName = route.isZone() ? "corner" : "waypoint";
        String displayName = route.getDisplayName();
        if (points.isEmpty()) {
            player.sendMessage(UiText.warning("Add a " + pointName + " before teleporting to '" + displayName + "'."));
            return;
        }
        RoutePoint firstPoint = route.isZone() ? points.getFirst() : route.layout().points().getFirst();
        Location destination = firstPoint.toWalkingLocation();
        if (destination == null) {
            player.sendMessage(
                    UiText.error("The world for " + route.kindName() + " '" + displayName + "' is not available."));
            return;
        }
        player.closeInventory();
        player.teleportAsync(destination).whenComplete((teleported, error) -> {
            if (player.isOnline()) {
                player.sendMessage(error == null && Boolean.TRUE.equals(teleported)
                        ? UiText.success("Teleported to the first " + pointName + " of '" + displayName + "'.")
                        : UiText.error("Could not teleport to '" + displayName + "'."));
            }
        });
    }

    private void handleLocationsClick(InventoryClickEvent event, Player player, LocationsHolder holder) {
        int slot = event.getRawSlot();
        if (slot == GuiItems.BACK_SLOT) {
            if (holder.folder().isEmpty() && MAIN_MENU_RETURN.equals(holder.returnFolder()))
                mainGuiOpener.accept(player);
            else if (holder.folder().isEmpty())
                openRoutes(player, holder.returnFolder(), holder.returnPage(), holder.returnNpcKey());
            else
                openLocations(player, LocationBrowserModel.parent(holder.folder()), 0, holder.returnFolder(),
                        holder.returnPage(), holder.returnNpcKey());
            return;
        }
        if (slot == GuiItems.PREVIOUS_SLOT) {
            if (holder.page() > 0)
                openLocations(player, holder.folder(), holder.page() - 1, holder.returnFolder(), holder.returnPage(),
                        holder.returnNpcKey());
            return;
        }
        if (slot == 48) {
            openLocationReorder(player, holder);
            return;
        }
        if (slot == GuiItems.CREATE_SLOT) {
            beginLocationEditing(player, holder);
            return;
        }
        if (slot == 53) {
            openLocations(player, holder.folder(), holder.page() + 1, holder.returnFolder(), holder.returnPage(),
                    holder.returnNpcKey());
            return;
        }
        List<LocationBrowserModel.Entry> entries = locationEntries(holder.folder());
        int index = holder.page() * PAGE_SIZE + slot;
        if (slot < 0 || slot >= PAGE_SIZE || index < 0 || index >= entries.size())
            return;
        LocationBrowserModel.Entry entry = entries.get(index);
        if (entry.folder()) {
            if (event.isRightClick())
                openGroupIconPicker(player, entry.path(), entry.label(), holder);
            else
                openLocations(player, entry.path(), 0, holder.returnFolder(), holder.returnPage(),
                        holder.returnNpcKey());
            return;
        }
        NamedLocation named = entry.location();
        if (event.getClick() == ClickType.MIDDLE) {
            named = named.withIcon(player.getInventory().getItemInMainHand());
            locationRepository.save(named);
            player.sendMessage(UiText.info(named.icon() == null ? "Location icon cleared." : "Location icon updated."));
            openLocations(player, holder.folder(), holder.page(), holder.returnFolder(), holder.returnPage(),
                    holder.returnNpcKey());
        } else if (event.isRightClick() && event.isShiftClick()) {
            locationRepository.delete(named);
            player.sendMessage(UiText.success("Deleted global location '" + named.displayName() + "'."));
            openLocations(player, holder.folder(), holder.page(), holder.returnFolder(), holder.returnPage(),
                    holder.returnNpcKey());
        } else if (event.isLeftClick()) {
            Location destination = named.location().toLocation();
            if (destination == null) {
                player.sendMessage(
                        UiText.error("The world for location '" + named.displayName() + "' is not available."));
                return;
            }
            player.closeInventory();
            player.teleport(destination);
            player.sendMessage(UiText.success("Teleported to '" + named.displayName() + "'."));
        }
    }

    /** Choose a location group's icon by clicking an item in your inventory. */
    private void openGroupIconPicker(Player player, String group, String label, LocationsHolder back) {
        GroupIconPicker.open(player, label, "location lists", locationRepository.groupIcon(group),
                (clicker, icon) -> locationRepository.setGroupIcon(group, icon), clicker -> openLocations(clicker,
                        back.folder(), back.page(), back.returnFolder(), back.returnPage(), back.returnNpcKey()),
                "the locations");
    }

    private void beginLocationEditing(Player player, LocationsHolder back) {
        finishEditing(player, false);
        finishLocationEditing(player);
        UUID token = UUID.randomUUID();
        LocationEditSession session = new LocationEditSession(token, back.folder(), back.page(), back.returnFolder(),
                back.returnPage(), back.returnNpcKey());
        locationEditSessions.put(player.getUniqueId(), session);
        ItemStack held = player.getInventory().getItemInMainHand();
        player.getInventory().setItemInMainHand(createLocationWand(session));
        if (!held.getType().isAir()) {
            player.getInventory().addItem(held).values()
                    .forEach(leftover -> player.getWorld().dropItemNaturally(player.getLocation(), leftover));
        }
        player.closeInventory();
        player.sendMessage(UiText.info("Placing a new global location."));
        player.sendMessage(UiText.prompt(
                "Left-click to add a location, shift-left-click one to replace it, right-click to delete one, and drop the shard to finish."));
        showLocations(player);
    }

    private ItemStack createLocationWand(LocationEditSession session) {
        ItemStack wand = new ItemStack(Material.AMETHYST_SHARD);
        ItemMeta meta = wand.getItemMeta();
        meta.displayName(LegacyText.component(LegacyText.GREEN + "Global Location Editor"));
        meta.lore(LegacyText
                .components(List.of(LegacyText.GRAY + "Unique editor: " + session.token().toString().substring(0, 8),
                        LegacyText.YELLOW + "Left-click a block: set position",
                        LegacyText.YELLOW + "Shift-left-click a location: replace it",
                        LegacyText.RED + "Right-click a location: delete it",
                        LegacyText.GREEN + "Global locations are highlighted in green",
                        LegacyText.GRAY + "Drop: finish editing")));
        meta.setEnchantmentGlintOverride(true);
        meta.addItemFlags(ItemFlag.HIDE_ENCHANTS);
        meta.getPersistentDataContainer().set(locationWandTokenKey, PersistentDataType.STRING,
                session.token().toString());
        wand.setItemMeta(meta);
        return wand;
    }

    private LocationEditSession validLocationSession(Player player, ItemStack item) {
        LocationEditSession session = locationEditSessions.get(player.getUniqueId());
        if (session == null || item == null || item.getType() != Material.AMETHYST_SHARD || !item.hasItemMeta()) {
            return null;
        }
        String token = item.getItemMeta().getPersistentDataContainer().get(locationWandTokenKey,
                PersistentDataType.STRING);
        return session.token().toString().equals(token) ? session : null;
    }

    private void finishLocationEditing(Player player) {
        LocationEditSession session = locationEditSessions.remove(player.getUniqueId());
        removeLocationLabels(player.getUniqueId());
        if (session != null)
            removeLocationWand(player, session);
    }

    private void removeLocationWand(Player player, LocationEditSession session) {
        ItemStack[] contents = player.getInventory().getContents();
        for (int slot = 0; slot < contents.length; slot++) {
            ItemStack item = contents[slot];
            ItemMeta meta = item == null ? null : item.getItemMeta();
            if (item != null && item.getType() == Material.AMETHYST_SHARD && meta != null && session.token().toString()
                    .equals(meta.getPersistentDataContainer().get(locationWandTokenKey, PersistentDataType.STRING))) {
                player.getInventory().setItem(slot, null);
            }
        }
    }

    private void handleLocationReorderClick(InventoryClickEvent event, Player player, ReorderLocationsHolder holder) {
        event.setCancelled(true);
        if (!isTopInventoryClick(event))
            return;
        int slot = event.getRawSlot();
        if (slot == 45 && holder.page > 0) {
            openLocationReorder(player, holder, holder.page - 1);
            return;
        }
        if (slot == 53 && (holder.page + 1) * PAGE_SIZE < holder.keys.size()) {
            openLocationReorder(player, holder, holder.page + 1);
            return;
        }
        if (slot == 48) {
            ReorderSupport.clearSelection(player, holder, reorderLocationKey);
            try {
                locationRepository.reorder(holder.keys);
                player.sendMessage(UiText.success("Location order saved."));
                openLocations(player, holder.back.folder(), holder.back.page(), holder.back.returnFolder(),
                        holder.back.returnPage(), holder.back.returnNpcKey());
            } catch (IllegalArgumentException exception) {
                player.sendMessage(
                        UiText.info("The location list changed while you were editing. Please reorder it again."));
                openLocationReorder(player, holder.back);
            }
            return;
        }
        if (slot == 50) {
            ReorderSupport.clearSelection(player, holder, reorderLocationKey);
            openLocations(player, holder.back.folder(), holder.back.page(), holder.back.returnFolder(),
                    holder.back.returnPage(), holder.back.returnNpcKey());
            return;
        }
        ReorderSupport.selectOrMove(event, player, holder, PAGE_SIZE, reorderLocationKey, this::reorderLocationItem,
                inventory -> renderLocationReorder(inventory, holder));
    }

    private void handleDeleteClick(InventoryClickEvent event, Player player, DeleteRouteHolder holder) {
        if (event.getRawSlot() == 15) {
            openRoutes(player, holder.folder(), holder.page(), holder.returnNpcKey());
            return;
        }
        if (event.getRawSlot() != 11) {
            return;
        }
        NpcRoute route = routeRepository.find(holder.routeKey()).orElse(null);
        if (route == null) {
            openRoutes(player, holder.folder(), holder.page(), holder.returnNpcKey());
            return;
        }
        int affected = 0;
        for (NpcDefinition definition : definitionRepository.findAll()) {
            if (definition.removeRouteReferences(route.getKey())) {
                definitionRepository.save(definition);
                affected++;
            }
        }
        if (sceneRepository != null) {
            for (dev.blockfolk.model.Scene scene : sceneRepository.findAll()) {
                if (scene.removeActions(action -> action.type() == dev.blockfolk.model.BehaviourActionType.SET_ROUTE
                        && action.value() != null && dev.blockfolk.model.Scene.tryKey(action.value())
                                .map(key -> key.equals(route.getKey())).orElse(false)))
                    sceneRepository.save(scene);
            }
        }
        if (behaviourService != null)
            behaviourService.removeRoute(route.getKey());
        routeRepository.delete(route);
        player.sendMessage(UiText.success("Deleted " + route.kindName() + " '" + route.getDisplayName()
                + "' and unassigned " + affected + " preset(s)."));
        openRoutes(player, holder.folder(), holder.page(), holder.returnNpcKey());
    }

    private void openDeleteConfirmation(Player player, NpcRoute route, String folder, int page, String returnNpcKey) {
        Inventory inventory = Bukkit.createInventory(new DeleteRouteHolder(route.getKey(), folder, page, returnNpcKey),
                27, UiText.title(route.isZone() ? "Delete Zone" : "Delete Route", route.getDisplayName()));
        int users = usersOf(route);
        inventory.setItem(11, GuiItems.confirm(List.of("Permanently deletes this " + route.kindName(),
                users == 0 ? "No NPC preset uses it" : users + " NPC preset(s) using it will be unassigned")));
        inventory.setItem(15, GuiItems.cancel());
        GuiLayout.fillMainBar(inventory);
        player.openInventory(inventory);
    }

    /**
     * NPC presets whose own actions, or whose variants' behaviour rows, use this
     * route or zone.
     */
    private int usersOf(NpcRoute route) {
        int count = 0;
        for (NpcDefinition definition : definitionRepository.findAll()) {
            if (uses(definition, route))
                count++;
        }
        return count;
    }

    /** Whether the preset's own actions, or a variant's behaviour rows, use it. */
    private boolean uses(NpcDefinition definition, NpcRoute route) {
        return definition.getReferencedRouteKeys().contains(route.getKey()) || instanceRegistry
                .findByDefinition(definition).stream().anyMatch(instance -> instance.referencesRoute(route.getKey()));
    }

    private List<RouteBrowserModel.Entry> routeEntries(String folder) {
        return RouteBrowserModel.entries(routeRepository.findAll(), definitionRepository.findAll(), folder, (npcKey,
                zone) -> definitionRepository.find(npcKey).map(definition -> uses(definition, zone)).orElse(false));
    }

    private List<LocationBrowserModel.Entry> locationEntries(String folder) {
        return LocationBrowserModel.entries(locationRepository.findAll(), folder);
    }

    private String locationFolderLabel(String folder) {
        return locationEntries(LocationBrowserModel.parent(folder)).stream()
                .filter(entry -> entry.folder() && entry.path().equals(folder)).map(LocationBrowserModel.Entry::label)
                .findFirst().orElse(folder);
    }

    private String locationFolderDisplayPath(String folder) {
        int depth = folder.split("/").length;
        for (NamedLocation location : locationRepository.findAll()) {
            if (!location.key().startsWith(folder + "/"))
                continue;
            String displayName = location.displayName();
            int end = -1;
            for (int index = 0; index < depth; index++) {
                end = displayName.indexOf('/', end + 1);
                if (end < 0)
                    return folder;
            }
            return displayName.substring(0, end);
        }
        return folder;
    }

    private String routeBrowserTitle(String folder) {
        return folder.isEmpty() ? "Blockfolk Routes" : "Routes: " + routeBrowserLabel(folder);
    }

    private String routeBrowserLabel(String folder) {
        if (RouteBrowserModel.isZonesFolder(folder)) {
            String group = RouteBrowserModel.zoneGroup(folder);
            return group.isEmpty() ? "Zones" : "Zones/" + group;
        }
        if (!RouteBrowserModel.isNpcFolder(folder)) {
            return folder.isEmpty() ? "Root" : folder;
        }
        String npcKey = RouteBrowserModel.npcKey(folder);
        String npcName = definitionRepository.find(npcKey).map(NpcDefinition::getDisplayName).orElse(npcKey);
        return npcName;
    }

    public void beginEditing(Player player, NpcRoute route) {
        beginEditing(player, route, null);
    }

    /**
     * Gives the player the route wand for {@code route}; dropping it runs
     * {@code onFinished}, or opens the Routes menu when that is null.
     */
    public void beginEditing(Player player, NpcRoute route, Consumer<Player> onFinished) {
        finishEditing(player, false);
        UUID token = UUID.randomUUID();
        editSessions.put(player.getUniqueId(), new EditSession(route.getKey(), token, onFinished));

        ItemStack held = player.getInventory().getItemInMainHand();
        player.getInventory().setItemInMainHand(createWand(route, token));
        if (!held.getType().isAir()) {
            player.getInventory().addItem(held).values()
                    .forEach(leftover -> player.getWorld().dropItemNaturally(player.getLocation(), leftover));
        }
        player.closeInventory();
        player.sendMessage(UiText.info("Editing " + route.kindName() + " '" + route.getDisplayName() + "'."));
        player.sendMessage(UiText.prompt(route.isZone()
                ? "Left-click blocks to add outline corners, shift-right-click to remove one, and drop the shard to save and finish."
                : "Left-click blocks to add, right-click to edit waypoint actions, shift-right-click to remove, and drop the shard to save and finish."));
        showRoutePoints(player, route);
    }

    /** The route's mode, with the direction for routes that have a Start. */
    static String modeLabel(NpcRoute route) {
        RouteMode mode = route.getMode();
        if (mode == RouteMode.AUTO && !route.getPoints().isEmpty())
            return "Auto (" + (route.layout().loops() ? "loops" : "back and forth") + ")";
        return mode.label() + (route.isReversed() && mode != RouteMode.AUTO ? " (flipped)" : "");
    }

    /**
     * Right-click into the air with the route shard: swap Start and End (or a
     * loop's direction). Auto routes have neither.
     */
    @EventHandler
    public void onRouteFlip(PlayerInteractEvent event) {
        if (event.getHand() != EquipmentSlot.HAND || event.getAction() != Action.RIGHT_CLICK_AIR)
            return;
        Player player = event.getPlayer();
        EditSession session = validSession(player, event.getItem());
        if (session == null)
            return;
        NpcRoute route = routeRepository.find(session.routeKey()).orElse(null);
        if (route == null || route.isZone())
            return;
        event.setCancelled(true);
        RouteMode mode = route.getMode();
        if (mode == RouteMode.AUTO || mode == RouteMode.BACK_AND_FORTH) {
            player.sendMessage(UiText.info("This route has no Start or End to flip. Set it to Once, There and back"
                    + " or Loop with shift-left-click in the Routes menu."));
            return;
        }
        route.setReversed(!route.isReversed());
        routeRepository.save(route);
        player.sendMessage(UiText.success(mode == RouteMode.LOOP
                ? "NPCs now walk the loop the other way."
                : "Start and End swapped."));
        player.playSound(player.getLocation(), Sound.BLOCK_AMETHYST_BLOCK_CHIME, 0.7f, 1.0f);
        showRoutePoints(player, route);
    }

    private ItemStack createWand(NpcRoute route, UUID token) {
        ItemStack wand = new ItemStack(Material.AMETHYST_SHARD);
        ItemMeta meta = wand.getItemMeta();
        if (route.isZone()) {
            meta.displayName(LegacyText.component(LegacyText.YELLOW + "Zone Editor: " + route.getDisplayName()));
            meta.lore(LegacyText
                    .components(List.of(LegacyText.GRAY + "Unique editor: " + token.toString().substring(0, 8),
                            LegacyText.YELLOW + "Left-click a block: add outline corner",
                            LegacyText.GRAY + "New corners bend the nearest edge",
                            LegacyText.YELLOW + "Shift-right-click: remove corner",
                            LegacyText.GOLD + "NPCs wander anywhere inside the outline",
                            LegacyText.GRAY + "Height follows the corners, " + ZoneShape.VERTICAL_MARGIN
                                    + " blocks either way",
                            LegacyText.GRAY + "The action bar shows if you stand inside",
                            LegacyText.GREEN + "Drop: save and finish")));
        } else {
            meta.displayName(LegacyText.component(LegacyText.LIGHT_PURPLE + "Route Editor: " + route.getDisplayName()));
            meta.lore(LegacyText
                    .components(List.of(LegacyText.GRAY + "Unique editor: " + token.toString().substring(0, 8),
                            LegacyText.YELLOW + "Left-click a block: add point",
                            LegacyText.GOLD + "Right-click: edit point actions",
                            LegacyText.YELLOW + "Shift-right-click: remove point",
                            LegacyText.LIGHT_PURPLE + "Points and walking order stay highlighted",
                            LegacyText.GRAY + "Walks: " + modeLabel(route),
                            LegacyText.YELLOW + "Right-click the air: flip Start and End",
                            LegacyText.GRAY + "The white line shows where an NPC here would join",
                            LegacyText.RED + "Red legs are unreachable (checked while held)",
                            LegacyText.GREEN + "Drop: save and finish")));
        }
        meta.setEnchantmentGlintOverride(true);
        meta.addItemFlags(ItemFlag.HIDE_ENCHANTS);
        meta.getPersistentDataContainer().set(wandRouteKey, PersistentDataType.STRING, route.getKey());
        meta.getPersistentDataContainer().set(wandTokenKey, PersistentDataType.STRING, token.toString());
        wand.setItemMeta(meta);
        return wand;
    }

    private EditSession validSession(Player player, ItemStack item) {
        EditSession session = editSessions.get(player.getUniqueId());
        if (session == null || item == null || item.getType() != Material.AMETHYST_SHARD || !item.hasItemMeta()) {
            return null;
        }
        ItemMeta meta = item.getItemMeta();
        if (meta == null) {
            return null;
        }
        String routeKey = meta.getPersistentDataContainer().get(wandRouteKey, PersistentDataType.STRING);
        String token = meta.getPersistentDataContainer().get(wandTokenKey, PersistentDataType.STRING);
        return session.routeKey().equals(routeKey) && session.token().toString().equals(token) ? session : null;
    }

    private void finishEditing(Player player, boolean notify) {
        EditSession session = editSessions.remove(player.getUniqueId());
        removeRouteLabels(player.getUniqueId());
        if (session == null) {
            return;
        }
        chatInputService.cancel(player);
        ItemStack[] contents = player.getInventory().getContents();
        for (int slot = 0; slot < contents.length; slot++) {
            ItemStack item = contents[slot];
            if (matches(item, session)) {
                player.getInventory().setItem(slot, null);
            }
        }
        if (notify) {
            player.sendMessage(UiText.success("Finished editing the route."));
        }
    }

    private boolean matches(ItemStack item, EditSession session) {
        if (item == null || item.getType() != Material.AMETHYST_SHARD || !item.hasItemMeta()) {
            return false;
        }
        ItemMeta meta = item.getItemMeta();
        if (meta == null) {
            return false;
        }
        String routeKey = meta.getPersistentDataContainer().get(wandRouteKey, PersistentDataType.STRING);
        String token = meta.getPersistentDataContainer().get(wandTokenKey, PersistentDataType.STRING);
        return session.routeKey().equals(routeKey) && session.token().toString().equals(token);
    }

    private boolean isTopInventoryClick(InventoryClickEvent event) {
        int slot = event.getRawSlot();
        return slot >= 0 && slot < event.getView().getTopInventory().getSize();
    }

    private void showRoutePoints() {
        Set<NpcRoute> probed = new HashSet<>();
        for (Map.Entry<UUID, EditSession> entry : editSessions.entrySet()) {
            Player player = Bukkit.getPlayer(entry.getKey());
            NpcRoute route = routeRepository.find(entry.getValue().routeKey()).orElse(null);
            if (player != null && player.isOnline() && route != null) {
                showRoutePoints(player, route);
                if (!route.isZone() && validSession(player, player.getInventory().getItemInMainHand()) != null)
                    probed.add(route);
            }
        }
        if (legProbe != null)
            legProbe.watch(probed);
        for (UUID playerId : List.copyOf(routeLabels.keySet())) {
            Player player = Bukkit.getPlayer(playerId);
            if (player == null || !editSessions.containsKey(playerId))
                removeRouteLabels(playerId);
        }
        for (UUID playerId : locationEditSessions.keySet()) {
            Player player = Bukkit.getPlayer(playerId);
            if (player != null && player.isOnline())
                showLocations(player);
        }
        for (Player player : Bukkit.getOnlinePlayers()) {
            UUID playerId = player.getUniqueId();
            if (locationEditSessions.containsKey(playerId))
                continue;
            if (locationPreviewActive.test(player))
                showLocations(player);
            else if (locationLabels.containsKey(playerId))
                removeLocationLabels(playerId);
        }
        // Drop labels of players who left while previewing.
        for (UUID playerId : List.copyOf(locationLabels.keySet())) {
            if (Bukkit.getPlayer(playerId) == null)
                removeLocationLabels(playerId);
        }
    }

    private void showLocations(Player player) {
        Particle.DustOptions dust = new Particle.DustOptions(Color.fromRGB(70, 255, 120), 1.5f);
        Location playerLocation = player.getLocation();
        Map<String, TextDisplay> labels = locationLabels.computeIfAbsent(player.getUniqueId(),
                ignored -> new HashMap<>());
        Set<String> visibleKeys = new HashSet<>();
        for (NamedLocation named : locationRepository.findAll()) {
            Location location = named.location().toLocation();
            if (location == null || location.getWorld() != player.getWorld())
                continue;
            player.spawnParticle(Particle.DUST, location.clone().add(0.0, 0.1, 0.0), 6, 0.22, 0.08, 0.22, 0.0, dust);
            if (location.distanceSquared(playerLocation) > LOCATION_LABEL_RANGE_SQUARED
                    || !location.getWorld().isChunkLoaded(location.getBlockX() >> 4, location.getBlockZ() >> 4))
                continue;
            visibleKeys.add(named.key());
            Location labelLocation = location.clone().add(0.0, 0.8, 0.0);
            TextDisplay label = labels.get(named.key());
            if (label == null || !label.isValid() || label.getWorld() != location.getWorld()) {
                if (label != null)
                    label.remove();
                label = location.getWorld().spawn(labelLocation, TextDisplay.class, display -> {
                    display.setPersistent(false);
                    display.setVisibleByDefault(false);
                    display.setBillboard(Display.Billboard.CENTER);
                    display.setShadowed(true);
                    display.text(Component.text(named.displayName()));
                });
                labels.put(named.key(), label);
                player.showEntity(plugin, label);
            } else {
                if (!label.getLocation().equals(labelLocation))
                    label.teleport(labelLocation);
                Component name = Component.text(named.displayName());
                if (!name.equals(label.text()))
                    label.text(name);
            }
        }
        labels.entrySet().removeIf(entry -> {
            if (visibleKeys.contains(entry.getKey()))
                return false;
            entry.getValue().remove();
            return true;
        });
        if (labels.isEmpty())
            locationLabels.remove(player.getUniqueId());
    }

    private void removeLocationLabels(UUID playerId) {
        Map<String, TextDisplay> labels = locationLabels.remove(playerId);
        if (labels != null)
            labels.values().forEach(TextDisplay::remove);
    }

    private void showRoutePoints(Player player, NpcRoute route) {
        if (route.getPoints().isEmpty()) {
            removeRouteLabels(player.getUniqueId());
            return;
        }
        if (route.isZone()) {
            showZone(player, route);
            return;
        }
        RouteLayout layout = route.layout();
        List<RoutePoint> points = layout.points();
        List<RoutePoint> source = route.getPoints();
        int count = points.size();
        Location[] locations = new Location[count];
        for (int index = 0; index < count; index++) {
            RoutePoint point = points.get(index);
            Location location = point.toWalkingLocation();
            if (location == null || location.getWorld() != player.getWorld()) {
                continue;
            }
            location.add(0.0, 0.1, 0.0);
            locations[index] = location;
            Color color = point.actions().isEmpty() ? Color.fromRGB(190, 80, 255) : Color.fromRGB(255, 170, 30);
            Particle.DustOptions dust = new Particle.DustOptions(color, 1.5f);
            player.spawnParticle(Particle.DUST, location, 5, 0.22, 0.08, 0.22, 0.0, dust);
        }

        Map<String, LabelSpec> labels = new HashMap<>();
        boolean closingBlocked = layout.loops()
                && reach(route, source, points.getLast(), points.getFirst()) != LegReach.OPEN;
        boolean loops = layout.loops() && !closingBlocked;
        // Once walks one way only; every other line goes both ways.
        boolean twoWay = !loops && layout.mode() != RouteMode.ONCE;
        for (int index = 0; index + 1 < count; index++)
            showLeg(player, route, source, points, locations, index, index + 1, twoWay, PATH_COLOR, labels);
        if (layout.loops() && count >= 3)
            showLeg(player, route, source, points, locations, count - 1, 0, false, LOOP_CLOSING_COLOR, labels);

        int entry = layout.entryIndex(player.getLocation());
        if (locations[entry] != null)
            showEntry(player, layout, locations, entry, loops);

        for (int index = 0; index < count; index++) {
            if (locations[index] == null)
                continue;
            List<String> lines = waypointLabel(points.get(index), index, layout, layout.isEnd(index) && !loops,
                    closingBlocked);
            if (!lines.isEmpty())
                labels.put("point:" + index, new LabelSpec(locations[index].clone().add(0.0, 2.0, 0.0), lines));
        }
        syncRouteLabels(player, labels);
    }

    /**
     * A zone's outline at walking height, a number on each corner, and on the
     * action bar whether the player stands inside (only with the shard held).
     */
    private void showZone(Player player, NpcRoute zone) {
        List<RoutePoint> corners = zone.getPoints();
        int count = corners.size();
        Location[] locations = new Location[count];
        Particle.DustOptions cornerDust = new Particle.DustOptions(ZONE_CORNER_COLOR, 1.6f);
        for (int index = 0; index < count; index++) {
            Location location = corners.get(index).toWalkingLocation();
            if (location == null || location.getWorld() != player.getWorld())
                continue;
            location.add(0.0, 0.1, 0.0);
            locations[index] = location;
            player.spawnParticle(Particle.DUST, location, 5, 0.22, 0.08, 0.22, 0.0, cornerDust);
        }
        Particle.DustOptions edgeDust = new Particle.DustOptions(ZONE_EDGE_COLOR, 0.9f);
        for (int index = 0; index + 1 < count; index++)
            showZoneEdge(player, locations[index], locations[index + 1], edgeDust);
        if (count >= ZoneShape.MIN_CORNERS)
            showZoneEdge(player, locations[count - 1], locations[0], edgeDust);

        ZoneShape shape = zone.zoneShape();
        Map<String, LabelSpec> labels = new HashMap<>();
        for (int index = 0; index < count; index++) {
            if (locations[index] == null)
                continue;
            List<String> lines = new ArrayList<>();
            lines.add(LegacyText.GOLD + "Corner " + (index + 1));
            if (shape == null && index == count - 1)
                lines.add(LegacyText.GRAY + "Add " + (ZoneShape.MIN_CORNERS - count) + " more to enclose an area");
            labels.put("corner:" + index, new LabelSpec(locations[index].clone().add(0.0, 1.6, 0.0), lines));
        }
        syncRouteLabels(player, labels);

        if (validSession(player, player.getInventory().getItemInMainHand()) == null)
            return;
        Location feet = player.getLocation();
        String status;
        if (shape == null)
            status = LegacyText.GRAY + "Zone needs " + (ZoneShape.MIN_CORNERS - count) + " more corner(s)";
        else if (!corners.getFirst().worldName().equals(player.getWorld().getName()))
            status = LegacyText.GRAY + "This zone is in another world";
        else if (!shape.contains(feet.getX(), feet.getZ()))
            status = LegacyText.RED + "Outside the zone";
        else if (!shape.allowsFeetY(feet.getBlockY()))
            status = LegacyText.GOLD + "Inside the outline, but out of the zone's height range";
        else
            status = LegacyText.GREEN + "Inside the zone";
        player.sendActionBar(LegacyText.component(status));
    }

    private void showZoneEdge(Player player, Location from, Location to, Particle.DustOptions dust) {
        if (from != null && to != null)
            showParticleLine(player, from, to, dust, PATH_PARTICLE_SPACING);
    }

    private enum LegReach {
        OPEN, BLOCKED_ONE_WAY, BLOCKED
    }

    private LegReach reach(NpcRoute route, List<RoutePoint> source, RoutePoint from, RoutePoint to) {
        if (legStore == null)
            return LegReach.OPEN;
        boolean forward = legStore.isBlocked(route.getKey(), source, from, to);
        boolean backward = legStore.isBlocked(route.getKey(), source, to, from);
        if (forward && backward)
            return LegReach.BLOCKED;
        return forward || backward ? LegReach.BLOCKED_ONE_WAY : LegReach.OPEN;
    }

    private void showLeg(Player player, NpcRoute route, List<RoutePoint> source, List<RoutePoint> points,
            Location[] locations, int fromIndex, int toIndex, boolean twoWay, Color color,
            Map<String, LabelSpec> labels) {
        Location from = locations[fromIndex];
        Location to = locations[toIndex];
        if (from == null || to == null)
            return;
        LegReach reach = reach(route, source, points.get(fromIndex), points.get(toIndex));
        boolean closing = color == LOOP_CLOSING_COLOR;
        if (reach == LegReach.OPEN) {
            showPathSegment(player, from, to, color, twoWay);
            return;
        }
        // NPCs avoid this leg: no direction chevrons, just a red line and a note.
        showParticleLine(player, from, to, new Particle.DustOptions(BLOCKED_COLOR, 0.9f), PATH_PARTICLE_SPACING);
        String note;
        if (closing)
            note = LegacyText.RED + "\u2716 Can't close the loop";
        else if (reach == LegReach.BLOCKED)
            note = LegacyText.RED + "\u2716 Unreachable";
        else
            note = LegacyText.RED + "\u2716 Only walkable one way";
        Location middle = from.clone().add(to.clone().subtract(from).multiply(0.5)).add(0.0, 0.8, 0.0);
        labels.put("leg:" + fromIndex + ":" + toIndex, new LabelSpec(middle, List.of(note)));
    }

    /**
     * Shows where an NPC standing at the player's position would join the route and
     * which way it would walk from there.
     */
    private void showEntry(Player player, RouteLayout layout, Location[] locations, int entry, boolean loops) {
        Location target = locations[entry];
        Location feet = player.getLocation().add(0.0, 0.1, 0.0);
        Particle.DustOptions dust = new Particle.DustOptions(ENTRY_COLOR, 0.7f);
        if (feet.getWorld() == target.getWorld() && feet.distanceSquared(target) > 2.25) {
            showParticleLine(player, feet, target, dust, ENTRY_PARTICLE_SPACING);
            showChevron(player, feet, target, 0.85, dust);
        }
        int count = locations.length;
        if (count < 2)
            return;
        int direction = layout.entryDirection(entry);
        int next = entry + direction;
        if (next < 0 || next >= count)
            next = loops && count >= 3 ? Math.floorMod(next, count) : entry - direction;
        if (next >= 0 && next < count && locations[next] != null)
            showChevron(player, target, locations[next], 0.5, new Particle.DustOptions(ENTRY_COLOR, 1.2f));
    }

    private List<String> waypointLabel(RoutePoint point, int index, RouteLayout layout, boolean lineEnd,
            boolean closingBlocked) {
        List<String> lines = new ArrayList<>();
        boolean once = layout.mode() == RouteMode.ONCE;
        if (lineEnd && layout.directional()) {
            if (index == 0)
                lines.add(LegacyText.GREEN + "\u25B6 Start" + (once ? "" : LegacyText.GRAY + " (stops here on return)"));
            else
                lines.add(once
                        ? LegacyText.GOLD + "\u25A0 End " + LegacyText.GRAY + "(stops here)"
                        : LegacyText.AQUA + "\u21A9 End " + LegacyText.GRAY + "(turns back)");
        } else if (lineEnd) {
            if (RouteLayout.hasPause(point))
                lines.add(LegacyText.GOLD + "\u23F8 Pauses here");
            else if (closingBlocked)
                lines.add(LegacyText.AQUA + "\u21A9 Turns back " + LegacyText.GRAY + "(no way to the start)");
            else
                lines.add(LegacyText.AQUA + "\u21A9 Turns back");
        }
        List<BehaviourAction> actions = point.actions();
        for (int action = 0; action < actions.size(); action++) {
            String summary = dev.blockfolk.util.TextUtil
                    .abbreviateSingleLine(actionSummarizer.apply(actions.get(action)), LABEL_SUMMARY_LENGTH);
            lines.add(LegacyText.GRAY + (action + 1) + ". " + LegacyText.WHITE + summary);
        }
        if (!lines.isEmpty())
            lines.addFirst(LegacyText.DARK_GRAY + "#" + (index + 1));
        return lines;
    }

    private record LabelSpec(Location location, List<String> lines) {
    }

    private void syncRouteLabels(Player player, Map<String, LabelSpec> specs) {
        Map<String, TextDisplay> labels = routeLabels.computeIfAbsent(player.getUniqueId(), ignored -> new HashMap<>());
        Location playerLocation = player.getLocation();
        Set<String> visible = new HashSet<>();
        for (Map.Entry<String, LabelSpec> entry : specs.entrySet()) {
            Location location = entry.getValue().location();
            if (location.distanceSquared(playerLocation) > LOCATION_LABEL_RANGE_SQUARED
                    || !location.getWorld().isChunkLoaded(location.getBlockX() >> 4, location.getBlockZ() >> 4))
                continue;
            visible.add(entry.getKey());
            Component text = LegacyText.component(String.join("\n", entry.getValue().lines()));
            TextDisplay label = labels.get(entry.getKey());
            if (label == null || !label.isValid() || label.getWorld() != location.getWorld()) {
                if (label != null)
                    label.remove();
                label = location.getWorld().spawn(location, TextDisplay.class, display -> {
                    display.setPersistent(false);
                    display.setVisibleByDefault(false);
                    display.setBillboard(Display.Billboard.CENTER);
                    display.setShadowed(true);
                    display.setLineWidth(240);
                    display.text(text);
                });
                labels.put(entry.getKey(), label);
                player.showEntity(plugin, label);
            } else {
                if (!label.getLocation().equals(location))
                    label.teleport(location);
                if (!text.equals(label.text()))
                    label.text(text);
            }
        }
        labels.entrySet().removeIf(entry -> {
            if (visible.contains(entry.getKey()))
                return false;
            entry.getValue().remove();
            return true;
        });
        if (labels.isEmpty())
            routeLabels.remove(player.getUniqueId());
    }

    private void removeRouteLabels(UUID playerId) {
        Map<String, TextDisplay> labels = routeLabels.remove(playerId);
        if (labels != null)
            labels.values().forEach(TextDisplay::remove);
    }

    private void showPathSegment(Player player, Location from, Location to, Color color, boolean twoWay) {
        if (from.distanceSquared(to) < 0.0001) {
            return;
        }
        showParticleLine(player, from, to, new Particle.DustOptions(color, 0.75f), PATH_PARTICLE_SPACING);
        // Put a small chevron near the end of every segment so loops and
        // crossing lines still communicate their direction clearly. Legs walked
        // both ways get one chevron per direction.
        Particle.DustOptions directionDust = new Particle.DustOptions(PATH_DIRECTION_COLOR, 1.1f);
        showChevron(player, from, to, 0.72, directionDust);
        if (twoWay)
            showChevron(player, to, from, 0.72, directionDust);
    }

    private void showParticleLine(Player player, Location from, Location to, Particle.DustOptions dust,
            double spacing) {
        Vector direction = to.toVector().subtract(from.toVector());
        double distance = direction.length();
        if (distance < 0.01)
            return;
        Vector unit = direction.multiply(1.0 / distance);
        int steps = Math.max(1, (int) Math.ceil(distance / spacing));
        for (int step = 1; step < steps; step++) {
            Location particle = from.clone().add(unit.clone().multiply(distance * step / steps));
            player.spawnParticle(Particle.DUST, particle, 1, 0.0, 0.0, 0.0, 0.0, dust);
        }
    }

    /**
     * A chevron pointing from {@code from} toward {@code to}, at a fraction of the
     * way.
     */
    private void showChevron(Player player, Location from, Location to, double fraction, Particle.DustOptions dust) {
        Vector direction = to.toVector().subtract(from.toVector());
        double distance = direction.length();
        if (distance < 0.01)
            return;
        Vector unit = direction.multiply(1.0 / distance);
        Location arrowTip = from.clone().add(unit.clone().multiply(distance * fraction));
        Vector side = new Vector(-unit.getZ(), 0.0, unit.getX());
        if (side.lengthSquared() < 0.01) {
            side = new Vector(1.0, 0.0, 0.0);
        } else {
            side.normalize();
        }
        Vector back = unit.clone().multiply(-0.45);
        showShortParticleLine(player, arrowTip, arrowTip.clone().add(back).add(side.clone().multiply(0.25)), dust);
        showShortParticleLine(player, arrowTip, arrowTip.clone().add(back).subtract(side.clone().multiply(0.25)), dust);
    }

    private void showShortParticleLine(Player player, Location from, Location to, Particle.DustOptions dust) {
        Vector difference = to.toVector().subtract(from.toVector());
        for (int step = 0; step <= 3; step++) {
            Location particle = from.clone().add(difference.clone().multiply(step / 3.0));
            player.spawnParticle(Particle.DUST, particle, 1, 0.0, 0.0, 0.0, 0.0, dust);
        }
    }

    private String actionSummary(RoutePoint point) {
        if (point.actions().isEmpty()) {
            return "none";
        }
        return point.actions().stream()
                .map(action -> action.value() == null
                        ? action.type().displayName()
                        : action.type().displayName() + " (" + action.value() + ")")
                .collect(java.util.stream.Collectors.joining(", "));
    }

    private ItemStack item(Material material, String name, List<String> lore) {
        return GuiItems.item(material, name, lore);
    }

    private ItemStack routeItem(NpcRoute route, List<String> lore) {
        return GuiItems.item(new ItemStack(routeMaterial(route)), LegacyText.GOLD + route.getDisplayName(), lore);
    }

    /** Rails for routes, a map for zones, wherever routes are listed. */
    public static Material routeMaterial(NpcRoute route) {
        return route.isZone() ? Material.MAP : Material.RAIL;
    }

    /** The Create Zone button shown next to Create Route. */
    public static ItemStack createZoneItem(String detail) {
        List<String> lore = new ArrayList<>();
        lore.add(LegacyText.GRAY + "An outlined area NPCs wander around in");
        if (detail != null)
            lore.add(LegacyText.GRAY + detail);
        lore.add(LegacyText.DARK_GRAY + "Then click its corners in the world");
        lore.add("");
        lore.add(GuiItems.hint("Click", "enter its name"));
        return GuiItems.item(Material.MAP, "Create Zone", lore);
    }

    private ItemStack locationItem(NamedLocation location, String label, List<String> lore) {
        ItemStack icon = location.icon();
        return GuiItems.item(icon == null ? new ItemStack(Material.LODESTONE) : icon, LegacyText.GOLD + label, lore);
    }

    private record EditSession(String routeKey, UUID token, Consumer<Player> onFinished) {

    }

    private record LocationEditSession(UUID token, String folder, int page, String returnFolder, int returnPage,
            String returnNpcKey) {
    }

    @FunctionalInterface
    public interface WaypointActionOpener {

        void open(Player player, String routeKey, RoutePoint point);
    }

    private record RoutesHolder(String folder, int page, String returnNpcKey,
            List<RouteBrowserModel.Entry> entries) implements GuiHolder {
    }

    private record LocationsHolder(String folder, int page, String returnFolder, int returnPage,
            String returnNpcKey) implements GuiHolder {
    }

    private static final class ReorderLocationsHolder extends ReorderSupport.ReorderState {
        private final LocationsHolder back;

        private ReorderLocationsHolder(List<String> keys, LocationsHolder back) {
            super(keys);
            this.back = back;
        }
    }

    private record DeleteRouteHolder(String routeKey, String folder, int page,
            String returnNpcKey) implements GuiHolder {
    }
}
