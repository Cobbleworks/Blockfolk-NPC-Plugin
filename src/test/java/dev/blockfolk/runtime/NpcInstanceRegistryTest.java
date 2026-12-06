package dev.blockfolk.runtime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.ArrayDeque;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Server;
import org.bukkit.World;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitScheduler;
import org.junit.jupiter.api.Test;

import dev.blockfolk.dialog.DialogService;
import dev.blockfolk.model.BehaviourAction;
import dev.blockfolk.model.BehaviourActionType;
import dev.blockfolk.model.BehaviourEvent;
import dev.blockfolk.model.NpcDefinition;
import dev.blockfolk.model.NpcInstance;
import dev.blockfolk.repository.NpcDefinitionRepository;
import dev.blockfolk.repository.NpcInstanceRepository;

class NpcInstanceRegistryTest {
    @Test
    void freezingSpellSlowsNativeNavigationAndNormalSpeedReturnsWhenItExpires() {
        assertEquals(1.6, NpcInstanceRegistry.slowedNavigationSpeed(4.0, 3), 0.0001);
        assertEquals(3.4, NpcInstanceRegistry.slowedNavigationSpeed(4.0, 0), 0.0001);
        assertEquals(4.0, NpcInstanceRegistry.slowedNavigationSpeed(4.0, -1));
        assertEquals(0.2, NpcInstanceRegistry.slowedNavigationSpeed(4.0, 100), 0.0001);
    }

    @Test
    void refreshingVariantsRespawnsInPlaceAndReplacesPendingSpawnAndIdleSteps() {
        Plugin plugin = mock(Plugin.class);
        when(plugin.namespace()).thenReturn("blockfolk");
        World world = mock(World.class);
        when(world.getName()).thenReturn("town");
        Location home = new Location(world, 1, 64, 2);
        Location current = new Location(world, 4, 64, 5);
        NpcDefinition definition = new NpcDefinition("guard");
        BehaviourAction wait = new BehaviourAction(BehaviourActionType.WAIT, "2");
        definition.setBehaviourActions(BehaviourEvent.SPAWN,
                List.of(wait, new BehaviourAction(BehaviourActionType.SIT, null)));
        definition.setBehaviourActions(BehaviourEvent.IDLE,
                List.of(new BehaviourAction(BehaviourActionType.STAND, null)));
        NpcDefinitionRepository definitions = mock(NpcDefinitionRepository.class);
        when(definitions.find(definition.getKey())).thenReturn(Optional.of(definition));
        NpcInstanceRepository repository = mock(NpcInstanceRepository.class);
        NpcInstance waiting = new NpcInstance(UUID.randomUUID(), definition.getKey(), home);
        waiting.setRespawnAtEpochMillis(1234L);
        when(repository.loadAll()).thenReturn(List.of(waiting));

        NpcRenderer renderer = mock(NpcRenderer.class);
        AtomicInteger lastEntityId = new AtomicInteger();
        when(renderer.spawn(any(), eq(definition))).thenAnswer(call -> {
            call.<NpcInstance>getArgument(0).setEntityId(lastEntityId.incrementAndGet());
            return true;
        });
        doAnswer(call -> {
            call.<NpcInstance>getArgument(0).setEntityId(0);
            return null;
        }).when(renderer).destroyPermanently(any());
        DialogService dialog = mock(DialogService.class);
        NpcInstanceRegistry registry = new NpcInstanceRegistry(plugin, definitions, repository, renderer,
                mock(NativeNpcNavigationService.class), dialog);
        NpcBehaviourService behaviours = new NpcBehaviourService(plugin, definitions, registry, dialog,
                mock(NpcQuestionService.class), 0);
        registry.setSpawnListener((instance, preset) -> {
            behaviours.forget(instance);
            behaviours.trigger(BehaviourEvent.SPAWN, instance, null);
        });

        ArrayDeque<Runnable> scheduled = new ArrayDeque<>();
        BukkitScheduler scheduler = mock(BukkitScheduler.class);
        when(scheduler.runTaskLater(eq(plugin), any(Runnable.class), anyLong())).thenAnswer(call -> {
            scheduled.add(call.getArgument(1));
            return null;
        });
        try (var bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(Bukkit::getServer).thenReturn(mock(Server.class));
            bukkit.when(() -> Bukkit.getWorld("town")).thenReturn(world);
            bukkit.when(Bukkit::getScheduler).thenReturn(scheduler);
            registry.loadPersistedInstances();
            NpcInstance variant = registry.spawnPersistent(definition, home);
            variant.setBehaviourOverride(BehaviourEvent.IDLE,
                    List.of(wait, new BehaviourAction(BehaviourActionType.WAVE, null)));
            variant.setResolvedSkin("https://example.com/own.png", "own-texture", "own-signature");
            when(renderer.currentLocation(variant)).thenReturn(Optional.of(current));

            assertEquals(1, registry.respawnVariants(definition, ignored -> {
            }).respawned());
            assertEquals(current, variant.getLocation());
            assertEquals(home, variant.getSpawnLocation());
            assertTrue(registry.findByEntityId(1).isEmpty());
            assertEquals(Optional.of(variant), registry.findByEntityId(2));
            assertEquals(1234L, waiting.getRespawnAtEpochMillis());
            // Refreshing keeps a variant's own skin.
            assertEquals("own-texture", variant.resolvedSkinTextureValue(definition));
            assertEquals("own-signature", variant.resolvedSkinTextureSignature(definition));

            scheduled.removeFirst().run();
            verify(renderer, never()).sit(variant);
            scheduled.removeFirst().run();
            verify(renderer).sit(variant);

            assertEquals(1, registry.respawnVariants(definition, ignored -> {
            }).respawned());
            // The hold after the replaced Sit finds its sequence gone.
            scheduled.removeFirst().run();
            verify(renderer, never()).wave(variant);
            scheduled.removeFirst().run();
            verify(renderer, times(2)).sit(variant);
            // The Sit holds before the spawn sequence ends and idling starts.
            scheduled.removeFirst().run();
            verify(renderer, never()).wave(variant);
            scheduled.removeFirst().run();
            verify(renderer).wave(variant);
            verify(renderer, never()).stand(variant);
        }
    }

