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
import java.util.concurrent.ConcurrentHashMap;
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
import net.minecraft.world.level.levelgen.structure.BoundingBox;

/**
 * Adds two complementary realism & exploration features on rocky hill/mountain slopes:
 * 1. Smart natural rock slabs strictly on 1-block walkable steps of gentle-to-medium stone slopes
 *    (Terralith Highlands style, matched to exact host rock: stone/andesite/granite/diorite/tuff/deepslate/sandstone).
 * 2. Rare deterministic Highland Pocket Camps nestled inside terraced stone slopes:
 *    a flat rocky shelf holding a crystal alpine mini-lake, lush grass ring, 3 custom StrataFront trees,
 *    and an intact biome-matched vanilla Minecraft 26.3 abandoned_camp NBT tent with loot, campfire, and log seats.
 */
public final class HighlandTerraceDecorator {
    private static final int MEADOW_GRID = 128;
    private static final int MEADOW_REACH = 24;
    private static final int CAMP_GRID = 192;
    private static final int CAMP_REACH = 38;
    private static final int CAMP_MIN_Y = 700;
    private static final int[][] CARDINAL_4 = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
    private static final BlockState AIR = Blocks.AIR.defaultBlockState();
    private static final ConcurrentHashMap<String, CachedTent> TENT_CACHE = new ConcurrentHashMap<>();
    private static final CachedTent EMPTY_TENT = new CachedTent(new TentBlock[0]);

    private record TentBlock(int dx, int dy, int dz, BlockState state, CompoundTag blockEntityNbt, String lootTableId) {}
    private record CachedTent(TentBlock[] blocks) {}

    private HighlandTerraceDecorator() {}

