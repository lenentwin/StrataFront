package dev.stratafront.world;

import dev.stratafront.terrain.TectonicCaveGenerator;
import dev.stratafront.terrain.TerrainEngine;
import dev.stratafront.terrain.TerrainNoise;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;

/**
 * Post-terrain 3D cave architecture refinement pass:
 * 1. Prunes isolated floating pillar voxels / tiny detached crumbs (3x3x3 + orthogonal connectivity).
 * 2. Wraps perched cave lakes & lava rivers sitting over air in sculpted, environment-matched stone bowls,
 *    and anchors them organically to nearby cavern walls (buttress arches) OR, in open caverns,
 *    supports them via 1-4 sculpted bottom columns or a suspended ceiling cradle ("hanging cradle").
 */
final class CaveArchitecturePass {
    private static final BlockState AIR = Blocks.AIR.defaultBlockState();
    private static final int SUPPORT_CELL = 20;
    private static final int ANCHOR_REACH = 32;
    // Covers ANCHOR_REACH (32) + anchor probe (5) + wall buttress search (28) + 1 block safety margin.
    private static final int SUPPORT_SLICE_MARGIN = 66;
    private static final int[][] COMPASS_8 = {
        {1, 0}, {-1, 0}, {0, 1}, {0, -1},
        {1, 1}, {1, -1}, {-1, 1}, {-1, -1}
    };
    private static final int[][] ORTHO_6 = {
        {1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}
    };

    private CaveArchitecturePass() {}

    static void apply(ChunkAccess chunk, TerrainEngine terrain, ColumnBlocks[] columns,
                      TectonicCaveGenerator.ChunkCaves chunkCaves, long seed, int x0, int z0) {
        pruneFloatingPillarBlocks(chunk, terrain, columns, chunkCaves, x0, z0);
        buildSuspendedFluidBasins(chunk, terrain, columns, seed, x0, z0);
        buildCaveRiverSupportColumns(chunk, terrain, columns, seed, x0, z0);
    }

    // -------------------------------------------------------------------------
    // 1. Floating Pillar Voxel & Detached Crumb Pruning (3x3x3 + 6-neighbor)
    // -------------------------------------------------------------------------

    private static void pruneFloatingPillarBlocks(ChunkAccess chunk, TerrainEngine terrain, ColumnBlocks[] columns,
                                                  TectonicCaveGenerator.ChunkCaves chunkCaves, int x0, int z0) {
        boolean anyPillar = false;
        for (int i = 0; i < 256; i++) {
            TectonicCaveGenerator.Column tec = columns[i].tectonic();
            if (tec == null) continue;
            if (tec.pillar()) {
                anyPillar = true;
                break;
            }
            for (var f : tec.faults()) {
                if (f.pillar()) {
                    anyPillar = true;
                    break;
                }
            }
            if (anyPillar) break;
        }
        if (!anyPillar) return;

        int minY = chunk.getMinY();
        int maxY = chunk.getMaxY();
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();

        // Cache 1-block border cave columns lazily only if queried
        TectonicCaveGenerator.Column[] borderNorth = new TectonicCaveGenerator.Column[18];
        TectonicCaveGenerator.Column[] borderSouth = new TectonicCaveGenerator.Column[18];
        TectonicCaveGenerator.Column[] borderWest = new TectonicCaveGenerator.Column[18];
        TectonicCaveGenerator.Column[] borderEast = new TectonicCaveGenerator.Column[18];

        // 3 iterative sweeps remove isolated single voxels, diagonal-only crumbs, and 1-neighbor tips
        for (int pass = 0; pass < 3; pass++) {
            boolean changed = false;
            for (int lz = 0; lz < 16; lz++) {
                for (int lx = 0; lx < 16; lx++) {
                    ColumnBlocks cb = columns[lz * 16 + lx];
                    TectonicCaveGenerator.Column tec = cb.tectonic();
                    if (tec == null) continue;
                    if (tec.pillar() && tec.chamber() != null) {
                        if (pruneIntervalColumn(chunk, terrain, chunkCaves, x0, z0, lx, lz,
                            tec.chamber().bottom(), tec.chamber().top(), tec, minY, maxY,
                            borderNorth, borderSouth, borderWest, borderEast, pos)) {
                            changed = true;
                        }
                    }
                    for (var fault : tec.faults()) {
                        if (!fault.pillar()) continue;
                        if (pruneIntervalColumn(chunk, terrain, chunkCaves, x0, z0, lx, lz,
                            fault.bottom(), fault.top(), tec, minY, maxY,
                            borderNorth, borderSouth, borderWest, borderEast, pos)) {
                            changed = true;
                        }
                    }
                }
            }
            if (!changed) break;
        }

        // Tiny detached floating island sweep (removes isolated 2-8 block floating crumbs near broken columns)
        for (int lz = 1; lz < 15; lz++) {
            for (int lx = 1; lx < 15; lx++) {
                ColumnBlocks cb = columns[lz * 16 + lx];
                TectonicCaveGenerator.Column tec = cb.tectonic();
                if (tec == null) continue;
                if (tec.pillar() && tec.chamber() != null) {
                    removeDetachedCrumbs(chunk, x0, z0, lx, lz, tec.chamber().bottom(), tec.chamber().top(), tec, minY, maxY, pos);
                }
                for (var fault : tec.faults()) {
                    if (!fault.pillar()) continue;
                    removeDetachedCrumbs(chunk, x0, z0, lx, lz, fault.bottom(), fault.top(), tec, minY, maxY, pos);
                }
            }
        }
    }

    private static boolean pruneIntervalColumn(ChunkAccess chunk, TerrainEngine terrain,
                                               TectonicCaveGenerator.ChunkCaves chunkCaves,
                                               int x0, int z0, int lx, int lz, int bot, int top,
                                               TectonicCaveGenerator.Column tec, int minY, int maxY,
                                               TectonicCaveGenerator.Column[] bN, TectonicCaveGenerator.Column[] bS,
                                               TectonicCaveGenerator.Column[] bW, TectonicCaveGenerator.Column[] bE,
                                               BlockPos.MutableBlockPos pos) {
        int yStart = Math.max(minY + 1, bot);
        int yEnd = Math.min(maxY - 1, top);
        boolean changed = false;
        for (int y = yStart; y <= yEnd; y++) {
            int kind = tec.at(y);
            if (!isPillarCellKind(kind)) continue;
            BlockState state = chunk.getBlockState(pos.set(x0 + lx, y, z0 + lz));
            if (state.isAir() || !state.getFluidState().isEmpty()) continue;

            int ortho = 0;
            int vert = 0;
            int box3 = 0;
            for (int dy = -1; dy <= 1; dy++) {
                int ny = y + dy;
                for (int dz = -1; dz <= 1; dz++) {
                    int nlz = lz + dz;
                    for (int dx = -1; dx <= 1; dx++) {
                        if (dx == 0 && dy == 0 && dz == 0) continue;
                        int nlx = lx + dx;
                        if (isSolidNeighbor(chunk, terrain, chunkCaves, x0, z0, nlx, ny, nlz, minY, maxY, bN, bS, bW, bE, pos)) {
                            box3++;
                            int manhattan = Math.abs(dx) + Math.abs(dy) + Math.abs(dz);
                            if (manhattan == 1) {
                                ortho++;
                                if (dy != 0) vert++;
                            }
                        }
                    }
                }
            }
            if (ortho == 0 || box3 < 2 || (vert == 0 && ortho < 2)) {
                chunk.setBlockState(pos.set(x0 + lx, y, z0 + lz), AIR);
                changed = true;
            }
        }
        return changed;
    }

