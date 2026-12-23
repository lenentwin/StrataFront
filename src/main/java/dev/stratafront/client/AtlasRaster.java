package dev.stratafront.client;

import dev.stratafront.terrain.BiomeKind;
import dev.stratafront.terrain.MarineHabitat;
import dev.stratafront.terrain.RegionalHabitat;
import dev.stratafront.terrain.TerrainEngine;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.IntConsumer;

final class AtlasRaster {
    private static final int ATLAS_THREADS = Math.max(2, Math.min(8, Runtime.getRuntime().availableProcessors() - 1));
    private static final int SAMPLE_TILE = 32;
    private static final int RENDER3D_STRIP = 16;
    private static final int SHADE_BAND = 8;
    private static final AtomicInteger ATLAS_THREAD_ID = new AtomicInteger();
    private static final ExecutorService ATLAS_POOL = Executors.newFixedThreadPool(ATLAS_THREADS, task -> {
        Thread thread = new Thread(task, "Stratafront atlas worker #" + ATLAS_THREAD_ID.incrementAndGet());
        thread.setDaemon(true);
        thread.setPriority(Math.max(Thread.MIN_PRIORITY, Thread.NORM_PRIORITY - 1));
        return thread;
    });
    private static final int LOW = 8229224;
    private static final int HIGHLAND = 9600099;
    private static final int ALPINE = 14276797;
    private static final int SNOW = 15790315;
    private static final int OCEAN_DEPTH = 1455952;
    private static final int OCEAN_SHALLOW = 5082264;
    private static final int RIVER = 7789794;
    private static final int LAKE = 6008483;

    static double horizontalDistance(int x1, int z1, int x2, int z2) {
        return Math.hypot((double)x2 - x1, (double)z2 - z1);
    }

    static String formatTeleportCommand(int x, int y, int z) {
        return "/tp @s " + x + " " + y + " " + z;
    }

    static int teleportY(TerrainEngine terrain, int x, int z) {
        TerrainEngine.Column c = terrain.sample(x, z);
        int surface = surfaceY(c);
        if (c.biome() == BiomeKind.VOLCANIC_CALDERA || terrain.settings().rule(BiomeKind.VOLCANIC_CALDERA).weight() == 0.0) {
            surface = Math.max(surface, terrain.volcanoActiveLavaY(x, z));
        }

        return Math.min(surface + 1, terrain.bounds().maxY() - 2);
    }

    static int surfaceY(TerrainEngine.Column c) {
        return Math.max(c.height(), c.waterLevel());
    }

    static int centerLimit(double extent) {
        return (int)Math.max(0.0, 7999600.0 - Math.ceil(extent / 2.0));
    }

    static double clampCenter(double position, double extent) {
        double max = centerLimit(extent);
        return Math.clamp(position, -max, max);
    }

    static AtlasRaster.Ticks visibleTicks(int x0, int y0, int x1, int y1, int left, int top, int width, int height) {
        double dx = (double)x1 - x0;
        double dy = (double)y1 - y0;
        int count = Math.max(1, (int)Math.ceil(Math.hypot(dx, dy) / 4.0));
        double start = 0.0;
        double end = 1.0;
        if (dx != 0.0) {
            double a = (left - x0) / dx;
            double b = (left + width - x0) / dx;
            start = Math.max(start, Math.min(a, b));
            end = Math.min(end, Math.max(a, b));
        } else if (x0 < left || x0 > left + width) {
            return new AtlasRaster.Ticks(1, 0, count);
        }

        if (dy != 0.0) {
            double a = (top - y0) / dy;
            double b = (top + height - y0) / dy;
            start = Math.max(start, Math.min(a, b));
            end = Math.min(end, Math.max(a, b));
        } else if (y0 < top || y0 > top + height) {
            return new AtlasRaster.Ticks(1, 0, count);
        }

        return new AtlasRaster.Ticks((int)Math.ceil(Math.nextDown(start * count)), (int)Math.floor(Math.nextUp(end * count)), count);
    }

    static int slopeDegrees(double slope) {
        return (int)Math.round(Math.toDegrees(Math.atan(Math.max(0.0, slope))));
    }

