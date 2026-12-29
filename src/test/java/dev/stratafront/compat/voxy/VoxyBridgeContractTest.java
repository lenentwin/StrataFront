package dev.stratafront.compat.voxy;

import dev.stratafront.terrain.BiomeKind;
import dev.stratafront.terrain.TerrainEngine;
import dev.stratafront.terrain.TerrainSettings;
import dev.stratafront.terrain.WorldBounds;
import dev.stratafront.world.StrataLodSurfaceDecorator;
import dev.stratafront.world.StrataSurfaceProvider;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import me.cortex.voxy.common.world.WorldEngine;
import mobius.voxyseedgen.terrain.ColumnSpans;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Blocks;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Verifies the Voxy SeedGen SPI contract, Voxy 8-bit signed section-Y bounds,
 * {@link ColumnSpans} 0-based relative-Y encoding, negative tile boundaries,
 * fingerprint verification, and cooperative cancellation.
 */
class VoxyBridgeContractTest {

    @BeforeAll
    static void bootstrapMinecraft() throws Exception {
        synchronized (Bootstrap.class) {
            if (!Boolean.getBoolean("stratafront.test.bootstrapped")) {
                SharedConstants.tryDetectVersion();
                Bootstrap.bootStrap();
                for (Object reg : new Object[]{
                    net.minecraft.core.registries.BuiltInRegistries.BLOCK,
                    net.minecraft.core.registries.BuiltInRegistries.ITEM,
                    net.minecraft.core.registries.BuiltInRegistries.CREATIVE_MODE_TAB
                }) {
                    boolean intr = reg != net.minecraft.core.registries.BuiltInRegistries.CREATIVE_MODE_TAB;
                    for (Class<?> c = reg.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
                        for (var f : c.getDeclaredFields()) {
                            if (f.getType() == boolean.class && f.getName().toLowerCase(java.util.Locale.ROOT).contains("frozen")) {
                                f.setAccessible(true);
                                f.setBoolean(reg, false);
                            } else if (intr && java.util.Map.class.isAssignableFrom(f.getType())
                                && f.getName().toLowerCase(java.util.Locale.ROOT).contains("intrusive")) {
                                f.setAccessible(true);
                                if (f.get(reg) == null) {
                                    f.set(reg, new java.util.IdentityHashMap<>());
                                }
                            }
                        }
                    }
                }
                dev.stratafront.wetland.WetlandBlocks.initialize();
                dev.stratafront.clutter.ClutterBlocks.initialize();
                dev.stratafront.world.StrataOreBlocks.initialize();
                dev.stratafront.world.StrataSpecialBlocks.initialize();
                dev.stratafront.trees.WoodParts.initialize();
                dev.stratafront.world.RegionalPlants.initialize();
                System.setProperty("stratafront.test.bootstrapped", "true");
            }
        }
    }

    @Test
    void voxyWorldEngineSigned8BitSectionYBoundsMatchContract() {
        // WorldEngine.getWorldSectionId(lvl, x, y, z): section Y is signed 8-bit [-128..127] => world Y [-4096..4095]
        assertEquals(-128, WorldEngine.getY(WorldEngine.getWorldSectionId(0, 0, -128, 0)));
        assertEquals(0, WorldEngine.getY(WorldEngine.getWorldSectionId(0, 0, 0, 0)));
        assertEquals(53, WorldEngine.getY(WorldEngine.getWorldSectionId(0, 0, 53, 0)));
        assertEquals(127, WorldEngine.getY(WorldEngine.getWorldSectionId(0, 0, 127, 0)));
        // Section Y == 128 (+4096 blocks) wraps to -128 in signed 8-bit field!
        assertEquals(-128, WorldEngine.getY(WorldEngine.getWorldSectionId(0, 0, 128, 0)),
            "Voxy WorldEngine wraps sectionY=128 (+4096) to -128");

        assertTrue(StrataVoxySeedGenContract.isWithinVoxyYBounds(-64, -64 + 1792), "Standard 1792 fits");
        assertTrue(StrataVoxySeedGenContract.isWithinVoxyYBounds(-64, -64 + 4096), "Abyss 4K 4096 fits");
        assertFalse(StrataVoxySeedGenContract.isWithinVoxyYBounds(-256, -256 + 6144),
            "Olympus 6K (maxY=5887) exceeds +4095 and must be rejected");
    }

