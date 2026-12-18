package dev.blockfolk.gui;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.ToDoubleFunction;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryAction;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryType.SlotType;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.InventoryView;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitScheduler;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedConstruction;
import org.mockito.MockedStatic;

import dev.blockfolk.combat.NpcSpecialAttackService;
import dev.blockfolk.fighters.FighterAttack;
import dev.blockfolk.fighters.FighterAttack.*;
import dev.blockfolk.fighters.FighterTemplates;
import dev.blockfolk.input.ChatInputService;
import dev.blockfolk.model.SpecialAttackOptions;
import dev.blockfolk.repository.FighterAttackRepository;
import net.kyori.adventure.audience.Audience;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickCallback;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;

class AbilitiesGuiServiceTest {
    @Test
    void dashboardUsesTheNpcAndSceneHeadingSlotsWithControlsBelow() {
        try (Editor editor = new Editor(attack().shape(Shape.RING).visual(Visual.ICE).build())) {
            editor.openFromLibrary();
            assertEquals(Material.LIGHT_BLUE_STAINED_GLASS_PANE, editor.materialAt("Shape", 10));
            assertEquals(Material.RED_STAINED_GLASS_PANE, editor.materialAt("Effects", 12));
            assertEquals(Material.PURPLE_STAINED_GLASS_PANE, editor.materialAt("Look & Sound", 14));
            assertEquals(Material.LIME_STAINED_GLASS_PANE, editor.materialAt("Casting", 16));
            assertEquals(19, editor.slot("Ring"));
            assertEquals(21, editor.slot("Damage & Effects"));
            assertEquals(23, editor.slot("Ice"));
            assertEquals(25, editor.slot("Delayed"));
        }
    }

    @ParameterizedTest
    @EnumSource(value = ClickType.class, names = {"MIDDLE", "RIGHT"})
    void dashboardIconSupportsChangingTheIconAndRenaming(ClickType click) {
        try (Editor editor = new Editor(attack().build())) {
            editor.openFromLibrary();
            assertFalse(editor.has("Rename"));
            editor.click("Test Ability", ClickType.LEFT);
            assertTrue(editor.has("Choose an Item"));
            editor.pickIcon(new ItemStack(Material.CONDUIT));
            assertEquals(Material.CONDUIT, editor.saved().icon().getType());
            assertEquals(Material.CONDUIT, editor.materialAt("Test Ability", 4));
            verifyNoInteractions(editor.input);

            editor.click("Test Ability", click);
            ArgumentCaptor<Consumer<String>> name = ArgumentCaptor.captor();
            verify(editor.input).request(eq(editor.player), eq("Enter the ability display name:"), name.capture(),
                    any(Runnable.class));
            name.getValue().accept("Renamed Ability");
            assertEquals("test_ability", editor.saved().key());
            assertEquals(Material.CONDUIT, editor.materialAt("Renamed Ability", 4));
        }
    }

    @ParameterizedTest
    @EnumSource(Shape.class)
    void showsTheGeometryAndCastingControlsThatApplyToEachShape(Shape shape) {
        FighterAttack attack = attack().shape(shape).build();
        try (Editor editor = new Editor(attack)) {
            editor.openFromLibrary();
            editor.openSection("Shape");
            assertEquals(Material.LIGHT_BLUE_STAINED_GLASS_PANE, editor.materialAt("Shapes", 9));
            assertEquals(11, editor.slot("Sphere"));
            assertEquals(16, editor.slot("Self"));
            assertNull(editor.inventory.getItem(10));
            assertFalse(editor.has("Leap"));
            assertNull(editor.inventory.getItem(17));
            assertFalse(editor.has("Teleport"));
            assertNull(editor.inventory.getItem(28));
            Set<String> geometry = switch (shape) {
                case SPHERE -> Set.of("Centre", "Area Radius");
                case RING -> Set.of("Centre", "Outer Radius", "Safe Inner Radius");
                case CONE -> Set.of("Cone Angle", "Cone Length");
                case BEAM -> Set.of("Beam Radius", "Casting");
                case DASH -> Set.of("Path Radius", "Casting", "Movement");
                case SELF -> Set.of();
            };
            for (String name : List.of("Centre", "Area Radius", "Outer Radius", "Safe Inner Radius", "Cone Angle",
                    "Cone Length", "Beam Radius", "Path Radius", "Landing Radius", "Blink Distance", "Casting",
                    "Movement")) {
                assertEquals(geometry.contains(name), editor.has(name), name);
            }
            if (editor.has("Casting")) {
                editor.click("Casting");
            } else {
                editor.click("Back");
                editor.openSection("Casting");
            }
            assertTrue(editor.has("Activation Range"));
            assertTrue(editor.has("Minimum Range"));
            assertFalse(editor.has("Movement"));
            assertEquals(shape.supportsPulses(), editor.has("Pulses"));
            assertFalse(editor.has("Pulse Interval"));
            if (shape.supportsPulses()) {
                editor.click("Pulses", ClickType.RIGHT);
                assertTrue(editor.has("Pulse Interval"));
                editor.click("Pulses");
                assertFalse(editor.has("Pulse Interval"));
            }
        }
    }

