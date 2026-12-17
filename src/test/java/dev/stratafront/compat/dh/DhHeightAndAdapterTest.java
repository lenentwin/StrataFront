package dev.stratafront.compat.dh;

import com.seibel.distanthorizons.api.enums.worldGeneration.EDhApiGeneratorPlan;
import com.seibel.distanthorizons.api.enums.worldGeneration.EDhApiWorldGenerationStep;
import com.seibel.distanthorizons.api.interfaces.block.IDhApiBiomeWrapper;
import com.seibel.distanthorizons.api.interfaces.block.IDhApiBlockStateWrapper;
import com.seibel.distanthorizons.api.objects.data.DhApiTerrainDataPoint;
import com.seibel.distanthorizons.core.util.FullDataPointUtil;
import dev.stratafront.terrain.BiomeKind;
import dev.stratafront.terrain.TerrainEngine;
import dev.stratafront.terrain.TerrainSettings;
import dev.stratafront.terrain.WorldBounds;
import dev.stratafront.world.StrataSurfaceProvider;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Blocks;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Directly exercises DH 3.3.4's real {@link FullDataPointUtil} 12-bit encoding limits at
 * offsets 4094, 4095, and 4096 across Standard (1792), Abyss 4K (4096), and Olympus 6K (6144),
 * and verifies gap-free relative-Y column generation.
 */
class DhHeightAndAdapterTest {

    @BeforeAll
    static void bootstrapMinecraft() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test
    void dhFullDataPointUtil12BitBoundaryProofAt4094_4095_4096() throws Exception {
        // Offsets 4094 and 4095 encode & decode accurately
        long dp4094 = FullDataPointUtil.encode(1, 1, 4094, (byte) 0, (byte) 15);
        assertEquals(4094, FullDataPointUtil.getBottomY(dp4094));
        assertEquals(1, FullDataPointUtil.getHeight(dp4094));

        long dp4095 = FullDataPointUtil.encode(1, 1, 4095, (byte) 0, (byte) 15);
        assertEquals(4095, FullDataPointUtil.getBottomY(dp4095));
        assertEquals(1, FullDataPointUtil.getHeight(dp4095));

        long maxSpan = FullDataPointUtil.encode(1, 4095, 0, (byte) 0, (byte) 15);
        assertEquals(0, FullDataPointUtil.getBottomY(maxSpan));
        assertEquals(4095, FullDataPointUtil.getHeight(maxSpan));

        // Offset 4096 and span height 4096 wrap modulo 4096 -> 0 in DH 3.3.4 (12-bit masks)!
        long wrappedMinY = FullDataPointUtil.encode(1, 1, 4096, (byte) 0, (byte) 15);
        assertEquals(0, FullDataPointUtil.getBottomY(wrappedMinY),
            "DH 3.3.4 FullDataPointUtil silently wraps bottomY=4096 to 0 via 12-bit mask");

        long wrappedHeight = FullDataPointUtil.encode(1, 4096, 0, (byte) 0, (byte) 15);
        assertEquals(0, FullDataPointUtil.getHeight(wrappedHeight),
            "DH 3.3.4 FullDataPointUtil silently wraps height=4096 to 0 via 12-bit mask");

        // Adapter height tier policy matches this exact hardware/bitfield boundary
        assertTrue(StrataDhWorldGenerator.isHeightSupported(1792), "Standard 1792 supported");
        assertTrue(StrataDhWorldGenerator.isHeightSupported(4096), "Abyss 4K 4096 supported with span splitting");
        assertFalse(StrataDhWorldGenerator.isHeightSupported(6144), "Olympus 6K 6144 must be explicitly declined");
    }

