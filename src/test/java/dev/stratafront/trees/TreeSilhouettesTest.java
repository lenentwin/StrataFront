package dev.stratafront.trees;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.HashSet;
import org.junit.jupiter.api.Test;

import static dev.stratafront.trees.TreeShapes.*;
import static dev.stratafront.trees.TreeShapes.Material.LEAVES;
import static org.junit.jupiter.api.Assertions.*;

final class TreeSilhouettesTest {
    private static final Size[] MATURE = {Size.MEDIUM, Size.MEDIUM_LARGE, Size.LARGE};

    @Test
    void optInExcludesSmallTropicalFloodplainAndMegaTemplates() {
        for (Wood wood : Wood.values()) {
            for (Site site : Site.values()) {
                for (Size size : Size.values()) {
                    boolean expected = (wood == Wood.BIRCH || wood == Wood.OAK || wood == Wood.SPRUCE)
                        && size.ordinal() >= Size.MEDIUM.ordinal() && site != Site.TROPICAL && site != Site.FLOODPLAIN;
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
