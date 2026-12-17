package dev.blockfolk.runtime;

import java.util.Collection;
import java.util.Comparator;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Sound;
import org.bukkit.Tag;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.BlockState;
import org.bukkit.block.TileState;
import org.bukkit.block.Container;
import org.bukkit.block.Lidded;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Ageable;
import org.bukkit.block.data.Powerable;
import org.bukkit.block.data.type.Switch;
import org.bukkit.entity.Pose;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.projectiles.ProjectileSource;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.EntityRegainHealthEvent;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.block.BlockRedstoneEvent;
import org.bukkit.event.inventory.InventoryMoveItemEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;

import dev.blockfolk.ai.AiControlService;
import dev.blockfolk.ai.AiDecision;
import dev.blockfolk.ai.AiDecisionResult;
import dev.blockfolk.ai.AiTargetSnapshot;
import dev.blockfolk.dialog.DialogService;
import dev.blockfolk.util.UiText;
import dev.blockfolk.util.EntityHealth;
import dev.blockfolk.model.ActionLocation;
import dev.blockfolk.model.BehaviourAction;
import dev.blockfolk.model.BehaviourActionType;
import dev.blockfolk.model.BehaviourActions;
import dev.blockfolk.model.BehaviourEvent;
import dev.blockfolk.model.DayPeriod;
import dev.blockfolk.model.FightOptions;
import dev.blockfolk.model.MovementProfile;
import dev.blockfolk.model.NpcDefinition;
import dev.blockfolk.model.NpcInstance;
import dev.blockfolk.model.NpcInventory;
import dev.blockfolk.model.NpcPose;
import dev.blockfolk.gui.InventoryRows;
import dev.blockfolk.model.WalkingSpeed;
import dev.blockfolk.repository.NpcDefinitionRepository;
import io.papermc.paper.event.player.AsyncChatEvent;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;

public final class NpcBehaviourService implements Listener {

    private static final double DIALOG_RANGE_SQUARED = 16.0 * 16.0;
    private static final double CHAT_RANGE_SQUARED = 8.0 * 8.0;
    private static final double NEARBY_AGGRESSION_RANGE_SQUARED = 8.0 * 8.0;
    private static final double APPROACH_RANGE_SQUARED = 8.0 * 8.0;
    private static final double LEAVE_RANGE_SQUARED = 10.0 * 10.0;
    private static final double HEAL_BURST_THRESHOLD = 4.0;
    private static final double FOLLOW_ACQUIRE_RANGE_SQUARED = 16.0 * 16.0;
    private static final double FOLLOW_STOP_RANGE_SQUARED = 3.0 * 3.0;
    private static final double FOLLOW_RESUME_RANGE_SQUARED = 5.0 * 5.0;
    private static final double FOLLOW_CATCH_UP_RANGE_SQUARED = 6.0 * 6.0;
    /** Rows of nine that hold an NPC inventory as a Bukkit inventory. */
    private static final int CARRIED_SIZE = (NpcInventory.SIZE + 8) / 9 * 9;
    private static final int FOLLOW_REPATH_TICKS = 10;
    private static final int PLAYER_LOOK_INTERVAL_TICKS = 5;
    private static final int ITEM_PICKUP_INTERVAL_TICKS = 5;
    private static final long OWN_DROP_PICKUP_LOCK_TICKS = 5L * 20L;
    /** How long an NPC shows an item in its hand before it hands it over. */
    static final long GIVE_HOLD_TICKS = 20L;
    /** How long a handed-over item flies to its recipient. */
    static final int GIVE_THROW_TICKS = 6;
    /** Farther than this, the item is handed over without the flying item. */
    private static final double GIVE_THROW_RANGE_SQUARED = 16.0 * 16.0;
    private static final double ITEM_PICKUP_HORIZONTAL_RANGE = 1.5;
    private static final double ITEM_PICKUP_VERTICAL_RANGE = 1.0;
    private static final long CONTAINER_CLOSE_DELAY_TICKS = 20L;
    private static final int AI_INTERACT_RANGE = 12;
    private static final int AI_SWITCH_RANGE = 16;
    private static final int MAX_QUEUED_AI_INTERACTIONS = 8;
    private static final double SWITCH_USE_RANGE_SQUARED = 2.5 * 2.5;
    private static final long IDLE_REPEAT_TICKS = 1L * 20L;
    /**
     * How long a pose switch (Sit, Stand, Sneak...) holds the sequence, so the next
     * pose or animation does not replace it before it was seen.
     */
    static final long POSE_SWITCH_TICKS = 14L;
    private static final long MOVE_TO_TIMEOUT_TICKS = 30L * 20L;
    /**
     * How long a click's actions may hold the NPC busy at most, should they never
     * finish (e.g. a question that was never shown).
     */
    private static final long CLICK_LOCK_MAX_TICKS = 2L * 60L * 20L;
    private static final List<BlockFace> HORIZONTAL_FACES = List.of(BlockFace.NORTH, BlockFace.EAST, BlockFace.SOUTH,
            BlockFace.WEST);
    private final Plugin plugin;
    private final NamespacedKey mutedChatKey;
    private final NpcDefinitionRepository definitions;
    private final NpcInstanceRegistry instances;
    private final DialogService dialogService;
    private final NpcQuestionService questionService;
    private final Set<UUID> lowHealthTriggered = new HashSet<>();
    private final Map<UUID, String> routeOverrides = new HashMap<>();
    private final Map<UUID, WalkingSpeed> speedOverrides = new HashMap<>();
    private final Set<UUID> routePaused = new HashSet<>();
    /**
     * Instances whose route direction should flip the next time the route worker
     * runs.
     */
    private final Set<UUID> routeReverseRequests = new HashSet<>();
    /** Set Route / Resume Route since the route worker last looked. */
    private final Set<UUID> routeStartRequests = new HashSet<>();
    private final Set<UUID> externallyPaused = new HashSet<>();
    private final Map<UUID, Location> moveTargets = new HashMap<>();
    /**
     * Move targets issued by AI Behaviour, so a failed walk can be reported back to
     * the model.
     */
    private final Map<UUID, Location> aiMoveTargets = new HashMap<>();
    private final Map<UUID, List<PendingMove>> pendingMoves = new HashMap<>();
    private final Map<UUID, FollowState> following = new HashMap<>();
    private final Map<UUID, Object> waypointActionSequences = new HashMap<>();
    private final Map<UUID, AiInteraction> aiInteractions = new HashMap<>();
    private final Map<UUID, ArrayDeque<AiInteractionRequest>> aiInteractionQueues = new HashMap<>();
    private final Map<UUID, Long> itemPickupLockedUntilTick = new HashMap<>();
    private final Map<UUID, Object> spawnSequences = new HashMap<>();
    private final ClickLocks clickLocks = new ClickLocks(CLICK_LOCK_MAX_TICKS);
    private final Map<UUID, Object> idleCycles = new HashMap<>();
    private final Set<ProximityKey> nearbyPlayers = new HashSet<>();
    private final Map<ProximityKey, Long> proximityCooldownUntilTick = new HashMap<>();
    private final Map<UUID, Long> lastWorldTimes = new HashMap<>();
    private final Map<UUID, Set<UUID>> observedEntities = new HashMap<>();
    private final Map<UUID, Long> entityNearbyCooldownUntilTick = new HashMap<>();
    private final Map<UUID, Set<UUID>> observedNpcs = new HashMap<>();
    private final Map<UUID, Long> npcNearbyCooldownUntilTick = new HashMap<>();
    private final Map<UUID, Location> playerLocationSnapshots = new ConcurrentHashMap<>();
    /**
     * Players whose chat would only reach private AI conversations with nobody else
     * in earshot. Rebuilt on the main thread and read by the async chat event,
     * which must not touch NPC or world state itself.
     */
    private volatile Set<UUID> privateChatPlayers = Set.of();
    private final long proximityCooldownTicks;
    private NpcCombatService combatService;
    private NpcShopService shopService;
    private AiControlService aiControlService;
    private NpcConversationService conversationService;
    private NpcPerception perception;
    private NpcVehicleService vehicleService;
    private BukkitTask behaviourTask;
    private java.util.function.Function<String, java.util.Optional<ActionLocation>> locationResolver = ignored -> java.util.Optional
            .empty();
    private long currentTick;
    private int proximityTick;
    private int playerLookTick;
    private int itemPickupTick;
    private int entityNearbyTick;
    private SceneService sceneService;
    private SceneTaskService taskService;
    private RouteMovementService routeMovementService;
    private static final java.util.function.BooleanSupplier ALWAYS = () -> true;

    public NpcBehaviourService(Plugin plugin, NpcDefinitionRepository definitions, NpcInstanceRegistry instances,
            DialogService dialogService, NpcQuestionService questionService, int proximityCooldownSeconds) {
        this.plugin = plugin;
        this.mutedChatKey = new NamespacedKey(plugin, "ai-chat-muted");
        this.definitions = definitions;
        this.instances = instances;
        this.dialogService = dialogService;
        this.questionService = questionService;
        this.proximityCooldownTicks = Math.max(0L, proximityCooldownSeconds) * 20L;
    }

    public void setShopService(NpcShopService shopService) {
        this.shopService = shopService;
    }

    /**
     * Resolves {@link dev.blockfolk.model.LocationLink} keys to the global
     * location's current position.
     */
    public void setLocationResolver(
            java.util.function.Function<String, java.util.Optional<ActionLocation>> locationResolver) {
        this.locationResolver = locationResolver == null ? ignored -> java.util.Optional.empty() : locationResolver;
    }

    private java.util.Optional<ActionLocation> resolveActionLocation(String value) {
        java.util.Optional<String> linkedKey = dev.blockfolk.model.LocationLink.key(value);
        return linkedKey.isPresent() ? locationResolver.apply(linkedKey.get()) : ActionLocation.parse(value);
    }

    public void setCombatService(NpcCombatService combatService) {
        this.combatService = combatService;
    }

    public void setVehicleService(NpcVehicleService vehicleService) {
        this.vehicleService = vehicleService;
    }

    public void setTaskService(SceneTaskService taskService) {
        this.taskService = taskService;
    }

    public void setSceneService(SceneService sceneService) {
        this.sceneService = sceneService;
    }

    public void setRouteMovementService(RouteMovementService routeMovementService) {
        this.routeMovementService = routeMovementService;
    }

    /** Whether a scene currently owns this NPC, which pauses its route. */
    public boolean isInScene(NpcInstance instance) {
        return sceneService != null && sceneService.isCast(instance);
    }

    // ---- bookings: another plugin borrows the NPC for a while ----

    /** How long a booked NPC may take to walk home before it is simply let go. */
    private static final long RETURN_TIMEOUT_TICKS = 20L * 30;

    /**
     * An NPC another plugin borrowed; {@code home} is where it stood when it was
     * booked.
     */
    private static final class Booking {
        final org.bukkit.plugin.Plugin owner;
        final Location home;
        long returnDeadline = -1;

        Booking(org.bukkit.plugin.Plugin owner, Location home) {
            this.owner = owner;
            this.home = home;
        }
    }

    private final Map<UUID, Booking> bookings = new HashMap<>();

    /**
     * Lets another plugin borrow the NPC, like a scene would: its route, idle
     * routine and time-of-day routines pause, scenes don't cast it, and only the
     * owner walks it around. Fails when a scene, a fight or another booking has it,
     * or it is riding.
     */
    public boolean book(NpcInstance instance, org.bukkit.plugin.Plugin owner) {
        if (owner == null || bookings.containsKey(instance.getId()) || isInScene(instance)
                || combatService != null && combatService.isEngaged(instance) || instances.isRiding(instance))
            return false;
        Location home = instances.currentLocation(instance);
        if (home == null || home.getWorld() == null)
            return false;
        interruptMovement(instance);
        bookings.put(instance.getId(), new Booking(owner, home.clone()));
        return true;
    }

    /**
     * Whether another plugin has borrowed the NPC, including while it walks home.
     */
    public boolean isBooked(NpcInstance instance) {
        return bookings.containsKey(instance.getId());
    }

    /** The plugin that borrowed the NPC, or null. */
    public org.bukkit.plugin.Plugin bookedBy(NpcInstance instance) {
        Booking booking = bookings.get(instance.getId());
        return booking == null ? null : booking.owner;
    }

    /** Walks a booked NPC to {@code target} at its own walking speed. */
    public boolean walkBooked(NpcInstance instance, Location target) {
        Booking booking = bookings.get(instance.getId());
        if (booking == null || booking.returnDeadline >= 0 || target == null || target.getWorld() == null)
            return false;
        stopFollowing(instance);
        moveTargets.put(instance.getId(), target.clone());
        instances.stand(instance);
        instances.stopNavigating(instance);
        return true;
    }

    /**
     * Hands a booked NPC back: it walks home and then picks up its route and
     * routines again. {@code instantly} puts it home at once, for shutdowns.
     */
    public void releaseBooking(NpcInstance instance, boolean instantly) {
        Booking booking = bookings.get(instance.getId());
        if (booking == null)
            return;
        moveTargets.remove(instance.getId());
        instances.stopNavigating(instance);
        Location at = instances.currentLocation(instance);
        boolean home = at != null && at.getWorld() == booking.home.getWorld()
                && at.distanceSquared(booking.home) < 1.5 * 1.5;
        if (instantly || home) {
            if (!home)
                instances.move(instance, booking.home);
            bookings.remove(instance.getId());
            return;
        }
        moveTargets.put(instance.getId(), booking.home);
        booking.returnDeadline = currentTick + RETURN_TIMEOUT_TICKS;
    }

    /**
     * Releases, at once, every NPC {@code owner} booked; for when it is disabled.
     */
    public void releaseBookings(org.bukkit.plugin.Plugin owner) {
        for (Map.Entry<UUID, Booking> entry : List.copyOf(bookings.entrySet()))
            if (owner == null || entry.getValue().owner == owner)
                instances.findById(entry.getKey()).ifPresentOrElse(instance -> releaseBooking(instance, true),
                        () -> bookings.remove(entry.getKey()));
    }

    /** Ends the bookings of NPCs that made it home (or took too long). */
    private void tickBookings() {
        bookings.entrySet().removeIf(entry -> {
            Booking booking = entry.getValue();
            if (booking.returnDeadline < 0)
                return false;
            boolean walking = moveTargets.get(entry.getKey()) == booking.home;
            if (walking && currentTick < booking.returnDeadline)
                return false;
            if (walking) {
                moveTargets.remove(entry.getKey());
                instances.findById(entry.getKey()).ifPresent(instances::stopNavigating);
            }
            return true;
        });
    }

    // ---- going back after a scene ----

    /** How long an NPC may walk back after a scene before it is teleported. */
    private static final long SCENE_RETURN_TIMEOUT_TICKS = 20L * 45;
    /** Within this many blocks of its spot, an NPC counts as back. */
    private static final double SCENE_RETURN_ARRIVED = 2.0;

    /** An NPC walking back to where a scene found it, and its pose there. */
    private record SceneReturn(Location target, NpcPose pose, long deadline) {
    }

    /**
     * What a scene's actions can change on an NPC beyond the scene. A null speed or
     * fight options means the preset's own.
     */
    public record SceneState(WalkingSpeed speed, FightOptions fightOptions, NpcPose pose) {
    }

    /** Remembers how the NPC is before a scene takes it. */
    public SceneState captureSceneState(NpcInstance instance) {
        // One still walking back from another scene has not taken its pose yet.
        SceneReturn walk = sceneReturns.get(instance.getId());
        return new SceneState(speedOverrides.get(instance.getId()),
                combatService == null ? null : combatService.fightOptionsOverride(instance),
                walk != null ? walk.pose() : instances.currentPose(instance));
    }

    /**
     * Undoes the walk speed, fight options, and Follow of a scene. The pose belongs
     * to the place, so {@link #returnAfterScene} takes care of it. The route is
     * left alone: Set Route in a scene assigns the route for afterwards.
     */
    public void restoreSceneState(NpcInstance instance, SceneState state) {
        if (state.speed() == null)
            speedOverrides.remove(instance.getId());
        else
            speedOverrides.put(instance.getId(), state.speed());
        stopFollowing(instance);
        if (combatService != null)
            combatService.restoreFightOptions(instance, state.fightOptions());
    }

    private final Map<UUID, SceneReturn> sceneReturns = new HashMap<>();

    /**
     * Sends an NPC a scene let go back to {@code origin}, where the scene found it.
     * It walks there, or is teleported when it is in another world, farther than
     * {@code teleportDistance} blocks, gets stuck, or takes too long.
     * {@code instantly} teleports it right away, for shutdowns. There it faces the
     * way it did and takes {@code pose} again, and its route and routines carry on.
     */
    public void returnAfterScene(NpcInstance instance, Location origin, NpcPose pose, double teleportDistance,
            boolean instantly) {
        sceneReturns.remove(instance.getId());
        if (origin == null || origin.getWorld() == null || instances.findEntity(instance).isEmpty()
                || instances.isRiding(instance))
            return;
        Location at = instances.currentLocation(instance);
        if (isNear(at, origin)) {
            settle(instance, origin, pose);
            return;
        }
        instances.stand(instance);
        boolean far = at == null || at.getWorld() != origin.getWorld()
                || at.distanceSquared(origin) > teleportDistance * teleportDistance;
        if (instantly || far) {
            instances.move(instance, origin);
            settle(instance, origin, pose);
            return;
        }
        Location target = origin.clone();
        moveTargets.put(instance.getId(), target);
        sceneReturns.put(instance.getId(), new SceneReturn(target, pose, currentTick + SCENE_RETURN_TIMEOUT_TICKS));
    }

    /** Where the NPC is walking back to after a scene, or null. */
    public Location sceneReturnTarget(NpcInstance instance) {
        SceneReturn walk = sceneReturns.get(instance.getId());
        return walk == null ? null : walk.target().clone();
    }

    /**
     * Has an NPC that is back face the way it did and take its pose again. A pose
     * other than standing may belong to a bed or chair, so it needs the exact spot.
     */
    private void settle(NpcInstance instance, Location origin, NpcPose pose) {
        boolean standing = pose == null || pose == NpcPose.STANDING;
        if (instances.currentPose(instance) != (standing ? NpcPose.STANDING : pose))
            instances.stand(instance);
        // One with a route walks on and turns by itself.
        if (standing && definitions.find(instance.getDefinitionKey())
                .map(definition -> hasRoute(instance, definition) && !isRoutePaused(instance)).orElse(false))
            return;
        Location spot = standing ? instances.currentLocation(instance) : origin.clone();
        spot.setYaw(origin.getYaw());
        spot.setPitch(origin.getPitch());
        instances.move(instance, spot);
        if (pose == NpcPose.SITTING)
            instances.sit(instance);
        else if (!standing)
            instances.pose(instance, pose.nativePose());
    }

    private static boolean isNear(Location at, Location target) {
        return at != null && at.getWorld() == target.getWorld()
                && at.distanceSquared(target) <= SCENE_RETURN_ARRIVED * SCENE_RETURN_ARRIVED;
    }

