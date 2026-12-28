package dev.stratafront.world;

import dev.stratafront.terrain.TerrainEngine;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;
import net.minecraft.core.BlockPos.MutableBlockPos;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.PoolElementStructurePiece;
import net.minecraft.world.level.levelgen.structure.StructurePiece;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import net.minecraft.world.level.levelgen.structure.TerrainAdjustment;
import net.minecraft.world.level.levelgen.structure.pools.JigsawJunction;
import net.minecraft.world.level.levelgen.structure.pools.StructureTemplatePool.Projection;

final class StructureTerrainIntegration {
    private static final int CHECK_MARGIN = 12;
    private static final double THIN_RADIUS = 7.0;
    private static final double BOX_RADIUS = 9.0;
    private static final double JUNCTION_RADIUS = 5.5;

    private StructureTerrainIntegration() {
    }

    static void apply(
        ChunkAccess chunk, TerrainEngine terrain, ColumnBlocks[] columns, StructureManager structures, WorldGenRegion region, long seed, int x0, int z0
    ) {
        if (structures != null) {
            ChunkPos chunkPos = chunk.getPos();
            List<StructureStart> found = StrataGenerator.safeStartsForStructure(
                region, chunk, structures, chunkPos.x(), chunkPos.z(), s -> s.terrainAdaptation() != TerrainAdjustment.NONE);
            if (terrain.settings().oceanReworkEnabled() && region != null && Level.OVERWORLD.equals(region.getLevel().dimension())) {
                OceanStructureGeology.apply(chunk, columns, structures, region, found, seed, x0, z0);
            }

            if (!found.isEmpty()) {
                Set<StructureStart> seenStarts = Collections.newSetFromMap(new IdentityHashMap<>());
                List<StructureStart> starts = new ArrayList<>(found.size());

                for (StructureStart start : found) {
                    if (start.isValid() && seenStarts.add(start)) {
                        starts.add(start);
                    }
                }
                if (starts.size() > 1) {
                    starts.sort(
                        Comparator.comparingInt((StructureStart s) -> s.getChunkPos().x())
                            .thenComparingInt(s -> s.getChunkPos().z())
                            .thenComparingInt(s -> s.getBoundingBox().minX())
                            .thenComparingInt(s -> s.getBoundingBox().minY())
                            .thenComparingInt(s -> s.getBoundingBox().minZ())
                            .thenComparingInt(s -> s.getBoundingBox().maxX())
                            .thenComparingInt(s -> s.getBoundingBox().maxY())
                            .thenComparingInt(s -> s.getBoundingBox().maxZ())
                    );
                }

                if (!starts.isEmpty()) {
                    List<StructureTerrainIntegration.RigidPiece> beardPieces = null;
                    List<StructureTerrainIntegration.RigidPiece> buryPieces = null;
                    List<JigsawJunction> junctions = null;

                    var structReg = region != null ? region.registryAccess().lookup(net.minecraft.core.registries.Registries.STRUCTURE).orElse(null) : null;
                    for (StructureStart start : starts) {
                        TerrainAdjustment adj = start.getStructure().terrainAdaptation();
                        var structId = structReg != null ? structReg.getKey(start.getStructure()) : null;
                        boolean isVillage = structId != null && structId.getPath().startsWith("village");
                        if (adj != TerrainAdjustment.NONE) {
                            for (StructurePiece piece : start.getPieces()) {
                                if (piece.isCloseToChunk(chunkPos, 12)) {
                                    if (piece instanceof PoolElementStructurePiece pool) {
                                        if (pool.getElement().getProjection() == Projection.RIGID) {
                                            int groundY = pool.getBoundingBox().minY() + pool.getGroundLevelDelta();
                                            if (adj != TerrainAdjustment.BEARD_THIN && adj != TerrainAdjustment.BEARD_BOX) {
                                                if (buryPieces == null) {
                                                    buryPieces = new ArrayList<>(4);
                                                }

                                                buryPieces.add(new StructureTerrainIntegration.RigidPiece(pool.getBoundingBox(), groundY, adj, isVillage));
                                            } else {
                                                if (beardPieces == null) {
                                                    beardPieces = new ArrayList<>(8);
                                                }

                                                beardPieces.add(new StructureTerrainIntegration.RigidPiece(pool.getBoundingBox(), groundY, adj, isVillage));
                                            }
                                        }

                                        for (JigsawJunction j : pool.getJunctions()) {
                                            int jx = j.getSourceX();
                                            int jz = j.getSourceZ();
                                            if (jx >= x0 - 12 && jx <= x0 + 15 + 12 && jz >= z0 - 12 && jz <= z0 + 15 + 12) {
                                                if (junctions == null) {
                                                    junctions = new ArrayList<>(4);
                                                }

                                                junctions.add(j);
                                            }
                                        }
                                    } else {
                                        int groundY = piece.getBoundingBox().minY();
                                        if (adj != TerrainAdjustment.BEARD_THIN && adj != TerrainAdjustment.BEARD_BOX) {
                                            if (buryPieces == null) {
                                                buryPieces = new ArrayList<>(4);
                                            }

                                            buryPieces.add(new StructureTerrainIntegration.RigidPiece(piece.getBoundingBox(), groundY, adj, isVillage));
                                        } else {
                                            if (beardPieces == null) {
                                                beardPieces = new ArrayList<>(4);
                                            }

                                            beardPieces.add(new StructureTerrainIntegration.RigidPiece(piece.getBoundingBox(), groundY, adj, isVillage));
                                        }
                                    }
                                }
                            }
                        }
                    }

                    MutableBlockPos pos = new MutableBlockPos();
                    int minY = chunk.getMinY() + 6;
                    int maxY = chunk.getMaxY() - 6;
                    if (beardPieces != null || junctions != null) {
                        applySurfaceGrading(chunk, columns, beardPieces, junctions, seed, x0, z0, minY, maxY, pos);
                    }

                    if (buryPieces != null) {
                        applyUndergroundBury(chunk, columns, buryPieces, x0, z0, minY, maxY, pos);
                    }
                }
            }
        }
    }

