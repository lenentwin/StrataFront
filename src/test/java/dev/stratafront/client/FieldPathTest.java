package dev.stratafront.client;

import dev.stratafront.client.FieldLine.Point;
import dev.stratafront.client.FieldPath.Grid;
import dev.stratafront.client.FieldPath.Probe;
import dev.stratafront.client.FieldPath.Status;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

import static dev.stratafront.client.FieldPath.BLOCKED;
import static org.junit.jupiter.api.Assertions.*;

final class FieldPathTest {
    private static final Point A = new Point(-18, -16), B = new Point(-14, -16);
    private static final Probe FLAT = (x, z) -> 70;
    private static final FieldAtlasView VIEW = new FieldAtlasView(-16, -16, 160, 308, 167, AtlasRaster.Layer.HEIGHT);

    private static Grid read(Point from, Point to, Probe p) {
        var g = Grid.window(from, to, -60, -60, 60, 60);
        assertNotNull(g);
        assertTrue(g.capture(p, 8_000, 2_000_000_000L));
        return g;
    }

    private static FieldPath.Result find(Grid g) {
        return FieldPath.search(g, () -> false, 24_000, 2_000_000_000L);
    }

    @Test
    void unobstructedUsesDeterministicOctileNotManhattan() {
        var g = read(new Point(-30, -17), new Point(-21, -12), FLAT);
        var r = find(g);
        assertEquals(Status.FOUND, r.status());
        assertEquals(5 * 14 + 4 * 10, r.cost());
        assertEquals(5 * Math.sqrt(2) + 4, r.distance(), 1e-8);
        assertEquals(0, r.jumps());
        assertEquals(10, r.steps().size());
        for (int i = 0; i < 8; i++) assertEquals(r, find(g));
    }

    @Test
    void dryDetourBeatsBothWaterAndAnUnclimbableDrop() {
        for (int obstacle : new int[]{BLOCKED, 62, 77}) {
            var g = read(A, B, (x, z) -> x == -16 && z == -16 ? obstacle : 70);
            var r = find(g);
            assertEquals(Status.FOUND, r.status());
            assertEquals(48, r.cost()); // one diagonal, two level steps, another diagonal
            assertEquals(0, r.jumps());
            assertFalse(r.steps().contains(new Point(-16, -16)));
            assertTrue(r.distance() > 4);
        }
    }

    @Test
    void equalPriceChoosesFewerJumpsAndLongerLevelTrail() {
        // Cross the bump for 4*10 + 14 + 6, or take six plain steps around it. No diagonals.
        Probe passage = (x, z) -> {
            if (z == -16 && x >= -18 && x <= -14) return x == -16 ? 71 : 70;
            if (z == -15 && x >= -17 && x <= -15) return 70;
            return BLOCKED;
        };
        var r = find(read(A, B, passage));
        assertEquals(Status.FOUND, r.status());
        assertEquals(60, r.cost());
        assertEquals(6, r.distance());
        assertEquals(0, r.jumps());
        assertEquals(0, r.descents());
        assertTrue(r.steps().contains(new Point(-16, -15)));
        Probe direct = (x, z) -> z == -16 ? passage.floor(x, z) : BLOCKED;
        var jump = find(read(A, B, direct));
        assertEquals(60, jump.cost());
        assertEquals(4, jump.distance());
        assertEquals(1, jump.jumps());
        assertEquals(1, jump.descents());
    }

    @Test
    void cardinalOneBlockRequiresAJumpButTwoBlocksAreForbidden() {
        var up = find(read(A, B, (x, z) -> x >= -16 ? 71 : 70));
        var down = find(read(B, A, (x, z) -> x >= -16 ? 71 : 70));
        assertEquals(54, up.cost());
        assertEquals(1, up.jumps());
        assertEquals(46, down.cost());
        assertEquals(1, down.descents());
        for (int v : new int[]{72, 68, BLOCKED})
            assertEquals(Status.NONE, find(read(A, B, (x, z) -> x >= -16 ? v : 70)).status());
    }

    @Test
    void diagonalNeedsBothFlanksPresentAtTheSameHeight() {
        var p = new Point(-1, -1);
        var q = new Point(0, 0);
        for (int side : new int[]{BLOCKED, 69, 71}) {
            Probe edge = (x, z) -> x == -1 && z == 0 ? side : 70;
            assertEquals(20, find(read(p, q, edge)).cost());
        }
        var trapped = read(p, q, (x, z) -> x == z ? 70 : BLOCKED);
        assertEquals(Status.NONE, find(trapped).status());
        var clear = read(p, q, FLAT);
        var r = find(clear);
        assertEquals(14, r.cost());
        assertFalse(clear.matches(r, (x, z) -> x == 0 && z == -1 ? BLOCKED : 70));
    }

