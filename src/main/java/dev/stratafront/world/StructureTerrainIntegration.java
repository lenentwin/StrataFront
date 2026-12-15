package dev.stratafront.world;

import dev.stratafront.terrain.TerrainEngine;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.world.level.ChunkPos;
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
import net.minecraft.world.level.levelgen.structure.pools.StructureTemplatePool;

/**
 * Integrates vanilla structures (villages, farms, pillager outposts, abandoned camps, ancient cities,
 * strongholds, trail ruins, trial chambers) naturally into StrataFront's sloped terrain during chunk generation.
 *
 * <p>Replaces the missing vanilla {@code Beardifier} pass with biome-aware earthen terraces (raising sloped
 * ground smoothly up to piece foundations with native surface/subsoil blocks and gently cutting uphill banks
 * with re-grassed slopes) plus cave-backfilling for {@code BURY}/{@code ENCAPSULATE} underground structures.
 */
final class StructureTerrainIntegration {
    private static final int CHECK_MARGIN = 12;
    private static final double THIN_RADIUS = 7.0;
    private static final double BOX_RADIUS = 9.0;
    private static final double JUNCTION_RADIUS = 5.5;

    private record RigidPiece(BoundingBox box, int groundY, TerrainAdjustment adjustment) {}

    private StructureTerrainIntegration() {}

    static void apply(ChunkAccess chunk, TerrainEngine terrain, ColumnBlocks[] columns,
                      StructureManager structures, WorldGenRegion region, long seed, int x0, int z0) {
        if (structures == null) return;
        ChunkPos chunkPos = chunk.getPos();
        // Query ONLY the current chunk (identical to vanilla Beardifier.forStructuresInChunk):
        // during ChunkStatus.NOISE, WorldGenRegion only guarantees STRUCTURE_REFERENCES at distance 0.
        List<StructureStart> found = structures.startsForStructure(
            chunkPos, s -> s.terrainAdaptation() != TerrainAdjustment.NONE);
        if (found.isEmpty()) return;

        Set<StructureStart> starts = Collections.newSetFromMap(new IdentityHashMap<>());
        for (StructureStart start : found) {
            if (start.isValid()) starts.add(start);
        }
        if (starts.isEmpty()) return;

        List<RigidPiece> beardPieces = null;
        List<RigidPiece> buryPieces = null;
        List<JigsawJunction> junctions = null;

        for (StructureStart start : starts) {
            TerrainAdjustment adj = start.getStructure().terrainAdaptation();
            if (adj == TerrainAdjustment.NONE) continue;
            for (StructurePiece piece : start.getPieces()) {
                if (!piece.isCloseToChunk(chunkPos, CHECK_MARGIN)) continue;
                if (piece instanceof PoolElementStructurePiece pool) {
                    if (pool.getElement().getProjection() == StructureTemplatePool.Projection.RIGID) {
                        int groundY = pool.getBoundingBox().minY() + pool.getGroundLevelDelta();
                        if (adj == TerrainAdjustment.BEARD_THIN || adj == TerrainAdjustment.BEARD_BOX) {
                            if (beardPieces == null) beardPieces = new ArrayList<>(8);
                            beardPieces.add(new RigidPiece(pool.getBoundingBox(), groundY, adj));
                        } else {
                            if (buryPieces == null) buryPieces = new ArrayList<>(4);
                            buryPieces.add(new RigidPiece(pool.getBoundingBox(), groundY, adj));
                        }
                    }
                    for (JigsawJunction j : pool.getJunctions()) {
                        int jx = j.getSourceX();
                        int jz = j.getSourceZ();
                        if (jx >= x0 - CHECK_MARGIN && jx <= x0 + 15 + CHECK_MARGIN
                            && jz >= z0 - CHECK_MARGIN && jz <= z0 + 15 + CHECK_MARGIN) {
                            if (junctions == null) junctions = new ArrayList<>(4);
                            junctions.add(j);
                        }
                    }
                } else {
                    int groundY = piece.getBoundingBox().minY();
                    if (adj == TerrainAdjustment.BEARD_THIN || adj == TerrainAdjustment.BEARD_BOX) {
                        if (beardPieces == null) beardPieces = new ArrayList<>(4);
                        beardPieces.add(new RigidPiece(piece.getBoundingBox(), groundY, adj));
                    } else {
                        if (buryPieces == null) buryPieces = new ArrayList<>(4);
                        buryPieces.add(new RigidPiece(piece.getBoundingBox(), groundY, adj));
                    }
                }
            }
        }

        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        int minY = chunk.getMinBuildHeight() + 6;
        int maxY = (chunk.getMaxBuildHeight() - 1) - 6;

        if (beardPieces != null || junctions != null) {
            applySurfaceGrading(chunk, columns, beardPieces, junctions, seed, x0, z0, minY, maxY, pos);
        }
        if (buryPieces != null) {
            applyUndergroundBury(chunk, columns, buryPieces, x0, z0, minY, maxY, pos);
        }
    }