    private static void removeDetachedCrumbs(ChunkAccess chunk, int x0, int z0, int lx, int lz,
                                             int bot, int top, TectonicCaveGenerator.Column tec,
                                             int minY, int maxY, BlockPos.MutableBlockPos pos) {
        int yStart = Math.max(minY + 2, bot + 2);
        int yEnd = Math.min(maxY - 2, top - 2);
        if (yEnd < yStart) return;
        int[] qx = new int[12];
        int[] qy = new int[12];
        int[] qz = new int[12];

        for (int y = yStart; y <= yEnd; y++) {
            if (!isPillarCellKind(tec.at(y))) continue;
            BlockState startState = chunk.getBlockState(pos.set(x0 + lx, y, z0 + lz));
            if (startState.isAir() || !startState.getFluidState().isEmpty()) continue;

            // Bounded 6-connected flood: if this solid component has < 9 blocks and never touches chunk border,
            // floor, ceiling, or cavern walls, it is a detached mid-air crumb -> prune all blocks in it.
            int head = 0;
            int tail = 0;
            qx[tail] = lx;
            qy[tail] = y;
            qz[tail] = lz;
            tail++;
            boolean anchored = false;

            while (head < tail && !anchored) {
                int cx = qx[head], cy = qy[head], cz = qz[head];
                head++;
                if (cx <= 0 || cx >= 15 || cz <= 0 || cz >= 15 || cy <= bot + 1 || cy >= top - 1) {
                    anchored = true;
                    break;
                }
                for (int[] d : ORTHO_6) {
                    int nx = cx + d[0], ny = cy + d[1], nz = cz + d[2];
                    if (nx < 0 || nx > 15 || nz < 0 || nz > 15 || ny < minY || ny > maxY) {
                        anchored = true;
                        break;
                    }
                    BlockState ns = chunk.getBlockState(pos.set(x0 + nx, ny, z0 + nz));
                    if (ns.isAir() || !ns.getFluidState().isEmpty()) continue;
                    boolean seen = false;
                    for (int k = 0; k < tail; k++) {
                        if (qx[k] == nx && qy[k] == ny && qz[k] == nz) {
                            seen = true;
                            break;
                        }
                    }
                    if (seen) continue;
                    if (tail >= 9) {
                        anchored = true;
                        break;
                    }
                    qx[tail] = nx;
                    qy[tail] = ny;
                    qz[tail] = nz;
                    tail++;
                }
            }
            if (!anchored) {
                for (int k = 0; k < tail; k++) {
                    chunk.setBlockState(pos.set(x0 + qx[k], qy[k], z0 + qz[k]), AIR);
                }
            }
        }
    }

    private static boolean isSolidNeighbor(ChunkAccess chunk, TerrainEngine terrain,
                                           TectonicCaveGenerator.ChunkCaves chunkCaves,
                                           int x0, int z0, int lx, int y, int lz, int minY, int maxY,
                                           TectonicCaveGenerator.Column[] bN, TectonicCaveGenerator.Column[] bS,
                                           TectonicCaveGenerator.Column[] bW, TectonicCaveGenerator.Column[] bE,
                                           BlockPos.MutableBlockPos pos) {
        if (y < minY || y > maxY) return true;
        if (lx >= 0 && lx < 16 && lz >= 0 && lz < 16) {
            BlockState s = chunk.getBlockState(pos.set(x0 + lx, y, z0 + lz));
            return !s.isAir() && s.getFluidState().isEmpty();
        }
        TectonicCaveGenerator.Column borderCol = null;
        if (lz == -1 && lx >= -1 && lx <= 16) {
            int idx = lx + 1;
            if (bN[idx] == null) bN[idx] = sampleCaveColumn(terrain, chunkCaves, x0 + lx, z0 - 1);
            borderCol = bN[idx];
        } else if (lz == 16 && lx >= -1 && lx <= 16) {
            int idx = lx + 1;
            if (bS[idx] == null) bS[idx] = sampleCaveColumn(terrain, chunkCaves, x0 + lx, z0 + 16);
            borderCol = bS[idx];
        } else if (lx == -1 && lz >= -1 && lz <= 16) {
            int idx = lz + 1;
            if (bW[idx] == null) bW[idx] = sampleCaveColumn(terrain, chunkCaves, x0 - 1, z0 + lz);
            borderCol = bW[idx];
        } else if (lx == 16 && lz >= -1 && lz <= 16) {
            int idx = lz + 1;
            if (bE[idx] == null) bE[idx] = sampleCaveColumn(terrain, chunkCaves, x0 + 16, z0 + lz);
            borderCol = bE[idx];
        }
        if (borderCol == null) borderCol = sampleCaveColumn(terrain, chunkCaves, x0 + lx, z0 + lz);
        int cell = borderCol.at(y);
        return cell != TectonicCaveGenerator.AIR
            && cell != TectonicCaveGenerator.WATER
            && cell != TectonicCaveGenerator.LAVA;
    }

    private static TectonicCaveGenerator.Column sampleCaveColumn(TerrainEngine terrain,
                                                                 TectonicCaveGenerator.ChunkCaves chunkCaves,
                                                                 int wx, int wz) {
        return terrain.caves().sample(wx, wz, terrain.sample(wx, wz), chunkCaves);
    }

    private static boolean isPillarCellKind(int cellKind) {
        return cellKind == TectonicCaveGenerator.PILLAR
            || cellKind == TectonicCaveGenerator.GLACIAL_PILLAR
            || cellKind == TectonicCaveGenerator.SPELEOTHEM;
    }

    // -------------------------------------------------------------------------
    // 2. Suspended Cave Basins ("Каменная чаша" + Buttresses / Columns / Cradle)
    // -------------------------------------------------------------------------

