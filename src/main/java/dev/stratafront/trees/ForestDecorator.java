package dev.stratafront.trees;

import dev.stratafront.terrain.BiomeKind;
import dev.stratafront.terrain.CaveEntrances;
import dev.stratafront.terrain.Microgeomorphology;
import dev.stratafront.terrain.MountainWaterfalls;
import dev.stratafront.terrain.RegionalClimate;
import dev.stratafront.clutter.GroundClutterBlock;
import dev.stratafront.clutter.SandDriftBlock;
import dev.stratafront.terrain.TerrainEngine;
import dev.stratafront.world.ColumnBlocks;
import dev.stratafront.world.StructurePlacementRules;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReferenceArray;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.structure.BoundingBox;

import static dev.stratafront.terrain.WorldOption.*;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.chunk.ChunkAccess;

import static dev.stratafront.trees.TreeShapes.Site.*;
import static dev.stratafront.trees.TreeShapes.Wood.*;

public final class ForestDecorator {
    private static final int FOREST_GRID = 7;
    private static final int WILLOW_GRID = 14;
    private static final int SHAPE_CACHE_SIZE = 512;
    private static final int WILLOW_CACHE_SIZE = 512;
    static final long FOREST_SALT = 0x51853CE690899BFDL;
    private static final long WILLOW_SALT = 0xFD6D013388E8ADFDL;
    private static final double FOREST_EDGE = 0.28;
    private static final double WOODLAND_DENSITY = 0.30;
    private static final int HABITAT_CELL = 16;
    private static final int[] HABITAT_RADII = { 9, 22, 43, 74, 120, 185, 265 };
    private static final AtomicReferenceArray<CachedWillow> WILLOWS = new AtomicReferenceArray<>(WILLOW_CACHE_SIZE);
    private static final BlockState[][] LOGS = new BlockState[TreeShapes.Wood.values().length][3];
    private static final BlockState[][] LEAVES = new BlockState[TreeShapes.Wood.values().length * 3][8];
    private static final BlockState ROOT = Blocks.MANGROVE_ROOTS.defaultBlockState();

    private record Profile(TreeShapes.Site site, double density, TreeShapes.Wood... trees) {
        TreeShapes.Wood choose(long random) {
            return trees[index(random, trees.length)];
        }
    }

    record Template(TreeShapes.Wood wood, TreeShapes.Site site, TreeShapes.Size size, int biome, int variant) {
        private static final AtomicReferenceArray<CachedTree> SHAPES = new AtomicReferenceArray<>(SHAPE_CACHE_SIZE);

        private int slot() {
            int hash = hashCode();
            return (hash ^ hash >>> 16) & (SHAPE_CACHE_SIZE - 1);
        }

        TreeShapes.Voxel[] legacy() {
            int slot = slot();
            CachedTree cached = SHAPES.get(slot);
            if (cached != null && cached.template().equals(this)) return cached.shape();
            TreeShapes.Voxel[] shape = TreeShapes.create(wood, site, size, biome, variant);
            SHAPES.set(slot, new CachedTree(this, shape));
            return shape;
        }

        TreeShapes.Voxel[] wild(BiomeKind habitat, boolean enabled, int trunkY, int maxYExclusive) {
            if (!enabled) return legacy();
            // The TROPICAL site also covers oases and tsingy. Gate on the actual
            // column, never on a salt hash or a neighboring chunk's contents.
            boolean bamboo = habitat == BiomeKind.BAMBOO_JUNGLE;
            if (wood != JUNGLE || site != TROPICAL || !(bamboo || habitat == BiomeKind.JUNGLE)) {
                return silhouette(trunkY, maxYExclusive);
            }
            int slot = ((bamboo ? JungleCache.AGES : 0) + size.ordinal()) * TreeShapes.VARIANTS + variant;
            Silhouette candidate = JungleCache.TREES.get(slot);
            if (candidate == null || !candidate.template().equals(this)) {
                candidate = Silhouette.measure(this, TreeShapes.rainforest(size, biome, variant, bamboo));
                JungleCache.TREES.set(slot, candidate);
            }
            return candidate.fits(trunkY, maxYExclusive) ? candidate.shape() : legacy();
        }

        // Two habitats, five ages and thirty variants. Avoid re-measuring the
        // old footprint on hash collisions in dense stands; allocate only on use.
        private static final class JungleCache {
            static final int AGES = TreeShapes.Size.values().length;
            static final AtomicReferenceArray<Silhouette> TREES =
                new AtomicReferenceArray<>(2 * AGES * TreeShapes.VARIANTS);
        }

        TreeShapes.Voxel[] silhouette(int trunkY, int maxYExclusive) {
            if (!TreeShapes.supportsSilhouette(wood, site, size)) return legacy();
            Silhouette candidate = bounded(trunkY, maxYExclusive);
            return candidate == null ? legacy() : candidate.shape();
        }

        Silhouette substitute(TreeShapes.Wood alternative, int trunkY, int maxYExclusive) {
            if (alternative != ALDER && alternative != LARCH) return null;
            return new Template(alternative, site, size, biome, variant).bounded(trunkY, maxYExclusive);
        }

        private Silhouette bounded(int trunkY, int maxYExclusive) {
            int slot = slot();
            Silhouette cached = Silhouette.CACHE.get(slot);
            if (cached == null || !cached.template().equals(this)) {
                cached = Silhouette.measure(this, TreeShapes.create(wood, site, size, biome, variant, false, true));
                Silhouette.CACHE.set(slot, cached);
            }
            // Never use local air, existing crowns or structure boxes to select a template.
            // Every intersecting chunk must pick the same tree before rotation and clipping.
            return cached.fits(trunkY, maxYExclusive) ? cached : null;
        }
    }

    private record CachedTree(Template template, TreeShapes.Voxel[] shape) { }

    // Separate lazy storage keeps the original cache key, slots and generation cost when OFF.
    // Bounds are measured once on a miss, including the highest leaf, not just the trunk.
    record Silhouette(Template template, TreeShapes.Voxel[] shape, int height, int reach) {
        private static final AtomicReferenceArray<Silhouette> CACHE = new AtomicReferenceArray<>(SHAPE_CACHE_SIZE);

        static Silhouette measure(Template template, TreeShapes.Voxel[] shape) {
            int height = 0, reach = 0;
            for (TreeShapes.Voxel voxel : shape) {
                height = Math.max(height, voxel.y() + 1);
                reach = Math.max(reach, Math.max(Math.abs(voxel.x()), Math.abs(voxel.z())));
            }
            return new Silhouette(template, shape, height, reach);
        }

        boolean fits(int trunkY, int maxYExclusive) {
            return height > 0 && reach <= TreeShapes.REACH && height <= maxYExclusive - trunkY;
        }
    }

    private record WillowTemplate(TreeShapes.Size age, int biome, int variant, int size) {
        TreeShapes.Voxel[] make() {
            return TreeShapes.willow(age, biome, variant, size);
        }
    }

    private record CachedWillow(WillowTemplate template, TreeShapes.Voxel[] shape) { }

    // Willow, snow-special and ordinary non-edge trees keep the original random turn.
    record Plant(TreeShapes.Wood wood, int foliage, TreeShapes.Voxel[] shape, double edge, double dx, double dz,
                 double headland, double windX, double windZ) {
        Plant(TreeShapes.Wood wood, int foliage, TreeShapes.Voxel[] shape) {
            this(wood, foliage, shape, 0, 0, 0, 0, 0, 0);
        }

        Plant(TreeShapes.Wood wood, int foliage, TreeShapes.Voxel[] shape, double edge, double dx, double dz) {
            this(wood, foliage, shape, edge, dx, dz, 0, 0, 0);
        }

        static boolean eligible(TreeShapes.Wood wood, TreeShapes.Site site, TerrainEngine.Column column,
                                boolean woodland, double edge) {
            return woodland && edge > 0 && site != TROPICAL && site != FLOODPLAIN
                && wood != MANGROVE && wood != JUNGLE && !column.river() && !column.lake()
                && column.waterLevel() <= column.height();
        }

        static boolean windEligible(TreeShapes.Wood wood, TreeShapes.Site site, TerrainEngine.Column column,
                                    boolean woodland, double headland) {
            return woodland && headland >= 0.25 && site != TROPICAL && site != FLOODPLAIN
                && wood != MANGROVE && wood != JUNGLE && !column.river() && !column.lake()
                && column.waterLevel() <= column.height();
        }

        int rotation(long random) {
            int original = (int) (random >>> 62);
            if (headland >= 0.25) {
                return EdgeCrown.rotation(shape, original, random, edge, dx, dz, headland, windX, windZ);
            }
            return edge > 0 ? EdgeCrown.rotation(shape, original, random, edge, dx, dz) : original;
        }
    }

    private static final class ForestGrowth {
        private final TerrainEngine terrain;
        private final double width;
        private final boolean edgeCrowns, silhouettes, woodlandMix, waterWindTraces;
        private final int patchScale;
        private final double edge, gaps, gapsOption, edgeWidthOption, agePower, oldShare;

