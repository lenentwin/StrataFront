package dev.stratafront.terrain;

import java.util.Arrays;

import static dev.stratafront.terrain.TerrainNoise.simplex;
import static dev.stratafront.terrain.TerrainNoise.smoother;

/** A two-block halo suffices to tell whether a cell has two connected neighbours. */
public final class JungleFerns {
    private static final int WIDTH = 20;
    private static final int[] STEP = {-1, 1, -WIDTH, WIDTH};
    private static final int EMPTY = Integer.MIN_VALUE;
    private final int[] floor = new int[WIDTH * WIDTH];
    private final long seed;

    public JungleFerns(long seed) {
        this.seed = seed;
        Arrays.fill(floor, EMPTY);
    }

    /** Test humidity and the physical canopy, not a light value that may still be settling. */
    public boolean suitable(int x, int z, TerrainEngine.Column c, int leaves, int clearance) {
        if (c.biome() != BiomeKind.JUNGLE || clearance <= 0 || leaves < 1 || c.slope() >= 0.43
            || c.river() || c.lake() || c.waterfall() || c.underground().present()
            || c.waterLevel() >= c.height()) return false;
        boolean damp = c.humidity() > 0.91;
        if (!damp && (leaves < 3 || c.humidity() <= 0.76)) return false;
        double field = simplex(seed + 2261, x, z, 12) + 0.26 * simplex(seed + 2267, x, z, 5);
        double fade = smoother(0.43, 0.30, c.slope()) * smoother(0, 8, clearance);
        return field > 1.4 - (1.4 - (damp ? -0.30 : 0.29)) * fade;
    }

    /** Relative X and Z in [-2, 17], including the read-only halo. */
    public void admit(int x, int z, int y) {
        if (x < -2 || x > 17 || z < -2 || z > 17) throw new IndexOutOfBoundsException();
        floor[(z + 2) * WIDTH + x + 2] = y;
    }

    /** Three or more connected cells; no isolated, diagonal-only or cliff-side flecks. */
    public boolean grouped(int x, int z) {
        if (x < 0 || x > 15 || z < 0 || z > 15) throw new IndexOutOfBoundsException();
        int i = (z + 2) * WIDTH + x + 2;
        if (floor[i] == EMPTY) return false;
        int neighbours = 0;
        for (int step : STEP) {
            int j = i + step;
            if (!joins(i, j)) continue;
            if (++neighbours >= 2) return true;
            for (int next : STEP) {
                if (j + next != i && joins(j, j + next)) return true;
            }
        }
        return false;
    }

    private boolean joins(int a, int b) {
        return floor[b] != EMPTY && Math.abs(floor[a] - floor[b]) <= 1;
    }
}
