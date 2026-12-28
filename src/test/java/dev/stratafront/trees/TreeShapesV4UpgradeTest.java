package dev.stratafront.trees;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class TreeShapesV4UpgradeTest {

    @Test
    void treeShapesUpgradeIncludesKrummholzWillowRootFlagsAndMediumButtresses() {
        // 1. Krummholz (compact 3-6b wind-swept alpine tree with ROOT_FLAG grip roots)
        TreeShapes.Voxel[] krumm = TreeShapes.krummholz(TreeShapes.Wood.SPRUCE, 17, 3);
        int maxY = 0;
        int rootCount = 0;
        int leafCount = 0;
        for (TreeShapes.Voxel v : krumm) {
            if (v.y() > maxY) maxY = v.y();
            if (v.isRoot()) rootCount++;
            if (v.material() == TreeShapes.Material.LEAVES) leafCount++;
        }
        assertTrue(maxY >= 3 && maxY <= 8, "Krummholz must stay low & wind-stunted (maxY=" + maxY + ")");
        assertTrue(rootCount > 0, "Krummholz must carry ROOT_FLAG grip roots");
        assertTrue(leafCount > 10, "Krummholz must have leeward foliage crown");

        // 2. Mature willow now carries ROOT_FLAG (fixed missing rootStart/rootEnd!)
        TreeShapes.Voxel[] willow = TreeShapes.willow(TreeShapes.WillowSize.MEDIUM, 7, 2, 16);
        int willowRoots = 0;
        for (TreeShapes.Voxel v : willow) {
            if (v.isRoot()) willowRoots++;
        }
        assertTrue(willowRoots > 0, "Mature willow roots must carry ROOT_FLAG for riverbank grounding");

        // 3. Medium Oak, Birch & Spruce now carry flared ROOT_FLAG buttresses
        for (TreeShapes.Wood w : new TreeShapes.Wood[]{TreeShapes.Wood.OAK, TreeShapes.Wood.BIRCH, TreeShapes.Wood.SPRUCE}) {
            TreeShapes.Voxel[] shape = TreeShapes.create(w, TreeShapes.Site.TEMPERATE, TreeShapes.Size.MEDIUM, 11, 4, false, false);
            int buttressRoots = 0;
            for (TreeShapes.Voxel v : shape) {
                if (v.isRoot()) buttressRoots++;
            }
            assertTrue(buttressRoots > 0, "MEDIUM " + w + " must carry flared ROOT_FLAG buttress roots");
        }

        // 4. EdgeCrown.alignRotation must strictly align 100% of krummholz leeward (never 25% wild-skip upwind)
        double[][] dirs = {{1.0, 0.0}, {0.0, 1.0}, {-1.0, 0.0}, {0.0, -1.0}};
        EdgeCrown crown = EdgeCrown.of(krumm);
        assertTrue(crown.x() > 0.5, "Krummholz foliage centroid must lean strongly leeward (+X), got " + crown.x());
        for (int orig = 0; orig < 4; orig++) {
            for (double[] dir : dirs) {
                int rot = EdgeCrown.alignRotation(krumm, orig, dir[0], dir[1]);
                double dot = switch (rot) {
                    case 0 -> crown.x() * dir[0] + crown.z() * dir[1];
                    case 1 -> -crown.z() * dir[0] + crown.x() * dir[1];
                    case 2 -> -crown.x() * dir[0] - crown.z() * dir[1];
                    default -> crown.z() * dir[0] - crown.x() * dir[1];
                };
                assertTrue(dot > 0.0, "alignRotation must strictly point krummholz along wind (" + dir[0] + "," + dir[1] + "), orig=" + orig + " rot=" + rot);
            }
        }
    }
}
