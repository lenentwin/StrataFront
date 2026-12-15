package dev.stratafront.eb;

import static org.junit.jupiter.api.Assertions.*;

import dev.stratafront.eb.core.EbCoords;
import dev.stratafront.eb.core.EbProfile;
import dev.stratafront.eb.science.EbClimate;
import dev.stratafront.eb.science.EbClimate.CoarseClimateWindow;
import dev.stratafront.eb.science.EbClimate.FineClimateColumn;
import dev.stratafront.eb.science.EbClimate.MoistureStepDiagnostic;
import dev.stratafront.eb.science.EbGlaciology;
import dev.stratafront.eb.science.EbGlaciology.GlacierWindowResult;
import dev.stratafront.eb.science.EbGlaciology.SnowYearBalance;
import dev.stratafront.eb.science.EbOceanography;
import dev.stratafront.eb.science.EbOceanography.MarineThermalState;
import dev.stratafront.eb.science.EbOceanography.OceanMaskWindow;
import dev.stratafront.eb.science.EbOceanography.WaveSectionResult;
import dev.stratafront.eb.science.EbTectonics;
import java.util.Arrays;
import org.junit.jupiter.api.Test;

/**
 * Verifies EB-S1 Oceanography (O1), Climate (C1), and Glaciology (G1) analytical benchmarks,
 * conservation laws, and window-halo tiling invariance.
 */
class EbOceanClimateGlaciologyTest {

    @Test
    void oceanBoundedBfsRespectsSixteenStepLimitZeroElevationBreakAndD4Faces() {
        int k = EbOceanography.FINE_MAX_STEPS_K; // 16
        int nx = 20;
        int nz = 3;
        int expW = nx + 2 * k;
        int expH = nz + 2 * k;
        double[] h0 = new double[expW * expH];
        Arrays.fill(h0, 25.0); // land everywhere by default

        // Place deep ocean source (-100 m) at core x = 1, z = 1 -> expanded (k + 1, k + 1),
        // followed by shallow (-10 m) corridor along core x = 2..19, z = 1
        int zRow = (k + 1) * expW;
        h0[zRow + k + 1] = -100.0;
        for (int cx = 2; cx < nx; cx++) {
            h0[zRow + k + cx] = -10.0;
        }
        // Diagonal-only depression at core (0, 2) touching ocean (1, 1) ONLY diagonally (all 4 D4 neighbors are +25 m land)
        h0[(k + 2) * expW + (k + 0)] = -15.0;

        OceanMaskWindow mask = EbOceanography.computeBoundedMask(h0, nx, nz, EbOceanography.FINE_DEEP_THRESHOLD_M, k);
        assertTrue(mask.oceanAt(1, 1));
        assertTrue(mask.oceanAt(17, 1), "16th D4 step from deep water must be OceanFine");
        assertFalse(mask.oceanAt(18, 1), "17th D4 step from deep water must NOT be OceanFine");
        assertFalse(mask.oceanAt(0, 2), "Diagonal-only submerged pocket must NOT connect to OceanFine");

        // Setting H0 == 0.0 at core x = 5 must break connectivity at x >= 5
        h0[zRow + k + 5] = 0.0;
        OceanMaskWindow broken = EbOceanography.computeBoundedMask(h0, nx, nz, EbOceanography.FINE_DEEP_THRESHOLD_M, k);
        assertTrue(broken.oceanAt(4, 1));
        assertFalse(broken.oceanAt(5, 1), "H0 == 0.0 must not conduct ocean mask");
        assertFalse(broken.oceanAt(6, 1));
    }

