package dev.blockfolk.gui;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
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

import dev.blockfolk.input.ChatInputService;
import dev.blockfolk.model.GiveItem;
import dev.blockfolk.model.NpcDefinition;
import dev.blockfolk.model.Scene;
import dev.blockfolk.model.SceneRole;
import dev.blockfolk.repository.NpcDefinitionRepository;
import dev.blockfolk.repository.SceneRepository;
import dev.blockfolk.runtime.DeliveryItem;
import dev.blockfolk.util.LegacyText;
import dev.blockfolk.util.UiText;

/**
 * Edits a Give Item action: which item, how many, and who gets it. Every change
 * is saved at once, like the Player Task editor.
 */
public final class GiveItemGuiService implements Listener {

    private static final int PREVIEW_SLOT = 4;
    private static final int ITEM_SLOT = 11;
    private static final int AMOUNT_SLOT = 13;
    private static final int RECIPIENT_SLOT = 15;
    private static final int BACK_SLOT = 22;

    private final ChatInputService input;
    private final NpcDefinitionRepository definitions;
    private final SceneRepository scenes;

    public GiveItemGuiService(ChatInputService input, NpcDefinitionRepository definitions, SceneRepository scenes) {
        this.input = input;
        this.definitions = definitions;
        this.scenes = scenes;
    }

    private record EditorHolder(GiveItem give, String sceneKey, String roleId, Consumer<GiveItem> save,
            Consumer<Player> back) implements InventoryHolder {

        @Override
        public Inventory getInventory() {
            return null;
        }

        EditorHolder with(GiveItem updated) {
            return new EditorHolder(updated, sceneKey, roleId, save, back);
        }
    }

    private record RecipientChoice(String value, String name, Material icon, String summary) {
    }

    /**
     * Opens the editor; {@code save} receives every change, {@code back} returns to
     * the action row. {@code sceneKey} and {@code roleId} name the scene role whose
     * row this is, or are null outside scenes.
     */
    public void edit(Player player, GiveItem give, String sceneKey, String roleId, Consumer<GiveItem> save,
            Consumer<Player> back) {
        open(player, new EditorHolder(give, sceneKey, roleId, save, back));
    }

    /**
     * One line for action rows: "3 Bread to whoever triggered it". {@code scene}
     * names the roles a scene row may give to; null elsewhere.
     */
    public String summary(GiveItem give, Scene scene) {
        String what = give.everything()
                ? "Everything it carries"
                : (give.amount() > 1 ? give.amount() + " " : "") + DeliveryItem.name(give.item());
        if (give.drops())
            return give.everything()
                    ? "Everything it carries, into nearby chests or onto the ground"
                    : what + ", dropped on the ground";
        String to = give.roleId()
                .map(roleId -> scene == null
                        ? "a scene role (only inside its scene)"
                        : scene.findRole(roleId).map(this::roleName).orElse("a removed role (gives nothing)"))
                .orElse("whoever triggered it");
        return what + " to " + to;
    }

    // ------------------------------------------------------------------ menu

    private void open(Player player, EditorHolder holder) {
        GiveItem give = holder.give();
        Inventory inventory = Bukkit.createInventory(holder, 27, UiText.title("Give Item"));
        inventory.setItem(PREVIEW_SLOT,
                GuiItems.item(Material.BOOK, "Give Item",
                        List.of(LegacyText.WHITE + summary(give, scene(holder)), "",
                                LegacyText.GRAY + "The NPC shows the item in its hand for",
                                LegacyText.GRAY + "a second, then throws it over. Items it",
                                LegacyText.GRAY + "carries are used first; what it lacks",
                                LegacyText.GRAY + "is created, so the full amount arrives.")));
        inventory.setItem(ITEM_SLOT, itemButton(give));
        if (!give.everything())
            inventory.setItem(AMOUNT_SLOT, amountButton(give));
        inventory.setItem(RECIPIENT_SLOT, recipientButton(holder));
        inventory.setItem(BACK_SLOT, GuiItems.back("the action row"));
        player.openInventory(inventory);
    }

