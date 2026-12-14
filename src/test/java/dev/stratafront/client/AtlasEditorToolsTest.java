package dev.stratafront.client;

import dev.stratafront.terrain.BiomeKind;
import dev.stratafront.terrain.TerrainSettings;
import dev.stratafront.terrain.WorldOption;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class AtlasEditorToolsTest {
    @Test
    void settlementFrequenciesAreSearchableBoundedAndIndependent() {
        var defaults = TerrainSettings.defaults();
        assertEquals(1.0, defaults.villageFrequency(), 1e-9);
        assertEquals(1.0, defaults.outpostFrequency(), 1e-9);
        assertEquals(1.0, defaults.landmarkFrequency(), 1e-9);

        for (AtlasParameter p : new AtlasParameter[]{
                AtlasParameter.VILLAGE_FREQUENCY, AtlasParameter.OUTPOST_FREQUENCY, AtlasParameter.LANDMARK_FREQUENCY}) {
            assertEquals(AtlasParameter.Tab.DETAILS, p.tab());
            assertFalse(p.isToggle());
            assertTrue(p.accepts(0.0));
            assertTrue(p.accepts(0.5));
            assertTrue(p.accepts(1.0));
            assertFalse(p.accepts(-0.1));
            assertFalse(p.accepts(1.1));
        }

        assertEquals(AtlasParameter.VILLAGE_FREQUENCY, AtlasParameterSearch.search("Частота деревень").getFirst());
        assertEquals(AtlasParameter.VILLAGE_FREQUENCY, AtlasParameterSearch.search("Village frequency").getFirst());
        assertEquals(AtlasParameter.OUTPOST_FREQUENCY, AtlasParameterSearch.search("Частота аванпостов").getFirst());
        assertEquals(AtlasParameter.OUTPOST_FREQUENCY, AtlasParameterSearch.search("Outpost frequency").getFirst());
        assertEquals(AtlasParameter.LANDMARK_FREQUENCY, AtlasParameterSearch.search("Частота ориентиров").getFirst());
        assertEquals(AtlasParameter.LANDMARK_FREQUENCY, AtlasParameterSearch.search("Landmark frequency").getFirst());
        assertTrue(AtlasParameterSearch.search("караван-сарай").contains(AtlasParameter.LANDMARK_FREQUENCY));
        assertTrue(AtlasParameterSearch.search("caravanserai").contains(AtlasParameter.LANDMARK_FREQUENCY));

        var noVillages = defaults.withOption(WorldOption.VILLAGE_FREQUENCY, 0.0);
        assertEquals(0.0, noVillages.villageFrequency(), 1e-9);
        assertEquals(1.0, noVillages.outpostFrequency(), 1e-9);
        assertEquals(1.0, noVillages.landmarkFrequency(), 1e-9);
    }

    @Test
    void resetTabResetsOnlySelectedTabAndPreservesOtherTabs() {
        var defaults = TerrainSettings.defaults();
        var edited = defaults
            .withOption(WorldOption.VILLAGE_FREQUENCY, 0.25)
            .withOption(WorldOption.OUTPOST_FREQUENCY, 0.0)
            .withOption(WorldOption.OROGRAPHIC_MOISTURE, 0.75)
            .withOption(WorldOption.FJORD_FREQUENCY, 0.6);

        var resetDetails = AtlasEditorTools.resetTab(edited, defaults, AtlasParameter.Tab.DETAILS, BiomeKind.PLAINS, null);
        assertEquals(1.0, resetDetails.villageFrequency(), 1e-9);
        assertEquals(1.0, resetDetails.outpostFrequency(), 1e-9);
        assertEquals(0.75, resetDetails.option(WorldOption.OROGRAPHIC_MOISTURE), 1e-9,
            "Climate tab option must remain untouched when resetting Details tab");
        assertEquals(0.6, resetDetails.option(WorldOption.FJORD_FREQUENCY), 1e-9,
            "Geometry tab option must remain untouched when resetting Details tab");

        var resetClimate = AtlasEditorTools.resetTab(resetDetails, defaults, AtlasParameter.Tab.CLIMATE, BiomeKind.PLAINS, null);
        assertEquals(0.0, resetClimate.option(WorldOption.OROGRAPHIC_MOISTURE), 1e-9);
        assertEquals(0.6, resetClimate.option(WorldOption.FJORD_FREQUENCY), 1e-9);
    }

    @Test
    void profileSummaryReflectsHeightPeaksModificationsAndSettlementFrequencies() {
        var base = TerrainSettings.defaults();
        var baseSummary = AtlasEditorTools.summarize(base, AtlasHeightTier.STANDARD, false);
        assertEquals(AtlasHeightTier.STANDARD.height(), baseSummary.heightBlocks());
        assertEquals(0, baseSummary.modifiedParameters());
        assertEquals(1.0, baseSummary.villageFrequency(), 1e-9);
        assertFalse(baseSummary.livingWorld());

        var custom = base
            .withOption(WorldOption.VILLAGE_FREQUENCY, 0.5)
            .withOption(WorldOption.LANDMARK_FREQUENCY, 0.0);
        var customSummary = AtlasEditorTools.summarize(custom, AtlasHeightTier.ABYSS_4K, true);
        assertEquals(4096, customSummary.heightBlocks());
        assertEquals(-304, customSummary.minY());
        assertEquals(3792, customSummary.maxY());
        assertEquals(2, customSummary.modifiedParameters());
        assertTrue(customSummary.livingWorld());
        assertEquals(0.5, customSummary.villageFrequency(), 1e-9);
        assertEquals(1.0, customSummary.outpostFrequency(), 1e-9);
        assertEquals(0.0, customSummary.landmarkFrequency(), 1e-9);
    }
}
