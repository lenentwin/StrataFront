package dev.stratafront.client;

import java.util.ArrayList;
import java.util.List;
import java.util.function.ToIntFunction;

/** Elevations of the already verified supports, in itinerary order. No world access. */
record FieldRouteProfile(FieldPath.Result route, List<Sample> samples, int viaIndex, int minY, int maxY) {
    private static final int MAX_NODES = 513;

    record Sample(double distance, int y) {}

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

    boolean current(FieldPath.Result result) { return route == result; }
    boolean hasVia() { return viaIndex >= 0; }
    int startY() { return samples.getFirst().y(); }
    int finishY() { return samples.getLast().y(); }
    int viaY() { return samples.get(viaIndex).y(); }
    double distance() { return samples.getLast().distance(); }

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
