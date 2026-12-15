package dev.stratafront.eb;

import static org.junit.jupiter.api.Assertions.*;

import dev.stratafront.eb.core.EbCanonicalRecord;
import dev.stratafront.eb.core.EbCoords;
import dev.stratafront.eb.core.EbProfile;
import dev.stratafront.eb.core.EbProfile.HydrologyMode;
import dev.stratafront.eb.core.EbProfile.ProjectionMode;
import dev.stratafront.eb.runtime.EbDomainSolver.OwnerSnapshot;
import dev.stratafront.eb.runtime.EbOwnerCache;
import dev.stratafront.eb.runtime.EbProjector;
import dev.stratafront.eb.runtime.EbProjector.ChunkProjectionPlan;
import dev.stratafront.eb.science.EbGeology.BedrockType;
import dev.stratafront.eb.science.EbHydrology;
import dev.stratafront.eb.science.EbHydrology.BoundaryExit;
import dev.stratafront.eb.science.EbHydrology.ChannelSection;
import dev.stratafront.eb.science.EbHydrology.ComponentHydrologyResult;
import dev.stratafront.eb.science.EbHydrology.ExitKind;
import dev.stratafront.eb.science.EbHydrology.LakeSolution;
import dev.stratafront.eb.science.EbHydrology.SpaceStepResult;
import dev.stratafront.eb.science.EbHydrology.TopologyGraph;
import dev.stratafront.eb.science.EbP2Solver;
import dev.stratafront.eb.science.EbP2Solver.CoupledMultiDomainResult;
import dev.stratafront.eb.science.EbP2Solver.MultiDomainComponentInput;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;

/**
 * Verifies all EB-S1 Hydrology (B0 & P2) analytical benchmarks (hydrology/VALIDATION.md §1),
 * post-epoch topological rollback guard, and EB-V1 multi-threaded / cache-eviction / chunk-order
 * byte-identical determinism across extremal and ensemble seeds.
 */
class EbHydrologyAndDeterminismTest {

