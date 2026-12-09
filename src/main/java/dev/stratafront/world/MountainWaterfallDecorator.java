package dev.stratafront.world;

import dev.stratafront.terrain.MountainWaterfalls;
import dev.stratafront.terrain.TerrainEngine;
import dev.stratafront.terrain.TerrainNoise;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.GlowLichenBlock;
import net.minecraft.world.level.block.PointedDripstoneBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.SpeleothemThickness;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.material.Fluids;

/**
 * Sculpts colossal self-contained high-altitude alpine lake-to-lake waterfalls during ChunkStatus.NOISE:
 * 1. A large upper alpine cirque lake (52..76m across) with watertight rock/snow rim and wide mossy spillway.
 * 2. A dramatic 100-650m vertical animated waterfall curtain plunging down a truly 3D-roughened,
 *    stratified, overhanging canyon amphitheater (zero vertical extrusion stripes).
 * 3. A massive 360-degree enclosed lower plunge-pool catch lake (68..96m across) with a boulder dam rim,
 *    a secret grotto behind the waterfall curtain, and a grand navigable cave passage boring straight
 *    from the lake shoreline into the mountain's deep cave network.
 */
public final class MountainWaterfallDecorator {
    private static final BlockState AIR = Blocks.AIR.defaultBlockState();
    private static final BlockState STONE = Blocks.STONE.defaultBlockState();
    private static final BlockState ANDESITE = Blocks.ANDESITE.defaultBlockState();
    private static final BlockState TUFF = Blocks.TUFF.defaultBlockState();
    private static final BlockState MOSSY_COBBLE = Blocks.MOSSY_COBBLESTONE.defaultBlockState();
    private static final BlockState COBBLESTONE = Blocks.COBBLESTONE.defaultBlockState();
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
    private static final BlockState DRIPSTONE_TIP = Blocks.POINTED_DRIPSTONE.defaultBlockState()
        .setValue(PointedDripstoneBlock.TIP_DIRECTION, Direction.DOWN)
        .setValue(PointedDripstoneBlock.THICKNESS, SpeleothemThickness.TIP);
    private static final BlockState DRIPSTONE_FRUSTUM = Blocks.POINTED_DRIPSTONE.defaultBlockState()
        .setValue(PointedDripstoneBlock.TIP_DIRECTION, Direction.DOWN)
        .setValue(PointedDripstoneBlock.THICKNESS, SpeleothemThickness.FRUSTUM);
    private static final BlockState GLOW_LICHEN_CEIL = Blocks.GLOW_LICHEN.defaultBlockState()
        .setValue(GlowLichenBlock.getFaceProperty(Direction.UP), true);
    private static final BlockState GLOW_LICHEN_FLOOR = Blocks.GLOW_LICHEN.defaultBlockState()
        .setValue(GlowLichenBlock.getFaceProperty(Direction.DOWN), true);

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
        double cdx = s.caveDirX();
        double cdz = s.caveDirZ();
        double cpx = -cdz;
        double cpz = cdx;
        long bits = s.bits();

        double lowerRimOuter = s.lowerRadius() + 5.5;
        double wallOuter = s.lowerRadius() + 28.0;
        double upperRimOuter = s.upperRadius() + 9.0;
        double phase1 = TerrainNoise.unit(TerrainNoise.mix(bits + 81L)) * Math.PI * 2.0;
        double phase2 = TerrainNoise.unit(TerrainNoise.mix(bits + 82L)) * Math.PI * 2.0;
        double cavePhase1 = TerrainNoise.unit(TerrainNoise.mix(bits + 83L)) * Math.PI * 2.0;
        double cavePhase2 = TerrainNoise.unit(TerrainNoise.mix(bits + 84L)) * Math.PI * 2.0;
        double invDrop = 1.0 / Math.max(1.0, s.drop());

        // Cave origin sits just inside the lower lake rim along (caveDirX, caveDirZ)
        double caveStartX = s.lowerX() + cdx * (s.lowerRadius() - 6.0);
        double caveStartZ = s.lowerZ() + cdz * (s.lowerRadius() - 6.0);

