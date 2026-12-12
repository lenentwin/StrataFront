package dev.stratafront.world;

/**
 * Pure-Java surface structure classification rules shared by {@link StrataGenerator} and unit tests.
 */
final class StructurePlacementRules {
    private StructurePlacementRules() {}

    /**
     * Structures that use {@code GenerationStep.Decoration.SURFACE_STRUCTURES} in vanilla Minecraft
     * but belong underground or underwater and must never be rejected by surface terrain checks.
     */
    static boolean isExemptSurfaceStructure(String path) {
        return path.equals("stronghold")
            || path.equals("buried_treasure")
            || path.equals("monument")
            || path.equals("ruined_portal_ocean")
            || path.startsWith("shipwreck")
            || path.startsWith("ocean_ruin");
    }
}
