package dev.stratafront.world;

import dev.stratafront.terrain.BiomeKind;
import dev.stratafront.terrain.TerrainEngine;
import dev.stratafront.terrain.TerrainNoise;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;

/**
 * Shared chunk-free deterministic coastal &amp; salt-desert flora sampler (v4+).
 *
 * <p>Consumed identically by both chunk decoration ({@code AmbientClutterDecorator}) and
 * SGVK LOD sampling ({@code StrataSgvkVegetationSampler}), guaranteeing 1:1 visual parity
 * and native MC 26.3 substrate survival (zero popping on block updates):</p>
 * <ul>
 *   <li>Golden dune grass ({@code SHORT_DRY_GRASS}, {@code TALL_DRY_GRASS}, {@code FEATHER_GRASS},
 *       {@code WORMWOOD}) growing directly on upper-beach and dune {@code SAND}/{@code RED_SAND}.</li>
 *   <li>Green coastal grass tufts ({@code SHORT_GRASS}, {@code TALL_GRASS}, {@code FERN}, {@code SEDGE})
 *       rooted on embedded upper-beach {@code GRASS_BLOCK}/{@code COARSE_DIRT}/{@code ROOTED_DIRT} pockets.</li>
 *   <li>Shingle/rocky shore flora ({@code STONE_LICHEN}, {@code SEDGE}, {@code WORMWOOD},
 *       {@code ALPINE_TUFT}, {@code JUNIPER}) on {@code STONY_SHORE} and mixed gravel/cobble beaches.</li>
 *   <li>Sparse halophyte/alkali scrub along {@link BiomeKind#SALT_DESERT} margins (never on pink brine rims).</li>
 * </ul>
 */
public final class CoastalFlora {
    private static final BlockState SHORT_DRY_GRASS = Blocks.SHORT_DRY_GRASS.defaultBlockState();
    private static final BlockState TALL_DRY_GRASS = Blocks.TALL_DRY_GRASS.defaultBlockState();
    private static final BlockState DEAD_BUSH = Blocks.DEAD_BUSH.defaultBlockState();
    private static final BlockState SHORT_GRASS = Blocks.SHORT_GRASS.defaultBlockState();
    private static final BlockState TALL_GRASS_LOWER = Blocks.TALL_GRASS.defaultBlockState()
        .setValue(BlockStateProperties.DOUBLE_BLOCK_HALF, DoubleBlockHalf.LOWER);
    private static final BlockState TALL_GRASS_UPPER = Blocks.TALL_GRASS.defaultBlockState()
        .setValue(BlockStateProperties.DOUBLE_BLOCK_HALF, DoubleBlockHalf.UPPER);
    private static final BlockState FERN = Blocks.FERN.defaultBlockState();

    private static final ThreadLocal<double[]> COAST_STYLE_BUF = ThreadLocal.withInitial(() -> new double[2]);

    public record Plant(BlockState lower, BlockState upper) {
        public boolean isTall() {
            return this.upper != null;
        }
    }

    private CoastalFlora() {
    }

