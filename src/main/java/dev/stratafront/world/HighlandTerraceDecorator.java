package dev.stratafront.world;

import dev.stratafront.clutter.ClutterBlocks;
import dev.stratafront.terrain.BiomeKind;
import dev.stratafront.terrain.MountainWaterfalls;
import dev.stratafront.terrain.TerrainEngine;
import dev.stratafront.terrain.TerrainNoise;
import dev.stratafront.trees.ForestDecorator;
import dev.stratafront.wetland.WetlandBlocks;
import net.minecraft.world.level.block.SweetBerryBushBlock;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.ReportedException;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.RandomizableContainer;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RotatedPillarBlock;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.SlabType;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.GenerationStep;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructurePiece;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import net.minecraft.world.level.levelgen.structure.TerrainAdjustment;

/**
 * Adds two complementary realism & exploration features on rocky hill/mountain slopes:
 * 1. Smart natural rock slabs strictly on 1-block walkable steps of gentle-to-medium stone slopes
 *    (Terralith Highlands style, matched to exact host rock: stone/andesite/granite/diorite/tuff/deepslate/sandstone).
 * 2. Rare deterministic Highland Pocket Camps nestled inside terraced stone slopes:
 *    a flat rocky shelf holding a crystal alpine mini-lake, lush grass ring, 3 custom StrataFront trees,
 *    and an intact biome-matched vanilla Minecraft 26.3 abandoned_camp NBT tent with loot, campfire, and log seats.
 */
public final class HighlandTerraceDecorator {
    private static final int MEADOW_GRID = 240;
    private static final int MEADOW_REACH = 30;
    private static final int CAMP_GRID = 192;
    private static final int CAMP_REACH = 46;
    private static final int CAMP_MIN_Y = 700;
    private static final int[][] CARDINAL_4 = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
    private static final BlockState AIR = Blocks.AIR.defaultBlockState();
    private static final ConcurrentHashMap<String, CachedTent> TENT_CACHE = new ConcurrentHashMap<>();
    private static final CachedTent EMPTY_TENT = new CachedTent(new TentBlock[0]);

    private record TentBlock(int dx, int dy, int dz, BlockState state, CompoundTag blockEntityNbt, String lootTableId) {}
    private record CachedTent(TentBlock[] blocks) {}

    private HighlandTerraceDecorator() {}

    /** Clears parsed tent NBT templates during aggressive memory pressure trims or world exit. */
    public static void clearCaches() {
        TENT_CACHE.clear();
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
        int x0 = chunk.getPos().getMinBlockX();
        int z0 = chunk.getPos().getMinBlockZ();
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();

        placeSlopeSlabs(chunk, terrain, seed, x0, z0, structureBoxes, pos);
        placeAlpinePocketMeadows(level, chunk, terrain, seed, x0, z0, structureBoxes, pos);
        if (terrain.settings().isV4OrLater()) {
            placeRiverBaseTerraces(chunk, terrain, seed, x0, z0, structureBoxes, pos);
            placeCastleCliffLedges(chunk, terrain, seed, x0, z0, structureBoxes, pos);
        }
        placeHighAltitudeCamps(level, chunk, terrain, seed, x0, z0, structureBoxes, pos);
    }

    private static final int RIVER_TERRACE_GRID = 160;
    private static final int RIVER_TERRACE_REACH = 22;
    private static final int CLIFF_LEDGE_GRID = 224;
    private static final int CLIFF_LEDGE_REACH = 20;

