package dev.stratafront.terrain;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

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
    long seed,
    boolean cutOnly
) {
    static final double MAX_DELTA = 1.98;
    private static final int ARC_SEGMENTS = 24;
    private static final int BENCH_START_IDX = 4;
    private static final int BENCH_END_IDX = 20;
    private static final double MIN_FLOW = 18.0;
    private static final double MIN_RIVER_LENGTH = 160.0;
    private static final double MAX_RIVER_LENGTH = 480.0;
    private static final double MAX_LONGITUDINAL_GRADE = 0.018;
    private static final double MIN_BEND = 0.1;
    private static final double MIN_RIVER_HALF_WIDTH = 12.0;
    private static final double MIN_SPACING_BLOCKS = 420.0;
    private static final double MIN_BENCH_DELTA = 4.0;
    private static final double MAX_BENCH_DELTA = 10.0;
    private static final double RAMP_IN = 0.2;
    private static final double RAMP_OUT = 0.8;
    private static final double TREAD_HALF_WIDTH = 2.25;
    private static final double APRON_WIDTH = 5.75;
    private static final double TOTAL_HALF_WIDTH = 8.0;
    private static final double[] BENCH_RUN_FRACTIONS = new double[]{0.14, 0.24, 0.36, 0.52, 0.72};
    private static final double[] SHIFT_CANDIDATES = new double[]{-10.0, -5.0, 0.0, 5.0, 10.0};
    private static final int[] SIDE_SIGNS = new int[]{-1, 1};
    private static final ThreadLocal<double[]> PROJ_SCRATCH = ThreadLocal.withInitial(() -> new double[5]);

    RiverChute(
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
        long seed,
        boolean cutOnly
    ) {
        Objects.requireNonNull(arcX, "arcX");
        Objects.requireNonNull(arcZ, "arcZ");
        Objects.requireNonNull(arcS, "arcS");
        Objects.requireNonNull(arcYold, "arcYold");
        Objects.requireNonNull(arcWater, "arcWater");
        Objects.requireNonNull(pocketU, "pocketU");
        Objects.requireNonNull(pocketHalfU, "pocketHalfU");
        Objects.requireNonNull(pocketLat, "pocketLat");
        if (arcX.length < 2 || arcZ.length != arcX.length || arcS.length != arcX.length || arcYold.length != arcX.length || arcWater.length != arcX.length) {
            throw new IllegalArgumentException("Inconsistent RiverChute arc arrays");
        }

        if (pocketU.length == pocketHalfU.length && pocketU.length == pocketLat.length) {
            arcX = (double[])arcX.clone();
            arcZ = (double[])arcZ.clone();
            arcS = (double[])arcS.clone();
            arcYold = (double[])arcYold.clone();
            arcWater = (double[])arcWater.clone();
            pocketU = (double[])pocketU.clone();
            pocketHalfU = (double[])pocketHalfU.clone();
            pocketLat = (double[])pocketLat.clone();
            this.arcX = arcX;
            this.arcZ = arcZ;
            this.arcS = arcS;
            this.arcYold = arcYold;
            this.arcWater = arcWater;
            this.tStart = tStart;
            this.tEnd = tEnd;
            this.side = side;
            this.entryX = entryX;
            this.entryZ = entryZ;
            this.exitX = exitX;
            this.exitZ = exitZ;
            this.pocketU = pocketU;
            this.pocketHalfU = pocketHalfU;
            this.pocketLat = pocketLat;
            this.geologicalContact = geologicalContact;
            this.minX = minX;
            this.maxX = maxX;
            this.minZ = minZ;
            this.maxZ = maxZ;
            this.scale = scale;
            this.treadHalfWidth = treadHalfWidth;
            this.totalHalfWidth = totalHalfWidth;
            this.riverLengthBlocks = riverLengthBlocks;
            this.seed = seed;
            this.cutOnly = cutOnly;
        } else {
            throw new IllegalArgumentException("Inconsistent RiverChute pocket arrays");
        }
    }

    static RiverChute.SurveyResult survey(Island island, RiverReach[] reaches, Drainage drainage, double scale, List<RiverOxbow> oxbows) {
        return survey(island, reaches, drainage, scale, oxbows, false);
    }

    static RiverChute.SurveyResult survey(Island island, RiverReach[] reaches, Drainage drainage, double scale, List<RiverOxbow> oxbows, boolean v3) {
        if (island != null && reaches != null && reaches.length != 0 && drainage != null) {
            RiverChute.OxbowIndex safeOxbows = new RiverChute.OxbowIndex(island, scale, oxbows == null ? List.of() : oxbows);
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
            double minFlow = v3 ? 10.0 : 18.0;
            double minHalfW = v3 ? 7.0 : 12.0;

            for (RiverReach reach : reaches) {
                if (reach != null) {
                    double totalLength = reach.approxLengthBlocks();
                    surveyedRiverKm += totalLength / 1000.0;
                    candidates++;
                    if (reach.delta != null) {
                        rejectedWaterOrLake++;
                    } else if (reach.waterfallSite() >= 0.0 || isReachBuried(reach)) {
                        rejectedBuriedOrFall++;
                    } else if (!(reach.flow < minFlow) && !(totalLength < 160.0)) {
                        double endMargin = Math.min(0.06, 10.0 / Math.max(160.0, totalLength));
                        double tMin = Math.min(0.95, reach.start() + (1.0 - reach.start()) * endMargin);
                        double tMax = Math.max(tMin, 1.0 - (1.0 - reach.start()) * endMargin);
                        double usableLength = reach.arcLengthBlocks(tMin, tMax);
                        if (usableLength < 160.0) {
                            tMin = reach.start();
                            tMax = 1.0;
                            usableLength = totalLength;
                        }

                        double peakBend = 0.0;
                        double tApex = 0.5 * (tMin + tMax);

                        for (int i = 1; i < 16; i++) {
                            double t = TerrainNoise.lerp(tMin, tMax, i / 16.0);
                            double curvature = reach.bankBend(t, reach.width(t), reach.directionX(t), reach.directionZ(t));
                            if (Math.abs(curvature) > Math.abs(peakBend)) {
                                peakBend = curvature;
                                tApex = t;
                            }
                        }

                        double apexWidth = reach.width(tApex) * scale;
                        if (!(Math.abs(peakBend) < 0.1) && !(apexWidth < minHalfW)) {
                            double tStart = tMin;
                            double tEnd = tMax;
                            double segLen = usableLength;
                            if (segLen > 480.0) {
                                double targetLen = 420.0;
                                double frac = TerrainNoise.clamp(targetLen / segLen, 0.25, 0.95);
                                double halfSpan = 0.5 * frac * (tMax - tMin);
                                tStart = TerrainNoise.clamp(tApex - halfSpan, tMin, tMax - 2.0 * halfSpan);
                                tEnd = TerrainNoise.clamp(tStart + 2.0 * halfSpan, tMin, tMax);
                                segLen = reach.arcLengthBlocks(tStart, tEnd);

                                for (int shrink = 0; shrink < 3 && segLen > 480.0; shrink++) {
                                    double ratio = 440.0 / segLen;
                                    double mid = 0.5 * (tStart + tEnd);
                                    double hs = 0.5 * (tEnd - tStart) * ratio;
                                    tStart = TerrainNoise.clamp(mid - hs, tMin, tMax);
                                    tEnd = TerrainNoise.clamp(mid + hs, tMin, tMax);
                                    segLen = reach.arcLengthBlocks(tStart, tEnd);
                                }
                            }

                            if (!(segLen < 160.0) && !(segLen > 480.0)) {
                                double wStart = reach.water(tStart);
                                double wEnd = reach.water(tEnd);
                                double midWater = reach.water(tApex);
                                double grade = Math.abs(wStart - wEnd) / Math.max(1.0, segLen);
                                if (!(grade > 0.018) && !hasSteepLocalDrop(reach, tStart, tEnd, scale)) {
                                    if (midWater <= 63.5) {
                                        rejectedWaterOrLake++;
                                    } else if (midWater > 160.0) {
                                        rejectedSteep++;
                                    } else {
                                        double apexWx = island.originX + reach.x(tApex);
                                        double apexWz = island.originZ + reach.z(tApex);
                                        if (island.inlandAt(apexWx, apexWz) < 0.02) {
                                            rejectedWaterOrLake++;
                                        } else if (island.height(apexWx, apexWz) - midWater > 42.0) {
                                            rejectedBuriedOrFall++;
                                        } else if (nearOxbow(apexWx, apexWz, scale, safeOxbows, 160.0, 260.0)) {
                                            rejectedOxbow++;
                                        } else {
                                            double bendSign = peakBend >= 0.0 ? 1.0 : -1.0;
                                            RiverChute.CandidateFit bestSide = null;
                                            RiverChute.RejectReason outsideReason = RiverChute.RejectReason.WATER_OR_LAKE;
                                            RiverChute.RejectReason insideReason = RiverChute.RejectReason.WATER_OR_LAKE;

                                            for (int side : SIDE_SIGNS) {
                                                RiverChute.CandidateFit fit = evaluateSide(
                                                    island, drainage, reach, scale, outer, tStart, tEnd, segLen, apexWidth, bendSign, side, safeOxbows, v3
                                                );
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
                                            } else {
                                                RiverChute.RejectReason combined = combineSideFailures(outsideReason, insideReason);
                                                switch (combined) {
                                                    case FLAT:
                                                        rejectedFlat++;
                                                        break;
                                                    case STEEP:
                                                        rejectedSteep++;
                                                        break;
                                                    case WATER_OR_LAKE:
                                                    default:
                                                        rejectedWaterOrLake++;
                                                        break;
                                                    case OXBOW:
                                                        rejectedOxbow++;
                                                }
                                            }
                                        }
                                    }
                                } else {
                                    rejectedSteep++;
                                }
                            } else {
                                rejectedShortOrSmall++;
                            }
                        } else {
                            rejectedShortOrSmall++;
                        }
                    } else {
                        rejectedShortOrSmall++;
                    }
                }
            }

            RiverChute.SurveyStats stats = new RiverChute.SurveyStats(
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
            return new RiverChute.SurveyResult(List.copyOf(accepted), stats);
        } else {
            return RiverChute.SurveyResult.EMPTY;
        }
    }

    private static boolean isReachBuried(RiverReach reach) {
        double start = reach.start();

        for (int i = 0; i <= 10; i++) {
            double t = TerrainNoise.lerp(start, 1.0, i / 10.0);
            if (reach.tunnel(t) > 0.01) {
                return true;
            }
        }

        return false;
    }

    private static boolean hasSteepLocalDrop(RiverReach reach, double tStart, double tEnd, double scale) {
        int steps = 8;
        double prevT = tStart;
        double prevW = reach.water(prevT);
        double prevX = reach.x(prevT);
        double prevZ = reach.z(prevT);

        for (int i = 1; i <= 8; i++) {
            double t = TerrainNoise.lerp(tStart, tEnd, i / 8.0);
            double w = reach.water(t);
            double px = reach.x(t);
            double pz = reach.z(t);
            double run = Math.max(4.0, Math.hypot(px - prevX, pz - prevZ) * scale);
            if (Math.abs(w - prevW) > 0.032 * run) {
                return true;
            }

            prevW = w;
            prevX = px;
            prevZ = pz;
        }

        return false;
    }

    private static boolean nearOxbow(double wx, double wz, double scale, RiverChute.OxbowIndex survey, double extraBlocks, double minBlocks) {
        List<RiverOxbow> oxbows = survey.candidates(wx, wz, extraBlocks, minBlocks);

        for (int i = 0; i < oxbows.size(); i++) {
            RiverOxbow ox = oxbows.get(i);
            double limit = Math.max(minBlocks, ox.reach() + extraBlocks);
            double dist = Math.hypot(wx - ox.x(), wz - ox.z()) * scale;
            if (dist < limit) {
                return true;
            }
        }

        return false;
    }

    private static boolean insideAnyLake(Drainage drainage, double wx, double wz, double raw) {
        List<LakeBasins.Basin> basins = drainage.lakes().candidates(drainage.catchment(), wx, wz);

        for (int i = 0; i < basins.size(); i++) {
            if (basins.get(i).sample(wx, wz, raw).influence() > 0.0) {
                return true;
            }
        }

        return false;
    }

    private static boolean insideIslandMargin(Island island, double wx, double wz, double marginSample) {
        return wx > island.originX + marginSample
            && wx < island.originX + island.catchmentSize() - marginSample
            && wz > island.originZ + marginSample
            && wz < island.originZ + island.catchmentSize() - marginSample;
    }

    private static boolean isWellSpaced(RiverChute candidate, List<RiverChute> accepted, double scale) {
        double pad = 28.0 / scale;
        double midX = candidate.midX();
        double midZ = candidate.midZ();

        for (int i = 0; i < accepted.size(); i++) {
            RiverChute other = accepted.get(i);
            if (Math.hypot(midX - other.midX(), midZ - other.midZ()) * scale < 420.0) {
                return false;
            }

            if (candidate.maxX + pad >= other.minX
                && candidate.minX - pad <= other.maxX
                && candidate.maxZ + pad >= other.minZ
                && candidate.minZ - pad <= other.maxZ) {
                return false;
            }
        }

        return true;
    }

    private static RiverChute.RejectReason combineSideFailures(RiverChute.RejectReason outside, RiverChute.RejectReason inside) {
        if (outside == RiverChute.RejectReason.OXBOW || inside == RiverChute.RejectReason.OXBOW) {
            return RiverChute.RejectReason.OXBOW;
        } else if (outside == RiverChute.RejectReason.FLAT && inside == RiverChute.RejectReason.FLAT) {
            return RiverChute.RejectReason.FLAT;
        } else if (outside == RiverChute.RejectReason.STEEP && inside == RiverChute.RejectReason.STEEP) {
            return RiverChute.RejectReason.STEEP;
        } else if (outside == RiverChute.RejectReason.FLAT && inside == RiverChute.RejectReason.WATER_OR_LAKE) {
            return RiverChute.RejectReason.FLAT;
        } else if (inside == RiverChute.RejectReason.FLAT && outside == RiverChute.RejectReason.WATER_OR_LAKE) {
            return RiverChute.RejectReason.FLAT;
        } else if (outside == RiverChute.RejectReason.STEEP && inside == RiverChute.RejectReason.WATER_OR_LAKE) {
            return RiverChute.RejectReason.STEEP;
        } else if (inside == RiverChute.RejectReason.STEEP && outside == RiverChute.RejectReason.WATER_OR_LAKE) {
            return RiverChute.RejectReason.STEEP;
        } else {
            return outside != RiverChute.RejectReason.FLAT && inside != RiverChute.RejectReason.FLAT ? RiverChute.RejectReason.WATER_OR_LAKE : outside;
        }
    }

    private static RiverChute.CandidateFit evaluateSide(
        Island island,
        Drainage drainage,
        RiverReach reach,
        double scale,
        double outer,
        double tStart,
        double tEnd,
        double segLen,
        double apexWidth,
        double bendSign,
        int side,
        RiverChute.OxbowIndex oxbows,
        boolean v3
    ) {
        double effStart = tStart;
        double effEnd = tEnd;
        RiverChute.LandingProbe entry = probeLanding(island, drainage, reach, scale, effStart, bendSign, side, oxbows);
        if (!entry.ok() && entry.reason() == RiverChute.RejectReason.WATER_OR_LAKE) {
            double shifted = TerrainNoise.lerp(effStart, effEnd, 0.1);
            if (reach.arcLengthBlocks(shifted, effEnd) >= 160.0) {
                RiverChute.LandingProbe retry = probeLanding(island, drainage, reach, scale, shifted, bendSign, side, oxbows);
                if (retry.ok()) {
                    entry = retry;
                    effStart = shifted;
                }
            }
        }

        if (!entry.ok()) {
            return RiverChute.CandidateFit.fail(entry.reason());
        }

        RiverChute.LandingProbe exit = probeLanding(island, drainage, reach, scale, effEnd, bendSign, side, oxbows);
        if (!exit.ok() && exit.reason() == RiverChute.RejectReason.WATER_OR_LAKE) {
            double shifted = TerrainNoise.lerp(effStart, effEnd, 0.9);
            if (reach.arcLengthBlocks(effStart, shifted) >= 160.0) {
                RiverChute.LandingProbe retry = probeLanding(island, drainage, reach, scale, shifted, bendSign, side, oxbows);
                if (retry.ok()) {
                    exit = retry;
                    effEnd = shifted;
                }
            }
        }

        if (!exit.ok()) {
            return RiverChute.CandidateFit.fail(exit.reason());
        }

        double effSegLen = effStart == tStart && effEnd == tEnd ? segLen : reach.arcLengthBlocks(effStart, effEnd);
        if (effSegLen < 160.0) {
            return RiverChute.CandidateFit.fail(RiverChute.RejectReason.WATER_OR_LAKE);
        }

        double localBankRun = Math.max(apexWidth * Math.max(0.25, outer - 1.0), 32.0);
        double maxExtra = Math.min(64.0, effSegLen * 0.22);
        RiverChute.CandidateFit best = null;
        int flatCount = 0;
        int steepCount = 0;
        int waterCount = 0;
        boolean hitOxbow = false;
        RiverChute.RejectReason midBandReason = RiverChute.RejectReason.WATER_OR_LAKE;

        double[] stCx = new double[24];
        double[] stCz = new double[24];
        double[] stNx = new double[24];
        double[] stNz = new double[24];
        double[] stWBlocks = new double[24];
        double[] stWY = new double[24];
        double[] stRampSwell = new double[24];
        double[] stBaseMargin = new double[24];
        double entryMargin = entry.offsetBlocks() - reach.width(effStart) * scale;
        double exitMargin = exit.offsetBlocks() - reach.width(effEnd) * scale;
        boolean stationSpeedInvalid = false;
        for (int i = 1; i < 24; i++) {
            double u = i / 24.0;
            double t = TerrainNoise.lerp(effStart, effEnd, u);
            double vel = reach.waveVelocityValue(t);
            double tx = reach.directionXWithVelocity(t, vel);
            double tz = reach.directionZWithVelocity(t, vel);
            double speed = Math.sqrt(tx * tx + tz * tz);
            if (speed < 1.0E-6) {
                stationSpeedInvalid = true;
                break;
            }
            stNx[i] = -tz / speed * bendSign * side;
            stNz[i] = tx / speed * bendSign * side;
            double wv = reach.waveValue(t);
            stCx[i] = island.originX + reach.xWithWave(t, wv);
            stCz[i] = island.originZ + reach.zWithWave(t, wv);
            stWBlocks[i] = reach.width(t) * scale;
            stWY[i] = reach.water(t);
            double rampEnv = TerrainNoise.smoother(0.0, 0.2, u) * (1.0 - TerrainNoise.smoother(0.8, 1.0, u));
            stBaseMargin[i] = TerrainNoise.lerp(entryMargin, exitMargin, u);
            stRampSwell[i] = rampEnv * (1.0 + 0.1 * Math.sin(Math.PI * u));
        }

        for (int bIdx = 0; bIdx < BENCH_RUN_FRACTIONS.length; bIdx++) {
            double nominalExtra = TerrainNoise.clamp(BENCH_RUN_FRACTIONS[bIdx] * localBankRun, 8.0, maxExtra);
            RiverChute.CandidateFit fit = stationSpeedInvalid
                ? RiverChute.CandidateFit.fail(RiverChute.RejectReason.WATER_OR_LAKE)
                : evaluateBenchArc(
                    island, drainage, reach, scale, effStart, effEnd, effSegLen, side, entry, exit, nominalExtra, oxbows,
                    stCx, stCz, stNx, stNz, stWBlocks, stWY, stRampSwell, stBaseMargin, v3
                );
            if (fit.chute() != null) {
                if (best == null || fit.score() < best.score()) {
                    best = fit;
                }
            } else {
                if (bIdx == 1) {
                    midBandReason = fit.reason();
                }

                switch (fit.reason()) {
                    case FLAT:
                        flatCount++;
                        break;
                    case STEEP:
                        steepCount++;
                        break;
                    case WATER_OR_LAKE:
                    default:
                        waterCount++;
                        break;
                    case OXBOW:
                        hitOxbow = true;
                }
            }
        }

        if (best != null) {
            return best;
        } else if (hitOxbow) {
            return RiverChute.CandidateFit.fail(RiverChute.RejectReason.OXBOW);
        } else if (flatCount >= 2 && flatCount >= steepCount) {
            return RiverChute.CandidateFit.fail(RiverChute.RejectReason.FLAT);
        } else {
            return steepCount < 2 && steepCount <= waterCount
                ? RiverChute.CandidateFit.fail(midBandReason)
                : RiverChute.CandidateFit.fail(RiverChute.RejectReason.STEEP);
        }
    }

    private static RiverChute.LandingProbe probeLanding(
        Island island, Drainage drainage, RiverReach reach, double scale, double t, double bendSign, int side, RiverChute.OxbowIndex oxbows
    ) {
        double cx = island.originX + reach.x(t);
        double cz = island.originZ + reach.z(t);
        double tx = reach.directionX(t);
        double tz = reach.directionZ(t);
        double speed = Math.hypot(tx, tz);
        if (speed < 1.0E-6) {
            return RiverChute.LandingProbe.fail(RiverChute.RejectReason.WATER_OR_LAKE);
        }

        double nx = -tz / speed * bendSign * side;
        double nz = tx / speed * bendSign * side;
        double waterY = reach.water(t);
        double widthBlocks = reach.width(t) * scale;
        double marginSample = 44.0 / scale;
        double rMin = Math.max(1.0, widthBlocks * 0.4);
        double rMax = widthBlocks * 1.65 + 24.0;
        boolean sawWet = false;
        double lastWetR = -1.0;
        boolean sawSteep = false;
        boolean sawFlatDry = false;
        double r = rMin;

        while (true) {
            label112: {
                if (r <= rMax) {
                    double px = cx + nx * (r / scale);
                    double pz = cz + nz * (r / scale);
                    if (!insideIslandMargin(island, px, pz, marginSample)) {
                        return RiverChute.LandingProbe.fail(RiverChute.RejectReason.WATER_OR_LAKE);
                    }

                    if (island.inlandAt(px, pz) < 0.015) {
                        return RiverChute.LandingProbe.fail(RiverChute.RejectReason.WATER_OR_LAKE);
                    }

                    if (nearOxbow(px, pz, scale, oxbows, 60.0, 140.0)) {
                        return RiverChute.LandingProbe.fail(RiverChute.RejectReason.OXBOW);
                    }

                    double raw = island.height(px, pz);
                    if (insideAnyLake(drainage, px, pz, raw)) {
                        return RiverChute.LandingProbe.fail(RiverChute.RejectReason.WATER_OR_LAKE);
                    }

                    Drainage.Channel ch = drainage.channel(px, pz, raw);
                    if (ch.caveCeiling() > 0.0) {
                        return RiverChute.LandingProbe.fail(RiverChute.RejectReason.WATER_OR_LAKE);
                    }

                    if (ch.wet()) {
                        sawWet = true;
                        lastWetR = r;
                        break label112;
                    }

                    if (!sawWet || ch == Drainage.NO_CHANNEL || ch.distance() < 1.02) {
                        break label112;
                    }

                    double shaped = raw - ch.carve();
                    if (shaped > waterY + 4.0) {
                        sawSteep = true;
                    } else {
                        if (shaped < waterY + 1.0) {
                            sawFlatDry = true;
                            break label112;
                        }

                        if (r - lastWetR > 16.0) {
                            if (sawFlatDry) {
                                return RiverChute.LandingProbe.fail(RiverChute.RejectReason.FLAT);
                            }
                        } else if (!landingSlopeWalkable(island, drainage, cx, cz, nx, nz, scale, lastWetR, r, waterY)) {
                            sawSteep = true;
                        } else {
                            double outX = cx + nx * ((r + 2.0) / scale);
                            double outZ = cz + nz * ((r + 2.0) / scale);
                            if (!insideIslandMargin(island, outX, outZ, marginSample) || island.inlandAt(outX, outZ) < 0.015) {
                                return RiverChute.LandingProbe.fail(RiverChute.RejectReason.WATER_OR_LAKE);
                            }

                            double outRaw = island.height(outX, outZ);
                            if (insideAnyLake(drainage, outX, outZ, outRaw)) {
                                return RiverChute.LandingProbe.fail(RiverChute.RejectReason.WATER_OR_LAKE);
                            }

                            Drainage.Channel outCh = drainage.channel(outX, outZ, outRaw);
                            if (outCh.wet() || outCh.caveCeiling() > 0.0) {
                                return RiverChute.LandingProbe.fail(RiverChute.RejectReason.WATER_OR_LAKE);
                            }

                            double outShaped = outRaw - outCh.carve();
                            if (!(outShaped - shaped > 2.2)) {
                                return RiverChute.LandingProbe.valid(r, px, pz, shaped);
                            }

                            sawSteep = true;
                        }
                    }
                }

                if (sawFlatDry && !sawSteep) {
                    return RiverChute.LandingProbe.fail(RiverChute.RejectReason.FLAT);
                }

                return RiverChute.LandingProbe.fail(sawSteep ? RiverChute.RejectReason.STEEP : RiverChute.RejectReason.WATER_OR_LAKE);
            }

            r++;
        }
    }

    private static boolean landingSlopeWalkable(
        Island island, Drainage drainage, double cx, double cz, double nx, double nz, double scale, double rStart, double rEnd, double waterY
    ) {
        int steps = Math.max(2, (int)Math.ceil((rEnd - rStart) * 1.5));
        double stepLen = Math.max(0.5, (rEnd - rStart) / steps);
        double waterFloor = Math.floor(waterY + 1.0E-8);
        double prevY = waterFloor;
        boolean leftWater = false;

        for (int i = 1; i <= steps; i++) {
            double r = TerrainNoise.lerp(rStart, rEnd, (double)i / steps);
            double px = cx + nx * (r / scale);
            double pz = cz + nz * (r / scale);
            double raw = island.height(px, pz);
            Drainage.Channel ch = drainage.channel(px, pz, raw);
            if (ch.caveCeiling() > 0.0) {
                return false;
            }

            if (ch.wet()) {
                prevY = waterFloor;
            } else {
                double y = raw - ch.carve();
                if (!leftWater) {
                    leftWater = true;
                    if (y - waterY > 1.85) {
                        return false;
                    }
                } else if (Math.abs(y - prevY) > 1.15 * Math.max(1.0, stepLen)) {
                    return false;
                }

                prevY = y;
            }
        }

        return true;
    }

    private static RiverChute.CandidateFit evaluateBenchArc(
        Island island,
        Drainage drainage,
        RiverReach reach,
        double scale,
        double tStart,
        double tEnd,
        double segLen,
        int side,
        RiverChute.LandingProbe entry,
        RiverChute.LandingProbe exit,
        double nominalExtra,
        RiverChute.OxbowIndex oxbows,
        double[] stCx,
        double[] stCz,
        double[] stNx,
        double[] stNz,
        double[] stWBlocks,
        double[] stWY,
        double[] stRampSwell,
        double[] stBaseMargin,
        boolean v3
    ) {
        int n = 24;
        double[] arcX = new double[25];
        double[] arcZ = new double[25];
        double[] water = new double[25];
        double marginSample = 48.0 / scale;
        arcX[0] = entry.x();
        arcZ[0] = entry.z();
        water[0] = reach.water(tStart);
        arcX[24] = exit.x();
        arcZ[24] = exit.z();
        water[24] = reach.water(tEnd);

        for (int i = 1; i < 24; i++) {
            double nx = stNx[i];
            double nz = stNz[i];
            double cx = stCx[i];
            double cz = stCz[i];
            double wBlocks = stWBlocks[i];
            double wY = stWY[i];
            water[i] = wY;
            double baseMargin = stBaseMargin[i];
            double extra = nominalExtra * stRampSwell[i];
            if (i >= 3 && i <= 21) {
                double bestExtra = extra;
                double bestErr = Double.POSITIVE_INFINITY;

                for (double shift : SHIFT_CANDIDATES) {
                    double candExtra = TerrainNoise.clamp(extra + shift, 6.0, 72.0);
                    double offSample = (wBlocks + baseMargin + candExtra) / scale;
                    double px = cx + nx * offSample;
                    double pz = cz + nz * offSample;
                    if (insideIslandMargin(island, px, pz, marginSample)) {
                        double raw = island.height(px, pz);
                        double rawDelta = raw - wY;
                        if (!(rawDelta < 3.4) && !(rawDelta > 44.0)) {
                            Drainage.Channel ch = drainage.channel(px, pz, raw);
                            if (!ch.wet() && !(ch.caveCeiling() > 0.0) && (ch == Drainage.NO_CHANNEL || !(ch.distance() < 1.14))) {
                                double shapedDelta = raw - ch.carve() - wY;
                                if (!(shapedDelta < 3.4) && !(shapedDelta > 12.0)) {
                                    double err = Math.abs(shapedDelta - 6.5) + Math.abs(shift) * 0.05;
                                    if (err < bestErr) {
                                        bestErr = err;
                                        bestExtra = candExtra;
                                    }
                                }
                            }
                        }
                    }
                }

                extra = bestExtra;
            }

            double offSample = (wBlocks + baseMargin + extra) / scale;
            arcX[i] = cx + nx * offSample;
            arcZ[i] = cz + nz * offSample;
        }

        double[] tmpX = new double[25];
        double[] tmpZ = new double[25];

        for (int pass = 0; pass < 4; pass++) {
            tmpX[0] = arcX[0];
            tmpZ[0] = arcZ[0];
            tmpX[24] = arcX[24];
            tmpZ[24] = arcZ[24];

            for (int i = 1; i < 24; i++) {
                tmpX[i] = TerrainNoise.lerp(arcX[i], 0.5 * (arcX[i - 1] + arcX[i + 1]), 0.34);
                tmpZ[i] = TerrainNoise.lerp(arcZ[i], 0.5 * (arcZ[i - 1] + arcZ[i + 1]), 0.34);
            }

            System.arraycopy(tmpX, 0, arcX, 0, 25);
            System.arraycopy(tmpZ, 0, arcZ, 0, 25);
        }

        double[] arcS = new double[25];
        double prevDx = 0.0;
        double prevDz = 0.0;

        for (int i = 0; i < 24; i++) {
            double dx = arcX[i + 1] - arcX[i];
            double dz = arcZ[i + 1] - arcZ[i];
            double stepBlocks = Math.hypot(dx, dz) * scale;
            if (stepBlocks < 3.0 || stepBlocks > 30.0) {
                return RiverChute.CandidateFit.fail(RiverChute.RejectReason.WATER_OR_LAKE);
            }

            double ux = dx / (stepBlocks / scale);
            double uz = dz / (stepBlocks / scale);
            if (i > 0 && ux * prevDx + uz * prevDz < 0.6) {
                return RiverChute.CandidateFit.fail(RiverChute.RejectReason.WATER_OR_LAKE);
            }

            prevDx = ux;
            prevDz = uz;
            arcS[i + 1] = arcS[i] + stepBlocks;
        }

        double totalArcLen = arcS[24];
        if (!(totalArcLen < 145.0) && !(totalArcLen > 540.0)) {
            double[] raw = new double[25];
            double[] shaped = new double[25];
            int flatSamples = 0;
            int steepSamples = 0;
            double benchRawSum = 0.0;
            double benchShapedSum = 0.0;
            int benchCount = 0;

            for (int i = 0; i <= 24; i++) {
                double px = arcX[i];
                double pz = arcZ[i];
                if (!insideIslandMargin(island, px, pz, marginSample)) {
                    return RiverChute.CandidateFit.fail(RiverChute.RejectReason.WATER_OR_LAKE);
                }

                if (island.inlandAt(px, pz) < 0.015) {
                    return RiverChute.CandidateFit.fail(RiverChute.RejectReason.WATER_OR_LAKE);
                }

                if (nearOxbow(px, pz, scale, oxbows, 60.0, 140.0)) {
                    return RiverChute.CandidateFit.fail(RiverChute.RejectReason.OXBOW);
                }

                raw[i] = island.height(px, pz);
                if (insideAnyLake(drainage, px, pz, raw[i])) {
                    return RiverChute.CandidateFit.fail(RiverChute.RejectReason.WATER_OR_LAKE);
                }

                Drainage.Channel ch = drainage.channel(px, pz, raw[i]);
                if (ch.wet() || ch.caveCeiling() > 0.0) {
                    return RiverChute.CandidateFit.fail(RiverChute.RejectReason.WATER_OR_LAKE);
                }

                if (i >= 3 && i <= 21 && ch != Drainage.NO_CHANNEL && ch.distance() < 1.13) {
                    return RiverChute.CandidateFit.fail(RiverChute.RejectReason.WATER_OR_LAKE);
                }

                if (ch != Drainage.NO_CHANNEL && ch.water() > water[i] + 3.0) {
                    return RiverChute.CandidateFit.fail(RiverChute.RejectReason.WATER_OR_LAKE);
                }

                double baseCarve = ch != Drainage.NO_CHANNEL && raw[i] - ch.water() < 48.0 ? ch.carve() : 0.0;
                shaped[i] = raw[i] - baseCarve;
                double refW = ch != Drainage.NO_CHANNEL ? Math.max(water[i], ch.water()) : water[i];
                water[i] = refW;
                if (shaped[i] < refW + 1.0) {
                    return RiverChute.CandidateFit.fail(RiverChute.RejectReason.FLAT);
                }

                int i0 = Math.max(0, i - 1);
                int i1 = Math.min(24, i + 1);
                double tdx = arcX[i1] - arcX[i0];
                double tdz = arcZ[i1] - arcZ[i0];
                double tlen = Math.max(1.0E-6, Math.hypot(tdx, tdz));
                double cnx = -tdz / tlen;
                double cnz = tdx / tlen;
                double leftShaped = shaped[i];
                double rightShaped = shaped[i];
                int var152 = 0;

                while (var152 < SIDE_SIGNS.length) {
                    int dir = SIDE_SIGNS[var152];
                    double sx = px + cnx * (dir * 3.0 / scale);
                    double sz = pz + cnz * (dir * 3.0 / scale);
                    if (insideIslandMargin(island, sx, sz, marginSample) && !(island.inlandAt(sx, sz) < 0.015)) {
                        double sRaw = island.height(sx, sz);
                        if (insideAnyLake(drainage, sx, sz, sRaw)) {
                            return RiverChute.CandidateFit.fail(RiverChute.RejectReason.WATER_OR_LAKE);
                        }

                        Drainage.Channel sCh = drainage.channel(sx, sz, sRaw);
                        if (i < 2 || i > 22 || !sCh.wet() && !(sCh.caveCeiling() > 0.0)) {
                            double sCarve = sCh != Drainage.NO_CHANNEL && sRaw - sCh.water() < 48.0 ? sCh.carve() : 0.0;
                            double sShaped = sRaw - sCarve;
                            if (dir < 0) {
                                leftShaped = sShaped;
                            } else {
                                rightShaped = sShaped;
                            }

                            var152++;
                            continue;
                        }

                        return RiverChute.CandidateFit.fail(RiverChute.RejectReason.WATER_OR_LAKE);
                    }

                    return RiverChute.CandidateFit.fail(RiverChute.RejectReason.WATER_OR_LAKE);
                }

                if (i >= 4 && i <= 20) {
                    double rawAbove = raw[i] - refW;
                    double shapedAbove = shaped[i] - refW;
                    benchRawSum += rawAbove;
                    benchShapedSum += shapedAbove;
                    benchCount++;
                    if (rawAbove < 3.5 || shapedAbove < 3.6) {
                        flatSamples++;
                    }

                    if (rawAbove > 44.0 || shapedAbove > 13.5 || Math.abs(rightShaped - leftShaped) > 7.2) {
                        steepSamples++;
                    }
                } else if (raw[i] > refW + 44.0 || shaped[i] > refW + 13.5) {
                    steepSamples++;
                }
            }

            double meanBenchRaw = benchRawSum / Math.max(1, benchCount);
            double meanBenchShaped = benchShapedSum / Math.max(1, benchCount);
            if (flatSamples > 2 || meanBenchRaw < 4.5 || meanBenchShaped < 4.2) {
                return RiverChute.CandidateFit.fail(RiverChute.RejectReason.FLAT);
            }

            if (steepSamples <= 2 && !(meanBenchRaw > 42.0) && !(meanBenchShaped > 11.5)) {
                double[] smoothWater = (double[])water.clone();
                smoothInterior(smoothWater, 2);
                double[] delta = new double[25];
                delta[0] = shaped[0] - smoothWater[0];
                delta[24] = shaped[24] - smoothWater[24];

                for (int i = 4; i <= 20; i++) {
                    double natDelta = shaped[i] - smoothWater[i];
                    double rawCap = raw[i] - smoothWater[i] - 0.05;
                    delta[i] = Math.min(rawCap, TerrainNoise.clamp(natDelta, 4.0, 10.0));
                }

                for (int pass = 0; pass < 6; pass++) {
                    double[] next = (double[])delta.clone();

                    for (int i = 4; i <= 20; i++) {
                        double prev = delta[Math.max(4, i - 1)];
                        double after = delta[Math.min(20, i + 1)];
                        double smoothed = 0.25 * prev + 0.5 * delta[i] + 0.25 * after;
                        double rawCap = raw[i] - smoothWater[i] - 0.05;
                        next[i] = Math.min(rawCap, TerrainNoise.clamp(smoothed, 4.0, 10.0));
                    }

                    System.arraycopy(next, 4, delta, 4, 17);
                }

                for (int i = 1; i < 4; i++) {
                    double target = TerrainNoise.lerp(delta[0], delta[4], TerrainNoise.smoother(0.0, 4.0, i));
                    double nat = shaped[i] - smoothWater[i];
                    double rawCap = raw[i] - smoothWater[i];
                    delta[i] = Math.min(rawCap, TerrainNoise.lerp(nat, target, 0.65));
                }

                for (int i = 21; i < 24; i++) {
                    double target = TerrainNoise.lerp(delta[20], delta[24], TerrainNoise.smoother(20.0, 24.0, i));
                    double nat = shaped[i] - smoothWater[i];
                    double rawCap = raw[i] - smoothWater[i];
                    delta[i] = Math.min(rawCap, TerrainNoise.lerp(nat, target, 0.65));
                }

                smoothInterior(delta, 2);
                double[] arcYold = new double[25];
                double rmsDiff = 0.0;

                for (int i = 0; i <= 24; i++) {
                    double rawCap = raw[i] - smoothWater[i];
                    if (i >= 4 && i <= 20) {
                        if (rawCap < 3.85) {
                            return RiverChute.CandidateFit.fail(RiverChute.RejectReason.FLAT);
                        }

                        delta[i] = TerrainNoise.clamp(Math.min(delta[i], rawCap), 4.0, 10.0);
                    } else if (i > 0 && i < 24) {
                        delta[i] = Math.min(delta[i], rawCap);
                    }

                    arcYold[i] = smoothWater[i] + delta[i];
                    double diff = arcYold[i] - shaped[i];
                    if (diff > 1.85) {
                        return RiverChute.CandidateFit.fail(RiverChute.RejectReason.FLAT);
                    }

                    if (diff < -1.85) {
                        return RiverChute.CandidateFit.fail(RiverChute.RejectReason.STEEP);
                    }

                    if (arcYold[i] > raw[i] + 0.1) {
                        return RiverChute.CandidateFit.fail(RiverChute.RejectReason.FLAT);
                    }

                    rmsDiff += diff * diff;
                }

                rmsDiff = Math.sqrt(rmsDiff / 25.0);
                int midIdx = 12;
                int midY = (int)Math.floor(arcYold[midIdx]);
                double resAbove = island.resistance(arcX[midIdx], midY + 3, arcZ[midIdx], scale);
                double resBelow = island.resistance(arcX[midIdx], midY - 2, arcZ[midIdx], scale);
                double geologicalContact = TerrainNoise.clamp(
                    0.55 * resBelow + 0.45 * TerrainNoise.clamp((resBelow - resAbove) * 2.5 + 0.5, 0.0, 1.0), 0.0, 1.0
                );
                long chuteSeed = TerrainNoise.hash(island.seed + 3917L + side * 73L, Math.round(reach.x), Math.round(reach.z));
                int pocketCount = TerrainNoise.unit(TerrainNoise.mix(chuteSeed + 11L)) < 0.55 ? 2 : 3;
                double[] pocketU = new double[pocketCount];
                double[] pocketHalfU = new double[pocketCount];
                double[] pocketLat = new double[pocketCount];
                double contactScale = TerrainNoise.lerp(1.04, 0.9, geologicalContact);
                if (pocketCount == 2) {
                    pocketU[0] = 0.32 + 0.03 * TerrainNoise.signed(TerrainNoise.mix(chuteSeed + 21L));
                    pocketU[1] = 0.68 + 0.03 * TerrainNoise.signed(TerrainNoise.mix(chuteSeed + 22L));

                    for (int p = 0; p < 2; p++) {
                        pocketHalfU[p] = TerrainNoise.lerp(0.062, 0.08, TerrainNoise.unit(TerrainNoise.mix(chuteSeed + 31L + p))) * contactScale;
                        pocketLat[p] = 0.55 * TerrainNoise.signed(TerrainNoise.mix(chuteSeed + 41L + p));
                    }
                } else {
                    pocketU[0] = 0.28 + 0.018 * TerrainNoise.signed(TerrainNoise.mix(chuteSeed + 21L));
                    pocketU[1] = 0.5 + 0.02 * TerrainNoise.signed(TerrainNoise.mix(chuteSeed + 22L));
                    pocketU[2] = 0.72 + 0.018 * TerrainNoise.signed(TerrainNoise.mix(chuteSeed + 23L));

                    for (int p = 0; p < 3; p++) {
                        pocketHalfU[p] = TerrainNoise.lerp(0.048, 0.06, TerrainNoise.unit(TerrainNoise.mix(chuteSeed + 31L + p))) * contactScale;
                        pocketLat[p] = 0.55 * TerrainNoise.signed(TerrainNoise.mix(chuteSeed + 41L + p));
                    }
                }

                double treadHalfWidth = v3
                    ? TerrainNoise.lerp(1.6, 3.8, TerrainNoise.unit(TerrainNoise.mix(chuteSeed + 59L)) * (0.6 + 0.4 * (1.0 - geologicalContact)))
                    : 2.25;
                double totalHalfWidth = v3
                    ? TerrainNoise.lerp(6.2, 11.8, TerrainNoise.unit(TerrainNoise.mix(chuteSeed + 61L)))
                    : 8.0;
                double pad = Math.max(9.0, totalHalfWidth + 1.0) / scale;
                double minX = Double.POSITIVE_INFINITY;
                double maxX = Double.NEGATIVE_INFINITY;
                double minZ = Double.POSITIVE_INFINITY;
                double maxZ = Double.NEGATIVE_INFINITY;

                for (int i = 0; i <= 24; i++) {
                    if (arcX[i] < minX) {
                        minX = arcX[i];
                    }

                    if (arcX[i] > maxX) {
                        maxX = arcX[i];
                    }

                    if (arcZ[i] < minZ) {
                        minZ = arcZ[i];
                    }

                    if (arcZ[i] > maxZ) {
                        maxZ = arcZ[i];
                    }
                }

                RiverChute candidate = new RiverChute(
                    arcX,
                    arcZ,
                    arcS,
                    arcYold,
                    smoothWater,
                    tStart,
                    tEnd,
                    side,
                    arcX[0],
                    arcZ[0],
                    arcX[24],
                    arcZ[24],
                    pocketU,
                    pocketHalfU,
                    pocketLat,
                    geologicalContact,
                    minX - pad,
                    maxX + pad,
                    minZ - pad,
                    maxZ + pad,
                    scale,
                    treadHalfWidth,
                    totalHalfWidth,
                    segLen,
                    chuteSeed,
                    v3
                );
                RiverChute.RejectReason walkReject = verifyDenseWalk(island, drainage, candidate, scale, oxbows);
                if (walkReject != RiverChute.RejectReason.NONE) {
                    return RiverChute.CandidateFit.fail(walkReject);
                }

                double centerDelta = Math.abs(meanBenchShaped - 6.5);
                double score = rmsDiff * 1.4 + centerDelta * 0.25 - geologicalContact * 0.15;
                return new RiverChute.CandidateFit(candidate, score, RiverChute.RejectReason.NONE);
            } else {
                return RiverChute.CandidateFit.fail(RiverChute.RejectReason.STEEP);
            }
        } else {
            return RiverChute.CandidateFit.fail(RiverChute.RejectReason.WATER_OR_LAKE);
        }
    }

    private static RiverChute.RejectReason verifyDenseWalk(Island island, Drainage drainage, RiverChute candidate, double scale, RiverChute.OxbowIndex oxbows) {
        int steps = Math.max(40, (int)Math.ceil(candidate.arcLengthBlocks()));
        double totalLen = candidate.arcLengthBlocks();
        double uBenchStart = candidate.arcS[4] / totalLen;
        double uBenchEnd = candidate.arcS[20] / totalLen;
        double prevFinalY = 0.0;
        int prevBlockX = Integer.MIN_VALUE;
        int prevBlockZ = Integer.MIN_VALUE;
        int prevBlockY = Integer.MIN_VALUE;
        double marginSample = 40.0 / scale;
        int k = 0;

        while (k <= steps) {
            double u = (double)k / steps;
            double px = candidate.sampleX(u);
            double pz = candidate.sampleZ(u);
            if (insideIslandMargin(island, px, pz, marginSample) && !(island.inlandAt(px, pz) < 0.015)) {
                if (nearOxbow(px, pz, scale, oxbows, 50.0, 130.0)) {
                    return RiverChute.RejectReason.OXBOW;
                }

                double raw = island.height(px, pz);
                if (insideAnyLake(drainage, px, pz, raw)) {
                    return RiverChute.RejectReason.WATER_OR_LAKE;
                }

                Drainage.Channel ch = drainage.channel(px, pz, raw);
                if (!ch.wet() && !(ch.caveCeiling() > 0.0)) {
                    boolean hasReach = ch != Drainage.NO_CHANNEL;
                    if (k >= 5 && k <= steps - 5 && hasReach && ch.distance() <= 1.08) {
                        return RiverChute.RejectReason.WATER_OR_LAKE;
                    }

                    double baseCarve = hasReach && raw - ch.water() < 48.0 ? ch.carve() : 0.0;
                    double shaped = raw - baseCarve;
                    double bankFade = hasReach ? TerrainNoise.smoother(1.05, 1.2, ch.distance()) : 1.0;
                    double chWater = hasReach ? ch.water() : Double.NaN;
                    double terraced = candidate.shapeChannelColumn(px, pz, raw, shaped, chWater, bankFade, null);
                    double finalY = Double.isNaN(terraced) ? shaped : terraced;
                    double refWater = candidate.sampleWater(u);
                    if (finalY < refWater + 1.0) {
                        return RiverChute.RejectReason.FLAT;
                    }

                    if (u >= uBenchStart && u <= uBenchEnd) {
                        if (raw < refWater + 3.4 || finalY < refWater + 3.8) {
                            return RiverChute.RejectReason.FLAT;
                        }

                        if (raw > refWater + 44.0 || finalY > refWater + 11.0) {
                            return RiverChute.RejectReason.STEEP;
                        }
                    }

                    if (k > 0) {
                        double maxStep = candidate.cutOnly() ? 0.62 : 0.85;
                        if (Math.abs(finalY - prevFinalY) > maxStep) {
                            return RiverChute.RejectReason.STEEP;
                        }

                        if (Math.abs((int)Math.floor(finalY) - (int)Math.floor(prevFinalY)) > 1) {
                            return RiverChute.RejectReason.STEEP;
                        }
                    }
                    if (candidate.cutOnly()) {
                        int bx = (int)Math.round((px - TerrainEngine.ORIGIN_X) * scale);
                        int bz = (int)Math.round((pz - TerrainEngine.ORIGIN_Z) * scale);
                        if (bx != prevBlockX || bz != prevBlockZ) {
                            double bwx = bx / scale + TerrainEngine.ORIGIN_X;
                            double bwz = bz / scale + TerrainEngine.ORIGIN_Z;
                            double bRaw = island.height(bwx, bwz);
                            Drainage.Channel bCh = drainage.channel(bwx, bwz, bRaw);
                            double bBaseCarve = bCh != Drainage.NO_CHANNEL && bRaw - bCh.water() < 48.0 ? bCh.carve() : 0.0;
                            double bShaped = bRaw - bBaseCarve;
                            double bBankFade = bCh != Drainage.NO_CHANNEL ? TerrainNoise.smoother(1.05, 1.2, bCh.distance()) : 1.0;
                            double bTerraced = candidate.shapeChannelColumn(bwx, bwz, bRaw, bShaped, bCh != Drainage.NO_CHANNEL ? bCh.water() : Double.NaN, bBankFade, null);
                            int bY = (int)Math.floor(Double.isNaN(bTerraced) ? bShaped : bTerraced);
                            if (prevBlockY != Integer.MIN_VALUE && Math.max(Math.abs(bx - prevBlockX), Math.abs(bz - prevBlockZ)) == 1 && Math.abs(bY - prevBlockY) > 1) {
                                return RiverChute.RejectReason.STEEP;
                            }
                            prevBlockX = bx;
                            prevBlockZ = bz;
                            prevBlockY = bY;
                        }
                    }

                    prevFinalY = finalY;
                    k++;
                    continue;
                }

                return RiverChute.RejectReason.WATER_OR_LAKE;
            }

            return RiverChute.RejectReason.WATER_OR_LAKE;
        }

        for (int p = 0; p < candidate.pocketCount(); p++) {
            double pu = candidate.pocketU[p];
            if (candidate.gravelPocket(candidate.sampleX(pu), candidate.sampleZ(pu)) <= 0.5) {
                return RiverChute.RejectReason.FLAT;
            }
        }

        return RiverChute.RejectReason.NONE;
    }

    private static void smoothInterior(double[] values, int passes) {
        int n = values.length - 1;
        double[] next = new double[values.length];

        for (int pass = 0; pass < passes; pass++) {
            next[0] = values[0];
            next[n] = values[n];

            for (int i = 1; i < n; i++) {
                next[i] = 0.25 * values[i - 1] + 0.5 * values[i] + 0.25 * values[i + 1];
            }

            System.arraycopy(next, 0, values, 0, values.length);
        }
    }

    double shapeHeight(double wx, double wz, double currentHeight, double currentWater) {
        double[] hit = PROJ_SCRATCH.get();
        return !this.project(wx, wz, hit) ? currentHeight : this.evaluateShape(wx, wz, currentHeight, currentWater, hit);
    }

    double shapeChannelColumn(double wx, double wz, double rawSurface, double shaped, double channelWater, double bankFade, double[] waterOut) {
        if (bankFade <= 0.0) {
            return Double.NaN;
        }

        double[] hit = PROJ_SCRATCH.get();
        if (!this.project(wx, wz, hit)) {
            return Double.NaN;
        }

        double localWater = hit[4];
        double refWater = Double.isNaN(channelWater) ? localWater : Math.max(channelWater, localWater);
        if (!(rawSurface <= refWater + 3.0) && !(rawSurface - refWater >= 48.0)) {
            double rawFade = TerrainNoise.smoother(3.0, 3.8, rawSurface - refWater);
            double candidate = this.evaluateShape(wx, wz, shaped, refWater, hit);
            if (candidate == shaped) {
                return Double.NaN;
            }

            double delta = (candidate - shaped) * (bankFade * rawFade);
            if (Math.abs(delta) < 1.0E-9) {
                return Double.NaN;
            }

            double maxFill = this.cutOnly ? 0.0 : 1.98;
            double terraced = shaped + Math.clamp(delta, -1.98, maxFill);
            terraced = Math.min(rawSurface, Math.max(refWater + 1.5, terraced));
            terraced = shaped + Math.clamp(terraced - shaped, -1.98, maxFill);
            if (Math.abs(terraced - shaped) < 1.0E-9) {
                return Double.NaN;
            }

            if (waterOut != null) {
                waterOut[0] = refWater;
            }

            return terraced;
        } else {
            return Double.NaN;
        }
    }

    private double evaluateShape(double wx, double wz, double currentHeight, double currentWater, double[] hit) {
        double u = hit[0];
        double distBlocks = hit[1];
        double yOld = hit[3];
        double localWater = hit[4];
        double refWater = Double.isNaN(currentWater) ? localWater : Math.max(currentWater, localWater);
        if (currentHeight < refWater + 1.5) {
            return currentHeight;
        }

        double endTaper = TerrainNoise.smoother(0.0, 0.09, u) * (1.0 - TerrainNoise.smoother(0.91, 1.0, u));
        if (endTaper <= 0.0) {
            return currentHeight;
        }

        double benchCore = TerrainNoise.smoother(0.08, 0.2, u) * (1.0 - TerrainNoise.smoother(0.8, 0.92, u));
        double edgeWarp = 0.45 * TerrainNoise.simplex(this.seed + 109L, wx * this.scale, wz * this.scale, 14.0);
        double effectiveTread = TerrainNoise.lerp(1.5, this.treadHalfWidth, benchCore);
        double effectiveTotal = Math.max(effectiveTread + 2.5, TerrainNoise.lerp(5.2, this.totalHalfWidth, benchCore) + edgeWarp);
        if (distBlocks >= effectiveTotal) {
            return currentHeight;
        }

        double crossWeight = 1.0 - TerrainNoise.smoother(effectiveTread, effectiveTotal, distBlocks);
        double dryGuard = TerrainNoise.smoother(1.5, 2.5, currentHeight - refWater);
        double weight = crossWeight * endTaper * dryGuard;
        if (weight <= 0.0) {
            return currentHeight;
        }

        double maxFill = this.cutOnly ? 0.0 : 1.98;
        double clampedDelta = Math.clamp(yOld - currentHeight, -1.98, maxFill);
        double adjusted = currentHeight + clampedDelta * weight;
        if (adjusted < refWater + 1.5) {
            adjusted = refWater + 1.5;
        }

        return currentHeight + Math.clamp(adjusted - currentHeight, -1.98, maxFill);
    }

    double gravelPocket(double wx, double wz) {
        double[] hit = PROJ_SCRATCH.get();
        if (!this.project(wx, wz, hit)) {
            return 0.0;
        }

        double u = hit[0];
        double distBlocks = hit[1];
        double signedLat = hit[2];
        if (!(u <= 0.2) && !(u >= 0.8) && !(distBlocks >= this.treadHalfWidth + 1.1)) {
            double benchEnv = TerrainNoise.smoother(0.2, 0.24, u) * (1.0 - TerrainNoise.smoother(0.76, 0.8, u));
            if (benchEnv <= 0.0) {
                return 0.0;
            }

            double best = 0.0;
            double latScale = this.treadHalfWidth * 0.9;

            for (int p = 0; p < this.pocketU.length; p++) {
                double du = (u - this.pocketU[p]) / this.pocketHalfU[p];
                if (!(Math.abs(du) >= 1.15)) {
                    double dLat = (signedLat - this.pocketLat[p]) / latScale;
                    double edgeNoise = 0.14 * TerrainNoise.simplex(this.seed + 41L + p * 7L, wx * this.scale, wz * this.scale, 10.0);
                    double r = Math.hypot(du, dLat) + edgeNoise;
                    double strength = (1.0 - TerrainNoise.smoother(0.22, 0.98, r)) * benchEnv;
                    if (strength > best) {
                        best = strength;
                    }
                }
            }

            return TerrainNoise.clamp(best, 0.0, 1.0);
        } else {
            return 0.0;
        }
    }

    private boolean project(double wx, double wz, double[] out) {
        if (!(wx < this.minX) && !(wx > this.maxX) && !(wz < this.minZ) && !(wz > this.maxZ)) {
            int segs = this.arcX.length - 1;
            double bestD2 = Double.POSITIVE_INFINITY;
            int bestIdx = 0;
            double bestS = 0.0;
            double bestCross = 0.0;
            double bestLen = 1.0;

            for (int i = 0; i < segs; i++) {
                double ax = this.arcX[i];
                double az = this.arcZ[i];
                double dx = this.arcX[i + 1] - ax;
                double dz = this.arcZ[i + 1] - az;
                double len2 = dx * dx + dz * dz;
                double rx = wx - ax;
                double rz = wz - az;
                double s = len2 > 1.0E-12 ? TerrainNoise.clamp((rx * dx + rz * dz) / len2, 0.0, 1.0) : 0.0;
                double px = rx - s * dx;
                double pz = rz - s * dz;
                double d2 = px * px + pz * pz;
                if (d2 < bestD2) {
                    bestD2 = d2;
                    bestIdx = i;
                    bestS = s;
                    bestCross = dx * rz - dz * rx;
                    bestLen = Math.sqrt(Math.max(1.0E-12, len2));
                }
            }

            double distBlocks = Math.sqrt(bestD2) * this.scale;
            if (distBlocks >= this.totalHalfWidth + 0.75) {
                return false;
            }

            double totalLen = this.arcS[segs];
            double sBlocks = TerrainNoise.lerp(this.arcS[bestIdx], this.arcS[bestIdx + 1], bestS);
            double u = totalLen > 1.0E-6 ? TerrainNoise.clamp(sBlocks / totalLen, 0.0, 1.0) : 0.0;
            double signedLat = TerrainNoise.clamp(bestCross / bestLen * this.scale, -distBlocks, distBlocks);
            out[0] = u;
            out[1] = distBlocks;
            out[2] = signedLat;
            out[3] = TerrainNoise.lerp(this.arcYold[bestIdx], this.arcYold[bestIdx + 1], bestS);
            out[4] = TerrainNoise.lerp(this.arcWater[bestIdx], this.arcWater[bestIdx + 1], bestS);
            return true;
        } else {
            return false;
        }
    }

    int stationCount() {
        return this.arcX.length;
    }

    double arcLengthBlocks() {
        return this.arcS[this.arcS.length - 1];
    }

    int pocketCount() {
        return this.pocketU.length;
    }

    double pocketCenterU(int index) {
        return this.pocketU[index];
    }

    double midX() {
        return this.sampleX(0.5);
    }

    double midZ() {
        return this.sampleZ(0.5);
    }

    boolean containsBounds(double wx, double wz) {
        return wx >= this.minX && wx <= this.maxX && wz >= this.minZ && wz <= this.maxZ;
    }

    /** Exact minimum Euclidean distance (in world blocks) from (wx, wz) to this chute's centerline polyline. */
    double distanceBlocks(double wx, double wz) {
        int segs = this.arcX.length - 1;
        double bestD2 = Double.POSITIVE_INFINITY;
        for (int i = 0; i < segs; i++) {
            double ax = this.arcX[i];
            double az = this.arcZ[i];
            double dx = this.arcX[i + 1] - ax;
            double dz = this.arcZ[i + 1] - az;
            double len2 = dx * dx + dz * dz;
            double rx = wx - ax;
            double rz = wz - az;
            double s = len2 > 1.0E-12 ? TerrainNoise.clamp((rx * dx + rz * dz) / len2, 0.0, 1.0) : 0.0;
            double px = rx - s * dx;
            double pz = rz - s * dz;
            double d2 = px * px + pz * pz;
            if (d2 < bestD2) {
                bestD2 = d2;
            }
        }
        return Math.sqrt(bestD2) * this.scale;
    }

    double sampleX(double u) {
        return this.sampleArray(this.arcX, u);
    }

    double sampleZ(double u) {
        return this.sampleArray(this.arcZ, u);
    }

    double sampleYold(double u) {
        return this.sampleArray(this.arcYold, u);
    }

    double sampleWater(double u) {
        return this.sampleArray(this.arcWater, u);
    }

    private double sampleArray(double[] values, double u) {
        double clamped = TerrainNoise.clamp(u, 0.0, 1.0);
        int last = this.arcS.length - 1;
        double target = clamped * this.arcS[last];
        if (target <= 0.0) {
            return values[0];
        }

        if (target >= this.arcS[last]) {
            return values[last];
        }

        int lo = 0;
        int hi = last;

        while (hi - lo > 1) {
            int mid = lo + hi >>> 1;
            if (this.arcS[mid] <= target) {
                lo = mid;
            } else {
                hi = mid;
            }
        }

        double span = this.arcS[hi] - this.arcS[lo];
        double ratio = span > 1.0E-9 ? (target - this.arcS[lo]) / span : 0.0;
        return TerrainNoise.lerp(values[lo], values[hi], ratio);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        } else {
            return !(o instanceof RiverChute other)
                ? false
                : Double.compare(this.tStart, other.tStart) == 0
                    && Double.compare(this.tEnd, other.tEnd) == 0
                    && this.side == other.side
                    && Double.compare(this.entryX, other.entryX) == 0
                    && Double.compare(this.entryZ, other.entryZ) == 0
                    && Double.compare(this.exitX, other.exitX) == 0
                    && Double.compare(this.exitZ, other.exitZ) == 0
                    && Double.compare(this.geologicalContact, other.geologicalContact) == 0
                    && Double.compare(this.minX, other.minX) == 0
                    && Double.compare(this.maxX, other.maxX) == 0
                    && Double.compare(this.minZ, other.minZ) == 0
                    && Double.compare(this.maxZ, other.maxZ) == 0
                    && Double.compare(this.scale, other.scale) == 0
                    && Double.compare(this.treadHalfWidth, other.treadHalfWidth) == 0
                    && Double.compare(this.totalHalfWidth, other.totalHalfWidth) == 0
                    && Double.compare(this.riverLengthBlocks, other.riverLengthBlocks) == 0
                    && this.seed == other.seed
                    && this.cutOnly == other.cutOnly
                    && Arrays.equals(this.arcX, other.arcX)
                    && Arrays.equals(this.arcZ, other.arcZ)
                    && Arrays.equals(this.arcS, other.arcS)
                    && Arrays.equals(this.arcYold, other.arcYold)
                    && Arrays.equals(this.arcWater, other.arcWater)
                    && Arrays.equals(this.pocketU, other.pocketU)
                    && Arrays.equals(this.pocketHalfU, other.pocketHalfU)
                    && Arrays.equals(this.pocketLat, other.pocketLat);
        }
    }

    @Override
    public int hashCode() {
        int result = Objects.hash(
            this.tStart,
            this.tEnd,
            this.side,
            this.entryX,
            this.entryZ,
            this.exitX,
            this.exitZ,
            this.geologicalContact,
            this.minX,
            this.maxX,
            this.minZ,
            this.maxZ,
            this.scale,
            this.treadHalfWidth,
            this.totalHalfWidth,
            this.riverLengthBlocks,
            this.seed,
            this.cutOnly
        );
        result = 31 * result + Arrays.hashCode(this.arcX);
        result = 31 * result + Arrays.hashCode(this.arcZ);
        result = 31 * result + Arrays.hashCode(this.arcS);
        result = 31 * result + Arrays.hashCode(this.arcYold);
        result = 31 * result + Arrays.hashCode(this.arcWater);
        result = 31 * result + Arrays.hashCode(this.pocketU);
        result = 31 * result + Arrays.hashCode(this.pocketHalfU);
        return 31 * result + Arrays.hashCode(this.pocketLat);
    }

    @Override
    public String toString() {
        return "RiverChute[side="
            + this.side
            + ", riverLen="
            + Math.round(this.riverLengthBlocks)
            + ", arcLen="
            + Math.round(this.arcLengthBlocks())
            + ", mid=("
            + Math.round(this.midX())
            + ","
            + Math.round(this.midZ())
            + "), midDelta="
            + String.format(Locale.ROOT, "%.1f", this.sampleYold(0.5) - this.sampleWater(0.5))
            + ", pockets="
            + this.pocketU.length
            + ", contact="
            + String.format(Locale.ROOT, "%.2f", this.geologicalContact)
            + "]";
    }

    private record CandidateFit(RiverChute chute, double score, RiverChute.RejectReason reason) {
        private static RiverChute.CandidateFit fail(RiverChute.RejectReason reason) {
            return new RiverChute.CandidateFit(null, Double.POSITIVE_INFINITY, reason);
        }
    }

    private record LandingProbe(boolean ok, double offsetBlocks, double x, double z, double shaped, RiverChute.RejectReason reason) {
        private static RiverChute.LandingProbe fail(RiverChute.RejectReason reason) {
            return new RiverChute.LandingProbe(false, 0.0, 0.0, 0.0, 0.0, reason);
        }

        private static RiverChute.LandingProbe valid(double offsetBlocks, double x, double z, double shaped) {
            return new RiverChute.LandingProbe(true, offsetBlocks, x, z, shaped, RiverChute.RejectReason.NONE);
        }
    }

    static final class OxbowIndex {
        private static final int SIDE = 32;
        private static final double MAX_EXTRA = 160.0;
        private static final double MAX_MIN = 260.0;
        private final List<RiverOxbow> all;
        private final List<List<RiverOxbow>> grid;
        private final double width;
        private final double originX;
        private final double originZ;

        OxbowIndex(Island island, double scale, List<RiverOxbow> sites) {
            this.all = sites;
            this.originX = island.originX;
            this.originZ = island.originZ;
            this.width = island.catchmentSize() / 32.0;
            if (sites.size() >= 12 && island.catchmentSize() > 15360 && scale > 0.0) {
                this.grid = new ArrayList<>(1024);

                for (int i = 0; i < 1024; i++) {
                    this.grid.add(null);
                }

                for (RiverOxbow site : sites) {
                    double d = 1.0 + Math.max(260.0, site.reach() + 160.0) / scale;
                    int x0 = this.bin(site.x() - d - this.originX);
                    int x1 = this.bin(site.x() + d - this.originX);
                    int z0 = this.bin(site.z() - d - this.originZ);
                    int z1 = this.bin(site.z() + d - this.originZ);

                    for (int z = z0; z <= z1; z++) {
                        for (int x = x0; x <= x1; x++) {
                            int key = z * 32 + x;
                            List<RiverOxbow> list = this.grid.get(key);
                            if (list == null) {
                                this.grid.set(key, list = new ArrayList<>());
                            }

                            list.add(site);
                        }
                    }
                }
            } else {
                this.grid = null;
            }
        }

        private int bin(double offset) {
            return Math.clamp((int)Math.floor(offset / this.width), 0, 31);
        }

        List<RiverOxbow> candidates(double x, double z, double extra, double min) {
            if (this.grid != null && !(extra > 160.0) && !(min > 260.0)) {
                List<RiverOxbow> found = this.grid.get(this.bin(z - this.originZ) * 32 + this.bin(x - this.originX));
                return found == null ? List.of() : found;
            } else {
                return this.all;
            }
        }
    }

    private enum RejectReason {
        NONE,
        FLAT,
        STEEP,
        WATER_OR_LAKE,
        OXBOW;
    }

    record SurveyResult(List<RiverChute> chutes, RiverChute.SurveyStats stats) {
        static final RiverChute.SurveyResult EMPTY = new RiverChute.SurveyResult(List.of(), RiverChute.SurveyStats.EMPTY);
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
        static final RiverChute.SurveyStats EMPTY = new RiverChute.SurveyStats(0, 0, 0, 0, 0, 0, 0, 0, 0.0);

        int totalRejected() {
            return this.rejectedFlat
                + this.rejectedSteep
                + this.rejectedShortOrSmall
                + this.rejectedBuriedOrFall
                + this.rejectedWaterOrLake
                + this.rejectedOxbow;
        }

        double acceptedPerKm() {
            return this.surveyedRiverKm > 0.0 ? this.accepted / this.surveyedRiverKm : 0.0;
        }
    }
}
