package dev.stratafront.world;

import dev.stratafront.clutter.ClutterBlocks;
import dev.stratafront.clutter.GroundClutterBlock;
import dev.stratafront.terrain.BiomeKind;
import dev.stratafront.terrain.Microgeomorphology;
import dev.stratafront.terrain.Microgeomorphology.DryStreamSite;
import dev.stratafront.terrain.Microgeomorphology.GullySite;
import dev.stratafront.terrain.Microgeomorphology.SpringSite;
import dev.stratafront.terrain.TerrainEngine;
import dev.stratafront.terrain.TerrainNoise;
import dev.stratafront.wetland.WetlandBlocks;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.SlabType;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.GenerationStep;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.StructurePiece;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import net.minecraft.world.level.material.Fluids;

import static dev.stratafront.terrain.Microgeomorphology.*;

/**
 * Two-stage chunk integration for {@link Microgeomorphology}:
 * <ol>
 *   <li>{@link #applyTerrain}: runs during {@code ChunkStatus.NOISE} (before {@link StructureTerrainIntegration}
 *       and heightmap priming) to sculpt spring basins/rills/ponds, dry stream beds/puddles, and
 *       branching erosion gullies seamlessly within chunk bounds while respecting structures and caves.</li>
 *   <li>{@link #decorateSurface}: runs during {@code ChunkStatus.FEATURES} to place biome-matched shore
 *       vegetation, reeds, lily pads, spaced mossy boulders, and 3D pebbles on the final settled surface.</li>
 * </ol>
 */
public final class MicrogeomorphologyDecorator {
    private static final int STRUCTURE_MARGIN = 8;
    private static final BlockState AIR = Blocks.AIR.defaultBlockState();
    private static final BlockState STATIC_WATER = CaveLiquids.water();
    private static final BlockState SLOPED_RILL_WATER = Fluids.WATER.getFlowing(7, false)
        .createLegacyBlock()
        .setValue(CaveLiquids.STATIC, true);

    private static final BlockState DIRT = Blocks.DIRT.defaultBlockState();
    private static final BlockState GRASS = Blocks.GRASS_BLOCK.defaultBlockState();
    private static final BlockState COARSE_DIRT = Blocks.COARSE_DIRT.defaultBlockState();
    private static final BlockState ROOTED_DIRT = Blocks.ROOTED_DIRT.defaultBlockState();
    private static final BlockState MUD = Blocks.MUD.defaultBlockState();
    private static final BlockState PACKED_MUD = Blocks.PACKED_MUD.defaultBlockState();
    private static final BlockState CLAY = Blocks.CLAY.defaultBlockState();
    private static final BlockState MOSS = Blocks.MOSS_BLOCK.defaultBlockState();
    private static final BlockState MOSS_CARPET = Blocks.MOSS_CARPET.defaultBlockState();
    private static final BlockState GRAVEL = Blocks.GRAVEL.defaultBlockState();
    private static final BlockState SAND = Blocks.SAND.defaultBlockState();
    private static final BlockState RED_SAND = Blocks.RED_SAND.defaultBlockState();
    private static final BlockState SANDSTONE = Blocks.SANDSTONE.defaultBlockState();
    private static final BlockState RED_SANDSTONE = Blocks.RED_SANDSTONE.defaultBlockState();
    private static final BlockState TERRACOTTA = Blocks.TERRACOTTA.defaultBlockState();
    private static final BlockState COBBLESTONE = Blocks.COBBLESTONE.defaultBlockState();
    private static final BlockState MOSSY_COBBLE = Blocks.MOSSY_COBBLESTONE.defaultBlockState();
    private static final BlockState MOSSY_COBBLE_SLAB = Blocks.MOSSY_COBBLESTONE_SLAB.defaultBlockState()
        .setValue(SlabBlock.TYPE, SlabType.BOTTOM);
    private static final BlockState ANDESITE = Blocks.ANDESITE.defaultBlockState();
    private static final BlockState DIORITE = Blocks.DIORITE.defaultBlockState();
    private static final BlockState GRANITE = Blocks.GRANITE.defaultBlockState();
    private static final BlockState TUFF = Blocks.TUFF.defaultBlockState();
    private static final BlockState STONE = Blocks.STONE.defaultBlockState();

