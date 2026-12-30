package dev.stratafront.world;

import dev.stratafront.terrain.BiomeKind;
import dev.stratafront.terrain.DryHollows;
import dev.stratafront.terrain.JungleSoil;
import dev.stratafront.terrain.TerrainEngine;
import dev.stratafront.terrain.TerrainNoise;
import dev.stratafront.terrain.WorldOption;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.LongAdder;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeManager;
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
    private static final int TARGET_DESERT = 1;
    private static final int TARGET_JUNGLE = 2;
    private static final int TARGET_TSINGY = 4;

    /** Lazy biome key holder so unit tests invoking pure helpers never initialize Minecraft registries. */
    private static final class Keys {
        static final ResourceKey<Biome> TSINGY_SPIRES = ResourceKey.create(
            Registries.BIOME, Identifier.parse(BiomeKind.TSINGY_SPIRES.id()));
    }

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
        boolean waterWindTraces = generator.settings().waterWindTracesEnabled();
        boolean tsingy = waterWindTraces && (jungle || ferns);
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
        int targets = targetBiomes(chunk, desert, jungle || ferns, tsingy);
        if (targets == 0) {
            recordSkip(SkipReason.NO_TARGET_BIOME);
            return;
        }
        boolean hasDesert = (targets & TARGET_DESERT) != 0;
        boolean hasJungle = (targets & TARGET_JUNGLE) != 0;
        boolean hasTsingy = (targets & TARGET_TSINGY) != 0;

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
        if (ferns && hasJungle) JungleFernSurvey.place(chunk, around, protectedAreas, biomes, terrain, level.getSeed());
        boolean runDesert = desert && hasDesert;
        boolean runJungle = jungle && hasJungle;
        boolean runTsingy = tsingy && hasTsingy;
        if (!runDesert && !runJungle && !runTsingy) return;
        var field = runDesert ? new DryHollows(level.getSeed(), terrain.settings(), terrain.bounds().seaLevel()) : null;
        var soil = runJungle ? new JungleSoil(level.getSeed(), terrain.settings()) : null;
        for (int z = cz * 16; z < cz * 16 + 16; z++) {
            for (int x = cx * 16; x < cx * 16 + 16; x++) {
                var column = terrain.sample(x, z);
                if (runTsingy && column.biome() == BiomeKind.TSINGY_SPIRES) {
                    applyTsingyFloor(chunk, protectedAreas, biomes, terrain, level.getSeed(),
                        x, z, column, jungle, ferns);
                    continue;
                }
                Proposal p;
                if (soil != null && column.biome() == BiomeKind.JUNGLE) {
                    p = inspectJungle(chunk, protectedAreas, soil, x, z, column);
                    if (p == null || !biomes.getBiome(p.target()).is(Biomes.JUNGLE)) continue;
                } else {
                    if (field == null) continue;
                    p = inspect(chunk, protectedAreas, field, x, z, column, waterWindTraces, level.getSeed());
                    if (p == null || !biomes.getBiome(p.target()).is(Biomes.DESERT)
                        || chunk.getHeight(Heightmap.Types.MOTION_BLOCKING, x & 15, z & 15) != p.target().getY()) continue;
                }
                // Full opaque cube for full opaque cube. Never change fluid, headroom or neighbours.
                chunk.setBlockState(p.target(), p.after(), Block.UPDATE_SKIP_ALL_SIDEEFFECTS);
            }
        }
    }

    private static int targetBiomes(ChunkAccess c, boolean desert, boolean jungle, boolean tsingy) {
        int found = 0;
        int want = (desert ? TARGET_DESERT : 0) | (jungle ? TARGET_JUNGLE : 0) | (tsingy ? TARGET_TSINGY : 0);
        for (var section : c.getSections()) {
            var biomes = section.getBiomes();
            if (desert && (found & TARGET_DESERT) == 0 && biomes.maybeHas(b -> b.is(Biomes.DESERT))) {
                found |= TARGET_DESERT;
            }
            if (jungle && (found & TARGET_JUNGLE) == 0 && biomes.maybeHas(b -> b.is(Biomes.JUNGLE))) {
                found |= TARGET_JUNGLE;
            }
            if (tsingy && (found & TARGET_TSINGY) == 0 && biomes.maybeHas(b -> b.is(Keys.TSINGY_SPIRES))) {
                found |= TARGET_TSINGY;
            }
            if (found == want) {
                break;
            }
        }
        return found;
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

    /**
     * V08 Tsingy canyon floor survey: damp moss/humus rock-base rims and sunlit fern swaps
     * without ever placing solid obstacles above ground or narrowing any canyon exit.
     */
    private static void applyTsingyFloor(LevelChunk chunk, List<BoundingBox> boxes, BiomeManager biomes,
                                         TerrainEngine terrain, long seed, int x, int z,
                                         TerrainEngine.Column column, boolean jungle, boolean ferns) {
        int y = column.height();
        if (y <= chunk.getMinY() || y + 2 >= chunk.getMaxY()) return;
        double tsingyLift = terrain.tsingyLiftAt(x, z, column);
        if (tsingyLift >= 1.35) return;

        int clearance = clearance(boxes, x, z);
        if (clearance <= 0) return;

        BlockPos top = new BlockPos(x, y, z);
        if (!chunk.getNoiseBiome(x >> 2, y >> 2, z >> 2).is(Keys.TSINGY_SPIRES)
            || !biomes.getBiome(top).is(Keys.TSINGY_SPIRES)) return;

        BlockState ground = chunk.getBlockState(top);
        if (!ground.is(Blocks.GRASS_BLOCK) && !ground.is(Blocks.MOSS_BLOCK)) return;

        BlockPos belowPos = top.below();
        BlockState below = chunk.getBlockState(belowPos);
        if (!below.getFluidState().isEmpty() || !below.isCollisionShapeFullBlock(chunk, belowPos)) return;

        BlockPos abovePos = top.above();
        BlockState plant = chunk.getBlockState(abovePos);
        boolean isAir = plant.is(Blocks.AIR);
        boolean isShortGrass = plant.is(Blocks.SHORT_GRASS);
        if (!isAir && !isShortGrass) return;
        if (!chunk.getBlockState(abovePos.above()).is(Blocks.AIR)) return;

        int leaves = canopy(chunk, top);
        BlockState afterGround = ground;
        if (jungle && ground.is(Blocks.GRASS_BLOCK)) {
            JungleSoil.Finish finish = JungleSoil.sampleTsingyTransition(
                seed, x, z, column, tsingyLift, leaves, clearance);
            BlockState replacement = switch (finish) {
                case MOSS -> Blocks.MOSS_BLOCK.defaultBlockState();
                case HUMUS -> (TerrainNoise.hash(seed ^ 0x7a31bL, x, z) & 1L) == 0L
                    ? Blocks.PODZOL.defaultBlockState()
                    : Blocks.ROOTED_DIRT.defaultBlockState();
                case OPEN, KEEP -> null;
            };
            if (replacement != null) {
                chunk.setBlockState(top, replacement, Block.UPDATE_SKIP_ALL_SIDEEFFECTS);
                afterGround = replacement;
            }
        }

        // Sunlit light-window openings: swap existing non-blocking SHORT_GRASS to FERN.
        if (ferns && isShortGrass && leaves == 0 && tsingyLift < 0.65
            && afterGround.is(BlockTags.SUPPORTS_VEGETATION)
            && biomes.getBiome(abovePos).is(Keys.TSINGY_SPIRES)
            && TerrainNoise.simplex(seed + 2293L, x, z, 11.0) > -0.15) {
            BlockState grass = Blocks.SHORT_GRASS.defaultBlockState();
            BlockState fern = Blocks.FERN.defaultBlockState();
            if (grass.getLightDampening() == fern.getLightDampening()
                && grass.getLightEmission() == fern.getLightEmission()
                && grass.propagatesSkylightDown() == fern.propagatesSkylightDown()
                && grass.getCollisionShape(chunk, abovePos).isEmpty()
                && fern.getCollisionShape(chunk, abovePos).isEmpty()) {
                chunk.setBlockState(abovePos, fern, Block.UPDATE_SKIP_ALL_SIDEEFFECTS);
            }
        }
    }

    static Proposal inspect(ChunkAccess chunk, List<BoundingBox> boxes, DryHollows field,
                            int x, int z, TerrainEngine.Column column) {
        return inspect(chunk, boxes, field, x, z, column, false, 0L);
    }

    static Proposal inspect(ChunkAccess chunk, List<BoundingBox> boxes, DryHollows field,
                            int x, int z, TerrainEngine.Column column,
                            boolean waterWindTraces, long seed) {
        int y = column.height();
        if ((x >> 4) != chunk.getPos().x() || (z >> 4) != chunk.getPos().z()
            || y <= chunk.getMinY() || y + 2 >= chunk.getMaxY()) return null;
        DryHollows.Mark raw = field.sample(x, z, column);
        DryHollows.Mark mark = field.weathered(x, z, raw);
        boolean shelter = waterWindTraces && raw == DryHollows.Mark.SHELTER
            && column.biome() == BiomeKind.DESERT;
        if ((mark == DryHollows.Mark.KEEP && !shelter) || protectedFootprint(boxes, x, z)
            || !chunk.getNoiseBiome(x >> 2, y >> 2, z >> 2).is(Biomes.DESERT)) return null;

        BlockPos top = new BlockPos(x, y, z);
        BlockState ground = chunk.getBlockState(top);
        BlockPos belowPos = top.below();
        BlockState below = chunk.getBlockState(belowPos);
        BlockPos above = top.above();
        BlockState air = chunk.getBlockState(above);
        if (!air.is(Blocks.AIR) || !chunk.getBlockState(above.above()).is(Blocks.AIR)) return null;

        if (shelter) {
            // V09 Desert sheltered dune-trough pocket: strictly DESERT, solid non-falling support below.
            boolean validFloor = ground.is(Blocks.SAND) || ground.is(Blocks.SANDSTONE);
            boolean solidSupport = below.is(Blocks.SANDSTONE) || below.is(Blocks.SMOOTH_SANDSTONE)
                || (below.getFluidState().isEmpty()
                    && below.isCollisionShapeFullBlock(chunk, belowPos)
                    && !below.is(Blocks.SAND) && !below.is(Blocks.RED_SAND) && !below.is(Blocks.GRAVEL));
            if (!validFloor || !solidSupport) return null;
            BlockState pocket = (TerrainNoise.hash(seed ^ 0x5be17eL, x, z) & 3L) == 0L
                ? Blocks.PACKED_MUD.defaultBlockState()
                : Blocks.SMOOTH_SANDSTONE.defaultBlockState();
            return new Proposal(top, pocket);
        }

        // Check the actual sand/sandstone stack and empty headroom, not the height prediction.
        // In particular do not replace the support under a cactus, a plant or placed clutter.
        if (!ground.is(Blocks.SAND) || !below.is(Blocks.SANDSTONE)) return null;

        return switch (mark) {
            case CLAY_CORE -> new Proposal(top, Blocks.TERRACOTTA.defaultBlockState());
            case PALE_MARGIN, OUTCROP -> new Proposal(top, Blocks.SANDSTONE.defaultBlockState());
            case KEEP, SHELTER -> null; // No vegetation pass here.
        };
    }
}