    private static void buildSuspendedFluidBasins(ChunkAccess chunk, TerrainEngine terrain,
                                                  ColumnBlocks[] columns, long seed, int x0, int z0) {
        boolean hasFluidInChunk = false;
        boolean hasTallVoidInChunk = false;
        for (int i = 0; i < 256; i++) {
            TectonicCaveGenerator.Column tec = columns[i].tectonic();
            if (tec == null) continue;
            if (tec.chamber() != null && tec.chamber().top() - tec.chamber().bottom() >= 10) {
                hasTallVoidInChunk = true;
            }
            for (var f : tec.faults()) {
                if (f.water() != TerrainEngine.NO_WATER || f.lava() != TerrainEngine.NO_WATER) {
                    hasFluidInChunk = true;
                }
                if (f.top() - f.bottom() >= 10) {
                    hasTallVoidInChunk = true;
                }
            }
            if (hasFluidInChunk && hasTallVoidInChunk) break;
        }
        if (!hasFluidInChunk && !hasTallVoidInChunk) return;

        int minY = chunk.getMinY();
        int maxY = chunk.getMaxY();
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();

        // 2A. Seal exposed lateral fluid edges only when fluid is inside or directly bordering this chunk
        boolean fluidNearEdge = hasFluidInChunk;
        if (!fluidNearEdge && hasTallVoidInChunk) {
            TectonicCaveGenerator.ChunkCaves edgeProbe = terrain.caves().prepareChunk(x0 - 2, z0 - 2, x0 + 17, z0 + 17);
            int[] outerRing = {-2, 2, 6, 10, 14, 17};
            int[] innerRing = {-1, 4, 8, 12, 16};
            outerProbe:
            for (int pass = 0; pass < 2; pass++) {
                int[] steps = pass == 0 ? outerRing : innerRing;
                int lo = pass == 0 ? -2 : -1;
                int hi = pass == 0 ? 17 : 16;
                for (int s : steps) {
                    int[][] ringPts = {{x0 + s, z0 + lo}, {x0 + s, z0 + hi}, {x0 + lo, z0 + s}, {x0 + hi, z0 + s}};
                    for (int[] pt : ringPts) {
                        TerrainEngine.Column sc = terrain.sample(pt[0], pt[1]);
                        if (sc.underground().present()) {
                            fluidNearEdge = true;
                            break outerProbe;
                        }
                        for (var f : terrain.caves().sample(pt[0], pt[1], sc, edgeProbe).faults()) {
                            if (f.water() != TerrainEngine.NO_WATER || f.lava() != TerrainEngine.NO_WATER) {
                                fluidNearEdge = true;
                                break outerProbe;
                            }
                        }
                    }
                }
            }
        }
        if (fluidNearEdge) {
            sealExposedFluidRims(chunk, terrain, columns, seed, x0, z0, minY, maxY, pos);
        }

        // 2B. Skip distant anchor slice allocation on completely dry non-fluid chunks with shallow voids
        if (!fluidNearEdge && !hasTallVoidInChunk) return;

        // 2B. Deterministic world-space basin anchors -> wall buttresses OR bottom columns OR hanging ceiling cradle
        int gxMin = Math.floorDiv(x0 - ANCHOR_REACH, SUPPORT_CELL);
        int gxMax = Math.floorDiv(x0 + 15 + ANCHOR_REACH, SUPPORT_CELL);
        int gzMin = Math.floorDiv(z0 - ANCHOR_REACH, SUPPORT_CELL);
        int gzMax = Math.floorDiv(z0 + 15 + ANCHOR_REACH, SUPPORT_CELL);

        int sliceMinX = x0 - SUPPORT_SLICE_MARGIN;
        int sliceMinZ = z0 - SUPPORT_SLICE_MARGIN;
        int sliceMaxX = x0 + 15 + SUPPORT_SLICE_MARGIN;
        int sliceMaxZ = z0 + 15 + SUPPORT_SLICE_MARGIN;
        TectonicCaveGenerator.ChunkCaves supportSlice = null;
        for (int gz = gzMin; gz <= gzMax; gz++) {
            for (int gx = gxMin; gx <= gxMax; gx++) {
                long cellBits = TerrainNoise.hash(seed ^ 0x5b4a71c3L, gx, gz);
                int cx = gx * SUPPORT_CELL + 4 + (int) (TerrainNoise.unit(cellBits) * (SUPPORT_CELL - 8));
                int cz = gz * SUPPORT_CELL + 4 + (int) (TerrainNoise.unit(TerrainNoise.mix(cellBits + 1)) * (SUPPORT_CELL - 8));
                if (cx + ANCHOR_REACH < x0 || cx - ANCHOR_REACH > x0 + 15
                    || cz + ANCHOR_REACH < z0 || cz - ANCHOR_REACH > z0 + 15) {
                    continue;
                }

                if (supportSlice == null) {
                    supportSlice = terrain.caves().prepareChunk(sliceMinX, sliceMinZ, sliceMaxX, sliceMaxZ);
                }
                FluidAnchor anchor = findSuspendedFluidAnchor(
                    terrain, supportSlice, sliceMinX, sliceMinZ, sliceMaxX, sliceMaxZ, cx, cz, seed);
                if (anchor == null) continue;

                placeBasinSupportsInChunk(
                    chunk, terrain, supportSlice, sliceMinX, sliceMinZ, sliceMaxX, sliceMaxZ,
                    anchor, cellBits, seed, x0, z0, minY, maxY, pos);
            }
        }
    }

