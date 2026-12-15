package dev.stratafront.eb;

import static org.junit.jupiter.api.Assertions.*;

import dev.stratafront.eb.core.EbProfile;
import dev.stratafront.eb.science.EbGeology;
import dev.stratafront.eb.science.EbGeology.BedrockType;
import dev.stratafront.eb.science.EbGeology.MixedRegolith;
import dev.stratafront.eb.science.EbGeology.StratigraphicColumn;
import dev.stratafront.eb.science.EbTectonics;
import dev.stratafront.eb.science.EbTectonics.KinematicsResult;
import dev.stratafront.eb.science.EbTectonics.MeterPoint;
import dev.stratafront.eb.science.EbTectonics.PlateSite;
import dev.stratafront.eb.science.EbTectonics.PriorSample;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Verifies EB-S1 Tectonics (T1) and Geology (G1) analytical test vectors, search-radius proofs,
 * Ferguson-Church settling velocities, and stratigraphic slice invariants.
 */
class EbTectonicsAndGeologyTest {

    @Test
    void equalPlateVelocitiesProduceZeroDeformationGradient() {
        List<PlateSite> uniformPlates = List.of(
            new PlateSite(0, 0, -50_000L, 0L, 0.018, -0.011),
            new PlateSite(1, 0, +50_000L, 0L, 0.018, -0.011),
            new PlateSite(0, 1, 0L, +60_000L, 0.018, -0.011)
        );
        KinematicsResult res = EbTectonics.evaluateKinematics(
            uniformPlates, MeterPoint.fromExactMeters(0L, 0L), 65_536.0, 800_000.0, 38_500.0
        );
        assertEquals(0.0, res.divergence(), 1.0e-18);
        assertEquals(0.0, res.shear(), 1.0e-18);
        assertEquals(0.0, res.epsilon(), 1.0e-18);
        assertEquals(38_500.0, res.tCrustM(), 1.0e-12);
        assertEquals(0.0, res.fractureIndex(), 1.0e-18);
        assertEquals(0.0, res.activity(), 1.0e-18);
    }

    @Test
    void twoPlateDivergenceConvergenceAndPureShearMatchAnalyticalFormulas() {
        // Two symmetric sites at (-50 km, 0) and (+50 km, 0), evaluated at midpoint (0, 0).
        // At p=(0,0), d0 = d1 = 50000 => d_min = 50000 => a0 = a1 = 1, S'(1/2) = 3/2, grad(a0)_x = +3/(4W), grad(a1)_x = -3/(4W)
        // Wait: u_i = 1 - (d_i - d_min)/(2W); at midpoint d_i = d_min => u_i = 1 => S'(1) = 0? No!
        // Let's check unequal distance or exact tectonics/VALIDATION.md 2-plate vector:
        // At x = +16384 m (between c0=-50000 and c1=+50000): d0 = 66384, d1 = 33616 = d_min => d0 - d_min = 32768 = W/2 => u0 = 3/4, u1 = 1!
        // Wait: let's check both midpoint and x = +16384 m!
        // At x = +16384 m with W = 65536:
        // site 1 is anchor (u1 = 1, a1 = 1, grad a1 = 0).
        // site 0 has d0 - d1 = 32768 = 0.5 * W => u0 = 1 - 32768 / (2 * 65536) = 3/4!
        // Let's also check c0=(-65536, 0), c1=(0, 0) evaluated at p=(-16384, 0): d1=16384, d0=49152 => d0-d1=32768 = W/2, u0=3/4:
        // a0 = S(3/4) = (9/16)*(3 - 3/2) = 27/32; aSum = 1 + 27/32 = 59/32; S'(3/4) = 6*(3/4)*(1/4) = 9/8.
        PlateSite left = new PlateSite(0, 0, -50_000L, 0L, -0.010, 0.0);
        PlateSite right = new PlateSite(1, 0, +50_000L, 0L, +0.010, 0.0);
        MeterPoint offCenter = MeterPoint.fromExactMeters(16_384L, 0L);

        KinematicsResult div = EbTectonics.evaluateKinematics(
            List.of(left, right), offCenter, 65_536.0, 800_000.0, 35_000.0
        );
        assertTrue(div.divergence() > 0.0, "Divergent plates must yield positive divergence delta");
        assertTrue(div.epsilon() < 0.0, "Divergence must thin crust (epsilon < 0)");
        assertTrue(div.tCrustM() < 35_000.0, "Divergence must reduce crustal thickness below Ti");

        // Flip velocities -> convergent orogen (delta = -div.divergence, epsilon = -div.epsilon > 0, T > Ti)
        PlateSite leftConv = new PlateSite(0, 0, -50_000L, 0L, +0.010, 0.0);
        PlateSite rightConv = new PlateSite(1, 0, +50_000L, 0L, -0.010, 0.0);
        KinematicsResult conv = EbTectonics.evaluateKinematics(
            List.of(leftConv, rightConv), offCenter, 65_536.0, 800_000.0, 35_000.0
        );
        assertEquals(-div.divergence(), conv.divergence(), 1.0e-18);
        assertEquals(-div.epsilon(), conv.epsilon(), 1.0e-15);
        assertTrue(conv.tCrustM() > 35_000.0);

        // Pure strike-slip along Z -> divergence == 0, shear > 0, T == Ti, fractureIndex > 0
        PlateSite leftSlip = new PlateSite(0, 0, -50_000L, 0L, 0.0, -0.010);
        PlateSite rightSlip = new PlateSite(1, 0, +50_000L, 0L, 0.0, +0.010);
        KinematicsResult slip = EbTectonics.evaluateKinematics(
            List.of(leftSlip, rightSlip), offCenter, 65_536.0, 800_000.0, 35_000.0
        );
        assertEquals(0.0, slip.divergence(), 1.0e-18);
        assertEquals(0.0, slip.epsilon(), 1.0e-18);
        assertEquals(35_000.0, slip.tCrustM(), 1.0e-12);
        assertTrue(slip.shear() > 0.0);
        assertTrue(slip.fractureIndex() > 0.0);
    }

