package dev.blockfolk.ai;

/**
 * One route assigned to (owned by) an NPC, as offered to its AI. A zone is an
 * area the NPC wanders around in; its points are the outline's corners.
 */
public record AiRouteOption(String key, String displayName, int waypoints, boolean zone) {

    public AiRouteOption(String key, String displayName, int waypoints) {
        this(key, displayName, waypoints, false);
    }
}