    @Test
    void marineHeatCapacityIceDeficitAndLinearWaveShoalingMatchOceanographySpec() {
        // Cw = 1025 * 3990 * 30 = 122,692,500; C_tot = 10,000,000 + 122,692,500 = 132,692,500
        assertEquals(132_692_500.0, EbOceanography.totalHeatCapacity(-100.0, 30.0), 0.0);

        double[] coldMonths = new double[12];
        Arrays.fill(coldMonths, -3.8);
        MarineThermalState state = EbOceanography.buildMarineThermalState(-100.0, 30.0, coldMonths);
        assertEquals(122_692_500.0, state.waterHeatCapacity(), 0.0);
        assertEquals(-1.8, state.sstClampedC()[0], 1.0e-12);
        // Deficit = 122,692,500 * (-1.8 - (-3.8)) = 245,385,000 J/m^2
        assertEquals(245_385_000.0, state.seaIceDeficitJ()[0], 1.0e-6);
        assertTrue(state.coldPotential()[0]);

        // Wave shoaling & breaking verification problem W: T = 8 s, H0 = 1.5 m at h = 200 m (deep water)
        double[] transect = { 200.0, 50.0, 15.0, 5.0, 2.0, 1.0 };
        WaveSectionResult[] wave = EbOceanography.solveWaveProfile(transect, 1.5, 8.0);
        assertEquals(6, wave.length);
        assertEquals(0.062879743, wave[0].wavenumberPerM(), 1.0e-7);
        assertEquals(6.245240, wave[0].groupSpeedMps(), 1.0e-5);
        assertEquals(17_661.783, wave[0].fluxInWPerM(), 1.0e-2);

        for (int i = 0; i < wave.length; i++) {
            assertEquals(wave[i].fluxInWPerM(), wave[i].fluxOutWPerM() + wave[i].fluxLossWPerM(), 1.0e-9);
            assertTrue(wave[i].heightOutM() <= 0.78 * transect[i] + 1.0e-12);
            if (i + 1 < wave.length) {
                assertEquals(wave[i].fluxOutWPerM(), wave[i + 1].fluxInWPerM(), 1.0e-12);
            }
        }
        assertTrue(wave[5].fluxLossWPerM() > 0.0, "Wave must break and dissipate energy in 1 m water");
    }

    @Test
    void climateThermalEquilibriumMoistureStepEt0AndWindowInvarianceMatchValidation() {
        // 1. Constant Q = 340 W/m^2: (1 - 0.30) * 340 - 210 + 3 * 14 = 238 - 210 + 42 = 70 => theta* = 70 / 5 = 14.0 C
        double[] qConst = new double[12];
        Arrays.fill(qConst, 340.0);
        double[] endpoints = new double[2];
        double[] thetaLand = EbClimate.solvePeriodicThermalYear(EbClimate.C_LAND, qConst, endpoints);
        for (int m = 0; m < 12; m++) {
            assertEquals(14.0, thetaLand[m], 1.0e-12);
        }
        assertEquals(endpoints[0], endpoints[1], 1.0e-12);

        // Seasonal energy balance closure on varying insolation
        double[] qSeasonal = { 120, 160, 230, 310, 380, 410, 400, 350, 270, 190, 135, 110 };
        double[] seaEnds = new double[2];
        double cSea = EbOceanography.totalHeatCapacity(-100.0, 30.0);
        double[] thetaSea = EbClimate.solvePeriodicThermalYear(cSea, qSeasonal, seaEnds);
        assertEquals(seaEnds[0], seaEnds[1], 1.0e-11);
        double integratedNetFluxJ = 0.0;
        for (int m = 0; m < 12; m++) {
            double netWm2 = (1.0 - 0.30) * qSeasonal[m] - (210.0 + 2.0 * thetaSea[m]) - 3.0 * (thetaSea[m] - 14.0);
            integratedNetFluxJ += netWm2 * EbCoords.MONTH_DAYS[m] * EbCoords.DAY_SECONDS;
        }
        assertEquals(0.0, integratedNetFluxJ / cSea, 1.0e-10);

        // Polar latitude +-75 deg daily insolation: finite and >= 0 on all 365 days
        double polarRad = 75.0 * StrictMath.PI / 180.0;
        for (int day = 1; day <= 365; day++) {
            double rN = EbClimate.dailyInsolationMjPerM2Day(polarRad, day);
            double rS = EbClimate.dailyInsolationMjPerM2Day(-polarRad, day);
            assertTrue(Double.isFinite(rN) && rN >= 0.0);
            assertTrue(Double.isFinite(rS) && rS >= 0.0);
        }

        // 2. Single moisture advection step benchmark (climate/VALIDATION.md §1):
        // Wu = 12, Ws = 10, f = 0.74, tau_p = 7 d, tau_x = 2 d, dt = 16384 / (0.5 * 86400) = 256 / 675 d
        double dtDays = 16_384.0 / (0.5 * 86_400.0);
        MoistureStepDiagnostic step = EbClimate.executeMoistureStep(12.0, 9.5, 10.0, 0.74, 7.0, 2.0, dtDays);
        assertEquals(2.0, step.orographicCondensationMm(), 1.0e-12);
        assertEquals(9.114604351, step.wNewMm(), 1.0e-8);
        assertEquals(6.663998558, step.precipRateMmPerDay(), 1.0e-8);
        assertEquals(0.0, step.stepBalanceResidualMm(), 1.0e-12);

        // 3. Hargreaves-Samani ET0 benchmark: T = 20 C, DTR = 9 (sqrt = 3), R = 40 MJ/m^2/d, 30 days -> 127.697472 mm
        assertEquals(127.697472, EbClimate.computeMonthlyEt0Mm(30, 20.0, 3.0, 40.0), 1.0e-9);

        // 4. Coarse window halo invariance: solving B1 = [-2..3]x[-2..3] vs B2 = [0..2]x[0..2] yields bit-identical downscaling
        EbTectonics tec = new EbTectonics();
        EbProfile prof = EbProfile.strictB0();
        CoarseClimateWindow winLarge = EbClimate.solveCoarseWindow(777L, prof, tec, -2L, -2L, 6, 6);
        CoarseClimateWindow winSmall = EbClimate.solveCoarseWindow(777L, prof, tec, 0L, 0L, 3, 3);
        FineClimateColumn fLarge = winLarge.downscaleToFine(777L, prof, 35L, 40L, 320.0, false);
        FineClimateColumn fSmall = winSmall.downscaleToFine(777L, prof, 35L, 40L, 320.0, false);
        assertArrayEquals(fLarge.t2mC(), fSmall.t2mC(), 0.0);
        assertArrayEquals(fLarge.precipMm(), fSmall.precipMm(), 0.0);
        assertArrayEquals(fLarge.et0Mm(), fSmall.et0Mm(), 0.0);
    }

