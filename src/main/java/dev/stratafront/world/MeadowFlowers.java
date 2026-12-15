package dev.stratafront.world;

import dev.stratafront.terrain.BiomeKind;
import dev.stratafront.terrain.TerrainEngine;
import dev.stratafront.terrain.WorldOption;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;

final class MeadowFlowers {
    private static final BlockState[] MIX = {
        Blocks.DANDELION.defaultBlockState(), Blocks.POPPY.defaultBlockState(), Blocks.OXEYE_DAISY.defaultBlockState(),
        Blocks.CORNFLOWER.defaultBlockState(), Blocks.AZURE_BLUET.defaultBlockState(), Blocks.ALLIUM.defaultBlockState()
    };

    private MeadowFlowers() {}

    static void place(ChunkAccess chunk, TerrainEngine terrain, ColumnBlocks[] columns, long seed) {
        place(chunk, terrain, columns, seed, false);
    }

    static void place(ChunkAccess chunk, TerrainEngine terrain, ColumnBlocks[] columns, long seed, boolean drifts) {
        double density = terrain.settings().option(WorldOption.MEADOW_FLOWERS);
        if (density == 0) return;
        MeadowPatches patches = new MeadowPatches(seed, density, drifts);
        int x0 = chunk.getPos().getMinBlockX();
        int z0 = chunk.getPos().getMinBlockZ();
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (int z = 0; z < 16; z++) {
            for (int x = 0; x < 16; x++) {
                TerrainEngine.Column column = columns[z * 16 + x].terrainColumn();
                BiomeKind biome = column.biome();
                if (biome != BiomeKind.PLAINS && biome != BiomeKind.MEADOW && biome != BiomeKind.FLOWER_FOREST
                    && biome != BiomeKind.YOSEMITE_VALLEY && biome != BiomeKind.DESERT_OASIS
                    && biome != BiomeKind.WHITE_CLIFFS) continue;
                if (column.height() <= column.waterLevel() || column.slope() > 0.46) continue;
                int bx = x0 + x;
                int bz = z0 + z;
                int height = column.height();
                int flower = patches.flower(bx, bz, column.slope());
                if (flower == MeadowPatches.NONE ||
                    !chunk.getBlockState(pos.set(bx, height, bz)).is(Blocks.GRASS_BLOCK)) continue;
                pos.set(bx, height + 1, bz);
                if (chunk.getBlockState(pos).isAir()) {
                    chunk.setBlockState(pos, MIX[flower], false);
                }
            }
        }
    }
}
