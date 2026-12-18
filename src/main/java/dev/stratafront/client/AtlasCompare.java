package dev.stratafront.client;

import dev.stratafront.terrain.BiomeKind;
import dev.stratafront.terrain.TerrainEngine;
import dev.stratafront.terrain.TerrainSettings;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;

final class AtlasCompare {
    static final double MIN_SPLIT = 0.05;
    static final double MAX_SPLIT = 0.95;
    static final double DEFAULT_SPLIT = 0.5;
    static final int DIVIDER_GRAB_HALF_WIDTH = 6;
    static final double EPSILON = 1.0E-6;

    private AtlasCompare() {
    }

    static AtlasCompare.Hit pick(AtlasRaster.Raster left, AtlasRaster.Raster right, double split, int width, int height, double x, double y) {
        if (x >= 0.0 && x < width && y >= 0.0 && y < height) {
            AtlasRaster.View view = left.view();
            if (right != null && !view.equals(right.view())) {
                return null;
            }

            boolean onRight = right != null && x >= splitPixel(width, split);
            AtlasRaster.Raster visible = onRight ? right : left;
            int ix = (int)((Math.floor(x) + 0.5) * view.width() / width);
            int iy = (int)((Math.floor(y) + 0.5) * view.height() / height);
            int iz = visible.sourceRow(ix, iy);
            return iz < 0
                ? null
                : new AtlasCompare.Hit(ix, iz, view.blockX(ix + 0.5), view.blockZ(iz + 0.5), visible.at(ix, iz), onRight, visible.biomeAt(ix, iz));
        } else {
            return null;
        }
    }

    static double clampSplit(double fraction) {
        return !Double.isFinite(fraction) ? 0.5 : Math.clamp(fraction, 0.05, 0.95);
    }

    static int splitPixel(int width, double fraction) {
        return width <= 1 ? 0 : Math.clamp((int)Math.round(width * clampSplit(fraction)), 1, width - 1);
    }

    static boolean nearDivider(double mouseX, int mapLeft, int mapWidth, double splitFraction) {
        if (mapWidth <= 2) {
            return false;
        }

        int dividerX = mapLeft + splitPixel(mapWidth, splitFraction);
        return Math.abs(mouseX - dividerX) <= 6.0;
    }

    static double splitFromMouse(double mouseX, int mapLeft, int mapWidth) {
        return mapWidth <= 0 ? 0.5 : clampSplit((mouseX - mapLeft) / mapWidth);
    }

    static List<AtlasCompare.Difference> diff(TerrainSettings left, TerrainSettings right) {
        if (left != null && right != null && !left.sameParametersAs(right)) {
            List<AtlasCompare.Difference> result = new ArrayList<>();

            for (AtlasParameter parameter : AtlasParameter.values()) {
                if (!parameter.biomeSpecific()) {
                    double a = parameter.read(left, BiomeKind.PLAINS);
                    double b = parameter.read(right, BiomeKind.PLAINS);
                    if (valueDiffers(parameter, null, a, b)) {
                        result.add(new AtlasCompare.Difference(parameter, null, a, b));
                    }
                } else {
                    for (BiomeKind biome : BiomeKind.values()) {
                        if (biome != BiomeKind.DAPPLED_FOREST && !parameter.inheritedFromShield(biome)) {
                            double a = parameter.read(left, biome);
                            double b = parameter.read(right, biome);
                            if (valueDiffers(parameter, biome, a, b)) {
                                result.add(new AtlasCompare.Difference(parameter, biome, a, b));
                            }
                        }
                    }
                }
            }

            return List.copyOf(result);
        } else {
            return List.of();
        }
    }

    static boolean differsFromBaseline(AtlasParameter parameter, BiomeKind biome, TerrainSettings current, TerrainSettings baseline) {
        if (parameter == null || current == null || baseline == null) {
            return false;
        } else if (!parameter.biomeSpecific()) {
            double a = parameter.read(current, BiomeKind.PLAINS);
            double b = parameter.read(baseline, BiomeKind.PLAINS);
            return valueDiffers(parameter, null, a, b);
        } else if (biome == null || biome == BiomeKind.DAPPLED_FOREST || parameter.inheritedFromShield(biome)) {
            return false;
        } else {
            double a = parameter.read(current, biome);
            double b = parameter.read(baseline, biome);
            return valueDiffers(parameter, biome, a, b);
        }
    }

