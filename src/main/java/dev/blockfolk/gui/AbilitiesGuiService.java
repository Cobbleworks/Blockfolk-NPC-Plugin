package dev.blockfolk.gui;

import java.time.Duration;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.DoubleFunction;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;

import org.bukkit.Bukkit;
import org.bukkit.Material;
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

import dev.blockfolk.combat.NpcSpecialAttackService;
import dev.blockfolk.fighters.AbilityVisuals;
import dev.blockfolk.fighters.FighterAttack;
import dev.blockfolk.fighters.FighterAttack.*;
import dev.blockfolk.fighters.FighterTemplates;
import dev.blockfolk.input.ChatInputService;
import dev.blockfolk.model.SpecialAttackOptions;
import dev.blockfolk.repository.FighterAttackRepository;
import dev.blockfolk.util.LegacyText;
import dev.blockfolk.util.UiText;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickCallback;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;

/** Shared ability library, template editor, and per-NPC assignment menus. */
public final class AbilitiesGuiService implements Listener {
    private static final int PAGE_SIZE = 45;
    private static final int PREVIEW_SLOT = 7;
    private static final int FIRST_SHAPE_SLOT = 11;
    private static final String CLICK_SOUND = "minecraft:ui.button.click";
    private final Plugin plugin;
    private final FighterAttackRepository repository;
    private final ChatInputService input;
    private final Consumer<Player> mainMenu;

    private enum EditorPage {
        DASHBOARD("Ability", Material.GRAY_STAINED_GLASS_PANE, LegacyText.GRAY), SHAPE("Shape",
                Material.LIGHT_BLUE_STAINED_GLASS_PANE,
                LegacyText.AQUA), EFFECTS("Effects", Material.RED_STAINED_GLASS_PANE, LegacyText.RED), EFFECT_PICKER(
                        "Add Effects", Material.RED_STAINED_GLASS_PANE, LegacyText.RED), LOOK_AND_SOUND("Look & Sound",
                                Material.PURPLE_STAINED_GLASS_PANE, LegacyText.LIGHT_PURPLE), CASTING("Casting",
                                        Material.LIME_STAINED_GLASS_PANE, LegacyText.GREEN);

        private final String title;
        private final Material pane;
        private final String color;

        EditorPage(String title, Material pane, String color) {
            this.title = title;
            this.pane = pane;
            this.color = color;
        }

        ItemStack header(String name, String description) {
            return GuiItems.sectionHeader(pane, color, name, description);
        }
    }
    private interface Holder extends InventoryHolder {
        @Override
        default Inventory getInventory() {
            return null;
        }
    }
    /** Click handler registered by the screen that rendered the slot. */
    @FunctionalInterface
    private interface Action {
        void run(InventoryClickEvent event, Player player);
    }
    private record LibraryHolder(int page, Consumer<Player> back) implements Holder {
    }
    private record SelectHolder(int page, Consumer<String> select, Consumer<Player> back) implements Holder {
    }
    private record TemplateHolder(Consumer<Player> back) implements Holder {
    }
    private record EditHolder(String key, EditorPage page, Consumer<Player> back,
            Map<Integer, Action> actions) implements Holder {
        EditHolder(String key, EditorPage page, Consumer<Player> back) {
            this(key, page, back, new HashMap<>());
        }
        EditHolder onPage(EditorPage target) {
            return new EditHolder(key, target, back);
        }
    }
    /**
     * {@code cancel} reopens wherever the deletion (or preset reset) was started
     * from.
     */
    private record DeleteHolder(String key, Consumer<Player> back, Consumer<Player> cancel) implements Holder {
    }
    private record AssignHolder(SpecialAttackOptions options, Consumer<SpecialAttackOptions> save,
            Consumer<Player> back, int page) implements Holder {
    }
    /** The Add Ability picker opened from an NPC's assigned-abilities list. */
    private record PickHolder(AssignHolder list, int page) implements Holder {
    }
    private record Screen(Inventory inventory, Map<Integer, Action> actions) {
        void button(int slot, ItemStack item, Action action) {
            control(slot, item, (event, player) -> {
                if (event.isLeftClick() || event.isRightClick())
                    action.run(event, player);
            });
        }
        void control(int slot, ItemStack item, Action action) {
            inventory.setItem(slot, item);
            actions.put(slot, action);
        }
        void set(int slot, ItemStack item) {
            inventory.setItem(slot, item);
        }
    }

    public AbilitiesGuiService(Plugin plugin, FighterAttackRepository repository, ChatInputService input,
            Consumer<Player> mainMenu) {
        this.plugin = plugin;
        this.repository = repository;
        this.input = input;
        this.mainMenu = mainMenu;
    }
    public void open(Player player) {
        library(player, 0, mainMenu);
    }
    public void openAssignments(Player player, SpecialAttackOptions options, Consumer<SpecialAttackOptions> save,
            Consumer<Player> back) {
        assignments(player, new AssignHolder(options, save, back, 0));
    }

    public void selectAbility(Player player, Consumer<String> select, Consumer<Player> back) {
        selector(player, new SelectHolder(0, select, back));
    }
    public String abilityName(String key) {
        return repository.find(key).map(FighterAttack::name).orElse(key + " (missing)");
    }

    private void selector(Player player, SelectHolder holder) {
        List<FighterAttack> attacks = repository.findAll();
        int page = page(holder.page(), attacks.size());
        Inventory inventory = menu(new SelectHolder(page, holder.select(), holder.back()),
                "Use Ability · Choose Ability");
        for (int i = page * PAGE_SIZE; i < Math.min(attacks.size(), (page + 1) * PAGE_SIZE); i++) {
            FighterAttack attack = attacks.get(i);
            List<String> lore = summary(attack);
            lore.add(hint("Left-click", "Use this ability in the action"));
            inventory.setItem(i % PAGE_SIZE, abilityItem(attack, attack.name(), lore));
        }
        if (attacks.isEmpty())
            inventory.setItem(22, GuiItems.empty("No Abilities Yet", "Create one in the ability library first"));
        footer(inventory, page, attacks.size());
        show(player, inventory);
    }

