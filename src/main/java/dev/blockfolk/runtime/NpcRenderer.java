package dev.blockfolk.runtime;

import java.util.Optional;

import org.bukkit.Location;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Pose;

import dev.blockfolk.model.NpcDefinition;
import dev.blockfolk.model.NpcInstance;
import dev.blockfolk.model.NpcPose;
import net.kyori.adventure.text.Component;

public interface NpcRenderer {

    void start();

    void stop();

    boolean spawn(NpcInstance instance, NpcDefinition definition);

    void destroy(NpcInstance instance);

    default void destroyPermanently(NpcInstance instance) {
        destroy(instance);
    }

    void refresh(NpcInstance instance, NpcDefinition definition);

    boolean move(NpcInstance instance, Location location);

    default Optional<Location> currentLocation(NpcInstance instance) {
        return Optional.empty();
    }

    Optional<LivingEntity> findLivingEntity(NpcInstance instance);

    /**
     * Tracks {@code entity} as the instance's entity. Used when a tagged entity
     * loads in a chunk other than the one at the instance's stored location, where
     * a lookup would not search.
     */
    default void adopt(NpcInstance instance, LivingEntity entity) {
    }

    /**
     * The vehicle the NPC is riding, if any: a minecart, a boat, or another
     * plugin's seat. The sitting seat is not a vehicle.
     */
    default Optional<Entity> vehicle(NpcInstance instance) {
        return Optional.empty();
    }

    /**
     * Seats the NPC in a minecart or boat. Returns false when the vehicle refused
     * it.
     */
    default boolean board(NpcInstance instance, Entity vehicle) {
        return false;
    }

    /** Leaves the ridden minecart or boat at a safe dismount spot. */
    default boolean leaveVehicle(NpcInstance instance) {
        return false;
    }

    void pose(NpcInstance instance, Pose pose);

    /** The pose the NPC is in now, including sitting. */
    default NpcPose currentPose(NpcInstance instance) {
        return NpcPose.STANDING;
    }

    default void sit(NpcInstance instance) {
    }

    void stand(NpcInstance instance);

    /**
     * Plays the wave. Returns how many ticks it plays, so an action sequence can
     * let it finish before the next action; 0 when nothing was played.
     */
    int wave(NpcInstance instance);

    /**
     * Starts a jump. Returns how many ticks until the NPC has landed again, also
     * when a jump was already under way; 0 when it cannot jump (riding, or in the
     * air).
     */
    int jump(NpcInstance instance);

    void lookAt(NpcInstance instance, Location target);

    /**
     * Shows a dialog line above the NPC, or clears it (null). Returns false when
     * the NPC is not loaded; the line still appears once it is.
     */
    default boolean setDialogLine(NpcInstance instance, Component line) {
        return false;
    }
}
