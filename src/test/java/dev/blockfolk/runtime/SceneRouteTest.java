package dev.blockfolk.runtime;

import static dev.blockfolk.runtime.NativeNpcNavigationService.NavigationStatus.ARRIVED;
import static dev.blockfolk.runtime.NativeNpcNavigationService.NavigationStatus.MOVING;
import static dev.blockfolk.runtime.NativeNpcNavigationService.NavigationStatus.STALLED;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Server;
import org.bukkit.World;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitScheduler;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;

import dev.blockfolk.model.BehaviourAction;
import dev.blockfolk.model.BehaviourActionType;
import dev.blockfolk.model.MovementProfile;
import dev.blockfolk.model.NpcDefinition;
import dev.blockfolk.model.NpcInstance;
import dev.blockfolk.model.NpcRoute;
import dev.blockfolk.model.RouteMode;
import dev.blockfolk.model.RoutePoint;
import dev.blockfolk.model.Scene;
import dev.blockfolk.model.WalkingSpeed;
import dev.blockfolk.repository.NpcDefinitionRepository;
import dev.blockfolk.repository.RouteRepository;
import dev.blockfolk.repository.SceneRepository;

class SceneRouteTest {

    private final JavaPlugin plugin = mock(JavaPlugin.class);
    private final BukkitScheduler scheduler = mock(BukkitScheduler.class);
    private final World world = mock(World.class);
    private final NpcInstanceRegistry instances = mock(NpcInstanceRegistry.class);
    private final NpcDefinition definition = new NpcDefinition("guard");
    private final NpcRoute route = new NpcRoute("station");
    private final Scene scene = new Scene("last-train");
    private NpcInstance instance;
    private NpcBehaviourService behaviour;
    private RouteMovementService movement;
    private SceneService scenes;

    @BeforeEach
    void setUp() {
        when(plugin.namespace()).thenReturn("blockfolk");
        when(world.getName()).thenReturn("world");
        instance = new NpcInstance(UUID.randomUUID(), "guard", new Location(world, 0.5, 65, 0.5));
        when(instances.findById(instance.getId())).thenReturn(Optional.of(instance));
        when(instances.findActive()).thenReturn(List.of(instance));
        when(instances.currentLocation(instance)).thenReturn(new Location(world, 0.5, 65, 0.5));
        NpcDefinitionRepository definitions = mock(NpcDefinitionRepository.class);
        when(definitions.find(definition.getKey())).thenReturn(Optional.of(definition));
        RouteRepository routes = mock(RouteRepository.class);
        when(routes.find(route.getKey())).thenReturn(Optional.of(route));
        route.setOwnerKey(definition.getKey());

        SceneRepository repository = mock(SceneRepository.class);
        when(repository.find(scene.getKey())).thenReturn(Optional.of(scene));
        String role = scene.addRole(definition.getKey()).getId();
        scene.getBeats().getFirst().setActions(role,
                List.of(new BehaviourAction(BehaviourActionType.SET_ROUTE, route.getKey()),
                        new BehaviourAction(BehaviourActionType.JUMP, null)));
        behaviour = new NpcBehaviourService(plugin, definitions, instances, null, null, 0);
        scenes = new SceneService(plugin, repository, definitions, instances, behaviour, false);
        movement = new RouteMovementService(plugin, definitions, routes, instances, mock(NpcCombatService.class),
                behaviour, new RouteLegStore());
        behaviour.setSceneService(scenes);
        behaviour.setRouteMovementService(movement);
    }

