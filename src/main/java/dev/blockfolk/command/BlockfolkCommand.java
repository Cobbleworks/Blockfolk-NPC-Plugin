package dev.blockfolk.command;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import org.bukkit.Location;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import dev.blockfolk.ai.AiControlService;
import dev.blockfolk.ai.OpenRouterClient;
import dev.blockfolk.gui.SceneGuiService;
import dev.blockfolk.gui.GuiService;
import dev.blockfolk.gui.RouteGuiService;
import dev.blockfolk.gui.ShopGuiService;
import dev.blockfolk.model.Scene;
import dev.blockfolk.model.NamedLocation;
import dev.blockfolk.model.NpcColor;
import dev.blockfolk.model.NpcDefinition;
import dev.blockfolk.model.NpcInstance;
import dev.blockfolk.model.Shop;
import dev.blockfolk.runtime.SceneService;
import dev.blockfolk.repository.LocationRepository;
import dev.blockfolk.repository.NpcDefinitionRepository;
import dev.blockfolk.repository.ShopRepository;
import dev.blockfolk.runtime.NpcBehaviourService;
import dev.blockfolk.runtime.NpcInstanceRegistry;
import dev.blockfolk.runtime.NpcShopService;
import dev.blockfolk.util.UiText;
import io.papermc.paper.command.brigadier.BasicCommand;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.format.NamedTextColor;

public final class BlockfolkCommand implements CommandExecutor, TabCompleter, BasicCommand {

    private final NpcDefinitionRepository definitionRepository;
    private final NpcInstanceRegistry instanceRegistry;
    private final GuiService guiService;
    private final RouteGuiService routeGuiService;
    private final SceneGuiService sceneGuiService;
    private final SceneService sceneService;
    private final NpcBehaviourService behaviourService;
    private final LocationRepository locationRepository;
    private final AiControlService aiControlService;
    private final ShopRepository shopRepository;
    private final NpcShopService shopService;
    private final ShopGuiService shopGuiService;
    private final JavaPlugin plugin;
    private dev.blockfolk.runtime.SceneTaskService taskService;

    public BlockfolkCommand(NpcDefinitionRepository definitionRepository, NpcInstanceRegistry instanceRegistry,
            GuiService guiService, RouteGuiService routeGuiService, SceneGuiService sceneGuiService,
            SceneService sceneService, NpcBehaviourService behaviourService, LocationRepository locationRepository,
            AiControlService aiControlService, ShopRepository shopRepository, NpcShopService shopService,
            ShopGuiService shopGuiService, JavaPlugin plugin) {
        this.definitionRepository = definitionRepository;
        this.instanceRegistry = instanceRegistry;
        this.guiService = guiService;
        this.routeGuiService = routeGuiService;
        this.sceneGuiService = sceneGuiService;
        this.sceneService = sceneService;
        this.behaviourService = behaviourService;
        this.locationRepository = locationRepository;
        this.aiControlService = aiControlService;
        this.shopRepository = shopRepository;
        this.shopService = shopService;
        this.shopGuiService = shopGuiService;
        this.plugin = plugin;
    }

    public void setTaskService(dev.blockfolk.runtime.SceneTaskService taskService) {
        this.taskService = taskService;
    }

    @Override
    public void execute(CommandSourceStack commandSourceStack, String[] args) {
        onCommand(commandSourceStack.getSender(), null, "blockfolk", args);
    }

    @Override
    public Collection<String> suggest(CommandSourceStack commandSourceStack, String[] args) {
        return onTabComplete(commandSourceStack.getSender(), null, "blockfolk",
                args.length == 0 ? new String[]{""} : args);
    }

