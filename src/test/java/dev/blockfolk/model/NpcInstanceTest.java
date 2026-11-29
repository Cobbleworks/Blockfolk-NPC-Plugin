package dev.blockfolk.model;

import org.bukkit.Location;
import org.junit.jupiter.api.Test;

import dev.blockfolk.ai.AiControlSettings;
import dev.blockfolk.ai.CharacterSection;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NpcInstanceTest {
    @Test
    void storesDefinitionKeySeparatelyFromInstanceId() {
        NpcInstance instance = new NpcInstance(UUID.randomUUID(), "guard", new Location(null, 1.0, 2.0, 3.0));

        assertEquals("guard", instance.getDefinitionKey());
        assertEquals(1.0, instance.getLocation().getX());
        assertNull(instance.getLocation().getWorld());
    }

    @Test
    void returnsClonedLocation() {
        Location location = new Location(null, 1.0, 2.0, 3.0);
        NpcInstance instance = new NpcInstance(UUID.randomUUID(), "guard", location);

        assertNotSame(location, instance.getLocation());
    }

    @Test
    void keepsSpawnLocationSeparateFromCurrentLocation() {
        Location spawnLocation = new Location(null, 1.0, 2.0, 3.0);
        NpcInstance instance = new NpcInstance(UUID.randomUUID(), "guard", spawnLocation);

        instance.setLocation(new Location(null, 10.0, 20.0, 30.0));

        assertEquals(spawnLocation, instance.getSpawnLocation());
        assertNotSame(spawnLocation, instance.getSpawnLocation());
    }

    @Test
    void canRelocateSpawnLocationIndependently() {
        NpcInstance instance = new NpcInstance(UUID.randomUUID(), "guard", new Location(null, 1.0, 2.0, 3.0));
        Location relocatedSpawn = new Location(null, 4.0, 5.0, 6.0);

        instance.setSpawnLocation(relocatedSpawn);

        assertEquals(relocatedSpawn, instance.getSpawnLocation());
        assertNotSame(relocatedSpawn, instance.getSpawnLocation());
    }

    @Test
    void hasSeparateTemporaryInventory() {
        NpcInstance instance = new NpcInstance(UUID.randomUUID(), "guard", new Location(null, 0, 0, 0));
        assertEquals(27, instance.getTemporaryInventoryContents().length);
        assertNotSame(instance.getTemporaryInventoryContents(), instance.getTemporaryInventoryContents());
    }

    @Test
    void retainsIdentityAndSpawnWhileAwaitingRespawn() {
        UUID id = UUID.randomUUID();
        NpcInstance instance = new NpcInstance(id, "guard", new StoredLocation("custom_world", 10, 20, 30, 0, 0),
                new StoredLocation("custom_world", 1, 2, 3, 0, 0), 12345L);

        assertEquals(id, instance.getId());
        assertTrue(instance.isAwaitingRespawn());
        assertEquals("custom_world", instance.getStoredSpawnLocation().worldName());
        instance.returnToSpawn();
        assertEquals(instance.getStoredSpawnLocation(), instance.getStoredLocation());
    }

    @Test
    void plainInstanceInheritsEverythingFromThePreset() {
        NpcDefinition preset = new NpcDefinition("guard");
        preset.setResolvedSkin("https://example.com/guard.png", "value", "signature");
        preset.setMovementProfile(MovementProfile.routing("patrol", WalkingSpeed.SLOW));
        NpcInstance instance = new NpcInstance(UUID.randomUUID(), "guard", new Location(null, 0, 0, 0));

        assertFalse(instance.hasOverrides());
        assertEquals("https://example.com/guard.png", instance.resolvedSkinUrl(preset));
        assertEquals("value", instance.resolvedSkinTextureValue(preset));
        assertEquals("signature", instance.resolvedSkinTextureSignature(preset));
        assertEquals(preset.getAiControlSettings(), instance.aiSettings(preset));
    }

    @Test
    void variantSkinReplacesThePresetSkinAsAWhole() {
        NpcDefinition preset = new NpcDefinition("guard");
        preset.setResolvedSkin("https://example.com/guard.png", "value", "signature");
        NpcInstance instance = new NpcInstance(UUID.randomUUID(), "guard", new Location(null, 0, 0, 0));

        instance.setSkinUrl("https://textures.minecraft.net/texture/abc");

        assertTrue(instance.hasOverrides());
        assertEquals("https://textures.minecraft.net/texture/abc", instance.resolvedSkinUrl(preset));
        // The preset's signed texture belongs to the preset's skin, not the variant's.
        assertNull(instance.resolvedSkinTextureValue(preset));
        assertNull(instance.resolvedSkinTextureSignature(preset));

        instance.clearSkin();
        assertEquals("value", instance.resolvedSkinTextureValue(preset));
    }

    @Test
    void variantCharacterSectionsReplaceOnlyThoseSectionsOfThePreset() {
        NpcDefinition preset = new NpcDefinition("guard");
        preset.setAiControlSettings(AiControlSettings.defaults().withCharacter("You are Bram.", "Gruff.", "Ale.",
                "Guard the jungle.", "The temple is cursed."));
        NpcInstance variant = new NpcInstance(UUID.randomUUID(), "guard", new Location(null, 0, 0, 0));

        variant.setCharacterOverride(CharacterSection.INFORMATION, "The village well is dry.");
        variant.setCharacterOverride(CharacterSection.GOAL, "");

        AiControlSettings resolved = variant.aiSettings(preset);
        assertEquals("You are Bram.", resolved.identity());
        assertEquals("The village well is dry.", resolved.information());
        assertEquals("", resolved.goal());
        assertEquals(preset.getAiControlSettings().enabled(), resolved.enabled());
        assertEquals(preset.getAiControlSettings().allowedActions(), resolved.allowedActions());
        assertTrue(variant.hasOverrides());

        variant.setCharacterOverride(CharacterSection.INFORMATION, null);
        assertEquals("The temple is cursed.", variant.aiSettings(preset).information());
    }

    @Test
    void characterOverridesNeverTurnAPresetsAiOn() {
        NpcDefinition preset = new NpcDefinition("guard");
        NpcInstance variant = new NpcInstance(UUID.randomUUID(), "guard", new Location(null, 0, 0, 0));
        variant.setCharacterOverride(CharacterSection.IDENTITY, "You are Bram.");

        assertFalse(variant.aiSettings(preset).enabled());
    }

    @Test
    void resetToPresetDropsSkinBehaviourAndAiButKeepsLabelAndSpawn() {
        NpcInstance variant = new NpcInstance(UUID.randomUUID(), "guard", new Location(null, 1, 2, 3));
        variant.setLabel("Village");
        variant.setSkinUrl("https://textures.minecraft.net/texture/abc");
        variant.setBehaviourOverride(BehaviourEvent.RIGHT_CLICK, java.util.List.of());
        variant.setCharacterOverride(CharacterSection.IDENTITY, "You are Bram of the village.");
        assertTrue(variant.hasPresetOverrides());

        variant.resetToPreset();

        assertFalse(variant.hasPresetOverrides());
        assertFalse(variant.hasSkinOverride());
        assertTrue(variant.getBehaviourOverrideEvents().isEmpty());
        assertTrue(variant.getCharacterOverrideSections().isEmpty());
        assertEquals("Village", variant.getLabel());
        assertEquals(1, variant.getStoredSpawnLocation().x());
    }

    @Test
    void variantBehaviourOverridesReplaceThePresetRowPerEvent() {
        NpcDefinition preset = new NpcDefinition("guard");
        preset.setBehaviourActions(BehaviourEvent.RIGHT_CLICK,
                java.util.List.of(new BehaviourAction(BehaviourActionType.SEND_DIALOG, "Jungle hello")));
        preset.setBehaviourActions(BehaviourEvent.SPAWN,
                java.util.List.of(new BehaviourAction(BehaviourActionType.SEND_DIALOG, "Spawned")));
        NpcInstance variant = new NpcInstance(UUID.randomUUID(), "guard", new Location(null, 0, 0, 0));

        variant.setBehaviourOverride(BehaviourEvent.RIGHT_CLICK,
                java.util.List.of(new BehaviourAction(BehaviourActionType.SEND_DIALOG, "Village hello")));

        assertEquals("Village hello", variant.behaviourActions(preset, BehaviourEvent.RIGHT_CLICK).getFirst().value());
        assertEquals("Spawned", variant.behaviourActions(preset, BehaviourEvent.SPAWN).getFirst().value());
        assertTrue(variant.hasOverrides());
    }

    @Test
    void anEmptyVariantRowMeansDoNothingAndNullReturnsToThePreset() {
        NpcDefinition preset = new NpcDefinition("guard");
        preset.setBehaviourActions(BehaviourEvent.RIGHT_CLICK,
                java.util.List.of(new BehaviourAction(BehaviourActionType.OPEN_SHOP, "jungle-shop")));
        NpcInstance variant = new NpcInstance(UUID.randomUUID(), "guard", new Location(null, 0, 0, 0));

        variant.setBehaviourOverride(BehaviourEvent.RIGHT_CLICK, java.util.List.of());
        assertTrue(variant.hasBehaviourOverride(BehaviourEvent.RIGHT_CLICK));
        assertTrue(variant.behaviourActions(preset, BehaviourEvent.RIGHT_CLICK).isEmpty());

        variant.setBehaviourOverride(BehaviourEvent.RIGHT_CLICK, null);
        assertFalse(variant.hasBehaviourOverride(BehaviourEvent.RIGHT_CLICK));
        assertEquals(1, variant.behaviourActions(preset, BehaviourEvent.RIGHT_CLICK).size());
        assertFalse(variant.hasOverrides());
    }

    @Test
    void deletingARouteStripsItFromVariantRowsIncludingQuestionBranches() {
        NpcInstance variant = new NpcInstance(UUID.randomUUID(), "guard", new Location(null, 0, 0, 0));
        NpcQuestion question = new NpcQuestion(UUID.randomUUID(), "Where to?",
                java.util.List.of(new QuestionOption("Market",
                        java.util.List.of(new BehaviourAction(BehaviourActionType.SET_ROUTE, "market")))),
                java.util.List.of());
        variant.setBehaviourOverride(BehaviourEvent.RIGHT_CLICK,
                java.util.List.of(new BehaviourAction(BehaviourActionType.SET_ROUTE, "market"),
                        new BehaviourAction(BehaviourActionType.SEND_DIALOG, "Off I go"),
                        BehaviourAction.ask(question)));

        assertTrue(variant.removeRouteReferences("market"));

        java.util.List<BehaviourAction> kept = variant.getBehaviourOverride(BehaviourEvent.RIGHT_CLICK);
        assertEquals(2, kept.size());
        assertEquals(BehaviourActionType.SEND_DIALOG, kept.getFirst().type());
        assertTrue(kept.get(1).question().options().getFirst().actions().isEmpty());
        assertFalse(variant.removeRouteReferences("market"));
    }
}