    @Test
    void walksWaypointsAndFinishesTheDestinationActionsBeforeContinuingTheBeat() {
        definition.setMovementProfile(MovementProfile.routing("patrol", WalkingSpeed.NORMAL));
        route.addPoint(point(0, BehaviourActionType.SIT));
        route.addPoint(new RoutePoint("world", 4, 64, 0,
                List.of(new BehaviourAction(BehaviourActionType.STOP_NAVIGATION, null),
                        new BehaviourAction(BehaviourActionType.WAIT, "1"),
                        new BehaviourAction(BehaviourActionType.WAVE, null))));
        when(instances.navigate(eq(instance), any(Location.class), eq(WalkingSpeed.NORMAL))).thenReturn(ARRIVED, MOVING,
                ARRIVED);
        // Starts short of the first waypoint, so it arrives there (standing on it
        // would set off from it instead).
        when(instances.currentLocation(instance)).thenReturn(new Location(world, -2.5, 65, 0.5));

        try (var bukkit = mockStatic(Bukkit.class)) {
            Runnable tick = routeTick(bukkit);
            assertTrue(scenes.startManually(scene.getKey(), null, null));
            tick.run();
            // The Sit at the first waypoint holds a moment before the walk goes on.
            ArgumentCaptor<Runnable> afterSit = ArgumentCaptor.forClass(Runnable.class);
            verify(scheduler).runTaskLater(eq(plugin), afterSit.capture(), eq(NpcBehaviourService.POSE_SWITCH_TICKS));
            afterSit.getValue().run();
            tick.run();
            assertTrue(scenes.isRunning(scene.getKey()));
            verify(instances, never()).jump(instance);

            tick.run();
            assertTrue(scenes.isRunning(scene.getKey()));
            verify(instances, never()).jump(instance);
            ArgumentCaptor<Runnable> afterWait = ArgumentCaptor.forClass(Runnable.class);
            verify(scheduler).runTaskLater(eq(plugin), afterWait.capture(), eq(20L));
            afterWait.getValue().run();

            var order = inOrder(instances);
            order.verify(instances).navigate(instance, new Location(world, 0.5, 65, 0.5), WalkingSpeed.NORMAL);
            order.verify(instances).sit(instance);
            order.verify(instances, times(2)).navigate(instance, new Location(world, 4.5, 65, 0.5),
                    WalkingSpeed.NORMAL);
            order.verify(instances).wave(instance);
            order.verify(instances).jump(instance);
            assertFalse(scenes.isRunning(scene.getKey()));
            assertEquals("patrol", behaviour.currentRouteKey(instance, definition));
            assertFalse(behaviour.isRoutePaused(instance));
        }
    }

    @Test
    void thereAndBackSetsOffFromTheStartAndHoldsTheBeatUntilBack() {
        route.setMode(RouteMode.THERE_AND_BACK);
        route.addPoint(point(0, BehaviourActionType.WAVE));
        route.addPoint(point(4));
        when(instances.navigate(eq(instance), any(Location.class), eq(WalkingSpeed.NORMAL))).thenReturn(ARRIVED);

        try (var bukkit = mockStatic(Bukkit.class)) {
            Runnable tick = routeTick(bukkit);
            assertTrue(scenes.startManually(scene.getKey(), null, null));
            tick.run(); // sets off from x=0 without waving, arrives at x=4 and turns
            assertTrue(scenes.isRunning(scene.getKey()));
            verify(instances, never()).wave(instance);

            tick.run(); // back at x=0: waves, the walk is done, the beat goes on

            var order = inOrder(instances);
            order.verify(instances).navigate(instance, new Location(world, 4.5, 65, 0.5), WalkingSpeed.NORMAL);
            order.verify(instances).navigate(instance, new Location(world, 0.5, 65, 0.5), WalkingSpeed.NORMAL);
            order.verify(instances).wave(instance);
            order.verify(instances).jump(instance);
            assertFalse(scenes.isRunning(scene.getKey()));
        }
    }

