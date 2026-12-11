package dev.blockfolk.model;

import java.util.UUID;

import org.bukkit.Location;
import org.bukkit.inventory.ItemStack;

import dev.blockfolk.ai.AiControlSettings;
import dev.blockfolk.ai.CharacterSection;

public final class NpcInstance {

    private final UUID id;
    private final String definitionKey;
    private StoredLocation location;
    private StoredLocation spawnLocation;
    private int entityId;
    private long respawnAtEpochMillis;
    private ItemStack[] inventory = new ItemStack[NpcInventory.SIZE];
    // Variant overrides: null inherits the preset's value.
    private String label;
    private String skinUrl;
    private String skinTextureValue;
    private String skinTextureSignature;
    /** AI Character sections this variant uses in place of the preset's. */
    private final java.util.Map<CharacterSection, String> characterOverrides = new java.util.EnumMap<>(
            CharacterSection.class);
    /**
     * Behaviour rows this variant runs in place of the preset's. A present but
     * empty list means the variant does nothing on that event.
     */
    private final java.util.Map<BehaviourEvent, java.util.List<BehaviourAction>> behaviourOverrides = new java.util.EnumMap<>(
            BehaviourEvent.class);

    public NpcInstance(UUID id, String definitionKey, Location location) {
        this(id, definitionKey, location, location);
    }

    public NpcInstance(UUID id, String definitionKey, Location location, Location spawnLocation) {
        this(id, definitionKey, StoredLocation.from(location), StoredLocation.from(spawnLocation), 0L);
    }

    public NpcInstance(UUID id, String definitionKey, StoredLocation location, StoredLocation spawnLocation,
            long respawnAtEpochMillis) {
        this.id = id;
        this.definitionKey = definitionKey;
        this.location = java.util.Objects.requireNonNull(location, "location");
        this.spawnLocation = java.util.Objects.requireNonNull(spawnLocation, "spawnLocation");
        this.respawnAtEpochMillis = Math.max(0L, respawnAtEpochMillis);
    }

    public UUID getId() {
        return id;
    }

    public String getDefinitionKey() {
        return definitionKey;
    }

    public Location getLocation() {
        return location.toLocation();
    }

    public void setLocation(Location location) {
        this.location = StoredLocation.from(location);
    }

    public Location getSpawnLocation() {
        return spawnLocation.toLocation();
    }

    public void setSpawnLocation(Location spawnLocation) {
        this.spawnLocation = StoredLocation.from(spawnLocation);
    }

    public void setStoredSpawnLocation(StoredLocation spawnLocation) {
        this.spawnLocation = java.util.Objects.requireNonNull(spawnLocation, "spawnLocation");
    }

    public StoredLocation getStoredLocation() {
        return location;
    }
    public StoredLocation getStoredSpawnLocation() {
        return spawnLocation;
    }

    public boolean isAwaitingRespawn() {
        return respawnAtEpochMillis > 0L;
    }
    public long getRespawnAtEpochMillis() {
        return respawnAtEpochMillis;
    }
    public void setRespawnAtEpochMillis(long value) {
        respawnAtEpochMillis = Math.max(0L, value);
    }

    public void returnToSpawn() {
        location = spawnLocation;
    }

    public int getEntityId() {
        return entityId;
    }

    public void setEntityId(int entityId) {
        this.entityId = entityId;
    }

    /** A copy of what this NPC carries, in {@link NpcInventory} slots. */
    public ItemStack[] getInventoryContents() {
        return NpcInventory.copy(inventory);
    }

    public void setInventoryContents(ItemStack[] contents) {
        inventory = NpcInventory.copy(contents);
    }

    /** Admin-only name that tells variants of one preset apart; null if unset. */
    public String getLabel() {
        return label;
    }

    public void setLabel(String label) {
        this.label = blankToNull(label);
    }

    /** The variant's own skin source; null inherits the preset's skin. */
    public String getSkinUrl() {
        return skinUrl;
    }

    public String getSkinTextureValue() {
        return skinTextureValue;
    }

    public String getSkinTextureSignature() {
        return skinTextureSignature;
    }

    public boolean hasSkinOverride() {
        return skinUrl != null || skinTextureValue != null;
    }

    /** Sets an unresolved skin override; null clears it. */
    public void setSkinUrl(String skinUrl) {
        setResolvedSkin(skinUrl, null, null);
    }

    public void setResolvedSkin(String skinUrl, String textureValue, String textureSignature) {
        this.skinUrl = dev.blockfolk.util.SkinTextureUtil.canonicalTextureUrl(blankToNull(skinUrl));
        this.skinTextureValue = blankToNull(textureValue);
        this.skinTextureSignature = this.skinTextureValue == null ? null : blankToNull(textureSignature);
    }

    public void clearSkin() {
        setResolvedSkin(null, null, null);
    }

    /**
     * This variant's own text for {@code section}; null when it uses the preset's.
     */
    public String getCharacterOverride(CharacterSection section) {
        return characterOverrides.get(section);
    }

    public boolean hasCharacterOverride(CharacterSection section) {
        return characterOverrides.containsKey(section);
    }

    /**
     * Gives this variant its own text for {@code section}; an empty value leaves
     * the section out of its prompt, and null returns it to the preset's text.
     */
    public void setCharacterOverride(CharacterSection section, String value) {
        if (value == null)
            characterOverrides.remove(section);
        else
            characterOverrides.put(section, value.trim());
    }

    /** Sections this variant writes itself, in section order. */
    public java.util.Set<CharacterSection> getCharacterOverrideSections() {
        java.util.Set<CharacterSection> sections = java.util.EnumSet.noneOf(CharacterSection.class);
        sections.addAll(characterOverrides.keySet());
        return java.util.Collections.unmodifiableSet(sections);
    }

