package dev.stratafront.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.stratafront.net.RegionalAtmospherePayloads;
import dev.stratafront.terrain.BiomeKind;
import dev.stratafront.terrain.RegionalBiomes;
import dev.stratafront.terrain.TerrainEngine;
import dev.stratafront.terrain.TerrainSettings;
import dev.stratafront.terrain.WorldOption;
import java.util.EnumSet;
import java.util.Set;
import org.junit.jupiter.api.Test;

final class RegionalBiomesTest {
    private static final long SEED = -7282931717569368816L;

    @Test
    void defaultsKeepRegionalBiomesOffAndAllPresetsEnableThem() {
        assertFalse(TerrainSettings.defaults().regionalBiomesEnabled());
        for (AtlasPreset preset : AtlasPreset.values()) {
            assertTrue(preset.settings().regionalBiomesEnabled(), "Preset must enable regional_biomes: " + preset.name());
        }
        assertEquals(9, Set.of(
            BiomeKind.STEPPE,
            BiomeKind.PRAIRIE,
            BiomeKind.MEDITERRANEAN_SCRUBLAND,
            BiomeKind.TALLGRASS_SAVANNA,
            BiomeKind.TUNDRA,
            BiomeKind.CORAL_ATOLL,
            BiomeKind.BARRIER_REEF,
            BiomeKind.ABYSSAL_OCEAN,
            BiomeKind.VOLCANIC_OCEAN
        ).size());
        for (BiomeKind b : BiomeKind.values()) {
            boolean expected = b == BiomeKind.STEPPE || b == BiomeKind.PRAIRIE || b == BiomeKind.MEDITERRANEAN_SCRUBLAND
                || b == BiomeKind.TALLGRASS_SAVANNA || b == BiomeKind.TUNDRA
                || b == BiomeKind.CORAL_ATOLL || b == BiomeKind.BARRIER_REEF
                || b == BiomeKind.ABYSSAL_OCEAN || b == BiomeKind.VOLCANIC_OCEAN;
            assertEquals(expected, RegionalBiomes.isRegionalBiome(b), "Unexpected flag for " + b);
            String path = b.id().substring(b.id().indexOf(':') + 1);
            assertEquals(expected, RegionalBiomes.isRegionalBiomeKey(path), "Unexpected key flag for " + b.id());
        }
        assertFalse(RegionalBiomes.isRegionalBiomeKey(null));
        assertFalse(RegionalBiomes.isRegionalBiomeKey("plains"));
    }

    @Test
    void worldOptionRegionalBiomesIsAppendedToPreserveLegacyOrdinals() {
        assertEquals(WorldOption.MIN_BIOME_AREA.ordinal() + 1, WorldOption.REGIONAL_BIOMES.ordinal(),
            "REGIONAL_BIOMES must stay immediately after MIN_BIOME_AREA to preserve settingsFingerprint ordinals");
        assertTrue(WorldOption.TEMPERATURE_MODE.ordinal() > WorldOption.REGIONAL_BIOMES.ordinal(),
            "New climate options must be appended after REGIONAL_BIOMES");
        assertTrue(WorldOption.TEMPERATURE_BAND_LENGTH.ordinal() > WorldOption.TEMPERATURE_MODE.ordinal(),
            "TEMPERATURE_BAND_LENGTH must stay appended after TEMPERATURE_MODE");
    }

    @Test
    void neutralAtmosphereClimateDoesNotDoubleTintNativeRegionalBiomes() {
        int baseRgb = 0xFFBFB158;
        for (RegionalAtmospherePalette.Surface surface : RegionalAtmospherePalette.Surface.values()) {
            assertEquals(baseRgb, RegionalAtmospherePalette.tint(baseRgb, surface, RegionalAtmospherePalette.Climate.NEUTRAL),
                "Neutral climate must leave " + surface + " untinted");
        }
    }

    @Test
    void surfaceBiomeOverlaysAppearOnlyWhenEnabledAndSkipDoubleSteppeTintPackets() {
        TerrainSettings off = AtlasPreset.STRATAFRONT.settings().withOption(WorldOption.REGIONAL_BIOMES, 0);
        TerrainSettings on = AtlasPreset.STRATAFRONT.settings().withOption(WorldOption.REGIONAL_BIOMES, 1);
        TerrainEngine engineOff = new TerrainEngine(SEED, off);
        TerrainEngine engineOn = new TerrainEngine(SEED, on);

        Set<BiomeKind> seen = EnumSet.noneOf(BiomeKind.class);
        int steppeChunkX = Integer.MIN_VALUE;
        int steppeChunkZ = Integer.MIN_VALUE;
        for (int z = -8192; z <= 8192; z += 128) {
            for (int x = -8192; x <= 8192; x += 128) {
                TerrainEngine.Column cOff = engineOff.sample(x, z);
                BiomeKind sbOff = engineOff.surfaceBiome(x, z, cOff);
                assertFalse(RegionalBiomes.isRegionalBiome(sbOff), "Disabled regional_biomes must not emit overlay IDs");

                TerrainEngine.Column cOn = engineOn.sample(x, z);
                BiomeKind sbOn = engineOn.surfaceBiome(x, z, cOn);
                if (RegionalBiomes.isRegionalBiome(sbOn)) {
                    seen.add(sbOn);
                    assertFalse(cOn.river() || cOn.lake() || cOn.waterfall(), "Overlays must never replace rivers/lakes/waterfalls");
                    if (steppeChunkX == Integer.MIN_VALUE && sbOn == BiomeKind.STEPPE
                        && RegionalAtmospherePayloads.sampleSteppeGrid(engineOff, x >> 4, z >> 4) != null) {
                        steppeChunkX = x >> 4;
                        steppeChunkZ = z >> 4;
                    }
                }
            }
        }
        assertTrue(seen.size() >= 3, "Expected multiple regional biome IDs across seed scan, got " + seen);
        if (steppeChunkX != Integer.MIN_VALUE) {
            assertNull(RegionalAtmospherePayloads.sampleSteppeGrid(engineOn, steppeChunkX, steppeChunkZ),
                "Native steppe biome must disable redundant SMP grass-tint packets on an actual steppe chunk");
        }
        assertNull(RegionalAtmospherePayloads.sampleSteppeGrid(engineOn, 0, 0),
            "Native steppe biome must disable redundant SMP grass-tint packets");
    }
}
