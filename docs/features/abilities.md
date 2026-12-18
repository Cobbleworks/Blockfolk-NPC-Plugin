# Abilities

**Abilities** is the shared ability library for NPC combat. Open it with `/bf abilities`. Creating and editing attacks requires `blockfolk.admin`.

## Build and assign an attack

1. Open **Abilities → Create Ability** and choose a starting template.
2. Enter a name. The dashboard has colored columns for **Shape**, **Effects**, **Look & Sound**, and **Casting**. Hover over the item beneath each heading to read the current settings, then click it to edit them. Use **Back** to return to the dashboard.
3. Click **Preview** from any editor page to see the shape and hear the impact from your position and view direction. Click **Return to editor** in chat within five minutes to reopen that page.
4. Open an NPC's **Fighting & Survival → Abilities**. The screen lists the abilities assigned to the NPC. Left-click one to edit its shared definition; right-click removes it from the NPC. **Add Ability** opens a picker with the 20 presets first, then your custom abilities starting on a new row. Abilities the NPC already has glow and are labelled **✔ Already assigned**. Click an ability to add it and return to the list, or shift-click to add it and keep choosing. Changes apply immediately. **Create Ability** in the picker starts a new custom ability from a template without leaving the NPC.
5. Set **Max Health** above zero and configure aggression or a **Start Combat** action.

Attack definitions are shared. Editing a definition changes it for every NPC assigned that attack. Use **Duplicate** to create a separate variant. Renaming keeps existing assignments. Shift-right-click a custom attack in the library or use **Delete Ability** on its dashboard. Deleting requires confirmation. NPCs stop using the ability, and its missing assignment is shown with a barrier that you can click to remove. For a preset, the same shortcut or **Reset to Default** restores its original settings and keeps assignments.

Choices such as shape, cast mode, trigger, and visual theme are shown side by side. The selected option glows and is labelled **✔ Selected**. Controls appear as they become relevant. For example, a Ring shows its safe inner radius, and a delayed cast shows its warning time.

<div class="screenshot-grid">
  <img src="../screenshots/screenshot-abilities-library.jpeg" alt="The shared library of Blockfolk abilities and presets">
  <img src="../screenshots/screenshot-ability-dashboard.jpeg" alt="Market Frost’s Shape, Effects, Look & Sound, and Casting dashboard">
</div>

## Custom icons

Hold the desired item in your main hand, then hover an ability in the library, the NPC assignment screen, or its dashboard and press **Q / Drop**. This copies the item's appearance to the ability icon. Use an empty main hand and press Q again to restore the default icon. Icons are saved, preserved when you edit other settings, and copied when you duplicate an ability. Middle-click or right-click the icon on the dashboard to rename the ability.

## Shapes

| Shape | Area | Typical use |
| --- | --- | --- |
| Sphere | A round area. Centre it on the **Caster** or on the **Target**, which marks the opponent's position when casting starts. | Defensive shockwave, poison cloud, life drain. |
| Ring | A hollow sphere between the **Safe Inner Radius** and the **Outer Radius**. Entities close to the centre are not hit. It can be centred on the caster or the target. | A frost nova that punishes kiting, or a cage around the target. |
| Cone | Starts at the NPC's eyes and points towards the opponent. **Cone Length** and **Cone Angle** control the volume. | Fire breath or a spreading curse. |
| Beam | Starts at the NPC's eyes. **Beam Radius** controls width, and blocks shorten the beam. | Sonic blast or a searing ray. |
| Dash | Choose **Movement** to switch between **Rush**, **Blink**, and **Leap**. Each mode keeps its own distance or radius. | A charge, evasive teleport, or ground slam. |
| Self | Affects only the caster. Only caster buffs apply. | A war cry or emergency heal. |

**Activation Range** in **Casting** controls how close the opponent must be before the NPC chooses that attack. It also sets the beam's length and the maximum distance for Rush and Leap. Set a **Minimum Range** to make a dash close a gap. **Cone Length** (1–24 blocks) has its own control in **Shape**. If switching shape would reset a configured centre, pulse count, or dimension, the editor shows the changes for confirmation.

Caster-centred spheres and rings follow the NPC throughout the delay. Target-centred areas keep the marked position. Delayed cones, beams, and rushes lock their aim when casting begins, so moving sideways can avoid them; a rush telegraphs its path on the ground. Charged abilities aim when the successful weapon hit releases them. All offensive shapes check line of sight and alliance/target rules.

### Dash movement

In **Shape → Dash**, left-click **Movement** to cycle forward or right-click to go back.

- **Rush** strikes entities within **Path Radius** along the way and stops 1.5 blocks before the opponent or short of a wall.
- **Blink** teleports the caster to a nearby safe spot within **Blink Distance**. Only caster buffs apply.
- **Leap** jumps to the marked position in a 0.6-second arc. Only entities within **Landing Radius** on touchdown are hit. The opponent can dodge by moving away.

