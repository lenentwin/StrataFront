package dev.stratafront.terrain;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;

import static dev.stratafront.terrain.TerrainNoise.*;

/**
 * Surveyed abandoned river terrace and two-path bend ("chute") along a mature lowland or foothill river reach.
 * Coordinates use island sample-space ({@code island.originX + localX}, matching {@link Drainage} and
 * {@link RiverOxbow}); lengths, widths, and elevations use blocks.
 */
record RiverChute(
    double[] arcX,
    double[] arcZ,
    double[] arcS,
    double[] arcYold,
    double[] arcWater,
    double tStart,
    double tEnd,
    int side,
    double entryX,
    double entryZ,
    double exitX,
    double exitZ,
    double[] pocketU,
    double[] pocketHalfU,
    double[] pocketLat,
    double geologicalContact,
    double minX,
    double maxX,
    double minZ,
    double maxZ,
    double scale,
    double treadHalfWidth,
    double totalHalfWidth,
    double riverLengthBlocks,
    long seed
) {
    /** Hard cap on dry-terrace vertical adjustment (strictly within +/-2.0 blocks, avoiding ULP floor overshoot). */
    static final double MAX_DELTA = 1.98;

    private static final int ARC_SEGMENTS = 24;
    private static final int BENCH_START_IDX = 4;  // ~0.20 arc-length fraction
    private static final int BENCH_END_IDX = 20;   // ~0.80 arc-length fraction
    private static final double MIN_FLOW = 18.0;
    private static final double MIN_RIVER_LENGTH = 160.0;
    private static final double MAX_RIVER_LENGTH = 480.0;
    private static final double MAX_LONGITUDINAL_GRADE = 0.018;
    private static final double MIN_BEND = 0.10;
    private static final double MIN_RIVER_HALF_WIDTH = 12.0;
    private static final double MIN_SPACING_BLOCKS = 420.0;
    private static final double MIN_BENCH_DELTA = 4.0;
    private static final double MAX_BENCH_DELTA = 10.0;
    private static final double RAMP_IN = 0.20;
    private static final double RAMP_OUT = 0.80;
    private static final double TREAD_HALF_WIDTH = 2.25; // ~4.5-block flat-ish tread (3-5 blocks)
    private static final double APRON_WIDTH = 5.75;      // smooth inner/outer feathering
    private static final double TOTAL_HALF_WIDTH = TREAD_HALF_WIDTH + APRON_WIDTH;
    private static final double[] BENCH_RUN_FRACTIONS = {0.14, 0.24, 0.36, 0.52, 0.72};

    private static final ThreadLocal<double[]> PROJ_SCRATCH = ThreadLocal.withInitial(() -> new double[5]);

    RiverChute {
        Objects.requireNonNull(arcX, "arcX");
        Objects.requireNonNull(arcZ, "arcZ");
        Objects.requireNonNull(arcS, "arcS");
        Objects.requireNonNull(arcYold, "arcYold");
        Objects.requireNonNull(arcWater, "arcWater");
        Objects.requireNonNull(pocketU, "pocketU");
        Objects.requireNonNull(pocketHalfU, "pocketHalfU");
        Objects.requireNonNull(pocketLat, "pocketLat");
        if (arcX.length < 2 || arcZ.length != arcX.length || arcS.length != arcX.length
                || arcYold.length != arcX.length || arcWater.length != arcX.length) {
            throw new IllegalArgumentException("Inconsistent RiverChute arc arrays");
        }
        if (pocketU.length != pocketHalfU.length || pocketU.length != pocketLat.length) {
            throw new IllegalArgumentException("Inconsistent RiverChute pocket arrays");
        }
        arcX = arcX.clone();
        arcZ = arcZ.clone();
        arcS = arcS.clone();
        arcYold = arcYold.clone();
        arcWater = arcWater.clone();
        pocketU = pocketU.clone();
        pocketHalfU = pocketHalfU.clone();
        pocketLat = pocketLat.clone();
    }

    record SurveyStats(
        int candidates,
        int accepted,
        int rejectedFlat,
        int rejectedSteep,
        int rejectedShortOrSmall,
        int rejectedBuriedOrFall,
        int rejectedWaterOrLake,
        int rejectedOxbow,
        double surveyedRiverKm
    ) {
        static final SurveyStats EMPTY = new SurveyStats(0, 0, 0, 0, 0, 0, 0, 0, 0.0);

        int totalRejected() {
            return rejectedFlat + rejectedSteep + rejectedShortOrSmall
                + rejectedBuriedOrFall + rejectedWaterOrLake + rejectedOxbow;
        }

        double acceptedPerKm() {
            return surveyedRiverKm > 0.0 ? accepted / surveyedRiverKm : 0.0;
        }
    }

    record SurveyResult(List<RiverChute> chutes, SurveyStats stats) {
        static final SurveyResult EMPTY = new SurveyResult(List.of(), SurveyStats.EMPTY);
    }

    private enum RejectReason {
        NONE,
        FLAT,
        STEEP,
        WATER_OR_LAKE,
        OXBOW
    }

    private record LandingProbe(boolean ok, double offsetBlocks, double x, double z, double shaped, RejectReason reason) {
        private static LandingProbe fail(RejectReason reason) {
            return new LandingProbe(false, 0.0, 0.0, 0.0, 0.0, reason);
        }

        private static LandingProbe valid(double offsetBlocks, double x, double z, double shaped) {
            return new LandingProbe(true, offsetBlocks, x, z, shaped, RejectReason.NONE);
        }
    }

    private record CandidateFit(RiverChute chute, double score, RejectReason reason) {
        private static CandidateFit fail(RejectReason reason) {
            return new CandidateFit(null, Double.POSITIVE_INFINITY, reason);
        }
    }

    /**
     * Surveys mature river reaches on {@code island} for natural abandoned river terraces / two-path bends.
     * Anti-deadlock invariant: queries ONLY {@code island}, {@code reaches}, {@code drainage.channel},
     * {@code drainage.lakes}, and {@code oxbows}; never invokes {@link TerrainEngine#sample} or another cell.
     */
    static SurveyResult survey(Island island, RiverReach[] reaches, Drainage drainage, double scale,
                               List<RiverOxbow> oxbows) {
        if (island == null || reaches == null || reaches.length == 0 || drainage == null) {
            return SurveyResult.EMPTY;
        }
        List<RiverOxbow> safeOxbows = oxbows == null ? List.of() : oxbows;
        List<RiverChute> accepted = new ArrayList<>();
        double outer = drainage.outer();

        int candidates = 0;
        int rejectedFlat = 0;
        int rejectedSteep = 0;
        int rejectedShortOrSmall = 0;
        int rejectedBuriedOrFall = 0;
        int rejectedWaterOrLake = 0;
        int rejectedOxbow = 0;
        double surveyedRiverKm = 0.0;

        for (RiverReach reach : reaches) {
            if (reach == null) continue;
            double totalLength = reach.approxLengthBlocks();
            surveyedRiverKm += totalLength / 1000.0;
            candidates++;

            if (reach.delta != null) {
                rejectedWaterOrLake++;
                continue;
            }
            if (reach.waterfallSite() >= 0 || isReachBuried(reach)) {
                rejectedBuriedOrFall++;
                continue;
            }
            if (reach.flow < MIN_FLOW || totalLength < MIN_RIVER_LENGTH) {
                rejectedShortOrSmall++;
                continue;
            }

            // Trim small junction margins when reach length allows, otherwise use full reach.
            double endMargin = Math.min(0.06, 10.0 / Math.max(MIN_RIVER_LENGTH, totalLength));
            double tMin = Math.min(0.95, reach.start() + (1.0 - reach.start()) * endMargin);
            double tMax = Math.max(tMin, 1.0 - (1.0 - reach.start()) * endMargin);
            double usableLength = reach.arcLengthBlocks(tMin, tMax);
            if (usableLength < MIN_RIVER_LENGTH) {
                tMin = reach.start();
                tMax = 1.0;
                usableLength = totalLength;
            }

            // Locate peak bend curvature within the usable span.
            double peakBend = 0.0;
            double tApex = 0.5 * (tMin + tMax);
            for (int i = 1; i < 16; i++) {
                double t = lerp(tMin, tMax, i / 16.0);
                double curvature = reach.bankBend(t, reach.width(t), reach.directionX(t), reach.directionZ(t));
                if (Math.abs(curvature) > Math.abs(peakBend)) {
                    peakBend = curvature;
                    tApex = t;
                }
            }
            double apexWidth = reach.width(tApex) * scale;
            if (Math.abs(peakBend) < MIN_BEND || apexWidth < MIN_RIVER_HALF_WIDTH) {
                rejectedShortOrSmall++;
                continue;
            }

            // Select a sub-segment in [160, 480] blocks centered around the bend apex.
            double tStart = tMin;
            double tEnd = tMax;
            double segLen = usableLength;
            if (segLen > MAX_RIVER_LENGTH) {
                double targetLen = 420.0;
                double frac = clamp(targetLen / segLen, 0.25, 0.95);
                double halfSpan = 0.5 * frac * (tMax - tMin);
                tStart = clamp(tApex - halfSpan, tMin, tMax - 2.0 * halfSpan);
                tEnd = clamp(tStart + 2.0 * halfSpan, tMin, tMax);
                segLen = reach.arcLengthBlocks(tStart, tEnd);
                for (int shrink = 0; shrink < 3 && segLen > MAX_RIVER_LENGTH; shrink++) {
                    double ratio = 440.0 / segLen;
                    double mid = 0.5 * (tStart + tEnd);
                    double hs = 0.5 * (tEnd - tStart) * ratio;
                    tStart = clamp(mid - hs, tMin, tMax);
                    tEnd = clamp(mid + hs, tMin, tMax);
                    segLen = reach.arcLengthBlocks(tStart, tEnd);
                }
            }
            if (segLen < MIN_RIVER_LENGTH || segLen > MAX_RIVER_LENGTH) {
                rejectedShortOrSmall++;
                continue;
            }

            double wStart = reach.water(tStart);
            double wEnd = reach.water(tEnd);
            double midWater = reach.water(tApex);
            double grade = Math.abs(wStart - wEnd) / Math.max(1.0, segLen);
            if (grade > MAX_LONGITUDINAL_GRADE || hasSteepLocalDrop(reach, tStart, tEnd, scale)) {
                rejectedSteep++;
                continue;
            }
            if (midWater <= TerrainEngine.SEA_LEVEL + 0.5) {
                rejectedWaterOrLake++;
                continue;
            }
            if (midWater > 160.0) {
                rejectedSteep++;
                continue;
            }

            double apexWx = island.originX + reach.x(tApex);
            double apexWz = island.originZ + reach.z(tApex);
            if (island.inlandAt(apexWx, apexWz) < 0.02) {
                rejectedWaterOrLake++;
                continue;
            }
            if (island.height(apexWx, apexWz) - midWater > 42.0) {
                rejectedBuriedOrFall++;
                continue;
            }

            // Avoid creating a competing abandoned-channel loop next to an existing RiverOxbow.
            if (nearOxbow(apexWx, apexWz, scale, safeOxbows, 160.0, 260.0)) {
                rejectedOxbow++;
                continue;
            }

            double bendSign = peakBend >= 0.0 ? 1.0 : -1.0;
            CandidateFit bestSide = null;
            RejectReason outsideReason = RejectReason.WATER_OR_LAKE;
            RejectReason insideReason = RejectReason.WATER_OR_LAKE;

            for (int side : new int[]{-1, 1}) {
                CandidateFit fit = evaluateSide(island, drainage, reach, scale, outer,
                    tStart, tEnd, segLen, apexWidth, bendSign, side, safeOxbows);
                if (fit.chute() != null) {
                    if (bestSide == null || fit.score() < bestSide.score()) {
                        bestSide = fit;
                    }
                } else if (side == -1) {
                    outsideReason = fit.reason();
                } else {
                    insideReason = fit.reason();
                }
            }

            if (bestSide != null) {
                RiverChute candidate = bestSide.chute();
                if (isWellSpaced(candidate, accepted, scale)) {
                    accepted.add(candidate);
                }
                continue;
            }

            RejectReason combined = combineSideFailures(outsideReason, insideReason);
            switch (combined) {
                case FLAT -> rejectedFlat++;
                case STEEP -> rejectedSteep++;
                case OXBOW -> rejectedOxbow++;
                default -> rejectedWaterOrLake++;
            }
        }

        SurveyStats stats = new SurveyStats(
            candidates,
            accepted.size(),
            rejectedFlat,
            rejectedSteep,
            rejectedShortOrSmall,
            rejectedBuriedOrFall,
            rejectedWaterOrLake,
            rejectedOxbow,
            surveyedRiverKm
        );
        return new SurveyResult(List.copyOf(accepted), stats);
    }

    private static boolean isReachBuried(RiverReach reach) {
        double start = reach.start();
        for (int i = 0; i <= 10; i++) {
            double t = lerp(start, 1.0, i / 10.0);
            if (reach.tunnel(t) > 0.01) return true;
        }
        return false;
    }

    private static boolean hasSteepLocalDrop(RiverReach reach, double tStart, double tEnd, double scale) {
        final int steps = 8;
        double prevT = tStart;
        double prevW = reach.water(prevT);
        double prevX = reach.x(prevT);
        double prevZ = reach.z(prevT);
        for (int i = 1; i <= steps; i++) {
            double t = lerp(tStart, tEnd, (double) i / steps);
            double w = reach.water(t);
            double px = reach.x(t);
            double pz = reach.z(t);
            double run = Math.max(4.0, Math.hypot(px - prevX, pz - prevZ) * scale);
            if (Math.abs(w - prevW) > 0.032 * run) return true;
            prevW = w;
            prevX = px;
            prevZ = pz;
        }
        return false;
    }

    private static boolean nearOxbow(double wx, double wz, double scale, List<RiverOxbow> oxbows,
                                     double extraBlocks, double minBlocks) {
        for (int i = 0; i < oxbows.size(); i++) {
            RiverOxbow ox = oxbows.get(i);
            double limit = Math.max(minBlocks, ox.reach() + extraBlocks);
            double dist = Math.hypot(wx - ox.x(), wz - ox.z()) * scale;
            if (dist < limit) return true;
        }
        return false;
    }

    private static boolean insideAnyLake(Drainage drainage, double wx, double wz, double raw) {
        List<LakeBasins.Basin> basins = drainage.lakes().basins();
        for (int i = 0; i < basins.size(); i++) {
            if (basins.get(i).sample(wx, wz, raw).influence() > 0.0) return true;
        }
        return false;
    }

    private static boolean insideIslandMargin(Island island, double wx, double wz, double marginSample) {
        return wx > island.originX + marginSample
            && wx < island.originX + Island.SIZE - marginSample
            && wz > island.originZ + marginSample
            && wz < island.originZ + Island.SIZE - marginSample;
    }

    private static boolean isWellSpaced(RiverChute candidate, List<RiverChute> accepted, double scale) {
        double pad = 28.0 / scale;
        double midX = candidate.midX();
        double midZ = candidate.midZ();
        for (int i = 0; i < accepted.size(); i++) {
            RiverChute other = accepted.get(i);
            if (Math.hypot(midX - other.midX(), midZ - other.midZ()) * scale < MIN_SPACING_BLOCKS) {
                return false;
            }
            if (candidate.maxX + pad >= other.minX && candidate.minX - pad <= other.maxX
                    && candidate.maxZ + pad >= other.minZ && candidate.minZ - pad <= other.maxZ) {
                return false;
            }
        }
        return true;
    }

    private static RejectReason combineSideFailures(RejectReason outside, RejectReason inside) {
        if (outside == RejectReason.OXBOW || inside == RejectReason.OXBOW) return RejectReason.OXBOW;
        if (outside == RejectReason.FLAT && inside == RejectReason.FLAT) return RejectReason.FLAT;
        if (outside == RejectReason.STEEP && inside == RejectReason.STEEP) return RejectReason.STEEP;
        if (outside == RejectReason.FLAT && inside == RejectReason.WATER_OR_LAKE) return RejectReason.FLAT;
        if (inside == RejectReason.FLAT && outside == RejectReason.WATER_OR_LAKE) return RejectReason.FLAT;
        if (outside == RejectReason.STEEP && inside == RejectReason.WATER_OR_LAKE) return RejectReason.STEEP;
        if (inside == RejectReason.STEEP && outside == RejectReason.WATER_OR_LAKE) return RejectReason.STEEP;
        if (outside == RejectReason.FLAT || inside == RejectReason.FLAT) return outside;
        return RejectReason.WATER_OR_LAKE;
    }

    private static CandidateFit evaluateSide(Island island, Drainage drainage, RiverReach reach,
                                             double scale, double outer, double tStart, double tEnd,
                                             double segLen, double apexWidth, double bendSign, int side,
                                             List<RiverOxbow> oxbows) {
        double effStart = tStart;
        double effEnd = tEnd;
        LandingProbe entry = probeLanding(island, drainage, reach, scale, effStart, bendSign, side, oxbows);
        if (!entry.ok() && entry.reason() == RejectReason.WATER_OR_LAKE) {
            double shifted = lerp(effStart, effEnd, 0.10);
            if (reach.arcLengthBlocks(shifted, effEnd) >= MIN_RIVER_LENGTH) {
                LandingProbe retry = probeLanding(island, drainage, reach, scale, shifted, bendSign, side, oxbows);
                if (retry.ok()) {
                    entry = retry;
                    effStart = shifted;
                }
            }
        }
        if (!entry.ok()) return CandidateFit.fail(entry.reason());

        LandingProbe exit = probeLanding(island, drainage, reach, scale, effEnd, bendSign, side, oxbows);
        if (!exit.ok() && exit.reason() == RejectReason.WATER_OR_LAKE) {
            double shifted = lerp(effStart, effEnd, 0.90);
            if (reach.arcLengthBlocks(effStart, shifted) >= MIN_RIVER_LENGTH) {
                LandingProbe retry = probeLanding(island, drainage, reach, scale, shifted, bendSign, side, oxbows);
                if (retry.ok()) {
                    exit = retry;
                    effEnd = shifted;
                }
            }
        }
        if (!exit.ok()) return CandidateFit.fail(exit.reason());

        double effSegLen = (effStart == tStart && effEnd == tEnd) ? segLen : reach.arcLengthBlocks(effStart, effEnd);
        if (effSegLen < MIN_RIVER_LENGTH) return CandidateFit.fail(RejectReason.WATER_OR_LAKE);

        double localBankRun = Math.max(apexWidth * Math.max(0.25, outer - 1.0), 32.0);
        double maxExtra = Math.min(64.0, effSegLen * 0.22);

        CandidateFit best = null;
        int flatCount = 0;
        int steepCount = 0;
        int waterCount = 0;
        boolean hitOxbow = false;
        RejectReason midBandReason = RejectReason.WATER_OR_LAKE;

        for (int bIdx = 0; bIdx < BENCH_RUN_FRACTIONS.length; bIdx++) {
            double nominalExtra = clamp(BENCH_RUN_FRACTIONS[bIdx] * localBankRun, 8.0, maxExtra);
            CandidateFit fit = evaluateBenchArc(island, drainage, reach, scale, effStart, effEnd, effSegLen,
                bendSign, side, entry, exit, nominalExtra, oxbows);
            if (fit.chute() != null) {
                if (best == null || fit.score() < best.score()) {
                    best = fit;
                }
            } else {
                if (bIdx == 1) midBandReason = fit.reason();
                switch (fit.reason()) {
                    case OXBOW -> hitOxbow = true;
                    case FLAT -> flatCount++;
                    case STEEP -> steepCount++;
                    default -> waterCount++;
                }
            }
        }

        if (best != null) return best;
        if (hitOxbow) return CandidateFit.fail(RejectReason.OXBOW);
        if (flatCount >= 2 && flatCount >= steepCount) {
            return CandidateFit.fail(RejectReason.FLAT);
        }
        if (steepCount >= 2 || steepCount > waterCount) {
            return CandidateFit.fail(RejectReason.STEEP);
        }
        return CandidateFit.fail(midBandReason);
    }

    private static LandingProbe probeLanding(Island island, Drainage drainage, RiverReach reach,
                                             double scale, double t, double bendSign, int side,
                                             List<RiverOxbow> oxbows) {
        double cx = island.originX + reach.x(t);
        double cz = island.originZ + reach.z(t);
        double tx = reach.directionX(t);
        double tz = reach.directionZ(t);
        double speed = Math.hypot(tx, tz);
        if (speed < 1e-6) return LandingProbe.fail(RejectReason.WATER_OR_LAKE);
        double nx = (-tz / speed) * bendSign * side;
        double nz = (tx / speed) * bendSign * side;
        double waterY = reach.water(t);
        double widthBlocks = reach.width(t) * scale;
        double marginSample = 44.0 / scale;

        double rMin = Math.max(1.0, widthBlocks * 0.40);
        double rMax = widthBlocks * 1.65 + 24.0;
        boolean sawWet = false;
        double lastWetR = -1.0;
        boolean sawSteep = false;
        boolean sawFlatDry = false;

        for (double r = rMin; r <= rMax; r += 1.0) {
            double px = cx + nx * (r / scale);
            double pz = cz + nz * (r / scale);
            if (!insideIslandMargin(island, px, pz, marginSample)) {
                return LandingProbe.fail(RejectReason.WATER_OR_LAKE);
            }
            if (island.inlandAt(px, pz) < 0.015) {
                return LandingProbe.fail(RejectReason.WATER_OR_LAKE);
            }
            if (nearOxbow(px, pz, scale, oxbows, 60.0, 140.0)) {
                return LandingProbe.fail(RejectReason.OXBOW);
            }
            double raw = island.height(px, pz);
            if (insideAnyLake(drainage, px, pz, raw)) {
                return LandingProbe.fail(RejectReason.WATER_OR_LAKE);
            }
            Drainage.Channel ch = drainage.channel(px, pz, raw);
            if (ch.caveCeiling() > 0.0) {
                return LandingProbe.fail(RejectReason.WATER_OR_LAKE);
            }
            if (ch.wet()) {
                sawWet = true;
                lastWetR = r;
                continue;
            }
            if (!sawWet) continue;
            if (ch == Drainage.NO_CHANNEL || ch.distance() < 1.02) continue;

            double shaped = raw - ch.carve();
            if (shaped > waterY + 4.0) {
                sawSteep = true;
                break;
            }
            if (shaped < waterY + 1.0) {
                sawFlatDry = true;
                continue;
            }
            if (r - lastWetR > 16.0) {
                if (sawFlatDry) return LandingProbe.fail(RejectReason.FLAT);
                break;
            }
            // Verify gentle embark/disembark bank steps from water's edge to this landing.
            if (!landingSlopeWalkable(island, drainage, cx, cz, nx, nz, scale, lastWetR, r, waterY)) {
                sawSteep = true;
                break;
            }
            // Ensure stepping 2 blocks further inland stays dry and gentle.
            double outX = cx + nx * ((r + 2.0) / scale);
            double outZ = cz + nz * ((r + 2.0) / scale);
            if (!insideIslandMargin(island, outX, outZ, marginSample) || island.inlandAt(outX, outZ) < 0.015) {
                return LandingProbe.fail(RejectReason.WATER_OR_LAKE);
            }
            double outRaw = island.height(outX, outZ);
            if (insideAnyLake(drainage, outX, outZ, outRaw)) {
                return LandingProbe.fail(RejectReason.WATER_OR_LAKE);
            }
            Drainage.Channel outCh = drainage.channel(outX, outZ, outRaw);
            if (outCh.wet() || outCh.caveCeiling() > 0.0) {
                return LandingProbe.fail(RejectReason.WATER_OR_LAKE);
            }
            double outShaped = outRaw - outCh.carve();
            if (outShaped - shaped > 2.2) {
                sawSteep = true;
                break;
            }
            return LandingProbe.valid(r, px, pz, shaped);
        }

        if (sawFlatDry && !sawSteep) return LandingProbe.fail(RejectReason.FLAT);
        return LandingProbe.fail(sawSteep ? RejectReason.STEEP : RejectReason.WATER_OR_LAKE);
    }

    private static boolean landingSlopeWalkable(Island island, Drainage drainage,
                                                double cx, double cz, double nx, double nz,
                                                double scale, double rStart, double rEnd, double waterY) {
        int steps = Math.max(2, (int) Math.ceil((rEnd - rStart) * 1.5));
        double stepLen = Math.max(0.5, (rEnd - rStart) / steps);
        double waterFloor = Math.floor(waterY + 1e-8);
        double prevY = waterFloor;
        boolean leftWater = false;
        for (int i = 1; i <= steps; i++) {
            double r = lerp(rStart, rEnd, (double) i / steps);
            double px = cx + nx * (r / scale);
            double pz = cz + nz * (r / scale);
            double raw = island.height(px, pz);
            Drainage.Channel ch = drainage.channel(px, pz, raw);
            if (ch.caveCeiling() > 0.0) return false;
            if (ch.wet()) {
                prevY = waterFloor;
                continue;
            }
            double y = raw - ch.carve();
            if (!leftWater) {
                leftWater = true;
                // First dry shoreline block must be steppable from a boat (<= 1.6 above water surface).
                if (y - waterY > 1.85) return false;
            } else if (Math.abs(y - prevY) > 1.15 * Math.max(1.0, stepLen)) {
                return false;
            }
            prevY = y;
        }
        return true;
    }

    private static CandidateFit evaluateBenchArc(Island island, Drainage drainage, RiverReach reach,
                                                 double scale, double tStart, double tEnd, double segLen,
                                                 double bendSign, int side, LandingProbe entry, LandingProbe exit,
                                                 double nominalExtra, List<RiverOxbow> oxbows) {
        final int n = ARC_SEGMENTS;
        double[] arcX = new double[n + 1];
        double[] arcZ = new double[n + 1];
        double[] water = new double[n + 1];
        double marginSample = 48.0 / scale;

        double entryMargin = entry.offsetBlocks() - reach.width(tStart) * scale;
        double exitMargin = exit.offsetBlocks() - reach.width(tEnd) * scale;

        arcX[0] = entry.x();
        arcZ[0] = entry.z();
        water[0] = reach.water(tStart);
        arcX[n] = exit.x();
        arcZ[n] = exit.z();
        water[n] = reach.water(tEnd);

        for (int i = 1; i < n; i++) {
            double u = (double) i / n;
            double t = lerp(tStart, tEnd, u);
            double tx = reach.directionX(t);
            double tz = reach.directionZ(t);
            double speed = Math.hypot(tx, tz);
            if (speed < 1e-6) return CandidateFit.fail(RejectReason.WATER_OR_LAKE);
            double nx = (-tz / speed) * bendSign * side;
            double nz = (tx / speed) * bendSign * side;
            double cx = island.originX + reach.x(t);
            double cz = island.originZ + reach.z(t);
            double wBlocks = reach.width(t) * scale;
            double wY = reach.water(t);
            water[i] = wY;

            double rampEnv = smoother(0.0, RAMP_IN, u) * (1.0 - smoother(RAMP_OUT, 1.0, u));
            double baseMargin = lerp(entryMargin, exitMargin, u);
            double swell = 1.0 + 0.10 * Math.sin(Math.PI * u);
            double extra = nominalExtra * rampEnv * swell;

            // On the main bench, gently track the natural +4..10 contour within +/-10 blocks before smoothing.
            if (i >= BENCH_START_IDX - 1 && i <= BENCH_END_IDX + 1) {
                double bestExtra = extra;
                double bestErr = Double.POSITIVE_INFINITY;
                for (double shift : new double[]{-10.0, -5.0, 0.0, 5.0, 10.0}) {
                    double candExtra = clamp(extra + shift, 6.0, 72.0);
                    double offSample = (wBlocks + baseMargin + candExtra) / scale;
                    double px = cx + nx * offSample;
                    double pz = cz + nz * offSample;
                    if (!insideIslandMargin(island, px, pz, marginSample)) continue;
                    double raw = island.height(px, pz);
                    double rawDelta = raw - wY;
                    if (rawDelta < 3.4 || rawDelta > 44.0) continue;
                    Drainage.Channel ch = drainage.channel(px, pz, raw);
                    if (ch.wet() || ch.caveCeiling() > 0.0) continue;
                    if (ch != Drainage.NO_CHANNEL && ch.distance() < 1.14) continue;
                    double shapedDelta = (raw - ch.carve()) - wY;
                    if (shapedDelta < 3.4 || shapedDelta > 12.0) continue;
                    double err = Math.abs(shapedDelta - 6.5) + Math.abs(shift) * 0.05;
                    if (err < bestErr) {
                        bestErr = err;
                        bestExtra = candExtra;
                    }
                }
                extra = bestExtra;
            }

            double offSample = (wBlocks + baseMargin + extra) / scale;
            arcX[i] = cx + nx * offSample;
            arcZ[i] = cz + nz * offSample;
        }

        // Smooth interior polyline stations so the terrace follows an organic, kink-free curve.
        double[] tmpX = new double[n + 1];
        double[] tmpZ = new double[n + 1];
        for (int pass = 0; pass < 4; pass++) {
            tmpX[0] = arcX[0];
            tmpZ[0] = arcZ[0];
            tmpX[n] = arcX[n];
            tmpZ[n] = arcZ[n];
            for (int i = 1; i < n; i++) {
                tmpX[i] = lerp(arcX[i], 0.5 * (arcX[i - 1] + arcX[i + 1]), 0.34);
                tmpZ[i] = lerp(arcZ[i], 0.5 * (arcZ[i - 1] + arcZ[i + 1]), 0.34);
            }
            System.arraycopy(tmpX, 0, arcX, 0, n + 1);
            System.arraycopy(tmpZ, 0, arcZ, 0, n + 1);
        }

        // Compute cumulative arc length and validate smooth non-folding curve geometry.
        double[] arcS = new double[n + 1];
        double prevDx = 0.0;
        double prevDz = 0.0;
        for (int i = 0; i < n; i++) {
            double dx = arcX[i + 1] - arcX[i];
            double dz = arcZ[i + 1] - arcZ[i];
            double stepBlocks = Math.hypot(dx, dz) * scale;
            if (stepBlocks < 3.0 || stepBlocks > 30.0) {
                return CandidateFit.fail(RejectReason.WATER_OR_LAKE);
            }
            double ux = dx / (stepBlocks / scale);
            double uz = dz / (stepBlocks / scale);
            if (i > 0 && ux * prevDx + uz * prevDz < 0.60) {
                return CandidateFit.fail(RejectReason.WATER_OR_LAKE);
            }
            prevDx = ux;
            prevDz = uz;
            arcS[i + 1] = arcS[i] + stepBlocks;
        }
        double totalArcLen = arcS[n];
        if (totalArcLen < 145.0 || totalArcLen > 540.0) {
            return CandidateFit.fail(RejectReason.WATER_OR_LAKE);
        }

        // Sample terrain, water, lakes, oxbows, and cross-slope along the polyline.
        double[] raw = new double[n + 1];
        double[] shaped = new double[n + 1];
        int flatSamples = 0;
        int steepSamples = 0;
        double benchRawSum = 0.0;
        double benchShapedSum = 0.0;
        int benchCount = 0;

        for (int i = 0; i <= n; i++) {
            double px = arcX[i];
            double pz = arcZ[i];
            if (!insideIslandMargin(island, px, pz, marginSample)) {
                return CandidateFit.fail(RejectReason.WATER_OR_LAKE);
            }
            if (island.inlandAt(px, pz) < 0.015) {
                return CandidateFit.fail(RejectReason.WATER_OR_LAKE);
            }
            if (nearOxbow(px, pz, scale, oxbows, 60.0, 140.0)) {
                return CandidateFit.fail(RejectReason.OXBOW);
            }
            raw[i] = island.height(px, pz);
            if (insideAnyLake(drainage, px, pz, raw[i])) {
                return CandidateFit.fail(RejectReason.WATER_OR_LAKE);
            }
            Drainage.Channel ch = drainage.channel(px, pz, raw[i]);
            if (ch.wet() || ch.caveCeiling() > 0.0) {
                return CandidateFit.fail(RejectReason.WATER_OR_LAKE);
            }
            if (i >= 3 && i <= n - 3 && ch != Drainage.NO_CHANNEL && ch.distance() < 1.13) {
                return CandidateFit.fail(RejectReason.WATER_OR_LAKE);
            }
            if (ch != Drainage.NO_CHANNEL && ch.water() > water[i] + 3.0) {
                return CandidateFit.fail(RejectReason.WATER_OR_LAKE);
            }
            double baseCarve = (ch != Drainage.NO_CHANNEL && raw[i] - ch.water() < 48.0) ? ch.carve() : 0.0;
            shaped[i] = raw[i] - baseCarve;

            double refW = ch != Drainage.NO_CHANNEL ? Math.max(water[i], ch.water()) : water[i];
            water[i] = refW;
            if (shaped[i] < refW + 1.0) {
                return CandidateFit.fail(RejectReason.FLAT);
            }

            // Tangent-normal cross-section check at +/-3.0 blocks for tread clearance & cliff rejection.
            int i0 = Math.max(0, i - 1);
            int i1 = Math.min(n, i + 1);
            double tdx = arcX[i1] - arcX[i0];
            double tdz = arcZ[i1] - arcZ[i0];
            double tlen = Math.max(1e-6, Math.hypot(tdx, tdz));
            double cnx = -tdz / tlen;
            double cnz = tdx / tlen;

            double leftShaped = shaped[i];
            double rightShaped = shaped[i];
            for (int dir : new int[]{-1, 1}) {
                double sx = px + cnx * (dir * 3.0 / scale);
                double sz = pz + cnz * (dir * 3.0 / scale);
                if (!insideIslandMargin(island, sx, sz, marginSample) || island.inlandAt(sx, sz) < 0.015) {
                    return CandidateFit.fail(RejectReason.WATER_OR_LAKE);
                }
                double sRaw = island.height(sx, sz);
                if (insideAnyLake(drainage, sx, sz, sRaw)) {
                    return CandidateFit.fail(RejectReason.WATER_OR_LAKE);
                }
                Drainage.Channel sCh = drainage.channel(sx, sz, sRaw);
                if (i >= 2 && i <= n - 2 && (sCh.wet() || sCh.caveCeiling() > 0.0)) {
                    return CandidateFit.fail(RejectReason.WATER_OR_LAKE);
                }
                double sCarve = (sCh != Drainage.NO_CHANNEL && sRaw - sCh.water() < 48.0) ? sCh.carve() : 0.0;
                double sShaped = sRaw - sCarve;
                if (dir < 0) leftShaped = sShaped;
                else rightShaped = sShaped;
            }

            if (i >= BENCH_START_IDX && i <= BENCH_END_IDX) {
                double rawAbove = raw[i] - refW;
                double shapedAbove = shaped[i] - refW;
                benchRawSum += rawAbove;
                benchShapedSum += shapedAbove;
                benchCount++;
                // Strict negative control: reject flat floodplains immediately rather than lifting them.
                if (rawAbove < 3.5 || shapedAbove < 3.6) {
                    flatSamples++;
                }
                if (rawAbove > 44.0 || shapedAbove > 13.5 || Math.abs(rightShaped - leftShaped) > 7.2) {
                    steepSamples++;
                }
            } else {
                if (raw[i] > refW + 44.0 || shaped[i] > refW + 13.5) {
                    steepSamples++;
                }
            }
        }

        double meanBenchRaw = benchRawSum / Math.max(1, benchCount);
        double meanBenchShaped = benchShapedSum / Math.max(1, benchCount);
        if (flatSamples > 2 || meanBenchRaw < 4.5 || meanBenchShaped < 4.2) {
            return CandidateFit.fail(RejectReason.FLAT);
        }
        if (steepSamples > 2 || meanBenchRaw > 42.0 || meanBenchShaped > 11.5) {
            return CandidateFit.fail(RejectReason.STEEP);
        }

        // Build smoothed old-river elevation profile Yold(s) = smooth(Ywater, s) + delta(s).
        double[] smoothWater = water.clone();
        smoothInterior(smoothWater, 2);

        double[] delta = new double[n + 1];
        delta[0] = shaped[0] - smoothWater[0];
        delta[n] = shaped[n] - smoothWater[n];

        for (int i = BENCH_START_IDX; i <= BENCH_END_IDX; i++) {
            double natDelta = shaped[i] - smoothWater[i];
            double rawCap = raw[i] - smoothWater[i] - 0.05;
            delta[i] = Math.min(rawCap, clamp(natDelta, MIN_BENCH_DELTA, MAX_BENCH_DELTA));
        }
        // Smooth the bench delta strongly to preserve a coherent paleo-river profile.
        for (int pass = 0; pass < 6; pass++) {
            double[] next = delta.clone();
            for (int i = BENCH_START_IDX; i <= BENCH_END_IDX; i++) {
                double prev = delta[Math.max(BENCH_START_IDX, i - 1)];
                double after = delta[Math.min(BENCH_END_IDX, i + 1)];
                double smoothed = 0.25 * prev + 0.50 * delta[i] + 0.25 * after;
                double rawCap = raw[i] - smoothWater[i] - 0.05;
                next[i] = Math.min(rawCap, clamp(smoothed, MIN_BENCH_DELTA, MAX_BENCH_DELTA));
            }
            System.arraycopy(next, BENCH_START_IDX, delta, BENCH_START_IDX, BENCH_END_IDX - BENCH_START_IDX + 1);
        }

        for (int i = 1; i < BENCH_START_IDX; i++) {
            double target = lerp(delta[0], delta[BENCH_START_IDX], smoother(0.0, BENCH_START_IDX, i));
            double nat = shaped[i] - smoothWater[i];
            double rawCap = raw[i] - smoothWater[i];
            delta[i] = Math.min(rawCap, lerp(nat, target, 0.65));
        }
        for (int i = BENCH_END_IDX + 1; i < n; i++) {
            double target = lerp(delta[BENCH_END_IDX], delta[n], smoother(BENCH_END_IDX, n, i));
            double nat = shaped[i] - smoothWater[i];
            double rawCap = raw[i] - smoothWater[i];
            delta[i] = Math.min(rawCap, lerp(nat, target, 0.65));
        }
        smoothInterior(delta, 2);

        double[] arcYold = new double[n + 1];
        double rmsDiff = 0.0;
        for (int i = 0; i <= n; i++) {
            double rawCap = raw[i] - smoothWater[i];
            if (i >= BENCH_START_IDX && i <= BENCH_END_IDX) {
                if (rawCap < MIN_BENCH_DELTA - 0.15) {
                    return CandidateFit.fail(RejectReason.FLAT);
                }
                delta[i] = clamp(Math.min(delta[i], rawCap), MIN_BENCH_DELTA, MAX_BENCH_DELTA);
            } else if (i > 0 && i < n) {
                delta[i] = Math.min(delta[i], rawCap);
            }
            arcYold[i] = smoothWater[i] + delta[i];
            double diff = arcYold[i] - shaped[i];
            if (diff > 1.85) {
                return CandidateFit.fail(RejectReason.FLAT);
            }
            if (diff < -1.85) {
                return CandidateFit.fail(RejectReason.STEEP);
            }
            if (arcYold[i] > raw[i] + 0.10) {
                return CandidateFit.fail(RejectReason.FLAT);
            }
            rmsDiff += diff * diff;
        }
        rmsDiff = Math.sqrt(rmsDiff / (n + 1));

        // Geological contact hint from bedrock resistance contrast at terrace level vs just below.
        int midIdx = n / 2;
        int midY = (int) Math.floor(arcYold[midIdx]);
        double resAbove = island.resistance(arcX[midIdx], midY + 3, arcZ[midIdx], scale);
        double resBelow = island.resistance(arcX[midIdx], midY - 2, arcZ[midIdx], scale);
        double geologicalContact = clamp(0.55 * resBelow + 0.45 * clamp((resBelow - resAbove) * 2.5 + 0.5, 0.0, 1.0), 0.0, 1.0);

        // Build deterministic discontinuous gravel pockets (2 or 3 lenses separated by grass/rock).
        long chuteSeed = hash(island.seed + 3917L + side * 73L, Math.round(reach.x), Math.round(reach.z));
        int pocketCount = unit(mix(chuteSeed + 11)) < 0.55 ? 2 : 3;
        double[] pocketU = new double[pocketCount];
        double[] pocketHalfU = new double[pocketCount];
        double[] pocketLat = new double[pocketCount];
        double contactScale = lerp(1.04, 0.90, geologicalContact);
        if (pocketCount == 2) {
            pocketU[0] = 0.32 + 0.03 * signed(mix(chuteSeed + 21));
            pocketU[1] = 0.68 + 0.03 * signed(mix(chuteSeed + 22));
            for (int p = 0; p < 2; p++) {
                pocketHalfU[p] = lerp(0.062, 0.080, unit(mix(chuteSeed + 31 + p))) * contactScale;
                pocketLat[p] = 0.55 * signed(mix(chuteSeed + 41 + p));
            }
        } else {
            pocketU[0] = 0.28 + 0.018 * signed(mix(chuteSeed + 21));
            pocketU[1] = 0.50 + 0.020 * signed(mix(chuteSeed + 22));
            pocketU[2] = 0.72 + 0.018 * signed(mix(chuteSeed + 23));
            for (int p = 0; p < 3; p++) {
                pocketHalfU[p] = lerp(0.048, 0.060, unit(mix(chuteSeed + 31 + p))) * contactScale;
                pocketLat[p] = 0.55 * signed(mix(chuteSeed + 41 + p));
            }
        }

        // Compute sample-space bounding box padded by totalHalfWidth + warp margin.
        double pad = (TOTAL_HALF_WIDTH + 1.0) / scale;
        double minX = Double.POSITIVE_INFINITY;
        double maxX = Double.NEGATIVE_INFINITY;
        double minZ = Double.POSITIVE_INFINITY;
        double maxZ = Double.NEGATIVE_INFINITY;
        for (int i = 0; i <= n; i++) {
            if (arcX[i] < minX) minX = arcX[i];
            if (arcX[i] > maxX) maxX = arcX[i];
            if (arcZ[i] < minZ) minZ = arcZ[i];
            if (arcZ[i] > maxZ) maxZ = arcZ[i];
        }

        RiverChute candidate = new RiverChute(
            arcX, arcZ, arcS, arcYold, smoothWater,
            tStart, tEnd, side,
            arcX[0], arcZ[0], arcX[n], arcZ[n],
            pocketU, pocketHalfU, pocketLat,
            geologicalContact,
            minX - pad, maxX + pad, minZ - pad, maxZ + pad,
            scale, TREAD_HALF_WIDTH, TOTAL_HALF_WIDTH, segLen, chuteSeed
        );

        // Final 1-block-step verification simulating the exact Drainage.channel shaping pipeline.
        RejectReason walkReject = verifyDenseWalk(island, drainage, candidate, scale, oxbows);
        if (walkReject != RejectReason.NONE) {
            return CandidateFit.fail(walkReject);
        }

        double centerDelta = Math.abs(meanBenchShaped - 6.5);
        double score = rmsDiff * 1.4 + centerDelta * 0.25 - geologicalContact * 0.15;
        return new CandidateFit(candidate, score, RejectReason.NONE);
    }

    private static RejectReason verifyDenseWalk(Island island, Drainage drainage, RiverChute candidate,
                                                double scale, List<RiverOxbow> oxbows) {
        int steps = Math.max(40, (int) Math.ceil(candidate.arcLengthBlocks()));
        double totalLen = candidate.arcLengthBlocks();
        double uBenchStart = candidate.arcS[BENCH_START_IDX] / totalLen;
        double uBenchEnd = candidate.arcS[BENCH_END_IDX] / totalLen;
        double prevFinalY = 0.0;
        double marginSample = 40.0 / scale;

        for (int k = 0; k <= steps; k++) {
            double u = (double) k / steps;
            double px = candidate.sampleX(u);
            double pz = candidate.sampleZ(u);
            if (!insideIslandMargin(island, px, pz, marginSample) || island.inlandAt(px, pz) < 0.015) {
                return RejectReason.WATER_OR_LAKE;
            }
            if (nearOxbow(px, pz, scale, oxbows, 50.0, 130.0)) {
                return RejectReason.OXBOW;
            }
            double raw = island.height(px, pz);
            if (insideAnyLake(drainage, px, pz, raw)) {
                return RejectReason.WATER_OR_LAKE;
            }
            Drainage.Channel ch = drainage.channel(px, pz, raw);
            if (ch.wet() || ch.caveCeiling() > 0.0) {
                return RejectReason.WATER_OR_LAKE;
            }
            boolean hasReach = ch != Drainage.NO_CHANNEL;
            if (k >= 5 && k <= steps - 5 && hasReach && ch.distance() <= 1.08) {
                return RejectReason.WATER_OR_LAKE;
            }
            double baseCarve = (hasReach && raw - ch.water() < 48.0) ? ch.carve() : 0.0;
            double shaped = raw - baseCarve;
            double bankFade = hasReach ? smoother(1.05, 1.20, ch.distance()) : 1.0;
            double chWater = hasReach ? ch.water() : Double.NaN;
            double terraced = candidate.shapeChannelColumn(px, pz, raw, shaped, chWater, bankFade, null);
            double finalY = Double.isNaN(terraced) ? shaped : terraced;
            double refWater = candidate.sampleWater(u);

            if (finalY < refWater + 1.0) {
                return RejectReason.FLAT;
            }
            if (u >= uBenchStart && u <= uBenchEnd) {
                if (raw < refWater + 3.4 || finalY < refWater + 3.8) {
                    return RejectReason.FLAT;
                }
                if (raw > refWater + 44.0 || finalY > refWater + 11.0) {
                    return RejectReason.STEEP;
                }
            }
            if (k > 0) {
                if (Math.abs(finalY - prevFinalY) > 0.85) {
                    return RejectReason.STEEP;
                }
                if (Math.abs((int) Math.floor(finalY) - (int) Math.floor(prevFinalY)) > 1) {
                    return RejectReason.STEEP;
                }
            }
            prevFinalY = finalY;
        }

        // Verify gravel pockets actually manifest cleanly inside the dry bench core.
        for (int p = 0; p < candidate.pocketCount(); p++) {
            double pu = candidate.pocketU[p];
            if (candidate.gravelPocket(candidate.sampleX(pu), candidate.sampleZ(pu)) <= 0.5) {
                return RejectReason.FLAT;
            }
        }
        return RejectReason.NONE;
    }

    private static void smoothInterior(double[] values, int passes) {
        int n = values.length - 1;
        double[] next = new double[values.length];
        for (int pass = 0; pass < passes; pass++) {
            next[0] = values[0];
            next[n] = values[n];
            for (int i = 1; i < n; i++) {
                next[i] = 0.25 * values[i - 1] + 0.50 * values[i] + 0.25 * values[i + 1];
            }
            System.arraycopy(next, 0, values, 0, values.length);
        }
    }

    /**
     * Applies a gentle height adjustment capped strictly to {@code +/-2.0} blocks onto an already suitable
     * dry natural bench surface ({@code currentHeight >= currentWater + 1.5}), tapering smoothly to zero
     * at inner/outer apron edges and at both entry/exit ramps.
     */
    double shapeHeight(double wx, double wz, double currentHeight, double currentWater) {
        double[] hit = PROJ_SCRATCH.get();
        if (!project(wx, wz, hit)) return currentHeight;
        return evaluateShape(wx, wz, currentHeight, currentWater, hit);
    }

    /**
     * Evaluates terrace height shaping for {@link Drainage#channel}, enforcing strict raw-ground
     * ({@code rawSurface > water + 3.0}), wetted-bank ({@code bankFade}), and non-lifting
     * ({@code result <= rawSurface}) invariants in a single polyline projection.
     * Returns {@code Double.NaN} when this chute does not modify {@code (wx, wz)}.
     */
    double shapeChannelColumn(double wx, double wz, double rawSurface, double shaped,
                              double channelWater, double bankFade, double[] waterOut) {
        if (bankFade <= 0.0) return Double.NaN;
        double[] hit = PROJ_SCRATCH.get();
        if (!project(wx, wz, hit)) return Double.NaN;
        double localWater = hit[4];
        double refWater = Double.isNaN(channelWater) ? localWater : Math.max(channelWater, localWater);
        if (rawSurface <= refWater + 3.0 || rawSurface - refWater >= 48.0) return Double.NaN;
        double rawFade = smoother(3.0, 3.8, rawSurface - refWater);
        double candidate = evaluateShape(wx, wz, shaped, refWater, hit);
        if (candidate == shaped) return Double.NaN;
        double delta = (candidate - shaped) * (bankFade * rawFade);
        if (Math.abs(delta) < 1e-9) return Double.NaN;
        double terraced = shaped + Math.clamp(delta, -MAX_DELTA, MAX_DELTA);
        terraced = Math.min(rawSurface, Math.max(refWater + 1.5, terraced));
        terraced = shaped + Math.clamp(terraced - shaped, -MAX_DELTA, MAX_DELTA);
        if (Math.abs(terraced - shaped) < 1e-9) return Double.NaN;
        if (waterOut != null) waterOut[0] = refWater;
        return terraced;
    }

    private double evaluateShape(double wx, double wz, double currentHeight, double currentWater, double[] hit) {
        double u = hit[0];
        double distBlocks = hit[1];
        double yOld = hit[3];
        double localWater = hit[4];

        double refWater = Double.isNaN(currentWater) ? localWater : Math.max(currentWater, localWater);
        if (currentHeight < refWater + 1.5) return currentHeight;

        double endTaper = smoother(0.0, 0.09, u) * (1.0 - smoother(0.91, 1.0, u));
        if (endTaper <= 0.0) return currentHeight;

        double benchCore = smoother(0.08, RAMP_IN, u) * (1.0 - smoother(RAMP_OUT, 0.92, u));
        double edgeWarp = 0.45 * simplex(seed + 109, wx * scale, wz * scale, 14.0);
        double effectiveTread = lerp(1.5, treadHalfWidth, benchCore);
        double effectiveTotal = Math.max(effectiveTread + 2.5, lerp(5.2, totalHalfWidth, benchCore) + edgeWarp);
        if (distBlocks >= effectiveTotal) return currentHeight;

        double crossWeight = 1.0 - smoother(effectiveTread, effectiveTotal, distBlocks);
        double dryGuard = smoother(1.5, 2.5, currentHeight - refWater);
        double weight = crossWeight * endTaper * dryGuard;
        if (weight <= 0.0) return currentHeight;

        double clampedDelta = Math.clamp(yOld - currentHeight, -MAX_DELTA, MAX_DELTA);
        double adjusted = currentHeight + clampedDelta * weight;
        if (adjusted < refWater + 1.5) {
            adjusted = refWater + 1.5;
        }
        return currentHeight + Math.clamp(adjusted - currentHeight, -MAX_DELTA, MAX_DELTA);
    }

    /**
     * Returns {@code [0..1]} strength of rounded old-riverbed gravel/cobble lenses inside 2–3 discontinuous
     * pockets along the accepted terrace tread. Strictly {@code 0.0} outside the terrace, on entry/exit
     * grass ramps, and in natural grass/rock gaps between pockets.
     */
    double gravelPocket(double wx, double wz) {
        double[] hit = PROJ_SCRATCH.get();
        if (!project(wx, wz, hit)) return 0.0;
        double u = hit[0];
        double distBlocks = hit[1];
        double signedLat = hit[2];

        if (u <= 0.20 || u >= 0.80 || distBlocks >= treadHalfWidth + 1.1) return 0.0;
        double benchEnv = smoother(0.20, 0.24, u) * (1.0 - smoother(0.76, 0.80, u));
        if (benchEnv <= 0.0) return 0.0;

        double best = 0.0;
        double latScale = treadHalfWidth * 0.90;
        for (int p = 0; p < pocketU.length; p++) {
            double du = (u - pocketU[p]) / pocketHalfU[p];
            if (Math.abs(du) >= 1.15) continue;
            double dLat = (signedLat - pocketLat[p]) / latScale;
            double edgeNoise = 0.14 * simplex(seed + 41 + p * 7L, wx * scale, wz * scale, 10.0);
            double r = Math.hypot(du, dLat) + edgeNoise;
            double strength = (1.0 - smoother(0.22, 0.98, r)) * benchEnv;
            if (strength > best) best = strength;
        }
        return clamp(best, 0.0, 1.0);
    }

    private boolean project(double wx, double wz, double[] out) {
        if (wx < minX || wx > maxX || wz < minZ || wz > maxZ) return false;
        int segs = arcX.length - 1;
        double bestD2 = Double.POSITIVE_INFINITY;
        int bestIdx = 0;
        double bestS = 0.0;
        double bestCross = 0.0;
        double bestLen = 1.0;

        for (int i = 0; i < segs; i++) {
            double ax = arcX[i];
            double az = arcZ[i];
            double dx = arcX[i + 1] - ax;
            double dz = arcZ[i + 1] - az;
            double len2 = dx * dx + dz * dz;
            double rx = wx - ax;
            double rz = wz - az;
            double s = len2 > 1e-12 ? clamp((rx * dx + rz * dz) / len2, 0.0, 1.0) : 0.0;
            double px = rx - s * dx;
            double pz = rz - s * dz;
            double d2 = px * px + pz * pz;
            if (d2 < bestD2) {
                bestD2 = d2;
                bestIdx = i;
                bestS = s;
                bestCross = dx * rz - dz * rx;
                bestLen = Math.sqrt(Math.max(1e-12, len2));
            }
        }

        double distBlocks = Math.sqrt(bestD2) * scale;
        if (distBlocks >= totalHalfWidth + 0.75) return false;
        double totalLen = arcS[segs];
        double sBlocks = lerp(arcS[bestIdx], arcS[bestIdx + 1], bestS);
        double u = totalLen > 1e-6 ? clamp(sBlocks / totalLen, 0.0, 1.0) : 0.0;
        double signedLat = clamp((bestCross / bestLen) * scale, -distBlocks, distBlocks);

        out[0] = u;
        out[1] = distBlocks;
        out[2] = signedLat;
        out[3] = lerp(arcYold[bestIdx], arcYold[bestIdx + 1], bestS);
        out[4] = lerp(arcWater[bestIdx], arcWater[bestIdx + 1], bestS);
        return true;
    }

    int stationCount() {
        return arcX.length;
    }

    double arcLengthBlocks() {
        return arcS[arcS.length - 1];
    }

    int pocketCount() {
        return pocketU.length;
    }

    double pocketCenterU(int index) {
        return pocketU[index];
    }

    double midX() {
        return sampleX(0.5);
    }

    double midZ() {
        return sampleZ(0.5);
    }

    boolean containsBounds(double wx, double wz) {
        return wx >= minX && wx <= maxX && wz >= minZ && wz <= maxZ;
    }

    double sampleX(double u) {
        return sampleArray(arcX, u);
    }

    double sampleZ(double u) {
        return sampleArray(arcZ, u);
    }

    double sampleYold(double u) {
        return sampleArray(arcYold, u);
    }

    double sampleWater(double u) {
        return sampleArray(arcWater, u);
    }

    private double sampleArray(double[] values, double u) {
        double clamped = clamp(u, 0.0, 1.0);
        int last = arcS.length - 1;
        double target = clamped * arcS[last];
        if (target <= 0.0) return values[0];
        if (target >= arcS[last]) return values[last];
        int lo = 0;
        int hi = last;
        while (hi - lo > 1) {
            int mid = (lo + hi) >>> 1;
            if (arcS[mid] <= target) lo = mid;
            else hi = mid;
        }
        double span = arcS[hi] - arcS[lo];
        double ratio = span > 1e-9 ? (target - arcS[lo]) / span : 0.0;
        return lerp(values[lo], values[hi], ratio);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof RiverChute other)) return false;
        return Double.compare(tStart, other.tStart) == 0
            && Double.compare(tEnd, other.tEnd) == 0
            && side == other.side
            && Double.compare(entryX, other.entryX) == 0
            && Double.compare(entryZ, other.entryZ) == 0
            && Double.compare(exitX, other.exitX) == 0
            && Double.compare(exitZ, other.exitZ) == 0
            && Double.compare(geologicalContact, other.geologicalContact) == 0
            && Double.compare(minX, other.minX) == 0
            && Double.compare(maxX, other.maxX) == 0
            && Double.compare(minZ, other.minZ) == 0
            && Double.compare(maxZ, other.maxZ) == 0
            && Double.compare(scale, other.scale) == 0
            && Double.compare(treadHalfWidth, other.treadHalfWidth) == 0
            && Double.compare(totalHalfWidth, other.totalHalfWidth) == 0
            && Double.compare(riverLengthBlocks, other.riverLengthBlocks) == 0
            && seed == other.seed
            && Arrays.equals(arcX, other.arcX)
            && Arrays.equals(arcZ, other.arcZ)
            && Arrays.equals(arcS, other.arcS)
            && Arrays.equals(arcYold, other.arcYold)
            && Arrays.equals(arcWater, other.arcWater)
            && Arrays.equals(pocketU, other.pocketU)
            && Arrays.equals(pocketHalfU, other.pocketHalfU)
            && Arrays.equals(pocketLat, other.pocketLat);
    }

    @Override
    public int hashCode() {
        int result = Objects.hash(tStart, tEnd, side, entryX, entryZ, exitX, exitZ, geologicalContact,
            minX, maxX, minZ, maxZ, scale, treadHalfWidth, totalHalfWidth, riverLengthBlocks, seed);
        result = 31 * result + Arrays.hashCode(arcX);
        result = 31 * result + Arrays.hashCode(arcZ);
        result = 31 * result + Arrays.hashCode(arcS);
        result = 31 * result + Arrays.hashCode(arcYold);
        result = 31 * result + Arrays.hashCode(arcWater);
        result = 31 * result + Arrays.hashCode(pocketU);
        result = 31 * result + Arrays.hashCode(pocketHalfU);
        result = 31 * result + Arrays.hashCode(pocketLat);
        return result;
    }

    @Override
    public String toString() {
        return "RiverChute[side=" + side
            + ", riverLen=" + Math.round(riverLengthBlocks)
            + ", arcLen=" + Math.round(arcLengthBlocks())
            + ", mid=(" + Math.round(midX()) + "," + Math.round(midZ()) + ")"
            + ", midDelta=" + String.format(java.util.Locale.ROOT, "%.1f", sampleYold(0.5) - sampleWater(0.5))
            + ", pockets=" + pocketU.length
            + ", contact=" + String.format(java.util.Locale.ROOT, "%.2f", geologicalContact) + "]";
    }
}
