package dev.blockfolk.gui;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.BiPredicate;

import dev.blockfolk.model.NpcDefinition;
import dev.blockfolk.model.NpcRoute;

final class RouteBrowserModel {

    private static final String NPC_PREFIX = "npc:";
    /** The folder holding every zone; zones are global, not grouped by NPC. */
    static final String ZONES_FOLDER = "zones:";

    private RouteBrowserModel() {
    }

    /**
     * {@code usesZone} tells whether a preset (by key), or one of its variants, has
     * a zone assigned. An NPC's folder lists those zones after its own routes, so
     * the link shows from both sides.
     */
    static List<Entry> entries(Collection<NpcRoute> routes, Collection<NpcDefinition> definitions, String folder,
            BiPredicate<String, NpcRoute> usesZone) {
        List<NpcRoute> orderedRoutes = List.copyOf(routes);
        List<NpcDefinition> orderedDefinitions = List.copyOf(definitions);
        if (folder.isEmpty()) {
            List<Entry> result = new ArrayList<>();
            // Always shown, so there is a place to create the first zone.
            result.add(Entry.zonesFolder((int) orderedRoutes.stream().filter(NpcRoute::isZone).count()));
            for (NpcDefinition definition : orderedDefinitions) {
                long count = orderedRoutes.stream()
                        .filter(route -> belongsTo(route, definition.getKey(), usesZone)).count();
                if (count > 0) {
                    result.add(
                            Entry.npcFolder(npcFolder(definition.getKey()), definition.getDisplayName(), (int) count));
                }
            }
            orderedRoutes.stream().filter(route -> !route.isZone())
                    .filter(route -> route.getOwnerKey() == null || orderedDefinitions.stream()
                            .noneMatch(definition -> route.isOwnedBy(definition.getKey())))
                    .map(Entry::route).forEach(result::add);
            return result;
        }
        if (isZonesFolder(folder))
            return zoneEntries(orderedRoutes, zoneGroup(folder));
        if (isNpcFolder(folder)) {
            String npcKey = npcKey(folder);
            List<Entry> result = new ArrayList<>();
            orderedRoutes.stream().filter(route -> !route.isZone() && route.isOwnedBy(npcKey)).map(Entry::route)
                    .forEach(result::add);
            orderedRoutes.stream().filter(route -> route.isZone() && usesZone.test(npcKey, route)).map(Entry::route)
                    .forEach(result::add);
            return result;
        }
        return List.of();
    }

    /** An NPC's own route, or a zone it has assigned. */
    private static boolean belongsTo(NpcRoute route, String npcKey, BiPredicate<String, NpcRoute> usesZone) {
        return route.isZone() ? usesZone.test(npcKey, route) : route.isOwnedBy(npcKey);
    }

    /**
     * Groups first, each counting the zones inside it, then the zones in this group
     * itself. Also used by the Set Route pickers.
     */
    static List<Entry> zoneEntries(Collection<NpcRoute> routes, String group) {
        String prefix = group.isEmpty() ? "" : group + "/";
        Map<String, Integer> childCounts = new TreeMap<>();
        List<Entry> localZones = new ArrayList<>();
        for (NpcRoute zone : routes) {
            if (!zone.isZone())
                continue;
            String zoneFolder = zone.getFolder();
            if (zoneFolder.equals(group)) {
                localZones.add(Entry.route(zone));
                continue;
            }
            if (!zoneFolder.startsWith(prefix))
                continue;
            String rest = zoneFolder.substring(prefix.length());
            int slash = rest.indexOf('/');
            childCounts.merge(slash < 0 ? rest : rest.substring(0, slash), 1, Integer::sum);
        }
        List<Entry> entries = new ArrayList<>(childCounts.size() + localZones.size());
        childCounts.forEach((label, count) -> entries.add(Entry.zoneGroup(prefix + label, label, count)));
        entries.addAll(localZones);
        return entries;
    }

    /** The Zones folder and every zone group inside it. */
    static boolean isZonesFolder(String folder) {
        return folder.startsWith(ZONES_FOLDER);
    }

    /** The zone group a Zones folder shows: empty for the Zones folder itself. */
    static String zoneGroup(String folder) {
        return isZonesFolder(folder) ? folder.substring(ZONES_FOLDER.length()) : "";
    }

    /**
     * Where Back leads in a Set Route picker: the group above, or the picker's top
     * level, which lists the top-level zone groups itself.
     */
    static String pickerParent(String folder) {
        String parent = parent(folder);
        return ZONES_FOLDER.equals(parent) ? "" : parent;
    }

    /** The browser folder showing a zone group. */
    static String zoneGroupFolder(String group) {
        return ZONES_FOLDER + group;
    }

    /**
     * The folder above a zone group, or the browser root above the Zones folder.
     */
    static String parent(String folder) {
        if (!isZonesFolder(folder) || ZONES_FOLDER.equals(folder))
            return "";
        String group = zoneGroup(folder);
        int slash = group.lastIndexOf('/');
        return zoneGroupFolder(slash < 0 ? "" : group.substring(0, slash));
    }

    static boolean isNpcFolder(String folder) {
        return folder.startsWith(NPC_PREFIX);
    }

    static String npcKey(String folder) {
        return folder.substring(NPC_PREFIX.length());
    }

    private static String npcFolder(String npcKey) {
        return NPC_PREFIX + npcKey;
    }

    record Entry(boolean folder, boolean npcFolder, String path, String label, int childCount, NpcRoute route) {
        static Entry zonesFolder(int childCount) {
            return new Entry(true, false, ZONES_FOLDER, "Zones", childCount, null);
        }

        boolean zonesFolder() {
            return folder && ZONES_FOLDER.equals(path);
        }

        /** A group inside the Zones folder; {@code group} is its full path. */
        static Entry zoneGroup(String group, String label, int childCount) {
            return new Entry(true, false, zoneGroupFolder(group), label, childCount, null);
        }

        boolean zoneGroup() {
            return folder && !npcFolder && isZonesFolder(path) && !ZONES_FOLDER.equals(path);
        }

        static Entry npcFolder(String path, String label, int childCount) {
            return new Entry(true, true, path, label, childCount, null);
        }

        static Entry route(NpcRoute route) {
            return new Entry(false, false, route.getKey(), route.getKey(), 0, route);
        }
    }
}
