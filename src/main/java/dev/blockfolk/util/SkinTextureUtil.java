package dev.blockfolk.util;

import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

public final class SkinTextureUtil {

    private static final String TEXTURE_PREFIX = "https://textures.minecraft.net/texture/";
    private static final Pattern TEXTURE_HASH = Pattern.compile("[0-9a-fA-F]{32,128}");
    /** Commas, line breaks, and spaces separate the entries of a skin list. */
    private static final Pattern LIST_SEPARATOR = Pattern.compile("[,\\s]+");
    /** The most skins one preset's pool takes. */
    public static final int MAX_SKINS = 32;

    private SkinTextureUtil() {
    }

    public static String toTextureProperty(String skinUrl) {
        if (skinUrl == null || skinUrl.isBlank()) {
            return null;
        }
        String json = "{\"textures\":{\"SKIN\":{\"url\":\"" + escapeJson(skinUrl.trim()) + "\"}}}";
        return Base64.getEncoder().encodeToString(json.getBytes(StandardCharsets.UTF_8));
    }

    public static String normalizeTextureUrl(String input) {
        if (input == null || input.isBlank() || input.equalsIgnoreCase("none") || input.equalsIgnoreCase("default")) {
            return null;
        }
        String value = input.trim();
        if (TEXTURE_HASH.matcher(value).matches()) {
            return TEXTURE_PREFIX + value.toLowerCase(Locale.ROOT);
        }
        try {
            URI uri = new URI(value);
            String path = uri.getPath();
            boolean minecraftHost = "textures.minecraft.net".equalsIgnoreCase(uri.getHost());
            // Mojang and MineSkin hand out texture URLs as plain http; those alone are
            // accepted over http, and stored as https.
            boolean secure = "https".equalsIgnoreCase(uri.getScheme())
                    || minecraftHost && "http".equalsIgnoreCase(uri.getScheme());
            if (!secure || uri.getHost() == null || uri.getUserInfo() != null || path == null || path.isBlank()) {
                throw invalidTextureUrl();
            }
            if (minecraftHost) {
                if (!path.matches("/texture/[0-9a-fA-F]{32,128}")) {
                    throw invalidTextureUrl();
                }
                return TEXTURE_PREFIX + path.substring("/texture/".length()).toLowerCase(Locale.ROOT);
            }
            return uri.toASCIIString();
        } catch (URISyntaxException exception) {
            throw invalidTextureUrl();
        }
    }

    /**
     * Normalizes a list of skins, one per line or separated by commas, in order and
     * without repeats; empty, 'default', or 'none' gives an empty list.
     */
    public static List<String> normalizeTextureUrls(String input) {
        Set<String> urls = new LinkedHashSet<>();
        if (input == null)
            return List.of();
        String[] entries = LIST_SEPARATOR.split(input.trim());
        for (String entry : entries) {
            String normalized;
            try {
                normalized = normalizeTextureUrl(entry);
            } catch (IllegalArgumentException exception) {
                throw entries.length == 1
                        ? exception
                        : new IllegalArgumentException(
                                "'" + abbreviate(entry) + "' is not a skin. " + exception.getMessage());
            }
            if (normalized != null)
                urls.add(normalized);
        }
        if (urls.size() > MAX_SKINS)
            throw new IllegalArgumentException("Enter at most " + MAX_SKINS + " skins.");
        return List.copyOf(urls);
    }

    /**
     * {@code value} with a plain-http Minecraft texture URL, as older versions
     * stored them, turned into its https form; anything else unchanged.
     */
    public static String canonicalTextureUrl(String value) {
        if (value == null || !value.regionMatches(true, 0, "http://textures.minecraft.net/", 0, 30))
            return value;
        try {
            String normalized = normalizeTextureUrl(value);
            return normalized == null ? value : normalized;
        } catch (IllegalArgumentException exception) {
            return value;
        }
    }

    public static boolean isMinecraftTextureUrl(String value) {
        if (value == null) {
            return false;
        }
        try {
            URI uri = new URI(value);
            return "https".equalsIgnoreCase(uri.getScheme()) && "textures.minecraft.net".equalsIgnoreCase(uri.getHost())
                    && uri.getPath() != null && uri.getPath().matches("/texture/[0-9a-fA-F]{32,128}");
        } catch (URISyntaxException exception) {
            return false;
        }
    }

    private static IllegalArgumentException invalidTextureUrl() {
        return new IllegalArgumentException("Use an HTTPS skin image URL, a Minecraft texture hash, or 'default'.");
    }

    private static String abbreviate(String value) {
        return value.length() <= 40 ? value : value.substring(0, 40) + "...";
    }

    private static String escapeJson(String value) {
        return value.replace("\\", "\\\\").replace("\"", "\\\"");
    }
}
