package dev.stratafront.terrain;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

import static dev.stratafront.terrain.OreProspecting.PebbleClass;
import static dev.stratafront.terrain.OreProspecting.RockMix;
import static dev.stratafront.terrain.TerrainNoise.lerp;
import static dev.stratafront.terrain.TerrainNoise.smoother;
import static org.junit.jupiter.api.Assertions.*;

final class OreProspectingTest {
    private static final long CONTROL_SEED = -7282931717569368816L;
    private static final long[] PROSPECTING_SEEDS = {
        CONTROL_SEED, 42L, 20261215L, 2236296070635946539L
    };

    private static TerrainSettings overworldSettings() throws Exception {
        try (var stream = OreProspectingTest.class.getResourceAsStream(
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

    private static boolean isBuildingRock(PebbleClass pebbleClass) {
        return pebbleClass == PebbleClass.PALE_DIORITE
            || pebbleClass == PebbleClass.WARM_GRANITE
            || pebbleClass == PebbleClass.DARK_ANDESITE_TUFF;
    }

    /**
     * Independent ground-truth survey walking up to {@code maxDistBlocks} upstream from a fork
     * along {@code reach} (and {@code upstreamReach} if needed), measuring actual exposed
     * {@link RockStrata} building-rock fraction along the riverbank and flanking valley walls.
     */
    private static double upstreamTargetExposureScore(Island island, double scale, double strataThickness,
                                                      RiverReach reach, RiverReach upstreamReach,
                                                      PebbleClass target, double maxDistBlocks) {
        double[] accum = {0.0, 0.0}; // [targetExposure, totalExposure]
        double traveled = walkReachUpstream(island, scale, strataThickness, reach, target, 0.0, maxDistBlocks, accum);
        if (traveled < maxDistBlocks && upstreamReach != null) {
            walkReachUpstream(island, scale, strataThickness, upstreamReach, target, traveled, maxDistBlocks, accum);
        }
        double targetExp = accum[0];
        double totalExp = accum[1];
        return targetExp > 0.10 ? targetExp / Math.max(0.5, totalExp) : 0.0;
    }

    private static double walkReachUpstream(Island island, double scale, double strataThickness,
                                            RiverReach reach, PebbleClass target,
                                            double traveledBefore, double maxDistBlocks, double[] accum) {
        double t0 = reach.start();
        double reachLen = reach.approxLengthBlocks();
        if (reachLen <= 1.0) return traveledBefore;
        double remaining = maxDistBlocks - traveledBefore;
        if (remaining <= 0.0) return traveledBefore;

        double walkLen = Math.min(reachLen, remaining);
        int steps = Math.max(3, (int) Math.ceil(walkLen / 24.0));
        double fractionCovered = Math.min(1.0, walkLen / reachLen);
        double tMin = lerp(1.0, t0, fractionCovered);

        for (int s = 0; s <= steps; s++) {
            double t = lerp(1.0, tMin, (double) s / steps);
            double waterY = reach.water(t);
            if (waterY <= TerrainEngine.SEA_LEVEL) continue;

            double rx = reach.x(t);
            double rz = reach.z(t);
            double dx = reach.directionX(t);
            double dz = reach.directionZ(t);
            double dLen = Math.max(1e-6, Math.hypot(dx, dz));
            double nx = -dz / dLen;
            double nz = dx / dLen;

            // Riverbank bedrock just above water level
            double rawCenter = island.height(island.originX + rx, island.originZ + rz);
            double bankIncision = Math.max(0.0, rawCenter - waterY);
            double bankWeight = 0.25 + 0.75 * smoother(3.0, 24.0, bankIncision);
            double cwx = (island.originX + rx - TerrainEngine.ORIGIN_X) * scale;
            double cwz = (island.originZ + rz - TerrainEngine.ORIGIN_Z) * scale;
            if (OreProspecting.classifyOutcrop(island.worldSeed, cwx, waterY + 2.0, cwz, strataThickness) == target) {
                accum[0] += bankWeight;
            }
            accum[1] += bankWeight;

            // Left and right flanking valley walls (36 and 96 blocks perpendicular to river)
            for (double latBlocks : new double[]{36.0, 96.0}) {
                double latIsland = latBlocks / scale;
                for (int side = -1; side <= 1; side += 2) {
                    double fx = rx + side * nx * latIsland;
                    double fz = rz + side * nz * latIsland;
                    double fy = island.height(island.originX + fx, island.originZ + fz);
                    if (fy <= TerrainEngine.SEA_LEVEL) continue;
                    double flankSlope = Math.max(0.0, (fy - waterY) / latBlocks);
                    double flankWeight = smoother(0.08, 0.45, flankSlope);
                    if (flankWeight <= 1e-6) continue;
                    double fwx = (island.originX + fx - TerrainEngine.ORIGIN_X) * scale;
                    double fwz = (island.originZ + fz - TerrainEngine.ORIGIN_Z) * scale;
                    if (OreProspecting.classifyOutcrop(island.worldSeed, fwx, fy, fwz, strataThickness) == target) {
                        accum[0] += flankWeight;
                    }
                    accum[1] += flankWeight;
                }
            }
        }
        return traveledBefore + walkLen;
    }

    @Test
    void confluenceProspectingAcross60RealForksBeatsRandomByAtLeast20PercentagePoints() throws Exception {
        assertTrue(OreProspecting.LAMBDA_BLOCKS >= 150.0 && OreProspecting.LAMBDA_BLOCKS <= 450.0,
            "LAMBDA_BLOCKS must be within [150, 450], got " + OreProspecting.LAMBDA_BLOCKS);

        TerrainSettings enabled = overworldSettings().withOption(WorldOption.WATER_WIND_TRACES, 1);
        double scale = enabled.effectiveScale();
        double strataThickness = Math.clamp(enabled.option(WorldOption.STRATA_THICKNESS), 8.0, 200.0);

        int qualifyingForks = 0;
        int correctPredictions = 0;
        int balancedForks = 0;
        int blendedMergedForks = 0;
        int branchLookupsVerified = 0;
        int distinctBranchLookups = 0;
        Map<PebbleClass, Integer> targetsTested = new EnumMap<>(PebbleClass.class);

        for (long seed : PROSPECTING_SEEDS) {
            for (int cz = 0; cz <= 1; cz++) {
                Island island = new Island(seed, 0, cz, enabled);
                Drainage drainage = new Drainage(island, enabled);
                List<Drainage.ConfluenceInfo> confluences = drainage.surveyConfluences();

                for (Drainage.ConfluenceInfo fork : confluences) {
                    RockMix mixA = fork.mixA();
                    RockMix mixB = fork.mixB();
                    RockMix mixMerged = fork.mixMerged();
                    if (mixA.primary() == mixB.primary()) continue;

                    boolean aRock = isBuildingRock(mixA.primary());
                    boolean bRock = isBuildingRock(mixB.primary());
                    if (!aRock && !bRock) continue;

                    PebbleClass target;
                    if (aRock && bRock) {
                        target = (fork.junctionCell() & 1) == 0 ? mixA.primary() : mixB.primary();
                    } else {
                        target = aRock ? mixA.primary() : mixB.primary();
                    }

                    float shareA = mixA.shareOf(target);
                    float shareB = mixB.shareOf(target);
                    if (shareA == shareB) continue;

                    boolean predictA = shareA > shareB;
                    // Scale ground-truth upstream outcrop survey window proportionally to strataThickness
                    // (400 blocks at legacy 38m strata, 800 blocks at 76m strata where a single band spans ~2x farther).
                    double surveyDist = Math.max(400.0, 400.0 * (strataThickness / RockStrata.LEGACY_THICKNESS));
                    double exposureA = upstreamTargetExposureScore(
                        island, scale, strataThickness, fork.reachA(), fork.upstreamA(), target, surveyDist);
                    double exposureB = upstreamTargetExposureScore(
                        island, scale, strataThickness, fork.reachB(), fork.upstreamB(), target, surveyDist);

                    qualifyingForks++;
                    targetsTested.merge(target, 1, Integer::sum);
                    if ((predictA && exposureA > exposureB) || (!predictA && exposureB > exposureA)) {
                        correctPredictions++;
                    }

                    // Verify merged downstream stem blends both tributaries on balanced forks
                    double flowRatio = Math.min(fork.flowA(), fork.flowB()) / Math.max(1e-6, Math.max(fork.flowA(), fork.flowB()));
                    if (mixA.primary() != PebbleClass.MIXED && mixB.primary() != PebbleClass.MIXED
                            && flowRatio >= 0.25 && mixA.primaryShare() >= 0.15f && mixB.primaryShare() >= 0.15f) {
                        balancedForks++;
                        if (mixMerged.shareOf(mixA.primary()) > 0.01f && mixMerged.shareOf(mixB.primary()) > 0.01f) {
                            blendedMergedForks++;
                        }
                    }

                    // Verify spatial reach lookup separates tributaries upstream of the junction without smearing
                    if (branchLookupsVerified < 40) {
                        double sxA = fork.branchABlockX() / scale + TerrainEngine.ORIGIN_X;
                        double szA = fork.branchABlockZ() / scale + TerrainEngine.ORIGIN_Z;
                        double sxB = fork.branchBBlockX() / scale + TerrainEngine.ORIGIN_X;
                        double szB = fork.branchBBlockZ() / scale + TerrainEngine.ORIGIN_Z;
                        RockMix queriedA = drainage.upstreamRockMixAt(sxA, szA);
                        RockMix queriedB = drainage.upstreamRockMixAt(sxB, szB);
                        branchLookupsVerified++;
                        if (queriedA.equals(mixA) && queriedB.equals(mixB)) {
                            distinctBranchLookups++;
                        }
                    }
                }
            }
        }

        assertTrue(qualifyingForks >= 60,
            "Expected at least 60 qualifying real river confluences across 4 seeds, found " + qualifyingForks);
        double accuracy = (double) correctPredictions / qualifyingForks;
        assertTrue(accuracy >= 0.70,
            String.format("Confluence pebble prospecting accuracy must be >= 70%% (>= +20pp over 50%% random), "
                + "got %.1f%% (%d/%d), targets=%s", accuracy * 100.0, correctPredictions, qualifyingForks, targetsTested));

        assertTrue(targetsTested.getOrDefault(PebbleClass.PALE_DIORITE, 0) > 0, "Must test DIORITE forks");
        assertTrue(targetsTested.getOrDefault(PebbleClass.WARM_GRANITE, 0) > 0, "Must test GRANITE forks");
        assertTrue(targetsTested.getOrDefault(PebbleClass.DARK_ANDESITE_TUFF, 0) > 0, "Must test ANDESITE/TUFF forks");

        assertTrue(balancedForks >= 15,
            "Expected at least 15 balanced distinct-tributary confluences, found " + balancedForks);
        double blendRate = (double) blendedMergedForks / balancedForks;
        assertTrue(blendRate >= 0.80,
            String.format("Merged stem below balanced confluences must blend both tributaries (>= 80%%), "
                + "got %.1f%% (%d/%d)", blendRate * 100.0, blendedMergedForks, balancedForks));

        assertTrue(branchLookupsVerified >= 20 && distinctBranchLookups >= branchLookupsVerified * 0.85,
            "Spatial upstreamRockMixAt must preserve distinct tributary mixes without cross-branch smearing: "
                + distinctBranchLookups + "/" + branchLookupsVerified);
    }

    @Test
    void chunkBoundaryInvarianceAt15And16AlongXYZ() throws Exception {
        double thickness = 38.0;

        // 1. classifyOutcrop is a pure world-space RockStrata function with zero chunk-edge flip along X, Y, Z.
        int boundaryFlipsX = 0, interiorFlipsX = 0;
        int boundaryFlipsZ = 0, interiorFlipsZ = 0;
        int boundaryFlipsY = 0, interiorFlipsY = 0;
        int pairs = 0;

        for (long seed : new long[]{CONTROL_SEED, 42L, 20261215L}) {
            for (int k = -15; k < 15; k++) {
                int bx15 = k * 16 + 15;
                int bx16 = bx15 + 1;
                int bx07 = k * 16 + 7;
                int bx08 = bx07 + 1;
                int bz = k * 41 + 19;
                int by = 96 + (k & 7) * 11;

                PebbleClass cx15 = OreProspecting.classifyOutcrop(seed, bx15, by, bz, thickness);
                PebbleClass cx16 = OreProspecting.classifyOutcrop(seed, bx16, by, bz, thickness);
                assertEquals(directRockStrataClass(seed, bx15, by, bz, thickness), cx15);
                assertEquals(directRockStrataClass(seed, bx16, by, bz, thickness), cx16);
                if (cx15 != cx16) boundaryFlipsX++;
                if (OreProspecting.classifyOutcrop(seed, bx07, by, bz, thickness)
                        != OreProspecting.classifyOutcrop(seed, bx08, by, bz, thickness)) {
                    interiorFlipsX++;
                }

                int bz15 = k * 16 + 15;
                int bz16 = bz15 + 1;
                int bz07 = k * 16 + 7;
                int bz08 = bz07 + 1;
                PebbleClass cz15 = OreProspecting.classifyOutcrop(seed, bz, by, bz15, thickness);
                PebbleClass cz16 = OreProspecting.classifyOutcrop(seed, bz, by, bz16, thickness);
                assertEquals(directRockStrataClass(seed, bz, by, bz15, thickness), cz15);
                assertEquals(directRockStrataClass(seed, bz, by, bz16, thickness), cz16);
                if (cz15 != cz16) boundaryFlipsZ++;
                if (OreProspecting.classifyOutcrop(seed, bz, by, bz07, thickness)
                        != OreProspecting.classifyOutcrop(seed, bz, by, bz08, thickness)) {
                    interiorFlipsZ++;
                }

                int by15 = 64 + (k + 15) * 16 + 15;
                int by16 = by15 + 1;
                int by07 = 64 + (k + 15) * 16 + 7;
                int by08 = by07 + 1;
                PebbleClass cy15 = OreProspecting.classifyOutcrop(seed, bx07, by15, bz, thickness);
                PebbleClass cy16 = OreProspecting.classifyOutcrop(seed, bx07, by16, bz, thickness);
                assertEquals(directRockStrataClass(seed, bx07, by15, bz, thickness), cy15);
                assertEquals(directRockStrataClass(seed, bx07, by16, bz, thickness), cy16);
                if (cy15 != cy16) boundaryFlipsY++;
                if (OreProspecting.classifyOutcrop(seed, bx07, by07, bz, thickness)
                        != OreProspecting.classifyOutcrop(seed, bx07, by08, bz, thickness)) {
                    interiorFlipsY++;
                }
                pairs++;
            }
        }

        // Adjacent 1-block steps at 15|16 must have the same low transition rate as interior 7|8 steps.
        assertTrue(Math.abs(boundaryFlipsX - interiorFlipsX) <= Math.max(8, pairs / 8),
            "X 15|16 boundary must not induce extra outcrop flips: boundary=" + boundaryFlipsX + " interior=" + interiorFlipsX);
        assertTrue(Math.abs(boundaryFlipsZ - interiorFlipsZ) <= Math.max(8, pairs / 8),
            "Z 15|16 boundary must not induce extra outcrop flips: boundary=" + boundaryFlipsZ + " interior=" + interiorFlipsZ);
        assertTrue(Math.abs(boundaryFlipsY - interiorFlipsY) <= Math.max(10, pairs / 8),
            "Y 15|16 boundary must not induce extra outcrop flips: boundary=" + boundaryFlipsY + " interior=" + interiorFlipsY);

        // 2. RockMix.pickPebble obeys the exact same distribution at X=15 vs X=16 and Z=15 vs Z=16
        //    and never repeats chunk-local (x & 15, z & 15) patterns.
        RockMix sampleMix = new RockMix(
            PebbleClass.PALE_DIORITE, 0.45f,
            PebbleClass.WARM_GRANITE, 0.25f,
            PebbleClass.DARK_ANDESITE_TUFF, 0.15f
        );
        int samples = 2000;
        int x15Pale = 0, x16Pale = 0, z15Pale = 0, z16Pale = 0;
        int x15Warm = 0, x16Warm = 0, z15Warm = 0, z16Warm = 0;
        int x15Mixed = 0, x16Mixed = 0;
        int identicalShift16 = 0;

        for (int i = 0; i < samples; i++) {
            int cx = i * 16;
            int cz = (i * 37) - 5000;
            PebbleClass px15 = sampleMix.pickPebble(CONTROL_SEED, cx + 15, cz);
            PebbleClass px16 = sampleMix.pickPebble(CONTROL_SEED, cx + 16, cz);
            PebbleClass px31 = sampleMix.pickPebble(CONTROL_SEED, cx + 31, cz);
            PebbleClass pz15 = sampleMix.pickPebble(CONTROL_SEED, cz, cx + 15);
            PebbleClass pz16 = sampleMix.pickPebble(CONTROL_SEED, cz, cx + 16);

            // Deterministic repeat check
            assertEquals(px15, sampleMix.pickPebble(CONTROL_SEED, cx + 15, cz));
            assertEquals(px16, sampleMix.pickPebble(CONTROL_SEED, cx + 16, cz));

            if (px15 == PebbleClass.PALE_DIORITE) x15Pale++;
            if (px16 == PebbleClass.PALE_DIORITE) x16Pale++;
            if (pz15 == PebbleClass.PALE_DIORITE) z15Pale++;
            if (pz16 == PebbleClass.PALE_DIORITE) z16Pale++;
            if (px15 == PebbleClass.WARM_GRANITE) x15Warm++;
            if (px16 == PebbleClass.WARM_GRANITE) x16Warm++;
            if (pz15 == PebbleClass.WARM_GRANITE) z15Warm++;
            if (pz16 == PebbleClass.WARM_GRANITE) z16Warm++;
            if (px15 == PebbleClass.MIXED) x15Mixed++;
            if (px16 == PebbleClass.MIXED) x16Mixed++;
            if (px15 == px31) identicalShift16++;
        }

        assertEquals(0.45, (double) x15Pale / samples, 0.04, "x&15==15 pale share must match 0.45");
        assertEquals(0.45, (double) x16Pale / samples, 0.04, "x&15==0 pale share must match 0.45");
        assertEquals(0.45, (double) z15Pale / samples, 0.04, "z&15==15 pale share must match 0.45");
        assertEquals(0.45, (double) z16Pale / samples, 0.04, "z&15==0 pale share must match 0.45");
        assertEquals(0.25, (double) x15Warm / samples, 0.04, "x&15==15 warm share must match 0.25");
        assertEquals(0.25, (double) x16Warm / samples, 0.04, "x&15==0 warm share must match 0.25");
        assertEquals(0.25, (double) z15Warm / samples, 0.04, "z&15==15 warm share must match 0.25");
        assertEquals(0.25, (double) z16Warm / samples, 0.04, "z&15==0 warm share must match 0.25");
        assertEquals(0.15, (double) x15Mixed / samples, 0.04, "x&15==15 mixed remainder must match 0.15");
        assertEquals(0.15, (double) x16Mixed / samples, 0.04, "x&15==0 mixed remainder must match 0.15");
        // Independent random match rate for shares (0.45, 0.25, 0.15, 0.15) is 0.45^2 + 0.25^2 + 2*0.15^2 = 0.31;
        // chunk-local hashing would produce 1.00.
        assertTrue((double) identicalShift16 / samples < 0.45,
            "pickPebble must not depend on chunk-local x & 15; shift-16 collision rate=" + (double) identicalShift16 / samples);

        // 3. Real TerrainEngine.upstreamRockMixAt is continuous across river chunk 15|16 crossings.
        TerrainSettings enabled = overworldSettings().withOption(WorldOption.WATER_WIND_TRACES, 1);
        TerrainEngine engine = new TerrainEngine(CONTROL_SEED, enabled);
        Island island = new Island(CONTROL_SEED, 0, 0, enabled);
        Drainage drainage = new Drainage(island, enabled);
        int crossingsChecked = 0;
        int continuousCrossings = 0;

        for (Drainage.ConfluenceInfo fork : drainage.surveyConfluences()) {
            int bx = (fork.branchABlockX() & ~15) + 15;
            int bz = fork.branchABlockZ();
            RockMix left = engine.upstreamRockMixAt(bx, bz);
            RockMix right = engine.upstreamRockMixAt(bx + 1, bz);
            if (!left.isEmpty() || !right.isEmpty()) {
                crossingsChecked++;
                if (left.equals(right)) continuousCrossings++;
            }
            int z15 = (fork.branchBBlockZ() & ~15) + 15;
            RockMix north = engine.upstreamRockMixAt(fork.branchBBlockX(), z15);
            RockMix south = engine.upstreamRockMixAt(fork.branchBBlockX(), z15 + 1);
            if (!north.isEmpty() || !south.isEmpty()) {
                crossingsChecked++;
                if (north.equals(south)) continuousCrossings++;
            }
        }
        assertTrue(crossingsChecked >= 20, "Must test real river chunk 15|16 crossings, found " + crossingsChecked);
        assertTrue((double) continuousCrossings / crossingsChecked >= 0.85,
            "River RockMix must stay continuous across chunk 15|16 borders: " + continuousCrossings + "/" + crossingsChecked);
    }

    private static PebbleClass directRockStrataClass(long seed, double x, double y, double z, double thickness) {
        double off = RockStrata.strataOffset(seed, x, z);
        double min = RockStrata.mineral(seed, x, z);
        double fold = RockStrata.fold(seed, x, z);
        int stratum = (int) Math.floor(RockStrata.foldedLevel(y, off, min, fold) / thickness - 0.5);
        return OreProspecting.mapRock(RockStrata.stratumRock(seed, stratum));
    }

    @Test
    void disabledModeReturnsNoneAndNeverAltersTerrainOrOreCounts() throws Exception {
        // Zero ore/diamond classes in PebbleClass enum (strictly building-rock pebble classes only).
        assertEquals(5, PebbleClass.values().length);
        for (PebbleClass c : PebbleClass.values()) {
            assertFalse(c.name().contains("DIAMOND"), "Must never expose diamond clues: " + c);
            assertFalse(c.name().contains("ORE"), "Must never add ore-specific clue classes: " + c);
        }

        TerrainSettings presetOn = overworldSettings();
        assertTrue(presetOn.waterWindTracesEnabled(), "Built-in overworld preset enables water_wind_traces by default");
        TerrainSettings v2Default = presetOn.withOption(WorldOption.WATER_WIND_TRACES, 0);
        TerrainSettings v2ExplicitOff = presetOn.withExplicitToggle(WorldOption.WATER_WIND_TRACES, false);
        TerrainSettings v1 = v2Default.withAlgorithmVersion(TerrainSettings.V1_ALGORITHM_VERSION);
        assertFalse(TerrainSettings.defaults().waterWindTracesEnabled());
        assertFalse(v2Default.waterWindTracesEnabled());
        assertFalse(v2ExplicitOff.waterWindTracesEnabled());
        assertFalse(v1.waterWindTracesEnabled());

        for (TerrainSettings off : new TerrainSettings[]{v2Default, v2ExplicitOff, v1}) {
            Island island = new Island(CONTROL_SEED, 0, 0, off);
            Drainage drainage = new Drainage(island, off);
            assertTrue(drainage.surveyConfluences().isEmpty(),
                "Confluence survey must stay empty when water_wind_traces=0");
            for (int gz = 0; gz < 6; gz++) {
                for (int gx = 0; gx < 6; gx++) {
                    double sx = island.originX + 2000.0 + gx * 2000.0;
                    double sz = island.originZ + 2000.0 + gz * 2000.0;
                    assertSame(RockMix.NONE, drainage.upstreamRockMixAt(sx, sz),
                        "Disabled Drainage.upstreamRockMixAt must return RockMix.NONE");
                }
            }
        }

        TerrainEngine defaultOff = new TerrainEngine(CONTROL_SEED, v2Default);
        TerrainEngine explicitOff = new TerrainEngine(CONTROL_SEED, v2ExplicitOff);

        for (int z = -2400; z <= 2400; z += 160) {
            for (int x = -2400; x <= 2400; x += 160) {
                assertSame(RockMix.NONE, defaultOff.upstreamRockMixAt(x, z),
                    "Disabled TerrainEngine.upstreamRockMixAt must return RockMix.NONE");
                assertSame(RockMix.NONE, explicitOff.upstreamRockMixAt(x, z));

                TerrainEngine.Column colA = defaultOff.sample(x, z);
                TerrainEngine.Column colB = explicitOff.sample(x, z);
                assertEquals(colA, colB, "water_wind_traces=0 columns must stay bit-identical");

                for (int y = -32; y <= 224; y += 64) {
                    assertEquals(
                        Double.doubleToRawLongBits(defaultOff.bedrockResistanceAt(x, y, z)),
                        Double.doubleToRawLongBits(explicitOff.bedrockResistanceAt(x, y, z)),
                        "bedrockResistanceAt must remain bit-identical"
                    );
                    assertEquals(defaultOff.rock(x, y, z, colA), explicitOff.rock(x, y, z, colB),
                        "Rock/strata classification must remain bit-identical");
                }
            }
        }

        // NONE always picks MIXED across every coordinate.
        for (int x = -32; x <= 32; x++) {
            assertEquals(PebbleClass.MIXED, RockMix.NONE.pickPebble(CONTROL_SEED, x, x * 7));
        }
    }

    @Test
    void syntheticExponentialDecayAndConfluenceBlendingAndConcurrency() throws Exception {
        // Build a clean Y-shaped synthetic basin (scale = 1.0, step = 250.0 blocks == LAMBDA_BLOCKS):
        // Node 0: Branch A headwater (PALE_DIORITE, steep slope) -> Node 2 (confluence)
        // Node 1: Branch B headwater (WARM_GRANITE, steep slope) -> Node 2 (confluence)
        // Node 2: Confluence (flat valley) -> Node 3 -> Node 4 -> Node 5 -> Node 6 (flat plain -> sea)
        int n = 7;
        double step = OreProspecting.LAMBDA_BLOCKS;
        double[] gx = {0.0, 0.0, step, 2 * step, 3 * step, 4 * step, 5 * step};
        double[] gz = {0.0, step, 0.0, 0.0, 0.0, 0.0, 0.0};
        // Node 0 -> 2 distance = step (250), Node 1 -> 2 distance = hypot(step, step) = 353.55
        // Make Branch A and Branch B symmetric at equal distance `step` from confluence:
        gx[0] = 0.0; gz[0] = -step;
        gx[1] = 0.0; gz[1] = step;
        gx[2] = 0.0; gz[2] = 0.0;
        gx[3] = step; gz[3] = 0.0;
        gx[4] = 2 * step; gz[4] = 0.0;
        gx[5] = 3 * step; gz[5] = 0.0;
        gx[6] = 4 * step; gz[6] = 0.0;

        // Steep slopes on headwaters (slope = 0.40 -> high outcrop), flat valley downstream (slope = 0.02 -> zero local outcrop)
        double[] raw = {200.0, 200.0, 100.0, 95.0, 90.0, 85.0, 60.0};
        double[] flow = {4.0, 4.0, 9.0, 10.0, 11.0, 12.0, 13.0};
        int[] downstream = {2, 2, 3, 4, 5, 6, -1};
        // Downstream-to-upstream topological order (outlet first, headwaters last)
        int[] order = {6, 5, 4, 3, 2, 1, 0};
        PebbleClass[] rocks = {
            PebbleClass.PALE_DIORITE,
            PebbleClass.WARM_GRANITE,
            PebbleClass.MIXED,
            PebbleClass.MIXED,
            PebbleClass.MIXED,
            PebbleClass.MIXED,
            PebbleClass.MIXED
        };

        RockMix[] mixes = OreProspecting.propagateSynthetic(gx, gz, raw, flow, downstream, order, n, 1.0, rocks);

        // Verify share ordering and sum <= 1.0 invariants everywhere
        for (int i = 0; i < n; i++) {
            RockMix m = mixes[i];
            assertTrue(m.primaryShare() >= m.secondaryShare() && m.secondaryShare() >= m.tertiaryShare());
            assertTrue(m.tertiaryShare() >= 0f);
            assertTrue(m.primaryShare() + m.secondaryShare() + m.tertiaryShare() <= 1.0001f);
        }

        // Branch A carries PALE_DIORITE, Branch B carries WARM_GRANITE
        assertEquals(PebbleClass.PALE_DIORITE, mixes[0].primary());
        assertEquals(PebbleClass.WARM_GRANITE, mixes[1].primary());
        assertTrue(mixes[0].primaryShare() > 0.70f);
        assertTrue(mixes[1].primaryShare() > 0.70f);

        // Confluence (node 2) carries a symmetric 50/50 blend of both tributaries
        float confDiorite = mixes[2].shareOf(PebbleClass.PALE_DIORITE);
        float confGranite = mixes[2].shareOf(PebbleClass.WARM_GRANITE);
        assertTrue(confDiorite > 0.25f && confGranite > 0.25f,
            "Symmetric confluence must carry strong shares of both branches: diorite=" + confDiorite + " granite=" + confGranite);
        assertEquals(confDiorite, confGranite, 1e-5f, "Symmetric branches must contribute identically");

        // Downstream over flat plains, distinctive shares decay monotonically toward MIXED
        assertTrue(mixes[3].shareOf(PebbleClass.PALE_DIORITE) < confDiorite);
        assertTrue(mixes[4].shareOf(PebbleClass.PALE_DIORITE) < mixes[3].shareOf(PebbleClass.PALE_DIORITE));
        assertTrue(mixes[5].shareOf(PebbleClass.PALE_DIORITE) < mixes[4].shareOf(PebbleClass.PALE_DIORITE));
        assertTrue(mixes[6].shareOf(PebbleClass.MIXED) > 0.85f,
            "Four lambda-lengths downstream in flat plain must decay mostly to MIXED: " + mixes[6]);

        // Verify thread-safe deterministic concurrent reads on TerrainEngine.upstreamRockMixAt
        TerrainSettings enabled = overworldSettings().withOption(WorldOption.WATER_WIND_TRACES, 1);
        TerrainEngine engine = new TerrainEngine(CONTROL_SEED, enabled);
        int[][] probes = new int[32][2];
        for (int i = 0; i < probes.length; i++) {
            probes[i][0] = -1200 + i * 79;
            probes[i][1] = -2400 + i * 67;
        }
        RockMix[] expected = new RockMix[probes.length];
        for (int i = 0; i < probes.length; i++) {
            expected[i] = engine.upstreamRockMixAt(probes[i][0], probes[i][1]);
        }

        int threads = 4;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<?>> futures = new ArrayList<>();
        try {
            for (int t = 0; t < threads; t++) {
                futures.add(pool.submit(() -> {
                    start.await();
                    for (int rep = 0; rep < 4; rep++) {
                        for (int i = 0; i < probes.length; i++) {
                            assertEquals(expected[i], engine.upstreamRockMixAt(probes[i][0], probes[i][1]));
                        }
                    }
                    return null;
                }));
            }
            start.countDown();
            for (Future<?> f : futures) {
                f.get(30, TimeUnit.SECONDS);
            }
        } finally {
            pool.shutdownNow();
        }
    }
}