    /**
     * Checks a 20x20 padded neighborhood around the chunk: whenever a perched cave water/lava interval
     * borders cave air laterally (1-2 blocks away) or overhangs cave air below, sculpts a rounded,
     * environment-matched rocky bowl rim & belly so fluid never hangs mid-air or spills as a vertical curtain.
     */
    private static void sealExposedFluidRims(ChunkAccess chunk, TerrainEngine terrain, ColumnBlocks[] columns,
                                             long seed, int x0, int z0, int minY, int maxY, BlockPos.MutableBlockPos pos) {
        final int pad = 3;
        final int size = 16 + pad * 2; // 22x22
        TectonicCaveGenerator.ChunkCaves rimSlice = terrain.caves().prepareChunk(
            x0 - pad, z0 - pad, x0 + 15 + pad, z0 + 15 + pad);

        TectonicCaveGenerator.Column[] grid = new TectonicCaveGenerator.Column[size * size];
        TerrainEngine.Column[] surfGrid = new TerrainEngine.Column[size * size];
        boolean anyFluidNear = false;
        for (int dz = 0; dz < size; dz++) {
            int wz = z0 - pad + dz;
            for (int dx = 0; dx < size; dx++) {
                int wx = x0 - pad + dx;
                int idx = dz * size + dx;
                if (dx >= pad && dx < pad + 16 && dz >= pad && dz < pad + 16) {
                    ColumnBlocks cb = columns[(dz - pad) * 16 + (dx - pad)];
                    grid[idx] = cb.tectonic() != null ? cb.tectonic() : TectonicCaveGenerator.EMPTY_COLUMN;
                    surfGrid[idx] = cb.terrainColumn();
                } else {
                    TerrainEngine.Column sc = terrain.sample(wx, wz);
                    surfGrid[idx] = sc;
                    grid[idx] = terrain.settings().isV4OrLater() && terrain.wonderAt(wx, wz).suppressCaves()
                        ? TectonicCaveGenerator.EMPTY_COLUMN
                        : terrain.caves().sample(wx, wz, sc, rimSlice);
                }
                if (!anyFluidNear) {
                    if (surfGrid[idx].underground().present()) {
                        anyFluidNear = true;
                    } else {
                        for (var f : grid[idx].faults()) {
                            if (f.water() != TerrainEngine.NO_WATER || f.lava() != TerrainEngine.NO_WATER) {
                                anyFluidNear = true;
                                break;
                            }
                        }
                    }
                }
            }
        }
        if (!anyFluidNear) return;

        for (int lz = 0; lz < 16; lz++) {
            int wz = z0 + lz;
            for (int lx = 0; lx < 16; lx++) {
                int wx = x0 + lx;
                int cIdx = (lz + pad) * size + (lx + pad);
                TectonicCaveGenerator.Column selfTec = grid[cIdx];
                TerrainEngine.Column selfSurf = surfGrid[cIdx];
                ColumnBlocks selfCb = columns[lz * 16 + lx];

                // 1) If THIS column has perched fluid directly over air, reinforce curved bowl belly below it
                for (var f : selfTec.faults()) {
                    int fTop = f.lava() != TerrainEngine.NO_WATER ? f.lava() : f.water();
                    if (fTop == TerrainEngine.NO_WATER) continue;
                    boolean isLava = f.lava() != TerrainEngine.NO_WATER;
                    int belly = 3 + (int) Math.round(1.8 * (0.5 + 0.5 * TerrainNoise.simplex(seed + 713L, wx, wz, 9.0)));
                    boolean airBelow = isCaveAirAt(selfTec, f.bottom() - belly - 1)
                        || isCaveAirAt(selfTec, f.bottom() - 1)
                        || isCaveAirAt(selfTec, f.bottom() - belly - 3);
                    if (airBelow) {
                        int yBot = Math.max(minY + 1, f.bottom() - belly);
                        int yEnd = Math.min(maxY - 1, f.bottom() - 1);
                        for (int y = yBot; y <= yEnd; y++) {
                            if (chunk.getBlockState(pos.set(wx, y, wz)).isAir()) {
                                chunk.setBlockState(pos, basinBlock(terrain, seed, selfCb, selfSurf, wx, y, wz, f.kind(), isLava));
                            }
                        }
                    }
                }

                // 2) If THIS column is cave AIR beside a nearby fluid column (dist 1..2), sculpt the curved bowl rim wall!
                int bestDistSq = 99;
                int rimFloor = 0;
                int rimFluidTop = 0;
                byte rimKind = TectonicCaveGenerator.KIND_KARST;
                boolean rimLava = false;
                for (int oz = -2; oz <= 2; oz++) {
                    for (int ox = -2; ox <= 2; ox++) {
                        if (ox == 0 && oz == 0) continue;
                        int dSq = ox * ox + oz * oz;
                        if (dSq > 5 || dSq >= bestDistSq) continue;
                        TectonicCaveGenerator.Column nTec = grid[(lz + pad + oz) * size + (lx + pad + ox)];
                        TerrainEngine.UndergroundRiver nRiver = surfGrid[(lz + pad + oz) * size + (lx + pad + ox)].underground();
                        if (nRiver.present() && nRiver.water() > nRiver.bed()
                            && (isCaveAirAt(selfTec, nRiver.water()) || isCaveAirAt(selfTec, nRiver.bed() + 1))) {
                            bestDistSq = dSq;
                            rimFloor = nRiver.bed() + 1;
                            rimFluidTop = nRiver.water();
                            rimKind = TectonicCaveGenerator.KIND_KARST;
                            rimLava = false;
                        }
                        for (var nf : nTec.faults()) {
                            int nfTop = nf.lava() != TerrainEngine.NO_WATER ? nf.lava() : nf.water();
                            if (nfTop == TerrainEngine.NO_WATER) continue;
                            // Does THIS column have cave air exposed to that neighbor's fluid band?
                            if (isCaveAirAt(selfTec, nfTop) || isCaveAirAt(selfTec, nf.bottom())) {
                                bestDistSq = dSq;
                                rimFloor = nf.bottom();
                                rimFluidTop = nfTop;
                                rimKind = nf.kind();
                                rimLava = nf.lava() != TerrainEngine.NO_WATER;
                            }
                        }
                    }
                }
                if (bestDistSq <= 5) {
                    double rough = TerrainNoise.simplex(seed + 729L, wx, wz, 7.5);
                    int yCap;
                    int yBase;
                    if (bestDistSq <= 2) {
                        // Direct rim wall sealing the water/lava completely + organic rough lip above
                        int lip = rough > -0.18 ? 1 : 0;
                        yCap = rimFluidTop + lip;
                        yBase = rimFloor - (2 + (rough > 0.1 ? 1 : 0));
                    } else {
                        // Outer curved shoulder tapering gracefully beneath the lip
                        yCap = rimFluidTop - (rough > 0.25 ? 0 : 1);
                        yBase = rimFloor - 1;
                    }
                    yBase = Math.max(minY + 1, yBase);
                    yCap = Math.min(Math.min(maxY - 1, selfSurf.height() - 2), yCap);
                    for (int y = yBase; y <= yCap; y++) {
                        BlockState cur = chunk.getBlockState(pos.set(wx, y, wz));
                        if (cur.isAir()) {
                            chunk.setBlockState(pos, basinBlock(terrain, seed, selfCb, selfSurf, wx, y, wz, rimKind, rimLava));
                        }
                    }
                }
            }
        }
    }

    private record FluidAnchor(int x, int z, int floorY, int fluidTop, int bowlBottomY,
                               byte kind, boolean isLava, double basinRadius) {}

    private static TectonicCaveGenerator.Column sampleCaveInSlice(
        TerrainEngine terrain, TectonicCaveGenerator.ChunkCaves slice,
        int sMinX, int sMinZ, int sMaxX, int sMaxZ, int wx, int wz, TerrainEngine.Column surf
    ) {
        TectonicCaveGenerator.ChunkCaves prepared =
            (slice != null && wx >= sMinX && wx <= sMaxX && wz >= sMinZ && wz <= sMaxZ) ? slice : null;
        return terrain.caves().sample(wx, wz, surf, prepared);
    }

    private static FluidAnchor findSuspendedFluidAnchor(TerrainEngine terrain,
                                                        TectonicCaveGenerator.ChunkCaves slice,
                                                        int sMinX, int sMinZ, int sMaxX, int sMaxZ,
                                                        int cx, int cz, long seed) {
        int[][] probes = { {0, 0}, {5, 0}, {-5, 0}, {0, 5}, {0, -5} };
        for (int[] pr : probes) {
            int ax = cx + pr[0];
            int az = cz + pr[1];
            TerrainEngine.Column surf = terrain.sample(ax, az);
            TectonicCaveGenerator.Column tec = sampleCaveInSlice(terrain, slice, sMinX, sMinZ, sMaxX, sMaxZ, ax, az, surf);
            for (var f : tec.faults()) {
                int fTop = f.lava() != TerrainEngine.NO_WATER ? f.lava() : f.water();
                if (fTop == TerrainEngine.NO_WATER) continue;
                int belly = 4;
                int bowlBottom = f.bottom() - belly;
                // Must genuinely have open cave air underneath the bowl!
                boolean suspended = isCaveAirAt(tec, bowlBottom - 2)
                    || isCaveAirAt(tec, bowlBottom - 5)
                    || isCaveAirAt(tec, bowlBottom - 9);
                if (!suspended) continue;

                // Measure horizontal extent of this perched fluid basin (controls column count 1..4)
                int spanX = measureFluidExtent(terrain, slice, sMinX, sMinZ, sMaxX, sMaxZ, ax, az, 1, 0, fTop)
                    + measureFluidExtent(terrain, slice, sMinX, sMinZ, sMaxX, sMaxZ, ax, az, -1, 0, fTop);
                int spanZ = measureFluidExtent(terrain, slice, sMinX, sMinZ, sMaxX, sMaxZ, ax, az, 0, 1, fTop)
                    + measureFluidExtent(terrain, slice, sMinX, sMinZ, sMaxX, sMaxZ, ax, az, 0, -1, fTop);
                double radius = Math.max(3.0, (spanX + spanZ) * 0.25);
                return new FluidAnchor(ax, az, f.bottom(), fTop, bowlBottom, f.kind(),
                    f.lava() != TerrainEngine.NO_WATER, radius);
            }
        }
        return null;
    }

