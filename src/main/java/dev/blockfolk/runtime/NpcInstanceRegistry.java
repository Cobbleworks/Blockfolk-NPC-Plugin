package dev.blockfolk.runtime;

import java.util.Collection;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mannequin;
import org.bukkit.entity.Pose;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityRemoveEvent;
import org.bukkit.event.world.WorldLoadEvent;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitTask;

import com.destroystokyo.paper.event.entity.EntityAddToWorldEvent;

import io.papermc.paper.event.entity.EntityKnockbackEvent;

import dev.blockfolk.dialog.DialogService;
import dev.blockfolk.model.NpcDefinition;
import dev.blockfolk.model.NpcInstance;
import dev.blockfolk.model.NpcPose;
import dev.blockfolk.model.NpcInventory;
import dev.blockfolk.model.WalkingSpeed;
import dev.blockfolk.repository.NpcDefinitionRepository;
import dev.blockfolk.repository.NpcInstanceRepository;

public final class NpcInstanceRegistry implements Listener {

    private static final long KNOCKBACK_MOVEMENT_TICKS = 12L;

    private final Plugin plugin;
    private final NamespacedKey instanceKey;
    private final NpcDefinitionRepository definitionRepository;
    private final NpcInstanceRepository instanceRepository;
    private final NpcRenderer renderer;
    private final NativeNpcNavigationService navigationService;
    private final DialogService dialogService;
    private final Map<UUID, NpcInstance> instances = new LinkedHashMap<>();
    private final Map<Integer, UUID> instancesByEntityId = new java.util.HashMap<>();
    private final Map<Integer, BukkitTask> knockbackTasks = new java.util.HashMap<>();
    private BiConsumer<NpcInstance, NpcDefinition> spawnListener = (instance, definition) -> {
    };
    private Consumer<NpcInstance> relocationListener = instance -> {
    };
    private Consumer<NpcInstance> removalListener = instance -> {
    };
    private NpcChunkLoadService chunkLoader;
    private DeletedNpcSweeper sweeper;
    /**
     * Instances whose preset or variant changed while their chunk was not loaded;
     * the change is applied when their mannequin loads.
     */
    private final Set<UUID> outdated = new HashSet<>();

    public void setSpawnListener(BiConsumer<NpcInstance, NpcDefinition> spawnListener) {
        this.spawnListener = spawnListener == null ? (instance, definition) -> {
        } : spawnListener;
    }

    public void setRelocationListener(Consumer<NpcInstance> relocationListener) {
        this.relocationListener = relocationListener == null ? instance -> {
        } : relocationListener;
    }

    /**
     * Lets {@link #relocate(NpcInstance, Location, Consumer)} move NPCs whose
     * chunks are not loaded.
     */
    public void setChunkLoader(NpcChunkLoadService chunkLoader) {
        this.chunkLoader = chunkLoader;
    }

    /**
     * Removes the saved entities of NPCs deleted while their chunk was not loaded.
     */
    public void setSweeper(DeletedNpcSweeper sweeper) {
        this.sweeper = sweeper;
    }

    public void setRemovalListener(Consumer<NpcInstance> removalListener) {
        this.removalListener = removalListener == null ? instance -> {
        } : removalListener;
    }

