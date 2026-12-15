package dev.stratafront.terrain;

import java.util.Arrays;
import java.util.Random;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class MountainErosionFieldTest {

    @Test
    void sameBucketReverseOrderChainConservesFullAreaAndStrictTopoOrder() {
        // 10 cells in ascending active[] order where flow runs strictly backwards (9 -> 8 -> ... -> 0 -> -1).
        // Under legacy bucket-sort, gentle slopes in the same height bucket would be visited backwards and lose mass.
        int n = 10;
        int total = 16;
        int[] active = new int[n];
        boolean[] inRegion = new boolean[total];
        int[] receiver = new int[total];
        Arrays.fill(receiver, -1);
        for (int i = 0; i < n; i++) {
            active[i] = i;
            inRegion[i] = true;
            receiver[i] = i == 0 ? -1 : i - 1;
        }
        // Pre-fill scratch arrays with dirty values to ensure accumulateTopological resets cleanly.
        float[] area = new float[total];
        int[] indegree = new int[total];
        int[] topo = new int[n];
        Arrays.fill(area, -99.0f);
        Arrays.fill(indegree, 77);

        int count = MountainErosionField.accumulateTopological(active, n, inRegion, receiver, area, indegree, topo);

        assertEquals(n, count);
        for (int k = 0; k < n; k++) {
            assertEquals(n - 1 - k, topo[k], "Expected strict upstream-to-downstream order at topo[" + k + "]");
            assertEquals((float) (n - k), area[k], 1e-6f, "Exact cumulative area at cell " + k);
        }
        assertEquals((float) n, totalExitArea(active, n, inRegion, receiver, area), 1e-6f);
    }

    @Test
    void yConfluenceSumsBothTributariesAndRespectsStableSourceOrder() {
        // Left branch: 10 -> 11 -> 12
        // Right branch: 20 -> 21 -> 12
        // Trunk: 12 -> 13 -> 14 -> -1
        // Deliberately store active[] downstream-first to verify topological ordering ignores height/index order.
        int total = 32;
        int[] active = {14, 13, 12, 21, 11, 20, 10};
        int n = active.length;
        boolean[] inRegion = new boolean[total];
        int[] receiver = new int[total];
        Arrays.fill(receiver, -1);
        for (int idx : active) inRegion[idx] = true;
        receiver[10] = 11;
        receiver[11] = 12;
        receiver[20] = 21;
        receiver[21] = 12;
        receiver[12] = 13;
        receiver[13] = 14;
        receiver[14] = -1;

        float[] area = new float[total];
        int[] indegree = new int[total];
        int[] topo = new int[n];

        int count = MountainErosionField.accumulateTopological(active, n, inRegion, receiver, area, indegree, topo);

        assertEquals(n, count);
        assertEquals(1.0f, area[10], 1e-6f);
        assertEquals(2.0f, area[11], 1e-6f);
        assertEquals(1.0f, area[20], 1e-6f);
        assertEquals(2.0f, area[21], 1e-6f);
        assertEquals(5.0f, area[12], 1e-6f);
        assertEquals(6.0f, area[13], 1e-6f);
        assertEquals(7.0f, area[14], 1e-6f);

        // Stable source queue order: 20 appears before 10 in active[], so topo starts with [20, 10, ...]
        assertEquals(20, topo[0]);
        assertEquals(10, topo[1]);
        assertTopologicalOrder(active, n, inRegion, receiver, topo, count);
        assertEquals((float) n, totalExitArea(active, n, inRegion, receiver, area), 1e-6f);
    }

    @Test
    void flatPlateauRetainsUnitAreaAndActiveOrder() {
        int n = 16;
        int[] active = new int[n];
        boolean[] inRegion = new boolean[32];
        int[] receiver = new int[32];
        Arrays.fill(receiver, -1);
        for (int i = 0; i < n; i++) {
            active[i] = i + 4;
            inRegion[active[i]] = true;
        }
        float[] area = new float[32];
        int[] indegree = new int[32];
        int[] topo = new int[n];

        int count = MountainErosionField.accumulateTopological(active, n, inRegion, receiver, area, indegree, topo);

        assertEquals(n, count);
        assertArrayEquals(active, topo);
        for (int idx : active) {
            assertEquals(1.0f, area[idx], 1e-6f);
        }
        assertEquals((float) n, totalExitArea(active, n, inRegion, receiver, area), 1e-6f);
    }

    @Test
    void outOfRegionExitGuardsOutsideCellsAndConservesTotalArea() {
        // Active cells: 5 -> 4 -> 3 -> 2 -> 1 (out of region), and 6 -> 9 (out of region)
        int total = 16;
        int[] active = {2, 3, 4, 5, 6};
        int n = active.length;
        boolean[] inRegion = new boolean[total];
        int[] receiver = new int[total];
        Arrays.fill(receiver, -1);
        for (int idx : active) inRegion[idx] = true;
        receiver[5] = 4;
        receiver[4] = 3;
        receiver[3] = 2;
        receiver[2] = 1; // outside inRegion
        receiver[6] = 9; // outside inRegion

        float[] area = new float[total];
        int[] indegree = new int[total];
        int[] topo = new int[n];
        area[1] = 777.0f;
        area[9] = 888.0f;
        indegree[1] = 42;
        indegree[9] = 99;

        int count = MountainErosionField.accumulateTopological(active, n, inRegion, receiver, area, indegree, topo);

        assertEquals(n, count);
        assertEquals(1.0f, area[5], 1e-6f);
        assertEquals(2.0f, area[4], 1e-6f);
        assertEquals(3.0f, area[3], 1e-6f);
        assertEquals(4.0f, area[2], 1e-6f);
        assertEquals(1.0f, area[6], 1e-6f);
        // Out-of-region cells must never be mutated or enqueued.
        assertEquals(777.0f, area[1], 1e-6f);
        assertEquals(888.0f, area[9], 1e-6f);
        assertEquals(42, indegree[1]);
        assertEquals(99, indegree[9]);
        for (int k = 0; k < count; k++) {
            assertTrue(inRegion[topo[k]], "Non-region cell enqueued into topo: " + topo[k]);
        }
        assertTopologicalOrder(active, n, inRegion, receiver, topo, count);
        assertEquals((float) n, totalExitArea(active, n, inRegion, receiver, area), 1e-6f);
    }

    @Test
    void randomAcyclicSteepestDescentForestsConserveTotalAreaExactly() {
        int side = 16;
        int total = side * side;
        int[] dx = {-1, 0, 1, -1, 1, -1, 0, 1};
        int[] dz = {-1, -1, -1, 0, 0, 1, 1, 1};
        Random rng = new Random(20261215L);

        for (int trial = 0; trial < 20; trial++) {
            float[] h = new float[total];
            boolean[] inRegion = new boolean[total];
            int regionCount = 0;
            for (int z = 1; z < side - 1; z++) {
                for (int x = 1; x < side - 1; x++) {
                    int idx = z * side + x;
                    // Quantize some trials coarsely to force flat plateaus and ties.
                    float val = trial % 3 == 0 ? rng.nextInt(5) * 0.25f : rng.nextFloat() * 100.0f;
                    h[idx] = val;
                    if (x >= 2 && x < side - 2 && z >= 2 && z < side - 2 && rng.nextDouble() < 0.85) {
                        inRegion[idx] = true;
                        regionCount++;
                    }
                }
            }
            int[] active = new int[regionCount];
            int ptr = 0;
            for (int i = 0; i < total; i++) {
                if (inRegion[i]) active[ptr++] = i;
            }
            int[] receiver = new int[total];
            Arrays.fill(receiver, -1);
            for (int k = 0; k < regionCount; k++) {
                int idx = active[k];
                int gx = idx % side;
                int gz = idx / side;
                int best = -1;
                float bestDrop = 0.0f;
                for (int d = 0; d < 8; d++) {
                    int nIdx = (gz + dz[d]) * side + (gx + dx[d]);
                    float drop = h[idx] - h[nIdx];
                    if (drop > bestDrop) {
                        bestDrop = drop;
                        best = nIdx;
                    }
                }
                receiver[idx] = best;
            }

            float[] area = new float[total];
            int[] indegree = new int[total];
            int[] topo = new int[regionCount];

            int count = MountainErosionField.accumulateTopological(
                active, regionCount, inRegion, receiver, area, indegree, topo);

            assertEquals(regionCount, count, "trial " + trial);
            assertTopologicalOrder(active, regionCount, inRegion, receiver, topo, count);
            assertEquals((float) regionCount, totalExitArea(active, regionCount, inRegion, receiver, area),
                1e-4f, "Total exit drainage area must equal regionCount on trial " + trial);
        }
    }

    @Test
    void v1AndV2FieldsAreDeterministicBoundedAndDistinctOnSyntheticMassif() {
        double cx = Island.SIZE * 0.5;
        double cz = Island.SIZE * 0.5;
        MountainErosionField.UpliftSampler massif = (x, z, out) -> {
            double dx = (x - cx) / 2200.0;
            double dz = (z - cz) / 1800.0;
            double r2 = dx * dx + dz * dz;
            if (r2 >= 3.2) {
                out[0] = 0.0;
                out[1] = 0.5;
                out[2] = 0.5;
                return;
            }
            double dome = 340.0 * Math.exp(-r2 * 1.45);
            double ridge = 95.0 * Math.exp(-(dz * dz) * 4.5) * Math.exp(-(dx * dx) * 0.9)
                * (0.65 + 0.35 * Math.cos(dx * 5.2 + dz * 2.1));
            out[0] = dome + ridge;
            out[1] = 0.45 + 0.35 * Math.sin(dx * 2.0 - dz * 1.5);
            out[2] = 0.70;
        };

        MountainErosionField v1DefaultCtor = new MountainErosionField(42L, 0.0, 0.0, 0.55, 1.1, 2.0, massif);
        MountainErosionField v1Explicit = new MountainErosionField(42L, 0.0, 0.0, 0.55, 1.1, 2.0, massif, false);
        MountainErosionField v2A = new MountainErosionField(42L, 0.0, 0.0, 0.55, 1.1, 2.0, massif, true);
        MountainErosionField v2B = new MountainErosionField(42L, 0.0, 0.0, 0.55, 1.1, 2.0, massif, true);

        assertFalse(v1DefaultCtor.isEmpty());
        assertFalse(v2A.isEmpty());

        double[] s1a = new double[4];
        double[] s1b = new double[4];
        double[] s2a = new double[4];
        double[] s2b = new double[4];

        double maxH2 = 0.0;
        double maxInc2 = 0.0;
        int changedSamples = 0;

        for (int gz = 32; gz < MountainErosionField.GRID - 32; gz += 4) {
            double wz = gz * ((double) Island.SIZE / (MountainErosionField.GRID - 1));
            for (int gx = 32; gx < MountainErosionField.GRID - 32; gx += 4) {
                double wx = gx * ((double) Island.SIZE / (MountainErosionField.GRID - 1));
                v1DefaultCtor.sample(wx, wz, s1a);
                v1Explicit.sample(wx, wz, s1b);
                v2A.sample(wx, wz, s2a);
                v2B.sample(wx, wz, s2b);

                // 7-arg ctor must be bit-identical to 8-arg topologicalDrainage=false
                assertArrayEquals(s1a, s1b, "7-arg ctor must delegate bit-identically to legacy v1");
                // v2 must be bit-identical across runs
                assertArrayEquals(s2a, s2b, "v2 topological drainage must be deterministic");

                for (int i = 0; i < 4; i++) {
                    assertTrue(Double.isFinite(s2a[i]), "Non-finite v2 output at index " + i);
                }
                assertTrue(s2a[0] >= 0.0, "Height must be non-negative");
                assertTrue(s2a[3] >= 0.0 && s2a[3] <= 1.0, "Incision must stay in [0..1]");
                if (s2a[0] > maxH2) maxH2 = s2a[0];
                if (s2a[3] > maxInc2) maxInc2 = s2a[3];
                if (Math.abs(s2a[0] - s1a[0]) > 1e-4 || Math.abs(s2a[3] - s1a[3]) > 1e-4) {
                    changedSamples++;
                }
            }
        }

        assertTrue(maxH2 > 200.0, "Expected realistic mountain peak elevation under v2, got " + maxH2);
        assertTrue(maxInc2 > 0.25, "Expected real fluvial incision under v2, got " + maxInc2);
        assertTrue(changedSamples > 0, "Expected v2 topological drainage to differ measurably from v1 bucket-sort");
    }

    private static float totalExitArea(int[] active, int regionCount, boolean[] inRegion,
                                       int[] receiver, float[] area) {
        float sum = 0.0f;
        for (int k = 0; k < regionCount; k++) {
            int idx = active[k];
            int rec = receiver[idx];
            if (rec < 0 || rec >= inRegion.length || !inRegion[rec]) {
                sum += area[idx];
            }
        }
        return sum;
    }

    private static void assertTopologicalOrder(int[] active, int regionCount, boolean[] inRegion,
                                               int[] receiver, int[] topo, int count) {
        int[] pos = new int[inRegion.length];
        Arrays.fill(pos, -1);
        for (int k = 0; k < count; k++) {
            int idx = topo[k];
            assertTrue(inRegion[idx], "topo[" + k + "] is not inRegion");
            assertEquals(-1, pos[idx], "Duplicate cell in topo: " + idx);
            pos[idx] = k;
        }
        for (int k = 0; k < regionCount; k++) {
            int idx = active[k];
            assertTrue(pos[idx] >= 0, "Active cell missing from topo: " + idx);
            int rec = receiver[idx];
            if (rec >= 0 && rec < inRegion.length && inRegion[rec]) {
                assertTrue(pos[idx] < pos[rec],
                    "Topological violation: upstream " + idx + " at " + pos[idx]
                        + " not before receiver " + rec + " at " + pos[rec]);
            }
        }
    }
}