    static String provinceKey(TerrainEngine.GeologicalProvince province) {
        return "province." + province.name().toLowerCase(Locale.ROOT);
    }

    private static void runParallel(int count, IntConsumer work, BooleanSupplier canceled, AtomicBoolean aborted) {
        if (count <= 0 || aborted.get() || canceled.getAsBoolean()) {
            if (count > 0) {
                aborted.set(true);
            }
            return;
        }

        if (count == 1) {
            work.accept(0);
            return;
        }

        int helpers = Math.min(ATLAS_THREADS, count - 1);
        AtomicInteger next = new AtomicInteger();
        AtomicReference<Throwable> failure = new AtomicReference<>();
        CountDownLatch latch = new CountDownLatch(helpers);
        Runnable loop = () -> {
            try {
                while (!aborted.get()) {
                    int index = next.getAndIncrement();
                    if (index >= count) {
                        return;
                    }
                    if (canceled.getAsBoolean()) {
                        aborted.set(true);
                        return;
                    }
                    work.accept(index);
                }
            } catch (Throwable error) {
                aborted.set(true);
                failure.compareAndSet(null, error);
            }
        };

        for (int i = 0; i < helpers; i++) {
            ATLAS_POOL.execute(() -> {
                try {
                    loop.run();
                } finally {
                    latch.countDown();
                }
            });
        }

        loop.run();
        boolean interrupted = false;
        while (true) {
            try {
                latch.await();
                break;
            } catch (InterruptedException ignored) {
                interrupted = true;
                aborted.set(true);
            }
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }

        Throwable error = failure.get();
        if (error instanceof RuntimeException runtime) {
            throw runtime;
        } else if (error instanceof Error fatal) {
            throw fatal;
        } else if (error != null) {
            throw new RuntimeException(error);
        }
    }

    static AtlasRaster.Raster render(TerrainEngine terrain, AtlasRaster.View view, BooleanSupplier canceled) {
        int width = view.width();
        int height = view.height();
        int stride = width + 1;
        int rowCount = height + 1;
        TerrainEngine.Column[] columns = new TerrainEngine.Column[stride * rowCount];
        BiomeKind[] surfaceBiomes = (terrain.settings().woodlandBiomesEnabled() || terrain.settings().regionalBiomesEnabled())
            ? new BiomeKind[columns.length]
            : null;
        TerrainEngine.GeologicalProvince[] provinces = view.layer() == AtlasRaster.Layer.PROVINCES
            ? new TerrainEngine.GeologicalProvince[stride * rowCount]
            : null;
        int[] blockXs = new int[stride];
        for (int x = 0; x <= width; x++) {
            blockXs[x] = view.blockX(x + 0.5);
        }
        int tilesX = (stride + SAMPLE_TILE - 1) / SAMPLE_TILE;
        int tilesZ = (rowCount + SAMPLE_TILE - 1) / SAMPLE_TILE;
        AtomicBoolean aborted = new AtomicBoolean(false);
        runParallel(tilesX * tilesZ, tile -> {
            TerrainEngine.setCoarsePreview(true);
            try {
                int tz = tile / tilesX;
                int tx = tile - tz * tilesX;
                int x0 = tx * SAMPLE_TILE;
                int x1 = Math.min(stride, x0 + SAMPLE_TILE);
                int z0 = tz * SAMPLE_TILE;
                int z1 = Math.min(rowCount, z0 + SAMPLE_TILE);

                for (int z = z0; z < z1; z++) {
                    if (aborted.get() || canceled.getAsBoolean()) {
                        aborted.set(true);
                        return;
                    }

                    int bz = view.blockZ(z + 0.5);
                    int rowOff = z * stride;

                    for (int x = x0; x < x1; x++) {
                        int bx = blockXs[x];
                        int i = rowOff + x;
                        TerrainEngine.Column col = terrain.sample(bx, bz);
                        columns[i] = col;
                        if (surfaceBiomes != null) {
                            surfaceBiomes[i] = terrain.surfaceBiome(bx, bz, col);
                        }

                        if (provinces != null) {
                            provinces[i] = terrain.geologicalProvinceAt(bx, bz);
                        }
                    }
                }
            } finally {
                TerrainEngine.setCoarsePreview(false);
            }
        }, canceled, aborted);
        return !aborted.get() && !canceled.getAsBoolean() ? shade(terrain, view, columns, provinces, surfaceBiomes, canceled) : null;
    }

