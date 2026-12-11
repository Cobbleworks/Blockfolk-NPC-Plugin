package dev.blockfolk.gui;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.block.Block;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitTask;

import dev.blockfolk.input.ChatInputService;
import dev.blockfolk.model.ActionLocation;
import dev.blockfolk.model.LocationLink;
import dev.blockfolk.model.NamedLocation;
import dev.blockfolk.model.NpcDefinition;
import dev.blockfolk.model.PlayerTask;
import dev.blockfolk.model.Scene;
import dev.blockfolk.model.SceneRole;
import dev.blockfolk.repository.LocationRepository;
import dev.blockfolk.repository.NpcDefinitionRepository;
import dev.blockfolk.repository.SceneRepository;
import dev.blockfolk.runtime.DeliveryItem;
import dev.blockfolk.runtime.PlayerTaskText;
import dev.blockfolk.util.LegacyText;
import dev.blockfolk.util.UiText;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;

/**
 * The editor of a Player Task action: what kind of task, its target, how many,
 * and the text the player reads. Every change is saved at once.
 */
public final class PlayerTaskGuiService implements Listener {

    private static final int PREVIEW_SLOT = 4;
    private static final int KIND_SLOT = 10;
    private static final int TARGET_SLOT = 12;
    private static final int NPC_SLOT = 13;
    private static final int AMOUNT_SLOT = 14;
    private static final int TEXT_SLOT = 16;
    private static final int BACK_SLOT = 22;
    private static final long BLOCK_PICK_TIMEOUT_TICKS = 60L * 20L;
    private static final List<String> COMMON_MOBS = List.of("zombie", "skeleton", "spider", "creeper", "pillager",
            "any");

    private final Plugin plugin;
    private final ChatInputService input;
    private final NpcDefinitionRepository definitions;
    private final SceneRepository scenes;
    private final LocationRepository locations;
    private final PlayerTaskText text;
    private final Map<UUID, BlockPick> blockPicks = new HashMap<>();

    public PlayerTaskGuiService(Plugin plugin, ChatInputService input, NpcDefinitionRepository definitions,
            SceneRepository scenes, LocationRepository locations, PlayerTaskText text) {
        this.plugin = plugin;
        this.input = input;
        this.definitions = definitions;
        this.scenes = scenes;
        this.locations = locations;
        this.text = text;
    }

    private record EditorHolder(PlayerTask task, String sceneKey, String roleId, Consumer<PlayerTask> save,
            Consumer<Player> back) implements InventoryHolder {

        @Override
        public Inventory getInventory() {
            return null;
        }

        EditorHolder with(PlayerTask updated) {
            return new EditorHolder(updated, sceneKey, roleId, save, back);
        }
    }

    private record BlockPick(Consumer<Block> picked, Runnable cancelled, BukkitTask timeout) {
    }

    /** The NPC list for a Defeat task's enemy. */
    private record EnemyPickerHolder(EditorHolder editor, int page) implements InventoryHolder {

        @Override
        public Inventory getInventory() {
            return null;
        }
    }

    private static final int ENEMY_PAGE_SIZE = 45;
    private static final int ENEMY_ANY_SLOT = 47;
    private static final int ENEMY_TYPE_SLOT = 51;

    /**
     * Opens the editor; {@code save} receives every change, {@code back} returns to
     * the action row. {@code roleId} is the role giving the task.
     */
    public void edit(Player player, PlayerTask task, String sceneKey, String roleId, Consumer<PlayerTask> save,
            Consumer<Player> back) {
        open(player, new EditorHolder(task, sceneKey, roleId, save, back));
    }

    /** One line for action rows and the scene script. */
    public String summary(PlayerTask task) {
        String base;
        if (task.text() != null) {
            base = "\"" + task.text() + "\"";
        } else {
            String npc = PlayerTask.presetKey(task.npc()).map(text::presetName)
                    .or(() -> PlayerTask.roleId(task.npc()).map(text::presetName)).orElse("this NPC");
            base = switch (task.kind()) {
                case GO_TO -> "Go to " + text.locationName(task.target());
                case KILL -> "Defeat " + text.killName(task.target(), null);
                case DELIVER -> "Bring " + text.itemName(task.target()) + " to " + npc;
                case TALK -> "Talk to " + npc;
                case USE_BLOCK -> "Use the " + text.blockName(task.target());
            };
        }
        if (task.countsAmount() && task.amount() > 1)
            base += " ×" + task.amount();
        return task.isComplete() ? base : base + " (not set up)";
    }

