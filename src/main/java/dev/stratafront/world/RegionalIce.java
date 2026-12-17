package dev.stratafront.world;

import dev.stratafront.terrain.BiomeKind;
import dev.stratafront.terrain.TerrainEngine;
import dev.stratafront.terrain.TerrainNoise;
import java.util.List;
import net.minecraft.core.BlockPos.MutableBlockPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.structure.BoundingBox;

public final class RegionalIce {
    private static final long LAKE_SALT = 4554563727895670107L;
    private static final long POLAR_SALT = 3246081232649931751L;
    private static final int[][] LAKE_RIM = new int[][]{{5, 0}, {-5, 0}, {0, 5}, {0, -5}, {3, 3}, {3, -3}, {-3, 3}, {-3, -3}};
    private static final int[][] OPEN_SEA = new int[][]{
        {12, 0}, {-12, 0}, {0, 12}, {0, -12}, {24, 0}, {-24, 0}, {0, 24}, {0, -24}, {17, 17}, {17, -17}, {-17, 17}, {-17, -17}
    };

    private RegionalIce() {
    }

    public static RegionalIce.Kind kind(TerrainEngine terrain, long seed, int x, int z, TerrainEngine.Column c) {
        if (terrain.settings().regionalIdentityEnabled()
            && lakeInterior(c, c.waterLevel())
            && c.temperature() < -0.67
            && floe(seed ^ 4554563727895670107L, x, z, 48, 9.0, 0.3)) {
            for (int[] d : LAKE_RIM) {
                TerrainEngine.Column near = terrain.sample(x + d[0], z + d[1]);
                if (!lakeInterior(near, c.waterLevel()) || near.temperature() > -0.56) {
                    return RegionalIce.Kind.NONE;
                }
            }

            return RegionalIce.Kind.LAKE;
        } else if (terrain.settings().oceanReworkEnabled()
            && c.biome() == BiomeKind.FROZEN_OCEAN
            && polarOpen(c, 21)
            && c.temperature() < -0.77
            && floe(seed ^ 3246081232649931751L, x, z, 128, 22.0, 0.29)) {
            for (int[] d : OPEN_SEA) {
                TerrainEngine.Column near = terrain.sample(x + d[0], z + d[1]);
                if (!polarOpen(near, 17) || near.temperature() > -0.58) {
                    return RegionalIce.Kind.NONE;
                }
            }

            return RegionalIce.Kind.POLAR;
        } else {
            return RegionalIce.Kind.NONE;
        }
    }

    private static boolean lakeInterior(TerrainEngine.Column c, int waterY) {
        return c.lake()
            && !c.seaWater()
            && c.waterLevel() == waterY
            && waterY >= 66
            && waterY - c.height() >= 3
            && !c.river()
            && !c.waterfall()
            && !c.underground().present()
            && c.riverInfluence() < 0.055
            && c.coastalDrop() <= 0.0
            && c.biome() != BiomeKind.VOLCANIC_CALDERA;
    }

    private static boolean polarOpen(TerrainEngine.Column c, int depth) {
        return c.seaWater()
            && !c.river()
            && !c.lake()
            && !c.waterfall()
            && c.waterLevel() - c.height() >= depth
            && c.riverInfluence() < 0.03
            && c.lakeInfluence() < 0.04
            && c.coastalDrop() <= 0.0;
    }

    private static boolean floe(long seed, int x, int z, int cellSize, double warp, double maxRadius) {
        double wx = x + warp * TerrainNoise.simplex(seed + 317L, x, z, 2.8 * cellSize);
        double wz = z + warp * TerrainNoise.simplex(seed + 331L, x, z, 2.6 * cellSize);
        int gx = (int)Math.floor(wx / cellSize);
        int gz = (int)Math.floor(wz / cellSize);
        long bits = hash(seed, gx, gz);
        double rx = 0.42 + 0.16 * ((bits & 255L) / 255.0);
        double rz = 0.42 + 0.16 * ((bits >>> 8 & 255L) / 255.0);
        double relX = wx / cellSize - gx - rx;
        double relZ = wz / cellSize - gz - rz;
        double skew = ((bits >>> 16 & 255L) / 255.0 - 0.5) * 0.74;
        double r = (0.76 + 0.24 * ((bits >>> 24 & 255L) / 255.0)) * maxRadius;
        double a = (relX + skew * relZ) / r;
        double b = (relZ - 0.5 * skew * relX) / (r * 0.72);
        double dist = a * a + b * b;
        if (dist > 1.21) {
            return false;
        } else {
            return dist < 0.76 ? true : dist < 0.98 + 0.17 * TerrainNoise.simplex(seed + 419L, x, z, cellSize * 0.19);
        }
    }

    public static void place(ChunkAccess chunk, TerrainEngine terrain, long seed, List<BoundingBox> protectedStructures) {
        boolean freshwater = terrain.settings().regionalIdentityEnabled();
        boolean polar = terrain.settings().oceanReworkEnabled();
        if (freshwater || polar) {
            int x0 = chunk.getPos().getMinBlockX();
            int z0 = chunk.getPos().getMinBlockZ();
            MutableBlockPos pos = new MutableBlockPos();

            for (int dz = 0; dz < 16; dz++) {
                for (int dx = 0; dx < 16; dx++) {
                    int x = x0 + dx;
                    int z = z0 + dz;
                    TerrainEngine.Column c = terrain.sample(x, z);
                    boolean coldLake = freshwater && c.lake() && c.temperature() < -0.67;
                    boolean polarSea = polar && c.biome() == BiomeKind.FROZEN_OCEAN && polarOpen(c, 21);
                    if (coldLake || polarSea) {
                        int y = c.waterLevel();
                        if (y > c.height() && y > chunk.getMinY() && y + 1 < chunk.getMaxY()) {
                            BlockState base = chunk.getBlockState(pos.set(x, y, z));
                            if (chunk.getBlockState(pos.set(x, y + 1, z)).isAir()
                                && !RegionalGroundCover.protectedBy(protectedStructures, x, y, z)) {
                                RegionalIce.Kind iceKind = kind(terrain, seed, x, z, c);
                                if (iceKind != RegionalIce.Kind.NONE) {
                                    if (base.is(Blocks.WATER) && base.getFluidState().isSource()) {
                                        chunk.setBlockState(pos.set(x, y, z), Blocks.ICE.defaultBlockState());
                                    }
                                } else if (polarSea && base.is(Blocks.ICE)) {
                                    // Clear solid vanilla freeze_top_layer ice between deep open-sea floes so
                                    // actual chunks show distinct polar floes and match DH/Voxy LOD prediction.
                                    chunk.setBlockState(pos.set(x, y, z), Blocks.WATER.defaultBlockState());
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    private static long hash(long seed, int x, int z) {
        long h = seed ^ x * -7046029254386353131L ^ z * 7146057691288625177L;
        h = (h ^ h >>> 30) * -4658895280553007687L;
        h = (h ^ h >>> 27) * -7723592293110705685L;
        return h ^ h >>> 31;
    }

    public enum Kind {
        NONE,
        LAKE,
        POLAR;
    }
}
