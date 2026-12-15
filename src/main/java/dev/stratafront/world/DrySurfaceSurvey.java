package dev.stratafront.world;

import dev.stratafront.terrain.BiomeKind;
import dev.stratafront.terrain.DryHollows;
import dev.stratafront.terrain.JungleSoil;
import dev.stratafront.terrain.TerrainEngine;
import dev.stratafront.terrain.WorldOption;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.LongAdder;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.GenerationStep;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.TerrainAdjustment;

/** One local pass on first generation only, after decoration of the surrounding ring. */
public final class DrySurfaceSurvey {
    private static final int BUFFER = 5;

    public enum SkipReason {
        NOT_STRATA,
        DISABLED,
        WRONG_THREAD,
        CHUNK_NOT_READY,
        SURFACE_STRUCTURE,
        NO_TARGET_BIOME,
        MISSING_NEIGHBOR,
        NEIGHBOR_NOT_READY
    }

    public record Stats(long applied, Map<SkipReason, Long> skipped) {
        public long skipped(SkipReason reason) {
            return skipped.getOrDefault(reason, 0L);
        }
    }

    private static final LongAdder APPLIED_COUNT = new LongAdder();
    private static final EnumMap<SkipReason, AtomicLong> SKIP_COUNTS = new EnumMap<>(SkipReason.class);
    static {
        for (SkipReason r : SkipReason.values()) {
            SKIP_COUNTS.put(r, new AtomicLong());
        }
    }

    private DrySurfaceSurvey() {}

    public static Stats stats() {
        EnumMap<SkipReason, Long> copy = new EnumMap<>(SkipReason.class);
        for (SkipReason r : SkipReason.values()) {
            copy.put(r, SKIP_COUNTS.get(r).get());
        }
        return new Stats(APPLIED_COUNT.sum(), Map.copyOf(copy));
    }

    public static void resetStats() {
        APPLIED_COUNT.reset();
        for (AtomicLong counter : SKIP_COUNTS.values()) {
            counter.set(0L);
        }
    }

    private static void recordSkip(SkipReason reason) {
        SKIP_COUNTS.get(reason).incrementAndGet();
    }

    /** Clamps a quart coordinate to the local 3x3 chunk ring index [0..8] so Voronoi jitter never overflows. */
    static int ringIndex(int qx, int qz, int cx, int cz) {
        int rx = Math.clamp((qx >> 2) - cx + 1, 0, 2);
        int rz = Math.clamp((qz >> 2) - cz + 1, 0, 2);
        return rz * 3 + rx;
    }

