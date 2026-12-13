package dev.stratafront.world;

import dev.stratafront.terrain.DryHollows;
import dev.stratafront.terrain.TerrainEngine;
import dev.stratafront.terrain.WorldOption;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.structure.BoundingBox;

/** One local pass on first generation only, after decoration of the surrounding ring. */
public final class DrySurfaceSurvey {
    private static final int BUFFER = 5;

    private DrySurfaceSurvey() {}

    public static void place(ServerLevel level, LevelChunk chunk) {
        if (!(level.getChunkSource().getGenerator() instanceof StrataGenerator generator)
            || generator.settings().option(WorldOption.DRY_HOLLOWS) != 1
            || generator.settings().landscape().duneHeight() <= 0
            || !level.getServer().isSameThread() || chunk.getPersistedStatus() != ChunkStatus.FULL
            || chunk.isUpgrading() || chunk.isOldNoiseGeneration() || !chunk.isLightCorrect()
            || containsStructure(chunk) || !containsDesert(chunk)) return;

        int cx = chunk.getPos().x(), cz = chunk.getPos().z();
        var around = new ChunkAccess[9];
        var protectedAreas = new ArrayList<BoundingBox>();
        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                // Peek only. Incomplete neighbours are not permission to load or decorate later.
                int nx = cx + dx, nz = cz + dz;
                ChunkAccess other = dx == 0 && dz == 0 ? chunk
                    : level.getChunkSource().getChunkForLighting(nx, nz) instanceof ChunkAccess a ? a : null;
                if (other == null || !other.getPersistedStatus().isOrAfter(ChunkStatus.FEATURES)
                    || other.isUpgrading() || other.isOldNoiseGeneration()) return;
                around[(dz + 1) * 3 + dx + 1] = other;
                // A reference can point to an unavailable start. Protect the entire referenced
                // chunk plus the buffer, rather than assuming a road or a piece is absent.
                if (containsStructure(other)) {
                    protectedAreas.add(new BoundingBox(nx * 16, level.getMinY(), nz * 16,
                        nx * 16 + 15, level.getMaxY(), nz * 16 + 15));
                }
            }
        }

        // Match the world's interpolated biome without asking the server for any chunks.
        var biomes = level.getBiomeManager().withDifferentSource((qx, qy, qz) ->
            around[((qz >> 2) - cz + 1) * 3 + (qx >> 2) - cx + 1].getNoiseBiome(qx, qy, qz));
        var terrain = generator.terrain(level.getSeed());
        var field = new DryHollows(level.getSeed(), terrain.settings(), terrain.bounds().seaLevel());
        for (int z = cz * 16; z < cz * 16 + 16; z++) {
            for (int x = cx * 16; x < cx * 16 + 16; x++) {
                var column = terrain.sample(x, z);
                var p = inspect(chunk, protectedAreas, field, x, z, column);
                if (p == null || !biomes.getBiome(p.target()).is(Biomes.DESERT)
                    || chunk.getHeight(Heightmap.Types.MOTION_BLOCKING, x & 15, z & 15) != p.target().getY()) continue;
                // Full opaque cube for full opaque cube. Never change fluid, headroom or neighbours.
                chunk.setBlockState(p.target(), p.after(), Block.UPDATE_SKIP_ALL_SIDEEFFECTS);
            }
        }
    }

    private static boolean containsDesert(ChunkAccess c) {
        for (var section : c.getSections()) {
            if (section.getBiomes().maybeHas(b -> b.is(Biomes.DESERT))) return true;
        }
        return false;
    }

    private static boolean containsStructure(ChunkAccess c) {
        return c.getAllReferences().values().stream().anyMatch(refs -> !refs.isEmpty())
            || c.getAllStarts().values().stream().anyMatch(start -> start != null && start.isValid());
    }

    record Proposal(BlockPos target, BlockState after) {}

    static boolean protectedFootprint(List<BoundingBox> boxes, int x, int z) {
        // Include paths and terrain adjustments even when the structure floor is higher or lower.
        if (boxes == null) return true;
        for (BoundingBox b : boxes) {
            if (x >= b.minX() - BUFFER && x <= b.maxX() + BUFFER
                && z >= b.minZ() - BUFFER && z <= b.maxZ() + BUFFER) return true;
        }
        return false;
    }

    static Proposal inspect(ChunkAccess chunk, List<BoundingBox> boxes, DryHollows field,
                            int x, int z, TerrainEngine.Column column) {
        int y = column.height();
        if ((x >> 4) != chunk.getPos().x() || (z >> 4) != chunk.getPos().z()
            || y <= chunk.getMinY() || y + 2 >= chunk.getMaxY()) return null;
        DryHollows.Mark mark = field.weathered(x, z, field.sample(x, z, column));
        if (mark == DryHollows.Mark.KEEP || protectedFootprint(boxes, x, z)
            || !chunk.getNoiseBiome(x >> 2, y >> 2, z >> 2).is(Biomes.DESERT)) return null;

        BlockPos top = new BlockPos(x, y, z);
        BlockState ground = chunk.getBlockState(top);
        // Check the actual sand/sandstone stack and empty headroom, not the height prediction.
        // In particular do not replace the support under a cactus, a plant or placed clutter.
        if (!ground.is(Blocks.SAND) || !chunk.getBlockState(top.below()).is(Blocks.SANDSTONE)) return null;
        BlockPos above = top.above();
        BlockState air = chunk.getBlockState(above);
        if (!air.is(Blocks.AIR) || !chunk.getBlockState(above.above()).is(Blocks.AIR)) return null;

        return switch (mark) {
            case CLAY_CORE -> new Proposal(top, Blocks.TERRACOTTA.defaultBlockState());
            case PALE_MARGIN, OUTCROP -> new Proposal(top, Blocks.SANDSTONE.defaultBlockState());
            case KEEP, SHELTER -> null; // No vegetation pass here.
        };
    }
}
