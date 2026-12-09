package dev.blockfolk.gui;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.Function;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;

import dev.blockfolk.ai.AiControlSettings;
import dev.blockfolk.ai.CharacterSection;
import dev.blockfolk.input.ChatInputService;
import dev.blockfolk.model.NpcDefinition;
import dev.blockfolk.model.NpcInstance;
import dev.blockfolk.model.NpcSkin;
import dev.blockfolk.model.StoredLocation;
import dev.blockfolk.repository.NpcDefinitionRepository;
import dev.blockfolk.runtime.NpcInstanceRegistry;
import dev.blockfolk.util.LegacyText;
import dev.blockfolk.util.ResolvedSkin;
import dev.blockfolk.util.SkinResolver;
import dev.blockfolk.util.SkinTextureUtil;
import dev.blockfolk.util.TextUtil;
import dev.blockfolk.util.UiText;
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
import net.kyori.adventure.text.format.NamedTextColor;

/**
 * Editor for one variant of a preset: a spawned instance that shares its
 * identity (name, equipment, AI settings, memories, combat) with its preset but
 * can have its own label, skin, spawn point, behaviour rows, and AI Character
 * sections. Reset to Preset drops those overrides again; a variant that has
 * drifted far enough can be detached into an NPC of its own.
 */
public final class VariantGuiService implements Listener {

    private static final int LABEL_SLOT = 10;
    private static final int SKIN_SLOT = 11;
    private static final int SPAWN_SLOT = 12;
    private static final int AI_SLOT = 14;
    private static final int BEHAVIOUR_SLOT = 15;
    private static final int TELEPORT_SLOT = 16;
    private static final int INFO_SLOT = 4;
    private static final int RESET_SLOT = 18;
    private static final int EDITOR_BACK_SLOT = 22;
    private static final int DETACH_SLOT = 26;
    private static final int MAIN_SLOT = 20;
    /** The five sections sit in slots 11-15 of the AI Character menu. */
    private static final int AI_FIRST_SECTION_SLOT = 11;
    private static final int AI_BACK_SLOT = 22;
    private static final String CONTEXT_INPUT_KEY = "context";
    private static final int CONTEXT_MAX_LENGTH = 8192;

    private final Plugin plugin;
    private final NpcDefinitionRepository definitions;
    private final NpcInstanceRegistry instances;
    private final ChatInputService input;
    private final SkinResolver skinResolver;
    private final BiConsumer<Player, NpcDefinition> openVariantList;
    private final BiConsumer<Player, NpcDefinition> openMainMenu;
    private final VariantAction openBehaviour;
    private final VariantAction beginDetach;
    private final Map<UUID, String> pendingSkinUrls = new HashMap<>();

    /** Something the variant editor hands back to the main GUI. */
    @FunctionalInterface
    public interface VariantAction {
        void run(Player player, NpcDefinition definition, NpcInstance variant);
    }

    private interface Holder extends InventoryHolder {
        String definitionKey();

        UUID instanceId();

        @Override
        default Inventory getInventory() {
            return null;
        }
    }

    private record EditorHolder(String definitionKey, UUID instanceId) implements Holder {
    }

    private record AiHolder(String definitionKey, UUID instanceId) implements Holder {
    }

    private record ResetHolder(String definitionKey, UUID instanceId) implements Holder {
    }

    public VariantGuiService(Plugin plugin, NpcDefinitionRepository definitions, NpcInstanceRegistry instances,
            ChatInputService input, SkinResolver skinResolver, BiConsumer<Player, NpcDefinition> openVariantList,
            BiConsumer<Player, NpcDefinition> openMainMenu, VariantAction openBehaviour, VariantAction beginDetach) {
        this.plugin = plugin;
        this.definitions = definitions;
        this.instances = instances;
        this.input = input;
        this.skinResolver = skinResolver;
        this.openVariantList = openVariantList;
        this.openMainMenu = openMainMenu;
        this.openBehaviour = openBehaviour;
        this.beginDetach = beginDetach;
    }

    /**
     * The name a variant is listed under: its label, else "Main" for the first of
     * its preset's variants and "Variant N" for the others. {@code index} is its
     * place in registry order, not in a sorted list.
     */
    public static String variantName(NpcInstance instance, int index) {
        if (instance.getLabel() != null)
            return instance.getLabel();
        return index <= 0 ? "Main" : "Variant " + index;
    }

