package dev.blockfolk.model;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * Something the scene's player has to do before the role's next action runs,
 * set by a Player Task action in a beat. Beats wait for their rows as usual, so
 * a task holds the beat until it is done, and the scene's own endings (a set
 * time, a time of day) let it run out.
 *
 * <p>
 * {@code target} depends on the kind: a location value for Go To, a mob type
 * key, {@code npc:<preset>} or {@code role:<id>} (only the NPCs playing that
 * role in the same scene run) for Defeat (empty means any hostile mob; mobs must
 * be killed by the player, NPCs count however they die), an item
 * type key or {@code item:<data>} (one exact item) for Deliver, and
 * {@code world|x|y|z} for Use Block. {@code npc} names who receives a delivery
 * or must be talked to: {@code role:<id>} for a role of the same scene,
 * {@code npc:<preset>} for any NPC of that preset, or null for the NPC that
 * gave the task.
 */
public record PlayerTask(Kind kind, String target, String npc, int amount, int radius, String text) {

    public static final int MAX_AMOUNT = 9999;
    public static final int DEFAULT_RADIUS = 3;
    public static final int MIN_RADIUS = 1;
    public static final int MAX_RADIUS = 64;
    public static final int MAX_TEXT_LENGTH = 48;
    public static final String NPC_PREFIX = "npc:";
    public static final String ROLE_PREFIX = SceneRole.REFERENCE_PREFIX;
    public static final String EXACT_ITEM_PREFIX = "item:";

    public enum Kind {
        GO_TO("Go To Location", "Reach a block or saved location"), KILL("Defeat Mobs or NPCs",
                "Defeat a number of mobs or NPCs"), DELIVER("Deliver Items",
                        "Hand items to an NPC by right-clicking it"), TALK("Talk to NPC",
                                "Right-click an NPC"), USE_BLOCK("Use Block",
                                        "Right-click a lever, button, door, or any block");

        private final String displayName;
        private final String summary;

        Kind(String displayName, String summary) {
            this.displayName = displayName;
            this.summary = summary;
        }

        public String displayName() {
            return displayName;
        }

        public String summary() {
            return summary;
        }

        public String storedName() {
            return name().toLowerCase(Locale.ROOT).replace('_', '-');
        }

        public static Kind fromStored(String value) {
            if (value == null)
                return TALK;
            try {
                return valueOf(value.trim().toUpperCase(Locale.ROOT).replace('-', '_'));
            } catch (IllegalArgumentException exception) {
                return TALK;
            }
        }
    }

    public PlayerTask {
        kind = kind == null ? Kind.TALK : kind;
        target = blankToNull(target);
        npc = blankToNull(npc);
        amount = Math.clamp(amount, 1, MAX_AMOUNT);
        radius = Math.clamp(radius, MIN_RADIUS, MAX_RADIUS);
        text = blankToNull(text);
        if (text != null) {
            text = text.replace('\n', ' ').replace('\r', ' ');
            if (text.length() > MAX_TEXT_LENGTH)
                text = text.substring(0, MAX_TEXT_LENGTH);
        }
    }

    /** A new task: talk to the NPC that gives it. */
    public static PlayerTask defaults() {
        return new PlayerTask(Kind.TALK, null, null, 1, DEFAULT_RADIUS, null);
    }

    public boolean countsAmount() {
        return kind == Kind.KILL || kind == Kind.DELIVER;
    }

    /** Kinds that name an NPC who receives the delivery or must be talked to. */
    public boolean namesNpc() {
        return kind == Kind.DELIVER || kind == Kind.TALK;
    }

    /** A Defeat task for an NPC preset or a scene role rather than for mobs. */
    public boolean defeatsNpc() {
        return kind == Kind.KILL && (presetKey(target).isPresent() || roleId(target).isPresent());
    }

    /** Whether the task can be done at all; one without a target is skipped. */
    public boolean isComplete() {
        return switch (kind) {
            case GO_TO, DELIVER, USE_BLOCK -> target != null;
            case KILL, TALK -> true;
        };
    }

    public PlayerTask withKind(Kind updated) {
        // The target means something else for every kind, so it starts over.
        return updated == kind ? this : new PlayerTask(updated, null, npc, amount, radius, text);
    }

    public PlayerTask withTarget(String updated) {
        return new PlayerTask(kind, updated, npc, amount, radius, text);
    }

    public PlayerTask withNpc(String updated) {
        return new PlayerTask(kind, target, updated, amount, radius, text);
    }

    public PlayerTask withAmount(int updated) {
        return new PlayerTask(kind, target, npc, updated, radius, text);
    }

    public PlayerTask withRadius(int updated) {
        return new PlayerTask(kind, target, npc, amount, updated, text);
    }

    public PlayerTask withText(String updated) {
        return new PlayerTask(kind, target, npc, amount, radius, updated);
    }

    /**
     * The encoded item when a Deliver target is {@code item:<data>}: one exact item
     * rather than any item of a type.
     */
    public static Optional<String> exactItemData(String value) {
        return prefixed(value, EXACT_ITEM_PREFIX);
    }

    /** The preset key when {@code value} is {@code npc:<preset>}. */
    public static Optional<String> presetKey(String value) {
        return prefixed(value, NPC_PREFIX);
    }

    /** The role id when {@code value} is {@code role:<id>}. */
    public static Optional<String> roleId(String value) {
        return prefixed(value, ROLE_PREFIX);
    }

    private static Optional<String> prefixed(String value, String prefix) {
        if (value == null || !value.startsWith(prefix) || value.length() == prefix.length())
            return Optional.empty();
        return Optional.of(value.substring(prefix.length()));
    }

    // -------------------------------------------------------------- storage

    public String storedValue() {
        Map<String, String> fields = new LinkedHashMap<>();
        fields.put("kind", kind.storedName());
        if (target != null)
            fields.put("target", target);
        if (npc != null)
            fields.put("npc", npc);
        if (countsAmount())
            fields.put("amount", Integer.toString(amount));
        if (kind == Kind.GO_TO)
            fields.put("radius", Integer.toString(radius));
        if (text != null)
            fields.put("text", text);
        StringBuilder out = new StringBuilder();
        fields.forEach((key, value) -> {
            if (!out.isEmpty())
                out.append(';');
            out.append(key).append('=').append(escape(value));
        });
        return out.toString();
    }

    public static PlayerTask fromStored(String value) {
        Map<String, String> fields = new LinkedHashMap<>();
        if (value != null) {
            for (String section : value.split(";")) {
                String[] pair = section.split("=", 2);
                if (pair.length == 2)
                    fields.put(pair[0].trim(), unescape(pair[1]));
            }
        }
        return new PlayerTask(Kind.fromStored(fields.get("kind")), fields.get("target"), fields.get("npc"),
                parse(fields.get("amount"), 1), parse(fields.get("radius"), DEFAULT_RADIUS), fields.get("text"));
    }

    private static int parse(String value, int fallback) {
        try {
            return value == null ? fallback : Integer.parseInt(value.trim());
        } catch (NumberFormatException exception) {
            return fallback;
        }
    }

    private static String escape(String value) {
        return value.replace("%", "%25").replace(";", "%3B").replace("=", "%3D");
    }

    private static String unescape(String value) {
        return value.replace("%3D", "=").replace("%3B", ";").replace("%25", "%");
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
