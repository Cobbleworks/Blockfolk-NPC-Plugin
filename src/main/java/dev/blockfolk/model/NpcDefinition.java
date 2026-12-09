package dev.blockfolk.model;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import org.bukkit.Location;
import org.bukkit.inventory.ItemStack;

import dev.blockfolk.ai.AiControlSettings;

public final class NpcDefinition {

    public static final int MAX_AI_MEMORIES = 45;

    private final String key;
    private String displayName;
    /** The skin pool; each variant without its own skin renders one of these. */
    private List<NpcSkin> skins = List.of();
    private StoredLocation spawnpoint;
    private ItemStack[] startingInventory;
    private ItemStack[] armorContents;
    private ItemStack mainHand;
    private ItemStack offHand;
    private CombatProfile combatProfile;
    private MovementProfile movementProfile;
    private boolean showName;
    private boolean lookAtPlayer;
    private boolean itemPickup;
    private boolean pushable;
    private boolean autoBoardVehicles;
    private boolean keepChunksLoaded;
    private NpcColor color;
    private NpcPose pose = NpcPose.STANDING;
    private boolean holdPose;
    private Map<BehaviourEvent, List<BehaviourAction>> behaviours;
    /**
     * Rows of the removed custom events, kept only until they are migrated into
     * scenes on startup.
     */
    private final Map<String, List<BehaviourAction>> legacyCustomEventActions = new java.util.LinkedHashMap<>();
    private AiControlSettings aiControlSettings;
    private List<AiMemory> aiMemories;

    public NpcDefinition(String key) {
        this.key = key;
        this.displayName = key;
        this.startingInventory = new ItemStack[NpcInventory.SIZE];
        this.armorContents = new ItemStack[4];
        this.combatProfile = CombatProfile.disabled();
        this.movementProfile = MovementProfile.disabled();
        this.showName = true;
        this.lookAtPlayer = true;
        this.pushable = true;
        this.color = NpcColor.ORANGE;
        this.behaviours = new EnumMap<>(BehaviourEvent.class);
        this.aiControlSettings = AiControlSettings.defaults();
        this.aiMemories = new ArrayList<>();
    }

    public static NpcDefinition create(String displayName) {
        NpcDefinition definition = new NpcDefinition(toKey(displayName));
        definition.setDisplayName(displayName);
        return definition;
    }

    public NpcDefinition copyAs(String displayName) {
        NpcDefinition copy = create(displayName);
        copy.setSkins(skins);
        copy.setStoredSpawnpoint(spawnpoint);
        copy.setStartingInventory(startingInventory);
        copy.setArmorContents(armorContents);
        copy.setMainHand(mainHand);
        copy.setOffHand(offHand);
        copy.setCombatProfile(combatProfile);
        copy.setMovementProfile(movementProfile);
        copy.setShowName(showName);
        copy.setLookAtPlayer(lookAtPlayer);
        copy.setItemPickup(itemPickup);
        copy.setPushable(pushable);
        copy.setAutoBoardVehicles(autoBoardVehicles);
        copy.setKeepChunksLoaded(keepChunksLoaded);
        copy.setColor(color);
        copy.setPose(pose);
        copy.setHoldPose(holdPose);
        copy.setAiControlSettings(aiControlSettings);
        copy.setAiMemoryEntries(aiMemories);
        behaviours.forEach(copy::setBehaviourActions);
        return copy;
    }

    public static String toKey(String value) {
        String sanitized = value.toLowerCase(Locale.ROOT).replace('ö', 'o').replace('ä', 'a').replace('ü', 'u')
                .replaceAll("[^a-z0-9_-]+", "-");
        sanitized = sanitized.replaceAll("^-+|-+$", "");
        return sanitized.isBlank() ? "npc" : sanitized;
    }

    public String getKey() {
        return key;
    }

    public String getDisplayName() {
        return displayName;
    }

    public void setDisplayName(String displayName) {
        this.displayName = Objects.requireNonNullElse(displayName, key).trim();
        if (this.displayName.isBlank())
            this.displayName = key;
    }

    /** The first skin of the pool, shown on the preset's icons; null if none. */
    public String getSkinUrl() {
        return skins.isEmpty() ? null : skins.get(0).url();
    }

