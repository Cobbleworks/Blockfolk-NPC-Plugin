package dev.blockfolk.combat;

import org.bukkit.Location;
import org.bukkit.entity.LivingEntity;
import org.bukkit.util.Vector;

import io.papermc.paper.entity.TeleportFlag;

/**
 * A locked trajectory. Only touchdown goes through the persistent instance
 * move.
 */
final class LeapFlight {
    static final int TICKS = 12;
    private static final double[] SIDES = {-0.3, 0.3};
    private final LivingEntity npc;
    private final Location start;
    private final Location end;
    private final long launch;
    private final double height;
    private Location previous;
    private int elapsed;

    private LeapFlight(LivingEntity npc, Location end, long launch) {
        this.npc = npc;
        this.start = npc.getLocation();
        this.previous = start;
        this.end = end;
        this.launch = launch;
        this.height = Math.clamp(start.distance(end) * 0.3, 1.5, 4);
    }

    static LeapFlight plan(LivingEntity npc, Location mark, double range, long tick) {
        Location start = npc.getLocation();
        if (start.getWorld() != mark.getWorld() || start.distanceSquared(mark) > range * range)
            return null;
        Location end = mark.clone();
        Vector flat = end.toVector().subtract(start.toVector()).setY(0);
        if (flat.lengthSquared() > 0.01)
            end.setDirection(flat);
        else
            end.setDirection(start.getDirection());
        if (!NpcSpecialAttackService.safeBlinkDestination(end))
            return null;
        LeapFlight flight = new LeapFlight(npc, end, tick);
        return flight.clear(0, TICKS) ? flight : null;
    }

    private Location point(double step) {
        double t = step / TICKS;
        Location at = end.clone();
        at.setX(start.getX() + (end.getX() - start.getX()) * t);
        at.setY(start.getY() + (end.getY() - start.getY()) * t + 4 * height * t * (1 - t));
        at.setZ(start.getZ() + (end.getZ() - start.getZ()) * t);
        return at;
    }

    // Sample between ticks too, so a long jump cannot skip a thin wall or an
    // unloaded chunk.
    private boolean clear(int from, int to) {
        for (int step = from * 8 + 1; step <= to * 8; step++) {
            Location at = point(step / 8.0);
            for (double dx : SIDES)
                for (double dz : SIDES)
                    if (!NpcSpecialAttackService.clearBody(at.clone().add(dx, 0, dz)))
                        return false;
        }
        return true;
    }

    boolean landed(long tick) {
        return tick - launch >= TICKS;
    }

    boolean advance(long tick) {
        int next = (int) Math.min(TICKS, tick - launch);
        if (!atPrevious() || !clear(elapsed, next) || !NpcSpecialAttackService.safeBlinkDestination(end))
            return false;
        if (next <= elapsed || next == TICKS)
            return true;
        Location at = point(next);
        if (!npc.teleport(at, TeleportFlag.EntityState.RETAIN_PASSENGERS))
            return false;
        previous = at;
        elapsed = next;
        return true;
    }

    private boolean atPrevious() {
        return npc.isValid() && !npc.isDead() && npc.getWorld() == previous.getWorld()
                && npc.getLocation().distanceSquared(previous) < 0.25;
    }

    void cancel() {
        if (elapsed > 0 && atPrevious() && NpcSpecialAttackService.safeBlinkDestination(start))
            npc.teleport(start, TeleportFlag.EntityState.RETAIN_PASSENGERS);
    }

    Location landing() {
        return end;
    }
}