    // ------------------------------------------------------------------ menu

    private void open(Player player, EditorHolder holder) {
        PlayerTask task = holder.task();
        Inventory inventory = Bukkit.createInventory(holder, 27, UiText.title("Player Task"));
        inventory.setItem(PREVIEW_SLOT, preview(holder));
        List<GuiItems.Option> kinds = java.util.Arrays.stream(PlayerTask.Kind.values())
                .map(kind -> new GuiItems.Option(kindMaterial(kind), kind.displayName(), kind.summary())).toList();
        inventory.setItem(KIND_SLOT,
                GuiItems.cycle("Task", kinds, task.kind().ordinal(), List.of("Changing the kind clears its target")));
        ItemStack target = targetItem(holder);
        if (target != null)
            inventory.setItem(TARGET_SLOT, target);
        if (task.namesNpc())
            inventory.setItem(NPC_SLOT, npcItem(holder));
        if (task.countsAmount())
            inventory.setItem(AMOUNT_SLOT, numberItem(Material.HOPPER, "Amount", task.amount(),
                    task.kind() == PlayerTask.Kind.KILL ? "How many to defeat" : "How many items to hand over"));
        else if (task.kind() == PlayerTask.Kind.GO_TO)
            inventory.setItem(AMOUNT_SLOT, numberItem(Material.SNOWBALL, "Radius", task.radius(),
                    "Blocks from the place that count as there"));
        inventory.setItem(TEXT_SLOT, textItem(holder));
        inventory.setItem(BACK_SLOT, GuiItems.back("the action row"));
        player.openInventory(inventory);
    }

    private ItemStack preview(EditorHolder holder) {
        PlayerTask task = holder.task();
        List<String> lore = new ArrayList<>();
        lore.add(LegacyText.WHITE + "▸ " + text.describe(task, holder.sceneKey(), holder.roleId())
                + (task.countsAmount() && task.amount() > 1 ? LegacyText.GOLD + " 0/" + task.amount() : ""));
        lore.add("");
        lore.add(LegacyText.GRAY + "The scene's player sees this in their");
        lore.add(LegacyText.GRAY + "sidebar. This row waits until it is done;");
        lore.add(LegacyText.GRAY + "a beat that waits for everyone waits too.");
        lore.add(LegacyText.GRAY + "When the beat moves on or the scene ends");
        lore.add(LegacyText.GRAY + "first, the task runs out.");
        lore.add(LegacyText.DARK_GRAY + "Players drop it with /bf task dismiss,");
        lore.add(LegacyText.DARK_GRAY + "which cancels the scene.");
        if (!task.isComplete()) {
            lore.add("");
            lore.add(LegacyText.RED + "Choose a target: until then the task is skipped.");
        }
        return GuiItems.item(Material.MAP, "Sidebar Preview", lore);
    }

    private static Material kindMaterial(PlayerTask.Kind kind) {
        return switch (kind) {
            case GO_TO -> Material.COMPASS;
            case KILL -> Material.IRON_SWORD;
            case DELIVER -> Material.CHEST;
            case TALK -> Material.PLAYER_HEAD;
            case USE_BLOCK -> Material.LEVER;
        };
    }