    private void library(Player player, int requestedPage, Consumer<Player> back) {
        List<FighterAttack> attacks = repository.findAll();
        int page = page(requestedPage, attacks.size());
        Inventory inventory = menu(new LibraryHolder(page, back), "Abilities · Ability Library");
        for (int i = page * PAGE_SIZE; i < Math.min(attacks.size(), (page + 1) * PAGE_SIZE); i++) {
            FighterAttack attack = attacks.get(i);
            List<String> lore = summary(attack);
            lore.add(0, kind(attack.key()));
            lore.add("");
            lore.add(hint("Left-click", "edit"));
            lore.add(LegacyText.RED + "Shift-right-click: " + LegacyText.GRAY
                    + (FighterTemplates.isPreset(attack.key()) ? "reset to default" : "delete"));
            lore.addAll(iconHints());
            inventory.setItem(i % PAGE_SIZE, abilityItem(attack, attack.name(), lore));
        }
        if (attacks.isEmpty())
            inventory.setItem(22, GuiItems.empty("No Abilities Yet", "Use Create Ability below to add one"));
        inventory.setItem(51, GuiItems.create("Create Ability", "Choose a starting template, then a name"));
        footer(inventory, page, attacks.size());
        show(player, inventory);
    }
    private void templates(Player player, Consumer<Player> back) {
        Inventory inventory = menu(new TemplateHolder(back), "Abilities · Choose Template");
        List<FighterAttack> templates = FighterTemplates.defaults();
        for (int i = 0; i < templates.size(); i++) {
            FighterAttack attack = templates.get(i);
            List<String> lore = summary(attack);
            lore.add(hint("Click", "Start from this template"));
            inventory.setItem(i, abilityItem(attack, attack.name(), lore));
        }
        inventory.setItem(49, GuiItems.back(""));
        show(player, inventory);
    }
    /**
     * The abilities assigned to an NPC: presets first, then custom abilities, then
     * assignments whose definition was deleted. Add Ability opens the picker.
     */
    private void assignments(Player player, AssignHolder holder) {
        List<String> keys = assignedKeys(holder.options());
        int page = page(holder.page(), keys.size());
        holder = new AssignHolder(holder.options(), holder.save(), holder.back(), page);
        Inventory inventory = menu(holder, "Abilities · Assigned Abilities");
        for (int i = page * PAGE_SIZE; i < Math.min(keys.size(), (page + 1) * PAGE_SIZE); i++) {
            String key = keys.get(i);
            FighterAttack attack = repository.find(key).orElse(null);
            if (attack == null) {
                inventory.setItem(i % PAGE_SIZE, item(Material.BARRIER, key + " (missing)",
                        List.of(LegacyText.RED + "Definition was deleted", hint("Click", "Remove assignment"))));
                continue;
            }
            List<String> lore = summary(attack);
            lore.add(0, kind(key));
            lore.add("");
            lore.add(hint("Left-click", "Edit shared ability"));
            lore.add(hint("Right-click", "Remove from this NPC"));
            lore.addAll(iconHints());
            inventory.setItem(i % PAGE_SIZE, abilityItem(attack, attack.name(), lore));
        }
        if (keys.isEmpty())
            inventory.setItem(22, GuiItems.empty("No Abilities Assigned", "Use Add Ability below to choose some"));
        inventory.setItem(46, GuiItems.create("Add Ability", "Choose preset or custom abilities"));
        List<String> intervalLore = new ArrayList<>(
                List.of(LegacyText.GRAY + "Assigned: " + LegacyText.WHITE + keys.size(),
                        "Mixes ready attacks with weapon combat", "Each NPC has independent cooldowns",
                        "Abilities whose trigger is met are preferred",
                        "Avoids repeats when an equally eligible ability is ready", "Requires Max Health above 0",
                        hint("Left-click", "Decrease interval by 1 second"),
                        hint("Right-click", "Increase interval by 1 second"),
                        LegacyText.DARK_GRAY + "Shift-click: " + LegacyText.GRAY + "Five seconds"));
        inventory.setItem(48, item(Material.CLOCK, "Interval: about " + holder.options().intervalSeconds() + " Seconds",
                intervalLore));
        inventory.setItem(50,
                item(Material.BOOK, "Manage Ability Library", List.of("Create and edit attacks for all NPCs")));
        footer(inventory, page, keys.size());
        show(player, inventory);
    }
    /**
     * Assigned keys in display order: presets, custom abilities, then missing ones.
     */
    private List<String> assignedKeys(SpecialAttackOptions options) {
        Set<String> assigned = options.assignedAttackKeys();
        List<String> keys = new ArrayList<>();
        librarySlots().stream().filter(key -> key != null && assigned.contains(key)).forEach(keys::add);
        assigned.stream().filter(key -> repository.find(key).isEmpty()).sorted().forEach(keys::add);
        return keys;
    }
    /**
     * Every library ability to add: presets first, then custom abilities starting
     * on a fresh row. Abilities the NPC already has are marked.
     */
    private void picker(Player player, PickHolder holder) {
        List<String> slots = librarySlots();
        int page = page(holder.page(), slots.size());
        holder = new PickHolder(holder.list(), page);
        Set<String> assigned = holder.list().options().assignedAttackKeys();
        Inventory inventory = menu(holder, "Abilities · Add Ability");
        for (int i = page * PAGE_SIZE; i < Math.min(slots.size(), (page + 1) * PAGE_SIZE); i++) {
            String key = slots.get(i);
            FighterAttack attack = key == null ? null : repository.find(key).orElse(null);
            if (attack == null)
                continue;
            boolean on = assigned.contains(key);
            List<String> lore = summary(attack);
            if (on)
                lore.add(0, LegacyText.GREEN + "✔ Already assigned");
            lore.add(on ? 1 : 0, kind(key));
            lore.add("");
            if (!on) {
                lore.add(hint("Left-click", "Add to this NPC"));
                lore.add(hint("Shift-left-click", "Add and keep choosing"));
            }
            lore.add(hint("Right-click", "Edit shared ability"));
            lore.addAll(iconHints());
            ItemStack item = abilityItem(attack, on ? LegacyText.GREEN + attack.name() : attack.name(), lore);
            inventory.setItem(i % PAGE_SIZE, on ? GuiItems.glint(item) : item);
        }
        if (slots.isEmpty())
            inventory.setItem(22, GuiItems.empty("No Abilities Yet", "Use Create Ability below to add one"));
        inventory.setItem(51, GuiItems.create("Create Ability", "Start a custom ability from a template"));
        footer(inventory, page, slots.size());
        show(player, inventory);
    }
    /**
     * Library keys in picker order; {@code null} entries are blank spacer slots.
     */
    private List<String> librarySlots() {
        List<String> presets = new ArrayList<>();
        List<String> rest = new ArrayList<>();
        for (FighterAttack attack : repository.findAll())
            (FighterTemplates.isPreset(attack.key()) ? presets : rest).add(attack.key());
        List<String> slots = new ArrayList<>(presets);
        if (!rest.isEmpty())
            while (slots.size() % 9 != 0)
                slots.add(null);
        slots.addAll(rest);
        return slots;
    }
    private static String kind(String key) {
        return LegacyText.DARK_GRAY + (FighterTemplates.isPreset(key) ? "Preset ability" : "Custom ability");
    }

    private void edit(Player player, EditHolder request) {
        FighterAttack attack = repository.find(request.key()).orElse(null);
        if (attack == null) {
            request.back().accept(player);
            return;
        }
        EditHolder holder = request.onPage(request.page());
        Inventory inventory = Bukkit.createInventory(holder, 54, UiText.title(holder.page().title, attack.name()));
        Screen screen = new Screen(inventory, holder.actions());
        screen.button(PREVIEW_SLOT,
                item(Material.ENDER_EYE, "Preview",
                        List.of("See the shape from your position and view", "Plays particles and sound")),
                (event, p) -> preview(p, holder));
        switch (holder.page()) {
            case DASHBOARD -> dashboard(screen, holder, attack);
            case SHAPE -> shapePage(screen, holder, attack);
            case EFFECTS -> effectsPage(screen, holder, attack);
            case EFFECT_PICKER -> effectPicker(screen, holder, attack);
            case LOOK_AND_SOUND -> lookAndSoundPage(screen, holder, attack);
            case CASTING -> castingPage(screen, holder, attack);
        }
        String backDestination = switch (holder.page()) {
            case DASHBOARD -> "";
            case EFFECT_PICKER -> "Effects";
            default -> "the ability dashboard";
        };
        screen.button(GuiItems.BACK_SLOT, GuiItems.back(backDestination), (event, p) -> {
            switch (holder.page()) {
                case DASHBOARD -> holder.back().accept(p);
                case EFFECT_PICKER -> edit(p, holder.onPage(EditorPage.EFFECTS));
                default -> edit(p, holder.onPage(EditorPage.DASHBOARD));
            }
        });
        GuiLayout.fillRow(inventory, 0);
        show(player, inventory);
    }

    private void preview(Player player, EditHolder holder) {
        FighterAttack attack = repository.find(holder.key()).orElse(null);
        if (attack == null) {
            holder.back().accept(player);
            return;
        }
        player.closeInventory();
        NpcSpecialAttackService.preview(player, attack);
        Component resume = Component.text("[Return to editor]", NamedTextColor.GREEN)
                .decorate(TextDecoration.UNDERLINED).clickEvent(ClickEvent.callback(audience -> {
                    if (audience instanceof Player clicked && clicked.getUniqueId().equals(player.getUniqueId())) {
                        Bukkit.getScheduler().runTask(plugin, () -> {
                            if (clicked.isOnline() && clicked.hasPermission("blockfolk.admin")
                                    && !input.isPending(clicked))
                                edit(clicked, holder);
                        });
                    }
                }, ClickCallback.Options.builder().lifetime(Duration.ofMinutes(5)).build()));
        player.sendMessage(UiText.info("Previewing " + attack.name() + ". ").append(resume));
    }

