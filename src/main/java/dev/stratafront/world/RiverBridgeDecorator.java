package dev.stratafront.world;

import dev.stratafront.terrain.BiomeKind;
import dev.stratafront.terrain.TerrainEngine;
import dev.stratafront.terrain.TerrainNoise;
import java.lang.ref.WeakReference;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReferenceArray;
import net.minecraft.ReportedException;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.FenceBlock;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.WallBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Half;
import net.minecraft.world.level.block.state.properties.SlabType;
import net.minecraft.world.level.block.state.properties.WallSide;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.GenerationStep;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructurePiece;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import net.minecraft.world.level.levelgen.structure.TerrainAdjustment;

/**
 * Deterministic arched footbridges across narrow open rivers (3-9 blocks water span) in StrataFront v4+.
 * <p>Uses a sparse deterministic multi-chunk grid ({@value #GRID} blocks) prioritized near villages,
 * checks level opposite banks ({@code |ΔY| <= 2}, no waterfalls/lakes/underground rivers, clear of structures),
 * and stamps biome-matched arched timber or stone-brick footbridges with railings, abutments, and 3-block headroom.</p>
 */
public final class RiverBridgeDecorator {
    private static final int GRID = 112;
    private static final int REACH = 12;
    private static final int CELL_CACHE_SIZE = 2048;
    private static final int CELL_CACHE_MASK = CELL_CACHE_SIZE - 1;
    private static final AtomicReferenceArray<CachedCell> CELL_CACHE = new AtomicReferenceArray<>(CELL_CACHE_SIZE);

    public static void clearCaches() {
        for (int i = 0; i < CELL_CACHE_SIZE; i++) {
            CELL_CACHE.set(i, null);
        }
    }

    private record CachedCell(WeakReference<TerrainEngine> terrainRef, long seed, int gx, int gz, BridgeSpec spec) {}

    private record BridgeSpec(
        int centerX,
        int centerZ,
        boolean alongX,
        int halfSpan,
        int deckBaseY,
        int waterY,
        BiomeKind biome,
        boolean stoneStyle
    ) {}

    private RiverBridgeDecorator() {
    }

    public static void place(ChunkAccess chunk, TerrainEngine terrain, long seed, List<BoundingBox> structureBoxes) {
        place(null, chunk, null, terrain, seed, structureBoxes);
    }

    public static void place(
        WorldGenLevel level,
        ChunkAccess chunk,
        StructureManager structures,
        TerrainEngine terrain,
        long seed,
        List<BoundingBox> structureBoxes
    ) {
        if (!terrain.settings().isV4OrLater()) {
            return;
        }
        int x0 = chunk.getPos().getMinBlockX();
        int z0 = chunk.getPos().getMinBlockZ();
        int gx0 = Math.floorDiv(x0 - REACH, GRID);
        int gx1 = Math.floorDiv(x0 + 15 + REACH, GRID);
        int gz0 = Math.floorDiv(z0 - REACH, GRID);
        int gz1 = Math.floorDiv(z0 + 15 + REACH, GRID);

        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (int gz = gz0; gz <= gz1; gz++) {
            for (int gx = gx0; gx <= gx1; gx++) {
                BridgeSpec spec = cachedBridgeInCell(terrain, seed, gx, gz);
                if (spec == null) {
                    continue;
                }
                int spanX = spec.alongX() ? spec.halfSpan() + 2 : 2;
                int spanZ = spec.alongX() ? 2 : spec.halfSpan() + 2;
                if (spec.centerX() + spanX < x0 || spec.centerX() - spanX > x0 + 15
                    || spec.centerZ() + spanZ < z0 || spec.centerZ() - spanZ > z0 + 15) {
                    continue;
                }
                // Check whole-bridge overlap against structures centered on bridge center (identical across all intersecting chunks)
                if (bridgeOverlapsStructure(level, chunk, spec, structureBoxes)) {
                    continue;
                }
                renderBridgeSlice(chunk, spec, x0, z0, pos);
            }
        }
    }

