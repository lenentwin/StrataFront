package dev.stratafront.terrain;

final class RiverReach {
    private static final int LEGACY_CURVE_SAMPLES = 6;
    private static final int REWORK_CURVE_SAMPLES = 12;
    private static final int V3_CURVE_SAMPLES = 20;
    private static final ThreadLocal<double[]> BANK_SCRATCH = ThreadLocal.withInitial(() -> new double[V3_CURVE_SAMPLES * 2]);
    final double x;
    final double z;
    final double minX;
    final double maxX;
    final double minZ;
    final double maxZ;
    final double startWidth;
    final double endWidth;
    final double pruningBound;
    final double inverseWidthSquared;
    private final double ax;
    private final double bx;
    private final double cx;
    private final double az;
    private final double bz;
    private final double cz;
    private final int curveSamples;
    private final double sampleStep;
    private final double[] polylineX;
    private final double[] polylineZ;
    private final double oneBlock;
    private final double slotWidth;
    private final double poolDepth;
    private final double poolRadius;
    private final double minimumFall;
    private final boolean v2WaterfallMath;
    private final boolean v3Hydrology;
    private final boolean ultraWideRivers;
    private final double caveWidth;
    private final double coverRequired;
    private final double vaultHeight;
    private final double scale;
    private final double normalX;
    private final double normalZ;
    private final double waveAmplitude;
    private final double phase;
    private final double beat;
    private final double overtone;
    private final boolean source;
    private final RiverProfile profile;
    private final long morphologySeed;
    RiverMorphology morphology;
    private boolean waterfall;
    private double start;
    private double[] surface;
    double minWater = Double.NEGATIVE_INFINITY;
    private double[] bore;
    private boolean springPool;
    private boolean connectsDownstream;
    private int fallStation = -1;
    final double flow;
    RiverDelta delta;
    private final double maxChordSlack;
    private final double maxPossibleWidth;