    static AtlasRaster.Raster recolor(AtlasRaster.Raster existing, TerrainEngine terrain, AtlasRaster.Layer newLayer) {
        return recolor(existing, terrain, newLayer, () -> false);
    }

    static AtlasRaster.Raster recolor(AtlasRaster.Raster existing, TerrainEngine terrain, AtlasRaster.Layer newLayer, BooleanSupplier canceled) {
        if (canceled.getAsBoolean()) {
            return null;
        }

        AtlasRaster.View old = existing.view();
        if (old.layer() == newLayer) {
            return existing;
        }

        AtlasRaster.View next = new AtlasRaster.View(old.x(), old.z(), old.span(), old.width(), old.height(), newLayer);
        TerrainEngine.GeologicalProvince[] provinces = existing.provinces();
        if (newLayer == AtlasRaster.Layer.PROVINCES && provinces == null) {
            int width = next.width();
            int height = next.height();
            int stride = width + 1;
            int rowCount = height + 1;
            provinces = new TerrainEngine.GeologicalProvince[stride * rowCount];
            TerrainEngine.GeologicalProvince[] outProv = provinces;
            int[] blockXs = new int[stride];
            for (int x = 0; x <= width; x++) {
                blockXs[x] = next.blockX(x + 0.5);
            }
            int tilesX = (stride + SAMPLE_TILE - 1) / SAMPLE_TILE;
            int tilesZ = (rowCount + SAMPLE_TILE - 1) / SAMPLE_TILE;
            AtomicBoolean aborted = new AtomicBoolean(false);
            runParallel(tilesX * tilesZ, tile -> {
                int tz = tile / tilesX;
                int tx = tile - tz * tilesX;
                int x0 = tx * SAMPLE_TILE;
                int x1 = Math.min(stride, x0 + SAMPLE_TILE);
                int z0 = tz * SAMPLE_TILE;
                int z1 = Math.min(rowCount, z0 + SAMPLE_TILE);

                for (int z = z0; z < z1; z++) {
                    if (aborted.get() || canceled.getAsBoolean()) {
                        aborted.set(true);
                        return;
                    }

                    int bz = next.blockZ(z + 0.5);
                    int rowOff = z * stride;

                    for (int x = x0; x < x1; x++) {
                        outProv[rowOff + x] = terrain.geologicalProvinceAt(blockXs[x], bz);
                    }
                }
            }, canceled, aborted);
            if (aborted.get() || canceled.getAsBoolean()) {
                return null;
            }
        } else if (newLayer != AtlasRaster.Layer.PROVINCES) {
            provinces = null;
        }

        return canceled.getAsBoolean() ? null : shade(terrain, next, existing.columns(), provinces, existing.surfaceBiomes(), canceled);
    }

