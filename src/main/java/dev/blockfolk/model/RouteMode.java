package dev.blockfolk.model;

import java.util.Locale;

/**
 * How NPCs walk a route. {@link #AUTO}, the default, derives it from the drawn
 * shape (see {@link RouteLayout}); the others state it outright.
 */
public enum RouteMode {
    /** A closed shape loops, an open one walks back and forth. */
    AUTO("auto", "Auto", "Loops if the shape is closed, else back and forth"),
    LOOP("loop", "Loop", "Goes round and round"),
    BACK_AND_FORTH("back-and-forth", "Back and forth", "Walks to an end, turns, repeats"),
    /** Start to End, then stops: an errand or a scene walk. */
    ONCE("once", "Once", "Walks from Start to End, then stops"),
    /** Start to End and back to Start, then stops. */
    THERE_AND_BACK("there-and-back", "There and back", "Walks to End and back to Start, then stops");

    private final String storedName;
    private final String label;
    private final String description;

    RouteMode(String storedName, String label, String description) {
        this.storedName = storedName;
        this.label = label;
        this.description = description;
    }

    public String storedName() {
        return storedName;
    }

    public String label() {
        return label;
    }

    public String description() {
        return description;
    }

    /** Whether the walk has a Start and an End and stops when done. */
    public boolean directional() {
        return this == ONCE || this == THERE_AND_BACK;
    }

    /**
     * How often an NPC may turn at a line end before the walk is done: none for
     * Once, one for There and back, unlimited (-1) otherwise.
     */
    public int turns() {
        return switch (this) {
            case ONCE -> 0;
            case THERE_AND_BACK -> 1;
            default -> -1;
        };
    }

    /** The next mode, for cycling through them in menus. */
    public RouteMode next() {
        RouteMode[] modes = values();
        return modes[(ordinal() + 1) % modes.length];
    }

    /** The stored mode, or {@link #AUTO} for a missing or unknown value. */
    public static RouteMode fromStored(String value) {
        if (value == null)
            return AUTO;
        String normalized = value.trim().toLowerCase(Locale.ROOT).replace('_', '-').replace(' ', '-');
        for (RouteMode mode : values()) {
            if (mode.storedName.equals(normalized))
                return mode;
        }
        return AUTO;
    }
}
