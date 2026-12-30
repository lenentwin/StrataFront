package dev.stratafront.trees;

import dev.stratafront.clutter.GroundClutterBlock;
import dev.stratafront.clutter.SandDriftBlock;
import dev.stratafront.terrain.BiomeKind;
import dev.stratafront.terrain.Microgeomorphology;
import dev.stratafront.terrain.MountainWaterfalls;
import dev.stratafront.terrain.RegionalClimate;
import dev.stratafront.terrain.TerrainEngine;
import dev.stratafront.terrain.TerrainNoise;
import dev.stratafront.terrain.TerrainSettings;
import dev.stratafront.terrain.WorldBounds;
import dev.stratafront.terrain.WorldOption;
import dev.stratafront.terrain.CaveEntrances.Passage;
import dev.stratafront.terrain.TectonicCaveGenerator.Interval;
import dev.stratafront.trees.SizedWoodParts.Width;
import dev.stratafront.trees.TreeShapes.Facing;
import dev.stratafront.trees.TreeShapes.Girth;
import dev.stratafront.trees.TreeShapes.Material;
import dev.stratafront.trees.TreeShapes.Part;
import dev.stratafront.trees.TreeShapes.Site;
import dev.stratafront.trees.TreeShapes.Size;
import dev.stratafront.trees.TreeShapes.Voxel;
import dev.stratafront.trees.TreeShapes.Wood;
import dev.stratafront.world.ColumnBlocks;
import dev.stratafront.world.StructurePlacementRules;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReferenceArray;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.BlockPos.MutableBlockPos;
import net.minecraft.core.Direction.Axis;
import net.minecraft.core.Direction.Plane;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.FlowerBedBlock;
import net.minecraft.world.level.block.VegetationBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.structure.BoundingBox;

public final class ForestDecorator {
    private static final int FOREST_GRID = 7;
    private static final int WILLOW_GRID = 14;
    private static final int SHAPE_CACHE_SIZE = 2048;
    private static final int SHAPE_CACHE_MASK = SHAPE_CACHE_SIZE - 1;
    private static final int WILLOW_CACHE_SIZE = 512;
    static final long FOREST_SALT = 5874168249939762173L;
    private static final long WILLOW_SALT = -185490688800412163L;
    private static final double FOREST_EDGE = 0.28;
    private static final double WOODLAND_DENSITY = 0.3;
    private static final int HABITAT_CELL = 16;
    private static final int[] HABITAT_RADII = new int[]{9, 22, 43, 74, 120, 185, 265};
    private static final AtomicReferenceArray<java.lang.ref.SoftReference<ForestDecorator.CachedWillow>> WILLOWS = new AtomicReferenceArray<>(512);

