package dev.blockfolk.util;

import java.util.List;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SkinTextureUtilTest {
    @Test
    void encodesSkinUrlAsMinecraftTexturePayload() {
        String encoded = SkinTextureUtil.toTextureProperty("https://textures.minecraft.net/texture/example");
        String decoded = new String(Base64.getDecoder().decode(encoded), StandardCharsets.UTF_8);

        assertTrue(decoded.contains("\"SKIN\""));
        assertTrue(decoded.contains("https://textures.minecraft.net/texture/example"));
    }

    @Test
    void escapesJsonInSkinUrl() {
        String encoded = SkinTextureUtil.toTextureProperty("https://example.test/a\"b");
        String decoded = new String(Base64.getDecoder().decode(encoded), StandardCharsets.UTF_8);

        assertEquals("{\"textures\":{\"SKIN\":{\"url\":\"https://example.test/a\\\"b\"}}}", decoded);
    }

    @Test
    void blankSkinUrlReturnsNull() {
        assertNull(SkinTextureUtil.toTextureProperty(" "));
    }

    @Test
    void normalizesTextureHashes() {
        String hash = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";

        assertEquals("https://textures.minecraft.net/texture/" + hash, SkinTextureUtil.normalizeTextureUrl(hash));
    }

    @Test
    void defaultClearsTexture() {
        assertNull(SkinTextureUtil.normalizeTextureUrl("default"));
    }

    @Test
    void acceptsHttpsSkinImageUrls() {
        String url = "https://www.minecraftskins.com/uploads/skins/2026/07/09/rotten-hearts-24183095.png?v960";

        assertEquals(url, SkinTextureUtil.normalizeTextureUrl(url));
    }

    @Test
    void identifiesMinecraftTextureUrls() {
        assertTrue(SkinTextureUtil
                .isMinecraftTextureUrl("https://textures.minecraft.net/texture/0123456789abcdef0123456789abcdef"));
    }

    @Test
    void doesNotTreatExternalImagesAsMinecraftTextures() {
        assertFalse(SkinTextureUtil.isMinecraftTextureUrl("https://s.namemc.com/i/34743edd854210eb.png"));
    }

    @Test
    void rejectsInsecureSkinImageUrls() {
        assertThrows(IllegalArgumentException.class,
                () -> SkinTextureUtil.normalizeTextureUrl("http://example.test/skin.png"));
    }

    @Test
    void normalizesSkinListsSeparatedByLinesCommasOrSpaces() {
        String hash = "0123456789abcdef0123456789abcdef";
        String url = "https://example.com/a.png";

        assertEquals(List.of(url, "https://textures.minecraft.net/texture/" + hash),
                SkinTextureUtil.normalizeTextureUrls(url + ",\n " + hash.toUpperCase() + "\n" + url));
        assertEquals(List.of(url, "https://example.com/b.png"),
                SkinTextureUtil.normalizeTextureUrls(url + " https://example.com/b.png"));
    }

    @Test
    void acceptsPlainHttpMinecraftTextureUrlsAsHttps() {
        String hash = "f1395c8c8b8d44d801c78f7012a2b14ee8c83a687aeffcd717ef0a34a6513e4c";
        String http = "http://textures.minecraft.net/texture/" + hash;
        String https = "https://textures.minecraft.net/texture/" + hash;

        assertEquals(https, SkinTextureUtil.normalizeTextureUrl(http));
        assertEquals(List.of(https, "https://example.com/b.png"),
                SkinTextureUtil.normalizeTextureUrls(http + "\n\nhttps://example.com/b.png"));
        assertEquals(https, SkinTextureUtil.canonicalTextureUrl(http));
        assertEquals("https://example.com/b.png", SkinTextureUtil.canonicalTextureUrl("https://example.com/b.png"));
    }

    @Test
    void emptyOrDefaultSkinListMeansTheDefaultSkin() {
        assertEquals(List.of(), SkinTextureUtil.normalizeTextureUrls(""));
        assertEquals(List.of(), SkinTextureUtil.normalizeTextureUrls(" \n "));
        assertEquals(List.of(), SkinTextureUtil.normalizeTextureUrls("default"));
        assertEquals(List.of(), SkinTextureUtil.normalizeTextureUrls(null));
    }

    @Test
    void skinListNamesTheEntryThatIsNoSkin() {
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                () -> SkinTextureUtil.normalizeTextureUrls("https://example.com/a.png\nhttp://example.com/b.png"));

        assertTrue(error.getMessage().startsWith("'http://example.com/b.png' is not a skin."));
        assertThrows(IllegalArgumentException.class,
                () -> SkinTextureUtil.normalizeTextureUrls(
                        String.join("\n", java.util.stream.IntStream.rangeClosed(0, SkinTextureUtil.MAX_SKINS)
                                .mapToObj(index -> "https://example.com/" + index + ".png").toList())));
    }
}
