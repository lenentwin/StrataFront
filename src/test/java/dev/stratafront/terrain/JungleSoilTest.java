package dev.stratafront.terrain;

import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import org.junit.jupiter.api.Test;

import static dev.stratafront.terrain.JungleSoil.Finish.*;
import static dev.stratafront.terrain.WorldOption.*;
import static org.junit.jupiter.api.Assertions.*;

final class JungleSoilTest {
    private static final long SEED = -7282931717569368816L;

    private static TerrainSettings living() {
        var s = TerrainSettings.defaults().withAlgorithmVersion(1);
        for (var option : new WorldOption[]{SCENIC_DETAIL, ALPINE_SHALLOWS, EDGE_CROWNS, WATERFALL_STRATA,
                TREE_SILHOUETTES, WOODLAND_MIX, WOODLAND_BIOMES}) s = s.withOption(option, 1);
        return s;
    }

    @Test
    void oldWorldsHaveNoImplicitFlagAndOnlyZeroAndOneRoundTrip() {
        var legacy = TerrainSettings.CODEC.parse(JsonOps.INSTANCE, JsonParser.parseString("{}")).getOrThrow();
        for (var initial : new TerrainSettings[]{legacy, living()}) {
            assertEquals(0, initial.option(JUNGLE_SOIL));
            var on = initial.withOption(JUNGLE_SOIL, 1);
            var json = TerrainSettings.CODEC.encodeStart(JsonOps.INSTANCE, on).getOrThrow();
            assertEquals(on, TerrainSettings.CODEC.parse(JsonOps.INSTANCE, json).getOrThrow());
            assertEquals(initial, on.withOption(JUNGLE_SOIL, 0));
            for (double bad : new double[]{-1, 0.5, 2}) {
                assertThrows(IllegalArgumentException.class, () -> initial.withOption(JUNGLE_SOIL, bad));
                json.getAsJsonObject().getAsJsonObject("world_options").addProperty("jungle_soil", bad);
                assertTrue(TerrainSettings.CODEC.parse(JsonOps.INSTANCE, json).error().isPresent());
            }
        }
    }

    @Test
    void observedFullExposureChangesOnlyThePlannedTopMaterial() {
        var before = new TerrainEngine(SEED, living());
        var after = new TerrainEngine(SEED, living().withOption(JUNGLE_SOIL, 1));
        var disabled = new JungleSoil(SEED, before.settings());
        var field = new JungleSoil(SEED, after.settings());
        int[][] sites = {{7441, -6934, 8}, {7468, -7094, 11}, {7442, -7001, 0}};
        var expected = new JungleSoil.Finish[]{MOSS, HUMUS, OPEN};
        for (int i = 0; i < sites.length; i++) {
            int x = sites[i][0], z = sites[i][1], leaves = sites[i][2];
            var cell = after.sample(x, z);
            assertEquals(before.sample(x, z), cell);
            assertEquals(KEEP, disabled.sample(x, z, cell, leaves, 8));
            assertEquals(KEEP, field.sample(x, z, cell, leaves, 0));
            assertEquals(KEEP, field.sample(x, z, cell, 2, 8));
            assertEquals(expected[i], field.sample(x, z, cell, leaves, 8));
        }
    }

    @Test
    void neighbouringBiomesAndBambooAreExcludedEvenAtPeakNoise() {
        var terrain = new TerrainEngine(SEED, living().withOption(JUNGLE_SOIL, 1));
        var field = new JungleSoil(SEED, terrain.settings());
        var bamboo = terrain.sample(81104, -39024);
        var cherry = terrain.sample(7385, -7086);
        var river = terrain.sample(7390, -6933);
        assertEquals(BiomeKind.BAMBOO_JUNGLE, bamboo.biome());
        assertEquals(BiomeKind.CHERRY_GROVE, cherry.biome());
        assertEquals(BiomeKind.RIVER, river.biome());
        for (var cell : new TerrainEngine.Column[]{bamboo, cherry, river}) {
            assertEquals(KEEP, field.sample(7442, -7001, cell, 0, 8));
            assertEquals(KEEP, field.sample(7468, -7094, cell, 11, 8));
        }
    }
}
