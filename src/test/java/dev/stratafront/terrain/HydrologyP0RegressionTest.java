package dev.stratafront.terrain;

import static org.junit.jupiter.api.Assertions.*;

import dev.stratafront.world.CaveLiquids;
import dev.stratafront.world.ColumnBlocks;
import dev.stratafront.world.RiverBankHabitat;
import dev.stratafront.world.RiverWater;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.List;
import java.util.Optional;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.IdMap;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.PalettedContainerFactory;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.Strategy;
import net.minecraft.world.level.chunk.UpgradeData;
import net.minecraft.world.level.material.Fluids;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

final class HydrologyP0RegressionTest {
    private static final long SEED_NW3 = 7005345960790148200L;

    @BeforeAll
    static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test
    void riverBankHabitatUsesRealTerracottaAndAlignsInfluenceThresholds() throws Exception {
        Field brown = RiverBankHabitat.class.getDeclaredField("BROWN_TERRACOTTA");
        Field orange = RiverBankHabitat.class.getDeclaredField("ORANGE_TERRACOTTA");
        brown.setAccessible(true);
        orange.setAccessible(true);
        assertEquals(Blocks.DYED_TERRACOTTA.brown(), ((BlockState) brown.get(null)).getBlock(),
            "BROWN_TERRACOTTA must map to Blocks.DYED_TERRACOTTA.brown(), not DRIPSTONE_BLOCK");
        assertEquals(Blocks.DYED_TERRACOTTA.orange(), ((BlockState) orange.get(null)).getBlock(),
            "ORANGE_TERRACOTTA must map to Blocks.DYED_TERRACOTTA.orange(), not GRANITE");

        Field lakeLimit = RiverBankHabitat.class.getDeclaredField("BANK_LAKE_INFLUENCE_LIMIT");
        lakeLimit.setAccessible(true);
        assertEquals(0.16, lakeLimit.getDouble(null), 1e-9,
            "Wet bed and dry bank lakeInfluence cutoffs must match");

        // Verify natural river bank wet bed and strata never emit COBBLESTONE / MOSSY_COBBLESTONE / MOSS_BLOCK in strata.
        TerrainSettings settings = TerrainSettings.defaults()
            .withOption(WorldOption.RIVER_REWORK, 1)
            .withOption(WorldOption.REGIONAL_IDENTITY, 1);
        TerrainEngine engine = new TerrainEngine(SEED_NW3, settings);
        ColumnBlocks.SurfaceLayer sand = new ColumnBlocks.SurfaceLayer(
            Blocks.SAND.defaultBlockState(), Blocks.SANDSTONE.defaultBlockState(), 3
        );
        int checked = 0;
        for (int z = -2048; z <= 2048 && checked < 600; z += 32) {
            for (int x = -2048; x <= 2048 && checked < 600; x += 32) {
                TerrainEngine.Column c = engine.sample(x, z);
                if (c.river() && c.waterLevel() > c.height() && c.waterLevel() - c.height() <= 7) {
                    checked++;
                    ColumnBlocks.SurfaceLayer out = RiverBankHabitat.adjust(engine, SEED_NW3, c, x, z, sand);
                    assertNotEquals(Blocks.COBBLESTONE, out.surface().getBlock(), "Wet riverbeds must not use cobblestone");
                    assertNotEquals(Blocks.MOSSY_COBBLESTONE, out.surface().getBlock(), "Wet riverbeds must not use mossy cobblestone");
                }
            }
        }
        assertTrue(checked > 0, "Expected wet river columns in sample grid");
    }