    @Override
    public boolean canUse(CommandSender sender) {
        return sender instanceof Player || sender.hasPermission("blockfolk.admin");
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (sender instanceof Player player && args.length == 4 && args[0].equalsIgnoreCase("config")
                && args[1].equalsIgnoreCase("ai") && args[2].equalsIgnoreCase("mute-me")) {
            Boolean muted = parseToggle(args[3]);
            if (muted == null) {
                player.sendMessage(UiText.error("Use /bf config ai mute-me <on|off>."));
                return true;
            }
            behaviourService.setChatMuted(player, muted);
            player.sendMessage(UiText.success("AI chat mute is now " + (muted ? "on" : "off") + "."));
            return true;
        }
        // Scene tasks belong to players, so every player may list or dismiss them.
        if (args.length >= 1 && (args[0].equalsIgnoreCase("task") || args[0].equalsIgnoreCase("tasks"))) {
            if (!(sender instanceof Player player)) {
                sender.sendMessage(UiText.error("Only players have tasks."));
                return true;
            }
            handleTask(player, args);
            return true;
        }
        if (!sender.hasPermission("blockfolk.admin")) {
            sender.sendMessage(UiText.error("You do not have permission to use Blockfolk."));
            return true;
        }
        if (args.length == 2 && args[0].equalsIgnoreCase("config") && args[1].equalsIgnoreCase("chunkloaders")) {
            List<NpcDefinition> chunkloaders = definitionRepository.findAll().stream()
                    .filter(NpcDefinition::isKeepChunksLoaded).toList();
            if (chunkloaders.isEmpty()) {
                sender.sendMessage(UiText.info("No NPCs have Keep Chunks Loaded enabled."));
                return true;
            }
            sender.sendMessage(UiText.info("NPCs with Keep Chunks Loaded enabled: " + chunkloaders.size()));
            for (NpcDefinition definition : chunkloaders) {
                sender.sendMessage(Component
                        .text("- " + definition.getDisplayName() + " (" + definition.getKey() + ")",
                                NamedTextColor.AQUA)
                        .hoverEvent(Component.text("Click to open the NPC menu.")).clickEvent(ClickEvent
                                .runCommand("/bf npc " + definitionRepository.commandReference(definition) + " edit")));
            }
            return true;
        }
        // "/bf events trigger <name>" is the old custom-event command; custom events
        // became scenes with the same names, so it keeps working for quest plugins.
        if (args.length == 3 && (args[0].equalsIgnoreCase("scene") || args[0].equalsIgnoreCase("scenes"))
                && (args[1].equalsIgnoreCase("start") || args[1].equalsIgnoreCase("stop"))
                || args.length == 3 && args[0].equalsIgnoreCase("events") && args[1].equalsIgnoreCase("trigger")) {
            if (args[1].equalsIgnoreCase("stop"))
                sceneService.stop(args[2], sender);
            else
                sceneService.startManually(args[2], sender, sender instanceof Player player ? player : null);
            return true;
        }
        if (args.length >= 3 && args[0].equalsIgnoreCase("config") && args[1].equalsIgnoreCase("ai")
                && args[2].equalsIgnoreCase("model")) {
            String model = String.join(" ", Arrays.copyOfRange(args, 3, args.length)).trim();
            if (model.isBlank()) {
                String current = aiControlService.model();
                sender.sendMessage(current.isBlank()
                        ? UiText.warning("No AI model is set. Use /bf config ai model <model>.")
                        : UiText.info("Current AI model: '" + current + "'."));
                return true;
            }
            plugin.getConfig().set("openrouter.model", model);
            plugin.saveConfig();
            aiControlService.setModel(model);
            sender.sendMessage(UiText.success("AI model set to '" + model + "'."));
            return true;
        }
        if (args.length >= 3 && args[0].equalsIgnoreCase("config") && args[1].equalsIgnoreCase("ai")
                && args[2].equalsIgnoreCase("reasoning")) {
            String efforts = String.join("|", OpenRouterClient.REASONING_EFFORTS);
            if (args.length == 3) {
                sender.sendMessage(UiText.info("Current AI reasoning effort: '" + aiControlService.reasoningEffort()
                        + "'. Use /bf config ai reasoning <" + efforts + ">."));
                return true;
            }
            String effort = args[3].toLowerCase(Locale.ROOT);
            if (args.length != 4 || !OpenRouterClient.REASONING_EFFORTS.contains(effort)) {
                sender.sendMessage(UiText.error("Use /bf config ai reasoning <" + efforts + ">."));
                return true;
            }
            plugin.getConfig().set("openrouter.reasoning-effort", effort);
            plugin.saveConfig();
            aiControlService.setReasoningEffort(effort);
            sender.sendMessage(UiText.success("AI reasoning effort set to '" + effort + "'."));
            return true;
        }
        if (!(sender instanceof Player player)) {
            sender.sendMessage(UiText.warning("Blockfolk is currently managed in-game."));
            return true;
        }
        if (args.length >= 4 && args[0].equalsIgnoreCase("config") && args[1].equalsIgnoreCase("ai")
                && args[2].equalsIgnoreCase("memory") && args[3].equalsIgnoreCase("forgetnearby")) {
            if (args.length != 5) {
                player.sendMessage(UiText.error("Use /bf config ai memory forgetnearby <radius>."));
                return true;
            }
            double radius;
            try {
                radius = Double.parseDouble(args[4]);
                if (!Double.isFinite(radius) || radius < 0)
                    throw new NumberFormatException();
            } catch (NumberFormatException error) {
                player.sendMessage(UiText.error("Radius must be a non-negative number."));
                return true;
            }
            Location center = player.getLocation();
            double radiusSquared = radius * radius;
            int npcCount = 0;
            int entryCount = 0;
            Set<String> clearedDefinitions = new HashSet<>();
            for (NpcInstance instance : instanceRegistry.findActive()) {
                Location location = instanceRegistry.currentLocation(instance);
                if (location.getWorld() != center.getWorld() || location.distanceSquared(center) > radiusSquared)
                    continue;
                NpcDefinition definition = definitionRepository.find(instance.getDefinitionKey()).orElse(null);
                if (definition == null || !definition.getAiControlSettings().enabled())
                    continue;
                npcCount++;
                if (clearedDefinitions.add(definition.getKey())) {
                    entryCount += definition.getAiMemoryEntries().size();
                    definition.clearAiMemories();
                    definitionRepository.save(definition);
                    aiControlService.resetDefinition(definition);
                }
            }
            player.sendMessage(UiText.success(npcCount + (npcCount == 1 ? " NPC" : " NPCs") + " forgot " + entryCount
                    + (entryCount == 1 ? " memory entry." : " memory entries.")));
            return true;
        }
        if (args.length == 0) {
            guiService.openMain(player);
            return true;
        }
        if (args.length == 1 && args[0].equalsIgnoreCase("abilities")) {
            guiService.openAbilities(player);
            return true;
        }
        if (args.length == 1 && args[0].equalsIgnoreCase("shops")) {
            guiService.openShops(player);
            return true;
        }
        if (args.length == 1 && args[0].equalsIgnoreCase("routes")) {
            routeGuiService.openRoutes(player);
            return true;
        }
        if (args.length == 1 && args[0].equalsIgnoreCase("locations")) {
            routeGuiService.openLocations(player);
            return true;
        }
        if (args.length == 1 && args[0].equalsIgnoreCase("npc")) {
            guiService.openMain(player);
            return true;
        }
        if (args.length == 1 && (args[0].equalsIgnoreCase("scenes") || args[0].equalsIgnoreCase("scene")
                || args[0].equalsIgnoreCase("events"))) {
            sceneGuiService.openScenes(player);
            return true;
        }
        if (args.length == 2 && (args[0].equalsIgnoreCase("scene") || args[0].equalsIgnoreCase("scenes"))) {
            Scene scene = sceneGuiService == null ? null : sceneByName(args[1]);
            if (scene == null) {
                player.sendMessage(UiText
                        .error("Unknown scene: " + args[1] + ". Use /bf scene start|stop <scene> or /bf scenes."));
                return true;
            }
            sceneGuiService.openScript(player, scene.getKey());
            return true;
        }
        if (args.length == 1 && args[0].equalsIgnoreCase("create")) {
            guiService.beginCreate(player);
            return true;
        }
        if (args.length >= 2 && args[0].equalsIgnoreCase("create")) {
            String name = String.join(" ", List.of(args).subList(1, args.length));
            guiService.beginCreate(player, name);
            return true;
        }
        if (args.length >= 1 && args[0].equalsIgnoreCase("shop")) {
            handleShopCommand(player, args);
            return true;
        }
        if (args.length >= 2 && args[0].equalsIgnoreCase("npc")) {
            NpcDefinition definition = resolveNpc(player, args[1]);
            if (definition == null)
                return true;
            if (args.length == 2 || args.length == 3 && args[2].equalsIgnoreCase("edit")) {
                guiService.openEditor(player, definition);
                return true;
            }
            if (handleNpcCommand(player, definition, args))
                return true;
        }
        player.sendMessage(UiText.info(
                "Usage: /bf [npc [name <edit|set|tp|inventory|memory|events|combat|equipment|delete|spawn|duplicate [new name]>]|shop [create <name>|<shop> [rename <name>|preview|restock]]|shops|abilities|routes|locations|task [dismiss [number]]|config <chunkloaders|ai <model|mute-me|memory forgetnearby <radius>>>]"));
        return true;
    }

