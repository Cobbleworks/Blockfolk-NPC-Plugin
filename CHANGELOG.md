# Changelog

Notable changes to Blockfolk are documented in GitHub release notes.

<!--
How to maintain this file (for people and AI assistants):

- Everything under [Unreleased] becomes the GitHub release notes of the next
  version. On release the section is copied into the release and then emptied
  again, so it only ever holds changes made since the last release.
- Add an entry in the same change that adds the feature or fix. Do not wait
  until release time.
- Write for server admins and players, not developers: say what changed in
  the game or menus and how to use it. Name menus, buttons, actions, and
  commands in **bold** or `code` as they appear in game. Mention storage keys
  and file names (e.g. `combat.attack-damage`, `routes.yml`) when settings
  are saved somewhere new, and say what happens to existing data on load.
- Lead with a short bold summary sentence for larger items, then the details.
  Fixes describe what went wrong before and what happens now.
- Use ### Added (new features), ### Changed (changed behaviour, renames,
  removals, performance), and ### Fixed (bugs). Create a heading only when it
  gets its first entry, and keep them in that order.
- If a later change in the same cycle revises an unreleased feature, edit
  its existing entry instead of adding a second one. Never list an entry
  twice, and never re-add entries that were already released.
- Leave out internal-only work (refactors, tests, formatting) unless it
  changes something users notice.
-->

## [Unreleased]

### Added

- **Leap lets NPCs jump at an opponent and strike on landing.** In `/bf abilities`, choose **Shape → Dash → Movement → Leap** and set **Landing Radius**. The target has 0.6 seconds of flight time to dodge the marked spot. Walls and low ceilings can block the jump. Rush, Blink and Leap each keep their own settings. Existing dashes use Rush and existing blinks keep Blink. Leap saves `leap: true` and `landing-radius` in `abilities.yml`.

- **Presets can have several skins, and each variant wears one of them at random.** Clicking **Skin** in the preset editor now opens a text box instead of a chat prompt, so long URL lists are no longer cut off by the chat limit. Enter one HTTPS image URL or Minecraft texture hash per line (commas also work), up to 32; leave it empty for the default skin. Every variant without its own skin picks one and keeps it across restarts and respawns. Adding a skin moves only some variants onto it, and removing one re-picks only the variants that wore it. Skins already in the list are not sent to MineSkin again. The **Create NPC** dialog takes several skins the same way. A variant's **Skin** button shows which preset skin it wears, such as **From preset (skin 2 of 3)**, and **Detach as New NPC** keeps the skin the variant wears. Presets with one skin are saved as before; a preset with several stores them as a `skins` list in its `definitions/*.yml` file.

- **Middle-click an action to edit its settings instead of replacing it.** This works in NPC behaviour rows, variant rows, and scene rows (beats, wrap-up, and **While Active** reactions). Dialog lines, console commands, **Wait** seconds, and **AI Trigger** prompts open in a text box that already holds the current text. **Give Item**, **Change Fight Options**, and **Player Task** open their editors with the current settings. **Set Route** hands you the route wand to edit that route's points or zone's corners in the world; dropping the wand brings you back to the actions. **Move To** and **Teleport To** give you the selector compass again. **Set Walk Speed**, **Use Ability**, **Open Shop**, **Start Scene**, **Stop Scene**, and **Start Combat** in scenes go straight to their list. Back or Cancel leaves the action as it was and returns to the row. Each action's tooltip shows what middle-click does. Middle-clicking an action a variant inherits from its preset gives the variant its own row only once you change something.

- **Routes have a mode: Auto, Loop, Back and forth, Once, or There and back.** Shift-left-click a route in the **Routes** menu to change it. **Once** walks from **Start** to **End** and stops; **There and back** walks to **End** and back to **Start** and stops. Neither needs **Pause Route** or **Turn Around** actions. While holding the route editor shard, the ends are labelled **Start** and **End**, and right-clicking into the air swaps them (on a **Loop**, it reverses the direction). **Set Route** or **Resume Route** walks a finished route again, and **Turn Around** walks it back the other way. In scenes, **Set Route** on a **Once** or **There and back** route holds the row until the walk is done, and waypoint actions on the way still run. The mode is saved as `mode` (and `reverse`) under the route in `routes.yml`; existing routes have neither and stay **Auto**, which works as before.

### Changed

