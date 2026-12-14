package dev.stratafront.client;

import dev.stratafront.client.FieldLine.Point;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.PriorityQueue;
import java.util.function.BooleanSupplier;

/** A dry path on a small, observed upper surface. No game objects, movement or chunk access. */
final class FieldPath {
    static final int BLOCKED = Integer.MIN_VALUE;
    static final int RANGE = 64;
    private static final int MARGIN = 12;
    private static final int MAX_STEPS = 512;

    interface Probe { int floor(int x, int z); }
    enum Status { FOUND, NONE, LIMITED, TOO_FAR, VIA_BLOCKED, FIRST_GAP, SECOND_GAP }
    record Result(Status status, List<Point> steps, int cost, int jumps, int descents, double distance) {
        static Result stopped(Status status) {
            return new Result(status, List.of(), 0, 0, 0, 0);
        }
    }

    /** At most 89 x 89 columns. Written once on the client thread, then read-only. */
    static final class Grid {
        final Point start, end;
        private final int x0, z0, w, h;
        private final int[] floors;
        private int filled;

        private Grid(Point a, Point b, int x0, int z0, int w, int h) {
            start = a; end = b;
            this.x0 = x0; this.z0 = z0; this.w = w; this.h = h;
            floors = new int[w * h];
        }

        static Grid window(Point a, Point b, int left, int top, int right, int bottom) {
            if (a == null || b == null || a.equals(b) || Math.abs((long) a.x() - b.x()) > RANGE
                    || Math.abs((long) a.z() - b.z()) > RANGE) return null;
            int loX = Math.min(a.x(), b.x()), hiX = Math.max(a.x(), b.x());
            int loZ = Math.min(a.z(), b.z()), hiZ = Math.max(a.z(), b.z());
            if (loX < left || hiX > right || loZ < top || hiZ > bottom) return null;
            int x = (int) Math.max(left, (long) loX - MARGIN), z = (int) Math.max(top, (long) loZ - MARGIN);
            return new Grid(a, b, x, z, (int) (Math.min(right, (long) hiX + MARGIN) - x + 1),
                (int) (Math.min(bottom, (long) hiZ + MARGIN) - z + 1));
        }

        boolean capture(Probe probe, int quota, long nanos) {
            long until = System.nanoTime() + nanos;
            int end = Math.min(floors.length, filled + quota);
            while (filled < end) {
                floors[filled] = probe.floor(x0 + filled % w, z0 + filled / w);
                filled++;
                if ((filled & 31) == 0 && System.nanoTime() - until >= 0) break;
            }
            return filled == floors.length;
        }

        boolean relevant(int x, int y, int z) {
            if (x < x0 || z < z0 || x >= (long) x0 + w || z >= (long) z0 + h) return false;
            int i = (z - z0) * w + x - x0;
            // Taller changes can replace WORLD_SURFACE. A hidden support also matters.
            return i < filled && (floors[i] == BLOCKED || y >= floors[i] - 1);
        }

        boolean contains(Point p) {
            return p.x() >= x0 && p.z() >= z0 && p.x() < (long) x0 + w && p.z() < (long) z0 + h;
        }

        boolean complete() { return filled == floors.length; }

        int at(Point p) { return floors[index(p)]; }
        private int index(Point p) { return (p.z() - z0) * w + (p.x() - x0); }
        private Point point(int i) { return new Point(x0 + i % w, z0 + i / w); }

        /** Recheck even the supports of a route whose visible top texture stayed identical. */
        boolean matches(Result route, Probe probe) {
            Point prev = null;
            for (var p : route.steps()) {
                int y = at(p);
                if (y != probe.floor(p.x(), p.z())) return false;
                if (prev != null && p.x() != prev.x() && p.z() != prev.z()
                        && (y != probe.floor(prev.x(), p.z()) || y != probe.floor(p.x(), prev.z()))) return false;
                prev = p;
            }
            return true;
        }
    }

    private record Node(int index, int cost, int jumps, int estimate) {}
    private static final Comparator<Node> ORDER = Comparator.comparingInt(Node::estimate)
        .thenComparingInt(Node::jumps).thenComparingInt(n -> -n.cost).thenComparingInt(Node::index);

    // Octile lower bound without any elevation charges. All four side cells must be level for
    // a diagonal: no cutting through an obstructed or unseen corner with a 0.6-block body.
    private static int heuristic(Grid g, int a, int b) {
        int dx = Math.abs(a % g.w - b % g.w), dz = Math.abs(a / g.w - b / g.w);
        return 10 * Math.max(dx, dz) + 4 * Math.min(dx, dz);
    }

    /** Both legs share the same bounded snapshot, work budget and deadline. */
    private static final class Budget {
        private final BooleanSupplier cancelled;
        private final long until;
        private int remaining;

