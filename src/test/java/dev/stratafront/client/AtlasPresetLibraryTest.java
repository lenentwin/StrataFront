package dev.stratafront.client;

import com.mojang.serialization.JsonOps;
import dev.stratafront.terrain.TerrainSettings;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.zip.GZIPOutputStream;

import static org.junit.jupiter.api.Assertions.*;

final class AtlasPresetLibraryTest {
    @TempDir Path temp;

    @Test
    void allHeightsSurviveSharingAndReopening() throws IOException {
        var path = temp.resolve("custom.json");
        var library = new AtlasPresetLibrary(path);
        var settings = AtlasPreset.EXTENDED.settings();
        for (var tier : AtlasHeightTier.values()) {
            var code = AtlasPresetLibrary.encodeShareCode(settings, tier);
            var preset = AtlasPresetLibrary.decodeShareCode(code);
            assertEquals(tier, preset.resolveHeight(tier.next()));
            assertEquals(settings, preset.settings());
            library.saveNew(tier.name(), settings, tier).orElseThrow();
        }
        var entries = new AtlasPresetLibrary(path).read();
        assertEquals(AtlasHeightTier.values().length, entries.size());
        for (var entry : entries) {
            var tier = AtlasHeightTier.valueOf(entry.name());
            assertEquals(tier, entry.preset().resolveHeight(tier.next()));
            assertEquals(settings, entry.preset().settings());
        }
    }

    @Test
    void legacyCodeAndMigratedLibraryKeepCurrentHeight() throws IOException {
        var settings = AtlasPreset.CHILL.settings();
        var raw = TerrainSettings.CODEC.encodeStart(JsonOps.INSTANCE, settings).getOrThrow().toString();
        var legacy = AtlasPresetLibrary.decodeShareCode("SF1:" + compressed(raw));
        assertEquals(AtlasHeightTier.DEEP, legacy.resolveHeight(AtlasHeightTier.DEEP));
        assertEquals(settings, legacy.settings());
        var path = temp.resolve("old.json");
        Files.writeString(path, "{\"version\":1,\"presets\":[{\"name\":\"Old\",\"settings\":" + raw + "}]}");
        var library = new AtlasPresetLibrary(path);
        library.saveNew("New", settings, AtlasHeightTier.COMPACT).orElseThrow();
        var entries = new AtlasPresetLibrary(path).read();
        assertEquals(legacy, entries.getFirst().preset());
        assertEquals(AtlasHeightTier.COMPACT, entries.getLast().preset().resolveHeight(AtlasHeightTier.DEEP));
    }

    @Test
    void invalidInputCannotReplaceTheLibrary() throws IOException {
        var path = temp.resolve("damaged.json");
        Files.writeString(path, "{\"version\":2,\"presets\":[{\"name\":\"bad\",\"height_tier\":\"unknown\",\"settings\":{}}]}");
        var bytes = Files.readAllBytes(path);
        var library = new AtlasPresetLibrary(path);
        assertThrows(IOException.class, () -> library.saveNew("extra", TerrainSettings.defaults(), AtlasHeightTier.STANDARD));
        assertArrayEquals(bytes, Files.readAllBytes(path));
    }

    @Test
    void rejectsUnsupportedMalformedAndOversizedCodes() throws IOException {
        for (String code : new String[]{null, "SF3:abc", "SF2:!", "SF1:AA",
                "SF2:" + compressed("{}"), "SF2:" + compressed("{\"height_tier\":\"other\",\"settings\":{}}"),
                "SF1:" + compressed("[]"), "SF1:" + compressed("{"),
                "SF1:" + compressed(" ".repeat(AtlasPresetLibrary.MAX_PRESET_BYTES) + "{}"),
                "SF1:" + "A".repeat(AtlasPresetLibrary.MAX_SHARE_CHARS)}) {
            assertThrows(IOException.class, () -> AtlasPresetLibrary.decodeShareCode(code));
        }
    }

    static String compressed(String text) throws IOException {
        var bytes = new ByteArrayOutputStream();
        try (var gzip = new GZIPOutputStream(bytes)) {
            gzip.write(text.getBytes(StandardCharsets.UTF_8));
        }
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes.toByteArray());
    }
}
