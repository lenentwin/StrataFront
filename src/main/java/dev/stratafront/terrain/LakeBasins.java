package dev.stratafront.terrain;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.BiFunction;

import static dev.stratafront.terrain.TerrainNoise.*;
import static dev.stratafront.terrain.WorldOption.*;

final class LakeBasins {
    private static final int CANDIDATE_SPACING = 1152;
    private static final int INDEX_SPACING = 1024;
    private static final int INDEX_SIDE = Island.SIZE / INDEX_SPACING;
    private static final double TAU = Math.PI * 2;
    private static final Sample DRY = new Sample(0, TerrainEngine.NO_WATER, 0, 0, 0, false, 0);

    private final long seed;
    private final double density;
    private final double radius;
    private final double bays, islandFrequency, elongation, shelf, bottomRelief;
    private final double depth;
    private final double scale;
    private final double searchReach;

    LakeBasins(long seed, TerrainSettings settings) {
        this.seed = seed;
        bays = clamp(settings.option(LAKE_BAYS), 0, 2);
        islandFrequency = clamp(settings.option(LAKE_ISLANDS), 0, 3);
        elongation = clamp(settings.option(LAKE_SHAPE), 0, 4);
        shelf = clamp(settings.option(LAKE_SHELF), 0, 4);
        bottomRelief = clamp(settings.option(LAKE_BOTTOM_RELIEF), 0, 4);
        this.density = settings.landscape().lakeDensity();
        this.depth = Math.min(settings.landscape().lakeDepth(), TerrainEngine.HEIGHT);
        this.scale = settings.effectiveScale();
        this.radius = settings.landscape().lakeRadius() / scale;
        this.searchReach = Math.max(12, radius * 1.53) * (1.83 + 0.47 * bays) + 96 / scale;
    }

    Sample sample(double x, double z, double surface, Island island, LakeIndex own,
                  BiFunction<Integer, Integer, LakeIndex> neighbor) {
        if (own == EMPTY) return DRY;
        int i = bucket(x - island.originX);
        int j = bucket(z - island.originZ);
        Sample best = sample(own.buckets().get(j * INDEX_SIDE + i), x, z, surface, DRY);
        int west = Math.max(island.cellX - 1, (int) Math.floor((x - searchReach) / Island.SIZE));
        int east = Math.min(island.cellX + 1, (int) Math.floor((x + searchReach) / Island.SIZE));
        int north = Math.max(island.cellZ - 1, (int) Math.floor((z - searchReach) / Island.SIZE));
        int south = Math.min(island.cellZ + 1, (int) Math.floor((z + searchReach) / Island.SIZE));
        for (int cz = north; cz <= south; cz++) {
            for (int cx = west; cx <= east; cx++) {
                if (cx == island.cellX && cz == island.cellZ) continue;
                best = sample(neighbor.apply(cx, cz).basins(), x, z, surface, best);
            }
        }
        return best;
    }

    private static Sample sample(List<Basin> basins, double x, double z, double surface, Sample best) {
        for (Basin basin : basins) {
            Sample candidate = basin.sample(x, z, surface);
            if (candidate.influence() > best.influence() || candidate.influence() == best.influence()
                && candidate.influence() > 0 && candidate.waterLevel() < best.waterLevel()) {
                best = candidate;
            }
        }
        return best;
    }