    private static void applySurfaceGrading(ChunkAccess chunk, ColumnBlocks[] columns,
                                            List<RigidPiece> pieces, List<JigsawJunction> junctions,
                                            long seed, int x0, int z0, int minY, int maxY,
                                            BlockPos.MutableBlockPos pos) {
        BlockState air = Blocks.AIR.defaultBlockState();
        for (int lz = 0; lz < 16; lz++) {
            int bz = z0 + lz;
            for (int lx = 0; lx < 16; lx++) {
                int bx = x0 + lx;
                ColumnBlocks col = columns[lz * 16 + lx];
                TerrainEngine.Column tc = col.terrainColumn();
                int origH = tc.height();
                boolean deepWater = tc.waterLevel() > origH + 1;

                // Subtle organic edge variation so graded aprons blend naturally with hills
                double jitter = (((mix(seed ^ (bx * 341873128712L) ^ (bz * 132897987541L)) & 1023L) / 1023.0) - 0.5) * 0.70;

                double maxWeight = 0.0;
                double weightedTarget = 0.0;
                double weightSum = 0.0;
                boolean insideFootprint = false;
                boolean allowCut = false;

                if (pieces != null) {
                    for (int i = 0; i < pieces.size(); i++) {
                        RigidPiece p = pieces.get(i);
                        BoundingBox b = p.box();
                        // Skip deep underground beard_box (like Ancient City) if far below surface
                        if (p.groundY() < origH - 22) continue;

                        double dx = Math.max(0, Math.max(b.minX() - bx, bx - b.maxX()));
                        double dz = Math.max(0, Math.max(b.minZ() - bz, bz - b.maxZ()));
                        double radius = p.adjustment() == TerrainAdjustment.BEARD_BOX ? BOX_RADIUS : THIN_RADIUS;
                        if (dx > radius + 1.0 || dz > radius + 1.0) continue;

                        double dist = Math.hypot(dx, dz);
                        if (dist == 0.0) {
                            insideFootprint = true;
                            allowCut = true;
                        }
                        if (deepWater && dist > 1.0) continue;

                        double effDist = Math.max(0.0, dist + (dist > 0.0 ? jitter : 0.0));
                        if (effDist >= radius) continue;

                        double target = p.groundY() - 1.0;
                        // Slightly tighter radius for cutting uphill banks than raising earthen pads
                        double effectiveRadius = origH > target ? radius * 0.78 : radius;
                        if (effDist >= effectiveRadius) continue;

                        double w = smoothstep(1.0 - effDist / effectiveRadius);
                        if (origH > target) allowCut = true;
                        double contribution = w * w + 0.05 * w;
                        weightedTarget += target * contribution;
                        weightSum += contribution;
                        if (w > maxWeight) maxWeight = w;
                    }
                }

                if (junctions != null && !deepWater) {
                    for (int i = 0; i < junctions.size(); i++) {
                        JigsawJunction j = junctions.get(i);
                        double dist = Math.hypot(bx - j.getSourceX(), bz - j.getSourceZ());
                        double effDist = Math.max(0.0, dist + jitter * 0.6);
                        if (effDist >= JUNCTION_RADIUS) continue;
                        double w = smoothstep(1.0 - effDist / JUNCTION_RADIUS) * 0.85;
                        double target = j.getSourceGroundY() - 1.0;
                        double contribution = w * w + 0.05 * w;
                        weightedTarget += target * contribution;
                        weightSum += contribution;
                        if (w > maxWeight) maxWeight = w;
                    }
                }

                if (maxWeight <= 0.01 || weightSum <= 0.0) continue;

                double combinedTarget = weightedTarget / weightSum;
                double blended = origH + (combinedTarget - origH) * maxWeight;
                int newH = (int) Math.round(blended);
                if (insideFootprint) {
                    newH = (int) Math.round(combinedTarget);
                }
                if (newH == origH) continue;
                // Clamp vertical change to prevent bizarre vertical cliffs
                newH = Math.clamp(newH, Math.max(minY, origH - 12), Math.min(maxY, origH + 16));
                if (newH < origH && !allowCut) continue;

                BlockState surf = col.surfaceBlock();
                BlockState sub = col.subsoilBlock();
                int soilDepth = Math.max(2, col.soilDepthBlocks());

                if (newH > origH) {
                    // Demote old exposed grass block before burying it
                    if (origH >= minY && chunk.getBlockState(pos.set(bx, origH, bz)).is(Blocks.GRASS_BLOCK)) {
                        chunk.setBlockState(pos, sub, false);
                    }
                    for (int y = origH + 1; y < newH; y++) {
                        BlockState fill = (newH - y <= soilDepth) ? sub : col.rockAt(y);
                        chunk.setBlockState(pos.set(bx, y, bz), fill, false);
                    }
                    chunk.setBlockState(pos.set(bx, newH, bz), surf, false);
                } else {
                    // Gently cut uphill bank and re-cap with natural biome surface + subsoil
                    for (int y = origH; y > newH; y--) {
                        BlockState existing = chunk.getBlockState(pos.set(bx, y, bz));
                        if (!existing.getFluidState().isEmpty()) break;
                        chunk.setBlockState(pos, air, false);
                    }
                    chunk.setBlockState(pos.set(bx, newH, bz), surf, false);
                    for (int y = newH - 1; y >= Math.max(minY, newH - soilDepth); y--) {
                        BlockState existing = chunk.getBlockState(pos.set(bx, y, bz));
                        if (existing.isAir() || !existing.getFluidState().isEmpty()) break;
                        chunk.setBlockState(pos, sub, false);
                    }
                }
            }
        }
    }