    /** {@link #variantName(NpcInstance, int)} with its place looked up. */
    public String nameOf(NpcInstance instance) {
        List<NpcInstance> siblings = instances.findAll().stream()
                .filter(other -> other.getDefinitionKey().equals(instance.getDefinitionKey())).toList();
        return variantName(instance, Math.max(0, siblings.indexOf(instance)));
    }

    /**
     * Variants in the viewer's world first, nearest first; those elsewhere follow
     * in their original order.
     */
    public static <T> List<T> nearestFirst(List<T> variants, Function<T, Location> where, Location from) {
        World world = from.getWorld();
        Map<T, Double> distances = new HashMap<>();
        for (T variant : variants) {
            Location location = where.apply(variant);
            if (world != null && location != null && world.equals(location.getWorld()))
                distances.put(variant, location.distanceSquared(from));
        }
        List<T> sorted = new ArrayList<>(variants);
        sorted.sort(Comparator.comparingDouble(variant -> distances.getOrDefault(variant, Double.MAX_VALUE)));
        return sorted;
    }

    /** "12 blocks away", or the world it is in when that is not the viewer's. */
    public static String distanceText(Location where, String worldName, Location from) {
        if (where == null || where.getWorld() == null || !where.getWorld().equals(from.getWorld()))
            return "In " + worldName;
        long blocks = Math.round(where.distance(from));
        if (blocks < 2)
            return "Right here";
        return blocks + " blocks away";
    }

    /**
     * "☠ Dead · respawns in 1 min 20 s" for a variant waiting to respawn, or null
     * when it is alive.
     */
    public static String respawnLine(NpcInstance instance) {
        if (!instance.isAwaitingRespawn())
            return null;
        long seconds = (instance.getRespawnAtEpochMillis() - System.currentTimeMillis() + 999L) / 1000L;
        return LegacyText.RED + "☠ Dead" + LegacyText.GRAY + " · "
                + (seconds <= 0
                        ? "respawning"
                        : "respawns in " + SceneBeatText.seconds((int) Math.min(seconds, Integer.MAX_VALUE)));
    }

    /** One-line summaries of what a variant overrides, for list lore. */
    public List<String> overrideSummary(NpcInstance instance, NpcDefinition definition) {
        List<String> lines = new ArrayList<>();
        lines.add(LegacyText.GRAY + "Skin: "
                + (instance.hasSkinOverride()
                        ? LegacyText.AQUA + "Own skin"
                        : LegacyText.WHITE + presetSkinLabel(instance, definition)));
        lines.addAll(behaviourSummary(instance));
        lines.add(aiSummary(instance));
        return lines;
    }

    /**
     * "From preset", naming which of the preset's skins the variant wears when the
     * preset has several.
     */
    static String presetSkinLabel(NpcInstance instance, NpcDefinition definition) {
        List<NpcSkin> skins = definition.getSkins();
        if (skins.size() <= 1)
            return "From preset";
        return "From preset (skin " + (skins.indexOf(instance.presetSkin(definition)) + 1) + " of " + skins.size()
                + ")";
    }

    private static String aiSummary(NpcInstance instance) {
        int own = instance.getCharacterOverrideSections().size();
        return LegacyText.GRAY + "AI character: "
                + (own == 0
                        ? LegacyText.WHITE + "From preset"
                        : LegacyText.AQUA + own + " own section" + (own == 1 ? "" : "s"));
    }

    private static List<String> behaviourSummary(NpcInstance instance) {
        java.util.Set<dev.blockfolk.model.BehaviourEvent> own = instance.getBehaviourOverrideEvents();
        if (own.isEmpty())
            return List.of(LegacyText.GRAY + "Behaviour: " + LegacyText.WHITE + "From preset");
        List<String> lines = new ArrayList<>();
        lines.add(LegacyText.GRAY + "Own behaviour:");
        own.stream().limit(5).forEach(event -> lines.add(LegacyText.AQUA + "• " + event.displayName()
                + (instance.getBehaviourOverride(event).isEmpty() ? LegacyText.DARK_GRAY + " (nothing)" : "")));
        if (own.size() > 5)
            lines.add(LegacyText.DARK_GRAY + "… and " + (own.size() - 5) + " more");
        return lines;
    }

