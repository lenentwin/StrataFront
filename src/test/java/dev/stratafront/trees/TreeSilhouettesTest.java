package dev.stratafront.trees;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import org.junit.jupiter.api.Test;

import static dev.stratafront.trees.TreeShapes.*;
import static dev.stratafront.trees.TreeShapes.Material.LEAVES;
import static org.junit.jupiter.api.Assertions.*;

final class TreeSilhouettesTest {
    private static final Size[] MATURE = {Size.MEDIUM, Size.MEDIUM_LARGE, Size.LARGE};

    @Test
    void onlySpruceExtendsSilhouettesToYoungTreesAndTheSiteAndMegaGatesRemain() {
        for (Wood wood : Wood.values()) {
            for (Site site : Site.values()) {
                for (Size size : Size.values()) {
                    boolean expected = site != Site.TROPICAL && site != Site.FLOODPLAIN
                        && (wood == Wood.SPRUCE || (wood == Wood.BIRCH || wood == Wood.OAK)
                            && size.ordinal() >= Size.MEDIUM.ordinal());
                    assertEquals(expected, supportsSilhouette(wood, site, size));
                }
            }
        }
        checkUnchanged(Wood.BIRCH, Site.TEMPERATE, Size.MEDIUM_SMALL, false);
        checkUnchanged(Wood.BIRCH, Site.ANCIENT, Size.LARGE, true);
        checkUnchanged(Wood.SPRUCE, Site.TROPICAL, Size.MEDIUM, false);
        checkUnchanged(Wood.OAK, Site.FLOODPLAIN, Size.LARGE, false);
        checkUnchanged(Wood.DARK_OAK, Site.TEMPERATE, Size.LARGE, false);
    }

    private static void checkUnchanged(Wood wood, Site site, Size size, boolean mega) {
        assertArrayEquals(create(wood, site, size, 42, 17, mega), create(wood, site, size, 42, 17, mega, true));
    }

    @Test
    void birchesHaveSlenderLeadersLongerBolesAndLessBulkyCrowns() {
        for (Size size : MATURE) {
            int beforeWidth = 0, afterWidth = 0, clearGain = 0;
            for (int i = 0; i < VARIANTS; i++) {
                var old = new Profile(create(Wood.BIRCH, Site.TEMPERATE, size, "forest".hashCode(), i));
                var tree = new Profile(create(Wood.BIRCH, Site.TEMPERATE, size, "forest".hashCode(), i, false, true));
                int extra = size == Size.MEDIUM ? 3 : size == Size.MEDIUM_LARGE ? 5 : 6;
                assertEquals(old.stemTop + extra, tree.stemTop);
                assertTrue(tree.widest <= Girth.W10.ordinal());
                assertEquals(Girth.W05.ordinal(), tree.tipGirth);
                clearGain += tree.clear - old.clear;
                beforeWidth += old.width;
                afterWidth += tree.width;
            }
            assertTrue(clearGain >= 2 * VARIANTS);
            assertTrue(afterWidth < beforeWidth * 0.86);
        }
    }

    @Test
    void matureSprucesHaveDaylightBetweenWhorlsAndAnIntactPinnacle() {
        for (int i = 0; i < VARIANTS; i++) {
            var tree = new Profile(create(Wood.SPRUCE, Site.ANCIENT, Size.LARGE, "taiga".hashCode(), i, false, true));
            assertEquals(tree.stemTop + 3, tree.top);
            assertEquals(1, tree.leaves[tree.top]);
            int tiers = 0;
            for (int y = tree.clear; y < tree.stemTop; y++) {
                if (tree.leaves[y] >= 10 && tree.leaves[y] >= tree.leaves[y - 1]
                    && tree.leaves[y] > tree.leaves[y + 1] && tree.leaves[y + 1] < tree.leaves[y] * 0.8) tiers++;
            }
            assertTrue(tiers >= 3, "Too few distinct tiers, variant " + i);
        }
    }

