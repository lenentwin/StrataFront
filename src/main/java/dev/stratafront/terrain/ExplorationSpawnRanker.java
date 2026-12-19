package dev.stratafront.terrain;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

/**
 * Pure, deterministic, stateless spawn ranker ("exploration start") gated behind
 * {@link WorldOption#WATER_WIND_TRACES} when {@link WorldOption#SPAWN_CUSTOM} is off.
 *
 * <p>Collects top dry land candidates from the legacy 192-block ring grid, scores them in a
 * coarse Stage 1 pass (9x9 buildable pad, 8 cardinal/diagonal landmark rays at 96/160/224 blocks,
 * two distinct exploration directions, gentle non-punitive timber likelihood), and refines the
 * top 2 finalists in Stage 2 (5x5 sub-grid pad verification + 16-block walkable path continuity)
 * under a strict {@link TerrainEngine#sample(int, int)} operation budget.
 */
public final class ExplorationSpawnRanker {
    public static final int MAX_OPS = 260;

    private static final int GRID_STEP = 192;
    private static final int MAX_RING = 24;
    private static final int MIN_CANDIDATES = 4;
    private static final int MAX_CANDIDATES = 6;
    private static final int PAD_RADIUS = 4;
    private static final int PAD_MAX_SPREAD = 2;
    private static final double PAD_MAX_SLOPE = 0.24;
    private static final int[] RAY_DISTANCES = {96, 160, 224};
    private static final int PATH_STEP = 16;
    private static final int PATH_MAX_DH = 14;
    private static final int STAGE1_OPS_PER_CANDIDATE = 32; // 8 coarse pad + 8 * 3 ray samples
    private static final int STAGE2_MAX_OPS_RESERVE = 54;   // 2 * (16 fine pad + <=11 path steps)

    private static final double INV_SQRT2 = Math.sqrt(0.5);
    private static final double[] RAY_DX = {1, INV_SQRT2, 0, -INV_SQRT2, -1, -INV_SQRT2, 0, INV_SQRT2};
    private static final double[] RAY_DZ = {0, -INV_SQRT2, -1, -INV_SQRT2, 0, INV_SQRT2, 1, INV_SQRT2};

    private static final int MASK_WATER = 1 << 0;
    private static final int MASK_COAST = 1 << 1;
    private static final int MASK_RIDGE = 1 << 2;
    private static final int MASK_VALLEY = 1 << 3;
    private static final int MASK_EDGE = 1 << 4;

    private static final Comparator<Candidate> CANDIDATE_ORDER = Comparator
        .comparingDouble(Candidate::baseScore).reversed()
        .thenComparingInt(Candidate::ring)
        .thenComparingInt(Candidate::gridZ)
        .thenComparingInt(Candidate::gridX);

    private static final Comparator<Stage1Eval> STAGE1_ORDER = Comparator
        .comparingDouble(Stage1Eval::stage1Score).reversed()
        .thenComparing(Stage1Eval::candidate, CANDIDATE_ORDER);

    private static final Comparator<Stage2Eval> STAGE2_ORDER = Comparator
        .comparingDouble(Stage2Eval::finalScore).reversed()
        .thenComparing(Stage2Eval::stage1, STAGE1_ORDER);

    private ExplorationSpawnRanker() {
    }

    public record Result(
        int blockX,
        int blockZ,
        int baseX,
        int baseZ,
        int opsUsed,
        boolean buildablePad,
        boolean hasReachableLandmark,
        boolean twoDirections,
        BiomeKind biome,
        boolean fallback
    ) {}

    /** True only when manual spawn is off and Water &amp; Wind Traces is explicitly enabled. */
    public static boolean shouldRank(TerrainSettings settings) {
        return settings != null
            && settings.option(WorldOption.SPAWN_CUSTOM) < 0.5
            && settings.waterWindTracesEnabled();
    }

    public static Result rank(TerrainEngine terrain, int seaLevel) {
        return rank(terrain, seaLevel, MAX_OPS);
    }

