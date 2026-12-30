package dev.stratafront.terrain;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class RiverTerraceAndBendTest {
    private static final long CONTROL_SEED = -7282931717569368816L;
    private static final long[] TEST_SEEDS = {42L, CONTROL_SEED, 20261215L};
    private static final int R2_X = -280;
    private static final int R2_Z = -2320;

    private static TerrainSettings overworldSettings() throws Exception {
        try (var stream = RiverTerraceAndBendTest.class.getResourceAsStream(
                "/data/stratafront_wgo/worldgen/world_preset/overworld.json")) {
            assertNotNull(stream, "Packaged overworld.json preset must exist");
            JsonObject preset = JsonParser.parseReader(new InputStreamReader(stream, StandardCharsets.UTF_8))
                .getAsJsonObject();
            JsonObject raw = preset.getAsJsonObject("dimensions")
                .getAsJsonObject("minecraft:overworld")
                .getAsJsonObject("generator")
                .getAsJsonObject("biome_source")
                .getAsJsonObject("settings");
            return TerrainSettings.CODEC.parse(JsonOps.INSTANCE, raw).getOrThrow();
        }
    }

    private static int toBlockX(double sampleX, double scale) {
        return (int) Math.round((sampleX - TerrainEngine.ORIGIN_X) * scale);
    }

    private static int toBlockZ(double sampleZ, double scale) {
        return (int) Math.round((sampleZ - TerrainEngine.ORIGIN_Z) * scale);
    }

    private static double toSampleX(int blockX, double scale) {
        return blockX / scale + TerrainEngine.ORIGIN_X;
    }

    private static double toSampleZ(int blockZ, double scale) {
        return blockZ / scale + TerrainEngine.ORIGIN_Z;
    }

    private static boolean isKarstSpireBiome(BiomeKind biome) {
        return biome == BiomeKind.TSINGY_SPIRES || biome == BiomeKind.BRYCE_HOODOOS || biome == BiomeKind.DESERT_OASIS;
    }

    @Test
    void disabledFlagSkipsSurveyAndKeepsControlSeedBitIdentical() throws Exception {
        TerrainSettings presetOn = overworldSettings();
        assertTrue(presetOn.waterWindTracesEnabled());
        TerrainSettings v2Default = presetOn.withOption(WorldOption.WATER_WIND_TRACES, 0);
        TerrainSettings v2ExplicitOff = presetOn.withExplicitToggle(WorldOption.WATER_WIND_TRACES, false);
        TerrainSettings v1 = v2Default.withAlgorithmVersion(TerrainSettings.V1_ALGORITHM_VERSION);
        TerrainSettings v0 = v2Default.withAlgorithmVersion(TerrainSettings.LEGACY_ALGORITHM_VERSION);

        assertFalse(TerrainSettings.defaults().waterWindTracesEnabled());
        assertFalse(v2Default.waterWindTracesEnabled());
        assertFalse(v2ExplicitOff.waterWindTracesEnabled());

        for (TerrainSettings s : new TerrainSettings[]{v2Default, v2ExplicitOff, v1, v0}) {
            Island island = new Island(CONTROL_SEED, 0, 0, s);
            Drainage drainage = new Drainage(island, s);
            assertTrue(drainage.chutes().isEmpty(), "chutes must be empty when water_wind_traces=0");
            assertEquals(RiverChute.SurveyStats.EMPTY, drainage.chuteStats());
            assertEquals(0.0, drainage.terraceGravelAt(
                toSampleX(R2_X, s.effectiveScale()), toSampleZ(R2_Z, s.effectiveScale())));
        }

        // Verify bit-identical columns across R2 and broad home-island grid (R1/R2/R3 control regions).
        TerrainEngine baseEngine = new TerrainEngine(CONTROL_SEED, v2Default);
        TerrainEngine explicitOffEngine = new TerrainEngine(CONTROL_SEED, v2ExplicitOff);

        for (int dz = -80; dz <= 80; dz += 4) {
            for (int dx = -80; dx <= 80; dx += 4) {
                TerrainEngine.Column a = baseEngine.sample(R2_X + dx, R2_Z + dz);
                TerrainEngine.Column b = explicitOffEngine.sample(R2_X + dx, R2_Z + dz);
                assertEquals(a, b, "water_wind_traces=0 must remain bit-identical around R2");
            }
        }
        for (int z = -3200; z <= 3200; z += 128) {
            for (int x = -3200; x <= 3200; x += 128) {
                assertEquals(baseEngine.sample(x, z), explicitOffEngine.sample(x, z),
                    "water_wind_traces=0 must remain bit-identical across control seed");
            }
        }
    }

    @Test
    void surveyFindsAcceptedTwoPathBendsAndTracksRejectionsAcrossSeeds() throws Exception {
        TerrainSettings enabled = overworldSettings().withOption(WorldOption.WATER_WIND_TRACES, 1);
        double scale = enabled.effectiveScale();

        int totalCandidates = 0;
        int totalAccepted = 0;
        int totalRejectedFlat = 0;
        int totalRejectedSteep = 0;
        int totalRejectedShortOrSmall = 0;
        double totalRiverKm = 0.0;

        for (long seed : TEST_SEEDS) {
            for (int cz = 0; cz <= 1; cz++) {
                Island island = new Island(seed, 0, cz, enabled);
                Drainage drainage = new Drainage(island, enabled);
                RiverChute.SurveyStats stats = drainage.chuteStats();
                List<RiverChute> chutes = drainage.chutes();

                assertEquals(chutes.size(), stats.accepted());
                assertTrue(stats.candidates() > 0);
                assertTrue(stats.surveyedRiverKm() > 0.0);
                assertTrue(stats.accepted() + stats.totalRejected() <= stats.candidates());

                // Determinism check on cell (0, 0).
                if (cz == 0) {
                    Drainage repeat = new Drainage(island, enabled);
                    assertEquals(chutes, repeat.chutes(), "RiverChute survey must be strictly deterministic");
                    assertEquals(stats, repeat.chuteStats(), "SurveyStats must be strictly deterministic");
                }

                // Spacing & metadata invariants on every accepted chute.
                for (int i = 0; i < chutes.size(); i++) {
                    RiverChute a = chutes.get(i);
                    assertTrue(a.side() == -1 || a.side() == 1);
                    assertTrue(a.riverLengthBlocks() >= 160.0 && a.riverLengthBlocks() <= 480.0,
                        "riverLengthBlocks must lie in [160, 480], got " + a.riverLengthBlocks());
                    assertTrue(a.pocketCount() == 2 || a.pocketCount() == 3,
                        "Expected 2 or 3 discontinuous gravel pockets, got " + a.pocketCount());
                    assertTrue(a.geologicalContact() >= 0.0 && a.geologicalContact() <= 1.0);
                    double midDelta = a.sampleYold(0.5) - a.sampleWater(0.5);
                    assertTrue(midDelta >= 4.0 - 1e-6 && midDelta <= 10.0 + 1e-6,
                        "Bench elevation must sit +4..10 blocks above water, got " + midDelta);
                    assertEquals(a.arcX()[0], a.entryX());
                    assertEquals(a.arcZ()[0], a.entryZ());
                    assertEquals(a.arcX()[a.stationCount() - 1], a.exitX());
                    assertEquals(a.arcZ()[a.stationCount() - 1], a.exitZ());

                    for (int j = 0; j < i; j++) {
                        RiverChute b = chutes.get(j);
                        double spacing = Math.hypot(a.midX() - b.midX(), a.midZ() - b.midZ()) * scale;
                        assertTrue(spacing >= 420.0 - 1e-6,
                            "Accepted chutes must be spaced >= 420 blocks apart, got " + spacing);
                    }
                }

                totalCandidates += stats.candidates();
                totalAccepted += stats.accepted();
                totalRejectedFlat += stats.rejectedFlat();
                totalRejectedSteep += stats.rejectedSteep();
                totalRejectedShortOrSmall += stats.rejectedShortOrSmall();
                totalRiverKm += stats.surveyedRiverKm();
            }
        }

        assertTrue(totalRiverKm > 100.0, "Expected substantial surveyed river network km, got " + totalRiverKm);
        assertTrue(totalCandidates > 100, "Expected many surveyed candidate reaches");
        assertTrue(totalAccepted >= 2,
            "Expected real accepted two-path bends across test seeds/cells, got " + totalAccepted);
        assertTrue(totalRejectedFlat > 0, "Expected non-zero flat-floodplain rejections across test seeds");
        assertTrue(totalRejectedSteep > 0, "Expected non-zero steep-terrain rejections across test seeds");
        assertTrue(totalRejectedShortOrSmall > 0, "Expected non-zero short/small reach rejections");
    }

    @Test
    void acceptedBendsPreserveRiverWaterCapDeltaAndStayWalkableWithDiscontinuousGravel() throws Exception {
        // Use single-cell RC1 profile (0) so standalone new Island(seed, 0, cz, ...) matches traceEngine's 15360 catchment,
        // and explicitly toggle WATER_WIND_TRACES 0 vs 1.
        TerrainSettings base = overworldSettings()
            .withOption(WorldOption.ISLAND_PROFILE, 0)
            .withOption(WorldOption.STRATA_THICKNESS, 38.0)
            .withOption(WorldOption.WATER_WIND_TRACES, 0);
        TerrainSettings enabled = base.withOption(WorldOption.WATER_WIND_TRACES, 1);
        double scale = enabled.effectiveScale();

        int verifiedBends = 0;
        int verifiedFullEngineWalks = 0;

        for (long seed : TEST_SEEDS) {
            TerrainEngine baseEngine = new TerrainEngine(seed, base);
            TerrainEngine traceEngine = new TerrainEngine(seed, enabled);

            for (int cz = 0; cz <= 1; cz++) {
                Island island = new Island(seed, 0, cz, enabled);
                Drainage drainage = new Drainage(island, enabled);

                for (RiverChute chute : drainage.chutes()) {
                    verifiedBends++;

                    // 1 & 2: Sweep a dense cross-sectional ribbon (+/-64 blocks across both the modern river
                    //        and the dry terrace tread/apron) along the full bend to verify untouched river
                    //        water/depth and strict <= 2 block dry height delta.
                    int riverColumnsSeen = 0;
                    int ribbonSteps = 60;
                    for (int s = 0; s <= ribbonSteps; s++) {
                        double u = (double) s / ribbonSteps;
                        double u0 = Math.max(0.0, u - 0.01);
                        double u1 = Math.min(1.0, u + 0.01);
                        double sx = chute.sampleX(u);
                        double sz = chute.sampleZ(u);
                        double tx = chute.sampleX(u1) - chute.sampleX(u0);
                        double tz = chute.sampleZ(u1) - chute.sampleZ(u0);
                        double tLen = Math.max(1e-6, Math.hypot(tx, tz));
                        double nx = -tz / tLen;
                        double nz = tx / tLen;

                        for (int lat = -64; lat <= 64; lat += 4) {
                            int bx = toBlockX(sx + nx * (lat / scale), scale);
                            int bz = toBlockZ(sz + nz * (lat / scale), scale);
                            TerrainEngine.Column c0 = baseEngine.sample(bx, bz);
                            TerrainEngine.Column c1 = traceEngine.sample(bx, bz);
                            if (c0.river() || c1.river()) {
                                riverColumnsSeen++;
                                assertEquals(c0.river(), c1.river(),
                                    "River wetted mask must be identical at (" + bx + "," + bz + ")");
                                assertEquals(c0.waterLevel(), c1.waterLevel(),
                                    "River water level must be 100% untouched at (" + bx + "," + bz + ")");
                                assertEquals(c0.height(), c1.height(),
                                    "Modern riverbed depth must be 100% untouched at (" + bx + "," + bz + ")");
                            } else if (c0.waterLevel() != TerrainEngine.NO_WATER
                                    || c1.waterLevel() != TerrainEngine.NO_WATER) {
                                assertEquals(c0.waterLevel(), c1.waterLevel(),
                                    "Lake/sea water level must remain untouched at (" + bx + "," + bz + ")");
                                assertEquals(c0.height(), c1.height(),
                                    "Submerged bed must remain untouched at (" + bx + "," + bz + ")");
                            }
                            int delta = Math.abs(c1.height() - c0.height());
                            assertTrue(delta <= 2,
                                "Dry terrace height delta must be strictly <= 2 blocks, got " + delta
                                    + " at (" + bx + "," + bz + ") for " + chute);
                        }
                    }
                    assertTrue(riverColumnsSeen > 0,
                        "Every accepted chute must border a navigable modern river: " + chute);

                    // 3: Walk along terrace centerline verifying <= 1 block step and dry elevation > water + 1.
                    int walkSteps = Math.max(60, (int) Math.ceil(chute.arcLengthBlocks()));
                    int prevDrainY = Integer.MIN_VALUE;
                    int prevEngineY = Integer.MIN_VALUE;
                    int prevBx = Integer.MIN_VALUE;
                    int prevBz = Integer.MIN_VALUE;
                    boolean hasKarstOverlay = false;

                    for (int k = 0; k <= walkSteps; k++) {
                        double u = (double) k / walkSteps;
                        double sx = chute.sampleX(u);
                        double sz = chute.sampleZ(u);
                        double raw = island.height(sx, sz);
                        Drainage.Channel ch = drainage.channel(sx, sz, raw);
                        assertFalse(ch.wet(), "Terrace centerline must never be wet: " + chute);
                        assertEquals(0.0, ch.caveCeiling(), 1e-6, "Terrace centerline must never hit cave ceiling");
                        double drainH = raw - ch.carve();
                        int drainY = (int) Math.floor(drainH);
                        int waterFloor = (int) Math.floor(chute.sampleWater(u) + 1e-8);
                        assertTrue(drainY >= waterFloor + 1,
                            "Terrace centerline must stay strictly dry above water+1 (y=" + drainY
                                + ", water=" + waterFloor + ") on " + chute);
                        if (prevDrainY != Integer.MIN_VALUE) {
                            assertTrue(Math.abs(drainY - prevDrainY) <= 1,
                                "Drainage terrace step must be <= 1 block (prev=" + prevDrainY
                                    + ", curr=" + drainY + ") on " + chute);
                        }
                        prevDrainY = drainY;

                        int bx = toBlockX(sx, scale);
                        int bz = toBlockZ(sz, scale);
                        if (bx == prevBx && bz == prevBz) continue;
                        TerrainEngine.Column col = traceEngine.sample(bx, bz);
                        if (isKarstSpireBiome(col.biome())) {
                            hasKarstOverlay = true;
                        } else {
                            assertFalse(col.river(), "Engine column on terrace centerline must not be river");
                            assertEquals(TerrainEngine.NO_WATER, col.waterLevel(),
                                "Engine column on terrace centerline must stay dry");
                            assertTrue(col.height() >= waterFloor + 1,
                                "Engine terrace height must stay above water+1");
                            if (prevEngineY != Integer.MIN_VALUE && !hasKarstOverlay) {
                                int stepDist = Math.max(Math.abs(bx - prevBx), Math.abs(bz - prevBz));
                                if (stepDist == 1) {
                                    assertTrue(Math.abs(col.height() - prevEngineY) <= 1,
                                        "Engine terrace walk step must be <= 1 block (prev=" + prevEngineY
                                            + ", curr=" + col.height() + ") on " + chute);
                                }
                            }
                            prevEngineY = col.height();
                        }
                        prevBx = bx;
                        prevBz = bz;
                    }
                    if (!hasKarstOverlay) verifiedFullEngineWalks++;

                    // 4: Discontinuous gravel pockets: strong (>0.5) inside pockets, strictly 0.0 on ramps & gaps.
                    assertEquals(0.0, drainage.terraceGravelAt(chute.sampleX(0.05), chute.sampleZ(0.05)),
                        "Entry ramp must stay gravel-free");
                    assertEquals(0.0, drainage.terraceGravelAt(chute.sampleX(0.95), chute.sampleZ(0.95)),
                        "Exit ramp must stay gravel-free");

                    int strongPocketSamples = 0;
                    int zeroGapSamples = 0;
                    for (int p = 0; p < chute.pocketCount(); p++) {
                        double pu = chute.pocketCenterU(p);
                        double g = drainage.terraceGravelAt(chute.sampleX(pu), chute.sampleZ(pu));
                        assertTrue(g > 0.5, "Pocket center " + p + " must have gravel strength > 0.5, got " + g);
                        assertEquals(g, chute.gravelPocket(chute.sampleX(pu), chute.sampleZ(pu)), 1e-9);
                        strongPocketSamples++;
                        if (p + 1 < chute.pocketCount()) {
                            double gapU = 0.5 * (pu + chute.pocketCenterU(p + 1));
                            double gapG = drainage.terraceGravelAt(chute.sampleX(gapU), chute.sampleZ(gapU));
                            assertEquals(0.0, gapG,
                                "Natural grass/rock gap between pockets must be strictly 0.0, got " + gapG);
                            zeroGapSamples++;
                        }
                    }
                    assertTrue(strongPocketSamples >= 2 && zeroGapSamples >= 1,
                        "Expected discontinuous gravel pockets with zero gaps");
                }
            }
        }

        assertTrue(verifiedBends >= 2, "Expected at least 2 accepted bends to verify, got " + verifiedBends);
        assertTrue(verifiedFullEngineWalks >= 1, "Expected at least 1 full TerrainEngine terrace walk");
    }

    @Test
    void negativeControlR2FlatFloodplainHasNoArtificialTerrace() throws Exception {
        TerrainSettings base = overworldSettings();
        TerrainSettings enabled = base.withOption(WorldOption.WATER_WIND_TRACES, 1);
        double scale = enabled.effectiveScale();

        Island island = new Island(CONTROL_SEED, 0, 0, enabled);
        Drainage drainage = new Drainage(island, enabled);
        assertTrue(drainage.chuteStats().rejectedFlat() > 0,
            "Home island of control seed must reject flat floodplains via R2 negative-control rule");

        TerrainEngine baseEngine = new TerrainEngine(CONTROL_SEED, base);
        TerrainEngine traceEngine = new TerrainEngine(CONTROL_SEED, enabled);

        // Verify the flat floodplain around R2 (-280, -2320) is never lifted and receives no artificial terrace.
        int inspected = 0;
        for (int dz = -64; dz <= 64; dz += 2) {
            for (int dx = -64; dx <= 64; dx += 2) {
                int bx = R2_X + dx;
                int bz = R2_Z + dz;
                double sx = toSampleX(bx, scale);
                double sz = toSampleZ(bz, scale);
                double raw = island.height(sx, sz);
                Drainage.Channel ch = drainage.channel(sx, sz, raw);
                TerrainEngine.Column c0 = baseEngine.sample(bx, bz);
                TerrainEngine.Column c1 = traceEngine.sample(bx, bz);
                inspected++;
                if (c0.river() || c0.waterLevel() != TerrainEngine.NO_WATER
                        || (ch != Drainage.NO_CHANNEL && raw <= ch.water() + 3.5)) {
                    assertEquals(c0.height(), c1.height(),
                        "Flat floodplain / river around R2 must remain completely untouched at (" + bx + "," + bz + ")");
                    assertEquals(c0.waterLevel(), c1.waterLevel());
                    assertEquals(0.0, drainage.terraceGravelAt(sx, sz),
                        "Flat floodplain around R2 must have zero terrace gravel at (" + bx + "," + bz + ")");
                } else {
                    assertTrue(c1.height() <= c0.height(),
                        "R2 floodplain margin must NEVER be artificially lifted at (" + bx + "," + bz + ")");
                }
            }
        }
        assertTrue(inspected > 1000);

        // Also ensure no accepted chute places its centerline over the R2 flat floodplain.
        double r2Sx = toSampleX(R2_X, scale);
        double r2Sz = toSampleZ(R2_Z, scale);
        for (RiverChute chute : drainage.chutes()) {
            for (int k = 0; k <= 24; k++) {
                double u = k / 24.0;
                double distBlocks = Math.hypot(chute.sampleX(u) - r2Sx, chute.sampleZ(u) - r2Sz) * scale;
                assertTrue(distBlocks > 64.0,
                    "No accepted RiverChute may intrude onto R2 flat floodplain (dist=" + distBlocks + ")");
            }
        }
    }

    @Test
    void shapeHeightEnforcesStrictTwoBlockCapAndWaterFloorDirectly() throws Exception {
        TerrainSettings enabled = overworldSettings().withOption(WorldOption.WATER_WIND_TRACES, 1);
        RiverChute chute = null;
        outer:
        for (long seed : TEST_SEEDS) {
            for (int cz = 0; cz <= 1; cz++) {
                Drainage drainage = new Drainage(new Island(seed, 0, cz, enabled), enabled);
                if (!drainage.chutes().isEmpty()) {
                    chute = drainage.chutes().getFirst();
                    break outer;
                }
            }
        }
        assertNotNull(chute, "Expected at least one accepted RiverChute for direct unit checks");

        double midX = chute.midX();
        double midZ = chute.midZ();
        double midWater = chute.sampleWater(0.5);
        double midYold = chute.sampleYold(0.5);

        // Low/wet height below water + 1.5 must be left completely untouched.
        assertEquals(midWater + 0.5, chute.shapeHeight(midX, midZ, midWater + 0.5, midWater), 1e-9);
        assertEquals(midWater - 2.0, chute.shapeHeight(midX, midZ, midWater - 2.0, midWater), 1e-9);

        // Extreme positive and negative deviations are strictly capped to +/-2.0 blocks.
        double high = midYold + 12.0;
        double shapedHigh = chute.shapeHeight(midX, midZ, high, midWater);
        assertTrue(shapedHigh < high && high - shapedHigh <= 2.0,
            "Downward shaping must be strictly capped <= 2.0 blocks, delta=" + (shapedHigh - high));

        double low = Math.max(midWater + 2.6, midYold - 12.0);
        double shapedLow = chute.shapeHeight(midX, midZ, low, midWater);
        assertTrue(shapedLow - low <= 2.0 && shapedLow >= midWater + 1.5,
            "Upward shaping must be strictly capped <= 2.0 blocks and stay above water+1.5");

        // Outside bounding box returns untouched height and zero gravel.
        double farX = chute.maxX() + 200.0;
        double farZ = chute.maxZ() + 200.0;
        assertEquals(high, chute.shapeHeight(farX, farZ, high, midWater), 1e-9);
        assertEquals(0.0, chute.gravelPocket(farX, farZ), 1e-9);
    }

    @Test
    void concurrentNeighborCellSamplingHasZeroDeadlockOrRecursion() throws Exception {
        TerrainSettings enabled = overworldSettings().withOption(WorldOption.WATER_WIND_TRACES, 1);
        double scale = enabled.effectiveScale();
        TerrainEngine concurrentEngine = new TerrainEngine(CONTROL_SEED, enabled);
        TerrainEngine referenceEngine = new TerrainEngine(CONTROL_SEED, enabled);

        // Sample points spanning 9 neighboring island cells (crossing cell boundaries concurrently).
        int[][] probes = new int[36][2];
        int idx = 0;
        for (int cz = -1; cz <= 1; cz++) {
            for (int cx = -1; cx <= 1; cx++) {
                double baseSx = (cx + 0.5) * Island.SIZE;
                double baseSz = (cz + 0.5) * Island.SIZE;
                for (int off = 0; off < 4; off++) {
                    double sx = baseSx + (off - 1.5) * 400.0;
                    double sz = baseSz + (off - 1.5) * 350.0;
                    probes[idx][0] = toBlockX(sx, scale);
                    probes[idx][1] = toBlockZ(sz, scale);
                    idx++;
                }
            }
        }

        int threads = 8;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            CountDownLatch start = new CountDownLatch(1);
            List<Future<List<TerrainEngine.Column>>> futures = new ArrayList<>(threads);
            for (int t = 0; t < threads; t++) {
                final int shift = t;
                futures.add(pool.submit(() -> {
                    start.await();
                    List<TerrainEngine.Column> cols = new ArrayList<>(probes.length);
                    for (int i = 0; i < probes.length; i++) {
                        int p = (i + shift * 5) % probes.length;
                        cols.add(concurrentEngine.sample(probes[p][0], probes[p][1]));
                    }
                    return cols;
                }));
            }
            start.countDown();

            for (int t = 0; t < threads; t++) {
                List<TerrainEngine.Column> cols = futures.get(t).get(30, TimeUnit.SECONDS);
                assertEquals(probes.length, cols.size());
                for (int i = 0; i < probes.length; i++) {
                    int p = (i + t * 5) % probes.length;
                    TerrainEngine.Column expected = referenceEngine.sample(probes[p][0], probes[p][1]);
                    assertEquals(expected, cols.get(i),
                        "Concurrent multi-cell sampling must match sequential reference bit-for-bit");
                }
            }
        } finally {
            pool.shutdownNow();
            assertTrue(pool.awaitTermination(5, TimeUnit.SECONDS));
        }
    }
}
