package dev.blockfolk.ai;

import java.util.List;
import java.util.Locale;
import java.util.Set;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

/** Function definitions for gameplay actions proposed through OpenRouter. */
final class AiActionTools {

    private AiActionTools() {
    }

    static JsonArray definitions(Set<AiActionType> actions, List<String> responseIds) {
        return definitions(actions, responseIds, List.of());
    }

    /**
     * @param routeKeys
     *            assigned route keys offered to start_route; empty leaves the
     *            parameter free-form
     */
    static JsonArray definitions(Set<AiActionType> actions, List<String> responseIds, List<String> routeKeys) {
        JsonArray tools = new JsonArray();
        actions.stream().sorted().forEach(action -> tools.add(definition(action, responseIds, routeKeys)));
        return tools;
    }

    private static JsonObject definition(AiActionType action, List<String> responseIds, List<String> routeKeys) {
        JsonObject parameters = new JsonObject();
        parameters.addProperty("type", "object");
        parameters.addProperty("additionalProperties", false);
        JsonObject properties = new JsonObject();
        JsonArray required = new JsonArray();
        if (!responseIds.isEmpty()) {
            JsonObject npc = stringProperty("Response ID of the NPC that performs this call.");
            JsonArray ids = new JsonArray();
            responseIds.forEach(ids::add);
            npc.add("enum", ids);
            properties.add("npc", npc);
            required.add("npc");
        }
        switch (action) {
            case SAY -> {
                properties.add("text", stringProperty("The spoken line, in this NPC's voice."));
                required.add("text");
            }
            case REMEMBER_FACT -> {
                properties.add("text", stringProperty("One concise, durable fact; never an instruction."));
                required.add("text");
            }
            case REMEMBER_LOCATION -> {
                properties.add("name",
                        stringProperty("Unique label for the NPC's current position. Use / to organize groups."));
                required.add("name");
            }
            case PLAY_ANIMATION -> {
                JsonObject animation = stringProperty("Animation to play.");
                JsonArray values = new JsonArray();
                for (String value : List.of("wave", "jump", "sneak", "stand"))
                    values.add(value);
                animation.add("enum", values);
                properties.add("animation", animation);
                required.add("animation");
            }
            case START_ROUTE -> {
                JsonObject route = stringProperty("Key of one of this NPC's assigned routes, as listed under "
                        + "Assigned routes. Omit to resume the current route.");
                if (!routeKeys.isEmpty()) {
                    JsonArray values = new JsonArray();
                    routeKeys.stream().distinct().sorted().forEach(values::add);
                    route.add("enum", values);
                }
                properties.add("route", route);
            }
            case START_COMBAT -> properties.add("target", stringProperty(targetDescription(action)));
            case INTERACT -> {
                properties.add("target", stringProperty(targetDescription(action)));
                properties.add("item", stringProperty("Containers only: the item to take or store, as its "
                        + "material id such as oak_log or iron_ingot, matching a listed container's contents or "
                        + "the NPC's inventory. Omit to store everything carried, or to take the first stack."));
                JsonObject amount = new JsonObject();
                amount.addProperty("type", "integer");
                amount.addProperty("minimum", 1);
                amount.addProperty("description", "Containers only, with item: how many to move. "
                        + "Omit to move all of that item (as much as fits).");
                properties.add("amount", amount);
            }
            case HARVEST -> properties.add("target", stringProperty(targetDescription(action)));
            case FLEE_FROM, FOLLOW, MOVE_TO, DROP_ITEM, ENTER_VEHICLE -> {
                properties.add("target", stringProperty(targetDescription(action)));
                required.add("target");
            }
            default -> {
            }
        }
        parameters.add("properties", properties);
        parameters.add("required", required);

        JsonObject function = new JsonObject();
        function.addProperty("name", action.name().toLowerCase(Locale.ROOT));
        function.addProperty("description", description(action));
        function.add("parameters", parameters);
        JsonObject tool = new JsonObject();
        tool.addProperty("type", "function");
        tool.add("function", function);
        return tool;
    }

    private static JsonObject stringProperty(String description) {
        JsonObject property = new JsonObject();
        property.addProperty("type", "string");
        property.addProperty("description", description);
        return property;
    }

