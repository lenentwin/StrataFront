package dev.stratafront.client;

import java.util.ArrayList;
import java.util.List;
import java.util.function.ToIntFunction;

/** Elevations of the already verified supports, in itinerary order. No world access. */
record FieldRouteProfile(FieldPath.Result route, List<Sample> samples, int viaIndex, int minY, int maxY) {
    private static final int MAX_NODES = 513;

    record Sample(double distance, int y) {}
    record GapSample(double distance, int y, boolean verified) {}
    record Segment(int startIndex, int endIndex, boolean verified) {}

    FieldRouteProfile {
        samples = List.copyOf(samples);
    }

    static FieldRouteProfile capture(FieldPath.Result route, FieldLine.Point via, ToIntFunction<FieldLine.Point> floor) {
        if (route == null || route.status() != FieldPath.Status.FOUND) return null;
        var steps = route.steps();
        if (steps.size() < 2 || steps.size() > MAX_NODES) return null;
        var result = new ArrayList<Sample>(steps.size());
        double along = 0;
        int c = -1, min = Integer.MAX_VALUE, max = Integer.MIN_VALUE;
        FieldLine.Point previous = null;
        for (int i = 0; i < steps.size(); i++) {
            var point = steps.get(i);
            if (previous != null) {
                long dx = Math.abs((long) point.x() - previous.x()), dz = Math.abs((long) point.z() - previous.z());
                if ((dx | dz) == 0 || dx > 1 || dz > 1) return null;
                along += dx == 0 || dz == 0 ? 1 : Math.sqrt(2);
            }
            if (point.equals(via)) {
                if (c >= 0 || i == 0 || i == steps.size() - 1) return null;
                c = i;
            }
            int y = floor.applyAsInt(point);
            if (y == FieldPath.BLOCKED) return null;
            result.add(new Sample(along, y));
            min = Math.min(min, y);
            max = Math.max(max, y);
            previous = point;
        }
        if ((via != null && c < 0) || !(Math.abs(along - route.distance()) < 1.0e-7)) return null;
        return new FieldRouteProfile(route, result, c, min, max);
    }

    /**
     * Captures a bounded profile over arbitrary consecutive points, marking missing/blocked supports as explicit
     * unverified gaps instead of fabricating a continuous bridge (N097).
     */
    static List<GapSample> captureWithGaps(List<FieldLine.Point> points, ToIntFunction<FieldLine.Point> floor) {
        if (points == null || points.size() < 2 || points.size() > MAX_NODES) return List.of();
        var result = new ArrayList<GapSample>(points.size());
        double along = 0;
        FieldLine.Point previous = null;
        for (FieldLine.Point point : points) {
            if (previous != null) {
                along += Math.hypot((double) point.x() - previous.x(), (double) point.z() - previous.z());
            }
            int y = floor.applyAsInt(point);
            boolean verified = y != FieldPath.BLOCKED;
            result.add(new GapSample(along, verified ? y : FieldPath.BLOCKED, verified));
            previous = point;
        }
        return List.copyOf(result);
    }

    /** Splits a gap-aware sample list into contiguous verified and unverified runs (N097). */
    static List<Segment> segmentGaps(List<GapSample> points) {
        if (points == null || points.isEmpty()) return List.of();
        var segments = new ArrayList<Segment>();
        int start = 0;
        boolean state = points.getFirst().verified();
        for (int i = 1; i < points.size(); i++) {
            if (points.get(i).verified() != state) {
                segments.add(new Segment(start, i - 1, state));
                start = i;
                state = points.get(i).verified();
            }
        }
        segments.add(new Segment(start, points.size() - 1, state));
        return List.copyOf(segments);
    }

    boolean current(FieldPath.Result result) { return route == result; }
    boolean hasVia() { return viaIndex >= 0; }
    int startY() { return samples.getFirst().y(); }
    int finishY() { return samples.getLast().y(); }
    int viaY() { return samples.get(viaIndex).y(); }
    double distance() { return samples.getLast().distance(); }

    /** Cumulative upward elevation gain across the verified route (N095). */
    int totalAscent() {
        int sum = 0;
        for (int i = 1; i < samples.size(); i++) {
            int dy = samples.get(i).y() - samples.get(i - 1).y();
            if (dy > 0) sum += dy;
        }
        return sum;
    }

    /** Cumulative downward elevation loss across the verified route (N095). */
    int totalDescent() {
        int sum = 0;
        for (int i = 1; i < samples.size(); i++) {
            int dy = samples.get(i - 1).y() - samples.get(i).y();
            if (dy > 0) sum += dy;
        }
        return sum;
    }

    /** Largest single-step climb along the route (N095). */
    int maxStepRise() {
        int best = 0;
        for (int i = 1; i < samples.size(); i++) {
            best = Math.max(best, samples.get(i).y() - samples.get(i - 1).y());
        }
        return best;
    }

    /** Largest single-step drop along the route (N095). */
    int maxStepDrop() {
        int best = 0;
        for (int i = 1; i < samples.size(); i++) {
            best = Math.max(best, samples.get(i - 1).y() - samples.get(i).y());
        }
        return best;
    }

    /** Steepest step grade in percent (100 * |dy| / ds), rounded to integer percent (N095). */
    int maxGradePercent() {
        double best = 0.0;
        for (int i = 1; i < samples.size(); i++) {
            double ds = samples.get(i).distance() - samples.get(i - 1).distance();
            if (ds <= 1.0e-9) continue;
            double grade = Math.abs(samples.get(i).y() - samples.get(i - 1).y()) / ds * 100.0;
            if (grade > best) best = grade;
        }
        return (int) Math.round(best);
    }

    int x(Sample point, int left, int right) {
        return left + (int) Math.round((right - left) * point.distance() / distance());
    }

    int y(int elevation, int top, int bottom) {
        if (minY == maxY) return top + (bottom - top) / 2;
        return bottom - (int) Math.round((bottom - top) * ((double) elevation - minY) / ((double) maxY - minY));
    }

    static boolean fits(int mapWidth, int mapHeight) {
        return mapWidth >= 236 && mapHeight >= 110;
    }
}
