package dev.stratafront.compat.sgvk;

import dev.stratafront.terrain.BiomeKind;
import dev.stratafront.terrain.MarineHabitat;
import dev.stratafront.terrain.TerrainEngine;
import dev.stratafront.terrain.TerrainNoise;
import dev.stratafront.world.LakePlantDecorator;
import dev.stratafront.world.MeadowFlowers;
import dev.stratafront.world.RegionalGroundCover;
import dev.stratafront.world.RegionalPlants;
import dev.stratafront.world.RiverBankHabitat;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;

/**
 * Full deterministic vegetation, grass, regional flora, wetland, riparian, marine, and snow cover
 * sampler for SGVK LOD tiles.
 *
 * <p>Combines every StrataFront flora pass ({@link RegionalGroundCover}, {@link MeadowFlowers},
 * {@link LakePlantDecorator}, {@link RiverBankHabitat}, {@link RegionalPlants} marine flora)
 * with biome-faithful grass/fern/savanna-tall-grass/cactus/seagrass/kelp cover when
 * {@link RegionalGroundCover} yields {@code KEEP}, so LOD grass and vegetation match real chunks
 * seamlessly with zero bald plains or missing regional plants.</p>
 */
public final class StrataSgvkVegetationSampler {
    private static final Set<Block> TERRACOTTA_BLOCKS = buildTerracottaBlocks();

    private static Set<Block> buildTerracottaBlocks() {
        Set<Block> blocks = Collections.newSetFromMap(new IdentityHashMap<>(24));
        blocks.add(Blocks.TERRACOTTA);
        for (DyeColor color : DyeColor.values()) {
            blocks.add(Blocks.DYED_TERRACOTTA.pick(color));
        }
        return blocks;
    }

    private static final BlockState SHORT_GRASS = Blocks.SHORT_GRASS.defaultBlockState();
    private static final BlockState TALL_GRASS_LOWER = Blocks.TALL_GRASS.defaultBlockState()
        .setValue(BlockStateProperties.DOUBLE_BLOCK_HALF, DoubleBlockHalf.LOWER);
    private static final BlockState TALL_GRASS_UPPER = Blocks.TALL_GRASS.defaultBlockState()
        .setValue(BlockStateProperties.DOUBLE_BLOCK_HALF, DoubleBlockHalf.UPPER);
    private static final BlockState FERN = Blocks.FERN.defaultBlockState();
    private static final BlockState LARGE_FERN_LOWER = Blocks.LARGE_FERN.defaultBlockState()
        .setValue(BlockStateProperties.DOUBLE_BLOCK_HALF, DoubleBlockHalf.LOWER);
    private static final BlockState LARGE_FERN_UPPER = Blocks.LARGE_FERN.defaultBlockState()
        .setValue(BlockStateProperties.DOUBLE_BLOCK_HALF, DoubleBlockHalf.UPPER);
    private static final BlockState SHORT_DRY_GRASS = Blocks.SHORT_DRY_GRASS.defaultBlockState();
    private static final BlockState DEAD_BUSH = Blocks.DEAD_BUSH.defaultBlockState();
    private static final BlockState CACTUS = Blocks.CACTUS.defaultBlockState();
    private static final BlockState SEAGRASS = Blocks.SEAGRASS.defaultBlockState();
    private static final BlockState TALL_SEAGRASS_LOWER = Blocks.TALL_SEAGRASS.defaultBlockState()
        .setValue(BlockStateProperties.DOUBLE_BLOCK_HALF, DoubleBlockHalf.LOWER);
    private static final BlockState TALL_SEAGRASS_UPPER = Blocks.TALL_SEAGRASS.defaultBlockState()
        .setValue(BlockStateProperties.DOUBLE_BLOCK_HALF, DoubleBlockHalf.UPPER);
    private static final BlockState KELP_PLANT = Blocks.KELP_PLANT.defaultBlockState();
    private static final BlockState KELP = Blocks.KELP.defaultBlockState();
    private static final BlockState SNOW_LAYER = Blocks.SNOW.defaultBlockState();
    private static final BlockState PINK_PETALS = Blocks.PINK_PETALS.defaultBlockState();
    private static final BlockState LEAF_LITTER = Blocks.LEAF_LITTER.defaultBlockState();
    private static final ThreadLocal<BlockPos.MutableBlockPos> SNOW_POS = ThreadLocal.withInitial(BlockPos.MutableBlockPos::new);