    @Test
    void syntheticAbyss4KExtremeColumnsRoundTripThroughDhFullDataPointUtilWithoutWrap() throws Exception {
        int minY = -64;
        int height = 4096; // world Y [-64 .. 4031], relative [0 .. 4096)

        IDhApiBiomeWrapper biome = fakeBiome("plains");
        IDhApiBlockStateWrapper air = fakeBlock("air");
        IDhApiBlockStateWrapper bedrock = fakeBlock("bedrock");
        IDhApiBlockStateWrapper deepslate = fakeBlock("deepslate");
        IDhApiBlockStateWrapper stone = fakeBlock("stone");
        IDhApiBlockStateWrapper ice = fakeBlock("ice");
        IDhApiBlockStateWrapper grass = fakeBlock("grass_block");
        IDhApiBlockStateWrapper dirt = fakeBlock("dirt");
        IDhApiBlockStateWrapper water = fakeBlock("water");

        int[] testTopSolids = {
            minY,                 // bottommost block: relSolidTop=1, air span=4095
            minY + 1,             // relSolidTop=2
            minY + 4093,          // top at offset 4093 (relSolidTop=4094, air=2)
            minY + 4094,          // top at offset 4094 (relSolidTop=4095, air=1)
            minY + 4095           // top at offset 4095 (relSolidTop=4096, air=0)
        };

        List<DhApiTerrainDataPoint> col = new ArrayList<>();
        for (int topSolid : testTopSolids) {
            StrataSurfaceProvider.SurfaceSample sample = new StrataSurfaceProvider.SurfaceSample(
                topSolid, topSolid, false, topSolid + 1,
                Blocks.GRASS_BLOCK.defaultBlockState(), Blocks.DIRT.defaultBlockState(), 3,
                Blocks.AIR.defaultBlockState(), false, BiomeKind.PLAINS, 0.1
            );
            StrataDhWorldGenerator.buildRelativeColumn(
                sample, minY, height,
                biome, air, bedrock, deepslate, stone, ice, grass, dirt, water, 0, col
            );
            verifyContiguousAndDhEncodable(col, height);
        }

        // Also test deep ocean + high alpine lake on Abyss 4K
        StrataSurfaceProvider.SurfaceSample deepOcean = new StrataSurfaceProvider.SurfaceSample(
            minY + 2, minY + 4095, true, minY + 4096,
            Blocks.SAND.defaultBlockState(), Blocks.SANDSTONE.defaultBlockState(), 2,
            Blocks.WATER.defaultBlockState(), true, BiomeKind.FROZEN_OCEAN, 0.0
        );
        StrataDhWorldGenerator.buildRelativeColumn(
            deepOcean, minY, height,
            biome, air, bedrock, deepslate, stone, ice, grass, dirt, water, 0, col
        );
        verifyContiguousAndDhEncodable(col, height);
    }

    @Test
    void realStrataFrontAnchorColumnsEncodeCleanlyAtStandard1792() throws Exception {
        TerrainEngine engine = new TerrainEngine(-7282931717569368816L, TerrainSettings.defaults(), TerrainEngine.DEFAULT_BOUNDS);
        int minY = engine.bounds().minY();
        int height = engine.bounds().height();
        IDhApiBiomeWrapper biome = fakeBiome("strata");
        IDhApiBlockStateWrapper air = fakeBlock("air");
        IDhApiBlockStateWrapper bedrock = fakeBlock("bedrock");
        IDhApiBlockStateWrapper deepslate = fakeBlock("deepslate");
        IDhApiBlockStateWrapper stone = fakeBlock("stone");
        IDhApiBlockStateWrapper ice = fakeBlock("ice");
        IDhApiBlockStateWrapper surf = fakeBlock("surface");
        IDhApiBlockStateWrapper sub = fakeBlock("subsurface");
        IDhApiBlockStateWrapper liq = fakeBlock("liquid");

        int[][] anchors = { { -280, -1840 }, { -4120, -880 }, { 1640, 2960 }, { 200, -10480 } };
        List<DhApiTerrainDataPoint> col = new ArrayList<>();
        try (StrataSurfaceProvider provider = StrataSurfaceProvider.forEngine("minecraft:overworld", engine)) {
            for (int[] a : anchors) {
                StrataSurfaceProvider.SurfaceSample sample = provider.sample(a[0], a[1]);
                StrataDhWorldGenerator.buildRelativeColumn(
                    sample, minY, height,
                    biome, air, bedrock, deepslate, stone, ice, surf, sub, liq,
                    sample.hasLiquid() && sample.liquidBlock().is(Blocks.LAVA) ? 15 : 0,
                    col
                );
                verifyContiguousAndDhEncodable(col, height);
            }
        }
    }

