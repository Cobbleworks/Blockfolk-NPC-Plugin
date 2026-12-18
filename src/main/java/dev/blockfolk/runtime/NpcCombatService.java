package dev.blockfolk.runtime;

import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Animals;
import org.bukkit.entity.Enemy;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mannequin;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.EntityRegainHealthEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.boss.BarColor;
import org.bukkit.boss.BarStyle;
import org.bukkit.boss.BossBar;
import org.bukkit.plugin.Plugin;
import org.bukkit.projectiles.ProjectileSource;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;

import dev.blockfolk.combat.NpcAttack;
import dev.blockfolk.combat.NpcAttackSelector;
import dev.blockfolk.combat.NpcSpecialAttackService;
import dev.blockfolk.model.AttackReaction;
import dev.blockfolk.model.CombatProfile;
import dev.blockfolk.model.FightOptions;
import dev.blockfolk.model.TargetCategory;
import dev.blockfolk.model.NpcInventory;
import dev.blockfolk.model.NpcDefinition;
import dev.blockfolk.model.NpcInstance;
import dev.blockfolk.model.WalkingSpeed;
import dev.blockfolk.repository.NpcDefinitionRepository;
import dev.blockfolk.repository.FighterAttackRepository;
import dev.blockfolk.fighters.FighterTemplates;
import dev.blockfolk.util.EntityHealth;
import dev.blockfolk.util.LegacyText;
import net.kyori.adventure.text.Component;

public final class NpcCombatService implements Listener {

    private static final double SIGHT_RANGE = 16.0;
    private static final double MAX_CHASE_RANGE_SQUARED = 32.0 * 32.0;
    private static final int LOST_SIGHT_TIMEOUT_TICKS = 5 * 20;
    private static final int STALLED_CHASE_TIMEOUT_TICKS = 4 * 20;
    private static final int UNREACHABLE_TARGET_COOLDOWN_TICKS = 3 * 20;
    private static final double CHASE_PROGRESS_DISTANCE_SQUARED = 0.5 * 0.5;
    private static final int FLEE_TICKS = 8 * 20;
    private static final double BOSS_BAR_RANGE_SQUARED = 16.0 * 16.0;
    /** Allies within this range join a fight when one of them is attacked. */
    private static final double ALLY_RALLY_RANGE_SQUARED = 16.0 * 16.0;
    /** How long an attacker stays remembered as the next opponent. */
    private static final int THREAT_MEMORY_TICKS = 10 * 20;
    /**
     * A new attacker must be this many blocks closer before an NPC turns away from
     * its opponent.
     */
    private static final double TARGET_SWITCH_MARGIN = 3.0;
    /** An opponent unseen for this long may be dropped for a fresh attacker. */
    private static final int TARGET_SWITCH_UNSEEN_TICKS = 20;
    /**
     * A death without a causing entity (fire, poison, falling) still counts as an
     * NPC's kill when it hit the victim this recently.
     */
    private static final int KILL_CREDIT_TICKS = 5 * 20;
    /** NPCs notice deaths they can see within this range. */
    private static final double WITNESS_SIGHT_RANGE_SQUARED = 16.0 * 16.0;
    /** NPCs notice deaths this close even without line of sight. */
    private static final double WITNESS_HEARING_RANGE_SQUARED = 8.0 * 8.0;

    private final Plugin plugin;
    private final NpcDefinitionRepository definitionRepository;
    private final NpcInstanceRegistry instanceRegistry;
    private final NativeNpcNavigationService navigationService;
    private final NpcAttackSelector attackSelector = new NpcAttackSelector();
    private final NpcSpecialAttackService specialAttackService;
    private final Map<UUID, CombatState> states = new HashMap<>();
    private final Map<UUID, BukkitTask> pendingRespawns = new HashMap<>();
    private final Map<UUID, BossBar> bossBars = new HashMap<>();
    private final Map<UUID, FightOptions> fightOptionsOverrides = new HashMap<>();
    private final Map<TargetKey, Long> unreachableUntil = new HashMap<>();
    /** Recent attackers per instance, with the tick of their last hit. */
    private final Map<UUID, Map<UUID, Long>> threats = new HashMap<>();
    /** The last NPC hit on each victim, for crediting kills by lingering damage. */
    private final Map<UUID, LastNpcHit> lastNpcHits = new HashMap<>();
    private java.util.function.BiConsumer<NpcInstance, String> outcomeListener = (instance, outcome) -> {
    };
    private ObservationListener observationListener = (instance, mergeKey, summary) -> {
    };

    /** Receives what an NPC noticed nearby; equal merge keys may be combined. */
    @FunctionalInterface
    public interface ObservationListener {
        void observed(NpcInstance instance, String mergeKey, String summary);
    }
    private NpcBehaviourService behaviourService;
    private BukkitTask task;
    private long currentTick;
    /** The last tick each NPC fought or took damage, for health regeneration. */
    private final Map<UUID, Long> lastCombatTicks = new HashMap<>();
    private HealthRegeneration healthRegeneration = HealthRegeneration.defaults();
    private final List<PendingWeaponHit> pendingWeaponHits = new java.util.ArrayList<>();
    private record PendingWeaponHit(NpcInstance instance, UUID charge, LivingEntity victim, double before,
            EntityDamageByEntityEvent event) {
    }
    private record LastNpcHit(UUID instanceId, long tick) {
    }

    public NpcCombatService(Plugin plugin, NpcDefinitionRepository definitionRepository,
            NpcInstanceRegistry instanceRegistry, NativeNpcNavigationService navigationService) {
        this(plugin, definitionRepository, instanceRegistry, navigationService, null);
    }

    public NpcCombatService(Plugin plugin, NpcDefinitionRepository definitionRepository,
            NpcInstanceRegistry instanceRegistry, NativeNpcNavigationService navigationService,
            FighterAttackRepository fighters) {
        this.plugin = plugin;
        this.definitionRepository = definitionRepository;
        this.instanceRegistry = instanceRegistry;
        this.navigationService = navigationService;
        this.specialAttackService = new NpcSpecialAttackService(
                fighters == null ? FighterTemplates::defaults : fighters::findAll,
                (id, location) -> instanceRegistry.findById(id)
                        .map(instance -> !isExternalNavigationPaused(instance) && !holdsPose(instance)
                                && instanceRegistry.move(instance, location))
                        .orElse(false),
                victim -> instanceRegistry.findByEntityId(victim.getEntityId())
                        .ifPresent(instanceRegistry::stopNavigating),
                id -> instanceRegistry.findById(id).map(instance -> !isExternalNavigationPaused(instance)
                        && !holdsPose(instance) && !instanceRegistry.isRiding(instance)).orElse(false));
    }

