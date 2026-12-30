package dev.stratafront.terrain;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Calm, narrow (1-6 blocks wide) distributary/creek sub-rivers that branch gently off wide main
 * rivers ({@code span >= 50.0} blocks) and meander far across low-relief terrain without cliffs,
 * waterfalls, or deep gorges.
 *
 * <p>Strictly active only when {@code river_rework = 1} (and non-legacy algorithm version).
 * Deterministic and chunk-order independent: traced once per province cell inside {@link Drainage}.</p>
 */
final class MiniSubRiver {
    enum Kind {
        DISTRIBUTARY,
        TRIBUTARY,
        MINI_CHANNEL
    }

    static final double MIN_PARENT_SPAN_BLOCKS = 50.0;
    static final double MIN_WIDTH_BLOCKS = 1.0;
    static final double MAX_WIDTH_BLOCKS = 6.0;
    static final double V3_MAX_WIDTH_BLOCKS = 8.0;

    private static final int GRID_SIDE = 64;
    private static final double STEP_BLOCKS = 24.0;
    private static final int MAX_STEPS = 72;
    private static final int MIN_SEGMENTS = 5;
    private static final int MAX_SUB_RIVERS_PER_CELL = 96;
    private static final double MIN_SPAWN_SPACING_BLOCKS = 200.0;
    private static final double MIN_PARENT_WATER = 65.0;
    private static final double MAX_CLIMB_ABOVE_WATER = 5.5;
    private static final double MAX_DROP_BELOW_WATER = 3.5;
    private static final double SEA_STOP_Y = 62.6;
    private static final double[] CANDIDATE_ANGLES = {-0.62, -0.31, 0.0, 0.31, 0.62};

    final double x0;
    final double z0;
    final double x1;
    final double z1;
    final double dx;
    final double dz;
    final double invLenSq;
    final double dirX;
    final double dirZ;
    final double water0;
    final double water1;
    final double halfWidth0;
    final double halfWidth1;
    final double apron0;
    final double apron1;
    final double depth0;
    final double depth1;
    final double minX;
    final double maxX;
    final double minZ;
    final double maxZ;
    final long streamSeed;
    final double parentSpanBlocks;
    final Kind kind;
    final double dischargeQ;

    private MiniSubRiver(
        double x0, double z0, double x1, double z1,
        double water0, double water1,
        double halfWidth0, double halfWidth1,
        double apron0, double apron1,
        double depth0, double depth1,
        long streamSeed, double parentSpanBlocks
    ) {
        this(x0, z0, x1, z1, water0, water1, halfWidth0, halfWidth1, apron0, apron1, depth0, depth1,
            streamSeed, parentSpanBlocks, Kind.DISTRIBUTARY, 0.0);
    }

    private MiniSubRiver(
        double x0, double z0, double x1, double z1,
        double water0, double water1,
        double halfWidth0, double halfWidth1,
        double apron0, double apron1,
        double depth0, double depth1,
        long streamSeed, double parentSpanBlocks,
        Kind kind, double dischargeQ
    ) {
        this.x0 = x0;
        this.z0 = z0;
        this.x1 = x1;
        this.z1 = z1;
        this.dx = x1 - x0;
        this.dz = z1 - z0;
        double lenSq = this.dx * this.dx + this.dz * this.dz;
        this.invLenSq = 1.0 / Math.max(1.0e-12, lenSq);
        double len = Math.max(1.0e-6, Math.sqrt(lenSq));
        this.dirX = this.dx / len;
        this.dirZ = this.dz / len;
        this.water0 = water0;
        this.water1 = water1;
        this.halfWidth0 = halfWidth0;
        this.halfWidth1 = halfWidth1;
        this.apron0 = apron0;
        this.apron1 = apron1;
        this.depth0 = depth0;
        this.depth1 = depth1;
        double pad = Math.max(apron0, apron1) + 1.0;
        this.minX = Math.min(x0, x1) - pad;
        this.maxX = Math.max(x0, x1) + pad;
        this.minZ = Math.min(z0, z1) - pad;
        this.maxZ = Math.max(z0, z1) + pad;
        this.streamSeed = streamSeed;
        this.parentSpanBlocks = parentSpanBlocks;
        this.kind = kind;
        this.dischargeQ = dischargeQ;
    }