    private StrataSgvkVegetationSampler() {
    }

    @FunctionalInterface
    public interface PlantSink {
        void accept(int y, BlockState state);
    }

    /**
     * Returns whether a column would actually receive snow cover ({@code Blocks.SNOW} / {@code SNOWY=true})
     * in real Minecraft chunk generation at its biome and elevation.
     */
    public static boolean shouldSnowOnColumn(TerrainEngine.Column col, BlockState surface) {
        return shouldSnowOnColumn(null, 0, 0, col, col != null ? col.height() : 63, col != null ? col.biome() : null, null, surface);
    }

    public static boolean shouldSnowOnColumn(TerrainEngine terrain, int x, int z, TerrainEngine.Column col, BlockState surface) {
        if (col == null) {
            return false;
        }
        BiomeKind b = (terrain != null && terrain.settings().isV4OrLater() && !TerrainEngine.isHorizonFastMode())
            ? dev.stratafront.terrain.BiomeTransitions.resolveSurfaceBiome(terrain, terrain.seed(), x, z, col)
            : (terrain != null ? terrain.surfaceBiome(x, z, col) : col.biome());
        return shouldSnowOnColumn(terrain, x, z, col, col.height(), b, null, surface);
    }

    /**
     * Exact 1:1 MC 26.3 snow parity predicate: adds snow ONLY where the column's actual surface biome
     * and height would genuinely receive snow from vanilla {@code freeze_top_layer} ({@link Biome#getPrecipitationAt}),
     * excluding liquids, glacier ice / existing snow blocks, geothermal wonders, and warm salt flats.
     *
     * <p>When a bound {@link Holder}{@code <Biome>} is provided (live client/server SGVK tiles), queries the
     * real registry {@link Biome} with an O(1) allocation-free fast path outside the ±12-block altitude transition
     * band so even custom datapacks match 1:1. When {@code biomeHolder} is null (offline tests), evaluates the
     * exact MC 26.3 + StrataFront biome base temperature and precipitation table.</p>
     */
    public static boolean shouldSnowOnColumn(
        TerrainEngine terrain,
        int x,
        int z,
        TerrainEngine.Column col,
        int surfaceY,
        BiomeKind surfaceBiome,
        Holder<Biome> biomeHolder,
        BlockState surface
    ) {
        if (col == null || surface == null || col.waterLevel() > surfaceY || !canSupportSnowLayer(surface)) {
            return false;
        }
        if (terrain != null && terrain.settings().isV4OrLater()
            && (terrain.wonderAt(x, z).present()
                || terrain.yellowstoneAt(x, z, col).present()
                || terrain.saltDesertLakeAt(x, z, col).present())) {
            return false;
        }
        int seaLevel = terrain != null ? terrain.bounds().seaLevel() : TerrainEngine.SEA_LEVEL;
        int snowY = surfaceY + 1;
        BiomeKind b = surfaceBiome != null ? surfaceBiome : col.biome();
        return biomeGetsSnowAtHeight(b, biomeHolder, x, snowY, z, seaLevel);
    }

    private static boolean canSupportSnowLayer(BlockState surface) {
        if (surface.isAir()
            || surface.is(Blocks.WATER)
            || surface.is(Blocks.LAVA)
            || surface.is(Blocks.SNOW_BLOCK)
            || surface.is(Blocks.POWDER_SNOW)
            || surface.is(Blocks.ICE)
            || surface.is(Blocks.PACKED_ICE)
            || surface.is(Blocks.BLUE_ICE)
            || surface.is(Blocks.BARRIER)
            || surface.is(Blocks.MAGMA_BLOCK)
            || dev.stratafront.world.StrataSpecialBlocks.isTravertine(surface)
            || dev.stratafront.world.StrataSpecialBlocks.isSalt(surface)) {
            return false;
        }
        return surface.isSolid();
    }

