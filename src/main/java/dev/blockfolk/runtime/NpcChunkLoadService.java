package dev.blockfolk.runtime;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.world.WorldUnloadEvent;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitTask;

import dev.blockfolk.model.NpcDefinition;
import dev.blockfolk.model.NpcInstance;
import dev.blockfolk.repository.NpcDefinitionRepository;

/**
 * Holds plugin chunk tickets around every instance whose preset has <em>Keep
 * Chunks Loaded</em> on, so the NPC keeps walking routes and other paths when
 * no player is nearby. The ticketed square follows the NPC; chunks it left
 * behind are released.
 */
public final class NpcChunkLoadService implements Listener {

    public static final int DEFAULT_RADIUS = 1;
    public static final int MAX_RADIUS = 3;
    private static final long INTERVAL_TICKS = 10L;
    /**
     * How long {@link #whenLoaded} waits for an NPC's chunks before it gives up.
     */
    private static final int LOAD_TIMEOUT_TICKS = 10 * 20;

    private final Plugin plugin;
    private final NpcDefinitionRepository definitionRepository;
    private final NpcInstanceRegistry instanceRegistry;
    private final NativeNpcNavigationService navigationService;
    private final int radius;
    private final Set<ChunkKey> ticketed = new HashSet<>();
    private final Set<ChunkKey> loading = new HashSet<>();
    /**
     * Instances kept loaded whatever their preset says, for example while they play
     * a scene role.
     */
    private final Set<UUID> pinned = new HashSet<>();
    /** Callers of {@link #whenLoaded}, by instance. */
    private final Map<UUID, List<Waiter>> waiting = new HashMap<>();
    private Set<ChunkKey> wanted = Set.of();
    private BukkitTask task;

    public NpcChunkLoadService(Plugin plugin, NpcDefinitionRepository definitionRepository,
            NpcInstanceRegistry instanceRegistry, NativeNpcNavigationService navigationService, int radius) {
        this.plugin = plugin;
        this.definitionRepository = definitionRepository;
        this.instanceRegistry = instanceRegistry;
        this.navigationService = navigationService;
        this.radius = clampRadius(radius);
    }