    /**
     * v3+ unified mini-hydrology builder: splits streams into true inflowing {@link Kind#TRIBUTARY}
     * brooks, floodplain {@link Kind#DISTRIBUTARY} side-channels (always terminating at water/lake/sea),
     * and {@link Kind#MINI_CHANNEL} lake connectors. Rejects dry dead-ends and uses adaptive stepping
     * with dense 4-block intermediate collision checks.
     */
    static MiniSubRiver[][] buildBucketsV3(
        Island island,
        RiverReach[] reaches,
        Drainage drainage,
        LakeBasins.LakeIndex lakes,
        double scale,
        List<MiniSubRiver> outAll
    ) {
        if (reaches.length == 0 && (lakes == null || lakes.basins().isEmpty())) {
            return null;
        }
        double catchment = island.catchmentSize();
        double edgeMargin = 64.0 / scale;
        double minSpacingSq = (180.0 / scale) * (180.0 / scale);
        List<double[]> spawnPoints = new ArrayList<>();
        List<MiniSubRiver> all = new ArrayList<>();

        int distCount = 0;
        int tribCount = 0;
        int chanCount = 0;

        // 1. Outgoing floodplain DISTRIBUTARY side-channels (must reach lake, sea, or rejoin river downstream).
        // First collect a lightweight list of valid surface river target points? Even cleaner: scan reaches directly
        // per slot with bounded distance (reaches.length is small, ~100-400 per cell).
        for (int r = 0; r < reaches.length && distCount < 48; r++) {
            RiverReach reach = reaches[r];
            if (reach.delta != null || reach.waterfallSite() >= 0.0) {
                continue;
            }
            long reachSeed = reach.morphologySeed();
            double startT = Math.max(reach.start() + 0.12, 0.12);
            if (startT >= 0.84) continue;

            for (int slot = 0; slot < 5 && distCount < 48; slot++) {
                long candSeed = TerrainNoise.mix(reachSeed ^ (0x51A9F3D72B4C81E5L + slot * 0x9E3779B97F4A7C15L));
                if (TerrainNoise.unit(candSeed) > 0.92) continue;
                double baseT = 0.18 + slot * 0.16;
                double t = TerrainNoise.clamp(baseT + TerrainNoise.signed(TerrainNoise.mix(candSeed + 11L)) * 0.06, startT, 0.84);
                double parentHW = reach.width(t);
                double parentSpan = 2.0 * parentHW * scale;
                if (parentSpan < 18.0) continue;
                double parentWater = reach.water(t);
                if (parentWater < 63.4 || reach.tunnel(t) > 0.05) continue;
                double cx = reach.x(t), cz = reach.z(t);
                if (cx < edgeMargin || cx > catchment - edgeMargin || cz < edgeMargin || cz > catchment - edgeMargin) continue;
                double tx = reach.directionX(t), tz = reach.directionZ(t);
                double tl = Math.hypot(tx, tz);
                if (tl < 1e-6) continue;
                tx /= tl; tz /= tl;

                double firstSide = (TerrainNoise.mix(candSeed + 23L) & 1L) == 0L ? 1.0 : -1.0;
                for (int si = 0; si < 2; si++) {
                    double side = si == 0 ? firstSide : -firstSide;
                    double nx = -tz * side;
                    double nz = tx * side;
                    double ax = cx + nx * (parentHW * 0.88);
                    double az = cz + nz * (parentHW * 0.88);
                    if (ax < edgeMargin || ax > catchment - edgeMargin || az < edgeMargin || az > catchment - edgeMargin) continue;
                    double startRaw = island.height(island.originX + ax, island.originZ + az);
                    if (startRaw > parentWater + 3.4 || startRaw < parentWater - 0.85) continue;
                    if (drainage.nearAnyChute(island.originX + ax, island.originZ + az, 90.0 / scale) || tooClose(spawnPoints, ax, az, minSpacingSq)) {
                        continue;
                    }
                    double[] target = findDistributaryTarget(island, reaches, lakes, r, t, ax, az, nx, nz, parentWater, scale);
                    double exitAngle = side * TerrainNoise.lerp(0.55, 1.05, TerrainNoise.unit(TerrainNoise.mix(candSeed + 37L + si * 17L)));
                    double ca = Math.cos(exitAngle), sa = Math.sin(exitAngle);
                    double dirX = tx * ca - tz * sa;
                    double dirZ = tx * sa + tz * ca;
                    double fullW = TerrainNoise.clamp(TerrainNoise.lerp(2.2, 7.2, TerrainNoise.smoother(32.0, 220.0, parentSpan))
                        + TerrainNoise.signed(TerrainNoise.mix(candSeed + 53L)) * 0.9, MIN_WIDTH_BLOCKS, V3_MAX_WIDTH_BLOCKS);
                    double q = Math.max(0.8, Math.min(reach.flow * 0.12, fullW * fullW * 0.35));
                    List<MiniSubRiver> traced = traceV3(
                        island, drainage, lakes, scale, catchment, edgeMargin,
                        ax, az, dirX, dirZ, parentWater, fullW, parentSpan, q, candSeed + si * 97L, Kind.DISTRIBUTARY, true,
                        target[0], target[1], side
                    );
                    if (traced != null) {
                        spawnPoints.add(new double[]{ax, az});
                        all.addAll(traced);
                        distCount++;
                        break;
                    }
                }
            }
        }

        // 2. True inflowing TRIBUTARY brooks (catchment slope -> receiving river or lake).
        for (int r = 0; r < reaches.length && tribCount < 64; r++) {
            RiverReach reach = reaches[r];
            if (reach.delta != null || reach.waterfallSite() >= 0.0) continue;
            long candSeed = TerrainNoise.mix(reach.morphologySeed() ^ 0x3C6EF372FE94F82BL);
            if (TerrainNoise.unit(candSeed) > 0.55) continue;
            double t = TerrainNoise.lerp(reach.start() + 0.15, 0.85, TerrainNoise.unit(TerrainNoise.mix(candSeed + 7L)));
            double parentHW = reach.width(t);
            double parentSpan = 2.0 * parentHW * scale;
            double parentWater = reach.water(t);
            if (parentSpan < 14.0 || parentWater < 64.5 || reach.tunnel(t) > 0.05) continue;
            double tx = reach.directionX(t), tz = reach.directionZ(t);
            double tl = Math.hypot(tx, tz);
            if (tl < 1e-6) continue;
            tx /= tl; tz /= tl;
            double side = (TerrainNoise.mix(candSeed + 19L) & 1L) == 0L ? 1.0 : -1.0;
            double nx = -tz * side, nz = tx * side;
            double distBlocks = TerrainNoise.lerp(180.0, 420.0, TerrainNoise.unit(TerrainNoise.mix(candSeed + 29L)));
            double sx = reach.x(t) + nx * (parentHW + distBlocks / scale);
            double sz = reach.z(t) + nz * (parentHW + distBlocks / scale);
            if (sx < edgeMargin || sx > catchment - edgeMargin || sz < edgeMargin || sz > catchment - edgeMargin) continue;
            double startRaw = island.height(island.originX + sx, island.originZ + sz);
            if (startRaw < parentWater + 1.5 || startRaw > parentWater + 20.0) continue;
            if (drainage.isNearMainChannelWet(sx, sz, startRaw) || isInsideLake(lakes, island, catchment, sx, sz, startRaw)) continue;
            if (tooClose(spawnPoints, sx, sz, minSpacingSq)) continue;

            // Aim gently downstream-inward toward the receiving river.
            double toX = reach.x(t) + tx * (80.0 / scale) - sx;
            double toZ = reach.z(t) + tz * (80.0 / scale) - sz;
            double tol = Math.hypot(toX, toZ);
            if (tol < 1e-6) continue;
            double startWater = Math.max(parentWater + 0.5, startRaw - 0.8);
            double fullW = TerrainNoise.lerp(1.6, 5.2, TerrainNoise.unit(TerrainNoise.mix(candSeed + 41L)));
            double q = Math.max(0.5, fullW * fullW * 0.28);
            double recvX = reach.x(t) + tx * (80.0 / scale);
            double recvZ = reach.z(t) + tz * (80.0 / scale);
            List<MiniSubRiver> traced = traceV3(
                island, drainage, lakes, scale, catchment, edgeMargin,
                sx, sz, toX / tol, toZ / tol, startWater, fullW, parentSpan, q, candSeed, Kind.TRIBUTARY, false,
                recvX, recvZ, 0.0
            );
            if (traced != null) {
                spawnPoints.add(new double[]{sx, sz});
                all.addAll(traced);
                tribCount++;
            }
        }

        // 3. MINI_CHANNEL lake connectors (outflow from non-endorheic lakes toward lower river/lake/sea).
        if (lakes != null) {
            List<LakeBasins.Basin> list = lakes.basins();
            for (int i = 0; i < list.size() && chanCount < 32; i++) {
                LakeBasins.Basin b = list.get(i);
                if (b.balance() != null && b.balance().endorheic()) continue;
                if (b.water() < 64) continue;
                LakeBasins.Shape sh = b.shape();
                long bSeed = TerrainNoise.mix(b.id() ^ 0x9E3779B97F4A7C15L);
                for (int dirIdx = 0; dirIdx < 8; dirIdx++) {
                    double ang = dirIdx * (Math.PI * 0.25) + TerrainNoise.unit(TerrainNoise.mix(bSeed + dirIdx)) * 0.35;
                    double ux = Math.cos(ang), uz = Math.sin(ang);
                    double lobe = sh.lobes(ang) * 0.96;
                    double lx = (sh.x() - island.originX) + ux * sh.major() * lobe * sh.cos() - uz * sh.minor() * lobe * sh.sin();
                    double lz = (sh.z() - island.originZ) + ux * sh.major() * lobe * sh.sin() + uz * sh.minor() * lobe * sh.cos();
                    if (lx < edgeMargin || lx > catchment - edgeMargin || lz < edgeMargin || lz > catchment - edgeMargin) continue;
                    double rimRaw = island.height(island.originX + lx, island.originZ + lz);
                    if (rimRaw > b.water() + 3.2 || rimRaw < b.water() - 0.95) continue;
                    if (tooClose(spawnPoints, lx, lz, minSpacingSq)) continue;
                    double fullW = b.tier() == LakeBasins.Tier.MAJOR ? 7.4 : (b.tier() == LakeBasins.Tier.REGIONAL ? 5.6 : 3.6);
                    double q = Math.max(0.8, fullW * fullW * 0.35);
                    double wx = ux * sh.cos() - uz * sh.sin();
                    double wz = ux * sh.sin() + uz * sh.cos();
                    List<MiniSubRiver> traced = traceV3(
                        island, drainage, lakes, scale, catchment, edgeMargin,
                        lx, lz, wx, wz, b.water(), fullW, fullW, q, bSeed + dirIdx * 31L, Kind.MINI_CHANNEL, true,
                        Double.NaN, Double.NaN, 0.0
                    );
                    if (traced != null) {
                        spawnPoints.add(new double[]{lx, lz});
                        all.addAll(traced);
                        chanCount++;
                        break;
                    }
                }
            }
        }

        if (all.isEmpty()) {
            return null;
        }
        if (outAll != null) {
            outAll.addAll(all);
        }
        return indexGrid(all, catchment);
    }

