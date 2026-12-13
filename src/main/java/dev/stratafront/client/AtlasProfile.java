package dev.stratafront.client;

import java.util.function.DoubleToIntFunction;

/** A ruler transect over two complete 2D rasters, never the split-screen composite. */
record AtlasProfile(Curve left, Curve right, double step) {
    private static final int MAX_SAMPLES = 360;

    int size() { return left.y.length; }
    int minY() { return right == null ? left.minY : Math.min(left.minY, right.minY); }
    int maxY() { return right == null ? left.maxY : Math.max(left.maxY, right.maxY); }

    /**
     * Reproject the saved world endpoints: their original indices, cells and sides
     * need no longer match after a pan, zoom or preset change. Never clip a segment:
     * a partial graph would report the wrong endpoints, peak and ascent.
     * Step is the mean horizontal distance between samples in blocks.
     */
    static AtlasProfile sample(AtlasRaster.Raster left, AtlasRaster.Raster right,
                               AtlasCompare.Hit start, AtlasCompare.Hit end) {
        if (left == null || (right != null && !left.view().equals(right.view()))) return null;
        var path = path(left.view(), start, end);
        if (path == null) return null;
        Curve a = new Curve(path.size());
        Curve b = right == null ? null : new Curve(path.size());
        for (int i = 0; i < path.size(); i++) {
            int x = path.ix(i);
            int z = path.iz(i);
            if (!a.read(left, i, x, z) || (b != null && !b.read(right, i, x, z))) return null;
        }
        double step = path.size() == 1 ? 0 : AtlasRaster.horizontalDistance(
            start.blockX(), start.blockZ(), end.blockX(), end.blockZ()) / (path.size() - 1);
        return new AtlasProfile(a, b, step);
    }

    /** The same pixel path for the surface ruler and for a section of the selected terrain. */
    record Path(int x0, int z0, int x1, int z1, int intervals) {
        int size() { return intervals + 1; }
        int ix(int i) { return interpolate(x0, x1, i, intervals); }
        int iz(int i) { return interpolate(z0, z1, i, intervals); }
    }

    static Path path(AtlasRaster.View view, AtlasCompare.Hit start, AtlasCompare.Hit end) {
        if (start == null || end == null || view.layer() == AtlasRaster.Layer.RELIEF_3D
                || view.width() <= 0 || view.height() <= 0 || !Double.isFinite(view.step()) || view.step() <= 0) {
            return null;
        }
        int x0 = pixel(start.blockX(), view.x(), view.width(), view.step(), view::blockX);
        int z0 = pixel(start.blockZ(), view.z(), view.height(), view.step(), view::blockZ);
        int x1 = pixel(end.blockX(), view.x(), view.width(), view.step(), view::blockX);
        int z1 = pixel(end.blockZ(), view.z(), view.height(), view.step(), view::blockZ);
        if (x0 < 0 || z0 < 0 || x1 < 0 || z1 < 0) return null;

        int intervals = Math.min(MAX_SAMPLES - 1, Math.max(Math.abs(x1 - x0), Math.abs(z1 - z0)));
        return new Path(x0, z0, x1, z1, intervals);
    }

    private static int pixel(int block, double center, int count, double step, DoubleToIntFunction at) {
        double p = (block - center) / step + count * 0.5;
        if (!Double.isFinite(p)) return -1;
        // A rounded pixel centre can land exactly on the next bin at high zoom.
        // Prefer an actual matching sample, including the last visible one, never the shading halo.
        int i = Math.clamp((int) Math.floor(p), 0, count - 1);
        if (at.applyAsInt(i + 0.5) == block) return i;
        if (p < 0 || p >= count) return -1;
        if (i > 0 && at.applyAsInt(i - 0.5) == block) return i - 1;
        return i;
    }

    // Rational DDA with the same tie-break in both directions. Interpolate indices only, never heights.
    private static int interpolate(int from, int to, int i, int n) {
        return n == 0 ? from : (int) (((long) from * (n - i) + (long) to * i + n / 2) / n);
    }

    static final class Curve {
        private final int[] y;
        private final boolean[] water;
        private int minY = Integer.MAX_VALUE;
        private int maxY = Integer.MIN_VALUE;
        private int ascent;

        private Curve(int count) {
            y = new int[count];
            water = new boolean[count];
        }

        private boolean read(AtlasRaster.Raster raster, int i, int x, int z) {
            var c = raster.at(x, z);
            if (c == null) return false;
            water[i] = c.waterLevel() > c.height();
            y[i] = AtlasRaster.surfaceY(c);
            minY = Math.min(minY, y[i]);
            maxY = Math.max(maxY, y[i]);
            if (i > 0) ascent += Math.max(0, y[i] - y[i - 1]);
            return true;
        }

        int y(int i) { return y[i]; }
        boolean water(int i) { return water[i]; }
        int maxY() { return maxY; }
        int ascent() { return ascent; }
        int deltaY() { return y[y.length - 1] - y[0]; }
    }
}
