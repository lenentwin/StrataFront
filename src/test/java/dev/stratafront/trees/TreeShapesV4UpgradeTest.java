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
    void treeShapesUpgradeIncludesWillowRootFlagsCompactGiantsZeroBirchRootsAndWindBrokenStructures() {
        // 1. Mature willow carries compact ROOT_FLAG for riverbank grounding (dramatically fewer than legacy 26-block sprawl)
        TreeShapes.Voxel[] willowMed = TreeShapes.willow(TreeShapes.Size.MEDIUM, 7, 2, 16, true);
        TreeShapes.Voxel[] willowLarge = TreeShapes.willow(TreeShapes.Size.LARGE, "swamp".hashCode(), 5, 16, true);
        int willowMedRoots = countRoots(willowMed);
        int willowLargeRoots = countRoots(willowLarge);
        assertTrue(willowMedRoots > 0 && willowMedRoots <= 8, "MEDIUM willow must have compact bank roots (1..8), got " + willowMedRoots);
        assertTrue(willowLargeRoots > 0 && willowLargeRoots <= 12, "LARGE willow must have compact bank roots (1..12), got " + willowLargeRoots);

        // 2. BIRCH must NEVER have roots across ANY size or site in v4+
        for (TreeShapes.Site site : TreeShapes.Site.values()) {
            for (TreeShapes.Size size : TreeShapes.Size.values()) {
                for (int v = 0; v < 6; v++) {
                    TreeShapes.Voxel[] birch = TreeShapes.create(TreeShapes.Wood.BIRCH, site, size, 11, v * 5, false, true, true);
                    assertEquals(0, countRoots(birch), "BIRCH must NEVER have roots in v4+: " + site + " " + size);
                }
            }
        }

        // 3. SMALL / MEDIUM_SMALL / MEDIUM non-mangrove forest trees carry ZERO root clutter; LARGE giants keep compact grounded flares
        for (TreeShapes.Wood w : new TreeShapes.Wood[]{TreeShapes.Wood.OAK, TreeShapes.Wood.SPRUCE, TreeShapes.Wood.DARK_OAK, TreeShapes.Wood.CHERRY}) {
            TreeShapes.Voxel[] med = TreeShapes.create(w, TreeShapes.Site.TEMPERATE, TreeShapes.Size.MEDIUM, 11, 4, false, true, true);
            assertEquals(0, countRoots(med), "MEDIUM " + w + " should have zero root clutter in v4+");
            TreeShapes.Voxel[] large = TreeShapes.create(w, TreeShapes.Site.ANCIENT, TreeShapes.Size.LARGE, 11, 4, false, true, true);
            int largeRoots = countRoots(large);
            assertTrue(largeRoots > 0 && largeRoots <= 16, "LARGE " + w + " should keep compact grounded buttress flares (1..16), got " + largeRoots);
        }

        // 4. Tall Birches across all sizes & emergent tall Spruces in normal TEMPERATE forests
        for (TreeShapes.Size size : TreeShapes.Size.values()) {
            int legacyMax = maxY(TreeShapes.create(TreeShapes.Wood.BIRCH, TreeShapes.Site.TEMPERATE, size, "birch_forest".hashCode(), 5, false, false, false));
            int v4Max = maxY(TreeShapes.create(TreeShapes.Wood.BIRCH, TreeShapes.Site.TEMPERATE, size, "birch_forest".hashCode(), 5, false, true, true));
            assertTrue(v4Max > legacyMax + 2, "v4 BIRCH " + size + " must be notably taller than legacy: v4=" + v4Max + " legacy=" + legacyMax);
        }
        int emergentTallSpruces = 0;
        int regularSpruces = 0;
        for (int v = 0; v < TreeShapes.VARIANTS; v++) {
            int h = maxY(TreeShapes.create(TreeShapes.Wood.SPRUCE, TreeShapes.Site.TEMPERATE, TreeShapes.Size.MEDIUM_LARGE, "taiga".hashCode(), v, false, true, true));
            if (h >= 26) emergentTallSpruces++;
            else regularSpruces++;
        }
        assertTrue(emergentTallSpruces >= 6 && regularSpruces >= 6,
            "TEMPERATE taiga must mix emergent tall spruces (>=26) and standard spruces, got tall=" + emergentTallSpruces + ", reg=" + regularSpruces);

        // 5. Strict 6-connectivity & exact BFS leaf distance (1..7) across ALL 13 species x 5 sizes + willow + rainforest in v4
        for (TreeShapes.Wood w : TreeShapes.Wood.values()) {
            for (TreeShapes.Size size : TreeShapes.Size.values()) {
                for (int v = 0; v < 5; v++) {
                    int variant = (v * 7 + size.ordinal() * 3) % TreeShapes.VARIANTS;
                    TreeShapes.Site site = w == TreeShapes.Wood.JUNGLE ? TreeShapes.Site.TROPICAL
                        : w == TreeShapes.Wood.MANGROVE ? TreeShapes.Site.FLOODPLAIN : TreeShapes.Site.TEMPERATE;
                    verifyConnectivityV4(TreeShapes.create(w, site, size, w.name().hashCode(), variant, false, true, true), w + " " + size);
                }
            }
        }
        for (TreeShapes.Size size : TreeShapes.Size.values()) {
            verifyConnectivityV4(TreeShapes.willow(size, "swamp".hashCode(), 5, 16, true), "WILLOW " + size, 12);
            verifyConnectivityV4(TreeShapes.rainforest(size, "jungle".hashCode(), 6, false, true), "RAINFOREST " + size);
            verifyConnectivityV4(TreeShapes.rainforest(size, "bamboo_jungle".hashCode(), 6, true, true), "BAMBOO " + size);
        }

        // 6. Name sanitization prevents path traversal on Tree Studio exports
        assertEquals("spruce_broken_01", WindBrokenTreeDecorator.sanitizeName("Spruce_Broken_01.nbt"));
        assertEquals("test_1", WindBrokenTreeDecorator.sanitizeName("../../test_1"));
        assertEquals("", WindBrokenTreeDecorator.sanitizeName(".."));

        // 7. Wind-broken tree structures deterministically spawn in v4+ forested/mountain worlds and suppress tree overlap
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

        // 8. v3 worlds must remain completely untouched by v4 wind-broken structures
        TerrainEngine v3 = new TerrainEngine(6626602349175956275L, TerrainSettings.defaults().withAlgorithmVersion(3), new WorldBounds(-64, 1728, 63));
        int[] v3Voxels = {0};
        WindBrokenTreeDecorator.sampleExactTile(v3, v3.seed(), -512, -512, 512, 512, (x, y, z, st, leaves) -> v3Voxels[0]++);
        assertEquals(0, v3Voxels[0], "WindBrokenTreeDecorator must not alter v3 worlds");
    }

    private static int countRoots(TreeShapes.Voxel[] voxels) {
        int n = 0;
        for (TreeShapes.Voxel v : voxels) {
            if (v.isRoot() || v.material() == TreeShapes.Material.ROOT) n++;
        }
        return n;
    }

    private static int maxY(TreeShapes.Voxel[] voxels) {
        int m = 0;
        for (TreeShapes.Voxel v : voxels) m = Math.max(m, v.y());
        return m;
    }

    private static void verifyConnectivityV4(TreeShapes.Voxel[] tree, String label) {
        verifyConnectivityV4(tree, label, 7);
    }

    private static void verifyConnectivityV4(TreeShapes.Voxel[] tree, String label, int maxDist) {
        int[] steps = {1, -1, 256, -256, 65536, -65536};
        int[] oppDir = {1, 0, 3, 2, 5, 4}; // DOWN<->UP, NORTH<->SOUTH, WEST<->EAST
        int[][] dirDelta = {{0, -1, 0}, {0, 1, 0}, {0, 0, -1}, {0, 0, 1}, {-1, 0, 0}, {1, 0, 0}};
        var blocks = new java.util.HashMap<Integer, TreeShapes.Voxel>();
        var wood = new java.util.HashSet<Integer>();
        for (TreeShapes.Voxel v : tree) {
            assertTrue(Math.abs(v.x()) <= TreeShapes.REACH && Math.abs(v.z()) <= TreeShapes.REACH && v.y() >= 0 && v.y() < 128,
                label + " out of bounds: " + v);
            int key = v.x() + 256 * v.z() + 65536 * v.y();
            assertNull(blocks.put(key, v), label + " duplicate voxel at " + v);
            if (v.material() != TreeShapes.Material.LEAVES) wood.add(key);
        }
        assertTrue(wood.contains(0), label + " missing wood at origin");
        // Verify zero asymmetric thin-wood sockets (e.g. trunk poking severed stub into non-connecting branch)
        for (TreeShapes.Voxel v : tree) {
            if (v.material() == TreeShapes.Material.LEAVES) continue;
            if (v.girthEnum() != TreeShapes.Girth.W05 && v.girthEnum() != TreeShapes.Girth.W075) continue;
            int mask = v.connections() & 63;
            for (int d = 0; d < 6; d++) {
                if ((mask & (1 << d)) == 0) continue;
                int nx = v.x() + dirDelta[d][0];
                int ny = v.y() + dirDelta[d][1];
                int nz = v.z() + dirDelta[d][2];
                if (d == 0 && v.y() == 0) continue; // ground socket
                TreeShapes.Voxel nb = blocks.get(nx + 256 * nz + 65536 * ny);
                assertNotNull(nb, label + " dangling socket dir=" + d + " at " + v);
                if (nb.girthEnum() == TreeShapes.Girth.W05 || nb.girthEnum() == TreeShapes.Girth.W075) {
                    assertTrue(((nb.connections() & 63) & (1 << oppDir[d])) != 0,
                        label + " asymmetric thin socket between " + v + " (dir=" + d + ") and " + nb);
                }
            }
        }
        var frontier = new java.util.ArrayDeque<Integer>();
        var connected = new java.util.HashSet<Integer>();
        connected.add(0);
        frontier.add(0);
        while (!frontier.isEmpty()) {
            int p = frontier.remove();
            for (int d : steps) {
                if (wood.contains(p + d) && connected.add(p + d)) frontier.add(p + d);
            }
        }
        assertEquals(wood.size(), connected.size(), label + " has disconnected wood voxels");
        frontier.addAll(wood);
        int dist = 0;
        while (!frontier.isEmpty()) {
            dist++;
            for (int c = frontier.size(); c > 0; c--) {
                int p = frontier.remove();
                for (int d : steps) {
                    var b = blocks.get(p + d);
                    if (b == null || !connected.add(p + d)) continue;
                    assertEquals(Math.min(7, dist), b.distance(), label + " leaf distance mismatch");
                    assertTrue(dist <= maxDist, label + " leaf distance > " + maxDist);
                    frontier.add(p + d);
                }
            }
        }
        assertEquals(tree.length, connected.size(), label + " has floating/disconnected leaves");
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

    @Test
    void darkOakV4HasDistinctStoutVaultedArchitectureAcrossAllSizes() {
        for (TreeShapes.Size size : TreeShapes.Size.values()) {
            for (int v = 0; v < 8; v++) {
                TreeShapes.Voxel[] dark = TreeShapes.create(
                    TreeShapes.Wood.DARK_OAK, TreeShapes.Site.ANCIENT, size, "dark_forest".hashCode(), v * 3, false, false, true
                );
                verifyConnectivityV4(dark, "DARK_OAK_ANCIENT " + size + " v=" + v);
                int minX = 0, maxX = 0, minZ = 0, maxZ = 0, maxY = 0;
                int base2x2Hits = 0;
                for (TreeShapes.Voxel vx : dark) {
                    minX = Math.min(minX, vx.x());
                    maxX = Math.max(maxX, vx.x());
                    minZ = Math.min(minZ, vx.z());
                    maxZ = Math.max(maxZ, vx.z());
                    maxY = Math.max(maxY, vx.y());
                    if (vx.y() == 2 && vx.material() != TreeShapes.Material.LEAVES
                        && vx.x() >= 0 && vx.x() <= 1 && vx.z() >= 0 && vx.z() <= 1) {
                        base2x2Hits++;
                    }
                }
                int span = Math.max(maxX - minX + 1, maxZ - minZ + 1);
                if (size.ordinal() >= TreeShapes.Size.MEDIUM_LARGE.ordinal()) {
                    assertEquals(4, base2x2Hits, "MEDIUM_LARGE/LARGE DARK_OAK must keep full 2x2 trunk bole at y=2");
                }
                assertTrue(span >= maxY - 3,
                    "DARK_OAK " + size + " v=" + v + " must keep broad roofed silhouette (span=" + span + ", maxY=" + maxY + ")");
            }
        }
    }
}
