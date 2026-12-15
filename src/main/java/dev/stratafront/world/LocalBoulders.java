package dev.stratafront.world;

import dev.stratafront.terrain.BiomeKind;
import dev.stratafront.terrain.TerrainEngine;
import java.util.Arrays;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.structure.BoundingBox;

/** Read-only, before the first block of the boulder. The caller retains its scatter and placement rules. */
public final class LocalBoulders {
    private LocalBoulders() {}

    public static BlockState primary(ChunkAccess chunk, TerrainEngine terrain, long seed, int x, int z,
                                     List<BoundingBox> boxes, BlockState fallback) {
        if (!fallback.is(Blocks.ANDESITE) || !fits(x) || !fits(z)
                || chunk.getPos().x != (x >> 4) || chunk.getPos().z != (z >> 4)) return fallback;
        var center = terrain.sample(x, z);
        if (!eligible(center) || !dry(center) || protectedSite(chunk, boxes, x, z)) return fallback;

        // A 3x3 boulder follows the ground by at most one block. Keep a full extra
        // cell on each face so remapVanillaOresToStrata never sees a new adjacent host.
        var pos = new BlockPos.MutableBlockPos();
        int h = center.height();
        for (int u = x - 2; u <= x + 2; u++) {
            for (int v = z - 2; v <= z + 2; v++) {
                for (int y = h - 1; y <= h + 3; y++) {
                    var state = chunk.getBlockState(pos.set(u, y, v));
                    if (!state.getFluidState().isEmpty() || (!state.isAir()
                            && BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath().endsWith("_ore"))) {
                        return fallback;
                    }
                }
            }
        }

        // Do not infer the boulder from the geological province alone. Check an actual
        // exposed two-block face, not the footprint, a loose surface rock or buried soil.
        var patch = new Patch();
        Block found = null;
        for (int dz = -4; dz <= 4; dz++) {
            for (int dx = -4; dx <= 4; dx++) {
                if (dx * dx + dz * dz > 20) continue;
                int u = x + dx, v = z + dz;
                var col = terrain.sample(u, v);
                if (!dry(col) || (!outsideFootprint(dx, dz) && !eligible(col))) return fallback;
                int y = col.height();
                if (y <= chunk.getMinBuildHeight() || y >= (chunk.getMaxBuildHeight() - 1) - 2) return fallback;
                var top = chunk.getBlockState(pos.set(u, y, v));
                var above = chunk.getBlockState(pos.set(u, y + 1, v));
                if (!top.getFluidState().isEmpty() || !above.getFluidState().isEmpty()) return fallback;
                if (!eligible(col) || !outsideFootprint(dx, dz) || !above.isAir()
                        || !chunk.getBlockState(pos.set(u, y + 2, v)).isAir()) continue;
                if (!top.is(Blocks.GRANITE) && !top.is(Blocks.DIORITE) && !top.is(Blocks.ANDESITE)) continue;

                Block material = top.getBlock();
                if (!chunk.getBlockState(pos.set(u, y - 1, v)).is(material)
                        || !ColumnBlocks.bedrockMaterial(terrain, u, y, v, col).is(material)
                        || !ColumnBlocks.bedrockMaterial(terrain, u, y - 1, v, col).is(material)) continue;
                var layer = ColumnBlocks.computeSurfaceLayer(terrain, seed, col, u, v);
                if (layer.soilDepth() != 0 || !layer.surface().is(material)) continue;
                if (material == Blocks.ANDESITE || (found != null && found != material)) return fallback;
                found = material;
                patch.mark(dx, dz, y);
            }
        }
        return found != null && patch.connected() ? found.defaultBlockState() : fallback;
    }

    static boolean fits(int coordinate) {
        int local = coordinate & 15;
        return local >= 4 && local <= 11;
    }

    static boolean outsideFootprint(int dx, int dz) {
        return Math.max(Math.abs(dx), Math.abs(dz)) > 1 && dx * dx + dz * dz <= 20;
    }

    static boolean eligible(TerrainEngine.Column c) {
        return c.biome() == BiomeKind.PLAINS || c.biome() == BiomeKind.MEADOW;
    }

    static boolean dry(TerrainEngine.Column c) {
        return !c.waterfall() && !c.river() && !c.lake() && c.waterLevel() <= c.height()
            && c.riverInfluence() <= .10 && c.lakeShoreline() <= .04
            && c.lakeInfluence() <= .10 && c.dryLandscape() <= .45;
    }

    private static boolean protectedSite(ChunkAccess chunk, List<BoundingBox> boxes, int x, int z) {
        // Reuse the generator's already collected neighbourhood. No additional chunk lookup.
        for (var refs : chunk.getAllReferences().values()) if (!refs.isEmpty()) return true;
        for (var start : chunk.getAllStarts().values()) if (start != null && start.isValid()) return true;
        for (var b : boxes) {
            if (x >= b.minX() - 6 && x <= b.maxX() + 6
                    && z >= b.minZ() - 6 && z <= b.maxZ() + 6) return true;
        }
        return false;
    }

    /** At least six agreeing columns, of which four actually meet along an edge. */
    static final class Patch {
        private static final int EMPTY = Integer.MIN_VALUE;
        private final int[] height = new int[81];
        private int size;

        Patch() { Arrays.fill(height, EMPTY); }

        void mark(int dx, int dz, int y) {
            int p = (dz + 4) * 9 + dx + 4;
            if (height[p] == EMPTY) size++;
            height[p] = y;
        }

        boolean connected() {
            if (size < 6) return false;
            boolean[] seen = new boolean[height.length];
            for (int p = 0; p < height.length; p++) {
                if (height[p] != EMPTY && !seen[p] && visit(p, seen) >= 4) return true;
            }
            return false;
        }

        private int visit(int p, boolean[] seen) {
            seen[p] = true;
            int n = 1;
            if (p % 9 != 0) n += link(p, p - 1, seen);
            if (p % 9 != 8) n += link(p, p + 1, seen);
            if (p >= 9) n += link(p, p - 9, seen);
            if (p < 72) n += link(p, p + 9, seen);
            return n;
        }

        private int link(int a, int b, boolean[] seen) {
            if (seen[b] || height[b] == EMPTY || Math.abs(height[a] - height[b]) > 1) return 0;
            return visit(b, seen);
        }
    }
}