    @Test
    void glaciologySnowFixedPointPolarSpinupSiaFaceAndMassConservationMatchSpec() {
        EbProfile prof = EbProfile.strictB0();

        // 1. Cold polar column: T = -15 C all year, P = 90 mm/month -> all snow (1080 mm/yr), 0 melt -> C = 1080 mm, S0 = 0
        double[] coldT = new double[12];
        double[] constP = new double[12];
        Arrays.fill(coldT, -15.0);
        Arrays.fill(constP, 90.0);
        SnowYearBalance polarSnow = EbGlaciology.solveRepeatingSnowYear(prof, coldT, constP);
        assertEquals(0.0, polarSnow.s0Jan1Mm(), 1.0e-12);
        assertEquals(1080.0, polarSnow.annualSurplusCMm(), 1.0e-12);
        for (int m = 0; m < 12; m++) {
            assertEquals(0.0, polarSnow.potIceMeltMm()[m], 0.0);
        }

        // Flat uniform 9x9 polar grid (core 1x1 + halo 4): H_init = 20 * 1080 / 900 = 24.0 m; after 4 years + 4 * 1.2 = 28.8 m
        double[] flatHs = new double[9 * 9];
        boolean[] noOcean = new boolean[9 * 9];
        FineClimateColumn[] polarCols = new FineClimateColumn[9 * 9];
        FineClimateColumn singlePolar = new FineClimateColumn(true, false, false, 1.0, coldT, constP, new double[12]);
        Arrays.fill(polarCols, singlePolar);

        GlacierWindowResult flatPolarRes = EbGlaciology.solveWindow(prof, flatHs, noOcean, polarCols, 1, 1);
        assertEquals(28.8, flatPolarRes.cellAt(0, 0).iceHeightM(), 1.0e-12);
        assertTrue(flatPolarRes.cellAt(0, 0).glacierMask());

        // 2. Isothermal SIA single-face benchmark (glaciology/VALIDATION.md §1):
        // H_i = H_j = 50 m, g_n = -0.05 (S_i = 1025.6 m, S_j = 1000.0 m over 512 m), gt = 0 => D_raw ≈ 5.1617363e-7 m^2/s, F ≈ +0.00158965348 m
        double transfer = EbGlaciology.computeCanonicalFaceTransferM(
            50.0, 50.0, false, false,
            1025.6, 1000.0,
            1025.6, 1025.6, 1000.0, 1000.0,
            null
        );
        assertEquals(0.001589653, transfer, 1.0e-8);

        // 3. Seasonal temperate-alpine snowpack periodicity without surplus: S_12 == S_0 and sum(Rain + Snowmelt) == sum(P)
        double[] alpineT = { -8.0, -6.0, -2.0, 1.0, 5.0, 9.0, 11.0, 10.0, 6.0, 1.0, -4.0, -7.0 };
        SnowYearBalance alp = EbGlaciology.solveRepeatingSnowYear(prof, alpineT, constP);
        assertEquals(0.0, alp.annualSurplusCMm(), 1.0e-12);
        assertTrue(alp.s0Jan1Mm() > 0.0);
        double waterOut = 0.0;
        for (int m = 0; m < 12; m++) {
            waterOut += alp.rainMm()[m] + alp.snowmeltMm()[m];
        }
        assertEquals(1080.0, waterOut, 1.0e-9);
    }
}
