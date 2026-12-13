package dev.stratafront.trees;

import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

import static dev.stratafront.trees.TreeShapes.*;
import static dev.stratafront.trees.TreeShapes.Material.*;
import static org.junit.jupiter.api.Assertions.*;

final class EdgeCrownTest {
    @Test
    void topFoliageUsesTheTrunkFootNotThePivotRootsOrLowBoughs() {
        Voxel[] shape = {
            block(0, 0, 0, LOG_Y), block(1, 0, 0, LOG_Y), block(0, 0, 1, LOG_Y), block(1, 0, 1, LOG_Y),
            new Voxel(-4, 0, -3, BARK_X, (byte) 0, (byte) 0, ROOT_FLAG), block(-3, 0, 1, ROOT),
            block(-6, 2, -4, LEAVES), block(2, 5, 1, LEAVES), block(3, 8, 2, LEAVES)
        };
        assertEquals(new EdgeCrown(2.0, 1.0), EdgeCrown.of(shape));
        assertEquals(EdgeCrown.of(shape), EdgeCrown.of(shape.clone()));
        assertEquals(new EdgeCrown(0, 0), EdgeCrown.of(new Voxel[]{block(0, 0, 0, LOG_Y)}));
    }

    @Test
    void weakEdgesFlatCoverAndSymmetricCrownsKeepEveryOriginalTurn() {
        Voxel[] leaning = {block(0, 0, 0, LOG_Y), block(2, 7, 0, LEAVES)};
        Voxel[] symmetric = {block(0, 0, 0, LOG_Y), block(-1, 6, 0, LEAVES), block(1, 6, 0, LEAVES)};
        for (int i = 0; i < 128; i++) {
            int original = i & 3;
            assertEquals(original, EdgeCrown.rotation(leaning, original, i, 0.1, 0.004, 0.003));
            assertEquals(original, EdgeCrown.rotation(leaning, original, i, 1, 0.0002, -0.0001));
            assertEquals(original, EdgeCrown.rotation(symmetric, original, i, 1, -0.004, 0.003));
        }
    }

    @Test
    void allFourDirectionsPointTowardLessCoverWithoutRigidAlignment() {
        Voxel[] east = {block(0, 0, 0, LOG_Y), block(2, 7, 0, LEAVES)};
        for (int turn = 0; turn < 4; turn++) {
            double dx = switch (turn) { case 0 -> -0.003; case 2 -> 0.003; default -> 0; };
            double dz = switch (turn) { case 1 -> -0.003; case 3 -> 0.003; default -> 0; };
            int original = (turn + 2) & 3;
            int directed = 0;
            for (int i = 0; i < 256; i++) {
                int result = EdgeCrown.rotation(east, original, i, 1, dx, dz);
                if (result == turn) directed++;
                else assertEquals(original, result);
            }
            assertTrue(directed > 128 && directed < 240, "Expected a mixed edge: " + directed);
        }
    }

    @Test
    void realTemplatesOnlyImproveOutwardProjectionAndAreNotMutated() {
        int changes = 0;
        for (int variant = 0; variant < VARIANTS; variant++) {
            var shape = create(Wood.OAK, Site.TEMPERATE, Size.SMALL, "forest".hashCode(), variant);
            var snapshot = shape.clone();
            var crown = EdgeCrown.of(shape);
            for (int i = 0; i < 16; i++) {
                long random = mix(16L * variant + i);
                int original = (int) (random >>> 62);
                double dx = 0.003 * Math.cos(i * Math.PI / 8), dz = 0.003 * Math.sin(i * Math.PI / 8);
                int result = EdgeCrown.rotation(shape, original, random, 0.85, dx, dz);
                assertTrue(result >= 0 && result < 4);
                if (result == original) continue;
                changes++;
                for (int r = 0; r < 4; r++) {
                    assertTrue(outward(crown, result, dx, dz) >= outward(crown, r, dx, dz) - 1e-12);
                }
            }
            assertArrayEquals(snapshot, shape);
        }
        assertTrue(changes > 80, "Edge orientation must be visible across actual sapling variants");
    }

    @Test
    void parallelLookupAndFreshShapeIdentitiesGiveIdenticalTurns() {
        var shape = create(Wood.BIRCH, Site.TEMPERATE, Size.MEDIUM, "forest".hashCode(), 3);
        int[] expected = IntStream.range(0, 512)
            .map(i -> EdgeCrown.rotation(shape, i & 3, i, 1, 0.002, -0.003)).toArray();
        int[] parallel = IntStream.range(0, 512).parallel()
            .map(i -> EdgeCrown.rotation((i & 1) == 0 ? shape : shape.clone(), i & 3, i, 1, 0.002, -0.003)).toArray();
        assertArrayEquals(expected, parallel);
    }

    private static double outward(EdgeCrown crown, int rotation, double dx, double dz) {
        double x = crown.x(), z = crown.z();
        for (int i = 0; i < rotation; i++) {
            double oldX = x;
            x = -z;
            z = oldX;
        }
        return -dx * x - dz * z;
    }

    private static Voxel block(int x, int y, int z, Material material) {
        return new Voxel(x, y, z, material, (byte) 0, (byte) 0, (byte) 0);
    }
}
