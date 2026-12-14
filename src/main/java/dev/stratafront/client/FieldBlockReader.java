package dev.stratafront.client;

import net.minecraft.client.multiplayer.ClientChunkCache;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.EmptyBlockGetter;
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
            Heightmap surface = entry.getValue();
            var pos = new BlockPos.MutableBlockPos();
            return (x, z) -> {
                int y = surface.getHighestTaken(x & 15, z & 15);
                if (chunk.isOutsideBuildHeight(y)) return null;
                var state = chunk.getBlockState(pos.set(x, y, z));
                if (state.isAir()) return null;
                // Even a custom map-color function cannot follow the getter into nearby chunks.
                MapColor color = state.getMapColor(EmptyBlockGetter.INSTANCE, pos);
                return new FieldBlocks.Top(y, state.getBlock().getDescriptionId(),
                    color == MapColor.NONE ? 0xb8c3c0 : color.col);
            };
        }
        return null;
    }
}