    private void dashboard(Screen screen, EditHolder holder, FighterAttack attack) {
        List<String> iconDetails = new ArrayList<>(
                List.of(kind(attack.key()), "Edits apply to all NPCs using this ability"));
        iconDetails.add(hint("Left-click", "Choose the icon"));
        iconDetails.add(hint("Middle-click or right-click", "Rename"));
        screen.control(4, abilityItem(attack, attack.name(), iconDetails), (event, p) -> {
            if (event.getClick() == ClickType.LEFT || event.getClick() == ClickType.SHIFT_LEFT || isIconClick(event))
                openIconPicker(p, holder.key(), q -> edit(q, holder), "the ability");
            else if (event.getClick() == ClickType.MIDDLE || event.getClick() == ClickType.RIGHT)
                input.request(p, "Enter the ability display name:", name -> change(p, holder, a -> a.withName(name)),
                        () -> edit(p, holder));
        });
        screen.set(10, EditorPage.SHAPE.header("Shape", "Where the ability hits or moves the caster"));
        screen.set(12, EditorPage.EFFECTS.header("Effects", "Damage and effects on victims and the caster"));
        screen.set(14, EditorPage.LOOK_AND_SOUND.header("Look & Sound", "Particles, cast sound, and impact sound"));
        screen.set(16, EditorPage.CASTING.header("Casting", "How and when the ability is used"));
        pageLink(screen, holder, 19, shapeIcon(attack.shape()), label(attack.shape()), EditorPage.SHAPE,
                shapeDetails(attack));
        pageLink(screen, holder, 21, Material.IRON_SWORD, "Damage & Effects", EditorPage.EFFECTS,
                effectsSummary(attack));
        pageLink(screen, holder, 23, AbilityVisuals.icon(attack.visual()), label(attack.visual()),
                EditorPage.LOOK_AND_SOUND, List.of(AbilityVisuals.description(attack.visual())));
        pageLink(screen, holder, 25, modeIcon(attack.castMode()), modeLabel(attack.castMode()), EditorPage.CASTING,
                castingSummary(attack));
        screen.button(51,
                item(Material.WRITABLE_BOOK, "Duplicate", List.of("Create an independent copy of this ability")),
                (event, p) -> repository.find(holder.key()).ifPresent(current -> create(p, current, holder.back())));
        boolean preset = FighterTemplates.isPreset(attack.key());
        screen.button(53,
                preset
                        ? item(Material.TNT, "Reset to Default",
                                List.of("Preset abilities cannot be deleted", "Requires confirmation"))
                        : item(Material.TNT, "Delete Ability", List.of("Requires confirmation")),
                (event, p) -> confirmDelete(p, holder, owner -> edit(owner, holder)));
    }

    private void pageLink(Screen screen, EditHolder holder, int slot, Material icon, String title, EditorPage page,
            List<String> summary) {
        List<String> lore = new ArrayList<>(summary);
        lore.add("");
        lore.add(hint("Click", "Open " + page.title));
        screen.button(slot, item(icon, title, lore), (event, p) -> edit(p, holder.onPage(page)));
    }

    private void shapePage(Screen screen, EditHolder holder, FighterAttack attack) {
        screen.set(9, EditorPage.SHAPE.header("Shapes", "Choose how the ability reaches its target"));
        Shape shape = attack.shape();
        for (Shape option : Shape.values()) {
            if (option != shape || option == Shape.SELF)
                choice(screen, FIRST_SHAPE_SLOT + option.ordinal(), shapeIcon(option), label(option), "Shape",
                        shapeDescription(option), option == shape, p -> selectShape(p, holder, option));
        }
        screen.set(27, GuiItems.sectionHeader(Material.LIME_STAINED_GLASS_PANE, LegacyText.GREEN,
                label(shape) + " Details", shapeTips(attack)));
        if (shape.supportsOrigin())
            screen.button(30, GuiItems.cycle("Centre",
                    List.of(new GuiItems.Option(Material.ARMOR_STAND, "Caster", "follows the NPC while it casts"),
                            new GuiItems.Option(Material.RECOVERY_COMPASS, "Target", "marks the opponent's position")),
                    attack.origin() == Origin.NPC ? 0 : 1, List.of("Where the area is centred")), (event, p) -> {
                        if (GuiItems.cycleDirection(event.getClick()) != 0)
                            change(p, holder, a -> a.toBuilder().origin(a.origin().next()).build());
                    });
        if (shape == Shape.BEAM || shape == Shape.DASH)
            pageLink(screen, holder, 30, Material.SPYGLASS, "Casting", EditorPage.CASTING,
                    List.of(rangeHelp(attack), "Activation Range · " + format(attack.range()) + " blocks"));
        String sizeLabel = switch (shape) {
            case SPHERE -> "Area Radius";
            case RING -> "Outer Radius";
            case BEAM -> "Beam Radius";
            case DASH -> "Path Radius";
            case CONE, SELF -> null;
        };
        if (attack.blink()) {
            shapeDimension(screen, holder, shape, Material.ENDER_PEARL, "Blink Distance", attack.blinkDistance(), 1,
                    FighterAttack.MAX_SIZE, 0.25, "Furthest distance the caster can blink",
                    v -> a -> a.toBuilder().blinkDistance(v).build());
        } else if (attack.leap()) {
            shapeDimension(screen, holder, shape, Material.RABBIT_FOOT, "Landing Radius", attack.landingRadius(), 0.25,
                    FighterAttack.MAX_SIZE, 0.25, "How far the impact reaches around the landing point",
                    v -> a -> a.toBuilder().landingRadius(v).build());
        } else if (sizeLabel != null) {
            double minSize = shape == Shape.RING ? 1 : 0.25;
            shapeDimension(screen, holder, shape, Material.SLIME_BALL, sizeLabel, attack.size(), minSize,
                    FighterAttack.MAX_SIZE, 0.25, sizeHelp(shape), v -> a -> a.toBuilder().size(v).build());
        }
        if (shape == Shape.DASH)
            screen.button(31,
                    GuiItems.cycle("Movement",
                            List.of(new GuiItems.Option(Material.TRIDENT, "Rush", "strike along the path"),
                                    new GuiItems.Option(Material.ENDER_PEARL, "Blink", "teleport to a safe spot"),
                                    new GuiItems.Option(Material.RABBIT_FOOT, "Leap", "jump and strike on landing")),
                            attack.dashMode().ordinal(), List.of()),
                    (event, p) -> {
                        int direction = GuiItems.cycleDirection(event.getClick());
                        if (direction != 0)
                            change(p, holder,
                                    a -> a.toBuilder().dashMode(GuiItems.step(a.dashMode(), direction)).build());
                    });
        if (shape == Shape.RING)
            number(screen, holder, 31, Material.HEART_OF_THE_SEA, "Safe Inner Radius", attack.innerRadius(), "blocks",
                    0.5, attack.size() - 0.5, 0.25, "Entities closer to the centre than this are not hit",
                    v -> a -> a.toBuilder().innerRadius(v).build());
        if (shape == Shape.CONE) {
            number(screen, holder, 30, Material.BLAZE_POWDER, "Cone Angle", attack.angle(), "degrees", 10, 160, 5,
                    "Aimed at the opponent when casting starts", v -> a -> a.toBuilder().angle(v).build());
            shapeDimension(screen, holder, shape, Material.SPYGLASS, "Cone Length", attack.coneLength(), 1,
                    FighterAttack.MAX_RANGE, 1, "How far the cone reaches; separate from activation range",
                    v -> a -> a.toBuilder().coneLength(v).build());
        }
    }