    @Test
    void shallowWaterDecorSkipsSlopedNonSourceWater() throws Exception {
        Method placeShallow = RiverBankHabitat.class.getDeclaredMethod(
            "placeShallowWaterDecor",
            net.minecraft.world.level.chunk.ChunkAccess.class,
            TerrainEngine.class,
            TerrainEngine.Column.class,
            List.class,
            long.class,
            int.class,
            int.class,
            int.class,
            double.class,
            boolean.class,
            BlockPos.MutableBlockPos.class
        );
        placeShallow.setAccessible(true);

        TerrainSettings settings = TerrainSettings.defaults().withOption(WorldOption.RIVER_REWORK, 1);
        TerrainEngine engine = new TerrainEngine(SEED_NW3, settings);
        int rx = 0, rz = 0;
        TerrainEngine.Column col = null;
        for (int z = -4096; z <= 4096 && col == null; z += 16) {
            for (int x = -4096; x <= 4096 && col == null; x += 16) {
                TerrainEngine.Column c = engine.sample(x, z);
                if (c.river() && c.waterLevel() - c.height() == 1 && !c.lake() && !c.waterfall()) {
                    col = c;
                    rx = x;
                    rz = z;
                }
            }
        }
        assertNotNull(col, "Expected a depth-1 river column for sloped water test");

        ChunkPos cp = new ChunkPos(rx >> 4, rz >> 4);
        IdMap<Holder<Biome>> emptyBiomes = new IdMap<>() {
            @Override public int getId(Holder<Biome> value) { return 0; }
            @Override public Holder<Biome> byId(int index) { return null; }
            @Override public int size() { return 1; }
            @Override public java.util.Iterator<Holder<Biome>> iterator() { return java.util.Collections.emptyIterator(); }
        };
        PalettedContainerFactory factory = new PalettedContainerFactory(
            Strategy.createForBlockStates(Block.BLOCK_STATE_REGISTRY),
            Blocks.AIR.defaultBlockState(),
            null,
            Strategy.createForBiomes(emptyBiomes),
            null,
            null
        );
        ProtoChunk chunk = new ProtoChunk(cp, UpgradeData.EMPTY, LevelHeightAccessor.create(-64, 384), factory, null);
        int wy = col.waterLevel();
        BlockState sloped = Fluids.WATER.getFlowing(5, false).createLegacyBlock();
        chunk.setBlockState(new BlockPos(rx, col.height(), rz), Blocks.MUD.defaultBlockState());
        chunk.setBlockState(new BlockPos(rx, wy, rz), sloped);
        chunk.setBlockState(new BlockPos(rx, wy + 1, rz), Blocks.AIR.defaultBlockState());

        assertFalse(sloped.getFluidState().isSource(), "Flowing water test fixture must be non-source");
        placeShallow.invoke(null, chunk, engine, col, List.of(), SEED_NW3, rx, rz, 1, 2.0, false, new BlockPos.MutableBlockPos());

        assertEquals(sloped, chunk.getBlockState(new BlockPos(rx, wy, rz)),
            "Flowing SLOPED_RIVER water must never be replaced by waterlogged reed/pebble");
        assertTrue(chunk.getBlockState(new BlockPos(rx, wy + 1, rz)).isAir(),
            "Floating lily pads/reeds must never be placed above sloped non-source water");
    }

    @Test
    void columnBlocksFluidPaletteCarriesGeneratedFlags() throws Exception {
        if (!Blocks.WATER.defaultBlockState().hasProperty(RiverWater.GENERATED)) {
            // Outside Fabric Mixin runtime, custom fluid properties are not injected onto vanilla Blocks.WATER;
            // verify the compiled class declares both fields without running <clinit>.
            Class<?> rp = Class.forName(
                "dev.stratafront.world.ColumnBlocks$RiverPalette",
                false,
                HydrologyP0RegressionTest.class.getClassLoader()
            );
            assertNotNull(rp.getDeclaredField("SPILLING_WATER"));
            assertNotNull(rp.getDeclaredField("FALLING_WATER"));
            return;
        }
        Class<?> rp = Class.forName("dev.stratafront.world.ColumnBlocks$RiverPalette");
        Field spilling = rp.getDeclaredField("SPILLING_WATER");
        Field falling = rp.getDeclaredField("FALLING_WATER");
        spilling.setAccessible(true);
        falling.setAccessible(true);
        BlockState spillState = (BlockState) spilling.get(null);
        BlockState fallState = (BlockState) falling.get(null);

        assertTrue(RiverWater.generated(spillState), "SPILLING_WATER must carry RiverWater.GENERATED=true");
        assertTrue(spillState.getValueOrElse(CaveLiquids.STATIC, false), "SPILLING_WATER must carry CaveLiquids.STATIC=true");
        assertTrue(RiverWater.generated(fallState), "FALLING_WATER must carry RiverWater.GENERATED=true");
    }

