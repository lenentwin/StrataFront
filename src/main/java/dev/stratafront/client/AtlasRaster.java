package dev.stratafront.client;

import dev.stratafront.terrain.TerrainEngine;
import java.util.function.BooleanSupplier;

final class AtlasRaster {
    enum Layer {
        BIOMES, HEIGHT, RIVERS, RELIEF_3D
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

    record Raster(View view, int[] pixels, TerrainEngine.Column[] columns) {
        TerrainEngine.Column at(int x, int z) {
            return columns[z * (view.width() + 1) + x];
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

    static Raster render(TerrainEngine terrain, View view, BooleanSupplier canceled) {
        int width = view.width();
        int height = view.height();
        int stride = width + 1;
        TerrainEngine.Column[] columns = new TerrainEngine.Column[stride * (height + 1)];
        for (int z = 0; z <= height; z++) {
            if (canceled.getAsBoolean()) return null;
            int bz = view.blockZ(z + 0.5);
            for (int x = 0; x <= width; x++) {
                columns[z * stride + x] = terrain.sample(view.blockX(x + 0.5), bz);
            }
        }
        int[] pixels = new int[width * height];
        if (view.layer() == Layer.RELIEF_3D) {
            render3D(pixels, columns, width, height, stride, view, terrain);
            return new Raster(view, pixels, columns);
        }
        for (int z = 0; z < height; z++) {
            for (int x = 0; x < width; x++) {
                TerrainEngine.Column c = columns[z * stride + x];
                int dx = columns[z * stride + x + 1].height() - c.height();
                int dz = columns[(z + 1) * stride + x].height() - c.height();
                pixels[z * width + x] = color(c, dx, dz, view);
            }
        }
        return new Raster(view, pixels, columns);
    }

    /** Back-to-front tilted 3D relief projection with sky gradient, atmospheric haze, snow & volcano calderas. */
    private static void render3D(int[] pixels, TerrainEngine.Column[] columns, int width, int height,
                                 int stride, View view, TerrainEngine terrain) {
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
                    int base = c.biome().color();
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
                    pixels[py * width + x] = (py - topRow <= 1) ? litTop : litSide;
                }
            }
        }
    }

    private static int color(TerrainEngine.Column c, int dx, int dz, View view) {
        int y = c.height();
        double shadow = Math.clamp((dx + dz * 0.85) / view.step() * 0.48, -0.37, 0.36);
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
            case BIOMES -> color = blend(c.biome().color(), SNOW, Math.max(0, y - 740) / 930.0);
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

    private static int blend(int from, int to, double weight) {
        double t = Math.clamp(weight, 0, 1);
        int r = (int) Math.round(((from >> 16) & 255) * (1 - t) + ((to >> 16) & 255) * t);
        int g = (int) Math.round(((from >> 8) & 255) * (1 - t) + ((to >> 8) & 255) * t);
        int b = (int) Math.round((from & 255) * (1 - t) + (to & 255) * t);
        return r << 16 | g << 8 | b;
    }
}