        ForestGrowth(TerrainEngine terrain) {
            this.terrain = terrain;
            var settings = terrain.settings();
            this.width = Math.max(12, settings.landscape().forestMaturityDistance());
            edgeCrowns = settings.edgeCrownsEnabled();
            silhouettes = settings.treeSilhouettesEnabled();
            woodlandMix = settings.woodlandMixEnabled();
            waterWindTraces = settings.waterWindTracesEnabled();
            patchScale = NaturalTransitions.forestPatchScale(terrain);
            edgeWidthOption = Math.clamp(settings.option(FOREST_EDGE_WIDTH), 0, 4);
            edge = NaturalTransitions.forestEdgeThreshold(terrain);
            gapsOption = Math.clamp(settings.option(FOREST_GAPS), 0, 3.75);
            gaps = NaturalTransitions.forestGaps(terrain);
            agePower = Math.clamp(settings.option(FOREST_AGE_POWER), 0.08, 12);
            oldShare = Math.clamp(settings.option(FOREST_OLD_SHARE), 0, 4);
        }

        double gradientX(long seed, int x, int z) {
            return (cover(seed, x + 12, z) - cover(seed, x - 12, z)) / 24;
        }

        double gradientZ(long seed, int x, int z) {
            return (cover(seed, x, z + 12) - cover(seed, x, z - 12)) / 24;
        }

        double age(int x, int z, double cover, boolean woodland, double dx, double dz) {
            // Divide the cover field's signed distance from the edge by its local gradient.
            double distance = Math.max(0, cover - edge) / (0.00115 + 0.78 * Math.hypot(dx, dz));
            double depth = woodland ? distanceToHabitatEdge(x, z, Math.min(distance, width)) : distance;
            return Math.pow(Math.min(1, depth / width), agePower);
        }

        private double cover(long seed, int x, int z) {
            return vegetationCover(seed, x, z, patchScale, gaps);
        }

        private double distanceToHabitatEdge(int x, int z, double reach) {
            for (int radius : HABITAT_RADII) {
                double estimate = radius * 0.72;
                if (estimate >= reach) break;
                int diagonal = (int) Math.round(radius * 0.707107);
                if (!wooded(x + radius, z) || !wooded(x - radius, z) || !wooded(x, z + radius) || !wooded(x, z - radius)
                    || !wooded(x + diagonal, z + diagonal) || !wooded(x - diagonal, z + diagonal)
                    || !wooded(x + diagonal, z - diagonal) || !wooded(x - diagonal, z - diagonal)) {
                    return estimate;
                }
            }
            return reach;
        }

        private boolean wooded(int x, int z) {
            int gx = Math.floorDiv(x, HABITAT_CELL);
            int gz = Math.floorDiv(z, HABITAT_CELL);
            int cached = terrain.cachedHabitat(gx, gz);
            if (cached >= 0) return cached != 0;
            TerrainEngine.Column column = terrain.sample(gx * HABITAT_CELL + HABITAT_CELL / 2,
                gz * HABITAT_CELL + HABITAT_CELL / 2);
            Profile profile = FORESTS.get(column.biome().key());
            boolean result = profile != null && profile.density() >= WOODLAND_DENSITY && column.waterLevel() <= column.height();
            terrain.cacheHabitat(gx, gz, result);
            return result;
        }
    }

    private static final Set<String> WILLOW_HABITATS = Set.of(
        "beach", "stony_shore", "river", "plains", "meadow", "flower_forest", "forest", "birch_forest",
        "dark_forest", "taiga", "old_growth_pine_taiga", "savanna", "wooded_badlands",
        "jungle", "bamboo_jungle", "swamp", "mangrove_swamp", "cherry_grove", "grove",
        "shield", "yosemite_valley", "desert_oasis");

    private static final Map<String, Profile> FORESTS = Map.ofEntries(
        Map.entry("plains", new Profile(OPEN, 0.045, OAK, OAK, BIRCH)),
        Map.entry("sunflower_plains", new Profile(OPEN, 0.036, OAK, BIRCH)),
        Map.entry("meadow", new Profile(ALPINE, 0.03, BIRCH, OAK, SPRUCE)),
        Map.entry("flower_forest", new Profile(TEMPERATE, 0.32, OAK, OAK, BIRCH)),
        Map.entry("forest", new Profile(TEMPERATE, 0.61, OAK, OAK, OAK, BIRCH)),
        Map.entry("birch_forest", new Profile(TEMPERATE, 0.69, BIRCH)),
        Map.entry("old_growth_birch_forest", new Profile(ANCIENT, 0.58, BIRCH)),
        Map.entry("dark_forest", new Profile(ANCIENT, 0.54, DARK_OAK, DARK_OAK, OAK, BIRCH)),
        Map.entry("pale_garden", new Profile(ANCIENT, 0.50, PALE_OAK)),
        Map.entry("dappled_forest", new Profile(TEMPERATE, 0.65, POPLAR, POPLAR, POPLAR, POPLAR, SPRUCE)),
        Map.entry("taiga", new Profile(TEMPERATE, 0.61, SPRUCE, SPRUCE, SPRUCE, BIRCH)),
        Map.entry("old_growth_pine_taiga", new Profile(ANCIENT, 0.54, SPRUCE)),
        Map.entry("old_growth_spruce_taiga", new Profile(ANCIENT, 0.59, SPRUCE)),
        Map.entry("snowy_taiga", new Profile(ALPINE, 0.51, SPRUCE)),
        Map.entry("snowy_plains", new Profile(ALPINE, 0.025, SPRUCE)),
        Map.entry("windswept_forest", new Profile(ALPINE, 0.38, SPRUCE, OAK)),
        Map.entry("savanna", new Profile(OPEN, 0.21, ACACIA, ACACIA, ACACIA, OAK)),
        Map.entry("savanna_plateau", new Profile(OPEN, 0.18, ACACIA, ACACIA, OAK)),
        Map.entry("windswept_savanna", new Profile(OPEN, 0.13, ACACIA)),
        Map.entry("wooded_badlands", new Profile(OPEN, 0.34, OAK, OAK, ACACIA, DARK_OAK)),
        Map.entry("jungle", new Profile(TROPICAL, 0.78, JUNGLE, JUNGLE, JUNGLE, OAK)),
        Map.entry("bamboo_jungle", new Profile(TROPICAL, 0.49, JUNGLE, JUNGLE, OAK)),
        Map.entry("sparse_jungle", new Profile(TROPICAL, 0.35, JUNGLE, JUNGLE, OAK)),
        Map.entry("swamp", new Profile(FLOODPLAIN, 0.33, OAK)),
        Map.entry("mangrove_swamp", new Profile(FLOODPLAIN, 0.46, MANGROVE, MANGROVE, MANGROVE, OAK)),
        Map.entry("cherry_grove", new Profile(ALPINE, 0.22, CHERRY)),
        Map.entry("grove", new Profile(ALPINE, 0.39, SPRUCE)),
        Map.entry("river", new Profile(FLOODPLAIN, 0.08, OAK, BIRCH)),
        Map.entry("frozen_river", new Profile(ALPINE, 0.06, SPRUCE, BIRCH)),
        // 0.11.0 signature custom geo-biomes
        Map.entry("white_cliffs", new Profile(TEMPERATE, 0.28, BIRCH, BIRCH, BIRCH, OAK)),
        Map.entry("sea_cliffs", new Profile(ALPINE, 0.07, SPRUCE, OAK)),
        Map.entry("shield", new Profile(ANCIENT, 0.48, SPRUCE, SPRUCE, BIRCH, OAK)),
        Map.entry("desert_oasis", new Profile(TROPICAL, 0.42, JUNGLE, JUNGLE, AZALEA)),
        Map.entry("bryce_hoodoos", new Profile(ALPINE, 0.09, SPRUCE, OAK)),
        Map.entry("yosemite_valley", new Profile(ANCIENT, 0.46, SPRUCE, OAK, BIRCH)),
        Map.entry("tsingy_spires", new Profile(TROPICAL, 0.30, JUNGLE, JUNGLE, OAK)),
        Map.entry("volcanic_caldera", new Profile(ALPINE, 0.04, SPRUCE, OAK))
    );

