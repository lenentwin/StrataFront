package dev.stratafront.client;

import dev.stratafront.terrain.TerrainEngine;
import dev.stratafront.terrain.BiomeKind;
import dev.stratafront.world.StrataHeightBypass;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import java.util.stream.IntStream;

final class AtlasRaster {
    enum Layer {
        BIOMES, HEIGHT, RIVERS, WATER_DEPTH, SLOPE, PROVINCES, RELIEF_3D
    }

    record View(double x, double z, double span, int width, int height, Layer layer) {
        double step() {
            return span / width;
        }

        int blockX(double pixel) {
            return (int) Math.round(x + (pixel - width * 0.5) * step());
        }

        int blockZ(double pixel) {
            return (int) Math.round(z + (pixel - height * 0.5) * step());
        }
    }

    record Raster(View view, int[] pixels, TerrainEngine.Column[] columns,
                  TerrainEngine.GeologicalProvince[] provinces, int[] projectedRows, BiomeKind[] surfaceBiomes) {
        Raster(View view, int[] pixels, TerrainEngine.Column[] columns,
               TerrainEngine.GeologicalProvince[] provinces, int[] projectedRows) {
            this(view, pixels, columns, provinces, projectedRows, null);
        }

        TerrainEngine.Column at(int x, int z) {
            return columns[z * (view.width() + 1) + x];
        }

        BiomeKind biomeAt(int x, int z) {
            int i = z * (view.width() + 1) + x;
            return surfaceBiomes == null ? columns[i].biome() : surfaceBiomes[i];
        }

        /** The last painted column wins. On tilted maps a zero entry means sky. */
        int sourceRow(int x, int y) {
            return projectedRows == null ? y : projectedRows[y * view.width() + x] - 1;
        }

        TerrainEngine.GeologicalProvince provinceAt(int x, int z) {
            return provinces == null ? null : provinces[z * (view.width() + 1) + x];
        }
    }

    private static final int LOW = 0x7d9168;
    private static final int HIGHLAND = 0x927c63;
    private static final int ALPINE = 0xd9d8bd;
    private static final int SNOW = 0xf0f0eb;
    private static final int OCEAN_DEPTH = 0x163750;
    private static final int OCEAN_SHALLOW = 0x4d8c98;
    private static final int RIVER = 0x76dce2;
    private static final int LAKE = 0x5baea3;

    static double horizontalDistance(int x1, int z1, int x2, int z2) {
        return Math.hypot((double) x2 - x1, (double) z2 - z1);
    }

    static String formatTeleportCommand(int x, int y, int z) {
        return "/tp @s " + x + " " + y + " " + z;
    }

    static int teleportY(TerrainEngine terrain, int x, int z) {
        var c = terrain.sample(x, z);
        int surface = surfaceY(c);
        if (c.biome() == BiomeKind.VOLCANIC_CALDERA
                || terrain.settings().rule(BiomeKind.VOLCANIC_CALDERA).weight() == 0) {
            surface = Math.max(surface, terrain.volcanoActiveLavaY(x, z));
        }
        return Math.min(surface + 1, terrain.bounds().maxY() - 2);
    }

    static int surfaceY(TerrainEngine.Column c) {
        return Math.max(c.height(), c.waterLevel());
    }

    static int centerLimit(double extent) {
        return (int) Math.max(0, StrataHeightBypass.SPAWN_LIMIT - Math.ceil(extent / 2));
    }

    static double clampCenter(double position, double extent) {
        double max = centerLimit(extent);
        return Math.clamp(position, -max, max);
    }

    record Ticks(int first, int last, int count) {}