    @Test
    void allFiveWildSpruceSizesKeepTheTrunkAndCarryTaperedSupportedSprays() {
        for (var site : new Site[]{Site.OPEN, Site.TEMPERATE, Site.ALPINE, Site.ANCIENT}) {
            int salt = (site == Site.ANCIENT ? "shield" : "taiga").hashCode();
            for (Size size : Size.values()) {
                for (int i = 0; i < VARIANTS; i++) {
                    var classic = create(Wood.SPRUCE, site, size, salt, i);
                    var tree = create(Wood.SPRUCE, site, size, salt, i, false, true);
                    verifyConnectivity(tree);
                    var profile = new Profile(tree);
                    int height = size.ordinal() < Size.MEDIUM.ordinal()
                        ? new Profile(classic).top : profile.stemTop + 3;
                    assertEquals(height, profile.top);
                    // Branch sockets can turn, but the original bole and roots must not move.
                    for (int j = 0; j < classic.length; j++) {
                        Voxel v = classic[j];
                        if (!v.isRoot() && v.material() != Material.LOG_X
                            && v.material() != Material.LOG_Y && v.material() != Material.LOG_Z) break;
                        Voxel replacement = tree[j];
                        assertEquals(v.x(), replacement.x());
                        assertEquals(v.y(), replacement.y());
                        assertEquals(v.z(), replacement.z());
                        assertEquals(v.girth(), replacement.girth());
                        assertEquals(v.material(), replacement.material());
                        assertEquals(v.isRoot(), replacement.isRoot());
                    }
                }
            }
        }
        checkUnchanged(Wood.SPRUCE, Site.ANCIENT, Size.LARGE, true);
        checkUnchanged(Wood.SPRUCE, Site.FLOODPLAIN, Size.SMALL, false);
        checkUnchanged(Wood.LARCH, Site.ANCIENT, Size.MEDIUM_SMALL, false);
    }

    @Test
    void shieldSmallSpruceReceivesTheNewCrownAtTheOriginalNineteenBlockHeight() {
        // Seed -7282931717569368816, anchor 1040 / 86 / 1132.
        int salt = "shield".hashCode();
        var legacy = create(Wood.SPRUCE, Site.ANCIENT, Size.SMALL, salt, 22);
        var tree = create(Wood.SPRUCE, Site.ANCIENT, Size.SMALL, salt, 22, false, true);
        var profile = new Profile(tree);
        assertEquals(19, profile.top + 1);
        assertEquals(1, profile.leaves[profile.top]);
        assertTrue(profile.clear < new Profile(legacy).clear, "Draped branch tips should break the flat skirt");
        assertArrayEquals(tree, create(Wood.SPRUCE, Site.ANCIENT, Size.SMALL, salt, 22, false, true));
    }

    @Test
    void matureOaksForkAndSpreadRatherThanJustTurning() {
        int addedWidth = 0, addedBranches = 0;
        for (int i = 0; i < VARIANTS; i++) {
            var old = new Profile(create(Wood.OAK, Site.ANCIENT, Size.LARGE, "dark_forest".hashCode(), i));
            var tree = new Profile(create(Wood.OAK, Site.ANCIENT, Size.LARGE, "dark_forest".hashCode(), i, false, true));
            addedWidth += tree.width - old.width;
            addedBranches += tree.branches - old.branches;
        }
        assertTrue(addedWidth > 2 * VARIANTS);
        assertTrue(addedBranches > 20 * VARIANTS);
    }

    private static final class Profile {
        final int[] leaves = new int[96];
        int stemTop, tipGirth, widest, top, width, branches, clear = Integer.MAX_VALUE;

        Profile(Voxel[] tree) {
            int minX = 0, minZ = 0, maxX = 0, maxZ = 0;
            for (Voxel v : tree) {
                switch (v.material()) {
                    case LEAVES -> {
                        leaves[v.y()]++;
                        clear = Math.min(clear, v.y());
                        top = Math.max(top, v.y());
                        minX = Math.min(minX, v.x());
                        minZ = Math.min(minZ, v.z());
                        maxX = Math.max(maxX, v.x());
                        maxZ = Math.max(maxZ, v.z());
                    }
                    case LOG_X, LOG_Y, LOG_Z -> {
                        widest = Math.max(widest, v.girth());
                        if (stemTop <= v.y()) {
                            stemTop = v.y();
                            tipGirth = v.girth();
                        }
                    }
                    default -> { if (!v.isRoot()) branches++; }
                }
            }
            width = maxX - minX + maxZ - minZ + 2;
        }
    }