    public static Result rank(TerrainEngine terrain, int seaLevel, int maxOps) {
        Objects.requireNonNull(terrain, "terrain");
        if (maxOps < 1) {
            throw new IllegalArgumentException("maxOps must be >= 1, got " + maxOps);
        }

        Sampler sampler = new Sampler(terrain, maxOps);
        List<Candidate> candidates = new ArrayList<>(16);

        TerrainEngine.Column originCol = null;
        int legacyX = 0;
        int legacyZ = 0;
        double legacyBestScore = Double.NEGATIVE_INFINITY;
        boolean legacyDone = false;
        int extraRingLimit = -1;

        for (int ring = 0; ring <= MAX_RING; ring++) {
            for (int z = -ring; z <= ring; z++) {
                for (int x = -ring; x <= ring; x++) {
                    if (Math.max(Math.abs(x), Math.abs(z)) != ring) continue;
                    int bx = x * GRID_STEP;
                    int bz = z * GRID_STEP;
                    TerrainEngine.Column col = sampler.sample(bx, bz);
                    if (col == null) break;
                    if (ring == 0) originCol = col;
                    if (col.waterLevel() >= col.height() || col.height() < seaLevel + 4) continue;
                    double score = -ring * 0.6 - Math.abs(col.height() - 105) / 55.0 - col.slope() * 4.0;
                    candidates.add(new Candidate(bx, bz, ring, x, z, score, col));
                    if (!legacyDone && score > legacyBestScore) {
                        legacyBestScore = score;
                        legacyX = bx;
                        legacyZ = bz;
                    }
                }
                if (sampler.exhausted()) break;
            }
            if (sampler.exhausted()) break;
            if (!legacyDone && legacyBestScore > -2.0 - ring * 0.6) {
                legacyDone = true;
                if (candidates.size() >= MIN_CANDIDATES || ring >= MAX_RING) {
                    break;
                }
                int nextRingOps = (ring + 1) * 8;
                if (sampler.remaining() < nextRingOps + 64) {
                    break;
                }
                extraRingLimit = ring + 1;
            } else if (legacyDone && ring >= extraRingLimit) {
                break;
            }
        }

        if (candidates.isEmpty()) {
            BiomeKind biome = originCol != null ? terrain.surfaceBiome(0, 0, originCol) : BiomeKind.OCEAN;
            return new Result(0, 0, 0, 0, sampler.ops(), false, false, false, biome, true);
        }

        candidates.sort(CANDIDATE_ORDER);
        Candidate fallbackCandidate = candidates.getFirst();
        if (!legacyDone) {
            legacyX = fallbackCandidate.bx();
            legacyZ = fallbackCandidate.bz();
        }
        if (sampler.exhausted()) {
            return fallbackResult(terrain, fallbackCandidate, null, legacyX, legacyZ, sampler.ops());
        }

        int stage1Budget = sampler.remaining() - STAGE2_MAX_OPS_RESERVE;
        int affordable = stage1Budget / STAGE1_OPS_PER_CANDIDATE;
        int stage1Count = Math.min(candidates.size(), Math.clamp(affordable, 2, MAX_CANDIDATES));

        List<Stage1Eval> stage1Evals = new ArrayList<>(stage1Count);
        Stage1Eval fallbackEval = null;
        for (int i = 0; i < stage1Count; i++) {
            Stage1Eval eval = evaluateStage1(terrain, sampler, candidates.get(i), seaLevel);
            if (eval == null) {
                return fallbackResult(terrain, fallbackCandidate, fallbackEval, legacyX, legacyZ, sampler.ops());
            }
            if (i == 0) fallbackEval = eval;
            stage1Evals.add(eval);
        }

        stage1Evals.sort(STAGE1_ORDER);
        int finalistCount = Math.min(2, stage1Evals.size());
        Stage2Eval winner = null;
        for (int i = 0; i < finalistCount; i++) {
            Stage2Eval refined = refineStage2(terrain, sampler, stage1Evals.get(i), seaLevel);
            if (refined == null) {
                return fallbackResult(terrain, fallbackCandidate, fallbackEval, legacyX, legacyZ, sampler.ops());
            }
            if (winner == null || STAGE2_ORDER.compare(refined, winner) < 0) {
                winner = refined;
            }
        }

        Candidate winCand = winner.stage1().candidate();
        BiomeKind winBiome = terrain.surfaceBiome(winCand.bx(), winCand.bz(), winCand.column());
        return new Result(
            winCand.bx(),
            winCand.bz(),
            legacyX,
            legacyZ,
            sampler.ops(),
            winner.finePadOk(),
            winner.hasReachableLandmark(),
            winner.stage1().twoDirections(),
            winBiome,
            false
        );
    }

