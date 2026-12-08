package dev.blockfolk.runtime;

import java.util.Arrays;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.bukkit.Bukkit;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Mannequin;
import org.bukkit.entity.Pig;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.world.WorldUnloadEvent;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;

import com.destroystokyo.paper.event.entity.EntityAddToWorldEvent;

import dev.blockfolk.model.NpcInstance;

/**
 * Removes the saved entities of deleted NPCs (mannequin, navigator, seat) when
 * their chunk loads. Deleting an NPC whose chunk is not loaded cannot reach its
 * entities, and loading the chunk just to remove them would stall the server.
 * The deleted ids are kept in the world's own data, so they survive restarts.
 */
public final class DeletedNpcSweeper implements Listener {

    /** Oldest ids are forgotten past this; their entities are long gone by then. */
    private static final int MAX_REMEMBERED = 1000;

    private final Plugin plugin;
    private final NamespacedKey storeKey;
    private final List<NamespacedKey> tagKeys;
    private final Map<UUID, Set<String>> deletedByWorld = new HashMap<>();

    public DeletedNpcSweeper(Plugin plugin) {
        this.plugin = plugin;
        this.storeKey = new NamespacedKey(plugin, "deleted-instance-ids");
        this.tagKeys = List.of(new NamespacedKey(plugin, "instance-id"),
                new NamespacedKey(plugin, "navigator-instance-id"), new NamespacedKey(plugin, "seat-instance-id"));
    }

    /**
     * Removes the instance's entities wherever they turn up in its world from now
     * on.
     */
    public void remember(NpcInstance instance) {
        World world = instance.getLocation().getWorld();
        if (world == null)
            return;
        Set<String> deleted = deleted(world);
        if (!deleted.add(instance.getId().toString()))
            return;
        Iterator<String> oldest = deleted.iterator();
        while (deleted.size() > MAX_REMEMBERED) {
            oldest.next();
            oldest.remove();
        }
        world.getPersistentDataContainer().set(storeKey, PersistentDataType.STRING, String.join(",", deleted));
    }

    /**
     * Removes deleted NPCs' entities that are already loaded, such as those in
     * chunks that loaded before the plugin started.
     */
    public void sweepLoaded() {
        for (World world : Bukkit.getWorlds()) {
            Set<String> deleted = deleted(world);
            if (deleted.isEmpty())
                continue;
            for (Entity entity : world.getEntitiesByClasses(Mannequin.class, Pig.class, ArmorStand.class)) {
                if (isDeleted(entity, deleted))
                    entity.remove();
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onEntityAdded(EntityAddToWorldEvent event) {
        Entity entity = event.getEntity();
        if (!(entity instanceof Mannequin || entity instanceof Pig || entity instanceof ArmorStand))
            return;
        Set<String> deleted = deleted(entity.getWorld());
        if (deleted.isEmpty() || !isDeleted(entity, deleted))
            return;
        // Not while the entity is still being added.
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (entity.isValid())
                entity.remove();
        });
    }

    private boolean isDeleted(Entity entity, Set<String> deleted) {
        PersistentDataContainer data = entity.getPersistentDataContainer();
        for (NamespacedKey key : tagKeys) {
            String id = data.get(key, PersistentDataType.STRING);
            if (id != null && deleted.contains(id))
                return true;
        }
        return false;
    }

    @EventHandler
    public void onWorldUnload(WorldUnloadEvent event) {
        deletedByWorld.remove(event.getWorld().getUID());
    }

    private Set<String> deleted(World world) {
        return deletedByWorld.computeIfAbsent(world.getUID(), ignored -> {
            String stored = world.getPersistentDataContainer().get(storeKey, PersistentDataType.STRING);
            Set<String> ids = new LinkedHashSet<>();
            if (stored != null && !stored.isEmpty())
                ids.addAll(Arrays.asList(stored.split(",")));
            return ids;
        });
    }
}