    /** Releases cached tree voxel templates (e.g. on server stop) so large shapes never stay pinned across worlds. */
    public static void clearCaches() {
        for (int i = 0; i < WILLOWS.length(); i++) {
            WILLOWS.set(i, null);
        }
        for (int i = 0; i < ForestDecorator.Silhouette.CACHE.length(); i++) {
            ForestDecorator.Silhouette.CACHE.set(i, null);
        }
        for (int i = 0; i < ForestDecorator.Template.SHAPES.length(); i++) {
            ForestDecorator.Template.SHAPES.set(i, null);
        }
        for (int i = 0; i < ForestDecorator.Template.JungleCache.TREES.length(); i++) {
            ForestDecorator.Template.JungleCache.TREES.set(i, null);
        }
    }
    private static final BlockState[][] LOGS = new BlockState[Wood.values().length][3];
    private static final BlockState[][] LEAVES = new BlockState[Wood.values().length * 3][8];
    private static final BlockState ROOT = Blocks.MANGROVE_ROOTS.defaultBlockState();
    private static final Set<String> WILLOW_HABITATS = Set.of(
        "beach",
        "stony_shore",
        "river",
        "plains",
        "meadow",
        "flower_forest",
        "forest",
        "birch_forest",
        "dark_forest",
        "taiga",
        "old_growth_pine_taiga",
        "savanna",
        "wooded_badlands",
        "jungle",
        "bamboo_jungle",
        "swamp",
        "mangrove_swamp",
        "cherry_grove",
        "grove",
        "shield",
        "yosemite_valley",
        "desert_oasis",
        "alpine_valley"
    );
    private static final Map<String, ForestDecorator.Profile> FORESTS = Map.ofEntries(
        Map.entry("plains", new ForestDecorator.Profile(Site.OPEN, 0.045, Wood.OAK, Wood.OAK, Wood.BIRCH)),
        Map.entry("sunflower_plains", new ForestDecorator.Profile(Site.OPEN, 0.036, Wood.OAK, Wood.BIRCH)),
        Map.entry("meadow", new ForestDecorator.Profile(Site.ALPINE, 0.03, Wood.BIRCH, Wood.OAK, Wood.SPRUCE)),
        Map.entry("flower_forest", new ForestDecorator.Profile(Site.TEMPERATE, 0.32, Wood.OAK, Wood.OAK, Wood.BIRCH)),
        Map.entry("forest", new ForestDecorator.Profile(Site.TEMPERATE, 0.61, Wood.OAK, Wood.OAK, Wood.OAK, Wood.BIRCH)),
        Map.entry("birch_forest", new ForestDecorator.Profile(Site.TEMPERATE, 0.69, Wood.BIRCH)),
        Map.entry("old_growth_birch_forest", new ForestDecorator.Profile(Site.ANCIENT, 0.58, Wood.BIRCH)),
        Map.entry("dark_forest", new ForestDecorator.Profile(Site.ANCIENT, 0.54, Wood.DARK_OAK, Wood.DARK_OAK, Wood.OAK, Wood.BIRCH)),
        Map.entry("pale_garden", new ForestDecorator.Profile(Site.ANCIENT, 0.5, Wood.PALE_OAK)),
        Map.entry("dappled_forest", new ForestDecorator.Profile(Site.TEMPERATE, 0.65, Wood.POPLAR, Wood.POPLAR, Wood.POPLAR, Wood.POPLAR, Wood.SPRUCE)),
        Map.entry("taiga", new ForestDecorator.Profile(Site.TEMPERATE, 0.61, Wood.SPRUCE, Wood.SPRUCE, Wood.SPRUCE, Wood.BIRCH)),
        Map.entry("old_growth_pine_taiga", new ForestDecorator.Profile(Site.ANCIENT, 0.54, Wood.SPRUCE)),
        Map.entry("old_growth_spruce_taiga", new ForestDecorator.Profile(Site.ANCIENT, 0.59, Wood.SPRUCE)),
        Map.entry("snowy_taiga", new ForestDecorator.Profile(Site.ALPINE, 0.51, Wood.SPRUCE)),
        Map.entry("snowy_plains", new ForestDecorator.Profile(Site.ALPINE, 0.025, Wood.SPRUCE)),
        Map.entry("windswept_forest", new ForestDecorator.Profile(Site.ALPINE, 0.38, Wood.SPRUCE, Wood.OAK)),
        Map.entry("savanna", new ForestDecorator.Profile(Site.OPEN, 0.21, Wood.ACACIA, Wood.ACACIA, Wood.ACACIA, Wood.OAK)),
        Map.entry("savanna_plateau", new ForestDecorator.Profile(Site.OPEN, 0.18, Wood.ACACIA, Wood.ACACIA, Wood.OAK)),
        Map.entry("windswept_savanna", new ForestDecorator.Profile(Site.OPEN, 0.13, Wood.ACACIA)),
        Map.entry("wooded_badlands", new ForestDecorator.Profile(Site.OPEN, 0.34, Wood.OAK, Wood.OAK, Wood.ACACIA, Wood.DARK_OAK)),
        Map.entry("jungle", new ForestDecorator.Profile(Site.TROPICAL, 0.78, Wood.JUNGLE, Wood.JUNGLE, Wood.JUNGLE, Wood.OAK)),
        Map.entry("bamboo_jungle", new ForestDecorator.Profile(Site.TROPICAL, 0.49, Wood.JUNGLE, Wood.JUNGLE, Wood.OAK)),
        Map.entry("sparse_jungle", new ForestDecorator.Profile(Site.TROPICAL, 0.35, Wood.JUNGLE, Wood.JUNGLE, Wood.OAK)),
        Map.entry("swamp", new ForestDecorator.Profile(Site.FLOODPLAIN, 0.33, Wood.OAK)),
        Map.entry("mangrove_swamp", new ForestDecorator.Profile(Site.FLOODPLAIN, 0.46, Wood.MANGROVE, Wood.MANGROVE, Wood.MANGROVE, Wood.OAK)),
        Map.entry("cherry_grove", new ForestDecorator.Profile(Site.ALPINE, 0.22, Wood.CHERRY)),
        Map.entry("grove", new ForestDecorator.Profile(Site.ALPINE, 0.39, Wood.SPRUCE)),
        Map.entry("river", new ForestDecorator.Profile(Site.FLOODPLAIN, 0.08, Wood.OAK, Wood.BIRCH)),
        Map.entry("frozen_river", new ForestDecorator.Profile(Site.ALPINE, 0.06, Wood.SPRUCE, Wood.BIRCH)),
        Map.entry("white_cliffs", new ForestDecorator.Profile(Site.TEMPERATE, 0.28, Wood.BIRCH, Wood.BIRCH, Wood.BIRCH, Wood.OAK)),
        Map.entry("sea_cliffs", new ForestDecorator.Profile(Site.ALPINE, 0.07, Wood.SPRUCE, Wood.OAK)),
        Map.entry("shield", new ForestDecorator.Profile(Site.ANCIENT, 0.48, Wood.SPRUCE, Wood.SPRUCE, Wood.BIRCH, Wood.OAK)),
        Map.entry("desert_oasis", new ForestDecorator.Profile(Site.TROPICAL, 0.42, Wood.JUNGLE, Wood.JUNGLE, Wood.AZALEA)),
        Map.entry("bryce_hoodoos", new ForestDecorator.Profile(Site.ALPINE, 0.09, Wood.SPRUCE, Wood.OAK)),
        Map.entry("yosemite_valley", new ForestDecorator.Profile(Site.ANCIENT, 0.46, Wood.SPRUCE, Wood.OAK, Wood.BIRCH)),
        Map.entry("tsingy_spires", new ForestDecorator.Profile(Site.TROPICAL, 0.3, Wood.JUNGLE, Wood.JUNGLE, Wood.OAK)),
        Map.entry("volcanic_caldera", new ForestDecorator.Profile(Site.ALPINE, 0.04, Wood.SPRUCE, Wood.OAK)),
        Map.entry("alpine_valley", new ForestDecorator.Profile(Site.ALPINE, 0.22, Wood.SPRUCE, Wood.SPRUCE, Wood.BIRCH)),
        Map.entry("yellowstone_basin", new ForestDecorator.Profile(Site.ALPINE, 0.22, Wood.SPRUCE, Wood.SPRUCE, Wood.BIRCH))
    );
    private static final int[][] WILLOW_BANK_DIRS = new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}, {1, 1}, {1, -1}, {-1, 1}, {-1, -1}};

    private ForestDecorator() {
    }

    static boolean isWoodlandBiome(String biomeKey) {
        ForestDecorator.Profile profile = FORESTS.get(biomeKey);
        return profile != null && profile.density() >= 0.3;
    }

    @FunctionalInterface
    public interface LodTreeSink {
        /**
         * Receives a lightweight LOD tree proxy positioned on the exact same deterministic grid as real trees.
         * {@code crownShape}: 0=ROUND, 1=COLUMN, 2=CONIFER, 3=EMERGENT, 4=UMBRELLA, 5=MANGROVE, 6=BLOSSOM, 7=WILLOW.
         */
        void accept(
            int x,
            int z,
            int groundY,
            BlockState log,
            BlockState leaves,
            int crownShape,
            int totalHeight,
            int crownRadius,
            int crownBottomOffset
        );
    }

    @FunctionalInterface
    public interface LodCanopySink {
        void accept(BlockState log, BlockState leaves, int crownBottomOffset, int totalHeight);
    }

    @FunctionalInterface
    public interface LodTreeSinkV2 {
        /**
         * Extended LOD tree proxy sink carrying species, size, and deterministic variant metadata.
         * {@code crownShape}: 0=ROUND, 1=COLUMN, 2=CONIFER, 3=EMERGENT, 4=UMBRELLA, 5=MANGROVE, 6=BLOSSOM, 7=WILLOW.
         */
        void accept(
            int x,
            int z,
            int groundY,
            BlockState log,
            BlockState leaves,
            int woodOrdinal,
            int crownShape,
            int sizeOrdinal,
            long variantHash,
            int totalHeight,
            int crownRadius,
            int crownBottomOffset
        );
    }

    @FunctionalInterface
    public interface LodCanopySinkV2 {
        void accept(
            BlockState log,
            BlockState leaves,
            int woodOrdinal,
            int crownShape,
            long variantHash,
            int crownBottomOffset,
            int totalHeight
        );
    }

    /**
     * Read-only, chunk-free, deterministic tree proxy sampler for Distant Horizons {@code SURFACE_ONLY}
     * and {@code SURFACE_THEN_CHUNKS} LOD generation. Reuses {@link ForestDecorator}'s exact placement
     * grid, species palettes, and {@link RegionalTrees} rules without constructing 3D {@code Voxel[]} arrays.
     */
    public static final class LodForestSampler {
        private final TerrainEngine terrain;
        private final long seed;
        private final double forestDensity;
        private final double willowDensity;
        private final double willowShoreReach;
        private final int willowScale;
        private final boolean regionalEnabled;
        private final boolean v4;
        private final ForestDecorator.ForestGrowth growth;

        private LodForestSampler(TerrainEngine terrain) {
            this.terrain = terrain;
            this.seed = terrain.seed();
            TerrainSettings.Landscape landscape = terrain.settings().landscape();
            this.forestDensity = Math.max(0.0, landscape.forestDensity());
            this.willowDensity = Math.max(0.0, landscape.willowDensity());
            this.willowShoreReach = terrain.settings().option(WorldOption.WILLOW_SHORE_REACH);
            this.willowScale = TreeShapes.willowScale(landscape.willowSize());
            this.regionalEnabled = terrain.settings().regionalIdentityEnabled();
            this.v4 = terrain.settings().isV4OrLater();
            this.growth = this.forestDensity > 0.0 ? new ForestDecorator.ForestGrowth(terrain) : null;
        }

        public static LodForestSampler create(TerrainEngine terrain) {
            return new LodForestSampler(terrain);
        }

        public boolean hasTrees() {
            return this.forestDensity > 0.0 || this.willowDensity > 0.0;
        }

        public void sampleTileTrees(int minX, int minZ, int maxX, int maxZ, LodTreeSink sink) {
            sampleTileTrees(minX, minZ, maxX, maxZ,
                (x, z, groundY, log, leaves, woodOrd, crownShape, sizeOrd, variantHash, totalH, crownR, crownBot) ->
                    sink.accept(x, z, groundY, log, leaves, crownShape, totalH, crownR, crownBot));
        }

        public void sampleTileTrees(int minX, int minZ, int maxX, int maxZ, LodTreeSinkV2 sink) {
            if (this.forestDensity > 0.0) {
                int reach = 10;
                int firstX = Math.floorDiv(minX - reach, FOREST_GRID);
                int firstZ = Math.floorDiv(minZ - reach, FOREST_GRID);
                int lastX = Math.floorDiv(maxX + reach, FOREST_GRID);
                int lastZ = Math.floorDiv(maxZ + reach, FOREST_GRID);
                for (int gz = firstZ; gz <= lastZ; gz++) {
                    for (int gx = firstX; gx <= lastX; gx++) {
                        long random = coordinateHash(this.seed, gx, gz);
                        int x = gx * FOREST_GRID + 1 + index(random, FOREST_GRID - 2);
                        int z = gz * FOREST_GRID + 1 + index(random >>> 12, FOREST_GRID - 2);
                        TerrainEngine.Column col = this.terrain.sample(x, z);
                        if (col.waterLevel() > col.height() + 1 || col.coastalDrop() > 0.0 || col.underground().present()) {
                            continue;
                        }
                        emitForestLod(col, x, z, random, sink);
                    }
                }
            }
            if (this.willowDensity > 0.0 && this.willowShoreReach > 0.0) {
                long wSeed = this.seed ^ WILLOW_SALT;
                int reach = 8;
                int firstX = Math.floorDiv(minX - reach, WILLOW_GRID);
                int firstZ = Math.floorDiv(minZ - reach, WILLOW_GRID);
                int lastX = Math.floorDiv(maxX + reach, WILLOW_GRID);
                int lastZ = Math.floorDiv(maxZ + reach, WILLOW_GRID);
                for (int gz = firstZ; gz <= lastZ; gz++) {
                    for (int gx = firstX; gx <= lastX; gx++) {
                        long random = coordinateHash(wSeed, gx, gz);
                        int x = gx * WILLOW_GRID + 1 + index(random, WILLOW_GRID - 2);
                        int z = gz * WILLOW_GRID + 1 + index(random >>> 12, WILLOW_GRID - 2);
                        TerrainEngine.Column col = this.terrain.sample(x, z);
                        if (col.riverInfluence() < 0.35
                            || col.waterLevel() > col.height()
                            || col.lake()
                            || col.height() > 600
                            || col.slope() > 0.45
                            || col.temperature() < -0.53
                            || col.humidity() < -0.52
                            || !WILLOW_HABITATS.contains(col.biome().key())) {
                            continue;
                        }
                        if (this.regionalEnabled && RegionalTrees.policy(this.terrain, this.seed, x, z, col) == RegionalTrees.Policy.OPEN) {
                            continue;
                        }
                        if (this.terrain.wonderSuppressesTrees(x, z, col)
                            || dev.stratafront.world.HighlandTerraceDecorator.blocksTreeAt(this.terrain, this.seed, x, z)
                            || dev.stratafront.world.RiverBridgeDecorator.blocksTreeAt(this.terrain, col, this.seed, x, z)
                            || WindBrokenTreeDecorator.blocksTreeAt(this.terrain, this.seed, x, z)) {
                            continue;
                        }
                        double bank = 0.16 * (1.0 - 0.62 * col.slope());
                        if (unit(TreeShapes.mix(random), this.v4) >= plantingProbability(bank, this.willowDensity)) {
                            continue;
                        }
                        int sr = index(random >>> 24, 100);
                        Size age = sr < 24 ? Size.SMALL : (sr < 52 ? Size.MEDIUM_SMALL : (sr < 78 ? Size.MEDIUM : (sr < 94 ? Size.MEDIUM_LARGE : Size.LARGE)));
                        int h = Math.clamp((int) Math.round(9.0 * age.height * (0.85 + 0.01 * this.willowScale)), 6, 16);
                        int r = Math.clamp((int) Math.round(4.6 * age.spread), 3, 7);
                        sink.accept(
                            x, z, col.height(),
                            LOGS[Wood.OAK.ordinal()][1],
                            LEAVES[Wood.OAK.ordinal() * 3][7],
                            Wood.OAK.ordinal(), 7, age.ordinal(), random,
                            h, r, Math.max(2, (h * 2) / 5)
                        );
                    }
                }
            }
        }

        private void emitForestLod(TerrainEngine.Column col, int x, int z, long random, LodTreeSinkV2 sink) {
            if (this.terrain.wonderSuppressesTrees(x, z, col)
                || dev.stratafront.world.HighlandTerraceDecorator.blocksTreeAt(this.terrain, this.seed, x, z)
                || dev.stratafront.world.RiverBridgeDecorator.blocksTreeAt(this.terrain, col, this.seed, x, z)
                || WindBrokenTreeDecorator.blocksTreeAt(this.terrain, this.seed, x, z)) {
                return;
            }
            RegionalTrees.Policy regional = this.regionalEnabled
                ? RegionalTrees.policy(this.terrain, this.seed, x, z, col)
                : RegionalTrees.Policy.VANILLA;
            if (regional == RegionalTrees.Policy.OPEN) {
                return;
            }
            Wood wood;
            Site site;
            Size size;
            int foliage = 0;
            boolean willow = false;
            boolean snowSpruce = false;

            if (regional != RegionalTrees.Policy.VANILLA) {
                RegionalTrees.LodPick pick = RegionalTrees.chooseLod(regional, this.terrain, col, this.forestDensity, this.seed, x, z, random);
                if (pick == null) {
                    return;
                }
                wood = pick.wood();
                site = pick.site();
                size = pick.size();
                willow = pick.willow();
            } else {
                String biome = col.biome().key();
                if (col.height() >= 138
                    && col.waterLevel() <= col.height()
                    && col.slope() <= 1.12
                    && ColumnBlocks.isSnowSurface(this.terrain, this.seed, col, x, z)) {
                    double snowPatch = noise(this.seed ^ 5312122L, x, z, 64, this.v4);
                    if (snowPatch < 0.12) {
                        return;
                    }
                    double slope = col.slope();
                    double baseRate = slope <= 0.48 ? 0.22 * (1.0 - slope * 0.45) : 0.09 * Math.clamp(1.0 - (slope - 0.48) * 1.15, 0.22, 1.0);
                    if (unit(TreeShapes.mix(random), this.v4) >= plantingProbability(baseRate * (0.55 + 0.8 * snowPatch), this.forestDensity)) {
                        return;
                    }
                    double sizeRoll = unit(TreeShapes.mix(random + 409L), this.v4);
                    wood = Wood.SPRUCE;
                    site = Site.ALPINE;
                    size = sizeRoll < 0.38 ? Size.SMALL : (sizeRoll < 0.8 ? Size.MEDIUM_SMALL : Size.MEDIUM);
                    snowSpruce = true;
                } else {
                    ForestDecorator.Profile profile = FORESTS.get(biome);
                    if (profile == null) {
                        return;
                    }
                    wood = woodlandSpecies(profile, col, random, this.v4);
                    if (col.waterLevel() > col.height() + (wood == Wood.MANGROVE ? 1 : 0)) {
                        return;
                    }
                    double suitability = NaturalTransitions.slopeTreeFactor(col.slope());
                    if (suitability <= 0.0) {
                        return;
                    }
                    double cover = this.growth.cover(this.seed, x, z);
                    boolean woodland = profile.density() >= 0.3;
                    boolean sparse = profile.density() < 0.055;
                    boolean openPlains = NaturalTransitions.isOpenPlains(col.biome());
                    double ecotone = col.ecotone();
                    double glade = NaturalTransitions.meadowGlade(this.seed, x, z, col, this.growth.gapsOption);
                    double pioneerFringe = 0.0;
                    if (woodland && cover < this.growth.edge) {
                        double fringeWidth = 0.058 * Math.clamp(this.growth.edgeWidthOption, 0.25, 2.0);
                        if (cover < this.growth.edge - fringeWidth) {
                            return;
                        }
                        double t = (cover - (this.growth.edge - fringeWidth)) / fringeWidth;
                        pioneerFringe = t * t * (3.0 - 2.0 * t);
                    } else if (sparse && cover < 0.58 - 0.06 * ecotone) {
                        return;
                    }
                    double edge = NaturalTransitions.edgeBelt(cover, this.growth.edge, ecotone, glade, woodland, openPlains);
                    double ecological = NaturalTransitions.treeDensityMultiplier(col, glade, edge, 0.0, woodland, openPlains);
                    if (ecological <= 0.001) {
                        return;
                    }
                    double localDensity = profile.density() * ecological;
                    if (pioneerFringe > 0.0) {
                        localDensity *= 0.42 * pioneerFringe;
                    }
                    if (woodland) {
                        localDensity *= 1.0 - 0.12 * ecotone;
                    }
                    if (sparse) {
                        localDensity += 0.022 * ecotone * (1.0 - 0.7 * glade);
                    }
                    if (this.growth.waterWindTraces) {
                        if (woodland && glade >= 0.5 && col.slope() <= 0.22) {
                            localDensity *= 1.0 - 0.85 * smoother(0.5, 0.7, glade);
                        }
                        if (col.biome() == BiomeKind.BIRCH_FOREST && glade < 0.35) {
                            localDensity *= NaturalTransitions.birchIslandDensityFactor(this.seed, x, z, col);
                        }
                    }
                    double canopy = sparse ? 0.15 + 1.65 * cover : 0.4 + 4.95 * cover * cover;
                    double ageBoost = woodland ? 2.15 * (1.0 - 0.4 * edge) : 0.0;
                    double odds = unit(TreeShapes.mix(random), this.v4);
                    if (odds >= plantingProbability(localDensity * suitability * (canopy + ageBoost), this.forestDensity)) {
                        return;
                    }
                    boolean pioneer = pioneerFringe > 0.0;
                    double approxDepth = pioneer ? 0.0 : Math.max(0.0, cover - this.growth.edge) * 140.0;
                    double age = pioneer ? 0.06 * pioneerFringe : Math.pow(Math.min(1.0, approxDepth / this.growth.width), this.growth.agePower);
                    if (odds >= plantingProbability(localDensity * suitability * (canopy + ageBoost * age * age), this.forestDensity)) {
                        return;
                    }
                    foliage = wood == Wood.POPLAR ? index(random >>> 42, 3) : 0;
                    double maturity = Math.max(0.0, age + NaturalTransitions.maturityShift(col, edge, 0.0, woodland));
                    if (pioneerFringe > 0.0) {
                        maturity = Math.min(maturity, 0.24);
                    }
                    size = forestSize(maturity, this.growth.oldShare, random, this.v4);
                    site = profile.site();
                    if (this.growth.woodlandMix && woodland) {
                        Wood alt = HabitatMix.choose(this.seed, x, z, col, wood);
                        if (alt == Wood.ALDER || alt == Wood.LARCH) {
                            wood = alt;
                            foliage = 0;
                        }
                    }
                }
            }

            boolean mangrove = wood == Wood.MANGROVE;
            if (!snowSpruce && !ColumnBlocks.isTreePlantableSurface(this.terrain, this.seed, col, x, z, mangrove)) {
                return;
            }
            if (col.biome() == BiomeKind.TSINGY_SPIRES && this.terrain.tsingyLiftAt(x, z, col) >= 1.1) {
                return;
            }
            double jitter = 0.88 + 0.24 * unit(TreeShapes.mix(random + 911L), this.v4);
            int totalHeight = Math.clamp((int) Math.round(wood.height * site.height * size.height * jitter), 5, 34);
            if (this.v4) {
                if (wood == Wood.BIRCH) {
                    int bonus = size.ordinal() >= Size.MEDIUM_LARGE.ordinal() ? 5 : (size.ordinal() >= Size.MEDIUM_SMALL.ordinal() ? 4 : 3);
                    totalHeight = Math.clamp((int) Math.round(totalHeight * 1.28) + bonus, 11, 31);
                } else if (wood == Wood.POPLAR) {
                    totalHeight = Math.clamp((int) Math.round(totalHeight * 1.24) + 2, 11, 29);
                } else if (wood == Wood.DARK_OAK) {
                    totalHeight = Math.clamp((int) Math.round(totalHeight * 0.88) + (size == Size.LARGE ? 1 : 0), 8, 20) + 3;
                } else if (wood == Wood.SPRUCE && size == Size.LARGE && site == Site.ANCIENT) {
                    totalHeight = Math.clamp((int) Math.round(totalHeight * 1.28), 28, 41) + 3;
                } else if (wood == Wood.SPRUCE && size.ordinal() >= Size.MEDIUM_LARGE.ordinal()) {
                    int lodVariant = index(random >>> 33, 30);
                    if (lodVariant % 5 < 2 || (size == Size.LARGE && lodVariant % 2 == 0)) {
                        totalHeight = Math.clamp((int) Math.round(totalHeight * (size == Size.LARGE ? 1.40 : 1.34)), 25, 35);
                    }
                }
            }
            int crownRadius = Math.clamp((int) Math.round(wood.radius * site.radius * size.spread * 0.82), 2, 9);
            int crownShape = willow ? 7 : wood.crown.ordinal();
            int crownBottom = switch (crownShape) {
                case 2 -> (site == Site.ANCIENT && wood == Wood.SPRUCE)
                    ? Math.max(4, (totalHeight * 11) / 24)        // ANCIENT pine/spruce: tall bare trunk
                    : (wood == Wood.LARCH
                        ? Math.max(3, (totalHeight * 3) / 10)     // LARCH: slightly lifted shelves
                        : Math.max(2, totalHeight / 4));          // regular CONIFER
                case 4 -> Math.max(3, (totalHeight * 2) / 3);     // UMBRELLA (acacia)
                case 3 -> Math.max(4, (totalHeight * 3) / 5);     // EMERGENT (jungle)
                case 1 -> wood == Wood.BIRCH
                    ? Math.max(3, totalHeight / 2)                // BIRCH: tall clean white trunk (~0.50H)
                    : Math.max(2, (totalHeight * 7) / 20);        // POPLAR: narrow candle spire (~0.35H)
                case 7 -> Math.max(2, (totalHeight * 2) / 5);     // WILLOW
                default -> switch (wood) {
                    case CHERRY -> Math.max(3, (totalHeight * 13) / 25);   // ~0.52H cloud disks
                    case PALE_OAK -> Math.max(3, (totalHeight * 9) / 20);  // ~0.45H tall narrow pillows
                    case DARK_OAK -> Math.max(2, (totalHeight * 9) / 25);  // ~0.36H heavy mushroom base
                    case MANGROVE -> Math.max(2, (totalHeight * 7) / 20);  // ~0.35H low umbrella + roots
                    default -> Math.max(2, (totalHeight * 5) / 12);        // OAK / AZALEA / ALDER (~0.42H)
                };
            };
            crownBottom = Math.max(2, Math.min(totalHeight - 2, crownBottom));
            sink.accept(
                x, z, col.height(),
                LOGS[wood.ordinal()][1],
                LEAVES[wood.ordinal() * 3 + foliage][7],
                wood.ordinal(), crownShape, size.ordinal(), random,
                totalHeight, crownRadius, crownBottom
            );
        }

        /**
         * Fast O(1) canopy proxy for coarse LOD detail levels ({@code stepBlocks >= 4}) so distant mountain
         * ranges and plains retain accurate forest coverage and species color without scanning the 7x7 grid.
         */
        public boolean sampleCoarseCanopy(int x, int z, int stepBlocks, BiomeKind biome, int topSolidY, boolean hasLiquid, double slope, LodCanopySink sink) {
            return sampleCoarseCanopy(x, z, stepBlocks, biome, topSolidY, hasLiquid, slope,
                (log, leaves, woodOrd, crownShape, variantHash, crownBot, totalH) ->
                    sink.accept(log, leaves, crownBot, totalH));
        }

        public boolean sampleCoarseCanopy(int x, int z, int stepBlocks, BiomeKind biome, int topSolidY, boolean hasLiquid, double slope, LodCanopySinkV2 sink) {
            return sampleCoarseCanopy(x, z, stepBlocks, biome, topSolidY, hasLiquid, slope, null, sink);
        }

        public boolean sampleCoarseCanopy(
            int x, int z, int stepBlocks, BiomeKind biome, int topSolidY, boolean hasLiquid, double slope, TerrainEngine.Column preSampledCol, LodCanopySinkV2 sink
        ) {
            if (this.growth == null || hasLiquid || slope > 1.0) {
                return false;
            }
            if (this.terrain.wonderSuppressesTrees(x, z, preSampledCol)) {
                return false;
            }
            String key = biome.key();
            ForestDecorator.Profile profile = FORESTS.get(key);
            boolean alpineHigh = topSolidY >= 138
                && (biome == BiomeKind.JAGGED_PEAKS || biome == BiomeKind.FROZEN_PEAKS || biome == BiomeKind.GROVE || key.contains("snow"));
            if (profile == null || slope > 0.72) {
                if (alpineHigh) {
                    double snowPatch = noise(this.seed ^ 5312122L, x, z, 64, this.v4);
                    if (snowPatch > 0.32) {
                        long h = coordinateHash(this.seed ^ 0x51L, Math.floorDiv(x, stepBlocks), Math.floorDiv(z, stepBlocks));
                        if (unit(h, this.v4) < 0.24 * this.forestDensity) {
                            int th = 6 + index(h >>> 17, 6);
                            int bot = stepBlocks >= 8 ? 0 : 2;
                            sink.accept(
                                LOGS[Wood.SPRUCE.ordinal()][1],
                                LEAVES[Wood.SPRUCE.ordinal() * 3][7],
                                Wood.SPRUCE.ordinal(), Wood.SPRUCE.crown.ordinal(), h, bot, th
                            );
                            return true;
                        }
                    }
                }
                return false;
            }
            double base = profile.density();
            boolean woodland = base >= 0.3;
            double cover = this.growth.cover(this.seed, x, z);
            if (woodland && cover < this.growth.edge - 0.03) {
                return false;
            }
            if (!woodland && base < 0.055 && cover < 0.56) {
                return false;
            }
            TerrainEngine.Column col = preSampledCol != null ? preSampledCol : this.terrain.sample(x, z);
            Wood wood;
            if (this.regionalEnabled) {
                RegionalTrees.Policy p = RegionalTrees.policy(this.terrain, this.seed, x, z, col);
                if (p == RegionalTrees.Policy.OPEN) {
                    return false;
                }
                if (p != RegionalTrees.Policy.VANILLA) {
                    base = RegionalTrees.lodCoarseDensity(p, this.terrain, this.seed, x, z);
                    if (base <= 0.01) {
                        return false;
                    }
                    wood = switch (p) {
                        case DWARF_SPRUCE -> Wood.SPRUCE;
                        case RARE_ACACIA, GROUP_ACACIA -> Wood.ACACIA;
                        case COPSE -> ((coordinateHash(this.seed, x, z) & 3L) == 0L) ? Wood.BIRCH : Wood.OAK;
                        default -> Wood.OAK;
                    };
                } else {
                    wood = woodlandSpecies(profile, col, coordinateHash(this.seed, Math.floorDiv(x, stepBlocks), Math.floorDiv(z, stepBlocks)), this.v4);
                }
            } else {
                wood = woodlandSpecies(profile, col, coordinateHash(this.seed, Math.floorDiv(x, stepBlocks), Math.floorDiv(z, stepBlocks)), this.v4);
            }
            double suitability = NaturalTransitions.slopeTreeFactor(slope);
            if (suitability <= 0.05) {
                return false;
            }
            double chance = Math.min(0.86, base * suitability * this.forestDensity * (woodland ? 0.55 + 1.1 * cover : 0.65 + cover));
            long h = coordinateHash(this.seed ^ 0x3C6EF372FE94F82AL, Math.floorDiv(x, stepBlocks), Math.floorDiv(z, stepBlocks));
            if (unit(h, this.v4) >= chance) {
                return false;
            }
            int foliage = wood == Wood.POPLAR ? index(h >>> 24, 3) : 0;
            int totalH = Math.clamp((int) Math.round(wood.height * profile.site().height * (0.55 + 0.55 * unit(h >>> 32, this.v4))), 4, 22);
            int bot = stepBlocks >= 8 ? 0 : Math.max(1, totalH / 3);
            sink.accept(
                LOGS[wood.ordinal()][1],
                LEAVES[wood.ordinal() * 3 + foliage][7],
                wood.ordinal(), wood.crown.ordinal(), h, bot, totalH
            );
            return true;
        }
    }

    @FunctionalInterface
    public interface ExactVoxelSink {
        /**
         * Receives an exact 3D tree block placed on the identical grid/shape/rotation as {@link #place}.
         * {@code thinBranch} is true for sub-0.5-block thin branch parts that distant LODs may promote to regular bark.
         */
        void accept(int x, int y, int z, BlockState state, boolean leaves, boolean thinBranch);
    }

    /**
     * Chunk-free exact 3D tree voxel sampler for near-LOD (stride=1) SGVK rendering.
     * Reuses the exact {@code FOREST_GRID=7}, {@code WILLOW_GRID=14}, spring-pond willow,
     * {@link RegionalTrees}, {@link TreeShapes}, {@link EdgeCrown}, and root-grounding logic as {@link #place}.
     */
    public static void sampleExactTileTrees(
        TerrainEngine terrain, long seed, int minX, int minZ, int maxX, int maxZ, ExactVoxelSink sink
    ) {
        if (terrain == null || sink == null) {
            return;
        }
        TerrainSettings.Landscape landscape = terrain.settings().landscape();
        if (landscape.willowDensity() > 0.0) {
            int scale = TreeShapes.willowScale(landscape.willowSize());
            sampleExactGrid(terrain, seed ^ WILLOW_SALT, WILLOW_GRID, TreeShapes.willowReach(scale), landscape.willowDensity(), scale, minX, minZ, maxX, maxZ, sink);
            sampleExactSpringPondWillows(terrain, scale, minX, minZ, maxX, maxZ, sink);
        }
        if (landscape.forestDensity() > 0.0) {
            sampleExactGrid(terrain, seed, FOREST_GRID, 28, landscape.forestDensity(), 0, minX, minZ, maxX, maxZ, sink);
        }
    }

    private static void sampleExactGrid(
        TerrainEngine terrain,
        long seed,
        int grid,
        int reach,
        double density,
        int willowScale,
        int minX,
        int minZ,
        int maxX,
        int maxZ,
        ExactVoxelSink sink
    ) {
        int firstX = Math.floorDiv(minX - reach, grid);
        int firstZ = Math.floorDiv(minZ - reach, grid);
        int lastX = Math.floorDiv(maxX + reach, grid);
        int lastZ = Math.floorDiv(maxZ + reach, grid);
        int minY = terrain.bounds().minY();
        int maxY = terrain.bounds().maxY();
        long worldSeed = terrain.seed();
        BlockState air = Blocks.AIR.defaultBlockState();
        ForestDecorator.ForestGrowth growth = willowScale == 0 ? new ForestDecorator.ForestGrowth(terrain) : null;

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
                RegionalTrees.Policy regional = RegionalTrees.policy(terrain, worldSeed, x, z, column);
                ForestDecorator.Plant plant = growth == null
                    ? (regional == RegionalTrees.Policy.OPEN
                        ? null
                        : willow(terrain, column, x, z, density, willowScale, random, terrain.settings().option(WorldOption.WILLOW_SHORE_REACH)))
                    : (
                        regional == RegionalTrees.Policy.VANILLA
                            ? forest(terrain, column, density, growth, seed, x, z, random)
                            : RegionalTrees.choose(regional, terrain, column, density, seed, x, z, random)
                    );
                if (plant == null) {
                    continue;
                }
                boolean mangrove = plant.wood() == Wood.MANGROVE;
                boolean snowSpruce = plant.wood() == Wood.SPRUCE
                    && column.height() >= 138
                    && ColumnBlocks.isSnowSurface(terrain, worldSeed, column, x, z);
                if (!(snowSpruce || ColumnBlocks.isTreePlantableSurface(terrain, worldSeed, column, x, z, mangrove))
                    || (column.biome() == BiomeKind.TSINGY_SPIRES && !isClearTsingyCanyonFloor(terrain, x, z, column))
                    || isCutByCaveEntrance(terrain, column, x, z)
                    || MountainWaterfalls.carvesColumn(terrain, worldSeed, x, z)
                    || terrain.microgeomorphology().blocksTreeAt(x, z)
                    || terrain.wonderSuppressesTrees(x, z, column)
                    || dev.stratafront.world.HighlandTerraceDecorator.blocksTreeAt(terrain, worldSeed, x, z)
                    || dev.stratafront.world.RiverBridgeDecorator.blocksTreeAt(terrain, column, worldSeed, x, z)
                    || WindBrokenTreeDecorator.blocksTreeAt(terrain, worldSeed, x, z)) {
                    continue;
                }
                int rotation = plant.rotation(random);
                if (terrain.settings().regionalIdentityEnabled()
                    && ((growth != null && regional != RegionalTrees.Policy.VANILLA)
                        || column.biome() == BiomeKind.TSINGY_SPIRES
                        || column.biome() == BiomeKind.SHIELD)
                    && !RegionalTrees.fits(growth == null ? RegionalTrees.Policy.VANILLA : regional, terrain, worldSeed, x, y, z, rotation, plant)) {
                    continue;
                }

                emitExactTreeShape(terrain, plant.wood(), rotation, plant.foliage(), plant.shape(), x, y, z, minX, minZ, maxX, maxZ, minY, maxY, air, sink);
                double slopeRootThreshold = terrain.settings().isV4OrLater() ? 0.38 : 0.22;
                boolean slopeRootAllowed = plant.wood() != Wood.MANGROVE
                    && (!terrain.settings().isV4OrLater() || (plant.wood() != Wood.BIRCH && plant.wood() != Wood.POPLAR));
                if (slopeRootAllowed && column.slope() > slopeRootThreshold && x >= minX - 2 && x <= maxX + 2 && z >= minZ - 2 && z <= maxZ + 2) {
                    emitExactSlopeRoots(terrain, plant.wood(), x, y, z, minX, minZ, maxX, maxZ, minY, maxY, air, sink);
                }
            }
        }
    }

    private static void sampleExactSpringPondWillows(
        TerrainEngine terrain, int willowScale, int minX, int minZ, int maxX, int maxZ, ExactVoxelSink sink
    ) {
        Microgeomorphology micro = terrain.microgeomorphology();
        if (!micro.springsEnabled()) {
            return;
        }
        int reach = TreeShapes.willowReach(willowScale);
        List<Microgeomorphology.SpringSite> springs = micro.springsForRegion(minX - reach, minZ - reach, maxX + reach, maxZ + reach);
        if (springs.isEmpty()) {
            return;
        }
        int minY = terrain.bounds().minY();
        int maxY = terrain.bounds().maxY();
        BlockState air = Blocks.AIR.defaultBlockState();
        for (int i = 0; i < springs.size(); i++) {
            Microgeomorphology.SpringSite site = springs.get(i);
            if (!site.hasWillow()) {
                continue;
            }
            int x = site.willowX();
            int y = site.willowY();
            int z = site.willowZ();
            if (x + reach < minX || x - reach > maxX || z + reach < minZ || z - reach > maxZ) {
                continue;
            }
            if (terrain.wonderSuppressesTrees(x, z)
                || dev.stratafront.world.HighlandTerraceDecorator.blocksTreeAt(terrain, terrain.seed(), x, z)
                || dev.stratafront.world.RiverBridgeDecorator.blocksTreeAt(terrain, terrain.seed(), x, z)) {
                continue;
            }
            long salt = site.willowSalt();
            Size age = site.pondRadius() >= 4.9
                ? (index(salt >>> 20, 2) == 0 ? Size.MEDIUM : Size.MEDIUM_LARGE)
                : (index(salt >>> 20, 3) == 0 ? Size.SMALL : Size.MEDIUM_SMALL);
            boolean v4 = terrain.settings().isV4OrLater();
            ForestDecorator.WillowTemplate template = new ForestDecorator.WillowTemplate(
                age, site.biome().key().hashCode(), index(salt >>> 33, 30), willowScale, v4
            );
            Voxel[] shape = willowShape(template);
            int rotation = v4
                ? willowLeanRotation(shape, (int)(salt >>> 62), salt, site.pondX() - x, site.pondZ() - z)
                : (int)(salt >>> 62);
            emitExactTreeShape(terrain, Wood.OAK, rotation, 0, shape, x, y, z, minX, minZ, maxX, maxZ, minY, maxY, air, sink);
        }
    }

    private static void emitExactTreeShape(
        TerrainEngine terrain,
        Wood wood,
        int rotation,
        int foliage,
        Voxel[] shape,
        int trunkX,
        int trunkY,
        int trunkZ,
        int minX,
        int minZ,
        int maxX,
        int maxZ,
        int minY,
        int maxY,
        BlockState air,
        ExactVoxelSink sink
    ) {
        boolean mangrove = wood == Wood.MANGROVE;
        BlockState water = Blocks.WATER.defaultBlockState();
        int tallRootMask = 0;
        for (Voxel voxel : shape) {
            int bx = trunkX + rotateX(voxel.x(), voxel.z(), rotation);
            int bz = trunkZ + rotateZ(voxel.x(), voxel.z(), rotation);
            int by = trunkY + voxel.y();
            if (bx < minX || bx > maxX || bz < minZ || bz > maxZ || by < minY || by >= maxY) {
                continue;
            }
            boolean leaves = voxel.material() == Material.LEAVES;
            boolean thin = !leaves && (voxel.girthEnum() == Girth.W05 || voxel.girthEnum() == Girth.W075);
            if (voxel.isRoot() && !mangrove) {
                TerrainEngine.Column col = terrain.sample(bx, bz);
                int colGround = col.height();
                int colWater = col.waterLevel();
                int groundTop = colGround + 1;
                int terrainDrop = trunkY - groundTop;
                int radial = Math.max(Math.abs(bx - trunkX), Math.abs(bz - trunkZ));
                if (voxel.y() > 0) {
                    if (by >= groundTop) {
                        boolean supported = terrainDrop <= 0;
                        if (!supported && terrainDrop <= 2) {
                            Direction towardTrunk = directionToward(bx, bz, trunkX, trunkZ);
                            int innerGround = terrain.sample(bx + towardTrunk.getStepX(), bz + towardTrunk.getStepZ()).height();
                            supported = innerGround + 1 >= by - 1;
                        }
                        if (supported) {
                            sink.accept(bx, by, bz, state(wood, rotation, foliage, voxel, by <= colWater ? water : air), false, thin);
                            if (voxel.y() == 1 && Math.abs(voxel.x()) <= 2 && Math.abs(voxel.z()) <= 2) {
                                tallRootMask |= 1 << ((voxel.x() + 2) + (voxel.z() + 2) * 5);
                            }
                        }
                    }
                } else if (terrainDrop == 0) {
                    sink.accept(bx, by, bz, state(wood, rotation, foliage, voxel, by <= colWater ? water : air), false, thin);
                } else {
                    Direction towardTrunk = directionToward(bx, bz, trunkX, trunkZ);
                    int innerGround = terrain.sample(bx + towardTrunk.getStepX(), bz + towardTrunk.getStepZ()).height();
                    if (terrainDrop < 0) {
                        boolean tallAtGround = terrainDrop == -1
                            && Math.abs(voxel.x()) <= 2 && Math.abs(voxel.z()) <= 2
                            && (tallRootMask & (1 << ((voxel.x() + 2) + (voxel.z() + 2) * 5))) != 0;
                        if (!tallAtGround && -terrainDrop <= 2 && groundTop >= minY && groundTop < maxY) {
                            BlockState part = radial <= 1
                                ? WoodParts.state(wood, 0, Part.stair(false, toTreeFacing(towardTrunk)))
                                : WoodParts.state(wood, 0, Part.LOWER_SLAB);
                            sink.accept(bx, groundTop, bz, waterlog(part, groundTop <= colWater ? water : air), false, false);
                        }
                    } else if (terrainDrop <= 6 || radial < 2) {
                        int actualTop = Math.min(by, Math.max(groundTop, innerGround + 1));
                        int bridgeMax = Math.min(actualTop, groundTop + 5);
                        for (int py = groundTop + 1; py <= bridgeMax; py++) {
                            if (py >= minY && py < maxY) {
                                BlockState cling = radial <= 1 && py <= trunkY
                                    ? WoodParts.bark(wood, Axis.Y)
                                    : WoodParts.verticalSlab(wood, towardTrunk);
                                sink.accept(bx, py, bz, waterlog(cling, py <= colWater ? water : air), false, false);
                            }
                        }
                        if (groundTop >= minY && groundTop < maxY) {
                            BlockState foot = innerGround <= colGround && bridgeMax <= groundTop
                                ? WoodParts.state(wood, 0, Part.LOWER_SLAB)
                                : WoodParts.state(wood, 0, Part.stair(false, toTreeFacing(towardTrunk)));
                            sink.accept(bx, groundTop, bz, waterlog(foot, groundTop <= colWater ? water : air), false, false);
                        }
                    }
                }
            } else {
                BlockState prevHint = (mangrove && (voxel.material() == Material.ROOT || voxel.part() != Part.FULL)
                        && by <= terrain.sample(bx, bz).waterLevel())
                    ? water
                    : air;
                BlockState placed = state(wood, rotation, foliage, voxel, prevHint);
                sink.accept(bx, by, bz, placed, leaves, thin);
                if (!leaves && voxel.y() == 0 && !mangrove) {
                    int colGround = terrain.sample(bx, bz).height();
                    int drop = by - 1 - colGround;
                    if (drop > 0) {
                        int maxDrop = Math.min(drop, 8);
                        BlockState pillar = WoodParts.bark(wood, Axis.Y);
                        for (int dy = 1; dy <= maxDrop; dy++) {
                            int py = by - dy;
                            if (py < minY || py >= maxY) {
                                break;
                            }
                            sink.accept(bx, py, bz, pillar, false, false);
                        }
                    }
                }
            }
        }
    }

    public static void place(ChunkAccess chunk, TerrainEngine terrain, long seed) {
        place(chunk, terrain, seed, List.of());
    }

    public static void place(ChunkAccess chunk, TerrainEngine terrain, long seed, List<BoundingBox> structureBoxes) {
        TerrainSettings.Landscape landscape = terrain.settings().landscape();
        if (landscape.willowDensity() > 0.0) {
            int scale = TreeShapes.willowScale(landscape.willowSize());
            placeGrid(chunk, terrain, seed ^ -185490688800412163L, 14, TreeShapes.willowReach(scale), landscape.willowDensity(), scale, structureBoxes);
            placeSpringPondWillows(chunk, terrain, scale, structureBoxes);
        }

        if (landscape.forestDensity() > 0.0) {
            placeGrid(chunk, terrain, seed, 7, 28, landscape.forestDensity(), 0, structureBoxes);
        }

        FieldShrubs.place(chunk, terrain, seed, structureBoxes);
    }

    private static boolean blockedByStructure(List<BoundingBox> boxes, int x, int y, int z) {
        if (boxes.isEmpty()) {
            return false;
        }

        for (int i = 0; i < boxes.size(); i++) {
            BoundingBox b = boxes.get(i);
            if (StructurePlacementRules.withinBox(b.minX(), b.minY(), b.minZ(), b.maxX(), b.maxY(), b.maxZ(), x, y, z, 7, 6, 10)) {
                return true;
            }
        }

        return false;
    }

    private static boolean insideStructureVoxel(List<BoundingBox> boxes, int x, int y, int z) {
        if (boxes.isEmpty()) {
            return false;
        }

        for (int i = 0; i < boxes.size(); i++) {
            BoundingBox b = boxes.get(i);
            if (StructurePlacementRules.withinBox(b.minX(), b.minY(), b.minZ(), b.maxX(), b.maxY(), b.maxZ(), x, y, z, 2, 1, 1)) {
                return true;
            }
        }

        return false;
    }

    private static void placeGrid(
        ChunkAccess chunk, TerrainEngine terrain, long seed, int grid, int reach, double density, int willowScale, List<BoundingBox> structureBoxes
    ) {
        int minX = chunk.getPos().getMinBlockX();
        int minZ = chunk.getPos().getMinBlockZ();
        int maxX = minX + 15;
        int maxZ = minZ + 15;
        int firstX = Math.floorDiv(minX - reach, grid);
        int firstZ = Math.floorDiv(minZ - reach, grid);
        int lastX = Math.floorDiv(maxX + reach, grid);
        int lastZ = Math.floorDiv(maxZ + reach, grid);
        MutableBlockPos position = new MutableBlockPos();
        ForestDecorator.ForestGrowth growth = willowScale == 0 ? new ForestDecorator.ForestGrowth(terrain) : null;

        for (int gridZ = firstZ; gridZ <= lastZ; gridZ++) {
            for (int gridX = firstX; gridX <= lastX; gridX++) {
                long random = coordinateHash(seed, gridX, gridZ);
                int x = gridX * grid + 1 + index(random, grid - 2);
                int z = gridZ * grid + 1 + index(random >>> 12, grid - 2);
                if (x + reach >= minX && x - reach <= maxX && z + reach >= minZ && z - reach <= maxZ) {
                    TerrainEngine.Column column = terrain.sample(x, z);
                    int y = column.height() + 1;
                    if (!blockedByStructure(structureBoxes, x, y, z)) {
                        RegionalTrees.Policy regional = RegionalTrees.policy(terrain, terrain.seed(), x, z, column);
                        ForestDecorator.Plant plant = growth == null
                            ? (regional == RegionalTrees.Policy.OPEN
                                ? null
                                : willow(terrain, column, x, z, density, willowScale, random, terrain.settings().option(WorldOption.WILLOW_SHORE_REACH)))
                            : (
                                regional == RegionalTrees.Policy.VANILLA
                                    ? forest(terrain, column, density, growth, seed, x, z, random)
                                    : RegionalTrees.choose(regional, terrain, column, density, seed, x, z, random)
                            );
                        if (plant != null) {
                            boolean mangrove = plant.wood() == Wood.MANGROVE;
                            long worldSeed = terrain.seed();
                            boolean snowSpruce = plant.wood() == Wood.SPRUCE
                                && column.height() >= 138
                                && ColumnBlocks.isSnowSurface(terrain, worldSeed, column, x, z);
                            if ((snowSpruce || ColumnBlocks.isTreePlantableSurface(terrain, worldSeed, column, x, z, mangrove))
                                && (column.biome() != BiomeKind.TSINGY_SPIRES || isClearTsingyCanyonFloor(terrain, x, z, column))
                                && !isCutByCaveEntrance(terrain, column, x, z)
                                && !MountainWaterfalls.carvesColumn(terrain, worldSeed, x, z)
                                && !terrain.microgeomorphology().blocksTreeAt(x, z)
                                && !terrain.wonderSuppressesTrees(x, z, column)
                                && !dev.stratafront.world.HighlandTerraceDecorator.blocksTreeAt(terrain, worldSeed, x, z)
                                && !dev.stratafront.world.RiverBridgeDecorator.blocksTreeAt(terrain, column, worldSeed, x, z)
                                && !WindBrokenTreeDecorator.blocksTreeAt(terrain, worldSeed, x, z)) {
                                int rotation = plant.rotation(random);
                                if (!terrain.settings().regionalIdentityEnabled()
                                    || (growth == null || regional == RegionalTrees.Policy.VANILLA)
                                        && column.biome() != BiomeKind.TSINGY_SPIRES
                                        && column.biome() != BiomeKind.SHIELD
                                    || RegionalTrees.fits(growth == null ? RegionalTrees.Policy.VANILLA : regional, terrain, worldSeed, x, y, z, rotation, plant)) {
                                    if (x >= minX && x <= maxX && z >= minZ && z <= maxZ && !chunk.isOutsideBuildHeight(y - 1)) {
                                        BlockState ground = chunk.getBlockState(position.set(x, y - 1, z));
                                        if (!ColumnBlocks.isPlantableSoilBlock(ground, column.slope(), mangrove)
                                            && (ground.is(Blocks.SAND) || ground.is(Blocks.GRAVEL) || ground.is(Blocks.CLAY))) {
                                            chunk.setBlockState(position, Blocks.DIRT.defaultBlockState());
                                        }
                                    }

                                    for (Voxel voxel : plant.shape()) {
                                        int blockX = x + rotateX(voxel.x(), voxel.z(), rotation);
                                        int blockZ = z + rotateZ(voxel.x(), voxel.z(), rotation);
                                        int blockY = y + voxel.y();
                                        if (blockX >= minX
                                            && blockX <= maxX
                                            && blockZ >= minZ
                                            && blockZ <= maxZ
                                            && !chunk.isOutsideBuildHeight(blockY)
                                            && !insideStructureVoxel(structureBoxes, blockX, blockY, blockZ)) {
                                            boolean leaves = voxel.material() == Material.LEAVES;
                                            if (voxel.isRoot() && plant.wood() != Wood.MANGROVE) {
                                                placeGroundedRootVoxel(
                                                    chunk,
                                                    terrain,
                                                    plant.wood(),
                                                    rotation,
                                                    plant.foliage(),
                                                    voxel,
                                                    x,
                                                    y,
                                                    z,
                                                    blockX,
                                                    blockY,
                                                    blockZ,
                                                    structureBoxes,
                                                    position
                                                );
                                            } else {
                                                position.set(blockX, blockY, blockZ);
                                                BlockState previous = chunk.getBlockState(position);
                                                boolean replaceable = isReplaceableSurface(previous);
                                                if (replaceable
                                                    || !leaves && previous.is(BlockTags.LEAVES)
                                                    || plant.wood() == Wood.MANGROVE && !leaves && previous.is(Blocks.WATER)) {
                                                    chunk.setBlockState(position, state(plant.wood(), rotation, plant.foliage(), voxel, previous));
                                                    if (!leaves && voxel.y() == 0 && plant.wood() != Wood.MANGROVE) {
                                                        int colGround = terrain.sample(blockX, blockZ).height();
                                                        int drop = blockY - 1 - colGround;
                                                        if (drop > 0) {
                                                            int maxDrop = Math.min(drop, 8);
                                                            BlockState pillar = WoodParts.bark(plant.wood(), Axis.Y);

                                                            for (int dy = 1; dy <= maxDrop; dy++) {
                                                                int py = blockY - dy;
                                                                if (chunk.isOutsideBuildHeight(py) || insideStructureVoxel(structureBoxes, blockX, py, blockZ)) {
                                                                    break;
                                                                }

                                                                position.set(blockX, py, blockZ);
                                                                BlockState prev = chunk.getBlockState(position);
                                                                if (isReplaceableSurface(prev) || prev.is(Blocks.WATER)) {
                                                                    chunk.setBlockState(position, pillar);
                                                                }
                                                            }
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }

                                    double slopeRootThreshold = terrain.settings().isV4OrLater() ? 0.38 : 0.22;
                                    boolean slopeRootAllowed = plant.wood() != Wood.MANGROVE
                                        && (!terrain.settings().isV4OrLater() || (plant.wood() != Wood.BIRCH && plant.wood() != Wood.POPLAR));
                                    if (slopeRootAllowed
                                        && column.slope() > slopeRootThreshold
                                        && x >= minX - 2
                                        && x <= maxX + 2
                                        && z >= minZ - 2
                                        && z <= maxZ + 2) {
                                        placeWorldSlopeRoots(chunk, terrain, plant.wood(), x, y, z, minX, maxX, minZ, maxZ, structureBoxes);
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    private static void placeSpringPondWillows(ChunkAccess chunk, TerrainEngine terrain, int willowScale, List<BoundingBox> structureBoxes) {
        Microgeomorphology micro = terrain.microgeomorphology();
        if (micro.springsEnabled()) {
            int reach = TreeShapes.willowReach(willowScale);
            int minX = chunk.getPos().getMinBlockX();
            int minZ = chunk.getPos().getMinBlockZ();
            int maxX = minX + 15;
            int maxZ = minZ + 15;
            List<Microgeomorphology.SpringSite> springs = micro.springsForRegion(minX - reach, minZ - reach, maxX + reach, maxZ + reach);
            if (!springs.isEmpty()) {
                MutableBlockPos position = new MutableBlockPos();

                for (int i = 0; i < springs.size(); i++) {
                    Microgeomorphology.SpringSite site = springs.get(i);
                    if (site.hasWillow()) {
                        int x = site.willowX();
                        int y = site.willowY();
                        int z = site.willowZ();
                        if (x + reach >= minX
                            && x - reach <= maxX
                            && z + reach >= minZ
                            && z - reach <= maxZ
                            && !blockedByStructure(structureBoxes, x, y, z)
                            && !terrain.wonderSuppressesTrees(x, z)
                            && !dev.stratafront.world.HighlandTerraceDecorator.blocksTreeAt(terrain, terrain.seed(), x, z)
                            && !dev.stratafront.world.RiverBridgeDecorator.blocksTreeAt(terrain, terrain.seed(), x, z)) {
                            long salt = site.willowSalt();
                            Size age = site.pondRadius() >= 4.9
                                ? (index(salt >>> 20, 2) == 0 ? Size.MEDIUM : Size.MEDIUM_LARGE)
                                : (index(salt >>> 20, 3) == 0 ? Size.SMALL : Size.MEDIUM_SMALL);
                            boolean v4 = terrain.settings().isV4OrLater();
                            ForestDecorator.WillowTemplate template = new ForestDecorator.WillowTemplate(
                                age, site.biome().key().hashCode(), index(salt >>> 33, 30), willowScale, v4
                            );
                            Voxel[] shape = willowShape(template);
                            int rotation = v4
                                ? willowLeanRotation(shape, (int)(salt >>> 62), salt, site.pondX() - x, site.pondZ() - z)
                                : (int)(salt >>> 62);
                            if (x >= minX && x <= maxX && z >= minZ && z <= maxZ && !chunk.isOutsideBuildHeight(y - 1)) {
                                BlockState ground = chunk.getBlockState(position.set(x, y - 1, z));
                                if (ground.is(Blocks.SAND) || ground.is(Blocks.GRAVEL) || ground.is(Blocks.CLAY)) {
                                    chunk.setBlockState(position, Blocks.DIRT.defaultBlockState());
                                }
                            }

                            for (Voxel voxel : shape) {
                                int blockX = x + rotateX(voxel.x(), voxel.z(), rotation);
                                int blockZ = z + rotateZ(voxel.x(), voxel.z(), rotation);
                                int blockY = y + voxel.y();
                                if (blockX >= minX
                                    && blockX <= maxX
                                    && blockZ >= minZ
                                    && blockZ <= maxZ
                                    && !chunk.isOutsideBuildHeight(blockY)
                                    && !insideStructureVoxel(structureBoxes, blockX, blockY, blockZ)) {
                                    boolean leaves = voxel.material() == Material.LEAVES;
                                    if (voxel.isRoot()) {
                                        placeGroundedRootVoxel(
                                            chunk, terrain, Wood.OAK, rotation, 0, voxel, x, y, z, blockX, blockY, blockZ, structureBoxes, position
                                        );
                                    } else {
                                        position.set(blockX, blockY, blockZ);
                                        BlockState previous = chunk.getBlockState(position);
                                        boolean replaceable = isReplaceableSurface(previous);
                                        if (replaceable || !leaves && previous.is(BlockTags.LEAVES)) {
                                            chunk.setBlockState(position, state(Wood.OAK, rotation, 0, voxel, previous));
                                            if (!leaves && voxel.y() == 0) {
                                                int colGround = terrain.sample(blockX, blockZ).height();
                                                int drop = blockY - 1 - colGround;
                                                if (drop > 0) {
                                                    int maxDrop = Math.min(drop, 8);
                                                    BlockState pillar = WoodParts.bark(Wood.OAK, Axis.Y);
                                                    for (int dy = 1; dy <= maxDrop; dy++) {
                                                        int py = blockY - dy;
                                                        if (chunk.isOutsideBuildHeight(py) || insideStructureVoxel(structureBoxes, blockX, py, blockZ)) {
                                                            break;
                                                        }
                                                        position.set(blockX, py, blockZ);
                                                        BlockState prev = chunk.getBlockState(position);
                                                        if (isReplaceableSurface(prev) || prev.is(Blocks.WATER)) {
                                                            chunk.setBlockState(position, pillar);
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    private static void placeGroundedRootVoxel(
        ChunkAccess chunk,
        TerrainEngine terrain,
        Wood wood,
        int rotation,
        int foliage,
        Voxel voxel,
        int trunkX,
        int trunkY,
        int trunkZ,
        int bx,
        int origY,
        int bz,
        List<BoundingBox> structureBoxes,
        MutableBlockPos pos
    ) {
        int colGround = terrain.sample(bx, bz).height();
        int groundTop = colGround + 1;
        int terrainDrop = trunkY - groundTop;
        if (voxel.y() > 0) {
            if (origY < groundTop || chunk.isOutsideBuildHeight(origY) || insideStructureVoxel(structureBoxes, bx, origY, bz)) {
                return;
            }
            boolean supported = terrainDrop <= 0;
            if (!supported && terrainDrop <= 2) {
                Direction towardTrunk = directionToward(bx, bz, trunkX, trunkZ);
                int innerGround = terrain.sample(bx + towardTrunk.getStepX(), bz + towardTrunk.getStepZ()).height();
                supported = innerGround + 1 >= origY - 1;
            }
            if (supported) {
                pos.set(bx, origY, bz);
                BlockState prev = chunk.getBlockState(pos);
                if (isReplaceableSurface(prev) || prev.is(BlockTags.LEAVES)) {
                    chunk.setBlockState(pos, state(wood, rotation, foliage, voxel, prev));
                }
            }
            return;
        }
        if (!insideStructureVoxel(structureBoxes, bx, groundTop, bz)) {
            int drop = terrainDrop;
            int radial = Math.max(Math.abs(bx - trunkX), Math.abs(bz - trunkZ));
            if (drop == 0) {
                if (!chunk.isOutsideBuildHeight(origY)) {
                    pos.set(bx, origY, bz);
                    BlockState prev = chunk.getBlockState(pos);
                    if (isReplaceableSurface(prev) || prev.is(BlockTags.LEAVES)) {
                        chunk.setBlockState(pos, state(wood, rotation, foliage, voxel, prev));
                    }
                }
            } else {
                Direction towardTrunk = directionToward(bx, bz, trunkX, trunkZ);
                int innerX = bx + towardTrunk.getStepX();
                int innerZ = bz + towardTrunk.getStepZ();
                int innerGround = terrain.sample(innerX, innerZ).height();
                if (drop < 0) {
                    if (-drop <= 2 && !chunk.isOutsideBuildHeight(groundTop)) {
                        pos.set(bx, groundTop, bz);
                        BlockState prev = chunk.getBlockState(pos);
                        if (isReplaceableSurface(prev) || prev.is(BlockTags.LEAVES)) {
                            BlockState part = radial <= 1
                                ? WoodParts.state(wood, 0, Part.stair(false, toTreeFacing(towardTrunk)))
                                : WoodParts.state(wood, 0, Part.LOWER_SLAB);
                            chunk.setBlockState(pos, waterlog(part, prev));
                        }
                    }
                } else if (drop <= 6 || radial < 2) {
                    int actualTop = Math.min(origY, Math.max(groundTop, innerGround + 1));
                    int bridgeMax = Math.min(actualTop, groundTop + 5);

                    for (int py = groundTop + 1; py <= bridgeMax; py++) {
                        if (!chunk.isOutsideBuildHeight(py)) {
                            pos.set(bx, py, bz);
                            BlockState prev = chunk.getBlockState(pos);
                            if (isReplaceableSurface(prev) || prev.is(Blocks.WATER) || prev.is(BlockTags.LEAVES)) {
                                BlockState cling = radial <= 1 && py <= trunkY ? WoodParts.bark(wood, Axis.Y) : WoodParts.verticalSlab(wood, towardTrunk);
                                chunk.setBlockState(pos, waterlog(cling, prev));
                            }
                        }
                    }

                    if (!chunk.isOutsideBuildHeight(groundTop)) {
                        pos.set(bx, groundTop, bz);
                        BlockState prev = chunk.getBlockState(pos);
                        if (isReplaceableSurface(prev) || prev.is(Blocks.WATER) || prev.is(BlockTags.LEAVES)) {
                            BlockState foot = innerGround <= colGround && bridgeMax <= groundTop
                                ? WoodParts.state(wood, 0, Part.LOWER_SLAB)
                                : WoodParts.state(wood, 0, Part.stair(false, toTreeFacing(towardTrunk)));
                            chunk.setBlockState(pos, waterlog(foot, prev));
                        }
                    }
                }
            }
        }
    }

    private static Direction directionToward(int bx, int bz, int tx, int tz) {
        int dx = tx - bx;
        int dz = tz - bz;
        if (Math.abs(dx) >= Math.abs(dz)) {
            return dx >= 0 ? Direction.EAST : Direction.WEST;
        } else {
            return dz >= 0 ? Direction.SOUTH : Direction.NORTH;
        }
    }

    private static boolean isClearTsingyCanyonFloor(TerrainEngine terrain, int x, int z, TerrainEngine.Column center) {
        if (terrain.tsingyLiftAt(x, z, center) >= 1.1) {
            return false;
        }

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
        List<Passage> passages = terrain.entrances().aroundChunk(x & -16, z & -16);
        if (passages.isEmpty()) {
            return false;
        }

        int surfaceY = column.height();
        WorldBounds bounds = terrain.bounds();

        for (int i = 0; i < passages.size(); i++) {
            Interval iv = passages.get(i).sample(x, z, column, bounds);
            if (iv != null && (iv.contains(surfaceY) || iv.contains(surfaceY - 1))) {
                return true;
            }
        }

        return false;
    }

    static boolean isReplaceableSurface(BlockState state) {
        if (state.isAir()) {
            return true;
        } else if (state.canBeReplaced() && state.getFluidState().isEmpty()) {
            return true;
        } else if (!state.is(Blocks.SNOW)
            && !state.is(BlockTags.REPLACEABLE_BY_TREES)
            && !state.is(BlockTags.SMALL_FLOWERS)
            && !state.is(BlockTags.FLOWERS)
            && !state.is(BlockTags.SAPLINGS)
            && !state.is(BlockTags.CROPS)
            && !state.is(BlockTags.CAVE_VINES)) {
            Block block = state.getBlock();
            return !(block instanceof VegetationBlock)
                    && !(block instanceof FlowerBedBlock)
                    && !(block instanceof GroundClutterBlock)
                    && !(block instanceof SandDriftBlock)
                ? state.is(Blocks.RED_MUSHROOM)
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
                    || state.is(Blocks.LILY_PAD)
                : true;
        } else {
            return true;
        }
    }

    private static void placeWorldSlopeRoots(
        ChunkAccess chunk,
        TerrainEngine terrain,
        Wood wood,
        int originX,
        int originY,
        int originZ,
        int minX,
        int maxX,
        int minZ,
        int maxZ,
        List<BoundingBox> structureBoxes
    ) {
        MutableBlockPos pos = new MutableBlockPos();

        for (Direction dir : Plane.HORIZONTAL) {
            int dx = dir.getStepX();
            int dz = dir.getStepZ();
            int rx = originX + dx;
            int rz = originZ + dz;
            int footX = rx + dx;
            int footZ = rz + dz;
            boolean rootInChunk = rx >= minX && rx <= maxX && rz >= minZ && rz <= maxZ;
            boolean footInChunk = footX >= minX && footX <= maxX && footZ >= minZ && footZ <= maxZ;
            if (rootInChunk || footInChunk) {
                int ground = terrain.sample(rx, rz).height();
                int drop = originY - 1 - ground;
                if (drop > 0) {
                    int maxDrop = Math.min(drop, 10);
                    Direction wallFace = dir.getOpposite();
                    if (rootInChunk) {
                        for (int dy = 1; dy <= maxDrop; dy++) {
                            int by = originY - dy;
                            if (chunk.isOutsideBuildHeight(by) || insideStructureVoxel(structureBoxes, rx, by, rz)) {
                                break;
                            }

                            pos.set(rx, by, rz);
                            BlockState prev = chunk.getBlockState(pos);
                            if (isReplaceableSurface(prev) || prev.is(Blocks.WATER)) {
                                BlockState rootPart = dy == maxDrop
                                    ? WoodParts.state(wood, 0, Part.stair(false, toTreeFacing(wallFace)))
                                    : WoodParts.verticalSlab(wood, wallFace);
                                chunk.setBlockState(pos, waterlog(rootPart, prev));
                            }
                        }
                    }

                    int footY = originY - maxDrop;
                    if (footInChunk
                        && !chunk.isOutsideBuildHeight(footY)
                        && !insideStructureVoxel(structureBoxes, footX, footY, footZ)
                        && terrain.sample(footX, footZ).height() == footY - 1) {
                        pos.set(footX, footY, footZ);
                        BlockState prev = chunk.getBlockState(pos);
                        if (isReplaceableSurface(prev) || prev.is(Blocks.WATER)) {
                            chunk.setBlockState(pos, waterlog(WoodParts.state(wood, 0, Part.LOWER_SLAB), prev));
                        }
                    }
                }
            }
        }
    }

    private static void emitExactSlopeRoots(
        TerrainEngine terrain,
        Wood wood,
        int originX,
        int originY,
        int originZ,
        int minX,
        int minZ,
        int maxX,
        int maxZ,
        int minY,
        int maxY,
        BlockState air,
        ExactVoxelSink sink
    ) {
        BlockState water = Blocks.WATER.defaultBlockState();
        for (Direction dir : Plane.HORIZONTAL) {
            int dx = dir.getStepX();
            int dz = dir.getStepZ();
            int rx = originX + dx;
            int rz = originZ + dz;
            int footX = rx + dx;
            int footZ = rz + dz;
            boolean rootInTile = rx >= minX && rx <= maxX && rz >= minZ && rz <= maxZ;
            boolean footInTile = footX >= minX && footX <= maxX && footZ >= minZ && footZ <= maxZ;
            if (!rootInTile && !footInTile) {
                continue;
            }
            TerrainEngine.Column rootCol = terrain.sample(rx, rz);
            int ground = rootCol.height();
            int rootWater = rootCol.waterLevel();
            int drop = originY - 1 - ground;
            if (drop <= 0) {
                continue;
            }
            int maxDrop = Math.min(drop, 10);
            Direction wallFace = dir.getOpposite();
            if (rootInTile) {
                for (int dy = 1; dy <= maxDrop; dy++) {
                    int by = originY - dy;
                    if (by < minY || by >= maxY) {
                        break;
                    }
                    BlockState rootPart = dy == maxDrop
                        ? WoodParts.state(wood, 0, Part.stair(false, toTreeFacing(wallFace)))
                        : WoodParts.verticalSlab(wood, wallFace);
                    sink.accept(rx, by, rz, waterlog(rootPart, by <= rootWater ? water : air), false, false);
                }
            }
            int footY = originY - maxDrop;
            if (footInTile && footY >= minY && footY < maxY) {
                TerrainEngine.Column footCol = terrain.sample(footX, footZ);
                if (footCol.height() == footY - 1) {
                    sink.accept(footX, footY, footZ,
                        waterlog(WoodParts.state(wood, 0, Part.LOWER_SLAB), footY <= footCol.waterLevel() ? water : air),
                        false, false);
                }
            }
        }
    }

    private static int willowLeanRotation(Voxel[] shape, int fallback, long random, double toWaterX, double toWaterZ) {
        double len = Math.hypot(toWaterX, toWaterZ);
        if (len < 1.0E-4) {
            return fallback & 3;
        }
        return EdgeCrown.alignRotation(shape, fallback & 3, toWaterX / len, toWaterZ / len);
    }

    private static ForestDecorator.Plant forest(
        TerrainEngine terrain, TerrainEngine.Column column, double density, ForestDecorator.ForestGrowth growth, long seed, int x, int z, long random
    ) {
        String biome = column.biome().key();
        boolean v4 = terrain.settings().isV4OrLater();
        if (column.height() >= 138
            && column.waterLevel() <= column.height()
            && column.slope() <= 1.12
            && ColumnBlocks.isSnowSurface(terrain, seed, column, x, z)) {
            double snowPatch = noise(seed ^ 5312122L, x, z, 64, v4);
            if (snowPatch < 0.12) {
                return null;
            }

            double slope = column.slope();
            double baseRate = slope <= 0.48 ? 0.22 * (1.0 - slope * 0.45) : 0.09 * Math.clamp(1.0 - (slope - 0.48) * 1.15, 0.22, 1.0);
            double prob = plantingProbability(baseRate * (0.55 + 0.8 * snowPatch), density);
            if (unit(TreeShapes.mix(random), v4) >= prob) {
                return null;
            }

            int variant = index(random >>> 33, 30);
            double sizeRoll = unit(TreeShapes.mix(random + 409L), v4);
            Size size = sizeRoll < 0.38 ? Size.SMALL : (sizeRoll < 0.8 ? Size.MEDIUM_SMALL : Size.MEDIUM);
            ForestDecorator.Template template = new ForestDecorator.Template(Wood.SPRUCE, Site.ALPINE, size, biome.hashCode(), variant, v4);
            Voxel[] shape = v4 ? template.silhouette(column.height() + 1, terrain.bounds().maxY()) : template.legacy();
            return shape == null ? null : new ForestDecorator.Plant(Wood.SPRUCE, 0, shape);
        } else {
            ForestDecorator.Profile profile = FORESTS.get(biome);
            if (profile == null) {
                return null;
            }

            Wood wood = woodlandSpecies(profile, column, random, v4);
            if (column.waterLevel() > column.height() + (wood == Wood.MANGROVE ? 1 : 0)) {
                return null;
            }

            double suitability = NaturalTransitions.slopeTreeFactor(column.slope());
            if (suitability <= 0.0) {
                return null;
            }

            double cover = growth.cover(seed, x, z);
            boolean woodland = profile.density() >= 0.3;
            boolean sparse = profile.density() < 0.055;
            boolean openPlains = NaturalTransitions.isOpenPlains(column.biome());
            double ecotone = column.ecotone();
            double glade = NaturalTransitions.meadowGlade(seed, x, z, column, growth.gapsOption);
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

            double localDensity = profile.density() * ecological;
            if (pioneerFringe > 0.0) {
                localDensity *= 0.42 * pioneerFringe;
            }

            if (woodland) {
                localDensity *= 1.0 - 0.12 * ecotone;
            }

            if (sparse) {
                localDensity += 0.022 * ecotone * (1.0 - 0.7 * glade) * (1.0 - 0.7 * headland);
            }

            if (growth.waterWindTraces) {
                if (woodland && glade >= 0.5 && column.slope() <= 0.22) {
                    localDensity *= 1.0 - 0.85 * smoother(0.5, 0.7, glade);
                }

                if (column.biome() == BiomeKind.BIRCH_FOREST && glade < 0.35) {
                    localDensity *= NaturalTransitions.birchIslandDensityFactor(seed, x, z, column);
                }
            }

            double canopy = sparse ? 0.15 + 1.65 * cover : 0.4 + 4.95 * cover * cover;
            double ageBoost = woodland ? 2.15 * (1.0 - 0.65 * headland) * (1.0 - 0.4 * edge) : 0.0;
            double odds = unit(TreeShapes.mix(random), v4);
            if (odds >= plantingProbability(localDensity * suitability * (canopy + ageBoost), density)) {
                return null;
            }

            boolean pioneer = pioneerFringe > 0.0;
            double dx = pioneer ? 0.0 : growth.gradientX(seed, x, z);
            double dz = pioneer ? 0.0 : growth.gradientZ(seed, x, z);
            double age = pioneer ? 0.06 * pioneerFringe : growth.age(x, z, cover, woodland, dx, dz);
            double forest = localDensity * suitability * (canopy + ageBoost * age * age);
            if (odds >= plantingProbability(forest, density)) {
                return null;
            }

            int variant = index(random >>> 33, 30);
            int foliage = wood == Wood.POPLAR ? index(random >>> 42, 3) : 0;
            double microclimate = (noise(seed ^ 5874168249939762173L, x, z, 41, v4) - 0.5) * 0.1;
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
            if (maturity >= 0.57 && growth.oldShare > 1.0) {
                maturity += (growth.oldShare - 1.0) * 0.12;
            }

            Size size = forestSize(maturity, growth.oldShare, random, v4);
            ForestDecorator.Template template = new ForestDecorator.Template(wood, profile.site(), size, biome.hashCode(), variant, v4);
            ForestDecorator.Silhouette mixed = growth.woodlandMix && woodland
                ? template.substitute(HabitatMix.choose(seed, x, z, column, wood), column.height() + 1, terrain.bounds().maxY())
                : null;
            Voxel[] shape;
            if (mixed != null) {
                wood = mixed.template().wood();
                foliage = 0;
                shape = mixed.shape();
            } else {
                shape = template.wild(column.biome(), growth.silhouettes, column.height() + 1, terrain.bounds().maxY());
            }
            if (shape == null) {
                return null;
            }

            if (!growth.edgeCrowns) {
                return new ForestDecorator.Plant(wood, foliage, shape);
            }

            boolean edgeEligible = ForestDecorator.Plant.eligible(wood, profile.site(), column, woodland, edge);
            boolean windEligible = growth.waterWindTraces && ForestDecorator.Plant.windEligible(wood, profile.site(), column, woodland, headland);
            if (!edgeEligible && !windEligible) {
                return new ForestDecorator.Plant(wood, foliage, shape);
            }

            if (pioneer && edgeEligible) {
                dx = growth.gradientX(seed, x, z);
                dz = growth.gradientZ(seed, x, z);
            }

            if (windEligible) {
                double wx = RegionalClimate.windDirX(seed, x, z);
                double wz = RegionalClimate.windDirZ(seed, x, z);
                return new ForestDecorator.Plant(wood, foliage, shape, edgeEligible ? edge : 0.0, dx, dz, headland, wx, wz);
            } else {
                return new ForestDecorator.Plant(wood, foliage, shape, edge, dx, dz);
            }
        }
    }

    private static Wood woodlandSpecies(ForestDecorator.Profile profile, TerrainEngine.Column column, long random, boolean v4) {
        double pick = unit(TreeShapes.mix(random + 117L), v4);
        if (column.biome() == BiomeKind.DAPPLED_FOREST) {
            double cold = fade(Math.clamp((-column.temperature() - 0.12) / 0.3, 0.0, 1.0));
            double dry = fade(Math.clamp((0.42 - column.humidity()) / 0.55, 0.0, 1.0));
            double spruce = 0.07 + 0.49 * cold;
            double birch = 0.12 + 0.21 * (1.0 - cold) * (1.0 - dry);
            return pick < spruce ? Wood.SPRUCE : (pick < spruce + birch ? Wood.BIRCH : Wood.POPLAR);
        } else if (column.biome() == BiomeKind.TAIGA) {
            double mild = fade(Math.clamp((column.temperature() + 0.49) / 0.23, 0.0, 1.0));
            double moist = fade(Math.clamp((column.humidity() + 0.12) / 0.52, 0.0, 1.0));
            return pick < 0.025 + 0.32 * mild * moist ? Wood.BIRCH : Wood.SPRUCE;
        } else {
            return profile.choose(random >>> 24);
        }
    }

    private static Size forestSize(double age, double oldShare, long random, boolean v4) {
        if (age < 0.18) {
            return Size.SMALL;
        } else if (age < 0.4) {
            return Size.MEDIUM_SMALL;
        } else if (age < 0.65) {
            return Size.MEDIUM;
        } else {
            return age >= 0.88 && oldShare > 0.0 && unit(TreeShapes.mix(random + 21L), v4) < 0.18 * oldShare ? Size.LARGE : Size.MEDIUM_LARGE;
        }
    }

    private static ForestDecorator.Plant willow(
        TerrainEngine terrain, TerrainEngine.Column column, int x, int z, double density, int scale, long random, double shoreReach
    ) {
        String biome = column.biome().key();
        if (!(shoreReach <= 0.0)
            && !(density <= 0.0)
            && !(column.riverInfluence() <= 0.0)
            && column.waterLevel() <= column.height()
            && !column.lake()
            && column.height() <= 600
            && !(column.slope() > 0.55)
            && !(column.temperature() < -0.53)
            && !(column.humidity() < -0.52)
            && WILLOW_HABITATS.contains(biome)) {
            int maxDist = Math.clamp(Math.round(5.0 * shoreReach), 2, 24);
            RiverBankTarget riverTarget = distanceToRiverWater(terrain, x, z, column.height(), maxDist);
            if (riverTarget == null) {
                return null;
            }
            int riverDist = riverTarget.dist();

            double proximity = 1.0 - (double)riverDist / (maxDist + 1);
            double bank = (0.1 + 0.24 * proximity) * (1.0 - 0.62 * column.slope());
            if (terrain.settings().riverReworkEnabled()) {
                double riparian = terrain.settings().option(WorldOption.RIVER_RIPARIAN_DENSITY);
                bank *= RegionalTrees.riparianBoost(terrain.seed(), x, z, column, riparian);
            }

            boolean v4 = terrain.settings().isV4OrLater();
            if (unit(TreeShapes.mix(random), v4) >= plantingProbability(bank, density)) {
                return null;
            }

            int size = index(random >>> 24, 100);
            Size age = size < 24 ? Size.SMALL : (size < 52 ? Size.MEDIUM_SMALL : (size < 78 ? Size.MEDIUM : (size < 94 ? Size.MEDIUM_LARGE : Size.LARGE)));
            ForestDecorator.WillowTemplate template = new ForestDecorator.WillowTemplate(age, biome.hashCode(), index(random >>> 33, 30), scale, v4);
            Voxel[] shape = willowShape(template);
            if (!v4) {
                return new ForestDecorator.Plant(Wood.OAK, 0, shape);
            }
            // Lean willow trunk & weeping curtains directly toward the detected river water (headland >= 1.5 guarantees alignRotation)!
            return new ForestDecorator.Plant(Wood.OAK, 0, shape, 0.0, 0.0, 0.0, 2.0, riverTarget.dirX(), riverTarget.dirZ());
        } else {
            return null;
        }
    }

    private record RiverBankTarget(int dist, double dirX, double dirZ) {
    }

    private static Voxel[] willowShape(ForestDecorator.WillowTemplate template) {
        int hash = template.hashCode();
        int slot = (hash ^ hash >>> 16) & 511;
        java.lang.ref.SoftReference<ForestDecorator.CachedWillow> ref = WILLOWS.get(slot);
        ForestDecorator.CachedWillow cached = ref == null ? null : ref.get();
        if (cached != null && cached.template().equals(template)) {
            return cached.shape();
        }

        Voxel[] shape = template.make();
        WILLOWS.set(slot, new java.lang.ref.SoftReference<>(new ForestDecorator.CachedWillow(template, shape)));
        return shape;
    }

    private static RiverBankTarget distanceToRiverWater(TerrainEngine terrain, int x, int z, int bankHeight, int maxDist) {
        int step = maxDist <= 8 ? 2 : 3;

        for (int dist = 2; dist <= maxDist; dist += step) {
            for (int[] dir : WILLOW_BANK_DIRS) {
                int dx = dir[0] * dist;
                int dz = dir[1] * dist;
                if (dir[0] != 0 && dir[1] != 0) {
                    dx = (int)Math.round(dir[0] * dist * 0.707107);
                    dz = (int)Math.round(dir[1] * dist * 0.707107);
                }

                TerrainEngine.Column probe = terrain.sample(x + dx, z + dz);
                if (probe.river()
                    && !probe.lake()
                    && probe.waterLevel() > probe.height()
                    && bankHeight <= probe.waterLevel() + 4
                    && bankHeight >= probe.waterLevel()) {
                    double invLen = 1.0 / Math.max(1.0E-4, Math.hypot(dx, dz));
                    return new RiverBankTarget(dist, dx * invLen, dz * invLen);
                }
            }
        }

        return null;
    }

    private static double plantingProbability(double base, double density) {
        return -Math.expm1(-base * density);
    }

    static Site site(String biome) {
        ForestDecorator.Profile profile = FORESTS.get(biome);
        return profile == null ? Site.TEMPERATE : profile.site();
    }

    static BlockState state(Wood wood, int rotation, int foliage, Voxel voxel, BlockState previous) {
        if (voxel.material() == Material.LEAVES) {
            return LEAVES[wood.ordinal() * 3 + foliage][voxel.distance()];
        }

        if (voxel.material() == Material.ROOT) {
            return previous.is(Blocks.WATER) ? waterlog(ROOT, previous) : WoodParts.bark(wood, Axis.Y);
        }

        int quarterTurn = rotation & 1;

        Axis axis = switch (voxel.material()) {
            case LOG_X, BARK_X -> quarterTurn == 0 ? Axis.X : Axis.Z;
            case LOG_Z, BARK_Z -> quarterTurn == 0 ? Axis.Z : Axis.X;
            default -> Axis.Y;
        };
        Girth girth = voxel.girthEnum();
        if (girth != Girth.W10) {
            Width width = switch (girth) {
                case W05 -> Width.THIN;
                case W075 -> Width.SMALL;
                case W125 -> Width.LARGE;
                case W15 -> Width.WIDE;
                default -> throw new IllegalStateException(girth.name());
            };
            BlockState log = SizedWoodParts.barkLog(wood, width, axis);
            return BranchLog.withConnections(log, voxel.connections() & 63, rotation);
        } else {
            if (voxel.part() != Part.FULL) {
                return waterlog(WoodParts.state(wood, rotation, voxel.part()), previous);
            }

            int species = wood.ordinal();

            return switch (voxel.material()) {
                case LOG_X -> LOGS[species][quarterTurn * 2];
                case BARK_X, BARK_Z, BARK_Y -> WoodParts.bark(wood, axis);
                case LOG_Z -> LOGS[species][2 - quarterTurn * 2];
                case LOG_Y -> LOGS[species][1];
                default -> throw new IllegalStateException(voxel.material().name());
            };
        }
    }

    public static void placeStudioTree(WorldGenLevel level, ChunkAccess chunk, BlockPos origin, String speciesId, int ageIndex, int row) {
        if ("windbroken".equals(speciesId)) {
            WindBrokenTreeDecorator.placeStudioSample(level, chunk, origin, ageIndex, row);
            return;
        }
        Size[] sizes = Size.values();
        Size age = sizes[Math.clamp(ageIndex, 0, sizes.length - 1)];
        int variant = Math.floorMod(row * 7 + ageIndex * 3, 30);
        int foliage = 0;
        Wood wood;
        Voxel[] shape;
        if ("willow".equals(speciesId)) {
            wood = Wood.OAK;
            shape = TreeShapes.willow(age, "swamp".hashCode(), variant, 16, true);
        } else {
            wood = studioWood(speciesId);
            if (wood == null) {
                return;
            }
            Site site = switch (wood) {
                case DARK_OAK, PALE_OAK -> Site.ANCIENT;
                case SPRUCE -> age == Size.LARGE ? Site.ANCIENT : Site.TEMPERATE;
                case JUNGLE -> Site.TROPICAL;
                case ACACIA -> Site.OPEN;
                case MANGROVE, ALDER -> Site.FLOODPLAIN;
                case CHERRY, LARCH -> Site.ALPINE;
                default -> Site.TEMPERATE;
            };
            boolean mega = (wood == Wood.JUNGLE || wood == Wood.DARK_OAK || wood == Wood.PALE_OAK) && age == Size.LARGE;
            boolean silhouettes = TreeShapes.supportsSilhouette(wood, site, age);
            shape = TreeShapes.create(wood, site, age, speciesId.hashCode(), variant, mega, silhouettes, true);
            if (wood == Wood.POPLAR) {
                foliage = Math.floorMod(row, 3);
            }
        }

        int minX = chunk != null ? chunk.getPos().getMinBlockX() : Integer.MIN_VALUE;
        int maxX = chunk != null ? minX + 15 : Integer.MAX_VALUE;
        int minZ = chunk != null ? chunk.getPos().getMinBlockZ() : Integer.MIN_VALUE;
        int maxZ = chunk != null ? minZ + 15 : Integer.MAX_VALUE;
        MutableBlockPos pos = new MutableBlockPos();
        long floweringSeed = TreeShapes.mix(speciesId.hashCode() ^ row * -7046029254386353131L ^ ageIndex * -4658895280553007687L);

        for (Voxel voxel : shape) {
            int bx = origin.getX() + voxel.x();
            int by = origin.getY() + voxel.y();
            int bz = origin.getZ() + voxel.z();
            if (bx >= minX && bx <= maxX && bz >= minZ && bz <= maxZ && !level.isOutsideBuildHeight(by)) {
                pos.set(bx, by, bz);
                BlockState previous = chunk != null ? chunk.getBlockState(pos) : level.getBlockState(pos);
                int leafColor = foliage;
                if (wood == Wood.AZALEA && voxel.material() == Material.LEAVES) {
                    long bits = TreeShapes.mix(floweringSeed ^ bx * 341873128712L ^ bz * 132897987541L ^ by * 3039394381L);
                    leafColor = (bits & 7L) < 3L ? 1 : 0;
                }

                BlockState next = state(wood, 0, leafColor, voxel, previous);
                if (chunk != null) {
                    chunk.setBlockState(pos, next);
                } else {
                    level.setBlock(pos, next, 18);
                }
            }
        }

        if (chunk == null && wood != Wood.MANGROVE && wood != Wood.BIRCH && wood != Wood.POPLAR) {
            drapeRootsOnLevel(level, wood, origin);
        }
    }

    public static void placeCustomTree(
        WorldGenLevel level, ChunkAccess chunk, BlockPos origin, String speciesId, String biomeKey, int ageIndex, int variant, int rotation
    ) {
        Wood wood = studioWood(speciesId);
        if (wood != null) {
            Size[] sizes = Size.values();
            Size age = sizes[Math.clamp(ageIndex, 0, sizes.length - 1)];
            Site site = site(biomeKey);
            int clampedVariant = Math.floorMod(variant, 30);
            int rot = rotation & 3;
            ForestDecorator.Template template = new ForestDecorator.Template(wood, site, age, biomeKey.hashCode(), clampedVariant, true);
            Voxel[] shape = template.legacy();
            int minX = chunk != null ? chunk.getPos().getMinBlockX() : Integer.MIN_VALUE;
            int maxX = chunk != null ? minX + 15 : Integer.MAX_VALUE;
            int minZ = chunk != null ? chunk.getPos().getMinBlockZ() : Integer.MIN_VALUE;
            int maxZ = chunk != null ? minZ + 15 : Integer.MAX_VALUE;
            int minY = chunk != null ? chunk.getMinY() + 1 : level.getMinY() + 1;
            int maxY = chunk != null ? chunk.getMaxY() - 2 : level.getMaxY() - 2;
            int foliage = wood == Wood.POPLAR ? Math.floorMod(clampedVariant, 3) : 0;
            long floweringSeed = TreeShapes.mix(speciesId.hashCode() ^ clampedVariant * -7046029254386353131L);
            MutableBlockPos pos = new MutableBlockPos();

            for (Voxel voxel : shape) {
                int bx = origin.getX() + rotateX(voxel.x(), voxel.z(), rot);
                int by = origin.getY() + voxel.y();
                int bz = origin.getZ() + rotateZ(voxel.x(), voxel.z(), rot);
                if (bx >= minX && bx <= maxX && bz >= minZ && bz <= maxZ && by >= minY && by <= maxY) {
                    pos.set(bx, by, bz);
                    if (chunk != null || level.ensureCanWrite(pos)) {
                        BlockState previous = chunk != null ? chunk.getBlockState(pos) : level.getBlockState(pos);
                        if (previous.isAir()
                            || previous.is(BlockTags.LEAVES)
                            || previous.is(BlockTags.REPLACEABLE)
                            || previous.is(Blocks.SNOW)
                            || wood == Wood.MANGROVE && previous.is(Blocks.WATER)) {
                            int leafColor = foliage;
                            if (wood == Wood.AZALEA && voxel.material() == Material.LEAVES) {
                                long bits = TreeShapes.mix(floweringSeed ^ bx * 341873128712L ^ bz * 132897987541L ^ by * 3039394381L);
                                leafColor = (bits & 7L) < 3L ? 1 : 0;
                            }

                            BlockState next = state(wood, rot, leafColor, voxel, previous);
                            if (chunk != null) {
                                chunk.setBlockState(pos, next);
                            } else {
                                level.setBlock(pos, next, 18);
                            }
                        }
                    }
                }
            }

            if (chunk == null && wood != Wood.MANGROVE && wood != Wood.BIRCH && wood != Wood.POPLAR) {
                drapeRootsOnLevel(level, wood, origin);
            }
        }
    }

    public static void drapeRootsOnLevel(WorldGenLevel level, Wood wood, BlockPos origin) {
        int flags = 18;
        MutableBlockPos pos = new MutableBlockPos();

        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                if (level.isOutsideBuildHeight(origin.getY())) {
                    continue;
                }
                pos.set(origin.getX() + dx, origin.getY(), origin.getZ() + dz);
                if (!level.ensureCanWrite(pos)) {
                    continue;
                }
                BlockState atBase = level.getBlockState(pos);
                if (atBase.is(BlockTags.LOGS) || SizedWoodParts.isSizedLog(atBase)) {
                    for (int dy = 1; dy <= 10; dy++) {
                        int py = origin.getY() - dy;
                        if (level.isOutsideBuildHeight(py)) {
                            break;
                        }
                        pos.set(origin.getX() + dx, py, origin.getZ() + dz);
                        if (!level.ensureCanWrite(pos)) {
                            break;
                        }
                        BlockState below = level.getBlockState(pos);
                        if (!below.isAir() && !below.is(Blocks.WATER) && !below.is(BlockTags.LEAVES)) {
                            break;
                        }

                        level.setBlock(pos, WoodParts.bark(wood, Axis.Y), flags);
                    }
                }
            }
        }

        for (Direction dir : Plane.HORIZONTAL) {
            int dx = dir.getStepX();
            int dz = dir.getStepZ();
            int curX = origin.getX() + dx;
            int curZ = origin.getZ() + dz;

            int curY = origin.getY();
            if (level.isOutsideBuildHeight(curY)) {
                continue;
            }
            for (int scan = 0; scan < 3; scan++) {
                pos.set(curX, curY, curZ);
                if (!level.ensureCanWrite(pos) || !isTrunkOrRoot(level.getBlockState(pos))) {
                    break;
                }
                curX += dx;
                curZ += dz;
            }

            Direction wallFace = dir.getOpposite();

            for (int step = 0; step < 3; step++) {
                if (level.isOutsideBuildHeight(curY) || !level.ensureCanWrite(pos.set(curX, curY, curZ))) {
                    break;
                }
                int groundY = findSolidGround(level, curX, curY + 1, curZ, 12);
                if (groundY == Integer.MIN_VALUE) {
                    break;
                }

                int drop = curY - 1 - groundY;
                if (drop <= 0) {
                    curX += dx;
                    curZ += dz;
                } else {
                    int maxDrop = Math.min(drop, 10);
                    int actualDrop = 0;

                    for (int dy = 1; dy <= maxDrop; actualDrop = dy++) {
                        int by = curY - dy;
                        if (level.isOutsideBuildHeight(by)) {
                            break;
                        }
                        pos.set(curX - dx, by, curZ - dz);
                        if (!level.ensureCanWrite(pos)) {
                            break;
                        }
                        BlockState wallBehind = level.getBlockState(pos);
                        if (wallBehind.isAir() || wallBehind.is(Blocks.WATER)) {
                            break;
                        }
                    }

                    for (int dy = 1; dy <= actualDrop; dy++) {
                        int by = curY - dy;
                        if (level.isOutsideBuildHeight(by)) {
                            break;
                        }
                        pos.set(curX, by, curZ);
                        if (!level.ensureCanWrite(pos)) {
                            break;
                        }
                        BlockState prev = level.getBlockState(pos);
                        if (prev.isAir() || prev.is(Blocks.WATER)) {
                            boolean atFoot = dy == actualDrop && actualDrop == drop;
                            BlockState rootPart = atFoot
                                ? WoodParts.state(wood, 0, Part.stair(false, toTreeFacing(wallFace)))
                                : WoodParts.verticalSlab(wood, wallFace);
                            level.setBlock(pos, waterlog(rootPart, prev), flags);
                        }
                    }

                    curY -= actualDrop;
                    curX += dx;
                    curZ += dz;
                }
            }
        }
    }

    private static Facing toTreeFacing(Direction dir) {
        return switch (dir) {
            case EAST -> Facing.EAST;
            case SOUTH -> Facing.SOUTH;
            case WEST -> Facing.WEST;
            default -> Facing.NORTH;
        };
    }

    private static boolean isTrunkOrRoot(BlockState state) {
        return state.is(BlockTags.LOGS) || SizedWoodParts.isSizedLog(state);
    }

    private static int findSolidGround(WorldGenLevel level, int x, int startY, int z, int maxDepth) {
        MutableBlockPos pos = new MutableBlockPos();

        for (int dy = 0; dy <= maxDepth; dy++) {
            int y = startY - dy;
            if (level.isOutsideBuildHeight(y)) {
                return Integer.MIN_VALUE;
            }

            BlockState state = level.getBlockState(pos.set(x, y, z));
            if (!state.isAir() && !state.is(Blocks.WATER) && !state.is(BlockTags.LEAVES) && !(state.getBlock() instanceof VerticalBarkSlab)) {
                return y;
            }
        }

        return Integer.MIN_VALUE;
    }

    private static Wood studioWood(String id) {
        return switch (id) {
            case "oak" -> Wood.OAK;
            case "birch" -> Wood.BIRCH;
            case "spruce" -> Wood.SPRUCE;
            case "jungle" -> Wood.JUNGLE;
            case "acacia" -> Wood.ACACIA;
            case "dark_oak" -> Wood.DARK_OAK;
            case "mangrove" -> Wood.MANGROVE;
            case "cherry" -> Wood.CHERRY;
            case "pale_oak" -> Wood.PALE_OAK;
            case "poplar" -> Wood.POPLAR;
            case "azalea" -> Wood.AZALEA;
            case "alder" -> Wood.ALDER;
            case "larch" -> Wood.LARCH;
            default -> null;
        };
    }

    private static BlockState waterlog(BlockState part, BlockState previous) {
        return previous.is(Blocks.WATER) && previous.getFluidState().isSource() && part.hasProperty(BlockStateProperties.WATERLOGGED)
            ? (BlockState)part.setValue(BlockStateProperties.WATERLOGGED, true) : part;
    }

    private static void states(Wood wood, BlockState log, BlockState leaves) {
        LOGS[wood.ordinal()][0] = (BlockState)log.setValue(BlockStateProperties.AXIS, Axis.X);
        LOGS[wood.ordinal()][1] = (BlockState)log.setValue(BlockStateProperties.AXIS, Axis.Y);
        LOGS[wood.ordinal()][2] = (BlockState)log.setValue(BlockStateProperties.AXIS, Axis.Z);
        leafStates(wood, 0, leaves);
    }

    private static void leafStates(Wood wood, int foliage, BlockState leaves) {
        for (int distance = 1; distance <= 6; distance++) {
            LEAVES[wood.ordinal() * 3 + foliage][distance] = (BlockState)leaves.setValue(BlockStateProperties.DISTANCE, distance);
        }

        LEAVES[wood.ordinal() * 3 + foliage][7] = (BlockState)((BlockState)leaves.setValue(BlockStateProperties.DISTANCE, 6))
            .setValue(BlockStateProperties.PERSISTENT, true);
    }

    static int rotateX(int x, int z, int rotation) {
        return switch (rotation) {
            case 1 -> -z;
            case 2 -> -x;
            case 3 -> z;
            default -> x;
        };
    }

    static int rotateZ(int x, int z, int rotation) {
        return switch (rotation) {
            case 1 -> x;
            case 2 -> -z;
            case 3 -> -x;
            default -> z;
        };
    }

    private static int index(long value, int bound) {
        return (int)Long.remainderUnsigned(value, bound);
    }

    private static double vegetationCover(long seed, int x, int z, int patchScale, double gaps) {
        return NaturalTransitions.vegetationCover(seed, x, z, patchScale, gaps);
    }

    private static double noise(long seed, int x, int z, int scale, boolean v4) {
        int gridX = Math.floorDiv(x, scale);
        int gridZ = Math.floorDiv(z, scale);
        double u = fade((double)Math.floorMod(x, scale) / scale);
        double v = fade((double)Math.floorMod(z, scale) / scale);
        double near = mix(unit(coordinateHash(seed, gridX, gridZ), v4), unit(coordinateHash(seed, gridX + 1, gridZ), v4), u);
        double far = mix(unit(coordinateHash(seed, gridX, gridZ + 1), v4), unit(coordinateHash(seed, gridX + 1, gridZ + 1), v4), u);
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

    private static double unit(long bits, boolean v4) {
        return v4 ? TerrainNoise.unit(bits) : (bits >>> 11) * 1.110223E-16F;
    }

    private static long coordinateHash(long seed, int x, int z) {
        return TreeShapes.mix(seed ^ x * 341873128712L ^ z * 132897987541L ^ 5874168249939762173L);
    }

    static {
        states(Wood.OAK, Blocks.OAK_LOG.defaultBlockState(), Blocks.OAK_LEAVES.defaultBlockState());
        states(Wood.BIRCH, Blocks.BIRCH_LOG.defaultBlockState(), Blocks.BIRCH_LEAVES.defaultBlockState());
        states(Wood.SPRUCE, Blocks.SPRUCE_LOG.defaultBlockState(), Blocks.SPRUCE_LEAVES.defaultBlockState());
        states(Wood.JUNGLE, Blocks.JUNGLE_LOG.defaultBlockState(), Blocks.JUNGLE_LEAVES.defaultBlockState());
        states(Wood.ACACIA, Blocks.ACACIA_LOG.defaultBlockState(), Blocks.ACACIA_LEAVES.defaultBlockState());
        states(Wood.DARK_OAK, Blocks.DARK_OAK_LOG.defaultBlockState(), Blocks.DARK_OAK_LEAVES.defaultBlockState());
        states(Wood.MANGROVE, Blocks.MANGROVE_LOG.defaultBlockState(), Blocks.MANGROVE_LEAVES.defaultBlockState());
        states(Wood.CHERRY, Blocks.CHERRY_LOG.defaultBlockState(), Blocks.CHERRY_LEAVES.defaultBlockState());
        states(Wood.PALE_OAK, Blocks.PALE_OAK_LOG.defaultBlockState(), Blocks.PALE_OAK_LEAVES.defaultBlockState());
        states(Wood.POPLAR, Blocks.POPLAR_LOG.defaultBlockState(), Blocks.ORANGE_POPLAR_LEAVES.defaultBlockState());
        leafStates(Wood.POPLAR, 1, Blocks.RED_POPLAR_LEAVES.defaultBlockState());
        leafStates(Wood.POPLAR, 2, Blocks.YELLOW_POPLAR_LEAVES.defaultBlockState());
        states(Wood.ALDER, Blocks.DARK_OAK_LOG.defaultBlockState(), Blocks.DARK_OAK_LEAVES.defaultBlockState());
        states(Wood.LARCH, Blocks.SPRUCE_LOG.defaultBlockState(), Blocks.SPRUCE_LEAVES.defaultBlockState());
        states(Wood.AZALEA, Blocks.OAK_LOG.defaultBlockState(), Blocks.AZALEA_LEAVES.defaultBlockState());
        leafStates(Wood.AZALEA, 1, Blocks.FLOWERING_AZALEA_LEAVES.defaultBlockState());
    }

    private record CachedTree(ForestDecorator.Template template, Voxel[] shape) {
    }

    private record CachedWillow(ForestDecorator.WillowTemplate template, Voxel[] shape) {
    }

    private static final class ForestGrowth {
        private final TerrainEngine terrain;
        private final double width;
        private final boolean edgeCrowns;
        private final boolean silhouettes;
        private final boolean woodlandMix;
        private final boolean waterWindTraces;
        private final int patchScale;
        private final double edge;
        private final double gaps;
        private final double gapsOption;
        private final double edgeWidthOption;
        private final double agePower;
        private final double oldShare;

        ForestGrowth(TerrainEngine terrain) {
            this.terrain = terrain;
            TerrainSettings settings = terrain.settings();
            this.width = Math.max(12.0, settings.landscape().forestMaturityDistance());
            this.edgeCrowns = settings.edgeCrownsEnabled();
            this.silhouettes = settings.treeSilhouettesEnabled();
            this.woodlandMix = settings.woodlandMixEnabled();
            this.waterWindTraces = settings.waterWindTracesEnabled();
            this.patchScale = NaturalTransitions.forestPatchScale(terrain);
            this.edgeWidthOption = Math.clamp(settings.option(WorldOption.FOREST_EDGE_WIDTH), 0.0, 4.0);
            this.edge = NaturalTransitions.forestEdgeThreshold(terrain);
            this.gapsOption = Math.clamp(settings.option(WorldOption.FOREST_GAPS), 0.0, 3.75);
            this.gaps = NaturalTransitions.forestGaps(terrain);
            this.agePower = Math.clamp(settings.option(WorldOption.FOREST_AGE_POWER), 0.08, 12.0);
            this.oldShare = Math.clamp(settings.option(WorldOption.FOREST_OLD_SHARE), 0.0, 4.0);
        }

        double gradientX(long seed, int x, int z) {
            return (this.cover(seed, x + 12, z) - this.cover(seed, x - 12, z)) / 24.0;
        }

        double gradientZ(long seed, int x, int z) {
            return (this.cover(seed, x, z + 12) - this.cover(seed, x, z - 12)) / 24.0;
        }

        double age(int x, int z, double cover, boolean woodland, double dx, double dz) {
            double distance = Math.max(0.0, cover - this.edge) / (0.00115 + 0.78 * Math.hypot(dx, dz));
            double depth = woodland ? this.distanceToHabitatEdge(x, z, Math.min(distance, this.width)) : distance;
            return Math.pow(Math.min(1.0, depth / this.width), this.agePower);
        }

        private double cover(long seed, int x, int z) {
            return ForestDecorator.vegetationCover(seed, x, z, this.patchScale, this.gaps);
        }

        private double distanceToHabitatEdge(int x, int z, double reach) {
            int[] var5 = ForestDecorator.HABITAT_RADII;
            int var6 = var5.length;
            int var7 = 0;

            while (var7 < var6) {
                int radius = var5[var7];
                double estimate = radius * 0.72;
                if (!(estimate >= reach)) {
                    int diagonal = (int)Math.round(radius * 0.707107);
                    if (this.wooded(x + radius, z)
                        && this.wooded(x - radius, z)
                        && this.wooded(x, z + radius)
                        && this.wooded(x, z - radius)
                        && this.wooded(x + diagonal, z + diagonal)
                        && this.wooded(x - diagonal, z + diagonal)
                        && this.wooded(x + diagonal, z - diagonal)
                        && this.wooded(x - diagonal, z - diagonal)) {
                        var7++;
                        continue;
                    }

                    return estimate;
                }
                break;
            }

            return reach;
        }

        private boolean wooded(int x, int z) {
            int gx = Math.floorDiv(x, 16);
            int gz = Math.floorDiv(z, 16);
            int cached = this.terrain.cachedHabitat(gx, gz);
            if (cached >= 0) {
                return cached != 0;
            }

            TerrainEngine.Column column = this.terrain.sample(gx * 16 + 8, gz * 16 + 8);
            ForestDecorator.Profile profile = ForestDecorator.FORESTS.get(column.biome().key());
            boolean result = profile != null && profile.density() >= 0.3 && column.waterLevel() <= column.height();
            this.terrain.cacheHabitat(gx, gz, result);
            return result;
        }
    }

    record Plant(Wood wood, int foliage, Voxel[] shape, double edge, double dx, double dz, double headland, double windX, double windZ) {
        Plant(Wood wood, int foliage, Voxel[] shape) {
            this(wood, foliage, shape, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0);
        }

        Plant(Wood wood, int foliage, Voxel[] shape, double edge, double dx, double dz) {
            this(wood, foliage, shape, edge, dx, dz, 0.0, 0.0, 0.0);
        }

        static boolean eligible(Wood wood, Site site, TerrainEngine.Column column, boolean woodland, double edge) {
            return woodland
                && edge > 0.0
                && site != Site.TROPICAL
                && site != Site.FLOODPLAIN
                && wood != Wood.MANGROVE
                && wood != Wood.JUNGLE
                && !column.river()
                && !column.lake()
                && column.waterLevel() <= column.height();
        }

        static boolean windEligible(Wood wood, Site site, TerrainEngine.Column column, boolean woodland, double headland) {
            return woodland
                && headland >= 0.25
                && site != Site.TROPICAL
                && site != Site.FLOODPLAIN
                && wood != Wood.MANGROVE
                && wood != Wood.JUNGLE
                && !column.river()
                && !column.lake()
                && column.waterLevel() <= column.height();
        }

        int rotation(long random) {
            int original = (int)(random >>> 62);
            if (this.headland >= 1.5) {
                return EdgeCrown.alignRotation(this.shape, original, this.windX, this.windZ);
            } else if (this.headland >= 0.25) {
                return EdgeCrown.rotation(this.shape, original, random, this.edge, this.dx, this.dz, this.headland, this.windX, this.windZ);
            } else {
                return this.edge > 0.0 ? EdgeCrown.rotation(this.shape, original, random, this.edge, this.dx, this.dz) : original;
            }
        }
    }

    private record Profile(Site site, double density, Wood... trees) {
        Wood choose(long random) {
            return this.trees[ForestDecorator.index(random, this.trees.length)];
        }
    }

    record Silhouette(ForestDecorator.Template template, Voxel[] shape, int height, int reach) {
        private static final AtomicReferenceArray<java.lang.ref.SoftReference<ForestDecorator.Silhouette>> CACHE = new AtomicReferenceArray<>(SHAPE_CACHE_SIZE);

        static ForestDecorator.Silhouette measure(ForestDecorator.Template template, Voxel[] shape) {
            int height = 0;
            int reach = 0;

            for (Voxel voxel : shape) {
                height = Math.max(height, voxel.y() + 1);
                reach = Math.max(reach, Math.max(Math.abs(voxel.x()), Math.abs(voxel.z())));
            }

            return new ForestDecorator.Silhouette(template, shape, height, reach);
        }

        boolean fits(int trunkY, int maxYExclusive) {
            return this.height > 0 && this.reach <= 28 && this.height <= maxYExclusive - trunkY;
        }
    }

    record Template(Wood wood, Site site, Size size, int biome, int variant, boolean v4Upgrades) {
        private static final AtomicReferenceArray<java.lang.ref.SoftReference<ForestDecorator.CachedTree>> SHAPES = new AtomicReferenceArray<>(SHAPE_CACHE_SIZE);

        Template(Wood wood, Site site, Size size, int biome, int variant) {
            this(wood, site, size, biome, variant, false);
        }

        private int slot() {
            int hash = this.hashCode();
            return (hash ^ hash >>> 16) & SHAPE_CACHE_MASK;
        }

        private ForestDecorator.Silhouette v4Silhouette() {
            int slot = this.slot();
            java.lang.ref.SoftReference<ForestDecorator.Silhouette> ref = ForestDecorator.Silhouette.CACHE.get(slot);
            ForestDecorator.Silhouette cached = ref == null ? null : ref.get();
            if (cached == null || !cached.template().equals(this)) {
                cached = ForestDecorator.Silhouette.measure(this, TreeShapes.create(this.wood, this.site, this.size, this.biome, this.variant, false, false, true));
                ForestDecorator.Silhouette.CACHE.set(slot, new java.lang.ref.SoftReference<>(cached));
            }
            return cached;
        }

        Voxel[] legacy() {
            if (this.v4Upgrades) {
                return this.v4Silhouette().shape();
            }
            int slot = this.slot();
            java.lang.ref.SoftReference<ForestDecorator.CachedTree> ref = SHAPES.get(slot);
            ForestDecorator.CachedTree cached = ref == null ? null : ref.get();
            if (cached != null && cached.template().equals(this)) {
                return cached.shape();
            }

            Voxel[] shape = TreeShapes.create(this.wood, this.site, this.size, this.biome, this.variant, false, false, false);
            SHAPES.set(slot, new java.lang.ref.SoftReference<>(new ForestDecorator.CachedTree(this, shape)));
            return shape;
        }

        Voxel[] wild(BiomeKind habitat, boolean enabled, int trunkY, int maxYExclusive) {
            if (this.v4Upgrades) {
                boolean bamboo = habitat == BiomeKind.BAMBOO_JUNGLE;
                if (enabled && this.wood == Wood.JUNGLE && this.site == Site.TROPICAL && (bamboo || habitat == BiomeKind.JUNGLE)) {
                    Size[] sizes = Size.values();
                    for (int ord = this.size.ordinal(); ord >= 0; ord--) {
                        Size sz = sizes[ord];
                        ForestDecorator.Template step = sz == this.size
                            ? this
                            : new ForestDecorator.Template(this.wood, this.site, sz, this.biome, this.variant, true);
                        int slot = ((bamboo ? ForestDecorator.Template.JungleCache.AGES : 0) + sz.ordinal()) * 30 + this.variant;
                        java.lang.ref.SoftReference<ForestDecorator.Silhouette> ref = ForestDecorator.Template.JungleCache.TREES.get(slot);
                        ForestDecorator.Silhouette candidate = ref == null ? null : ref.get();
                        if (candidate == null || !candidate.template().equals(step)) {
                            candidate = ForestDecorator.Silhouette.measure(step, TreeShapes.rainforest(sz, this.biome, this.variant, bamboo, true));
                            ForestDecorator.Template.JungleCache.TREES.set(slot, new java.lang.ref.SoftReference<>(candidate));
                        }
                        if (candidate.fits(trunkY, maxYExclusive)) {
                            return candidate.shape();
                        }
                    }
                    return null;
                }
                return this.silhouette(trunkY, maxYExclusive);
            }

            if (!enabled) {
                return this.legacy();
            }

            boolean bamboo = habitat == BiomeKind.BAMBOO_JUNGLE;
            if (this.wood == Wood.JUNGLE && this.site == Site.TROPICAL && (bamboo || habitat == BiomeKind.JUNGLE)) {
                int slot = ((bamboo ? ForestDecorator.Template.JungleCache.AGES : 0) + this.size.ordinal()) * 30 + this.variant;
                java.lang.ref.SoftReference<ForestDecorator.Silhouette> ref = ForestDecorator.Template.JungleCache.TREES.get(slot);
                ForestDecorator.Silhouette candidate = ref == null ? null : ref.get();
                if (candidate == null || !candidate.template().equals(this)) {
                    candidate = ForestDecorator.Silhouette.measure(this, TreeShapes.rainforest(this.size, this.biome, this.variant, bamboo, false));
                    ForestDecorator.Template.JungleCache.TREES.set(slot, new java.lang.ref.SoftReference<>(candidate));
                }

                return candidate.fits(trunkY, maxYExclusive) ? candidate.shape() : this.legacy();
            } else {
                return this.silhouette(trunkY, maxYExclusive);
            }
        }

        Voxel[] silhouette(int trunkY, int maxYExclusive) {
            if (this.v4Upgrades) {
                Size[] sizes = Size.values();
                for (int ord = this.size.ordinal(); ord >= 0; ord--) {
                    Size sz = sizes[ord];
                    ForestDecorator.Template step = sz == this.size
                        ? this
                        : new ForestDecorator.Template(this.wood, this.site, sz, this.biome, this.variant, true);
                    ForestDecorator.Silhouette candidate = step.v4Silhouette();
                    if (candidate.fits(trunkY, maxYExclusive)) {
                        return candidate.shape();
                    }
                }
                return null;
            }

            if (!TreeShapes.supportsSilhouette(this.wood, this.site, this.size)) {
                return this.legacy();
            }

            ForestDecorator.Silhouette candidate = this.bounded(trunkY, maxYExclusive);
            return candidate == null ? this.legacy() : candidate.shape();
        }

        ForestDecorator.Silhouette substitute(Wood alternative, int trunkY, int maxYExclusive) {
            return alternative != Wood.ALDER && alternative != Wood.LARCH
                ? null
                : new ForestDecorator.Template(alternative, this.site, this.size, this.biome, this.variant, this.v4Upgrades).bounded(trunkY, maxYExclusive);
        }

        private ForestDecorator.Silhouette bounded(int trunkY, int maxYExclusive) {
            if (this.v4Upgrades) {
                ForestDecorator.Silhouette cached = this.v4Silhouette();
                return cached.fits(trunkY, maxYExclusive) ? cached : null;
            }
            int slot = this.slot();
            java.lang.ref.SoftReference<ForestDecorator.Silhouette> ref = ForestDecorator.Silhouette.CACHE.get(slot);
            ForestDecorator.Silhouette cached = ref == null ? null : ref.get();
            if (cached == null || !cached.template().equals(this)) {
                cached = ForestDecorator.Silhouette.measure(this, TreeShapes.create(this.wood, this.site, this.size, this.biome, this.variant, false, true, false));
                ForestDecorator.Silhouette.CACHE.set(slot, new java.lang.ref.SoftReference<>(cached));
            }

            return cached.fits(trunkY, maxYExclusive) ? cached : null;
        }

        private static final class JungleCache {
            static final int AGES = Size.values().length;
            static final AtomicReferenceArray<java.lang.ref.SoftReference<ForestDecorator.Silhouette>> TREES = new AtomicReferenceArray<>(2 * AGES * 30);
        }
    }

    private record WillowTemplate(Size age, int biome, int variant, int size, boolean v4Upgrades) {
        Voxel[] make() {
            return TreeShapes.willow(this.age, this.biome, this.variant, this.size, this.v4Upgrades);
        }
    }
}