    private static boolean tooClose(List<double[]> spawnPoints, double ax, double az, double minSpacingSq) {
        for (int s = 0; s < spawnPoints.size(); s++) {
            double[] prev = spawnPoints.get(s);
            double dx = ax - prev[0], dz = az - prev[1];
            if (dx * dx + dz * dz < minSpacingSq) return true;
        }
        return false;
    }

    private static double[] findDistributaryTarget(
        Island island,
        RiverReach[] reaches,
        LakeBasins.LakeIndex lakes,
        int parentIdx,
        double parentT,
        double ax,
        double az,
        double nx,
        double nz,
        double parentWater,
        double scale
    ) {
        double minDist = 110.0 / scale;
        double maxDist = 1400.0 / scale;
        double bestScore = Double.POSITIVE_INFINITY;
        double bestX = Double.NaN;
        double bestZ = Double.NaN;

        // Consider downstream point on the same reach first (classic island-looping side-channel / anabranch).
        RiverReach parent = reaches[parentIdx];
        if (parentT <= 0.62) {
            double tu = Math.min(0.95, parentT + 0.34);
            if (parent.tunnel(tu) <= 0.05 && parent.water(tu) <= parentWater - 0.06 && parentWater - parent.water(tu) <= 2.0) {
                double tx = parent.x(tu), tz = parent.z(tu);
                double d = Math.hypot(tx - ax, tz - az);
                if (d >= minDist && d <= maxDist) {
                    bestScore = d * 1.05;
                    bestX = tx;
                    bestZ = tz;
                }
            }
        }

        // Nearby lower river reaches (preferring the side we exited toward).
        for (int i = 0; i < reaches.length; i++) {
            if (i == parentIdx) continue;
            RiverReach cand = reaches[i];
            if (cand.waterfallSite() >= 0.0) continue;
            double mid = 0.5 * (cand.start() + 1.0);
            if (cand.tunnel(mid) > 0.05) continue;
            double cw = cand.water(mid);
            if (cw > parentWater - 0.05 || parentWater - cw > 2.2) continue;
            double tx = cand.x(mid), tz = cand.z(mid);
            double dx = tx - ax, dz = tz - az;
            double d = Math.hypot(dx, dz);
            if (d < minDist || d > maxDist) continue;
            double sideAlign = (dx * nx + dz * nz) / d;
            double score = d - sideAlign * (120.0 / scale);
            if (score < bestScore) {
                double raw = island.height(island.originX + tx, island.originZ + tz);
                if (raw <= cw + 3.5) {
                    bestScore = score;
                    bestX = tx;
                    bestZ = tz;
                }
            }
        }

        // Nearby lower lakes.
        if (lakes != null) {
            for (LakeBasins.Basin b : lakes.basins()) {
                double lw = b.water();
                if (lw > parentWater - 0.05 || parentWater - lw > 2.2 || lw < 63.0) continue;
                double tx = b.shape().x() - island.originX;
                double tz = b.shape().z() - island.originZ;
                double dx = tx - ax, dz = tz - az;
                double d = Math.hypot(dx, dz) - Math.min(b.shape().major(), b.shape().minor()) * 0.7;
                if (d < minDist * 0.7 || d > maxDist) continue;
                if (d < bestScore) {
                    bestScore = d;
                    bestX = tx;
                    bestZ = tz;
                }
            }
        }

        return new double[]{bestX, bestZ};
    }

