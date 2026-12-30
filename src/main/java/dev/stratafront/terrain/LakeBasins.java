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
    private final double temperature;
    private final double humidity;
    private final boolean v3Hierarchy;
    private static final LakeBasins.LakeIndex EMPTY = new LakeBasins.LakeIndex(List.of(), List.of());

    static LakeBasins.Sample drySample() {
        return DRY;
    }

    static LakeBasins.LakeIndex emptyIndex() {
        return EMPTY;
    }

    LakeBasins(long seed, TerrainSettings settings) {
        this.seed = seed;
        this.temperature = TerrainNoise.clamp(settings.temperature(), -1.5, 1.5);
        this.humidity = TerrainNoise.clamp(settings.humidity(), -1.5, 1.5);
        this.v3Hierarchy = settings.isV3OrLater();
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
        if (this.v3Hierarchy) {
            double userScale = TerrainNoise.clamp(this.radius * this.scale / 1500.0, 0.25, 2.2);
            double minAspect = Math.max(0.28, Math.pow(0.46, this.elongation));
            double maxMajor = Math.min(this.span * 0.20, Math.max(this.radius * 1.53, (3000.0 * userScale / this.scale) / Math.sqrt(minAspect)));
            this.searchReach = Math.min(this.span * 0.75, maxMajor * (2.15 + 0.62 * this.bays) + 96.0 / this.scale);
        } else {
            this.searchReach = Math.max(12.0, this.radius * 1.53) * (1.83 + 0.47 * this.bays) + 96.0 / this.scale;
        }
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
            if (this.v3Hierarchy) {
                return this.surveyV3Hierarchy(island);
            }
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

    /**
     * v3+ tiered lake hierarchy: places major (800-3000 blk), regional (400-800 blk), and
     * small networked (200-400 blk) watershed lakes naturally where terrain depressions permit,
     * with deterministic stable IDs and simplified water-balance metadata.
     */
    private List<LakeBasins.Basin> surveyV3Hierarchy(Island island) {
        List<LakeBasins.Candidate> candidates = new ArrayList<>();
        double userRadiusScale = TerrainNoise.clamp((this.radius * this.scale) / 1500.0, 0.25, 2.2);
        double maxSpanRatio = island.catchmentSize() * 0.20;
        double spacing = 1408.0;
        int grid = Math.max(4, (int)Math.floor(this.span / spacing));
        double baseChance = 1.0 - Math.exp(-this.density * 0.62);

        for (int j = 0; j < grid; j++) {
            for (int i = 0; i < grid; i++) {
                long loc = TerrainNoise.hash(this.seed ^ island.worldSeed ^ 0x61C8864680B583EBL,
                    island.cellX * 1024 + i, island.cellZ * 1024 + j);
                double roll = TerrainNoise.unit(TerrainNoise.mix(loc + 7L));
                if (roll >= baseChance) {
                    continue;
                }
                double tierRoll = TerrainNoise.unit(TerrainNoise.mix(loc + 13L));
                LakeBasins.Tier tier;
                double minBlocks;
                double maxBlocks;
                if (tierRoll < 0.20) {
                    tier = LakeBasins.Tier.MAJOR;
                    minBlocks = 800.0 * userRadiusScale;
                    maxBlocks = Math.min(3000.0 * userRadiusScale, maxSpanRatio * this.scale);
                } else if (tierRoll < 0.52) {
                    tier = LakeBasins.Tier.REGIONAL;
                    minBlocks = 400.0 * userRadiusScale;
                    maxBlocks = 800.0 * userRadiusScale;
                } else {
                    tier = LakeBasins.Tier.NETWORK;
                    minBlocks = Math.max(200.0, 200.0 * Math.min(1.0, userRadiusScale));
                    maxBlocks = Math.max(minBlocks + 20.0, 400.0 * userRadiusScale);
                }
                if (maxBlocks <= minBlocks) {
                    maxBlocks = minBlocks + 20.0;
                }

                LakeBasins.Basin best = null;
                double bestWetSpan = 0.0;
                for (int attempt = 0; attempt < 3; attempt++) {
                    long tryLoc = TerrainNoise.mix(loc + 19L + attempt * 29L);
                    double lx = spacing * (i + 0.5 + 0.36 * TerrainNoise.signed(TerrainNoise.mix(tryLoc + 3L)));
                    double lz = spacing * (j + 0.5 + 0.36 * TerrainNoise.signed(TerrainNoise.mix(tryLoc + 5L)));
                    if (lx < 400.0 || lx > island.catchmentSize() - 400.0 || lz < 400.0 || lz > island.catchmentSize() - 400.0) {
                        continue;
                    }
                    double wx = island.originX + lx;
                    double wz = island.originZ + lz;
                    double ground = island.height(wx, wz);
                    if (ground < 64.5 || island.inlandAt(wx, wz) < 0.015) {
                        continue;
                    }
                    double highland = TerrainNoise.smooth(175.0, 575.0, ground);
                    if (tier == LakeBasins.Tier.MAJOR && highland > 0.65) {
                        tier = LakeBasins.Tier.REGIONAL;
                        minBlocks = 400.0 * userRadiusScale;
                        maxBlocks = 800.0 * userRadiusScale;
                    }
                    double targetBlocks = TerrainNoise.lerp(minBlocks, maxBlocks, TerrainNoise.unit(TerrainNoise.mix(tryLoc + 11L)));
                    double aspect = Math.max(0.28, Math.pow(TerrainNoise.lerp(0.46, 0.90, TerrainNoise.unit(TerrainNoise.mix(tryLoc + 17L))), this.elongation));
                    double eqSample = targetBlocks / this.scale;
                    double major = Math.min(maxSpanRatio, Math.max(12.0, eqSample / Math.sqrt(aspect)));
                    double minor = major * aspect;
                    // Avoid placing huge flat lake discs directly slamming into steep mountain walls
                    // (which otherwise slices the lake into a straight chord against a cliff face).
                    double wallCheckR = Math.min(major * 0.95, 360.0);
                    double maxPerimeterRise = 0.0;
                    for (int dir = 0; dir < 8; dir++) {
                        double a = dir * (Math.PI * 0.25);
                        double ph = island.height(wx + Math.cos(a) * wallCheckR, wz + Math.sin(a) * wallCheckR);
                        if (ph - ground > maxPerimeterRise) {
                            maxPerimeterRise = ph - ground;
                        }
                    }
                    if (maxPerimeterRise > 64.0) {
                        continue;
                    }
                    double rot = TerrainNoise.unit(TerrainNoise.mix(tryLoc + 23L)) * TAU;
                    double lobePhase = TerrainNoise.unit(TerrainNoise.mix(tryLoc + 31L)) * TAU;
                    double beachPhase = TerrainNoise.unit(TerrainNoise.mix(tryLoc + 37L)) * TAU;
                    LakeBasins.Shape shape = new LakeBasins.Shape(
                        wx, wz, major, minor, Math.cos(rot), Math.sin(rot), lobePhase, beachPhase, tryLoc, this.bays, this.v3Hierarchy
                    );
                    LakeBasins.Basin basin = this.surveyBasin(island, shape, ground, highland).withMetadata(tryLoc, tier, null);
                    // Compute initial climate-driven water balance (catchment inflow added later by Drainage).
                    double areaBlocks = Math.PI * (major * this.scale) * (minor * this.scale);
                    double localHumidity = TerrainNoise.clamp(
                        this.humidity + 0.7 * TerrainNoise.noise(island.worldSeed + 505L, wx, wz, 5600.0), -1.5, 1.5
                    );
                    double localTemp = TerrainNoise.clamp(
                        this.temperature + 0.6 * TerrainNoise.noise(island.worldSeed + 501L, wx, wz, 5600.0), -1.5, 1.5
                    );
                    double precipQ = areaBlocks * 1.2e-5 * TerrainNoise.clamp(1.0 + 0.65 * localHumidity, 0.12, 2.2);
                    double snowmeltQ = areaBlocks * 0.6e-5 * highland * TerrainNoise.smooth(0.1, -0.5, localTemp);
                    double gwQ = 1.5 + 4.0 * TerrainNoise.smooth(100.0, 280.0, ground);
                    double evapQ = areaBlocks * 1.0e-5 * TerrainNoise.clamp(0.85 + 0.9 * localTemp - 0.35 * localHumidity, 0.15, 2.4);
                    double infilQ = areaBlocks * 0.25e-5 * TerrainNoise.clamp(island.resistance(wx, basin.water(), wz, this.scale), 0.2, 1.5);
                    double netQ = precipQ + snowmeltQ + gwQ - evapQ - infilQ;
                    boolean endorheic = netQ <= 0.0;
                    LakeBasins.Balance bal = new LakeBasins.Balance(
                        areaBlocks * 2.5, precipQ, snowmeltQ, gwQ, 0.0, evapQ, infilQ, Math.max(0.0, netQ), endorheic
                    );
                    basin = basin.withMetadata(tryLoc, tier, bal);
                    double span = wetSpan(island, basin);
                    double minRequired = tier == LakeBasins.Tier.NETWORK ? 60.0 : (tier == LakeBasins.Tier.REGIONAL ? 140.0 : 280.0);
                    if (span >= minRequired && span > bestWetSpan) {
                        best = basin;
                        bestWetSpan = span;
                    }
                }
                if (best != null) {
                    candidates.add(new LakeBasins.Candidate(best, bestWetSpan));
                }
            }
        }

        candidates.sort(Comparator.comparingDouble(LakeBasins.Candidate::wetSpan).reversed());
        List<LakeBasins.Basin> accepted = new ArrayList<>();
        for (LakeBasins.Candidate c : candidates) {
            if (isSeparated(c.basin(), accepted)) {
                accepted.add(c.basin());
            }
        }
        return accepted;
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
        LakeBasins.Shape shape = new LakeBasins.Shape(x, z, major, minor, Math.cos(rotation), Math.sin(rotation), lobePhase, beachPhase, location, this.bays, this.v3Hierarchy);
        return this.surveyBasin(island, shape, ground, highland);
    }

    boolean enabled() {
        return this.density > 0.0 && this.radius > 0.0 && this.depth > 0.0;
    }

    LakeBasins.Basin headwaterLake(Island island, double headX, double headZ, double dirX, double dirZ, double riverWidth, double headGround, double headWater) {
        return this.headwaterLake(island, headX, headZ, dirX, dirZ, riverWidth, headGround, headWater, null);
    }

    LakeBasins.Basin headwaterLake(
        Island island,
        double headX,
        double headZ,
        double dirX,
        double dirZ,
        double riverWidth,
        double headGround,
        double headWater,
        List<LakeBasins.Basin> existing
    ) {
        if (this.enabled() && !(headGround < 66.0)) {
            long location = TerrainNoise.hash(this.seed ^ island.seed ^ 346312047150L, (int)Math.floor(headX * 0.25), (int)Math.floor(headZ * 0.25));
            double dirLen = Math.max(1.0E-6, Math.hypot(dirX, dirZ));
            double ux = dirX / dirLen;
            double uz = dirZ / dirLen;
            double highland = TerrainNoise.smooth(175.0, 575.0, headGround);
            double baseMajor = this.v3Hierarchy
                ? Math.clamp(Math.max(76.0 / this.scale, riverWidth * 4.5 + 36.0 / this.scale), 64.0 / this.scale, 132.0 / this.scale)
                : Math.clamp(Math.max(20.0 / this.scale, riverWidth * 1.95 + 10.0 / this.scale), 18.0 / this.scale, 31.0 / this.scale);
            double major = baseMajor
                * TerrainNoise.lerp(0.88, 1.14, TerrainNoise.unit(TerrainNoise.mix(location + 29L)))
                * TerrainNoise.lerp(1.0, 0.84, highland);
            double aspect = Math.max(0.58, TerrainNoise.lerp(0.66, 0.9, TerrainNoise.unit(TerrainNoise.mix(location + 31L))));
            double minor = major * aspect;
            double baseAngle = Math.atan2(uz, ux) + TerrainNoise.signed(TerrainNoise.mix(location + 37L)) * 0.55;
            double lobePhase = TerrainNoise.unit(TerrainNoise.mix(location + 41L)) * (Math.PI * 2);
            double beachPhase = TerrainNoise.unit(TerrainNoise.mix(location + 43L)) * (Math.PI * 2);

            double[] shrinks = this.v3Hierarchy ? new double[]{1.0, 0.78, 0.6, 0.45, 0.34} : new double[]{1.0, 0.78, 0.6};
            double minM = this.v3Hierarchy ? 24.0 / this.scale : 14.0 / this.scale;
            double minN = this.v3Hierarchy ? 19.0 / this.scale : 11.0 / this.scale;
            for (double shrink : shrinks) {
                double m = Math.max(minM, major * shrink);
                double n = Math.max(minN, minor * shrink);
                double cx = headX - ux * m * 0.14;
                double cz = headZ - uz * m * 0.14;
                double ground = island.height(cx, cz);
                if (!(ground < 65.0)) {
                    LakeBasins.Shape shape = new LakeBasins.Shape(
                        cx, cz, m, n, Math.cos(baseAngle), Math.sin(baseAngle), lobePhase, beachPhase, location, this.bays * 0.75, this.v3Hierarchy
                    );
                    if (this.v3Hierarchy && existing != null && !isSourceLakeShapeSeparated(shape, existing, this.scale)) {
                        continue;
                    }
                    LakeBasins.Basin candidate = this.surveyBasin(island, shape, ground, TerrainNoise.smooth(175.0, 575.0, ground));
                    int safeWater = Math.min(candidate.water(), (int)Math.floor(headWater + 1.0E-8));
                    if (safeWater > 63) {
                        candidate = candidate.atWater(safeWater);
                        double maxCarve = this.v3Hierarchy
                            ? Math.min(candidate.excavationLimit(), 5.0 + Math.min(m, n) * this.scale * 0.25) * 0.94
                            : candidate.excavationLimit() * 0.95;
                        boolean depthOk = headGround - safeWater <= maxCarve
                            && (!this.v3Hierarchy || ground - safeWater <= Math.min(candidate.excavationLimit(), 5.0 + Math.min(m, n) * this.scale * 0.25) * 0.96);
                        if (depthOk && shape.radiusAt(headX, headZ) <= 0.92) {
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
                    movedX, movedZ, shape.major(), shape.minor(), shape.cos(), shape.sin(), shape.lobePhase(), shape.beachPhase(), shape.grain(), this.bays, shape.organic()
                ),
                ground,
                TerrainNoise.smooth(175.0, 575.0, ground)
            ).withMetadata(basin.id(), basin.tier(), basin.balance());
    }

    private LakeBasins.Basin surveyBasin(Island island, LakeBasins.Shape shape, double ground, double highland) {
        int count = Math.clamp((int)Math.ceil(shape.major() * (Math.PI * 2) / 9.0), 48, this.v3Hierarchy ? 1440 : 720);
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
        return new LakeBasins.Basin(
            shape, water, thickness, colonies(shape, this.scale), this.islandFrequency, this.shelf, this.bottomRelief, this.scale,
            shape.grain(), classifyTier(Math.sqrt(shape.major() * shape.minor()) * this.scale), null
        );
    }

    private static LakeBasins.Tier classifyTier(double eqRadiusBlocks) {
        if (eqRadiusBlocks >= 800.0) return LakeBasins.Tier.MAJOR;
        if (eqRadiusBlocks >= 400.0) return LakeBasins.Tier.REGIONAL;
        if (eqRadiusBlocks >= 200.0) return LakeBasins.Tier.NETWORK;
        return LakeBasins.Tier.POND;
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

    static boolean isSourceLakeShapeSeparated(LakeBasins.Shape candidate, List<LakeBasins.Basin> basins, double scale) {
        double cx = candidate.x();
        double cz = candidate.z();
        double candMax = candidate.major() * (1.0 + 0.315 * candidate.bays() + 0.075);
        double buffer = 8.0 / scale;
        for (int i = 0, n = basins.size(); i < n; i++) {
            LakeBasins.Shape other = basins.get(i).shape();
            double dx = cx - other.x();
            double dz = cz - other.z();
            double separation = candMax + other.major() * (1.0 + 0.315 * other.bays() + 0.075) + buffer;
            if (Math.abs(dx) < separation && Math.abs(dz) < separation && dx * dx + dz * dz < separation * separation) {
                return false;
            }
        }

        return true;
    }

    private int bucket(double offset) {
        return Math.clamp((int)Math.floor(offset / 1024.0), 0, this.indexSide - 1);
    }

    enum Tier {
        POND,
        NETWORK,
        REGIONAL,
        MAJOR
    }

    record Balance(
        double catchmentAreaBlocks,
        double precipQ,
        double snowmeltQ,
        double groundwaterQ,
        double inflowQ,
        double evapLossQ,
        double infiltrationLossQ,
        double outflowQ,
        boolean endorheic
    ) {
        Balance withInflow(double inflow) {
            double safeInflow = Double.isFinite(inflow) && inflow > 0.0 ? inflow : 0.0;
            double net = safeInflow + precipQ + snowmeltQ + groundwaterQ - evapLossQ - infiltrationLossQ;
            return new Balance(catchmentAreaBlocks, precipQ, snowmeltQ, groundwaterQ, safeInflow, evapLossQ, infiltrationLossQ, Math.max(0.0, net), net <= 0.0);
        }
    }

    record Basin(
        LakeBasins.Shape shape,
        int water,
        double depth,
        LakeBasins.Colony[] colonies,
        double islands,
        double shelfWidth,
        double bottomRelief,
        double scale,
        long id,
        LakeBasins.Tier tier,
        LakeBasins.Balance balance
    ) {
        Basin(
            LakeBasins.Shape shape, int water, double depth, LakeBasins.Colony[] colonies, double islands, double shelfWidth, double bottomRelief, double scale
        ) {
            this(shape, water, depth, colonies, islands, shelfWidth, bottomRelief, scale,
                shape.grain(), classifyTier(Math.sqrt(shape.major() * shape.minor()) * scale), null);
        }

        LakeBasins.Basin atWater(int level) {
            return new LakeBasins.Basin(this.shape, level, this.depth, this.colonies, this.islands, this.shelfWidth, this.bottomRelief, this.scale,
                this.id, this.tier, this.balance);
        }

        LakeBasins.Basin withMetadata(long id, LakeBasins.Tier tier, LakeBasins.Balance balance) {
            return new LakeBasins.Basin(this.shape, this.water, this.depth, this.colonies, this.islands, this.shelfWidth, this.bottomRelief, this.scale,
                id, tier, balance);
        }

        double equivalentRadiusBlocks() {
            return Math.sqrt(this.shape.major() * this.shape.minor()) * this.scale;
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
                if (this.shape.organic()) {
                    double excessHeight = surface - this.water;
                    if (excessHeight > limit * 1.05) {
                        double highlandFade = 1.0 - TerrainNoise.smoother(limit * 1.05, limit * 3.25, excessHeight);
                        if (highlandFade <= 0.0) {
                            return LakeBasins.DRY;
                        }
                        influence *= highlandFade;
                    }
                }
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

    record Shape(double x, double z, double major, double minor, double cos, double sin, double lobePhase, double beachPhase, long grain, double bays, boolean organic) {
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
            return this.organic
                ? this.major * (2.15 + 0.62 * this.bays)
                : this.major * (1.56 + 0.47 * this.bays);
        }

        double radiusAt(double wx, double wz) {
            double rawDx = wx - this.x;
            double rawDz = wz - this.z;
            if (!this.organic) {
                double u = (rawDx * this.cos + rawDz * this.sin) / this.major;
                double v = (rawDz * this.cos - rawDx * this.sin) / this.minor;
                double detail = 0.075 * TerrainNoise.noise(this.grain + 61L, wx, wz, Math.max(14.0, this.major * 0.35));
                return Math.hypot(u, v) / (this.lobes(Math.atan2(v, u)) + detail);
            }
            // Organic multi-scale domain warp + multi-octave shoreline bays & peninsulas so large lakes
            // never read as smooth mathematical circles or ellipses, while keeping the warp Jacobian
            // strictly positive (non-folding) and capping fixed-wavelength shoreline ripple in physical
            // units so giant MAJOR lakes never carve periodic egg-carton cones or pits into high banks.
            double rawU = (rawDx * this.cos + rawDz * this.sin) / this.major;
            double rawV = (rawDz * this.cos - rawDx * this.sin) / this.minor;
            double coreDist = Math.hypot(rawU, rawV);
            double edgeWeight = TerrainNoise.smoother(0.18, 0.72, coreDist);
            double warpScale = Math.max(48.0, this.major * 0.72);
            double warpAmp = this.major * (0.10 + 0.08 * Math.min(1.5, this.bays)) * edgeWeight;
            double subWarpScale = Math.max(28.0, warpScale * 0.48);
            double subWarpAmp = Math.min(warpAmp * 0.16, subWarpScale * 0.12);
            double jx = wx + warpAmp * TerrainNoise.simplex(this.grain + 53L, wx, wz, warpScale)
                + subWarpAmp * TerrainNoise.simplex(this.grain + 55L, wx, wz, subWarpScale);
            double jz = wz + warpAmp * TerrainNoise.simplex(this.grain + 57L, wx, wz, warpScale)
                + subWarpAmp * TerrainNoise.simplex(this.grain + 59L, wx, wz, subWarpScale);
            double dx = jx - this.x;
            double dz = jz - this.z;
            double u = (dx * this.cos + dz * this.sin) / this.major;
            double v = (dz * this.cos - dx * this.sin) / this.minor;
            double macroBayScale = Math.max(40.0, this.major * 0.55);
            double midCoveScale = Math.max(24.0, this.major * 0.26);
            double macroBay = 0.11 * edgeWeight * TerrainNoise.simplex(this.grain + 61L, wx, wz, macroBayScale);
            double midCove = Math.min(0.045, midCoveScale * 0.16 / Math.max(36.0, this.major)) * edgeWeight
                * TerrainNoise.simplex(this.grain + 63L, wx, wz, midCoveScale);
            double fineAmp = Math.min(0.035, 3.0 / Math.max(40.0, this.major));
            double fineEdge = fineAmp * edgeWeight * TerrainNoise.simplex(this.grain + 65L, wx, wz, 22.0);
            double denom = Math.max(0.50, this.lobes(Math.atan2(v, u)) + macroBay + midCove + fineEdge);
            return Math.hypot(u, v) / denom;
        }
    }
}
