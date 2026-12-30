package dev.stratafront.world;

import dev.stratafront.Stratafront;
import dev.stratafront.terrain.TerrainEngine;
import dev.stratafront.terrain.TerrainNoise;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import net.minecraft.ReportedException;
import net.minecraft.core.Holder;
import net.minecraft.core.Registry;
import net.minecraft.core.BlockPos.MutableBlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ChunkGeneratorStructureState;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.PoolElementStructurePiece;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructurePiece;
import net.minecraft.world.level.levelgen.structure.StructureSet;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import net.minecraft.world.level.levelgen.structure.TerrainAdjustment;
import net.minecraft.world.level.levelgen.structure.pieces.PiecesContainer;
import net.minecraft.world.level.levelgen.structure.placement.ConcentricRingsStructurePlacement;
import net.minecraft.world.level.levelgen.structure.placement.RandomSpreadStructurePlacement;
import net.minecraft.world.level.levelgen.structure.placement.StructurePlacement;
import net.minecraft.world.level.levelgen.structure.pools.JigsawJunction;
import net.minecraft.world.level.levelgen.structure.structures.MineshaftStructure;

final class OceanStructureGeology {
    static final int MARGIN = 12;
    static final int COVER = 3;
    private static final int WATER_GAP = 2;
    private static final AtomicBoolean WARNED_UNAVAILABLE_STRUCTURE_CHUNK = new AtomicBoolean(false);

    private OceanStructureGeology() {
    }

    static boolean target(Identifier id, TerrainAdjustment adaptation) {
        if (!StructurePlacementRules.isVanillaStructure(id)) {
            return false;
        }

        return switch (id.getPath()) {
            case "trial_chambers" -> adaptation == TerrainAdjustment.ENCAPSULATE;
            case "stronghold" -> adaptation == TerrainAdjustment.BURY;
            default -> false;
        };
    }

    static StructureStart prepare(TerrainEngine terrain, ChunkGeneratorStructureState state, Identifier id, StructureStart start, int minY) {
        if (start.isValid() && target(id, start.getStructure().terrainAdaptation())) {
            boolean trial = id.getPath().equals("trial_chambers");
            int bottom = Integer.MAX_VALUE;
            List<StructurePiece> pieces = start.getPieces();
            if (pieces.isEmpty()) {
                return start;
            }

            for (StructurePiece part : pieces) {
                if (trial && !(part instanceof PoolElementStructurePiece)) {
                    return start;
                }

                bottom = Math.min(bottom, part.getBoundingBox().minY());
            }

            int room = bottom - (minY + (trial ? 10 : 8));
            if (room <= 0) {
                return start;
            }

            int need = 0;

            label76:
            for (StructurePiece part : pieces) {
                BoundingBox box = part.getBoundingBox();
                int maxY = box.maxY();

                for (int j = 0; j < 3; j++) {
                    int z = box.minZ() + (box.maxZ() - box.minZ()) * j / 2;

                    for (int i = 0; i < 3; i++) {
                        int x = box.minX() + (box.maxX() - box.minX()) * i / 2;
                        TerrainEngine.Column c = terrain.sample(x, z);
                        if (c.seaWater()) {
                            need = Math.max(need, maxY + 3 - c.height());
                        }

                        if (need >= room) {
                            break label76;
                        }
                    }
                }
            }

            if (need > 0 && !closeToOtherRoomSystem(state, start, trial)) {
                int dy = -Math.min(need, room);

                for (StructurePiece part : pieces) {
                    part.move(0, dy, 0);
                    if (part instanceof PoolElementStructurePiece pool) {
                        pool.getJunctions().replaceAll(jx -> shifted(jx, dy));
                    }
                }

                return new StructureStart(start.getStructure(), start.getChunkPos(), start.getReferences(), new PiecesContainer(pieces));
            } else {
                return start;
            }
        } else {
            return start;
        }
    }