    private static AtlasRaster.Raster shade(
        TerrainEngine terrain,
        AtlasRaster.View view,
        TerrainEngine.Column[] columns,
        TerrainEngine.GeologicalProvince[] provinces,
        BiomeKind[] surfaceBiomes,
        BooleanSupplier canceled
    ) {
        int width = view.width();
        int height = view.height();
        int stride = width + 1;
        int[] pixels = new int[width * height];
        if (view.layer() == AtlasRaster.Layer.RELIEF_3D) {
            int[] projectedRows = new int[pixels.length];
            AtomicBoolean aborted = new AtomicBoolean(false);
            render3D(pixels, projectedRows, columns, surfaceBiomes, width, height, stride, view, terrain, canceled, aborted);
            return !aborted.get() && !canceled.getAsBoolean()
                ? new AtlasRaster.Raster(view, pixels, columns, null, projectedRows, surfaceBiomes)
                : null;
        }

        boolean marineOverlay = view.layer() == AtlasRaster.Layer.OCEAN_DEPTH && terrain.settings().oceanReworkEnabled();
        boolean biomeRegional = view.layer() == AtlasRaster.Layer.BIOMES && terrain.settings().regionalIdentityEnabled();
        boolean thematic = AtlasThematic.thematic(view.layer());
        boolean categorical = thematic && view.layer() != AtlasRaster.Layer.TEMPERATURE && view.layer() != AtlasRaster.Layer.HUMIDITY;
        AtlasThematic.Entry[] entries = !categorical && !marineOverlay && !biomeRegional ? null : new AtlasThematic.Entry[pixels.length];
        AtomicBoolean aborted = new AtomicBoolean(false);
        int bands = (height + SHADE_BAND - 1) / SHADE_BAND;
        runParallel(bands, band -> {
            int z0 = band * SHADE_BAND;
            int z1 = Math.min(height, z0 + SHADE_BAND);

            for (int z = z0; z < z1; z++) {
                if (aborted.get() || canceled.getAsBoolean()) {
                    aborted.set(true);
                    return;
                }

                int rowOff = z * stride;
                int pixOff = z * width;
                int bz = !categorical && !marineOverlay && !biomeRegional ? 0 : view.blockZ(z + 0.5);

                for (int x = 0; x < width; x++) {
                    if ((x & 31) == 0 && (aborted.get() || canceled.getAsBoolean())) {
                        aborted.set(true);
                        return;
                    }

                    TerrainEngine.Column c = columns[rowOff + x];
                    if (thematic && !categorical) {
                        pixels[pixOff + x] = AtlasThematic.color(view.layer(), c, null, 0.0);
                    } else {
                        TerrainEngine.Column cx = columns[rowOff + x + 1];
                        TerrainEngine.Column cz = columns[rowOff + stride + x];
                        int dx = cx.height() - c.height();
                        int dz = cz.height() - c.height();
                        if (provinces != null) {
                            TerrainEngine.GeologicalProvince p = provinces[rowOff + x];
                            boolean border = p != provinces[rowOff + x + 1] || p != provinces[rowOff + stride + x];
                            pixels[pixOff + x] = provinceColor(c, p, border, dx, dz, view);
                        } else if (view.layer() != AtlasRaster.Layer.WATER_DEPTH && view.layer() != AtlasRaster.Layer.OCEAN_DEPTH) {
                            BiomeKind biome = surfaceBiomes == null ? c.biome() : surfaceBiomes[rowOff + x];
                            if (thematic) {
                                AtlasThematic.Entry entry = AtlasThematic.entry(view.layer(), terrain, view.blockX(x + 0.5), bz, c, biome);
                                entries[pixOff + x] = entry;
                                double illumination = Math.clamp((dx + dz * 0.65) / Math.max(1.0, view.step()) * 0.27, -0.23, 0.17);
                                pixels[pixOff + x] = AtlasThematic.color(view.layer(), c, entry, illumination);
                            } else {
                                RegionalHabitat.Region reg = null;
                                if (biomeRegional && c.waterLevel() <= c.height()) {
                                    reg = RegionalHabitat.classify(terrain, terrain.seed(), view.blockX(x + 0.5), bz, c);
                                    entries[pixOff + x] = AtlasThematic.landEntry(reg);
                                }
                                pixels[pixOff + x] = color(c, biome, reg, dx, dz, view);
                            }
                        } else {
                            double shadow = Math.clamp((dx + dz * 0.85) / Math.max(1.0, view.step()) * 0.48, -0.37, 0.36);
                            int depthColor = waterDepthColor(c, cx, cz, shadow);
                            if (view.layer() == AtlasRaster.Layer.OCEAN_DEPTH) {
                                depthColor = seafloorLight(depthColor, c, cx, cz, view.step());
                            }

                            if (marineOverlay) {
                                MarineHabitat.Zone zone = marineZone(true, terrain.seed(), view.blockX(x + 0.5), bz, c);
                                entries[pixOff + x] = AtlasThematic.depthHabitat(zone);
                                depthColor = marineTint(depthColor, zone);
                            }

                            pixels[pixOff + x] = depthColor;
                        }
                    }
                }
            }
        }, canceled, aborted);
        return !aborted.get() && !canceled.getAsBoolean() ? new AtlasRaster.Raster(view, pixels, columns, provinces, null, surfaceBiomes, entries) : null;
    }

