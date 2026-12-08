package dev.blockfolk.model;

import java.util.Locale;

public enum BehaviourActionType {
    SEND_DIALOG("Send Dialog", true), SHOW_HOLO_DIALOG("Show Holo Dialog", true), ASK_QUESTION("Ask Question",
            false), SET_ROUTE("Set Route", true), RUN_CONSOLE_COMMAND("Run Console Command",
                    true), START_COMBAT("Start Combat", false), CHANGE_FIGHT_OPTIONS("Change Fight Options",
                            true), USE_ABILITY("Use Ability", true), START_NAVIGATION("Resume Route",
                                    false), STOP_NAVIGATION("Pause Route", false), SET_WALK_SPEED("Set Walk Speed",
                                            true), MOVE_TO("Move To", true), TELEPORT_TO("Teleport To", true), WAIT(
                                                    "Wait", true), AI_TRIGGER("AI Trigger", false), INTERACT("Interact",
                                                            false), TAKE_ITEM("Take Item", false), SHOW_INVENTORY(
                                                                    "Show Inventory", false), DROP_INVENTORY(
                                                                            "Drop Inventory", false), HARVEST("Harvest",
                                                                                    false), START_SCENE("Start Scene",
                                                                                            true), STOP_SCENE(
                                                                                                    "Stop Scene",
                                                                                                    true), NEXT_BEAT(
                                                                                                            "Next Beat",
                                                                                                            false), SIT(
                                                                                                                    "Sitting",
                                                                                                                    false), SLEEP(
                                                                                                                            "Sleeping",
                                                                                                                            false), SWIM(
                                                                                                                                    "Swimming",
                                                                                                                                    false), FALL_FLY(
                                                                                                                                            "Fall Flying",
                                                                                                                                            false), STAND(
                                                                                                                                                    "Standing",
                                                                                                                                                    false), SNEAK(
                                                                                                                                                            "Sneaking",
                                                                                                                                                            false), WAVE(
                                                                                                                                                                    "Wave",
                                                                                                                                                                    false), JUMP(
                                                                                                                                                                            "Jump",
                                                                                                                                                                            false), FOLLOW(
                                                                                                                                                                                    "Follow",
                                                                                                                                                                                    false), UNFOLLOW(
                                                                                                                                                                                            "Unfollow",
                                                                                                                                                                                            false), OPEN_SHOP(
                                                                                                                                                                                                    "Open Shop",
                                                                                                                                                                                                    true), GO_BACK(
                                                                                                                                                                                                            "Turn Around",
                                                                                                                                                                                                            false), PLAYER_TASK(
                                                                                                                                                                                                                    "Player Task",
                                                                                                                                                                                                                    true);

    private final String displayName;
    private final boolean requiresValue;

    BehaviourActionType(String displayName, boolean requiresValue) {
        this.displayName = displayName;
        this.requiresValue = requiresValue;
    }

    public String displayName() {
        return displayName;
    }

    public boolean requiresValue() {
        return requiresValue;
    }

    /**
     * Throws IllegalArgumentException for unknown names, including the removed Give
     * Cue and Wait For Cue (scene beats replaced them).
     */
    public static BehaviourActionType fromStored(String value) {
        String normalized = value.trim().toUpperCase(Locale.ROOT);
        // Custom events were replaced by scenes; an old Emit Custom Event now
        // starts the scene migrated from that event.
        if (normalized.equals("EMIT_EVENT"))
            return START_SCENE;
        // Mine Blocks was merged into Harvest, which also collects ores.
        if (normalized.equals("MINE_BLOCKS"))
            return HARVEST;
        return valueOf(normalized);
    }
}
