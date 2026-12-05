package dev.blockfolk.ai;

import java.util.EnumSet;
import java.util.Locale;
import java.util.Set;

public enum AiActionType {
    SAY("Speak"), PLAY_ANIMATION("Play Animation"), START_COMBAT("Start Combat"), STOP_COMBAT("Stop Combat"), FLEE_FROM(
            "Flee"), FOLLOW("Follow"), UNFOLLOW("Unfollow"), INTERACT("Interact"), MOVE_TO("Move To"), HARVEST("Harvest"), RETURN_HOME("Return Home"), START_ROUTE(
                            "Start Route"), PAUSE_ROUTE("Pause Route"), REMEMBER_FACT(
                                    "Remember Fact"), REMEMBER_LOCATION("Remember Location"), DROP_ITEM(
                                            "Drop Item"), ENTER_VEHICLE("Enter Vehicle"), EXIT_VEHICLE(
                                                    "Exit Vehicle"), DO_NOTHING("Do Nothing");

    private final String displayName;

    AiActionType(String displayName) {
        this.displayName = displayName;
    }

    public String displayName() {
        return displayName;
    }

    public static AiActionType fromModel(String value) {
        String normalized = value.trim().toUpperCase(Locale.ROOT).replace('-', '_');
        // Mine Blocks was merged into Harvest; old settings and model calls map to it.
        if (normalized.equals("MINE_BLOCKS"))
            return HARVEST;
        return valueOf(normalized);
    }

    public static Set<AiActionType> safeDefaults() {
        return EnumSet.of(SAY, PLAY_ANIMATION, DO_NOTHING);
    }
}