    @Test
    void contractConsumerBuildsGapFreeRelativeColumnsAndFeedRealVoxySeedGenColumnSpans() {
        long seed = -7282931717569368816L;
        TerrainEngine engine = new TerrainEngine(seed, TerrainSettings.defaults(), TerrainEngine.DEFAULT_BOUNDS);
        int minY = engine.bounds().minY();
        int height = engine.bounds().height();

        try (StrataSurfaceProvider provider = StrataSurfaceProvider.forEngine("minecraft:overworld", engine);
             StrataVoxySeedGenContract.TerrainSource source = StrataVoxySeedGenContract.wrapProvider(provider)) {

            var desc = source.descriptor();
            assertEquals("stratafront_wgo:terrain", desc.generatorId());
            assertEquals(minY, desc.minY());
            assertEquals(minY + height, desc.maxYExclusive());
            assertTrue(desc.matchesConfig(provider.identity().algorithmVersion(), provider.identity().settingsFingerprint()));
            assertFalse(desc.matchesConfig(provider.identity().algorithmVersion(), provider.identity().settingsFingerprint() ^ 1L));

            // Test consumer crossing negative/zero/positive chunk borders (-32..+32) at stride 1 and stride 32
            ColumnSpans realVoxySpans = new ColumnSpans(0, 15, height);
            AtomicInteger fineColumns = new AtomicInteger();
            AtomicInteger chunksFinished = new AtomicInteger();

            boolean fineOk = source.buildTile(-32, -32, 64, 1, () -> false, new StrataVoxySeedGenContract.TileSpanSink() {
                @Override
                public boolean wantsChunk(int cx, int cz) {
                    return true;
                }

                @Override
                public void acceptColumn(int bx, int bz, int stride, List<StrataVoxySeedGenContract.VerticalSpan> spans) {
                    assertEquals(1, stride);
                    assertFalse(spans.isEmpty());
                    assertEquals(0, spans.getFirst().relBottomY());
                    assertEquals(height, spans.getLast().relTopY());

                    realVoxySpans.clear();
                    int prevTop = 0;
                    for (var s : spans) {
                        assertEquals(prevTop, s.relBottomY(), "No vertical gaps allowed");
                        assertTrue(s.relTopY() > s.relBottomY());
                        realVoxySpans.add(s.relBottomY(), s.relTopY(), s.state(), null, s.blockLight(), s.skyLight());
                        prevTop = s.relTopY();
                    }
                    assertEquals(height, prevTop);
                    assertEquals(0, realVoxySpans.bottom(0));
                    assertEquals(height, realVoxySpans.top(realVoxySpans.count() - 1));

                    // Verify VoxyChunkWriter world-Y reconstruction matches StrataSurfaceProvider exactly
                    var sample = provider.sample(bx, bz);
                    int reconstructedFirstAir = minY + realVoxySpans.bottom(realVoxySpans.count() - 1);
                    if (sample.firstAirY() <= engine.bounds().maxY()) {
                        assertEquals(sample.firstAirY(), reconstructedFirstAir,
                            "World-Y firstAir reconstruction mismatch at (" + bx + "," + bz + ")");
                    }
                    fineColumns.incrementAndGet();
                }

                @Override
                public void chunkFinished(int cx, int cz) {
                    chunksFinished.incrementAndGet();
                }
            });

            assertTrue(fineOk);
            assertEquals(64 * 64, fineColumns.get());
            assertEquals(16, chunksFinished.get());

            // Coarse stride (32 > 16) follows eachCoarseColumn path cleanly
            AtomicInteger coarseColumns = new AtomicInteger();
            boolean coarseOk = source.buildTile(-256, -256, 256, 32, () -> false, new StrataVoxySeedGenContract.TileSpanSink() {
                @Override public boolean wantsChunk(int cx, int cz) { return true; }
                @Override public void acceptColumn(int bx, int bz, int stride, List<StrataVoxySeedGenContract.VerticalSpan> spans) {
                    assertEquals(32, stride);
                    assertEquals(height, spans.getLast().relTopY());
                    coarseColumns.incrementAndGet();
                }
                @Override public void chunkFinished(int cx, int cz) {}
            });
            assertTrue(coarseOk);
            assertEquals(64, coarseColumns.get());
        }
    }

