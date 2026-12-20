package dev.stratafront.terrain;

public final class RiverMorphology {
    private static final int KNOTS = 7;
    private static final RiverMorphology.Type[] TYPES = RiverMorphology.Type.values();
    private final float[] shelves = new float[7];
    private final float[] bedEnergy = new float[7];
    private final float[] roughBank = new float[7];
    private final float[] drySide = new float[7];
    private final float[] braid = new float[7];
    private final float[] mouthMask = new float[7];
    private final RiverMorphology.Type[] label = new RiverMorphology.Type[7];
    private final long seed;
    private final double widthVariation;
    private final double bankVariation;
    private final double braidFrequency;
    private final double barSign;
    private final double barCenter;
    private final double barLength;
    private final double start;
    private final double reachLength;

    RiverMorphology(RiverReach r, Island island, TerrainSettings settings) {
        this.seed = r.morphologySeed();
        this.start = r.start();
        this.reachLength = r.approxLengthBlocks();
        this.widthVariation = Math.clamp(settings.option(WorldOption.RIVER_WIDTH_VARIATION), 0.0, 2.0);
        this.bankVariation = Math.clamp(settings.option(WorldOption.RIVER_BANK_IRREGULARITY), 0.0, 2.0);
        this.braidFrequency = Math.clamp(settings.option(WorldOption.RIVER_BRAIDING_FREQUENCY), 0.0, 2.0);
        this.barSign = TerrainNoise.signed(TerrainNoise.mix(this.seed + 83L)) < 0.0 ? -1.0 : 1.0;
        this.barCenter = 0.48 + 0.13 * TerrainNoise.signed(TerrainNoise.mix(this.seed + 79L));
        this.barLength = 0.22 + 0.042 * TerrainNoise.signed(TerrainNoise.mix(this.seed + 81L));
        double scale = settings.effectiveScale();
        boolean climateInWorld = settings.regionalIdentityEnabled() && scale != 2.0;
        double boundaryWarp = Math.min(settings.natural().boundaryWarp(), 4.0);
        double humidityScale = Math.clamp(settings.option(WorldOption.HUMIDITY_NOISE_SCALE), 0.02, 100.0);
        double regionalVar = settings.regionalIdentityEnabled() ? Math.clamp(settings.option(WorldOption.REGIONAL_CLIMATE_VARIATION), 0.0, 2.0) : 0.0;
        double[] w = new double[TYPES.length];

        for (int i = 0; i < 7; i++) {
            double t = TerrainNoise.lerp(this.start, 1.0, i / 6.0);
            double head = r.water(t);
            double half = r.width(t) * scale;
            double wx = island.originX + r.x(t);
            double wz = island.originZ + r.z(t);
            double a = Math.max(this.start, t - 0.075);
            double b = Math.min(1.0, t + 0.075);
            double dx = r.directionX(t);
            double dz = r.directionZ(t);
            double grade = (r.water(a) - r.water(b)) / Math.max(1.0, Math.hypot(dx, dz) * (b - a) * scale);
            double inv = 1.0 / Math.max(1.0E-8, Math.hypot(dx, dz));
            double nx = -dz * inv;
            double nz = dx * inv;
            double halfIsland = half / scale;
            double raw = island.height(wx, wz);
            double banks = (island.height(wx + nx * halfIsland, wz + nz * halfIsland) + island.height(wx - nx * halfIsland, wz - nz * halfIsland)) * 0.5;
            double hard = island.resistance(wx, (int)head, wz, scale);
            double worldBlockX = (wx - 6500.0) * scale;
            double worldBlockZ = (wz - 10400.0) * scale;
            double regX = climateInWorld ? worldBlockX * 0.5 + 6500.0 : wx;
            double regZ = climateInWorld ? worldBlockZ * 0.5 + 10400.0 : wz;
            double climX = regX + boundaryWarp * (230.0 * TerrainNoise.simplex(island.worldSeed + 513L, regX, regZ, 2600.0)
                + 62.0 * TerrainNoise.simplex(island.worldSeed + 514L, regX, regZ, 1090.0));
            double climZ = regZ + boundaryWarp * (196.0 * TerrainNoise.simplex(island.worldSeed + 515L, regX, regZ, 2260.0)
                + 56.0 * TerrainNoise.simplex(island.worldSeed + 516L, regX, regZ, 970.0));
            double humid = TerrainNoise.clamp(
                settings.humidity()
                    + 0.91 * TerrainNoise.noise(island.worldSeed + 505L, climX, climZ, 5600.0 * humidityScale)
                    + 0.21 * regionalVar * TerrainNoise.noise(island.worldSeed + 506L, climX, climZ, 1920.0 * humidityScale),
                -1.5, 1.5
            );
            double landscape = TerrainNoise.simplex(island.worldSeed + 85131L, regX, regZ, 5400.0);
            double relief = Math.max(0.0, banks - head);
            double strong = TerrainNoise.smoother(0.017, 0.08, grade);
            double plain = 1.0 - TerrainNoise.smoother(0.012, 0.036, grade);
            double foothill = TerrainNoise.smoother(0.006, 0.026, grade) * (1.0 - TerrainNoise.smoother(0.032, 0.086, grade));
            double coldHigh = TerrainNoise.smoother(87.0, 190.0, head) * (1.0 - TerrainNoise.smoother(13.0, 40.0, half));
            double rock = TerrainNoise.smoother(0.48, 0.78, hard) * (0.25 + 0.75 * TerrainNoise.smoother(7.0, 28.0, relief));
            double dry = (1.0 - TerrainNoise.smoother(-0.41, -0.09, humid)) * (1.0 - 0.76 * strong);
            double wooded = TerrainNoise.smoother(0.02, 0.38, humid) * TerrainNoise.smoother(-0.51, 0.18, landscape) * (1.0 - 0.64 * strong);
            double low = plain * TerrainNoise.smoother(7.0, 26.0, half) * (1.0 - TerrainNoise.smoother(10.0, 32.0, relief));
            double nearSea = (1.0 - TerrainNoise.smoother(63.15, 66.0, head))
                * (1.0 - TerrainNoise.smoother(-0.005, 0.028, island.inlandAt(wx, wz)));
            double mouth = r.delta != null
                ? Math.max(nearSea, TerrainNoise.smoother(0.55, 0.95, i / 6.0) * (1.0 - TerrainNoise.smoother(63.5, 68.0, head)))
                : nearSea;
            double mountain = strong * (0.42 + 0.58 * coldHigh) * (1.0 - 0.62 * mouth);
            double sheltered = 1.0 - TerrainNoise.smoother(8.0, 21.0, relief);
            double braided = plain
                * TerrainNoise.smoother(12.0, 39.0, half)
                * TerrainNoise.smoother(45.0, 180.0, r.flow)
                * sheltered
                * TerrainNoise.smoother(48.0, 180.0, this.reachLength)
                * (1.0 - mouth)
                * (1.0 - TerrainNoise.smoother(0.05, 0.35, r.tunnel(t)));
            double quiet = (0.28 + 0.54 * (1.0 - TerrainNoise.smoother(0.009, 0.029, grade))) * (1.0 - 0.63 * low) * (1.0 - 0.39 * wooded);
            w[0] = mountain;
            w[1] = foothill * 0.92;
            w[2] = low * 0.91;
            w[3] = braided * 0.99;
            w[4] = rock * 0.95;
            w[5] = dry * 0.96;
            w[6] = wooded * 0.96;
            w[7] = mouth;
            w[8] = quiet * 0.73;
            int best = 0;

            for (int j = 1; j < w.length; j++) {
                if (w[j] > w[best]) {
                    best = j;
                }
            }

            this.label[i] = TYPES[best];
            double divisor = 0.0;

            for (double x : w) {
                divisor += x;
            }

            this.shelves[i] = (float)((0.11 * w[0] + 0.61 * w[1] + 0.91 * w[2] + 0.83 * w[3] + 0.29 * w[4] + 0.72 * w[5] + 0.57 * w[6] + 0.46 * w[8]) / divisor);
            this.bedEnergy[i] = (float)(
                (0.88 * w[0] + 0.67 * w[1] + 0.47 * w[2] + 0.58 * w[3] + 0.83 * w[4] + 0.4 * w[5] + 0.47 * w[6] + 0.17 * w[8]) / divisor
            );
            this.roughBank[i] = (float)(
                (0.68 * w[0] + 0.76 * w[1] + 0.48 * w[2] + 0.55 * w[3] + 0.92 * w[4] + 0.58 * w[5] + 0.33 * w[6] + 0.14 * w[8]) / divisor
            );
            this.drySide[i] = (float)(dry * plain * (1.0 - mouth));
            this.braid[i] = (float)braided;
            this.mouthMask[i] = (float)mouth;
        }
    }

