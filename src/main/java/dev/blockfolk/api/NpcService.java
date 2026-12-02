package dev.blockfolk.api;

import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.LivingEntity;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.server.PluginDisableEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;

import dev.blockfolk.model.NpcDefinition;
import dev.blockfolk.model.NpcInstance;
import dev.blockfolk.repository.NpcDefinitionRepository;
import dev.blockfolk.runtime.NpcBehaviourService;
import dev.blockfolk.runtime.NpcInstanceRegistry;

/**
 * Lets other plugins work with the persistent NPCs administrators placed: find
 * them, read and change their inventory, and let them speak or move their arm,
 * and borrow them for a while to walk them somewhere. NPCs are addressed by
 * their persistent instance UUID. Every method uses only Bukkit and JDK types,
 * so callers can resolve it by reflection without bundling Blockfolk. Call on
 * the server thread.
 */
public final class NpcService implements Listener {

    private final NpcInstanceRegistry registry;
    private final NpcDefinitionRepository definitions;
    private final NpcBehaviourService behaviours;

    public NpcService(Plugin blockfolk, NpcInstanceRegistry registry, NpcDefinitionRepository definitions,
            NpcBehaviourService behaviours) {
        this.registry = registry;
        this.definitions = definitions;
        this.behaviours = behaviours;
        blockfolk.getServer().getPluginManager().registerEvents(this, blockfolk);
    }

    // ---- borrowing NPCs ----

    /**
     * Borrows the NPC for {@code owner}, the way a scene does: its route, idle
     * routine and time-of-day routines pause and no scene casts it until it is
     * released. Returns false when the NPC is not spawned, or a scene, a fight or
     * another plugin has it. Bookings end on their own when the owner is disabled.
     */
    public boolean book(UUID npc, Plugin owner) {
        if (!isSpawned(npc))
            return false;
        return resolve(npc).map(found -> behaviours.book(found.instance(), owner)).orElse(false);
    }

    /** Whether any plugin has borrowed the NPC, including while it walks home. */
    public boolean isBooked(UUID npc) {
        return resolve(npc).map(found -> behaviours.isBooked(found.instance())).orElse(false);
    }

    /**
     * Walks an NPC you booked to {@code target} at its own walking speed. Returns
     * false when it isn't booked or is already on its way home.
     */
    public boolean walkTo(UUID npc, Location target) {
        return resolve(npc).map(found -> behaviours.walkBooked(found.instance(), target)).orElse(false);
    }

    /** Whether the NPC is still walking (false once it arrived or got stuck). */
    public boolean isWalking(UUID npc) {
        return resolve(npc).map(found -> behaviours.isMovingTo(found.instance())).orElse(false);
    }

    /**
     * Hands a booked NPC back: it walks to where it stood when it was booked, then
     * carries on with its route and routines. {@code instantly} puts it there at
     * once, for shutdowns.
     */
    public boolean release(UUID npc, boolean instantly) {
        return resolve(npc).map(found -> {
            behaviours.releaseBooking(found.instance(), instantly);
            return true;
        }).orElse(false);
    }

    @EventHandler
    public void onOwnerDisabled(PluginDisableEvent event) {
        behaviours.releaseBookings(event.getPlugin());
    }

    /**
     * Spawned NPCs within {@code radius} blocks of {@code center}, nearest first.
     */
    public List<UUID> nearby(Location center, double radius) {
        requireMainThread();
        if (center == null || center.getWorld() == null || radius <= 0)
            return List.of();
        double range = radius * radius;
        return registry.findActive().stream()
                .map(instance -> new Distance(instance.getId(), distance(instance, center)))
                .filter(distance -> distance.squared() <= range).sorted(Comparator.comparingDouble(Distance::squared))
                .map(Distance::id).toList();
    }

    /** Whether the NPC exists and stands in the world right now. */
    public boolean isSpawned(UUID npc) {
        return getEntity(npc) != null;
    }

    /** The NPC's display name, or null when there is no such NPC. */
    public String getName(UUID npc) {
        return resolve(npc).map(found -> found.definition().getDisplayName()).orElse(null);
    }