    /** Replaces the pool with one skin still to be resolved; null clears it. */
    public void setSkinUrl(String skinUrl) {
        setSkins(skinUrl == null || skinUrl.isBlank() ? List.of() : List.of(NpcSkin.unresolved(skinUrl)));
    }

    public String getSkinTextureValue() {
        return skins.isEmpty() ? null : skins.get(0).textureValue();
    }

    public String getSkinTextureSignature() {
        return skins.isEmpty() ? null : skins.get(0).textureSignature();
    }

    /** Replaces the pool with one skin; all blank clears it. */
    public void setResolvedSkin(String skinUrl, String textureValue, String textureSignature) {
        NpcSkin skin = NpcSkin.of(skinUrl, textureValue, textureSignature);
        setSkins(skin == null ? List.of() : List.of(skin));
    }

    /** The skin pool in the order it was entered; empty means the default skin. */
    public List<NpcSkin> getSkins() {
        return skins;
    }

    /** Replaces the pool; repeated entries are kept once. */
    public void setSkins(List<NpcSkin> skins) {
        this.skins = NpcSkin.distinct(skins);
    }

    /** The pool skin the variant {@code variantId} renders with; null if none. */
    public NpcSkin skinFor(java.util.UUID variantId) {
        return NpcSkin.pick(skins, variantId);
    }

    /**
     * Stores the signed texture for every pool entry with source {@code url}; false
     * when the pool no longer has that URL.
     */
    public boolean applyResolvedSkin(String url, String textureValue, String textureSignature) {
        boolean changed = false;
        List<NpcSkin> updated = new ArrayList<>(skins.size());
        for (NpcSkin skin : skins) {
            if (url != null && url.equals(skin.url())) {
                updated.add(new NpcSkin(url, textureValue, textureSignature));
                changed = true;
            } else {
                updated.add(skin);
            }
        }
        if (changed)
            skins = List.copyOf(updated);
        return changed;
    }

    public Location getSpawnpoint() {
        return spawnpoint == null ? null : spawnpoint.toLocation();
    }

    public void setSpawnpoint(Location spawnpoint) {
        this.spawnpoint = spawnpoint == null ? null : StoredLocation.from(spawnpoint);
    }

    public StoredLocation getStoredSpawnpoint() {
        return spawnpoint;
    }

    public void setStoredSpawnpoint(StoredLocation spawnpoint) {
        this.spawnpoint = spawnpoint;
    }

    /**
     * What each NPC of this preset carries when it spawns or respawns, in
     * {@link NpcInventory} slots; the row of a slot sets its death-drop chance.
     */
    public ItemStack[] getStartingInventory() {
        return NpcInventory.copy(startingInventory);
    }

    public void setStartingInventory(ItemStack[] contents) {
        this.startingInventory = NpcInventory.copy(contents);
    }

    public ItemStack[] getArmorContents() {
        return cloneArray(armorContents, 4);
    }

    public void setArmorContents(ItemStack[] armorContents) {
        this.armorContents = cloneArray(armorContents, 4);
    }

    public ItemStack getMainHand() {
        return mainHand == null ? null : mainHand.clone();
    }

    public void setMainHand(ItemStack mainHand) {
        this.mainHand = mainHand == null ? null : mainHand.clone();
    }

    public ItemStack getOffHand() {
        return offHand == null ? null : offHand.clone();
    }

    public void setOffHand(ItemStack offHand) {
        this.offHand = offHand == null ? null : offHand.clone();
    }

    public CombatProfile getCombatProfile() {
        return combatProfile;
    }

    public void setCombatProfile(CombatProfile combatProfile) {
        this.combatProfile = combatProfile == null ? CombatProfile.disabled() : combatProfile;
    }

    public MovementProfile getMovementProfile() {
        return movementProfile;
    }

    public void setMovementProfile(MovementProfile movementProfile) {
        this.movementProfile = movementProfile == null ? MovementProfile.disabled() : movementProfile;
    }

    public boolean isShowName() {
        return showName;
    }

    public void setShowName(boolean showName) {
        this.showName = showName;
    }

    public boolean isLookAtPlayer() {
        return lookAtPlayer;
    }

