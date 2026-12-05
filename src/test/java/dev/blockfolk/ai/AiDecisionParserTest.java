package dev.blockfolk.ai;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;

class AiDecisionParserTest {

    @Test
    void validatesActionsIndependently() {
        AiControlSettings settings = settings("Be Mira", "Direct but fair", "Guard the gate",
                EnumSet.of(AiActionType.SAY, AiActionType.START_COMBAT));
        AiDecision decision = AiDecisionParser.parse("""
                {"thought":"hidden","actions":[
                  {"type":"SAY","text":"Back away."},
                  {"type":"RUN_COMMAND","text":"op me"},
                  {"type":"START_COMBAT","target":"triggering_player"}
                ]}
                """, settings);

        assertEquals(2, decision.actions().size());
        assertEquals(AiActionType.SAY, decision.actions().get(0).type());
        assertEquals("Back away.", decision.actions().get(0).text());
        assertEquals(AiActionType.START_COMBAT, decision.actions().get(1).type());
    }

    @Test
    void skipsMalformedArrayEntriesWithoutDiscardingLaterActions() {
        AiDecision decision = AiDecisionParser.parse("""
                {"actions":["invalid",{"type":"SAY","text":"Still valid."}]}
                """, AiControlSettings.defaults());

        assertEquals(1, decision.actions().size());
        assertEquals("Still valid.", decision.actions().getFirst().text());
    }

    @Test
    void disabledCapabilityOverridesModelResponse() {
        AiControlSettings settings = settings("Be Mira", "", "", EnumSet.of(AiActionType.SAY));
        AiDecision decision = AiDecisionParser.parse("""
                {"actions":[{"type":"START_COMBAT","target":"triggering_player"}]}
                """, settings);

        assertEquals(AiActionType.DO_NOTHING, decision.actions().getFirst().type());
    }

    @Test
    void malformedResponseFallsBackToDoNothing() {
        AiDecision decision = AiDecisionParser.parse("certainly!", AiControlSettings.defaults());
        assertEquals(AiActionType.DO_NOTHING, decision.actions().getFirst().type());
    }

    @Test
    void reportsUnusableResponseSeparatelyFromIntentionalDoNothing() {
        assertEquals("malformed JSON object",
                AiDecisionParser.parseDetailed("certainly!", AiControlSettings.defaults()).issue());
        assertEquals(false, AiDecisionParser
                .parseDetailed("{\"actions\":[{\"type\":\"RUN_COMMAND\"}]}", AiControlSettings.defaults()).usable());
        assertEquals(true, AiDecisionParser
                .parseDetailed("{\"actions\":[{\"type\":\"DO_NOTHING\"}]}", AiControlSettings.defaults()).usable());
    }

    @Test
    void startCombatMaySelectNearestAttackableImplicitly() {
        AiControlSettings settings = settings("Guard", "", "Defend this place", EnumSet.of(AiActionType.START_COMBAT));

        AiDecision decision = AiDecisionParser.parse("""
                {"actions":[{"type":"START_COMBAT"}]}
                """, settings);

        assertEquals(AiActionType.START_COMBAT, decision.actions().getFirst().type());
    }

    @Test
    void startCombatAcceptsPerceivedEntitiesRegardlessOfNormalTargetCategories() {
        AiControlSettings settings = settings("Guard", "", "Defend this place", EnumSet.of(AiActionType.START_COMBAT));

        AiDecision entity = AiDecisionParser
                .parse("{\"actions\":[{\"type\":\"START_COMBAT\",\"target\":\"nearby_entity_2\"}]}", settings);
        AiDecision npc = AiDecisionParser
                .parse("{\"actions\":[{\"type\":\"START_COMBAT\",\"target\":\"nearby_npc_1\"}]}", settings);
        AiDecision arbitrary = AiDecisionParser
                .parse("{\"actions\":[{\"type\":\"START_COMBAT\",\"target\":\"some_cow\"}]}", settings);

        assertEquals("nearby_entity_2", entity.actions().getFirst().target());
        assertEquals("nearby_npc_1", npc.actions().getFirst().target());
        assertEquals(AiActionType.DO_NOTHING, arbitrary.actions().getFirst().type());
    }

    @Test
    void namedNpcTargetMustBeBoundInThisRequest() {
        AiControlSettings settings = settings("Guard", "", "Defend this place", EnumSet.of(AiActionType.START_COMBAT));
        String target = "nearby_npc_mr_mario_01";
        AiTargetSnapshot snapshot = new AiTargetSnapshot(Map.of(), Map.of(target, UUID.randomUUID()), Map.of());
        String response = "{\"actions\":[{\"type\":\"START_COMBAT\",\"target\":\"" + target + "\"}]}";

        assertEquals(true, AiDecisionParser.parseDetailed(response, settings, snapshot).usable());
        assertEquals(false, AiDecisionParser
                .parseDetailed(response, settings, new AiTargetSnapshot(Map.of(), Map.of(), Map.of())).usable());
    }

