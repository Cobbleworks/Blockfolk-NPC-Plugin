package dev.blockfolk.runtime;

import java.util.Base64;

import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import dev.blockfolk.model.PlayerTask;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;

/**
 * The item a Deliver task asks for. Its target is either an item type key
 * ({@code wheat}: any wheat counts) or {@code item:<data>}, one exact item with
 * its name, enchantments and everything else, where only the amount may differ.
 */
public final class DeliveryItem {

    private DeliveryItem() {
    }

    /** Any item of this type. */
    public static String typeValue(Material material) {
        return material.getKey().getKey();
    }

    /** Only items exactly like {@code item}. */
    public static String exactValue(ItemStack item) {
        ItemStack single = item.clone();
        single.setAmount(1);
        return PlayerTask.EXACT_ITEM_PREFIX
                + Base64.getUrlEncoder().withoutPadding().encodeToString(single.serializeAsBytes());
    }

    public static boolean isExact(String target) {
        return PlayerTask.exactItemData(target).isPresent();
    }

    /**
     * What the task asks for as an item: the exact item, a plain item of the type,
     * or null when the target names no item.
     */
    public static ItemStack sample(String target) {
        var data = PlayerTask.exactItemData(target);
        if (data.isPresent()) {
            try {
                return ItemStack.deserializeBytes(Base64.getUrlDecoder().decode(data.get()));
            } catch (RuntimeException exception) {
                // Unreadable, for example after a downgrade; nothing can match it.
                return null;
            }
        }
        Material material = target == null ? null : Material.matchMaterial(target);
        return material == null || !material.isItem() || material.isAir() ? null : new ItemStack(material);
    }

    /** Whether {@code item} counts towards a task with this target. */
    public static boolean matches(String target, ItemStack sample, ItemStack item) {
        if (sample == null || item == null || item.getType().isAir())
            return false;
        return isExact(target) ? item.isSimilar(sample) : item.getType() == sample.getType();
    }

    /** Whether picking {@code item} should ask for this exact item by default. */
    public static boolean isSpecial(ItemStack item) {
        return !item.isSimilar(new ItemStack(item.getType()));
    }

    /** "Wheat", or an exact item's own name, such as "Grandma's Letter". */
    public static String name(String target) {
        ItemStack sample = sample(target);
        if (sample == null)
            return "items";
        if (isExact(target) && sample.hasItemMeta()) {
            ItemMeta meta = sample.getItemMeta();
            var named = meta.hasDisplayName() ? meta.displayName() : meta.hasItemName() ? meta.itemName() : null;
            if (named != null) {
                String plain = PlainTextComponentSerializer.plainText().serialize(named).strip();
                if (!plain.isEmpty())
                    return plain;
            }
        }
        return PlayerTaskText.pretty(sample.getType().getKey().getKey());
    }
}
