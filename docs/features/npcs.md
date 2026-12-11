# NPCs & variants

NPC administration starts in the preset browser opened by `/bf`.

## Create and organize presets

Create a preset with `/bf create <name>` or from the browser. Commands refer to a preset by its current name, and names must be unique. Behind the scenes each preset also keeps a stable key from the name it was created with, so routes, scenes, and quests stay linked after a rename. Duplicate a preset with `/bf npc <name> duplicate <new name>`. The browser supports paging.

The creation dialog sets the starting values: name, optional skins (HTTPS image URLs or Minecraft texture hashes, one per line; with several, each variant gets one at random), HP and dropped XP (each up to 200 here; the editor allows more later), a basic combat reaction (**Ignore attacks**, **Fight back**, **Flee**, or **Hunt hostile mobs**), respawn time, and the pickup, name, look-at and push toggles.

![The preset creation dialog with initial health, appearance, and behaviour settings](../screenshots/screenshot-npc-create.jpeg)

To customize the preset order, click **Blockfolk Overview** at the bottom of the preset browser. In **Reorder NPC Presets**, pick up and drop preset icons into their desired positions, then choose **Save Order**. The saved order controls the main NPC browser and the NPC folders shown in the route manager.

Opening a preset gives access to:

- display name, skin, and preset spawnpoint;
- NPC properties and name color;
- equipment and loot;
- event behaviour;
- AI behaviour and combat;
- spawning and managing variants.

<div class="screenshot-grid">
  <img src="../screenshots/screenshot-npc-overview.jpeg" alt="Blockfolk NPC preset browser">
  <img src="../screenshots/screenshot-npc-details.jpeg" alt="Blockfolk NPC preset editor">
</div>

## Preset spawnpoint

Select **Preset Spawnpoint** to save your current position. The spawnpoint is used for the first spawn and for combat respawning. Configure it before enabling a non-zero combat respawn time.

## Variants

The preset is the main NPC. Each spawned copy of it is a **variant**. The first visible copy is created with **Spawn NPC**. After that, **Variants** in the editor lists every copy of the preset. **Spawn Here** adds another one at your position, identical to the preset.

A variant is the same character in another place. It shares its identity with the preset (display name, equipment, properties, routes, AI settings, combat, and long-term memories) and can differ in what you set on it:

| Override | What it does |
| --- | --- |
| **Label** | A name only administrators see, such as "North Gate", shown in the variant list instead of "Variant 2". |
| **Skin** | Its own skin URL or texture hash. Shift-right-click the Skin button, or enter `inherit`, to use the preset's skin again. When the preset has several skins, a variant without its own shows which one it wears, such as **From preset (skin 2 of 3)**. |
| **Spawn Point** | Where it stands after restarts and combat respawns. Every variant has its own. |
| **Behaviour** | Its own actions for chosen events, such as a different **On Right-Click** in the village than in the jungle, or an event the preset does not use at all, such as a greeting **On Player Approach** for one market stall only. Events it does not override keep running the preset's actions. To walk a different route here, give the variant its own row with another **Set Route**. |
| **AI Character** | Its own text for any of the five AI Character sections, such as local knowledge about the village. Only available while the preset's AI Behaviour is on. |

![Mira’s two spawned variants, with the main variant marked in the list](../screenshots/screenshot-npc-variants.jpeg)

### Main NPC and finding a variant

One variant is the **main NPC**, which glows and is marked with a ★ in the list: the oldest copy, until you click **Make Main** in another variant's editor. When the main one is removed, the next oldest takes over. Sneak-right-clicking the main NPC in the world opens the preset editor. Sneak-right-clicking any other variant opens that variant's editor, so you always land on the copy you clicked. Click the head at the top of a variant editor to get to the preset editor from there. `/bf npc <name> tp` goes to the main NPC.

Unlabeled variants are listed as **Main** and **Variant 1**, **Variant 2**, and so on, in the order they were spawned.

