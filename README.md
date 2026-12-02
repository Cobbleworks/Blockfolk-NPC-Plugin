<p align="center">
  <img src="images/plugin-banner.png" alt="Cobbleworks - Blockfolk NPC Plugin banner" width="818" />
</p>
<h1 align="center">Cobbleworks - Blockfolk NPC Plugin</h1>
<p align="center">
  <b>Create persistent fake-player NPCs without editing data files by hand.</b><br>
  <b>Build personalities, routines, routes, conversations, combat profiles, and optional AI behavior through in-game menus.</b>
</p>
<p align="center">
  <a href="https://github.com/Cobbleworks/Blockfolk-NPC-Plugin/releases"><img src="https://img.shields.io/github/v/release/Cobbleworks/Blockfolk-NPC-Plugin?include_prereleases&style=flat-square&color=4CAF50" alt="Latest Release"></a>&nbsp;&nbsp;<a href="https://github.com/Cobbleworks/Blockfolk-NPC-Plugin/blob/main/LICENSE"><img src="https://img.shields.io/badge/License-MIT-blue?style=flat-square" alt="License"></a>&nbsp;&nbsp;<img src="https://img.shields.io/badge/Java-25+-orange?style=flat-square" alt="Java Version">&nbsp;&nbsp;<img src="https://img.shields.io/badge/Minecraft-26.2-green?style=flat-square" alt="Minecraft Version">&nbsp;&nbsp;<img src="https://img.shields.io/badge/Platform-Paper-yellow?style=flat-square" alt="Platform">&nbsp;&nbsp;<img src="https://img.shields.io/badge/Status-Active-brightgreen?style=flat-square" alt="Status">
</p>

Blockfolk is a GUI-driven NPC system for Paper servers. Administrators create reusable NPC presets, spawn persistent instances, and configure their appearance and behavior from inventory menus. NPCs can follow routes, react to players and world events, fight, gather resources, move items, hold conversations, and integrate with quests. Optional OpenRouter support lets an NPC choose only from the actions that an administrator explicitly enables.

## **Core Features**

- **Persistent NPC presets:** Reuse one definition across multiple independently stored instances
- **In-game administration:** Configure skins, equipment, names, dialog, inventories, routes, and behavior without hand-editing YAML
- **Saved NPC poses:** Choose standing, crouching, sleeping, sitting, swimming/crawling, or fall flying under **NPC Properties → Pose**; use Sitting in behavior, waypoint, and question animations. **Hold Pose** keeps an NPC sitting or sleeping when it is hit; it then fights only within reach
- **Behavior sequences:** React to interaction, proximity, combat, time, waypoints, and other supported triggers
- **Scenes:** Let several NPCs play a moment together, started by time of day, weather, a player entering an area, or a command, with cues to keep them in step
- **Routes and locations:** Build NPC-owned walking routes in the world and reuse named destinations across NPCs
- **Configurable combat:** Define attacks, targets, alliances, loot, experience, respawn timing, and nearby boss bars
- **Abilities:** Build shared custom attacks with origins, spheres, cones, beams, teleport, timing, charged weapon hits, combined effects, and previews; assign them through Fighting & Survival or cast them with a Use Ability behaviour action
- **Shared shops:** Trade items for items, sell for money, or buy from players through Vault; custom named or enchanted items trade exactly as placed. A shop can sell one editor page per Minecraft day for a changing offer, and stock limits (shared or per player) refill at every sunrise. Build each shop once and open it from any NPC with the Open Shop behaviour action
- **World interaction:** Mine configured resources, harvest crops, and transfer items to or from containers
- **Optional AI behavior:** Use OpenRouter for contextual conversation and validated, administrator-approved actions
- **Quest integration:** Expose persistent Blockfolk NPCs directly to BeautyQuests

## **Supported Platforms**

- **Server Software:** Paper
- **Minecraft Version:** 26.2
- **Java Requirement:** Java 25+
- **Optional Integrations:** BeautyQuests, Vault (money shop trades), OpenRouter

## **Table of Contents**