    public ItemStack variantIcon(NpcInstance instance, NpcDefinition definition, String name, List<String> lore) {
        return NpcHeadUtil.applySkin(GuiItems.item(Material.PLAYER_HEAD, name, lore), instance, definition);
    }

    public void open(Player player, NpcDefinition definition, NpcInstance instance) {
        String name = nameOf(instance);
        boolean main = instances.isMain(instance);
        Inventory inventory = Bukkit.createInventory(new EditorHolder(definition.getKey(), instance.getId()), 27,
                UiText.title("Variant", definition.getDisplayName() + " · " + name));

        List<String> info = new ArrayList<>();
        if (main)
            info.add(LegacyText.GOLD + "★ Main NPC");
        String respawn = respawnLine(instance);
        if (respawn != null)
            info.add(respawn);
        info.add(LegacyText.DARK_GRAY + instance.getId().toString());
        info.add(LegacyText.GRAY + formatLocation(instance.getStoredLocation()));
        info.add("");
        info.add(LegacyText.GRAY + "Shares name, equipment, AI settings, memories,");
        info.add(LegacyText.GRAY + "and combat with " + LegacyText.WHITE + definition.getDisplayName());
        info.add("");
        info.add(GuiItems.hint("Click", "open the main NPC menu"));
        inventory.setItem(INFO_SLOT, variantIcon(instance, definition, name, info));
        inventory.setItem(MAIN_SLOT, mainItem(definition, instance, main));

        inventory.setItem(LABEL_SLOT,
                GuiItems.item(Material.NAME_TAG, "Label",
                        List.of(LegacyText.WHITE + (instance.getLabel() == null ? "None" : instance.getLabel()),
                                LegacyText.DARK_GRAY + "Only admins see it, e.g. 'North Gate'", "",
                                GuiItems.hint("Click", "set label"), GuiItems.danger("Shift-right-click", "clear"))));

        List<String> skinLore = new ArrayList<>();
        skinLore.add(instance.hasSkinOverride()
                ? LegacyText.AQUA + "Own skin: " + LegacyText.WHITE + abbreviate(instance.getSkinUrl())
                : LegacyText.WHITE + presetSkinLabel(instance, definition));
        skinLore.add("");
        skinLore.add(GuiItems.hint("Click", "set this variant's skin"));
        if (instance.hasSkinOverride())
            skinLore.add(GuiItems.danger("Shift-right-click", "use the preset's skin"));
        inventory.setItem(SKIN_SLOT, variantIcon(instance, definition, "Skin", skinLore));

        inventory.setItem(SPAWN_SLOT,
                GuiItems.item(Material.RED_BED, "Spawn Point",
                        List.of(LegacyText.WHITE + formatLocation(instance.getStoredSpawnLocation()),
                                LegacyText.DARK_GRAY + "Where it stands after restarts and respawns", "",
                                GuiItems.hint("Click", "move it and its spawn point to you"))));

        inventory.setItem(AI_SLOT, aiItem(definition, instance));

        List<String> behaviourLore = new ArrayList<>(behaviourSummary(instance));
        behaviourLore.add(LegacyText.DARK_GRAY + "Own actions for chosen events, e.g. a");
        behaviourLore.add(LegacyText.DARK_GRAY + "different right-click here; the rest");
        behaviourLore.add(LegacyText.DARK_GRAY + "stays the preset's");
        behaviourLore.add("");
        behaviourLore.add(GuiItems.hint("Click", "edit this variant's behaviour"));
        ItemStack behaviourIcon = GuiItems.item(Material.WRITABLE_BOOK, "Behaviour", behaviourLore);
        inventory.setItem(BEHAVIOUR_SLOT,
                instance.getBehaviourOverrideEvents().isEmpty() ? behaviourIcon : GuiItems.glint(behaviourIcon));

        inventory.setItem(DETACH_SLOT,
                GuiItems.item(Material.SHEARS, "Detach as New NPC",
                        List.of(LegacyText.GRAY + "Turns this variant into its own NPC",
                                LegacyText.GRAY + "with its skin, spawn, behaviour, and",
                                LegacyText.GRAY + "AI character built in. It keeps today's",
                                LegacyText.GRAY + "memories but stops sharing new ones", "",
                                GuiItems.danger("Click", "detach (asks for a name)"))));

        inventory.setItem(RESET_SLOT, resetItem(instance));

        inventory.setItem(TELEPORT_SLOT, GuiItems.item(Material.ENDER_PEARL, "Teleport",
                List.of(LegacyText.GRAY + "Go to where it stands now", "", GuiItems.hint("Click", "teleport"))));
        inventory.setItem(EDITOR_BACK_SLOT, GuiItems.back("the variants"));
        player.openInventory(inventory);
    }

