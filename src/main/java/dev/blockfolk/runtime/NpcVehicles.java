package dev.blockfolk.runtime;

import java.util.Locale;

import org.bukkit.NamespacedKey;
import org.bukkit.entity.Boat;
import org.bukkit.entity.Entity;
import org.bukkit.entity.minecart.RideableMinecart;
import org.bukkit.persistence.PersistentDataType;

/**
 * Vehicles an NPC can ride: rideable minecarts and every boat or raft. The
 * invisible armor stand used for the sitting pose is deliberately excluded.
 */
public final class NpcVehicles {

    /**
     * SteelFleet tags its seats with {@code <kind>:<vehicle id>}, for example
     * {@code truck:12}.
     */
    private static final NamespacedKey STEELFLEET_SEAT = NamespacedKey.fromString("steelfleet:seat");

    private NpcVehicles() {
    }

    public static boolean isTransport(Entity entity) {
        return entity instanceof RideableMinecart || entity instanceof Boat;
    }

    /** Whether an auto-boarding NPC may take this vehicle: valid and unoccupied. */
    public static boolean isBoardable(Entity entity) {
        return isTransport(entity) && entity.isValid() && entity.getPassengers().isEmpty();
    }

    /**
     * A readable kind such as "minecart", "oak boat", "bamboo chest raft", or, for
     * a SteelFleet seat, the vehicle kind such as "truck".
     */
    public static String describe(Entity entity) {
        String seat = entity.getPersistentDataContainer().get(STEELFLEET_SEAT, PersistentDataType.STRING);
        if (seat != null && !seat.isBlank())
            return readable(seat.split(":", 2)[0]);
        return readable(entity.getType().name());
    }

    static String readable(String typeName) {
        return typeName.toLowerCase(Locale.ROOT).replace('_', ' ');
    }
}
