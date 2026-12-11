package dev.blockfolk.runtime;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;

import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Sound;
import org.bukkit.block.Block;
import org.bukkit.entity.Enemy;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.scoreboard.Criteria;
import org.bukkit.scoreboard.DisplaySlot;
import org.bukkit.scoreboard.Objective;
import org.bukkit.scoreboard.Scoreboard;

import dev.blockfolk.model.ActionLocation;
import dev.blockfolk.model.LocationLink;
import dev.blockfolk.model.NpcDefinition;
import dev.blockfolk.model.NpcInstance;
import dev.blockfolk.model.PlayerTask;
import dev.blockfolk.repository.NpcDefinitionRepository;
import io.papermc.paper.scoreboard.numbers.NumberFormat;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;

/**
 * Runs Player Task actions: a scene role's row pauses on the action until the
 * scene's player has done the task, then goes on with its next action. The
 * beat's own advance rule decides what that means for the scene, so a task in a
 * beat that waits for everyone holds the scene until it is done.
 *
 * <p>
 * Tasks go to the scene's player: whoever started it, or, when nobody did (a
 * time or weather trigger), the first player who comes near the NPC giving the
 * task. Every NPC playing a role reaches the same task, so the player does it
 * once for all of them. Open tasks are listed in the player's sidebar, and
 * {@code /bf task dismiss} ends the scene behind them.
 */
public final class SceneTaskService implements Listener {

    private static final long TICK_INTERVAL = 10L;
    /** A scene without a player gives its task to someone this close. */
    private static final double TAKE_UP_RANGE_SQUARED = 8.0 * 8.0;
    private static final int MAX_LINE_LENGTH = 36;
    /** Unique invisible entries for sidebar lines. */
    private static final String ENTRIES = "0123456789abcdef";

    private final Plugin plugin;
    private final NpcInstanceRegistry instances;
    private final NpcDefinitionRepository definitions;
    private final SceneService scenes;
    private final PlayerTaskText text;
    private Function<String, Optional<ActionLocation>> locationResolver = ignored -> Optional.empty();
    private final List<ActiveTask> tasks = new ArrayList<>();
    /** Per scene run, keyed by its token; forgotten once the run is gone. */
    private final Map<Object, RunState> runs = new WeakHashMap<>();
    private final Map<UUID, Sidebar> sidebars = new HashMap<>();
    private BukkitTask timer;

    public SceneTaskService(Plugin plugin, NpcInstanceRegistry instances, NpcDefinitionRepository definitions,
            SceneService scenes, PlayerTaskText text) {
        this.plugin = plugin;
        this.instances = instances;
        this.definitions = definitions;
        this.scenes = scenes;
        this.text = text;
    }

    public void setLocationResolver(Function<String, Optional<ActionLocation>> locationResolver) {
        this.locationResolver = locationResolver == null ? ignored -> Optional.empty() : locationResolver;
    }