    private static void render3D(
        int[] pixels,
        int[] projectedRows,
        TerrainEngine.Column[] columns,
        BiomeKind[] surfaceBiomes,
        int width,
        int height,
        int stride,
        AtlasRaster.View view,
        TerrainEngine terrain,
        BooleanSupplier canceled,
        AtomicBoolean aborted
    ) {
        int skyTop = 3894949;
        int skyHorizon = 12113128;
        int skyBands = (height + SHADE_BAND - 1) / SHADE_BAND;
        double invHeightMinusOne = 1.0 / Math.max(1, height - 1);
        runParallel(skyBands, band -> {
            int py0 = band * SHADE_BAND;
            int py1 = Math.min(height, py0 + SHADE_BAND);

            for (int py = py0; py < py1; py++) {
                int rowCol = 0xFF000000 | blend(skyTop, skyHorizon, Math.pow(py * invHeightMinusOne, 0.75));
                int rowOff = py * width;
                java.util.Arrays.fill(pixels, rowOff, rowOff + width, rowCol);
            }
        }, canceled, aborted);
        if (aborted.get() || canceled.getAsBoolean()) {
            aborted.set(true);
            return;
        }

        double maxElev = Math.max(420.0, Math.min(2600.0, terrain.bounds().maxY() * 0.72));
        double vertPixels = height * 0.44;
        double groundTop = height * 0.24;
        double groundSpan = height * 0.76;
        double invStep = 1.0 / Math.max(1.0, view.step());
        boolean regionalTint = terrain.settings().regionalIdentityEnabled();
        long seed = terrain.seed();
        double[] hazes = new double[height];
        int[] baseRows = new int[height];
        int[] rowFloors = new int[height];
        int[] bzs = regionalTint ? new int[height] : null;
        for (int z = 0; z < height; z++) {
            double depthT = z * invHeightMinusOne;
            hazes[z] = Math.pow(1.0 - depthT, 1.8) * 0.52;
            int baseRow = (int)Math.round(groundTop + depthT * groundSpan);
            baseRows[z] = baseRow;
            rowFloors[z] = Math.min(height - 1, baseRow + 2);
            if (regionalTint) {
                bzs[z] = view.blockZ(z + 0.5);
            }
        }

        int[] blockXs = regionalTint ? new int[width] : null;
        if (regionalTint) {
            for (int x = 0; x < width; x++) {
                blockXs[x] = view.blockX(x + 0.5);
            }
        }

        int strips = (width + RENDER3D_STRIP - 1) / RENDER3D_STRIP;
        runParallel(strips, strip -> {
            int x0 = strip * RENDER3D_STRIP;
            int x1 = Math.min(width, x0 + RENDER3D_STRIP);

            for (int z = 0; z < height; z++) {
                if (aborted.get() || canceled.getAsBoolean()) {
                    aborted.set(true);
                    return;
                }

                double haze = hazes[z];
                int baseRow = baseRows[z];
                int rowFloor = rowFloors[z];
                int bz = regionalTint ? bzs[z] : 0;
                int rowOff = z * stride;
                int nextRowOff = rowOff + stride;
                int zRow = z + 1;

                for (int x = x0; x < x1; x++) {
                    TerrainEngine.Column c = columns[rowOff + x];
                    int dx = columns[rowOff + x + 1].height() - c.height();
                    int dz = columns[nextRowOff + x].height() - c.height();
                    double shadow = Math.clamp((dx * 0.85 + dz * 0.55) * invStep * 0.52, -0.42, 0.38);
                    int y = c.height();
                    boolean wet = c.waterLevel() > y;
                    int surfY = wet ? c.waterLevel() : y;
                    int topColor;
                    int sideColor;
                    if (!wet) {
                        BiomeKind biome = surfaceBiomes == null ? c.biome() : surfaceBiomes[rowOff + x];
                        RegionalHabitat.Region reg = regionalTint
                            ? RegionalHabitat.classify(terrain, seed, blockXs[x], bz, c)
                            : null;
                        int base = AtlasThematic.biomeSubregionColor(biome, reg);
                        if (y > 460) {
                            base = blend(base, 15790315, Math.clamp((y - 460.0) / 360.0, 0.0, 0.92));
                        } else if (c.slope() > 0.42) {
                            base = blend(base, 9079170, Math.clamp((c.slope() - 0.42) * 1.4, 0.0, 0.78));
                        }

                        topColor = shadow >= 0.0 ? blend(base, 16773846, shadow) : blend(base, 1451062, -shadow);
                        sideColor = blend(topColor, 2501424, 0.38);
                    } else {
                        boolean ocean = c.waterLevel() == 63 && c.riverInfluence() < 0.32;
                        topColor = ocean ? blend(5082264, 1455952, (c.waterLevel() - y) / 90.0) : (c.lake() ? 6008483 : 7789794);
                        sideColor = blend(topColor, 992566, 0.35);
                    }

                    int litTop = 0xFF000000 | blend(topColor, skyHorizon, haze);
                    int litSide = 0xFF000000 | blend(sideColor, skyHorizon, haze);
                    double elevNorm = Math.clamp((surfY - 63) / maxElev, -0.05, 1.35);
                    int topRow = Math.clamp(baseRow - (int)Math.round(elevNorm * vertPixels), 0, height - 1);

                    for (int py = topRow; py <= rowFloor; py++) {
                        int pixel = py * width + x;
                        pixels[pixel] = py - topRow <= 1 ? litTop : litSide;
                        projectedRows[pixel] = zRow;
                    }
                }
            }
        }, canceled, aborted);
    }