    // Clip the parameter interval before emitting GUI quads. A long ruler can span
    // millions of off-screen pixels after zooming, even when both ends are invisible.
    static Ticks visibleTicks(int x0, int y0, int x1, int y1, int left, int top, int width, int height) {
        double dx = (double) x1 - x0, dy = (double) y1 - y0;
        int count = Math.max(1, (int) Math.ceil(Math.hypot(dx, dy) / 4));
        double start = 0, end = 1;
        if (dx != 0) {
            double a = (left - x0) / dx, b = (left + width - x0) / dx;
            start = Math.max(start, Math.min(a, b));
            end = Math.min(end, Math.max(a, b));
        } else if (x0 < left || x0 > left + width) return new Ticks(1, 0, count);
        if (dy != 0) {
            double a = (top - y0) / dy, b = (top + height - y0) / dy;
            start = Math.max(start, Math.min(a, b));
            end = Math.min(end, Math.max(a, b));
        } else if (y0 < top || y0 > top + height) return new Ticks(1, 0, count);
        // Include dashes exactly on the clip edge despite the division above rounding by one ulp.
        return new Ticks((int) Math.ceil(Math.nextDown(start * count)),
            (int) Math.floor(Math.nextUp(end * count)), count);
    }

    static int slopeDegrees(double slope) {
        return (int) Math.round(Math.toDegrees(Math.atan(Math.max(0.0, slope))));
    }

    static String provinceKey(TerrainEngine.GeologicalProvince province) {
        return "province." + province.name().toLowerCase(Locale.ROOT);
    }

    static Raster render(TerrainEngine terrain, View view, BooleanSupplier canceled) {
        int width = view.width();
        int height = view.height();
        int stride = width + 1;
        TerrainEngine.Column[] columns = new TerrainEngine.Column[stride * (height + 1)];
        // A late habitat must not rewrite terrain columns. Cache it once per sample so both
        // projections, picking and instant recolors describe the very same surface.
        BiomeKind[] surfaceBiomes = terrain.settings().woodlandBiomesEnabled()
            ? new BiomeKind[columns.length] : null;
        TerrainEngine.GeologicalProvince[] provinces =
            view.layer() == Layer.PROVINCES ? new TerrainEngine.GeologicalProvince[stride * (height + 1)] : null;
        AtomicBoolean aborted = new AtomicBoolean(false);
        IntStream.rangeClosed(0, height).parallel().forEach(z -> {
            if (aborted.get() || canceled.getAsBoolean()) {
                aborted.set(true);
                return;
            }
            int bz = view.blockZ(z + 0.5);
            int rowOff = z * stride;
            for (int x = 0; x <= width; x++) {
                if ((x & 31) == 0 && (aborted.get() || canceled.getAsBoolean())) {
                    aborted.set(true);
                    return;
                }
                int bx = view.blockX(x + 0.5);
                int i = rowOff + x;
                columns[i] = terrain.sample(bx, bz);
                if (surfaceBiomes != null) surfaceBiomes[i] = terrain.surfaceBiome(bx, bz, columns[i]);
                if (provinces != null) {
                    provinces[rowOff + x] = terrain.geologicalProvinceAt(bx, bz);
                }
            }
        });
        if (aborted.get() || canceled.getAsBoolean()) return null;
        return shade(terrain, view, columns, provinces, surfaceBiomes, canceled);
    }

    /** Instant layer re-colorization reusing already-sampled columns from the current map viewport. */
    static Raster recolor(Raster existing, TerrainEngine terrain, Layer newLayer) {
        View old = existing.view();
        View next = new View(old.x(), old.z(), old.span(), old.width(), old.height(), newLayer);
        TerrainEngine.GeologicalProvince[] provinces = existing.provinces();
        if (newLayer == Layer.PROVINCES && provinces == null) {
            int width = next.width();
            int height = next.height();
            int stride = width + 1;
            provinces = new TerrainEngine.GeologicalProvince[stride * (height + 1)];
            TerrainEngine.GeologicalProvince[] outProv = provinces;
            IntStream.rangeClosed(0, height).parallel().forEach(z -> {
                int bz = next.blockZ(z + 0.5);
                int rowOff = z * stride;
                for (int x = 0; x <= width; x++) {
                    outProv[rowOff + x] = terrain.geologicalProvinceAt(next.blockX(x + 0.5), bz);
                }
            });
        } else if (newLayer != Layer.PROVINCES) {
            provinces = null;
        }
        return shade(terrain, next, existing.columns(), provinces, existing.surfaceBiomes(), () -> false);
    }