    @ParameterizedTest
    @CsvSource({"SPHERE, Sphere, Area Radius, 0.25, false", "RING, Ring, Outer Radius, 0.25, false",
            "CONE, Cone, Cone Length, 1, false", "BEAM, Beam, Beam Radius, 0.25, false",
            "DASH, Dash, Path Radius, 0.25, false", "DASH, Dash, Blink Distance, 0.25, true"})
    void selectedShapeIconAdjustsItsPrimaryDimension(Shape shape, String icon, String control, double step,
            boolean blink) {
        FighterAttack attack = attack().shape(shape).size(4).coneLength(4).blink(blink).blinkDistance(4).build();
        ToDoubleFunction<FighterAttack> dimension = blink
                ? FighterAttack::blinkDistance
                : shape == Shape.CONE ? FighterAttack::coneLength : FighterAttack::size;
        try (Editor editor = new Editor(attack)) {
            editor.openFromLibrary();
            editor.openSection("Shape");

            editor.click(icon);
            assertEquals(4 - step, dimension.applyAsDouble(editor.saved()));
            editor.click(icon, ClickType.RIGHT);
            assertEquals(4, dimension.applyAsDouble(editor.saved()));
            editor.click(icon, ClickType.SHIFT_RIGHT);
            assertEquals(4 + 5 * step, dimension.applyAsDouble(editor.saved()));

            editor.click(icon, ClickType.MIDDLE);
            ArgumentCaptor<Consumer<String>> value = ArgumentCaptor.captor();
            verify(editor.input).request(eq(editor.player), eq("Enter a numeric value:"), value.capture(),
                    any(Runnable.class));
            value.getValue().accept("5.5");
            assertEquals(5.5, dimension.applyAsDouble(editor.saved()));

            editor.click(control);
            assertEquals(5.5 - step, dimension.applyAsDouble(editor.saved()));
            assertEquals(shape, editor.saved().shape());
        }
    }

    @Test
    void dashCyclesMovementAndKeepsEachDimension() {
        FighterAttack dash = attack().shape(Shape.DASH).size(0.75).effects(Effect.FIRE, Effect.SPEED).build();
        try (Editor editor = new Editor(dash)) {
            editor.openFromLibrary();
            editor.openSection("Shape");
            editor.click("Movement: Rush");
            assertTrue(editor.has("Movement: Blink"));
            assertTrue(editor.saved().blink());
            assertEquals(Shape.DASH, editor.saved().shape());
            editor.click("Back");
            editor.openSection("Effects");
            assertTrue(editor.has("Speed"));
            assertFalse(editor.has("Damage"));
            assertFalse(editor.has("Fire"));
            editor.click("Back");
            editor.openSection("Shape");
            assertFalse(editor.has("Path Radius"));
            editor.click("Blink Distance", ClickType.RIGHT);
            assertEquals(dash.blinkDistance() + 0.25, editor.saved().blinkDistance());
            editor.click("Movement: Blink");
            assertTrue(editor.has("Movement: Leap"));
            assertTrue(editor.saved().leap());
            assertFalse(editor.saved().blink());
            assertFalse(editor.has("Path Radius"));
            assertFalse(editor.has("Blink Distance"));
            editor.click("Landing Radius", ClickType.RIGHT);
            editor.click("Dash", ClickType.RIGHT);
            assertEquals(2.5, editor.saved().landingRadius());
            editor.click("Movement: Leap");
            assertTrue(editor.has("Path Radius"));
            assertEquals(dash.toBuilder().blinkDistance(dash.blinkDistance() + 0.25).landingRadius(2.5).build(),
                    editor.saved());
            editor.click("Movement: Rush", ClickType.RIGHT);
            assertTrue(editor.saved().leap());
            assertEquals(2.5, editor.saved().landingRadius());
            editor.click("Back");
            editor.openSection("Effects");
            assertTrue(editor.has("Damage"));
            assertTrue(editor.has("Fire"));
        }
    }

