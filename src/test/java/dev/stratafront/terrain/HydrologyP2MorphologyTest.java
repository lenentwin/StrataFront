package dev.stratafront.terrain;

import static org.junit.jupiter.api.Assertions.*;

import java.lang.reflect.Field;
import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.Test;

final class HydrologyP2MorphologyTest {
    private static final long SEED = 7005345960790148200L;

    @Test
    void v3ReachWaveUsesContinuousSineEnvelopeWithSoundTaylorBound() throws Exception {
        TerrainSettings v3 = TerrainSettings.defaults()
            .withAlgorithmVersion(TerrainSettings.V3_ALGORITHM_VERSION)
            .withOption(WorldOption.RIVER_REWORK, 1);
        Island island = new Island(SEED, 0, 0, v3, TerrainEngine.DEFAULT_BOUNDS);
        RiverReach reach = new RiverReach(2000, 2000, 2400, 2000, 400, 0, 400, 0, 12, 14, false, island, v3, 2.0, 80, 99L, 63, 55, 6, 1.0, Double.POSITIVE_INFINITY);
        assertEquals(reach.x(0.0), 2000.0, 1e-6);
        assertEquals(reach.z(0.0), 2000.0, 1e-6);
        assertEquals(reach.x(1.0), 2400.0, 1e-6);
        assertEquals(reach.z(1.0), 2000.0, 1e-6);

        // Verify continuous non-zero meander slope at reach start (no 16*t^2*(1-t)^2 pinch).
        double vel0 = reach.waveVelocityValue(0.0);
        assertTrue(Math.abs(vel0) > 1e-4, "v3 sine meander envelope must not pinch slope to 0 at node endpoints, got " + vel0);

        // Verify Taylor chord slack strictly bounds actual curve deviation from polyline chords.
        Field slackF = RiverReach.class.getDeclaredField("maxChordSlack");
        Field pxF = RiverReach.class.getDeclaredField("polylineX");
        Field pzF = RiverReach.class.getDeclaredField("polylineZ");
        Field csF = RiverReach.class.getDeclaredField("curveSamples");
        slackF.setAccessible(true); pxF.setAccessible(true); pzF.setAccessible(true); csF.setAccessible(true);
        double slack = slackF.getDouble(reach);
        double[] px = (double[]) pxF.get(reach);
        double[] pz = (double[]) pzF.get(reach);
        int n = csF.getInt(reach);
        for (int i = 0; i < n; i++) {
            for (int k = 1; k < 8; k++) {
                double u = k / 8.0;
                double t = (i + u) / n;
                double cx = TerrainNoise.lerp(px[i], px[i + 1], u);
                double cz = TerrainNoise.lerp(pz[i], pz[i + 1], u);
                double dev = Math.hypot(reach.x(t) - cx, reach.z(t) - cz);
                assertTrue(dev <= slack, "Curve deviation " + dev + " exceeded Taylor slack " + slack);
            }
        }
    }

    @Test
    void v3ChutesAreStrictlyCutOnlyWithVariableTreadWidth() {
        TerrainSettings v3 = TerrainSettings.defaults()
            .withAlgorithmVersion(TerrainSettings.V3_ALGORITHM_VERSION)
            .withOption(WorldOption.ISLAND_PROFILE, 5)
            .withOption(WorldOption.RIVER_REWORK, 1)
            .withOption(WorldOption.WATER_WIND_TRACES, 1);
        Island island = new Island(SEED, 0, 0, v3, TerrainEngine.DEFAULT_BOUNDS);
        Drainage drainage = new Drainage(island, v3);
        assertFalse(drainage.chutes().isEmpty(), "Expected v3 chutes on primary seed");

        Set<Double> treads = new HashSet<>();
        for (RiverChute chute : drainage.chutes()) {
            treads.add(Math.round(chute.treadHalfWidth() * 100.0) / 100.0);
            double mx = chute.midX();
            double mz = chute.midZ();
            double water = chute.sampleWater(0.5);
            double lowShaped = water + 2.0; // below yOld: legacy would raise by +1.98!
            double out = chute.shapeHeight(mx, mz, lowShaped, water);
            assertTrue(out <= lowShaped + 1e-9,
                "RiverChute must never pile artificial embankment fill above terrain: " + out + " > " + lowShaped);
        }
        assertTrue(treads.size() >= 2, "v3 chutes must vary tread width instead of uniform 2.25: " + treads);
    }

    @Test
    void v3RiverDeltasUseUniqueMouthSeedsAndShelfScaledLengths() throws Exception {
        TerrainSettings v3 = TerrainSettings.defaults()
            .withAlgorithmVersion(TerrainSettings.V3_ALGORITHM_VERSION)
            .withOption(WorldOption.ISLAND_PROFILE, 5)
            .withOption(WorldOption.RIVER_REWORK, 1)
            .withOption(WorldOption.WATER_WIND_TRACES, 1);
        Field segF = Drainage.class.getDeclaredField("indexedSegments");
        segF.setAccessible(true);
        Set<Long> deltaSeeds = new HashSet<>();
        int deltaCount = 0;
        for (long s : new long[]{SEED, -7282931717569368816L, 42L}) {
            Island isl = new Island(s, 0, 0, v3, TerrainEngine.DEFAULT_BOUNDS);
            Drainage d = new Drainage(isl, v3);
            for (RiverReach r : (RiverReach[]) segF.get(d)) {
                if (r.delta != null) {
                    deltaCount++;
                    assertNotEquals(isl.seed + 1597L, r.delta.seed(),
                        "v3 delta must use unique per-mouth seed instead of island.seed+1597L");
                    assertTrue(deltaSeeds.add(r.delta.seed()), "Duplicate delta seed found across mouths");
                }
            }
        }
        assertTrue(deltaCount >= 1, "Expected at least one v3 coastal delta across 3 seeds");
    }
}