    private static ItemStack itemButton(GiveItem give) {
        if (give.everything())
            return GuiItems.item(Material.CHEST, "Item: Everything it carries",
                    List.of(LegacyText.GRAY + "Hands over its whole inventory", "",
                            GuiItems.hint("Left-click", "choose from your inventory"),
                            GuiItems.hint("Shift-click", "type an item name")));
        ItemStack sample = DeliveryItem.sample(give.item());
        List<String> lore = new ArrayList<>();
        lore.add(sample == null
                ? LegacyText.RED + "Unreadable item"
                : LegacyText.WHITE + DeliveryItem.name(give.item()));
        lore.add(DeliveryItem.isExact(give.item())
                ? LegacyText.GRAY + "Exactly this item, with its name and data"
                : LegacyText.GRAY + "A plain item of this type");
        lore.add("");
        lore.add(GuiItems.hint("Left-click", "choose from your inventory"));
        lore.add(GuiItems.hint("Shift-click", "type an item name"));
        lore.add(GuiItems.hint("Right-click", "give everything it carries"));
        return GuiItems.item(sample == null ? new ItemStack(Material.BARRIER) : sample, LegacyText.GOLD + "Item", lore);
    }

    private static ItemStack amountButton(GiveItem give) {
        ItemStack item = GuiItems.item(Material.HOPPER, "Amount: " + give.amount(),
                List.of(LegacyText.GRAY + "How many to hand over", "", GuiItems.hint("Left-click", "+1 · Shift: +10"),
                        GuiItems.hint("Right-click", "-1 · Shift: -10")));
        item.setAmount(Math.clamp(give.amount(), 1, 64));
        return item;
    }

    private ItemStack recipientButton(EditorHolder holder) {
        List<RecipientChoice> choices = recipientChoices(holder);
        int selected = selectedChoice(choices, holder.give().recipient());
        List<GuiItems.Option> options = choices.stream()
                .map(choice -> new GuiItems.Option(choice.icon(), choice.name(), choice.summary())).toList();
        return GuiItems.cycle("To", options, selected,
                holder.sceneKey() == null ? List.of("Inside a scene, other roles can be chosen too") : List.of());
    }

    /**
     * The triggering player or NPC, the ground, and every other role of the scene.
     */
    private List<RecipientChoice> recipientChoices(EditorHolder holder) {
        List<RecipientChoice> choices = new ArrayList<>();
        choices.add(new RecipientChoice(GiveItem.TRIGGER, "Whoever triggered it", Material.PLAYER_HEAD,
                "the player or NPC, else the nearest player"));
        choices.add(new RecipientChoice(GiveItem.DROP, "Drop on the ground", Material.DROPPER, "in front of the NPC"));
        Scene scene = scene(holder);
        if (scene != null) {
            for (SceneRole role : scene.getRoles()) {
                if (role.getId().equals(holder.roleId()) || role.getPresetKey() == null)
                    continue;
                choices.add(new RecipientChoice(role.reference(), roleName(role), Material.ARMOR_STAND,
                        "the NPC playing this role"));
            }
        }
        String current = holder.give().recipient();
        if (choices.stream().noneMatch(choice -> choice.value().equals(current)))
            choices.add(new RecipientChoice(current, "Missing role", Material.BARRIER, "gives nothing"));
        return choices;
    }

    private static int selectedChoice(List<RecipientChoice> choices, String value) {
        for (int index = 0; index < choices.size(); index++) {
            if (Objects.equals(choices.get(index).value(), value))
                return index;
        }
        return 0;
    }

    private Scene scene(EditorHolder holder) {
        return holder.sceneKey() == null ? null : scenes.find(holder.sceneKey()).orElse(null);
    }

    private String roleName(SceneRole role) {
        String preset = role.getPresetKey() == null
                ? null
                : definitions.find(role.getPresetKey()).map(NpcDefinition::getDisplayName).orElse(null);
        return (preset == null ? role.getId() : preset) + " (scene role)";
    }