    static {
        states(OAK, Blocks.OAK_LOG.defaultBlockState(), Blocks.OAK_LEAVES.defaultBlockState());
        states(BIRCH, Blocks.BIRCH_LOG.defaultBlockState(), Blocks.BIRCH_LEAVES.defaultBlockState());
        states(SPRUCE, Blocks.SPRUCE_LOG.defaultBlockState(), Blocks.SPRUCE_LEAVES.defaultBlockState());
        states(JUNGLE, Blocks.JUNGLE_LOG.defaultBlockState(), Blocks.JUNGLE_LEAVES.defaultBlockState());
        states(ACACIA, Blocks.ACACIA_LOG.defaultBlockState(), Blocks.ACACIA_LEAVES.defaultBlockState());
        states(DARK_OAK, Blocks.DARK_OAK_LOG.defaultBlockState(), Blocks.DARK_OAK_LEAVES.defaultBlockState());
        states(MANGROVE, Blocks.MANGROVE_LOG.defaultBlockState(), Blocks.MANGROVE_LEAVES.defaultBlockState());
        states(CHERRY, Blocks.CHERRY_LOG.defaultBlockState(), Blocks.CHERRY_LEAVES.defaultBlockState());
        states(PALE_OAK, Blocks.PALE_OAK_LOG.defaultBlockState(), Blocks.PALE_OAK_LEAVES.defaultBlockState());
        states(POPLAR, Blocks.POPLAR_LOG.defaultBlockState(), Blocks.ORANGE_POPLAR_LEAVES.defaultBlockState());
        leafStates(POPLAR, 1, Blocks.RED_POPLAR_LEAVES.defaultBlockState());
        leafStates(POPLAR, 2, Blocks.YELLOW_POPLAR_LEAVES.defaultBlockState());
        states(ALDER, Blocks.DARK_OAK_LOG.defaultBlockState(), Blocks.DARK_OAK_LEAVES.defaultBlockState());
        states(LARCH, Blocks.SPRUCE_LOG.defaultBlockState(), Blocks.SPRUCE_LEAVES.defaultBlockState());
        states(AZALEA, Blocks.OAK_LOG.defaultBlockState(), Blocks.AZALEA_LEAVES.defaultBlockState());
        leafStates(AZALEA, 1, Blocks.FLOWERING_AZALEA_LEAVES.defaultBlockState());
    }

    private ForestDecorator() { }

    static boolean isWoodlandBiome(String biomeKey) {
        Profile profile = FORESTS.get(biomeKey);
        return profile != null && profile.density() >= WOODLAND_DENSITY;
    }

    public static void place(ChunkAccess chunk, TerrainEngine terrain, long seed) {
        place(chunk, terrain, seed, List.of());
    }

    public static void place(ChunkAccess chunk, TerrainEngine terrain, long seed, List<BoundingBox> structureBoxes) {
        var landscape = terrain.settings().landscape();
        if (landscape.willowDensity() > 0) {
            int scale = TreeShapes.willowScale(landscape.willowSize());
            placeGrid(chunk, terrain, seed ^ WILLOW_SALT, WILLOW_GRID,
                TreeShapes.willowReach(scale), landscape.willowDensity(), scale, structureBoxes);
            placeSpringPondWillows(chunk, terrain, scale, structureBoxes);
        }
        if (landscape.forestDensity() > 0) {
            placeGrid(chunk, terrain, seed, FOREST_GRID, TreeShapes.REACH, landscape.forestDensity(), 0, structureBoxes);
        }
        FieldShrubs.place(chunk, terrain, seed, structureBoxes);
    }

    private static boolean blockedByStructure(List<BoundingBox> boxes, int x, int y, int z) {
        if (boxes.isEmpty()) return false;
        for (int i = 0; i < boxes.size(); i++) {
            BoundingBox b = boxes.get(i);
            if (StructurePlacementRules.withinBox(
                b.minX(), b.minY(), b.minZ(), b.maxX(), b.maxY(), b.maxZ(),
                x, y, z, 7, 6, 10)) {
                return true;
            }
        }
        return false;
    }

    private static boolean insideStructureVoxel(List<BoundingBox> boxes, int x, int y, int z) {
        if (boxes.isEmpty()) return false;
        for (int i = 0; i < boxes.size(); i++) {
            BoundingBox b = boxes.get(i);
            if (StructurePlacementRules.withinBox(
                b.minX(), b.minY(), b.minZ(), b.maxX(), b.maxY(), b.maxZ(),
                x, y, z, 2, 1, 1)) {
                return true;
            }
        }
        return false;
    }

    private static void placeGrid(ChunkAccess chunk, TerrainEngine terrain, long seed, int grid,
                                  int reach, double density, int willowScale, List<BoundingBox> structureBoxes) {
        int minX = chunk.getPos().getMinBlockX();
        int minZ = chunk.getPos().getMinBlockZ();
        int maxX = minX + 15;
        int maxZ = minZ + 15;
        int firstX = Math.floorDiv(minX - reach, grid);
        int firstZ = Math.floorDiv(minZ - reach, grid);
        int lastX = Math.floorDiv(maxX + reach, grid);
        int lastZ = Math.floorDiv(maxZ + reach, grid);
        BlockPos.MutableBlockPos position = new BlockPos.MutableBlockPos();
        ForestGrowth growth = willowScale == 0 ? new ForestGrowth(terrain) : null;

        // Every chunk visits the same lattice in the same order, but clips each tree to its own bounds.
        for (int gridZ = firstZ; gridZ <= lastZ; gridZ++) {
            for (int gridX = firstX; gridX <= lastX; gridX++) {
                long random = coordinateHash(seed, gridX, gridZ);
                int x = gridX * grid + 1 + index(random, grid - 2);
                int z = gridZ * grid + 1 + index(random >>> 12, grid - 2);
                if (x + reach < minX || x - reach > maxX || z + reach < minZ || z - reach > maxZ) {
                    continue;
                }

                TerrainEngine.Column column = terrain.sample(x, z);
                int y = column.height() + 1;
                if (blockedByStructure(structureBoxes, x, y, z)) {
                    continue;
                }
                Plant plant = growth != null ? forest(terrain, column, density, growth, seed, x, z, random)
                    : willow(terrain, column, x, z, density, willowScale, random, terrain.settings().option(WILLOW_SHORE_REACH));
                if (plant == null) {
                    continue;
                }
                boolean mangrove = plant.wood() == MANGROVE;
                boolean snowSpruce = plant.wood() == SPRUCE
                    && column.height() >= TerrainEngine.SEA_LEVEL + 75
                    && ColumnBlocks.isSnowSurface(terrain, seed, column, x, z);
                if (!snowSpruce && !ColumnBlocks.isTreePlantableSurface(terrain, seed, column, x, z, mangrove)) {
                    continue;
                }
                if (column.biome() == BiomeKind.TSINGY_SPIRES && !isClearTsingyCanyonFloor(terrain, x, z, column)) {
                    continue;
                }
                if (isCutByCaveEntrance(terrain, column, x, z)
                    || MountainWaterfalls.carvesColumn(terrain, seed, x, z)
                    || terrain.microgeomorphology().blocksTreeAt(x, z)) {
                    continue;
                }
                // IMPORTANT: never abort a tree based on chunk-local getBlockState(x, y-1, z), because neighboring
                // chunks cannot see vanilla disk_sand/disk_clay edits in this chunk and would draw a sliced floating canopy.
                // Instead, if vanilla biome decoration painted sand/gravel/clay onto a plantable riverbank cell,
                // ground the trunk cleanly onto dirt right under its own base.
                if (x >= minX && x <= maxX && z >= minZ && z <= maxZ && !chunk.isOutsideBuildHeight(y - 1)) {
                    BlockState ground = chunk.getBlockState(position.set(x, y - 1, z));
                    if (!ColumnBlocks.isPlantableSoilBlock(ground, column.slope(), mangrove)
                        && (ground.is(Blocks.SAND) || ground.is(Blocks.GRAVEL) || ground.is(Blocks.CLAY))) {
                        chunk.setBlockState(position, Blocks.DIRT.defaultBlockState());
                    }
                }
                // One deterministic turn for the complete template, before clipping to this chunk.
                int rotation = plant.rotation(random);

                for (TreeShapes.Voxel voxel : plant.shape()) {
                    int blockX = x + rotateX(voxel.x(), voxel.z(), rotation);
                    int blockZ = z + rotateZ(voxel.x(), voxel.z(), rotation);
                    int blockY = y + voxel.y();
                    if (blockX < minX || blockX > maxX || blockZ < minZ || blockZ > maxZ
                        || chunk.isOutsideBuildHeight(blockY)) {
                        continue;
                    }
                    if (insideStructureVoxel(structureBoxes, blockX, blockY, blockZ)) {
                        continue;
                    }
                    boolean leaves = voxel.material() == TreeShapes.Material.LEAVES;
                    if (voxel.isRoot() && plant.wood() != MANGROVE) {
                        placeGroundedRootVoxel(chunk, terrain, plant.wood(), rotation, plant.foliage(), voxel,
                            x, y, z, blockX, blockY, blockZ, structureBoxes, position);
                        continue;
                    }
                    position.set(blockX, blockY, blockZ);
                    BlockState previous = chunk.getBlockState(position);
                    boolean replaceable = isReplaceableSurface(previous);
                    if (!replaceable && (leaves || !previous.is(BlockTags.LEAVES))
                        && !(plant.wood() == MANGROVE && !leaves && previous.is(Blocks.WATER))) {
                        continue;
                    }
                    chunk.setBlockState(position, state(plant.wood(), rotation, plant.foliage(), voxel, previous));

                    // Ground any overhanging 2x2 / 3x3 trunk base column straight down into sloped terrain.
                    if (!leaves && voxel.y() == 0 && plant.wood() != MANGROVE) {
                        int colGround = terrain.sample(blockX, blockZ).height();
                        int drop = (blockY - 1) - colGround;
                        if (drop > 0) {
                            int maxDrop = Math.min(drop, 8);
                            BlockState pillar = WoodParts.bark(plant.wood(), Direction.Axis.Y);
                            for (int dy = 1; dy <= maxDrop; dy++) {
                                int py = blockY - dy;
                                if (chunk.isOutsideBuildHeight(py)) break;
                                if (insideStructureVoxel(structureBoxes, blockX, py, blockZ)) break;
                                position.set(blockX, py, blockZ);
                                BlockState prev = chunk.getBlockState(position);
                                if (isReplaceableSurface(prev) || prev.is(Blocks.WATER)) {
                                    chunk.setBlockState(position, pillar);
                                }
                            }
                        }
                    }
                }
                if (plant.wood() != MANGROVE && column.slope() > 0.22
                    && x >= minX - 2 && x <= maxX + 2 && z >= minZ - 2 && z <= maxZ + 2) {
                    placeWorldSlopeRoots(chunk, terrain, plant.wood(), x, y, z, minX, maxX, minZ, maxZ, structureBoxes);
                }
            }
        }
    }

