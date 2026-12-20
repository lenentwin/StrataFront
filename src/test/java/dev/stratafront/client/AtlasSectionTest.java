package dev.stratafront.client;

import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import dev.stratafront.terrain.BiomeKind;
import dev.stratafront.terrain.CaveSettings;
import dev.stratafront.terrain.TectonicCaveGenerator;
import dev.stratafront.terrain.TerrainEngine;
import dev.stratafront.terrain.TerrainSettings;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

import static dev.stratafront.client.AtlasSection.*;
import static dev.stratafront.terrain.TerrainEngine.NO_WATER;
import static org.junit.jupiter.api.Assertions.*;

final class AtlasSectionTest {
    private static final long SEED = -7282931717569368816L;
    private static final TerrainEngine.UndergroundRiver NONE =
        new TerrainEngine.UndergroundRiver(NO_WATER, NO_WATER, NO_WATER, 0);

    @Test
    void currentDefaultSeedHasThinWaterAirAndLavaOnOneAllNegativeTransect() {
        var terrain = new TerrainEngine(SEED, TerrainSettings.defaults().withAlgorithmVersion(TerrainSettings.V2_ALGORITHM_VERSION));
        var view = new AtlasRaster.View(-3232, -2560, 516, 129, 1, AtlasRaster.Layer.HEIGHT);
        var map = grid(view, null);
        for (int i = 0; i < view.width(); i++) {
            map.columns()[i] = terrain.sample(view.blockX(i + 0.5), -2560);
        }
        var a = point(view, 0, 0);
        var b = point(view, 128, 0);
        var section = compute(capture(map, a, b, terrain), () -> false);
        assertEquals(129, section.width());
        assertEquals(-3488, section.blockX(0));
        assertEquals(-2976, section.blockX(128));
        assertEquals(-3456, section.blockX(8));
        assertEquals(-3012, section.blockX(119));
        assertEquals(-2560, section.blockZ(119));
        assertEquals(86, section.maxY());
        assertEquals(-64, section.minY());
        assertEquals(MAX_ROWS, section.rows());
        assertTrue((at(section, 8, 8) & WATER) != 0, "One-block film must survive compression");
        assertEquals(CAVITY, at(section, 8, 12));
        assertEquals(LAVA, at(section, 119, -52));
        assertEquals(CAVITY, at(section, 119, -37));
        assertEquals(SKY, at(section, 119, 86));
        assertEquals(ROCK, at(section, 119, -64));
    }

    @Test
    void riverWinsEvenWhereTheCaveFieldWouldDrawSolidRock() {
        var t = new TerrainEngine(SEED, TerrainSettings.defaults().withAlgorithmVersion(TerrainSettings.V2_ALGORITHM_VERSION));
        var v = new AtlasRaster.View(3776, -3472, 1, 1, 1, AtlasRaster.Layer.HEIGHT);
        var col = t.sample(3776, -3472);
        assertEquals(new TerrainEngine.UndergroundRiver(60, 63, 74, 0), col.underground());
        assertEquals(TectonicCaveGenerator.SOLID, t.caves().sample(3776, -3472, col).at(62));
        var section = compute(capture(grid(v, col), point(v, 0, 0), point(v, 0, 0), t), () -> false);
        assertEquals(1, section.width());
        assertEquals(WATER, at(section, 0, 62));
        assertEquals(CAVITY, at(section, 0, 69));
        assertEquals(ROCK, at(section, 0, 76));
    }

    @Test
    void coarseBinsRetainEveryMaterialEvenWithTectonicFeaturesDisabled() {
        var terrain = disabled(AtlasHeightTier.OLYMPUS_6K);
        var view = new AtlasRaster.View(-46, -21, 2, 1, 1, AtlasRaster.Layer.BIOMES);
        var hit = point(view, 0, 0);
        var map = grid(view, column(5887, NO_WATER, new TerrainEngine.UndergroundRiver(60, 61, 62, 0)));
        var request = capture(map, hit, hit, terrain);
        map.columns()[0] = null; // No live reference to the raster.
        var section = compute(request, () -> false);
        assertEquals(MAX_ROWS, section.rows());
        assertEquals(5887, section.topY(0));
        assertEquals(-256, section.bottomY(section.rows() - 1));
        for (int row = 1; row < section.rows(); row++) {
            assertEquals(section.topY(row) + 1, section.bottomY(row - 1));
        }
        assertEquals(ROCK | WATER | CAVITY, at(section, 0, 61));
        assertNull(capture(map, hit, hit, terrain));
        assertNull(compute(request, () -> true));
        var calls = new AtomicInteger();
        assertNull(compute(request, () -> calls.incrementAndGet() >= 6), "Must cancel inside a deep column");
        assertEquals(6, calls.get());
    }

