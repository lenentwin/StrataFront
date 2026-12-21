package dev.stratafront.terrain;

import java.util.concurrent.atomic.AtomicReferenceArray;

import static dev.stratafront.terrain.TerrainNoise.*;

/** Estimates moisture transport over uncut terrain in island coordinates. No biome or drainage queries. */
public final class RegionalClimate {
    @FunctionalInterface
    interface Surface {
        double height(double x, double z);
    }

    private record Node(int x, int z, double humidity) {}
    private static final int GRID = 128;
    private static final int HISTORY = 48;
    private final AtomicReferenceArray<Node> cache = new AtomicReferenceArray<>(16_384);
    private final long seed;
    private final Surface surface;

    RegionalClimate(long seed, Surface surface) {
        this.seed = seed;
        this.surface = surface;
    }

    void clearCaches() {
        for (int i = 0; i < cache.length(); i++) {
            cache.set(i, null);
        }
    }

    double moisture(double x, double z) {
        double px = x / GRID, pz = z / GRID;
        int gx = (int) Math.floor(px), gz = (int) Math.floor(pz);
        double tx = px - gx;
        return cubic(row(gx, gz - 1, tx), row(gx, gz, tx), row(gx, gz + 1, tx), row(gx, gz + 2, tx), pz - gz);
    }

    private double row(int x, int z, double u) {
        return cubic(node(x - 1, z), node(x, z), node(x + 1, z), node(x + 2, z), u);
    }

    // Positive B-spline weights suppress grid stripes and cannot overshoot the sampled range.
    private static double cubic(double a, double b, double c, double d, double u) {
        double v = 1 - u;
        return (a * v * v * v + b * (4 - 6*u*u + 3*u*u*u) + c * (4 - 6*v*v + 3*v*v*v) + d * u * u * u) / 6;
    }

    public static double windAngle(long seed, double x, double z) {
        return 0.62 * simplex(seed + 2721, x, z, 9600);
    }

    public static double windDirX(long seed, double x, double z) {
        return Math.cos(windAngle(seed, x, z));
    }

    public static double windDirZ(long seed, double x, double z) {
        return Math.sin(windAngle(seed, x, z));
    }

    private double node(int gx, int gz) {
        int slot = (gx * 73856093 ^ gz * 19349663) & (cache.length() - 1);
        Node cached = cache.get(slot);
        if (cached != null && cached.x == gx && cached.z == gz) return cached.humidity;
        double x = gx * (double) GRID, z = gz * (double) GRID;
        double elevation = surface.height(x, z);
        double value = 0;
        if (elevation > TerrainEngine.SEA_LEVEL) {
            double angle = windAngle(seed, x, z);
            double dx = GRID * Math.cos(angle), dz = GRID * Math.sin(angle);
            value = transport(surface, x, z, dx, dz, elevation);
        }
        cache.set(slot, new Node(gx, gz, value));
        return value;
    }

    // Follow the prevailing westerlies back to open water. A ridge beyond the
    // moisture source cannot cast a shadow across the intervening sea.
    static double transport(Surface surface, double x, double z, double dx, double dz, double elevation) {
        double source = 0, shadow = 0, ascent = 0;
        double remaining = 1;
        for (int i = 1; i <= HISTORY; i++) {
            double h = surface.height(x - i * dx, z - i * dz);
            double proximity = 1 - smoother(1, HISTORY, i);
            if (i <= 6) ascent += (elevation - Math.max(TerrainEngine.SEA_LEVEL, h)) / 6;
            shadow = Math.max(shadow, smoother(60, 700, h - elevation) * proximity * remaining);
            double ocean = smoother(2, 15, TerrainEngine.SEA_LEVEL - h) * 0.48;
            source += remaining * proximity * ocean;
            remaining *= 1 - ocean;
            if (remaining < 0.005 && i >= 6) break;
        }
        double windward = smoother(25, 410, ascent);
        return source * 0.21 * (1 - shadow) + windward * (0.11 + 0.16 * source) - shadow * 0.35;
    }
}