    private static void applySurfaceGrading(
        ChunkAccess chunk,
        ColumnBlocks[] columns,
        List<StructureTerrainIntegration.RigidPiece> pieces,
        List<JigsawJunction> junctions,
        long seed,
        int x0,
        int z0,
        int minY,
        int maxY,
        MutableBlockPos pos
    ) {
        BlockState air = Blocks.AIR.defaultBlockState();

        for (int lz = 0; lz < 16; lz++) {
            int bz = z0 + lz;

            for (int lx = 0; lx < 16; lx++) {
                int bx = x0 + lx;
                ColumnBlocks col = columns[lz * 16 + lx];
                TerrainEngine.Column tc = col.terrainColumn();
                int origH = tc.height();
                boolean deepWater = tc.waterLevel() > origH + 1;
                double jitter = ((mix(seed ^ bx * 341873128712L ^ bz * 132897987541L) & 1023L) / 1023.0 - 0.5) * 0.7;
                double maxWeight = 0.0;
                double weightedTarget = 0.0;
                double weightSum = 0.0;
                boolean insideFootprint = false;
                boolean allowCut = false;
                boolean villageRim = false;
                boolean villageCorner = false;
                boolean nearJunctionRoad = false;
                if (pieces != null) {
                    for (int i = 0; i < pieces.size(); i++) {
                        StructureTerrainIntegration.RigidPiece p = pieces.get(i);
                        BoundingBox b = p.box();
                        if (p.groundY() >= origH - 22) {
                            double dx = Math.max(0, Math.max(b.minX() - bx, bx - b.maxX()));
                            double dz = Math.max(0, Math.max(b.minZ() - bz, bz - b.maxZ()));
                            double radius = p.adjustment() == TerrainAdjustment.BEARD_BOX ? 9.0 : 7.0;
                            if (!(dx > radius + 1.0) && !(dz > radius + 1.0)) {
                                double dist = Math.hypot(dx, dz);
                                if (dist == 0.0) {
                                    insideFootprint = true;
                                    allowCut = true;
                                }
                                if (p.village() && dist > 0.0 && dist <= 2.3) {
                                    villageRim = true;
                                    if (dx >= 1.0 && dz >= 1.0) {
                                        villageCorner = true;
                                    }
                                }

                                if (!deepWater || !(dist > 1.0)) {
                                    double effDist = Math.max(0.0, dist + (dist > 0.0 ? jitter : 0.0));
                                    if (!(effDist >= radius)) {
                                        double target = p.groundY() - 1.0;
                                        double effectiveRadius = origH > target ? radius * 0.78 : radius;
                                        if (!(effDist >= effectiveRadius)) {
                                            double w = smoothstep(1.0 - effDist / effectiveRadius);
                                            if (origH > target) {
                                                allowCut = true;
                                            }

                                            double contribution = w * w + 0.05 * w;
                                            weightedTarget += target * contribution;
                                            weightSum += contribution;
                                            if (w > maxWeight) {
                                                maxWeight = w;
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                if (junctions != null && !deepWater) {
                    for (int i = 0; i < junctions.size(); i++) {
                        JigsawJunction j = junctions.get(i);
                        double dist = Math.hypot(bx - j.getSourceX(), bz - j.getSourceZ());
                        if (dist < 3.6) {
                            nearJunctionRoad = true;
                        }
                        double effDist = Math.max(0.0, dist + jitter * 0.6);
                        if (!(effDist >= 5.5)) {
                            double w = smoothstep(1.0 - effDist / 5.5) * 0.85;
                            double target = j.getSourceGroundY() - 1.0;
                            double contribution = w * w + 0.05 * w;
                            weightedTarget += target * contribution;
                            weightSum += contribution;
                            if (w > maxWeight) {
                                maxWeight = w;
                            }
                        }
                    }
                }

                if (!(maxWeight <= 0.01) && !(weightSum <= 0.0)) {
                    double combinedTarget = weightedTarget / weightSum;
                    double blended = origH + (combinedTarget - origH) * maxWeight;
                    int newH = (int)Math.round(blended);
                    if (insideFootprint) {
                        newH = (int)Math.round(combinedTarget);
                    }

                    if (newH != origH) {
                        newH = Math.clamp(newH, Math.max(minY, origH - 12), Math.min(maxY, origH + 16));
                        if (newH >= origH || allowCut) {
                            BlockState surf = col.surfaceBlock();
                            BlockState sub = col.subsoilBlock();
                            int soilDepth = Math.max(2, col.soilDepthBlocks());
                            if (newH > origH) {
                                boolean buildRetainingWall = villageRim && !nearJunctionRoad && (newH - origH >= 3);
                                if (buildRetainingWall) {
                                    buildVillageRetainingColumn(chunk, tc.biome(), bx, bz, origH, newH, villageCorner, seed, pos);
                                } else {
                                    if (origH >= minY && chunk.getBlockState(pos.set(bx, origH, bz)).is(Blocks.GRASS_BLOCK)) {
                                        chunk.setBlockState(pos, sub, 0);
                                    }

                                    for (int y = origH + 1; y < newH; y++) {
                                        BlockState fill = newH - y <= soilDepth ? sub : col.rockAt(y);
                                        chunk.setBlockState(pos.set(bx, y, bz), fill, 0);
                                    }

                                    chunk.setBlockState(pos.set(bx, newH, bz), surf, 0);
                                }
                            } else {
                                for (int y = origH; y > newH; y--) {
                                    BlockState existing = chunk.getBlockState(pos.set(bx, y, bz));
                                    if (!existing.getFluidState().isEmpty()) {
                                        break;
                                    }

                                    chunk.setBlockState(pos, air, 0);
                                }

                                chunk.setBlockState(pos.set(bx, newH, bz), surf, 0);

                                for (int y = newH - 1; y >= Math.max(minY, newH - soilDepth); y--) {
                                    BlockState existing = chunk.getBlockState(pos.set(bx, y, bz));
                                    if (existing.isAir() || !existing.getFluidState().isEmpty()) {
                                        break;
                                    }

                                    chunk.setBlockState(pos, sub, 0);
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    private static void applyUndergroundBury(
        ChunkAccess chunk, ColumnBlocks[] columns, List<StructureTerrainIntegration.RigidPiece> pieces, int x0, int z0, int minY, int maxY, MutableBlockPos pos
    ) {
        for (int lz = 0; lz < 16; lz++) {
            int bz = z0 + lz;

            for (int lx = 0; lx < 16; lx++) {
                int bx = x0 + lx;
                ColumnBlocks col = columns[lz * 16 + lx];
                int maxFillY = Math.min(maxY, col.terrainColumn().height() - 3);

                for (int i = 0; i < pieces.size(); i++) {
                    StructureTerrainIntegration.RigidPiece p = pieces.get(i);
                    int pad = p.adjustment() == TerrainAdjustment.ENCAPSULATE ? 2 : 3;
                    BoundingBox b = p.box();
                    if (bx >= b.minX() - pad && bx <= b.maxX() + pad && bz >= b.minZ() - pad && bz <= b.maxZ() + pad) {
                        int yStart = Math.max(minY, b.minY() - pad);
                        int yEnd = Math.min(maxFillY, b.maxY() + pad);

                        for (int y = yStart; y <= yEnd; y++) {
                            BlockState cur = chunk.getBlockState(pos.set(bx, y, bz));
                            if (cur.isAir()) {
                                chunk.setBlockState(pos, col.rockAt(y), 0);
                            }
                        }
                    }
                }
            }
        }
    }

    private static double smoothstep(double t) {
        double c = Math.clamp(t, 0.0, 1.0);
        return c * c * (3.0 - 2.0 * c);
    }

    private static long mix(long z) {
        z = (z ^ z >>> 30) * -4658895280553007687L;
        z = (z ^ z >>> 27) * -7723592293110705685L;
        return z ^ z >>> 31;
    }

    private static void buildVillageRetainingColumn(
        ChunkAccess chunk,
        dev.stratafront.terrain.BiomeKind biome,
        int bx,
        int bz,
        int origH,
        int newH,
        boolean cornerButtress,
        long seed,
        MutableBlockPos pos
    ) {
        BlockState wallPrimary;
        BlockState wallAccent;
        BlockState buttressLog;
        BlockState plinthCap;
        switch (biome) {
            case DESERT, DESERT_OASIS, BADLANDS, WOODED_BADLANDS, BRYCE_HOODOOS -> {
                wallPrimary = Blocks.SMOOTH_SANDSTONE.defaultBlockState();
                wallAccent = Blocks.CUT_SANDSTONE.defaultBlockState();
                buttressLog = Blocks.CHISELED_SANDSTONE.defaultBlockState();
                plinthCap = Blocks.SANDSTONE_SLAB.defaultBlockState();
            }
            case SAVANNA, TALLGRASS_SAVANNA, MEDITERRANEAN_SCRUBLAND -> {
                wallPrimary = Blocks.COBBLESTONE.defaultBlockState();
                wallAccent = Blocks.TERRACOTTA.defaultBlockState();
                buttressLog = Blocks.ACACIA_LOG.defaultBlockState();
                plinthCap = Blocks.COBBLESTONE_SLAB.defaultBlockState();
            }
            case TAIGA, OLD_GROWTH_PINE_TAIGA, SNOWY_TAIGA, SNOWY_PLAINS, GROVE, TUNDRA, ALPINE_VALLEY, SHIELD, YELLOWSTONE_BASIN -> {
                wallPrimary = Blocks.COBBLESTONE.defaultBlockState();
                wallAccent = Blocks.MOSSY_COBBLESTONE.defaultBlockState();
                buttressLog = Blocks.SPRUCE_LOG.defaultBlockState();
                plinthCap = Blocks.COBBLESTONE_SLAB.defaultBlockState();
            }
            default -> {
                wallPrimary = Blocks.STONE_BRICKS.defaultBlockState();
                wallAccent = Blocks.MOSSY_STONE_BRICKS.defaultBlockState();
                buttressLog = Blocks.OAK_LOG.defaultBlockState();
                plinthCap = Blocks.STONE_BRICK_SLAB.defaultBlockState();
            }
        }
        boolean buttress = cornerButtress || ((Math.floorMod(bx, 4) == 0) && (Math.floorMod(bz, 4) == 0));
        for (int y = origH; y <= newH; y++) {
            pos.set(bx, y, bz);
            if (buttress) {
                chunk.setBlockState(pos, buttressLog, 0);
            } else {
                long h = mix(seed ^ bx * 73856093L ^ y * 19349663L ^ bz * 83492791L);
                BlockState masonry = (y == origH || (h & 7L) < 2L) ? wallAccent : wallPrimary;
                chunk.setBlockState(pos, masonry, 0);
            }
        }
        // Subtle protective coping slab along outer rim when wall is tall (>= 4 blocks)
        if (newH - origH >= 4 && !cornerButtress && newH + 1 < chunk.getMaxY() - 1) {
            pos.set(bx, newH + 1, bz);
            if (chunk.getBlockState(pos).isAir()) {
                chunk.setBlockState(pos, plinthCap, 0);
            }
        }
    }

    private record RigidPiece(BoundingBox box, int groundY, TerrainAdjustment adjustment, boolean village) {
    }
}
