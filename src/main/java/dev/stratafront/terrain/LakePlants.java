package dev.stratafront.terrain;

import java.util.function.BooleanSupplier;
import java.util.function.IntFunction;

public final class LakePlants {
    private static final LakePlants.Patch EMPTY = new LakePlants.Patch(0, 0, false, LakePlants.Flower.NONE, false);
    private static final int SPACING = 13;
    private static final BooleanSupplier NOT_CONFIRMED = () -> false;

    private LakePlants() {
    }

    public static boolean wetland(BiomeKind biome) {
        return biome == BiomeKind.SWAMP || biome == BiomeKind.MANGROVE_SWAMP || biome == BiomeKind.DESERT_OASIS;
    }

    public static LakePlants.Patch sample(TerrainSettings settings, long seed, int x, int z, TerrainEngine.Column column) {
        return sample(settings, seed, x, z, column, NOT_CONFIRMED);
    }

    public static LakePlants.Patch sample(TerrainSettings settings, long seed, int x, int z, TerrainEngine.Column column, BooleanSupplier riverFringe) {
        int depth = column.waterLevel() - column.height();
        boolean lake = column.lake();
        boolean wetland = wetland(column.biome());
        double density = settings.landscape().lakePlantDensity();
        if (depth >= 1 && depth <= 4 && density != 0.0 && (lake || wetland || column.river())) {
            NaturalSettings ecology = settings.natural();
            long bits = hash(seed, x, z);
            double roll = TerrainNoise.unit(bits);
            double temp = column.temperature();
            double wetness = Math.clamp((column.humidity() + 0.78) * 0.66, 0.08, 1.0);
            double bedPatch = patch(seed + 83L, x, z, 6);
            double macroPatch = patch(seed + 419L, x, z, 18);
            double colony = lake ? Math.max(column.lakeFlora(), macroPatch * 0.65) : (wetland ? Math.max(0.55, macroPatch) : macroPatch);
            boolean cattail = false;
            int count = 0;
            int age = 0;
            int maxHeight = (int)Math.clamp(settings.option(WorldOption.REED_HEIGHT), 0.0, 3.0);
            if (maxHeight > 0 && depth == 1 && temp > -0.68 && ecology.reedDensity() > 0.0) {
                double thicketMask = bedPatch * 0.65 + macroPatch * 0.35;
                double threshold = wetland ? 0.34 : (lake ? 0.38 : 0.48);
                if (colony > 0.08 && thicketMask > threshold) {
                    double clumpStrength = Math.clamp((thicketMask - threshold) / (1.0 - threshold), 0.0, 1.0);
                    double baseProb = (0.32 + 0.64 * clumpStrength) * Math.min(1.0, 0.45 + colony * 0.85) * Math.max(0.45, wetness);
                    if (roll < coverage(baseProb * 1.45, density, ecology.reedDensity())) {
                        double speciesPatch = patch(seed + 911L, x, z, 9);
                        double cattailShare = Math.clamp(settings.option(WorldOption.CATTAIL_SHARE) * 0.5, 0.0, 1.0);
                        cattail = temp > -0.28
                            && wetness > 0.28
                            && speciesPatch * 0.65 + TerrainNoise.unit(TerrainNoise.mix(bits + 859L)) * 0.35 < cattailShare + 0.12;
                        count = Math.clamp(1 + (int)Math.floor(clumpStrength * 2.6 + TerrainNoise.unit(TerrainNoise.mix(bits + 313L)) * 1.35), 1, 4);
                        int ageCap = maxHeight - 1;
                        age = Math.clamp((int)Math.floor(clumpStrength * (ageCap + 0.7) + TerrainNoise.unit(TerrainNoise.mix(bits + 521L)) * 0.9), 0, ageCap);
                    }
                }
            }

            if (count == 0
                && settings.riverReworkEnabled()
                && depth == 1
                && column.river()
                && !lake
                && !wetland
                && !column.waterfall()
                && !column.underground().present()
                && column.biome() != BiomeKind.FROZEN_RIVER
                && column.lakeInfluence() <= 0.0
                && column.waterLevel() >= 63
                && column.slope() < 0.31
                && column.deposition() > 0.28
                && temp > -0.51
                && wetness > 0.31
                && maxHeight > 0
                && ecology.reedDensity() > 0.0) {
                double riparian = settings.option(WorldOption.RIVER_RIPARIAN_DENSITY);
                double pocket = bedPatch * 0.57 + macroPatch * 0.43;
                if (riparian > 0.0 && macroPatch > 0.49 && pocket > 0.48) {
                    double clump = Math.clamp((pocket - 0.48) / 0.42, 0.0, 1.0);
                    if (TerrainNoise.unit(TerrainNoise.mix(bits + 3641898L))
                            < coverage((0.1 + clump * 0.29) * riparian * wetness, density, ecology.reedDensity())
                        && riverFringe.getAsBoolean()) {
                        double cattailShare = Math.clamp(settings.option(WorldOption.CATTAIL_SHARE) * 0.5, 0.0, 1.0);
                        cattail = temp > -0.22 && wetness > 0.46 && TerrainNoise.unit(TerrainNoise.mix(bits + 12570L)) < cattailShare;
                        count = 1 + (int)(clump * 2.95);
                        age = Math.min(maxHeight - 1, clump >= 0.52 ? 1 : 0);
                    }
                }
            }

            LakePlants.Flower flower = LakePlants.Flower.NONE;
            boolean greens = false;
            if (lake || wetland) {
                if (depth <= 3 && colony > 0.12 && temp > -0.4 && wetness >= 0.3 && ecology.lotusDensity() > 0.0) {
                    double rate = 0.19 * colony * wetness * density * ecology.lotusDensity();
                    boolean grow = lake && !column.river() && settings.scenicDetailEnabled()
                        ? cluster(seed, x, z, bits, rate)
                        : TerrainNoise.unit(TerrainNoise.mix(bits)) < -Math.expm1(-rate);
                    if (grow) {
                        double bloom = TerrainNoise.unit(TerrainNoise.mix(bits + 973L));
                        double lotusShare = Math.clamp(settings.option(WorldOption.LOTUS_SHARE) * 0.71, 0.0, 1.0);
                        if (temp > 0.02 && wetness > 0.37 && bloom < lotusShare) {
                            flower = temp + wetness + bloom > 1.04 ? LakePlants.Flower.PINK : LakePlants.Flower.WHITE;
                        } else {
                            flower = bloom < 0.75 ? LakePlants.Flower.BLOOM : LakePlants.Flower.LILY;
                        }
                    }
                }

                greens = temp > -0.55
                    && bedPatch > 0.44
                    && roll
                        < coverage(
                            0.077 * bedPatch * wetness / Math.sqrt(depth), density, ecology.littoralDensity() * settings.option(WorldOption.SUBMERGED_GREENS)
                        );
            }

            return count == 0 && flower == LakePlants.Flower.NONE && !greens ? EMPTY : new LakePlants.Patch(count, age, cattail, flower, greens);
        } else {
            return EMPTY;
        }
    }

