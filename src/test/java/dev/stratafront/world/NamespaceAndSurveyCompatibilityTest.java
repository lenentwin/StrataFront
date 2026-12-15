package dev.stratafront.world;

import dev.stratafront.Stratafront;
import java.util.Optional;
import net.minecraft.resources.Identifier;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Verifies P0.5 namespace isolation and survey safety:
 * - Two namespaces with identical paths (e.g. {@code minecraft:monument} vs {@code othermod:monument},
 *   {@code minecraft:spring_water} vs {@code othermod:spring_water}) are cleanly distinguished.
 * - Third-party tree and structure features are preserved by explicit policy.
 * - {@link DrySurfaceSurvey#ringIndex} stays safely inside {@code [0..8]} even on extreme Voronoi jitter.
 */
class NamespaceAndSurveyCompatibilityTest {

    @Test
    void structureRulesIsolateNamespacesWithIdenticalPaths() {
        Identifier vanillaMonument = Identifier.withDefaultNamespace("monument");
        Identifier moddedMonument = Identifier.fromNamespaceAndPath("othermod", "monument");
        Identifier vanillaStronghold = Identifier.withDefaultNamespace("stronghold");
        Identifier moddedStronghold = Identifier.fromNamespaceAndPath("othermod", "stronghold");
        Identifier vanillaMansion = Identifier.withDefaultNamespace("mansion");
        Identifier moddedMansion = Identifier.fromNamespaceAndPath("othermod", "mansion");
        Identifier strataCamp = Stratafront.id("abandoned_camp_taiga");
        Identifier moddedCamp = Identifier.fromNamespaceAndPath("othermod", "abandoned_camp_taiga");

        assertTrue(StructurePlacementRules.isVanillaOceanMonument(vanillaMonument));
        assertFalse(StructurePlacementRules.isVanillaOceanMonument(moddedMonument),
            "Third-party othermod:monument must never be shifted as a vanilla ocean monument");

        assertTrue(StructurePlacementRules.isExemptSurfaceStructure(vanillaStronghold));
        assertFalse(StructurePlacementRules.isExemptSurfaceStructure(moddedStronghold));

        assertTrue(StructurePlacementRules.shouldFilterSurfaceTerrain(vanillaMansion));
        assertTrue(StructurePlacementRules.shouldFilterSurfaceTerrain(strataCamp));
        assertFalse(StructurePlacementRules.shouldFilterSurfaceTerrain(moddedMonument));
        assertFalse(StructurePlacementRules.shouldFilterSurfaceTerrain(moddedMansion));
        assertFalse(StructurePlacementRules.shouldFilterSurfaceTerrain(moddedCamp));

        // Limits differentiate vanilla/strata namespaces cleanly without misclassifying foreign namespaces
        assertEquals(5, StructurePlacementRules.surfaceLimits(vanillaMansion).maxBury());
        assertEquals(4, StructurePlacementRules.surfaceLimits(moddedMansion).maxBury());
        assertEquals(3, StructurePlacementRules.surfaceLimits(strataCamp).maxBury());
        assertEquals(4, StructurePlacementRules.surfaceLimits(moddedCamp).maxBury());
    }

    @Test
    void vanillaDecorationFilterIsolatesNamespacesAndPreservesThirdPartyTrees() {
        for (String path : new String[]{
            "patch_waterlily", "lake_lava_surface", "lake_lava_underground",
            "spring_lava", "spring_lava_frozen", "spring_water",
            "flower_plain", "flower_meadow", "patch_sunflower"
        }) {
            assertTrue(StrataGenerator.VanillaDecoration.isExcludedVanillaPlacedFeature(
                Identifier.withDefaultNamespace(path)), "Expected vanilla feature excluded: " + path);
            assertFalse(StrataGenerator.VanillaDecoration.isExcludedVanillaPlacedFeature(
                Identifier.fromNamespaceAndPath("othermod", path)),
                "Third-party feature with same path must NOT be excluded: othermod:" + path);
        }
        assertFalse(StrataGenerator.VanillaDecoration.isExcludedVanillaPlacedFeature(null));

        // Tree-stripping policy: strip vanilla and inline anonymous trees; preserve third-party mod trees
        assertTrue(StrataGenerator.VanillaDecoration.shouldStripTreeFeature(
            Optional.of(Identifier.withDefaultNamespace("trees_plains")), true));
        assertTrue(StrataGenerator.VanillaDecoration.shouldStripTreeFeature(Optional.empty(), true));
        assertFalse(StrataGenerator.VanillaDecoration.shouldStripTreeFeature(
            Optional.of(Identifier.fromNamespaceAndPath("biomesoplenty", "trees_plains")), true));
        assertFalse(StrataGenerator.VanillaDecoration.shouldStripTreeFeature(
            Optional.of(Identifier.withDefaultNamespace("ore_iron_middle")), false));
    }

    @Test
    void drySurfaceSurveyRingIndexAlwaysClampsInside3x3Window() {
        int cx = 10, cz = -20;
        for (int qz = (cz - 3) * 4; qz <= (cz + 3) * 4; qz++) {
            for (int qx = (cx - 3) * 4; qx <= (cx + 3) * 4; qx++) {
                int idx = DrySurfaceSurvey.ringIndex(qx, qz, cx, cz);
                assertTrue(idx >= 0 && idx < 9, "ringIndex out of [0..8]: " + idx);
            }
        }
        // Center chunk maps cleanly to index 4
        assertEquals(4, DrySurfaceSurvey.ringIndex(cx * 4, cz * 4, cx, cz));
        assertEquals(4, DrySurfaceSurvey.ringIndex(cx * 4 + 3, cz * 4 + 3, cx, cz));
        // North-west neighbor maps to index 0, south-east neighbor maps to index 8
        assertEquals(0, DrySurfaceSurvey.ringIndex((cx - 1) * 4, (cz - 1) * 4, cx, cz));
        assertEquals(8, DrySurfaceSurvey.ringIndex((cx + 1) * 4, (cz + 1) * 4, cx, cz));
    }

    @Test
    void drySurfaceSurveySkipStatsResetAndReportAllReasons() {
        DrySurfaceSurvey.resetStats();
        DrySurfaceSurvey.Stats s = DrySurfaceSurvey.stats();
        assertEquals(0L, s.applied());
        for (DrySurfaceSurvey.SkipReason reason : DrySurfaceSurvey.SkipReason.values()) {
            assertEquals(0L, s.skipped(reason));
        }
    }
}
