package dev.blockfolk.gui;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryAction;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.PotionMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;
import org.bukkit.potion.PotionType;

import dev.blockfolk.input.ChatInputService;
import dev.blockfolk.model.ActionLocation;
import dev.blockfolk.model.LocationLink;
import dev.blockfolk.model.AttackReaction;
import dev.blockfolk.model.BehaviourAction;
import dev.blockfolk.model.BehaviourActionType;
import dev.blockfolk.model.FightOptions;
import dev.blockfolk.model.PlayerTask;
import dev.blockfolk.model.BehaviourEvent;
import dev.blockfolk.model.CombatProfile;
import dev.blockfolk.model.SpecialAttackOptions;
import dev.blockfolk.model.TargetCategory;
import dev.blockfolk.model.Scene;
import dev.blockfolk.model.SceneBeat;
import dev.blockfolk.model.SceneRole;
import dev.blockfolk.model.NamedLocation;
import dev.blockfolk.model.NpcDefinition;
import dev.blockfolk.model.NpcColor;
import dev.blockfolk.model.NpcPose;
import dev.blockfolk.model.GiveItem;
import dev.blockfolk.model.NpcSkin;
import dev.blockfolk.model.NpcInstance;
import dev.blockfolk.model.NpcQuestion;
import dev.blockfolk.model.NpcRoute;
import dev.blockfolk.model.QuestionOption;
import dev.blockfolk.model.RoutePoint;
import dev.blockfolk.model.WalkingSpeed;
import dev.blockfolk.repository.NpcDefinitionRepository;
import dev.blockfolk.repository.SceneRepository;
import dev.blockfolk.repository.LocationRepository;
import dev.blockfolk.repository.RouteRepository;
import dev.blockfolk.runtime.NpcBehaviourService;
import dev.blockfolk.runtime.NpcInstanceRegistry;
import dev.blockfolk.runtime.NpcBehaviourService.NpcInventoryHolder;
import dev.blockfolk.util.ResolvedSkin;
import dev.blockfolk.util.LegacyText;
import dev.blockfolk.util.SkinResolver;
import dev.blockfolk.util.SkinTextureUtil;
import dev.blockfolk.util.TextUtil;
import dev.blockfolk.util.UiText;
import dev.blockfolk.ai.AiControlService;
import dev.blockfolk.ai.AiControlSettings;
import io.papermc.paper.dialog.Dialog;
import io.papermc.paper.registry.data.dialog.ActionButton;
import io.papermc.paper.registry.data.dialog.DialogBase;
import io.papermc.paper.registry.data.dialog.action.DialogAction;
import io.papermc.paper.registry.data.dialog.body.DialogBody;
import io.papermc.paper.registry.data.dialog.input.DialogInput;
import io.papermc.paper.registry.data.dialog.input.TextDialogInput;
import io.papermc.paper.registry.data.dialog.type.DialogType;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickCallback;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;

public final class GuiService implements Listener {

    private static final int PAGE_SIZE = 45;
    /**
     * The preset list keeps its second-last row as a divider above the navigation.
     */
    private static final int MAIN_PAGE_SIZE = 36;
    private static final int MAIN_DIVIDER_ROW = 4;
    private static final List<BehaviourEvent> MANUAL_BEHAVIOUR_EVENTS = java.util.Arrays.stream(BehaviourEvent.values())
            .filter(event -> event != BehaviourEvent.PLAYER_CHAT).toList();
    private static final List<BehaviourActionType> ANIMATION_ACTIONS = List.of(BehaviourActionType.SLEEP,
            BehaviourActionType.SWIM, BehaviourActionType.FALL_FLY, BehaviourActionType.STAND,
            BehaviourActionType.SNEAK, BehaviourActionType.SIT, BehaviourActionType.WAVE, BehaviourActionType.JUMP);
    private static final Map<Integer, BehaviourActionType> ACTION_PICKER_ACTIONS = Map.ofEntries(
            // Dialogue and scripting
            Map.entry(1, BehaviourActionType.SEND_DIALOG), Map.entry(2, BehaviourActionType.SHOW_HOLO_DIALOG),
            Map.entry(3, BehaviourActionType.ASK_QUESTION), Map.entry(4, BehaviourActionType.RUN_CONSOLE_COMMAND),
            Map.entry(5, BehaviourActionType.AI_TRIGGER), Map.entry(6, BehaviourActionType.WAIT),
            // Movement overflow: the Movement row below is full
            Map.entry(7, BehaviourActionType.GO_BACK),
            // Movement and navigation
            Map.entry(10, BehaviourActionType.SET_ROUTE), Map.entry(11, BehaviourActionType.START_NAVIGATION),
            Map.entry(12, BehaviourActionType.STOP_NAVIGATION), Map.entry(13, BehaviourActionType.SET_WALK_SPEED),
            Map.entry(14, BehaviourActionType.MOVE_TO), Map.entry(15, BehaviourActionType.TELEPORT_TO),
            Map.entry(16, BehaviourActionType.FOLLOW), Map.entry(17, BehaviourActionType.UNFOLLOW),
            // World and inventory interaction
            Map.entry(19, BehaviourActionType.INTERACT), Map.entry(20, BehaviourActionType.HARVEST),
            Map.entry(21, BehaviourActionType.TAKE_ITEM), Map.entry(22, BehaviourActionType.SHOW_INVENTORY),
            Map.entry(23, BehaviourActionType.GIVE_ITEM), Map.entry(24, BehaviourActionType.OPEN_SHOP),
            // Combat
            Map.entry(28, BehaviourActionType.START_COMBAT), Map.entry(29, BehaviourActionType.CHANGE_FIGHT_OPTIONS),
            Map.entry(30, BehaviourActionType.USE_ABILITY),
            // Scenes
            Map.entry(37, BehaviourActionType.START_SCENE), Map.entry(38, BehaviourActionType.STOP_SCENE),
            Map.entry(39, BehaviourActionType.NEXT_BEAT), Map.entry(40, BehaviourActionType.PLAYER_TASK));
    private static final int MAIN_PREVIOUS_SLOT = 45;
    private static final int MAIN_ROUTES_SLOT = 46;
    private static final int MAIN_LOCATIONS_SLOT = 47;
    private static final int MAIN_EVENTS_SLOT = 48;
    private static final int MAIN_OVERVIEW_SLOT = 49;
    private static final int MAIN_CREATE_SLOT = 52;
    private static final int MAIN_NEXT_SLOT = 53;
    /**
     * The preset editor is four labelled columns between a top and bottom bar: a
     * section header on row 1, then three buttons on rows 2 to 4.
     */
    private static final int EDITOR_SIZE = 54;
    private static final int EDITOR_SUMMARY_SLOT = 4;
    private static final int EDITOR_IDENTITY_HEADER_SLOT = 10;
    private static final int EDITOR_WORLD_HEADER_SLOT = 12;
    private static final int EDITOR_BEHAVIOUR_HEADER_SLOT = 14;
    private static final int EDITOR_COMBAT_HEADER_SLOT = 16;
    private static final int EDITOR_NAME_SLOT = 19;
    private static final int EDITOR_SKIN_SLOT = 28;
    private static final int EDITOR_PROPERTIES_SLOT = 37;
    private static final int EDITOR_INSTANCES_SLOT = 21;
    private static final int EDITOR_SPAWN_SLOT = 30;
    private static final int EDITOR_ROUTES_SLOT = 39;
    private static final int EDITOR_BEHAVIOUR_SLOT = 23;
    private static final int EDITOR_CUSTOM_BEHAVIOUR_SLOT = 32;
    private static final int EDITOR_AI_SLOT = 41;
    private static final int EDITOR_FIGHTING_SLOT = 25;
    private static final int EDITOR_EQUIPMENT_SLOT = 34;
    private static final int EDITOR_SHOPS_SLOT = 43;
    private static final int EDITOR_BACK_SLOT = GuiItems.BACK_SLOT;
    /** Fighting & Survival has two labelled rows with a gap between them. */
    private static final int FIGHTING_SIZE = 45;
    private static final int FIGHTING_SURVIVAL_HEADER_SLOT = 9;
    private static final int FIGHTING_HEALTH_SLOT = 11;
    private static final int FIGHTING_ARMOR_SLOT = 12;
    private static final int FIGHTING_RESPAWN_SLOT = 13;
    private static final int FIGHTING_EXPERIENCE_SLOT = 14;
    private static final int FIGHTING_COMBAT_HEADER_SLOT = 27;
    private static final int FIGHTING_DAMAGE_SLOT = 29;
    private static final int FIGHTING_TARGETS_SLOT = 30;
    private static final int FIGHTING_ALLIANCE_SLOT = 31;
    private static final int FIGHTING_ABILITIES_SLOT = 32;
    private static final int FIGHTING_BOSS_BAR_SLOT = 33;
    private static final int FIGHTING_KNOCKBACK_SLOT = 34;
    private static final int FIGHTING_BACK_SLOT = FIGHTING_SIZE - 5;
    /**
     * NPC Properties: behaviour switches in the top row, appearance in the second.
     */
    private static final int PROPERTY_SIZE = 36;
    private static final int PROPERTY_PUSHABLE_SLOT = 11;
    private static final int PROPERTY_LOOK_SLOT = 12;
    private static final int PROPERTY_PICKUP_SLOT = 13;
    private static final int PROPERTY_VEHICLES_SLOT = 14;
    private static final int PROPERTY_CHUNKS_SLOT = 15;
    /** Appearance row: the two name settings, then the two pose settings. */
    private static final int PROPERTY_SHOW_NAME_SLOT = 19;
    private static final int PROPERTY_COLOR_SLOT = 20;
    private static final int PROPERTY_POSE_SLOT = 24;
    private static final int PROPERTY_HOLD_POSE_SLOT = 25;
    private static final int PROPERTY_BACK_SLOT = 31;
    private static final int MAX_ROW_ACTIONS = 7;
    private static final int ACTION_PICKER_ANIMATIONS_SLOT = 32;
    private static final int ACTION_PICKER_BACK_SLOT = 49;
    /** One-beat editor: the action row on row 1, navigation on row 2. */
    private static final int SCENE_BEAT_PREVIOUS_SLOT = 18;
    private static final int SCENE_BEAT_BACK_SLOT = 22;
    private static final int SCENE_BEAT_NEXT_SLOT = 26;
    private static final String TEXT_DIALOG_INPUT = "text_value";
    /** Typed dialog lines and commands are capped by the chat limit. */
    private static final int TEXT_ACTION_MAX_LENGTH = 256;
    private static final int AI_TRIGGER_PROMPT_MAX_LENGTH = 2048;
    private static final String SKIN_INPUT = "skins";
    /** Room for the full pool of long image URLs, one per line. */
    private static final int SKIN_INPUT_MAX_LENGTH = 8192;
    private static final int SKIN_LORE_LINES = 5;
    private static final int EQUIPMENT_INFO_SLOT = 44;
    private static final Set<Integer> INVENTORY_EDIT_SLOTS = Set.of(1, 2, 3, 4, 5, 6, 7, 8, 10, 11, 12, 13, 14, 15, 16,
            17, 19, 20, 21, 22, 23, 24, 25, 26, 28, 29, 30, 31, 32, 33, 34, 35, 45, 46, 47, 48, 50, 51);

    private final Plugin plugin;
    private final NpcDefinitionRepository definitionRepository;
    private final RouteRepository routeRepository;
    private final NpcInstanceRegistry instanceRegistry;
    private final ChatInputService chatInputService;
    private final SkinResolver skinResolver;
    private final Consumer<Player> routeGuiOpener;
    private final BiConsumer<Player, String> npcRoutesOpener;
    private final RouteCreator routeCreator;
    private final RouteEditor routeEditor;
    private final SceneRepository sceneRepository;
    private SceneNavigation sceneNavigation;
    private final LocationRepository locationRepository;
    private final NamespacedKey waypointActionKey;
    private final NamespacedKey waypointTokenKey;
    private final NamespacedKey reorderIconKey;
    private final AiGuiService aiGuiService;
    private final NpcCreationDialog creationDialog;
    private final VariantGuiService variantGuiService;
    private NpcBehaviourService behaviourService;
    private AiControlService aiControlService;
    private AbilitiesGuiService abilitiesGuiService;
    private PlayerTaskGuiService taskEditor;
    private final GiveItemGuiService giveItemEditor;
    private ShopGuiService shopGuiService;
    private Consumer<Player> locationsOpener;
    private final Set<UUID> explicitInventorySaves = new HashSet<>();
    /** The latest skin edit per preset whose images are still being processed. */
    private final Map<String, Object> pendingSkinUpdates = new HashMap<>();
    private final Map<UUID, WaypointSession> waypointSessions = new HashMap<>();
    private final Map<UUID, RouteActionWaypointSession> routeWaypointSessions = new HashMap<>();
    private final Map<UUID, QuestionWaypointSession> questionWaypointSessions = new HashMap<>();
    private final Map<UUID, List<BehaviourAction>> behaviourClipboards = new HashMap<>();

    public GuiService(Plugin plugin, NpcDefinitionRepository definitionRepository, RouteRepository routeRepository,
            NpcInstanceRegistry instanceRegistry, ChatInputService chatInputService, SkinResolver skinResolver,
            Consumer<Player> routeGuiOpener, BiConsumer<Player, String> npcRoutesOpener, RouteCreator routeCreator,
            RouteEditor routeEditor, SceneRepository sceneRepository,
            LocationRepository locationRepository) {
        this.plugin = plugin;
        this.definitionRepository = definitionRepository;
        this.routeRepository = routeRepository;
        this.instanceRegistry = instanceRegistry;
        this.chatInputService = chatInputService;
        this.skinResolver = skinResolver;
        this.routeGuiOpener = routeGuiOpener;
        this.npcRoutesOpener = npcRoutesOpener;
        this.routeCreator = routeCreator;
        this.routeEditor = routeEditor;
        this.sceneRepository = sceneRepository;
        this.locationRepository = locationRepository;
        this.waypointActionKey = new NamespacedKey(plugin, "behaviour-waypoint-action");
        this.waypointTokenKey = new NamespacedKey(plugin, "behaviour-waypoint-token");
        this.reorderIconKey = new NamespacedKey(plugin, "reorder-definition");
        this.aiGuiService = new AiGuiService(plugin, definitionRepository, chatInputService, this::openEditor);
        this.giveItemEditor = new GiveItemGuiService(chatInputService, definitionRepository, sceneRepository);
        this.creationDialog = new NpcCreationDialog(plugin, definitionRepository, instanceRegistry, this::openEditor,
                this::updateSkin);
        this.variantGuiService = new VariantGuiService(plugin, definitionRepository, instanceRegistry, chatInputService,
                skinResolver, (player, definition) -> openInstances(player, definition, 0), this::openEditor,
                (player, definition, variant) -> openBehaviours(player, definition, variant, 0), this::beginDetach);
        this.aiGuiService.setSceneTriggerCheck(
                definition -> sceneRepository.findAll().stream().flatMap(scene -> scene.getRoles().stream())
                        .filter(role -> definition.getKey().equals(role.getPresetKey())).anyMatch(role -> {
                            boolean[] found = {false};
                            role.forEachAction(action -> found[0] |= action.type() == BehaviourActionType.AI_TRIGGER);
                            return found[0];
                        }) || instanceRegistry.findByDefinition(definition).stream().anyMatch(instance -> {
                            boolean[] found = {false};
                            instance.forEachOverrideAction(
                                    action -> found[0] |= action.type() == BehaviourActionType.AI_TRIGGER);
                            return found[0];
                        }));
    }

    /** The variant editor; registered as its own listener. */
    public VariantGuiService getVariantGuiService() {
        return variantGuiService;
    }

    public void setAbilitiesGuiService(AbilitiesGuiService service) {
        abilitiesGuiService = service;
    }

    public void setLocationsOpener(Consumer<Player> opener) {
        locationsOpener = opener;
    }

    public void setSceneNavigation(SceneNavigation navigation) {
        sceneNavigation = navigation;
    }

    public GiveItemGuiService getGiveItemEditor() {
        return giveItemEditor;
    }

    public void setTaskEditor(PlayerTaskGuiService taskEditor) {
        this.taskEditor = taskEditor;
    }

    public PlayerTaskGuiService getTaskEditor() {
        return taskEditor;
    }

    public void setShopGuiService(ShopGuiService service) {
        shopGuiService = service;
    }

    public void openShops(Player player) {
        shopGuiService.open(player);
    }

    private void openShops(Player player, NpcDefinition definition) {
        String key = definition.getKey();
        shopGuiService.openLibrary(player, p -> definitionRepository.find(key)
                .ifPresentOrElse(current -> openEditor(p, current), p::closeInventory));
    }

    /**
     * Keys of the shops opened by this preset's actions and its variants' own
     * actions, in first-use order.
     */
    private List<String> usedShopKeys(NpcDefinition definition) {
        Set<String> keys = new java.util.LinkedHashSet<>();
        java.util.function.Consumer<BehaviourAction> collect = action -> {
            if (action.type() == BehaviourActionType.OPEN_SHOP && action.value() != null)
                keys.add(action.value());
        };
        definition.forEachAction(collect);
        instanceRegistry.findByDefinition(definition).forEach(instance -> instance.forEachOverrideAction(collect));
        return List.copyOf(keys);
    }

    public void openAbilities(Player player) {
        abilitiesGuiService.open(player);
    }

    public void setBehaviourService(NpcBehaviourService behaviourService) {
        this.behaviourService = behaviourService;
    }

    public void setAiControlService(AiControlService aiControlService) {
        this.aiControlService = aiControlService;
        this.aiGuiService.setAiControlService(aiControlService);
    }

    public void stop() {
        for (UUID playerId : List.copyOf(waypointSessions.keySet())) {
            Player player = Bukkit.getPlayer(playerId);
            if (player != null) {
                finishWaypointSelection(player);
            }
        }
        waypointSessions.clear();
        for (UUID playerId : List.copyOf(routeWaypointSessions.keySet())) {
            Player player = Bukkit.getPlayer(playerId);
            if (player != null) {
                finishRouteWaypointSelection(player);
            }
        }
        routeWaypointSessions.clear();
        for (UUID playerId : List.copyOf(questionWaypointSessions.keySet())) {
            Player player = Bukkit.getPlayer(playerId);
            if (player != null)
                finishQuestionWaypointSelection(player);
        }
        questionWaypointSessions.clear();
    }

    public void openWaypointActions(Player player, String routeKey, RoutePoint point) {
        NpcRoute route = routeRepository.find(routeKey).orElse(null);
        RoutePoint current = route == null ? null : route.findPoint(point).orElse(null);
        if (current == null) {
            player.sendMessage(UiText.error("That route point no longer exists."));
            player.closeInventory();
            return;
        }
        Inventory inventory = Bukkit.createInventory(new RoutePointActionsHolder(route.getKey(), current), 27,
                UiText.title("Waypoint Actions"));
        List<BehaviourAction> actions = current.actions();
        for (int index = 0; index < 7; index++) {
            int slot = 10 + index;
            if (index < actions.size()) {
                BehaviourAction action = actions.get(index);
                inventory.setItem(slot, actionItem(action, index));
            } else if (index == actions.size()) {
                inventory.setItem(slot, addActionItem(actions.size(), MAX_ROW_ACTIONS));
            }
        }
        inventory.setItem(22, item(Material.BARRIER, "Back to Route Editing",
                List.of(LegacyText.GRAY + "Close this menu and keep editing points")));
        openInventory(player, inventory);
    }

    private void openRoutePointActionPicker(Player player, RoutePointActionPickerHolder holder) {
        Inventory inventory = Bukkit.createInventory(holder, 54, UiText.title("Choose Waypoint Action"));
        populateActionPicker(inventory, true, false, "the waypoint actions");
        openInventory(player, inventory);
    }

    private void openRoutePointAnimationPicker(Player player, RoutePointActionPickerHolder action) {
        Inventory inventory = Bukkit.createInventory(
                new RoutePointAnimationPickerHolder(action.routeKey(), action.point(), action.actionIndex()), 27,
                UiText.title("Choose Animation"));
        int[] slots = {9, 10, 11, 12, 13, 14, 15, 16};
        for (int index = 0; index < ANIMATION_ACTIONS.size(); index++) {
            BehaviourActionType type = ANIMATION_ACTIONS.get(index);
            inventory.setItem(slots[index],
                    item(actionMaterial(type), type.displayName(), List.of(GuiItems.hint("Click", "select"))));
        }
        inventory.setItem(22, GuiItems.back("the action picker"));
        openInventory(player, inventory);
    }

    private void openRoutePointValuePicker(Player player, RoutePointActionPickerHolder action,
            BehaviourValuePickerType pickerType, int requestedPage) {
        openRoutePointValuePicker(player, action, pickerType, "", requestedPage);
    }

    private void openRoutePointValuePicker(Player player, RoutePointActionPickerHolder action,
            BehaviourValuePickerType pickerType, String folder, int requestedPage) {
        List<BehaviourPickerOption> options = pickerOptions(pickerType, folder, routeOwner(action.routeKey()));
        int pages = Math.max(1, (options.size() + PAGE_SIZE - 1) / PAGE_SIZE);
        int page = Math.max(0, Math.min(requestedPage, pages - 1));
        Inventory inventory = Bukkit.createInventory(new RoutePointValuePickerHolder(action.routeKey(), action.point(),
                action.actionIndex(), pickerType, folder, page), 54, pickerTitle(pickerType, folder));
        int from = page * PAGE_SIZE;
        int to = Math.min(from + PAGE_SIZE, options.size());
        for (int index = from; index < to; index++) {
            BehaviourPickerOption option = options.get(index);
            List<String> lore = new ArrayList<>(option.lore());
            lore.add(option.folder() ? GuiItems.hint("Click", "open") : GuiItems.hint("Left-click", "select"));
            if (pickerType == BehaviourValuePickerType.ROUTE && !option.folder())
                lore.add(GuiItems.hint("Right-click", "edit in the world"));
            inventory.setItem(index - from, item(option.icon(), option.label(), lore));
        }
        if (options.isEmpty()) {
            inventory.setItem(22, item(Material.BARRIER, "No Values Available",
                    List.of(LegacyText.GRAY + pickerType.emptyMessage())));
        }
        if (page > 0) {
            inventory.setItem(45, GuiItems.previousPage(page, pages));
        }
        inventory.setItem(49, routePickerBack(folder));
        if (pickerType == BehaviourValuePickerType.ROUTE) {
            inventory.setItem(51,
                    item(Material.EMERALD, "Create Route", List.of(GuiItems.hint("Click", "enter its name"))));
            inventory.setItem(RouteGuiService.CREATE_ZONE_SLOT, routePickerCreateZone(folder));
        } else if (pickerType == BehaviourValuePickerType.SCENE_START) {
            inventory.setItem(51,
                    item(Material.EMERALD, "Create Scene", List.of(LegacyText.GRAY + "Creates and selects a new scene",
                            GuiItems.hint("Click", "enter its name"))));
        }
        if (page + 1 < pages) {
            inventory.setItem(53, GuiItems.nextPage(page, pages));
        }
        openInventory(player, inventory);
    }

    public void openMain(Player player) {
        openMain(player, 0);
    }

    public void beginCreate(Player player) {
        creationDialog.show(player, "");
    }

    public void beginCreate(Player player, String name) {
        creationDialog.show(player, name);
    }

    /** Asks in chat for the copy's name, which also becomes its key. */
    public void beginDuplicate(Player player, NpcDefinition source) {
        String sourceKey = source.getKey();
        chatInputService.request(player, "Enter a name for the copy of " + source.getDisplayName() + ":",
                value -> definitionRepository.find(sourceKey).ifPresentOrElse(
                        current -> duplicate(player, current, value),
                        () -> player.sendMessage(UiText.error("That NPC no longer exists."))));
    }

    /**
     * Copies a preset under a new name. The copy's key is made from that name, so
     * commands refer to it by what it is called rather than by its source.
     */
    public void duplicate(Player player, NpcDefinition source, String name) {
        String trimmed = name == null ? "" : name.trim();
        if (trimmed.isEmpty()) {
            player.sendMessage(UiText.error("NPC names cannot be blank."));
            return;
        }
        NpcDefinition conflict = definitionRepository.findNameConflict(trimmed, null).orElse(null);
        if (conflict != null) {
            player.sendMessage(UiText.error(nameTakenMessage(conflict)));
            return;
        }
        NpcDefinition copy = source.copyAs(trimmed);
        routeRepository.copyOwnedRoutes(source, copy);
        definitionRepository.save(copy);
        player.sendMessage(UiText.success("Duplicated " + source.getDisplayName() + " as " + copy.getDisplayName()
                + " (/bf npc " + definitionRepository.commandReference(copy) + ")."));
    }

    /**
     * Explains what detaching does, then asks in chat for the new NPC's name.
     */
    public void beginDetach(Player player, NpcDefinition source, NpcInstance variant) {
        String sourceKey = source.getKey();
        UUID variantId = variant.getId();
        player.closeInventory();
        player.sendMessage(UiText.info("Detaching makes this variant its own NPC, built from " + source.getDisplayName()
                + " with the variant's skin, spawn, behaviour, and AI character."));
        player.sendMessage(UiText.info("It keeps the memories it has now but no longer shares new ones, and quests"
                + " or scene roles for " + source.getDisplayName() + " stop counting it."));
        Runnable reopen = () -> definitionRepository.find(sourceKey)
                .ifPresent(current -> instanceRegistry.findById(variantId).ifPresentOrElse(
                        currentVariant -> variantGuiService.open(player, current, currentVariant),
                        () -> openInstances(player, current, 0)));
        chatInputService.request(player, "Enter a name for the new NPC:", value -> {
            NpcDefinition current = definitionRepository.find(sourceKey).orElse(null);
            NpcInstance currentVariant = instanceRegistry.findById(variantId).orElse(null);
            if (current == null || currentVariant == null) {
                player.sendMessage(UiText.error("That variant no longer exists."));
                return;
            }
            detach(player, current, currentVariant, value);
        }, reopen);
    }

    /**
     * Turns a variant into an NPC of its own: a copy of its preset with the
     * variant's overrides built in, spawned where the variant stands. The variant
     * is removed only once the new NPC has spawned.
     */
    public void detach(Player player, NpcDefinition source, NpcInstance variant, String name) {
        String trimmed = name == null ? "" : name.trim();
        if (trimmed.isEmpty()) {
            player.sendMessage(UiText.error("NPC names cannot be blank."));
            return;
        }
        NpcDefinition conflict = definitionRepository.findNameConflict(trimmed, null).orElse(null);
        if (conflict != null) {
            player.sendMessage(UiText.error(nameTakenMessage(conflict)));
            return;
        }
        Location location = instanceRegistry.currentLocation(variant);
        if (location == null || location.getWorld() == null) {
            player.sendMessage(UiText.error("Load the variant's world before detaching it."));
            return;
        }
        NpcDefinition copy = source.copyAs(trimmed);
        if (variant.hasSkinOverride()) {
            copy.setResolvedSkin(variant.getSkinUrl(), variant.getSkinTextureValue(),
                    variant.getSkinTextureSignature());
        } else {
            // The new NPC keeps the look this variant had, not the whole skin pool.
            NpcSkin worn = variant.presetSkin(source);
            copy.setSkins(worn == null ? List.of() : List.of(worn));
        }
        copy.setStoredSpawnpoint(variant.getStoredSpawnLocation());
        for (BehaviourEvent event : variant.getBehaviourOverrideEvents())
            copy.setBehaviourActions(event, variant.getBehaviourOverride(event));
        copy.setAiControlSettings(variant.aiSettings(source));
        // Variant rows still name the preset's routes; they are repointed with the
        // rest.
        routeRepository.copyOwnedRoutes(source, copy);
        definitionRepository.save(copy);

        NpcInstance detached = instanceRegistry.spawnPersistent(copy, location);
        if (detached == null) {
            player.sendMessage(UiText.warning("Created " + copy.getDisplayName() + " but could not spawn it, so the"
                    + " variant was kept. Spawn the new NPC from its Variants menu."));
            return;
        }
        detached.setStoredSpawnLocation(variant.getStoredSpawnLocation());
        detached.setInventoryContents(variant.getInventoryContents());
        instanceRegistry.save(detached);
        instanceRegistry.deleteInstance(variant.getId());
        player.sendMessage(UiText.success("Detached the variant as " + copy.getDisplayName() + " (/bf npc "
                + definitionRepository.commandReference(copy) + ")."));
        openEditor(player, copy);
    }

    /** Shown when a new name would make commands unable to tell two NPCs apart. */
    public static String nameTakenMessage(NpcDefinition conflict) {
        return "That name is already used by '" + conflict.getDisplayName() + "'. NPC names must be unique.";
    }

    public void openMain(Player player, int requestedPage) {
        List<NpcDefinition> definitions = new ArrayList<>(definitionRepository.findAll());
        int pages = Math.max(1, (definitions.size() + MAIN_PAGE_SIZE - 1) / MAIN_PAGE_SIZE);
        int page = Math.max(0, Math.min(requestedPage, pages - 1));
        Inventory inventory = Bukkit.createInventory(new MainHolder(page), 54, UiText.title("Blockfolk Presets"));
        int from = page * MAIN_PAGE_SIZE;
        int to = Math.min(from + MAIN_PAGE_SIZE, definitions.size());
        for (int index = from; index < to; index++) {
            NpcDefinition definition = definitions.get(index);
            int instances = instanceRegistry.findByDefinition(definition).size();
            List<String> lore = new ArrayList<>(List.of(LegacyText.DARK_GRAY + "Key: " + definition.getKey(),
                    LegacyText.GRAY + "Variants: " + LegacyText.WHITE + instances, statusLine(definition), "",
                    GuiItems.hint("Click", "manage"), GuiItems.danger("Shift-right-click", "delete")));
            inventory.setItem(index - from, definitionIcon(definition, lore));
        }
        if (definitions.isEmpty())
            inventory.setItem(22, GuiItems.empty("No NPC Presets Yet", "Use Create NPC below to add your first NPC"));
        if (page > 0)
            inventory.setItem(MAIN_PREVIOUS_SLOT, GuiItems.previousPage(page, pages));
        inventory.setItem(MAIN_ROUTES_SLOT,
                item(Material.POWERED_RAIL, "Routes", List.of(LegacyText.GRAY + "Walking routes and waypoint actions",
                        "", GuiItems.hint("Click", "open routes"))));
        inventory.setItem(MAIN_LOCATIONS_SLOT,
                item(Material.LODESTONE, "Locations",
                        List.of(LegacyText.GRAY + "Named global positions for movement actions", "",
                                GuiItems.hint("Click", "open locations"))));
        inventory.setItem(MAIN_EVENTS_SLOT,
                item(Material.BELL, "Scenes",
                        List.of(LegacyText.GRAY + "Moments several NPCs play together",
                                LegacyText.GRAY + "beat by beat, at a time or place", "",
                                GuiItems.hint("Click", "open scenes"))));
        inventory.setItem(MAIN_OVERVIEW_SLOT,
                item(Material.NETHER_STAR, "Blockfolk Overview",
                        List.of(LegacyText.GRAY + "Presets: " + LegacyText.WHITE + definitions.size(),
                                LegacyText.GRAY + "Active instances: " + LegacyText.WHITE
                                        + instanceRegistry.findActive().size(),
                                LegacyText.GRAY + "Page " + (page + 1) + " of " + pages, "",
                                GuiItems.hint("Click", "reorder NPC presets"))));
        inventory.setItem(MAIN_CREATE_SLOT, GuiItems.create("Create NPC", "Creates a new NPC preset"));
        if (page + 1 < pages)
            inventory.setItem(MAIN_NEXT_SLOT, GuiItems.nextPage(page, pages));
        GuiLayout.fillRow(inventory, MAIN_DIVIDER_ROW);
        openInventory(player, inventory);
    }