    private static Result fallbackResult(TerrainEngine terrain, Candidate fallbackCandidate, Stage1Eval eval,
                                         int legacyX, int legacyZ, int opsUsed) {
        BiomeKind biome = terrain.surfaceBiome(fallbackCandidate.bx(), fallbackCandidate.bz(), fallbackCandidate.column());
        boolean pad = eval != null && eval.coarsePadOk();
        boolean landmark = eval != null && eval.bestLandmarkRay() >= 0;
        boolean twoDirs = eval != null && eval.twoDirections();
        return new Result(
            fallbackCandidate.bx(),
            fallbackCandidate.bz(),
            legacyX,
            legacyZ,
            opsUsed,
            pad,
            landmark,
            twoDirs,
            biome,
            true
        );
    }

    private static Stage1Eval evaluateStage1(TerrainEngine terrain, Sampler sampler, Candidate cand, int seaLevel) {
        TerrainEngine.Column origin = cand.column();
        int originH = origin.height();
        BiomeKind originBiome = terrain.surfaceBiome(cand.bx(), cand.bz(), origin);
        BiomeKind originContrastBiome = RegionalBiomes.isRegionalBiome(originBiome) ? origin.biome() : originBiome;
        boolean aridOrigin = isAridBiome(originBiome);

        // Coarse 9x9 buildable pad check across [-4, 0, +4] x [-4, 0, +4] (center already sampled).
        int minH = originH;
        int maxH = originH;
        double maxSlope = origin.slope();
        int wetCount = 0;
        boolean lavaHit = isActiveLava(terrain, cand.bx(), cand.bz(), origin);

        for (int dz = -PAD_RADIUS; dz <= PAD_RADIUS; dz += PAD_RADIUS) {
            for (int dx = -PAD_RADIUS; dx <= PAD_RADIUS; dx += PAD_RADIUS) {
                if (dx == 0 && dz == 0) continue;
                int px = cand.bx() + dx;
                int pz = cand.bz() + dz;
                TerrainEngine.Column col = sampler.sample(px, pz);
                if (col == null) return null;
                if (col.waterLevel() >= col.height() || col.height() < seaLevel + 1) {
                    wetCount++;
                }
                if (isActiveLava(terrain, px, pz, col)) {
                    lavaHit = true;
                }
                if (col.height() < minH) minH = col.height();
                if (col.height() > maxH) maxH = col.height();
                if (col.slope() > maxSlope) maxSlope = col.slope();
            }
        }
        int padSpread = maxH - minH;
        boolean coarsePadOk = wetCount == 0 && !lavaHit && padSpread <= PAD_MAX_SPREAD && maxSlope <= PAD_MAX_SLOPE;

        // 8 cardinal/diagonal landmark rays at 96, 160, 224 blocks.
        TerrainEngine.Column[][] rayCols = new TerrainEngine.Column[8][RAY_DISTANCES.length];
        int[] rayMasks = new int[8];
        int[] rayFirstStep = {-1, -1, -1, -1, -1, -1, -1, -1};
        int timberHits = isTimberBiome(originBiome) ? 1 : 0;

        for (int dir = 0; dir < 8; dir++) {
            double dxUnit = RAY_DX[dir];
            double dzUnit = RAY_DZ[dir];
            for (int s = 0; s < RAY_DISTANCES.length; s++) {
                int dist = RAY_DISTANCES[s];
                int px = cand.bx() + (int) Math.round(dist * dxUnit);
                int pz = cand.bz() + (int) Math.round(dist * dzUnit);
                TerrainEngine.Column col = sampler.sample(px, pz);
                if (col == null) return null;
                rayCols[dir][s] = col;

                int mask = classifyLandmark(terrain, px, pz, col, originH, originContrastBiome, aridOrigin);
                if (mask != 0) {
                    rayMasks[dir] |= mask;
                    if (rayFirstStep[dir] < 0) {
                        rayFirstStep[dir] = s;
                    }
                }
                if (s <= 1 && col.waterLevel() < col.height()) {
                    BiomeKind sampleBiome = terrain.surfaceBiome(px, pz, col);
                    if (isTimberBiome(sampleBiome)) {
                        timberHits++;
                    }
                }
            }
        }

        // Check two distinct exploration directions (>= 90 deg apart, distinct landmark categories).
        boolean twoDirections = false;
        outer:
        for (int a = 0; a < 8; a++) {
            if (rayMasks[a] == 0) continue;
            for (int b = a + 2; b < 8; b++) {
                if (rayMasks[b] == 0) continue;
                int diff = b - a;
                if (Math.min(diff, 8 - diff) < 2) continue;
                if (rayMasks[a] != rayMasks[b] || Integer.bitCount(rayMasks[a]) >= 2) {
                    twoDirections = true;
                    break outer;
                }
            }
        }

        // Select the cleanest, most walkable landmark ray for Stage 2 path continuity verification.
        int bestRay = -1;
        int bestStep = -1;
        double bestRayScore = Double.NEGATIVE_INFINITY;
        for (int dir = 0; dir < 8; dir++) {
            int step = rayFirstStep[dir];
            if (step < 0) continue;
            double score = scoreLandmarkRay(terrain, cand.bx(), cand.bz(), dir, step, rayCols[dir], rayMasks[dir], originH);
            if (score > bestRayScore) {
                bestRayScore = score;
                bestRay = dir;
                bestStep = step;
            }
        }

        double padScore;
        if (coarsePadOk) {
            padScore = 1.15 + 0.05 * (PAD_MAX_SPREAD - padSpread);
        } else if (wetCount == 0 && !lavaHit && padSpread <= 4 && maxSlope <= 0.34) {
            padScore = 0.35;
        } else if (wetCount > 0 || lavaHit) {
            padScore = -0.85;
        } else {
            padScore = -0.20;
        }

        double landmarkScore = bestRay >= 0 ? (0.85 + (bestStep <= 1 ? 0.08 : 0.0)) : 0.0;
        double twoDirScore = twoDirections ? 0.35 : 0.0;
        double timberScore = timberHits > 0 ? 0.18 : (aridOrigin && bestRay >= 0 ? 0.12 : 0.0);

        double stage1Score = cand.baseScore() + padScore + landmarkScore + twoDirScore + timberScore;
        TerrainEngine.Column[] bestRayCols = bestRay >= 0 ? rayCols[bestRay] : null;

        return new Stage1Eval(
            cand,
            stage1Score,
            coarsePadOk,
            minH,
            maxH,
            maxSlope,
            bestRay,
            bestStep,
            bestRayCols,
            twoDirections
        );
    }

