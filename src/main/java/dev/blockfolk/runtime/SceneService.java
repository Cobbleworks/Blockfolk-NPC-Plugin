package dev.blockfolk.runtime;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.BooleanSupplier;
import java.util.function.Function;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitTask;

import dev.blockfolk.model.ActionLocation;
import dev.blockfolk.model.BehaviourAction;
import dev.blockfolk.model.BehaviourEvent;
import dev.blockfolk.model.DayPeriod;
import dev.blockfolk.model.NpcDefinition;
import dev.blockfolk.model.NpcInstance;
import dev.blockfolk.model.Scene;
import dev.blockfolk.model.SceneBeat;
import dev.blockfolk.model.SceneBeatAdvance;
import dev.blockfolk.model.SceneEnding;
import dev.blockfolk.model.SceneRole;
import dev.blockfolk.model.SceneTrigger;
import dev.blockfolk.model.StoredLocation;
import dev.blockfolk.repository.NpcDefinitionRepository;
import dev.blockfolk.repository.SceneRepository;
import dev.blockfolk.util.UiText;

/**
 * Runs scenes: casts their roles, plays the scene's beats one after another
 * (every role's actions of a beat at the same time), watches triggers and
 * endings, and hands the NPCs back to their normal routine afterwards. The cast
 * is held from the first beat to the last, so a started scene plays through.
 *
 * <p>
 * An NPC plays in one scene at a time. A scene that cannot cast a required role
 * is skipped instead of half-playing, and administrators get a short chat
 * message saying why.
 */
public final class SceneService {

    private static final long TICK_INTERVAL = 10L;
    /**
     * How long a scene waits for the chunks of its NPCs to load before it starts
     * without them.
     */
    private static final long LOAD_TIMEOUT_TICKS = 10L * 20L;
    /** Scenes that end after their last beat stop after this long anyway. */
    private static final long BEATS_FINISHED_LIMIT_TICKS = 30L * 60L * 20L;
    /** Wrap-up actions that never finish are cut off after this long. */
    private static final long WRAP_UP_LIMIT_TICKS = 5L * 60L * 20L;
    /** The same skip reason is announced at most once per this many ticks. */
    private static final long SKIP_NOTICE_THROTTLE_TICKS = 60L * 20L;
    private static final double SNOW_TEMPERATURE = 0.15;

    private final Plugin plugin;
    private final SceneRepository scenes;
    private final NpcDefinitionRepository definitions;
    private final NpcInstanceRegistry instances;
    private final NpcBehaviourService behaviour;
    private final boolean notifySkips;
    private NpcCombatService combatService;
    private NpcChunkLoadService chunkLoader;
    /** Scenes waiting for NPCs in unloaded chunks to load, by scene key. */
    private final Map<String, PendingStart> pending = new LinkedHashMap<>();
    /** Instances this service asked {@link #chunkLoader} to keep loaded. */
    private final Set<UUID> pinned = new HashSet<>();
    private Function<String, Optional<ActionLocation>> locationResolver = ignored -> Optional.empty();
    private final Map<String, ActiveScene> active = new LinkedHashMap<>();
    private final Map<UUID, ActiveScene> castOf = new HashMap<>();
    private final Map<String, Long> cooldownUntilTick = new HashMap<>();
    private final Map<UUID, Long> lastWorldTimes = new HashMap<>();
    private final Map<UUID, Weather> lastWeather = new HashMap<>();
    private final Map<String, Set<UUID>> playersInside = new HashMap<>();
    private final Map<String, Long> skipNoticeUntilTick = new HashMap<>();
    private final Map<String, Skip> lastSkips = new HashMap<>();
    /**
     * Where each NPC stood when a scene took it, and how it was. A scene that takes
     * it on straight away keeps the first entry, so a chain of scenes ends where
     * the first began.
     */
    private final Map<UUID, Origin> origins = new HashMap<>();
    /** NPCs let go since the last tick, and the tick before, that go back. */
    private Set<UUID> leavingNow = new HashSet<>();
    private Set<UUID> leavingBefore = new HashSet<>();
    private double returnTeleportDistance = 48;
    private boolean stopping;
    private BukkitTask task;
    private long tick;

    public SceneService(Plugin plugin, SceneRepository scenes, NpcDefinitionRepository definitions,
            NpcInstanceRegistry instances, NpcBehaviourService behaviour, boolean notifySkips) {
        this.plugin = plugin;
        this.scenes = scenes;
        this.definitions = definitions;
        this.instances = instances;
        this.behaviour = behaviour;
        this.notifySkips = notifySkips;
    }

    public void setCombatService(NpcCombatService combatService) {
        this.combatService = combatService;
    }

    /**
     * Lets scenes cast NPCs whose chunks are not loaded: their chunks load in the
     * background before the scene starts, and stay loaded while they play a role.
     */
    public void setChunkLoader(NpcChunkLoadService chunkLoader) {
        this.chunkLoader = chunkLoader;
    }

    /**
     * How far, in blocks, an NPC without wrap-up actions walks back after a scene;
     * farther away it is teleported.
     */
    public void setReturnTeleportDistance(double blocks) {
        this.returnTeleportDistance = Math.max(0, blocks);
    }

    public void setLocationResolver(Function<String, Optional<ActionLocation>> locationResolver) {
        this.locationResolver = locationResolver == null ? ignored -> Optional.empty() : locationResolver;
    }

