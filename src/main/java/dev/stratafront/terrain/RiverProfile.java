package dev.stratafront.terrain;

import static dev.stratafront.terrain.TerrainNoise.*;
import static dev.stratafront.terrain.WorldOption.*;

/** Downstream-constrained longitudinal solution of a single surveyed drainage reach. */
final class RiverProfile {
    private final double[] head;
    private final double[] bed;
    private final double[] tunnel;
    private final double[] lengths;
    private final int waterfall;
    private final double fallDrop;
    final boolean caves;

    static RiverProfile survey(RiverReach reach, Island island, TerrainSettings settings, long seed,
                               double scale, double outlet, double outletBed,
                               double desiredDepth, boolean spring, double gradeShape, double headCeiling) {
        int count = (int) clamp(settings.option(HYDRO_SURVEY_STEPS), 6, 48);
        double[] support = new double[count + 1];
        double[] cover = new double[count + 1];
        double[] valley = new double[count + 1];
        double[] lengths = new double[count + 1];
        double[] widths = new double[count + 1];
        boolean v3 = settings.isV3OrLater();
        for (int i = 0; i <= count; i++) {
            double t = (double) i / count;
            double x = island.originX + reach.x(t);
            double z = island.originZ + reach.z(t);
            double dx = reach.directionX(t);
            double dz = reach.directionZ(t);
            widths[i] = reach.width(t) * scale;
            double radius = Math.max(2.5 / scale, reach.width(t) * 1.10) / Math.max(1e-6, Math.hypot(dx, dz));
            cover[i] = island.height(x, z);
            valley[i] = v3 ? island.mountainValley(x, z) : 0.0;
            double left = island.height(x - dz * radius, z + dx * radius);
            double right = island.height(x + dz * radius, z - dx * radius);
            double banks = Math.min(cover[i], Math.min(left, right));
            double rise = Math.max(0, banks - TerrainEngine.SEA_LEVEL - lerp(2, 10, smooth(25, 115, widths[i])));
            support[i] = TerrainEngine.SEA_LEVEL + rise * smoother(0, 18, rise);
            if (i > 0) {
                double before = (double) (i - 1) / count;
                lengths[i] = Math.hypot(reach.x(t) - reach.x(before), reach.z(t) - reach.z(before)) * scale;
            }
        }

        double maximumGrade = clamp(settings.option(RIVER_MAX_GRADE), 0, 0.5);
        double start = Math.max(outlet, Math.min(headCeiling, support[0] - lerp(0.7, 4.2, smooth(65, 500, support[0]))));
        double[] head = new double[count + 1];
        double[] bed = new double[count + 1];
        double[] tunnel = new double[count + 1];
        head[count] = outlet;
        bed[count] = outletBed;

        // Work upstream from the already-solved outlet. If the surveyed valley cannot hold the
        // outlet elevation, this reach cannot exist; its upstream branches won't be attached.
        double upstreamSupport = support[0];
        double[] corridorCeiling = Double.isFinite(headCeiling) ? new double[count] : null;
        if (corridorCeiling != null) {
            for (int i = 0; i < count; i++) {
                upstreamSupport = Math.min(upstreamSupport, support[i]);
                corridorCeiling[i] = upstreamSupport;
            }
        }
        for (int i = count - 1; i >= 0; i--) {
            // The common water envelope lowers crossings over low saddles. Keep the
            // route so a low bank cannot erase the whole upstream branch.
            double t = (double) i / count;
            double progress = t + gradeShape * t * (1 - t) * (1 - 2 * t);
            double wanted = lerp(start, outlet, progress);
            double grade = Math.min(maximumGrade, lerp(0.50, 0.10, smoother(20, 115, widths[i])))
                * lerp(0.11, 1, smooth(80, 305, support[i]));
            // Inside mountains / deep overburden, keep underground rivers flat and navigable
            // instead of climbing steeply like short underground waterfalls — except along genuine
            // carved alpine valleys where open mountain streams descend cleanly with the valley floor.
            double valleyOpen = v3 ? smoother(0.08, 0.42, valley[i]) : 0.0;
            double mountainCover = smoother(lerp(28, 72, valleyOpen), lerp(48, 96, valleyOpen), cover[i] - head[i + 1]);
            grade = lerp(grade, Math.min(grade, lerp(0.045, 0.24, valleyOpen)), mountainCover);
            double localCeiling = corridorCeiling == null ? support[i] : corridorCeiling[i];
            double cut = Math.min(localCeiling - 0.05, wanted);
            head[i] = Math.max(head[i + 1], Math.min(cut, head[i + 1] + lengths[i + 1] * grade));
        }

        int fall = -1;
        double drop = 0;
        WaterfallSettings falls = settings.waterfallSettings();
        boolean explicitFalls = settings.waterfalls().isPresent();
        double effectiveFallChance = v3 && !explicitFalls && !settings.options().containsKey(FALL_CHANCE.key())
            ? Math.min(falls.chance(), 0.38)
            : falls.chance();
        double maxHalfWidth = settings.isV2OrLater() ? falls.maxAllowedHalfWidthBlocks(explicitFalls) : 48.0;
        double minimumFall = explicitFalls ? falls.minimumDrop() : Math.max(2, settings.option(FALL_MIN_DROP));
        double cascade = v3 && !explicitFalls ? Math.max(falls.minimumDrop(), 5.0) : falls.minimumDrop();
        if (falls.enabled() && unit(mix(seed + 31)) < effectiveFallChance) {
            double best = 0;
            for (int i = 2; i < count - 1; i++) {
                double rockDrop = cover[i - 1] - cover[i + 1];
                double ordinary = head[i] - head[i + 1];
                if (rockDrop < cascade || head[i - 1] - head[i + 2] < cascade ||
                    widths[i] > maxHalfWidth || cover[i] - head[i] > 32 || lengths[i] < 2) continue;
                double possibleCrest = Math.min(head[i - 1], support[i] - 0.3);
                double possibleFoot = head[i + 2];
                double cap = possibleCrest - possibleFoot;
                double target = Math.min(falls.maximumDrop(), Math.min(cap, rockDrop * 0.84 * falls.pressure()));
                double score = (target - ordinary * 0.5) * (0.7 + 0.3 * island.resistance(
                    island.originX + reach.x((double) i / count), (int) head[i], island.originZ + reach.z((double) i / count), scale));
                if (target >= cascade && score > best) {
                    best = score;
                    fall = i;
                    drop = target >= minimumFall ? target : Math.min(target, Math.max(cascade, minimumFall - 1));
                }
            }
        }
        if (fall >= 0) {
            double crest = Math.min(head[fall - 1], support[fall] - 0.3);
            head[fall] = crest;
            head[fall + 1] = Math.max(head[fall + 2], crest - drop);
            drop = head[fall] - head[fall + 1];
        }

        for (int i = count - 1; i >= 0; i--) {
            double t = (double) i / count;
            double depth = desiredDepth * (spring ? lerp(0.56, 1, smooth(0, 0.20, t)) : 1);
            bed[i] = Math.max(outletBed, Math.max(bed[i + 1], head[i] - Math.max(1.35, depth)));
        }

        double vault = clamp(settings.option(CAVE_RIVER_AIR), 3, 72);
        double rockCover = clamp(settings.option(CAVE_RIVER_ROOF), 3, 140);
        // Any mountain rising above the width-dependent overburden band goes underground smoothly as a cave river
        // instead of carving vertical trenches or circular endpoint craters into hillsides.
        double forceOverburden = v3 ? 50.0 : 48.0;
        double effectiveCaveChance = v3 && !settings.options().containsKey(CAVE_RIVER_CHANCE.key())
            ? Math.min(settings.option(CAVE_RIVER_CHANCE), 0.25)
            : settings.option(CAVE_RIVER_CHANCE);
        boolean randomCaves = settings.option(CAVE_RIVER_WIDTH) >= 3
            && unit(mix(seed + 349)) < effectiveCaveChance;
        boolean hasDeepMountain = false;
        boolean ultraWideRivers = settings.landscape().riverWidth() > 260.0;
        for (int i = 0; i <= count; i++) {
            double overburden = cover[i] - head[i];
            if (v3 ? Drainage.forcedTunnel(true, widths[i], overburden, valley[i], ultraWideRivers) > 0.001 : overburden > 36.0) {
                hasDeepMountain = true;
                break;
            }
        }
        boolean caves = randomCaves || hasDeepMountain;
        if (caves) {
            double corridor = Math.max(18, settings.option(CAVE_RIVER_WIDTH) * 0.95);
            for (int i = 0; i <= count; i++) {
                double overburden = cover[i] - head[i];
                double forced = v3
                    ? Drainage.forcedTunnel(true, widths[i], overburden, valley[i], ultraWideRivers)
                    : smoother(36, forceOverburden, overburden);
                double thickness = overburden - vault;
                int prev = Math.max(0, i - 1);
                int next = Math.min(count, i + 1);
                double neighbors = Math.min(cover[prev] - head[prev], cover[next] - head[next]) - vault;
                double broad = Math.max(widths[i], Math.max(widths[prev], widths[next]));
                double natural = randomCaves
                    ? (1 - smooth(corridor, corridor + 24, broad))
                        * smooth(rockCover, rockCover + 10, thickness)
                        * smooth(rockCover * 0.55, rockCover + 4, neighbors)
                    : 0;
                tunnel[i] = Math.max(forced, natural);
            }
            // Smoothly bridge short 1-station dips so underground rivers stay long and continuous
            // instead of chopping into short waterfall chutes inside mountains.
            for (int i = 1; i < count; i++) {
                if (cover[i] - head[i] > rockCover + vault * 0.6) {
                    tunnel[i] = Math.max(tunnel[i], Math.min(tunnel[i - 1], tunnel[i + 1]) * 0.92);
                }
            }
        }
        return new RiverProfile(head, bed, tunnel, lengths, fall, drop, caves);
    }