    private void shapeDimension(Screen screen, EditHolder holder, Shape shape, Material icon, String name, double value,
            double min, double max, double step, String help, DoubleFunction<UnaryOperator<FighterAttack>> update) {
        Action adjust = number(screen, holder, 29, icon, name, value, "blocks", min, max, step, help, update);
        List<String> lore = new ArrayList<>(List.of(LegacyText.DARK_GRAY + "Shape", shapeDescription(shape),
                LegacyText.GREEN + "✔ Selected", LegacyText.GRAY + name + ": " + format(value) + " blocks"));
        lore.addAll(NumericControl.lore());
        screen.control(FIRST_SHAPE_SLOT + shape.ordinal(), GuiItems.glint(item(shapeIcon(shape), label(shape), lore)),
                adjust);
    }

    private void selectShape(Player player, EditHolder holder, Shape shape) {
        FighterAttack current = repository.find(holder.key()).orElseThrow();
        FighterAttack updated = current.toBuilder().shape(shape).build();
        List<String> adjustments = new ArrayList<>();
        if (current.origin() != updated.origin())
            adjustments.add("Centre changes from Target to Caster");
        if (current.pulses() != updated.pulses())
            adjustments.add("Pulses change from " + current.pulses() + " to " + updated.pulses());
        if (current.size() != updated.size())
            adjustments
                    .add("Size changes from " + format(current.size()) + " to " + format(updated.size()) + " blocks");
        if (current.innerRadius() > 0 && current.innerRadius() != updated.innerRadius())
            adjustments.add("Safe inner radius changes from " + format(current.innerRadius()) + " to "
                    + format(updated.innerRadius()) + " blocks");
        if (adjustments.isEmpty()) {
            change(player, holder, ignored -> updated);
            return;
        }

        EditHolder confirmation = holder.onPage(EditorPage.SHAPE);
        Inventory inventory = Bukkit.createInventory(confirmation, 27, UiText.title("Change Shape", current.name()));
        Screen screen = new Screen(inventory, confirmation.actions());
        screen.set(13, item(shapeIcon(shape), label(current.shape()) + " → " + label(shape), adjustments));
        screen.button(11, GuiItems.confirm(adjustments), (event, p) -> {
            change(p, holder, latest -> {
                if (latest.equals(current))
                    return updated;
                p.sendMessage(
                        UiText.warning("This ability changed while you were confirming. Review the shape again."));
                return latest;
            });
        });
        screen.button(15, GuiItems.cancel(), (event, p) -> edit(p, holder));
        show(player, inventory);
    }

    private void castingPage(Screen screen, EditHolder holder, FighterAttack attack) {
        screen.set(9, GuiItems.sectionHeader(Material.YELLOW_STAINED_GLASS_PANE, LegacyText.YELLOW, "Cast Mode",
                "Choose how the ability releases"));
        screen.set(18, GuiItems.sectionHeader(Material.LIGHT_BLUE_STAINED_GLASS_PANE, LegacyText.AQUA, "Timing",
                "Adjust cooldown, cast delay, and pulses"));
        screen.set(27, EditorPage.CASTING.header("Range", "Set the distances at which the NPC can cast"));
        screen.set(36, GuiItems.sectionHeader(Material.PURPLE_STAINED_GLASS_PANE, LegacyText.LIGHT_PURPLE,
                "Automatic Trigger", "Choose when the NPC uses this ability in combat"));
        CastMode[] modes = CastMode.values();
        for (int i = 0; i < modes.length; i++) {
            CastMode mode = modes[i];
            choice(screen, 11 + i, modeIcon(mode), modeLabel(mode), "Cast Mode", modeDescription(mode),
                    attack.castMode() == mode, p -> change(p, holder, a -> a.withCastMode(mode)));
        }
        if (attack.castMode() == CastMode.DELAYED)
            number(screen, holder, 21, Material.CLOCK, "Cast Delay", attack.delayTicks() / 20.0, "seconds", 0.05,
                    FighterAttack.MAX_DELAY_TICKS / 20.0, 0.25, "Warning time before release",
                    v -> a -> a.toBuilder().delayTicks((int) Math.round(v * 20)).build());
        number(screen, holder, 20, Material.REPEATER, "Cooldown", attack.cooldownTicks() / 20.0, "seconds",
                FighterAttack.MIN_COOLDOWN_TICKS / 20.0, FighterAttack.MAX_COOLDOWN_TICKS / 20.0, 1,
                "Counted after the cast delay; charges restart it on release",
                v -> a -> a.toBuilder().cooldownTicks((int) Math.round(v * 20)).build());
        number(screen, holder, 29, Material.SPYGLASS, "Activation Range", attack.range(), "blocks", 1,
                FighterAttack.MAX_RANGE, 1, rangeHelp(attack), v -> a -> a.toBuilder().range(v).build());
        number(screen, holder, 30, Material.LEAD, "Minimum Range", attack.minRange(), "blocks", 0, attack.range() - 1,
                1, "Automatic casts wait until the opponent is this far (0 disables)",
                v -> a -> a.toBuilder().minRange(v).build());
        if (attack.shape().supportsPulses()) {
            number(screen, holder, 22, Material.BELL, "Pulses", attack.pulses(), "", 1, FighterAttack.MAX_PULSES, 1,
                    "Strike repeatedly at the same spot and aim (1 strikes once)",
                    v -> a -> a.toBuilder().pulses((int) Math.round(v)).build());
            if (attack.pulses() > 1)
                number(screen, holder, 23, Material.COMPARATOR, "Pulse Interval", attack.pulseIntervalTicks() / 20.0,
                        "seconds", FighterAttack.MIN_PULSE_INTERVAL_TICKS / 20.0,
                        FighterAttack.MAX_PULSE_INTERVAL_TICKS / 20.0, 0.25, "Time between lingering strikes",
                        v -> a -> a.toBuilder().pulseIntervalTicks((int) Math.round(v * 20)).build());
        }
        Condition[] conditions = Condition.values();
        for (int i = 0; i < conditions.length; i++) {
            Condition condition = conditions[i];
            choice(screen, 38 + i, conditionIcon(condition), conditionLabel(condition), "Automatic Trigger",
                    conditionDescription(condition), attack.condition() == condition,
                    p -> change(p, holder, a -> a.toBuilder().condition(condition).build()));
        }
    }

    private void effectsPage(Screen screen, EditHolder holder, FighterAttack attack) {
        boolean hitsVictims = attack.hitsVictims();
        List<Effect> enabled = attack.effects().stream().filter(effect -> effect != Effect.LIFE_DRAIN)
                .filter(effect -> effectAvailable(attack, effect)).sorted().toList();
        if (hitsVictims || !enabled.isEmpty())
            screen.set(9, EditorPage.EFFECTS.header(hitsVictims ? "Damage & Settings" : "Effect Settings",
                    hitsVictims ? "Adjust damage and shared effect values" : "Adjust shared caster buff values"));
        int settingSlot = 11;
        if (hitsVictims)
            number(screen, holder, settingSlot++, Material.IRON_SWORD, "Damage", attack.damage(), "HP", 0,
                    FighterAttack.MAX_DAMAGE, 0.5, "2 HP = 1 heart. Use 0 for an effect-only ability.",
                    v -> a -> a.toBuilder().damage(v).build());
        if (effectAvailable(attack, Effect.LIFE_DRAIN))
            effectToggle(screen, holder, settingSlot++, Effect.LIFE_DRAIN, attack);

        boolean usesLevel = enabled.stream().anyMatch(AbilitiesGuiService::usesEffectLevel);
        if (usesLevel || enabled.contains(Effect.FIRE))
            number(screen, holder, settingSlot++, Material.CLOCK, "Effect Duration", attack.effectSeconds(), "seconds",
                    1, FighterAttack.MAX_EFFECT_SECONDS, 1, "Shared by Fire and all potion effects",
                    v -> a -> a.toBuilder().effectSeconds((int) Math.round(v)).build());
        if (usesLevel)
            numberWithDisplay(screen, holder, settingSlot++, Material.POTION, "Effect Level", attack.effectLevel(),
                    roman(attack.effectLevel()), "I – " + roman(FighterAttack.MAX_EFFECT_LEVEL), 1,
                    "Shared by all potion effects", v -> a -> a.toBuilder().effectLevel((int) Math.round(v)).build());
        if (enabled.stream().anyMatch(Effect::movement))
            number(screen, holder, settingSlot, Material.PISTON, "Force", attack.knockback(), "", 0,
                    FighterAttack.MAX_FORCE, 0.1, "Strength of Knockback, Pull, and Launch",
                    v -> a -> a.toBuilder().knockback(v).build());

        int effectsPerRow = 7;
        int visibleEffects = Math.min(enabled.size(), 2 * effectsPerRow);
        List<String> pickerLore = new ArrayList<>(
                List.of(hint("Click", hitsVictims ? "Choose effects to combine" : "Choose buffs for the caster"),
                        "Click an enabled effect to remove it"));
        if (enabled.size() > visibleEffects)
            pickerLore.add("Open the picker to see " + (enabled.size() - visibleEffects) + " more enabled effects");
        ItemStack addEffects = GuiItems.sectionHeader(Material.LIME_STAINED_GLASS_PANE, LegacyText.GREEN, "Add Effects",
                pickerLore);
        int rows = Math.max(1, Math.ceilDiv(visibleEffects, effectsPerRow));
        for (int row = 0; row < rows; row++) {
            int header = 27 + row * 9;
            screen.button(header, addEffects, (event, p) -> edit(p, holder.onPage(EditorPage.EFFECT_PICKER)));
            for (int index = row * effectsPerRow; index < Math.min(visibleEffects, (row + 1) * effectsPerRow); index++)
                effectToggle(screen, holder, header + 2 + index % effectsPerRow, enabled.get(index), attack);
        }
    }