    public static boolean riverFringe(int head, IntFunction<TerrainEngine.Column> crossSection) {
        return fringeAt(head, crossSection, 1) || fringeAt(head, crossSection, -1);
    }

    private static boolean fringeAt(int head, IntFunction<TerrainEngine.Column> section, int side) {
        TerrainEngine.Column bank = section.apply(-side);
        if (!bank.river() && !bank.lake() && !bank.underground().present() && !bank.waterfall() && bank.height() >= head && bank.waterLevel() < bank.height()) {
            for (int step = 1; step <= 3; step++) {
                TerrainEngine.Column c = section.apply(side * step);
                if (!c.river() || c.waterfall() || c.waterLevel() != head || c.height() >= head) {
                    return false;
                }

                if (head - c.height() >= 2) {
                    return true;
                }
            }

            return false;
        } else {
            return false;
        }
    }

    private static boolean cluster(long seed, int x, int z, long bits, double rate) {
        int gx = Math.floorDiv(x, 13);
        int gz = Math.floorDiv(z, 13);
        double area = rate * 13.0 * 13.0 * (0.69 + 0.62 * TerrainNoise.unit(TerrainNoise.mix(bits)));
        double radiusSquared = area / Math.PI;

        for (int j = gz - 1; j <= gz + 1; j++) {
            for (int i = gx - 1; i <= gx + 1; i++) {
                long centre = TerrainNoise.hash(seed ^ 3716857909437721461L, i, j);
                double dx = x - (i + TerrainNoise.unit(centre)) * 13.0;
                double dz = z - (j + TerrainNoise.unit(TerrainNoise.mix(centre + 1L))) * 13.0;
                double shear = (TerrainNoise.unit(TerrainNoise.mix(centre + 2L)) - 0.5) * 1.5;
                if (centre < 0L) {
                    dx += dz * shear;
                } else {
                    dz += dx * shear;
                }

                if (dx * dx + dz * dz < radiusSquared) {
                    return true;
                }
            }
        }

        return false;
    }

    private static double coverage(double probability, double density, double groupDensity) {
        return groupDensity <= 0.0 ? 0.0 : -Math.expm1(-probability * density * groupDensity);
    }

    private static double patch(long seed, int x, int z, int scale) {
        int u = Math.floorDiv(x, scale);
        int v = Math.floorDiv(z, scale);
        double sx = smooth((double)(x - u * scale) / scale);
        double sz = smooth((double)(z - v * scale) / scale);
        double a = TerrainNoise.unit(hash(seed, u, v));
        double b = TerrainNoise.unit(hash(seed, u + 1, v));
        double c = TerrainNoise.unit(hash(seed, u, v + 1));
        double d = TerrainNoise.unit(hash(seed, u + 1, v + 1));
        return (a + (b - a) * sx) * (1.0 - sz) + (c + (d - c) * sx) * sz;
    }

    private static double smooth(double value) {
        return value * value * (3.0 - 2.0 * value);
    }

    private static long hash(long seed, int x, int z) {
        return TerrainNoise.mix(seed ^ x * -7046029254386353131L ^ z * -3335678366873096957L);
    }

    public enum Flower {
        NONE,
        LILY,
        BLOOM,
        WHITE,
        PINK;
    }

    public record Patch(int count, int age, boolean cattail, LakePlants.Flower flower, boolean greens) {
        public boolean rush() {
            return this.count > 0;
        }
    }
}
