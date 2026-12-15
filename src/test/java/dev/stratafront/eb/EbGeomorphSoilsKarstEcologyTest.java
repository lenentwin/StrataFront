package dev.stratafront.eb;

import static org.junit.jupiter.api.Assertions.*;

import dev.stratafront.eb.core.EbCoords;
import dev.stratafront.eb.core.EbProfile;
import dev.stratafront.eb.science.EbClimate.FineClimateColumn;
import dev.stratafront.eb.science.EbEcology;
import dev.stratafront.eb.science.EbEcology.BlockColumnEligibility;
import dev.stratafront.eb.science.EbEcology.ChunkFloraPlan;
import dev.stratafront.eb.science.EbEcology.EcologyCellState;
import dev.stratafront.eb.science.EbEcology.RawTreeCandidate;
import dev.stratafront.eb.science.EbGeology;
import dev.stratafront.eb.science.EbGeology.BedrockType;
import dev.stratafront.eb.science.EbGeology.StratigraphicColumn;
import dev.stratafront.eb.science.EbGeomorphology;
import dev.stratafront.eb.science.EbGeomorphology.SlopeCellState;
import dev.stratafront.eb.science.EbGeomorphology.SlopeWindowResult;
import dev.stratafront.eb.science.EbGlaciology.GlacierCellState;
import dev.stratafront.eb.science.EbSoilsAndKarst;
import dev.stratafront.eb.science.EbSoilsAndKarst.SoilKarstCellState;
import dev.stratafront.eb.science.EbTectonics;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * Verifies EB-S1 Geomorphology (M1), Soils (S1), Karst (K1), and Ecology (E1 + P-E1 Matérn II)
 * analytical benchmarks, solid & water mass conservation, and sub-window / chunk-border tiling invariance.
 */
class EbGeomorphSoilsKarstEcologyTest {

    private static StratigraphicColumn uniformMaficColumn(double h0, double hInit, double porosity, double fracture) {
        double zr = h0 - hInit;
        double top = h0 + 500.0;
        double[] contacts = new double[9];
        Arrays.fill(contacts, top);
        BedrockType[] types = new BedrockType[8];
        Arrays.fill(types, BedrockType.MAFIC);
        double[] m = new double[6];
        if (hInit > 0.0) {
            m[BedrockType.MAFIC.id()] = (1.0 - porosity) * hInit;
        }
        return new StratigraphicColumn(BedrockType.MAFIC, top, top, contacts, types, h0, zr, m, fracture);
    }

