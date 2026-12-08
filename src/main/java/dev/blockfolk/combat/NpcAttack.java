package dev.blockfolk.combat;

import org.bukkit.entity.LivingEntity;
import org.bukkit.inventory.ItemStack;

/**
 * A single, selectable NPC attack implementation.
 */
public interface NpcAttack {

    double rangeSquared();

    /**
     * Distance the NPC tries to keep so projectiles do not immediately collide
     * nearby.
     */
    default double minimumRangeSquared() {
        return 0.0;
    }

    int cooldownTicks();

    /**
     * @param baseDamage
     *            the NPC's configured unarmed hit damage in HP; weapons add their
     *            usual bonus on top
     */
    void execute(LivingEntity attacker, LivingEntity target, double baseDamage);

    /** Whether this attack shoots arrows, so it can use {@link ArrowAmmo}. */
    default boolean shootsArrows() {
        return false;
    }

    /**
     * Like {@link #execute(LivingEntity, LivingEntity, double)}, shooting one
     * {@code ammo} arrow; null shoots a plain arrow. Only attacks that
     * {@link #shootsArrows} use it.
     */
    default void execute(LivingEntity attacker, LivingEntity target, double baseDamage, ItemStack ammo) {
        execute(attacker, target, baseDamage);
    }
}