    /** Places weeping willows beside larger natural spring ponds seamlessly across chunk borders. */
    private static void placeSpringPondWillows(ChunkAccess chunk, TerrainEngine terrain, int willowScale,
                                               List<BoundingBox> structureBoxes) {
        Microgeomorphology micro = terrain.microgeomorphology();
        if (!micro.springsEnabled()) return;
        int reach = TreeShapes.willowReach(willowScale);
        int minX = chunk.getPos().getMinBlockX();
        int minZ = chunk.getPos().getMinBlockZ();
        int maxX = minX + 15;
        int maxZ = minZ + 15;
        List<Microgeomorphology.SpringSite> springs = micro.springsForRegion(
            minX - reach, minZ - reach, maxX + reach, maxZ + reach);
        if (springs.isEmpty()) return;

        BlockPos.MutableBlockPos position = new BlockPos.MutableBlockPos();
        for (int i = 0; i < springs.size(); i++) {
            Microgeomorphology.SpringSite site = springs.get(i);
            if (!site.hasWillow()) continue;
            int x = site.willowX();
            int y = site.willowY();
            int z = site.willowZ();
            if (x + reach < minX || x - reach > maxX || z + reach < minZ || z - reach > maxZ) continue;
            if (blockedByStructure(structureBoxes, x, y, z)) continue;

            long salt = site.willowSalt();
            TreeShapes.Size age = site.pondRadius() >= 4.9
                ? (index(salt >>> 20, 2) == 0 ? TreeShapes.Size.MEDIUM : TreeShapes.Size.MEDIUM_LARGE)
                : (index(salt >>> 20, 3) == 0 ? TreeShapes.Size.SMALL : TreeShapes.Size.MEDIUM_SMALL);
            WillowTemplate template = new WillowTemplate(
                age, site.biome().key().hashCode(), index(salt >>> 33, TreeShapes.VARIANTS), willowScale);
            TreeShapes.Voxel[] shape = willowShape(template);
            int rotation = (int) (salt >>> 62);

            if (x >= minX && x <= maxX && z >= minZ && z <= maxZ && !chunk.isOutsideBuildHeight(y - 1)) {
                BlockState ground = chunk.getBlockState(position.set(x, y - 1, z));
                if (ground.is(Blocks.SAND) || ground.is(Blocks.GRAVEL) || ground.is(Blocks.CLAY)) {
                    chunk.setBlockState(position, Blocks.DIRT.defaultBlockState());
                }
            }
            for (TreeShapes.Voxel voxel : shape) {
                int blockX = x + rotateX(voxel.x(), voxel.z(), rotation);
                int blockZ = z + rotateZ(voxel.x(), voxel.z(), rotation);
                int blockY = y + voxel.y();
                if (blockX < minX || blockX > maxX || blockZ < minZ || blockZ > maxZ
                    || chunk.isOutsideBuildHeight(blockY)) {
                    continue;
                }
                if (insideStructureVoxel(structureBoxes, blockX, blockY, blockZ)) continue;
                boolean leaves = voxel.material() == TreeShapes.Material.LEAVES;
                if (voxel.isRoot()) {
                    placeGroundedRootVoxel(chunk, terrain, OAK, rotation, 0, voxel,
                        x, y, z, blockX, blockY, blockZ, structureBoxes, position);
                    continue;
                }
                position.set(blockX, blockY, blockZ);
                BlockState previous = chunk.getBlockState(position);
                boolean replaceable = isReplaceableSurface(previous);
                if (!replaceable && (leaves || !previous.is(BlockTags.LEAVES))) continue;
                chunk.setBlockState(position, state(OAK, rotation, 0, voxel, previous));
            }
        }
    }

    /**
     * Drapes every non-mangrove surface root voxel directly onto the real hillside terrain so roots
     * visibly clasp and wrap down slopes instead of hovering horizontally in midair.
     */
    private static void placeGroundedRootVoxel(ChunkAccess chunk, TerrainEngine terrain, TreeShapes.Wood wood,
                                               int rotation, int foliage, TreeShapes.Voxel voxel,
                                               int trunkX, int trunkY, int trunkZ,
                                               int bx, int origY, int bz,
                                               List<BoundingBox> structureBoxes, BlockPos.MutableBlockPos pos) {
        int colGround = terrain.sample(bx, bz).height();
        int groundTop = colGround + 1;
        if (insideStructureVoxel(structureBoxes, bx, groundTop, bz)) return;
        int drop = origY - groundTop; // >0 = downhill air gap; <0 = uphill bank
        int radial = Math.max(Math.abs(bx - trunkX), Math.abs(bz - trunkZ));

        // Flat ground: place the exact sculpted root voxel cleanly.
        if (drop == 0) {
            if (chunk.isOutsideBuildHeight(origY)) return;
            pos.set(bx, origY, bz);
            BlockState prev = chunk.getBlockState(pos);
            if (isReplaceableSurface(prev) || prev.is(BlockTags.LEAVES)) {
                chunk.setBlockState(pos, state(wood, rotation, foliage, voxel, prev));
            }
            return;
        }

        Direction towardTrunk = directionToward(bx, bz, trunkX, trunkZ);
        int innerX = bx + towardTrunk.getStepX();
        int innerZ = bz + towardTrunk.getStepZ();
        int innerGround = terrain.sample(innerX, innerZ).height();

        // Uphill bank: let the root climb gently onto the higher grass step (up to +2 blocks) so it clasps the bank.
        if (drop < 0) {
            if (-drop > 2 || chunk.isOutsideBuildHeight(groundTop)) return;
            pos.set(bx, groundTop, bz);
            BlockState prev = chunk.getBlockState(pos);
            if (isReplaceableSurface(prev) || prev.is(BlockTags.LEAVES)) {
                BlockState part = radial <= 1
                    ? WoodParts.state(wood, 0, TreeShapes.Part.stair(false, toTreeFacing(towardTrunk)))
                    : WoodParts.state(wood, 0, TreeShapes.Part.LOWER_SLAB);
                chunk.setBlockState(pos, waterlog(part, prev));
            }
            return;
        }

        // Downhill slope: NEVER float in air! Wrap down along the slope steps and clasp the ground at groundTop.
        if (drop > 6 && radial >= 2) return;
        int actualTop = Math.min(origY, Math.max(groundTop, innerGround + 1));
        int bridgeMax = Math.min(actualTop, groundTop + 5);

        // Bridge vertical slope face hugging the inner bank step toward the trunk.
        for (int py = groundTop + 1; py <= bridgeMax; py++) {
            if (chunk.isOutsideBuildHeight(py)) continue;
            pos.set(bx, py, bz);
            BlockState prev = chunk.getBlockState(pos);
            if (!isReplaceableSurface(prev) && !prev.is(Blocks.WATER) && !prev.is(BlockTags.LEAVES)) continue;
            BlockState cling = radial <= 1 && py <= trunkY
                ? WoodParts.bark(wood, Direction.Axis.Y)
                : WoodParts.verticalSlab(wood, towardTrunk);
            chunk.setBlockState(pos, waterlog(cling, prev));
        }

        // Foot resting flush on the soil at groundTop (colGround + 1).
        if (!chunk.isOutsideBuildHeight(groundTop)) {
            pos.set(bx, groundTop, bz);
            BlockState prev = chunk.getBlockState(pos);
            if (isReplaceableSurface(prev) || prev.is(Blocks.WATER) || prev.is(BlockTags.LEAVES)) {
                BlockState foot = (innerGround > colGround || bridgeMax > groundTop)
                    ? WoodParts.state(wood, 0, TreeShapes.Part.stair(false, toTreeFacing(towardTrunk)))
                    : WoodParts.state(wood, 0, TreeShapes.Part.LOWER_SLAB);
                chunk.setBlockState(pos, waterlog(foot, prev));
            }
        }
    }

    private static Direction directionToward(int bx, int bz, int tx, int tz) {
        int dx = tx - bx;
        int dz = tz - bz;
        if (Math.abs(dx) >= Math.abs(dz)) {
            return dx >= 0 ? Direction.EAST : Direction.WEST;
        }
        return dz >= 0 ? Direction.SOUTH : Direction.NORTH;
    }