    public NpcInstanceRegistry(Plugin plugin, NpcDefinitionRepository definitionRepository,
            NpcInstanceRepository instanceRepository, NpcRenderer renderer,
            NativeNpcNavigationService navigationService, DialogService dialogService) {
        this.plugin = plugin;
        this.instanceKey = new NamespacedKey(plugin, "instance-id");
        this.definitionRepository = definitionRepository;
        this.instanceRepository = instanceRepository;
        this.renderer = renderer;
        this.navigationService = navigationService;
        this.dialogService = dialogService;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onKnockback(EntityKnockbackEvent event) {
        if (event.getCause() == EntityKnockbackEvent.Cause.PUSH || !(event.getEntity() instanceof Mannequin mannequin)
                || mannequin.isInsideVehicle() || event.getKnockback().lengthSquared() == 0.0)
            return;
        int entityId = mannequin.getEntityId();
        NpcInstance instance = findByEntityId(entityId).orElse(null);
        if (instance == null)
            return;
        NpcDefinition definition = definitionRepository.find(instance.getDefinitionKey()).orElse(null);
        if (definition == null || definition.getCombatProfile().invulnerable()
                || !definition.getCombatProfile().receiveKnockback())
            return;

        // Let the mannequin move under its own velocity before pathfinding resumes.
        // Even mannequins that resist walking collisions can move when hit.
        navigationService.stop(instance);
        if (mannequin.isImmovable())
            mannequin.setImmovable(false);
        BukkitTask previous = knockbackTasks.get(entityId);
        if (previous != null)
            previous.cancel();
        knockbackTasks.put(entityId, Bukkit.getScheduler().runTaskLater(plugin, () -> {
            knockbackTasks.remove(entityId);
            if (!mannequin.isValid())
                return;
            currentLocation(instance);
            definitionRepository.find(instance.getDefinitionKey())
                    .ifPresent(current -> mannequin.setImmovable(!current.isPushable()));
        }, KNOCKBACK_MOVEMENT_TICKS));
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onMannequinRemoved(EntityRemoveEvent event) {
        if (!(event.getEntity() instanceof Mannequin mannequin) || event.getCause() == EntityRemoveEvent.Cause.UNLOAD
                || event.getCause() == EntityRemoveEvent.Cause.DEATH) {
            return;
        }
        String storedId = mannequin.getPersistentDataContainer().get(instanceKey, PersistentDataType.STRING);
        if (storedId == null) {
            return;
        }
        UUID instanceId;
        try {
            instanceId = UUID.fromString(storedId);
        } catch (IllegalArgumentException ignored) {
            return;
        }
        int removedEntityId = mannequin.getEntityId();
        Bukkit.getScheduler().runTask(plugin, () -> {
            NpcInstance instance = instances.get(instanceId);
            if (instance != null && instance.getEntityId() == removedEntityId) {
                deleteInstance(instanceId);
            }
        });
    }

    /**
     * Re-indexes a mannequin that comes back with its chunk. Minecraft gives a
     * reloaded entity a new numeric id, and right-clicks, damage, and every other
     * lookup by entity go through that id, so without this an NPC whose chunk was
     * unloaded once stops reacting until it respawns. A second tagged mannequin for
     * the same NPC (one saved before a crash, loading after its replacement
     * spawned) is removed instead.
     */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onMannequinAdded(EntityAddToWorldEvent event) {
        if (!(event.getEntity() instanceof Mannequin mannequin))
            return;
        String storedId = mannequin.getPersistentDataContainer().get(instanceKey, PersistentDataType.STRING);
        if (storedId == null)
            return;
        UUID instanceId;
        try {
            instanceId = UUID.fromString(storedId);
        } catch (IllegalArgumentException ignored) {
            return;
        }
        UUID addedId = mannequin.getUniqueId();
        // A tick later: the entity is not yet reachable by UUID while it is added.
        Bukkit.getScheduler().runTask(plugin, () -> {
            NpcInstance instance = instances.get(instanceId);
            // Not spawned yet (startup): spawning finds and indexes it itself.
            if (instance == null || instance.isAwaitingRespawn() || instance.getEntityId() == 0)
                return;
            LivingEntity tracked = renderer.findLivingEntity(instance).orElse(null);
            if (tracked == null) {
                // Lookups only search the chunk at the stored location, which can lag behind
                // an NPC that was pushed into a neighbouring chunk.
                if (!(Bukkit.getEntity(addedId) instanceof LivingEntity added) || !added.isValid())
                    return;
                renderer.adopt(instance, added);
                tracked = added;
            }
            if (!tracked.getUniqueId().equals(addedId)) {
                Entity duplicate = Bukkit.getEntity(addedId);
                if (duplicate != null && duplicate.isValid())
                    duplicate.remove();
            }
            instance.setEntityId(tracked.getEntityId());
            indexEntity(instance);
            if (outdated.remove(instanceId)) {
                // Its preset or variant changed while it was unloaded.
                currentLocation(instance);
                definitionRepository.find(instance.getDefinitionKey()).ifPresent(definition -> {
                    renderer.refresh(instance, definition);
                    indexEntity(instance);
                });
            }
        });
    }

    public void loadPersistedInstances() {
        instances.clear();
        instancesByEntityId.clear();
        for (NpcInstance instance : instanceRepository.loadAll()) {
            instances.put(instance.getId(), instance);
            Optional<NpcDefinition> definition = definitionRepository.find(instance.getDefinitionKey());
            if (definition.isPresent()) {
                if (!instance.isAwaitingRespawn() && instanceRepository.lacksStoredInventory(instance.getId())) {
                    instance.setInventoryContents(definition.get().getStartingInventory());
                }
            } else {
                plugin.getLogger().warning("Keeping NPC instance " + instance.getId() + " unresolved because preset '"
                        + instance.getDefinitionKey() + "' is missing.");
            }
        }
    }

    public NpcInstance spawnPersistent(NpcDefinition definition, Location location) {
        NpcInstance instance = new NpcInstance(UUID.randomUUID(), definition.getKey(), location);
        instance.setInventoryContents(definition.getStartingInventory());
        if (!renderer.spawn(instance, definition)) {
            return null;
        }
        instances.put(instance.getId(), instance);
        indexEntity(instance);
        instanceRepository.saveAll(instances.values());
        spawnListener.accept(instance, definition);
        return instance;
    }

    public void spawnAll() {
        for (NpcInstance instance : instances.values()) {
            if (!instance.isAwaitingRespawn()) {
                definitionRepository.find(instance.getDefinitionKey())
                        .ifPresent(definition -> spawnInstanceWhenChunkLoaded(instance, definition));
            }
        }
    }

    @EventHandler
    public void onWorldLoad(WorldLoadEvent event) {
        for (NpcInstance instance : instances.values()) {
            if (instance.isAwaitingRespawn() || instance.getEntityId() != 0
                    || !instance.getStoredLocation().worldName().equals(event.getWorld().getName()))
                continue;
            definitionRepository.find(instance.getDefinitionKey())
                    .ifPresent(definition -> spawnInstanceWhenChunkLoaded(instance, definition));
        }
    }

    public void refreshDefinition(NpcDefinition definition) {
        for (NpcInstance instance : instances.values()) {
            if (instance.getDefinitionKey().equals(definition.getKey()) && !instance.isAwaitingRespawn())
                refresh(instance, definition);
        }
    }

    /**
     * Re-renders the instance with its preset. One whose chunk is not loaded is not
     * loaded for it: it is marked and re-rendered when its mannequin loads.
     */
    private void refresh(NpcInstance instance, NpcDefinition definition) {
        if (renderer.findLivingEntity(instance).isEmpty() && !entitiesLoadedAt(instance.getLocation())) {
            outdated.add(instance.getId());
            return;
        }
        outdated.remove(instance.getId());
        renderer.refresh(instance, definition);
        indexEntity(instance);
    }

    /**
     * Whether the chunk at {@code location} and its entities are loaded, without
     * loading it.
     */
    private static boolean entitiesLoadedAt(Location location) {
        return location.getWorld() != null && location.isChunkLoaded() && location.getChunk().isEntitiesLoaded();
    }

    /**
     * Carries a change to the preset's starting inventory over to its living NPCs:
     * slots they have not changed take the new starting items, and what they gained
     * or gave away stays as it is.
     */
    public void rebaseInventories(NpcDefinition definition, org.bukkit.inventory.ItemStack[] oldStart) {
        org.bukkit.inventory.ItemStack[] newStart = definition.getStartingInventory();
        boolean changed = false;
        for (NpcInstance instance : instances.values()) {
            if (!instance.getDefinitionKey().equals(definition.getKey()) || instance.isAwaitingRespawn())
                continue;
            instance.setInventoryContents(NpcInventory.rebase(oldStart, newStart, instance.getInventoryContents()));
            changed = true;
        }
        if (changed)
            instanceRepository.saveAll(instances.values());
    }

    /**
     * What {@link #respawnVariants} did: {@code respawned} variants right away, and
     * {@code loading} more whose chunks load in the background first.
     */
    public record VariantRespawn(int respawned, int loading) {
    }

    /**
     * Recreates living variants in place and runs their spawn behaviours. Variants
     * in unloaded chunks have their chunks loaded in the background first;
     * {@code loadedLater} then gets how many of those {@code loading} variants were
     * respawned. It is not called when nothing had to load.
     */
    public VariantRespawn respawnVariants(NpcDefinition definition, Consumer<VariantRespawn> loadedLater) {
        int respawned = 0;
        List<NpcInstance> unloaded = new java.util.ArrayList<>();
        for (NpcInstance instance : findByDefinition(definition)) {
            if (instance.isAwaitingRespawn())
                continue;
            if (chunkLoader != null && renderer.findLivingEntity(instance).isEmpty())
                unloaded.add(instance);
            else if (recreate(instance, definition))
                respawned++;
        }
        if (unloaded.isEmpty())
            return new VariantRespawn(respawned, 0);
        int[] remaining = {unloaded.size()};
        int[] later = {0};
        for (NpcInstance instance : unloaded) {
            chunkLoader.whenLoaded(instance.getId(), loaded -> {
                NpcDefinition current = definitionRepository.find(instance.getDefinitionKey()).orElse(null);
                if (loaded && current != null && !instance.isAwaitingRespawn() && recreate(instance, current))
                    later[0]++;
                if (--remaining[0] == 0)
                    loadedLater.accept(new VariantRespawn(later[0], unloaded.size()));
            });
        }
        return new VariantRespawn(respawned, unloaded.size());
    }

    private boolean recreate(NpcInstance instance, NpcDefinition definition) {
        if (instances.get(instance.getId()) != instance || instance.isAwaitingRespawn()
                || currentLocation(instance).getWorld() == null)
            return false;
        renderer.destroyPermanently(instance);
        indexEntity(instance);
        navigationService.destroy(instance);
        return spawnInstance(instance, definition);
    }

    /** Re-renders one instance, e.g. after its variant skin changed. */
    public void refreshInstance(NpcInstance instance) {
        if (instances.get(instance.getId()) != instance || instance.isAwaitingRespawn())
            return;
        definitionRepository.find(instance.getDefinitionKey()).ifPresent(definition -> refresh(instance, definition));
    }

    /** Persists variant changes such as a label, skin, or AI section. */
    public void save(NpcInstance instance) {
        if (instances.get(instance.getId()) == instance)
            instanceRepository.saveAll(instances.values());
    }

    /**
     * Drops Set Route actions for a deleted route from variants' own behaviour
     * rows; returns the affected instances.
     */
    public List<NpcInstance> removeRouteReferences(String routeKey) {
        List<NpcInstance> affected = instances.values().stream()
                .filter(instance -> instance.removeRouteReferences(routeKey)).toList();
        if (!affected.isEmpty())
            instanceRepository.saveAll(instances.values());
        return affected;
    }

    public int deleteInstances(NpcDefinition definition) {
        int removed = 0;
        Iterator<NpcInstance> iterator = instances.values().iterator();
        while (iterator.hasNext()) {
            NpcInstance instance = iterator.next();
            if (!instance.getDefinitionKey().equals(definition.getKey())) {
                continue;
            }
            forget(instance);
            instancesByEntityId.values().remove(instance.getId());
            dialogService.detach(instance.getId());
            iterator.remove();
            removalListener.accept(instance);
            removed++;
        }
        if (removed > 0) {
            instanceRepository.saveAll(instances.values());
        }
        return removed;
    }

    public void saveAndDespawnAll() {
        // Riders restart on foot: step out at the vehicle's dismount spot and
        // save that position instead of the seat.
        for (NpcInstance instance : instances.values()) {
            if (renderer.leaveVehicle(instance))
                currentLocation(instance);
        }
        instanceRepository.saveAll(instances.values());
        for (NpcInstance instance : instances.values()) {
            renderer.destroy(instance);
            navigationService.destroy(instance);
            dialogService.detach(instance.getId());
        }
        instancesByEntityId.clear();
    }

    public void markAwaitingRespawn(NpcInstance instance, long respawnAtEpochMillis) {
        if (!instances.containsKey(instance.getId()))
            return;
        renderer.destroy(instance);
        instancesByEntityId.values().remove(instance.getId());
        navigationService.destroy(instance);
        dialogService.detach(instance.getId());
        instance.setInventoryContents(null);
        instance.setRespawnAtEpochMillis(respawnAtEpochMillis);
        instanceRepository.saveAll(instances.values());
    }

    public boolean respawn(NpcInstance instance, NpcDefinition definition) {
        if (!instances.containsKey(instance.getId()))
            return false;
        instance.returnToSpawn();
        instance.setRespawnAtEpochMillis(0L);
        instance.setInventoryContents(definition.getStartingInventory());
        outdated.remove(instance.getId());
        if (!renderer.spawn(instance, definition)) {
            instance.setRespawnAtEpochMillis(System.currentTimeMillis() + 5_000L);
            instanceRepository.saveAll(instances.values());
            return false;
        }
        indexEntity(instance);
        instanceRepository.saveAll(instances.values());
        spawnListener.accept(instance, definition);
        return true;
    }

    public Collection<NpcInstance> findAll() {
        return instances.values();
    }

    public Collection<NpcInstance> findActive() {
        return instances.values().stream().filter(instance -> !instance.isAwaitingRespawn())
                .filter(instance -> renderer.findLivingEntity(instance).isPresent()).toList();
    }

    public boolean isNavigationEntity(Entity entity) {
        return navigationService.isNavigator(entity);
    }

    public boolean move(NpcInstance instance, Location location) {
        return move(instance, location, false);
    }

    /** What {@link #relocate} did. */
    public enum Relocation {
        MOVED, RESPAWNED, FAILED,
        /** The NPC's chunk did not load in time, so it could not be moved. */
        NOT_LOADED;

        public boolean succeeded() {
            return this == MOVED || this == RESPAWNED;
        }
    }

    /**
     * Like {@link #relocate(NpcInstance, Location)}, but an NPC in an unloaded
     * chunk has its chunks loaded in the background first, and is moved once it is
     * there. {@code done} gets the result, straight away when nothing had to load.
     *
     * @return true when the move waits for chunks to load
     */
    public boolean relocate(NpcInstance instance, Location location, Consumer<Relocation> done) {
        if (chunkLoader == null || !instances.containsKey(instance.getId()) || location == null
                || location.getWorld() == null || instance.isAwaitingRespawn()
                || renderer.findLivingEntity(instance).isPresent()) {
            done.accept(relocate(instance, location));
            return false;
        }
        Location destination = location.clone();
        chunkLoader.whenLoaded(instance.getId(), loaded -> {
            Relocation result = relocate(instance, destination);
            done.accept(result == Relocation.FAILED && !loaded ? Relocation.NOT_LOADED : result);
        });
        return true;
    }

    /**
     * Moves the instance and its spawn point to {@code location}. A dead instance
     * waiting to respawn comes back right there instead of waiting out its timer.
     */
    public Relocation relocate(NpcInstance instance, Location location) {
        if (!instances.containsKey(instance.getId()) || location == null || location.getWorld() == null)
            return Relocation.FAILED;
        if (!instance.isAwaitingRespawn())
            return move(instance, location, true) ? Relocation.MOVED : Relocation.FAILED;
        NpcDefinition definition = definitionRepository.find(instance.getDefinitionKey()).orElse(null);
        if (definition == null)
            return Relocation.FAILED;
        // Respawning starts at the spawn point, so moving that first brings it back
        // here.
        instance.setSpawnLocation(location);
        relocationListener.accept(instance);
        return respawn(instance, definition) ? Relocation.RESPAWNED : Relocation.FAILED;
    }

    private boolean move(NpcInstance instance, Location location, boolean updateSpawnLocation) {
        if (!instances.containsKey(instance.getId())) {
            return false;
        }

        // A routed NPC has an invisible navigation mob at its previous location.
        // Remove it before teleporting so the next movement tick starts from the
        // new location instead of snapping the mannequin back to the old path.
        navigationService.destroy(instance);
        if (!renderer.move(instance, location)) {
            return false;
        }
        if (updateSpawnLocation) {
            instance.setSpawnLocation(location);
            relocationListener.accept(instance);
        }
        dialogService.move(instance);
        instanceRepository.saveAll(instances.values());
        return true;
    }

    public NativeNpcNavigationService.NavigationStatus navigate(NpcInstance instance, Location target,
            WalkingSpeed walkingSpeed) {
        if (!instances.containsKey(instance.getId())) {
            return NativeNpcNavigationService.NavigationStatus.STALLED;
        }
        if (isRiding(instance)) {
            // A rider cannot walk. Its position comes from the vehicle, and
            // teleporting it to the navigator would pull it out of the seat.
            navigationService.stop(instance);
            currentLocation(instance);
            return NativeNpcNavigationService.NavigationStatus.STALLED;
        }
        // The mannequin may have been pushed while its navigator was idle (including
        // while an asynchronous AI request was in flight). Capture that rendered
        // position before starting or continuing pathfinding.
        currentLocation(instance);
        if (knockbackTasks.containsKey(instance.getEntityId()))
            return NativeNpcNavigationService.NavigationStatus.MOVING;
        LivingEntity npc = findEntity(instance).orElse(null);
        PotionEffect slowness = npc == null ? null : npc.getPotionEffect(PotionEffectType.SLOWNESS);
        double speed = slowedNavigationSpeed(walkingSpeed.blocksPerSecond(),
                slowness == null ? -1 : slowness.getAmplifier());
        NativeNpcNavigationService.NavigationUpdate update = navigationService.navigate(instance, target, speed);
        if (renderer.move(instance, update.location())) {
            dialogService.move(instance);
        }
        return update.status();
    }

    public void stopNavigating(NpcInstance instance) {
        navigationService.stop(instance);
    }

    /**
     * Discards the invisible navigator so the next walk starts from the mannequin's
     * current position, for example after a ride ended far away.
     */
    public void resetNavigation(NpcInstance instance) {
        navigationService.destroy(instance);
    }

    /**
     * The vehicle this NPC is riding, if any: a minecart, a boat, or another
     * plugin's seat.
     */
    public Optional<Entity> vehicle(NpcInstance instance) {
        if (!instances.containsKey(instance.getId()))
            return Optional.empty();
        return renderer.vehicle(instance);
    }

    public boolean isRiding(NpcInstance instance) {
        return vehicle(instance).isPresent();
    }

    public boolean board(NpcInstance instance, Entity vehicle) {
        if (!instances.containsKey(instance.getId()))
            return false;
        navigationService.destroy(instance);
        return renderer.board(instance, vehicle);
    }

    public boolean leaveVehicle(NpcInstance instance) {
        if (!instances.containsKey(instance.getId()) || !renderer.leaveVehicle(instance))
            return false;
        currentLocation(instance);
        return true;
    }

    static double slowedNavigationSpeed(double speed, int slownessAmplifier) {
        if (slownessAmplifier < 0)
            return speed;
        // Navigation is performed by a separate entity; apply the visible NPC's debuff.
        return speed * Math.max(0.05, 1.0 - 0.15 * (slownessAmplifier + 1.0));
    }

    public Optional<Location> activeNavigationTarget(NpcInstance instance) {
        return navigationService.activeTarget(instance);
    }

    public Optional<NpcInstance> findByEntityId(int entityId) {
        UUID instanceId = instancesByEntityId.get(entityId);
        return instanceId == null ? Optional.empty() : Optional.ofNullable(instances.get(instanceId));
    }

    public Optional<NpcInstance> findById(UUID instanceId) {
        return Optional.ofNullable(instances.get(instanceId));
    }

    public Optional<LivingEntity> findEntity(NpcInstance instance) {
        if (!instances.containsKey(instance.getId())) {
            return Optional.empty();
        }
        return renderer.findLivingEntity(instance);
    }

    /**
     * Returns the rendered position, including movement caused by entity
     * collisions.
     */
    public Location currentLocation(NpcInstance instance) {
        if (!instances.containsKey(instance.getId())) {
            return instance.getLocation();
        }
        Location location = renderer.currentLocation(instance).orElseGet(instance::getLocation);
        if (location.getWorld() != null)
            instance.setLocation(location);
        return location.clone();
    }

    public void pose(NpcInstance instance, Pose pose) {
        renderer.pose(instance, pose);
    }

    public NpcPose currentPose(NpcInstance instance) {
        return renderer.currentPose(instance);
    }

    public void sit(NpcInstance instance) {
        renderer.sit(instance);
    }

    public void stand(NpcInstance instance) {
        renderer.stand(instance);
    }

    /** @return the ticks the wave plays, 0 when nothing was played */
    public int wave(NpcInstance instance) {
        return renderer.wave(instance);
    }

    /** @return the ticks until the NPC has landed, 0 when it cannot jump */
    public int jump(NpcInstance instance) {
        return renderer.jump(instance);
    }

    public void lookAt(NpcInstance instance, Location target) {
        renderer.lookAt(instance, target);
    }

    public Collection<NpcInstance> findByDefinition(NpcDefinition definition) {
        return instances.values().stream().filter(instance -> instance.getDefinitionKey().equals(definition.getKey()))
                .toList();
    }

    /**
     * A preset's main variant is the first of its variants in registry order: the
     * oldest, unless another was made main. instances.yml keeps that order, and
     * removing the main one passes the role to the next.
     */
    public Optional<NpcInstance> findMain(String definitionKey) {
        return instances.values().stream().filter(instance -> instance.getDefinitionKey().equals(definitionKey))
                .findFirst();
    }

    public boolean isMain(NpcInstance instance) {
        return findMain(instance.getDefinitionKey()).filter(main -> main == instance).isPresent();
    }

    /**
     * Moves a variant ahead of its siblings so it becomes its preset's main one.
     */
    public boolean makeMain(NpcInstance instance) {
        if (instances.get(instance.getId()) != instance)
            return false;
        if (isMain(instance))
            return true;
        Map<UUID, NpcInstance> reordered = new LinkedHashMap<>();
        reordered.put(instance.getId(), instance);
        reordered.putAll(instances);
        instances.clear();
        instances.putAll(reordered);
        instanceRepository.saveAll(instances.values());
        return true;
    }

    public boolean deleteInstance(UUID instanceId) {
        NpcInstance instance = instances.remove(instanceId);
        if (instance == null) {
            return false;
        }
        instancesByEntityId.remove(instance.getEntityId());
        forget(instance);
        dialogService.detach(instance.getId());
        removalListener.accept(instance);
        instanceRepository.saveAll(instances.values());
        return true;
    }

    /**
     * Removes a deleted instance's entities. Those in unloaded chunks are removed
     * by the sweeper when their chunk loads, so nothing is loaded here.
     */
    private void forget(NpcInstance instance) {
        outdated.remove(instance.getId());
        renderer.destroyPermanently(instance);
        navigationService.destroyPermanently(instance);
        if (sweeper != null)
            sweeper.remember(instance);
    }

    private boolean spawnInstance(NpcInstance instance, NpcDefinition definition) {
        // Clear any tagged dialog display left by an earlier server run,
        // including displays from the removed chatter system.
        dialogService.detach(instance.getId());
        if (!renderer.spawn(instance, definition))
            return false;
        // Spawning applies the current preset.
        outdated.remove(instance.getId());
        indexEntity(instance);
        spawnListener.accept(instance, definition);
        return true;
    }

    private void spawnInstanceWhenChunkLoaded(NpcInstance instance, NpcDefinition definition) {
        Location location = instance.getLocation();
        if (location.getWorld() == null) {
            return;
        }
        // Location#isChunkLoaded does not load the chunk, so unloaded chunks really
        // load async.
        if (location.isChunkLoaded()) {
            spawnInstance(instance, definition);
            return;
        }
        location.getWorld().getChunkAtAsync(location).thenRun(() -> {
            if (!plugin.isEnabled() || instance.isAwaitingRespawn() || instance.getEntityId() != 0
                    || instances.get(instance.getId()) != instance) {
                return;
            }
            definitionRepository.find(instance.getDefinitionKey())
                    .ifPresent(currentDefinition -> spawnInstance(instance, currentDefinition));
        });
    }

    /**
     * Like {@link #respawn}, but loads the chunk at the spawn point in the
     * background first instead of stalling the server. {@code done} gets whether it
     * respawned; it is not called when the instance was deleted or brought back
     * some other way meanwhile.
     */
    public void respawnWhenLoaded(NpcInstance instance, NpcDefinition definition, Consumer<Boolean> done) {
        Location spawn = instance.getSpawnLocation();
        if (spawn == null || spawn.getWorld() == null || spawn.isChunkLoaded()) {
            done.accept(respawn(instance, definition));
            return;
        }
        spawn.getWorld().getChunkAtAsync(spawn).whenComplete((chunk, error) -> {
            Runnable finish = () -> {
                if (!plugin.isEnabled() || instances.get(instance.getId()) != instance || !instance.isAwaitingRespawn())
                    return;
                done.accept(
                        respawn(instance, definitionRepository.find(instance.getDefinitionKey()).orElse(definition)));
            };
            if (Bukkit.isPrimaryThread())
                finish.run();
            else if (plugin.isEnabled())
                Bukkit.getScheduler().runTask(plugin, finish);
        });
    }

    private void indexEntity(NpcInstance instance) {
        instancesByEntityId.values().remove(instance.getId());
        if (instance.getEntityId() != 0)
            instancesByEntityId.put(instance.getEntityId(), instance.getId());
    }
}