    @Test
    void hillslopeWeatheringConvergenceMassConservationAndWindowTilingMatchGeomorphSpec() {
        EbProfile prof = EbProfile.strictB0();

        // 1. Isolated flat column weathering convergence (geomorphology/VALIDATION.md §3:
        // h0 = 0.40 m, P_max = 0.00006 m/yr [MAFIC a_weather=1.0, fracture=0], phi = 0.35, h* = 0.45 m, T = 1000 yr -> 0.43643333... m)
        double exactH1000 = 0.45 * StrictMath.log(StrictMath.exp(0.40 / 0.45) + (0.00006 * 1000.0) / (0.65 * 0.45));
        assertEquals(0.43643333, exactH1000, 1.0e-6);

        double err4 = StrictMath.abs(runFlatWeathering(prof, 4, 250.0) - exactH1000);
        double err8 = StrictMath.abs(runFlatWeathering(prof, 8, 125.0) - exactH1000);
        double err16 = StrictMath.abs(runFlatWeathering(prof, 16, 62.5) - exactH1000);
        assertTrue(err8 < err4 && err16 < err8, "Refining explicit weathering step must converge monotonically toward ODE");
        assertTrue(err16 < 3.0e-4);

        // 2. Procedural 12x12 core: exact solid mass conservation per rock class AND bit-identical tiling against four 6x6 quadrants
        EbTectonics tec = new EbTectonics();
        int coreN = 12;
        int halo = EbGeomorphology.TOTAL_HALO_CELLS; // 8
        int fullN = coreN + 2 * halo;
        StratigraphicColumn[] fullGrid = new StratigraphicColumn[fullN * fullN];
        for (int z = 0; z < fullN; z++) {
            for (int x = 0; x < fullN; x++) {
                long hx = 100L + x - halo;
                long hz = -50L + z - halo;
                var pt = EbTectonics.MeterPoint.fromHydroCell(hx, hz);
                var pr = tec.prior(12345L, prof, pt);
                fullGrid[z * fullN + x] = EbGeology.buildColumn(12345L, prof, pt, pr);
            }
        }

        SlopeWindowResult unified = EbGeomorphology.solveWindow(prof, fullGrid, 100L, -50L, coreN, coreN);

        // Verify per-class solid mass balance: sum_core(m_final - m_init) == sum_core(weathered) - netBoundaryOutMinusIn
        for (int k = 0; k < EbGeology.ROCK_CLASS_COUNT; k++) {
            double deltaStoredM3 = 0.0;
            for (int cz = 0; cz < coreN; cz++) {
                for (int cx = 0; cx < coreN; cx++) {
                    StratigraphicColumn initCol = fullGrid[(cz + halo) * fullN + (cx + halo)];
                    SlopeCellState endCell = unified.cellAt(cx, cz);
                    deltaStoredM3 += EbCoords.HYDRO_AREA_M2 * (endCell.solidMassM()[k] - initCol.copyInitialSolidMassM()[k]);
                }
            }
            double rhs = unified.totalWeatheredSolidM3()[k] - unified.netBoundaryOutMinusInSolidM3()[k];
            assertEquals(rhs, deltaStoredM3, 1.0e-8, "Solid mass conservation failed for rock class " + k);
        }

        // Solve four 6x6 sub-windows independently and verify bit-identical hs and regolithDepthM on every cell
        int subN = 6;
        int subFull = subN + 2 * halo;
        for (int qz = 0; qz < 2; qz++) {
            for (int qx = 0; qx < 2; qx++) {
                int offX = qx * subN;
                int offZ = qz * subN;
                StratigraphicColumn[] subExpanded = new StratigraphicColumn[subFull * subFull];
                for (int z = 0; z < subFull; z++) {
                    for (int x = 0; x < subFull; x++) {
                        subExpanded[z * subFull + x] = fullGrid[(offZ + z) * fullN + (offX + x)];
                    }
                }
                SlopeWindowResult quad = EbGeomorphology.solveWindow(prof, subExpanded, 100L + offX, -50L + offZ, subN, subN);
                for (int z = 0; z < subN; z++) {
                    for (int x = 0; x < subN; x++) {
                        SlopeCellState a = unified.cellAt(offX + x, offZ + z);
                        SlopeCellState b = quad.cellAt(x, z);
                        assertEquals(Double.doubleToRawLongBits(a.hs()), Double.doubleToRawLongBits(b.hs()));
                        assertEquals(Double.doubleToRawLongBits(a.regolithDepthM()), Double.doubleToRawLongBits(b.regolithDepthM()));
                    }
                }
            }
        }
    }

    private static double runFlatWeathering(EbProfile prof, int steps, double dt) {
        int halo = steps * EbGeomorphology.HALO_PER_STEP;
        int side = 1 + 2 * halo;
        StratigraphicColumn[] cols = new StratigraphicColumn[side * side];
        StratigraphicColumn c = uniformMaficColumn(200.0, 0.40, prof.regolithPorosity(), 0.0);
        Arrays.fill(cols, c);
        return EbGeomorphology.solveWindowCustomSteps(prof, cols, 0L, 0L, 1, 1, steps, dt).cellAt(0, 0).regolithDepthM();
    }

