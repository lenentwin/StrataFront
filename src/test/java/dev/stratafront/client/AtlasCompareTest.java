package dev.stratafront.client;

import dev.stratafront.terrain.BiomeKind;
import dev.stratafront.terrain.TerrainEngine;
import dev.stratafront.terrain.TerrainSettings;
import dev.stratafront.terrain.WorldBounds;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class AtlasCompareTest {
    @Test
    void livingWorldComparisonAddsSevenLockedEffectsAndOneAutomaticValue() {
        var a = TerrainSettings.defaults();
        var overlay = new AtlasLivingEffects(a, true);
        var b = overlay.effective();
        var differences = AtlasCompare.diff(a, b);
        assertEquals(8, differences.size());
        for (var difference : differences) {
            assertTrue(difference.parameter().isToggle());
            assertNull(difference.biome());
            assertEquals(0, difference.leftValue());
            assertEquals(1, difference.rightValue());
        }
        assertEquals(8, AtlasCompare.diff(b, a).size());
        assertEquals(TerrainSettings.defaults(), a);
        assertEquals(overlay.effective(), b);
        assertEquals(a, overlay.toggle().effective());
    }

    @Test
    void diffDetectsSingleScalarBiomeAndPresetChanges() {
        TerrainSettings base = AtlasPreset.STRATAFRONT.settings();
        assertTrue(AtlasCompare.diff(base, base).isEmpty());
        assertTrue(AtlasCompare.diff(base, base.withAlgorithmVersion(0)).isEmpty());

        TerrainSettings tweaked = AtlasParameter.MOUNTAINS.write(base, BiomeKind.PLAINS, 2600);
        List<AtlasCompare.Difference> single = AtlasCompare.diff(base, tweaked);
        assertEquals(1, single.size());
        assertEquals(AtlasParameter.MOUNTAINS, single.getFirst().parameter());
        assertNull(single.getFirst().biome());
        assertEquals(2460.0, single.getFirst().leftValue(), 1e-6);
        assertEquals(2600.0, single.getFirst().rightValue(), 1e-6);

        TerrainSettings biomeTweaked = AtlasParameter.WEIGHT.write(base, BiomeKind.DESERT, 3.5);
        List<AtlasCompare.Difference> biomeDiff = AtlasCompare.diff(base, biomeTweaked);
        assertEquals(1, biomeDiff.size());
        assertEquals(AtlasParameter.WEIGHT, biomeDiff.getFirst().parameter());
        assertEquals(BiomeKind.DESERT, biomeDiff.getFirst().biome());
        assertEquals(1.0, biomeDiff.getFirst().leftValue(), 1e-6);
        assertEquals(3.5, biomeDiff.getFirst().rightValue(), 1e-6);

        List<AtlasCompare.Difference> vsChill = AtlasCompare.diff(base, AtlasPreset.CHILL.settings());
        assertTrue(vsChill.size() >= 15, "Expected substantial diffs between StrataFront and Chill, got " + vsChill.size());
        assertTrue(vsChill.stream().anyMatch(d -> d.parameter() == AtlasParameter.MOUNTAINS));
        assertTrue(vsChill.stream().anyMatch(d -> d.parameter() == AtlasParameter.RIVER_WIDTH));

        List<AtlasCompare.Difference> vsPlains = AtlasCompare.diff(base, AtlasPreset.INFINITE_PLAINS.settings());
        assertTrue(vsPlains.stream().anyMatch(d -> d.parameter() == AtlasParameter.LAND_FILL));
        assertTrue(vsPlains.stream().anyMatch(d -> d.biome() != null), "Expected biome rule diffs for Infinite Plains");
    }

    @Test
    void dividerGeometryClampsAndDetectsGrabZone() {
        assertEquals(AtlasCompare.MIN_SPLIT, AtlasCompare.clampSplit(-1.0), 1e-9);
        assertEquals(AtlasCompare.MAX_SPLIT, AtlasCompare.clampSplit(2.5), 1e-9);
        assertEquals(AtlasCompare.DEFAULT_SPLIT, AtlasCompare.clampSplit(Double.NaN), 1e-9);

        int mapLeft = 12;
        int mapWidth = 300;
        int dividerX = mapLeft + AtlasCompare.splitPixel(mapWidth, 0.5);
        assertEquals(162, dividerX);
        assertTrue(AtlasCompare.nearDivider(dividerX, mapLeft, mapWidth, 0.5));
        assertTrue(AtlasCompare.nearDivider(dividerX + AtlasCompare.DIVIDER_GRAB_HALF_WIDTH, mapLeft, mapWidth, 0.5));
        assertFalse(AtlasCompare.nearDivider(dividerX + AtlasCompare.DIVIDER_GRAB_HALF_WIDTH + 1, mapLeft, mapWidth, 0.5));
        assertEquals(0.25, AtlasCompare.splitFromMouse(mapLeft + 75, mapLeft, mapWidth), 1e-6);
        assertEquals(AtlasCompare.MIN_SPLIT, AtlasCompare.splitFromMouse(mapLeft - 50, mapLeft, mapWidth), 1e-6);
        assertEquals(AtlasCompare.MAX_SPLIT, AtlasCompare.splitFromMouse(mapLeft + mapWidth + 50, mapLeft, mapWidth), 1e-6);
    }

    @Test
    void splitCompositionAndRecolorPreservePinnedViewAndBothSides() {
        long seed = 2236296070635946539L;
        WorldBounds pinnedBounds = AtlasHeightTier.TALL.toWorldBounds();
        TerrainEngine leftEngine = new TerrainEngine(seed, AtlasPreset.STRATAFRONT.settings(), pinnedBounds);
        TerrainEngine rightEngine = new TerrainEngine(seed, AtlasPreset.EXTREME_HILLS.settings(), pinnedBounds);
        var view = new AtlasRaster.View(-3235, 3161, 16384, 96, 64, AtlasRaster.Layer.BIOMES);

        AtlasCompare.Pair pair = AtlasCompare.renderPair(leftEngine, rightEngine, view, () -> false);
        assertNotNull(pair);
        assertEquals(view, pair.left().view());
        assertEquals(view, pair.right().view());

        AtlasRaster.Raster split = AtlasCompare.composeSplit(pair.left(), pair.right(), 0.5);
        int w = view.width();
        int h = view.height();
        int splitX = AtlasCompare.splitPixel(w, 0.5);
        assertEquals(48, splitX);

        int leftDifferingFromRight = 0;
        for (int z = 0; z < h; z++) {
            int off = z * w;
            for (int x = 0; x < splitX - 1; x++) {
                assertEquals(pair.left().pixels()[off + x], split.pixels()[off + x]);
                if (pair.left().pixels()[off + x] != pair.right().pixels()[off + x]) leftDifferingFromRight++;
            }
            assertEquals(0xff152326, split.pixels()[off + splitX - 1]);
            assertEquals(0xffe6e2d4, split.pixels()[off + splitX]);
            for (int x = splitX + 1; x < w; x++) {
                assertEquals(pair.right().pixels()[off + x], split.pixels()[off + x]);
            }
        }
        assertTrue(leftDifferingFromRight > 100, "Expected visible visual differences between presets");

        // Verify recolorPair matches fresh renderPair across all 7 layers (including PROVINCES)
        for (AtlasRaster.Layer layer : AtlasRaster.Layer.values()) {
            var nextView = new AtlasRaster.View(view.x(), view.z(), view.span(), w, h, layer);
            AtlasCompare.Pair fresh = AtlasCompare.renderPair(leftEngine, rightEngine, nextView, () -> false);
            AtlasCompare.Pair recolored = AtlasCompare.recolorPair(pair, leftEngine, rightEngine, layer);
            assertNotNull(fresh);
            assertArrayEquals(fresh.left().pixels(), recolored.left().pixels(), "Left recolor mismatch for " + layer);
            assertArrayEquals(fresh.right().pixels(), recolored.right().pixels(), "Right recolor mismatch for " + layer);
            if (layer == AtlasRaster.Layer.PROVINCES) {
                AtlasRaster.Raster splitProv = AtlasCompare.composeSplit(recolored.left(), recolored.right(), 0.35);
                assertNotNull(splitProv.provinces());
                assertEquals(recolored.left().provinceAt(4, 10), splitProv.provinceAt(4, 10));
                assertEquals(recolored.right().provinceAt(w - 5, 10), splitProv.provinceAt(w - 5, 10));
            }
        }
    }

    @Test
    void staleComparisonRenderCancelsImmediatelyAndMidFlight() throws Exception {
        long seed = 42L;
        WorldBounds bounds = AtlasHeightTier.STANDARD.toWorldBounds();
        TerrainEngine leftEngine = new TerrainEngine(seed, AtlasPreset.STRATAFRONT.settings(), bounds);
        TerrainEngine rightEngine = new TerrainEngine(seed, AtlasPreset.CHILL.settings(), bounds);
        var view = new AtlasRaster.View(0, 0, 16384, 96, 64, AtlasRaster.Layer.HEIGHT);

        // Immediate cancellation returns null
        assertNull(AtlasCompare.renderPair(leftEngine, rightEngine, view, () -> true));

        // Mid-flight cancellation after a few cancel checks aborts cleanly
        AtomicInteger checks = new AtomicInteger();
        assertNull(AtlasCompare.renderPair(leftEngine, rightEngine, view, () -> checks.incrementAndGet() > 3));

        // Simulate rapid revision bumps on a background worker: stale revision must abort and latest must succeed
        ExecutorService worker = Executors.newSingleThreadExecutor();
        try {
            AtomicLong revision = new AtomicLong(1);
            CountDownLatch startedStale = new CountDownLatch(1);
            long staleRev = revision.get();
            CompletableFuture<AtlasCompare.Pair> staleFuture = CompletableFuture.supplyAsync(() -> {
                startedStale.countDown();
                return AtlasCompare.renderPair(leftEngine, rightEngine,
                    new AtlasRaster.View(0, 0, 16384, 180, 120, AtlasRaster.Layer.BIOMES),
                    () -> revision.get() != staleRev);
            }, worker);

            assertTrue(startedStale.await(5, TimeUnit.SECONDS));
            long freshRev = revision.incrementAndGet();
            CompletableFuture<AtlasCompare.Pair> freshFuture = CompletableFuture.supplyAsync(() ->
                AtlasCompare.renderPair(leftEngine, rightEngine, view, () -> revision.get() != freshRev), worker);

            AtlasCompare.Pair staleResult = staleFuture.get(15, TimeUnit.SECONDS);
            // Fresh render initializes two cold v4 Province(30720) engines (~34s idle, ~50s under 4-fork JUnit load).
            AtlasCompare.Pair freshResult = freshFuture.get(90, TimeUnit.SECONDS);
            assertNull(staleResult, "Stale comparison render should cancel and return null");
            assertNotNull(freshResult, "Latest comparison render should complete cleanly");
        } finally {
            worker.shutdownNow();
        }
    }

    @Test
    void formatNumberProducesCleanCompactValues() {
        assertEquals("1700", AtlasCompare.formatNumber(1700.0));
        assertEquals("0", AtlasCompare.formatNumber(0.0));
        assertEquals("-64", AtlasCompare.formatNumber(-64.0));
        assertEquals("1.25", AtlasCompare.formatNumber(1.25));
        assertEquals("0.55", AtlasCompare.formatNumber(0.5500000001));
    }
}