    private static final String SHOP_USAGE = "Usage: /bf shop [create <name>|<shop> [rename <name>|preview|restock]]";

    private void handleShopCommand(Player player, String[] args) {
        if (args.length == 1) {
            guiService.openShops(player);
            return;
        }
        if (args[1].equalsIgnoreCase("create")) {
            String name = String.join(" ", List.of(args).subList(2, args.length)).trim();
            if (Shop.normalizeKey(name).isEmpty()) {
                player.sendMessage(UiText.error("Use /bf shop create <name> with letters or numbers."));
                return;
            }
            Shop shop = Shop.create(shopRepository.uniqueKey(name), name);
            shopRepository.save(shop);
            player.sendMessage(UiText.success("Created shop '" + shop.name() + "' (" + shop.key() + ")."));
            shopGuiService.edit(player, shop.key(), guiService::openShops);
            return;
        }
        Shop shop = shopRepository.find(args[1]).orElse(null);
        if (shop == null) {
            player.sendMessage(UiText.error("Unknown shop: " + args[1]));
            return;
        }
        if (args.length == 2) {
            shopGuiService.edit(player, shop.key(), guiService::openShops);
            return;
        }
        String action = args[2].toLowerCase(Locale.ROOT);
        if (action.equals("rename") && args.length >= 4) {
            String name = String.join(" ", List.of(args).subList(3, args.length));
            shopRepository.save(shop.withName(name));
            player.sendMessage(UiText.success("Shop renamed."));
            return;
        }
        if (action.equals("preview") && args.length == 3) {
            shopService.open(player, shop);
            return;
        }
        if (action.equals("restock") && args.length == 3) {
            shopService.restockNow(shop);
            player.sendMessage(UiText.success(
                    "Restocked " + shop.name() + (shop.onePagePerDay() ? " and turned to the next page." : ".")));
            return;
        }
        player.sendMessage(UiText.info(SHOP_USAGE));
    }