    /**
     * Ends the walks back of NPCs that made it, and teleports the ones that got
     * stuck or took too long. A scene, fight, booking, or other walk that takes the
     * NPC over meanwhile ends the walk back where it is.
     */
    private void tickSceneReturns() {
        sceneReturns.entrySet().removeIf(entry -> {
            NpcInstance instance = instances.findById(entry.getKey()).orElse(null);
            // Despawned or unloaded: it comes back where it is saved.
            if (instance == null || instances.findEntity(instance).isEmpty())
                return true;
            SceneReturn walk = entry.getValue();
            Location current = moveTargets.get(instance.getId());
            if (current != null && current != walk.target())
                return true;
            if (isInScene(instance) || isBooked(instance) || isFollowing(instance)
                    || aiInteractions.containsKey(instance.getId())
                    || combatService != null && combatService.isEngaged(instance)) {
                if (current == walk.target()) {
                    moveTargets.remove(instance.getId());
                    instances.stopNavigating(instance);
                }
                return true;
            }
            if (current != null && currentTick < walk.deadline())
                return false;
            // Arrived, stalled (navigation dropped the target), or out of time.
            if (current != null) {
                moveTargets.remove(instance.getId());
                instances.stopNavigating(instance);
            }
            if (!isNear(instances.currentLocation(instance), walk.target()))
                instances.move(instance, walk.target());
            settle(instance, walk.target(), walk.pose());
            return true;
        });
    }

    /** Puts NPCs still walking back from a scene there at once, for shutdowns. */
    private void finishSceneReturns() {
        for (Map.Entry<UUID, SceneReturn> entry : List.copyOf(sceneReturns.entrySet()))
            instances.findById(entry.getKey()).ifPresent(instance -> {
                if (!isNear(instances.currentLocation(instance), entry.getValue().target()))
                    instances.move(instance, entry.getValue().target());
                settle(instance, entry.getValue().target(), entry.getValue().pose());
            });
        sceneReturns.clear();
    }

    /**
     * Runs a scene lane or wrap-up for an instance. The sequence stops as soon as
     * {@code alive} turns false; {@code completion} runs either way.
     */
    public void runSceneSequence(List<BehaviourAction> actions, NpcInstance instance, Entity actor, String detail,
            java.util.function.BooleanSupplier alive, Runnable completion) {
        NpcDefinition definition = definitions.find(instance.getDefinitionKey()).orElse(null);
        if (definition == null) {
            completion.run();
            return;
        }
        executeSequence(null, List.copyOf(actions), 0, instance, definition, actor, detail, alive, completion, true);
    }

    /**
     * Who a Start Combat attacks: the NPC playing the named scene role
     * ({@code role:<id>}), or else whoever triggered the actions. A role nobody
     * plays right now, or one outside a scene, attacks no one.
     */
    private Entity combatTarget(NpcInstance instance, String value, Entity actor) {
        java.util.Optional<String> roleId = dev.blockfolk.model.SceneRole.referencedId(value);
        if (roleId.isEmpty())
            return actor;
        if (sceneService == null)
            return null;
        return sceneService.castmate(instance, roleId.get()).flatMap(instances::findEntity).orElse(null);
    }

    /** Drops walking goals so a scene starts or ends from a standstill. */
    public void interruptMovement(NpcInstance instance) {
        if (routeMovementService != null)
            routeMovementService.cancelSceneWalk(instance);
        moveTargets.remove(instance.getId());
        aiMoveTargets.remove(instance.getId());
        List<PendingMove> dropped = pendingMoves.remove(instance.getId());
        stopFollowing(instance);
        instances.stopNavigating(instance);
        // Their walks ended early, like a Move To that timed out. The sequences
        // go on, so one the scene took over still runs its completion (which,
        // for example, lets a route resume after waypoint actions).
        if (dropped != null)
            dropped.forEach(move -> move.continuation.run());
    }

    /**
     * Ends a preset sequence once a scene it did not start in takes the NPC over.
     * Otherwise an idle, waypoint, or event routine that was part-way through (in a
     * Wait, say) carries on inside the scene, and its Pause Route or Move To leaves
     * the scene's own Move To waiting until it times out.
     */
    private java.util.function.BooleanSupplier yieldingToScenes(NpcInstance instance,
            java.util.function.BooleanSupplier alive) {
        // A booking by another plugin takes the NPC over the same way.
        Booking bookedIn = bookings.get(instance.getId());
        java.util.function.BooleanSupplier unbooked = () -> {
            Booking current = bookings.get(instance.getId());
            return (current == null || current == bookedIn) && alive.getAsBoolean();
        };
        if (sceneService == null)
            return unbooked;
        Object startedIn = sceneService.sceneToken(instance);
        return () -> {
            Object current = sceneService.sceneToken(instance);
            return (current == null || current == startedIn) && unbooked.getAsBoolean();
        };
    }

    /**
     * Ends the walk toward a vehicle once the NPC got in, so it does not walk on to
     * the boarding spot after the ride.
     */
    public void finishVehicleWalk(NpcInstance instance) {
        moveTargets.remove(instance.getId());
        aiMoveTargets.remove(instance.getId());
        instances.stopNavigating(instance);
    }

    public void setAiControlService(AiControlService aiControlService) {
        this.aiControlService = aiControlService;
        if (aiControlService != null) {
            aiControlService.setProcessingHandlers(dialogService::showProcessing, dialogService::hideProcessing);
        }
    }

    public void setPerception(NpcPerception perception) {
        this.perception = perception;
    }

    /** Whether the NPC notices an entity in range: close by or in line of sight. */
    private boolean perceives(NpcInstance observer, Entity target) {
        return perception == null || perception.perceives(observer, target);
    }

    public void setConversationService(NpcConversationService conversationService) {
        this.conversationService = conversationService;
        if (conversationService != null) {
            conversationService.setDecisionHandler((instance, result) -> definitions.find(instance.getDefinitionKey())
                    .ifPresent(definition -> applyAiDecision(null, result, instance, definition, null, false, null)));
        }
    }

    public void start() {
        stop();
        Bukkit.getOnlinePlayers()
                .forEach(player -> playerLocationSnapshots.put(player.getUniqueId(), player.getLocation().clone()));
        behaviourTask = Bukkit.getScheduler().runTaskTimer(plugin, this::tickBehaviour, 1L, 1L);
    }

    public void stop() {
        if (behaviourTask != null) {
            behaviourTask.cancel();
        }
        behaviourTask = null;
        // borrowed NPCs go home before their positions are saved
        releaseBookings(null);
        // and so do NPCs on their way back from a scene
        finishSceneReturns();
        routePaused.clear();
        routeReverseRequests.clear();
        routeStartRequests.clear();
        externallyPaused.clear();
        moveTargets.clear();
        aiMoveTargets.clear();
        pendingMoves.clear();
        following.clear();
        waypointActionSequences.clear();
        aiInteractions.clear();
        itemPickupLockedUntilTick.clear();
        spawnSequences.clear();
        clickLocks.clear();
        idleCycles.clear();
        nearbyPlayers.clear();
        proximityCooldownUntilTick.clear();
        lastWorldTimes.clear();
        observedEntities.clear();
        entityNearbyCooldownUntilTick.clear();
        observedNpcs.clear();
        npcNearbyCooldownUntilTick.clear();
        playerLocationSnapshots.clear();
        if (conversationService != null)
            conversationService.stop();
    }

    public void trigger(BehaviourEvent event, NpcInstance instance, Entity actor) {
        trigger(event, instance, actor, null);
    }

    public void trigger(BehaviourEvent event, NpcInstance instance, Entity actor, String eventDetail) {
        NpcDefinition definition = definitions.find(instance.getDefinitionKey()).orElse(null);
        if (definition == null) {
            return;
        }
        List<BehaviourAction> actions = instance.behaviourActions(definition, event);
        java.util.function.BooleanSupplier alive = yieldingToScenes(instance, ALWAYS);
        if (sceneService != null) {
            SceneService.Reaction reaction = sceneService.reaction(instance, event);
            if (reaction != null) {
                actions = reaction.actions();
                alive = reaction.alive();
            } else if ((sceneService.isCast(instance) || isBooked(instance)) && isScheduleEvent(event)) {
                // The scene owns the NPC's day; its time-of-day routine waits.
                actions = List.of();
            } else if (sceneService.suppressesAi(instance)) {
                // Only AI Trigger actions the scene itself asks for may run.
                actions = BehaviourActions.removeIf(actions, action -> action.type() == BehaviourActionType.AI_TRIGGER);
            }
        }
        if (event == BehaviourEvent.SPAWN) {
            UUID instanceId = instance.getId();
            Object token = new Object();
            spawnSequences.put(instanceId, token);
            java.util.function.BooleanSupplier available = alive;
            executeSequence(event, actions, 0, instance, definition, actor, eventDetail,
                    () -> spawnSequences.get(instanceId) == token && available.getAsBoolean(), () -> {
                        if (spawnSequences.remove(instanceId, token))
                            startIdle(instance);
                    });
        } else if (isClick(event) && actor instanceof Player player && !actions.isEmpty()) {
            // A click's actions run to the end before the NPC reacts to the same
            // player's next click, so repeated clicks do not stack dialogs and
            // questions; other players can still click it meanwhile.
            UUID instanceId = instance.getId();
            UUID playerId = player.getUniqueId();
            Object lock = clickLocks.tryLock(instanceId, playerId, currentTick);
            if (lock == null) {
                player.sendActionBar(Component.text(definition.getDisplayName(), definition.getColor().textColor())
                        .append(Component.text(" is busy right now.", NamedTextColor.GRAY)));
                return;
            }
            executeSequence(event, actions, 0, instance, definition, actor, eventDetail, alive,
                    () -> clickLocks.release(instanceId, playerId, lock));
        } else {
            executeSequence(event, actions, 0, instance, definition, actor, eventDetail, alive, () -> {
            });
        }
        // Recorded after the routine starts, so an AI Trigger it runs right away
        // sees this event as its trigger rather than also as a memory.
        if (aiControlService != null)
            aiControlService.recordEvent(event, instance, definition, actor, eventDetail);
    }

    private static boolean isClick(BehaviourEvent event) {
        return event == BehaviourEvent.RIGHT_CLICK || event == BehaviourEvent.LEFT_CLICK;
    }

    private static boolean isScheduleEvent(BehaviourEvent event) {
        return switch (event) {
            case NIGHT, MORNING, NOON, AFTERNOON, EVENING -> true;
            default -> false;
        };
    }

    /**
     * Updates an instance inventory and emits events for items entering or leaving
     * it.
     */
    public void updateInventory(NpcInstance instance, ItemStack[] contents, Entity actor) {
        if (actor instanceof Player player)
            updateInventory(instance, contents, actor, InventoryChange.Cause.EDITED_BY_PLAYER, player.getName());
        else if (actor instanceof Item)
            updateInventory(instance, contents, actor, InventoryChange.Cause.PICKED_UP, null);
        else
            updateInventory(instance, contents, actor, InventoryChange.Cause.OTHER, null);
    }

    /**
     * Updates an instance inventory on behalf of another plugin, running the NPC's
     * Receive Item and Drop Item behaviours; {@code counterpart} names who or what
     * the items came from or went to and may be null. {@code contents} replaces
     * only as many slots as it has, so a caller that knows fewer slots leaves the
     * rest alone.
     */
    public void exchangeInventory(NpcInstance instance, ItemStack[] contents, String counterpart) {
        updateInventory(instance, NpcInventory.overlay(instance.getInventoryContents(), contents), null,
                InventoryChange.Cause.OTHER, counterpart);
    }

    /**
     * Lets an NPC say {@code line} like a Send Dialog action: nearby players read
     * it in chat and nearby NPCs may answer.
     */
    public void say(NpcInstance instance, NpcDefinition definition, String line) {
        if (line == null || line.isBlank())
            return;
        sendDialog(null, instance, definition, line, null);
        npcSpoke(instance, definition, line, true);
    }

    /** Notes something that happened to the NPC in its AI memory, if it has AI. */
    public void remember(NpcInstance instance, String event) {
        if (aiControlService != null)
            aiControlService.noteAction(instance, event);
    }

    /**
     * Updates an instance inventory and emits events describing what entered or
     * left it; {@code counterpart} names who or what the items came from or went
     * to.
     */
    private void updateInventory(NpcInstance instance, ItemStack[] contents, Entity actor, InventoryChange.Cause cause,
            String counterpart) {
        ItemStack[] before = instance.getInventoryContents();
        ItemStack[] after = NpcInventory.copy(contents);
        List<InventoryChange.Moved> lost = unmatchedItems(before, after);
        List<InventoryChange.Moved> received = unmatchedItems(after, before);
        instance.setInventoryContents(after);
        instances.save(instance);
        if (!lost.isEmpty())
            trigger(BehaviourEvent.DROP_ITEM, instance, actor, InventoryChange.describeLost(cause, counterpart, lost));
        if (!received.isEmpty())
            trigger(BehaviourEvent.RECEIVE_ITEM, instance, actor,
                    InventoryChange.describeReceived(cause, counterpart, received));
    }

    /**
     * Items in {@code source} that {@code destination} does not hold, with the
     * missing amounts.
     */
    private List<InventoryChange.Moved> unmatchedItems(ItemStack[] source, ItemStack[] destination) {
        List<InventoryChange.Moved> unmatched = new ArrayList<>();
        java.util.List<ItemStack> remaining = new java.util.ArrayList<>();
        for (ItemStack item : destination) {
            if (item != null && !item.getType().isAir())
                remaining.add(item.clone());
        }
        for (ItemStack item : source) {
            if (item == null || item.getType().isAir())
                continue;
            int amount = item.getAmount();
            for (ItemStack candidate : remaining) {
                if (amount == 0)
                    break;
                if (!item.isSimilar(candidate) || candidate.getAmount() == 0)
                    continue;
                int matched = Math.min(amount, candidate.getAmount());
                amount -= matched;
                candidate.setAmount(candidate.getAmount() - matched);
            }
            if (amount > 0)
                unmatched.add(new InventoryChange.Moved(readableItem(item), amount));
        }
        return unmatched;
    }

    private static String readableItem(ItemStack item) {
        return item.getType().name().toLowerCase(java.util.Locale.ROOT).replace('_', ' ');
    }

    private static String containerName(Location location) {
        return location == null || location.getWorld() == null
                ? null
                : EntityNames.withArticle(location.getBlock().getType().name());
    }

    public void triggerWaypointActions(List<BehaviourAction> actions, NpcInstance instance) {
        NpcDefinition definition = definitions.find(instance.getDefinitionKey()).orElse(null);
        if (definition == null || actions == null || actions.isEmpty()) {
            return;
        }
        Object token = new Object();
        waypointActionSequences.put(instance.getId(), token);
        executeSequence(null, List.copyOf(actions), 0, instance, definition, null, "The NPC reached a route waypoint.",
                yieldingToScenes(instance, ALWAYS), () -> waypointActionSequences.remove(instance.getId(), token));
    }

    void runSceneWaypointActions(List<BehaviourAction> actions, NpcInstance instance, NpcDefinition definition,
            java.util.function.BooleanSupplier alive, Runnable completion) {
        executeSequence(null, actions, 0, instance, definition, null, "The NPC reached a route waypoint.", alive,
                completion);
    }

    public void forget(NpcInstance instance) {
        spawnSequences.remove(instance.getId());
        idleCycles.remove(instance.getId());
        questionService.forget(instance);
        lowHealthTriggered.remove(instance.getId());
        routeOverrides.remove(instance.getId());
        speedOverrides.remove(instance.getId());
        routePaused.remove(instance.getId());
        routeReverseRequests.remove(instance.getId());
        routeStartRequests.remove(instance.getId());
        externallyPaused.remove(instance.getId());
        moveTargets.remove(instance.getId());
        pendingMoves.remove(instance.getId());
        following.remove(instance.getId());
        waypointActionSequences.remove(instance.getId());
        aiInteractions.remove(instance.getId());
        itemPickupLockedUntilTick.remove(instance.getId());
        nearbyPlayers.removeIf(key -> key.instanceId().equals(instance.getId()));
        proximityCooldownUntilTick.keySet().removeIf(key -> key.instanceId().equals(instance.getId()));
        observedEntities.remove(instance.getId());
        entityNearbyCooldownUntilTick.remove(instance.getId());
        observedNpcs.remove(instance.getId());
        npcNearbyCooldownUntilTick.remove(instance.getId());
        if (conversationService != null)
            conversationService.forget(instance);
        if (aiControlService != null)
            aiControlService.forget(instance);
    }

    public MovementProfile movementFor(NpcInstance instance, NpcDefinition definition) {
        String route = routeOverrides.get(instance.getId());
        WalkingSpeed speed = walkingSpeedFor(instance, definition);
        if (routePaused.contains(instance.getId())) {
            return MovementProfile.disabled().withWalkingSpeed(speed);
        }
        return route == null
                ? definition.getMovementProfile().withWalkingSpeed(speed)
                : MovementProfile.routing(route, speed);
    }

    WalkingSpeed walkingSpeedFor(NpcInstance instance, NpcDefinition definition) {
        return speedOverrides.getOrDefault(instance.getId(), definition.getMovementProfile().walkingSpeed());
    }

    public boolean hasRoute(NpcInstance instance, NpcDefinition definition) {
        return routeOverrides.containsKey(instance.getId()) || definition.getMovementProfile().enabled();
    }

    /**
     * The route this instance currently walks (or would resume): the last Set Route
     * / AI-selected route, else the enabled default route; null if none. This is
     * the preset's route key.
     */
    public String currentRouteKey(NpcInstance instance, NpcDefinition definition) {
        String override = routeOverrides.get(instance.getId());
        if (override != null)
            return override;
        MovementProfile profile = definition.getMovementProfile();
        return profile.enabled() ? profile.routeKey() : null;
    }

    public boolean isRoutePaused(NpcInstance instance) {
        return routePaused.contains(instance.getId());
    }

    public void removeRoute(String routeKey) {
        String normalized = dev.blockfolk.model.NpcRoute.normalizeKey(routeKey);
        routeOverrides.entrySet().removeIf(entry -> {
            try {
                if (!dev.blockfolk.model.NpcRoute.normalizeKey(entry.getValue()).equals(normalized))
                    return false;
            } catch (IllegalArgumentException exception) {
                return false;
            }
            instances.findById(entry.getKey()).ifPresent(instances::stopNavigating);
            return true;
        });
        instances.removeRouteReferences(normalized).forEach(instances::stopNavigating);
    }

    public boolean isFollowing(NpcInstance instance) {
        return following.containsKey(instance.getId());
    }

    public boolean isMovingTo(NpcInstance instance) {
        return moveTargets.containsKey(instance.getId()) || aiInteractions.containsKey(instance.getId());
    }