    private static int provinceColor(TerrainEngine.Column c, TerrainEngine.GeologicalProvince province, boolean border, int dx, int dz, AtlasRaster.View view) {
        int base = switch (province) {
            case ALPINE_GRANITE -> 9279918;
            case DOLOMITE_LIMESTONE -> 15065029;
            case RED_OROGEN -> 13135185;
            case BASALT_SHIELD -> 5199477;
            case SLATE_HIGHLANDS -> 5405039;
        };
        int y = c.height();
        if (c.waterLevel() > y) {
            int tinted = blend(base, 1058876, 0.74);
            if (border) {
                tinted = blend(tinted, 594973, 0.35);
            }

            return 0xFF000000 | tinted;
        } else {
            double shadow = Math.clamp((dx + dz * 0.85) / Math.max(1.0, view.step()) * 0.46, -0.35, 0.34);
            int shaded = shadow >= 0.0 ? blend(base, 16774360, shadow) : blend(base, 1188400, -shadow);
            if (border) {
                shaded = blend(shaded, 1120541, 0.36);
            }

            return 0xFF000000 | shaded;
        }
    }

    private static int color(TerrainEngine.Column c, BiomeKind biome, RegionalHabitat.Region region, int dx, int dz, AtlasRaster.View view) {
        int y = c.height();
        double shadow = Math.clamp((dx + dz * 0.85) / Math.max(1.0, view.step()) * 0.48, -0.37, 0.36);
        if (view.layer() == AtlasRaster.Layer.SLOPE) {
            return slopeColor(c, shadow);
        }

        if (c.waterLevel() > y) {
            boolean ocean = c.waterLevel() == 63 && c.riverInfluence() < 0.32;
            int color = c.lake()
                ? blend(6008483, 2644078, (c.waterLevel() - y) / 24.0)
                : (ocean ? blend(5082264, 1455952, (c.waterLevel() - y) / 86.0) : blend(7789794, 5082264, (c.waterLevel() - y) / 34.0));
            if (c.waterfall()) {
                color = blend(7789794, 14219245, 0.72);
            }

            if (view.layer() != AtlasRaster.Layer.RIVERS) {
                color = blend(color, 3505311, 0.4);
            }

            return 0xFF000000 | color;
        } else {
            int color;
            switch (view.layer()) {
                case BIOMES:
                    color = blend(AtlasThematic.biomeSubregionColor(biome, region), 15790315, Math.max(0, y - 740) / 930.0);
                    break;
                case HEIGHT:
                    if (y < 310) {
                        color = blend(8229224, 9600099, (y - 63) / 247.0);
                    } else if (y < 810) {
                        color = blend(9600099, 14276797, (y - 310) / 500.0);
                    } else {
                        color = blend(14276797, 15790315, (y - 810) / 690.0);
                    }

                    int contour = y / 100;
                    if (contour > 0 && ((y + dx) / 100 > contour || (y + dz) / 100 > contour)) {
                        shadow -= 0.11;
                    }
                    break;
                case RIVERS:
                    color = blend(blend(2636604, 10526087, (y - 60) / 1350.0), 5018780, c.riverInfluence() * 0.7);
                    break;
                default:
                    throw new AssertionError(view.layer());
            }

            return 0xFF000000 | (shadow >= 0.0 ? blend(color, 16773324, shadow) : blend(color, 1189947, -shadow));
        }
    }