    private ItemStack targetItem(EditorHolder holder) {
        PlayerTask task = holder.task();
        String unset = LegacyText.RED + "Not chosen yet";
        return switch (task.kind()) {
            case GO_TO -> GuiItems.item(Material.RECOVERY_COMPASS, "Place",
                    List.of(task.target() == null ? unset : LegacyText.WHITE + text.locationName(task.target()), "",
                            GuiItems.hint("Left-click", "right-click a block or location marker"),
                            GuiItems.hint("Right-click", "use where you stand"),
                            GuiItems.hint("Shift-click", "choose a saved location")));
            case KILL -> enemyIcon(holder,
                    GuiItems.item(enemyPreset(holder) == null ? Material.ZOMBIE_HEAD : Material.PLAYER_HEAD, "Enemy",
                            List.of(LegacyText.WHITE + text.killName(task.target(), holder.sceneKey()), "",
                                    LegacyText.GRAY + "A mob type, a role of this scene,",
                                    LegacyText.GRAY + "or any NPC. Other NPCs never count",
                                    LegacyText.GRAY + "Mobs must be killed by the player,",
                                    LegacyText.GRAY + "a chosen NPC counts however it dies",
                                    GuiItems.hint("Left-click", "choose an NPC"),
                                    GuiItems.hint("Shift-click", "type a mob type"),
                                    GuiItems.hint("Right-click", "any hostile mob"))));
            case DELIVER -> {
                ItemStack sample = DeliveryItem.sample(task.target());
                yield GuiItems.item(sample == null ? new ItemStack(Material.BUNDLE) : sample, LegacyText.GOLD + "Item",
                        List.of(sample == null ? unset : LegacyText.WHITE + text.itemName(task.target()), "",
                                sample == null
                                        ? LegacyText.GRAY + "Pick the item the player brings"
                                        : matchLine(task.target()),
                                GuiItems.hint("Click", "choose from your inventory"),
                                GuiItems.hint("Shift-click", "type an item name")));
            }
            case USE_BLOCK -> GuiItems.item(Material.LEVER, "Block",
                    List.of(PlayerTaskText.blockTarget(task.target()).map(target -> LegacyText.WHITE + target.display())
                            .orElse(unset), "", LegacyText.GRAY + "Right-clicking it counts; so does",
                            LegacyText.GRAY + "stepping on a pressure plate",
                            GuiItems.hint("Click", "right-click the block in the world")));
            case TALK -> null;
        };
    }

    /** The NPC preset a Defeat task names, directly or through a scene role. */
    private NpcDefinition enemyPreset(EditorHolder holder) {
        String target = holder.task().target();
        String presetKey = PlayerTask.presetKey(target)
                .or(() -> PlayerTask.roleId(target).flatMap(role -> rolePreset(holder.sceneKey(), role))).orElse(null);
        return presetKey == null ? null : definitions.find(presetKey).orElse(null);
    }

    /** Shows the chosen NPC's head on the Enemy button. */
    private ItemStack enemyIcon(EditorHolder holder, ItemStack icon) {
        NpcDefinition preset = enemyPreset(holder);
        return preset == null ? icon : NpcHeadUtil.applySkin(icon, preset);
    }

    private ItemStack npcItem(EditorHolder holder) {
        List<NpcChoice> choices = npcChoices(holder);
        int selected = selectedChoice(choices, holder.task().npc());
        List<String> lore = new ArrayList<>();
        for (int index = 0; index < choices.size(); index++)
            lore.add((index == selected ? LegacyText.WHITE + GuiItems.MARKER : LegacyText.DARK_GRAY + GuiItems.UNMARKED)
                    + choices.get(index).name());
        lore.add("");
        lore.add(LegacyText.GRAY + (holder.task().kind() == PlayerTask.Kind.DELIVER
                ? "Who the player hands the items to"
                : "Who the player has to right-click"));
        lore.add(LegacyText.GRAY + "Scene roles: any NPC playing it in this scene");
        lore.add("");
        lore.add(LegacyText.YELLOW + "Left-click: next · Right-click: previous");
        lore.add(GuiItems.hint("Shift-click", "type any NPC's name"));
        ItemStack icon = GuiItems.item(Material.PLAYER_HEAD, "NPC: " + choices.get(selected).name(), lore);
        String presetKey = PlayerTask.presetKey(holder.task().npc())
                .or(() -> PlayerTask.roleId(holder.task().npc()).flatMap(role -> rolePreset(holder.sceneKey(), role)))
                .orElse(rolePreset(holder.sceneKey(), holder.roleId()).orElse(null));
        NpcDefinition preset = presetKey == null ? null : definitions.find(presetKey).orElse(null);
        return preset == null ? icon : NpcHeadUtil.applySkin(icon, preset);
    }