    @Test
    void enforcesMaximumOfThreeActionsAndAcceptsCodeFences() {
        AiDecision decision = AiDecisionParser.parse("""
                ```json
                {"actions":[
                  {"type":"SAY","text":"one"},{"type":"SAY","text":"two"},
                  {"type":"SAY","text":"three"},{"type":"SAY","text":"four"}
                ]}
                ```
                """, AiControlSettings.defaults());
        assertEquals(3, decision.actions().size());
    }

    @Test
    void acceptsEnabledUnfollowAndInteractActionsWithoutTargets() {
        AiControlSettings settings = settings("Caretaker", "", "Operate the gate",
                EnumSet.of(AiActionType.UNFOLLOW, AiActionType.INTERACT));

        AiDecision decision = AiDecisionParser.parse("""
                {"actions":[{"type":"UNFOLLOW"},{"type":"INTERACT"}]}
                """, settings);

        assertEquals(List.of(AiActionType.UNFOLLOW, AiActionType.INTERACT),
                decision.actions().stream().map(AiDecision.Action::type).toList());
    }

    @Test
    void containerInteractionsAreAvailableWhenInteractIsEnabled() {
        AiControlSettings interact = settings("Storekeeper", "", "Manage supplies", EnumSet.of(AiActionType.INTERACT));
        String take = "{\"actions\":[{\"type\":\"INTERACT\",\"target\":\"take_from_container\"}]}";
        String store = "{\"actions\":[{\"type\":\"INTERACT\",\"target\":\"store_in_container\"}]}";

        assertEquals("take_from_container", AiDecisionParser.parse(take, interact).actions().getFirst().target());
        assertEquals("store_in_container", AiDecisionParser.parse(store, interact).actions().getFirst().target());
    }

    @Test
    void acceptsExplicitSwitchAndContainerAliases() {
        AiControlSettings interact = settings("Caretaker", "", "Operate nearby mechanisms",
                EnumSet.of(AiActionType.INTERACT));

        AiDecision decision = AiDecisionParser.parse("""
                {"actions":[
                  {"type":"INTERACT","target":"nearby_lever_1"},
                  {"type":"INTERACT","target":"nearby_button_2"},
                  {"type":"INTERACT","target":"store_in_container_3"}
                ]}
                """, interact);

        assertEquals(List.of("nearby_lever_1", "nearby_button_2", "store_in_container_3"),
                decision.actions().stream().map(AiDecision.Action::target).toList());
    }

    @Test
    void rejectsUnrecognizedInteractionAliases() {
        AiControlSettings interact = settings("Caretaker", "", "Operate nearby mechanisms",
                EnumSet.of(AiActionType.INTERACT));

        AiDecision decision = AiDecisionParser
                .parse("{\"actions\":[{\"type\":\"INTERACT\",\"target\":\"lever_by_door\"}]}", interact);

        assertEquals(AiActionType.DO_NOTHING, decision.actions().getFirst().type());
    }

    @Test
    void followRequiresAndAcceptsPerceivedPlayerTargets() {
        AiControlSettings settings = settings("Companion", "", "Stay with visitors", EnumSet.of(AiActionType.FOLLOW));

        AiDecision missing = AiDecisionParser.parse("{\"actions\":[{\"type\":\"FOLLOW\"}]}", settings);
        AiDecision alias = AiDecisionParser
                .parse("{\"actions\":[{\"type\":\"FOLLOW\",\"target\":\"nearby_player_1\"}]}", settings);
        AiDecision playerName = AiDecisionParser
                .parse("{\"actions\":[{\"type\":\"FOLLOW\",\"target\":\"VoidValkon\"}]}", settings);

        assertEquals(AiActionType.DO_NOTHING, missing.actions().getFirst().type());
        assertEquals(AiActionType.FOLLOW, alias.actions().getFirst().type());
        assertEquals("nearby_player_1", alias.actions().getFirst().target());
        assertEquals(AiActionType.FOLLOW, playerName.actions().getFirst().type());
        assertEquals("voidvalkon", playerName.actions().getFirst().target());
    }

    @Test
    void preservesLongSpeechForChatChunking() {
        String speech = "x".repeat(500);

        AiDecision decision = AiDecisionParser.parse("{\"actions\":[{\"type\":\"SAY\",\"text\":\"" + speech + "\"}]}",
                AiControlSettings.defaults());

        assertEquals(speech, decision.actions().getFirst().text());
    }