    private boolean handleNpcCommand(Player player, NpcDefinition definition, String[] args) {
        String action = args[2].toLowerCase(Locale.ROOT);
        switch (action) {
            case "duplicate" -> {
                if (args.length == 3)
                    guiService.beginDuplicate(player, definition);
                else
                    guiService.duplicate(player, definition,
                            String.join(" ", Arrays.copyOfRange(args, 3, args.length)));
            }
            case "events" -> {
                if (args.length != 3)
                    return false;
                guiService.openBehaviours(player, definition, 0);
            }
            case "combat" -> {
                if (args.length != 3)
                    return false;
                guiService.openFightingEditor(player, definition);
            }
            case "equipment", "inventory" -> {
                if (args.length != 3)
                    return false;
                guiService.openInventoryEditor(player, definition);
            }
            case "delete" -> {
                if (args.length != 3)
                    return false;
                int count = instanceRegistry.findByDefinition(definition).size();
                guiService.deleteDefinition(definition);
                player.sendMessage(
                        UiText.success("Deleted '" + definition.getDisplayName() + "' and " + count + " instance(s)."));
            }
            case "spawn" -> {
                if (args.length > 4)
                    return false;
                Location target = args.length == 4 ? resolveLocation(player, args[3]) : player.getLocation();
                if (target == null)
                    return true;
                if (instanceRegistry.spawnPersistent(definition, target) == null)
                    player.sendMessage(UiText.error("Could not spawn the NPC instance."));
                else
                    player.sendMessage(UiText.success("Spawned '" + definition.getDisplayName() + "'."));
            }
            case "set" -> {
                if (args.length < 4)
                    return false;
                return setNpcProperty(player, definition, args);
            }
            case "tp" -> {
                if (args.length < 4 || args.length > 5)
                    return false;
                String direction = args[3].toLowerCase(Locale.ROOT);
                NpcInstance instance = instanceRegistry.findByDefinition(definition).stream().findFirst().orElse(null);
                if (instance == null) {
                    player.sendMessage(UiText.warning("This NPC has no spawned instances."));
                    return true;
                }
                if (direction.equals("to") && args.length == 4) {
                    if (player.teleport(instanceRegistry.currentLocation(instance)))
                        player.sendMessage(UiText.success("Teleported to the NPC."));
                    else
                        player.sendMessage(UiText.error("Could not teleport to the NPC."));
                } else if (direction.equals("here") && args.length == 4
                        || direction.equals("toloc") && args.length == 5) {
                    Location target = direction.equals("here")
                            ? player.getLocation()
                            : resolveLocation(player, args[4]);
                    if (target != null && instanceRegistry.relocate(instance, target, result -> {
                        if (player.isOnline())
                            player.sendMessage(switch (result) {
                                case MOVED -> UiText.success("Teleported the NPC.");
                                case RESPAWNED -> UiText.success("'" + definition.getDisplayName()
                                        + "' was dead, so they were respawned there.");
                                case NOT_LOADED ->
                                    UiText.error("Could not teleport the NPC; its chunk did not load in time.");
                                case FAILED -> UiText.error("Could not teleport the NPC.");
                            });
                    }))
                        player.sendMessage(UiText.info("Loading the NPC's chunk; it is teleported once it is there."));
                } else
                    return false;
            }
            case "memory" -> {
                if (args.length != 4)
                    return false;
                switch (args[3].toLowerCase(Locale.ROOT)) {
                    case "open" -> guiService.openMemories(player, definition);
                    case "clear" -> {
                        definition.clearAiMemories();
                        definitionRepository.save(definition);
                        aiControlService.resetDefinition(definition);
                        player.sendMessage(
                                UiText.success("Cleared memories for '" + definition.getDisplayName() + "'."));
                    }
                    case "on", "off" -> {
                        boolean enabled = args[3].equalsIgnoreCase("on");
                        definition.setAiControlSettings(definition.getAiControlSettings().withMemoryEnabled(enabled));
                        definitionRepository.save(definition);
                        player.sendMessage(UiText.success("AI memory " + (enabled ? "enabled" : "disabled") + "."));
                    }
                    default -> {
                        return false;
                    }
                }
            }
            default -> {
                return false;
            }
        }
        return true;
    }

