package dev.blockfolk.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.Test;

class NpcInventoryTest {

    private static final Map<ItemStack, String> KINDS = new IdentityHashMap<>();
    private static final int LEGENDARY = 3 * NpcInventory.SLOTS_PER_ROW;

    @Test
    void slotsFollowTheEditorRowsAndSkipTheTierIcons() {
        assertEquals(32, NpcInventory.SIZE);
        assertEquals(1, NpcInventory.layoutSlot(0));
        assertEquals(8, NpcInventory.layoutSlot(7));
        assertEquals(10, NpcInventory.layoutSlot(8));
        assertEquals(35, NpcInventory.layoutSlot(31));
        assertEquals(LootTier.COMMON, NpcInventory.tierOf(7));
        assertEquals(LootTier.UNCOMMON, NpcInventory.tierOf(8));
        assertEquals(LootTier.LEGENDARY, NpcInventory.tierOf(31));
        assertThrows(IllegalArgumentException.class, () -> NpcInventory.tierOf(32));
    }

    @Test
    void layoutRoundTripKeepsEverySlot() {
        ItemStack[] contents = new ItemStack[NpcInventory.SIZE];
        contents[0] = stack("bread", 1);
        contents[8] = stack("iron", 2);
        contents[31] = stack("diamond", 1);

        ItemStack[] layout = NpcInventory.toLayout(contents);
        assertNull(layout[0]);
        assertEquals("bread", KINDS.get(layout[1]));
        assertEquals("iron", KINDS.get(layout[10]));
        assertEquals("diamond", KINDS.get(layout[35]));

        ItemStack[] back = NpcInventory.fromLayout(layout);
        assertEquals("bread", KINDS.get(back[0]));
        assertEquals("iron", KINDS.get(back[8]));
        assertEquals("diamond", KINDS.get(back[31]));
    }

    @Test
    void startingItemsRollTheirRowChance() {
        ItemStack[] start = inventory(LEGENDARY, stack("diamond", 1));
        ItemStack[] current = inventory(LEGENDARY, stack("diamond", 1));

        assertTrue(NpcInventory.deathDrops(start, current, () -> 0.5).isEmpty());
        assertEquals(1, NpcInventory.deathDrops(start, current, () -> 0.05).size());
    }

    @Test
    void gainedItemsAlwaysDropWhateverRowTheyLandIn() {
        ItemStack[] start = new ItemStack[NpcInventory.SIZE];
        ItemStack[] current = inventory(LEGENDARY, stack("sword", 1));

        List<ItemStack> drops = NpcInventory.deathDrops(start, current, () -> 0.99);

        assertEquals(1, drops.size());
        assertEquals("sword", KINDS.get(drops.get(0)));
    }

    @Test
    void anotherItemInAStartingSlotAlwaysDrops() {
        ItemStack[] start = inventory(LEGENDARY, stack("diamond", 1));
        ItemStack[] current = inventory(LEGENDARY, stack("sword", 1));

        assertEquals(1, NpcInventory.deathDrops(start, current, () -> 0.99).size());
    }

    @Test
    void aGrownStartingStackAlwaysDropsWhatWasAdded() {
        ItemStack[] start = inventory(LEGENDARY, stack("bread", 2));
        ItemStack[] current = inventory(LEGENDARY, stack("bread", 7));

        List<ItemStack> failed = NpcInventory.deathDrops(start, current, () -> 0.99);
        assertEquals(1, failed.size());
        assertEquals(5, failed.get(0).getAmount());

        List<ItemStack> rolled = NpcInventory.deathDrops(start, current, () -> 0.0);
        assertEquals(1, rolled.size());
        assertEquals(7, rolled.get(0).getAmount());
    }

    @Test
    void rebaseUpdatesUntouchedSlotsAndKeepsChangedOnes() {
        ItemStack[] oldStart = new ItemStack[NpcInventory.SIZE];
        oldStart[0] = stack("bread", 2);
        oldStart[1] = stack("apple", 1);
        ItemStack[] newStart = new ItemStack[NpcInventory.SIZE];
        newStart[0] = stack("cake", 1);
        newStart[1] = stack("carrot", 1);
        newStart[2] = stack("diamond", 1);
        ItemStack[] current = new ItemStack[NpcInventory.SIZE];
        current[0] = stack("bread", 2);
        current[1] = stack("sword", 1);

        ItemStack[] result = NpcInventory.rebase(oldStart, newStart, current);

        assertEquals("cake", KINDS.get(result[0]));
        assertEquals("sword", KINDS.get(result[1]));
        assertEquals("diamond", KINDS.get(result[2]));
    }

    @Test
    void rebaseLeavesSlotsWhoseStartDidNotChange() {
        ItemStack[] start = inventory(0, stack("bread", 2));
        ItemStack[] current = new ItemStack[NpcInventory.SIZE];

        ItemStack[] result = NpcInventory.rebase(start, inventory(0, stack("bread", 2)), current);

        assertNull(result[0]);
    }

    @Test
    void overlayReplacesOnlyTheSlotsGiven() {
        ItemStack[] current = new ItemStack[NpcInventory.SIZE];
        current[0] = stack("bread", 1);
        current[30] = stack("diamond", 1);

        ItemStack[] result = NpcInventory.overlay(current, new ItemStack[27]);

        assertNull(result[0]);
        assertEquals("diamond", KINDS.get(result[30]));
    }

    @Test
    void addToEmptySlotsFillsGapsInOrderAndReturnsTheRest() {
        ItemStack[] contents = new ItemStack[2];
        ItemStack kept = stack("bread", 1);
        contents[0] = kept;
        ItemStack apple = stack("apple", 1);
        ItemStack carrot = stack("carrot", 1);

        List<ItemStack> leftover = NpcInventory.addToEmptySlots(contents, List.of(apple, carrot));

        assertSame(kept, contents[0]);
        assertEquals("apple", KINDS.get(contents[1]));
        assertEquals(List.of(carrot), leftover);
    }

    private static ItemStack[] inventory(int slot, ItemStack item) {
        ItemStack[] contents = new ItemStack[NpcInventory.SIZE];
        contents[slot] = item;
        return contents;
    }

    /** A mock stack of {@code kind}; stacks of one kind are similar. */
    private static ItemStack stack(String kind, int amount) {
        ItemStack item = mock(ItemStack.class);
        int[] count = {amount};
        KINDS.put(item, kind);
        when(item.isEmpty()).thenAnswer(invocation -> count[0] <= 0);
        when(item.getAmount()).thenAnswer(invocation -> count[0]);
        doAnswer(invocation -> {
            count[0] = invocation.getArgument(0);
            return null;
        }).when(item).setAmount(anyInt());
        when(item.isSimilar(any())).thenAnswer(invocation -> kind.equals(KINDS.get(invocation.getArgument(0))));
        when(item.clone()).thenAnswer(invocation -> stack(kind, count[0]));
        return item;
    }
}
