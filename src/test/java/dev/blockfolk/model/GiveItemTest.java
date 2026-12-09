package dev.blockfolk.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Optional;

import org.junit.jupiter.api.Test;

class GiveItemTest {

    @Test
    void storedValuesRoundTrip() {
        GiveItem give = new GiveItem("bread", 3, "role:baker");

        assertEquals(give, GiveItem.fromStored(give.storedValue()));
        assertEquals(Optional.of("baker"), give.roleId());
        assertFalse(give.drops());
        assertFalse(give.everything());
    }

    @Test
    void aFormerDropInventoryDropsEverything() {
        GiveItem legacy = GiveItem.fromStored(null);

        assertTrue(legacy.everything());
        assertTrue(legacy.drops());
        assertEquals(legacy, GiveItem.fromStored(" "));
        assertEquals(BehaviourActionType.GIVE_ITEM, BehaviourActionType.fromStored("drop_inventory"));
    }

    @Test
    void newActionsGiveToWhoeverTriggeredThem() {
        GiveItem give = GiveItem.defaults();

        assertEquals(GiveItem.TRIGGER, give.recipient());
        assertTrue(give.everything());
        assertEquals(give, GiveItem.fromStored(give.storedValue()));
    }

    @Test
    void amountsStayInRangeAndBadValuesFallBack() {
        assertEquals(1, new GiveItem("bread", 0, null).amount());
        assertEquals(GiveItem.MAX_AMOUNT, new GiveItem("bread", 100_000, null).amount());
        GiveItem edited = GiveItem.fromStored("item=bread;amount=lots;to=");

        assertEquals(1, edited.amount());
        assertEquals(GiveItem.TRIGGER, edited.recipient());
    }
}