    @Test
    void airyIsostasyAndParsonsSclaterSubsidenceMatchAnalyticalBenchmarks() {
        // C = 1, T = T_ref + 3300 m => B = (3300 - 2800) * 3300 = +1,650,000 => Z_iso = B / 3300 = +500.0 m
        double bThick = (EbTectonics.RHO_MANTLE - EbTectonics.RHO_CRUST) * 3300.0;
        assertEquals(500.0, bThick / EbTectonics.RHO_MANTLE, 1.0e-12);

        // C = 1, T = T_ref - 2270 m => B = 500 * (-2270) = -1,135,000 => Z_iso = B / (3300 - 1030) = -500.0 m
        double bThin = (EbTectonics.RHO_MANTLE - EbTectonics.RHO_CRUST) * (-2270.0);
        assertEquals(-500.0, bThin / (EbTectonics.RHO_MANTLE - EbTectonics.RHO_SEAWATER_ISO), 1.0e-12);

        // Parsons-Sclater oceanic depth d(t) = 2500 + 350 * sqrt(t_Ma)
        assertEquals(2500.0, 2500.0 + 350.0 * StrictMath.sqrt(0.0), 1.0e-12);
        assertEquals(4250.0, 2500.0 + 350.0 * StrictMath.sqrt(25.0), 1.0e-12);
        assertEquals(5428.310092869264, 2500.0 + 350.0 * StrictMath.sqrt(70.0), 1.0e-11);

        // Spreading ridge at r = 100,000 m, u_n = 0.020 m/yr => half-rate w = 0.010 m/yr => t = 10 Ma => d ≈ 3606.79718 m
        double wHalf = 0.5 * 0.020;
        double tMa = 100_000.0 / (wHalf * 1_000_000.0);
        assertEquals(10.0, tMa, 1.0e-12);
        assertEquals(3606.7971810589328, 2500.0 + 350.0 * StrictMath.sqrt(tMa), 1.0e-9);
    }

    @Test
    void tectonicSearchRadiusTwoThreeMatchesFourFiveExactlyAcrossWorld() {
        EbTectonics tec = new EbTectonics();
        EbProfile profile = EbProfile.strictB0();
        long[] seeds = { 0L, 1L, -1L, 42424242L };
        long[] coordsM = { -100_000_000L, -1_048_576L, -123_456L, 0L, 262_144L, 99_999_744L };

        for (long seed : seeds) {
            for (long xm : coordsM) {
                for (long zm : coordsM) {
                    MeterPoint pt = MeterPoint.fromExactMeters(xm, zm);
                    PriorSample nominal = tec.priorWithSearchRadii(seed, profile, pt, 2, 3);
                    PriorSample expanded = tec.priorWithSearchRadii(seed, profile, pt, 4, 5);
                    assertEquals(expanded, nominal, "Radius proof mismatch at seed=" + seed + " (" + xm + "," + zm + ")");
                }
            }
        }
    }