    @Test
    void everyBranchReachesTheTrunkAndLeavesReportTheirActualShortestDistance() {
        for (Wood wood : new Wood[]{Wood.BIRCH, Wood.SPRUCE, Wood.OAK}) {
            for (Size size : MATURE) {
                for (int i = 0; i < VARIANTS; i++) {
                    var site = i % 2 == 0 ? Site.ANCIENT : Site.TEMPERATE;
                    var tree = create(wood, site, size, 3757, i, false, true);
                    verifyConnectivity(tree);
                }
            }
        }
    }

    @Test
    void mixedWoodlandKeepsTheHistoricalSeedOrdinals() {
        var order = new Wood[]{Wood.OAK, Wood.BIRCH, Wood.SPRUCE, Wood.JUNGLE, Wood.ACACIA, Wood.DARK_OAK,
            Wood.MANGROVE, Wood.CHERRY, Wood.PALE_OAK, Wood.POPLAR, Wood.AZALEA, Wood.ALDER, Wood.LARCH};
        for (int i = 0; i < order.length; i++) assertEquals(i, order[i].ordinal());
    }

    @Test
    void alderAndLarchAreDistinctConnectedTemplatesRegardlessOfSilhouettes() {
        for (Wood wood : new Wood[]{Wood.ALDER, Wood.LARCH}) {
            for (Size size : Size.values()) {
                for (Site site : Site.values()) {
                    int salt = (site == Site.ANCIENT ? "dark_forest" : "forest").hashCode();
                    var unique = new HashSet<List<Voxel>>();
                    for (int variant = 0; variant < VARIANTS; variant++) {
                        var tree = create(wood, site, size, salt, variant);
                        assertArrayEquals(tree, create(wood, site, size, salt, variant, false, true));
                        verifyConnectivity(tree);
                        int bases = 0;
                        for (var v : tree) {
                            if (v.y() == 0) bases++;
                            if (v.material() == LEAVES) assertTrue(v.y() >= 2);
                            assertTrue(v.y() <= 30);
                        }
                        assertEquals(1, bases);
                        assertTrue(unique.add(List.of(tree)), "Repeated shape " + variant);
                    }
                }
            }
        }
    }

    @Test
    void aldersForkNearTheStoolWhileLarchesBearStaggeredSlenderBoughsAndASpire() {
        for (int i = 0; i < VARIANTS; i++) {
            var alder = create(Wood.ALDER, Site.TEMPERATE, Size.LARGE, 42, i);
            var larch = create(Wood.LARCH, Site.TEMPERATE, Size.LARGE, 42, i);
            var broad = new Profile(alder);
            var needle = new Profile(larch);
            // At mid-trunk height, the coppice has at least one separate upright
            // side leader. A full single-column recolour cannot satisfy this.
            int leaders = 0;
            for (var v : alder) {
                if (v.y() == broad.stemTop / 2 && v.material() == Material.BARK_Y
                    && Math.abs(v.x()) + Math.abs(v.z()) >= 2) leaders++;
            }
            assertTrue(leaders >= 1, "Missing side leader " + i);
            var boughs = new HashSet<Integer>();
            for (var v : larch) {
                if (v.material() == Material.BARK_X || v.material() == Material.BARK_Z) {
                    assertTrue(v.girth() <= Girth.W075.ordinal());
                    boughs.add(v.y());
                }
            }
            assertTrue(boughs.size() >= 9, "Too few staggered boughs " + i);
            assertEquals(needle.stemTop + 2, needle.top);
            assertEquals(1, needle.leaves[needle.top]);
            assertTrue(needle.top > broad.top);
        }
    }