    private static Raster shade(TerrainEngine terrain, View view, TerrainEngine.Column[] columns,
                                TerrainEngine.GeologicalProvince[] provinces, BiomeKind[] surfaceBiomes,
                                BooleanSupplier canceled) {
        int width = view.width();
        int height = view.height();
        int stride = width + 1;
        int[] pixels = new int[width * height];
        if (view.layer() == Layer.RELIEF_3D) {
            int[] projectedRows = new int[pixels.length];
            render3D(pixels, projectedRows, columns, surfaceBiomes, width, height, stride, view, terrain);
            return new Raster(view, pixels, columns, null, projectedRows, surfaceBiomes);
        }
        for (int z = 0; z < height; z++) {
            if ((z & 15) == 0 && canceled.getAsBoolean()) return null;
            int rowOff = z * stride;
            int pixOff = z * width;
            for (int x = 0; x < width; x++) {
                TerrainEngine.Column c = columns[rowOff + x];
                TerrainEngine.Column cx = columns[rowOff + x + 1];
                TerrainEngine.Column cz = columns[rowOff + stride + x];
                int dx = cx.height() - c.height();
                int dz = cz.height() - c.height();
                if (provinces != null) {
                    TerrainEngine.GeologicalProvince p = provinces[rowOff + x];
                    boolean border = p != provinces[rowOff + x + 1] || p != provinces[rowOff + stride + x];
                    pixels[pixOff + x] = provinceColor(c, p, border, dx, dz, view);
                } else if (view.layer() == Layer.WATER_DEPTH) {
                    double shadow = Math.clamp((dx + dz * 0.85) / Math.max(1.0, view.step()) * 0.48, -0.37, 0.36);
                    pixels[pixOff + x] = waterDepthColor(c, cx, cz, shadow);
                } else {
                    BiomeKind biome = surfaceBiomes == null ? c.biome() : surfaceBiomes[rowOff + x];
                    pixels[pixOff + x] = color(c, biome, dx, dz, view);
                }
            }
        }
        return new Raster(view, pixels, columns, provinces, null, surfaceBiomes);
    }

    /** Back-to-front tilted 3D relief projection with sky gradient, atmospheric haze, snow & volcano calderas. */
    private static void render3D(int[] pixels, int[] projectedRows, TerrainEngine.Column[] columns,
                                 BiomeKind[] surfaceBiomes, int width, int height, int stride, View view,
                                 TerrainEngine terrain) {
        int skyTop = 0x3b6ea5;
        int skyHorizon = 0xb8d4e8;
        for (int py = 0; py < height; py++) {
            int rowCol = 0xff000000 | blend(skyTop, skyHorizon, Math.pow((double) py / Math.max(1, height - 1), 0.75));
            int rowOff = py * width;
            for (int px = 0; px < width; px++) {
                pixels[rowOff + px] = rowCol;
            }
        }
        double maxElev = Math.max(420.0, Math.min(2600.0, terrain.bounds().maxY() * 0.72));
        double vertPixels = height * 0.44;
        double groundTop = height * 0.24;
        double groundSpan = height * 0.76;
        for (int z = 0; z < height; z++) {
            double depthT = (double) z / Math.max(1, height - 1);
            double haze = Math.pow(1.0 - depthT, 1.8) * 0.52;
            int baseRow = (int) Math.round(groundTop + depthT * groundSpan);
            int rowFloor = Math.min(height - 1, baseRow + 2);
            for (int x = 0; x < width; x++) {
                TerrainEngine.Column c = columns[z * stride + x];
                int dx = columns[z * stride + x + 1].height() - c.height();
                int dz = columns[(z + 1) * stride + x].height() - c.height();
                double shadow = Math.clamp((dx * 0.85 + dz * 0.55) / Math.max(1.0, view.step()) * 0.52, -0.42, 0.38);
                int y = c.height();
                boolean wet = c.waterLevel() > y;
                int surfY = wet ? c.waterLevel() : y;
                int topColor;
                int sideColor;
                if (wet) {
                    boolean ocean = c.waterLevel() == TerrainEngine.SEA_LEVEL && c.riverInfluence() < 0.32;
                    topColor = ocean
                        ? blend(OCEAN_SHALLOW, OCEAN_DEPTH, (c.waterLevel() - y) / 90.0)
                        : (c.lake() ? LAKE : RIVER);
                    sideColor = blend(topColor, 0x0f2536, 0.35);
                } else {
                    int base = (surfaceBiomes == null ? c.biome() : surfaceBiomes[z * stride + x]).color();
                    if (y > 460) {
                        base = blend(base, SNOW, Math.clamp((y - 460.0) / 360.0, 0.0, 0.92));
                    } else if (c.slope() > 0.42) {
                        base = blend(base, 0x8a8982, Math.clamp((c.slope() - 0.42) * 1.4, 0.0, 0.78));
                    }
                    topColor = shadow >= 0 ? blend(base, 0xfff2d6, shadow) : blend(base, 0x162436, -shadow);
                    sideColor = blend(topColor, 0x262b30, 0.38);
                }
                int litTop = 0xff000000 | blend(topColor, skyHorizon, haze);
                int litSide = 0xff000000 | blend(sideColor, skyHorizon, haze);
                double elevNorm = Math.clamp((surfY - TerrainEngine.SEA_LEVEL) / maxElev, -0.05, 1.35);
                int topRow = Math.clamp(baseRow - (int) Math.round(elevNorm * vertPixels), 0, height - 1);
                for (int py = topRow; py <= rowFloor; py++) {
                    int pixel = py * width + x;
                    pixels[pixel] = (py - topRow <= 1) ? litTop : litSide;
                    projectedRows[pixel] = z + 1;
                }
            }
        }
    }