    private static int measureFluidExtent(TerrainEngine terrain, TectonicCaveGenerator.ChunkCaves slice,
                                          int sMinX, int sMinZ, int sMaxX, int sMaxZ,
                                          int ax, int az, int dx, int dz, int fluidTop) {
        int dist = 0;
        for (int step = 3; step <= 24; step += 3) {
            int px = ax + dx * step;
            int pz = az + dz * step;
            TectonicCaveGenerator.Column tec = sampleCaveInSlice(
                terrain, slice, sMinX, sMinZ, sMaxX, sMaxZ, px, pz, terrain.sample(px, pz));
            boolean hasSameFluid = false;
            for (var f : tec.faults()) {
                int ft = f.lava() != TerrainEngine.NO_WATER ? f.lava() : f.water();
                if (ft != TerrainEngine.NO_WATER && Math.abs(ft - fluidTop) <= 4) {
                    hasSameFluid = true;
                    break;
                }
            }
            if (!hasSameFluid) break;
            dist = step;
        }
        return dist;
    }

    private static void placeBasinSupportsInChunk(ChunkAccess chunk, TerrainEngine terrain,
                                                  TectonicCaveGenerator.ChunkCaves slice,
                                                  int sMinX, int sMinZ, int sMaxX, int sMaxZ,
                                                  FluidAnchor anchor, long cellBits, long seed,
                                                  int x0, int z0, int minY, int maxY,
                                                  BlockPos.MutableBlockPos pos) {
        int ax = anchor.x();
        int az = anchor.z();
        int bowlY = anchor.bowlBottomY();

        // Support count scales strictly with basin size (1 small, 2 medium, 3 large, 4 huge)
        int supportCount = anchor.basinRadius() <= 6.5 ? 1
            : anchor.basinRadius() <= 13.0 ? 2
            : anchor.basinRadius() <= 20.0 ? 3 : 4;

        // 1. Probe nearest cavern walls in 8 compass directions
        List<int[]> wallHits = new ArrayList<>(3);
        int nearestWallDist = Integer.MAX_VALUE;
        for (int[] dir : COMPASS_8) {
            int startStep = Math.max(3, (int) Math.min(10, Math.round(anchor.basinRadius() * 0.6)));
            for (int step = startStep; step <= startStep + 18; step += 2) {
                int wx = ax + dir[0] * step;
                int wz = az + dir[1] * step;
                TerrainEngine.Column sc = terrain.sample(wx, wz);
                if (bowlY >= sc.height() - 3) break;
                TectonicCaveGenerator.Column tc = sampleCaveInSlice(terrain, slice, sMinX, sMinZ, sMaxX, sMaxZ, wx, wz, sc);
                if (tc.at(bowlY) == TectonicCaveGenerator.SOLID && tc.at(bowlY - 2) == TectonicCaveGenerator.SOLID) {
                    int edgeDist = Math.max(1, step - startStep);
                    if (edgeDist < nearestWallDist) nearestWallDist = edgeDist;
                    if (edgeDist <= 13) {
                        wallHits.add(new int[]{wx, bowlY, wz, edgeDist});
                    }
                    break;
                }
            }
        }

        // Case 1: Cavern walls are nearby -> organically buttress the stone bowl into the nearest walls!
        if (nearestWallDist <= 13 && !wallHits.isEmpty()) {
            wallHits.sort((a, b) -> Integer.compare(a[3], b[3]));
            int arches = Math.min(wallHits.size(), Math.max(1, Math.min(3, supportCount)));
            for (int i = 0; i < arches; i++) {
                int[] hit = wallHits.get(i);
                rasterizeWallButtress(chunk, terrain, anchor, ax, bowlY, az, hit[0], hit[1] - 1, hit[2],
                    seed ^ (cellBits + i * 97L), x0, z0, minY, maxY, pos);
            }
            return;
        }

        // Case 2: Walls are far -> measure floor drop below and ceiling height above
        TerrainEngine.Column centerSurf = terrain.sample(ax, az);
        TectonicCaveGenerator.Column centerTec = sampleCaveInSlice(terrain, slice, sMinX, sMinZ, sMaxX, sMaxZ, ax, az, centerSurf);
        int floorY = findVerticalRock(centerTec, bowlY - 2, -1, 76, minY + 2, centerSurf.height() - 3);
        int ceilY = findVerticalRock(centerTec, anchor.fluidTop() + 2, +1, 48, minY + 2, centerSurf.height() - 3);
        int dropDown = floorY != Integer.MIN_VALUE ? (bowlY - floorY) : 999;
        int riseUp = ceilY != Integer.MIN_VALUE ? (ceilY - anchor.fluidTop()) : 999;

        boolean hangingCradle = ceilY != Integer.MIN_VALUE && riseUp <= 44
            && (floorY == Integer.MIN_VALUE || riseUp <= dropDown * 0.92 || dropDown > 42
                || ((cellBits & 3L) == 0L && riseUp <= 32));

        double baseAngle = TerrainNoise.unit(TerrainNoise.mix(cellBits + 17)) * Math.PI * 2.0;

        if (hangingCradle) {
            // Hanging Cradle ("подвесная колыбель"): 2-4 curved stone ribs cradling the bowl from the ceiling above!
            int ribs = Math.max(2, supportCount);
            double rimR = Math.clamp(anchor.basinRadius() * 0.62, 3.2, 9.5);
            for (int i = 0; i < ribs; i++) {
                double ang = baseAngle + (i * Math.PI * 2.0) / ribs + (TerrainNoise.unit(TerrainNoise.mix(cellBits + 41 + i)) - 0.5) * 0.35;
                int rx = (int) Math.round(ax + Math.cos(ang) * rimR);
                int rz = (int) Math.round(az + Math.sin(ang) * rimR);
                TerrainEngine.Column rSurf = terrain.sample(rx, rz);
                TectonicCaveGenerator.Column rTec = sampleCaveInSlice(terrain, slice, sMinX, sMinZ, sMaxX, sMaxZ, rx, rz, rSurf);
                int ribCeil = findVerticalRock(rTec, anchor.fluidTop() + 2, +1, 52, minY + 2, rSurf.height() - 3);
                if (ribCeil == Integer.MIN_VALUE) ribCeil = ceilY;
                rasterizeHangingCradleRib(chunk, terrain, anchor, ax, bowlY, az, rx, rz, ribCeil, ang,
                    seed ^ (cellBits + 131L * i), x0, z0, minY, maxY, pos);
            }
        } else if (floorY != Integer.MIN_VALUE) {
            // Bottom Support Columns ("колонны снизу"): 1-4 sculpted, flared stone/basalt columns
            double spreadR = supportCount == 1 ? 0.0 : Math.clamp(anchor.basinRadius() * 0.45, 3.0, 8.5);
            for (int i = 0; i < supportCount; i++) {
                double ang = baseAngle + (i * Math.PI * 2.0) / supportCount;
                int px = (int) Math.round(ax + Math.cos(ang) * spreadR);
                int pz = (int) Math.round(az + Math.sin(ang) * spreadR);
                TerrainEngine.Column pSurf = terrain.sample(px, pz);
                TectonicCaveGenerator.Column pTec = sampleCaveInSlice(terrain, slice, sMinX, sMinZ, sMaxX, sMaxZ, px, pz, pSurf);
                int colFloor = findVerticalRock(pTec, bowlY - 2, -1, 80, minY + 2, pSurf.height() - 3);
                if (colFloor == Integer.MIN_VALUE) colFloor = floorY;
                double radius = supportCount == 1 ? 2.6 : (2.0 + 0.7 * TerrainNoise.unit(TerrainNoise.mix(cellBits + 71 + i)));
                rasterizeSupportColumn(chunk, terrain, anchor, px, pz, colFloor - 1, bowlY + 1, radius,
                    seed ^ (cellBits + 193L * i), x0, z0, minY, maxY, pos);
            }
        }
    }