    RiverReach(
        double x,
        double z,
        double endX,
        double endZ,
        double startX,
        double startZ,
        double endTangentX,
        double endTangentZ,
        double startWidth,
        double endWidth,
        boolean source,
        Island island,
        TerrainSettings settings,
        double scale,
        double flow,
        long reachSeed,
        double outlet,
        double outletBed,
        double depth,
        double sinuosity,
        double headCeiling
    ) {
        this.x = x;
        this.morphologySeed = reachSeed;
        this.z = z;
        double dx = endX - x;
        double dz = endZ - z;
        double length = Math.hypot(dx, dz);
        this.normalX = -dz / Math.max(1.0E-8, length);
        this.normalZ = dx / Math.max(1.0E-8, length);
        double drop = Math.max(0.0, island.height(island.originX + x, island.originZ + z) - outlet);
        double grade = drop / Math.max(9.0, length * scale);
        this.v3Hydrology = settings.isV3OrLater();
        this.ultraWideRivers = settings.landscape().riverWidth() > 260.0;
        double meander = TerrainNoise.lerp(this.v3Hydrology ? 0.22 : 0.3, 1.0, 1.0 - TerrainNoise.smoother(this.v3Hydrology ? 0.015 : 0.032, this.v3Hydrology ? 0.14 : 0.27, grade));
        double resistance = island.resistance(island.originX + (x + endX) * 0.5, (int)outlet, island.originZ + (z + endZ) * 0.5, scale);
        double grain = TerrainNoise.noise(island.seed + 621L, x, z, 510.0);
        double ampBase = this.v3Hydrology ? (0.16 + 0.11 * grain) : (0.13 + 0.08 * grain);
        this.waveAmplitude = Math.min(length * (this.v3Hydrology ? 0.36 : 0.42), sinuosity * length * ampBase * meander * TerrainNoise.lerp(1.0, this.v3Hydrology ? 0.62 : 0.68, resistance));
        this.phase = (Math.PI * 2) * TerrainNoise.unit(TerrainNoise.mix(reachSeed + 631L)) + 1.45 * grain;
        this.beat = (Math.PI * 2) * TerrainNoise.lerp(this.v3Hydrology ? 0.55 : 0.43, this.v3Hydrology ? 1.15 : 0.89, TerrainNoise.unit(TerrainNoise.mix(reachSeed + 633L)));
        this.overtone = TerrainNoise.signed(TerrainNoise.mix(reachSeed + 637L)) * 0.31;
        this.cx = startX;
        this.cz = startZ;
        this.bx = 3.0 * dx - 2.0 * startX - endTangentX;
        this.bz = 3.0 * dz - 2.0 * startZ - endTangentZ;
        this.ax = startX + endTangentX - 2.0 * dx;
        this.az = startZ + endTangentZ - 2.0 * dz;
        this.minX = Math.min(Math.min(x, endX), Math.min(x + this.cx / 3.0, endX - endTangentX / 3.0)) - Math.abs(this.waveAmplitude * this.normalX);
        this.maxX = Math.max(Math.max(x, endX), Math.max(x + this.cx / 3.0, endX - endTangentX / 3.0)) + Math.abs(this.waveAmplitude * this.normalX);
        this.minZ = Math.min(Math.min(z, endZ), Math.min(z + this.cz / 3.0, endZ - endTangentZ / 3.0)) - Math.abs(this.waveAmplitude * this.normalZ);
        this.maxZ = Math.max(Math.max(z, endZ), Math.max(z + this.cz / 3.0, endZ - endTangentZ / 3.0)) + Math.abs(this.waveAmplitude * this.normalZ);

        this.curveSamples = this.v3Hydrology ? V3_CURVE_SAMPLES : (settings.riverReworkEnabled() ? REWORK_CURVE_SAMPLES : LEGACY_CURVE_SAMPLES);
        this.sampleStep = 1.0 / this.curveSamples;
        this.polylineX = new double[this.curveSamples + 1];
        this.polylineZ = new double[this.curveSamples + 1];
        for (int i = 0; i <= this.curveSamples; i++) {
            double param = i * this.sampleStep;
            this.polylineX[i] = this.x(param);
            this.polylineZ[i] = this.z(param);
        }

        this.startWidth = startWidth;
        this.endWidth = endWidth;
        this.source = source;
        this.flow = flow;
        this.oneBlock = 1.0 / Math.max(12.0, length * scale);
        this.scale = scale;
        WaterfallSettings falls = settings.waterfallSettings();
        this.v2WaterfallMath = settings.isV2OrLater();
        this.slotWidth = falls.width() * 0.5 / scale;
        this.poolDepth = this.v2WaterfallMath
            ? falls.poolDepth()
            : (settings.waterfalls().isPresent() ? falls.poolDepth() / 5.2 : falls.poolDepth());
        this.minimumFall = settings.waterfalls().isPresent() ? falls.minimumDrop() : 2.0;
        this.poolRadius = falls.poolRadius();
        this.caveWidth = TerrainNoise.clamp(settings.option(WorldOption.CAVE_RIVER_WIDTH), 0.0, 260.0);
        this.coverRequired = TerrainNoise.clamp(settings.option(WorldOption.CAVE_RIVER_ROOF), 3.0, 140.0);
        this.vaultHeight = TerrainNoise.clamp(settings.option(WorldOption.CAVE_RIVER_AIR), 3.0, 72.0);
        double gradeShape = TerrainNoise.signed(TerrainNoise.mix(reachSeed + 47L))
            * TerrainNoise.clamp(settings.natural().riverGradeVariation(), 0.0, 3.0)
            * 0.17;
        this.profile = RiverProfile.survey(this, island, settings, reachSeed, scale, outlet, outletBed, depth, source, gradeShape, headCeiling);
        this.waterfall = this.profile != null && this.profile.lip() >= 0.0;
        double baseMaxWidth = Math.max(startWidth, endWidth);
        this.maxPossibleWidth = this.waterfall ? baseMaxWidth * (1.0 + 0.13 * Math.max(0.0, this.poolDepth)) : baseMaxWidth;
        double cubicAccelMax = Math.max(
            Math.hypot(2.0 * this.bx, 2.0 * this.bz),
            Math.hypot(6.0 * this.ax + 2.0 * this.bx, 6.0 * this.az + 2.0 * this.bz)
        );
        double waveAccelMax = 0.0;
        if (this.waveAmplitude != 0.0) {
            double absOver = Math.abs(this.overtone);
            double absBeat = Math.abs(this.beat);
            double m0 = 0.69 + absOver;
            double m1 = absBeat * (0.69 + 1.83 * absOver);
            double m2 = absBeat * absBeat * (0.69 + 1.83 * 1.83 * absOver);
            if (this.v3Hydrology) {
                waveAccelMax = Math.abs(this.waveAmplitude) * (Math.PI * Math.PI * m0 + 2.0 * Math.PI * m1 + m2);
            } else {
                // On t in [0,1]: u=t(1-t) <= 0.25, u^2 <= 0.0625, |2u(1-2t)| <= 0.25, |2(1-2t)^2 - 4u| <= 2.0.
                waveAccelMax = 16.0 * Math.abs(this.waveAmplitude) * (2.0 * m0 + 0.5 * m1 + 0.0625 * m2);
            }
        }
        // Provable Taylor bound on max distance between curve(t0+u*h) and chord(u), padded against FP rounding.
        this.maxChordSlack = this.sampleStep * this.sampleStep * 0.125 * (cubicAccelMax + waveAccelMax) * 1.0001 + 1.0E-9;
        double boundWidth = this.v3Hydrology ? this.maxPossibleWidth : baseMaxWidth;
        double wideMinBound = 192.0 / scale;
        double narrowMinBound = 108.0 / scale;
        double valleyScanPad = Math.max(wideMinBound, boundWidth * 1.35 + 184.0 / scale);
        boolean needsWideValleyBound = this.v3Hydrology
            && Math.max(island.height(island.originX + x, island.originZ + z), outlet) > 66.0
            && island.hasMountainValleyInBox(
                island.originX + this.minX - valleyScanPad,
                island.originX + this.maxX + valleyScanPad,
                island.originZ + this.minZ - valleyScanPad,
                island.originZ + this.maxZ + valleyScanPad,
                0.05
            );
        double minBound = needsWideValleyBound ? valleyScanPad : narrowMinBound;
        this.pruningBound = Math.max(boundWidth * 1.32, minBound);
        this.inverseWidthSquared = 1.0 / (this.pruningBound * this.pruningBound);
    }