    private record NpcChoice(String value, String name) {
    }

    /** This NPC, every other role of the scene, and a typed-in preset if chosen. */
    private List<NpcChoice> npcChoices(EditorHolder holder) {
        List<NpcChoice> choices = new ArrayList<>();
        choices.add(new NpcChoice(null, "This NPC"));
        Scene scene = holder.sceneKey() == null ? null : scenes.find(holder.sceneKey()).orElse(null);
        if (scene != null) {
            for (SceneRole role : scene.getRoles()) {
                if (role.getId().equals(holder.roleId()) || role.getPresetKey() == null)
                    continue;
                choices.add(new NpcChoice(PlayerTask.ROLE_PREFIX + role.getId(),
                        text.presetName(role.getPresetKey()) + " (scene role)"));
            }
        }
        String current = holder.task().npc();
        if (current != null && choices.stream().noneMatch(choice -> current.equals(choice.value())))
            choices.add(new NpcChoice(current, PlayerTask.presetKey(current)
                    .map(key -> text.presetName(key) + " (anywhere)").orElse("Missing role")));
        return choices;
    }

    private static int selectedChoice(List<NpcChoice> choices, String value) {
        for (int index = 0; index < choices.size(); index++) {
            if (java.util.Objects.equals(choices.get(index).value(), value))
                return index;
        }
        return 0;
    }

    private java.util.Optional<String> rolePreset(String sceneKey, String roleId) {
        if (sceneKey == null || roleId == null)
            return java.util.Optional.empty();
        return scenes.find(sceneKey).flatMap(scene -> scene.findRole(roleId)).map(SceneRole::getPresetKey);
    }

    private static ItemStack numberItem(Material material, String label, int value, String description) {
        ItemStack item = GuiItems.item(material, label + ": " + value, List.of(LegacyText.GRAY + description, "",
                GuiItems.hint("Left-click", "+1 · Shift: +10"), GuiItems.hint("Right-click", "-1 · Shift: -10")));
        item.setAmount(Math.clamp(value, 1, 64));
        return item;
    }

    private ItemStack textItem(EditorHolder holder) {
        PlayerTask task = holder.task();
        return GuiItems.item(Material.NAME_TAG, "Text", List.of(
                task.text() == null
                        ? LegacyText.GRAY + "Automatic: " + LegacyText.WHITE
                                + text.generated(task, holder.sceneKey(), holder.roleId())
                        : LegacyText.WHITE + task.text(),
                "", LegacyText.GRAY + "What the player reads in chat and the sidebar",
                GuiItems.hint("Left-click", "type your own"), GuiItems.hint("Right-click", "use the automatic text")));
    }

    // ---------------------------------------------------------------- clicks

