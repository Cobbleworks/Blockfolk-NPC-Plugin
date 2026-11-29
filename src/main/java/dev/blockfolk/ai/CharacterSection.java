package dev.blockfolk.ai;

import java.util.Locale;

/** One of the five Character sections that make up an AI NPC's prompt. */
public enum CharacterSection {
    IDENTITY("Identity", "Who this NPC is, its name, history, and role"), BEHAVIOUR("Personality & Behaviour",
            "How it speaks, acts, reacts, and treats others"), GOAL("Goal / Role",
                    "What it should accomplish or prioritize"), INFORMATION("Knowledge / Information",
                            "Facts, lore, rules, and local knowledge it may use"), LIKES_DISLIKES("Likes & Dislikes",
                                    "Things it enjoys, avoids, values, or strongly dislikes");

    private final String displayName;
    private final String description;

    CharacterSection(String displayName, String description) {
        this.displayName = displayName;
        this.description = description;
    }

    public String displayName() {
        return displayName;
    }

    public String description() {
        return description;
    }

    /** The key this section is stored under in YAML. */
    public String configKey() {
        return name().toLowerCase(Locale.ROOT).replace('_', '-');
    }

    public static CharacterSection fromConfigKey(String key) {
        if (key == null)
            return null;
        for (CharacterSection section : values()) {
            if (section.configKey().equalsIgnoreCase(key.trim()))
                return section;
        }
        return null;
    }

    /** This section's text in {@code settings}. */
    public String of(AiControlSettings settings) {
        return switch (this) {
            case IDENTITY -> settings.identity();
            case BEHAVIOUR -> settings.behaviour();
            case GOAL -> settings.goal();
            case INFORMATION -> settings.information();
            case LIKES_DISLIKES -> settings.likesDislikes();
        };
    }

    /**
     * {@code settings} with this section replaced. Unlike the Character editor's
     * setters, this keeps the enabled flag as it was.
     */
    public AiControlSettings replaceIn(AiControlSettings settings, String value) {
        String identity = this == IDENTITY ? value : settings.identity();
        String behaviour = this == BEHAVIOUR ? value : settings.behaviour();
        String goal = this == GOAL ? value : settings.goal();
        String information = this == INFORMATION ? value : settings.information();
        String likesDislikes = this == LIKES_DISLIKES ? value : settings.likesDislikes();
        return new AiControlSettings(identity, behaviour, likesDislikes, goal, information, settings.allowedActions(),
                settings.enabled(), settings.respondToChat(), settings.memoryEnabled(), settings.sharedConversation(),
                settings.respondToNpc());
    }
}
