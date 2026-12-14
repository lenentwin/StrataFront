package dev.stratafront.client;

import dev.stratafront.client.FieldLine.Point;
import dev.stratafront.client.FieldPath.Grid;
import dev.stratafront.client.FieldPath.Probe;
import dev.stratafront.client.FieldPath.Result;
import dev.stratafront.client.FieldPath.Status;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.PriorityQueue;
import java.util.Random;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

import static dev.stratafront.client.FieldPath.BLOCKED;
import static org.junit.jupiter.api.Assertions.*;

final class FieldWaypointTest {
    private static final Point A = new Point(-47, -28), B = new Point(9, -28);
    private static final Point C = new Point(-19, -20);
    private static final long TIME = 2_000_000_000L;
    private static final FieldAtlasView VIEW = new FieldAtlasView(-19, -28, 160, 308, 167, AtlasRaster.Layer.HEIGHT);
    private static final Probe POOL = (x, z) ->
        (x + 19) * (x + 19) * 36 + (z + 28) * (z + 28) * 121 <= 121 * 36 ? BLOCKED : 104;

    private static Grid read(Point from, Point to, Probe p) {
        var g = Grid.window(from, to, -100, -100, 100, 100);
        assertTrue(g.capture(p, 8_000, TIME));
        return g;
    }

    private static Result via(Grid g, Point c) {
        return FieldPath.search(g, c, () -> false, 24_000, TIME);
    }

    @Test void eitherBankAndMovingFurtherSouthPreserveEndpointsAndOneJoin() {
        var g = read(A, B, POOL);
        var original = via(g, null);
        assertEquals(616, original.cost());
        assertTrue(original.steps().contains(new Point(-19, -35)));
        for (var c : new Point[]{new Point(-19, -35), new Point(-19, -21), C}) {
            var r = via(g, c);
            assertEquals(Status.FOUND, r.status());
            assertEquals(A, r.steps().getFirst());
            assertEquals(B, r.steps().getLast());
            assertEquals(1, Collections.frequency(r.steps(), c));
            assertEquals(57, r.steps().size());
            assertEquals(c.equals(C) ? 624 : 616, r.cost());
            assertEquals(c.equals(C) ? 2 * (Math.sqrt(2) - 1) : 0, r.distance() - original.distance(), 1e-8);
            assertEquals(0, r.jumps() + r.descents());
        }
        assertEquals(original, via(g, null));
    }

    @Test void equalCostCanHaveDifferentLengthAndJumps() {
        var g = read(new Point(-46, -6), new Point(-42, -6), (x, z) -> {
            if (z == -6 && x >= -46 && x <= -42) return x == -44 ? 105 : 104;
            return z == -5 && x >= -45 && x <= -43 ? 104 : BLOCKED;
        });
        var direct = via(g, null);
        var guided = via(g, new Point(-44, -6));
        assertEquals(60, direct.cost());
        assertEquals(60, guided.cost());
        assertEquals(0, direct.jumps());
        assertEquals(6, direct.distance());
        assertEquals(4, guided.distance());
        assertEquals(1, guided.jumps());
        assertEquals(1, guided.descents());
    }

    @Test void unsupportedViaAndBrokenLegsNeverReturnHalfAPath() {
        var g = read(A, B, POOL);
        for (var p : new Point[]{A, B, new Point(-19, -28), new Point(-19, -15), new Point(22, -28)}) {
            var r = via(g, p);
            assertEquals(Status.VIA_BLOCKED, r.status());
            assertTrue(r.steps().isEmpty());
        }
        assertTrue(g.contains(new Point(21, -16)));
        for (int wall : new int[]{-21, -17}) {
            var split = read(A, B, (x, z) -> x == wall ? BLOCKED : 104);
            var r = via(split, C);
            assertEquals(wall < C.x() ? Status.FIRST_GAP : Status.SECOND_GAP, r.status());
            assertTrue(r.steps().isEmpty());
            assertEquals(0, r.cost());
        }
    }

    @Test void aSingleBudgetAndDeadlineCoverBothLegsAndCombinedSteps() {
        Point c = new Point(2, 0);
        var g = read(new Point(0, 0), new Point(4, 0), (x, z) -> 75);
        assertEquals(Status.FOUND, FieldPath.search(g, c, () -> false, 6, TIME).status());
        assertEquals(Status.LIMITED, FieldPath.search(g, c, () -> false, 5, TIME).status());
        assertEquals(Status.LIMITED, FieldPath.search(g, c, () -> false, 100, 0).status());
        var calls = new AtomicInteger();
        assertEquals(Status.LIMITED, FieldPath.search(g, c, () -> calls.incrementAndGet() > 5, 100, TIME).status());
        var longPath = read(new Point(0, 0), new Point(64, 16), (x, z) -> {
            if (x < 0 || x > 64 || z < 0 || z > 16) return BLOCKED;
            return z % 2 == 0 || x == (z % 4 == 1 ? 64 : 0) ? 80 : BLOCKED;
        });
        assertEquals(Status.LIMITED, via(longPath, new Point(64, 8)).status());
    }