    private static List<MiniSubRiver> traceV3(
        Island island,
        Drainage drainage,
        LakeBasins.LakeIndex lakes,
        double scale,
        double catchment,
        double edgeMargin,
        double startX,
        double startZ,
        double startDirX,
        double startDirZ,
        double startWater,
        double baseFullWidth,
        double parentSpanBlocks,
        double dischargeQ,
        long streamSeed,
        Kind kind,
        boolean mustLeaveParent,
        double targetX,
        double targetZ,
        double bowSide
    ) {
        int maxSteps = 140;
        double[] px = new double[maxSteps + 1];
        double[] pz = new double[maxSteps + 1];
        double[] pw = new double[maxSteps + 1];
        double[] pFullW = new double[maxSteps + 1];
        px[0] = startX;
        pz[0] = startZ;
        pw[0] = startWater;
        pFullW[0] = TerrainNoise.clamp(baseFullWidth, MIN_WIDTH_BLOCKS, V3_MAX_WIDTH_BLOCKS);

        double curX = startX, curZ = startZ;
        double curDirX = startDirX, curDirZ = startDirZ;
        double curWater = startWater;
        boolean leftOrigin = !mustLeaveParent;
        boolean connectedToWater = false;
        double targetWater = Double.NaN;
        int drySteps = 0;
        int steps = 0;

        for (int s = 1; s <= maxSteps; s++) {
            // Adaptive step: tighter (10 blk) on varied relief, broader (18 blk) across flat floodplains.
            double curRaw = island.height(island.originX + curX, island.originZ + curZ);
            double relief = Math.abs(curRaw - curWater);
            double stepBlocks = TerrainNoise.lerp(18.0, 10.0, TerrainNoise.smoother(0.8, 3.5, relief));
            double stepLocal = stepBlocks / scale;
            double curl = TerrainNoise.simplex(streamSeed + 71L, curX * scale, curZ * scale, 180.0) * 0.22;

            double bestScore = Double.NEGATIVE_INFINITY;
            double bestX = 0.0, bestZ = 0.0, bestDirX = curDirX, bestDirZ = curDirZ, bestRaw = 0.0;

            for (int a = 0; a < CANDIDATE_ANGLES.length; a++) {
                double ang = CANDIDATE_ANGLES[a] + curl;
                double ca = Math.cos(ang), sa = Math.sin(ang);
                double ndx = curDirX * ca - curDirZ * sa;
                double ndz = curDirX * sa + curDirZ * ca;
                double nx = curX + ndx * stepLocal;
                double nz = curZ + ndz * stepLocal;
                if (nx < edgeMargin || nx > catchment - edgeMargin || nz < edgeMargin || nz > catchment - edgeMargin) continue;
                if (drainage.nearAnyChute(island.originX + nx, island.originZ + nz, 90.0 / scale)) continue;

                double raw = island.height(island.originX + nx, island.originZ + nz);
                boolean seaEntry = curWater <= 65.5 && raw <= SEA_STOP_Y;
                double climbLimit = leftOrigin ? 3.3 : 4.5;
                if (!seaEntry && (raw > curWater + climbLimit || raw < curWater - 0.75)) continue;

                // Lateral bank containment probe: prevent tracing streams along side-slopes where the downhill bank sits below water!
                boolean hitsWater = leftOrigin && (drainage.isNearMainChannelWet(nx, nz, raw) || isInsideLake(lakes, island, catchment, nx, nz, raw));
                if (!seaEntry && leftOrigin && !hitsWater) {
                    double bankOff = (baseFullWidth * 0.5 + 1.8) / scale;
                    double rawL = island.height(island.originX + nx - ndz * bankOff, island.originZ + nz + ndx * bankOff);
                    double rawR = island.height(island.originX + nx + ndz * bankOff, island.originZ + nz - ndx * bankOff);
                    if (rawL < curWater - 0.90 || rawR < curWater - 0.90) {
                        continue;
                    }
                }

                if (!seaEntry) {
                    int checks = Math.max(2, (int)Math.ceil(stepBlocks / 4.5));
                    boolean badMid = false;
                    for (int c = 1; c < checks; c++) {
                        double f = (double)c / checks;
                        double mx = curX + (nx - curX) * f;
                        double mz = curZ + (nz - curZ) * f;
                        double mRaw = island.height(island.originX + mx, island.originZ + mz);
                        if (mRaw > curWater + climbLimit || mRaw < curWater - 0.75) {
                            badMid = true;
                            break;
                        }
                    }
                    if (badMid) continue;
                }

                double elevDiff = raw - curWater;
                double score = -Math.abs(CANDIDATE_ANGLES[a]) * 1.1 - Math.max(0.0, elevDiff) * 1.0 - Math.max(0.0, -elevDiff - 2.0) * 0.2;
                if (Double.isFinite(targetX) && Double.isFinite(targetZ)) {
                    double toTX = targetX - nx;
                    double toTZ = targetZ - nz;
                    double tDist = Math.hypot(toTX, toTZ);
                    if (tDist > 1e-4) {
                        toTX /= tDist;
                        toTZ /= tDist;
                        double steer = (kind == Kind.DISTRIBUTARY)
                            ? TerrainNoise.lerp(0.10, 1.15, TerrainNoise.smoother(4.0, 22.0, s))
                            : 0.65;
                        score += (ndx * toTX + ndz * toTZ) * steer;
                        // Early gentle outward bow for distributaries so they swing around a floodplain island.
                        if (kind == Kind.DISTRIBUTARY && s <= 12 && bowSide != 0.0) {
                            double outX = -toTZ * bowSide;
                            double outZ = toTX * bowSide;
                            double bow = (1.0 - TerrainNoise.smoother(2.0, 12.0, s)) * 0.45;
                            score += (ndx * outX + ndz * outZ) * bow;
                        }
                    }
                }
                if (raw <= SEA_STOP_Y) score += 0.6;
                if (leftOrigin && (drainage.isNearMainChannelWet(nx, nz, raw) || isInsideLake(lakes, island, catchment, nx, nz, raw))) {
                    score += (kind == Kind.DISTRIBUTARY && Math.hypot(nx - startX, nz - startZ) < 75.0 / scale) ? -0.4 : 0.9;
                }
                if (score > bestScore) {
                    bestScore = score;
                    bestX = nx; bestZ = nz; bestDirX = ndx; bestDirZ = ndz; bestRaw = raw;
                }
            }

            if (bestScore == Double.NEGATIVE_INFINITY) {
                break;
            }

            double drop = leftOrigin ? Math.max(0.01, Math.min(0.24, (curWater - bestRaw) * 0.16)) : 0.0;
            double nextWater = Math.max(63.0, curWater - drop);
            boolean hitSea = bestRaw <= SEA_STOP_Y || nextWater <= 63.05;
            boolean inMain = drainage.isNearMainChannelWet(bestX, bestZ, bestRaw);
            double lakeY = lakeWaterAt(lakes, island, catchment, bestX, bestZ, bestRaw);
            boolean inLake = Double.isFinite(lakeY);

            if (!leftOrigin) {
                if (!inMain && !inLake) {
                    leftOrigin = true;
                    drySteps++;
                }
            } else {
                if (hitSea) {
                    connectedToWater = true;
                    targetWater = 63.0;
                } else if (inLake && lakeY <= curWater + 0.05) {
                    connectedToWater = true;
                    targetWater = Math.min(nextWater, lakeY);
                } else if (inMain) {
                    boolean farEnough = kind != Kind.DISTRIBUTARY || Math.hypot(bestX - startX, bestZ - startZ) >= 75.0 / scale;
                    if (farEnough) {
                        Drainage.Channel mainCh = drainage.channel(island.originX + bestX, island.originZ + bestZ, bestRaw);
                        if (mainCh.wet() && mainCh.water() <= curWater + 0.05 && mainCh.caveCeiling() <= 0.0) {
                            connectedToWater = true;
                            targetWater = Math.min(nextWater, mainCh.water());
                        }
                    } else {
                        drySteps++;
                    }
                } else {
                    drySteps++;
                }
            }

            double wobble = TerrainNoise.simplex(streamSeed + 97L, bestX * scale, bestZ * scale, 120.0) * 0.55;
            double fullW = TerrainNoise.clamp(baseFullWidth + wobble, MIN_WIDTH_BLOCKS, V3_MAX_WIDTH_BLOCKS);
            px[s] = bestX; pz[s] = bestZ; pw[s] = nextWater; pFullW[s] = fullW;
            steps = s;
            curX = bestX; curZ = bestZ; curDirX = bestDirX; curDirZ = bestDirZ; curWater = nextWater;

            if (connectedToWater) break;
        }

        // Strict v3 contract: NEVER emit a dry dead-end stream!
        if (!connectedToWater || steps < 4 || drySteps < 3) {
            return null;
        }
        if (Double.isFinite(targetWater) && targetWater < pw[steps]) {
            double endDrop = pw[steps] - targetWater;
            if (endDrop > 2.2) return null;
            int spread = Math.min(steps, 10);
            for (int i = 0; i < spread; i++) {
                int idx = steps - i;
                double w = (double)(spread - i) / spread;
                pw[idx] = Math.min(pw[idx], pw[idx] - endDrop * w);
            }
            // Enforce strict monotonicity after blending endpoint level.
            for (int i = 1; i <= steps; i++) {
                pw[i] = Math.min(pw[i], pw[i - 1]);
            }
        }
        // Final mid-segment safety check after water adjustment (including lateral bank containment).
        for (int i = 0; i < steps; i++) {
            double mx = 0.5 * (px[i] + px[i + 1]);
            double mz = 0.5 * (pz[i] + pz[i + 1]);
            double mw = 0.5 * (pw[i] + pw[i + 1]);
            double mRaw = island.height(island.originX + mx, island.originZ + mz);
            if (mRaw - mw > 3.5 || mw - mRaw > 0.90) {
                return null;
            }
            if (i > 0 && i < steps - 1 && mw > 63.5) {
                double sdx = px[i + 1] - px[i];
                double sdz = pz[i + 1] - pz[i];
                double slen = Math.hypot(sdx, sdz);
                if (slen > 1.0E-5) {
                    double bankOff = (0.5 * (pFullW[i] + pFullW[i + 1]) * 0.5 + 1.8) / scale;
                    double nx = -sdz / slen;
                    double nz = sdx / slen;
                    double bL = island.height(island.originX + mx + nx * bankOff, island.originZ + mz + nz * bankOff);
                    double bR = island.height(island.originX + mx - nx * bankOff, island.originZ + mz - nz * bankOff);
                    if (bL < mw - 1.15 || bR < mw - 1.15) {
                        return null;
                    }
                }
            }
        }

        List<MiniSubRiver> result = new ArrayList<>(steps);
        for (int i = 0; i < steps; i++) {
            double hw0 = pFullW[i] * 0.5 / scale;
            double hw1 = pFullW[i + 1] * 0.5 / scale;
            double pad0 = TerrainNoise.lerp(4.0, 8.0, (pFullW[i] - MIN_WIDTH_BLOCKS) / (V3_MAX_WIDTH_BLOCKS - MIN_WIDTH_BLOCKS)) / scale;
            double pad1 = TerrainNoise.lerp(4.0, 8.0, (pFullW[i + 1] - MIN_WIDTH_BLOCKS) / (V3_MAX_WIDTH_BLOCKS - MIN_WIDTH_BLOCKS)) / scale;
            double d0 = TerrainNoise.lerp(1.05, 2.05, (pFullW[i] - MIN_WIDTH_BLOCKS) / (V3_MAX_WIDTH_BLOCKS - MIN_WIDTH_BLOCKS));
            double d1 = TerrainNoise.lerp(1.05, 2.05, (pFullW[i + 1] - MIN_WIDTH_BLOCKS) / (V3_MAX_WIDTH_BLOCKS - MIN_WIDTH_BLOCKS));
            result.add(new MiniSubRiver(
                px[i], pz[i], px[i + 1], pz[i + 1], pw[i], pw[i + 1],
                hw0, hw1, hw0 + pad0, hw1 + pad1, d0, d1,
                streamSeed, parentSpanBlocks, kind, dischargeQ
            ));
        }
        return result;
    }