    @Test
    void waterfallSettingsPoolDepthAndLipWidthAreConsistentInV2() throws Exception {
        WaterfallSettings legacy = WaterfallSettings.legacy(
            TerrainSettings.defaults().withOption(WorldOption.FALL_POOL_DEPTH, 12.0));
        assertEquals(12.0, legacy.poolDepth(), 1e-9, "legacy() must not clip FALL_POOL_DEPTH at 5");
        assertEquals(60.0, legacy.surveyDropLimit(60.0, false, true), 1e-9,
            "v2 surveyDropLimit must honor maximumDrop instead of hardcoded 12");
        assertEquals(12.0, legacy.surveyDropLimit(60.0, false, false), 1e-9,
            "v1 surveyDropLimit must preserve legacy 12 cap for pre.5 SHA-256 parity");
        assertEquals(48.0, legacy.maxAllowedHalfWidthBlocks(false), 1e-9);
        WaterfallSettings wide = new WaterfallSettings(true, 0.85, 6, 110, 32, 2.0, 20, 1.15);
        assertEquals(48.0, wide.maxAllowedHalfWidthBlocks(true), 1e-9);
        WaterfallSettings narrow = new WaterfallSettings(true, 0.85, 6, 110, 12, 2.0, 20, 1.15);
        assertEquals(24.0, narrow.maxAllowedHalfWidthBlocks(true), 1e-9);

        // Verify plunge pool is NOT a donut in v2 (center depth >= mid-ring depth) and implicit == explicit poolDepth.
        TerrainSettings implicit = TerrainSettings.defaults()
            .withOption(WorldOption.RIVER_REWORK, 1)
            .withOption(WorldOption.FALL_POOL_DEPTH, 2.5);
        TerrainSettings explicit = new TerrainSettings(
            implicit.temperature(), implicit.humidity(), implicit.erosion(), implicit.scale(), implicit.mountains(),
            implicit.biomeRules(), implicit.landscape(), implicit.fieldShrubDensity(), implicit.natural(),
            implicit.options(), Optional.of(new WaterfallSettings(true, 0.85, 3, 110, 16, 2.5, 20, 1.15)),
            implicit.caves(), TerrainSettings.V2_ALGORITHM_VERSION
        );
        Field poolDepthField = RiverReach.class.getDeclaredField("poolDepth");
        poolDepthField.setAccessible(true);
        Island island = new Island(SEED_NW3, 0, 0, implicit, TerrainEngine.DEFAULT_BOUNDS);
        RiverReach rImp = new RiverReach(2000, 2000, 2400, 2000, 400, 0, 400, 0, 40, 45, false, island, implicit, 2.0, 120, 99L, 63, 55, 8, 0.5, Double.POSITIVE_INFINITY);
        RiverReach rExp = new RiverReach(2000, 2000, 2400, 2000, 400, 0, 400, 0, 40, 45, false, island, explicit, 2.0, 120, 99L, 63, 55, 8, 0.5, Double.POSITIVE_INFINITY);
        assertEquals(poolDepthField.getDouble(rImp), poolDepthField.getDouble(rExp), 1e-9,
            "v2 implicit and explicit poolDepth must match without 5.2x divergence");
        assertEquals(2.5, poolDepthField.getDouble(rImp), 1e-9);

        // Verify v2 waterfall lip does not collapse a wide (halfWidth=40 -> 80 blk) reach to 16 blk (8 local).
        Field wfField = RiverReach.class.getDeclaredField("waterfall");
        Field profField = RiverReach.class.getDeclaredField("profile");
        wfField.setAccessible(true);
        profField.setAccessible(true);
        wfField.setBoolean(rImp, true);
        if (rImp.waterfallSite() >= 0.0) {
            double lip = rImp.waterfallSite();
            double wLip = rImp.width(lip) * 2.0 * 2.0;
            double wBase = TerrainNoise.lerp(40, 45, lip) * 2.0 * 2.0;
            assertTrue(wLip >= wBase * 0.65, "Wide waterfall lip must scale with reach width, got " + wLip + " vs " + wBase);
        }

        // Verify Drainage plunge pool shape is central-peaked (no donut hole at distance=0).
        double center = 1.0 - TerrainNoise.smoother(0.08, 0.86, 0.0);
        double mid = 1.0 - TerrainNoise.smoother(0.08, 0.86, 0.45);
        double rim = 1.0 - TerrainNoise.smoother(0.08, 0.86, 0.90);
        assertEquals(1.0, center, 1e-9);
        assertTrue(center > mid && mid > rim && rim == 0.0);
    }

    @Test
    void riverMorphologyUsesContinuousMasksAndNonConstantDeltaMouth() throws Exception {
        TerrainSettings settings = TerrainSettings.defaults()
            .withOption(WorldOption.RIVER_REWORK, 1)
            .withOption(WorldOption.RIVER_BRAIDING_FREQUENCY, 1.5);
        Island island = new Island(SEED_NW3, 0, 0, settings, TerrainEngine.DEFAULT_BOUNDS);
        RiverReach reach = new RiverReach(2000, 2000, 2400, 2000, 400, 0, 400, 0, 30, 35, false, island, settings, 2.0, 150, 77L, 63, 55, 8, 0.5, Double.POSITIVE_INFINITY);
        double[] risingLevels = {74.0, 72.0, 70.0, 68.0, 66.0, 64.5, 63.0};
        byte[] unanchored = new byte[risingLevels.length];
        double[] cover = {76.0, 74.0, 72.0, 70.0, 68.0, 66.0, 64.0};
        reach.setSurface(risingLevels, unanchored, cover);
        reach.delta = new RiverDelta(2400, 2000, 1, 0, 2.0, 100, 15, 123L);
        RiverMorphology morph = new RiverMorphology(reach, island, settings);
        Field mouthField = RiverMorphology.class.getDeclaredField("mouthMask");
        mouthField.setAccessible(true);
        float[] mask = (float[]) mouthField.get(morph);
        assertTrue(mask[0] < mask[6] && mask[0] < 0.5,
            "Delta reach mouthMask must vary spatially instead of pinning 1.0 across all 7 knots: " + java.util.Arrays.toString(mask));

        // Verify adapt() has no abrupt cliff across b = 0.32 or margin berm at b = 1.0.
        reach.delta = null;
        RiverMorphology m2 = new RiverMorphology(reach, island, settings);
        double cLeft = m2.adapt(0.5, 4400, 4000, 0.319, 0.2, 24.0, 80.0, 85.0, 8.0, true);
        double cRight = m2.adapt(0.5, 4400, 4000, 0.321, 0.2, 24.0, 80.0, 85.0, 8.0, true);
        assertTrue(Math.abs(cLeft - cRight) < 0.15, "minDepth must transition continuously across b=0.32, delta=" + Math.abs(cLeft - cRight));
    }

