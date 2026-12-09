package dev.stratafront.terrain;

import java.util.List;

/**
 * Self-contained geological cave generator module plugged into {@link TectonicCaveGenerator}.
 * Each feature owns its own parameters, chunk-level spatial culling, and column interval math.
 */
interface CaveFeature {
    /**
     * Pre-collects active spatial primitives intersecting [minX, maxX] x [minZ, maxZ].
     * Returning {@link #EMPTY_SLICE} tells {@link #sample} this chunk has no active primitives.
     * Returning {@code null} means the feature does not use chunk-level spatial culling.
     */
    default Object prepareChunk(int minX, int minZ, int maxX, int maxZ) {
        return null;
    }

    Object EMPTY_SLICE = new Object();

    void sample(List<TectonicCaveGenerator.Interval> output, int x, int z, double wx, double wz,
                TerrainEngine.Column surface, int bottom, int ceiling, double dryScale,
                double wallRough, Object prepared);
}