    private RiverProfile(double[] head, double[] bed, double[] tunnel, double[] lengths, int waterfall, double fallDrop, boolean caves) {
        this.head = head;
        this.bed = bed;
        this.tunnel = tunnel;
        this.lengths = lengths;
        this.waterfall = waterfall;
        this.fallDrop = fallDrop;
        this.caves = caves;
    }

    double water(double t, boolean includeFall) {
        return sample(head, t, includeFall, 0.44);
    }

    double bed(double t, boolean includeFall) {
        double lead = waterfall < 0 ? 0 : Math.min(0.14, 1.65 / Math.max(1, lengths[waterfall + 1]));
        return sample(bed, t, includeFall, 0.44 - lead);
    }

    double tunnel(double t) {
        return sample(tunnel, t, false, 0);
    }

    double lip() {
        return waterfall < 0 ? -1 : (waterfall + 0.44) / (head.length - 1);
    }

    double drop() {
        return fallDrop;
    }

    private double sample(double[] values, double t, boolean includeFall, double lipPosition) {
        double station = clamp(t, 0, 1) * (values.length - 1);
        int i = Math.min(values.length - 2, (int) station);
        double u = station - i;
        if (includeFall && i == waterfall) {
            double lipRun = Math.min(0.21, 0.88 / Math.max(1, lengths[i + 1]));
            u = smooth(lipPosition - lipRun, lipPosition + lipRun, u);
        }
        return lerp(values[i], values[i + 1], u);
    }
}