    /**
     * Evaluates MC 26.3 {@code Biome.getPrecipitationAt(pos, seaLevel) == Precipitation.SNOW}
     * without allocating or warming Biome ThreadLocal caches outside the narrow altitude transition band.
     */
    public static boolean biomeGetsSnowAtHeight(
        BiomeKind kind, Holder<Biome> biomeHolder, int x, int snowY, int z, int seaLevel
    ) {
        int thresholdY = seaLevel + 17;
        if (biomeHolder != null && biomeHolder.isBound()) {
            Biome biome = biomeHolder.value();
            if (!biome.hasPrecipitation()) {
                return false;
            }
            float baseTemp = biome.getBaseTemperature();
            boolean frozenOcean = kind == BiomeKind.FROZEN_OCEAN;
            if (!frozenOcean) {
                if (baseTemp < 0.14f) {
                    // Always cold enough to snow at any surface elevation (height only cools further)
                    return true;
                }
                // MC 26.3 Biome.TEMPERATURE_NOISE * 8.0f stays well within [-12, +12] blocks
                int excessMax = (snowY + 12) - thresholdY;
                float minPossibleTemp = excessMax > 0 ? baseTemp - excessMax * 0.00125f : baseTemp;
                if (minPossibleTemp >= 0.15f) {
                    return false;
                }
                int excessMin = (snowY - 12) - thresholdY;
                float maxPossibleTemp = excessMin > 0 ? baseTemp - excessMin * 0.00125f : baseTemp;
                if (maxPossibleTemp < 0.15f) {
                    return true;
                }
            }
            BlockPos.MutableBlockPos pos = SNOW_POS.get();
            pos.set(x, snowY, z);
            return biome.getPrecipitationAt(pos, seaLevel) == Biome.Precipitation.SNOW;
        }
        return fallbackBiomeGetsSnowAtHeight(kind, snowY, thresholdY);
    }

    /**
     * Offline fallback matching exact MC 26.3 vanilla + StrataFront custom biome {@code has_precipitation}
     * and {@code temperature} values (from {@code minecraft-client.jar} and {@code custom-biomes-resources.gradle}).
     */
    private static boolean fallbackBiomeGetsSnowAtHeight(BiomeKind kind, int snowY, int thresholdY) {
        if (kind == null) {
            return false;
        }
        float baseTemp;
        switch (kind) {
            case DESERT, SAVANNA, BADLANDS, WOODED_BADLANDS, BRYCE_HOODOOS,
                 DESERT_OASIS, TALLGRASS_SAVANNA, SALT_DESERT -> {
                return false;
            }
            case SNOWY_PLAINS, FROZEN_RIVER, FROZEN_OCEAN -> baseTemp = 0.0f;
            case SNOWY_TAIGA -> baseTemp = -0.5f;
            case GROVE -> baseTemp = -0.2f;
            case JAGGED_PEAKS, FROZEN_PEAKS -> baseTemp = -0.7f;
            case TUNDRA, ALPINE_CRAGS -> baseTemp = -0.25f;
            case STONY_SHORE, ABYSSAL_OCEAN -> baseTemp = 0.20f;
            case TAIGA -> baseTemp = 0.25f;
            case OLD_GROWTH_PINE_TAIGA, SHIELD, LARCH_WOODLAND, ALDER_CARR -> baseTemp = 0.30f;
            case SEA_CLIFFS -> baseTemp = 0.45f;
            case ALPINE_VALLEY -> baseTemp = 0.46f;
            case MEADOW, CHERRY_GROVE, RIVER, OCEAN, DEEP_OCEAN, COLD_OCEAN, DEEP_COLD_OCEAN -> baseTemp = 0.50f;
            case YOSEMITE_VALLEY -> baseTemp = 0.52f;
            case WHITE_CLIFFS -> baseTemp = 0.55f;
            case YELLOWSTONE_BASIN -> baseTemp = 0.58f;
            case BIRCH_FOREST, DAPPLED_FOREST -> baseTemp = 0.60f;
            case FOREST, DARK_FOREST, FLOWER_FOREST -> baseTemp = 0.70f;
            case PRAIRIE -> baseTemp = 0.78f;
            case PLAINS, SWAMP, MANGROVE_SWAMP, BEACH -> baseTemp = 0.80f;
            case STEPPE, BARRIER_REEF -> baseTemp = 0.90f;
            case TSINGY_SPIRES -> baseTemp = 0.92f;
            case JUNGLE, BAMBOO_JUNGLE, VOLCANIC_OCEAN -> baseTemp = 0.95f;
            case STONY_PEAKS -> baseTemp = 1.00f;
            case CORAL_ATOLL -> baseTemp = 1.10f;
            case MEDITERRANEAN_SCRUBLAND -> baseTemp = 1.15f;
            case VOLCANIC_CALDERA -> baseTemp = 1.25f;
            default -> baseTemp = 0.80f;
        }
        float adj = snowY > thresholdY ? baseTemp - (snowY - thresholdY) * 0.00125f : baseTemp;
        return adj < 0.15f;
    }