    public void start() {
        stop();
        task = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, TICK_INTERVAL, TICK_INTERVAL);
    }

    public void stop() {
        if (task != null)
            task.cancel();
        task = null;
        stopping = true;
        for (ActiveScene scene : List.copyOf(active.values()))
            forceEnd(scene);
        stopping = false;
        active.clear();
        castOf.clear();
        pending.clear();
        List.copyOf(pinned).forEach(this::unpin);
        // Put NPCs back before their positions are saved.
        origins.forEach((id, origin) -> instances.findById(id).ifPresent(instance -> sendBack(instance, origin, true)));
        origins.clear();
        leavingNow.clear();
        leavingBefore.clear();
        lastWorldTimes.clear();
        lastWeather.clear();
        playersInside.clear();
    }

    // ---------------------------------------------------------------- queries

    public boolean isRunning(String sceneKey) {
        return Scene.tryKey(sceneKey).map(active::containsKey).orElse(false);
    }

    /** Whether the instance currently plays a role, including its wrap-up. */
    public boolean isCast(NpcInstance instance) {
        return castOf.containsKey(instance.getId());
    }

    /**
     * An opaque token for the scene run the instance plays in, or null. Each run
     * has its own, so a routine can tell whether a scene took the NPC over since it
     * started.
     */
    public Object sceneToken(NpcInstance instance) {
        return castOf.get(instance.getId());
    }

    /** A one-line state for menus, such as "Running for 2 min (3 NPCs)". */
    public String status(String sceneKey) {
        ActiveScene scene = active.get(sceneKey);
        if (scene == null) {
            long remaining = cooldownUntilTick.getOrDefault(sceneKey, 0L) - tick;
            return remaining > 0 ? "Cooling down (" + duration(remaining) + " left)" : "Not running";
        }
        String phase = scene.phase == Phase.WRAPPING_UP
                ? "Wrapping up"
                : scene.scriptDone ? "Running, every beat done," : "Running beat " + beatLabel(scene) + ",";
        return phase + " for " + duration(tick - scene.startTick) + " (" + scene.members.size()
                + (scene.members.size() == 1 ? " NPC)" : " NPCs)");
    }

    /**
     * The id of the beat the scene plays now; empty when it is not running, every
     * beat is done, or it is wrapping up.
     */
    public Optional<String> currentBeat(String sceneKey) {
        ActiveScene scene = active.get(sceneKey);
        if (scene == null || scene.phase != Phase.RUNNING || scene.scriptDone || scene.beat == null)
            return Optional.empty();
        return Optional.of(scene.beat.getId());
    }

    private static String beatLabel(ActiveScene scene) {
        return (scene.beatIndex + 1) + "/" + scene.scene.getBeats().size();
    }

    /** Why the scene was skipped the last time, if it was skipped since startup. */
    public Optional<String> lastSkip(String sceneKey) {
        Skip skip = lastSkips.get(sceneKey);
        if (skip == null)
            return Optional.empty();
        return Optional.of(skip.reason() + " (" + duration(tick - skip.tick()) + " ago)");
    }

    /**
     * Whether the instance plays in a scene that keeps AI quiet: its lines start no
     * AI replies, it answers no other NPC, and its preset's AI Trigger actions
     * wait. Holds during the wrap-up too.
     */
    public boolean suppressesAi(NpcInstance instance) {
        ActiveScene scene = castOf.get(instance.getId());
        return scene != null && !scene.scene.triggersAiBehaviour();
    }

    /** The scene the instance plays in, if any. */
    public Optional<String> sceneOf(NpcInstance instance) {
        ActiveScene scene = castOf.get(instance.getId());
        return scene == null ? Optional.empty() : Optional.of(scene.scene.getDisplayName());
    }

    /** The id of the role the instance plays, if it plays one. */
    public Optional<String> roleOf(NpcInstance instance) {
        ActiveScene scene = castOf.get(instance.getId());
        Member member = scene == null ? null : scene.members.get(instance.getId());
        return member == null ? Optional.empty() : Optional.of(member.role.getId());
    }

    /**
     * The NPC playing {@code roleId} in the same scene as {@code instance}, if both
     * are cast in it.
     */
    public Optional<NpcInstance> castmate(NpcInstance instance, String roleId) {
        ActiveScene scene = castOf.get(instance.getId());
        if (scene == null || roleId == null)
            return Optional.empty();
        return scene.members.values().stream().filter(member -> member.role.getId().equals(roleId))
                .map(member -> member.instance).findFirst();
    }

    /**
     * Makes {@code player} the scene's player when nobody started it, so later
     * beats talk to the player who took up its task.
     */
    public void adoptPlayer(NpcInstance instance, Player player) {
        ActiveScene scene = castOf.get(instance.getId());
        if (scene != null && player != null && !(scene.actor() instanceof Player))
            scene.actorId = player.getUniqueId();
    }

    /** Whether the run behind a {@link #sceneToken} token still plays its beats. */
    public boolean isRunActive(Object token) {
        return token instanceof ActiveScene scene && scene.phase == Phase.RUNNING
                && active.get(scene.scene.getKey()) == scene;
    }

    /** The display name of the scene behind a {@link #sceneToken} token. */
    public Optional<String> runName(Object token) {
        return token instanceof ActiveScene scene ? Optional.of(scene.scene.getDisplayName()) : Optional.empty();
    }

    /** The key of the scene behind a {@link #sceneToken} token. */
    public Optional<String> runKey(Object token) {
        return token instanceof ActiveScene scene ? Optional.of(scene.scene.getKey()) : Optional.empty();
    }

    /**
     * Ends the run behind a {@link #sceneToken} token at once, without wrap-up, for
     * example because its player dismissed its task.
     */
    public boolean cancelRun(Object token) {
        if (!(token instanceof ActiveScene scene) || active.get(scene.scene.getKey()) != scene)
            return false;
        forceEnd(scene);
        return true;
    }

    /**
     * How long the run behind a {@link #sceneToken} token, or its current beat,
     * still has: "2:05", "until evening", or empty when it waits for its actions.
     */
    public Optional<String> timeLeft(Object token) {
        if (!isRunActive(token))
            return Optional.empty();
        ActiveScene scene = (ActiveScene) token;
        Long ticks = null;
        if (!scene.scriptDone && scene.beat != null && scene.beat.getAdvance() == SceneBeatAdvance.AFTER_TIME)
            ticks = scene.beat.getSeconds() * 20L - (tick - scene.beatStartTick);
        if (scene.scene.getEnding() == SceneEnding.DURATION) {
            long sceneTicks = scene.scene.getDurationSeconds() * 20L - (tick - scene.startTick);
            ticks = ticks == null ? sceneTicks : Math.min(ticks, sceneTicks);
        }
        if (ticks != null)
            return Optional.of(clock(ticks));
        if (scene.scene.getEnding() == SceneEnding.TIME_OF_DAY)
            return Optional.of("until " + scene.scene.getEndPeriod().lowerName());
        return Optional.empty();
    }

    private static String clock(long ticks) {
        long seconds = Math.max(0L, (ticks + 19L) / 20L);
        long minutes = seconds / 60;
        return minutes >= 60
                ? minutes / 60 + ":" + String.format(java.util.Locale.ROOT, "%02d:%02d", minutes % 60, seconds % 60)
                : minutes + ":" + String.format(java.util.Locale.ROOT, "%02d", seconds % 60);
    }

    /**
     * What an AI-controlled NPC should know about the scene it plays in: its name,
     * description, whether it is ending, who else takes part, and how far the scene
     * got. Empty when the instance plays no scene.
     */
    public Optional<String> aiContext(NpcInstance instance) {
        ActiveScene scene = castOf.get(instance.getId());
        if (scene == null)
            return Optional.empty();
        StringBuilder out = new StringBuilder();
        out.append("Name: ").append(scene.scene.getDisplayName()).append('\n');
        out.append("Phase: ").append(scene.phase == Phase.RUNNING ? "playing" : "ending (wrapping up)").append('\n');
        if (!scene.scene.getDescription().isBlank())
            out.append("Description:\n").append(scene.scene.getDescription()).append('\n');
        List<String> others = new ArrayList<>();
        for (Member member : scene.members.values()) {
            if (member.instance.getId().equals(instance.getId()))
                continue;
            others.add(definitions.find(member.instance.getDefinitionKey()).map(NpcDefinition::getDisplayName)
                    .orElse(member.instance.getDefinitionKey()));
        }
        out.append("Others in the scene: ").append(others.isEmpty() ? "nobody" : String.join(", ", others));
        out.append('\n');
        if (scene.phase == Phase.RUNNING && scene.scene.getBeats().size() > 1)
            out.append("Progress: ")
                    .append(scene.scriptDone
                            ? "every beat is done"
                            : "beat " + (scene.beatIndex + 1) + " of " + scene.scene.getBeats().size())
                    .append('\n');
        return Optional.of(out.toString());
    }

    // ------------------------------------------------------- starting/stopping

    /**
     * Starts a scene by hand. Cooldown and chance only apply to triggers; skip
     * reasons are sent to {@code requester}.
     */
    public boolean startManually(String sceneKey, CommandSender requester, Entity actor) {
        Scene scene = scenes.find(sceneKey).orElse(null);
        if (scene == null) {
            if (requester != null)
                requester.sendMessage(UiText.error("Unknown scene: " + sceneKey));
            return false;
        }
        return tryStart(scene, actor, requester, false, null);
    }

    /**
     * Start Scene action. Runs a tick later so the calling actions can finish
     * first.
     */
    public void startFromAction(String sceneKey, Entity actor) {
        if (sceneKey == null)
            return;
        Bukkit.getScheduler().runTask(plugin, () -> {
            Scene scene = scenes.find(sceneKey).orElse(null);
            if (scene == null) {
                plugin.getLogger().warning(() -> "A Start Scene action names the unknown scene '" + sceneKey + "'.");
                return;
            }
            if (active.containsKey(scene.getKey()) || pending.containsKey(scene.getKey()))
                return;
            tryStart(scene, actor, null, true, null);
        });
    }

    /**
     * Ends a running scene: the first stop runs every role's wrap-up, a second stop
     * during the wrap-up releases the NPCs at once.
     */
    public boolean stop(String sceneKey, CommandSender requester) {
        PendingStart waiting = Scene.tryKey(sceneKey).map(pending::remove).orElse(null);
        if (waiting != null) {
            waiting.loading().forEach(this::unpin);
            if (requester != null)
                requester.sendMessage(
                        UiText.success("Scene '" + waiting.scene().getDisplayName() + "' will not start."));
            return true;
        }
        ActiveScene scene = Scene.tryKey(sceneKey).map(active::get).orElse(null);
        if (scene == null) {
            if (requester != null)
                requester.sendMessage(UiText.warning("That scene is not running."));
            return false;
        }
        if (scene.phase == Phase.RUNNING) {
            beginWrapUp(scene);
            if (requester != null)
                requester.sendMessage(UiText.success("Scene '" + scene.scene.getDisplayName()
                        + "' is ending; its roles run their wrap-up actions. Stop again to end it now."));
        } else {
            forceEnd(scene);
            if (requester != null)
                requester.sendMessage(UiText.success("Scene '" + scene.scene.getDisplayName() + "' ended."));
        }
        return true;
    }

    /** Stop Scene action: like a first stop. */
    public void stopFromAction(String sceneKey) {
        ActiveScene scene = Scene.tryKey(sceneKey).map(active::get).orElse(null);
        if (scene != null && scene.phase == Phase.RUNNING)
            Bukkit.getScheduler().runTask(plugin, () -> {
                if (scene.phase == Phase.RUNNING && active.get(scene.scene.getKey()) == scene)
                    beginWrapUp(scene);
            });
    }

    /** Ends a scene immediately, for example because it was deleted. */
    public void forceStop(String sceneKey) {
        PendingStart waiting = pending.remove(sceneKey);
        if (waiting != null)
            waiting.loading().forEach(this::unpin);
        ActiveScene scene = active.get(sceneKey);
        if (scene != null)
            forceEnd(scene);
    }

    /**
     * Casts and begins the scene. {@code world} limits the cast to NPCs in that
     * world (the world whose time, weather, or area started it); null casts NPCs
     * from every world.
     */
    private boolean tryStart(Scene scene, Entity actor, CommandSender requester, boolean automatic, World world) {
        if (active.containsKey(scene.getKey()) || pending.containsKey(scene.getKey())) {
            if (requester != null)
                requester.sendMessage(UiText.warning("Scene '" + scene.getDisplayName() + "' is already "
                        + (active.containsKey(scene.getKey()) ? "running." : "starting.")));
            return false;
        }
        if (scene.getRoles().isEmpty()) {
            skip(scene, "it has no roles yet", requester, automatic);
            return false;
        }
        List<StoredLocation> anchors = anchors(scene, actor, world);
        Casting casting = cast(scene, world, anchors, chunkLoader != null);
        if (casting.reason() != null) {
            skip(scene, casting.reason(), requester, automatic);
            return false;
        }
        if (!casting.unloaded().isEmpty()) {
            Set<UUID> loading = new HashSet<>();
            casting.unloaded().forEach(instance -> loading.add(instance.getId()));
            pending.put(scene.getKey(), new PendingStart(scene.getKey(), scene, actor, requester, automatic, world,
                    anchors, tick + LOAD_TIMEOUT_TICKS, loading));
            pin(loading);
            if (requester != null)
                requester.sendMessage(
                        UiText.success("Loading " + loading.size() + (loading.size() == 1 ? " NPC" : " NPCs")
                                + " for scene '" + scene.getDisplayName() + "'; it starts once they are there."));
            return true;
        }
        begin(scene, casting.members(), actor, world);
        if (requester != null)
            requester.sendMessage(UiText.success("Started scene '" + scene.getDisplayName() + "' with "
                    + casting.members().size() + (casting.members().size() == 1 ? " NPC." : " NPCs.")));
        return true;
    }

    /** Automatic triggers respect the scene's chance and cooldown silently. */
    private void trigger(Scene scene, Entity actor, World world) {
        if (!scene.isEnabled() || active.containsKey(scene.getKey()) || pending.containsKey(scene.getKey()))
            return;
        if (tick < cooldownUntilTick.getOrDefault(scene.getKey(), 0L))
            return;
        if (scene.getChancePercent() < 100 && ThreadLocalRandom.current().nextInt(100) >= scene.getChancePercent())
            return;
        tryStart(scene, actor, null, true, world);
    }

    /**
     * One instance of a role's preset plays it: the free one nearest to
     * {@code anchors} (see {@link #anchors}), so an NPC with instances in several
     * places only plays where the scene happens. A role without a single free
     * instance skips the whole scene, so it never plays with a part missing.
     */
    private Casting cast(Scene scene, World world, List<StoredLocation> anchors, boolean includeUnloaded) {
        Set<String> castPresets = new HashSet<>();
        List<Member> members = new ArrayList<>();
        List<NpcInstance> unloaded = new ArrayList<>();
        Set<UUID> loadedIds = new HashSet<>();
        instances.findActive().forEach(instance -> loadedIds.add(instance.getId()));
        for (SceneRole role : scene.getRoles()) {
            if (role.getPresetKey() == null)
                return Casting.failed("one of its roles has no NPC preset");
            NpcDefinition definition = definitions.find(role.getPresetKey()).orElse(null);
            if (definition == null)
                return Casting
                        .failed("the NPC preset '" + role.getPresetKey() + "' of one of its roles no longer exists");
            String name = definition.getDisplayName();
            if (!castPresets.add(definition.getKey()))
                return Casting
                        .failed(name + " plays two roles in this scene; an NPC plays one role per scene, so remove"
                                + " the extra role and give its actions to the other one");
            List<NpcInstance> loaded = instances.findActive().stream()
                    .filter(instance -> instance.getDefinitionKey().equals(definition.getKey()))
                    .filter(instance -> world == null || world.equals(instances.currentLocation(instance).getWorld()))
                    .toList();
            List<NpcInstance> elsewhere = includeUnloaded
                    ? instances.findAll().stream()
                            .filter(instance -> instance.getDefinitionKey().equals(definition.getKey()))
                            .filter(instance -> !instance.isAwaitingRespawn() && !loadedIds.contains(instance.getId()))
                            .filter(instance -> world == null
                                    || instance.getStoredLocation().worldName().equals(world.getName()))
                            .toList()
                    : List.of();
            if (loaded.isEmpty() && elsewhere.isEmpty()) {
                boolean awaitingRespawn = instances.findAll().stream()
                        .anyMatch(instance -> instance.getDefinitionKey().equals(definition.getKey())
                                && instance.isAwaitingRespawn()
                                && (world == null || instance.getStoredLocation().worldName().equals(world.getName())));
                return Casting.failed("no " + name + " is loaded" + (world != null ? " in " + world.getName() : "")
                        + (awaitingRespawn ? " (waiting for respawn)" : " (not spawned, or its chunk is not loaded)"));
            }
            List<NpcInstance> candidates = java.util.stream.Stream.concat(loaded.stream(), elsewhere.stream())
                    .toList();
            NpcInstance nearest = null;
            double nearestDistance = Double.POSITIVE_INFINITY;
            for (NpcInstance instance : candidates) {
                if (blocker(instance) != null)
                    continue;
                StoredLocation where = loadedIds.contains(instance.getId())
                        ? StoredLocation.from(instances.currentLocation(instance))
                        : instance.getStoredLocation();
                double distance = distanceSquared(where, anchors);
                if (nearest == null || distance < nearestDistance) {
                    nearest = instance;
                    nearestDistance = distance;
                }
            }
            if (nearest == null)
                return Casting.failed(name + " " + blocker(candidates.getFirst()));
            if (loadedIds.contains(nearest.getId()))
                members.add(new Member(nearest, role));
            else
                unloaded.add(nearest);
        }
        return new Casting(members, unloaded, null);
    }

    /**
     * Where the scene plays, to cast the instances nearest to it: the centre of
     * its Player Enters area while that trigger is on, otherwise the player or
     * NPC that started it, otherwise every player online in {@code world} (every
     * world when null), so the scene plays where someone can see it. Empty when
     * none of those exist; then the first free instance plays.
     */
    private List<StoredLocation> anchors(Scene scene, Entity actor, World world) {
        if (scene.hasTrigger(SceneTrigger.PLAYER_ENTERS)) {
            Location center = areaCenter(scene).orElse(null);
            if (center != null && (world == null || world.equals(center.getWorld())))
                return List.of(StoredLocation.from(center));
        }
        Location actorLocation = actor == null ? null : actor.getLocation();
        if (actorLocation != null)
            return List.of(StoredLocation.from(actorLocation));
        if (Bukkit.getServer() == null)
            return List.of();
        Collection<? extends Player> players = world != null ? world.getPlayers() : Bukkit.getOnlinePlayers();
        return players.stream().filter(player -> player.getGameMode() != org.bukkit.GameMode.SPECTATOR)
                .map(Player::getLocation).filter(java.util.Objects::nonNull).map(StoredLocation::from).toList();
    }

    /** Squared distance to the closest anchor; other worlds count as infinitely far. */
    private static double distanceSquared(StoredLocation where, List<StoredLocation> anchors) {
        double closest = Double.POSITIVE_INFINITY;
        for (StoredLocation anchor : anchors) {
            if (!anchor.worldName().equals(where.worldName()))
                continue;
            double dx = anchor.x() - where.x();
            double dy = anchor.y() - where.y();
            double dz = anchor.z() - where.z();
            closest = Math.min(closest, dx * dx + dy * dy + dz * dz);
        }
        return closest;
    }

    /** Why the instance cannot join a scene now, or null when it is free. */
    private String blocker(NpcInstance instance) {
        ActiveScene scene = castOf.get(instance.getId());
        if (scene != null)
            return "is busy in scene '" + scene.scene.getDisplayName() + "'";
        if (combatService != null && combatService.isEngaged(instance))
            return "is in combat";
        if (behaviour.isBooked(instance))
            return "is busy with " + behaviour.bookedBy(instance).getName();
        return null;
    }

    private void begin(Scene scene, List<Member> members, Entity actor, World triggerWorld) {
        // Time-of-day and weather endings follow the world it started in, or the
        // world of its first NPC.
        World world = triggerWorld != null
                ? triggerWorld
                : instances.currentLocation(members.getFirst().instance).getWorld();
        ActiveScene running = new ActiveScene(scene, tick, world, actor);
        active.put(scene.getKey(), running);
        lastSkips.remove(scene.getKey());
        for (Member member : members) {
            running.members.put(member.instance.getId(), member);
            castOf.put(member.instance.getId(), running);
            // An NPC still walking back from another scene keeps that spot.
            origins.computeIfAbsent(member.instance.getId(), id -> {
                Location returning = behaviour.sceneReturnTarget(member.instance);
                return new Origin(returning != null ? returning : instances.currentLocation(member.instance),
                        behaviour.captureSceneState(member.instance));
            });
            behaviour.interruptMovement(member.instance);
        }
        // A role is played to the end, even where no player is around to keep the
        // chunks loaded.
        pin(running.members.keySet());
        startBeat(running, 0);
    }

    private boolean isLive(ActiveScene scene, Member member, Run run) {
        return !run.cancelled && active.get(scene.scene.getKey()) == scene
                && scene.members.get(member.instance.getId()) == member;
    }

    // ----------------------------------------------------------------- beats

    /**
     * Starts the beat at {@code index}: actions still running from the previous
     * beat are cut off, and every role with actions in this beat starts them.
     */
    private void startBeat(ActiveScene scene, int index) {
        SceneBeat beat = scene.scene.getBeats().get(index);
        scene.beatIndex = index;
        scene.beat = beat;
        scene.beatStartTick = tick;
        scene.beatSerial++;
        int serial = scene.beatSerial;
        String detail = index == 0
                ? "The scene '" + scene.scene.getDisplayName() + "' started."
                : "The scene '" + scene.scene.getDisplayName() + "' moved on to beat " + (index + 1) + ".";
        // A row that finishes at once must not move the scene on while the
        // other rows of this beat are still being started.
        scene.startingBeat = true;
        for (Member member : List.copyOf(scene.members.values())) {
            cutRun(member);
            List<BehaviourAction> actions = beat.getActions(member.role.getId());
            member.beatDone = actions.isEmpty();
            if (actions.isEmpty())
                continue;
            Run run = new Run();
            member.run = run;
            behaviour.runSceneSequence(actions, member.instance, scene.actor(), detail,
                    () -> isLive(scene, member, run), () -> beatFinished(scene, member, run));
            if (scene.beatSerial != serial || active.get(scene.scene.getKey()) != scene) {
                scene.startingBeat = false;
                return;
            }
        }
        scene.startingBeat = false;
        if (beat.getAdvance() == SceneBeatAdvance.AFTER_TIME)
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                if (scene.beatSerial == serial)
                    advance(scene);
            }, beat.getSeconds() * 20L);
        checkBeatDone(scene);
    }

    /** Stops the member's running actions, if any. */
    private void cutRun(Member member) {
        if (member.run == null)
            return;
        member.run.cancelled = true;
        member.run = null;
        behaviour.interruptMovement(member.instance);
    }

    private void beatFinished(ActiveScene scene, Member member, Run run) {
        if (run.cancelled || member.run != run)
            return;
        member.run = null;
        member.beatDone = true;
        checkBeatDone(scene);
    }

    /** Moves on once the current beat's advance rule is met. */
    private void checkBeatDone(ActiveScene scene) {
        if (!isPlaying(scene) || scene.startingBeat)
            return;
        SceneBeat beat = scene.beat;
        boolean done = switch (beat.getAdvance()) {
            case EVERYONE_DONE -> scene.members.values().stream().allMatch(member -> member.beatDone);
            // Without the chosen role (removed, or its NPCs left), wait for everyone.
            case ROLE_DONE -> beat.getAdvanceRoleId() == null || scene.scene.findRole(beat.getAdvanceRoleId()).isEmpty()
                    ? scene.members.values().stream().allMatch(member -> member.beatDone)
                    : scene.members.values().stream()
                            .filter(member -> member.role.getId().equals(beat.getAdvanceRoleId()))
                            .allMatch(member -> member.beatDone);
            case AFTER_TIME, NEXT_BEAT_ONLY -> false;
        };
        if (done)
            advance(scene);
    }

    /**
     * Starts the next beat. After the last beat the scene ends if it ends after its
     * last beat, and otherwise holds its cast until its ending.
     */
    private void advance(ActiveScene scene) {
        if (!isPlaying(scene))
            return;
        int next = scene.beatIndex + 1;
        if (next < scene.scene.getBeats().size()) {
            startBeat(scene, next);
            return;
        }
        scene.scriptDone = true;
        scene.beatSerial++;
        for (Member member : scene.members.values()) {
            cutRun(member);
            member.beatDone = true;
        }
        if (scene.scene.getEnding() == SceneEnding.BEATS_FINISHED)
            beginWrapUp(scene);
    }

    /** Whether the scene still works through its beats. */
    private boolean isPlaying(ActiveScene scene) {
        return scene.phase == Phase.RUNNING && !scene.scriptDone && scene.beat != null
                && active.get(scene.scene.getKey()) == scene;
    }

    /**
     * Next Beat action: the instance's scene moves on to its next beat, cutting off
     * what still runs in the current one. Runs a tick later so the calling actions
     * finish first; several Next Beat actions in the same beat move on only once.
     */
    public void nextBeat(NpcInstance instance) {
        ActiveScene scene = castOf.get(instance.getId());
        if (scene == null || !isPlaying(scene))
            return;
        int serial = scene.beatSerial;
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (scene.beatSerial == serial)
                advance(scene);
        });
    }

    /**
     * Whether the member has nothing left to do in the script: it finished the
     * current beat and has no actions in a later one.
     */
    private static boolean partDone(ActiveScene scene, Member member) {
        if (scene.scriptDone)
            return true;
        if (!member.beatDone)
            return false;
        List<SceneBeat> beats = scene.scene.getBeats();
        for (int index = scene.beatIndex + 1; index < beats.size(); index++) {
            if (beats.get(index).hasActions(member.role.getId()))
                return false;
        }
        return true;
    }

    private void beginWrapUp(ActiveScene scene) {
        if (scene.phase != Phase.RUNNING)
            return;
        scene.phase = Phase.WRAPPING_UP;
        scene.wrapUpTick = tick;
        scene.beatSerial++;
        String detail = "The scene '" + scene.scene.getDisplayName() + "' ended.";
        for (Member member : List.copyOf(scene.members.values())) {
            if (member.run != null) {
                member.run.cancelled = true;
                member.run = null;
                behaviour.interruptMovement(member.instance);
            }
            List<BehaviourAction> wrapUp = member.role.getWrapUp();
            if (wrapUp.isEmpty()) {
                release(scene, member);
                continue;
            }
            // Before the wrap-up, so whatever its actions set stays.
            restoreState(member.instance, origins.remove(member.instance.getId()));
            Run run = new Run();
            member.run = run;
            behaviour.runSceneSequence(wrapUp, member.instance, scene.actor(), detail, () -> isLive(scene, member, run),
                    () -> {
                        if (!run.cancelled && member.run == run)
                            release(scene, member);
                    });
        }
        if (scene.members.isEmpty())
            finish(scene);
    }

    private void forceEnd(ActiveScene scene) {
        scene.phase = Phase.WRAPPING_UP;
        for (Member member : List.copyOf(scene.members.values())) {
            if (member.run != null) {
                member.run.cancelled = true;
                behaviour.interruptMovement(member.instance);
            }
            release(scene, member);
        }
        finish(scene);
    }

    private void release(ActiveScene scene, Member member) {
        release(scene, member, true);
    }

    /**
     * Lets the member go. Without wrap-up actions it goes back to where the scene
     * found it, unless {@code present} is false (it despawned or unloaded).
     */
    private void release(ActiveScene scene, Member member, boolean present) {
        member.run = null;
        scene.members.remove(member.instance.getId());
        castOf.remove(member.instance.getId(), scene);
        leave(member, present);
        if (scene.members.isEmpty() && active.get(scene.scene.getKey()) == scene)
            finish(scene);
    }

    /**
     * A role with wrap-up actions decides itself where its NPC ends up. Without
     * them the NPC goes back, but only on the tick after next, so a scene that
     * takes it on straight away (Start Scene runs a tick later) keeps it where it
     * is; it then goes back after that scene.
     */
    private void leave(Member member, boolean present) {
        UUID id = member.instance.getId();
        if (!present || !member.role.getWrapUp().isEmpty()) {
            // Already gone once the wrap-up started.
            restoreState(member.instance, origins.remove(id));
            unpin(id);
            return;
        }
        // While stopping, stop() puts everyone back at once.
        if (stopping)
            return;
        leavingBefore.remove(id);
        leavingNow.add(id);
    }

    /**
     * Sends back the NPCs let go before the last tick that no scene took on since.
     * Runs every scene tick.
     */
    void sendBackLeavers() {
        for (UUID id : leavingBefore) {
            if (castOf.containsKey(id))
                continue;
            Origin origin = origins.remove(id);
            if (origin != null)
                instances.findById(id).ifPresent(instance -> sendBack(instance, origin, false));
            unpin(id);
        }
        leavingBefore = leavingNow;
        leavingNow = new HashSet<>();
    }

    /** Undoes what the scene changed on the NPC and has it go back. */
    private void sendBack(NpcInstance instance, Origin origin, boolean instantly) {
        restoreState(instance, origin);
        behaviour.returnAfterScene(instance, origin.location(), origin.state().pose(), returnTeleportDistance,
                instantly);
    }

    /** Puts back the walk speed and fight options the NPC had before the scene. */
    private void restoreState(NpcInstance instance, Origin origin) {
        // A removed NPC has nothing left to put back.
        if (origin != null && instances.findById(instance.getId()).isPresent())
            behaviour.restoreSceneState(instance, origin.state());
    }

    private void finish(ActiveScene scene) {
        if (active.get(scene.scene.getKey()) != scene)
            return;
        active.remove(scene.scene.getKey());
        scene.members.keySet().forEach(id -> castOf.remove(id, scene));
        scene.members.clear();
        if (scene.scene.getCooldownSeconds() > 0)
            cooldownUntilTick.put(scene.scene.getKey(), tick + scene.scene.getCooldownSeconds() * 20L);
    }

    /**
     * Starts the scenes whose NPCs finished loading. After
     * {@link #LOAD_TIMEOUT_TICKS} a scene starts with the NPCs that did load, or is
     * skipped when a role has none.
     */
    private void startLoadedScenes() {
        if (pending.isEmpty())
            return;
        Set<UUID> loadedIds = new HashSet<>();
        instances.findActive().forEach(instance -> loadedIds.add(instance.getId()));
        for (PendingStart start : List.copyOf(pending.values())) {
            boolean ready = loadedIds.containsAll(start.loading());
            if (!ready && tick < start.deadline())
                continue;
            pending.remove(start.key());
            Scene scene = scenes.find(start.key()).orElse(null);
            Casting casting = scene == null
                    ? Casting.failed("it was deleted")
                    : cast(scene, start.world(), start.anchors(), false);
            Set<UUID> cast = new HashSet<>();
            casting.members().forEach(member -> cast.add(member.instance.getId()));
            start.loading().stream().filter(id -> !cast.contains(id)).forEach(this::unpin);
            if (scene == null)
                continue;
            if (casting.reason() != null) {
                skip(scene, casting.reason() + (ready ? "" : " (its chunk did not load in time)"), start.requester(),
                        start.automatic());
                continue;
            }
            begin(scene, casting.members(), start.actor(), start.world());
            if (start.requester() != null)
                start.requester().sendMessage(UiText.success("Started scene '" + scene.getDisplayName() + "' with "
                        + casting.members().size() + (casting.members().size() == 1 ? " NPC." : " NPCs.")));
        }
    }

    private void pin(Collection<UUID> ids) {
        if (chunkLoader == null)
            return;
        pinned.addAll(ids);
        chunkLoader.pin(List.copyOf(ids));
    }

    private void unpin(UUID id) {
        // Another scene may have taken the NPC on straight away.
        if (castOf.containsKey(id) || pending.values().stream().anyMatch(start -> start.loading().contains(id)))
            return;
        if (pinned.remove(id) && chunkLoader != null)
            chunkLoader.unpin(id);
    }

    // ------------------------------------------------- hooks for behaviours

    /**
     * The scene's replacement for a preset event while the instance plays a role,
     * or null when the preset's own behaviour applies.
     */
    public Reaction reaction(NpcInstance instance, BehaviourEvent event) {
        ActiveScene scene = castOf.get(instance.getId());
        if (scene == null || scene.phase != Phase.RUNNING)
            return null;
        Member member = scene.members.get(instance.getId());
        // Idle reactions wait until the role played its part in every beat.
        if (member == null || event == BehaviourEvent.IDLE && !partDone(scene, member))
            return null;
        List<BehaviourAction> actions = member.role.getReaction(event);
        if (actions.isEmpty())
            return null;
        return new Reaction(actions, () -> scene.phase == Phase.RUNNING && active.get(scene.scene.getKey()) == scene
                && scene.members.get(instance.getId()) == member);
    }

    // ------------------------------------------------------------ ticking

    private void tick() {
        tick += TICK_INTERVAL;
        sendBackLeavers();
        startLoadedScenes();
        for (ActiveScene scene : List.copyOf(active.values()))
            tickActive(scene);
        Map<UUID, List<DayPeriod>> crossed = crossedPeriods();
        Map<UUID, WeatherChange> weatherChanges = weatherChanges();
        for (ActiveScene scene : List.copyOf(active.values()))
            checkEnding(scene, crossed, weatherChanges);
        Map<String, Map<World, Location>> presetWorlds = crossed.isEmpty() && weatherChanges.isEmpty()
                ? Map.of()
                : presetWorlds();
        for (Scene scene : scenes.findAll()) {
            if (!scene.isEnabled() || scene.getTriggers().isEmpty()) {
                playersInside.remove(scene.getKey());
                continue;
            }
            // Time and weather come from the worlds the scene's NPCs are in.
            for (Map.Entry<World, Location> entry : sceneWorlds(scene, presetWorlds).entrySet()) {
                World world = entry.getKey();
                for (DayPeriod period : crossed.getOrDefault(world.getUID(), List.of())) {
                    if (scene.hasTrigger(SceneTrigger.forPeriod(period)))
                        trigger(scene, null, world);
                }
                WeatherChange change = weatherChanges.get(world.getUID());
                if (change != null && weatherTriggers(scene, change, entry.getValue()))
                    trigger(scene, null, world);
            }
            if (scene.hasTrigger(SceneTrigger.PLAYER_ENTERS))
                checkPlayersEntering(scene);
            else
                playersInside.remove(scene.getKey());
        }
        cooldownUntilTick.values().removeIf(until -> until <= tick);
        skipNoticeUntilTick.values().removeIf(until -> until <= tick);
    }

    private void tickActive(ActiveScene scene) {
        Set<UUID> loaded = new HashSet<>();
        instances.findActive().forEach(instance -> loaded.add(instance.getId()));
        for (Member member : List.copyOf(scene.members.values())) {
            if (loaded.contains(member.instance.getId()))
                continue;
            // Despawned, dead, or unloaded: the scene goes on without it.
            cutRun(member);
            member.beatDone = true;
            release(scene, member, false);
        }
        if (active.get(scene.scene.getKey()) != scene)
            return;
        checkBeatDone(scene);
        if (scene.phase == Phase.WRAPPING_UP && tick - scene.wrapUpTick >= WRAP_UP_LIMIT_TICKS) {
            plugin.getLogger().warning(() -> "The wrap-up of scene '" + scene.scene.getKey()
                    + "' took longer than five minutes and was cut off.");
            forceEnd(scene);
        }
    }

    private void checkEnding(ActiveScene scene, Map<UUID, List<DayPeriod>> crossed,
            Map<UUID, WeatherChange> weatherChanges) {
        if (scene.phase != Phase.RUNNING || active.get(scene.scene.getKey()) != scene)
            return;
        long elapsed = tick - scene.startTick;
        boolean end = switch (scene.scene.getEnding()) {
            case BEATS_FINISHED -> elapsed >= BEATS_FINISHED_LIMIT_TICKS;
            case DURATION -> elapsed >= scene.scene.getDurationSeconds() * 20L;
            case TIME_OF_DAY -> scene.world != null
                    && crossed.getOrDefault(scene.world.getUID(), List.of()).contains(scene.scene.getEndPeriod());
            case WEATHER_CHANGES -> scene.world != null && weatherChanges.containsKey(scene.world.getUID());
        };
        if (end)
            beginWrapUp(scene);
    }

    private Map<UUID, List<DayPeriod>> crossedPeriods() {
        Map<UUID, List<DayPeriod>> result = new HashMap<>();
        Set<UUID> seen = new HashSet<>();
        for (World world : Bukkit.getWorlds()) {
            UUID id = world.getUID();
            seen.add(id);
            long current = Math.floorMod(world.getTime(), DayPeriod.TICKS_PER_DAY);
            Long previous = lastWorldTimes.put(id, current);
            if (previous == null || previous == current)
                continue;
            long elapsed = Math.floorMod(current - previous, DayPeriod.TICKS_PER_DAY);
            // A large jump is most likely an administrative time change.
            if (elapsed == 0L || elapsed > 12000L)
                continue;
            for (DayPeriod period : DayPeriod.values()) {
                long distance = Math.floorMod(period.startTick() - previous, DayPeriod.TICKS_PER_DAY);
                if (distance > 0L && distance <= elapsed)
                    result.computeIfAbsent(id, ignored -> new ArrayList<>()).add(period);
            }
        }
        lastWorldTimes.keySet().retainAll(seen);
        return result;
    }

    private Map<UUID, WeatherChange> weatherChanges() {
        Map<UUID, WeatherChange> result = new HashMap<>();
        Set<UUID> seen = new HashSet<>();
        for (World world : Bukkit.getWorlds()) {
            UUID id = world.getUID();
            seen.add(id);
            Weather current = new Weather(world.hasStorm(), world.isThundering());
            Weather previous = lastWeather.put(id, current);
            if (previous != null && !previous.equals(current))
                result.put(id, new WeatherChange(previous, current));
        }
        lastWeather.keySet().retainAll(seen);
        return result;
    }

    /** {@code where} is an NPC of the scene; its biome decides rain or snow. */
    private boolean weatherTriggers(Scene scene, WeatherChange change, Location where) {
        boolean stormStarted = !change.before().storm() && change.after().storm();
        boolean stormStopped = change.before().storm() && !change.after().storm();
        boolean thunderStarted = !change.before().thunder() && change.after().thunder();
        if (thunderStarted && scene.hasTrigger(SceneTrigger.THUNDER))
            return true;
        if (stormStopped && scene.hasTrigger(SceneTrigger.CLEAR))
            return true;
        if (!stormStarted)
            return false;
        if (scene.hasTrigger(SceneTrigger.PRECIPITATION))
            return true;
        if (!scene.hasTrigger(SceneTrigger.RAIN) && !scene.hasTrigger(SceneTrigger.SNOW))
            return false;
        boolean cold = where.getWorld() != null && where.getBlock().getTemperature() < SNOW_TEMPERATURE;
        return cold ? scene.hasTrigger(SceneTrigger.SNOW) : scene.hasTrigger(SceneTrigger.RAIN);
    }

    private void checkPlayersEntering(Scene scene) {
        Location center = areaCenter(scene).orElse(null);
        if (center == null || center.getWorld() == null) {
            playersInside.remove(scene.getKey());
            return;
        }
        double radiusSquared = (double) scene.getAreaRadius() * scene.getAreaRadius();
        Set<UUID> inside = new HashSet<>();
        Player entered = null;
        Set<UUID> previous = playersInside.get(scene.getKey());
        for (Player player : center.getWorld().getPlayers()) {
            if (player.getGameMode() == org.bukkit.GameMode.SPECTATOR
                    || player.getLocation().distanceSquared(center) > radiusSquared)
                continue;
            inside.add(player.getUniqueId());
            if (previous != null && !previous.contains(player.getUniqueId()) && entered == null)
                entered = player;
        }
        playersInside.put(scene.getKey(), inside);
        if (entered != null)
            trigger(scene, entered, center.getWorld());
    }

    /** The centre of the area the Player Enters trigger watches. */
    private Optional<Location> areaCenter(Scene scene) {
        if (!scene.hasArea())
            return Optional.empty();
        return locationResolver.apply(scene.getAreaLocationKey()).map(ActionLocation::toLocation)
                .filter(location -> location.getWorld() != null);
    }

    /**
     * For every preset, the worlds its instances are in, each with the location of
     * one of them. Loaded instances come first; instances in unloaded chunks count
     * too when scenes can load them.
     */
    private Map<String, Map<World, Location>> presetWorlds() {
        Map<String, Map<World, Location>> result = new HashMap<>();
        Set<UUID> loaded = new HashSet<>();
        for (NpcInstance instance : instances.findActive()) {
            loaded.add(instance.getId());
            Location location = instances.currentLocation(instance);
            if (location.getWorld() != null)
                result.computeIfAbsent(instance.getDefinitionKey(), ignored -> new LinkedHashMap<>())
                        .putIfAbsent(location.getWorld(), location);
        }
        if (chunkLoader == null)
            return result;
        for (NpcInstance instance : instances.findAll()) {
            if (instance.isAwaitingRespawn() || loaded.contains(instance.getId()))
                continue;
            Location location = instance.getLocation();
            if (location.getWorld() != null)
                result.computeIfAbsent(instance.getDefinitionKey(), ignored -> new LinkedHashMap<>())
                        .putIfAbsent(location.getWorld(), location);
        }
        return result;
    }

    /** The worlds the scene's NPCs are loaded in, each with one NPC's location. */
    private static Map<World, Location> sceneWorlds(Scene scene, Map<String, Map<World, Location>> presetWorlds) {
        Map<World, Location> result = new LinkedHashMap<>();
        for (SceneRole role : scene.getRoles()) {
            if (role.getPresetKey() != null)
                presetWorlds.getOrDefault(role.getPresetKey(), Map.of()).forEach(result::putIfAbsent);
        }
        return result;
    }

    // ----------------------------------------------------------- skipping

    private void skip(Scene scene, String reason, CommandSender requester, boolean automatic) {
        lastSkips.put(scene.getKey(), new Skip(reason, tick));
        String message = "Scene '" + scene.getDisplayName() + "' was skipped: " + reason + ".";
        if (requester != null) {
            requester.sendMessage(UiText.warning(message));
            return;
        }
        if (!automatic || !notifySkips)
            return;
        String throttleKey = scene.getKey() + "|" + reason;
        if (tick < skipNoticeUntilTick.getOrDefault(throttleKey, 0L))
            return;
        skipNoticeUntilTick.put(throttleKey, tick + SKIP_NOTICE_THROTTLE_TICKS);
        plugin.getLogger().info(message);
        for (Player player : Bukkit.getOnlinePlayers()) {
            if (player.hasPermission("blockfolk.admin"))
                player.sendMessage(UiText.warning(message));
        }
    }

    private static String duration(long ticks) {
        long seconds = Math.max(0L, ticks / 20L);
        if (seconds < 60)
            return seconds + " s";
        long minutes = seconds / 60;
        return minutes < 60 ? minutes + " min" : minutes / 60 + " h " + minutes % 60 + " min";
    }

    // ------------------------------------------------------------- types

    /** A scene replacement for one preset event, valid while {@code alive}. */
    public record Reaction(List<BehaviourAction> actions, BooleanSupplier alive) {
    }

    private record Origin(Location location, NpcBehaviourService.SceneState state) {
    }

    private enum Phase {
        RUNNING, WRAPPING_UP
    }

    private static final class ActiveScene {
        private final Scene scene;
        private final long startTick;
        private final World world;
        /** Who started it; a player who takes up its task when nobody did. */
        private UUID actorId;
        private final Map<UUID, Member> members = new LinkedHashMap<>();
        private Phase phase = Phase.RUNNING;
        private long wrapUpTick;
        /** The beat playing now, and its position when it started. */
        private SceneBeat beat;
        private int beatIndex;
        private long beatStartTick;
        /** Changes whenever the scene moves on, so late callbacks are ignored. */
        private int beatSerial;
        private boolean startingBeat;
        /** Every beat is done; the cast stays until the scene's ending. */
        private boolean scriptDone;

        private ActiveScene(Scene scene, long startTick, World world, Entity actor) {
            this.scene = scene;
            this.startTick = startTick;
            this.world = world;
            this.actorId = actor == null ? null : actor.getUniqueId();
        }

        private Entity actor() {
            return actorId == null ? null : Bukkit.getEntity(actorId);
        }
    }

    private static final class Member {
        private final NpcInstance instance;
        private final SceneRole role;
        private Run run;
        /** Finished its actions in the current beat, or has none in it. */
        private boolean beatDone;

        private Member(NpcInstance instance, SceneRole role) {
            this.instance = instance;
            this.role = role;
        }
    }

    /** One playing action row; cancelled when the scene moves on without it. */
    private static final class Run {
        private boolean cancelled;
    }

    /** A scene waiting for the chunks of the NPCs in {@code loading} to load. */
    private record PendingStart(String key, Scene scene, Entity actor, CommandSender requester, boolean automatic,
            World world, List<StoredLocation> anchors, long deadline, Set<UUID> loading) {
    }

    /**
     * Who plays a scene: {@code members} are loaded, {@code unloaded} are cast but
     * their chunks have to load first.
     */
    private record Casting(List<Member> members, List<NpcInstance> unloaded, String reason) {
        static Casting failed(String reason) {
            return new Casting(List.of(), List.of(), reason);
        }
    }

    private record Weather(boolean storm, boolean thunder) {
    }

    private record WeatherChange(Weather before, Weather after) {
    }

    private record Skip(String reason, long tick) {
    }
}
