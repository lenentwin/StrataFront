package dev.stratafront.terrain;

import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class TerrainSettingsTest {
    @Test
    void flowerDriftsAreSparseAndStrictlyBinaryInLegacyAndCurrentWorlds() {
        var legacy = TerrainSettings.CODEC.parse(JsonOps.INSTANCE,
            JsonParser.parseString("{\"world_options\":{\"meadow_flowers\":0}}")).getOrThrow();
        for (var base : new TerrainSettings[]{legacy, TerrainSettings.defaults()}) {
            assertFalse(base.naturalMeadowsEnabled());
            var enabled = base.withOption(WorldOption.NATURAL_MEADOWS, 1);
            assertTrue(enabled.naturalMeadowsEnabled());
            assertEquals(base.algorithmVersion(), enabled.algorithmVersion());
            assertEquals(base.option(WorldOption.MEADOW_FLOWERS), enabled.option(WorldOption.MEADOW_FLOWERS));
            var json = TerrainSettings.CODEC.encodeStart(JsonOps.INSTANCE, enabled).getOrThrow();
            assertEquals(enabled, TerrainSettings.CODEC.parse(JsonOps.INSTANCE, json).getOrThrow());
            assertEquals(base, enabled.withOption(WorldOption.NATURAL_MEADOWS, 0));
            var options = json.getAsJsonObject().getAsJsonObject("world_options");
            assertEquals(1, options.get("natural_meadows").getAsInt());
            for (double bad : new double[]{-1, 0.5, 2}) {
                assertThrows(IllegalArgumentException.class, () -> base.withOption(WorldOption.NATURAL_MEADOWS, bad));
                options.addProperty("natural_meadows", bad);
                assertTrue(TerrainSettings.CODEC.parse(JsonOps.INSTANCE, json).error().isPresent());
            }
        }
    }

    @Test
    void woodlandBiomesNeedBothSwitchesTheirParentAndTheirOwnPositiveWeight() {
        var legacy = TerrainSettings.CODEC.parse(JsonOps.INSTANCE, JsonParser.parseString("{}")).getOrThrow();
        for (var base : new TerrainSettings[]{legacy, TerrainSettings.defaults()}) {
            assertFalse(base.options().containsKey("woodland_biomes"));
            for (int mask = 0; mask < 4; mask++) {
                var previous = base.withOption(WorldOption.WOODLAND_MIX, mask & 1);
                var settings = previous.withOption(WorldOption.WOODLAND_BIOMES, mask >> 1);
                assertEquals(mask == 3, settings.woodlandBiomesEnabled());
                assertFalse(settings.woodlandBiomeEnabled(BiomeKind.SHIELD));
                assertEquals(previous, settings.withOption(WorldOption.WOODLAND_BIOMES, 0));
                var json = TerrainSettings.CODEC.encodeStart(JsonOps.INSTANCE, settings).getOrThrow();
                assertEquals(settings, TerrainSettings.CODEC.parse(JsonOps.INSTANCE, json).getOrThrow());
                assertEquals(base.algorithmVersion(), settings.algorithmVersion());
                var blocked = new TerrainSettings.BiomeRule(0, 1, 1, 0, 0);
                var noShield = settings.withRule(BiomeKind.SHIELD, blocked);
                assertFalse(noShield.woodlandBiomesEnabled());
                for (BiomeKind one : new BiomeKind[]{BiomeKind.ALDER_CARR, BiomeKind.LARCH_WOODLAND}) {
                    var other = one == BiomeKind.ALDER_CARR ? BiomeKind.LARCH_WOODLAND : BiomeKind.ALDER_CARR;
                    assertFalse(noShield.woodlandBiomeEnabled(one));
                    var excludeOne = settings.withRule(one, blocked);
                    assertFalse(excludeOne.woodlandBiomeEnabled(one));
                    assertEquals(mask == 3, excludeOne.woodlandBiomeEnabled(other));
                    var allow = settings.withRule(one, new TerrainSettings.BiomeRule(1e-10, 1, 1, 0, 0));
                    assertEquals(mask == 3, allow.woodlandBiomeEnabled(one));
                }
            }
        }
    }

    @Test
    void woodlandBiomeSwitchRejectsOtherNumbers() {
        for (double bad : new double[]{-1, 0.5, 2}) {
            assertThrows(IllegalArgumentException.class,
                () -> TerrainSettings.defaults().withOption(WorldOption.WOODLAND_BIOMES, bad));
            var json = JsonParser.parseString("{\"world_options\":{\"woodland_biomes\":" + bad + "}}");
            assertTrue(TerrainSettings.CODEC.parse(JsonOps.INSTANCE, json).error().isPresent());
        }
    }

    @Test
    void woodlandMixIsSparseAndIndependentOfBothCrownFeaturesAcrossVersions() {
        var legacy = TerrainSettings.CODEC.parse(JsonOps.INSTANCE, JsonParser.parseString("{}")).getOrThrow();
        for (var initial : new TerrainSettings[]{legacy, TerrainSettings.defaults()}) {
            for (int mask = 0; mask < 4; mask++) {
                var previous = initial.withOption(WorldOption.EDGE_CROWNS, mask & 1)
                    .withOption(WorldOption.TREE_SILHOUETTES, mask >> 1);
                var before = TerrainSettings.CODEC.encodeStart(JsonOps.INSTANCE, previous).getOrThrow();
                var base = TerrainSettings.CODEC.parse(JsonOps.INSTANCE, before).getOrThrow();
                assertFalse(base.woodlandMixEnabled());
                assertFalse(base.options().containsKey("woodland_mix"));
                var enabled = base.withOption(WorldOption.WOODLAND_MIX, 1);
                assertTrue(enabled.woodlandMixEnabled());
                assertEquals(initial.algorithmVersion(), enabled.algorithmVersion());
                assertEquals(previous.edgeCrownsEnabled(), enabled.edgeCrownsEnabled());
                assertEquals(previous.treeSilhouettesEnabled(), enabled.treeSilhouettesEnabled());
                var json = TerrainSettings.CODEC.encodeStart(JsonOps.INSTANCE, enabled).getOrThrow();
                assertEquals(1, json.getAsJsonObject().getAsJsonObject("world_options").get("woodland_mix").getAsInt());
                assertEquals(enabled, TerrainSettings.CODEC.parse(JsonOps.INSTANCE, json).getOrThrow());
                var disabled = enabled.withOption(WorldOption.WOODLAND_MIX, 0);
                assertEquals(previous, disabled);
                assertEquals(before, TerrainSettings.CODEC.encodeStart(JsonOps.INSTANCE, disabled).getOrThrow());
            }
        }
    }

    @Test
    void woodlandMixIsStrictlyBinary() {
        for (double bad : new double[]{-1, 0.5, 2, Double.NaN, Double.POSITIVE_INFINITY}) {
            assertThrows(IllegalArgumentException.class,
                () -> TerrainSettings.defaults().withOption(WorldOption.WOODLAND_MIX, bad));
        }
        for (int valid : new int[]{0, 1}) {
            var json = JsonParser.parseString("{\"world_options\":{\"woodland_mix\":" + valid + "}}");
            var settings = TerrainSettings.CODEC.parse(JsonOps.INSTANCE, json).getOrThrow();
            assertEquals(valid == 1, settings.woodlandMixEnabled());
        }
        for (double bad : new double[]{-1, 0.5, 2}) {
            var json = JsonParser.parseString("{\"world_options\":{\"woodland_mix\":" + bad + "}}");
            assertTrue(TerrainSettings.CODEC.parse(JsonOps.INSTANCE, json).error().isPresent());
        }
    }

    @Test
    void naturalTreeSilhouettesAreIndependentOfEdgeCrownsAndWaterfallStrataOnBothAlgorithms() {
        var legacy = TerrainSettings.CODEC.parse(JsonOps.INSTANCE, JsonParser.parseString("{}")).getOrThrow();
        for (var initial : new TerrainSettings[]{legacy, TerrainSettings.defaults()}) {
            for (int mask = 0; mask < 4; mask++) {
                var previous = initial.withOption(WorldOption.EDGE_CROWNS, mask & 1)
                    .withOption(WorldOption.WATERFALL_STRATA, (mask >> 1) & 1);
                var before = TerrainSettings.CODEC.encodeStart(JsonOps.INSTANCE, previous).getOrThrow();
                var base = TerrainSettings.CODEC.parse(JsonOps.INSTANCE, before).getOrThrow();
                assertFalse(base.treeSilhouettesEnabled());
                assertFalse(base.options().containsKey("tree_silhouettes"));
                var enabled = base.withOption(WorldOption.TREE_SILHOUETTES, 1);
                assertTrue(enabled.treeSilhouettesEnabled());
                assertEquals(initial.algorithmVersion(), enabled.algorithmVersion());
                assertEquals(previous.edgeCrownsEnabled(), enabled.edgeCrownsEnabled());
                assertEquals(previous.waterfallStrataEnabled(), enabled.waterfallStrataEnabled());
                var json = TerrainSettings.CODEC.encodeStart(JsonOps.INSTANCE, enabled).getOrThrow();
                assertEquals(1, json.getAsJsonObject().getAsJsonObject("world_options").get("tree_silhouettes").getAsInt());
                assertEquals(enabled, TerrainSettings.CODEC.parse(JsonOps.INSTANCE, json).getOrThrow());
                var disabled = enabled.withOption(WorldOption.TREE_SILHOUETTES, 0);
                assertEquals(previous, disabled);
                assertEquals(before, TerrainSettings.CODEC.encodeStart(JsonOps.INSTANCE, disabled).getOrThrow());
            }
        }
    }

    @Test
    void naturalTreeSilhouettesOnlyAcceptZeroOrOne() {
        for (double bad : new double[]{-1, 0.5, 2}) {
            assertThrows(IllegalArgumentException.class,
                () -> TerrainSettings.defaults().withOption(WorldOption.TREE_SILHOUETTES, bad));
            var json = JsonParser.parseString("{\"world_options\":{\"tree_silhouettes\":" + bad + "}}");
            assertTrue(TerrainSettings.CODEC.parse(JsonOps.INSTANCE, json).error().isPresent());
        }
    }

    @Test
    void waterfallStrataOnlyAcceptSparseExplicitOptInOnAllOlderSettings() {
        var legacy = TerrainSettings.CODEC.parse(JsonOps.INSTANCE, JsonParser.parseString("{}")).getOrThrow();
        var previous = TerrainSettings.defaults().withOption(WorldOption.VERTICAL_BIOMES, 1)
            .withOption(WorldOption.SCENIC_DETAIL, 1).withOption(WorldOption.ALPINE_SHALLOWS, 1)
            .withOption(WorldOption.EDGE_CROWNS, 1);
        for (var base : new TerrainSettings[]{legacy, TerrainSettings.defaults(), previous}) {
            assertFalse(base.waterfallStrataEnabled());
            assertFalse(base.options().containsKey("waterfall_strata"));
            var enabled = base.withOption(WorldOption.WATERFALL_STRATA, 1);
            assertTrue(enabled.waterfallStrataEnabled());
            assertEquals(base.algorithmVersion(), enabled.algorithmVersion());
            assertEquals(base.alpineShallowsEnabled(), enabled.alpineShallowsEnabled());
            var json = TerrainSettings.CODEC.encodeStart(JsonOps.INSTANCE, enabled).getOrThrow();
            var options = json.getAsJsonObject().getAsJsonObject("world_options");
            assertEquals(1, options.get("waterfall_strata").getAsInt());
            assertEquals(enabled, TerrainSettings.CODEC.parse(JsonOps.INSTANCE, json).getOrThrow());
            assertEquals(base, enabled.withOption(WorldOption.WATERFALL_STRATA, 0));
            for (double bad : new double[]{-1, 0.5, 2}) {
                assertThrows(IllegalArgumentException.class, () -> base.withOption(WorldOption.WATERFALL_STRATA, bad));
                options.addProperty("waterfall_strata", bad);
                assertTrue(TerrainSettings.CODEC.parse(JsonOps.INSTANCE, json).error().isPresent());
            }
        }
    }

    @Test
    void edgeCrownsRequireSparseExplicitOptInOnAllOlderSettings() {
        var legacy = TerrainSettings.CODEC.parse(JsonOps.INSTANCE, JsonParser.parseString("{}")).getOrThrow();
        var previous = TerrainSettings.defaults().withOption(WorldOption.VERTICAL_BIOMES, 1)
            .withOption(WorldOption.SCENIC_DETAIL, 1).withOption(WorldOption.ALPINE_SHALLOWS, 1);
        for (var base : new TerrainSettings[]{legacy, TerrainSettings.defaults(), previous}) {
            assertFalse(base.edgeCrownsEnabled());
            var enabled = base.withOption(WorldOption.EDGE_CROWNS, 1);
            assertTrue(enabled.edgeCrownsEnabled());
            assertEquals(base.algorithmVersion(), enabled.algorithmVersion());
            var json = TerrainSettings.CODEC.encodeStart(JsonOps.INSTANCE, enabled).getOrThrow();
            var options = json.getAsJsonObject().getAsJsonObject("world_options");
            assertEquals(1, options.get("edge_crowns").getAsInt());
            assertEquals(enabled, TerrainSettings.CODEC.parse(JsonOps.INSTANCE, json).getOrThrow());
            assertEquals(base, enabled.withOption(WorldOption.EDGE_CROWNS, 0));
            for (double bad : new double[]{-1, 0.5, 2}) {
                assertThrows(IllegalArgumentException.class, () -> base.withOption(WorldOption.EDGE_CROWNS, bad));
                options.addProperty("edge_crowns", bad);
                assertTrue(TerrainSettings.CODEC.parse(JsonOps.INSTANCE, json).error().isPresent());
            }
        }
    }

    @Test
    void alpineShallowsAreSparseAndIndependentAcrossAlgorithmVersions() {
        var legacy = TerrainSettings.CODEC.parse(JsonOps.INSTANCE, JsonParser.parseString("{}")).getOrThrow();
        var previous = TerrainSettings.defaults().withOption(WorldOption.VERTICAL_BIOMES, 1)
            .withOption(WorldOption.SCENIC_DETAIL, 1);
        for (var base : new TerrainSettings[]{legacy, TerrainSettings.defaults(), previous}) {
            assertFalse(base.alpineShallowsEnabled());
            var enabled = base.withOption(WorldOption.ALPINE_SHALLOWS, 1);
            assertTrue(enabled.alpineShallowsEnabled());
            assertEquals(base.algorithmVersion(), enabled.algorithmVersion());
            assertEquals(base.verticalBiomesEnabled(), enabled.verticalBiomesEnabled());
            assertEquals(base.scenicDetailEnabled(), enabled.scenicDetailEnabled());
            var json = TerrainSettings.CODEC.encodeStart(JsonOps.INSTANCE, enabled).getOrThrow();
            var options = json.getAsJsonObject().getAsJsonObject("world_options");
            assertEquals(1, options.get("alpine_shallows").getAsInt());
            assertEquals(enabled, TerrainSettings.CODEC.parse(JsonOps.INSTANCE, json).getOrThrow());
            assertEquals(base, enabled.withOption(WorldOption.ALPINE_SHALLOWS, 0));
            for (double bad : new double[]{-1, 0.5, 2}) {
                assertThrows(IllegalArgumentException.class, () -> base.withOption(WorldOption.ALPINE_SHALLOWS, bad));
                options.addProperty("alpine_shallows", bad);
                assertTrue(TerrainSettings.CODEC.parse(JsonOps.INSTANCE, json).error().isPresent());
            }
        }
    }

    @Test
    void scenicDetailRequiresExplicitOptInAndIsIndependentOfCaveBiomes() {
        var legacy = TerrainSettings.CODEC.parse(JsonOps.INSTANCE, JsonParser.parseString(
            "{\"world_options\":{\"massif_variation\":2.5,\"spur_strength\":0.8}}")).getOrThrow();
        for (var base : new TerrainSettings[]{legacy, TerrainSettings.defaults(),
                TerrainSettings.defaults().withOption(WorldOption.VERTICAL_BIOMES, 1)}) {
            assertFalse(base.scenicDetailEnabled());
            var active = base.withOption(WorldOption.SCENIC_DETAIL, 1);
            assertTrue(active.scenicDetailEnabled());
            assertEquals(base.algorithmVersion(), active.algorithmVersion());
            assertEquals(base.verticalBiomesEnabled(), active.verticalBiomesEnabled());
            var json = TerrainSettings.CODEC.encodeStart(JsonOps.INSTANCE, active).getOrThrow();
            var options = json.getAsJsonObject().getAsJsonObject("world_options");
            assertEquals(1, options.get("scenic_detail").getAsInt());
            assertEquals(active, TerrainSettings.CODEC.parse(JsonOps.INSTANCE, json).getOrThrow());
            assertEquals(base, active.withOption(WorldOption.SCENIC_DETAIL, 0));
            for (double bad : new double[]{-1, 0.5, 2}) {
                assertThrows(IllegalArgumentException.class, () -> base.withOption(WorldOption.SCENIC_DETAIL, bad));
                options.addProperty("scenic_detail", bad);
                assertTrue(TerrainSettings.CODEC.parse(JsonOps.INSTANCE, json).error().isPresent());
            }
        }
    }

    @Test
    void caveBiomeOptInIsSparseAndIndependentOfAlgorithmVersion() {
        var old = TerrainSettings.CODEC.parse(JsonOps.INSTANCE, JsonParser.parseString(
            "{\"world_options\":{\"custom_future_option\":2.5}}")).getOrThrow();
        assertTrue(old.isLegacyAlgorithmVersion());
        assertEquals(2.5, old.options().get("custom_future_option").doubleValue());
        for (var base : new TerrainSettings[]{old, TerrainSettings.defaults()}) {
            assertFalse(base.verticalBiomesEnabled());
            var enabled = base.withOption(WorldOption.VERTICAL_BIOMES, 1);
            assertTrue(enabled.verticalBiomesEnabled());
            assertEquals(base.algorithmVersion(), enabled.algorithmVersion());
            var json = TerrainSettings.CODEC.encodeStart(JsonOps.INSTANCE, enabled).getOrThrow();
            var options = json.getAsJsonObject().getAsJsonObject("world_options");
            assertEquals(1.0, options.get("vertical_biomes").getAsDouble());
            var decoded = TerrainSettings.CODEC.parse(JsonOps.INSTANCE, json).getOrThrow();
            assertEquals(enabled, decoded);
            var disabled = decoded.withOption(WorldOption.VERTICAL_BIOMES, 0);
            assertEquals(base, disabled);
            assertFalse(disabled.options().containsKey("vertical_biomes"));
            options.addProperty("vertical_biomes", 0);
            assertFalse(TerrainSettings.CODEC.parse(JsonOps.INSTANCE, json).getOrThrow().verticalBiomesEnabled());
        }
    }

    @Test
    void caveBiomeFlagRejectsAmbiguousValuesInApiAndSerializedWorlds() {
        for (double value : new double[]{-1, 0.5, 2, Double.NaN, Double.POSITIVE_INFINITY}) {
            assertThrows(IllegalArgumentException.class, () ->
                TerrainSettings.defaults().withOption(WorldOption.VERTICAL_BIOMES, value));
            if (!Double.isFinite(value)) continue;
            var json = JsonParser.parseString("{\"world_options\":{\"vertical_biomes\":" + value + "}}");
            assertTrue(TerrainSettings.CODEC.parse(JsonOps.INSTANCE, json).error().isPresent());
        }
    }

    @Test
    void codecRoundTripPreservesCavesAndWaterfalls() {
        CaveSettings caves = CaveSettings.DEFAULTS;
        caves = CaveSettings.CaveControl.ROOF_COVER.write(caves, 24);
        caves = CaveSettings.CaveControl.WATER_BUFFER.write(caves, 12);
        caves = CaveSettings.CaveControl.MEGACAVERN_HEIGHT.write(caves, 96);
        caves = CaveSettings.CaveControl.MEGACAVERN_PILLAR_CHANCE.write(caves, 0.55);
        caves = CaveSettings.CaveControl.ENTRANCE_MEGA_DIAMETER.write(caves, 72);

        WaterfallSettings falls = WaterfallSettings.Control.POOL_RADIUS.write(WaterfallSettings.DEFAULTS, 28.5);
        falls = WaterfallSettings.Control.PRESSURE.write(falls, 2.25);

        TerrainSettings original = TerrainSettings.defaults()
            .withCaves(caves)
            .withWaterfalls(falls);

        JsonElement encoded = TerrainSettings.CODEC.encodeStart(JsonOps.INSTANCE, original)
            .getOrThrow(IllegalStateException::new);
        TerrainSettings decoded = TerrainSettings.CODEC.parse(JsonOps.INSTANCE, encoded)
            .getOrThrow(IllegalStateException::new);

        assertEquals(original.caves(), decoded.caves());
        assertEquals(original.waterfalls(), decoded.waterfalls());
        assertEquals(28.5, decoded.waterfallSettings().poolRadius(), 1e-9);
        assertEquals(2.25, decoded.waterfallSettings().pressure(), 1e-9);
    }

    @Test
    void legacyWaterfallOptionsStaySyncedWhenExplicitWaterfallsPresent() {
        TerrainSettings settings = TerrainSettings.defaults()
            .withWaterfalls(WaterfallSettings.DEFAULTS)
            .withOption(WorldOption.FALL_CHANCE, 0.42)
            .withOption(WorldOption.FALL_MIN_DROP, 14)
            .withOption(WorldOption.FALL_MAX_DROP, 120)
            .withOption(WorldOption.FALL_POOL_DEPTH, 4)
            .withOption(WorldOption.FALL_SLOT_WIDTH, 18);

        WaterfallSettings resolved = settings.waterfallSettings();
        assertEquals(0.42, resolved.chance(), 1e-9);
        assertEquals(14, resolved.minimumDrop(), 1e-9);
        assertEquals(120, resolved.maximumDrop(), 1e-9);
        assertEquals(4, resolved.poolDepth(), 1e-9);
        assertEquals(18, resolved.width(), 1e-9);
    }

    @Test
    void caveControlRejectsOutOfRangeAndNonIntegerValues() {
        assertTrue(CaveSettings.CaveControl.ROOF_COVER.accepts(16));
        assertFalse(CaveSettings.CaveControl.ROOF_COVER.accepts(16.5));
        assertFalse(CaveSettings.CaveControl.ROOF_COVER.accepts(4));
        assertFalse(CaveSettings.CaveControl.ROOF_COVER.accepts(100));

        assertTrue(CaveSettings.CaveControl.MEGACAVERN_PILLAR_CHANCE.accepts(0.5));
        assertFalse(CaveSettings.CaveControl.MEGACAVERN_PILLAR_CHANCE.accepts(1.5));
        assertFalse(CaveSettings.CaveControl.MEGACAVERN_PILLAR_CHANCE.accepts(Double.NaN));
    }

    @Test
    void algorithmVersionPersistsAndLegacySettingsDecodeWithoutVersion() {
        TerrainSettings current = TerrainSettings.defaults();
        assertEquals(TerrainSettings.CURRENT_ALGORITHM_VERSION, current.algorithmVersion());
        assertFalse(current.isLegacyAlgorithmVersion());

        JsonElement encoded = TerrainSettings.CODEC.encodeStart(JsonOps.INSTANCE, current)
            .getOrThrow(IllegalStateException::new);
        assertEquals(
            TerrainSettings.CURRENT_ALGORITHM_VERSION,
            encoded.getAsJsonObject().get("algorithm_version").getAsInt(),
            "Encoded settings must always record algorithm_version even for defaults"
        );

        TerrainSettings roundTripped = TerrainSettings.CODEC.parse(JsonOps.INSTANCE, encoded)
            .getOrThrow(IllegalStateException::new);
        assertEquals(current, roundTripped);

        // Legacy world/preset JSON missing algorithm_version decodes cleanly with LEGACY_ALGORITHM_VERSION (0)
        var legacyObj = encoded.getAsJsonObject().deepCopy();
        legacyObj.remove("algorithm_version");
        TerrainSettings legacy = TerrainSettings.CODEC.parse(JsonOps.INSTANCE, legacyObj)
            .getOrThrow(IllegalStateException::new);
        assertEquals(TerrainSettings.LEGACY_ALGORITHM_VERSION, legacy.algorithmVersion());
        assertTrue(legacy.isLegacyAlgorithmVersion());
        assertTrue(legacy.sameParametersAs(current));

        // Modifying options preserves legacy algorithmVersion instead of silently rewriting it
        TerrainSettings legacyEdited = legacy.withOption(WorldOption.COASTAL_PLATEAU_MAX, 0);
        assertEquals(TerrainSettings.LEGACY_ALGORITHM_VERSION, legacyEdited.algorithmVersion());

        // Minimal preset JSON with only algorithm_version=1 decodes identical to current defaults
        var minimalCurrent = new com.google.gson.JsonObject();
        minimalCurrent.addProperty("algorithm_version", TerrainSettings.CURRENT_ALGORITHM_VERSION);
        TerrainSettings fromMinimal = TerrainSettings.CODEC.parse(JsonOps.INSTANCE, minimalCurrent)
            .getOrThrow(IllegalStateException::new);
        assertEquals(current, fromMinimal);

        // Negative algorithm versions are rejected
        var invalidObj = encoded.getAsJsonObject().deepCopy();
        invalidObj.addProperty("algorithm_version", -1);
        assertTrue(TerrainSettings.CODEC.parse(JsonOps.INSTANCE, invalidObj).error().isPresent());
    }
}
