package dev.stratafront.world;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import dev.stratafront.terrain.BiomeKind;
import dev.stratafront.terrain.ExplorationSpawnRanker;
import dev.stratafront.terrain.TerrainEngine;
import dev.stratafront.terrain.TerrainNoise;
import dev.stratafront.terrain.TerrainSettings;
import dev.stratafront.terrain.WorldOption;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.EnumMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class ExplorationSpawnAndMeadowTest {
    private static final long CONTROL_SEED = -7282931717569368816L;
    private static final int A05_X = 200;
    private static final int A05_Z = -1360;

    private static final long[] CONTROL_SEEDS = {
        CONTROL_SEED,
        42L,
        2236296070635946539L,
        -6246794624753152227L,
        20261215L,
        1337L,
        -999999L,
        7777777L,
        123456789L,
        -314159265358979L,
        9876543210L,
        20250101L,
        -42424242L,
        80808080L,
        1123581321L,
        -8675309L
    };

    private static TerrainSettings overworldSettings() {
        // Use immutable RC1 v2 profile-0 snapshot (audit B-H6) so legacy anchor A05 and the 80-seed RC1 contract stay pinned.
        return dev.stratafront.testing.TestPresets.legacyRc1Profile0Settings();
    }

    /** Exact bit-for-bit replica of the legacy StrataGenerator.getOrigin ring scan. */
    private static int[] legacyOriginScan(TerrainEngine terrain, int seaLevel) {
        int bestX = 0;
        int bestZ = 0;
        double bestScore = Double.NEGATIVE_INFINITY;
        for (int ring = 0; ring <= 24; ring++) {
            for (int z = -ring; z <= ring; z++) {
                for (int x = -ring; x <= ring; x++) {
                    if (Math.max(Math.abs(x), Math.abs(z)) != ring) continue;
                    int bx = x * 192;
                    int bz = z * 192;
                    TerrainEngine.Column column = terrain.sample(bx, bz);
                    if (column.waterLevel() >= column.height() || column.height() < seaLevel + 4) continue;
                    double score = -ring * 0.6 - Math.abs(column.height() - 105) / 55.0 - column.slope() * 4;
                    if (score > bestScore) {
                        bestScore = score;
                        bestX = bx;
                        bestZ = bz;
                    }
                }
            }
            if (bestScore > -2.0 - ring * 0.6) break;
        }
        return new int[]{bestX, bestZ};
    }

    private static boolean isAridBiome(BiomeKind biome) {
        return switch (biome) {
            case DESERT, BADLANDS, WOODED_BADLANDS, BRYCE_HOODOOS, SAVANNA, DESERT_OASIS -> true;
            default -> false;
        };
    }

    private static boolean isMeadowBiome(BiomeKind biome) {
        return biome == BiomeKind.PLAINS || biome == BiomeKind.MEADOW || biome == BiomeKind.FLOWER_FOREST
            || biome == BiomeKind.YOSEMITE_VALLEY || biome == BiomeKind.DESERT_OASIS
            || biome == BiomeKind.WHITE_CLIFFS;
    }

    @Test
    void waterWindTracesOffMatchesLegacyOriginBitExact() throws Exception {
        TerrainSettings presetOn = overworldSettings();
        assertTrue(presetOn.waterWindTracesEnabled());
        TerrainSettings defaultOff = presetOn.withOption(WorldOption.WATER_WIND_TRACES, 0);
        TerrainSettings explicitOff = presetOn.withExplicitToggle(WorldOption.WATER_WIND_TRACES, false);
        TerrainSettings enabled = defaultOff.withOption(WorldOption.WATER_WIND_TRACES, 1);
        TerrainSettings customManual = enabled.withOption(WorldOption.SPAWN_CUSTOM, 1);

        assertFalse(TerrainSettings.defaults().waterWindTracesEnabled());
        assertFalse(defaultOff.waterWindTracesEnabled());
        assertFalse(explicitOff.waterWindTracesEnabled());
        assertFalse(ExplorationSpawnRanker.shouldRank(defaultOff),
            "Default water_wind_traces=0 must never trigger spawn ranking");
        assertFalse(ExplorationSpawnRanker.shouldRank(explicitOff),
            "Explicit water_wind_traces=0 must never trigger spawn ranking");
        assertTrue(ExplorationSpawnRanker.shouldRank(enabled),
            "water_wind_traces=1 with SPAWN_CUSTOM=0 must enable spawn ranking");
        assertFalse(ExplorationSpawnRanker.shouldRank(customManual),
            "Manual SPAWN_CUSTOM=1 must never be overridden by spawn ranking");

        for (long seed : CONTROL_SEEDS) {
            TerrainEngine offEngine = new TerrainEngine(seed, defaultOff);
            TerrainEngine explicitOffEngine = new TerrainEngine(seed, explicitOff);

            int[] legacyOff = legacyOriginScan(offEngine, TerrainEngine.SEA_LEVEL);
            int[] legacyExplicitOff = legacyOriginScan(explicitOffEngine, TerrainEngine.SEA_LEVEL);
            assertArrayEquals(legacyOff, legacyExplicitOff,
                "Explicit water_wind_traces=0 must match default OFF origin bit-for-bit on seed " + seed);

            ExplorationSpawnRanker.Result rankedFromOff = ExplorationSpawnRanker.rank(offEngine, TerrainEngine.SEA_LEVEL);
            assertEquals(legacyOff[0], rankedFromOff.baseX(),
                "Ranker baseX must match legacy scan bit-for-bit on seed " + seed);
            assertEquals(legacyOff[1], rankedFromOff.baseZ(),
                "Ranker baseZ must match legacy scan bit-for-bit on seed " + seed);
            assertTrue(rankedFromOff.opsUsed() > 0 && rankedFromOff.opsUsed() <= ExplorationSpawnRanker.MAX_OPS);
        }
    }

    @Test
    void explorationSpawnRankerAcross64Plus16Seeds() throws Exception {
        TerrainSettings enabled = overworldSettings().withOption(WorldOption.WATER_WIND_TRACES, 1);

        long[] allSeeds = new long[64 + CONTROL_SEEDS.length];
        for (int i = 0; i < 64; i++) {
            allSeeds[i] = TerrainNoise.mix(0x5EED_2026L + i * 0x9E3779B97F4A7C15L);
        }
        System.arraycopy(CONTROL_SEEDS, 0, allSeeds, 64, CONTROL_SEEDS.length);

        int buildablePads = 0;
        int reachableLandmarks = 0;
        int twoDirStarts = 0;
        int aridBaseCount = 0;
        int aridRankedCount = 0;
        int aridDryInlandCount = 0;
        Map<BiomeKind, Integer> biomeCounts = new EnumMap<>(BiomeKind.class);

        for (int i = 0; i < allSeeds.length; i++) {
            long seed = allSeeds[i];
            TerrainEngine engine = new TerrainEngine(seed, enabled);
            ExplorationSpawnRanker.Result result = ExplorationSpawnRanker.rank(engine, TerrainEngine.SEA_LEVEL);

            // Strict fixed operation budget and determinism.
            assertTrue(result.opsUsed() > 0 && result.opsUsed() <= ExplorationSpawnRanker.MAX_OPS,
                "opsUsed exceeded MAX_OPS on seed " + seed + ": " + result.opsUsed());
            ExplorationSpawnRanker.Result repeat = ExplorationSpawnRanker.rank(engine, TerrainEngine.SEA_LEVEL);
            assertEquals(result, repeat, "Spawn ranking must be deterministic on seed " + seed);
            if (i < 4) {
                TerrainEngine cold = new TerrainEngine(seed, enabled);
                assertEquals(result, ExplorationSpawnRanker.rank(cold, TerrainEngine.SEA_LEVEL),
                    "Cold-cache spawn ranking must be deterministic on seed " + seed);
            }

            // Chosen spawn must be dry land.
            TerrainEngine.Column startCol = engine.sample(result.blockX(), result.blockZ());
            assertTrue(startCol.waterLevel() < startCol.height(),
                "Ranked spawn must be dry land on seed " + seed);

            // Independently verify reported 9x9 buildable pad (5x5 sub-grid for refined, 3x3 coarse for fallback).
            if (result.buildablePad()) {
                int minH = Integer.MAX_VALUE;
                int maxH = Integer.MIN_VALUE;
                double maxSlope = 0.0;
                int step = result.fallback() ? 4 : 2;
                for (int dz = -4; dz <= 4; dz += step) {
                    for (int dx = -4; dx <= 4; dx += step) {
                        TerrainEngine.Column c = engine.sample(result.blockX() + dx, result.blockZ() + dz);
                        assertTrue(c.waterLevel() < c.height(), "Buildable pad must be dry");
                        minH = Math.min(minH, c.height());
                        maxH = Math.max(maxH, c.height());
                        maxSlope = Math.max(maxSlope, c.slope());
                    }
                }
                assertTrue(maxH - minH <= 2, "Buildable pad height spread must be <= 2, got " + (maxH - minH));
                assertTrue(maxSlope <= 0.24, "Buildable pad max slope must be <= 0.24, got " + maxSlope);
                buildablePads++;
            }

            if (result.hasReachableLandmark()) reachableLandmarks++;
            if (result.twoDirections()) twoDirStarts++;

            biomeCounts.merge(result.biome(), 1, Integer::sum);

            TerrainEngine.Column baseCol = engine.sample(result.baseX(), result.baseZ());
            if (isAridBiome(engine.surfaceBiome(result.baseX(), result.baseZ(), baseCol))) {
                aridBaseCount++;
            }
            if (isAridBiome(result.biome())) {
                aridRankedCount++;
                if (!startCol.lake() && startCol.lakeShoreline() < 0.35) {
                    aridDryInlandCount++;
                }
            }
        }

        int total = allSeeds.length;
        assertTrue(buildablePads * 100 >= total * 80,
            "Expected >= 80% buildable 9x9 pads across " + total + " seeds, got " + buildablePads + "/" + total);
        assertTrue(reachableLandmarks * 100 >= total * 75,
            "Expected >= 75% reachable landmarks across " + total + " seeds, got " + reachableLandmarks + "/" + total);
        assertTrue(twoDirStarts > 0, "Expected multiple starts with two distinct exploration directions");

        // Biome diversity: >= 5 distinct biomes and no single biome > 55%.
        assertTrue(biomeCounts.size() >= 5,
            "Expected at least 5 distinct start biomes across " + total + " seeds, got " + biomeCounts);
        int maxShare = biomeCounts.values().stream().mapToInt(Integer::intValue).max().orElse(0);
        assertTrue(maxShare * 100 <= total * 55,
            "No single start biome may exceed 55% (" + maxShare + "/" + total + "), distribution=" + biomeCounts);

        // Arid starts must not be eliminated or forced onto lakes.
        if (aridBaseCount > 0) {
            assertTrue(aridRankedCount >= Math.max(1, (int) Math.floor(aridBaseCount * 0.6)),
                "Arid starts were disproportionately eliminated: base=" + aridBaseCount + ", ranked=" + aridRankedCount);
            assertTrue(aridDryInlandCount >= Math.max(1, (int) Math.ceil(aridRankedCount * 0.5)),
                "Arid starts must not be artificially forced onto lakes: dryInland="
                    + aridDryInlandCount + "/" + aridRankedCount);
        }

        // Live shipping v4 overworld preset check (island_profile=5): verify spawn ranker stays >= 80% buildable on v4.
        TerrainSettings liveV4 = dev.stratafront.testing.TestPresets.packagedOverworld();
        int v4Pads = 0;
        int v4Landmarks = 0;
        for (int i = 0; i < 6; i++) {
            TerrainEngine v4Engine = new TerrainEngine(CONTROL_SEEDS[i], liveV4);
            ExplorationSpawnRanker.Result r = ExplorationSpawnRanker.rank(v4Engine, TerrainEngine.SEA_LEVEL);
            assertTrue(r.opsUsed() > 0 && r.opsUsed() <= ExplorationSpawnRanker.MAX_OPS);
            if (r.buildablePad()) v4Pads++;
            if (r.hasReachableLandmark()) v4Landmarks++;
        }
        assertTrue(v4Pads >= 5, "Live v4 overworld preset must produce >= 80% buildable 9x9 pads across 6 seeds, got " + v4Pads + "/6");
        assertTrue(v4Landmarks >= 5, "Live v4 overworld preset must produce >= 80% reachable landmarks across 6 seeds, got " + v4Landmarks + "/6");

        // Dedicated arid climate check: natural deserts/badlands/savannas earn pads & landmarks without needing lakes.
        TerrainSettings aridSettings = new TerrainSettings(
            0.90, -0.85, enabled.erosion(), enabled.scale(), enabled.mountains(), enabled.biomeRules(),
            enabled.landscape(), enabled.fieldShrubDensity(), enabled.natural(), enabled.options(),
            enabled.waterfalls(), enabled.caves(), enabled.algorithmVersion()
        );
        int aridWorldAridStarts = 0;
        int aridWorldDryStarts = 0;
        int aridWorldLandmarks = 0;
        for (int i = 0; i < 8; i++) {
            long seed = CONTROL_SEEDS[i];
            TerrainEngine aridEngine = new TerrainEngine(seed, aridSettings);
            ExplorationSpawnRanker.Result r = ExplorationSpawnRanker.rank(aridEngine, TerrainEngine.SEA_LEVEL);
            assertTrue(r.opsUsed() <= ExplorationSpawnRanker.MAX_OPS);
            TerrainEngine.Column c = aridEngine.sample(r.blockX(), r.blockZ());
            assertTrue(c.waterLevel() < c.height());
            if (isAridBiome(r.biome())) aridWorldAridStarts++;
            if (!c.lake() && c.lakeShoreline() < 0.35) aridWorldDryStarts++;
            if (r.hasReachableLandmark()) aridWorldLandmarks++;
        }
        assertTrue(aridWorldAridStarts >= 6, "Expected arid preset to preserve arid starts, got " + aridWorldAridStarts);
        assertTrue(aridWorldDryStarts >= 5, "Arid starts must stay dry inland, not forced onto lakes: " + aridWorldDryStarts);
        assertTrue(aridWorldLandmarks >= 5, "Arid starts must find natural arid landmarks, got " + aridWorldLandmarks);

        // Budget exhaustion must fall back cleanly without exceeding maxOps.
        TerrainEngine tightEngine = new TerrainEngine(CONTROL_SEED, enabled);
        ExplorationSpawnRanker.Result tight = ExplorationSpawnRanker.rank(tightEngine, TerrainEngine.SEA_LEVEL, 40);
        assertTrue(tight.opsUsed() <= 40, "Tight budget must never exceed maxOps, got " + tight.opsUsed());
        assertTrue(tight.fallback(), "Tight budget must trigger clean fallback");
        TerrainEngine.Column tightCol = tightEngine.sample(tight.blockX(), tight.blockZ());
        assertTrue(tightCol.waterLevel() < tightCol.height(), "Fallback spawn must remain dry land");
    }

    @Test
    void hollowMeadowModulationPreservesZeroBudgetAndRevealsDownslopeDrift() throws Exception {
        long[] seeds = {CONTROL_SEED, 42L, 2236296070635946539L, -6246794624753152227L};

        // 1. MEADOW_FLOWERS = 0 (density == 0) produces zero flowers even with strong hollowCue.
        for (boolean drifts : new boolean[]{false, true}) {
            MeadowPatches empty = new MeadowPatches(CONTROL_SEED, 0.0, drifts);
            for (double cue : new double[]{-1.0, -0.5, 0.0, 0.5, 1.0}) {
                for (int z = -32; z <= 32; z += 4) {
                    for (int x = -32; x <= 32; x += 4) {
                        assertEquals(0.0, empty.chance(x, z, 0.12, cue));
                        assertEquals(MeadowPatches.NONE, empty.flower(x, z, 0.12, cue));
                    }
                }
            }
        }

        // 2. hollowCue == 0 (and !drifts with any cue) matches 3-arg MeadowPatches bit-for-bit.
        for (long seed : seeds) {
            for (double density : new double[]{0.25, 1.0, 3.0}) {
                MeadowPatches driftsOn = new MeadowPatches(seed, density, true);
                MeadowPatches driftsOff = new MeadowPatches(seed, density, false);
                for (int z = -40; z <= 40; z += 3) {
                    for (int x = -40; x <= 40; x += 3) {
                        double slope = ((x + 40) % 10) * 0.04;
                        assertEquals(driftsOn.chance(x, z, slope), driftsOn.chance(x, z, slope, 0.0));
                        assertEquals(driftsOn.flower(x, z, slope), driftsOn.flower(x, z, slope, 0.0));
                        assertEquals(driftsOn.hue(x, z), driftsOn.hue(x, z, 0.0));
                        assertEquals(driftsOff.chance(x, z, slope), driftsOff.chance(x, z, slope, 0.85));
                        assertEquals(driftsOff.flower(x, z, slope), driftsOff.flower(x, z, slope, 0.85));
                    }
                }
            }
        }

        // 3. Concave hollow yields higher flower density than convex ridge crest on comparable slope,
        //    with subtle bounded hue shift (<= 0.18 species unit).
        MeadowPatches driftField = new MeadowPatches(CONTROL_SEED, 1.0, true);
        int concaveCount = 0;
        int convexCount = 0;
        double concaveChanceSum = 0.0;
        double convexChanceSum = 0.0;
        for (int z = -128; z < 128; z++) {
            for (int x = -128; x < 128; x++) {
                double pConcave = driftField.chance(x, z, 0.12, 0.75);
                double pConvex = driftField.chance(x, z, 0.12, -0.75);
                assertTrue(pConcave > pConvex, "Concave hollow chance must exceed convex crest chance");
                concaveChanceSum += pConcave;
                convexChanceSum += pConvex;
                if (driftField.flower(x, z, 0.12, 0.75) != MeadowPatches.NONE) concaveCount++;
                if (driftField.flower(x, z, 0.12, -0.75) != MeadowPatches.NONE) convexCount++;

                double baseHue = driftField.hue(x, z);
                double shiftedHue = driftField.hue(x, z, 1.0);
                double diff = Math.abs(shiftedHue - baseHue);
                double cyclicDiff = Math.min(diff, MeadowPatches.SPECIES - diff);
                assertTrue(cyclicDiff <= 0.18 + 1e-9, "Hue shift must stay within +/-0.18, got " + cyclicDiff);
            }
        }
        assertTrue(concaveCount > convexCount * 1.35,
            "Concave hollow flower count must meaningfully exceed convex crest: "
                + concaveCount + " vs " + convexCount);
        assertTrue(concaveChanceSum > convexChanceSum * 1.4,
            "Concave hollow probability mass must exceed convex crest");

        // 4. Overall budget across balanced hollowCue stays within +/-12% of baseline.
        for (double density : new double[]{0.25, 1.0, 3.0}) {
            double baseProb = 0.0;
            double modProb = 0.0;
            int baseCount = 0;
            int modCount = 0;
            for (long seed : seeds) {
                MeadowPatches field = new MeadowPatches(seed, density, true);
                for (int z = -128; z <= 128; z += 2) {
                    for (int x = -128; x <= 128; x += 2) {
                        double slope = 0.36 * (x + 128) / 256.0;
                        double cue = Math.sin(x * 0.05) * Math.cos(z * 0.05);
                        baseProb += field.chance(x, z, slope);
                        modProb += field.chance(x, z, slope, cue);
                        if (field.flower(x, z, slope) != MeadowPatches.NONE) baseCount++;
                        if (field.flower(x, z, slope, cue) != MeadowPatches.NONE) modCount++;
                    }
                }
            }
            assertEquals(1.0, modProb / baseProb, 0.12,
                "Balanced hollowCue probability budget drifted beyond +/-12% at density=" + density);
            assertEquals(1.0, (double) modCount / baseCount, 0.12,
                "Balanced hollowCue flower count drifted beyond +/-12% at density=" + density);
        }

        // 5. Real terrain checks on CONTROL_SEED with water_wind_traces=1:
        //    (a) A05 flat calm control (200, -1360) retains generous open grass (< 12% flower coverage).
        //    (b) Real gentle-slope hollows yield higher cue & flower probability than convex ridge crests.
        //    (c) Soggy shore/marsh margins taper flowers back down.
        TerrainSettings enabled = overworldSettings().withOption(WorldOption.WATER_WIND_TRACES, 1);
        TerrainEngine engine = new TerrainEngine(CONTROL_SEED, enabled);
        MeadowPatches overworldPatches = new MeadowPatches(CONTROL_SEED, 1.0, true);

        int a05Eligible = 0;
        int a05Flowers = 0;
        for (int dz = -32; dz < 32; dz++) {
            for (int dx = -32; dx < 32; dx++) {
                int bx = A05_X + dx;
                int bz = A05_Z + dz;
                TerrainEngine.Column col = engine.sample(bx, bz);
                if (col.height() <= col.waterLevel() || col.slope() > 0.46) continue;
                if (!isMeadowBiome(col.biome())) continue;
                a05Eligible++;
                double cue = MeadowFlowers.hollowCue(engine, bx, bz, col);
                assertTrue(cue >= -1.0 && cue <= 1.0);
                if (overworldPatches.flower(bx, bz, col.slope(), cue) != MeadowPatches.NONE) {
                    a05Flowers++;
                }
            }
        }
        assertTrue(a05Eligible >= 256, "Expected open meadow/plains patch around A05, got " + a05Eligible);
        double a05Coverage = (double) a05Flowers / a05Eligible;
        assertTrue(a05Coverage < 0.12,
            "Flat calm A05 control must retain generous open grass (< 12% flowers), got " + a05Coverage);

        ExplorationSpawnRanker.Result origin = ExplorationSpawnRanker.rank(engine, TerrainEngine.SEA_LEVEL);
        int realConcaveN = 0;
        int realConvexN = 0;
        double realConcaveCue = 0.0;
        double realConvexCue = 0.0;
        double realConcaveChance = 0.0;
        double realConvexChance = 0.0;
        for (int dz = -320; dz <= 320; dz += 8) {
            for (int dx = -320; dx <= 320; dx += 8) {
                int bx = origin.blockX() + dx;
                int bz = origin.blockZ() + dz;
                TerrainEngine.Column col = engine.sample(bx, bz);
                if (col.waterLevel() >= col.height()) continue;
                if (col.slope() < 0.05 || col.slope() > 0.30) continue;
                if (col.lakeShoreline() > 0.25 || col.riverInfluence() > 0.35) continue;
                double avg4 = 0.25 * (
                    engine.sample(bx + 6, bz).height() + engine.sample(bx - 6, bz).height()
                    + engine.sample(bx, bz + 6).height() + engine.sample(bx, bz - 6).height()
                );
                double laplacian = avg4 - col.height();
                double cue = MeadowFlowers.hollowCue(engine, bx, bz, col);
                double p = overworldPatches.chance(bx, bz, col.slope(), cue);
                if (laplacian >= 0.5) {
                    realConcaveN++;
                    realConcaveCue += cue;
                    realConcaveChance += p;
                } else if (laplacian <= -0.5) {
                    realConvexN++;
                    realConvexCue += cue;
                    realConvexChance += p;
                }
            }
        }
        assertTrue(realConcaveN > 10 && realConvexN > 10,
            "Expected both gentle concave hollows (" + realConcaveN + ") and convex crests (" + realConvexN + ")");
        assertTrue(realConcaveCue / realConcaveN > realConvexCue / realConvexN,
            "Real concave hollows must have higher hollowCue than convex crests");
        assertTrue(realConcaveChance / realConcaveN > realConvexChance / realConvexN,
            "Real concave hollows must have higher flower probability than convex crests");

        // Soggy lake/river margins must pull hollowCue negative.
        TerrainEngine.Column sampleCol = engine.sample(A05_X, A05_Z);
        TerrainEngine.Column soggyLake = new TerrainEngine.Column(
            sampleCol.height(), sampleCol.waterLevel(), sampleCol.biome(), sampleCol.temperature(),
            sampleCol.humidity(), 0.10, 0.0, 0.2, 0.55, false, sampleCol.strataOffset(),
            sampleCol.mineral(), sampleCol.fold(), 0, 0.0, 0.0, sampleCol.ecotone(),
            sampleCol.dryLandscape(), sampleCol.redSediments(), sampleCol.weatheredSlope(),
            sampleCol.deposition(), sampleCol.lakeFlora(), sampleCol.underground(), false,
            sampleCol.hydraulicHead(), sampleCol.coastalDrop()
        );
        TerrainEngine.Column soggyRiver = new TerrainEngine.Column(
            sampleCol.height(), sampleCol.waterLevel(), sampleCol.biome(), sampleCol.temperature(),
            sampleCol.humidity(), 0.10, 0.75, 0.0, 0.0, false, sampleCol.strataOffset(),
            sampleCol.mineral(), sampleCol.fold(), 0, 0.0, 0.0, sampleCol.ecotone(),
            sampleCol.dryLandscape(), sampleCol.redSediments(), sampleCol.weatheredSlope(),
            sampleCol.deposition(), sampleCol.lakeFlora(), sampleCol.underground(), false,
            sampleCol.hydraulicHead(), sampleCol.coastalDrop()
        );
        assertTrue(MeadowFlowers.hollowCue(engine, A05_X, A05_Z, soggyLake) < -0.25,
            "Soggy lake shoreline (> 0.35) must taper flowers back down");
        assertTrue(MeadowFlowers.hollowCue(engine, A05_X, A05_Z, soggyRiver) < -0.25,
            "Soggy river margin (> 0.55) must taper flowers back down");

        // 6. Zero chunk-boundary discontinuity across x = 15/16 and z = -1/0 (and all 16-block chunk borders).
        double[] dp = new double[2];
        double[] dh = new double[2];
        int[] counts = new int[2];
        for (int z = -160; z < 160; z++) {
            for (int x = -160; x < 160; x++) {
                double cueHere = Math.sin(x * 0.04) * Math.cos(z * 0.04);
                double pHere = driftField.chance(x, z, 0.14, cueHere);
                double hHere = driftField.hue(x, z, cueHere);
                for (int axis = 0; axis <= 1; axis++) {
                    int bin = Math.floorMod(axis == 0 ? x : z, 16) == 0 ? 1 : 0;
                    int u = x - 1 + axis;
                    int v = z - axis;
                    double cuePrev = Math.sin(u * 0.04) * Math.cos(v * 0.04);
                    dp[bin] += Math.abs(pHere - driftField.chance(u, v, 0.14, cuePrev));
                    double diffH = Math.abs(hHere - driftField.hue(u, v, cuePrev));
                    dh[bin] += Math.min(diffH, MeadowPatches.SPECIES - diffH);
                    counts[bin]++;
                }
            }
        }
        assertEquals(1.0, (dp[1] / counts[1]) / (dp[0] / counts[0]), 0.12,
            "Chunk-boundary density step must match interior step with zero seam");
        assertEquals(1.0, (dh[1] / counts[1]) / (dh[0] / counts[0]), 0.12,
            "Chunk-boundary hue step must match interior step with zero seam");

        // Explicit chunk-order invariance & continuity right across x = 15/16 and z = -1/0.
        TerrainEngine forwardEngine = new TerrainEngine(CONTROL_SEED, enabled);
        TerrainEngine reverseEngine = new TerrainEngine(CONTROL_SEED, enabled);
        for (int z = -64; z < 64; z++) {
            for (int x = 14; x <= 17; x++) {
                TerrainEngine.Column cFwd = forwardEngine.sample(x, z);
                double cueFwd = MeadowFlowers.hollowCue(forwardEngine, x, z, cFwd);
                int fFwd = overworldPatches.flower(x, z, cFwd.slope(), cueFwd);

                int rx = 31 - x;
                int rz = -1 - z;
                TerrainEngine.Column cRev = reverseEngine.sample(rx, rz);
                double cueRev = MeadowFlowers.hollowCue(reverseEngine, rx, rz, cRev);
                assertEquals(cueRev, MeadowFlowers.hollowCue(forwardEngine, rx, rz, forwardEngine.sample(rx, rz)),
                    "hollowCue must be identical regardless of chunk sampling order");
                assertEquals(fFwd, overworldPatches.flower(x, z, cFwd.slope(), cueFwd));
            }
        }
        for (int x = -64; x < 64; x++) {
            for (int z = -2; z <= 1; z++) {
                TerrainEngine.Column cFwd = forwardEngine.sample(x, z);
                TerrainEngine.Column cRev = reverseEngine.sample(x, z);
                double cueFwd = MeadowFlowers.hollowCue(forwardEngine, x, z, cFwd);
                double cueRev = MeadowFlowers.hollowCue(reverseEngine, x, z, cRev);
                assertEquals(cueFwd, cueRev, "hollowCue across z=-1/0 must be strictly deterministic");
                assertEquals(
                    overworldPatches.flower(x, z, cFwd.slope(), cueFwd),
                    overworldPatches.flower(x, z, cRev.slope(), cueRev)
                );
            }
        }

        double[] boundaryDeltaX = new double[2];
        int[] boundaryCountX = new int[2];
        double[] boundaryDeltaZ = new double[2];
        int[] boundaryCountZ = new int[2];
        for (long seed : seeds) {
            MeadowPatches field = new MeadowPatches(seed, 1.0, true);
            for (int z = -192; z < 192; z++) {
                double c14 = Math.sin(14 * 0.04) * Math.cos(z * 0.04);
                double c15 = Math.sin(15 * 0.04) * Math.cos(z * 0.04);
                double c16 = Math.sin(16 * 0.04) * Math.cos(z * 0.04);
                double c17 = Math.sin(17 * 0.04) * Math.cos(z * 0.04);
                double p14 = field.chance(14, z, 0.14, c14);
                double p15 = field.chance(15, z, 0.14, c15);
                double p16 = field.chance(16, z, 0.14, c16);
                double p17 = field.chance(17, z, 0.14, c17);
                boundaryDeltaX[0] += Math.abs(p15 - p14) + Math.abs(p17 - p16);
                boundaryCountX[0] += 2;
                boundaryDeltaX[1] += Math.abs(p16 - p15);
                boundaryCountX[1] += 1;
            }
            for (int x = -192; x < 192; x++) {
                double cm2 = Math.sin(x * 0.04) * Math.cos(-2 * 0.04);
                double cm1 = Math.sin(x * 0.04) * Math.cos(-1 * 0.04);
                double c0 = Math.sin(x * 0.04) * Math.cos(0.0);
                double c1 = Math.sin(x * 0.04) * Math.cos(1 * 0.04);
                double pm2 = field.chance(x, -2, 0.14, cm2);
                double pm1 = field.chance(x, -1, 0.14, cm1);
                double p0 = field.chance(x, 0, 0.14, c0);
                double p1 = field.chance(x, 1, 0.14, c1);
                boundaryDeltaZ[0] += Math.abs(pm1 - pm2) + Math.abs(p1 - p0);
                boundaryCountZ[0] += 2;
                boundaryDeltaZ[1] += Math.abs(p0 - pm1);
                boundaryCountZ[1] += 1;
            }
        }
        assertEquals(1.0, (boundaryDeltaX[1] / boundaryCountX[1]) / (boundaryDeltaX[0] / boundaryCountX[0]), 0.12,
            "No discontinuity allowed across x = 15/16 chunk boundary");
        assertEquals(1.0, (boundaryDeltaZ[1] / boundaryCountZ[1]) / (boundaryDeltaZ[0] / boundaryCountZ[0]), 0.12,
            "No discontinuity allowed across z = -1/0 chunk boundary");
    }
}