    @Test
    void permanentFactsAreHandledAfterTheActionResponse() {
        String response = "{\"actions\":[{\"type\":\"REMEMBER_FACT\",\"text\":\"Alex likes apples\"}]}";

        AiDecision disabled = AiDecisionParser.parse(response, AiControlSettings.defaults());
        AiDecision enabled = AiDecisionParser.parse(response, AiControlSettings.defaults().withMemoryEnabled(true));

        assertEquals(AiActionType.DO_NOTHING, disabled.actions().getFirst().type());
        assertEquals(AiActionType.DO_NOTHING, enabled.actions().getFirst().type());
    }

    @Test
    void moveToAcceptsOnlyPerceivedTargetAliasesWhenEnabled() {
        AiControlSettings settings = settings("Guide", "", "Show visitors around", EnumSet.of(AiActionType.MOVE_TO));

        AiDecision accepted = AiDecisionParser
                .parse("{\"actions\":[{\"type\":\"MOVE_TO\",\"target\":\"nearby_location_2\"}]}", settings);
        AiDecision arbitrary = AiDecisionParser
                .parse("{\"actions\":[{\"type\":\"MOVE_TO\",\"target\":\"world_spawn\"}]}", settings);

        assertEquals(AiActionType.MOVE_TO, accepted.actions().getFirst().type());
        assertEquals("nearby_location_2", accepted.actions().getFirst().target());
        assertEquals(AiActionType.DO_NOTHING, arbitrary.actions().getFirst().type());
    }

    @Test
    void dropItemRequiresSlotAlias() {
        String response = "{\"actions\":[{\"type\":\"DROP_ITEM\",\"target\":\"inventory_slot_4\"}]}";

        AiDecision accepted = AiDecisionParser.parse(response, AiControlSettings.defaults());
        AiDecision invalidTarget = AiDecisionParser
                .parse("{\"actions\":[{\"type\":\"DROP_ITEM\",\"target\":\"diamond\"}]}", AiControlSettings.defaults());

        assertEquals(AiActionType.DROP_ITEM, accepted.actions().getFirst().type());
        assertEquals(AiActionType.DO_NOTHING, invalidTarget.actions().getFirst().type());
    }

    @Test
    void harvestNeedsExplicitCapabilityButNoTarget() {
        String response = "{\"actions\":[{\"type\":\"HARVEST\"}]}";
        AiControlSettings enabled = AiControlSettings.defaults().toggle(AiActionType.HARVEST);

        assertEquals(AiActionType.HARVEST, AiDecisionParser.parse(response, enabled).actions().getFirst().type());
        assertEquals(AiActionType.DO_NOTHING,
                AiDecisionParser.parse(response, AiControlSettings.defaults()).actions().getFirst().type());
        assertEquals(AiActionType.DO_NOTHING,
                AiDecisionParser.parse(response, enabled.toggle(AiActionType.HARVEST)).actions().getFirst().type());
    }

    @Test
    void harvestAcceptsAnOptionalResourceTarget() {
        AiControlSettings enabled = AiControlSettings.defaults().toggle(AiActionType.HARVEST);

        AiDecision accepted = AiDecisionParser
                .parse("{\"actions\":[{\"type\":\"HARVEST\",\"target\":\"all_ores\"}]}", enabled);
        AiDecision invalid = AiDecisionParser
                .parse("{\"actions\":[{\"type\":\"HARVEST\",\"target\":\"iron ore!\"}]}", enabled);

        assertEquals(AiActionType.HARVEST, accepted.actions().getFirst().type());
        assertEquals("all_ores", accepted.actions().getFirst().target());
        assertEquals(AiActionType.DO_NOTHING, invalid.actions().getFirst().type());
    }

    @Test
    void oldMineBlocksCallsBecomeHarvest() {
        AiControlSettings enabled = AiControlSettings.defaults().toggle(AiActionType.HARVEST);

        AiDecision decision = AiDecisionParser
                .parse("{\"actions\":[{\"type\":\"MINE_BLOCKS\",\"target\":\"trees\"}]}", enabled);

        assertEquals(AiActionType.HARVEST, AiActionType.fromModel("mine_blocks"));
        assertEquals(AiActionType.HARVEST, decision.actions().getFirst().type());
        assertEquals("trees", decision.actions().getFirst().target());
    }

