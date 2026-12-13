package dev.stratafront.terrain;

import static dev.stratafront.terrain.TerrainNoise.mix;
import static dev.stratafront.terrain.TerrainNoise.unit;
import static dev.stratafront.terrain.WorldOption.*;

/** Position-only decisions. The decorator checks sediment and actual free space before placement. */
public final class LakePlants {
    public enum Flower { NONE, LILY, BLOOM, WHITE, PINK }

    /** A successful rush placement takes priority over flowers and submerged greens. */
    public record Patch(int count, int age, boolean cattail, Flower flower, boolean greens) {
        public boolean rush() { return count > 0; }
    }

    private static final Patch EMPTY = new Patch(0, 0, false, Flower.NONE, false);
    private static final int SPACING = 13;

    private LakePlants() {}

    public static boolean wetland(BiomeKind biome) {
        return biome == BiomeKind.SWAMP || biome == BiomeKind.MANGROVE_SWAMP || biome == BiomeKind.DESERT_OASIS;
    }

    public static Patch sample(TerrainSettings settings, long seed, int x, int z, TerrainEngine.Column column) {
        int depth = column.waterLevel() - column.height();
        boolean lake = column.lake(), wetland = wetland(column.biome());
        double density = settings.landscape().lakePlantDensity();
        if (depth < 1 || depth > 4 || density == 0 || (!lake && !wetland && !column.river())) return EMPTY;

        var ecology = settings.natural();
        long bits = hash(seed, x, z);
        double roll = unit(bits);
        double temp = column.temperature();
        double wetness = Math.clamp((column.humidity() + 0.78) * 0.66, 0.08, 1.0);
        double bedPatch = patch(seed + 83, x, z, 6);
        double macroPatch = patch(seed + 419, x, z, 18);
        double colony = lake ? Math.max(column.lakeFlora(), macroPatch * 0.65)
            : (wetland ? Math.max(0.55, macroPatch) : macroPatch);

        // Original reed thickets and species rolls. A full cap is checked by the decorator.
        boolean cattail = false;
        int count = 0, age = 0;
        int maxHeight = (int) Math.clamp(settings.option(REED_HEIGHT), 0, 3);
        if (maxHeight > 0 && depth == 1 && temp > -0.68 && ecology.reedDensity() > 0) {
            double thicketMask = bedPatch * 0.65 + macroPatch * 0.35;
            double threshold = wetland ? 0.34 : (lake ? 0.38 : 0.48);
            if (colony > 0.08 && thicketMask > threshold) {
                double clumpStrength = Math.clamp((thicketMask - threshold) / (1.0 - threshold), 0.0, 1.0);
                double baseProb = (0.32 + 0.64 * clumpStrength) * Math.min(1.0, 0.45 + colony * 0.85) * Math.max(0.45, wetness);
                if (roll < coverage(baseProb * 1.45, density, ecology.reedDensity())) {
                    double speciesPatch = patch(seed + 911, x, z, 9);
                    double cattailShare = Math.clamp(settings.option(CATTAIL_SHARE) * 0.5, 0, 1);
                    cattail = temp > -0.28 && wetness > 0.28
                        && (speciesPatch * 0.65 + unit(mix(bits + 859)) * 0.35) < cattailShare + 0.12;
                    count = Math.clamp(1 + (int) Math.floor(clumpStrength * 2.6 + unit(mix(bits + 313)) * 1.35), 1, 4);
                    int ageCap = maxHeight - 1;
                    age = Math.clamp((int) Math.floor(clumpStrength * (ageCap + 0.7) + unit(mix(bits + 521)) * 0.9), 0, ageCap);
                }
            }
        }

        Flower flower = Flower.NONE;
        boolean greens = false;
        if (lake || wetland) {
            if (depth <= 3 && colony > 0.12 && temp > -0.40 && wetness >= 0.30 && ecology.lotusDensity() > 0) {
                double rate = 0.19 * colony * wetness * density * ecology.lotusDensity();
                boolean grow = lake && !column.river() && settings.scenicDetailEnabled()
                    ? cluster(seed, x, z, bits, rate)
                    : unit(mix(bits)) < -Math.expm1(-rate);
                if (grow) {
                    double bloom = unit(mix(bits + 973));
                    double lotusShare = Math.clamp(settings.option(LOTUS_SHARE) * 0.71, 0, 1);
                    if (temp > 0.02 && wetness > 0.37 && bloom < lotusShare) {
                        flower = temp + wetness + bloom > 1.04 ? Flower.PINK : Flower.WHITE;
                    } else {
                        flower = bloom < 0.75 ? Flower.BLOOM : Flower.LILY;
                    }
                }
            }
            greens = temp > -0.55 && bedPatch > 0.44 &&
                roll < coverage(0.077 * bedPatch * wetness / Math.sqrt(depth), density,
                    ecology.littoralDensity() * settings.option(SUBMERGED_GREENS));
        }
        if (count == 0 && flower == Flower.NONE && !greens) return EMPTY;
        return new Patch(count, age, cattail, flower, greens);
    }

    // One jittered centre per world cell, never relative to chunk edges. The local
    // flora/wetness rate controls area, not independent coin tosses per pad.
    private static boolean cluster(long seed, int x, int z, long bits, double rate) {
        int gx = Math.floorDiv(x, SPACING), gz = Math.floorDiv(z, SPACING);
        double area = rate * SPACING * SPACING * (0.69 + 0.62 * unit(mix(bits)));
        double radiusSquared = area / Math.PI;
        for (int j = gz - 1; j <= gz + 1; j++) {
            for (int i = gx - 1; i <= gx + 1; i++) {
                long centre = TerrainNoise.hash(seed ^ 0x3394ee936ca2eb75L, i, j);
                double dx = x - (i + unit(centre)) * SPACING;
                double dz = z - (j + unit(mix(centre + 1))) * SPACING;
                // Shear gives each raft a distinct slant without changing its area.
                double shear = (unit(mix(centre + 2)) - 0.5) * 1.5;
                if (centre < 0) dx += dz * shear;
                else dz += dx * shear;
                if (dx * dx + dz * dz < radiusSquared) return true;
            }
        }
        return false;
    }

    private static double coverage(double probability, double density, double groupDensity) {
        return groupDensity <= 0 ? 0 : -Math.expm1(-probability * density * groupDensity);
    }

    private static double patch(long seed, int x, int z, int scale) {
        int u = Math.floorDiv(x, scale);
        int v = Math.floorDiv(z, scale);
        double sx = smooth((x - u * scale) / (double) scale);
        double sz = smooth((z - v * scale) / (double) scale);
        double a = unit(hash(seed, u, v));
        double b = unit(hash(seed, u + 1, v));
        double c = unit(hash(seed, u, v + 1));
        double d = unit(hash(seed, u + 1, v + 1));
        return (a + (b - a) * sx) * (1 - sz) + (c + (d - c) * sx) * sz;
    }

    private static double smooth(double value) {
        return value * value * (3 - 2 * value);
    }

    private static long hash(long seed, int x, int z) {
        return mix(seed ^ x * 0x9e3779b97f4a7c15L ^ z * 0xd1b54a32d192ed03L);
    }
}