    /**
     * Suppresses riverbank trees directly inside a deterministic v4+ footbridge footprint so headroom
     * clearing never slices tree trunks in half leaving floating canopies.
     */
    public static boolean blocksTreeAt(TerrainEngine terrain, long seed, int x, int z) {
        return blocksTreeAt(terrain, null, seed, x, z);
    }

    public static boolean blocksTreeAt(TerrainEngine terrain, TerrainEngine.Column col, long seed, int x, int z) {
        if (terrain == null || !terrain.settings().isV4OrLater()) {
            return false;
        }
        int r = REACH + 2;
        int gx0 = Math.floorDiv(x - r, GRID);
        int gx1 = Math.floorDiv(x + r, GRID);
        int gz0 = Math.floorDiv(z - r, GRID);
        int gz1 = Math.floorDiv(z + r, GRID);
        for (int gz = gz0; gz <= gz1; gz++) {
            for (int gx = gx0; gx <= gx1; gx++) {
                BridgeSpec spec = cachedBridgeInCell(terrain, seed, gx, gz);
                if (spec == null) {
                    continue;
                }
                int spanX = spec.alongX() ? spec.halfSpan() + 2 : 2;
                int spanZ = spec.alongX() ? 2 : spec.halfSpan() + 2;
                if (Math.abs(x - spec.centerX()) <= spanX && Math.abs(z - spec.centerZ()) <= spanZ) {
                    return true;
                }
            }
        }
        return false;
    }

    private static BridgeSpec cachedBridgeInCell(TerrainEngine terrain, long seed, int gx, int gz) {
        int slot = ((gx * 73856093) ^ (gz * 19349663) ^ (int) (seed ^ (seed >>> 32))) & CELL_CACHE_MASK;
        CachedCell cached = CELL_CACHE.get(slot);
        if (cached != null && cached.gx() == gx && cached.gz() == gz && cached.seed() == seed && cached.terrainRef().refersTo(terrain)) {
            return cached.spec();
        }
        BridgeSpec computed = findBridgeInCell(terrain, seed, gx, gz);
        CELL_CACHE.set(slot, new CachedCell(new WeakReference<>(terrain), seed, gx, gz, computed));
        return computed;
    }

    private static BridgeSpec findBridgeInCell(TerrainEngine terrain, long seed, int gx, int gz) {
        long bits = TerrainNoise.hash(seed ^ 0x425249444745L, gx, gz);
        // Pure world-deterministic sparse frequency (~55%), independent of chunk-local structure windows so zero half-bridges!
        if (TerrainNoise.unit(TerrainNoise.mix(bits + 91L)) >= 0.55) {
            return null;
        }
        // Probe up to 6 deterministic spots inside the 112x112 cell to catch a passing narrow river
        for (int attempt = 0; attempt < 6; attempt++) {
            long sub = TerrainNoise.mix(bits + attempt * 17L);
            int cx = gx * GRID + 14 + (int) (TerrainNoise.unit(sub) * (GRID - 28));
            int cz = gz * GRID + 14 + (int) (TerrainNoise.unit(TerrainNoise.mix(sub + 3L)) * (GRID - 28));
            TerrainEngine.Column col = terrain.sample(cx, cz);
            if (!col.river() || col.lake() || col.waterfall() || col.underground().present()) {
                continue;
            }
            if (col.waterLevel() <= col.height() || col.waterLevel() < 63 || col.waterLevel() > 210) {
                continue;
            }
            if (terrain.hasWonderNear(cx, cz)) {
                continue;
            }

            // Try crossing along X first, then Z; pick the narrower valid span in [3..9] blocks
            BridgeSpec alongX = probeAxis(terrain, cx, cz, true, col.waterLevel(), sub);
            BridgeSpec alongZ = probeAxis(terrain, cx, cz, false, col.waterLevel(), sub);
            if (alongX != null && alongZ != null) {
                return alongX.halfSpan() <= alongZ.halfSpan() ? alongX : alongZ;
            }
            if (alongX != null) {
                return alongX;
            }
            if (alongZ != null) {
                return alongZ;
            }
        }
        return null;
    }