    private boolean setNpcProperty(Player player, NpcDefinition definition, String[] args) {
        String property = args[3].toLowerCase(Locale.ROOT);
        switch (property) {
            case "spawnpoint" -> {
                if (args.length > 5)
                    return false;
                Location location = args.length == 5 ? resolveLocation(player, args[4]) : player.getLocation();
                if (location == null)
                    return true;
                definition.setSpawnpoint(location);
            }
            case "name" -> {
                if (args.length < 5)
                    return false;
                String name = String.join(" ", Arrays.copyOfRange(args, 4, args.length)).trim();
                if (name.isBlank())
                    return false;
                NpcDefinition conflict = definitionRepository.findNameConflict(name, definition).orElse(null);
                if (conflict != null) {
                    player.sendMessage(UiText.error(GuiService.nameTakenMessage(conflict)));
                    return true;
                }
                definition.setDisplayName(name);
            }
            case "color" -> {
                if (args.length != 5)
                    return false;
                try {
                    definition.setColor(NpcColor.valueOf(args[4].toUpperCase(Locale.ROOT).replace('-', '_')));
                } catch (IllegalArgumentException error) {
                    player.sendMessage(UiText.error("Unknown NPC color: " + args[4]));
                    return true;
                }
            }
            case "pickupitems" -> {
                if (args.length != 5)
                    return false;
                Boolean value = parseToggle(args[4]);
                if (value == null)
                    return false;
                definition.setItemPickup(value);
            }
            case "health" -> {
                if (args.length != 5)
                    return false;
                try {
                    int health = Integer.parseInt(args[4]);
                    if (health < 0 || health > dev.blockfolk.model.CombatProfile.MAX_HEALTH)
                        throw new NumberFormatException();
                    definition.setCombatProfile(definition.getCombatProfile().withMaxHealth(health));
                } catch (NumberFormatException error) {
                    player.sendMessage(UiText.error(
                            "Health must be between 0 and " + dev.blockfolk.model.CombatProfile.MAX_HEALTH + "."));
                    return true;
                }
            }
            default -> {
                return false;
            }
        }
        definitionRepository.save(definition);
        instanceRegistry.refreshDefinition(definition);
        player.sendMessage(UiText.success("Updated " + property + " for '" + definition.getDisplayName() + "'."));
        return true;
    }

