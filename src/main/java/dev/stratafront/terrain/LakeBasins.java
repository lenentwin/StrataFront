package dev.stratafront.terrain;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.BiFunction;

final class LakeBasins {
    private static final int CANDIDATE_SPACING = 1152;
    private static final int INDEX_SPACING = 1024;
    private final int indexSide;
    private final int stride;
    private final int span;
    private static final double TAU = Math.PI * 2;
    private static final LakeBasins.Sample DRY = new LakeBasins.Sample(0.0, Integer.MIN_VALUE, 0.0, 0.0, 0.0, false, 0.0);
    private final long seed;
    private final double density;
    private final double radius;
    private final double bays;
    private final double islandFrequency;
    private final double elongation;
    private final double shelf;
    private final double bottomRelief;
    private final double depth;
    private final double scale;
    private final double searchReach;
    private static final LakeBasins.LakeIndex EMPTY = new LakeBasins.LakeIndex(List.of(), List.of());

    LakeBasins(long seed, TerrainSettings settings) {
        this.seed = seed;
        this.stride = settings.islandProfile() == 0 ? 1 : 2;
        this.span = this.stride * 15360;
        this.indexSide = this.span / 1024;
        this.bays = TerrainNoise.clamp(settings.option(WorldOption.LAKE_BAYS), 0.0, 2.0);
        this.islandFrequency = TerrainNoise.clamp(settings.option(WorldOption.LAKE_ISLANDS), 0.0, 3.0);
        this.elongation = TerrainNoise.clamp(settings.option(WorldOption.LAKE_SHAPE), 0.0, 4.0);
        this.shelf = TerrainNoise.clamp(settings.option(WorldOption.LAKE_SHELF), 0.0, 4.0);
        this.bottomRelief = TerrainNoise.clamp(settings.option(WorldOption.LAKE_BOTTOM_RELIEF), 0.0, 4.0);
        this.density = settings.landscape().lakeDensity();
        this.depth = Math.min(settings.landscape().lakeDepth(), 1792.0);
        this.scale = settings.effectiveScale();
        this.radius = settings.landscape().lakeRadius() / this.scale;
        this.searchReach = Math.max(12.0, this.radius * 1.53) * (1.83 + 0.47 * this.bays) + 96.0 / this.scale;
    }

    LakeBasins.Sample sample(
        double x, double z, double surface, Island island, LakeBasins.LakeIndex own, BiFunction<Integer, Integer, LakeBasins.LakeIndex> neighbor
    ) {
        if (own == EMPTY) {
            return DRY;
        }

        int i = this.bucket(x - island.originX);
        int j = this.bucket(z - island.originZ);
        LakeBasins.Sample best = sample(own.buckets().get(j * this.indexSide + i), x, z, surface, DRY);
        int homeX = Math.floorDiv(island.cellX, this.stride);
        int homeZ = Math.floorDiv(island.cellZ, this.stride);
        int west = Math.max(homeX - 1, (int)Math.floor((x - this.searchReach) / this.span));
        int east = Math.min(homeX + 1, (int)Math.floor((x + this.searchReach) / this.span));
        int north = Math.max(homeZ - 1, (int)Math.floor((z - this.searchReach) / this.span));
        int south = Math.min(homeZ + 1, (int)Math.floor((z + this.searchReach) / this.span));

        for (int cz = north; cz <= south; cz++) {
            for (int cx = west; cx <= east; cx++) {
                if (cx != homeX || cz != homeZ) {
                    best = sample(neighbor.apply(cx * this.stride, cz * this.stride).basins(), x, z, surface, best);
                }
            }
        }

        return best;
    }

    private static LakeBasins.Sample sample(List<LakeBasins.Basin> basins, double x, double z, double surface, LakeBasins.Sample best) {
        for (LakeBasins.Basin basin : basins) {
            LakeBasins.Sample candidate = basin.sample(x, z, surface);
            if (candidate.influence() > best.influence()
                || candidate.influence() == best.influence() && candidate.influence() > 0.0 && candidate.waterLevel() < best.waterLevel()) {
                best = candidate;
            }
        }

        return best;
    }

