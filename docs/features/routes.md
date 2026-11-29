# Routes

Routes are walking paths owned by individual NPC presets. Depending on the shape you draw, NPCs walk them in a loop or back and forth. [Zones](#zones) are outlined areas NPCs wander around in instead. Open **Routes** in an NPC's menu to manage its routes, or use `/bf routes` to browse routes across NPCs.

## Create a route

1. Open an NPC preset, add a **Set Route** action, then choose **Create Route** and enter a name in chat. Names are unique within that NPC.
2. Blockfolk selects the new route for that action and gives you a unique amethyst-shard route editor.
3. Left-click blocks to add points and shift-right-click points to remove them.
4. Drop the editor shard to save and return to that NPC’s **Behaviour** menu.

All points in one route must be in the same world. Points remain highlighted while editing.

## Point order and shape

Point order comes from the points' positions, not from the order you placed them: it is the shortest line through all of them. It is the same for every NPC, wherever the NPC stands.

Whether the route loops depends on the drawn shape:

- **Closed shapes loop.** When the two ends of the line are about as close together as neighbouring points (at most twice the typical spacing), NPCs walk from the last point back to the first and go round again. A route around a plaza or a block loops.
- **Open shapes walk back and forth.** A street or a path out to a field has its ends far apart. NPCs walk to one end, then turn around and walk the points back.
- Two points always walk back and forth. Three points loop only when they form a rough triangle.

To make an open shape loop, add points across the gap. To make a closed shape walk back and forth, put **Turn Around** on one of its end points.

An NPC joins a route at its nearest point. On a back-and-forth route it heads for the farther end, so it walks as much of the route as it can before turning. If exactly one end point has **Pause Route**, it heads for that end instead and stops there. That is how to make an NPC walk a route once.

If an NPC cannot walk the leg that closes a loop, it walks the points back instead, and keeps doing that while the leg stays blocked. If another leg cannot be reached, it walks to the nearest point it can still reach. After all alternatives fail, it waits before retrying. Blocked legs are tried again after ten minutes.

## Editor preview

While you edit a route, the editor shows how NPCs will walk it:

- Points with actions are orange, and points without are purple. A label above each point with actions shows its number in the walking order and its actions.
- The blue lines between points have green chevrons. Back-and-forth routes have chevrons in both directions, and their end points are labelled **Turns back** or **Pauses here**.
- On a loop, the pink line is the leg from the last point back to the first.
- A faint white line runs from you to the point an NPC standing where you are would join at. A white chevron shows which way it would walk from there.
- **Red** lines are legs a navigator cannot walk, labelled **Unreachable**, **Only walkable one way**, or **Can't close the loop**. While you hold the editor shard, a hidden navigator checks every leg in both directions every few seconds. Legs NPCs failed while walking show up here too. Legs through unloaded chunks are not checked.

## Waypoint actions

Right-click a route point with the editor shard to attach an action sequence. These actions run when an NPC reaches that point and can pause, speak, interact, change movement, or invoke AI.

<div class="screenshot-grid">
  <img src="../screenshots/screenshot-route-editing.jpeg" alt="Editing a highlighted Blockfolk route in the world">
  <img src="../screenshots/screenshot-waypoint-actions.jpeg" alt="Actions configured on a route waypoint">
</div>

## Assign and control routes

Use these behaviour actions:

- **Set Route** selects one of that NPC’s routes. Left-click a route to select it, or right-click to edit its points;
- **Resume Route** begins or resumes movement;
- **Pause Route** pauses it wherever the NPC is. On an end point, the walk ends there until something resumes it;
- **Turn Around** makes the NPC walk back the way it came. On an end point, it stops a closed shape from looping;
- **Set Walk Speed** chooses Slouch, Slow, Normal, Fast, or Very Fast.

AI can also start or pause the configured route when those capabilities are enabled.

## Zones

A zone is an outlined area instead of a path. NPCs on a zone wander around inside it: they walk to a spot, linger there for a few seconds, then head somewhere else. They prefer spots a fair walk away (about 6 to 28 blocks) and far from where they have just been, so over time they cover the whole area instead of staying in one corner. Use zones to make a village square, a market, or a town feel lived in.

Zones are assigned like routes. Choose **Create Zone** next to **Create Route** in a **Set Route** picker or in an NPC's **Routes** menu, enter a name, and click the zone's corners with the editor shard:

- Left-click blocks to add corners, and shift-right-click a corner to remove it. A zone needs at least three corners.
- Click corners in any order. A new corner bends the edge of the outline it is closest to, so to widen the zone, click just outside the edge you want to move.
- The outline is drawn in yellow, with a numbered label on each corner. While you hold the shard, the action bar says whether you are standing inside the zone.
- The zone's height follows its corners: NPCs may stand from 4 blocks below the lowest corner to 4 blocks above the highest one. Click corners on the ground, and hills inside the zone work without any further setup.
- Corners have no actions. NPCs wander anywhere inside the outline, picking spots with solid ground and room to stand. They take ground floors over roofs, and they do not walk onto fences, walls, campfires, or magma.

An NPC outside its zone walks in at the nearest side first. **Pause Route** and **Resume Route** work as on routes. **Turn Around** makes the NPC give up its current spot and pick another one.

To fill an area with people, give one preset the zone and add a few variants of it with their own spawn points, skins, and labels. Every variant wanders on its own. A behaviour row such as **At Evening → Set Route** can send them to another zone or route for the night.

## Route browser tools

The root route browser groups routes under folders named after their owning NPC presets, whether or not an action currently uses them. Legacy routes with no owner remain visible at the root. Older shared routes are copied for each NPC that referenced them when the plugin loads.

NPC folders follow the saved NPC preset order. Deleting an NPC preset also deletes its routes.

Left-click a route to edit its points (or a zone to edit its corners), middle-click to rename it in chat, or shift-right-click to remove it. Type `cancel` to stop a rename. Deleting a route removes direct and question-branch references and unassigns affected presets. The back button in an NPC's Routes menu returns to that NPC's menu.
