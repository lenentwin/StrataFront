package dev.stratafront.terrain;

import java.util.Arrays;

/** Reuses a sparse elevation lattice while one worker samples neighboring columns. */
final class ReliefGrid {
    private static final int CACHE_SIDE = 32;
    private static final int CACHE_MASK = CACHE_SIDE - 1;
    private final int spacing;
    private final long[] pointX = new long[CACHE_SIDE * CACHE_SIDE];
    private final long[] pointZ = new long[pointX.length];
    private final double[] heights = new double[pointX.length];
    private final double[] coefficients = new double[16];
    private long cellX = Long.MIN_VALUE;
    private long cellZ;
    private boolean crossesWaterline;
    private double height;
    private double slope;

    ReliefGrid(double scale, boolean mountainous) {
        // Keep sub-3.5-block world sampling even on enlarged Alpine/Gigaphilia scales (eliminates coarse shoreline squares)
        int terrainSpacing = scale > 1.8 ? 1 : (mountainous ? 2 : (scale <= 2.5 ? 4 : 2));
        // Lowlands have no narrow ridges or strata-controlled outcrops.
        spacing = mountainous ? terrainSpacing : terrainSpacing * 2;
        Arrays.fill(pointX, Long.MIN_VALUE);
    }

    void sample(Island island, double x, double z, double scale) {
        // The geology field uses world block coordinates. Preserve narrow outcrops on
        // very enlarged maps, where even a two-unit terrain step would skip over them.
        // In far-horizon LOD mode (stride >= 8), adjacent samples jump past the bicubic cell
        // anyway, so direct 3-point evaluation avoids 16x cache-miss evaluations per column.
        if (scale > 12 || TerrainEngine.isHorizonFastMode()) {
            double step = 8 / scale;
            height = island.detailedHeight(x, z);
            double dx = island.detailedHeight(x + step, z) - height;
            double dz = island.detailedHeight(x, z + step) - height;
            slope = Math.sqrt(dx * dx + dz * dz) / 8;
            return;
        }

        double gx = x / spacing;
        double gz = z / spacing;
        long ix = (long) Math.floor(gx);
        long iz = (long) Math.floor(gz);
        if (ix != cellX || iz != cellZ) {
            loadCell(island, ix, iz);
        }
        double u = gx - ix;
        double v = gz - iz;
        double a = cubic(coefficients, 0, u);
        double b = cubic(coefficients, 4, u);
        double c = cubic(coefficients, 8, u);
        double d = cubic(coefficients, 12, u);
        height = cubic(a, b, c, d, v);
        // A flat beach at exactly sea level makes every interpolated point on a
        // mixed cell wet. Resolve the waterline per block, keeping the continuous
        // grid gradient for materials. Lattice points already have exact heights.
        if (crossesWaterline && (u != 0 || v != 0)) {
            height = island.detailedHeight(x, z);
        }
        double dx = cubic(gradient(coefficients, 0, u), gradient(coefficients, 4, u),
            gradient(coefficients, 8, u), gradient(coefficients, 12, u), v);
        double m = monoSlope(a, b, c);
        double n = monoSlope(b, c, d);
        double bend = 3 * (c - b) - 2 * m - n;
        double curvature = 2 * (b - c) + m + n;
        double dz = (3 * curvature * v + 2 * bend) * v + m;
        slope = Math.sqrt(dx * dx + dz * dz) / (spacing * scale);
    }

    double height() {
        return height;
    }

    double slope() {
        return slope;
    }

    private void loadCell(Island island, long x, long z) {
        boolean wet = false, dry = false;
        for (int j = 0; j < 4; j++) {
            long row = z + j - 1;
            double a = point(island, x - 1, row);
            double b = point(island, x, row);
            double c = point(island, x + 1, row);
            double d = point(island, x + 2, row);
            // Monotone-bounded Hermite tangents preserve C1 smoothness on rolling terrain while
            // eliminating Catmull-Rom Gibbs ringing (4x4 sand ripples/sawtooth teeth) at cliff bases and coastlines.
            if (j == 1 || j == 2) {
                wet |= b < TerrainEngine.SEA_LEVEL || c < TerrainEngine.SEA_LEVEL;
                dry |= b >= TerrainEngine.SEA_LEVEL || c >= TerrainEngine.SEA_LEVEL;
            }
            double startSlope = monoSlope(a, b, c);
            double endSlope = monoSlope(b, c, d);
            coefficients[j * 4] = b;
            coefficients[j * 4 + 1] = startSlope;
            coefficients[j * 4 + 2] = 3 * (c - b) - 2 * startSlope - endSlope;
            coefficients[j * 4 + 3] = 2 * (b - c) + startSlope + endSlope;
        }
        crossesWaterline = wet && dry;
        cellX = x;
        cellZ = z;
    }

    private double point(Island island, long x, long z) {
        int index = ((int) x & CACHE_MASK) | ((int) z & CACHE_MASK) * CACHE_SIDE;
        if (pointX[index] != x || pointZ[index] != z) {
            // Samples just across an island's cell edge are in its submerged margin or
            // on the global fill surface, so either neighboring island gives the same value.
            heights[index] = island.detailedHeight((double) x * spacing, (double) z * spacing);
            pointX[index] = x;
            pointZ[index] = z;
        }
        return heights[index];
    }

    private static double cubic(double[] c, int i, double t) {
        return ((c[i + 3] * t + c[i + 2]) * t + c[i + 1]) * t + c[i];
    }

    private static double gradient(double[] c, int i, double t) {
        return (3 * c[i + 3] * t + 2 * c[i + 2]) * t + c[i + 1];
    }

    private static double cubic(double a, double b, double c, double d, double t) {
        double m = monoSlope(a, b, c);
        double n = monoSlope(b, c, d);
        double bend = 3 * (c - b) - 2 * m - n;
        double curvature = 2 * (b - c) + m + n;
        return ((curvature * t + bend) * t + m) * t + b;
    }

    private static double monoSlope(double prev, double cur, double next) {
        double d0 = cur - prev;
        double d1 = next - cur;
        if (d0 * d1 <= 0.0) return 0.0;
        double avg = 0.5 * Math.abs(d0 + d1);
        double cap = 2.0 * Math.min(Math.abs(d0), Math.abs(d1));
        return Math.copySign(Math.min(avg, cap), d0);
    }
}