    /**
     * Returns whether route movement has been explicitly paused by a behaviour
     * action. A pause must not discard the route worker's next waypoint.
     */
    public boolean isNavigationPaused(NpcInstance instance) {
        return routePaused.contains(instance.getId()) || isExternalNavigationPaused(instance);
    }

    /** Quest dialogs suspend combat movement too; route-only pauses do not. */
    public boolean isExternalNavigationPaused(NpcInstance instance) {
        return externallyPaused.contains(instance.getId());
    }

    /** Temporarily pauses movement owned by an external dialog or quest system. */
    public boolean setExternalNavigationPaused(NpcInstance instance, boolean paused) {
        boolean previouslyPaused = externallyPaused.contains(instance.getId());
        if (paused) {
            externallyPaused.add(instance.getId());
            instances.stopNavigating(instance);
        } else {
            externallyPaused.remove(instance.getId());
        }
        return previouslyPaused;
    }

    /**
     * Waypoint actions own route movement until their sequence (including any
     * waits, dialog delays, or questions) has completed.
     */
    public boolean isRunningWaypointActions(NpcInstance instance) {
        return waypointActionSequences.containsKey(instance.getId());
    }

    /**
     * Returns and clears a pending Turn Around request, which makes the route
     * worker walk the route in the opposite direction.
     */
    public boolean consumeRouteStart(NpcInstance instance) {
        return routeStartRequests.remove(instance.getId());
    }

    public boolean consumeRouteReverse(NpcInstance instance) {
        return routeReverseRequests.remove(instance.getId());
    }

    private void executeSequence(BehaviourEvent event, java.util.List<BehaviourAction> actions, int index,
            NpcInstance instance, NpcDefinition definition, Entity actor, String eventDetail,
            java.util.function.BooleanSupplier alive, Runnable completion) {
        executeSequence(event, actions, index, instance, definition, actor, eventDetail, alive, completion, false);
    }

    private void executeSequence(BehaviourEvent event, java.util.List<BehaviourAction> actions, int index,
            NpcInstance instance, NpcDefinition definition, Entity actor, String eventDetail,
            java.util.function.BooleanSupplier alive, Runnable completion, boolean sceneRow) {
        if (instances.findById(instance.getId()).isEmpty() || !alive.getAsBoolean()) {
            completion.run();
            return;
        }
        if (index >= actions.size()) {
            completion.run();
            return;
        }
        BehaviourAction action = actions.get(index);
        if (action.type() == BehaviourActionType.ASK_QUESTION) {
            askQuestion(event, actions, index, action, instance, definition, actor, eventDetail, alive, completion,
                    sceneRow);
            return;
        }
        if (action.type() == BehaviourActionType.PLAYER_TASK) {
            // Waits until the scene's player did the task; later actions address them.
            java.util.function.Consumer<Player> next = player -> executeSequence(event, actions, index + 1, instance,
                    definition, player != null ? player : actor, eventDetail, alive, completion, sceneRow);
            if (taskService == null)
                next.accept(null);
            else
                taskService.assign(instance, dev.blockfolk.model.PlayerTask.fromStored(action.value()), actor, alive,
                        next);
            return;
        }
        Runnable next = () -> executeSequence(event, actions, index + 1, instance, definition, actor, eventDetail,
                alive, completion, sceneRow);
        if (action.type() == BehaviourActionType.USE_ABILITY) {
            int delay = combatService == null ? -1 : combatService.useAbility(instance, action.value(), actor);
            if (delay > 0)
                Bukkit.getScheduler().runTaskLater(plugin, next, delay + 1L);
            else
                next.run();
            return;
        }
        if (action.type() == BehaviourActionType.SET_ROUTE && sceneRow && routeMovementService != null
                && routeMovementService.walkSceneRoute(instance, action.value(), alive, next)) {
            stopFollowing(instance);
            instances.stand(instance);
            instances.stopNavigating(instance);
            return;
        }
        if (action.type() == BehaviourActionType.GIVE_ITEM) {
            // The hand-over plays out before the next action.
            giveItem(dev.blockfolk.model.GiveItem.fromStored(action.value()), instance, actor, next);
            return;
        }
        if (action.type() == BehaviourActionType.JUMP || action.type() == BehaviourActionType.WAVE) {
            // An animation plays out before the next action, so "Jump, Wave, Sit"
            // shows each in turn and two Jumps are two jumps.
            int ticks = playAnimation(action.type(), instance);
            if (ticks > 0)
                Bukkit.getScheduler().runTaskLater(plugin, next, ticks);
            else
                next.run();
            return;
        }
        Location previousMoveTarget = action.type() == BehaviourActionType.MOVE_TO
                ? moveTargets.get(instance.getId())
                : null;
        execute(event, action, instance, definition, actor, eventDetail);
        if (action.type() == BehaviourActionType.MOVE_TO) {
            Location target = moveTargets.get(instance.getId());
            if (target != null && target != previousMoveTarget) {
                pendingMoves.computeIfAbsent(instance.getId(), ignored -> new ArrayList<>())
                        .add(new PendingMove(target, currentTick + MOVE_TO_TIMEOUT_TICKS, next));
                return;
            }
        }
        long delayTicks = delayAfter(action);
        if (delayTicks <= 0L) {
            next.run();
        } else {
            Bukkit.getScheduler().runTaskLater(plugin, next, delayTicks);
        }
    }

    private void askQuestion(BehaviourEvent event, List<BehaviourAction> parent, int index, BehaviourAction action,
            NpcInstance instance, NpcDefinition definition, Entity actor, String eventDetail,
            java.util.function.BooleanSupplier alive, Runnable completion, boolean sceneRow) {
        Player player = questionPlayer(instance, actor);
        if (player == null) {
            executeSequence(event, action.question().cancelActions(), 0, instance, definition, actor, eventDetail,
                    alive, () -> executeSequence(event, parent, index + 1, instance, definition, actor, eventDetail,
                            alive, completion, sceneRow),
                    sceneRow);
            return;
        }
        questionService.enqueue(player, instance, definition.getDisplayName(), definition.getColor().textColor(),
                action.question(),
                (branch, done) -> executeSequence(event, branch, 0, instance, definition, player, eventDetail, alive,
                        () -> executeSequence(event, parent, index + 1, instance, definition, player, eventDetail,
                                alive, () -> {
                                    done.run();
                                    completion.run();
                                }, sceneRow),
                        sceneRow));
        // A duplicate intentionally stops only this repeated trigger. Its parent
        // continuation is not run, preventing idle loops from producing side effects.
    }

    private Player questionPlayer(NpcInstance instance, Entity actor) {
        Location location = instance.getLocation();
        if (location.getWorld() == null)
            return null;
        if (actor instanceof Player direct && direct.isOnline() && direct.getWorld() == location.getWorld()
                && direct.getLocation().distanceSquared(location) <= FOLLOW_ACQUIRE_RANGE_SQUARED) {
            return direct;
        }
        return nearestPlayer(instance).orElse(null);
    }

    private void startIdle(NpcInstance instance) {
        Object token = new Object();
        idleCycles.put(instance.getId(), token);
        runIdleCycle(instance, token);
    }

    private void runIdleCycle(NpcInstance instance, Object token) {
        java.util.function.BooleanSupplier currentCycle = () -> idleCycles.get(instance.getId()) == token;
        if (!currentCycle.getAsBoolean()) {
            return;
        }
        NpcDefinition definition = definitions.find(instance.getDefinitionKey()).orElse(null);
        if (definition == null) {
            idleCycles.remove(instance.getId(), token);
            return;
        }
        List<BehaviourAction> actions = instance.behaviourActions(definition, BehaviourEvent.IDLE);
        java.util.function.BooleanSupplier alive = yieldingToScenes(instance, currentCycle);
        if (isBooked(instance)) {
            // Another plugin borrowed the NPC; its idle routine waits.
            actions = List.of();
        } else if (sceneService != null && sceneService.isCast(instance)) {
            // While a scene owns the NPC only its scene idle reaction runs, and
            // only after the role finished its scene actions.
            SceneService.Reaction reaction = sceneService.reaction(instance, BehaviourEvent.IDLE);
            actions = reaction == null ? List.of() : reaction.actions();
            alive = reaction == null
                    ? currentCycle
                    : () -> currentCycle.getAsBoolean() && reaction.alive().getAsBoolean();
        }
        executeSequence(BehaviourEvent.IDLE, actions, 0, instance, definition, null, "The NPC has been idle.", alive,
                () -> {
                    if (currentCycle.getAsBoolean())
                        Bukkit.getScheduler().runTaskLater(plugin, () -> runIdleCycle(instance, token),
                                IDLE_REPEAT_TICKS);
                });
    }

    private long delayAfter(BehaviourAction action) {
        if (action.type() == BehaviourActionType.WAIT) {
            return secondsToTicks(action.value());
        }
        if (action.type() == BehaviourActionType.SEND_DIALOG || action.type() == BehaviourActionType.SHOW_HOLO_DIALOG) {
            return DialogService.lineDurationSeconds(action.value()) * 20L;
        }
        return switch (action.type()) {
            case SIT, STAND, SNEAK, SLEEP, SWIM, FALL_FLY -> POSE_SWITCH_TICKS;
            default -> 0L;
        };
    }