    public void start() {
        stop();
        timer = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, TICK_INTERVAL, TICK_INTERVAL);
    }

    public void stop() {
        if (timer != null)
            timer.cancel();
        timer = null;
        tasks.clear();
        runs.clear();
        for (UUID playerId : List.copyOf(sidebars.keySet())) {
            Player player = Bukkit.getPlayer(playerId);
            if (player != null)
                removeSidebar(player);
        }
        sidebars.clear();
    }

    // ------------------------------------------------------------- assigning

    /**
     * Gives the task of a Player Task action. {@code continuation} runs once the
     * task is done, or right away when the NPC plays no scene or the task is not
     * set up; it receives the player who did it, or null.
     */
    public void assign(NpcInstance giver, PlayerTask task, Entity actor, BooleanSupplier alive,
            Consumer<Player> continuation) {
        Object run = scenes.sceneToken(giver);
        String roleId = scenes.roleOf(giver).orElse(null);
        Player actorPlayer = actor instanceof Player player && player.isOnline() ? player : null;
        if (run == null || roleId == null || !task.isComplete() || !scenes.isRunActive(run)) {
            continuation.accept(actorPlayer);
            return;
        }
        RunState state = runs.computeIfAbsent(run, ignored -> new RunState());
        // The n-th time an NPC of this role reaches this task is the same task as
        // the n-th time any other NPC of the role reaches it.
        String base = roleId + "|" + task.storedValue();
        int occurrence = state.reached.computeIfAbsent(base, ignored -> new HashMap<>()).merge(giver.getId(), 1,
                Integer::sum);
        TaskKey key = new TaskKey(base, occurrence);
        Waiter waiter = new Waiter(giver, alive, continuation);
        if (state.completed.contains(key)) {
            continuation.accept(state.player());
            return;
        }
        for (ActiveTask existing : tasks) {
            if (existing.run == run && existing.key.equals(key)) {
                existing.waiters.add(waiter);
                return;
            }
        }
        String sceneKey = scenes.runKey(run).orElse(null);
        ActiveTask created = new ActiveTask(run, sceneKey, roleId, task, key, giverName(giver),
                text.describe(task, sceneKey, roleId));
        created.waiters.add(waiter);
        tasks.add(created);
        Player player = state.player() != null ? state.player() : actorPlayer;
        if (player != null)
            give(created, player);
    }

    private void give(ActiveTask task, Player player) {
        task.playerId = player.getUniqueId();
        RunState state = runs.computeIfAbsent(task.run, ignored -> new RunState());
        state.playerId = player.getUniqueId();
        task.waiters.forEach(waiter -> scenes.adoptPlayer(waiter.instance(), player));
        player.sendMessage(Component.text("New task", NamedTextColor.GOLD, TextDecoration.BOLD)
                .append(Component.text(" from " + task.giverName + ": ", NamedTextColor.GRAY)
                        .decoration(TextDecoration.BOLD, false))
                .append(Component.text(task.description + progressSuffix(task), NamedTextColor.WHITE)
                        .decoration(TextDecoration.BOLD, false)));
        player.playSound(player.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.6f, 0.8f);
        refreshSidebar(player);
        // Already there, for example when the task's place is where the scene began.
        if (task.task.kind() == PlayerTask.Kind.GO_TO && reached(player, task))
            complete(task, player);
    }

    private String giverName(NpcInstance giver) {
        return definitions.find(giver.getDefinitionKey()).map(NpcDefinition::getDisplayName)
                .orElse(giver.getDefinitionKey());
    }

    // ------------------------------------------------------------- progress

    private void tick() {
        for (ActiveTask task : List.copyOf(tasks)) {
            if (!tasks.contains(task))
                continue;
            List<Waiter> gone = new ArrayList<>();
            task.waiters.removeIf(waiter -> {
                boolean dead = !waiter.alive().getAsBoolean()
                        || instances.findById(waiter.instance().getId()).isEmpty();
                if (dead)
                    gone.add(waiter);
                return dead;
            });
            // Let their rows unwind: they see the scene moved on and stop.
            gone.forEach(waiter -> waiter.continuation().accept(null));
            if (task.waiters.isEmpty()) {
                end(task);
                continue;
            }
            if (task.playerId == null) {
                Player nearby = nearbyPlayer(task);
                if (nearby != null)
                    give(task, nearby);
                continue;
            }
            Player player = Bukkit.getPlayer(task.playerId);
            if (player == null)
                continue;
            if (task.task.kind() == PlayerTask.Kind.GO_TO && reached(player, task))
                complete(task, player);
        }
        // Time left changes as the scene plays.
        for (UUID playerId : List.copyOf(sidebars.keySet())) {
            Player player = Bukkit.getPlayer(playerId);
            if (player != null)
                refreshSidebar(player);
        }
    }

    /** A task whose NPCs left it, because the beat moved on or the scene ended. */
    private void end(ActiveTask task) {
        tasks.remove(task);
        Player player = task.playerId == null ? null : Bukkit.getPlayer(task.playerId);
        if (player == null)
            return;
        player.sendMessage(Component.text("Task over: ", NamedTextColor.YELLOW)
                .append(Component.text(task.description, NamedTextColor.GRAY)));
        player.playSound(player.getLocation(), Sound.BLOCK_NOTE_BLOCK_BASS, 0.5f, 0.7f);
        refreshSidebar(player);
    }

    /** {@code player} is null when the task's player is offline or not found yet. */
    private void complete(ActiveTask task, Player player) {
        if (!tasks.remove(task))
            return;
        runs.computeIfAbsent(task.run, ignored -> new RunState()).completed.add(task.key);
        if (player != null) {
            player.sendMessage(Component.text("Task complete: ", NamedTextColor.GREEN, TextDecoration.BOLD).append(
                    Component.text(task.description, NamedTextColor.WHITE).decoration(TextDecoration.BOLD, false)));
            player.playSound(player.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.6f, 1.2f);
            refreshSidebar(player);
        }
        List<Waiter> waiters = List.copyOf(task.waiters);
        task.waiters.clear();
        // A tick later, so the event that finished the task is handled first.
        Bukkit.getScheduler().runTask(plugin, () -> waiters.forEach(waiter -> waiter.continuation().accept(player)));
    }

    /** {@code player} is null when the task's player is offline or not found yet. */
    private void progress(ActiveTask task, Player player, int amount) {
        task.progress = Math.min(task.task.amount(), task.progress + amount);
        if (task.progress >= task.task.amount()) {
            complete(task, player);
            return;
        }
        if (player == null)
            return;
        player.sendActionBar(Component.text(task.description + " ", NamedTextColor.WHITE)
                .append(Component.text(task.progress + "/" + task.task.amount(), NamedTextColor.GOLD)));
        player.playSound(player.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.4f, 1.4f);
        refreshSidebar(player);
    }

    private Player nearbyPlayer(ActiveTask task) {
        Player best = null;
        double bestDistance = TAKE_UP_RANGE_SQUARED;
        for (Waiter waiter : task.waiters) {
            Location location = instances.currentLocation(waiter.instance());
            if (location.getWorld() == null)
                continue;
            for (Player player : location.getWorld().getPlayers()) {
                if (player.getGameMode() == GameMode.SPECTATOR)
                    continue;
                double distance = player.getLocation().distanceSquared(location);
                if (distance <= bestDistance) {
                    best = player;
                    bestDistance = distance;
                }
            }
        }
        return best;
    }

    private boolean reached(Player player, ActiveTask task) {
        String value = task.task.target();
        Optional<ActionLocation> target = LocationLink.key(value).isPresent()
                ? LocationLink.key(value).flatMap(locationResolver)
                : ActionLocation.parse(value);
        Location location = target.map(ActionLocation::toLocation).orElse(null);
        if (location == null || location.getWorld() != player.getWorld())
            return false;
        double radius = task.task.radius();
        return player.getLocation().distanceSquared(location) <= radius * radius;
    }

    // ---------------------------------------------------------------- events

    /**
     * Mobs count when the task's player kills them. An NPC the task names counts
     * however it dies: it may be gone for good, and the task could never be done.
     */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onKill(EntityDeathEvent event) {
        Player killer = event.getEntity().getKiller();
        for (ActiveTask task : List.copyOf(tasks)) {
            if (task.task.kind() != PlayerTask.Kind.KILL || !killCounts(task, event.getEntity()))
                continue;
            if (task.task.defeatsNpc())
                progress(task, task.playerId == null ? null : Bukkit.getPlayer(task.playerId), 1);
            else if (killer != null && killer.getUniqueId().equals(task.playerId))
                progress(task, killer, 1);
        }
    }

    private boolean killCounts(ActiveTask task, LivingEntity victim) {
        String target = task.task.target();
        NpcInstance npc = instances.findByEntityId(victim.getEntityId()).orElse(null);
        // A scene role counts only the NPCs playing it in this run.
        Optional<String> role = PlayerTask.roleId(target);
        if (role.isPresent())
            return npc != null && scenes.sceneToken(npc) == task.run
                    && role.get().equals(scenes.roleOf(npc).orElse(null));
        Optional<String> preset = PlayerTask.presetKey(target);
        if (preset.isPresent())
            return npc != null && npc.getDefinitionKey().equals(NpcDefinition.toKey(preset.get()));
        // NPCs only count when the task names them.
        if (npc != null)
            return false;
        if (target == null)
            return victim instanceof Enemy;
        return victim.getType().getKey().getKey().equals(target);
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onNpcClick(PlayerInteractEntityEvent event) {
        if (event.getHand() != EquipmentSlot.HAND)
            return;
        Player player = event.getPlayer();
        NpcInstance clicked = instances.findByEntityId(event.getRightClicked().getEntityId()).orElse(null);
        // Shift-right-click opens the editor for administrators.
        if (clicked == null || player.isSneaking() && player.hasPermission("blockfolk.admin"))
            return;
        boolean delivered = false;
        for (ActiveTask task : tasksOf(player)) {
            if (!task.task.namesNpc() || !isTargetNpc(task, clicked))
                continue;
            if (task.task.kind() == PlayerTask.Kind.TALK) {
                complete(task, player);
                continue;
            }
            if (delivered)
                continue;
            String target = task.task.target();
            ItemStack sample = DeliveryItem.sample(target);
            int taken = sample == null
                    ? 0
                    : takeItems(player, item -> DeliveryItem.matches(target, sample, item),
                            task.task.amount() - task.progress);
            if (taken > 0) {
                delivered = true;
                progress(task, player, taken);
            } else {
                player.sendActionBar(Component.text(
                        "You have no " + text.itemName(task.task.target()) + " to hand over", NamedTextColor.RED));
            }
        }
        // The delivery was the click; the NPC does not also open its shop or menu.
        if (delivered)
            event.setCancelled(true);
    }

    /**
     * Whether right-clicking {@code clicked} is for one of the player's open Talk
     * or Deliver tasks. Other plugins' click actions, such as BeautyQuests quest
     * starts, stand back so the task gets the click.
     */
    public boolean claimsClick(Player player, NpcInstance clicked) {
        return tasksOf(player).stream().anyMatch(task -> task.task.namesNpc() && isTargetNpc(task, clicked));
    }

    private boolean isTargetNpc(ActiveTask task, NpcInstance clicked) {
        Optional<String> preset = PlayerTask.presetKey(task.task.npc());
        if (preset.isPresent())
            return clicked.getDefinitionKey().equals(NpcDefinition.toKey(preset.get()));
        String role = PlayerTask.roleId(task.task.npc()).orElse(task.roleId);
        return scenes.sceneToken(clicked) == task.run && role.equals(scenes.roleOf(clicked).orElse(null));
    }

    /**
     * Takes up to {@code wanted} items, from the main hand first; returns how many.
     */
    private static int takeItems(Player player, Predicate<ItemStack> counts, int wanted) {
        PlayerInventory inventory = player.getInventory();
        List<Integer> slots = new ArrayList<>();
        slots.add(inventory.getHeldItemSlot());
        for (int slot = 0; slot < 36; slot++) {
            if (slot != inventory.getHeldItemSlot())
                slots.add(slot);
        }
        slots.add(40); // off hand
        int taken = 0;
        for (int slot : slots) {
            if (taken >= wanted)
                break;
            ItemStack item = inventory.getItem(slot);
            if (item == null || !counts.test(item))
                continue;
            int amount = Math.min(item.getAmount(), wanted - taken);
            taken += amount;
            if (amount >= item.getAmount())
                inventory.setItem(slot, null);
            else
                item.setAmount(item.getAmount() - amount);
        }
        return taken;
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onBlockUse(PlayerInteractEvent event) {
        boolean click = event.getAction() == Action.RIGHT_CLICK_BLOCK && event.getHand() == EquipmentSlot.HAND;
        // Pressure plates and tripwires.
        boolean stepped = event.getAction() == Action.PHYSICAL;
        Block block = event.getClickedBlock();
        if (!click && !stepped || block == null)
            return;
        Player player = event.getPlayer();
        for (ActiveTask task : tasksOf(player)) {
            if (task.task.kind() != PlayerTask.Kind.USE_BLOCK)
                continue;
            PlayerTaskText.blockTarget(task.task.target())
                    .filter(target -> target.worldName().equals(block.getWorld().getName())
                            && target.x() == block.getX() && target.y() == block.getY() && target.z() == block.getZ())
                    .ifPresent(target -> complete(task, player));
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (player.isOnline() && !tasksOf(player).isEmpty())
                refreshSidebar(player);
        });
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        // The scoreboard does not outlive the session; it is set up again on join.
        sidebars.remove(event.getPlayer().getUniqueId());
    }

    // --------------------------------------------------------- the command

    /** Tasks the player has, grouped by scene, for {@code /bf task}. */
    public void list(Player player) {
        List<Object> playerRuns = runsOf(player);
        if (playerRuns.isEmpty()) {
            player.sendMessage(Component.text("You have no tasks.", NamedTextColor.GRAY));
            return;
        }
        player.sendMessage(Component.text("Your tasks:", NamedTextColor.GOLD, TextDecoration.BOLD));
        for (int index = 0; index < playerRuns.size(); index++) {
            Object run = playerRuns.get(index);
            String command = "/bf task dismiss " + (index + 1);
            player.sendMessage(Component
                    .text((index + 1) + ". " + scenes.runName(run).orElse("Scene"), NamedTextColor.YELLOW)
                    .append(Component.space())
                    .append(Component.text("[Dismiss]", NamedTextColor.RED)
                            .hoverEvent(HoverEvent.showText(
                                    Component.text("Drop these tasks and cancel the scene", NamedTextColor.GRAY)))
                            .clickEvent(ClickEvent.runCommand(command))));
            for (ActiveTask task : tasksOf(player)) {
                if (task.run == run)
                    player.sendMessage(
                            Component.text("   ▸ " + task.description + progressSuffix(task), NamedTextColor.WHITE));
            }
        }
    }

    /**
     * Drops the player's tasks and cancels the scenes behind them: all of them, or
     * only the {@code number}-th scene of {@link #list}. Returns how many scenes
     * were cancelled.
     */
    public int dismiss(Player player, Integer number) {
        List<Object> playerRuns = runsOf(player);
        if (number != null) {
            if (number < 1 || number > playerRuns.size())
                return 0;
            playerRuns = List.of(playerRuns.get(number - 1));
        }
        for (Object run : playerRuns) {
            List<ActiveTask> dropped = tasks.stream().filter(task -> task.run == run).toList();
            tasks.removeAll(dropped);
            runs.remove(run);
            String name = scenes.runName(run).orElse("Scene");
            scenes.cancelRun(run);
            // Their rows see the scene is gone and stop.
            dropped.forEach(task -> task.waiters.forEach(waiter -> waiter.continuation().accept(null)));
            player.sendMessage(Component.text("Dismissed your task; the scene '" + name + "' was cancelled.",
                    NamedTextColor.YELLOW));
        }
        refreshSidebar(player);
        return playerRuns.size();
    }

    public boolean hasTasks(Player player) {
        return !tasksOf(player).isEmpty();
    }

    private List<ActiveTask> tasksOf(Player player) {
        UUID id = player.getUniqueId();
        return tasks.stream().filter(task -> id.equals(task.playerId)).toList();
    }

    private List<Object> runsOf(Player player) {
        List<Object> result = new ArrayList<>();
        for (ActiveTask task : tasksOf(player)) {
            if (result.stream().noneMatch(run -> run == task.run))
                result.add(task.run);
        }
        return result;
    }

    private static String progressSuffix(ActiveTask task) {
        return task.task.countsAmount() && task.task.amount() > 1
                ? " (" + task.progress + "/" + task.task.amount() + ")"
                : "";
    }

    // --------------------------------------------------------------- sidebar

    private void refreshSidebar(Player player) {
        List<ActiveTask> mine = tasksOf(player);
        if (mine.isEmpty()) {
            removeSidebar(player);
            return;
        }
        Sidebar sidebar = sidebars.get(player.getUniqueId());
        if (sidebar == null) {
            Scoreboard board = Bukkit.getScoreboardManager().getNewScoreboard();
            Objective objective = board.registerNewObjective("blockfolk_tasks", Criteria.DUMMY,
                    Component.text("Tasks", NamedTextColor.GOLD, TextDecoration.BOLD));
            objective.setDisplaySlot(DisplaySlot.SIDEBAR);
            objective.numberFormat(NumberFormat.blank());
            sidebar = new Sidebar(board, objective, player.getScoreboard());
            sidebars.put(player.getUniqueId(), sidebar);
            player.setScoreboard(board);
        }
        List<Component> lines = sidebarLines(player, mine);
        for (int index = 0; index < ENTRIES.length(); index++) {
            String entry = "§" + ENTRIES.charAt(index);
            if (index < lines.size()) {
                var score = sidebar.objective.getScore(entry);
                score.setScore(lines.size() - index);
                score.customName(lines.get(index));
            } else {
                sidebar.board.resetScores(entry);
            }
        }
    }

    private List<Component> sidebarLines(Player player, List<ActiveTask> mine) {
        Map<Object, List<ActiveTask>> byRun = new LinkedHashMap<>();
        for (ActiveTask task : mine)
            byRun.computeIfAbsent(task.run, ignored -> new ArrayList<>()).add(task);
        List<Component> lines = new ArrayList<>();
        int limit = ENTRIES.length() - 1; // room for the hint at the bottom
        for (Map.Entry<Object, List<ActiveTask>> entry : byRun.entrySet()) {
            if (lines.size() + 2 > limit)
                break;
            if (!lines.isEmpty())
                lines.add(Component.empty());
            Component header = Component.text(shorten(scenes.runName(entry.getKey()).orElse("Scene")),
                    NamedTextColor.YELLOW);
            Optional<String> left = scenes.timeLeft(entry.getKey());
            if (left.isPresent())
                header = header.append(Component.text(" ⌛ " + left.get(), NamedTextColor.GRAY));
            lines.add(header);
            for (ActiveTask task : entry.getValue()) {
                if (lines.size() >= limit)
                    break;
                Component line = Component.text("▸ " + shorten(task.description), NamedTextColor.WHITE);
                if (task.task.countsAmount() && task.task.amount() > 1)
                    line = line.append(
                            Component.text(" " + task.progress + "/" + task.task.amount(), NamedTextColor.GOLD));
                lines.add(line);
            }
        }
        lines.add(Component.text("/bf task dismiss", NamedTextColor.DARK_GRAY));
        return lines;
    }

    private static String shorten(String value) {
        return value.length() <= MAX_LINE_LENGTH ? value : value.substring(0, MAX_LINE_LENGTH - 1) + "…";
    }

    private void removeSidebar(Player player) {
        Sidebar sidebar = sidebars.remove(player.getUniqueId());
        if (sidebar == null)
            return;
        // Another plugin may have set its own scoreboard since; leave that alone.
        if (player.getScoreboard() == sidebar.board)
            player.setScoreboard(
                    sidebar.previous != null ? sidebar.previous : Bukkit.getScoreboardManager().getMainScoreboard());
    }

    // ----------------------------------------------------------------- types

    private record Waiter(NpcInstance instance, BooleanSupplier alive, Consumer<Player> continuation) {
    }

    private record TaskKey(String base, int occurrence) {
    }

    private static final class ActiveTask {
        private final Object run;
        private final String sceneKey;
        private final String roleId;
        private final PlayerTask task;
        private final TaskKey key;
        private final String giverName;
        private final String description;
        private final List<Waiter> waiters = new ArrayList<>();
        /** Who has the task; null while it waits for a player to come near. */
        private UUID playerId;
        private int progress;

        private ActiveTask(Object run, String sceneKey, String roleId, PlayerTask task, TaskKey key, String giverName,
                String description) {
            this.run = run;
            this.sceneKey = sceneKey;
            this.roleId = roleId;
            this.task = task;
            this.key = key;
            this.giverName = giverName;
            this.description = description;
        }
    }

    private static final class RunState {
        /** The player the run's tasks go to. */
        private UUID playerId;
        private final Map<String, Map<UUID, Integer>> reached = new HashMap<>();
        private final Set<TaskKey> completed = new HashSet<>();

        private Player player() {
            Player player = playerId == null ? null : Bukkit.getPlayer(playerId);
            return player != null && player.isOnline() ? player : null;
        }
    }

    private record Sidebar(Scoreboard board, Objective objective, Scoreboard previous) {
    }
}