    static boolean emptyMarineMine(TerrainEngine terrain, Identifier id, StructureStart start) {
        if (StructurePlacementRules.isVanillaStructure(id)
            && "mineshaft".equals(id.getPath())
            && start.getStructure().getClass() == MineshaftStructure.class
            && start.getStructure().terrainAdaptation() == TerrainAdjustment.NONE
            && !start.getPieces().isEmpty()) {
            BoundingBox whole = start.getBoundingBox();
            if (whole.getXSpan() <= 256 && whole.getZSpan() <= 256 && start.getPieces().size() <= 512) {
                int cx = whole.getCenter().getX();
                int cz = whole.getCenter().getZ();
                if (!clearance(terrain.sample(cx, cz), whole)) {
                    return false;
                }

                int total = 0;
                int wet = 0;
                for (StructurePiece part : start.getPieces()) {
                    BoundingBox b = part.getBoundingBox();

                    for (int z0 = b.minZ() & -16; z0 <= b.maxZ(); z0 += 16) {
                        int z = Math.max(b.minZ(), z0) + Math.min(b.maxZ(), z0 + 15) >> 1;

                        for (int x0 = b.minX() & -16; x0 <= b.maxX(); x0 += 16) {
                            int x = Math.max(b.minX(), x0) + Math.min(b.maxX(), x0 + 15) >> 1;
                            total++;
                            if (clearance(terrain.sample(x, z), b)) {
                                wet++;
                            }
                        }
                    }
                }

                return total > 0 && (wet == total || total >= 4 && wet * 10 >= total * 7);
            } else {
                return false;
            }
        } else {
            return false;
        }
    }

    private static boolean clearance(TerrainEngine.Column c, BoundingBox whole) {
        return wetWitness(c.seaWater(), c.height(), c.waterLevel(), whole.minY(), whole.maxY());
    }

    static boolean wetWitness(boolean marine, int bed, int water, int low, int high) {
        int upperFace = high + 1;
        return marine && upperFace >= bed + 2 && upperFace <= water - 5 && low <= high;
    }

    static JigsawJunction shifted(JigsawJunction j, int dy) {
        return new JigsawJunction(j.getSourceX(), j.getSourceGroundY() + dy, j.getSourceZ(), j.getDeltaY(), j.getDestProjection());
    }

    private static boolean closeToOtherRoomSystem(ChunkGeneratorStructureState state, StructureStart start, boolean trial) {
        BoundingBox box = start.getBoundingBox();
        int padBlocks = trial ? 144 : 120;
        int minBx = box.minX() - padBlocks;
        int maxBx = box.maxX() + padBlocks;
        int minBz = box.minZ() - padBlocks;
        int maxBz = box.maxZ() + padBlocks;
        int minCx = Math.floorDiv(minBx, 16);
        int maxCx = Math.floorDiv(maxBx, 16);
        int minCz = Math.floorDiv(minBz, 16);
        int maxCz = Math.floorDiv(maxBz, 16);
        String other = trial ? "strongholds" : "trial_chambers";

        for (Holder<StructureSet> set : state.possibleStructureSets()) {
            ResourceKey<StructureSet> key = (ResourceKey<StructureSet>)set.unwrapKey().orElse(null);
            if (key != null && key.identifier().equals(Identifier.withDefaultNamespace(other))) {
                StructurePlacement placement = ((StructureSet)set.value()).placement();
                if (placement instanceof ConcentricRingsStructurePlacement rings) {
                    List<ChunkPos> origins = safeRingPositions(state, rings);
                    if (origins == null) {
                        return true;
                    }

                    for (ChunkPos pos : origins) {
                        int px = (pos.x() << 4) + 8;
                        int pz = (pos.z() << 4) + 8;
                        if (px >= minBx && px <= maxBx && pz >= minBz && pz <= maxBz) {
                            return true;
                        }
                    }
                } else {
                    if (!(placement instanceof RandomSpreadStructurePlacement random)) {
                        return true;
                    }

                    int spacing = random.spacing();

                    for (int j = Math.floorDiv(minCz, spacing); j <= Math.floorDiv(maxCz, spacing); j++) {
                        for (int i = Math.floorDiv(minCx, spacing); i <= Math.floorDiv(maxCx, spacing); i++) {
                            ChunkPos pos = random.getPotentialStructureChunk(state.getLevelSeed(), i * spacing, j * spacing);
                            int px = (pos.x() << 4) + 8;
                            int pz = (pos.z() << 4) + 8;
                            if (px >= minBx && px <= maxBx && pz >= minBz && pz <= maxBz) {
                                return true;
                            }
                        }
                    }
                }
            }
        }

        return false;
    }

