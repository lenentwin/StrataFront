package dev.stratafront.client;

import dev.stratafront.terrain.BiomeKind;
import dev.stratafront.terrain.TerrainEngine;
import dev.stratafront.terrain.TerrainSettings;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;

/**
 * Pure-Java comparison logic for Atlas A02 split-screen world comparison:
 * preset/settings parameter diffing, split-divider geometry, dual async rendering
 * with immediate stale-revision cancellation, and split-raster composition.
 */
final class AtlasCompare {
    static final double MIN_SPLIT = 0.05;
    static final double MAX_SPLIT = 0.95;
    static final double DEFAULT_SPLIT = 0.50;
    static final int DIVIDER_GRAB_HALF_WIDTH = 6;

    private static final double EPSILON = 1e-6;

    private AtlasCompare() {}

    record Difference(AtlasParameter parameter, BiomeKind biome, double leftValue, double rightValue) {}

    record Pair(AtlasRaster.Raster left, AtlasRaster.Raster right) {}

    /** A ruler endpoint retains the sampled column and variant, not the whole rendered map. */
    record Hit(int ix, int iz, int blockX, int blockZ, TerrainEngine.Column cell, boolean rightSide, BiomeKind biome) {
        int surfaceY() {
            return AtlasRaster.surfaceY(cell);
        }

        int teleportY(TerrainEngine left, TerrainEngine right) {
            return AtlasRaster.teleportY(rightSide && right != null ? right : left, blockX, blockZ);
        }
    }

    /** Map-local GUI coordinates. The divider cuts the screen, not the lower-resolution raster. */
    static Hit pick(AtlasRaster.Raster left, AtlasRaster.Raster right, double split,
                    int width, int height, double x, double y) {
        if (!(x >= 0 && x < width && y >= 0 && y < height)) return null;
        AtlasRaster.View view = left.view();
        if (right != null && !view.equals(right.view())) return null;
        boolean onRight = right != null && x >= splitPixel(width, split);
        AtlasRaster.Raster visible = onRight ? right : left;
        // GUI hover is integral but click events are fractional. Sample the same texel for both.
        int ix = (int) ((Math.floor(x) + 0.5) * view.width() / width);
        int iy = (int) ((Math.floor(y) + 0.5) * view.height() / height);
        int iz = visible.sourceRow(ix, iy);
        if (iz < 0) return null;
        return new Hit(ix, iz, view.blockX(ix + 0.5), view.blockZ(iz + 0.5), visible.at(ix, iz),
            onRight, visible.biomeAt(ix, iz));
    }

    static double clampSplit(double fraction) {
        if (!Double.isFinite(fraction)) return DEFAULT_SPLIT;
        return Math.clamp(fraction, MIN_SPLIT, MAX_SPLIT);
    }

    static int splitPixel(int width, double fraction) {
        if (width <= 1) return 0;
        return Math.clamp((int) Math.round(width * clampSplit(fraction)), 1, width - 1);
    }

    static boolean nearDivider(double mouseX, int mapLeft, int mapWidth, double splitFraction) {
        if (mapWidth <= 2) return false;
        int dividerX = mapLeft + splitPixel(mapWidth, splitFraction);
        return Math.abs(mouseX - dividerX) <= DIVIDER_GRAB_HALF_WIDTH;
    }

    static double splitFromMouse(double mouseX, int mapLeft, int mapWidth) {
        if (mapWidth <= 0) return DEFAULT_SPLIT;
        return clampSplit((mouseX - mapLeft) / mapWidth);
    }

    /** Lists all user-facing Atlas parameters (including per-biome rules) where {@code left} and {@code right} differ. */
    static List<Difference> diff(TerrainSettings left, TerrainSettings right) {
        if (left == null || right == null || left.sameParametersAs(right)) {
            return List.of();
        }
        List<Difference> result = new ArrayList<>();
        for (AtlasParameter parameter : AtlasParameter.values()) {
            if (parameter.biomeSpecific()) {
                for (BiomeKind biome : BiomeKind.values()) {
                    if (biome == BiomeKind.DAPPLED_FOREST || parameter.inheritedFromShield(biome)) continue;
                    double a = parameter.read(left, biome);
                    double b = parameter.read(right, biome);
                    if (Math.abs(a - b) > EPSILON || parameter.woodlandWeight(biome) && (a > 0) != (b > 0)) {
                        result.add(new Difference(parameter, biome, a, b));
                    }
                }
            } else {
                double a = parameter.read(left, BiomeKind.PLAINS);
                double b = parameter.read(right, BiomeKind.PLAINS);
                if (Math.abs(a - b) > EPSILON) {
                    result.add(new Difference(parameter, null, a, b));
                }
            }
        }
        return List.copyOf(result);
    }