    private static Stage2Eval refineStage2(TerrainEngine terrain, Sampler sampler, Stage1Eval stage1, int seaLevel) {
        Candidate cand = stage1.candidate();

        // Fine 9x9 pad verification: 5x5 sub-grid across [-4..+4] step 2 (reusing the 9 coarse points).
        boolean finePadOk = stage1.coarsePadOk();
        if (finePadOk) {
            int minH = stage1.padMinH();
            int maxH = stage1.padMaxH();
            double maxSlope = stage1.padMaxSlope();
            boolean ok = true;
            for (int dz = -PAD_RADIUS; dz <= PAD_RADIUS; dz += 2) {
                for (int dx = -PAD_RADIUS; dx <= PAD_RADIUS; dx += 2) {
                    if ((dx & 3) == 0 && (dz & 3) == 0) continue; // Already sampled in Stage 1 / ring scan.
                    int px = cand.bx() + dx;
                    int pz = cand.bz() + dz;
                    TerrainEngine.Column col = sampler.sample(px, pz);
                    if (col == null) return null;
                    if (col.waterLevel() >= col.height() || col.height() < seaLevel + 1
                        || isActiveLava(terrain, px, pz, col)) {
                        ok = false;
                    }
                    if (col.height() < minH) minH = col.height();
                    if (col.height() > maxH) maxH = col.height();
                    if (col.slope() > maxSlope) maxSlope = col.slope();
                }
            }
            finePadOk = ok && (maxH - minH) <= PAD_MAX_SPREAD && maxSlope <= PAD_MAX_SLOPE;
        }

        // Natural walkable path continuity along the winning landmark ray (16-block steps, |dh| <= 14).
        boolean hasReachableLandmark = false;
        if (stage1.bestLandmarkRay() >= 0) {
            int dir = stage1.bestLandmarkRay();
            int targetDist = RAY_DISTANCES[stage1.bestLandmarkStep()];
            TerrainEngine.Column[] known = stage1.bestRayCols();
            double dxUnit = RAY_DX[dir];
            double dzUnit = RAY_DZ[dir];
            int prevY = cand.column().height();
            boolean walkable = true;

            for (int dist = PATH_STEP; dist <= targetDist; dist += PATH_STEP) {
                int px = cand.bx() + (int) Math.round(dist * dxUnit);
                int pz = cand.bz() + (int) Math.round(dist * dzUnit);
                TerrainEngine.Column col;
                if (dist == RAY_DISTANCES[0]) {
                    col = known[0];
                } else if (dist == RAY_DISTANCES[1]) {
                    col = known[1];
                } else if (dist == RAY_DISTANCES[2]) {
                    col = known[2];
                } else {
                    col = sampler.sample(px, pz);
                    if (col == null) return null;
                }

                if (isActiveLava(terrain, px, pz, col)) {
                    walkable = false;
                    break;
                }
                int surfaceY = surfaceElevation(col);
                if (dist < targetDist) {
                    if (isDeepOcean(col) || Math.abs(surfaceY - prevY) > PATH_MAX_DH) {
                        walkable = false;
                        break;
                    }
                } else if (col.coastalDrop() < 14.0 && Math.abs(surfaceY - prevY) > PATH_MAX_DH) {
                    walkable = false;
                    break;
                }
                prevY = surfaceY;
            }
            hasReachableLandmark = walkable;
        }

        double finalScore = stage1.stage1Score();
        if (finePadOk) {
            finalScore += 0.15;
        } else if (stage1.coarsePadOk()) {
            finalScore -= 0.75;
        }
        if (stage1.bestLandmarkRay() >= 0) {
            finalScore += hasReachableLandmark ? 0.30 : -0.55;
        }

        return new Stage2Eval(stage1, finalScore, finePadOk, hasReachableLandmark);
    }