    public void start() {
        stop();
        task = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 1L, INTERVAL_TICKS);
    }

    public void stop() {
        if (task != null) {
            task.cancel();
            task = null;
        }
        wanted = Set.of();
        loading.clear();
        waiting.clear();
        for (ChunkKey key : ticketed)
            release(key);
        ticketed.clear();
        navigationService.setAlwaysActive(Set.of());
    }

    /**
     * Keeps the chunks around these instances loaded, and loads them in the
     * background when they are not, until {@link #unpin} releases them.
     */
    public void pin(Collection<UUID> instanceIds) {
        if (pinned.addAll(instanceIds) && task != null)
            tick();
    }

    /**
     * Ends {@link #pin}; the chunks are released on the next check unless something
     * else needs them.
     */
    public void unpin(UUID instanceId) {
        pinned.remove(instanceId);
    }

    /**
     * Runs {@code done} once the instance's mannequin is loaded, loading the chunks
     * around it in the background first; with {@code false} when it is still not
     * there after {@link #LOAD_TIMEOUT_TICKS}. The chunks are released again
     * afterwards unless something else needs them.
     */
    public void whenLoaded(UUID instanceId, Consumer<Boolean> done) {
        waiting.computeIfAbsent(instanceId, ignored -> new ArrayList<>())
                .add(new Waiter(Bukkit.getCurrentTick() + LOAD_TIMEOUT_TICKS, done));
        if (task != null)
            tick();
    }

    @EventHandler
    public void onWorldUnload(WorldUnloadEvent event) {
        UUID worldId = event.getWorld().getUID();
        // The world's tickets go with it.
        ticketed.removeIf(key -> key.worldId().equals(worldId));
        loading.removeIf(key -> key.worldId().equals(worldId));
    }

    private void tick() {
        settleWaiters();
        Set<ChunkKey> next = new HashSet<>();
        Set<UUID> keptActive = new HashSet<>();
        for (NpcInstance instance : instanceRegistry.findAll()) {
            if (instance.isAwaitingRespawn())
                continue;
            boolean awaited = waiting.containsKey(instance.getId());
            NpcDefinition definition = definitionRepository.find(instance.getDefinitionKey()).orElse(null);
            if (!awaited && !pinned.contains(instance.getId())
                    && (definition == null || !definition.isKeepChunksLoaded()))
                continue;
            // An unloaded mannequin (for example right after startup) still gets
            // its last known chunk loaded, which brings the entity back.
            Location location = instanceRegistry.findEntity(instance).map(Entity::getLocation)
                    .orElseGet(instance::getLocation);
            World world = location.getWorld();
            if (world == null)
                continue;
            keptActive.add(instance.getId());
            // An awaited NPC may have been pushed into a neighbouring chunk, so at least
            // those load.
            next.addAll(chunksAround(world.getUID(), location.getBlockX() >> 4, location.getBlockZ() >> 4,
                    awaited ? Math.max(1, radius) : radius));
        }
        navigationService.setAlwaysActive(keptActive);
        wanted = next;

        Iterator<ChunkKey> held = ticketed.iterator();
        while (held.hasNext()) {
            ChunkKey key = held.next();
            if (!next.contains(key)) {
                release(key);
                held.remove();
            }
        }
        for (ChunkKey key : next) {
            if (ticketed.contains(key) || loading.contains(key))
                continue;
            World world = Bukkit.getWorld(key.worldId());
            if (world == null)
                continue;
            if (world.isChunkLoaded(key.x(), key.z())) {
                acquire(world, key);
                continue;
            }
            // Adding a ticket to an unloaded chunk loads it synchronously; load it
            // in the background first so a walking NPC never stalls the server.
            loading.add(key);
            world.getChunkAtAsync(key.x(), key.z()).whenComplete((chunk, error) -> {
                Runnable finish = () -> {
                    loading.remove(key);
                    if (error == null && chunk != null && task != null && wanted.contains(key)
                            && !ticketed.contains(key))
                        acquire(world, key);
                };
                if (Bukkit.isPrimaryThread())
                    finish.run();
                else if (plugin.isEnabled())
                    Bukkit.getScheduler().runTask(plugin, finish);
            });
        }
    }

    /**
     * Answers the {@link #whenLoaded} callers whose NPC is there, gone, or took too
     * long.
     */
    private void settleWaiters() {
        if (waiting.isEmpty())
            return;
        int now = Bukkit.getCurrentTick();
        for (UUID id : List.copyOf(waiting.keySet())) {
            NpcInstance instance = instanceRegistry.findById(id).orElse(null);
            // Gone or dead: nothing left to load, and the caller decides what that means.
            boolean ready = instance == null || instance.isAwaitingRespawn()
                    || instanceRegistry.findEntity(instance).isPresent();
            List<Waiter> waiters = waiting.get(id);
            List<Waiter> settled = ready
                    ? List.copyOf(waiters)
                    : waiters.stream().filter(waiter -> now >= waiter.deadline()).toList();
            if (settled.isEmpty())
                continue;
            waiters.removeAll(settled);
            if (waiters.isEmpty())
                waiting.remove(id);
            for (Waiter waiter : settled)
                waiter.done().accept(ready);
        }
    }

    private void acquire(World world, ChunkKey key) {
        // false only means this plugin already holds the ticket.
        world.addPluginChunkTicket(key.x(), key.z(), plugin);
        ticketed.add(key);
    }

    private void release(ChunkKey key) {
        World world = Bukkit.getWorld(key.worldId());
        if (world != null)
            world.removePluginChunkTicket(key.x(), key.z(), plugin);
    }

    static int clampRadius(int radius) {
        return Math.max(0, Math.min(MAX_RADIUS, radius));
    }

    /** The square of chunks within {@code radius} of the given chunk. */
    static Set<ChunkKey> chunksAround(UUID worldId, int chunkX, int chunkZ, int radius) {
        Set<ChunkKey> chunks = new HashSet<>();
        for (int dx = -radius; dx <= radius; dx++) {
            for (int dz = -radius; dz <= radius; dz++)
                chunks.add(new ChunkKey(worldId, chunkX + dx, chunkZ + dz));
        }
        return chunks;
    }

    record ChunkKey(UUID worldId, int x, int z) {
    }

    private record Waiter(int deadline, Consumer<Boolean> done) {
    }
}