    /**
     * Evaluates deterministic coastal or salt-desert flora for a single dry column.
     *
     * @param stride 1 for full chunk / near LOD, 2 for mid-LOD prominent tufts
     * @return plant to place at {@code groundY + 1} (and {@code groundY + 2} if tall), or {@code null}
     */
    public static Plant sampleColumn(
        TerrainEngine terrain,
        long seed,
        int x,
        int z,
        TerrainEngine.Column col,
        BlockState ground,
        int stride
    ) {
        if (terrain == null || col == null || ground == null || stride > 2 || !terrain.settings().isV4OrLater()) {
            return null;
        }
        if (col.waterLevel() > col.height() || col.river() || col.lake() || col.waterfall() || col.underground().present()) {
            return null;
        }
        if (col.slope() > 0.56 || terrain.wonderSuppressesTrees(x, z, col)) {
            return null;
        }

        BiomeKind b = col.biome();
        int sea = terrain.bounds().seaLevel();
        int h = col.height();

        // 1. Salt Desert alkali edge scrub (grows on sandy/dirt ecotone pockets, NEVER on solid white/pink salt pans)
        if (b == BiomeKind.SALT_DESERT) {
            return sampleSaltDesertFlora(seed, x, z, col, ground, stride);
        }

        // 2. Ocean coastal belt: BEACH, STONY_SHORE, low SEA_CLIFFS toe, and backshore sand/gravel pockets on adjacent biomes
        boolean isShoreBiome = b == BiomeKind.BEACH || b == BiomeKind.STONY_SHORE
            || (b == BiomeKind.SEA_CLIFFS && h <= sea + 7);
        boolean sand = ground.is(Blocks.SAND) || ground.is(Blocks.RED_SAND);
        boolean gravel = ground.is(Blocks.GRAVEL);
        boolean rocky = isCoastalRock(ground);
        boolean turf = ground.is(Blocks.GRASS_BLOCK) || ground.is(Blocks.COARSE_DIRT)
            || ground.is(Blocks.ROOTED_DIRT) || ground.is(Blocks.DIRT) || ground.is(Blocks.MOSS_BLOCK);

        if (!isShoreBiome) {
            // Non-BEACH coastal coves & extended backshore dunes (height <= sea + 10, right behind the surf)
            if (h > sea + 10 || h < sea + 1 || col.coastalDrop() > 14.0 || !(sand || gravel)) {
                return null;
            }
            if (b == BiomeKind.DESERT || b == BiomeKind.BADLANDS || b == BiomeKind.WOODED_BADLANDS
                || b == BiomeKind.BRYCE_HOODOOS || b == BiomeKind.VOLCANIC_CALDERA) {
                return null;
            }
            double inland = terrain.inlandAt(x, z);
            if (inland < 0.0 || inland > 0.055) {
                return null;
            }
        }

        if (h < sea + 1 || h > sea + 14) {
            return null;
        }

        // Clumpy organic coastal vegetation drifts (dune-grass hummock bands + sheltered pockets)
        double[] style = COAST_STYLE_BUF.get();
        terrain.coastalStyleAt(x, z, style);
        double beachStyle = style[0];
        double cove = style[1];

        double macroClump = 0.5 + 0.5 * TerrainNoise.simplex(seed ^ 0x434F41535441L, x, z, 19.0);
        double microClump = 0.5 + 0.5 * TerrainNoise.simplex(seed ^ 0x434F41535442L, x, z, 6.2);
        double clump = macroClump * 0.65 + microClump * 0.35;
        long bits = TerrainNoise.hash(seed ^ 0x434F41535443L, x, z);
        double roll = TerrainNoise.unit(bits);
        double pick = TerrainNoise.unit(TerrainNoise.mix(bits + 17L));

        // 2a. Sandy dunes & upper foreshore: golden dry grass + wispy feather grass + coastal wormwood
        if (sand) {
            // Keep wet swash waterline (h == sea + 1 on low slope) mostly clear; ramp vegetation onto berm & dunes
            double elevFactor = h <= sea + 1 ? 0.24 : (h == sea + 2 ? 0.68 : 1.0);
            double density = (0.20 + 0.24 * beachStyle + 0.12 * cove) * elevFactor;
            if (clump < 0.44 || roll >= density * clump) {
                return null;
            }
            if (col.temperature() < -0.35) {
                // Subarctic/cold sandy beach: sparse hardy tuft / short dry grass
                if (stride == 1 && pick < 0.62) {
                    return new Plant(SHORT_DRY_GRASS, null);
                }
                return pick < 0.86 ? new Plant(TALL_DRY_GRASS, null) : new Plant(DEAD_BUSH, null);
            }
            // Temperate & warm beaches: rich mix of golden dry grass + feather grass marram tufts
            if (pick < 0.34) {
                return new Plant(TALL_DRY_GRASS, null);
            }
            if (pick < 0.68) {
                return stride == 1 ? new Plant(SHORT_DRY_GRASS, null) : new Plant(TALL_DRY_GRASS, null);
            }
            if (pick < 0.86) {
                BlockState fg = RegionalPlants.state(RegionalPlants.Kind.FEATHER_GRASS);
                return fg != null ? new Plant(fg, null) : new Plant(TALL_DRY_GRASS, null);
            }
            if (pick < 0.95) {
                BlockState ww = RegionalPlants.state(RegionalPlants.Kind.WORMWOOD);
                return ww != null ? new Plant(ww, null) : new Plant(SHORT_DRY_GRASS, null);
            }
            return stride == 1 ? new Plant(DEAD_BUSH, null) : null;
        }

        // 2b. Embedded turf / soil hummocks on upper beaches (green coastal grass poking through drifted sand!)
        if (turf && isShoreBiome) {
            double density = 0.48 + 0.22 * beachStyle;
            if (clump < 0.30 || roll >= density * clump) {
                return null;
            }
            if (pick < 0.22 && h >= sea + 2) {
                return new Plant(TALL_GRASS_LOWER, TALL_GRASS_UPPER);
            }
            if (pick < 0.46) {
                return new Plant(TALL_DRY_GRASS, null);
            }
            if (pick < 0.72) {
                return stride == 1 ? new Plant(SHORT_GRASS, null) : new Plant(TALL_DRY_GRASS, null);
            }
            if (pick < 0.86) {
                BlockState plant = col.humidity() > 0.15
                    ? RegionalPlants.state(RegionalPlants.Kind.SEDGE)
                    : RegionalPlants.state(RegionalPlants.Kind.FEATHER_GRASS);
                return plant != null ? new Plant(plant, null) : new Plant(SHORT_GRASS, null);
            }
            if (stride == 1) {
                return col.temperature() < 0.1 && col.humidity() > 0.1 ? new Plant(FERN, null) : new Plant(SHORT_DRY_GRASS, null);
            }
            return null;
        }

        // 2c. Gravel shingle & rocky shores: sedge, wormwood, juniper, tundra/alpine tuft, stone lichen
        if (gravel || rocky) {
            double elevFactor = h <= sea + 1 ? 0.30 : 0.85;
            if (clump < 0.46 || roll >= 0.24 * elevFactor * clump) {
                return null;
            }
            if (rocky && pick < 0.38) {
                if (stride == 1) {
                    BlockState lichen = RegionalPlants.state(RegionalPlants.Kind.STONE_LICHEN);
                    return lichen != null ? new Plant(lichen, null) : null;
                }
                return null;
            }
            if (col.temperature() < -0.25) {
                BlockState cold = pick < 0.55
                    ? RegionalPlants.state(RegionalPlants.Kind.ALPINE_TUFT)
                    : RegionalPlants.state(RegionalPlants.Kind.TUNDRA_SHRUB);
                return cold != null ? new Plant(cold, null) : null;
            }
            if (gravel && pick < 0.44) {
                BlockState sedge = RegionalPlants.state(RegionalPlants.Kind.SEDGE);
                return sedge != null ? new Plant(sedge, null) : null;
            }
            if (pick < 0.76) {
                BlockState ww = RegionalPlants.state(RegionalPlants.Kind.WORMWOOD);
                return ww != null ? new Plant(ww, null) : null;
            }
            BlockState jun = RegionalPlants.state(RegionalPlants.Kind.JUNIPER);
            return jun != null ? new Plant(jun, null) : null;
        }

        return null;
    }

