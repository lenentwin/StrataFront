package dev.stratafront.world;

import dev.stratafront.terrain.MountainWaterfalls;
import dev.stratafront.terrain.TerrainEngine;
import dev.stratafront.terrain.TerrainNoise;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.material.Fluids;

/**
 * Sculpts self-contained high-altitude alpine lake-to-lake waterfalls during ChunkStatus.NOISE:
 * 1. An upper alpine cirque lake cradled on a mountain ridge with a watertight rock/snow rim and narrow spillway notch.
 * 2. A dramatic 100-650 block vertical animated waterfall curtain plunging down a carved U-shaped cliff amphitheater.
 * 3. A 360-degree enclosed lower plunge-pool catch lake with a mossy boulder dam rim so zero water escapes down the slope.
 */
public final class MountainWaterfallDecorator {
    private static final BlockState AIR = Blocks.AIR.defaultBlockState();
    private static final BlockState STONE = Blocks.STONE.defaultBlockState();
    private static final BlockState ANDESITE = Blocks.ANDESITE.defaultBlockState();
    private static final BlockState MOSSY_COBBLE = Blocks.MOSSY_COBBLESTONE.defaultBlockState();
    private static final BlockState GRAVEL = Blocks.GRAVEL.defaultBlockState();
    private static final BlockState SAND = Blocks.SAND.defaultBlockState();
    private static final BlockState GRASS = Blocks.GRASS_BLOCK.defaultBlockState();
    private static final BlockState MOSS = Blocks.MOSS_BLOCK.defaultBlockState();
    private static final BlockState DIRT = Blocks.DIRT.defaultBlockState();
    private static final BlockState SNOW_BLOCK = Blocks.SNOW_BLOCK.defaultBlockState();
    private static final BlockState STATIC_WATER = CaveLiquids.water();
    private static final BlockState STATIC_FALLING_WATER = Fluids.WATER.getFlowing(8, true)
        .createLegacyBlock()
        .setValue(CaveLiquids.STATIC, true);
    private static final BlockState STATIC_SPILL_WATER = Fluids.WATER.getFlowing(7, false)
        .createLegacyBlock()
        .setValue(CaveLiquids.STATIC, true);

    private MountainWaterfallDecorator() {}

    public static void place(ChunkAccess chunk, TerrainEngine terrain, ColumnBlocks[] columns,
                             long seed, int x0, int z0) {
        int gx0 = Math.floorDiv(x0 - MountainWaterfalls.REACH, MountainWaterfalls.CELL);
        int gx1 = Math.floorDiv(x0 + 15 + MountainWaterfalls.REACH, MountainWaterfalls.CELL);
        int gz0 = Math.floorDiv(z0 - MountainWaterfalls.REACH, MountainWaterfalls.CELL);
        int gz1 = Math.floorDiv(z0 + 15 + MountainWaterfalls.REACH, MountainWaterfalls.CELL);

        BlockPos.MutableBlockPos pos = null;
        for (int gz = gz0; gz <= gz1; gz++) {
            for (int gx = gx0; gx <= gx1; gx++) {
                MountainWaterfalls.Site site = MountainWaterfalls.siteAtCell(terrain, seed, gx, gz);
                if (site == null || !site.intersectsChunk(x0, z0)) continue;
                if (pos == null) pos = new BlockPos.MutableBlockPos();
                carveSiteInChunk(chunk, terrain, columns, site, seed, x0, z0, pos);
            }
        }
    }