    @Test
    void hydrologyUnitConversionPlateauRankSymmetricTieBreakAndLakesMatchValidation() {
        double area = EbCoords.HYDRO_AREA_M2; // 262,144 m^2

        // 1. 1 mm/day all year -> r = 0.365 m/yr, Vout = 95,682.56 m^3/yr, Qmean = 0.003034074074... m^3/s
        double vOut1MmDay = 0.365 * area;
        assertEquals(95_682.56, vOut1MmDay, 1.0e-9);
        assertEquals(0.003034074074, vOut1MmDay / EbCoords.YEAR_SECONDS, 1.0e-11);

        // 2. Dry plateau H = [3, 3, 3, 1] draining to marine exit at right end -> F == H, rank of first three = [2, 1, 0]
        long[] px = { 0, 1, 2, 3 };
        long[] pz = { 0, 0, 0, 0 };
        double[] ph = { 3.0, 3.0, 3.0, 1.0 };
        int[][] pd4 = {
            { -1, 1, -1, -1 },
            { 0, 2, -1, -1 },
            { 1, 3, -1, -1 },
            { 2, -1, -1, -1 }
        };
        double[][] pExt = new double[4][4];
        for (double[] row : pExt) Arrays.fill(row, Double.NaN);
        boolean[] pMar = { false, false, false, true };
        List<BoundaryExit> pExits = List.of(new BoundaryExit(3, 3, 0, 4, 0, 0.0, ExitKind.MARINE));

        TopologyGraph plateauGraph = EbHydrology.buildTopologyGraph(px, pz, ph, pd4, pExt, pMar, pExits);
        assertArrayEquals(ph, plateauGraph.spillF, 0.0);
        assertEquals(2, plateauGraph.cellRank[0]);
        assertEquals(1, plateauGraph.cellRank[1]);
        assertEquals(0, plateauGraph.cellRank[2]);

        // 3. Symmetric exits at X = -1 and X = +1 from (0, 0) -> chooses X = -1 regardless of exit list order
        int[][] singleD4 = { { -1, -1, -1, -1 } };
        double[][] singleExt = { { Double.NaN, Double.NaN, Double.NaN, Double.NaN } };
        BoundaryExit leftExit = new BoundaryExit(0, 0, 0, -1, 0, 0.0, ExitKind.MARINE);
        BoundaryExit rightExit = new BoundaryExit(0, 0, 0, +1, 0, 0.0, ExitKind.MARINE);

        TopologyGraph gLR = EbHydrology.buildTopologyGraph(
            new long[] { 0 }, new long[] { 0 }, new double[] { 1.0 },
            singleD4, singleExt, new boolean[] { true }, List.of(leftExit, rightExit)
        );
        TopologyGraph gRL = EbHydrology.buildTopologyGraph(
            new long[] { 0 }, new long[] { 0 }, new double[] { 1.0 },
            singleD4, singleExt, new boolean[] { true }, List.of(rightExit, leftExit)
        );
        assertEquals(-1L, gLR.nodeOutDstX[0]);
        assertEquals(-1L, gRL.nodeOutDstX[0]);

        // 4. Single lake benchmark (hydrology/VALIDATION.md §1):
        // H = 10, F = 14, r = 0.1, p = 0.2, e = 0.8 => N/A = I/A + 0.1 - 0.7*f
        int[] oneMember = { 0 };
        long[] lx = { 0 };
        long[] lz = { 0 };
        double[] lh = { 10.0 };
        boolean[] lGlac = { false };
        double[] lr = { 0.1 };
        double[] lp = { 0.2 };
        double[] le = { 0.8 };

        // Case A: I = 0.25 * A -> N/A = 0.35 - 0.7*f = 0 => f = 0.5, stage = 10.5 m, Aw = 131072 m^2, Vstore = 32768 m^3, Vout = 0
        LakeSolution lakeA = EbHydrology.solveLakeBasin(14.0, 0.25 * area, oneMember, lx, lz, lh, lGlac, lr, lp, le, singleD4);
        assertEquals(10.5, lakeA.lakeStageM(), 1.0e-12);
        assertEquals(0.5, lakeA.memberWetFraction()[0], 1.0e-12);
        assertEquals(131_072.0, lakeA.wetAreaM2(), 1.0e-7);
        assertEquals(32_768.0, lakeA.vStoreM3(), 1.0e-7);
        assertEquals(0.0, lakeA.vOutM3Yr(), 1.0e-9);

        // Case B: I = 0.8 * A -> spills at F = 14.0, Vout = 0.2 * A = 52,428.8 m^3/yr
        LakeSolution lakeB = EbHydrology.solveLakeBasin(14.0, 0.80 * area, oneMember, lx, lz, lh, lGlac, lr, lp, le, singleD4);
        assertEquals(14.0, lakeB.lakeStageM(), 1.0e-12);
        assertEquals(52_428.8, lakeB.vOutM3Yr(), 1.0e-7);
        assertTrue(lakeB.spilling());

        // Case C: I = 0.6 * A -> N first hits 0 at stage = 11.0 (f = 1.0) and stays constant 0 on [11, 14]: MUST choose 11.0, NOT 14.0!
        LakeSolution lakeC = EbHydrology.solveLakeBasin(14.0, 0.60 * area, oneMember, lx, lz, lh, lGlac, lr, lp, le, singleD4);
        assertEquals(11.0, lakeC.lakeStageM(), 1.0e-12);
        assertEquals(0.0, lakeC.vOutM3Yr(), 1.0e-9);

        // 5. Two bowls in series H = [10, 14, 9, 12, 8] -> second bowl receives 0.2*A => f2 = 3/7, stage2 = 9 + 3/7, Vout2 = 0
        LakeSolution lake2 = EbHydrology.solveLakeBasin(
            12.0, 0.20 * area, oneMember, lx, lz, new double[] { 9.0 }, lGlac, lr, lp, le, singleD4
        );
        assertEquals(9.0 + 3.0 / 7.0, lake2.lakeStageM(), 1.0e-12);
        assertEquals(3.0 / 7.0, lake2.memberWetFraction()[0], 1.0e-12);
        assertEquals(0.0, lake2.vOutM3Yr(), 1.0e-9);

        // 6. Two pockets of one bowl H = [0, 5, 0] with F = 10, e = [0.5, 0, 0.5], I = 1.0 * A -> stage = 1.0, splitPool = true!
        int[][] pocketD4 = {
            { -1, 1, -1, -1 },
            { 0, 2, -1, -1 },
            { 1, -1, -1, -1 }
        };
        LakeSolution split = EbHydrology.solveLakeBasin(
            10.0, 1.0 * area,
            new int[] { 0, 1, 2 },
            new long[] { 0, 1, 2 },
            new long[] { 0, 0, 0 },
            new double[] { 0.0, 5.0, 0.0 },
            new boolean[] { false, false, false },
            new double[] { 0.0, 0.0, 0.0 },
            new double[] { 0.0, 0.0, 0.0 },
            new double[] { 0.5, 0.0, 0.5 },
            pocketD4
        );
        assertEquals(1.0, split.lakeStageM(), 1.0e-12);
        assertTrue(split.splitPool(), "Disjoint wet pockets separated by dry ridge inside bowl must raise SPLIT_POOL");
    }

