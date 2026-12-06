package dev.blockfolk.combat;

import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.AbstractArrow;
import org.bukkit.entity.Arrow;
import org.bukkit.Material;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.SpectralArrow;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.PotionMeta;
import org.bukkit.util.Vector;

final class ArrowNpcAttack implements NpcAttack {

    private static final double RANGE = 16.0;
    private static final double MINIMUM_RANGE = 6.0;
    private final boolean crossbow;

    ArrowNpcAttack(boolean crossbow) {
        this.crossbow = crossbow;
    }

    @Override
    public double rangeSquared() {
        return RANGE * RANGE;
    }

    @Override
    public double minimumRangeSquared() {
        return MINIMUM_RANGE * MINIMUM_RANGE;
    }

    @Override
    public int cooldownTicks() {
        return crossbow ? 25 : 20;
    }

    @Override
    public boolean shootsArrows() {
        return true;
    }

    @Override
    public void execute(LivingEntity attacker, LivingEntity target, double baseDamage) {
        execute(attacker, target, baseDamage, null);
    }

    @Override
    public void execute(LivingEntity attacker, LivingEntity target, double baseDamage, ItemStack ammo) {
        ItemStack weapon = attacker.getEquipment().getItemInMainHand();
        double speed = crossbow ? 3.15 : 3.0;
        Vector velocity = aimedVelocity(attacker, target, speed, 0.045);
        AbstractArrow arrow;
        if (ammo != null && ammo.getType() == Material.SPECTRAL_ARROW) {
            arrow = attacker.launchProjectile(SpectralArrow.class, velocity);
        } else {
            Arrow plain = attacker.launchProjectile(Arrow.class, velocity);
            if (ammo != null && ammo.getType() == Material.TIPPED_ARROW
                    && ammo.getItemMeta() instanceof PotionMeta potion)
                applyPotion(plain, potion);
            arrow = plain;
        }
        arrow.setWeapon(weapon.clone());
        int power = weapon.getEnchantmentLevel(Enchantment.POWER);
        // Vanilla arrows start at 2; the velocity multiplier is applied on impact.
        arrow.setDamage(baseDamage + (power == 0 ? 0.0 : 0.5 * power + 0.5));
        arrow.setFireTicks(weapon.containsEnchantment(Enchantment.FLAME) ? 100 : 0);
        arrow.setPierceLevel(crossbow ? weapon.getEnchantmentLevel(Enchantment.PIERCING) : 0);
        arrow.setPickupStatus(AbstractArrow.PickupStatus.DISALLOWED);
        attacker.swingMainHand();
    }

    private static void applyPotion(Arrow arrow, PotionMeta potion) {
        if (potion.getBasePotionType() != null)
            arrow.setBasePotionType(potion.getBasePotionType());
        potion.getCustomEffects().forEach(effect -> arrow.addCustomEffect(effect, true));
        if (potion.hasColor())
            arrow.setColor(potion.getColor());
    }

    static Vector aimedVelocity(LivingEntity attacker, LivingEntity target, double speed, double gravity) {
        return aimedVelocity(attacker.getEyeLocation().toVector(), target.getEyeLocation().toVector(), speed, gravity);
    }

    static Vector aimedVelocity(Vector origin, Vector destination, double speed, double gravity) {
        Vector delta = destination.clone().subtract(origin);
        double flightTicks = Math.max(1.0, delta.length() / speed);
        delta.setY(delta.getY() + 0.5 * gravity * flightTicks * flightTicks);
        return delta.normalize().multiply(speed);
    }
}
