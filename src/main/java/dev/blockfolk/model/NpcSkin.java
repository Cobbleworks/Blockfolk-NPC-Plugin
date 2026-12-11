package dev.blockfolk.model;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * One skin of a preset's skin pool: the source URL an admin entered and, once
 * known, the signed texture Minecraft renders. Either part may be missing, but
 * not both.
 */
public record NpcSkin(String url, String textureValue, String textureSignature) {

    public NpcSkin {
        url = dev.blockfolk.util.SkinTextureUtil.canonicalTextureUrl(blankToNull(url));
        textureValue = blankToNull(textureValue);
        textureSignature = textureValue == null ? null : blankToNull(textureSignature);
        if (url == null && textureValue == null)
            throw new IllegalArgumentException("A skin needs a URL or a texture value.");
    }

    public static NpcSkin unresolved(String url) {
        return new NpcSkin(url, null, null);
    }

    /** Null when neither a URL nor a texture is given. */
    public static NpcSkin of(String url, String textureValue, String textureSignature) {
        return blankToNull(url) == null && blankToNull(textureValue) == null
                ? null
                : new NpcSkin(url, textureValue, textureSignature);
    }

    /** What tells two pool entries apart: the URL, else the texture. */
    String identity() {
        return url != null ? url : textureValue;
    }

    /**
     * {@code skins} without empty and repeated entries, in order; the first copy of
     * a repeated entry wins.
     */
    static List<NpcSkin> distinct(List<NpcSkin> skins) {
        if (skins == null)
            return List.of();
        Map<String, NpcSkin> unique = new LinkedHashMap<>();
        for (NpcSkin skin : skins) {
            if (skin != null)
                unique.putIfAbsent(skin.identity(), skin);
        }
        return List.copyOf(new ArrayList<>(unique.values()));
    }

    /**
     * The pool entry a variant renders with. Each variant ranks every entry by a
     * hash of its own id and the entry, and takes the highest: the choice looks
     * random across variants, stays the same across restarts, and adding or
     * removing a skin only moves the variants that gain or lose that skin.
     */
    static NpcSkin pick(List<NpcSkin> skins, UUID variantId) {
        if (skins.isEmpty())
            return null;
        if (skins.size() == 1 || variantId == null)
            return skins.get(0);
        NpcSkin best = null;
        long bestScore = 0L;
        for (NpcSkin skin : skins) {
            long score = score(variantId, skin.identity());
            if (best == null || Long.compareUnsigned(score, bestScore) > 0) {
                best = skin;
                bestScore = score;
            }
        }
        return best;
    }

    private static long score(UUID variantId, String identity) {
        // String.hashCode is fixed by the language spec, so picks survive restarts.
        long hash = variantId.getMostSignificantBits() * 0x9E3779B97F4A7C15L ^ variantId.getLeastSignificantBits();
        hash ^= identity.hashCode() * 0xC2B2AE3D27D4EB4FL;
        // SplitMix64 finalizer, so nearby inputs give unrelated scores.
        hash = (hash ^ (hash >>> 30)) * 0xBF58476D1CE4E5B9L;
        hash = (hash ^ (hash >>> 27)) * 0x94D049BB133111EBL;
        return hash ^ (hash >>> 31);
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