    @Test
    void soilsVanGenuchtenPeriodicRootKarstReservoirsOneHopAndDissolutionMatchSpecs() {
        EbProfile prof = EbProfile.strictB0();

        // 1. Carsel & Parrish van Genuchten AWC differences (soils/VALIDATION.md §1)
        assertEquals(0.018824746, EbSoilsAndKarst.THETA_AWC_DIFF[0], 1.0e-8);
        assertEquals(0.076174363, EbSoilsAndKarst.THETA_AWC_DIFF[1], 1.0e-8);
        assertEquals(0.119447192, EbSoilsAndKarst.THETA_AWC_DIFF[2], 1.0e-8);

        // Pure Loam (L) with Z = 1.0 m, g = 0.20 -> W ≈ 60.93949 mm (soils/VALIDATION.md §1)
        double wPureLoam = 1000.0 * 1.0 * (1.0 - 0.20) * EbSoilsAndKarst.THETA_AWC_DIFF[1];
        assertEquals(60.93949, wPureLoam, 1.0e-5);

        // 2. Single-pass periodic root initial storage matches 25-year spin-up fixed point
        double[] iIn = { 85, 70, 55, 40, 20, 10, 5, 12, 35, 65, 90, 95 };
        double[] et0 = { 15, 22, 45, 75, 110, 140, 155, 135, 85, 45, 20, 12 };
        double s0Analytic = EbSoilsAndKarst.solvePeriodicRootInitialStorage(iIn, et0, 80.0);
        double sSpin = 40.0;
        for (int yr = 0; yr < 25; yr++) {
            for (int m = 0; m < 12; m++) {
                sSpin = EbCoords.clamp(sSpin + iIn[m] - et0[m], 0.0, 80.0);
            }
        }
        assertEquals(sSpin, s0Analytic, 1.0e-11);

        // 3. Periodic linear reservoirs at constant 2 mm/day -> exact steady-state yield = 2 * d_m
        double[] const2MmDay = new double[12];
        for (int m = 0; m < 12; m++) const2MmDay[m] = 2.0 * EbCoords.MONTH_DAYS[m];
        double[] yFast = EbSoilsAndKarst.solvePeriodicLinearReservoir(const2MmDay, 5.0);
        double[] ySlow = EbSoilsAndKarst.solvePeriodicLinearReservoir(const2MmDay, 90.0);
        for (int m = 0; m < 12; m++) {
            assertEquals(const2MmDay[m], yFast[m], 1.0e-11);
            assertEquals(const2MmDay[m], ySlow[m], 1.0e-11);
        }

        // 4. Dreybrodt-Gabrovsek calcite dissolution benchmark (karst/VALIDATION.md §1):
        // Single active month with Da = (2 * 4e-7 * 512) / (Q * 1.0) = 0.4096 => Q = 0.001 m^3/s
        // If active for 1 month of 31 days: V = 0.001 * 31 * 86400 = 2678.4 m^3 (or over full year Q = 0.001 m^3/s -> V_yr = 31536 m^3):
        // Let's check full year constant Q = 0.001 m^3/s => V_m = 0.001 * 86400 * d_m => Da = 0.4096 in every month!
        // Delta_c = 0.75 * (1 - exp(-0.4096)) ≈ 0.2512239... Wait: if c_in = 0 (undersat = 1.0), Delta_c = 1 - exp(-0.4096) ≈ 0.33608424!
        double[] vYearQ1e3 = new double[12];
        for (int m = 0; m < 12; m++) vYearQ1e3[m] = 0.001 * EbCoords.DAY_SECONDS * EbCoords.MONTH_DAYS[m];
        double vPotZeroIn = EbSoilsAndKarst.computeAnnualCalciteDissolutionM3(
            vYearQ1e3, 512.0, 2.0, 4.0e-7, 1.0, 0.0
        );
        // Expected: (0.100087 * 31536 * (1 - exp(-0.4096))) / 2710 ≈ 0.391438 m^3/yr!
        assertEquals(0.391438, vPotZeroIn, 1.0e-5);
        // Zero-flow array must return 0.0 cleanly without NaN
        assertEquals(0.0, EbSoilsAndKarst.computeAnnualCalciteDissolutionM3(new double[12], 512.0, 2.0, 4.0e-7, 1.0, 0.25), 0.0);

        // 5. Two-cell karst one-hop transfer conservation: limestone donor (x=0, H=200, F=200, rank=1) -> receiver (x=1, H=150, F=150, rank=0)
        StratigraphicColumn carbCol = new StratigraphicColumn(
            BedrockType.FELSIC, 0.0, 250.0,
            new double[] { 0, 250, 250, 250, 250, 250, 250, 250, 250 },
            new BedrockType[] {
                BedrockType.LIMESTONE, BedrockType.LIMESTONE, BedrockType.LIMESTONE, BedrockType.LIMESTONE,
                BedrockType.LIMESTONE, BedrockType.LIMESTONE, BedrockType.LIMESTONE, BedrockType.LIMESTONE
            },
            200.0, 199.5, new double[] { 0, 0, 0, 0, 0.325, 0 }, 0.9
        );
        SlopeCellState donorSlope = new SlopeCellState(
            carbCol, 200.0, 200.0, 199.5, 0.5, new double[] { 0, 0, 0, 0, 0.325, 0 },
            BedrockType.LIMESTONE, 0.92, 199.5, 199.5, 0.9, 0.004, 0.92, true, 0, 0, 0, 1000.0, true, false, false, false
        );
        SlopeCellState recvSlope = new SlopeCellState(
            carbCol, 150.0, 150.0, 149.5, 0.5, new double[] { 0, 0, 0, 0, 0.325, 0 },
            BedrockType.LIMESTONE, 0.92, 149.5, 149.5, 0.0, 0.004, 0.92, true, 0, 0, 0, 1000.0, true, false, false, false
        );
        double[] tWarm = new double[12];
        double[] pWet = new double[12];
        double[] etMod = new double[12];
        Arrays.fill(tWarm, 15.0);
        Arrays.fill(pWet, 120.0);
        Arrays.fill(etMod, 40.0);
        FineClimateColumn clim = new FineClimateColumn(true, false, false, 0.4, tWarm, pWet, etMod);
        GlacierCellState glac = new GlacierCellState(
            false, false, 0, 0, 0, 0, pWet, new double[12], new double[12], new double[12], pWet, false, false
        );

        SoilKarstCellState[] pair = EbSoilsAndKarst.solveGrid(
            prof, 0L, 0L, 2, 1,
            new boolean[] { false, false },
            new boolean[] { false, false },
            new int[] { 0, 0 },
            new double[] { 200.0, 150.0 },
            new double[] { 200.0, 150.0 },
            new int[] { 1, 0 },
            new boolean[] { false, false },
            new SlopeCellState[] { donorSlope, recvSlope },
            new FineClimateColumn[] { clim, clim },
            new GlacierCellState[] { glac, glac }
        );
        assertTrue(pair[0].annualVReturnM3() == 0.0);
        assertTrue(pair[1].annualVReturnM3() > 0.0, "Receiver must collect donor's fast karst bypass");
        double donorExportSum = 0.0;
        for (int m = 0; m < 12; m++) {
            donorExportSum += pair[0].vOutM3()[m];
            assertEquals(pair[0].vOutM3()[m], pair[1].vReturnM3()[m], 1.0e-12);
        }
        assertEquals(donorExportSum, pair[1].annualVReturnM3(), 1.0e-11);
    }