        for (int lz = 0; lz < 16; lz++) {
            int wz = z0 + lz;
            for (int lx = 0; lx < 16; lx++) {
                int wx = x0 + lx;

                double warpU = TerrainNoise.simplex(bits + 41L, wx, wz, 15.0) * 3.4
                    + TerrainNoise.simplex(bits + 43L, wx, wz, 6.5) * 1.3;
                double warpL = TerrainNoise.simplex(bits + 42L, wx, wz, 18.0) * 4.2
                    + TerrainNoise.simplex(bits + 44L, wx, wz, 7.5) * 1.6;
                double uDist = Math.hypot(wx - s.upperX(), wz - s.upperZ()) + warpU;
                double lDist = Math.hypot(wx - s.lowerX(), wz - s.lowerZ()) + warpL;

                double relX = wx - s.lipX();
                double relZ = wz - s.lipZ();
                double along = relX * dx + relZ * dz;
                double across = relX * px + relZ * pz;

                // Cave tunnel local coordinates
                double cRelX = wx - caveStartX;
                double cRelZ = wz - caveStartZ;
                double caveAlong = cRelX * cdx + cRelZ * cdz;
                double caveAcrossRaw = cRelX * cpx + cRelZ * cpz;
                boolean nearCave = caveAlong >= -8.0 && caveAlong <= s.caveLength() + 10.0
                    && Math.abs(caveAcrossRaw) <= s.caveRadius() + 14.0;

                boolean inLowerZone = lDist <= wallOuter && along >= -2.0;
                boolean inUpperZone = uDist <= upperRimOuter;
                boolean inSpillway = Math.abs(across) <= s.fallHalfWidth() + 0.6
                    && along >= -s.upperRadius() * 0.35 && along <= 1.8;
                boolean inFallCurtain = Math.abs(across) <= s.fallHalfWidth() + 2.2
                    && along >= -2.2 && along <= 6.5;
                boolean inBehindGrotto = Math.abs(across) <= s.fallHalfWidth() + 5.5
                    && along >= -13.5 && along <= 2.5;

                if (!inLowerZone && !inUpperZone && !inSpillway && !inFallCurtain && !inBehindGrotto && !nearCave) {
                    continue;
                }

                ColumnBlocks col = columns[lz * 16 + lx];
                int natTop = col.top();
                long h = TerrainNoise.mix(bits ^ wx * 0x9e3779b97f4a7c15L ^ wz * 0xd1b54a32d192ed03L);
                boolean snowyUpper = ColumnBlocks.isSnowSurface(terrain, seed, terrain.sample(wx, wz), wx, wz);

                // =========================================================================
                // PART A: Lower Plunge-Pool Catch Lake (3x larger) + True 3D Rough Canyon Walls
                // =========================================================================
                if (inLowerZone) {
                    int lwY = s.lowerWaterY();
                    int clearTop = Math.min(maxY, Math.max(natTop + 2, s.upperWaterY() + 16));

                    // 1. Lower lake basin & watertight 360-degree mossy boulder dam rim
                    if (lDist <= s.lowerRadius() && along >= 0.4) {
                        double frac = Math.max(0.0, 1.0 - lDist / s.lowerRadius());
                        int depth = 5 + (int) Math.round(frac * 7.5); // 5..12.5m deep basin
                        int bedY = Math.max(minY + 4, lwY - depth);
                        int baseY = Math.max(minY, bedY - 6);
                        for (int y = baseY; y < bedY; y++) {
                            chunk.setBlockState(pos.set(wx, y, wz), rockBlock(h, y, false));
                        }
                        chunk.setBlockState(pos.set(wx, bedY, wz), bedBlock(h));
                        for (int y = bedY + 1; y <= lwY; y++) {
                            chunk.setBlockState(pos.set(wx, y, wz), STATIC_WATER);
                        }
                    } else if (lDist <= lowerRimOuter && along >= 0.2) {
                        double rimN = 0.5 + 0.5 * TerrainNoise.simplex(bits + 51L, wx, wz, 8.5);
                        int damTop = lwY + 2 + (int) Math.round(rimN * 3.0);
                        int fillFrom = Math.max(minY, Math.min(natTop, lwY - 8));
                        for (int y = fillFrom; y <= damTop; y++) {
                            chunk.setBlockState(pos.set(wx, y, wz), rockBlock(h, y, y >= damTop - 2));
                        }
                        if (lDist >= s.lowerRadius() + 1.0 && (h & 3L) != 0L) {
                            chunk.setBlockState(pos.set(wx, damTop, wz),
                                (h & 7L) == 0L ? MOSS : (rimN > 0.55 ? MOSSY_COBBLE : GRASS));
                            if (damTop - 1 >= minY && (h & 7L) != 0L && rimN <= 0.55) {
                                chunk.setBlockState(pos.set(wx, damTop - 1, wz), DIRT);
                            }
                        }
                    }

                    // 2. Truly 3D rough, stratified, overhanging amphitheater sky cutout above lwY
                    boolean protectsUpperLake = uDist <= s.upperRadius() + 5.5;
                    int protectFromY = s.upperWaterY() - 18;
                    if (lDist <= s.lowerRadius() - 10.5 && along >= 4.5 && !protectsUpperLake) {
                        // Deep interior of the huge lower lake is always open to the sky (fast path)
                        for (int y = lwY + 1; y <= clearTop; y++) {
                            chunk.setBlockState(pos.set(wx, y, wz), AIR);
                        }
                    } else if (along >= 0.4) {
                        // 3D height-modulated rough cliff wall (sampled every 4 blocks in Y + per-block micro crag)
                        int startY = (lDist <= s.lowerRadius()) ? (lwY + 1) : (lwY + 5);
                        if (startY <= clearTop) {
                            double frontBias = along > s.lowerRadius() * 0.45 ? 5.5 : 0.0;

                            int sampleY0 = startY;
                            double r0 = roughWallRadius(s, bits, wx, wz, sampleY0, lwY, invDrop, phase1, phase2, frontBias);
                            int sampleY1 = sampleY0 + 4;
                            double r1 = roughWallRadius(s, bits, wx, wz, sampleY1, lwY, invDrop, phase1, phase2, frontBias);

                            boolean prevAir = false;
                            boolean prevSolid = true;
                            for (int y = startY; y <= clearTop; y++) {
                                if (protectsUpperLake && y >= protectFromY) break;
                                if (y > sampleY1) {
                                    sampleY0 = sampleY1;
                                    r0 = r1;
                                    sampleY1 = sampleY0 + 4;
                                    r1 = roughWallRadius(s, bits, wx, wz, sampleY1, lwY, invDrop, phase1, phase2, frontBias);
                                }
                                double fracY = (y - sampleY0) * 0.25;
                                double smoothR = r0 + (r1 - r0) * fracY;
                                double micro = (((TerrainNoise.mix(h ^ (y * 0x9e3779b97f4a7c15L)) & 15L) / 15.0) - 0.5) * 2.2;
                                boolean carveAir = lDist < smoothR + micro;

                                if (carveAir) {
                                    chunk.setBlockState(pos.set(wx, y, wz), AIR);
                                    // Decorate exposed horizontal rock ledges with moss / mossy cobble
                                    if (prevSolid && y - 1 >= lwY + 2 && y <= natTop) {
                                        long lh = h ^ (y * 0xbf58476d1ce4e5b9L);
                                        BlockState ledge = (lh & 3L) == 0L ? MOSS
                                            : ((lh & 3L) == 1L ? MOSSY_COBBLE : ((lh & 7L) == 2L ? TUFF : ANDESITE));
                                        chunk.setBlockState(pos.set(wx, y - 1, wz), ledge);
                                    }
                                    prevAir = true;
                                    prevSolid = false;
                                } else {
                                    // Natural overhang lip: occasionally hang a stalactite under carved rock shelves
                                    if (prevAir && y <= natTop) {
                                        long oh = h ^ (y * 0x94d049bb133111ebL);
                                        if ((oh & 7L) == 0L && y - 1 > lwY + 3) {
                                            chunk.setBlockState(pos.set(wx, y - 1, wz), DRIPSTONE_TIP);
                                        }
                                    }
                                    // Rough rock skin on freshly exposed cliff faces (avoid sterile terracotta stripes)
                                    if (y <= natTop && lDist < smoothR + 3.2) {
                                        BlockState cur = chunk.getBlockState(pos.set(wx, y, wz));
                                        if (!cur.isAir() && cur.getBlock() != Blocks.WATER) {
                                            long sh = h ^ (y * 0xd1b54a32d192ed03L);
                                            if ((sh & 7L) == 0L) {
                                                chunk.setBlockState(pos.set(wx, y, wz), rockBlock(h, y, y < lwY + 28));
                                            }
                                        }
                                    }
                                    prevAir = false;
                                    prevSolid = true;
                                }
                            }
                        }
                    }
                }

                // =========================================================================
                // PART B: Upper Alpine Cirque Lake (3x larger, terraced natural shore)
                // =========================================================================
                if (inUpperZone && !inSpillway) {
                    int uwY = s.upperWaterY();
                    if (uDist <= s.upperRadius()) {
                        double frac = Math.max(0.0, 1.0 - uDist / s.upperRadius());
                        int depth = 4 + (int) Math.round(frac * 6.5);
                        int bedY = Math.max(minY + 4, uwY - depth);
                        int baseY = Math.max(minY, bedY - 6);
                        for (int y = baseY; y < bedY; y++) {
                            chunk.setBlockState(pos.set(wx, y, wz), rockBlock(h, y, false));
                        }
                        chunk.setBlockState(pos.set(wx, bedY, wz), bedBlock(h));
                        for (int y = bedY + 1; y <= uwY; y++) {
                            chunk.setBlockState(pos.set(wx, y, wz), STATIC_WATER);
                        }
                        int clearTop = Math.min(maxY, Math.max(natTop + 2, uwY + 20));
                        for (int y = uwY + 1; y <= clearTop; y++) {
                            chunk.setBlockState(pos.set(wx, y, wz), AIR);
                        }
                    } else {
                        double rimN = 0.5 + 0.5 * TerrainNoise.simplex(bits + 61L, wx, wz, 8.0);
                        double pastShore = uDist - s.upperRadius();
                        int minRim = uwY + 2 + (int) Math.round(rimN * 2.5);
                        if (natTop < minRim && pastShore <= 5.5) {
                            int fillFrom = Math.max(minY, Math.min(natTop, uwY - 7));
                            for (int y = fillFrom; y <= minRim; y++) {
                                chunk.setBlockState(pos.set(wx, y, wz), rockBlock(h, y, false));
                            }
                            if (snowyUpper) {
                                chunk.setBlockState(pos.set(wx, minRim, wz), SNOW_BLOCK);
                            }
                        } else if (natTop > uwY + 5) {
                            int stepCap = uwY + 3 + (int) Math.round(pastShore * 1.45 + rimN * 3.0);
                            if (natTop > stepCap) {
                                for (int y = stepCap + 1; y <= Math.min(maxY, natTop + 2); y++) {
                                    chunk.setBlockState(pos.set(wx, y, wz), AIR);
                                }
                                if (stepCap >= minY) {
                                    chunk.setBlockState(pos.set(wx, stepCap, wz),
                                        snowyUpper ? SNOW_BLOCK : rockBlock(h, stepCap, pastShore < 3.0));
                                }
                            }
                        }
                    }
                }

                // =========================================================================
                // PART C: Wide Spillway Notch & 100-650m Vertical Waterfall Curtain
                // =========================================================================
                if (inSpillway) {
                    int uwY = s.upperWaterY();
                    int bedY = uwY - 2;
                    int baseY = Math.max(minY, bedY - 5);
                    for (int y = baseY; y <= bedY; y++) {
                        chunk.setBlockState(pos.set(wx, y, wz), rockBlock(h, y, y == bedY));
                    }
                    chunk.setBlockState(pos.set(wx, uwY - 1, wz), STATIC_WATER);
                    chunk.setBlockState(pos.set(wx, uwY, wz), along >= -1.5 ? STATIC_SPILL_WATER : STATIC_WATER);
                    int clearTop = Math.min(maxY, Math.max(natTop + 2, uwY + 14));
                    for (int y = uwY + 1; y <= clearTop; y++) {
                        chunk.setBlockState(pos.set(wx, y, wz), AIR);
                    }
                }

                if (inFallCurtain) {
                    int uwY = s.upperWaterY();
                    int lwY = s.lowerWaterY();
                    double edgeDist = Math.abs(across);
                    double curtainNoise = TerrainNoise.simplex(bits + 91L, wx, wz, 5.5) * 0.55;
                    if (along < 0.6 && edgeDist <= s.fallHalfWidth() + 1.8) {
                        // Rough wet mossy cliff face behind the waterfall curtain (leaving behind-curtain grotto open below!)
                        int topWall = uwY - 2;
                        int botWall = Math.max(minY, lwY + 10);
                        for (int y = botWall; y <= topWall; y++) {
                            double bump = TerrainNoise.simplex(bits + 92L, wx + y * 0.25, wz - y * 0.25, 9.0);
                            if (along < 0.2 + bump * 0.55) {
                                chunk.setBlockState(pos.set(wx, y, wz), rockBlock(h, y, true));
                            }
                        }
                    } else if (along >= 0.6 && along <= 2.85 + curtainNoise && edgeDist <= s.fallHalfWidth() + curtainNoise) {
                        int topY = Math.min(maxY, uwY);
                        int botY = Math.max(minY, lwY + 1);
                        for (int y = botY; y <= topY; y++) {
                            chunk.setBlockState(pos.set(wx, y, wz), STATIC_FALLING_WATER);
                        }
                        if (lwY >= minY) {
                            chunk.setBlockState(pos.set(wx, lwY, wz), STATIC_WATER);
                        }
                        int clearTop = Math.min(maxY, Math.max(natTop + 2, uwY + 10));
                        for (int y = topY + 1; y <= clearTop; y++) {
                            chunk.setBlockState(pos.set(wx, y, wz), AIR);
                        }
                    } else if (along > 2.85 && along <= 6.2 && edgeDist <= s.fallHalfWidth() + 1.8) {
                        int clearTop = Math.min(maxY, Math.max(natTop + 2, uwY + 8));
                        for (int y = lwY + 1; y <= clearTop; y++) {
                            chunk.setBlockState(pos.set(wx, y, wz), AIR);
                        }
                    }
                }

                // =========================================================================
                // PART D: Secret Wet Grotto Behind the Waterfall Curtain
                // =========================================================================
                if (inBehindGrotto) {
                    int lwY = s.lowerWaterY();
                    double gCenterAlong = -5.5;
                    double gHalfAlong = 7.2;
                    double gHalfAcross = s.fallHalfWidth() + 4.2;
                    double gNorm = Math.hypot((along - gCenterAlong) / gHalfAlong, across / gHalfAcross)
                        + TerrainNoise.simplex(bits + 101L, wx, wz, 6.0) * 0.16;
                    if (gNorm < 1.0 && along < 0.6) {
                        double arch = Math.sqrt(Math.max(0.0, 1.0 - gNorm * gNorm));
                        int roofY = lwY + 2 + (int) Math.round(arch * 8.5);
                        int floorY = along > -3.5 ? (lwY - 2) : (lwY + (gNorm > 0.65 ? 1 : 0));
                        floorY = Math.max(minY + 2, floorY);
                        roofY = Math.min(maxY - 2, roofY);
                        for (int y = floorY - 2; y <= floorY; y++) {
                            chunk.setBlockState(pos.set(wx, y, wz), (y == floorY && (h & 3L) == 0L) ? MOSS : rockBlock(h, y, true));
                        }
                        for (int y = floorY + 1; y <= roofY; y++) {
                            chunk.setBlockState(pos.set(wx, y, wz), y <= lwY ? STATIC_WATER : AIR);
                        }
                        if (roofY > lwY + 3) {
                            if ((h & 15L) == 0L) {
                                chunk.setBlockState(pos.set(wx, roofY, wz), DRIPSTONE_TIP);
                            } else if ((h & 15L) == 5L) {
                                chunk.setBlockState(pos.set(wx, roofY, wz), GLOW_LICHEN_CEIL);
                            }
                        }
                    }
                }

                // =========================================================================
                // PART E: Grand Navigable Cave Passage Opening Directly Off the Lower Lake
                // =========================================================================
                if (nearCave && caveAlong >= -5.0 && caveAlong <= s.caveLength() + 4.0) {
                    carveLakeCaveTunnel(chunk, s, wx, wz, caveAlong, caveAcrossRaw,
                        cavePhase1, cavePhase2, bits, h, minY, maxY, pos);
                }
            }
        }
    }

    private static double roughWallRadius(MountainWaterfalls.Site s, long bits,
                                          int wx, int wz, int y, int lwY, double invDrop,
                                          double phase1, double phase2, double frontBias) {
        double t = Math.max(0.0, Math.min(1.0, (y - lwY) * invDrop));
        // Natural bell-funnel canyon profile: wider near sky, subtly undercut in the misty middle
        double flare = 11.5 * t * t + 3.4 * Math.sin(t * Math.PI) + frontBias * (0.35 + 0.65 * t);
        // Horizontal rock strata bedding planes & ledges
        double strata = 2.8 * Math.sin(y * 0.13 + phase1) + 1.5 * Math.sin(y * 0.34 + phase2);
        // 3D height-shifted simplex billows so cliffs are genuinely craggy with zero vertical ruler stripes
        double billow = TerrainNoise.simplex(bits + 71L, wx + y * 0.42, wz - y * 0.36, 17.0) * 5.6
            + TerrainNoise.simplex(bits + 72L, wx - y * 0.72, wz + y * 0.62, 7.2) * 2.7;
        return s.lowerRadius() + flare + strata + billow;
    }

    private static void carveLakeCaveTunnel(ChunkAccess chunk, MountainWaterfalls.Site s,
                                            int wx, int wz, double caveAlong, double caveAcrossRaw,
                                            double p1, double p2, long bits, long h,
                                            int minY, int maxY, BlockPos.MutableBlockPos pos) {
        // Sinuous horizontal meander so the tunnel feels sculpted by subterranean water
        double meander = Math.sin(caveAlong * 0.085 + p1) * 5.5 + Math.cos(caveAlong * 0.19 + p2) * 2.2;
        double across = caveAcrossRaw - meander;

        double progress = Math.max(0.0, Math.min(1.0, caveAlong / Math.max(1.0, s.caveLength())));
        // Wide grand portal at the lake shoreline, tapering organically as it bores deeper into caves
        double rx = s.caveRadius() * (1.32 - 0.34 * progress)
            + TerrainNoise.simplex(bits + 111L, wx, wz, 9.0) * 1.9;
        double ry = s.caveRadius() * (1.18 - 0.24 * progress)
            + TerrainNoise.simplex(bits + 112L, wx, wz, 10.5) * 1.6;

        double absAcross = Math.abs(across);
        if (absAcross >= rx) return;

        double lwY = s.lowerWaterY();
        // Flat flooded entrance for the first ~14 blocks so players can swim/boat straight in, then descending into deep caves
        double descent = Math.max(0.0, caveAlong - 12.0) * s.caveSlope();
        double verticalWave = Math.sin(caveAlong * 0.11 + p2) * 1.6;
        double centerY = lwY + 2.2 - descent + verticalWave;

        double xNorm = absAcross / Math.max(1.0, rx);
        double arch = Math.sqrt(Math.max(0.0, 1.0 - xNorm * xNorm));
        // Flatten floor slightly while keeping a tall cathedral arch ceiling
        double roughCeil = TerrainNoise.simplex(bits + 113L, wx + centerY * 0.3, wz - centerY * 0.3, 6.5) * 1.8;
        double roughFloor = TerrainNoise.simplex(bits + 114L, wx - centerY * 0.2, wz + centerY * 0.2, 7.5) * 1.1;

        int floorY = Math.max(minY + 2, (int) Math.round(centerY - ry * 0.48 * arch + roughFloor));
        int ceilY = Math.min(maxY - 2, (int) Math.round(centerY + ry * 1.05 * arch + roughCeil));
        if (ceilY <= floorY + 1) return;

        // Smooth end taper at the far end of the tunnel (so if it doesn't hit a karst chamber, it ends as a natural rounded cavern)
        if (caveAlong > s.caveLength() - 6.0) {
            double endFrac = Math.max(0.0, (s.caveLength() + 2.0 - caveAlong) / 8.0);
            int mid = (floorY + ceilY) / 2;
            floorY = (int) Math.round(mid - (mid - floorY) * endFrac);
            ceilY = (int) Math.round(mid + (ceilY - mid) * endFrac);
            if (ceilY <= floorY + 1) return;
        }

        // Flood only the first 16 blocks at lake level so water stays cleanly inside the grotto entrance
        boolean floodedMouth = caveAlong <= 16.0;
        for (int y = floorY; y <= ceilY; y++) {
            if (floodedMouth && y <= (int) lwY) {
                chunk.setBlockState(pos.set(wx, y, wz), STATIC_WATER);
            } else {
                chunk.setBlockState(pos.set(wx, y, wz), AIR);
            }
        }

        // Only replace solid ground right underneath with wet mossy cave floor (never seal over an existing deeper cave!)
        BlockState below = chunk.getBlockState(pos.set(wx, floorY - 1, wz));
        if (!below.isAir() && below.getBlock() != Blocks.WATER && below.getBlock() != Blocks.LAVA) {
            long fh = h ^ (floorY * 0x9e3779b97f4a7c15L);
            BlockState floorMat = floodedMouth
                ? bedBlock(fh)
                : ((fh & 3L) == 0L ? MOSS : ((fh & 3L) == 1L ? MOSSY_COBBLE : rockBlock(h, floorY - 1, true)));
            chunk.setBlockState(pos.set(wx, floorY - 1, wz), floorMat);
            if (!floodedMouth && (fh & 15L) == 2L && floorY < ceilY) {
                chunk.setBlockState(pos.set(wx, floorY, wz), GLOW_LICHEN_FLOOR);
            }
        }

        // Atmospheric ceiling dripstone & glow lichen inviting exploration
        BlockState above = chunk.getBlockState(pos.set(wx, ceilY + 1, wz));
        if (!above.isAir() && above.getBlock() != Blocks.WATER && ceilY - floorY >= 5) {
            long ch = h ^ (ceilY * 0xbf58476d1ce4e5b9L);
            if ((ch & 15L) == 0L) {
                chunk.setBlockState(pos.set(wx, ceilY, wz), DRIPSTONE_FRUSTUM);
                if (ceilY - 1 > floorY + 2) {
                    chunk.setBlockState(pos.set(wx, ceilY - 1, wz), DRIPSTONE_TIP);
                }
            } else if ((ch & 15L) == 4L) {
                chunk.setBlockState(pos.set(wx, ceilY, wz), DRIPSTONE_TIP);
            } else if ((ch & 15L) == 9L) {
                chunk.setBlockState(pos.set(wx, ceilY, wz), GLOW_LICHEN_CEIL);
            }
        }
    }

    private static BlockState rockBlock(long h, int y, boolean mossy) {
        long mix = h ^ (y * 0x9e3779b97f4a7c15L);
        if (mossy && (mix & 3L) == 0L) return MOSSY_COBBLE;
        return switch ((int) (mix & 3L)) {
            case 1 -> ANDESITE;
            case 2 -> (mix & 8L) == 0L ? COBBLESTONE : TUFF;
            default -> STONE;
        };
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
