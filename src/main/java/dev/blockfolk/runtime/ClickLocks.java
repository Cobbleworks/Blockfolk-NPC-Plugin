package dev.blockfolk.runtime;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Keeps an NPC from starting its click actions again for a player while that
 * player's previous click still runs, so a dialog or question is not shown once
 * per click. Other players can still click the NPC. A lock lapses after a while
 * even if its actions never report back.
 */
final class ClickLocks {

    private final long maxTicks;
    private final Map<Key, Lock> locks = new HashMap<>();

    ClickLocks(long maxTicks) {
        this.maxTicks = maxTicks;
    }

    /**
     * Locks {@code npcId} for {@code playerId} and returns the token that releases
     * it, or null while the NPC is still busy with that player's earlier click.
     */
    Object tryLock(UUID npcId, UUID playerId, long currentTick) {
        // Lapsed locks of players who never clicked again are dropped here.
        locks.values().removeIf(lock -> currentTick >= lock.expiresAtTick());
        Key key = new Key(npcId, playerId);
        if (locks.containsKey(key))
            return null;
        Object token = new Object();
        locks.put(key, new Lock(token, currentTick + maxTicks));
        return token;
    }

    /** Ends the lock taken with {@code token}; a newer lock stays. */
    void release(UUID npcId, UUID playerId, Object token) {
        Key key = new Key(npcId, playerId);
        Lock current = locks.get(key);
        if (current != null && current.token() == token)
            locks.remove(key);
    }

    void clear() {
        locks.clear();
    }

    private record Key(UUID npcId, UUID playerId) {
    }

    private record Lock(Object token, long expiresAtTick) {
    }
}