    List<LakeBasins.Basin> survey(Island island) {
        if (!(this.density <= 0.0) && !(this.radius <= 0.0) && !(this.depth <= 0.0)) {
            List<LakeBasins.Basin> basins = new ArrayList<>();
            boolean large = this.radius * this.scale >= 400.0;
            List<LakeBasins.Candidate> largeBasins = new ArrayList<>();
            double chance = 1.0 - Math.exp(-this.density * 0.44);
            int cells = this.span / 1152;

            for (int j = 0; j < cells; j++) {
                for (int i = 0; i < cells; i++) {
                    long location = TerrainNoise.hash(this.seed ^ island.seed ^ 3565256386944055505L, i, j);
                    if (!(TerrainNoise.unit(TerrainNoise.mix(location + 7L)) >= chance)) {
                        LakeBasins.Basin basin = null;
                        double bestWetSpan = 0.0;

                        for (int attempt = 0; attempt < 3; attempt++) {
                            LakeBasins.Basin choice = this.candidate(island, i, j, TerrainNoise.mix(location + 17L + attempt * 19L));
                            if (choice != null) {
                                if (!large) {
                                    basin = choice;
                                    break;
                                }

                                double span = wetSpan(island, choice);
                                if (span > bestWetSpan) {
                                    basin = choice;
                                    bestWetSpan = span;
                                }
                            }
                        }

                        if (basin != null && large) {
                            largeBasins.add(new LakeBasins.Candidate(basin, bestWetSpan));
                        } else if (basin != null && isSeparated(basin, basins)) {
                            basins.add(basin);
                        }
                    }
                }
            }

            largeBasins.sort(Comparator.comparingDouble(LakeBasins.Candidate::wetSpan).reversed());

            for (LakeBasins.Candidate candidate : largeBasins) {
                if (isSeparated(candidate.basin(), basins)) {
                    basins.add(candidate.basin());
                }
            }

            return basins;
        } else {
            return List.of();
        }
    }

    private static double wetSpan(Island island, LakeBasins.Basin basin) {
        LakeBasins.Shape shape = basin.shape();
        double longest = 0.0;

        for (int direction = 0; direction < 6; direction++) {
            double angle = direction * Math.PI / 6.0;
            double stepU = Math.cos(angle) * shape.major() / 12.0;
            double stepV = Math.sin(angle) * shape.minor() / 12.0;
            double step = Math.hypot(stepU, stepV);
            int continuous = 0;

            for (int i = -16; i <= 16; i++) {
                double x = shape.x() + i * (stepU * shape.cos() - stepV * shape.sin());
                double z = shape.z() + i * (stepU * shape.sin() + stepV * shape.cos());
                LakeBasins.Sample sample = basin.sample(x, z, island.height(x, z));
                continuous = sample.interior() && sample.bed() < basin.water() - 0.5 ? continuous + 1 : 0;
                longest = Math.max(longest, continuous * step);
            }
        }

        return longest;
    }

    LakeBasins.LakeIndex index(Island island, List<LakeBasins.Basin> basins) {
        if (!(this.density <= 0.0) && !(this.radius <= 0.0) && !(this.depth <= 0.0)) {
            List<List<LakeBasins.Basin>> buckets = new ArrayList<>(this.indexSide * this.indexSide);

            for (int i = 0; i < this.indexSide * this.indexSide; i++) {
                buckets.add(new ArrayList<>());
            }

            for (LakeBasins.Basin basin : basins) {
                double reach = basin.shape().reach();
                int west = this.bucket(basin.shape().x() - reach - island.originX);
                int east = this.bucket(basin.shape().x() + reach - island.originX);
                int north = this.bucket(basin.shape().z() - reach - island.originZ);
                int south = this.bucket(basin.shape().z() + reach - island.originZ);

                for (int j = north; j <= south; j++) {
                    for (int i = west; i <= east; i++) {
                        buckets.get(j * this.indexSide + i).add(basin);
                    }
                }
            }

            return new LakeBasins.LakeIndex(buckets.stream().map(List::copyOf).toList(), List.copyOf(basins));
        } else {
            return EMPTY;
        }
    }

