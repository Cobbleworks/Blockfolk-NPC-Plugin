package dev.blockfolk.model;

import java.util.ArrayList;
import java.util.List;
import java.util.function.DoubleSupplier;

import org.bukkit.inventory.ItemStack;

/**
 * The one inventory an NPC carries. Its slots are the item slots of the
 * Equipment & Inventory rows, read row by row, so slot 0 is the first slot of
 * the Common row. A preset's starting inventory uses the same slots, and each
 * row sets the death-drop chance of the starting items placed in it; whatever
 * the NPC gains at runtime always drops.
 */
public final class NpcInventory {

    /** Item slots in one row; the row's first editor slot holds its tier icon. */
    public static final int SLOTS_PER_ROW = LootTier.SLOTS_PER_TIER - 1;
    public static final int SIZE = LootTier.values().length * SLOTS_PER_ROW;
    /** Editor slots the rows span, tier icons included. */
    public static final int LAYOUT_SIZE = LootTier.values().length * LootTier.SLOTS_PER_TIER;

    private NpcInventory() {
    }

    public static LootTier tierOf(int slot) {
        checkSlot(slot);
        return LootTier.values()[slot / SLOTS_PER_ROW];
    }

    /** The editor slot that shows inventory slot {@code slot}. */
    public static int layoutSlot(int slot) {
        checkSlot(slot);
        return tierOf(slot).rowStarterSlot() + 1 + slot % SLOTS_PER_ROW;
    }

    /** Inventory slots from editor rows; tier icon slots are skipped. */
    public static ItemStack[] fromLayout(ItemStack[] layout) {
        ItemStack[] contents = new ItemStack[SIZE];
        if (layout == null)
            return contents;
        for (int slot = 0; slot < SIZE; slot++) {
            int index = layoutSlot(slot);
            if (index < layout.length && layout[index] != null)
                contents[slot] = layout[index].clone();
        }
        return contents;
    }

    /** Editor rows for inventory slots; tier icon slots stay empty. */
    public static ItemStack[] toLayout(ItemStack[] contents) {
        ItemStack[] layout = new ItemStack[LAYOUT_SIZE];
        if (contents == null)
            return layout;
        for (int slot = 0; slot < Math.min(contents.length, SIZE); slot++) {
            if (contents[slot] != null)
                layout[layoutSlot(slot)] = contents[slot].clone();
        }
        return layout;
    }

    /** An independent copy padded or cut to {@link #SIZE} slots. */
    public static ItemStack[] copy(ItemStack[] contents) {
        ItemStack[] copy = new ItemStack[SIZE];
        if (contents == null)
            return copy;
        for (int slot = 0; slot < Math.min(contents.length, SIZE); slot++) {
            copy[slot] = isEmpty(contents[slot]) ? null : contents[slot].clone();
        }
        return copy;
    }

    /**
     * {@code current} with its first {@code replacement.length} slots replaced; the
     * rest stay. Lets callers that only know a shorter inventory leave the slots
     * they cannot see alone.
     */
    public static ItemStack[] overlay(ItemStack[] current, ItemStack[] replacement) {
        ItemStack[] result = copy(current);
        if (replacement == null)
            return result;
        for (int slot = 0; slot < Math.min(replacement.length, SIZE); slot++) {
            result[slot] = isEmpty(replacement[slot]) ? null : replacement[slot].clone();
        }
        return result;
    }

    /**
     * Puts {@code items} into the first empty slots of {@code contents}; returns
     * those that did not fit.
     */
    public static List<ItemStack> addToEmptySlots(ItemStack[] contents, List<ItemStack> items) {
        List<ItemStack> leftover = new ArrayList<>();
        int slot = 0;
        for (ItemStack item : items) {
            if (isEmpty(item))
                continue;
            while (slot < contents.length && !isEmpty(contents[slot]))
                slot++;
            if (slot < contents.length)
                contents[slot] = item.clone();
            else
                leftover.add(item);
        }
        return leftover;
    }

    /**
     * Carries a starting-inventory edit over to a live NPC: a slot whose item has
     * not changed since the NPC started takes the new starting item, and a slot the
     * NPC changed keeps what it holds now.
     */
    public static ItemStack[] rebase(ItemStack[] oldStart, ItemStack[] newStart, ItemStack[] current) {
        ItemStack[] before = copy(oldStart);
        ItemStack[] after = copy(newStart);
        ItemStack[] result = copy(current);
        for (int slot = 0; slot < SIZE; slot++) {
            if (!same(before[slot], after[slot]) && same(result[slot], before[slot]))
                result[slot] = after[slot] == null ? null : after[slot].clone();
        }
        return result;
    }

    /**
     * How much of {@code current} is the starting item {@code start} of the same
     * slot; the rest was gained at runtime.
     */
    public static int startingAmount(ItemStack start, ItemStack current) {
        if (isEmpty(start) || isEmpty(current) || !current.isSimilar(start))
            return 0;
        return Math.min(start.getAmount(), current.getAmount());
    }

    /**
     * What a dying NPC drops: the starting items still in a slot drop at that row's
     * chance, rolled once per slot, and everything else always drops.
     */
    public static List<ItemStack> deathDrops(ItemStack[] start, ItemStack[] current, DoubleSupplier roll) {
        ItemStack[] starting = copy(start);
        ItemStack[] carried = copy(current);
        List<ItemStack> drops = new ArrayList<>();
        for (int slot = 0; slot < SIZE; slot++) {
            ItemStack item = carried[slot];
            if (item == null)
                continue;
            int rolled = startingAmount(starting[slot], item);
            int gained = item.getAmount() - rolled;
            if (rolled > 0 && tierOf(slot).shouldDrop(roll.getAsDouble())) {
                drops.add(item);
                continue;
            }
            if (gained > 0) {
                ItemStack extra = item.clone();
                extra.setAmount(gained);
                drops.add(extra);
            }
        }
        return drops;
    }

    public static boolean isEmpty(ItemStack item) {
        return item == null || item.isEmpty();
    }

    private static boolean same(ItemStack first, ItemStack second) {
        if (first == null || second == null)
            return first == second;
        return first.getAmount() == second.getAmount() && first.isSimilar(second);
    }

    private static void checkSlot(int slot) {
        if (slot < 0 || slot >= SIZE)
            throw new IllegalArgumentException("Inventory slot must be between 0 and " + (SIZE - 1) + ": " + slot);
    }
}
