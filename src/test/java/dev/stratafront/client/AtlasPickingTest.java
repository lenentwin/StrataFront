package dev.stratafront.client;

import dev.stratafront.terrain.BiomeKind;
import dev.stratafront.terrain.TerrainEngine;
import java.util.Arrays;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class AtlasPickingTest {
    private static final int W = 10, H = 100;
    private static final int SEA = TerrainEngine.SEA_LEVEL;

    @Test
    void hoverAndFractionalRulerClickUseSameTexelAndSideEvenAcrossWater() {
        var a = flat(column(SEA + 30, SEA));
        var b = flat(column(SEA - 24, SEA));
        // The 101-wide GUI divider falls inside a single pixel of the 10-wide map.
        var left = AtlasCompare.pick(a, b, 0.5, 101, 173, 50.99, 23.99);
        var right = AtlasCompare.pick(a, b, 0.5, 101, 173, 51, 23);
        assertFalse(left.rightSide());
        assertTrue(right.rightSide());
        assertEquals(left.ix(), right.ix());
        assertEquals(SEA + 30, left.surfaceY());
        assertEquals(SEA, right.surfaceY());
        assertEquals(-30, right.surfaceY() - left.surfaceY());
        assertEquals(right, AtlasCompare.pick(a, b, 0.5, 101, 173, 51.99, 23.99));
        assertEquals(H - 1, AtlasCompare.pick(a, null, 0.5, 101, 173, 100.99, 172.99).iz());
        assertNull(AtlasCompare.pick(a, b, 0.5, 101, 173, 101, 0));
        assertNull(AtlasCompare.pick(a, b, 0.5, 101, 173, 0, -0.01));
        assertNull(AtlasCompare.pick(a, b, 0.5, 101, 173, Double.NaN, 23));
    }

    @Test
    void tiltedProjectionPicksFrontmostMountainOrNothingOnSky() {
        var engine = new TerrainEngine(123L, AtlasPreset.STRATAFRONT.settings(),
            AtlasHeightTier.STANDARD.toWorldBounds());
        var plain = flat(column(SEA, SEA));
        var ridge = flat(column(SEA, SEA));
        // A ridge at source row 40 covers both the horizon and columns behind it.
        int top = SEA + (int) Math.round(Math.clamp(engine.bounds().maxY() * 0.72, 420, 2600));
        Arrays.fill(ridge.columns(), 40 * (W + 1), 41 * (W + 1), column(top, SEA));
        var a = AtlasRaster.recolor(plain, engine, AtlasRaster.Layer.RELIEF_3D);
        var b = AtlasRaster.recolor(ridge, engine, AtlasRaster.Layer.RELIEF_3D);
        assertNull(AtlasCompare.pick(a, b, 0.5, W, H, 3, 12));
        assertNull(AtlasCompare.pick(a, b, 0.5, W, H, 8, 0));
        assertEquals(0, AtlasCompare.pick(a, b, 0.5, W, H, 3, 24).iz());
        var target = new AtlasNavigation.Point(b.view().blockX(8.5), b.view().blockZ(40.5));
        var marker = AtlasNavigation.marker(target, a, b, 0.5, 3 * W, 3 * H);
        assertNotNull(marker);
        var point = AtlasCompare.pick(a, b, 0.5, 3 * W, 3 * H, marker.x(), marker.y());
        assertEquals(target.x(), point.blockX());
        assertEquals(target.z(), point.blockZ());
        var hidden = new AtlasNavigation.Point(b.view().blockX(8.5), b.view().blockZ(11.5));
        assertNull(AtlasNavigation.marker(hidden, a, b, 0.5, W, H));
        assertNotNull(AtlasNavigation.marker(hidden, a, b, 0.95, W, H));
        for (int y : new int[]{12, 24, 39}) {
            var hit = AtlasCompare.pick(a, b, 0.5, W, H, 8, y);
            assertTrue(hit.rightSide());
            assertEquals(40, hit.iz());
            assertEquals(b.view().blockZ(40.5), hit.blockZ());
            assertEquals(top, hit.surfaceY());
            assertSame(ridge.at(8, 40), hit.cell());
        }
        var split = AtlasCompare.composeSplit(a, b, 0.5);
        assertEquals(-1, split.sourceRow(3, 12));
        assertEquals(40, split.sourceRow(8, 12));
        var flatAgain = AtlasRaster.recolor(b, engine, AtlasRaster.Layer.HEIGHT);
        assertNull(flatAgain.projectedRows());
        assertEquals(12, AtlasCompare.pick(flatAgain, null, 0.5, W, H, 8, 12).iz());
        assertNull(AtlasCompare.pick(a, flatAgain, 0.5, W, H, 8, 12));
    }

    @Test
    void teleportUsesTheSelectedTerrainNotTheActiveEditorPreset() {
        var bounds = AtlasHeightTier.TALL.toWorldBounds();
        long seed = 2236296070635946539L;
        var a = new TerrainEngine(seed, AtlasPreset.INFINITE_PLAINS.settings(), bounds);
        var b = new TerrainEngine(seed, AtlasPreset.EXTREME_HILLS.settings(), bounds);
        var view = new AtlasRaster.View(-3235, 3161, 16384, 32, 16, AtlasRaster.Layer.BIOMES);
        var pair = AtlasCompare.renderPair(a, b, view, () -> false);
        boolean differs = false;
        for (int z = 0; z < view.height(); z++) {
            for (int x = 0; x < view.width(); x++) {
                var hit = AtlasCompare.pick(pair.left(), pair.right(), 0.5, view.width(), view.height(), x, z);
                int ay = AtlasRaster.teleportY(a, hit.blockX(), hit.blockZ());
                int by = AtlasRaster.teleportY(b, hit.blockX(), hit.blockZ());
                assertEquals(x < view.width() / 2 ? ay : by, hit.teleportY(a, b));
                differs |= hit.rightSide() && ay != by;
            }
        }
        assertTrue(differs, "Fixture must include different heights on B");
    }

    private static AtlasRaster.Raster flat(TerrainEngine.Column cell) {
        var view = new AtlasRaster.View(5, 17, 100, W, H, AtlasRaster.Layer.HEIGHT);
        var columns = new TerrainEngine.Column[(W + 1) * (H + 1)];
        Arrays.fill(columns, cell);
        return new AtlasRaster.Raster(view, new int[W * H], columns, null, null);
    }

    private static TerrainEngine.Column column(int height, int water) {
        return new TerrainEngine.Column(height, water, BiomeKind.PLAINS, 0, 0,
            0, 0, 0, 0, false, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0,
            new TerrainEngine.UndergroundRiver(0, 0, 0, 0), false, 0, 0);
    }
}