    /** Organic arched stone buttress bridging from a suspended bowl belly into a nearby cavern wall. */
    private static void rasterizeWallButtress(ChunkAccess chunk, TerrainEngine terrain, FluidAnchor anchor,
                                              int sx, int sy, int sz, int ex, int ey, int ez,
                                              long salt, int x0, int z0, int minY, int maxY,
                                              BlockPos.MutableBlockPos pos) {
        int steps = Math.max(6, (int) Math.ceil(Math.hypot(ex - sx, ez - sz) * 1.4));
        for (int i = 0; i <= steps; i++) {
            double t = i / (double) steps;
            double cx = sx + (ex - sx) * t;
            double cz = sz + (ez - sz) * t;
            // Gentle upward-concave natural arch curve sagging slightly at wall side and cradling the bowl
            double archDip = Math.sin(t * Math.PI) * 2.2;
            double cy = sy + (ey - sy) * t - archDip;
            double endFlare = Math.pow(Math.max(0.0, 1.0 - Math.min(t, 1.0 - t) / 0.35), 1.6) * 1.3;
            double rad = 1.7 + endFlare;
            fillRoughSphereInChunk(chunk, terrain, anchor, cx, cy, cz, rad, salt + i * 17L, x0, z0, minY, maxY, pos);
        }
    }

    /** Sculpted vertical support column with flared capital under the bowl and flared root on the cavern floor. */
    private static void rasterizeSupportColumn(ChunkAccess chunk, TerrainEngine terrain, FluidAnchor anchor,
                                               int px, int pz, int yBottom, int yTop, double baseRad,
                                               long salt, int x0, int z0, int minY, int maxY,
                                               BlockPos.MutableBlockPos pos) {
        if (yTop - yBottom < 2) return;
        int maxR = (int) Math.ceil(baseRad * 1.9 + 2);
        if (px + maxR < x0 || px - maxR > x0 + 15 || pz + maxR < z0 || pz - maxR > z0 + 15) return;

        int h = Math.max(1, yTop - yBottom);
        int yStart = Math.max(minY + 1, yBottom);
        int yEnd = Math.min(maxY - 1, yTop);
        int minLx = Math.max(0, px - maxR - x0);
        int maxLx = Math.min(15, px + maxR - x0);
        int minLz = Math.max(0, pz - maxR - z0);
        int maxLz = Math.min(15, pz + maxR - z0);

        for (int y = yStart; y <= yEnd; y++) {
            double t = (y - yBottom) / (double) h;
            double endDist = Math.min(t, 1.0 - t);
            double flare = Math.pow(Math.max(0.0, 1.0 - endDist / 0.25), 1.7) * 1.75;
            double waist = -0.25 * Math.sin(t * Math.PI);
            double strata = Math.sin(y * 0.55 + (salt & 15)) * 0.28;
            double swayX = TerrainNoise.simplex(salt + 3L, y * 0.14, pz * 0.05, 3.0) * 1.1 * Math.sin(t * Math.PI);
            double swayZ = TerrainNoise.simplex(salt + 7L, px * 0.05, y * 0.14, 3.0) * 1.1 * Math.sin(t * Math.PI);
            double effRad = Math.max(1.25, baseRad + flare + waist + strata);

            for (int lz = minLz; lz <= maxLz; lz++) {
                int wz = z0 + lz;
                double dz = wz - (pz + swayZ);
                for (int lx = minLx; lx <= maxLx; lx++) {
                    int wx = x0 + lx;
                    double dx = wx - (px + swayX);
                    double rough = TerrainNoise.simplex(salt + 19L, wx + y * 0.3, wz - y * 0.3, 5.5) * 0.45;
                    if (dx * dx + dz * dz <= (effRad + rough) * (effRad + rough)) {
                        BlockState cur = chunk.getBlockState(pos.set(wx, y, wz));
                        if (cur.isAir() || (!cur.getFluidState().isEmpty() && y < anchor.floorY() - 1)) {
                            TerrainEngine.Column sc = terrain.sample(wx, wz);
                            chunk.setBlockState(pos, basinBlock(terrain, salt, null, sc, wx, y, wz, anchor.kind(), anchor.isLava()));
                        }
                    }
                }
            }
        }
    }

    /**
     * Hanging Ceiling Cradle ("подвесная колыбель"): curved stone suspension rib rising from beneath
     * the bowl rim, bowing gently outward around the water/lava surface, and flaring into the ceiling above.
     */
    private static void rasterizeHangingCradleRib(ChunkAccess chunk, TerrainEngine terrain, FluidAnchor anchor,
                                                  int ax, int bowlY, int az, int rx, int rz, int ceilY,
                                                  double angle, long salt, int x0, int z0, int minY, int maxY,
                                                  BlockPos.MutableBlockPos pos) {
        if (ceilY - bowlY < 4) return;
        // 1) Cradle strap hugging the underside from bowl center out to the rim anchor
        int strapSteps = Math.max(4, (int) Math.ceil(Math.hypot(rx - ax, rz - az) * 1.2));
        for (int i = 0; i <= strapSteps; i++) {
            double t = i / (double) strapSteps;
            double sx = ax + (rx - ax) * t;
            double sz = az + (rz - az) * t;
            double sy = bowlY - 0.8 * (1.0 - t) + 1.2 * t;
            fillRoughSphereInChunk(chunk, terrain, anchor, sx, sy, sz, 1.55, salt + i * 11L, x0, z0, minY, maxY, pos);
        }

        // 2) Rising curved tension pillar from rim up into flared cavern ceiling anchor
        int span = ceilY - bowlY;
        double bowOut = Math.min(4.0, 1.5 + span * 0.08);
        double dirX = Math.cos(angle);
        double dirZ = Math.sin(angle);
        for (int step = 0; step <= span + 1; step++) {
            double t = step / (double) Math.max(1, span);
            double y = bowlY + step;
            double arch = Math.sin(t * Math.PI) * bowOut;
            double cx = rx + dirX * arch + TerrainNoise.simplex(salt + 5L, y * 0.16, rz * 0.07, 3.0) * 0.65;
            double cz = rz + dirZ * arch + TerrainNoise.simplex(salt + 9L, rx * 0.07, y * 0.16, 3.0) * 0.65;
            double endFlare = Math.pow(Math.max(0.0, 1.0 - Math.min(t, 1.0 - t) / 0.28), 1.6) * 1.45;
            double rad = 1.35 + endFlare;
            fillRoughSphereInChunk(chunk, terrain, anchor, cx, y, cz, rad, salt + 301L + step * 7L, x0, z0, minY, maxY, pos);
        }
    }

