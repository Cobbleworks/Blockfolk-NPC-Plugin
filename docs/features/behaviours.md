# Behaviour routines

Behaviour routines connect an event to an ordered row of up to seven actions. Actions run from left to right.

## Events

The standard editor provides these triggers:

- lifecycle: **On Spawn**, **On Loop**, and **On Death**;
- players: **On Left-Click**, **On Right-Click**, **On Player Approach**, and **On Player Leaves**;
- combat and health: **On Damage Taken**, **On Nearby Aggression**, **On Low Health**, **On Heal**, **On Combat Entered**, and **On Combat Exited**;
- world: **On Entity Nearby**, **On Nearby NPC**, **On Drop Item**, and **On Receive Item**;
- time: **At Night**, **At Morning**, **At Noon**, **At Afternoon**, and **At Evening**.

**On Loop** runs its actions in a loop for as long as the NPC is alive: once the last action is done, the row starts again from the first one a second later. It pauses while the NPC's chunk is unloaded and starts again from the first action when the NPC is loaded again. Older versions called it **On Idle**; stored routines keep working.

**On Left-Click** and **On Right-Click** actions run to the end before the NPC reacts to the same player's next click; other players can still click it meanwhile. Clicking an NPC that is still busy with your last click shows "*Name* is busy right now." above the hotbar instead of starting the actions again, so dialogs and questions are not repeated. If a click's actions are still not done after two minutes, the NPC takes that player's clicks again.

Each time event runs once when its day period begins, for every active NPC in that world:

| Event | Starts | World time |
| --- | --- | --- |
| At Night | 00:00 | 18000 |
| At Morning | 05:00 | 23000 |
| At Noon | 10:00 | 4000 |
| At Afternoon | 14:00 | 8000 |
| At Evening | 19:00 | 13000 |

A Minecraft day lasts 20 minutes, so each period lasts about four minutes. When time jumps forward by less than half a day, for example by sleeping, every period start that was passed still fires; larger jumps fire nothing. Presets saved with **At Sunrise** or **At Sunset** load those actions into **At Morning** and **At Evening**.

Nearby chat is configured from the AI menu rather than shown as a deterministic behaviour row.

**On Damage Taken** runs when an NPC takes damage from an entity or the environment. When an attacker is known, actions receive that entity as their trigger, and AI Trigger includes its name and the damage amount in the event context. Saved **On NPC Attacked** actions are moved before existing damage actions when the preset loads. A row holds seven actions; if the combined routines exceed that limit, the server logs a warning and saves a copy of the original preset with a `.pre-damage-merge.bak` suffix.