    private double normalized(double t) {
        return TerrainNoise.clamp((t - this.start) / Math.max(1.0E-9, 1.0 - this.start), 0.0, 1.0);
    }

    private static double at(float[] f, double u) {
        double q = u * 6.0;
        int i = Math.min(5, (int)q);
        return TerrainNoise.lerp(f[i], f[i + 1], q - i);
    }

    RiverMorphology.Type type(double t) {
        return this.label[(int)Math.round(this.normalized(t) * 6.0)];
    }

    double adapt(double t, double x, double z, double signedDistance, double bend, double halfWidth, double head, double raw, double cut, boolean wet) {
        double u = this.normalized(t);
        double envelope = TerrainNoise.smoother(0.02, 0.14, u) * (1.0 - TerrainNoise.smoother(0.85, 0.98, u));
        if (!(envelope <= 0.0) && !(halfWidth < 2.25) && !(head < 63.0) && !(raw - head > 30.0) && !(this.reachLength < 14.0) && !(cut < 0.0)) {
            double b = Math.abs(signedDistance);
            if (b > 1.82) {
                return cut;
            }

            double old = raw - cut;
            double h0 = head;
            double mouth = at(this.mouthMask, u);
            double mouthBlend = TerrainNoise.smoother(0.2, 0.8, mouth);
            double riverCut = cut;
            if (mouthBlend < 1.0) {
                double widthGate = TerrainNoise.smoother(3.0, 14.0, halfWidth);
                double wavelength = Math.clamp(halfWidth * 3.4, 22.0, 148.0);
                double grain = 0.58 * TerrainNoise.simplex(this.seed + 101L, x, z, wavelength)
                    + 0.28 * TerrainNoise.simplex(this.seed + 107L, x, z, wavelength * 0.43)
                    + 0.14 * TerrainNoise.simplex(this.seed + 111L, x, z, Math.max(7.5, wavelength * 0.18));
                double independent = TerrainNoise.simplex(this.seed + (signedDistance < 0.0 ? 113 : 127), x, z, wavelength * 1.25);
                double strength = at(this.shelves, u);
                double rock = at(this.roughBank, u);
                double energy = at(this.bedEnergy, u);
                double target = old;
                if (wet && old < h0) {
                    double bedNoise = grain + 0.37 * TerrainNoise.clamp(bend, -0.7, 0.7);
                    double core = 1.0 - TerrainNoise.smoother(0.39, 0.91, b);
                    double imprint = 1.65 * envelope * this.bankVariation * energy * core * bedNoise;
                    double minDepth = TerrainNoise.lerp(2.45, 1.55, TerrainNoise.smoother(0.22, 0.46, b));
                    if (imprint > 0.0) {
                        target += Math.min(imprint, Math.max(0.0, h0 - minDepth - target));
                    } else {
                        target += imprint;
                    }

                    double margin = TerrainNoise.smoother(0.54, 0.82, b) * (1.0 - TerrainNoise.smoother(0.88, 1.0, b));
                    double lobe = TerrainNoise.smoother(-0.28, 0.65, 0.64 * grain + 0.36 * independent + 0.48 * bend);
                    if (this.widthVariation > 0.0 && raw > h0 + 0.25 && b > 0.54 && margin > 0.0) {
                        double rawGate = TerrainNoise.smoother(h0 + 0.25, h0 + 2.5, raw);
                        double shallowGate = 1.0 - TerrainNoise.smoother(2.3, 4.9, h0 - old);
                        double retreat = TerrainNoise.clamp(
                            envelope * widthGate * rawGate * shallowGate * this.widthVariation * strength * margin * lobe * 1.95, 0.0, 0.98
                        );
                        target = TerrainNoise.lerp(target, Math.max(target, h0 + 1.05), retreat);
                    }

                    double eligible = at(this.braid, u);
                    double odds = this.braidFrequency * 0.79 * eligible;
                    double braidWeight = TerrainNoise.smoother(0.10, 0.55, odds) * TerrainNoise.smoother(10.0, 18.0, halfWidth);
                    double depthBelowHead = h0 - old;
                    if (braidWeight > 0.0 && raw > h0 + 0.35 && depthBelowHead > 0.95 && depthBelowHead < 4.75) {
                        double rawGate = TerrainNoise.smoother(h0 + 0.35, h0 + 2.1, raw);
                        double depthGate = TerrainNoise.smoother(0.95, 1.95, depthBelowHead)
                            * (1.0 - TerrainNoise.smoother(3.15, 4.75, depthBelowHead));
                        double bar = 0.0;
                        double uWarp = 0.045 * grain + 0.03 * independent;
                        double latWarp = 0.085 * grain + 0.055 * independent;
                        if (signedDistance * this.barSign > 0.0) {
                            double barDist = Math.abs(signedDistance * this.barSign - 0.57 + latWarp);
                            double along = 1.0 - TerrainNoise.smoother(0.06, this.barLength, Math.abs(u + uWarp - this.barCenter));
                            double across = 1.0 - TerrainNoise.smoother(0.045, 0.24, barDist);
                            // Taper sandbar ends into sinuous spindles instead of rounded rectangles.
                            double spindle = TerrainNoise.smoother(0.0, 1.0, along) * TerrainNoise.smoother(0.0, 1.0, across);
                            bar = Math.max(bar, spindle * braidWeight * TerrainNoise.smoother(0.18, 0.61, eligible));
                        } else {
                            // Wide braided reaches smoothly introduce a staggered secondary bar on the opposite half,
                            // keeping the central deep boat thread clear.
                            double secondWidthGate = TerrainNoise.smoother(16.0, 26.0, halfWidth);
                            if (secondWidthGate > 0.0) {
                                double secondCenter = this.barCenter < 0.5 ? this.barCenter + 0.26 : this.barCenter - 0.26;
                                double barDist2 = Math.abs(Math.abs(signedDistance) - 0.61 - latWarp * 0.85);
                                double along2 = 1.0 - TerrainNoise.smoother(0.05, this.barLength * 0.82, Math.abs(u - uWarp * 0.8 - secondCenter));
                                double across2 = 1.0 - TerrainNoise.smoother(0.045, 0.22, barDist2);
                                double spindle2 = TerrainNoise.smoother(0.0, 1.0, along2) * TerrainNoise.smoother(0.0, 1.0, across2);
                                bar = Math.max(bar, spindle2 * braidWeight * secondWidthGate * TerrainNoise.smoother(0.28, 0.68, eligible));
                            }
                        }
                        bar *= rawGate * depthGate;
                        if (bar > 0.0) {
                            target = TerrainNoise.lerp(target, Math.max(target, h0 + 1.45), bar);
                        }
                    }
                } else if (!wet && old >= h0 + 2.25 && b > 1.06) {
                    // Do not subtract bell-shaped notches/indents from dry banks: subtracting a bump centered
                    // at b~1.4 from a gentle bank slope creates parallel trenches that look cut off from water.
                    // Keep natural wet-channel/sandbar variation above untouched.
                }

                riverCut = target == old ? cut : Math.max(0.0, raw - Math.min(raw, TerrainNoise.clamp(target, old - 3.5, old + 4.25)));
            }
            double mouthCut = cut;
            if (mouthBlend > 0.0 && wet && !(old > h0 - 1.6) && !(halfWidth < 8.0) && !(b < 0.58) && !(b > 0.98) && !(this.bankVariation <= 0.0)) {
                double skirt = TerrainNoise.smoother(0.58, 0.73, b) * (1.0 - TerrainNoise.smoother(0.88, 0.98, b));
                double grain = 0.7 * TerrainNoise.simplex(this.seed + (signedDistance < 0.0 ? 169 : 173), x, z, 58.0)
                    + 0.3 * TerrainNoise.simplex(this.seed + 175L, x, z, 24.0);
                double d = 2.2 * grain * skirt * envelope * this.bankVariation;
                double target = Math.min(h0 - 1.5, old + d);
                mouthCut = Math.max(0.0, raw - Math.min(raw, target));
            }
            return TerrainNoise.lerp(riverCut, mouthCut, mouthBlend);
        } else {
            return cut;
        }
    }

    public enum Type {
        MOUNTAIN,
        FOOTHILL,
        LOWLAND,
        BRAIDED,
        ROCK,
        DRY,
        WOODED,
        MOUTH,
        QUIET;
    }
}
