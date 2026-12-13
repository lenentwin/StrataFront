package dev.stratafront.client;

import dev.stratafront.terrain.BiomeKind;
import dev.stratafront.terrain.TectonicCaveGenerator;
import dev.stratafront.terrain.TerrainEngine;
import java.util.Objects;
import java.util.function.BooleanSupplier;

/**
 * Forecast only, not a block query. The legend must say that entrances, decorations
 * and structures are omitted. Also excludes post-carving supports, coastal cliffs,
 * alpine waterfall basins, ores and later fluid/ice updates.
 *
 * One complete side of a 2D ruler. Each bit reports presence in a vertical bin:
 * render mixed fluid bins distinctly instead of implying a continuous pool.
 */
final class AtlasSection {
    static final int SKY = 1, ROCK = 2, CAVITY = 4, WATER = 8, LAVA = 16, ICE = 32;
    static final int MAX_WIDTH = 160, MAX_ROWS = 128;
    private static final int MAX_HEIGHT = 6144; // Tallest supported Atlas tier, never scan an arbitrary dimension.

    private final int[] x, z;
    private final int minY, maxY, rows;
    private final byte[] cells;

    private AtlasSection(Request input, int minY, int maxY) {
        this.x = input.x;
        this.z = input.z;
        this.minY = minY;
        this.maxY = maxY;
        this.rows = Math.min(MAX_ROWS, maxY - minY + 1);
        this.cells = new byte[width() * rows];
    }

    int width() { return x.length; }
    int rows() { return rows; }
    int blockX(int i) { return x[i]; }
    int blockZ(int i) { return z[i]; }
    int minY() { return minY; }
    int maxY() { return maxY; }

    /** Row zero is highest. Both ends are inclusive and adjacent rows never share a block. */
    int topY(int row) { return maxY - row * (maxY - minY + 1) / rows; }
    int bottomY(int row) { return topY(row + 1) + 1; }

    int mask(int i, int row) {
        return cells[Objects.checkIndex(row, rows) * width() + Objects.checkIndex(i, width())];
    }

    /** Only immutable sampled columns, world positions and their original preview engine. No UI or raster. */
    static final class Request {
        private final TerrainEngine terrain;
        private final int[] x, z;
        private final TerrainEngine.Column[] surface;

        private Request(TerrainEngine terrain, int size) {
            this.terrain = terrain;
            x = new int[size];
            z = new int[size];
            surface = new TerrainEngine.Column[size];
        }
    }

    /** Capture on the client after both clicks, using the raster and engine from the SAME finished revision. */
    static Request capture(AtlasRaster.Raster raster, AtlasCompare.Hit start, AtlasCompare.Hit end,
                           TerrainEngine terrain) {
        if (raster == null || terrain == null) return null;
        var view = raster.view();
        var path = AtlasProfile.path(view, start, end);
        if (path == null) return null;
        int n = Math.min(MAX_WIDTH, path.size());
        var input = new Request(terrain, n);
        for (int i = 0; i < n; i++) {
            // Select actual ruler samples (including both ends), not interpolated world positions.
            int k = n == 1 ? 0 : (i * (path.size() - 1) + (n - 1) / 2) / (n - 1);
            int ix = path.ix(k), iz = path.iz(k);
            var col = raster.at(ix, iz);
            if (col == null) return null;
            input.x[i] = view.blockX(ix + 0.5);
            input.z[i] = view.blockZ(iz + 0.5);
            input.surface[i] = col;
        }
        return input;
    }

    /** Worker only. A stale revision must never publish a partial image. */
    static AtlasSection compute(Request input, BooleanSupplier canceled) {
        if (input == null || canceled.getAsBoolean()) return null;
        var terrain = input.terrain;
        var bounds = terrain.bounds();
        int n = input.surface.length;
        int[] lava = new int[n];
        int top = bounds.minY();
        boolean calderaHidden = terrain.settings().rule(BiomeKind.VOLCANIC_CALDERA).weight() == 0;
        for (int i = 0; i < n; i++) {
            if (canceled.getAsBoolean()) return null;
            var col = input.surface[i];
            boolean crater = col.biome() == BiomeKind.VOLCANIC_CALDERA
                || (calderaHidden && col.waterLevel() <= col.height());
            lava[i] = crater ? terrain.volcanoActiveLavaY(input.x[i], input.z[i]) : TerrainEngine.NO_WATER;
            top = Math.max(top, Math.max(lava[i], AtlasRaster.surfaceY(col)));
        }
        top = Math.min(top, bounds.maxY() - 1);
        if ((long) top - bounds.minY() >= MAX_HEIGHT) return null;

        var result = new AtlasSection(input, bounds.minY(), top);
        var zones = terrain.settings().caves().zones();
        for (int i = 0; i < n; i++) {
            if (canceled.getAsBoolean()) return null;
            var col = input.surface[i];
            // Use the engine's full cave feature set (including sea caves), once per selected column.
            var cave = terrain.caves().sample(input.x[i], input.z[i], col);
            boolean glacial = cave.hasKind(TectonicCaveGenerator.KIND_GLACIAL)
                || (zones.enabled() && col.temperature() <= zones.coldThreshold()
                    && col.height() - bounds.seaLevel() >= zones.alpineRelief());
            for (int row = 0; row < result.rows; row++) {
                int bits = 0;
                int low = result.bottomY(row);
                for (int y = result.topY(row); y >= low; y--) {
                    if ((y & 63) == 0 && canceled.getAsBoolean()) return null;
                    bits |= material(col, cave, lava[i], glacial, y);
                }
                result.cells[row * n + i] = (byte) bits;
            }
        }
        return canceled.getAsBoolean() ? null : result;
    }

    /** ColumnBlocks priority without block states: caps, independent river vaults, then tectonic voids. */
    static int material(TerrainEngine.Column col, TectonicCaveGenerator.Column cave,
                        int lavaCap, boolean glacial, int y) {
        if (y > col.height()) {
            if (y <= lavaCap) return LAVA;
            return y <= col.waterLevel() ? WATER : SKY;
        }
        var river = col.underground();
        if (river.present() && y > river.bed() && y <= river.ceiling()) {
            return y <= river.water() ? WATER : CAVITY;
        }
        // Tectonic voids already start at bounds.minY + 8. Pillars and all crusts stay solid.
        return switch (cave.at(y)) {
            case TectonicCaveGenerator.AIR -> CAVITY;
            case TectonicCaveGenerator.WATER -> glacial && y == cave.waterSurfaceAt(y) ? ICE : WATER;
            case TectonicCaveGenerator.LAVA -> LAVA;
            default -> ROCK;
        };
    }
}