    @Test
    void showsDelayOnlyForDelayedCastsAndKeepsTheSelectedMode() {
        try (Editor editor = new Editor(attack().castMode(CastMode.INSTANT).build())) {
            editor.openFromLibrary();
            editor.openSection("Casting");
            assertEquals(Material.YELLOW_STAINED_GLASS_PANE, editor.materialAt("Cast Mode", 9));
            assertEquals(Material.LIGHT_BLUE_STAINED_GLASS_PANE, editor.materialAt("Timing", 18));
            assertEquals(Material.LIME_STAINED_GLASS_PANE, editor.materialAt("Range", 27));
            assertEquals(Material.PURPLE_STAINED_GLASS_PANE, editor.materialAt("Automatic Trigger", 36));
            assertEquals(20, editor.slot("Cooldown"));
            assertEquals(29, editor.slot("Activation Range"));
            assertEquals(38, editor.slot("Always"));
            assertFalse(editor.has("Cast Delay"));
            editor.click("Delayed");
            assertTrue(editor.has("Cast Delay"));
            assertEquals(20, editor.saved().delayTicks());
            editor.click("Cast Delay", ClickType.SHIFT_LEFT);
            assertEquals(1, editor.saved().delayTicks());
            assertEquals(CastMode.DELAYED, editor.saved().castMode());
            editor.click("On Next Attack");
            assertFalse(editor.has("Cast Delay"));
            assertEquals(CastMode.NEXT_ATTACK, editor.saved().castMode());
        }
    }

    @Test
    void effectsShowTheControlsTheyUseAndCombineMovementWithPotionEffects() {
        try (Editor editor = new Editor(attack().damage(0).effects(Effect.FIRE).build())) {
            editor.openFromLibrary();
            editor.openSection("Effects");
            assertTrue(editor.has("Fire"));
            assertTrue(editor.has("Effect Duration"));
            assertFalse(editor.has("Effect Level"));
            assertFalse(editor.has("Life Drain"));
            assertFalse(editor.has("Force"));
            editor.click("Damage", ClickType.RIGHT);
            editor.click("Life Drain");
            editor.click("Damage");
            assertFalse(editor.has("Life Drain"));
            assertTrue(editor.saved().effects().contains(Effect.LIFE_DRAIN));
            editor.click("Add Effects");
            editor.click("Pull");
            editor.click("Knockback");
            editor.click("Launch");
            editor.click("Slowness");
            editor.click("Speed");
            editor.click("Back");
            assertTrue(editor.has("Effect Level"));
            assertTrue(editor.has("Force"));
            assertEquals(Set.of(Effect.FIRE, Effect.SLOWNESS, Effect.KNOCKBACK, Effect.LAUNCH, Effect.SPEED,
                    Effect.LIFE_DRAIN), editor.saved().effects());
            editor.click("Damage", ClickType.RIGHT);
            assertTrue(editor.has("Life Drain"));
        }
    }