    static long secondsToTicks(String value) {
        try {
            double seconds = Double.parseDouble(value);
            if (!Double.isFinite(seconds) || seconds <= 0.0) {
                return 0L;
            }
            return Math.max(1L, Math.round(Math.min(seconds * 20.0, Long.MAX_VALUE / 2.0)));
        } catch (NullPointerException | NumberFormatException exception) {
            return 0L;
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onLeftClick(EntityDamageByEntityEvent event) {
        if (!(event.getDamager() instanceof Player player)) {
            return;
        }
        instances.findByEntityId(event.getEntity().getEntityId())
                .ifPresent(instance -> trigger(BehaviourEvent.LEFT_CLICK, instance, player));
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDamage(EntityDamageEvent event) {
        triggerNearbyAggression(event);
        NpcInstance instance = instances.findByEntityId(event.getEntity().getEntityId()).orElse(null);
        if (instance == null) {
            return;
        }
        // Hold Pose keeps a sitting, sleeping, or crouching NPC in its pose when hit.
        if (!definitions.find(instance.getDefinitionKey()).map(NpcDefinition::isHoldPose).orElse(false))
            instances.stand(instance);
        Entity actor = event instanceof EntityDamageByEntityEvent byEntity ? damageActor(byEntity.getDamager()) : null;
        LivingEntity npc = instances.findEntity(instance).orElse(null);
        String attackerName = actor == null
                ? null
                : instances.findByEntityId(actor.getEntityId())
                        .flatMap(attacker -> definitions.find(attacker.getDefinitionKey()))
                        .map(NpcDefinition::getDisplayName).orElse(actor.getName());
        String detail = "The NPC took " + String.format(java.util.Locale.ROOT, "%.1f", event.getFinalDamage())
                + " damage" + (attackerName == null ? "." : " from " + attackerName + ".")
                + (npc == null
                        ? ""
                        : " Current health: " + String.format(java.util.Locale.ROOT, "%.1f / %.1f",
                                Math.max(0, npc.getHealth() - event.getFinalDamage()), EntityHealth.maximum(npc))
                                + ".");
        trigger(BehaviourEvent.DAMAGE_TAKEN, instance, actor, detail);
        Bukkit.getScheduler().runTask(plugin, () -> checkLowHealth(instance, actor));
    }

    private void triggerNearbyAggression(EntityDamageEvent event) {
        if (!(event.getEntity() instanceof LivingEntity victim)
                || (event.getFinalDamage() <= 0.0 && !(event instanceof EntityDamageByEntityEvent))
                || instances.isNavigationEntity(victim)) {
            return;
        }
        Location location = victim.getLocation();
        Entity attacker = event instanceof EntityDamageByEntityEvent byEntity
                ? damageActor(byEntity.getDamager())
                : null;
        String detail = victim.getName() + " took "
                + String.format(java.util.Locale.ROOT, "%.1f", event.getFinalDamage()) + " damage"
                + (attacker == null ? "." : " from " + attacker.getName() + ".");
        for (NpcInstance observer : instances.findActive()) {
            Location observerLocation = instances.currentLocation(observer);
            if (observer.getEntityId() == victim.getEntityId() || observerLocation.getWorld() != location.getWorld()
                    || observerLocation.distanceSquared(location) > NEARBY_AGGRESSION_RANGE_SQUARED) {
                continue;
            }
            NpcDefinition definition = definitions.find(observer.getDefinitionKey()).orElse(null);
            if (definition != null && !observer.behaviourActions(definition, BehaviourEvent.NEARBY_AGGRESSION).isEmpty()
                    && (perceives(observer, victim) || attacker != null && perceives(observer, attacker))) {
                trigger(BehaviourEvent.NEARBY_AGGRESSION, observer, victim, detail);
            }
        }
    }

    private Entity damageActor(Entity damager) {
        if (damager instanceof Projectile projectile) {
            ProjectileSource shooter = projectile.getShooter();
            if (shooter instanceof Entity entity)
                return entity;
        }
        return damager;
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onDeath(EntityDeathEvent event) {
        NpcInstance deceasedNpc = instances.findByEntityId(event.getEntity().getEntityId()).orElse(null);
        if (deceasedNpc != null) {
            trigger(BehaviourEvent.DEATH, deceasedNpc, null);
            Bukkit.getScheduler().runTask(plugin, () -> forget(deceasedNpc));
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onHeal(EntityRegainHealthEvent event) {
        // Out-of-combat regeneration heals in small steady ticks, not a burst.
        if (event.getAmount() < HEAL_BURST_THRESHOLD
                || event.getRegainReason() == EntityRegainHealthEvent.RegainReason.REGEN) {
            return;
        }
        instances.findByEntityId(event.getEntity().getEntityId())
                .ifPresent(instance -> trigger(BehaviourEvent.HEAL, instance, null));
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPlayerChat(AsyncChatEvent event) {
        Player player = event.getPlayer();
        String message = PlainTextComponentSerializer.plainText().serialize(event.message());
        Location chatLocation = playerLocationSnapshots.get(player.getUniqueId());
        Bukkit.getScheduler().runTask(plugin, () -> handlePlayerChat(player, message,
                chatLocation == null ? player.getLocation().clone() : chatLocation));
    }

    /**
     * Hides a private AI conversation from the rest of the server: when every NPC
     * that would answer keeps private conversations and no other player is close
     * enough to hear the exchange, only the speaker (and the console) receives the
     * chat line.
     */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPrivateConversationChat(AsyncChatEvent event) {
        UUID speaker = event.getPlayer().getUniqueId();
        if (!privateChatPlayers.contains(speaker))
            return;
        event.viewers().removeIf(viewer -> viewer instanceof Player other && !other.getUniqueId().equals(speaker));
    }

    private void handlePlayerChat(Player player, String message, Location chatLocation) {
        if (isChatMuted(player))
            return;
        List<NpcInstance> aiGroup = aiChatResponders(instances.findActive(), chatLocation);
        if (aiControlService != null && !aiGroup.isEmpty()) {
            if (conversationService != null)
                conversationService.interrupt(aiGroup);
            aiControlService.invokeChat(message, aiGroup, player,
                    (instance, result) -> definitions.find(instance.getDefinitionKey())
                            .ifPresent(definition -> applyAiDecision(BehaviourEvent.PLAYER_CHAT, result, instance,
                                    definition, player, false, message)));
        }
    }

    public boolean isChatMuted(Player player) {
        return Byte.valueOf((byte) 1)
                .equals(player.getPersistentDataContainer().get(mutedChatKey, PersistentDataType.BYTE));
    }

    public void setChatMuted(Player player, boolean muted) {
        if (muted)
            player.getPersistentDataContainer().set(mutedChatKey, PersistentDataType.BYTE, (byte) 1);
        else
            player.getPersistentDataContainer().remove(mutedChatKey);
    }

    /** AI NPCs that would answer chat sent from this location, closest first. */
    private List<NpcInstance> aiChatResponders(Collection<NpcInstance> candidates, Location chatLocation) {
        if (aiControlService == null)
            return List.of();
        List<NpcInstance> responders = new ArrayList<>();
        for (NpcInstance instance : nearbyChatInstances(candidates, chatLocation)) {
            NpcDefinition definition = definitions.find(instance.getDefinitionKey()).orElse(null);
            if (definition != null && definition.getAiControlSettings().enabled()
                    && definition.getAiControlSettings().respondToChat()) {
                responders.add(instance);
            }
        }
        return responders;
    }

    private void tickPrivateChatPlayers() {
        if (aiControlService == null) {
            privateChatPlayers = Set.of();
            return;
        }
        Collection<NpcInstance> active = instances.findActive();
        Map<UUID, Location> playerLocations = new HashMap<>();
        for (Player player : Bukkit.getOnlinePlayers())
            playerLocations.put(player.getUniqueId(), player.getLocation());
        Set<UUID> eligible = new HashSet<>();
        for (Player player : Bukkit.getOnlinePlayers()) {
            if (isChatMuted(player))
                continue;
            Location location = playerLocations.get(player.getUniqueId());
            List<NpcInstance> responders = aiChatResponders(active, location);
            if (responders.isEmpty()
                    || responders.stream().anyMatch(instance -> definitions.find(instance.getDefinitionKey())
                            .map(definition -> definition.getAiControlSettings().sharedConversation()).orElse(true)))
                continue;
            List<Location> others = playerLocations.entrySet().stream()
                    .filter(entry -> !entry.getKey().equals(player.getUniqueId())).map(Map.Entry::getValue).toList();
            List<Location> npcLocations = responders.stream().map(NpcInstance::getLocation).toList();
            if (!conversationOverheard(location, npcLocations, others))
                eligible.add(player.getUniqueId());
        }
        privateChatPlayers = Set.copyOf(eligible);
    }

    /**
     * Whether another player could follow a conversation: they are within dialog
     * range of the speaker, or of an NPC that would answer aloud.
     */
    static boolean conversationOverheard(Location speaker, Collection<Location> npcLocations,
            Collection<Location> otherPlayers) {
        for (Location other : otherPlayers) {
            if (withinDialogRange(other, speaker))
                return true;
            for (Location npc : npcLocations) {
                if (withinDialogRange(other, npc))
                    return true;
            }
        }
        return false;
    }

    private static boolean withinDialogRange(Location one, Location two) {
        return one.getWorld() == two.getWorld() && coordinateDistanceSquared(one, two) <= DIALOG_RANGE_SQUARED;
    }

    static List<NpcInstance> nearbyChatInstances(Collection<NpcInstance> candidates, Location chatLocation) {
        return candidates.stream()
                .filter(instance -> instance.getLocation().getWorld() == chatLocation.getWorld()
                        && coordinateDistanceSquared(instance.getLocation(), chatLocation) <= CHAT_RANGE_SQUARED)
                .sorted(java.util.Comparator
                        .comparingDouble(instance -> coordinateDistanceSquared(instance.getLocation(), chatLocation)))
                .toList();
    }

    private static double coordinateDistanceSquared(Location one, Location two) {
        double x = one.getX() - two.getX();
        double y = one.getY() - two.getY();
        double z = one.getZ() - two.getZ();
        return x * x + y * y + z * z;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPlayerMove(PlayerMoveEvent event) {
        playerLocationSnapshots.put(event.getPlayer().getUniqueId(), event.getTo().clone());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerJoin(PlayerJoinEvent event) {
        playerLocationSnapshots.put(event.getPlayer().getUniqueId(), event.getPlayer().getLocation().clone());
        if (aiControlService != null)
            aiControlService.deliverPendingMemoryNotices(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerQuit(PlayerQuitEvent event) {
        playerLocationSnapshots.remove(event.getPlayer().getUniqueId());
    }

    private void checkLowHealth(NpcInstance instance, Entity actor) {
        LivingEntity entity = instances.findEntity(instance).orElse(null);
        NpcDefinition definition = definitions.find(instance.getDefinitionKey()).orElse(null);
        if (entity == null || definition == null || entity.isDead() || definition.getCombatProfile().invulnerable()) {
            return;
        }
        boolean low = entity.getHealth() <= definition.getCombatProfile().maxHealth() * 0.25;
        if (low && lowHealthTriggered.add(instance.getId())) {
            trigger(BehaviourEvent.LOW_HEALTH, instance, actor);
        } else if (!low) {
            lowHealthTriggered.remove(instance.getId());
        }
    }

    private void execute(BehaviourEvent event, BehaviourAction action, NpcInstance instance, NpcDefinition definition,
            Entity actor, String eventDetail) {
        switch (action.type()) {
            case SEND_DIALOG -> {
                sendDialog(event, instance, definition, action.value(), actor);
                npcSpoke(instance, definition, action.value(), true);
            }
            // Holo Dialog is often repeating flavour text, so NPCs do not answer it.
            case SHOW_HOLO_DIALOG -> dialogService.showHologram(instance, definition, action.value());
            case ASK_QUESTION -> {
                /* Asynchronous and handled by executeSequence. */ }
            case SET_ROUTE -> {
                if (action.value() != null) {
                    try {
                        routeOverrides.put(instance.getId(), dev.blockfolk.model.NpcRoute.normalizeKey(action.value()));
                    } catch (IllegalArgumentException exception) {
                        break;
                    }
                    routePaused.remove(instance.getId());
                    routeStartRequests.add(instance.getId());
                    instances.stopNavigating(instance);
                }
            }
            case RUN_CONSOLE_COMMAND -> {
                if (action.value() != null) {
                    Bukkit.dispatchCommand(Bukkit.getConsoleSender(),
                            placeholders(action.value(), instance, definition, actor));
                }
            }
            case START_COMBAT -> {
                if (combatService != null) {
                    Entity target = combatTarget(instance, action.value(), actor);
                    if (target != null)
                        combatService.startCombat(instance, target);
                }
            }
            case USE_ABILITY -> {
                if (combatService != null)
                    combatService.useAbility(instance, action.value(), actor);
            }
            case CHANGE_FIGHT_OPTIONS -> {
                if (combatService != null) {
                    combatService.changeFightOptions(instance, FightOptions.fromStored(action.value()));
                }
            }
            case START_NAVIGATION -> {
                routePaused.remove(instance.getId());
                // Restarts a finished Once / There and back walk.
                routeStartRequests.add(instance.getId());
                // Clear the old native path. The route worker will select the
                // nearest logical waypoint and create a fresh path next tick.
                instances.stopNavigating(instance);
            }
            case STOP_NAVIGATION -> {
                routePaused.add(instance.getId());
                instances.stopNavigating(instance);
            }
            case GO_BACK -> routeReverseRequests.add(instance.getId());
            case SET_WALK_SPEED -> speedOverrides.put(instance.getId(), WalkingSpeed.fromStored(action.value()));
            case MOVE_TO -> resolveActionLocation(action.value()).map(ActionLocation::toLocation)
                    .filter(java.util.Objects::nonNull).ifPresent(target -> {
                        stopFollowing(instance);
                        moveTargets.put(instance.getId(), target);
                        instances.stand(instance);
                        instances.stopNavigating(instance);
                    });
            case TELEPORT_TO -> resolveActionLocation(action.value()).map(ActionLocation::toLocation)
                    .filter(java.util.Objects::nonNull).ifPresent(target -> {
                        stopFollowing(instance);
                        moveTargets.remove(instance.getId());
                        instances.stand(instance);
                        Location from = instances.currentLocation(instance);
                        if (instances.move(instance, target)) {
                            TeleportParticles.play(from);
                            TeleportParticles.play(target);
                        }
                    });
            // WAIT is handled by executeSequence: it only delays the next action.
            case WAIT -> {
            }
            case AI_TRIGGER -> invokeAi(event, eventDetail, action.value(), instance, definition, actor);
            case INTERACT -> interactWithNearbySwitches(instance);
            case TAKE_ITEM -> takeNearbyItem(instance, actor);
            case SHOW_INVENTORY -> showInventory(instance, actor);
            case OPEN_SHOP -> {
                if (shopService != null && actor instanceof Player player)
                    shopService.open(player, action.value());
            }
            // Played by executeSequence, which waits for the hand-over.
            case GIVE_ITEM -> {
            }
            case HARVEST -> harvestNearby(instance);
            case START_SCENE -> {
                if (sceneService != null)
                    sceneService.startFromAction(action.value(),
                            actor != null ? actor : instances.findEntity(instance).orElse(null));
            }
            case STOP_SCENE -> {
                if (sceneService != null)
                    sceneService.stopFromAction(action.value());
            }
            case NEXT_BEAT -> {
                if (sceneService != null)
                    sceneService.nextBeat(instance);
            }
            case PLAYER_TASK -> {
                /* Asynchronous and handled by executeSequence. */ }
            case SIT -> instances.sit(instance);
            case SLEEP -> instances.pose(instance, Pose.SLEEPING);
            case SWIM -> instances.pose(instance, Pose.SWIMMING);
            case FALL_FLY -> instances.pose(instance, Pose.FALL_FLYING);
            case STAND -> instances.stand(instance);
            case SNEAK -> instances.pose(instance, Pose.SNEAKING);
            // Played by executeSequence, which waits for them to finish.
            case WAVE, JUMP -> playAnimation(action.type(), instance);
            case FOLLOW -> startFollowing(instance);
            case UNFOLLOW -> stopFollowing(instance);
        }
    }

    /** @return the ticks the animation plays, 0 when it was not played */
    private int playAnimation(BehaviourActionType type, NpcInstance instance) {
        if (type == BehaviourActionType.WAVE)
            return instances.wave(instance);
        instances.stand(instance);
        return instances.jump(instance);
    }

    /**
     * @param chatMessage
     *            the player's message for a chat reply, otherwise null
     */
    private void applyAiDecision(BehaviourEvent event, AiDecisionResult result, NpcInstance instance,
            NpcDefinition definition, Entity actor, boolean rememberOwnSpeech, String chatMessage) {
        for (AiDecision.Action action : result.decision().actions()) {
            Entity target = resolveAiTarget(action.target(), result.targets());
            switch (action.type()) {
                case SAY -> {
                    sendDialog(event, instance, definition, action.text(), actor);
                    if (rememberOwnSpeech) {
                        if (actor instanceof Player player)
                            aiControlService.rememberNpcSpeech(instance, definition, player, action.text());
                        else
                            // No player conversation holds this line, so keep it as an event.
                            aiControlService.noteAction(instance, "You said: \"" + action.text() + "\"");
                    }
                    // Nearby NPCs hear it too and may chime in, also on a reply to a player.
                    if (event == BehaviourEvent.PLAYER_CHAT && conversationService != null)
                        conversationService.npcAnsweredPlayer(instance, definition, action.text(),
                                actor instanceof Player player ? player : null, chatMessage);
                    else
                        npcSpoke(instance, definition, action.text(), false);
                }
                case PLAY_ANIMATION -> playAiAnimation(instance, action.animation());
                case START_COMBAT -> {
                    if (combatService != null) {
                        Entity selected = action.target() == null
                                ? resolveAiTarget("nearest_attackable", result.targets())
                                : target;
                        if (combatService.startDirectedCombat(instance, selected)) {
                            aiControlService.noteAction(instance, "You attacked " + nameOf(selected) + ".");
                        } else {
                            String requested = action.target() == null ? "nearest_attackable" : action.target();
                            plugin.getLogger().warning("AI START_COMBAT for " + definition.getKey()
                                    + " could not engage " + requested
                                    + ". The target must still be a living, attackable entity, and the NPC must have "
                                    + "maximum health above zero.");
                            aiControlService.noteOutcome(instance, "start_combat " + requested
                                    + " failed: that target is gone or cannot be attacked.");
                        }
                    }
                }
                case STOP_COMBAT -> {
                    if (combatService != null)
                        combatService.exitCombat(instance);
                }
                case FLEE_FROM -> {
                    if (target == null)
                        aiControlService.noteOutcome(instance,
                                "flee_from " + action.target() + " failed: that entity is no longer present.");
                    else if (fleeFrom(instance, target))
                        aiControlService.noteAction(instance, "You ran away from " + nameOf(target) + ".");
                }
                case FOLLOW -> {
                    if (target instanceof Player player) {
                        leaveVehicleToWalk(instance);
                        startFollowing(instance, player);
                        aiControlService.noteAction(instance, "You started following " + nameOf(player) + ".");
                    } else
                        aiControlService.noteOutcome(instance,
                                "follow " + action.target() + " failed: only players can be followed.");
                }
                case UNFOLLOW -> {
                    if (following.containsKey(instance.getId()))
                        aiControlService.noteAction(instance, "You stopped following.");
                    stopFollowing(instance);
                }
                case INTERACT ->
                    startAiInteraction(instance, action.target(), action.item(), action.amount(), result.targets());
                case MOVE_TO ->
                    resolveAiMoveTarget(action.target(), result.targets()).ifPresentOrElse(targetLocation -> {
                        leaveVehicleToWalk(instance);
                        stopFollowing(instance);
                        moveTargets.put(instance.getId(), targetLocation);
                        aiMoveTargets.put(instance.getId(), targetLocation);
                        instances.stand(instance);
                        instances.stopNavigating(instance);
                        aiControlService.noteAction(instance,
                                "You set off towards " + moveTargetName(action.target(), result.targets()) + ".");
                    }, () -> aiControlService.noteOutcome(instance,
                            "move_to " + action.target() + " failed: that target is no longer present."));
                case HARVEST -> aiHarvest(instance, action.target());
                case RETURN_HOME -> {
                    leaveVehicleToWalk(instance);
                    stopFollowing(instance);
                    moveTargets.put(instance.getId(), instance.getSpawnLocation());
                    instances.stopNavigating(instance);
                    aiControlService.noteAction(instance, "You headed back home.");
                }
                case START_ROUTE -> {
                    String chosen = action.target();
                    if (chosen != null) {
                        String key;
                        try {
                            key = dev.blockfolk.model.NpcRoute.normalizeKey(chosen);
                        } catch (IllegalArgumentException exception) {
                            key = null;
                        }
                        if (key == null || !aiControlService.isAssignedRoute(definition, key)) {
                            aiControlService.noteOutcome(instance,
                                    "start_route " + chosen + " failed: that is not one of your assigned routes.");
                            break;
                        }
                        leaveVehicleToWalk(instance);
                        routeOverrides.put(instance.getId(), key);
                        routePaused.remove(instance.getId());
                        // Sets off from a pausing waypoint it stands on, like Resume Route.
                        routeStartRequests.add(instance.getId());
                        instances.stopNavigating(instance);
                        aiControlService.noteAction(instance, "You started walking your route " + key + ".");
                        break;
                    }
                    if (currentRouteKey(instance, definition) == null) {
                        aiControlService.noteOutcome(instance,
                                "start_route failed: you have no current route; name one of your assigned routes.");
                        break;
                    }
                    leaveVehicleToWalk(instance);
                    routePaused.remove(instance.getId());
                    // Sets off from a pausing waypoint it stands on, like Resume Route.
                    routeStartRequests.add(instance.getId());
                    instances.stopNavigating(instance);
                    aiControlService.noteAction(instance, "You started walking your route.");
                }
                case PAUSE_ROUTE -> {
                    routePaused.add(instance.getId());
                    instances.stopNavigating(instance);
                    aiControlService.noteAction(instance, "You paused your route.");
                }
                case REMEMBER_FACT -> aiControlService.rememberFact(definition, action.text());
                case REMEMBER_LOCATION -> {
                    aiControlService.rememberLocation(instance, definition, action.locationName());
                    if (action.locationName() != null && !action.locationName().isBlank())
                        aiControlService.noteAction(instance,
                                "You memorised this spot as \"" + action.locationName().trim() + "\".");
                }
                case DROP_ITEM -> dropAiInventoryItem(instance, action.target());
                case ENTER_VEHICLE -> enterAiVehicle(instance, action.target(), target);
                case EXIT_VEHICLE -> {
                    if (vehicleService == null || !vehicleService.exit(instance))
                        aiControlService.noteOutcome(instance,
                                "exit_vehicle failed: the NPC is not riding a minecart or boat.");
                    else
                        aiControlService.noteAction(instance, "You got out of your vehicle.");
                }
                case DO_NOTHING -> {
                }
            }
        }
    }

    private void invokeAi(BehaviourEvent event, String eventDetail, String guidance, NpcInstance instance,
            NpcDefinition definition, Entity actor) {
        if (aiControlService != null)
            aiControlService.invoke(event, eventDetail, guidance, instance, definition, actor,
                    result -> applyAiDecision(event, result, instance, definition, actor, true, null));
    }

    /**
     * An AI order to walk somewhere outranks a ride: the NPC gets out of its
     * minecart or boat first, even without the Enter/Exit Vehicle capability.
     */
    private void leaveVehicleToWalk(NpcInstance instance) {
        if (vehicleService != null)
            vehicleService.exit(instance);
    }

    private void enterAiVehicle(NpcInstance instance, String alias, Entity vehicle) {
        if (vehicleService == null)
            return;
        NpcVehicleService.RequestResult result = vehicleService.requestBoard(instance, vehicle);
        switch (result) {
            case BOARDED -> {
                stopFollowing(instance);
                aiControlService.noteAction(instance, "You got into " + nameOf(vehicle) + ".");
            }
            case WALKING -> {
                aiControlService.noteAction(instance, "You walked over to board " + nameOf(vehicle) + ".");
                stopFollowing(instance);
                aiInteractions.remove(instance.getId());
                moveTargets.put(instance.getId(), vehicle.getLocation());
                aiMoveTargets.put(instance.getId(), vehicle.getLocation());
                instances.stand(instance);
                instances.stopNavigating(instance);
            }
            case ALREADY_RIDING -> aiControlService.noteOutcome(instance,
                    "enter_vehicle " + alias + " failed: the NPC is already riding; call exit_vehicle first.");
            case GONE -> aiControlService.noteOutcome(instance,
                    "enter_vehicle " + alias + " failed: that vehicle is no longer present.");
            case REFUSED -> aiControlService.noteOutcome(instance,
                    "enter_vehicle " + alias + " failed: the vehicle has no free seat.");
        }
    }

    private Entity resolveAiTarget(String alias, AiTargetSnapshot targets) {
        if (alias == null || targets == null)
            return null;
        Entity entity = targets.entityId(alias).map(Bukkit::getEntity).orElse(null);
        if (entity != null && entity.isValid())
            return entity;
        return targets.npcInstanceId(alias).flatMap(instances::findById).flatMap(instances::findEntity)
                .filter(Entity::isValid).orElse(null);
    }

    private java.util.Optional<Location> resolveAiMoveTarget(String alias, AiTargetSnapshot targets) {
        if (alias == null || targets == null)
            return java.util.Optional.empty();
        Entity standardTarget = resolveAiTarget(alias, targets);
        if (standardTarget != null && standardTarget.isValid()) {
            return java.util.Optional.of(standardTarget.getLocation());
        }
        return targets.location(alias);
    }

    private static int targetIndex(String alias) {
        int separator = alias.lastIndexOf('_');
        if (separator < 0)
            return -1;
        try {
            return Integer.parseInt(alias.substring(separator + 1)) - 1;
        } catch (NumberFormatException ignored) {
            return -1;
        }
    }

    private void dropAiInventoryItem(NpcInstance instance, String target) {
        if (target == null || !target.startsWith("inventory_slot_"))
            return;
        int slot = targetIndex(target);
        ItemStack[] contents = instance.getInventoryContents();
        if (slot < 0 || slot >= contents.length)
            return;
        ItemStack item = contents[slot];
        Location center = instance.getLocation();
        if (item == null || item.getType().isAir() || center.getWorld() == null)
            return;
        contents[slot] = null;
        dropItemForNpc(instance, item);
        updateInventory(instance, contents, null, InventoryChange.Cause.DROPPED, null);
    }

    private void playAiAnimation(NpcInstance instance, String animation) {
        if (animation == null)
            return;
        switch (animation) {
            case "wave" -> instances.wave(instance);
            case "jump" -> instances.jump(instance);
            case "sneak" -> instances.pose(instance, Pose.SNEAKING);
            case "stand" -> instances.stand(instance);
            default -> {
            }
        }
    }

    private boolean fleeFrom(NpcInstance instance, Entity target) {
        if (target == null || target.getWorld() != instance.getLocation().getWorld())
            return false;
        leaveVehicleToWalk(instance);
        Location origin = instance.getLocation();
        Vector away = origin.toVector().subtract(target.getLocation().toVector()).setY(0);
        if (away.lengthSquared() < 0.01)
            away = new Vector(1, 0, 0);
        Location destination = origin.clone().add(away.normalize().multiply(10));
        stopFollowing(instance);
        moveTargets.put(instance.getId(), destination);
        instances.stopNavigating(instance);
        return true;
    }

    private String nameOf(Entity entity) {
        String name = EntityNames.describe(entity, instances, definitions);
        return name == null ? "your target" : name;
    }

    /**
     * Names a move target: an entity by name, anything else by the alias the model
     * used.
     */
    private String moveTargetName(String alias, AiTargetSnapshot targets) {
        Entity entity = resolveAiTarget(alias, targets);
        if (entity != null)
            return nameOf(entity);
        return alias == null ? "a destination" : alias.replace('_', ' ');
    }

    private void tickBehaviour() {
        currentTick++;
        if (++proximityTick >= 10) {
            proximityTick = 0;
            tickTimeEvents();
            tickProximity();
        }
        if (++playerLookTick >= PLAYER_LOOK_INTERVAL_TICKS) {
            playerLookTick = 0;
            tickPlayerLook();
            tickPrivateChatPlayers();
        }
        if (++itemPickupTick >= ITEM_PICKUP_INTERVAL_TICKS) {
            itemPickupTick = 0;
            tickItemPickup();
        }
        if (++entityNearbyTick >= 20) {
            entityNearbyTick = 0;
            tickEntityNearby();
            tickNpcNearby();
        }
        List<NpcInstance> active = List.copyOf(instances.findActive());
        for (NpcInstance instance : active) {
            // Riders can interact within reach, but walking goals wait until the ride ends.
            if (!tickAiInteraction(instance) && !instances.isRiding(instance)) {
                tickMoveTo(instance);
                tickFollow(instance);
            }
            tickPendingMoves(instance);
        }
        tickBookings();
        tickSceneReturns();
        if (currentTick % 20L == 0L) {
            cleanRuntimeState(active);
            resumeIdle(active);
        }
    }

    /** Drops what NPCs that are no longer loaded were doing. */
    void cleanRuntimeState(Collection<NpcInstance> loaded) {
        Set<UUID> active = new HashSet<>();
        loaded.forEach(instance -> active.add(instance.getId()));
        // Unloading does not resume a paused route: only Resume Route, Set Route, or
        // a respawn does.
        routePaused.removeIf(id -> !active.contains(id) && !isAlive(id));
        // A Move To whose NPC unloaded on the way is kept, so the actions after it
        // still run once the NPC is back (it walks on, or times out right away).
        // Dropping it would leave a spawn routine, and the On Loop routine that
        // starts after it, waiting forever.
        pendingMoves.keySet().removeIf(id -> !active.contains(id) && !isAlive(id));
        moveTargets.keySet().removeIf(id -> !active.contains(id) && !pendingMoves.containsKey(id));
        aiMoveTargets.keySet().retainAll(moveTargets.keySet());
        following.keySet().retainAll(active);
        waypointActionSequences.keySet().retainAll(active);
        aiInteractions.keySet().retainAll(active);
        aiInteractionQueues.keySet().retainAll(active);
        itemPickupLockedUntilTick.entrySet()
                .removeIf(entry -> !active.contains(entry.getKey()) || entry.getValue() <= currentTick);
        // Ends their On Loop routines too; resumeIdle starts them again.
        idleCycles.keySet().retainAll(active);
        observedEntities.keySet().retainAll(active);
        entityNearbyCooldownUntilTick.keySet().retainAll(active);
        observedNpcs.keySet().retainAll(active);
        npcNearbyCooldownUntilTick.keySet().retainAll(active);
    }

    /** Whether the NPC exists and is not waiting to respawn, loaded or not. */
    private boolean isAlive(UUID instanceId) {
        return instances.findById(instanceId).filter(instance -> !instance.isAwaitingRespawn()).isPresent();
    }

    /**
     * Restarts the On Loop routine of NPCs whose chunk was unloaded for a while.
     * Their mannequin comes back without a spawn, which is what starts it otherwise.
     */
    void resumeIdle(Collection<NpcInstance> loaded) {
        for (NpcInstance instance : loaded) {
            UUID id = instance.getId();
            // Entity id 0: not spawned yet since the server started. A spawn routine
            // still under way starts the loop itself when it ends.
            if (instance.getEntityId() != 0 && !idleCycles.containsKey(id) && !spawnSequences.containsKey(id)
                    && definitions.find(instance.getDefinitionKey()).isPresent())
                startIdle(instance);
        }
    }

    private void tickEntityNearby() {
        Set<Integer> npcEntityIds = instances.findActive().stream().map(NpcInstance::getEntityId)
                .collect(java.util.stream.Collectors.toSet());
        for (NpcInstance instance : instances.findActive()) {
            NpcDefinition definition = definitions.find(instance.getDefinitionKey()).orElse(null);
            if (definition == null || instance.behaviourActions(definition, BehaviourEvent.ENTITY_NEARBY).isEmpty())
                continue;
            Location center = instance.getLocation();
            if (center.getWorld() == null)
                continue;
            List<Entity> nearby = center.getWorld().getNearbyEntities(center, 8, 8, 8).stream()
                    .filter(entity -> entity instanceof LivingEntity && !(entity instanceof Player))
                    .filter(entity -> !npcEntityIds.contains(entity.getEntityId()))
                    .filter(entity -> !instances.isNavigationEntity(entity))
                    // Entities behind walls or on another floor are not noticed until seen.
                    .filter(entity -> perceives(instance, entity))
                    .sorted(Comparator.comparingDouble(entity -> entity.getLocation().distanceSquared(center)))
                    .toList();
            Set<UUID> current = nearby.stream().map(Entity::getUniqueId).collect(java.util.stream.Collectors.toSet());
            Set<UUID> previous = observedEntities.put(instance.getId(), current);
            if (previous == null)
                previous = Set.of();
            if (currentTick < entityNearbyCooldownUntilTick.getOrDefault(instance.getId(), 0L))
                continue;
            Set<UUID> old = previous;
            nearby.stream().filter(entity -> !old.contains(entity.getUniqueId())).findFirst().ifPresent(entity -> {
                entityNearbyCooldownUntilTick.put(instance.getId(), currentTick + 20L * 20L);
                trigger(BehaviourEvent.ENTITY_NEARBY, instance, entity,
                        "A " + entity.getType().name().toLowerCase(java.util.Locale.ROOT).replace('_', ' ')
                                + " entered the observation radius. Distance: "
                                + Math.round(entity.getLocation().distance(center)) + " blocks.");
            });
        }
    }

    /**
     * Fires On Nearby NPC when another Blockfolk NPC comes close. Runs only while a
     * player is nearby; without one the observation resets, so NPCs standing
     * together greet each other once a player arrives.
     */
    private void tickNpcNearby() {
        if (conversationService == null)
            return;
        List<NpcInstance> active = List.copyOf(instances.findActive());
        double range = conversationService.encounterRange();
        for (NpcInstance instance : active) {
            NpcDefinition definition = definitions.find(instance.getDefinitionKey()).orElse(null);
            if (definition == null || instance.behaviourActions(definition, BehaviourEvent.NPC_NEARBY).isEmpty()
                    && (sceneService == null || sceneService.reaction(instance, BehaviourEvent.NPC_NEARBY) == null))
                continue;
            Location center = instances.currentLocation(instance);
            if (center.getWorld() == null || !conversationService.playerNearby(center)) {
                observedNpcs.remove(instance.getId());
                continue;
            }
            List<NpcInstance> nearby = active.stream().filter(other -> !other.getId().equals(instance.getId()))
                    .filter(other -> {
                        Location location = instances.currentLocation(other);
                        return location.getWorld() == center.getWorld()
                                && location.distanceSquared(center) <= range * range;
                    })
                    // An NPC behind a wall or on another floor is not noticed until seen.
                    .filter(other -> perception == null || perception.perceives(instance, other))
                    .sorted(Comparator
                            .comparingDouble(other -> instances.currentLocation(other).distanceSquared(center)))
                    .toList();
            Set<UUID> current = nearby.stream().map(NpcInstance::getId).collect(java.util.stream.Collectors.toSet());
            Set<UUID> previous = observedNpcs.put(instance.getId(), current);
            if (previous == null)
                previous = Set.of();
            if (currentTick < npcNearbyCooldownUntilTick.getOrDefault(instance.getId(), 0L))
                continue;
            for (NpcInstance other : nearby) {
                if (previous.contains(other.getId()) || !conversationService.claimEncounter(instance, other))
                    continue;
                Entity entity = instances.findEntity(other).orElse(null);
                if (entity == null)
                    continue;
                String name = definitions.find(other.getDefinitionKey()).map(NpcDefinition::getDisplayName)
                        .map(dev.blockfolk.ai.NpcResponseIds::plainName).orElse(other.getDefinitionKey());
                npcNearbyCooldownUntilTick.put(instance.getId(), currentTick + 20L * 20L);
                trigger(BehaviourEvent.NPC_NEARBY, instance, entity, "The NPC " + name + " came within "
                        + Math.round(instances.currentLocation(other).distance(center)) + " blocks.");
                break;
            }
        }
    }

    private void tickTimeEvents() {
        Set<UUID> activeWorlds = new HashSet<>();
        for (World world : Bukkit.getWorlds()) {
            UUID worldId = world.getUID();
            activeWorlds.add(worldId);
            long current = Math.floorMod(world.getTime(), DayPeriod.TICKS_PER_DAY);
            Long previous = lastWorldTimes.put(worldId, current);
            if (previous == null || previous == current) {
                continue;
            }
            long elapsed = Math.floorMod(current - previous, DayPeriod.TICKS_PER_DAY);
            // More than half a day backwards is most likely an administrative time change.
            if (elapsed == 0L || elapsed > 12000L) {
                continue;
            }
            for (DayPeriod period : DayPeriod.values()) {
                if (crossedTime(previous, elapsed, period.startTick())) {
                    triggerTimeEvent(world, period.event());
                }
            }
        }
        lastWorldTimes.keySet().retainAll(activeWorlds);
    }

    private boolean crossedTime(long previous, long elapsed, long threshold) {
        long distance = Math.floorMod(threshold - previous, DayPeriod.TICKS_PER_DAY);
        return distance > 0L && distance <= elapsed;
    }

    private void triggerTimeEvent(World world, BehaviourEvent event) {
        for (NpcInstance instance : List.copyOf(instances.findActive())) {
            if (instance.getLocation().getWorld() == world) {
                trigger(event, instance, null);
            }
        }
    }

    private void tickMoveTo(NpcInstance instance) {
        Location target = moveTargets.get(instance.getId());
        // A scene's Move To walks even if the NPC's route was paused (for example
        // by a waypoint's Pause Route) when the scene took it over; the pause
        // is kept for the route itself, which resumes after the scene.
        boolean paused = isInScene(instance) || isBooked(instance)
                ? isExternalNavigationPaused(instance)
                : isNavigationPaused(instance);
        if (target == null || paused || combatService != null && combatService.isEngaged(instance)) {
            return;
        }
        Location current = instance.getLocation();
        if (current.getWorld() == null || target.getWorld() == null || current.getWorld() != target.getWorld()) {
            moveTargets.remove(instance.getId());
            instances.stopNavigating(instance);
            return;
        }
        NpcDefinition definition = definitions.find(instance.getDefinitionKey()).orElse(null);
        if (definition == null) {
            moveTargets.remove(instance.getId());
            return;
        }
        WalkingSpeed speed = walkingSpeedFor(instance, definition);
        NativeNpcNavigationService.NavigationStatus status = instances.navigate(instance, target, speed);
        if (status == NativeNpcNavigationService.NavigationStatus.ARRIVED
                || status == NativeNpcNavigationService.NavigationStatus.STALLED) {
            if (status == NativeNpcNavigationService.NavigationStatus.ARRIVED) {
                for (PendingMove pending : pendingMoves.getOrDefault(instance.getId(), List.of())) {
                    if (pending.target == target)
                        pending.arrive();
                }
            } else if (aiControlService != null && aiMoveTargets.get(instance.getId()) == target) {
                aiControlService.noteOutcome(instance,
                        "Walking to the destination at " + target.getBlockX() + "," + target.getBlockY() + ","
                                + target.getBlockZ() + " stalled: no walkable path was found, so the NPC stopped.");
            }
            aiMoveTargets.remove(instance.getId());
            moveTargets.remove(instance.getId());
            instances.stopNavigating(instance);
        }
    }

    private void tickPendingMoves(NpcInstance instance) {
        List<PendingMove> moves = pendingMoves.get(instance.getId());
        if (moves == null)
            return;
        List<PendingMove> ready = moves.stream().filter(move -> move.isReady(currentTick)).toList();
        moves.removeAll(ready);
        if (moves.isEmpty())
            pendingMoves.remove(instance.getId());
        for (PendingMove move : ready) {
            if (!move.arrived && moveTargets.get(instance.getId()) == move.target) {
                moveTargets.remove(instance.getId());
                instances.stopNavigating(instance);
            }
            move.continuation.run();
        }
    }

    static final class PendingMove {
        private final Location target;
        private final long deadlineTick;
        private final Runnable continuation;
        private boolean arrived;

        PendingMove(Location target, long deadlineTick, Runnable continuation) {
            this.target = target;
            this.deadlineTick = deadlineTick;
            this.continuation = continuation;
        }

        void arrive() {
            arrived = true;
        }

        boolean isReady(long tick) {
            return arrived || tick >= deadlineTick;
        }
    }

    private void startFollowing(NpcInstance instance) {
        startFollowing(instance, nearestPlayer(instance).orElse(null));
    }

    private void startFollowing(NpcInstance instance, Player player) {
        FollowState state = following.computeIfAbsent(instance.getId(), ignored -> new FollowState());
        updateFollowTarget(instance, state, player);
        state.navigationTarget = null;
        state.repathTicks = 0;
        state.moving = false;
        instances.stand(instance);
        instances.stopNavigating(instance);
    }

    private void stopFollowing(NpcInstance instance) {
        FollowState state = following.remove(instance.getId());
        if (state != null) {
            notifyFollowChange(instance, onlinePlayer(state.playerId), false);
            instances.stopNavigating(instance);
        }
    }

    private void updateFollowTarget(NpcInstance instance, FollowState state, Player player) {
        UUID playerId = player == null ? null : player.getUniqueId();
        if (java.util.Objects.equals(state.playerId, playerId))
            return;
        notifyFollowChange(instance, onlinePlayer(state.playerId), false);
        state.playerId = playerId;
        notifyFollowChange(instance, player, true);
    }

    private Player onlinePlayer(UUID playerId) {
        return playerId == null ? null : Bukkit.getPlayer(playerId);
    }

    private void notifyFollowChange(NpcInstance instance, Player player, boolean started) {
        if (player == null)
            return;
        definitions.find(instance.getDefinitionKey()).ifPresent(definition -> player.sendMessage(Component
                .text(definition.getDisplayName()
                        + (started ? " is now following you..." : " is no longer following you.."), NamedTextColor.GRAY)
                .decorate(TextDecoration.ITALIC)));
    }

    private void tickFollow(NpcInstance instance) {
        FollowState state = following.get(instance.getId());
        // Stopping a route must not prevent a later FOLLOW action from moving.
        // External pauses still suspend all movement.
        if (state == null || externallyPaused.contains(instance.getId())
                || combatService != null && combatService.isEngaged(instance)) {
            return;
        }
        Player player = state.playerId == null ? null : Bukkit.getPlayer(state.playerId);
        if (!isFollowTarget(instance, player)) {
            player = nearestPlayer(instance).orElse(null);
            updateFollowTarget(instance, state, player);
            state.navigationTarget = null;
        }
        if (player == null) {
            if (state.moving) {
                instances.stopNavigating(instance);
                state.moving = false;
            }
            return;
        }
        double distanceSquared = instance.getLocation().distanceSquared(player.getLocation());
        if (distanceSquared <= FOLLOW_STOP_RANGE_SQUARED) {
            if (state.moving) {
                instances.stopNavigating(instance);
                state.moving = false;
            }
            state.navigationTarget = null;
            return;
        }
        if (!state.moving && distanceSquared < FOLLOW_RESUME_RANGE_SQUARED) {
            return;
        }
        state.moving = true;
        if (state.navigationTarget == null || state.repathTicks-- <= 0) {
            state.navigationTarget = player.getLocation();
            state.repathTicks = FOLLOW_REPATH_TICKS;
        }
        WalkingSpeed speed = distanceSquared >= FOLLOW_CATCH_UP_RANGE_SQUARED
                ? WalkingSpeed.VERY_FAST
                : WalkingSpeed.NORMAL;
        instances.navigate(instance, state.navigationTarget, speed);
    }

    private void interactWithNearbySwitches(NpcInstance instance) {
        Location center = instance.getLocation();
        if (center.getWorld() == null)
            return;
        for (int x = -2; x <= 2; x++) {
            for (int y = -2; y <= 2; y++) {
                for (int z = -2; z <= 2; z++) {
                    Block block = center.getBlock().getRelative(x, y, z);
                    if (block.getType() != Material.LEVER && !Tag.BUTTONS.isTagged(block.getType()))
                        continue;
                    toggleSwitch(block);
                }
            }
        }
    }

    private void startAiInteraction(NpcInstance instance, String requestedTarget, String requestedItem, Integer amount,
            AiTargetSnapshot targets) {
        String normalizedTarget = requestedTarget == null ? "nearest_switch" : requestedTarget;
        AiInteractionKind kind = normalizedTarget.startsWith("take_from_container")
                ? AiInteractionKind.TAKE_FROM_CONTAINER
                : normalizedTarget.startsWith("store_in_container")
                        ? AiInteractionKind.STORE_IN_CONTAINER
                        : AiInteractionKind.SWITCH;
        Material item = null;
        if (requestedItem != null && kind != AiInteractionKind.SWITCH) {
            item = Material.matchMaterial(requestedItem);
            if (item == null || !item.isItem() || item.isAir()) {
                aiControlService.noteOutcome(instance, "interact " + normalizedTarget + " failed: '" + requestedItem
                        + "' is not a known item; use a material id such as oak_log.");
                return;
            }
        }
        Location explicitLocation = targets == null ? null : targets.location(normalizedTarget).orElse(null);
        boolean requiresExplicitLocation = normalizedTarget.startsWith("nearby_lever_")
                || normalizedTarget.startsWith("nearby_button_")
                || normalizedTarget.matches("(?:take_from|store_in)_container_[1-9][0-9]*");
        if (requiresExplicitLocation && explicitLocation == null)
            return;
        AiInteractionRequest request = new AiInteractionRequest(kind, explicitLocation, item,
                item == null ? null : amount);
        AiInteraction active = aiInteractions.get(instance.getId());
        if (active != null) {
            if (sameInteraction(active, request))
                return;
            ArrayDeque<AiInteractionRequest> queue = aiInteractionQueues.computeIfAbsent(instance.getId(),
                    ignored -> new ArrayDeque<>());
            if (!queue.contains(request) && queue.size() < MAX_QUEUED_AI_INTERACTIONS)
                queue.addLast(request);
            return;
        }
        if (!beginAiInteraction(instance, request)) {
            plugin.getLogger().warning("AI INTERACT for " + instance.getDefinitionKey() + " could not start for "
                    + normalizedTarget + "; no usable target was found.");
            aiControlService.noteOutcome(instance,
                    "interact " + normalizedTarget + " failed: no usable target was found.");
        }
    }

    private boolean sameInteraction(AiInteraction active, AiInteractionRequest request) {
        return active.kind() == request.kind()
                && (request.blockLocation() == null || active.blockLocation().equals(request.blockLocation()))
                && active.item() == request.item() && Objects.equals(active.amount(), request.amount());
    }

    private boolean beginAiInteraction(NpcInstance instance, AiInteractionRequest request) {
        Location current = instances.currentLocation(instance);
        Block target = request.blockLocation() == null
                ? request.kind() == AiInteractionKind.SWITCH
                        ? findNearestSwitch(current)
                        : findNearestContainer(current, instance, request.kind(), request.item())
                : request.blockLocation().getBlock();
        if (target == null || !isUsableInteractionTarget(target, request.kind()))
            return false;
        stopFollowing(instance);
        moveTargets.remove(instance.getId());
        instances.stand(instance);
        instances.stopNavigating(instance);
        aiInteractions.put(instance.getId(), new AiInteraction(request.kind(), target.getLocation(),
                interactionDestinations(target, current), 0, request.item(), request.amount()));
        return true;
    }

    private boolean tickAiInteraction(NpcInstance instance) {
        AiInteraction interaction = aiInteractions.get(instance.getId());
        if (interaction == null)
            return false;
        if (combatService != null && combatService.isEngaged(instance))
            return true;
        Block target = interaction.blockLocation().getBlock();
        if (!isUsableInteractionTarget(target, interaction.kind())) {
            return finishAiInteraction(instance);
        }
        Location current = instances.currentLocation(instance);
        if (current.getWorld() != target.getWorld()) {
            return finishAiInteraction(instance);
        }
        Location switchCenter = target.getLocation().add(0.5, 0.5, 0.5);
        if (current.distanceSquared(switchCenter) <= SWITCH_USE_RANGE_SQUARED) {
            performAiInteraction(instance, target, interaction);
            return finishAiInteraction(instance);
        }
        // Stay aboard and wait for the vehicle to bring the target within reach.
        if (instances.isRiding(instance))
            return true;
        NpcDefinition definition = definitions.find(instance.getDefinitionKey()).orElse(null);
        if (definition == null) {
            return finishAiInteraction(instance);
        }
        WalkingSpeed speed = speedOverrides.getOrDefault(instance.getId(),
                definition.getMovementProfile().walkingSpeed());
        NativeNpcNavigationService.NavigationStatus status = instances.navigate(instance,
                interaction.navigationTarget(), speed);
        if (status == NativeNpcNavigationService.NavigationStatus.ARRIVED) {
            Location reached = instances.currentLocation(instance);
            if (reached.distanceSquared(switchCenter) <= SWITCH_USE_RANGE_SQUARED) {
                performAiInteraction(instance, target, interaction);
                return finishAiInteraction(instance);
            }
            return tryNextInteractionDestination(instance, interaction);
        }
        if (status == NativeNpcNavigationService.NavigationStatus.STALLED) {
            return tryNextInteractionDestination(instance, interaction);
        }
        return true;
    }

    private boolean tryNextInteractionDestination(NpcInstance instance, AiInteraction interaction) {
        if (interaction.destinationIndex() + 1 < interaction.navigationTargets().size()) {
            instances.stopNavigating(instance);
            aiInteractions.put(instance.getId(), interaction.nextDestination());
            return true;
        }
        plugin.getLogger().warning(
                "AI interaction could not reach " + interaction.blockLocation() + " for NPC " + instance.getId());
        return finishAiInteraction(instance);
    }

    /** Returns true when another queued interaction was started. */
    private boolean finishAiInteraction(NpcInstance instance) {
        aiInteractions.remove(instance.getId());
        instances.stopNavigating(instance);
        ArrayDeque<AiInteractionRequest> queue = aiInteractionQueues.get(instance.getId());
        while (queue != null && !queue.isEmpty()) {
            if (beginAiInteraction(instance, queue.removeFirst()))
                return true;
        }
        aiInteractionQueues.remove(instance.getId());
        return false;
    }

    private boolean isUsableInteractionTarget(Block block, AiInteractionKind kind) {
        return kind == AiInteractionKind.SWITCH ? isUsableSwitch(block) : block.getState() instanceof Container;
    }

    private void performAiInteraction(NpcInstance instance, Block block, AiInteraction interaction) {
        AiInteractionKind kind = interaction.kind();
        if (kind == AiInteractionKind.SWITCH) {
            toggleSwitch(block);
            if (aiControlService != null)
                aiControlService.noteAction(instance, "You used " + containerName(block.getLocation()) + ".");
            return;
        }
        if (!(block.getState() instanceof Container container))
            return;
        if (kind == AiInteractionKind.TAKE_FROM_CONTAINER) {
            takeFromContainer(instance, container, interaction.item(), interaction.amount());
        } else {
            storeInContainer(instance, container, interaction.item(), interaction.amount());
        }
    }

    private Block findNearestSwitch(Location center) {
        if (center.getWorld() == null)
            return null;
        Block nearest = null;
        double nearestDistance = Double.MAX_VALUE;
        for (int x = -AI_SWITCH_RANGE; x <= AI_SWITCH_RANGE; x++) {
            for (int y = -AI_SWITCH_RANGE; y <= AI_SWITCH_RANGE; y++) {
                int blockY = center.getBlockY() + y;
                if (blockY < center.getWorld().getMinHeight() || blockY >= center.getWorld().getMaxHeight())
                    continue;
                for (int z = -AI_SWITCH_RANGE; z <= AI_SWITCH_RANGE; z++) {
                    double distance = x * x + y * y + z * z;
                    if (distance > AI_SWITCH_RANGE * AI_SWITCH_RANGE || distance >= nearestDistance)
                        continue;
                    Block block = center.getWorld().getBlockAt(center.getBlockX() + x, blockY, center.getBlockZ() + z);
                    if (!isUsableSwitch(block))
                        continue;
                    nearest = block;
                    nearestDistance = distance;
                }
            }
        }
        return nearest;
    }

    private Block findNearestContainer(Location center, NpcInstance instance, AiInteractionKind kind, Material item) {
        if (center.getWorld() == null)
            return null;
        Block nearest = null;
        double nearestDistance = Double.MAX_VALUE;
        for (int x = -AI_INTERACT_RANGE; x <= AI_INTERACT_RANGE; x++) {
            for (int y = -AI_INTERACT_RANGE; y <= AI_INTERACT_RANGE; y++) {
                int blockY = center.getBlockY() + y;
                if (blockY < center.getWorld().getMinHeight() || blockY >= center.getWorld().getMaxHeight())
                    continue;
                for (int z = -AI_INTERACT_RANGE; z <= AI_INTERACT_RANGE; z++) {
                    double distance = x * x + y * y + z * z;
                    if (distance > AI_INTERACT_RANGE * AI_INTERACT_RANGE || distance >= nearestDistance)
                        continue;
                    Block block = center.getWorld().getBlockAt(center.getBlockX() + x, blockY, center.getBlockZ() + z);
                    if (!(block.getState() instanceof Container container)
                            || !isUsableContainer(container.getInventory(), instance, kind, item))
                        continue;
                    nearest = block;
                    nearestDistance = distance;
                }
            }
        }
        return nearest;
    }

    /** {@code item} narrows the check to that material when not null. */
    private boolean isUsableContainer(Inventory inventory, NpcInstance instance, AiInteractionKind kind,
            Material item) {
        if (kind == AiInteractionKind.TAKE_FROM_CONTAINER) {
            for (ItemStack stored : inventory.getContents()) {
                if (stored != null && !stored.getType().isAir() && (item == null || stored.getType() == item))
                    return true;
            }
            return false;
        }
        for (ItemStack carried : instance.getInventoryContents()) {
            if (carried == null || carried.getType().isAir() || (item != null && carried.getType() != item))
                continue;
            if (inventory.firstEmpty() >= 0)
                return true;
            for (ItemStack stored : inventory.getContents()) {
                if (stored != null && stored.isSimilar(carried) && stored.getAmount() < stored.getMaxStackSize())
                    return true;
            }
        }
        return false;
    }

    private boolean isUsableSwitch(Block block) {
        if (block.getType() != Material.LEVER && !Tag.BUTTONS.isTagged(block.getType()))
            return false;
        return block.getBlockData() instanceof Powerable powerable
                && (!Tag.BUTTONS.isTagged(block.getType()) || !powerable.isPowered());
    }

    private List<Location> interactionDestinations(Block target, Location origin) {
        List<Location> candidates = new ArrayList<>();
        for (BlockFace face : List.of(BlockFace.NORTH, BlockFace.EAST, BlockFace.SOUTH, BlockFace.WEST)) {
            for (int yOffset : List.of(0, -1)) {
                Block feet = target.getRelative(face).getRelative(0, yOffset, 0);
                if (feet.isPassable() && feet.getRelative(BlockFace.UP).isPassable()
                        && feet.getRelative(BlockFace.DOWN).getType().isSolid()) {
                    candidates.add(feet.getLocation().add(0.5, 0, 0.5));
                }
            }
        }
        candidates.sort(Comparator.comparingDouble(origin::distanceSquared));
        if (candidates.isEmpty()) {
            candidates.add(target.getLocation().add(0.5, 0, 0.5));
        }
        return List.copyOf(candidates);
    }

    private void toggleSwitch(Block block) {
        BlockData data = block.getBlockData();
        if (!(data instanceof Powerable powerable) || !(data instanceof Switch switchData))
            return;
        boolean button = Tag.BUTTONS.isTagged(block.getType());
        if (button && powerable.isPowered())
            return;
        int oldCurrent = powerable.isPowered() ? 15 : 0;
        BlockRedstoneEvent event = new BlockRedstoneEvent(block, oldCurrent, oldCurrent == 0 ? 15 : 0);
        Bukkit.getPluginManager().callEvent(event);
        powerable.setPowered(event.getNewCurrent() > 0);
        block.setBlockData(data, true);
        notifyAttachedBlockNeighbors(block, switchData);
        if (button && powerable.isPowered()) {
            Material pressedType = block.getType();
            long releaseDelay = pressedType == Material.STONE_BUTTON
                    || pressedType == Material.POLISHED_BLACKSTONE_BUTTON ? 20L : 30L;
            Location buttonLocation = block.getLocation();
            Bukkit.getScheduler().runTaskLater(plugin, () -> releaseButton(buttonLocation), releaseDelay);
        }
    }

    private void releaseButton(Location location) {
        Block block = location.getBlock();
        if (!Tag.BUTTONS.isTagged(block.getType()))
            return;
        BlockData data = block.getBlockData();
        if (!(data instanceof Powerable powerable) || !powerable.isPowered())
            return;
        BlockRedstoneEvent event = new BlockRedstoneEvent(block, 15, 0);
        Bukkit.getPluginManager().callEvent(event);
        powerable.setPowered(event.getNewCurrent() > 0);
        block.setBlockData(data, true);
        notifyAttachedBlockNeighbors(block, (Switch) data);
    }

    private void notifyAttachedBlockNeighbors(Block block, Switch switchData) {
        BlockFace supportFace = switch (switchData.getAttachedFace()) {
            case FLOOR -> BlockFace.DOWN;
            case CEILING -> BlockFace.UP;
            case WALL -> switchData.getFacing().getOppositeFace();
        };
        Block support = block.getRelative(supportFace);
        SwitchNeighborUpdates.notifyNeighbors(block, support, plugin.getLogger());
    }

    /**
     * The AI's Harvest: without a target, the scripted Harvest; "crops" farms only;
     * any other target mines every matching block in the AI's wider reach. Mined
     * drops go into the inventory and are reported as received items.
     */
    private void aiHarvest(NpcInstance instance, String target) {
        if (target == null) {
            if (harvestNearby(instance))
                aiControlService.noteAction(instance, "You harvested nearby crops and valuable blocks, planting "
                        + "with items from your inventory.");
            else
                aiControlService.noteOutcome(instance, "harvest failed: no mature crops, no plantable soil for "
                        + "your carried seeds, and no ores your held tool can mine with room in your inventory.");
            return;
        }
        if (target.equals("crops") || target.equals("crop")) {
            if (harvestNearbyCrops(instance))
                aiControlService.noteAction(instance,
                        "You harvested or planted nearby crops, using planting " + "items from your inventory.");
            else
                aiControlService.noteOutcome(instance, "harvest crops failed: no mature crops could be harvested "
                        + "and no empty suitable soil could be planted with your carried seeds or planting items.");
            return;
        }
        if (mineNearbyBlocks(instance, target, true, true) == 0)
            aiControlService.noteOutcome(instance,
                    "harvest " + target.replace('_', ' ') + " failed: nothing "
                            + "matching was in reach, your held tool gets no drops from it, or the drops did not fit "
                            + "your inventory.");
    }

    /**
     * The scripted Harvest action: collects mature crops (replanting with carried
     * seeds), plants empty soil, then mines nearby valuable blocks into the NPC's
     * inventory.
     */
    private boolean harvestNearby(NpcInstance instance) {
        boolean farmed = harvestNearbyCrops(instance);
        boolean mined = mineNearbyBlocks(instance, "valuable_blocks", false, true) > 0;
        return farmed || mined;
    }

    /** Mines matching blocks around the NPC and returns how many it mined. */
    private int mineNearbyBlocks(NpcInstance instance, String requestedTarget, boolean autonomousRange,
            boolean collectDrops) {
        Location feet = instances.currentLocation(instance);
        if (feet.getWorld() == null)
            return 0;
        LivingEntity entity = instances.findEntity(instance).orElse(null);
        ItemStack tool = entity == null || entity.getEquipment() == null
                ? null
                : entity.getEquipment().getItemInMainHand();
        Inventory carried = carriedInventory(instance.getInventoryContents());
        String target = requestedTarget == null
                ? "mineable_blocks"
                : requestedTarget.trim().toLowerCase(java.util.Locale.ROOT).replace(' ', '_');
        boolean mined = false;
        int minedBlocks = 0;
        int minY = autonomousRange ? -4 : 0;
        int maxY = autonomousRange ? 8 : 3;
        // The scripted reach matches Harvest's crop reach.
        int horizontalRange = autonomousRange ? 5 : 3;
        int blockLimit = autonomousRange ? 64 : 100;
        for (int y = minY; y <= maxY && minedBlocks < blockLimit; y++) {
            for (int x = -horizontalRange; x <= horizontalRange && minedBlocks < blockLimit; x++) {
                for (int z = -horizontalRange; z <= horizontalRange && minedBlocks < blockLimit; z++) {
                    if (autonomousRange && x * x + y * y + z * z > 64)
                        continue;
                    Block block = feet.getBlock().getRelative(x, y, z);
                    if (!matchesMiningTarget(block.getType(), target) || block.getState() instanceof TileState)
                        continue;
                    ItemStack effectiveTool = tool == null ? new ItemStack(Material.AIR) : tool;
                    Inventory updated = carried;
                    if (collectDrops) {
                        List<ItemStack> drops = new ArrayList<>(block.getDrops(effectiveTool, entity));
                        if (drops.isEmpty())
                            continue;
                        updated = carriedInventory(carriedContents(carried));
                        boolean fits = true;
                        for (ItemStack drop : drops) {
                            if (!updated.addItem(drop.clone()).isEmpty()) {
                                fits = false;
                                break;
                            }
                        }
                        if (!fits)
                            continue;
                    }
                    if (!authorizeBlockChange(instance, block, Material.AIR.createBlockData()))
                        continue;
                    if (collectDrops) {
                        carried = updated;
                        block.setType(Material.AIR, true);
                    } else {
                        block.breakNaturally(effectiveTool, true);
                    }
                    mined = true;
                    minedBlocks++;
                }
            }
        }
        if (mined) {
            if (collectDrops)
                updateInventory(instance, carriedContents(carried), entity, InventoryChange.Cause.MINED, null);
            if (entity != null)
                entity.swingMainHand();
        }
        return minedBlocks;
    }

    private void takeNearbyItem(NpcInstance instance, Entity actor) {
        InventorySource source = nearbySourceInventory(instance, actor);
        if (source == null)
            return;

        takeFromInventory(instance, source.inventory(), source.containerLocation(), actor);
    }

    /**
     * Takes {@code amount} of {@code item} (all of it when null) from a container,
     * or the first stack when {@code item} is null, and tells the AI what fell
     * short.
     */
    private void takeFromContainer(NpcInstance instance, Container container, Material item, Integer amount) {
        if (item == null) {
            takeFromInventory(instance, container.getInventory(), container.getLocation(), null);
            return;
        }
        Inventory source = container.getInventory();
        String name = containerName(container.getLocation());
        String itemName = readableMaterial(item);
        animateContainerInteraction(container.getLocation());
        int available = countItem(source.getContents(), item);
        if (available == 0) {
            noteInteractionOutcome(instance, "Taking " + itemName + " from " + name
                    + " failed: it holds none. It holds " + describeContents(source.getContents()) + ".");
            return;
        }
        Inventory carried = carriedInventory(instance.getInventoryContents());
        int wanted = amount == null ? Integer.MAX_VALUE : amount;
        int taken = 0;
        boolean refused = false;
        boolean full = false;
        for (int slot = 0; slot < source.getSize() && taken < wanted; slot++) {
            ItemStack stack = source.getItem(slot);
            if (stack == null || stack.getType() != item)
                continue;
            ItemStack offered = stack.clone();
            offered.setAmount(Math.min(stack.getAmount(), wanted - taken));
            InventoryMoveItemEvent moveEvent = new InventoryMoveItemEvent(source, offered.clone(), carried, true);
            Bukkit.getPluginManager().callEvent(moveEvent);
            if (moveEvent.isCancelled() || !moveEvent.getItem().isSimilar(stack)
                    || moveEvent.getItem().getAmount() > offered.getAmount()) {
                refused = true;
                break;
            }
            offered = moveEvent.getItem().clone();
            int leftover = carried.addItem(offered.clone()).values().stream().mapToInt(ItemStack::getAmount).sum();
            int moved = offered.getAmount() - leftover;
            if (moved > 0) {
                if (moved >= stack.getAmount())
                    source.setItem(slot, null);
                else {
                    ItemStack rest = stack.clone();
                    rest.setAmount(stack.getAmount() - moved);
                    source.setItem(slot, rest);
                }
                taken += moved;
            }
            if (leftover > 0) {
                full = true;
                break;
            }
        }
        if (taken > 0)
            updateInventory(instance, carriedContents(carried), null, InventoryChange.Cause.TAKEN, name);
        String reason = refused ? "the container refused" : full ? "your inventory is full" : null;
        if (taken == 0)
            noteInteractionOutcome(instance, "Taking " + itemName + " from " + name + " failed: "
                    + (reason == null ? "nothing could be moved" : reason) + ".");
        else if (amount != null && taken < amount)
            noteInteractionOutcome(instance, "You took only " + taken + " of the " + amount + " " + itemName
                    + " you wanted: " + (reason == null ? name + " held only " + available : reason) + ".");
        else if (amount == null && reason != null)
            noteInteractionOutcome(instance, "You took " + taken + " " + itemName + " but left " + (available - taken)
                    + " behind: " + reason + ".");
    }

    private void takeFromInventory(NpcInstance instance, Inventory source, Location containerLocation, Entity actor) {

        Inventory carried = carriedInventory(instance.getInventoryContents());
        animateContainerInteraction(containerLocation);
        for (int slot = 0; slot < source.getSize(); slot++) {
            ItemStack item = source.getItem(slot);
            if (item == null || item.getType().isAir())
                continue;
            ItemStack offered = item.clone();
            InventoryMoveItemEvent moveEvent = new InventoryMoveItemEvent(source, offered, carried, true);
            Bukkit.getPluginManager().callEvent(moveEvent);
            if (moveEvent.isCancelled() || !moveEvent.getItem().isSimilar(item)
                    || moveEvent.getItem().getAmount() > item.getAmount())
                return;
            offered = moveEvent.getItem().clone();
            Map<Integer, ItemStack> leftovers = carried.addItem(offered);
            int remaining = leftovers.values().stream().mapToInt(ItemStack::getAmount).sum();
            int moved = offered.getAmount() - remaining;
            if (moved <= 0)
                return;
            if (moved == item.getAmount())
                source.setItem(slot, null);
            else
                item.setAmount(item.getAmount() - moved);
            String from = source.getHolder() instanceof Player owner
                    ? "the player " + owner.getName()
                    : containerName(containerLocation);
            updateInventory(instance, carriedContents(carried), actor, InventoryChange.Cause.TAKEN, from);
            return;
        }
    }

    /**
     * Stores {@code amount} of {@code filter} (all of it when null), or everything
     * carried when {@code filter} is null, and tells the AI what fell short.
     */
    private void storeInContainer(NpcInstance instance, Container container, Material filter, Integer amount) {
        Inventory carried = carriedInventory(instance.getInventoryContents());
        Inventory destination = container.getInventory();
        String name = containerName(container.getLocation());
        String what = filter == null ? "your items" : readableMaterial(filter);
        int carriedAmount = filter == null
                ? countItems(carriedContents(carried))
                : countItem(carriedContents(carried), filter);
        if (carriedAmount == 0) {
            noteInteractionOutcome(instance, "Storing " + what + " in " + name + " failed: you carry none.");
            return;
        }
        int wanted = amount == null ? Integer.MAX_VALUE : amount;
        int stored = 0;
        boolean moved = false;
        for (int slot = 0; slot < NpcInventory.SIZE && stored < wanted; slot++) {
            ItemStack carriedStack = carried.getItem(slot);
            if (carriedStack == null || carriedStack.getType().isAir()
                    || (filter != null && carriedStack.getType() != filter))
                continue;
            ItemStack item = carriedStack.clone();
            item.setAmount(Math.min(carriedStack.getAmount(), wanted - stored));
            InventoryMoveItemEvent moveEvent = new InventoryMoveItemEvent(carried, item.clone(), destination, true);
            Bukkit.getPluginManager().callEvent(moveEvent);
            if (moveEvent.isCancelled() || !moveEvent.getItem().isSimilar(item)
                    || moveEvent.getItem().getAmount() > item.getAmount())
                continue;
            ItemStack offered = moveEvent.getItem().clone();
            int before = offered.getAmount();
            Map<Integer, ItemStack> leftovers = destination.addItem(offered);
            ItemStack leftover = leftovers.isEmpty() ? null : leftovers.values().iterator().next();
            int transferred = before - (leftover == null ? 0 : leftover.getAmount());
            int remainingCarried = carriedStack.getAmount() - transferred;
            if (remainingCarried <= 0)
                carried.setItem(slot, null);
            else {
                ItemStack remaining = carriedStack.clone();
                remaining.setAmount(remainingCarried);
                carried.setItem(slot, remaining);
            }
            stored += Math.max(0, transferred);
            moved |= transferred > 0;
        }
        animateContainerInteraction(container.getLocation());
        if (moved)
            updateInventory(instance, carriedContents(carried), null, InventoryChange.Cause.STORED, name);
        int target = amount == null ? carriedAmount : Math.min(amount, carriedAmount);
        if (!moved)
            noteInteractionOutcome(instance,
                    "Storing " + what + " in " + name + " failed: it is full or refused them.");
        else if (stored < target)
            noteInteractionOutcome(instance, "You stored only " + stored + " of " + target + " "
                    + (filter == null ? "items" : what) + " in " + name + ": it is full or refused the rest.");
        else if (amount != null && amount > carriedAmount)
            noteInteractionOutcome(instance, "You stored all " + carriedAmount + " " + what
                    + " you carried, fewer than the " + amount + " asked for.");
    }

    private void noteInteractionOutcome(NpcInstance instance, String outcome) {
        if (aiControlService != null)
            aiControlService.noteOutcome(instance, outcome);
    }

    private static int countItem(ItemStack[] contents, Material material) {
        int count = 0;
        for (ItemStack item : contents) {
            if (item != null && item.getType() == material)
                count += item.getAmount();
        }
        return count;
    }

    private static int countItems(ItemStack[] contents) {
        int count = 0;
        for (ItemStack item : contents) {
            if (item != null && !item.getType().isAir())
                count += item.getAmount();
        }
        return count;
    }

    /** "12 oak log, 3 coal", or "nothing". */
    private static String describeContents(ItemStack[] contents) {
        Map<Material, Integer> totals = new java.util.LinkedHashMap<>();
        for (ItemStack item : contents) {
            if (item != null && !item.getType().isAir())
                totals.merge(item.getType(), item.getAmount(), Integer::sum);
        }
        if (totals.isEmpty())
            return "nothing";
        return totals.entrySet().stream().map(entry -> entry.getValue() + " " + readableMaterial(entry.getKey()))
                .collect(java.util.stream.Collectors.joining(", "));
    }

    private static String readableMaterial(Material material) {
        return material.name().toLowerCase(java.util.Locale.ROOT).replace('_', ' ');
    }

    private InventorySource nearbySourceInventory(NpcInstance instance, Entity actor) {
        Location center = instance.getLocation();
        if (center.getWorld() == null)
            return null;
        Inventory nearest = null;
        Location nearestContainer = null;
        double nearestDistance = Double.MAX_VALUE;
        if (actor instanceof Player player && player.getWorld() == center.getWorld()
                && player.getLocation().distanceSquared(center) <= 16.0) {
            nearest = player.getInventory();
            nearestDistance = player.getLocation().distanceSquared(center);
        }
        for (int x = -3; x <= 3; x++) {
            for (int y = -3; y <= 3; y++) {
                for (int z = -3; z <= 3; z++) {
                    Block block = center.getBlock().getRelative(x, y, z);
                    if (!(block.getState() instanceof Container container))
                        continue;
                    double distance = block.getLocation().add(.5, .5, .5).distanceSquared(center);
                    if (distance < nearestDistance) {
                        nearest = container.getInventory();
                        nearestContainer = block.getLocation();
                        nearestDistance = distance;
                    }
                }
            }
        }
        for (Player player : center.getWorld().getPlayers()) {
            double distance = player.getLocation().distanceSquared(center);
            if (distance <= 16.0 && distance < nearestDistance) {
                nearest = player.getInventory();
                nearestContainer = null;
                nearestDistance = distance;
            }
        }
        return nearest == null ? null : new InventorySource(nearest, nearestContainer);
    }

    private void showInventory(NpcInstance instance, Entity actor) {
        Player player = actor instanceof Player direct ? direct : nearestPlayer(instance).orElse(null);
        if (player == null)
            return;
        Inventory inventory = Bukkit.createInventory(new NpcInventoryHolder(instance.getId()), NpcInventory.LAYOUT_SIZE,
                UiText.title("NPC Inventory"));
        InventoryRows.fill(inventory, instance.getInventoryContents());
        player.openInventory(inventory);
    }

    private void dropInventory(NpcInstance instance) {
        Location center = instance.getLocation();
        if (center.getWorld() == null)
            return;

        Inventory carried = carriedInventory(instance.getInventoryContents());
        List<Container> containers = new ArrayList<>();
        for (int x = -3; x <= 3; x++) {
            for (int y = -3; y <= 3; y++) {
                for (int z = -3; z <= 3; z++) {
                    Block block = center.getBlock().getRelative(x, y, z);
                    if (block.getState() instanceof Container container)
                        containers.add(container);
                }
            }
        }
        containers.sort(Comparator
                .comparingDouble(container -> container.getLocation().add(.5, .5, .5).distanceSquared(center)));
        Set<Inventory> visited = Collections.newSetFromMap(new IdentityHashMap<>());
        for (Container container : containers) {
            Inventory destination = container.getInventory();
            if (!visited.add(destination))
                continue;
            boolean inspected = false;
            for (int slot = 0; slot < NpcInventory.SIZE; slot++) {
                ItemStack item = carried.getItem(slot);
                if (item == null || item.getType().isAir())
                    continue;
                inspected = true;
                InventoryMoveItemEvent moveEvent = new InventoryMoveItemEvent(carried, item.clone(), destination, true);
                Bukkit.getPluginManager().callEvent(moveEvent);
                if (moveEvent.isCancelled() || !moveEvent.getItem().isSimilar(item)
                        || moveEvent.getItem().getAmount() > item.getAmount())
                    continue;
                ItemStack offered = moveEvent.getItem().clone();
                Map<Integer, ItemStack> leftovers = destination.addItem(offered);
                int leftoverAmount = leftovers.values().stream().mapToInt(ItemStack::getAmount).sum();
                int transferred = offered.getAmount() - leftoverAmount;
                if (transferred <= 0)
                    continue;
                int remaining = item.getAmount() - transferred;
                if (remaining <= 0)
                    carried.setItem(slot, null);
                else {
                    ItemStack remainder = item.clone();
                    remainder.setAmount(remaining);
                    carried.setItem(slot, remainder);
                }
            }
            if (inspected)
                animateContainerInteraction(container.getLocation());
        }
        for (ItemStack item : carriedContents(carried)) {
            if (item != null && !item.getType().isAir())
                dropItemForNpc(instance, item);
        }
        updateInventory(instance, null, null, InventoryChange.Cause.EMPTIED, null);
    }

    /** Who receives a Give Item: a player, or another NPC. */
    private record GiveRecipient(Player player, NpcInstance npc) {

        Entity entity(NpcInstanceRegistry instances) {
            return player != null ? player : instances.findEntity(npc).orElse(null);
        }
    }

    /**
     * Shows the item in the NPC's hand for a moment, then throws it to the
     * recipient or drops it, and runs {@code next} once it has changed hands. A
     * Give Item without settings (a former Drop Inventory) empties the inventory
     * into nearby containers and drops what does not fit.
     */
    private void giveItem(dev.blockfolk.model.GiveItem give, NpcInstance instance, Entity actor, Runnable next) {
        if (give.everything() && give.drops()) {
            dropInventory(instance);
            next.run();
            return;
        }
        GiveRecipient recipient = give.drops() ? null : giveRecipient(give, instance, actor);
        ItemStack sample = give.everything() ? null : DeliveryItem.sample(give.item());
        ItemStack shown = give.everything() ? firstCarried(instance) : sample;
        if ((!give.drops() && recipient == null) || shown == null) {
            next.run();
            return;
        }
        LivingEntity npc = instances.findEntity(instance).orElse(null);
        if (npc == null) {
            handOver(give, sample, instance, recipient, null);
            next.run();
            return;
        }
        ItemStack held = shown.clone();
        held.setAmount(1);
        npc.getEquipment().setItemInMainHand(held, true);
        Entity facing = recipient == null ? null : recipient.entity(instances);
        if (facing != null)
            instances.lookAt(instance, facing.getLocation());
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            LivingEntity giver = instances.findEntity(instance).orElse(null);
            if (giver != null) {
                giver.swingMainHand();
                restoreMainHand(instance, giver);
            }
            if (instances.findById(instance.getId()).isEmpty()) {
                next.run();
                return;
            }
            Entity target = recipient == null ? null : recipient.entity(instances);
            boolean thrown = giver != null && target != null && throwItem(giver, target, held);
            if (thrown)
                Bukkit.getScheduler().runTaskLater(plugin, () -> {
                    handOver(give, sample, instance, recipient, giver);
                    next.run();
                }, GIVE_THROW_TICKS);
            else {
                handOver(give, sample, instance, recipient, giver);
                next.run();
            }
        }, GIVE_HOLD_TICKS);
    }

    /**
     * A scene role's NPC, or whoever triggered the row if it is a player or another
     * NPC, else the nearest player.
     */
    private GiveRecipient giveRecipient(dev.blockfolk.model.GiveItem give, NpcInstance instance, Entity actor) {
        java.util.Optional<String> roleId = give.roleId();
        if (roleId.isPresent()) {
            if (sceneService == null)
                return null;
            return sceneService.castmate(instance, roleId.get()).filter(npc -> !npc.getId().equals(instance.getId()))
                    .map(npc -> new GiveRecipient(null, npc)).orElse(null);
        }
        if (actor instanceof Player player && player.isOnline())
            return new GiveRecipient(player, null);
        if (actor != null) {
            NpcInstance npc = instances.findByEntityId(actor.getEntityId()).orElse(null);
            if (npc != null && !npc.getId().equals(instance.getId()))
                return new GiveRecipient(null, npc);
        }
        return nearestPlayer(instance).map(player -> new GiveRecipient(player, null)).orElse(null);
    }

    private static ItemStack firstCarried(NpcInstance instance) {
        for (ItemStack item : instance.getInventoryContents()) {
            if (item != null && !item.getType().isAir())
                return item;
        }
        return null;
    }

    private void restoreMainHand(NpcInstance instance, LivingEntity npc) {
        ItemStack mainHand = definitions.find(instance.getDefinitionKey()).map(NpcDefinition::getMainHand).orElse(null);
        npc.getEquipment().setItemInMainHand(
                mainHand == null || mainHand.getType().isAir() ? new ItemStack(Material.AIR) : mainHand.clone(), true);
    }

    /**
     * Shows {@code item} flying from the giver's hand to the recipient; false when
     * they are too far apart for it.
     */
    private boolean throwItem(LivingEntity giver, Entity target, ItemStack item) {
        Location from = giver.getEyeLocation().subtract(0.0, 0.4, 0.0);
        Location to = target.getLocation().add(0.0, target.getHeight() * 0.55, 0.0);
        if (from.getWorld() == null || from.getWorld() != to.getWorld()
                || from.distanceSquared(to) > GIVE_THROW_RANGE_SQUARED)
            return false;
        org.bukkit.entity.ItemDisplay display = from.getWorld().spawn(from, org.bukkit.entity.ItemDisplay.class,
                spawned -> {
                    spawned.setPersistent(false);
                    spawned.setItemStack(item);
                    spawned.setTeleportDuration(GIVE_THROW_TICKS - 1);
                    spawned.setTransformation(new org.bukkit.util.Transformation(new org.joml.Vector3f(),
                            new org.joml.Quaternionf(), new org.joml.Vector3f(0.45F), new org.joml.Quaternionf()));
                });
        // Moved a tick after spawning so the client glides it there.
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (display.isValid())
                display.teleport(to);
        }, 1L);
        Bukkit.getScheduler().runTaskLater(plugin, display::remove, GIVE_THROW_TICKS + 1L);
        return true;
    }

    /**
     * Moves the items: out of the NPC's inventory as far as it carries them, then
     * into the recipient's inventory, or onto the ground in front of the NPC. A
     * recipient who left or whose inventory is full gets the rest at their feet.
     */
    private void handOver(dev.blockfolk.model.GiveItem give, ItemStack sample, NpcInstance instance,
            GiveRecipient recipient, LivingEntity giver) {
        Location npcLocation = instances.currentLocation(instance);
        Entity target = recipient == null ? null : recipient.entity(instances);
        boolean reachable = target != null && target.isValid() && npcLocation != null
                && target.getWorld() == npcLocation.getWorld();
        if (recipient != null && !reachable)
            return;
        GiveItemTransfer transfer = GiveItemTransfer.of(give, sample,
                item -> DeliveryItem.matches(give.item(), sample, item), instance.getInventoryContents());
        if (transfer == null)
            return;
        String recipientName = recipient == null
                ? null
                : recipient.player() != null
                        ? recipient.player().getName()
                        : definitions.find(recipient.npc().getDefinitionKey()).map(NpcDefinition::getDisplayName)
                                .orElse(null);
        if (transfer.takenFromInventory())
            updateInventory(instance, transfer.remaining(), target,
                    recipient == null ? InventoryChange.Cause.DROPPED : InventoryChange.Cause.GIVEN, recipientName);
        if (recipient == null) {
            transfer.given().forEach(item -> tossForward(instance, giver, item));
            return;
        }
        List<ItemStack> leftovers = new ArrayList<>();
        if (recipient.player() != null) {
            Player player = recipient.player();
            leftovers.addAll(player.getInventory().addItem(transfer.given().toArray(ItemStack[]::new)).values());
            player.playSound(player.getLocation(), Sound.ENTITY_ITEM_PICKUP, 0.4F, 1.6F);
        } else {
            String giverName = definitions.find(instance.getDefinitionKey()).map(NpcDefinition::getDisplayName)
                    .orElse(null);
            Inventory carried = carriedInventory(recipient.npc().getInventoryContents());
            for (ItemStack item : transfer.given())
                leftovers.addAll(carried.addItem(item).values());
            updateInventory(recipient.npc(), carriedContents(carried), giver, InventoryChange.Cause.GIVEN, giverName);
        }
        for (ItemStack leftover : leftovers)
            target.getWorld().dropItemNaturally(target.getLocation(), leftover);
    }

    /**
     * Drops {@code item} the way a player throws one, towards where the NPC faces.
     */
    private void tossForward(NpcInstance instance, LivingEntity giver, ItemStack item) {
        if (giver == null) {
            dropItemForNpc(instance, item);
            return;
        }
        Location from = giver.getEyeLocation().subtract(0.0, 0.3, 0.0);
        Vector direction = from.getDirection().setY(0.0);
        if (direction.lengthSquared() > 1.0E-4)
            direction.normalize();
        giver.getWorld().dropItem(from, item, dropped -> {
            dropped.setVelocity(direction.multiply(0.3).setY(0.1));
            dropped.setPickupDelay(40);
        });
        itemPickupLockedUntilTick.put(instance.getId(), currentTick + OWN_DROP_PICKUP_LOCK_TICKS);
    }

    private void dropItemForNpc(NpcInstance instance, ItemStack item) {
        Location center = instance.getLocation();
        if (center.getWorld() == null)
            return;
        center.getWorld().dropItemNaturally(center, item);
        itemPickupLockedUntilTick.put(instance.getId(), currentTick + OWN_DROP_PICKUP_LOCK_TICKS);
    }

    private boolean harvestNearbyCrops(NpcInstance instance) {
        Location center = instance.getLocation();
        if (center.getWorld() == null)
            return false;
        Inventory carried = carriedInventory(instance.getInventoryContents());
        LivingEntity entity = instances.findEntity(instance).orElse(null);
        boolean worked = false;

        for (int y = -1; y <= 2; y++) {
            for (int x = -3; x <= 3; x++) {
                for (int z = -3; z <= 3; z++) {
                    Block block = center.getBlock().getRelative(x, y, z);
                    if (isHarvestableStemFruit(block)) {
                        BlockData replacement = Material.AIR.createBlockData();
                        if (!authorizeBlockChange(instance, block, replacement))
                            continue;
                        for (ItemStack drop : block.getDrops())
                            addHarvestDrop(carried, center, drop);
                        block.setBlockData(replacement, true);
                        worked = true;
                        continue;
                    }
                    Planting planting = plantingForCrop(block.getType());
                    if (planting == null || !(block.getBlockData() instanceof Ageable age)
                            || age.getAge() < age.getMaximumAge())
                        continue;
                    boolean replant = carried.contains(planting.item());
                    BlockData replacement = replant
                            ? planting.crop().createBlockData()
                            : Material.AIR.createBlockData();
                    if (replacement instanceof Ageable replanted)
                        replanted.setAge(0);
                    if (!authorizeBlockChange(instance, block, replacement))
                        continue;
                    for (ItemStack drop : block.getDrops())
                        addHarvestDrop(carried, center, drop);
                    if (replant)
                        consumeOne(carried, planting.item());
                    block.setBlockData(replacement, true);
                    worked = true;
                }
            }
        }

        for (int y = -2; y <= 1; y++) {
            for (int x = -3; x <= 3; x++) {
                for (int z = -3; z <= 3; z++) {
                    Block soil = center.getBlock().getRelative(x, y, z);
                    Block above = soil.getRelative(0, 1, 0);
                    if (!above.getType().isAir() || blocksExistingStemFruitSpace(above))
                        continue;
                    Planting planting = firstPlantingForSoil(carried, soil.getType(), above);
                    if (planting == null)
                        continue;
                    BlockData planted = planting.crop().createBlockData();
                    if (!authorizeBlockChange(instance, above, planted) || !consumeOne(carried, planting.item()))
                        continue;
                    above.setBlockData(planted, true);
                    worked = true;
                }
            }
        }
        updateInventory(instance, carriedContents(carried), null, InventoryChange.Cause.FARMED, null);
        if (worked && entity != null)
            entity.swingMainHand();
        return worked;
    }

    private void addHarvestDrop(Inventory carried, Location fallback, ItemStack drop) {
        for (ItemStack leftover : carried.addItem(drop).values()) {
            fallback.getWorld().dropItemNaturally(fallback, leftover);
        }
    }

    private boolean authorizeBlockChange(NpcInstance instance, Block block, BlockData replacement) {
        LivingEntity npc = instances.findEntity(instance).orElse(null);
        if (npc == null)
            return false;
        EntityChangeBlockEvent event = new EntityChangeBlockEvent(npc, block, replacement);
        Bukkit.getPluginManager().callEvent(event);
        return !event.isCancelled();
    }

    private boolean consumeOne(Inventory inventory, Material material) {
        for (int slot = 0; slot < inventory.getSize(); slot++) {
            ItemStack item = inventory.getItem(slot);
            if (item == null || item.getType() != material)
                continue;
            if (item.getAmount() == 1)
                inventory.setItem(slot, null);
            else
                item.setAmount(item.getAmount() - 1);
            return true;
        }
        return false;
    }

    private Planting firstPlantingForSoil(Inventory inventory, Material soil, Block plantingSpot) {
        for (ItemStack item : inventory.getContents()) {
            if (item == null || item.getType().isAir() || item.getAmount() <= 0)
                continue;
            Planting planting = plantingForSeed(item.getType(), soil);
            if (planting == null)
                continue;
            StemFruit fruit = stemFruit(planting.crop());
            if (fruit == null || hasFruitSpace(plantingSpot, null, fruit))
                return planting;
        }
        return null;
    }

    private boolean blocksExistingStemFruitSpace(Block plantingSpot) {
        for (BlockFace face : HORIZONTAL_FACES) {
            Block stem = plantingSpot.getRelative(face);
            StemFruit fruit = stemFruit(stem.getType());
            if (fruit != null && fruit.support().isTagged(plantingSpot.getRelative(BlockFace.DOWN).getType())
                    && !hasFruitSpace(stem, plantingSpot, fruit))
                return true;
        }
        return false;
    }

    private boolean isHarvestableStemFruit(Block block) {
        Material fruit = block.getType();
        if (fruit != Material.MELON && fruit != Material.PUMPKIN)
            return false;
        for (BlockFace face : HORIZONTAL_FACES) {
            StemFruit stem = stemFruit(block.getRelative(face).getType());
            if (stem != null && stem.fruit() == fruit)
                return true;
        }
        return false;
    }

    private boolean hasFruitSpace(Block stem, Block blocked, StemFruit fruit) {
        for (BlockFace face : HORIZONTAL_FACES) {
            Block adjacent = stem.getRelative(face);
            if (adjacent.equals(blocked))
                continue;
            if (adjacent.getType().isAir() && fruit.support().isTagged(adjacent.getRelative(BlockFace.DOWN).getType()))
                return true;
            if (isAttachedStem(stem.getType()) && adjacent.getType() == fruit.fruit())
                return true;
        }
        return false;
    }

    private boolean isAttachedStem(Material stem) {
        return stem == Material.ATTACHED_MELON_STEM || stem == Material.ATTACHED_PUMPKIN_STEM;
    }

    private StemFruit stemFruit(Material stem) {
        return switch (stem) {
            case MELON_STEM, ATTACHED_MELON_STEM -> new StemFruit(Tag.SUPPORTS_MELON_STEM_FRUIT, Material.MELON);
            case PUMPKIN_STEM, ATTACHED_PUMPKIN_STEM ->
                new StemFruit(Tag.SUPPORTS_PUMPKIN_STEM_FRUIT, Material.PUMPKIN);
            default -> null;
        };
    }

    static Planting plantingForSeed(Material seed, Material soil) {
        if (soil == Material.SOUL_SAND)
            return seed == Material.NETHER_WART ? new Planting(seed, Material.NETHER_WART) : null;
        if (soil != Material.FARMLAND)
            return null;
        Material crop = switch (seed) {
            case WHEAT_SEEDS -> Material.WHEAT;
            case CARROT -> Material.CARROTS;
            case POTATO -> Material.POTATOES;
            case BEETROOT_SEEDS -> Material.BEETROOTS;
            case MELON_SEEDS -> Material.MELON_STEM;
            case PUMPKIN_SEEDS -> Material.PUMPKIN_STEM;
            case TORCHFLOWER_SEEDS -> Material.TORCHFLOWER_CROP;
            case PITCHER_POD -> Material.PITCHER_CROP;
            default -> null;
        };
        return crop == null ? null : new Planting(seed, crop);
    }

    private Planting plantingForCrop(Material crop) {
        return switch (crop) {
            case WHEAT -> new Planting(Material.WHEAT_SEEDS, crop);
            case CARROTS -> new Planting(Material.CARROT, crop);
            case POTATOES -> new Planting(Material.POTATO, crop);
            case BEETROOTS -> new Planting(Material.BEETROOT_SEEDS, crop);
            case NETHER_WART -> new Planting(Material.NETHER_WART, crop);
            case TORCHFLOWER_CROP -> new Planting(Material.TORCHFLOWER_SEEDS, crop);
            default -> null;
        };
    }

    record Planting(Material item, Material crop) {
    }

    private record StemFruit(Tag<Material> support, Material fruit) {
    }

    private record InventorySource(Inventory inventory, Location containerLocation) {
    }

    private void animateContainerInteraction(Location location) {
        if (location == null || location.getWorld() == null)
            return;
        BlockState state = location.getBlock().getState();
        if (!(state instanceof Lidded lidded) || lidded.isOpen())
            return;
        lidded.open();
        Location blockLocation = location.clone();
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            BlockState current = blockLocation.getBlock().getState();
            if (current instanceof Lidded currentLid && currentLid.isOpen()) {
                currentLid.close();
            }
        }, CONTAINER_CLOSE_DELAY_TICKS);
    }

    /**
     * A working copy of an NPC inventory for Bukkit item moves. Bukkit inventories
     * come in rows of nine, so the slots past {@link NpcInventory#SIZE} hold full
     * stacks that nothing can be added to; read the result with
     * {@link #carriedContents}.
     */
    private static Inventory carriedInventory(ItemStack[] contents) {
        Inventory carried = Bukkit.createInventory(null, CARRIED_SIZE);
        ItemStack[] slots = java.util.Arrays.copyOf(NpcInventory.copy(contents), CARRIED_SIZE);
        for (int slot = NpcInventory.SIZE; slot < CARRIED_SIZE; slot++)
            slots[slot] = new ItemStack(Material.BARRIER, Material.BARRIER.getMaxStackSize());
        carried.setContents(slots);
        return carried;
    }

    private static ItemStack[] carriedContents(Inventory carried) {
        return java.util.Arrays.copyOf(carried.getContents(), NpcInventory.SIZE);
    }

    public record NpcInventoryHolder(UUID instanceId) implements InventoryHolder {
        @Override
        public Inventory getInventory() {
            return null;
        }
    }

    private static boolean isMineable(Material material) {
        return Tag.MINEABLE_PICKAXE.isTagged(material);
    }

    private static boolean matchesMiningTarget(Material material, String target) {
        String name = material.name().toLowerCase(java.util.Locale.ROOT);
        if (target.equals("ores") || target.equals("all_ores") || target.equals("ore")) {
            return name.endsWith("_ore") || material == Material.ANCIENT_DEBRIS;
        }
        if (target.equals("trees") || target.equals("all_trees") || target.equals("logs") || target.equals("wood")) {
            return Tag.LOGS.isTagged(material);
        }
        // What Harvest collects: ores, ancient debris and amethyst clusters.
        if (target.equals("valuable_blocks"))
            return name.endsWith("_ore") || material == Material.ANCIENT_DEBRIS
                    || material == Material.AMETHYST_CLUSTER;
        if (target.equals("mineable_blocks") || target.equals("all_mineable_blocks") || target.equals("all_blocks"))
            return isMineable(material);
        if (name.equals(target))
            return isMineable(material) || Tag.LOGS.isTagged(material);
        String resource = target.endsWith("s") ? target.substring(0, target.length() - 1) : target;
        return (name.equals(resource + "_ore") || name.equals("deepslate_" + resource + "_ore"))
                && (name.endsWith("_ore") || material == Material.ANCIENT_DEBRIS);
    }

    private java.util.Optional<Player> nearestPlayer(NpcInstance instance) {
        Location location = instance.getLocation();
        if (location.getWorld() == null) {
            return java.util.Optional.empty();
        }
        return Bukkit.getOnlinePlayers().stream().map(player -> (Player) player)
                .filter(player -> player.getWorld() == location.getWorld())
                .filter(player -> player.getLocation().distanceSquared(location) <= FOLLOW_ACQUIRE_RANGE_SQUARED)
                .min(Comparator.comparingDouble(player -> player.getLocation().distanceSquared(location)));
    }

    private void tickPlayerLook() {
        for (NpcInstance instance : instances.findActive()) {
            if (combatService != null && combatService.isEngaged(instance))
                continue;
            NpcDefinition definition = definitions.find(instance.getDefinitionKey()).orElse(null);
            if (definition == null || !definition.isLookAtPlayer())
                continue;
            // An NPC talking with other NPCs looks at them instead of the player.
            LivingEntity partner = conversationService == null
                    ? null
                    : conversationService.gazeTarget(instance).flatMap(instances::findEntity).orElse(null);
            if (partner != null)
                instances.lookAt(instance, partner.getEyeLocation());
            else
                nearestPlayer(instance).ifPresent(player -> instances.lookAt(instance, player.getEyeLocation()));
        }
    }

    private void tickItemPickup() {
        for (NpcInstance instance : instances.findActive()) {
            NpcDefinition definition = definitions.find(instance.getDefinitionKey()).orElse(null);
            if (definition == null || !definition.isItemPickup())
                continue;
            if (currentTick < itemPickupLockedUntilTick.getOrDefault(instance.getId(), 0L))
                continue;
            LivingEntity npc = instances.findEntity(instance).orElse(null);
            Location location = instance.getLocation();
            if (npc == null || location.getWorld() == null)
                continue;
            location.getWorld()
                    .getNearbyEntities(location, ITEM_PICKUP_HORIZONTAL_RANGE, ITEM_PICKUP_VERTICAL_RANGE,
                            ITEM_PICKUP_HORIZONTAL_RANGE, entity -> entity instanceof Item)
                    .stream().map(entity -> (Item) entity)
                    .sorted(Comparator.comparingDouble(item -> item.getLocation().distanceSquared(location)))
                    .forEach(item -> pickUpItem(instance, npc, item));
        }
    }

    private void pickUpItem(NpcInstance instance, LivingEntity npc, Item item) {
        if (!item.isValid() || item.getPickupDelay() > 0)
            return;
        UUID owner = item.getOwner();
        if (owner != null && !owner.equals(npc.getUniqueId()))
            return;

        Inventory carried = carriedInventory(instance.getInventoryContents());
        ItemStack offered = item.getItemStack().clone();
        Map<Integer, ItemStack> leftovers = carried.addItem(offered);
        int remaining = leftovers.values().stream().mapToInt(ItemStack::getAmount).sum();
        int pickedUp = item.getItemStack().getAmount() - remaining;
        if (pickedUp <= 0)
            return;

        EntityPickupItemEvent event = new EntityPickupItemEvent(npc, item, remaining);
        Bukkit.getPluginManager().callEvent(event);
        if (event.isCancelled())
            return;

        updateInventory(instance, carriedContents(carried), item);
        if (remaining == 0) {
            item.remove();
        } else {
            ItemStack leftover = item.getItemStack().clone();
            leftover.setAmount(remaining);
            item.setItemStack(leftover);
        }
        npc.getWorld().playSound(npc.getLocation(), Sound.ENTITY_ITEM_PICKUP, 0.2f, 1.0f);
    }

    private boolean isFollowTarget(NpcInstance instance, Player player) {
        return player != null && player.isOnline() && player.getWorld() == instance.getLocation().getWorld();
    }

    private void tickProximity() {
        Set<ProximityKey> nowNearby = new HashSet<>();
        Set<ProximityKey> evaluated = new HashSet<>();
        Map<UUID, NpcInstance> activeInstances = new HashMap<>();
        for (NpcInstance instance : instances.findActive()) {
            activeInstances.put(instance.getId(), instance);
            Location npcLocation = instance.getLocation();
            if (npcLocation.getWorld() == null) {
                continue;
            }
            for (Player player : Bukkit.getOnlinePlayers()) {
                ProximityKey key = new ProximityKey(instance.getId(), player.getUniqueId());
                evaluated.add(key);
                boolean wasNearby = nearbyPlayers.contains(key);
                double range = wasNearby ? LEAVE_RANGE_SQUARED : APPROACH_RANGE_SQUARED;
                boolean withinRange = player.getWorld() == npcLocation.getWorld()
                        && player.getLocation().distanceSquared(npcLocation) <= range;
                if (withinRange == wasNearby) {
                    if (wasNearby) {
                        nowNearby.add(key);
                    }
                    continue;
                }
                if (isProximityCoolingDown(key)) {
                    // Preserve the last logical state and retry after the
                    // debounce. This prevents NPC movement caused by the first
                    // action from immediately firing its opposite event.
                    if (wasNearby) {
                        nowNearby.add(key);
                    }
                    continue;
                }
                markProximityTransition(key);
                if (withinRange) {
                    nowNearby.add(key);
                    trigger(BehaviourEvent.PLAYER_APPROACH, instance, player);
                } else {
                    trigger(BehaviourEvent.PLAYER_LEAVES, instance, player);
                }
            }
        }
        for (ProximityKey key : nearbyPlayers) {
            if (evaluated.contains(key)) {
                continue;
            }
            NpcInstance instance = activeInstances.get(key.instanceId());
            if (instance == null) {
                continue;
            }
            if (isProximityCoolingDown(key)) {
                nowNearby.add(key);
            } else {
                markProximityTransition(key);
                trigger(BehaviourEvent.PLAYER_LEAVES, instance, Bukkit.getPlayer(key.playerId()));
            }
        }
        nearbyPlayers.clear();
        nearbyPlayers.addAll(nowNearby);
        proximityCooldownUntilTick.entrySet()
                .removeIf(entry -> entry.getValue() <= currentTick && !nearbyPlayers.contains(entry.getKey()));
    }

    private boolean isProximityCoolingDown(ProximityKey key) {
        return currentTick < proximityCooldownUntilTick.getOrDefault(key, 0L);
    }

    private void markProximityTransition(ProximityKey key) {
        if (proximityCooldownTicks > 0L) {
            proximityCooldownUntilTick.put(key, currentTick + proximityCooldownTicks);
        }
    }

    private void sendDialog(BehaviourEvent event, NpcInstance instance, NpcDefinition definition, String line,
            Entity actor) {
        if (line == null) {
            return;
        }
        List<Component> messages = UiText.npcDialogMessages(definition.getDisplayName(), line,
                definition.getColor().textColor());
        if ((event == BehaviourEvent.PLAYER_APPROACH || event == BehaviourEvent.PLAYER_LEAVES)
                && actor instanceof Player player && player.isOnline()) {
            messages.forEach(player::sendMessage);
            return;
        }
        Location location = instance.getLocation();
        for (Player player : Bukkit.getOnlinePlayers()) {
            if (player.getWorld() == location.getWorld()
                    && player.getLocation().distanceSquared(location) <= DIALOG_RANGE_SQUARED) {
                messages.forEach(player::sendMessage);
            }
        }
    }

    /**
     * {@code scripted}: a Send Dialog line, which the speaker's AI has not noted
     * yet.
     */
    private void npcSpoke(NpcInstance instance, NpcDefinition definition, String line, boolean scripted) {
        if (conversationService != null)
            conversationService.npcSpoke(instance, definition, line, scripted);
    }

    private String placeholders(String value, NpcInstance instance, NpcDefinition definition, Entity actor) {
        return value.replace("%npc%", definition.getDisplayName()).replace("%instance%", instance.getId().toString())
                .replace("%player%", actor instanceof Player player ? player.getName() : "");
    }

    private record ProximityKey(UUID instanceId, UUID playerId) {

    }

    private static final class FollowState {

        private UUID playerId;
        private Location navigationTarget;
        private int repathTicks;
        private boolean moving;
    }

    private enum AiInteractionKind {
        SWITCH, TAKE_FROM_CONTAINER, STORE_IN_CONTAINER
    }

    /**
     * {@code item} and {@code amount} narrow a container transfer; null means any
     * item / all of it.
     */
    private record AiInteraction(AiInteractionKind kind, Location blockLocation, List<Location> navigationTargets,
            int destinationIndex, Material item, Integer amount) {
        private Location navigationTarget() {
            return navigationTargets.get(destinationIndex);
        }

        private AiInteraction nextDestination() {
            return new AiInteraction(kind, blockLocation, navigationTargets, destinationIndex + 1, item, amount);
        }
    }

    private record AiInteractionRequest(AiInteractionKind kind, Location blockLocation, Material item, Integer amount) {
        private AiInteractionRequest {
            blockLocation = blockLocation == null ? null : blockLocation.clone();
        }
    }
}