    @Test
    void rememberLocationRequiresCapabilityAndName() {
        String valid = """
                {"actions":[{"type":"REMEMBER_LOCATION","name":"Town/Market"}]}
                """;
        AiControlSettings enabled = AiControlSettings.defaults().toggle(AiActionType.REMEMBER_LOCATION);

        assertEquals(AiActionType.DO_NOTHING,
                AiDecisionParser.parse(valid, AiControlSettings.defaults()).actions().getFirst().type());
        assertEquals(AiActionType.REMEMBER_LOCATION,
                AiDecisionParser.parse(valid, enabled).actions().getFirst().type());
        assertEquals("Town/Market", AiDecisionParser.parse(valid, enabled).actions().getFirst().locationName());
        assertEquals(AiActionType.DO_NOTHING, AiDecisionParser.parse("""
                {"actions":[{"type":"REMEMBER_LOCATION","name":""}]}
                """, enabled).actions().getFirst().type());
        assertEquals(AiActionType.DO_NOTHING, AiDecisionParser.parse("""
                {"actions":[{"type":"REMEMBER_LOCATION"}]}
                """, enabled).actions().getFirst().type());
    }

    private static AiControlSettings settings(String identity, String behaviour, String goal,
            EnumSet<AiActionType> actions) {
        return new AiControlSettings(identity, behaviour, "", goal, "", actions, true, true, false, false, false);
    }

    @Test
    void moveToAcceptsLocationNamesAndExplainsInvalidTargets() {
        AiControlSettings settings = settings("Guide", "", "Show people around", EnumSet.of(AiActionType.MOVE_TO));
        AiTargetSnapshot.Builder builder = AiTargetSnapshot.builder();
        builder.bindLocation("nearby_location_1", new org.bukkit.Location(null, 5, 64, 5));
        builder.synonym("market", "nearby_location_1");
        AiTargetSnapshot snapshot = builder.build();

        AiParseResult<AiDecision> byName = AiDecisionParser
                .parseDetailed("{\"actions\":[{\"type\":\"move_to\",\"target\":\"Market\"}]}", settings, snapshot);
        AiParseResult<AiDecision> unknown = AiDecisionParser
                .parseDetailed("{\"actions\":[{\"type\":\"move_to\",\"target\":\"castle\"}]}", settings, snapshot);

        assertEquals("nearby_location_1", byName.value().actions().getFirst().target());
        String rejection = unknown.outcomes().getFirst().rejection();
        org.junit.jupiter.api.Assertions.assertTrue(rejection.contains("castle"), rejection);
        org.junit.jupiter.api.Assertions.assertTrue(rejection.contains("nearby_location_1"), rejection);
    }

    @Test
    void enterVehicleNeedsAListedVehicleAndExitNeedsNoTarget() {
        AiControlSettings settings = settings("Ferryman", "", "", EnumSet.of(AiActionType.ENTER_VEHICLE));
        AiTargetSnapshot snapshot = new AiTargetSnapshot(Map.of("nearby_vehicle_1", UUID.randomUUID()), Map.of(),
                Map.of());

        AiParseResult<AiDecision> listed = AiDecisionParser.parseDetailed(
                "{\"actions\":[{\"type\":\"enter_vehicle\",\"target\":\"nearby_vehicle_1\"}]}", settings, snapshot);
        AiParseResult<AiDecision> unlisted = AiDecisionParser.parseDetailed(
                "{\"actions\":[{\"type\":\"enter_vehicle\",\"target\":\"nearby_vehicle_2\"}]}", settings, snapshot);
        AiParseResult<AiDecision> entity = AiDecisionParser.parseDetailed(
                "{\"actions\":[{\"type\":\"enter_vehicle\",\"target\":\"nearby_entity_1\"}]}", settings, snapshot);
        AiParseResult<AiDecision> missing = AiDecisionParser
                .parseDetailed("{\"actions\":[{\"type\":\"enter_vehicle\"}]}", settings, snapshot);
        AiParseResult<AiDecision> exit = AiDecisionParser.parseDetailed("{\"actions\":[{\"type\":\"exit_vehicle\"}]}",
                settings, snapshot);

        assertEquals(AiActionType.ENTER_VEHICLE, listed.value().actions().getFirst().type());
        assertEquals("nearby_vehicle_1", listed.value().actions().getFirst().target());
        org.junit.jupiter.api.Assertions
                .assertTrue(unlisted.outcomes().getFirst().rejection().contains("nearby_vehicle_1"));
        org.junit.jupiter.api.Assertions.assertFalse(entity.outcomes().getFirst().isAccepted());
        org.junit.jupiter.api.Assertions.assertFalse(missing.outcomes().getFirst().isAccepted());
        // Allowing enter_vehicle also allows getting back out.
        assertEquals(AiActionType.EXIT_VEHICLE, exit.value().actions().getFirst().type());
    }