    // ---------------------------------------------------------------- clicks

    @EventHandler
    public void onClick(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)
                || !(event.getView().getTopInventory().getHolder() instanceof EditorHolder holder))
            return;
        event.setCancelled(true);
        int slot = event.getRawSlot();
        if (slot < 0 || slot >= event.getView().getTopInventory().getSize())
            return;
        GiveItem give = holder.give();
        int direction = GuiItems.cycleDirection(event.getClick());
        switch (slot) {
            case BACK_SLOT -> holder.back().accept(player);
            case ITEM_SLOT -> {
                if (event.isShiftClick())
                    requestItem(player, holder);
                else if (event.isRightClick())
                    update(player, holder, give.withItem(null));
                else if (event.isLeftClick())
                    openPicker(player, holder);
            }
            case AMOUNT_SLOT -> {
                if (!give.everything() && direction != 0)
                    update(player, holder,
                            give.withAmount(give.amount() + direction * (event.isShiftClick() ? 10 : 1)));
            }
            case RECIPIENT_SLOT -> {
                if (direction == 0)
                    return;
                List<RecipientChoice> choices = recipientChoices(holder);
                int next = Math.floorMod(selectedChoice(choices, give.recipient()) + direction, choices.size());
                update(player, holder, give.withRecipient(choices.get(next).value()));
            }
            default -> {
            }
        }
    }

    @EventHandler
    public void onDrag(InventoryDragEvent event) {
        if (event.getView().getTopInventory().getHolder() instanceof EditorHolder)
            event.setCancelled(true);
    }

    private void update(Player player, EditorHolder holder, GiveItem give) {
        holder.save().accept(give);
        GuiItems.click(player);
        open(player, holder.with(give));
    }

    /**
     * Picks the item by clicking it in your inventory. A plain item stands for its
     * type; one with a name, enchantments, or other data is given exactly as it is.
     */
    private void openPicker(Player player, EditorHolder holder) {
        GiveItem give = holder.give();
        ItemStack current = give.everything() ? null : DeliveryItem.sample(give.item());
        ItemPickerMenu.Button typed = new ItemPickerMenu.Button(
                GuiItems.item(Material.OAK_SIGN, "Type a Name",
                        List.of(LegacyText.GRAY + "For an item you do not have,", LegacyText.GRAY + "such as bread", "",
                                GuiItems.hint("Click", "type an item name"))),
                (clicker, event) -> requestItem(clicker, holder));
        ItemPickerMenu.Button everything = new ItemPickerMenu.Button(
                GuiItems.item(Material.CHEST, "Everything It Carries",
                        List.of(LegacyText.GRAY + "Hand over its whole inventory", "",
                                GuiItems.hint("Click", "choose this"))),
                (clicker, event) -> update(clicker, holder, holder.give().withItem(null)));
        ItemPickerMenu.open(player,
                new ItemPickerMenu.Request("Item to Give", current,
                        current == null ? null : DeliveryItem.name(give.item()), List.of(), typed, everything,
                        (clicker, picked) -> update(clicker, holder,
                                holder.give()
                                        .withItem(DeliveryItem.isSpecial(picked)
                                                ? DeliveryItem.exactValue(picked)
                                                : DeliveryItem.typeValue(picked.getType()))),
                        clicker -> open(clicker, holder), "Give Item"));
    }

    private void requestItem(Player player, EditorHolder holder) {
        input.request(player, "Type the item to give (such as bread):", value -> {
            Material material = Material.matchMaterial(value.trim().replace(' ', '_'));
            if (material == null || !material.isItem() || material.isAir()) {
                player.sendMessage(UiText.error("'" + value.trim() + "' is not an item."));
                open(player, holder);
                return;
            }
            update(player, holder, holder.give().withItem(DeliveryItem.typeValue(material)));
        }, () -> open(player, holder));
    }
}