    @Test
    void overlongDiagonalReusesRulerIndicesAndReversesExactlyBelowZero() {
        var terrain = disabled(AtlasHeightTier.STANDARD);
        var v = new AtlasRaster.View(-2000, -1000, 1440, 360, 8, AtlasRaster.Layer.RIVERS);
        var map = grid(v, column(-22, -20, NONE));
        var a = point(v, 0, 0);
        var b = point(v, 359, 7);
        var p = compute(capture(map, a, b, terrain), () -> false);
        var q = compute(capture(map, b, a, terrain), () -> false);
        var ruler = AtlasProfile.path(v, a, b);
        assertEquals(MAX_WIDTH, p.width());
        assertEquals(-20, p.maxY());
        assertEquals(WATER, at(p, 0, -20));
        assertEquals(ROCK, at(p, 0, -22));
        for (int i = 0; i < p.width(); i++) {
            int sample = (int) Math.round(i * (ruler.size() - 1.0) / (p.width() - 1));
            int j = p.width() - 1 - i;
            assertEquals(v.blockX(ruler.ix(sample) + 0.5), p.blockX(i));
            assertEquals(v.blockZ(ruler.iz(sample) + 0.5), p.blockZ(i));
            assertEquals(q.blockX(j), p.blockX(i));
            assertEquals(q.blockZ(j), p.blockZ(i));
        }
        assertNull(capture(map, a, null, terrain));
        assertNull(capture(map, a, new AtlasCompare.Hit(0, 0, 0, 0, null, false, null), terrain));
        var tilt = new AtlasRaster.View(-2000, -1000, 1440, 360, 8, AtlasRaster.Layer.RELIEF_3D);
        assertNull(capture(grid(tilt, column(-22, -20, NONE)), a, b, terrain));
    }

    @Test
    void rockIceRiverAndVolcanicCapsAreDistinctFromTectonicFluids() {
        var water = new TectonicCaveGenerator.Interval(10, 30, TectonicCaveGenerator.KIND_GLACIAL,
            17, NO_WATER, false);
        var caves = new TectonicCaveGenerator.Column(new TectonicCaveGenerator.Interval[]{water},
            null, NO_WATER, 0, 0, false, -14, -61);
        var col = column(50, 54, NONE);
        assertEquals(WATER, material(col, caves, NO_WATER, true, 16));
        assertEquals(ICE, material(col, caves, NO_WATER, true, 17));
        assertEquals(WATER, material(col, caves, NO_WATER, false, 17));
        assertEquals(ROCK, material(col, caves, NO_WATER, true, 31)); // glacial crust
        assertEquals(LAVA, material(col, caves, 52, false, 52));
        assertEquals(WATER, material(col, caves, 52, false, 53));
        assertEquals(SKY, material(col, caves, 52, false, 55));
        var river = column(50, NO_WATER, new TerrainEngine.UndergroundRiver(13, 14, 21, 0));
        assertEquals(CAVITY, material(river, caves, NO_WATER, true, 17));
    }

    private static int at(AtlasSection section, int i, int y) {
        for (int row = 0; row < section.rows(); row++) {
            if (section.bottomY(row) <= y && y <= section.topY(row)) return section.mask(i, row);
        }
        throw new AssertionError("Missing height " + y);
    }

    private static TerrainEngine disabled(AtlasHeightTier tier) {
        var caves = CaveSettings.CODEC.parse(JsonOps.INSTANCE, JsonParser.parseString("{\"enabled\":false}")).getOrThrow();
        return new TerrainEngine(SEED, TerrainSettings.defaults().withCaves(caves), tier.toWorldBounds());
    }

    private static AtlasCompare.Hit point(AtlasRaster.View v, int x, int z) {
        return new AtlasCompare.Hit(-77, -88, v.blockX(x + 0.5), v.blockZ(z + 0.5), null, false, null);
    }

    private static AtlasRaster.Raster grid(AtlasRaster.View view, TerrainEngine.Column col) {
        var columns = new TerrainEngine.Column[(view.width() + 1) * (view.height() + 1)];
        Arrays.fill(columns, col);
        return new AtlasRaster.Raster(view, new int[view.width() * view.height()], columns, null, null);
    }

    private static TerrainEngine.Column column(int height, int water, TerrainEngine.UndergroundRiver river) {
        return new TerrainEngine.Column(height, water, BiomeKind.PLAINS, 0, 0,
            0, 0, 0, 0, false, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, river, false, 0, 0);
    }
}