    static String formatNumber(double value) {
        if (!Double.isFinite(value)) return Double.toString(value);
        if (Math.abs(value - Math.rint(value)) < 1e-6 && Math.abs(value) < 1.0e12) {
            return Long.toString((long) Math.rint(value));
        }
        return BigDecimal.valueOf(value)
            .setScale(3, RoundingMode.HALF_UP)
            .stripTrailingZeros()
            .toPlainString();
    }

    /**
     * Renders both comparison variants for the exact same pinned {@link AtlasRaster.View}.
     * Aborts immediately and returns {@code null} if {@code canceled} becomes true during either pass.
     */
    static Pair renderPair(TerrainEngine leftTerrain, TerrainEngine rightTerrain,
                           AtlasRaster.View view, BooleanSupplier canceled) {
        if (canceled.getAsBoolean()) return null;
        AtlasRaster.Raster left = AtlasRaster.render(leftTerrain, view, canceled);
        if (left == null || canceled.getAsBoolean()) return null;
        AtlasRaster.Raster right = AtlasRaster.render(rightTerrain, view, canceled);
        if (right == null || canceled.getAsBoolean()) return null;
        return new Pair(left, right);
    }

    /** Instant layer recolorization for both comparison rasters without resampling columns. */
    static Pair recolorPair(Pair existing, TerrainEngine leftTerrain, TerrainEngine rightTerrain,
                            AtlasRaster.Layer newLayer) {
        return new Pair(
            AtlasRaster.recolor(existing.left(), leftTerrain, newLayer),
            AtlasRaster.recolor(existing.right(), rightTerrain, newLayer)
        );
    }

    /**
     * Composes a split-screen raster from two identically sized rasters at {@code splitFraction}
     * (left for {@code x < splitX}, right for {@code x >= splitX}), including a 1px crisp divider line.
     */
    static AtlasRaster.Raster composeSplit(AtlasRaster.Raster left, AtlasRaster.Raster right, double splitFraction) {
        AtlasRaster.View view = left.view();
        AtlasRaster.View rightView = right.view();
        if (!view.equals(rightView)) {
            throw new IllegalArgumentException("Comparison rasters must have identical views");
        }
        int w = view.width();
        int h = view.height();
        int splitX = splitPixel(w, splitFraction);
        int[] pixels = new int[w * h];
        int[] projectedRows = left.projectedRows() == null ? null : new int[w * h];
        int[] lp = left.pixels();
        int[] rp = right.pixels();
        for (int z = 0; z < h; z++) {
            int off = z * w;
            if (splitX > 0) System.arraycopy(lp, off, pixels, off, splitX);
            if (splitX < w) System.arraycopy(rp, off + splitX, pixels, off + splitX, w - splitX);
            if (projectedRows != null) {
                System.arraycopy(left.projectedRows(), off, projectedRows, off, splitX);
                System.arraycopy(right.projectedRows(), off + splitX, projectedRows, off + splitX, w - splitX);
            }
            if (w >= 4) {
                pixels[off + splitX] = 0xffe6e2d4;
                if (splitX > 0) pixels[off + splitX - 1] = 0xff152326;
            }
        }
        int stride = w + 1;
        TerrainEngine.Column[] columns = new TerrainEngine.Column[stride * (h + 1)];
        BiomeKind[] surfaceBiomes = left.surfaceBiomes() != null || right.surfaceBiomes() != null
            ? new BiomeKind[columns.length] : null;
        TerrainEngine.Column[] lc = left.columns();
        TerrainEngine.Column[] rc = right.columns();
        for (int z = 0; z <= h; z++) {
            int off = z * stride;
            for (int x = 0; x <= w; x++) {
                columns[off + x] = x < splitX ? lc[off + x] : rc[off + x];
                if (surfaceBiomes != null) {
                    surfaceBiomes[off + x] = (x < splitX ? left : right).biomeAt(x, z);
                }
            }
        }
        TerrainEngine.GeologicalProvince[] provinces = null;
        if (left.provinces() != null && right.provinces() != null) {
            provinces = new TerrainEngine.GeologicalProvince[stride * (h + 1)];
            TerrainEngine.GeologicalProvince[] lpr = left.provinces();
            TerrainEngine.GeologicalProvince[] rpr = right.provinces();
            for (int z = 0; z <= h; z++) {
                int off = z * stride;
                for (int x = 0; x <= w; x++) {
                    provinces[off + x] = x < splitX ? lpr[off + x] : rpr[off + x];
                }
            }
        }
        return new AtlasRaster.Raster(view, pixels, columns, provinces, projectedRows, surfaceBiomes);
    }
}