    @EventHandler
    public void onClick(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player player))
            return;
        if (!(event.getView().getTopInventory().getHolder() instanceof EditorHolder holder))
            return;
        event.setCancelled(true);
        int slot = event.getRawSlot();
        if (slot < 0 || slot >= event.getView().getTopInventory().getSize())
            return;
        PlayerTask task = holder.task();
        int direction = GuiItems.cycleDirection(event.getClick());
        switch (slot) {
            case BACK_SLOT -> holder.back().accept(player);
            case KIND_SLOT -> {
                if (direction != 0)
                    update(player, holder, task.withKind(GuiItems.step(task.kind(), direction)));
            }
            case TARGET_SLOT -> clickTarget(event, player, holder);
            case NPC_SLOT -> {
                if (!task.namesNpc())
                    return;
                if (event.isShiftClick()) {
                    requestPreset(player, holder);
                    return;
                }
                if (direction == 0)
                    return;
                List<NpcChoice> choices = npcChoices(holder);
                int next = Math.floorMod(selectedChoice(choices, task.npc()) + direction, choices.size());
                update(player, holder, task.withNpc(choices.get(next).value()));
            }
            case AMOUNT_SLOT -> {
                if (direction == 0)
                    return;
                int step = direction * (event.isShiftClick() ? 10 : 1);
                if (task.countsAmount())
                    update(player, holder, task.withAmount(task.amount() + step));
                else if (task.kind() == PlayerTask.Kind.GO_TO)
                    update(player, holder, task.withRadius(task.radius() + step));
            }
            case TEXT_SLOT -> {
                if (event.isRightClick())
                    update(player, holder, task.withText(null));
                else
                    input.request(player, "Type the task text (up to " + PlayerTask.MAX_TEXT_LENGTH + " characters):",
                            value -> update(player, holder, task.withText(value)), () -> open(player, holder));
            }
            default -> {
            }
        }
    }

    private void clickTarget(InventoryClickEvent event, Player player, EditorHolder holder) {
        PlayerTask task = holder.task();
        switch (task.kind()) {
            case GO_TO -> {
                if (event.isShiftClick())
                    requestSavedLocation(player, holder);
                else if (event.isRightClick()) {
                    org.bukkit.Location here = player.getLocation();
                    ActionLocation location = new ActionLocation(player.getWorld().getName(), here.getBlockX() + 0.5,
                            here.getBlockY(), here.getBlockZ() + 0.5);
                    update(player, holder, task.withTarget(location.serialize()));
                } else
                    pickBlock(player, "Right-click the block the player has to reach, or a location marker.", block -> {
                        NamedLocation named = locations.findAt(block).orElse(null);
                        String value = named != null
                                ? LocationLink.serialize(named.key())
                                : ActionLocation.above(block).serialize();
                        update(player, holder, task.withTarget(value));
                    }, () -> open(player, holder));
            }
            case KILL -> {
                if (event.isShiftClick())
                    requestEnemy(player, holder);
                else if (event.isRightClick())
                    update(player, holder, task.withTarget(null));
                else
                    openEnemyPicker(player, holder, 0);
            }
            case DELIVER -> {
                if (event.isShiftClick())
                    requestItem(player, holder, () -> open(player, holder), updated -> update(player, holder, updated));
                else
                    openPicker(player, holder, DeliveryItem.sample(task.target()));
            }
            case USE_BLOCK -> pickBlock(player, "Right-click the block the player has to use.",
                    block -> update(player, holder, task.withTarget(PlayerTaskText.blockValue(block))),
                    () -> open(player, holder));
            case TALK -> {
            }
        }
    }

    private void update(Player player, EditorHolder holder, PlayerTask task) {
        holder.save().accept(task);
        GuiItems.click(player);
        open(player, holder.with(task));
    }

    @EventHandler
    public void onDrag(InventoryDragEvent event) {
        InventoryHolder holder = event.getView().getTopInventory().getHolder();
        if (holder instanceof EditorHolder || holder instanceof EnemyPickerHolder)
            event.setCancelled(true);
    }

    // --------------------------------------------------------- enemy picker

    private record EnemyChoice(String value, NpcDefinition preset, String note) {
    }

    /**
     * Every role of the scene first (only the NPCs playing it in this run count),
     * then every NPC preset (any of its NPCs counts, wherever it is).
     */
    private List<EnemyChoice> enemyChoices(EditorHolder holder) {
        List<EnemyChoice> choices = new ArrayList<>();
        Scene scene = holder.sceneKey() == null ? null : scenes.find(holder.sceneKey()).orElse(null);
        if (scene != null) {
            for (SceneRole role : scene.getRoles()) {
                NpcDefinition preset = role.getPresetKey() == null
                        ? null
                        : definitions.find(role.getPresetKey()).orElse(null);
                if (preset != null)
                    choices.add(new EnemyChoice(PlayerTask.ROLE_PREFIX + role.getId(), preset,
                            role.getId().equals(holder.roleId()) ? "Scene role (gives this task)" : "Scene role"));
            }
        }
        for (NpcDefinition preset : definitions.findAll())
            choices.add(new EnemyChoice(PlayerTask.NPC_PREFIX + preset.getKey(), preset, "Anywhere"));
        return choices;
    }

    private void openEnemyPicker(Player player, EditorHolder editor, int requestedPage) {
        List<EnemyChoice> choices = enemyChoices(editor);
        int pages = Math.max(1, (choices.size() + ENEMY_PAGE_SIZE - 1) / ENEMY_PAGE_SIZE);
        int page = Math.clamp(requestedPage, 0, pages - 1);
        Inventory inventory = Bukkit.createInventory(new EnemyPickerHolder(editor, page), 54,
                UiText.title("Enemy to Defeat"));
        String current = editor.task().target();
        int from = page * ENEMY_PAGE_SIZE;
        for (int index = from; index < Math.min(from + ENEMY_PAGE_SIZE, choices.size()); index++) {
            EnemyChoice choice = choices.get(index);
            boolean role = choice.value().startsWith(PlayerTask.ROLE_PREFIX);
            List<String> lore = new ArrayList<>();
            lore.add((role ? LegacyText.AQUA : LegacyText.GRAY) + choice.note());
            lore.add(LegacyText.DARK_GRAY + "Key: " + choice.preset().getKey());
            lore.add("");
            if (role) {
                lore.add(LegacyText.GRAY + "Counts the NPCs playing this");
                lore.add(LegacyText.GRAY + "role in this scene run only");
            } else {
                lore.add(LegacyText.GRAY + "Counts any NPC of this preset,");
                lore.add(LegacyText.GRAY + "in a scene or not");
            }
            lore.add("");
            boolean selected = choice.value().equals(current);
            lore.add(selected ? LegacyText.GREEN + "Chosen now" : GuiItems.hint("Click", "choose"));
            ItemStack icon = NpcHeadUtil.applySkin(
                    GuiItems.item(Material.PLAYER_HEAD, choice.preset().getDisplayName(), lore), choice.preset());
            inventory.setItem(index - from, selected ? GuiItems.glint(icon) : icon);
        }
        if (choices.isEmpty())
            inventory.setItem(22, GuiItems.empty("No NPC Presets", "Create an NPC preset first"));
        if (page > 0)
            inventory.setItem(GuiItems.PREVIOUS_SLOT, GuiItems.previousPage(page, pages));
        inventory.setItem(ENEMY_ANY_SLOT,
                GuiItems.item(Material.ZOMBIE_HEAD, "Any Hostile Mob",
                        List.of(LegacyText.GRAY + "Zombies, skeletons, creepers...",
                                LegacyText.GRAY + "NPCs never count", "",
                                current == null ? LegacyText.GREEN + "Chosen now" : GuiItems.hint("Click", "choose"))));
        inventory.setItem(GuiItems.BACK_SLOT, GuiItems.back("the Player Task"));
        inventory.setItem(ENEMY_TYPE_SLOT, GuiItems.item(Material.OAK_SIGN, "Type a Mob Type",
                List.of(LegacyText.GRAY + "Such as zombie or pillager", "", GuiItems.hint("Click", "type it"))));
        if (page + 1 < pages)
            inventory.setItem(GuiItems.NEXT_SLOT, GuiItems.nextPage(page, pages));
        GuiLayout.fillMainBar(inventory);
        player.openInventory(inventory);
    }

    @EventHandler
    public void onEnemyPickerClick(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)
                || !(event.getView().getTopInventory().getHolder() instanceof EnemyPickerHolder holder))
            return;
        event.setCancelled(true);
        EditorHolder editor = holder.editor();
        int slot = event.getRawSlot();
        switch (slot) {
            case GuiItems.BACK_SLOT -> open(player, editor);
            case GuiItems.PREVIOUS_SLOT -> openEnemyPicker(player, editor, holder.page() - 1);
            case GuiItems.NEXT_SLOT -> openEnemyPicker(player, editor, holder.page() + 1);
            case ENEMY_ANY_SLOT -> update(player, editor, editor.task().withTarget(null));
            case ENEMY_TYPE_SLOT -> requestEnemy(player, editor);
            default -> {
                if (slot < 0 || slot >= ENEMY_PAGE_SIZE)
                    return;
                List<EnemyChoice> choices = enemyChoices(editor);
                int index = holder.page() * ENEMY_PAGE_SIZE + slot;
                if (index < choices.size())
                    update(player, editor, editor.task().withTarget(choices.get(index).value()));
            }
        }
    }

    // -------------------------------------------------------------- typed in

    private void requestEnemy(Player player, EditorHolder holder) {
        input.request(player, "Type a mob type (such as zombie) or the name of an NPC preset:", COMMON_MOBS, value -> {
            String typed = value.trim().toLowerCase(Locale.ROOT).replace(' ', '_');
            if (typed.startsWith("minecraft:"))
                typed = typed.substring("minecraft:".length());
            if (typed.equals("any") || typed.equals("hostile")) {
                update(player, holder, holder.task().withTarget(null));
                return;
            }
            EntityType type = typed.matches("[a-z0-9_]+")
                    ? Registry.ENTITY_TYPE.get(NamespacedKey.minecraft(typed))
                    : null;
            if (type != null && type.isAlive()) {
                update(player, holder, holder.task().withTarget(type.getKey().getKey()));
                return;
            }
            List<NpcDefinition> presets = definitions.findByNameOrKey(value);
            if (presets.size() == 1) {
                update(player, holder, holder.task().withTarget(PlayerTask.NPC_PREFIX + presets.getFirst().getKey()));
                return;
            }
            player.sendMessage(UiText.error("No mob type or NPC is called '" + value + "'."));
            open(player, holder);
        }, () -> open(player, holder));
    }

    /** Asks for an item type; {@code picked} receives the task with it. */
    private void requestItem(Player player, EditorHolder holder, Runnable reopen, Consumer<PlayerTask> picked) {
        input.request(player, "Type the item to deliver (such as wheat):", value -> {
            Material material = Material.matchMaterial(value.trim().replace(' ', '_'));
            if (material == null || !material.isItem() || material.isAir()) {
                player.sendMessage(UiText.error("There is no item called '" + value + "'."));
                reopen.run();
                return;
            }
            picked.accept(holder.task().withTarget(DeliveryItem.typeValue(material)));
        }, reopen);
    }

    // ---------------------------------------------------------- item picker

    /**
     * The menu for a Deliver task's item: click an item in your own inventory to
     * choose it, then choose whether only that exact item counts or any item of its
     * type. {@code sample} is the last item picked, so switching to "any of this
     * type" and back keeps its name and enchantments.
     */
    private void openPicker(Player player, EditorHolder editor, ItemStack sample) {
        String target = editor.task().target();
        ItemPickerMenu.Button match = sample == null
                ? null
                : new ItemPickerMenu.Button(GuiItems.cycle("Counts", List.of(
                        new GuiItems.Option(Material.NAME_TAG, "This exact item", "same name, enchantments and data"),
                        new GuiItems.Option(Material.CHEST,
                                "Any " + PlayerTaskText.pretty(sample.getType().getKey().getKey()),
                                "only the type matters")),
                        DeliveryItem.isExact(target) ? 0 : 1, List.of("Only the amount may differ")),
                        (clicker, event) -> {
                            if (GuiItems.cycleDirection(event.getClick()) == 0)
                                return;
                            String switched = DeliveryItem.isExact(target)
                                    ? DeliveryItem.typeValue(sample.getType())
                                    : DeliveryItem.exactValue(sample);
                            savePicked(clicker, editor, editor.task().withTarget(switched), sample);
                        });
        ItemPickerMenu.Button typed = new ItemPickerMenu.Button(
                GuiItems.item(Material.OAK_SIGN, "Type a Name",
                        List.of(LegacyText.GRAY + "For an item you do not have,", LegacyText.GRAY + "such as wheat", "",
                                GuiItems.hint("Click", "type an item name"))),
                (clicker, event) -> requestItem(clicker, editor, () -> openPicker(clicker, editor, sample),
                        updated -> savePicked(clicker, editor, updated, DeliveryItem.sample(updated.target()))));
        ItemPickerMenu.open(player,
                new ItemPickerMenu.Request("Delivery Item", sample, sample == null ? null : text.itemName(target),
                        List.of(matchLine(target)), match, typed,
                        (clicker, picked) -> savePicked(clicker, editor,
                                editor.task()
                                        .withTarget(DeliveryItem.isSpecial(picked)
                                                ? DeliveryItem.exactValue(picked)
                                                : DeliveryItem.typeValue(picked.getType())),
                                picked),
                        clicker -> open(clicker, editor), "the Player Task"));
    }

    private void savePicked(Player player, EditorHolder editor, PlayerTask task, ItemStack sample) {
        editor.save().accept(task);
        GuiItems.click(player);
        openPicker(player, editor.with(task), sample);
    }

    private static String matchLine(String target) {
        return DeliveryItem.isExact(target)
                ? LegacyText.GRAY + "Only this exact item counts"
                : LegacyText.GRAY + "Any item of this type counts";
    }

    private void requestPreset(Player player, EditorHolder holder) {
        input.request(player, "Type the name of the NPC:", value -> {
            List<NpcDefinition> presets = definitions.findByNameOrKey(value);
            if (presets.size() != 1) {
                player.sendMessage(UiText.error(presets.isEmpty()
                        ? "No NPC is called '" + value + "'."
                        : "Several NPCs answer to '" + value + "'; use its key."));
                open(player, holder);
                return;
            }
            update(player, holder, holder.task().withNpc(PlayerTask.NPC_PREFIX + presets.getFirst().getKey()));
        }, () -> open(player, holder));
    }

    private void requestSavedLocation(Player player, EditorHolder holder) {
        List<String> names = locations.findAll().stream().limit(8).map(NamedLocation::displayName).toList();
        if (locations.findAll().isEmpty()) {
            player.sendMessage(UiText.warning("There are no saved locations yet; create one under Locations."));
            return;
        }
        input.request(player, "Type the name of a saved location:", names, value -> {
            NamedLocation named = locations.find(value).orElse(null);
            if (named == null)
                named = locations.findAll().stream().filter(location -> location.displayName().equalsIgnoreCase(value))
                        .findFirst().orElse(null);
            if (named == null) {
                player.sendMessage(UiText.error("No saved location is called '" + value + "'."));
                open(player, holder);
                return;
            }
            update(player, holder, holder.task().withTarget(LocationLink.serialize(named.key())));
        }, () -> open(player, holder));
    }

    // ---------------------------------------------------------- block picks

    private void pickBlock(Player player, String prompt, Consumer<Block> picked, Runnable cancelled) {
        cancelPick(player);
        player.closeInventory();
        UUID playerId = player.getUniqueId();
        BlockPick[] pick = new BlockPick[1];
        BukkitTask timeout = Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (blockPicks.remove(playerId, pick[0]) && player.isOnline()) {
                player.sendMessage(UiText.warning("Block selection timed out."));
                cancelled.run();
            }
        }, BLOCK_PICK_TIMEOUT_TICKS);
        pick[0] = new BlockPick(picked, cancelled, timeout);
        blockPicks.put(playerId, pick[0]);
        player.sendMessage(UiText.prompt(prompt + " ").append(Component.text("[Cancel]", NamedTextColor.RED)
                .decorate(TextDecoration.UNDERLINED).clickEvent(ClickEvent.callback(audience -> {
                    if (audience instanceof Player clicked && clicked.getUniqueId().equals(playerId))
                        Bukkit.getScheduler().runTask(plugin, () -> {
                            if (blockPicks.remove(playerId, pick[0])) {
                                pick[0].timeout().cancel();
                                cancelled.run();
                            }
                        });
                }))));
    }

    private void cancelPick(Player player) {
        BlockPick pick = blockPicks.remove(player.getUniqueId());
        if (pick != null)
            pick.timeout().cancel();
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onBlockPick(PlayerInteractEvent event) {
        BlockPick pick = blockPicks.get(event.getPlayer().getUniqueId());
        if (pick == null || event.getAction() != Action.RIGHT_CLICK_BLOCK || event.getHand() != EquipmentSlot.HAND
                || event.getClickedBlock() == null)
            return;
        event.setCancelled(true);
        blockPicks.remove(event.getPlayer().getUniqueId());
        pick.timeout().cancel();
        Block block = event.getClickedBlock();
        Bukkit.getScheduler().runTask(plugin, () -> pick.picked().accept(block));
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        cancelPick(event.getPlayer());
    }
}