    void setConnectsDownstream(boolean connectsDownstream) {
        this.connectsDownstream = connectsDownstream;
    }

    boolean connectsDownstream() {
        return this.connectsDownstream;
    }

    long morphologySeed() {
        return this.morphologySeed;
    }

    double start() {
        return this.start;
    }

    boolean isHeadwater() {
        return this.source || this.start > 0.0;
    }

    boolean coversStation(double t, double x, double z) {
        if (t > this.start + 1.0E-7 && t < 0.9999999) {
            return true;
        }
        boolean atStart = t <= this.start + 1.0E-7;
        if (this.v3Hydrology) {
            // Round join on all interior segment junctions (start is always either headwater or upstream join;
            // end is interior whenever another segment continues downstream). Eliminates giant pie-slice wedges
            // on outer bends of wide rivers (up to 500+ blocks) while keeping flat mouth clipping at sea outlets.
            if (atStart || this.connectsDownstream) {
                return true;
            }
        } else if (atStart && (this.source || this.start > 0.0)) {
            return true;
        }
        double dx = this.directionX(t);
        double dz = this.directionZ(t);
        double along = (x - this.x(t)) * dx + (z - this.z(t)) * dz;
        double overlap = this.v3Hydrology ? Math.max(0.0, this.width(t) * 0.18 * Math.sqrt(dx * dx + dz * dz)) : 0.0;
        return t < 0.5 ? along >= -overlap : along <= overlap;
    }

    double limitLength(double available, double scale) {
        int samples = 24;
        double distance = 0.0;
        double previousX = this.x(1.0);
        double previousZ = this.z(1.0);

        for (int i = 23; i >= 0; i--) {
            double t = i / 24.0;
            double px = this.x(t);
            double pz = this.z(t);
            double piece = Math.hypot(previousX - px, previousZ - pz) * scale;
            if (distance + piece > available) {
                this.start = Math.min(Math.nextDown(1.0), t + (1.0 - (available - distance) / piece) / 24.0);
                if (this.waterfall && this.profile.lip() <= this.start + 3.0 * this.oneBlock) {
                    this.waterfall = false;
                }

                return available;
            }

            previousX = px;
            previousZ = pz;
            distance += piece;
        }

        return distance;
    }

    double approxLengthBlocks() {
        return this.arcLengthBlocks(this.start, 1.0);
    }

    double arcLengthBlocks(double fromT, double toT) {
        double a = TerrainNoise.clamp(fromT, this.start, 1.0);
        double b = TerrainNoise.clamp(toT, this.start, 1.0);
        if (b <= a) {
            return 0.0;
        }

        int samples = 16;
        double distance = 0.0;
        double prevX = this.x(a);
        double prevZ = this.z(a);

        for (int i = 1; i <= 16; i++) {
            double t = TerrainNoise.lerp(a, b, i / 16.0);
            double px = this.x(t);
            double pz = this.z(t);
            distance += Math.hypot(px - prevX, pz - prevZ) * this.scale;
            prevX = px;
            prevZ = pz;
        }

        return distance;
    }

    boolean routed() {
        return this.profile != null;
    }

    void setSurface(double[] levels, byte[] anchored, double[] cover) {
        this.setSurface(levels, anchored, cover, null);
    }