    public static void place(ServerLevel level, LevelChunk chunk) {
        if (!(level.getChunkSource().getGenerator() instanceof StrataGenerator generator)) {
            recordSkip(SkipReason.NOT_STRATA);
            return;
        }
        boolean desert = generator.settings().option(WorldOption.DRY_HOLLOWS) == 1
            && generator.settings().landscape().duneHeight() > 0;
        boolean jungle = generator.settings().option(WorldOption.JUNGLE_SOIL) == 1;
        boolean ferns = generator.settings().option(WorldOption.JUNGLE_FERNS) == 1;
        if (!desert && !jungle && !ferns) {
            recordSkip(SkipReason.DISABLED);
            return;
        }
        if (!level.getServer().isSameThread()) {
            recordSkip(SkipReason.WRONG_THREAD);
            return;
        }
        if (chunk.getPersistedStatus() != ChunkStatus.FULL
            || chunk.isUpgrading() || chunk.isOldNoiseGeneration() || !chunk.isLightCorrect()) {
            recordSkip(SkipReason.CHUNK_NOT_READY);
            return;
        }
        if (containsSurfaceStructure(chunk)) {
            recordSkip(SkipReason.SURFACE_STRUCTURE);
            return;
        }
        if (!containsTarget(chunk, desert, jungle || ferns)) {
            recordSkip(SkipReason.NO_TARGET_BIOME);
            return;
        }

        int cx = chunk.getPos().x(), cz = chunk.getPos().z();
        var around = new ChunkAccess[9];
        var protectedAreas = new ArrayList<BoundingBox>();
        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                // Peek only. Incomplete neighbours are not permission to load or decorate later.
                int nx = cx + dx, nz = cz + dz;
                ChunkAccess other;
                if (dx == 0 && dz == 0) {
                    other = chunk;
                } else {
                    other = level.getChunkSource().getChunkForLighting(nx, nz) instanceof ChunkAccess a
                        ? a : level.getChunkSource().getChunkNow(nx, nz);
                }
                if (other == null) {
                    recordSkip(SkipReason.MISSING_NEIGHBOR);
                    return;
                }
                if (!other.getPersistedStatus().isOrAfter(ChunkStatus.FEATURES)
                    || other.isUpgrading() || other.isOldNoiseGeneration()) {
                    recordSkip(SkipReason.NEIGHBOR_NOT_READY);
                    return;
                }
                around[(dz + 1) * 3 + dx + 1] = other;
                // A reference can point to an unavailable start. Protect the entire referenced
                // surface-structure chunk plus the buffer, rather than assuming a road or piece is absent.
                if (containsSurfaceStructure(other)) {
                    protectedAreas.add(new BoundingBox(nx * 16, level.getMinY(), nz * 16,
                        nx * 16 + 15, level.getMaxY(), nz * 16 + 15));
                }
            }
        }

        // Match the world's interpolated biome without asking the server for any chunks.
        var biomes = level.getBiomeManager().withDifferentSource((qx, qy, qz) ->
            around[ringIndex(qx, qz, cx, cz)].getNoiseBiome(qx, qy, qz));
        var terrain = generator.terrain(level.getSeed());
        APPLIED_COUNT.increment();
        if (ferns) JungleFernSurvey.place(chunk, around, protectedAreas, biomes, terrain, level.getSeed());
        if (!desert && !jungle) return;
        var field = desert ? new DryHollows(level.getSeed(), terrain.settings(), terrain.bounds().seaLevel()) : null;
        var soil = jungle ? new JungleSoil(level.getSeed(), terrain.settings()) : null;
        for (int z = cz * 16; z < cz * 16 + 16; z++) {
            for (int x = cx * 16; x < cx * 16 + 16; x++) {
                var column = terrain.sample(x, z);
                Proposal p;
                if (soil != null && column.biome() == BiomeKind.JUNGLE) {
                    p = inspectJungle(chunk, protectedAreas, soil, x, z, column);
                    if (p == null || !biomes.getBiome(p.target()).is(Biomes.JUNGLE)) continue;
                } else {
                    if (field == null) continue;
                    p = inspect(chunk, protectedAreas, field, x, z, column);
                    if (p == null || !biomes.getBiome(p.target()).is(Biomes.DESERT)
                        || chunk.getHeight(Heightmap.Types.MOTION_BLOCKING, x & 15, z & 15) != p.target().getY()) continue;
                }
                // Full opaque cube for full opaque cube. Never change fluid, headroom or neighbours.
                chunk.setBlockState(p.target(), p.after(), Block.UPDATE_SKIP_ALL_SIDEEFFECTS);
            }
        }
    }

    private static boolean containsTarget(ChunkAccess c, boolean desert, boolean jungle) {
        for (var section : c.getSections()) {
            if (section.getBiomes().maybeHas(b -> (desert && b.is(Biomes.DESERT))
                || (jungle && b.is(Biomes.JUNGLE)))) return true;
        }
        return false;
    }

    static boolean isSurfaceStructure(Structure structure) {
        return structure != null
            && structure.step() == GenerationStep.Decoration.SURFACE_STRUCTURES
            && structure.terrainAdaptation() != TerrainAdjustment.BURY;
    }

    private static boolean containsSurfaceStructure(ChunkAccess c) {
        for (var entry : c.getAllReferences().entrySet()) {
            if (!entry.getValue().isEmpty() && isSurfaceStructure(entry.getKey())) return true;
        }
        for (var entry : c.getAllStarts().entrySet()) {
            if (entry.getValue() != null && entry.getValue().isValid() && isSurfaceStructure(entry.getKey())) return true;
        }
        return false;
    }

    record Proposal(BlockPos target, BlockState after) {}

    static boolean protectedFootprint(List<BoundingBox> boxes, int x, int z) {
        // Include paths and terrain adjustments even when the structure floor is higher or lower.
        return clearance(boxes, x, z) == 0;
    }

    private static Proposal inspectJungle(ChunkAccess chunk, List<BoundingBox> boxes, JungleSoil field,
                                          int x, int z, TerrainEngine.Column column) {
        int y = column.height();
        if (column.biome() != BiomeKind.JUNGLE || y <= chunk.getMinY() || y + 2 >= chunk.getMaxY()
            || !chunk.getNoiseBiome(x >> 2, y >> 2, z >> 2).is(Biomes.JUNGLE)) return null;

        int clearance = clearance(boxes, x, z);
        if (clearance <= 0) return null;
        BlockPos top = new BlockPos(x, y, z);
        // Never paint a root, a plant support or a lower layer of an existing woodland floor.
        // MOTION_BLOCKING alone would mistake the canopy for the ground.
        if (chunk.getBlockState(top) != Blocks.GRASS_BLOCK.defaultBlockState()
            || !chunk.getBlockState(top.below()).is(Blocks.DIRT)
            || !chunk.getBlockState(top.above()).is(Blocks.AIR)
            || !chunk.getBlockState(top.above(2)).is(Blocks.AIR)) return null;

        int leaves = canopy(chunk, top);
        Block block = switch (field.sample(x, z, column, leaves, clearance)) {
            case MOSS -> Blocks.MOSS_BLOCK;
            case HUMUS -> Blocks.PODZOL;
            case OPEN -> Blocks.COARSE_DIRT;
            case KEEP -> null;
        };
        return block == null ? null : new Proposal(top, block.defaultBlockState());
    }

    /** Count only as far as the most restrictive canopy test needs. */
    static int canopy(ChunkAccess chunk, BlockPos top) {
        int leaves = 0;
        var pos = top.mutable();
        for (int dy = 3; dy <= 42 && top.getY() + dy <= chunk.getMaxY(); dy++) {
            if (chunk.getBlockState(pos.set(top.getX(), top.getY() + dy, top.getZ())).is(BlockTags.LEAVES) && ++leaves == 4) break;
        }
        return leaves;
    }

    static int clearance(List<BoundingBox> boxes, int x, int z) {
        if (boxes == null) return 0;
        int remaining = 8;
        for (var b : boxes) {
            int dx = Math.max(b.minX() - x, x - b.maxX());
            int dz = Math.max(b.minZ() - z, z - b.maxZ());
            remaining = Math.min(remaining, Math.max(dx, dz) - BUFFER);
            if (remaining <= 0) return 0;
        }
        return remaining;
    }

    static Proposal inspect(ChunkAccess chunk, List<BoundingBox> boxes, DryHollows field,
                            int x, int z, TerrainEngine.Column column) {
        int y = column.height();
        if ((x >> 4) != chunk.getPos().x() || (z >> 4) != chunk.getPos().z()
            || y <= chunk.getMinY() || y + 2 >= chunk.getMaxY()) return null;
        DryHollows.Mark mark = field.weathered(x, z, field.sample(x, z, column));
        if (mark == DryHollows.Mark.KEEP || protectedFootprint(boxes, x, z)
            || !chunk.getNoiseBiome(x >> 2, y >> 2, z >> 2).is(Biomes.DESERT)) return null;

        BlockPos top = new BlockPos(x, y, z);
        BlockState ground = chunk.getBlockState(top);
        // Check the actual sand/sandstone stack and empty headroom, not the height prediction.
        // In particular do not replace the support under a cactus, a plant or placed clutter.
        if (!ground.is(Blocks.SAND) || !chunk.getBlockState(top.below()).is(Blocks.SANDSTONE)) return null;
        BlockPos above = top.above();
        BlockState air = chunk.getBlockState(above);
        if (!air.is(Blocks.AIR) || !chunk.getBlockState(above.above()).is(Blocks.AIR)) return null;

        return switch (mark) {
            case CLAY_CORE -> new Proposal(top, Blocks.TERRACOTTA.defaultBlockState());
            case PALE_MARGIN, OUTCROP -> new Proposal(top, Blocks.SANDSTONE.defaultBlockState());
            case KEEP, SHELTER -> null; // No vegetation pass here.
        };
    }
}
