package dev.stratafront.world;

import dev.stratafront.terrain.BiomeKind;
import dev.stratafront.terrain.RegionalHabitat;
import dev.stratafront.terrain.TerrainEngine;
import dev.stratafront.terrain.TerrainNoise;
import dev.stratafront.trees.NaturalTransitions;
import java.util.List;
import net.minecraft.core.BlockPos.MutableBlockPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.structure.BoundingBox;

public final class RegionalGroundCover {
    private RegionalGroundCover() {
    }

    public static void place(ChunkAccess chunk, TerrainEngine terrain, long seed, List<BoundingBox> structures) {
        if (terrain.settings().regionalIdentityEnabled()) {
            int x0 = chunk.getPos().getMinBlockX();
            int z0 = chunk.getPos().getMinBlockZ();
            MutableBlockPos pos = new MutableBlockPos();

            for (int dz = 0; dz < 16; dz++) {
                for (int dx = 0; dx < 16; dx++) {
                    int x = x0 + dx;
                    int z = z0 + dz;
                    TerrainEngine.Column col = terrain.sample(x, z);
                    int y = col.height() + 1;
                    if (y > chunk.getMinY() && y + 1 < chunk.getMaxY() && !protectedBy(structures, x, y, z) && canDecorate(col)) {
                        BlockState ground = chunk.getBlockState(pos.set(x, y - 1, z));
                        BlockState lower = chunk.getBlockState(pos.set(x, y, z));
                        boolean thinSnow = lower.is(Blocks.SNOW) && lower.getValue(BlockStateProperties.LAYERS) <= 1;
                        if (lower.isAir() || lower.is(Blocks.SHORT_GRASS) || thinSnow) {
                            RegionalHabitat.Region region = RegionalHabitat.classify(terrain, seed, x, z, col);
                            RegionalGroundCover.Cover cover = choose(seed, x, z, col, region, ground);
                            if (cover != RegionalGroundCover.Cover.KEEP
                                && (!thinSnow || !tall(cover))
                                && support(cover, ground)
                                && (cover != RegionalGroundCover.Cover.SHORT || lower.isAir())
                                && !terrain.microgeomorphology().blocksTreeAt(x, z)
                                && (cover != RegionalGroundCover.Cover.TALL || !(NaturalTransitions.meadowGlade(terrain, seed, x, z, col) > 0.6))
                                && (
                                    !tall(cover)
                                        || !wooded(col.biome())
                                        || y + 5 >= chunk.getMaxY()
                                        || !screened(chunk.getBlockState(pos.set(x, y + 3, z))) && !screened(chunk.getBlockState(pos.set(x, y + 5, z)))
                                )) {
                                BlockState state = state(cover);
                                if (tall(cover)) {
                                    if (chunk.getBlockState(pos.set(x, y + 1, z)).isAir()) {
                                        chunk.setBlockState(
                                            pos.set(x, y, z), (BlockState)state.setValue(BlockStateProperties.DOUBLE_BLOCK_HALF, DoubleBlockHalf.LOWER)
                                        );
                                        chunk.setBlockState(
                                            pos.set(x, y + 1, z), (BlockState)state.setValue(BlockStateProperties.DOUBLE_BLOCK_HALF, DoubleBlockHalf.UPPER)
                                        );
                                    }
                                } else {
                                    chunk.setBlockState(pos.set(x, y, z), state);
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    static boolean protectedBy(List<BoundingBox> boxes, int x, int y, int z) {
        for (int i = 0; i < boxes.size(); i++) {
            BoundingBox b = boxes.get(i);
            if (x >= b.minX() - 3 && x <= b.maxX() + 3 && z >= b.minZ() - 3 && z <= b.maxZ() + 3 && y + 1 >= b.minY() - 2 && y <= b.maxY() + 3) {
                return true;
            }
        }

        return false;
    }

    static boolean canDecorate(TerrainEngine.Column c) {
        if (c.height() > c.waterLevel()
            && c.height() >= 68
            && !c.river()
            && !c.lake()
            && !c.waterfall()
            && !(c.coastalDrop() > 0.0)
            && !c.underground().present()
            && !(c.slope() > 0.5)) {
            return switch (c.biome()) {
                case OCEAN, DEEP_OCEAN, FROZEN_OCEAN, BEACH, STONY_SHORE, FROZEN_RIVER, RIVER, WHITE_CLIFFS, SEA_CLIFFS, TSINGY_SPIRES, VOLCANIC_CALDERA, BRYCE_HOODOOS, DESERT_OASIS, SWAMP, MANGROVE_SWAMP -> false;
                default -> true;
            };
        } else {
            return false;
        }
    }

    static RegionalGroundCover.Cover choose(long seed, int x, int z, TerrainEngine.Column c, RegionalHabitat.Region region) {
        return choose(seed, x, z, c, region, null);
    }

    static RegionalGroundCover.Cover choose(long seed, int x, int z, TerrainEngine.Column c, RegionalHabitat.Region region, BlockState ground) {
        return !canDecorate(c) ? RegionalGroundCover.Cover.KEEP : choose(seed, x, z, c.biome(), c.temperature(), c.humidity(), c.slope(), region, ground);
    }

    private static RegionalGroundCover.Cover choose(long seed, int x, int z, BiomeKind b, double temp, double wet, double slope, RegionalHabitat.Region region, BlockState ground) {
        double bend = 12.0 * TerrainNoise.simplex(seed ^ 6122427406493334159L, x, z, 63.0);
        double corridor = Math.abs(TerrainNoise.simplex(seed ^ 8481326108244981229L, x + bend, z - bend, 39.0));
        if (corridor < 0.065) {
            return RegionalGroundCover.Cover.KEEP;
        }

        double patch = 0.68 * TerrainNoise.simplex(seed ^ 5967049098794998659L, x + bend, z, 19.0)
            + 0.32 * TerrainNoise.simplex(seed ^ -5387505128507355745L, x, z + bend, 7.0);
        double roll = at(seed ^ 5394009215578218591L, x, z);
        if (b == BiomeKind.BIRCH_FOREST
            || b == BiomeKind.TAIGA
            || b == BiomeKind.OLD_GROWTH_PINE_TAIGA
            || b == BiomeKind.JUNGLE
            || b == BiomeKind.BAMBOO_JUNGLE
            || b == BiomeKind.SHIELD) {
            RegionalGroundCover.Cover woodland = woodland(b, temp, wet, slope, corridor, patch, roll);
            if (woodland == RegionalGroundCover.Cover.TALL
                && b == BiomeKind.BIRCH_FOREST
                && TerrainNoise.simplex(seed ^ 2208086063522330L, x, z, 102.0) < -0.25) {
                return patch > 0.21 && roll < 0.13 ? RegionalGroundCover.Cover.SHORT : RegionalGroundCover.Cover.KEEP;
            }

            if (woodland != RegionalGroundCover.Cover.KEEP) {
                return woodland;
            }
        }
        return switch (region) {
            case TUNDRA -> slope > 0.24 || patch < -0.22
                ? (roll < 0.082 ? RegionalGroundCover.Cover.STONE_LICHEN : RegionalGroundCover.Cover.KEEP)
                : (
                    wet > 0.0 && patch > 0.2 && roll < 0.23
                        ? RegionalGroundCover.Cover.PALE_MOSS
                        : (patch > 0.055 && roll < 0.11 ? RegionalGroundCover.Cover.TUNDRA_SHRUB : RegionalGroundCover.Cover.KEEP)
                );
            case SUBARCTIC_WOODLAND -> patch > 0.21 && roll < 0.24
                ? RegionalGroundCover.Cover.TUNDRA_SHRUB
                : (
                    patch < -0.27 && wet > 0.07 && roll < 0.21
                        ? RegionalGroundCover.Cover.PALE_MOSS
                        : (patch > -0.14 && slope < 0.27 && roll < 0.074 ? RegionalGroundCover.Cover.JUNIPER : RegionalGroundCover.Cover.KEEP)
                );
            case FROSTLANDS -> patch < 0.06 && roll < 0.075
                ? RegionalGroundCover.Cover.STONE_LICHEN
                : (patch > 0.19 && roll < 0.08 && slope < 0.31 ? RegionalGroundCover.Cover.ALPINE_TUFT : RegionalGroundCover.Cover.KEEP);
            case GLACIAL_VALLEYS -> patch > 0.18 && roll < 0.12 && slope < 0.31
                ? RegionalGroundCover.Cover.ALPINE_TUFT
                : (patch < -0.045 && roll < 0.083 ? RegionalGroundCover.Cover.STONE_LICHEN : RegionalGroundCover.Cover.KEEP);
            case THORNLANDS -> patch > -0.06 && roll < 0.34
                ? RegionalGroundCover.Cover.THORN_SCRUB
                : (
                    patch < -0.18 && roll < 0.12
                        ? RegionalGroundCover.Cover.WORMWOOD
                        : (patch > -0.25 && roll < 0.22 ? RegionalGroundCover.Cover.DRY : RegionalGroundCover.Cover.KEEP)
                );
            case HAMADA -> patch < -0.1 && roll < 0.048
                ? RegionalGroundCover.Cover.STONE_LICHEN
                : (patch > 0.25 && roll < 0.055 ? RegionalGroundCover.Cover.THORN_SCRUB : RegionalGroundCover.Cover.KEEP);
            case SAND_SEA -> patch > 0.39 && roll < 0.024 && slope < 0.2 ? RegionalGroundCover.Cover.DRY : RegionalGroundCover.Cover.KEEP;
            case MEDITERRANEAN_SCRUBLAND -> patch > 0.04 && roll < 0.31
                ? RegionalGroundCover.Cover.JUNIPER
                : (
                    patch > -0.14 && roll < 0.118
                        ? RegionalGroundCover.Cover.DRY
                        : (patch < -0.23 && roll < 0.104 ? RegionalGroundCover.Cover.WORMWOOD : RegionalGroundCover.Cover.KEEP)
                );
            case TALLGRASS_SAVANNA -> patch < -0.24 && roll < 0.14
                ? RegionalGroundCover.Cover.THORN_SCRUB
                : (
                    patch > 0.05 && roll < 0.34 && slope < 0.32
                        ? RegionalGroundCover.Cover.FEATHER_GRASS
                        : (
                            patch > -0.10 && roll < 0.32 && slope < 0.32
                                ? RegionalGroundCover.Cover.TALL
                                : (patch > -0.22 && roll < 0.44 && slope < 0.32 ? RegionalGroundCover.Cover.TALL_DRY : RegionalGroundCover.Cover.KEEP)
                        )
                );
            case STEPPE -> patch > 0.03 && roll < 0.26 && slope < 0.31
                ? RegionalGroundCover.Cover.FEATHER_GRASS
                : (
                    patch < -0.18 && roll < 0.18
                        ? RegionalGroundCover.Cover.WORMWOOD
                        : (patch > -0.25 && roll < 0.24 ? RegionalGroundCover.Cover.DRY : RegionalGroundCover.Cover.KEEP)
                );
            case PRAIRIE -> patch > -0.05 && roll < 0.44 && slope < 0.32
                ? RegionalGroundCover.Cover.TALL
                : (
                    patch < -0.14 && roll < 0.22 && slope < 0.28
                        ? (corridor > 0.37 ? RegionalGroundCover.Cover.DAISY : RegionalGroundCover.Cover.DANDELION)
                        : (patch > -0.30 && roll < 0.24 ? RegionalGroundCover.Cover.SHORT : RegionalGroundCover.Cover.KEEP)
                );
            case HEATHLANDS -> patch > 0.085 && roll < 0.35
                ? RegionalGroundCover.Cover.HEATHER
                : (
                    patch > -0.15 && roll < 0.11
                        ? RegionalGroundCover.Cover.ALLIUM
                        : (patch < -0.27 && roll < 0.2 ? RegionalGroundCover.Cover.STONE_LICHEN : RegionalGroundCover.Cover.KEEP)
                );
            case FOREST_STEPPE -> patch > 0.12 && roll < 0.23
                ? RegionalGroundCover.Cover.WOODLAND_SHOOTS
                : (
                    patch < -0.21 && roll < 0.18
                        ? RegionalGroundCover.Cover.FEATHER_GRASS
                        : (patch > -0.07 && roll < 0.1 ? RegionalGroundCover.Cover.SHORT : RegionalGroundCover.Cover.KEEP)
                );
            case FLOODPLAIN_MEADOWS -> patch > 0.035 && roll < 0.33
                ? RegionalGroundCover.Cover.SEDGE
                : (
                    patch < -0.18 && roll < 0.19
                        ? RegionalGroundCover.Cover.DAISY
                        : (patch > -0.16 && roll < 0.15 && slope < 0.25 ? RegionalGroundCover.Cover.TALL : RegionalGroundCover.Cover.KEEP)
                );
            case LIMESTONE_GRASSLANDS -> ground != null && (RegionalSurface.isStone(ground) || ground.is(Blocks.CALCITE) || ground.is(Blocks.GRAVEL))
                ? (patch > 0.08 && roll < 0.26 ? RegionalGroundCover.Cover.STONE_LICHEN : RegionalGroundCover.Cover.KEEP)
                : (
                    patch > 0.14 && roll < 0.21
                        ? RegionalGroundCover.Cover.SHORT
                        : (
                            patch < -0.12 && roll < 0.22
                                ? (corridor > 0.36 ? RegionalGroundCover.Cover.DANDELION : RegionalGroundCover.Cover.DAISY)
                                : (patch > 0.22 && roll < 0.3 ? RegionalGroundCover.Cover.STONE_LICHEN : RegionalGroundCover.Cover.KEEP)
                        )
                );
            case OTHER -> b == BiomeKind.MEADOW && temp > -0.37 && patch > 0.23 && roll < 0.15
                ? RegionalGroundCover.Cover.TALL
                : (
                    b == BiomeKind.STONY_PEAKS && temp < 0.16 && patch > 0.27 && roll < 0.1
                        ? RegionalGroundCover.Cover.ALPINE_TUFT
                        : RegionalGroundCover.Cover.KEEP
                );
        };
    }

    private static RegionalGroundCover.Cover woodland(BiomeKind b, double t, double wet, double slope, double corridor, double patch, double roll) {
        return switch (b) {
            case BIRCH_FOREST -> patch > 0.2 && corridor > 0.14 && slope < 0.31 && roll < 0.37
                ? RegionalGroundCover.Cover.TALL
                : (
                    patch > 0.06 && roll < 0.17
                        ? RegionalGroundCover.Cover.WOODLAND_SHOOTS
                        : (patch < -0.15 && roll < 0.14 ? RegionalGroundCover.Cover.SHORT : RegionalGroundCover.Cover.KEEP)
                );
            case TAIGA, OLD_GROWTH_PINE_TAIGA -> t > -0.54 && wet > -0.1 && patch > 0.16 && roll < 0.3
                ? (wet > 0.23 && patch > 0.29 && roll > 0.16 ? RegionalGroundCover.Cover.LARGE_FERN : RegionalGroundCover.Cover.FERN)
                : (wet > 0.12 && patch < -0.19 && roll < 0.15 ? RegionalGroundCover.Cover.MOSS : RegionalGroundCover.Cover.KEEP);
            case SHIELD -> patch < -0.17 && roll < 0.19
                ? RegionalGroundCover.Cover.STONE_LICHEN
                : (wet > 0.07 && patch > 0.12 && roll < 0.23 ? RegionalGroundCover.Cover.FERN : RegionalGroundCover.Cover.KEEP);
            case JUNGLE, BAMBOO_JUNGLE -> wet > 0.29 && patch > 0.2 && roll < 0.24
                ? (slope < 0.23 && corridor > 0.27 && roll < 0.12 ? RegionalGroundCover.Cover.LARGE_FERN : RegionalGroundCover.Cover.FERN)
                : (patch < -0.3 && wet > 0.42 && roll < 0.11 ? RegionalGroundCover.Cover.MOSS : RegionalGroundCover.Cover.KEEP);
            default -> RegionalGroundCover.Cover.KEEP;
        };
    }

    static boolean support(RegionalGroundCover.Cover c, BlockState ground) {
        if (c.kind != null) {
            return RegionalPlants.substrate(c.kind, ground) && !ground.is(Blocks.SNOW_BLOCK);
        }

        boolean earth = RegionalSurface.isEarth(ground);

        return switch (c) {
            case SHORT, TALL, FERN, LARGE_FERN, DAISY, DANDELION, ALLIUM -> earth || ground.is(Blocks.MOSS_BLOCK) || ground.is(Blocks.PALE_MOSS_BLOCK);
            case DRY, TALL_DRY -> earth || RegionalSurface.isSand(ground) || ground.is(Blocks.TERRACOTTA);
            case MOSS, PALE_MOSS -> earth || RegionalSurface.isStone(ground) || ground.is(Blocks.MOSS_BLOCK) || ground.is(Blocks.PALE_MOSS_BLOCK);
            default -> false;
        };
    }

    private static boolean screened(BlockState above) {
        return above.isSolid() || above.getBlock() instanceof LeavesBlock;
    }

    private static boolean tall(RegionalGroundCover.Cover cover) {
        return cover == RegionalGroundCover.Cover.TALL || cover == RegionalGroundCover.Cover.LARGE_FERN;
    }

    static BlockState state(RegionalGroundCover.Cover cover) {
        if (cover.kind != null) {
            return RegionalPlants.state(cover.kind);
        }

        return switch (cover) {
            case SHORT -> Blocks.SHORT_GRASS.defaultBlockState();
            case TALL -> Blocks.TALL_GRASS.defaultBlockState();
            case DRY -> Blocks.SHORT_DRY_GRASS.defaultBlockState();
            case TALL_DRY -> Blocks.TALL_DRY_GRASS.defaultBlockState();
            case FERN -> Blocks.FERN.defaultBlockState();
            case LARGE_FERN -> Blocks.LARGE_FERN.defaultBlockState();
            case MOSS -> Blocks.MOSS_CARPET.defaultBlockState();
            case PALE_MOSS -> Blocks.PALE_MOSS_CARPET.defaultBlockState();
            case DAISY -> Blocks.OXEYE_DAISY.defaultBlockState();
            case DANDELION -> Blocks.DANDELION.defaultBlockState();
            case ALLIUM -> Blocks.ALLIUM.defaultBlockState();
            default -> throw new IllegalArgumentException("Unmapped cover: " + cover);
        };
    }

    private static boolean wooded(BiomeKind b) {
        return switch (b) {
            case BIRCH_FOREST, TAIGA, OLD_GROWTH_PINE_TAIGA, SHIELD, JUNGLE, BAMBOO_JUNGLE, FOREST, DARK_FOREST, DAPPLED_FOREST, FLOWER_FOREST, SNOWY_TAIGA, GROVE -> true;
            default -> false;
        };
    }

    private static double at(long seed, int x, int z) {
        long h = seed ^ x * -7046029254386353131L ^ z * 7146057691288625177L;
        h = (h ^ h >>> 30) * -4658895280553007687L;
        h = (h ^ h >>> 27) * -7723592293110705685L;
        return ((h ^ h >>> 31) >>> 11) * 1.110223E-16F;
    }

    enum Cover {
        KEEP,
        SHORT,
        TALL,
        DRY,
        TALL_DRY,
        FERN,
        LARGE_FERN,
        MOSS,
        PALE_MOSS,
        DAISY,
        DANDELION,
        ALLIUM,
        FEATHER_GRASS(RegionalPlants.Kind.FEATHER_GRASS),
        THORN_SCRUB(RegionalPlants.Kind.THORN_SCRUB),
        HEATHER(RegionalPlants.Kind.HEATHER),
        SEDGE(RegionalPlants.Kind.SEDGE),
        WORMWOOD(RegionalPlants.Kind.WORMWOOD),
        JUNIPER(RegionalPlants.Kind.JUNIPER),
        TUNDRA_SHRUB(RegionalPlants.Kind.TUNDRA_SHRUB),
        ALPINE_TUFT(RegionalPlants.Kind.ALPINE_TUFT),
        STONE_LICHEN(RegionalPlants.Kind.STONE_LICHEN),
        WOODLAND_SHOOTS(RegionalPlants.Kind.WOODLAND_SHOOTS);

        final RegionalPlants.Kind kind;

        Cover() {
            this(null);
        }

        Cover(RegionalPlants.Kind kind) {
            this.kind = kind;
        }
    }
}