    public void openReorder(Player player, int returnPage) {
        List<String> keys = definitionRepository.findAll().stream().map(NpcDefinition::getKey).toList();
        openReorder(player, new ReorderHolder(new ArrayList<>(keys), returnPage), 0);
    }

    private void openReorder(Player player, ReorderHolder holder, int requestedPage) {
        int pages = Math.max(1, (holder.keys.size() + PAGE_SIZE - 1) / PAGE_SIZE);
        holder.page = Math.max(0, Math.min(requestedPage, pages - 1));
        Inventory inventory = Bukkit.createInventory(holder, 54, UiText.title("Reorder NPC Presets"));
        renderReorder(inventory, holder);
        openInventory(player, inventory);
        ReorderSupport.restoreCursor(player, holder, this::reorderIcon);
    }

    private void renderReorder(Inventory inventory, ReorderHolder holder) {
        inventory.clear();
        int pages = Math.max(1, (holder.keys.size() + PAGE_SIZE - 1) / PAGE_SIZE);
        int from = holder.page * PAGE_SIZE;
        int to = Math.min(from + PAGE_SIZE, holder.keys.size());
        for (int index = from; index < to; index++) {
            String key = holder.keys.get(index);
            if (key.equals(holder.selectedKey)) {
                continue;
            }
            NpcDefinition definition = definitionRepository.find(key).orElse(null);
            if (definition != null) {
                inventory.setItem(index - from, reorderIcon(definition, index));
            }
        }
        if (holder.page > 0) {
            inventory.setItem(45, GuiItems.previousPage(holder.page, pages));
        }
        inventory.setItem(48, item(Material.LIME_CONCRETE, "Save Order",
                List.of(LegacyText.GRAY + "Apply this order to the preset overview")));
        inventory.setItem(50,
                item(Material.RED_CONCRETE, "Cancel", List.of(LegacyText.GRAY + "Discard all ordering changes")));
        if (holder.page + 1 < pages) {
            inventory.setItem(53, GuiItems.nextPage(holder.page, pages));
        }
        GuiLayout.fillMainBar(inventory);
    }

    private ItemStack reorderIcon(NpcDefinition definition, int index) {
        ItemStack icon = definitionIcon(definition,
                List.of(LegacyText.GRAY + "Position: " + LegacyText.WHITE + (index + 1),
                        LegacyText.YELLOW + "Pick up and drop to move"));
        ItemMeta meta = icon.getItemMeta();
        meta.getPersistentDataContainer().set(reorderIconKey, PersistentDataType.STRING, definition.getKey());
        icon.setItemMeta(meta);
        return icon;
    }

    private ItemStack reorderIcon(String key, int index) {
        return definitionRepository.find(key).map(definition -> reorderIcon(definition, index)).orElse(null);
    }

    public void openEditor(Player player, NpcDefinition definition) {
        if (aiControlService != null)
            aiControlService.resetDefinition(definition);
        int instances = instanceRegistry.findByDefinition(definition).size();
        Inventory inventory = Bukkit.createInventory(new EditorHolder(definition.getKey()), EDITOR_SIZE,
                UiText.manageTitle(definition.getDisplayName()));
        inventory.setItem(EDITOR_SUMMARY_SLOT,
                definitionIcon(definition,
                        List.of(LegacyText.DARK_GRAY + "Key: " + definition.getKey(),
                                LegacyText.GRAY + "Variants: " + LegacyText.WHITE + instances,
                                LegacyText.GRAY + "Skin: " + LegacyText.WHITE + skinSummary(definition),
                                LegacyText.GRAY + "Spawn: " + LegacyText.WHITE
                                        + formatLocation(definition.getStoredSpawnpoint()),
                                "", GuiItems.hint("Click", "appearance & properties"),
                                GuiItems.danger("Shift-right-click", "delete this NPC"))));
        inventory.setItem(EDITOR_IDENTITY_HEADER_SLOT, GuiItems.sectionHeader(Material.LIGHT_BLUE_STAINED_GLASS_PANE,
                LegacyText.AQUA, "Identity", "Name, skin, and appearance"));
        inventory.setItem(EDITOR_WORLD_HEADER_SLOT, GuiItems.sectionHeader(Material.LIME_STAINED_GLASS_PANE,
                LegacyText.GREEN, "World", "Where the NPC stands and walks"));
        inventory.setItem(EDITOR_BEHAVIOUR_HEADER_SLOT, GuiItems.sectionHeader(Material.PURPLE_STAINED_GLASS_PANE,
                LegacyText.LIGHT_PURPLE, "Behaviour", "How the NPC acts and reacts"));
        inventory.setItem(EDITOR_COMBAT_HEADER_SLOT, GuiItems.sectionHeader(Material.RED_STAINED_GLASS_PANE,
                LegacyText.RED, "Combat & Items", "Fighting, gear, loot, and trades"));
        inventory.setItem(EDITOR_NAME_SLOT, item(Material.NAME_TAG, "Display Name",
                List.of(LegacyText.WHITE + definition.getDisplayName(), "", GuiItems.hint("Click", "rename"))));
        inventory.setItem(EDITOR_SKIN_SLOT,
                NpcHeadUtil.applySkin(item(Material.PLAYER_HEAD, "Skin", skinLore(definition)), definition));
        inventory.setItem(EDITOR_PROPERTIES_SLOT,
                item(Material.ARMOR_STAND, "Appearance & Properties", List.of(
                        LegacyText.GRAY + "Pose: " + LegacyText.WHITE + definition.getPose().displayName()
                                + (definition.isHoldPose() ? LegacyText.GRAY + " (held when hit)" : ""),
                        LegacyText.GRAY + "Name color: " + LegacyText.WHITE + definition.getColor().displayName(),
                        onOff("Pushable", definition.isPushable()), onOff("Name shown", definition.isShowName()),
                        onOff("Looks at players", definition.isLookAtPlayer()),
                        onOff("Item pickup", definition.isItemPickup()),
                        onOff("Boards vehicles", definition.isAutoBoardVehicles()),
                        onOff("Keeps chunks loaded", definition.isKeepChunksLoaded()), "",
                        GuiItems.hint("Click", "configure"))));
        inventory.setItem(EDITOR_EQUIPMENT_SLOT, item(Material.CHEST, "Equipment & Inventory", List
                .of(LegacyText.GRAY + "Armor, hands, and the items it carries", "", GuiItems.hint("Click", "edit"))));
        inventory.setItem(EDITOR_SPAWN_SLOT,
                item(Material.RED_BED, "Preset Spawnpoint",
                        List.of(LegacyText.WHITE + formatLocation(definition.getStoredSpawnpoint()), "",
                                GuiItems.hint("Click", "set to your current location"),
                                LegacyText.DARK_GRAY + "Existing variants are not moved")));
        if (instances == 0) {
            inventory.setItem(EDITOR_INSTANCES_SLOT,
                    item(Material.COMPASS, "Spawn NPC",
                            List.of(LegacyText.GRAY + "No variant is spawned yet",
                                    definition.getSpawnpoint() == null
                                            ? LegacyText.RED + "Set a preset spawnpoint first"
                                            : LegacyText.GRAY + "Spawns at the preset spawnpoint",
                                    "", GuiItems.hint("Click", "spawn"))));
        } else {
            List<String> instanceLore = new ArrayList<>(List.of(
                    LegacyText.GRAY + "Spawned variants: " + LegacyText.WHITE + instances,
                    LegacyText.DARK_GRAY + "Copies that can have their own skin,",
                    LegacyText.DARK_GRAY + "spawn point, and routes", "", GuiItems.hint("Click", "manage variants")));
            if (instances == 1) {
                instanceLore.add(GuiItems.hint("Shift-left-click", "teleport to the NPC"));
                instanceLore.add(GuiItems.hint("Middle-click", "move the NPC to you"));
            }
            inventory.setItem(EDITOR_INSTANCES_SLOT, item(Material.ARMOR_STAND, "Variants", instanceLore));
        }
        int behaviourCount = MANUAL_BEHAVIOUR_EVENTS.stream()
                .mapToInt(event -> definition.getBehaviourActions(event).size()).sum();
        inventory.setItem(EDITOR_BEHAVIOUR_SLOT,
                item(Material.COMMAND_BLOCK, "Event Behaviour",
                        List.of(LegacyText.GRAY + "Actions run on clicks, spawn, time of day, …",
                                LegacyText.GRAY + "Configured actions: " + LegacyText.WHITE + behaviourCount, "",
                                GuiItems.hint("Click", "configure"))));
        inventory.setItem(EDITOR_CUSTOM_BEHAVIOUR_SLOT, item(Material.BELL, "Scenes", sceneRolesLore(definition)));
        AiControlSettings ai = definition.getAiControlSettings();
        String aiStatus = !ai.enabled()
                ? LegacyText.RED + "Paused"
                : aiGuiService.hasTrigger(definition) || ai.respondToChat() || ai.respondToNpc()
                        ? LegacyText.GREEN + "Active"
                        : LegacyText.GOLD + "No Triggers";
        List<String> aiLore = new ArrayList<>(List.of(LegacyText.GRAY + "Status: " + aiStatus,
                LegacyText.GRAY + "Context sections: " + LegacyText.WHITE + ai.configuredSectionCount() + "/5"));
        if (aiControlService == null || !aiControlService.configured()) {
            String issue = aiControlService == null ? "service unavailable" : aiControlService.configurationIssue();
            aiLore.add(LegacyText.RED + "OpenRouter is not ready: " + issue);
        }
        aiLore.add("");
        aiLore.add(GuiItems.hint("Click", "configure"));
        inventory.setItem(EDITOR_AI_SLOT,
                item(ai.enabled() ? Material.OXIDIZED_COPPER_GOLEM_STATUE : Material.COPPER_GOLEM_STATUE,
                        "AI Behaviour", aiLore));
        long routeCount = routeRepository.findAll().stream()
                .filter(route -> !route.isZone() && route.isOwnedBy(definition.getKey())).count();
        // Zones are shared, so they are the ones the preset or one of its variants
        // uses.
        Set<String> referenced = definition.getReferencedRouteKeys();
        Collection<NpcInstance> variants = instanceRegistry.findByDefinition(definition);
        List<NpcRoute> zones = routeRepository.findAll().stream().filter(NpcRoute::isZone)
                .filter(zone -> referenced.contains(zone.getKey())
                        || variants.stream().anyMatch(instance -> instance.referencesRoute(zone.getKey())))
                .toList();
        List<String> routesLore = new ArrayList<>();
        routesLore.add(LegacyText.GRAY + "Routes owned by this NPC: " + LegacyText.WHITE + routeCount);
        routesLore.add(LegacyText.GRAY + "Zones it walks in: " + LegacyText.WHITE + zones.size());
        zones.stream().limit(5).forEach(zone -> routesLore.add(LegacyText.DARK_GRAY + " • " + zone.getDisplayName()));
        if (zones.size() > 5)
            routesLore.add(LegacyText.DARK_GRAY + " • and " + (zones.size() - 5) + " more");
        routesLore.add("");
        routesLore.add(GuiItems.hint("Click", "manage routes"));
        inventory.setItem(EDITOR_ROUTES_SLOT, item(Material.POWERED_RAIL, "Routes", routesLore));
        CombatProfile combat = definition.getCombatProfile();
        List<String> combatLore = new ArrayList<>(
                List.of(LegacyText.GRAY + "Health: " + LegacyText.WHITE + healthLabel(combat),
                        LegacyText.GRAY + "Armor: " + LegacyText.WHITE + armorLabel(combat),
                        LegacyText.GRAY + "Damage: " + LegacyText.WHITE + damageLabel(combat),
                        LegacyText.GRAY + "Respawn: " + LegacyText.WHITE + respawnLabel(combat)));
        addAggressionLore(combatLore, combat);
        combatLore.add(LegacyText.GRAY + "Abilities: " + LegacyText.WHITE
                + combat.specialAttacks().assignedAttackKeys().size());
        combatLore.add("");
        combatLore.add(GuiItems.hint("Click", "configure combat"));
        inventory.setItem(EDITOR_FIGHTING_SLOT, item(Material.IRON_SWORD, "Fighting & Survival", combatLore));
        List<String> shopLore = new ArrayList<>();
        List<String> usedShops = usedShopKeys(definition);
        if (usedShops.isEmpty()) {
            shopLore.add(LegacyText.GRAY + "No Open Shop action yet");
        } else {
            shopLore.add(
                    LegacyText.GRAY + "Opens via the " + LegacyText.WHITE + "Open Shop" + LegacyText.GRAY + " action:");
            usedShops.forEach(shopKey -> shopLore.add(LegacyText.WHITE + "• " + shopGuiService.shopName(shopKey)));
        }
        shopLore.add(LegacyText.DARK_GRAY + "Shops are shared between NPCs");
        shopLore.add("");
        shopLore.add(GuiItems.hint("Click", "manage shops"));
        inventory.setItem(EDITOR_SHOPS_SLOT, item(Material.EMERALD, "Shops", shopLore));
        inventory.setItem(EDITOR_BACK_SLOT, GuiItems.back("the preset list"));
        GuiLayout.fillRow(inventory, 0);
        openInventory(player, inventory);
    }

    private static String onOff(String label, boolean enabled) {
        return LegacyText.GRAY + label + ": " + (enabled ? LegacyText.GREEN + "On" : LegacyText.RED + "Off");
    }

    public void openMemories(Player player, NpcDefinition definition) {
        aiGuiService.openMemories(player, definition);
    }

    public void deleteDefinition(NpcDefinition definition) {
        instanceRegistry.deleteInstances(definition);
        for (NpcRoute route : List.copyOf(routeRepository.findAll())) {
            if (route.isOwnedBy(definition.getKey())) {
                if (behaviourService != null)
                    behaviourService.removeRoute(route.getKey());
                routeRepository.delete(route);
            }
        }
        definitionRepository.delete(definition);
    }

    public void openProperties(Player player, NpcDefinition definition) {
        Inventory inventory = Bukkit.createInventory(new PropertiesHolder(definition.getKey()), PROPERTY_SIZE,
                UiText.title("NPC Properties", definition.getDisplayName()));
        inventory.setItem(PROPERTY_PUSHABLE_SLOT, GuiItems.toggle(Material.PISTON, Material.OBSIDIAN, "Pushable",
                definition.isPushable(), "players can bump it aside", "stays where it stands", List.of()));
        inventory.setItem(PROPERTY_SHOW_NAME_SLOT, GuiItems.toggle(Material.NAME_TAG, Material.PAPER, "Show Name",
                definition.isShowName(), "name hologram above the NPC", "name only on mouse-over", List.of()));
        inventory.setItem(PROPERTY_LOOK_SLOT,
                GuiItems.toggle(Material.ENDER_EYE, Material.ENDER_PEARL, "Look at Player", definition.isLookAtPlayer(),
                        "turns its head toward players", "keeps facing ahead",
                        List.of("Uses a subtle, natural body turn")));
        inventory.setItem(PROPERTY_PICKUP_SLOT,
                GuiItems.toggle(Material.HOPPER, Material.CAULDRON, "Item Pickup", definition.isItemPickup(),
                        "collects nearby dropped items", "ignores dropped items",
                        List.of("Items go into the NPC's inventory", "and always drop when it dies")));
        inventory.setItem(PROPERTY_VEHICLES_SLOT,
                GuiItems.toggle(Material.MINECART, Material.RAIL, "Board Vehicles", definition.isAutoBoardVehicles(),
                        "gets into empty minecarts and boats it passes", "ignores minecarts and boats",
                        List.of("Also while walking a route", "Leaves at activator rails, when the vehicle",
                                "breaks, or on restart")));
        inventory.setItem(PROPERTY_CHUNKS_SLOT,
                GuiItems.toggle(Material.LODESTONE, Material.STONE_BRICKS, "Keep Chunks Loaded",
                        definition.isKeepChunksLoaded(), "keeps walking with no player nearby",
                        "pauses when its chunks unload", List.of("Loads the chunks around each instance",
                                "as it walks; each one costs server", "performance, so use it sparingly")));
        List<GuiItems.Option> poses = java.util.Arrays.stream(NpcPose.values())
                .map(pose -> new GuiItems.Option(pose.material(), pose.displayName(), null)).toList();
        inventory.setItem(PROPERTY_POSE_SLOT, GuiItems.cycle("Pose", poses, definition.getPose().ordinal(),
                List.of("Saved across respawns and restarts")));
        inventory.setItem(PROPERTY_HOLD_POSE_SLOT,
                GuiItems.toggle(Material.IRON_CHAIN, Material.STRING, "Hold Pose", definition.isHoldPose(),
                        "stays in its pose when hit", "stands up when hit",
                        List.of("Also any pose from a behaviour action", "While holding its pose it fights back only",
                                "within weapon reach and never walks,", "flees or dashes in combat",
                                "Routes and Move To still make it stand")));
        List<GuiItems.Option> colors = java.util.Arrays.stream(NpcColor.values())
                .map(color -> new GuiItems.Option(color.material(), color.displayName(), null, legacyColor(color)))
                .toList();
        inventory.setItem(PROPERTY_COLOR_SLOT, GuiItems.cycle("Name Color", colors, definition.getColor().ordinal(),
                List.of("Color of the name in chat and above the NPC")));
        inventory.setItem(PROPERTY_BACK_SLOT, GuiItems.back("the NPC menu"));
        openInventory(player, inventory);
    }

    /** Legacy color code matching an NPC name color, for item names. */
    private static String legacyColor(NpcColor color) {
        String legacy = net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer.legacySection()
                .serialize(Component.text("x", color.textColor()));
        return legacy.substring(0, 2);
    }

    public void openInventoryEditor(Player player, NpcDefinition definition) {
        Inventory inventory = Bukkit.createInventory(
                new EquipmentHolder(definition.getKey(), equipmentFingerprint(definition)), 54,
                UiText.title("Equipment & Inventory", definition.getDisplayName()));
        InventoryRows.fill(inventory, definition.getStartingInventory());
        inventory.setItem(36, label("Helmet", Material.CHAINMAIL_HELMET));
        inventory.setItem(37, label("Chestplate", Material.CHAINMAIL_CHESTPLATE));
        inventory.setItem(38, label("Leggings", Material.CHAINMAIL_LEGGINGS));
        inventory.setItem(39, label("Boots", Material.CHAINMAIL_BOOTS));
        inventory.setItem(41, label("Main Hand", Material.IRON_SWORD));
        inventory.setItem(42, label("Off Hand", Material.SHIELD));
        inventory.setItem(EQUIPMENT_INFO_SLOT,
                item(Material.BOOK, "Inventory",
                        List.of(LegacyText.GRAY + "The rows above are what the NPC carries.",
                                LegacyText.GRAY + "It spawns and respawns with these items;",
                                LegacyText.GRAY + "behaviours and AI may use or give them away.", "",
                                LegacyText.GRAY + "On death, each item placed here drops at",
                                LegacyText.GRAY + "its row's chance. Items it picks up,",
                                LegacyText.GRAY + "mines, or is given always drop.", "",
                                LegacyText.DARK_GRAY + "Edits reach spawned NPCs in slots",
                                LegacyText.DARK_GRAY + "they have not changed")));
        ItemStack[] armor = definition.getArmorContents();
        inventory.setItem(45, armor[3]);
        inventory.setItem(46, armor[2]);
        inventory.setItem(47, armor[1]);
        inventory.setItem(48, armor[0]);
        inventory.setItem(50, definition.getMainHand());
        inventory.setItem(51, definition.getOffHand());
        inventory.setItem(53,
                item(Material.LIME_DYE, "Save & Back",
                        List.of(LegacyText.GRAY + "Saves, refreshes every instance, and",
                                LegacyText.GRAY + "returns to the NPC menu",
                                LegacyText.DARK_GRAY + "Closing the menu also saves")));
        openInventory(player, inventory);
    }

    public void openFightingEditor(Player player, NpcDefinition definition) {
        CombatProfile combat = definition.getCombatProfile();
        Inventory inventory = Bukkit.createInventory(new FightingHolder(definition.getKey()), FIGHTING_SIZE,
                UiText.title("Fighting & Survival", definition.getDisplayName()));
        List<String> healthLore = new ArrayList<>(List.of(
                combat.invulnerable()
                        ? LegacyText.GREEN + "This NPC cannot be damaged"
                        : LegacyText.GRAY + "Maximum health in HP; 2 HP equals one heart",
                LegacyText.DARK_GRAY + "Set health to 0 for invulnerability",
                LegacyText.GRAY + "Step: " + CombatProfile.HEALTH_STEP + " HP"));
        healthLore.addAll(NumericControl.lore());
        inventory.setItem(FIGHTING_HEALTH_SLOT,
                combat.invulnerable()
                        ? item(Material.TOTEM_OF_UNDYING, "Max Health: " + healthLabel(combat), healthLore)
                        : potionItem(PotionType.HEALING, "Max Health: " + healthLabel(combat), healthLore));
        List<String> armorLore = new ArrayList<>(List.of(
                combat.armor() == 0
                        ? LegacyText.GRAY + "No armor beyond worn equipment"
                        : LegacyText.GREEN + "Reduces damage like worn armor",
                LegacyText.GRAY + "Added to armor from worn equipment",
                LegacyText.DARK_GRAY + "Minecraft caps the total at " + CombatProfile.MAX_ARMOR + " points",
                LegacyText.GRAY + "Step: " + CombatProfile.ARMOR_STEP + " points (one armor icon)"));
        armorLore.addAll(NumericControl.lore());
        inventory.setItem(FIGHTING_ARMOR_SLOT,
                item(Material.IRON_CHESTPLATE, "Armor: " + armorLabel(combat), armorLore));
        List<String> respawnLore = new ArrayList<>(List.of(
                combat.respawnSeconds() == 0
                        ? LegacyText.GRAY + "Killed NPCs will not respawn"
                        : LegacyText.GREEN + "Respawns at the preset spawn point",
                definition.getSpawnpoint() == null
                        ? LegacyText.RED + "A preset spawn point is required"
                        : LegacyText.DARK_GRAY + "Preset spawn point is configured",
                LegacyText.GRAY + "Step: " + CombatProfile.RESPAWN_STEP_SECONDS + " seconds"));
        respawnLore.addAll(NumericControl.lore());
        inventory.setItem(FIGHTING_RESPAWN_SLOT,
                item(Material.CLOCK, "Respawn Time: " + respawnLabel(combat), respawnLore));
        List<String> experienceLore = new ArrayList<>(List.of(
                combat.droppedExperience() == 0
                        ? LegacyText.GRAY + "This NPC drops no experience"
                        : LegacyText.GREEN + "Dropped when this NPC dies",
                LegacyText.GRAY + "Step: " + CombatProfile.EXPERIENCE_STEP + " XP"));
        experienceLore.addAll(NumericControl.lore());
        inventory.setItem(FIGHTING_EXPERIENCE_SLOT,
                item(Material.EXPERIENCE_BOTTLE, "Dropped Experience: " + experienceLabel(combat), experienceLore));
        List<String> damageLore = new ArrayList<>(List.of(
                combat.attackDamage() == 0
                        ? LegacyText.GRAY + "Unarmed hits deal no damage"
                        : LegacyText.GRAY + "Damage of an unarmed hit",
                LegacyText.GRAY + "A held weapon adds its usual bonus on top",
                LegacyText.GRAY + "Also the base damage of its arrows",
                LegacyText.DARK_GRAY + "Default " + CombatProfile.DEFAULT_ATTACK_DAMAGE
                        + " HP matches vanilla weapon damage",
                LegacyText.GRAY + "Step: " + CombatProfile.ATTACK_DAMAGE_STEP + " HP"));
        damageLore.addAll(NumericControl.lore());
        inventory.setItem(FIGHTING_DAMAGE_SLOT,
                item(Material.IRON_SWORD, "Damage: " + damageLabel(combat), damageLore));
        inventory.setItem(FIGHTING_BOSS_BAR_SLOT,
                GuiItems.toggle(Material.WITHER_SKELETON_SKULL, Material.SKELETON_SKULL, "Boss Bar",
                        combat.showBossBar(), "health bar for players within 16 blocks", "no health bar", List.of()));
        inventory.setItem(FIGHTING_KNOCKBACK_SLOT,
                GuiItems.toggle(Material.PISTON, Material.GRAY_DYE, "Receive knockback", combat.receiveKnockback(),
                        "hits can push this NPC back", "resists knockback from hits", List.of()));
        List<String> aggressionLore = new ArrayList<>();
        addAggressionLore(aggressionLore, combat);
        aggressionLore.add("");
        aggressionLore.add(GuiItems.hint("Click", "configure"));
        inventory.setItem(FIGHTING_TARGETS_SLOT, item(Material.TARGET, "Aggression", aggressionLore));
        inventory.setItem(FIGHTING_ALLIANCE_SLOT,
                item(Material.NAME_TAG, "Alliance",
                        List.of(LegacyText.GRAY + "Current: " + LegacyText.WHITE + allianceLabel(combat),
                                LegacyText.GRAY + "NPCs with the same alliance will not fight",
                                LegacyText.GRAY + "Players can appear allied by carrying an item",
                                LegacyText.GRAY + "whose custom name matches the alliance",
                                LegacyText.DARK_GRAY + "Matching ignores capitalization; any inventory slot works", "",
                                GuiItems.hint("Click", "type an alliance"))));
        inventory.setItem(FIGHTING_ABILITIES_SLOT, specialAttacksItem(combat.specialAttacks()));
        inventory.setItem(FIGHTING_SURVIVAL_HEADER_SLOT, GuiItems.sectionHeader(Material.LIME_STAINED_GLASS_PANE,
                LegacyText.GREEN, "Survival", "Health, armor, respawning, and what it leaves behind"));
        inventory.setItem(FIGHTING_COMBAT_HEADER_SLOT, GuiItems.sectionHeader(Material.RED_STAINED_GLASS_PANE,
                LegacyText.RED, "Combat", "Who it fights and how"));
        inventory.setItem(FIGHTING_BACK_SLOT, GuiItems.back("the NPC menu"));
        GuiLayout.fillRow(inventory, 0);
        GuiLayout.fillMainBar(inventory);
        openInventory(player, inventory);
    }

    public void openTargetsAndBehaviour(Player player, NpcDefinition definition) {
        Inventory inventory = Bukkit.createInventory(new TargetsHolder(definition.getKey()), 27,
                UiText.title("Aggression", definition.getDisplayName()));
        populateFightOptions(inventory, FightOptions.from(definition.getCombatProfile()), "Fighting & Survival");
        openInventory(player, inventory);
    }

    private void openFightOptionsAction(Player player, FightOptionsActionHolder holder) {
        Inventory inventory = Bukkit.createInventory(holder, 27, UiText.title("Change Fight Options"));
        populateFightOptions(inventory, holder.options(), "the action list");
        openInventory(player, inventory);
    }

    private void populateFightOptions(Inventory inventory, FightOptions options, String backDestination) {
        AttackReaction reaction = options.attackReaction();
        List<GuiItems.Option> reactions = java.util.Arrays.stream(AttackReaction.values())
                .map(value -> new GuiItems.Option(reactionMaterial(value), value.displayName(),
                        reactionDescription(value), reactionColor(value)))
                .toList();
        inventory.setItem(10, GuiItems.cycle("Aggression", reactions, reaction.ordinal(),
                List.of("Choose Hunting to configure what to attack on sight")));
        if (reaction == AttackReaction.HUNTING) {
            Set<TargetCategory> targets = options.huntTargets();
            for (TargetCategory category : TargetCategory.values()) {
                inventory.setItem(12 + category.ordinal(), GuiItems.huntToggle(category, targets.contains(category)));
            }
        }
        inventory.setItem(16, specialAttacksItem(options.specialAttacks()));
        inventory.setItem(22, GuiItems.back(backDestination));
    }

    private static String reactionColor(AttackReaction reaction) {
        return switch (reaction) {
            case IGNORE -> LegacyText.GRAY;
            case FLEE -> LegacyText.AQUA;
            case FIGHT_BACK -> LegacyText.GOLD;
            case HUNTING -> LegacyText.RED;
        };
    }

    private ItemStack specialAttacksItem(SpecialAttackOptions options) {
        int assigned = options.assignedAttackKeys().size();
        ItemStack icon = item(assigned == 0 ? Material.GUNPOWDER : Material.BLAZE_POWDER,
                assigned == 0 ? "Abilities" : "Abilities (" + assigned + ")",
                List.of(LegacyText.GRAY + "Assigned: " + LegacyText.WHITE + (assigned == 0 ? "none" : assigned),
                        LegacyText.GRAY + "Interval: about " + options.intervalSeconds() + " seconds", "",
                        GuiItems.hint("Click", "configure")));
        // The stack size shows how many are assigned at a glance.
        icon.setAmount(Math.clamp(assigned, 1, icon.getMaxStackSize()));
        return icon;
    }

    private void openSpecialAttacks(Player player, SpecialAttacksHolder context) {
        if (context.key() != null) {
            NpcDefinition definition = definitionRepository.find(context.key()).orElse(null);
            if (definition == null) {
                player.closeInventory();
                return;
            }
            abilitiesGuiService.openAssignments(player, definition.getCombatProfile().specialAttacks(), options -> {
                definitionRepository.find(context.key()).ifPresent(current -> {
                    current.setCombatProfile(current.getCombatProfile().withSpecialAttacks(options));
                    definitionRepository.save(current);
                });
            }, p -> definitionRepository.find(context.key()).ifPresentOrElse(current -> openFightingEditor(p, current),
                    p::closeInventory));
        } else {
            FightOptionsActionHolder[] current = {context.action()};
            abilitiesGuiService.openAssignments(player, current[0].options().specialAttacks(), options -> {
                FightOptionsActionHolder saved = saveFightOptionsAction(current[0],
                        current[0].options().withSpecialAttacks(options));
                if (saved != null)
                    current[0] = saved;
            }, p -> openFightOptionsAction(p, current[0]));
        }
    }

    public void openBehaviours(Player player, NpcDefinition definition, int requestedPage) {
        openBehaviours(player, definition, null, requestedPage);
    }