    private LakeBasins.Basin candidate(Island island, int i, int j, long location) {
        double x = island.originX + 1152.0 * (i + 0.5 + 0.34 * TerrainNoise.signed(TerrainNoise.mix(location + 19L)));
        double z = island.originZ + 1152.0 * (j + 0.5 + 0.34 * TerrainNoise.signed(TerrainNoise.mix(location + 23L)));
        double ground = island.height(x, z);
        if (ground < 65.0) {
            return null;
        }

        double highland = TerrainNoise.smooth(175.0, 575.0, ground);
        double size = TerrainNoise.lerp(0.52, 1.53, Math.pow(TerrainNoise.unit(TerrainNoise.mix(location + 29L)), 1.35));
        double major = Math.max(12.0, this.radius * size * TerrainNoise.lerp(1.0, 0.72, highland));
        double minor = major * Math.max(0.22, Math.pow(TerrainNoise.lerp(0.48, 0.91, TerrainNoise.unit(TerrainNoise.mix(location + 31L))), this.elongation));
        double rotation = TerrainNoise.unit(TerrainNoise.mix(location + 37L)) * (Math.PI * 2);
        double lobePhase = TerrainNoise.unit(TerrainNoise.mix(location + 41L)) * (Math.PI * 2);
        double beachPhase = TerrainNoise.unit(TerrainNoise.mix(location + 43L)) * (Math.PI * 2);
        LakeBasins.Shape shape = new LakeBasins.Shape(x, z, major, minor, Math.cos(rotation), Math.sin(rotation), lobePhase, beachPhase, location, this.bays);
        return this.surveyBasin(island, shape, ground, highland);
    }

    boolean enabled() {
        return this.density > 0.0 && this.radius > 0.0 && this.depth > 0.0;
    }

    LakeBasins.Basin headwaterLake(Island island, double headX, double headZ, double dirX, double dirZ, double riverWidth, double headGround, double headWater) {
        if (this.enabled() && !(headGround < 66.0)) {
            long location = TerrainNoise.hash(this.seed ^ island.seed ^ 346312047150L, (int)Math.floor(headX * 0.25), (int)Math.floor(headZ * 0.25));
            double dirLen = Math.max(1.0E-6, Math.hypot(dirX, dirZ));
            double ux = dirX / dirLen;
            double uz = dirZ / dirLen;
            double highland = TerrainNoise.smooth(175.0, 575.0, headGround);
            double baseMajor = Math.clamp(Math.max(20.0 / this.scale, riverWidth * 1.95 + 10.0 / this.scale), 18.0 / this.scale, 31.0 / this.scale);
            double major = baseMajor
                * TerrainNoise.lerp(0.88, 1.14, TerrainNoise.unit(TerrainNoise.mix(location + 29L)))
                * TerrainNoise.lerp(1.0, 0.84, highland);
            double aspect = Math.max(0.58, TerrainNoise.lerp(0.66, 0.9, TerrainNoise.unit(TerrainNoise.mix(location + 31L))));
            double minor = major * aspect;
            double baseAngle = Math.atan2(uz, ux) + TerrainNoise.signed(TerrainNoise.mix(location + 37L)) * 0.55;
            double lobePhase = TerrainNoise.unit(TerrainNoise.mix(location + 41L)) * (Math.PI * 2);
            double beachPhase = TerrainNoise.unit(TerrainNoise.mix(location + 43L)) * (Math.PI * 2);

            for (double shrink : new double[]{1.0, 0.78, 0.6}) {
                double m = Math.max(14.0 / this.scale, major * shrink);
                double n = Math.max(11.0 / this.scale, minor * shrink);
                double cx = headX - ux * m * 0.14;
                double cz = headZ - uz * m * 0.14;
                double ground = island.height(cx, cz);
                if (!(ground < 65.0)) {
                    LakeBasins.Shape shape = new LakeBasins.Shape(
                        cx, cz, m, n, Math.cos(baseAngle), Math.sin(baseAngle), lobePhase, beachPhase, location, this.bays * 0.75
                    );
                    LakeBasins.Basin candidate = this.surveyBasin(island, shape, ground, TerrainNoise.smooth(175.0, 575.0, ground));
                    int safeWater = Math.min(candidate.water(), (int)Math.floor(headWater + 1.0E-8));
                    if (safeWater > 63) {
                        candidate = candidate.atWater(safeWater);
                        if (!(headGround - safeWater > candidate.excavationLimit() * 0.95) && shape.radiusAt(headX, headZ) <= 0.92) {
                            return candidate;
                        }
                    }
                }
            }

            return null;
        } else {
            return null;
        }
    }