    void setSurface(double[] levels, byte[] anchored, double[] cover, Island island) {
        this.surface = levels;
        double mw = Double.POSITIVE_INFINITY;
        for (int idx = 0; idx < levels.length; idx++) {
            if (levels[idx] < mw) {
                mw = levels[idx];
            }
        }
        this.minWater = mw;
        if (this.waterfall) {
            double lip = this.profile.lip();
            double at = this.surfaceIndex(lip);
            int i = Math.max(0, Math.min(levels.length - 2, (int)Math.ceil(at) - 1));
            if (anchored[i] == 0
                && anchored[i + 1] == 0
                && !(levels[i] - levels[i + 1] < this.minimumFall)
                && !(cover[i] - levels[i] > 32.0)
                && !(cover[i + 1] - levels[i + 1] > 32.0)) {
                this.fallStation = i;
            } else {
                this.waterfall = false;
            }
        }

        double[] valley = null;
        if (this.v3Hydrology && island != null) {
            valley = new double[levels.length];
            for (int i = 0; i < levels.length; i++) {
                double t = TerrainNoise.lerp(this.start, 1.0, (double)i / (levels.length - 1));
                valley[i] = island.mountainValley(island.originX + this.x(t), island.originZ + this.z(t));
            }
        }

        if (!this.profile.caves) {
            boolean anyMountain = false;

            for (int i = 0; i < levels.length; i++) {
                double t = TerrainNoise.lerp(this.start, 1.0, (double)i / (levels.length - 1));
                double mv = valley != null ? valley[i] : 0.0;
                double overburden = cover[i] - levels[i];
                if (this.v3Hydrology) {
                    if (Drainage.forcedTunnel(true, this.width(t) * this.scale, overburden, mv, this.ultraWideRivers) > 0.001) {
                        anyMountain = true;
                        break;
                    }
                } else if (overburden > 36.0) {
                    anyMountain = true;
                    break;
                }
            }

            if (!anyMountain) {
                return;
            }
        }

        this.bore = new double[levels.length];
        double corridor = Math.max(18.0, this.caveWidth * 0.95);

        for (int i = 0; i < this.bore.length; i++) {
            double overburden = cover[i] - levels[i];
            double t = TerrainNoise.lerp(this.start, 1.0, (double)i / (this.bore.length - 1));
            double widthBlocks = this.width(t) * this.scale;
            double mv = valley != null ? valley[i] : 0.0;
            double forced = this.v3Hydrology
                ? Drainage.forcedTunnel(true, widthBlocks, overburden, mv, this.ultraWideRivers)
                : TerrainNoise.smoother(36.0, 48.0, overburden);
            if (anchored[i] == 0 || (this.v3Hydrology ? forced > 0.001 : !(overburden <= 48.0))) {
                double clearance = overburden - this.vaultHeight;
                double resurveyed = (1.0 - TerrainNoise.smooth(corridor, corridor + 24.0, widthBlocks))
                    * TerrainNoise.smoother(this.coverRequired, this.coverRequired + 10.0, clearance)
                    * TerrainNoise.smoother(63.0, 65.0, levels[i]);
                this.bore[i] = Math.max(forced, Math.max(resurveyed, this.profile.tunnel(t)));
                if (this.source && this.start == 0.0 && i < this.bore.length * 0.38 && this.bore[i] > 0.25) {
                    this.springPool = true;
                }
            }
        }

        for (int i = 1; i < this.bore.length - 1; i++) {
            if (cover[i] - levels[i] > this.coverRequired + this.vaultHeight * 0.6) {
                this.bore[i] = Math.max(this.bore[i], Math.min(this.bore[i - 1], this.bore[i + 1]) * 0.92);
            }
        }
    }

    private double surfaceIndex(double t) {
        return TerrainNoise.clamp((t - this.start) / (1.0 - this.start), 0.0, 1.0) * (this.surface.length - 1);
    }

    double water(double t) {
        if (this.surface == null) {
            return this.profile.water(t, this.waterfall);
        }

        double station = this.surfaceIndex(t);
        int i = Math.min(this.surface.length - 2, (int)station);
        double u = station - i;
        if (this.waterfall && i == this.fallStation) {
            double lip = this.surfaceIndex(this.profile.lip()) - i;
            double run = Math.min(0.28, 0.85 * this.oneBlock * this.surface.length);
            u = TerrainNoise.smooth(Math.max(0.0, lip - run), Math.min(1.0, lip + run), u);
        }

        return TerrainNoise.lerp(this.surface[i], this.surface[i + 1], u);
    }

    double bed(double t) {
        if (this.surface == null) {
            return this.profile.bed(t, this.waterfall);
        }

        double depth = this.profile.water(t, this.waterfall) - this.profile.bed(t, this.waterfall);
        return this.water(t) - Math.max(1.35, depth) - 2.0 * this.springPool(t);
    }

