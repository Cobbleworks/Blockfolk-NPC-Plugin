package dev.blockfolk.runtime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.Test;

import dev.blockfolk.model.GiveItem;
import dev.blockfolk.model.NpcInventory;

class GiveItemTransferTest {

    private static final String APPLE = "apple";
    private static final String BREAD = "bread";
    /** What each mock stack is, as a real one would know from its type. */
    private static final Map<ItemStack, String> KINDS = new IdentityHashMap<>();
    private static final Predicate<ItemStack> IS_BREAD = item -> BREAD.equals(KINDS.get(item));

    @Test
    void carriedItemsAreGivenFirstAndTheRestIsMadeUp() {
        ItemStack[] carried = new ItemStack[NpcInventory.SIZE];
        carried[0] = stack(APPLE, 5);
        carried[1] = stack(BREAD, 2);
        carried[2] = stack(BREAD, 1);

        GiveItemTransfer transfer = GiveItemTransfer.of(new GiveItem("bread", 70, GiveItem.TRIGGER), stack(BREAD, 1),
                IS_BREAD, carried);

        assertTrue(transfer.takenFromInventory());
        assertEquals(5, transfer.remaining()[0].getAmount(), "other items stay");
        assertNull(transfer.remaining()[1]);
        assertNull(transfer.remaining()[2]);
        assertEquals(List.of(2, 1, 64, 3), transfer.given().stream().map(ItemStack::getAmount).toList());
        assertEquals(2, carried[1].getAmount(), "the NPC's own array is left alone");
    }

    @Test
    void partOfAStackStaysWithTheNpc() {
        ItemStack[] carried = new ItemStack[NpcInventory.SIZE];
        carried[3] = stack(BREAD, 10);

        GiveItemTransfer transfer = GiveItemTransfer.of(new GiveItem("bread", 4, GiveItem.DROP), stack(BREAD, 1),
                IS_BREAD, carried);

        assertEquals(6, transfer.remaining()[3].getAmount());
        assertEquals(List.of(4), transfer.given().stream().map(ItemStack::getAmount).toList());
    }

    @Test
    void anItemTheNpcLacksIsMadeUpWithoutTouchingItsInventory() {
        GiveItemTransfer transfer = GiveItemTransfer.of(new GiveItem("bread", 2, GiveItem.TRIGGER), stack(BREAD, 1),
                IS_BREAD, new ItemStack[NpcInventory.SIZE]);

        assertFalse(transfer.takenFromInventory());
        assertEquals(List.of(2), transfer.given().stream().map(ItemStack::getAmount).toList());
    }

    @Test
    void everythingHandsOverTheWholeInventoryAndNothingWhenEmpty() {
        ItemStack[] carried = new ItemStack[NpcInventory.SIZE];
        carried[0] = stack(APPLE, 5);
        carried[4] = stack(BREAD, 2);

        GiveItemTransfer transfer = GiveItemTransfer.of(GiveItem.defaults(), null, IS_BREAD, carried);

        assertEquals(2, transfer.given().size());
        assertTrue(java.util.Arrays.stream(transfer.remaining()).allMatch(java.util.Objects::isNull));
        assertNull(GiveItemTransfer.of(GiveItem.defaults(), null, IS_BREAD, new ItemStack[NpcInventory.SIZE]));
        assertNull(GiveItemTransfer.of(new GiveItem("bread", 1, null), null, IS_BREAD, carried), "unreadable item");
    }

    /** A stack whose amount changes like a real one. */
    private static ItemStack stack(String kind, int amount) {
        ItemStack item = mock(ItemStack.class);
        KINDS.put(item, kind);
        int[] count = {amount};
        when(item.getAmount()).thenAnswer(invocation -> count[0]);
        when(item.getMaxStackSize()).thenReturn(64);
        doAnswer(invocation -> {
            count[0] = invocation.getArgument(0);
            return null;
        }).when(item).setAmount(anyInt());
        when(item.clone()).thenAnswer(invocation -> stack(kind, count[0]));
        return item;
    }
}