    private static void applyUndergroundBury(ChunkAccess chunk, ColumnBlocks[] columns,
                                             List<RigidPiece> pieces, int x0, int z0, int minY, int maxY,
                                             BlockPos.MutableBlockPos pos) {
        for (int lz = 0; lz < 16; lz++) {
            int bz = z0 + lz;
            for (int lx = 0; lx < 16; lx++) {
                int bx = x0 + lx;
                ColumnBlocks col = columns[lz * 16 + lx];
                int maxFillY = Math.min(maxY, col.terrainColumn().height() - 3);
                for (int i = 0; i < pieces.size(); i++) {
                    RigidPiece p = pieces.get(i);
                    int pad = p.adjustment() == TerrainAdjustment.ENCAPSULATE ? 2 : 3;
                    BoundingBox b = p.box();
                    if (bx < b.minX() - pad || bx > b.maxX() + pad || bz < b.minZ() - pad || bz > b.maxZ() + pad) {
                        continue;
                    }
                    int yStart = Math.max(minY, b.minY() - pad);
                    int yEnd = Math.min(maxFillY, b.maxY() + pad);
                    for (int y = yStart; y <= yEnd; y++) {
                        BlockState cur = chunk.getBlockState(pos.set(bx, y, bz));
                        if (cur.isAir()) {
                            chunk.setBlockState(pos, col.rockAt(y), false);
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
        z = (z ^ (z >>> 30)) * 0xbf58476d1ce4e5b9L;
        z = (z ^ (z >>> 27)) * 0x94d049bb133111ebL;
        return z ^ (z >>> 31);
    }
}
