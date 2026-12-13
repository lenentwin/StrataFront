package dev.stratafront.terrain;

import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import org.junit.jupiter.api.Test;

import static dev.stratafront.terrain.WorldOption.*;
import static org.junit.jupiter.api.Assertions.*;

final class JungleFernsTest {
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
            assertEquals(0, initial.option(JUNGLE_FERNS));
            var on = initial.withOption(JUNGLE_FERNS, 1);
            var json = TerrainSettings.CODEC.encodeStart(JsonOps.INSTANCE, on).getOrThrow();
            assertEquals(on, TerrainSettings.CODEC.parse(JsonOps.INSTANCE, json).getOrThrow());
            assertEquals(initial, on.withOption(JUNGLE_FERNS, 0));
            for (double bad : new double[]{-1, 0.5, 2}) {
                assertThrows(IllegalArgumentException.class, () -> initial.withOption(JUNGLE_FERNS, bad));
                json.getAsJsonObject().getAsJsonObject("world_options").addProperty("jungle_ferns", bad);
                assertTrue(TerrainSettings.CODEC.parse(JsonOps.INSTANCE, json).error().isPresent());
            }
        }
    }

    @Test
    void groupsCrossNegativeAndPositiveEdgesButNotDiagonalsOrCliffs() {
        var f = new JungleFerns(SEED);
        f.admit(0, 0, 120);
        f.admit(-1, 0, 119);
        f.admit(-2, 0, 117);
        f.admit(1, 1, 120);
        assertFalse(f.grouped(0, 0));
        f.admit(-2, 0, 118);
        assertTrue(f.grouped(0, 0));
        assertFalse(f.grouped(1, 1));
        f.admit(15, 15, 120);
        f.admit(16, 15, 121);
        assertFalse(f.grouped(15, 15));
        f.admit(15, 16, 119);
        assertTrue(f.grouped(15, 15));
        assertThrows(IndexOutOfBoundsException.class, () -> f.grouped(16, 15));
    }

    @Test
    void unchangedTerrainAndNoPaintingInBareSunlitGaps() {
        var terrain = new TerrainEngine(SEED, living().withOption(JUNGLE_FERNS, 1));
        var former = new TerrainEngine(SEED, living());
        var f = new JungleFerns(SEED);
        int x = 7464, z = -6976;
        var shade = terrain.sample(x, z);
        assertEquals(former.sample(x, z), shade);
        assertTrue(f.suitable(x, z, shade, 6, 8));
        assertFalse(f.suitable(x, z, shade, 2, 8));
        assertFalse(f.suitable(x, z, shade, 6, 0));
        var humid = terrain.sample(7439, -6921);
        assertTrue(f.suitable(7439, -6921, humid, 1, 8));
        assertFalse(f.suitable(7439, -6921, humid, 0, 8));
        for (var c : new TerrainEngine.Column[]{terrain.sample(81104, -39024),
                terrain.sample(7385, -7086), terrain.sample(7390, -6933)}) {
            assertFalse(f.suitable(x, z, c, 8, 8));
        }
    }

    @Test
    void oppositeChunksSeeTheSameThreeMemberPatchInEitherOrder() {
        var left = new JungleFerns(SEED);
        var right = new JungleFerns(SEED);
        for (int x = 15; x <= 17; x++) left.admit(x, 6, 130);
        for (int x = 17; x >= 15; x--) right.admit(x - 16, 6, 130);
        assertTrue(left.grouped(15, 6));
        assertTrue(right.grouped(0, 6));
        assertTrue(right.grouped(1, 6));
        assertFalse(right.grouped(2, 6));
    }
}
