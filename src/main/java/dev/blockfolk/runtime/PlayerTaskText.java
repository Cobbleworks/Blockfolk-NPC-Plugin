package dev.blockfolk.runtime;

import java.util.Locale;
import java.util.Optional;
import java.util.function.Function;

import org.bukkit.Material;

import dev.blockfolk.model.ActionLocation;
import dev.blockfolk.model.LocationLink;
import dev.blockfolk.model.NpcDefinition;
import dev.blockfolk.model.PlayerTask;
import dev.blockfolk.model.Scene;
import dev.blockfolk.repository.NpcDefinitionRepository;
import dev.blockfolk.repository.SceneRepository;

/**
 * Words for Player Tasks, shared by the sidebar, chat, and the editor: "Bring
 * Wheat to Farmer", "Defeat Zombie", "Go to Market Square".
 */
public final class PlayerTaskText {

    private final NpcDefinitionRepository definitions;
    private final SceneRepository scenes;
    private final Function<String, Optional<String>> locationNames;

    public PlayerTaskText(NpcDefinitionRepository definitions, SceneRepository scenes,
            Function<String, Optional<String>> locationNames) {
        this.definitions = definitions;
        this.scenes = scenes;
        this.locationNames = locationNames;
    }

    /**
     * What the player reads: the task's own text, or one made from its settings.
     * {@code roleId} is the role that gives the task.
     */
    public String describe(PlayerTask task, String sceneKey, String roleId) {
        if (task.text() != null)
            return task.text();
        return generated(task, sceneKey, roleId);
    }

    /** The text made from the task's settings, ignoring its own text. */
    public String generated(PlayerTask task, String sceneKey, String roleId) {
        return switch (task.kind()) {
            case GO_TO -> "Go to " + locationName(task.target());
            case KILL -> "Defeat " + killName(task.target(), sceneKey);
            case DELIVER -> "Bring " + itemName(task.target()) + " to " + npcName(task.npc(), sceneKey, roleId);
            case TALK -> "Talk to " + npcName(task.npc(), sceneKey, roleId);
            case USE_BLOCK -> "Use the " + blockName(task.target());
        };
    }

    public String locationName(String value) {
        if (value == null)
            return "a place";
        Optional<String> linked = LocationLink.key(value);
        if (linked.isPresent())
            return locationNames.apply(linked.get()).orElse(linked.get());
        return ActionLocation.parse(value).map(location -> coordinates(location.x(), location.y(), location.z()))
                .orElse("a place");
    }

    /**
     * What a Defeat task asks for: a mob type, an NPC preset, or a role of the
     * scene ({@code sceneKey} may be null when no scene is at hand).
     */
    public String killName(String target, String sceneKey) {
        if (target == null)
            return "hostile mobs";
        Optional<String> preset = PlayerTask.presetKey(target);
        if (preset.isPresent())
            return presetName(preset.get());
        Optional<String> role = PlayerTask.roleId(target);
        if (role.isPresent()) {
            Scene scene = sceneKey == null ? null : scenes.find(sceneKey).orElse(null);
            String presetKey = scene == null
                    ? null
                    : scene.findRole(role.get()).map(found -> found.getPresetKey()).orElse(null);
            return presetName(presetKey == null ? role.get() : presetKey);
        }
        return pretty(target);
    }

    public String itemName(String target) {
        return DeliveryItem.name(target);
    }

    public String blockName(String target) {
        return blockTarget(target).map(BlockTarget::name).orElse("block");
    }

    /**
     * Who receives a delivery or must be talked to: {@code npc:<preset>}, a role of
     * the scene, or the NPC giving the task.
     */
    public String npcName(String npc, String sceneKey, String roleId) {
        Optional<String> preset = PlayerTask.presetKey(npc);
        if (preset.isPresent())
            return presetName(preset.get());
        String role = PlayerTask.roleId(npc).orElse(roleId);
        Scene scene = sceneKey == null ? null : scenes.find(sceneKey).orElse(null);
        String presetKey = scene == null ? null : scene.findRole(role).map(found -> found.getPresetKey()).orElse(null);
        return presetKey == null ? "the NPC" : presetName(presetKey);
    }

    public String presetName(String presetKey) {
        return definitions.find(presetKey).map(NpcDefinition::getDisplayName).orElse(presetKey);
    }

    /** "zombie_villager" → "Zombie Villager". */
    public static String pretty(String key) {
        String plain = key.contains(":") ? key.substring(key.indexOf(':') + 1) : key;
        StringBuilder out = new StringBuilder();
        for (String word : plain.toLowerCase(Locale.ROOT).split("[_\\s]+")) {
            if (word.isEmpty())
                continue;
            if (!out.isEmpty())
                out.append(' ');
            out.append(Character.toUpperCase(word.charAt(0))).append(word.substring(1));
        }
        return out.isEmpty() ? key : out.toString();
    }

    private static String coordinates(double x, double y, double z) {
        return (long) Math.floor(x) + ", " + (long) Math.floor(y) + ", " + (long) Math.floor(z);
    }

    // ------------------------------------------------------------ targets

    /** The block a Use Block task names. */
    public record BlockTarget(String worldName, int x, int y, int z, String name) {

        public String serialize(Material material) {
            return worldName + "|" + x + "|" + y + "|" + z + "|" + material.getKey().getKey();
        }

        public String display() {
            return name + " at " + x + ", " + y + ", " + z;
        }
    }

    /** Parses {@code world|x|y|z|type}; the type is optional. */
    public static Optional<BlockTarget> blockTarget(String value) {
        if (value == null)
            return Optional.empty();
        String[] parts = value.split("\\|", -1);
        if (parts.length < 4 || parts[0].isBlank())
            return Optional.empty();
        try {
            String name = parts.length > 4 && !parts[4].isBlank() ? pretty(parts[4]) : "Block";
            return Optional.of(new BlockTarget(parts[0], Integer.parseInt(parts[1].trim()),
                    Integer.parseInt(parts[2].trim()), Integer.parseInt(parts[3].trim()), name));
        } catch (NumberFormatException exception) {
            return Optional.empty();
        }
    }

    public static String blockValue(org.bukkit.block.Block block) {
        return new BlockTarget(block.getWorld().getName(), block.getX(), block.getY(), block.getZ(), "")
                .serialize(block.getType());
    }
}