    LakeBasins.Basin shiftToRiver(Island island, LakeBasins.Basin basin, double x, double z) {
        LakeBasins.Shape shape = basin.shape();
        double distance = shape.radiusAt(x, z);
        if (distance <= 1.0) {
            return basin;
        }

        double shift = 1.0 - 0.9 / distance;
        double movedX = TerrainNoise.lerp(shape.x(), x, shift);
        double movedZ = TerrainNoise.lerp(shape.z(), z, shift);
        double ground = island.height(movedX, movedZ);
        return ground < 65.0
            ? basin
            : this.surveyBasin(
                island,
                new LakeBasins.Shape(
                    movedX, movedZ, shape.major(), shape.minor(), shape.cos(), shape.sin(), shape.lobePhase(), shape.beachPhase(), shape.grain(), this.bays
                ),
                ground,
                TerrainNoise.smooth(175.0, 575.0, ground)
            );
    }

    private LakeBasins.Basin surveyBasin(Island island, LakeBasins.Shape shape, double ground, double highland) {
        int count = Math.clamp((int)Math.ceil(shape.major() * (Math.PI * 2) / 9.0), 48, 720);
        double spill = Double.POSITIVE_INFINITY;

        for (int i = 0; i < count; i++) {
            double theta = (i + 0.5) * (Math.PI * 2) / count;
            double cosT = Math.cos(theta);
            double sinT = Math.sin(theta);
            double lobes = shape.lobes(theta);

            for (int band = 0; band < 3; band++) {
                double radius = band == 0 ? lobes * 0.96 : (band == 1 ? lobes + 0.085 : lobes * 1.1);
                double u = cosT * shape.major() * radius;
                double v = sinT * shape.minor() * radius;
                spill = Math.min(spill, island.height(shape.x() + u * shape.cos() - v * shape.sin(), shape.z() + u * shape.sin() + v * shape.cos()));
                if (spill < 65.0) {
                    break;
                }
            }

            if (spill < 65.0) {
                break;
            }
        }

        int water = Math.max(63, (int)Math.floor(Math.min(ground + 0.5, spill - 1.0)));
        double thickness = Math.min(
            96.0, this.depth * TerrainNoise.lerp(0.6, 1.2, TerrainNoise.unit(TerrainNoise.mix(shape.grain() + 47L))) * TerrainNoise.lerp(0.86, 1.25, highland)
        );
        return new LakeBasins.Basin(shape, water, thickness, colonies(shape, this.scale), this.islandFrequency, this.shelf, this.bottomRelief, this.scale);
    }

    private static LakeBasins.Colony[] colonies(LakeBasins.Shape shape, double scale) {
        double radius = shape.major() * scale;
        int count = radius >= 185.0 ? 3 : (radius >= 78.0 ? 2 : 1);
        LakeBasins.Colony[] result = new LakeBasins.Colony[count];
        double rotation = TerrainNoise.unit(TerrainNoise.mix(shape.grain() + 103L)) * (Math.PI * 2);

        for (int i = 0; i < count; i++) {
            double direction = rotation + (i + 0.17 * TerrainNoise.signed(TerrainNoise.mix(shape.grain() + 113L + i))) * (Math.PI * 2) / count;
            double width = TerrainNoise.lerp(4.0, 12.0, TerrainNoise.unit(TerrainNoise.mix(shape.grain() + 127L + i)));
            double localRadius = Math.hypot(shape.major() * Math.sin(direction), shape.minor() * Math.cos(direction)) * scale;
            double halfAngle = TerrainNoise.clamp(width / Math.max(12.0, localRadius), 0.001, 0.27);
            result[i] = new LakeBasins.Colony(Math.cos(direction), Math.sin(direction), Math.cos(halfAngle), Math.cos(halfAngle * 0.3));
        }

        return result;
    }

    static boolean isSeparated(LakeBasins.Basin candidate, List<LakeBasins.Basin> basins) {
        for (LakeBasins.Basin basin : basins) {
            double dx = candidate.shape().x() - basin.shape().x();
            double dz = candidate.shape().z() - basin.shape().z();
            double separation = candidate.shape().reach() + basin.shape().reach() + 16.0;
            if (dx * dx + dz * dz < separation * separation) {
                return false;
            }
        }

        return true;
    }