    double tunnel(double t) {
        if (this.bore == null) {
            return this.surface == null ? this.profile.tunnel(t) : 0.0;
        }

        double at = this.surfaceIndex(t);
        int i = Math.min(this.bore.length - 2, (int)at);
        return TerrainNoise.lerp(this.bore[i], this.bore[i + 1], at - i);
    }

    double proposedFallDrop() {
        return this.profile.drop();
    }

    double waterfallSite() {
        return this.waterfall ? this.profile.lip() : -1.0;
    }

    void convertToRapids() {
        this.waterfall = false;
    }

    double width(double t) {
        double width = TerrainNoise.lerp(this.startWidth, this.endWidth, t);
        if (this.waterfall) {
            double constriction = 1.0 - TerrainNoise.smooth(2.0 * this.oneBlock, Math.min(0.17, 15.0 * this.oneBlock), Math.abs(t - this.profile.lip()));
            double lipTarget;
            if (this.v2WaterfallMath) {
                // Proportional gorge constriction driven by channel width and slot setting instead of choking wide rivers to ~17 blocks.
                double ratio = TerrainNoise.smoother(0.0, 1.0, this.slotWidth / Math.max(1.0E-4, width));
                lipTarget = width * TerrainNoise.lerp(0.68, 0.90, ratio);
            } else {
                lipTarget = Math.min(this.slotWidth, width * 0.84);
            }
            width = TerrainNoise.lerp(width, lipTarget, constriction);
            double plungeFlare = this.v2WaterfallMath ? Math.min(4.0, this.plunge(t)) : this.plunge(t);
            width *= 1.0 + 0.13 * plungeFlare;
        }

        if (this.start > 0.0) {
            return width * TerrainNoise.lerp(0.1, 1.0, TerrainNoise.smooth(this.start, this.start + Math.min(0.23, (1.0 - this.start) * 0.82), t));
        } else {
            double springFloor = this.v3Hydrology ? 0.78 : 0.54;
            return this.source ? width * Math.min(1.0, TerrainNoise.lerp(springFloor, 1.0, TerrainNoise.smooth(0.0, 0.23, t)) + 0.3 * this.springPool(t)) : width;
        }
    }

    private double springPool(double t) {
        return this.springPool ? 1.0 - TerrainNoise.smoother(0.05, 0.18, t) : 0.0;
    }

    double bankBend(double t, double width, double directionX, double directionZ) {
        double speed = Math.max(1.0E-6, Math.hypot(directionX, directionZ));
        double acceleration = this.waveAcceleration(t);
        double curvature = (
                directionX * (6.0 * this.az * t + 2.0 * this.bz + this.normalZ * acceleration)
                    - directionZ * (6.0 * this.ax * t + 2.0 * this.bx + this.normalX * acceleration)
            )
            / (speed * speed * speed);
        double junction = TerrainNoise.smooth(0.0, 0.15, t) * (1.0 - TerrainNoise.smooth(0.86, 1.0, t));
        return TerrainNoise.clamp(curvature * width, -0.75, 0.75) * junction;
    }

    double plunge(double t) {
        if (!this.waterfall) {
            return 0.0;
        }

        double pool = this.profile.lip() + Math.min(0.12, this.poolRadius * 0.62 * this.oneBlock);
        return (1.0 - TerrainNoise.smooth(2.0 * this.oneBlock, Math.min(0.35, this.poolRadius * this.oneBlock), Math.abs(t - pool))) * this.poolDepth;
    }

    double curtainDrop(double t, double distance) {
        double maxDist = this.v2WaterfallMath ? 0.88 : 0.74;
        if (this.waterfall && !(distance > maxDist)) {
            double lip = this.profile.lip();
            double edge = TerrainNoise.smooth(lip - 2.8 * this.oneBlock, lip - 1.3 * this.oneBlock, t)
                * (1.0 - TerrainNoise.smooth(lip - 0.3 * this.oneBlock, lip + 0.55 * this.oneBlock, t));
            double drop = this.fallStation < 0 ? this.profile.drop() : this.surface[this.fallStation] - this.surface[this.fallStation + 1];
            double fadeStart = this.v2WaterfallMath ? 0.5 : 0.39;
            return Math.max(0.0, Math.min(this.water(t) - this.bed(t) - 0.9, drop * edge * (1.0 - TerrainNoise.smooth(fadeStart, maxDist, distance))));
        } else {
            return 0.0;
        }
    }