    private static BridgeSpec probeAxis(
        TerrainEngine terrain, int cx, int cz, boolean alongX, int waterY, long salt
    ) {
        int stepX = alongX ? 1 : 0;
        int stepZ = alongX ? 0 : 1;

        int negBank = -1;
        int negY = 0;
        for (int d = 1; d <= 7; d++) {
            TerrainEngine.Column c = terrain.sample(cx - stepX * d, cz - stepZ * d);
            if (c.waterfall() || c.lake() || c.underground().present()) return null;
            if (c.waterLevel() <= c.height()) {
                negBank = d;
                negY = c.height();
                break;
            }
            if (Math.abs(c.waterLevel() - waterY) > 1) return null;
        }
        if (negBank < 1) return null;

        int posBank = -1;
        int posY = 0;
        for (int d = 1; d <= 7; d++) {
            TerrainEngine.Column c = terrain.sample(cx + stepX * d, cz + stepZ * d);
            if (c.waterfall() || c.lake() || c.underground().present()) return null;
            if (c.waterLevel() <= c.height()) {
                posBank = d;
                posY = c.height();
                break;
            }
            if (Math.abs(c.waterLevel() - waterY) > 1) return null;
        }
        if (posBank < 1) return null;

        int waterWidth = negBank + posBank - 1;
        if (waterWidth < 3 || waterWidth > 9) {
            return null;
        }
        // Opposite banks must be nearly level and gently above water
        if (Math.abs(negY - posY) > 2) return null;
        int bankMax = Math.max(negY, posY);
        int bankMin = Math.min(negY, posY);
        if (bankMin < waterY || bankMax > waterY + 3) return null;

        int midShift = (posBank - negBank) / 2;
        int midX = cx + stepX * midShift;
        int midZ = cz + stepZ * midShift;
        int halfSpan = (waterWidth + 1) / 2 + 1; // reaches cleanly onto both dry banks

        TerrainEngine.Column posBankCol = terrain.sample(cx + stepX * posBank, cz + stepZ * posBank);
        TerrainEngine.Column negBankCol = terrain.sample(cx - stepX * negBank, cz - stepZ * negBank);
        if (posBankCol.slope() > 0.42 || negBankCol.slope() > 0.42) return null;
        int deckBaseY = Math.max(waterY + 1, bankMax);
        // Verify full-width abutments (halfSpan) and end-approach ramps (halfSpan + 1) on both banks
        for (int endSign : new int[]{-1, 1}) {
            for (int dist = halfSpan; dist <= halfSpan + 1; dist++) {
                boolean isApproach = dist == halfSpan + 1;
                for (int side = -1; side <= 1; side++) {
                    int ax = midX + (alongX ? endSign * dist : side);
                    int az = midZ + (alongX ? side : endSign * dist);
                    TerrainEngine.Column shoulder = terrain.sample(ax, az);
                    if (shoulder.lake() || shoulder.waterfall() || shoulder.underground().present()) return null;
                    if (isApproach && shoulder.waterLevel() > shoulder.height()) return null;
                    if (shoulder.height() > deckBaseY + 2 || shoulder.height() < waterY - 1) return null;
                }
            }
        }
        boolean stoneStyle = (salt & 3L) == 0L || posBankCol.biome() == BiomeKind.STONY_SHORE || posBankCol.biome() == BiomeKind.ALPINE_VALLEY;
        return new BridgeSpec(midX, midZ, alongX, halfSpan, deckBaseY, waterY, posBankCol.biome(), stoneStyle);
    }

