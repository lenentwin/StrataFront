package dev.stratafront.world;

import dev.stratafront.terrain.BiomeKind;
import dev.stratafront.terrain.BiomeTransitions;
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

    public record GroundPlant(BlockState lower, BlockState upper) {
        public boolean isTall() {
            return this.upper != null;
        }
    }

    /**
     * Chunk-free exact deterministic ground cover sampler for LOD/SGVK renderers.
     * Mirrors {@link #place} without requiring a {@link ChunkAccess}.
     */
    public static GroundPlant sampleColumn(
        TerrainEngine terrain, long seed, int x, int z, TerrainEngine.Column col, BlockState ground, boolean canopyScreened
    ) {
        if (!terrain.settings().regionalIdentityEnabled() || col == null || ground == null || !canDecorate(col)) {
            return null;
        }
        RegionalHabitat.Region region = BiomeTransitions.resolveSurfaceRegion(terrain, seed, x, z, col);
        RegionalGroundCover.Cover cover = choose(seed, x, z, col, region, ground);
        if (cover == RegionalGroundCover.Cover.KEEP
            || !support(cover, ground)
            || terrain.microgeomorphology().blocksTreeAt(x, z)) {
            return null;
        }
        if (cover == RegionalGroundCover.Cover.TALL && NaturalTransitions.meadowGlade(terrain, seed, x, z, col) > 0.6) {
            return null;
        }
        if (tall(cover) && wooded(col.biome()) && canopyScreened) {
            return null;
        }
        BlockState plantState = state(cover);
        if (tall(cover)) {
            return new GroundPlant(
                plantState.setValue(BlockStateProperties.DOUBLE_BLOCK_HALF, DoubleBlockHalf.LOWER),
                plantState.setValue(BlockStateProperties.DOUBLE_BLOCK_HALF, DoubleBlockHalf.UPPER)
            );
        }
        return new GroundPlant(plantState, null);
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
                            RegionalHabitat.Region region = BiomeTransitions.resolveSurfaceRegion(terrain, seed, x, z, col);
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
                case OCEAN, DEEP_OCEAN, FROZEN_OCEAN, COLD_OCEAN, DEEP_COLD_OCEAN,
                     BEACH, STONY_SHORE, FROZEN_RIVER, RIVER,
                     WHITE_CLIFFS, SEA_CLIFFS, TSINGY_SPIRES, VOLCANIC_CALDERA,
                     BRYCE_HOODOOS, DESERT_OASIS, SWAMP, MANGROVE_SWAMP, SALT_DESERT -> false;
                // Allow Yellowstone outer ecotone border (ecotone > 0.45) to blend neighboring prairie/steppe flora smoothly!
                case YELLOWSTONE_BASIN -> c.ecotone() > 0.45;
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
        if (corridor < 0.045) {
            return RegionalGroundCover.Cover.KEEP;
        }

        boolean rock = isRock(ground);
        boolean snowBlock = ground != null && ground.is(Blocks.SNOW_BLOCK);
        double patch = 0.68 * TerrainNoise.simplex(seed ^ 5967049098794998659L, x + bend, z, 19.0)
            + 0.32 * TerrainNoise.simplex(seed ^ -5387505128507355745L, x, z + bend, 7.0);
        double roll = at(seed ^ 5394009215578218591L, x, z);
        if (b == BiomeKind.BIRCH_FOREST
            || b == BiomeKind.TAIGA
            || b == BiomeKind.OLD_GROWTH_PINE_TAIGA
            || b == BiomeKind.JUNGLE
            || b == BiomeKind.BAMBOO_JUNGLE
            || b == BiomeKind.SHIELD) {
            RegionalGroundCover.Cover woodland = woodland(b, temp, wet, slope, corridor, patch, roll, rock);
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
            case TUNDRA -> rock
                ? (((slope > 0.24 || patch < -0.18) && roll < 0.26) || roll < 0.18 ? RegionalGroundCover.Cover.STONE_LICHEN : RegionalGroundCover.Cover.KEEP)
                : (
                    slope > 0.28 || patch < -0.22
                        ? (roll < 0.18 ? RegionalGroundCover.Cover.ALPINE_TUFT : (roll < 0.28 ? RegionalGroundCover.Cover.TUNDRA_SHRUB : RegionalGroundCover.Cover.KEEP))
                        : (
                            !snowBlock && wet > -0.05 && patch > 0.08 && roll < 0.34
                                ? RegionalGroundCover.Cover.PALE_MOSS
                                : (
                                    patch > -0.10 && roll < 0.30
                                        ? RegionalGroundCover.Cover.TUNDRA_SHRUB
                                        : (roll < 0.14 ? RegionalGroundCover.Cover.ALPINE_TUFT : RegionalGroundCover.Cover.KEEP)
                                )
                        )
                );
            case SUBARCTIC_WOODLAND -> patch > 0.10 && roll < 0.38
                ? RegionalGroundCover.Cover.TUNDRA_SHRUB
                : (
                    !snowBlock && patch < -0.18 && wet > 0.0 && roll < 0.32
                        ? RegionalGroundCover.Cover.PALE_MOSS
                        : (
                            patch > -0.20 && slope < 0.32 && roll < 0.20
                                ? RegionalGroundCover.Cover.JUNIPER
                                : (roll < 0.12 ? RegionalGroundCover.Cover.ALPINE_TUFT : RegionalGroundCover.Cover.KEEP)
                        )
                );
            case FROSTLANDS -> rock
                ? (patch < 0.16 && roll < 0.22 ? RegionalGroundCover.Cover.STONE_LICHEN : RegionalGroundCover.Cover.KEEP)
                : (
                    patch > 0.06 && roll < 0.24 && slope < 0.34
                        ? RegionalGroundCover.Cover.ALPINE_TUFT
                        : (patch > -0.16 && roll < 0.14 && slope < 0.30 ? RegionalGroundCover.Cover.TUNDRA_SHRUB : RegionalGroundCover.Cover.KEEP)
                );
            case GLACIAL_VALLEYS -> rock
                ? (patch < 0.05 && roll < 0.24 ? RegionalGroundCover.Cover.STONE_LICHEN : RegionalGroundCover.Cover.KEEP)
                : (
                    patch > 0.05 && roll < 0.28 && slope < 0.34
                        ? RegionalGroundCover.Cover.ALPINE_TUFT
                        : (
                            !snowBlock && patch < -0.18 && wet > 0.0 && roll < 0.22
                                ? RegionalGroundCover.Cover.PALE_MOSS
                                : (roll < 0.12 && slope < 0.30 ? RegionalGroundCover.Cover.TUNDRA_SHRUB : RegionalGroundCover.Cover.KEEP)
                        )
                );
            case THORNLANDS -> patch > -0.10 && roll < 0.38
                ? RegionalGroundCover.Cover.THORN_SCRUB
                : (
                    patch < -0.16 && roll < 0.20
                        ? RegionalGroundCover.Cover.WORMWOOD
                        : (patch > -0.28 && roll < 0.28 ? RegionalGroundCover.Cover.DRY : RegionalGroundCover.Cover.KEEP)
                );
            case HAMADA -> rock
                ? (
                    patch < 0.0 && roll < 0.12
                        ? RegionalGroundCover.Cover.STONE_LICHEN
                        : (patch > 0.18 && roll < 0.10 ? RegionalGroundCover.Cover.THORN_SCRUB : RegionalGroundCover.Cover.KEEP)
                )
                : (
                    patch > 0.18 && roll < 0.12
                        ? RegionalGroundCover.Cover.THORN_SCRUB
                        : (patch < -0.16 && roll < 0.08 ? RegionalGroundCover.Cover.DRY : RegionalGroundCover.Cover.KEEP)
                );
            case SAND_SEA -> patch > 0.30 && roll < 0.05 && slope < 0.24 ? RegionalGroundCover.Cover.DRY : RegionalGroundCover.Cover.KEEP;
            case MEDITERRANEAN_SCRUBLAND -> patch > 0.12
                ? (
                    roll < 0.31
                        ? RegionalGroundCover.Cover.JUNIPER
                        : (
                            roll < 0.60
                                ? RegionalGroundCover.Cover.SHORT
                                : (
                                    roll < 0.67 && corridor > 0.42
                                        ? RegionalGroundCover.Cover.DAISY
                                        : (roll < 0.71 ? RegionalGroundCover.Cover.WORMWOOD : RegionalGroundCover.Cover.KEEP)
                                )
                        )
                )
                : (
                    patch > -0.18
                        ? (
                            roll < 0.38
                                ? RegionalGroundCover.Cover.SHORT
                                : (
                                    roll < 0.50
                                        ? RegionalGroundCover.Cover.JUNIPER
                                        : (
                                            roll < 0.56
                                                ? RegionalGroundCover.Cover.WORMWOOD
                                                : (roll < 0.61 && corridor > 0.38 ? RegionalGroundCover.Cover.DANDELION : RegionalGroundCover.Cover.KEEP)
                                        )
                                )
                        )
                        : (
                            roll < 0.25
                                ? RegionalGroundCover.Cover.WORMWOOD
                                : (
                                    roll < 0.40
                                        ? RegionalGroundCover.Cover.SHORT
                                        : (roll < 0.45 && corridor > 0.46 ? RegionalGroundCover.Cover.DAISY : RegionalGroundCover.Cover.KEEP)
                                )
                        )
                );
            case TALLGRASS_SAVANNA -> slope < 0.36
                ? (
                    patch < -0.28 && roll < 0.20
                        ? RegionalGroundCover.Cover.THORN_SCRUB
                        : (
                            patch > 0.10
                                ? (
                                    roll < 0.36
                                        ? RegionalGroundCover.Cover.TALL
                                        : (
                                            roll < 0.64
                                                ? RegionalGroundCover.Cover.FEATHER_GRASS
                                                : (roll < 0.84 ? RegionalGroundCover.Cover.SHORT : RegionalGroundCover.Cover.KEEP)
                                        )
                                )
                                : (
                                    patch > -0.20
                                        ? (
                                            roll < 0.32
                                                ? RegionalGroundCover.Cover.TALL
                                                : (
                                                    roll < 0.60
                                                        ? RegionalGroundCover.Cover.SHORT
                                                        : (roll < 0.72 ? RegionalGroundCover.Cover.FEATHER_GRASS : RegionalGroundCover.Cover.KEEP)
                                                )
                                        )
                                        : (
                                            roll < 0.38
                                                ? RegionalGroundCover.Cover.SHORT
                                                : (roll < 0.50 ? RegionalGroundCover.Cover.TALL : RegionalGroundCover.Cover.KEEP)
                                        )
                                )
                        )
                )
                : (
                    patch > 0.0 && roll < 0.32
                        ? RegionalGroundCover.Cover.SHORT
                        : (patch < -0.22 && roll < 0.16 ? RegionalGroundCover.Cover.THORN_SCRUB : RegionalGroundCover.Cover.KEEP)
                );
            case STEPPE -> slope < 0.36
                ? (
                    patch > 0.14
                        ? (
                            roll < 0.26
                                ? RegionalGroundCover.Cover.FEATHER_GRASS
                                : (
                                    roll < 0.58
                                        ? RegionalGroundCover.Cover.TALL
                                        : (roll < 0.80 ? RegionalGroundCover.Cover.SHORT : RegionalGroundCover.Cover.KEEP)
                                )
                        )
                        : (
                            patch > -0.18
                                ? (
                                    roll < 0.40
                                        ? RegionalGroundCover.Cover.SHORT
                                        : (
                                            roll < 0.54
                                                ? RegionalGroundCover.Cover.TALL
                                                : (
                                                    roll < 0.62
                                                        ? RegionalGroundCover.Cover.FEATHER_GRASS
                                                        : (
                                                            roll < 0.65 && corridor > 0.46
                                                                ? RegionalGroundCover.Cover.DANDELION
                                                                : (roll < 0.68 ? RegionalGroundCover.Cover.WORMWOOD : RegionalGroundCover.Cover.KEEP)
                                                        )
                                                )
                                        )
                                )
                                : (
                                    roll < 0.25
                                        ? RegionalGroundCover.Cover.WORMWOOD
                                        : (
                                            roll < 0.42
                                                ? RegionalGroundCover.Cover.SHORT
                                                : (roll < 0.45 && corridor > 0.48 ? RegionalGroundCover.Cover.DANDELION : RegionalGroundCover.Cover.KEEP)
                                        )
                                )
                        )
                )
                : (
                    patch < -0.15 && roll < 0.20
                        ? RegionalGroundCover.Cover.WORMWOOD
                        : (
                            roll < 0.30
                                ? RegionalGroundCover.Cover.SHORT
                                : (patch > 0.15 && roll < 0.44 ? RegionalGroundCover.Cover.FEATHER_GRASS : RegionalGroundCover.Cover.KEEP)
                        )
                );
            case PRAIRIE -> slope < 0.36
                ? (
                    patch > 0.08
                        ? (
                            roll < 0.54
                                ? RegionalGroundCover.Cover.TALL
                                : (
                                    roll < 0.78
                                        ? RegionalGroundCover.Cover.SHORT
                                        : (
                                            roll < 0.87
                                                ? (
                                                    corridor > 0.48
                                                        ? RegionalGroundCover.Cover.CORNFLOWER
                                                        : (corridor > 0.32 ? RegionalGroundCover.Cover.POPPY : RegionalGroundCover.Cover.DAISY)
                                                )
                                                : RegionalGroundCover.Cover.KEEP
                                        )
                                )
                        )
                        : (
                            patch > -0.18
                                ? (
                                    roll < 0.34
                                        ? RegionalGroundCover.Cover.TALL
                                        : (
                                            roll < 0.64
                                                ? RegionalGroundCover.Cover.SHORT
                                                : (
                                                    roll < 0.76
                                                        ? (
                                                            corridor > 0.46
                                                                ? RegionalGroundCover.Cover.ALLIUM
                                                                : (corridor > 0.28 ? RegionalGroundCover.Cover.DANDELION : RegionalGroundCover.Cover.CORNFLOWER)
                                                        )
                                                        : RegionalGroundCover.Cover.KEEP
                                                )
                                        )
                                )
                                : (
                                    roll < 0.36
                                        ? RegionalGroundCover.Cover.SHORT
                                        : (
                                            roll < 0.56
                                                ? (
                                                    corridor > 0.42
                                                        ? RegionalGroundCover.Cover.DAISY
                                                        : (corridor > 0.24 ? RegionalGroundCover.Cover.POPPY : RegionalGroundCover.Cover.DANDELION)
                                                )
                                                : RegionalGroundCover.Cover.KEEP
                                        )
                                )
                        )
                )
                : (
                    roll < 0.40
                        ? RegionalGroundCover.Cover.SHORT
                        : (patch < -0.15 && roll < 0.52 ? RegionalGroundCover.Cover.DANDELION : RegionalGroundCover.Cover.KEEP)
                );
            case HEATHLANDS -> rock
                ? (patch < 0.15 && roll < 0.34 ? RegionalGroundCover.Cover.STONE_LICHEN : RegionalGroundCover.Cover.KEEP)
                : (
                    patch > 0.08
                        ? (
                            roll < 0.46
                                ? RegionalGroundCover.Cover.HEATHER
                                : (
                                    roll < 0.62
                                        ? RegionalGroundCover.Cover.SHORT
                                        : (roll < 0.72 ? RegionalGroundCover.Cover.FERN : RegionalGroundCover.Cover.KEEP)
                                )
                        )
                        : (
                            patch > -0.18
                                ? (
                                    roll < 0.24
                                        ? RegionalGroundCover.Cover.HEATHER
                                        : (
                                            roll < 0.42
                                                ? RegionalGroundCover.Cover.SHORT
                                                : (
                                                    roll < 0.54
                                                        ? RegionalGroundCover.Cover.ALLIUM
                                                        : (roll < 0.62 ? RegionalGroundCover.Cover.FERN : RegionalGroundCover.Cover.KEEP)
                                                )
                                        )
                                )
                                : (
                                    roll < 0.22
                                        ? RegionalGroundCover.Cover.ALLIUM
                                        : (
                                            roll < 0.36
                                                ? RegionalGroundCover.Cover.FERN
                                                : (roll < 0.46 ? RegionalGroundCover.Cover.HEATHER : RegionalGroundCover.Cover.KEEP)
                                        )
                                )
                        )
                );
            case FOREST_STEPPE -> patch > 0.14
                ? (
                    roll < 0.32
                        ? RegionalGroundCover.Cover.WOODLAND_SHOOTS
                        : (
                            roll < 0.54
                                ? RegionalGroundCover.Cover.SHORT
                                : (
                                    roll < 0.68 && slope < 0.34
                                        ? RegionalGroundCover.Cover.TALL
                                        : (roll < 0.76 ? RegionalGroundCover.Cover.FERN : RegionalGroundCover.Cover.KEEP)
                                )
                        )
                )
                : (
                    patch > -0.16
                        ? (
                            roll < 0.32
                                ? RegionalGroundCover.Cover.SHORT
                                : (
                                    roll < 0.48
                                        ? RegionalGroundCover.Cover.WOODLAND_SHOOTS
                                        : (
                                            roll < 0.56
                                                ? RegionalGroundCover.Cover.FERN
                                                : (roll < 0.64 && slope < 0.34 ? RegionalGroundCover.Cover.FEATHER_GRASS : RegionalGroundCover.Cover.KEEP)
                                        )
                                )
                        )
                        : (
                            roll < 0.30
                                ? RegionalGroundCover.Cover.FEATHER_GRASS
                                : (roll < 0.44 ? RegionalGroundCover.Cover.SHORT : RegionalGroundCover.Cover.KEEP)
                        )
                );
            case FLOODPLAIN_MEADOWS -> patch > 0.08
                ? (
                    roll < 0.38
                        ? RegionalGroundCover.Cover.SEDGE
                        : (
                            roll < 0.62 && slope < 0.34
                                ? RegionalGroundCover.Cover.TALL
                                : (roll < 0.78 ? RegionalGroundCover.Cover.SHORT : RegionalGroundCover.Cover.KEEP)
                        )
                )
                : (
                    patch > -0.18
                        ? (
                            roll < 0.30
                                ? RegionalGroundCover.Cover.SHORT
                                : (
                                    roll < 0.48
                                        ? RegionalGroundCover.Cover.SEDGE
                                        : (
                                            roll < 0.58 && slope < 0.32
                                                ? RegionalGroundCover.Cover.TALL
                                                : (
                                                    roll < 0.67
                                                        ? (corridor > 0.34 ? RegionalGroundCover.Cover.CORNFLOWER : RegionalGroundCover.Cover.DAISY)
                                                        : RegionalGroundCover.Cover.KEEP
                                                )
                                        )
                                )
                        )
                        : (
                            roll < 0.28
                                ? RegionalGroundCover.Cover.DAISY
                                : (
                                    roll < 0.44
                                        ? RegionalGroundCover.Cover.CORNFLOWER
                                        : (roll < 0.54 ? RegionalGroundCover.Cover.SHORT : RegionalGroundCover.Cover.KEEP)
                                )
                        )
                );
            case LIMESTONE_GRASSLANDS -> rock
                ? (patch > -0.05 && roll < 0.36 ? RegionalGroundCover.Cover.STONE_LICHEN : RegionalGroundCover.Cover.KEEP)
                : (
                    patch > 0.10
                        ? (
                            roll < 0.48
                                ? RegionalGroundCover.Cover.SHORT
                                : (
                                    roll < 0.60
                                        ? RegionalGroundCover.Cover.DAISY
                                        : (roll < 0.68 ? RegionalGroundCover.Cover.CORNFLOWER : RegionalGroundCover.Cover.KEEP)
                                )
                        )
                        : (
                            patch > -0.18
                                ? (
                                    roll < 0.34
                                        ? RegionalGroundCover.Cover.SHORT
                                        : (
                                            roll < 0.48
                                                ? (corridor > 0.38 ? RegionalGroundCover.Cover.DANDELION : RegionalGroundCover.Cover.DAISY)
                                                : (roll < 0.58 ? RegionalGroundCover.Cover.CORNFLOWER : RegionalGroundCover.Cover.KEEP)
                                        )
                                )
                                : (
                                    roll < 0.26
                                        ? RegionalGroundCover.Cover.DANDELION
                                        : (
                                            roll < 0.40
                                                ? RegionalGroundCover.Cover.DAISY
                                                : (roll < 0.48 ? RegionalGroundCover.Cover.SHORT : RegionalGroundCover.Cover.KEEP)
                                        )
                                )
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

    private static RegionalGroundCover.Cover woodland(BiomeKind b, double t, double wet, double slope, double corridor, double patch, double roll, boolean rock) {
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
            case SHIELD -> rock && patch < -0.17 && roll < 0.19
                ? RegionalGroundCover.Cover.STONE_LICHEN
                : (wet > 0.07 && patch > 0.12 && roll < 0.23 ? RegionalGroundCover.Cover.FERN : RegionalGroundCover.Cover.KEEP);
            case JUNGLE, BAMBOO_JUNGLE -> wet > 0.29 && patch > 0.2 && roll < 0.24
                ? (slope < 0.23 && corridor > 0.27 && roll < 0.12 ? RegionalGroundCover.Cover.LARGE_FERN : RegionalGroundCover.Cover.FERN)
                : (patch < -0.3 && wet > 0.42 && roll < 0.11 ? RegionalGroundCover.Cover.MOSS : RegionalGroundCover.Cover.KEEP);
            default -> RegionalGroundCover.Cover.KEEP;
        };
    }

    private static boolean isRock(BlockState ground) {
        return ground != null && (RegionalSurface.isStone(ground) || ground.is(Blocks.MOSSY_COBBLESTONE));
    }

    static boolean support(RegionalGroundCover.Cover c, BlockState ground) {
        if (c.kind != null) {
            boolean snowAllowed = c == RegionalGroundCover.Cover.JUNIPER
                || c == RegionalGroundCover.Cover.TUNDRA_SHRUB
                || c == RegionalGroundCover.Cover.ALPINE_TUFT;
            return RegionalPlants.substrate(c.kind, ground) && (snowAllowed || !ground.is(Blocks.SNOW_BLOCK));
        }

        boolean earth = RegionalSurface.isEarth(ground);

        return switch (c) {
            case SHORT, TALL, FERN, LARGE_FERN, DAISY, DANDELION, ALLIUM, CORNFLOWER, POPPY ->
                earth || ground.is(Blocks.MOSS_BLOCK) || ground.is(Blocks.PALE_MOSS_BLOCK);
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
            case CORNFLOWER -> Blocks.CORNFLOWER.defaultBlockState();
            case POPPY -> Blocks.POPPY.defaultBlockState();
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
        CORNFLOWER,
        POPPY,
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
