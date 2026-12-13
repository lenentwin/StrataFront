package dev.stratafront.trees;

import dev.stratafront.terrain.TerrainEngine;
import dev.stratafront.terrain.TerrainNoise;
import dev.stratafront.terrain.WoodlandBiomes;
import dev.stratafront.terrain.WoodlandBiomes.Weights;
import dev.stratafront.trees.TreeShapes.Wood;

/** A species choice on an existing wild-tree anchor, never a new planting opportunity. */
final class HabitatMix {
    private static final long DRAW_SALT = 0xA9E6720D58B36F47L;

    private HabitatMix() { }

    static Wood choose(long seed, int x, int z, TerrainEngine.Column column, Wood original) {
        if (original != Wood.OAK && original != Wood.BIRCH && original != Wood.SPRUCE) return original;
        Weights weights = weights(seed, x, z, column);
        if (weights == WoodlandBiomes.NONE) return original;
        // A single independent draw: no retries, no perturbation of age, variant or rotation.
        double roll = TerrainNoise.unit(TerrainNoise.hash(seed ^ DRAW_SALT, x, z));
        if (roll < weights.alder()) return Wood.ALDER;
        return roll < weights.alder() + weights.larch() ? Wood.LARCH : original;
    }

    static Weights weights(long seed, int x, int z, TerrainEngine.Column c) {
        return WoodlandBiomes.weights(seed, x, z, c);
    }
}