    List<Basin> survey(Island island) {
        if (density <= 0 || radius <= 0 || depth <= 0) return List.of();
        List<Basin> basins = new ArrayList<>();
        boolean large = radius * scale >= 400;
        List<Candidate> largeBasins = new ArrayList<>();
        double chance = 1 - Math.exp(-density * 0.44);
        int cells = Island.SIZE / CANDIDATE_SPACING;
        for (int j = 0; j < cells; j++) {
            for (int i = 0; i < cells; i++) {
                long location = hash(seed ^ island.seed ^ 0x317A55CB5CFE38D1L, i, j);
                if (unit(mix(location + 7)) >= chance) continue;
                Basin basin = null;
                double bestWetSpan = 0;
                for (int attempt = 0; attempt < 3; attempt++) {
                    Basin choice = candidate(island, i, j, mix(location + 17 + attempt * 19L));
                    if (choice == null) continue;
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
                if (basin != null && large) {
                    largeBasins.add(new Candidate(basin, bestWetSpan));
                } else if (basin != null && isSeparated(basin, basins)) {
                    basins.add(basin);
                }
            }
        }

        largeBasins.sort(Comparator.comparingDouble(Candidate::wetSpan).reversed());
        for (Candidate candidate : largeBasins) {
            if (isSeparated(candidate.basin(), basins)) basins.add(candidate.basin());
        }
        return basins;
    }

    private static double wetSpan(Island island, Basin basin) {
        Shape shape = basin.shape();
        double longest = 0;
        for (int direction = 0; direction < 6; direction++) {
            double angle = direction * Math.PI / 6;
            double stepU = Math.cos(angle) * shape.major() / 12;
            double stepV = Math.sin(angle) * shape.minor() / 12;
            double step = Math.hypot(stepU, stepV);
            int continuous = 0;
            for (int i = -16; i <= 16; i++) {
                double x = shape.x() + i * (stepU * shape.cos() - stepV * shape.sin());
                double z = shape.z() + i * (stepU * shape.sin() + stepV * shape.cos());
                Sample sample = basin.sample(x, z, island.height(x, z));
                continuous = sample.interior() && sample.bed() < basin.water() - 0.5 ? continuous + 1 : 0;
                longest = Math.max(longest, continuous * step);
            }
        }
        return longest;
    }

    private record Candidate(Basin basin, double wetSpan) {}

    private static final LakeIndex EMPTY = new LakeIndex(List.of(), List.of());

    LakeIndex index(Island island, List<Basin> basins) {
        if (density <= 0 || radius <= 0 || depth <= 0) return EMPTY;
        List<List<Basin>> buckets = new ArrayList<>(INDEX_SIDE * INDEX_SIDE);
        for (int i = 0; i < INDEX_SIDE * INDEX_SIDE; i++) {
            buckets.add(new ArrayList<>());
        }
        for (Basin basin : basins) {
            double reach = basin.shape().reach();
            int west = bucket(basin.shape().x() - reach - island.originX);
            int east = bucket(basin.shape().x() + reach - island.originX);
            int north = bucket(basin.shape().z() - reach - island.originZ);
            int south = bucket(basin.shape().z() + reach - island.originZ);
            for (int j = north; j <= south; j++) {
                for (int i = west; i <= east; i++) {
                    buckets.get(j * INDEX_SIDE + i).add(basin);
                }
            }
        }
        return new LakeIndex(buckets.stream().map(List::copyOf).toList(), List.copyOf(basins));
    }

    private Basin candidate(Island island, int i, int j, long location) {
        double x = island.originX + CANDIDATE_SPACING * (i + 0.5 + 0.34 * signed(mix(location + 19)));
        double z = island.originZ + CANDIDATE_SPACING * (j + 0.5 + 0.34 * signed(mix(location + 23)));
        double ground = island.height(x, z);
        if (ground < TerrainEngine.SEA_LEVEL + 2) {
            return null;
        }
        double highland = smooth(175, 575, ground);
        double size = lerp(0.52, 1.53, Math.pow(unit(mix(location + 29)), 1.35));
        double major = Math.max(12, radius * size * lerp(1, 0.72, highland));
        double minor = major * Math.max(0.22, Math.pow(lerp(0.48, 0.91, unit(mix(location + 31))), elongation));
        double rotation = unit(mix(location + 37)) * TAU;
        double lobePhase = unit(mix(location + 41)) * TAU;
        double beachPhase = unit(mix(location + 43)) * TAU;
        Shape shape = new Shape(x, z, major, minor, Math.cos(rotation), Math.sin(rotation), lobePhase,
                beachPhase, location, bays);
        return surveyBasin(island, shape, ground, highland);
    }

    boolean enabled() {
        return density > 0 && radius > 0 && depth > 0;
    }

    /**
     * Surveys a natural medium-sized source lake (~38..62 blocks across) centered right at a surface river
     * headwater so rivers visibly originate from a real lake/tarn instead of appearing out of nowhere.
     */
    Basin headwaterLake(Island island, double headX, double headZ, double dirX, double dirZ,
                        double riverWidth, double headGround, double headWater) {
        if (!enabled() || headGround < TerrainEngine.SEA_LEVEL + 3) return null;
        long location = hash(seed ^ island.seed ^ 0x50a1ce7a2eL,
            (int) Math.floor(headX * 0.25), (int) Math.floor(headZ * 0.25));
        double dirLen = Math.max(1.0e-6, Math.hypot(dirX, dirZ));
        double ux = dirX / dirLen;
        double uz = dirZ / dirLen;
        double highland = smooth(175, 575, headGround);

        // Medium, natural source lake: ~36..62 blocks across (clearly a real lake, never absurdly huge)
        double baseMajor = Math.clamp(Math.max(20.0 / scale, riverWidth * 1.95 + 10.0 / scale),
            18.0 / scale, 31.0 / scale);
        double major = baseMajor * lerp(0.88, 1.14, unit(mix(location + 29))) * lerp(1.0, 0.84, highland);
        double aspect = Math.max(0.58, lerp(0.66, 0.90, unit(mix(location + 31))));
        double minor = major * aspect;
        double baseAngle = Math.atan2(uz, ux) + signed(mix(location + 37)) * 0.55;
        double lobePhase = unit(mix(location + 41)) * TAU;
        double beachPhase = unit(mix(location + 43)) * TAU;

        // Try full medium size first, then slightly tighter tarn if on a steep valley floor so rim holds water cleanly.
        for (double shrink : new double[]{ 1.0, 0.78, 0.60 }) {
            double m = Math.max(14.0 / scale, major * shrink);
            double n = Math.max(11.0 / scale, minor * shrink);
            // Center right at the river origin (tiny 0.14*m upstream tuck so the river emerges cleanly from the lake edge)
            double cx = headX - ux * m * 0.14;
            double cz = headZ - uz * m * 0.14;
            double ground = island.height(cx, cz);
            if (ground < TerrainEngine.SEA_LEVEL + 2) continue;
            Shape shape = new Shape(cx, cz, m, n, Math.cos(baseAngle), Math.sin(baseAngle),
                lobePhase, beachPhase, location, bays * 0.75);
            Basin candidate = surveyBasin(island, shape, ground, smooth(175, 575, ground));
            // Keep source lake water safely at or below both rim spill and headwater level (never perched/hanging!)
            int safeWater = Math.min(candidate.water(), (int) Math.floor(headWater + 1e-8));
            if (safeWater <= TerrainEngine.SEA_LEVEL) continue;
            candidate = candidate.atWater(safeWater);
            if (headGround - safeWater > candidate.excavationLimit() * 0.95) continue;
            if (shape.radiusAt(headX, headZ) <= 0.92) {
                return candidate;
            }
        }
        return null;
    }

    Basin shiftToRiver(Island island, Basin basin, double x, double z) {
        Shape shape = basin.shape();
        double distance = shape.radiusAt(x, z);
        if (distance <= 1) return basin;
        double shift = 1 - 0.90 / distance;
        double movedX = lerp(shape.x(), x, shift);
        double movedZ = lerp(shape.z(), z, shift);
        double ground = island.height(movedX, movedZ);
        if (ground < TerrainEngine.SEA_LEVEL + 2) return basin;
        return surveyBasin(island, new Shape(movedX, movedZ, shape.major(), shape.minor(),
            shape.cos(), shape.sin(), shape.lobePhase(), shape.beachPhase(), shape.grain(), bays),
            ground, smooth(175, 575, ground));
    }

    private Basin surveyBasin(Island island, Shape shape, double ground, double highland) {
        int count = Math.clamp((int) Math.ceil(shape.major() * TAU / 9), 48, 720);
        double spill = Double.POSITIVE_INFINITY;
        for (int i = 0; i < count; i++) {
            double theta = (i + 0.5) * TAU / count;
            double cosT = Math.cos(theta);
            double sinT = Math.sin(theta);
            double lobes = shape.lobes(theta);
            // Check inner rim (0.96*lobes), full detail-warped water edge (lobes+0.085), and solid retaining collar (*1.10)
            // so the lake water surface never overhangs a steep downhill slope.
            for (double radius : new double[]{ lobes * 0.96, lobes + 0.085, lobes * 1.10 }) {
                double u = cosT * shape.major() * radius;
                double v = sinT * shape.minor() * radius;
                spill = Math.min(spill, island.height(shape.x() + u * shape.cos() - v * shape.sin(),
                    shape.z() + u * shape.sin() + v * shape.cos()));
            }
            if (spill <= TerrainEngine.SEA_LEVEL) break;
        }
        int water = Math.max(TerrainEngine.SEA_LEVEL, (int) Math.floor(Math.min(ground + 0.5, spill - 1)));
        double thickness = Math.min(96, depth * lerp(0.60, 1.20, unit(mix(shape.grain() + 47))) * lerp(0.86, 1.25, highland));
        return new Basin(shape, water, thickness, colonies(shape, scale), islandFrequency,
            shelf, bottomRelief, scale);
    }

    private static Colony[] colonies(Shape shape, double scale) {
        double radius = shape.major() * scale;
        int count = radius >= 185 ? 3 : radius >= 78 ? 2 : 1;
        Colony[] result = new Colony[count];
        double rotation = unit(mix(shape.grain() + 103)) * TAU;
        for (int i = 0; i < count; i++) {
            double direction = rotation + (i + 0.17 * signed(mix(shape.grain() + 113 + i))) * TAU / count;
            double width = lerp(4.0, 12.0, unit(mix(shape.grain() + 127 + i)));
            double localRadius = Math.hypot(shape.major() * Math.sin(direction), shape.minor() * Math.cos(direction)) * scale;
            double halfAngle = clamp(width / Math.max(12, localRadius), 0.001, 0.27);
            result[i] = new Colony(Math.cos(direction), Math.sin(direction), Math.cos(halfAngle), Math.cos(halfAngle * 0.30));
        }
        return result;
    }

    static boolean isSeparated(Basin candidate, List<Basin> basins) {
        for (Basin basin : basins) {
            double dx = candidate.shape().x() - basin.shape().x();
            double dz = candidate.shape().z() - basin.shape().z();
            double separation = candidate.shape().reach() + basin.shape().reach() + 16;
            if (dx * dx + dz * dz < separation * separation) return false;
        }
        return true;
    }

    private static int bucket(double offset) {
        return Math.clamp((int) Math.floor(offset / INDEX_SPACING), 0, INDEX_SIDE - 1);
    }

    record Sample(double influence, int waterLevel, double bed, double shoreline, double flora,
                  boolean interior, double interiorBlend) {}

    record LakeIndex(List<List<Basin>> buckets, List<Basin> basins) {}

    record Shape(double x, double z, double major, double minor, double cos, double sin,
                         double lobePhase, double beachPhase, long grain, double bays) {
        double lobes(double angle) {
            return 1 + bays * (0.16 * Math.cos(angle * 3 + lobePhase) + 0.11 * Math.sin(angle * 5 + beachPhase)
                + 0.045 * Math.cos(angle * 8 + lobePhase * 0.5));
        }

        double reach() {
            return major * (1.56 + 0.47 * bays);
        }

        double radiusAt(double wx, double wz) {
            double dx = wx - x;
            double dz = wz - z;
            double u = (dx * cos + dz * sin) / major;
            double v = (dz * cos - dx * sin) / minor;
            double detail = 0.075 * noise(grain + 61, wx, wz, Math.max(14, major * 0.35));
            return Math.hypot(u, v) / (lobes(Math.atan2(v, u)) + detail);
        }
    }

    private record Colony(double x, double z, double edge, double center) {}

    record Basin(Shape shape, int water, double depth, Colony[] colonies, double islands,
                 double shelfWidth, double bottomRelief, double scale) {
        Basin atWater(int level) {
            return new Basin(shape, level, depth, colonies, islands, shelfWidth, bottomRelief, scale);
        }

        double excavationLimit() {
            return Math.min(120, Math.max(13, depth * 1.65 + 6));
        }

        Sample sample(double x, double z, double surface) {
            double dx = x - shape.x();
            double dz = z - shape.z();
            double reach = shape.reach();
            if (Math.abs(dx) >= reach || Math.abs(dz) >= reach) return DRY;
            double u = (dx * shape.cos() + dz * shape.sin()) / shape.major();
            double v = (dz * shape.cos() - dx * shape.sin()) / shape.minor();
            double angle = Math.atan2(v, u);
            double distance = shape.radiusAt(x, z);
            double meters = Math.max(1, (distance < 1e-8 ? shape.minor() : Math.hypot(dx, dz) / distance) * scale);
            double steepSide = smooth(-0.58, 0.81, Math.cos(angle + shape.beachPhase()));
            double shelf = clamp(lerp(0.59, 0.82, steepSide) + (1 - shelfWidth) * 0.12, 0.30, 0.94);
            double undulation = noise(shape.grain() + 67, x, z, Math.max(18, shape.major() * 0.23));
            double depthVariation = undulation * Math.min(3.2 * bottomRelief, depth * Math.min(0.68, 0.23 * bottomRelief));
            double trench = Math.min(depth * 1.25 + 2, Math.min(meters * 0.28, 1.4 + depth + depthVariation));
            double inland = Math.max(0, 1 - distance) * meters;
            double bowl = smoother(0, Math.max(2, (1 - shelf * 0.40) * meters), inland);
            // The broad bowl reaches water level very slowly on kilometre-wide
            // lakes. Give the first submerged block a local, metre-scale profile.
            // Stay inside the surveyed rim and keep both the deep bed and islets.
            double shelfCut = 0;
            if (meters > 40 && inland > 0 && bowl < 1) {
                double broad = smoother(40, 160, meters);
                double inset = 0;
                if (inland < 20) {
                    double ripple = 0.72 * simplex(shape.grain() + 89, x * scale, z * scale, 74)
                        + 0.28 * simplex(shape.grain() + 97, x * scale, z * scale, 23);
                    inset = broad * (4 + 4 * clamp(ripple, -1, 1));
                }
                shelfCut = broad * Math.min(1.7, trench * 0.70) * smooth(0, 10, inland - inset);
            }
            double target = water + 0.25 - lerp(shelfCut, trench + 0.25, bowl);
            if (shape.major() >= 95 && unit(mix(shape.grain() + 71)) < 0.64 * islands && distance < 0.78) {
                target = Math.max(target, islet(u, v, undulation, mix(shape.grain() + 73), 1));
                if (shape.major() >= 158 && unit(mix(shape.grain() + 79)) < 0.62 * islands) {
                    target = Math.max(target, islet(u, v, undulation, mix(shape.grain() + 83), -1));
                }
            }

            // One bed-and-bank profile. The cut is capped before it fades into the raw slope.
            double bank = Math.max(0, distance - 1);
            double run = lerp(0.48, 0.31, steepSide);
            double influence = 1 - smoother(0, run, bank);
            if (influence <= 0) return DRY;
            target += bank * meters * lerp(0.20, 0.42, steepSide);
            double limit = Math.min(excavationLimit(), 5 + meters * 0.25);
            // A large basin has room to cut farther down without steepening its rim.
            // Keep the extra allowance away from the boundary and from small lakes.
            double broadBowl = smoother(140, 400, meters) * bowl;
            limit += Math.min(120 - limit, depth * 1.15 * broadBowl);
            double bed = surface - influence * clamp(surface - target, 0, limit);
            double shoreline = influence * (1 - smooth(1.1, 4.1, Math.abs(water - bed)));
            double flora = 0;
            if (distance > 0.72 && distance < 1 && shoreline > 0.16 && water - bed < 3) {
                double inverseLength = 1 / Math.hypot(u, v);
                for (Colony colony : colonies) {
                    flora = Math.max(flora, smooth(colony.edge(), colony.center(), (u * colony.x() + v * colony.z()) * inverseLength));
                }
            }
            return new Sample(influence, water, bed, shoreline, flora, distance <= 1, smoother(0, 0.20, 1 - distance));
        }

        private double islet(double u, double v, double undulation, long grain, int side) {
            double centerU = side * lerp(0.17, 0.42, unit(mix(grain + 11)));
            double centerV = signed(mix(grain + 13)) * 0.20;
            double size = lerp(0.075, 0.18, unit(mix(grain + 17)));
            double localU = (u - centerU) / (size * (1 + 0.18 * undulation));
            double localV = (v - centerV) / (size * (1.1 - 0.16 * undulation));
            double distance = Math.sqrt(localU * localU + localV * localV);
            double height = lerp(2.4, 5.2, unit(mix(grain + 19)));
            return lerp(water - depth - 5, water + height, 1 - smooth(0.19, 1.16, distance));
        }
    }
}