    /**
     * The behaviour rows of a preset, or of one variant when {@code variant} is
     * set. A variant row shows the preset's actions until the variant gets its own,
     * which happens on the first edit or when the row header is clicked.
     */
    public void openBehaviours(Player player, NpcDefinition definition, NpcInstance variant, int requestedPage) {
        List<BehaviourEvent> events = MANUAL_BEHAVIOUR_EVENTS;
        int pages = Math.max(1, (events.size() + 4) / 5);
        int page = Math.max(0, Math.min(requestedPage, pages - 1));
        net.kyori.adventure.text.Component title = variant == null
                ? UiText.title("Behaviour", definition.getDisplayName())
                : UiText.title("Variant Behaviour", definition.getDisplayName() + " · " + variantName(variant));
        Inventory inventory = Bukkit.createInventory(
                new BehaviourHolder(definition.getKey(), variant == null ? null : variant.getId(), page), 54, title);
        for (int row = 0; row < 5; row++) {
            int eventIndex = page * 5 + row;
            if (eventIndex >= events.size()) {
                break;
            }
            BehaviourEvent behaviourEvent = events.get(eventIndex);
            List<BehaviourAction> actions = variant == null
                    ? definition.getBehaviourActions(behaviourEvent)
                    : variant.behaviourActions(definition, behaviourEvent);
            List<String> intro = new ArrayList<>();
            boolean own = variant != null && variant.hasBehaviourOverride(behaviourEvent);
            if (variant != null) {
                // An event the preset leaves empty is one only this variant reacts to.
                boolean presetActs = !definition.getBehaviourActions(behaviourEvent).isEmpty();
                if (own && presetActs) {
                    intro.add(LegacyText.AQUA + "Own actions" + LegacyText.GRAY + " — replace the preset's");
                    if (actions.isEmpty())
                        intro.add(LegacyText.GRAY + "Does nothing here");
                } else if (own) {
                    intro.add(LegacyText.AQUA + "Own actions" + LegacyText.GRAY + " — only this variant");
                    if (actions.isEmpty())
                        intro.add(LegacyText.GRAY + "No actions yet");
                } else if (presetActs) {
                    intro.add(LegacyText.WHITE + "From preset");
                    intro.add(LegacyText.DARK_GRAY + "Editing an action gives this variant its own row");
                } else {
                    intro.add(LegacyText.WHITE + "Preset does nothing here");
                    intro.add(LegacyText.DARK_GRAY + "Add an action to react to this event");
                    intro.add(LegacyText.DARK_GRAY + "with this variant only");
                }
            }
            intro.add(LegacyText.GRAY + "Actions run from left to right");
            if (variant != null) {
                intro.add(own
                        ? GuiItems.danger("Right-click", "use the preset's actions")
                        : GuiItems.hint("Left-click", "give this variant its own row"));
            }
            intro.add(GuiItems.hint("Shift-left-click", "copy row"));
            intro.add(GuiItems.hint("Shift-right-click", "paste row"));
            ItemStack header = item(eventMaterial(behaviourEvent), behaviourEvent.displayName(),
                    actionSummaryLore(intro, actions));
            inventory.setItem(row * 9, own ? GuiItems.glint(header) : header);
            inventory.setItem(row * 9 + 1, addActionItem(actions.size(), MAX_ROW_ACTIONS));
            for (int column = 0; column < 7; column++) {
                int slot = row * 9 + column + 2;
                if (column < actions.size()) {
                    BehaviourAction action = actions.get(column);
                    inventory.setItem(slot, actionItem(action, column, null, true));
                }
            }
        }
        if (page > 0) {
            inventory.setItem(45, GuiItems.previousPage(page, pages));
        }
        inventory.setItem(49, GuiItems.back(variant == null ? "the NPC menu" : "the variant"));
        if (page + 1 < pages) {
            inventory.setItem(53, GuiItems.nextPage(page, pages));
        }
        openInventory(player, inventory);
    }

    private String variantName(NpcInstance variant) {
        return variantGuiService.nameOf(variant);
    }

    private List<String> sceneRolesLore(NpcDefinition definition) {
        List<String> lore = new ArrayList<>();
        List<String> playing = new ArrayList<>();
        for (Scene scene : sceneRepository.findAll()) {
            if (scene.getRoles().stream().anyMatch(role -> definition.getKey().equals(role.getPresetKey())))
                playing.add(scene.getDisplayName());
        }
        lore.add(LegacyText.GRAY + "Moments this NPC plays with others");
        if (playing.isEmpty()) {
            lore.add(LegacyText.DARK_GRAY + "No roles in any scene yet");
        } else {
            lore.add(LegacyText.GRAY + "Plays a role in:");
            playing.stream().limit(6).forEach(name -> lore.add(LegacyText.WHITE + "• " + name));
            if (playing.size() > 6)
                lore.add(LegacyText.DARK_GRAY + "… and " + (playing.size() - 6) + " more");
        }
        lore.add("");
        lore.add(GuiItems.hint("Click", "open this NPC's scenes"));
        return lore;
    }

    /**
     * Edits what one scene role does across the whole scene: its wrap-up and its
     * reactions, with the same action rows as preset behaviour. Its actions per
     * beat are edited from the script, one beat at a time ({@link #openSceneBeat}).
     */
    public void openSceneRole(Player player, String sceneKey, String roleId, int requestedPage) {
        Scene scene = sceneRepository.find(sceneKey).orElse(null);
        SceneRole role = scene == null ? null : scene.findRole(roleId).orElse(null);
        if (role == null) {
            player.sendMessage(UiText.error("That scene role no longer exists."));
            if (sceneNavigation != null)
                sceneNavigation.openScenes(player);
            else
                player.closeInventory();
            return;
        }
        List<ActionLaneRef> rows = ActionLaneRef.rows(scene, role.getId());
        int pages = Math.max(1, (rows.size() + 4) / 5);
        int page = Math.max(0, Math.min(requestedPage, pages - 1));
        Inventory inventory = Bukkit.createInventory(new SceneRoleHolder(scene.getKey(), role.getId(), page), 54,
                UiText.title("Role", sceneRoleName(role)));
        for (int row = 0; row < 5; row++) {
            int rowIndex = page * 5 + row;
            if (rowIndex >= rows.size())
                break;
            ActionLaneRef lane = rows.get(rowIndex);
            List<BehaviourAction> actions = lane.actions(scene, role);
            setSceneRow(inventory, row * 9, scene, lane, actions);
        }
        if (page > 0)
            inventory.setItem(45, GuiItems.previousPage(page, pages));
        NpcDefinition preset = role.getPresetKey() == null
                ? null
                : definitionRepository.find(role.getPresetKey()).orElse(null);
        List<String> presetLore = List.of(
                preset == null
                        ? LegacyText.RED + "No NPC preset: the scene cannot start"
                        : LegacyText.GRAY + "Its free instance nearest the scene plays it",
                "", GuiItems.hint("Click", "choose another preset"));
        inventory.setItem(46,
                preset == null
                        ? item(Material.SKELETON_SKULL, "Played By: Nobody", presetLore)
                        : definitionIcon(preset, presetLore));
        inventory.setItem(49, GuiItems.back("the scene's script"));
        if (page + 1 < pages)
            inventory.setItem(53, GuiItems.nextPage(page, pages));
        openInventory(player, inventory);
    }

    /**
     * Edits what one role does in one beat: a single action row, opened from a cell
     * of the scene's script. The arrows step to the role's previous or next beat.
     */
    public void openSceneBeat(Player player, String sceneKey, String roleId, String beatId) {
        Scene scene = sceneRepository.find(sceneKey).orElse(null);
        SceneRole role = scene == null ? null : scene.findRole(roleId).orElse(null);
        SceneBeat beat = role == null ? null : scene.findBeat(beatId).orElse(null);
        if (beat == null) {
            player.sendMessage(UiText.error("That beat or role no longer exists."));
            if (scene != null && sceneNavigation != null)
                sceneNavigation.openScript(player, scene.getKey());
            else if (sceneNavigation != null)
                sceneNavigation.openScenes(player);
            else
                player.closeInventory();
            return;
        }
        int index = scene.beatIndex(beatId);
        int count = scene.getBeats().size();
        Inventory inventory = Bukkit.createInventory(new SceneBeatHolder(scene.getKey(), role.getId(), beatId), 27,
                UiText.title(sceneRoleName(role), "Beat " + (index + 1)));
        NpcDefinition preset = role.getPresetKey() == null
                ? null
                : definitionRepository.find(role.getPresetKey()).orElse(null);
        List<String> headerLore = List.of(LegacyText.GRAY + "Beat " + (index + 1) + " of " + count, LegacyText.GRAY
                + "Next beat: " + LegacyText.WHITE + SceneBeatText.advance(scene, beat, this::sceneRoleName));
        inventory.setItem(4,
                preset == null
                        ? item(Material.SKELETON_SKULL, "Played By: Nobody", headerLore)
                        : definitionIcon(preset, headerLore));
        ActionLaneRef lane = ActionLaneRef.beat(scene.getKey(), role.getId(), beatId);
        setSceneRow(inventory, 9, scene, lane, lane.actions(scene, role));
        if (index > 0)
            inventory.setItem(SCENE_BEAT_PREVIOUS_SLOT, item(Material.ARROW, "Previous Beat",
                    List.of(LegacyText.GRAY + sceneRoleName(role) + " in beat " + index)));
        inventory.setItem(SCENE_BEAT_BACK_SLOT, GuiItems.back("the scene's script"));
        if (index + 1 < count)
            inventory.setItem(SCENE_BEAT_NEXT_SLOT, item(Material.ARROW, "Next Beat",
                    List.of(LegacyText.GRAY + sceneRoleName(role) + " in beat " + (index + 2))));
        GuiLayout.fillRow(inventory, 0);
        GuiLayout.fillMainBar(inventory);
        openInventory(player, inventory);
    }

    /** One action row starting at {@code first}: label, add button, actions. */
    private void setSceneRow(Inventory inventory, int first, Scene scene, ActionLaneRef lane,
            List<BehaviourAction> actions) {
        ItemStack label = item(sceneRowMaterial(lane), sceneRowName(scene, lane),
                actionSummaryLore(sceneRowIntroduction(scene, lane), actions));
        if (lane.part() == ActionLaneRef.Part.BEAT)
            label.setAmount(Math.clamp(scene.beatIndex(lane.beatId()) + 1, 1, 64));
        inventory.setItem(first, label);
        inventory.setItem(first + 1, addActionItem(actions.size(), MAX_ROW_ACTIONS));
        for (int column = 0; column < Math.min(7, actions.size()); column++)
            inventory.setItem(first + column + 2, actionItem(actions.get(column), column, scene, true));
    }

    /**
     * Back to the editor a scene or variant row belongs to, after editing one of
     * its actions.
     */
    private void openSceneLane(Player player, ActionLaneRef lane, int page) {
        if (lane.isVariant()) {
            NpcInstance instance = instanceRegistry.findById(lane.variantId()).orElse(null);
            NpcDefinition definition = instance == null
                    ? null
                    : definitionRepository.find(instance.getDefinitionKey()).orElse(null);
            if (definition == null) {
                player.sendMessage(UiText.warning("That variant no longer exists."));
                player.closeInventory();
                return;
            }
            openBehaviours(player, definition, instance, page);
        } else if (lane.part() == ActionLaneRef.Part.BEAT)
            openSceneBeat(player, lane.sceneKey(), lane.roleId(), lane.beatId());
        else
            openSceneRole(player, lane.sceneKey(), lane.roleId(), page);
    }

    /** Roles carry no name of their own: NPCs play themselves. */
    private String sceneRoleName(SceneRole role) {
        if (role.getPresetKey() == null)
            return "Nobody";
        return definitionRepository.find(role.getPresetKey()).map(NpcDefinition::getDisplayName)
                .orElse(role.getPresetKey());
    }

    private Material sceneRowMaterial(ActionLaneRef lane) {
        return switch (lane.part()) {
            case BEAT -> Material.MAP;
            case WRAP_UP -> Material.RED_BED;
            case REACTION, VARIANT -> eventMaterial(lane.event());
        };
    }

    private String sceneRowName(Scene scene, ActionLaneRef lane) {
        return switch (lane.part()) {
            case BEAT -> "Beat " + (scene.beatIndex(lane.beatId()) + 1);
            case WRAP_UP -> "Wrap-Up";
            case REACTION -> "While Active: " + lane.event().displayName();
            case VARIANT -> lane.event().displayName();
        };
    }

    private List<String> sceneRowIntroduction(Scene scene, ActionLaneRef lane) {
        List<String> lore = new ArrayList<>();
        switch (lane.part()) {
            case BEAT -> {
                lore.add(LegacyText.GRAY + "Runs left to right when this beat starts,");
                lore.add(LegacyText.GRAY + "at the same time as the other roles");
                scene.findBeat(lane.beatId()).ifPresent(beat -> lore.add(LegacyText.GRAY + "Next beat: "
                        + LegacyText.WHITE + SceneBeatText.advance(scene, beat, this::sceneRoleName)));
            }
            case WRAP_UP -> {
                lore.add(LegacyText.GRAY + "Runs when the scene ends, before the NPC");
                lore.add(LegacyText.GRAY + "returns to its normal routine");
            }
            case REACTION -> {
                if (lane.event() == BehaviourEvent.IDLE) {
                    lore.add(LegacyText.GRAY + "Repeats once the role played its part in");
                    lore.add(LegacyText.GRAY + "every beat, instead of its On Loop routine");
                } else {
                    lore.add(LegacyText.GRAY + "Replaces the preset's own reaction");
                    lore.add(LegacyText.GRAY + "while the scene runs; empty keeps it");
                }
            }
        }
        lore.add(GuiItems.hint("Shift-left-click", "copy row"));
        lore.add(GuiItems.hint("Shift-right-click", "paste row"));
        return lore;
    }

    /**
     * The action row an editor holder points at: preset behaviour or a scene row.
     */
    private List<BehaviourAction> actionsFor(NpcDefinition definition, BehaviourEvent event, ActionLaneRef lane) {
        if (lane == null)
            return definition.getBehaviourActions(event);
        if (lane.isVariant()) {
            // Until the variant has its own row this edits a copy of the preset's.
            return instanceRegistry.findById(lane.variantId())
                    .map(instance -> instance.behaviourActions(definition, lane.event())).orElseGet(ArrayList::new);
        }
        Scene scene = sceneRepository.find(lane.sceneKey()).orElse(null);
        SceneRole role = scene == null ? null : scene.findRole(lane.roleId()).orElse(null);
        return role == null ? new ArrayList<>() : lane.actions(scene, role);
    }

    private void storeActions(NpcDefinition definition, BehaviourEvent event, ActionLaneRef lane,
            List<BehaviourAction> actions) {
        if (lane == null) {
            definition.setBehaviourActions(event, actions);
            definitionRepository.save(definition);
            return;
        }
        if (lane.isVariant()) {
            instanceRegistry.findById(lane.variantId()).ifPresent(instance -> {
                instance.setBehaviourOverride(lane.event(), actions);
                instanceRegistry.save(instance);
            });
            return;
        }
        Scene scene = sceneRepository.find(lane.sceneKey()).orElse(null);
        SceneRole role = scene == null ? null : scene.findRole(lane.roleId()).orElse(null);
        if (role == null)
            return;
        lane.store(scene, role, actions);
        sceneRepository.save(scene);
    }

    /** The preset a scene row's actions are edited for: the role's preset. */
    private NpcDefinition scenePreset(Player player, SceneRole role) {
        NpcDefinition preset = role.getPresetKey() == null
                ? null
                : definitionRepository.find(role.getPresetKey()).orElse(null);
        if (preset == null)
            player.sendMessage(UiText.warning("Choose the NPC preset that plays this role first."));
        return preset;
    }

    private void openActionPicker(Player player, NpcDefinition definition, BehaviourEvent event, int actionIndex,
            int page) {
        openActionPicker(player, definition, event, null, actionIndex, page);
    }

    private void openActionPicker(Player player, NpcDefinition definition, BehaviourEvent event, ActionLaneRef lane,
            int actionIndex, int page) {
        Inventory inventory = Bukkit.createInventory(
                new ActionPickerHolder(definition.getKey(), event, lane, actionIndex, page), 54,
                UiText.title("Choose Action"));
        // Tasks go to the scene's player, so they only exist in scene beats.
        populateActionPicker(inventory, true, lane != null && lane.part() == ActionLaneRef.Part.BEAT,
                "the behaviour list");
        openInventory(player, inventory);
    }

    private void populateActionPicker(Inventory inventory, boolean includeQuestion, boolean includeTask,
            String backDestination) {
        inventory.setItem(0, GuiItems.sectionHeader(Material.LIGHT_BLUE_STAINED_GLASS_PANE, LegacyText.AQUA,
                "Dialogue & Scripting", "Talk, ask, and trigger other systems"));
        inventory.setItem(9, GuiItems.sectionHeader(Material.LIME_STAINED_GLASS_PANE, LegacyText.GREEN, "Movement",
                "Routes, walking, and following"));
        inventory.setItem(18, GuiItems.sectionHeader(Material.YELLOW_STAINED_GLASS_PANE, LegacyText.YELLOW,
                "World & Items", "Blocks, inventories, and shops"));
        inventory.setItem(27, GuiItems.sectionHeader(Material.RED_STAINED_GLASS_PANE, LegacyText.RED,
                "Combat & Animations", "Fighting, abilities, and poses"));
        inventory.setItem(36, GuiItems.sectionHeader(Material.MAGENTA_STAINED_GLASS_PANE, LegacyText.LIGHT_PURPLE,
                "Scenes", "Start, stop, and move scenes on"));
        for (Map.Entry<Integer, BehaviourActionType> entry : ACTION_PICKER_ACTIONS.entrySet()) {
            BehaviourActionType type = entry.getValue();
            if (!includeQuestion && type == BehaviourActionType.ASK_QUESTION
                    || !includeTask && type == BehaviourActionType.PLAYER_TASK)
                continue;
            inventory.setItem(entry.getKey(), item(actionMaterial(type), type.displayName(), actionPickerLore(type)));
        }
        inventory.setItem(ACTION_PICKER_ANIMATIONS_SLOT, item(Material.ARMOR_STAND, "Animations", List
                .of(LegacyText.GRAY + "Poses, waving, and jumping", GuiItems.hint("Click", "choose an animation"))));
        inventory.setItem(ACTION_PICKER_BACK_SLOT, GuiItems.back(backDestination));
    }

    private void openAnimationPicker(Player player, ActionPickerHolder action) {
        Inventory inventory = Bukkit.createInventory(new AnimationPickerHolder(action.key(), action.event(),
                action.lane(), action.actionIndex(), action.page()), 27, UiText.title("Choose Animation"));
        int[] slots = {9, 10, 11, 12, 13, 14, 15, 16};
        for (int index = 0; index < ANIMATION_ACTIONS.size(); index++) {
            BehaviourActionType type = ANIMATION_ACTIONS.get(index);
            inventory.setItem(slots[index],
                    item(actionMaterial(type), type.displayName(), List.of(GuiItems.hint("Click", "select"))));
        }
        inventory.setItem(22, GuiItems.back("the action picker"));
        openInventory(player, inventory);
    }

    private void openAiControl(Player player, NpcDefinition definition) {
        aiGuiService.open(player, definition);
    }

    private void openBehaviourValuePicker(Player player, NpcDefinition definition, ActionPickerHolder action,
            BehaviourValuePickerType pickerType, int requestedValuePage) {
        openBehaviourValuePicker(player, definition, action, pickerType, "", requestedValuePage);
    }

    private void openBehaviourValuePicker(Player player, NpcDefinition definition, ActionPickerHolder action,
            BehaviourValuePickerType pickerType, String folder, int requestedValuePage) {
        List<BehaviourPickerOption> options = pickerOptions(pickerType, folder, definition.getKey(), action.lane());
        int pages = Math.max(1, (options.size() + PAGE_SIZE - 1) / PAGE_SIZE);
        int valuePage = Math.max(0, Math.min(requestedValuePage, pages - 1));
        Inventory inventory = Bukkit
                .createInventory(
                        new BehaviourValuePickerHolder(action.key(), action.event(), action.lane(),
                                action.actionIndex(), action.page(), pickerType, folder, valuePage, action.inPlace()),
                        54, pickerTitle(pickerType, folder));
        int from = valuePage * PAGE_SIZE;
        int to = Math.min(from + PAGE_SIZE, options.size());
        for (int index = from; index < to; index++) {
            BehaviourPickerOption option = options.get(index);
            List<String> lore = new ArrayList<>(option.lore());
            lore.add(option.folder() ? GuiItems.hint("Click", "open") : GuiItems.hint("Left-click", "select"));
            if (pickerType == BehaviourValuePickerType.ROUTE && !option.folder())
                lore.add(GuiItems.hint("Right-click", "edit in the world"));
            inventory.setItem(index - from, item(option.icon(), option.label(), lore));
        }
        if (options.isEmpty()) {
            inventory.setItem(22, item(Material.BARRIER, "No Values Available",
                    List.of(LegacyText.GRAY + pickerType.emptyMessage())));
        }
        if (valuePage > 0) {
            inventory.setItem(45, GuiItems.previousPage(valuePage, pages));
        }
        inventory.setItem(49, routePickerBack(folder, action.inPlace() ? "the actions" : "the action picker"));
        if (pickerType == BehaviourValuePickerType.ROUTE) {
            inventory.setItem(51,
                    item(Material.EMERALD, "Create Route", List.of(GuiItems.hint("Click", "enter its name"))));
            inventory.setItem(RouteGuiService.CREATE_ZONE_SLOT, routePickerCreateZone(folder));
        } else if (pickerType == BehaviourValuePickerType.SCENE_START) {
            inventory.setItem(51,
                    item(Material.EMERALD, "Create Scene", List.of(LegacyText.GRAY + "Creates and selects a new scene",
                            GuiItems.hint("Click", "enter its name"))));
        }
        if (valuePage + 1 < pages) {
            inventory.setItem(53, GuiItems.nextPage(valuePage, pages));
        }
        openInventory(player, inventory);
    }

    private String routeOwner(String routeKey) {
        return routeRepository.find(routeKey).map(NpcRoute::getOwnerKey).orElse(null);
    }

    private String questionOwner(QuestionTarget target) {
        return target.definitionKey() != null ? target.definitionKey() : routeOwner(target.routeKey());
    }

    private List<BehaviourPickerOption> pickerOptions(BehaviourValuePickerType pickerType, String folder,
            String ownerKey) {
        return pickerOptions(pickerType, folder, ownerKey, null);
    }

    private List<BehaviourPickerOption> pickerOptions(BehaviourValuePickerType pickerType, String folder,
            String ownerKey, ActionLaneRef lane) {
        return switch (pickerType) {
            case COMBAT_TARGET -> combatTargetOptions(lane);
            case ROUTE -> routePickerOptions(ownerKey, folder);
            case WALK_SPEED -> java.util.Arrays.stream(WalkingSpeed.values())
                    .map(speed -> new BehaviourPickerOption(speed.name().toLowerCase(java.util.Locale.ROOT),
                            speed.displayName(), new ItemStack(Material.FEATHER),
                            List.of(LegacyText.GRAY + "" + speed.blocksPerSecond() + " blocks/second"), false))
                    .toList();
            case SCENE_START, SCENE_STOP -> sceneRepository.findAll().stream()
                    .map(scene -> new BehaviourPickerOption(scene.getKey(), scene.getDisplayName(), sceneIcon(scene),
                            List.of(LegacyText.DARK_GRAY + "Key: " + scene.getKey(),
                                    LegacyText.GRAY + (scene.getDescription().isBlank()
                                            ? scene.getRoles().size() + " role(s)"
                                            : scene.getDescription())),
                            false))
                    .toList();
        };
    }

    /**
     * Who a Start Combat in a scene row attacks: whoever triggered the actions, or
     * the NPC playing another role of the scene.
     */
    private List<BehaviourPickerOption> combatTargetOptions(ActionLaneRef lane) {
        List<BehaviourPickerOption> options = new ArrayList<>();
        options.add(new BehaviourPickerOption(null, "Triggering Entity", new ItemStack(Material.DIAMOND_SWORD),
                List.of(LegacyText.GRAY + "Whoever started the scene or", LegacyText.GRAY + "triggered this row"),
                false));
        Scene scene = lane == null || lane.sceneKey() == null
                ? null
                : sceneRepository.find(lane.sceneKey()).orElse(null);
        if (scene == null)
            return options;
        for (SceneRole role : scene.getRoles()) {
            if (role.getId().equals(lane.roleId()) || role.getPresetKey() == null)
                continue;
            ItemStack icon = new ItemStack(Material.PLAYER_HEAD);
            NpcDefinition preset = definitionRepository.find(role.getPresetKey()).orElse(null);
            if (preset != null)
                icon = NpcHeadUtil.applySkin(icon, preset);
            options.add(new BehaviourPickerOption(role.reference(), sceneRoleName(role), icon,
                    List.of(LegacyText.GRAY + "The NPC playing this role", LegacyText.GRAY + "in the running scene"),
                    false));
        }
        return options;
    }

    /**
     * At the top: the NPC's own routes, then the zone groups and ungrouped zones
     * (zones are shared by all NPCs). Inside a zone group ({@code folder} is a
     * browser zone folder): its subgroups, then its zones.
     */
    private List<BehaviourPickerOption> routePickerOptions(String ownerKey, String folder) {
        Collection<NpcRoute> routes = routeRepository.findAll();
        List<BehaviourPickerOption> options = new ArrayList<>();
        if (!RouteBrowserModel.isZonesFolder(folder)) {
            routes.stream().filter(route -> !route.isZone() && ownerKey != null && route.isOwnedBy(ownerKey))
                    .map(this::routePickerOption).forEach(options::add);
        }
        for (RouteBrowserModel.Entry entry : RouteBrowserModel.zoneEntries(routes,
                RouteBrowserModel.zoneGroup(folder))) {
            if (entry.folder()) {
                options.add(new BehaviourPickerOption(entry.path(), entry.label(), new ItemStack(Material.CHEST),
                        List.of(LegacyText.GRAY + "" + entry.childCount() + " zone(s)",
                                LegacyText.DARK_GRAY + "Zone group " + RouteBrowserModel.zoneGroup(entry.path())),
                        true));
            } else {
                options.add(routePickerOption(entry.route()));
            }
        }
        return options;
    }

    private BehaviourPickerOption routePickerOption(NpcRoute route) {
        return new BehaviourPickerOption(route.getKey(), route.getDisplayName(), routeIcon(route),
                routePickerLore(route), false);
    }

    /** The picker title, naming the zone group being shown. */
    private static net.kyori.adventure.text.Component pickerTitle(BehaviourValuePickerType pickerType, String folder) {
        String group = RouteBrowserModel.zoneGroup(folder);
        return group.isEmpty() ? UiText.title(pickerType.title()) : UiText.title(pickerType.title(), group);
    }

    /**
     * Back from inside a zone group leads up a group, else to the action picker.
     */
    private static ItemStack routePickerBack(String folder) {
        return routePickerBack(folder, "the action picker");
    }

    /** {@code topDestination}: where Back leads from the top level. */
    private static ItemStack routePickerBack(String folder, String topDestination) {
        if (RouteBrowserModel.zoneGroup(folder).isEmpty())
            return GuiItems.back(topDestination);
        String parent = RouteBrowserModel.zoneGroup(RouteBrowserModel.pickerParent(folder));
        return GuiItems.back(parent.isEmpty() ? "all routes" : "the group " + parent);
    }

    /**
     * The Create Zone button; inside a zone group, new zones land in that group.
     */
    private static ItemStack routePickerCreateZone(String folder) {
        String group = RouteBrowserModel.zoneGroup(folder);
        return RouteGuiService.createZoneItem(group.isEmpty() ? null : "In the group " + group);
    }

    private static List<String> routePickerLore(NpcRoute route) {
        List<String> lore = new ArrayList<>();
        lore.add(LegacyText.DARK_GRAY + "Key: " + route.getKey());
        if (!route.isZone()) {
            lore.add(LegacyText.GRAY + "" + route.getPoints().size() + " route point(s)");
            return lore;
        }
        lore.add(LegacyText.YELLOW + "Shared zone " + LegacyText.GRAY + "- wanders inside, " + route.getPoints().size()
                + " corner(s)");
        if (!route.getFolder().isEmpty())
            lore.add(LegacyText.GRAY + "Group: " + LegacyText.WHITE + route.getFolder());
        return lore;
    }

    public void openInstances(Player player, NpcDefinition definition, int requestedPage) {
        // Registry order decides the names (the first is the main one); the list
        // itself shows the nearest variants first.
        List<NpcInstance> registryOrder = new ArrayList<>(instanceRegistry.findByDefinition(definition));
        Map<NpcInstance, Location> locations = new HashMap<>();
        registryOrder.forEach(instance -> locations.put(instance, instanceRegistry.currentLocation(instance)));
        Location viewer = player.getLocation();
        List<NpcInstance> instances = VariantGuiService.nearestFirst(registryOrder, locations::get, viewer);
        int pages = Math.max(1, (instances.size() + PAGE_SIZE - 1) / PAGE_SIZE);
        int page = Math.max(0, Math.min(requestedPage, pages - 1));
        Inventory inventory = Bukkit.createInventory(
                new InstancesHolder(definition.getKey(), page, instances.stream().map(NpcInstance::getId).toList()), 54,
                UiText.title("Variants", definition.getDisplayName()));
        int from = page * PAGE_SIZE;
        int to = Math.min(from + PAGE_SIZE, instances.size());
        for (int index = from; index < to; index++) {
            NpcInstance instance = instances.get(index);
            Location location = locations.get(instance);
            boolean closest = index == 0 && location != null && location.getWorld() != null
                    && location.getWorld().equals(viewer.getWorld());
            boolean main = registryOrder.getFirst() == instance;
            List<String> lore = new ArrayList<>();
            if (main)
                lore.add(LegacyText.GOLD + "★ Main NPC");
            String respawn = VariantGuiService.respawnLine(instance);
            if (respawn != null)
                lore.add(respawn);
            lore.add(LegacyText.WHITE
                    + VariantGuiService.distanceText(location, instance.getStoredLocation().worldName(), viewer)
                    + (closest && instances.size() > 1 ? LegacyText.AQUA + " · closest to you" : ""));
            lore.add(LegacyText.GRAY + (location != null && location.getWorld() != null
                    ? formatLocation(location)
                    : formatLocation(instance.getStoredLocation())));
            lore.addAll(variantGuiService.overrideSummary(instance, definition));
            lore.add("");
            lore.add(GuiItems.hint("Left-click", "edit this variant"));
            lore.add(GuiItems.hint("Right-click", "teleport to it"));
            lore.add(GuiItems.hint("Middle-click", "move it to you"));
            lore.add(GuiItems.danger("Shift-right-click", "remove (asks first)"));
            ItemStack icon = variantGuiService.variantIcon(instance, definition,
                    VariantGuiService.variantName(instance, registryOrder.indexOf(instance)), lore);
            inventory.setItem(index - from, main ? GuiItems.glint(icon) : icon);
        }
        if (instances.isEmpty()) {
            inventory.setItem(22, GuiItems.empty("No Variants", "Use Spawn Here below to create one"));
        }
        if (page > 0) {
            inventory.setItem(45, GuiItems.previousPage(page, pages));
        }
        if (!instances.isEmpty()) {
            inventory.setItem(47,
                    item(Material.REDSTONE_BLOCK, "Remove All Variants",
                            List.of(LegacyText.RED + "Removes every spawned variant", "",
                                    GuiItems.danger("Click", "remove (asks first)"))));
            inventory.setItem(48,
                    item(Material.SUNFLOWER, "Refresh Variants",
                            List.of(LegacyText.GRAY + "Respawns living variants in place",
                                    LegacyText.GRAY + "Restarts their Spawn and Loop sequences", "",
                                    GuiItems.hint("Click", "refresh variants"))));
        }
        inventory.setItem(49, GuiItems.back("the NPC menu"));
        inventory.setItem(51, item(Material.COMPASS, "Spawn Here", List.of(LegacyText.GRAY + "Spawns another variant",
                LegacyText.GRAY + "at your location, identical to the preset", "", GuiItems.hint("Click", "spawn"))));
        if (page + 1 < pages) {
            inventory.setItem(53, GuiItems.nextPage(page, pages));
        }
        openInventory(player, inventory);
    }

