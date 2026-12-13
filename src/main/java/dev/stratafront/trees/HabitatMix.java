package dev.stratafront.trees;

import dev.stratafront.terrain.TerrainEngine;
import dev.stratafront.terrain.TerrainNoise;
import dev.stratafront.trees.TreeShapes.Wood;

/** A species choice on an existing wild-tree anchor, never a new planting opportunity. */
final class HabitatMix {
    private static final long GROVE_SALT = 0x7FC52E7D0964EAC1L;
    private static final long DRAW_SALT = 0xA9E6720D58B36F47L;
    private static final Weights NONE = new Weights(0, 0);

    record Weights(double alder, double larch) { }

    private HabitatMix() { }

    static Wood choose(long seed, int x, int z, TerrainEngine.Column column, Wood original) {
        if (original != Wood.OAK && original != Wood.BIRCH && original != Wood.SPRUCE) return original;
        Weights weights = weights(seed, x, z, column);
        if (weights == NONE) return original;
        // A single independent draw: no retries, no perturbation of age, variant or rotation.
        double roll = TerrainNoise.unit(TerrainNoise.hash(seed ^ DRAW_SALT, x, z));
        if (roll < weights.alder()) return Wood.ALDER;
        return roll < weights.alder() + weights.larch() ? Wood.LARCH : original;
    }

    static Weights weights(long seed, int x, int z, TerrainEngine.Column c) {
        if (c.river() || c.lake() || c.waterfall() || c.waterLevel() > c.height()
            || c.slope() >= 0.60 || c.height() < TerrainEngine.SEA_LEVEL) return NONE;
        switch (c.biome()) {
            case FOREST, FLOWER_FOREST, BIRCH_FOREST, DARK_FOREST, TAIGA, OLD_GROWTH_PINE_TAIGA,
                 GROVE, SHIELD, YOSEMITE_VALLEY -> { }
            default -> { return NONE; }
        }

        double elevation = c.height() - TerrainEngine.SEA_LEVEL;
        double shelter = (1 - smooth(0.31, 0.60, c.slope())) * (1 - smooth(180, 340, elevation))
            * (1 - smooth(0.18, 0.62, c.dryLandscape())) * (1 - smooth(0.35, 1, c.ecotone()));
        if (shelter <= 0) return NONE;

        // River and lake influence also extend over dry ground. No adjacent column probes.
        double shore = Math.max(c.riverInfluence(), Math.max(c.lakeShoreline(), c.lakeInfluence() * 0.75));
        double moisture = smooth(-0.16, 0.38, c.humidity());
        double temperate = smooth(-0.55, -0.12, c.temperature()) * (1 - smooth(0.36, 0.72, c.temperature()));
        double cool = smooth(-0.92, -0.58, c.temperature()) * (1 - smooth(-0.23, 0.14, c.temperature()));
        double wet = temperate * moisture * (0.19 + 0.81 * smooth(0.04, 0.82, shore))
            * (1 - smooth(0.14, 0.46, c.slope())) * (1 - smooth(75, 186, elevation));
        double drained = cool * (1 - smooth(0.08, 0.61, shore)) * (1 - smooth(0.29, 0.77, c.humidity()))
            * (0.73 + 0.27 * smooth(0.02, 0.21, c.slope()));
        if (wet + drained <= 0) return NONE;

        // World-space groves cross chunk boundaries. Two scales break up the margins.
        double stand = 0.72 * TerrainNoise.simplex(seed ^ GROVE_SALT, x, z, 178)
            + 0.28 * TerrainNoise.simplex(seed ^ (GROVE_SALT + 1), x, z, 61);
        double patch = 0.30 + 0.70 * smooth(-0.59, 0.48, stand);
        double scale = 0.50 * shelter * patch / Math.max(1, wet + drained);
        double alder = wet * scale;
        return new Weights(alder, Math.min(0.50 - alder, drained * scale));
    }

    private static double smooth(double low, double high, double value) {
        double t = Math.clamp((value - low) / (high - low), 0.0, 1.0);
        return t * t * (3 - 2 * t);
    }
}