    @Test
    void confirmsShapeResetsAndRestoresHiddenEffectsWhenTheyApplyAgain() {
        FighterAttack attack = attack().origin(Origin.TARGET).pulses(3).size(0.75)
                .effects(Effect.FIRE, Effect.LIFE_DRAIN, Effect.PULL, Effect.SPEED).build();
        try (Editor editor = new Editor(attack)) {
            editor.openFromLibrary();
            editor.openSection("Shape");
            editor.click("Self");
            assertTrue(editor.has("Confirm"));
            assertEquals(attack, editor.saved());
            editor.click("Cancel");
            assertEquals(attack, editor.saved());
            editor.click("Self");
            editor.click("Confirm");
            assertEquals(Shape.SELF, editor.saved().shape());
            assertEquals(Origin.NPC, editor.saved().origin());
            assertEquals(1, editor.saved().pulses());
            assertEquals(attack.effects(), editor.saved().effects());
            assertEquals(attack.damage(), editor.saved().damage());
            editor.click("Back");
            editor.openSection("Effects");
            assertTrue(editor.has("Speed"));
            assertTrue(editor.has("Effect Level"));
            for (String name : List.of("Damage", "Life Drain", "Fire", "Pull", "Force"))
                assertFalse(editor.has(name), name);
            editor.click("Add Effects");
            assertTrue(editor.has("Caster Buffs"));
            assertFalse(editor.has("Afflictions"));
            assertFalse(editor.has("Crowd Control"));
            editor.click("Back");
            editor.click("Back");
            editor.openSection("Shape");
            editor.click("Sphere");
            editor.click("Back");
            editor.openSection("Effects");
            assertTrue(editor.has("Damage"));
            assertTrue(editor.has("Life Drain"));
            assertTrue(editor.has("Fire"));
            assertTrue(editor.has("Pull"));
        }
    }

    @Test
    void effectsRowsLeaveAGapAndThePickerKeepsLargerCombinationsEditable() {
        try (Editor editor = new Editor(attack().effects(Effect.values()).build())) {
            editor.openFromLibrary();
            editor.openSection("Effects");
            assertEquals(Material.RED_STAINED_GLASS_PANE, editor.materialAt("Damage & Settings", 9));
            assertNull(editor.inventory.getItem(10));
            assertEquals(11, editor.slot("Damage"));
            assertEquals(12, editor.slot("Life Drain"));
            assertEquals(13, editor.slot("Effect Duration"));
            for (int slot = 18; slot < 27; slot++)
                assertNull(editor.inventory.getItem(slot), "Blank row at slot " + slot);
            assertFalse(editor.has("Absorption"));
            assertTrue(editor.saved().effects().contains(Effect.ABSORPTION));
            assertEquals(Material.LIME_STAINED_GLASS_PANE, editor.materialAt("Add Effects", 27));
            assertEquals(Material.LIME_STAINED_GLASS_PANE, editor.inventory.getItem(36).getType());
            assertNull(editor.inventory.getItem(28));
            assertEquals(14, editor.slot("Effect Level"));
            assertEquals(15, editor.slot("Force"));
            assertEquals(49, editor.slot("Back"));
            editor.click(36, ClickType.LEFT);
            assertEquals(Material.RED_STAINED_GLASS_PANE, editor.materialAt("Afflictions", 9));
            assertEquals(Material.LIGHT_BLUE_STAINED_GLASS_PANE, editor.materialAt("Crowd Control", 27));
            assertEquals(Material.LIME_STAINED_GLASS_PANE, editor.materialAt("Caster Buffs", 36));
            editor.click("Hunger");
            editor.click("Launch");
            editor.click("Absorption");
            editor.click("Back");
            assertTrue(editor.has("Add Effects"));
            assertFalse(editor.saved().effects().contains(Effect.ABSORPTION));
            assertFalse(editor.has("Hunger"));
            assertFalse(editor.has("Launch"));
            assertFalse(editor.has("Absorption"));
        }
    }

    @Test
    void previewReturnsToTheSamePageAndAssignmentScreen() {
        FighterAttack preset = FighterTemplates.preset("poison_cloud").orElseThrow();
        try (Editor editor = new Editor(preset);
                var previews = mockStatic(NpcSpecialAttackService.class);
                var clicks = mockStatic(ClickEvent.class, CALLS_REAL_METHODS)) {
            var callback = new AtomicReference<ClickCallback<Audience>>();
            ClickEvent link = ClickEvent.runCommand("/preview-test");
            clicks.when(() -> ClickEvent.callback(any(), any(ClickCallback.Options.class))).thenAnswer(call -> {
                callback.set(call.getArgument(0));
                return link;
            });
            var options = SpecialAttackOptions.disabled().toggle(preset.key());
            editor.gui.openAssignments(editor.player, options, ignored -> fail("Edited the assignment"), ignored -> {
            });
            editor.click(preset.name(), ClickType.LEFT);
            editor.openSection("Look & Sound");
            editor.click("Preview");
            assertNull(editor.inventory);
            previews.verify(() -> NpcSpecialAttackService.preview(editor.player, preset));
            assertNotNull(callback.get());
            callback.get().accept(editor.player);
            assertTrue(editor.has("Glow"));
            editor.click("Back");
            assertTrue(editor.has("Look & Sound"));
            editor.click("Back");
            assertTrue(editor.has("Manage Ability Library"));
        }
    }