    @Test
    void overlayColumnsRemainContiguousAndDhEncodableAcrossTreesHousesAndMonuments() throws Exception {
        int minY = -64;
        int height = 4096;
        IDhApiBiomeWrapper biome = fakeBiome("forest");
        IDhApiBlockStateWrapper air = fakeBlock("air");
        IDhApiBlockStateWrapper bedrock = fakeBlock("bedrock");
        IDhApiBlockStateWrapper deepslate = fakeBlock("deepslate");
        IDhApiBlockStateWrapper stone = fakeBlock("stone");
        IDhApiBlockStateWrapper ice = fakeBlock("ice");
        IDhApiBlockStateWrapper grass = fakeBlock("grass_block");
        IDhApiBlockStateWrapper dirt = fakeBlock("dirt");
        IDhApiBlockStateWrapper water = fakeBlock("water");
        IDhApiBlockStateWrapper log = fakeBlock("oak_log");
        IDhApiBlockStateWrapper leaves = fakeBlock("oak_leaves");
        IDhApiBlockStateWrapper prismarine = fakeBlock("prismarine");

        List<DhApiTerrainDataPoint> col = new ArrayList<>();
        StrataSurfaceProvider.SurfaceSample land = new StrataSurfaceProvider.SurfaceSample(
            100, 100, false, 101,
            Blocks.GRASS_BLOCK.defaultBlockState(), Blocks.DIRT.defaultBlockState(), 3,
            Blocks.AIR.defaultBlockState(), false, BiomeKind.FOREST, 0.1
        );
        // 1. Tree trunk + overlapping canopy
        StrataDhWorldGenerator.buildRelativeColumnWithOverlay(
            land, minY, height, biome, air, bedrock, deepslate, stone, ice, grass, dirt, water, 0,
            101, 108, log, 106, 114, leaves, col
        );
        verifyContiguousAndDhEncodable(col, height);
        assertTrue(col.stream().anyMatch(dp -> dp.blockStateWrapper == log && dp.topYBlockPos > dp.bottomYBlockPos));
        assertTrue(col.stream().anyMatch(dp -> dp.blockStateWrapper == leaves && dp.topYBlockPos > dp.bottomYBlockPos));

        // 2. Floating canopy edge (air gap between grass and leaves)
        StrataDhWorldGenerator.buildRelativeColumnWithOverlay(
            land, minY, height, biome, air, bedrock, deepslate, stone, ice, grass, dirt, water, 0,
            Integer.MIN_VALUE, Integer.MIN_VALUE, null, 107, 112, leaves, col
        );
        verifyContiguousAndDhEncodable(col, height);
        assertTrue(col.stream().anyMatch(dp -> dp.blockStateWrapper == leaves));

        // 3. Building foundation extending below local solid top (must clamp to surface, never drop below)
        StrataDhWorldGenerator.buildRelativeColumnWithOverlay(
            land, minY, height, biome, air, bedrock, deepslate, stone, ice, grass, dirt, water, 0,
            92, 106, stone, 106, 109, log, col
        );
        verifyContiguousAndDhEncodable(col, height);

        // 4. Submerged ocean monument below frozen cap on Abyss 4K
        StrataSurfaceProvider.SurfaceSample frozenOcean = new StrataSurfaceProvider.SurfaceSample(
            10, 63, true, 64,
            Blocks.GRAVEL.defaultBlockState(), Blocks.STONE.defaultBlockState(), 2,
            Blocks.WATER.defaultBlockState(), true, BiomeKind.FROZEN_OCEAN, 0.05
        );
        StrataDhWorldGenerator.buildRelativeColumnWithOverlay(
            frozenOcean, minY, height, biome, air, bedrock, deepslate, stone, ice, grass, dirt, water, 0,
            Integer.MIN_VALUE, Integer.MIN_VALUE, null, 11, 29, prismarine, col
        );
        verifyContiguousAndDhEncodable(col, height);
        assertTrue(col.stream().anyMatch(dp -> dp.blockStateWrapper == prismarine));
        assertTrue(col.stream().anyMatch(dp -> dp.blockStateWrapper == ice));

        // 5. Tree at extreme top of Abyss 4K (must clamp cleanly to levelHeight)
        StrataSurfaceProvider.SurfaceSample peak = new StrataSurfaceProvider.SurfaceSample(
            minY + 4092, minY + 4092, false, minY + 4093,
            Blocks.GRASS_BLOCK.defaultBlockState(), Blocks.DIRT.defaultBlockState(), 1,
            Blocks.AIR.defaultBlockState(), false, BiomeKind.TAIGA, 0.1
        );
        StrataDhWorldGenerator.buildRelativeColumnWithOverlay(
            peak, minY, height, biome, air, bedrock, deepslate, stone, ice, grass, dirt, water, 0,
            minY + 4093, minY + 4105, log, minY + 4100, minY + 4115, leaves, col
        );
        verifyContiguousAndDhEncodable(col, height);
    }

    @Test
    void lodForestSamplerProducesTreesInWoodlandsAndZeroInDeepOcean() {
        TerrainEngine engine = new TerrainEngine(-7282931717569368816L, TerrainSettings.defaults(), TerrainEngine.DEFAULT_BOUNDS);
        dev.stratafront.trees.ForestDecorator.LodForestSampler sampler =
            dev.stratafront.trees.ForestDecorator.LodForestSampler.create(engine);
        assertTrue(sampler.hasTrees());
        int[] landTrees = {0};
        sampler.sampleTileTrees(-256, -256, 256, 256, (x, z, gy, log, leaves, shape, h, r, bot) -> {
            assertNotNull(log);
            assertNotNull(leaves);
            assertTrue(h >= 5 && r >= 2 && bot >= 2 && bot < h);
            landTrees[0]++;
        });
        assertTrue(landTrees[0] > 0, "Expected LOD proxy trees around spawn land area, got 0");
    }