    static MarineHabitat.Zone marineZone(boolean enabled, long seed, int x, int z, TerrainEngine.Column cell) {
        return enabled && cell.waterLevel() > cell.height() && MarineHabitat.openSea(cell)
            ? MarineHabitat.sample(seed, x, z, cell).zone()
            : MarineHabitat.Zone.EXCLUDED;
    }

    static int seafloorLight(int depthColor, TerrainEngine.Column c, TerrainEngine.Column east, TerrainEngine.Column south, double step) {
        if (!c.seaWater()) {
            return depthColor;
        }

        int dx = east.seaWater() ? east.height() - c.height() : 0;
        int dz = south.seaWater() ? south.height() - c.height() : 0;
        double light = Math.clamp((dx * 0.81 + dz * 0.59) / Math.max(1.0, step) * 0.46, -0.34, 0.24);
        return light == 0.0 ? depthColor : 0xFF000000 | blend(depthColor & 16777215, light > 0.0 ? 12183786 : 133143, Math.abs(light));
    }

    static int marineTint(int depthColor, MarineHabitat.Zone zone) {
        int tint = switch (zone) {
            case SHALLOWS -> 10477805;
            case SEAGRASS -> 6992978;
            case ROCKY_KELP -> 1549703;
            case CORAL -> 16620663;
            case CHANNEL -> 12167154;
            case DEEP, EXCLUDED -> -1;
        };
        return tint < 0 ? depthColor : 0xFF000000 | blend(depthColor & 16777215, tint, 0.55);
    }

    private static int waterDepthColor(TerrainEngine.Column c, TerrainEngine.Column cx, TerrainEngine.Column cz, double shadow) {
        int y = c.height();
        if (c.waterLevel() <= y) {
            int land = blend(3818297, 8093810, (y - 63.0) / 950.0);
            double s = shadow * 0.55;
            return 0xFF000000 | (s >= 0.0 ? blend(land, 15262936, s) : blend(land, 1383968, -s));
        }

        int depth = c.waterLevel() - y;
        int bathy;
        if (depth <= 4) {
            bathy = blend(10221034, 4113100, depth / 4.0);
        } else if (depth <= 20) {
            bathy = blend(4113100, 1994398, (depth - 4.0) / 16.0);
        } else if (depth <= 65) {
            bathy = blend(1994398, 995164, (depth - 20.0) / 45.0);
        } else {
            bathy = blend(995164, 397348, (depth - 65.0) / 70.0);
        }

        if (c.waterfall()) {
            bathy = blend(bathy, 15269882, 0.7);
        } else {
            int depthX = cx.waterLevel() > cx.height() ? cx.waterLevel() - cx.height() : 0;
            int depthZ = cz.waterLevel() > cz.height() ? cz.waterLevel() - cz.height() : 0;
            int band = depth / 15;
            if (depthX > 0 && depthX / 15 != band || depthZ > 0 && depthZ / 15 != band) {
                bathy = blend(bathy, 16777215, 0.16);
            }
        }

        return 0xFF000000 | bathy;
    }