    @Test
    void rainforestKeepsEachLegacyFootprintAndRootButOpensAndLowersTheCrown() {
        for (boolean bamboo : new boolean[]{false, true}) {
            int salt = (bamboo ? "bamboo_jungle" : "jungle").hashCode();
            for (Size size : Size.values()) {
                int before = 0, after = 0, gaps = 0;
                for (int i = 0; i < VARIANTS; i++) {
                    var legacy = create(Wood.JUNGLE, Site.TROPICAL, size, salt, i);
                    var tree = rainforest(size, salt, i, bamboo);
                    assertArrayEquals(tree, rainforest(size, salt, i, bamboo));
                    verifyConnectivity(tree);
                    var old = new Profile(legacy);
                    var fresh = new Profile(tree);
                    assertEquals(old.top, fresh.top);
                    assertEquals(old.stemTop, fresh.stemTop);
                    before += old.clear;
                    after += fresh.clear;

                    var footprint = new HashSet<Integer>();
                    var fixed = new HashMap<Integer, Voxel>();
                    for (Voxel v : legacy) {
                        int column = v.x() + 256 * v.z();
                        footprint.add(column);
                        if (stemOrRoot(v)) fixed.put(column + 65536 * v.y(), v);
                    }
                    var layers = new HashMap<Integer, Long>();
                    for (Voxel v : tree) {
                        int column = v.x() + 256 * v.z();
                        assertTrue(footprint.contains(column));
                        layers.merge(column, 1L << v.y(), (a, b) -> a | b);
                        if (!stemOrRoot(v)) continue;
                        Voxel prior = fixed.remove(column + 65536 * v.y());
                        assertNotNull(prior);
                        // Thin-bole connection bits follow the new branch sockets.
                        assertEquals(prior.material(), v.material());
                        assertEquals(prior.girth(), v.girth());
                        if (v.isRoot() || prior.isRoot() || v.y() <= 1) assertEquals(prior, v);
                    }
                    assertTrue(fixed.isEmpty());
                    for (long column : layers.values()) {
                        // Number of columns with a real air gap of at least two blocks.
                        long holes = ~column & (Long.highestOneBit(column) - Long.lowestOneBit(column));
                        if ((holes & holes >>> 1) != 0) gaps++;
                    }
                }
                assertTrue(before - after >= VARIANTS * 2);
                assertTrue(gaps > VARIANTS * 2);
            }
        }
    }

    private static boolean stemOrRoot(Voxel v) {
        return v.isRoot() || switch (v.material()) {
            case LOG_X, LOG_Y, LOG_Z -> true;
            default -> false;
        };
    }

    private static void verifyConnectivity(Voxel[] tree) {
        // Base-256 addressing; all template coordinates are checked before use.
        int[] steps = {1, -1, 256, -256, 65536, -65536};
        var blocks = new HashMap<Integer, Voxel>();
        var wood = new HashSet<Integer>();
        for (Voxel v : tree) {
            assertTrue(Math.abs(v.x()) <= REACH && Math.abs(v.z()) <= REACH && v.y() >= 0 && v.y() < 128);
            int key = v.x() + 256 * v.z() + 65536 * v.y();
            assertNull(blocks.put(key, v));
            if (v.material() != LEAVES) wood.add(key);
        }
        var frontier = new ArrayDeque<Integer>();
        var connected = new HashSet<Integer>();
        assertTrue(wood.contains(0));
        connected.add(0);
        frontier.add(0);
        while (!frontier.isEmpty()) {
            int parent = frontier.remove();
            for (int d : steps) {
                if (wood.contains(parent + d) && connected.add(parent + d)) frontier.add(parent + d);
            }
        }
        assertEquals(wood.size(), connected.size());
        frontier.addAll(wood);
        int distance = 0;
        while (!frontier.isEmpty()) {
            distance++;
            for (int count = frontier.size(); count > 0; count--) {
                int parent = frontier.remove();
                for (int d : steps) {
                    var block = blocks.get(parent + d);
                    if (block == null || !connected.add(parent + d)) continue;
                    assertEquals(distance, block.distance());
                    assertTrue(distance <= 7);
                    frontier.add(parent + d);
                }
            }
        }
        assertEquals(tree.length, connected.size());
    }
}