    private int bucket(double offset) {
        return Math.clamp((int)Math.floor(offset / 1024.0), 0, this.indexSide - 1);
    }

    record Basin(
        LakeBasins.Shape shape, int water, double depth, LakeBasins.Colony[] colonies, double islands, double shelfWidth, double bottomRelief, double scale
    ) {
        LakeBasins.Basin atWater(int level) {
            return new LakeBasins.Basin(this.shape, level, this.depth, this.colonies, this.islands, this.shelfWidth, this.bottomRelief, this.scale);
        }

        double excavationLimit() {
            return Math.min(120.0, Math.max(13.0, this.depth * 1.65 + 6.0));
        }

        LakeBasins.Sample sample(double x, double z, double surface) {
            double dx = x - this.shape.x();
            double dz = z - this.shape.z();
            double reach = this.shape.reach();
            if (!(Math.abs(dx) >= reach) && !(Math.abs(dz) >= reach)) {
                double u = (dx * this.shape.cos() + dz * this.shape.sin()) / this.shape.major();
                double v = (dz * this.shape.cos() - dx * this.shape.sin()) / this.shape.minor();
                double angle = Math.atan2(v, u);
                double distance = this.shape.radiusAt(x, z);
                double meters = Math.max(1.0, (distance < 1.0E-8 ? this.shape.minor() : Math.hypot(dx, dz) / distance) * this.scale);
                double steepSide = TerrainNoise.smooth(-0.58, 0.81, Math.cos(angle + this.shape.beachPhase()));
                double shelf = TerrainNoise.clamp(TerrainNoise.lerp(0.59, 0.82, steepSide) + (1.0 - this.shelfWidth) * 0.12, 0.3, 0.94);
                double undulation = TerrainNoise.noise(this.shape.grain() + 67L, x, z, Math.max(18.0, this.shape.major() * 0.23));
                double depthVariation = undulation * Math.min(3.2 * this.bottomRelief, this.depth * Math.min(0.68, 0.23 * this.bottomRelief));
                double trench = Math.min(this.depth * 1.25 + 2.0, Math.min(meters * 0.28, 1.4 + this.depth + depthVariation));
                double inland = Math.max(0.0, 1.0 - distance) * meters;
                double bowl = TerrainNoise.smoother(0.0, Math.max(2.0, (1.0 - shelf * 0.4) * meters), inland);
                double shelfCut = 0.0;
                if (meters > 40.0 && inland > 0.0 && bowl < 1.0) {
                    double broad = TerrainNoise.smoother(40.0, 160.0, meters);
                    double inset = 0.0;
                    if (inland < 20.0) {
                        double ripple = 0.72 * TerrainNoise.simplex(this.shape.grain() + 89L, x * this.scale, z * this.scale, 74.0)
                            + 0.28 * TerrainNoise.simplex(this.shape.grain() + 97L, x * this.scale, z * this.scale, 23.0);
                        inset = broad * (4.0 + 4.0 * TerrainNoise.clamp(ripple, -1.0, 1.0));
                    }

                    shelfCut = broad * Math.min(1.7, trench * 0.7) * TerrainNoise.smooth(0.0, 10.0, inland - inset);
                }

                double target = this.water + 0.25 - TerrainNoise.lerp(shelfCut, trench + 0.25, bowl);
                if (this.shape.major() >= 95.0 && TerrainNoise.unit(TerrainNoise.mix(this.shape.grain() + 71L)) < 0.64 * this.islands && distance < 0.78) {
                    target = Math.max(target, this.islet(u, v, undulation, TerrainNoise.mix(this.shape.grain() + 73L), 1));
                    if (this.shape.major() >= 158.0 && TerrainNoise.unit(TerrainNoise.mix(this.shape.grain() + 79L)) < 0.62 * this.islands) {
                        target = Math.max(target, this.islet(u, v, undulation, TerrainNoise.mix(this.shape.grain() + 83L), -1));
                    }
                }

                double bank = Math.max(0.0, distance - 1.0);
                double run = TerrainNoise.lerp(0.48, 0.31, steepSide);
                double influence = 1.0 - TerrainNoise.smoother(0.0, run, bank);
                if (influence <= 0.0) {
                    return LakeBasins.DRY;
                }

                target += bank * meters * TerrainNoise.lerp(0.2, 0.42, steepSide);
                double limit = Math.min(this.excavationLimit(), 5.0 + meters * 0.25);
                double broadBowl = TerrainNoise.smoother(140.0, 400.0, meters) * bowl;
                limit += Math.min(120.0 - limit, this.depth * 1.15 * broadBowl);
                double bed = surface - influence * TerrainNoise.clamp(surface - target, 0.0, limit);
                double shoreline = influence * (1.0 - TerrainNoise.smooth(1.1, 4.1, Math.abs(this.water - bed)));
                double flora = 0.0;
                if (distance > 0.72 && distance < 1.0 && shoreline > 0.16 && this.water - bed < 3.0) {
                    double inverseLength = 1.0 / Math.hypot(u, v);

                    for (LakeBasins.Colony colony : this.colonies) {
                        flora = Math.max(flora, TerrainNoise.smooth(colony.edge(), colony.center(), (u * colony.x() + v * colony.z()) * inverseLength));
                    }
                }

                return new LakeBasins.Sample(influence, this.water, bed, shoreline, flora, distance <= 1.0, TerrainNoise.smoother(0.0, 0.2, 1.0 - distance));
            } else {
                return LakeBasins.DRY;
            }
        }

        private double islet(double u, double v, double undulation, long grain, int side) {
            double centerU = side * TerrainNoise.lerp(0.17, 0.42, TerrainNoise.unit(TerrainNoise.mix(grain + 11L)));
            double centerV = TerrainNoise.signed(TerrainNoise.mix(grain + 13L)) * 0.2;
            double size = TerrainNoise.lerp(0.075, 0.18, TerrainNoise.unit(TerrainNoise.mix(grain + 17L)));
            double localU = (u - centerU) / (size * (1.0 + 0.18 * undulation));
            double localV = (v - centerV) / (size * (1.1 - 0.16 * undulation));
            double distance = Math.sqrt(localU * localU + localV * localV);
            double height = TerrainNoise.lerp(2.4, 5.2, TerrainNoise.unit(TerrainNoise.mix(grain + 19L)));
            return TerrainNoise.lerp(this.water - this.depth - 5.0, this.water + height, 1.0 - TerrainNoise.smooth(0.19, 1.16, distance));
        }
    }