    private static boolean isClearTsingyCanyonFloor(TerrainEngine terrain, int x, int z, TerrainEngine.Column center) {
        if (terrain.tsingyLiftAt(x, z, center) >= 1.1) {
            return false;
        }
        // Keep a 3-block navigable buffer around limestone spire walls so trunks & roots never choke canyon trails.
        for (int[] off : new int[][]{{3, 0}, {-3, 0}, {0, 3}, {0, -3}}) {
            int nx = x + off[0];
            int nz = z + off[1];
            TerrainEngine.Column nc = terrain.sample(nx, nz);
            if (terrain.tsingyLiftAt(nx, nz, nc) >= 2.8) {
                return false;
            }
        }
        return true;
    }

    private static boolean isCutByCaveEntrance(TerrainEngine terrain, TerrainEngine.Column column, int x, int z) {
        var passages = terrain.entrances().aroundChunk(x & ~15, z & ~15);
        if (passages.isEmpty()) return false;
        int surfaceY = column.height();
        var bounds = terrain.bounds();
        for (int i = 0; i < passages.size(); i++) {
            var iv = passages.get(i).sample(x, z, column, bounds);
            if (iv != null && (iv.contains(surfaceY) || iv.contains(surfaceY - 1))) {
                return true;
            }
        }
        return false;
    }

    static boolean isReplaceableSurface(BlockState state) {
        if (state.isAir()) return true;
        if (state.canBeReplaced() && state.getFluidState().isEmpty()) return true;
        if (state.is(Blocks.SNOW)
            || state.is(BlockTags.REPLACEABLE_BY_TREES)
            || state.is(BlockTags.SMALL_FLOWERS)
            || state.is(BlockTags.FLOWERS)
            || state.is(BlockTags.SAPLINGS)
            || state.is(BlockTags.CROPS)
            || state.is(BlockTags.CAVE_VINES)) {
            return true;
        }
        var block = state.getBlock();
        if (block instanceof net.minecraft.world.level.block.VegetationBlock
            || block instanceof net.minecraft.world.level.block.FlowerBedBlock
            || block instanceof GroundClutterBlock
            || block instanceof SandDriftBlock) {
            return true;
        }
        return state.is(Blocks.RED_MUSHROOM)
            || state.is(Blocks.BROWN_MUSHROOM)
            || state.is(Blocks.CRIMSON_FUNGUS)
            || state.is(Blocks.WARPED_FUNGUS)
            || state.is(Blocks.SWEET_BERRY_BUSH)
            || state.is(Blocks.SUGAR_CANE)
            || state.is(Blocks.BAMBOO)
            || state.is(Blocks.BAMBOO_SAPLING)
            || state.is(Blocks.DEAD_BUSH)
            || state.is(Blocks.SHORT_GRASS)
            || state.is(Blocks.TALL_GRASS)
            || state.is(Blocks.FERN)
            || state.is(Blocks.LARGE_FERN)
            || state.is(Blocks.SHORT_DRY_GRASS)
            || state.is(Blocks.TALL_DRY_GRASS)
            || state.is(Blocks.BUSH)
            || state.is(Blocks.FIREFLY_BUSH)
            || state.is(Blocks.WILDFLOWERS)
            || state.is(Blocks.PINK_PETALS)
            || state.is(Blocks.LEAF_LITTER)
            || state.is(Blocks.CACTUS_FLOWER)
            || state.is(Blocks.MOSS_CARPET)
            || state.is(Blocks.PALE_MOSS_CARPET)
            || state.is(Blocks.GLOW_LICHEN)
            || state.is(Blocks.VINE)
            || state.is(Blocks.HANGING_ROOTS)
            || state.is(Blocks.SPORE_BLOSSOM)
            || state.is(Blocks.BIG_DRIPLEAF)
            || state.is(Blocks.SMALL_DRIPLEAF)
            || state.is(Blocks.LILY_PAD);
    }

    private static void placeWorldSlopeRoots(ChunkAccess chunk, TerrainEngine terrain, TreeShapes.Wood wood,
                                             int originX, int originY, int originZ,
                                             int minX, int maxX, int minZ, int maxZ,
                                             List<BoundingBox> structureBoxes) {
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (Direction dir : Direction.Plane.HORIZONTAL) {
            int dx = dir.getStepX();
            int dz = dir.getStepZ();
            int rx = originX + dx;
            int rz = originZ + dz;
            int footX = rx + dx;
            int footZ = rz + dz;
            boolean rootInChunk = rx >= minX && rx <= maxX && rz >= minZ && rz <= maxZ;
            boolean footInChunk = footX >= minX && footX <= maxX && footZ >= minZ && footZ <= maxZ;
            if (!rootInChunk && !footInChunk) continue;
            int ground = terrain.sample(rx, rz).height();
            int drop = (originY - 1) - ground;
            if (drop <= 0) continue;
            int maxDrop = Math.min(drop, 10);
            Direction wallFace = dir.getOpposite();
            if (rootInChunk) {
                for (int dy = 1; dy <= maxDrop; dy++) {
                    int by = originY - dy;
                    if (chunk.isOutsideBuildHeight(by)) break;
                    if (insideStructureVoxel(structureBoxes, rx, by, rz)) break;
                    pos.set(rx, by, rz);
                    BlockState prev = chunk.getBlockState(pos);
                    if (isReplaceableSurface(prev) || prev.is(Blocks.WATER)) {
                        BlockState rootPart = dy == maxDrop
                            ? WoodParts.state(wood, 0, TreeShapes.Part.stair(false, toTreeFacing(wallFace)))
                            : WoodParts.verticalSlab(wood, wallFace);
                        chunk.setBlockState(pos, waterlog(rootPart, prev));
                    }
                }
            }
            int footY = originY - maxDrop;
            if (footInChunk && !chunk.isOutsideBuildHeight(footY)
                && !insideStructureVoxel(structureBoxes, footX, footY, footZ)) {
                if (terrain.sample(footX, footZ).height() == footY - 1) {
                    pos.set(footX, footY, footZ);
                    BlockState prev = chunk.getBlockState(pos);
                    if (isReplaceableSurface(prev) || prev.is(Blocks.WATER)) {
                        chunk.setBlockState(pos, waterlog(WoodParts.state(wood, 0, TreeShapes.Part.LOWER_SLAB), prev));
                    }
                }
            }
        }
    }