    private static int provinceColor(TerrainEngine.Column c, TerrainEngine.GeologicalProvince province,
                                     boolean border, int dx, int dz, View view) {
        int base = switch (province) {
            case ALPINE_GRANITE -> 0x8d99ae;
            case DOLOMITE_LIMESTONE -> 0xe5dfc5;
            case RED_OROGEN -> 0xc86d51;
            case BASALT_SHIELD -> 0x4f5675;
            case SLATE_HIGHLANDS -> 0x52796f;
        };
        int y = c.height();
        if (c.waterLevel() > y) {
            int tinted = blend(base, 0x10283c, 0.74);
            if (border) tinted = blend(tinted, 0x09141d, 0.35);
            return 0xff000000 | tinted;
        }
        double shadow = Math.clamp((dx + dz * 0.85) / Math.max(1.0, view.step()) * 0.46, -0.35, 0.34);
        int shaded = shadow >= 0 ? blend(base, 0xfff4d8, shadow) : blend(base, 0x122230, -shadow);
        if (border) shaded = blend(shaded, 0x11191d, 0.36);
        return 0xff000000 | shaded;
    }

    private static int color(TerrainEngine.Column c, BiomeKind biome, int dx, int dz, View view) {
        int y = c.height();
        double shadow = Math.clamp((dx + dz * 0.85) / Math.max(1.0, view.step()) * 0.48, -0.37, 0.36);
        if (view.layer() == Layer.SLOPE) {
            return slopeColor(c, shadow);
        }
        int color;
        if (c.waterLevel() > y) {
            boolean ocean = c.waterLevel() == TerrainEngine.SEA_LEVEL && c.riverInfluence() < 0.32;
            color = c.lake() ? blend(LAKE, 0x28586e, (c.waterLevel() - y) / 24.0) :
                ocean ? blend(OCEAN_SHALLOW, OCEAN_DEPTH, (c.waterLevel() - y) / 86.0) :
                    blend(RIVER, OCEAN_SHALLOW, (c.waterLevel() - y) / 34.0);
            if (c.waterfall()) color = blend(RIVER, 0xd8f7ed, 0.72);
            if (view.layer() != Layer.RIVERS) color = blend(color, 0x357c9f, 0.4);
            return 0xff000000 | color;
        }
        switch (view.layer()) {
            case BIOMES -> color = blend(biome.color(), SNOW, Math.max(0, y - 740) / 930.0);
            case HEIGHT -> {
                if (y < 310) color = blend(LOW, HIGHLAND, (y - 63) / 247.0);
                else if (y < 810) color = blend(HIGHLAND, ALPINE, (y - 310) / 500.0);
                else color = blend(ALPINE, SNOW, (y - 810) / 690.0);
                int contour = y / 100;
                if (contour > 0 && ((y + dx) / 100 > contour || (y + dz) / 100 > contour)) shadow -= 0.11;
            }
            case RIVERS -> color = blend(blend(0x283b3c, 0xa09d87, (y - 60) / 1350.0),
                0x4c949c, c.riverInfluence() * 0.7);
            default -> throw new AssertionError(view.layer());
        }
        return 0xff000000 | (shadow >= 0 ? blend(color, 0xfff0cc, shadow) : blend(color, 0x12283b, -shadow));
    }

