package dev.blockfolk.runtime;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Pose;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitScheduler;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import dev.blockfolk.dialog.DialogService;
import dev.blockfolk.model.ActionLocation;
import dev.blockfolk.model.BehaviourAction;
import dev.blockfolk.model.BehaviourActionType;
import dev.blockfolk.model.BehaviourEvent;
import dev.blockfolk.model.LocationLink;
import dev.blockfolk.model.NpcDefinition;
import dev.blockfolk.model.NpcInstance;
import dev.blockfolk.repository.NpcDefinitionRepository;

/** On Loop routines and route pauses survive the NPC's chunk unloading. */
class NpcUnloadStateTest {

    private final NpcInstanceRegistry instances = mock(NpcInstanceRegistry.class);
    private final NpcInstance viewer = mock(NpcInstance.class);
    private final List<Runnable> scheduled = new ArrayList<>();
    private final ActionLocation seat = mock(ActionLocation.class);
    private MockedStatic<Bukkit> bukkit;
    private NpcBehaviourService behaviour;

    @BeforeEach
    void setUp() {
        BukkitScheduler scheduler = mock(BukkitScheduler.class);
        when(scheduler.runTaskLater(any(Plugin.class), any(Runnable.class), anyLong())).thenAnswer(call -> {
            scheduled.add(call.getArgument(1));
            return null;
        });
        bukkit = mockStatic(Bukkit.class);
        bukkit.when(Bukkit::getScheduler).thenReturn(scheduler);
        Plugin plugin = mock(Plugin.class);
        when(plugin.getName()).thenReturn("blockfolk");
        when(plugin.namespace()).thenReturn("blockfolk");
        NpcDefinition definition = new NpcDefinition("viewer");
        NpcDefinitionRepository definitions = mock(NpcDefinitionRepository.class);
        when(definitions.find("viewer")).thenReturn(Optional.of(definition));
        UUID id = UUID.randomUUID();
        when(viewer.getId()).thenReturn(id);
        when(viewer.getDefinitionKey()).thenReturn("viewer");
        when(viewer.getEntityId()).thenReturn(7);
        when(viewer.behaviourActions(any(), any())).thenReturn(List.of());
        when(viewer.behaviourActions(any(), org.mockito.ArgumentMatchers.eq(BehaviourEvent.IDLE)))
                .thenReturn(List.of(new BehaviourAction(BehaviourActionType.SNEAK, null)));
        when(instances.findById(id)).thenReturn(Optional.of(viewer));
        when(seat.toLocation()).thenReturn(new Location(mock(World.class), 5, 64, 0));
        behaviour = new NpcBehaviourService(plugin, definitions, instances, mock(DialogService.class),
                mock(NpcQuestionService.class), 0);
        behaviour.setLocationResolver(key -> Optional.of(seat));
    }

    @AfterEach
    void tearDown() {
        bukkit.close();
    }

    private void cleanup(NpcInstance... loaded) {
        behaviour.cleanRuntimeState(List.of(loaded));
        behaviour.resumeIdle(List.of(loaded));
    }

    private void runScheduled() {
        List<Runnable> due = List.copyOf(scheduled);
        scheduled.clear();
        due.forEach(Runnable::run);
    }

    private void verifyLoops(int count) {
        verify(instances, times(count)).pose(viewer, Pose.SNEAKING);
    }

    @Test
    void loopStartsAgainOnceTheNpcIsLoadedAgain() {
        behaviour.trigger(BehaviourEvent.SPAWN, viewer, null);
        verifyLoops(1);
        cleanup();
        runScheduled();
        runScheduled();
        verifyLoops(1);

        cleanup(viewer);

        verifyLoops(2);
        runScheduled();
        runScheduled();
        verifyLoops(3);
    }

    @Test
    void aRunningLoopIsNotStartedTwice() {
        behaviour.trigger(BehaviourEvent.SPAWN, viewer, null);

        cleanup(viewer);
        cleanup(viewer);

        verifyLoops(1);
    }

    @Test
    void anNpcNotYetSpawnedDoesNotLoop() {
        when(viewer.getEntityId()).thenReturn(0);

        cleanup(viewer);

        verify(instances, never()).pose(any(), any());
    }

    @Test
    void aSpawnWalkCutShortByUnloadingStillLeadsToTheLoop() {
        when(viewer.behaviourActions(any(), org.mockito.ArgumentMatchers.eq(BehaviourEvent.SPAWN)))
                .thenReturn(List.of(new BehaviourAction(BehaviourActionType.MOVE_TO, LocationLink.serialize("seat"))));
        behaviour.trigger(BehaviourEvent.SPAWN, viewer, null);
        cleanup();
        cleanup(viewer);
        verifyLoops(0);

        // The walk ends like one that timed out.
        behaviour.interruptMovement(viewer);

        verifyLoops(1);
    }

    private void pauseRoute() {
        behaviour.runSceneSequence(List.of(new BehaviourAction(BehaviourActionType.STOP_NAVIGATION, null)), viewer,
                null, "", () -> true, () -> {
                });
    }

    @Test
    void aPausedRouteStaysPausedWhileUnloaded() {
        pauseRoute();

        cleanup();
        cleanup(viewer);

        assertTrue(behaviour.isRoutePaused(viewer));
    }

    @Test
    void aDeadNpcForgetsItsPause() {
        pauseRoute();
        when(viewer.isAwaitingRespawn()).thenReturn(true);

        cleanup();

        assertFalse(behaviour.isRoutePaused(viewer));
    }
}