    private ItemStack aiItem(NpcDefinition definition, NpcInstance instance) {
        AiControlSettings preset = definition.getAiControlSettings();
        int own = instance.getCharacterOverrideSections().size();
        List<String> lore = new ArrayList<>();
        lore.add(aiSummary(instance));
        lore.add(LegacyText.DARK_GRAY + "Own Character sections for this place,");
        lore.add(LegacyText.DARK_GRAY + "e.g. local knowledge or a different job;");
        lore.add(LegacyText.DARK_GRAY + "the rest stays the preset's");
        lore.add("");
        if (!preset.enabled()) {
            lore.add(LegacyText.RED + "AI Behaviour is off for " + definition.getDisplayName());
            if (own > 0)
                lore.add(LegacyText.GRAY + "Own sections apply once it is on");
            lore.add(LegacyText.DARK_GRAY + "Turn it on in the preset's AI Behaviour menu");
            return GuiItems.item(Material.GRAY_DYE, LegacyText.GRAY + "AI Character", lore);
        }
        lore.add(GuiItems.hint("Click", "edit this variant's AI character"));
        ItemStack icon = GuiItems.item(Material.KNOWLEDGE_BOOK, "AI Character", lore);
        return own == 0 ? icon : GuiItems.glint(icon);
    }

    private ItemStack mainItem(NpcDefinition definition, NpcInstance instance, boolean main) {
        if (main)
            return GuiItems.glint(GuiItems.item(Material.NETHER_STAR, LegacyText.GOLD + "Main NPC",
                    List.of(LegacyText.GRAY + "Sneak-right-clicking it opens the",
                            LegacyText.GRAY + "main NPC menu; other variants open",
                            LegacyText.GRAY + "their own editor",
                            LegacyText.DARK_GRAY + "Make another variant main to move this")));
        String current = instances.findMain(definition.getKey()).map(this::nameOf).orElse("None");
        return GuiItems.item(Material.NETHER_STAR, "Make Main",
                List.of(LegacyText.GRAY + "Main now: " + LegacyText.WHITE + current,
                        LegacyText.DARK_GRAY + "Sneak-right-clicking the main NPC opens",
                        LegacyText.DARK_GRAY + "the main NPC menu instead of its own editor", "",
                        GuiItems.hint("Click", "make this variant the main NPC")));
    }

    private ItemStack resetItem(NpcInstance instance) {
        if (!instance.hasPresetOverrides())
            return GuiItems.item(Material.GRAY_DYE, LegacyText.GRAY + "Reset to Preset",
                    List.of(LegacyText.DARK_GRAY + "Nothing to reset: skin, behaviour,",
                            LegacyText.DARK_GRAY + "and AI character are the preset's"));
        List<String> lore = new ArrayList<>();
        lore.add(LegacyText.GRAY + "Drops this variant's own:");
        if (instance.hasSkinOverride())
            lore.add(LegacyText.AQUA + "• Skin");
        if (!instance.getBehaviourOverrideEvents().isEmpty())
            lore.add(LegacyText.AQUA + "• Behaviour (" + instance.getBehaviourOverrideEvents().size() + " event"
                    + (instance.getBehaviourOverrideEvents().size() == 1 ? "" : "s") + ")");
        if (!instance.getCharacterOverrideSections().isEmpty())
            lore.add(LegacyText.AQUA + "• AI character (" + instance.getCharacterOverrideSections().size() + " section"
                    + (instance.getCharacterOverrideSections().size() == 1 ? "" : "s") + ")");
        lore.add(LegacyText.DARK_GRAY + "Label and spawn point stay");
        lore.add("");
        lore.add(GuiItems.danger("Click", "reset (asks to confirm)"));
        return GuiItems.item(Material.WATER_BUCKET, LegacyText.GOLD + "Reset to Preset", lore);
    }

