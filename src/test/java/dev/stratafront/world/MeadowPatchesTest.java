package dev.stratafront.world;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class MeadowPatchesTest {
    private static final long[] SEEDS = {-7282931717569368816L, 42, 2236296070635946539L, -6246794624753152227L};

    @Test
    void offMatchesTheOriginalSixColourRollIncludingNegativeCells() {
        // Recorded from the 18-block hash + probability + species expression before extraction.
        long hash = 1;
        for (long seed : SEEDS) for (double density : new double[]{0.25, 1, 3, 200}) {
            var field = new MeadowPatches(seed, density, false);
            for (int z = -49; z <= 49; z++) for (int x = -49; x <= 49; x++) {
                hash = 31 * hash + field.flower(x, z, (x + 49) * 0.0046);
            }
        }
        assertEquals(2187282547557077291L, hash);
    }

    @Test
    void zeroStaysEmptyAndIncreasingDensityOnlyAddsFlowers() {
        for (boolean drifts : new boolean[]{false, true}) {
            var empty = new MeadowPatches(42, 0, drifts);
            var usual = new MeadowPatches(42, 1, drifts);
            var dense = new MeadowPatches(42, 3, drifts);
            int added = 0;
            for (int z = -96; z < 96; z++) for (int x = -96; x < 96; x++) {
                assertEquals(0.0, empty.chance(x, z, 0.3));
                assertEquals(MeadowPatches.NONE, empty.flower(x, z, 0.3));
                int ordinary = usual.flower(x, z, 0.3), more = dense.flower(x, z, 0.3);
                if (ordinary != MeadowPatches.NONE) assertEquals(ordinary, more);
                else if (more != MeadowPatches.NONE) added++;
            }
            assertTrue(added > 500);
        }
    }

    @Test
    void chunkOrderDoesNotChangeTheTwoColourCrossfade() {
        var whole = new MeadowPatches(SEEDS[0], 200, true);
        int primary = 0, secondary = 0;
        for (int cz = 7; cz >= -8; cz--) for (int cx = 7; cx >= -8; cx--) {
            var chunk = new MeadowPatches(SEEDS[0], 200, true);
            for (int i = 255; i >= 0; i--) {
                int x = 16 * cx + i % 16, z = 16 * cz + i / 16;
                int flower = chunk.flower(x, z, 0);
                assertEquals(whole.flower(x, z, 0), flower);
                if (flower == MeadowPatches.NONE) continue;
                double hue = whole.hue(x, z);
                int base = (int) hue;
                assertTrue(flower == base % 6 || flower == (base + 1) % 6);
                if (hue - base < 0.3 || hue - base > 0.7) continue;
                if (flower == base % 6) primary++;
                else secondary++;
            }
        }
        assertTrue(primary > 5000 && secondary > 5000);
    }

    @Test
    void densityBudgetIsPreservedAcrossSeedsAndSlopes() {
        for (double density : new double[]{0.25, 1, 3}) {
            double before = 0, after = 0;
            int oldCount = 0, newCount = 0;
            for (long seed : SEEDS) {
                var old = new MeadowPatches(seed, density, false);
                var field = new MeadowPatches(seed, density, true);
                for (int z = -256; z < 256; z++) for (int x = -256; x < 256; x++) {
                    double slope = 0.46 * (x + 256) / 512;
                    before += old.chance(x, z, slope);
                    after += field.chance(x, z, slope);
                    if (old.flower(x, z, slope) != MeadowPatches.NONE) oldCount++;
                    if (field.flower(x, z, slope) != MeadowPatches.NONE) newCount++;
                }
            }
            assertEquals(1.0, after / before, 0.1);
            assertEquals(1.0, (double) newCount / oldCount, 0.1);
        }
    }

    @Test
    void swathesStretchLocallyButDoNotRepeatOrMirrorAcrossTheOrigin() {
        for (long seed : SEEDS) {
            var field = new MeadowPatches(seed, 1, true);
            // Compare orthogonal changes at ~8 blocks without consulting the wind angle.
            double east = 0, north = 0, ne = 0, nw = 0, farX = 0, farZ = 0;
            double sum = 0, square = 0, mirror = 0;
            int n = 0;
            for (int z = -320; z <= 320; z += 4) for (int x = -320; x <= 320; x += 4) {
                double p = field.chance(x, z, 0);
                east += sq(p - field.chance(x + 8, z, 0));
                north += sq(p - field.chance(x, z + 8, 0));
                ne += sq(p - field.chance(x + 6, z + 6, 0));
                nw += sq(p - field.chance(x - 6, z + 6, 0));
                farX += sq(p - field.chance(x + 72, z, 0));
                farZ += sq(p - field.chance(x, z + 72, 0));
                sum += p;
                square += p * p;
                mirror += p * field.chance(-x, -z, 0);
                n++;
            }
            double varianceSum = square - sum * sum / n;
            assertTrue(Math.max(Math.max(east / north, north / east), Math.max(ne / nw, nw / ne)) > 1.5);
            assertEquals(1, farX / (2 * varianceSum), 0.15);
            assertEquals(1, farZ / (2 * varianceSum), 0.15);
            assertEquals(0, (mirror - sum * sum / n) / varianceSum, 0.15);
        }
    }

    private static double sq(double x) { return x * x; }

    @Test
    void noNewDensityOrPaletteSeamEverySixteenOrEighteenBlocks() {
        var field = new MeadowPatches(SEEDS[0], 1, true);
        for (int period : new int[]{16, 18}) {
            double[] dp = new double[2], dh = new double[2];
            int[] n = new int[2];
            for (int z = -192; z < 192; z++) for (int x = -192; x < 192; x++) {
                double p = field.chance(x, z, 0.2), h = field.hue(x, z);
                for (int axis = 0; axis <= 1; axis++) {
                    int bin = Math.floorMod(axis == 0 ? x : z, period) == 0 ? 1 : 0;
                    int u = x - 1 + axis, v = z - axis;
                    dp[bin] += Math.abs(p - field.chance(u, v, 0.2));
                    dh[bin] += Math.abs(h - field.hue(u, v));
                    n[bin]++;
                }
            }
            assertEquals(1, (dp[1] / n[1]) / (dp[0] / n[0]), 0.1);
            assertEquals(1, (dh[1] / n[1]) / (dh[0] / n[0]), 0.1);
        }
    }
}
