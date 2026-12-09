package dev.blockfolk.model;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

/**
 * The settings of a Give Item action: what the NPC hands over, how many, and to
 * whom.
 *
 * <p>
 * {@code item} is null for everything the NPC carries, else an item type key
 * ({@code wheat}) or {@code item:<data>} for one exact item, as Deliver tasks
 * store it. {@code recipient} is {@link #TRIGGER}, {@link #DROP}, or a scene
 * role reference ({@code role:<id>}).
 */
public record GiveItem(String item, int amount, String recipient) {

    public static final int MAX_AMOUNT = 999;
    /** Whoever triggered the row: a player or an NPC, else the nearest player. */
    public static final String TRIGGER = "trigger";
    /** On the ground in front of the NPC. */
    public static final String DROP = "drop";

    public GiveItem {
        item = item == null || item.isBlank() ? null : item.trim();
        amount = Math.clamp(amount, 1, MAX_AMOUNT);
        recipient = recipient == null || recipient.isBlank() ? TRIGGER : recipient.trim();
    }

    /** What a new Give Item action starts with. */
    public static GiveItem defaults() {
        return new GiveItem(null, 1, TRIGGER);
    }

    /**
     * Reads a stored value. An empty one is a former Drop Inventory action: all
     * carried items go into nearby containers or onto the ground.
     */
    public static GiveItem fromStored(String value) {
        if (value == null || value.isBlank())
            return new GiveItem(null, 1, DROP);
        Map<String, String> sections = new HashMap<>();
        for (String section : value.trim().split(";")) {
            String[] pair = section.split("=", 2);
            if (pair.length == 2)
                sections.put(pair[0].trim(), pair[1].trim());
        }
        int amount = 1;
        try {
            amount = Integer.parseInt(sections.getOrDefault("amount", "1"));
        } catch (NumberFormatException ignored) {
            // A hand-edited amount that is not a number gives one.
        }
        return new GiveItem(sections.get("item"), amount, sections.get("to"));
    }

    public String storedValue() {
        return "item=" + (item == null ? "" : item) + ";amount=" + amount + ";to=" + recipient;
    }

    /** Whether the NPC hands over everything it carries rather than one item. */
    public boolean everything() {
        return item == null;
    }

    public boolean drops() {
        return DROP.equals(recipient);
    }

    /** The scene role receiving the items, if a role does. */
    public Optional<String> roleId() {
        return SceneRole.referencedId(recipient);
    }

    public GiveItem withItem(String updated) {
        return new GiveItem(updated, amount, recipient);
    }

    public GiveItem withAmount(int updated) {
        return new GiveItem(item, updated, recipient);
    }

    public GiveItem withRecipient(String updated) {
        return new GiveItem(item, amount, updated);
    }
}