    private static void renderBridgeSlice(
        ChunkAccess chunk,
        BridgeSpec spec,
        int x0,
        int z0,
        BlockPos.MutableBlockPos pos
    ) {
        int minY = chunk.getMinY() + 2;
        int maxY = chunk.getMaxY() - 5;
        if (spec.deckBaseY() < minY || spec.deckBaseY() + 5 > maxY) {
            return;
        }

        BlockState deckBlock;
        BlockState deckSlab;
        BlockState railBlock;
        BlockState postBlock;
        BlockState stairBlock;
        if (spec.stoneStyle()) {
            deckBlock = Blocks.STONE_BRICKS.defaultBlockState();
            deckSlab = Blocks.STONE_BRICK_SLAB.defaultBlockState().setValue(SlabBlock.TYPE, SlabType.BOTTOM);
            railBlock = Blocks.COBBLESTONE_WALL.defaultBlockState();
            postBlock = Blocks.STONE_BRICKS.defaultBlockState();
            stairBlock = Blocks.STONE_BRICK_STAIRS.defaultBlockState();
        } else {
            switch (spec.biome()) {
                case TAIGA, OLD_GROWTH_PINE_TAIGA, SNOWY_TAIGA, SNOWY_PLAINS, GROVE, TUNDRA, SHIELD, YELLOWSTONE_BASIN -> {
                    deckBlock = Blocks.SPRUCE_PLANKS.defaultBlockState();
                    deckSlab = Blocks.SPRUCE_SLAB.defaultBlockState().setValue(SlabBlock.TYPE, SlabType.BOTTOM);
                    railBlock = Blocks.SPRUCE_FENCE.defaultBlockState();
                    postBlock = Blocks.SPRUCE_LOG.defaultBlockState();
                    stairBlock = Blocks.SPRUCE_STAIRS.defaultBlockState();
                }
                case SAVANNA, TALLGRASS_SAVANNA, MEDITERRANEAN_SCRUBLAND -> {
                    deckBlock = Blocks.ACACIA_PLANKS.defaultBlockState();
                    deckSlab = Blocks.ACACIA_SLAB.defaultBlockState().setValue(SlabBlock.TYPE, SlabType.BOTTOM);
                    railBlock = Blocks.ACACIA_FENCE.defaultBlockState();
                    postBlock = Blocks.ACACIA_LOG.defaultBlockState();
                    stairBlock = Blocks.ACACIA_STAIRS.defaultBlockState();
                }
                case DESERT, DESERT_OASIS, SALT_DESERT, BADLANDS, WOODED_BADLANDS -> {
                    deckBlock = Blocks.SMOOTH_SANDSTONE.defaultBlockState();
                    deckSlab = Blocks.SANDSTONE_SLAB.defaultBlockState().setValue(SlabBlock.TYPE, SlabType.BOTTOM);
                    railBlock = Blocks.SANDSTONE_WALL.defaultBlockState();
                    postBlock = Blocks.CHISELED_SANDSTONE.defaultBlockState();
                    stairBlock = Blocks.SANDSTONE_STAIRS.defaultBlockState();
                }
                default -> {
                    deckBlock = Blocks.OAK_PLANKS.defaultBlockState();
                    deckSlab = Blocks.OAK_SLAB.defaultBlockState().setValue(SlabBlock.TYPE, SlabType.BOTTOM);
                    railBlock = Blocks.OAK_FENCE.defaultBlockState();
                    postBlock = Blocks.OAK_LOG.defaultBlockState();
                    stairBlock = Blocks.OAK_STAIRS.defaultBlockState();
                }
            }
        }

        int half = spec.halfSpan();
        int archPeak = half >= 4 ? 2 : 1;

        for (int along = -half - 1; along <= half + 1; along++) {
            double norm = Math.abs(along) / (double) Math.max(1, half);
            // Smooth graceful central arch over water so boats can pass cleanly underneath
            int archLift = archLiftAt(along, half, archPeak);
            boolean useUpperHalfSlab = norm > 0.45 && norm < 0.85 && archPeak >= 2;
            int deckY = spec.deckBaseY() + archLift;
            boolean endApproach = Math.abs(along) == half + 1;
            boolean abutment = Math.abs(along) == half;
            BlockState connectedRail = abutment || endApproach
                ? railBlock
                : connectRailing(
                    railBlock,
                    spec.alongX(),
                    archLiftAt(along - 1, half, archPeak) >= archLift,
                    archLiftAt(along + 1, half, archPeak) >= archLift
                );

            for (int side = -1; side <= 1; side++) {
                int wx = spec.centerX() + (spec.alongX() ? along : side);
                int wz = spec.centerZ() + (spec.alongX() ? side : along);
                if (wx < x0 || wx > x0 + 15 || wz < z0 || wz > z0 + 15) {
                    continue;
                }

                // Clear 3 blocks of headroom above deck (reeds/bushes/low twigs never block walking across!)
                for (int clearY = deckY + 1; clearY <= deckY + 4; clearY++) {
                    if (clearY <= maxY) {
                        pos.set(wx, clearY, wz);
                        BlockState cur = chunk.getBlockState(pos);
                        if (!cur.isAir() && cur.getFluidState().isEmpty()) {
                            chunk.setBlockState(pos, Blocks.AIR.defaultBlockState());
                        }
                    }
                }

                if (endApproach) {
                    // Gently step onto dry bank with grounded stairs facing toward bridge center (never floating!)
                    Direction rampDir = spec.alongX()
                        ? (along < 0 ? Direction.EAST : Direction.WEST)
                        : (along < 0 ? Direction.SOUTH : Direction.NORTH);
                    pos.set(wx, deckY, wz);
                    BlockState approachCur = chunk.getBlockState(pos);
                    if (approachCur.isAir() || (!approachCur.isSolid() && approachCur.getFluidState().isEmpty())) {
                        chunk.setBlockState(pos, stairBlock.setValue(StairBlock.FACING, rampDir).setValue(StairBlock.HALF, Half.BOTTOM));
                        for (int py = deckY - 1; py >= Math.max(minY, spec.waterY() - 2); py--) {
                            pos.set(wx, py, wz);
                            if (chunk.getBlockState(pos).isSolid()) {
                                break;
                            }
                            chunk.setBlockState(pos, deckBlock);
                        }
                    }
                    continue;
                }

                // Deck block
                pos.set(wx, deckY, wz);
                if (side == 0 && !abutment) {
                    chunk.setBlockState(pos, useUpperHalfSlab ? deckSlab.setValue(SlabBlock.TYPE, SlabType.TOP) : deckBlock);
                } else {
                    chunk.setBlockState(pos, deckBlock);
                }

                // Ground full-width bank abutment down into the bank/bed (all 3 columns: -1, 0, +1)
                if (abutment) {
                    BlockState pier = Math.abs(side) == 1 ? postBlock : deckBlock;
                    for (int py = deckY - 1; py >= Math.max(minY, spec.waterY() - 5); py--) {
                        pos.set(wx, py, wz);
                        if (chunk.getBlockState(pos).isSolid()) {
                            break;
                        }
                        chunk.setBlockState(pos, pier);
                    }
                }

                // Side railings & sturdy corner bank abutment posts
                if (Math.abs(side) == 1) {
                    pos.set(wx, deckY + 1, wz);
                    chunk.setBlockState(pos, abutment ? postBlock : connectedRail);
                }
            }
        }
    }

