package dev.stratafront.client;

import net.minecraft.client.multiplayer.ClientChunkCache;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.material.MapColor;

/** Synchronous and client-thread only. There is no lookup against a Level or a server here. */
final class FieldBlockReader {
    private FieldBlockReader() {}

    static FieldBlocks.Columns find(ClientChunkCache cache, int cx, int cz) {
        // ChunkSource.getChunkNow requests FULL with create=false. Refuse even a fallback chunk.
        var chunk = cache.getChunkNow(cx, cz);
        if (chunk == null || chunk.isEmpty() || chunk.getPos().x() != cx || chunk.getPos().z() != cz)
            return null;
        // Never call getHeight(Types, ...) or getOrCreateHeightmapUnprimed: missing means unknown.
        for (var entry : chunk.getHeightmaps()) {
            if (entry.getKey() != Heightmap.Types.WORLD_SURFACE || entry.getValue() == null) continue;
            return new ColumnView(chunk, entry.getValue());
        }
        return null;
    }

    private static final class ColumnView implements FieldBlocks.Columns {
        private final LevelChunk chunk;
        private final Heightmap surface;
        private final BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();

        ColumnView(LevelChunk chunk, Heightmap surface) {
            this.chunk = chunk;
            this.surface = surface;
        }

        @Override public FieldBlocks.Top get(int x, int z) {
            int y = surface.getHighestTaken(x & 15, z & 15);
            if (chunk.isOutsideBuildHeight(y)) return null;
            var state = chunk.getBlockState(pos.set(x, y, z));
            if (state.isAir()) return null;
            // Even a custom map-color function cannot follow the getter into nearby chunks.
            MapColor color = state.getMapColor(EmptyBlockGetter.INSTANCE, pos);
            return new FieldBlocks.Top(y, state.getBlock().getDescriptionId(),
                color == MapColor.NONE ? 0xb8c3c0 : color.col);
        }

        @Override public FieldLine.Reading inspect(int x, int z) {
            int y = surface.getHighestTaken(x & 15, z & 15);
            if (chunk.isOutsideBuildHeight(y)) return FieldLine.Reading.UNKNOWN;
            var top = chunk.getBlockState(pos.set(x, y, z));
            if (top.isAir()) return FieldLine.Reading.UNKNOWN;
            if (!top.getFluidState().isEmpty()) return liquid(top);
            if (soft(top)) y--;
            if (chunk.isOutsideBuildHeight(y - 1) || chunk.isOutsideBuildHeight(y + 2))
                return FieldLine.Reading.UNKNOWN;
            // A thin roof, overhang, unsupported floor or unfamiliar shape is inconclusive.
            // Do not search through a canopy or building to guess a ground level below it.
            for (int dy = 0; dy <= 2; dy++) {
                var cell = chunk.getBlockState(pos.set(x, y + dy, z));
                if (!cell.getFluidState().isEmpty()) return liquid(cell);
                if (dy == 0 ? !floor(cell) : !(cell.isAir() || soft(cell)))
                    return FieldLine.Reading.UNKNOWN;
            }
            var lower = chunk.getBlockState(pos.set(x, y - 1, z));
            if (!lower.getFluidState().isEmpty() || !floor(lower)) return FieldLine.Reading.UNKNOWN;
            return FieldLine.Reading.floor(y);
        }

        @Override public int walkY(int x, int z) {
            var sample = inspect(x, z);
            if (sample.mark() != FieldLine.Mark.LEVEL) return FieldPath.BLOCKED;
            int y = sample.y();
            // The same exposed support and headroom as the line, plus conservative clearance
            // for a one-block jump from either side. Never look below an unknown top.
            if (chunk.isOutsideBuildHeight(y + 4)
                    || !chunk.getBlockState(pos.set(x, y + 3, z)).isAir()
                    || !chunk.getBlockState(pos.set(x, y + 4, z)).isAir()) return FieldPath.BLOCKED;
            return y;
        }

        private FieldLine.Reading liquid(BlockState cell) {
            return cell.getFluidState().is(FluidTags.WATER) ? FieldLine.Reading.WATER : FieldLine.Reading.FLUID;
        }

        private boolean soft(BlockState cell) {
            return (cell.is(Blocks.SHORT_GRASS) || cell.is(Blocks.FERN))
                && cell.getCollisionShape(EmptyBlockGetter.INSTANCE, pos).isEmpty();
        }

        private boolean floor(BlockState cell) {
            // Deliberately opt in only simple vanilla terrain. Do not query arbitrary dynamic
            // collision shapes, neighbours, entities, or the real level for context.
            return (cell.is(Blocks.GRASS_BLOCK) || cell.is(Blocks.DIRT) || cell.is(Blocks.PODZOL)
                || cell.is(Blocks.COARSE_DIRT) || cell.is(Blocks.ROOTED_DIRT) || cell.is(Blocks.STONE)
                || cell.is(Blocks.GRANITE) || cell.is(Blocks.DIORITE) || cell.is(Blocks.ANDESITE)
                || cell.is(Blocks.TUFF) || cell.is(Blocks.CALCITE) || cell.is(Blocks.MOSS_BLOCK)
                || cell.is(Blocks.SAND) || cell.is(Blocks.RED_SAND) || cell.is(Blocks.SANDSTONE)
                || cell.is(Blocks.RED_SANDSTONE) || cell.is(Blocks.GRAVEL))
                && cell.isCollisionShapeFullBlock(EmptyBlockGetter.INSTANCE, pos);
        }
    }
}