    private record Candidate(LakeBasins.Basin basin, double wetSpan) {
    }

    private record Colony(double x, double z, double edge, double center) {
    }

    record LakeIndex(List<List<LakeBasins.Basin>> buckets, List<LakeBasins.Basin> basins) {
        List<LakeBasins.Basin> candidates(Island island, double x, double z) {
            if (!this.basins.isEmpty() && island.catchmentSize() > 15360) {
                int side = island.catchmentSize() / 1024;
                if (this.buckets.size() == side * side && Double.isFinite(x) && Double.isFinite(z)) {
                    int i = Math.clamp((int)Math.floor((x - island.originX) / 1024.0), 0, side - 1);
                    int j = Math.clamp((int)Math.floor((z - island.originZ) / 1024.0), 0, side - 1);
                    return this.buckets.get(j * side + i);
                } else {
                    return this.basins;
                }
            } else {
                return this.basins;
            }
        }
    }

    record Sample(double influence, int waterLevel, double bed, double shoreline, double flora, boolean interior, double interiorBlend) {
    }

    record Shape(double x, double z, double major, double minor, double cos, double sin, double lobePhase, double beachPhase, long grain, double bays) {
        double lobes(double angle) {
            return 1.0
                + this.bays
                    * (
                        0.16 * Math.cos(angle * 3.0 + this.lobePhase)
                            + 0.11 * Math.sin(angle * 5.0 + this.beachPhase)
                            + 0.045 * Math.cos(angle * 8.0 + this.lobePhase * 0.5)
                    );
        }

        double reach() {
            return this.major * (1.56 + 0.47 * this.bays);
        }

        double radiusAt(double wx, double wz) {
            double dx = wx - this.x;
            double dz = wz - this.z;
            double u = (dx * this.cos + dz * this.sin) / this.major;
            double v = (dz * this.cos - dx * this.sin) / this.minor;
            double detail = 0.075 * TerrainNoise.noise(this.grain + 61L, wx, wz, Math.max(14.0, this.major * 0.35));
            return Math.hypot(u, v) / (this.lobes(Math.atan2(v, u)) + detail);
        }
    }
}