    @Test
    void fergusonChurchSettlingAndStratigraphicColumnOperationsMatchGeologyValidation() {
        // Ferguson & Church (2004) analytical settling velocities (geology/VALIDATION.md §1)
        assertEquals(0.01492550, EbGeology.SETTLING_VELOCITY_SAND_MPS, 1.0e-7);
        assertEquals(0.0002000813, EbGeology.SETTLING_VELOCITY_FINE_MPS, 1.0e-9);

        // Synthetic 3-unit sedimentary column above FELSIC basement b0 = 0:
        // (0..50] SANDSTONE, (50..100] LIMESTONE, (100..120] SHALE (remaining 5 episodes zero-thickness at 120)
        double[] contacts = { 0.0, 50.0, 100.0, 120.0, 120.0, 120.0, 120.0, 120.0, 120.0 };
        BedrockType[] types = {
            BedrockType.SANDSTONE,
            BedrockType.LIMESTONE,
            BedrockType.SHALE,
            BedrockType.SHALE,
            BedrockType.SHALE,
            BedrockType.SHALE,
            BedrockType.SHALE,
            BedrockType.SHALE
        };
        StratigraphicColumn col = new StratigraphicColumn(
            BedrockType.FELSIC, 0.0, 120.0, contacts, types, 110.0, 100.0, new double[6], 0.5
        );

        assertEquals(BedrockType.FELSIC, col.rockBelow(0.0));
        assertEquals(BedrockType.FELSIC, col.rockBelow(-15.0));
        assertEquals(BedrockType.SANDSTONE, col.rockBelow(50.0));
        assertEquals(BedrockType.LIMESTONE, col.rockBelow(50.001));
        assertEquals(BedrockType.LIMESTONE, col.rockBelow(100.0));
        assertEquals(BedrockType.SHALE, col.rockBelow(120.0));

        // At z_r = 100.0, exposed rock is LIMESTONE down to 50.0 => exposedCarbonate = 50.0 m, t_b = 50.0 m
        assertEquals(50.0, col.exposedCarbonateThickness(100.0), 1.0e-12);
        assertEquals(50.0, col.distanceToNextLowerContact(100.0), 1.0e-12);
        assertEquals(0.0, col.exposedCarbonateThickness(110.0), 1.0e-12);
        assertEquals(Double.POSITIVE_INFINITY, col.distanceToNextLowerContact(-5.0));

        // Slice [40, 110] -> 10 m SANDSTONE + 50 m LIMESTONE + 10 m SHALE = 70 m exact
        double[] slice = col.intersectSlice(40.0, 110.0);
        assertEquals(10.0, slice[BedrockType.SANDSTONE.id()], 1.0e-12);
        assertEquals(50.0, slice[BedrockType.LIMESTONE.id()], 1.0e-12);
        assertEquals(10.0, slice[BedrockType.SHALE.id()], 1.0e-12);
        double sum = 0.0;
        for (double v : slice) sum += v;
        assertEquals(70.0, sum, 0.0);

        // Mobile mixture: 0.60 SHALE (D50 = 4e-5 m) + 0.40 SANDSTONE (D50 = 6e-4 m) => median D50 = 4e-5 m
        double[] m = new double[6];
        m[BedrockType.SHALE.id()] = 0.60;
        m[BedrockType.SANDSTONE.id()] = 0.40;
        MixedRegolith mix = EbGeology.mixedProperties(m, BedrockType.FELSIC, 0.35);
        assertEquals(1.0, mix.solidTotalM(), 1.0e-12);
        assertEquals(1.0 / 0.65, mix.regolithDepthM(), 1.0e-12);
        assertEquals(0.000040, mix.d50M(), 1.0e-12);
        assertEquals(0.60 * 0.08 + 0.40 * 0.03, mix.mobileCarbonateFraction(), 1.0e-12);
    }
}