        Budget(BooleanSupplier cancelled, int limit, long nanos) {
            this.cancelled = cancelled;
            remaining = limit;
            until = System.nanoTime() + nanos;
        }

        boolean expired() { return cancelled.getAsBoolean() || System.nanoTime() - until >= 0; }
        boolean next() { return --remaining >= 0 && !expired(); }
    }

    static Result search(Grid g, BooleanSupplier cancelled, int budget, long nanos) {
        return search(g, null, cancelled, budget, nanos);
    }

    static Result search(Grid g, Point via, BooleanSupplier cancelled, int budget, long nanos) {
        if (g == null) return Result.stopped(Status.TOO_FAR);
        var work = new Budget(cancelled, budget, nanos);
        if (!g.complete() || work.expired()) return Result.stopped(Status.LIMITED);
        if (via == null) return leg(g, g.start, g.end, work);
        if (!g.contains(via) || via.equals(g.start) || via.equals(g.end) || g.at(via) == BLOCKED)
            return Result.stopped(Status.VIA_BLOCKED);

        Result first = leg(g, g.start, via, work);
        if (first.status != Status.FOUND)
            return Result.stopped(first.status == Status.NONE ? Status.FIRST_GAP : first.status);
        if (work.expired()) return Result.stopped(Status.LIMITED);
        Result second = leg(g, via, g.end, work);
        if (second.status != Status.FOUND)
            return Result.stopped(second.status == Status.NONE ? Status.SECOND_GAP : second.status);
        if (first.steps.size() + second.steps.size() - 2 > MAX_STEPS || work.expired())
            return Result.stopped(Status.LIMITED);
        var joined = new ArrayList<>(first.steps);
        joined.addAll(second.steps.subList(1, second.steps.size()));
        return new Result(Status.FOUND, List.copyOf(joined), first.cost + second.cost,
            first.jumps + second.jumps, first.descents + second.descents, first.distance + second.distance);
    }

    private static Result leg(Grid g, Point fromPoint, Point toPoint, Budget work) {
        int n = g.floors.length, a = g.index(fromPoint), b = g.index(toPoint);
        if (g.floors[a] == BLOCKED || g.floors[b] == BLOCKED) return Result.stopped(Status.NONE);
        var queue = new PriorityQueue<>(ORDER);
        int[] best = new int[n], jumps = new int[n], prev = new int[n];
        Arrays.fill(best, Integer.MAX_VALUE);
        best[a] = 0;
        queue.add(new Node(a, 0, 0, heuristic(g, a, b)));
        while (!queue.isEmpty()) {
            if (!work.next()) return Result.stopped(Status.LIMITED);
            var node = queue.remove();
            int i = node.index;
            if (node.cost != best[i] || node.jumps != jumps[i]) continue;
            if (i == b) {
                List<Point> steps = new ArrayList<>();
                double distance = 0;
                int down = 0;
                for (int j = b; j != a; j = prev[j]) {
                    if (steps.size() >= MAX_STEPS) return Result.stopped(Status.LIMITED);
                    steps.add(g.point(j));
                    int from = prev[j];
                    if (g.floors[from] > g.floors[j]) down++;
                    distance += j / g.w == from / g.w || j % g.w == from % g.w ? 1 : Math.sqrt(2);
                }
                steps.add(fromPoint);
                Collections.reverse(steps);
                return new Result(Status.FOUND, List.copyOf(steps), best[b], jumps[b], down, distance);
            }
            int x = i % g.w, z = i / g.w, y = g.floors[i];
            for (int dz = -1; dz <= 1; dz++) for (int dx = -1; dx <= 1; dx++) {
                if (dx == 0 && dz == 0 || x + dx < 0 || x + dx >= g.w || z + dz < 0 || z + dz >= g.h) continue;
                int j = i + dz * g.w + dx;
                if (g.floors[j] == BLOCKED) continue;
                int dy = g.floors[j] - y;
                if (dy < -1 || dy > 1) continue;
                boolean diagonal = dx != 0 && dz != 0;
                if (diagonal && (dy != 0 || g.floors[i + dx] != y || g.floors[i + dz * g.w] != y)) continue;
                int cost = node.cost + (diagonal ? 14 : 10) + (dy > 0 ? 14 : dy < 0 ? 6 : 0);
                int up = node.jumps + (dy > 0 ? 1 : 0);
                if (cost > best[j] || cost == best[j] && up >= jumps[j]) continue;
                best[j] = cost;
                jumps[j] = up;
                prev[j] = i;
                queue.add(new Node(j, cost, up, cost + heuristic(g, j, b)));
            }
        }
        return Result.stopped(Status.NONE);
    }
}