- **A scene role is now played by one NPC instance, the free one nearest to the scene, instead of every instance of that NPC.** Before, all instances of a preset played the role together, so variants in different places ran the same actions and walked the same routes on top of each other. The scene's place is the centre of its **Player enters the area** area while that trigger is on, otherwise the player or NPC that started it, otherwise the instance closest to a player online in that world. A busy instance is passed over for the next nearest free one. Existing scenes need no changes. If several NPCs should act together, give each its own preset and role.
- **An NPC that stands on a route point when Set Route starts the route now sets off from that point.** Before, the point's actions ran immediately. A **Pause Route** there stopped the NPC on the spot, so an "A to B and back to A" walk needed two routes. Now a single A–B route with **Pause Route** on A walks to B, comes back, and stops at A. The same applies to scene walks: an NPC that starts on the route's **Pause Route** point now walks there and back instead of ending the walk at once. NPCs that spawn onto their route behave as before.
- **Cancel** in the **AI Trigger** prompt now returns to the menu you came from instead of closing it.
- **Take Item** is now **Take from Inventory**. The tooltip explains that the NPC takes up to one stack from the nearest container or player inventory.
- **Drop Inventory is now Give Item, which hands items to players and NPCs or drops them.** Left-click **Item** to switch between **Everything it carries** and choosing an item from your inventory. Shift-click **Item** to type an item name. The shared item picker shows a light gray dye icon when no item is selected. Set the **Amount** (up to 999) and choose where it goes under **To** (**Whoever triggered it**, **Drop on the ground**, or another role's NPC in a scene). The NPC uses matching items it carries first and creates the rest, so the recipient always gets the full amount. Before handing over, the NPC turns to the recipient and holds the item for a second. It then swings its arm and the item flies across into the recipient's inventory, or lands at their feet if it is full. NPC recipients run **On Receive Item**, and the next action waits until the item has arrived. Existing **Drop Inventory** actions keep working unchanged: they become **Everything it carries** with **Drop on the ground**, which still fills nearby containers first and drops the rest.
- **Use Ability** now always casts abilities that need a target, which makes it reliable for showing effects in scenes. When no opponent, triggering player, or hunt target is valid and in range, the NPC aims at the nearest NPC, animal, or mob within 32 blocks instead (players only if nothing else is around). That stand-in is only damaged if the NPC is allowed to attack it, so friendly NPCs and protected entities just see the effect. A delayed cast from **Use Ability** also no longer fizzles when its target moves out of sight; only entities the ability may hit take damage.
- **Scenes now put back the walk speed, fight options, and pose they changed.** Before, **Set Walk Speed** and **Change Fight Options** in a beat stayed on the NPC after the scene until something else changed them. Now the NPC gets back what it had before the scene, and stops a **Follow** the scene started. An NPC without **Wrap-Up** actions also faces the way it did and sits, sleeps, or stands as before once it is back. With wrap-up actions, speed, fight options, and Follow are put back just before they run, so to keep a change after the scene, move that action into the **Wrap-Up**. A **Set Route** in a scene still assigns the route for afterwards.

### Fixed

- A **Player Task** set to **Defeat Mobs or NPCs** with an NPC or scene role as its **Enemy** now counts every death of that NPC. Before, only a kill by the task's own player counted, so the scene got stuck when a guard, a mob, another player, or a fall killed the NPC first. Deaths also count while the task's player is offline or before anyone has taken the task. Mobs still have to be killed by the player.
- Clicking an NPC repeatedly no longer runs its **On Right-Click** or **On Left-Click** actions once per click, which showed the same dialog lines and questions several times. The NPC now finishes a click's actions before it reacts to the same player's next click, and clicking it again meanwhile shows "*Name* is busy right now." above the hotbar. Other players can still click the NPC in the meantime. If a click's actions are still not done after two minutes, the NPC takes that player's clicks again.
- **On Loop** actions no longer stop for good once players move away. Before, an NPC whose chunk unloaded lost its loop and only got it back when it respawned or the server restarted, so ambient NPCs (a cheering crowd, someone crouching now and then) went still over time. Now the loop starts again from its first action within a second of the NPC being loaded again, without running **On Spawn** again.
- An NPC that unloads during a **Move To** now continues with the actions after it once it is loaded again. Before, the rest of the row was lost, and if that happened in **On Spawn**, its **On Loop** actions never started.
- An NPC stopped with **Pause Route** now stays paused when its chunk unloads and loads again. Before, it forgot the pause once players moved away and walked on by itself when they came back. **Resume Route**, **Set Route**, or a respawn still ends the pause.
- NPCs now keep their place on a route when their chunk unloads and loads again. Before, an NPC that had finished a **Once** or **There and back** route walked it again when players came back, and one on its way rejoined the route at the nearest point. A restart or respawn still starts the walk over.