    /** Walks the preset's There and back route, unloading the NPC after {@code ticks}. */
    private void walkThenReload(int ticks, Runnable whileUnloaded) {
        definition.setMovementProfile(MovementProfile.routing(route.getKey(), WalkingSpeed.NORMAL));
        route.setMode(RouteMode.THERE_AND_BACK);
        route.addPoint(point(0));
        route.addPoint(point(4));
        when(instances.navigate(eq(instance), any(Location.class), eq(WalkingSpeed.NORMAL))).thenReturn(ARRIVED);
        try (var bukkit = mockStatic(Bukkit.class)) {
            Runnable tick = routeTick(bukkit);
            for (int count = 0; count < ticks; count++)
                tick.run();
            when(instances.findActive()).thenReturn(List.of());
            whileUnloaded.run();
            tick.run();
            when(instances.findActive()).thenReturn(List.of(instance));
            for (int count = 0; count < 4; count++)
                tick.run();
        }
    }

    @Test
    void aFinishedWalkStaysFinishedAfterTheNpcWasUnloaded() {
        walkThenReload(2, () -> {
        });

        verify(instances, times(2)).navigate(eq(instance), any(Location.class), any());
    }

    @Test
    void aWalkUnderWayGoesOnAfterTheNpcWasUnloaded() {
        walkThenReload(1, () -> {
        });

        verify(instances, times(1)).navigate(instance, new Location(world, 4.5, 65, 0.5), WalkingSpeed.NORMAL);
        verify(instances, times(1)).navigate(instance, new Location(world, 0.5, 65, 0.5), WalkingSpeed.NORMAL);
    }

    @Test
    void aRespawnedNpcWalksAFinishedRouteAgain() {
        walkThenReload(2, () -> movement.resetProgress(instance));

        verify(instances, times(4)).navigate(eq(instance), any(Location.class), any());
    }

    @Test
    void anAutoRouteStartedOnItsOnlyPauseWalksThereAndBack() {
        route.addPoint(point(0, BehaviourActionType.STOP_NAVIGATION, BehaviourActionType.WAVE));
        route.addPoint(point(4));
        when(instances.navigate(eq(instance), any(Location.class), eq(WalkingSpeed.NORMAL))).thenReturn(ARRIVED);

        try (var bukkit = mockStatic(Bukkit.class)) {
            Runnable tick = routeTick(bukkit);
            assertTrue(scenes.startManually(scene.getKey(), null, null));
            tick.run();
            assertTrue(scenes.isRunning(scene.getKey()));
            tick.run();

            verify(instances).wave(instance);
            verify(instances).jump(instance);
            assertFalse(scenes.isRunning(scene.getKey()));
        }
    }

    @Test
    void aLoopModeRouteIsAssignedWithoutWaiting() {
        route.setMode(RouteMode.LOOP);
        route.addPoint(point(0, BehaviourActionType.STOP_NAVIGATION));
        route.addPoint(point(4));
        route.addPoint(point(8));

        assertTrue(scenes.startManually(scene.getKey(), null, null));

        verify(instances).jump(instance);
        assertFalse(scenes.isRunning(scene.getKey()));
        assertEquals(route.getKey(), behaviour.currentRouteKey(instance, definition));
    }

    @Test
    void aRouteWithoutASinglePauseWaypointIsAssignedWithoutWaiting() {
        route.addPoint(point(0, BehaviourActionType.STOP_NAVIGATION));
        route.addPoint(point(4, BehaviourActionType.STOP_NAVIGATION));

        assertTrue(scenes.startManually(scene.getKey(), null, null));

        verify(instances).jump(instance);
        assertFalse(scenes.isRunning(scene.getKey()));
        assertEquals(route.getKey(), behaviour.currentRouteKey(instance, definition));
    }

    @Test
    void aBlockedWalkContinuesTheBeat() {
        route.addPoint(point(4, BehaviourActionType.STOP_NAVIGATION, BehaviourActionType.WAVE));
        when(instances.navigate(eq(instance), any(Location.class), eq(WalkingSpeed.NORMAL))).thenReturn(STALLED);
        try (var bukkit = mockStatic(Bukkit.class)) {
            Runnable tick = routeTick(bukkit);
            assertTrue(scenes.startManually(scene.getKey(), null, null));
            tick.run();

            verify(instances).navigate(eq(instance), any(Location.class), eq(WalkingSpeed.NORMAL));
            verify(instances, never()).wave(instance);
            verify(instances).jump(instance);
            assertFalse(scenes.isRunning(scene.getKey()));
        }
    }

