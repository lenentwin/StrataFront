package dev.stratafront.world;

import dev.stratafront.terrain.BiomeKind;
import dev.stratafront.terrain.JungleFerns;
import dev.stratafront.terrain.TerrainEngine;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.biome.BiomeManager;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.structure.BoundingBox;

/** Replace existing short grass, never add vegetation to a free cell. */
final class JungleFernSurvey {
    private JungleFernSurvey() {}

    static void place(LevelChunk chunk, ChunkAccess[] ring, List<BoundingBox> boxes,
                      BiomeManager biomes, TerrainEngine terrain, long seed) {
        var mask = new JungleFerns(seed);
        var targets = new BlockPos[256];
        int x0 = chunk.getPos().getMinBlockX(), z0 = chunk.getPos().getMinBlockZ();
        var grass = Blocks.SHORT_GRASS.defaultBlockState();
        var fern = Blocks.FERN.defaultBlockState();
        if (grass.getLightBlock(EmptyBlockGetter.INSTANCE, BlockPos.ZERO) != fern.getLightBlock(EmptyBlockGetter.INSTANCE, BlockPos.ZERO)
            || grass.getLightEmission() != fern.getLightEmission()
            || grass.propagatesSkylightDown(EmptyBlockGetter.INSTANCE, BlockPos.ZERO) != fern.propagatesSkylightDown(EmptyBlockGetter.INSTANCE, BlockPos.ZERO)) return;

        // Both forms count identically, even when the neighbour was generated first.
        // Biome sampling and the two-block halo use only the ring checked by the caller.
        for (int dz = -2; dz <= 17; dz++) {
            for (int dx = -2; dx <= 17; dx++) {
                int x = x0 + dx, z = z0 + dz;
                int clearance = DrySurfaceSurvey.clearance(boxes, x, z);
                if (clearance == 0) continue;
                ChunkAccess source = ring[((dz >> 4) + 1) * 3 + (dx >> 4) + 1];
                var column = terrain.sample(x, z);
                int y = column.height();
                if (column.biome() != BiomeKind.JUNGLE || y <= source.getMinBuildHeight() || y + 2 >= (source.getMaxBuildHeight() - 1)) continue;
                var floor = new BlockPos(x, y, z);
                var plant = floor.above();
                var current = source.getBlockState(plant);
                if (current != grass && current != fern) continue;
                var ground = source.getBlockState(floor);
                if (ground != Blocks.GRASS_BLOCK.defaultBlockState() || !ground.is(BlockTags.DIRT)
                    || !source.getBlockState(floor.below()).is(Blocks.DIRT)
                    || !source.getBlockState(plant.above()).is(Blocks.AIR)
                    || !grass.getCollisionShape(source, plant).isEmpty()
                    || !fern.getCollisionShape(source, plant).isEmpty()
                    || !source.getNoiseBiome(x >> 2, y >> 2, z >> 2).is(Biomes.JUNGLE)
                    || !source.getNoiseBiome(x >> 2, (y + 1) >> 2, z >> 2).is(Biomes.JUNGLE)
                    || !biomes.getBiome(floor).is(Biomes.JUNGLE)
                    || !biomes.getBiome(plant).is(Biomes.JUNGLE)) continue;
                int leaves = DrySurfaceSurvey.canopy(source, floor);
                if (!mask.suitable(x, z, column, leaves, clearance)) continue;
                mask.admit(dx, dz, y);
                if (source == chunk && current == grass) targets[dz * 16 + dx] = plant;
            }
        }
        for (int i = 0; i < targets.length; i++) {
            if (targets[i] != null && mask.grouped(i & 15, i >> 4)) {
                chunk.setBlockState(targets[i], fern, false);
            }
        }
    }
}
