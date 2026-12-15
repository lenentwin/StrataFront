package dev.stratafront.world;

import dev.stratafront.Stratafront;
import net.minecraft.resources.Identifier;

/**
 * Pure-Java surface structure classification and exclusion helpers shared by world decorators and unit tests.
 */
public final class StructurePlacementRules {
    private StructurePlacementRules() {}

    public static boolean isVanillaStructure(Identifier id) {
        return id != null && Identifier.DEFAULT_NAMESPACE.equals(id.getNamespace());
    }

    public static boolean isStrataStructure(Identifier id) {
        return id != null && Stratafront.ID.equals(id.getNamespace());
    }

    public static boolean isVanillaOceanMonument(Identifier id) {
        return isVanillaStructure(id) && "monument".equals(id.getPath());
    }

    /**
     * Explicit third-party policy: StrataFront's surface-terrain rejection rules only govern vanilla
     * ({@code minecraft:*}) and StrataFront ({@code stratafront_wgo:*}) surface structures so third-party
     * mods with colliding paths (e.g. {@code othermod:monument} or {@code othermod:village}) are untouched.
     */
    public static boolean shouldFilterSurfaceTerrain(Identifier id) {
        return isVanillaStructure(id) || isStrataStructure(id);
    }

    /**
     * Namespace-aware check: only vanilla ({@code minecraft:*}) underwater/underground structures are
     * matched by the vanilla exemption list.
     */
    public static boolean isExemptSurfaceStructure(Identifier id) {
        return isVanillaStructure(id) && isExemptSurfaceStructure(id.getPath());
    }

    /**
     * Structures that use {@code GenerationStep.Decoration.SURFACE_STRUCTURES} in vanilla Minecraft
     * but belong underground or underwater and must never be rejected by surface terrain checks.
     */
    public static boolean isExemptSurfaceStructure(String path) {
        return path.equals("stronghold")
            || path.equals("buried_treasure")
            || path.equals("monument")
            || path.equals("ruined_portal_ocean")
            || path.startsWith("shipwreck")
            || path.startsWith("ocean_ruin");
    }

    /**
     * Tests whether a world coordinate lies within an axis-aligned structure piece bounding box
     * expanded by horizontal and vertical clearances.
     */
    public static boolean withinBox(int minX, int minY, int minZ, int maxX, int maxY, int maxZ,
                                    int x, int y, int z, int padXZ, int padDown, int padUp) {
        return x >= minX - padXZ && x <= maxX + padXZ
            && z >= minZ - padXZ && z <= maxZ + padXZ
            && y >= minY - padDown && y <= maxY + padUp;
    }

    /**
     * Pure-Java surface fit limits per structure family (used by {@link StrataGenerator} and unit tests).
     */
    public record SurfaceLimits(int maxBury, int maxDrop, int maxRelief, double maxSlope) {}

    public static SurfaceLimits surfaceLimits(Identifier id) {
        if (isVanillaStructure(id)) {
            if ("mansion".equals(id.getPath())) return new SurfaceLimits(5, 10, 12, 0.60);
            if ("pillager_outpost".equals(id.getPath())) return new SurfaceLimits(6, 10, 12, 0.62);
        } else if (isStrataStructure(id) && id.getPath().startsWith("abandoned_camp")) {
            return new SurfaceLimits(3, 3, 5, 0.36);
        }
        return new SurfaceLimits(4, 8, 9, 0.56);
    }

    public static SurfaceLimits surfaceLimits(String path) {
        if (path.equals("mansion")) {
            return new SurfaceLimits(5, 10, 12, 0.60);
        }
        if (path.equals("pillager_outpost")) {
            return new SurfaceLimits(6, 10, 12, 0.62);
        }
        if (path.startsWith("abandoned_camp")) {
            return new SurfaceLimits(3, 3, 5, 0.36);
        }
        return new SurfaceLimits(4, 8, 9, 0.56);
    }
}
