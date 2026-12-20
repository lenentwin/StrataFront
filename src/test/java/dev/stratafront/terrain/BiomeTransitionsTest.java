package dev.stratafront.terrain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

final class BiomeTransitionsTest {
    private static final long SEED = -3533371258483979407L;

    private static TerrainSettings modernSettings() {
        return TerrainSettings.defaults()
            .withOption(WorldOption.REGIONAL_IDENTITY, 1)
            .withOption(WorldOption.REGIONAL_BIOMES, 1)
            .withOption(WorldOption.OCEAN_REWORK, 1)
            .withOption(WorldOption.RIVER_REWORK, 1)
            .withOption(WorldOption.ISLAND_PROFILE, 5)
            .withOption(WorldOption.WATER_WIND_TRACES, 0);
    }

    @Test
    void ecotoneScatteringIncreasesBorderInterpenetrationWithoutBreakingSafetyInvariants() {
        TerrainSettings settings = modernSettings();
        TerrainEngine engine = new TerrainEngine(SEED, settings);

        int rawCrossings = 0;
        int warpedCrossings = 0;
        int checked = 0;

        for (int z = -2048; z <= 2048; z += 64) {
            BiomeKind prevRaw = null;
            BiomeKind prevWarped = null;
            for (int x = -2048; x <= 2048; x += 4) {
                TerrainEngine.Column col = engine.sample(x, z);
                BiomeKind raw = engine.surfaceBiome(x, z, col);
                BiomeKind warped = BiomeTransitions.resolveSurfaceBiome(engine, SEED, x, z, col);
                checked++;

                // Water, rivers, lakes, waterfalls, beaches, cliffs, and underground columns must stay pinned.
                if (col.river() || col.lake() || col.waterfall() || col.coastalDrop() > 0.0 || col.underground().present()
                    || raw == BiomeKind.BEACH || raw == BiomeKind.STONY_SHORE
                    || raw == BiomeKind.RIVER || raw == BiomeKind.FROZEN_RIVER
                    || raw == BiomeKind.WHITE_CLIFFS || raw == BiomeKind.SEA_CLIFFS
                    || raw == BiomeKind.VOLCANIC_CALDERA || raw == BiomeKind.TSINGY_SPIRES
                    || raw == BiomeKind.DESERT_OASIS || raw == BiomeKind.BRYCE_HOODOOS || raw == BiomeKind.SHIELD) {
                    assertEquals(raw, warped, "Protected column changed at (" + x + "," + z + ")");
                }

                // Hot-dry <-> snowy transitions must never be introduced.
                assertFalse(unphysicalHotCold(raw, warped),
                    "Unphysical hot/cold scatter from " + raw + " to " + warped + " at (" + x + "," + z + ")");

                if (prevRaw != null && raw != prevRaw) {
                    rawCrossings++;
                }
                if (prevWarped != null && warped != prevWarped) {
                    warpedCrossings++;
                    assertFalse(unphysicalHotCold(prevWarped, warped),
                        "Unphysical hot/cold neighbor " + prevWarped + " <-> " + warped + " at (" + x + "," + z + ")");
                }
                prevRaw = raw;
                prevWarped = warped;
            }
        }

        assertTrue(checked > 50_000, "Expected broad biome scan, got " + checked);
        assertTrue(rawCrossings > 0, "Expected biome boundaries in scan window");
        assertTrue(warpedCrossings > rawCrossings,
            "Expected organic ecotone scattering to increase boundary interpenetration: raw="
                + rawCrossings + ", warped=" + warpedCrossings);
    }

    @Test
    void ecotoneScatteringIsDeterministicAndRespectsLegacyMode() {
        TerrainSettings modern = modernSettings();
        TerrainEngine modernEngine = new TerrainEngine(SEED, modern);

        int n = 64;
        BiomeKind[] forward = new BiomeKind[n];
        RegionalHabitat.Region[] regionForward = new RegionalHabitat.Region[n];
        for (int i = 0; i < n; i++) {
            int x = -512 + i * 16;
            int z = 256 + (i & 7) * 12;
            TerrainEngine.Column col = modernEngine.sample(x, z);
            forward[i] = BiomeTransitions.resolveSurfaceBiome(modernEngine, SEED, x, z, col);
            regionForward[i] = BiomeTransitions.resolveSurfaceRegion(modernEngine, SEED, x, z, col);
        }
        for (int i = n - 1; i >= 0; i--) {
            int x = -512 + i * 16;
            int z = 256 + (i & 7) * 12;
            TerrainEngine.Column col = modernEngine.sample(x, z);
            assertEquals(forward[i], BiomeTransitions.resolveSurfaceBiome(modernEngine, SEED, x, z, col));
            assertEquals(regionForward[i], BiomeTransitions.resolveSurfaceRegion(modernEngine, SEED, x, z, col));
        }

        TerrainSettings legacy = TerrainSettings.defaults().withAlgorithmVersion(TerrainSettings.V1_ALGORITHM_VERSION);
        TerrainEngine legacyEngine = new TerrainEngine(SEED, legacy);
        for (int x = -256; x <= 256; x += 32) {
            TerrainEngine.Column col = legacyEngine.sample(x, 0);
            assertEquals(
                legacyEngine.surfaceBiome(x, 0, col),
                BiomeTransitions.resolveSurfaceBiome(legacyEngine, SEED, x, 0, col),
                "Legacy mode must not alter biome IDs"
            );
            assertEquals(
                RegionalHabitat.classify(legacyEngine, SEED, x, 0, col),
                BiomeTransitions.resolveSurfaceRegion(legacyEngine, SEED, x, 0, col),
                "Legacy mode must not alter regional classification"
            );
        }
    }

    private static boolean unphysicalHotCold(BiomeKind a, BiomeKind b) {
        boolean aHot = a == BiomeKind.DESERT || a == BiomeKind.BADLANDS || a == BiomeKind.WOODED_BADLANDS;
        boolean bHot = b == BiomeKind.DESERT || b == BiomeKind.BADLANDS || b == BiomeKind.WOODED_BADLANDS;
        boolean aSnow = a == BiomeKind.SNOWY_PLAINS || a == BiomeKind.SNOWY_TAIGA || a == BiomeKind.FROZEN_PEAKS || a == BiomeKind.TUNDRA;
        boolean bSnow = b == BiomeKind.SNOWY_PLAINS || b == BiomeKind.SNOWY_TAIGA || b == BiomeKind.FROZEN_PEAKS || b == BiomeKind.TUNDRA;
        return (aHot && bSnow) || (bHot && aSnow);
    }
}