1. [Core Features](#core-features)
2. [Supported Platforms](#supported-platforms)
3. [Getting Started](#getting-started)
   - [Prerequisites](#prerequisites)
   - [Installation Steps](#installation-steps)
   - [Verifying Installation](#verifying-installation)
4. [Third-Party Plugins and Services](#third-party-plugins-and-services)
   - [BeautyQuests](#beautyquests)
   - [OpenRouter](#openrouter)
5. [Configuration](#configuration)
6. [How It Works](#how-it-works)
   - [Presets and Instances](#presets-and-instances)
   - [Behaviors and Routes](#behaviors-and-routes)
   - [AI Behavior](#ai-behavior)
7. [Commands](#commands)
8. [Permissions](#permissions)
9. [Documentation](#documentation)
10. [Building from Source](#building-from-source)
11. [License](#license)
12. [Screenshots](#screenshots)

## **Getting Started**

### **Prerequisites**

- A **Paper 26.2** server
- **Java 25** or newer
- Operator access or the `blockfolk.admin` permission

BeautyQuests and OpenRouter are optional. Blockfolk's deterministic NPC system works without either integration.

### **Installation Steps**

1. Download the latest `Blockfolk-x.x.x.jar` from [Releases](https://github.com/Cobbleworks/Blockfolk-NPC-Plugin/releases)
2. Stop the server and copy the jar into its `plugins/` directory
3. Start the server once to create `plugins/Blockfolk/config.yml` and the plugin data files
4. Run `/bf` to open the NPC preset browser
5. Create a preset, configure it, and use its **Spawn** action to place a persistent instance

### **Verifying Installation**

- Run `/plugins` and confirm that `Blockfolk` is shown in green
- Run `/bf` and confirm that the preset browser opens
- Create a test NPC and restart the server to confirm that its instance returns

## **Third-Party Plugins and Services**

### Plugin-owned encounter NPCs

Blockfolk 1.3.0 exposes `BlockfolkPlugin.getTransientNpcService()` for plugins that manage their own encounters, including BloodMoon 2.0. Temporary NPCs use Blockfolk's mannequin rendering, skins, native navigation, and hand/item animations. They have no saved administrator preset and are removed when their owning plugin disables. The owner handles Bukkit damage/death events and controls attacks, loot, and respawning.

```java
TransientNpc npc = blockfolk.getTransientNpcService().create(myPlugin, "Encounter NPC");
npc.spawn(location);
npc.navigate(destination, 4.317); // Blocks per second.
npc.animate("ARM_SWING");
npc.destroy();
```

Call this API on the server thread. `TransientNpc` also supports `despawn`, `teleport`, `lookAt`, and `setSkin(name, texture, signature)`. Supported animations are `ARM_SWING`, `ARM_SWING_OFFHAND`, `START_USE_MAINHAND_ITEM`, `START_USE_OFFHAND_ITEM`, and `STOP_USE_ITEM`. Neither Citizens nor Sentinel is required.

### Working with placed NPCs

`BlockfolkPlugin.getNpcService()` lets other plugins work with the persistent NPCs administrators placed, for example a casino whose jackpot nearby NPCs can join. NPCs are addressed by their instance UUID, and every method uses only Bukkit and JDK types, so a plugin can call it by reflection without bundling Blockfolk.

```java
NpcService npcs = blockfolk.getNpcService();
for (UUID npc : npcs.nearby(table, 10)) {            // spawned NPCs, nearest first
    ItemStack[] carried = npcs.getTemporaryInventory(npc);
    // ... take some items out of the copy ...
    npcs.setTemporaryInventory(npc, carried, "the casino"); // runs Receive/Drop Item behaviours
    npcs.lookAt(npc, table);
    npcs.swingArm(npc);
    npcs.say(npc, "Count me in!");                     // chat for players within 16 blocks; nearby NPCs may answer
    npcs.remember(npc, "You bet 5 emeralds at the casino."); // AI memory, if the NPC has AI
}
```

`getName`, `getEntity`, `getLocation`, and `isSpawned` describe an NPC. Call the service on the server thread.

A plugin can also **borrow** an NPC for a while, for example to walk it over to a casino table:

```java
if (npcs.book(npc, myPlugin)) {        // false while a scene, a fight, or another plugin has it
    npcs.walkTo(npc, seat);            // at the NPC's own walking speed
    // ... poll npcs.isWalking(npc) and npcs.getLocation(npc) ...
    npcs.release(npc, false);          // walks back to where it was booked, then carries on
}
```

While an NPC is booked its route, idle routine, and time-of-day routines pause and no scene casts it, as if it played a scene; its other behaviours still run. `release(npc, true)` puts it back at once. Bookings end by themselves when the plugin that made them is disabled, and every booked NPC is put back before Blockfolk saves on shutdown.

### BeautyQuests

[BeautyQuests](https://github.com/SkytAsul/BeautyQuests) is an optional soft dependency. When installed, spawned Blockfolk NPCs appear in BeautyQuests' NPC selector. Quest starters, stages, markers, and navigation pauses refer to the NPC's persistent instance UUID, so assignments survive restarts and combat respawns.

### OpenRouter

[OpenRouter](https://openrouter.ai/) is optional and is contacted only for presets with AI behavior enabled. Configure `openrouter.api-key` and `openrouter.model` in `config.yml`. Requests run asynchronously, and returned actions are checked against the capabilities enabled for the preset; model output cannot execute arbitrary commands or code.

API usage may incur charges under the selected provider's terms. Keep the API key private and never commit a populated server configuration.

## **Configuration**

The default `config.yml` controls input timeouts, proximity transition cooldowns, MineSkin access, OpenRouter requests, AI throttling, conversation history, perception limits, mining limits, and temporary-inventory capacity.

| Setting                                 | Purpose                                                                    |
| --------------------------------------- | -------------------------------------------------------------------------- |
| `chat-input-timeout-seconds`            | Time allowed for administrator text input                                  |
| `question-timeout-seconds`              | Time allowed for a player to answer an NPC question                        |
| `proximity-transition-cooldown-seconds` | Debounces rapid approach and leave transitions                             |
| `mineskin-api-key`                      | Optional key for higher MineSkin request limits                            |
| `openrouter.*`                          | Endpoint, key, model, timeout, and response limit for optional AI behavior |
| `ai-control.*`                          | AI cooldown, memory, perception, mining, and inventory safeguards          |

See the [configuration reference](docs/reference/configuration.md) for every option and its default value.

Btw: If `plugins/Blockfolk/<world-name>.md` exists, its Markdown is appended as world context for NPCs in that world.

## **How It Works**

### **Presets and Instances**

A preset stores shared appearance and behavior. Each spawned instance has its own persistent UUID, position, inventory, conversation state, and respawn deadline. Editing a preset updates its spawned copies while preserving the identities used by integrations.

The **Manage Instances** menu provides shortcuts for teleporting to an NPC, moving it and its respawn point, or removing it with confirmation. Shift-right-clicking the main NPC opens its preset editor directly; shift-right-clicking any other variant opens that variant's editor.

### **Behaviors and Routes**

Behavior sequences contain ordered actions attached to an event. NPCs can speak, wait, walk, fight, mine, harvest, work with containers, ask questions, start scenes, or hand control to the optional AI layer. Routes combine world waypoints with their own arrival actions.

Mining, harvesting, and container transfers emit cancellable Bukkit events so claim, region, and logging plugins can approve, reject, or record the world change.

### **AI Behavior**

AI context is configured per preset through **Identity**, **Personality & Behavior**, **Goal / Role**, and **Knowledge / Information**. An `AI Trigger` behavior action invokes the model for the surrounding event. Nearby chat can also be enabled independently.

Conversation memory can be private per player or shared by everyone speaking to an instance. Optional long-term memory stores up to 45 validated facts per preset. While a request is active, a small thinking indicator appears above participating NPCs; queued interactions resume after the request or cooldown completes.

## **Commands**

| Command                    | Description                                                                   |
| -------------------------- | ----------------------------------------------------------------------------- |
| `/bf` or `/blockfolk`      | Open the NPC preset browser                                                   |
| `/bf create`               | Open the NPC creation dialog for name, HP, respawn time, and basic properties |
| `/bf create <name>`        | Open the creation dialog with the name prefilled                              |
| `/bf npc <name>`           | Open a preset editor; names are tab-completed                                 |
| `/bf npc <name> edit`      | Open the same preset editor explicitly                                        |
| `/bf npc <name> spawn`     | Spawn a persistent instance of a preset                                       |
| `/bf npc <name> duplicate [new name]` | Duplicate a preset under a new name (asked in chat if omitted)   |
| `/bf abilities`           | Open the shared attack library and editor                                     |
| `/bf shops`               | Open the shared shop library                                                  |
| `/bf routes`               | Open the route manager                                                        |
| `/bf locations`            | Open the global-location manager                                              |
| `/bf scenes`               | Open the scene browser                                                        |
| `/bf scene start <scene>`  | Start a scene now (also `stop`); works from the console                       |
| `/bf config chunkloaders` | List all NPC presets with Keep Chunks Loaded enabled; click an entry to open its editor |

## **Permissions**

| Permission        | Description                                    | Default |
| ----------------- | ---------------------------------------------- | ------- |
| `blockfolk.admin` | Create, edit, spawn, and manage Blockfolk NPCs | `op`    |

## **Documentation**

The full administrator guide is available at [cobbleworks.github.io/Blockfolk-NPC-Plugin](https://cobbleworks.github.io/Blockfolk-NPC-Plugin/). Its source is kept in [`docs/`](docs/index.md).

To preview it locally:

```bash
cd docs
npm ci
npm run docs:dev
```

## **Building from Source**

**Requirements:** Java 25 and Maven 3.9+

```bash
git clone https://github.com/Cobbleworks/Blockfolk-NPC-Plugin.git
cd Blockfolk-NPC-Plugin
mvn clean verify
```

The plugin jar is written to `target/Blockfolk.jar`.

### Publishing a Release

Create a new `vMAJOR.MINOR.PATCH` tag on the commit you want to release and push that tag to GitHub. The release workflow uses the tag's version in both the plugin metadata and the JAR filename.

```bash
git tag -a v1.12.0 -m 'Blockfolk 1.12.0'
git push origin v1.12.0
```

## **License**

This project is licensed under the **MIT License**. See [LICENSE](LICENSE) for details.

## **Screenshots**

<table>
  <tr>
    <th>Blockfolk - NPC Editor</th>
    <th>Blockfolk - Idle Walking Action</th>
  </tr>
  <tr>
    <td><a href="https://github.com/Cobbleworks/Blockfolk-NPC-Plugin/raw/main/images/screenshot-npc-editor.png"><img src="https://github.com/Cobbleworks/Blockfolk-NPC-Plugin/raw/main/images/screenshot-npc-editor.png" alt="Blockfolk NPC editor" width="450"></a></td>
    <td><a href="https://github.com/Cobbleworks/Blockfolk-NPC-Plugin/raw/main/images/screenshot-idle-walk-action.png"><img src="https://github.com/Cobbleworks/Blockfolk-NPC-Plugin/raw/main/images/screenshot-idle-walk-action.png" alt="Configuring an NPC idle walking action" width="450"></a></td>
  </tr>
  <tr>
    <th>Blockfolk - AI Item Pickup</th>
    <th>Blockfolk - Default Inventory</th>
  </tr>
  <tr>
    <td><a href="https://github.com/Cobbleworks/Blockfolk-NPC-Plugin/raw/main/images/screenshot-ai-item-pickup.png"><img src="https://github.com/Cobbleworks/Blockfolk-NPC-Plugin/raw/main/images/screenshot-ai-item-pickup.png" alt="An NPC following a request to pick up an item" width="450"></a></td>
    <td><a href="https://github.com/Cobbleworks/Blockfolk-NPC-Plugin/raw/main/images/screenshot-default-inventory.png"><img src="https://github.com/Cobbleworks/Blockfolk-NPC-Plugin/raw/main/images/screenshot-default-inventory.png" alt="Configuring an NPC default inventory" width="450"></a></td>
  </tr>
  <tr>
    <th>Blockfolk - Container Withdrawal</th>
    <th>Blockfolk - AI Personality Response</th>
  </tr>
  <tr>
    <td><a href="https://github.com/Cobbleworks/Blockfolk-NPC-Plugin/raw/main/images/screenshot-container-withdrawal.png"><img src="https://github.com/Cobbleworks/Blockfolk-NPC-Plugin/raw/main/images/screenshot-container-withdrawal.png" alt="An NPC withdrawing items from a chest" width="450"></a></td>
    <td><a href="https://github.com/Cobbleworks/Blockfolk-NPC-Plugin/raw/main/images/screenshot-ai-personality-response.png"><img src="https://github.com/Cobbleworks/Blockfolk-NPC-Plugin/raw/main/images/screenshot-ai-personality-response.png" alt="An NPC responding according to its personality" width="450"></a></td>
  </tr>
</table>
