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
        double density = terrain.settings().option(WorldOption.MEADOW_FLOWERS);
        if (density == 0) return;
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
                long patch = hash(seed, Math.floorDiv(bx, 18), Math.floorDiv(bz, 18));
                double coverage = 0.006 + 0.11 * Math.pow(unit(patch), 4) * Math.max(0.25, 1 - column.slope());
                if (unit(hash(seed + 83, bx, bz)) >= -Math.expm1(-coverage * density) ||
                    !chunk.getBlockState(pos.set(bx, height, bz)).is(Blocks.GRASS_BLOCK)) continue;
                pos.set(bx, height + 1, bz);
                if (chunk.getBlockState(pos).isAir()) {
                    chunk.setBlockState(pos, MIX[(int) Long.remainderUnsigned(patch >>> 8, MIX.length)]);
                }
            }
        }
    }

    private static long hash(long seed, int x, int z) {
        long n = seed ^ x * 0x9e3779b97f4a7c15L ^ z * 0xd1b54a32d192ed03L;
        n = (n ^ (n >>> 30)) * 0xbf58476d1ce4e5b9L;
        n = (n ^ (n >>> 27)) * 0x94d049bb133111ebL;
        return n ^ (n >>> 31);
    }

    private static double unit(long bits) {
        return (bits >>> 11) * 0x1.0p-53;
    }
}
