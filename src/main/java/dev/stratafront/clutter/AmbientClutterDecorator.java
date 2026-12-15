package dev.stratafront.clutter;

import dev.stratafront.terrain.BiomeKind;
import dev.stratafront.terrain.OreProspecting;
import dev.stratafront.terrain.TerrainEngine;
import dev.stratafront.terrain.TerrainNoise;
import dev.stratafront.terrain.WoodlandBiomes;
import dev.stratafront.terrain.WorldOption;
import dev.stratafront.trees.NaturalTransitions;
import dev.stratafront.trees.SizedWoodParts;
import dev.stratafront.world.LakePlantDecorator;
import dev.stratafront.world.LocalBoulders;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.RotatedPillarBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.material.Fluids;

/**
 * Geophilic-inspired clustered ambient ground clutter & micro-terrain decorator:
 * 3D pebbles (1-8), fallen twigs, pinecones, seashells (waterlogged), moss-draped fallen logs,
 * old forest stumps, mossy/scree boulders, leaf litter, wildflowers, dry grass, and firefly bushes.
 */
public final class AmbientClutterDecorator {
    private static final Direction[] HORIZONTAL = {
        Direction.NORTH, Direction.EAST, Direction.SOUTH, Direction.WEST
    };
    private static final int[][] GLADE_RIM_CANDIDATES = {
        { 2, 2 }, { 13, 2 }, { 2, 13 }, { 13, 13 }, { 7, 2 }, { 2, 8 }
    };
    private static final int SNAG_CLUSTER_CELL_CHUNKS = 3;
    private static final int[][] LAKESHORE_SNAG_CANDIDATES = {
        { 4, 4 }, { 11, 4 }, { 4, 11 }, { 11, 11 }, { 7, 4 }, { 4, 8 }, { 11, 8 }, { 8, 11 }
    };
    private static final int[][] SNAG_CLUSTER_OFFSETS = {
        { 0, 0 }, { 2, 1 }, { -2, 1 }, { 1, -2 }, { -1, -2 }, { 3, -1 }, { -3, -1 }, { 0, 3 }, { 0, -3 }, { 2, -2 }, { -2, 2 }
    };

    @FunctionalInterface
    public interface ColumnSampler {
        TerrainEngine.Column sample(int x, int z);
    }

    private AmbientClutterDecorator() {}

    // Select a palette only, never a new position. Opposite ends of the same
    // independent draw keep the other habitat stable when one rule is disabled.
    enum Understory {
        KEEP, FERN, MOSSY_PEBBLES, BERRIES, PINECONES;

        static Understory pick(long seed, int x, int z, WoodlandBiomes.Weights weights) {
            if (weights.alder() <= 0 && weights.larch() <= 0) return KEEP;
            long bits = TerrainNoise.hash(seed ^ 0x7AE2D3C8B1564F09L, x, z);
            double draw = TerrainNoise.unit(bits);
            // The shared field sums to at most 0.5. Leave at least 20% of the
            // original scatter even in the middle of the strongest stand.
            if (draw < 1.6 * weights.alder()) return (bits & 7) < 5 ? FERN : MOSSY_PEBBLES;
            if (1 - draw < 1.6 * weights.larch()) return (bits & 7) < 5 ? BERRIES : PINECONES;
            return KEEP;
        }
    }

