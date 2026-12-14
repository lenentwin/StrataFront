package dev.stratafront.client;

import dev.stratafront.client.FieldLine.Mark;
import dev.stratafront.client.FieldLine.Point;
import dev.stratafront.client.FieldLine.Reading;
import java.util.HashSet;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class FieldLineTest {
    private static final Point START = new Point(-18, -16);
    private static final Point END = new Point(-14, -16);
    private static final Reading FLAT = Reading.floor(80);

    @Test
    void simpleTopIsOnlyClearWhenWholeFootprintWasChecked() {
        var checked = new HashSet<Point>();
        var result = FieldLine.inspect(START, END, (x, z) -> {
            assertTrue(checked.add(new Point(x, z)));
            assertEquals(-16, z);
            return FLAT;
        });
        assertTrue(result.flat());
        assertEquals(5, checked.size());
        assertEquals(4, result.length());
        assertEquals(Mark.LEVEL, result.between(0, 1));
    }

    @Test
    void equalEndpointsDoNotHideACliffOrWaterInTheMiddle() {
        var gap = FieldLine.inspect(START, END, (x, z) -> x == -16 ? Reading.floor(74) : FLAT);
        assertFalse(gap.flat());
        assertEquals(6, gap.rise());
        assertEquals(6, gap.drop());
        assertEquals(Mark.EDGE, gap.between(0, 1));
        var water = FieldLine.inspect(START, END, (x, z) -> x == -16 ? Reading.WATER : FLAT);
        assertFalse(water.flat());
        assertTrue(water.water());
        assertEquals(Mark.WATER, water.between(.4, .6));
        assertEquals(0, water.drop());
        assertEquals(0, water.rise());
    }

    @Test
    void directionDistinguishesRiseFromDropAndSmallStepFromAbruptChange() {
        FieldLine.Probe up = (x, z) -> Reading.floor(x < -16 ? 60 : 63);
        var a = FieldLine.inspect(START, END, up);
        var b = FieldLine.inspect(END, START, up);
        assertEquals(3, a.rise());
        assertEquals(0, a.drop());
        assertEquals(3, b.drop());
        assertEquals(0, b.rise());
        var step = FieldLine.inspect(START, END, (x, z) -> Reading.floor(x < -16 ? 60 : 61));
        assertEquals(Mark.STEP, step.between(0, 1));
        assertFalse(step.flat());
    }

    @Test
    void playerWidthTouchesAnOffCenterObstruction() {
        // At x=1 the line from (0,0) to (5,1) misses the square centered on (1,1).
        // A 0.6-block wide player brushes it; the more distant square (0,1) is untouched.
        var line = FieldLine.inspect(new Point(0, 0), new Point(5, 1), (x, z) -> {
            if (x == 0 && z == 1) fail("outside footprint");
            return x == 1 && z == 1 ? Reading.floor(83) : FLAT;
        });
        assertEquals(3, line.rise());
        assertEquals(3, line.drop());
        assertFalse(line.flat());
    }

    @Test
    void diagonalSideAndUnknownIntervalsStayConservative() {
        var a = new Point(-17, -17);
        var b = new Point(-15, -15);
        var side = FieldLine.inspect(a, b, (x, z) -> (x == -16 && z == -17) ? Reading.floor(84) : FLAT);
        assertEquals(4, side.side());
        var edge = FieldLine.inspect(a, b, (x, z) -> {
            if (x == -17 && z == -16) return null;
            if (x == -16 && z == -17) return Reading.WATER;
            if (x == -15 && z == -15) return Reading.FLUID;
            return FLAT;
        });
        assertTrue(edge.unknown());
        assertTrue(edge.water());
        assertTrue(edge.fluid());
        assertEquals(Mark.UNKNOWN, edge.between(0, 1));
        assertEquals(Mark.FLUID, edge.between(.95, 1));
        assertFalse(edge.flat());
    }

    @Test
    void coverageUsesOnlyExistingFrameLookupsAndRechecksSupport() {
        var view = new FieldAtlasView(-16, -16, 160, 308, 167, AtlasRaster.Layer.HEIGHT);
        AtomicInteger reads = new AtomicInteger();
        AtomicInteger floor = new AtomicInteger(40);
        FieldBlocks.Loaded cache = (cx, cz) -> {
            reads.incrementAndGet();
            return new FieldBlocks.Columns() {
                public FieldBlocks.Top get(int x, int z) {
                    return new FieldBlocks.Top(41, "grass", 0x112233);
                }
                public Reading inspect(int x, int z) {
                    return x == -16 && floor.get() < 40 ? Reading.UNKNOWN : Reading.floor(40);
                }
            };
        };
        new FieldBlocks(view, -16, -16, 2, cache);
        int baseline = reads.getAndSet(0);
        var before = new FieldBlocks(view, -16, -16, 2, cache, START, END);
        assertEquals(baseline, reads.getAndSet(0));
        assertTrue(before.line().flat());
        floor.set(-1);
        var after = new FieldBlocks(view, -16, -16, 2, cache, START, END);
        assertEquals(baseline, reads.get());
        assertTrue(after.sameAs(before)); // unchanged top texture is not a verdict on supports
        assertTrue(after.line().unknown());
    }

    @Test
    void absentSideChunkMakesDiagonalIncompleteEvenWhenEndpointsLoaded() {
        var view = new FieldAtlasView(-16, -16, 160, 308, 167, AtlasRaster.Layer.BIOMES);
        FieldBlocks.Columns solid = new FieldBlocks.Columns() {
            public FieldBlocks.Top get(int x, int z) { return new FieldBlocks.Top(40, "stone", 0); }
            public Reading inspect(int x, int z) { return Reading.floor(40); }
        };
        var line = new FieldBlocks(view, -16, -16, 5,
            (cx, cz) -> cx == -2 && cz == -1 ? null : solid, new Point(-17, -17), new Point(-15, -15));
        assertTrue(line.line().unknown());
        assertFalse(line.line().flat());
    }

    @Test
    void remoteOrIncompleteInputDoesNotStartAScan() {
        FieldLine.Probe forbidden = (x, z) -> fail("no lookup");
        assertNull(FieldLine.inspect(START, null, forbidden));
        assertNull(FieldLine.inspect(START, START, forbidden));
        assertNull(FieldLine.inspect(START, new Point(90000, -111100), forbidden));
        assertNull(FieldLine.inspect(new Point(Integer.MIN_VALUE, 0), new Point(Integer.MAX_VALUE, 0), forbidden));
    }
}
