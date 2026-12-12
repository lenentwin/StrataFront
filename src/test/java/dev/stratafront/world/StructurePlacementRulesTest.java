package dev.stratafront.world;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class StructurePlacementRulesTest {
    @Test
    void exemptStructuresIncludeStrongholdAndUnderwaterFeatures() {
        assertTrue(StructurePlacementRules.isExemptSurfaceStructure("stronghold"));
        assertTrue(StructurePlacementRules.isExemptSurfaceStructure("monument"));
        assertTrue(StructurePlacementRules.isExemptSurfaceStructure("buried_treasure"));
        assertTrue(StructurePlacementRules.isExemptSurfaceStructure("ruined_portal_ocean"));
        assertTrue(StructurePlacementRules.isExemptSurfaceStructure("shipwreck"));
        assertTrue(StructurePlacementRules.isExemptSurfaceStructure("ocean_ruin_cold"));
        assertFalse(StructurePlacementRules.isExemptSurfaceStructure("village_plains"));
        assertFalse(StructurePlacementRules.isExemptSurfaceStructure("pillager_outpost"));
        assertFalse(StructurePlacementRules.isExemptSurfaceStructure("ruined_portal"));
    }

    @Test
    void voxelAndTrunkBoxClearanceBlocksInteriorAndBorderIntrusion() {
        // Simulated house box [10..20, 70..78, 30..40]
        assertTrue(StructurePlacementRules.withinBox(10, 70, 30, 20, 78, 40, 15, 74, 35, 1, 1, 1));
        assertTrue(StructurePlacementRules.withinBox(10, 70, 30, 20, 78, 40, 9, 74, 35, 1, 1, 1));
        assertTrue(StructurePlacementRules.withinBox(10, 70, 30, 20, 78, 40, 15, 79, 35, 1, 1, 1));
        assertFalse(StructurePlacementRules.withinBox(10, 70, 30, 20, 78, 40, 8, 74, 35, 1, 1, 1));
        assertFalse(StructurePlacementRules.withinBox(10, 70, 30, 20, 78, 40, 15, 80, 35, 1, 1, 1));

        // Trunk pad=5 blocks nearby trunks while allowing distant trees (whose intruding canopy voxels are clipped separately)
        assertTrue(StructurePlacementRules.withinBox(10, 70, 30, 20, 78, 40, 25, 72, 35, 5, 6, 10));
        assertFalse(StructurePlacementRules.withinBox(10, 70, 30, 20, 78, 40, 26, 72, 35, 5, 6, 10));
    }

    @Test
    void surfaceLimitsDifferentiateOutpostMansionAndCamp() {
        var outpost = StructurePlacementRules.surfaceLimits("pillager_outpost");
        var camp = StructurePlacementRules.surfaceLimits("abandoned_camp_taiga");
        var temple = StructurePlacementRules.surfaceLimits("desert_pyramid");
        assertTrue(outpost.maxBury() > temple.maxBury());
        assertTrue(outpost.maxSlope() > temple.maxSlope());
        assertTrue(camp.maxSlope() < temple.maxSlope());
    }
}
