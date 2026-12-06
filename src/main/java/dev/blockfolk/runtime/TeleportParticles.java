package dev.blockfolk.runtime;

import java.util.concurrent.ThreadLocalRandom;

import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.World;

/** The purple burst an ender pearl leaves where it lands, without its sound. */
final class TeleportParticles {

    private static final int COUNT = 32;

    private TeleportParticles() {
    }

    static void play(Location location) {
        World world = location == null ? null : location.getWorld();
        if (world == null)
            return;
        ThreadLocalRandom random = ThreadLocalRandom.current();
        for (int i = 0; i < COUNT; i++) {
            // Like vanilla: spread up the body, each particle drifting sideways.
            // A count of 0 makes the offsets the particle's direction.
            world.spawnParticle(Particle.PORTAL, location.getX(), location.getY() + random.nextDouble() * 2.0,
                    location.getZ(), 0, random.nextGaussian(), 0.0, random.nextGaussian(), 1.0);
        }
    }
}