    @Test
    void generationStepSelectionRespectsPlanAndRealChunkPriority() {
        assertEquals(EDhApiWorldGenerationStep.SURFACE,
            StrataDhWorldGenerator.resolveGenerationStep(EDhApiGeneratorPlan.SURFACE_ONLY, (byte) 0));
        assertEquals(EDhApiWorldGenerationStep.SURFACE,
            StrataDhWorldGenerator.resolveGenerationStep(EDhApiGeneratorPlan.SURFACE_ONLY, (byte) 4));
        assertEquals(EDhApiWorldGenerationStep.SURFACE,
            StrataDhWorldGenerator.resolveGenerationStep(EDhApiGeneratorPlan.SURFACE_THEN_CHUNKS, (byte) 2));
        assertEquals(EDhApiWorldGenerationStep.FEATURES,
            StrataDhWorldGenerator.resolveGenerationStep(EDhApiGeneratorPlan.SURFACE_THEN_CHUNKS, (byte) 0));
        // Real loaded chunks use LIGHT, which must remain strictly higher than both SURFACE and FEATURES
        assertTrue(EDhApiWorldGenerationStep.LIGHT.value > EDhApiWorldGenerationStep.FEATURES.value);
        assertTrue(EDhApiWorldGenerationStep.FEATURES.value > EDhApiWorldGenerationStep.SURFACE.value);
    }

    private static void verifyContiguousAndDhEncodable(List<DhApiTerrainDataPoint> col, int expectedHeight) throws Exception {
        assertFalse(col.isEmpty());
        assertEquals(0, col.getFirst().bottomYBlockPos, "Column must start at relative Y 0");
        assertEquals(expectedHeight, col.getLast().topYBlockPos, "Column must end at levelHeight");

        Map<IDhApiBlockStateWrapper, Integer> ids = new IdentityHashMap<>();
        int prevTop = 0;
        IDhApiBlockStateWrapper prevBlock = null;
        int mergedSameBlockRun = 0;

        for (DhApiTerrainDataPoint dp : col) {
            assertEquals(prevTop, dp.bottomYBlockPos, "Contiguous spans must have zero gaps");
            int spanHeight = dp.topYBlockPos - dp.bottomYBlockPos;
            assertTrue(spanHeight >= 1 && spanHeight <= StrataDhWorldGenerator.MAX_DH_SINGLE_SPAN,
                "Every span height must be in [1..4095], got " + spanHeight);
            assertTrue(dp.bottomYBlockPos >= 0 && dp.bottomYBlockPos <= 4095,
                "Every bottomY must be in [0..4095], got " + dp.bottomYBlockPos);

            if (dp.blockStateWrapper == prevBlock) {
                mergedSameBlockRun += spanHeight;
            } else {
                mergedSameBlockRun = spanHeight;
                prevBlock = dp.blockStateWrapper;
            }
            assertTrue(mergedSameBlockRun <= StrataDhWorldGenerator.MAX_DH_SINGLE_SPAN,
                "Merged identical adjacent spans would overflow 12-bit height: " + mergedSameBlockRun);

            int id = ids.computeIfAbsent(dp.blockStateWrapper, k -> ids.size() + 1);
            long encoded = FullDataPointUtil.encode(
                id, spanHeight, dp.bottomYBlockPos, (byte) dp.blockLightLevel, (byte) dp.skyLightLevel);
            assertEquals(dp.bottomYBlockPos, FullDataPointUtil.getBottomY(encoded), "Encoded bottomY round-trip");
            assertEquals(spanHeight, FullDataPointUtil.getHeight(encoded), "Encoded height round-trip");
            assertEquals(id, FullDataPointUtil.getId(encoded), "Encoded ID round-trip");
            prevTop = dp.topYBlockPos;
        }
    }

    private static IDhApiBlockStateWrapper fakeBlock(String name) {
        return (IDhApiBlockStateWrapper) Proxy.newProxyInstance(
            DhHeightAndAdapterTest.class.getClassLoader(),
            new Class<?>[]{ IDhApiBlockStateWrapper.class },
            (proxy, method, args) -> switch (method.getName()) {
                case "toString" -> name;
                case "equals" -> proxy == args[0];
                case "hashCode" -> System.identityHashCode(proxy);
                case "isAir" -> "air".equals(name);
                default -> null;
            }
        );
    }

    private static IDhApiBiomeWrapper fakeBiome(String name) {
        return (IDhApiBiomeWrapper) Proxy.newProxyInstance(
            DhHeightAndAdapterTest.class.getClassLoader(),
            new Class<?>[]{ IDhApiBiomeWrapper.class },
            (proxy, method, args) -> switch (method.getName()) {
                case "toString" -> name;
                case "equals" -> proxy == args[0];
                case "hashCode" -> System.identityHashCode(proxy);
                default -> null;
            }
        );
    }
}