    @Test
    void unsupportedTargetsAndDisconnectedRegionsAreNotAValidRoute() {
        for (var p : List.of(A, B)) {
            var r = find(read(A, B, (x, z) -> x == p.x() && z == p.z() ? BLOCKED : 70));
            assertEquals(Status.NONE, r.status());
            assertTrue(r.steps().isEmpty());
        }
        var r = find(read(A, B, (x, z) -> x == -16 && z <= -4 ? BLOCKED : 70));
        assertEquals(Status.NONE, r.status()); // the only bypass is outside the visible margin
    }

    @Test
    void snapshotClipsToViewportAndWorkIsBounded() {
        assertNull(Grid.window(A, new Point(A.x() + 65, A.z()), -50, -50, 50, 50));
        assertNull(Grid.window(A, A, -50, -50, 50, 50));
        assertNull(Grid.window(A, B, -17, -17, -14, -16));
        var g = Grid.window(A, B, -18, -16, -14, -16);
        AtomicInteger n = new AtomicInteger();
        Probe count = (x, z) -> { assertEquals(-16, z); n.incrementAndGet(); return 70; };
        assertFalse(g.capture(count, 3, 2_000_000_000L));
        assertEquals(3, n.get());
        assertEquals(Status.LIMITED, find(g).status());
        assertTrue(g.capture(count, 3, 2_000_000_000L));
        assertEquals(5, n.get());
        assertEquals(Status.LIMITED, FieldPath.search(g, () -> true, 500, 60_000_000).status());
        assertEquals(Status.LIMITED, FieldPath.search(g, () -> false, 0, 60_000_000).status());
        assertEquals(Status.LIMITED, FieldPath.search(g, () -> false, 500, 0).status());
        assertEquals(Status.FOUND, find(g).status());
        var largest = Grid.window(new Point(-32, -32), new Point(32, 32), -90, -90, 90, 90);
        n.set(0);
        assertTrue(largest.capture((x, z) -> { n.incrementAndGet(); return 70; }, 8_000, 2_000_000_000L));
        assertEquals(89 * 89, n.get());
    }

    @Test
    void unchangedTextureDoesNotPreserveMissingSupportOrAStaleJob() {
        var queue = new ArrayList<Runnable>();
        var s = new FieldPathSearch(VIEW, A, B, -16, 80, -16);
        for (int i = 0; i < 12 && queue.isEmpty(); i++) s.refresh(FLAT, queue::add);
        assertEquals(1, queue.size());
        s.mark(5000, 72, -16);
        s.mark(-16, 49, -16);
        assertFalse(s.stale(-16, 80, -16));
        assertTrue(s.stale(-15, 80, -16));
        s.mark(-16, 69, -16);
        assertTrue(s.stale(-16, 80, -16));
        queue.removeFirst().run();
        s.poll();
        assertNull(s.result());
        var t = new FieldPathSearch(VIEW, A, B, -16, 80, -16);
        for (int i = 0; i < 12 && t.result() == null; i++) { t.refresh(FLAT, Runnable::run); t.poll(); }
        assertEquals(Status.FOUND, t.result().status());
        t.refresh((x, z) -> x == -16 ? BLOCKED : 70, Runnable::run);
        assertNull(t.result());
        t.cancel();
        assertNull(t.result());
    }

    @Test
    void dirtyWindowChecksSampledColumnsAndTheHiddenSupportingBlock() {
        var g = Grid.window(A, B, -18, -16, -14, -16);
        assertFalse(g.relevant(-18, 123, -16)); // not captured yet
        assertTrue(g.capture((x, z) -> x == -15 ? BLOCKED : 70, 5, 2_000_000_000L));
        assertFalse(g.relevant(-19, 70, -16));
        assertFalse(g.relevant(-18, 70, -17));
        assertFalse(g.relevant(-18, -50, -16));
        assertFalse(g.relevant(-18, 68, -16));
        assertTrue(g.relevant(-18, 69, -16));
        assertTrue(g.relevant(-18, 70, -16));
        assertTrue(g.relevant(-14, 120, -16));
        assertTrue(g.relevant(-15, 60, -16)); // unknown has no trusted height bound
    }

    @Test
    void noExtraChunkReadsAndNoMissingChunkShortcut() {
        var queries = new AtomicInteger();
        FieldBlocks.Loaded cache = (cx, cz) -> {
            queries.incrementAndGet();
            if (cx == -1) return null;
            return new FieldBlocks.Columns() {
                public FieldBlocks.Top get(int x, int z) { return new FieldBlocks.Top(70, "dirt", 0); }
                public int walkY(int x, int z) { return 70; }
            };
        };
        new FieldBlocks(VIEW, -16, -16, 2, cache);
        int expected = queries.getAndSet(0);
        var g = Grid.window(A, B, -50, -50, 50, 50);
        new FieldBlocks(VIEW, -16, -16, 2, cache, null, null,
            probe -> assertTrue(g.capture(probe, 8_000, 2_000_000_000L)));
        assertEquals(expected, queries.get());
        assertEquals(Status.NONE, find(g).status());
    }
}