    double lowerBound(double px, double pz) {
        double dx = Math.max(0.0, Math.max(this.minX - px, px - this.maxX));
        double dz = Math.max(0.0, Math.max(this.minZ - pz, pz - this.maxZ));
        return (dx * dx + dz * dz) * this.inverseWidthSquared;
    }

    double lowerBoundPadded(double px, double pz, double pad) {
        double dx = Math.max(0.0, Math.max(this.minX - pad - px, px - (this.maxX + pad)));
        double dz = Math.max(0.0, Math.max(this.minZ - pad - pz, pz - (this.maxZ + pad)));
        return (dx * dx + dz * dz) * this.inverseWidthSquared;
    }

    double overlapRadius(double margin) {
        double base = Math.max(this.startWidth, this.endWidth);
        if (this.waterfall) {
            base *= 1.0 + 0.13 * Math.max(0.0, this.poolDepth);
        }

        return base * 1.32 + margin + 0.001;
    }

    double project(double px, double pz) {
        double closest = Double.POSITIVE_INFINITY;
        double t = 0.0;

        for (int i = 0; i < this.curveSamples; i++) {
            double offsetX = px - this.polylineX[i];
            double offsetZ = pz - this.polylineZ[i];
            double dx = this.polylineX[i + 1] - this.polylineX[i];
            double dz = this.polylineZ[i + 1] - this.polylineZ[i];
            double projection = TerrainNoise.clamp((offsetX * dx + offsetZ * dz) / Math.max(1.0E-12, dx * dx + dz * dz), 0.0, 1.0);
            double u = offsetX - projection * dx;
            double v = offsetZ - projection * dz;
            double error = u * u + v * v;
            if (error < closest) {
                closest = error;
                t = (i + projection) * this.sampleStep;
            }
        }

        t = Math.max(this.start, t);

        for (int iteration = 0; iteration < 4; iteration++) {
            double displacement = 0.0;
            double velocity = 0.0;
            double acceleration = 0.0;
            if (this.waveAmplitude != 0.0) {
                double arg = this.phase + this.beat * t;
                double arg2 = this.phase * 0.67 + this.beat * t * 1.83;
                double a = Math.sin(arg);
                double b = Math.sin(arg2);
                double o = 0.69 * a + this.overtone * b;
                double v = this.beat * (0.69 * Math.cos(arg) + 1.83 * this.overtone * Math.cos(arg2));
                double q = -this.beat * this.beat * (0.69 * a + this.overtone * 1.83 * 1.83 * b);
                if (this.v3Hydrology) {
                    double s = Math.sin(Math.PI * t);
                    double ds = Math.PI * Math.cos(Math.PI * t);
                    double d2s = -Math.PI * Math.PI * s;
                    displacement = this.waveAmplitude * s * o;
                    velocity = this.waveAmplitude * (ds * o + s * v);
                    acceleration = this.waveAmplitude * (d2s * o + 2.0 * ds * v + s * q);
                } else {
                    double u = t * (1.0 - t);
                    double du = 1.0 - 2.0 * t;
                    displacement = 16.0 * this.waveAmplitude * u * u * o;
                    velocity = 16.0 * this.waveAmplitude * (2.0 * u * du * o + u * u * v);
                    acceleration = 16.0 * this.waveAmplitude * ((2.0 * du * du - 4.0 * u) * o + 4.0 * u * du * v + u * u * q);
                }
            }

            double offsetX = ((this.ax * t + this.bx) * t + this.cx) * t + this.x + this.normalX * displacement - px;
            double offsetZ = ((this.az * t + this.bz) * t + this.cz) * t + this.z + this.normalZ * displacement - pz;
            double directionX = (3.0 * this.ax * t + 2.0 * this.bx) * t + this.cx + this.normalX * velocity;
            double directionZ = (3.0 * this.az * t + 2.0 * this.bz) * t + this.cz + this.normalZ * velocity;
            double gradient = offsetX * directionX + offsetZ * directionZ;
            double curvature = directionX * directionX
                + directionZ * directionZ
                + offsetX * (6.0 * this.ax * t + 2.0 * this.bx + this.normalX * acceleration)
                + offsetZ * (6.0 * this.az * t + 2.0 * this.bz + this.normalZ * acceleration);
            if (curvature <= 0.0) {
                break;
            }

            double candidate = TerrainNoise.clamp(t - gradient / curvature, this.start, 1.0);
            if (Math.abs(candidate - t) < 1.0E-10 || this.distanceSquared(px, pz, candidate) > offsetX * offsetX + offsetZ * offsetZ) {
                break;
            }

            t = candidate;
        }

        return t;
    }

