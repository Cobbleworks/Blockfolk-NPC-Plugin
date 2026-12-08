package dev.blockfolk.model;

import java.util.Objects;

public record CombatProfile(int maxHealth, int armor, int respawnSeconds, AttackReaction attackReaction,
        boolean targetMobs, boolean targetAnimals, boolean targetPlayers, boolean targetNpcs, String alliance,
        boolean showBossBar, int droppedExperience, SpecialAttackOptions specialAttacks, boolean receiveKnockback,
        int attackDamage) {

    public static final boolean DEFAULT_RECEIVE_KNOCKBACK = true;
    public static final int HEALTH_STEP = 5;
    public static final int RESPAWN_STEP_SECONDS = 10;
    public static final int EXPERIENCE_STEP = 5;
    public static final int MAX_HEALTH = 1024;
    /** One armor icon on the HUD is two armor points. */
    public static final int ARMOR_STEP = 2;
    /** Vanilla caps the armor attribute at 30 points, including worn equipment. */
    public static final int MAX_ARMOR = 30;
    /**
     * Unarmed melee damage in HP; matches the hit NPCs dealt before it was
     * configurable.
     */
    public static final int DEFAULT_ATTACK_DAMAGE = 2;
    public static final int ATTACK_DAMAGE_STEP = 1;
    public static final int MAX_ATTACK_DAMAGE = 100;

    public CombatProfile {
        maxHealth = Math.max(0, Math.min(MAX_HEALTH, maxHealth));
        armor = Math.max(0, Math.min(MAX_ARMOR, armor));
        respawnSeconds = Math.max(0, respawnSeconds);
        droppedExperience = Math.max(0, droppedExperience);
        attackDamage = Math.max(0, Math.min(MAX_ATTACK_DAMAGE, attackDamage));
        attackReaction = Objects.requireNonNullElse(attackReaction, AttackReaction.IGNORE);
        alliance = normalizeOptionalText(alliance);
        specialAttacks = Objects.requireNonNullElse(specialAttacks, SpecialAttackOptions.disabled());
    }

    public CombatProfile(int maxHealth, int armor, int respawnSeconds, AttackReaction attackReaction,
            boolean targetMobs, boolean targetAnimals, boolean targetPlayers, boolean targetNpcs, String alliance,
            boolean showBossBar, int droppedExperience, SpecialAttackOptions specialAttacks, boolean receiveKnockback) {
        this(maxHealth, armor, respawnSeconds, attackReaction, targetMobs, targetAnimals, targetPlayers, targetNpcs,
                alliance, showBossBar, droppedExperience, specialAttacks, receiveKnockback, DEFAULT_ATTACK_DAMAGE);
    }

    public CombatProfile(int maxHealth, int armor, int respawnSeconds, AttackReaction attackReaction,
            boolean targetMobs, boolean targetAnimals, boolean targetPlayers, boolean targetNpcs, String alliance,
            boolean showBossBar, int droppedExperience, SpecialAttackOptions specialAttacks) {
        this(maxHealth, armor, respawnSeconds, attackReaction, targetMobs, targetAnimals, targetPlayers, targetNpcs,
                alliance, showBossBar, droppedExperience, specialAttacks, DEFAULT_RECEIVE_KNOCKBACK);
    }

    public CombatProfile(int maxHealth, int respawnSeconds, AttackReaction attackReaction, boolean targetMobs,
            boolean targetAnimals, boolean targetPlayers, boolean targetNpcs, String alliance, boolean showBossBar,
            int droppedExperience) {
        this(maxHealth, 0, respawnSeconds, attackReaction, targetMobs, targetAnimals, targetPlayers, targetNpcs,
                alliance, showBossBar, droppedExperience, SpecialAttackOptions.disabled());
    }

    public static CombatProfile disabled() {
        return new CombatProfile(0, 0, AttackReaction.IGNORE, false, false, false, false, null, false, 0);
    }

    public boolean invulnerable() {
        return maxHealth == 0;
    }

    public CombatProfile withMaxHealth(int maxHealth) {
        return new CombatProfile(maxHealth, armor, respawnSeconds, attackReaction, targetMobs, targetAnimals,
                targetPlayers, targetNpcs, alliance, showBossBar, droppedExperience, specialAttacks, receiveKnockback,
                attackDamage);
    }

    public CombatProfile withArmor(int armor) {
        return new CombatProfile(maxHealth, armor, respawnSeconds, attackReaction, targetMobs, targetAnimals,
                targetPlayers, targetNpcs, alliance, showBossBar, droppedExperience, specialAttacks, receiveKnockback,
                attackDamage);
    }

    public CombatProfile withRespawnSeconds(int respawnSeconds) {
        return new CombatProfile(maxHealth, armor, respawnSeconds, attackReaction, targetMobs, targetAnimals,
                targetPlayers, targetNpcs, alliance, showBossBar, droppedExperience, specialAttacks, receiveKnockback,
                attackDamage);
    }

    public CombatProfile withAttackReaction(AttackReaction attackReaction) {
        return new CombatProfile(maxHealth, armor, respawnSeconds, attackReaction, targetMobs, targetAnimals,
                targetPlayers, targetNpcs, alliance, showBossBar, droppedExperience, specialAttacks, receiveKnockback,
                attackDamage);
    }

    public CombatProfile withTargetMobs(boolean targetMobs) {
        return new CombatProfile(maxHealth, armor, respawnSeconds, attackReaction, targetMobs, targetAnimals,
                targetPlayers, targetNpcs, alliance, showBossBar, droppedExperience, specialAttacks, receiveKnockback,
                attackDamage);
    }

    public CombatProfile withTargetAnimals(boolean targetAnimals) {
        return new CombatProfile(maxHealth, armor, respawnSeconds, attackReaction, targetMobs, targetAnimals,
                targetPlayers, targetNpcs, alliance, showBossBar, droppedExperience, specialAttacks, receiveKnockback,
                attackDamage);
    }

    public CombatProfile withTargetPlayers(boolean targetPlayers) {
        return new CombatProfile(maxHealth, armor, respawnSeconds, attackReaction, targetMobs, targetAnimals,
                targetPlayers, targetNpcs, alliance, showBossBar, droppedExperience, specialAttacks, receiveKnockback,
                attackDamage);
    }

    public CombatProfile withTargetNpcs(boolean targetNpcs) {
        return new CombatProfile(maxHealth, armor, respawnSeconds, attackReaction, targetMobs, targetAnimals,
                targetPlayers, targetNpcs, alliance, showBossBar, droppedExperience, specialAttacks, receiveKnockback,
                attackDamage);
    }

    public CombatProfile withAlliance(String alliance) {
        return new CombatProfile(maxHealth, armor, respawnSeconds, attackReaction, targetMobs, targetAnimals,
                targetPlayers, targetNpcs, alliance, showBossBar, droppedExperience, specialAttacks, receiveKnockback,
                attackDamage);
    }

    public CombatProfile withShowBossBar(boolean showBossBar) {
        return new CombatProfile(maxHealth, armor, respawnSeconds, attackReaction, targetMobs, targetAnimals,
                targetPlayers, targetNpcs, alliance, showBossBar, droppedExperience, specialAttacks, receiveKnockback,
                attackDamage);
    }

    public CombatProfile withDroppedExperience(int droppedExperience) {
        return new CombatProfile(maxHealth, armor, respawnSeconds, attackReaction, targetMobs, targetAnimals,
                targetPlayers, targetNpcs, alliance, showBossBar, droppedExperience, specialAttacks, receiveKnockback,
                attackDamage);
    }

    public CombatProfile withSpecialAttacks(SpecialAttackOptions options) {
        return new CombatProfile(maxHealth, armor, respawnSeconds, attackReaction, targetMobs, targetAnimals,
                targetPlayers, targetNpcs, alliance, showBossBar, droppedExperience, options, receiveKnockback,
                attackDamage);
    }

    public CombatProfile withReceiveKnockback(boolean receiveKnockback) {
        return new CombatProfile(maxHealth, armor, respawnSeconds, attackReaction, targetMobs, targetAnimals,
                targetPlayers, targetNpcs, alliance, showBossBar, droppedExperience, specialAttacks, receiveKnockback,
                attackDamage);
    }

    public CombatProfile withAttackDamage(int attackDamage) {
        return new CombatProfile(maxHealth, armor, respawnSeconds, attackReaction, targetMobs, targetAnimals,
                targetPlayers, targetNpcs, alliance, showBossBar, droppedExperience, specialAttacks, receiveKnockback,
                attackDamage);
    }

    public boolean alliedWith(CombatProfile other) {
        // Matches how players are recognised by item name: capitalization is ignored.
        return other != null && alliance != null && alliance.equalsIgnoreCase(other.alliance);
    }

    private static String normalizeOptionalText(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
