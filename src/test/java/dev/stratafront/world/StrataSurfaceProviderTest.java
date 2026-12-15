package dev.stratafront.world;

import dev.stratafront.terrain.TerrainEngine;
import dev.stratafront.terrain.TerrainSettings;
import dev.stratafront.terrain.WorldBounds;
import dev.stratafront.terrain.WorldOption;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Blocks;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class StrataSurfaceProviderTest {
    private static final long[] CONTROL_SEEDS = { 42L, 0L, -7282931717569368816L };
    private static final int[][] ANCHOR_POINTS = {
        { -280, -1840 },   // river
        { -4120, -880 },   // white headland
        { 1640, 2960 },    // mountains
        { 200, -10480 }    // caldera
    };
    private static final int[] SEAM_COORDS = { -17, -16, -1, 0, 15, 16, 255, 256 };

    @BeforeAll
    static void bootstrapMinecraft() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test
    void stepOneMatchesTerrainEngineAndColumnBlocksExactly() {
        TerrainSettings settings = TerrainSettings.defaults();
        for (long seed : CONTROL_SEEDS) {
            TerrainEngine engine = new TerrainEngine(seed, settings);
            try (StrataSurfaceProvider provider = StrataSurfaceProvider.forEngine("minecraft:overworld", engine)) {
                if (Math.abs(seed) > 1000L) {
                    assertFalse(provider.identity().toSafeString().contains(Long.toString(seed)),
                        "Safe identity string must never expose raw world seed");
                }

                for (int[] anchor : ANCHOR_POINTS) {
                    for (int dz = -4; dz <= 4; dz += 2) {
                        for (int dx = -4; dx <= 4; dx += 2) {
                            int x = anchor[0] + dx;
                            int z = anchor[1] + dz;
                            TerrainEngine.Column col = engine.sample(x, z);
                            ColumnBlocks.SurfaceLayer expectedLayer =
                                ColumnBlocks.computeSurfaceLayer(engine, seed, col, x, z);
                            StrataSurfaceProvider.SurfaceSample sample = provider.sample(x, z);

                            int expectedSolid = Math.clamp(col.height(), engine.bounds().minY(), engine.bounds().maxY());
                            assertEquals(expectedSolid, sample.topSolidY(),
                                "topSolidY mismatch at (" + x + "," + z + ") seed=" + seed);
                            assertEquals(expectedLayer.surface(), sample.surfaceBlock(),
                                "surfaceBlock mismatch at (" + x + "," + z + ") seed=" + seed);
                            assertEquals(expectedLayer.subsoil(), sample.subsurfaceBlock(),
                                "subsurfaceBlock mismatch at (" + x + "," + z + ") seed=" + seed);
                            assertEquals(expectedLayer.soilDepth(), sample.soilDepth(),
                                "soilDepth mismatch at (" + x + "," + z + ") seed=" + seed);
                            assertEquals(engine.surfaceBiome(x, z, col), sample.biome(),
                                "biome mismatch at (" + x + "," + z + ") seed=" + seed);

                            assertNotEquals(TerrainEngine.NO_WATER, sample.liquidTopY(),
                                "liquidTopY must never leak Integer.MIN_VALUE sentinel");

                            boolean submergedWater = col.waterLevel() != TerrainEngine.NO_WATER && col.waterLevel() > col.height();
                            int expectedLava = col.biome() == dev.stratafront.terrain.BiomeKind.VOLCANIC_CALDERA
                                ? engine.volcanoActiveLavaY(x, z) : TerrainEngine.NO_WATER;
                            boolean expectedHasLava = expectedLava != TerrainEngine.NO_WATER && expectedLava > col.height();

                            if (expectedHasLava) {
                                assertTrue(sample.hasLiquid());
                                assertEquals(Math.min(expectedLava, engine.bounds().maxY()), sample.liquidTopY());
                                assertEquals(Blocks.LAVA.defaultBlockState(), sample.liquidBlock());
                                assertEquals(sample.liquidTopY() + 1, sample.firstAirY());
                            } else if (submergedWater) {
                                assertTrue(sample.hasLiquid());
                                assertEquals(Math.min(col.waterLevel(), engine.bounds().maxY()), sample.liquidTopY());
                                assertEquals(Blocks.WATER.defaultBlockState(), sample.liquidBlock());
                                assertEquals(sample.liquidTopY() + 1, sample.firstAirY());
                            } else {
                                assertFalse(sample.hasLiquid());
                                assertEquals(sample.topSolidY(), sample.liquidTopY());
                                assertEquals(sample.topSolidY() + 1, sample.firstAirY());
                                assertTrue(sample.liquidBlock().isAir());
                            }
                        }
                    }
                }
            }
        }
    }

    @Test
    void tileBordersAndNegativeCoordsMatchPointSamplesWithoutSeams() {
        TerrainEngine engine = new TerrainEngine(-7282931717569368816L, TerrainSettings.defaults());
        try (StrataSurfaceProvider provider = StrataSurfaceProvider.forEngine("minecraft:overworld", engine)) {
            for (int seamZ : SEAM_COORDS) {
                for (int seamX : SEAM_COORDS) {
                    int x0 = seamX - 16;
                    int z0 = seamZ - 16;
                    AtomicInteger seen = new AtomicInteger();
                    boolean completed = provider.sampleTile(x0, z0, 32, 32, 1, (lx, lz, bx, bz, sample) -> {
                        if (bx == seamX || bz == seamZ) {
                            StrataSurfaceProvider.SurfaceSample direct = provider.sample(bx, bz);
                            assertEquals(direct, sample, "Tile sample diverged from point sample at (" + bx + "," + bz + ")");
                            seen.incrementAndGet();
                        }
                    });
                    assertTrue(completed);
                    assertTrue(seen.get() >= 63);
                }
            }

            // Adjacent coarse tiles (step=4) must agree across shared origin math and remain deterministic
            StrataSurfaceProvider.SurfaceSample[] tileA = provider.sampleTileCoalesced(-64, -64, 16, 16, 4);
            StrataSurfaceProvider.SurfaceSample[] tileB = provider.sampleTileCoalesced(-64, -64, 16, 16, 4);
            assertNotNull(tileA);
            assertArrayEquals(tileA, tileB);
        }
    }

    @Test
    void sameSeedWithDifferentSettingsHasDistinctIdentityAndZeroCacheLeakage() {
        long seed = -7282931717569368816L;
        TerrainSettings standard = TerrainSettings.defaults();
        TerrainSettings altered = new TerrainSettings(
            standard.temperature(), standard.humidity(), standard.erosion(), standard.scale() * 0.5,
            standard.mountains() * 0.35, standard.biomeRules(), standard.landscape(),
            standard.fieldShrubDensity(), standard.natural(), standard.options(),
            standard.waterfalls(), standard.caves(), standard.algorithmVersion()
        ).withOption(WorldOption.WATER_WIND_TRACES, 0);

        TerrainEngine engineA = new TerrainEngine(seed, standard, TerrainEngine.DEFAULT_BOUNDS);
        TerrainEngine engineB = new TerrainEngine(seed, altered, new WorldBounds(-64, 4032, 63));
        try (StrataSurfaceProvider pA = StrataSurfaceProvider.forEngine("minecraft:overworld", engineA);
             StrataSurfaceProvider pB = StrataSurfaceProvider.forEngine("minecraft:overworld", engineB)) {

            assertNotEquals(pA.identity().settingsFingerprint(), pB.identity().settingsFingerprint());
            assertNotEquals(pA.identity().bounds(), pB.identity().bounds());

            int diffCount = 0;
            for (int z = 2900; z <= 3020; z += 12) {
                for (int x = 1580; x <= 1700; x += 12) {
                    if (pA.sample(x, z).topSolidY() != pB.sample(x, z).topSolidY()) {
                        diffCount++;
                    }
                }
            }
            assertTrue(diffCount > 10, "Different mountain settings on same seed must produce distinct elevations");
        }
    }

    @Test
    void closingProviderCancelsTileSamplingCleanly() {
        TerrainEngine engine = new TerrainEngine(42L, TerrainSettings.defaults());
        StrataSurfaceProvider provider = StrataSurfaceProvider.forEngine("minecraft:overworld", engine);
        AtomicInteger calls = new AtomicInteger();
        boolean completed = provider.sampleTile(0, 0, 16, 16, 1, (lx, lz, bx, bz, sample) -> {
            if (calls.incrementAndGet() == 16) {
                provider.close();
            }
        });
        assertFalse(completed, "sampleTile must return false once provider is closed");
        assertTrue(provider.isClosed());
        assertEquals(16, calls.get(), "Tile loop must stop promptly after close()");
        assertNull(provider.sampleTileCoalesced(0, 0, 8, 8, 1));
    }
}