Leap needs safe ground and a clear arc. A blocked jump deals no damage. **Activation Range** limits the jump distance. A delayed Leap marks the spot before the delay, and **On Next Attack** marks it when the weapon hits. Scripted instant and delayed Leaps wait for the jump to finish before the next action. Try a **Minimum Range** of 4, **Activation Range** of 12, **Landing Radius** of 3, and **Launch** for a ground slam.

All three modes check loaded chunks, world bounds, the world border, clear space for the NPC, solid ground, and common landing hazards. Blink searches nearby positions with limited vertical changes. The NPC stays in place if it finds no safe destination. All three modes preserve the NPC's preset spawnpoint and rebuild its navigator from the new position.

![Market Frost configured as a ring with a safe inner radius](../screenshots/screenshot-ability-shape.jpeg)

## Casting

- **Cast Mode:** choose **Instant**, **Delayed**, or **On Next Attack**. Instant releases immediately. Choosing Delayed applies a one-second default delay.
- **Cast Delay** appears when you choose **Delayed**, from 0.05 to 10 seconds. A delayed cast pauses movement and weapon combat, shows the affected shape, surrounds the caster with particles, and plays a warning sound that matches the theme.
- **On Next Attack:** surrounds the NPC with themed particles and enchantment glyphs while letting it move and use weapons. The next valid melee or projectile hit that removes health or absorption consumes the charge and releases the ability towards that victim's current position. Missed, cancelled, and fully blocked hits leave the charge armed. Charges expire after 30 seconds and are cleared when combat ends, the opponent changes, or the NPC disappears.
- **Cooldown:** 1–120 seconds, counted after the cast delay. Charged abilities restart their cooldown when released. Each instance maintains its own cooldown for each ability, including across opponent changes.
- **Pulses:** spheres, rings, cones, and beams can linger and strike 1–10 times. The first strike happens on release; the rest follow every **Pulse Interval** (0.5–3 seconds) at the same spot and aim. Caster-centred areas follow the NPC. Lingering areas do not pause weapon combat, and leaving the area avoids later pulses. Caster buffs apply once, on release. Pulses end when combat ends, the NPC disappears, or the definition is edited or deleted.
- **Automatic Trigger** can be **Always**, **Caster below 50% health**, **Caster below 25% health**, or **Target below 50% health**. A ready ability whose health trigger is met takes precedence over abilities set to Always. Behaviour actions ignore triggers and minimum range.
- **Usage Interval** is set on the NPC assignment screen, from 3–60 seconds, defaulting to about 8 seconds. It varies by up to 25%, with a three-second minimum. Left-click the interval clock to decrease it by one second, right-click to increase it, or hold Shift to change it by five seconds. Weapon combat continues between casts.

When multiple abilities are ready at the same priority, the NPC randomly chooses among the alternatives to its last automatic cast. If that cast is the only ready choice at its priority, it can repeat. Scripted **Use Ability** casts ignore cooldowns, but still start the ability's cooldown for automatic casts, and leave automatic selection history alone.

Changing or deleting a definition during a cast interrupts that cast. Leaving combat, changing opponents, losing a valid target, or unassigning the attack also prevents its pending impact.

![Market Frost’s casting settings](../screenshots/screenshot-ability-casting.jpeg)

## Damage and effects

Damage uses health points: **2 HP = 1 heart**. Configure damage from 0 to 100 HP. A zero-damage attack can still apply effects. Armour, resistance, immunity, and cancelled damage events affect normal damaging hits. A charged ability permits its bonus damage through the triggering hit's brief hurt-immunity window, then restores that window; damage protection and resistance still apply.

The **Effects** page puts damage and shared settings above the enabled effects. Click an enabled effect to remove it, or click the green **Add Effects** pane to open the catalogue. The main page has room for 14 enabled effects below the settings. Use the catalogue to edit larger combinations. Self and Blink show caster buffs only. Your saved damage and victim effects reappear when the ability can hit victims again.

| Group | Effects | Behaviour |
| --- | --- | --- |
| Afflictions | Fire, Poison, Wither, Weakness, Blindness, Darkness, Nausea, Hunger | Fire ignites victims; the others apply the potion effect at the configured duration and level. |
| Crowd Control | Slowness, Mining Fatigue, Levitation, Glowing | Applies the potion effect at the configured duration and level. |
| Crowd Control | Knockback, Pull, Launch | Knockback pushes victims away from the caster. Pull draws them towards the area's centre. Launch throws them upwards and can be combined with either. Knockback and Pull replace each other. |
| Beside Damage | Life Drain | Available above 0 damage. Heals the caster by damage actually dealt, up to its maximum health. |
| Caster Buffs | Regeneration, Speed, Strength, Resistance, Absorption | Applied to the caster when the ability is released, even if nothing is hit. |

**Effect Duration** appears for Fire and potion effects (1–30 seconds). **Effect Level** appears for potion effects (I–V). Each value is shared by the enabled effects that use it. **Force** appears for Knockback, Pull, or Launch (0–2.5). Slowness also affects native NPC navigation. Weakness and Strength affect their melee damage. Undead NPC entity types are immune to Poison and Regeneration, as in vanilla.