    private static MiniSubRiver[][] indexGrid(List<MiniSubRiver> all, double catchment) {
        double cellSize = catchment / GRID_SIDE;
        MiniSubRiver[][] grid = new MiniSubRiver[GRID_SIDE * GRID_SIDE][];
        for (int i = 0; i < all.size(); i++) {
            MiniSubRiver seg = all.get(i);
            int gx0 = Math.clamp((int)Math.floor(seg.minX / cellSize), 0, GRID_SIDE - 1);
            int gx1 = Math.clamp((int)Math.floor(seg.maxX / cellSize), 0, GRID_SIDE - 1);
            int gz0 = Math.clamp((int)Math.floor(seg.minZ / cellSize), 0, GRID_SIDE - 1);
            int gz1 = Math.clamp((int)Math.floor(seg.maxZ / cellSize), 0, GRID_SIDE - 1);
            for (int gz = gz0; gz <= gz1; gz++) {
                for (int gx = gx0; gx <= gx1; gx++) {
                    int idx = (gz << 6) | gx;
                    MiniSubRiver[] prev = grid[idx];
                    if (prev == null) {
                        grid[idx] = new MiniSubRiver[]{seg};
                    } else {
                        MiniSubRiver[] next = Arrays.copyOf(prev, prev.length + 1);
                        next[prev.length] = seg;
                        grid[idx] = next;
                    }
                }
            }
        }
        return grid;
    }

