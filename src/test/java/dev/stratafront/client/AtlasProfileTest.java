package dev.stratafront.client;

import dev.stratafront.terrain.BiomeKind;
import dev.stratafront.terrain.TerrainEngine;
import java.util.Arrays;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class AtlasProfileTest {
    @Test
    void bothCurvesCrossTheDividerAndReadCurrentSurfacesNotOldHitCells() {
        var view = new AtlasRaster.View(-20, -40, 60, 6, 1, AtlasRaster.Layer.HEIGHT);
        var a = grid(view);
        var b = grid(view);
        int[] land = {5, 7, -9, 8, 2, 6};
        int[] water = {5, 4, 8, 8, -8, 0};
        int[] other = {-15, 23, 4, 8, 1, -2};
        for (int i = 0; i < land.length; i++) {
            a.columns()[i] = column(land[i], water[i]);
            b.columns()[i] = column(other[i], i == 5 ? 2 : -99);
        }
        // Opposite sides; even the endpoints must be sampled on BOTH maps.
        var start = AtlasCompare.pick(a, b, 0.5, 6, 1, 0, 0);
        var end = AtlasCompare.pick(a, b, 0.5, 6, 1, 5, 0);
        var original = a.columns().clone();
        var p = AtlasProfile.sample(a, b, start, end);
        assertArrayEquals(original, a.columns());
        assertEquals(6, p.size());
        assertEquals(10, p.step());
        assertEquals(-15, p.minY());
        assertEquals(23, p.maxY());
        assertArrayEquals(new int[]{5, 7, 8, 8, 2, 6}, levels(p.left(), p.size()));
        assertEquals(8, p.left().maxY());
        assertEquals(7, p.left().ascent());
        assertEquals(1, p.left().deltaY());
        assertArrayEquals(new int[]{-15, 23, 4, 8, 1, 2}, levels(p.right(), p.size()));
        assertEquals(43, p.right().ascent());
        assertEquals(17, p.right().deltaY());
        for (int i = 0; i < p.size(); i++) {
            assertEquals(i == 2, p.left().water(i));
            assertEquals(i == 5, p.right().water(i));
        }
    }

    @Test
    void panZoomNegativeCoordinatesAndDiagonalTiesAreReversible() {
        var view = new AtlasRaster.View(-10.25, -44.25, 16, 8, 6, AtlasRaster.Layer.RIVERS);
        var map = grid(view);
        // Hits retain deliberately stale indices and heights. Current pixels: (1,1) through (5,3).
        var a = saved(-15, -47);
        var b = saved(-7, -43);
        var p = AtlasProfile.sample(map, null, a, b);
        var q = AtlasProfile.sample(map, null, b, a);
        assertNull(p.right());
        assertEquals(5, p.size());
        assertEquals(Math.hypot(8, 4) / 4, p.step(), 1e-10);
        assertArrayEquals(new int[]{11, 22, 23, 34, 35}, levels(p.left(), p.size()));
        assertArrayEquals(new int[]{35, 34, 23, 22, 11}, levels(q.left(), q.size()));
        assertEquals(24, p.left().ascent());
        assertEquals(0, q.left().ascent());
        assertEquals(-24, q.left().deltaY());
        var shifted = grid(new AtlasRaster.View(-8, -44, 32, 8, 6, AtlasRaster.Layer.BIOMES));
        var after = AtlasProfile.sample(shifted, null, a, b);
        assertArrayEquals(new int[]{22, 33, 34}, levels(after.left(), after.size()));
    }

    @Test
    void onePixelAndVerticalAtHighZoomUseVisibleCentresNotHalo() {
        var view = new AtlasRaster.View(0, 0, 4, 4, 4, AtlasRaster.Layer.HEIGHT);
        var map = grid(view);
        var a = AtlasCompare.pick(map, null, 0.5, 4, 4, 3, 0);
        var b = AtlasCompare.pick(map, null, 0.5, 4, 4, 3, 3);
        var vertical = AtlasProfile.sample(map, null, a, b);
        assertArrayEquals(new int[]{3, 13, 23, 33}, levels(vertical.left(), vertical.size()));
        var p = AtlasProfile.sample(map, null, b, b);
        assertEquals(1, p.size());
        assertEquals(0, p.step());
        assertEquals(33, p.minY());
        assertEquals(p.minY(), p.maxY());
        assertEquals(0, p.left().ascent());
        assertEquals(0, p.left().deltaY());
        var coarse = grid(new AtlasRaster.View(0, 0, 400, 4, 4, AtlasRaster.Layer.HEIGHT));
        var same = AtlasProfile.sample(coarse, null, a, b);
        assertEquals(2, same.size()); // z=-1 and z=2 straddle the zero boundary.
        assertEquals(1, AtlasProfile.sample(coarse, null, saved(2, 1), b).size());
    }

    @Test
    void boundedDdaKeepsBothEndsOnAnOversizedRaster() {
        var map = grid(new AtlasRaster.View(0, 0, 1438, 719, 1, AtlasRaster.Layer.SLOPE));
        var p = AtlasProfile.sample(map, null, saved(-718, 0), saved(718, 0));
        assertEquals(360, p.size());
        assertEquals(4, p.step());
        for (int i = 0; i < 360; i++) assertEquals(2 * i, p.left().y(i));
        assertEquals(718, p.left().ascent());
    }

    @Test
    void rejectMissingOffscreenTiltedOrDifferentViewsInsteadOfClamping() {
        var map = grid(new AtlasRaster.View(-40, 20, 40, 4, 4, AtlasRaster.Layer.HEIGHT));
        var a = saved(-55, 5);
        var b = saved(-25, 35);
        assertNull(AtlasProfile.sample(null, null, a, b));
        assertNull(AtlasProfile.sample(map, null, a, null));
        assertNull(AtlasProfile.sample(map, null, saved(-61, 20), b));
        assertNull(AtlasProfile.sample(map, null, a, saved(-20, 35)));
        assertNull(AtlasProfile.sample(map, null, a, saved(-25, -1)));
        assertNull(AtlasProfile.sample(map, null, a, saved(-25, 40)));
        assertNull(AtlasProfile.sample(map, null, saved(Integer.MIN_VALUE, 20), saved(Integer.MAX_VALUE, 20)));
        var shifted = grid(new AtlasRaster.View(-41, 20, 40, 4, 4, AtlasRaster.Layer.HEIGHT));
        assertNull(AtlasProfile.sample(map, shifted, a, b));
        var tilted = grid(new AtlasRaster.View(-40, 20, 40, 4, 4, AtlasRaster.Layer.RELIEF_3D));
        assertNull(AtlasProfile.sample(tilted, null, a, b));
        map.columns()[0] = null;
        assertNull(AtlasProfile.sample(map, null, a, b));
    }

    private static int[] levels(AtlasProfile.Curve curve, int n) {
        int[] values = new int[n];
        Arrays.setAll(values, curve::y);
        return values;
    }

    private static AtlasCompare.Hit saved(int x, int z) {
        return new AtlasCompare.Hit(1000, 2000, x, z, column(-123, -123), true, BiomeKind.PLAINS);
    }

    private static AtlasRaster.Raster grid(AtlasRaster.View view) {
        int stride = view.width() + 1;
        var columns = new TerrainEngine.Column[stride * (view.height() + 1)];
        Arrays.setAll(columns, i -> column(10 * (i / stride) + i % stride, -999));
        return new AtlasRaster.Raster(view, new int[view.width() * view.height()], columns, null, null);
    }

    private static TerrainEngine.Column column(int height, int water) {
        return new TerrainEngine.Column(height, water, BiomeKind.PLAINS, 0, 0,
            0, 0, 0, 0, false, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0,
            new TerrainEngine.UndergroundRiver(0, 0, 0, 0), false, 0, 0);
    }
}