    public static BlockState withSnowyIfSupported(BlockState surface, boolean snowy) {
        if (snowy && surface != null && surface.hasProperty(BlockStateProperties.SNOWY)) {
            return surface.setValue(BlockStateProperties.SNOWY, true);
        }
        return surface;
    }

    /**
     * Samples all column vegetation (grass, regional plants, meadow flowers, wetland reeds/lotuses,
     * riparian bank flora, marine flora, and snow layer).
     *
     * @param stride LOD stride (1 = full vegetation; 2 = tall/prominent flora only for clean mid-LOD look)
     */
    public static void sampleColumn(
        TerrainEngine terrain,
        long seed,
        int x,
        int z,
        TerrainEngine.Column col,
        BlockState surfaceBlock,
        boolean fullWaterCap,
        boolean canopyShaded,
        int stride,
        PlantSink sink
    ) {
        BiomeKind surfaceBiome = (terrain != null && col != null && terrain.settings().isV4OrLater() && !TerrainEngine.isHorizonFastMode())
            ? dev.stratafront.terrain.BiomeTransitions.resolveSurfaceBiome(terrain, seed, x, z, col)
            : (terrain != null && col != null ? terrain.surfaceBiome(x, z, col) : (col != null ? col.biome() : null));
        sampleColumn(terrain, seed, x, z, col, col != null ? col.height() : 63, surfaceBiome, null,
            surfaceBlock, fullWaterCap, canopyShaded, stride, sink);
    }

