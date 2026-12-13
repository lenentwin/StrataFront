package dev.stratafront.client;

import dev.stratafront.terrain.BiomeKind;
import dev.stratafront.terrain.TerrainEngine;
import java.util.Arrays;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class AtlasProfileStripTest {
    @Test
    void textFallbackAndWidthBudgetRespectTheMap() {
        assertEquals(0, AtlasProfileStrip.plotWidth(203, 320, 40));
        assertEquals(0, AtlasProfileStrip.plotWidth(510, 145, 40));
        assertEquals(0, AtlasProfileStrip.plotWidth(510, 300, 1));
        assertEquals(184, AtlasProfileStrip.plotWidth(204, 146, 40));
        assertEquals(360, AtlasProfileStrip.plotWidth(1920, 900, 360));
        assertNull(new AtlasProfileStrip(profile(5, false, false), 264, 110).left);
    }

    @Test
    void hoverPointerCompassAndStatusRemainClearAtBothAnchors() {
        for (int h : new int[]{146, 147, 200, 320, 480, 900}) {
            for (int end : new int[]{28, h / 2, h - 10}) for (int cursor = -1; cursor < h; cursor++) {
                int plot = AtlasProfileStrip.offset(h, h / 2, end, cursor);
                assertTrue(plot >= 26 && plot + AtlasProfileStrip.HEIGHT <= h - 4);
                assertTrue(cursor < plot || cursor >= plot + AtlasProfileStrip.HEIGHT);
                for (int card : new int[]{24, 34}) {
                    int y = AtlasProfileStrip.hoverY(h, plot, cursor, card);
                    assertTrue(y >= 26 && y + card <= h - 4);
                    assertTrue(y + card <= plot - 4 || y >= plot + AtlasProfileStrip.HEIGHT + 4);
                    assertTrue(cursor < y || cursor >= y + card);
                }
            }
        }
    }

    @Test
    void sameScaleForBothVariantsAndNoInventedWaterAcrossAnInterval() {
        var strip = new AtlasProfileStrip(profile(5, true, true), 380, 200);
        assertEquals(360, strip.left.top.length);
        assertEquals(AtlasProfileStrip.ROWS - 1, strip.left.top[0]);
        assertEquals(0, strip.right.top[0]);
        assertEquals(AtlasProfileStrip.ROWS - 1, strip.left.bottom[359]);
        int wet = 0;
        for (int i = 0; i < 360; i++) {
            if (strip.left.water[i]) wet++;
            assertFalse(strip.right.water[i]);
        }
        assertEquals(1, wet);
        assertTrue(strip.left.water[180]);
    }

    @Test
    void collapsedColumnsKeepNarrowPeaksAndFlatReliefIsCentred() {
        var flat = new AtlasProfileStrip(profile(6, false, false), 246, 160);
        assertNull(flat.right);
        for (int row : flat.left.top) assertEquals(AtlasProfileStrip.ROWS / 2, row);
        var narrow = new AtlasProfileStrip(profile(360, true, false), 204, 160);
        assertEquals(0, Arrays.stream(narrow.left.top).min().orElseThrow());
        assertEquals(AtlasProfileStrip.ROWS - 1, Arrays.stream(narrow.left.bottom).max().orElseThrow());
        assertTrue(narrow.left.water[92]);
    }

    private static AtlasProfile profile(int width, boolean lake, boolean compare) {
        var view = new AtlasRaster.View(0, 0, width * 2, width, 1, AtlasRaster.Layer.HEIGHT);
        var a = row(view, -20, lake);
        var b = compare ? row(view, 100, false) : null;
        return AtlasProfile.sample(a, b, AtlasCompare.pick(a, b, 0.5, width, 1, 0, 0),
            AtlasCompare.pick(a, b, 0.5, width, 1, width - 1, 0));
    }

    private static AtlasRaster.Raster row(AtlasRaster.View view, int height, boolean lake) {
        var columns = new TerrainEngine.Column[(view.width() + 1) * 2];
        Arrays.setAll(columns, i -> new TerrainEngine.Column(height, lake && i == view.width() / 2 ? 40 : -99,
            BiomeKind.PLAINS, 0, 0, 0, 0, 0, 0, false, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0,
            new TerrainEngine.UndergroundRiver(0, 0, 0, 0), false, 0, 0));
        return new AtlasRaster.Raster(view, new int[view.width()], columns, null, null);
    }
}