The **Variants** list shows the variants nearest to you first, with their distance (**12 blocks away**). The closest one says **closest to you**. Variants in other worlds come last, with the world they are in.

Each variant's tooltip shows which skin, behaviour, and AI character it uses. **Reset to Preset** in the variant editor drops its own skin, behaviour rows, and AI Character sections after a confirmation; its label and spawn point stay.

- Left-click opens the variant editor.
- Right-click teleports you to the variant.
- Middle-click moves the variant and its spawn point to you.
- Shift-right-click asks you to confirm removal.

When a preset has exactly one variant:

- shift-left-click **Variants** to teleport to the NPC;
- middle-click it to move the NPC and its respawn location to you.

Combat respawns preserve the variant's UUID, its overrides, and its pending deadline across restarts.

### Variant behaviour

Open **Behaviour** in the variant editor to see the same event rows as the preset's behaviour editor. Each row shows **From preset** until the variant gets its own actions for that event:

- left-click a row's header to give the variant its own row, starting as a copy of the preset's;
- or simply edit, add, or remove an action: the row becomes the variant's own first;
- right-click the header of an own row (it glints) to use the preset's actions again.

Events the preset leaves empty show **Preset does nothing here**: adding an action gives the variant a reaction only it has, while the preset's other variants keep ignoring that event. An own row replaces the preset's row for that event completely; it is not merged with it. An own row with no actions makes the variant do nothing on that event, for example no shop on right-click in one place. Later changes to the preset's row do not reach an own row. Scene reactions still take priority while the variant plays a scene role.

![The East Stall variant overrides On Player Approach and inherits the other event rows](../screenshots/screenshot-variant-behaviour.jpeg)

### Variant AI character

Open **AI Character** in the variant editor to give the variant its own version of any of the five Character sections (Identity, Personality & Behaviour, Goal / Role, Knowledge / Information, Likes & Dislikes), for example knowledge about the village it stands in, or a different job there. The editor starts with the current text, so you can add to it or rewrite it. A section the variant writes itself replaces the preset's for this variant only and glints; an emptied section is left out of its prompt. Shift-right-click a section to use the preset's text again. Saving text identical to the preset's also returns the section to the preset, so later preset edits keep reaching it.

Everything else about the AI (on or off, allowed actions, memory, and chat settings) stays the preset's. The button is greyed out while the preset's AI Behaviour is off.

Short-term memory (recent events and conversations) belongs to each variant, while long-term memories are the preset's and shared. A player who talked to the jungle variant meets the village variant fresh, but it remembers whatever was consolidated into long-term memory.

### Detach as new NPC

When a variant has drifted far enough to be its own character, click **Detach as New NPC** in the variant editor and enter a name. Blockfolk creates a new preset copied from the original, with the variant's skin (the one it wears, not the preset's whole skin list), spawn point, own behaviour rows, and own AI Character sections built in. The original's routes are copied for the new NPC. The new NPC spawns where the variant stands, and the variant is removed.

The new NPC starts with the long-term memories the preset has at that moment but no longer shares new ones. Scene roles, quests, and integrations that target the original preset or the variant's UUID do not carry over. The variant's world must be loaded to detach it.

::: tip When to use a separate preset
Use a variant when the same character should appear in another place, with a different look, spot, reactions, or local knowledge there. If an NPC needs its own name, equipment, or AI settings, make a separate preset by duplicating it or detaching a variant.
:::

## Direct editing

An administrator with `blockfolk.admin` can hold Shift and right-click a spawned Blockfolk NPC to open its preset editor directly. This admin shortcut takes priority over the NPC's normal **On Right-Click** behaviour and BeautyQuests interaction.

## Edit and delete

Click the NPC head in its editor to open NPC properties. Shift-right-click the head to begin deletion. Preset changes are persisted automatically; equipment and the inventory have an explicit **Save & Back** control.

::: warning Integration references
An integration such as BeautyQuests targets a spawned variant, not merely the preset. Removing that variant breaks the external reference even if another copy of the same preset exists.
:::