    private static boolean valueDiffers(AtlasParameter parameter, BiomeKind biome, double a, double b) {
        if (biome != null && parameter.woodlandWeight(biome)) {
            return (a > 0.0) != (b > 0.0);
        }
        return Math.abs(a - b) > EPSILON;
    }

    static String formatNumber(double value) {
        if (!Double.isFinite(value)) {
            return Double.toString(value);
        } else {
            return Math.abs(value - Math.rint(value)) < 1.0E-6 && Math.abs(value) < 1.0E12
                ? Long.toString((long)Math.rint(value))
                : BigDecimal.valueOf(value).setScale(3, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString();
        }
    }

    static AtlasCompare.Pair renderPair(TerrainEngine leftTerrain, TerrainEngine rightTerrain, AtlasRaster.View view, BooleanSupplier canceled) {
        if (canceled.getAsBoolean()) {
            return null;
        } else {
            AtlasRaster.Raster left = AtlasRaster.render(leftTerrain, view, canceled);
            if (left != null && !canceled.getAsBoolean()) {
                AtlasRaster.Raster right = AtlasRaster.render(rightTerrain, view, canceled);
                return right != null && !canceled.getAsBoolean() ? new AtlasCompare.Pair(left, right) : null;
            } else {
                return null;
            }
        }
    }

    static AtlasCompare.Pair recolorPair(AtlasCompare.Pair existing, TerrainEngine leftTerrain, TerrainEngine rightTerrain, AtlasRaster.Layer newLayer) {
        return new AtlasCompare.Pair(AtlasRaster.recolor(existing.left(), leftTerrain, newLayer), AtlasRaster.recolor(existing.right(), rightTerrain, newLayer));
    }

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
            if (splitX > 0) {
                System.arraycopy(lp, off, pixels, off, splitX);
            }

            if (splitX < w) {
                System.arraycopy(rp, off + splitX, pixels, off + splitX, w - splitX);
            }

            if (projectedRows != null) {
                System.arraycopy(left.projectedRows(), off, projectedRows, off, splitX);
                System.arraycopy(right.projectedRows(), off + splitX, projectedRows, off + splitX, w - splitX);
            }

            if (w >= 4) {
                pixels[off + splitX] = -1645868;
                if (splitX > 0) {
                    pixels[off + splitX - 1] = -15391962;
                }
            }
        }

        int stride = w + 1;
        TerrainEngine.Column[] columns = new TerrainEngine.Column[stride * (h + 1)];
        BiomeKind[] surfaceBiomes = left.surfaceBiomes() == null && right.surfaceBiomes() == null ? null : new BiomeKind[columns.length];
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

        AtlasThematic.Entry[] entries = null;
        if (left.thematicEntries() != null || right.thematicEntries() != null) {
            entries = new AtlasThematic.Entry[w * h];

            for (int z = 0; z < h; z++) {
                for (int x = 0; x < w; x++) {
                    entries[z * w + x] = (x < splitX ? left : right).thematicAt(x, z);
                }
            }
        }

        return new AtlasRaster.Raster(view, pixels, columns, provinces, projectedRows, surfaceBiomes, entries);
    }

    record Difference(AtlasParameter parameter, BiomeKind biome, double leftValue, double rightValue) {
    }

    record Hit(int ix, int iz, int blockX, int blockZ, TerrainEngine.Column cell, boolean rightSide, BiomeKind biome) {
        int surfaceY() {
            return AtlasRaster.surfaceY(this.cell);
        }

        int teleportY(TerrainEngine left, TerrainEngine right) {
            return AtlasRaster.teleportY(this.rightSide && right != null ? right : left, this.blockX, this.blockZ);
        }
    }

    record Pair(AtlasRaster.Raster left, AtlasRaster.Raster right) {
    }
}