Abilities can hit any eligible entity in the affected area, including passive mobs and bystanders with their **Hunt** toggles off. Allies, copies of the caster's preset, invulnerable NPCs, Creative and Spectator players, and navigation helpers are excluded. Cancelled or fully resisted damaging hits prevent their secondary effects. Attacks with effects only send a cancellable zero-damage protection event before applying effects. Attacks leave blocks unchanged and do not summon entities.

![Damage and Slowness settings for Market Frost](../screenshots/screenshot-ability-effects.jpeg)

## Templates and visuals

There are **20 editable presets**. They are always part of the library and of the **Add Ability** picker, so they can be assigned without creating anything first. Edits to a preset are saved; a preset that is missing from `abilities.yml` (for example, one deleted in an earlier version) is restored with its default settings. Every preset is also offered as a template through **Create Ability**. The classic templates are Life Drain, Freezing Spell, Poison Spit, Wither Curse, Flame Burst, Lightning Mark, Defensive Shockwave, Fear, Fire Breath, Sonic Blast, and Reposition Blink. The others show off the newer options:

| Template | Shows off |
| --- | --- |
| Frost Nova | Ring around the caster that slows victims outside melee range. |
| Poison Cloud | Target sphere that lingers for five pulses. |
| Gravity Well | Lingering target sphere that pulls victims in and slows them. |
| Searing Ray | Beam that burns for four rapid pulses. |
| Shadow Dash | Dash with a minimum range that blinds the target. |
| Updraft | Caster sphere that launches nearby enemies. |
| Finishing Blow | On Next Attack strike, triggered when the target is below 50% health. |
| War Cry | Self ability granting Strength and Resistance when the caster is hurt. |
| Second Wind | Self ability granting Regeneration and Absorption as a last resort. |

Try **Shadow Dash**, **Frost Nova**, and **Second Wind** on one NPC. Shadow Dash closes gaps when the opponent is at least four blocks away. Frost Nova slows opponents outside the ring's safe centre. Second Wind takes priority when the NPC reaches 25% health and the ability is ready.

**Look & Sound** shows all 21 themes: Flame, Sonic, Soul, Ice, Poison, Cloud, Blood, Lightning, Ender, Enchant, Hearts, Smoke, Soul Flame, Bubbles, Spores, Totem, Holy, Sculk, Cherry, Wind, and Glow. Click a theme to hear its impact sound and use **Preview** to see it on your chosen shape. The theme sets the particles and cast and impact sounds. Sonic uses the Warden's sonic boom, and Lightning spheres add a visual lightning strike.

Numeric controls use **left-click to decrease**, **right-click to increase**, **shift-click for five steps**, and **middle-click to enter a number**. Each control lists its allowed range, and values are bounded to it. Edits save immediately.

<div class="screenshot-grid">
  <img src="../screenshots/screenshot-ability-themes.jpeg" alt="Particle and sound themes in the ability editor">
  <img src="../screenshots/screenshot-ability-preview.jpeg" alt="Market Frost’s ring of ice particles in the square">
</div>

## Behaviours and storage

**Use Ability** is available in event routines, scene roles, waypoint actions, and question branches. It opens an ability selector and stores the chosen ability's stable key. The NPC can cast it without assigning it for random combat use. It casts even while the ability is on cooldown, and restarts that cooldown for automatic casts. An NPC can have one delayed cast or charge at a time.

Targeted abilities use the current combat opponent or a valid triggering actor. With neither available, an NPC in **Hunting** mode can aim at the nearest visible entity matching its enabled **Hunt** categories. Target-centred areas, cones, beams, Rush, and Leap require a target within activation range. Caster-centred spheres and rings, Blink, Self abilities, and charging can run without an opponent, including on invulnerable NPCs. Missing definitions or unavailable casts are skipped. A delayed action waits for its cast. Instant and delayed Leaps also wait for touchdown. Charges and other instant actions continue immediately. For example, **Use Ability (On Next Attack) → Start Combat** arms the NPC before engaging the triggering actor.

**Change Fight Options → Abilities** uses the same assignment screen for behaviour routines, waypoint actions, and question branches. It temporarily replaces the NPC's assigned attacks and usage interval.

Shared definitions are saved in `plugins/Blockfolk/abilities.yml`. Existing `fighters.yml` data is loaded and copied into the new file automatically; the old file is preserved. Once `abilities.yml` exists, it is used in preference to the old file. Existing Teleport and Leap shapes load as Dash with the corresponding movement mode and keep their keys and dimensions. Dash stores the mode using `blink` and `leap`. Both are false for Rush. The three dimensions are saved as `size`, `blink-distance`, and `landing-radius`. Assignments are saved with the NPC combat profile or behaviour action. Existing assignments to the original eight special attacks remain valid. Presets are always present in the library; custom abilities are listed after them.