    private void effectPicker(Screen screen, EditHolder holder, FighterAttack attack) {
        boolean hitsVictims = attack.hitsVictims();
        int row = 1;
        for (EffectCategory category : EffectCategory.values()) {
            if (!hitsVictims && category != EffectCategory.CASTER)
                continue;
            screen.set(row * 9, categoryHeader(category));
            int width = category == EffectCategory.AFFLICTION ? 4 : 7;
            int index = 0;
            for (Effect effect : Effect.values()) {
                if (effect.category() == category && effect != Effect.LIFE_DRAIN) {
                    int slot = (row + index / width) * 9 + 2 + index % width;
                    effectToggle(screen, holder, slot, effect, attack);
                    index++;
                }
            }
            row += Math.ceilDiv(index, width);
        }
    }

    private static boolean effectAvailable(FighterAttack attack, Effect effect) {
        return effect.casterBuff() || (attack.hitsVictims() && (effect != Effect.LIFE_DRAIN || attack.damage() > 0));
    }

    private static boolean usesEffectLevel(Effect effect) {
        return effect != Effect.FIRE && effect != Effect.LIFE_DRAIN && !effect.movement();
    }

    private void effectToggle(Screen screen, EditHolder holder, int slot, Effect effect, FighterAttack attack) {
        boolean enabled = attack.effects().contains(effect);
        List<String> notes = new ArrayList<>();
        if (effect == Effect.KNOCKBACK || effect == Effect.PULL)
            notes.add(LegacyText.DARK_GRAY + "Replaces " + (effect == Effect.PULL ? "Knockback" : "Pull"));
        notes.add(effectDescription(effect));
        if (enabled)
            notes.add(LegacyText.GREEN + "✔ Enabled");
        notes.add(hint("Click", enabled ? "Remove" : "Add"));
        ItemStack item = item(effectIcon(effect), label(effect), notes);
        screen.button(slot, enabled ? GuiItems.glint(item) : item, (event, p) -> change(p, holder, a -> {
            if (!effectAvailable(a, effect))
                return a;
            Set<Effect> effects = EnumSet.noneOf(Effect.class);
            effects.addAll(a.effects());
            if (enabled)
                effects.remove(effect);
            else {
                effects.add(effect);
                if (effect == Effect.PULL)
                    effects.remove(Effect.KNOCKBACK);
                else if (effect == Effect.KNOCKBACK)
                    effects.remove(Effect.PULL);
            }
            return a.toBuilder().effects(effects).build();
        }));
    }

    private void lookAndSoundPage(Screen screen, EditHolder holder, FighterAttack attack) {
        screen.set(13, EditorPage.LOOK_AND_SOUND.header("Themes", "Choose a particle theme and hear its impact"));
        Visual[] visuals = Visual.values();
        for (int i = 0; i < visuals.length; i++) {
            Visual visual = visuals[i];
            boolean selected = attack.visual() == visual;
            List<String> lore = List.of(AbilityVisuals.description(visual),
                    selected ? LegacyText.GREEN + "✔ Selected" : hint("Click", "Select and hear its impact"));
            ItemStack item = item(AbilityVisuals.icon(visual), label(visual), lore);
            int slot = 19 + (i / 7) * 9 + i % 7;
            screen.button(slot, selected ? GuiItems.glint(item) : item, (event, p) -> {
                p.playSound(p.getLocation(), AbilityVisuals.impactSound(visual), 0.6f, 1.1f);
                change(p, holder, a -> a.withVisual(visual));
            });
        }
    }

    private void confirmDelete(Player player, EditHolder holder, Consumer<Player> cancel) {
        FighterAttack attack = repository.find(holder.key()).orElse(null);
        if (attack == null) {
            holder.back().accept(player);
            return;
        }
        boolean preset = FighterTemplates.isPreset(attack.key());
        Inventory inventory = Bukkit.createInventory(new DeleteHolder(holder.key(), holder.back(), cancel), 27,
                UiText.title(preset ? "Reset Ability" : "Delete Ability", attack.name()));
        inventory.setItem(11,
                GuiItems.confirm(preset
                        ? List.of("Restores the preset's default settings", "Name, icon, and edits are reverted",
                                "Assigned NPCs keep using it")
                        : List.of("Removes this ability from the library", "Assigned NPCs will stop using it")));
        inventory.setItem(13, abilityItem(attack, attack.name(), summary(attack)));
        inventory.setItem(15, GuiItems.cancel());
        show(player, inventory);
    }

