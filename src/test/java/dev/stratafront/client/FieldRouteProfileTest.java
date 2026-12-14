package dev.stratafront.client;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class FieldRouteProfileTest {
    private static FieldLine.Point p(int x, int z) { return new FieldLine.Point(x, z); }
    private static FieldPath.Result found(double distance, FieldLine.Point... p) {
        return new FieldPath.Result(FieldPath.Status.FOUND, List.of(p), 60, 1, 1, distance);
    }

    @Test void profileUsesExactStepAndWaypointRatherThanTheEndpointLine() {
        var a = p(-46, -6);
        var c = p(-44, -6);
        var b = p(-42, -6);
        var route = found(4, a, p(-45, -6), c, p(-43, -6), b);
        var graph = FieldRouteProfile.capture(route, c, p -> p.equals(c) ? 105 : 104);
        assertNotNull(graph);
        assertEquals(List.of(104, 104, 105, 104, 104), graph.samples().stream().map(FieldRouteProfile.Sample::y).toList());
        assertEquals(List.of(0., 1., 2., 3., 4.), graph.samples().stream().map(FieldRouteProfile.Sample::distance).toList());
        assertEquals(2, graph.viaIndex());
        assertEquals(104, graph.startY());
        assertEquals(105, graph.viaY());
        assertEquals(104, graph.finishY());
        assertEquals(104, graph.minY());
        assertEquals(105, graph.maxY());
        assertEquals(120, graph.x(graph.samples().get(2), 20, 220));
        assertEquals(20, graph.y(graph.viaY(), 20, 80));
        assertEquals(80, graph.y(graph.startY(), 20, 80));
    }

    @Test void horizontalDistanceFollowsDiagonalsAndBacktrackingWithoutDeduplicatingNodes() {
        var a = p(0, 0);
        var c = p(2, 1);
        var b = p(0, 1);
        var route = found(Math.sqrt(2) + 3, a, p(1, 1), c, p(1, 1), b);
        Map<FieldLine.Point, Integer> floor = Map.of(a, 104, p(1, 1), 104, c, 104, b, 104);
        var g = FieldRouteProfile.capture(route, c, floor::get);
        assertNotNull(g);
        assertEquals(5, g.samples().size());
        assertEquals(Math.sqrt(2) + 1, g.samples().get(g.viaIndex()).distance(), 1.0e-10);
        assertEquals(Math.sqrt(2) + 3, g.distance(), 1.0e-10);
        assertEquals(50, g.y(104, 20, 80));
    }

    @Test void onlyCurrentFoundIdentityCanWhileInvalidationReturnsNull() {
        var a = p(0, 0);
        var b = p(1, 0);
        var r = found(1, a, b);
        var calls = new AtomicInteger();
        var current = new AtomicInteger(96);
        var g = FieldRouteProfile.capture(r, null, p -> { calls.incrementAndGet(); return current.get(); });
        assertNotNull(g);
        current.set(100);
        assertEquals(2, calls.get());
        assertEquals(96, g.finishY());
        assertEquals(2, calls.get());
        assertTrue(g.current(r));
        assertFalse(g.current(null));
        var replacement = found(1, a, b);
        assertEquals(r, replacement);
        assertFalse(g.current(replacement));
        assertThrows(UnsupportedOperationException.class, g.samples()::clear);
        for (var st : FieldPath.Status.values()) {
            if (st != FieldPath.Status.FOUND)
                assertNull(FieldRouteProfile.capture(FieldPath.Result.stopped(st), null, p -> fail("no read if not FOUND")));
        }
    }

    @Test void mismatchedOrIncompleteEvidenceDoesNotBecomeAProfile() {
        var a = p(0, 0);
        var c = p(1, 0);
        var b = p(2, 0);
        assertNull(FieldRouteProfile.capture(found(2, a, c, b), p(1, 1), p -> 58));
        assertNull(FieldRouteProfile.capture(found(2, a, c, b), a, p -> 58));
        assertNull(FieldRouteProfile.capture(found(4, a, c, a, c, b), c, p -> 58));
        assertNull(FieldRouteProfile.capture(found(2, a, b), null, p -> 58));
        assertNull(FieldRouteProfile.capture(found(6, a, c, b), c, p -> 58));
        assertNull(FieldRouteProfile.capture(found(2, a, c, b), c,
            p -> p.equals(c) ? FieldPath.BLOCKED : 58));
    }

    @Test void compressedLongProfileRetainsAllPeaksAndExactC() {
        var nodes = new ArrayList<FieldLine.Point>();
        for (int i = 0; i <= 512; i++) nodes.add(p(i, 0));
        var via = p(256, 0);
        var r = new FieldPath.Result(FieldPath.Status.FOUND, List.copyOf(nodes), 5120, 1, 1, 512);
        var g = FieldRouteProfile.capture(r, via, p -> p.x() == 256 ? 9 : -64);
        assertNotNull(g);
        assertEquals(513, g.samples().size());
        assertEquals(-64, g.minY());
        assertEquals(9, g.maxY());
        assertEquals(256, g.viaIndex());
        assertEquals(g.x(g.samples().get(255), 0, 180), g.x(g.samples().get(256), 0, 180));
        assertNotEquals(g.y(g.samples().get(255).y(), 0, 80), g.y(g.samples().get(256).y(), 0, 80));
        nodes.add(p(513, 0));
        var oversized = new FieldPath.Result(FieldPath.Status.FOUND, List.copyOf(nodes), 5130, 1, 1, 513);
        assertNull(FieldRouteProfile.capture(oversized, via, p -> fail("reject over-budget before visiting floor")));
    }

    @Test void layoutAdmitsTheTwoExistingAtlasSizes() {
        assertTrue(FieldRouteProfile.fits(320 - 12, 240 - 28 - 45));
        assertTrue(FieldRouteProfile.fits(640 - 12, 400 - 28 - 45));
        assertFalse(FieldRouteProfile.fits(235, 167));
        assertFalse(FieldRouteProfile.fits(308, 109));
    }

    @Test void elevationMetricsComputeAscentDescentAndMaxGrade() {
        var pts = List.of(p(0, 0), p(1, 0), p(2, 0), p(3, 0), p(4, 0));
        var route = new FieldPath.Result(FieldPath.Status.FOUND, pts, 10, 2, 1, 4.0);
        Map<FieldLine.Point, Integer> heights = Map.of(
            p(0, 0), 70, p(1, 0), 71, p(2, 0), 72, p(3, 0), 72, p(4, 0), 69);
        var profile = FieldRouteProfile.capture(route, null, heights::get);
        assertNotNull(profile);
        assertEquals(2, profile.totalAscent());
        assertEquals(3, profile.totalDescent());
        assertEquals(1, profile.maxStepRise());
        assertEquals(3, profile.maxStepDrop());
        assertEquals(300, profile.maxGradePercent());
    }

    @Test void gapAwareProfileSplitsUnloadedSegmentsWithoutFabricatingBridges() {
        var pts = List.of(p(0, 0), p(1, 0), p(2, 0), p(3, 0), p(4, 0), p(5, 0));
        var samples = FieldRouteProfile.captureWithGaps(pts, pt -> (pt.x() == 2 || pt.x() == 3) ? FieldPath.BLOCKED : 80 + pt.x());
        assertEquals(6, samples.size());
        assertTrue(samples.get(0).verified());
        assertTrue(samples.get(1).verified());
        assertFalse(samples.get(2).verified());
        assertFalse(samples.get(3).verified());
        assertTrue(samples.get(4).verified());
        assertTrue(samples.get(5).verified());
        var segments = FieldRouteProfile.segmentGaps(samples);
        assertEquals(List.of(
            new FieldRouteProfile.Segment(0, 1, true),
            new FieldRouteProfile.Segment(2, 3, false),
            new FieldRouteProfile.Segment(4, 5, true)
        ), segments);
    }
}