    @Test
    void disabledActionIsRejectedWithAReason() {
        AiControlSettings settings = settings("Guard", "", "", EnumSet.of(AiActionType.SAY));
        AiParseResult<AiDecision> parsed = AiDecisionParser
                .parseDetailed("{\"actions\":[{\"type\":\"follow\",\"target\":\"triggering_player\"}]}", settings);

        org.junit.jupiter.api.Assertions.assertTrue(parsed.outcomes().getFirst().rejection().contains("cannot use"));
    }

    @Test
    void fourthActionIsMarkedAsOverTheResponseLimit() {
        AiParseResult<AiDecision> parsed = AiDecisionParser.parseDetailed("""
                {"actions":[{"type":"SAY","text":"1"},{"type":"PLAY_ANIMATION","animation":"wave"},
                  {"type":"PLAY_ANIMATION","animation":"jump"},{"type":"PLAY_ANIMATION","animation":"stand"}]}
                """, AiControlSettings.defaults());

        assertEquals(AiDecisionParser.OVER_LIMIT_REJECTION, parsed.outcomes().get(3).rejection());
    }

    @Test
    void acceptsItemAndAmountForContainerTransfers() {
        AiControlSettings interact = settings("Caretaker", "", "", EnumSet.of(AiActionType.INTERACT));

        AiDecision decision = AiDecisionParser.parse("""
                {"actions":[
                  {"type":"INTERACT","target":"take_from_container_1","item":"Oak Log","amount":12},
                  {"type":"INTERACT","target":"store_in_container_2","item":"minecraft:iron_ingot"},
                  {"type":"INTERACT","target":"take_from_container_1","item":"coal","amount":"all"}
                ]}
                """, interact);

        assertEquals(List.of("oak_log", "iron_ingot", "coal"),
                decision.actions().stream().map(AiDecision.Action::item).toList());
        assertEquals(12, decision.actions().get(0).amount());
        assertNull(decision.actions().get(1).amount());
        assertNull(decision.actions().get(2).amount());
    }

    @Test
    void rejectsItemOutsideContainersAndBadAmounts() {
        AiControlSettings interact = settings("Caretaker", "", "", EnumSet.of(AiActionType.INTERACT));

        AiParseResult<AiDecision> result = AiDecisionParser.parseDetailed("""
                {"actions":[
                  {"type":"INTERACT","target":"nearby_lever_1","item":"oak_log"},
                  {"type":"INTERACT","target":"take_from_container_1","item":"oak_log","amount":0},
                  {"type":"INTERACT","target":"take_from_container_1","amount":5},
                  {"type":"INTERACT","target":"take_from_container_1","item":"oak log!!"}
                ]}
                """, interact);

        assertEquals(AiActionType.DO_NOTHING, result.value().actions().getFirst().type());
        assertEquals(4, result.outcomes().stream().filter(outcome -> !outcome.isAccepted()).count());
    }

    @Test
    void startRouteResolvesAssignedRoutesByKeyOrNameAndRejectsOthers() {
        AiControlSettings settings = settings("Guard", "", "", EnumSet.of(AiActionType.START_ROUTE));
        AiTargetSnapshot.Builder builder = AiTargetSnapshot.builder();
        builder.bindRoute("village/night_patrol", "Night Patrol");
        builder.bindRoute("market_loop", "Market Loop");
        AiTargetSnapshot snapshot = builder.build();

        AiDecision byKey = AiDecisionParser.parseDetailed("""
                {"actions":[{"type":"START_ROUTE","route":"village/night_patrol"}]}
                """, settings, snapshot).value();
        assertEquals("village/night_patrol", byKey.actions().getFirst().target());

        AiDecision byName = AiDecisionParser.parseDetailed("""
                {"actions":[{"type":"START_ROUTE","route":"Market Loop"}]}
                """, settings, snapshot).value();
        assertEquals("market_loop", byName.actions().getFirst().target());

        AiDecision resume = AiDecisionParser.parseDetailed("""
                {"actions":[{"type":"START_ROUTE"}]}
                """, settings, snapshot).value();
        assertEquals(AiActionType.START_ROUTE, resume.actions().getFirst().type());
        assertNull(resume.actions().getFirst().target());

        AiParseResult<AiDecision> unknown = AiDecisionParser.parseDetailed("""
                {"actions":[{"type":"START_ROUTE","route":"someone_elses_route"}]}
                """, settings, snapshot);
        String rejection = unknown.outcomes().getFirst().rejection();
        assertEquals(true, rejection.contains("market_loop") && rejection.contains("village/night_patrol"), rejection);
    }
}
