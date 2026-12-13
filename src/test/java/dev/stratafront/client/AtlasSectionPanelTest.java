package dev.stratafront.client;

import dev.stratafront.terrain.BiomeKind;
import dev.stratafront.terrain.TerrainEngine;
import dev.stratafront.terrain.TerrainSettings;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.HashSet;
import org.junit.jupiter.api.Test;

import static dev.stratafront.client.AtlasSection.*;
import static org.junit.jupiter.api.Assertions.*;

final class AtlasSectionPanelTest {
    @Test
    void fullResolutionIsInspectableAtMinimumGuiScaleAndBeyond() {
        for (int[] size : new int[][] {{320, 240}, {425, 257}, {696, 416}, {1920, 1080}}) {
            var b = AtlasSectionPanel.layout(size[0], size[1]);
            assertTrue(b.x() >= 0 && b.y() >= 0 && b.right() <= size[0] && b.y() + b.height() <= size[1]);
            assertTrue(b.backX() - b.left() >= 186);
            assertTrue(b.backX() + b.backWidth() <= b.right());
            assertTrue(b.y() + 26 + 9 < b.plotY());
            assertTrue(b.bottom() + 47 + 9 < b.y() + b.height());
            assertEquals(-1, b.column(b.plotX() - 1, MAX_WIDTH));
            assertEquals(-1, b.column(b.right(), MAX_WIDTH));
            assertEquals(-1, b.row(b.plotY() - 1, MAX_ROWS));
            assertEquals(-1, b.row(b.bottom(), MAX_ROWS));
            var columns = new HashSet<Integer>();
            var rows = new HashSet<Integer>();
            for (int x = b.plotX(); x < b.right(); x++) {
                int col = b.column(x, MAX_WIDTH);
                assertEquals((int) ((x - b.plotX() + 0.5) * MAX_WIDTH / b.plotWidth()), col);
                columns.add(col);
            }
            for (int y = b.plotY(); y < b.bottom(); y++) {
                int row = b.row(y, MAX_ROWS);
                assertEquals((int) ((y - b.plotY() + 0.5) * MAX_ROWS / b.plotHeight()), row);
                rows.add(row);
            }
            assertEquals(MAX_WIDTH, columns.size());
            assertEquals(MAX_ROWS, rows.size());
        }
    }

    @Test
    void mixedBinsNeverMasqueradeAsContinuousWaterIceOrLava() {
        var pure = new HashSet<Integer>();
        for (int i : new int[]{SKY, ROCK, CAVITY, WATER, LAVA, ICE}) assertTrue(pure.add(AtlasSectionPanel.color(i)));
        for (int mask = 1; mask < 64; mask++) {
            if (Integer.bitCount(mask) > 1) assertFalse(pure.contains(AtlasSectionPanel.color(mask)));
        }
    }

    @Test
    void queuedAndAlreadyFinishedForecastsCannotPublishAfterCloseOrOverwriteNewerA() {
        var terrain = new TerrainEngine(-7282931717569368816L, TerrainSettings.defaults());
        var view = new AtlasRaster.View(-100, -90, 12, 6, 1, AtlasRaster.Layer.HEIGHT);
        var left = flat(view, 74);
        var right = flat(view, 223);
        var start = AtlasCompare.pick(left, right, 0.5, 6, 1, 3, 0);
        var end = AtlasCompare.pick(left, right, 0.5, 6, 1, 5, 0);
        assertTrue(start.rightSide() && end.rightSide());
        assertEquals(223, end.surfaceY());
        var queue = new ArrayDeque<Runnable>();
        var stale = new AtlasSectionPanel.Job(capture(right, start, end, terrain), queue::add);
        assertFalse(stale.ready());
        assertNull(stale.poll());
        stale.close();
        var current = new AtlasSectionPanel.Job(capture(left, start, end, terrain), queue::add);
        queue.removeLast().run();
        assertTrue(current.ready());
        var section = current.poll();
        assertEquals(74, section.maxY());
        assertEquals(start.blockX(), section.blockX(0));
        assertEquals(end.blockX(), section.blockX(section.width() - 1));
        queue.removeFirst().run();
        assertFalse(stale.ready());
        assertNull(stale.poll());
        assertSame(section, current.poll());
        current.close();
        assertFalse(current.ready());
        assertNull(current.poll());
    }

    private static AtlasRaster.Raster flat(AtlasRaster.View view, int height) {
        var river = new TerrainEngine.UndergroundRiver(0, 0, 0, 0);
        var col = new TerrainEngine.Column(height, TerrainEngine.NO_WATER, BiomeKind.PLAINS, 0, 0,
            0, 0, 0, 0, false, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, river, false, 0, 0);
        var columns = new TerrainEngine.Column[(view.width() + 1) * 2];
        Arrays.fill(columns, col);
        return new AtlasRaster.Raster(view, new int[view.width()], columns, null, null);
    }
}