    private static void fillRoughSphereInChunk(ChunkAccess chunk, TerrainEngine terrain, FluidAnchor anchor,
                                               double cx, double cy, double cz, double rad, long salt,
                                               int x0, int z0, int minY, int maxY, BlockPos.MutableBlockPos pos) {
        int r = (int) Math.ceil(rad + 1.0);
        if (cx + r < x0 || cx - r > x0 + 15 || cz + r < z0 || cz - r > z0 + 15) return;
        int minX = Math.max(x0, (int) Math.floor(cx - r));
        int maxX = Math.min(x0 + 15, (int) Math.ceil(cx + r));
        int minZ = Math.max(z0, (int) Math.floor(cz - r));
        int maxZ = Math.min(z0 + 15, (int) Math.ceil(cz + r));
        int yLo = Math.max(minY + 1, (int) Math.floor(cy - r));
        int yHi = Math.min(maxY - 1, (int) Math.ceil(cy + r));

        for (int y = yLo; y <= yHi; y++) {
            double dy = y - cy;
            for (int wz = minZ; wz <= maxZ; wz++) {
                double dz = wz - cz;
                for (int wx = minX; wx <= maxX; wx++) {
                    double dx = wx - cx;
                    double jitter = TerrainNoise.simplex(salt, wx + y * 0.25, wz - y * 0.25, 5.0) * 0.38;
                    double eff = rad + jitter;
                    if (dx * dx + dy * dy + dz * dz <= eff * eff) {
                        BlockState cur = chunk.getBlockState(pos.set(wx, y, wz));
                        if (cur.isAir()) {
                            TerrainEngine.Column sc = terrain.sample(wx, wz);
                            if (y < sc.height() - 1) {
                                chunk.setBlockState(pos, basinBlock(terrain, salt, null, sc, wx, y, wz, anchor.kind(), anchor.isLava()));
                            }
                        }
                    }
                }
            }
        }
    }

    // -------------------------------------------------------------------------
    // 3. Cave-River Overhang Support Columns & Sparse Karst River Pillars
    // -------------------------------------------------------------------------

    private static final int RIVER_PILLAR_CELL = 18;
    private static final int RIVER_PILLAR_MARGIN = 6;

    /**
     * Builds organic hourglass karst rock columns in cave rivers on a deterministic world-space grid
     * (100% chunk-border seamless):
     * <ul>
     *   <li>Reliably anchors wide unsupported cave-river portal overhangs down into the riverbed so
     *       hillside arches have believable structural stone columns instead of floating shelves.</li>
     *   <li>Occasionally (~14% per cell) adds natural stalactite-stalagmite support columns inside wide
     *       interior cave-river vaults while preserving clear boat navigation channels around them.</li>
     * </ul>
     */
    private static void buildCaveRiverSupportColumns(ChunkAccess chunk, TerrainEngine terrain, ColumnBlocks[] columns,
                                                     long seed, int x0, int z0) {
        boolean nearCaveRiver = false;
        for (int i = 0; i < 256; i++) {
            TerrainEngine.Column tc = columns[i].terrainColumn();
            if (tc.underground().present() || tc.riverInfluence() > 0.15) {
                nearCaveRiver = true;
                break;
            }
        }
        if (!nearCaveRiver) return;

        int minY = chunk.getMinY() + 2;
        int maxY = chunk.getMaxY() - 2;
        int gx0 = Math.floorDiv(x0 - RIVER_PILLAR_MARGIN, RIVER_PILLAR_CELL);
        int gx1 = Math.floorDiv(x0 + 15 + RIVER_PILLAR_MARGIN, RIVER_PILLAR_CELL);
        int gz0 = Math.floorDiv(z0 - RIVER_PILLAR_MARGIN, RIVER_PILLAR_CELL);
        int gz1 = Math.floorDiv(z0 + 15 + RIVER_PILLAR_MARGIN, RIVER_PILLAR_CELL);

        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        long salt = seed ^ 0x51a7c01a37L;

        for (int gz = gz0; gz <= gz1; gz++) {
            for (int gx = gx0; gx <= gx1; gx++) {
                long h = TerrainNoise.mix(salt ^ gx * 0x9e3779b97f4a7c15L ^ gz * 0xbf58476d1ce4e5b9L);
                int px = gx * RIVER_PILLAR_CELL + 3 + (int) Math.floorMod(h, RIVER_PILLAR_CELL - 6);
                int pz = gz * RIVER_PILLAR_CELL + 3 + (int) Math.floorMod(h >>> 16, RIVER_PILLAR_CELL - 6);
                if (px + RIVER_PILLAR_MARGIN < x0 || px - RIVER_PILLAR_MARGIN > x0 + 15
                    || pz + RIVER_PILLAR_MARGIN < z0 || pz - RIVER_PILLAR_MARGIN > z0 + 15) {
                    continue;
                }

                TerrainEngine.Column center = terrain.sample(px, pz);
                TerrainEngine.UndergroundRiver ug = center.underground();
                if (!ug.present()) continue;
                int vaultAir = ug.ceiling() - ug.water();
                if (vaultAir < 4) continue;

                // Classify whether this spot sits under an exposed cave-river portal overhang vs deep interior vault
                boolean nearOpenAir = false;
                int openVaultSides = 0;
                for (int[] d : new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
                    TerrainEngine.Column pNear = terrain.sample(px + d[0] * 5, pz + d[1] * 5);
                    TerrainEngine.Column pFar = terrain.sample(px + d[0] * 10, pz + d[1] * 10);
                    if (pNear.underground().present()) openVaultSides++;
                    boolean nearOpen = !pNear.underground().present()
                        && (pNear.river() || pNear.height() <= ug.water() + 3);
                    boolean farOpen = !pFar.underground().present()
                        && (pFar.river() || pFar.height() <= ug.water() + 3);
                    if (nearOpen || farOpen) nearOpenAir = true;
                }

                int roofThickness = center.height() - ug.ceiling();
                boolean portalOverhang = nearOpenAir && roofThickness <= 26;
                double roll = ((h >>> 32) & 0xFFFFL) / 65535.0;

                if (portalOverhang) {
                    if (roll > 0.78) continue; // reliably anchor exposed unsupported overhangs
                } else {
                    // Sparse natural karst columns inside wide interior cave rivers (keeps boat lanes wide open)
                    if (vaultAir < 6 || openVaultSides < 2 || roll > 0.14) continue;
                }

                double rMid = portalOverhang
                    ? 1.35 + (((h >>> 48) & 15L) / 15.0) * 0.85
                    : 1.05 + (((h >>> 48) & 15L) / 15.0) * 0.60;
                double leanX = ((((h >>> 52) & 15L) / 15.0) - 0.5) * 1.1;
                double leanZ = ((((h >>> 56) & 15L) / 15.0) - 0.5) * 1.1;

                int botY = Math.max(minY, ug.bed() - 2);
                int topY = Math.min(maxY, Math.min(center.height() - 1, ug.ceiling() + 3));
                int spanY = Math.max(1, topY - botY);

                int rBound = (int) Math.ceil(rMid + 2.4);
                int wx0 = Math.max(x0, px - rBound);
                int wx1 = Math.min(x0 + 15, px + rBound);
                int wz0 = Math.max(z0, pz - rBound);
                int wz1 = Math.min(z0 + 15, pz + rBound);

                for (int y = botY; y <= topY; y++) {
                    double t = (double) (y - botY) / spanY; // 0 = riverbed foot, 1 = vaulted ceiling capital
                    double flare = Math.pow(Math.abs(t - 0.5) * 2.0, 2.2) * (portalOverhang ? 1.55 : 1.25);
                    double cx = px + leanX * (t - 0.5);
                    double cz = pz + leanZ * (t - 0.5);

                    for (int wz = wz0; wz <= wz1; wz++) {
                        int lz = wz - z0;
                        double dz = wz - cz;
                        for (int wx = wx0; wx <= wx1; wx++) {
                            int lx = wx - x0;
                            double dx = wx - cx;
                            double wobble = TerrainNoise.simplex(h ^ 0x41b7L, wx + y * 0.35, wz - y * 0.35, 4.5) * 0.42;
                            double rad = rMid + flare + wobble;
                            if (dx * dx + dz * dz > rad * rad) continue;

                            ColumnBlocks cb = columns[lz * 16 + lx];
                            TerrainEngine.Column col = cb.terrainColumn();
                            if (y > col.height() - 1) continue;

                            pos.set(wx, y, wz);
                            BlockState cur = chunk.getBlockState(pos);
                            if (!cur.isAir() && cur.getFluidState().isEmpty()) continue;

                            BlockState mat = caveRiverPillarBlock(terrain, h, cb, col, wx, y, wz, ug.water());
                            chunk.setBlockState(pos, mat);
                        }
                    }
                }
            }
        }
    }