    public static void place(ChunkAccess chunk, TerrainEngine terrain, long seed, List<BoundingBox> structureBoxes) {
        int x0 = chunk.getPos().getMinBlockX();
        int z0 = chunk.getPos().getMinBlockZ();
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();

        placeSlopeSlabs(chunk, terrain, seed, x0, z0, structureBoxes, pos);
        placeAlpinePocketMeadows(chunk, terrain, seed, x0, z0, structureBoxes, pos);
        placeHighAltitudeCamps(chunk, terrain, seed, x0, z0, structureBoxes, pos);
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

    private static void placeAlpinePocketMeadows(ChunkAccess chunk, TerrainEngine terrain, long seed,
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
                if (TerrainNoise.unit(bits) > 0.56) continue;

                int ax = gx * MEADOW_GRID + 22 + (int) (TerrainNoise.unit(TerrainNoise.mix(bits + 1)) * (MEADOW_GRID - 44));
                int az = gz * MEADOW_GRID + 22 + (int) (TerrainNoise.unit(TerrainNoise.mix(bits + 2)) * (MEADOW_GRID - 44));
                if (ax + MEADOW_REACH < x0 || ax - MEADOW_REACH > x0 + 15
                    || az + MEADOW_REACH < z0 || az - MEADOW_REACH > z0 + 15) {
                    continue;
                }

                TerrainEngine.Column center = terrain.sample(ax, az);
                if (center.waterLevel() > center.height() || center.river() || center.lake()) continue;
                int terraceY = center.height();
                if (terraceY < sea + 55 || terraceY > sea + 620) continue;
                if (center.slope() < 0.16 || center.slope() > 0.92) continue;
                if (center.temperature() < -0.58) continue;
                if (ColumnBlocks.isSnowSurface(terrain, seed, center, ax, az)) continue;
                BiomeKind biome = center.biome();
                boolean mountainBiome = switch (biome) {
                    case TAIGA, OLD_GROWTH_PINE_TAIGA, SNOWY_TAIGA, GROVE,
                         JAGGED_PEAKS, STONY_PEAKS, FROZEN_PEAKS,
                         SHIELD, YOSEMITE_VALLEY, TSINGY_SPIRES,
                         MEADOW, FOREST, BIRCH_FOREST, FLOWER_FOREST, CHERRY_GROVE, DAPPLED_FOREST -> true;
                    default -> false;
                };
                if (!mountainBiome) continue;
                if (inStructure(structureBoxes, ax, terraceY, az)) continue;
                if (MountainWaterfalls.carvesColumn(terrain, seed, ax, az)) continue;

                buildMeadowSlice(chunk, ax, terraceY, az, biome, bits, x0, z0, pos);
            }
        }
    }

    // -------------------------------------------------------------------------
    // High-Altitude Mountain Rest Camps (Y >= 700, 2x larger basecamp terrace)
    // -------------------------------------------------------------------------

    private static void placeHighAltitudeCamps(ChunkAccess chunk, TerrainEngine terrain, long seed,
                                               int x0, int z0, List<BoundingBox> structureBoxes,
                                               BlockPos.MutableBlockPos pos) {
        int gx0 = Math.floorDiv(x0 - CAMP_REACH, CAMP_GRID);
        int gx1 = Math.floorDiv(x0 + 15 + CAMP_REACH, CAMP_GRID);
        int gz0 = Math.floorDiv(z0 - CAMP_REACH, CAMP_GRID);
        int gz1 = Math.floorDiv(z0 + 15 + CAMP_REACH, CAMP_GRID);
        int maxCampY = chunk.getMaxY() - 28;

        for (int gz = gz0; gz <= gz1; gz++) {
            for (int gx = gx0; gx <= gx1; gx++) {
                long bits = TerrainNoise.hash(seed ^ 0x4ca97e19L, gx, gz);
                if (TerrainNoise.unit(bits) > 0.78) continue;

                // Pick the highest valid mountain point (Y >= 700) among 6 deterministic probes in the cell
                int bestX = 0;
                int bestZ = 0;
                int bestY = Integer.MIN_VALUE;
                TerrainEngine.Column bestCol = null;
                for (int i = 0; i < 6; i++) {
                    int px = gx * CAMP_GRID + 30 + (int) (TerrainNoise.unit(TerrainNoise.mix(bits + 1 + i * 2L)) * (CAMP_GRID - 60));
                    int pz = gz * CAMP_GRID + 30 + (int) (TerrainNoise.unit(TerrainNoise.mix(bits + 2 + i * 2L)) * (CAMP_GRID - 60));
                    TerrainEngine.Column col = terrain.sample(px, pz);
                    if (col.waterLevel() > col.height() || col.river() || col.lake()) continue;
                    int h = col.height();
                    if (h < CAMP_MIN_Y || h > maxCampY) continue;
                    if (col.slope() > 1.25) continue;
                    if (h > bestY) {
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
                if (inStructure(structureBoxes, bestX, bestY, bestZ)) continue;
                if (MountainWaterfalls.carvesColumn(terrain, seed, bestX, bestZ)) continue;

                buildCampSlice(chunk, bestX, bestY, bestZ, bestCol.biome(), bits, x0, z0, pos);
            }
        }
    }

    private static void buildMeadowSlice(ChunkAccess chunk, int ax, int terraceY, int az, BiomeKind biome, long bits,
                                         int x0, int z0, BlockPos.MutableBlockPos pos) {
        CampWriter writer = (x, y, z, state) -> chunk.setBlockState(pos.set(x, y, z), state);
        renderAlpineMeadow(writer, chunk, ax, terraceY, az, biome, bits,
            x0, z0, x0 + 15, z0 + 15, chunk.getMinY() + 2, chunk.getMaxY() - 3);
    }

    private static void renderAlpineMeadow(CampWriter w, ChunkAccess chunk,
                                           int ax, int terraceY, int az, BiomeKind biome, long bits,
                                           int minX, int minZ, int maxX, int maxZ, int minY, int maxY) {
        if (terraceY - 9 < minY || terraceY + 14 > maxY) return;
        double rx = 8.5 + TerrainNoise.unit(TerrainNoise.mix(bits + 11L)) * 5.0; // 8.5..13.5
        double rz = 7.0 + TerrainNoise.unit(TerrainNoise.mix(bits + 12L)) * 4.5; // 7.0..11.5
        double angle = TerrainNoise.unit(TerrainNoise.mix(bits + 13L)) * Math.PI;
        double cos = Math.cos(angle);
        double sin = Math.sin(angle);
        int span = (int) Math.ceil(Math.max(rx, rz)) + 4;

        boolean hasSpring = TerrainNoise.unit(TerrainNoise.mix(bits + 14L)) < 0.38;
        double springX = ax + (TerrainNoise.unit(TerrainNoise.mix(bits + 15L)) - 0.5) * 4.5;
        double springZ = az + (TerrainNoise.unit(TerrainNoise.mix(bits + 16L)) - 0.5) * 4.5;
        double springR = 2.0 + TerrainNoise.unit(TerrainNoise.mix(bits + 17L)) * 0.85;

        BlockState stone = Blocks.STONE.defaultBlockState();
        BlockState andesite = Blocks.ANDESITE.defaultBlockState();
        BlockState mossyCobble = Blocks.MOSSY_COBBLESTONE.defaultBlockState();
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
                if (norm > 1.0) continue;

                long h = TerrainNoise.mix(bits ^ wx * 0x9e3779b97f4a7c15L ^ wz * 0xd1b54a32d192ed03L);
                // Natural rock support belly underneath so the grassy pocket blends smoothly into the cliffside
                int belly = (int) Math.max(2, Math.round((1.0 - norm) * 8.5));
                for (int y = terraceY - belly; y < terraceY; y++) {
                    w.set(wx, y, wz, ((h + y) & 3L) == 0L ? andesite : stone);
                }

                // Clear curved pocket alcove headroom into the mountainside
                int clearH = (int) Math.max(4, Math.round((1.0 - norm * 0.52) * 11.5));
                for (int y = terraceY + 1; y <= terraceY + clearH; y++) {
                    w.set(wx, y, wz, AIR);
                }

                double sDist = hasSpring ? Math.hypot(wx - springX, wz - springZ) + warp * 1.4 : 99.0;
                if (hasSpring && sDist <= springR && norm < 0.72) {
                    int depth = sDist < springR - 1.1 ? 2 : 1;
                    w.set(wx, terraceY - depth - 1, wz, stone);
                    w.set(wx, terraceY - depth, wz, ((h & 1L) == 0L ? Blocks.GRAVEL : Blocks.SAND).defaultBlockState());
                    for (int y = terraceY - depth + 1; y <= terraceY; y++) {
                        w.set(wx, y, wz, staticWater);
                    }
                    if (depth == 1 && (h & 7L) == 0L) {
                        int style = WetlandBlocks.reedStyle(wx, wz);
                        Block reed = (h & 8L) == 0L ? WetlandBlocks.CATTAIL : WetlandBlocks.REED;
                        w.set(wx, terraceY, wz, WetlandBlocks.reedSegment(reed, 1, 0, 2, style));
                        w.set(wx, terraceY + 1, wz, WetlandBlocks.reedSegment(reed, 1, 1, 2, style));
                    } else if ((h & 3L) == 0L) {
                        w.set(wx, terraceY - depth + 1, wz, ClutterBlocks.RIVER_PEBBLES.withCount(2 + (int) (h & 3L), true));
                    }
                } else if (norm <= 0.80) {
                    double mossN = 0.5 + 0.5 * TerrainNoise.simplex(bits + 29L, wx, wz, 6.0);
                    w.set(wx, terraceY - 1, wz, Blocks.DIRT.defaultBlockState());
                    BlockState top = mossN > 0.72
                        ? Blocks.MOSS_BLOCK.defaultBlockState()
                        : Blocks.GRASS_BLOCK.defaultBlockState();
                    w.set(wx, terraceY, wz, top);

                    double r = TerrainNoise.unit(h);
                    if (r < 0.24) {
                        w.set(wx, terraceY + 1, wz, (h & 3L) == 0L
                            ? Blocks.FERN.defaultBlockState()
                            : Blocks.SHORT_GRASS.defaultBlockState());
                    } else if (r < 0.36) {
                        w.set(wx, terraceY + 1, wz, alpineFlower(h));
                    } else if (r < 0.39) {
                        w.set(wx, terraceY + 1, wz, Blocks.SWEET_BERRY_BUSH.defaultBlockState()
                            .setValue(SweetBerryBushBlock.AGE, 2 + (int) (h & 1L)));
                    } else if (r < 0.43) {
                        w.set(wx, terraceY + 1, wz, ClutterBlocks.STONE_PEBBLES.withCount(2 + (int) (h & 3L), false));
                    } else if (r < 0.445 && norm > 0.48) {
                        w.set(wx, terraceY + 1, wz, (h & 1L) == 0L ? mossyCobble : andesite);
                    }
                } else {
                    // Stepped mossy-stone rim easing back into the rocky cliff face
                    w.set(wx, terraceY, wz, (h & 3L) == 0L ? mossyCobble : ((h & 1L) == 0L ? stone : andesite));
                    if (norm >= 0.84 && norm <= 0.96 && (h & 3L) != 0L) {
                        w.set(wx, terraceY + 1, wz, (h & 1L) == 0L ? stoneSlab : andesiteSlab);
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
        renderCamp(writer, level, null, ax, terraceY, az, BiomeKind.TAIGA, bits,
            ax - 26, az - 26, ax + 26, az + 26, level.getMinY() + 2, level.getMaxY() - 3);
    }

    private static void buildCampSlice(ChunkAccess chunk, int ax, int terraceY, int az, BiomeKind biome, long bits,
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
        renderCamp(writer, null, chunk, ax, terraceY, az, biome, bits,
            x0, z0, x0 + 15, z0 + 15, chunk.getMinY() + 2, chunk.getMaxY() - 3);
    }

    private interface CampWriter {
        void set(int x, int y, int z, BlockState state);
        default void setBlockEntity(int x, int y, int z, CompoundTag nbt, String lootTableId, long lootSeed) {}
    }

    private static void renderCamp(CampWriter w, WorldGenLevel level, ChunkAccess chunk,
                                   int ax, int terraceY, int az, BiomeKind biome, long bits,
                                   int minX, int minZ, int maxX, int maxZ, int minY, int maxY) {
        if (terraceY - 17 < minY || terraceY + 22 > maxY) return;
        // 2x spacious high-altitude mountain basecamp so climbers can genuinely stop, shelter, and rest
        double outerR = 23.0;
        double grassR = 18.2;
        double lakeCx = ax - 8.2;
        double lakeCz = az + 1.0;
        double lakeR = 6.8;
        int span = 26;
        BlockState stone = Blocks.STONE.defaultBlockState();
        BlockState andesite = Blocks.ANDESITE.defaultBlockState();
        BlockState mossyCobble = Blocks.MOSSY_COBBLESTONE.defaultBlockState();
        BlockState stoneSlab = Blocks.STONE_SLAB.defaultBlockState().setValue(SlabBlock.TYPE, SlabType.BOTTOM);
        BlockState andesiteSlab = Blocks.ANDESITE_SLAB.defaultBlockState().setValue(SlabBlock.TYPE, SlabType.BOTTOM);

        // 1. Sculpt deep rocky cliff shelf, spacious grassy shelter terrace, stepped stone-slab rim, and alpine pond
        for (int wz = Math.max(minZ, az - span); wz <= Math.min(maxZ, az + span); wz++) {
            for (int wx = Math.max(minX, ax - span); wx <= Math.min(maxX, ax + span); wx++) {
                double n = TerrainNoise.simplex(bits + 5, wx, wz, 11.5) * 2.1;
                double dist = Math.hypot(wx - ax, wz - az) + n;
                if (dist > outerR) continue;

                long h = TerrainNoise.mix(bits ^ wx * 0x9e3779b97f4a7c15L ^ wz * 0xd1b54a32d192ed03L);
                // Deep tapered stone shelf belly underneath so the 2x terrace sits solidly on steep Y=700+ peaks
                int belly = (int) Math.max(3, Math.round((1.0 - dist / outerR) * 16.0));
                for (int y = terraceY - belly; y < terraceY; y++) {
                    w.set(wx, y, wz, ((h + y) & 3L) == 0L ? andesite : stone);
                }
                // Tall arched headroom cutout above the high-mountain camp plateau
                int clearH = (int) Math.max(7, Math.round((1.0 - (dist / outerR) * 0.48) * 20.0));
                for (int y = terraceY + 1; y <= terraceY + clearH; y++) {
                    w.set(wx, y, wz, AIR);
                }

                double lDist = Math.hypot(wx - lakeCx, wz - lakeCz) + n * 0.45;
                if (lDist <= lakeR) {
                    int depth = lDist < lakeR - 3.0 ? 3 : (lDist < lakeR - 1.3 ? 2 : 1);
                    w.set(wx, terraceY - depth - 1, wz, stone);
                    w.set(wx, terraceY - depth, wz, ((h & 1L) == 0L ? Blocks.GRAVEL : Blocks.SAND).defaultBlockState());
                    for (int y = terraceY - depth + 1; y <= terraceY; y++) {
                        w.set(wx, y, wz, CaveLiquids.water());
                    }
                    if (depth == 1 && (h & 7L) == 0L) {
                        int style = WetlandBlocks.reedStyle(wx, wz);
                        Block reed = (h & 8L) == 0L ? WetlandBlocks.CATTAIL : WetlandBlocks.REED;
                        w.set(wx, terraceY, wz, WetlandBlocks.reedSegment(reed, 1, 0, 2, style));
                        w.set(wx, terraceY + 1, wz, WetlandBlocks.reedSegment(reed, 1, 1, 2, style));
                    } else if ((h & 3L) == 0L) {
                        w.set(wx, terraceY - depth + 1, wz, ClutterBlocks.RIVER_PEBBLES.withCount(2 + (int) (h & 3L), true));
                    }
                } else if (dist <= grassR) {
                    w.set(wx, terraceY - 1, wz, Blocks.DIRT.defaultBlockState());
                    boolean mossySpot = (h & 7L) == 0L && dist > grassR - 3.5;
                    w.set(wx, terraceY, wz, mossySpot ? Blocks.MOSS_BLOCK.defaultBlockState() : Blocks.GRASS_BLOCK.defaultBlockState());
                    // Leave generous dry camp pad clean around the vanilla 8x8 tent & twin campfires
                    boolean onCampPad = wx >= ax - 3 && wx <= ax + 13 && wz >= az - 6 && wz <= az + 8;
                    if (!onCampPad) {
                        double r = TerrainNoise.unit(h);
                        if (r < 0.16) {
                            w.set(wx, terraceY + 1, wz, (h & 3L) == 0L
                                ? Blocks.FERN.defaultBlockState()
                                : Blocks.SHORT_GRASS.defaultBlockState());
                        } else if (r < 0.24) {
                            w.set(wx, terraceY + 1, wz, alpineFlower(h));
                        } else if (r < 0.29) {
                            w.set(wx, terraceY + 1, wz, ClutterBlocks.STONE_PEBBLES.withCount(2 + (int) (h & 3L), false));
                        }
                    }
                } else {
                    // Wide stepped natural rock-slab rim around the high-altitude basecamp
                    w.set(wx, terraceY, wz, (h & 3L) == 0L ? mossyCobble : ((h & 1L) == 0L ? stone : andesite));
                    if (dist >= grassR + 0.8 && dist <= outerR - 0.8 && (h & 3L) != 0L) {
                        w.set(wx, terraceY + 1, wz, (h & 1L) == 0L ? stoneSlab : andesiteSlab);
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
            CompoundTag root = NbtIo.readCompressed(in, NbtAccounter.unlimitedHeap());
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

    private static boolean inStructure(List<BoundingBox> boxes, int x, int y, int z) {
        if (boxes.isEmpty()) return false;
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