    private static double lakeWaterAt(LakeBasins.LakeIndex lakes, Island island, double catchment, double lx, double lz, double raw) {
        if (lakes == null) return Double.NaN;
        List<List<LakeBasins.Basin>> buckets = lakes.buckets();
        if (buckets.isEmpty()) return Double.NaN;
        int bucketSide = (int)Math.round(Math.sqrt(buckets.size()));
        double bucketSize = catchment / bucketSide;
        int bi = Math.clamp((int)Math.floor(lx / bucketSize), 0, bucketSide - 1);
        int bj = Math.clamp((int)Math.floor(lz / bucketSize), 0, bucketSide - 1);
        List<LakeBasins.Basin> list = buckets.get(bj * bucketSide + bi);
        double wx = island.originX + lx;
        double wz = island.originZ + lz;
        for (int i = 0; i < list.size(); i++) {
            LakeBasins.Sample s = list.get(i).sample(wx, wz, raw);
            if (s.interior()) return s.waterLevel();
        }
        return Double.NaN;
    }

    static MiniSubRiver[][] buildBuckets(
        Island island,
        RiverReach[] reaches,
        Drainage drainage,
        LakeBasins.LakeIndex lakes,
        double scale,
        List<MiniSubRiver> outAll
    ) {
        if (reaches.length == 0) {
            return null;
        }
        double catchment = island.catchmentSize();
        double edgeMargin = 64.0 / scale;
        double stepLocal = STEP_BLOCKS / scale;
        double minSpacingSq = (MIN_SPAWN_SPACING_BLOCKS / scale) * (MIN_SPAWN_SPACING_BLOCKS / scale);

        List<double[]> spawnPoints = new ArrayList<>();
        List<MiniSubRiver> all = new ArrayList<>();
        int streams = 0;

        for (int r = 0; r < reaches.length && streams < MAX_SUB_RIVERS_PER_CELL; r++) {
            RiverReach reach = reaches[r];
            if (reach.delta != null || reach.waterfallSite() >= 0.0) {
                continue;
            }
            long reachSeed = reach.morphologySeed();
            double startT = Math.max(reach.start() + 0.14, 0.14);
            if (startT >= 0.86) {
                continue;
            }

            for (int slot = 0; slot < 2 && streams < MAX_SUB_RIVERS_PER_CELL; slot++) {
                long candSeed = TerrainNoise.mix(reachSeed ^ (slot == 0 ? 0x51A9F3D72B4C81E5L : 0x7D3B8E1A6F94205CL));
                if (TerrainNoise.unit(candSeed) > 0.62) {
                    continue;
                }
                double baseT = slot == 0 ? 0.34 : 0.66;
                double t = TerrainNoise.clamp(baseT + TerrainNoise.signed(TerrainNoise.mix(candSeed + 11L)) * 0.10, startT, 0.86);
                double parentHalfWidth = reach.width(t);
                double parentSpanBlocks = 2.0 * parentHalfWidth * scale;
                if (parentSpanBlocks < MIN_PARENT_SPAN_BLOCKS) {
                    continue;
                }
                double parentWater = reach.water(t);
                if (parentWater < MIN_PARENT_WATER || reach.tunnel(t) > 0.05) {
                    continue;
                }

                double cx = reach.x(t);
                double cz = reach.z(t);
                if (cx < edgeMargin || cx > catchment - edgeMargin || cz < edgeMargin || cz > catchment - edgeMargin) {
                    continue;
                }

                double tx = reach.directionX(t);
                double tz = reach.directionZ(t);
                double tLen = Math.hypot(tx, tz);
                if (tLen < 1.0e-6) {
                    continue;
                }
                tx /= tLen;
                tz /= tLen;

                double side = (TerrainNoise.mix(candSeed + 23L) & 1L) == 0L ? 1.0 : -1.0;
                double nx = -tz * side;
                double nz = tx * side;
                // Anchor slightly inside the parent bank so the creek cuts cleanly into the main river.
                double ax = cx + nx * (parentHalfWidth * 0.90);
                double az = cz + nz * (parentHalfWidth * 0.90);
                if (drainage.nearAnyChute(island.originX + ax, island.originZ + az, 90.0 / scale)) {
                    continue;
                }

                boolean tooClose = false;
                for (int s = 0; s < spawnPoints.size(); s++) {
                    double[] prev = spawnPoints.get(s);
                    double dx = ax - prev[0];
                    double dz = az - prev[1];
                    if (dx * dx + dz * dz < minSpacingSq) {
                        tooClose = true;
                        break;
                    }
                }
                if (tooClose) {
                    continue;
                }

                double exitAngle = side * TerrainNoise.lerp(0.62, 1.15, TerrainNoise.unit(TerrainNoise.mix(candSeed + 37L)));
                double cosE = Math.cos(exitAngle);
                double sinE = Math.sin(exitAngle);
                double dirX = tx * cosE - tz * sinE;
                double dirZ = tx * sinE + tz * cosE;

                List<MiniSubRiver> traced = traceOne(
                    island, drainage, lakes, scale, catchment, edgeMargin, stepLocal,
                    ax, az, dirX, dirZ, parentWater, parentSpanBlocks, candSeed
                );
                if (traced != null && traced.size() >= MIN_SEGMENTS) {
                    spawnPoints.add(new double[]{ax, az});
                    all.addAll(traced);
                    streams++;
                }
            }
        }

        if (all.isEmpty()) {
            return null;
        }
        if (outAll != null) {
            outAll.addAll(all);
        }

        return indexGrid(all, catchment);
    }