    public void start() {
        stop();
        task = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 1L, 1L);
        for (NpcInstance instance : instanceRegistry.findAll()) {
            if (instance.isAwaitingRespawn())
                scheduleRespawn(instance);
        }
    }

    public void stop() {
        if (task != null) {
            task.cancel();
            task = null;
        }
        for (NpcInstance instance : instanceRegistry.findAll()) {
            if (states.containsKey(instance.getId())) {
                instanceRegistry.stopNavigating(instance);
                restoreEquipment(instance);
            }
        }
        pendingRespawns.values().forEach(BukkitTask::cancel);
        pendingRespawns.clear();
        states.clear();
        specialAttackService.clear();
        pendingWeaponHits.clear();
        bossBars.values().forEach(BossBar::removeAll);
        bossBars.clear();
        fightOptionsOverrides.clear();
        unreachableUntil.clear();
        threats.clear();
    }

    public void setHealthRegeneration(HealthRegeneration healthRegeneration) {
        this.healthRegeneration = healthRegeneration == null ? HealthRegeneration.defaults() : healthRegeneration;
    }

    public boolean isEngaged(NpcInstance instance) {
        return states.containsKey(instance.getId()) || specialAttackService.isCasting(instance.getId());
    }

    public Entity currentTarget(NpcInstance instance) {
        CombatState state = states.get(instance.getId());
        return state == null ? null : Bukkit.getEntity(state.entityId);
    }

    public void setBehaviourService(NpcBehaviourService behaviourService) {
        this.behaviourService = behaviourService;
    }

    public boolean startCombat(NpcInstance instance, Entity target) {
        return startDirectedCombat(instance, target);
    }

    /**
     * Starts explicitly directed combat without consulting normal category
     * targeting preferences.
     */
    public boolean startDirectedCombat(NpcInstance instance, Entity target) {
        if (!(target instanceof LivingEntity living) || !isAttackable(instance, living)) {
            return false;
        }
        NpcDefinition definition = definitionRepository.find(instance.getDefinitionKey()).orElse(null);
        if (definition != null && !definition.getCombatProfile().invulnerable()) {
            engage(instance, definition, CombatMode.FIGHT, living);
            return true;
        }
        return false;
    }

    /**
     * Finds the closest entity the NPC may legally attack, independent of
     * aggression settings.
     */
    public LivingEntity findNearestAttackableTarget(NpcInstance instance) {
        LivingEntity npc = instanceRegistry.findEntity(instance).orElse(null);
        if (npc == null)
            return null;
        return npc.getNearbyEntities(SIGHT_RANGE, SIGHT_RANGE, SIGHT_RANGE).stream()
                .filter(LivingEntity.class::isInstance).map(LivingEntity.class::cast)
                .filter(target -> isAttackable(instance, target))
                .filter(target -> target.getLocation().distanceSquared(npc.getLocation()) <= SIGHT_RANGE * SIGHT_RANGE)
                .filter(npc::hasLineOfSight)
                .min(Comparator.comparingDouble(target -> target.getLocation().distanceSquared(npc.getLocation())))
                .orElse(null);
    }

    /**
     * Cast a shared ability at the combat opponent, triggering actor, or a hunt
     * target if Hunting is active.
     */
    public int useAbility(NpcInstance instance, String key, Entity actor) {
        NpcDefinition definition = definitionRepository.find(instance.getDefinitionKey()).orElse(null);
        LivingEntity npc = instanceRegistry.findEntity(instance).orElse(null);
        if (definition == null || npc == null || !npc.isValid() || npc.isDead())
            return -1;
        FightOptions options = fightOptions(instance, definition.getCombatProfile());
        Entity opponent = currentTarget(instance);
        LivingEntity target = opponent instanceof LivingEntity living && isAttackable(instance, living)
                ? living
                : actor instanceof LivingEntity living && living.getWorld() == npc.getWorld()
                        && isAttackable(instance, living) ? living : null;
        if (target == null && options.attackReaction() == AttackReaction.HUNTING)
            target = findNearestHuntTarget(instance, npc, options.huntTargets());
        int delay = specialAttackService.useAbility(instance.getId(), npc, target, key, options.specialAttacks(),
                hitPredicate(instance), currentTick);
        if (delay > 0)
            instanceRegistry.stopNavigating(instance);
        return delay;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onNpcWeaponHit(EntityDamageByEntityEvent event) {
        if (event.getFinalDamage() <= 0 || specialAttackService.isExecutingAbility()
                || !(event.getEntity() instanceof LivingEntity victim))
            return;
        LivingEntity attacker = resolveAttacker(event.getDamager());
        if (attacker == null)
            return;
        NpcInstance instance = instanceRegistry.findByEntityId(attacker.getEntityId()).orElse(null);
        if (instance == null || !isAttackable(instance, victim))
            return;
        lastNpcHits.put(victim.getUniqueId(), new LastNpcHit(instance.getId(), currentTick));
        UUID charge = specialAttackService.chargeId(instance.getId());
        if (charge == null)
            return;
        pendingWeaponHits.add(new PendingWeaponHit(instance, charge, victim,
                victim.getHealth() + victim.getAbsorptionAmount(), event));
    }

    private void releaseSuccessfulCharges() {
        List<PendingWeaponHit> hits = List.copyOf(pendingWeaponHits);
        pendingWeaponHits.clear();
        for (PendingWeaponHit hit : hits) {
            NpcInstance instance = hit.instance();
            LivingEntity victim = hit.victim();
            NpcDefinition definition = definitionRepository.find(instance.getDefinitionKey()).orElse(null);
            LivingEntity npc = instanceRegistry.findEntity(instance).orElse(null);
            if (definition == null || npc == null || hit.event().isCancelled() || hit.event().getFinalDamage() <= 0
                    || victim.getHealth() + victim.getAbsorptionAmount() >= hit.before())
                continue;
            FightOptions options = fightOptions(instance, definition.getCombatProfile());
            specialAttackService.onSuccessfulWeaponHit(instance.getId(), hit.charge(), npc, victim,
                    options.specialAttacks(),
                    candidate -> (candidate.equals(victim) && victim.isDead()) || isAttackable(instance, candidate),
                    currentTick);
        }
    }

    public void exitCombat(NpcInstance instance) {
        clearState(instance, CombatExitReason.STOPPED);
    }

    public void changeFightOptions(NpcInstance instance, FightOptions options) {
        fightOptionsOverrides.put(instance.getId(), options);
        threats.remove(instance.getId());
        clearState(instance, CombatExitReason.STOPPED);
    }

    /** The options a Change Fight Options action set, or null for the preset's. */
    public FightOptions fightOptionsOverride(NpcInstance instance) {
        return fightOptionsOverrides.get(instance.getId());
    }

    /**
     * Puts back what {@link #fightOptionsOverride} returned earlier; null returns
     * to the preset's options. Like any change of options it ends a running fight,
     * but only when the options really differ.
     */
    public void restoreFightOptions(NpcInstance instance, FightOptions options) {
        if (Objects.equals(options, fightOptionsOverrides.get(instance.getId())))
            return;
        if (options != null) {
            changeFightOptions(instance, options);
            return;
        }
        fightOptionsOverrides.remove(instance.getId());
        threats.remove(instance.getId());
        clearState(instance, CombatExitReason.STOPPED);
    }

    /** Receives deaths NPCs witness nearby, for their AI memory. */
    public void setObservationListener(ObservationListener observationListener) {
        this.observationListener = observationListener == null ? (instance, mergeKey, summary) -> {
        } : observationListener;
    }

    /** Receives notable combat outcomes, such as kills, for the NPC's AI memory. */
    public void setOutcomeListener(java.util.function.BiConsumer<NpcInstance, String> outcomeListener) {
        this.outcomeListener = outcomeListener == null ? (instance, outcome) -> {
        } : outcomeListener;
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onNpcSuffocation(EntityDamageEvent event) {
        if (event.getCause() != EntityDamageEvent.DamageCause.SUFFOCATION) {
            return;
        }
        if (instanceRegistry.findByEntityId(event.getEntity().getEntityId()).isPresent()) {
            // Movement is driven by a deliberately tiny, invisible pathfinder so
            // it cannot steal player attacks from the visible mannequin. Near a
            // wall, that navigator can briefly place the full-sized mannequin's
            // bounding box inside a block. This is a renderer/navigation artifact,
            // not meaningful combat damage, so suppress only the resulting
            // suffocation tick while preserving every other damage source.
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onNpcHurt(EntityDamageEvent event) {
        if (event.getFinalDamage() <= 0.0)
            return;
        instanceRegistry.findByEntityId(event.getEntity().getEntityId())
                .ifPresent(instance -> lastCombatTicks.put(instance.getId(), currentTick));
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onNpcDamage(EntityDamageByEntityEvent event) {
        NpcInstance instance = instanceRegistry.findByEntityId(event.getEntity().getEntityId()).orElse(null);
        if (instance == null) {
            return;
        }
        NpcDefinition definition = definitionRepository.find(instance.getDefinitionKey()).orElse(null);
        if (definition == null || definition.getCombatProfile().invulnerable()) {
            event.setCancelled(true);
            return;
        }

        LivingEntity attacker = resolveAttacker(event.getDamager());
        if (attacker == null) {
            return;
        }
        NpcInstance attackerInstance = instanceRegistry.findByEntityId(attacker.getEntityId()).orElse(null);
        if (attackerInstance != null && !attackerInstance.getId().equals(instance.getId())
                && definitionRepository.find(attackerInstance.getDefinitionKey())
                        .map(attackerDefinition -> allied(attackerDefinition, definition)).orElse(false)) {
            // Stray arrows and swings never hurt allies.
            event.setCancelled(true);
            return;
        }
        if (!isAttackable(instance, attacker)) {
            return;
        }
        defend(instance, definition, attacker, true);
        rallyAllies(instance, definition, attacker);
    }

    /**
     * NPCs never hurt players who carry their alliance, and defend them from
     * attackers.
     */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onAlliedPlayerDamage(EntityDamageByEntityEvent event) {
        if (!(event.getEntity() instanceof Player player))
            return;
        LivingEntity attacker = resolveAttacker(event.getDamager());
        if (attacker == null || attacker.equals(player))
            return;
        Map<String, Boolean> carried = new HashMap<>();
        NpcInstance attackerInstance = instanceRegistry.findByEntityId(attacker.getEntityId()).orElse(null);
        if (attackerInstance != null) {
            String alliance = definitionRepository.find(attackerInstance.getDefinitionKey())
                    .map(definition -> definition.getCombatProfile().alliance()).orElse(null);
            if (alliance != null && carries(carried, player, alliance)) {
                event.setCancelled(true);
                return;
            }
        }
        for (NpcInstance defender : instanceRegistry.findActive()) {
            NpcDefinition definition = definitionRepository.find(defender.getDefinitionKey()).orElse(null);
            String alliance = definition == null ? null : definition.getCombatProfile().alliance();
            if (alliance == null || definition.getCombatProfile().invulnerable() || !isNear(defender, player)
                    || !isAttackable(defender, attacker) || !carries(carried, player, alliance))
                continue;
            defend(defender, definition, attacker, false);
        }
    }

    private boolean carries(Map<String, Boolean> cache, Player player, String alliance) {
        return cache.computeIfAbsent(alliance.toLowerCase(java.util.Locale.ROOT),
                ignored -> carriesAlliance(player, alliance));
    }

    /**
     * Reacts to an attacker according to the NPC's aggression. {@code direct} is
     * false when the NPC answers a call for help: then it never flees.
     */
    private void defend(NpcInstance instance, NpcDefinition definition, LivingEntity attacker, boolean direct) {
        AttackReaction reaction = fightOptions(instance, definition.getCombatProfile()).attackReaction();
        if (reaction == AttackReaction.FLEE) {
            // An NPC holding its pose stays where it is instead of running away.
            if (direct && !definition.isHoldPose())
                engage(instance, definition, CombatMode.FLEE, attacker);
        } else if (retaliates(reaction)) {
            rememberThreat(instance, attacker);
            engageAttacker(instance, definition, attacker);
        }
    }

    private boolean retaliates(AttackReaction reaction) {
        return reaction == AttackReaction.FIGHT_BACK || reaction == AttackReaction.HUNTING;
    }

    /**
     * Fights an attacker, but keeps the current opponent unless it is gone, out of
     * sight, or clearly further away; the attacker is remembered for later.
     */
    private void engageAttacker(NpcInstance instance, NpcDefinition definition, LivingEntity attacker) {
        CombatState current = states.get(instance.getId());
        LivingEntity npc = instanceRegistry.findEntity(instance).orElse(null);
        if (npc != null && current != null && current.mode == CombatMode.FIGHT
                && !current.entityId.equals(attacker.getUniqueId())
                && !shouldSwitchTarget(instance, npc, current, attacker))
            return;
        engage(instance, definition, CombatMode.FIGHT, attacker);
    }

    private boolean shouldSwitchTarget(NpcInstance instance, LivingEntity npc, CombatState state,
            LivingEntity candidate) {
        if (!(Bukkit.getEntity(state.entityId) instanceof LivingEntity opponent) || !isAttackable(instance, opponent)
                || opponent.getWorld() != npc.getWorld() || candidate.getWorld() != npc.getWorld())
            return true;
        if (currentTick - state.lastSeenAt > TARGET_SWITCH_UNSEEN_TICKS)
            return true;
        double opponentDistance = npc.getLocation().distance(opponent.getLocation());
        double candidateDistance = npc.getLocation().distance(candidate.getLocation());
        return candidateDistance + TARGET_SWITCH_MARGIN < opponentDistance;
    }

    /** Calls allied NPCs near the victim into the fight. */
    private void rallyAllies(NpcInstance victim, NpcDefinition victimDefinition, LivingEntity attacker) {
        LivingEntity victimEntity = instanceRegistry.findEntity(victim).orElse(null);
        if (victimEntity == null)
            return;
        for (NpcInstance ally : instanceRegistry.findActive()) {
            if (ally.getId().equals(victim.getId()))
                continue;
            NpcDefinition allyDefinition = definitionRepository.find(ally.getDefinitionKey()).orElse(null);
            if (allyDefinition == null || allyDefinition.getCombatProfile().invulnerable()
                    || !allied(victimDefinition, allyDefinition) || !isNear(ally, victimEntity)
                    || !isAttackable(ally, attacker))
                continue;
            defend(ally, allyDefinition, attacker, false);
        }
    }

    private boolean isNear(NpcInstance instance, Entity other) {
        LivingEntity npc = instanceRegistry.findEntity(instance).orElse(null);
        return npc != null && npc.isValid() && !npc.isDead() && npc.getWorld() == other.getWorld()
                && npc.getLocation().distanceSquared(other.getLocation()) <= ALLY_RALLY_RANGE_SQUARED;
    }

    /**
     * Instances of one preset always stand together; others when they share an
     * alliance.
     */
    private static boolean allied(NpcDefinition first, NpcDefinition second) {
        return first.getKey().equals(second.getKey()) || first.getCombatProfile().alliedWith(second.getCombatProfile());
    }

    private void rememberThreat(NpcInstance instance, LivingEntity attacker) {
        threats.computeIfAbsent(instance.getId(), ignored -> new HashMap<>()).put(attacker.getUniqueId(), currentTick);
    }

    /**
     * Turns to the closest recent attacker still in reach; false when there is
     * none.
     */
    private boolean engageNextThreat(NpcInstance instance, NpcDefinition definition, LivingEntity npc) {
        if (!retaliates(fightOptions(instance, definition.getCombatProfile()).attackReaction()))
            return false;
        Map<UUID, Long> remembered = threats.get(instance.getId());
        if (remembered == null)
            return false;
        remembered.entrySet().removeIf(entry -> currentTick - entry.getValue() > THREAT_MEMORY_TICKS);
        LivingEntity next = remembered.keySet().stream().map(Bukkit::getEntity).filter(LivingEntity.class::isInstance)
                .map(LivingEntity.class::cast)
                .filter(threat -> threat.getWorld() == npc.getWorld() && isAttackable(instance, threat))
                .filter(threat -> threat.getLocation().distanceSquared(npc.getLocation()) <= SIGHT_RANGE * SIGHT_RANGE)
                .filter(threat -> withinStationaryReach(definition, npc, threat))
                .filter(threat -> !isTemporarilyUnreachable(instance, threat))
                .min(Comparator.comparingDouble(threat -> threat.getLocation().distanceSquared(npc.getLocation())))
                .orElse(null);
        if (next == null)
            return false;
        engage(instance, definition, CombatMode.FIGHT, next);
        return true;
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onNpcDeath(EntityDeathEvent event) {
        NpcInstance instance = instanceRegistry.findByEntityId(event.getEntity().getEntityId()).orElse(null);
        if (instance == null) {
            return;
        }
        event.getDrops().clear();
        NpcDefinition definition = definitionRepository.find(instance.getDefinitionKey()).orElse(null);
        // Starting items roll their row's chance; anything the NPC gained always drops.
        ItemStack[] start = definition == null ? null : definition.getStartingInventory();
        event.getDrops().addAll(NpcInventory.deathDrops(start, instance.getInventoryContents(),
                ThreadLocalRandom.current()::nextDouble));
        instance.setInventoryContents(null);
        event.setDroppedExp(definition == null ? 0 : definition.getCombatProfile().droppedExperience());
        clearState(instance, CombatExitReason.NPC_DIED);
        threats.remove(instance.getId());
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (definition == null || definition.getCombatProfile().respawnSeconds() == 0) {
                instanceRegistry.deleteInstance(instance.getId());
                return;
            }
            long respawnAt = System.currentTimeMillis() + definition.getCombatProfile().respawnSeconds() * 1_000L;
            instanceRegistry.markAwaitingRespawn(instance, respawnAt);
            scheduleRespawn(instance);
        });
    }

    /**
     * Credits kills to NPCs and marks opponents that died, so combat ends with an
     * accurate reason.
     */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onEntityKilled(EntityDeathEvent event) {
        LivingEntity victim = event.getEntity();
        UUID victimId = victim.getUniqueId();
        LastNpcHit lastHit = lastNpcHits.remove(victimId);
        NpcInstance killer = killerOf(event, lastHit);
        for (Map.Entry<UUID, CombatState> entry : states.entrySet()) {
            CombatState state = entry.getValue();
            if (!state.entityId.equals(victimId))
                continue;
            if (killer != null && killer.getId().equals(entry.getKey()))
                state.defeatedByThisNpc = true;
            else
                state.targetDied = true;
        }
        if (instanceRegistry.isNavigationEntity(victim))
            return;
        if (killer != null)
            outcomeListener.accept(killer, "You killed " + combatantName(victim) + ".");
        recordWitnesses(event, victim, killer);
    }

    /**
     * Lets NPCs near a death remember it. Only deaths involving a player or NPC, as
     * killer or victim, are recorded; mobs killing mobs and mobs dying to the
     * environment are not.
     */
    private void recordWitnesses(EntityDeathEvent event, LivingEntity victim, NpcInstance npcKiller) {
        Entity killerEntity = npcKiller != null
                ? instanceRegistry.findEntity(npcKiller).orElse(null)
                : event.getDamageSource().getCausingEntity();
        if (killerEntity == null)
            killerEntity = victim.getKiller();
        boolean notableKiller = killerEntity instanceof Player
                || (killerEntity != null && instanceRegistry.findByEntityId(killerEntity.getEntityId()).isPresent());
        boolean notableVictim = victim instanceof Player
                || instanceRegistry.findByEntityId(victim.getEntityId()).isPresent();
        if (!notableKiller && !notableVictim)
            return;
        String summary = WitnessedDeath.describe(killerEntity == null ? null : combatantName(killerEntity),
                combatantName(victim), event.getDamageSource().getDamageType().getKey().getKey());
        // Repeated kills by one killer (or repeated deaths of one victim) share an
        // entry.
        String mergeKey = "WITNESSED_DEATH:" + (killerEntity == null ? victim : killerEntity).getUniqueId();
        Location place = victim.getLocation();
        for (NpcInstance observer : instanceRegistry.findActive()) {
            if (npcKiller != null && observer.getId().equals(npcKiller.getId()))
                continue; // Its own kill is already remembered as "You killed ...".
            LivingEntity witness = instanceRegistry.findEntity(observer).orElse(null);
            if (witness == null || witness.equals(victim) || witness.equals(killerEntity) || witness.isDead()
                    || witness.getWorld() != place.getWorld())
                continue;
            double distanceSquared = witness.getLocation().distanceSquared(place);
            if (distanceSquared > WITNESS_SIGHT_RANGE_SQUARED
                    || (distanceSquared > WITNESS_HEARING_RANGE_SQUARED && !witness.hasLineOfSight(victim)))
                continue;
            observationListener.observed(observer, mergeKey, summary);
        }
    }

    private NpcInstance killerOf(EntityDeathEvent event, LastNpcHit lastHit) {
        Entity causing = event.getDamageSource().getCausingEntity();
        if (causing != null)
            return instanceRegistry.findByEntityId(causing.getEntityId()).orElse(null);
        if (lastHit == null || currentTick - lastHit.tick() > KILL_CREDIT_TICKS)
            return null;
        return instanceRegistry.findById(lastHit.instanceId()).orElse(null);
    }

    private String combatantName(Entity entity) {
        return EntityNames.describe(entity, instanceRegistry, definitionRepository);
    }

    private void scheduleRespawn(NpcInstance instance) {
        BukkitTask previous = pendingRespawns.remove(instance.getId());
        if (previous != null)
            previous.cancel();
        long remainingMillis = Math.max(0L, instance.getRespawnAtEpochMillis() - System.currentTimeMillis());
        long delayTicks = Math.max(1L, (remainingMillis + 49L) / 50L);
        pendingRespawns.put(instance.getId(),
                Bukkit.getScheduler().runTaskLater(plugin, () -> attemptRespawn(instance), delayTicks));
    }

    private void attemptRespawn(NpcInstance instance) {
        pendingRespawns.remove(instance.getId());
        // Gone, or already brought back early (moved to a player while dead).
        if (instanceRegistry.findById(instance.getId()).isEmpty() || !instance.isAwaitingRespawn())
            return;
        NpcDefinition current = definitionRepository.find(instance.getDefinitionKey()).orElse(null);
        if (current == null || current.getCombatProfile().respawnSeconds() == 0) {
            instanceRegistry.deleteInstance(instance.getId());
            return;
        }
        // An NPC far from players respawns once its spawn chunk has loaded in the
        // background.
        instanceRegistry.respawnWhenLoaded(instance, current, respawned -> {
            if (!respawned)
                scheduleRespawn(instance);
        });
    }

    /** Heals a damaged NPC that has been out of combat for a while. */
    private void regenerate(NpcInstance instance, LivingEntity npc) {
        if (!healthRegeneration.enabled()
                || Math.floorMod(currentTick + instance.getId().hashCode(), HealthRegeneration.INTERVAL_TICKS) != 0) {
            return;
        }
        Long lastCombat = lastCombatTicks.get(instance.getId());
        long ticksSinceCombat = lastCombat == null ? Long.MAX_VALUE : currentTick - lastCombat;
        double health = npc.getHealth();
        // Checked first so idle NPCs skip the attribute lookup.
        if (!(health > 0.0) || ticksSinceCombat < healthRegeneration.delayTicks())
            return;
        double maxHealth = EntityHealth.maximum(npc);
        double amount = healthRegeneration.amount(health, maxHealth, ticksSinceCombat);
        if (amount <= 0.0)
            return;
        EntityRegainHealthEvent event = new EntityRegainHealthEvent(npc, amount,
                EntityRegainHealthEvent.RegainReason.REGEN);
        if (event.callEvent() && event.getAmount() > 0.0)
            npc.setHealth(Math.min(maxHealth, npc.getHealth() + event.getAmount()));
    }

    private void tick() {
        currentTick++;
        releaseSuccessfulCharges();
        unreachableUntil.entrySet().removeIf(entry -> entry.getValue() <= currentTick);
        if (currentTick % 20 == 0)
            lastNpcHits.values().removeIf(hit -> currentTick - hit.tick() > KILL_CREDIT_TICKS);
        Set<UUID> activeBossBars = new HashSet<>();
        Set<UUID> activeInstances = new HashSet<>();
        for (NpcInstance instance : instanceRegistry.findActive()) {
            activeInstances.add(instance.getId());
            NpcDefinition definition = definitionRepository.find(instance.getDefinitionKey()).orElse(null);
            LivingEntity npc = instanceRegistry.findEntity(instance).orElse(null);
            if (definition == null || npc == null || !npc.isValid() || npc.isDead()) {
                states.remove(instance.getId());
                specialAttackService.cancelCast(instance.getId());
                fightOptionsOverrides.remove(instance.getId());
                continue;
            }
            CombatProfile profile = definition.getCombatProfile();
            FightOptions fightOptions = fightOptions(instance, profile);
            updateBossBar(instance, definition, npc, profile, activeBossBars);
            if (profile.invulnerable()) {
                if (states.containsKey(instance.getId()))
                    clearState(instance, CombatExitReason.STOPPED);
                specialAttackService.tick(instance.getId(), npc, null, fightOptions.specialAttacks(),
                        hitPredicate(instance), currentTick);
                continue;
            }

            CombatState state = states.get(instance.getId());
            if (state == null && fightOptions.attackReaction() == AttackReaction.HUNTING
                    && currentTick % 10 == Math.floorMod(instance.getId().hashCode(), 10)) {
                LivingEntity target = findNearestHuntTarget(instance, npc, fightOptions.huntTargets());
                if (target != null && withinStationaryReach(definition, npc, target)) {
                    engage(instance, definition, CombatMode.FIGHT, target);
                    state = states.get(instance.getId());
                }
            }
            if (state == null) {
                regenerate(instance, npc);
                specialAttackService.tick(instance.getId(), npc, null, fightOptions.specialAttacks(),
                        hitPredicate(instance), currentTick);
                continue;
            }
            lastCombatTicks.put(instance.getId(), currentTick);
            if (state.mode == CombatMode.FLEE) {
                if (specialAttackService.tick(instance.getId(), npc, null, fightOptions.specialAttacks(),
                        hitPredicate(instance), currentTick))
                    instanceRegistry.stopNavigating(instance);
                else
                    flee(instance, npc, state);
            } else {
                fight(instance, definition, npc, state);
            }
        }
        states.keySet().retainAll(activeInstances);
        threats.keySet().retainAll(activeInstances);
        lastCombatTicks.keySet().retainAll(activeInstances);
        specialAttackService.retainInstances(activeInstances);
        fightOptionsOverrides.keySet().retainAll(activeInstances);
        bossBars.entrySet().removeIf(entry -> {
            if (activeBossBars.contains(entry.getKey()))
                return false;
            entry.getValue().removeAll();
            return true;
        });
    }

    private void updateBossBar(NpcInstance instance, NpcDefinition definition, LivingEntity npc, CombatProfile profile,
            Set<UUID> activeBossBars) {
        if (!profile.showBossBar() || profile.invulnerable()) {
            return;
        }
        activeBossBars.add(instance.getId());
        boolean updateViewers = currentTick % 5L == 0L || !bossBars.containsKey(instance.getId());
        BossBar bossBar = bossBars.computeIfAbsent(instance.getId(),
                ignored -> Bukkit.createBossBar(definition.getDisplayName(), BarColor.RED, BarStyle.SOLID));
        bossBar.setTitle(definition.getDisplayName());
        bossBar.setProgress(Math.max(0.0, Math.min(1.0, npc.getHealth() / profile.maxHealth())));
        if (!updateViewers)
            return;

        Set<Player> nearby = new HashSet<>();
        for (Player player : Bukkit.getOnlinePlayers()) {
            if (player.getWorld() == npc.getWorld()
                    && player.getLocation().distanceSquared(npc.getLocation()) <= BOSS_BAR_RANGE_SQUARED) {
                nearby.add(player);
                if (!bossBar.getPlayers().contains(player)) {
                    bossBar.addPlayer(player);
                }
            }
        }
        for (Player viewer : List.copyOf(bossBar.getPlayers())) {
            if (!nearby.contains(viewer)) {
                bossBar.removePlayer(viewer);
            }
        }
    }

    private void flee(NpcInstance instance, LivingEntity npc, CombatState state) {
        Entity threat = Bukkit.getEntity(state.entityId);
        Location threatLocation = threat != null && threat.isValid() ? threat.getLocation() : state.lastKnownLocation;
        if (currentTick >= state.expiresAt || threatLocation == null || threatLocation.getWorld() != npc.getWorld()) {
            clearState(instance, CombatExitReason.ESCAPED);
            return;
        }
        state.lastKnownLocation = threatLocation.clone();
        Location current = npc.getLocation();
        Vector away = current.toVector().subtract(threatLocation.toVector()).setY(0.0);
        if (away.lengthSquared() < 0.01) {
            away = new Vector(1.0, 0.0, 0.0);
        }
        if (state.navigationTarget == null || currentTick >= state.nextRepathAt) {
            state.navigationTarget = current.clone().add(away.normalize().multiply(10.0));
            state.nextRepathAt = currentTick + 10;
        }
        navigateCombat(instance, state.navigationTarget, WalkingSpeed.VERY_FAST);
    }

    private void fight(NpcInstance instance, NpcDefinition definition, LivingEntity npc, CombatState state) {
        Entity entity = Bukkit.getEntity(state.entityId);
        if (!(entity instanceof LivingEntity target) || !isAttackable(instance, target)
                || target.getWorld() != npc.getWorld()
                || target.getLocation().distanceSquared(npc.getLocation()) > MAX_CHASE_RANGE_SQUARED) {
            if (!engageNextThreat(instance, definition, npc))
                clearState(instance,
                        state.defeatedByThisNpc
                                ? CombatExitReason.DEFEATED_TARGET
                                : state.targetDied ? CombatExitReason.TARGET_DIED : CombatExitReason.TARGET_LOST);
            return;
        }
        makeMobFightBack(target, npc);
        state.lastKnownLocation = target.getLocation();
        if (npc.hasLineOfSight(target)) {
            state.lastSeenAt = currentTick;
        } else if (currentTick - state.lastSeenAt >= LOST_SIGHT_TIMEOUT_TICKS) {
            abandonUnreachable(instance, state);
            return;
        }
        double distanceSquared = npc.getLocation().distanceSquared(target.getLocation());
        FightOptions options = fightOptions(instance, definition.getCombatProfile());
        if (specialAttackService.tick(instance.getId(), npc, target, options.specialAttacks(), hitPredicate(instance),
                currentTick)) {
            instanceRegistry.stopNavigating(instance);
            state.navigationTarget = null;
            state.retreating = false;
            state.lastProgressLocation = npc.getLocation();
            state.lastProgressAt = currentTick;
            state.nextAttackAt = Math.max(state.nextAttackAt, currentTick + 10);
            face(npc, target);
            return;
        }
        ItemStack mainHand = definition.getMainHand();
        ItemStack offHand = definition.getOffHand();
        boolean swap = attackSelector.useOffHand(mainHand, offHand, distanceSquared);
        ItemStack selected = equippedItem(swap ? offHand : mainHand);
        ItemStack other = equippedItem(swap ? mainHand : offHand);
        if (!java.util.Objects.equals(npc.getEquipment().getItemInMainHand(), selected)
                || !java.util.Objects.equals(npc.getEquipment().getItemInOffHand(), other)) {
            npc.getEquipment().setItemInMainHand(selected, true);
            npc.getEquipment().setItemInOffHand(other, true);
        }
        NpcAttack attack = attackSelector.select(selected);
        boolean holdingPose = definition.isHoldPose();
        if (distanceSquared > attack.rangeSquared()) {
            Location currentLocation = npc.getLocation();
            // Waiting for a quest dialog is intentional, not a stalled path.
            if (isExternalNavigationPaused(instance) || state.lastProgressLocation == null
                    || currentLocation.distanceSquared(state.lastProgressLocation) >= CHASE_PROGRESS_DISTANCE_SQUARED) {
                state.lastProgressLocation = currentLocation;
                state.lastProgressAt = currentTick;
            } else if (currentTick - state.lastProgressAt >= STALLED_CHASE_TIMEOUT_TICKS) {
                abandonUnreachable(instance, state);
                return;
            }
            if (holdingPose) {
                // Watches an opponent out of reach instead of walking; the stall
                // timeout above lets it go if it stays out of reach.
                instanceRegistry.stopNavigating(instance);
                state.navigationTarget = null;
                state.retreating = false;
                face(npc, target);
                return;
            }
            if (state.navigationTarget == null || state.retreating || currentTick >= state.nextRepathAt) {
                state.navigationTarget = target.getLocation();
                state.nextRepathAt = currentTick + 10;
            }
            state.retreating = false;
            navigateCombat(instance, state.navigationTarget, WalkingSpeed.FAST);
            return;
        }
        if (distanceSquared < attack.minimumRangeSquared() && !holdingPose) {
            if (state.navigationTarget == null || !state.retreating || currentTick >= state.nextRepathAt) {
                state.navigationTarget = retreatLocation(npc, target, Math.sqrt(attack.minimumRangeSquared()));
                state.nextRepathAt = currentTick + 10;
            }
            state.retreating = true;
            navigateCombat(instance, state.navigationTarget, WalkingSpeed.FAST);
            return;
        }

        state.lastProgressLocation = npc.getLocation();
        state.lastProgressAt = currentTick;
        instanceRegistry.stopNavigating(instance);
        state.navigationTarget = null;
        state.retreating = false;
        face(npc, target);
        if (currentTick >= state.nextAttackAt && npc.hasLineOfSight(target)) {
            if (attack.shootsArrows())
                shootArrow(instance, attack, npc, target, definition.getCombatProfile().attackDamage());
            else
                attack.execute(npc, target, definition.getCombatProfile().attackDamage());
            state.nextAttackAt = currentTick + attack.cooldownTicks();
        }
    }

    /**
     * Plain arrows are endless; a tipped or spectral arrow in the NPC's inventory
     * is shot first and used up.
     */
    private void shootArrow(NpcInstance instance, NpcAttack attack, LivingEntity npc, LivingEntity target,
            double baseDamage) {
        ItemStack[] contents = instance.getInventoryContents();
        int slot = dev.blockfolk.combat.ArrowAmmo.findSlot(contents);
        if (slot < 0) {
            attack.execute(npc, target, baseDamage, null);
            return;
        }
        ItemStack ammo = contents[slot].clone();
        ammo.setAmount(1);
        attack.execute(npc, target, baseDamage, ammo);
        contents[slot].setAmount(contents[slot].getAmount() - 1);
        if (contents[slot].getAmount() <= 0)
            contents[slot] = null;
        instance.setInventoryContents(contents);
        instanceRegistry.save(instance);
    }

    /**
     * NPCs with Hold Pose never move in combat; see
     * {@link NpcDefinition#isHoldPose}.
     */
    private boolean holdsPose(NpcInstance instance) {
        return definitionRepository.find(instance.getDefinitionKey()).map(NpcDefinition::isHoldPose).orElse(false);
    }

    /**
     * Whether {@code target} is close enough to pick a fight with: always for NPCs
     * that move, within the reach of a held weapon for NPCs holding their pose,
     * which would otherwise engage targets they can never reach.
     */
    private boolean withinStationaryReach(NpcDefinition definition, LivingEntity npc, LivingEntity target) {
        if (!definition.isHoldPose())
            return true;
        double reachSquared = Math.max(attackSelector.select(equippedItem(definition.getMainHand())).rangeSquared(),
                attackSelector.select(equippedItem(definition.getOffHand())).rangeSquared());
        return target.getLocation().distanceSquared(npc.getLocation()) <= reachSquared;
    }

    private boolean isExternalNavigationPaused(NpcInstance instance) {
        return behaviourService != null && behaviourService.isExternalNavigationPaused(instance);
    }

    private void navigateCombat(NpcInstance instance, Location target, WalkingSpeed speed) {
        if (isExternalNavigationPaused(instance) || holdsPose(instance)) {
            instanceRegistry.stopNavigating(instance);
            return;
        }
        instanceRegistry.navigate(instance, target, speed);
    }

    private Location retreatLocation(LivingEntity npc, LivingEntity target, double minimumRange) {
        Location current = npc.getLocation();
        Vector away = current.toVector().subtract(target.getLocation().toVector()).setY(0.0);
        if (away.lengthSquared() < 0.01) {
            away = current.getDirection().setY(0.0).multiply(-1.0);
        }
        if (away.lengthSquared() < 0.01) {
            away = new Vector(1.0, 0.0, 0.0);
        }
        Location targetLocation = target.getLocation();
        double targetDistance = Math.sqrt(Math.pow(current.getX() - targetLocation.getX(), 2.0)
                + Math.pow(current.getZ() - targetLocation.getZ(), 2.0));
        double retreatDistance = Math.max(2.0, minimumRange - targetDistance + 1.5);
        return current.clone().add(away.normalize().multiply(retreatDistance));
    }

    private void engage(NpcInstance instance, NpcDefinition definition, CombatMode mode, LivingEntity entity) {
        CombatState previous = states.get(instance.getId());
        boolean enteringCombat = previous == null || previous.mode != mode
                || !previous.entityId.equals(entity.getUniqueId());
        if (previous != null && previous.mode == CombatMode.FIGHT
                && (mode != CombatMode.FIGHT || !previous.entityId.equals(entity.getUniqueId()))) {
            releaseMobTarget(instance, previous);
        }
        if (!enteringCombat && mode == CombatMode.FIGHT) {
            // Incoming hits must not restart attacks, pursuit timers, or pending casts.
            instanceRegistry.findEntity(instance).ifPresent(npc -> makeMobFightBack(entity, npc));
            return;
        }
        if (previous != null)
            specialAttackService.cancelCast(instance.getId());
        else
            specialAttackService.cancelAutomaticCast(instance.getId());
        states.put(instance.getId(),
                new CombatState(mode, entity.getUniqueId(), combatantName(entity), entity.getLocation(),
                        currentTick + (mode == CombatMode.FLEE ? FLEE_TICKS : Long.MAX_VALUE), currentTick));
        if (mode == CombatMode.FIGHT) {
            instanceRegistry.findEntity(instance).ifPresent(npc -> makeMobFightBack(entity, npc));
        }
        // Switching opponents mid-fight is not entering combat again.
        if (previous == null || previous.mode != mode) {
            if (behaviourService != null) {
                behaviourService.trigger(dev.blockfolk.model.BehaviourEvent.COMBAT_ENTERED, instance, entity);
            }
        }
    }

    private LivingEntity findNearestHuntTarget(NpcInstance instance, LivingEntity npc, Set<TargetCategory> categories) {
        if (categories.isEmpty())
            return null;
        return npc.getNearbyEntities(SIGHT_RANGE, SIGHT_RANGE, SIGHT_RANGE).stream()
                .filter(LivingEntity.class::isInstance).map(LivingEntity.class::cast)
                .filter(target -> isAttackable(instance, target))
                .filter(target -> matchesHuntCategory(target, categories))
                .filter(target -> !isTemporarilyUnreachable(instance, target)).filter(npc::hasLineOfSight)
                .min(Comparator.comparingDouble(target -> target.getLocation().distanceSquared(npc.getLocation())))
                .orElse(null);
    }

    private java.util.function.Predicate<LivingEntity> hitPredicate(NpcInstance instance) {
        return victim -> isAttackable(instance, victim);
    }

    private boolean matchesHuntCategory(LivingEntity target, Set<TargetCategory> categories) {
        if (target instanceof Mannequin) {
            return categories.contains(TargetCategory.NPCS);
        }
        if (target instanceof Player) {
            return categories.contains(TargetCategory.PLAYERS);
        }
        if (target instanceof Animals) {
            return categories.contains(TargetCategory.ANIMALS);
        }
        return target instanceof Enemy && categories.contains(TargetCategory.MOBS);
    }

    private FightOptions fightOptions(NpcInstance instance, CombatProfile profile) {
        return fightOptionsOverrides.getOrDefault(instance.getId(), FightOptions.from(profile));
    }

    private boolean isAttackable(NpcInstance attacker, LivingEntity target) {
        if (!target.isValid() || target.isDead() || target.getEntityId() == attacker.getEntityId()
                || navigationService.isNavigator(target)) {
            return false;
        }
        if (target instanceof Player player) {
            NpcDefinition attackerDefinition = definitionRepository.find(attacker.getDefinitionKey()).orElse(null);
            if (attackerDefinition != null
                    && carriesAlliance(player, attackerDefinition.getCombatProfile().alliance())) {
                return false;
            }
            return player.getGameMode() == GameMode.SURVIVAL || player.getGameMode() == GameMode.ADVENTURE;
        }
        if (target instanceof Mannequin) {
            NpcInstance targetInstance = instanceRegistry.findByEntityId(target.getEntityId()).orElse(null);
            if (targetInstance == null) {
                return false;
            }
            NpcDefinition targetDefinition = definitionRepository.find(targetInstance.getDefinitionKey()).orElse(null);
            NpcDefinition attackerDefinition = definitionRepository.find(attacker.getDefinitionKey()).orElse(null);
            return targetDefinition != null && !targetDefinition.getCombatProfile().invulnerable()
                    && (attackerDefinition == null || !allied(attackerDefinition, targetDefinition));
        }
        return target instanceof Mob;
    }

    private boolean carriesAlliance(Player player, String alliance) {
        if (alliance == null) {
            return false;
        }
        for (ItemStack item : player.getInventory().getContents()) {
            if (item == null || item.getType().isAir() || !item.hasItemMeta()) {
                continue;
            }
            ItemMeta meta = item.getItemMeta();
            Component displayName = meta == null ? null : meta.displayName();
            if (displayName != null) {
                String name = LegacyText.plainText(displayName);
                if (alliance.equalsIgnoreCase(name.trim())) {
                    return true;
                }
            }
        }
        return false;
    }

    private LivingEntity resolveAttacker(Entity damager) {
        if (damager instanceof LivingEntity livingEntity) {
            return livingEntity;
        }
        if (damager instanceof Projectile projectile) {
            ProjectileSource shooter = projectile.getShooter();
            if (shooter instanceof LivingEntity livingEntity) {
                return livingEntity;
            }
        }
        return null;
    }

    private void face(LivingEntity npc, LivingEntity target) {
        Vector direction = target.getEyeLocation().toVector().subtract(npc.getEyeLocation().toVector());
        Location location = npc.getLocation();
        location.setDirection(direction);
        npc.setRotation(location.getYaw(), location.getPitch());
        npc.setBodyYaw(location.getYaw());
    }

    private void clearState(NpcInstance instance, CombatExitReason reason) {
        specialAttackService.cancelCast(instance.getId());
        CombatState removed = states.remove(instance.getId());
        if (removed != null) {
            restoreEquipment(instance);
            releaseMobTarget(instance, removed);
            instanceRegistry.stopNavigating(instance);
            if (behaviourService != null) {
                behaviourService.trigger(dev.blockfolk.model.BehaviourEvent.COMBAT_EXITED, instance,
                        Bukkit.getEntity(removed.entityId), reason.describe(removed.opponentName));
            }
        }
    }

    private void restoreEquipment(NpcInstance instance) {
        NpcDefinition definition = definitionRepository.find(instance.getDefinitionKey()).orElse(null);
        LivingEntity npc = instanceRegistry.findEntity(instance).orElse(null);
        if (definition == null || npc == null)
            return;
        npc.getEquipment().setItemInMainHand(equippedItem(definition.getMainHand()), true);
        npc.getEquipment().setItemInOffHand(equippedItem(definition.getOffHand()), true);
    }

    private static ItemStack equippedItem(ItemStack item) {
        return item == null ? ItemStack.empty() : item;
    }

    private void abandonUnreachable(NpcInstance instance, CombatState state) {
        unreachableUntil.put(new TargetKey(instance.getId(), state.entityId),
                currentTick + UNREACHABLE_TARGET_COOLDOWN_TICKS);
        clearState(instance, CombatExitReason.TARGET_UNREACHABLE);
    }

    private boolean isTemporarilyUnreachable(NpcInstance instance, LivingEntity target) {
        return unreachableUntil.getOrDefault(new TargetKey(instance.getId(), target.getUniqueId()), 0L) > currentTick;
    }

    private void makeMobFightBack(LivingEntity target, LivingEntity npc) {
        if (target instanceof Mob mob
                && (mob.getTarget() == null || !mob.getTarget().getUniqueId().equals(npc.getUniqueId()))) {
            mob.setTarget(npc);
        }
    }

    private void releaseMobTarget(NpcInstance instance, CombatState state) {
        Entity target = Bukkit.getEntity(state.entityId);
        LivingEntity npc = instanceRegistry.findEntity(instance).orElse(null);
        if (target instanceof Mob mob && npc != null && mob.getTarget() != null
                && mob.getTarget().getUniqueId().equals(npc.getUniqueId())) {
            mob.setTarget(null);
        }
    }

    private enum CombatMode {
        FLEE, FIGHT
    }

    private record TargetKey(UUID instanceId, UUID targetId) {
    }

    private static final class CombatState {

        private final CombatMode mode;
        private final UUID entityId;
        private final String opponentName;
        private Location lastKnownLocation;
        private final long expiresAt;
        private long nextAttackAt;
        private Location navigationTarget;
        private long nextRepathAt;
        private boolean retreating;
        private long lastSeenAt;
        private long lastProgressAt;
        private Location lastProgressLocation;
        /** The opponent died to this NPC. */
        private boolean defeatedByThisNpc;
        /** The opponent died to someone or something else. */
        private boolean targetDied;

        private CombatState(CombatMode mode, UUID entityId, String opponentName, Location lastKnownLocation,
                long expiresAt, long nextAttackAt) {
            this.mode = mode;
            this.entityId = entityId;
            this.opponentName = opponentName;
            this.lastKnownLocation = lastKnownLocation.clone();
            this.expiresAt = expiresAt;
            this.nextAttackAt = nextAttackAt;
            this.lastSeenAt = nextAttackAt;
            this.lastProgressAt = nextAttackAt;
            this.lastProgressLocation = null;
        }
    }
}
