package dev.stratafront.clutter;

import dev.stratafront.clutter.SandDriftBlock.Links;
import java.util.function.BooleanSupplier;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ChunkPos;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class SandDriftConnectionsTest {
    @Test
    void onlyPositionsMissingAtLeastOneCardinalNeighborAreDeferred() {
        for (ChunkPos chunk : new ChunkPos[]{new ChunkPos(-438, -540), new ChunkPos(-1, -1),
            new ChunkPos(0, 0), new ChunkPos(18, -71)}) {
            int marked = 0, corners = 0;
            for (int x = chunk.getMinBlockX(); x <= chunk.getMaxBlockX(); x++) {
                for (int z = chunk.getMinBlockZ(); z <= chunk.getMaxBlockZ(); z++) {
                    BlockPos p = new BlockPos(x, 66, z);
                    int missing = 0;
                    for (var n : new BlockPos[]{p.north(), p.east(), p.south(), p.west()}) {
                        if (!chunk.contains(n)) missing++;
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
