package dev.stratafront.trees;

import java.util.EnumSet;
import java.util.Set;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class TreeShapesTest {
    @Test
    void allSpeciesAndAgesGenerateTaperedSizedWoodAndLeaves() {
        Set<TreeShapes.Girth> seenGirths = EnumSet.noneOf(TreeShapes.Girth.class);
        int connectedBranches = 0;

        for (TreeShapes.Wood wood : TreeShapes.Wood.values()) {
            for (TreeShapes.Size size : TreeShapes.Size.values()) {
                for (int row = 0; row < 4; row++) {
                    int variant = (row * 7 + size.ordinal() * 3) % TreeShapes.VARIANTS;
                    TreeShapes.Voxel[] voxels = TreeShapes.create(wood, TreeShapes.Site.TEMPERATE, size,
                        wood.name().hashCode(), variant, false);
                    assertTrue(voxels.length > 10, "Tree too small: " + wood + " " + size);
                    boolean hasWood = false;
                    boolean hasLeaves = false;
                    for (TreeShapes.Voxel voxel : voxels) {
                        if (voxel.material() == TreeShapes.Material.LEAVES) {
                            hasLeaves = true;
                            assertTrue(voxel.distance() >= 1 && voxel.distance() <= 7);
                        } else {
                            hasWood = true;
                            seenGirths.add(voxel.girthEnum());
                            if (voxel.connections() != 0) connectedBranches++;
                        }
                    }
                    assertTrue(hasWood && hasLeaves, "Missing wood or leaves for " + wood + " " + size);
                }
            }
        }

        for (TreeShapes.Size age : TreeShapes.Size.values()) {
            for (int row = 0; row < 4; row++) {
                TreeShapes.Voxel[] willow = TreeShapes.willow(age, "swamp".hashCode(), row * 7, 16);
                assertTrue(willow.length > 15, "Willow too small for age " + age);
                for (TreeShapes.Voxel voxel : willow) {
                    if (voxel.material() != TreeShapes.Material.LEAVES) {
                        seenGirths.add(voxel.girthEnum());
                        if (voxel.connections() != 0) connectedBranches++;
                    }
                }
            }
        }

        assertEquals(EnumSet.allOf(TreeShapes.Girth.class), seenGirths,
            "All 5 girths (0.5x..1.5x) should be used across species and ages");
        assertTrue(connectedBranches > 100, "Expected branch sockets to connect across generated trees");
    }
}
