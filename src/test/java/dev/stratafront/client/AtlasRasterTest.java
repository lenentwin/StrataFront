package dev.stratafront.client;

import dev.stratafront.terrain.TerrainEngine;
import dev.stratafront.terrain.TerrainSettings;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.Set;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class AtlasRasterTest {
    @Test
    void copiedCoordinatesUseAirAboveTheActualSurfaceAndLiquids() {
        var engine = new TerrainEngine(2236296070635946539L, TerrainSettings.defaults());
        assertEquals(64, AtlasRaster.teleportY(engine, -3235, 3161));
        assertEquals(69, AtlasRaster.teleportY(engine, -2137, 2902));
        assertEquals(64, AtlasRaster.teleportY(engine, -1809, 4018));
        assertEquals(64, AtlasRaster.teleportY(new TerrainEngine(42, TerrainSettings.defaults()), -5190, 7472));
    }

    @Test
    void rulerOnlyEmitsTicksInsideTheViewport() {
        for (int sign : new int[]{-1, 1}) {
            var ticks = AtlasRaster.visibleTicks(-sign * 6_000_000, 30, sign * 6_000_000, 30, 0, 0, 240, 80);
            assertTrue(ticks.last() - ticks.first() >= 58 && ticks.last() - ticks.first() <= 60);
        }
        var outside = AtlasRaster.visibleTicks(10, -20, 200, -20, 0, 0, 230, 160);
        assertTrue(outside.first() > outside.last());
        var vertical = AtlasRaster.visibleTicks(10, 300, 10, -100, 0, 0, 240, 80);
        assertEquals(20, vertical.last() - vertical.first());
    }

    @Test
    void mapExtentsAndImportedSpawnLeaveRoomForSnappingAtWorldEdge() {
        double extent = 65_536;
        for (int sign : new int[]{-1, 1}) {
            double center = AtlasRaster.clampCenter(sign * 29_950_000, extent);
            assertTrue(Math.abs(center) + extent / 2 + 384 + 15 < 8_000_000);
            int pin = dev.stratafront.world.StrataHeightBypass.spawnCoordinate(sign * 1.0e20);
            assertEquals(sign * 7_999_600, pin);
        }
        assertEquals(42, dev.stratafront.world.StrataHeightBypass.spawnCoordinate(42));
    }

    @Test
    void allSevenLayersRenderDistinctValidRasters() {
        TerrainEngine terrain = new TerrainEngine(2236296070635946539L, TerrainSettings.defaults());
        int w = 96;
        int h = 64;
        int[][] buffers = new int[AtlasRaster.Layer.values().length][];

        for (AtlasRaster.Layer layer : AtlasRaster.Layer.values()) {
            var view = new AtlasRaster.View(-3235, 3161, 16384, w, h, layer);
            var raster = AtlasRaster.render(terrain, view, () -> false);
            assertNotNull(raster, "Layer " + layer + " returned null");
            assertEquals(w * h, raster.pixels().length);
            for (int px : raster.pixels()) {
                assertEquals(0xff000000, px & 0xff000000, "Opaque ARGB expected for " + layer);
            }
            buffers[layer.ordinal()] = raster.pixels();
            if (layer == AtlasRaster.Layer.PROVINCES) {
                assertNotNull(raster.provinces());
                Set<TerrainEngine.GeologicalProvince> seen = EnumSet.noneOf(TerrainEngine.GeologicalProvince.class);
                for (int z = 0; z < h; z++) {
                    for (int x = 0; x < w; x++) {
                        seen.add(raster.provinceAt(x, z));
                    }
                }
                assertTrue(seen.size() >= 2, "Expected >= 2 geological provinces over 16km span, got " + seen);
            } else {
                assertNull(raster.provinces());
            }
        }

        // Every pair of layers must produce distinct pixel output
        for (int i = 0; i < buffers.length; i++) {
            for (int j = i + 1; j < buffers.length; j++) {
                assertFalse(Arrays.equals(buffers[i], buffers[j]),
                    "Layers " + AtlasRaster.Layer.values()[i] + " and " + AtlasRaster.Layer.values()[j] + " were identical");
            }
        }
    }

    @Test
    void renderHonorsCancellationImmediately() {
        TerrainEngine terrain = new TerrainEngine(42L, TerrainSettings.defaults());
        for (AtlasRaster.Layer layer : AtlasRaster.Layer.values()) {
            var view = new AtlasRaster.View(0, 0, 8192, 64, 48, layer);
            assertNull(AtlasRaster.render(terrain, view, () -> true),
                "Canceled render must return null for " + layer);
        }
    }

    @Test
    void waterDepthRendersDryLandDistinctFromAbyssAndRecolorMatchesFullRender() {
        TerrainEngine terrain = new TerrainEngine(2236296070635946539L, TerrainSettings.defaults());
        var biomesView = new AtlasRaster.View(-3235, 3161, 16384, 64, 48, AtlasRaster.Layer.BIOMES);
        var base = AtlasRaster.render(terrain, biomesView, () -> false);
        assertNotNull(base);

        // Verify recolor produces byte-identical pixels to a fresh render for all 7 layers
        for (AtlasRaster.Layer layer : AtlasRaster.Layer.values()) {
            var direct = AtlasRaster.render(terrain,
                new AtlasRaster.View(-3235, 3161, 16384, 64, 48, layer), () -> false);
            var recolored = AtlasRaster.recolor(base, terrain, layer);
            assertNotNull(direct);
            assertNotNull(recolored);
            assertArrayEquals(direct.pixels(), recolored.pixels(), "Recolor mismatch for " + layer);
        }

        // Verify dry land in WATER_DEPTH is warm muted grey-olive (NOT abyssal blue from NO_WATER overflow!)
        var depthRaster = AtlasRaster.recolor(base, terrain, AtlasRaster.Layer.WATER_DEPTH);
        int dryChecked = 0;
        for (int z = 0; z < 48; z++) {
            for (int x = 0; x < 64; x++) {
                var col = depthRaster.at(x, z);
                if (col.waterLevel() <= col.height()) {
                    int rgb = depthRaster.pixels()[z * 64 + x];
                    int r = (rgb >> 16) & 255;
                    int b = rgb & 255;
                    assertTrue(r >= b - 8, "Dry land rendered blue (NO_WATER overflow?): rgb=" + Integer.toHexString(rgb));
                    dryChecked++;
                }
            }
        }
        assertTrue(dryChecked > 200, "Expected dry land pixels in viewport");
    }

    @Test
    void distanceSlopeAndTeleportHelpersAreAccurate() {
        assertEquals(500.0, AtlasRaster.horizontalDistance(100, -200, 400, 200), 1e-6);
        assertEquals("/tp @s -3235 64 3161", AtlasRaster.formatTeleportCommand(-3235, 64, 3161));
        assertEquals(0, AtlasRaster.slopeDegrees(0.0));
        assertEquals(45, AtlasRaster.slopeDegrees(1.0));
        assertEquals("province.alpine_granite",
            AtlasRaster.provinceKey(TerrainEngine.GeologicalProvince.ALPINE_GRANITE));
    }
}
