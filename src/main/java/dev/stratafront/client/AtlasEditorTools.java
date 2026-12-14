package dev.stratafront.client;

import dev.stratafront.terrain.BiomeKind;
import dev.stratafront.terrain.TerrainSettings;

/**
 * Pure editor helpers for per-tab reset (N083) and world profile summary (N081) in the Atlas screen.
 */
final class AtlasEditorTools {
    private static final double NOMINAL_MOUNTAIN_HEIGHT = 1500.0;

    private AtlasEditorTools() {}

    record ProfileSummary(
        int heightBlocks,
        int minY,
        int maxY,
        int peakBlocks,
        int modifiedParameters,
        boolean livingWorld,
        double villageFrequency,
        double outpostFrequency,
        double landmarkFrequency
    ) {}

    /**
     * Resets only the parameters belonging to {@code tab} back to {@code defaults}, preserving all other tabs,
     * algorithm version, and any locked Living World toggles.
     */
    static TerrainSettings resetTab(TerrainSettings current, TerrainSettings defaults,
                                    AtlasParameter.Tab tab, BiomeKind selectedBiome,
                                    AtlasLivingEffects effects) {
        TerrainSettings updated = current;
        BiomeKind biome = selectedBiome == null ? BiomeKind.PLAINS : selectedBiome;
        for (AtlasParameter parameter : tab.parameters()) {
            if (parameter.inheritedFromShield(biome)) continue;
            if (effects != null && effects.locks(parameter)) continue;
            updated = parameter.write(updated, biome, parameter.read(defaults, biome));
        }
        return updated;
    }

    /** Builds a compact, read-only summary of the active world configuration before world creation. */
    static ProfileSummary summarize(TerrainSettings settings, AtlasHeightTier tier, boolean livingWorld) {
        AtlasHeightTier activeTier = tier == null ? AtlasHeightTier.STANDARD : tier;
        int modified = AtlasCompare.diff(TerrainSettings.defaults(), settings).size();
        int peaks = (int) Math.round(settings.mountains() * NOMINAL_MOUNTAIN_HEIGHT);
        return new ProfileSummary(
            activeTier.height(),
            activeTier.minY(),
            activeTier.maxY(),
            peaks,
            modified,
            livingWorld,
            settings.villageFrequency(),
            settings.outpostFrequency(),
            settings.landmarkFrequency()
        );
    }
}