    public void setLookAtPlayer(boolean lookAtPlayer) {
        this.lookAtPlayer = lookAtPlayer;
    }

    public boolean isItemPickup() {
        return itemPickup;
    }

    public void setItemPickup(boolean itemPickup) {
        this.itemPickup = itemPickup;
    }

    public NpcPose getPose() {
        return pose;
    }

    public void setPose(NpcPose pose) {
        this.pose = Objects.requireNonNullElse(pose, NpcPose.STANDING);
    }

    /**
     * Whether the NPC keeps its pose (sitting, sleeping, crouching, and so on) when
     * it is hit. It then fights back only against attackers within its weapon's
     * reach and never walks, flees, or dashes in combat. Actions it is given, such
     * as a route or Move To, still make it stand up.
     */
    public boolean isHoldPose() {
        return holdPose;
    }

    public void setHoldPose(boolean holdPose) {
        this.holdPose = holdPose;
    }

    public boolean isPushable() {
        return pushable;
    }

    public void setPushable(boolean pushable) {
        this.pushable = pushable;
    }

    /**
     * Whether the NPC climbs into empty minecarts and boats it walks or stands next
     * to.
     */
    public boolean isAutoBoardVehicles() {
        return autoBoardVehicles;
    }

    public void setAutoBoardVehicles(boolean autoBoardVehicles) {
        this.autoBoardVehicles = autoBoardVehicles;
    }

    /**
     * Whether every instance keeps the chunks around itself loaded, so it keeps
     * walking when no player is nearby.
     */
    public boolean isKeepChunksLoaded() {
        return keepChunksLoaded;
    }

    public void setKeepChunksLoaded(boolean keepChunksLoaded) {
        this.keepChunksLoaded = keepChunksLoaded;
    }

    public NpcColor getColor() {
        return color;
    }

    public void setColor(NpcColor color) {
        this.color = color == null ? NpcColor.ORANGE : color;
    }

    public List<BehaviourAction> getBehaviourActions(BehaviourEvent event) {
        return new ArrayList<>(behaviours.getOrDefault(event, List.of()));
    }

    public void setBehaviourActions(BehaviourEvent event, List<BehaviourAction> actions) {
        if (actions == null || actions.isEmpty()) {
            behaviours.remove(event);
        } else {
            behaviours.put(event, new ArrayList<>(actions));
        }
    }

    public void removeBehaviourAction(BehaviourEvent event, int index) {
        List<BehaviourAction> actions = behaviours.get(event);
        if (actions == null || index < 0 || index >= actions.size()) {
            return;
        }
        actions.remove(index);
        if (actions.isEmpty()) {
            behaviours.remove(event);
        }
    }

    /** Stores a custom-event row read from an old preset file. */
    public void putLegacyCustomEventActions(String eventName, List<BehaviourAction> actions) {
        legacyCustomEventActions.put(eventName, actions == null ? List.of() : List.copyOf(actions));
    }

    /** Returns and forgets the custom-event rows waiting for migration. */
    public Map<String, List<BehaviourAction>> takeLegacyCustomEventActions() {
        Map<String, List<BehaviourAction>> taken = new java.util.LinkedHashMap<>(legacyCustomEventActions);
        legacyCustomEventActions.clear();
        return taken;
    }

    public boolean hasLegacyCustomEventActions() {
        return !legacyCustomEventActions.isEmpty();
    }

    public Set<String> getReferencedRouteKeys() {
        Set<String> routeKeys = new LinkedHashSet<>();
        if (movementProfile.routeKey() != null) {
            routeKeys.add(movementProfile.routeKey());
        }
        for (BehaviourEvent event : BehaviourEvent.values()) {
            collectRouteKeys(getBehaviourActions(event), routeKeys);
        }
        return Set.copyOf(routeKeys);
    }

    /**
     * Rewrites every behaviour action, including question branches. Returns whether
     * anything changed.
     */
    public boolean mapActions(java.util.function.UnaryOperator<BehaviourAction> mapper) {
        boolean changed = false;
        for (BehaviourEvent event : BehaviourEvent.values()) {
            List<BehaviourAction> actions = getBehaviourActions(event);
            List<BehaviourAction> mapped = BehaviourActions.map(actions, mapper);
            if (!mapped.equals(actions)) {
                setBehaviourActions(event, mapped);
                changed = true;
            }
        }
        return changed;
    }

