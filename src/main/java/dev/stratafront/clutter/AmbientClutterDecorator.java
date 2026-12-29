package dev.stratafront.clutter;

import dev.stratafront.clutter.SandDriftBlock.Links;
import dev.stratafront.terrain.BiomeKind;
import dev.stratafront.terrain.RegionalHabitat;
import dev.stratafront.terrain.TerrainEngine;
import dev.stratafront.terrain.TerrainNoise;
import dev.stratafront.terrain.WorldOption;
import dev.stratafront.terrain.OreProspecting.PebbleClass;
import dev.stratafront.terrain.OreProspecting.RockMix;
import dev.stratafront.terrain.WoodlandBiomes.Weights;
import dev.stratafront.trees.NaturalTransitions;
import dev.stratafront.trees.SizedWoodParts;
import dev.stratafront.world.LakePlantDecorator;
import dev.stratafront.world.LocalBoulders;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.BlockPos.MutableBlockPos;
import net.minecraft.core.Direction.Axis;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.RotatedPillarBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;

public final class AmbientClutterDecorator {
    private static final Direction[] HORIZONTAL = new Direction[]{Direction.NORTH, Direction.EAST, Direction.SOUTH, Direction.WEST};
    private static final int[][] GLADE_RIM_CANDIDATES = new int[][]{{2, 2}, {13, 2}, {2, 13}, {13, 13}, {7, 2}, {2, 8}};
    private static final int SNAG_CLUSTER_CELL_CHUNKS = 3;
    private static final int[][] LAKESHORE_SNAG_CANDIDATES = new int[][]{{4, 4}, {11, 4}, {4, 11}, {11, 11}, {7, 4}, {4, 8}, {11, 8}, {8, 11}};
    private static final int[][] SNAG_CLUSTER_OFFSETS = new int[][]{
        {0, 0}, {2, 1}, {-2, 1}, {1, -2}, {-1, -2}, {3, -1}, {-3, -1}, {0, 3}, {0, -3}, {2, -2}, {-2, 2}
    };

    private AmbientClutterDecorator() {
    }

    static boolean availableWater(BlockState state, boolean protectPlants) {
        if (protectPlants && !state.is(Blocks.WATER)) {
            return false;
        }

        FluidState fluid = state.getFluidState();
        return fluid.is(Fluids.WATER) && fluid.isSource();
    }

