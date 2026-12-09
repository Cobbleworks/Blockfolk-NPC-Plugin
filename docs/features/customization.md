# Customization & equipment

## Appearance

The preset editor supports a display name and one or more skins. Clicking **Skin** opens a text box with one HTTPS image URL or Minecraft texture hash per line (commas also separate entries); empty it to use the default skin. External image URLs are resolved through MineSkin; a MineSkin API key is optional but raises the public rate limit. Skins already in the list are not processed again when you add or remove others.

With several skins, every variant that has no skin of its own wears one of them, picked at random. Each variant keeps its pick across restarts and respawns; adding a skin moves only some variants onto the new one, and removing a skin re-picks only the variants that wore it. A preset takes up to 32 skins.

Click the NPC head in the preset editor to open **NPC Properties**, where you can configure:

| Property | Effect |
| --- | --- |
| Pushable | Allows players to move the NPC by colliding with it. |
| Show Name | Displays the name hologram above the NPC. |
| Look at Player | Turns toward the nearest player with a subtle body turn. |
| Item Pickup | Collects nearby item entities into that instance's inventory. Picked-up items always drop when it dies. |
| Board Vehicles | Gets into an empty minecart or boat it walks or stands next to, including while following a route. Off by default. |
| Keep Chunks Loaded | Keeps the chunks around each instance loaded as it moves, so it keeps walking with no player nearby. Off by default. |
| Pose | Standing, Crouching, Sleeping, Sitting, Swimming / Crawling, or Fall Flying. |
| Hold Pose | Keeps the NPC in its pose when it is hit instead of standing up. Off by default. See [Holding a pose](#holding-a-pose). |
| Name Color | The color used for the visible NPC name. |

On/off settings switch with a click; their icon, name color, and tooltip show the current state. Multi-option settings such as Pose and Name Color list every option in their tooltip with a `▶` marker on the current one: left-click selects the next option, right-click the previous one.

The selected pose is saved in the preset, applies to all its instances, and survives respawns and restarts. Sitting bends the legs using an invisible seat; changing poses or deleting the NPC removes that seat. Swimming / Crawling uses the same horizontal player pose, while Fall Flying supplies the elytra-style pose without initiating flight. These options cover all five native poses accepted by Paper's mannequin entity plus mounted sitting. Wave and Jump remain available under behavior **Animations**, which now also includes Sitting.

NPC Properties has two rows: behaviour switches on top; below them the name settings (Show Name, Name Color) and the pose settings (Pose, Hold Pose).

![NPC Properties menu for Mira](../screenshots/screenshot-npc-properties.jpeg)

### Holding a pose

By default, an NPC that takes damage stands up, whatever its pose. Turn on **Hold Pose** to keep it sitting, sleeping, crouching, or in any other pose when it is hit, for example a guard on a bench or a sleeping villager. Hold Pose also keeps a pose that a behaviour action such as Sit or Sleep gave the NPC.

While an NPC holds its pose, combat cannot move it:

- With **Fights Back** or **Hunting** (see [Combat](combat.md#aggression)), it attacks only opponents within its weapon's reach, turning to face them. It does not walk towards an opponent out of reach; it watches them and lets them go after a few seconds. **Hunting** only picks targets already within reach.
- With **Flee**, it stays where it is instead of running away.
- Abilities that move the caster, such as dashes and blinks, have no effect.

Actions you give the NPC still work as usual: a route, **Move To**, **Follow**, or a **Stand** action makes it stand up and move. Hold Pose only stops the NPC from leaving its pose on its own because it was hit.

## Riding minecarts and boats

With **Board Vehicles** on, an NPC climbs into any empty minecart, boat, or raft it touches, whether it is standing idle or walking a route. Seated NPCs (Sitting pose) and NPCs in combat stay put. While riding, the NPC cannot walk: its route, Move To, and Follow wait until the ride ends. The vehicle moves only on powered rails, when pushed, or when a player paddles a boat the NPC shares.

Rides end through the world:

- an **activator rail** that is powered ejects the NPC as the cart passes over it;
- breaking the minecart or boat drops the NPC where it was;
- a server restart or plugin reload puts every NPC back on foot beside its vehicle;
- an AI NPC told to walk somewhere (Move To, Follow, Flee, Return Home, or Start Route) gets out first. Interact keeps it aboard and waits until the target is within reach.

After getting out, a route restarts from the waypoint nearest the drop-off. The NPC waits three seconds before boarding again and never climbs back into the vehicle it just left while it is still within four blocks of it, so a cart stopped at an activator rail does not swallow it again.

With the setting off, minecarts and boats that bump into the NPC no longer scoop it up. AI NPCs can still get in or out on request through the **Enter/Exit Vehicle** capability (see [AI Behaviour](ai-behaviour.md)).

## Keeping chunks loaded

Normally an NPC stops when no player is close enough to keep its chunk loaded: it freezes where it stands and carries on once a player comes back. Turn on **Keep Chunks Loaded** for NPCs that walk long routes or travel far on their own. Each instance of the preset then holds the chunks around itself loaded, and the loaded area moves with it; chunks it leaves behind are released. Chunks ahead are loaded in the background, so a walking NPC does not stall the server.

The setting also keeps the NPC's pathfinding running when no player is within the server's entity activation range. Riding NPCs keep their surroundings loaded too.

How many chunks each NPC keeps loaded is set by `chunk-loading.radius` in `config.yml`: `0` is only its own chunk, `1` (the default) a 3×3 area, up to `3` for 7×7. Every loaded chunk costs server performance, so enable the setting only for presets that need it. Turning it off, deleting the NPC, or a pending respawn releases its chunks.

## Equipment & Inventory

The **Equipment & Inventory** editor stores helmet, chestplate, leggings, boots, main-hand item, and off-hand item, and above them the NPC's inventory. Select **Save & Back** to persist the contents; closing the menu also saves.

![Blockfolk equipment and inventory editor](../screenshots/screenshot-equipment-menu.jpeg)

## Inventory

The four upper rows are the NPC's inventory: 32 slots, eight per row. What you place there is what each instance starts with when it spawns or respawns. At runtime, items the NPC picks up, mines, harvests, takes from containers, or is given land in the first empty slot. Behaviours and AI can use, store, drop, or hand over any of it, including the items you placed.

When the NPC dies, every slot is dropped or kept on its own:

- An item you placed drops at its row's chance, rolled once per slot.
- Anything the NPC gained always drops, whichever row it sits in. If a placed stack grew, the added items always drop and only the original amount rolls.

| Row | Chance for placed items |
| --- | ---: |
| Common | 100% |
| Uncommon | 50% |
| Rare | 25% |
| Legendary | 10% |

Each instance's inventory is saved in `instances.yml`, so it survives restarts. Editing the rows updates spawned instances only in the slots they have not changed since they spawned; slots they emptied, filled, or swapped keep what they hold until the next respawn.

Armor and held items are separate from the inventory and never drop.

Presets saved by earlier versions had a separate temporary inventory. When the plugin loads them, its items move into the first empty inventory slots. The Common row fills first, so they keep dropping on death; any that spill into later rows drop at that row's chance, and the server log names the preset.