    public static void sampleColumn(
        TerrainEngine terrain,
        long seed,
        int x,
        int z,
        TerrainEngine.Column col,
        int surfaceY,
        BiomeKind surfaceBiome,
        Holder<Biome> biomeHolder,
        BlockState surfaceBlock,
        boolean fullWaterCap,
        boolean canopyShaded,
        int stride,
        PlantSink sink
    ) {
        if (terrain == null || col == null || surfaceBlock == null || sink == null || stride > 2) {
            return;
        }
        int maxY = terrain.bounds().maxY();
        int groundY = surfaceY;
        if (groundY + 2 >= maxY) {
            return;
        }

        // 1. Submerged columns: lake/wetland reeds, cattails, lotuses, seagrass & marine flora
        if (col.waterLevel() > groundY) {
            boolean[] placedAny = new boolean[1];
            if (groundY == col.height()) {
                LakePlantDecorator.LakePlantSink trackSink = (y, state) -> {
                    if (stride == 1 || isMidLodVisiblePlant(state, y > col.waterLevel())) {
                        sink.accept(y, state);
                        placedAny[0] = true;
                    }
                };
                LakePlantDecorator.sampleColumn(terrain, seed, x, z, col, surfaceBlock, fullWaterCap, trackSink);
                if (!placedAny[0] && col.river()) {
                    RiverBankHabitat.sampleRiparianColumn(terrain, seed, x, z, col, surfaceBlock, fullWaterCap, trackSink);
                }
            }
            if (!placedAny[0] && stride == 1 && col.seaWater()) {
                sampleMarineFlora(terrain, seed, x, z, col, groundY, surfaceBlock, sink);
            }
            return;
        }

        // 2. Dry land snow cover check (strictly 1:1 with real biome & height snow rules)
        boolean snowy = shouldSnowOnColumn(terrain, x, z, col, groundY, surfaceBiome, biomeHolder, surfaceBlock);
        if (terrain.wonderSuppressesTrees(x, z, col)) {
            return;
        }

        // 3. Dry riparian bank flora (reeds, sedge, tall grass, ferns, sugar cane, regional bank plants)
        if (groundY == col.height() && col.riverInfluence() >= 0.28 && col.slope() <= 0.55) {
            boolean[] placedRiparian = new boolean[1];
            RiverBankHabitat.sampleRiparianColumn(terrain, seed, x, z, col, surfaceBlock, fullWaterCap, (y, state) -> {
                if (stride == 1 || isMidLodVisiblePlant(state, true)) {
                    sink.accept(y, state);
                    placedRiparian[0] = true;
                }
            });
            if (placedRiparian[0]) {
                return;
            }
        }

        // 3.5. Coastal & Salt Desert flora (shared 1:1 with chunk AmbientClutterDecorator!)
        if (!snowy) {
            dev.stratafront.world.CoastalFlora.Plant coastPlant =
                dev.stratafront.world.CoastalFlora.sampleColumn(terrain, seed, x, z, col, surfaceBlock, stride);
            if (coastPlant != null) {
                sink.accept(groundY + 1, coastPlant.lower());
                if (coastPlant.isTall() && groundY + 2 <= maxY) {
                    sink.accept(groundY + 2, coastPlant.upper());
                }
                return;
            }
        }

        // 4. StrataFront RegionalGroundCover (all 10 RegionalPlants + steppe/prairie/tundra/woodland grass & ferns)
        RegionalGroundCover.GroundPlant regional = RegionalGroundCover.sampleColumn(
            terrain, seed, x, z, col, surfaceBlock, canopyShaded
        );
        if (regional != null) {
            if (snowy && regional.isTall()) {
                sink.accept(groundY + 1, SNOW_LAYER);
                return;
            }
            if (stride == 1 || regional.isTall() || isMidLodVisiblePlant(regional.lower(), false)) {
                sink.accept(groundY + 1, regional.lower());
                if (regional.isTall() && groundY + 2 <= maxY) {
                    sink.accept(groundY + 2, regional.upper());
                }
                return;
            }
        }

        // 5. StrataFront MeadowFlowers (dandelion, poppy, daisy, cornflower, azure bluet, allium)
        if (stride == 1 && !snowy) {
            BlockState flower = MeadowFlowers.sampleColumn(terrain, seed, x, z, col, surfaceBlock);
            if (flower != null) {
                sink.accept(groundY + 1, flower);
                return;
            }
        }

        // 6. Snow layer in cold biomes (takes precedence over generic grass)
        if (snowy) {
            sink.accept(groundY + 1, SNOW_LAYER);
            return;
        }

        // 7. Biome-faithful vanilla grass / ferns / tall grass / desert cactus & dead bush
        // (fills what vanilla patch_grass_* / patch_tall_grass / patch_cactus place when RegionalGroundCover returns KEEP)
        if (col.slope() <= 0.52 && !col.waterfall() && !col.underground().present()) {
            sampleBiomeGrass(seed, x, z, col, groundY, surfaceBiome, surfaceBlock, canopyShaded, stride, maxY, sink);
        }
    }

