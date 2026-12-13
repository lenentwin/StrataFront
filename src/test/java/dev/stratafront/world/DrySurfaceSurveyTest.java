package dev.stratafront.world;

import java.util.List;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import org.junit.jupiter.api.Test;

import static dev.stratafront.world.DrySurfaceSurvey.protectedFootprint;
import static org.junit.jupiter.api.Assertions.*;

final class DrySurfaceSurveyTest {
    @Test
    void jungleFadeStartsOnlyBeyondTheFiveBlockBuffer() {
        var structures = List.of(new BoundingBox(-32, 90, 16, -17, 100, 31));
        assertEquals(0, DrySurfaceSurvey.clearance(null, -5, 37));
        assertEquals(0, DrySurfaceSurvey.clearance(structures, -12, 36));
        for (int i = 1; i <= 8; i++) {
            assertEquals(i, DrySurfaceSurvey.clearance(structures, -12 + i, 36 + i));
            assertEquals(i, DrySurfaceSurvey.clearance(structures, -37 - i, 11 - i));
        }
        assertEquals(8, DrySurfaceSurvey.clearance(List.of(), -32, 30));
    }

    @Test
    void includesRoadsAndFiveBlocksBeyondBothAxesEvenAcrossChunkEdges() {
        var structures = List.of(new BoundingBox(-32, 90, 16, -17, 100, 31));
        assertTrue(protectedFootprint(null, -9, 43));
        assertTrue(protectedFootprint(structures, -37, 11));
        assertTrue(protectedFootprint(structures, -12, 36));
        assertTrue(protectedFootprint(structures, -17, 16));
        assertFalse(protectedFootprint(structures, -11, 36));
        assertFalse(protectedFootprint(structures, -32, 10));
        assertFalse(protectedFootprint(List.of(), -32, 30));
    }
}