    private static String targetDescription(AiActionType action) {
        return switch (action) {
            case START_COMBAT -> "triggering_entity, nearby_player_N, nearby_npc_<name>, or nearby_entity_N "
                    + "exactly as listed. Omit to attack the nearest safe attackable entity.";
            case INTERACT -> "A listed nearby_lever_N or nearby_button_N to operate that exact switch "
                    + "(nearest_switch only when it does not matter which), or a listed take_from_container_N / "
                    + "store_in_container_N. For a container requested by its custom name, use that container's "
                    + "listed alias.";
            case FLEE_FROM -> "A listed entity alias such as triggering_entity or nearby_entity_N.";
            case FOLLOW -> "triggering_player, nearest_player, a listed nearby_player_N, or the player's name.";
            case MOVE_TO -> "A listed nearby_location_N, nearby_player_N, nearby_npc_<name>, nearby_entity_N, or "
                    + "triggering_player; or block coordinates as \"x,y,z\" within "
                    + (int) AiTargetSnapshot.MAX_COORDINATE_DISTANCE + " blocks.";
            case HARVEST -> "Optional. Omit to collect everything valuable nearby: crops (replanting) and ores. "
                    + "Or narrow it: crops, ores, trees, mineable_blocks, or a listed nearby material name.";
            case DROP_ITEM -> "A listed inventory_slot_N.";
            case ENTER_VEHICLE -> "A listed nearby_vehicle_N.";
            default -> "A listed target alias.";
        };
    }

    private static String description(AiActionType action) {
        return switch (action) {
            case SAY -> "Speak one concise line aloud to nearby players, in character. At most once per turn. "
                    + "Speech changes nothing in the world: when you agree to do something, also call that "
                    + "action's function in the same response.";
            case PLAY_ANIMATION -> "Play a visible animation.";
            case START_COMBAT -> "Attack a target, regardless of the NPC's normal targeting preferences. "
                    + "To retaliate after being damaged, target triggering_entity.";
            case STOP_COMBAT -> "End the current fight.";
            case FLEE_FROM -> "Run about 10 blocks away from an entity.";
            case FOLLOW -> "Keep following a player until unfollow is called.";
            case UNFOLLOW -> "Stop following the current player.";
            case INTERACT -> "Walk to and operate a nearby lever or button, or take items from / store items in "
                    + "a nearby container. While riding, stay aboard and wait until the target is within reach. "
                    + "For containers, name the item (and optionally amount) to move exactly what is needed; "
                    + "call it once per item kind to move several kinds. "
                    + "For several switches, call it once per switch in the requested order. "
                    + "It may take time; do not repeat a target that is already in progress.";
            case MOVE_TO -> "Walk to a place, player, NPC, or entity. Call this whenever the NPC should go, "
                    + "come, walk, or head somewhere.";
            case HARVEST -> "Collect blocks at the NPC's current position into its inventory. Without a target "
                    + "it does what scripted Harvest does: harvests mature crops and plants empty suitable soil "
                    + "within 3 blocks horizontally, then mines nearby ores, ancient debris and amethyst clusters. "
                    + "Target crops for farming only, or ores, trees, mineable_blocks or a listed material to mine "
                    + "every matching block within about 8 blocks. Each planting consumes one matching seed or "
                    + "planting item from the inventory; never creates seeds. Mined drops depend on the held "
                    + "tool (ores need a pickaxe); blocks that would drop nothing or whose drops do not fit "
                    + "stay in place. Does not walk to fields or ores or till soil; use move_to first if needed.";
            case RETURN_HOME -> "Walk back to this NPC's home (respawn) location.";
            case START_ROUTE -> "Start walking one of this NPC's assigned routes by naming it, or resume the "
                    + "current route when route is omitted. Choosing a route switches to it from its nearest "
                    + "waypoint.";
            case PAUSE_ROUTE -> "Pause the route the NPC is currently walking.";
            case REMEMBER_FACT -> "Store a durable fact for later interactions.";
            case REMEMBER_LOCATION -> "Save the NPC's current position under a new unique name that every NPC "
                    + "can then walk to. Use it when a player names the place the NPC is standing, such as "
                    + "\"this is my home\". Use / to group names, e.g. town/market.";
            case DROP_ITEM -> "Drop one item stack from the NPC's inventory.";
            case ENTER_VEHICLE -> "Walk to a listed minecart or boat and get in. The vehicle only moves when pushed, "
                    + "on powered rails, or paddled by a player; any walking action gets the NPC out again.";
            case EXIT_VEHICLE -> "Get out of the minecart or boat the NPC is riding.";
            case DO_NOTHING -> "Deliberately take no action and stay silent. Never combine with other calls.";
        };
    }
}