    private static int slopeColor(TerrainEngine.Column c, double shadow) {
        if (c.waterLevel() > c.height()) {
            int depth = c.waterLevel() - c.height();
            return 0xFF000000 | blend(2575457, 1321016, depth / 60.0);
        }

        double s = Math.max(0.0, c.slope());
        int ramp;
        if (s < 0.25) {
            ramp = blend(2976335, 7653021, s / 0.25);
        } else if (s < 0.5) {
            ramp = blend(9819570, 15320170, (s - 0.25) / 0.25);
        } else if (s < 0.85) {
            ramp = blend(15320170, 15167313, (s - 0.5) / 0.35);
        } else {
            ramp = blend(15167313, 10166822, (s - 0.85) / 0.65);
        }

        double lit = shadow * 0.4;
        return 0xFF000000 | (lit >= 0.0 ? blend(ramp, 16774358, lit) : blend(ramp, 1449769, -lit));
    }

    static int blend(int from, int to, double weight) {
        double t = Math.clamp(weight, 0.0, 1.0);
        int r = (int)Math.round((from >> 16 & 0xFF) * (1.0 - t) + (to >> 16 & 0xFF) * t);
        int g = (int)Math.round((from >> 8 & 0xFF) * (1.0 - t) + (to >> 8 & 0xFF) * t);
        int b = (int)Math.round((from & 0xFF) * (1.0 - t) + (to & 0xFF) * t);
        return r << 16 | g << 8 | b;
    }

    enum Layer {
        BIOMES,
        HEIGHT,
        RIVERS,
        WATER_DEPTH,
        SLOPE,
        PROVINCES,
        RELIEF_3D,
        OCEAN_DEPTH,
        REGIONS,
        MARINE_REGIONS,
        RIVER_STYLES,
        SEAFLOOR,
        TEMPERATURE,
        HUMIDITY,
        VEGETATION;

        boolean workerRecolor() {
            return this == OCEAN_DEPTH || this == PROVINCES || AtlasThematic.thematic(this);
        }
    }

    record Raster(
        AtlasRaster.View view,
        int[] pixels,
        TerrainEngine.Column[] columns,
        TerrainEngine.GeologicalProvince[] provinces,
        int[] projectedRows,
        BiomeKind[] surfaceBiomes,
        AtlasThematic.Entry[] thematicEntries
    ) {
        Raster(
            AtlasRaster.View view,
            int[] pixels,
            TerrainEngine.Column[] columns,
            TerrainEngine.GeologicalProvince[] provinces,
            int[] projectedRows,
            BiomeKind[] surfaceBiomes
        ) {
            this(view, pixels, columns, provinces, projectedRows, surfaceBiomes, null);
        }

        Raster(AtlasRaster.View view, int[] pixels, TerrainEngine.Column[] columns, TerrainEngine.GeologicalProvince[] provinces, int[] projectedRows) {
            this(view, pixels, columns, provinces, projectedRows, null);
        }

        TerrainEngine.Column at(int x, int z) {
            return this.columns[z * (this.view.width() + 1) + x];
        }

        AtlasThematic.Entry thematicAt(int x, int z) {
            return this.thematicEntries != null && x >= 0 && z >= 0 && x < this.view.width() && z < this.view.height()
                ? this.thematicEntries[z * this.view.width() + x]
                : null;
        }

        BiomeKind biomeAt(int x, int z) {
            int i = z * (this.view.width() + 1) + x;
            return this.surfaceBiomes == null ? this.columns[i].biome() : this.surfaceBiomes[i];
        }

        int sourceRow(int x, int y) {
            return this.projectedRows == null ? y : this.projectedRows[y * this.view.width() + x] - 1;
        }

        TerrainEngine.GeologicalProvince provinceAt(int x, int z) {
            return this.provinces == null ? null : this.provinces[z * (this.view.width() + 1) + x];
        }
    }

    record Ticks(int first, int last, int count) {
    }

    record View(double x, double z, double span, int width, int height, AtlasRaster.Layer layer) {
        double step() {
            return this.span / this.width;
        }

        int blockX(double pixel) {
            return (int)Math.round(this.x + (pixel - this.width * 0.5) * this.step());
        }

        int blockZ(double pixel) {
            return (int)Math.round(this.z + (pixel - this.height * 0.5) * this.step());
        }
    }
}