    private static Plant forest(TerrainEngine terrain, TerrainEngine.Column column, double density, ForestGrowth growth,
                                long seed, int x, int z, long random) {
        String biome = column.biome().key();

        // Sparse-to-moderate alpine spruces strictly on snowy mountain surfaces (SNOW_BLOCK),
        // favoring flat/moderate snowy mountain ledges & shelves while staying subtle on steep slopes.
        if (column.height() >= TerrainEngine.SEA_LEVEL + 75
            && column.waterLevel() <= column.height()
            && column.slope() <= 1.12
            && ColumnBlocks.isSnowSurface(terrain, seed, column, x, z)) {
            double snowPatch = noise(seed ^ 0x510e7aL, x, z, 64);
            if (snowPatch < 0.12) return null;
            double slope = column.slope();
            double baseRate = slope <= 0.48
                ? 0.22 * (1.0 - slope * 0.45)
                : 0.09 * Math.clamp(1.0 - (slope - 0.48) * 1.15, 0.22, 1.0);
            double prob = plantingProbability(baseRate * (0.55 + 0.80 * snowPatch), density);
            if (unit(TreeShapes.mix(random)) >= prob) return null;
            int variant = index(random >>> 33, TreeShapes.VARIANTS);
            double sizeRoll = unit(TreeShapes.mix(random + 409));
            TreeShapes.Size size = sizeRoll < 0.38 ? TreeShapes.Size.SMALL
                : (sizeRoll < 0.80 ? TreeShapes.Size.MEDIUM_SMALL : TreeShapes.Size.MEDIUM);
            Template template = new Template(SPRUCE, ALPINE, size, biome.hashCode(), variant);
            return new Plant(SPRUCE, 0, template.legacy());
        }

        Profile profile = FORESTS.get(biome);
        if (profile == null) {
            return null;
        }
        TreeShapes.Wood wood = woodlandSpecies(profile, column, random);
        if (column.waterLevel() > column.height() + (wood == MANGROVE ? 1 : 0)) {
            return null;
        }
        double suitability = NaturalTransitions.slopeTreeFactor(column.slope());
        if (suitability <= 0.0) {
            return null;
        }
        double cover = growth.cover(seed, x, z);
        boolean woodland = profile.density() >= WOODLAND_DENSITY;
        boolean sparse = profile.density() < 0.055;
        boolean openPlains = NaturalTransitions.isOpenPlains(column.biome());
        double ecotone = column.ecotone();
        double glade = NaturalTransitions.meadowGlade(seed, x, z, column, growth.gapsOption);
        // Feather woodland margins outward with a sparse belt of young pioneer saplings.
        double pioneerFringe = 0.0;
        if (woodland && cover < growth.edge) {
            double fringeWidth = 0.058 * Math.clamp(growth.edgeWidthOption, 0.25, 2.0);
            if (cover < growth.edge - fringeWidth) {
                return null;
            }
            double t = (cover - (growth.edge - fringeWidth)) / fringeWidth;
            pioneerFringe = t * t * (3.0 - 2.0 * t);
        } else if (sparse && cover < 0.58 - 0.06 * ecotone) {
            return null;
        }
        double edge = NaturalTransitions.edgeBelt(cover, growth.edge, ecotone, glade, woodland, openPlains);
        double headland = NaturalTransitions.headlandExposure(terrain, x, z, column);
        double ecological = NaturalTransitions.treeDensityMultiplier(column, glade, edge, headland, woodland, openPlains);
        if (ecological <= 0.001) {
            return null;
        }
        // Modulate density by meadow clearings, forest edges, wind-exposed headlands, and climate.
        double localDensity = profile.density() * ecological;
        if (pioneerFringe > 0.0) {
            localDensity *= 0.42 * pioneerFringe;
        }
        if (woodland) localDensity *= 1 - 0.12 * ecotone;
        if (sparse) localDensity += 0.022 * ecotone * (1.0 - 0.70 * glade) * (1.0 - 0.70 * headland);
        if (growth.waterWindTraces) {
            if (woodland && glade >= 0.50 && column.slope() <= 0.22) {
                localDensity *= 1.0 - 0.85 * smoother(0.50, 0.70, glade);
            }
            if (column.biome() == BiomeKind.BIRCH_FOREST && glade < 0.35) {
                localDensity *= NaturalTransitions.birchIslandDensityFactor(seed, x, z, column);
            }
        }
        double canopy = sparse ? 0.15 + 1.65 * cover : 0.40 + 4.95 * cover * cover;
        double ageBoost = woodland ? 2.15 * (1.0 - 0.65 * headland) * (1.0 - 0.40 * edge) : 0;
        double odds = unit(TreeShapes.mix(random));
        if (odds >= plantingProbability(localDensity * suitability * (canopy + ageBoost), density)) {
            return null;
        }
        // Reuse the exact same four cover samples for age and crown direction.
        boolean pioneer = pioneerFringe > 0.0;
        double dx = pioneer ? 0 : growth.gradientX(seed, x, z);
        double dz = pioneer ? 0 : growth.gradientZ(seed, x, z);
        double age = pioneer ? 0.06 * pioneerFringe : growth.age(x, z, cover, woodland, dx, dz);
        double forest = localDensity * suitability * (canopy + ageBoost * age * age);
        if (odds >= plantingProbability(forest, density)) {
            return null;
        }
        int variant = index(random >>> 33, TreeShapes.VARIANTS);
        int foliage = wood == POPLAR ? index(random >>> 42, 3) : 0;
        double microclimate = (noise(seed ^ FOREST_SALT, x, z, 41) - 0.5) * 0.1;
        double maturity = age + microclimate + NaturalTransitions.maturityShift(column, edge, headland, woodland);
        if (growth.waterWindTraces) {
            double gladeRim = NaturalTransitions.gladeRim(glade);
            if (woodland && gladeRim >= 0.35) {
                maturity -= 0.14 * gladeRim;
            }
            if (column.biome() == BiomeKind.BIRCH_FOREST) {
                maturity += NaturalTransitions.birchIslandMaturityShift(seed, x, z, column);
            }
        }
        if (pioneerFringe > 0.0) {
            maturity = Math.min(maturity, 0.24);
        }
        maturity = Math.max(0.0, maturity);
        if (maturity >= 0.57 && growth.oldShare > 1) maturity += (growth.oldShare - 1) * 0.12;
        TreeShapes.Size size = forestSize(maturity, growth.oldShare, random);
        Template template = new Template(wood, profile.site(), size, biome.hashCode(), variant);
        // Choose only after planting, age and variant are fixed. A failed fit keeps both
        // the original species and its original silhouette setting, in every chunk.
        Silhouette mixed = growth.woodlandMix && woodland
            ? template.substitute(HabitatMix.choose(seed, x, z, column, wood), column.height() + 1, terrain.bounds().maxY())
            : null;
        TreeShapes.Voxel[] shape;
        if (mixed != null) {
            wood = mixed.template().wood();
            foliage = 0;
            shape = mixed.shape();
        } else {
            shape = template.wild(column.biome(), growth.silhouettes, column.height() + 1, terrain.bounds().maxY());
        }
        if (!growth.edgeCrowns) {
            return new Plant(wood, foliage, shape);
        }
        boolean edgeEligible = Plant.eligible(wood, profile.site(), column, woodland, edge);
        boolean windEligible = growth.waterWindTraces
            && Plant.windEligible(wood, profile.site(), column, woodland, headland);
        if (!edgeEligible && !windEligible) {
            return new Plant(wood, foliage, shape);
        }
        // Only accepted fringe trees need extra cover samples. No neighbor chunk access.
        if (pioneer && edgeEligible) {
            dx = growth.gradientX(seed, x, z);
            dz = growth.gradientZ(seed, x, z);
        }
        if (windEligible) {
            double wx = RegionalClimate.windDirX(seed, x, z);
            double wz = RegionalClimate.windDirZ(seed, x, z);
            return new Plant(wood, foliage, shape, edgeEligible ? edge : 0.0, dx, dz, headland, wx, wz);
        }
        return new Plant(wood, foliage, shape, edge, dx, dz);
    }

    private static TreeShapes.Wood woodlandSpecies(Profile profile, TerrainEngine.Column column, long random) {
        double pick = unit(TreeShapes.mix(random + 117));
        if (column.biome() == BiomeKind.DAPPLED_FOREST) {
            double cold = fade(Math.clamp((-column.temperature() - 0.12) / 0.30, 0, 1));
            double dry = fade(Math.clamp((0.42 - column.humidity()) / 0.55, 0, 1));
            double spruce = 0.07 + 0.49 * cold;
            double birch = 0.12 + 0.21 * (1 - cold) * (1 - dry);
            return pick < spruce ? SPRUCE : pick < spruce + birch ? BIRCH : POPLAR;
        }
        if (column.biome() == BiomeKind.TAIGA) {
            double mild = fade(Math.clamp((column.temperature() + 0.49) / 0.23, 0, 1));
            double moist = fade(Math.clamp((column.humidity() + 0.12) / 0.52, 0, 1));
            return pick < 0.025 + 0.32 * mild * moist ? BIRCH : SPRUCE;
        }
        return profile.choose(random >>> 24);
    }

    private static TreeShapes.Size forestSize(double age, double oldShare, long random) {
        if (age < 0.18) return TreeShapes.Size.SMALL;
        if (age < 0.40) return TreeShapes.Size.MEDIUM_SMALL;
        if (age < 0.65) return TreeShapes.Size.MEDIUM;
        if (age >= 0.88 && oldShare > 0 && unit(TreeShapes.mix(random + 21)) < 0.18 * oldShare) {
            return TreeShapes.Size.LARGE;
        }
        return TreeShapes.Size.MEDIUM_LARGE;
    }

    private static final int[][] WILLOW_BANK_DIRS = {
        {1, 0}, {-1, 0}, {0, 1}, {0, -1}, {1, 1}, {1, -1}, {-1, 1}, {-1, -1}
    };

    private static Plant willow(TerrainEngine terrain, TerrainEngine.Column column, int x, int z,
                                double density, int scale, long random, double shoreReach) {
        String biome = column.biome().key();
        if (shoreReach <= 0 || density <= 0 || column.riverInfluence() <= 0
            || column.waterLevel() > column.height() || column.lake() || column.height() > 600
            || column.slope() > 0.55 || column.temperature() < -0.53 || column.humidity() < -0.52
            || !WILLOW_HABITATS.contains(biome)) {
            return null;
        }
        int maxDist = (int) Math.clamp(Math.round(5.0 * shoreReach), 2, 24);
        int riverDist = distanceToRiverWater(terrain, x, z, column.height(), maxDist);
        if (riverDist < 0) {
            return null;
        }
        double proximity = 1.0 - (double) riverDist / (maxDist + 1);
        double bank = (0.10 + 0.24 * proximity) * (1 - 0.62 * column.slope());
        if (unit(TreeShapes.mix(random)) >= plantingProbability(bank, density)) {
            return null;
        }
        int size = index(random >>> 24, 100);
        TreeShapes.Size age = size < 24 ? TreeShapes.Size.SMALL
            : size < 52 ? TreeShapes.Size.MEDIUM_SMALL
            : size < 78 ? TreeShapes.Size.MEDIUM
            : size < 94 ? TreeShapes.Size.MEDIUM_LARGE : TreeShapes.Size.LARGE;
        WillowTemplate template = new WillowTemplate(age, biome.hashCode(), index(random >>> 33, TreeShapes.VARIANTS), scale);
        return new Plant(OAK, 0, willowShape(template));
    }

    private static TreeShapes.Voxel[] willowShape(WillowTemplate template) {
        int hash = template.hashCode();
        int slot = (hash ^ hash >>> 16) & (WILLOW_CACHE_SIZE - 1);
        CachedWillow cached = WILLOWS.get(slot);
        if (cached != null && cached.template().equals(template)) {
            return cached.shape();
        }
        TreeShapes.Voxel[] shape = template.make();
        WILLOWS.set(slot, new CachedWillow(template, shape));
        return shape;
    }

