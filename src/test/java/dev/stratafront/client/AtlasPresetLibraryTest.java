package dev.stratafront.client;

import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import dev.stratafront.terrain.TerrainSettings;
import dev.stratafront.terrain.WorldOption;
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
    void livingEffectsRestoreSparseOriginalsAndIntentAfterSf2AndDisk() throws IOException {
        var base = TerrainSettings.CODEC.parse(JsonOps.INSTANCE, JsonParser.parseString("""
            {"algorithm_version":1,"scale":3.75,"world_options":{
             "woodland_mix":1,"alpine_shallows":0,"spawn_custom":1,"spawn_x":-312,"spawn_z":76}}
            """)).getOrThrow();
        var mixed = new AtlasLivingEffects(base, true);
        var all = new AtlasLivingEffects(mixed.effective(), true);
        var library = new AtlasPresetLibrary(temp.resolve("living.json"));
        for (var state : new AtlasLivingEffects[]{mixed, all, all.toggle(), mixed.toggle()}) {
            var shared = AtlasPresetLibrary.encodeShareCode(state, AtlasHeightTier.DEEP);
            assertTrue(shared.startsWith("SF2:"));
            var imported = AtlasPresetLibrary.decodeShareCode(shared);
            assertEquals(state, imported.effects());
            assertEquals(state.effective(), imported.settings());
            assertEquals(AtlasHeightTier.DEEP, imported.resolveHeight(AtlasHeightTier.TALL));
            library.saveNew("Living " + library.read().size(), state, AtlasHeightTier.DEEP).orElseThrow();
            var saved = library.read().getLast().preset();
            assertEquals(imported, saved);
            assertEquals(state.base(), saved.effects().base());
            assertEquals(mixed.effective(), mixed.withBase(saved.effects().base()).effective());
        }
    }

    @Test
    void preOverlayLivingWorldNamedPresetsAndRawImportsNeverGuessIntent() throws IOException {
        var original = new AtlasLivingEffects(TerrainSettings.defaults(), true).effective();
        var raw = TerrainSettings.CODEC.encodeStart(JsonOps.INSTANCE, original).getOrThrow();
        var file = temp.resolve("old.json");
        var preset = "{\"name\":\"Живой мир\",\"height_tier\":\"overworld\",\"settings\":" + raw + "}";
        Files.writeString(file, "{\"version\":2,\"presets\":[" + preset + "]}");
        var item = new AtlasPresetLibrary(file).read().getFirst();
        assertEquals("Живой мир", item.name());
        assertEquals(original, item.preset().settings());
        for (var imported : new AtlasPresetLibrary.Preset[]{item.preset(),
            AtlasPresetLibrary.decodeShareCode("SF1:" + compressed(raw.toString())),
            AtlasPresetLibrary.decodeShareCode("SF2:" + compressed(preset))}) {
            assertFalse(imported.effects().enabled());
            assertEquals(original, imported.effects().base());
            assertEquals(original, imported.effects().toggle().toggle().effective());
        }
    }

    @Test
    void metadataCannotReplaceUnrelatedSettingsOrEnableEffectsBehindTheUsersBack() throws IOException {
        var on = new AtlasLivingEffects(TerrainSettings.defaults(), true);
        var raw = TerrainSettings.CODEC.encodeStart(JsonOps.INSTANCE, on.effective()).getOrThrow();
        for (String base : new String[]{"{\"spawn_x\":0}", "{\"edge_crowns\":2}", "{\"woodland_mix\":1.5}"}) {
            String data = "{\"height_tier\":\"overworld\",\"settings\":" + raw
                + ",\"living_effects\":{\"enabled\":true,\"base\":" + base + "}}";
            assertThrows(IOException.class, () -> AtlasPresetLibrary.decodeShareCode("SF2:" + compressed(data)));
        }
        String inconsistent = """
            {"height_tier":"overworld","settings":{"world_options":{"scenic_detail":1}},
             "living_effects":{"enabled":true,"base":{}}}
            """;
        assertThrows(IOException.class, () -> AtlasPresetLibrary.decodeShareCode("SF2:" + compressed(inconsistent)));
    }

    @Test
    void woodlandBiomesAndIndependentChildWeightsSurviveSharingAndDisk() throws IOException {
        var base = AtlasParameter.WOODLAND_MIX.write(TerrainSettings.defaults(), null, 1);
        var both = AtlasParameter.WOODLAND_BIOMES.write(base, null, 1);
        var woods = AtlasParameter.WEIGHT.write(both, dev.stratafront.terrain.BiomeKind.ALDER_CARR, 0);
        var larchOnly = AtlasParameter.WEIGHT.write(woods, dev.stratafront.terrain.BiomeKind.LARCH_WOODLAND, 0.125);
        var code = AtlasPresetLibrary.encodeShareCode(larchOnly, AtlasHeightTier.STANDARD);
        var entry = AtlasPresetLibrary.decodeShareCode(code);
        assertEquals(larchOnly, entry.settings());
        var file = temp.resolve("woodland-biomes.json");
        new AtlasPresetLibrary(file).saveNew("Canopy", entry.settings(), AtlasHeightTier.STANDARD).orElseThrow();
        assertEquals(entry, new AtlasPresetLibrary(file).read().getFirst().preset());
        var previous = TerrainSettings.CODEC.encodeStart(JsonOps.INSTANCE, base).getOrThrow().toString();
        assertFalse(AtlasPresetLibrary.decodeShareCode("SF1:" + compressed(previous)).settings().woodlandBiomesEnabled());
    }

    @Test
    void woodlandMixSurvivesLegacyImportSf2SharingAndDisk() throws IOException {
        var file = temp.resolve("woodland.json");
        var library = new AtlasPresetLibrary(file);
        var base = AtlasParameter.EDGE_CROWNS.write(AtlasPreset.CHILL.settings(), null, 1);
        var trees = AtlasParameter.TREE_SILHOUETTES.write(base, null, 1);
        for (int mix : new int[]{0, 1}) {
            var settings = AtlasParameter.WOODLAND_MIX.write(trees, null, mix);
            var raw = TerrainSettings.CODEC.encodeStart(JsonOps.INSTANCE, settings).getOrThrow().toString();
            var legacy = AtlasPresetLibrary.decodeShareCode("SF1:" + compressed(raw));
            assertEquals(settings, legacy.settings());
            var code = AtlasPresetLibrary.encodeShareCode(legacy.settings(), AtlasHeightTier.STANDARD);
            assertTrue(code.startsWith("SF2:"));
            var entry = AtlasPresetLibrary.decodeShareCode(code);
            assertEquals(settings, entry.settings());
            assertEquals(mix == 1, entry.settings().woodlandMixEnabled());
            library.saveNew("Woodland" + mix, entry.settings(), AtlasHeightTier.STANDARD).orElseThrow();
            assertEquals(entry, new AtlasPresetLibrary(file).read().getLast().preset());
        }
    }

    @Test
    void naturalSilhouettesSurviveSf2AndDiskWithAndWithoutEdgeCrowns() throws IOException {
        var file = temp.resolve("trees.json");
        var library = new AtlasPresetLibrary(file);
        for (int edges : new int[]{0, 1}) {
            var base = AtlasParameter.EDGE_CROWNS.write(AtlasPreset.CHILL.settings(), null, edges);
            var settings = AtlasParameter.TREE_SILHOUETTES.write(base, null, 1);
            var code = AtlasPresetLibrary.encodeShareCode(settings, AtlasHeightTier.STANDARD);
            var entry = AtlasPresetLibrary.decodeShareCode(code);
            assertEquals(settings, entry.settings());
            assertTrue(entry.settings().treeSilhouettesEnabled());
            assertEquals(edges == 1, entry.settings().edgeCrownsEnabled());
            library.saveNew("Trees" + edges, entry.settings(), AtlasHeightTier.STANDARD).orElseThrow();
            assertEquals(entry, new AtlasPresetLibrary(file).read().getLast().preset());
        }
    }

    @Test
    void waterfallStrataSurviveSharingAndDiskWithoutEnablingShallows() throws IOException {
        var settings = AtlasParameter.WATERFALL_STRATA.write(TerrainSettings.defaults(), null, 1);
        var code = AtlasPresetLibrary.encodeShareCode(settings, AtlasHeightTier.TALL);
        var entry = AtlasPresetLibrary.decodeShareCode(code);
        assertTrue(entry.settings().waterfallStrataEnabled());
        assertFalse(entry.settings().alpineShallowsEnabled());
        assertEquals(settings, entry.settings());
        var file = temp.resolve("strata.json");
        new AtlasPresetLibrary(file).saveNew("Strata", entry.settings(), AtlasHeightTier.TALL).orElseThrow();
        assertEquals(entry, new AtlasPresetLibrary(file).read().getFirst().preset());
    }

    @Test
    void edgeCrownsSurviveSf2AndDiskWithoutOptingIntoOtherFeatures() throws IOException {
        var settings = AtlasParameter.EDGE_CROWNS.write(TerrainSettings.defaults(), null, 1);
        var code = AtlasPresetLibrary.encodeShareCode(settings, AtlasHeightTier.STANDARD);
        var entry = AtlasPresetLibrary.decodeShareCode(code);
        assertTrue(entry.settings().edgeCrownsEnabled());
        assertFalse(entry.settings().alpineShallowsEnabled());
        assertFalse(entry.settings().scenicDetailEnabled());
        assertFalse(entry.settings().verticalBiomesEnabled());
        var file = temp.resolve("crowns.json");
        new AtlasPresetLibrary(file).saveNew("Canopy", entry.settings(), AtlasHeightTier.STANDARD).orElseThrow();
        assertEquals(entry, new AtlasPresetLibrary(file).read().getFirst().preset());
    }

    @Test
    void alpineShallowsSurviveSf2AndDiskIndependently() throws IOException {
        var settings = AtlasParameter.ALPINE_SHALLOWS.write(TerrainSettings.defaults(), null, 1);
        var code = AtlasPresetLibrary.encodeShareCode(settings, AtlasHeightTier.TALL);
        var entry = AtlasPresetLibrary.decodeShareCode(code);
        assertTrue(entry.settings().alpineShallowsEnabled());
        assertFalse(entry.settings().scenicDetailEnabled());
        assertFalse(entry.settings().verticalBiomesEnabled());
        var file = temp.resolve("shallows.json");
        new AtlasPresetLibrary(file).saveNew("Alpine", entry.settings(), AtlasHeightTier.TALL).orElseThrow();
        assertEquals(entry, new AtlasPresetLibrary(file).read().getFirst().preset());
    }

    @Test
    void bothOptInsSurviveSharingAndReopeningWithoutChangingExistingPresets() throws IOException {
        var path = temp.resolve("biomes.json");
        var library = new AtlasPresetLibrary(path);
        var base = AtlasPreset.EXTENDED.settings();
        var tier = AtlasPreset.EXTENDED.heightTier();
        library.saveNew("Original", base, tier).orElseThrow();
        var caves = AtlasParameter.VERTICAL_BIOMES.write(base, null, 1);
        var enabled = AtlasParameter.SCENIC_DETAIL.write(caves, null, 1);
        var code = AtlasPresetLibrary.encodeShareCode(enabled, tier);
        assertTrue(code.startsWith("SF2:"));
        var imported = AtlasPresetLibrary.decodeShareCode(code);
        assertEquals(enabled, imported.settings());
        assertEquals(tier, imported.resolveHeight(tier.next()));
        library.saveNew("Caves", imported.settings(), tier).orElseThrow();
        var entries = new AtlasPresetLibrary(path).read();
        assertEquals(base, entries.getFirst().preset().settings());
        assertEquals(imported, entries.getLast().preset());
    }

    @Test
    void oldMeadowDensitiesStayUnchangedInSf1AndSf2AndNewDriftsSurviveSharing() throws IOException {
        var file = temp.resolve("meadows.json");
        var library = new AtlasPresetLibrary(file);
        for (double density : new double[]{0, 1.75}) {
            var base = AtlasParameter.MEADOW_FLOWERS.write(TerrainSettings.defaults(), null, density);
            var raw = TerrainSettings.CODEC.encodeStart(JsonOps.INSTANCE, base).getOrThrow().toString();
            var old = AtlasPresetLibrary.decodeShareCode("SF1:" + compressed(raw));
            assertFalse(old.settings().naturalMeadowsEnabled());
            assertEquals(base, old.settings());
            var tier = AtlasHeightTier.STANDARD;
            var sf2 = AtlasPresetLibrary.encodeShareCode(base, tier);
            assertEquals(base, AtlasPresetLibrary.decodeShareCode(sf2).settings());
            var active = AtlasParameter.NATURAL_MEADOWS.write(old.settings(), null, 1);
            assertEquals(density, AtlasParameter.MEADOW_FLOWERS.read(active, null));
            var entry = AtlasPresetLibrary.decodeShareCode(AtlasPresetLibrary.encodeShareCode(active, tier));
            assertEquals(active, entry.settings());
            assertTrue(entry.settings().naturalMeadowsEnabled());
            library.saveNew("Meadow " + density, entry.settings(), tier).orElseThrow();
            assertEquals(entry, new AtlasPresetLibrary(file).read().getLast().preset());
        }
    }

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
        var settings = TerrainSettings.defaults();
        var raw = TerrainSettings.CODEC.encodeStart(JsonOps.INSTANCE, settings).getOrThrow().toString();
        var legacy = AtlasPresetLibrary.decodeShareCode("SF1:" + compressed(raw));
        assertFalse(legacy.settings().verticalBiomesEnabled());
        assertFalse(legacy.settings().scenicDetailEnabled());
        assertFalse(legacy.settings().alpineShallowsEnabled());
        assertFalse(legacy.settings().edgeCrownsEnabled());
        assertFalse(legacy.settings().waterfallStrataEnabled());
        assertFalse(legacy.settings().treeSilhouettesEnabled());
        assertFalse(legacy.settings().woodlandMixEnabled());
        assertFalse(legacy.settings().woodlandBiomesEnabled());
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

    @Test
    void renameDuplicateAndDeletePreserveOrderAndRejectDuplicates() throws IOException {
        var path = temp.resolve("managed.json");
        var library = new AtlasPresetLibrary(path);
        library.saveNew("Alpine", AtlasPreset.EXTREME_HILLS.settings(), AtlasHeightTier.TALL).orElseThrow();
        library.saveNew("Coast", AtlasPreset.CHILL.settings(), AtlasHeightTier.STANDARD).orElseThrow();

        // Duplicate name rejected without altering file
        var beforeDup = Files.readAllBytes(path);
        assertTrue(library.rename("Alpine", "coast").isEmpty());
        assertArrayEquals(beforeDup, Files.readAllBytes(path));

        // Case-only rename on same entry succeeds, and full rename keeps position
        var caseRenamed = library.rename("Alpine", "alpine").orElseThrow();
        assertEquals("alpine", caseRenamed.get(0).name());
        var renamed = library.rename("alpine", "Peaks").orElseThrow();
        assertEquals("Peaks", renamed.get(0).name());
        assertEquals("Coast", renamed.get(1).name());

        // Duplicate creates unique numbered copies right after source and preserves height tier
        var dup1 = library.duplicate("Peaks");
        assertEquals(3, dup1.size());
        assertEquals("Peaks (2)", dup1.get(1).name());
        assertEquals(AtlasHeightTier.TALL, dup1.get(1).preset().resolveHeight(AtlasHeightTier.COMPACT));
        assertEquals(AtlasPreset.EXTREME_HILLS.settings(), dup1.get(1).preset().settings());

        var dup2 = library.duplicate("Peaks (2)");
        assertEquals(4, dup2.size());
        assertEquals("Peaks (3)", dup2.get(2).name());

        // Max-length preset name still produces valid unique copy within 48 chars
        String longName = "X".repeat(AtlasPresetLibrary.MAX_NAME_LENGTH);
        library.saveNew(longName, TerrainSettings.defaults(), AtlasHeightTier.COMPACT).orElseThrow();
        var afterLongDup = library.duplicate(longName);
        String longCopy = afterLongDup.getLast().name();
        assertTrue(AtlasPresetLibrary.validName(longCopy), "Copy name must stay valid: " + longCopy);
        assertTrue(longCopy.length() <= AtlasPresetLibrary.MAX_NAME_LENGTH);
        assertTrue(longCopy.endsWith(" (2)"));

        // Delete removes target and preserves remaining presets
        var afterDelete = library.delete("Peaks (2)");
        assertTrue(afterDelete.stream().noneMatch(e -> e.name().equals("Peaks (2)")));
        assertEquals(afterDelete, library.read());
        assertThrows(IOException.class, () -> library.delete("Missing"));
    }

    @Test
    void backupRestoresLastValidLibraryAfterPrimaryCorruption() throws IOException {
        var path = temp.resolve("recover.json");
        var library = new AtlasPresetLibrary(path);
        library.saveNew("First", AtlasPreset.CHILL.settings(), AtlasHeightTier.DEEP).orElseThrow();
        var expected = library.saveNew("Second", AtlasPreset.SMALL_WORLD.settings(), AtlasHeightTier.COMPACT).orElseThrow();
        assertTrue(Files.exists(library.backupFile()));

        // Corrupt primary JSON
        Files.writeString(path, "{ broken json");
        assertThrows(IOException.class, library::read);
        assertTrue(library.canRestoreBackup());

        // Restore recovers last valid state and repairs primary file
        var restored = library.restoreLastValid();
        assertEquals(expected, restored);
        assertEquals(expected, library.read());

        // Corrupting both primary and backup fails cleanly without replacing primary
        Files.writeString(path, "corrupt-primary");
        Files.writeString(library.backupFile(), "corrupt-backup");
        assertFalse(library.canRestoreBackup());
        assertThrows(IOException.class, library::restoreLastValid);
        assertEquals("corrupt-primary", Files.readString(path));
    }

    @Test
    void missingPrimaryCannotOverwriteTheOnlyBackup() throws IOException {
        var path = temp.resolve("missing.json");
        var library = new AtlasPresetLibrary(path);
        var original = library.saveNew("Keep", TerrainSettings.defaults(), AtlasHeightTier.DEEP).orElseThrow();
        Files.move(path, temp.resolve("offline.json"));
        var backup = Files.readAllBytes(library.backupFile());
        assertTrue(library.canRestoreBackup());
        assertThrows(IOException.class, () -> library.saveNew("New", TerrainSettings.defaults(), AtlasHeightTier.STANDARD));
        assertArrayEquals(backup, Files.readAllBytes(library.backupFile()));
        assertEquals(original, library.restoreLastValid());
        assertEquals(original, library.read());
    }

    @Test
    void failedBackupDoesNotLeaveUiBehindCommittedPrimary() throws IOException {
        var library = new AtlasPresetLibrary(temp.resolve("readonly.json"));
        Files.createDirectory(library.backupFile());
        Files.writeString(library.backupFile().resolve("keep.txt"), "preserve");
        var saved = library.saveNew("Saved", TerrainSettings.defaults(), AtlasHeightTier.STANDARD).orElseThrow();
        assertTrue(library.backupWriteFailed());
        assertEquals(saved, library.read());
        assertEquals("preserve", Files.readString(library.backupFile().resolve("keep.txt")));
    }

    @Test
    void duplicateDoesNotSplitSurrogatePair() throws IOException {
        var library = new AtlasPresetLibrary(temp.resolve("unicode.json"));
        String name = "a".repeat(43) + "🌲é";
        library.saveNew(name, TerrainSettings.defaults(), AtlasHeightTier.TALL).orElseThrow();
        var copy = library.duplicate(name);
        assertEquals("a".repeat(43) + " (2)", copy.getLast().name());
        assertEquals(copy, library.read());
    }

    @Test
    void sf13ShortShareCodesCompressDrasticallyAndRoundTripLosslessly() throws IOException {
        AtlasLivingEffects builtin = new AtlasLivingEffects(AtlasPreset.STRATAFRONT.settings(), false);
        String sf2 = AtlasPresetLibrary.encodeShareCode(builtin, AtlasHeightTier.TALL);
        String sf13 = AtlasPresetLibrary.encodeShortShareCode(builtin, AtlasHeightTier.TALL);
        assertTrue(sf13.startsWith("SF13-"), "Short share code must start with SF13-: " + sf13);
        assertTrue(sf13.length() < 64, "Unmodified built-in SF13 code should be ultra-short (<64 chars), got " + sf13.length() + ": " + sf13);
        assertTrue(sf13.length() < sf2.length() / 4, "SF13 must be much shorter than SF2 (" + sf13.length() + " vs " + sf2.length() + ")");

        AtlasPresetLibrary.Preset decoded = AtlasPresetLibrary.decodeShareCode(sf13);
        assertEquals(builtin, decoded.effects());
        assertEquals(AtlasHeightTier.TALL, decoded.resolveHeight(AtlasHeightTier.STANDARD));

        // Verify legacy integer-ordinal SF13 codes remain decodable alongside stable string IDs
        var deflater = new java.util.zip.Deflater(java.util.zip.Deflater.BEST_COMPRESSION, true);
        byte[] legacyJson = "{\"b\":0,\"t\":2}".getBytes(StandardCharsets.UTF_8);
        deflater.setInput(legacyJson);
        deflater.finish();
        var baos = new ByteArrayOutputStream();
        byte[] buf = new byte[128];
        while (!deflater.finished()) {
            int n = deflater.deflate(buf);
            if (n > 0) baos.write(buf, 0, n);
        }
        deflater.end();
        String legacyOrdinalSf13 = "SF13-" + Base64.getUrlEncoder().withoutPadding().encodeToString(baos.toByteArray());
        AtlasPresetLibrary.Preset decodedLegacy = AtlasPresetLibrary.decodeShareCode(legacyOrdinalSf13);
        assertEquals(AtlasPreset.values()[0].settings(), decodedLegacy.settings());
        assertEquals(AtlasHeightTier.values()[2], decodedLegacy.resolveHeight(AtlasHeightTier.STANDARD));

        TerrainSettings tweaked = AtlasPreset.EXTENDED.settings()
            .withOption(WorldOption.FJORD_FREQUENCY, 0.85)
            .withOption(WorldOption.VOLCANO_FREQUENCY, 0.90);
        AtlasLivingEffects living = new AtlasLivingEffects(tweaked, true);
        String sf2Tweaked = AtlasPresetLibrary.encodeShareCode(living, AtlasHeightTier.DEEP);
        String sf13Tweaked = AtlasPresetLibrary.encodeShortShareCode(living, AtlasHeightTier.DEEP);
        System.out.printf("[Strata130V4] Share codes: builtin SF13=%d vs SF2=%d (%s) | tweaked SF13=%d vs SF2=%d (%s)%n",
            sf13.length(), sf2.length(), sf13, sf13Tweaked.length(), sf2Tweaked.length(), sf13Tweaked);
        assertTrue(sf13Tweaked.length() < sf2Tweaked.length(), "Tweaked SF13 must be shorter than SF2");

        AtlasPresetLibrary.Preset decodedTweaked = AtlasPresetLibrary.decodeShareCode(sf13Tweaked);
        assertEquals(living, decodedTweaked.effects());
        assertEquals(tweaked.options().get(WorldOption.FJORD_FREQUENCY.key()),
            decodedTweaked.settings().options().get(WorldOption.FJORD_FREQUENCY.key()));
        assertEquals(AtlasHeightTier.DEEP, decodedTweaked.resolveHeight(AtlasHeightTier.STANDARD));
    }

    static String compressed(String text) throws IOException {
        var bytes = new ByteArrayOutputStream();
        try (var gzip = new GZIPOutputStream(bytes)) {
            gzip.write(text.getBytes(StandardCharsets.UTF_8));
        }
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes.toByteArray());
    }
}