    private static double scoreLandmarkRay(TerrainEngine terrain, int originX, int originZ, int dir, int step,
                                           TerrainEngine.Column[] rayCols, int rayMask, int originH) {
        int targetDist = RAY_DISTANCES[step];
        TerrainEngine.Column target = rayCols[step];
        double score = (2 - step) * 0.25;
        if ((rayMask & (MASK_WATER | MASK_COAST | MASK_EDGE)) != 0) {
            score += 0.15;
        } else {
            score += 0.10;
        }
        double grade = Math.abs(surfaceElevation(target) - originH) / (double) targetDist;
        score -= 0.85 * grade;
        if (target.slope() > 0.55) {
            score -= 0.45 * (target.slope() - 0.55);
        }

        for (int k = 0; k < step; k++) {
            TerrainEngine.Column mid = rayCols[k];
            int px = originX + (int) Math.round(RAY_DISTANCES[k] * RAY_DX[dir]);
            int pz = originZ + (int) Math.round(RAY_DISTANCES[k] * RAY_DZ[dir]);
            if (isDeepOcean(mid) || isActiveLava(terrain, px, pz, mid)) {
                score -= 2.0;
            } else if (Math.abs(surfaceElevation(mid) - originH) > 48 || mid.slope() > 0.55) {
                score -= 0.6;
            }
        }
        return score;
    }

    private static int classifyLandmark(TerrainEngine terrain, int px, int pz, TerrainEngine.Column col,
                                        int originH, BiomeKind originBiome, boolean aridOrigin) {
        if (isActiveLava(terrain, px, pz, col)) return 0;
        int mask = 0;
        if (col.river() || col.lake() || col.waterfall()
            || col.riverInfluence() >= 0.45 || col.lakeShoreline() >= 0.35) {
            mask |= MASK_WATER;
        }
        BiomeKind biome = terrain.surfaceBiome(px, pz, col);
        if (col.coastalDrop() >= 14.0 || col.seaWater()
            || biome == BiomeKind.BEACH || biome == BiomeKind.STONY_SHORE
            || biome == BiomeKind.SEA_CLIFFS || biome == BiomeKind.WHITE_CLIFFS) {
            mask |= MASK_COAST;
        }
        int dh = col.height() - originH;
        if (dh >= 28 || col.slope() >= 0.42
            || (aridOrigin && (dh >= 16 || col.slope() >= 0.32
                || biome == BiomeKind.BRYCE_HOODOOS
                || biome == BiomeKind.BADLANDS
                || biome == BiomeKind.WOODED_BADLANDS))) {
            mask |= MASK_RIDGE;
        }
        if (dh <= -24 || (aridOrigin && dh <= -18)) {
            mask |= MASK_VALLEY;
        }
        BiomeKind contrastBiome = RegionalBiomes.isRegionalBiome(biome) ? col.biome() : biome;
        if (col.waterLevel() < col.height() && isDryLandContrastBiome(biome) && contrastBiome != originBiome) {
            mask |= MASK_EDGE;
        }
        return mask;
    }