    @Test
    void ecologyEquilibriumMaternThreeTreeChainAndChunkSeamInvarianceMatchSpec() {
        // 1. Constant T = 10 C -> G5 = 365 * 5 = 1825, G0 = 365 * 10 = 3650; cyclic dry streak Dec-Jan-Feb-Mar = 4
        boolean[] wrapDry = { true, true, true, false, false, false, false, false, false, false, false, true };
        assertEquals(4, EbEcology.computeCyclicStreak(wrapDry));

        double[] t10 = new double[12];
        double[] et50 = new double[12];
        Arrays.fill(t10, 10.0);
        Arrays.fill(et50, 50.0);
        EcologyCellState tempState = EbEcology.evaluateCell(false, false, 0.0, t10, et50, et50, 1.0);
        assertEquals(1825.0, tempState.gdd5(), 1.0e-12);
        assertEquals(3650.0, tempState.gdd0(), 1.0e-12);

        // Ideal tropical habitat: T = 24 C all year, ETA = ET0 = 100 mm, Z = 1.0 m -> S1 = 1, S2 = 0, S3 = 0, S4 = 1, S5 = 1
        // v1 = 0.28/0.02 = 14, v4 = 0.10/0.10 = 1, v5 = 0.60/0.30 = 2 => vSum = 17 => F = (14, 0, 0, 1, 2)/18, Ffree = 1/18
        double[] t24 = new double[12];
        double[] et100 = new double[12];
        Arrays.fill(t24, 24.0);
        Arrays.fill(et100, 100.0);
        EcologyCellState trop = EbEcology.evaluateCell(false, false, 0.0, t24, et100, et100, 1.0);
        assertEquals(14.0 / 18.0, trop.dryCoverF()[0], 1.0e-12);
        assertEquals(0.0, trop.dryCoverF()[1], 1.0e-12);
        assertEquals(0.0, trop.dryCoverF()[2], 1.0e-12);
        assertEquals(1.0 / 18.0, trop.dryCoverF()[3], 1.0e-12);
        assertEquals(2.0 / 18.0, trop.dryCoverF()[4], 1.0e-12);
        assertEquals(1.0 / 18.0, trop.dryFreeF(), 1.0e-12);

        // 2. Matérn II 3-tree chain benchmark (ecology/VALIDATION.md §1):
        // Candidates at (-2, 0), (0, 0), (+2, 0) with R = 2 and priorities 1 < 2 < 3.
        // Distance 2 <= 0.6 * (2 + 2) = 2.4 (25 * 4 = 100 <= 9 * 16 = 144), while distance 4 > 2.4 (25 * 16 = 400 > 144).
        // Under true one-stage Matérn II, (0, 0) loses to (-2, 0), AND (+2, 0) ALSO loses to raw candidate (0, 0)!
        // Only (-2, 0) survives! (Sequential greedy would wrongly keep both (-2, 0) and (+2, 0).)
        List<RawTreeCandidate> chain = List.of(
            new RawTreeCandidate(-2L, 0L, 1, 0, 2, 9, 1L, 0.0),
            new RawTreeCandidate(0L, 0L, 1, 0, 2, 9, 2L, 0.0),
            new RawTreeCandidate(2L, 0L, 1, 0, 2, 9, 3L, 0.0)
        );
        List<RawTreeCandidate> survivors = EbEcology.thinMaternII(chain, -10L, 10L, -10L, 10L);
        assertEquals(1, survivors.size(), "One-stage Matérn II must eliminate (+2,0) via raw candidate (0,0)");
        assertEquals(-2L, survivors.get(0).bx());

        // 3. Chunk-boundary seam invariance of P-E1: planning 2x2 chunks individually vs one 32x32 block box
        BlockColumnEligibility uniformForest = new BlockColumnEligibility() {
            private final double[] shares = { 0.0, 0.65, 0.15, 0.05, 0.10 };
            @Override public boolean canHostPlant(long bx, long bz) { return true; }
            @Override public boolean trunkFitsHeight(long bx, long bz, int h) { return true; }
            @Override public double[] visualDrySharesAt(long bx, long bz) { return shares; }
        };

        ChunkFloraPlan full32 = EbEcology.planFloraForRect(987654321L, -16L, -16L, 32, 32, uniformForest);
        Set<String> anchorsFrom32 = new HashSet<>();
        for (var t : full32.treesIntersectingC()) {
            if (t.bx() >= -16L && t.bx() < 16L && t.bz() >= -16L && t.bz() < 16L) {
                anchorsFrom32.add(t.bx() + "," + t.bz() + ":" + t.crownRadiusBlocks());
            }
        }

        Set<String> anchorsFrom4Chunks = new HashSet<>();
        for (int cz = -1; cz <= 0; cz++) {
            for (int cx = -1; cx <= 0; cx++) {
                ChunkFloraPlan sub = EbEcology.planFloraForRect(987654321L, cx * 16L, cz * 16L, 16, 16, uniformForest);
                for (var t : sub.treesIntersectingC()) {
                    if (t.bx() >= -16L && t.bx() < 16L && t.bz() >= -16L && t.bz() < 16L) {
                        anchorsFrom4Chunks.add(t.bx() + "," + t.bz() + ":" + t.crownRadiusBlocks());
                    }
                }
                // Low cover on every local column must also match full32 byte-for-byte!
                for (int lz = 0; lz < 16; lz++) {
                    for (int lx = 0; lx < 16; lx++) {
                        int gx = (cx + 1) * 16 + lx;
                        int gz = (cz + 1) * 16 + lz;
                        assertEquals(full32.lowCoverOnC()[gz * 32 + gx], sub.lowCoverOnC()[lz * 16 + lx]);
                    }
                }
            }
        }
        assertEquals(anchorsFrom32, anchorsFrom4Chunks);
        assertFalse(anchorsFrom32.isEmpty());
    }
}
