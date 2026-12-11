package dev.blockfolk.model;

import java.util.ArrayList;
import java.util.List;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.Objects;
import java.util.Optional;

/**
 * A route NPCs walk point by point, or a zone ({@link #isZone()}): an outline
 * whose corners enclose an area NPCs wander around in. Both are assigned the
 * same way (Set Route, AI route choice); only how they are walked differs.
 * Routes belong to one NPC preset. Zones describe places, like locations, so
 * they are global and every NPC can use them.
 */
public final class NpcRoute {

    /** Key prefix of zones, which are global and carry no owning NPC. */
    public static final String ZONE_KEY_PREFIX = "zones/";

    private final String key;
    private final boolean zone;
    private String displayName;
    private String ownerKey;
    /** A zone's browser group, like scene folders; always empty for routes. */
    private String folder = "";
    private final List<RoutePoint> points = new ArrayList<>();
    private RouteMode mode = RouteMode.AUTO;
    /** Swaps Start and End of a directional route (and a loop's direction). */
    private boolean reversed;
    private RouteLayout layout;
    private ZoneShape zoneShape;

    public NpcRoute(String key) {
        this(key, false);
    }

    public NpcRoute(String key, boolean zone) {
        this.key = normalizeKey(key);
        this.zone = zone;
        this.displayName = this.key;
        if (zone && this.key.startsWith(ZONE_KEY_PREFIX)) {
            String rest = this.key.substring(ZONE_KEY_PREFIX.length());
            int slash = rest.lastIndexOf('/');
            this.folder = slash < 0 ? "" : rest.substring(0, slash);
        }
    }

    /**
     * A new zone named like a scene: {@code group/name} puts it in a group, and the
     * name after the final slash becomes its display name.
     */
    public static NpcRoute createZone(String name) {
        NpcRoute zone = new NpcRoute(ZONE_KEY_PREFIX + normalizeKey(name), true);
        zone.rename(name);
        return zone;
    }

    /** Whether this is a zone, whose points are the corners of its outline. */
    public boolean isZone() {
        return zone;
    }

    /** "zone" or "route", for messages. */
    public String kindName() {
        return zone ? "zone" : "route";
    }

    /**
     * A copy with the same kind, name and points under another key and owner (none
     * for a zone).
     */
    public NpcRoute copyAs(String newKey, String newOwnerKey) {
        NpcRoute copy = new NpcRoute(newKey, zone);
        copy.setDisplayName(displayName);
        copy.setOwnerKey(newOwnerKey);
        copy.setFolder(folder);
        copy.setMode(mode);
        copy.setReversed(reversed);
        copy.points.addAll(points);
        return copy;
    }

    public static NpcRoute create(String displayName) {
        NpcRoute route = new NpcRoute(displayName);
        route.setDisplayName(displayName);
        return route;
    }

    public static String normalizeKey(String value) {
        String normalized = Objects.requireNonNull(value, "route name").trim();
        if (normalized.isEmpty() || normalized.startsWith("/") || normalized.endsWith("/")
                || normalized.contains("//")) {
            throw new IllegalArgumentException(
                    "Route names may contain letters, numbers, _ and -, with / between groups");
        }
        List<String> groups = new ArrayList<>();
        for (String group : normalized.split("/")) {
            String trimmed = group.trim();
            if (trimmed.equals(".") || trimmed.equals("..")) {
                throw new IllegalArgumentException(
                        "Route names may contain letters, numbers, _ and -, with / between groups");
            }
            groups.add(NpcDefinition.toKey(trimmed));
        }
        return String.join("/", groups);
    }

    public String getKey() {
        return key;
    }

    public String getOwnerKey() {
        return ownerKey;
    }

    /** Zones are global and never get an owner; this is ignored for them. */
    public void setOwnerKey(String ownerKey) {
        this.ownerKey = zone || ownerKey == null ? null : NpcDefinition.toKey(ownerKey);
    }

    public boolean isOwnedBy(String npcKey) {
        return ownerKey != null && ownerKey.equals(NpcDefinition.toKey(npcKey));
    }

    /** Whether the NPC may walk this: its own routes, and every zone. */
    public boolean isUsableBy(String npcKey) {
        return zone || isOwnedBy(npcKey);
    }

    /**
     * A zone's group in the route browser, or empty for ungrouped zones and routes.
     */
    public String getFolder() {
        return folder;
    }

    /** Moves a zone into a group (empty for none); ignored for routes. */
    public void setFolder(String folder) {
        this.folder = !zone || folder == null || folder.isBlank() ? "" : normalizeKey(folder);
    }

    /**
     * Renames a zone like a scene: a bare name keeps its group, {@code group/name}
     * moves it, {@code /name} takes it out of every group. Routes are grouped by
     * their NPC, so their whole input becomes the display name.
     */
    public void rename(String name) {
        String path = Objects.requireNonNull(name, "name").trim();
        int slash = path.lastIndexOf('/');
        if (!zone || slash < 0) {
            if (path.isBlank())
                throw new IllegalArgumentException("Names cannot be blank.");
            setDisplayName(path);
            return;
        }
        String title = path.substring(slash + 1).trim();
        if (title.isEmpty())
            throw new IllegalArgumentException("Enter a zone name after the final /.");
        setFolder(path.substring(0, slash));
        setDisplayName(title);
    }