    @Test
    void olympus6KRejectedAndCancellationStopsTilePromptly() {
        TerrainEngine olympus = new TerrainEngine(42L, TerrainSettings.defaults(), new WorldBounds(-256, -256 + 6144, 63));
        try (StrataSurfaceProvider p = StrataSurfaceProvider.forEngine("minecraft:overworld", olympus)) {
            assertThrows(IllegalArgumentException.class, () -> StrataVoxySeedGenContract.wrapProvider(p));
        }

        TerrainEngine standard = new TerrainEngine(42L, TerrainSettings.defaults());
        try (StrataSurfaceProvider p = StrataSurfaceProvider.forEngine("minecraft:overworld", standard);
             StrataVoxySeedGenContract.TerrainSource src = StrataVoxySeedGenContract.wrapProvider(p)) {
            AtomicBoolean cancel = new AtomicBoolean(false);
            AtomicInteger seen = new AtomicInteger();
            boolean ok = src.buildTile(0, 0, 64, 1, cancel::get, new StrataVoxySeedGenContract.TileSpanSink() {
                @Override public boolean wantsChunk(int cx, int cz) { return true; }
                @Override public void acceptColumn(int bx, int bz, int stride, List<StrataVoxySeedGenContract.VerticalSpan> spans) {
                    if (seen.incrementAndGet() >= 32) {
                        cancel.set(true);
                    }
                }
                @Override public void chunkFinished(int cx, int cz) {}
            });
            assertFalse(ok, "Cancelled tile must return false");
            assertTrue(seen.get() < 64 * 64, "Cancelled tile must stop before completing all chunks");
            assertFalse(p.isClosed(), "Tile cancellation must never close the shared provider");
        }
    }

    @Test
    void coarseCancellationDoesNotCloseSharedProvider() {
        TerrainEngine standard = new TerrainEngine(42L, TerrainSettings.defaults());
        try (StrataSurfaceProvider p = StrataSurfaceProvider.forEngine("minecraft:overworld", standard);
             StrataVoxySeedGenContract.TerrainSource src = StrataVoxySeedGenContract.wrapProvider(p)) {
            AtomicBoolean cancel = new AtomicBoolean(false);
            AtomicInteger seen = new AtomicInteger();
            boolean ok = src.buildTile(-256, -256, 256, 32, cancel::get, new StrataVoxySeedGenContract.TileSpanSink() {
                @Override public boolean wantsChunk(int cx, int cz) { return true; }
                @Override public void acceptColumn(int bx, int bz, int stride, List<StrataVoxySeedGenContract.VerticalSpan> spans) {
                    if (seen.incrementAndGet() >= 3) {
                        cancel.set(true);
                    }
                }
                @Override public void chunkFinished(int cx, int cz) {}
            });
            assertFalse(ok, "Cancelled coarse tile (stride > 16) must return false");
            assertTrue(seen.get() < 64, "Cancelled coarse tile must stop promptly");
            assertFalse(p.isClosed(), "Cancellation at stride > 16 must NOT close the shared StrataSurfaceProvider");

            // Provider must remain fully usable for subsequent tiles.
            AtomicInteger followUpCols = new AtomicInteger();
            boolean followUpOk = src.buildTile(0, 0, 256, 32, () -> false, new StrataVoxySeedGenContract.TileSpanSink() {
                @Override public boolean wantsChunk(int cx, int cz) { return true; }
                @Override public void acceptColumn(int bx, int bz, int stride, List<StrataVoxySeedGenContract.VerticalSpan> spans) {
                    assertEquals(32, stride);
                    followUpCols.incrementAndGet();
                }
                @Override public void chunkFinished(int cx, int cz) {}
            });
            assertTrue(followUpOk, "Subsequent tile must succeed after coarse cancellation");
            assertEquals(64, followUpCols.get());
        }
    }