    private static void sampleBiomeGrass(
        long seed,
        int x,
        int z,
        TerrainEngine.Column col,
        int surfaceY,
        BiomeKind surfaceBiome,
        BlockState ground,
        boolean canopyShaded,
        int stride,
        int maxY,
        PlantSink sink
    ) {
        int y = surfaceY + 1;
        long h = TerrainNoise.hash(seed ^ 0x6A09E667F3BCC909L, x, z);
        double roll = TerrainNoise.unit(h);
        double clump = 0.5 + 0.5 * TerrainNoise.simplex(seed ^ 0xBB67AE8584CAA73BL, x, z, 17.0);
        BiomeKind b = surfaceBiome != null ? surfaceBiome : col.biome();

        boolean grassSoil = ground.is(Blocks.GRASS_BLOCK) || ground.is(Blocks.PODZOL)
            || ground.is(Blocks.MOSS_BLOCK) || ground.is(Blocks.PALE_MOSS_BLOCK)
            || ground.is(Blocks.ROOTED_DIRT) || ground.is(Blocks.DIRT) || ground.is(Blocks.COARSE_DIRT);
        boolean sand = ground.is(Blocks.SAND) || ground.is(Blocks.RED_SAND);

        // Desert & arid badlands: cacti and dead bushes
        if (b == BiomeKind.DESERT || b == BiomeKind.BADLANDS || b == BiomeKind.WOODED_BADLANDS || b == BiomeKind.BRYCE_HOODOOS) {
            if (b == BiomeKind.DESERT && sand && col.slope() < 0.25 && roll < 0.0022) {
                int cactusH = 2 + (int) ((h >>> 24) & 1L);
                for (int i = 0; i < cactusH && y + i <= maxY; i++) {
                    sink.accept(y + i, CACTUS);
                }
                return;
            }
            if (stride == 1 && (sand || TERRACOTTA_BLOCKS.contains(ground.getBlock())) && roll < 0.018 * clump) {
                sink.accept(y, (h & 3L) == 0L ? SHORT_DRY_GRASS : DEAD_BUSH);
            }
            return;
        }

        if (!grassSoil) {
            return;
        }

        // Savanna / Tallgrass Savanna: rich tall & short grass
        if (b == BiomeKind.SAVANNA || b == BiomeKind.TALLGRASS_SAVANNA) {
            double tallRate = b == BiomeKind.TALLGRASS_SAVANNA ? 0.34 : 0.16;
            if (!canopyShaded && roll < tallRate * clump && y + 1 <= maxY) {
                sink.accept(y, TALL_GRASS_LOWER);
                sink.accept(y + 1, TALL_GRASS_UPPER);
            } else if (stride == 1 && roll < (tallRate + 0.28) * clump) {
                sink.accept(y, SHORT_GRASS);
            }
            return;
        }

        if (b == BiomeKind.PLAINS || b == BiomeKind.PRAIRIE || b == BiomeKind.STEPPE
            || b == BiomeKind.MEADOW || b == BiomeKind.ALPINE_VALLEY || b == BiomeKind.YOSEMITE_VALLEY || b == BiomeKind.WHITE_CLIFFS) {
            double tallRate = (b == BiomeKind.PRAIRIE || b == BiomeKind.MEADOW) ? 0.14 : 0.07;
            if (!canopyShaded && roll < tallRate * clump && y + 1 <= maxY) {
                sink.accept(y, TALL_GRASS_LOWER);
                sink.accept(y + 1, TALL_GRASS_UPPER);
            } else if (stride == 1 && roll < 0.38 * (0.45 + 0.55 * clump)) {
                sink.accept(y, SHORT_GRASS);
            }
            return;
        }

        if (b == BiomeKind.CHERRY_GROVE) {
            if (stride == 1 && roll < 0.24 * clump) {
                sink.accept(y, (h & 3L) != 0L ? PINK_PETALS : SHORT_GRASS);
            }
            return;
        }

        if (b == BiomeKind.TAIGA || b == BiomeKind.OLD_GROWTH_PINE_TAIGA
            || b == BiomeKind.SHIELD || b == BiomeKind.LARCH_WOODLAND || b == BiomeKind.YELLOWSTONE_BASIN) {
            if (!canopyShaded && roll < 0.08 * clump && y + 1 <= maxY) {
                sink.accept(y, LARGE_FERN_LOWER);
                sink.accept(y + 1, LARGE_FERN_UPPER);
            } else if (stride == 1 && roll < 0.32 * (0.4 + 0.6 * clump)) {
                sink.accept(y, (h & 3L) != 0L ? FERN : SHORT_GRASS);
            }
            return;
        }

        if (b == BiomeKind.JUNGLE || b == BiomeKind.BAMBOO_JUNGLE
            || b == BiomeKind.TSINGY_SPIRES || b == BiomeKind.DESERT_OASIS) {
            if (roll < 0.15 * clump && y + 1 <= maxY) {
                sink.accept(y, (h & 1L) == 0L ? LARGE_FERN_LOWER : TALL_GRASS_LOWER);
                sink.accept(y + 1, (h & 1L) == 0L ? LARGE_FERN_UPPER : TALL_GRASS_UPPER);
            } else if (stride == 1 && roll < 0.44 * clump) {
                sink.accept(y, (h & 1L) == 0L ? FERN : SHORT_GRASS);
            }
            return;
        }

        // Temperate forests, birch, dark forest, dappled forest, swamp, mangrove
        if (b == BiomeKind.FOREST || b == BiomeKind.FLOWER_FOREST || b == BiomeKind.BIRCH_FOREST
            || b == BiomeKind.DARK_FOREST || b == BiomeKind.DAPPLED_FOREST
            || b == BiomeKind.SWAMP || b == BiomeKind.MANGROVE_SWAMP || b == BiomeKind.ALDER_CARR
            || b == BiomeKind.MEDITERRANEAN_SCRUBLAND) {
            if (stride == 1) {
                if (b == BiomeKind.DAPPLED_FOREST && roll < 0.14 * clump) {
                    sink.accept(y, LEAF_LITTER);
                } else if (roll < 0.28 * (0.4 + 0.6 * clump)) {
                    sink.accept(y, (b == BiomeKind.DARK_FOREST && (h & 3L) == 0L) ? FERN : SHORT_GRASS);
                }
            }
        }
    }