    public static void place(ChunkAccess chunk, TerrainEngine terrain, long seed, List<BoundingBox> structureBoxes) {
        int x0 = chunk.getPos().getMinBlockX();
        int z0 = chunk.getPos().getMinBlockZ();
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        double meadowFlowerDensity = terrain.settings().option(WorldOption.MEADOW_FLOWERS);
        double gapsOption = terrain.settings().option(WorldOption.FOREST_GAPS);
        boolean woodlandBiomes = terrain.settings().woodlandBiomesEnabled();
        boolean waterWindTraces = terrain.settings().waterWindTracesEnabled();

        // 1. Macro micro-terrain features (rare per chunk): fallen logs, old stumps, and boulders.
        placeChunkMicroFeatures(chunk, terrain, seed, x0, z0, structureBoxes, pos);

        // 2. Clustered small 3D ground clutter & vanilla 26.3 flora accents.
        for (int lz = 0; lz < 16; lz++) {
            int bz = z0 + lz;
            for (int lx = 0; lx < 16; lx++) {
                int bx = x0 + lx;
                TerrainEngine.Column col = terrain.sample(bx, bz);
                int surfaceY = col.height();
                if (surfaceY < chunk.getMinY() + 2 || surfaceY >= chunk.getMaxY() - 2) continue;
                int y = surfaceY + 1;
                if (inStructure(structureBoxes, bx, y, bz)) continue;

                double slope = col.slope();
                if (slope > 0.68) continue;

                BlockState below = chunk.getBlockState(pos.set(bx, surfaceY, bz));
                if (!isNaturalSupport(below)) continue;

                BlockState at = chunk.getBlockState(pos.set(bx, y, bz));
                boolean isAir = at.isAir();
                boolean isWater = !isAir && at.getFluidState().is(Fluids.WATER) && at.getFluidState().isSource();
                if (!isAir && !isWater) continue;

                int waterDepth = col.waterLevel() > surfaceY ? col.waterLevel() - surfaceY : 0;
                if (isWater && waterDepth > 3) continue;

                long h = hash(seed ^ 0x4c17a9e3L, bx, bz);
                double roll = unit(h);
                double cluster = patch(seed ^ 0x71b3d2L, bx, bz, 18.0);
                BiomeKind biome = col.biome();

                // A. Shallow underwater & wet shoreline clutter (waterlogged river pebbles, seashells, starfish, coral rubble)
                if (isWater) {
                    if (isCoastal(biome) && (below.is(Blocks.SAND) || below.is(Blocks.GRAVEL))) {
                        if (cluster > 0.44 && roll < 0.068) {
                            int cnt = 1 + (int) (unit(mix(h + 1)) * 3.8);
                            chunk.setBlockState(pos.set(bx, y, bz), ClutterBlocks.SEASHELLS.withCount(cnt, true));
                        } else if (col.temperature() > 0.05 && cluster > 0.56 && roll < 0.098) {
                            int cnt = 1 + (int) (unit(mix(h + 21)) * 2.8);
                            chunk.setBlockState(pos.set(bx, y, bz), ClutterBlocks.STARFISH.withCount(cnt, true));
                        } else if (col.temperature() > 0.25 && cluster > 0.52 && roll < 0.132) {
                            int cnt = 1 + (int) (unit(mix(h + 22)) * 3.5);
                            chunk.setBlockState(pos.set(bx, y, bz), ClutterBlocks.CORAL_RUBBLE.withCount(cnt, true));
                        } else if (cluster > 0.36 && roll < 0.19) {
                            int cnt = 1 + (int) (unit(mix(h + 2)) * 5.8);
                            chunk.setBlockState(pos.set(bx, y, bz), ClutterBlocks.RIVER_PEBBLES.withCount(cnt, true));
                        }
                    } else if (col.river() || col.riverInfluence() > 0.15 || col.lake() || col.lakeShoreline() > 0.05) {
                        if (cluster > 0.38 && roll < 0.17) {
                            int cnt = 2 + (int) (unit(mix(h + 3)) * 6.8);
                            GroundClutterBlock pebble = riverPebbleBlock(terrain, col, seed, bx, bz, waterWindTraces);
                            chunk.setBlockState(pos.set(bx, y, bz), pebble.withCount(cnt, true));
                        } else if (isSwamp(biome) && waterDepth == 1 && cluster > 0.62 && roll < 0.22) {
                            int cnt = 1 + (int) (unit(mix(h + 23)) * 2.6);
                            chunk.setBlockState(pos.set(bx, y, bz), ClutterBlocks.DRIFTWOOD_ROOTS.withCount(cnt, true));
                        }
                    }
                    continue;
                }

                // A2. Wind-sculpted Snow Drifts & Alpine Couloir Snow Feathering (SNOW layers 1..6)
                boolean alpineSnowZone = surfaceY > terrain.bounds().seaLevel() + 120 && below.is(Blocks.SNOW_BLOCK);
                if ((isSnowy(biome) || alpineSnowZone) && slope <= 0.52 && (below.is(Blocks.GRASS_BLOCK) || below.is(Blocks.SNOW_BLOCK)
                    || below.is(Blocks.STONE) || below.is(Blocks.PODZOL) || below.is(Blocks.ANDESITE) || below.is(Blocks.DIORITE))) {
                    double driftWave = patch(seed ^ 0x510df1L, (int) (bx * 1.3 + bz * 0.4), (int) (bz * 0.65 - bx * 0.25), 14.0);
                    if (driftWave > 0.36) {
                        int layers = 1 + (int) Math.clamp(Math.round((driftWave - 0.36) * 8.5), 0, 5);
                        if (below.is(Blocks.SNOW_BLOCK) || layers >= 2) {
                            chunk.setBlockState(pos.set(bx, y, bz),
                                Blocks.SNOW.defaultBlockState().setValue(BlockStateProperties.LAYERS, layers));
                            continue;
                        }
                    }
                }

                // B. Dry coastal beach, smooth beach-to-grass transition (Sand Drift + pebbles), stony shore & sea cliff base
                if (biome == BiomeKind.BEACH || (surfaceY <= terrain.bounds().seaLevel() + 10 && slope <= 0.40
                    && (below.is(Blocks.COARSE_DIRT) || below.is(Blocks.ROOTED_DIRT) || below.is(Blocks.GRASS_BLOCK))
                    && hasNearbySand(chunk, lx, surfaceY, lz, x0, z0, pos))) {
                    if (below.is(Blocks.SAND)) {
                        if (cluster > 0.48 && roll < 0.068) {
                            int cnt = 1 + (int) (unit(mix(h + 4)) * 3.6);
                            chunk.setBlockState(pos.set(bx, y, bz), ClutterBlocks.SEASHELLS.withCount(cnt, false));
                        } else if (col.temperature() > 0.05 && cluster > 0.62 && roll < 0.095) {
                            int cnt = 1 + (int) (unit(mix(h + 24)) * 2.6);
                            chunk.setBlockState(pos.set(bx, y, bz), ClutterBlocks.STARFISH.withCount(cnt, false));
                        } else if (col.temperature() > 0.25 && cluster > 0.60 && roll < 0.12) {
                            int cnt = 1 + (int) (unit(mix(h + 25)) * 3.2);
                            chunk.setBlockState(pos.set(bx, y, bz), ClutterBlocks.CORAL_RUBBLE.withCount(cnt, false));
                        } else if (cluster > 0.58 && roll < 0.145) {
                            int cnt = 1 + (int) (unit(mix(h + 26)) * 2.8);
                            chunk.setBlockState(pos.set(bx, y, bz), ClutterBlocks.DRIFTWOOD_ROOTS.withCount(cnt, false));
                        } else if (surfaceY >= terrain.bounds().seaLevel() + 2 && cluster > 0.62 && roll < 0.19) {
                            chunk.setBlockState(pos.set(bx, y, bz), Blocks.SHORT_DRY_GRASS.defaultBlockState());
                        }
                        continue;
                    }
                    if (below.is(Blocks.COARSE_DIRT) || below.is(Blocks.ROOTED_DIRT) || below.is(Blocks.GRASS_BLOCK)) {
                        int sandDist = distanceToSand(chunk, lx, surfaceY, lz, x0, z0, pos);
                        if (sandDist <= 3) {
                            double driftNoise = patch(seed ^ 0x5a4d71L, bx, bz, 6.5);
                            double driftChance = sandDist == 1 ? 0.68 : sandDist == 2 ? 0.44 : 0.22;
                            if (driftNoise > 0.24 && roll < driftChance) {
                                int layers = sandDist == 1 && driftNoise > 0.58 ? 2 : 1;
                                if (sandDist == 1 && driftNoise > 0.78) layers = 3;
                                chunk.setBlockState(pos.set(bx, y, bz), ClutterBlocks.SAND_DRIFT.withState(layers, false, false, false, false));
                                continue;
                            }
                            if ((below.is(Blocks.COARSE_DIRT) || below.is(Blocks.ROOTED_DIRT)) && roll < 0.78) {
                                int cnt = 2 + (int) (unit(mix(h + 34)) * 5.6);
                                GroundClutterBlock peb = (h & 3L) == 0L ? ClutterBlocks.RIVER_PEBBLES : ClutterBlocks.SANDSTONE_PEBBLES;
                                chunk.setBlockState(pos.set(bx, y, bz), peb.withCount(cnt, false));
                                continue;
                            }
                        }
                    }
                    if (biome == BiomeKind.BEACH) continue;
                }
                if (biome == BiomeKind.STONY_SHORE || (biome == BiomeKind.SEA_CLIFFS && surfaceY <= terrain.bounds().seaLevel() + 4)) {
                    if (cluster > 0.36 && roll < 0.18) {
                        int cnt = 2 + (int) (unit(mix(h + 6)) * 6.8);
                        chunk.setBlockState(pos.set(bx, y, bz), ClutterBlocks.RIVER_PEBBLES.withCount(cnt, false));
                    } else if (cluster > 0.64 && roll < 0.215) {
                        chunk.setBlockState(pos.set(bx, y, bz), ClutterBlocks.DRIFTWOOD_ROOTS.withCount(1 + (int) (unit(mix(h + 27)) * 2.4), false));
                    }
                    continue;
                }

                // C. Riverbank & wetland edges (dry strip right next to water)
                if ((col.riverInfluence() > 0.16 || col.lakeShoreline() > 0.08 || isSwamp(biome)) && slope <= 0.48) {
                    if (below.is(Blocks.GRAVEL) || below.is(Blocks.SAND) || below.is(Blocks.CLAY) || below.is(Blocks.MUD)) {
                        if (cluster > 0.36 && roll < 0.16) {
                            int cnt = 2 + (int) (unit(mix(h + 7)) * 6.8);
                            GroundClutterBlock pebble = riverPebbleBlock(terrain, col, seed, bx, bz, waterWindTraces);
                            chunk.setBlockState(pos.set(bx, y, bz), pebble.withCount(cnt, false));
                            continue;
                        }
                        if (cluster > 0.52 && roll < 0.21) {
                            int cnt = 1 + (int) (unit(mix(h + 8)) * 3.2);
                            chunk.setBlockState(pos.set(bx, y, bz), ClutterBlocks.FALLEN_TWIGS.withCount(cnt, false));
                            continue;
                        }
                    }
                    if ((isSwamp(biome) || col.temperature() > -0.1) && below.is(Blocks.GRASS_BLOCK) || below.is(Blocks.MUD)) {
                        if (cluster > 0.68 && roll < 0.032) {
                            chunk.setBlockState(pos.set(bx, y, bz), Blocks.FIREFLY_BUSH.defaultBlockState());
                            continue;
                        }
                    }
                }

                // D. Arid biomes (deserts, savannas, badlands, bryce hoodoos)
                if (isArid(biome)) {
                    if (cluster > 0.44 && roll < 0.105) {
                        int cnt = 1 + (int) (unit(mix(h + 9)) * 6.6);
                        chunk.setBlockState(pos.set(bx, y, bz), ClutterBlocks.SANDSTONE_PEBBLES.withCount(cnt, false));
                    } else if (biome == BiomeKind.DESERT && below.is(Blocks.SAND) && cluster > 0.58 && roll < 0.145) {
                        chunk.setBlockState(pos.set(bx, y, bz),
                            (roll < 0.132 ? Blocks.SHORT_DRY_GRASS : Blocks.TALL_DRY_GRASS).defaultBlockState());
                    } else if (biome == BiomeKind.DESERT && below.is(Blocks.SAND) && cluster > 0.72 && roll < 0.153
                        && y + 4 < chunk.getMaxY() && hasOpenCactusSpace(chunk, bx, y, bz, x0, z0, pos)) {
                        int ch = 2 + (int) Math.floorMod(mix(h + 31), 3);
                        for (int cy = 0; cy < ch; cy++) {
                            chunk.setBlockState(pos.set(bx, y + cy, bz), Blocks.CACTUS.defaultBlockState());
                        }
                        if ((h & 3L) != 0L) {
                            chunk.setBlockState(pos.set(bx, y + ch, bz), Blocks.CACTUS_FLOWER.defaultBlockState());
                        }
                    } else if (biome == BiomeKind.WOODED_BADLANDS) {
                        boolean sandSoil = below.is(Blocks.RED_SAND) || below.is(Blocks.SAND);
                        boolean mesaEarth = below.is(Blocks.GRASS_BLOCK) || below.is(Blocks.COARSE_DIRT) || below.is(Blocks.ROOTED_DIRT);
                        if (mesaEarth && cluster > 0.30 && roll < 0.28) {
                            chunk.setBlockState(pos.set(bx, y, bz),
                                (roll < 0.21 ? Blocks.SHORT_DRY_GRASS : Blocks.TALL_DRY_GRASS).defaultBlockState());
                        } else if (sandSoil && cluster > 0.44 && roll < 0.19) {
                            chunk.setBlockState(pos.set(bx, y, bz),
                                (roll < 0.14 ? Blocks.SHORT_DRY_GRASS : Blocks.DEAD_BUSH).defaultBlockState());
                        } else if (sandSoil && cluster > 0.70 && roll < 0.205
                            && y + 4 < chunk.getMaxY() && hasOpenCactusSpace(chunk, bx, y, bz, x0, z0, pos)) {
                            int ch = 2 + (int) Math.floorMod(mix(h + 31), 3);
                            for (int cy = 0; cy < ch; cy++) {
                                chunk.setBlockState(pos.set(bx, y + cy, bz), Blocks.CACTUS.defaultBlockState());
                            }
                            if ((h & 3L) != 0L) {
                                chunk.setBlockState(pos.set(bx, y + ch, bz), Blocks.CACTUS_FLOWER.defaultBlockState());
                            }
                        } else if (mesaEarth && cluster > 0.50 && roll < 0.34) {
                            int cnt = 1 + (int) (unit(mix(h + 10)) * 3.0);
                            chunk.setBlockState(pos.set(bx, y, bz), ClutterBlocks.FALLEN_TWIGS.withCount(cnt, false));
                        } else if (cluster > 0.54 && roll < 0.38) {
                            int cnt = 1 + (int) (unit(mix(h + 19)) * 4.5);
                            chunk.setBlockState(pos.set(bx, y, bz), ClutterBlocks.SANDSTONE_PEBBLES.withCount(cnt, false));
                        }
                    } else if (biome != BiomeKind.DESERT && below.is(Blocks.GRASS_BLOCK) && cluster > 0.42 && roll < 0.18) {
                        chunk.setBlockState(pos.set(bx, y, bz),
                            (roll < 0.15 ? Blocks.SHORT_DRY_GRASS : Blocks.TALL_DRY_GRASS).defaultBlockState());
                    } else if ((biome == BiomeKind.SAVANNA || biome == BiomeKind.BRYCE_HOODOOS)
                        && cluster > 0.58 && roll < 0.21) {
                        int cnt = 1 + (int) (unit(mix(h + 10)) * 2.8);
                        chunk.setBlockState(pos.set(bx, y, bz), ClutterBlocks.FALLEN_TWIGS.withCount(cnt, false));
                    }
                    continue;
                }

                // E. Rocky slopes, scree, gravel & mountain benches (from our blended transitions!)
                if (isRockOrScree(below)) {
                    if (cluster > 0.34 && roll < 0.165) {
                        int cnt = 2 + (int) (unit(mix(h + 11)) * 6.8);
                        GroundClutterBlock pebble = below.is(Blocks.DEEPSLATE) || below.is(Blocks.COBBLED_DEEPSLATE) || below.is(Blocks.TUFF)
                            ? ClutterBlocks.DEEPSLATE_PEBBLES
                            : (col.humidity() > 0.25 && isForestOrTaiga(biome) ? ClutterBlocks.MOSSY_PEBBLES : ClutterBlocks.STONE_PEBBLES);
                        chunk.setBlockState(pos.set(bx, y, bz), pebble.withCount(cnt, false));
                    }
                    continue;
                }

                // F. Tree-anchored forest / taiga root rings (Geophilic discipline: dense under canopies, clean clearings)
                boolean underTree = isUnderCanopyOrNearTrunk(chunk, lx, y, lz, x0, z0, pos);
                // F0. Sweeping sunlit meadow glades & coastal headland heather (N01 natural transitions)
                if (!underTree && below.is(Blocks.GRASS_BLOCK) && slope <= 0.38) {
                    double glade = NaturalTransitions.meadowGlade(seed, bx, bz, col, gapsOption);
                    if (glade > 0.24 && meadowFlowerDensity > 0.0) {
                        double drift = patch(seed ^ 0x3f91b4L, bx, bz, 26.0);
                        double bloomRate = (0.045 + 0.19 * glade * drift) * Math.min(2.0, meadowFlowerDensity);
                        if (roll < bloomRate) {
                            chunk.setBlockState(pos.set(bx, y, bz), gladeBloom(col, drift, h));
                            continue;
                        }
                    }
                    double headland = NaturalTransitions.headlandExposure(terrain, bx, bz, col);
                    if (headland > 0.42 && cluster > 0.48) {
                        if (roll < 0.14 * headland) {
                            chunk.setBlockState(pos.set(bx, y, bz), Blocks.SHORT_DRY_GRASS.defaultBlockState());
                            continue;
                        }
                        if (roll < 0.175 * headland) {
                            int cnt = 1 + (int) (unit(mix(h + 41)) * 3.8);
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
                        count = 1 + (int) (unit(mix(h + 12)) * 3.6);
                    } else if (underTree && roll < 0.22) {
                        scatter = ClutterBlocks.FALLEN_TWIGS;
                        count = 1 + (int) (unit(mix(h + 13)) * 3.2);
                    } else if (underTree && roll < 0.275) {
                        scatter = (h & 3L) == 0L ? ClutterBlocks.RED_MUSHROOM_CLUSTER : ClutterBlocks.BROWN_MUSHROOM_CLUSTER;
                        count = 1 + (int) (unit(mix(h + 28)) * 3.4);
                    } else if (cluster > 0.62 && roll < 0.048 && isSoil(below)) {
                        scatter = ClutterBlocks.WILD_BERRY_CLUMP;
                        count = 1 + (int) (unit(mix(h + 29)) * 3.2);
                    } else if (cluster > 0.50 && roll < 0.088) {
                        scatter = ClutterBlocks.MOSSY_PEBBLES;
                        count = 1 + (int) (unit(mix(h + 14)) * 5.2);
                    } else {
                        continue;
                    }
                    // Use the continuous rule-filtered field, not the winning biome ID:
                    // a few ferns and cones overlap across the transition into bare Shield.
                    Understory palette = woodlandBiomes && biome == BiomeKind.SHIELD && isAir && waterDepth == 0
                        && isSoil(below) && !below.is(Blocks.MUD) && below.is(BlockTags.SUPPORTS_VEGETATION)
                        ? Understory.pick(seed, bx, bz, terrain.woodlandWeights(bx, bz, col)) : Understory.KEEP;
                    BlockState state = switch (palette) {
                        case KEEP -> scatter.withCount(count, false);
                        case FERN -> Blocks.FERN.defaultBlockState();
                        case MOSSY_PEBBLES -> ClutterBlocks.MOSSY_PEBBLES.withCount(count, false);
                        case BERRIES -> ClutterBlocks.WILD_BERRY_CLUMP.withCount(count, false);
                        case PINECONES -> ClutterBlocks.PINECONES.withCount(count, false);
                    };
                    chunk.setBlockState(pos.set(bx, y, bz), state);
                    continue;
                }

                if (isBroadleafForest(biome)) {
                    if (biome == BiomeKind.CHERRY_GROVE && below.is(Blocks.GRASS_BLOCK) && !underTree
                        && cluster > 0.44 && roll < 0.22) {
                        BlockState petals = forestLitter(biome, h);
                        if (petals != null) chunk.setBlockState(pos.set(bx, y, bz), petals);
                        continue;
                    }
                    if (biome == BiomeKind.TSINGY_SPIRES && terrain.tsingyLiftAt(bx, bz, col) >= 1.4) {
                        continue;
                    }
                    if (underTree && roll < 0.14) {
                        int cnt = 1 + (int) (unit(mix(h + 15)) * 3.5);
                        chunk.setBlockState(pos.set(bx, y, bz), ClutterBlocks.FALLEN_TWIGS.withCount(cnt, false));
                    } else if (underTree && roll < 0.205 && isSoil(below)) {
                        GroundClutterBlock mush = (biome == BiomeKind.DARK_FOREST ? (h & 1L) == 0L : (h & 3L) == 0L)
                            ? ClutterBlocks.RED_MUSHROOM_CLUSTER : ClutterBlocks.BROWN_MUSHROOM_CLUSTER;
                        chunk.setBlockState(pos.set(bx, y, bz), mush.withCount(1 + (int) (unit(mix(h + 30)) * 3.5), false));
                    } else if (underTree && roll < 0.39 && (below.is(Blocks.GRASS_BLOCK) || below.is(Blocks.DIRT)
                        || below.is(Blocks.PODZOL) || below.is(Blocks.COARSE_DIRT) || below.is(Blocks.ROOTED_DIRT)
                        || below.is(Blocks.MOSS_BLOCK))) {
                        BlockState litter = forestLitter(biome, h);
                        if (litter != null) chunk.setBlockState(pos.set(bx, y, bz), litter);
                    } else if (cluster > 0.66 && roll < 0.036 && isSoil(below)) {
                        chunk.setBlockState(pos.set(bx, y, bz),
                            ClutterBlocks.WILD_BERRY_CLUMP.withCount(1 + (int) (unit(mix(h + 32)) * 3.0), false));
                    } else if (cluster > 0.52 && roll < 0.075) {
                        int cnt = 1 + (int) (unit(mix(h + 16)) * 5.0);
                        chunk.setBlockState(pos.set(bx, y, bz), ClutterBlocks.MOSSY_PEBBLES.withCount(cnt, false));
                    }
                    continue;
                }

                // G. Plains, meadows & oasis/yosemite clearings
                if (biome == BiomeKind.PLAINS || biome == BiomeKind.MEADOW || biome == BiomeKind.DESERT_OASIS
                    || biome == BiomeKind.SEA_CLIFFS) {
                    if (below.is(Blocks.GRASS_BLOCK) && cluster > 0.58 && roll < 0.11) {
                        chunk.setBlockState(pos.set(bx, y, bz), wildflowers(h));
                    } else if (cluster > 0.52 && roll < 0.042 && slope > 0.12) {
                        int cnt = 1 + (int) (unit(mix(h + 17)) * 4.5);
                        chunk.setBlockState(pos.set(bx, y, bz), ClutterBlocks.STONE_PEBBLES.withCount(cnt, false));
                    } else if (below.is(Blocks.GRASS_BLOCK) && cluster > 0.74 && roll < 0.065) {
                        chunk.setBlockState(pos.set(bx, y, bz), Blocks.BUSH.defaultBlockState());
                    }
                }
            }
        }
        connectSandDrifts(chunk, terrain, x0, z0, pos);
    }

    private static GroundClutterBlock riverPebbleBlock(TerrainEngine terrain, TerrainEngine.Column col,
                                                       long seed, int bx, int bz, boolean waterWindTraces) {
        if (!waterWindTraces || (!col.river() && col.riverInfluence() <= 0.15)) {
            return ClutterBlocks.RIVER_PEBBLES;
        }
        OreProspecting.RockMix mix = terrain.upstreamRockMixAt(bx, bz);
        return pebbleBlockFor(mix.pickPebble(seed, bx, bz));
    }

    static GroundClutterBlock pebbleBlockFor(OreProspecting.PebbleClass pebbleClass) {
        return switch (pebbleClass) {
            case PALE_DIORITE -> ClutterBlocks.STONE_PEBBLES;
            case WARM_GRANITE -> ClutterBlocks.SANDSTONE_PEBBLES;
            case DARK_ANDESITE_TUFF -> ClutterBlocks.DEEPSLATE_PEBBLES;
            case MOSSY_STONE -> ClutterBlocks.MOSSY_PEBBLES;
            case MIXED -> ClutterBlocks.RIVER_PEBBLES;
        };
    }

    private static boolean hasNearbySand(ChunkAccess chunk, int lx, int surfaceY, int lz, int x0, int z0,
                                         BlockPos.MutableBlockPos pos) {
        return distanceToSand(chunk, lx, surfaceY, lz, x0, z0, pos) <= 3;
    }

    private static int distanceToSand(ChunkAccess chunk, int lx, int surfaceY, int lz, int x0, int z0,
                                      BlockPos.MutableBlockPos pos) {
        for (int r = 1; r <= 3; r++) {
            for (Direction d : HORIZONTAL) {
                int nx = lx + d.getStepX() * r;
                int nz = lz + d.getStepZ() * r;
                if (nx < 0 || nx > 15 || nz < 0 || nz > 15) continue;
                for (int dy = -1; dy <= 1; dy++) {
                    BlockState s = chunk.getBlockState(pos.set(x0 + nx, surfaceY + dy, z0 + nz));
                    if (s.is(Blocks.SAND) || s.is(Blocks.SANDSTONE)) return r;
                }
            }
        }
        return 99;
    }

    private static void connectSandDrifts(ChunkAccess chunk, TerrainEngine terrain, int x0, int z0,
                                          BlockPos.MutableBlockPos pos) {
        int sea = terrain.bounds().seaLevel();
        for (int lz = 0; lz < 16; lz++) {
            int bz = z0 + lz;
            for (int lx = 0; lx < 16; lx++) {
                int bx = x0 + lx;
                int y = terrain.sample(bx, bz).height() + 1;
                if (y > sea + 12 || y < chunk.getMinY() + 2 || y >= chunk.getMaxY() - 2) continue;
                BlockState state = chunk.getBlockState(pos.set(bx, y, bz));
                if (!state.is(ClutterBlocks.SAND_DRIFT)) continue;
                BlockPos anchor = pos.immutable();
                chunk.setBlockState(anchor, ClutterBlocks.SAND_DRIFT.connectedState(
                    chunk, anchor, state.getValue(SandDriftBlock.LAYERS)));
                // Worldgen may only inspect this chunk. Vanilla recomputes all faces once
                // the surrounding 3x3 is FULL, before this chunk starts ticking.
                if (chunk instanceof ProtoChunk proto && SandDriftBlock.Links.atRim(bx, bz)) {
                    proto.markPosForPostProcessing(anchor);
                }
            }
        }
    }

    private static void placeChunkMicroFeatures(ChunkAccess chunk, TerrainEngine terrain, long seed,
                                                int x0, int z0, List<BoundingBox> structureBoxes,
                                                BlockPos.MutableBlockPos pos) {
        boolean waterWindTraces = terrain.settings().waterWindTracesEnabled();
        // V06: Rare weathered dead-snag cluster on gentle dry calm-lake shores outside boat-landing gaps
        if (waterWindTraces && isLakeshoreSnagClusterChunk(seed, x0 >> 4, z0 >> 4)
            && placeLakeshoreSnagCluster(chunk, terrain, seed, x0, z0, structureBoxes, pos)) {
            return;
        }
        long bits = hash(seed ^ 0x9b2f13c5L, x0 >> 4, z0 >> 4);
        double pick = unit(bits);
        int lx = 4 + (int) (Math.floorMod(mix(bits + 1), 8));
        int lz = 4 + (int) (Math.floorMod(mix(bits + 2), 8));
        int bx = x0 + lx;
        int bz = z0 + lz;
        TerrainEngine.Column col = terrain.sample(bx, bz);
        int surfaceY = col.height();
        if (col.waterLevel() > surfaceY || surfaceY < chunk.getMinY() + 4 || surfaceY >= chunk.getMaxY() - 8) return;
        if (inStructure(structureBoxes, bx, surfaceY + 1, bz)) return;

        BiomeKind biome = col.biome();
        // Never drop logs, stumps, or extra boulders onto Tsingy limestone spire flanks; keep canyon paths clear
        if (biome == BiomeKind.TSINGY_SPIRES) {
            if (terrain.tsingyLiftAt(bx, bz, col) >= 1.2 || pick >= 0.24) {
                return;
            }
        }
        // Washed-up weathered beach driftwood logs adorned with starfish, seashells, coral rubble & sand drifts
        if (biome == BiomeKind.BEACH && col.slope() <= 0.24 && pick < 0.28) {
            placeBeachDriftwood(chunk, terrain, bx, bz, x0, z0, bits, pos);
            return;
        }
        // Coastal tide pools ONLY on rocky stony shores right at the surf line (never random puddles on dry sand!)
        if ((biome == BiomeKind.STONY_SHORE || biome == BiomeKind.SEA_CLIFFS) && col.slope() <= 0.20
            && surfaceY == terrain.bounds().seaLevel() + 1 && pick < 0.18) {
            BlockState base = chunk.getBlockState(pos.set(bx, surfaceY, bz));
            if (base.is(Blocks.STONE) || base.is(Blocks.COBBLESTONE) || base.is(Blocks.GRAVEL) || base.is(Blocks.ANDESITE)) {
                placeCoastalRockPool(chunk, bx, surfaceY, bz, x0, z0, bits, pos);
                return;
            }
        }
        // Savanna iconic thick-trunked Baobab tree (WWOO signature)
        if (biome == BiomeKind.SAVANNA && col.slope() <= 0.20 && pick < 0.045) {
            placeSavannaBaobab(chunk, terrain, bx, surfaceY, bz, x0, z0, bits, pos);
            return;
        }
        // Dark Forest leafless dead snag tree (WWOO signature)
        if (biome == BiomeKind.DARK_FOREST && col.slope() <= 0.26 && pick >= 0.49 && pick < 0.59) {
            placeDeadSnag(chunk, bx, surfaceY, bz, x0, z0, bits, pos);
            return;
        }
        // Swamp mud/moss hummock mound with firefly bush & 3D mushrooms
        if (isSwamp(biome) && col.slope() <= 0.20 && pick >= 0.49 && pick < 0.65) {
            placeSwampHummock(chunk, bx, surfaceY, bz, x0, z0, bits, pos);
            return;
        }
        double gapsOption = waterWindTraces ? terrain.settings().option(WorldOption.FOREST_GAPS) : 0.0;
        double glade = waterWindTraces ? NaturalTransitions.meadowGlade(seed, bx, bz, col, gapsOption) : 0.0;

        // Fallen tapered mossy log in forests & taiga (~19% of chunks on flat soil)
        if ((isBroadleafForest(biome) || isConifer(biome) || isSwamp(biome)) && col.slope() <= 0.28 && pick < 0.19) {
            if (waterWindTraces && glade >= 0.40) {
                int[] rimSpot = findGladeRimSpot(terrain, seed, x0, z0, gapsOption, structureBoxes);
                if (rimSpot != null) {
                    TerrainEngine.Column rimCol = terrain.sample(rimSpot[0], rimSpot[1]);
                    placeRimFallenLog(chunk, terrain, rimSpot[0], rimSpot[1], x0, z0, rimCol.biome(), bits, pos);
                }
                return;
            }
            placeFallenLog(chunk, terrain, bx, bz, x0, z0, biome, bits, pos);
            return;
        }
        // V04: Framing fallen log along sunlit forest glade rims (never inside the open clearing)
        if (waterWindTraces && (isBroadleafForest(biome) || isConifer(biome)) && !isSwamp(biome)
            && col.slope() <= 0.24 && pick >= 0.19 && pick < 0.23
            && glade < 0.38 && NaturalTransitions.gladeRim(glade) >= 0.42) {
            placeFallenLog(chunk, terrain, bx, bz, x0, z0, biome, bits, pos);
            return;
        }
        // Multi-size forest stump (~14% of forest/taiga chunks), often paired with a long fallen tapering trunk
        if ((isBroadleafForest(biome) || isConifer(biome)) && col.slope() <= 0.34 && pick >= 0.19 && pick < 0.33) {
            if (waterWindTraces && glade >= 0.45) {
                return;
            }
            placeOldStump(chunk, terrain, bx, surfaceY, bz, x0, z0, biome, bits, pos);
            return;
        }
        // Mossy / scree boulder (~20% of eligible chunks, boosted on Shield)
        double boulderLimit = biome == BiomeKind.SHIELD ? 0.62 : 0.50;
        if (col.slope() <= 0.42 && pick >= 0.33 && pick < boulderLimit
            && (isConifer(biome) || isBroadleafForest(biome) || biome == BiomeKind.PLAINS
                || biome == BiomeKind.MEADOW || isArid(biome))) {
            placeBoulder(chunk, terrain, bx, bz, x0, z0, biome, bits, pos, seed, structureBoxes);
        }
    }

    private static void placeFallenLog(ChunkAccess chunk, TerrainEngine terrain, int cx, int cz,
                                       int x0, int z0, BiomeKind biome, long bits, BlockPos.MutableBlockPos pos) {
        Direction dir = HORIZONTAL[(int) Math.floorMod(mix(bits + 3), 4)];
        int startTier = pickTrunkSizeTier(bits + 17L); // 0=0.75x, 1=1.0x, 2=1.25x, 3=1.5x
        int len = 4 + (int) (Math.floorMod(mix(bits + 4), 4)); // 4..7 blocks
        placeTaperedFallenTrunk(chunk, terrain, cx, cz, dir, len, startTier, x0, z0, biome, bits, pos);
    }

    private static void placeRimFallenLog(ChunkAccess chunk, TerrainEngine terrain, int cx, int cz,
                                          int x0, int z0, BiomeKind biome, long bits, BlockPos.MutableBlockPos pos) {
        Direction dir = HORIZONTAL[(int) Math.floorMod(mix(bits + 3), 4)];
        int endX = cx + dir.getStepX() * 3;
        int endZ = cz + dir.getStepZ() * 3;
        if (endX < x0 + 1 || endX > x0 + 14 || endZ < z0 + 1 || endZ > z0 + 14) {
            dir = dir.getOpposite();
        }
        int startTier = pickTrunkSizeTier(bits + 17L);
        int len = 4 + (int) (Math.floorMod(mix(bits + 4), 4));
        placeTaperedFallenTrunk(chunk, terrain, cx, cz, dir, len, startTier, x0, z0, biome, bits, pos);
    }

    /**
     * Deterministically scans up to 6 fixed candidate offsets inside the chunk ({@code x0 + 2..x0 + 13},
     * {@code z0 + 2..z0 + 13}) for a dry, low-slope glade-rim column outside structures.
     */
    public static int[] findGladeRimSpot(TerrainEngine terrain, long seed, int x0, int z0,
                                         double gapsOption, List<BoundingBox> structureBoxes) {
        int minY = terrain.bounds().minY() + 4;
        int maxY = terrain.bounds().maxY() - 8;
        for (int[] off : GLADE_RIM_CANDIDATES) {
            int cx = x0 + off[0];
            int cz = z0 + off[1];
            TerrainEngine.Column c = terrain.sample(cx, cz);
            int h = c.height();
            if (c.waterLevel() > h || c.slope() > 0.24 || h < minY || h >= maxY) continue;
            BiomeKind b = c.biome();
            if (!isBroadleafForest(b) && !isConifer(b)) continue;
            if (inStructure(structureBoxes, cx, h + 1, cz)) continue;
            double g = NaturalTransitions.meadowGlade(seed, cx, cz, c, gapsOption);
            if (g < 0.45 && NaturalTransitions.gladeRim(g) >= 0.30) {
                return new int[] { cx, cz };
            }
        }
        return null;
    }

    /**
     * Returns true when a fallen log starting at {@code (cx, cz)} along {@code dir} of length {@code len}
     * would pinch a narrow corridor: on at least one segment along the log, BOTH perpendicular sides (±2 blocks)
     * are steep ({@code slope > 0.38} or {@code |height - baseY| >= 3}) or submerged ({@code waterLevel > height}).
     */
    public static boolean blocksNarrowPass(TerrainEngine terrain, int cx, int cz, Direction dir, int len) {
        return blocksNarrowPass(terrain::sample, cx, cz, dir.getStepX(), dir.getStepZ(), len);
    }

    public static boolean blocksNarrowPass(ColumnSampler sampler, int cx, int cz, int stepX, int stepZ, int len) {
        if (len <= 0) return false;
        int perpX = -stepZ;
        int perpZ = stepX;
        int baseY = sampler.sample(cx, cz).height();
        for (int i = 0; i < len; i++) {
            int x = cx + stepX * i;
            int z = cz + stepZ * i;
            if (isSideBlocked(sampler.sample(x + perpX * 2, z + perpZ * 2), baseY)
                && isSideBlocked(sampler.sample(x - perpX * 2, z - perpZ * 2), baseY)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isSideBlocked(TerrainEngine.Column side, int baseY) {
        return side.waterLevel() > side.height()
            || side.slope() > 0.38
            || Math.abs(side.height() - baseY) >= 3;
    }

    private static void placeOldStump(ChunkAccess chunk, TerrainEngine terrain, int cx, int baseY, int cz,
                                      int x0, int z0, BiomeKind biome, long bits, BlockPos.MutableBlockPos pos) {
        if (!isSoil(chunk.getBlockState(pos.set(cx, baseY, cz)))) return;
        if (!chunk.getBlockState(pos.set(cx, baseY + 1, cz)).isAir()) return;

        // Pick varied trunk size: 0 = 0.75x, 1 = 1.0x, 2 = 1.25x, 3 = 1.5x
        int sizeTier = pickTrunkSizeTier(bits + 19L);
        int height = sizeTier >= 2 ? (unit(mix(bits + 21)) < 0.55 ? 1 : 2) : (unit(mix(bits + 21)) < 0.72 ? 1 : 2);
        String species = speciesIdForBiome(biome);
        BlockState standardLog = logForBiome(biome);
        BlockState stumpLog = SizedWoodParts.naturalLogByTier(species, sizeTier, Direction.Axis.Y, standardLog);

        for (int dy = 1; dy <= height; dy++) {
            if (!chunk.getBlockState(pos.set(cx, baseY + dy, cz)).isAir()) return;
        }
        for (int dy = 1; dy <= height; dy++) {
            chunk.setBlockState(pos.set(cx, baseY + dy, cz), stumpLog);
        }

        // Strict top-decor rules by stump size:
        // - 0.75x (tier 0): NO moss carpet, at most ONE single mushroom.
        // - 1.0x  (tier 1): moss carpet or mushroom allowed.
        // - 1.25x / 1.5x (tier 2..3): NO moss carpet (bare cut rings or mushrooms only).
        if (chunk.getBlockState(pos.set(cx, baseY + height + 1, cz)).isAir()) {
            double topRoll = unit(mix(bits + 22));
            if (sizeTier == 0) {
                if (topRoll < 0.42) {
                    chunk.setBlockState(pos.set(cx, baseY + height + 1, cz),
                        (topRoll < 0.21 ? Blocks.BROWN_MUSHROOM : Blocks.RED_MUSHROOM).defaultBlockState());
                }
            } else if (sizeTier == 1) {
                if (topRoll < 0.42) {
                    chunk.setBlockState(pos.set(cx, baseY + height + 1, cz), Blocks.MOSS_CARPET.defaultBlockState());
                } else if (topRoll < 0.70) {
                    chunk.setBlockState(pos.set(cx, baseY + height + 1, cz),
                        (topRoll < 0.56 ? Blocks.BROWN_MUSHROOM : Blocks.RED_MUSHROOM).defaultBlockState());
                }
            } else {
                // 1.25x & 1.5x: never moss carpet!
                if (topRoll < 0.36) {
                    chunk.setBlockState(pos.set(cx, baseY + height + 1, cz),
                        (topRoll < 0.18 ? Blocks.BROWN_MUSHROOM : Blocks.RED_MUSHROOM).defaultBlockState());
                }
            }
        }

        // Frequently pair the stump (~60%) with a long fallen trunk starting at the SAME thickness and tapering smoothly!
        boolean placedTrunk = false;
        if (unit(mix(bits + 29L)) < 0.62) {
            int startDirIdx = (int) Math.floorMod(mix(bits + 31L), 4);
            int targetLen = 5 + (int) Math.floorMod(mix(bits + 33L), 4); // 5..8 blocks long
            for (int attempt = 0; attempt < 4 && !placedTrunk; attempt++) {
                Direction fallDir = HORIZONTAL[(startDirIdx + attempt) & 3];
                int startX = cx + fallDir.getStepX() * 2;
                int startZ = cz + fallDir.getStepZ() * 2;
                placedTrunk = placeTaperedFallenTrunk(chunk, terrain, startX, startZ, fallDir,
                    targetLen, sizeTier, x0, z0, biome, bits ^ (attempt * 0x51a7L), pos);
            }
        }

        GroundClutterBlock around = isConifer(biome) ? ClutterBlocks.PINECONES : ClutterBlocks.FALLEN_TWIGS;
        for (Direction dir : HORIZONTAL) {
            int nx = cx + dir.getStepX();
            int nz = cz + dir.getStepZ();
            if (nx < x0 || nx > x0 + 15 || nz < z0 || nz > z0 + 15) continue;
            if (unit(mix(bits + 40L + dir.ordinal())) < 0.48
                && isNaturalSupport(chunk.getBlockState(pos.set(nx, baseY, nz)))
                && chunk.getBlockState(pos.set(nx, baseY + 1, nz)).isAir()) {
                int cnt = 1 + (int) (unit(mix(bits + 50L + dir.ordinal())) * 2.8);
                chunk.setBlockState(pos.set(nx, baseY + 1, nz), around.withCount(cnt, false));
            }
        }
    }

    /**
     * Places a fallen long trunk starting at {@code startTier} (0=0.75x..3=1.5x) and tapering smoothly down
     * toward {@code 0.5x}, surrounded by broken side branches, twigs, and scattered crown leaves.
     */
    private static boolean placeTaperedFallenTrunk(ChunkAccess chunk, TerrainEngine terrain, int startX, int startZ,
                                                   Direction dir, int len, int startTier, int x0, int z0,
                                                   BiomeKind biome, long bits, BlockPos.MutableBlockPos pos) {
        if (startX < x0 + 1 || startX > x0 + 14 || startZ < z0 + 1 || startZ > z0 + 14) return false;
        int baseY = terrain.sample(startX, startZ).height();
        int actualLen = 0;
        boolean gradeCut = false;
        for (int i = 0; i < len; i++) {
            int x = startX + dir.getStepX() * i;
            int z = startZ + dir.getStepZ() * i;
            if (x < x0 + 1 || x > x0 + 14 || z < z0 + 1 || z > z0 + 14) break;
            TerrainEngine.Column c = terrain.sample(x, z);
            if (c.waterLevel() > c.height() || Math.abs(c.height() - baseY) > 1) break;
            BlockState ground = chunk.getBlockState(pos.set(x, c.height(), z));
            if (!isSoil(ground)) break;
            if (!chunk.getBlockState(pos.set(x, c.height() + 1, z)).isAir()) break;
            // The tapered models are horizontal; a whole-block step disconnects their end faces.
            if (c.height() != baseY) {
                gradeCut = true;
                break;
            }
            actualLen++;
        }
        if (actualLen < 4) return false;
        if (terrain.settings().waterWindTracesEnabled() && blocksNarrowPass(terrain, startX, startZ, dir, actualLen)) {
            return false;
        }

        String species = speciesIdForBiome(biome);
        BlockState standardLog = logForBiome(biome);
        BlockState leaves = leavesForBiome(biome);
        Direction.Axis axis = dir.getAxis();
        Direction.Axis perpAxis = axis == Direction.Axis.X ? Direction.Axis.Z : Direction.Axis.X;
        int endTier = Math.max(-1, startTier - Math.min(3, Math.max(1, actualLen / 2)));

        for (int i = 0; i < actualLen; i++) {
            int x = startX + dir.getStepX() * i;
            int z = startZ + dir.getStepZ() * i;
            int y = terrain.sample(x, z).height();
            double progress = (double) i / Math.max(1, actualLen - 1);
            int tier = (int) Math.round(startTier + (endTier - startTier) * progress);
            BlockState seg = SizedWoodParts.naturalLogByTier(species, tier, axis, standardLog);
            chunk.setBlockState(pos.set(x, y + 1, z), seg);

            long b = mix(bits + 10L + i * 7L);
            // Top decor respects thickness: moss ONLY on 1.0x segments; 0.75x gets at most 1 single mushroom; 1.25x+ no moss.
            if (chunk.getBlockState(pos.set(x, y + 2, z)).isAir()) {
                double r = unit(b);
                if (tier == 1) {
                    if (r < 0.36) {
                        chunk.setBlockState(pos.set(x, y + 2, z), Blocks.MOSS_CARPET.defaultBlockState());
                    } else if (r < 0.56) {
                        GroundClutterBlock mush = (b & 1L) == 0L ? ClutterBlocks.BROWN_MUSHROOM_CLUSTER : ClutterBlocks.RED_MUSHROOM_CLUSTER;
                        chunk.setBlockState(pos.set(x, y + 2, z), mush.withCount(1 + (int) (unit(mix(b + 5L)) * 2.5), false));
                    }
                } else if (tier == 0 && r < 0.20) {
                    chunk.setBlockState(pos.set(x, y + 2, z),
                        ((b & 1L) == 0L ? Blocks.BROWN_MUSHROOM : Blocks.RED_MUSHROOM).defaultBlockState());
                } else if (tier >= 2 && r < 0.22) {
                    chunk.setBlockState(pos.set(x, y + 2, z),
                        ((b & 1L) == 0L ? Blocks.BROWN_MUSHROOM : Blocks.RED_MUSHROOM).defaultBlockState());
                }
            }

            // Side branches (0.5x thin logs), twigs, pebbles, and scattered crown leaves alongside the fallen trunk
            for (int side : new int[]{-1, 1}) {
                int sx = x + (axis == Direction.Axis.X ? 0 : side);
                int sz = z + (axis == Direction.Axis.X ? side : 0);
                if (sx < x0 || sx > x0 + 15 || sz < z0 || sz > z0 + 15) continue;
                int sy = terrain.sample(sx, sz).height();
                if (Math.abs(sy - y) > 1) continue;
                if (!isNaturalSupport(chunk.getBlockState(pos.set(sx, sy, sz)))) continue;
                if (!chunk.getBlockState(pos.set(sx, sy + 1, sz)).isAir()) continue;

                double sr = unit(mix(b + side * 19L));
                boolean upperHalf = i >= actualLen / 2;
                if (upperHalf && sr < 0.26) {
                    // Broken side branch stub (0.5x thin log perpendicular to trunk)
                    BlockState stub = SizedWoodParts.naturalLogByTier(species, -1, perpAxis, standardLog);
                    chunk.setBlockState(pos.set(sx, sy + 1, sz), stub);
                    if (unit(mix(b + side * 71L)) < 0.55 && chunk.getBlockState(pos.set(sx, sy + 2, sz)).isAir()) {
                        chunk.setBlockState(pos.set(sx, sy + 2, sz), leaves);
                    }
                } else if (upperHalf && sr < 0.52) {
                    // Fallen crown leaves resting beside the upper trunk
                    chunk.setBlockState(pos.set(sx, sy + 1, sz), leaves);
                } else if (sr < 0.72) {
                    GroundClutterBlock clutter = sr < 0.62 ? ClutterBlocks.FALLEN_TWIGS : ClutterBlocks.MOSSY_PEBBLES;
                    int cnt = 1 + (int) (unit(mix(b + 33L)) * (clutter.maxCount() - 1));
                    chunk.setBlockState(pos.set(sx, sy + 1, sz), clutter.withCount(cnt, false));
                }
            }
        }

        // Keep the normal tuft, but do not decorate the rejected axial continuation.
        int tipX = startX + dir.getStepX() * actualLen;
        int tipZ = startZ + dir.getStepZ() * actualLen;
        if (!gradeCut && tipX >= x0 && tipX <= x0 + 15 && tipZ >= z0 && tipZ <= z0 + 15) {
            int tipY = terrain.sample(tipX, tipZ).height();
            if (Math.abs(tipY - baseY) <= 1 && isNaturalSupport(chunk.getBlockState(pos.set(tipX, tipY, tipZ)))
                && chunk.getBlockState(pos.set(tipX, tipY + 1, tipZ)).isAir()) {
                chunk.setBlockState(pos.set(tipX, tipY + 1, tipZ), leaves);
            }
        }
        return true;
    }

    private static int pickTrunkSizeTier(long seedBits) {
        double r = unit(mix(seedBits));
        if (r < 0.22) return 0; // 0.75x
        if (r < 0.56) return 1; // 1.0x
        if (r < 0.82) return 2; // 1.25x
        return 3;               // 1.5x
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
        return block.defaultBlockState().setValue(LeavesBlock.PERSISTENT, true);
    }

    private static void placeBoulder(ChunkAccess chunk, TerrainEngine terrain, int cx, int cz,
                                     int x0, int z0, BiomeKind biome, long bits, BlockPos.MutableBlockPos pos,
                                     long seed, List<BoundingBox> structureBoxes) {
        int baseY = terrain.sample(cx, cz).height();
        if (!isNaturalSupport(chunk.getBlockState(pos.set(cx, baseY, cz)))) return;
        boolean mossy = isConifer(biome) || isBroadleafForest(biome) || isSwamp(biome);
        boolean arid = isArid(biome);
        BlockState primary = arid ? Blocks.SANDSTONE.defaultBlockState()
            : mossy ? Blocks.MOSSY_COBBLESTONE.defaultBlockState() : Blocks.ANDESITE.defaultBlockState();
        if (!arid && !mossy && terrain.settings().option(WorldOption.LOCAL_BOULDERS) == 1) {
            primary = LocalBoulders.primary(chunk, terrain, seed, cx, cz, structureBoxes, primary);
        }
        BlockState secondary = arid ? Blocks.SMOOTH_SANDSTONE.defaultBlockState()
            : mossy ? Blocks.COBBLESTONE.defaultBlockState() : Blocks.COBBLESTONE.defaultBlockState();
        GroundClutterBlock pebbles = arid ? ClutterBlocks.SANDSTONE_PEBBLES
            : mossy ? ClutterBlocks.MOSSY_PEBBLES : ClutterBlocks.STONE_PEBBLES;

        int placed = 0;
        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                int x = cx + dx;
                int z = cz + dz;
                if (x < x0 + 1 || x > x0 + 14 || z < z0 + 1 || z > z0 + 14) continue;
                int d2 = dx * dx + dz * dz;
                long b = mix(bits + dx * 17L + dz * 31L);
                if (d2 == 2 && unit(b) > 0.35) continue;
                if (d2 == 1 && unit(b) > 0.72) continue;
                int colY = terrain.sample(x, z).height();
                if (Math.abs(colY - baseY) > 1) continue;
                if (!isNaturalSupport(chunk.getBlockState(pos.set(x, colY, z)))) continue;
                if (!chunk.getBlockState(pos.set(x, colY + 1, z)).isAir()) continue;
                BlockState rock = unit(mix(b + 3)) < 0.62 ? primary : secondary;
                chunk.setBlockState(pos.set(x, colY + 1, z), rock);
                placed++;
                int topY = colY + 1;
                if (d2 == 0 && unit(mix(b + 5)) < 0.58 && chunk.getBlockState(pos.set(x, colY + 2, z)).isAir()) {
                    chunk.setBlockState(pos.set(x, colY + 2, z), rock);
                    topY = colY + 2;
                }
                if (mossy && unit(mix(b + 7)) < 0.65 && chunk.getBlockState(pos.set(x, topY + 1, z)).isAir()) {
                    chunk.setBlockState(pos.set(x, topY + 1, z), Blocks.MOSS_CARPET.defaultBlockState());
                }
            }
        }
        if (placed == 0) return;
        // Scatter matching pebbles around the boulder base
        for (int dz = -2; dz <= 2; dz++) {
            for (int dx = -2; dx <= 2; dx++) {
                if (Math.abs(dx) <= 1 && Math.abs(dz) <= 1) continue;
                int x = cx + dx;
                int z = cz + dz;
                if (x < x0 || x > x0 + 15 || z < z0 || z > z0 + 15) continue;
                long b = mix(bits + 91L + dx * 13L + dz * 29L);
                if (unit(b) > 0.38) continue;
                int colY = terrain.sample(x, z).height();
                if (Math.abs(colY - baseY) > 2) continue;
                if (isNaturalSupport(chunk.getBlockState(pos.set(x, colY, z)))
                    && chunk.getBlockState(pos.set(x, colY + 1, z)).isAir()) {
                    int cnt = 2 + (int) (unit(mix(b + 2)) * 5.2);
                    chunk.setBlockState(pos.set(x, colY + 1, z), pebbles.withCount(cnt, false));
                }
            }
        }
    }

    private static BlockState forestLitter(BiomeKind biome, long h) {
        Direction facing = HORIZONTAL[(int) Math.floorMod(h >>> 12, 4)];
        int amount = 1 + (int) Math.floorMod(h >>> 16, 4);
        if (biome == BiomeKind.CHERRY_GROVE) {
            BlockState state = Blocks.PINK_PETALS.defaultBlockState();
            if (state.hasProperty(BlockStateProperties.HORIZONTAL_FACING)) {
                state = state.setValue(BlockStateProperties.HORIZONTAL_FACING, facing);
            }
            if (state.hasProperty(BlockStateProperties.FLOWER_AMOUNT)) {
                state = state.setValue(BlockStateProperties.FLOWER_AMOUNT, amount);
            }
            return state;
        }
        BlockState state = Blocks.LEAF_LITTER.defaultBlockState();
        if (state.hasProperty(BlockStateProperties.HORIZONTAL_FACING)) {
            state = state.setValue(BlockStateProperties.HORIZONTAL_FACING, facing);
        }
        if (state.hasProperty(BlockStateProperties.SEGMENT_AMOUNT)) {
            state = state.setValue(BlockStateProperties.SEGMENT_AMOUNT, amount);
        }
        return state;
    }

    private static BlockState gladeBloom(TerrainEngine.Column col, double drift, long h) {
        if (drift > 0.52 && (h & 3L) != 0L) {
            return wildflowers(h);
        }
        int palette = (int) Math.floorMod(h >>> 20, 6);
        if (col.temperature() < -0.25) {
            return switch (palette) {
                case 0, 1 -> Blocks.CORNFLOWER.defaultBlockState();
                case 2, 3 -> Blocks.OXEYE_DAISY.defaultBlockState();
                case 4 -> Blocks.AZURE_BLUET.defaultBlockState();
                default -> wildflowers(h);
            };
        }
        return switch (palette) {
            case 0 -> Blocks.DANDELION.defaultBlockState();
            case 1 -> Blocks.POPPY.defaultBlockState();
            case 2 -> Blocks.OXEYE_DAISY.defaultBlockState();
            case 3 -> Blocks.CORNFLOWER.defaultBlockState();
            case 4 -> Blocks.AZURE_BLUET.defaultBlockState();
            default -> Blocks.ALLIUM.defaultBlockState();
        };
    }

    private static BlockState wildflowers(long h) {
        Direction facing = HORIZONTAL[(int) Math.floorMod(h >>> 12, 4)];
        int amount = 1 + (int) Math.floorMod(h >>> 16, 4);
        BlockState state = Blocks.WILDFLOWERS.defaultBlockState();
        if (state.hasProperty(BlockStateProperties.HORIZONTAL_FACING)) {
            state = state.setValue(BlockStateProperties.HORIZONTAL_FACING, facing);
        }
        if (state.hasProperty(BlockStateProperties.FLOWER_AMOUNT)) {
            state = state.setValue(BlockStateProperties.FLOWER_AMOUNT, amount);
        }
        return state;
    }

    private static BlockState logForBiome(BiomeKind biome) {
        return switch (biome) {
            case BIRCH_FOREST, WHITE_CLIFFS -> Blocks.BIRCH_LOG.defaultBlockState();
            case TAIGA, OLD_GROWTH_PINE_TAIGA, SNOWY_TAIGA, GROVE, SHIELD, BRYCE_HOODOOS -> Blocks.SPRUCE_LOG.defaultBlockState();
            case DARK_FOREST -> Blocks.DARK_OAK_LOG.defaultBlockState();
            case JUNGLE, BAMBOO_JUNGLE, TSINGY_SPIRES, DESERT_OASIS -> Blocks.JUNGLE_LOG.defaultBlockState();
            case MANGROVE_SWAMP -> Blocks.MANGROVE_LOG.defaultBlockState();
            case CHERRY_GROVE -> Blocks.CHERRY_LOG.defaultBlockState();
            case SAVANNA -> Blocks.ACACIA_LOG.defaultBlockState();
            default -> Blocks.OAK_LOG.defaultBlockState();
        };
    }

    private static boolean hasOpenCactusSpace(ChunkAccess chunk, int bx, int y, int bz, int x0, int z0, BlockPos.MutableBlockPos pos) {
        for (Direction d : HORIZONTAL) {
            int nx = bx + d.getStepX(), nz = bz + d.getStepZ();
            if (nx < x0 || nx > x0 + 15 || nz < z0 || nz > z0 + 15) return false;
            if (!chunk.getBlockState(pos.set(nx, y, nz)).isAir()) return false;
        }
        return chunk.getBlockState(pos.set(bx, y + 1, bz)).isAir()
            && chunk.getBlockState(pos.set(bx, y + 2, bz)).isAir()
            && chunk.getBlockState(pos.set(bx, y + 3, bz)).isAir();
    }

    private static void placeBeachDriftwood(ChunkAccess chunk, TerrainEngine terrain, int cx, int cz,
                                            int x0, int z0, long bits, BlockPos.MutableBlockPos pos) {
        boolean alongX = (mix(bits + 51) & 1L) == 0L;
        int len = 4 + (int) Math.floorMod(mix(bits + 52), 4); // 4..7 blocks washed-up bleached tree trunk
        int baseY = terrain.sample(cx, cz).height();
        BlockState wood = switch ((int) Math.floorMod(bits >>> 2, 3)) {
            case 0 -> Blocks.STRIPPED_BIRCH_LOG.defaultBlockState();
            case 1 -> Blocks.STRIPPED_OAK_LOG.defaultBlockState();
            default -> Blocks.STRIPPED_SPRUCE_LOG.defaultBlockState();
        };
        wood = wood.setValue(RotatedPillarBlock.AXIS, alongX ? Direction.Axis.X : Direction.Axis.Z);
        BlockState branchWood = wood.setValue(RotatedPillarBlock.AXIS, alongX ? Direction.Axis.Z : Direction.Axis.X);

        for (int i = 0; i < len; i++) {
            int x = cx + (alongX ? i : 0), z = cz + (alongX ? 0 : i);
            if (x < x0 + 2 || x > x0 + 13 || z < z0 + 2 || z > z0 + 13) return;
            BlockState g = chunk.getBlockState(pos.set(x, baseY, z));
            if (!g.is(Blocks.SAND) && !g.is(Blocks.GRAVEL) && !g.is(Blocks.COARSE_DIRT)) return;
            if (!chunk.getBlockState(pos.set(x, baseY + 1, z)).isAir()) return;
        }
        int branchIdx = len >= 5 ? 1 + (int) Math.floorMod(mix(bits + 55), len - 2) : -1;
        int branchSide = (bits & 8L) == 0L ? 1 : -1;

        for (int i = 0; i < len; i++) {
            int x = cx + (alongX ? i : 0), z = cz + (alongX ? 0 : i);
            long b = mix(bits + 101L + i * 17L);
            if (len >= 6 && i == 2 && (bits & 4L) != 0L) {
                chunk.setBlockState(pos.set(x, baseY + 1, z), ClutterBlocks.DRIFTWOOD_ROOTS.withCount(2 + (int) (b & 1L), false));
            } else {
                chunk.setBlockState(pos.set(x, baseY + 1, z), wood);
                // Place starfish, seashells, or coral rubble resting right on top of the washed-up log!
                if (chunk.getBlockState(pos.set(x, baseY + 2, z)).isAir()) {
                    double topRoll = unit(b);
                    if (topRoll < 0.28) {
                        chunk.setBlockState(pos, ClutterBlocks.STARFISH.withCount(1 + (int) (b & 1L), false));
                    } else if (topRoll < 0.44) {
                        chunk.setBlockState(pos, ClutterBlocks.SEASHELLS.withCount(1 + (int) (b & 1L), false));
                    } else if (topRoll < 0.54) {
                        chunk.setBlockState(pos, ClutterBlocks.CORAL_RUBBLE.withCount(1 + (int) (b & 1L), false));
                    }
                }
            }
            // Optional broken stubby side branch on longer dead beach trunks
            if (i == branchIdx) {
                int bx = x + (alongX ? 0 : branchSide);
                int bz = z + (alongX ? branchSide : 0);
                if (bx >= x0 + 1 && bx <= x0 + 14 && bz >= z0 + 1 && bz <= z0 + 14
                    && chunk.getBlockState(pos.set(bx, baseY, bz)).is(Blocks.SAND)
                    && chunk.getBlockState(pos.set(bx, baseY + 1, bz)).isAir()) {
                    chunk.setBlockState(pos, branchWood);
                    if (chunk.getBlockState(pos.set(bx, baseY + 2, bz)).isAir() && (b & 1L) == 0L) {
                        chunk.setBlockState(pos, ClutterBlocks.STARFISH.withCount(1, false));
                    }
                }
            }
            // Scatter starfish, seashells, driftwood roots & sand drifts hugging the sides of the fallen trunk
            for (int side : new int[]{-1, 1}) {
                int sx = x + (alongX ? 0 : side);
                int sz = z + (alongX ? side : 0);
                if (sx < x0 + 1 || sx > x0 + 14 || sz < z0 + 1 || sz > z0 + 14) continue;
                if (!chunk.getBlockState(pos.set(sx, baseY + 1, sz)).isAir()) continue;
                BlockState sg = chunk.getBlockState(pos.set(sx, baseY, sz));
                if (!sg.is(Blocks.SAND) && !sg.is(Blocks.COARSE_DIRT) && !sg.is(Blocks.GRAVEL)) continue;
                double sideRoll = unit(mix(b + side * 31L));
                if (sideRoll < 0.16) {
                    chunk.setBlockState(pos.set(sx, baseY + 1, sz), ClutterBlocks.STARFISH.withCount(1 + (int) (b & 2L), false));
                } else if (sideRoll < 0.30) {
                    chunk.setBlockState(pos.set(sx, baseY + 1, sz), ClutterBlocks.SEASHELLS.withCount(1 + (int) (b & 3L), false));
                } else if (sideRoll < 0.40) {
                    chunk.setBlockState(pos.set(sx, baseY + 1, sz), ClutterBlocks.DRIFTWOOD_ROOTS.withCount(1 + (int) (b & 1L), false));
                } else if (sideRoll < 0.56) {
                    chunk.setBlockState(pos.set(sx, baseY + 1, sz),
                        ClutterBlocks.SAND_DRIFT.withState(1, false, false, false, false));
                }
            }
        }
    }

    private static void placeCoastalRockPool(ChunkAccess chunk, int cx, int baseY, int cz,
                                             int x0, int z0, long bits, BlockPos.MutableBlockPos pos) {
        if (cx < x0 + 2 || cx > x0 + 13 || cz < z0 + 2 || cz > z0 + 13) return;
        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                int x = cx + dx, z = cz + dz;
                if (Math.abs(dx) == 1 && Math.abs(dz) == 1 && ((bits >> (dx + dz + 2)) & 1L) == 0L) {
                    chunk.setBlockState(pos.set(x, baseY, z), Blocks.COBBLESTONE.defaultBlockState());
                    continue;
                }
                chunk.setBlockState(pos.set(x, baseY - 1, z), Blocks.GRAVEL.defaultBlockState());
                chunk.setBlockState(pos.set(x, baseY, z), Blocks.WATER.defaultBlockState());
                if (dx == 0 && dz == 0) {
                    chunk.setBlockState(pos.set(x, baseY, z), ClutterBlocks.STARFISH.withCount(2, true));
                } else if (((bits + dx * 3L + dz * 7L) & 3L) == 0L) {
                    chunk.setBlockState(pos.set(x, baseY, z), ClutterBlocks.SEASHELLS.withCount(2, true));
                }
            }
        }
    }

