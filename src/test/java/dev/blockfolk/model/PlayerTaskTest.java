package dev.blockfolk.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import dev.blockfolk.runtime.PlayerTaskText;

class PlayerTaskTest {

    @Test
    void storedValueRoundTripsIncludingTextWithSeparators() {
        PlayerTask task = new PlayerTask(PlayerTask.Kind.DELIVER, "wheat", "role:farmer", 5, 3,
                "Bring 5 wheat; the mill = hungry 100%");

        PlayerTask loaded = PlayerTask.fromStored(task.storedValue());

        assertEquals(task, loaded);
        assertEquals("Bring 5 wheat; the mill = hungry 100%", loaded.text());
    }

    @Test
    void goToKeepsItsLocationAndRadius() {
        String location = new ActionLocation("world", 10.5, 64.0, -3.5).serialize();
        PlayerTask task = new PlayerTask(PlayerTask.Kind.GO_TO, location, null, 1, 7, null);

        PlayerTask loaded = PlayerTask.fromStored(task.storedValue());

        assertEquals(location, loaded.target());
        assertEquals(7, loaded.radius());
        assertNull(loaded.text());
    }

    @Test
    void valuesAreClampedAndUnknownKindsFallBackToTalk() {
        PlayerTask task = PlayerTask.fromStored("kind=fly;amount=0;radius=999");

        assertEquals(PlayerTask.Kind.TALK, task.kind());
        assertEquals(1, task.amount());
        assertEquals(PlayerTask.MAX_RADIUS, task.radius());
        assertEquals(PlayerTask.MAX_TEXT_LENGTH,
                new PlayerTask(PlayerTask.Kind.TALK, null, null, 1, 3, "x".repeat(100)).text().length());
    }

    @Test
    void tasksWithoutATargetAreNotSetUp() {
        assertTrue(PlayerTask.defaults().isComplete());
        assertTrue(new PlayerTask(PlayerTask.Kind.KILL, null, null, 3, 3, null).isComplete());
        assertFalse(new PlayerTask(PlayerTask.Kind.DELIVER, null, null, 3, 3, null).isComplete());
        assertFalse(new PlayerTask(PlayerTask.Kind.USE_BLOCK, null, null, 1, 3, null).isComplete());
    }

    @Test
    void changingTheKindClearsTheTarget() {
        PlayerTask task = new PlayerTask(PlayerTask.Kind.KILL, "zombie", null, 3, 3, null);

        assertNull(task.withKind(PlayerTask.Kind.DELIVER).target());
        assertEquals("zombie", task.withKind(PlayerTask.Kind.KILL).target());
    }

    @Test
    void npcReferencesAreReadByPrefix() {
        assertEquals("bandit", PlayerTask.presetKey("npc:bandit").orElseThrow());
        assertEquals("guard", PlayerTask.roleId("role:guard").orElseThrow());
        assertTrue(PlayerTask.presetKey("role:guard").isEmpty());
        assertTrue(PlayerTask.roleId(null).isEmpty());
    }

    @Test
    void blockTargetsParseWithAndWithoutTheirType() {
        PlayerTaskText.BlockTarget lever = PlayerTaskText.blockTarget("world|4|70|-12|lever").orElseThrow();

        assertEquals(4, lever.x());
        assertEquals(-12, lever.z());
        assertEquals("Lever at 4, 70, -12", lever.display());
        assertEquals("Block", PlayerTaskText.blockTarget("world|1|2|3").orElseThrow().name());
        assertTrue(PlayerTaskText.blockTarget("world|1|x|3").isEmpty());
        assertEquals("Zombie Villager", PlayerTaskText.pretty("minecraft:zombie_villager"));
    }

    @Test
    void exactDeliveryItemsKeepTheirEncodedItem() {
        String target = PlayerTask.EXACT_ITEM_PREFIX + "AbC-_09xyz";
        PlayerTask task = new PlayerTask(PlayerTask.Kind.DELIVER, target, null, 2, 3, null);

        PlayerTask loaded = PlayerTask.fromStored(task.storedValue());

        assertEquals(target, loaded.target());
        assertEquals("AbC-_09xyz", PlayerTask.exactItemData(loaded.target()).orElseThrow());
        assertTrue(PlayerTask.exactItemData("wheat").isEmpty());
        assertTrue(loaded.isComplete());
    }

    @Test
    void onlyDefeatTasksNamingAnNpcCountAnyDeath() {
        assertTrue(new PlayerTask(PlayerTask.Kind.KILL, "npc:guard", null, 1, 3, null).defeatsNpc());
        assertTrue(new PlayerTask(PlayerTask.Kind.KILL, "role:bandit", null, 1, 3, null).defeatsNpc());
        assertFalse(new PlayerTask(PlayerTask.Kind.KILL, "zombie", null, 1, 3, null).defeatsNpc());
        assertFalse(new PlayerTask(PlayerTask.Kind.KILL, null, null, 1, 3, null).defeatsNpc());
        assertFalse(new PlayerTask(PlayerTask.Kind.TALK, null, "npc:guard", 1, 3, null).defeatsNpc());
    }
}