**On Nearby Aggression** runs when another living entity, including an animal, player, or NPC, takes damage or is hit by an entity within eight blocks. The victim is the action trigger; AI Trigger receives the victim, damage amount, and attacker when known. Cancelled damage events do not trigger it. Like **On Entity Nearby** and **On Nearby NPC**, it needs the NPC to see the victim or attacker unless they are within the awareness range; see [Perception](#perception).

**On Combat Exited** tells AI Trigger why the fight ended: the NPC defeated its opponent, the opponent died to someone else, got away, or could not be reached, the NPC escaped while fleeing, combat was stopped by an action or new fight options, or the NPC died. When the opponent dies and another recent attacker is in reach, the NPC turns to it without leaving combat.

**On Receive Item** and **On Drop Item** tell AI Trigger which items moved, how many, and how: picked up from the ground, put in or taken out by a player, mined, harvested or planted, taken from or stored in a container or a player's inventory, dropped, or emptied into nearby containers.

**On Entity Nearby** ignores Blockfolk NPCs. Use **On Nearby NPC** for them: it runs when another Blockfolk NPC comes within eight blocks, with that NPC as the action trigger. It only runs while a player is within `ai-control.npc-conversations.player-range` (32 blocks by default); NPCs that were already standing together fire it once a player arrives. After it fires for two NPCs, neither fires it for the other again until `ai-control.npc-conversations.cooldown-seconds` has passed, so two NPCs meeting at the same moment do not both react. Combined with AI Trigger and **Respond to Nearby NPCs**, it starts [conversations between NPCs](./ai-behaviour.md#conversations-between-npcs).

### Perception

NPCs notice what is close or in sight. Within `perception.awareness-range` (4 blocks by default) they notice everything, as if hearing footsteps through a door. Beyond it they need a clear line of sight, so an NPC behind a wall or on another floor is not noticed until it comes into view. This applies to **On Entity Nearby**, **On Nearby NPC**, **On Nearby Aggression**, the nearby players, NPCs, and entities listed to AI, and who hears an NPC speak in a [conversation between NPCs](./ai-behaviour.md#conversations-between-npcs). Glass and other solid blocks block sight. **On Player Approach**, **On Player Leaves**, and **Respond to Nearby Chat** keep their plain ranges.

```yaml
perception:
  line-of-sight: true
  awareness-range: 4
```

Set `line-of-sight` to `false` to let NPCs notice everything in range, also through walls.

## Actions

| Group | Available actions |
| --- | --- |
| Dialogue & scripting | Send Dialog, Show Holo Dialog, Ask Question, Console Command, AI Trigger, Wait |
| Movement | Set Route, Resume/Pause Route, Turn Around, Set Walk Speed, Move To, Teleport To, Follow, Unfollow |
| World & inventory | Interact, Harvest, Take from Inventory, Show Inventory, Give Item, Open Shop |
| Combat | Start Combat, Change Fight Options |
| Animation | Sleeping, Swimming, Fall Flying, Standing, Sneaking, Sitting, Wave, Jump |
| Scenes | Start Scene, Stop Scene, Next Beat, Player Task (in scene beats only) |

**Move To** pauses the rest of its action sequence until the NPC arrives. If it cannot arrive, the sequence continues after 30 seconds.

**Open Shop** opens the chosen shared [shop](./shop.md) in the vanilla trading screen for the triggering player. It does nothing on triggers without a player.

**Take from Inventory** moves as much as will fit from the first non-empty slot in the nearest eligible inventory into the NPC's inventory. It checks containers such as chests and barrels up to three blocks away along each axis and players within four blocks. Any nearby player can be selected, regardless of who triggered the action. If the closest inventory is empty, the action stops there. Dropped items are collected separately through the **Item Pickup** setting.

**Give Item** hands an item to someone or drops it. It opens an editor with three settings:

- **Item** switches between **Everything it carries** and choosing an item from your inventory with a left-click. A plain item stands for its type. An item with a name, enchantments, or other data is given exactly as it is. Shift-click **Item** to type an item name.
- **Amount:** how many to give, up to 999 (not shown for **Everything it carries**).
- **To:** **Whoever triggered it** (the player or NPC that triggered the row, else the nearest player), **Drop on the ground**, or, in a scene, another role's NPC.

The NPC first uses matching items from its own inventory and creates whatever it lacks, so the recipient always gets the full amount. The NPC turns to the recipient and shows the item in its hand for a second. It then swings its arm, the item flies across, and it lands in the recipient's inventory, or at their feet if the inventory is full. An NPC recipient runs its **On Receive Item** behaviour, and the giver runs **On Drop Item** for anything that left its inventory. The next action in the row waits until the item has changed hands. If there is no recipient (for example, no player nearby, or the scene role is not cast), nothing is given.

**Everything it carries** with **Drop on the ground** works like the old **Drop Inventory** action: the NPC puts what fits into chests and other containers within three blocks, and drops the rest. Existing **Drop Inventory** actions become this setting automatically.

**Console Command** uses a command block icon. Selecting it prompts for a command without the leading slash, which runs as the server when the action triggers.

**Harvest** collects the valuable blocks around the NPC: crops and ores.

- **Crops:** it collects mature crops within three blocks horizontally and plants seeds from the NPC's inventory on nearby empty farmland. It also plants nether wart on empty soul sand. Each planting uses one item from that inventory. Melon and pumpkin stems are planted only where an adjacent fruit space can remain open. Harvest collects their fruit and leaves the stems in place.
- **Ores:** it mines ores (overworld, deepslate and nether), ancient debris and amethyst clusters within three blocks horizontally, from the NPC's feet up to three blocks above. It never digs below the NPC. Drops are worked out with the item in the NPC's main hand, as for a player: give it a pickaxe, and Fortune or Silk Touch apply. A block that would drop nothing with that item, or whose drops no longer fit the inventory, is left in place.

Everything collected goes into the NPC's inventory. Crop drops that do not fit fall nearby.

Left-click an action to replace it and right-click to remove it. Middle-click an action to change its settings without picking it again; each action's tooltip says what middle-click does:

| Action | Middle-click |
| --- | --- |
| Send Dialog, Show Holo Dialog, Run Console Command, Wait, AI Trigger | opens a text box that already holds the current text, command, seconds, or prompt |
| Give Item, Change Fight Options, Player Task | opens its editor with the current settings |
| Set Route | gives you the route wand to edit that route or zone in the world; drop the wand to return to the actions |
| Move To, Teleport To | gives you the selector compass to pick another spot |
| Set Walk Speed, Use Ability, Open Shop, Start Scene, Stop Scene | opens the list to choose another speed, ability, shop, or scene |
| Start Combat (scene rows only) | opens the list to choose another target |
| Ask Question | opens the question editor, like left-click |

Back or Cancel leaves the action unchanged and returns to its row. Actions without settings, such as poses, ignore middle-click. Middle-click works in event rows, variant rows, and scene rows; waypoint actions and question answers still use left-click to replace.

Shift-left-click an event row to copy it; shift-right-click another compatible row to paste.

<div class="screenshot-grid">
  <img src="../screenshots/screenshot-behaviour-menu.jpeg" alt="NPC event behaviour editor">
  <img src="../screenshots/screenshot-behaviour-action-select.jpeg" alt="Behaviour action selection menu">
</div>

## Questions

**Ask Question** displays a prompt with up to four distinct answers. Each answer and the cancel/timeout path can have its own action branch. A branch supports up to seven actions and cannot contain another question. The global question timeout is configured in [`config.yml`](/reference/configuration).

<div class="screenshot-grid">
  <img src="../screenshots/screenshot-question-editor.jpeg" alt="The editor for Elin’s question and its answer branches">
  <img src="../screenshots/screenshot-question-dialog.jpeg" alt="Elin’s question as players see it in Minecraft">
</div>

To set a **Move To** destination in a question branch, right-click a block with the selector compass or choose a saved location from its chat link.

## Abilities

**Use Ability** opens a selector from the shared [Abilities](/features/abilities) library. It casts the selected ability or arms its **On Next Attack** charge. This action works in event routines, scene roles, waypoint actions, and question branches. Delayed casts wait before the next action; instant casts and charges continue immediately. NPC-centred abilities can cast without an opponent. Targeted spells use a valid combat opponent, triggering actor, or nearby selected target. Casts respect the ability's cooldown.

## Dialog timing

Dialog line duration is calculated at 12 characters per second with a minimum of three seconds.

## Scenes

[Scenes](/features/scenes) let several NPCs act together, beat by beat: in each beat every role plays its actions at the same time, then the next beat starts. **Next Beat** moves a scene on, for example when a player talks to an NPC. **Start Scene** and **Stop Scene** start or end a scene from any routine, waypoint, or question branch.

## Waypoint actions

Route points may have their own action row. Right-click a point while using the route editor to configure actions that run when that waypoint is reached.
