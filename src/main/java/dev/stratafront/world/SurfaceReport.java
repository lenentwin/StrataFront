package dev.stratafront.world;

import dev.stratafront.terrain.TerrainEngine;
import net.minecraft.world.level.block.state.BlockState;

/** Worldgen values before decoration or player edits. Does not load neighboring chunks. */
public record SurfaceReport(String water, int level, int depth, BlockState material, boolean marineShore) {
    public static SurfaceReport sample(TerrainEngine terrain, long seed, int x, int z) {
        var col = terrain.sample(x, z);
        var blocks = new ColumnBlocks(terrain, seed, x, z, terrain.entrances().aroundRegion(x, z, x, z));
        CoastalCliffDecorator.Top cliffTop = CoastalCliffDecorator.sampleTop(terrain, seed, x, z, col);
        int topSolidY = cliffTop != null ? Math.max(col.height(), cliffTop.y()) : col.height();
        BlockState topMaterial = cliffTop != null && cliffTop.y() > col.height() ? cliffTop.block() : blocks.at(col.height());
        boolean wet = col.waterLevel() > topSolidY;
        String kind = !wet ? "dry" : col.lake() ? "lake" : col.river() ? "river" : col.seaWater() ? "sea" : "other";
        boolean shore = !wet && terrain.nearSurf(x, z);
        if (col.seaWater() && wet) {
            for (int i = -1; i <= 1 && !shore; i++) {
                for (int j = -1; j <= 1; j++) {
                    if (i == 0 && j == 0) continue;
                    int step = i != 0 && j != 0 ? 8 : 12;
                    var beside = terrain.sample(x + step * i, z + step * j);
                    if (beside.height() >= TerrainEngine.SEA_LEVEL && beside.waterLevel() <= beside.height()) {
                        shore = true;
                        break;
                    }
                }
            }
        }
        return new SurfaceReport(kind, wet ? col.waterLevel() : TerrainEngine.NO_WATER,
            wet ? col.waterLevel() - topSolidY : 0, topMaterial, shore);
    }
}
