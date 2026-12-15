package dev.stratafront.client;

import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import dev.stratafront.terrain.BiomeKind;
import dev.stratafront.terrain.TerrainSettings;
import dev.stratafront.terrain.WorldOption;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class AtlasEditorToolsTest {
    @Test
    void resetTabResetsOnlySelectedTabAndPreservesOtherTabs() {
        var defaults = TerrainSettings.defaults();
        var edited = defaults
            .withOption(WorldOption.STRATA_THICKNESS, 18.0)
            .withOption(WorldOption.OROGRAPHIC_MOISTURE, 0.75)
            .withOption(WorldOption.FJORD_FREQUENCY, 0.6);

        var resetDetails = AtlasEditorTools.resetTab(edited, defaults, AtlasParameter.Tab.DETAILS, BiomeKind.PLAINS, null);
        assertEquals(defaults.option(WorldOption.STRATA_THICKNESS), resetDetails.option(WorldOption.STRATA_THICKNESS), 1e-9);
        assertEquals(0.75, resetDetails.option(WorldOption.OROGRAPHIC_MOISTURE), 1e-9,
            "Climate tab option must remain untouched when resetting Details tab");
        assertEquals(0.6, resetDetails.option(WorldOption.FJORD_FREQUENCY), 1e-9,
            "Geometry tab option must remain untouched when resetting Details tab");

        var resetClimate = AtlasEditorTools.resetTab(resetDetails, defaults, AtlasParameter.Tab.CLIMATE, BiomeKind.PLAINS, null);
        assertEquals(0.0, resetClimate.option(WorldOption.OROGRAPHIC_MOISTURE), 1e-9);
        assertEquals(0.6, resetClimate.option(WorldOption.FJORD_FREQUENCY), 1e-9);
    }

    @Test
    void profileSummaryReflectsHeightPeaksAndModifications() {
        var base = TerrainSettings.defaults();
        var baseSummary = AtlasEditorTools.summarize(base, AtlasHeightTier.STANDARD, false);
        assertEquals(AtlasHeightTier.STANDARD.height(), baseSummary.heightBlocks());
        assertEquals(0, baseSummary.modifiedParameters());
        assertFalse(baseSummary.livingWorld());

        var custom = base
            .withOption(WorldOption.OROGRAPHIC_MOISTURE, 0.5)
            .withOption(WorldOption.FJORD_FREQUENCY, 0.4);
        var customSummary = AtlasEditorTools.summarize(custom, AtlasHeightTier.ABYSS_4K, true);
        assertEquals(4096, customSummary.heightBlocks());
        assertEquals(-304, customSummary.minY());
        assertEquals(3792, customSummary.maxY());
        assertEquals(2, customSummary.modifiedParameters());
        assertTrue(customSummary.livingWorld());
    }

    @Test
    void savedSettingsWithLegacyCustomStructureFrequencyKeysStillDecodeCleanly() {
        String legacyDev7Json = """
            {
              "algorithm_version": 1,
              "world_options": {
                "scenic_detail": 1,
                "village_frequency": 0.5,
                "outpost_frequency": 0.0,
                "landmark_frequency": 1.0,
                "fjord_frequency": 0.35
              }
            }
            """;
        var parsed = TerrainSettings.CODEC.parse(JsonOps.INSTANCE, JsonParser.parseString(legacyDev7Json));
        assertTrue(parsed.result().isPresent(), "Legacy dev.7/dev.8 settings with frequency keys must decode without error");
        var settings = parsed.result().get();
        assertTrue(settings.scenicDetailEnabled());
        assertEquals(0.35, settings.option(WorldOption.FJORD_FREQUENCY), 1e-9);
    }
}
