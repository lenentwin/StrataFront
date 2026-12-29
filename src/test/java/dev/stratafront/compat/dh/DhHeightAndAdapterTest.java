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
import dev.stratafront.world.StrataLodSurfaceDecorator;
import dev.stratafront.world.StrataSurfaceProvider;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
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

    @Test
    void upgradedProxyTreeProfilesDifferentiateAllSpeciesAtSteps1_2AndPreventStep2ThickTrunkExplosion() {
        TerrainEngine engine = new TerrainEngine(123456789L, TerrainSettings.defaults(), TerrainEngine.DEFAULT_BOUNDS);
        StrataLodSurfaceDecorator decorator = new StrataLodSurfaceDecorator(engine);
        int width = 32;
        int ox = -16;
        int oz = -16;
        int groundY = 80;
        int baseY = groundY + 1;
        long vHash = 0x517CC1B727220A95L;

        // 1. Spruce vs Ancient Pine (tall bare trunk + narrow peak)
        var spruce1 = paint(decorator, ox, oz, width, 1, 0, 0, groundY, Blocks.SPRUCE_LOG.defaultBlockState(), Blocks.SPRUCE_LEAVES.defaultBlockState(),
            StrataLodSurfaceDecorator.WOOD_SPRUCE, StrataLodSurfaceDecorator.SHAPE_CONIFER, 2, vHash, 16, 4, 4);
        var pine1 = paint(decorator, ox, oz, width, 1, 0, 0, groundY, Blocks.SPRUCE_LOG.defaultBlockState(), Blocks.SPRUCE_LEAVES.defaultBlockState(),
            StrataLodSurfaceDecorator.WOOD_SPRUCE, StrataLodSurfaceDecorator.SHAPE_CONIFER, 4, vHash, 24, 4, 11);
        int spruceCenterTop1 = centerTop(spruce1, ox, oz, width, 1, 0, 0);
        assertTrue(spruceCenterTop1 > maxNeighborTop(spruce1, ox, oz, width, 1, 0, 0),
            "Spruce must have a sharp spire peak strictly higher than adjacent cells");
        assertTrue(minUpperBot(spruce1, width * width) <= baseY + 4,
            "Spruce skirt must droop at or below crown base instead of rising");
        assertTrue(minUpperBot(pine1, width * width) > minUpperBot(spruce1, width * width),
            "Ancient pine must have a taller bare trunk than regular spruce");
        assertTrue(countUpperCells(pine1, width * width) < countUpperCells(spruce1, width * width),
            "Ancient pine must have a narrower crown footprint than regular spruce of same radius");

        // Spruce at step=2: peak at center cell, strictly 1 trunk cell
        var spruce2 = paint(decorator, -32, -32, width, 2, 0, 0, groundY, Blocks.SPRUCE_LOG.defaultBlockState(), Blocks.SPRUCE_LEAVES.defaultBlockState(),
            StrataLodSurfaceDecorator.WOOD_SPRUCE, StrataLodSurfaceDecorator.SHAPE_CONIFER, 2, vHash, 16, 4, 4);
        assertEquals(baseY + 16, centerTop(spruce2, -32, -32, width, 2, 0, 0));
        assertTrue(centerTop(spruce2, -32, -32, width, 2, 0, 0) > maxNeighborTop(spruce2, -32, -32, width, 2, 0, 0));
        assertEquals(1, countLogCells(spruce2, width * width, Blocks.SPRUCE_LOG.defaultBlockState()),
            "Step=2 spruce trunk must be strictly 1 cell");

        // 2. Oak vs Dark Oak vs Pale Oak
        var oak1 = paint(decorator, ox, oz, width, 1, 0, 0, groundY, Blocks.OAK_LOG.defaultBlockState(), Blocks.OAK_LEAVES.defaultBlockState(),
            StrataLodSurfaceDecorator.WOOD_OAK, StrataLodSurfaceDecorator.SHAPE_ROUND, 2, vHash, 10, 4, 4);
        var darkOak1 = paint(decorator, ox, oz, width, 1, 0, 0, groundY, Blocks.DARK_OAK_LOG.defaultBlockState(), Blocks.DARK_OAK_LEAVES.defaultBlockState(),
            StrataLodSurfaceDecorator.WOOD_DARK_OAK, StrataLodSurfaceDecorator.SHAPE_ROUND, 3, vHash, 12, 5, 4);
        var paleOak1 = paint(decorator, ox, oz, width, 1, 0, 0, groundY, Blocks.PALE_OAK_LOG.defaultBlockState(), Blocks.PALE_OAK_LEAVES.defaultBlockState(),
            StrataLodSurfaceDecorator.WOOD_PALE_OAK, StrataLodSurfaceDecorator.SHAPE_ROUND, 2, vHash, 12, 4, 5);
        assertTrue(countUpperCells(darkOak1, width * width) > countUpperCells(oak1, width * width),
            "Dark oak mushroom crown must be wider than oak");
        assertTrue(countUpperCells(paleOak1, width * width) < countUpperCells(oak1, width * width),
            "Pale oak crown must be narrower than oak");
        assertEquals(baseY + 4, minUpperBot(darkOak1, width * width));
        assertEquals(baseY + 4, maxUpperBot(darkOak1, width * width),
            "Dark oak must have a heavy even base");
        assertTrue(minUpperBot(paleOak1, width * width) < baseY + 5,
            "Pale oak must have wispy hanging fringe below crownBotOffset");
        assertEquals(4, countLogCells(darkOak1, width * width, Blocks.DARK_OAK_LOG.defaultBlockState()),
            "Dark oak step=1 thickTrunk must be strictly 2x2 (4 cells)");

        // 3. Birch: slender tall spindle, strictly NOT a 2x2 pancake at step=2
        var birch1 = paint(decorator, ox, oz, width, 1, 0, 0, groundY, Blocks.BIRCH_LOG.defaultBlockState(), Blocks.BIRCH_LEAVES.defaultBlockState(),
            StrataLodSurfaceDecorator.WOOD_BIRCH, StrataLodSurfaceDecorator.SHAPE_COLUMN, 2, vHash, 13, 3, 6);
        var birch2 = paint(decorator, -32, -32, width, 2, 0, 0, groundY, Blocks.BIRCH_LOG.defaultBlockState(), Blocks.BIRCH_LEAVES.defaultBlockState(),
            StrataLodSurfaceDecorator.WOOD_BIRCH, StrataLodSurfaceDecorator.SHAPE_COLUMN, 2, vHash, 13, 3, 6);
        assertTrue(minUpperBot(birch1, width * width) >= baseY + 6, "Birch crown must stay lifted so white trunk is visible");
        assertEquals(1, countUpperCells(birch2, width * width),
            "Standard birch (crownR=3) at step=2 must stay slender (1 cell), not a 2x2 pancake");
        assertEquals(1, countLogCells(birch2, width * width, Blocks.BIRCH_LOG.defaultBlockState()));

        // 4. Poplar: narrow tall candle spire with peak +3..+4 and preserved autumn leaf variant
        BlockState orangePoplar = Blocks.ORANGE_POPLAR_LEAVES.defaultBlockState();
        var poplar1 = paint(decorator, ox, oz, width, 1, 0, 0, groundY, Blocks.POPLAR_LOG.defaultBlockState(), orangePoplar,
            StrataLodSurfaceDecorator.WOOD_POPLAR, StrataLodSurfaceDecorator.SHAPE_COLUMN, 2, vHash, 14, 3, 5);
        int poplarPeak = centerTop(poplar1, ox, oz, width, 1, 0, 0);
        assertTrue(poplarPeak >= baseY + 17 && poplarPeak <= baseY + 18,
            "Poplar spire peak must be +3..+4 above baseY+totalH, got " + (poplarPeak - (baseY + 14)));
        assertTrue(countUpperCellsMatching(poplar1, width * width, orangePoplar) > 0,
            "Poplar autumn leaf variant must be preserved");

        // 5. Willow: drooping curtain strands below crown base
        var willow1 = paint(decorator, ox, oz, width, 1, 0, 0, groundY, Blocks.OAK_LOG.defaultBlockState(), Blocks.OAK_LEAVES.defaultBlockState(),
            StrataLodSurfaceDecorator.WOOD_OAK, StrataLodSurfaceDecorator.SHAPE_WILLOW, 3, vHash, 12, 5, 5);
        assertTrue(minUpperBot(willow1, width * width) < baseY + 5,
            "Willow must have coherent hanging curtain strands below crownBotOffset");

        // 6. Jungle: high emergent umbrella + lower sub-crowns, 2x2 trunk at step=1, 1-cell trunk at step=2
        var jungle1 = paint(decorator, ox, oz, width, 1, 0, 0, groundY, Blocks.JUNGLE_LOG.defaultBlockState(), Blocks.JUNGLE_LEAVES.defaultBlockState(),
            StrataLodSurfaceDecorator.WOOD_JUNGLE, StrataLodSurfaceDecorator.SHAPE_EMERGENT, 4, vHash, 24, 6, 15);
        var jungle2 = paint(decorator, -32, -32, width, 2, 0, 0, groundY, Blocks.JUNGLE_LOG.defaultBlockState(), Blocks.JUNGLE_LEAVES.defaultBlockState(),
            StrataLodSurfaceDecorator.WOOD_JUNGLE, StrataLodSurfaceDecorator.SHAPE_EMERGENT, 4, vHash, 24, 6, 15);
        assertEquals(4, countLogCells(jungle1, width * width, Blocks.JUNGLE_LOG.defaultBlockState()),
            "Emergent jungle step=1 thickTrunk must be strictly 2x2 (4 cells)");
        assertEquals(1, countLogCells(jungle2, width * width, Blocks.JUNGLE_LOG.defaultBlockState()),
            "Emergent jungle step=2 trunk must NEVER explode past 1 cell");
        assertTrue(minUpperBot(jungle1, width * width) < baseY + 15,
            "Jungle must include lower side sub-crowns below main emergent base");

        // 7. Cherry: flat layered cloud disks
        var cherry1 = paint(decorator, ox, oz, width, 1, 0, 0, groundY, Blocks.CHERRY_LOG.defaultBlockState(), Blocks.CHERRY_LEAVES.defaultBlockState(),
            StrataLodSurfaceDecorator.WOOD_CHERRY, StrataLodSurfaceDecorator.SHAPE_BLOSSOM, 2, vHash, 11, 5, 5);
        assertTrue(maxUpperBot(cherry1, width * width) >= baseY + 4, "Cherry clouds must sit elevated on trunk");
        assertTrue(minUpperTop(cherry1, width * width) < baseY + 11, "Cherry secondary cloud disk must sit lower than main disk");

        // 8. Acacia: lean-shifted flat cap (1-2 blocks thick) + lower secondary cap + trunk connected
        var acacia1 = paint(decorator, ox, oz, width, 1, 0, 0, groundY, Blocks.ACACIA_LOG.defaultBlockState(), Blocks.ACACIA_LEAVES.defaultBlockState(),
            StrataLodSurfaceDecorator.WOOD_ACACIA, StrataLodSurfaceDecorator.SHAPE_UMBRELLA, 2, vHash, 11, 5, 7);
        assertTrue(countUpperCells(acacia1, width * width) > 0);
        boolean sawMainTop = false;
        boolean sawLowerTop = false;
        for (int i = 0; i < width * width; i++) {
            if (acacia1.hasUpper(i)) {
                int thick = acacia1.upperTop[i] - acacia1.upperBot[i];
                assertTrue(thick >= 1 && thick <= 2, "Acacia cap must be strictly 1-2 blocks thick, got " + thick);
                if (acacia1.upperTop[i] == baseY + 11) sawMainTop = true;
                else if (acacia1.upperTop[i] <= baseY + 9 && acacia1.upperTop[i] >= baseY + 7) sawLowerTop = true;
            }
        }
        assertTrue(sawMainTop && sawLowerTop, "Acacia must have both main flat cap and lower secondary cap");
        assertEquals(1, countLogCells(acacia1, width * width, Blocks.ACACIA_LOG.defaultBlockState()));

        // 9. Mangrove: flat low umbrella + MANGROVE_ROOTS prop cluster at step=1 and step=2
        var mangrove1 = paint(decorator, ox, oz, width, 1, 0, 0, groundY, Blocks.MANGROVE_LOG.defaultBlockState(), Blocks.MANGROVE_LEAVES.defaultBlockState(),
            StrataLodSurfaceDecorator.WOOD_MANGROVE, StrataLodSurfaceDecorator.SHAPE_MANGROVE, 2, vHash, 10, 4, 3);
        var mangrove2 = paint(decorator, -32, -32, width, 2, 0, 0, groundY, Blocks.MANGROVE_LOG.defaultBlockState(), Blocks.MANGROVE_LEAVES.defaultBlockState(),
            StrataLodSurfaceDecorator.WOOD_MANGROVE, StrataLodSurfaceDecorator.SHAPE_MANGROVE, 2, vHash, 10, 4, 3);
        assertTrue(countLowerCellsMatching(mangrove1, width * width, Blocks.MANGROVE_ROOTS.defaultBlockState()) > 0,
            "Mangrove step=1 must emit MANGROVE_ROOTS cluster");
        assertTrue(countLowerCellsMatching(mangrove2, width * width, Blocks.MANGROVE_ROOTS.defaultBlockState()) > 0,
            "Mangrove step=2 must emit MANGROVE_ROOTS cluster");

        // 10. Verify zero step=2 thickTrunk explosion for LARGE oak/dark_oak/spruce as well
        var largeOak2 = paint(decorator, -32, -32, width, 2, 0, 0, groundY, Blocks.OAK_LOG.defaultBlockState(), Blocks.OAK_LEAVES.defaultBlockState(),
            StrataLodSurfaceDecorator.WOOD_OAK, StrataLodSurfaceDecorator.SHAPE_ROUND, 4, vHash, 18, 6, 7);
        var darkOak2 = paint(decorator, -32, -32, width, 2, 0, 0, groundY, Blocks.DARK_OAK_LOG.defaultBlockState(), Blocks.DARK_OAK_LEAVES.defaultBlockState(),
            StrataLodSurfaceDecorator.WOOD_DARK_OAK, StrataLodSurfaceDecorator.SHAPE_ROUND, 4, vHash, 16, 6, 5);
        assertEquals(1, countLogCells(largeOak2, width * width, Blocks.OAK_LOG.defaultBlockState()),
            "LARGE oak step=2 trunk must be strictly 1 cell");
        assertEquals(1, countLogCells(darkOak2, width * width, Blocks.DARK_OAK_LOG.defaultBlockState()),
            "DARK_OAK step=2 trunk must be strictly 1 cell");
    }

    @Test
    void coarseCanopyAllowsAlpineSpruceUpToSlope1AndProducesCoherentStep4Overlays() {
        TerrainEngine engine = new TerrainEngine(-7282931717569368816L, TerrainSettings.defaults(), TerrainEngine.DEFAULT_BOUNDS);
        dev.stratafront.trees.ForestDecorator.LodForestSampler sampler =
            dev.stratafront.trees.ForestDecorator.LodForestSampler.create(engine);
        int alpineSpruceHits = 0;
        for (int z = -2048; z <= 2048; z += 64) {
            for (int x = -2048; x <= 2048; x += 64) {
                boolean hit = sampler.sampleCoarseCanopy(
                    x, z, 4, BiomeKind.JAGGED_PEAKS, 180, false, 0.88,
                    (log, leaves, woodOrd, shape, hash, bot, totalH) -> {
                        assertEquals(StrataLodSurfaceDecorator.WOOD_SPRUCE, woodOrd);
                        assertEquals(StrataLodSurfaceDecorator.SHAPE_CONIFER, shape);
                        assertTrue(totalH >= 6);
                    }
                );
                if (hit) alpineSpruceHits++;
            }
        }
        assertTrue(alpineSpruceHits > 0, "Alpine spruce must be reachable on slopes in (0.72..1.0] at topSolidY >= 138");

        // Non-alpine biome on slope > 0.72 must still be rejected
        assertFalse(sampler.sampleCoarseCanopy(
            0, 0, 4, BiomeKind.PLAINS, 90, false, 0.85,
            (log, leaves, woodOrd, shape, hash, bot, totalH) -> fail("Plains must not spawn trees on slope 0.85")
        ));

        // Step=4 decorateCoarseColumn must emit strictly valid ascending spans
        StrataLodSurfaceDecorator decorator = new StrataLodSurfaceDecorator(engine);
        int coarseHits = 0;
        for (int z = -512; z <= 512; z += 16) {
            for (int x = -512; x <= 512; x += 16) {
                StrataSurfaceProvider.SurfaceSample sample = new StrataSurfaceProvider.SurfaceSample(
                    90, 90, false, 91,
                    Blocks.GRASS_BLOCK.defaultBlockState(), Blocks.DIRT.defaultBlockState(), 3,
                    Blocks.AIR.defaultBlockState(), false, BiomeKind.FOREST, 0.1
                );
                boolean hit = decorator.decorateCoarseColumn(x, z, 4, sample, (lb, lt, lBlk, ub, ut, uBlk) -> {
                    assertNotNull(uBlk);
                    assertTrue(ut > ub && ub >= 91);
                    if (lBlk != null) {
                        assertTrue(lt > lb && lb >= 91 && lt <= ub);
                    }
                });
                if (hit) coarseHits++;
            }
        }
        assertTrue(coarseHits > 0, "Expected coarse step=4 forest canopy overlays");
    }

    private static StrataLodSurfaceDecorator.TileOverlay paint(
        StrataLodSurfaceDecorator decorator, int ox, int oz, int width, int step,
        int tx, int tz, int groundY, BlockState log, BlockState leaves,
        int woodOrd, int crownShape, int sizeOrd, long vHash, int totalH, int crownR, int crownBot
    ) {
        StrataLodSurfaceDecorator.TileOverlay ov = new StrataLodSurfaceDecorator.TileOverlay(width * width);
        ov.reset(width * width);
        decorator.paintTree(ov, ox, oz, width, step, tx, tz, groundY, log, leaves, woodOrd, crownShape, sizeOrd, vHash, totalH, crownR, crownBot);
        return ov;
    }

    private static int centerTop(StrataLodSurfaceDecorator.TileOverlay ov, int ox, int oz, int width, int step, int tx, int tz) {
        int lx = Math.floorDiv(tx - ox, step);
        int lz = Math.floorDiv(tz - oz, step);
        int idx = lz * width + lx;
        return ov.hasUpper(idx) ? ov.upperTop[idx] : Integer.MIN_VALUE;
    }

    private static int maxNeighborTop(StrataLodSurfaceDecorator.TileOverlay ov, int ox, int oz, int width, int step, int tx, int tz) {
        int cx = Math.floorDiv(tx - ox, step);
        int cz = Math.floorDiv(tz - oz, step);
        int max = Integer.MIN_VALUE;
        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                if (dx == 0 && dz == 0) continue;
                int idx = (cz + dz) * width + (cx + dx);
                if (ov.hasUpper(idx) && ov.upperTop[idx] > max) max = ov.upperTop[idx];
            }
        }
        return max;
    }

    private static int minUpperBot(StrataLodSurfaceDecorator.TileOverlay ov, int size) {
        int min = Integer.MAX_VALUE;
        for (int i = 0; i < size; i++) {
            if (ov.hasUpper(i) && ov.upperBot[i] < min) min = ov.upperBot[i];
        }
        return min;
    }

    private static int maxUpperBot(StrataLodSurfaceDecorator.TileOverlay ov, int size) {
        int max = Integer.MIN_VALUE;
        for (int i = 0; i < size; i++) {
            if (ov.hasUpper(i) && ov.upperBot[i] > max) max = ov.upperBot[i];
        }
        return max;
    }

    private static int minUpperTop(StrataLodSurfaceDecorator.TileOverlay ov, int size) {
        int min = Integer.MAX_VALUE;
        for (int i = 0; i < size; i++) {
            if (ov.hasUpper(i) && ov.upperTop[i] < min) min = ov.upperTop[i];
        }
        return min;
    }

    private static int countUpperCells(StrataLodSurfaceDecorator.TileOverlay ov, int size) {
        int count = 0;
        for (int i = 0; i < size; i++) {
            if (ov.hasUpper(i)) count++;
        }
        return count;
    }

    private static int countUpperCellsMatching(StrataLodSurfaceDecorator.TileOverlay ov, int size, BlockState block) {
        int count = 0;
        for (int i = 0; i < size; i++) {
            if (ov.hasUpper(i) && ov.upperBlock[i] == block) count++;
        }
        return count;
    }

    private static int countLowerCellsMatching(StrataLodSurfaceDecorator.TileOverlay ov, int size, BlockState block) {
        int count = 0;
        for (int i = 0; i < size; i++) {
            if (ov.hasLower(i) && ov.lowerBlock[i] == block) count++;
        }
        return count;
    }

    private static int countLogCells(StrataLodSurfaceDecorator.TileOverlay ov, int size, BlockState log) {
        return countLowerCellsMatching(ov, size, log);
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
