package dev.stratafront.client;

import dev.stratafront.client.FieldLine.Point;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicBoolean;

/** One transient search. The worker gets only an immutable completed grid and an abort token. */
final class FieldPathSearch {
    private final AtomicBoolean invalid = new AtomicBoolean();
    private final FieldPath.Grid grid;
    private final int originX, originY, originZ;
    private CompletableFuture<FieldPath.Result> job;
    private FieldPath.Result answer;
    private int slices;
    private Point waypoint;
    private AtomicBoolean superseded = new AtomicBoolean();

    FieldPathSearch(FieldAtlasView view, Point a, Point b, int originX, int originY, int originZ) {
        this.originX = originX;
        this.originY = originY;
        this.originZ = originZ;
        var bounds = view.sampleView();
        grid = FieldPath.Grid.window(a, b, bounds.blockX(0.5), bounds.blockZ(0.5),
            bounds.blockX(bounds.width() - 0.5), bounds.blockZ(bounds.height() - 0.5));
        if (grid == null) answer = FieldPath.Result.stopped(FieldPath.Status.TOO_FAR);
    }

    boolean stale(int x, int y, int z) {
        return invalid.get() || originX != x || originY != y || originZ != z;
    }

    void mark(int x, int y, int z) {
        if (!invalid.get() && grid != null && grid.relevant(x, y, z)) invalid.set(true);
    }

    void cancel() {
        invalid.set(true);
        discardAnswer();
    }

    boolean contains(Point point) { return grid != null && !invalid.get() && grid.contains(point); }

    /** Replace the requested itinerary, never the existing A/B window or partially filled grid. */
    void via(Point point) {
        if (grid == null || invalid.get() || java.util.Objects.equals(waypoint, point)) return;
        discardAnswer();
        superseded = new AtomicBoolean();
        waypoint = point;
    }

    private void discardAnswer() {
        superseded.set(true);
        if (job != null) job.cancel(false);
        job = null;
        answer = null;
    }

    FieldPath.Result result() { return invalid.get() ? null : answer; }

    int floor(Point point) { return grid.at(point); }

    void poll() {
        if (job == null || !job.isDone() || invalid.get()) return;
        try {
            answer = job.join();
        } catch (CompletionException e) {
            answer = FieldPath.Result.stopped(FieldPath.Status.LIMITED);
        }
        job = null;
    }

    void refresh(FieldPath.Probe probe, Executor pool) {
        if (invalid.get() || job != null || grid == null) return;
        if (answer != null) {
            if (answer.status() == FieldPath.Status.FOUND && !grid.matches(answer, probe)) invalid.set(true);
            return;
        }
        // One slice per local map refresh: bound both elapsed time and work on the client.
        if (!grid.complete()) {
            if (++slices > 24) {
                answer = FieldPath.Result.stopped(FieldPath.Status.LIMITED);
                return;
            }
            if (!grid.capture(probe, 4096, 2_000_000L)) return;
        }
        var data = grid;
        var token = invalid;
        var replaced = superseded;
        var through = waypoint;
        job = CompletableFuture.supplyAsync(() -> FieldPath.search(data, through,
            () -> token.get() || replaced.get(), 24_000, 150_000_000L), pool);
    }
}