    private static boolean isDryLandContrastBiome(BiomeKind biome) {
        return switch (biome) {
            case OCEAN, DEEP_OCEAN, FROZEN_OCEAN, RIVER, FROZEN_RIVER,
                 CORAL_ATOLL, BARRIER_REEF, ABYSSAL_OCEAN, VOLCANIC_OCEAN,
                 BEACH, STONY_SHORE, SEA_CLIFFS, WHITE_CLIFFS, VOLCANIC_CALDERA -> false;
            default -> true;
        };
    }

    private static boolean isAridBiome(BiomeKind biome) {
        return switch (biome) {
            case DESERT, BADLANDS, WOODED_BADLANDS, BRYCE_HOODOOS, SAVANNA, DESERT_OASIS,
                 TALLGRASS_SAVANNA, MEDITERRANEAN_SCRUBLAND -> true;
            default -> false;
        };
    }

    private static boolean isTimberBiome(BiomeKind biome) {
        return switch (biome) {
            case FOREST, BIRCH_FOREST, DARK_FOREST, FLOWER_FOREST,
                 TAIGA, OLD_GROWTH_PINE_TAIGA, SNOWY_TAIGA,
                 JUNGLE, BAMBOO_JUNGLE, SAVANNA, WOODED_BADLANDS,
                 TALLGRASS_SAVANNA, MEDITERRANEAN_SCRUBLAND, STEPPE, PRAIRIE,
                 CHERRY_GROVE, GROVE, SHIELD, YOSEMITE_VALLEY,
                 TSINGY_SPIRES, DESERT_OASIS, SWAMP, MANGROVE_SWAMP,
                 MEADOW, WHITE_CLIFFS, ALDER_CARR, LARCH_WOODLAND, DAPPLED_FOREST -> true;
            default -> false;
        };
    }

    private static boolean isDeepOcean(TerrainEngine.Column col) {
        return col.seaWater() && (col.waterLevel() - col.height()) >= 4;
    }

    private static boolean isActiveLava(TerrainEngine terrain, int x, int z, TerrainEngine.Column col) {
        if (col.biome() == BiomeKind.VOLCANIC_CALDERA && terrain.volcanoActiveLavaY(x, z) != TerrainEngine.NO_WATER) {
            return true;
        }
        return terrain.isVolcanoActiveAt(x, z)
            && (terrain.volcanoActiveLavaY(x, z) != TerrainEngine.NO_WATER || terrain.volcanoLavaChannelAt(x, z) > 0.35);
    }

    private static int surfaceElevation(TerrainEngine.Column col) {
        return col.waterLevel() > col.height() ? col.waterLevel() : col.height();
    }

    private static final class Sampler {
        private final TerrainEngine terrain;
        private final int maxOps;
        private int ops;
        private boolean exhausted;

        Sampler(TerrainEngine terrain, int maxOps) {
            this.terrain = terrain;
            this.maxOps = maxOps;
        }

        TerrainEngine.Column sample(int x, int z) {
            if (ops >= maxOps) {
                exhausted = true;
                return null;
            }
            ops++;
            return terrain.sample(x, z);
        }

        int ops() {
            return ops;
        }

        int remaining() {
            return maxOps - ops;
        }

        boolean exhausted() {
            return exhausted;
        }
    }

    private record Candidate(int bx, int bz, int ring, int gridX, int gridZ,
                             double baseScore, TerrainEngine.Column column) {}

    private record Stage1Eval(
        Candidate candidate,
        double stage1Score,
        boolean coarsePadOk,
        int padMinH,
        int padMaxH,
        double padMaxSlope,
        int bestLandmarkRay,
        int bestLandmarkStep,
        TerrainEngine.Column[] bestRayCols,
        boolean twoDirections
    ) {}

    private record Stage2Eval(
        Stage1Eval stage1,
        double finalScore,
        boolean finePadOk,
        boolean hasReachableLandmark
    ) {}
}