    private Location resolveLocation(Player player, String name) {
        if (name.equalsIgnoreCase("here"))
            return player.getLocation();
        NamedLocation saved = locationRepository.find(name).orElse(null);
        if (saved == null) {
            player.sendMessage(UiText.error("Unknown saved location: " + name));
            return null;
        }
        Location location = saved.location().toLocation();
        if (location == null)
            player.sendMessage(UiText.error("The world for location '" + name + "' is not loaded."));
        return location;
    }

    private static Boolean parseToggle(String value) {
        return switch (value.toLowerCase(Locale.ROOT)) {
            case "on" -> true;
            case "off" -> false;
            default -> null;
        };
    }

    /**
     * {@code /bf task} lists the player's tasks; {@code /bf task dismiss [n]} drops
     * them.
     */
    private void handleTask(Player player, String[] args) {
        if (taskService == null) {
            player.sendMessage(UiText.error("Tasks are not available."));
            return;
        }
        if (args.length == 1) {
            taskService.list(player);
            return;
        }
        if (!args[1].equalsIgnoreCase("dismiss") || args.length > 3) {
            player.sendMessage(UiText.error("Use /bf task, or /bf task dismiss [number]."));
            return;
        }
        if (!taskService.hasTasks(player)) {
            player.sendMessage(UiText.info("You have no tasks to dismiss."));
            return;
        }
        Integer number = null;
        if (args.length == 3) {
            try {
                number = Integer.parseInt(args[2]);
            } catch (NumberFormatException exception) {
                player.sendMessage(UiText.error("Use the number shown by /bf task."));
                return;
            }
        }
        if (taskService.dismiss(player, number) == 0)
            player.sendMessage(UiText.error("There is no task number " + args[2] + "; /bf task lists them."));
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (args.length == 2 && args[0].equalsIgnoreCase("task") && sender instanceof Player)
            return filter(List.of("dismiss"), args[1]);
        if (!sender.hasPermission("blockfolk.admin")) {
            if (!(sender instanceof Player))
                return List.of();
            if (args.length == 1)
                return filter(List.of("config", "task"), args[0]);
            if (args.length == 2 && args[0].equalsIgnoreCase("config"))
                return filter(List.of("ai"), args[1]);
            if (args.length == 3 && args[0].equalsIgnoreCase("config") && args[1].equalsIgnoreCase("ai"))
                return filter(List.of("mute-me"), args[2]);
            if (args.length == 4 && args[0].equalsIgnoreCase("config") && args[1].equalsIgnoreCase("ai")
                    && args[2].equalsIgnoreCase("mute-me"))
                return filter(List.of("on", "off"), args[3]);
            return List.of();
        }
        if (args.length == 1) {
            List<String> suggestions = new ArrayList<>();
            suggestions.add("create");
            suggestions.add("abilities");
            suggestions.add("routes");
            suggestions.add("locations");
            suggestions.add("scenes");
            suggestions.add("scene");
            suggestions.add("npc");
            suggestions.add("shop");
            suggestions.add("shops");
            suggestions.add("config");
            suggestions.add("task");
            return filter(suggestions, args[0]);
        }
        if (args.length == 2 && args[0].equalsIgnoreCase("shop")) {
            List<String> suggestions = new ArrayList<>();
            suggestions.add("create");
            shopRepository.findAll().stream().map(Shop::key).forEach(suggestions::add);
            return filter(suggestions, args[1]);
        }
        if (args.length == 3 && args[0].equalsIgnoreCase("shop") && !args[1].equalsIgnoreCase("create")) {
            return filter(List.of("rename", "preview", "restock"), args[2]);
        }
        if (args.length == 2 && args[0].equalsIgnoreCase("npc")) {
            return filter(npcSuggestions(), args[1]);
        }
        if (args.length == 2 && args[0].equalsIgnoreCase("scene")) {
            List<String> suggestions = new ArrayList<>(List.of("start", "stop"));
            suggestions.addAll(sceneKeys());
            return filter(suggestions, args[1]);
        }
        if (args.length == 3 && args[0].equalsIgnoreCase("scene")
                && (args[1].equalsIgnoreCase("start") || args[1].equalsIgnoreCase("stop"))) {
            return filter(sceneKeys(), args[2]);
        }
        if (args.length == 3 && args[0].equalsIgnoreCase("npc")) {
            return filter(List.of("edit", "set", "tp", "inventory", "memory", "events", "combat", "equipment", "delete",
                    "spawn", "duplicate"), args[2]);
        }
        if (args.length == 4 && args[0].equalsIgnoreCase("npc")) {
            return switch (args[2].toLowerCase(Locale.ROOT)) {
                case "set" -> filter(List.of("spawnpoint", "name", "color", "pickupitems", "health"), args[3]);
                case "tp" -> filter(List.of("here", "to", "toloc"), args[3]);
                case "memory" -> filter(List.of("on", "off", "open", "clear"), args[3]);
                case "spawn" -> filter(locationSuggestions(), args[3]);
                default -> List.of();
            };
        }
        if (args.length == 5 && args[0].equalsIgnoreCase("npc")) {
            if (args[2].equalsIgnoreCase("tp") && args[3].equalsIgnoreCase("toloc")
                    || args[2].equalsIgnoreCase("set") && args[3].equalsIgnoreCase("spawnpoint"))
                return filter(locationSuggestions(), args[4]);
            if (args[2].equalsIgnoreCase("set"))
                return switch (args[3].toLowerCase(Locale.ROOT)) {
                    case "color" -> filter(Arrays.stream(NpcColor.values())
                            .map(color -> color.name().toLowerCase(Locale.ROOT)).toList(), args[4]);
                    case "pickupitems" -> filter(List.of("on", "off"), args[4]);
                    default -> List.of();
                };
        }
        if (args.length == 2 && args[0].equalsIgnoreCase("config"))
            return filter(List.of("ai", "chunkloaders"), args[1]);
        if (args.length == 3 && args[0].equalsIgnoreCase("config") && args[1].equalsIgnoreCase("ai"))
            return filter(List.of("model", "reasoning", "mute-me", "memory"), args[2]);
        if (args.length == 4 && args[0].equalsIgnoreCase("config") && args[1].equalsIgnoreCase("ai")
                && args[2].equalsIgnoreCase("reasoning"))
            return filter(OpenRouterClient.REASONING_EFFORTS, args[3]);
        if (args.length == 4 && args[0].equalsIgnoreCase("config") && args[1].equalsIgnoreCase("ai")
                && args[2].equalsIgnoreCase("mute-me"))
            return filter(List.of("on", "off"), args[3]);
        if (args.length == 4 && args[0].equalsIgnoreCase("config") && args[1].equalsIgnoreCase("ai")
                && args[2].equalsIgnoreCase("memory"))
            return filter(List.of("forgetnearby"), args[3]);
        return List.of();
    }