    @Test
    void dudleyManningHydraulicsSpaceSedimentAndRollbackGuardMatchValidation() {
        EbProfile prof = EbProfile.strictB0();

        // 1. Channel section benchmark (hydrology/VALIDATION.md §1):
        // Wform = 7 m => Qform = (7 / DUDLEY_COEFF)^2 ≈ 1.3229166667 m^3/s => Qmean = Qform / 4
        // S = 0.00010918585125834084 => yform ≈ 1.0 m, b ≈ 4.0 m, tau ≈ 0.774582 Pa
        double qFormTarget = (7.0 / EbHydrology.DUDLEY_WIDTH_COEFF_SI) * (7.0 / EbHydrology.DUDLEY_WIDTH_COEFF_SI);
        assertEquals(1.3229166667, qFormTarget, 1.0e-9);
        ChannelSection sec = EbHydrology.solveChannelSection(
            prof, 5.0e6, qFormTarget / 4.0, 0.00010918585125834084, false
        );
        assertEquals(7.0, sec.wFormM(), 1.0e-11);
        assertEquals(1.0, sec.yFormM(), 1.0e-6);
        assertEquals(4.0, sec.bottomWidthBM(), 1.0e-6);
        assertEquals(0.774582, sec.shearTauPa(), 1.0e-5);
        assertTrue(sec.yMeanM() > 0.0 && sec.yMeanM() < sec.yFormM());
        assertTrue(sec.wMeanM() > sec.bottomWidthBM() && sec.wMeanM() < sec.wFormM());

        // 2. SPACE reach analytical exponential routing: S_in = 100, E = 30, alpha = 1.0
        // alpha = ve * Wform * Delta / Qform = 1.0 => Qform = 1e-5 * 10 * 512 = 0.0512 m^3/s for Wform = 10 m
        SpaceStepResult space = EbHydrology.routeSpaceReach(
            100.0, 30.0, 20.0, 10.0, 0.0512, 10.0, 1.0, 0.35, false, false
        );
        assertEquals(55.751560882, space.sOutSolidM3(), 1.0e-8);
        assertEquals(74.248439118, space.dDepositedSolidM3(), 1.0e-8);
        assertEquals(130.0, space.sOutSolidM3() + space.dDepositedSolidM3(), 1.0e-12);

        // Lake/sea box retention: Q == 0 -> 1.0; v_box * A_box == Q -> 0.5
        assertEquals(1.0, EbHydrology.computeBoxRetentionFraction(10_000.0, 0.0), 0.0);
        assertEquals(0.5, EbHydrology.computeBoxRetentionFraction(10_000.0, EbHydrology.SPACE_VBOX_MPS * 10_000.0), 1.0e-12);

        // 3. Post-epoch guard full rollback (hydrology/VALIDATION.md §1):
        // 4-cell chain H = [12.0, 1.03, 1.01, 1.00] with upstream PortImport (A_topo=10 km^2, Q~2 m^3/s, S_in=200,000 m^3):
        // Cell 0 (12.0 -> 1.03, unprotected) undergoes genuine erosion (h1Candidate[0] != h0[0]),
        // Cell 1 (1.03, protected) passes sediment downstream into Cell 2 (1.01 -> 1.00, unprotected),
        // where heavy deposition raises h1Candidate[2] above 1.03 (reversing slope 1 -> 2 and creating a pit at cell 1)!
        // Guard MUST reject the epoch and revert Hdisplay of ALL 4 cells (including cell 0!) back to H[0]!
        long[] gx = { 0, 1, 2, 3 };
        long[] gz = { 0, 0, 0, 0 };
        double[] h0 = { 2.00, 1.02, 1.01, 1.00 };
        int[][] d4 = {
            { -1, 1, -1, -1 },
            { 0, 2, -1, -1 },
            { 1, 3, -1, -1 },
            { 2, -1, -1, -1 }
        };
        double[][] ext = new double[4][4];
        for (double[] r : ext) Arrays.fill(rowOrSelf(r), Double.NaN);
        boolean[] mar = { false, false, false, true };
        List<BoundaryExit> exits = List.of(new BoundaryExit(3, 3, 0, 4, 0, 0.0, ExitKind.MARINE));
        TopologyGraph g = EbHydrology.buildTopologyGraph(gx, gz, h0, d4, ext, mar, exits);

        ComponentHydrologyResult guardRes = EbHydrology.solveComponent(
            prof, g, d4, ext, mar, exits,
            new boolean[] { false, false, false, false },
            new boolean[] { false, true, false, true },
            new double[] { 0.5, 0.5, 0.5, 0.5 },
            new double[] { 0.5, 0.5, 0.5, 0.5 },
            new double[] { 0.2, 0.2, 0.2, 0.2 },
            new double[] { 0.0, 0.0, 0.0, 0.0 },
            new double[] { 2.0, 0.5, 0.5, 0.5 },
            new double[] { 0.0005, 0.0005, 0.0005, 0.0005 },
            new BedrockType[] { BedrockType.SANDSTONE, BedrockType.SANDSTONE, BedrockType.SANDSTONE, BedrockType.SANDSTONE },
            new double[] { 100.0, 100.0, 100.0, 100.0 },
            List.of(new EbHydrology.PortImport(0, 10_000_000.0, 60_000_000.0, 800_000.0))
        );
        assertNotEquals(h0[0], guardRes.h1Candidate[0], "Cell 0 must have a nonzero candidate morphological update");
        assertFalse(guardRes.fluvialAccepted, "Slope-reversing or pit-creating fluvial step must be rejected by guard");
        assertArrayEquals(h0, guardRes.hDisplay, 0.0, "Rejected fluvial epoch must revert ALL cells of component to H[0]");
    }