    /**
     * Suppresses tree placement on flat v4+ river base terraces AND mid-cliff castle ledges
     * (including outer warp/blend ring) so trees never float above cuts or get buried in stone shelves.
     */
    public static boolean blocksTreeAt(TerrainEngine terrain, long seed, int x, int z) {
        if (terrain == null || !terrain.settings().isV4OrLater()) {
            return false;
        }
        int sea = terrain.bounds().seaLevel();
        // 1. River base terraces
        int rReach = RIVER_TERRACE_REACH + 4;
        int gx0 = Math.floorDiv(x - rReach, RIVER_TERRACE_GRID);
        int gx1 = Math.floorDiv(x + rReach, RIVER_TERRACE_GRID);
        int gz0 = Math.floorDiv(z - rReach, RIVER_TERRACE_GRID);
        int gz1 = Math.floorDiv(z + rReach, RIVER_TERRACE_GRID);
        for (int gz = gz0; gz <= gz1; gz++) {
            for (int gx = gx0; gx <= gx1; gx++) {
                long bits = TerrainNoise.hash(seed ^ 0x52544552L, gx, gz);
                if (TerrainNoise.unit(bits) > 0.42) continue;
                int ax = gx * RIVER_TERRACE_GRID + 20 + (int) (TerrainNoise.unit(TerrainNoise.mix(bits + 1)) * (RIVER_TERRACE_GRID - 40));
                int az = gz * RIVER_TERRACE_GRID + 20 + (int) (TerrainNoise.unit(TerrainNoise.mix(bits + 2)) * (RIVER_TERRACE_GRID - 40));
                double dx = x - ax;
                double dz = z - az;
                double outerR = 10.0 + TerrainNoise.unit(TerrainNoise.mix(bits + 3)) * 5.0 + 6.5;
                if (dx * dx + dz * dz > outerR * outerR) continue;
                TerrainEngine.Column center = terrain.sample(ax, az);
                if (isRiverTerraceCenter(terrain, center, sea)
                    && !terrain.hasWonderNear(ax, az)
                    && !terrain.yellowstoneAt(ax, az, center).present()) {
                    return true;
                }
            }
        }
        // 2. Mid-cliff castle ledges
        int cReach = CLIFF_LEDGE_REACH + 4;
        int cgx0 = Math.floorDiv(x - cReach, CLIFF_LEDGE_GRID);
        int cgx1 = Math.floorDiv(x + cReach, CLIFF_LEDGE_GRID);
        int cgz0 = Math.floorDiv(z - cReach, CLIFF_LEDGE_GRID);
        int cgz1 = Math.floorDiv(z + cReach, CLIFF_LEDGE_GRID);
        for (int gz = cgz0; gz <= cgz1; gz++) {
            for (int gx = cgx0; gx <= cgx1; gx++) {
                long bits = TerrainNoise.hash(seed ^ 0x434C494646L, gx, gz);
                if (TerrainNoise.unit(bits) > 0.34) continue;
                int ax = gx * CLIFF_LEDGE_GRID + 24 + (int) (TerrainNoise.unit(TerrainNoise.mix(bits + 1)) * (CLIFF_LEDGE_GRID - 48));
                int az = gz * CLIFF_LEDGE_GRID + 24 + (int) (TerrainNoise.unit(TerrainNoise.mix(bits + 2)) * (CLIFF_LEDGE_GRID - 48));
                double dx = x - ax;
                double dz = z - az;
                double outerR = 9.0 + TerrainNoise.unit(TerrainNoise.mix(bits + 3)) * 5.0 + 5.8;
                if (dx * dx + dz * dz > outerR * outerR) continue;
                TerrainEngine.Column center = terrain.sample(ax, az);
                if (isCastleCliffCenter(terrain, seed, center, ax, az, sea)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean isCastleCliffCenter(
        TerrainEngine terrain, long seed, TerrainEngine.Column center, int ax, int az, int sea
    ) {
        int padY = center.height();
        return center.waterLevel() <= padY
            && !center.river()
            && !center.lake()
            && !center.underground().present()
            && padY >= sea + 50
            && padY <= sea + 180
            && center.slope() >= 0.34
            && center.slope() <= 0.85
            && !terrain.hasWonderNear(ax, az)
            && !terrain.yellowstoneAt(ax, az, center).present()
            && !MountainWaterfalls.carvesColumn(terrain, seed, ax, az);
    }

    private static void clearSoftVegetationAbove(ChunkAccess chunk, int wx, int baseY, int wz, int maxY, BlockPos.MutableBlockPos pos) {
        for (int y = baseY + 1; y <= Math.min(maxY, baseY + 3); y++) {
            pos.set(wx, y, wz);
            BlockState st = chunk.getBlockState(pos);
            if (st.isAir()) {
                break;
            }
            if (!st.isSolid() && st.getFluidState().isEmpty()) {
                chunk.setBlockState(pos, Blocks.AIR.defaultBlockState());
            } else {
                break;
            }
        }
    }

    private static boolean isRiverTerraceCenter(TerrainEngine terrain, TerrainEngine.Column c, int sea) {
        int h = c.height();
        return c.waterLevel() <= h
            && !c.river()
            && !c.lake()
            && !c.waterfall()
            && !c.underground().present()
            && h >= sea + 4
            && h <= sea + 45
            && c.riverInfluence() >= 0.14
            && c.riverInfluence() <= 0.62
            && c.slope() >= 0.06
            && c.slope() <= 0.36
            && c.biome() != BiomeKind.VOLCANIC_CALDERA
            && c.biome() != BiomeKind.TSINGY_SPIRES;
    }

    private static void placeRiverBaseTerraces(
        ChunkAccess chunk, TerrainEngine terrain, long seed, int x0, int z0, List<BoundingBox> structureBoxes, BlockPos.MutableBlockPos pos
    ) {
        int sea = terrain.bounds().seaLevel();
        int gx0 = Math.floorDiv(x0 - RIVER_TERRACE_REACH, RIVER_TERRACE_GRID);
        int gx1 = Math.floorDiv(x0 + 15 + RIVER_TERRACE_REACH, RIVER_TERRACE_GRID);
        int gz0 = Math.floorDiv(z0 - RIVER_TERRACE_REACH, RIVER_TERRACE_GRID);
        int gz1 = Math.floorDiv(z0 + 15 + RIVER_TERRACE_REACH, RIVER_TERRACE_GRID);
        int minY = chunk.getMinY() + 2;
        int maxY = chunk.getMaxY() - 3;

        for (int gz = gz0; gz <= gz1; gz++) {
            for (int gx = gx0; gx <= gx1; gx++) {
                long bits = TerrainNoise.hash(seed ^ 0x52544552L, gx, gz);
                if (TerrainNoise.unit(bits) > 0.42) continue;
                int ax = gx * RIVER_TERRACE_GRID + 20 + (int) (TerrainNoise.unit(TerrainNoise.mix(bits + 1)) * (RIVER_TERRACE_GRID - 40));
                int az = gz * RIVER_TERRACE_GRID + 20 + (int) (TerrainNoise.unit(TerrainNoise.mix(bits + 2)) * (RIVER_TERRACE_GRID - 40));
                if (ax + RIVER_TERRACE_REACH < x0 || ax - RIVER_TERRACE_REACH > x0 + 15
                    || az + RIVER_TERRACE_REACH < z0 || az - RIVER_TERRACE_REACH > z0 + 15) {
                    continue;
                }
                TerrainEngine.Column center = terrain.sample(ax, az);
                if (!isRiverTerraceCenter(terrain, center, sea)) continue;
                int padY = center.height();
                if (terrain.hasWonderNear(ax, az) || terrain.yellowstoneAt(ax, az).present()) continue;

                double rad = 10.0 + TerrainNoise.unit(TerrainNoise.mix(bits + 3)) * 5.0;
                double outerRad = rad + 4.5;
                int bound = (int) Math.ceil(outerRad + 1.6);
                int minX = Math.max(x0, ax - bound);
                int maxX = Math.min(x0 + 15, ax + bound);
                int minZ = Math.max(z0, az - bound);
                int maxZ = Math.min(z0 + 15, az + bound);

                for (int wz = minZ; wz <= maxZ; wz++) {
                    for (int wx = minX; wx <= maxX; wx++) {
                        double dx = wx - ax;
                        double dz = wz - az;
                        double warp = 1.6 * TerrainNoise.simplex(bits ^ 0x71L, wx, wz, 14.0);
                        double dist = Math.hypot(dx, dz) + warp;
                        if (dist >= outerRad) continue;
                        TerrainEngine.Column col = terrain.sample(wx, wz);
                        if (col.waterLevel() > col.height()
                            || col.river()
                            || col.lake()
                            || inStructure(structureBoxes, wx, padY, wz)
                            || terrain.wonderAt(wx, wz).present()
                            || terrain.yellowstoneAt(wx, wz).present()
                            || terrain.microgeomorphology().blocksTreeAt(wx, wz)
                            || RiverBridgeDecorator.blocksTreeAt(terrain, col, seed, wx, wz)) {
                            continue;
                        }
                        int origY = col.height();
                        double blend = dist <= rad ? 1.0 : 1.0 - smoothstep((dist - rad) / (outerRad - rad));
                        int targetY = (int) Math.round(origY + (padY - origY) * blend);
                        targetY = Math.clamp(targetY, Math.max(minY, origY - 6), Math.min(maxY, origY + 6));
                        if (targetY == origY) continue;

                        BlockState top = col.biome() == BiomeKind.DESERT ? Blocks.SANDSTONE.defaultBlockState() : Blocks.GRASS_BLOCK.defaultBlockState();
                        BlockState sub = col.biome() == BiomeKind.DESERT ? Blocks.SANDSTONE.defaultBlockState() : Blocks.DIRT.defaultBlockState();
                        if (targetY > origY) {
                            clearSoftVegetationAbove(chunk, wx, origY, wz, maxY, pos);
                            for (int y = origY; y < targetY; y++) {
                                pos.set(wx, y, wz);
                                BlockState fill = (targetY - y <= 2) ? sub : Blocks.COBBLESTONE.defaultBlockState();
                                chunk.setBlockState(pos, fill);
                            }
                            pos.set(wx, targetY, wz);
                            chunk.setBlockState(pos, top);
                            clearSoftVegetationAbove(chunk, wx, targetY, wz, maxY, pos);
                        } else {
                            clearSoftVegetationAbove(chunk, wx, origY, wz, maxY, pos);
                            for (int y = origY; y > targetY; y--) {
                                pos.set(wx, y, wz);
                                if (!chunk.getBlockState(pos).getFluidState().isEmpty()) break;
                                chunk.setBlockState(pos, Blocks.AIR.defaultBlockState());
                            }
                            pos.set(wx, targetY, wz);
                            chunk.setBlockState(pos, top);
                            if (targetY - 1 >= minY) {
                                pos.set(wx, targetY - 1, wz);
                                chunk.setBlockState(pos, sub);
                            }
                        }
                    }
                }
            }
        }
    }

    /**
     * Mid-cliff flat stone castle ledges (Y = sea+50 .. sea+180) with natural rocky rim & slab trim,
     * completely clean of tents or artificial clutter so players can build clifftop fortresses.
     */
    private static void placeCastleCliffLedges(
        ChunkAccess chunk, TerrainEngine terrain, long seed, int x0, int z0, List<BoundingBox> structureBoxes, BlockPos.MutableBlockPos pos
    ) {
        int sea = terrain.bounds().seaLevel();
        int gx0 = Math.floorDiv(x0 - CLIFF_LEDGE_REACH, CLIFF_LEDGE_GRID);
        int gx1 = Math.floorDiv(x0 + 15 + CLIFF_LEDGE_REACH, CLIFF_LEDGE_GRID);
        int gz0 = Math.floorDiv(z0 - CLIFF_LEDGE_REACH, CLIFF_LEDGE_GRID);
        int gz1 = Math.floorDiv(z0 + 15 + CLIFF_LEDGE_REACH, CLIFF_LEDGE_GRID);
        int minY = chunk.getMinY() + 2;
        int maxY = chunk.getMaxY() - 3;

        for (int gz = gz0; gz <= gz1; gz++) {
            for (int gx = gx0; gx <= gx1; gx++) {
                long bits = TerrainNoise.hash(seed ^ 0x434C494646L, gx, gz);
                if (TerrainNoise.unit(bits) > 0.34) continue;
                int ax = gx * CLIFF_LEDGE_GRID + 24 + (int) (TerrainNoise.unit(TerrainNoise.mix(bits + 1)) * (CLIFF_LEDGE_GRID - 48));
                int az = gz * CLIFF_LEDGE_GRID + 24 + (int) (TerrainNoise.unit(TerrainNoise.mix(bits + 2)) * (CLIFF_LEDGE_GRID - 48));
                if (ax + CLIFF_LEDGE_REACH < x0 || ax - CLIFF_LEDGE_REACH > x0 + 15
                    || az + CLIFF_LEDGE_REACH < z0 || az - CLIFF_LEDGE_REACH > z0 + 15) {
                    continue;
                }
                TerrainEngine.Column center = terrain.sample(ax, az);
                if (!isCastleCliffCenter(terrain, seed, center, ax, az, sea)) {
                    continue;
                }
                int padY = center.height();

                double rad = 9.0 + TerrainNoise.unit(TerrainNoise.mix(bits + 3)) * 5.0;
                double outerRad = rad + 4.0;
                int bound = (int) Math.ceil(outerRad + 1.4);
                int minX = Math.max(x0, ax - bound);
                int maxX = Math.min(x0 + 15, ax + bound);
                int minZ = Math.max(z0, az - bound);
                int maxZ = Math.min(z0 + 15, az + bound);

                for (int wz = minZ; wz <= maxZ; wz++) {
                    for (int wx = minX; wx <= maxX; wx++) {
                        double dx = wx - ax;
                        double dz = wz - az;
                        double warp = 1.4 * TerrainNoise.simplex(bits ^ 0x83L, wx, wz, 12.0);
                        double dist = Math.hypot(dx, dz) + warp;
                        if (dist >= outerRad) continue;
                        TerrainEngine.Column col = terrain.sample(wx, wz);
                        if (col.waterLevel() > col.height()
                            || col.river()
                            || col.lake()
                            || inStructure(structureBoxes, wx, padY, wz)
                            || terrain.wonderAt(wx, wz).present()
                            || terrain.yellowstoneAt(wx, wz).present()
                            || terrain.microgeomorphology().blocksTreeAt(wx, wz)
                            || RiverBridgeDecorator.blocksTreeAt(terrain, col, seed, wx, wz)) {
                            continue;
                        }
                        int origY = col.height();
                        double blend = dist <= rad ? 1.0 : 1.0 - smoothstep((dist - rad) / (outerRad - rad));
                        int targetY = (int) Math.round(origY + (padY - origY) * blend);
                        targetY = Math.clamp(targetY, Math.max(minY, origY - 8), Math.min(maxY, origY + 9));
                        if (targetY == origY) continue;

                        long ch = TerrainNoise.hash(bits ^ 0x99L, wx, wz);
                        BlockState rockTop = dist > rad - 1.4
                            ? ((ch & 3L) == 0L ? Blocks.COBBLESTONE.defaultBlockState() : Blocks.ANDESITE.defaultBlockState())
                            : ((ch & 3L) == 0L ? Blocks.ANDESITE.defaultBlockState() : Blocks.STONE.defaultBlockState());
                        if (targetY > origY) {
                            clearSoftVegetationAbove(chunk, wx, origY, wz, maxY, pos);
                            for (int y = origY; y < targetY; y++) {
                                pos.set(wx, y, wz);
                                chunk.setBlockState(pos, (y & 1) == 0 ? Blocks.STONE.defaultBlockState() : Blocks.ANDESITE.defaultBlockState());
                            }
                            pos.set(wx, targetY, wz);
                            chunk.setBlockState(pos, rockTop);
                            clearSoftVegetationAbove(chunk, wx, targetY, wz, maxY, pos);
                        } else {
                            clearSoftVegetationAbove(chunk, wx, origY, wz, maxY, pos);
                            for (int y = origY; y > targetY; y--) {
                                pos.set(wx, y, wz);
                                if (!chunk.getBlockState(pos).getFluidState().isEmpty()) break;
                                chunk.setBlockState(pos, Blocks.AIR.defaultBlockState());
                            }
                            pos.set(wx, targetY, wz);
                            chunk.setBlockState(pos, rockTop);
                        }
                    }
                }
            }
        }
    }

    private static void placeSlopeSlabs(ChunkAccess chunk, TerrainEngine terrain, long seed,
                                        int x0, int z0, List<BoundingBox> structureBoxes,
                                        BlockPos.MutableBlockPos pos) {
        int minY = chunk.getMinY() + 2;
        int maxY = chunk.getMaxY() - 3;

        for (int lz = 0; lz < 16; lz++) {
            int wz = z0 + lz;
            for (int lx = 0; lx < 16; lx++) {
                int wx = x0 + lx;
                TerrainEngine.Column col = terrain.sample(wx, wz);
                if (col.waterLevel() > col.height()) continue;
                double slope = col.slope();
                // Gentle-to-medium slopes only (never flat plains, never sheer vertical cliffs)
                if (slope < 0.22 || slope > 0.72) continue;

                int y = col.height();
                if (y < minY || y > maxY) continue;
                if (inStructure(structureBoxes, wx, y + 1, wz)) continue;
                if (terrain.settings().isV4OrLater()
                    && (terrain.wonderAt(wx, wz).present()
                        || (col.biome() == BiomeKind.YELLOWSTONE_BASIN && terrain.yellowstoneAt(wx, wz).present())
                        || (col.biome() == BiomeKind.SALT_DESERT && terrain.saltDesertLakeAt(wx, wz).present()))) {
                    continue;
                }

                // Subtle organic cluster mask so slabs read as natural rock ledges instead of synthetic tiling
                double cluster = 0.5 + 0.5 * TerrainNoise.simplex(seed ^ 0x51ab42L, wx, wz, 13.0);
                if (cluster < 0.34) continue;

                BlockState ground = chunk.getBlockState(pos.set(wx, y, wz));
                BlockState slab = matchingSlab(ground);
                if (slab == null) continue; // STRICTLY stone/rock hosts only — never on grass/dirt/sand/snow!
                if (!chunk.getBlockState(pos.set(wx, y + 1, wz)).isAir()) continue;

                // Verify genuine 1-block walkable rock step (at least 1 neighbor at y+1, 0 cliff walls >= y+3, >=1 neighbor <= y)
                int upOne = 0;
                int lowerOrEq = 0;
                boolean cliffWall = false;
                for (int[] d : CARDINAL_4) {
                    int nx = wx + d[0];
                    int nz = wz + d[1];
                    int ny = terrain.sample(nx, nz).height();
                    int diff = ny - y;
                    if (diff >= 3) {
                        cliffWall = true;
                        break;
                    }
                    if (diff == 1) {
                        // Prefer slab material matching the upper riser block when in-chunk
                        if (nx >= x0 && nx < x0 + 16 && nz >= z0 && nz < z0 + 16) {
                            BlockState riser = chunk.getBlockState(pos.set(nx, ny, nz));
                            BlockState riserSlab = matchingSlab(riser);
                            if (riserSlab != null) {
                                slab = riserSlab;
                                upOne++;
                            }
                        } else {
                            upOne++;
                        }
                    } else if (diff <= 0) {
                        lowerOrEq++;
                    }
                }
                if (!cliffWall && upOne >= 1 && upOne <= 2 && lowerOrEq >= 1) {
                    chunk.setBlockState(pos.set(wx, y + 1, wz), slab);
                }
            }
        }
    }

    private static BlockState matchingSlab(BlockState host) {
        Block b = host.getBlock();
        Block slab = null;
        if (b == Blocks.STONE) slab = Blocks.STONE_SLAB;
        else if (b == Blocks.ANDESITE) slab = Blocks.ANDESITE_SLAB;
        else if (b == Blocks.DIORITE) slab = Blocks.DIORITE_SLAB;
        else if (b == Blocks.GRANITE) slab = Blocks.GRANITE_SLAB;
        else if (b == Blocks.COBBLESTONE) slab = Blocks.COBBLESTONE_SLAB;
        else if (b == Blocks.TUFF) slab = Blocks.TUFF_SLAB;
        else if (b == Blocks.DEEPSLATE || b == Blocks.COBBLED_DEEPSLATE) slab = Blocks.COBBLED_DEEPSLATE_SLAB;
        else if (b == Blocks.SANDSTONE || b == Blocks.SMOOTH_SANDSTONE) slab = Blocks.SANDSTONE_SLAB;
        else if (b == Blocks.RED_SANDSTONE) slab = Blocks.RED_SANDSTONE_SLAB;
        return slab == null ? null : slab.defaultBlockState().setValue(SlabBlock.TYPE, SlabType.BOTTOM);
    }

    // -------------------------------------------------------------------------
    // Alpine Grassy Pocket Meadows on regular rocky mountains
    // -------------------------------------------------------------------------

    private static void placeAlpinePocketMeadows(WorldGenLevel level, ChunkAccess chunk, TerrainEngine terrain, long seed,
                                                 int x0, int z0, List<BoundingBox> structureBoxes,
                                                 BlockPos.MutableBlockPos pos) {
        int gx0 = Math.floorDiv(x0 - MEADOW_REACH, MEADOW_GRID);
        int gx1 = Math.floorDiv(x0 + 15 + MEADOW_REACH, MEADOW_GRID);
        int gz0 = Math.floorDiv(z0 - MEADOW_REACH, MEADOW_GRID);
        int gz1 = Math.floorDiv(z0 + 15 + MEADOW_REACH, MEADOW_GRID);
        int sea = terrain.bounds().seaLevel();

        for (int gz = gz0; gz <= gz1; gz++) {
            for (int gx = gx0; gx <= gx1; gx++) {
                long bits = TerrainNoise.hash(seed ^ 0x7ca39f11L, gx, gz);
                if (TerrainNoise.unit(bits) > 0.36) continue;

                int ax = gx * MEADOW_GRID + 22 + (int) (TerrainNoise.unit(TerrainNoise.mix(bits + 1)) * (MEADOW_GRID - 44));
                int az = gz * MEADOW_GRID + 22 + (int) (TerrainNoise.unit(TerrainNoise.mix(bits + 2)) * (MEADOW_GRID - 44));
                if (ax + MEADOW_REACH < x0 || ax - MEADOW_REACH > x0 + 15
                    || az + MEADOW_REACH < z0 || az - MEADOW_REACH > z0 + 15) {
                    continue;
                }

                TerrainEngine.Column center = terrain.sample(ax, az);
                if (center.waterLevel() > center.height() || center.river() || center.lake()) continue;
                int terraceY = center.height();
                // Strictly on genuine high rocky mountain shoulders (never out on green lowland hills!)
                if (terraceY < sea + 135 || terraceY > sea + 620) continue;
                if (center.slope() < 0.24 || center.slope() > 0.60) continue;
                if (center.weatheredSlope() < 0.28) continue;
                if (center.temperature() < -0.58) continue;
                if (ColumnBlocks.isSnowSurface(terrain, seed, center, ax, az)) continue;
                BiomeKind biome = center.biome();
                boolean rockyMountainBiome = switch (biome) {
                    case TAIGA, OLD_GROWTH_PINE_TAIGA, SNOWY_TAIGA, GROVE,
                         JAGGED_PEAKS, STONY_PEAKS, FROZEN_PEAKS,
                         SHIELD, YOSEMITE_VALLEY,
                         ALPINE_VALLEY, ALPINE_CRAGS -> true;
                    default -> false;
                };
                if (!rockyMountainBiome) continue;
                if (terrain.settings().isV4OrLater() && (terrain.hasWonderNear(ax, az) || terrain.yellowstoneAt(ax, az).present())) continue;
                if (MountainWaterfalls.carvesColumn(terrain, seed, ax, az)) continue;

                // Check 8 perimeter heights AND verify surrounding mountain face is genuinely rocky (not a green pasture!)
                int minPerim = terraceY;
                int maxPerim = terraceY;
                int rockyPerim = 0;
                boolean badPerim = false;
                for (int k = 0; k < 8; k++) {
                    double ang = k * (Math.PI / 4.0);
                    int px = ax + (int) Math.round(Math.cos(ang) * 10.0);
                    int pz = az + (int) Math.round(Math.sin(ang) * 10.0);
                    TerrainEngine.Column pc = terrain.sample(px, pz);
                    if (pc.waterLevel() > pc.height() || pc.river() || pc.lake()) {
                        badPerim = true;
                        break;
                    }
                    if (pc.weatheredSlope() >= 0.24 || !ColumnBlocks.isTreePlantableSurface(terrain, seed, pc, px, pz, false)) {
                        rockyPerim++;
                    }
                    int ph = pc.height();
                    if (ph < minPerim) minPerim = ph;
                    if (ph > maxPerim) maxPerim = ph;
                }
                if (badPerim || rockyPerim < 5 || (maxPerim - minPerim) > 13) continue;
                // Slightly recess terraceY toward the lower-middle of the bench so it seats naturally into the slope
                int seatedY = (minPerim + terraceY * 2) / 3;
                // Chunk-invariant exclusion centered on (ax, az): MEADOW_REACH=30 => max chunk dist 2, scanRadius 6 => 6+2=8 <= WorldGenRegion STRUCTURE_STARTS radius.
                if (featureOverlapsStructure(level, chunk, structureBoxes, ax, az, 6,
                    ax - MEADOW_REACH, seatedY - 14, az - MEADOW_REACH,
                    ax + MEADOW_REACH, seatedY + 24, az + MEADOW_REACH)) {
                    continue;
                }

                buildMeadowSlice(chunk, terrain, ax, seatedY, az, biome, bits, x0, z0, pos);
            }
        }
    }

    // -------------------------------------------------------------------------
    // High-Altitude Mountain Rest Camps (Y >= 700, 2x larger basecamp terrace)
    // -------------------------------------------------------------------------

    private static void placeHighAltitudeCamps(WorldGenLevel level, ChunkAccess chunk, TerrainEngine terrain, long seed,
                                               int x0, int z0, List<BoundingBox> structureBoxes,
                                               BlockPos.MutableBlockPos pos) {
        int maxCampY = chunk.getMaxY() - 28;
        if (maxCampY < CAMP_MIN_Y) return;
        int gx0 = Math.floorDiv(x0 - CAMP_REACH, CAMP_GRID);
        int gx1 = Math.floorDiv(x0 + 15 + CAMP_REACH, CAMP_GRID);
        int gz0 = Math.floorDiv(z0 - CAMP_REACH, CAMP_GRID);
        int gz1 = Math.floorDiv(z0 + 15 + CAMP_REACH, CAMP_GRID);

        for (int gz = gz0; gz <= gz1; gz++) {
            for (int gx = gx0; gx <= gx1; gx++) {
                long bits = TerrainNoise.hash(seed ^ 0x4ca97e19L, gx, gz);
                if (TerrainNoise.unit(bits) > 0.78) continue;

                // Pick the best high mountain shoulder/bench (Y >= 700, moderate slope) among 8 probes
                int bestX = 0;
                int bestZ = 0;
                int bestY = Integer.MIN_VALUE;
                double bestScore = Double.NEGATIVE_INFINITY;
                TerrainEngine.Column bestCol = null;
                for (int i = 0; i < 8; i++) {
                    int px = gx * CAMP_GRID + 32 + (int) (TerrainNoise.unit(TerrainNoise.mix(bits + 1 + i * 2L)) * (CAMP_GRID - 64));
                    int pz = gz * CAMP_GRID + 32 + (int) (TerrainNoise.unit(TerrainNoise.mix(bits + 2 + i * 2L)) * (CAMP_GRID - 64));
                    TerrainEngine.Column col = terrain.sample(px, pz);
                    if (col.waterLevel() > col.height() || col.river() || col.lake()) continue;
                    int h = col.height();
                    if (h < CAMP_MIN_Y || h > maxCampY) continue;
                    // Reject sheer cliff faces (> 34 deg) so camps NEVER hang off vertical mountain walls!
                    if (col.slope() > 0.68) continue;
                    double score = h * 0.08 - col.slope() * 120.0;
                    if (score > bestScore) {
                        bestScore = score;
                        bestY = h;
                        bestX = px;
                        bestZ = pz;
                        bestCol = col;
                    }
                }
                if (bestCol == null) continue;
                if (bestX + CAMP_REACH < x0 || bestX - CAMP_REACH > x0 + 15
                    || bestZ + CAMP_REACH < z0 || bestZ - CAMP_REACH > z0 + 15) {
                    continue;
                }
                if (MountainWaterfalls.carvesColumn(terrain, seed, bestX, bestZ)) continue;

                // Validate perimeter terrain so camps sit naturally on alpine benches/saddles (no flying-saucer cliffs!)
                int minPerim = bestY;
                int maxPerim = bestY;
                boolean badPerim = false;
                for (int k = 0; k < 8; k++) {
                    double ang = k * (Math.PI / 4.0);
                    int rx = bestX + (int) Math.round(Math.cos(ang) * 18.0);
                    int rz = bestZ + (int) Math.round(Math.sin(ang) * 18.0);
                    TerrainEngine.Column rc = terrain.sample(rx, rz);
                    if (rc.waterLevel() > rc.height() || rc.river() || rc.lake()) {
                        badPerim = true;
                        break;
                    }
                    int rh = rc.height();
                    if (rh < minPerim) minPerim = rh;
                    if (rh > maxPerim) maxPerim = rh;
                }
                if (badPerim || (maxPerim - minPerim) > 22) continue;
                int seatedY = (minPerim + bestY * 2) / 3;
                // Chunk-invariant exclusion centered on (bestX, bestZ): CAMP_REACH=46 => max chunk dist 3, scanRadius 5 => 5+3=8 <= WorldGenRegion STRUCTURE_STARTS radius.
                if (featureOverlapsStructure(level, chunk, structureBoxes, bestX, bestZ, 5,
                    bestX - 42, seatedY - 17, bestZ - 42,
                    bestX + 42, seatedY + 24, bestZ + 42)) {
                    continue;
                }
                boolean snowySite = ColumnBlocks.isSnowSurface(terrain, seed, bestCol, bestX, bestZ);

                buildCampSlice(chunk, terrain, bestX, seatedY, bestZ, bestCol.biome(), snowySite, bits, x0, z0, pos);
            }
        }
    }

    private static void buildMeadowSlice(ChunkAccess chunk, TerrainEngine terrain, int ax, int terraceY, int az,
                                         BiomeKind biome, long bits, int x0, int z0, BlockPos.MutableBlockPos pos) {
        CampWriter writer = (x, y, z, state) -> chunk.setBlockState(pos.set(x, y, z), state);
        renderAlpineMeadow(writer, chunk, terrain, ax, terraceY, az, biome, bits,
            x0, z0, x0 + 15, z0 + 15, chunk.getMinY() + 2, chunk.getMaxY() - 3);
    }

    private static void renderAlpineMeadow(CampWriter w, ChunkAccess chunk, TerrainEngine terrain,
                                           int ax, int terraceY, int az, BiomeKind biome, long bits,
                                           int minX, int minZ, int maxX, int maxZ, int minY, int maxY) {
        if (terraceY - 12 < minY || terraceY + 20 > maxY) return;
        double rx = 8.5 + TerrainNoise.unit(TerrainNoise.mix(bits + 11L)) * 4.5; // 8.5..13.0
        double rz = 7.0 + TerrainNoise.unit(TerrainNoise.mix(bits + 12L)) * 4.0; // 7.0..11.0
        double angle = TerrainNoise.unit(TerrainNoise.mix(bits + 13L)) * Math.PI;
        double cos = Math.cos(angle);
        double sin = Math.sin(angle);
        double outerBlendNorm = 1.55;
        int span = (int) Math.ceil(Math.max(rx, rz) * outerBlendNorm) + 4;

        boolean hasSpring = TerrainNoise.unit(TerrainNoise.mix(bits + 14L)) < 0.38;
        double springX = ax + (TerrainNoise.unit(TerrainNoise.mix(bits + 15L)) - 0.5) * 3.6;
        double springZ = az + (TerrainNoise.unit(TerrainNoise.mix(bits + 16L)) - 0.5) * 3.6;
        double springR = 2.0 + TerrainNoise.unit(TerrainNoise.mix(bits + 17L)) * 0.80;

        BlockState stone = Blocks.STONE.defaultBlockState();
        BlockState andesite = Blocks.ANDESITE.defaultBlockState();
        BlockState mossyCobble = Blocks.MOSSY_COBBLESTONE.defaultBlockState();
        BlockState dirt = Blocks.DIRT.defaultBlockState();
        BlockState grass = Blocks.GRASS_BLOCK.defaultBlockState();
        BlockState moss = Blocks.MOSS_BLOCK.defaultBlockState();
        BlockState stoneSlab = Blocks.STONE_SLAB.defaultBlockState().setValue(SlabBlock.TYPE, SlabType.BOTTOM);
        BlockState andesiteSlab = Blocks.ANDESITE_SLAB.defaultBlockState().setValue(SlabBlock.TYPE, SlabType.BOTTOM);
        BlockState staticWater = CaveLiquids.water();

        for (int wz = Math.max(minZ, az - span); wz <= Math.min(maxZ, az + span); wz++) {
            for (int wx = Math.max(minX, ax - span); wx <= Math.min(maxX, ax + span); wx++) {
                double dx = wx - ax;
                double dz = wz - az;
                double lx = dx * cos + dz * sin;
                double lz = -dx * sin + dz * cos;
                double warp = TerrainNoise.simplex(bits + 21L, wx, wz, 8.5) * 0.16;
                double norm = Math.hypot(lx / rx, lz / rz) + warp;
                if (norm > outerBlendNorm) continue;

                int natTop = terrain != null ? terrain.sample(wx, wz).height() : terraceY;
                long h = TerrainNoise.mix(bits ^ wx * 0x9e3779b97f4a7c15L ^ wz * 0xd1b54a32d192ed03L);

                // Smooth S-curve transition from flat inner meadow pad (norm <= 0.72) back to untouched mountain (norm >= 1.55)
                double blendT = norm <= 0.72 ? 0.0 : Math.min(1.0, (norm - 0.72) / (outerBlendNorm - 0.72));
                double smoothT = blendT * blendT * (3.0 - 2.0 * blendT);
                int targetY = Math.max(minY + 3, Math.min(maxY - 4, (int) Math.round(terraceY + (natTop - terraceY) * smoothT)));

                // Always build solid rock/earth foundation all the way down to natural ground (ZERO floating rims!)
                if (targetY >= natTop) {
                    int fillFrom = Math.max(minY, Math.min(natTop - 2, targetY - 4));
                    for (int y = fillFrom; y < targetY; y++) {
                        w.set(wx, y, wz, ((h + y) & 3L) == 0L ? andesite : stone);
                    }
                } else {
                    // Uphill bank: carve cleanly ALL THE WAY up above natTop (ZERO floating cliff roofs or bunker slots!)
                    int clearTop = Math.min(maxY, Math.max(natTop + 3, targetY + 10));
                    for (int y = targetY + 1; y <= clearTop; y++) {
                        w.set(wx, y, wz, AIR);
                    }
                }
                // Also ensure inner clearing has open sky above any trees/rocks already on the original slope
                if (norm <= 0.85) {
                    int clearTop = Math.min(maxY, Math.max(natTop + 3, targetY + 11));
                    for (int y = targetY + 1; y <= clearTop; y++) {
                        w.set(wx, y, wz, AIR);
                    }
                }

                double sDist = hasSpring ? Math.hypot(wx - springX, wz - springZ) + warp * 1.3 : 99.0;
                if (hasSpring && sDist <= springR && norm <= 0.58) {
                    // Spring pond sits strictly inside the level inner basin with solid watertight walls
                    int depth = sDist < springR - 1.1 ? 2 : 1;
                    int bedFloor = Math.max(minY, targetY - depth - 2);
                    for (int y = bedFloor; y <= targetY - depth - 1; y++) {
                        w.set(wx, y, wz, stone);
                    }
                    w.set(wx, targetY - depth, wz, ((h & 1L) == 0L ? Blocks.GRAVEL : Blocks.SAND).defaultBlockState());
                    for (int y = targetY - depth + 1; y <= targetY; y++) {
                        w.set(wx, y, wz, staticWater);
                    }
                    if (depth == 1 && (h & 7L) == 0L) {
                        int style = WetlandBlocks.reedStyle(wx, wz);
                        Block reed = (h & 8L) == 0L ? WetlandBlocks.CATTAIL : WetlandBlocks.REED;
                        w.set(wx, targetY, wz, WetlandBlocks.reedSegment(reed, 1, 0, 2, style));
                        w.set(wx, targetY + 1, wz, WetlandBlocks.reedSegment(reed, 1, 1, 2, style));
                    } else if ((h & 3L) == 0L) {
                        w.set(wx, targetY - depth + 1, wz, ClutterBlocks.RIVER_PEBBLES.withCount(2 + (int) (h & 3L), true));
                    }
                } else if (norm <= 0.92) {
                    double mossN = 0.5 + 0.5 * TerrainNoise.simplex(bits + 29L, wx, wz, 6.0);
                    w.set(wx, targetY - 1, wz, dirt);
                    BlockState top = mossN > 0.72 ? moss : grass;
                    w.set(wx, targetY, wz, top);

                    if (norm <= 0.80) {
                        double r = TerrainNoise.unit(h);
                        if (r < 0.24) {
                            w.set(wx, targetY + 1, wz, (h & 3L) == 0L
                                ? Blocks.FERN.defaultBlockState()
                                : Blocks.SHORT_GRASS.defaultBlockState());
                        } else if (r < 0.36) {
                            w.set(wx, targetY + 1, wz, alpineFlower(h));
                        } else if (r < 0.39) {
                            w.set(wx, targetY + 1, wz, Blocks.SWEET_BERRY_BUSH.defaultBlockState()
                                .setValue(SweetBerryBushBlock.AGE, 2 + (int) (h & 1L)));
                        } else if (r < 0.43) {
                            w.set(wx, targetY + 1, wz, ClutterBlocks.STONE_PEBBLES.withCount(2 + (int) (h & 3L), false));
                        } else if (r < 0.445 && norm > 0.48) {
                            w.set(wx, targetY + 1, wz, (h & 1L) == 0L ? mossyCobble : andesite);
                        }
                    }
                } else {
                    // Organic transition skirt blending grass, moss, and native mountain bedrock (zero bright donut ring!)
                    TerrainEngine.Column skirtCol = terrain != null ? terrain.sample(wx, wz) : null;
                    boolean rocky = smoothT > 0.62 || Math.abs(natTop - targetY) >= 2;
                    if (rocky) {
                        BlockState hostRock = skirtCol != null
                            ? ColumnBlocks.bedrockMaterial(terrain, wx, targetY, wz, skirtCol)
                            : ((h & 1L) == 0L ? stone : andesite);
                        w.set(wx, targetY, wz, hostRock);
                        if (norm <= 1.12 && Math.abs(targetY - terraceY) <= 1 && (h & 3L) == 1L) {
                            BlockState slab = matchingSlab(hostRock);
                            w.set(wx, targetY + 1, wz, slab != null ? slab : ((h & 4L) == 0L ? stoneSlab : andesiteSlab));
                        }
                    } else {
                        w.set(wx, targetY - 1, wz, dirt);
                        w.set(wx, targetY, wz, (h & 5L) == 0L ? moss : grass);
                    }
                }
            }
        }

        // 1 to 3 custom StrataFront alpine trees framing the grassy pocket meadow
        String[] species = campTreeSpecies(biome);
        int treeCount = 1 + (int) Long.remainderUnsigned(TerrainNoise.mix(bits + 51L), 3L);
        double baseAng = TerrainNoise.unit(TerrainNoise.mix(bits + 52L)) * Math.PI * 2.0;
        for (int i = 0; i < treeCount; i++) {
            double ta = baseAng + i * (Math.PI * 2.0 / Math.max(2, treeCount))
                + (TerrainNoise.unit(TerrainNoise.mix(bits + 55L + i)) - 0.5) * 0.55;
            double frac = 0.42 + TerrainNoise.unit(TerrainNoise.mix(bits + 60L + i)) * 0.24;
            double tlx = Math.cos(ta) * rx * frac;
            double tlz = Math.sin(ta) * rz * frac;
            int tx = ax + (int) Math.round(tlx * cos - tlz * sin);
            int tz = az + (int) Math.round(tlx * sin + tlz * cos);
            if (hasSpring && Math.hypot(tx - springX, tz - springZ) < springR + 1.6) continue;
            int variant = (int) Long.remainderUnsigned(TerrainNoise.mix(bits + 70L + i * 7L), 30L);
            int sizeIdx = (i == 0 && rx > 11.0) ? 1 : 0;
            ForestDecorator.placeCustomTree(null, chunk, new BlockPos(tx, terraceY + 1, tz),
                species[i % species.length], biome.key(), sizeIdx, variant, (int) ((bits >>> (i * 2)) & 3L));
        }
    }

    private static BlockState alpineFlower(long h) {
        return switch ((int) Long.remainderUnsigned(h >>> 8, 6L)) {
            case 0 -> Blocks.OXEYE_DAISY.defaultBlockState();
            case 1 -> Blocks.CORNFLOWER.defaultBlockState();
            case 2 -> Blocks.AZURE_BLUET.defaultBlockState();
            case 3 -> Blocks.DANDELION.defaultBlockState();
            case 4 -> Blocks.POPPY.defaultBlockState();
            default -> Blocks.ALLIUM.defaultBlockState();
        };
    }

    /** Public helper so BiomeShowcaseArena can render a sample Highland Pocket Camp right inside /biomeshowcase. */
    public static void buildCampShowcase(net.minecraft.server.level.ServerLevel level, int ax, int terraceY, int az, long bits) {
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        int flags = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;
        CampWriter writer = new CampWriter() {
            @Override
            public void set(int x, int y, int z, BlockState state) {
                level.setBlock(pos.set(x, y, z), state, flags);
            }

            @Override
            public void setBlockEntity(int x, int y, int z, CompoundTag nbt, String lootTableId, long lootSeed) {
                if (lootTableId == null || lootTableId.isEmpty()) return;
                if (level.getBlockEntity(pos.set(x, y, z)) instanceof RandomizableContainer container) {
                    Identifier id = Identifier.tryParse(lootTableId);
                    if (id != null) {
                        container.setLootTable(ResourceKey.create(Registries.LOOT_TABLE, id), lootSeed);
                    }
                }
            }
        };
        renderCamp(writer, level, null, null, ax, terraceY, az, BiomeKind.TAIGA, false, bits,
            ax - 26, az - 26, ax + 26, az + 26, level.getMinY() + 2, level.getMaxY() - 3);
    }

    private static void buildCampSlice(ChunkAccess chunk, TerrainEngine terrain, int ax, int terraceY, int az,
                                       BiomeKind biome, boolean snowySite, long bits,
                                       int x0, int z0, BlockPos.MutableBlockPos pos) {
        CampWriter writer = new CampWriter() {
            @Override
            public void set(int x, int y, int z, BlockState state) {
                chunk.setBlockState(pos.set(x, y, z), state);
            }

            @Override
            public void setBlockEntity(int x, int y, int z, CompoundTag nbt, String lootTableId, long lootSeed) {
                if (nbt == null) return;
                CompoundTag copy = nbt.copy();
                copy.putInt("x", x);
                copy.putInt("y", y);
                copy.putInt("z", z);
                if (lootTableId != null && !lootTableId.isEmpty()) {
                    copy.putLong("LootTableSeed", lootSeed);
                }
                chunk.setBlockEntityNbt(copy);
            }
        };
        renderCamp(writer, null, chunk, terrain, ax, terraceY, az, biome, snowySite, bits,
            x0, z0, x0 + 15, z0 + 15, chunk.getMinY() + 2, chunk.getMaxY() - 3);
    }

    private interface CampWriter {
        void set(int x, int y, int z, BlockState state);
        default void setBlockEntity(int x, int y, int z, CompoundTag nbt, String lootTableId, long lootSeed) {}
    }

    private static void renderCamp(CampWriter w, WorldGenLevel level, ChunkAccess chunk, TerrainEngine terrain,
                                   int ax, int terraceY, int az, BiomeKind biome, boolean snowySite, long bits,
                                   int minX, int minZ, int maxX, int maxZ, int minY, int maxY) {
        if (terraceY - 17 < minY || terraceY + 22 > maxY) return;
        // Spacious high-altitude mountain basecamp with full smooth terrain-blending skirt (zero floating shelves!)
        double grassR = 17.5;
        double outerR = 22.0;
        double blendOuterR = 35.0;
        double lakeCx = ax - 7.8;
        double lakeCz = az + 1.0;
        double lakeR = 6.2;
        int span = terrain != null ? 38 : 26;
        BlockState stone = Blocks.STONE.defaultBlockState();
        BlockState andesite = Blocks.ANDESITE.defaultBlockState();
        BlockState mossyCobble = Blocks.MOSSY_COBBLESTONE.defaultBlockState();
        BlockState dirt = Blocks.DIRT.defaultBlockState();
        BlockState grass = Blocks.GRASS_BLOCK.defaultBlockState();
        BlockState moss = Blocks.MOSS_BLOCK.defaultBlockState();
        BlockState snowBlock = Blocks.SNOW_BLOCK.defaultBlockState();
        BlockState snowLayer = Blocks.SNOW.defaultBlockState();
        BlockState stoneSlab = Blocks.STONE_SLAB.defaultBlockState().setValue(SlabBlock.TYPE, SlabType.BOTTOM);
        BlockState andesiteSlab = Blocks.ANDESITE_SLAB.defaultBlockState().setValue(SlabBlock.TYPE, SlabType.BOTTOM);

        // 1. Sculpt terrain-blended rocky/snowy mountain shelf, cozy shelter terrace, and watertight alpine pond
        for (int wz = Math.max(minZ, az - span); wz <= Math.min(maxZ, az + span); wz++) {
            for (int wx = Math.max(minX, ax - span); wx <= Math.min(maxX, ax + span); wx++) {
                double n = TerrainNoise.simplex(bits + 5, wx, wz, 11.5) * 2.4;
                double dist = Math.hypot(wx - ax, wz - az) + n;
                double maxDist = terrain != null ? blendOuterR : outerR;
                if (dist > maxDist) continue;

                int natTop = terrain != null ? terrain.sample(wx, wz).height() : terraceY;
                long h = TerrainNoise.mix(bits ^ wx * 0x9e3779b97f4a7c15L ^ wz * 0xd1b54a32d192ed03L);

                // Smooth S-curve from flat inner basecamp pad (dist <= grassR) back into natural mountain (dist >= blendOuterR)
                double blendT = dist <= grassR ? 0.0 : Math.min(1.0, (dist - grassR) / (blendOuterR - grassR));
                double smoothT = blendT * blendT * (3.0 - 2.0 * blendT);
                int targetY = terrain != null
                    ? Math.max(minY + 4, Math.min(maxY - 6, (int) Math.round(terraceY + (natTop - terraceY) * smoothT)))
                    : terraceY;

                // Downhill fill: solid rock foundation ALL THE WAY to natural terrain (eliminates floating discs!)
                if (targetY >= natTop) {
                    int fillFrom = terrain != null
                        ? Math.max(minY, Math.min(natTop - 2, targetY - 5))
                        : Math.max(minY, targetY - (int) Math.max(3, Math.round((1.0 - dist / outerR) * 16.0)));
                    for (int y = fillFrom; y < targetY; y++) {
                        w.set(wx, y, wz, ((h + y) & 3L) == 0L ? andesite : stone);
                    }
                } else {
                    // Uphill cut: clear cleanly ALL THE WAY above natTop (eliminates half-cut cliff ceilings!)
                    int clearTop = Math.min(maxY, Math.max(natTop + 3, targetY + 18));
                    for (int y = targetY + 1; y <= clearTop; y++) {
                        w.set(wx, y, wz, AIR);
                    }
                }
                if (dist <= grassR + 2.0) {
                    int clearTop = Math.min(maxY, Math.max(natTop + 3, targetY + 18));
                    for (int y = targetY + 1; y <= clearTop; y++) {
                        w.set(wx, y, wz, AIR);
                    }
                }

                double lDist = Math.hypot(wx - lakeCx, wz - lakeCz) + n * 0.40;
                if (lDist <= lakeR && dist <= grassR - 1.5) {
                    int depth = lDist < lakeR - 2.8 ? 3 : (lDist < lakeR - 1.2 ? 2 : 1);
                    int bedFloor = Math.max(minY, targetY - depth - 2);
                    for (int y = bedFloor; y <= targetY - depth - 1; y++) {
                        w.set(wx, y, wz, stone);
                    }
                    w.set(wx, targetY - depth, wz, ((h & 1L) == 0L ? Blocks.GRAVEL : Blocks.SAND).defaultBlockState());
                    for (int y = targetY - depth + 1; y <= targetY; y++) {
                        w.set(wx, y, wz, CaveLiquids.water());
                    }
                    if (depth == 1 && (h & 7L) == 0L) {
                        int style = WetlandBlocks.reedStyle(wx, wz);
                        Block reed = (h & 8L) == 0L ? WetlandBlocks.CATTAIL : WetlandBlocks.REED;
                        w.set(wx, targetY, wz, WetlandBlocks.reedSegment(reed, 1, 0, 2, style));
                        w.set(wx, targetY + 1, wz, WetlandBlocks.reedSegment(reed, 1, 1, 2, style));
                    } else if ((h & 3L) == 0L) {
                        w.set(wx, targetY - depth + 1, wz, ClutterBlocks.RIVER_PEBBLES.withCount(2 + (int) (h & 3L), true));
                    }
                } else if (dist <= grassR) {
                    boolean onCampPad = wx >= ax - 3 && wx <= ax + 13 && wz >= az - 6 && wz <= az + 8;
                    if (snowySite && !onCampPad && dist > grassR - 4.5 && (h & 3L) != 0L) {
                        w.set(wx, targetY - 1, wz, stone);
                        w.set(wx, targetY, wz, snowBlock);
                    } else {
                        w.set(wx, targetY - 1, wz, dirt);
                        boolean mossySpot = (h & 7L) == 0L && dist > grassR - 3.5;
                        w.set(wx, targetY, wz, mossySpot ? moss : grass);
                    }
                    if (!onCampPad) {
                        if (snowySite && dist > grassR - 6.5 && (h & 1L) == 0L) {
                            w.set(wx, targetY + 1, wz, snowLayer);
                        } else {
                            double r = TerrainNoise.unit(h);
                            if (r < 0.16) {
                                w.set(wx, targetY + 1, wz, (h & 3L) == 0L
                                    ? Blocks.FERN.defaultBlockState()
                                    : Blocks.SHORT_GRASS.defaultBlockState());
                            } else if (r < 0.24) {
                                w.set(wx, targetY + 1, wz, alpineFlower(h));
                            } else if (r < 0.29) {
                                w.set(wx, targetY + 1, wz, ClutterBlocks.STONE_PEBBLES.withCount(2 + (int) (h & 3L), false));
                            }
                        }
                    }
                } else {
                    // Natural mountain embankment skirt blending seamlessly back into rock/snow/grass slope
                    if (snowySite && (h & 3L) != 0L) {
                        w.set(wx, targetY, wz, smoothT > 0.45 ? snowBlock : ((h & 1L) == 0L ? stone : andesite));
                        if (smoothT <= 0.45 && (h & 2L) == 0L) {
                            w.set(wx, targetY + 1, wz, snowLayer);
                        }
                    } else {
                        w.set(wx, targetY, wz, (h & 3L) == 0L ? mossyCobble : ((h & 1L) == 0L ? stone : andesite));
                        if (dist <= outerR && Math.abs(targetY - terraceY) <= 1 && (h & 3L) == 1L) {
                            w.set(wx, targetY + 1, wz, (h & 4L) == 0L ? stoneSlab : andesiteSlab);
                        }
                    }
                }
            }
        }

        // 2. Official vanilla Minecraft 26.3 biome-matched abandoned_camp tent NBT (8x8, intact pitched wool-stair roof)
        int tx = ax + 3;
        int tz = az - 4;
        String family = tentFamily(biome);
        int variant = 1 + (int) Long.remainderUnsigned(TerrainNoise.mix(bits + 19L), 10L);
        CachedTent tent = loadVanillaTent(family, variant);
        for (TentBlock tb : tent.blocks()) {
            int wx = tx + tb.dx();
            int wy = terraceY + tb.dy();
            int wz = tz + tb.dz();
            if (wx < minX || wx > maxX || wz < minZ || wz > maxZ || wy < minY || wy > maxY) continue;
            w.set(wx, wy, wz, tb.state());
            if (tb.blockEntityNbt() != null) {
                long lootSeed = TerrainNoise.mix(bits ^ wx * 0x9e3779b97f4a7c15L ^ wz * 0xbf58476d1ce4e5b9L);
                w.setBlockEntity(wx, wy, wz, tb.blockEntityNbt(), tb.lootTableId(), lootSeed);
            }
        }

        // 3. Cozy campfires & spruce log benches outside the tent and along the alpine pond lookout
        int ty = terraceY + 1;
        BlockState benchX = Blocks.SPRUCE_LOG.defaultBlockState().setValue(RotatedPillarBlock.AXIS, Direction.Axis.X);
        BlockState benchZ = Blocks.SPRUCE_LOG.defaultBlockState().setValue(RotatedPillarBlock.AXIS, Direction.Axis.Z);
        // Primary hearth right outside the west tent entrance
        put(w, ax, ty, az, Blocks.CAMPFIRE.defaultBlockState(), minX, minZ, maxX, maxZ);
        put(w, ax, ty, az - 2, benchX, minX, minZ, maxX, maxZ);
        put(w, ax + 1, ty, az - 2, benchX, minX, minZ, maxX, maxZ);
        put(w, ax, ty, az + 2, benchX, minX, minZ, maxX, maxZ);
        put(w, ax + 1, ty, az + 2, benchX, minX, minZ, maxX, maxZ);
        // Second warming hearth near the southern overlook
        put(w, ax + 3, ty, az + 9, Blocks.CAMPFIRE.defaultBlockState(), minX, minZ, maxX, maxZ);
        put(w, ax + 1, ty, az + 9, benchZ, minX, minZ, maxX, maxZ);
        put(w, ax + 5, ty, az + 9, benchZ, minX, minZ, maxX, maxZ);

        // 4. Five genuine StrataFront custom procedural trees framing the 2x mountain sanctuary
        String[] species = campTreeSpecies(biome);
        int v0 = (int) Long.remainderUnsigned(TerrainNoise.mix(bits + 31L), 30L);
        int v1 = (int) Long.remainderUnsigned(TerrainNoise.mix(bits + 37L), 30L);
        int v2 = (int) Long.remainderUnsigned(TerrainNoise.mix(bits + 43L), 30L);
        int v3 = (int) Long.remainderUnsigned(TerrainNoise.mix(bits + 47L), 30L);
        int v4 = (int) Long.remainderUnsigned(TerrainNoise.mix(bits + 53L), 30L);
        ForestDecorator.placeCustomTree(level, chunk, new BlockPos(ax - 13, ty, az + 10), species[0], biome.key(), 1, v0, (int) (bits & 3L));
        ForestDecorator.placeCustomTree(level, chunk, new BlockPos(ax - 8, ty, az - 12), species[1], biome.key(), 1, v1, (int) ((bits >>> 2) & 3L));
        ForestDecorator.placeCustomTree(level, chunk, new BlockPos(ax + 12, ty, az - 11), species[2], biome.key(), 1, v2, (int) ((bits >>> 4) & 3L));
        ForestDecorator.placeCustomTree(level, chunk, new BlockPos(ax + 13, ty, az + 8), species[0], biome.key(), 0, v3, (int) ((bits >>> 6) & 3L));
        ForestDecorator.placeCustomTree(level, chunk, new BlockPos(ax - 15, ty, az - 3), species[1], biome.key(), 0, v4, (int) ((bits >>> 8) & 3L));
    }

    private static String[] campTreeSpecies(BiomeKind biome) {
        return switch (biome) {
            case CHERRY_GROVE -> new String[]{"cherry", "cherry", "birch"};
            case SAVANNA -> new String[]{"acacia", "acacia", "oak"};
            case JUNGLE, BAMBOO_JUNGLE, TSINGY_SPIRES -> new String[]{"jungle", "jungle", "oak"};
            case SWAMP, MANGROVE_SWAMP -> new String[]{"oak", "mangrove", "oak"};
            case BIRCH_FOREST, WHITE_CLIFFS -> new String[]{"birch", "birch", "oak"};
            case FOREST, FLOWER_FOREST, MEADOW, PLAINS, SEA_CLIFFS -> new String[]{"oak", "birch", "spruce"};
            case DARK_FOREST -> new String[]{"dark_oak", "oak", "birch"};
            default -> new String[]{"spruce", "spruce", "birch"};
        };
    }

    static String tentFamily(BiomeKind biome) {
        return switch (biome) {
            case SNOWY_TAIGA, SNOWY_PLAINS, GROVE, FROZEN_PEAKS -> "snowy_taiga";
            case BIRCH_FOREST, WHITE_CLIFFS -> "birch_forest";
            case MEADOW, PLAINS, SEA_CLIFFS -> "meadow";
            case FLOWER_FOREST -> "flower_forest";
            case FOREST, DARK_FOREST -> "forest";
            case STONY_PEAKS, JAGGED_PEAKS, STONY_SHORE -> "windswept_forest";
            case CHERRY_GROVE -> "cherry_grove";
            case SAVANNA -> "savanna";
            case WOODED_BADLANDS -> "wooded_badlands";
            case SWAMP, MANGROVE_SWAMP -> "swamp";
            case BAMBOO_JUNGLE -> "bamboo_jungle";
            case JUNGLE, TSINGY_SPIRES -> "sparse_jungle";
            case OLD_GROWTH_PINE_TAIGA -> "old_growth_pine_taiga";
            default -> "taiga";
        };
    }

    private static CachedTent loadVanillaTent(String family, int variant) {
        String path = "/data/minecraft/structure/abandoned_camp/tent/" + family + "/tent_" + family + "_" + variant + ".nbt";
        return TENT_CACHE.computeIfAbsent(path, HighlandTerraceDecorator::readTentNbt);
    }

    private static CachedTent readTentNbt(String path) {
        InputStream stream = HighlandTerraceDecorator.class.getResourceAsStream(path);
        if (stream == null) {
            stream = Blocks.class.getResourceAsStream(path);
        }
        if (stream == null) return EMPTY_TENT;
        try (InputStream in = stream) {
            CompoundTag root = NbtIo.readCompressed(in, NbtAccounter.create(2L * 1024L * 1024L));
            ListTag paletteTag = root.getListOrEmpty("palette");
            BlockState[] palette = new BlockState[paletteTag.size()];
            for (int i = 0; i < paletteTag.size(); i++) {
                BlockState state = NbtUtils.readBlockState(BuiltInRegistries.BLOCK, paletteTag.getCompoundOrEmpty(i));
                if (state.hasProperty(BlockStateProperties.PERSISTENT)) {
                    state = state.setValue(BlockStateProperties.PERSISTENT, true);
                }
                palette[i] = state;
            }

            ListTag sizeTag = root.getListOrEmpty("size");
            int sx = sizeTag.size() >= 3 ? sizeTag.getInt(0).orElse(8) : 8;
            int sy = sizeTag.size() >= 3 ? sizeTag.getInt(1).orElse(8) : 8;
            int sz = sizeTag.size() >= 3 ? sizeTag.getInt(2).orElse(8) : 8;
            boolean[][][] occupied = new boolean[Math.max(1, sy)][Math.max(1, sz)][Math.max(1, sx)];
            BlockState southRoof = null;
            BlockState northRoof = null;
            int roofMinX = sx;
            int roofMaxX = -1;

            ListTag blocksTag = root.getListOrEmpty("blocks");
            List<TentBlock> parsed = new ArrayList<>(blocksTag.size() + 32);
            for (int i = 0; i < blocksTag.size(); i++) {
                CompoundTag entry = blocksTag.getCompoundOrEmpty(i);
                int stateIdx = entry.getInt("state").orElse(-1);
                if (stateIdx < 0 || stateIdx >= palette.length) continue;
                BlockState state = palette[stateIdx];
                if (state.isAir() || state.is(Blocks.STRUCTURE_VOID)) continue;

                ListTag posTag = entry.getListOrEmpty("pos");
                if (posTag.size() < 3) continue;
                int dx = posTag.getInt(0).orElse(0);
                int dy = posTag.getInt(1).orElse(0);
                int dz = posTag.getInt(2).orElse(0);

                CompoundTag beNbt = null;
                String lootTable = null;
                if (state.is(Blocks.JIGSAW)) {
                    String finalState = entry.getCompoundOrEmpty("nbt").getStringOr("final_state", "minecraft:grass_block");
                    state = finalState.contains("dirt_path")
                        ? Blocks.DIRT_PATH.defaultBlockState()
                        : Blocks.GRASS_BLOCK.defaultBlockState();
                } else if (entry.getCompound("nbt").isPresent()) {
                    beNbt = entry.getCompoundOrEmpty("nbt").copy();
                    String lt = beNbt.getStringOr("LootTable", "");
                    if (!lt.isEmpty()) lootTable = lt;
                }
                if (dy >= 0 && dy < sy && dz >= 0 && dz < sz && dx >= 0 && dx < sx) {
                    occupied[dy][dz][dx] = true;
                }
                if (dy >= 1 && dy <= 4 && state.getBlock() instanceof StairBlock
                    && BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath().endsWith("_wool_stairs")) {
                    Direction facing = state.getValue(StairBlock.FACING);
                    if (facing == Direction.SOUTH) southRoof = state;
                    else if (facing == Direction.NORTH) northRoof = state;
                    if (dx < roofMinX) roofMinX = dx;
                    if (dx > roofMaxX) roofMaxX = dx;
                }
                parsed.add(new TentBlock(dx, dy, dz, state, beNbt, lootTable));
            }

            // Vanilla abandoned_camp tents have intentionally torn/ruined roof holes; restore both pitched A-frame slopes intact.
            if (southRoof == null && northRoof != null) {
                southRoof = northRoof.setValue(StairBlock.FACING, Direction.SOUTH);
            } else if (northRoof == null && southRoof != null) {
                northRoof = southRoof.setValue(StairBlock.FACING, Direction.NORTH);
            }
            if (southRoof != null && northRoof != null && sz >= 8 && sy >= 5 && roofMinX <= roofMaxX) {
                for (int y = 1; y <= 4; y++) {
                    int zNorthSlope = y - 1;
                    int zSouthSlope = sz - y;
                    for (int x = roofMinX; x <= roofMaxX; x++) {
                        if (!occupied[y][zNorthSlope][x]) {
                            occupied[y][zNorthSlope][x] = true;
                            parsed.add(new TentBlock(x, y, zNorthSlope, southRoof, null, null));
                        }
                        if (!occupied[y][zSouthSlope][x]) {
                            occupied[y][zSouthSlope][x] = true;
                            parsed.add(new TentBlock(x, y, zSouthSlope, northRoof, null, null));
                        }
                    }
                }
            }
            return new CachedTent(parsed.toArray(TentBlock[]::new));
        } catch (Exception ignored) {
            return EMPTY_TENT;
        }
    }

    private static void put(CampWriter w, int x, int y, int z, BlockState state,
                            int minX, int minZ, int maxX, int maxZ) {
        if (x >= minX && x <= maxX && z >= minZ && z <= maxZ) {
            w.set(x, y, z, state);
        }
    }

    private static double smoothstep(double t) {
        t = Math.clamp(t, 0.0, 1.0);
        return t * t * (3.0 - 2.0 * t);
    }

    private static boolean featureOverlapsStructure(
        WorldGenLevel level,
        ChunkAccess localChunk,
        List<BoundingBox> fallbackBoxes,
        int centerX,
        int centerZ,
        int scanRadius,
        int minX,
        int minY,
        int minZ,
        int maxX,
        int maxY,
        int maxZ
    ) {
        if (level == null) {
            return boxesOverlap(fallbackBoxes, minX, minY, minZ, maxX, maxY, maxZ);
        }
        int centerCx = Math.floorDiv(centerX, 16);
        int centerCz = Math.floorDiv(centerZ, 16);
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
                        || startBox.maxZ() < minZ || startBox.minZ() > maxZ
                        || startBox.maxY() < minY || startBox.minY() > maxY) {
                        continue;
                    }
                    for (StructurePiece piece : start.getPieces()) {
                        BoundingBox b = piece.getBoundingBox();
                        if (b.maxX() >= minX && b.minX() <= maxX
                            && b.maxZ() >= minZ && b.minZ() <= maxZ
                            && b.maxY() >= minY && b.minY() <= maxY) {
                            return true;
                        }
                    }
                }
            }
        }
        return false;
    }

    private static boolean boxesOverlap(List<BoundingBox> boxes, int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
        if (boxes == null || boxes.isEmpty()) return false;
        for (int i = 0; i < boxes.size(); i++) {
            BoundingBox b = boxes.get(i);
            if (b.maxX() >= minX && b.minX() <= maxX
                && b.maxZ() >= minZ && b.minZ() <= maxZ
                && b.maxY() >= minY && b.minY() <= maxY) {
                return true;
            }
        }
        return false;
    }

    private static boolean inStructure(List<BoundingBox> boxes, int x, int y, int z) {
        if (boxes == null || boxes.isEmpty()) return false;
        for (int i = 0; i < boxes.size(); i++) {
            BoundingBox b = boxes.get(i);
            if (x >= b.minX() - 6 && x <= b.maxX() + 6
                && z >= b.minZ() - 6 && z <= b.maxZ() + 6
                && y >= b.minY() - 6 && y <= b.maxY() + 8) {
                return true;
            }
        }
        return false;
    }
}
