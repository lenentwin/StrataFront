package dev.stratafront.terrain;

import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import dev.stratafront.terrain.LakePlants.Flower;
import dev.stratafront.terrain.LakePlants.Patch;
import org.junit.jupiter.api.Test;

import static dev.stratafront.terrain.WorldOption.LOTUS_SHARE;
import static dev.stratafront.terrain.WorldOption.SCENIC_DETAIL;
import static org.junit.jupiter.api.Assertions.*;

final class LakePlantsTest {
    private static final TerrainSettings OFF = TerrainSettings.defaults().withAlgorithmVersion(TerrainSettings.V2_ALGORITHM_VERSION);
    private static final TerrainSettings ON = OFF.withOption(SCENIC_DETAIL, 1);

    @Test
    void legacyRollsAreUnchangedAndOnlyLakeFlowersMove() {
        long hash = 1;
        int rushes = 0, greens = 0, moved = 0;
        for (BiomeKind biome : new BiomeKind[]{BiomeKind.PLAINS, BiomeKind.SWAMP}) {
            for (int z = -32; z < 32; z++) for (int x = -32; x < 32; x++) {
                var column = water(biome, 1 + (x & 3), 0.22, 0.40);
                Patch a = LakePlants.sample(OFF, 42, x, z, column);
                Patch b = LakePlants.sample(ON, 42, x, z, column);
                hash = 31 * hash + a.count();
                hash = 31 * hash + a.age();
                hash = 31 * hash + (a.cattail() ? 1 : 0);
                hash = 31 * hash + a.flower().name().hashCode();
                hash = 31 * hash + (a.greens() ? 1 : 0);
                assertEquals(a.count(), b.count());
                assertEquals(a.age(), b.age());
                assertEquals(a.cattail(), b.cattail());
                assertEquals(a.greens(), b.greens());
                if (a.rush()) rushes++;
                if (a.greens()) greens++;
                if (!column.lake()) assertEquals(a.flower(), b.flower());
                if (a.flower() != b.flower()) moved++;
            }
        }
        // Snapshot of the pre-extraction LakePlantDecorator decisions in a9d9ed0.
        assertEquals(0x186b5d962f7657b1L, hash);
        assertTrue(rushes > 0 && greens > 0 && moved > 0);
    }

    @Test
    void depthClimateAndDensityStillGateColonies() {
        var noPlants = decode("""
            {"landscape":{"lake_plant_density":0}}
            """);
        var noPads = decode("""
            {"natural":{"lotus_density":0}}
            """);
        var morePads = decode("""
            {"natural":{"lotus_density":2}}
            """);
        var noLotus = ON.withOption(LOTUS_SHARE, 0);
        var warm = water(BiomeKind.PLAINS, 2, 0.22, 0.40);
        var excluded = new TerrainEngine.Column[]{
            water(BiomeKind.PLAINS, 4, 0.22, 0.40), water(BiomeKind.PLAINS, 2, -0.40, 0.40),
            water(BiomeKind.PLAINS, 2, 0.22, -0.60), water(BiomeKind.RIVER, 2, 0.22, 0.40),
            water(BiomeKind.OCEAN, 2, 0.22, 0.40)
        };
        int lotus = 0, extra = 0;
        for (int z = -16; z < 16; z++) for (int x = -16; x < 16; x++) {
            for (var c : excluded) assertEquals(Flower.NONE, LakePlants.sample(ON, 42, x, z, c).flower());
            var disabled = LakePlants.sample(noPlants, 42, x, z, water(BiomeKind.PLAINS, 1, 0.22, 0.40));
            assertEquals(new Patch(0, 0, false, Flower.NONE, false), disabled);
            assertEquals(Flower.NONE, LakePlants.sample(noPads, 42, x, z, warm).flower());
            Flower base = LakePlants.sample(ON, 42, x, z, warm).flower();
            Flower lilies = LakePlants.sample(noLotus, 42, x, z, warm).flower();
            Flower dense = LakePlants.sample(morePads, 42, x, z, warm).flower();
            assertTrue(lilies != Flower.WHITE && lilies != Flower.PINK);
            assertEquals(base == Flower.NONE, lilies == Flower.NONE);
            if (base == Flower.WHITE || base == Flower.PINK) lotus++;
            if (base != Flower.NONE) assertEquals(base, dense);
            else if (dense != Flower.NONE) extra++;
        }
        assertTrue(lotus > 0 && extra > 0);
    }

    private static TerrainSettings decode(String json) {
        return TerrainSettings.CODEC.parse(JsonOps.INSTANCE, JsonParser.parseString(json))
            .getOrThrow().withOption(SCENIC_DETAIL, 1);
    }

    private static TerrainEngine.Column water(BiomeKind biome, int depth, double temp, double humidity) {
        return new TerrainEngine.Column(67 - depth, 67, biome, temp, humidity, 0, 0, 1, 1,
            biome == BiomeKind.PLAINS, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0.77,
            TerrainEngine.UndergroundRiver.NONE, biome == BiomeKind.RIVER, TerrainEngine.NO_WATER, 0);
    }

    @Test
    void realLakeMarginsHaveFewerIsolatedPadsAtComparableCoverage() {
        // Hold the terrain fixed to test the mask, not the independent mountain controls.
        checkLake(2236296070635946539L, -2224, 2784, 256);
        checkLake(-7282931717569368816L, 192, -1728, 128);
    }

    private static void checkLake(long seed, int x0, int z0, int size) {
        var terrain = new TerrainEngine(seed, OFF);
        boolean[][] before = new boolean[size][size], after = new boolean[size][size];
        for (int z = 0; z < size; z++) for (int x = 0; x < size; x++) {
            var c = terrain.sample(x0 + x, z0 + z);
            if (!c.lake()) continue;
            before[z][x] = pad(LakePlants.sample(OFF, seed, x0 + x, z0 + z, c));
            after[z][x] = pad(LakePlants.sample(ON, seed, x0 + x, z0 + z, c));
        }
        int oldPads = 0, pads = 0, oldIsolated = 0, isolated = 0, acrossChunks = 0;
        // Count only the interior: all eight neighbors are known, even across seams.
        for (int z = size - 2; z > 0; z--) for (int x = size - 2; x > 0; x--) {
            if (before[z][x]) {
                oldPads++;
                if (alone(before, x, z)) oldIsolated++;
            }
            if (after[z][x]) {
                pads++;
                if (alone(after, x, z)) isolated++;
                if ((x0 + x) % 16 == 0 && after[z][x - 1]) acrossChunks++;
            }
            var c = terrain.sample(x0 + x, z0 + z);
            if (c.lake()) assertEquals(after[z][x], pad(LakePlants.sample(ON, seed, x0 + x, z0 + z, c)));
        }
        assertTrue(oldPads > 100 && acrossChunks > 0);
        assertTrue(pads >= oldPads * 0.80 && pads <= oldPads * 1.20);
        assertTrue(isolated / (double) pads < 0.25 * oldIsolated / oldPads);
    }

    private static boolean pad(Patch patch) {
        return !patch.rush() && patch.flower() != Flower.NONE;
    }

    private static boolean alone(boolean[][] pads, int x, int z) {
        for (int dz = -1; dz <= 1; dz++) for (int dx = -1; dx <= 1; dx++) {
            if ((dx != 0 || dz != 0) && pads[z + dz][x + dx]) return false;
        }
        return true;
    }
}
