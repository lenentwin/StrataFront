package dev.stratafront.eb;

import static org.junit.jupiter.api.Assertions.*;

import dev.stratafront.eb.core.EbCanonicalRecord;
import dev.stratafront.eb.core.EbCoords;
import dev.stratafront.eb.core.EbCoords.MacroOwner;
import dev.stratafront.eb.core.EbPhilox;
import dev.stratafront.eb.core.EbProfile;
import dev.stratafront.eb.core.EbProfile.HydrologyMode;
import dev.stratafront.eb.core.EbProfile.ProjectionMode;
import dev.stratafront.eb.runtime.EbProjector;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

/**
 * Verifies all EB-S1 core mathematical contracts (Philox4x32-10 KATs, signed 64-bit coordinates,
 * EBS1 canonical binary format & SHA-256 digests, 9-probe Voronoi macro-owner resolution,
 * and Architecture §6.1 nonlinear vertical compression).
 */
class EbCoreContractTest {

    @Test
    void philox4x32_10MatchesRandom123KatAndArchitectureAnchorVector() {
        // Random123 KAT: C = (0, 0, 0, 0), K = (0, 0) -> 6627e8d5, e169c58d, bc57ac4c, 9b00dbd8
        int[] zeroKat = EbPhilox.rawPhilox4x32_10(0, 0, 0, 0, 0, 0);
        assertEquals(0x6627e8d5, zeroKat[0]);
        assertEquals(0xe169c58d, zeroKat[1]);
        assertEquals(0xbc57ac4c, zeroKat[2]);
        assertEquals(0x9b00dbd8, zeroKat[3]);

        // Architecture §2.1 KAT: worldSeed64 = 1L << 48, stream = 1, epoch = 0, field = 0, event = 0, ix = iz = 0
        // P = 1L << 48 => K = worldSeed64 ^ P = 0 => j0 = -3, j1 = +13 => anchor (61, 77)
        long seed = 1L << 48;
        MacroOwner anchor = EbCoords.macroAnchor(seed, 0L, 0L);
        assertEquals(0L, anchor.kx());
        assertEquals(0L, anchor.kz());
        assertEquals(61L, anchor.sx());
        assertEquals(77L, anchor.sz());
    }