    @Test
    void stoppingTheSceneCancelsTheWalkAndTheRestOfTheBeat() {
        route.addPoint(point(4, BehaviourActionType.STOP_NAVIGATION, BehaviourActionType.WAVE));
        when(instances.navigate(eq(instance), any(Location.class), eq(WalkingSpeed.NORMAL))).thenReturn(MOVING,
                ARRIVED);
        try (var bukkit = mockStatic(Bukkit.class)) {
            Runnable tick = routeTick(bukkit);
            assertTrue(scenes.startManually(scene.getKey(), null, null));
            tick.run();
            scenes.forceStop(scene.getKey());
            tick.run();

            verify(instances).navigate(eq(instance), any(Location.class), eq(WalkingSpeed.NORMAL));
            verify(instances, never()).wave(instance);
            verify(instances, never()).jump(instance);
            assertFalse(scenes.isRunning(scene.getKey()));
        }
    }

    @Test
    void animationsAndPoseSwitchesPlayOutBeforeTheNextAction() {
        scene.getBeats().getFirst().setActions(scene.getRoles().getFirst().getId(),
                List.of(new BehaviourAction(BehaviourActionType.JUMP, null),
                        new BehaviourAction(BehaviourActionType.JUMP, null),
                        new BehaviourAction(BehaviourActionType.WAVE, null),
                        new BehaviourAction(BehaviourActionType.SIT, null)));
        when(instances.jump(instance)).thenReturn(13);
        when(instances.wave(instance)).thenReturn(24);
        try (var bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(Bukkit::getScheduler).thenReturn(scheduler);
            assertTrue(scenes.startManually(scene.getKey(), null, null));

            ArgumentCaptor<Runnable> afterJump = ArgumentCaptor.forClass(Runnable.class);
            verify(instances, times(1)).jump(instance);
            verify(scheduler).runTaskLater(eq(plugin), afterJump.capture(), eq(13L));
            afterJump.getValue().run();

            verify(instances, times(2)).jump(instance);
            verify(instances, never()).wave(instance);
            verify(scheduler, times(2)).runTaskLater(eq(plugin), afterJump.capture(), eq(13L));
            afterJump.getValue().run();

            verify(instances).wave(instance);
            verify(instances, never()).sit(instance);
            ArgumentCaptor<Runnable> afterWave = ArgumentCaptor.forClass(Runnable.class);
            verify(scheduler).runTaskLater(eq(plugin), afterWave.capture(), eq(24L));
            afterWave.getValue().run();

            verify(instances).sit(instance);
            // A pose switch holds too, so a following pose does not replace it unseen.
            assertTrue(scenes.isRunning(scene.getKey()));
            ArgumentCaptor<Runnable> afterSit = ArgumentCaptor.forClass(Runnable.class);
            verify(scheduler).runTaskLater(eq(plugin), afterSit.capture(), eq(NpcBehaviourService.POSE_SWITCH_TICKS));
            afterSit.getValue().run();

            assertFalse(scenes.isRunning(scene.getKey()));
        }
    }

    private Runnable routeTick(MockedStatic<Bukkit> bukkit) {
        bukkit.when(Bukkit::getServer).thenReturn(mock(Server.class));
        bukkit.when(Bukkit::getScheduler).thenReturn(scheduler);
        bukkit.when(() -> Bukkit.getWorld("world")).thenReturn(world);
        movement.start();
        ArgumentCaptor<Runnable> tick = ArgumentCaptor.forClass(Runnable.class);
        verify(scheduler).runTaskTimer(eq(plugin), tick.capture(), eq(1L), eq(1L));
        return tick.getValue();
    }

    private static RoutePoint point(int x, BehaviourActionType... actions) {
        return new RoutePoint("world", x, 64, 0,
                java.util.Arrays.stream(actions).map(type -> new BehaviourAction(type, null)).toList());
    }
}