    @Test void staleDiagonalFlankAndEitherLegInvalidateTheWholeResult() {
        var g = read(A, B, POOL);
        var r = via(g, C);
        assertTrue(g.matches(r, POOL));
        for (var p : new Point[]{A, B, C, new Point(-47, -27)}) {
            assertFalse(g.matches(r, (x, z) -> x == p.x() && z == p.z() ? BLOCKED : POOL.floor(x, z)));
        }
        var corner = read(new Point(0, 0), new Point(2, 2),
            (x, z) -> x == z || x == 0 && z == 1 || x == 1 && z == 0 ? 72 : BLOCKED);
        assertEquals(Status.SECOND_GAP, via(corner, new Point(1, 1)).status());
    }

    @Test void replacementReusesOneSnapshotIgnoresAnOldJobAndRespectsDirtySupport() {
        var t = new FieldPathSearch(VIEW, A, B, -44, 104, -33);
        var pending = new ArrayList<Runnable>();
        var reads = new AtomicInteger();
        for (int i = 0; i < 24 && pending.isEmpty(); i++)
            t.refresh((x, z) -> { reads.incrementAndGet(); return POOL.floor(x, z); }, pending::add);
        assertEquals(2025, reads.get());
        assertEquals(1, pending.size());
        assertTrue(t.contains(C));
        Probe noReads = (x, z) -> fail("C must not expand the observation grid");
        t.via(C);
        t.refresh(noReads, pending::add);
        pending.removeFirst().run();
        t.poll();
        assertNull(t.result());
        pending.removeFirst().run();
        t.poll();
        assertEquals(624, t.result().cost());
        t.via(null);
        t.refresh(noReads, Runnable::run);
        t.poll();
        assertEquals(616, t.result().cost());
        t.via(new Point(-19, -21));
        t.refresh(noReads, Runnable::run);
        t.poll();
        assertEquals(Status.FOUND, t.result().status());
        t.mark(-19, 103, -21);
        assertNull(t.result());
        t.cancel();
        t.poll();
        assertNull(t.result());
    }

    private record Node(int index, int price) {}

    /** Separate reference: Dijkstra, encode the secondary key below one unit of cost. */
    private static int reference(int[] y, int a, int b) {
        var q = new PriorityQueue<Node>(Comparator.comparingInt(Node::price));
        var done = new boolean[y.length];
        q.add(new Node(a, 0));
        while (!q.isEmpty()) {
            var node = q.remove();
            int i = node.index;
            if (done[i]) continue;
            done[i] = true;
            if (i == b) return node.price;
            for (int j = 0; j < y.length; j++) {
                if (y[j] == BLOCKED || done[j]) continue;
                int x = i % 8, z = i / 8, xx = j % 8, zz = j / 8;
                if (Math.max(Math.abs(x - xx), Math.abs(z - zz)) != 1) continue;
                int price;
                if (x != xx && z != zz) {
                    if (y[i] != y[j] || y[z * 8 + xx] != y[i] || y[zz * 8 + x] != y[i]) continue;
                    price = 1400;
                } else {
                    if (Math.abs(y[j] - y[i]) > 1) continue;
                    price = y[j] == y[i] ? 1000 : y[j] > y[i] ? 2401 : 1600;
                }
                q.add(new Node(j, node.price + price));
            }
        }
        return -1;
    }

    @Test void checkedAgainstIndependentDijkstraForEachLeg() {
        var rng = new Random(1703);
        int found = 0;
        for (int trial = 0; trial < 120; trial++) {
            var y = new int[64];
            Arrays.setAll(y, i -> rng.nextInt(5) == 0 ? BLOCKED : 70 + rng.nextInt(3));
            y[0] = y[35] = y[63] = 71;
            var g = Grid.window(new Point(0, 0), new Point(7, 7), 0, 0, 7, 7);
            assertTrue(g.capture((x, z) -> y[x + z * 8], 64, TIME));
            var r = via(g, new Point(3, 4));
            int first = reference(y, 0, 35), second = reference(y, 35, 63);
            if (first < 0) assertEquals(Status.FIRST_GAP, r.status());
            else if (second < 0) assertEquals(Status.SECOND_GAP, r.status());
            else {
                found++;
                assertEquals(Status.FOUND, r.status());
                assertEquals(first + second, r.cost() * 100 + r.jumps());
            }
        }
        assertTrue(found > 0 && found < 120);
    }
}