    @Test
    void philoxSignedCounterWordsAndBoundsValidation() {
        assertArrayEquals(new int[] { 0xFFFFFFFF, 0xFFFFFFFF, 0, 0 }, EbPhilox.counterWords(-1L, 0L));
        assertArrayEquals(new int[] { 0, 0xFFFFFFFF, 1, 0 }, EbPhilox.counterWords(-4294967296L, 1L));

        // Open uniform strictly inside (0, 1) even at extremal 32-bit words
        double uMin = EbPhilox.wordToOpenUniform(0);
        double uMax = EbPhilox.wordToOpenUniform(0xFFFFFFFF);
        assertTrue(uMin > 0.0 && uMin < 1.0);
        assertTrue(uMax > 0.0 && uMax < 1.0);
        assertEquals(0.5 / 4294967296.0, uMin, 0.0);
        assertEquals(4294967295.5 / 4294967296.0, uMax, 0.0);

        // Out-of-range key fields must throw explicitly rather than colliding silently
        assertThrows(IllegalArgumentException.class, () -> EbPhilox.packKeyOffset(-1, 0, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> EbPhilox.packKeyOffset(65536, 0, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> EbPhilox.packKeyOffset(1, 256, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> EbPhilox.packKeyOffset(1, 0, 65536, 0));
        assertThrows(IllegalArgumentException.class, () -> EbPhilox.packKeyOffset(1, 0, 0, 16_777_216));
    }

    @Test
    void coordinateTableAndDomainLimitMatchArchitectureSection2_2() {
        // Table from Architecture §2.2: b -> (chunk, localInChunk, hydro, localInHydro, macro, xMeters)
        long[][] expected = {
            { -4097, -257, 15, -129, 31, -2 },
            { -4096, -256,  0, -128,  0, -1 },
            {   -33,   -3, 15,   -2, 31, -1 },
            {    -1,   -1, 15,   -1, 31, -1 },
            {     0,    0,  0,    0,  0,  0 },
            {    31,    1, 15,    0, 31,  0 },
            {    32,    2,  0,    1,  0,  0 },
            {  4096,  256,  0,  128,  0,  1 }
        };
        double[] expectedMeters = { -65544.0, -65528.0, -520.0, -8.0, 8.0, 504.0, 520.0, 65544.0 };

        for (int i = 0; i < expected.length; i++) {
            long b = expected[i][0];
            assertEquals(expected[i][1], EbCoords.blockToChunk(b), "chunk for b=" + b);
            assertEquals(expected[i][2], EbCoords.blockLocalInChunk(b), "chunkLocal for b=" + b);
            assertEquals(expected[i][3], EbCoords.blockToHydro(b), "hydro for b=" + b);
            assertEquals(expected[i][4], EbCoords.blockLocalInHydro(b), "hydroLocal for b=" + b);
            assertEquals(expected[i][5], EbCoords.blockToMacro(b), "macro for b=" + b);
            assertEquals(expectedMeters[i], EbCoords.blockCenterMeters(b), 0.0, "meters for b=" + b);
        }

        // |b| < 2^45 accepted, |b| >= 2^45 rejected
        assertDoesNotThrow(() -> EbCoords.validateBlockCoord((1L << 45) - 1L));
        assertDoesNotThrow(() -> EbCoords.validateBlockCoord(-((1L << 45) - 1L)));
        assertThrows(IllegalArgumentException.class, () -> EbCoords.validateBlockCoord(1L << 45));
        assertThrows(IllegalArgumentException.class, () -> EbCoords.validateBlockCoord(-(1L << 45)));
    }

    @Test
    void canonicalEbs1SerializationSortsKeysNormalizesMinusZeroAndRejectsNaN() {
        EbCanonicalRecord recA = EbCanonicalRecord.builder()
            .putFloat64("zeta", -0.0d)
            .putInt64("alpha", -42L)
            .putBool("beta", true)
            .putString("gamma", "EB-S1.0")
            .build();

        EbCanonicalRecord recB = EbCanonicalRecord.builder()
            .putString("gamma", "EB-S1.0")
            .putBool("beta", true)
            .putInt64("alpha", -42L)
            .putFloat64("zeta", +0.0d)
            .build();

        byte[] bytesA = recA.toBytes();
        byte[] bytesB = recB.toBytes();
        assertEquals("EBS1", new String(bytesA, 0, 4, StandardCharsets.US_ASCII));
        assertArrayEquals(bytesA, bytesB);
        assertEquals(-1, EbCanonicalRecord.firstDifferingByte(bytesA, bytesB));
        assertEquals(recA.sha256Hex(), recB.sha256Hex());

        assertThrows(IllegalStateException.class, () -> EbCanonicalRecord.builder().putFloat64("bad", Double.NaN));
        assertThrows(IllegalStateException.class, () -> EbCanonicalRecord.builder().putFloat64("inf", Double.POSITIVE_INFINITY));
    }

    @Test
    void profileRulesDigestExcludesProjectionModeAndEnforcesStabilityBounds() {
        EbProfile strict = EbProfile.nominal(HydrologyMode.B0, ProjectionMode.STRICT_B0, true);
        EbProfile carto = EbProfile.nominal(HydrologyMode.B0, ProjectionMode.CARTOGRAPHIC_B0, true);
        EbProfile noResidual = EbProfile.nominal(HydrologyMode.B0, ProjectionMode.STRICT_B0, false);

        // Changing display/projection mode MUST NOT change physical rulesDigest (Architecture §4.2 & Validation §6.2.5)
        assertEquals(strict.rulesDigestHex(), carto.rulesDigestHex());
        assertNotEquals(strict.rulesDigestHex(), noResidual.rulesDigestHex());

        // Tectonic W > 98304 m must be rejected before world evaluation
        assertThrows(IllegalArgumentException.class, () -> strict.withDeformationHalfWidthM(98_305.0));
        assertDoesNotThrow(() -> strict.withDeformationHalfWidthM(98_304.0));

        // Vertical bounds guard Ymin + 8 < S < Ymax - 32
        assertDoesNotThrow(() -> EbProfile.validateProjectionBounds(-64, 320, 63));
        assertThrows(IllegalArgumentException.class, () -> EbProfile.validateProjectionBounds(-64, 95, 63));
        assertThrows(IllegalArgumentException.class, () -> EbProfile.validateProjectionBounds(55, 320, 63));
    }

    @Test
    void nineProbeVoronoiMacroOwnerMatchesRadiusThreeExhaustiveSearch() {
        long[] seeds = { 0L, 1L, -1L, Long.MIN_VALUE, Long.MAX_VALUE, 1L << 48 };
        for (long seed : seeds) {
            for (long hx = -300; hx <= 300; hx += 19) {
                for (long hz = -300; hz <= 300; hz += 17) {
                    MacroOwner fast9 = EbCoords.ownerOfHydroCell(seed, hx, hz);
                    MacroOwner ref49 = EbCoords.ownerOfHydroCellWithRadius(seed, hx, hz, 3);
                    assertEquals(ref49, fast9, "Mismatch at seed=" + seed + " hx=" + hx + " hz=" + hz);

                    // Verify theoretical distance bound <= 80^2 + 80^2 = 12800 => inside S ± 113
                    long dx = hx - fast9.sx();
                    long dz = hz - fast9.sz();
                    assertTrue(dx * dx + dz * dz <= EbCoords.OWNER_MAX_DIST2);
                    assertTrue(Math.abs(dx) <= EbCoords.OWNER_MAX_HALF_SPAN);
                    assertTrue(Math.abs(dz) <= EbCoords.OWNER_MAX_HALF_SPAN);
                }
            }
        }
    }

    @Test
    void nonlinearVerticalCompressionMatchesArchitectureVectorsAndMonotonicity() {
        // Architecture §6.1 analytical vectors for Ymin = -64, Ymax = 320, S = 63:
        // A+ = 320 - 32 - 63 = 225, A- = 63 - (-64) - 8 = 119
        int yMin = -64;
        int yMax = 320;
        int sea = 63;

        assertEquals(63, EbProjector.projectElevationToBlockY(0.0, yMin, yMax, sea));
        assertEquals(64, EbProjector.projectElevationToBlockY(16.0, yMin, yMax, sea));
        assertEquals(62, EbProjector.projectElevationToBlockY(-16.0, yMin, yMax, sea));
        assertEquals(113, EbProjector.projectElevationToBlockY(1024.0, yMin, yMax, sea));
        assertEquals(21, EbProjector.projectElevationToBlockY(-1024.0, yMin, yMax, sea));

        // Monotonicity and headroom safety across [-12000 m .. +12000 m] on StrataFront standard height (-64..1728)
        int prevY = Integer.MIN_VALUE;
        for (int hm = -12_000; hm <= 12_000; hm += 8) {
            int by = EbProjector.projectElevationToBlockY(hm, -64, 1728, 63);
            assertTrue(by >= -64 + 8, "Violated lower bedrock headroom at h=" + hm + " -> " + by);
            assertTrue(by <= 1728 - 32, "Violated upper crown headroom at h=" + hm + " -> " + by);
            assertTrue(by >= prevY, "Non-monotone vertical projection at h=" + hm);
            prevY = by;
        }
    }
}