    private static double[] rowOrSelf(double[] r) {
        return r;
    }

    @Test
    void twoDryBoundaryChainDemonstratesB0VirtualLossVersusP2ExactCouplingAndOrderIndependence() {
        // Synthetic 2-dry-boundary benchmark (hydrology/VALIDATION.md §1.1):
        // H = [6, 5 | 4, 3 | 2, 1 | sea] across 3 owners U, V, W, each cell producing r = 0.5 m/yr => j = 0.5 * A m^3/yr
        double r = 0.5;
        double jFlux = r * EbCoords.HYDRO_AREA_M2;

        MultiDomainComponentInput domU = makeTwoCellDomain(0, 0L, 6.0, 5.0, r);
        MultiDomainComponentInput domV = makeTwoCellDomain(1, 2L, 4.0, 3.0, r);
        MultiDomainComponentInput domW = makeTwoCellDomain(2, 4L, 2.0, 1.0, r);
        Map<Long, Boolean> sea = new HashMap<>();
        sea.put(EbP2Solver.packCoord(6L, 0L), Boolean.TRUE);

        // In B0: U exports 2j virtually, V exports 2j virtually, W exports only 2j to sea
        CoupledMultiDomainResult b0 = EbP2Solver.solveCoupledDomains(
            EbProfile.nominal(HydrologyMode.B0, ProjectionMode.STRICT_B0, true),
            List.of(domU, domV, domW),
            sea
        );
        assertEquals(2.0 * jFlux, b0.results()[0].totalVirtualWaterExportM3Yr, 1.0e-6);
        assertEquals(2.0 * jFlux, b0.results()[1].totalVirtualWaterExportM3Yr, 1.0e-6);
        assertEquals(2.0 * jFlux, b0.results()[2].totalMarineWaterExportM3Yr, 1.0e-6);

        // In P2: classes U=2, V=1, W=0 -> 5->4 carries 2j, 3->2 carries 4j, W mouth discharges all 6j to sea (0 virtual!)
        EbProfile p2Prof = EbProfile.nominal(HydrologyMode.P2, ProjectionMode.STRICT_B0, true);
        CoupledMultiDomainResult p2WUV = EbP2Solver.solveCoupledDomains(p2Prof, List.of(domW, domU, domV), sea);
        CoupledMultiDomainResult p2VWU = EbP2Solver.solveCoupledDomains(p2Prof, List.of(domV, domW, domU), sea);

        // Find W, U, V in both permutations and verify order-independence + exact 6j marine mouth export
        assertEquals(0, p2WUV.p2Class()[0]); // W
        assertEquals(2, p2WUV.p2Class()[1]); // U
        assertEquals(1, p2WUV.p2Class()[2]); // V
        assertEquals(6.0 * jFlux, p2WUV.results()[0].totalMarineWaterExportM3Yr, 1.0e-6);
        assertEquals(0.0, p2WUV.results()[0].totalVirtualWaterExportM3Yr, 1.0e-9);
        assertEquals(0.0, p2WUV.results()[1].totalVirtualWaterExportM3Yr, 1.0e-9);
        assertEquals(0.0, p2WUV.results()[2].totalVirtualWaterExportM3Yr, 1.0e-9);

        assertEquals(p2WUV.results()[0].totalMarineWaterExportM3Yr, p2VWU.results()[1].totalMarineWaterExportM3Yr, 0.0);
        assertEquals(p2WUV.results()[2].totalImportedPortWaterM3Yr, p2VWU.results()[0].totalImportedPortWaterM3Yr, 0.0);
    }