    @Test
    void assignmentListShowsOnlyAssignedAbilitiesAndAddOpensThePicker() {
        FighterAttack poison = FighterTemplates.preset("poison_cloud").orElseThrow();
        FighterAttack custom = attack().build();
        try (Editor editor = new Editor(poison)) {
            editor.attacks.put(custom.key(), custom);
            var saved = new AtomicReference<SpecialAttackOptions>();
            editor.gui.openAssignments(editor.player, SpecialAttackOptions.disabled(), saved::set, ignored -> {
            });
            assertTrue(editor.has("No Abilities Assigned"));
            assertFalse(editor.has(poison.name()));

            editor.click("Add Ability");
            assertTrue(editor.has(poison.name()));
            assertTrue(editor.has(custom.name()));
            editor.click(custom.name(), ClickType.SHIFT_LEFT);
            assertTrue(saved.get().assignedAttackKeys().contains(custom.key()));
            assertTrue(editor.has("Create Ability"));
            editor.click(poison.name());
            assertEquals(Set.of(poison.key(), custom.key()), saved.get().assignedAttackKeys());
            assertTrue(editor.has("Add Ability"));
            assertTrue(editor.has(poison.name()));

            editor.click(poison.name(), ClickType.RIGHT);
            assertEquals(Set.of(custom.key()), saved.get().assignedAttackKeys());
            assertFalse(editor.has(poison.name()));
        }
    }

    @Test
    void templateCreationOpensTheDashboardAndBackReturnsToTheLibrary() {
        try (Editor editor = new Editor(attack().build())) {
            editor.gui.open(editor.player);
            editor.click("Create Ability");
            editor.click("Frost Nova");
            ArgumentCaptor<Consumer<String>> name = ArgumentCaptor.captor();
            verify(editor.input).request(eq(editor.player), anyString(), name.capture(), any(Runnable.class));
            name.getValue().accept("New Frost Spell");
            assertEquals(Shape.RING, editor.attacks.get("new_frost_spell").shape());
            for (String card : List.of("Shape", "Effects", "Look & Sound", "Casting"))
                assertTrue(editor.has(card), card);
            editor.click("Back");
            assertTrue(editor.has("New Frost Spell"));
        }
    }

    private static FighterAttack.Builder attack() {
        return FighterAttack.builder("test_ability", "Test Ability");
    }

    private static final class Editor implements AutoCloseable {
        private final Player player = mock(Player.class);
        private final ChatInputService input = mock(ChatInputService.class);
        private final AbilitiesGuiService gui;
        private final MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class);
        private final MockedConstruction<ItemStack> itemStacks;
        private final Map<String, FighterAttack> attacks = new LinkedHashMap<>();
        private final Map<Inventory, ItemStack[]> menus = new IdentityHashMap<>();
        private final Map<ItemStack, String> labels = new IdentityHashMap<>();
        private final InventoryView view = mock(InventoryView.class);
        private final String key;
        private Inventory inventory;

