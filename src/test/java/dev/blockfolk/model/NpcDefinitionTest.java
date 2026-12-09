package dev.blockfolk.model;

import org.junit.jupiter.api.Test;
import org.bukkit.inventory.ItemStack;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NpcDefinitionTest {
    @Test
    void usesSafePropertyDefaults() {
        NpcDefinition definition = NpcDefinition.create("Guard");

        assertTrue(definition.isShowName());
        assertTrue(definition.isLookAtPlayer());
        assertFalse(definition.isItemPickup());
        assertTrue(definition.isPushable());
        assertFalse(definition.isAutoBoardVehicles());
        assertFalse(definition.isKeepChunksLoaded());
        assertFalse(definition.isHoldPose(), "NPCs stand up when hit unless told to hold their pose");
        assertEquals(NpcColor.ORANGE, definition.getColor());
    }

    @Test
    void createsStableStorageKeyFromDisplayName() {
        assertEquals("royal-guard-01", NpcDefinition.toKey("Royal Guard 01!"));
        assertEquals("jager-konig-uber", NpcDefinition.toKey("Jäger König Über"));
        assertEquals("npc", NpcDefinition.toKey("!!!"));
    }

    @Test
    void changingSkinUrlClearsPreviouslyResolvedTexture() {
        NpcDefinition definition = NpcDefinition.create("Guard");
        definition.setResolvedSkin("https://textures.minecraft.net/texture/hash", "value", "signature");

        definition.setSkinUrl("https://example.test/new-skin.png");

        assertEquals("https://example.test/new-skin.png", definition.getSkinUrl());
        assertNull(definition.getSkinTextureValue());
        assertNull(definition.getSkinTextureSignature());
    }

    @Test
    void legacyCustomEventRowsAreHandedOutOnceForMigration() {
        NpcDefinition definition = NpcDefinition.create("Guard");
        BehaviourAction action = new BehaviourAction(BehaviourActionType.WAVE, null);

        definition.putLegacyCustomEventActions("jungle/idolWasStolen", List.of(action));

        assertTrue(definition.hasLegacyCustomEventActions());
        assertEquals(java.util.Map.of("jungle/idolWasStolen", List.of(action)),
                definition.takeLegacyCustomEventActions());
        assertFalse(definition.hasLegacyCustomEventActions());
        assertTrue(definition.takeLegacyCustomEventActions().isEmpty());
        assertEquals(List.of(), definition.getBehaviourActions(BehaviourEvent.SPAWN));
    }

    @Test
    void replacesRouteReferencesInsideMovementAndQuestionBranches() {
        NpcDefinition npc = NpcDefinition.create("Guard");
        npc.setMovementProfile(MovementProfile.routing("patrol", WalkingSpeed.NORMAL));
        BehaviourAction useRoute = new BehaviourAction(BehaviourActionType.SET_ROUTE, "Patrol");
        QuestionOption option = new QuestionOption("Go", List.of(useRoute));
        NpcQuestion question = new NpcQuestion(UUID.randomUUID(), "Choose", List.of(option), List.of(useRoute));
        npc.setBehaviourActions(BehaviourEvent.RIGHT_CLICK, List.of(BehaviourAction.ask(question)));

        assertTrue(npc.replaceRouteReferences("patrol", "guard/patrol"));
        assertEquals(java.util.Set.of("guard/patrol"), npc.getReferencedRouteKeys());
        assertEquals("guard/patrol", npc.getMovementProfile().routeKey());
    }

    @Test
    void findsRoutesReferencedByMovementEventsAndQuestions() {
        NpcDefinition definition = NpcDefinition.create("Guard");
        definition.setMovementProfile(MovementProfile.routing("Day Patrol", WalkingSpeed.NORMAL));
        definition.setBehaviourActions(BehaviourEvent.SPAWN,
                List.of(new BehaviourAction(BehaviourActionType.SET_ROUTE, "Village/Night Patrol")));
        definition.setBehaviourActions(BehaviourEvent.NIGHT,
                List.of(new BehaviourAction(BehaviourActionType.SET_ROUTE, "Emergency")));
        definition.setBehaviourActions(BehaviourEvent.RIGHT_CLICK,
                List.of(BehaviourAction.ask(new NpcQuestion(UUID.randomUUID(), "Choose",
                        List.of(new QuestionOption("Market",
                                List.of(new BehaviourAction(BehaviourActionType.SET_ROUTE, "Market Loop")))),
                        List.of(new BehaviourAction(BehaviourActionType.SET_ROUTE, "Return Home"))))));

        assertEquals(java.util.Set.of("day-patrol", "village/night-patrol", "emergency", "market-loop", "return-home"),
                definition.getReferencedRouteKeys());
    }

    @Test
    void longTermMemoryReplacesTheOldestTemporalFactAtCapacity() {
        NpcDefinition definition = NpcDefinition.create("Guard");
        for (int index = 0; index <= NpcDefinition.MAX_AI_MEMORIES; index++) {
            definition.addAiMemory("fact " + index, AiMemory.Category.TEMPORAL);
        }

        assertEquals(NpcDefinition.MAX_AI_MEMORIES, definition.getAiMemories().size());
        assertEquals("fact 1", definition.getAiMemories().getFirst());
        assertEquals("fact " + NpcDefinition.MAX_AI_MEMORIES, definition.getAiMemories().getLast());
    }

    @Test
    void fullMemoryPrefersTemporalThenFallsBackToOldestFact() {
        NpcDefinition definition = NpcDefinition.create("Guard");
        long now = System.currentTimeMillis();
        definition.addAiMemory(new AiMemory("identity", AiMemory.Category.PERSONAL, null, now - 100_000));
        definition.addAiMemory(new AiMemory("agreement", AiMemory.Category.REGIONAL, null, now - 90_000));
        for (int index = 0; index < NpcDefinition.MAX_AI_MEMORIES - 2; index++)
            definition.addAiMemory(
                    new AiMemory("minor " + index, AiMemory.Category.TEMPORAL, null, now - 80_000 + index));

        assertTrue(definition.addAiMemory("new plan", AiMemory.Category.REGIONAL));
        assertEquals("identity", definition.getAiMemories().getFirst());
        assertEquals("agreement", definition.getAiMemories().get(1));
        assertFalse(definition.getAiMemories().contains("minor 0"));
        assertEquals("new plan", definition.getAiMemories().getLast());

        definition.clearAiMemories();
        for (int index = 0; index < NpcDefinition.MAX_AI_MEMORIES; index++)
            definition.addAiMemory("core " + index, AiMemory.Category.PERSONAL);
        assertTrue(definition.addAiMemory("overflow", AiMemory.Category.PERSONAL));
        assertEquals(NpcDefinition.MAX_AI_MEMORIES, definition.getAiMemories().size());
        assertFalse(definition.getAiMemories().contains("core 0"));
        assertEquals("overflow", definition.getAiMemories().getLast());
    }

    @Test
    void regionalFactsReachOnlyTheirWorldAndFiftyBlockRadius() {
        StoredLocation square = new StoredLocation("world", 10, 70, 10, 0, 0);
        AiMemory regional = new AiMemory("The bridge is unsafe", AiMemory.Category.REGIONAL, square,
                System.currentTimeMillis());

        assertTrue(regional.reaches(new StoredLocation("world", 40, 70, 50, 0, 0)));
        assertFalse(regional.reaches(new StoredLocation("world", 41, 70, 50, 0, 0)));
        assertFalse(regional.reaches(new StoredLocation("nether", 10, 70, 10, 0, 0)));
        assertFalse(new AiMemory("private", AiMemory.Category.PERSONAL, square, System.currentTimeMillis())
                .reaches(square));
    }

    @Test
    void expiredTemporalFactsLeaveTheAvailableMemorySlots() {
        NpcDefinition definition = NpcDefinition.create("Guard");
        definition.addAiMemory(new AiMemory("old weather", AiMemory.Category.TEMPORAL, null,
                System.currentTimeMillis() - AiMemory.TEMPORAL_LIFETIME_MILLIS - 1));
        definition.addAiMemory(new AiMemory("identity", AiMemory.Category.PERSONAL, null, 0));

        assertEquals(List.of("identity"), definition.getAiMemories());
    }

    @Test
    void removesDeletedRouteReferencesIncludingQuestionBranches() {
        NpcDefinition definition = NpcDefinition.create("Guard");
        definition.setMovementProfile(MovementProfile.routing("patrol", WalkingSpeed.FAST));
        definition.setBehaviourActions(BehaviourEvent.SPAWN,
                List.of(new BehaviourAction(BehaviourActionType.SET_ROUTE, "patrol"),
                        new BehaviourAction(BehaviourActionType.WAVE, null),
                        BehaviourAction.ask(new NpcQuestion(UUID.randomUUID(), "Choose",
                                List.of(new QuestionOption("Go",
                                        List.of(new BehaviourAction(BehaviourActionType.SET_ROUTE, "patrol")))),
                                List.of(new BehaviourAction(BehaviourActionType.SET_ROUTE, "other"))))));

        assertTrue(definition.removeRouteReferences("patrol"));

        assertEquals(java.util.Set.of("other"), definition.getReferencedRouteKeys());
        assertFalse(definition.getMovementProfile().enabled());
        assertEquals(2, definition.getBehaviourActions(BehaviourEvent.SPAWN).size());
    }

    @Test
    void copyPreservesEveryVisibleProperty() {
        NpcDefinition source = NpcDefinition.create("Guard");
        source.setStartingInventory(new ItemStack[3]);
        source.setShowName(false);
        source.setLookAtPlayer(false);
        source.setItemPickup(true);
        source.setPushable(false);
        source.setAutoBoardVehicles(true);
        source.setKeepChunksLoaded(true);
        source.setPose(NpcPose.SITTING);
        source.setHoldPose(true);
        source.setColor(NpcColor.BLUE);
        source.setBehaviourActions(BehaviourEvent.RIGHT_CLICK,
                List.of(new BehaviourAction(BehaviourActionType.WAVE, null)));

        NpcDefinition copy = source.copyAs("Guard Copy");

        assertFalse(copy.isShowName());
        assertFalse(copy.isLookAtPlayer());
        assertTrue(copy.isItemPickup());
        assertFalse(copy.isPushable());
        assertTrue(copy.isAutoBoardVehicles());
        assertTrue(copy.isKeepChunksLoaded());
        assertEquals(NpcPose.SITTING, copy.getPose());
        assertTrue(copy.isHoldPose());
        assertEquals(NpcColor.BLUE, copy.getColor());
        assertEquals(source.getBehaviourActions(BehaviourEvent.RIGHT_CLICK),
                copy.getBehaviourActions(BehaviourEvent.RIGHT_CLICK));
        assertEquals(NpcInventory.SIZE, copy.getStartingInventory().length);
    }

    @Test
    void mapActionsRewritesNestedQuestionBranchesAndReportsChanges() {
        NpcDefinition definition = NpcDefinition.create("Baker");
        BehaviourAction unset = new BehaviourAction(BehaviourActionType.OPEN_SHOP, null);
        NpcQuestion question = NpcQuestion.create("Buy bread?");
        question = question.withOptions(List.of(new QuestionOption("Yes", List.of(unset))));
        definition.setBehaviourActions(BehaviourEvent.RIGHT_CLICK, List.of(unset, BehaviourAction.ask(question)));
        definition.setBehaviourActions(BehaviourEvent.NOON, List.of(unset));

        boolean changed = definition.mapActions(action -> action.type() == BehaviourActionType.OPEN_SHOP
                ? new BehaviourAction(BehaviourActionType.OPEN_SHOP, "bakery")
                : action);

        assertTrue(changed);
        List<String> values = new java.util.ArrayList<>();
        definition.forEachAction(action -> values.add(action.value()));
        assertEquals(List.of("bakery", "bakery", "bakery"), values);
        assertFalse(definition.mapActions(action -> action));
    }

    @Test
    void startingInventoryKeepsEveryRowSlotIndependent() {
        NpcDefinition definition = NpcDefinition.create("Guard");
        ItemStack[] template = new ItemStack[3];
        definition.setStartingInventory(template);

        ItemStack[] contents = definition.getStartingInventory();
        assertEquals(NpcInventory.SIZE, contents.length);
        assertNotSame(template, contents);
        assertNotSame(contents, definition.getStartingInventory());
    }

    @Test
    void eachVariantKeepsItsPickFromTheSkinPool() {
        NpcDefinition definition = NpcDefinition.create("Villager");
        List<NpcSkin> pool = List.of(NpcSkin.unresolved("https://example.com/a.png"),
                NpcSkin.unresolved("https://example.com/b.png"), NpcSkin.unresolved("https://example.com/c.png"));
        definition.setSkins(pool);
        java.util.Random random = new java.util.Random(7);
        java.util.Map<NpcSkin, Integer> counts = new java.util.HashMap<>();

        for (int index = 0; index < 300; index++) {
            UUID variant = new UUID(random.nextLong(), random.nextLong());
            NpcSkin pick = definition.skinFor(variant);
            assertEquals(pick, definition.skinFor(variant), "the same variant always wears the same skin");
            counts.merge(pick, 1, Integer::sum);
        }

        assertEquals(3, counts.size());
        counts.values().forEach(count -> assertTrue(count > 60, "picks spread over the pool: " + counts));
    }

    @Test
    void addingASkinOnlyMovesVariantsOntoTheNewSkin() {
        NpcDefinition definition = NpcDefinition.create("Villager");
        NpcSkin added = NpcSkin.unresolved("https://example.com/c.png");
        definition.setSkins(List.of(NpcSkin.unresolved("https://example.com/a.png"),
                NpcSkin.unresolved("https://example.com/b.png")));
        List<UUID> variants = java.util.stream.IntStream.range(0, 100).mapToObj(index -> UUID.randomUUID()).toList();
        List<NpcSkin> before = variants.stream().map(definition::skinFor).toList();

        definition.setSkins(List.of(definition.getSkins().get(0), definition.getSkins().get(1), added));

        for (int index = 0; index < variants.size(); index++) {
            NpcSkin after = definition.skinFor(variants.get(index));
            assertTrue(after.equals(before.get(index)) || after.equals(added));
        }
    }

    @Test
    void skinPoolDropsRepeatsAndStoresResolvedTexturesByUrl() {
        NpcDefinition definition = NpcDefinition.create("Villager");
        definition.setSkins(List.of(NpcSkin.unresolved("https://example.com/a.png"),
                NpcSkin.unresolved("https://example.com/a.png"), NpcSkin.unresolved("https://example.com/b.png")));

        assertEquals(2, definition.getSkins().size());
        assertTrue(definition.applyResolvedSkin("https://example.com/b.png", "value", "signature"));
        assertFalse(definition.applyResolvedSkin("https://example.com/gone.png", "value", "signature"));
        assertEquals(new NpcSkin("https://example.com/b.png", "value", "signature"), definition.getSkins().get(1));
        assertEquals("https://example.com/a.png", definition.getSkinUrl(), "icons show the first skin");
        assertEquals(definition.getSkins(), definition.copyAs("Copy").getSkins());
    }

    @Test
    void variantsWithoutTheirOwnSkinRenderTheirPoolPick() {
        NpcDefinition definition = NpcDefinition.create("Villager");
        definition.setSkins(List.of(new NpcSkin("https://example.com/a.png", "a-value", "a-signature"),
                new NpcSkin("https://example.com/b.png", "b-value", "b-signature")));
        NpcInstance variant = new NpcInstance(UUID.randomUUID(), definition.getKey(),
                new StoredLocation("world", 0, 64, 0, 0, 0), new StoredLocation("world", 0, 64, 0, 0, 0), 0L);
        NpcSkin pick = definition.skinFor(variant.getId());

        assertEquals(pick, variant.presetSkin(definition));
        assertEquals(pick.url(), variant.resolvedSkinUrl(definition));
        assertEquals(pick.textureValue(), variant.resolvedSkinTextureValue(definition));
        assertEquals(pick.textureSignature(), variant.resolvedSkinTextureSignature(definition));
    }
}