    /** WWOO-inspired thick-trunked Savanna Baobab with flat spreading umbrella crown. */
    private static void placeSavannaBaobab(ChunkAccess chunk, TerrainEngine terrain, int cx, int baseY, int cz,
                                           int x0, int z0, long bits, BlockPos.MutableBlockPos pos) {
        if (cx < x0 + 4 || cx > x0 + 11 || cz < z0 + 4 || cz > z0 + 11) return;
        if (baseY + 16 >= chunk.getMaxY()) return;
        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                BlockState g = chunk.getBlockState(pos.set(cx + dx, baseY, cz + dz));
                if (!g.is(Blocks.GRASS_BLOCK) && !g.is(Blocks.COARSE_DIRT) && !g.is(Blocks.DIRT)) return;
                if (!chunk.getBlockState(pos.set(cx + dx, baseY + 1, cz + dz)).isAir()) return;
            }
        }
        int trunkH = 7 + (int) Math.floorMod(mix(bits + 61), 4);
        BlockState bark = Blocks.ACACIA_WOOD.defaultBlockState();
        BlockState leaf = Blocks.ACACIA_LEAVES.defaultBlockState().setValue(BlockStateProperties.PERSISTENT, true);
        // Thick 3x3 tapered trunk (rounded corners above base)
        for (int y = 0; y <= trunkH; y++) {
            for (int dz = -1; dz <= 1; dz++) {
                for (int dx = -1; dx <= 1; dx++) {
                    boolean corner = Math.abs(dx) == 1 && Math.abs(dz) == 1;
                    if (corner && y >= 2 && y < trunkH - 1) continue;
                    if (corner && y == trunkH) continue;
                    chunk.setBlockState(pos.set(cx + dx, baseY + y, cz + dz), bark);
                }
            }
        }
        // Spreading upper stubby limbs & flat umbrella canopy inside chunk bounds
        int[][] dirs = {{2, 0}, {-2, 0}, {0, 2}, {0, -2}, {2, 2}, {-2, -2}};
        for (int i = 0; i < dirs.length; i++) {
            int bx = cx + dirs[i][0], bz = cz + dirs[i][1];
            int by = baseY + trunkH + 1 + (i & 1);
            chunk.setBlockState(pos.set(cx + Integer.signum(dirs[i][0]), baseY + trunkH, cz + Integer.signum(dirs[i][1])), bark);
            chunk.setBlockState(pos.set(bx, by, bz), bark);
            for (int ldz = -2; ldz <= 2; ldz++) {
                for (int ldx = -2; ldx <= 2; ldx++) {
                    if (Math.abs(ldx) == 2 && Math.abs(ldz) == 2) continue;
                    int lx = bx + ldx, lz = bz + ldz;
                    if (lx < x0 || lx > x0 + 15 || lz < z0 || lz > z0 + 15) continue;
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

    /** Dark Forest weathered leafless dead snag with 3D mushrooms & moss at its root. */
    private static void placeDeadSnag(ChunkAccess chunk, int cx, int baseY, int cz,
                                      int x0, int z0, long bits, BlockPos.MutableBlockPos pos) {
        if (cx < x0 + 2 || cx > x0 + 13 || cz < z0 + 2 || cz > z0 + 13 || baseY + 10 >= chunk.getMaxY()) return;
        if (!isSoil(chunk.getBlockState(pos.set(cx, baseY, cz)))) return;
        for (int y = 1; y <= 6; y++) {
            if (!chunk.getBlockState(pos.set(cx, baseY + y, cz)).isAir()) return;
        }
        int h = 5 + (int) Math.floorMod(mix(bits + 71), 4);
        BlockState log = Blocks.DARK_OAK_LOG.defaultBlockState();
        for (int y = 1; y <= h; y++) {
            chunk.setBlockState(pos.set(cx, baseY + y, cz), log);
        }
        // Crooked broken limb
        Direction d = HORIZONTAL[(int) Math.floorMod(mix(bits + 72), 4)];
        chunk.setBlockState(pos.set(cx + d.getStepX(), baseY + h - 2, cz + d.getStepZ()),
            log.setValue(RotatedPillarBlock.AXIS, d.getAxis()));
        // 3D mushroom cluster at root
        Direction mDir = d.getClockWise();
        int mx = cx + mDir.getStepX(), mz = cz + mDir.getStepZ();
        if (isSoil(chunk.getBlockState(pos.set(mx, baseY, mz))) && chunk.getBlockState(pos.set(mx, baseY + 1, mz)).isAir()) {
            chunk.setBlockState(pos, ClutterBlocks.BROWN_MUSHROOM_CLUSTER.withCount(3, false));
        }
    }

    /** Pure V06 biome predicate for flooded-forest lakeshore snag clusters. */
    public static boolean isLakeshoreSnagBiome(BiomeKind biome) {
        return isBroadleafForest(biome) || isConifer(biome) || isSwamp(biome)
            || biome == BiomeKind.PLAINS || biome == BiomeKind.MEADOW;
    }

    /**
     * Pure V06 column predicate: gentle dry shoreline right beside a calm lake, in a forested/temperate/swamp
     * biome, strictly outside flowing rivers and outside any boat-landing open sector.
     */
    public static boolean isLakeshoreSnagColumn(long seed, int x, int z, TerrainEngine.Column col) {
        if (col.river() || col.lake() || col.waterLevel() > col.height()) return false;
        if (col.slope() > 0.22) return false;
        if (col.lakeShoreline() <= 0.12 && col.lakeInfluence() <= 0.35) return false;
        if (!isLakeshoreSnagBiome(col.biome())) return false;
        return !LakePlantDecorator.isBoatLandingGap(seed, x, z);
    }

    /**
     * Macro-cell chunk selector for V06 snag clusters: picks at most one chunk per 3x3 chunk cell
     * (~1 cluster per shallow lake arc, never a continuous picket fence).
     */
    public static boolean isLakeshoreSnagClusterChunk(long seed, int chunkX, int chunkZ) {
        int gx = Math.floorDiv(chunkX, SNAG_CLUSTER_CELL_CHUNKS);
        int gz = Math.floorDiv(chunkZ, SNAG_CLUSTER_CELL_CHUNKS);
        long cellBits = hash(seed ^ 0x4e7a9c13b5d20861L, gx, gz);
        int pickX = (int) Math.floorMod(mix(cellBits + 1L), SNAG_CLUSTER_CELL_CHUNKS);
        int pickZ = (int) Math.floorMod(mix(cellBits + 2L), SNAG_CLUSTER_CELL_CHUNKS);
        return Math.floorMod(chunkX, SNAG_CLUSTER_CELL_CHUNKS) == pickX
            && Math.floorMod(chunkZ, SNAG_CLUSTER_CELL_CHUNKS) == pickZ;
    }

    /** Confirms shallow calm lake water (depth 1..3, {@code lake && !river}) lies directly adjacent to this shore. */
    public static boolean hasNearbyCalmShallowLake(TerrainEngine terrain, int x, int z) {
        for (int dist : new int[] { 3, 6, 9 }) {
            for (Direction d : HORIZONTAL) {
                TerrainEngine.Column probe = terrain.sample(x + d.getStepX() * dist, z + d.getStepZ() * dist);
                if (probe.lake() && !probe.river()) {
                    int depth = probe.waterLevel() - probe.height();
                    if (depth >= 1 && depth <= 3) return true;
                }
            }
        }
        return false;
    }

    /** Full pure terrain eligibility predicate for a V06 lakeshore dead-snag column. */
    public static boolean isLakeshoreSnagEligible(TerrainEngine terrain, long seed, int x, int z) {
        if (!terrain.settings().waterWindTracesEnabled()) return false;
        TerrainEngine.Column col = terrain.sample(x, z);
        if (!isLakeshoreSnagColumn(seed, x, z, col)) return false;
        if (col.biome() == BiomeKind.TSINGY_SPIRES && terrain.tsingyLiftAt(x, z, col) >= 1.2) return false;
        return hasNearbyCalmShallowLake(terrain, x, z);
    }

    /**
     * Deterministically finds a dry, gentle, calm-lake shoreline anchor inside an eligible V06 snag-cluster chunk,
     * outside structures and outside boat-landing gaps. Returns {@code null} when disabled or ineligible.
     */
    public static int[] findLakeshoreSnagAnchor(TerrainEngine terrain, long seed, int x0, int z0,
                                                List<BoundingBox> structureBoxes) {
        if (!terrain.settings().waterWindTracesEnabled()) return null;
        if (!isLakeshoreSnagClusterChunk(seed, x0 >> 4, z0 >> 4)) return null;
        int minY = terrain.bounds().minY() + 4;
        int maxY = terrain.bounds().maxY() - 10;
        long bits = hash(seed ^ 0x62a9d41e7f31b053L, x0 >> 4, z0 >> 4);
        int start = (int) Math.floorMod(bits, LAKESHORE_SNAG_CANDIDATES.length);
        for (int i = 0; i < LAKESHORE_SNAG_CANDIDATES.length; i++) {
            int[] off = LAKESHORE_SNAG_CANDIDATES[(start + i) % LAKESHORE_SNAG_CANDIDATES.length];
            int cx = x0 + off[0];
            int cz = z0 + off[1];
            TerrainEngine.Column col = terrain.sample(cx, cz);
            int h = col.height();
            if (h < minY || h >= maxY) continue;
            if (inStructure(structureBoxes, cx, h + 1, cz)) continue;
            if (isLakeshoreSnagEligible(terrain, seed, cx, cz)) {
                return new int[] { cx, cz };
            }
        }
        return null;
    }

    /**
     * Places a coherent V06 cluster of 2..4 weathered dead snags (heights 3..7) on solid dry lakeshore ground,
     * strictly outside boat-landing gaps and structures, never carving air pockets underwater.
     */
    private static boolean placeLakeshoreSnagCluster(ChunkAccess chunk, TerrainEngine terrain, long seed,
                                                     int x0, int z0, List<BoundingBox> structureBoxes,
                                                     BlockPos.MutableBlockPos pos) {
        int[] anchor = findLakeshoreSnagAnchor(terrain, seed, x0, z0, structureBoxes);
        if (anchor == null) return false;
        int ax = anchor[0];
        int az = anchor[1];
        TerrainEngine.Column anchorCol = terrain.sample(ax, az);
        long clusterBits = hash(seed ^ 0x73c18b4a2e9d5f11L, ax, az);
        int targetCount = 2 + (int) Math.floorMod(mix(clusterBits + 11L), 3); // 2..4 snags
        int[] placedX = new int[targetCount];
        int[] placedZ = new int[targetCount];
        int placed = 0;

        int offsetRotate = (int) Math.floorMod(mix(clusterBits + 13L), SNAG_CLUSTER_OFFSETS.length - 1);
        for (int idx = 0; idx < SNAG_CLUSTER_OFFSETS.length && placed < targetCount; idx++) {
            int[] off = idx == 0
                ? SNAG_CLUSTER_OFFSETS[0]
                : SNAG_CLUSTER_OFFSETS[1 + ((offsetRotate + idx - 1) % (SNAG_CLUSTER_OFFSETS.length - 1))];
            int sx = ax + off[0];
            int sz = az + off[1];
            if (sx < x0 + 2 || sx > x0 + 13 || sz < z0 + 2 || sz > z0 + 13) continue;

            boolean tooClose = false;
            for (int j = 0; j < placed; j++) {
                if (Math.max(Math.abs(sx - placedX[j]), Math.abs(sz - placedZ[j])) < 2) {
                    tooClose = true;
                    break;
                }
            }
            if (tooClose) continue;

            TerrainEngine.Column sc = terrain.sample(sx, sz);
            int sy = sc.height();
            if (sc.river() || sc.lake() || sc.waterLevel() > sy || sc.slope() > 0.24) continue;
            if (sy < chunk.getMinY() + 4 || sy + 9 >= chunk.getMaxY()) continue;
            if (inStructure(structureBoxes, sx, sy + 1, sz)) continue;
            if (LakePlantDecorator.isBoatLandingGap(seed, sx, sz)) continue;

            BlockState ground = chunk.getBlockState(pos.set(sx, sy, sz));
            if (!isSoil(ground) && !ground.is(Blocks.SAND) && !ground.is(Blocks.CLAY) && !ground.is(Blocks.GRAVEL)) {
                continue;
            }

            long sb = mix(clusterBits ^ (idx * 0x9e3779b97f4a7c15L));
            int snagH = placed == 0
                ? 5 + (int) Math.floorMod(mix(sb + 1L), 3) // 5..7 primary weathered snag
                : 3 + (int) Math.floorMod(mix(sb + 1L), 4); // 3..6 companion snags
            boolean clear = true;
            for (int y = 1; y <= snagH + 1; y++) {
                if (!chunk.getBlockState(pos.set(sx, sy + y, sz)).isAir()) {
                    clear = false;
                    break;
                }
            }
            if (!clear) continue;

            BlockState log = weatheredLakeshoreSnagLog(anchorCol.biome(), sb);
            for (int y = 1; y <= snagH; y++) {
                chunk.setBlockState(pos.set(sx, sy + y, sz), log);
            }
            if (snagH >= 5) {
                Direction d = HORIZONTAL[(int) Math.floorMod(mix(sb + 2L), 4)];
                int lx = sx + d.getStepX();
                int lz = sz + d.getStepZ();
                int ly = sy + snagH - 2;
                if (lx >= x0 + 1 && lx <= x0 + 14 && lz >= z0 + 1 && lz <= z0 + 14
                    && !inStructure(structureBoxes, lx, ly, lz)
                    && chunk.getBlockState(pos.set(lx, ly, lz)).isAir()) {
                    chunk.setBlockState(pos, log.setValue(RotatedPillarBlock.AXIS, d.getAxis()));
                }
            }
            if (placed == 0) {
                Direction mDir = HORIZONTAL[(int) Math.floorMod(mix(sb + 3L), 4)];
                int mx = sx + mDir.getStepX();
                int mz = sz + mDir.getStepZ();
                if (mx >= x0 + 1 && mx <= x0 + 14 && mz >= z0 + 1 && mz <= z0 + 14
                    && !inStructure(structureBoxes, mx, sy + 1, mz)
                    && isSoil(chunk.getBlockState(pos.set(mx, sy, mz)))
                    && chunk.getBlockState(pos.set(mx, sy + 1, mz)).isAir()) {
                    chunk.setBlockState(pos, (sb & 1L) == 0L
                        ? ClutterBlocks.DRIFTWOOD_ROOTS.withCount(2, false)
                        : ClutterBlocks.BROWN_MUSHROOM_CLUSTER.withCount(2, false));
                }
            }
            placedX[placed] = sx;
            placedZ[placed] = sz;
            placed++;
        }
        return placed > 0;
    }

    private static BlockState weatheredLakeshoreSnagLog(BiomeKind biome, long sb) {
        int roll = (int) Math.floorMod(mix(sb + 5L), 3);
        if (biome == BiomeKind.DARK_FOREST || isSwamp(biome)) {
            return switch (roll) {
                case 0 -> Blocks.DARK_OAK_LOG.defaultBlockState();
                case 1 -> Blocks.STRIPPED_OAK_LOG.defaultBlockState();
                default -> Blocks.OAK_LOG.defaultBlockState();
            };
        }
        if (biome == BiomeKind.BIRCH_FOREST || biome == BiomeKind.PLAINS || biome == BiomeKind.MEADOW) {
            return switch (roll) {
                case 0 -> Blocks.STRIPPED_BIRCH_LOG.defaultBlockState();
                case 1 -> Blocks.STRIPPED_OAK_LOG.defaultBlockState();
                default -> Blocks.OAK_LOG.defaultBlockState();
            };
        }
        return switch (roll) {
            case 0 -> Blocks.STRIPPED_BIRCH_LOG.defaultBlockState();
            case 1 -> Blocks.OAK_LOG.defaultBlockState();
            default -> Blocks.DARK_OAK_LOG.defaultBlockState();
        };
    }

    /** Swamp raised mud & moss hummock with firefly bush and 3D mushrooms. */
    private static void placeSwampHummock(ChunkAccess chunk, int cx, int baseY, int cz,
                                          int x0, int z0, long bits, BlockPos.MutableBlockPos pos) {
        if (cx < x0 + 2 || cx > x0 + 13 || cz < z0 + 2 || cz > z0 + 13) return;
        BlockState g = chunk.getBlockState(pos.set(cx, baseY, cz));
        if (!g.is(Blocks.GRASS_BLOCK) && !g.is(Blocks.MUD)) return;
        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                if (Math.abs(dx) == 1 && Math.abs(dz) == 1) continue;
                int x = cx + dx, z = cz + dz;
                chunk.setBlockState(pos.set(x, baseY, z),
                    ((dx + dz) & 1) == 0 ? Blocks.MUD.defaultBlockState() : Blocks.MOSS_BLOCK.defaultBlockState());
            }
        }
        if (chunk.getBlockState(pos.set(cx, baseY + 1, cz)).isAir()) {
            chunk.setBlockState(pos, Blocks.MOSS_BLOCK.defaultBlockState());
            if (chunk.getBlockState(pos.set(cx, baseY + 2, cz)).isAir()) {
                chunk.setBlockState(pos, (bits & 1L) == 0L
                    ? Blocks.FIREFLY_BUSH.defaultBlockState()
                    : ClutterBlocks.BROWN_MUSHROOM_CLUSTER.withCount(3, false));
            }
        }
    }

    private static boolean isUnderCanopyOrNearTrunk(ChunkAccess chunk, int lx, int y, int lz,
                                                    int x0, int z0, BlockPos.MutableBlockPos pos) {
        // Check directly above for leaves/logs (fast 4-probe vertical check)
        int maxY = chunk.getMaxY() - 1;
        for (int dy = 2; dy <= 11; dy += 3) {
            if (y + dy > maxY) break;
            BlockState up = chunk.getBlockState(pos.set(x0 + lx, y + dy, z0 + lz));
            if (up.is(BlockTags.LEAVES) || up.is(BlockTags.LOGS)) return true;
        }
        // Check adjacent cells within chunk for trunk base
        for (Direction dir : HORIZONTAL) {
            int nx = lx + dir.getStepX() * 2;
            int nz = lz + dir.getStepZ() * 2;
            if (nx < 0 || nx > 15 || nz < 0 || nz > 15) continue;
            BlockState side = chunk.getBlockState(pos.set(x0 + nx, y + 1, z0 + nz));
            if (side.is(BlockTags.LOGS)) return true;
        }
        return false;
    }

    private static boolean inStructure(List<BoundingBox> boxes, int x, int y, int z) {
        if (boxes.isEmpty()) return false;
        for (int i = 0; i < boxes.size(); i++) {
            BoundingBox b = boxes.get(i);
            if (x >= b.minX() - 2 && x <= b.maxX() + 2
                && z >= b.minZ() - 2 && z <= b.maxZ() + 2
                && y >= b.minY() - 2 && y <= b.maxY() + 4) {
                return true;
            }
        }
        return false;
    }

    private static boolean isNaturalSupport(BlockState state) {
        return isSoil(state) || isRockOrScree(state)
            || state.is(Blocks.SAND) || state.is(Blocks.RED_SAND) || state.is(Blocks.CLAY)
            || state.is(Blocks.SANDSTONE) || state.is(Blocks.RED_SANDSTONE) || state.is(Blocks.TERRACOTTA);
    }

    private static boolean isSoil(BlockState state) {
        return state.is(Blocks.GRASS_BLOCK) || state.is(Blocks.DIRT) || state.is(Blocks.COARSE_DIRT)
            || state.is(Blocks.ROOTED_DIRT) || state.is(Blocks.PODZOL) || state.is(Blocks.MUD)
            || state.is(Blocks.MOSS_BLOCK);
    }

    private static boolean isRockOrScree(BlockState state) {
        return state.is(Blocks.GRAVEL) || state.is(Blocks.STONE) || state.is(Blocks.ANDESITE)
            || state.is(Blocks.COBBLESTONE) || state.is(Blocks.MOSSY_COBBLESTONE) || state.is(Blocks.GRANITE)
            || state.is(Blocks.DIORITE) || state.is(Blocks.TUFF) || state.is(Blocks.DEEPSLATE)
            || state.is(Blocks.COBBLED_DEEPSLATE) || state.is(Blocks.CALCITE);
    }

    private static boolean isCoastal(BiomeKind biome) {
        return biome == BiomeKind.BEACH || biome == BiomeKind.STONY_SHORE
            || biome == BiomeKind.SEA_CLIFFS || biome == BiomeKind.WHITE_CLIFFS
            || biome == BiomeKind.OCEAN || biome == BiomeKind.DEEP_OCEAN || biome == BiomeKind.FROZEN_OCEAN;
    }

    private static boolean isSnowy(BiomeKind biome) {
        return biome == BiomeKind.SNOWY_PLAINS || biome == BiomeKind.SNOWY_TAIGA
            || biome == BiomeKind.FROZEN_PEAKS || biome == BiomeKind.GROVE;
    }

    private static boolean isSwamp(BiomeKind biome) {
        return biome == BiomeKind.SWAMP || biome == BiomeKind.MANGROVE_SWAMP;
    }

    private static boolean isArid(BiomeKind biome) {
        return biome == BiomeKind.DESERT || biome == BiomeKind.SAVANNA
            || biome == BiomeKind.BADLANDS || biome == BiomeKind.WOODED_BADLANDS
            || biome == BiomeKind.BRYCE_HOODOOS;
    }

    private static boolean isConifer(BiomeKind biome) {
        return biome == BiomeKind.TAIGA || biome == BiomeKind.OLD_GROWTH_PINE_TAIGA
            || biome == BiomeKind.SNOWY_TAIGA || biome == BiomeKind.GROVE
            || biome == BiomeKind.SHIELD || biome == BiomeKind.YOSEMITE_VALLEY;
    }

    private static boolean isBroadleafForest(BiomeKind biome) {
        return biome == BiomeKind.FOREST || biome == BiomeKind.BIRCH_FOREST
            || biome == BiomeKind.DARK_FOREST || biome == BiomeKind.FLOWER_FOREST
            || biome == BiomeKind.CHERRY_GROVE || biome == BiomeKind.JUNGLE
            || biome == BiomeKind.BAMBOO_JUNGLE || biome == BiomeKind.WHITE_CLIFFS
            || biome == BiomeKind.TSINGY_SPIRES;
    }

    private static boolean isForestOrTaiga(BiomeKind biome) {
        return isConifer(biome) || isBroadleafForest(biome) || isSwamp(biome);
    }

    private static double patch(long seed, int x, int z, double scale) {
        double fx = x / scale;
        double fz = z / scale;
        int xi = (int) Math.floor(fx);
        int zi = (int) Math.floor(fz);
        double dx = fx - xi;
        double dz = fz - zi;
        dx = dx * dx * (3.0 - 2.0 * dx);
        dz = dz * dz * (3.0 - 2.0 * dz);
        double a = unit(hash(seed, xi, zi));
        double b = unit(hash(seed, xi + 1, zi));
        double c = unit(hash(seed, xi, zi + 1));
        double d = unit(hash(seed, xi + 1, zi + 1));
        return (a + (b - a) * dx) + ((c + (d - c) * dx) - (a + (b - a) * dx)) * dz;
    }

    private static long hash(long seed, int x, int z) {
        return mix(seed ^ x * 0x9e3779b97f4a7c15L ^ z * 0xd1b54a32d192ed03L);
    }

    private static long mix(long bits) {
        bits = (bits ^ (bits >>> 30)) * 0xbf58476d1ce4e5b9L;
        bits = (bits ^ (bits >>> 27)) * 0x94d049bb133111ebL;
        return bits ^ (bits >>> 31);
    }

    private static double unit(long bits) {
        return (bits >>> 11) * 0x1.0p-53;
    }
}
