package dev.stratafront.client;

import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class FieldBlocksTest {
    private static final FieldBlocks.Top LEAVES = new FieldBlocks.Top(156, "block.minecraft.jungle_leaves", 0x214624);
    private static final FieldBlocks.Top WATER = new FieldBlocks.Top(60, "block.minecraft.water", 0x215299);
    private static final FieldBlocks.Loaded GREEN = (cx, cz) -> (x, z) -> LEAVES;

    @Test
    void negativeSeamsAndCenterUseTheRenderedCell() {
        for (int tx : new int[]{-33, -17, -16, -1, 0, 15, 16}) {
            FieldAtlasView v = new FieldAtlasView(tx, -17, 128, 308, 167, AtlasRaster.Layer.HEIGHT);
            var shot = new FieldBlocks(v, tx, -17, 5, (cx, cz) -> (x, z) -> {
                assertEquals(Math.floorDiv(x, 16), cx);
                assertEquals(Math.floorDiv(z, 16), cz);
                assertEquals(Math.floorMod(z, 16), z & 15);
                return x == tx && z == -17 ? WATER : LEAVES;
            });
            assertEquals(new FieldBlocks.Hit(tx, -17, WATER), shot.pick(v, 154, 83));
            assertEquals(LEAVES, shot.pick(v, 160, 82).top());
            assertNull(shot.pick(v, -1, 0));
            assertNull(shot.pick(v, 308, 0));
        }
    }

    @Test
    void physicalCoverIsCappedAndQueriedOncePerRepresentedChunk() {
        for (int distance : new int[]{0, 2, 5, 48}) {
            var v = FieldAtlasView.around(-1, -33, 640, 400);
            Set<String> seen = new HashSet<>();
            int radius = Math.min(5, distance);
            var shot = new FieldBlocks(v, -1, -33, distance, (cx, cz) -> {
                assertTrue(Math.abs(cx + 1) <= radius && Math.abs(cz + 3) <= radius);
                assertTrue(seen.add(cx + ":" + cz));
                return GREEN.find(cx, cz);
            });
            assertEquals((radius * 2 + 1) * (radius * 2 + 1), seen.size());
            assertTrue(shot.near(-1 + radius, -3));
            assertFalse(shot.near(-1, -4 - radius));
            assertNotNull(shot.pick(v, 320, 200).top());
            assertNull(shot.pick(v, 0, 0).top());
        }
    }

    @Test
    void farViewDoesNotTouchCacheEvenAtLargestZoomOut() {
        var v = FieldAtlasView.around(-90000, 54000, 640, 400).zoom(320, 200, -8);
        var shot = new FieldBlocks(v, -17, 0, 24, (x, z) -> fail("distant lookup"));
        assertTrue(shot.empty());
        assertNull(shot.pick(v, 320, 200).top());
        assertEquals(2, java.util.Arrays.stream(shot.pixels()).distinct().count());
    }

    @Test
    void onlyVisibleSamplesAreReadAtCoarseZoom() {
        var v = new FieldAtlasView(-10, -5, 8192, 32, 19, AtlasRaster.Layer.HEIGHT);
        AtomicInteger n = new AtomicInteger();
        var shot = new FieldBlocks(v, 0, 0, 5, (cx, cz) -> {
            n.incrementAndGet();
            assertEquals(-1, cx);
            assertEquals(-1, cz);
            return null;
        });
        assertTrue(shot.empty());
        assertEquals(1, n.get());
    }

    @Test
    void missingOrUnloadedChunksNeverRetainAPreviousReading() {
        var v = FieldAtlasView.around(-77, 42, 308, 167);
        var original = new FieldBlocks(v, -77, 42, 2, GREEN);
        var unloaded = new FieldBlocks(v, -77, 42, 2, (cx, cz) -> null);
        var absentTop = new FieldBlocks(v, -77, 42, 2, (cx, cz) -> (x, z) -> null);
        assertTrue(unloaded.empty());
        assertTrue(unloaded.sameAs(absentTop));
        assertFalse(unloaded.sameAs(original));
        assertNull(unloaded.pick(v, 154, 83).top());
        assertFalse(original.current(v, -77, 42, 1));
        assertFalse(original.current(v, -60, 42, 2));
        assertNull(original.pick(v.drag(2, 0), 154, 83));
        assertNull(original.pick(v.layer(AtlasRaster.Layer.HEIGHT), 154, 83));
    }

    @Test
    void roofChangesAtTheSameCoordinateIncludeExactHeightAndName() {
        var v = FieldAtlasView.around(-2, 2, 640, 333);
        var original = new FieldBlocks(v, -2, 2, 2, GREEN);
        var roof = new FieldBlocks.Top(191, "block.minecraft.glass", 0xb8c3c0);
        var edited = new FieldBlocks(v, -2, 2, 2, (cx, cz) ->
            (x, z) -> x == -2 && z == 2 ? roof : LEAVES);
        assertEquals(roof, edited.pick(v, 320, 166).top());
        assertFalse(edited.sameAs(original));
        assertEquals(LEAVES, original.pick(v, 320, 166).top());
        assertTrue(original.sameAs(new FieldBlocks(v, -2, 2, 2, GREEN)));
    }

    @Test
    void observedLandmarksScanOnlyCapturedTopsWithoutLoadingChunks() {
        var v = new FieldAtlasView(0, 0, 128, 128, 128, AtlasRaster.Layer.HEIGHT);
        var bell = new FieldBlocks.Top(82, "block.minecraft.bell", 0xe8c550);
        var chest = new FieldBlocks.Top(81, "block.minecraft.chest", 0x9c6d36);
        AtomicInteger chunkReads = new AtomicInteger();
        var shot = new FieldBlocks(v, 0, 0, 2, (cx, cz) -> {
            chunkReads.incrementAndGet();
            return (x, z) -> {
                if (x == 0 && z == 0) return bell;
                if (x == 24 && z == 24) return chest;
                return LEAVES;
            };
        });
        int readsAfterCapture = chunkReads.get();
        var landmarks = shot.observedLandmarks();
        assertEquals(readsAfterCapture, chunkReads.get(), "observedLandmarks must never trigger extra chunk lookups");
        assertEquals(2, landmarks.size());
        assertTrue(landmarks.stream().anyMatch(m -> m.kind() == FieldBlocks.LandmarkKind.BELL));
        assertTrue(landmarks.stream().anyMatch(m -> m.kind() == FieldBlocks.LandmarkKind.CHEST));

        var naturalOnly = new FieldBlocks(v, 0, 0, 2, GREEN);
        assertTrue(naturalOnly.observedLandmarks().isEmpty());
    }
}