    static int crest(long seed, int x, int z, int bed, int water, int roomTop, double distance) {
        if (!(distance >= 12.0) && roomTop + 3 > bed && bed < water - 2) {
            double fold = TerrainNoise.simplex(seed ^ 2672952395462603045L, x, z, 23.0);
            double grain = TerrainNoise.simplex(seed ^ 4497068112807566955L, x, z, 7.0);
            double t = Math.clamp((distance - 2.75) / 9.25, 0.0, 1.0);
            t = Math.clamp(t + (0.45 * fold + 0.15 * grain) * t * (1.0 - t), 0.0, 1.0);
            int lid = Math.min(water - 2, roomTop + 3 + Math.clamp((int)Math.round(2.0 + 2.5 * fold + grain), 0, 6));
            return bed + (int)Math.round((lid - bed) * (1.0 - t * t * (3.0 - 2.0 * t)));
        } else {
            return bed;
        }
    }

    private static List<ChunkPos> safeRingPositions(ChunkGeneratorStructureState state, ConcentricRingsStructurePlacement rings) {
        try {
            synchronized (state) {
                return state.getRingPositionsFor(rings);
            }
        } catch (RuntimeException e) {
            Stratafront.LOGGER.warn("[StrataFront] Failed reading concentric ring positions safely; skipping room-system shift.", e);
            return null;
        }
    }

    private static void stagedStarts(WorldGenRegion region, int cx, int cz, Registry<Structure> registry, Set<StructureStart> result) {
        int r = 8;
        // Scan already-staged STRUCTURE_STARTS chunks inside the WorldGenRegion window directly instead of
        // calling unsynchronized ChunkGeneratorStructureState.getRingPositionsFor(...) from async terrain workers.
        readOwner(region, cx, cz, cx, cz, registry, result);
        for (int dist = 1; dist <= r; dist++) {
            if (!region.hasChunk(cx + dist, cz) && !region.hasChunk(cx - dist, cz)
                && !region.hasChunk(cx, cz + dist) && !region.hasChunk(cx, cz - dist)) {
                break;
            }
            int available = 0;
            int unavailable = 0;
            for (int dx = -dist; dx <= dist; dx++) {
                if (readOwner(region, cx, cz, cx + dx, cz - dist, registry, result)) {
                    available++;
                } else if (++unavailable >= 2 && available == 0) {
                    return;
                }
                if (readOwner(region, cx, cz, cx + dx, cz + dist, registry, result)) {
                    available++;
                } else if (++unavailable >= 2 && available == 0) {
                    return;
                }
            }
            for (int dz = -dist + 1; dz <= dist - 1; dz++) {
                if (readOwner(region, cx, cz, cx - dist, cz + dz, registry, result)) {
                    available++;
                } else if (++unavailable >= 2 && available == 0) {
                    return;
                }
                if (readOwner(region, cx, cz, cx + dist, cz + dz, registry, result)) {
                    available++;
                } else if (++unavailable >= 2 && available == 0) {
                    return;
                }
            }
        }
    }

    private static boolean readOwner(WorldGenRegion region, int cx, int cz, int x, int z, Registry<Structure> registry, Set<StructureStart> result) {
        int r = 8;
        if (Math.abs((long)x - cx) > r || Math.abs((long)z - cz) > r || !region.hasChunk(x, z)) {
            return false;
        }
        ChunkAccess staged;
        try {
            staged = region.getChunk(x, z, ChunkStatus.STRUCTURE_STARTS, false);
        } catch (ReportedException | IllegalStateException e) {
            if (!StrataGenerator.isUnavailableChunkError(e)) {
                throw e;
            }
            if (WARNED_UNAVAILABLE_STRUCTURE_CHUNK.compareAndSet(false, true)) {
                Stratafront.LOGGER.warn(
                    "[StrataFront] Skipped unavailable ocean structure start chunk ({}, {}) while querying ({}, {}) during concurrent worldgen (logged once).",
                    x, z, cx, cz
                );
            }
            return false;
        }
        if (staged != null) {
            Map<Structure, StructureStart> starts = staged.getAllStarts();
            if (!starts.isEmpty()) {
                for (StructureStart s : starts.values()) {
                    if (s.isValid()) {
                        Structure t = s.getStructure();
                        if (target(registry.getKey(t), t.terrainAdaptation())) {
                            result.add(s);
                        }
                    }
                }
            }
        }
        return true;
    }