    @Test
    void decoratedOverlayColumnsStayGapFreeAcrossStrides1_2_4_32AndSyntheticOverlays() {
        int minY = -64;
        int height = 4096;
        ColumnSpans realVoxySpans = new ColumnSpans(0, 15, height);
        List<StrataVoxySeedGenContract.VerticalSpan> spans = new ArrayList<>(12);

        StrataSurfaceProvider.SurfaceSample land = new StrataSurfaceProvider.SurfaceSample(
            100, 100, false, 101,
            Blocks.GRASS_BLOCK.defaultBlockState(), Blocks.DIRT.defaultBlockState(), 3,
            Blocks.AIR.defaultBlockState(), false, BiomeKind.FOREST, 0.1
        );
        // Trunk + canopy
        StrataVoxySeedGenContract.fillRelativeSpansWithOverlay(
            land, minY, height,
            101, 108, Blocks.OAK_LOG.defaultBlockState(),
            106, 114, Blocks.OAK_LEAVES.defaultBlockState(),
            spans
        );
        verifyVoxySpans(spans, realVoxySpans, height);
        assertTrue(spans.stream().anyMatch(s -> s.state().is(Blocks.OAK_LOG)));
        assertTrue(spans.stream().anyMatch(s -> s.state().is(Blocks.OAK_LEAVES)));

        // Floating canopy edge (air gap below leaves)
        StrataVoxySeedGenContract.fillRelativeSpansWithOverlay(
            land, minY, height,
            StrataLodSurfaceDecorator.EMPTY_Y, StrataLodSurfaceDecorator.EMPTY_Y, null,
            107, 112, Blocks.OAK_LEAVES.defaultBlockState(),
            spans
        );
        verifyVoxySpans(spans, realVoxySpans, height);
        assertTrue(spans.stream().anyMatch(s -> s.state().is(Blocks.OAK_LEAVES)));

        // Submerged monument under frozen cap
        StrataSurfaceProvider.SurfaceSample frozenOcean = new StrataSurfaceProvider.SurfaceSample(
            10, 63, true, 64,
            Blocks.GRAVEL.defaultBlockState(), Blocks.STONE.defaultBlockState(), 2,
            Blocks.WATER.defaultBlockState(), true, BiomeKind.FROZEN_OCEAN, 0.05
        );
        StrataVoxySeedGenContract.fillRelativeSpansWithOverlay(
            frozenOcean, minY, height,
            StrataLodSurfaceDecorator.EMPTY_Y, StrataLodSurfaceDecorator.EMPTY_Y, null,
            11, 29, Blocks.PRISMARINE.defaultBlockState(),
            spans
        );
        verifyVoxySpans(spans, realVoxySpans, height);
        assertTrue(spans.stream().anyMatch(s -> s.state().is(Blocks.PRISMARINE)));
        assertTrue(spans.stream().anyMatch(s -> s.state().is(Blocks.ICE)));

        // Live decorator across stride 1, 2, 4 (tile-buffered) and stride 32 (O(1) coarse)
        long seed = -7282931717569368816L;
        TerrainEngine engine = new TerrainEngine(seed, TerrainSettings.defaults(), TerrainEngine.DEFAULT_BOUNDS);
        int stdHeight = engine.bounds().height();
        ColumnSpans stdSpans = new ColumnSpans(0, 15, stdHeight);
        StrataLodSurfaceDecorator decorator = new StrataLodSurfaceDecorator(engine);

        try (StrataSurfaceProvider p = StrataSurfaceProvider.forEngine("minecraft:overworld", engine);
             StrataVoxySeedGenContract.TerrainSource src = StrataVoxySeedGenContract.wrapProvider(p, decorator)) {
            int[] strides = {1, 2, 4, 32};
            int[] sizes = {64, 64, 64, 256};
            int[] expectedCols = {(64 / 1) * (64 / 1), (64 / 2) * (64 / 2), (64 / 4) * (64 / 4), (256 / 32) * (256 / 32)};
            for (int i = 0; i < strides.length; i++) {
                int stride = strides[i];
                int size = sizes[i];
                AtomicInteger cols = new AtomicInteger();
                AtomicInteger finished = new AtomicInteger();
                boolean ok = src.buildTile(-32, -32, size, stride, () -> false, new StrataVoxySeedGenContract.TileSpanSink() {
                    @Override public boolean wantsChunk(int cx, int cz) { return true; }
                    @Override public void acceptColumn(int bx, int bz, int s, List<StrataVoxySeedGenContract.VerticalSpan> out) {
                        assertEquals(stride, s);
                        verifyVoxySpans(out, stdSpans, stdHeight);
                        cols.incrementAndGet();
                    }
                    @Override public void chunkFinished(int cx, int cz) { finished.incrementAndGet(); }
                });
                assertTrue(ok, "Decorated tile failed at stride=" + stride);
                assertEquals(expectedCols[i], cols.get(), "Column count mismatch at stride=" + stride);
                if (stride <= 16) {
                    assertEquals((size >> 4) * (size >> 4), finished.get(), "chunkFinished count mismatch at stride=" + stride);
                }
            }
        }
    }

    private static void verifyVoxySpans(
        List<StrataVoxySeedGenContract.VerticalSpan> spans, ColumnSpans voxySpans, int expectedHeight
    ) {
        assertFalse(spans.isEmpty());
        assertEquals(0, spans.getFirst().relBottomY());
        assertEquals(expectedHeight, spans.getLast().relTopY());
        voxySpans.clear();
        int prevTop = 0;
        for (var s : spans) {
            assertEquals(prevTop, s.relBottomY(), "No vertical gaps allowed");
            assertTrue(s.relTopY() > s.relBottomY(), "Span must have positive height");
            assertTrue(s.blockLight() >= 0 && s.blockLight() <= 15, "blockLight out of nibble range");
            assertTrue(s.skyLight() >= 0 && s.skyLight() <= 15, "skyLight out of nibble range");
            voxySpans.add(s.relBottomY(), s.relTopY(), s.state(), null, s.blockLight(), s.skyLight());
            prevTop = s.relTopY();
        }
        assertEquals(expectedHeight, prevTop);
        assertEquals(0, voxySpans.bottom(0));
        assertEquals(expectedHeight, voxySpans.top(voxySpans.count() - 1));
    }
}