    private static BlockState caveRiverPillarBlock(TerrainEngine terrain, long salt, ColumnBlocks cb,
                                                   TerrainEngine.Column col, int x, int y, int z, int waterY) {
        long bits = TerrainNoise.mix(salt ^ x * 0x9e3779b97f4a7c15L ^ y * 0xbf58476d1ce4e5b9L ^ z * 0x94d049bb133111ebL);
        int pick = (int) (bits & 15L);
        if (y >= waterY - 1 && y <= waterY + 2 && pick < 6) {
            return pick < 4 ? Blocks.MOSSY_COBBLESTONE.defaultBlockState() : Blocks.TUFF.defaultBlockState();
        }
        if (pick < 3) return Blocks.DRIPSTONE_BLOCK.defaultBlockState();
        if (pick < 5) return Blocks.TUFF.defaultBlockState();
        if (pick < 6) return Blocks.CALCITE.defaultBlockState();
        return cb.rockAt(y);
    }

    private static int findVerticalRock(TectonicCaveGenerator.Column tec, int startY, int dy,
                                        int maxSteps, int minY, int maxY) {
        for (int i = 0; i < maxSteps; i++) {
            int y = startY + dy * i;
            if (y < minY || y > maxY) return Integer.MIN_VALUE;
            int cell = tec.at(y);
            if (cell == TectonicCaveGenerator.SOLID || cell == TectonicCaveGenerator.TUBE_WALL
                || cell == TectonicCaveGenerator.MANTLE_CRUST || cell == TectonicCaveGenerator.GLACIAL_CRUST
                || cell == TectonicCaveGenerator.CRUST) {
                return y;
            }
        }
        return Integer.MIN_VALUE;
    }

    private static boolean isCaveAirAt(TectonicCaveGenerator.Column tec, int y) {
        return tec.at(y) == TectonicCaveGenerator.AIR;
    }

    /** Environment-matched natural stone/basalt/ice material for suspended bowls, buttresses, columns, and cradles. */
    private static BlockState basinBlock(TerrainEngine terrain, long seed, ColumnBlocks cb,
                                         TerrainEngine.Column surf, int x, int y, int z,
                                         byte kind, boolean isLava) {
        long bits = TerrainNoise.mix(seed ^ x * 0x9e3779b97f4a7c15L ^ y * 0xbf58476d1ce4e5b9L ^ z * 0x94d049bb133111ebL);
        int pick = (int) (bits & 15L);
        if (kind == TectonicCaveGenerator.KIND_GLACIAL) {
            if (pick < 9) return Blocks.PACKED_ICE.defaultBlockState();
            if (pick < 13) return Blocks.BLUE_ICE.defaultBlockState();
            return Blocks.CALCITE.defaultBlockState();
        }
        if (isLava || kind == TectonicCaveGenerator.KIND_LAVA_TUBE || kind == TectonicCaveGenerator.KIND_MANTLE) {
            if (pick < 6) return Blocks.BASALT.defaultBlockState();
            if (pick < 10) return Blocks.BLACKSTONE.defaultBlockState();
            if (pick < 13) return Blocks.SMOOTH_BASALT.defaultBlockState();
            if (pick < 15) return Blocks.TUFF.defaultBlockState();
            return Blocks.OBSIDIAN.defaultBlockState();
        }
        // Standard stone/karst/mountain rift cavern: match the local strata rock with subtle natural stone texture
        if (cb != null && pick < 10) {
            return cb.rockAt(y);
        }
        if (y < 0) {
            if (pick < 9) return Blocks.DEEPSLATE.defaultBlockState();
            if (pick < 13) return Blocks.COBBLED_DEEPSLATE.defaultBlockState();
            return Blocks.TUFF.defaultBlockState();
        }
        if (pick < 8) {
            return switch (terrain.rock(x, y, z, surf).name()) {
                case "ANDESITE" -> Blocks.ANDESITE.defaultBlockState();
                case "DIORITE" -> Blocks.DIORITE.defaultBlockState();
                case "GRANITE" -> Blocks.GRANITE.defaultBlockState();
                case "TUFF" -> Blocks.TUFF.defaultBlockState();
                case "CALCITE" -> Blocks.CALCITE.defaultBlockState();
                case "DEEPSLATE" -> Blocks.DEEPSLATE.defaultBlockState();
                default -> Blocks.STONE.defaultBlockState();
            };
        }
        if (pick < 12) return Blocks.ANDESITE.defaultBlockState();
        if (pick < 14) return Blocks.TUFF.defaultBlockState();
        return Blocks.COBBLESTONE.defaultBlockState();
    }
}