    private void openResetConfirm(Player player, NpcDefinition definition, NpcInstance instance) {
        Inventory inventory = Bukkit.createInventory(new ResetHolder(definition.getKey(), instance.getId()), 27,
                UiText.title("Reset Variant", definition.getDisplayName()));
        inventory.setItem(11,
                GuiItems.item(Material.LIME_CONCRETE, LegacyText.GREEN + "Reset to Preset",
                        List.of(LegacyText.GRAY + "Use the preset's skin, behaviour,",
                                LegacyText.GRAY + "and AI character again", "", GuiItems.danger("Click", "reset"))));
        inventory.setItem(15, GuiItems.item(Material.RED_CONCRETE, LegacyText.RED + "Cancel",
                List.of(GuiItems.hint("Click", "keep the variant as it is"))));
        player.openInventory(inventory);
    }

    private void openAi(Player player, NpcDefinition definition, NpcInstance instance) {
        Inventory inventory = Bukkit.createInventory(new AiHolder(definition.getKey(), instance.getId()), 27,
                UiText.title("Variant AI", definition.getDisplayName()));
        AiControlSettings preset = definition.getAiControlSettings();
        inventory.setItem(INFO_SLOT,
                GuiItems.item(Material.KNOWLEDGE_BOOK, "AI Character",
                        List.of(LegacyText.GRAY + "Sections written here replace the",
                                LegacyText.GRAY + "preset's for this variant only. Actions,",
                                LegacyText.GRAY + "memory, and chat settings stay the preset's", "",
                                LegacyText.DARK_GRAY + "Editing starts from the current text, so",
                                LegacyText.DARK_GRAY + "you can just add to it")));
        CharacterSection[] sections = CharacterSection.values();
        for (int index = 0; index < sections.length; index++)
            inventory.setItem(AI_FIRST_SECTION_SLOT + index, sectionItem(sections[index], preset, instance));
        inventory.setItem(AI_BACK_SLOT, GuiItems.back("the variant"));
        player.openInventory(inventory);
    }

    private ItemStack sectionItem(CharacterSection section, AiControlSettings preset, NpcInstance instance) {
        String own = instance.getCharacterOverride(section);
        String presetText = section.of(preset);
        List<String> lore = new ArrayList<>();
        lore.add(LegacyText.GRAY + section.description());
        if (own == null) {
            lore.add(LegacyText.GRAY + "From preset: "
                    + (presetText.isBlank()
                            ? LegacyText.RED + "Not configured"
                            : LegacyText.WHITE + TextUtil.abbreviateSingleLine(presetText, 40)));
        } else {
            lore.add(LegacyText.AQUA + "Own: "
                    + (own.isBlank()
                            ? LegacyText.RED + "Left out"
                            : LegacyText.WHITE + TextUtil.abbreviateSingleLine(own, 46)));
        }
        lore.add("");
        lore.add(GuiItems.hint("Click", own == null ? "write this variant's own" : "edit"));
        if (own != null)
            lore.add(GuiItems.danger("Shift-right-click", "use the preset's again"));
        ItemStack icon = GuiItems.item(sectionMaterial(section), section.displayName(), lore);
        return own == null ? icon : GuiItems.glint(icon);
    }

    private static Material sectionMaterial(CharacterSection section) {
        return switch (section) {
            case IDENTITY -> Material.NAME_TAG;
            case BEHAVIOUR -> Material.WRITABLE_BOOK;
            case GOAL -> Material.COMPASS;
            case INFORMATION -> Material.KNOWLEDGE_BOOK;
            case LIKES_DISLIKES -> Material.CAKE;
        };
    }