    public String getDisplayName() {
        return displayName;
    }

    public void setDisplayName(String displayName) {
        this.displayName = Objects.requireNonNullElse(displayName, key).trim();
        if (this.displayName.isBlank()) {
            this.displayName = key;
        }
    }

    /** How NPCs walk this route; zones are always {@link RouteMode#AUTO}. */
    public RouteMode getMode() {
        return mode;
    }

    public void setMode(RouteMode mode) {
        RouteMode next = zone || mode == null ? RouteMode.AUTO : mode;
        if (next != this.mode) {
            this.mode = next;
            clearShapes();
        }
    }

    public boolean isReversed() {
        return reversed;
    }

    public void setReversed(boolean reversed) {
        boolean next = !zone && reversed;
        if (next != this.reversed) {
            this.reversed = next;
            clearShapes();
        }
    }

    public List<RoutePoint> getPoints() {
        return List.copyOf(points);
    }

    public Set<String> getReferencedRouteKeys() {
        Set<String> keys = new LinkedHashSet<>();
        for (RoutePoint point : points)
            collectRouteKeys(point.actions(), keys);
        return Set.copyOf(keys);
    }

    private static void collectRouteKeys(List<BehaviourAction> actions, Set<String> keys) {
        for (BehaviourAction action : actions) {
            if (action.type() == BehaviourActionType.SET_ROUTE && action.value() != null) {
                try {
                    keys.add(normalizeKey(action.value()));
                } catch (IllegalArgumentException ignored) {
                }
            } else if (action.type() == BehaviourActionType.ASK_QUESTION && action.question() != null) {
                action.question().options().forEach(option -> collectRouteKeys(option.actions(), keys));
                collectRouteKeys(action.question().cancelActions(), keys);
            }
        }
    }

    /**
     * Rewrites every route point action, including question branches. Returns
     * whether anything changed.
     */
    public boolean mapActions(java.util.function.UnaryOperator<BehaviourAction> mapper) {
        boolean changed = false;
        for (int index = 0; index < points.size(); index++) {
            RoutePoint point = points.get(index);
            List<BehaviourAction> mapped = BehaviourActions.map(point.actions(), mapper);
            if (!mapped.equals(point.actions())) {
                points.set(index, point.withActions(mapped));
                changed = true;
            }
        }
        if (changed) {
            clearShapes();
        }
        return changed;
    }

    /** Visits every route point action, including question branches. */
    public void forEachAction(java.util.function.Consumer<BehaviourAction> visitor) {
        for (RoutePoint point : points)
            BehaviourActions.forEach(point.actions(), visitor);
    }

    public void replaceRouteReferences(String oldKey, String newKey) {
        for (int index = 0; index < points.size(); index++) {
            RoutePoint point = points.get(index);
            points.set(index, point.withActions(replaceRoute(point.actions(), oldKey, newKey)));
        }
        clearShapes();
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

    public boolean addPoint(RoutePoint point) {
        Objects.requireNonNull(point, "point");
        if (!points.isEmpty() && !points.getFirst().worldName().equals(point.worldName())) {
            throw new IllegalArgumentException("All route points must be in the same world.");
        }
        if (findPoint(point).isPresent()) {
            return false;
        }
        points.add(point);
        clearShapes();
        return true;
    }

    /**
     * Adds a zone corner where it bends the nearest outline edge (see
     * {@link ZoneShape#insertionIndex}); {@link #addPoint} appends instead, which
     * loading and copying need to keep the stored order.
     */
    public boolean addCorner(RoutePoint corner) {
        Objects.requireNonNull(corner, "corner");
        if (!points.isEmpty() && !points.getFirst().worldName().equals(corner.worldName())) {
            throw new IllegalArgumentException("All zone corners must be in the same world.");
        }
        if (findPoint(corner).isPresent()) {
            return false;
        }
        points.add(ZoneShape.insertionIndex(points, corner), corner.withActions(List.of()));
        clearShapes();
        return true;
    }

    public boolean removePoint(RoutePoint point) {
        boolean removed = points.removeIf(existing -> existing.isSameBlock(point));
        if (removed)
            clearShapes();
        return removed;
    }

    private void clearShapes() {
        layout = null;
        zoneShape = null;
    }

    /**
     * A zone's area, or null for a route or a zone with fewer than three corners.
     */
    public ZoneShape zoneShape() {
        if (!zone)
            return null;
        ZoneShape cached = zoneShape;
        if (cached == null)
            zoneShape = cached = ZoneShape.of(points);
        return cached;
    }

    public Optional<RoutePoint> findPoint(RoutePoint point) {
        return points.stream().filter(existing -> existing.isSameBlock(point)).findFirst();
    }

    public boolean replacePoint(RoutePoint existing, RoutePoint replacement) {
        int index = points.indexOf(existing);
        if (index < 0 || !existing.isSameBlock(replacement)) {
            return false;
        }
        points.set(index, replacement);
        clearShapes();
        return true;
    }

    /**
     * The walking order and shape of this route, derived from the point positions
     * and its mode (see {@link RouteLayout}). Cached until either changes.
     */
    public RouteLayout layout() {
        if (points.isEmpty())
            throw new IllegalStateException("A route without points has no layout");
        RouteLayout cached = layout;
        if (cached == null)
            layout = cached = RouteLayout.of(points, mode, reversed);
        return cached;
    }
}