    /**
     * The preset's AI settings with this variant's own Character sections in place;
     * everything else (on/off, actions, memory) stays the preset's.
     */
    public AiControlSettings aiSettings(NpcDefinition definition) {
        AiControlSettings settings = definition.getAiControlSettings();
        for (java.util.Map.Entry<CharacterSection, String> entry : characterOverrides.entrySet())
            settings = entry.getKey().replaceIn(settings, entry.getValue());
        return settings;
    }

    /**
     * Drops every override (skin, behaviour rows, AI sections) so the variant is
     * the preset again; its label, place, and spawn point stay.
     */
    public void resetToPreset() {
        clearSkin();
        behaviourOverrides.clear();
        characterOverrides.clear();
    }

    /** Whether this variant's own behaviour has a Set Route to {@code routeKey}. */
    public boolean referencesRoute(String routeKey) {
        String key = NpcRoute.normalizeKey(routeKey);
        boolean[] found = {false};
        for (java.util.List<BehaviourAction> actions : behaviourOverrides.values())
            BehaviourActions.forEach(actions, action -> found[0] |= setsRoute(action, key));
        return found[0];
    }

    /**
     * Drops every Set Route action in this variant's own behaviour that walks
     * {@code routeKey}; returns whether any existed.
     */
    public boolean removeRouteReferences(String routeKey) {
        String key = NpcRoute.normalizeKey(routeKey);
        boolean changed = false;
        for (java.util.Map.Entry<BehaviourEvent, java.util.List<BehaviourAction>> entry : behaviourOverrides
                .entrySet()) {
            java.util.List<BehaviourAction> kept = BehaviourActions.removeIf(entry.getValue(),
                    action -> setsRoute(action, key));
            if (!kept.equals(entry.getValue())) {
                entry.setValue(kept);
                changed = true;
            }
        }
        return changed;
    }

    /**
     * Whether this variant runs its own actions on {@code event} instead of the
     * preset's.
     */
    public boolean hasBehaviourOverride(BehaviourEvent event) {
        return behaviourOverrides.containsKey(event);
    }

    /**
     * This variant's own actions for {@code event}; null when it uses the preset's.
     */
    public java.util.List<BehaviourAction> getBehaviourOverride(BehaviourEvent event) {
        java.util.List<BehaviourAction> actions = behaviourOverrides.get(event);
        return actions == null ? null : new java.util.ArrayList<>(actions);
    }

    /**
     * Gives this variant its own actions for {@code event}; an empty list makes it
     * do nothing there, and null returns the event to the preset's actions.
     */
    public void setBehaviourOverride(BehaviourEvent event, java.util.List<BehaviourAction> actions) {
        if (actions == null)
            behaviourOverrides.remove(event);
        else
            behaviourOverrides.put(event, new java.util.ArrayList<>(actions));
    }

    /** Events this variant handles with its own actions, in event order. */
    public java.util.Set<BehaviourEvent> getBehaviourOverrideEvents() {
        java.util.Set<BehaviourEvent> events = java.util.EnumSet.noneOf(BehaviourEvent.class);
        events.addAll(behaviourOverrides.keySet());
        return java.util.Collections.unmodifiableSet(events);
    }

    /**
     * The actions this variant runs on {@code event}: its own, else the preset's.
     */
    public java.util.List<BehaviourAction> behaviourActions(NpcDefinition definition, BehaviourEvent event) {
        java.util.List<BehaviourAction> own = behaviourOverrides.get(event);
        return own != null ? new java.util.ArrayList<>(own) : definition.getBehaviourActions(event);
    }

    /** Visits every action in this variant's own behaviour rows. */
    public void forEachOverrideAction(java.util.function.Consumer<BehaviourAction> visitor) {
        behaviourOverrides.values().forEach(actions -> BehaviourActions.forEach(actions, visitor));
    }

    public boolean hasOverrides() {
        return label != null || hasPresetOverrides();
    }

    /** Whether anything Reset to Preset would undo is set. */
    public boolean hasPresetOverrides() {
        return hasSkinOverride() || !behaviourOverrides.isEmpty() || !characterOverrides.isEmpty();
    }

    private static boolean setsRoute(BehaviourAction action, String routeKey) {
        if (action.type() != BehaviourActionType.SET_ROUTE || action.value() == null)
            return false;
        try {
            return NpcRoute.normalizeKey(action.value()).equals(routeKey);
        } catch (IllegalArgumentException ignored) {
            return false;
        }
    }

    /**
     * The preset pool skin this variant renders with when it has no skin of its
     * own; null when the preset has none.
     */
    public NpcSkin presetSkin(NpcDefinition definition) {
        return definition.skinFor(id);
    }

    /**
     * Skin source URL this instance renders with: its own, else its pick from the
     * preset's pool.
     */
    public String resolvedSkinUrl(NpcDefinition definition) {
        if (hasSkinOverride())
            return skinUrl;
        NpcSkin skin = presetSkin(definition);
        return skin == null ? null : skin.url();
    }

    public String resolvedSkinTextureValue(NpcDefinition definition) {
        if (hasSkinOverride())
            return skinTextureValue;
        NpcSkin skin = presetSkin(definition);
        return skin == null ? null : skin.textureValue();
    }

    public String resolvedSkinTextureSignature(NpcDefinition definition) {
        if (hasSkinOverride())
            return skinTextureSignature;
        NpcSkin skin = presetSkin(definition);
        return skin == null ? null : skin.textureSignature();
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