    /**
     * Finds the station minimizing the signed bank clearance {@code dist(p, curve(t)) - width(t)}.
     * Because the minimum of a family of continuous SDFs is 1-Lipschitz even across inner-meander
     * caustics where {@code t} jumps between branches of different width, bank carving stays continuous.
     */
    double maxPossibleWidth() {
        return this.maxPossibleWidth;
    }

    double projectBank(double px, double pz) {
        return this.projectBankIfWithin(px, pz, -1.0);
    }

    /**
     * Same exact bank-SDF minimizer as {@link #projectBank(double, double)}, but returns {@code Double.NaN}
     * immediately (with zero trig/sqrt calls) when {@code maxDistance >= 0} and the provable Taylor lower
     * bound proves no point on the curve lies within {@code maxDistance} of {@code (px, pz)}.
     */
    double projectBankIfWithin(double px, double pz, double maxDistance) {
        // First evaluate the closest polyline chord (no trig/sqrt), then skip every other chord
        // whose provable Taylor lower bound cannot beat bestSdf.
        int n = this.curveSamples;
        double[] scratch = BANK_SCRATCH.get();
        int closestIdx = -1;
        double closestChordSq = Double.POSITIVE_INFINITY;
        for (int i = 0; i < n; i++) {
            double t0 = i * this.sampleStep;
            double t1 = (i + 1) * this.sampleStep;
            if (t1 < this.start) {
                scratch[i] = Double.POSITIVE_INFINITY;
                continue;
            }
            double offsetX = px - this.polylineX[i];
            double offsetZ = pz - this.polylineZ[i];
            double dx = this.polylineX[i + 1] - this.polylineX[i];
            double dz = this.polylineZ[i + 1] - this.polylineZ[i];
            double projection = TerrainNoise.clamp((offsetX * dx + offsetZ * dz) / Math.max(1.0E-12, dx * dx + dz * dz), 0.0, 1.0);
            double u = offsetX - projection * dx;
            double v = offsetZ - projection * dz;
            double errSq = u * u + v * v;
            scratch[i] = errSq;
            scratch[n + i] = Math.max(this.start, t0 + projection * this.sampleStep);
            if (errSq < closestChordSq) {
                closestChordSq = errSq;
                closestIdx = i;
            }
        }

        if (closestIdx < 0) {
            return this.start;
        }
        if (maxDistance >= 0.0) {
            double dLim = maxDistance + this.maxChordSlack;
            if (closestChordSq >= dLim * dLim) {
                return Double.NaN;
            }
        }

        double bestT = this.start;
        double bestSdf = this.bankSdf(px, pz, bestT);
        double endSdf = this.bankSdf(px, pz, 1.0);
        if (endSdf < bestSdf) {
            bestSdf = endSdf;
            bestT = 1.0;
        }

        double candT = scratch[n + closestIdx];
        double sdf = this.bankSdf(px, pz, candT);
        if (sdf < bestSdf) {
            bestSdf = sdf;
            bestT = candT;
        }
        double slackAndWidth = this.maxChordSlack + this.maxPossibleWidth;
        for (int i = 0; i < n; i++) {
            double errSq = scratch[i];
            if (i == closestIdx || errSq == Double.POSITIVE_INFINITY) {
                continue;
            }
            double t0 = i * this.sampleStep;
            if (t0 >= this.start) {
                double lb = bestSdf + slackAndWidth;
                if (lb > 0.0 && errSq >= lb * lb) {
                    continue;
                }
            }
            double ct = scratch[n + i];
            double csdf = this.bankSdf(px, pz, ct);
            if (csdf < bestSdf) {
                bestSdf = csdf;
                bestT = ct;
            }
        }

        // Golden-section refinement around bestT: always monotonic, never stalls when curvature <= 0.
        // 10 iterations narrow the bracket to ~0.0014 in t (<0.4 blocks on a 256-block curved reach).
        double a = Math.max(this.start, bestT - this.sampleStep);
        double b = Math.min(1.0, bestT + this.sampleStep);
        double invPhi = 0.6180339887498949;
        double c = b - (b - a) * invPhi;
        double d = a + (b - a) * invPhi;
        double fc = this.bankSdf(px, pz, c);
        double fd = this.bankSdf(px, pz, d);
        for (int iter = 0; iter < 10; iter++) {
            if (fc < fd) {
                b = d;
                d = c;
                fd = fc;
                c = b - (b - a) * invPhi;
                fc = this.bankSdf(px, pz, c);
            } else {
                a = c;
                c = d;
                fc = fd;
                d = a + (b - a) * invPhi;
                fd = this.bankSdf(px, pz, d);
            }
        }
        double mid = 0.5 * (a + b);
        double midSdf = this.bankSdf(px, pz, mid);
        return midSdf < bestSdf ? mid : bestT;
    }