    private void requestSection(Player player, NpcDefinition definition, NpcInstance instance,
            CharacterSection section) {
        String definitionKey = definition.getKey();
        UUID instanceId = instance.getId();
        String value = section.of(instance.aiSettings(definition));
        ActionButton save = ActionButton.builder(Component.text("Save", NamedTextColor.GREEN))
                .action(DialogAction.customClick((view, audience) -> {
                    if (!(audience instanceof Player submitting)
                            || !submitting.getUniqueId().equals(player.getUniqueId()))
                        return;
                    String text = view.getText(CONTEXT_INPUT_KEY);
                    if (text == null)
                        return;
                    Bukkit.getScheduler().runTask(plugin, () -> {
                        NpcDefinition currentDefinition = definitions.find(definitionKey).orElse(null);
                        NpcInstance current = instances.findById(instanceId).orElse(null);
                        if (currentDefinition == null || current == null || !submitting.isOnline())
                            return;
                        // Text matching the preset's is no override at all, so later
                        // preset edits keep reaching this variant.
                        boolean samePreset = text.trim().equals(section.of(currentDefinition.getAiControlSettings()));
                        current.setCharacterOverride(section, samePreset ? null : text);
                        instances.save(current);
                        submitting.sendMessage(samePreset
                                ? UiText.info(section.displayName() + " matches the preset's, so it follows the"
                                        + " preset again.")
                                : UiText.success("Saved this variant's " + section.displayName() + "."));
                        openAi(submitting, currentDefinition, current);
                    });
                }, ClickCallback.Options.builder().uses(1).build())).build();
        ActionButton cancel = ActionButton.builder(Component.text("Cancel", NamedTextColor.RED)).build();
        List<DialogBody> body = List.of(DialogBody.plainMessage(Component.text("Only this variant uses this text. "
                + "It starts as the current text, so you can add local knowledge or rewrite it. "
                + "Empty it to leave the section out here."), 400));
        Dialog dialog = Dialog.create(builder -> builder.empty()
                .base(DialogBase.builder(Component.text(section.displayName() + " (variant)")).canCloseWithEscape(true)
                        .afterAction(DialogBase.DialogAfterAction.CLOSE).body(body)
                        .inputs(List.of(DialogInput.text(CONTEXT_INPUT_KEY, Component.text("AI prompt")).width(400)
                                .initial(value).maxLength(Math.max(CONTEXT_MAX_LENGTH, value.length()))
                                .multiline(TextDialogInput.MultilineOptions.create(null, 160)).build()))
                        .build())
                .type(DialogType.confirmation(save, cancel)));
        player.showDialog(dialog);
    }

