package dev.blockfolk.runtime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Pose;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import dev.blockfolk.dialog.DialogService;
import dev.blockfolk.model.BehaviourAction;
import dev.blockfolk.model.BehaviourActionType;
import dev.blockfolk.model.FightOptions;
import dev.blockfolk.model.NpcDefinition;
import dev.blockfolk.model.NpcInstance;
import dev.blockfolk.model.NpcPose;
import dev.blockfolk.model.WalkingSpeed;
import dev.blockfolk.repository.NpcDefinitionRepository;

/** What a scene changes on an NPC is undone once the scene lets it go. */
class SceneStateTest {

    private final World world = mock(World.class);
    private final NpcInstanceRegistry instances = mock(NpcInstanceRegistry.class);
    private final NpcCombatService combat = mock(NpcCombatService.class);
    private final NpcDefinition definition = new NpcDefinition("guard");
    private NpcInstance guard;
    private NpcBehaviourService behaviour;

    @BeforeEach
    void setUp() {
        Plugin plugin = mock(Plugin.class);
        when(plugin.getName()).thenReturn("blockfolk");
        when(plugin.namespace()).thenReturn("blockfolk");
        NpcDefinitionRepository definitions = mock(NpcDefinitionRepository.class);
        when(definitions.find("guard")).thenReturn(Optional.of(definition));
        guard = new NpcInstance(UUID.randomUUID(), "guard", new Location(null, 0, 64, 0));
        when(instances.findById(guard.getId())).thenReturn(Optional.of(guard));
        when(instances.findEntity(guard)).thenReturn(Optional.of(mock(LivingEntity.class)));
        when(instances.currentLocation(guard)).thenAnswer(call -> new Location(world, 0, 64, 0, 90, 0));
        when(instances.currentPose(guard)).thenReturn(NpcPose.STANDING);
        behaviour = new NpcBehaviourService(plugin, definitions, instances, mock(DialogService.class),
                mock(NpcQuestionService.class), 0);
        behaviour.setCombatService(combat);
    }

    private void play(BehaviourActionType type, String value) {
        behaviour.runSceneSequence(List.of(new BehaviourAction(type, value)), guard, null, "", () -> true, () -> {
        });
    }

    @Test
    void walkSpeedOfASceneGivesWayToThePresetsAgain() {
        WalkingSpeed preset = definition.getMovementProfile().walkingSpeed();
        NpcBehaviourService.SceneState before = behaviour.captureSceneState(guard);
        play(BehaviourActionType.SET_WALK_SPEED, "very_fast");
        assertEquals(WalkingSpeed.VERY_FAST, behaviour.walkingSpeedFor(guard, definition));

        behaviour.restoreSceneState(guard, before);

        assertEquals(preset, behaviour.walkingSpeedFor(guard, definition));
    }

    @Test
    void walkSpeedSetBeforeTheSceneComesBack() {
        play(BehaviourActionType.SET_WALK_SPEED, "slow");
        NpcBehaviourService.SceneState before = behaviour.captureSceneState(guard);
        play(BehaviourActionType.SET_WALK_SPEED, "very_fast");

        behaviour.restoreSceneState(guard, before);

        assertEquals(WalkingSpeed.SLOW, behaviour.walkingSpeedFor(guard, definition));
    }

    @Test
    void fightOptionsFromBeforeTheSceneComeBack() {
        FightOptions hunting = FightOptions.fromStored("aggression=hunting;targets=mobs");
        when(combat.fightOptionsOverride(guard)).thenReturn(hunting);
        NpcBehaviourService.SceneState before = behaviour.captureSceneState(guard);

        behaviour.restoreSceneState(guard, before);

        verify(combat).restoreFightOptions(guard, hunting);
    }

    @Test
    void sleeperGoesBackToBedOnTheExactSpot() {
        Location bed = new Location(world, 1, 64, 0, 180, 0);

        behaviour.returnAfterScene(guard, bed, NpcPose.SLEEPING, 48, false);

        verify(instances).move(guard, bed);
        verify(instances).pose(guard, Pose.SLEEPING);
    }

    @Test
    void npcLeftLyingByTheSceneStandsUpAndFacesItsOldWay() {
        when(instances.currentPose(guard)).thenReturn(NpcPose.SLEEPING);

        behaviour.returnAfterScene(guard, new Location(world, 1, 64, 0, 180, 0), NpcPose.STANDING, 48, false);

        verify(instances).stand(guard);
        ArgumentCaptor<Location> spot = ArgumentCaptor.forClass(Location.class);
        verify(instances).move(any(), spot.capture());
        assertEquals(0, spot.getValue().getX(), "it turns where it stands");
        assertEquals(180, spot.getValue().getYaw());
    }

    @Test
    void poseWaitsUntilTheNpcWalkedBackAndSurvivesTheNextScene() {
        behaviour.returnAfterScene(guard, new Location(world, 20, 64, 0), NpcPose.SITTING, 48, false);

        verify(instances, never()).sit(guard);
        assertEquals(NpcPose.SITTING, behaviour.captureSceneState(guard).pose());
        assertNull(behaviour.captureSceneState(guard).speed());
    }
}