    /** Returns block distance to actual surface river water on a low bank, or -1 if not on a riverbank. */
    private static int distanceToRiverWater(TerrainEngine terrain, int x, int z, int bankHeight, int maxDist) {
        int step = maxDist <= 8 ? 2 : 3;
        for (int dist = 2; dist <= maxDist; dist += step) {
            for (int[] dir : WILLOW_BANK_DIRS) {
                int dx = dir[0] * dist;
                int dz = dir[1] * dist;
                if (dir[0] != 0 && dir[1] != 0) {
                    dx = (int) Math.round(dir[0] * dist * 0.707107);
                    dz = (int) Math.round(dir[1] * dist * 0.707107);
                }
                TerrainEngine.Column probe = terrain.sample(x + dx, z + dz);
                if (probe.river() && !probe.lake() && probe.waterLevel() > probe.height()
                    && bankHeight <= probe.waterLevel() + 4 && bankHeight >= probe.waterLevel()) {
                    return dist;
                }
            }
        }
        return -1;
    }

    private static double plantingProbability(double base, double density) {
        return -Math.expm1(-base * density);
    }

    static TreeShapes.Site site(String biome) {
        Profile profile = FORESTS.get(biome);
        return profile == null ? TEMPERATE : profile.site();
    }

    static BlockState state(TreeShapes.Wood wood, int rotation, int foliage, TreeShapes.Voxel voxel, BlockState previous) {
        if (voxel.material() == TreeShapes.Material.LEAVES) {
            return LEAVES[wood.ordinal() * 3 + foliage][voxel.distance()];
        }
        if (voxel.material() == TreeShapes.Material.ROOT) {
            return previous.is(Blocks.WATER) ? waterlog(ROOT, previous) : WoodParts.bark(wood, Direction.Axis.Y);
        }
        int quarterTurn = rotation & 1;
        Direction.Axis axis = switch (voxel.material()) {
            case LOG_X, BARK_X -> quarterTurn == 0 ? Direction.Axis.X : Direction.Axis.Z;
            case LOG_Z, BARK_Z -> quarterTurn == 0 ? Direction.Axis.Z : Direction.Axis.X;
            default -> Direction.Axis.Y;
        };
        TreeShapes.Girth girth = voxel.girthEnum();
        if (girth != TreeShapes.Girth.W10) {
            SizedWoodParts.Width width = switch (girth) {
                case W05 -> SizedWoodParts.Width.THIN;
                case W075 -> SizedWoodParts.Width.SMALL;
                case W125 -> SizedWoodParts.Width.LARGE;
                case W15 -> SizedWoodParts.Width.WIDE;
                default -> throw new IllegalStateException(girth.name());
            };
            BlockState log = SizedWoodParts.barkLog(wood, width, axis);
            return BranchLog.withConnections(log, voxel.connections() & 0x3F, rotation);
        }
        if (voxel.part() != TreeShapes.Part.FULL) {
            return waterlog(WoodParts.state(wood, rotation, voxel.part()), previous);
        }
        int species = wood.ordinal();
        return switch (voxel.material()) {
            case BARK_X, BARK_Y, BARK_Z -> WoodParts.bark(wood, axis);
            case LOG_X -> LOGS[species][quarterTurn * 2];
            case LOG_Y -> LOGS[species][1];
            case LOG_Z -> LOGS[species][2 - quarterTurn * 2];
            default -> throw new IllegalStateException(voxel.material().name());
        };
    }

    public static void placeStudioTree(WorldGenLevel level, ChunkAccess chunk, BlockPos origin,
                                       String speciesId, int ageIndex, int row) {
        TreeShapes.Size[] sizes = TreeShapes.Size.values();
        TreeShapes.Size age = sizes[Math.clamp(ageIndex, 0, sizes.length - 1)];
        int variant = Math.floorMod(row * 7 + ageIndex * 3, TreeShapes.VARIANTS);
        TreeShapes.Wood wood;
        TreeShapes.Voxel[] shape;
        int foliage = 0;
        if ("willow".equals(speciesId)) {
            wood = OAK;
            shape = TreeShapes.willow(age, "swamp".hashCode(), variant, 16);
        } else {
            wood = studioWood(speciesId);
            if (wood == null) return;
            TreeShapes.Site site = switch (wood) {
                case DARK_OAK, PALE_OAK -> ANCIENT;
                case SPRUCE -> age == TreeShapes.Size.LARGE ? ANCIENT : TEMPERATE;
                case JUNGLE -> TROPICAL;
                case ACACIA -> OPEN;
                case MANGROVE -> FLOODPLAIN;
                case CHERRY -> ALPINE;
                default -> TEMPERATE;
            };
            boolean mega = (wood == JUNGLE || wood == DARK_OAK || wood == PALE_OAK) && age == TreeShapes.Size.LARGE;
            shape = TreeShapes.create(wood, site, age, speciesId.hashCode(), variant, mega);
            if (wood == POPLAR) foliage = Math.floorMod(row, 3);
        }

        int minX = chunk != null ? chunk.getPos().getMinBlockX() : Integer.MIN_VALUE;
        int maxX = chunk != null ? minX + 15 : Integer.MAX_VALUE;
        int minZ = chunk != null ? chunk.getPos().getMinBlockZ() : Integer.MIN_VALUE;
        int maxZ = chunk != null ? minZ + 15 : Integer.MAX_VALUE;
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        long floweringSeed = TreeShapes.mix(speciesId.hashCode() ^ row * 0x9E3779B97F4A7C15L ^ ageIndex * 0xBF58476D1CE4E5B9L);
        for (TreeShapes.Voxel voxel : shape) {
            int bx = origin.getX() + voxel.x();
            int by = origin.getY() + voxel.y();
            int bz = origin.getZ() + voxel.z();
            if (bx < minX || bx > maxX || bz < minZ || bz > maxZ || level.isOutsideBuildHeight(by)) continue;
            pos.set(bx, by, bz);
            BlockState previous = chunk != null ? chunk.getBlockState(pos) : level.getBlockState(pos);
            int leafColor = foliage;
            if (wood == AZALEA && voxel.material() == TreeShapes.Material.LEAVES) {
                long bits = TreeShapes.mix(floweringSeed ^ bx * 0x4F9939F508L ^ bz * 0x1EF1565BD5L ^ by * 0xB5297A4DL);
                leafColor = (bits & 7) < 3 ? 1 : 0;
            }
            BlockState next = state(wood, 0, leafColor, voxel, previous);
            if (chunk != null) {
                chunk.setBlockState(pos, next);
            } else {
                level.setBlock(pos, next, 2 | 16);
            }
        }
        if (chunk == null && wood != MANGROVE) {
            drapeRootsOnLevel(level, wood, origin);
        }
    }

    /**
     * Places a single cached StrataFront custom tree safely into either a ChunkAccess slice (chunk != null)
     * or a ServerLevel/WorldGenLevel (chunk == null), without overwriting solid structure blocks like tents.
     */
    public static void placeCustomTree(WorldGenLevel level, ChunkAccess chunk, BlockPos origin,
                                       String speciesId, String biomeKey, int ageIndex, int variant, int rotation) {
        TreeShapes.Wood wood = studioWood(speciesId);
        if (wood == null) return;
        TreeShapes.Size[] sizes = TreeShapes.Size.values();
        TreeShapes.Size age = sizes[Math.clamp(ageIndex, 0, sizes.length - 1)];
        TreeShapes.Site site = site(biomeKey);
        int clampedVariant = Math.floorMod(variant, TreeShapes.VARIANTS);
        int rot = rotation & 3;
        Template template = new Template(wood, site, age, biomeKey.hashCode(), clampedVariant);
        TreeShapes.Voxel[] shape = template.legacy();

        int minX = chunk != null ? chunk.getPos().getMinBlockX() : Integer.MIN_VALUE;
        int maxX = chunk != null ? minX + 15 : Integer.MAX_VALUE;
        int minZ = chunk != null ? chunk.getPos().getMinBlockZ() : Integer.MIN_VALUE;
        int maxZ = chunk != null ? minZ + 15 : Integer.MAX_VALUE;
        int minY = chunk != null ? chunk.getMinY() + 1 : level.getMinY() + 1;
        int maxY = chunk != null ? chunk.getMaxY() - 2 : level.getMaxY() - 2;
        int foliage = wood == POPLAR ? Math.floorMod(clampedVariant, 3) : 0;
        long floweringSeed = TreeShapes.mix(speciesId.hashCode() ^ clampedVariant * 0x9E3779B97F4A7C15L);
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();

        for (TreeShapes.Voxel voxel : shape) {
            int bx = origin.getX() + rotateX(voxel.x(), voxel.z(), rot);
            int by = origin.getY() + voxel.y();
            int bz = origin.getZ() + rotateZ(voxel.x(), voxel.z(), rot);
            if (bx < minX || bx > maxX || bz < minZ || bz > maxZ || by < minY || by > maxY) continue;
            pos.set(bx, by, bz);
            if (chunk == null && !level.ensureCanWrite(pos)) continue;
            BlockState previous = chunk != null ? chunk.getBlockState(pos) : level.getBlockState(pos);
            if (!previous.isAir() && !previous.is(BlockTags.LEAVES) && !previous.is(BlockTags.REPLACEABLE)
                && !previous.is(Blocks.SNOW) && !(wood == MANGROVE && previous.is(Blocks.WATER))) {
                continue;
            }
            int leafColor = foliage;
            if (wood == AZALEA && voxel.material() == TreeShapes.Material.LEAVES) {
                long bits = TreeShapes.mix(floweringSeed ^ bx * 0x4F9939F508L ^ bz * 0x1EF1565BD5L ^ by * 0xB5297A4DL);
                leafColor = (bits & 7) < 3 ? 1 : 0;
            }
            BlockState next = state(wood, rot, leafColor, voxel, previous);
            if (chunk != null) {
                chunk.setBlockState(pos, next);
            } else {
                level.setBlock(pos, next, 2 | 16);
            }
        }
        if (chunk == null && wood != MANGROVE) {
            drapeRootsOnLevel(level, wood, origin);
        }
    }