    private List<String> sceneKeys() {
        return sceneGuiService == null ? List.of() : sceneGuiService.sceneKeys();
    }

    private Scene sceneByName(String name) {
        return sceneGuiService.findScene(name).orElse(null);
    }

    private List<String> locationSuggestions() {
        List<String> names = new ArrayList<>();
        names.add("here");
        locationRepository.findAll().stream().map(NamedLocation::key).forEach(names::add);
        return names;
    }

    /**
     * Finds the NPC an admin typed, by current name or key. Reports unknown and
     * ambiguous names to the player and returns null for them.
     */
    private NpcDefinition resolveNpc(Player player, String input) {
        List<NpcDefinition> matches = definitionRepository.findByNameOrKey(input);
        if (matches.size() == 1)
            return matches.get(0);
        if (matches.isEmpty()) {
            player.sendMessage(UiText.error("Unknown NPC: " + input));
            return null;
        }
        player.sendMessage(UiText.error("Several NPCs are called '" + input + "'. Click one, or rename them apart:"));
        for (NpcDefinition match : matches)
            player.sendMessage(
                    Component.text("- " + match.getDisplayName() + " (" + match.getKey() + ")", NamedTextColor.GRAY)
                            .clickEvent(ClickEvent.suggestCommand("/bf npc " + match.getKey() + " ")));
        return null;
    }

    /** One entry per preset: its current name, or its key if the name is shared. */
    private List<String> npcSuggestions() {
        return definitionRepository.findAll().stream().map(definitionRepository::commandReference).distinct().toList();
    }

    private List<String> filter(List<String> values, String prefix) {
        String normalized = prefix.toLowerCase(Locale.ROOT);
        return values.stream().filter(value -> value.toLowerCase(Locale.ROOT).startsWith(normalized)).toList();
    }
}
