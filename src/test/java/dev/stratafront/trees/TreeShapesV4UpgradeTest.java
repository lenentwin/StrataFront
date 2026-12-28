package dev.stratafront.trees;

import dev.stratafront.terrain.TerrainEngine;
import dev.stratafront.terrain.TerrainSettings;
import dev.stratafront.terrain.WorldBounds;
import net.minecraft.SharedConstants;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.Bootstrap;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class TreeShapesV4UpgradeTest {

    @BeforeAll
    static void bootstrapMinecraft() throws Exception {
        synchronized (Bootstrap.class) {
            if (!Boolean.getBoolean("stratafront.test.bootstrapped")) {
                SharedConstants.tryDetectVersion();
                Bootstrap.bootStrap();
                for (Object reg : new Object[]{BuiltInRegistries.BLOCK, BuiltInRegistries.ITEM, BuiltInRegistries.CREATIVE_MODE_TAB}) {
                    boolean intr = reg != BuiltInRegistries.CREATIVE_MODE_TAB;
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
                WoodParts.initialize();
                dev.stratafront.world.RegionalPlants.initialize();
                System.setProperty("stratafront.test.bootstrapped", "true");
            }
        }
    }

    @Test
    void treeShapesUpgradeIncludesWillowRootFlagsMediumButtressesAndWindBrokenStructures() {
        // 1. Mature willow carries ROOT_FLAG for riverbank grounding
        TreeShapes.Voxel[] willow = TreeShapes.willow(TreeShapes.Size.MEDIUM, 7, 2, 16, true);
        int willowRoots = 0;
        for (TreeShapes.Voxel v : willow) {
            if (v.isRoot()) willowRoots++;
        }
        assertTrue(willowRoots > 0, "Mature willow roots must carry ROOT_FLAG for riverbank grounding");

        // 2. Medium Oak, Birch & Spruce carry flared ROOT_FLAG buttresses in v4+
        for (TreeShapes.Wood w : new TreeShapes.Wood[]{TreeShapes.Wood.OAK, TreeShapes.Wood.BIRCH, TreeShapes.Wood.SPRUCE}) {
            TreeShapes.Voxel[] shape = TreeShapes.create(w, TreeShapes.Site.TEMPERATE, TreeShapes.Size.MEDIUM, 11, 4, false, false, true);
            int buttressRoots = 0;
            for (TreeShapes.Voxel v : shape) {
                if (v.isRoot()) buttressRoots++;
            }
            assertTrue(buttressRoots > 0, "MEDIUM " + w + " must carry flared ROOT_FLAG buttress roots");
        }

        // 3. Name sanitization prevents path traversal on Tree Studio exports
        assertEquals("spruce_broken_01", WindBrokenTreeDecorator.sanitizeName("Spruce_Broken_01.nbt"));
        assertEquals("test_1", WindBrokenTreeDecorator.sanitizeName("../../test_1"));
        assertEquals("", WindBrokenTreeDecorator.sanitizeName(".."));

        // 4. Wind-broken tree structures deterministically spawn in v4+ forested/mountain worlds and suppress tree overlap
        TerrainEngine v4 = new TerrainEngine(6626602349175956275L, TerrainSettings.defaults(), new WorldBounds(-64, 1728, 63));
        int[] voxelCount = {0};
        int[] blockedSpots = {0};
        for (int gz = -6; gz <= 6 && voxelCount[0] == 0; gz++) {
            for (int gx = -6; gx <= 6 && voxelCount[0] == 0; gx++) {
                int x0 = gx * WindBrokenTreeDecorator.GRID;
                int z0 = gz * WindBrokenTreeDecorator.GRID;
                WindBrokenTreeDecorator.sampleExactTile(v4, v4.seed(), x0, z0, x0 + 63, z0 + 63, (x, y, z, st, leaves) -> {
                    voxelCount[0]++;
                    if (WindBrokenTreeDecorator.blocksTreeAt(v4, v4.seed(), x, z)) {
                        blockedSpots[0]++;
                    }
                });
            }
        }
        assertTrue(voxelCount[0] > 10, "WindBrokenTreeDecorator must place wind-broken tree structures in v4 worlds");
        assertTrue(blockedSpots[0] > 0, "WindBrokenTreeDecorator.blocksTreeAt must protect placed wind-broken structures from tree clipping");

        // 5. v3 worlds must remain completely untouched by v4 wind-broken structures
        TerrainEngine v3 = new TerrainEngine(6626602349175956275L, TerrainSettings.defaults().withAlgorithmVersion(3), new WorldBounds(-64, 1728, 63));
        int[] v3Voxels = {0};
        WindBrokenTreeDecorator.sampleExactTile(v3, v3.seed(), -512, -512, 512, 512, (x, y, z, st, leaves) -> v3Voxels[0]++);
        assertEquals(0, v3Voxels[0], "WindBrokenTreeDecorator must not alter v3 worlds");
    }

    @Test
    void windBrokenNbtRoundTripWoodRemapAndRotationWorkForCustomBlocks() throws Exception {
        var logX = net.minecraft.world.level.block.Blocks.SPRUCE_LOG.defaultBlockState()
            .setValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.AXIS, net.minecraft.core.Direction.Axis.X);
        var barkSmallX = SizedWoodParts.barkLog(TreeShapes.Wood.SPRUCE, SizedWoodParts.Width.SMALL, net.minecraft.core.Direction.Axis.X);
        var vSlabNorth = WoodParts.verticalSlab(TreeShapes.Wood.SPRUCE, net.minecraft.core.Direction.NORTH);
        var stairWest = WoodParts.state(TreeShapes.Wood.SPRUCE, 0, TreeShapes.Part.LOWER_WEST);
        var leaves = net.minecraft.world.level.block.Blocks.SPRUCE_LEAVES.defaultBlockState()
            .setValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.PERSISTENT, true);

        java.util.List<WindBrokenTreeDecorator.BlockEntry> src = java.util.List.of(
            new WindBrokenTreeDecorator.BlockEntry(-1, 0, 0, stairWest),
            new WindBrokenTreeDecorator.BlockEntry(0, 0, 0, vSlabNorth),
            new WindBrokenTreeDecorator.BlockEntry(1, 0, 0, logX),
            new WindBrokenTreeDecorator.BlockEntry(2, 0, 0, barkSmallX),
            new WindBrokenTreeDecorator.BlockEntry(2, 1, 0, leaves)
        );
        var nbt = WindBrokenTreeDecorator.buildStructureNbt(src, -1, 2, 0, 1, 0, 0);
        java.io.ByteArrayOutputStream baos = new java.io.ByteArrayOutputStream();
        net.minecraft.nbt.NbtIo.writeCompressed(nbt, baos);

        var loaded = WindBrokenTreeDecorator.readNbtStream(
            "birch_custom_test", new java.io.ByteArrayInputStream(baos.toByteArray()), true
        );
        assertNotNull(loaded);
        assertEquals(TreeShapes.Wood.BIRCH, loaded.speciesFilter());
        assertEquals(src.size(), loaded.blocks().length);
        assertEquals(-1, loaded.minDx());
        assertEquals(2, loaded.maxDx());
        assertEquals(0, loaded.minDy());
        assertEquals(1, loaded.maxDy());

        // Remap custom StrataFront spruce parts -> birch preserving axis/facing/properties
        var remappedLog = WindBrokenTreeDecorator.remapBlockState(logX, TreeShapes.Wood.BIRCH);
        assertTrue(remappedLog.is(net.minecraft.world.level.block.Blocks.BIRCH_LOG));
        assertEquals(net.minecraft.core.Direction.Axis.X, remappedLog.getValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.AXIS));

        var remappedBark = WindBrokenTreeDecorator.remapBlockState(barkSmallX, TreeShapes.Wood.BIRCH);
        assertEquals(
            SizedWoodParts.barkLog(TreeShapes.Wood.BIRCH, SizedWoodParts.Width.SMALL, net.minecraft.core.Direction.Axis.X).getBlock(),
            remappedBark.getBlock()
        );
        assertEquals(net.minecraft.core.Direction.Axis.X, remappedBark.getValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.AXIS));

        var remappedVSlab = WindBrokenTreeDecorator.remapBlockState(vSlabNorth, TreeShapes.Wood.OAK);
        assertEquals(WoodParts.verticalSlab(TreeShapes.Wood.OAK, net.minecraft.core.Direction.NORTH).getBlock(), remappedVSlab.getBlock());
        assertEquals(net.minecraft.core.Direction.NORTH, remappedVSlab.getValue(VerticalBarkSlab.FACING));

        // Rotation preserves valid states for all 4 rotations
        var rotated = vSlabNorth.rotate(net.minecraft.world.level.block.Rotation.CLOCKWISE_90);
        assertEquals(net.minecraft.core.Direction.EAST, rotated.getValue(VerticalBarkSlab.FACING));
    }
}