    /** The entity showing the NPC, or null while it is not spawned. */
    public LivingEntity getEntity(UUID npc) {
        requireMainThread();
        Optional<NpcInstance> instance = npc == null ? Optional.empty() : registry.findById(npc);
        return instance.filter(found -> !found.isAwaitingRespawn()).flatMap(registry::findEntity)
                .filter(entity -> entity.isValid() && !entity.isDead()).orElse(null);
    }

    /** Where the NPC stands, or null when there is no such NPC. */
    public Location getLocation(UUID npc) {
        requireMainThread();
        return npc == null ? null : registry.findById(npc).map(registry::currentLocation).orElse(null);
    }

    /**
     * A copy of the NPC's inventory: {@code NpcInventory.SIZE} slots, row by row
     * from the Common row of its Equipment & Inventory editor. Null when there is
     * no such NPC.
     */
    public ItemStack[] getInventory(UUID npc) {
        requireMainThread();
        return npc == null ? null : registry.findById(npc).map(NpcInstance::getInventoryContents).orElse(null);
    }

    /**
     * Replaces the NPC's inventory and runs its Receive Item and Drop Item
     * behaviours for what changed. {@code contents} replaces only as many slots as
     * it holds, so a shorter array leaves the later slots alone.
     * {@code counterpart} names who or what the items came from or went to (for
     * example "the casino") and may be null. Returns false when there is no such
     * NPC.
     */
    public boolean setInventory(UUID npc, ItemStack[] contents, String counterpart) {
        return resolve(npc).map(found -> {
            behaviours.exchangeInventory(found.instance(), contents, counterpart);
            return true;
        }).orElse(false);
    }

    /**
     * Same as {@link #getInventory}; kept for plugins written before the temporary
     * inventory became the NPC's one inventory.
     */
    @Deprecated
    public ItemStack[] getTemporaryInventory(UUID npc) {
        return getInventory(npc);
    }

    /** Same as {@link #setInventory}; kept for older callers. */
    @Deprecated
    public boolean setTemporaryInventory(UUID npc, ItemStack[] contents, String counterpart) {
        return setInventory(npc, contents, counterpart);
    }

    /**
     * The NPC says {@code line} like a Send Dialog action: players within 16 blocks
     * read it in chat and nearby NPCs may answer. Returns false when the NPC is not
     * spawned.
     */
    public boolean say(UUID npc, String line) {
        if (!isSpawned(npc))
            return false;
        return resolve(npc).map(found -> {
            behaviours.say(found.instance(), found.definition(), line);
            return true;
        }).orElse(false);
    }

    /**
     * Notes something that happened to the NPC in its AI memory; does nothing for
     * NPCs without AI.
     */
    public boolean remember(UUID npc, String event) {
        return resolve(npc).map(found -> {
            behaviours.remember(found.instance(), event);
            return true;
        }).orElse(false);
    }

    /** Turns the NPC's head and body towards {@code target}. */
    public boolean lookAt(UUID npc, Location target) {
        if (target == null || !isSpawned(npc))
            return false;
        return resolve(npc).map(found -> {
            registry.lookAt(found.instance(), target);
            return true;
        }).orElse(false);
    }

    /** Swings the NPC's main hand once. */
    public boolean swingArm(UUID npc) {
        LivingEntity entity = getEntity(npc);
        if (entity == null)
            return false;
        entity.swingMainHand();
        return true;
    }

    private Optional<Found> resolve(UUID npc) {
        requireMainThread();
        if (npc == null)
            return Optional.empty();
        return registry.findById(npc).flatMap(instance -> definitions.find(instance.getDefinitionKey())
                .map(definition -> new Found(instance, definition)));
    }

    private double distance(NpcInstance instance, Location center) {
        Location at = registry.currentLocation(instance);
        if (at == null || at.getWorld() == null || !at.getWorld().equals(center.getWorld()))
            return Double.MAX_VALUE;
        return at.distanceSquared(center);
    }

    private static void requireMainThread() {
        if (!Bukkit.isPrimaryThread())
            throw new IllegalStateException("Blockfolk NPC operations require the server thread.");
    }

    private record Found(NpcInstance instance, NpcDefinition definition) {
    }

    private record Distance(UUID id, double squared) {
    }
}