    private double bankSdf(double px, double pz, double t) {
        double w = this.wave(t);
        double dx = px - (((this.ax * t + this.bx) * t + this.cx) * t + this.x + this.normalX * w);
        double dz = pz - (((this.az * t + this.bz) * t + this.cz) * t + this.z + this.normalZ * w);
        return Math.sqrt(dx * dx + dz * dz) - this.width(t);
    }

    double waveValue(double t) {
        return this.wave(t);
    }

    double waveVelocityValue(double t) {
        return this.waveVelocity(t);
    }

    double xWithWave(double t, double wave) {
        return ((this.ax * t + this.bx) * t + this.cx) * t + this.x + this.normalX * wave;
    }

    double zWithWave(double t, double wave) {
        return ((this.az * t + this.bz) * t + this.cz) * t + this.z + this.normalZ * wave;
    }

    double directionXWithVelocity(double t, double velocity) {
        return (3.0 * this.ax * t + 2.0 * this.bx) * t + this.cx + this.normalX * velocity;
    }

    double directionZWithVelocity(double t, double velocity) {
        return (3.0 * this.az * t + 2.0 * this.bz) * t + this.cz + this.normalZ * velocity;
    }

    double x(double t) {
        return ((this.ax * t + this.bx) * t + this.cx) * t + this.x + this.normalX * this.wave(t);
    }

    double z(double t) {
        return ((this.az * t + this.bz) * t + this.cz) * t + this.z + this.normalZ * this.wave(t);
    }

    double directionX(double t) {
        return (3.0 * this.ax * t + 2.0 * this.bx) * t + this.cx + this.normalX * this.waveVelocity(t);
    }

    double directionZ(double t) {
        return (3.0 * this.az * t + 2.0 * this.bz) * t + this.cz + this.normalZ * this.waveVelocity(t);
    }

    private double wave(double t) {
        if (this.waveAmplitude == 0.0) {
            return 0.0;
        }
        if (this.v3Hydrology) {
            return this.waveAmplitude * Math.sin(Math.PI * t) * this.oscillation(t);
        }
        double u = t * (1.0 - t);
        return 16.0 * this.waveAmplitude * u * u * this.oscillation(t);
    }

    private double waveVelocity(double t) {
        if (this.waveAmplitude == 0.0) {
            return 0.0;
        }
        if (this.v3Hydrology) {
            double s = Math.sin(Math.PI * t);
            double ds = Math.PI * Math.cos(Math.PI * t);
            return this.waveAmplitude * (ds * this.oscillation(t) + s * this.oscillationVelocity(t));
        }
        double u = t * (1.0 - t);
        return 16.0 * this.waveAmplitude * (2.0 * u * (1.0 - 2.0 * t) * this.oscillation(t) + u * u * this.oscillationVelocity(t));
    }

    private double waveAcceleration(double t) {
        if (this.waveAmplitude == 0.0) {
            return 0.0;
        }
        double angle = this.phase + this.beat * t;
        double secondAngle = this.phase * 0.67 + this.beat * t * 1.83;
        double acceleration = -this.beat * this.beat * (0.69 * Math.sin(angle) + this.overtone * 1.83 * 1.83 * Math.sin(secondAngle));
        if (this.v3Hydrology) {
            double s = Math.sin(Math.PI * t);
            double ds = Math.PI * Math.cos(Math.PI * t);
            double d2s = -Math.PI * Math.PI * s;
            return this.waveAmplitude * (d2s * this.oscillation(t) + 2.0 * ds * this.oscillationVelocity(t) + s * acceleration);
        }
        double u = t * (1.0 - t);
        double du = 1.0 - 2.0 * t;
        return 16.0
            * this.waveAmplitude
            * ((2.0 * du * du - 4.0 * u) * this.oscillation(t) + 4.0 * u * du * this.oscillationVelocity(t) + u * u * acceleration);
    }

    private double oscillation(double t) {
        return 0.69 * Math.sin(this.phase + this.beat * t) + this.overtone * Math.sin(this.phase * 0.67 + this.beat * t * 1.83);
    }

    private double oscillationVelocity(double t) {
        return this.beat * (0.69 * Math.cos(this.phase + this.beat * t) + 1.83 * this.overtone * Math.cos(this.phase * 0.67 + this.beat * t * 1.83));
    }

    double distanceSquared(double px, double pz, double t) {
        double dx = px - this.x(t);
        double dz = pz - this.z(t);
        return dx * dx + dz * dz;
    }
}