    private static MultiDomainComponentInput makeTwoCellDomain(int id, long startX, double hLeft, double hRight, double r) {
        return new MultiDomainComponentInput(
            id,
            new long[] { startX, startX + 1L },
            new long[] { 0L, 0L },
            new double[] { hLeft, hRight },
            new boolean[] { false, false },
            new boolean[] { true, true },
            new double[] { r, r },
            new double[] { r, r },
            new double[] { 0.0, 0.0 },
            new double[] { 0.0, 0.0 },
            new double[] { 0.4, 0.4 },
            new double[] { 0.002, 0.002 },
            new BedrockType[] { BedrockType.FELSIC, BedrockType.FELSIC },
            new double[] { 100.0, 100.0 }
        );
    }

    @Test
    void fullEndToEndMacroOwnerAndChunkProjectionAreByteIdenticalAcrossThreadsOrdersAndCacheEviction() throws Exception {
        EbProfile strictProf = EbProfile.strictB0();
        EbProfile cartoProf = EbProfile.playableDefault();
        String dimId = "stratafront_wgo:overworld";

        // 1. Extremal & EB-V1 ensemble seeds: solve macro-owner (0, 0) and verify conservation + finite canonical records
        long[] seeds = { 0L, 1L, -1L, Long.MIN_VALUE, Long.MAX_VALUE, 2L, 3L };
        EbOwnerCache mainCache = new EbOwnerCache();
        for (long seed : seeds) {
            OwnerSnapshot snap = mainCache.getOwner(seed, dimId, strictProf, 0L, 0L);
            assertTrue(snap.ownedCellCount > 8_000, "Unexpectedly small Voronoi owner cell count: " + snap.ownedCellCount);
            double watTol = StrictMath.max(1.0e-4, 1.0e-8 * StrictMath.max(1.0, snap.totalLandRunoffM3Yr));
            assertTrue(snap.maxAbsWaterResidualM3Yr <= watTol,
                "Water residual " + snap.maxAbsWaterResidualM3Yr + " > tol " + watTol + " on seed " + seed);
            assertTrue(snap.maxAbsSedimentResidualM3 <= 1.0e-5,
                "Sediment residual " + snap.maxAbsSedimentResidualM3 + " on seed " + seed);

            // EBS1 canonical binary snapshot must build cleanly (proving zero NaN / Infinity / -0.0 in published fields)
            EbCanonicalRecord rec = snap.toOwnedCanonicalRecord();
            assertEquals(64, rec.sha256Hex().length());
        }

        // 2. Multi-threaded single-flight burst + forced tiny-cache LRU eviction determinism on seed = 1L
        OwnerSnapshot baseline00 = mainCache.getOwner(1L, dimId, strictProf, 0L, 0L);
        byte[] baselineBytes00 = baseline00.toOwnedCanonicalRecord().toBytes();

        // Tiny 1 KiB cache budget forces immediate non-caching/eviction on every query (Architecture §5.1 stress test)
        EbOwnerCache tinyEvictCache = new EbOwnerCache(1024L, 2);
        ExecutorService pool = Executors.newFixedThreadPool(6);
        try {
            List<Callable<byte[]>> tasks = new ArrayList<>();
            for (int t = 0; t < 12; t++) {
                final long kx = (t % 2 == 0) ? 0L : -1L;
                tasks.add(() -> tinyEvictCache.getOwner(1L, dimId, strictProf, kx, 0L).toOwnedCanonicalRecord().toBytes());
            }
            List<Future<byte[]>> futures = pool.invokeAll(tasks);
            for (int t = 0; t < 12; t++) {
                byte[] got = futures.get(t).get();
                if (t % 2 == 0) {
                    assertEquals(-1, EbCanonicalRecord.firstDifferingByte(baselineBytes00, got),
                        "Concurrent / evicted owner snapshot differed at byte!");
                }
            }
        } finally {
            pool.shutdownNow();
        }

        // 3. Chunk projection order invariance (forward vs reverse vs shuffled) across a Voronoi macro-owner boundary!
        // Macro boundary between kx=-1 and kx=0 lies near hydrocell hx = 0 => block bx = 0 => chunk cx = 0!
        List<int[]> chunkCoords = new ArrayList<>();
        for (int cz = -2; cz <= 1; cz++) {
            for (int cx = -2; cx <= 1; cx++) {
                chunkCoords.add(new int[] { cx, cz });
            }
        }

        Map<String, int[]> forwardSolid = new HashMap<>();
        Map<String, byte[]> forwardFlora = new HashMap<>();
        for (int[] c : chunkCoords) {
            ChunkProjectionPlan plan = EbProjector.projectChunk(
                mainCache, 1L, dimId, cartoProf, c[0], c[1], -64, 1728, 63
            );
            String key = c[0] + "," + c[1];
            forwardSolid.put(key, plan.solidTopYExclusive.clone());
            forwardFlora.put(key, plan.floraPlan.lowCoverOnC().clone());
        }

        List<int[]> reversed = new ArrayList<>(chunkCoords);
        Collections.reverse(reversed);
        List<int[]> shuffled = new ArrayList<>(chunkCoords);
        Collections.shuffle(shuffled, new Random(0xEB51L));

        EbOwnerCache freshCache = new EbOwnerCache();
        for (List<int[]> order : List.of(reversed, shuffled)) {
            freshCache.clear();
            for (int[] c : order) {
                ChunkProjectionPlan plan = EbProjector.projectChunk(
                    freshCache, 1L, dimId, cartoProf, c[0], c[1], -64, 1728, 63
                );
                String key = c[0] + "," + c[1];
                assertArrayEquals(forwardSolid.get(key), plan.solidTopYExclusive, "Terrain seam/order drift at chunk " + key);
                assertArrayEquals(forwardFlora.get(key), plan.floraPlan.lowCoverOnC(), "Flora order drift at chunk " + key);
            }
        }
    }
}