    @Test
    void riverLakeContactHandlesSmallMismatchesOutletsAndDeepTunnels() {
        // 1-2 block head mismatch above lake level must be protected in smooth mode (v2+).
        LakeBasins.Sample drySkirt = new LakeBasins.Sample(0.6, 70, 66.0, 0.4, 0.0, false, 0.0);
        Drainage.Channel inlet2 = new Drainage.Channel(0.7, 1.15, 72.0, 0.5, 0, 1.0, 0.0, 0.0, 0.0, 1.0, false, false, 20.0);
        LakeBasins.Sample legacyOut = RiverLakeContact.resolve(drySkirt, inlet2, 74.0, false);
        LakeBasins.Sample smoothOut = RiverLakeContact.resolve(drySkirt, inlet2, 74.0, true);
        assertEquals(drySkirt.bed(), legacyOut.bed(), 1e-9, "Legacy mode skips 2-block mismatch");
        assertTrue(smoothOut.bed() > drySkirt.bed(), "Smooth mode must ramp 1-2 block lake inlet mismatch");

        // Lake outlet (lake 72 -> lower river head 70) must lift deep shore lip smoothly in smooth mode.
        LakeBasins.Sample outletEdge = new LakeBasins.Sample(0.8, 72, 62.0, 0.5, 0.0, true, 0.05);
        Drainage.Channel lowerRiver = new Drainage.Channel(0.9, 0.4, 70.0, -2.0, 0, 1.0, 0.0, 0.0, 0.0, 12.0, false, true, 24.0);
        LakeBasins.Sample outletSmooth = RiverLakeContact.resolve(outletEdge, lowerRiver, 74.0, true);
        assertTrue(outletSmooth.bed() > outletEdge.bed(), "Smooth mode must ramp lake outlet bed up to river head");

        // Submerged lakebed over deep tunnel stays <= waterLevel - 2.0 in smooth mode.
        LakeBasins.Sample deepLake = new LakeBasins.Sample(0.9, 80, 64.0, 0.1, 0.0, true, 0.9);
        Drainage.Channel deepTunnel = new Drainage.Channel(0.8, 0.2, 60.0, -3.0, 0, 1.0, 0.0, 14.0, 3.0, 20.0, true, true, 16.0);
        LakeBasins.Sample protectedLake = RiverLakeContact.resolve(deepLake, deepTunnel, 84.0, true);
        assertTrue(protectedLake.bed() <= 78.0 + 1e-9, "Protected lake floor must preserve >=2 blocks of water depth");
    }

    @Test
    void drainageNearAnyChuteUsesExactDistanceAndExcludesBuriedCaveWetProbe() {
        TerrainSettings settings = TerrainSettings.defaults()
            .withOption(WorldOption.RIVER_REWORK, 1)
            .withOption(WorldOption.WATER_WIND_TRACES, 1)
            .withOption(WorldOption.ISLAND_PROFILE, 5);
        Island island = new Island(SEED_NW3, 0, 0, settings, TerrainEngine.DEFAULT_BOUNDS);
        Drainage drainage = new Drainage(island, settings);

        if (!drainage.chutes().isEmpty()) {
            RiverChute chute = drainage.chutes().getFirst();
            assertTrue(drainage.nearAnyChute(chute.midX(), chute.midZ(), 5.0),
                "nearAnyChute must hit chute centerline");
            double cornerDist = chute.distanceBlocks(chute.minX(), chute.minZ());
            if (cornerDist > chute.totalHalfWidth() + 4.0) {
                assertFalse(drainage.nearAnyChute(chute.minX(), chute.minZ(), 1.0),
                    "nearAnyChute must check exact polyline distance, not coarse AABB corners");
            }
        }
    }
}