    private static List<MiniSubRiver> traceOne(
        Island island,
        Drainage drainage,
        LakeBasins.LakeIndex lakes,
        double scale,
        double catchment,
        double edgeMargin,
        double stepLocal,
        double startX,
        double startZ,
        double startDirX,
        double startDirZ,
        double startWater,
        double parentSpanBlocks,
        long streamSeed
    ) {
        double baseFullWidth = TerrainNoise.lerp(2.2, 5.4, TerrainNoise.unit(TerrainNoise.mix(streamSeed + 53L)));
        double[] px = new double[MAX_STEPS + 1];
        double[] pz = new double[MAX_STEPS + 1];
        double[] pw = new double[MAX_STEPS + 1];
        double[] pFullW = new double[MAX_STEPS + 1];

        px[0] = startX;
        pz[0] = startZ;
        pw[0] = startWater;
        pFullW[0] = TerrainNoise.clamp(baseFullWidth, MIN_WIDTH_BLOCKS, MAX_WIDTH_BLOCKS);

        double curX = startX;
        double curZ = startZ;
        double curDirX = startDirX;
        double curDirZ = startDirZ;
        double curWater = startWater;
        int steps = 0;
        boolean leftParent = false;
        int drySteps = 0;

        for (int s = 1; s <= MAX_STEPS; s++) {
            double curl = TerrainNoise.simplex(streamSeed + 71L, curX * scale, curZ * scale, 180.0) * 0.24;
            double bestScore = Double.NEGATIVE_INFINITY;
            double bestX = 0.0;
            double bestZ = 0.0;
            double bestDirX = curDirX;
            double bestDirZ = curDirZ;
            double bestRaw = 0.0;

            for (int a = 0; a < CANDIDATE_ANGLES.length; a++) {
                double ang = CANDIDATE_ANGLES[a] + curl;
                double ca = Math.cos(ang);
                double sa = Math.sin(ang);
                double ndx = curDirX * ca - curDirZ * sa;
                double ndz = curDirX * sa + curDirZ * ca;
                double nx = curX + ndx * stepLocal;
                double nz = curZ + ndz * stepLocal;
                if (nx < edgeMargin || nx > catchment - edgeMargin || nz < edgeMargin || nz > catchment - edgeMargin) {
                    continue;
                }
                if (drainage.nearAnyChute(island.originX + nx, island.originZ + nz, 90.0 / scale)) {
                    continue;
                }
                double raw = island.height(island.originX + nx, island.originZ + nz);
                boolean seaEntry = curWater <= 65.5 && raw <= SEA_STOP_Y;
                if (!seaEntry && (raw > curWater + MAX_CLIMB_ABOVE_WATER || raw < curWater - MAX_DROP_BELOW_WATER)) {
                    continue;
                }
                // Check intermediate points along the 24-block step so creeks do not slice hills or float over gullies.
                if (!seaEntry) {
                    boolean badMid = false;
                    for (double f : new double[]{0.25, 0.50, 0.75}) {
                        double mx = curX + (nx - curX) * f;
                        double mz = curZ + (nz - curZ) * f;
                        double mRaw = island.height(island.originX + mx, island.originZ + mz);
                        if (mRaw > curWater + MAX_DROP_BELOW_WATER || mRaw < curWater - 2.4) {
                            badMid = true;
                            break;
                        }
                    }
                    if (badMid) {
                        continue;
                    }
                }
                // Favor calm downhill/flat paths with a soft preference to keep drifting forward smoothly.
                double elevDiff = raw - curWater;
                double score = -Math.abs(CANDIDATE_ANGLES[a]) * 1.15 - Math.max(0.0, elevDiff) * 0.95 - Math.max(0.0, -elevDiff - 2.5) * 0.15;
                if (raw <= SEA_STOP_Y) {
                    score += 0.4;
                }
                if (score > bestScore) {
                    bestScore = score;
                    bestX = nx;
                    bestZ = nz;
                    bestDirX = ndx;
                    bestDirZ = ndz;
                    bestRaw = raw;
                }
            }

            if (bestScore == Double.NEGATIVE_INFINITY) {
                break;
            }

            double drop = Math.max(0.012, Math.min(0.28, (curWater - bestRaw) * 0.16));
            double nextWater = Math.max(63.0, curWater - drop);

            // Only terminate at a water body after exiting the parent channel cleanly.
            boolean hitWaterBody = false;
            boolean nearMainWet = drainage.isNearMainChannelWet(bestX, bestZ, bestRaw);
            if (!leftParent) {
                if (!nearMainWet) {
                    leftParent = true;
                    drySteps++;
                }
            } else {
                if (isInsideLake(lakes, island, catchment, bestX, bestZ, bestRaw) || nearMainWet) {
                    hitWaterBody = true;
                } else {
                    drySteps++;
                }
            }

            double wobble = TerrainNoise.simplex(streamSeed + 97L, bestX * scale, bestZ * scale, 130.0) * 0.65;
            double fullWidth = TerrainNoise.clamp(baseFullWidth + wobble, MIN_WIDTH_BLOCKS, MAX_WIDTH_BLOCKS);

            px[s] = bestX;
            pz[s] = bestZ;
            pw[s] = nextWater;
            pFullW[s] = fullWidth;
            steps = s;

            curX = bestX;
            curZ = bestZ;
            curDirX = bestDirX;
            curDirZ = bestDirZ;
            curWater = nextWater;

            if (bestRaw <= SEA_STOP_Y || nextWater <= 63.05 || hitWaterBody) {
                break;
            }
        }

        if (steps < MIN_SEGMENTS || drySteps < MIN_SEGMENTS) {
            return null;
        }

        // Gently taper the far tail down toward 1.0 block so the stream ends naturally as a brook.
        int taperStart = Math.max(2, steps - 3);
        for (int i = taperStart; i <= steps; i++) {
            double u = (double)(i - taperStart) / Math.max(1, steps - taperStart);
            pFullW[i] = TerrainNoise.clamp(TerrainNoise.lerp(pFullW[i], 1.15, u * 0.72), MIN_WIDTH_BLOCKS, MAX_WIDTH_BLOCKS);
        }

        List<MiniSubRiver> result = new ArrayList<>(steps);
        for (int i = 0; i < steps; i++) {
            double hw0 = pFullW[i] * 0.5 / scale;
            double hw1 = pFullW[i + 1] * 0.5 / scale;
            double apronPad0 = TerrainNoise.lerp(4.2, 8.2, (pFullW[i] - MIN_WIDTH_BLOCKS) / (MAX_WIDTH_BLOCKS - MIN_WIDTH_BLOCKS)) / scale;
            double apronPad1 = TerrainNoise.lerp(4.2, 8.2, (pFullW[i + 1] - MIN_WIDTH_BLOCKS) / (MAX_WIDTH_BLOCKS - MIN_WIDTH_BLOCKS)) / scale;
            double d0 = TerrainNoise.lerp(1.05, 1.85, (pFullW[i] - MIN_WIDTH_BLOCKS) / (MAX_WIDTH_BLOCKS - MIN_WIDTH_BLOCKS));
            double d1 = TerrainNoise.lerp(1.05, 1.85, (pFullW[i + 1] - MIN_WIDTH_BLOCKS) / (MAX_WIDTH_BLOCKS - MIN_WIDTH_BLOCKS));
            result.add(new MiniSubRiver(
                px[i], pz[i], px[i + 1], pz[i + 1],
                pw[i], pw[i + 1],
                hw0, hw1,
                hw0 + apronPad0, hw1 + apronPad1,
                d0, d1,
                streamSeed, parentSpanBlocks
            ));
        }
        return result;
    }