    public static void place(ChunkAccess chunk, TerrainEngine terrain, long seed, List<BoundingBox> structureBoxes) {
        int x0 = chunk.getPos().getMinBlockX();
        int z0 = chunk.getPos().getMinBlockZ();
        MutableBlockPos pos = new MutableBlockPos();
        double meadowFlowerDensity = terrain.settings().option(WorldOption.MEADOW_FLOWERS);
        double gapsOption = terrain.settings().option(WorldOption.FOREST_GAPS);
        boolean woodlandBiomes = terrain.settings().woodlandBiomesEnabled();
        boolean waterWindTraces = terrain.settings().waterWindTracesEnabled();
        boolean oceanRework = terrain.settings().oceanReworkEnabled();
        boolean riverRework = terrain.settings().riverReworkEnabled();
        placeChunkMicroFeatures(chunk, terrain, seed, x0, z0, structureBoxes, pos);

        for (int lz = 0; lz < 16; lz++) {
            int bz = z0 + lz;

            for (int lx = 0; lx < 16; lx++) {
                int bx = x0 + lx;
                TerrainEngine.Column col = terrain.sample(bx, bz);
                if (terrain.settings().isV4OrLater()
                    && (terrain.wonderAt(bx, bz).present()
                        || (col.biome() == BiomeKind.YELLOWSTONE_BASIN && terrain.yellowstoneAt(bx, bz).present())
                        || (col.biome() == BiomeKind.SALT_DESERT && terrain.saltDesertLakeAt(bx, bz).present()))) {
                    continue;
                }
                int surfaceY = col.height();
                if (surfaceY >= chunk.getMinY() + 2 && surfaceY < chunk.getMaxY() - 2) {
                    int y = surfaceY + 1;
                    if (!inStructure(structureBoxes, bx, y, bz)) {
                        double slope = col.slope();
                        if (!(slope > 0.68)) {
                            BlockState below = chunk.getBlockState(pos.set(bx, surfaceY, bz));
                            if (isNaturalSupport(below)) {
                                BlockState at = chunk.getBlockState(pos.set(bx, y, bz));
                                boolean isAir = at.isAir();
                                boolean isWater = !isAir && availableWater(at, !col.lake() && !col.river() ? oceanRework : riverRework);
                                if (isAir || isWater) {
                                    int waterDepth = col.waterLevel() > surfaceY ? col.waterLevel() - surfaceY : 0;
                                    if (!isWater || waterDepth <= 3) {
                                        long h = hash(seed ^ 1276619235L, bx, bz);
                                        double roll = unit(h);
                                        double cluster = patch(seed ^ 7451602L, bx, bz, 18.0);
                                        BiomeKind biome = col.biome();
                                        if (isWater) {
                                            if (!isCoastal(biome) || !below.is(Blocks.SAND) && !below.is(Blocks.GRAVEL)) {
                                                if (col.river() || col.riverInfluence() > 0.15 || col.lake() || col.lakeShoreline() > 0.05) {
                                                    if (cluster > 0.38 && roll < 0.17) {
                                                        int cnt = 2 + (int)(unit(mix(h + 3L)) * 6.8);
                                                        GroundClutterBlock pebble = riverPebbleBlock(terrain, col, seed, bx, bz, waterWindTraces);
                                                        chunk.setBlockState(pos.set(bx, y, bz), pebble.withCount(cnt, true));
                                                    } else if (isSwamp(biome) && waterDepth == 1 && cluster > 0.62 && roll < 0.22) {
                                                        int cnt = 1 + (int)(unit(mix(h + 23L)) * 2.6);
                                                        chunk.setBlockState(pos.set(bx, y, bz), ClutterBlocks.DRIFTWOOD_ROOTS.withCount(cnt, true));
                                                    }
                                                }
                                            } else if (cluster > 0.44 && roll < 0.068) {
                                                int cnt = 1 + (int)(unit(mix(h + 1L)) * 3.8);
                                                chunk.setBlockState(pos.set(bx, y, bz), ClutterBlocks.SEASHELLS.withCount(cnt, true));
                                            } else if (col.temperature() > 0.05 && cluster > 0.56 && roll < 0.098) {
                                                int cnt = 1 + (int)(unit(mix(h + 21L)) * 2.8);
                                                chunk.setBlockState(pos.set(bx, y, bz), ClutterBlocks.STARFISH.withCount(cnt, true));
                                            } else if (col.temperature() > 0.25 && cluster > 0.52 && roll < 0.132) {
                                                int cnt = 1 + (int)(unit(mix(h + 22L)) * 3.5);
                                                chunk.setBlockState(pos.set(bx, y, bz), ClutterBlocks.CORAL_RUBBLE.withCount(cnt, true));
                                            } else if (cluster > 0.36 && roll < 0.19) {
                                                int cnt = 1 + (int)(unit(mix(h + 2L)) * 5.8);
                                                chunk.setBlockState(pos.set(bx, y, bz), ClutterBlocks.RIVER_PEBBLES.withCount(cnt, true));
                                            }
                                        } else {
                                            boolean alpineSnowZone = surfaceY > terrain.bounds().seaLevel() + 120 && below.is(Blocks.SNOW_BLOCK);
                                            if ((isSnowy(biome) || alpineSnowZone)
                                                && slope <= 0.52
                                                && (
                                                    below.is(Blocks.GRASS_BLOCK)
                                                        || below.is(Blocks.SNOW_BLOCK)
                                                        || below.is(Blocks.STONE)
                                                        || below.is(Blocks.PODZOL)
                                                        || below.is(Blocks.ANDESITE)
                                                        || below.is(Blocks.DIORITE)
                                                )) {
                                                double driftWave = patch(seed ^ 5311985L, (int)(bx * 1.3 + bz * 0.4), (int)(bz * 0.65 - bx * 0.25), 14.0);
                                                if (driftWave > 0.36) {
                                                    int layers = 1 + Math.clamp(Math.round((driftWave - 0.36) * 8.5), 0, 5);
                                                    if (below.is(Blocks.SNOW_BLOCK) || layers >= 2) {
                                                        chunk.setBlockState(
                                                            pos.set(bx, y, bz),
                                                            (BlockState)Blocks.SNOW.defaultBlockState().setValue(BlockStateProperties.LAYERS, layers)
                                                        );
                                                        continue;
                                                    }
                                                }
                                            }

                                            // Coastal & Salt Desert flora (v4+): 1:1 synced with SGVK via shared CoastalFlora sampler
                                            if (terrain.settings().isV4OrLater()) {
                                                dev.stratafront.world.CoastalFlora.Plant coastPlant =
                                                    dev.stratafront.world.CoastalFlora.sampleColumn(terrain, seed, bx, bz, col, below, 1);
                                                if (coastPlant != null) {
                                                    if (coastPlant.isTall()) {
                                                        if (y + 1 < chunk.getMaxY() && chunk.getBlockState(pos.set(bx, y + 1, bz)).isAir()) {
                                                            chunk.setBlockState(pos.set(bx, y, bz), coastPlant.lower());
                                                            chunk.setBlockState(pos.set(bx, y + 1, bz), coastPlant.upper());
                                                        }
                                                    } else {
                                                        chunk.setBlockState(pos.set(bx, y, bz), coastPlant.lower());
                                                    }
                                                    continue;
                                                }
                                            }

                                            if (biome == BiomeKind.BEACH
                                                || surfaceY <= terrain.bounds().seaLevel() + 10
                                                    && slope <= 0.4
                                                    && (below.is(Blocks.COARSE_DIRT) || below.is(Blocks.ROOTED_DIRT) || below.is(Blocks.GRASS_BLOCK))
                                                    && hasNearbySand(chunk, lx, surfaceY, lz, x0, z0, pos)) {
                                                if (below.is(Blocks.SAND)) {
                                                    if (cluster > 0.48 && roll < 0.068) {
                                                        int cnt = 1 + (int)(unit(mix(h + 4L)) * 3.6);
                                                        chunk.setBlockState(pos.set(bx, y, bz), ClutterBlocks.SEASHELLS.withCount(cnt, false));
                                                        continue;
                                                    }

                                                    if (col.temperature() > 0.05 && cluster > 0.62 && roll < 0.095) {
                                                        int cnt = 1 + (int)(unit(mix(h + 24L)) * 2.6);
                                                        chunk.setBlockState(pos.set(bx, y, bz), ClutterBlocks.STARFISH.withCount(cnt, false));
                                                        continue;
                                                    }

                                                    if (col.temperature() > 0.25 && cluster > 0.6 && roll < 0.12) {
                                                        int cnt = 1 + (int)(unit(mix(h + 25L)) * 3.2);
                                                        chunk.setBlockState(pos.set(bx, y, bz), ClutterBlocks.CORAL_RUBBLE.withCount(cnt, false));
                                                        continue;
                                                    }

                                                    if (cluster > 0.58 && roll < 0.145) {
                                                        int cnt = 1 + (int)(unit(mix(h + 26L)) * 2.8);
                                                        chunk.setBlockState(pos.set(bx, y, bz), ClutterBlocks.DRIFTWOOD_ROOTS.withCount(cnt, false));
                                                        continue;
                                                    }

                                                    if (!terrain.settings().isV4OrLater() && surfaceY >= terrain.bounds().seaLevel() + 2 && cluster > 0.62 && roll < 0.19) {
                                                        chunk.setBlockState(pos.set(bx, y, bz), Blocks.SHORT_DRY_GRASS.defaultBlockState());
                                                    }
                                                    continue;
                                                }
                                                if (below.is(Blocks.GRAVEL) && cluster > 0.40 && roll < 0.18) {
                                                    int cnt = 2 + (int)(unit(mix(h + 33L)) * 5.2);
                                                    chunk.setBlockState(pos.set(bx, y, bz), ClutterBlocks.RIVER_PEBBLES.withCount(cnt, false));
                                                    continue;
                                                }

                                                if (below.is(Blocks.COARSE_DIRT) || below.is(Blocks.ROOTED_DIRT) || below.is(Blocks.GRASS_BLOCK)) {
                                                    int sandDist = distanceToSand(chunk, lx, surfaceY, lz, x0, z0, pos);
                                                    if (sandDist <= 3) {
                                                        double driftNoise = patch(seed ^ 5918065L, bx, bz, 6.5);
                                                        double driftChance = sandDist == 1 ? 0.68 : (sandDist == 2 ? 0.44 : 0.22);
                                                        if (driftNoise > 0.24 && roll < driftChance) {
                                                            int layers = sandDist == 1 && driftNoise > 0.58 ? 2 : 1;
                                                            if (sandDist == 1 && driftNoise > 0.78) {
                                                                layers = 3;
                                                            }

                                                            chunk.setBlockState(
                                                                pos.set(bx, y, bz), ClutterBlocks.SAND_DRIFT.withState(layers, false, false, false, false)
                                                            );
                                                            continue;
                                                        }

                                                        if ((below.is(Blocks.COARSE_DIRT) || below.is(Blocks.ROOTED_DIRT)) && roll < 0.78) {
                                                            int cnt = 2 + (int)(unit(mix(h + 34L)) * 5.6);
                                                            GroundClutterBlock peb = (h & 3L) == 0L
                                                                ? ClutterBlocks.RIVER_PEBBLES
                                                                : ClutterBlocks.SANDSTONE_PEBBLES;
                                                            chunk.setBlockState(pos.set(bx, y, bz), peb.withCount(cnt, false));
                                                            continue;
                                                        }
                                                    }
                                                }

                                                if (biome == BiomeKind.BEACH) {
                                                    continue;
                                                }
                                            }

                                            if (biome != BiomeKind.STONY_SHORE && (biome != BiomeKind.SEA_CLIFFS || surfaceY > terrain.bounds().seaLevel() + 4)
                                                )
                                             {
                                                if ((col.riverInfluence() > 0.16 || col.lakeShoreline() > 0.08 || isSwamp(biome)) && slope <= 0.48) {
                                                    if (below.is(Blocks.GRAVEL) || below.is(Blocks.SAND) || below.is(Blocks.CLAY) || below.is(Blocks.MUD)) {
                                                        if (cluster > 0.36 && roll < 0.16) {
                                                            int cnt = 2 + (int)(unit(mix(h + 7L)) * 6.8);
                                                            GroundClutterBlock pebble = riverPebbleBlock(terrain, col, seed, bx, bz, waterWindTraces);
                                                            chunk.setBlockState(pos.set(bx, y, bz), pebble.withCount(cnt, false));
                                                            continue;
                                                        }

                                                        if (cluster > 0.52 && roll < 0.21) {
                                                            int cnt = 1 + (int)(unit(mix(h + 8L)) * 3.2);
                                                            chunk.setBlockState(pos.set(bx, y, bz), ClutterBlocks.FALLEN_TWIGS.withCount(cnt, false));
                                                            continue;
                                                        }
                                                    }

                                                    if (((isSwamp(biome) || col.temperature() > -0.1) && below.is(Blocks.GRASS_BLOCK) || below.is(Blocks.MUD))
                                                        && cluster > 0.68
                                                        && roll < 0.032) {
                                                        chunk.setBlockState(pos.set(bx, y, bz), Blocks.FIREFLY_BUSH.defaultBlockState());
                                                        continue;
                                                    }
                                                }

                                                if (isArid(biome)) {
                                                    if (cluster > 0.44 && roll < 0.105) {
                                                        int cnt = 1 + (int)(unit(mix(h + 9L)) * 6.6);
                                                        chunk.setBlockState(pos.set(bx, y, bz), ClutterBlocks.SANDSTONE_PEBBLES.withCount(cnt, false));
                                                    } else if (biome == BiomeKind.DESERT && below.is(Blocks.SAND) && cluster > 0.58 && roll < 0.145) {
                                                        chunk.setBlockState(
                                                            pos.set(bx, y, bz),
                                                            (roll < 0.132 ? Blocks.SHORT_DRY_GRASS : Blocks.TALL_DRY_GRASS).defaultBlockState()
                                                        );
                                                    } else if (biome == BiomeKind.DESERT
                                                        && below.is(Blocks.SAND)
                                                        && cluster > 0.72
                                                        && roll < 0.153
                                                        && y + 4 < chunk.getMaxY()
                                                        && hasOpenCactusSpace(chunk, bx, y, bz, x0, z0, pos)) {
                                                        int ch = 2 + Math.floorMod(mix(h + 31L), 3);

                                                        for (int cy = 0; cy < ch; cy++) {
                                                            chunk.setBlockState(pos.set(bx, y + cy, bz), Blocks.CACTUS.defaultBlockState());
                                                        }

                                                        if ((h & 3L) != 0L) {
                                                            chunk.setBlockState(pos.set(bx, y + ch, bz), Blocks.CACTUS_FLOWER.defaultBlockState());
                                                        }
                                                    } else if (biome == BiomeKind.WOODED_BADLANDS) {
                                                        boolean sandSoil = below.is(Blocks.RED_SAND) || below.is(Blocks.SAND);
                                                        boolean mesaEarth = below.is(Blocks.GRASS_BLOCK)
                                                            || below.is(Blocks.COARSE_DIRT)
                                                            || below.is(Blocks.ROOTED_DIRT);
                                                        if (mesaEarth && cluster > 0.3 && roll < 0.28) {
                                                            chunk.setBlockState(
                                                                pos.set(bx, y, bz),
                                                                (roll < 0.21 ? Blocks.SHORT_DRY_GRASS : Blocks.TALL_DRY_GRASS).defaultBlockState()
                                                            );
                                                        } else if (sandSoil && cluster > 0.44 && roll < 0.19) {
                                                            chunk.setBlockState(
                                                                pos.set(bx, y, bz),
                                                                (roll < 0.14 ? Blocks.SHORT_DRY_GRASS : Blocks.DEAD_BUSH).defaultBlockState()
                                                            );
                                                        } else if (sandSoil
                                                            && cluster > 0.7
                                                            && roll < 0.205
                                                            && y + 4 < chunk.getMaxY()
                                                            && hasOpenCactusSpace(chunk, bx, y, bz, x0, z0, pos)) {
                                                            int ch = 2 + Math.floorMod(mix(h + 31L), 3);

                                                            for (int cy = 0; cy < ch; cy++) {
                                                                chunk.setBlockState(pos.set(bx, y + cy, bz), Blocks.CACTUS.defaultBlockState());
                                                            }

                                                            if ((h & 3L) != 0L) {
                                                                chunk.setBlockState(pos.set(bx, y + ch, bz), Blocks.CACTUS_FLOWER.defaultBlockState());
                                                            }
                                                        } else if (mesaEarth && cluster > 0.5 && roll < 0.34) {
                                                            int cnt = 1 + (int)(unit(mix(h + 10L)) * 3.0);
                                                            chunk.setBlockState(pos.set(bx, y, bz), ClutterBlocks.FALLEN_TWIGS.withCount(cnt, false));
                                                        } else if (cluster > 0.54 && roll < 0.38) {
                                                            int cnt = 1 + (int)(unit(mix(h + 19L)) * 4.5);
                                                            chunk.setBlockState(pos.set(bx, y, bz), ClutterBlocks.SANDSTONE_PEBBLES.withCount(cnt, false));
                                                        }
                                                    } else if (biome != BiomeKind.DESERT && below.is(Blocks.GRASS_BLOCK) && cluster > 0.42 && roll < 0.18) {
                                                        if (isWarmGrasslandRegion(terrain, seed, bx, bz, col)) {
                                                            if (roll < 0.15) {
                                                                chunk.setBlockState(pos.set(bx, y, bz), Blocks.SHORT_GRASS.defaultBlockState());
                                                            } else if (y + 1 < chunk.getMaxY() && chunk.getBlockState(pos.set(bx, y + 1, bz)).isAir()) {
                                                                chunk.setBlockState(
                                                                    pos.set(bx, y, bz),
                                                                    Blocks.TALL_GRASS.defaultBlockState().setValue(BlockStateProperties.DOUBLE_BLOCK_HALF, DoubleBlockHalf.LOWER)
                                                                );
                                                                chunk.setBlockState(
                                                                    pos.set(bx, y + 1, bz),
                                                                    Blocks.TALL_GRASS.defaultBlockState().setValue(BlockStateProperties.DOUBLE_BLOCK_HALF, DoubleBlockHalf.UPPER)
                                                                );
                                                            } else {
                                                                chunk.setBlockState(pos.set(bx, y, bz), Blocks.SHORT_GRASS.defaultBlockState());
                                                            }
                                                        } else {
                                                            chunk.setBlockState(
                                                                pos.set(bx, y, bz),
                                                                (roll < 0.15 ? Blocks.SHORT_DRY_GRASS : Blocks.TALL_DRY_GRASS).defaultBlockState()
                                                            );
                                                        }
                                                    } else if ((biome == BiomeKind.SAVANNA || biome == BiomeKind.BRYCE_HOODOOS)
                                                        && cluster > 0.58
                                                        && roll < 0.21) {
                                                        int cnt = 1 + (int)(unit(mix(h + 10L)) * 2.8);
                                                        chunk.setBlockState(pos.set(bx, y, bz), ClutterBlocks.FALLEN_TWIGS.withCount(cnt, false));
                                                    }
                                                } else if (!isRockOrScree(below)) {
                                                    boolean underTree = isUnderCanopyOrNearTrunk(chunk, lx, y, lz, x0, z0, pos);
                                                    if (!underTree && below.is(Blocks.GRASS_BLOCK) && slope <= 0.38) {
                                                        double glade = NaturalTransitions.meadowGlade(seed, bx, bz, col, gapsOption);
                                                        if (glade > 0.24 && meadowFlowerDensity > 0.0) {
                                                            double drift = patch(seed ^ 4166068L, bx, bz, 26.0);
                                                            double bloomRate = (0.045 + 0.19 * glade * drift) * Math.min(2.0, meadowFlowerDensity);
                                                            if (roll < bloomRate) {
                                                                chunk.setBlockState(pos.set(bx, y, bz), gladeBloom(col, drift, h));
                                                                continue;
                                                            }
                                                        }

                                                        double headland = NaturalTransitions.headlandExposure(terrain, bx, bz, col);
                                                        if (headland > 0.42 && cluster > 0.48) {
                                                            if (roll < 0.14 * headland) {
                                                                Block grass = isNonDesertGrassland(terrain, seed, bx, bz, col)
                                                                    ? Blocks.SHORT_GRASS
                                                                    : Blocks.SHORT_DRY_GRASS;
                                                                chunk.setBlockState(pos.set(bx, y, bz), grass.defaultBlockState());
                                                                continue;
                                                            }

                                                            if (roll < 0.175 * headland) {
                                                                int cnt = 1 + (int)(unit(mix(h + 41L)) * 3.8);
                                                                chunk.setBlockState(pos.set(bx, y, bz), ClutterBlocks.STONE_PEBBLES.withCount(cnt, false));
                                                                continue;
                                                            }
                                                        }
                                                    }

                                                    if (isConifer(biome)) {
                                                        GroundClutterBlock scatter;
                                                        int count;
                                                        if (underTree && roll < 0.15) {
                                                            scatter = ClutterBlocks.PINECONES;
                                                            count = 1 + (int)(unit(mix(h + 12L)) * 3.6);
                                                        } else if (underTree && roll < 0.22) {
                                                            scatter = ClutterBlocks.FALLEN_TWIGS;
                                                            count = 1 + (int)(unit(mix(h + 13L)) * 3.2);
                                                        } else if (underTree && roll < 0.275) {
                                                            scatter = (h & 3L) == 0L
                                                                ? ClutterBlocks.RED_MUSHROOM_CLUSTER
                                                                : ClutterBlocks.BROWN_MUSHROOM_CLUSTER;
                                                            count = 1 + (int)(unit(mix(h + 28L)) * 3.4);
                                                        } else if (cluster > 0.62 && roll < 0.048 && isSoil(below)) {
                                                            scatter = ClutterBlocks.WILD_BERRY_CLUMP;
                                                            count = 1 + (int)(unit(mix(h + 29L)) * 3.2);
                                                        } else {
                                                            if (!(cluster > 0.5) || !(roll < 0.088)) {
                                                                continue;
                                                            }

                                                            scatter = ClutterBlocks.MOSSY_PEBBLES;
                                                            count = 1 + (int)(unit(mix(h + 14L)) * 5.2);
                                                        }

                                                        AmbientClutterDecorator.Understory palette = woodlandBiomes
                                                                && biome == BiomeKind.SHIELD
                                                                && isAir
                                                                && waterDepth == 0
                                                                && isSoil(below)
                                                                && !below.is(Blocks.MUD)
                                                                && below.is(BlockTags.SUPPORTS_VEGETATION)
                                                            ? AmbientClutterDecorator.Understory.pick(seed, bx, bz, terrain.woodlandWeights(bx, bz, col))
                                                            : AmbientClutterDecorator.Understory.KEEP;

                                                        BlockState state = switch (palette) {
                                                            case KEEP -> scatter.withCount(count, false);
                                                            case FERN -> Blocks.FERN.defaultBlockState();
                                                            case MOSSY_PEBBLES -> ClutterBlocks.MOSSY_PEBBLES.withCount(count, false);
                                                            case BERRIES -> ClutterBlocks.WILD_BERRY_CLUMP.withCount(count, false);
                                                            case PINECONES -> ClutterBlocks.PINECONES.withCount(count, false);
                                                        };
                                                        chunk.setBlockState(pos.set(bx, y, bz), state);
                                                    } else if (isBroadleafForest(biome)) {
                                                        if (biome == BiomeKind.CHERRY_GROVE
                                                            && below.is(Blocks.GRASS_BLOCK)
                                                            && !underTree
                                                            && cluster > 0.44
                                                            && roll < 0.22) {
                                                            BlockState petals = forestLitter(biome, h);
                                                            if (petals != null) {
                                                                chunk.setBlockState(pos.set(bx, y, bz), petals);
                                                            }
                                                        } else if (biome != BiomeKind.TSINGY_SPIRES || !(terrain.tsingyLiftAt(bx, bz, col) >= 1.4)) {
                                                            if (underTree && roll < 0.14) {
                                                                int cnt = 1 + (int)(unit(mix(h + 15L)) * 3.5);
                                                                chunk.setBlockState(pos.set(bx, y, bz), ClutterBlocks.FALLEN_TWIGS.withCount(cnt, false));
                                                            } else if (underTree && roll < 0.205 && isSoil(below)) {
                                                                GroundClutterBlock mush = (biome == BiomeKind.DARK_FOREST ? (h & 1L) != 0L : (h & 3L) != 0L)
                                                                    ? ClutterBlocks.BROWN_MUSHROOM_CLUSTER
                                                                    : ClutterBlocks.RED_MUSHROOM_CLUSTER;
                                                                chunk.setBlockState(
                                                                    pos.set(bx, y, bz), mush.withCount(1 + (int)(unit(mix(h + 30L)) * 3.5), false)
                                                                );
                                                            } else if (underTree
                                                                && roll < 0.39
                                                                && (
                                                                    below.is(Blocks.GRASS_BLOCK)
                                                                        || below.is(Blocks.DIRT)
                                                                        || below.is(Blocks.PODZOL)
                                                                        || below.is(Blocks.COARSE_DIRT)
                                                                        || below.is(Blocks.ROOTED_DIRT)
                                                                        || below.is(Blocks.MOSS_BLOCK)
                                                                )) {
                                                                BlockState litter = forestLitter(biome, h);
                                                                if (litter != null) {
                                                                    chunk.setBlockState(pos.set(bx, y, bz), litter);
                                                                }
                                                            } else if (cluster > 0.66 && roll < 0.036 && isSoil(below)) {
                                                                chunk.setBlockState(
                                                                    pos.set(bx, y, bz),
                                                                    ClutterBlocks.WILD_BERRY_CLUMP.withCount(1 + (int)(unit(mix(h + 32L)) * 3.0), false)
                                                                );
                                                            } else if (cluster > 0.52 && roll < 0.075) {
                                                                int cnt = 1 + (int)(unit(mix(h + 16L)) * 5.0);
                                                                chunk.setBlockState(pos.set(bx, y, bz), ClutterBlocks.MOSSY_PEBBLES.withCount(cnt, false));
                                                            }
                                                        }
                                                    } else if (biome == BiomeKind.PLAINS
                                                        || biome == BiomeKind.MEADOW
                                                        || biome == BiomeKind.DESERT_OASIS
                                                        || biome == BiomeKind.SEA_CLIFFS) {
                                                        if (below.is(Blocks.GRASS_BLOCK) && cluster > 0.58 && roll < 0.11) {
                                                            chunk.setBlockState(pos.set(bx, y, bz), wildflowers(h));
                                                        } else if (cluster > 0.52 && roll < 0.042 && slope > 0.12) {
                                                            int cnt = 1 + (int)(unit(mix(h + 17L)) * 4.5);
                                                            chunk.setBlockState(pos.set(bx, y, bz), ClutterBlocks.STONE_PEBBLES.withCount(cnt, false));
                                                        } else if (below.is(Blocks.GRASS_BLOCK) && cluster > 0.74 && roll < 0.065) {
                                                            chunk.setBlockState(pos.set(bx, y, bz), Blocks.BUSH.defaultBlockState());
                                                        }
                                                    }
                                                } else if (cluster > 0.34 && roll < 0.165) {
                                                    int cnt = 2 + (int)(unit(mix(h + 11L)) * 6.8);
                                                    GroundClutterBlock pebble = !below.is(Blocks.DEEPSLATE)
                                                            && !below.is(Blocks.COBBLED_DEEPSLATE)
                                                            && !below.is(Blocks.TUFF)
                                                        ? (
                                                            col.humidity() > 0.25 && isForestOrTaiga(biome)
                                                                ? ClutterBlocks.MOSSY_PEBBLES
                                                                : ClutterBlocks.STONE_PEBBLES
                                                        )
                                                        : ClutterBlocks.DEEPSLATE_PEBBLES;
                                                    chunk.setBlockState(pos.set(bx, y, bz), pebble.withCount(cnt, false));
                                                }
                                            } else if (cluster > 0.36 && roll < 0.18) {
                                                int cnt = 2 + (int)(unit(mix(h + 6L)) * 6.8);
                                                chunk.setBlockState(pos.set(bx, y, bz), ClutterBlocks.RIVER_PEBBLES.withCount(cnt, false));
                                            } else if (cluster > 0.64 && roll < 0.215) {
                                                chunk.setBlockState(
                                                    pos.set(bx, y, bz), ClutterBlocks.DRIFTWOOD_ROOTS.withCount(1 + (int)(unit(mix(h + 27L)) * 2.4), false)
                                                );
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

        connectSandDrifts(chunk, terrain, x0, z0, pos);
    }

    private static GroundClutterBlock riverPebbleBlock(TerrainEngine terrain, TerrainEngine.Column col, long seed, int bx, int bz, boolean waterWindTraces) {
        if (waterWindTraces && (col.river() || !(col.riverInfluence() <= 0.15))) {
            RockMix mix = terrain.upstreamRockMixAt(bx, bz);
            return pebbleBlockFor(mix.pickPebble(seed, bx, bz));
        } else {
            return ClutterBlocks.RIVER_PEBBLES;
        }
    }

    static GroundClutterBlock pebbleBlockFor(PebbleClass pebbleClass) {
        return switch (pebbleClass) {
            case PALE_DIORITE -> ClutterBlocks.STONE_PEBBLES;
            case WARM_GRANITE -> ClutterBlocks.SANDSTONE_PEBBLES;
            case DARK_ANDESITE_TUFF -> ClutterBlocks.DEEPSLATE_PEBBLES;
            case MOSSY_STONE -> ClutterBlocks.MOSSY_PEBBLES;
            case MIXED -> ClutterBlocks.RIVER_PEBBLES;
            default -> throw new MatchException(null, null);
        };
    }

    private static boolean hasNearbySand(ChunkAccess chunk, int lx, int surfaceY, int lz, int x0, int z0, MutableBlockPos pos) {
        return distanceToSand(chunk, lx, surfaceY, lz, x0, z0, pos) <= 3;
    }

    private static int distanceToSand(ChunkAccess chunk, int lx, int surfaceY, int lz, int x0, int z0, MutableBlockPos pos) {
        for (int r = 1; r <= 3; r++) {
            for (Direction d : HORIZONTAL) {
                int nx = lx + d.getStepX() * r;
                int nz = lz + d.getStepZ() * r;
                if (nx >= 0 && nx <= 15 && nz >= 0 && nz <= 15) {
                    for (int dy = -1; dy <= 1; dy++) {
                        BlockState s = chunk.getBlockState(pos.set(x0 + nx, surfaceY + dy, z0 + nz));
                        if (s.is(Blocks.SAND) || s.is(Blocks.SANDSTONE)) {
                            return r;
                        }
                    }
                }
            }
        }

        return 99;
    }

    private static void connectSandDrifts(ChunkAccess chunk, TerrainEngine terrain, int x0, int z0, MutableBlockPos pos) {
        int sea = terrain.bounds().seaLevel();

        for (int lz = 0; lz < 16; lz++) {
            int bz = z0 + lz;

            for (int lx = 0; lx < 16; lx++) {
                int bx = x0 + lx;
                int y = terrain.sample(bx, bz).height() + 1;
                if (y <= sea + 12 && y >= chunk.getMinY() + 2 && y < chunk.getMaxY() - 2) {
                    BlockState state = chunk.getBlockState(pos.set(bx, y, bz));
                    if (state.is(ClutterBlocks.SAND_DRIFT)) {
                        BlockPos anchor = pos.immutable();
                        chunk.setBlockState(anchor, ClutterBlocks.SAND_DRIFT.connectedState(chunk, anchor, (Integer)state.getValue(SandDriftBlock.LAYERS)));
                        if (chunk instanceof ProtoChunk proto && Links.atRim(bx, bz)) {
                            proto.markPosForPostProcessing(anchor);
                        }
                    }
                }
            }
        }
    }

    private static void placeChunkMicroFeatures(
        ChunkAccess chunk, TerrainEngine terrain, long seed, int x0, int z0, List<BoundingBox> structureBoxes, MutableBlockPos pos
    ) {
        boolean waterWindTraces = terrain.settings().waterWindTracesEnabled();
        if (!waterWindTraces
            || !isLakeshoreSnagClusterChunk(seed, x0 >> 4, z0 >> 4)
            || !placeLakeshoreSnagCluster(chunk, terrain, seed, x0, z0, structureBoxes, pos)) {
            long bits = hash(seed ^ 2603553733L, x0 >> 4, z0 >> 4);
            double pick = unit(bits);
            int lx = 4 + Math.floorMod(mix(bits + 1L), 8);
            int lz = 4 + Math.floorMod(mix(bits + 2L), 8);
            int bx = x0 + lx;
            int bz = z0 + lz;
            TerrainEngine.Column col = terrain.sample(bx, bz);
            int surfaceY = col.height();
            if (col.waterLevel() <= surfaceY && surfaceY >= chunk.getMinY() + 4 && surfaceY < chunk.getMaxY() - 8) {
                if (!inStructure(structureBoxes, bx, surfaceY + 1, bz)
                    && !(terrain.settings().isV4OrLater()
                        && (terrain.wonderAt(bx, bz).present()
                            || terrain.yellowstoneAt(bx, bz).present()
                            || terrain.saltDesertLakeAt(bx, bz).present()
                            || dev.stratafront.world.HighlandTerraceDecorator.blocksTreeAt(terrain, seed, bx, bz)
                            || dev.stratafront.world.RiverBridgeDecorator.blocksTreeAt(terrain, col, seed, bx, bz)))) {
                    BiomeKind biome = col.biome();
                    if (biome != BiomeKind.TSINGY_SPIRES || !(terrain.tsingyLiftAt(bx, bz, col) >= 1.2) && !(pick >= 0.24)) {
                        if (biome == BiomeKind.BEACH && col.slope() <= 0.24 && pick < 0.28) {
                            placeBeachDriftwood(chunk, terrain, bx, bz, x0, z0, bits, pos);
                        } else if (terrain.settings().isV4OrLater()
                            && (biome == BiomeKind.BEACH || biome == BiomeKind.STONY_SHORE)
                            && col.slope() <= 0.34
                            && pick >= 0.34
                            && pick < (biome == BiomeKind.STONY_SHORE ? 0.58 : 0.44)) {
                            placeBoulder(chunk, terrain, bx, bz, x0, z0, biome, bits, pos, seed, structureBoxes);
                        } else {
                            if ((biome == BiomeKind.STONY_SHORE || biome == BiomeKind.SEA_CLIFFS)
                                && col.slope() <= 0.2
                                && surfaceY == terrain.bounds().seaLevel() + 1
                                && pick < 0.18) {
                                BlockState base = chunk.getBlockState(pos.set(bx, surfaceY, bz));
                                if (base.is(Blocks.STONE) || base.is(Blocks.COBBLESTONE) || base.is(Blocks.GRAVEL) || base.is(Blocks.ANDESITE)) {
                                    placeCoastalRockPool(chunk, bx, surfaceY, bz, x0, z0, bits, pos);
                                    return;
                                }
                            }

                            if (biome == BiomeKind.SAVANNA && col.slope() <= 0.2 && pick < 0.045) {
                                placeSavannaBaobab(chunk, terrain, bx, surfaceY, bz, x0, z0, bits, pos);
                            } else if (biome == BiomeKind.DARK_FOREST && col.slope() <= 0.26 && pick >= 0.49 && pick < 0.59) {
                                placeDeadSnag(chunk, bx, surfaceY, bz, x0, z0, bits, pos);
                            } else if (isSwamp(biome) && col.slope() <= 0.2 && pick >= 0.49 && pick < 0.65) {
                                placeSwampHummock(chunk, bx, surfaceY, bz, x0, z0, bits, pos);
                            } else {
                                double gapsOption = waterWindTraces ? terrain.settings().option(WorldOption.FOREST_GAPS) : 0.0;
                                double glade = waterWindTraces ? NaturalTransitions.meadowGlade(seed, bx, bz, col, gapsOption) : 0.0;
                                if ((isBroadleafForest(biome) || isConifer(biome) || isSwamp(biome)) && col.slope() <= 0.28 && pick < 0.19) {
                                    if (waterWindTraces && glade >= 0.4) {
                                        int[] rimSpot = findGladeRimSpot(terrain, seed, x0, z0, gapsOption, structureBoxes);
                                        if (rimSpot != null) {
                                            TerrainEngine.Column rimCol = terrain.sample(rimSpot[0], rimSpot[1]);
                                            placeRimFallenLog(chunk, terrain, rimSpot[0], rimSpot[1], x0, z0, rimCol.biome(), bits, pos);
                                        }
                                    } else {
                                        placeFallenLog(chunk, terrain, bx, bz, x0, z0, biome, bits, pos);
                                    }
                                } else if (waterWindTraces
                                    && (isBroadleafForest(biome) || isConifer(biome))
                                    && !isSwamp(biome)
                                    && col.slope() <= 0.24
                                    && pick >= 0.19
                                    && pick < 0.23
                                    && glade < 0.38
                                    && NaturalTransitions.gladeRim(glade) >= 0.42) {
                                    placeFallenLog(chunk, terrain, bx, bz, x0, z0, biome, bits, pos);
                                } else if (!isBroadleafForest(biome) && !isConifer(biome) || !(col.slope() <= 0.34) || !(pick >= 0.19) || !(pick < 0.33)) {
                                    double boulderLimit = biome == BiomeKind.SHIELD ? 0.62 : 0.5;
                                    if (col.slope() <= 0.42
                                        && pick >= 0.33
                                        && pick < boulderLimit
                                        && (
                                            isConifer(biome)
                                                || isBroadleafForest(biome)
                                                || biome == BiomeKind.PLAINS
                                                || biome == BiomeKind.MEADOW
                                                || isArid(biome)
                                        )) {
                                        placeBoulder(chunk, terrain, bx, bz, x0, z0, biome, bits, pos, seed, structureBoxes);
                                    }
                                } else if (!waterWindTraces || !(glade >= 0.45)) {
                                    placeOldStump(chunk, terrain, bx, surfaceY, bz, x0, z0, biome, bits, pos);
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    private static void placeFallenLog(
        ChunkAccess chunk, TerrainEngine terrain, int cx, int cz, int x0, int z0, BiomeKind biome, long bits, MutableBlockPos pos
    ) {
        Direction dir = HORIZONTAL[Math.floorMod(mix(bits + 3L), 4)];
        int startTier = pickTrunkSizeTier(bits + 17L);
        int len = 4 + Math.floorMod(mix(bits + 4L), 4);
        placeTaperedFallenTrunk(chunk, terrain, cx, cz, dir, len, startTier, x0, z0, biome, bits, pos);
    }

    private static void placeRimFallenLog(
        ChunkAccess chunk, TerrainEngine terrain, int cx, int cz, int x0, int z0, BiomeKind biome, long bits, MutableBlockPos pos
    ) {
        Direction dir = HORIZONTAL[Math.floorMod(mix(bits + 3L), 4)];
        int endX = cx + dir.getStepX() * 3;
        int endZ = cz + dir.getStepZ() * 3;
        if (endX < x0 + 1 || endX > x0 + 14 || endZ < z0 + 1 || endZ > z0 + 14) {
            dir = dir.getOpposite();
        }

        int startTier = pickTrunkSizeTier(bits + 17L);
        int len = 4 + Math.floorMod(mix(bits + 4L), 4);
        placeTaperedFallenTrunk(chunk, terrain, cx, cz, dir, len, startTier, x0, z0, biome, bits, pos);
    }

    public static int[] findGladeRimSpot(TerrainEngine terrain, long seed, int x0, int z0, double gapsOption, List<BoundingBox> structureBoxes) {
        int minY = terrain.bounds().minY() + 4;
        int maxY = terrain.bounds().maxY() - 8;

        for (int[] off : GLADE_RIM_CANDIDATES) {
            int cx = x0 + off[0];
            int cz = z0 + off[1];
            TerrainEngine.Column c = terrain.sample(cx, cz);
            int h = c.height();
            if (c.waterLevel() <= h && !(c.slope() > 0.24) && h >= minY && h < maxY) {
                BiomeKind b = c.biome();
                if ((isBroadleafForest(b) || isConifer(b))
                    && !inStructure(structureBoxes, cx, h + 1, cz)
                    && !(terrain.settings().isV4OrLater()
                        && (terrain.wonderAt(cx, cz).present()
                            || terrain.yellowstoneAt(cx, cz).present()
                            || dev.stratafront.world.HighlandTerraceDecorator.blocksTreeAt(terrain, seed, cx, cz)
                            || dev.stratafront.world.RiverBridgeDecorator.blocksTreeAt(terrain, c, seed, cx, cz)))) {
                    double g = NaturalTransitions.meadowGlade(seed, cx, cz, c, gapsOption);
                    if (g < 0.45 && NaturalTransitions.gladeRim(g) >= 0.3) {
                        return new int[]{cx, cz};
                    }
                }
            }
        }

        return null;
    }

    public static boolean blocksNarrowPass(TerrainEngine terrain, int cx, int cz, Direction dir, int len) {
        return blocksNarrowPass(terrain::sample, cx, cz, dir.getStepX(), dir.getStepZ(), len);
    }

    public static boolean blocksNarrowPass(AmbientClutterDecorator.ColumnSampler sampler, int cx, int cz, int stepX, int stepZ, int len) {
        if (len <= 0) {
            return false;
        }

        int perpX = -stepZ;
        int perpZ = stepX;
        int baseY = sampler.sample(cx, cz).height();

        for (int i = 0; i < len; i++) {
            int x = cx + stepX * i;
            int z = cz + stepZ * i;
            if (isSideBlocked(sampler.sample(x + perpX * 2, z + perpZ * 2), baseY) && isSideBlocked(sampler.sample(x - perpX * 2, z - perpZ * 2), baseY)) {
                return true;
            }
        }

        return false;
    }

    private static boolean isSideBlocked(TerrainEngine.Column side, int baseY) {
        return side.waterLevel() > side.height() || side.slope() > 0.38 || Math.abs(side.height() - baseY) >= 3;
    }

    private static void placeOldStump(
        ChunkAccess chunk, TerrainEngine terrain, int cx, int baseY, int cz, int x0, int z0, BiomeKind biome, long bits, MutableBlockPos pos
    ) {
        if (isSoil(chunk.getBlockState(pos.set(cx, baseY, cz)))) {
            if (chunk.getBlockState(pos.set(cx, baseY + 1, cz)).isAir()) {
                int sizeTier = pickTrunkSizeTier(bits + 19L);
                int height = sizeTier >= 2 ? (unit(mix(bits + 21L)) < 0.55 ? 1 : 2) : (unit(mix(bits + 21L)) < 0.72 ? 1 : 2);
                String species = speciesIdForBiome(biome);
                BlockState standardLog = logForBiome(biome);
                BlockState stumpLog = SizedWoodParts.naturalLogByTier(species, sizeTier, Axis.Y, standardLog);

                for (int dy = 1; dy <= height; dy++) {
                    if (!chunk.getBlockState(pos.set(cx, baseY + dy, cz)).isAir()) {
                        return;
                    }
                }

                for (int dy = 1; dy <= height; dy++) {
                    chunk.setBlockState(pos.set(cx, baseY + dy, cz), stumpLog);
                }

                if (chunk.getBlockState(pos.set(cx, baseY + height + 1, cz)).isAir()) {
                    double topRoll = unit(mix(bits + 22L));
                    if (sizeTier == 0) {
                        if (topRoll < 0.42) {
                            chunk.setBlockState(
                                pos.set(cx, baseY + height + 1, cz), (topRoll < 0.21 ? Blocks.BROWN_MUSHROOM : Blocks.RED_MUSHROOM).defaultBlockState()
                            );
                        }
                    } else if (sizeTier == 1) {
                        if (topRoll < 0.42) {
                            chunk.setBlockState(pos.set(cx, baseY + height + 1, cz), Blocks.MOSS_CARPET.defaultBlockState());
                        } else if (topRoll < 0.7) {
                            chunk.setBlockState(
                                pos.set(cx, baseY + height + 1, cz), (topRoll < 0.56 ? Blocks.BROWN_MUSHROOM : Blocks.RED_MUSHROOM).defaultBlockState()
                            );
                        }
                    } else if (topRoll < 0.36) {
                        chunk.setBlockState(
                            pos.set(cx, baseY + height + 1, cz), (topRoll < 0.18 ? Blocks.BROWN_MUSHROOM : Blocks.RED_MUSHROOM).defaultBlockState()
                        );
                    }
                }

                boolean placedTrunk = false;
                if (unit(mix(bits + 29L)) < 0.62) {
                    int startDirIdx = Math.floorMod(mix(bits + 31L), 4);
                    int targetLen = 5 + Math.floorMod(mix(bits + 33L), 4);

                    for (int attempt = 0; attempt < 4 && !placedTrunk; attempt++) {
                        Direction fallDir = HORIZONTAL[startDirIdx + attempt & 3];
                        int startX = cx + fallDir.getStepX() * 2;
                        int startZ = cz + fallDir.getStepZ() * 2;
                        placedTrunk = placeTaperedFallenTrunk(
                            chunk, terrain, startX, startZ, fallDir, targetLen, sizeTier, x0, z0, biome, bits ^ attempt * 20903L, pos
                        );
                    }
                }

                GroundClutterBlock around = isConifer(biome) ? ClutterBlocks.PINECONES : ClutterBlocks.FALLEN_TWIGS;

                for (Direction dir : HORIZONTAL) {
                    int nx = cx + dir.getStepX();
                    int nz = cz + dir.getStepZ();
                    if (nx >= x0
                        && nx <= x0 + 15
                        && nz >= z0
                        && nz <= z0 + 15
                        && unit(mix(bits + 40L + dir.ordinal())) < 0.48
                        && isNaturalSupport(chunk.getBlockState(pos.set(nx, baseY, nz)))
                        && chunk.getBlockState(pos.set(nx, baseY + 1, nz)).isAir()) {
                        int cnt = 1 + (int)(unit(mix(bits + 50L + dir.ordinal())) * 2.8);
                        chunk.setBlockState(pos.set(nx, baseY + 1, nz), around.withCount(cnt, false));
                    }
                }
            }
        }
    }

    private static boolean placeTaperedFallenTrunk(
        ChunkAccess chunk,
        TerrainEngine terrain,
        int startX,
        int startZ,
        Direction dir,
        int len,
        int startTier,
        int x0,
        int z0,
        BiomeKind biome,
        long bits,
        MutableBlockPos pos
    ) {
        if (startX >= x0 + 1 && startX <= x0 + 14 && startZ >= z0 + 1 && startZ <= z0 + 14) {
            int baseY = terrain.sample(startX, startZ).height();
            int actualLen = 0;
            boolean gradeCut = false;

            for (int i = 0; i < len; i++) {
                int x = startX + dir.getStepX() * i;
                int z = startZ + dir.getStepZ() * i;
                if (x < x0 + 1 || x > x0 + 14 || z < z0 + 1 || z > z0 + 14) {
                    break;
                }

                TerrainEngine.Column c = terrain.sample(x, z);
                if (c.waterLevel() > c.height() || Math.abs(c.height() - baseY) > 1) {
                    break;
                }

                BlockState ground = chunk.getBlockState(pos.set(x, c.height(), z));
                if (!isSoil(ground) || !chunk.getBlockState(pos.set(x, c.height() + 1, z)).isAir()) {
                    break;
                }

                if (c.height() != baseY) {
                    gradeCut = true;
                    break;
                }

                actualLen++;
            }

            if (actualLen < 4) {
                return false;
            }

            if (terrain.settings().waterWindTracesEnabled() && blocksNarrowPass(terrain, startX, startZ, dir, actualLen)) {
                return false;
            }

            String species = speciesIdForBiome(biome);
            BlockState standardLog = logForBiome(biome);
            BlockState leaves = leavesForBiome(biome);
            Axis axis = dir.getAxis();
            Axis perpAxis = axis == Axis.X ? Axis.Z : Axis.X;
            int endTier = Math.max(-1, startTier - Math.min(3, Math.max(1, actualLen / 2)));

            for (int i = 0; i < actualLen; i++) {
                int x = startX + dir.getStepX() * i;
                int z = startZ + dir.getStepZ() * i;
                int y = terrain.sample(x, z).height();
                double progress = (double)i / Math.max(1, actualLen - 1);
                int tier = (int)Math.round(startTier + (endTier - startTier) * progress);
                BlockState seg = SizedWoodParts.naturalLogByTier(species, tier, axis, standardLog);
                chunk.setBlockState(pos.set(x, y + 1, z), seg);
                long b = mix(bits + 10L + i * 7L);
                if (chunk.getBlockState(pos.set(x, y + 2, z)).isAir()) {
                    double r = unit(b);
                    if (tier == 1) {
                        if (r < 0.36) {
                            chunk.setBlockState(pos.set(x, y + 2, z), Blocks.MOSS_CARPET.defaultBlockState());
                        } else if (r < 0.56) {
                            GroundClutterBlock mush = (b & 1L) == 0L ? ClutterBlocks.BROWN_MUSHROOM_CLUSTER : ClutterBlocks.RED_MUSHROOM_CLUSTER;
                            chunk.setBlockState(pos.set(x, y + 2, z), mush.withCount(1 + (int)(unit(mix(b + 5L)) * 2.5), false));
                        }
                    } else if (tier == 0 && r < 0.2) {
                        chunk.setBlockState(pos.set(x, y + 2, z), ((b & 1L) == 0L ? Blocks.BROWN_MUSHROOM : Blocks.RED_MUSHROOM).defaultBlockState());
                    } else if (tier >= 2 && r < 0.22) {
                        chunk.setBlockState(pos.set(x, y + 2, z), ((b & 1L) == 0L ? Blocks.BROWN_MUSHROOM : Blocks.RED_MUSHROOM).defaultBlockState());
                    }
                }

                for (int side : new int[]{-1, 1}) {
                    int sx = x + (axis == Axis.X ? 0 : side);
                    int sz = z + (axis == Axis.X ? side : 0);
                    if (sx >= x0 && sx <= x0 + 15 && sz >= z0 && sz <= z0 + 15) {
                        int sy = terrain.sample(sx, sz).height();
                        if (Math.abs(sy - y) <= 1
                            && isNaturalSupport(chunk.getBlockState(pos.set(sx, sy, sz)))
                            && chunk.getBlockState(pos.set(sx, sy + 1, sz)).isAir()) {
                            double sr = unit(mix(b + side * 19L));
                            boolean upperHalf = i >= actualLen / 2;
                            if (upperHalf && sr < 0.26) {
                                BlockState stub = SizedWoodParts.naturalLogByTier(species, -1, perpAxis, standardLog);
                                chunk.setBlockState(pos.set(sx, sy + 1, sz), stub);
                                if (unit(mix(b + side * 71L)) < 0.55 && chunk.getBlockState(pos.set(sx, sy + 2, sz)).isAir()) {
                                    chunk.setBlockState(pos.set(sx, sy + 2, sz), leaves);
                                }
                            } else if (upperHalf && sr < 0.52) {
                                chunk.setBlockState(pos.set(sx, sy + 1, sz), leaves);
                            } else if (sr < 0.72) {
                                GroundClutterBlock clutter = sr < 0.62 ? ClutterBlocks.FALLEN_TWIGS : ClutterBlocks.MOSSY_PEBBLES;
                                int cnt = 1 + (int)(unit(mix(b + 33L)) * (clutter.maxCount() - 1));
                                chunk.setBlockState(pos.set(sx, sy + 1, sz), clutter.withCount(cnt, false));
                            }
                        }
                    }
                }
            }

            int tipX = startX + dir.getStepX() * actualLen;
            int tipZ = startZ + dir.getStepZ() * actualLen;
            if (!gradeCut && tipX >= x0 && tipX <= x0 + 15 && tipZ >= z0 && tipZ <= z0 + 15) {
                int tipY = terrain.sample(tipX, tipZ).height();
                if (Math.abs(tipY - baseY) <= 1
                    && isNaturalSupport(chunk.getBlockState(pos.set(tipX, tipY, tipZ)))
                    && chunk.getBlockState(pos.set(tipX, tipY + 1, tipZ)).isAir()) {
                    chunk.setBlockState(pos.set(tipX, tipY + 1, tipZ), leaves);
                }
            }

            return true;
        } else {
            return false;
        }
    }

    private static int pickTrunkSizeTier(long seedBits) {
        double r = unit(mix(seedBits));
        if (r < 0.22) {
            return 0;
        } else if (r < 0.56) {
            return 1;
        } else {
            return r < 0.82 ? 2 : 3;
        }
    }

    private static String speciesIdForBiome(BiomeKind biome) {
        return switch (biome) {
            case BIRCH_FOREST, WHITE_CLIFFS -> "birch";
            case TAIGA, OLD_GROWTH_PINE_TAIGA, SNOWY_TAIGA, GROVE, SHIELD, YOSEMITE_VALLEY -> "spruce";
            case DARK_FOREST -> "dark_oak";
            case JUNGLE, BAMBOO_JUNGLE, TSINGY_SPIRES, DESERT_OASIS -> "jungle";
            case CHERRY_GROVE -> "cherry";
            case SAVANNA -> "acacia";
            case MANGROVE_SWAMP -> "mangrove";
            default -> "oak";
        };
    }

    private static BlockState leavesForBiome(BiomeKind biome) {
        Block block = switch (biome) {
            case BIRCH_FOREST, WHITE_CLIFFS -> Blocks.BIRCH_LEAVES;
            case TAIGA, OLD_GROWTH_PINE_TAIGA, SNOWY_TAIGA, GROVE, SHIELD, YOSEMITE_VALLEY -> Blocks.SPRUCE_LEAVES;
            case DARK_FOREST -> Blocks.DARK_OAK_LEAVES;
            case JUNGLE, BAMBOO_JUNGLE, TSINGY_SPIRES, DESERT_OASIS -> Blocks.JUNGLE_LEAVES;
            case CHERRY_GROVE -> Blocks.CHERRY_LEAVES;
            case SAVANNA -> Blocks.ACACIA_LEAVES;
            case MANGROVE_SWAMP -> Blocks.MANGROVE_LEAVES;
            default -> Blocks.OAK_LEAVES;
        };
        return (BlockState)block.defaultBlockState().setValue(LeavesBlock.PERSISTENT, true);
    }

    private static void placeBoulder(
        ChunkAccess chunk,
        TerrainEngine terrain,
        int cx,
        int cz,
        int x0,
        int z0,
        BiomeKind biome,
        long bits,
        MutableBlockPos pos,
        long seed,
        List<BoundingBox> structureBoxes
    ) {
        int baseY = terrain.sample(cx, cz).height();
        if (isNaturalSupport(chunk.getBlockState(pos.set(cx, baseY, cz)))) {
            boolean mossy = isConifer(biome) || isBroadleafForest(biome) || isSwamp(biome);
            boolean arid = isArid(biome);
            BlockState primary = arid
                ? Blocks.SANDSTONE.defaultBlockState()
                : (mossy ? Blocks.MOSSY_COBBLESTONE.defaultBlockState() : Blocks.ANDESITE.defaultBlockState());
            if (!arid && !mossy && terrain.settings().option(WorldOption.LOCAL_BOULDERS) == 1.0) {
                primary = LocalBoulders.primary(chunk, terrain, seed, cx, cz, structureBoxes, primary);
            }

            BlockState secondary = arid
                ? Blocks.SMOOTH_SANDSTONE.defaultBlockState()
                : (mossy ? Blocks.COBBLESTONE.defaultBlockState() : Blocks.COBBLESTONE.defaultBlockState());
            GroundClutterBlock pebbles = arid ? ClutterBlocks.SANDSTONE_PEBBLES : (mossy ? ClutterBlocks.MOSSY_PEBBLES : ClutterBlocks.STONE_PEBBLES);
            int placed = 0;

            for (int dz = -1; dz <= 1; dz++) {
                for (int dx = -1; dx <= 1; dx++) {
                    int x = cx + dx;
                    int z = cz + dz;
                    if (x >= x0 + 1 && x <= x0 + 14 && z >= z0 + 1 && z <= z0 + 14) {
                        int d2 = dx * dx + dz * dz;
                        long b = mix(bits + dx * 17L + dz * 31L);
                        if ((d2 != 2 || !(unit(b) > 0.35)) && (d2 != 1 || !(unit(b) > 0.72))) {
                            int colY = terrain.sample(x, z).height();
                            if (Math.abs(colY - baseY) <= 1
                                && isNaturalSupport(chunk.getBlockState(pos.set(x, colY, z)))
                                && chunk.getBlockState(pos.set(x, colY + 1, z)).isAir()) {
                                BlockState rock = unit(mix(b + 3L)) < 0.62 ? primary : secondary;
                                chunk.setBlockState(pos.set(x, colY + 1, z), rock);
                                placed++;
                                int topY = colY + 1;
                                if (d2 == 0 && unit(mix(b + 5L)) < 0.58 && chunk.getBlockState(pos.set(x, colY + 2, z)).isAir()) {
                                    chunk.setBlockState(pos.set(x, colY + 2, z), rock);
                                    topY = colY + 2;
                                }

                                if (mossy && unit(mix(b + 7L)) < 0.65 && chunk.getBlockState(pos.set(x, topY + 1, z)).isAir()) {
                                    chunk.setBlockState(pos.set(x, topY + 1, z), Blocks.MOSS_CARPET.defaultBlockState());
                                }
                            }
                        }
                    }
                }
            }

            if (placed != 0) {
                for (int dz = -2; dz <= 2; dz++) {
                    for (int dx = -2; dx <= 2; dx++) {
                        if (Math.abs(dx) > 1 || Math.abs(dz) > 1) {
                            int x = cx + dx;
                            int z = cz + dz;
                            if (x >= x0 && x <= x0 + 15 && z >= z0 && z <= z0 + 15) {
                                long b = mix(bits + 91L + dx * 13L + dz * 29L);
                                if (!(unit(b) > 0.38)) {
                                    int colY = terrain.sample(x, z).height();
                                    if (Math.abs(colY - baseY) <= 2
                                        && isNaturalSupport(chunk.getBlockState(pos.set(x, colY, z)))
                                        && chunk.getBlockState(pos.set(x, colY + 1, z)).isAir()) {
                                        int cnt = 2 + (int)(unit(mix(b + 2L)) * 5.2);
                                        chunk.setBlockState(pos.set(x, colY + 1, z), pebbles.withCount(cnt, false));
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    private static BlockState forestLitter(BiomeKind biome, long h) {
        Direction facing = HORIZONTAL[Math.floorMod(h >>> 12, 4)];
        int amount = 1 + Math.floorMod(h >>> 16, 4);
        if (biome == BiomeKind.CHERRY_GROVE) {
            BlockState state = Blocks.PINK_PETALS.defaultBlockState();
            if (state.hasProperty(BlockStateProperties.HORIZONTAL_FACING)) {
                state = (BlockState)state.setValue(BlockStateProperties.HORIZONTAL_FACING, facing);
            }

            if (state.hasProperty(BlockStateProperties.FLOWER_AMOUNT)) {
                state = (BlockState)state.setValue(BlockStateProperties.FLOWER_AMOUNT, amount);
            }

            return state;
        } else {
            BlockState state = Blocks.LEAF_LITTER.defaultBlockState();
            if (state.hasProperty(BlockStateProperties.HORIZONTAL_FACING)) {
                state = (BlockState)state.setValue(BlockStateProperties.HORIZONTAL_FACING, facing);
            }

            if (state.hasProperty(BlockStateProperties.SEGMENT_AMOUNT)) {
                state = (BlockState)state.setValue(BlockStateProperties.SEGMENT_AMOUNT, amount);
            }

            return state;
        }
    }

    private static BlockState gladeBloom(TerrainEngine.Column col, double drift, long h) {
        if (drift > 0.52 && (h & 3L) != 0L) {
            return wildflowers(h);
        }

        int palette = Math.floorMod(h >>> 20, 6);
        if (col.temperature() < -0.25) {
            return switch (palette) {
                case 0, 1 -> Blocks.CORNFLOWER.defaultBlockState();
                case 2, 3 -> Blocks.OXEYE_DAISY.defaultBlockState();
                case 4 -> Blocks.AZURE_BLUET.defaultBlockState();
                default -> wildflowers(h);
            };
        } else {
            return switch (palette) {
                case 0 -> Blocks.DANDELION.defaultBlockState();
                case 1 -> Blocks.POPPY.defaultBlockState();
                case 2 -> Blocks.OXEYE_DAISY.defaultBlockState();
                case 3 -> Blocks.CORNFLOWER.defaultBlockState();
                case 4 -> Blocks.AZURE_BLUET.defaultBlockState();
                default -> Blocks.ALLIUM.defaultBlockState();
            };
        }
    }

    private static BlockState wildflowers(long h) {
        Direction facing = HORIZONTAL[Math.floorMod(h >>> 12, 4)];
        int amount = 1 + Math.floorMod(h >>> 16, 4);
        BlockState state = Blocks.WILDFLOWERS.defaultBlockState();
        if (state.hasProperty(BlockStateProperties.HORIZONTAL_FACING)) {
            state = (BlockState)state.setValue(BlockStateProperties.HORIZONTAL_FACING, facing);
        }

        if (state.hasProperty(BlockStateProperties.FLOWER_AMOUNT)) {
            state = (BlockState)state.setValue(BlockStateProperties.FLOWER_AMOUNT, amount);
        }

        return state;
    }

    private static BlockState logForBiome(BiomeKind biome) {
        return switch (biome) {
            case BIRCH_FOREST, WHITE_CLIFFS -> Blocks.BIRCH_LOG.defaultBlockState();
            case TAIGA, OLD_GROWTH_PINE_TAIGA, SNOWY_TAIGA, GROVE, SHIELD, BRYCE_HOODOOS -> Blocks.SPRUCE_LOG.defaultBlockState();
            default -> Blocks.OAK_LOG.defaultBlockState();
            case DARK_FOREST -> Blocks.DARK_OAK_LOG.defaultBlockState();
            case JUNGLE, BAMBOO_JUNGLE, TSINGY_SPIRES, DESERT_OASIS -> Blocks.JUNGLE_LOG.defaultBlockState();
            case CHERRY_GROVE -> Blocks.CHERRY_LOG.defaultBlockState();
            case SAVANNA -> Blocks.ACACIA_LOG.defaultBlockState();
            case MANGROVE_SWAMP -> Blocks.MANGROVE_LOG.defaultBlockState();
        };
    }

    private static boolean hasOpenCactusSpace(ChunkAccess chunk, int bx, int y, int bz, int x0, int z0, MutableBlockPos pos) {
        for (Direction d : HORIZONTAL) {
            int nx = bx + d.getStepX();
            int nz = bz + d.getStepZ();
            if (nx < x0 || nx > x0 + 15 || nz < z0 || nz > z0 + 15) {
                return false;
            }

            if (!chunk.getBlockState(pos.set(nx, y, nz)).isAir()) {
                return false;
            }
        }

        return chunk.getBlockState(pos.set(bx, y + 1, bz)).isAir()
            && chunk.getBlockState(pos.set(bx, y + 2, bz)).isAir()
            && chunk.getBlockState(pos.set(bx, y + 3, bz)).isAir();
    }

    private static void placeBeachDriftwood(ChunkAccess chunk, TerrainEngine terrain, int cx, int cz, int x0, int z0, long bits, MutableBlockPos pos) {
        boolean alongX = (mix(bits + 51L) & 1L) == 0L;
        int len = 4 + Math.floorMod(mix(bits + 52L), 4);
        int baseY = terrain.sample(cx, cz).height();

        BlockState wood = switch (Math.floorMod(bits >>> 2, 3)) {
            case 0 -> Blocks.STRIPPED_BIRCH_LOG.defaultBlockState();
            case 1 -> Blocks.STRIPPED_OAK_LOG.defaultBlockState();
            default -> Blocks.STRIPPED_SPRUCE_LOG.defaultBlockState();
        };
        wood = (BlockState)wood.setValue(RotatedPillarBlock.AXIS, alongX ? Axis.X : Axis.Z);
        BlockState branchWood = (BlockState)wood.setValue(RotatedPillarBlock.AXIS, alongX ? Axis.Z : Axis.X);

        for (int i = 0; i < len; i++) {
            int x = cx + (alongX ? i : 0);
            int z = cz + (alongX ? 0 : i);
            if (x < x0 + 2 || x > x0 + 13 || z < z0 + 2 || z > z0 + 13) {
                return;
            }

            BlockState g = chunk.getBlockState(pos.set(x, baseY, z));
            if (!g.is(Blocks.SAND) && !g.is(Blocks.GRAVEL) && !g.is(Blocks.COARSE_DIRT)) {
                return;
            }

            if (!chunk.getBlockState(pos.set(x, baseY + 1, z)).isAir()) {
                return;
            }
        }

        int branchIdx = len >= 5 ? 1 + Math.floorMod(mix(bits + 55L), len - 2) : -1;
        int branchSide = (bits & 8L) == 0L ? 1 : -1;

        for (int i = 0; i < len; i++) {
            int x = cx + (alongX ? i : 0);
            int z = cz + (alongX ? 0 : i);
            long b = mix(bits + 101L + i * 17L);
            if (len >= 6 && i == 2 && (bits & 4L) != 0L) {
                chunk.setBlockState(pos.set(x, baseY + 1, z), ClutterBlocks.DRIFTWOOD_ROOTS.withCount(2 + (int)(b & 1L), false));
            } else {
                chunk.setBlockState(pos.set(x, baseY + 1, z), wood);
                if (chunk.getBlockState(pos.set(x, baseY + 2, z)).isAir()) {
                    double topRoll = unit(b);
                    if (topRoll < 0.28) {
                        chunk.setBlockState(pos, ClutterBlocks.STARFISH.withCount(1 + (int)(b & 1L), false));
                    } else if (topRoll < 0.44) {
                        chunk.setBlockState(pos, ClutterBlocks.SEASHELLS.withCount(1 + (int)(b & 1L), false));
                    } else if (topRoll < 0.54) {
                        chunk.setBlockState(pos, ClutterBlocks.CORAL_RUBBLE.withCount(1 + (int)(b & 1L), false));
                    }
                }
            }

            if (i == branchIdx) {
                int bx = x + (alongX ? 0 : branchSide);
                int bz = z + (alongX ? branchSide : 0);
                if (bx >= x0 + 1
                    && bx <= x0 + 14
                    && bz >= z0 + 1
                    && bz <= z0 + 14
                    && chunk.getBlockState(pos.set(bx, baseY, bz)).is(Blocks.SAND)
                    && chunk.getBlockState(pos.set(bx, baseY + 1, bz)).isAir()) {
                    chunk.setBlockState(pos, branchWood);
                    if (chunk.getBlockState(pos.set(bx, baseY + 2, bz)).isAir() && (b & 1L) == 0L) {
                        chunk.setBlockState(pos, ClutterBlocks.STARFISH.withCount(1, false));
                    }
                }
            }

            for (int side : new int[]{-1, 1}) {
                int sx = x + (alongX ? 0 : side);
                int sz = z + (alongX ? side : 0);
                if (sx >= x0 + 1 && sx <= x0 + 14 && sz >= z0 + 1 && sz <= z0 + 14 && chunk.getBlockState(pos.set(sx, baseY + 1, sz)).isAir()) {
                    BlockState sg = chunk.getBlockState(pos.set(sx, baseY, sz));
                    if (sg.is(Blocks.SAND) || sg.is(Blocks.COARSE_DIRT) || sg.is(Blocks.GRAVEL)) {
                        double sideRoll = unit(mix(b + side * 31L));
                        if (sideRoll < 0.16) {
                            chunk.setBlockState(pos.set(sx, baseY + 1, sz), ClutterBlocks.STARFISH.withCount(1 + (int)(b & 2L), false));
                        } else if (sideRoll < 0.3) {
                            chunk.setBlockState(pos.set(sx, baseY + 1, sz), ClutterBlocks.SEASHELLS.withCount(1 + (int)(b & 3L), false));
                        } else if (sideRoll < 0.4) {
                            chunk.setBlockState(pos.set(sx, baseY + 1, sz), ClutterBlocks.DRIFTWOOD_ROOTS.withCount(1 + (int)(b & 1L), false));
                        } else if (sideRoll < 0.56) {
                            chunk.setBlockState(pos.set(sx, baseY + 1, sz), ClutterBlocks.SAND_DRIFT.withState(1, false, false, false, false));
                        }
                    }
                }
            }
        }
    }

    private static void placeCoastalRockPool(ChunkAccess chunk, int cx, int baseY, int cz, int x0, int z0, long bits, MutableBlockPos pos) {
        if (cx >= x0 + 2 && cx <= x0 + 13 && cz >= z0 + 2 && cz <= z0 + 13) {
            for (int dz = -1; dz <= 1; dz++) {
                for (int dx = -1; dx <= 1; dx++) {
                    int x = cx + dx;
                    int z = cz + dz;
                    if (Math.abs(dx) == 1 && Math.abs(dz) == 1 && (bits >> dx + dz + 2 & 1L) == 0L) {
                        chunk.setBlockState(pos.set(x, baseY, z), Blocks.COBBLESTONE.defaultBlockState());
                    } else {
                        chunk.setBlockState(pos.set(x, baseY - 1, z), Blocks.GRAVEL.defaultBlockState());
                        chunk.setBlockState(pos.set(x, baseY, z), Blocks.WATER.defaultBlockState());
                        if (dx == 0 && dz == 0) {
                            chunk.setBlockState(pos.set(x, baseY, z), ClutterBlocks.STARFISH.withCount(2, true));
                        } else if ((bits + dx * 3L + dz * 7L & 3L) == 0L) {
                            chunk.setBlockState(pos.set(x, baseY, z), ClutterBlocks.SEASHELLS.withCount(2, true));
                        }
                    }
                }
            }
        }
    }

    private static void placeSavannaBaobab(ChunkAccess chunk, TerrainEngine terrain, int cx, int baseY, int cz, int x0, int z0, long bits, MutableBlockPos pos) {
        if (cx >= x0 + 4 && cx <= x0 + 11 && cz >= z0 + 4 && cz <= z0 + 11) {
            if (baseY + 16 < chunk.getMaxY()) {
                for (int dz = -1; dz <= 1; dz++) {
                    for (int dx = -1; dx <= 1; dx++) {
                        BlockState g = chunk.getBlockState(pos.set(cx + dx, baseY, cz + dz));
                        if (!g.is(Blocks.GRASS_BLOCK) && !g.is(Blocks.COARSE_DIRT) && !g.is(Blocks.DIRT)) {
                            return;
                        }

                        if (!chunk.getBlockState(pos.set(cx + dx, baseY + 1, cz + dz)).isAir()) {
                            return;
                        }
                    }
                }

                int trunkH = 7 + Math.floorMod(mix(bits + 61L), 4);
                BlockState bark = Blocks.ACACIA_WOOD.defaultBlockState();
                BlockState leaf = (BlockState)Blocks.ACACIA_LEAVES.defaultBlockState().setValue(BlockStateProperties.PERSISTENT, true);

                for (int y = 0; y <= trunkH; y++) {
                    for (int dz = -1; dz <= 1; dz++) {
                        for (int dx = -1; dx <= 1; dx++) {
                            boolean corner = Math.abs(dx) == 1 && Math.abs(dz) == 1;
                            if ((!corner || y < 2 || y >= trunkH - 1) && (!corner || y != trunkH)) {
                                chunk.setBlockState(pos.set(cx + dx, baseY + y, cz + dz), bark);
                            }
                        }
                    }
                }

                int[][] dirs = new int[][]{{2, 0}, {-2, 0}, {0, 2}, {0, -2}, {2, 2}, {-2, -2}};

                for (int i = 0; i < dirs.length; i++) {
                    int bx = cx + dirs[i][0];
                    int bz = cz + dirs[i][1];
                    int by = baseY + trunkH + 1 + (i & 1);
                    chunk.setBlockState(pos.set(cx + Integer.signum(dirs[i][0]), baseY + trunkH, cz + Integer.signum(dirs[i][1])), bark);
                    chunk.setBlockState(pos.set(bx, by, bz), bark);

                    for (int ldz = -2; ldz <= 2; ldz++) {
                        for (int ldx = -2; ldx <= 2; ldx++) {
                            if (Math.abs(ldx) != 2 || Math.abs(ldz) != 2) {
                                int lx = bx + ldx;
                                int lz = bz + ldz;
                                if (lx >= x0 && lx <= x0 + 15 && lz >= z0 && lz <= z0 + 15) {
                                    if (chunk.getBlockState(pos.set(lx, by + 1, lz)).isAir()) {
                                        chunk.setBlockState(pos, leaf);
                                    }

                                    if (Math.abs(ldx) <= 1 && Math.abs(ldz) <= 1 && chunk.getBlockState(pos.set(lx, by + 2, lz)).isAir()) {
                                        chunk.setBlockState(pos, leaf);
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    private static void placeDeadSnag(ChunkAccess chunk, int cx, int baseY, int cz, int x0, int z0, long bits, MutableBlockPos pos) {
        if (cx >= x0 + 2 && cx <= x0 + 13 && cz >= z0 + 2 && cz <= z0 + 13 && baseY + 10 < chunk.getMaxY()) {
            if (isSoil(chunk.getBlockState(pos.set(cx, baseY, cz)))) {
                for (int y = 1; y <= 6; y++) {
                    if (!chunk.getBlockState(pos.set(cx, baseY + y, cz)).isAir()) {
                        return;
                    }
                }

                int h = 5 + Math.floorMod(mix(bits + 71L), 4);
                BlockState log = Blocks.DARK_OAK_LOG.defaultBlockState();

                for (int y = 1; y <= h; y++) {
                    chunk.setBlockState(pos.set(cx, baseY + y, cz), log);
                }

                Direction d = HORIZONTAL[Math.floorMod(mix(bits + 72L), 4)];
                chunk.setBlockState(
                    pos.set(cx + d.getStepX(), baseY + h - 2, cz + d.getStepZ()), (BlockState)log.setValue(RotatedPillarBlock.AXIS, d.getAxis())
                );
                Direction mDir = d.getClockWise();
                int mx = cx + mDir.getStepX();
                int mz = cz + mDir.getStepZ();
                if (isSoil(chunk.getBlockState(pos.set(mx, baseY, mz))) && chunk.getBlockState(pos.set(mx, baseY + 1, mz)).isAir()) {
                    chunk.setBlockState(pos, ClutterBlocks.BROWN_MUSHROOM_CLUSTER.withCount(3, false));
                }
            }
        }
    }

    public static boolean isLakeshoreSnagBiome(BiomeKind biome) {
        return isBroadleafForest(biome) || isConifer(biome) || isSwamp(biome) || biome == BiomeKind.PLAINS || biome == BiomeKind.MEADOW;
    }

    public static boolean isLakeshoreSnagColumn(long seed, int x, int z, TerrainEngine.Column col) {
        if (col.river() || col.lake() || col.waterLevel() > col.height()) {
            return false;
        } else if (col.slope() > 0.22) {
            return false;
        } else if (col.lakeShoreline() <= 0.12 && col.lakeInfluence() <= 0.35) {
            return false;
        } else {
            return !isLakeshoreSnagBiome(col.biome()) ? false : !LakePlantDecorator.isBoatLandingGap(seed, x, z);
        }
    }

    public static boolean isLakeshoreSnagClusterChunk(long seed, int chunkX, int chunkZ) {
        int gx = Math.floorDiv(chunkX, 3);
        int gz = Math.floorDiv(chunkZ, 3);
        long cellBits = hash(seed ^ 5655003890585831521L, gx, gz);
        int pickX = Math.floorMod(mix(cellBits + 1L), 3);
        int pickZ = Math.floorMod(mix(cellBits + 2L), 3);
        return Math.floorMod(chunkX, 3) == pickX && Math.floorMod(chunkZ, 3) == pickZ;
    }

    public static boolean hasNearbyCalmShallowLake(TerrainEngine terrain, int x, int z) {
        for (int dist : new int[]{3, 6, 9}) {
            for (Direction d : HORIZONTAL) {
                TerrainEngine.Column probe = terrain.sample(x + d.getStepX() * dist, z + d.getStepZ() * dist);
                if (probe.lake() && !probe.river()) {
                    int depth = probe.waterLevel() - probe.height();
                    if (depth >= 1 && depth <= 3) {
                        return true;
                    }
                }
            }
        }

        return false;
    }

    public static boolean isLakeshoreSnagEligible(TerrainEngine terrain, long seed, int x, int z) {
        if (!terrain.settings().waterWindTracesEnabled()) {
            return false;
        } else {
            if (terrain.settings().isV4OrLater() && (terrain.wonderAt(x, z).present() || terrain.yellowstoneAt(x, z).present())) {
                return false;
            }
            TerrainEngine.Column col = terrain.sample(x, z);
            if (!isLakeshoreSnagColumn(seed, x, z, col)) {
                return false;
            } else {
                return col.biome() == BiomeKind.TSINGY_SPIRES && terrain.tsingyLiftAt(x, z, col) >= 1.2 ? false : hasNearbyCalmShallowLake(terrain, x, z);
            }
        }
    }

    public static int[] findLakeshoreSnagAnchor(TerrainEngine terrain, long seed, int x0, int z0, List<BoundingBox> structureBoxes) {
        if (!terrain.settings().waterWindTracesEnabled()) {
            return null;
        }

        if (!isLakeshoreSnagClusterChunk(seed, x0 >> 4, z0 >> 4)) {
            return null;
        }

        int minY = terrain.bounds().minY() + 4;
        int maxY = terrain.bounds().maxY() - 10;
        long bits = hash(seed ^ 7109446714229108819L, x0 >> 4, z0 >> 4);
        int start = Math.floorMod(bits, LAKESHORE_SNAG_CANDIDATES.length);

        for (int i = 0; i < LAKESHORE_SNAG_CANDIDATES.length; i++) {
            int[] off = LAKESHORE_SNAG_CANDIDATES[(start + i) % LAKESHORE_SNAG_CANDIDATES.length];
            int cx = x0 + off[0];
            int cz = z0 + off[1];
            TerrainEngine.Column col = terrain.sample(cx, cz);
            int h = col.height();
            if (h >= minY && h < maxY && !inStructure(structureBoxes, cx, h + 1, cz) && isLakeshoreSnagEligible(terrain, seed, cx, cz)) {
                return new int[]{cx, cz};
            }
        }

        return null;
    }

    private static boolean placeLakeshoreSnagCluster(
        ChunkAccess chunk, TerrainEngine terrain, long seed, int x0, int z0, List<BoundingBox> structureBoxes, MutableBlockPos pos
    ) {
        int[] anchor = findLakeshoreSnagAnchor(terrain, seed, x0, z0, structureBoxes);
        if (anchor == null) {
            return false;
        }

        int ax = anchor[0];
        int az = anchor[1];
        TerrainEngine.Column anchorCol = terrain.sample(ax, az);
        long clusterBits = hash(seed ^ 8341101135592775441L, ax, az);
        int targetCount = 2 + Math.floorMod(mix(clusterBits + 11L), 3);
        int[] placedX = new int[targetCount];
        int[] placedZ = new int[targetCount];
        int placed = 0;
        int offsetRotate = Math.floorMod(mix(clusterBits + 13L), SNAG_CLUSTER_OFFSETS.length - 1);

        for (int idx = 0; idx < SNAG_CLUSTER_OFFSETS.length && placed < targetCount; idx++) {
            int[] off = idx == 0 ? SNAG_CLUSTER_OFFSETS[0] : SNAG_CLUSTER_OFFSETS[1 + (offsetRotate + idx - 1) % (SNAG_CLUSTER_OFFSETS.length - 1)];
            int sx = ax + off[0];
            int sz = az + off[1];
            if (sx >= x0 + 2 && sx <= x0 + 13 && sz >= z0 + 2 && sz <= z0 + 13) {
                boolean tooClose = false;

                for (int j = 0; j < placed; j++) {
                    if (Math.max(Math.abs(sx - placedX[j]), Math.abs(sz - placedZ[j])) < 2) {
                        tooClose = true;
                        break;
                    }
                }

                if (!tooClose) {
                    TerrainEngine.Column sc = terrain.sample(sx, sz);
                    int sy = sc.height();
                    if (!sc.river()
                        && !sc.lake()
                        && sc.waterLevel() <= sy
                        && !(sc.slope() > 0.24)
                        && sy >= chunk.getMinY() + 4
                        && sy + 9 < chunk.getMaxY()
                        && !inStructure(structureBoxes, sx, sy + 1, sz)
                        && !LakePlantDecorator.isBoatLandingGap(seed, sx, sz)) {
                        BlockState ground = chunk.getBlockState(pos.set(sx, sy, sz));
                        if (isSoil(ground) || ground.is(Blocks.SAND) || ground.is(Blocks.CLAY) || ground.is(Blocks.GRAVEL)) {
                            long sb = mix(clusterBits ^ idx * -7046029254386353131L);
                            int snagH = placed == 0 ? 5 + Math.floorMod(mix(sb + 1L), 3) : 3 + Math.floorMod(mix(sb + 1L), 4);
                            boolean clear = true;

                            for (int y = 1; y <= snagH + 1; y++) {
                                if (!chunk.getBlockState(pos.set(sx, sy + y, sz)).isAir()) {
                                    clear = false;
                                    break;
                                }
                            }

                            if (clear) {
                                BlockState log = weatheredLakeshoreSnagLog(anchorCol.biome(), sb);

                                for (int y = 1; y <= snagH; y++) {
                                    chunk.setBlockState(pos.set(sx, sy + y, sz), log);
                                }

                                if (snagH >= 5) {
                                    Direction d = HORIZONTAL[Math.floorMod(mix(sb + 2L), 4)];
                                    int lx = sx + d.getStepX();
                                    int lz = sz + d.getStepZ();
                                    int ly = sy + snagH - 2;
                                    if (lx >= x0 + 1
                                        && lx <= x0 + 14
                                        && lz >= z0 + 1
                                        && lz <= z0 + 14
                                        && !inStructure(structureBoxes, lx, ly, lz)
                                        && chunk.getBlockState(pos.set(lx, ly, lz)).isAir()) {
                                        chunk.setBlockState(pos, (BlockState)log.setValue(RotatedPillarBlock.AXIS, d.getAxis()));
                                    }
                                }

                                if (placed == 0) {
                                    Direction mDir = HORIZONTAL[Math.floorMod(mix(sb + 3L), 4)];
                                    int mx = sx + mDir.getStepX();
                                    int mz = sz + mDir.getStepZ();
                                    if (mx >= x0 + 1
                                        && mx <= x0 + 14
                                        && mz >= z0 + 1
                                        && mz <= z0 + 14
                                        && !inStructure(structureBoxes, mx, sy + 1, mz)
                                        && isSoil(chunk.getBlockState(pos.set(mx, sy, mz)))
                                        && chunk.getBlockState(pos.set(mx, sy + 1, mz)).isAir()) {
                                        chunk.setBlockState(
                                            pos,
                                            (sb & 1L) == 0L
                                                ? ClutterBlocks.DRIFTWOOD_ROOTS.withCount(2, false)
                                                : ClutterBlocks.BROWN_MUSHROOM_CLUSTER.withCount(2, false)
                                        );
                                    }
                                }

                                placedX[placed] = sx;
                                placedZ[placed] = sz;
                                placed++;
                            }
                        }
                    }
                }
            }
        }

        return placed > 0;
    }

    private static BlockState weatheredLakeshoreSnagLog(BiomeKind biome, long sb) {
        int roll = Math.floorMod(mix(sb + 5L), 3);
        if (biome == BiomeKind.DARK_FOREST || isSwamp(biome)) {
            return switch (roll) {
                case 0 -> Blocks.DARK_OAK_LOG.defaultBlockState();
                case 1 -> Blocks.STRIPPED_OAK_LOG.defaultBlockState();
                default -> Blocks.OAK_LOG.defaultBlockState();
            };
        } else if (biome != BiomeKind.BIRCH_FOREST && biome != BiomeKind.PLAINS && biome != BiomeKind.MEADOW) {
            return switch (roll) {
                case 0 -> Blocks.STRIPPED_BIRCH_LOG.defaultBlockState();
                case 1 -> Blocks.OAK_LOG.defaultBlockState();
                default -> Blocks.DARK_OAK_LOG.defaultBlockState();
            };
        } else {
            return switch (roll) {
                case 0 -> Blocks.STRIPPED_BIRCH_LOG.defaultBlockState();
                case 1 -> Blocks.STRIPPED_OAK_LOG.defaultBlockState();
                default -> Blocks.OAK_LOG.defaultBlockState();
            };
        }
    }

    private static void placeSwampHummock(ChunkAccess chunk, int cx, int baseY, int cz, int x0, int z0, long bits, MutableBlockPos pos) {
        if (cx >= x0 + 2 && cx <= x0 + 13 && cz >= z0 + 2 && cz <= z0 + 13) {
            BlockState g = chunk.getBlockState(pos.set(cx, baseY, cz));
            if (g.is(Blocks.GRASS_BLOCK) || g.is(Blocks.MUD)) {
                for (int dz = -1; dz <= 1; dz++) {
                    for (int dx = -1; dx <= 1; dx++) {
                        if (Math.abs(dx) != 1 || Math.abs(dz) != 1) {
                            int x = cx + dx;
                            int z = cz + dz;
                            chunk.setBlockState(
                                pos.set(x, baseY, z), (dx + dz & 1) == 0 ? Blocks.MUD.defaultBlockState() : Blocks.MOSS_BLOCK.defaultBlockState()
                            );
                        }
                    }
                }

                if (chunk.getBlockState(pos.set(cx, baseY + 1, cz)).isAir()) {
                    chunk.setBlockState(pos, Blocks.MOSS_BLOCK.defaultBlockState());
                    if (chunk.getBlockState(pos.set(cx, baseY + 2, cz)).isAir()) {
                        chunk.setBlockState(
                            pos, (bits & 1L) == 0L ? Blocks.FIREFLY_BUSH.defaultBlockState() : ClutterBlocks.BROWN_MUSHROOM_CLUSTER.withCount(3, false)
                        );
                    }
                }
            }
        }
    }

    private static boolean isUnderCanopyOrNearTrunk(ChunkAccess chunk, int lx, int y, int lz, int x0, int z0, MutableBlockPos pos) {
        int maxY = chunk.getMaxY() - 1;

        for (int dy = 2; dy <= 11 && y + dy <= maxY; dy += 3) {
            BlockState up = chunk.getBlockState(pos.set(x0 + lx, y + dy, z0 + lz));
            if (up.is(BlockTags.LEAVES) || up.is(BlockTags.LOGS)) {
                return true;
            }
        }

        for (Direction dir : HORIZONTAL) {
            int nx = lx + dir.getStepX() * 2;
            int nz = lz + dir.getStepZ() * 2;
            if (nx >= 0 && nx <= 15 && nz >= 0 && nz <= 15) {
                BlockState side = chunk.getBlockState(pos.set(x0 + nx, y + 1, z0 + nz));
                if (side.is(BlockTags.LOGS)) {
                    return true;
                }
            }
        }

        return false;
    }

    private static boolean inStructure(List<BoundingBox> boxes, int x, int y, int z) {
        if (boxes.isEmpty()) {
            return false;
        }

        for (int i = 0; i < boxes.size(); i++) {
            BoundingBox b = boxes.get(i);
            if (x >= b.minX() - 2 && x <= b.maxX() + 2 && z >= b.minZ() - 2 && z <= b.maxZ() + 2 && y >= b.minY() - 2 && y <= b.maxY() + 4) {
                return true;
            }
        }

        return false;
    }

    private static boolean isNaturalSupport(BlockState state) {
        return isSoil(state)
            || isRockOrScree(state)
            || state.is(Blocks.SAND)
            || state.is(Blocks.RED_SAND)
            || state.is(Blocks.CLAY)
            || state.is(Blocks.SANDSTONE)
            || state.is(Blocks.RED_SANDSTONE)
            || state.is(Blocks.TERRACOTTA)
            || dev.stratafront.world.StrataSpecialBlocks.isSaltCrust(state);
    }

    private static boolean isSoil(BlockState state) {
        return state.is(Blocks.GRASS_BLOCK)
            || state.is(Blocks.DIRT)
            || state.is(Blocks.COARSE_DIRT)
            || state.is(Blocks.ROOTED_DIRT)
            || state.is(Blocks.PODZOL)
            || state.is(Blocks.MUD)
            || state.is(Blocks.MOSS_BLOCK);
    }

    private static boolean isRockOrScree(BlockState state) {
        return state.is(Blocks.GRAVEL)
            || state.is(Blocks.STONE)
            || state.is(Blocks.ANDESITE)
            || state.is(Blocks.COBBLESTONE)
            || state.is(Blocks.MOSSY_COBBLESTONE)
            || state.is(Blocks.GRANITE)
            || state.is(Blocks.DIORITE)
            || state.is(Blocks.TUFF)
            || state.is(Blocks.DEEPSLATE)
            || state.is(Blocks.COBBLED_DEEPSLATE)
            || state.is(Blocks.CALCITE);
    }

    private static boolean isCoastal(BiomeKind biome) {
        return biome == BiomeKind.BEACH
            || biome == BiomeKind.STONY_SHORE
            || biome == BiomeKind.SEA_CLIFFS
            || biome == BiomeKind.WHITE_CLIFFS
            || biome == BiomeKind.OCEAN
            || biome == BiomeKind.DEEP_OCEAN
            || biome == BiomeKind.FROZEN_OCEAN;
    }

    private static boolean isSnowy(BiomeKind biome) {
        return biome == BiomeKind.SNOWY_PLAINS || biome == BiomeKind.SNOWY_TAIGA || biome == BiomeKind.FROZEN_PEAKS || biome == BiomeKind.GROVE;
    }

    private static boolean isSwamp(BiomeKind biome) {
        return biome == BiomeKind.SWAMP || biome == BiomeKind.MANGROVE_SWAMP;
    }

    private static boolean isArid(BiomeKind biome) {
        return biome == BiomeKind.DESERT
            || biome == BiomeKind.SAVANNA
            || biome == BiomeKind.BADLANDS
            || biome == BiomeKind.WOODED_BADLANDS
            || biome == BiomeKind.BRYCE_HOODOOS;
    }

    private static boolean isTrueDesertOrBadlands(BiomeKind biome) {
        return biome == BiomeKind.DESERT
            || biome == BiomeKind.BADLANDS
            || biome == BiomeKind.WOODED_BADLANDS
            || biome == BiomeKind.BRYCE_HOODOOS;
    }

    private static boolean isWarmGrasslandRegion(TerrainEngine terrain, long seed, int x, int z, TerrainEngine.Column col) {
        BiomeKind b = col.biome();
        if (isTrueDesertOrBadlands(b)) {
            return false;
        }
        if (b == BiomeKind.STEPPE || b == BiomeKind.MEDITERRANEAN_SCRUBLAND || b == BiomeKind.TALLGRASS_SAVANNA) {
            return true;
        }
        if (!terrain.settings().regionalIdentityEnabled()) {
            return false;
        }
        RegionalHabitat.Region r = RegionalHabitat.classify(terrain, seed, x, z, col);
        return r == RegionalHabitat.Region.STEPPE
            || r == RegionalHabitat.Region.MEDITERRANEAN_SCRUBLAND
            || r == RegionalHabitat.Region.TALLGRASS_SAVANNA;
    }

    private static boolean isNonDesertGrassland(TerrainEngine terrain, long seed, int x, int z, TerrainEngine.Column col) {
        BiomeKind b = col.biome();
        if (isTrueDesertOrBadlands(b)) {
            return false;
        }
        if (b == BiomeKind.STEPPE || b == BiomeKind.MEDITERRANEAN_SCRUBLAND || b == BiomeKind.TALLGRASS_SAVANNA || b == BiomeKind.PRAIRIE) {
            return true;
        }
        if (!terrain.settings().regionalIdentityEnabled()) {
            return false;
        }
        RegionalHabitat.Region r = RegionalHabitat.classify(terrain, seed, x, z, col);
        return r != RegionalHabitat.Region.THORNLANDS
            && r != RegionalHabitat.Region.HAMADA
            && r != RegionalHabitat.Region.SAND_SEA;
    }

    private static boolean isConifer(BiomeKind biome) {
        return biome == BiomeKind.TAIGA
            || biome == BiomeKind.OLD_GROWTH_PINE_TAIGA
            || biome == BiomeKind.SNOWY_TAIGA
            || biome == BiomeKind.GROVE
            || biome == BiomeKind.SHIELD
            || biome == BiomeKind.YOSEMITE_VALLEY
            || biome == BiomeKind.ALPINE_VALLEY
            || biome == BiomeKind.YELLOWSTONE_BASIN;
    }

    private static boolean isBroadleafForest(BiomeKind biome) {
        return biome == BiomeKind.FOREST
            || biome == BiomeKind.BIRCH_FOREST
            || biome == BiomeKind.DARK_FOREST
            || biome == BiomeKind.FLOWER_FOREST
            || biome == BiomeKind.CHERRY_GROVE
            || biome == BiomeKind.JUNGLE
            || biome == BiomeKind.BAMBOO_JUNGLE
            || biome == BiomeKind.WHITE_CLIFFS
            || biome == BiomeKind.TSINGY_SPIRES;
    }

    private static boolean isForestOrTaiga(BiomeKind biome) {
        return isConifer(biome) || isBroadleafForest(biome) || isSwamp(biome);
    }

    private static double patch(long seed, int x, int z, double scale) {
        double fx = x / scale;
        double fz = z / scale;
        int xi = (int)Math.floor(fx);
        int zi = (int)Math.floor(fz);
        double dx = fx - xi;
        double dz = fz - zi;
        dx = dx * dx * (3.0 - 2.0 * dx);
        dz = dz * dz * (3.0 - 2.0 * dz);
        double a = unit(hash(seed, xi, zi));
        double b = unit(hash(seed, xi + 1, zi));
        double c = unit(hash(seed, xi, zi + 1));
        double d = unit(hash(seed, xi + 1, zi + 1));
        return a + (b - a) * dx + (c + (d - c) * dx - (a + (b - a) * dx)) * dz;
    }

    private static long hash(long seed, int x, int z) {
        return mix(seed ^ x * -7046029254386353131L ^ z * -3335678366873096957L);
    }

    private static long mix(long bits) {
        bits = (bits ^ bits >>> 30) * -4658895280553007687L;
        bits = (bits ^ bits >>> 27) * -7723592293110705685L;
        return bits ^ bits >>> 31;
    }

    private static double unit(long bits) {
        return (bits >>> 11) * 1.110223E-16F;
    }

    @FunctionalInterface
    public interface ColumnSampler {
        TerrainEngine.Column sample(int var1, int var2);
    }

    enum Understory {
        KEEP,
        FERN,
        MOSSY_PEBBLES,
        BERRIES,
        PINECONES;

        static AmbientClutterDecorator.Understory pick(long seed, int x, int z, Weights weights) {
            if (weights.alder() <= 0.0 && weights.larch() <= 0.0) {
                return KEEP;
            } else {
                long bits = TerrainNoise.hash(seed ^ 8854872676285959945L, x, z);
                double draw = TerrainNoise.unit(bits);
                if (draw < 1.6 * weights.alder()) {
                    return (bits & 7L) < 5L ? FERN : MOSSY_PEBBLES;
                } else if (1.0 - draw < 1.6 * weights.larch()) {
                    return (bits & 7L) < 5L ? BERRIES : PINECONES;
                } else {
                    return KEEP;
                }
            }
        }
    }
}