    static void apply(
        ChunkAccess chunk, ColumnBlocks[] columns, StructureManager structures, WorldGenRegion region, List<StructureStart> local, long seed, int x0, int z0
    ) {
        int low = Integer.MAX_VALUE;

        for (ColumnBlocks column : columns) {
            TerrainEngine.Column c = column.terrainColumn();
            if (c.seaWater() || c.waterLevel() > c.height()) {
                low = Math.min(low, c.height());
            }
        }

        if (low != Integer.MAX_VALUE) {
            Registry<Structure> registry = structures.registryAccess().lookupOrThrow(Registries.STRUCTURE);
            Set<StructureStart> starts = Collections.newSetFromMap(new IdentityHashMap<>());

            for (StructureStart s : local) {
                if (s.isValid()) {
                    Structure t = s.getStructure();
                    if (target(registry.getKey(t), t.terrainAdaptation())) {
                        starts.add(s);
                    }
                }
            }

            stagedStarts(region, chunk.getPos().x(), chunk.getPos().z(), registry, starts);
            int[] heights = null;

            for (StructureStart start : starts) {
                List<BoundingBox> slope = null;

                for (StructurePiece part : start.getPieces()) {
                    BoundingBox b = part.getBoundingBox();
                    if (b.maxY() + 3 > low) {
                        int reach = 68;
                        if (b.maxX() >= x0 - reach && b.minX() <= x0 + 15 + reach && b.maxZ() >= z0 - reach && b.minZ() <= z0 + 15 + reach) {
                            if (slope == null) {
                                slope = new ArrayList<>(32);
                            }

                            slope.add(b);
                            int left = Math.max(x0, b.minX() - 12 + 1);
                            int right = Math.min(x0 + 15, b.maxX() + 12 - 1);
                            int near = Math.max(z0, b.minZ() - 12 + 1);
                            int far = Math.min(z0 + 15, b.maxZ() + 12 - 1);
                            if (left <= right && near <= far) {
                                for (int z = near; z <= far; z++) {
                                    int dz = Math.max(0, Math.max(z - b.maxZ(), b.minZ() - z));

                                    for (int x = left; x <= right; x++) {
                                        int i = (z - z0) * 16 + x - x0;
                                        TerrainEngine.Column c = columns[i].terrainColumn();
                                        if ((c.seaWater() || c.waterLevel() > c.height()) && b.maxY() + 3 > c.height()) {
                                            int dx = Math.max(0, Math.max(x - b.maxX(), b.minX() - x));
                                            int y = crest(seed, x, z, c.height(), c.waterLevel(), b.maxY(), Math.sqrt(dx * dx + dz * dz));
                                            if (y > c.height()) {
                                                if (heights == null) {
                                                    heights = new int[256];
                                                }

                                                heights[i] = Math.max(heights[i], y - c.height());
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                if (slope != null) {
                    int ownerX = start.getChunkPos().getMinBlockX() + 8;
                    int ownerZ = start.getChunkPos().getMinBlockZ() + 8;

                    for (int i = 0; i < columns.length; i++) {
                        TerrainEngine.Column c = columns[i].terrainColumn();
                        if (c.seaWater()) {
                            int y = MarineRockApron.top(seed, x0 + (i & 15), z0 + (i >>> 4), c.height(), c.waterLevel(), ownerX, ownerZ, slope);
                            if (y > c.height()) {
                                if (heights == null) {
                                    heights = new int[256];
                                }

                                heights[i] = Math.max(heights[i], y - c.height());
                            }
                        }
                    }
                }
            }

            if (heights != null) {
                MutableBlockPos pos = new MutableBlockPos();

                for (int i = 0; i < heights.length; i++) {
                    if (heights[i] > 0) {
                        ColumnBlocks column = columns[i];
                        int x = x0 + (i & 15);
                        int z = z0 + (i >>> 4);
                        int bed = column.terrainColumn().height();
                        int topY = bed + heights[i];
                        int sealLo = Math.max(chunk.getMinY() + 4, bed - 3);
                        for (int y = sealLo; y <= bed; y++) {
                            BlockState state = chunk.getBlockState(pos.set(x, y, z));
                            if (state.isAir() || state.is(Blocks.WATER)) {
                                chunk.setBlockState(pos, column.rockAt(y), 0);
                            }
                        }

                        for (int y = bed + 1; y <= topY; y++) {
                            BlockState state = chunk.getBlockState(pos.set(x, y, z));
                            if (state.is(Blocks.WATER) && state.getFluidState().isSource()) {
                                BlockState fill = y == topY ? column.surfaceBlock() : column.rockAt(y);
                                chunk.setBlockState(pos, fill, 0);
                            }
                        }
                    }
                }
            }
        }
    }
}
