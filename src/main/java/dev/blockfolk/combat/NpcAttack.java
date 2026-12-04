package dev.blockfolk.combat;

import org.bukkit.entity.LivingEntity;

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
     * @param baseDamage the NPC's configured unarmed hit damage in HP; weapons add
     *                   their usual bonus on top
     */
    void execute(LivingEntity attacker, LivingEntity target, double baseDamage);
}
