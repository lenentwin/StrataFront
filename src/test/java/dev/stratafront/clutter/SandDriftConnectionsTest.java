package dev.stratafront.clutter;

import dev.stratafront.clutter.SandDriftBlock.Links;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class SandDriftConnectionsTest {
    @Test
    void onlyPositionsMissingAtLeastOneCardinalNeighborAreDeferred() {
        for (int[] chunk : new int[][]{{-438, -540}, {-1, -1}, {0, 0}, {18, -71}}) {
            int minX = chunk[0] << 4, maxX = minX + 15;
            int minZ = chunk[1] << 4, maxZ = minZ + 15;
            int marked = 0, corners = 0;
            for (int x = minX; x <= maxX; x++) {
                for (int z = minZ; z <= maxZ; z++) {
                    int missing = 0;
                    for (int[] n : new int[][]{{x, z - 1}, {x + 1, z}, {x, z + 1}, {x - 1, z}}) {
                        if (n[0] < minX || n[0] > maxX || n[1] < minZ || n[1] > maxZ) missing++;
                    }
                    assertEquals(missing != 0, Links.atRim(x, z));
                    if (Links.atRim(x, z)) marked++;
                    if (missing == 2) corners++;
                }
            }
            assertEquals(60, marked);
            assertEquals(4, corners);
        }
    }

    @Test
    void bothSidesOfNegativeCoordinateSeamAndNorthFacingSandAreDeferred() {
        // Seed -7282931717569368816: one layer next to three; only the faces can change.
        assertTrue(Links.atRim(-6993, -8631));
        assertTrue(Links.atRim(-6992, -8631));
        assertFalse(Links.atRim(-6994, -8631));
        assertFalse(Links.atRim(-6991, -8631));
        assertTrue(Links.atRim(-1108, 5520));
    }

    @Test
    void onlyExposedAirMayConsultTheLowerCell() {
        BooleanSupplier forbidden = () -> fail("No lower-cell probe for an occupied neighbor");
        assertTrue(Links.joins(true, false, forbidden));   // same-level drift or accepted sand
        assertFalse(Links.joins(false, false, forbidden)); // occupied by e.g. water over sand
        assertTrue(Links.joins(false, true, () -> true));
        assertFalse(Links.joins(false, true, () -> false));
    }
}