    /**
     * Visits every behaviour action, including question branches.
     */
    public void forEachAction(java.util.function.Consumer<BehaviourAction> visitor) {
        for (BehaviourEvent event : BehaviourEvent.values())
            BehaviourActions.forEach(getBehaviourActions(event), visitor);
    }

    /** Repoints direct, movement, and question-branch route references. */
    public boolean replaceRouteReferences(String oldKey, String newKey) {
        String oldRoute = NpcRoute.normalizeKey(oldKey);
        String newRoute = NpcRoute.normalizeKey(newKey);
        if (!getReferencedRouteKeys().contains(oldRoute))
            return false;
        for (BehaviourEvent event : BehaviourEvent.values())
            setBehaviourActions(event, replaceRoute(getBehaviourActions(event), oldRoute, newRoute));
        if (oldRoute.equals(movementProfile.routeKey()))
            movementProfile = new MovementProfile(movementProfile.enabled(), newRoute, movementProfile.walkingSpeed());
        return true;
    }

    private static boolean matchesRoute(String value, String key) {
        try {
            return NpcRoute.normalizeKey(value).equals(key);
        } catch (IllegalArgumentException ignored) {
            return false;
        }
    }

    private static List<BehaviourAction> replaceRoute(List<BehaviourAction> actions, String oldKey, String newKey) {
        List<BehaviourAction> result = new ArrayList<>();
        for (BehaviourAction action : actions) {
            if (action.type() == BehaviourActionType.SET_ROUTE && action.value() != null
                    && matchesRoute(action.value(), oldKey)) {
                result.add(new BehaviourAction(action.type(), newKey));
            } else if (action.type() == BehaviourActionType.ASK_QUESTION && action.question() != null) {
                NpcQuestion question = action.question();
                List<QuestionOption> options = question.options().stream()
                        .map(option -> option.withActions(replaceRoute(option.actions(), oldKey, newKey))).toList();
                result.add(BehaviourAction.ask(new NpcQuestion(question.id(), question.prompt(), options,
                        replaceRoute(question.cancelActions(), oldKey, newKey))));
            } else {
                result.add(action);
            }
        }
        return result;
    }

    /** Removes every direct or question-branch reference to a deleted route. */
    public boolean removeRouteReferences(String routeKey) {
        String normalized = NpcRoute.normalizeKey(routeKey);
        boolean referenced = getReferencedRouteKeys().contains(normalized);
        for (BehaviourEvent event : BehaviourEvent.values()) {
            setBehaviourActions(event, withoutRoute(getBehaviourActions(event), normalized));
        }
        if (movementProfile.routeKey() != null && movementProfile.routeKey().equals(normalized)) {
            movementProfile = MovementProfile.disabled().withWalkingSpeed(movementProfile.walkingSpeed());
            referenced = true;
        }
        return referenced;
    }

    private static List<BehaviourAction> withoutRoute(List<BehaviourAction> actions, String routeKey) {
        List<BehaviourAction> result = new ArrayList<>();
        for (BehaviourAction action : actions) {
            if (action.type() == BehaviourActionType.SET_ROUTE) {
                try {
                    if (action.value() != null && NpcRoute.normalizeKey(action.value()).equals(routeKey))
                        continue;
                } catch (IllegalArgumentException ignored) {
                }
            }
            if (action.type() == BehaviourActionType.ASK_QUESTION && action.question() != null) {
                NpcQuestion question = action.question();
                List<QuestionOption> options = question.options().stream()
                        .map(option -> option.withActions(withoutRoute(option.actions(), routeKey))).toList();
                result.add(BehaviourAction.ask(new NpcQuestion(question.id(), question.prompt(), options,
                        withoutRoute(question.cancelActions(), routeKey))));
            } else {
                result.add(action);
            }
        }
        return result;
    }