        Editor(FighterAttack attack) {
            key = attack.key();
            attacks.put(key, attack);
            FighterAttackRepository repository = mock(FighterAttackRepository.class);
            when(repository.find(anyString()))
                    .thenAnswer(call -> Optional.ofNullable(attacks.get(call.getArgument(0))));
            when(repository.findAll()).thenAnswer(call -> List.copyOf(attacks.values()));
            doAnswer(call -> {
                FighterAttack updated = call.getArgument(0);
                attacks.put(updated.key(), updated);
                return null;
            }).when(repository).save(any(FighterAttack.class));
            Plugin plugin = mock(Plugin.class);
            BukkitScheduler scheduler = mock(BukkitScheduler.class);
            bukkit.when(Bukkit::getScheduler).thenReturn(scheduler);
            when(scheduler.runTask(eq(plugin), any(Runnable.class))).thenAnswer(call -> {
                call.<Runnable>getArgument(1).run();
                return null;
            });
            bukkit.when(() -> Bukkit.createInventory(any(InventoryHolder.class), anyInt(), any(Component.class)))
                    .thenAnswer(call -> {
                        Inventory menu = mock(Inventory.class);
                        int size = call.getArgument(1);
                        when(menu.getHolder()).thenReturn(call.getArgument(0));
                        when(menu.getSize()).thenReturn(size);
                        var slots = new ItemStack[size];
                        menus.put(menu, slots);
                        when(menu.getItem(anyInt())).thenAnswer(get -> slots[get.<Integer>getArgument(0)]);
                        doAnswer(set -> {
                            slots[set.<Integer>getArgument(0)] = set.getArgument(1);
                            return null;
                        }).when(menu).setItem(anyInt(), any(ItemStack.class));
                        return menu;
                    });
            itemStacks = mockConstruction(ItemStack.class, (stack, context) -> {
                ItemMeta meta = mock(ItemMeta.class);
                when(stack.clone()).thenReturn(stack);
                when(stack.getItemMeta()).thenReturn(meta);
                when(stack.getType()).thenReturn((Material) context.arguments().getFirst());
                doAnswer(call -> {
                    labels.put(stack, PlainTextComponentSerializer.plainText().serialize(call.getArgument(0)));
                    return null;
                }).when(meta).displayName(any(Component.class));
            });
            when(player.isOnline()).thenReturn(true);
            when(player.hasPermission("blockfolk.admin")).thenReturn(true);
            when(player.getUniqueId()).thenReturn(UUID.randomUUID());
            when(player.getOpenInventory()).thenReturn(view);
            when(view.getTopInventory()).thenAnswer(call -> inventory);
            when(view.getPlayer()).thenReturn(player);
            when(player.openInventory(any(Inventory.class))).thenAnswer(call -> {
                inventory = call.getArgument(0);
                return view;
            });
            doAnswer(call -> {
                inventory = null;
                return null;
            }).when(player).closeInventory();
            gui = new AbilitiesGuiService(plugin, repository, input,
                    ignored -> fail("Unexpected exit from the editor"));
        }

        void openFromLibrary() {
            gui.open(player);
            click(saved().name());
        }

        FighterAttack saved() {
            return attacks.get(key);
        }

        boolean has(String name) {
            return slot(name) >= 0;
        }

        Material materialAt(String name, int slot) {
            assertEquals(slot, slot(name));
            return inventory.getItem(slot).getType();
        }

        void openSection(String name) {
            int header = slot(name);
            assertTrue(header >= 0, "Missing heading " + name);
            click(header + 9, ClickType.LEFT);
        }

        void click(String name) {
            click(name, ClickType.LEFT);
        }

        void click(String name, ClickType button) {
            int slot = slot(name);
            assertTrue(slot >= 0, "Missing button " + name);
            click(slot, button);
        }

        private void click(int slot, ClickType button) {
            var event = new InventoryClickEvent(view, SlotType.CONTAINER, slot, button, InventoryAction.NOTHING);
            gui.onClick(event);
            assertTrue(event.isCancelled());
        }

        /**
         * Picks {@code icon} in the open item picker, as if clicked in the inventory.
         */
        void pickIcon(ItemStack icon) {
            when(view.getCursor()).thenReturn(icon);
            var event = new InventoryClickEvent(view, SlotType.CONTAINER, ItemPickerMenu.ITEM_SLOT, ClickType.LEFT,
                    InventoryAction.NOTHING);
            new ItemPickerMenu().onClick(event);
            assertTrue(event.isCancelled());
        }

        int slot(String name) {
            ItemStack[] slots = menus.get(inventory);
            for (int slot = 0; slot < slots.length; slot++) {
                String label = labels.getOrDefault(slots[slot], "");
                if (label.equals(name) || label.startsWith(name + ":"))
                    return slot;
            }
            return -1;
        }

        @Override
        public void close() {
            itemStacks.close();
            bukkit.close();
        }
    }
}