    private static void carveSiteInChunk(ChunkAccess chunk, TerrainEngine terrain, ColumnBlocks[] columns,
                                         MountainWaterfalls.Site s, long seed, int x0, int z0,
                                         BlockPos.MutableBlockPos pos) {
        int minY = chunk.getMinY() + 4;
        int maxY = chunk.getMaxY() - 2;
        double dx = s.dirX();
        double dz = s.dirZ();
        double px = -dz;
        double pz = dx;
        long bits = s.bits();
        double lowerRimOuter = s.lowerRadius() + 4.2;
        double gorgeOuter = s.lowerRadius() + 18.0;
        double upperRimOuter = s.upperRadius() + 4.2;

        for (int lz = 0; lz < 16; lz++) {
            int wz = z0 + lz;
            for (int lx = 0; lx < 16; lx++) {
                int wx = x0 + lx;

                double warpU = TerrainNoise.simplex(bits + 41L, wx, wz, 9.5) * 1.45;
                double warpL = TerrainNoise.simplex(bits + 42L, wx, wz, 11.0) * 1.85;
                double uDist = Math.hypot(wx - s.upperX(), wz - s.upperZ()) + warpU;
                double lDist = Math.hypot(wx - s.lowerX(), wz - s.lowerZ()) + warpL;

                double relX = wx - s.lipX();
                double relZ = wz - s.lipZ();
                double along = relX * dx + relZ * dz;
                double across = relX * px + relZ * pz;

                boolean inLowerZone = lDist <= gorgeOuter && along >= -0.4;
                boolean inUpperZone = uDist <= upperRimOuter && along < 0.6;
                boolean inSpillway = Math.abs(across) <= s.fallHalfWidth() + 0.4
                    && along >= -s.upperRadius() * 0.55 && along <= 1.2;
                boolean inFallCurtain = Math.abs(across) <= s.fallHalfWidth() + 1.4
                    && along >= -0.6 && along <= 5.2;

                if (!inLowerZone && !inUpperZone && !inSpillway && !inFallCurtain) continue;

                ColumnBlocks col = columns[lz * 16 + lx];
                int natTop = col.top();
                long h = TerrainNoise.mix(bits ^ wx * 0x9e3779b97f4a7c15L ^ wz * 0xd1b54a32d192ed03L);
                boolean snowyUpper = ColumnBlocks.isSnowSurface(terrain, seed, terrain.sample(wx, wz), wx, wz);

                // --- PART A: Lower Plunge-Pool Catch Lake & Carved Cliff Amphitheater ---
                if (inLowerZone) {
                    int lwY = s.lowerWaterY();
                    if (lDist <= s.lowerRadius() && along >= 0.4) {
                        // Deep plunge pool directly catching the vertical waterfall
                        double frac = Math.max(0.0, 1.0 - lDist / s.lowerRadius());
                        int depth = 4 + (int) Math.round(frac * 6.0);
                        int bedY = Math.max(minY + 4, lwY - depth);
                        int baseY = Math.max(minY, bedY - 5);
                        for (int y = baseY; y < bedY; y++) {
                            chunk.setBlockState(pos.set(wx, y, wz), rockBlock(h, y, false));
                        }
                        chunk.setBlockState(pos.set(wx, bedY, wz), bedBlock(h));
                        for (int y = bedY + 1; y <= lwY; y++) {
                            chunk.setBlockState(pos.set(wx, y, wz), STATIC_WATER);
                        }
                        int clearTop = Math.min(maxY, Math.max(natTop + 2, s.upperWaterY() + 14));
                        for (int y = lwY + 1; y <= clearTop; y++) {
                            chunk.setBlockState(pos.set(wx, y, wz), AIR);
                        }
                    } else if (lDist <= lowerRimOuter && along >= 0.2) {
                        // 360-degree watertight mossy boulder dam cradling the lower catch lake
                        double rimN = 0.5 + 0.5 * TerrainNoise.simplex(bits + 51L, wx, wz, 6.5);
                        int damTop = lwY + 2 + (int) Math.round(rimN * 2.4);
                        int fillFrom = Math.max(minY, Math.min(natTop, lwY - 7));
                        for (int y = fillFrom; y <= damTop; y++) {
                            chunk.setBlockState(pos.set(wx, y, wz), rockBlock(h, y, y >= damTop - 1));
                        }
                        // Lush spray-fed moss/grass cap on the outer shoreline boulders
                        if (lDist >= s.lowerRadius() + 0.8 && (h & 3L) != 0L) {
                            chunk.setBlockState(pos.set(wx, damTop, wz),
                                (h & 7L) == 0L ? MOSS : (rimN > 0.55 ? MOSSY_COBBLE : GRASS));
                            if (damTop - 1 >= minY && (h & 7L) != 0L && rimN <= 0.55) {
                                chunk.setBlockState(pos.set(wx, damTop - 1, wz), DIRT);
                            }
                        }
                        // Carve sheer amphitheater recess above the rim so the waterfall opens cleanly
                        int wallStart = damTop + 1;
                        if (along > 3.5) {
                            // Front downhill vista: open gently outward
                            int clearTop = Math.min(maxY, Math.max(natTop + 2, s.upperWaterY() + 8));
                            for (int y = wallStart; y <= clearTop; y++) {
                                chunk.setBlockState(pos.set(wx, y, wz), AIR);
                            }
                        } else {
                            int wallCap = lwY + 4 + (int) Math.round((lDist - s.lowerRadius()) * 3.5);
                            if (natTop > wallCap) {
                                for (int y = wallCap + 1; y <= Math.min(maxY, natTop + 2); y++) {
                                    chunk.setBlockState(pos.set(wx, y, wz), AIR);
                                }
                            }
                        }
                    } else if (along >= 0.4) {
                        // Outer amphitheater canyon wall tapering smoothly back into the natural mountainside
                        double distPastRim = lDist - lowerRimOuter;
                        double slopeFactor = along > 4.5 ? 1.35 : 2.85;
                        int gorgeY = lwY + 4 + (int) Math.round(distPastRim * slopeFactor
                            + TerrainNoise.simplex(bits + 55L, wx, wz, 7.5) * 3.0);
                        if (natTop > gorgeY) {
                            int capY = Math.min(maxY, gorgeY);
                            for (int y = capY + 1; y <= Math.min(maxY, natTop + 2); y++) {
                                chunk.setBlockState(pos.set(wx, y, wz), AIR);
                            }
                            if (capY >= minY) {
                                chunk.setBlockState(pos.set(wx, capY, wz), rockBlock(h, capY, distPastRim < 4.5));
                            }
                        }
                    }
                }

                // --- PART B: Upper Alpine Cirque Lake & Spillway Notch ---
                if (inUpperZone && !inSpillway) {
                    int uwY = s.upperWaterY();
                    if (uDist <= s.upperRadius()) {
                        double frac = Math.max(0.0, 1.0 - uDist / s.upperRadius());
                        int depth = 3 + (int) Math.round(frac * 4.5);
                        int bedY = Math.max(minY + 4, uwY - depth);
                        int baseY = Math.max(minY, bedY - 5);
                        for (int y = baseY; y < bedY; y++) {
                            chunk.setBlockState(pos.set(wx, y, wz), rockBlock(h, y, false));
                        }
                        chunk.setBlockState(pos.set(wx, bedY, wz), bedBlock(h));
                        for (int y = bedY + 1; y <= uwY; y++) {
                            chunk.setBlockState(pos.set(wx, y, wz), STATIC_WATER);
                        }
                        int clearTop = Math.min(maxY, Math.max(natTop + 2, uwY + 14));
                        for (int y = uwY + 1; y <= clearTop; y++) {
                            chunk.setBlockState(pos.set(wx, y, wz), AIR);
                        }
                    } else {
                        // Watertight rock/snow cirque rim around the upper lake
                        double rimN = 0.5 + 0.5 * TerrainNoise.simplex(bits + 61L, wx, wz, 6.0);
                        int minRim = uwY + 2 + (int) Math.round(rimN * 2.0);
                        if (natTop < minRim) {
                            int fillFrom = Math.max(minY, Math.min(natTop, uwY - 6));
                            for (int y = fillFrom; y <= minRim; y++) {
                                chunk.setBlockState(pos.set(wx, y, wz), rockBlock(h, y, false));
                            }
                            if (snowyUpper) {
                                chunk.setBlockState(pos.set(wx, minRim, wz), SNOW_BLOCK);
                            }
                        } else if (uDist < s.upperRadius() + 2.4 && natTop > uwY + 7) {
                            int stepCap = uwY + 5 + (int) Math.round((uDist - s.upperRadius()) * 2.0);
                            for (int y = stepCap + 1; y <= Math.min(maxY, natTop + 2); y++) {
                                chunk.setBlockState(pos.set(wx, y, wz), AIR);
                            }
                        }
                    }
                }

                // --- PART C: Spillway Notch & 100-650m Vertical Waterfall Curtain ---
                if (inSpillway) {
                    int uwY = s.upperWaterY();
                    int bedY = uwY - 2;
                    int baseY = Math.max(minY, bedY - 4);
                    for (int y = baseY; y <= bedY; y++) {
                        chunk.setBlockState(pos.set(wx, y, wz), rockBlock(h, y, y == bedY));
                    }
                    chunk.setBlockState(pos.set(wx, uwY - 1, wz), STATIC_WATER);
                    chunk.setBlockState(pos.set(wx, uwY, wz), along >= -1.2 ? STATIC_SPILL_WATER : STATIC_WATER);
                    int clearTop = Math.min(maxY, Math.max(natTop + 2, uwY + 12));
                    for (int y = uwY + 1; y <= clearTop; y++) {
                        chunk.setBlockState(pos.set(wx, y, wz), AIR);
                    }
                }

                if (inFallCurtain) {
                    int uwY = s.upperWaterY();
                    int lwY = s.lowerWaterY();
                    double edgeDist = Math.abs(across);
                    if (along < 0.5 && edgeDist <= s.fallHalfWidth() + 1.2) {
                        // Solid wet mossy cliff face directly behind the falling water curtain
                        int topWall = uwY - 2;
                        int botWall = Math.max(minY, lwY - 4);
                        for (int y = botWall; y <= topWall; y++) {
                            chunk.setBlockState(pos.set(wx, y, wz), rockBlock(h, y, true));
                        }
                    } else if (along >= 0.5 && along <= 2.35 && edgeDist <= s.fallHalfWidth()) {
                        // Roaring vertical falling water column straight from upper lake into lower catch lake
                        int topY = Math.min(maxY, uwY);
                        int botY = Math.max(minY, lwY + 1);
                        for (int y = botY; y <= topY; y++) {
                            chunk.setBlockState(pos.set(wx, y, wz), STATIC_FALLING_WATER);
                        }
                        if (lwY >= minY) {
                            chunk.setBlockState(pos.set(wx, lwY, wz), STATIC_WATER);
                        }
                        int clearTop = Math.min(maxY, Math.max(natTop + 2, uwY + 8));
                        for (int y = topY + 1; y <= clearTop; y++) {
                            chunk.setBlockState(pos.set(wx, y, wz), AIR);
                        }
                    } else if (along > 2.35 && along <= 5.2 && edgeDist <= s.fallHalfWidth() + 1.2) {
                        // Clear vertical air pocket directly in front of the curtain so water falls unobstructed
                        int clearTop = Math.min(maxY, Math.max(natTop + 2, uwY + 6));
                        for (int y = lwY + 1; y <= clearTop; y++) {
                            chunk.setBlockState(pos.set(wx, y, wz), AIR);
                        }
                    }
                }
            }
        }
    }

    private static BlockState rockBlock(long h, int y, boolean mossy) {
        long mix = h ^ (y * 0x9e3779b97f4a7c15L);
        if (mossy && (mix & 3L) == 0L) return MOSSY_COBBLE;
        return (mix & 3L) == 1L ? ANDESITE : STONE;
    }

    private static BlockState bedBlock(long h) {
        return switch ((int) (h & 3L)) {
            case 0 -> GRAVEL;
            case 1 -> MOSSY_COBBLE;
            case 2 -> SAND;
            default -> ANDESITE;
        };
    }
}