    private static int waterDepthColor(TerrainEngine.Column c, TerrainEngine.Column cx,
                                       TerrainEngine.Column cz, double shadow) {
        int y = c.height();
        if (c.waterLevel() <= y) {
            int land = blend(0x3a4339, 0x7b8072, (y - 63.0) / 950.0);
            double s = shadow * 0.55;
            return 0xff000000 | (s >= 0 ? blend(land, 0xe8e4d8, s) : blend(land, 0x151e20, -s));
        }
        int depth = c.waterLevel() - y;
        int bathy;
        if (depth <= 4) {
            bathy = blend(0x9bf5ea, 0x3ec2cc, depth / 4.0);
        } else if (depth <= 20) {
            bathy = blend(0x3ec2cc, 0x1e6e9e, (depth - 4.0) / 16.0);
        } else if (depth <= 65) {
            bathy = blend(0x1e6e9e, 0x0f2f5c, (depth - 20.0) / 45.0);
        } else {
            bathy = blend(0x0f2f5c, 0x061024, (depth - 65.0) / 70.0);
        }
        if (c.waterfall()) {
            bathy = blend(bathy, 0xe8fffa, 0.70);
        } else {
            int depthX = cx.waterLevel() > cx.height() ? cx.waterLevel() - cx.height() : 0;
            int depthZ = cz.waterLevel() > cz.height() ? cz.waterLevel() - cz.height() : 0;
            int band = depth / 15;
            if ((depthX > 0 && depthX / 15 != band) || (depthZ > 0 && depthZ / 15 != band)) {
                bathy = blend(bathy, 0xffffff, 0.16);
            }
        }
        return 0xff000000 | bathy;
    }

    private static int slopeColor(TerrainEngine.Column c, double shadow) {
        if (c.waterLevel() > c.height()) {
            int depth = c.waterLevel() - c.height();
            return 0xff000000 | blend(0x274c61, 0x142838, depth / 60.0);
        }
        double s = Math.max(0.0, c.slope());
        int ramp;
        if (s < 0.25) {
            ramp = blend(0x2d6a4f, 0x74c69d, s / 0.25);
        } else if (s < 0.50) {
            ramp = blend(0x95d5b2, 0xe9c46a, (s - 0.25) / 0.25);
        } else if (s < 0.85) {
            ramp = blend(0xe9c46a, 0xe76f51, (s - 0.50) / 0.35);
        } else {
            ramp = blend(0xe76f51, 0x9b2226, (s - 0.85) / 0.65);
        }
        double lit = shadow * 0.40;
        return 0xff000000 | (lit >= 0 ? blend(ramp, 0xfff4d6, lit) : blend(ramp, 0x161f29, -lit));
    }

    private static int blend(int from, int to, double weight) {
        double t = Math.clamp(weight, 0, 1);
        int r = (int) Math.round(((from >> 16) & 255) * (1 - t) + ((to >> 16) & 255) * t);
        int g = (int) Math.round(((from >> 8) & 255) * (1 - t) + ((to >> 8) & 255) * t);
        int b = (int) Math.round((from & 255) * (1 - t) + (to & 255) * t);
        return r << 16 | g << 8 | b;
    }
}
