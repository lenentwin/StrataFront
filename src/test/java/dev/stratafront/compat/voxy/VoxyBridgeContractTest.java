package dev.stratafront.compat.voxy;

import dev.stratafront.terrain.TerrainEngine;
import dev.stratafront.terrain.TerrainSettings;
import dev.stratafront.terrain.WorldBounds;
import dev.stratafront.world.StrataSurfaceProvider;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import me.cortex.voxy.common.world.WorldEngine;
import mobius.voxyseedgen.terrain.ColumnSpans;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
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
    static void bootstrapMinecraft() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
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
        }
    }
}