    private static void sampleMarineFlora(
        TerrainEngine terrain,
        long seed,
        int x,
        int z,
        TerrainEngine.Column col,
        int surfaceY,
        BlockState bed,
        PlantSink sink
    ) {
        int depth = col.waterLevel() - surfaceY;
        if (depth < 2 || depth > 42) {
            return;
        }
        boolean softBed = bed.is(Blocks.SAND) || bed.is(Blocks.GRAVEL) || bed.is(Blocks.DIRT)
            || bed.is(Blocks.CLAY) || bed.is(Blocks.MUD);
        if (!softBed) {
            return;
        }
        long h = TerrainNoise.hash(seed ^ 0x3C6EF372FE94F82BL, x, z);
        double roll = TerrainNoise.unit(h);
        double patch = 0.5 + 0.5 * TerrainNoise.simplex(seed ^ 0xA54FF53A5F1D36F1L, x, z, 22.0);
        int y = surfaceY + 1;

        // Kelp forests in deeper cool/temperate waters
        if (depth >= 6 && col.temperature() <= 0.35 && roll < 0.055 * patch) {
            int kelpH = Math.min(depth - 2, 3 + (int) ((h >>> 18) % 9L));
            for (int i = 0; i < kelpH - 1; i++) {
                sink.accept(y + i, KELP_PLANT);
            }
            if (kelpH > 0) {
                sink.accept(y + kelpH - 1, KELP);
            }
            return;
        }

        // StrataFront regional aquatic plants when ocean rework is active
        if (terrain.settings().oceanReworkEnabled() && depth <= 28 && roll < 0.09 * patch) {
            MarineHabitat.Regional marine = MarineHabitat.regional(terrain, seed, x, z, col);
            if (marine != null && marine.region() != MarineHabitat.Region.EXCLUDED) {
                RegionalPlants.Kind aquatic = switch ((int) ((h >>> 22) & 3L)) {
                    case 0 -> RegionalPlants.Kind.SEAWEED_TUFT;
                    case 1 -> depth >= 4 ? RegionalPlants.Kind.BRANCHED_SEAWEED : RegionalPlants.Kind.SEAWEED_TUFT;
                    case 2 -> col.temperature() > 0.25 ? RegionalPlants.Kind.DECORATIVE_ANEMONE : RegionalPlants.Kind.SEAWEED_TUFT;
                    default -> col.temperature() > 0.25 ? RegionalPlants.Kind.DECORATIVE_SPONGE : RegionalPlants.Kind.SEAWEED_TUFT;
                };
                BlockState state = RegionalPlants.state(aquatic);
                if (state != null) {
                    sink.accept(y, state);
                    return;
                }
            }
        }

        // Vanilla seagrass & tall seagrass on shallow seafloors
        if (depth <= 24 && roll < 0.24 * patch) {
            if (depth >= 3 && (h & 3L) == 0L) {
                sink.accept(y, TALL_SEAGRASS_LOWER);
                sink.accept(y + 1, TALL_SEAGRASS_UPPER);
            } else {
                sink.accept(y, SEAGRASS);
            }
        }
    }

    /**
     * At stride = 2, keep tall/substantial plants (reeds, cattails, tall grass, large ferns, feather grass,
     * juniper, thorn scrub, heather, tundra shrub, cacti, sugar cane) while skipping tiny 1px clutter.
     */
    private static boolean isMidLodVisiblePlant(BlockState state, boolean emergentOrTall) {
        if (state == null || state.isAir()) {
            return false;
        }
        if (emergentOrTall) {
            return true;
        }
        return state.is(Blocks.TALL_GRASS)
            || state.is(Blocks.LARGE_FERN)
            || state.is(Blocks.CACTUS)
            || state.is(Blocks.SUGAR_CANE)
            || RegionalPlants.isRegionalTerrestrial(state);
    }
}