    private static int archLiftAt(int along, int half, int archPeak) {
        double norm = Math.abs(along) / (double) Math.max(1, half);
        return norm >= 1.0 ? 0 : (int) Math.round(Math.cos(norm * Math.PI * 0.5) * archPeak);
    }

    private static BlockState connectRailing(BlockState rail, boolean alongX, boolean connectNeg, boolean connectPos) {
        Block block = rail.getBlock();
        if (block instanceof FenceBlock) {
            if (alongX) {
                if (rail.hasProperty(FenceBlock.WEST)) rail = rail.setValue(FenceBlock.WEST, connectNeg);
                if (rail.hasProperty(FenceBlock.EAST)) rail = rail.setValue(FenceBlock.EAST, connectPos);
            } else {
                if (rail.hasProperty(FenceBlock.NORTH)) rail = rail.setValue(FenceBlock.NORTH, connectNeg);
                if (rail.hasProperty(FenceBlock.SOUTH)) rail = rail.setValue(FenceBlock.SOUTH, connectPos);
            }
            return rail;
        }
        if (block instanceof WallBlock) {
            WallSide negSide = connectNeg ? WallSide.LOW : WallSide.NONE;
            WallSide posSide = connectPos ? WallSide.LOW : WallSide.NONE;
            if (alongX) {
                if (rail.hasProperty(WallBlock.WEST)) rail = rail.setValue(WallBlock.WEST, negSide);
                if (rail.hasProperty(WallBlock.EAST)) rail = rail.setValue(WallBlock.EAST, posSide);
            } else {
                if (rail.hasProperty(WallBlock.NORTH)) rail = rail.setValue(WallBlock.NORTH, negSide);
                if (rail.hasProperty(WallBlock.SOUTH)) rail = rail.setValue(WallBlock.SOUTH, posSide);
            }
            if (rail.hasProperty(WallBlock.UP)) {
                rail = rail.setValue(WallBlock.UP, !(connectNeg && connectPos));
            }
            return rail;
        }
        return rail;
    }

