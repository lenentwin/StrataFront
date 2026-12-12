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

    static String compressed(String text) throws IOException {
        var bytes = new ByteArrayOutputStream();
        try (var gzip = new GZIPOutputStream(bytes)) {
            gzip.write(text.getBytes(StandardCharsets.UTF_8));
        }
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes.toByteArray());
    }
}
