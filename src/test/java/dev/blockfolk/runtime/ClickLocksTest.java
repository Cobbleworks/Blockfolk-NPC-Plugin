package dev.blockfolk.runtime;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.UUID;

import org.junit.jupiter.api.Test;

class ClickLocksTest {

    @Test
    void anNpcIsBusyForAPlayerUntilTheirClickActionsFinish() {
        ClickLocks locks = new ClickLocks(100L);
        UUID npc = UUID.randomUUID();
        UUID player = UUID.randomUUID();

        Object first = locks.tryLock(npc, player, 0L);
        assertNotNull(first);
        assertNull(locks.tryLock(npc, player, 10L), "a second click while the first runs is ignored");

        locks.release(npc, player, first);
        assertNotNull(locks.tryLock(npc, player, 11L));
    }

    @Test
    void otherPlayersAndOtherNpcsAreNotAffected() {
        ClickLocks locks = new ClickLocks(100L);
        UUID npc = UUID.randomUUID();
        UUID player = UUID.randomUUID();
        locks.tryLock(npc, player, 0L);

        assertNotNull(locks.tryLock(npc, UUID.randomUUID(), 10L));
        assertNotNull(locks.tryLock(UUID.randomUUID(), player, 10L));
    }

    @Test
    void aStaleReleaseKeepsTheNewerLock() {
        ClickLocks locks = new ClickLocks(100L);
        UUID npc = UUID.randomUUID();
        UUID player = UUID.randomUUID();
        Object stale = locks.tryLock(npc, player, 0L);

        Object current = locks.tryLock(npc, player, 100L);
        assertNotNull(current, "a lock whose actions never finished lapses");
        locks.release(npc, player, stale);

        assertNull(locks.tryLock(npc, player, 101L));
    }
}
