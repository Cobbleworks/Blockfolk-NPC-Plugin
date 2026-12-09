package dev.blockfolk.runtime;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

import org.bukkit.inventory.ItemStack;

import dev.blockfolk.model.GiveItem;
import dev.blockfolk.model.NpcInventory;

/**
 * Works out what a Give Item action hands over: matching items the NPC carries
 * come out of its inventory first, and whatever it lacks is made up, so the
 * recipient always gets the full amount. Giving everything hands over just what
 * it carries.
 *
 * @param remaining
 *            the NPC's inventory afterwards, in {@link NpcInventory} slots
 * @param given
 *            the stacks that change hands, none larger than its item allows
 * @param takenFromInventory
 *            whether anything left the NPC's inventory
 */
record GiveItemTransfer(ItemStack[] remaining, List<ItemStack> given, boolean takenFromInventory) {

    /**
     * What {@code give} hands over from {@code carried}; {@code sample} is the item
     * it names (null when it gives everything) and {@code matches} tells which
     * carried stacks count as it. Null when there is nothing to give.
     */
    static GiveItemTransfer of(GiveItem give, ItemStack sample, Predicate<ItemStack> matches, ItemStack[] carried) {
        ItemStack[] remaining = NpcInventory.copy(carried);
        List<ItemStack> given = new ArrayList<>();
        boolean taken = false;
        if (give.everything()) {
            for (int slot = 0; slot < remaining.length; slot++) {
                ItemStack stack = remaining[slot];
                if (stack == null || stack.isEmpty())
                    continue;
                given.add(stack.clone());
                remaining[slot] = null;
                taken = true;
            }
            return given.isEmpty() ? null : new GiveItemTransfer(remaining, given, taken);
        }
        if (sample == null || sample.isEmpty())
            return null;
        int wanted = give.amount();
        for (int slot = 0; slot < remaining.length && wanted > 0; slot++) {
            ItemStack stack = remaining[slot];
            if (stack == null || stack.isEmpty() || !matches.test(stack))
                continue;
            int moved = Math.min(wanted, stack.getAmount());
            ItemStack part = stack.clone();
            part.setAmount(moved);
            given.add(part);
            if (moved >= stack.getAmount()) {
                remaining[slot] = null;
            } else {
                ItemStack rest = stack.clone();
                rest.setAmount(stack.getAmount() - moved);
                remaining[slot] = rest;
            }
            wanted -= moved;
            taken = true;
        }
        int maxStack = Math.max(1, sample.getMaxStackSize());
        while (wanted > 0) {
            ItemStack made = sample.clone();
            made.setAmount(Math.min(wanted, maxStack));
            given.add(made);
            wanted -= made.getAmount();
        }
        return new GiveItemTransfer(remaining, given, taken);
    }
}