    private static boolean bridgeOverlapsStructure(
        WorldGenLevel level,
        ChunkAccess localChunk,
        BridgeSpec spec,
        List<BoundingBox> boxes
    ) {
        int spanX = spec.alongX() ? spec.halfSpan() + 1 : 1;
        int spanZ = spec.alongX() ? 1 : spec.halfSpan() + 1;
        int minX = spec.centerX() - spanX - 2;
        int maxX = spec.centerX() + spanX + 2;
        int minZ = spec.centerZ() - spanZ - 2;
        int maxZ = spec.centerZ() + spanZ + 2;
        if (level == null) {
            return bridgeOverlapsBoxes(boxes, minX, maxX, minZ, maxZ);
        }
        // Every chunk intersecting a bridge is within Chebyshev distance 1 of (centerX >> 4, centerZ >> 4),
        // so scanRadius = 7 stays within 7 + 1 = 8 of WorldGenRegion's STRUCTURE_STARTS window for all chunks.
        int scanRadius = 7;
        int centerCx = Math.floorDiv(spec.centerX(), 16);
        int centerCz = Math.floorDiv(spec.centerZ(), 16);
        int localCx = localChunk != null ? localChunk.getPos().x() : Integer.MIN_VALUE;
        int localCz = localChunk != null ? localChunk.getPos().z() : Integer.MIN_VALUE;
        for (int dz = -scanRadius; dz <= scanRadius; dz++) {
            int cz = centerCz + dz;
            for (int dx = -scanRadius; dx <= scanRadius; dx++) {
                int cx = centerCx + dx;
                ChunkAccess staged;
                if (localChunk != null && cx == localCx && cz == localCz) {
                    staged = localChunk;
                } else {
                    if (!level.hasChunk(cx, cz)) {
                        continue;
                    }
                    try {
                        staged = level.getChunk(cx, cz, ChunkStatus.STRUCTURE_STARTS, false);
                    } catch (ReportedException | IllegalStateException e) {
                        if (!StrataGenerator.isUnavailableChunkError(e)) {
                            throw e;
                        }
                        continue;
                    }
                }
                if (staged == null) {
                    continue;
                }
                Map<Structure, StructureStart> starts = staged.getAllStarts();
                if (starts.isEmpty()) {
                    continue;
                }
                for (StructureStart start : starts.values()) {
                    if (start == null || !start.isValid()) {
                        continue;
                    }
                    Structure structure = start.getStructure();
                    if (structure.step() != GenerationStep.Decoration.SURFACE_STRUCTURES
                        || structure.terrainAdaptation() == TerrainAdjustment.BURY) {
                        continue;
                    }
                    BoundingBox startBox = start.getBoundingBox();
                    if (startBox.maxX() < minX || startBox.minX() > maxX
                        || startBox.maxZ() < minZ || startBox.minZ() > maxZ) {
                        continue;
                    }
                    for (StructurePiece piece : start.getPieces()) {
                        BoundingBox b = piece.getBoundingBox();
                        if (b.maxX() >= minX && b.minX() <= maxX && b.maxZ() >= minZ && b.minZ() <= maxZ) {
                            return true;
                        }
                    }
                }
            }
        }
        return false;
    }

    private static boolean bridgeOverlapsBoxes(List<BoundingBox> boxes, int minX, int maxX, int minZ, int maxZ) {
        if (boxes == null || boxes.isEmpty()) {
            return false;
        }
        for (int i = 0; i < boxes.size(); i++) {
            BoundingBox b = boxes.get(i);
            if (b.maxX() >= minX && b.minX() <= maxX && b.maxZ() >= minZ && b.minZ() <= maxZ) {
                return true;
            }
        }
        return false;
    }
}