    public static void drapeRootsOnLevel(WorldGenLevel level, TreeShapes.Wood wood, BlockPos origin) {
        int flags = 2 | 16;
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        // Ground any overhanging base trunk columns straight down to solid rock.
        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                pos.set(origin.getX() + dx, origin.getY(), origin.getZ() + dz);
                BlockState atBase = level.getBlockState(pos);
                if (!atBase.is(BlockTags.LOGS) && !SizedWoodParts.isSizedLog(atBase)) continue;
                for (int dy = 1; dy <= 10; dy++) {
                    pos.set(origin.getX() + dx, origin.getY() - dy, origin.getZ() + dz);
                    BlockState below = level.getBlockState(pos);
                    if (!below.isAir() && !below.is(Blocks.WATER) && !below.is(BlockTags.LEAVES)) break;
                    level.setBlock(pos, WoodParts.bark(wood, Direction.Axis.Y), flags);
                }
            }
        }
        // Drape roots outward across slopes and straight down cliff walls with VerticalBarkSlab.
        for (Direction dir : Direction.Plane.HORIZONTAL) {
            int dx = dir.getStepX();
            int dz = dir.getStepZ();
            int curX = origin.getX() + dx;
            int curZ = origin.getZ() + dz;
            int curY = origin.getY();
            // Skip past 2x2/3x3 trunk cells to start right outside the trunk face.
            while (isTrunkOrRoot(level.getBlockState(pos.set(curX, curY, curZ)))) {
                curX += dx;
                curZ += dz;
            }
            Direction wallFace = dir.getOpposite();
            for (int step = 0; step < 3; step++) {
                int groundY = findSolidGround(level, curX, curY + 1, curZ, 12);
                if (groundY == Integer.MIN_VALUE) break;
                int drop = (curY - 1) - groundY;
                if (drop <= 0) {
                    if (drop == 0) {
                        pos.set(curX, curY, curZ);
                        BlockState prev = level.getBlockState(pos);
                        if (prev.isAir() || prev.is(Blocks.WATER)) {
                            level.setBlock(pos, waterlog(WoodParts.state(wood, 0, TreeShapes.Part.LOWER_SLAB), prev), flags);
                        }
                    }
                    curX += dx;
                    curZ += dz;
                    continue;
                }
                // Cliff or step down: cling to the vertical wall, bending with bark stairs at the foot.
                int maxDrop = Math.min(drop, 10);
                int actualDrop = 0;
                for (int dy = 1; dy <= maxDrop; dy++) {
                    int by = curY - dy;
                    BlockState wallBehind = level.getBlockState(pos.set(curX - dx, by, curZ - dz));
                    if (wallBehind.isAir() || wallBehind.is(Blocks.WATER)) break;
                    actualDrop = dy;
                }
                for (int dy = 1; dy <= actualDrop; dy++) {
                    int by = curY - dy;
                    pos.set(curX, by, curZ);
                    BlockState prev = level.getBlockState(pos);
                    if (prev.isAir() || prev.is(Blocks.WATER)) {
                        boolean atFoot = dy == actualDrop && actualDrop == drop;
                        BlockState rootPart = atFoot
                            ? WoodParts.state(wood, 0, TreeShapes.Part.stair(false, toTreeFacing(wallFace)))
                            : WoodParts.verticalSlab(wood, wallFace);
                        level.setBlock(pos, waterlog(rootPart, prev), flags);
                    }
                }
                curY = curY - actualDrop;
                curX += dx;
                curZ += dz;
            }
        }
    }

    private static TreeShapes.Facing toTreeFacing(Direction dir) {
        return switch (dir) {
            case EAST -> TreeShapes.Facing.EAST;
            case SOUTH -> TreeShapes.Facing.SOUTH;
            case WEST -> TreeShapes.Facing.WEST;
            default -> TreeShapes.Facing.NORTH;
        };
    }

    private static boolean isTrunkOrRoot(BlockState state) {
        return state.is(BlockTags.LOGS) || SizedWoodParts.isSizedLog(state);
    }

    private static int findSolidGround(WorldGenLevel level, int x, int startY, int z, int maxDepth) {
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (int dy = 0; dy <= maxDepth; dy++) {
            int y = startY - dy;
            if (level.isOutsideBuildHeight(y)) return Integer.MIN_VALUE;
            BlockState state = level.getBlockState(pos.set(x, y, z));
            if (!state.isAir() && !state.is(Blocks.WATER) && !state.is(BlockTags.LEAVES)
                && !(state.getBlock() instanceof VerticalBarkSlab)) {
                return y;
            }
        }
        return Integer.MIN_VALUE;
    }

    private static TreeShapes.Wood studioWood(String id) {
        return switch (id) {
            case "oak" -> OAK;
            case "birch" -> BIRCH;
            case "spruce" -> SPRUCE;
            case "jungle" -> JUNGLE;
            case "acacia" -> ACACIA;
            case "dark_oak" -> DARK_OAK;
            case "mangrove" -> MANGROVE;
            case "cherry" -> CHERRY;
            case "pale_oak" -> PALE_OAK;
            case "poplar" -> POPLAR;
            case "azalea" -> AZALEA;
            default -> null;
        };
    }

    private static BlockState waterlog(BlockState part, BlockState previous) {
        return previous.is(Blocks.WATER) && previous.getFluidState().isSource()
            ? part.setValue(BlockStateProperties.WATERLOGGED, true) : part;
    }

    private static void states(TreeShapes.Wood wood, BlockState log, BlockState leaves) {
        LOGS[wood.ordinal()][0] = log.setValue(BlockStateProperties.AXIS, Direction.Axis.X);
        LOGS[wood.ordinal()][1] = log.setValue(BlockStateProperties.AXIS, Direction.Axis.Y);
        LOGS[wood.ordinal()][2] = log.setValue(BlockStateProperties.AXIS, Direction.Axis.Z);
        leafStates(wood, 0, leaves);
    }

    private static void leafStates(TreeShapes.Wood wood, int foliage, BlockState leaves) {
        for (int distance = 1; distance <= 6; distance++) {
            LEAVES[wood.ordinal() * 3 + foliage][distance] = leaves.setValue(BlockStateProperties.DISTANCE, distance);
        }
        LEAVES[wood.ordinal() * 3 + foliage][7] = leaves.setValue(BlockStateProperties.DISTANCE, 6)
            .setValue(BlockStateProperties.PERSISTENT, true);
    }

    static int rotateX(int x, int z, int rotation) {
        return switch (rotation) { case 1 -> -z; case 2 -> -x; case 3 -> z; default -> x; };
    }

    static int rotateZ(int x, int z, int rotation) {
        return switch (rotation) { case 1 -> x; case 2 -> -z; case 3 -> -x; default -> z; };
    }

    private static int index(long value, int bound) {
        return (int) Long.remainderUnsigned(value, bound);
    }

    private static double vegetationCover(long seed, int x, int z, int patchScale, double gaps) {
        return NaturalTransitions.vegetationCover(seed, x, z, patchScale, gaps);
    }

    private static double noise(long seed, int x, int z, int scale) {
        int gridX = Math.floorDiv(x, scale);
        int gridZ = Math.floorDiv(z, scale);
        double u = fade(Math.floorMod(x, scale) / (double) scale);
        double v = fade(Math.floorMod(z, scale) / (double) scale);
        double near = mix(unit(coordinateHash(seed, gridX, gridZ)), unit(coordinateHash(seed, gridX + 1, gridZ)), u);
        double far = mix(unit(coordinateHash(seed, gridX, gridZ + 1)), unit(coordinateHash(seed, gridX + 1, gridZ + 1)), u);
        return mix(near, far, v);
    }

    private static double smoother(double edge0, double edge1, double value) {
        double t = Math.clamp((value - edge0) / (edge1 - edge0), 0.0, 1.0);
        return t * t * (3.0 - 2.0 * t);
    }

    private static double fade(double value) {
        return value * value * (3.0 - 2.0 * value);
    }

    private static double mix(double a, double b, double value) {
        return a + (b - a) * value;
    }

    private static double unit(long bits) {
        return (bits >>> 11) * 0x1.0p-53;
    }

    private static long coordinateHash(long seed, int x, int z) {
        return TreeShapes.mix(seed ^ x * 0x4F9939F508L ^ z * 0x1EF1565BD5L ^ FOREST_SALT);
    }
}