    private static Plant sampleSaltDesertFlora(
        long seed, int x, int z, TerrainEngine.Column col, BlockState ground, int stride
    ) {
        // Keep crystalline salt pans & pink salt rims crisp and barren; place sparse halophytes on sandy/dirt margins
        if (StrataSpecialBlocks.isSaltBlock(ground) || StrataSpecialBlocks.isPinkSaltBlock(ground)) {
            return null;
        }
        boolean sand = ground.is(Blocks.SAND) || ground.is(Blocks.RED_SAND);
        boolean soil = ground.is(Blocks.GRASS_BLOCK) || ground.is(Blocks.COARSE_DIRT) || ground.is(Blocks.ROOTED_DIRT);
        boolean crust = StrataSpecialBlocks.isSaltCrust(ground);
        if (!sand && !soil && !crust) {
            return null;
        }
        double edgeBias = TerrainNoise.smoother(0.05, 0.75, col.ecotone());
        double clump = 0.5 + 0.5 * TerrainNoise.simplex(seed ^ 0x53414C54464CL, x, z, 23.0);
        long bits = TerrainNoise.hash(seed ^ 0x53414C54464DL, x, z);
        double roll = TerrainNoise.unit(bits);
        double pick = TerrainNoise.unit(TerrainNoise.mix(bits + 23L));

        if (crust) {
            // Very sparse halophyte wormwood tufts cracking through dry outer salt crust
            if (edgeBias < 0.25 || clump < 0.66 || roll >= 0.045 * edgeBias) {
                return null;
            }
            BlockState ww = RegionalPlants.state(RegionalPlants.Kind.WORMWOOD);
            return ww != null ? new Plant(ww, null) : null;
        }

        double chance = (soil ? 0.26 : 0.085) * (0.25 + 0.75 * edgeBias) * clump;
        if (roll >= chance) {
            return null;
        }
        if (soil && pick < 0.34) {
            return stride == 1 ? new Plant(SHORT_GRASS, null) : new Plant(TALL_DRY_GRASS, null);
        }
        if (pick < 0.58) {
            return new Plant(TALL_DRY_GRASS, null);
        }
        if (pick < 0.80) {
            return stride == 1 ? new Plant(SHORT_DRY_GRASS, null) : new Plant(TALL_DRY_GRASS, null);
        }
        if (pick < 0.92) {
            BlockState scrub = RegionalPlants.state(RegionalPlants.Kind.THORN_SCRUB);
            return scrub != null ? new Plant(scrub, null) : new Plant(DEAD_BUSH, null);
        }
        return stride == 1 ? new Plant(DEAD_BUSH, null) : null;
    }

    private static boolean isCoastalRock(BlockState s) {
        return s.is(Blocks.STONE)
            || s.is(Blocks.ANDESITE)
            || s.is(Blocks.COBBLESTONE)
            || s.is(Blocks.MOSSY_COBBLESTONE)
            || s.is(Blocks.TUFF)
            || s.is(Blocks.DIORITE)
            || s.is(Blocks.GRANITE)
            || s.is(Blocks.CALCITE)
            || s.is(Blocks.BASALT)
            || s.is(Blocks.SMOOTH_BASALT);
    }
}