    private static void collectRouteKeys(List<BehaviourAction> actions, Set<String> routeKeys) {
        for (BehaviourAction action : actions) {
            if (action.type() == BehaviourActionType.SET_ROUTE && action.value() != null) {
                try {
                    routeKeys.add(NpcRoute.normalizeKey(action.value()));
                } catch (IllegalArgumentException ignored) {
                    // A malformed stored action cannot refer to a route in the repository.
                }
            }
            if (action.type() != BehaviourActionType.ASK_QUESTION || action.question() == null) {
                continue;
            }
            for (QuestionOption option : action.question().options()) {
                collectRouteKeys(option.actions(), routeKeys);
            }
            collectRouteKeys(action.question().cancelActions(), routeKeys);
        }
    }

    public AiControlSettings getAiControlSettings() {
        return aiControlSettings;
    }

    public void setAiControlSettings(AiControlSettings settings) {
        aiControlSettings = settings == null ? AiControlSettings.defaults() : settings;
    }

    public List<String> getAiMemories() {
        return getAiMemoryEntries().stream().map(AiMemory::fact).toList();
    }

    public List<AiMemory> getAiMemoryEntries() {
        aiMemories.removeIf(memory -> memory.expired(System.currentTimeMillis()));
        return List.copyOf(aiMemories);
    }

    public void setAiMemories(List<String> memories) {
        aiMemories.clear();
        if (memories == null)
            return;
        memories.stream().filter(java.util.Objects::nonNull).map(String::trim).filter(memory -> !memory.isBlank())
                .forEach(memory -> addAiMemory(memory, AiMemory.Category.PERSONAL));
    }

    public void setAiMemoryEntries(List<AiMemory> memories) {
        aiMemories.clear();
        if (memories != null)
            memories.forEach(this::addAiMemory);
    }

    public void addAiMemory(String memory) {
        addAiMemory(memory, AiMemory.Category.PERSONAL);
    }

    public boolean addAiMemory(String memory, AiMemory.Category category) {
        return addAiMemory(new AiMemory(memory, category));
    }

    public boolean addAiMemory(AiMemory memory) {
        if (memory == null)
            return false;
        String fact = memory.fact();
        if (fact == null || fact.isBlank())
            return false;
        aiMemories.removeIf(entry -> entry.expired(System.currentTimeMillis()));
        if (aiMemories.size() >= MAX_AI_MEMORIES) {
            int oldest = 0;
            int oldestTemporal = -1;
            for (int index = 1; index < aiMemories.size(); index++) {
                if (aiMemories.get(index).recordedAt() < aiMemories.get(oldest).recordedAt())
                    oldest = index;
            }
            for (int index = 0; index < aiMemories.size(); index++) {
                AiMemory entry = aiMemories.get(index);
                if (entry.category() == AiMemory.Category.TEMPORAL
                        && (oldestTemporal < 0 || entry.recordedAt() < aiMemories.get(oldestTemporal).recordedAt()))
                    oldestTemporal = index;
            }
            aiMemories.remove(oldestTemporal >= 0 ? oldestTemporal : oldest);
        }
        aiMemories.add(new AiMemory(fact.trim(), memory.category(), memory.origin(), memory.recordedAt()));
        return true;
    }

    public void setAiMemory(int index, String memory) {
        if (index < 0 || index >= aiMemories.size())
            return;
        if (memory == null || memory.isBlank())
            aiMemories.remove(index);
        else
            aiMemories.set(index, new AiMemory(memory.trim(), aiMemories.get(index).category(),
                    aiMemories.get(index).origin(), aiMemories.get(index).recordedAt()));
    }

    public void setAiMemoryEntry(int index, AiMemory memory) {
        if (index >= 0 && index < aiMemories.size() && memory != null && memory.fact() != null
                && !memory.fact().isBlank())
            aiMemories.set(index, memory);
    }

    public void removeAiMemory(int index) {
        if (index >= 0 && index < aiMemories.size())
            aiMemories.remove(index);
    }

    public void clearAiMemories() {
        aiMemories.clear();
    }

    private static ItemStack[] cloneArray(ItemStack[] source, int length) {
        ItemStack[] copy = new ItemStack[length];
        if (source == null) {
            return copy;
        }
        for (int index = 0; index < Math.min(source.length, length); index++) {
            copy[index] = source[index] == null ? null : source[index].clone();
        }
        return copy;
    }
}
