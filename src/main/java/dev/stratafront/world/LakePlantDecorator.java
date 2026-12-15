package dev.stratafront.world;

import dev.stratafront.terrain.LakePlants;
import dev.stratafront.terrain.TerrainEngine;
import dev.stratafront.wetland.WetlandBlocks;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;

final class LakePlantDecorator {
    private LakePlantDecorator() {}

    static void place(ChunkAccess chunk, TerrainEngine terrain, ColumnBlocks[] columns, long seed) {
        var settings = terrain.settings();
        if (settings.landscape().lakePlantDensity() == 0) return;
        int x0 = chunk.getPos().getMinBlockX();
        int z0 = chunk.getPos().getMinBlockZ();
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (int z = 0; z < 16; z++) {
            for (int x = 0; x < 16; x++) {
                ColumnBlocks blocks = columns[z * 16 + x];
                TerrainEngine.Column column = blocks.terrainColumn();
                if (!column.lake() && !column.river() && !LakePlants.wetland(column.biome())) continue;
                int depth = column.waterLevel() - column.height();
                if (depth < 1 || depth > 4) continue;
                int bx = x0 + x;
                int bz = z0 + z;
                if (!WetlandBlocks.suitableSediment(chunk.getBlockState(pos.set(bx, column.height(), bz)))) continue;

                var patch = LakePlants.sample(settings, seed, bx, bz, column);
                if (patch.rush() && blocks.isFullWaterCap() &&
                    placeRush(chunk, pos, bx, column.waterLevel(), bz, patch.age(), patch.count(),
                        patch.cattail() ? WetlandBlocks.CATTAIL : WetlandBlocks.REED)) continue;

                Block plant = switch (patch.flower()) {
                    case PINK -> WetlandBlocks.PINK_LOTUS;
                    case WHITE -> WetlandBlocks.WHITE_LOTUS;
                    case BLOOM -> WetlandBlocks.BLOOMING_LILY_PAD;
                    case LILY -> Blocks.LILY_PAD;
                    case NONE -> null;
                };
                if (plant != null && (!column.lake() || column.river() || !settings.scenicDetailEnabled()
                        || chunk.getBlockState(pos.set(bx, column.waterLevel(), bz)).is(Blocks.WATER))) {
                    setIf(chunk, pos.set(bx, column.waterLevel() + 1, bz), plant.defaultBlockState(), false);
                }
                if (patch.greens()) {
                    setIf(chunk, pos.set(bx, column.height() + 1, bz), Blocks.SEAGRASS.defaultBlockState(), true);
                }
            }
        }
    }

    private static boolean placeRush(ChunkAccess chunk, BlockPos.MutableBlockPos pos, int x, int y, int z, int age, int count, Block plant) {
        if (chunk.isOutsideBuildHeight(y + age) || !chunk.getBlockState(pos.set(x, y, z)).is(Blocks.WATER)) return false;
        for (int i = 1; i <= age; i++) {
            if (!chunk.getBlockState(pos.set(x, y + i, z)).isAir()) return false;
        }
        int style = WetlandBlocks.reedStyle(x, z);
        for (int i = 0; i <= age; i++) {
            chunk.setBlockState(pos.set(x, y + i, z), WetlandBlocks.reedSegment(plant, age, i, count, style), false);
        }
        return true;
    }

    private static void setIf(ChunkAccess chunk, BlockPos pos, BlockState plant, boolean underwater) {
        BlockState old = chunk.getBlockState(pos);
        if (underwater ? old.is(Blocks.WATER) : old.isAir()) chunk.setBlockState(pos, plant, false);
    }
}