    @EventHandler
    public void onClick(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)) {
            return;
        }
        InventoryHolder holder = event.getView().getTopInventory().getHolder();
        if (holder instanceof MainHolder mainHolder) {
            handleMainClick(event, player, mainHolder.page());
        } else if (holder instanceof ReorderHolder reorderHolder) {
            handleReorderClick(event, player, reorderHolder);
        } else if (holder instanceof EditorHolder editorHolder) {
            handleEditorClick(event, player, editorHolder.key());
        } else if (holder instanceof PropertiesHolder propertiesHolder) {
            handlePropertiesClick(event, player, propertiesHolder.key());
        } else if (holder instanceof FightingHolder fightingHolder) {
            handleFightingClick(event, player, fightingHolder.key());

        } else if (holder instanceof TargetsHolder targetsHolder) {
            handleTargetsClick(event, player, targetsHolder.key());
        } else if (holder instanceof FightOptionsActionHolder fightOptionsHolder) {
            handleFightOptionsActionClick(event, player, fightOptionsHolder);
        } else if (holder instanceof EquipmentHolder equipmentHolder) {
            handleEquipmentClick(event, player, equipmentHolder.key());
        } else if (holder instanceof InstancesHolder instancesHolder) {
            handleInstancesClick(event, player, instancesHolder);
        } else if (holder instanceof BehaviourHolder behaviourHolder) {
            handleBehaviourClick(event, player, behaviourHolder);
        } else if (holder instanceof SceneRoleHolder sceneRoleHolder) {
            handleSceneRoleClick(event, player, sceneRoleHolder);
        } else if (holder instanceof SceneBeatHolder sceneBeatHolder) {
            handleSceneBeatClick(event, player, sceneBeatHolder);
        } else if (holder instanceof ActionPickerHolder pickerHolder) {
            handleActionPickerClick(event, player, pickerHolder);
        } else if (aiGuiService.handles(holder)) {
            aiGuiService.handleClick(event, player);
        } else if (holder instanceof AnimationPickerHolder animationHolder) {
            handleAnimationPickerClick(event, player, animationHolder);
        } else if (holder instanceof BehaviourValuePickerHolder valuePickerHolder) {
            handleBehaviourValuePickerClick(event, player, valuePickerHolder);
        } else if (holder instanceof RoutePointActionsHolder routePointHolder) {
            handleRoutePointActionsClick(event, player, routePointHolder);
        } else if (holder instanceof RoutePointActionPickerHolder routePointPicker) {
            handleRoutePointActionPickerClick(event, player, routePointPicker);
        } else if (holder instanceof RoutePointAnimationPickerHolder routePointAnimation) {
            handleRoutePointAnimationPickerClick(event, player, routePointAnimation);
        } else if (holder instanceof RoutePointValuePickerHolder routePointValuePicker) {
            handleRoutePointValuePickerClick(event, player, routePointValuePicker);
        } else if (holder instanceof SavedLocationPickerHolder locationPicker) {
            handleSavedLocationPickerClick(event, player, locationPicker);
        } else if (holder instanceof QuestionEditorHolder questionEditor) {
            handleQuestionEditorClick(event, player, questionEditor);
        } else if (holder instanceof QuestionBranchPickerHolder branchPicker) {
            handleQuestionBranchPickerClick(event, player, branchPicker);
        } else if (holder instanceof QuestionBranchRoutePickerHolder branchRoutePicker) {
            handleQuestionBranchRoutePickerClick(event, player, branchRoutePicker);
        } else if (holder instanceof QuestionBranchAnimationPickerHolder branchAnimationPicker) {
            handleQuestionBranchAnimationPickerClick(event, player, branchAnimationPicker);
        } else if (holder instanceof ConfirmationHolder confirmationHolder) {
            handleConfirmationClick(event, player, confirmationHolder);
        } else if (holder instanceof NpcInventoryHolder) {
            // A real, editable container: Bukkit handles transfers outside the tier icons.
            if (isTopInventoryClick(event) && InventoryRows.isIconSlot(event.getRawSlot()))
                event.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onNpcInteract(PlayerInteractEntityEvent event) {
        if (event.getHand() != EquipmentSlot.HAND) {
            return;
        }
        NpcInstance instance = instanceRegistry.findByEntityId(event.getRightClicked().getEntityId()).orElse(null);
        if (instance == null) {
            return;
        }
        event.setCancelled(true);
        NpcDefinition definition = definitionRepository.find(instance.getDefinitionKey()).orElse(null);
        if (definition == null) {
            return;
        }
        if (event.getPlayer().isSneaking() && event.getPlayer().hasPermission("blockfolk.admin")) {
            // The main variant stands for the NPC itself; any other opens its own
            // editor, whose head leads to the main menu.
            if (instanceRegistry.isMain(instance))
                openEditor(event.getPlayer(), definition);
            else
                variantGuiService.open(event.getPlayer(), definition, instance);
            return;
        }
        if (behaviourService != null) {
            behaviourService.trigger(BehaviourEvent.RIGHT_CLICK, instance, event.getPlayer());
        }
    }

    @EventHandler
    public void onDrag(InventoryDragEvent event) {
        InventoryHolder holder = event.getView().getTopInventory().getHolder();
        if (holder instanceof EquipmentHolder) {
            int topSize = event.getView().getTopInventory().getSize();
            if (event.getRawSlots().stream().anyMatch(slot -> slot < topSize && !INVENTORY_EDIT_SLOTS.contains(slot))) {
                event.setCancelled(true);
            }
        } else if (holder instanceof NpcInventoryHolder) {
            if (event.getRawSlots().stream().anyMatch(InventoryRows::isIconSlot)) {
                event.setCancelled(true);
            }
        } else if (isManagedHolder(holder)) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onClose(InventoryCloseEvent event) {
        if (event.getInventory().getHolder() instanceof ReorderHolder) {
            ReorderSupport.clearCursor(event.getPlayer(), reorderIconKey);
            return;
        }
        if (event.getInventory().getHolder() instanceof NpcInventoryHolder holder) {
            instanceRegistry.findById(holder.instanceId()).ifPresent(instance -> {
                ItemStack[] contents = InventoryRows.read(event.getInventory());
                if (behaviourService != null) {
                    behaviourService.updateInventory(instance, contents, event.getPlayer());
                } else {
                    instance.setInventoryContents(contents);
                }
            });
            return;
        }
        if (!(event.getInventory().getHolder() instanceof EquipmentHolder holder)) {
            return;
        }
        if (event.getPlayer() instanceof Player player && explicitInventorySaves.remove(player.getUniqueId())) {
            return;
        }
        definitionRepository.find(holder.key()).ifPresent(definition -> {
            if (holder.fingerprint() != equipmentFingerprint(definition)) {
                event.getPlayer().sendMessage(
                        UiText.warning("Equipment changed while you were editing; your stale copy was not saved."));
                return;
            }
            readEquipmentEditor(event.getInventory(), definition);
            saveRefresh(definition);
        });
    }

    private void handleMainClick(InventoryClickEvent event, Player player, int page) {
        event.setCancelled(true);
        if (!isTopInventoryClick(event)) {
            return;
        }
        switch (event.getRawSlot()) {
            case MAIN_PREVIOUS_SLOT -> {
                if (page > 0)
                    openMain(player, page - 1);
                return;
            }
            case MAIN_ROUTES_SLOT -> {
                routeGuiOpener.accept(player);
                return;
            }
            case MAIN_LOCATIONS_SLOT -> {
                if (locationsOpener != null)
                    locationsOpener.accept(player);
                return;
            }
            case MAIN_EVENTS_SLOT -> {
                if (sceneNavigation != null)
                    sceneNavigation.openScenes(player);
                return;
            }
            case MAIN_OVERVIEW_SLOT -> {
                openReorder(player, page);
                return;
            }
            case MAIN_CREATE_SLOT -> {
                beginCreate(player);
                return;
            }
            case MAIN_NEXT_SLOT -> {
                openMain(player, page + 1);
                return;
            }
            default -> {
            }
        }
        List<NpcDefinition> definitions = new ArrayList<>(definitionRepository.findAll());
        int index = page * MAIN_PAGE_SIZE + event.getRawSlot();
        if (event.getRawSlot() < MAIN_PAGE_SIZE && index >= 0 && index < definitions.size()) {
            NpcDefinition definition = definitions.get(index);
            if (event.getClick() == ClickType.SHIFT_RIGHT) {
                openConfirmation(player, definition, ConfirmationAction.DELETE_DEFINITION, page);
            } else {
                openEditor(player, definition);
            }
        }
    }

    private void handleReorderClick(InventoryClickEvent event, Player player, ReorderHolder holder) {
        event.setCancelled(true);
        if (!isTopInventoryClick(event)) {
            return;
        }
        int slot = event.getRawSlot();
        if (slot == 45 && holder.page > 0) {
            openReorder(player, holder, holder.page - 1);
            return;
        }
        if (slot == 53 && (holder.page + 1) * PAGE_SIZE < holder.keys.size()) {
            openReorder(player, holder, holder.page + 1);
            return;
        }
        if (slot == 48) {
            ReorderSupport.clearSelection(player, holder, reorderIconKey);
            try {
                definitionRepository.reorder(holder.keys);
                player.sendMessage(UiText.success("NPC preset order saved."));
                openMain(player, holder.returnPage);
            } catch (IllegalArgumentException exception) {
                player.sendMessage(
                        UiText.info("The preset list changed while you were editing. Please reorder it again."));
                openReorder(player, holder.returnPage);
            }
            return;
        }
        if (slot == 50) {
            ReorderSupport.clearSelection(player, holder, reorderIconKey);
            openMain(player, holder.returnPage);
            return;
        }
        ReorderSupport.selectOrMove(event, player, holder, PAGE_SIZE, reorderIconKey, this::reorderIcon,
                inventory -> renderReorder(inventory, holder));
    }

    private void handleEditorClick(InventoryClickEvent event, Player player, String key) {
        event.setCancelled(true);
        if (!isTopInventoryClick(event)) {
            return;
        }
        NpcDefinition definition = definitionRepository.find(key).orElse(null);
        if (definition == null) {
            player.closeInventory();
            return;
        }
        Runnable reopen = () -> definitionRepository.find(key).ifPresent(current -> openEditor(player, current));
        switch (event.getRawSlot()) {
            case EDITOR_SUMMARY_SLOT -> {
                if (event.getClick() == ClickType.SHIFT_RIGHT) {
                    openConfirmation(player, definition, ConfirmationAction.DELETE_DEFINITION, 0, true);
                } else {
                    openProperties(player, definition);
                }
            }
            case EDITOR_PROPERTIES_SLOT -> openProperties(player, definition);
            case EDITOR_NAME_SLOT -> chatInputService.request(player, "Enter NPC display name:", value -> {
                if (value.isBlank()) {
                    player.sendMessage(UiText.error("NPC display names cannot be blank."));
                    openEditor(player, definition);
                    return;
                }
                NpcDefinition conflict = definitionRepository.findNameConflict(value, definition).orElse(null);
                if (conflict != null) {
                    player.sendMessage(UiText.error(nameTakenMessage(conflict)));
                    openEditor(player, definition);
                    return;
                }
                definition.setDisplayName(value.trim());
                saveRefresh(definition);
                player.sendMessage(UiText.success("Renamed to '" + definition.getDisplayName() + "'."));
                openEditor(player, definition);
            }, reopen);
            case EDITOR_SKIN_SLOT -> requestSkins(player, definition);
            case EDITOR_SPAWN_SLOT -> {
                definition.setSpawnpoint(player.getLocation());
                definitionRepository.save(definition);
                GuiItems.click(player);
                player.sendMessage(UiText.success("Preset spawnpoint updated. Existing instances were not moved."));
                openEditor(player, definition);
            }
            case EDITOR_EQUIPMENT_SLOT -> openInventoryEditor(player, definition);
            case EDITOR_INSTANCES_SLOT -> {
                List<NpcInstance> instances = new ArrayList<>(instanceRegistry.findByDefinition(definition));
                if (instances.isEmpty()) {
                    if (definition.getSpawnpoint() == null) {
                        player.sendMessage(UiText.warning("Set a spawnpoint first."));
                    } else {
                        Location spawnpoint = definition.getSpawnpoint();
                        if (spawnpoint.getWorld() == null) {
                            player.sendMessage(UiText.warning("The spawnpoint world is not loaded."));
                        } else if (instanceRegistry.spawnPersistent(definition, spawnpoint) == null) {
                            player.sendMessage(UiText.error("Could not render the NPC instance."));
                        } else {
                            player.sendMessage(UiText.success("Spawned a visible NPC instance."));
                        }
                    }
                    openEditor(player, definition);
                } else if (instances.size() == 1 && event.getClick() == ClickType.SHIFT_LEFT) {
                    teleportToInstance(player, instances.getFirst(), definition.getDisplayName());
                } else if (instances.size() == 1 && event.getClick() == ClickType.MIDDLE) {
                    NpcInstance instance = instances.getFirst();
                    boolean loading = instanceRegistry.relocate(instance, player.getLocation(), result -> {
                        if (!player.isOnline())
                            return;
                        switch (result) {
                            case MOVED ->
                                player.sendMessage(UiText.success("Moved " + definition.getDisplayName() + " to you."));
                            case RESPAWNED -> player.sendMessage(UiText.success(definition.getDisplayName()
                                    + " was dead, so they were respawned at your location."));
                            case NOT_LOADED -> player.sendMessage(
                                    UiText.error("Could not move the NPC instance; its chunk did not load in time."));
                            case FAILED -> player.sendMessage(UiText.error("Could not move the NPC instance."));
                        }
                    });
                    if (loading)
                        player.sendMessage(UiText.info("Loading " + definition.getDisplayName()
                                + "'s chunk; they move to you once they are there."));
                } else {
                    openInstances(player, definition, 0);
                }
            }
            case EDITOR_BEHAVIOUR_SLOT -> openBehaviours(player, definition, 0);
            case EDITOR_CUSTOM_BEHAVIOUR_SLOT -> {
                if (sceneNavigation != null)
                    sceneNavigation.openScenesFor(player, definition.getKey());
            }
            case EDITOR_AI_SLOT -> openAiControl(player, definition);
            case EDITOR_ROUTES_SLOT -> npcRoutesOpener.accept(player, definition.getKey());
            case EDITOR_FIGHTING_SLOT -> openFightingEditor(player, definition);
            case EDITOR_SHOPS_SLOT -> openShops(player, definition);
            case EDITOR_BACK_SLOT -> openMain(player);
            default -> {
            }
        }
    }

    /**
     * Teleports to where the instance currently stands, not where it was stored.
     */
    private void teleportToInstance(Player player, NpcInstance instance, String name) {
        Location destination = instanceRegistry.currentLocation(instance);
        player.closeInventory();
        if (destination != null && destination.getWorld() != null && player.teleport(destination)) {
            player.sendMessage(UiText.success("Teleported to " + name + "."));
        } else {
            player.sendMessage(UiText.error("Could not teleport to the NPC instance; its world may not be loaded."));
        }
    }

    private void handlePropertiesClick(InventoryClickEvent event, Player player, String key) {
        event.setCancelled(true);
        if (!isTopInventoryClick(event))
            return;
        NpcDefinition definition = definitionRepository.find(key).orElse(null);
        if (definition == null) {
            player.closeInventory();
            return;
        }
        int direction = GuiItems.cycleDirection(event.getClick());
        switch (event.getRawSlot()) {
            case PROPERTY_PUSHABLE_SLOT -> definition.setPushable(!definition.isPushable());
            case PROPERTY_HOLD_POSE_SLOT -> definition.setHoldPose(!definition.isHoldPose());
            case PROPERTY_SHOW_NAME_SLOT -> definition.setShowName(!definition.isShowName());
            case PROPERTY_LOOK_SLOT -> definition.setLookAtPlayer(!definition.isLookAtPlayer());
            case PROPERTY_PICKUP_SLOT -> definition.setItemPickup(!definition.isItemPickup());
            case PROPERTY_VEHICLES_SLOT -> definition.setAutoBoardVehicles(!definition.isAutoBoardVehicles());
            case PROPERTY_CHUNKS_SLOT -> definition.setKeepChunksLoaded(!definition.isKeepChunksLoaded());
            case PROPERTY_POSE_SLOT -> {
                if (direction == 0)
                    return;
                definition.setPose(GuiItems.step(definition.getPose(), direction));
            }
            case PROPERTY_COLOR_SLOT -> {
                if (direction == 0)
                    return;
                definition.setColor(GuiItems.step(definition.getColor(), direction));
            }
            case PROPERTY_BACK_SLOT -> {
                openEditor(player, definition);
                return;
            }
            default -> {
                return;
            }
        }
        GuiItems.click(player);
        saveRefresh(definition);
        openProperties(player, definition);
    }

    private void handleFightingClick(InventoryClickEvent event, Player player, String key) {
        event.setCancelled(true);
        if (!isTopInventoryClick(event)) {
            return;
        }
        NpcDefinition definition = definitionRepository.find(key).orElse(null);
        if (definition == null) {
            player.closeInventory();
            return;
        }
        CombatProfile combat = definition.getCombatProfile();
        int slot = event.getRawSlot();
        if (slot == FIGHTING_HEALTH_SLOT || slot == FIGHTING_ARMOR_SLOT || slot == FIGHTING_RESPAWN_SLOT
                || slot == FIGHTING_EXPERIENCE_SLOT || slot == FIGHTING_DAMAGE_SLOT) {
            if (event.getClick() == ClickType.MIDDLE) {
                requestCombatValue(player, key, slot);
                return;
            }
            int direction = NumericControl.direction(event.getClick());
            if (direction == 0)
                return;
            int step = switch (slot) {
                case FIGHTING_HEALTH_SLOT -> CombatProfile.HEALTH_STEP;
                case FIGHTING_ARMOR_SLOT -> CombatProfile.ARMOR_STEP;
                case FIGHTING_RESPAWN_SLOT -> CombatProfile.RESPAWN_STEP_SECONDS;
                case FIGHTING_DAMAGE_SLOT -> CombatProfile.ATTACK_DAMAGE_STEP;
                default -> CombatProfile.EXPERIENCE_STEP;
            };
            int current = switch (slot) {
                case FIGHTING_HEALTH_SLOT -> combat.maxHealth();
                case FIGHTING_ARMOR_SLOT -> combat.armor();
                case FIGHTING_RESPAWN_SLOT -> combat.respawnSeconds();
                case FIGHTING_DAMAGE_SLOT -> combat.attackDamage();
                default -> combat.droppedExperience();
            };
            int value = (int) Math.clamp((long) current + (long) direction * step * (event.isShiftClick() ? 5 : 1), 0,
                    combatValueMax(slot));
            setCombatValue(player, definition, slot, value);
            return;
        }
        switch (slot) {
            case FIGHTING_TARGETS_SLOT -> {
                openTargetsAndBehaviour(player, definition);
            }
            case FIGHTING_BOSS_BAR_SLOT -> {
                definition.setCombatProfile(combat.withShowBossBar(!combat.showBossBar()));
                definitionRepository.save(definition);
                GuiItems.click(player);
                openFightingEditor(player, definition);
            }
            case FIGHTING_KNOCKBACK_SLOT -> {
                definition.setCombatProfile(combat.withReceiveKnockback(!combat.receiveKnockback()));
                saveRefresh(definition);
                GuiItems.click(player);
                openFightingEditor(player, definition);
            }
            case FIGHTING_ALLIANCE_SLOT ->
                chatInputService.request(player, "Enter an alliance, or type clear to remove it:", value -> {
                    String alliance = value.equalsIgnoreCase("clear") || value.isBlank() ? null : value.trim();
                    definition.setCombatProfile(definition.getCombatProfile().withAlliance(alliance));
                    saveRefresh(definition);
                    openFightingEditor(player, definition);
                }, () -> definitionRepository.find(key).ifPresent(current -> openFightingEditor(player, current)));
            case FIGHTING_ABILITIES_SLOT -> openSpecialAttacks(player, new SpecialAttacksHolder(key, null));
            case FIGHTING_BACK_SLOT -> openEditor(player, definition);
            default -> {
            }
        }
    }

    private void requestCombatValue(Player player, String key, int slot) {
        String label = switch (slot) {
            case FIGHTING_HEALTH_SLOT -> "maximum health in HP";
            case FIGHTING_ARMOR_SLOT -> "armor points";
            case FIGHTING_RESPAWN_SLOT -> "respawn time in seconds";
            case FIGHTING_DAMAGE_SLOT -> "unarmed hit damage in HP";
            default -> "dropped experience";
        };
        int max = combatValueMax(slot);
        chatInputService.request(player, "Enter " + label + " (0 to " + max + "):", value -> {
            NpcDefinition current = definitionRepository.find(key).orElse(null);
            if (current == null) {
                player.closeInventory();
                return;
            }
            try {
                int parsed = Integer.parseInt(value.trim());
                if (parsed < 0 || parsed > max)
                    throw new NumberFormatException();
                setCombatValue(player, current, slot, parsed);
            } catch (NumberFormatException error) {
                player.sendMessage(UiText.error("Enter a whole number from 0 to " + max + "."));
                openFightingEditor(player, current);
            }
        }, () -> definitionRepository.find(key).ifPresent(current -> openFightingEditor(player, current)));
    }

    private static int combatValueMax(int slot) {
        return switch (slot) {
            case FIGHTING_HEALTH_SLOT -> CombatProfile.MAX_HEALTH;
            case FIGHTING_ARMOR_SLOT -> CombatProfile.MAX_ARMOR;
            case FIGHTING_DAMAGE_SLOT -> CombatProfile.MAX_ATTACK_DAMAGE;
            default -> Integer.MAX_VALUE;
        };
    }

    private void setCombatValue(Player player, NpcDefinition definition, int slot, int value) {
        CombatProfile current = definition.getCombatProfile();
        definition.setCombatProfile(switch (slot) {
            case FIGHTING_HEALTH_SLOT -> current.withMaxHealth(value);
            case FIGHTING_ARMOR_SLOT -> current.withArmor(value);
            case FIGHTING_RESPAWN_SLOT -> current.withRespawnSeconds(value);
            case FIGHTING_EXPERIENCE_SLOT -> current.withDroppedExperience(value);
            case FIGHTING_DAMAGE_SLOT -> current.withAttackDamage(value);
            default -> current;
        });
        // Health and armor are entity attributes, so live instances must be refreshed.
        if (slot == FIGHTING_HEALTH_SLOT || slot == FIGHTING_ARMOR_SLOT)
            saveRefresh(definition);
        else
            definitionRepository.save(definition);
        openFightingEditor(player, definition);
    }

    private void handleTargetsClick(InventoryClickEvent event, Player player, String key) {
        event.setCancelled(true);
        if (!isTopInventoryClick(event)) {
            return;
        }
        NpcDefinition definition = definitionRepository.find(key).orElse(null);
        if (definition == null) {
            player.closeInventory();
            return;
        }
        if (event.getRawSlot() == 16) {
            openSpecialAttacks(player, new SpecialAttacksHolder(key, null));
            return;
        }
        CombatProfile combat = definition.getCombatProfile();
        if (event.getRawSlot() >= 12 && event.getRawSlot() <= 15 && combat.attackReaction() != AttackReaction.HUNTING)
            return;
        int direction = GuiItems.cycleDirection(event.getClick());
        CombatProfile updated = switch (event.getRawSlot()) {
            case 10 ->
                direction == 0 ? null : combat.withAttackReaction(GuiItems.step(combat.attackReaction(), direction));
            case 12 -> combat.withTargetMobs(!combat.targetMobs());
            case 13 -> combat.withTargetAnimals(!combat.targetAnimals());
            case 14 -> combat.withTargetPlayers(!combat.targetPlayers());
            case 15 -> combat.withTargetNpcs(!combat.targetNpcs());
            default -> null;
        };
        if (updated != null) {
            definition.setCombatProfile(updated);
            definitionRepository.save(definition);
            GuiItems.click(player);
            openTargetsAndBehaviour(player, definition);
        } else if (event.getRawSlot() == 22) {
            openFightingEditor(player, definition);
        }
    }

    private void handleFightOptionsActionClick(InventoryClickEvent event, Player player,
            FightOptionsActionHolder holder) {
        event.setCancelled(true);
        if (!isTopInventoryClick(event))
            return;
        if (event.getRawSlot() == 22) {
            openFightOptionsActionParent(player, holder);
            return;
        }
        if (event.getRawSlot() == 16) {
            openSpecialAttacks(player, new SpecialAttacksHolder(null, holder));
            return;
        }
        FightOptions current = holder.options();
        if (event.getRawSlot() >= 12 && event.getRawSlot() <= 15 && current.attackReaction() != AttackReaction.HUNTING)
            return;
        int direction = GuiItems.cycleDirection(event.getClick());
        FightOptions updated = switch (event.getRawSlot()) {
            case 10 ->
                direction == 0 ? null : current.withAttackReaction(GuiItems.step(current.attackReaction(), direction));
            case 12 -> current.withMobs(!current.mobs());
            case 13 -> current.withAnimals(!current.animals());
            case 14 -> current.withPlayers(!current.players());
            case 15 -> current.withNpcs(!current.npcs());
            default -> null;
        };
        if (updated == null)
            return;
        GuiItems.click(player);
        FightOptionsActionHolder refreshed = saveFightOptionsAction(holder, updated);
        if (refreshed != null)
            openFightOptionsAction(player, refreshed);
        else
            player.closeInventory();
    }

    private FightOptionsActionHolder saveFightOptionsAction(FightOptionsActionHolder holder, FightOptions options) {
        BehaviourAction action = new BehaviourAction(BehaviourActionType.CHANGE_FIGHT_OPTIONS, options.storedValue());
        if (holder.definitionAction() != null) {
            NpcDefinition definition = definitionRepository.find(holder.definitionAction().key()).orElse(null);
            if (definition == null)
                return null;
            setAction(definition, holder.definitionAction(), action);
            return holder.withOptions(options);
        }
        if (holder.routeAction() != null) {
            RoutePoint updated = setRoutePointAction(holder.routeAction(), action);
            if (updated == null)
                return null;
            return FightOptionsActionHolder.route(new RoutePointActionPickerHolder(holder.routeAction().routeKey(),
                    updated, holder.routeAction().actionIndex()), options);
        }
        setQuestionBranchAction(holder.questionAction(), action);
        return holder.withOptions(options);
    }

    private void openFightOptionsActionParent(Player player, FightOptionsActionHolder holder) {
        if (holder.definitionAction() != null) {
            NpcDefinition definition = definitionRepository.find(holder.definitionAction().key()).orElse(null);
            if (definition == null)
                player.closeInventory();
            else
                openBehaviourHome(player, definition, holder.definitionAction());
        } else if (holder.routeAction() != null) {
            RoutePoint current = currentRoutePoint(holder.routeAction().routeKey(), holder.routeAction().point());
            if (current == null)
                player.closeInventory();
            else
                openWaypointActions(player, holder.routeAction().routeKey(), current);
        } else {
            openAfterQuestionBranchPicker(player, holder.questionAction());
        }
    }

    private void handleEquipmentClick(InventoryClickEvent event, Player player, String key) {
        if (event.getAction() == InventoryAction.MOVE_TO_OTHER_INVENTORY
                || event.getAction() == InventoryAction.COLLECT_TO_CURSOR) {
            event.setCancelled(true);
            return;
        }
        if (!isTopInventoryClick(event)) {
            return;
        }
        int slot = event.getRawSlot();
        if (slot == 53) {
            event.setCancelled(true);
            definitionRepository.find(key).ifPresent(definition -> {
                EquipmentHolder holder = (EquipmentHolder) event.getView().getTopInventory().getHolder();
                if (holder.fingerprint() != equipmentFingerprint(definition)) {
                    player.sendMessage(UiText.warning(
                            "Equipment changed while you were editing; review the current version and try again."));
                    explicitInventorySaves.add(player.getUniqueId());
                    openInventoryEditor(player, definition);
                    return;
                }
                readEquipmentEditor(event.getView().getTopInventory(), definition);
                saveRefresh(definition);
                explicitInventorySaves.add(player.getUniqueId());
                openEditor(player, definition);
            });
            return;
        }
        if (!INVENTORY_EDIT_SLOTS.contains(slot)) {
            event.setCancelled(true);
        }
    }

    private void handleInstancesClick(InventoryClickEvent event, Player player, InstancesHolder holder) {
        event.setCancelled(true);
        if (!isTopInventoryClick(event)) {
            return;
        }
        NpcDefinition definition = definitionRepository.find(holder.key()).orElse(null);
        if (definition == null) {
            player.closeInventory();
            return;
        }
        switch (event.getRawSlot()) {
            case 45 -> openInstances(player, definition, holder.page() - 1);
            case 47 -> {
                if (!instanceRegistry.findByDefinition(definition).isEmpty())
                    openConfirmation(player, definition, ConfirmationAction.DELETE_INSTANCES, holder.page());
            }
            case 49 -> openEditor(player, definition);
            case 51 -> {
                if (instanceRegistry.spawnPersistent(definition, player.getLocation()) == null) {
                    player.sendMessage(UiText.error("Could not render another variant."));
                } else {
                    player.sendMessage(UiText.success("Spawned another variant at your location."));
                }
                openInstances(player, definition, holder.page());
            }
            case 48 -> {
                int total = instanceRegistry.findByDefinition(definition).size();
                if (total == 0)
                    return;
                NpcInstanceRegistry.VariantRespawn result = instanceRegistry.respawnVariants(definition, later -> {
                    if (!player.isOnline())
                        return;
                    if (later.respawned() == later.loading())
                        player.sendMessage(UiText
                                .success("Respawned the " + later.loading() + " variant(s) whose chunks had to load."));
                    else
                        player.sendMessage(UiText.warning("Respawned " + later.respawned() + " of the "
                                + later.loading() + " variant(s) whose chunks had to load."));
                });
                if (result.loading() > 0)
                    player.sendMessage(
                            UiText.info("Respawned " + result.respawned() + " variant(s); loading the chunks of "
                                    + result.loading() + " more, which respawn once they are there."));
                else if (result.respawned() == total)
                    player.sendMessage(UiText.success("Respawned " + result.respawned() + " variant(s)."));
                else
                    player.sendMessage(
                            UiText.warning("Respawned " + result.respawned() + " of " + total + " variant(s)."));
                openInstances(player, definition, holder.page());
            }
            case 53 -> openInstances(player, definition, holder.page() + 1);
            default -> {
                // The shown order, not today's distances: variants walk around while
                // the menu is open.
                int index = holder.page() * PAGE_SIZE + event.getRawSlot();
                if (event.getRawSlot() >= PAGE_SIZE || index < 0 || index >= holder.order().size()) {
                    return;
                }
                NpcInstance instance = instanceRegistry.findById(holder.order().get(index)).orElse(null);
                if (instance == null) {
                    player.sendMessage(UiText.warning("That variant no longer exists."));
                    openInstances(player, definition, holder.page());
                    return;
                }
                switch (event.getClick()) {
                    case LEFT -> variantGuiService.open(player, definition, instance);
                    case RIGHT -> teleportToInstance(player, instance, variantName(instance));
                    case MIDDLE -> {
                        boolean loading = instanceRegistry.relocate(instance, player.getLocation(), result -> {
                            if (!player.isOnline())
                                return;
                            switch (result) {
                                case MOVED ->
                                    player.sendMessage(UiText.success("Moved the variant and its spawn point to you."));
                                case RESPAWNED -> player.sendMessage(
                                        UiText.success("The variant was dead, so it was respawned at your location."));
                                case NOT_LOADED -> player.sendMessage(
                                        UiText.error("Could not move the variant; its chunk did not load in time."));
                                case FAILED -> player.sendMessage(UiText.error("Could not move the variant."));
                            }
                            // Only refresh the list the player clicked in, not whatever they opened since.
                            if (player.getOpenInventory().getTopInventory().getHolder() == holder)
                                openInstances(player, definition, holder.page());
                        });
                        if (loading)
                            player.sendMessage(
                                    UiText.info("Loading the variant's chunk; it moves to you once it is there."));
                    }
                    case SHIFT_RIGHT -> openInstanceDeleteConfirmation(player, definition, instance, holder.page());
                    default -> {
                    }
                }
            }
        }
    }

    private void handleBehaviourClick(InventoryClickEvent event, Player player, BehaviourHolder holder) {
        event.setCancelled(true);
        if (!isTopInventoryClick(event)) {
            return;
        }
        NpcDefinition definition = definitionRepository.find(holder.key()).orElse(null);
        if (definition == null) {
            player.closeInventory();
            return;
        }
        NpcInstance variant = null;
        if (holder.variantId() != null) {
            variant = instanceRegistry.findById(holder.variantId()).orElse(null);
            if (variant == null) {
                player.sendMessage(UiText.warning("That variant no longer exists."));
                openInstances(player, definition, 0);
                return;
            }
        }
        NpcInstance currentVariant = variant;
        Runnable reopen = () -> openBehaviours(player, definition, currentVariant, holder.page());
        int slot = event.getRawSlot();
        if (slot == 45) {
            openBehaviours(player, definition, variant, holder.page() - 1);
            return;
        }
        if (slot == 49) {
            if (variant == null)
                openEditor(player, definition);
            else
                variantGuiService.open(player, definition, variant);
            return;
        }
        if (slot == 53) {
            openBehaviours(player, definition, variant, holder.page() + 1);
            return;
        }
        int row = slot / 9;
        int column = slot % 9 - 2;
        int eventIndex = holder.page() * 5 + row;
        if (row >= 5 || eventIndex >= MANUAL_BEHAVIOUR_EVENTS.size()) {
            return;
        }
        BehaviourEvent behaviourEvent = MANUAL_BEHAVIOUR_EVENTS.get(eventIndex);
        ActionLaneRef lane = variant == null ? null : ActionLaneRef.variant(variant.getId(), behaviourEvent);
        List<BehaviourAction> actions = actionsFor(definition, behaviourEvent, lane);
        if (slot % 9 == 0 && handleBehaviourClipboardClick(event, player, actions, pasted -> {
            storeActions(definition, behaviourEvent, lane, pasted);
            reopen.run();
        })) {
            return;
        } else if (slot % 9 == 0 && variant != null) {
            if (event.isRightClick() && variant.hasBehaviourOverride(behaviourEvent)) {
                variant.setBehaviourOverride(behaviourEvent, null);
                instanceRegistry.save(variant);
                GuiItems.click(player);
                player.sendMessage(UiText
                        .info("This variant uses the preset's " + behaviourEvent.displayName() + " actions again."));
            } else if (event.isLeftClick() && !variant.hasBehaviourOverride(behaviourEvent)) {
                storeActions(definition, behaviourEvent, lane, actions);
                GuiItems.click(player);
                player.sendMessage(UiText.success("This variant now has its own " + behaviourEvent.displayName()
                        + " actions, starting as a copy of the preset's."));
            }
            reopen.run();
        } else if (slot % 9 == 1 || (column >= actions.size() && column < 7)) {
            // "Add Action" button in column 1, or any empty slot in the row — always
            // appends at the end
            if (actions.size() < MAX_ROW_ACTIONS)
                openActionPicker(player, definition, behaviourEvent, lane, actions.size(), holder.page());
        } else if (column < 0 || column >= 7) {
            return;
        } else if (column < actions.size() && event.isRightClick()) {
            actions.remove(column);
            storeActions(definition, behaviourEvent, lane, actions);
            reopen.run();
        } else if (column < actions.size() && event.getClick() == ClickType.MIDDLE) {
            editActionSettings(player, definition,
                    new ActionPickerHolder(definition.getKey(), behaviourEvent, lane, column, holder.page(), true),
                    actions.get(column));
        } else if (column < actions.size() && actions.get(column).type() == BehaviourActionType.ASK_QUESTION
                && !event.isShiftClick()) {
            openQuestionEditor(player,
                    QuestionTarget.definition(definition.getKey(), behaviourEvent, lane, column, holder.page()));
        } else if (column < actions.size()) {
            openActionPicker(player, definition, behaviourEvent, lane, column, holder.page());
        }
    }

    private void handleSceneRoleClick(InventoryClickEvent event, Player player, SceneRoleHolder holder) {
        event.setCancelled(true);
        if (!isTopInventoryClick(event))
            return;
        Scene scene = sceneRepository.find(holder.sceneKey()).orElse(null);
        SceneRole role = scene == null ? null : scene.findRole(holder.roleId()).orElse(null);
        if (role == null) {
            openSceneRole(player, holder.sceneKey(), holder.roleId(), 0);
            return;
        }
        Runnable reopen = () -> openSceneRole(player, holder.sceneKey(), holder.roleId(), holder.page());
        int slot = event.getRawSlot();
        switch (slot) {
            case 45 -> {
                openSceneRole(player, holder.sceneKey(), holder.roleId(), holder.page() - 1);
                return;
            }
            case 46 -> {
                if (sceneNavigation != null)
                    sceneNavigation.choosePreset(player, scene.getKey(), role.getId());
                return;
            }
            case 49 -> {
                if (sceneNavigation != null)
                    sceneNavigation.openScript(player, scene.getKey());
                else
                    player.closeInventory();
                return;
            }
            case 53 -> {
                openSceneRole(player, holder.sceneKey(), holder.roleId(), holder.page() + 1);
                return;
            }
            default -> {
            }
        }
        List<ActionLaneRef> rows = ActionLaneRef.rows(scene, role.getId());
        int row = slot / 9;
        int rowIndex = holder.page() * 5 + row;
        if (row >= 5 || rowIndex >= rows.size())
            return;
        handleSceneRowClick(event, player, scene, role, rows.get(rowIndex), slot % 9, holder.page(), reopen);
    }

    private void handleSceneBeatClick(InventoryClickEvent event, Player player, SceneBeatHolder holder) {
        event.setCancelled(true);
        if (!isTopInventoryClick(event))
            return;
        Scene scene = sceneRepository.find(holder.sceneKey()).orElse(null);
        SceneRole role = scene == null ? null : scene.findRole(holder.roleId()).orElse(null);
        int index = scene == null ? -1 : scene.beatIndex(holder.beatId());
        if (role == null || index < 0) {
            openSceneBeat(player, holder.sceneKey(), holder.roleId(), holder.beatId());
            return;
        }
        int slot = event.getRawSlot();
        List<SceneBeat> beats = scene.getBeats();
        switch (slot) {
            case SCENE_BEAT_PREVIOUS_SLOT -> {
                if (index > 0)
                    openSceneBeat(player, scene.getKey(), role.getId(), beats.get(index - 1).getId());
                return;
            }
            case SCENE_BEAT_NEXT_SLOT -> {
                if (index + 1 < beats.size())
                    openSceneBeat(player, scene.getKey(), role.getId(), beats.get(index + 1).getId());
                return;
            }
            case SCENE_BEAT_BACK_SLOT -> {
                if (sceneNavigation != null)
                    sceneNavigation.openScript(player, scene.getKey());
                else
                    player.closeInventory();
                return;
            }
            default -> {
            }
        }
        if (slot / 9 != 1)
            return;
        handleSceneRowClick(event, player, scene, role,
                ActionLaneRef.beat(scene.getKey(), role.getId(), holder.beatId()), slot % 9, 0,
                () -> openSceneBeat(player, scene.getKey(), role.getId(), holder.beatId()));
    }

    /**
     * A click on one scene action row; {@code slotInRow} is the slot within the row
     * (0 label, 1 add, 2-8 actions).
     */
    private void handleSceneRowClick(InventoryClickEvent event, Player player, Scene scene, SceneRole role,
            ActionLaneRef lane, int slotInRow, int page, Runnable reopen) {
        List<BehaviourAction> actions = lane.actions(scene, role);
        int column = slotInRow - 2;
        if (slotInRow == 0 && handleBehaviourClipboardClick(event, player, actions, pasted -> {
            lane.store(scene, role, pasted);
            sceneRepository.save(scene);
            reopen.run();
        })) {
            return;
        }
        if (slotInRow == 0 || column >= 7)
            return;
        if (column >= 0 && column < actions.size() && event.isRightClick()) {
            List<BehaviourAction> changed = new ArrayList<>(actions);
            changed.remove(column);
            lane.store(scene, role, changed);
            sceneRepository.save(scene);
            reopen.run();
            return;
        }
        NpcDefinition preset = scenePreset(player, role);
        if (preset == null)
            return;
        if (slotInRow == 1) {
            if (actions.size() < MAX_ROW_ACTIONS)
                openActionPicker(player, preset, null, lane, actions.size(), page);
        } else if (column < actions.size() && event.getClick() == ClickType.MIDDLE) {
            editActionSettings(player, preset, new ActionPickerHolder(preset.getKey(), null, lane, column, page, true),
                    actions.get(column));
        } else if (column < actions.size() && actions.get(column).type() == BehaviourActionType.ASK_QUESTION
                && !event.isShiftClick()) {
            openQuestionEditor(player, QuestionTarget.definition(preset.getKey(), null, lane, column, page));
        } else if (column < actions.size() && actions.get(column).type() == BehaviourActionType.PLAYER_TASK
                && !event.isShiftClick() && taskEditor != null && lane.part() == ActionLaneRef.Part.BEAT) {
            openPlayerTask(player, new ActionPickerHolder(preset.getKey(), null, lane, column, page),
                    PlayerTask.fromStored(actions.get(column).value()));
        } else if (column < actions.size()) {
            openActionPicker(player, preset, null, lane, column, page);
        }
    }

    private void handleRoutePointActionsClick(InventoryClickEvent event, Player player,
            RoutePointActionsHolder holder) {
        event.setCancelled(true);
        if (!isTopInventoryClick(event)) {
            return;
        }
        RoutePoint current = currentRoutePoint(holder.routeKey(), holder.point());
        if (current == null) {
            player.closeInventory();
            player.sendMessage(UiText.error("That route point no longer exists."));
            return;
        }
        if (event.getRawSlot() == 22) {
            player.closeInventory();
            return;
        }
        int index = event.getRawSlot() - 10;
        if (index < 0 || index >= 7) {
            return;
        }
        if (index < current.actions().size() && event.isRightClick()) {
            List<BehaviourAction> actions = new ArrayList<>(current.actions());
            actions.remove(index);
            RoutePoint updated = saveRoutePointActions(holder.routeKey(), current, actions);
            if (updated != null) {
                openWaypointActions(player, holder.routeKey(), updated);
            }
        } else if (index < current.actions().size()
                && current.actions().get(index).type() == BehaviourActionType.ASK_QUESTION && !event.isShiftClick()) {
            openQuestionEditor(player, QuestionTarget.route(holder.routeKey(), current, index));
        } else if (index <= current.actions().size()) {
            openRoutePointActionPicker(player, new RoutePointActionPickerHolder(holder.routeKey(), current, index));
        }
    }

    private void handleRoutePointActionPickerClick(InventoryClickEvent event, Player player,
            RoutePointActionPickerHolder holder) {
        event.setCancelled(true);
        if (!isTopInventoryClick(event)) {
            return;
        }
        RoutePoint current = currentRoutePoint(holder.routeKey(), holder.point());
        if (current == null) {
            player.closeInventory();
            return;
        }
        if (event.getRawSlot() == ACTION_PICKER_BACK_SLOT) {
            openWaypointActions(player, holder.routeKey(), current);
            return;
        }
        if (event.getRawSlot() == ACTION_PICKER_ANIMATIONS_SLOT) {
            openRoutePointAnimationPicker(player,
                    new RoutePointActionPickerHolder(holder.routeKey(), current, holder.actionIndex()));
            return;
        }
        BehaviourActionType type = ACTION_PICKER_ACTIONS.get(event.getRawSlot());
        if (type == null || type == BehaviourActionType.PLAYER_TASK) {
            return;
        }
        RoutePointActionPickerHolder action = new RoutePointActionPickerHolder(holder.routeKey(), current,
                holder.actionIndex());
        if (type == BehaviourActionType.ASK_QUESTION) {
            requestRouteQuestion(player, action);
        } else if (type == BehaviourActionType.AI_TRIGGER) {
            requestAiTriggerPrompt(player, current.actions(), action.actionIndex(), prompt -> {
                RoutePoint updated = setRoutePointAction(action, type, prompt);
                if (updated != null)
                    openWaypointActions(player, action.routeKey(), updated);
            }, () -> openRoutePointActionPicker(player, action));
        } else if (type == BehaviourActionType.SET_ROUTE) {
            openRoutePointValuePicker(player, action, BehaviourValuePickerType.ROUTE, 0);
        } else if (type == BehaviourActionType.SET_WALK_SPEED) {
            openRoutePointValuePicker(player, action, BehaviourValuePickerType.WALK_SPEED, 0);
        } else if (type == BehaviourActionType.START_SCENE) {
            openRoutePointValuePicker(player, action, BehaviourValuePickerType.SCENE_START, 0);
        } else if (type == BehaviourActionType.STOP_SCENE) {
            openRoutePointValuePicker(player, action, BehaviourValuePickerType.SCENE_STOP, 0);
        } else if (type == BehaviourActionType.MOVE_TO || type == BehaviourActionType.TELEPORT_TO) {
            beginRouteWaypointSelection(player, action, type);
        } else if (type == BehaviourActionType.WAIT) {
            requestRouteWaitAction(player, action);
        } else if (type == BehaviourActionType.USE_ABILITY) {
            abilitiesGuiService.selectAbility(player, key -> {
                RoutePoint updated = setRoutePointAction(action, type, key);
                if (updated != null)
                    openWaypointActions(player, action.routeKey(), updated);
            }, p -> openRoutePointActionPicker(p, action));
        } else if (type == BehaviourActionType.CHANGE_FIGHT_OPTIONS) {
            requestRouteFightOptionsAction(player, action);
        } else if (type == BehaviourActionType.GIVE_ITEM) {
            requestRouteGiveItem(player, current, action);
        } else if (type == BehaviourActionType.OPEN_SHOP) {
            shopGuiService.selectShop(player, key -> {
                RoutePoint updated = setRoutePointAction(action, type, key);
                if (updated != null)
                    openWaypointActions(player, action.routeKey(), updated);
            }, p -> openRoutePointActionPicker(p, action));
        } else if (!type.requiresValue()) {
            RoutePoint updated = setRoutePointAction(action, type, null);
            if (updated != null) {
                openWaypointActions(player, holder.routeKey(), updated);
            }
        } else {
            String prompt = valuePrompt(type);
            chatInputService.request(player, prompt, value -> {
                RoutePoint updated = setRoutePointAction(action, type, value);
                if (updated != null) {
                    openWaypointActions(player, action.routeKey(), updated);
                }
            }, () -> openRoutePointActionPicker(player, action));
        }
    }

    private void handleRoutePointAnimationPickerClick(InventoryClickEvent event, Player player,
            RoutePointAnimationPickerHolder holder) {
        event.setCancelled(true);
        if (!isTopInventoryClick(event)) {
            return;
        }
        RoutePoint current = currentRoutePoint(holder.routeKey(), holder.point());
        if (current == null) {
            player.closeInventory();
            return;
        }
        RoutePointActionPickerHolder action = new RoutePointActionPickerHolder(holder.routeKey(), current,
                holder.actionIndex());
        if (event.getRawSlot() == 22) {
            openRoutePointActionPicker(player, action);
            return;
        }
        int index = event.getRawSlot() - 9;
        if (index < 0 || index >= ANIMATION_ACTIONS.size()) {
            return;
        }
        RoutePoint updated = setRoutePointAction(action, ANIMATION_ACTIONS.get(index), null);
        if (updated != null) {
            openWaypointActions(player, holder.routeKey(), updated);
        }
    }

    private void handleRoutePointValuePickerClick(InventoryClickEvent event, Player player,
            RoutePointValuePickerHolder holder) {
        event.setCancelled(true);
        if (!isTopInventoryClick(event)) {
            return;
        }
        RoutePoint current = currentRoutePoint(holder.routeKey(), holder.point());
        if (current == null) {
            player.closeInventory();
            return;
        }
        RoutePointActionPickerHolder action = new RoutePointActionPickerHolder(holder.routeKey(), current,
                holder.actionIndex());
        int slot = event.getRawSlot();
        if (slot == 45) {
            openRoutePointValuePicker(player, action, holder.pickerType(), holder.folder(), holder.page() - 1);
            return;
        }
        if (slot == 49) {
            if (!RouteBrowserModel.zoneGroup(holder.folder()).isEmpty()) {
                openRoutePointValuePicker(player, action, holder.pickerType(),
                        RouteBrowserModel.pickerParent(holder.folder()), 0);
                return;
            }
            openRoutePointActionPicker(player, action);
            return;
        }
        if (slot == 53) {
            openRoutePointValuePicker(player, action, holder.pickerType(), holder.folder(), holder.page() + 1);
            return;
        }
        if ((slot == 51 || slot == RouteGuiService.CREATE_ZONE_SLOT)
                && holder.pickerType() == BehaviourValuePickerType.ROUTE) {
            routeCreator.create(player, routeOwner(action.routeKey()), slot == RouteGuiService.CREATE_ZONE_SLOT,
                    RouteBrowserModel.zoneGroup(holder.folder()), route -> {
                        RoutePoint updated = setRoutePointAction(action, BehaviourActionType.SET_ROUTE, route.getKey());
                        if (updated != null)
                            player.sendMessage(
                                    UiText.success("Created and selected '" + route.getDisplayName() + "'."));
                    }, null);
            return;
        }
        if (slot == 51 && holder.pickerType() == BehaviourValuePickerType.SCENE_START && sceneNavigation != null) {
            sceneNavigation.createScene(player, scene -> {
                RoutePoint updated = setRoutePointAction(action, BehaviourActionType.START_SCENE, scene.getKey());
                if (updated != null) {
                    player.sendMessage(UiText.success("Created and selected '" + scene.getDisplayName() + "'."));
                    openWaypointActions(player, holder.routeKey(), updated);
                }
            }, () -> openRoutePointValuePicker(player, action, holder.pickerType(), holder.folder(), holder.page()));
            return;
        }
        List<BehaviourPickerOption> options = pickerOptions(holder.pickerType(), holder.folder(),
                routeOwner(holder.routeKey()));
        int index = holder.page() * PAGE_SIZE + slot;
        if (slot >= PAGE_SIZE || index < 0 || index >= options.size()) {
            return;
        }
        BehaviourPickerOption option = options.get(index);
        if (option.folder()) {
            openRoutePointValuePicker(player, action, holder.pickerType(), option.value(), 0);
            return;
        }
        if (holder.pickerType() == BehaviourValuePickerType.ROUTE && event.isRightClick()) {
            routeRepository.find(option.value()).ifPresent(route -> routeEditor.edit(player, route, null));
            return;
        }
        RoutePoint updated = setRoutePointAction(action, holder.pickerType().actionType(), option.value());
        if (updated != null) {
            player.sendMessage(UiText.success("Selected '" + option.label() + "'."));
            openWaypointActions(player, holder.routeKey(), updated);
        }
    }

    private void requestRouteWaitAction(Player player, RoutePointActionPickerHolder holder) {
        chatInputService.request(player, "Enter the number of seconds to wait (decimals are allowed):", value -> {
            String normalized = normalizeWaitSeconds(value);
            if (normalized == null) {
                player.sendMessage(UiText.error("Enter a positive number of seconds, for example 5 or 1.5."));
                requestRouteWaitAction(player, holder);
                return;
            }
            RoutePoint updated = setRoutePointAction(holder, BehaviourActionType.WAIT, normalized);
            if (updated != null) {
                openWaypointActions(player, holder.routeKey(), updated);
            }
        }, () -> openRoutePointActionPicker(player, holder));
    }

    private RoutePoint setRoutePointAction(RoutePointActionPickerHolder holder, BehaviourActionType type,
            String value) {
        return setRoutePointAction(holder, new BehaviourAction(type, value));
    }

    private RoutePoint setRoutePointAction(RoutePointActionPickerHolder holder, BehaviourAction action) {
        RoutePoint current = currentRoutePoint(holder.routeKey(), holder.point());
        if (current == null) {
            return null;
        }
        List<BehaviourAction> actions = new ArrayList<>(current.actions());
        if (holder.actionIndex() < actions.size()) {
            actions.set(holder.actionIndex(), action);
        } else if (actions.size() < 7) {
            actions.add(action);
        }
        return saveRoutePointActions(holder.routeKey(), current, actions);
    }

    private RoutePoint saveRoutePointActions(String routeKey, RoutePoint current, List<BehaviourAction> actions) {
        NpcRoute route = routeRepository.find(routeKey).orElse(null);
        RoutePoint latest = route == null ? null : route.findPoint(current).orElse(null);
        if (latest == null) {
            return null;
        }
        RoutePoint updated = latest.withActions(actions);
        if (!route.replacePoint(latest, updated)) {
            return null;
        }
        routeRepository.save(route);
        return updated;
    }

    private RoutePoint currentRoutePoint(String routeKey, RoutePoint point) {
        return routeRepository.find(routeKey).flatMap(route -> route.findPoint(point)).orElse(null);
    }

    private void handleActionPickerClick(InventoryClickEvent event, Player player, ActionPickerHolder holder) {
        event.setCancelled(true);
        if (!isTopInventoryClick(event)) {
            return;
        }
        NpcDefinition definition = definitionRepository.find(holder.key()).orElse(null);
        if (definition == null) {
            player.closeInventory();
            return;
        }
        if (event.getRawSlot() == ACTION_PICKER_BACK_SLOT) {
            openBehaviourHome(player, definition, holder);
            return;
        }
        if (event.getRawSlot() == ACTION_PICKER_ANIMATIONS_SLOT) {
            openAnimationPicker(player, holder);
            return;
        }
        BehaviourActionType type = ACTION_PICKER_ACTIONS.get(event.getRawSlot());
        if (type == null) {
            return;
        }
        chooseActionValue(player, definition, holder, type);
    }

    /**
     * Asks for the setting of a {@code type} action and stores it at the holder's
     * slot. Editors start from the setting already there when the slot holds the
     * same type.
     */
    private void chooseActionValue(Player player, NpcDefinition definition, ActionPickerHolder holder,
            BehaviourActionType type) {
        if (type == BehaviourActionType.PLAYER_TASK) {
            if (holder.lane() != null && holder.lane().part() == ActionLaneRef.Part.BEAT && taskEditor != null)
                requestPlayerTask(player, definition, holder);
            return;
        }
        if (type == BehaviourActionType.ASK_QUESTION) {
            requestQuestion(player, definition, holder);
        } else if (type == BehaviourActionType.AI_TRIGGER) {
            List<BehaviourAction> actions = actionsFor(definition, holder.event(), holder.lane());
            requestAiTriggerPrompt(player, actions, holder.actionIndex(), prompt -> {
                NpcDefinition current = definitionRepository.find(holder.key()).orElse(null);
                if (current == null)
                    return;
                setAction(current, holder, type, prompt);
                openBehaviourHome(player, current, holder);
            }, () -> reopenActionPicker(player, holder));
        } else if (type == BehaviourActionType.SET_ROUTE) {
            openBehaviourValuePicker(player, definition, holder, BehaviourValuePickerType.ROUTE, 0);
        } else if (type == BehaviourActionType.START_COMBAT && holder.lane() != null && !holder.lane().isVariant()) {
            openBehaviourValuePicker(player, definition, holder, BehaviourValuePickerType.COMBAT_TARGET, 0);
        } else if (type == BehaviourActionType.SET_WALK_SPEED) {
            openBehaviourValuePicker(player, definition, holder, BehaviourValuePickerType.WALK_SPEED, 0);
        } else if (type == BehaviourActionType.START_SCENE) {
            openBehaviourValuePicker(player, definition, holder, BehaviourValuePickerType.SCENE_START, 0);
        } else if (type == BehaviourActionType.STOP_SCENE) {
            openBehaviourValuePicker(player, definition, holder, BehaviourValuePickerType.SCENE_STOP, 0);
        } else if (type == BehaviourActionType.MOVE_TO || type == BehaviourActionType.TELEPORT_TO) {
            beginWaypointSelection(player, holder, type);
        } else if (type == BehaviourActionType.WAIT) {
            requestWaitAction(player, definition, holder);
        } else if (type == BehaviourActionType.USE_ABILITY) {
            abilitiesGuiService.selectAbility(player,
                    key -> definitionRepository.find(holder.key()).ifPresent(current -> {
                        setAction(current, holder, type, key);
                        openBehaviourHome(player, current, holder);
                    }), p -> reopenActionPicker(p, holder));
        } else if (type == BehaviourActionType.CHANGE_FIGHT_OPTIONS) {
            requestFightOptionsAction(player, definition, holder);
        } else if (type == BehaviourActionType.GIVE_ITEM) {
            requestGiveItem(player, definition, holder);
        } else if (type == BehaviourActionType.OPEN_SHOP) {
            shopGuiService.selectShop(player, key -> definitionRepository.find(holder.key()).ifPresent(current -> {
                setAction(current, holder, type, key);
                openBehaviourHome(player, current, holder);
            }), p -> reopenActionPicker(p, holder));
        } else if (!type.requiresValue()) {
            setAction(definition, holder, type, null);
            openBehaviourHome(player, definition, holder);
        } else {
            String prompt = valuePrompt(type);
            chatInputService.request(player, prompt, value -> {
                setAction(definition, holder, type, value);
                openBehaviourHome(player, definition, holder);
            }, () -> reopenActionPicker(player, holder));
        }
    }

    /**
     * Back out of choosing an action's setting: to the action picker, or to the row
     * when the setting was edited in place.
     */
    private void reopenActionPicker(Player player, ActionPickerHolder holder) {
        definitionRepository.find(holder.key()).ifPresentOrElse(current -> {
            if (holder.inPlace())
                openBehaviourHome(player, current, holder);
            else
                openActionPicker(player, current, holder.event(), holder.lane(), holder.actionIndex(), holder.page());
        }, () -> openMain(player));
    }

    private void requestWaitAction(Player player, NpcDefinition definition, ActionPickerHolder holder) {
        chatInputService.request(player, "Enter the number of seconds to wait (decimals are allowed):", value -> {
            String normalized = normalizeWaitSeconds(value);
            if (normalized == null) {
                player.sendMessage(UiText.error("Enter a positive number of seconds, for example 5 or 1.5."));
                requestWaitAction(player, definition, holder);
                return;
            }
            setAction(definition, holder, BehaviourActionType.WAIT, normalized);
            openBehaviourHome(player, definition, holder);
        }, () -> reopenActionPicker(player, holder));
    }

    private void requestQuestion(Player player, NpcDefinition definition, ActionPickerHolder holder) {
        chatInputService.request(player, "Enter the question shown to the player:", prompt -> {
            BehaviourAction action = BehaviourAction.ask(NpcQuestion.create(prompt));
            setAction(definition, holder, action);
            openQuestionEditor(player, QuestionTarget.definition(definition.getKey(), holder.event(), holder.lane(),
                    holder.actionIndex(), holder.page()));
        }, () -> reopenActionPicker(player, holder));
    }

    private void requestRouteQuestion(Player player, RoutePointActionPickerHolder holder) {
        chatInputService.request(player, "Enter the question shown to the player:", prompt -> {
            RoutePoint updated = setRoutePointAction(holder, BehaviourAction.ask(NpcQuestion.create(prompt)));
            if (updated != null)
                openQuestionEditor(player, QuestionTarget.route(holder.routeKey(), updated, holder.actionIndex()));
        }, () -> openRoutePointActionPicker(player, holder));
    }

    private void requestAiTriggerPrompt(Player player, List<BehaviourAction> actions, int index,
            Consumer<String> onSave, Runnable onCancel) {
        String initial = index < actions.size() && actions.get(index).type() == BehaviourActionType.AI_TRIGGER
                && actions.get(index).value() != null ? actions.get(index).value() : "";
        showTextDialog(player, "AI Trigger Prompt",
                "Optional guidance for this AI trigger. Leave empty to use the event context.", "Prompt", initial,
                AI_TRIGGER_PROMPT_MAX_LENGTH, true, onSave, onCancel);
    }

    /**
     * A dialog with one text box that starts with {@code initial}. Save hands the
     * text to {@code onSave}; Cancel runs {@code onCancel}. Longer stored text than
     * {@code maxLength} still fits, so editing never cuts it off.
     */
    private void showTextDialog(Player player, String title, String body, String label, String initial,
            int maxLength, boolean multiline, Consumer<String> onSave, Runnable onCancel) {
        int limit = Math.max(maxLength, initial.length());
        ActionButton save = ActionButton.builder(Component.text("Save", NamedTextColor.GREEN))
                .action(DialogAction.customClick((view, audience) -> {
                    if (!(audience instanceof Player submitting)
                            || !submitting.getUniqueId().equals(player.getUniqueId()))
                        return;
                    String text = view.getText(TEXT_DIALOG_INPUT);
                    if (text == null || text.length() > limit)
                        return;
                    Bukkit.getScheduler().runTask(plugin, () -> {
                        if (submitting.isOnline() && submitting.hasPermission("blockfolk.admin"))
                            onSave.accept(text);
                    });
                }, ClickCallback.Options.builder().uses(1).build())).build();
        ActionButton.Builder cancelBuilder = ActionButton.builder(Component.text("Cancel", NamedTextColor.RED));
        if (onCancel != null)
            cancelBuilder = cancelBuilder.action(DialogAction.customClick((view, audience) -> {
                if (audience instanceof Player cancelling && cancelling.getUniqueId().equals(player.getUniqueId()))
                    Bukkit.getScheduler().runTask(plugin, () -> {
                        if (cancelling.isOnline())
                            onCancel.run();
                    });
            }, ClickCallback.Options.builder().uses(1).build()));
        TextDialogInput.Builder input = DialogInput.text(TEXT_DIALOG_INPUT, Component.text(label)).width(400)
                .initial(initial).maxLength(limit);
        if (multiline)
            input = input.multiline(TextDialogInput.MultilineOptions.create(null, 160));
        TextDialogInput textBox = input.build();
        ActionButton cancel = cancelBuilder.build();
        Dialog dialog = Dialog.create(builder -> builder.empty()
                .base(DialogBase.builder(Component.text(title)).canCloseWithEscape(true)
                        .afterAction(DialogBase.DialogAfterAction.CLOSE)
                        .body(List.of(DialogBody.plainMessage(Component.text(body)))).inputs(List.of(textBox)).build())
                .type(DialogType.confirmation(save, cancel)));
        player.closeInventory();
        player.showDialog(dialog);
    }

    /**
     * Whether a middle-click can change the action's settings without replacing
     * it. Start Combat only has a target inside a scene's own rows.
     */
    private static boolean hasEditableSettings(BehaviourActionType type, boolean sceneRow) {
        return switch (type) {
            case ASK_QUESTION, AI_TRIGGER -> true;
            case START_COMBAT -> sceneRow;
            default -> type.requiresValue();
        };
    }

    /** The middle-click hint of an action item, or null when it has none. */
    private String editSettingsHint(BehaviourAction action, boolean sceneRow) {
        if (!hasEditableSettings(action.type(), sceneRow))
            return null;
        return switch (action.type()) {
            // Left-click already edits these.
            case ASK_QUESTION, PLAYER_TASK -> null;
            case SEND_DIALOG, SHOW_HOLO_DIALOG -> "edit the text";
            case RUN_CONSOLE_COMMAND -> "edit the command";
            case AI_TRIGGER -> "edit the prompt";
            case WAIT -> "change the time";
            case SET_ROUTE -> setRouteTarget(action)
                    .map(route -> route.isZone() ? "edit the zone in the world" : "edit the route in the world")
                    .orElse("choose another route");
            case MOVE_TO, TELEPORT_TO -> "pick another spot";
            case SET_WALK_SPEED -> "change the speed";
            case START_COMBAT -> "change the target";
            case CHANGE_FIGHT_OPTIONS -> "edit the fight options";
            case USE_ABILITY -> "choose another ability";
            case GIVE_ITEM -> "edit what it gives";
            case OPEN_SHOP -> "choose another shop";
            case START_SCENE, STOP_SCENE -> "choose another scene";
            default -> "edit settings";
        };
    }

    /**
     * Middle-click on an action of a behaviour or scene row: changes its settings,
     * starting from the current ones, without picking the action again. Backing out
     * leaves it as it was and returns to the row. Set Route edits the chosen route
     * or zone in the world instead. Does nothing for actions without settings.
     */
    private void editActionSettings(Player player, NpcDefinition definition, ActionPickerHolder holder,
            BehaviourAction action) {
        ActionLaneRef lane = holder.lane();
        boolean sceneRow = lane != null && !lane.isVariant();
        BehaviourActionType type = action.type();
        if (!hasEditableSettings(type, sceneRow))
            return;
        switch (type) {
            case ASK_QUESTION -> openQuestionEditor(player, QuestionTarget.definition(holder.key(), holder.event(),
                    lane, holder.actionIndex(), holder.page()));
            case SET_ROUTE -> {
                NpcRoute route = setRouteTarget(action).orElse(null);
                if (route != null) {
                    player.closeInventory();
                    routeEditor.edit(player, route, p -> reopenActionPicker(p, holder));
                } else {
                    player.sendMessage(UiText.warning("That route no longer exists. Choose another one."));
                    openBehaviourValuePicker(player, definition, holder, BehaviourValuePickerType.ROUTE, 0);
                }
            }
            case SEND_DIALOG, SHOW_HOLO_DIALOG, RUN_CONSOLE_COMMAND -> editTextAction(player, holder, action);
            case WAIT -> editWaitAction(player, holder, action.value());
            default -> chooseActionValue(player, definition, holder, type);
        }
    }

    /** The route or zone a Set Route walks, if it still exists. */
    private java.util.Optional<NpcRoute> setRouteTarget(BehaviourAction action) {
        return action.value() == null ? java.util.Optional.empty() : routeRepository.find(action.value());
    }

    /** Edits a dialog line or command in a text box that starts with it. */
    private void editTextAction(Player player, ActionPickerHolder holder, BehaviourAction action) {
        String initial = action.value() == null ? "" : action.value();
        showTextDialog(player, action.type().displayName(), valuePrompt(action.type()),
                action.type() == BehaviourActionType.RUN_CONSOLE_COMMAND ? "Command" : "Text", initial,
                TEXT_ACTION_MAX_LENGTH, false, text -> {
                    NpcDefinition current = definitionRepository.find(holder.key()).orElse(null);
                    if (current == null)
                        return;
                    if (text.isBlank()) {
                        player.sendMessage(UiText.error("Enter some text, or remove the action with a right-click."));
                        editTextAction(player, holder, action);
                        return;
                    }
                    setAction(current, holder, action.type(), text);
                    openBehaviourHome(player, current, holder);
                }, () -> reopenActionPicker(player, holder));
    }

    /** Edits a Wait's seconds in a text box that starts with them. */
    private void editWaitAction(Player player, ActionPickerHolder holder, String seconds) {
        showTextDialog(player, "Wait", "How many seconds to wait. Decimals are allowed, for example 1.5.", "Seconds",
                seconds == null ? "" : seconds, 32, false, text -> {
                    NpcDefinition current = definitionRepository.find(holder.key()).orElse(null);
                    if (current == null)
                        return;
                    String normalized = normalizeWaitSeconds(text);
                    if (normalized == null) {
                        player.sendMessage(UiText.error("Enter a positive number of seconds, for example 5 or 1.5."));
                        editWaitAction(player, holder, text);
                        return;
                    }
                    setAction(current, holder, BehaviourActionType.WAIT, normalized);
                    openBehaviourHome(player, current, holder);
                }, () -> reopenActionPicker(player, holder));
    }

    /** A Wait's stored seconds, or null when {@code value} is not a usable time. */
    private static String normalizeWaitSeconds(String value) {
        try {
            double seconds = Double.parseDouble(value.trim());
            if (!Double.isFinite(seconds) || seconds <= 0.0 || seconds > Long.MAX_VALUE / 20.0)
                return null;
            return Double.toString(seconds);
        } catch (NullPointerException | NumberFormatException exception) {
            return null;
        }
    }

    /**
     * Adds or replaces a Player Task in a scene beat and opens its editor; every
     * change there is saved at once, like Change Fight Options.
     */
    private void requestPlayerTask(Player player, NpcDefinition definition, ActionPickerHolder holder) {
        List<BehaviourAction> actions = actionsFor(definition, holder.event(), holder.lane());
        PlayerTask task = holder.actionIndex() < actions.size()
                && actions.get(holder.actionIndex()).type() == BehaviourActionType.PLAYER_TASK
                        ? PlayerTask.fromStored(actions.get(holder.actionIndex()).value())
                        : PlayerTask.defaults();
        if (!holder.inPlace())
            setAction(definition, holder, BehaviourActionType.PLAYER_TASK, task.storedValue());
        openPlayerTask(player, holder, task);
    }

    private void openPlayerTask(Player player, ActionPickerHolder holder, PlayerTask task) {
        taskEditor.edit(player, task, holder.lane().sceneKey(), holder.lane().roleId(),
                updated -> definitionRepository.find(holder.key()).ifPresent(
                        current -> setAction(current, holder, BehaviourActionType.PLAYER_TASK, updated.storedValue())),
                p -> definitionRepository.find(holder.key())
                        .ifPresentOrElse(current -> openBehaviourHome(p, current, holder), p::closeInventory));
    }

    private void requestFightOptionsAction(Player player, NpcDefinition definition, ActionPickerHolder holder) {
        List<BehaviourAction> actions = actionsFor(definition, holder.event(), holder.lane());
        FightOptions options = fightOptionsForAction(actions, holder.actionIndex(),
                FightOptions.from(definition.getCombatProfile()));
        // Editing in place: the action is already there, and saving it unchanged
        // would give a variant its own row just for looking.
        if (!holder.inPlace())
            setAction(definition, holder, BehaviourActionType.CHANGE_FIGHT_OPTIONS, options.storedValue());
        openFightOptionsAction(player, FightOptionsActionHolder.definition(holder, options));
    }

    private void requestRouteFightOptionsAction(Player player, RoutePointActionPickerHolder holder) {
        RoutePoint current = currentRoutePoint(holder.routeKey(), holder.point());
        if (current == null) {
            player.closeInventory();
            return;
        }
        FightOptions defaults = new FightOptions(AttackReaction.IGNORE, false, false, false, false);
        FightOptions options = fightOptionsForAction(current.actions(), holder.actionIndex(), defaults);
        RoutePoint updated = setRoutePointAction(holder, BehaviourActionType.CHANGE_FIGHT_OPTIONS,
                options.storedValue());
        if (updated != null) {
            RoutePointActionPickerHolder action = new RoutePointActionPickerHolder(holder.routeKey(), updated,
                    holder.actionIndex());
            openFightOptionsAction(player, FightOptionsActionHolder.route(action, options));
        }
    }

    /**
     * The Give Item at {@code index}, or a new one when another action is there.
     */
    private static GiveItem giveItemForAction(List<BehaviourAction> actions, int index) {
        if (index < 0 || index >= actions.size() || actions.get(index).type() != BehaviourActionType.GIVE_ITEM)
            return GiveItem.defaults();
        return GiveItem.fromStored(actions.get(index).value());
    }

    private void requestGiveItem(Player player, NpcDefinition definition, ActionPickerHolder holder) {
        GiveItem give = giveItemForAction(actionsFor(definition, holder.event(), holder.lane()), holder.actionIndex());
        if (!holder.inPlace())
            setAction(definition, holder, BehaviourActionType.GIVE_ITEM, give.storedValue());
        ActionLaneRef lane = holder.lane();
        giveItemEditor.edit(player, give, lane == null ? null : lane.sceneKey(), lane == null ? null : lane.roleId(),
                updated -> definitionRepository.find(holder.key()).ifPresent(
                        current -> setAction(current, holder, BehaviourActionType.GIVE_ITEM, updated.storedValue())),
                p -> definitionRepository.find(holder.key())
                        .ifPresentOrElse(current -> openBehaviourHome(p, current, holder), p::closeInventory));
    }

    private void requestRouteGiveItem(Player player, RoutePoint current, RoutePointActionPickerHolder holder) {
        GiveItem give = giveItemForAction(current.actions(), holder.actionIndex());
        RoutePoint saved = setRoutePointAction(holder, BehaviourActionType.GIVE_ITEM, give.storedValue());
        if (saved == null)
            return;
        // Each save changes the point's actions, so later saves look it up anew.
        RoutePointActionPickerHolder[] latest = {
                new RoutePointActionPickerHolder(holder.routeKey(), saved, holder.actionIndex())};
        giveItemEditor.edit(player, give, null, null, updated -> {
            RoutePoint point = setRoutePointAction(latest[0], BehaviourActionType.GIVE_ITEM, updated.storedValue());
            if (point != null)
                latest[0] = new RoutePointActionPickerHolder(holder.routeKey(), point, holder.actionIndex());
        }, p -> {
            RoutePoint point = currentRoutePoint(latest[0].routeKey(), latest[0].point());
            if (point == null)
                p.closeInventory();
            else
                openWaypointActions(p, latest[0].routeKey(), point);
        });
    }

    private void requestQuestionGiveItem(Player player, QuestionBranchPickerHolder holder) {
        BehaviourAction question = questionAction(holder.target());
        if (question == null)
            return;
        GiveItem give = giveItemForAction(questionBranch(question.question(), holder.optionIndex()),
                holder.actionIndex());
        setQuestionBranchAction(holder, new BehaviourAction(BehaviourActionType.GIVE_ITEM, give.storedValue()));
        ActionLaneRef lane = holder.target().lane();
        giveItemEditor.edit(player, give, lane == null ? null : lane.sceneKey(), lane == null ? null : lane.roleId(),
                updated -> setQuestionBranchAction(holder,
                        new BehaviourAction(BehaviourActionType.GIVE_ITEM, updated.storedValue())),
                p -> openAfterQuestionBranchPicker(p, holder));
    }

    private FightOptions fightOptionsForAction(List<BehaviourAction> actions, int index, FightOptions defaults) {
        if (index < 0 || index >= actions.size()
                || actions.get(index).type() != BehaviourActionType.CHANGE_FIGHT_OPTIONS) {
            return defaults;
        }
        return FightOptions.fromStored(actions.get(index).value());
    }

    private void beginWaypointSelection(Player player, ActionPickerHolder holder, BehaviourActionType type) {
        finishWaypointSelection(player);
        finishRouteWaypointSelection(player);
        finishQuestionWaypointSelection(player);
        UUID token = UUID.randomUUID();
        WaypointSession session = new WaypointSession(holder, type, token);
        waypointSessions.put(player.getUniqueId(), session);
        equipWaypointTool(player, session);
        player.closeInventory();
        sendWaypointPrompt(player, type, token);
    }

    private void sendWaypointPrompt(Player player, BehaviourActionType type, UUID token) {
        Component message = UiText.prompt("Right-click the block the NPC should " + (type == BehaviourActionType.MOVE_TO
                ? "walk to, or right-click a green location marker to link that global location"
                : "teleport onto") + ". ");
        if (type == BehaviourActionType.MOVE_TO) {
            Component selector = Component.text("[Select saved location]", NamedTextColor.GREEN)
                    .decorate(TextDecoration.UNDERLINED)
                    .hoverEvent(HoverEvent.showText(Component.text("Open global Locations", NamedTextColor.YELLOW)))
                    .clickEvent(ClickEvent.callback(audience -> {
                        if (!(audience instanceof Player clicked)
                                || !clicked.getUniqueId().equals(player.getUniqueId()))
                            return;
                        Bukkit.getScheduler().runTask(plugin, () -> openSavedLocationPicker(clicked, token, 0));
                    }));
            message = message.append(selector).append(Component.space());
        }
        player.sendMessage(message.append(Component.text("Drop the compass to cancel.", NamedTextColor.YELLOW)));
    }

    private ItemStack createWaypointTool(WaypointToolSession session) {
        ItemStack tool = new ItemStack(Material.RECOVERY_COMPASS);
        ItemMeta meta = tool.getItemMeta();
        meta.displayName(LegacyText.component(LegacyText.AQUA + session.type().displayName() + " Waypoint Selector"));
        meta.lore(LegacyText.components(List.of(LegacyText.YELLOW + "Right-click a block to select it",
                LegacyText.GRAY + "The NPC will stand on top of that block",
                LegacyText.RED + "Drop this compass to cancel")));
        meta.setEnchantmentGlintOverride(true);
        meta.addItemFlags(ItemFlag.HIDE_ENCHANTS);
        meta.getPersistentDataContainer().set(waypointActionKey, PersistentDataType.STRING, session.type().name());
        meta.getPersistentDataContainer().set(waypointTokenKey, PersistentDataType.STRING, session.token().toString());
        tool.setItemMeta(meta);
        return tool;
    }

    @EventHandler
    public void onWaypointClick(PlayerInteractEvent event) {
        if (event.getHand() != EquipmentSlot.HAND || event.getAction() != Action.RIGHT_CLICK_BLOCK
                || event.getClickedBlock() == null) {
            return;
        }
        Player player = event.getPlayer();
        WaypointSession session = validWaypointSession(player, event.getItem());
        if (session == null) {
            RouteActionWaypointSession routeSession = validRouteWaypointSession(player, event.getItem());
            if (routeSession == null) {
                QuestionWaypointSession questionSession = validQuestionWaypointSession(player, event.getItem());
                if (questionSession != null) {
                    event.setCancelled(true);
                    WaypointTarget target = waypointTarget(questionSession.type(), event.getClickedBlock());
                    finishQuestionWaypointSelection(player);
                    setQuestionBranchAction(questionSession.action(),
                            new BehaviourAction(questionSession.type(), target.value()));
                    player.sendMessage(
                            UiText.success(questionSession.type().displayName() + " set to " + target.display() + "."));
                    openAfterQuestionBranchPicker(player, questionSession.action());
                }
                return;
            }
            event.setCancelled(true);
            WaypointTarget target = waypointTarget(routeSession.type(), event.getClickedBlock());
            finishRouteWaypointSelection(player);
            RoutePoint updated = setRoutePointAction(routeSession.action(), routeSession.type(), target.value());
            if (updated == null) {
                player.sendMessage(UiText.error("That route point no longer exists."));
                return;
            }
            player.sendMessage(UiText.success(routeSession.type().displayName() + " set to " + target.display() + "."));
            openWaypointActions(player, routeSession.action().routeKey(), updated);
            return;
        }
        event.setCancelled(true);
        NpcDefinition definition = definitionRepository.find(session.action().key()).orElse(null);
        WaypointTarget target = waypointTarget(session.type(), event.getClickedBlock());
        finishWaypointSelection(player);
        if (definition == null) {
            player.sendMessage(UiText.error("That NPC preset no longer exists."));
            return;
        }
        setAction(definition, session.action(), session.type(), target.value());
        player.sendMessage(UiText.success(session.type().displayName() + " set to " + target.display() + "."));
        openBehaviourHome(player, definition, session.action());
    }

    /**
     * Resolves a right-clicked block into a waypoint value. For Move To, clicking a
     * global location marker links the action to that location; any other block
     * stores its coordinates.
     */
    private WaypointTarget waypointTarget(BehaviourActionType type, Block block) {
        if (type == BehaviourActionType.MOVE_TO) {
            NamedLocation named = locationRepository.findAt(block).orElse(null);
            if (named != null)
                return new WaypointTarget(LocationLink.serialize(named.key()),
                        "global location '" + named.displayName() + "'");
        }
        ActionLocation location = ActionLocation.above(block);
        return new WaypointTarget(location.serialize(), location.display());
    }

    /** True while the player holds an active Move To waypoint compass session. */
    public boolean isSelectingMoveToWaypoint(Player player) {
        UUID playerId = player.getUniqueId();
        WaypointSession direct = waypointSessions.get(playerId);
        if (direct != null && direct.type() == BehaviourActionType.MOVE_TO)
            return true;
        RouteActionWaypointSession route = routeWaypointSessions.get(playerId);
        if (route != null && route.type() == BehaviourActionType.MOVE_TO)
            return true;
        QuestionWaypointSession question = questionWaypointSessions.get(playerId);
        return question != null && question.type() == BehaviourActionType.MOVE_TO;
    }

    private record WaypointTarget(String value, String display) {
    }

    @EventHandler
    public void onWaypointToolDrop(PlayerDropItemEvent event) {
        Player player = event.getPlayer();
        WaypointSession session = validWaypointSession(player, event.getItemDrop().getItemStack());
        if (session == null) {
            RouteActionWaypointSession routeSession = validRouteWaypointSession(player,
                    event.getItemDrop().getItemStack());
            if (routeSession == null) {
                QuestionWaypointSession questionSession = validQuestionWaypointSession(player,
                        event.getItemDrop().getItemStack());
                if (questionSession != null) {
                    event.getItemDrop().remove();
                    questionWaypointSessions.remove(player.getUniqueId());
                    player.sendMessage(UiText.warning("Waypoint selection cancelled."));
                    Bukkit.getScheduler().runTask(plugin,
                            () -> openQuestionBranchPicker(player, questionSession.action().target(),
                                    questionSession.action().optionIndex(), questionSession.action().actionIndex()));
                }
                return;
            }
            event.getItemDrop().remove();
            routeWaypointSessions.remove(player.getUniqueId());
            player.sendMessage(UiText.warning("Waypoint selection cancelled."));
            Bukkit.getScheduler().runTask(plugin, () -> {
                RoutePoint current = currentRoutePoint(routeSession.action().routeKey(), routeSession.action().point());
                if (current != null) {
                    openRoutePointActionPicker(player, new RoutePointActionPickerHolder(
                            routeSession.action().routeKey(), current, routeSession.action().actionIndex()));
                }
            });
            return;
        }
        event.getItemDrop().remove();
        waypointSessions.remove(player.getUniqueId());
        NpcDefinition definition = definitionRepository.find(session.action().key()).orElse(null);
        player.sendMessage(UiText.warning("Waypoint selection cancelled."));
        if (definition != null) {
            Bukkit.getScheduler().runTask(plugin, () -> reopenActionPicker(player, session.action()));
        }
    }

    @EventHandler
    public void onWaypointPlayerQuit(PlayerQuitEvent event) {
        finishWaypointSelection(event.getPlayer());
        finishRouteWaypointSelection(event.getPlayer());
        finishQuestionWaypointSelection(event.getPlayer());
        behaviourClipboards.remove(event.getPlayer().getUniqueId());
    }

    private boolean handleBehaviourClipboardClick(InventoryClickEvent event, Player player,
            List<BehaviourAction> rowActions, Consumer<List<BehaviourAction>> pasteAction) {
        UUID playerId = player.getUniqueId();
        if (event.getClick() == ClickType.SHIFT_LEFT) {
            behaviourClipboards.put(playerId, List.copyOf(rowActions));
            player.sendMessage(UiText.success("Copied behaviour row with " + rowActions.size() + " action(s)."));
            return true;
        }
        if (event.getClick() != ClickType.SHIFT_RIGHT) {
            return false;
        }
        List<BehaviourAction> clipboard = behaviourClipboards.get(playerId);
        if (clipboard == null) {
            player.sendMessage(UiText.warning("Copy a behaviour row first with shift-left-click."));
            return true;
        }
        pasteAction.accept(new ArrayList<>(clipboard));
        player.sendMessage(UiText.success("Pasted behaviour row with " + clipboard.size() + " action(s)."));
        return true;
    }

    private WaypointSession validWaypointSession(Player player, ItemStack item) {
        return validWaypointSession(player, item, waypointSessions);
    }

    private <T extends WaypointToolSession> T validWaypointSession(Player player, ItemStack item,
            Map<UUID, T> sessions) {
        T session = sessions.get(player.getUniqueId());
        if (session == null || item == null || item.getType() != Material.RECOVERY_COMPASS || !item.hasItemMeta()) {
            return null;
        }
        ItemMeta meta = item.getItemMeta();
        if (meta == null) {
            return null;
        }
        String type = meta.getPersistentDataContainer().get(waypointActionKey, PersistentDataType.STRING);
        String token = meta.getPersistentDataContainer().get(waypointTokenKey, PersistentDataType.STRING);
        return session.type().name().equals(type) && session.token().toString().equals(token) ? session : null;
    }

    private void finishWaypointSelection(Player player) {
        WaypointSession session = waypointSessions.remove(player.getUniqueId());
        if (session == null) {
            return;
        }
        removeWaypointTool(player, session.token());
    }

    private boolean matchesWaypointTool(ItemStack item, UUID token) {
        if (item == null || item.getType() != Material.RECOVERY_COMPASS || !item.hasItemMeta()) {
            return false;
        }
        ItemMeta meta = item.getItemMeta();
        if (meta == null) {
            return false;
        }
        return token.toString()
                .equals(meta.getPersistentDataContainer().get(waypointTokenKey, PersistentDataType.STRING));
    }

    private void beginRouteWaypointSelection(Player player, RoutePointActionPickerHolder holder,
            BehaviourActionType type) {
        finishWaypointSelection(player);
        finishRouteWaypointSelection(player);
        finishQuestionWaypointSelection(player);
        UUID token = UUID.randomUUID();
        RouteActionWaypointSession session = new RouteActionWaypointSession(holder, type, token);
        routeWaypointSessions.put(player.getUniqueId(), session);
        equipWaypointTool(player, session);
        player.closeInventory();
        sendWaypointPrompt(player, type, token);
    }

    private RouteActionWaypointSession validRouteWaypointSession(Player player, ItemStack item) {
        return validWaypointSession(player, item, routeWaypointSessions);
    }

    private void finishRouteWaypointSelection(Player player) {
        RouteActionWaypointSession session = routeWaypointSessions.remove(player.getUniqueId());
        if (session == null) {
            return;
        }
        removeWaypointTool(player, session.token());
    }

    private void beginQuestionWaypointSelection(Player player, QuestionBranchPickerHolder holder,
            BehaviourActionType type) {
        finishWaypointSelection(player);
        finishRouteWaypointSelection(player);
        finishQuestionWaypointSelection(player);
        UUID token = UUID.randomUUID();
        QuestionWaypointSession session = new QuestionWaypointSession(holder, type, token);
        questionWaypointSessions.put(player.getUniqueId(), session);
        equipWaypointTool(player, session);
        player.closeInventory();
        sendWaypointPrompt(player, type, token);
    }

    private QuestionWaypointSession validQuestionWaypointSession(Player player, ItemStack item) {
        return validWaypointSession(player, item, questionWaypointSessions);
    }

    private void finishQuestionWaypointSelection(Player player) {
        QuestionWaypointSession session = questionWaypointSessions.remove(player.getUniqueId());
        if (session != null)
            removeWaypointTool(player, session.token());
    }

    private void equipWaypointTool(Player player, WaypointToolSession session) {
        ItemStack held = player.getInventory().getItemInMainHand();
        player.getInventory().setItemInMainHand(createWaypointTool(session));
        if (!held.getType().isAir()) {
            player.getInventory().addItem(held).values()
                    .forEach(leftover -> player.getWorld().dropItemNaturally(player.getLocation(), leftover));
        }
    }

    private void removeWaypointTool(Player player, UUID token) {
        ItemStack[] contents = player.getInventory().getContents();
        for (int slot = 0; slot < contents.length; slot++) {
            if (matchesWaypointTool(contents[slot], token))
                player.getInventory().setItem(slot, null);
        }
    }

    private void openSavedLocationPicker(Player player, UUID token, int requestedPage) {
        openSavedLocationPicker(player, token, "", requestedPage);
    }

    private void openSavedLocationPicker(Player player, UUID token, String folder, int requestedPage) {
        BehaviourActionType type = waypointType(player, token);
        if (type != BehaviourActionType.MOVE_TO) {
            player.sendMessage(UiText.warning("That Move To selection is no longer active."));
            return;
        }
        List<LocationBrowserModel.Entry> entries = LocationBrowserModel.entries(locationRepository.findAll(), folder);
        int pages = Math.max(1, (entries.size() + PAGE_SIZE - 1) / PAGE_SIZE);
        int page = Math.max(0, Math.min(requestedPage, pages - 1));
        Inventory inventory = Bukkit.createInventory(new SavedLocationPickerHolder(token, folder, page), 54,
                UiText.title(folder.isEmpty() ? "Select Global Location" : "Locations: " + folder));
        int from = page * PAGE_SIZE;
        int to = Math.min(from + PAGE_SIZE, entries.size());
        for (int index = from; index < to; index++) {
            LocationBrowserModel.Entry entry = entries.get(index);
            if (entry.folder()) {
                inventory.setItem(index - from,
                        item(LocationBrowserModel.groupIcon(locationRepository, entry.path()), entry.label(),
                                List.of(LegacyText.GRAY + "" + entry.childCount() + " location(s)",
                                        GuiItems.hint("Click", "open"))));
                continue;
            }
            NamedLocation named = entry.location();
            ItemStack icon = named.icon();
            inventory.setItem(index - from,
                    item(icon == null ? new ItemStack(Material.LODESTONE) : icon, entry.label(),
                            List.of(LegacyText.GRAY + named.location().display(),
                                    GuiItems.hint("Click", "set Move To position"))));
        }
        if (entries.isEmpty()) {
            inventory.setItem(22, item(Material.BARRIER, "No Saved Locations",
                    List.of(LegacyText.GRAY + "Create locations from the Routes menu")));
        }
        if (page > 0)
            inventory.setItem(45, GuiItems.previousPage(page, pages));
        inventory.setItem(49,
                item(folder.isEmpty() ? Material.RECOVERY_COMPASS : Material.ARROW,
                        folder.isEmpty() ? "Back to Block Selection" : "Up One Group",
                        List.of(folder.isEmpty()
                                ? LegacyText.GRAY + "Keep using the compass in the world"
                                : LegacyText.GRAY + "Return to the parent location group")));
        if (page + 1 < pages)
            inventory.setItem(53, GuiItems.nextPage(page, pages));
        openInventory(player, inventory);
    }

    private BehaviourActionType waypointType(Player player, UUID token) {
        WaypointSession direct = waypointSessions.get(player.getUniqueId());
        if (direct != null && direct.token().equals(token))
            return direct.type();
        RouteActionWaypointSession route = routeWaypointSessions.get(player.getUniqueId());
        if (route != null && route.token().equals(token))
            return route.type();
        QuestionWaypointSession question = questionWaypointSessions.get(player.getUniqueId());
        return question != null && question.token().equals(token) ? question.type() : null;
    }

    private void handleSavedLocationPickerClick(InventoryClickEvent event, Player player,
            SavedLocationPickerHolder holder) {
        event.setCancelled(true);
        if (!isTopInventoryClick(event))
            return;
        if (waypointType(player, holder.token()) != BehaviourActionType.MOVE_TO) {
            player.closeInventory();
            player.sendMessage(UiText.warning("That Move To selection is no longer active."));
            return;
        }
        int slot = event.getRawSlot();
        if (slot == 45) {
            openSavedLocationPicker(player, holder.token(), holder.folder(), holder.page() - 1);
            return;
        }
        if (slot == 49) {
            if (holder.folder().isEmpty()) {
                player.closeInventory();
                sendWaypointPrompt(player, BehaviourActionType.MOVE_TO, holder.token());
            } else {
                openSavedLocationPicker(player, holder.token(), LocationBrowserModel.parent(holder.folder()), 0);
            }
            return;
        }
        if (slot == 53) {
            openSavedLocationPicker(player, holder.token(), holder.folder(), holder.page() + 1);
            return;
        }
        List<LocationBrowserModel.Entry> entries = LocationBrowserModel.entries(locationRepository.findAll(),
                holder.folder());
        int index = holder.page() * PAGE_SIZE + slot;
        if (slot < 0 || slot >= PAGE_SIZE || index < 0 || index >= entries.size())
            return;
        LocationBrowserModel.Entry entry = entries.get(index);
        if (entry.folder()) {
            openSavedLocationPicker(player, holder.token(), entry.path(), 0);
            return;
        }
        applySavedLocation(player, holder.token(), entry.location());
    }

    private void applySavedLocation(Player player, UUID token, NamedLocation named) {
        WaypointSession direct = waypointSessions.get(player.getUniqueId());
        if (direct != null && direct.token().equals(token)) {
            NpcDefinition definition = definitionRepository.find(direct.action().key()).orElse(null);
            finishWaypointSelection(player);
            if (definition == null) {
                player.sendMessage(UiText.error("That NPC preset no longer exists."));
                return;
            }
            setAction(definition, direct.action(), direct.type(), named.location().serialize());
            player.sendMessage(UiText.success("Move To set to global location '" + named.displayName() + "'."));
            openBehaviourHome(player, definition, direct.action());
            return;
        }
        RouteActionWaypointSession route = routeWaypointSessions.get(player.getUniqueId());
        if (route == null || !route.token().equals(token)) {
            QuestionWaypointSession question = questionWaypointSessions.get(player.getUniqueId());
            if (question == null || !question.token().equals(token))
                return;
            finishQuestionWaypointSelection(player);
            setQuestionBranchAction(question.action(),
                    new BehaviourAction(question.type(), named.location().serialize()));
            player.sendMessage(UiText.success("Move To set to global location '" + named.displayName() + "'."));
            openAfterQuestionBranchPicker(player, question.action());
            return;
        }
        finishRouteWaypointSelection(player);
        RoutePoint updated = setRoutePointAction(route.action(), route.type(), named.location().serialize());
        if (updated == null) {
            player.sendMessage(UiText.error("That route point no longer exists."));
            return;
        }
        player.sendMessage(UiText.success("Move To set to global location '" + named.displayName() + "'."));
        openWaypointActions(player, route.action().routeKey(), updated);
    }

    private void handleAnimationPickerClick(InventoryClickEvent event, Player player, AnimationPickerHolder holder) {
        event.setCancelled(true);
        if (!isTopInventoryClick(event)) {
            return;
        }
        NpcDefinition definition = definitionRepository.find(holder.key()).orElse(null);
        if (definition == null) {
            player.closeInventory();
            return;
        }
        ActionPickerHolder action = new ActionPickerHolder(holder.key(), holder.event(), holder.lane(),
                holder.actionIndex(), holder.page());
        if (event.getRawSlot() == 22) {
            openActionPicker(player, definition, holder.event(), holder.lane(), holder.actionIndex(), holder.page());
            return;
        }
        int animationIndex = event.getRawSlot() - 9;
        if (animationIndex < 0 || animationIndex >= ANIMATION_ACTIONS.size()) {
            return;
        }
        setAction(definition, action, ANIMATION_ACTIONS.get(animationIndex), null);
        openBehaviourHome(player, definition, action);
    }

    private void handleBehaviourValuePickerClick(InventoryClickEvent event, Player player,
            BehaviourValuePickerHolder holder) {
        event.setCancelled(true);
        if (!isTopInventoryClick(event)) {
            return;
        }
        NpcDefinition definition = definitionRepository.find(holder.key()).orElse(null);
        if (definition == null) {
            player.closeInventory();
            return;
        }
        ActionPickerHolder action = new ActionPickerHolder(holder.key(), holder.event(), holder.lane(),
                holder.actionIndex(), holder.behaviourPage(), holder.inPlace());
        int slot = event.getRawSlot();
        if (slot == 45) {
            openBehaviourValuePicker(player, definition, action, holder.pickerType(), holder.folder(),
                    holder.valuePage() - 1);
            return;
        }
        if (slot == 49) {
            if (!RouteBrowserModel.zoneGroup(holder.folder()).isEmpty()) {
                openBehaviourValuePicker(player, definition, action, holder.pickerType(),
                        RouteBrowserModel.pickerParent(holder.folder()), 0);
                return;
            }
            reopenActionPicker(player, action);
            return;
        }
        if (slot == 53) {
            openBehaviourValuePicker(player, definition, action, holder.pickerType(), holder.folder(),
                    holder.valuePage() + 1);
            return;
        }
        if ((slot == 51 || slot == RouteGuiService.CREATE_ZONE_SLOT)
                && holder.pickerType() == BehaviourValuePickerType.ROUTE) {
            routeCreator.create(player, definition.getKey(), slot == RouteGuiService.CREATE_ZONE_SLOT,
                    RouteBrowserModel.zoneGroup(holder.folder()), route -> {
                        setAction(definition, action, BehaviourActionType.SET_ROUTE, route.getKey());
                        player.sendMessage(UiText.success("Created and selected '" + route.getDisplayName() + "'."));
                    },
                    returningPlayer -> definitionRepository.find(action.key()).ifPresentOrElse(
                            current -> openBehaviourHome(returningPlayer, current, action),
                            () -> openMain(returningPlayer)));
            return;
        }
        if (slot == 51 && holder.pickerType() == BehaviourValuePickerType.SCENE_START && sceneNavigation != null) {
            sceneNavigation.createScene(player, scene -> {
                setAction(definition, action, BehaviourActionType.START_SCENE, scene.getKey());
                player.sendMessage(UiText.success("Created and selected '" + scene.getDisplayName() + "'."));
                openBehaviourHome(player, definition, action);
            }, () -> openBehaviourValuePicker(player, definition, action, holder.pickerType(), holder.folder(),
                    holder.valuePage()));
            return;
        }
        List<BehaviourPickerOption> options = pickerOptions(holder.pickerType(), holder.folder(), definition.getKey(),
                holder.lane());
        int index = holder.valuePage() * PAGE_SIZE + slot;
        if (slot >= PAGE_SIZE || index < 0 || index >= options.size()) {
            return;
        }
        BehaviourPickerOption option = options.get(index);
        if (option.folder()) {
            openBehaviourValuePicker(player, definition, action, holder.pickerType(), option.value(), 0);
            return;
        }
        if (holder.pickerType() == BehaviourValuePickerType.ROUTE && event.isRightClick()) {
            routeRepository.find(option.value()).ifPresent(route -> routeEditor.edit(player, route, null));
            return;
        }
        setAction(definition, action, holder.pickerType().actionType(), option.value());
        player.sendMessage(UiText.success("Selected '" + option.label() + "'."));
        openBehaviourHome(player, definition, action);
    }

    private void setAction(NpcDefinition definition, ActionPickerHolder holder, BehaviourActionType type,
            String value) {
        setAction(definition, holder, new BehaviourAction(type, value));
    }

    private void setAction(NpcDefinition definition, ActionPickerHolder holder, BehaviourAction action) {
        List<BehaviourAction> actions = actionsFor(definition, holder.event(), holder.lane());
        if (holder.actionIndex() < actions.size()) {
            actions.set(holder.actionIndex(), action);
        } else if (actions.size() < 7) {
            actions.add(action);
        }
        storeActions(definition, holder.event(), holder.lane(), actions);
    }

    private void openBehaviourHome(Player player, NpcDefinition definition, ActionPickerHolder holder) {
        if (holder.lane() == null)
            openBehaviours(player, definition, holder.page());
        else
            openSceneLane(player, holder.lane(), holder.page());
    }

    /** Chat prompt for actions whose value is typed in. */
    private String valuePrompt(BehaviourActionType type) {
        return switch (type) {
            case SEND_DIALOG -> "Enter the dialog line:";
            case SHOW_HOLO_DIALOG -> "Enter the hologram dialog line:";
            case RUN_CONSOLE_COMMAND -> "Enter the command without a leading slash:";
            default -> "Enter the action value:";
        };
    }

    private void openQuestionEditor(Player player, QuestionTarget target) {
        BehaviourAction action = questionAction(target);
        if (action == null) {
            openQuestionParent(player, target);
            return;
        }
        NpcQuestion question = action.question();
        Inventory inventory = Bukkit.createInventory(new QuestionEditorHolder(target), 54,
                UiText.title("Question Editor"));
        for (int row = 0; row < 5; row++) {
            boolean cancelBranch = row == NpcQuestion.MAX_OPTIONS;
            int optionIndex = row;
            List<BehaviourAction> branchActions = cancelBranch
                    ? question.cancelActions()
                    : question.options().get(optionIndex).actions();
            if (cancelBranch) {
                inventory.setItem(row * 9, item(Material.RED_DYE, "Cancel / Timeout", actionSummaryLore(
                        List.of(LegacyText.GRAY + "Runs when the player cancels or cannot answer"), branchActions)));
            } else {
                QuestionOption option = question.options().get(optionIndex);
                if (option.configured()) {
                    inventory.setItem(row * 9,
                            item(Material.LIME_DYE, option.label(),
                                    actionSummaryLore(List.of(LegacyText.GRAY + "Answer " + (optionIndex + 1),
                                            GuiItems.hint("Click", "change label"),
                                            GuiItems.danger("Shift-right-click", "clear")), branchActions)));
                } else {
                    inventory.setItem(row * 9,
                            item(Material.GRAY_DYE, "Answer " + (optionIndex + 1) + ": Not Set",
                                    List.of(LegacyText.GRAY + "This answer is not shown to players",
                                            GuiItems.hint("Click", "set its label"))));
                }
            }
            if (cancelBranch || question.options().get(optionIndex).configured()) {
                inventory.setItem(row * 9 + 1, addActionItem(branchActions.size(), NpcQuestion.MAX_BRANCH_ACTIONS));
            }
            for (int actionIndex = 0; actionIndex < branchActions.size(); actionIndex++) {
                BehaviourAction branchAction = branchActions.get(actionIndex);
                inventory.setItem(row * 9 + actionIndex + 2, actionItem(branchAction, actionIndex));
            }
        }
        inventory.setItem(46, item(Material.WRITABLE_BOOK, "Edit Prompt",
                List.of(LegacyText.WHITE + question.prompt(), GuiItems.hint("Click", "edit"))));
        inventory.setItem(49, GuiItems.back("the action list"));
        openInventory(player, inventory);
    }

    private void handleQuestionEditorClick(InventoryClickEvent event, Player player, QuestionEditorHolder holder) {
        event.setCancelled(true);
        if (!isTopInventoryClick(event))
            return;
        BehaviourAction action = questionAction(holder.target());
        if (action == null) {
            openQuestionParent(player, holder.target());
            return;
        }
        NpcQuestion question = action.question();
        int slot = event.getRawSlot();
        if (slot == 49) {
            openQuestionParent(player, holder.target());
            return;
        }
        if (slot == 46) {
            chatInputService.request(player, "Enter the question shown to the player:", value -> {
                updateQuestion(holder.target(), question.withPrompt(value));
                openQuestionEditor(player, holder.target());
            }, () -> openQuestionEditor(player, holder.target()));
            return;
        }
        int row = slot / 9;
        if (row < 0 || row >= 5)
            return;
        boolean cancelBranch = row == NpcQuestion.MAX_OPTIONS;
        int optionIndex = row;
        int branchIndex = cancelBranch ? -1 : optionIndex;
        List<BehaviourAction> branchActions = cancelBranch
                ? question.cancelActions()
                : question.options().get(optionIndex).actions();
        int column = slot % 9;
        if (column == 0 && !cancelBranch) {
            if (event.isShiftClick() && event.isRightClick()) {
                List<QuestionOption> options = new ArrayList<>(question.options());
                options.set(optionIndex, QuestionOption.empty());
                updateQuestion(holder.target(), question.withOptions(options));
                openQuestionEditor(player, holder.target());
                return;
            }
            chatInputService.request(player, "Enter the answer label:", label -> {
                try {
                    if (label == null || label.isBlank()) {
                        throw new IllegalArgumentException("Answer label is required");
                    }
                    List<QuestionOption> options = new ArrayList<>(question.options());
                    options.set(optionIndex, new QuestionOption(label, branchActions));
                    updateQuestion(holder.target(), question.withOptions(options));
                } catch (IllegalArgumentException exception) {
                    player.sendMessage(UiText.error(exception.getMessage()));
                }
                openQuestionEditor(player, holder.target());
            }, () -> openQuestionEditor(player, holder.target()));
        } else if (column == 1) {
            if (!cancelBranch && !question.options().get(optionIndex).configured()
                    || branchActions.size() >= NpcQuestion.MAX_BRANCH_ACTIONS)
                return;
            openQuestionBranchPicker(player, holder.target(), branchIndex, branchActions.size());
        } else {
            int actionIndex = column - 2;
            if (actionIndex >= branchActions.size())
                return;
            if (event.isRightClick()) {
                List<BehaviourAction> changed = new ArrayList<>(branchActions);
                changed.remove(actionIndex);
                updateQuestionBranch(holder.target(), branchIndex, changed);
                openQuestionEditor(player, holder.target());
            } else {
                openQuestionBranchPicker(player, holder.target(), branchIndex, actionIndex);
            }
        }
    }

    private void openQuestionBranchPicker(Player player, QuestionTarget target, int optionIndex, int actionIndex) {
        Inventory inventory = Bukkit.createInventory(new QuestionBranchPickerHolder(target, optionIndex, actionIndex),
                54, UiText.title("Choose Action"));
        populateActionPicker(inventory, false, false, "the question editor");
        openInventory(player, inventory);
    }

    private void handleQuestionBranchPickerClick(InventoryClickEvent event, Player player,
            QuestionBranchPickerHolder holder) {
        event.setCancelled(true);
        if (!isTopInventoryClick(event))
            return;
        if (event.getRawSlot() == 49) {
            openAfterQuestionBranchPicker(player, holder);
            return;
        }
        if (event.getRawSlot() == ACTION_PICKER_ANIMATIONS_SLOT) {
            openQuestionBranchAnimationPicker(player, holder);
            return;
        }
        BehaviourActionType type = ACTION_PICKER_ACTIONS.get(event.getRawSlot());
        if (type == BehaviourActionType.ASK_QUESTION || type == BehaviourActionType.PLAYER_TASK)
            return;
        if (type == null)
            return;
        if (type == BehaviourActionType.USE_ABILITY) {
            abilitiesGuiService.selectAbility(player, key -> {
                setQuestionBranchAction(holder, new BehaviourAction(type, key));
                openAfterQuestionBranchPicker(player, holder);
            }, p -> openQuestionBranchPicker(p, holder.target(), holder.optionIndex(), holder.actionIndex()));
            return;
        }
        if (type == BehaviourActionType.CHANGE_FIGHT_OPTIONS) {
            List<BehaviourAction> branch = questionBranch(questionAction(holder.target()).question(),
                    holder.optionIndex());
            FightOptions defaults = defaultFightOptions(holder.target());
            FightOptions options = fightOptionsForAction(branch, holder.actionIndex(), defaults);
            setQuestionBranchAction(holder, new BehaviourAction(type, options.storedValue()));
            openFightOptionsAction(player, FightOptionsActionHolder.question(holder, options));
            return;
        }
        if (type == BehaviourActionType.SET_ROUTE) {
            openQuestionBranchRoutePicker(player, holder, "", 0);
            return;
        }
        if (type == BehaviourActionType.OPEN_SHOP) {
            shopGuiService.selectShop(player, key -> {
                setQuestionBranchAction(holder, new BehaviourAction(type, key));
                openAfterQuestionBranchPicker(player, holder);
            }, p -> openQuestionBranchPicker(p, holder.target(), holder.optionIndex(), holder.actionIndex()));
            return;
        }
        if (type == BehaviourActionType.MOVE_TO || type == BehaviourActionType.TELEPORT_TO) {
            beginQuestionWaypointSelection(player, holder, type);
            return;
        }
        if (type == BehaviourActionType.AI_TRIGGER) {
            BehaviourAction question = questionAction(holder.target());
            if (question == null)
                return;
            List<BehaviourAction> actions = questionBranch(question.question(), holder.optionIndex());
            requestAiTriggerPrompt(player, actions, holder.actionIndex(), prompt -> {
                setQuestionBranchAction(holder, new BehaviourAction(type, prompt));
                openAfterQuestionBranchPicker(player, holder);
            }, () -> openQuestionBranchPicker(player, holder.target(), holder.optionIndex(), holder.actionIndex()));
            return;
        }
        if (type == BehaviourActionType.GIVE_ITEM) {
            requestQuestionGiveItem(player, holder);
            return;
        }
        if (!type.requiresValue()) {
            setQuestionBranchAction(holder, new BehaviourAction(type, null));
            openAfterQuestionBranchPicker(player, holder);
            return;
        }
        BehaviourActionType selected = type;
        String prompt = switch (selected) {
            case SEND_DIALOG -> "Enter the dialog line:";
            case SHOW_HOLO_DIALOG -> "Enter the hologram dialog line:";
            case RUN_CONSOLE_COMMAND -> "Enter the command without a leading slash:";
            case WAIT -> "Enter the positive number of seconds to wait:";
            case SET_ROUTE -> "Enter an existing route key:";
            case SET_WALK_SPEED -> "Enter walk speed (slouch, slow, normal, fast, very_fast):";
            case START_SCENE, STOP_SCENE -> "Enter an existing scene name:";
            default -> "Enter the action value:";
        };
        chatInputService.request(player, prompt, value -> {
            String normalized = branchActionValue(player, selected, value);
            if (normalized == null) {
                openQuestionBranchPicker(player, holder.target(), holder.optionIndex(), holder.actionIndex());
                return;
            }
            setQuestionBranchAction(holder, new BehaviourAction(selected, normalized));
            openAfterQuestionBranchPicker(player, holder);
        }, () -> openQuestionBranchPicker(player, holder.target(), holder.optionIndex(), holder.actionIndex()));
    }

    private void openQuestionBranchRoutePicker(Player player, QuestionBranchPickerHolder action, String folder,
            int requestedPage) {
        List<BehaviourPickerOption> options = routePickerOptions(questionOwner(action.target()), folder);
        int pages = Math.max(1, (options.size() + PAGE_SIZE - 1) / PAGE_SIZE);
        int page = Math.max(0, Math.min(requestedPage, pages - 1));
        Inventory inventory = Bukkit.createInventory(new QuestionBranchRoutePickerHolder(action, folder, page), 54,
                pickerTitle(BehaviourValuePickerType.ROUTE, folder));
        int from = page * PAGE_SIZE;
        int to = Math.min(from + PAGE_SIZE, options.size());
        for (int index = from; index < to; index++) {
            BehaviourPickerOption option = options.get(index);
            List<String> lore = new ArrayList<>(option.lore());
            if (option.folder()) {
                lore.add(GuiItems.hint("Click", "open"));
            } else {
                lore.add(GuiItems.hint("Left-click", "select"));
                lore.add(GuiItems.hint("Right-click", "edit in the world"));
            }
            inventory.setItem(index - from, item(option.icon(), option.label(), lore));
        }
        if (options.isEmpty()) {
            inventory.setItem(22, item(Material.BARRIER, "No Routes Available",
                    List.of(LegacyText.GRAY + "Create a route or zone with the buttons below")));
        }
        if (page > 0)
            inventory.setItem(45, GuiItems.previousPage(page, pages));
        inventory.setItem(49, routePickerBack(folder));
        inventory.setItem(51,
                item(Material.EMERALD, "Create Route", List.of(GuiItems.hint("Click", "enter its name"))));
        inventory.setItem(RouteGuiService.CREATE_ZONE_SLOT, routePickerCreateZone(folder));
        if (page + 1 < pages)
            inventory.setItem(53, GuiItems.nextPage(page, pages));
        openInventory(player, inventory);
    }

    private void handleQuestionBranchRoutePickerClick(InventoryClickEvent event, Player player,
            QuestionBranchRoutePickerHolder holder) {
        event.setCancelled(true);
        if (!isTopInventoryClick(event))
            return;
        int slot = event.getRawSlot();
        if (slot == 45) {
            openQuestionBranchRoutePicker(player, holder.action(), holder.folder(), holder.page() - 1);
            return;
        }
        if (slot == 49) {
            if (!RouteBrowserModel.zoneGroup(holder.folder()).isEmpty()) {
                openQuestionBranchRoutePicker(player, holder.action(), RouteBrowserModel.pickerParent(holder.folder()),
                        0);
                return;
            }
            openQuestionBranchPicker(player, holder.action().target(), holder.action().optionIndex(),
                    holder.action().actionIndex());
            return;
        }
        if (slot == 51 || slot == RouteGuiService.CREATE_ZONE_SLOT) {
            routeCreator.create(player, questionOwner(holder.action().target()),
                    slot == RouteGuiService.CREATE_ZONE_SLOT, RouteBrowserModel.zoneGroup(holder.folder()), route -> {
                        setQuestionBranchAction(holder.action(),
                                new BehaviourAction(BehaviourActionType.SET_ROUTE, route.getKey()));
                        player.sendMessage(UiText.success("Created and selected '" + route.getDisplayName() + "'."));
                    }, null);
            return;
        }
        if (slot == 53) {
            openQuestionBranchRoutePicker(player, holder.action(), holder.folder(), holder.page() + 1);
            return;
        }
        List<BehaviourPickerOption> options = routePickerOptions(questionOwner(holder.action().target()),
                holder.folder());
        int index = holder.page() * PAGE_SIZE + slot;
        if (slot >= PAGE_SIZE || index < 0 || index >= options.size())
            return;
        BehaviourPickerOption option = options.get(index);
        if (option.folder()) {
            openQuestionBranchRoutePicker(player, holder.action(), option.value(), 0);
            return;
        }
        if (event.isRightClick()) {
            routeRepository.find(option.value()).ifPresent(route -> routeEditor.edit(player, route, null));
            return;
        }
        setQuestionBranchAction(holder.action(), new BehaviourAction(BehaviourActionType.SET_ROUTE, option.value()));
        player.sendMessage(UiText.success("Selected '" + option.label() + "'."));
        openAfterQuestionBranchPicker(player, holder.action());
    }

    private FightOptions defaultFightOptions(QuestionTarget target) {
        if (target.definitionKey() != null) {
            NpcDefinition definition = definitionRepository.find(target.definitionKey()).orElse(null);
            if (definition != null)
                return FightOptions.from(definition.getCombatProfile());
        }
        return new FightOptions(AttackReaction.IGNORE, false, false, false, false);
    }

    private void openAfterQuestionBranchPicker(Player player, QuestionBranchPickerHolder holder) {
        openQuestionEditor(player, holder.target());
    }

    private void openQuestionBranchAnimationPicker(Player player, QuestionBranchPickerHolder action) {
        Inventory inventory = Bukkit.createInventory(
                new QuestionBranchAnimationPickerHolder(action.target(), action.optionIndex(), action.actionIndex()),
                27, UiText.title("Choose Animation"));
        int[] slots = {9, 10, 11, 12, 13, 14, 15, 16};
        for (int index = 0; index < ANIMATION_ACTIONS.size(); index++) {
            BehaviourActionType type = ANIMATION_ACTIONS.get(index);
            inventory.setItem(slots[index],
                    item(actionMaterial(type), type.displayName(), List.of(GuiItems.hint("Click", "select"))));
        }
        inventory.setItem(22, GuiItems.back("the action picker"));
        openInventory(player, inventory);
    }

    private void handleQuestionBranchAnimationPickerClick(InventoryClickEvent event, Player player,
            QuestionBranchAnimationPickerHolder holder) {
        event.setCancelled(true);
        if (!isTopInventoryClick(event))
            return;
        QuestionBranchPickerHolder action = new QuestionBranchPickerHolder(holder.target(), holder.optionIndex(),
                holder.actionIndex());
        if (event.getRawSlot() == 22) {
            openQuestionBranchPicker(player, action.target(), action.optionIndex(), action.actionIndex());
            return;
        }
        int index = event.getRawSlot() - 9;
        if (index < 0 || index >= ANIMATION_ACTIONS.size())
            return;
        setQuestionBranchAction(action, new BehaviourAction(ANIMATION_ACTIONS.get(index), null));
        openAfterQuestionBranchPicker(player, action);
    }

    private String branchActionValue(Player player, BehaviourActionType type, String value) {
        try {
            if (type == BehaviourActionType.WAIT) {
                double seconds = Double.parseDouble(value.trim());
                if (!Double.isFinite(seconds) || seconds <= 0.0)
                    throw new IllegalArgumentException();
                return Double.toString(seconds);
            }
            if (type == BehaviourActionType.SET_ROUTE) {
                NpcRoute route = routeRepository.find(value).orElseThrow();
                return route.getKey();
            }
            if (type == BehaviourActionType.SET_WALK_SPEED) {
                return WalkingSpeed.fromStored(value).name().toLowerCase(java.util.Locale.ROOT);
            }
            if (type == BehaviourActionType.START_SCENE || type == BehaviourActionType.STOP_SCENE) {
                return sceneRepository.find(value).orElseThrow().getKey();
            }
            if (type == BehaviourActionType.CHANGE_FIGHT_OPTIONS) {
                return FightOptions.fromStored(value.equalsIgnoreCase("none") ? "" : value).storedValue();
            }
            return value;
        } catch (RuntimeException exception) {
            player.sendMessage(UiText.error("That value is not valid for " + type.displayName() + "."));
            return null;
        }
    }

    private void setQuestionBranchAction(QuestionBranchPickerHolder holder, BehaviourAction action) {
        BehaviourAction parent = questionAction(holder.target());
        if (parent == null)
            return;
        List<BehaviourAction> actions = new ArrayList<>(questionBranch(parent.question(), holder.optionIndex()));
        if (holder.actionIndex() < actions.size())
            actions.set(holder.actionIndex(), action);
        else if (actions.size() < NpcQuestion.MAX_BRANCH_ACTIONS)
            actions.add(action);
        updateQuestionBranch(holder.target(), holder.optionIndex(), actions);
    }

    private List<BehaviourAction> questionBranch(NpcQuestion question, int optionIndex) {
        return optionIndex < 0 ? question.cancelActions() : question.options().get(optionIndex).actions();
    }

    private void updateQuestionBranch(QuestionTarget target, int optionIndex, List<BehaviourAction> actions) {
        BehaviourAction parent = questionAction(target);
        if (parent == null)
            return;
        NpcQuestion question = parent.question();
        if (optionIndex < 0) {
            updateQuestion(target, question.withCancelActions(actions));
        } else {
            List<QuestionOption> options = new ArrayList<>(question.options());
            options.set(optionIndex, options.get(optionIndex).withActions(actions));
            updateQuestion(target, question.withOptions(options));
        }
    }

    private BehaviourAction questionAction(QuestionTarget target) {
        List<BehaviourAction> actions = target.routeKey() == null ? definitionActions(target) : routeActions(target);
        if (target.actionIndex() < 0 || target.actionIndex() >= actions.size())
            return null;
        BehaviourAction action = actions.get(target.actionIndex());
        return action.type() == BehaviourActionType.ASK_QUESTION ? action : null;
    }

    private void updateQuestion(QuestionTarget target, NpcQuestion question) {
        List<BehaviourAction> actions = new ArrayList<>(
                target.routeKey() == null ? definitionActions(target) : routeActions(target));
        if (target.actionIndex() < 0 || target.actionIndex() >= actions.size())
            return;
        actions.set(target.actionIndex(), BehaviourAction.ask(question));
        if (target.routeKey() != null) {
            RoutePoint current = currentRoutePoint(target.routeKey(), target.point());
            if (current != null)
                saveRoutePointActions(target.routeKey(), current, actions);
            return;
        }
        NpcDefinition definition = definitionRepository.find(target.definitionKey()).orElse(null);
        if (definition == null)
            return;
        storeActions(definition, target.event(), target.lane(), actions);
    }

    private List<BehaviourAction> definitionActions(QuestionTarget target) {
        NpcDefinition definition = definitionRepository.find(target.definitionKey()).orElse(null);
        if (definition == null)
            return List.of();
        return actionsFor(definition, target.event(), target.lane());
    }

    private List<BehaviourAction> routeActions(QuestionTarget target) {
        RoutePoint current = currentRoutePoint(target.routeKey(), target.point());
        return current == null ? List.of() : current.actions();
    }

    private void openQuestionParent(Player player, QuestionTarget target) {
        if (target.routeKey() != null) {
            RoutePoint current = currentRoutePoint(target.routeKey(), target.point());
            if (current != null)
                openWaypointActions(player, target.routeKey(), current);
            else
                player.closeInventory();
            return;
        }
        NpcDefinition definition = definitionRepository.find(target.definitionKey()).orElse(null);
        if (definition == null) {
            player.closeInventory();
            return;
        }
        if (target.lane() == null)
            openBehaviours(player, definition, target.page());
        else
            openSceneLane(player, target.lane(), target.page());
    }

    private void handleConfirmationClick(InventoryClickEvent event, Player player, ConfirmationHolder holder) {
        event.setCancelled(true);
        if (!isTopInventoryClick(event)) {
            return;
        }
        NpcDefinition definition = definitionRepository.find(holder.key()).orElse(null);
        if (definition == null) {
            openMain(player);
            return;
        }
        if (event.getRawSlot() == 15) {
            if (holder.returnToEditor()) {
                openEditor(player, definition);
            } else if (holder.action() == ConfirmationAction.DELETE_DEFINITION) {
                openMain(player, holder.returnPage());
            } else {
                openInstances(player, definition, holder.returnPage());
            }
            return;
        }
        if (event.getRawSlot() != 11) {
            return;
        }
        if (holder.action() == ConfirmationAction.DELETE_INSTANCE) {
            boolean removed = holder.instanceId() != null && instanceRegistry.deleteInstance(holder.instanceId());
            player.sendMessage(removed
                    ? UiText.success("Removed the variant.")
                    : UiText.warning("That variant no longer exists."));
            openInstances(player, definition, holder.returnPage());
            return;
        }
        if (holder.action() == ConfirmationAction.DELETE_DEFINITION) {
            int removed = instanceRegistry.findByDefinition(definition).size();
            deleteDefinition(definition);
            player.sendMessage(
                    UiText.success("Deleted '" + definition.getDisplayName() + "' and " + removed + " instance(s)."));
            openMain(player, holder.returnPage());
        } else {
            int removed = instanceRegistry.deleteInstances(definition);
            player.sendMessage(UiText.success("Removed " + removed + " variant(s)."));
            openInstances(player, definition, holder.returnPage());
        }
    }

    private void openConfirmation(Player player, NpcDefinition definition, ConfirmationAction action, int returnPage) {
        openConfirmation(player, definition, action, returnPage, false);
    }

    private void openConfirmation(Player player, NpcDefinition definition, ConfirmationAction action, int returnPage,
            boolean returnToEditor) {
        Inventory inventory = Bukkit.createInventory(
                new ConfirmationHolder(definition.getKey(), action, returnPage, returnToEditor, null), 27,
                UiText.title("Confirm Deletion"));
        inventory.setItem(13,
                definitionIcon(definition, List.of(LegacyText.DARK_GRAY + "Key: " + definition.getKey(), LegacyText.GRAY
                        + "Instances: " + LegacyText.WHITE + instanceRegistry.findByDefinition(definition).size())));
        inventory.setItem(11,
                GuiItems.confirm(action == ConfirmationAction.DELETE_DEFINITION
                        ? List.of("Permanently deletes this preset,", "all its instances and its routes")
                        : List.of("Removes every spawned instance")));
        inventory.setItem(15, GuiItems.cancel());
        openInventory(player, inventory);
    }

    private void openInstanceDeleteConfirmation(Player player, NpcDefinition definition, NpcInstance instance,
            int returnPage) {
        Inventory inventory = Bukkit.createInventory(new ConfirmationHolder(definition.getKey(),
                ConfirmationAction.DELETE_INSTANCE, returnPage, false, instance.getId()), 27,
                UiText.title("Confirm Variant Removal"));
        inventory.setItem(11, GuiItems.confirm(
                List.of("Permanently removes this variant", LegacyText.DARK_GRAY + instance.getId().toString())));
        inventory.setItem(15, GuiItems.cancel());
        openInventory(player, inventory);
    }

    private void readEquipmentEditor(Inventory inventory, NpcDefinition definition) {
        ItemStack[] before = definition.getStartingInventory();
        definition.setStartingInventory(InventoryRows.read(inventory));
        instanceRegistry.rebaseInventories(definition, before);
        definition.setArmorContents(new ItemStack[]{inventory.getItem(48), inventory.getItem(47), inventory.getItem(46),
                inventory.getItem(45)});
        definition.setMainHand(inventory.getItem(50));
        definition.setOffHand(inventory.getItem(51));
    }

    private int equipmentFingerprint(NpcDefinition definition) {
        int result = java.util.Arrays.hashCode(definition.getStartingInventory());
        result = 31 * result + java.util.Arrays.hashCode(definition.getArmorContents());
        result = 31 * result + java.util.Objects.hashCode(definition.getMainHand());
        return 31 * result + java.util.Objects.hashCode(definition.getOffHand());
    }

    private void saveRefresh(NpcDefinition definition) {
        definitionRepository.save(definition);
        instanceRegistry.refreshDefinition(definition);
    }

    private List<String> skinLore(NpcDefinition definition) {
        List<NpcSkin> skins = definition.getSkins();
        List<String> lore = new ArrayList<>();
        if (skins.size() <= 1) {
            lore.add(LegacyText.WHITE + abbreviatedSkin(definition.getSkinUrl()));
        } else {
            lore.add(LegacyText.WHITE + skins.size() + " skins" + LegacyText.GRAY + ", one per variant at random:");
            int shown = Math.min(skins.size(), SKIN_LORE_LINES);
            for (int index = 0; index < shown; index++)
                lore.add(LegacyText.DARK_GRAY + "• " + LegacyText.GRAY + abbreviatedSkin(skins.get(index).url()));
            if (skins.size() > shown)
                lore.add(LegacyText.DARK_GRAY + "  and " + (skins.size() - shown) + " more");
        }
        lore.add("");
        lore.add(GuiItems.hint("Click", "edit skin URLs or texture hashes"));
        lore.add(LegacyText.DARK_GRAY + "Several skins: one per line");
        return lore;
    }

    private static String skinSummary(NpcDefinition definition) {
        int count = definition.getSkins().size();
        return count == 0 ? "Default" : count == 1 ? "Custom" : count + " skins";
    }

    /**
     * Edits the preset's skin pool in a text box, one skin per line, so long URL
     * lists fit where chat would cut them off.
     */
    private void requestSkins(Player player, NpcDefinition definition) {
        String initial = String.join("\n",
                definition.getSkins().stream().map(NpcSkin::url).filter(java.util.Objects::nonNull).toList());
        int maxLength = Math.max(SKIN_INPUT_MAX_LENGTH, initial.length());
        String key = definition.getKey();
        ActionButton save = ActionButton.builder(Component.text("Save", NamedTextColor.GREEN))
                .action(DialogAction.customClick((view, audience) -> {
                    if (!(audience instanceof Player submitting)
                            || !submitting.getUniqueId().equals(player.getUniqueId()))
                        return;
                    String value = view.getText(SKIN_INPUT);
                    if (value == null || value.length() > maxLength)
                        return;
                    Bukkit.getScheduler().runTask(plugin, () -> {
                        if (submitting.isOnline() && submitting.hasPermission("blockfolk.admin"))
                            definitionRepository.find(key).ifPresent(current -> updateSkin(submitting, current, value));
                    });
                }, ClickCallback.Options.builder().uses(1).build())).build();
        ActionButton cancel = ActionButton.builder(Component.text("Cancel", NamedTextColor.RED))
                .action(DialogAction.customClick((view, audience) -> Bukkit.getScheduler().runTask(plugin, () -> {
                    if (player.isOnline())
                        definitionRepository.find(key).ifPresent(current -> openEditor(player, current));
                }), ClickCallback.Options.builder().uses(1).build())).build();
        Dialog dialog = Dialog.create(builder -> builder.empty().base(DialogBase
                .builder(Component.text("Skins of " + definition.getDisplayName())).canCloseWithEscape(true)
                .afterAction(DialogBase.DialogAfterAction.CLOSE)
                .body(List.of(DialogBody.plainMessage(Component
                        .text("One HTTPS skin image URL or Minecraft texture hash per line. With several skins, "
                                + "each variant wears one of them, picked at random and kept from then on. "
                                + "Variants with their own skin keep it. Leave empty for the default skin."))))
                .inputs(List.of(DialogInput.text(SKIN_INPUT, Component.text("Skins")).width(400).initial(initial)
                        .maxLength(maxLength).multiline(TextDialogInput.MultilineOptions.create(null, 160)).build()))
                .build()).type(DialogType.confirmation(save, cancel)));
        player.showDialog(dialog);
    }

    /**
     * Sets the preset's skin pool from a list of URLs or texture hashes. Skins
     * already in the pool keep their processed texture; new image URLs are sent to
     * MineSkin first, and the pool changes once they are all back.
     */
    private void updateSkin(Player player, NpcDefinition definition, String input) {
        List<String> urls;
        try {
            urls = SkinTextureUtil.normalizeTextureUrls(input);
        } catch (IllegalArgumentException exception) {
            player.sendMessage(UiText.error(exception.getMessage()));
            openEditor(player, definition);
            return;
        }

        Map<String, NpcSkin> known = new HashMap<>();
        for (NpcSkin skin : definition.getSkins()) {
            if (skin.url() != null)
                known.putIfAbsent(skin.url(), skin);
        }
        List<NpcSkin> pool = urls.stream().map(url -> known.getOrDefault(url, NpcSkin.unresolved(url))).toList();
        Map<String, CompletableFuture<ResolvedSkin>> requests = new LinkedHashMap<>();
        for (NpcSkin skin : pool) {
            if (skin.textureValue() == null && !SkinTextureUtil.isMinecraftTextureUrl(skin.url()))
                requests.put(skin.url(), skinResolver.resolve(skin.url()));
        }

        String key = definition.getKey();
        if (requests.isEmpty()) {
            pendingSkinUpdates.remove(key);
            definition.setSkins(pool);
            saveRefresh(definition);
            player.sendMessage(UiText.info(pool.isEmpty()
                    ? "Using the default skin."
                    : pool.size() == 1 ? "Skin updated." : "Skins updated: " + pool.size() + " skins."));
            openEditor(player, definition);
            return;
        }

        player.sendMessage(UiText.info((requests.size() == 1
                ? "Processing the skin image."
                : "Processing " + requests.size() + " skin images.") + " This can take a few seconds..."));
        Object token = new Object();
        pendingSkinUpdates.put(key, token);
        CompletableFuture
                .allOf(requests.values().stream().map(request -> request.handle((resolved, error) -> null))
                        .toArray(CompletableFuture[]::new))
                .whenComplete((ignored, error) -> Bukkit.getScheduler().runTask(plugin,
                        () -> finishSkinUpdate(player, key, token, pool, requests)));
    }

    private void finishSkinUpdate(Player player, String definitionKey, Object token, List<NpcSkin> pool,
            Map<String, CompletableFuture<ResolvedSkin>> requests) {
        if (!pendingSkinUpdates.remove(definitionKey, token))
            return;
        NpcDefinition current = definitionRepository.find(definitionKey).orElse(null);
        List<String> failures = new ArrayList<>();
        List<NpcSkin> processed = new ArrayList<>();
        for (NpcSkin skin : pool) {
            CompletableFuture<ResolvedSkin> request = requests.get(skin.url());
            if (request == null) {
                processed.add(skin);
            } else if (request.state() == java.util.concurrent.Future.State.SUCCESS) {
                // Keep the URL entered by the user for the menu and future re-resolution.
                // The signed texture data is the part supplied by MineSkin for rendering.
                ResolvedSkin resolved = request.resultNow();
                processed.add(new NpcSkin(skin.url(), resolved.textureValue(), resolved.textureSignature()));
            } else {
                String message = rootMessage(request.exceptionNow());
                failures.add(requests.size() == 1 ? message : abbreviatedSkin(skin.url()) + ": " + message);
            }
        }
        if (player.isOnline())
            failures.forEach(failure -> player.sendMessage(UiText.error(failure)));
        if (current == null)
            return;
        if (processed.isEmpty() && !pool.isEmpty()) {
            // Nothing could be processed: the NPC keeps the skins it had.
            if (player.isOnline())
                openEditor(player, current);
            return;
        }
        current.setSkins(processed);
        saveRefresh(current);
        if (player.isOnline()) {
            if (failures.isEmpty())
                player.sendMessage(UiText.success(processed.size() == 1
                        ? "Skin processed and updated."
                        : "Skins processed and updated: " + processed.size() + " skins."));
            else
                player.sendMessage(UiText.warning("Saved the " + processed.size() + " skins that could be processed."));
            openEditor(player, current);
        }
    }

    private String rootMessage(Throwable error) {
        Throwable current = error;
        while (current.getCause() != null) {
            current = current.getCause();
        }
        return current.getMessage() == null ? "Could not process that skin image." : current.getMessage();
    }

    private boolean isTopInventoryClick(InventoryClickEvent event) {
        int slot = event.getRawSlot();
        return slot >= 0 && slot < event.getView().getTopInventory().getSize();
    }

    private void openInventory(Player player, Inventory inventory) {
        // The equipment editor uses its last row for actual item storage rather than
        // navigation.
        if (!(inventory.getHolder() instanceof EquipmentHolder))
            GuiLayout.fillMainBar(inventory);
        player.openInventory(inventory);
    }

    private boolean isManagedHolder(InventoryHolder holder) {
        return holder instanceof MainHolder || holder instanceof ReorderHolder || holder instanceof EditorHolder
                || holder instanceof PropertiesHolder || holder instanceof FightingHolder
                || holder instanceof TargetsHolder || holder instanceof FightOptionsActionHolder
                || holder instanceof InstancesHolder || holder instanceof BehaviourHolder
                || holder instanceof SceneRoleHolder || holder instanceof SceneBeatHolder
                || holder instanceof ActionPickerHolder || holder instanceof AnimationPickerHolder
                || holder instanceof BehaviourValuePickerHolder || holder instanceof RoutePointActionsHolder
                || holder instanceof RoutePointActionPickerHolder || holder instanceof RoutePointAnimationPickerHolder
                || holder instanceof RoutePointValuePickerHolder || holder instanceof SavedLocationPickerHolder
                || holder instanceof QuestionEditorHolder || holder instanceof QuestionBranchPickerHolder
                || holder instanceof QuestionBranchRoutePickerHolder
                || holder instanceof QuestionBranchAnimationPickerHolder || holder instanceof ConfirmationHolder
                || aiGuiService.handles(holder);
    }

    private ItemStack definitionIcon(NpcDefinition definition, List<String> lore) {
        ItemStack head = item(Material.PLAYER_HEAD, definition.getDisplayName(), lore);
        return NpcHeadUtil.applySkin(head, definition);
    }

    private ItemStack routeIcon(NpcRoute route) {
        return new ItemStack(RouteGuiService.routeMaterial(route));
    }

    private ItemStack sceneIcon(Scene scene) {
        ItemStack icon = scene.getIcon();
        return icon == null || icon.getType().isAir() ? new ItemStack(Material.BELL) : icon;
    }

    private ItemStack item(ItemStack template, String name, List<String> lore) {
        return GuiItems.item(template, LegacyText.GOLD + name, lore);
    }

    private ItemStack label(String name, Material material) {
        return item(material, name, List.of(LegacyText.DARK_GRAY + "Place the item in the slot below"));
    }

    private ItemStack item(Material material, String name, List<String> lore) {
        return GuiItems.item(material, name, lore);
    }

    private ItemStack potionItem(PotionType potionType, String name, List<String> lore) {
        ItemStack item = new ItemStack(Material.POTION);
        PotionMeta meta = (PotionMeta) item.getItemMeta();
        meta.setBasePotionType(potionType);
        meta.displayName(LegacyText.component(LegacyText.GOLD + name));
        meta.lore(LegacyText.components(lore));
        item.setItemMeta(meta);
        return item;
    }

    private String statusLine(NpcDefinition definition) {
        if (definition.getSpawnpoint() == null) {
            return LegacyText.RED + "Spawnpoint not set";
        }
        return LegacyText.GRAY + "Spawn: " + LegacyText.WHITE + formatLocation(definition.getStoredSpawnpoint());
    }

    private String abbreviatedSkin(String value) {
        if (value == null) {
            return "Default skin";
        }
        String prefix = "https://textures.minecraft.net/texture/";
        String hash = value.startsWith(prefix) ? value.substring(prefix.length()) : value;
        return hash.length() <= 24 ? hash : hash.substring(0, 24) + "...";
    }

    private String healthLabel(CombatProfile combat) {
        return combat.invulnerable() ? "Invulnerable (0 HP)" : combat.maxHealth() + " HP";
    }

    private String armorLabel(CombatProfile combat) {
        return combat.armor() == 0 ? "None (0 points)" : combat.armor() + " points";
    }

    private String damageLabel(CombatProfile combat) {
        return combat.attackDamage() + " HP";
    }

    private String respawnLabel(CombatProfile combat) {
        return combat.respawnSeconds() == 0 ? "Disabled (0 seconds)" : combat.respawnSeconds() + " seconds";
    }

    private String experienceLabel(CombatProfile combat) {
        return combat.droppedExperience() == 0 ? "None (0 XP)" : combat.droppedExperience() + " XP";
    }

    private String allianceLabel(CombatProfile combat) {
        return combat.alliance() == null ? "None" : combat.alliance();
    }

    private Material reactionMaterial(AttackReaction reaction) {
        return switch (reaction) {
            case IGNORE -> Material.GRAY_DYE;
            case FLEE -> Material.RABBIT_FOOT;
            case FIGHT_BACK -> Material.SHIELD;
            case HUNTING -> Material.IRON_SWORD;
        };
    }

    private void addAggressionLore(List<String> lore, CombatProfile combat) {
        lore.add(LegacyText.GRAY + "Aggression: " + LegacyText.WHITE + combat.attackReaction().displayName());
        if (combat.attackReaction() == AttackReaction.HUNTING) {
            int huntCount = FightOptions.from(combat).huntTargets().size();
            lore.add(LegacyText.GRAY + "Hunt targets enabled: " + LegacyText.WHITE + huntCount + "/4");
        }
    }

    private Material eventMaterial(BehaviourEvent event) {
        return switch (event) {
            case COMBAT_ENTERED -> Material.IRON_SWORD;
            case COMBAT_EXITED -> Material.IRON_CHESTPLATE;
            case PLAYER_APPROACH -> Material.SPYGLASS;
            case PLAYER_LEAVES -> Material.ENDER_PEARL;
            case LEFT_CLICK -> Material.WOODEN_SWORD;
            case RIGHT_CLICK -> Material.LEVER;
            case DEATH -> Material.SKELETON_SKULL;
            case SPAWN -> Material.NETHER_STAR;
            case IDLE -> Material.CLOCK;
            case DAMAGE_TAKEN -> Material.RED_DYE;
            case HEAL -> Material.SPLASH_POTION;
            case DROP_ITEM -> Material.DROPPER;
            case RECEIVE_ITEM -> Material.HOPPER;
            case LOW_HEALTH -> Material.GLISTERING_MELON_SLICE;
            case NIGHT -> Material.BLACK_BED;
            case MORNING -> Material.ORANGE_DYE;
            case NOON -> Material.COOKED_BEEF;
            case AFTERNOON -> Material.SUNFLOWER;
            case EVENING -> Material.LANTERN;
            case PLAYER_CHAT -> Material.WRITABLE_BOOK;
            case ENTITY_NEARBY -> Material.OBSERVER;
            case NPC_NEARBY -> Material.VILLAGER_SPAWN_EGG;
            case NEARBY_AGGRESSION -> Material.IRON_AXE;
        };
    }

    private Material actionMaterial(BehaviourActionType type) {
        return switch (type) {
            case SEND_DIALOG -> Material.WRITABLE_BOOK;
            case SHOW_HOLO_DIALOG -> Material.NAME_TAG;
            case ASK_QUESTION -> Material.OAK_SIGN;
            case SET_ROUTE -> Material.RAIL;
            case RUN_CONSOLE_COMMAND -> Material.COMMAND_BLOCK;
            case START_COMBAT -> Material.DIAMOND_SWORD;
            case USE_ABILITY -> Material.ENCHANTED_BOOK;
            case CHANGE_FIGHT_OPTIONS -> Material.TARGET;
            case START_NAVIGATION -> Material.COMPASS;
            case STOP_NAVIGATION -> Material.BARRIER;
            case GO_BACK -> Material.SPECTRAL_ARROW;
            case SET_WALK_SPEED -> Material.FEATHER;
            case MOVE_TO -> Material.LEATHER_BOOTS;
            case TELEPORT_TO -> Material.ENDER_PEARL;
            case WAIT -> Material.CLOCK;
            case AI_TRIGGER -> Material.OXIDIZED_COPPER_GOLEM_STATUE;
            case INTERACT -> Material.LEVER;
            case TAKE_ITEM -> Material.HOPPER;
            case SHOW_INVENTORY -> Material.CHEST;
            case OPEN_SHOP -> Material.EMERALD;
            case GIVE_ITEM -> Material.DROPPER;
            case HARVEST -> Material.IRON_HOE;
            case START_SCENE -> Material.BELL;
            case STOP_SCENE -> Material.LIGHTNING_ROD;
            case NEXT_BEAT -> Material.REPEATER;
            case PLAYER_TASK -> Material.MAP;
            case SIT -> Material.OAK_STAIRS;
            case SLEEP -> Material.RED_BED;
            case SWIM -> Material.WATER_BUCKET;
            case FALL_FLY -> Material.ELYTRA;
            case STAND -> Material.ARMOR_STAND;
            case SNEAK -> Material.LEATHER_BOOTS;
            case WAVE -> Material.BELL;
            case JUMP -> Material.SLIME_BLOCK;
            case FOLLOW -> Material.LEAD;
            case UNFOLLOW -> Material.SHEARS;
        };
    }

    private ItemStack actionItem(BehaviourAction action, int index) {
        return actionItem(action, index, null, false);
    }

    /**
     * {@code scene}: the scene a scene row belongs to, else null.
     * {@code middleClickEdit}: the row lets a middle-click edit the settings.
     */
    private ItemStack actionItem(BehaviourAction action, int index, Scene scene, boolean middleClickEdit) {
        List<String> lore = new ArrayList<>(List.of(LegacyText.WHITE + actionValueDisplay(action, scene), ""));
        String editHint = middleClickEdit ? editSettingsHint(action, scene != null) : null;
        if (editHint != null)
            lore.add(GuiItems.hint("Middle-click", editHint));
        if (action.type() == BehaviourActionType.ASK_QUESTION) {
            lore.add(GuiItems.hint("Left-click", "edit question"));
            lore.add(GuiItems.hint("Shift-left-click", "replace"));
        } else if (action.type() == BehaviourActionType.PLAYER_TASK) {
            lore.add(GuiItems.hint("Left-click", "edit task"));
            lore.add(GuiItems.hint("Shift-left-click", "replace"));
        } else {
            lore.add(GuiItems.hint("Left-click", "replace"));
        }
        lore.add(GuiItems.danger("Right-click", "remove"));
        return item(actionMaterial(action.type()), (index + 1) + ". " + action.type().displayName(), lore);
    }

    private ItemStack addActionItem(int size, int max) {
        if (size >= max)
            return item(Material.GRAY_STAINED_GLASS_PANE, "Row Full",
                    List.of(LegacyText.GRAY + "This row holds at most " + max + " actions",
                            LegacyText.GRAY + "Remove or replace an action instead"));
        return item(Material.LIME_STAINED_GLASS_PANE, "Add Action",
                List.of(LegacyText.GRAY + "Actions run from left to right", "", GuiItems.hint("Click", "append")));
    }

    private List<String> actionPickerLore(BehaviourActionType type) {
        List<String> lore = new ArrayList<>();
        lore.add(LegacyText.GRAY + actionDescription(type));
        for (String note : actionRequirements(type))
            lore.add(LegacyText.GOLD + note);
        lore.add("");
        lore.add(GuiItems.hint("Click", "choose"));
        return lore;
    }

    /** Easy-to-miss conditions the action needs, shown below its description. */
    private List<String> actionRequirements(BehaviourActionType type) {
        return switch (type) {
            case HARVEST -> List.of("Mining needs a fitting pickaxe in the NPC's", "main hand; crops need no tool");
            case START_COMBAT -> List.of("Needs max health above 0");
            default -> List.of();
        };
    }

    private String actionDescription(BehaviourActionType type) {
        return switch (type) {
            case SEND_DIALOG -> "Sends a configured message in chat";
            case SHOW_HOLO_DIALOG -> "Shows a configured message above the NPC";
            case ASK_QUESTION -> "Asks a question with configurable answer branches";
            case SET_ROUTE -> "Assigns a route or zone and starts walking it";
            case RUN_CONSOLE_COMMAND -> "Runs a configured command as the server";
            case START_COMBAT -> "Starts combat with the triggering entity, or in a scene with another role";
            case USE_ABILITY -> "Casts a selected ability or charges it for the next hit";
            case CHANGE_FIGHT_OPTIONS -> "Changes aggression and target settings";
            case START_NAVIGATION -> "Resumes walking the current route";
            case STOP_NAVIGATION -> "Pauses the route; on an end point, the walk ends there";
            case GO_BACK -> "Walks back the way it came; on an end point, the route never loops";
            case SET_WALK_SPEED -> "Changes the NPC's movement speed";
            case MOVE_TO -> "Walks to a selected block or saved location";
            case TELEPORT_TO -> "Teleports to a selected block or saved location";
            case WAIT -> "Delays the next action for a chosen duration";
            case AI_TRIGGER -> "Lets the configured AI choose a response or action";
            case INTERACT -> "Uses nearby buttons and levers";
            case TAKE_ITEM -> "Takes up to one stack from the nearest container or player inventory";
            case SHOW_INVENTORY -> "Opens the NPC's inventory for the player";
            case OPEN_SHOP -> "Opens a chosen shared shop's trading screen for the player";
            case GIVE_ITEM -> "Hands an item to a player or NPC, or drops it";
            case HARVEST -> "Collects nearby crops and ores; plants carried seeds";
            case START_SCENE -> "Starts a scene; skipped if its NPCs are busy";
            case STOP_SCENE -> "Ends a running scene with its wrap-up";
            case NEXT_BEAT -> "In a scene: moves on to its next beat";
            case PLAYER_TASK -> "Gives the scene's player a task; waits until it is done";
            case SIT -> "Seats the NPC with bent legs";
            case SLEEP -> "Puts the NPC into its sleeping pose";
            case SWIM -> "Puts the NPC into its swimming pose";
            case FALL_FLY -> "Puts the NPC into its fall-flying pose";
            case STAND -> "Returns the NPC to its standing pose";
            case SNEAK -> "Puts the NPC into its sneaking pose";
            case WAVE -> "Makes the NPC wave its main hand";
            case JUMP -> "Makes the NPC jump";
            case FOLLOW -> "Starts following the nearest player";
            case UNFOLLOW -> "Stops following the current player";
        };
    }

    /**
     * One line naming the action and its setting, for overviews such as the scene
     * script.
     */
    public String actionSummary(BehaviourAction action) {
        return actionSummary(action, null);
    }

    /** {@code scene} names the roles the action refers to. */
    public String actionSummary(BehaviourAction action, Scene scene) {
        String value = actionValueDisplay(action, scene);
        if (value == null || value.equals("No setting required"))
            return action.type().displayName();
        return action.type().displayName() + ": " + TextUtil.abbreviateSingleLine(value, 40);
    }

    private String actionValueDisplay(BehaviourAction action) {
        return actionValueDisplay(action, null);
    }

    /**
     * {@code scene} names the roles a scene row's actions refer to; null elsewhere.
     */
    private String actionValueDisplay(BehaviourAction action, Scene scene) {
        if (action.type() == BehaviourActionType.ASK_QUESTION) {
            return action.question().prompt() + " (" + action.question().configuredOptions().size() + " answers)";
        }
        if (action.type() == BehaviourActionType.AI_TRIGGER) {
            return action.value() == null ? "No prompt" : TextUtil.abbreviateSingleLine(action.value(), 80);
        }
        if (action.type() == BehaviourActionType.OPEN_SHOP) {
            return shopGuiService.shopName(action.value());
        }
        if (action.type() == BehaviourActionType.START_COMBAT) {
            String roleId = SceneRole.referencedId(action.value()).orElse(null);
            if (roleId == null)
                return "Attacks the triggering entity";
            if (scene == null)
                return "Attacks a scene role (only inside its scene)";
            return scene.findRole(roleId).map(role -> "Attacks " + sceneRoleName(role))
                    .orElse("Attacks a removed role (does nothing)");
        }
        if (action.type() == BehaviourActionType.GIVE_ITEM) {
            return giveItemEditor.summary(GiveItem.fromStored(action.value()), scene);
        }
        if (!action.type().requiresValue() || action.value() == null) {
            return "No setting required";
        }
        if (action.type() == BehaviourActionType.MOVE_TO || action.type() == BehaviourActionType.TELEPORT_TO) {
            String linkedKey = LocationLink.key(action.value()).orElse(null);
            if (linkedKey != null) {
                return locationRepository.find(linkedKey).map(named -> "Location '" + named.displayName() + "'")
                        .orElse("Missing location '" + linkedKey + "'");
            }
            return ActionLocation.parse(action.value()).map(ActionLocation::display).orElse("Invalid waypoint");
        }
        if (action.type() == BehaviourActionType.USE_ABILITY) {
            return abilitiesGuiService.abilityName(action.value());
        }
        if (action.type() == BehaviourActionType.WAIT) {
            return action.value() + " seconds";
        }
        if (action.type() == BehaviourActionType.START_SCENE || action.type() == BehaviourActionType.STOP_SCENE) {
            return sceneRepository.find(action.value()).map(started -> "Scene '" + started.getDisplayName() + "'")
                    .orElse("Missing scene '" + action.value() + "'");
        }
        if (action.type() == BehaviourActionType.CHANGE_FIGHT_OPTIONS) {
            return FightOptions.fromStored(action.value()).displayName();
        }
        if (action.type() == BehaviourActionType.PLAYER_TASK) {
            return taskEditor == null ? "Player task" : taskEditor.summary(PlayerTask.fromStored(action.value()));
        }
        return action.value();
    }

    private List<String> actionSummaryLore(List<String> introduction, List<BehaviourAction> actions) {
        List<String> lore = new ArrayList<>(introduction);
        lore.add("");
        if (actions.isEmpty()) {
            lore.add(LegacyText.DARK_GRAY + "No actions configured");
            return lore;
        }
        for (int index = 0; index < actions.size(); index++) {
            BehaviourAction action = actions.get(index);
            boolean showValue = action.type() == BehaviourActionType.ASK_QUESTION
                    || action.type() == BehaviourActionType.AI_TRIGGER || action.type().requiresValue();
            String summary = LegacyText.GRAY + Integer.toString(index + 1) + ". " + LegacyText.WHITE
                    + action.type().displayName()
                    + (showValue ? LegacyText.GRAY + ": " + LegacyText.WHITE + actionValueDisplay(action) : "");
            lore.add(summary);
        }
        return lore;
    }

    private String reactionDescription(AttackReaction reaction) {
        return switch (reaction) {
            case IGNORE -> "does not react when attacked";
            case FLEE -> "runs away after taking damage";
            case FIGHT_BACK -> "attacks whoever damages it";
            case HUNTING -> "hunts enabled types on sight and fights back";
        };
    }

    private String formatLocation(Location location) {
        if (location == null || location.getWorld() == null) {
            return "Not set";
        }
        return location.getWorld().getName() + " " + location.getBlockX() + ", " + location.getBlockY() + ", "
                + location.getBlockZ();
    }

    private String formatLocation(dev.blockfolk.model.StoredLocation location) {
        if (location == null)
            return "Not set";
        return location.worldName() + " " + (int) Math.floor(location.x()) + ", " + (int) Math.floor(location.y())
                + ", " + (int) Math.floor(location.z())
                + (Bukkit.getWorld(location.worldName()) == null ? " (world unloaded)" : "");
    }

    private record MainHolder(int page) implements GuiHolder {
    }

    private static final class ReorderHolder extends ReorderSupport.ReorderState {

        private final int returnPage;

        private ReorderHolder(List<String> keys, int returnPage) {
            super(keys);
            this.returnPage = returnPage;
        }
    }

    private record EditorHolder(String key) implements GuiHolder {
    }

    private record PropertiesHolder(String key) implements GuiHolder {
    }

    private record SpecialAttacksHolder(String key, FightOptionsActionHolder action) {
    }

    private record FightingHolder(String key) implements GuiHolder {
    }

    private record TargetsHolder(String key) implements GuiHolder {
    }

    private record FightOptionsActionHolder(ActionPickerHolder definitionAction,
            RoutePointActionPickerHolder routeAction, QuestionBranchPickerHolder questionAction,
            FightOptions options) implements GuiHolder {

        static FightOptionsActionHolder definition(ActionPickerHolder action, FightOptions options) {
            return new FightOptionsActionHolder(action, null, null, options);
        }

        static FightOptionsActionHolder route(RoutePointActionPickerHolder action, FightOptions options) {
            return new FightOptionsActionHolder(null, action, null, options);
        }

        static FightOptionsActionHolder question(QuestionBranchPickerHolder action, FightOptions options) {
            return new FightOptionsActionHolder(null, null, action, options);
        }

        FightOptionsActionHolder withOptions(FightOptions updated) {
            return new FightOptionsActionHolder(definitionAction, routeAction, questionAction, updated);
        }

    }

    private record EquipmentHolder(String key, int fingerprint) implements GuiHolder {
    }

    /** {@code order} is the variants as shown, so clicks match their icons. */
    private record InstancesHolder(String key, int page, List<UUID> order) implements GuiHolder {
    }

    /** Preset behaviour, or a variant's when {@code variantId} is set. */
    private record BehaviourHolder(String key, UUID variantId, int page) implements GuiHolder {
    }

    private record SceneRoleHolder(String sceneKey, String roleId, int page) implements GuiHolder {
    }

    private record SceneBeatHolder(String sceneKey, String roleId, String beatId) implements GuiHolder {
    }

    /**
     * One action of a behaviour or scene row. {@code inPlace}: its settings are
     * being edited with a middle-click, so backing out returns to the row instead
     * of to the action picker.
     */
    private record ActionPickerHolder(String key, BehaviourEvent event, ActionLaneRef lane, int actionIndex, int page,
            boolean inPlace) implements GuiHolder {
        ActionPickerHolder(String key, BehaviourEvent event, ActionLaneRef lane, int actionIndex, int page) {
            this(key, event, lane, actionIndex, page, false);
        }
    }

    private interface WaypointToolSession {
        BehaviourActionType type();
        UUID token();
    }

    private record WaypointSession(ActionPickerHolder action, BehaviourActionType type,
            UUID token) implements WaypointToolSession {

    }

    private record RoutePointActionsHolder(String routeKey, RoutePoint point) implements GuiHolder {
    }

    private record RoutePointActionPickerHolder(String routeKey, RoutePoint point,
            int actionIndex) implements GuiHolder {
    }

    private record RoutePointAnimationPickerHolder(String routeKey, RoutePoint point,
            int actionIndex) implements GuiHolder {
    }

    private record RoutePointValuePickerHolder(String routeKey, RoutePoint point, int actionIndex,
            BehaviourValuePickerType pickerType, String folder, int page) implements GuiHolder {
    }

    private record RouteActionWaypointSession(RoutePointActionPickerHolder action, BehaviourActionType type,
            UUID token) implements WaypointToolSession {

    }

    private record QuestionWaypointSession(QuestionBranchPickerHolder action, BehaviourActionType type,
            UUID token) implements WaypointToolSession {

    }

    private record SavedLocationPickerHolder(UUID token, String folder, int page) implements GuiHolder {
    }

    private record AnimationPickerHolder(String key, BehaviourEvent event, ActionLaneRef lane, int actionIndex,
            int page) implements GuiHolder {
    }

    private record BehaviourValuePickerHolder(String key, BehaviourEvent event, ActionLaneRef lane, int actionIndex,
            int behaviourPage, BehaviourValuePickerType pickerType, String folder, int valuePage,
            boolean inPlace) implements GuiHolder {
    }

    private record QuestionTarget(String definitionKey, BehaviourEvent event, ActionLaneRef lane, String routeKey,
            RoutePoint point, int actionIndex, int page) {
        static QuestionTarget definition(String key, BehaviourEvent event, ActionLaneRef lane, int actionIndex,
                int page) {
            return new QuestionTarget(key, event, lane, null, null, actionIndex, page);
        }

        static QuestionTarget route(String routeKey, RoutePoint point, int actionIndex) {
            return new QuestionTarget(null, null, null, routeKey, point, actionIndex, 0);
        }
    }

    private record QuestionEditorHolder(QuestionTarget target) implements GuiHolder {
    }

    private record QuestionBranchPickerHolder(QuestionTarget target, int optionIndex,
            int actionIndex) implements GuiHolder {
    }

    private record QuestionBranchRoutePickerHolder(QuestionBranchPickerHolder action, String folder,
            int page) implements GuiHolder {
    }

    private record QuestionBranchAnimationPickerHolder(QuestionTarget target, int optionIndex,
            int actionIndex) implements GuiHolder {
    }

    private record BehaviourPickerOption(String value, String label, ItemStack icon, List<String> lore,
            boolean folder) {

    }

    @FunctionalInterface
    public interface RouteEditor {
        /**
         * Starts editing {@code route} in the world; {@code onFinished} runs when the
         * player is done (null opens the Routes menu).
         */
        void edit(Player player, NpcRoute route, Consumer<Player> onFinished);
    }

    @FunctionalInterface
    public interface RouteCreator {
        /** {@code zoneGroup}: the group a zone named without one lands in. */
        void create(Player player, String ownerKey, boolean zone, String zoneGroup, Consumer<NpcRoute> onCreated,
                Consumer<Player> onFinished);
    }

    /** Links the action editor with the scene menus. */
    public interface SceneNavigation {
        void openScenes(Player player);

        /** Opens only the scenes in which the preset plays a role. */
        void openScenesFor(Player player, String presetKey);

        /** Opens the scene's script: its beats and roles. */
        void openScript(Player player, String sceneKey);

        void choosePreset(Player player, String sceneKey, String roleId);

        void createScene(Player player, Consumer<Scene> onCreated, Runnable onCancel);
    }

    private enum BehaviourValuePickerType {
        ROUTE(BehaviourActionType.SET_ROUTE, "Select Route",
                "Create a route or zone with the buttons below"), WALK_SPEED(BehaviourActionType.SET_WALK_SPEED,
                        "Select Walk Speed",
                        "No walking speeds are available"), SCENE_START(BehaviourActionType.START_SCENE,
                                "Select Scene to Start", "Create a scene first"), SCENE_STOP(
                                        BehaviourActionType.STOP_SCENE, "Select Scene to Stop",
                                        "Create a scene first"), COMBAT_TARGET(BehaviourActionType.START_COMBAT,
                                                "Choose Combat Target", "No other roles in this scene");

        private final BehaviourActionType actionType;
        private final String title;
        private final String emptyMessage;

        BehaviourValuePickerType(BehaviourActionType actionType, String title, String emptyMessage) {
            this.actionType = actionType;
            this.title = title;
            this.emptyMessage = emptyMessage;
        }

        BehaviourActionType actionType() {
            return actionType;
        }

        String title() {
            return title;
        }

        String emptyMessage() {
            return emptyMessage;
        }
    }

    private record ConfirmationHolder(String key, ConfirmationAction action, int returnPage, boolean returnToEditor,
            UUID instanceId) implements GuiHolder {
    }

    private enum ConfirmationAction {
        DELETE_DEFINITION, DELETE_INSTANCES, DELETE_INSTANCE
    }
}