    private static final int[][] DIR4 = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};

    private MicrogeomorphologyDecorator() {}

    // =========================================================================
    // STAGE 1: NOISE / TERRAIN CARVING & SEALED WATER BASINS
    // =========================================================================

    public static void applyTerrain(ChunkAccess chunk, TerrainEngine terrain, ColumnBlocks[] columns,
                                    StructureManager structures, long seed, int x0, int z0) {
        Microgeomorphology micro = terrain.microgeomorphology();
        if (!micro.enabled()) return;

        List<SpringSite> springs = micro.springsForChunk(x0, z0);
        List<DryStreamSite> dryStreams = micro.dryStreamsForChunk(x0, z0);
        List<GullySite> gullies = micro.gulliesForChunk(x0, z0);
        if (springs.isEmpty() && dryStreams.isEmpty() && gullies.isEmpty()) return;

        List<BoundingBox> structureBoxes = collectNoiseStructureBoxes(chunk, structures);
        boolean[] springMask = springs.isEmpty() ? null : new boolean[256];
        boolean[] dryMask = dryStreams.isEmpty() ? null : new boolean[256];
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        int minY = chunk.getMinBuildHeight() + 4;
        int maxY = (chunk.getMaxBuildHeight() - 1) - 4;

        // Priority 1: Natural Springs (watertight head basin + outflow rill + terminal pond + banks)
        for (int i = 0; i < springs.size(); i++) {
            applySpringTerrain(chunk, terrain, columns, springs.get(i), structureBoxes, springMask, seed, x0, z0, minY, maxY, pos);
        }

        // Priority 2: Dry Streams & Ephemeral Washes (yields to spring water/banks)
        for (int i = 0; i < dryStreams.size(); i++) {
            applyDryStreamTerrain(chunk, terrain, columns, dryStreams.get(i), structureBoxes, springMask, dryMask, seed, x0, z0, minY, maxY, pos);
        }

        // Priority 3: Erosion Gullies (yields to springs and dry streams)
        for (int i = 0; i < gullies.size(); i++) {
            applyGullyTerrain(chunk, terrain, columns, gullies.get(i), structureBoxes, springMask, dryMask, seed, x0, z0, minY, maxY, pos);
        }
    }

    private static void applySpringTerrain(ChunkAccess chunk, TerrainEngine terrain, ColumnBlocks[] columns,
                                           SpringSite site, List<BoundingBox> structureBoxes, boolean[] springMask,
                                           long seed, int x0, int z0, int minY, int maxY, BlockPos.MutableBlockPos pos) {
        int startX = Math.max(x0, site.minX());
        int endX = Math.min(x0 + 15, site.maxX());
        int startZ = Math.max(z0, site.minZ());
        int endZ = Math.min(z0 + 15, site.maxZ());

        for (int wz = startZ; wz <= endZ; wz++) {
            int lz = wz - z0;
            for (int wx = startX; wx <= endX; wx++) {
                byte kind = site.kindAt(wx, wz);
                if (kind == SPRING_NONE) continue;
                int lx = wx - x0;
                int colIdx = lz * 16 + lx;
                boolean isWater = kind == SPRING_HEAD_WATER || kind == SPRING_RILL_WATER || kind == SPRING_POND_WATER;
                if (nearStructure(structureBoxes, wx, wz, isWater ? STRUCTURE_MARGIN + 2 : STRUCTURE_MARGIN)) continue;

                ColumnBlocks col = columns[colIdx];
                TerrainEngine.Column tc = col.terrainColumn();
                int natH = tc.height();
                if (natH <= minY + 2 || natH >= maxY - 2) continue;
                // Respect pre-existing rivers/lakes/oceans & mountain waterfalls
                if (tc.waterLevel() > natH) continue;

                springMask[colIdx] = true;
                long h = TerrainNoise.hash(site.salt() ^ 0x19a4cL, wx, wz);
                double patch = 0.5 + 0.5 * TerrainNoise.simplex(site.salt() + 701L, wx, wz, 5.5);

                if (kind == SPRING_HEAD_WATER || kind == SPRING_RILL_WATER || kind == SPRING_POND_WATER) {
                    int wy = site.waterYAt(wx, wz);
                    int bedY = site.surfaceYAt(wx, wz);
                    if (wy == NO_VALUE || bedY == NO_VALUE || bedY <= minY + 1 || wy >= maxY) continue;

                    // Guarantee solid waterproof foundation under the water bed
                    int foundationFrom = Math.max(minY, bedY - 2);
                    for (int y = foundationFrom; y < bedY; y++) {
                        BlockState cur = chunk.getBlockState(pos.set(wx, y, wz));
                        if (cur.isAir() || !cur.getFluidState().isEmpty()) {
                            chunk.setBlockState(pos, col.rockAt(y), false);
                        }
                    }

                    // Natural geology-matched bed sediment
                    BlockState bedBlock = springBedBlock(terrain, tc, col, wx, bedY, wz, kind, wy - bedY, patch, h);
                    chunk.setBlockState(pos.set(wx, bedY, wz), bedBlock, false);

                    // Fill water column (gentle sloped surface block where rill steps down by 1 block)
                    boolean stepDown = kind == SPRING_RILL_WATER && hasLowerSiteWaterNeighbor(site, wx, wz, wy);
                    for (int y = bedY + 1; y <= wy; y++) {
                        BlockState waterState = (y == wy && stepDown) ? SLOPED_RILL_WATER : STATIC_WATER;
                        chunk.setBlockState(pos.set(wx, y, wz), waterState, false);
                    }

                    // Clear air cleanly above the water surface
                    int clearTop = Math.min(maxY, Math.max(col.top() + 1, wy + 4));
                    for (int y = wy + 1; y <= clearTop; y++) {
                        BlockState cur = chunk.getBlockState(pos.set(wx, y, wz));
                        if (!cur.isAir()) {
                            chunk.setBlockState(pos, AIR, false);
                        }
                    }
                } else if (kind == SPRING_ROCKY_NICHE) {
                    int targetY = site.surfaceYAt(wx, wz) != NO_VALUE ? site.surfaceYAt(wx, wz) : natH;
                    targetY = Math.clamp(targetY, minY + 1, maxY);
                    ensureSealedBank(chunk, col, wx, wz, natH, targetY, minY, pos);
                    BlockState top = patch > 0.56 ? MOSSY_COBBLE
                        : (patch > 0.30 ? col.rockAt(targetY) : ((h & 1L) == 0L ? MOSS : ANDESITE));
                    chunk.setBlockState(pos.set(wx, targetY, wz), top, false);
                } else if (kind == SPRING_WET_BANK) {
                    int targetY = site.surfaceYAt(wx, wz) != NO_VALUE ? site.surfaceYAt(wx, wz) : natH;
                    targetY = Math.clamp(targetY, minY + 1, maxY);
                    ensureSealedBank(chunk, col, wx, wz, natH, targetY, minY, pos);
                    BlockState bankTop = springBankBlock(tc, patch, h);
                    chunk.setBlockState(pos.set(wx, targetY, wz), bankTop, false);
                    if (targetY > natH) {
                        // Demote old buried grass below newly raised bank edge
                        if (natH >= minY && chunk.getBlockState(pos.set(wx, natH, wz)).is(Blocks.GRASS_BLOCK)) {
                            chunk.setBlockState(pos, DIRT, false);
                        }
                    }
                } else if (kind == SPRING_MOIST_MARGIN) {
                    int targetY = site.surfaceYAt(wx, wz) != NO_VALUE ? site.surfaceYAt(wx, wz) : natH;
                    targetY = Math.clamp(targetY, minY + 1, maxY);
                    if (targetY > natH) {
                        ensureSealedBank(chunk, col, wx, wz, natH, targetY, minY, pos);
                        chunk.setBlockState(pos.set(wx, targetY, wz), patch > 0.62 ? MOSS : GRASS, false);
                    } else if (patch > 0.68 && isReplaceableSoil(chunk.getBlockState(pos.set(wx, natH, wz)))) {
                        chunk.setBlockState(pos, (h & 3L) == 0L ? ROOTED_DIRT : MOSS, false);
                    }
                }
            }
        }
    }

    private static boolean hasLowerSiteWaterNeighbor(SpringSite site, int wx, int wz, int wy) {
        for (int[] d : DIR4) {
            short nw = site.waterYAt(wx + d[0], wz + d[1]);
            if (nw != NO_VALUE && nw < wy) return true;
        }
        return false;
    }

    private static void ensureSealedBank(ChunkAccess chunk, ColumnBlocks col, int wx, int wz,
                                         int natH, int targetY, int minY, BlockPos.MutableBlockPos pos) {
        int fillFrom = Math.max(minY, Math.min(natH - 2, targetY - 3));
        for (int y = fillFrom; y < targetY; y++) {
            BlockState cur = chunk.getBlockState(pos.set(wx, y, wz));
            if (cur.isAir() || !cur.getFluidState().isEmpty() || y > natH) {
                chunk.setBlockState(pos, targetY - y <= 2 ? DIRT : col.rockAt(y), false);
            }
        }
    }

    private static BlockState springBedBlock(TerrainEngine terrain, TerrainEngine.Column tc, ColumnBlocks col,
                                             int wx, int bedY, int wz, byte kind, int depth, double patch, long h) {
        if (kind == SPRING_HEAD_WATER) {
            if (patch > 0.62) return MOSSY_COBBLE;
            if (patch > 0.34) return GRAVEL;
            return (h & 1L) == 0L ? col.rockAt(bedY) : SAND;
        }
        if (kind == SPRING_POND_WATER) {
            if (depth == 1 && patch > 0.58) return MUD;
            if (patch > 0.44) return CLAY;
            return (h & 3L) == 0L ? SAND : GRAVEL;
        }
        // Outflow rill bed: gravel, sand, and occasional mossy cobble/local stone
        if (patch > 0.68) return MOSSY_COBBLE;
        if (patch > 0.30) return GRAVEL;
        return (h & 3L) == 0L ? col.rockAt(bedY) : SAND;
    }

    private static BlockState springBankBlock(TerrainEngine.Column tc, double patch, long h) {
        if (tc.temperature() < -0.35) {
            if (patch > 0.66) return MOSS;
            if (patch > 0.38) return ROOTED_DIRT;
            return (h & 3L) == 0L ? MOSSY_COBBLE : GRASS;
        }
        if (patch > 0.72) return MUD;
        if (patch > 0.46) return MOSS;
        if (patch > 0.26) return ROOTED_DIRT;
        return (h & 7L) == 0L ? MOSSY_COBBLE : GRASS;
    }

    private static void applyDryStreamTerrain(ChunkAccess chunk, TerrainEngine terrain, ColumnBlocks[] columns,
                                              DryStreamSite site, List<BoundingBox> structureBoxes,
                                              boolean[] springMask, boolean[] dryMask,
                                              long seed, int x0, int z0, int minY, int maxY, BlockPos.MutableBlockPos pos) {
        int startX = Math.max(x0, site.minX());
        int endX = Math.min(x0 + 15, site.maxX());
        int startZ = Math.max(z0, site.minZ());
        int endZ = Math.min(z0 + 15, site.maxZ());

        for (int wz = startZ; wz <= endZ; wz++) {
            int lz = wz - z0;
            for (int wx = startX; wx <= endX; wx++) {
                byte kind = site.kindAt(wx, wz);
                if (kind == DRY_NONE) continue;
                int lx = wx - x0;
                int colIdx = lz * 16 + lx;
                if (springMask != null && springMask[colIdx]) continue;
                boolean isPuddle = kind == DRY_PUDDLE_WATER;
                if (nearStructure(structureBoxes, wx, wz, isPuddle ? STRUCTURE_MARGIN + 2 : STRUCTURE_MARGIN)) continue;

                ColumnBlocks col = columns[colIdx];
                TerrainEngine.Column tc = col.terrainColumn();
                int natH = tc.height();
                if (natH <= minY + 4 || natH >= maxY - 2 || tc.waterLevel() > natH) continue;

                dryMask[colIdx] = true;
                long h = TerrainNoise.hash(site.salt() ^ 0x5d17eL, wx, wz);
                double patch = 0.5 + 0.5 * TerrainNoise.simplex(site.salt() + 733L, wx, wz, 6.5);

                if (kind == DRY_PUDDLE_WATER) {
                    int wy = site.puddleWaterAt(wx, wz);
                    int bedY = site.surfaceYAt(wx, wz);
                    if (wy == NO_VALUE || bedY == NO_VALUE || bedY <= minY + 1 || wy >= maxY) continue;
                    // Waterproof base under puddle
                    for (int y = Math.max(minY, bedY - 2); y < bedY; y++) {
                        BlockState cur = chunk.getBlockState(pos.set(wx, y, wz));
                        if (cur.isAir() || !cur.getFluidState().isEmpty()) {
                            chunk.setBlockState(pos, col.rockAt(y), false);
                        }
                    }
                    BlockState puddleBed = patch > 0.52 ? MUD : (patch > 0.25 ? CLAY : GRAVEL);
                    chunk.setBlockState(pos.set(wx, bedY, wz), puddleBed, false);
                    chunk.setBlockState(pos.set(wx, wy, wz), STATIC_WATER, false);
                    int clearTop = Math.min(maxY, Math.max(natH, wy) + 1);
                    for (int y = wy + 1; y <= clearTop; y++) {
                        BlockState cur = chunk.getBlockState(pos.set(wx, y, wz));
                        if (!cur.isAir()) chunk.setBlockState(pos, AIR, false);
                    }
                } else if (kind == DRY_PUDDLE_RIM) {
                    int targetY = site.surfaceYAt(wx, wz) != NO_VALUE ? site.surfaceYAt(wx, wz) : natH;
                    targetY = Math.clamp(targetY, minY + 1, maxY);
                    if (targetY < natH) {
                        for (int y = targetY + 1; y <= natH; y++) {
                            chunk.setBlockState(pos.set(wx, y, wz), AIR, false);
                        }
                    } else if (targetY > natH) {
                        ensureSealedBank(chunk, col, wx, wz, natH, targetY, minY, pos);
                    }
                    chunk.setBlockState(pos.set(wx, targetY, wz), patch > 0.45 ? MUD : PACKED_MUD, false);
                } else if (kind == DRY_BED_CENTER || kind == DRY_BED_EDGE) {
                    int cut = site.cutAt(wx, wz);
                    int newY = Math.max(minY + 2, natH - cut);
                    for (int y = newY + 1; y <= natH; y++) {
                        BlockState cur = chunk.getBlockState(pos.set(wx, y, wz));
                        if (!cur.isAir() && cur.getFluidState().isEmpty()) {
                            chunk.setBlockState(pos, AIR, false);
                        }
                    }
                    BlockState bedMat = dryStreamBedBlock(terrain, tc, col, wx, newY, wz, site.arid(), kind == DRY_BED_CENTER, patch, h);
                    chunk.setBlockState(pos.set(wx, newY, wz), bedMat, false);
                    if (newY - 1 >= minY) {
                        BlockState belowCur = chunk.getBlockState(pos.set(wx, newY - 1, wz));
                        if (!belowCur.isAir() && belowCur.getFluidState().isEmpty()) {
                            BlockState under = bedMat.is(Blocks.SAND) ? SANDSTONE
                                : (bedMat.is(Blocks.RED_SAND) ? RED_SANDSTONE : col.subsoilBlock());
                            if (belowCur.is(Blocks.GRASS_BLOCK) || belowCur.is(Blocks.DIRT)) {
                                chunk.setBlockState(pos, under, false);
                            }
                        }
                    }
                } else if (kind == DRY_BANK) {
                    if (patch > 0.62 && isReplaceableSoil(chunk.getBlockState(pos.set(wx, natH, wz)))) {
                        BlockState bankMat = site.arid()
                            ? (tc.redSediments() > 0.5 ? PACKED_MUD : ((h & 1L) == 0L ? COARSE_DIRT : SAND))
                            : ((h & 3L) == 0L ? GRAVEL : COARSE_DIRT);
                        chunk.setBlockState(pos, bankMat, false);
                    }
                }
            }
        }
    }

    private static BlockState dryStreamBedBlock(TerrainEngine terrain, TerrainEngine.Column tc, ColumnBlocks col,
                                                int wx, int y, int wz, boolean arid, boolean center, double patch, long h) {
        BiomeKind b = tc.biome();
        if (b == BiomeKind.BADLANDS || b == BiomeKind.WOODED_BADLANDS || b == BiomeKind.BRYCE_HOODOOS) {
            if (center && patch > 0.62) return PACKED_MUD;
            if (patch > 0.36) return RED_SAND;
            return (h & 3L) == 0L ? TERRACOTTA : GRAVEL;
        }
        if (b == BiomeKind.DESERT) {
            if (center && patch > 0.66) return PACKED_MUD;
            if (patch > 0.38) return SAND;
            return (h & 2L) == 0L ? GRAVEL : SANDSTONE;
        }
        if (b == BiomeKind.SAVANNA || arid) {
            if (center && patch > 0.60) return GRAVEL;
            if (patch > 0.36) return PACKED_MUD;
            return (h & 1L) == 0L ? COARSE_DIRT : SAND;
        }
        // Temperate dry stream bed matching regional geological province
        TerrainEngine.GeologicalProvince prov = terrain.geologicalProvinceAt(wx, wz);
        if (center) {
            if (patch > 0.52) return GRAVEL;
            if (patch > 0.26) {
                return switch (prov) {
                    case BASALT_SHIELD, SLATE_HIGHLANDS -> (h & 1L) == 0L ? TUFF : ANDESITE;
                    case DOLOMITE_LIMESTONE -> (h & 1L) == 0L ? DIORITE : COBBLESTONE;
                    case RED_OROGEN -> (h & 1L) == 0L ? GRANITE : PACKED_MUD;
                    case ALPINE_GRANITE -> (h & 1L) == 0L ? COBBLESTONE : ANDESITE;
                };
            }
            return (h & 1L) == 0L ? SAND : COARSE_DIRT;
        }
        // Edge of dry stream bed
        if (patch > 0.58) return GRAVEL;
        if (patch > 0.28) return COARSE_DIRT;
        return (h & 3L) == 0L ? col.rockAt(y) : ROOTED_DIRT;
    }

    private static void applyGullyTerrain(ChunkAccess chunk, TerrainEngine terrain, ColumnBlocks[] columns,
                                          GullySite site, List<BoundingBox> structureBoxes,
                                          boolean[] springMask, boolean[] dryMask,
                                          long seed, int x0, int z0, int minY, int maxY, BlockPos.MutableBlockPos pos) {
        int startX = Math.max(x0, site.minX());
        int endX = Math.min(x0 + 15, site.maxX());
        int startZ = Math.max(z0, site.minZ());
        int endZ = Math.min(z0 + 15, site.maxZ());

        for (int wz = startZ; wz <= endZ; wz++) {
            int lz = wz - z0;
            for (int wx = startX; wx <= endX; wx++) {
                byte kind = site.kindAt(wx, wz);
                if (kind == GULLY_NONE) continue;
                int lx = wx - x0;
                int colIdx = lz * 16 + lx;
                if (springMask != null && springMask[colIdx]) continue;
                if (dryMask != null && dryMask[colIdx]) continue;
                if (nearStructure(structureBoxes, wx, wz, STRUCTURE_MARGIN)) continue;

                ColumnBlocks col = columns[colIdx];
                TerrainEngine.Column tc = col.terrainColumn();
                int natH = tc.height();
                if (natH <= minY + 4 || natH >= maxY - 2 || tc.waterLevel() > natH) continue;

                long h = TerrainNoise.hash(site.salt() ^ 0x3f2a9L, wx, wz);
                double patch = 0.5 + 0.5 * TerrainNoise.simplex(site.salt() + 761L, wx, wz, 5.0);

                if (kind == GULLY_RIM) {
                    if (patch > 0.64 && isReplaceableSoil(chunk.getBlockState(pos.set(wx, natH, wz)))) {
                        chunk.setBlockState(pos, (h & 1L) == 0L ? COARSE_DIRT : ROOTED_DIRT, false);
                    }
                    continue;
                }

                int cut = site.cutAt(wx, wz);
                if (cut <= 0) continue;
                int newY = Math.max(minY + 2, natH - cut);
                for (int y = newY + 1; y <= natH; y++) {
                    BlockState cur = chunk.getBlockState(pos.set(wx, y, wz));
                    if (!cur.isAir() && cur.getFluidState().isEmpty()) {
                        chunk.setBlockState(pos, AIR, false);
                    }
                }

                BlockState exposed = gullySurfaceBlock(tc, col, newY, cut, kind == GULLY_CORE, patch, h);
                chunk.setBlockState(pos.set(wx, newY, wz), exposed, false);
            }
        }
    }

    private static BlockState gullySurfaceBlock(TerrainEngine.Column tc, ColumnBlocks col, int y,
                                                int cut, boolean core, double patch, long h) {
        BiomeKind b = tc.biome();
        if (b == BiomeKind.BADLANDS || b == BiomeKind.WOODED_BADLANDS) {
            if (cut >= 2 || (core && patch > 0.45)) return (h & 1L) == 0L ? TERRACOTTA : PACKED_MUD;
            return patch > 0.5 ? RED_SAND : COARSE_DIRT;
        }
        if (b == BiomeKind.SAVANNA) {
            if (cut >= 2 && patch > 0.42) return col.rockAt(y);
            return patch > 0.55 ? GRAVEL : (patch > 0.25 ? COARSE_DIRT : PACKED_MUD);
        }
        // Natural soil -> gravel -> local bedrock exposure as runoff cuts deeper
        if (cut >= 2 && (patch > 0.42 || tc.weatheredSlope() > 0.26)) {
            return patch > 0.68 ? col.rockAt(y) : ((h & 2L) == 0L ? GRAVEL : COBBLESTONE);
        }
        if (core && patch > 0.55) return GRAVEL;
        return (h & 1L) == 0L ? COARSE_DIRT : ROOTED_DIRT;
    }

    // =========================================================================
    // STAGE 2: FEATURES / SURFACE FLORA, MOSSY BOULDERS & PEBBLES
    // =========================================================================

    public static void decorateSurface(ChunkAccess chunk, TerrainEngine terrain, long seed,
                                       List<BoundingBox> structureBoxes) {
        Microgeomorphology micro = terrain.microgeomorphology();
        if (!micro.enabled()) return;

        int x0 = chunk.getPos().getMinBlockX();
        int z0 = chunk.getPos().getMinBlockZ();
        List<SpringSite> springs = micro.springsForChunk(x0, z0);
        List<DryStreamSite> dryStreams = micro.dryStreamsForChunk(x0, z0);
        List<GullySite> gullies = micro.gulliesForChunk(x0, z0);
        if (springs.isEmpty() && dryStreams.isEmpty() && gullies.isEmpty()) return;

        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        int minY = chunk.getMinBuildHeight() + 3;
        int maxY = (chunk.getMaxBuildHeight() - 1) - 4;

        for (int i = 0; i < springs.size(); i++) {
            decorateSpringSurface(chunk, terrain, springs.get(i), structureBoxes, seed, x0, z0, minY, maxY, pos);
        }
        for (int i = 0; i < dryStreams.size(); i++) {
            decorateDryStreamSurface(chunk, terrain, dryStreams.get(i), structureBoxes, seed, x0, z0, minY, maxY, pos);
        }
        for (int i = 0; i < gullies.size(); i++) {
            decorateGullySurface(chunk, terrain, gullies.get(i), structureBoxes, seed, x0, z0, minY, maxY, pos);
        }
    }

    private static void decorateSpringSurface(ChunkAccess chunk, TerrainEngine terrain, SpringSite site,
                                              List<BoundingBox> structureBoxes, long seed, int x0, int z0,
                                              int minY, int maxY, BlockPos.MutableBlockPos pos) {
        int startX = Math.max(x0, site.minX());
        int endX = Math.min(x0 + 15, site.maxX());
        int startZ = Math.max(z0, site.minZ());
        int endZ = Math.min(z0 + 15, site.maxZ());

        for (int wz = startZ; wz <= endZ; wz++) {
            for (int wx = startX; wx <= endX; wx++) {
                byte kind = site.kindAt(wx, wz);
                if (kind == SPRING_NONE) continue;
                boolean isWater = kind == SPRING_HEAD_WATER || kind == SPRING_RILL_WATER || kind == SPRING_POND_WATER;
                if (nearStructure(structureBoxes, wx, wz, isWater ? STRUCTURE_MARGIN + 2 : STRUCTURE_MARGIN)) continue;

                byte acc = site.accentAt(wx, wz);
                long h = TerrainNoise.hash(site.salt() ^ 0x82b1dL, wx, wz);
                TerrainEngine.Column col = terrain.sample(wx, wz);

                if (kind == SPRING_HEAD_WATER || kind == SPRING_RILL_WATER || kind == SPRING_POND_WATER) {
                    int wy = site.waterYAt(wx, wz);
                    int bedY = site.surfaceYAt(wx, wz);
                    if (wy == NO_VALUE || bedY == NO_VALUE || wy >= maxY - 3) continue;
                    BlockState waterAtTop = chunk.getBlockState(pos.set(wx, wy, wz));
                    if (!waterAtTop.is(Blocks.WATER)) continue;

                    if (acc == ACCENT_RIVER_PEBBLES_WET && wy - bedY == 1) {
                        int cnt = 1 + (int) (TerrainNoise.unit(TerrainNoise.mix(h + 1)) * 3.5);
                        chunk.setBlockState(pos.set(wx, wy, wz), ClutterBlocks.RIVER_PEBBLES.withCount(cnt, true), false);
                    } else if (acc == ACCENT_REED && wy - bedY == 1 && waterAtTop == STATIC_WATER) {
                        int age = 1 + (int) ((h >>> 4) & 1L); // 2 or 3 blocks tall
                        if (canPlaceAirColumn(chunk, wx, wy + 1, wz, age, pos)) {
                            Block plant = (h & 3L) == 0L ? WetlandBlocks.CATTAIL : WetlandBlocks.REED;
                            int style = WetlandBlocks.reedStyle(wx, wz);
                            int count = 1 + (int) ((h >>> 8) & 1L);
                            for (int dy = 0; dy <= age; dy++) {
                                chunk.setBlockState(pos.set(wx, wy + dy, wz),
                                    WetlandBlocks.reedSegment(plant, age, dy, count, style), false);
                            }
                        }
                    } else if (acc == ACCENT_LILY_PAD && waterAtTop == STATIC_WATER) {
                        if (chunk.getBlockState(pos.set(wx, wy + 1, wz)).isAir()) {
                            BlockState lily = (h & 3L) == 0L
                                ? WetlandBlocks.BLOOMING_LILY_PAD.defaultBlockState()
                                : Blocks.LILY_PAD.defaultBlockState();
                            chunk.setBlockState(pos, lily, false);
                        }
                    }
                    continue;
                }

                // Dry shore / rocky niche / moist margin
                int expectedY = site.surfaceYAt(wx, wz) != NO_VALUE ? site.surfaceYAt(wx, wz) : col.height();
                int groundY = findSolidSurfaceNear(chunk, wx, expectedY, wz, minY, maxY, pos);
                if (groundY < minY || groundY >= maxY - 2) continue;

                BlockState ground = chunk.getBlockState(pos.set(wx, groundY, wz));
                BlockState above = chunk.getBlockState(pos.set(wx, groundY + 1, wz));
                if (!above.isAir() && !isSoftPlant(above)) continue;

                // Spaced mossy boulders & mossy pebbles (deliberately sparse per user's instruction)
                if (acc == ACCENT_MOSSY_BOULDER_SMALL || acc == ACCENT_MOSSY_BOULDER_TALL) {
                    if (site.hasWillow() && Math.abs(wx - site.willowX()) <= 2 && Math.abs(wz - site.willowZ()) <= 2) {
                        continue;
                    }
                    BlockState boulderMat = (h & 3L) == 0L ? ANDESITE : MOSSY_COBBLE;
                    chunk.setBlockState(pos.set(wx, groundY + 1, wz), boulderMat, false);
                    if (acc == ACCENT_MOSSY_BOULDER_TALL && groundY + 2 < maxY
                        && chunk.getBlockState(pos.set(wx, groundY + 2, wz)).isAir()) {
                        chunk.setBlockState(pos, (h & 1L) == 0L ? MOSSY_COBBLE_SLAB : MOSS_CARPET, false);
                    } else if ((h & 1L) == 0L && groundY + 2 < maxY
                        && chunk.getBlockState(pos.set(wx, groundY + 2, wz)).isAir()) {
                        chunk.setBlockState(pos, MOSS_CARPET, false);
                    }
                    continue;
                }
                if (acc == ACCENT_MOSSY_PEBBLES) {
                    if (above.isAir() || isSoftPlant(above)) {
                        int cnt = 1 + (int) (TerrainNoise.unit(TerrainNoise.mix(h + 7)) * 3.5);
                        chunk.setBlockState(pos.set(wx, groundY + 1, wz), ClutterBlocks.MOSSY_PEBBLES.withCount(cnt, false), false);
                    }
                    continue;
                }

                // Biome-matched moist bank flora (clean & light, never overgrown clutter)
                if (!above.isAir()) continue;
                if (!isSoilForFlora(ground)) continue;
                double roll = TerrainNoise.unit(TerrainNoise.mix(h + 19));
                double vegRate = kind == SPRING_WET_BANK ? 0.28 : 0.16;
                if (roll >= vegRate) continue;

                BlockState flora = pickSpringFlora(col, ground, h);
                if (flora != null) {
                    chunk.setBlockState(pos.set(wx, groundY + 1, wz), flora, false);
                }
            }
        }
    }

    private static BlockState pickSpringFlora(TerrainEngine.Column col, BlockState ground, long h) {
        double r = TerrainNoise.unit(TerrainNoise.mix(h + 41));
        BiomeKind b = col.biome();
        if (b == BiomeKind.TAIGA || b == BiomeKind.OLD_GROWTH_PINE_TAIGA || b == BiomeKind.GROVE
            || b == BiomeKind.SHIELD || b == BiomeKind.LARCH_WOODLAND) {
            if (r < 0.45) return Blocks.FERN.defaultBlockState();
            if (r < 0.68) return MOSS_CARPET;
            if (r < 0.78 && ground.is(Blocks.GRASS_BLOCK)) return Blocks.SWEET_BERRY_BUSH.defaultBlockState();
            return Blocks.SHORT_GRASS.defaultBlockState();
        }
        if (b == BiomeKind.DARK_FOREST || b == BiomeKind.ALDER_CARR || b == BiomeKind.SWAMP) {
            if (r < 0.42) return Blocks.FERN.defaultBlockState();
            if (r < 0.65) return MOSS_CARPET;
            if (r < 0.74) return Blocks.BROWN_MUSHROOM.defaultBlockState();
            if (r < 0.84 && col.temperature() > 0.0) return Blocks.FERN.defaultBlockState();
            return Blocks.SHORT_GRASS.defaultBlockState();
        }
        if (b == BiomeKind.JUNGLE || b == BiomeKind.BAMBOO_JUNGLE) {
            if (r < 0.55) return Blocks.FERN.defaultBlockState();
            if (r < 0.80) return MOSS_CARPET;
            return Blocks.SHORT_GRASS.defaultBlockState();
        }
        // Temperate forest, meadow, plains, cherry grove, yosemite
        if (r < 0.36) return Blocks.FERN.defaultBlockState();
        if (r < 0.56) return Blocks.SHORT_GRASS.defaultBlockState();
        if (r < 0.74) return MOSS_CARPET;
        if (r < 0.86 && ground.is(Blocks.GRASS_BLOCK)) {
            return (h & 1L) == 0L ? Blocks.LILY_OF_THE_VALLEY.defaultBlockState() : Blocks.BLUE_ORCHID.defaultBlockState();
        }
        if (r < 0.92 && col.temperature() > 0.05) return Blocks.FERN.defaultBlockState();
        return Blocks.SHORT_GRASS.defaultBlockState();
    }

    private static void decorateDryStreamSurface(ChunkAccess chunk, TerrainEngine terrain, DryStreamSite site,
                                                 List<BoundingBox> structureBoxes, long seed, int x0, int z0,
                                                 int minY, int maxY, BlockPos.MutableBlockPos pos) {
        int startX = Math.max(x0, site.minX());
        int endX = Math.min(x0 + 15, site.maxX());
        int startZ = Math.max(z0, site.minZ());
        int endZ = Math.min(z0 + 15, site.maxZ());

        for (int wz = startZ; wz <= endZ; wz++) {
            for (int wx = startX; wx <= endX; wx++) {
                byte kind = site.kindAt(wx, wz);
                if (kind == DRY_NONE || kind == DRY_PUDDLE_WATER) continue;
                if (nearStructure(structureBoxes, wx, wz, STRUCTURE_MARGIN)) continue;

                TerrainEngine.Column col = terrain.sample(wx, wz);
                int expectedY = site.surfaceYAt(wx, wz) != NO_VALUE ? site.surfaceYAt(wx, wz) : col.height();
                int groundY = findSolidSurfaceNear(chunk, wx, expectedY, wz, minY, maxY, pos);
                if (groundY < minY || groundY >= maxY - 2) continue;

                BlockState ground = chunk.getBlockState(pos.set(wx, groundY, wz));
                BlockState above = chunk.getBlockState(pos.set(wx, groundY + 1, wz));
                if (!above.isAir()) continue;

                long h = TerrainNoise.hash(site.salt() ^ 0x93f2aL, wx, wz);
                double roll = TerrainNoise.unit(h);
                double clump = 0.5 + 0.5 * TerrainNoise.simplex(site.salt() + 811L, wx, wz, 7.5);

                if (kind == DRY_BED_CENTER || kind == DRY_BED_EDGE) {
                    // Sparse geology-matched stream stones & flood-washed twigs on dry bed
                    if (clump > 0.45 && roll < 0.095) {
                        GroundClutterBlock pebble = dryPebbleFor(terrain, col, wx, wz, site.arid());
                        int cnt = 1 + (int) (TerrainNoise.unit(TerrainNoise.mix(h + 5)) * 4.5);
                        chunk.setBlockState(pos.set(wx, groundY + 1, wz), pebble.withCount(cnt, false), false);
                    } else if (kind == DRY_BED_EDGE && clump > 0.60 && roll >= 0.095 && roll < 0.145) {
                        int cnt = 1 + (int) (TerrainNoise.unit(TerrainNoise.mix(h + 9)) * 2.5);
                        chunk.setBlockState(pos.set(wx, groundY + 1, wz), ClutterBlocks.FALLEN_TWIGS.withCount(cnt, false), false);
                    }
                } else if (kind == DRY_PUDDLE_RIM) {
                    if (roll < 0.34 && (ground.is(Blocks.MUD) || ground.is(Blocks.PACKED_MUD) || isSoilForFlora(ground))) {
                        BlockState flora = site.arid()
                            ? (roll < 0.18 ? Blocks.DEAD_BUSH.defaultBlockState() : Blocks.DEAD_BUSH.defaultBlockState())
                            : (roll < 0.22 ? Blocks.SHORT_GRASS.defaultBlockState() : Blocks.FERN.defaultBlockState());
                        if (canHostPlant(ground, flora)) {
                            chunk.setBlockState(pos.set(wx, groundY + 1, wz), flora, false);
                        }
                    }
                } else if (kind == DRY_BANK) {
                    // Uneven, clumped bankside vegetation along the dry wash
                    if (clump < 0.52) continue;
                    if (roll < 0.22) {
                        BlockState flora = pickDryBankFlora(col, ground, site.arid(), h);
                        if (flora != null && canHostPlant(ground, flora)) {
                            chunk.setBlockState(pos.set(wx, groundY + 1, wz), flora, false);
                        }
                    } else if (roll < 0.265) {
                        int cnt = 1 + (int) (TerrainNoise.unit(TerrainNoise.mix(h + 15)) * 2.4);
                        chunk.setBlockState(pos.set(wx, groundY + 1, wz), ClutterBlocks.FALLEN_TWIGS.withCount(cnt, false), false);
                    }
                }
            }
        }
    }

    private static BlockState pickDryBankFlora(TerrainEngine.Column col, BlockState ground, boolean arid, long h) {
        double r = TerrainNoise.unit(TerrainNoise.mix(h + 23));
        if (arid) {
            if (r < 0.52) return Blocks.DEAD_BUSH.defaultBlockState();
            if (r < 0.78) return Blocks.DEAD_BUSH.defaultBlockState();
            return Blocks.DEAD_BUSH.defaultBlockState();
        }
        if (r < 0.42) return Blocks.DEAD_BUSH.defaultBlockState();
        if (r < 0.74) return Blocks.SHORT_GRASS.defaultBlockState();
        if (r < 0.90) return Blocks.FERN.defaultBlockState();
        return Blocks.SHORT_GRASS.defaultBlockState();
    }

    private static void decorateGullySurface(ChunkAccess chunk, TerrainEngine terrain, GullySite site,
                                             List<BoundingBox> structureBoxes, long seed, int x0, int z0,
                                             int minY, int maxY, BlockPos.MutableBlockPos pos) {
        int startX = Math.max(x0, site.minX());
        int endX = Math.min(x0 + 15, site.maxX());
        int startZ = Math.max(z0, site.minZ());
        int endZ = Math.min(z0 + 15, site.maxZ());

        for (int wz = startZ; wz <= endZ; wz++) {
            for (int wx = startX; wx <= endX; wx++) {
                byte kind = site.kindAt(wx, wz);
                if (kind == GULLY_NONE) continue;
                if (nearStructure(structureBoxes, wx, wz, STRUCTURE_MARGIN)) continue;

                TerrainEngine.Column col = terrain.sample(wx, wz);
                int expectedY = col.height() - site.cutAt(wx, wz);
                int groundY = findSolidSurfaceNear(chunk, wx, expectedY, wz, minY, maxY, pos);
                if (groundY < minY || groundY >= maxY - 2) continue;

                BlockState ground = chunk.getBlockState(pos.set(wx, groundY, wz));
                BlockState above = chunk.getBlockState(pos.set(wx, groundY + 1, wz));
                if (!above.isAir()) continue;

                long h = TerrainNoise.hash(site.salt() ^ 0x41c7bL, wx, wz);
                double roll = TerrainNoise.unit(h);
                if (kind == GULLY_CORE || kind == GULLY_BANK) {
                    if (roll < 0.085) {
                        boolean arid = col.biome() == BiomeKind.BADLANDS || col.biome() == BiomeKind.WOODED_BADLANDS
                            || col.biome() == BiomeKind.SAVANNA;
                        GroundClutterBlock pebble = dryPebbleFor(terrain, col, wx, wz, arid);
                        int cnt = 1 + (int) (TerrainNoise.unit(TerrainNoise.mix(h + 11)) * 3.8);
                        chunk.setBlockState(pos.set(wx, groundY + 1, wz), pebble.withCount(cnt, false), false);
                    }
                } else if (kind == GULLY_RIM && roll < 0.09 && isSoilForFlora(ground)) {
                    BlockState rimFlora = (h & 1L) == 0L
                        ? Blocks.DEAD_BUSH.defaultBlockState()
                        : ClutterBlocks.FALLEN_TWIGS.withCount(1 + (int) ((h >>> 4) & 1L), false);
                    chunk.setBlockState(pos.set(wx, groundY + 1, wz), rimFlora, false);
                }
            }
        }
    }

    // =========================================================================
    // SHARED HELPERS
    // =========================================================================

    private static GroundClutterBlock dryPebbleFor(TerrainEngine terrain, TerrainEngine.Column col,
                                                   int wx, int wz, boolean arid) {
        if (arid || col.biome() == BiomeKind.DESERT || col.biome() == BiomeKind.BADLANDS
            || col.biome() == BiomeKind.WOODED_BADLANDS || col.biome() == BiomeKind.BRYCE_HOODOOS) {
            return ClutterBlocks.SANDSTONE_PEBBLES;
        }
        TerrainEngine.GeologicalProvince prov = terrain.geologicalProvinceAt(wx, wz);
        if (prov == TerrainEngine.GeologicalProvince.BASALT_SHIELD
            || prov == TerrainEngine.GeologicalProvince.SLATE_HIGHLANDS) {
            return ClutterBlocks.DEEPSLATE_PEBBLES;
        }
        return col.humidity() > 0.15 ? ClutterBlocks.RIVER_PEBBLES : ClutterBlocks.STONE_PEBBLES;
    }

    private static int findSolidSurfaceNear(ChunkAccess chunk, int wx, int expectedY, int wz,
                                            int minY, int maxY, BlockPos.MutableBlockPos pos) {
        int lo = Math.max(minY, expectedY - 2);
        int hi = Math.min(maxY, expectedY + 2);
        for (int y = hi; y >= lo; y--) {
            BlockState s = chunk.getBlockState(pos.set(wx, y, wz));
            if (s.isAir() || !s.getFluidState().isEmpty() || isSoftPlant(s)) continue;
            if (s.isCollisionShapeFullBlock(chunk, pos)) return y;
        }
        return minY - 1;
    }

    private static boolean canPlaceAirColumn(ChunkAccess chunk, int wx, int startY, int wz, int count,
                                             BlockPos.MutableBlockPos pos) {
        for (int i = 0; i < count; i++) {
            if (!chunk.getBlockState(pos.set(wx, startY + i, wz)).isAir()) return false;
        }
        return true;
    }

    private static boolean isReplaceableSoil(BlockState s) {
        return s.is(Blocks.GRASS_BLOCK) || s.is(Blocks.DIRT) || s.is(Blocks.PODZOL)
            || s.is(Blocks.COARSE_DIRT) || s.is(Blocks.ROOTED_DIRT) || s.is(Blocks.SAND)
            || s.is(Blocks.RED_SAND);
    }

    private static boolean isSoilForFlora(BlockState s) {
        return s.is(Blocks.GRASS_BLOCK) || s.is(Blocks.DIRT) || s.is(Blocks.MOSS_BLOCK)
            || s.is(Blocks.PODZOL) || s.is(Blocks.COARSE_DIRT) || s.is(Blocks.ROOTED_DIRT)
            || s.is(Blocks.MUD);
    }

    private static boolean canHostPlant(BlockState ground, BlockState flora) {
        if (flora.is(Blocks.DEAD_BUSH) || flora.is(Blocks.DEAD_BUSH) || flora.is(Blocks.DEAD_BUSH)) {
            return isSoilForFlora(ground) || ground.is(Blocks.SAND) || ground.is(Blocks.RED_SAND)
                || ground.is(Blocks.TERRACOTTA) || ground.is(Blocks.PACKED_MUD);
        }
        return isSoilForFlora(ground);
    }

    private static boolean isSoftPlant(BlockState s) {
        return s.is(Blocks.SHORT_GRASS) || s.is(Blocks.TALL_GRASS) || s.is(Blocks.FERN)
            || s.is(Blocks.DEAD_BUSH) || s.is(Blocks.DEAD_BUSH)
            || s.is(Blocks.DEAD_BUSH) || s.is(Blocks.SNOW) || s.is(Blocks.MOSS_CARPET)
            || s.getBlock() instanceof GroundClutterBlock;
    }

    private static List<BoundingBox> collectNoiseStructureBoxes(ChunkAccess chunk, StructureManager structures) {
        if (structures == null) return List.of();
        ChunkPos pos = chunk.getPos();
        List<StructureStart> starts = structures.startsForStructure(
            pos, s -> s.step() == GenerationStep.Decoration.SURFACE_STRUCTURES);
        if (starts.isEmpty()) return List.of();
        Set<StructureStart> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        List<BoundingBox> boxes = List.of();
        for (int i = 0; i < starts.size(); i++) {
            StructureStart start = starts.get(i);
            if (!start.isValid() || !seen.add(start)) continue;
            for (StructurePiece piece : start.getPieces()) {
                if (boxes.isEmpty()) boxes = new ArrayList<>(8);
                boxes.add(piece.getBoundingBox());
            }
        }
        return boxes;
    }

    private static boolean nearStructure(List<BoundingBox> boxes, int wx, int wz, int margin) {
        if (boxes.isEmpty()) return false;
        for (int i = 0; i < boxes.size(); i++) {
            BoundingBox b = boxes.get(i);
            if (wx >= b.minX() - margin && wx <= b.maxX() + margin
                && wz >= b.minZ() - margin && wz <= b.maxZ() + margin) {
                return true;
            }
        }
        return false;
    }
}