    @EventHandler
    public void onClick(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)
                || !(event.getView().getTopInventory().getHolder() instanceof Holder holder))
            return;
        event.setCancelled(true);
        int slot = event.getRawSlot();
        if (slot < 0 || slot >= event.getView().getTopInventory().getSize())
            return;
        NpcDefinition definition = definitions.find(holder.definitionKey()).orElse(null);
        NpcInstance instance = instances.findById(holder.instanceId()).orElse(null);
        if (definition == null) {
            player.closeInventory();
            return;
        }
        if (instance == null) {
            player.sendMessage(UiText.warning("That variant no longer exists."));
            openVariantList.accept(player, definition);
            return;
        }
        switch (holder) {
            case EditorHolder ignored -> onEditorClick(event, player, definition, instance, slot);
            case AiHolder ignored -> onAiClick(event, player, definition, instance, slot);
            case ResetHolder ignored -> onResetClick(player, definition, instance, slot);
            default -> {
            }
        }
    }

    @EventHandler
    public void onDrag(InventoryDragEvent event) {
        if (event.getView().getTopInventory().getHolder() instanceof Holder)
            event.setCancelled(true);
    }

    private void onEditorClick(InventoryClickEvent event, Player player, NpcDefinition definition, NpcInstance instance,
            int slot) {
        Runnable reopen = () -> reopen(player, definition.getKey(), instance.getId());
        boolean reset = event.getClick() == ClickType.SHIFT_RIGHT;
        switch (slot) {
            case LABEL_SLOT -> {
                if (reset) {
                    instance.setLabel(null);
                    instances.save(instance);
                    GuiItems.click(player);
                    open(player, definition, instance);
                    return;
                }
                input.request(player, "Enter a label for this variant (only admins see it):", value -> {
                    instance.setLabel(value);
                    instances.save(instance);
                    player.sendMessage(UiText.success("Variant label updated."));
                    reopen.run();
                }, reopen);
            }
            case SKIN_SLOT -> {
                if (reset) {
                    pendingSkinUrls.remove(instance.getId());
                    instance.clearSkin();
                    saveAndRefresh(instance);
                    player.sendMessage(UiText.info("This variant uses the preset's skin again."));
                    open(player, definition, instance);
                    return;
                }
                input.request(player, "Enter an HTTPS skin image URL, texture hash, or 'inherit':",
                        value -> updateSkin(player, definition, instance, value), reopen);
            }
            case SPAWN_SLOT -> {
                Location destination = player.getLocation();
                Object holder = event.getView().getTopInventory().getHolder();
                boolean loading = instances.relocate(instance, destination, result -> {
                    if (!player.isOnline())
                        return;
                    switch (result) {
                        case MOVED -> {
                            GuiItems.click(player);
                            player.sendMessage(UiText.success("Moved the variant and its spawn point to you."));
                        }
                        case RESPAWNED -> {
                            GuiItems.click(player);
                            player.sendMessage(
                                    UiText.success("The variant was dead, so it was respawned at your location."));
                        }
                        case NOT_LOADED -> player.sendMessage(
                                UiText.error("Could not move the variant; its chunk did not load in time."));
                        case FAILED -> player.sendMessage(UiText.error("Could not move the variant."));
                    }
                    // Only refresh the menu the player clicked in, not whatever they opened since.
                    if (player.getOpenInventory().getTopInventory().getHolder() == holder)
                        open(player, definition, instance);
                });
                if (loading)
                    player.sendMessage(UiText.info("Loading the variant's chunk; it moves to you once it is there."));
            }
            case AI_SLOT -> {
                if (definition.getAiControlSettings().enabled())
                    openAi(player, definition, instance);
                else
                    player.sendMessage(UiText.info("Turn on AI Behaviour for " + definition.getDisplayName()
                            + " first; variants share its AI settings."));
            }
            case RESET_SLOT -> {
                if (instance.hasPresetOverrides())
                    openResetConfirm(player, definition, instance);
            }
            case BEHAVIOUR_SLOT -> openBehaviour.run(player, definition, instance);
            case DETACH_SLOT -> beginDetach.run(player, definition, instance);
            case TELEPORT_SLOT -> {
                Location destination = instances.currentLocation(instance);
                player.closeInventory();
                if (destination != null && destination.getWorld() != null && player.teleport(destination))
                    player.sendMessage(UiText.success("Teleported to the variant."));
                else
                    player.sendMessage(UiText.error("Could not teleport to the variant; its world may not be loaded."));
            }
            case EDITOR_BACK_SLOT -> openVariantList.accept(player, definition);
            case INFO_SLOT -> openMainMenu.accept(player, definition);
            case MAIN_SLOT -> {
                if (instances.isMain(instance))
                    return;
                if (instances.makeMain(instance)) {
                    GuiItems.click(player);
                    player.sendMessage(UiText.success("This variant is now the main " + definition.getDisplayName()
                            + "; sneak-right-click it for the main NPC menu."));
                }
                open(player, definition, instance);
            }
            default -> {
            }
        }
    }

    private void onAiClick(InventoryClickEvent event, Player player, NpcDefinition definition, NpcInstance instance,
            int slot) {
        if (slot == AI_BACK_SLOT) {
            open(player, definition, instance);
            return;
        }
        int index = slot - AI_FIRST_SECTION_SLOT;
        CharacterSection[] sections = CharacterSection.values();
        if (index < 0 || index >= sections.length)
            return;
        CharacterSection section = sections[index];
        if (event.getClick() == ClickType.SHIFT_RIGHT) {
            if (instance.hasCharacterOverride(section)) {
                instance.setCharacterOverride(section, null);
                instances.save(instance);
                GuiItems.click(player);
            }
            openAi(player, definition, instance);
            return;
        }
        requestSection(player, definition, instance, section);
    }

    private void onResetClick(Player player, NpcDefinition definition, NpcInstance instance, int slot) {
        if (slot == 11) {
            pendingSkinUrls.remove(instance.getId());
            boolean hadSkin = instance.hasSkinOverride();
            instance.resetToPreset();
            instances.save(instance);
            if (hadSkin)
                instances.refreshInstance(instance);
            GuiItems.click(player);
            player.sendMessage(
                    UiText.success("This variant uses the preset's skin, behaviour, and AI character" + " again."));
            open(player, definition, instance);
        } else if (slot == 15) {
            open(player, definition, instance);
        }
    }

    private void updateSkin(Player player, NpcDefinition definition, NpcInstance instance, String value) {
        if (value.isBlank() || value.trim().equalsIgnoreCase("inherit")) {
            pendingSkinUrls.remove(instance.getId());
            instance.clearSkin();
            saveAndRefresh(instance);
            player.sendMessage(UiText.info("This variant uses the preset's skin."));
            reopen(player, definition.getKey(), instance.getId());
            return;
        }
        String normalized;
        try {
            if (SkinTextureUtil.normalizeTextureUrls(value).size() > 1) {
                player.sendMessage(UiText.error("A variant wears one skin. To vary the look of every variant, give "
                        + "the preset several skins in its Skin button."));
                reopen(player, definition.getKey(), instance.getId());
                return;
            }
            normalized = SkinTextureUtil.normalizeTextureUrl(value);
        } catch (IllegalArgumentException exception) {
            player.sendMessage(UiText.error(exception.getMessage()));
            reopen(player, definition.getKey(), instance.getId());
            return;
        }
        if (normalized == null) {
            player.sendMessage(UiText.error("Enter a skin URL or texture hash, or 'inherit' for the preset's skin."));
            reopen(player, definition.getKey(), instance.getId());
            return;
        }
        if (SkinTextureUtil.isMinecraftTextureUrl(normalized)) {
            pendingSkinUrls.remove(instance.getId());
            instance.setSkinUrl(normalized);
            saveAndRefresh(instance);
            player.sendMessage(UiText.success("Variant skin updated."));
            reopen(player, definition.getKey(), instance.getId());
            return;
        }
        player.sendMessage(UiText.info("Processing the skin image. This can take a few seconds..."));
        pendingSkinUrls.put(instance.getId(), normalized);
        String definitionKey = definition.getKey();
        UUID instanceId = instance.getId();
        skinResolver.resolve(normalized).whenComplete((resolved, error) -> Bukkit.getScheduler().runTask(plugin,
                () -> finishSkinUpdate(player, definitionKey, instanceId, normalized, resolved, error)));
    }

    private void finishSkinUpdate(Player player, String definitionKey, UUID instanceId, String requestedUrl,
            ResolvedSkin resolved, Throwable error) {
        if (!requestedUrl.equals(pendingSkinUrls.get(instanceId)))
            return;
        pendingSkinUrls.remove(instanceId);
        NpcInstance instance = instances.findById(instanceId).orElse(null);
        if (error != null) {
            if (player.isOnline()) {
                player.sendMessage(UiText.error(rootMessage(error)));
                reopen(player, definitionKey, instanceId);
            }
            return;
        }
        if (instance == null)
            return;
        instance.setResolvedSkin(requestedUrl, resolved.textureValue(), resolved.textureSignature());
        saveAndRefresh(instance);
        if (player.isOnline()) {
            player.sendMessage(UiText.success("Variant skin processed and updated."));
            reopen(player, definitionKey, instanceId);
        }
    }

    private void saveAndRefresh(NpcInstance instance) {
        instances.save(instance);
        instances.refreshInstance(instance);
    }

    private void reopen(Player player, String definitionKey, UUID instanceId) {
        if (!player.isOnline())
            return;
        Optional<NpcDefinition> definition = definitions.find(definitionKey);
        Optional<NpcInstance> instance = instances.findById(instanceId);
        if (definition.isPresent() && instance.isPresent())
            open(player, definition.get(), instance.get());
        else
            definition.ifPresentOrElse(current -> openVariantList.accept(player, current), player::closeInventory);
    }

    private static String rootMessage(Throwable error) {
        Throwable current = error;
        while (current.getCause() != null)
            current = current.getCause();
        return current.getMessage() == null ? "Could not process that skin image." : current.getMessage();
    }

    private static String abbreviate(String value) {
        if (value == null)
            return "None";
        return value.length() <= 36 ? value : value.substring(0, 33) + "...";
    }

    private static String formatLocation(StoredLocation location) {
        if (location == null)
            return "Not set";
        return location.worldName() + " " + (int) Math.floor(location.x()) + ", " + (int) Math.floor(location.y())
                + ", " + (int) Math.floor(location.z());
    }
}