    @Test
    void unloadedVariantIsNotRenderedForAPresetEditAndIsSweptWhenDeleted() {
        Plugin plugin = mock(Plugin.class);
        when(plugin.namespace()).thenReturn("blockfolk");
        World world = mock(World.class);
        when(world.getName()).thenReturn("town");
        // The chunk at the NPC is not loaded, and its mannequin cannot be found.
        when(world.isChunkLoaded(0, 0)).thenReturn(false);
        Location far = new Location(world, 1, 64, 2);
        NpcDefinition definition = new NpcDefinition("guard");
        NpcDefinitionRepository definitions = mock(NpcDefinitionRepository.class);
        when(definitions.find(definition.getKey())).thenReturn(Optional.of(definition));
        NpcInstanceRepository repository = mock(NpcInstanceRepository.class);
        NpcInstance variant = new NpcInstance(UUID.randomUUID(), definition.getKey(), far);
        variant.setEntityId(7);
        when(repository.loadAll()).thenReturn(List.of(variant));
        NpcRenderer renderer = mock(NpcRenderer.class);
        when(renderer.findLivingEntity(any())).thenReturn(Optional.empty());
        NativeNpcNavigationService navigation = mock(NativeNpcNavigationService.class);
        NpcInstanceRegistry registry = new NpcInstanceRegistry(plugin, definitions, repository, renderer, navigation,
                mock(DialogService.class));
        DeletedNpcSweeper sweeper = mock(DeletedNpcSweeper.class);
        registry.setSweeper(sweeper);

        try (var bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(() -> Bukkit.getWorld("town")).thenReturn(world);
            registry.loadPersistedInstances();

            registry.refreshDefinition(definition);
            registry.refreshInstance(variant);
            verify(renderer, never()).refresh(any(), any());
            verify(renderer, never()).spawn(any(), any());

            assertTrue(registry.deleteInstance(variant.getId()));
            verify(sweeper).remember(variant);
            verify(renderer).destroyPermanently(variant);
            verify(navigation).destroyPermanently(variant);
        }
    }

    @Test
    void oldestVariantIsMainUntilAnotherIsMadeMainAndTheRoleMovesOnWhenItIsRemoved() {
        Plugin plugin = mock(Plugin.class);
        when(plugin.namespace()).thenReturn("blockfolk");
        World world = mock(World.class);
        when(world.getName()).thenReturn("town");
        when(plugin.getLogger()).thenReturn(java.util.logging.Logger.getAnonymousLogger());
        Location here = new Location(world, 1, 64, 2);
        NpcDefinition definition = new NpcDefinition("guard");
        NpcInstanceRepository repository = mock(NpcInstanceRepository.class);
        NpcInstance other = new NpcInstance(UUID.randomUUID(), "smith", here);
        NpcInstance first = new NpcInstance(UUID.randomUUID(), definition.getKey(), here);
        NpcInstance second = new NpcInstance(UUID.randomUUID(), definition.getKey(), here);
        NpcInstance third = new NpcInstance(UUID.randomUUID(), definition.getKey(), here);
        when(repository.loadAll()).thenReturn(List.of(other, first, second, third));
        NpcInstanceRegistry registry = new NpcInstanceRegistry(plugin, mock(NpcDefinitionRepository.class), repository,
                mock(NpcRenderer.class), mock(NativeNpcNavigationService.class), mock(DialogService.class));
        registry.loadPersistedInstances();

        assertEquals(Optional.of(first), registry.findMain(definition.getKey()));
        assertTrue(registry.isMain(first));
        assertTrue(registry.isMain(other));

        assertTrue(registry.makeMain(third));
        assertTrue(registry.isMain(third));
        assertEquals(List.of(third, first, second), registry.findByDefinition(definition));
        assertTrue(registry.isMain(other));
        verify(repository).saveAll(any());

        registry.deleteInstance(third.getId());
        assertTrue(registry.isMain(first));
    }
}