    @EventHandler
    public void onClick(InventoryClickEvent event) {
        Inventory inventory = event.getView().getTopInventory();
        if (!(event.getWhoClicked() instanceof Player player) || !(inventory.getHolder() instanceof Holder holder))
            return;
        event.setCancelled(true);
        int slot = event.getRawSlot();
        if (slot < 0 || slot >= inventory.getSize())
            return;
        // Opening or closing an inventory must wait until the click has finished.
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (player.isOnline() && player.getOpenInventory().getTopInventory().getHolder() == holder)
                handleClick(event, player, holder, slot);
        });
    }

    private void handleClick(InventoryClickEvent event, Player player, Holder holder, int slot) {
        if (holder instanceof EditHolder edit) {
            if (repository.find(edit.key()).isEmpty()) {
                edit.back().accept(player);
                return;
            }
            Action action = edit.actions().get(slot);
            if (action != null)
                action.run(event, player);
        } else if (holder instanceof SelectHolder select) {
            List<FighterAttack> attacks = repository.findAll();
            int index = select.page() * PAGE_SIZE + slot;
            if (slot < PAGE_SIZE && index < attacks.size() && event.isLeftClick())
                select.select().accept(attacks.get(index).key());
            else if (slot == 49)
                select.back().accept(player);
            else if (slot == 45 || slot == 53)
                selector(player,
                        new SelectHolder(select.page() + (slot == 45 ? -1 : 1), select.select(), select.back()));
        } else if (holder instanceof LibraryHolder library) {
            List<FighterAttack> attacks = repository.findAll();
            if (slot < PAGE_SIZE && library.page() * PAGE_SIZE + slot < attacks.size()) {
                FighterAttack attack = attacks.get(library.page() * PAGE_SIZE + slot);
                if (isIconClick(event))
                    openIconPicker(player, attack.key(), p -> library(p, library.page(), library.back()),
                            "the ability library");
                else if (event.isShiftClick() && event.isRightClick())
                    confirmDelete(player,
                            new EditHolder(attack.key(), EditorPage.DASHBOARD,
                                    p -> library(p, library.page(), library.back())),
                            p -> library(p, library.page(), library.back()));
                else if (event.isLeftClick())
                    edit(player, new EditHolder(attack.key(), EditorPage.DASHBOARD,
                            p -> library(p, library.page(), library.back())));
            } else if (slot == 51)
                templates(player, p -> library(p, library.page(), library.back()));
            else if (slot == 49)
                library.back().accept(player);
            else if (slot == 45 || slot == 53)
                library(player, library.page() + (slot == 45 ? -1 : 1), library.back());
        } else if (holder instanceof TemplateHolder template) {
            if (slot == 49)
                template.back().accept(player);
            else if (slot < FighterTemplates.defaults().size())
                create(player, FighterTemplates.defaults().get(slot), template.back());
        } else if (holder instanceof AssignHolder assign) {
            List<String> keys = assignedKeys(assign.options());
            int index = assign.page() * PAGE_SIZE + slot;
            if (slot < PAGE_SIZE && index < keys.size()) {
                String key = keys.get(index);
                boolean exists = repository.find(key).isPresent();
                if (!exists)
                    saveAssignment(player, assign, assign.options().toggle(key));
                else if (isIconClick(event))
                    openIconPicker(player, key, p -> assignments(p, assign), "the abilities");
                else if (event.isRightClick()) {
                    player.playSound(player.getLocation(), CLICK_SOUND, 0.35f, 1.6f);
                    saveAssignment(player, assign, assign.options().toggle(key));
                } else if (event.isLeftClick())
                    edit(player, new EditHolder(key, EditorPage.DASHBOARD, p -> assignments(p, assign)));
            } else if (slot == 49)
                assign.back().accept(player);
            else if (slot == 50)
                library(player, 0, p -> assignments(p, assign));
            else if (slot == 46)
                picker(player, new PickHolder(assign, 0));
            else if (slot == 48) {
                int direction = NumericControl.direction(event.getClick());
                if (direction != 0)
                    saveAssignment(player, assign, assign.options().withIntervalSeconds(
                            assign.options().intervalSeconds() + direction * (event.isShiftClick() ? 5 : 1)));
            } else if (slot == 45 || slot == 53)
                assignments(player, new AssignHolder(assign.options(), assign.save(), assign.back(),
                        assign.page() + (slot == 45 ? -1 : 1)));
        } else if (holder instanceof PickHolder pick) {
            List<String> slots = librarySlots();
            int index = pick.page() * PAGE_SIZE + slot;
            String key = slot < PAGE_SIZE && index < slots.size() ? slots.get(index) : null;
            if (key != null && repository.find(key).isPresent()) {
                AssignHolder list = pick.list();
                if (isIconClick(event))
                    openIconPicker(player, key, p -> picker(p, pick), "the ability picker");
                else if (event.isRightClick())
                    edit(player, new EditHolder(key, EditorPage.DASHBOARD, p -> picker(p, pick)));
                else if (event.isLeftClick() && !list.options().assignedAttackKeys().contains(key)) {
                    player.playSound(player.getLocation(), CLICK_SOUND, 0.35f, 1.6f);
                    SpecialAttackOptions options = list.options().toggle(key);
                    list.save().accept(options);
                    AssignHolder updated = new AssignHolder(options, list.save(), list.back(), list.page());
                    if (event.isShiftClick())
                        picker(player, new PickHolder(updated, pick.page()));
                    else
                        assignments(player, updated);
                }
            } else if (slot == 49)
                assignments(player, pick.list());
            else if (slot == 51)
                templates(player, p -> picker(p, pick));
            else if (slot == 45 || slot == 53)
                picker(player, new PickHolder(pick.list(), pick.page() + (slot == 45 ? -1 : 1)));
        } else if (holder instanceof DeleteHolder delete) {
            if (slot == 11) {
                String name = abilityName(delete.key());
                boolean preset = FighterTemplates.isPreset(delete.key());
                repository.delete(delete.key());
                player.sendMessage(UiText.success((preset ? "Reset" : "Deleted") + " ability '" + name + "'."));
                // A reset preset still exists, so return to wherever the reset was started.
                (preset ? delete.cancel() : delete.back()).accept(player);
            } else if (slot == 15)
                delete.cancel().accept(player);
        }
    }

    /** One option of a pick-one group; the selected option glows and says so. */
    private void choice(Screen screen, int slot, Material icon, String label, String group, String description,
            boolean selected, Consumer<Player> select) {
        ItemStack item = item(icon, label, List.of(LegacyText.DARK_GRAY + group, description,
                selected ? LegacyText.GREEN + "✔ Selected" : hint("Click", "Select")));
        screen.button(slot, selected ? GuiItems.glint(item) : item, (event, p) -> {
            if (!selected)
                select.accept(p);
        });
    }

    private Action number(Screen screen, EditHolder holder, int slot, Material icon, String label, double value,
            String unit, double min, double max, double step, String help,
            DoubleFunction<UnaryOperator<FighterAttack>> update) {
        String suffix = unit.isEmpty() ? "" : " " + unit;
        return numberWithDisplay(screen, holder, slot, icon, label, value, format(value) + suffix,
                format(min) + " – " + format(max) + suffix, step, help, update);
    }

    private Action numberWithDisplay(Screen screen, EditHolder holder, int slot, Material icon, String label,
            double value, String display, String bounds, double step, String help,
            DoubleFunction<UnaryOperator<FighterAttack>> update) {
        List<String> lore = new ArrayList<>(List.of(help, LegacyText.DARK_GRAY + "Allowed: " + bounds));
        lore.addAll(NumericControl.lore());
        Action adjust = (event, p) -> numeric(event, p, holder, value, step, update);
        screen.control(slot, item(icon, label + ": " + display, lore), adjust);
        return adjust;
    }

    private void numeric(InventoryClickEvent event, Player player, EditHolder holder, double current, double step,
            DoubleFunction<UnaryOperator<FighterAttack>> update) {
        if (event.getClick() == ClickType.MIDDLE) {
            input.request(player, "Enter a numeric value:", value -> {
                try {
                    double number = Double.parseDouble(value);
                    if (!Double.isFinite(number) || Math.abs(number) > 10000)
                        throw new NumberFormatException();
                    change(player, holder, update.apply(number));
                } catch (NumberFormatException error) {
                    player.sendMessage(UiText.error("Enter a finite number between -10000 and 10000."));
                    edit(player, holder);
                }
            }, () -> edit(player, holder));
        } else {
            int direction = NumericControl.direction(event.getClick());
            if (direction != 0)
                change(player, holder, update.apply(current + step * direction * (event.isShiftClick() ? 5 : 1)));
        }
    }
    private void change(Player player, EditHolder holder, UnaryOperator<FighterAttack> update) {
        repository.find(holder.key()).ifPresent(current -> {
            FighterAttack updated = update.apply(current);
            if (!updated.equals(current)) {
                repository.save(updated);
                player.playSound(player.getLocation(), CLICK_SOUND, 0.35f, 1.6f);
            }
        });
        edit(player, holder);
    }
    private void create(Player player, FighterAttack template, Consumer<Player> back) {
        input.request(player, "Enter a name for the new ability:", name -> {
            String key = FighterAttack.normalizeKey(name);
            if (key.isEmpty()) {
                player.sendMessage(UiText.error("Use a name containing letters or numbers."));
                templates(player, back);
                return;
            }
            String base = key.substring(0, Math.min(58, key.length()));
            int suffix = 2;
            while (repository.find(key).isPresent())
                key = base + "_" + suffix++;
            FighterAttack created = template.copy(key, name);
            repository.save(created);
            edit(player, new EditHolder(key, EditorPage.DASHBOARD, back));
        }, () -> back.accept(player));
    }
    private void saveAssignment(Player player, AssignHolder holder, SpecialAttackOptions options) {
        holder.save().accept(options);
        assignments(player, new AssignHolder(options, holder.save(), holder.back(), holder.page()));
    }
    @EventHandler
    public void onDrag(InventoryDragEvent event) {
        if (event.getView().getTopInventory().getHolder() instanceof Holder)
            event.setCancelled(true);
    }
    private static int page(int requested, int size) {
        return Math.clamp(requested, 0, Math.max(0, (size - 1) / PAGE_SIZE));
    }
    private static Inventory menu(Holder holder, String title) {
        return Bukkit.createInventory(holder, 54, UiText.title(title));
    }
    private static void show(Player player, Inventory inventory) {
        GuiLayout.fillMainBar(inventory);
        player.openInventory(inventory);
    }
    private static void footer(Inventory inventory, int page, int size) {
        int pages = Math.max(1, (size + PAGE_SIZE - 1) / PAGE_SIZE);
        if (page > 0)
            inventory.setItem(45, GuiItems.previousPage(page, pages));
        inventory.setItem(49, GuiItems.back(""));
        if ((page + 1) * PAGE_SIZE < size)
            inventory.setItem(53, GuiItems.nextPage(page, pages));
    }

    static List<String> summary(FighterAttack attack) {
        List<String> lore = new ArrayList<>();
        lore.add(label(attack.shape()));
        lore.addAll(shapeDetails(attack));
        lore.addAll(effectsSummary(attack));
        lore.addAll(castingSummary(attack));
        return lore;
    }

    private static List<String> shapeDetails(FighterAttack attack) {
        List<String> lore = new ArrayList<>();
        Shape shape = attack.shape();
        if (shape.supportsOrigin())
            lore.add("Centred on " + (attack.origin() == Origin.NPC ? "caster" : "target"));
        String detail = switch (shape) {
            case SPHERE -> "Radius: " + format(attack.size()) + " blocks";
            case RING -> "Ring: " + format(attack.innerRadius()) + "–" + format(attack.size()) + " blocks";
            case CONE -> "Cone: " + format(attack.coneLength()) + " blocks · " + format(attack.angle()) + "°";
            case BEAM -> "Beam: " + format(attack.range()) + " blocks long · radius " + format(attack.size());
            case DASH -> switch (attack.dashMode()) {
                case BLINK -> "Blink: up to " + format(attack.blinkDistance()) + " blocks";
                case RUSH -> "Rush: up to " + format(attack.range()) + " blocks · path radius " + format(attack.size());
                case LEAP -> "Leap: up to " + format(attack.range()) + " blocks · landing radius "
                        + format(attack.landingRadius());
            };
            case SELF -> shapeDescription(shape);
        };
        lore.add(detail);
        return lore;
    }

    private static List<String> effectsSummary(FighterAttack attack) {
        List<String> lore = new ArrayList<>();
        if (attack.hitsVictims())
            lore.add("Damage: " + format(attack.damage()) + " HP");
        String victim = effectList(attack, false);
        if (!victim.isEmpty())
            lore.add("On hit: " + victim);
        String caster = effectList(attack, true);
        if (!caster.isEmpty())
            lore.add("Caster: " + caster);
        if (victim.isEmpty() && caster.isEmpty())
            lore.add("No additional effects");
        return lore;
    }

    private static List<String> castingSummary(FighterAttack attack) {
        List<String> lore = new ArrayList<>();
        String reach = attack.minRange() > 0
                ? format(attack.minRange()) + "–" + format(attack.range())
                : "up to " + format(attack.range());
        lore.add("Activation range: " + reach + " blocks");
        lore.add("Cast: " + modeLabel(attack.castMode())
                + (attack.castMode() == CastMode.DELAYED ? " (" + format(attack.delayTicks() / 20.0) + "s)" : "")
                + " · Cooldown: " + format(attack.cooldownTicks() / 20.0) + "s");
        if (attack.pulses() > 1)
            lore.add("Lingers: " + attack.pulses() + " pulses, every " + format(attack.pulseIntervalTicks() / 20.0)
                    + "s");
        lore.add("Automatic trigger: " + conditionLabel(attack.condition()));
        return lore;
    }

    private static String effectList(FighterAttack attack, boolean caster) {
        List<Effect> effects = attack.effects().stream().filter(effect -> effectAvailable(attack, effect))
                .filter(effect -> (effect.category() == EffectCategory.CASTER) == caster).sorted().toList();
        String names = effects.stream().limit(3)
                .map(effect -> label(effect) + (usesEffectLevel(effect) ? " " + roman(attack.effectLevel()) : ""))
                .collect(Collectors.joining(", "));
        return effects.size() > 3 ? names + " +" + (effects.size() - 3) : names;
    }

    private static String label(Enum<?> value) {
        return java.util.Arrays.stream(value.name().toLowerCase(Locale.ROOT).split("_"))
                .map(word -> Character.toUpperCase(word.charAt(0)) + word.substring(1))
                .collect(Collectors.joining(" "));
    }
    static String format(double value) {
        if (Math.abs(value - Math.rint(value)) < 0.001)
            return Long.toString(Math.round(value));
        return String.format(Locale.ROOT, "%.2f", value).replaceAll("0+$", "");
    }
    static String roman(int level) {
        return switch (level) {
            case 1 -> "I";
            case 2 -> "II";
            case 3 -> "III";
            case 4 -> "IV";
            case 5 -> "V";
            default -> Integer.toString(level);
        };
    }
    private static String hint(String action, String text) {
        return LegacyText.YELLOW + action + ": " + LegacyText.GRAY + text;
    }
    private static boolean isIconClick(InventoryClickEvent event) {
        return event.getClick() == ClickType.DROP || event.getClick() == ClickType.CONTROL_DROP;
    }

    private static List<String> iconHints() {
        return List.of(LegacyText.GOLD + "Q / Drop: " + LegacyText.GRAY + "Choose the icon");
    }

    /**
     * Choose the ability's icon by clicking an item in your inventory, as for scene
     * icons; a custom icon can be reset to the default one.
     */
    private void openIconPicker(Player player, String key, Consumer<Player> back, String backTo) {
        FighterAttack attack = repository.find(key).orElse(null);
        if (attack == null) {
            back.accept(player);
            return;
        }
        ItemPickerMenu.Button reset = attack.icon() == null
                ? null
                : new ItemPickerMenu.Button(
                        item(icon(attack), "Default Icon",
                                List.of(LegacyText.GRAY + "Go back to the icon of its",
                                        LegacyText.GRAY + "shape or look", "", hint("Click", "reset"))),
                        (clicker, event) -> setIcon(clicker, key, null, back, backTo));
        ItemStack current = attack.icon() == null ? new ItemStack(icon(attack)) : attack.icon();
        ItemPickerMenu.open(player,
                new ItemPickerMenu.Request("Ability Icon", current, attack.name(),
                        List.of(LegacyText.GRAY + "Shown in ability lists"), null, reset,
                        (clicker, picked) -> setIcon(clicker, key, picked, back, backTo), back, backTo));
    }

    private void setIcon(Player player, String key, ItemStack icon, Consumer<Player> back, String backTo) {
        repository.find(key).ifPresent(attack -> {
            repository.save(attack.withIcon(icon));
            player.sendMessage(UiText.info(icon == null ? "Ability icon reset." : "Ability icon set."));
        });
        back.accept(player);
    }

    private static ItemStack abilityItem(FighterAttack attack, String name, List<String> lore) {
        ItemStack icon = attack.icon();
        if (icon == null)
            icon = new ItemStack(icon(attack));
        return decorate(icon, name, lore);
    }

    private static Material icon(FighterAttack attack) {
        if (attack.blink())
            return Material.ENDER_PEARL;
        if (attack.leap())
            return Material.RABBIT_FOOT;
        return switch (attack.shape()) {
            case DASH, SELF -> shapeIcon(attack.shape());
            default -> AbilityVisuals.icon(attack.visual());
        };
    }
    private static Material shapeIcon(Shape shape) {
        return switch (shape) {
            case SPHERE -> Material.SLIME_BALL;
            case RING -> Material.TARGET;
            case CONE -> Material.HOPPER;
            case BEAM -> Material.END_ROD;
            case DASH -> Material.TRIDENT;
            case SELF -> Material.NETHER_STAR;
        };
    }
    private static String shapeDescription(Shape shape) {
        return switch (shape) {
            case SPHERE -> "A round area around the caster or a marked target position";
            case RING -> "A hollow ring; standing close to the centre is safe";
            case CONE -> "A widening cone aimed at the opponent";
            case BEAM -> "A narrow beam from the caster that stops at blocks";
            case DASH -> "Choose Rush, Blink or Leap under Movement";
            case SELF -> "Empowers the caster; only caster buffs apply";
        };
    }
    private static String rangeHelp(FighterAttack attack) {
        return switch (attack.shape()) {
            case BEAM -> "Opponent must be this close; also the beam's length";
            case DASH -> switch (attack.dashMode()) {
                case LEAP -> "Maximum distance to the marked landing point";
                case BLINK -> "How close the opponent must be to start casting";
                case RUSH -> "Opponent must be this close; also the furthest rush";
            };
            default -> "How close the opponent must be to start casting";
        };
    }
    private static String sizeHelp(Shape shape) {
        return switch (shape) {
            case DASH -> "How wide the path that hits victims is";
            default -> "Size of the affected area";
        };
    }
    private static List<String> shapeTips(FighterAttack attack) {
        return switch (attack.shape()) {
            case SPHERE -> List.of("Caster spheres follow the NPC during the delay",
                    "Target spheres keep the opponent's marked position");
            case RING ->
                List.of("Hits between the inner and outer radius", "Entities inside the inner radius are safe");
            case CONE -> List.of("Aim locks when casting starts", "Moving sideways dodges a delayed cone",
                    "Can linger and pulse, e.g. sustained breath");
            case BEAM -> List.of("Aim locks when casting starts; stops at blocks",
                    "Activation range is also the beam length", "Can linger and pulse, e.g. a searing ray");
            case DASH -> switch (attack.dashMode()) {
                case RUSH -> List.of("Hits along the path", "Stops in front of the target or a wall");
                case BLINK -> List.of("Chooses a nearby safe landing spot", "Only caster buffs apply");
                case LEAP -> List.of("Marks the target when casting starts",
                        "Jumps for 0.6 seconds and hits on landing", "Needs a clear arc and safe ground");
            };
            case SELF -> List.of("Applies caster buffs from Effects",
                    "Use a low-health trigger in Casting for a recovery spell");
        };
    }
    private static String modeLabel(CastMode mode) {
        return switch (mode) {
            case INSTANT -> "Instant";
            case DELAYED -> "Delayed";
            case NEXT_ATTACK -> "On Next Attack";
        };
    }
    private static Material modeIcon(CastMode mode) {
        return switch (mode) {
            case INSTANT -> Material.LIGHTNING_ROD;
            case DELAYED -> Material.CLOCK;
            case NEXT_ATTACK -> Material.ENCHANTED_BOOK;
        };
    }
    private static String modeDescription(CastMode mode) {
        return switch (mode) {
            case INSTANT -> "Release the ability immediately";
            case DELAYED -> "Pause and telegraph the area before releasing";
            case NEXT_ATTACK -> "Charge up; release on the next weapon hit (30s)";
        };
    }
    private static String conditionLabel(Condition condition) {
        return switch (condition) {
            case ALWAYS -> "Always";
            case CASTER_HURT -> "Caster below 50% health";
            case CASTER_CRITICAL -> "Caster below 25% health";
            case TARGET_WOUNDED -> "Target below 50% health";
        };
    }
    private static Material conditionIcon(Condition condition) {
        return switch (condition) {
            case ALWAYS -> Material.LIME_DYE;
            case CASTER_HURT -> Material.GLISTERING_MELON_SLICE;
            case CASTER_CRITICAL -> Material.FERMENTED_SPIDER_EYE;
            case TARGET_WOUNDED -> Material.SKELETON_SKULL;
        };
    }
    private static String conditionDescription(Condition condition) {
        return switch (condition) {
            case ALWAYS -> "Used whenever it is ready and in range";
            case CASTER_HURT -> "Saved for when the NPC is hurt";
            case CASTER_CRITICAL -> "A last resort when the NPC is nearly defeated";
            case TARGET_WOUNDED -> "A finisher once the opponent is weakened";
        };
    }
    private static ItemStack categoryHeader(EffectCategory category) {
        return switch (category) {
            case AFFLICTION -> GuiItems.sectionHeader(Material.RED_STAINED_GLASS_PANE, LegacyText.RED, "Afflictions",
                    "Ignite or weaken victims");
            case CONTROL -> GuiItems.sectionHeader(Material.LIGHT_BLUE_STAINED_GLASS_PANE, LegacyText.AQUA,
                    "Crowd Control", "Hinder or move victims");
            case CASTER -> GuiItems.sectionHeader(Material.LIME_STAINED_GLASS_PANE, LegacyText.GREEN, "Caster Buffs",
                    "Apply to the NPC on release");
        };
    }
    private static Material effectIcon(Effect effect) {
        return switch (effect) {
            case FIRE -> Material.FIRE_CHARGE;
            case POISON -> Material.POISONOUS_POTATO;
            case WITHER -> Material.WITHER_ROSE;
            case WEAKNESS -> Material.FERMENTED_SPIDER_EYE;
            case BLINDNESS -> Material.INK_SAC;
            case DARKNESS -> Material.SCULK_SENSOR;
            case NAUSEA -> Material.PUFFERFISH;
            case HUNGER -> Material.ROTTEN_FLESH;
            case SLOWNESS -> Material.COBWEB;
            case MINING_FATIGUE -> Material.PRISMARINE_SHARD;
            case LEVITATION -> Material.SHULKER_SHELL;
            case GLOWING -> Material.GLOWSTONE_DUST;
            case KNOCKBACK -> Material.PISTON;
            case PULL -> Material.LEAD;
            case LAUNCH -> Material.SLIME_BLOCK;
            case LIFE_DRAIN -> Material.GHAST_TEAR;
            case REGENERATION -> Material.GOLDEN_APPLE;
            case SPEED -> Material.SUGAR;
            case STRENGTH -> Material.BLAZE_ROD;
            case RESISTANCE -> Material.SHIELD;
            case ABSORPTION -> Material.GOLDEN_CARROT;
        };
    }
    private static String effectDescription(Effect effect) {
        return switch (effect) {
            case FIRE -> "Sets victims on fire";
            case POISON -> "Damage over time; cannot kill";
            case WITHER -> "Damage over time; can kill";
            case WEAKNESS -> "Reduces melee damage, including NPCs'";
            case BLINDNESS -> "Limits vision and prevents sprinting";
            case DARKNESS -> "Pulsing darkness that limits vision";
            case NAUSEA -> "Distorts the victim's screen";
            case HUNGER -> "Drains food";
            case SLOWNESS -> "Slows movement, including NPC navigation";
            case MINING_FATIGUE -> "Slows attacks and mining";
            case LEVITATION -> "Floats victims upwards";
            case GLOWING -> "Outlines victims through walls";
            case KNOCKBACK -> "Pushes victims away from the caster";
            case PULL -> "Draws victims towards the area's centre";
            case LAUNCH -> "Throws victims into the air";
            case LIFE_DRAIN -> "Heals the caster by damage dealt";
            case REGENERATION -> "Regenerates the caster's health";
            case SPEED -> "Makes the caster faster";
            case STRENGTH -> "Increases the caster's melee damage";
            case RESISTANCE -> "Reduces damage the caster takes";
            case ABSORPTION -> "Grants the caster extra absorption hearts";
        };
    }

    private static ItemStack item(Material material, String name, List<String> lore) {
        return decorate(new ItemStack(material), name, lore);
    }

    private static ItemStack decorate(ItemStack item, String name, List<String> lore) {
        return GuiItems.item(item, LegacyText.GOLD + name, lore.stream()
                .map(line -> line.isEmpty() || line.startsWith("\u00a7") ? line : LegacyText.GRAY + line).toList());
    }
}