    private static boolean isInsideLake(LakeBasins.LakeIndex lakes, Island island, double catchment, double lx, double lz, double raw) {
        if (lakes == null) {
            return false;
        }
        List<List<LakeBasins.Basin>> buckets = lakes.buckets();
        if (buckets.isEmpty()) {
            return false;
        }
        int bucketSide = (int)Math.round(Math.sqrt(buckets.size()));
        double bucketSize = catchment / bucketSide;
        int bi = Math.clamp((int)Math.floor(lx / bucketSize), 0, bucketSide - 1);
        int bj = Math.clamp((int)Math.floor(lz / bucketSize), 0, bucketSide - 1);
        List<LakeBasins.Basin> list = buckets.get(bj * bucketSide + bi);
        double wx = island.originX + lx;
        double wz = island.originZ + lz;
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i).sample(wx, wz, raw).interior()) {
                return true;
            }
        }
        return false;
    }

    static int gridIndex(double lx, double lz, double cellSize) {
        int gx = (int)Math.floor(lx / cellSize);
        int gz = (int)Math.floor(lz / cellSize);
        return gx >= 0 && gx < GRID_SIDE && gz >= 0 && gz < GRID_SIDE ? (gz << 6) | gx : -1;
    }

    boolean containsBounds(double lx, double lz) {
        return lx >= this.minX && lx <= this.maxX && lz >= this.minZ && lz <= this.maxZ;
    }

    static Sample evaluate(MiniSubRiver[][] buckets, double cellSize, double scale, double lx, double lz, double surface) {
        return evaluate(buckets, cellSize, scale, lx, lz, surface, false);
    }

    static Sample evaluate(MiniSubRiver[][] buckets, double cellSize, double scale, double lx, double lz, double surface, boolean v3Smooth) {
        if (buckets == null) {
            return null;
        }
        int idx = gridIndex(lx, lz, cellSize);
        if (idx < 0) {
            return null;
        }
        MiniSubRiver[] list = buckets[idx];
        if (list == null) {
            return null;
        }

        double bestScore = -1.0;
        boolean bestWet = false;
        double bestInfluence = 0.0;
        double bestDist = 1.55;
        double bestWater = 63.0;
        double bestBedOffset = 0.0;
        double bestDirX = 0.0;
        double bestDirZ = 0.0;
        double bestSpan = 0.0;
        double bestCarve = 0.0;
        double bestBankFloor = Double.NEGATIVE_INFINITY;

        for (int i = 0; i < list.length; i++) {
            MiniSubRiver seg = list[i];
            if (!seg.containsBounds(lx, lz)) {
                continue;
            }
            double u = TerrainNoise.clamp(((lx - seg.x0) * seg.dx + (lz - seg.z0) * seg.dz) * seg.invLenSq, 0.0, 1.0);
            double px = seg.x0 + u * seg.dx;
            double pz = seg.z0 + u * seg.dz;
            double sep = Math.hypot(lx - px, lz - pz);
            double apron = TerrainNoise.lerp(seg.apron0, seg.apron1, u);
            if (sep >= apron) {
                continue;
            }
            double halfW = TerrainNoise.lerp(seg.halfWidth0, seg.halfWidth1, u);
            double water = TerrainNoise.lerp(seg.water0, seg.water1, u);
            double depth = TerrainNoise.lerp(seg.depth0, seg.depth1, u);
            double normDist = sep / Math.max(1.0e-6, halfW);
            double influence = 1.0 - TerrainNoise.smoother(halfW, apron, sep);
            if (influence <= 0.0) {
                continue;
            }
            double deep = 1.0 - TerrainNoise.smoother(0.0, 0.96, normDist);
            double waterLine = v3Smooth ? TerrainNoise.smoother(0.70, 1.10, normDist) : TerrainNoise.smoother(0.76, 1.06, normDist);
            double bedOffset = TerrainNoise.lerp(-0.55 - Math.max(0.0, depth - 0.55) * deep, 0.85, waterLine);
            if (!v3Smooth && normDist < 0.25) {
                bedOffset = Math.min(bedOffset, -depth);
            }
            boolean wet = bedOffset < 0.0;
            double carve = 0.0;
            if (!Double.isNaN(surface)) {
                double splice = TerrainNoise.smoother(halfW, apron, sep);
                double bankTarget = TerrainNoise.lerp(water + bedOffset, surface, splice);
                carve = Math.max(0.0, surface - bankTarget);
                // Protective low-bank containment floor in v3+: raise dry banks dipping below water so small streams
                // never expose hanging 1-block water walls on side slopes (zero effect on normal banks already above water).
                if (v3Smooth && (!wet || bedOffset >= -0.95) && water > 63.0) {
                    double rimTarget = water + 1.05;
                    if (surface < rimTarget && rimTarget - surface <= 6.5) {
                        double rimOuter = Math.min(apron * 0.92, halfW * 1.12 + 2.4 / scale);
                        double rimWeight = 1.0 - TerrainNoise.smoother(rimOuter, apron, sep);
                        double floorY = TerrainNoise.lerp(surface, rimTarget, rimWeight);
                        if (floorY > bestBankFloor) {
                            bestBankFloor = floorY;
                        }
                    }
                }
            }
            bestCarve = Math.max(bestCarve, carve);
            double score = wet ? 2.0 + 1.0 / (1.0 + sep) : influence;
            if (score > bestScore) {
                bestScore = score;
                bestWet = wet;
                bestInfluence = influence;
                bestDist = normDist;
                bestWater = water;
                bestBedOffset = bedOffset;
                bestDirX = seg.dirX;
                bestDirZ = seg.dirZ;
                bestSpan = TerrainNoise.clamp(2.0 * halfW * scale, MIN_WIDTH_BLOCKS, V3_MAX_WIDTH_BLOCKS);
            }
        }

        return bestScore < 0.0
            ? null
            : new Sample(bestInfluence, bestDist, bestWater, bestBedOffset, bestDirX, bestDirZ, bestCarve, bestWet, bestSpan, bestBankFloor);
    }

    record Sample(
        double influence,
        double distance,
        double water,
        double bedOffset,
        double directionX,
        double directionZ,
        double carve,
        boolean wet,
        double span,
        double bankFloor
    ) {
    }
}
