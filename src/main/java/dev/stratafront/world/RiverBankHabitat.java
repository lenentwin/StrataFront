package dev.stratafront.world;

import dev.stratafront.clutter.ClutterBlocks;
import dev.stratafront.terrain.BiomeKind;
import dev.stratafront.terrain.TerrainEngine;
import dev.stratafront.terrain.TerrainNoise;
import dev.stratafront.terrain.WorldOption;
import java.util.List;
import java.util.Optional;
import net.minecraft.core.BlockPos.MutableBlockPos;
import net.minecraft.core.Direction.Axis;
import net.minecraft.core.Holder.Reference;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.Heightmap.Types;
import net.minecraft.world.level.levelgen.structure.BoundingBox;

public final class RiverBankHabitat {
    private RiverBankHabitat() {
    }

    public static ColumnBlocks.SurfaceLayer adjust(TerrainEngine terrain, long seed, TerrainEngine.Column c, int x, int z, ColumnBlocks.SurfaceLayer existing) {
        if (terrain.settings().riverReworkEnabled() && existing.soilDepth() >= 1) {
            BlockState old = existing.surface();
            if (!old.is(Blocks.GRASS_BLOCK)
                && !old.is(Blocks.DIRT)
                && !old.is(Blocks.COARSE_DIRT)
                && !old.is(Blocks.PACKED_MUD)
                && !old.is(Blocks.SAND)
                && !old.is(Blocks.RED_SAND)
                && !old.is(Blocks.GRAVEL)
                && !old.is(Blocks.CLAY)
                && !old.is(Blocks.MUD)) {
                return existing;
            }

            RiverBankHabitat.Patch p = choose(seed, x, z, c);

            BlockState top = switch (p) {
                case SILT -> Blocks.PACKED_MUD.defaultBlockState();
                case ALLUVIUM -> Blocks.COARSE_DIRT.defaultBlockState();
                case CLAY -> Blocks.CLAY.defaultBlockState();
                case SAND_BAR -> supportedSediment(existing) ? (old.is(Blocks.RED_SAND) ? old : Blocks.SAND.defaultBlockState()) : null;
                case GRAVEL_BAR -> supportedSediment(existing) ? Blocks.GRAVEL.defaultBlockState() : null;
                case ROCK -> localRock(c, old);
                default -> null;
            };
            return top != null && !top.equals(old) ? new ColumnBlocks.SurfaceLayer(top, existing.subsoil(), existing.soilDepth()) : existing;
        } else {
            return existing;
        }
    }

    private static boolean supportedSediment(ColumnBlocks.SurfaceLayer layer) {
        if (layer.soilDepth() < 2) {
            return false;
        }

        BlockState sub = layer.subsoil();
        return sub.is(Blocks.DIRT)
            || sub.is(Blocks.COARSE_DIRT)
            || sub.is(Blocks.ROOTED_DIRT)
            || sub.is(Blocks.PACKED_MUD)
            || sub.is(Blocks.STONE)
            || sub.is(Blocks.ANDESITE)
            || sub.is(Blocks.SANDSTONE)
            || sub.is(Blocks.RED_SANDSTONE)
            || sub.is(Blocks.COBBLESTONE);
    }

    private static BlockState localRock(TerrainEngine.Column c, BlockState existing) {
        if (existing.is(Blocks.SAND)) {
            return Blocks.SANDSTONE.defaultBlockState();
        } else if (existing.is(Blocks.RED_SAND)) {
            return Blocks.RED_SANDSTONE.defaultBlockState();
        } else if (c.mineral() > 0.31 && c.fold() > 0.12) {
            return Blocks.TUFF.defaultBlockState();
        } else {
            return c.fold() > -0.035 ? Blocks.ANDESITE.defaultBlockState() : Blocks.COBBLESTONE.defaultBlockState();
        }
    }

    public static void place(ChunkAccess chunk, TerrainEngine terrain, long seed, List<BoundingBox> structureBoxes) {
        if (terrain.settings().riverReworkEnabled()) {
            double density = Math.clamp(terrain.settings().option(WorldOption.RIVER_RIPARIAN_DENSITY), 0.0, 2.0);
            if (!(density <= 0.0)) {
                Types type = chunk.hasPrimedHeightmap(Types.WORLD_SURFACE) ? Types.WORLD_SURFACE : Types.WORLD_SURFACE_WG;
                if (chunk.hasPrimedHeightmap(type)) {
                    int x0 = chunk.getPos().getMinBlockX();
                    int z0 = chunk.getPos().getMinBlockZ();
                    MutableBlockPos pos = new MutableBlockPos();

                    for (int dz = 0; dz < 16; dz++) {
                        for (int dx = 0; dx < 16; dx++) {
                            int x = x0 + dx;
                            int z = z0 + dz;
                            int y = chunk.getHeight(type, dx, dz);
                            if (y >= chunk.getMinY() && y + 1 < chunk.getMaxY()) {
                                BlockState ground = chunk.getBlockState(pos.set(x, y, z));
                                boolean soil = grassSoil(ground);
                                boolean mineral = ground.is(Blocks.SAND)
                                    || ground.is(Blocks.GRAVEL)
                                    || ground.is(Blocks.CLAY)
                                    || ground.is(Blocks.ANDESITE)
                                    || ground.is(Blocks.TUFF)
                                    || ground.is(Blocks.STONE)
                                    || ground.is(Blocks.COBBLESTONE);
                                if ((soil || mineral) && chunk.getBlockState(pos.set(x, y + 1, z)).isAir()) {
                                    TerrainEngine.Column column = terrain.sample(x, z);
                                    if (column.height() == y && !protectedBy(structureBoxes, x, y + 1, z) && column.waterLevel() < y) {
                                        RiverBankHabitat.Patch p = choose(seed, x, z, column, density);
                                        if (p == RiverBankHabitat.Patch.LOG) {
                                            if (soil && placeDriftwood(chunk, terrain, column, structureBoxes, seed, x, y, z, pos)) {
                                                continue;
                                            }

                                            p = RiverBankHabitat.Patch.ROOTS;
                                        }

                                        if (p == RiverBankHabitat.Patch.TALL) {
                                            if (soil
                                                && y + 2 < chunk.getMaxY()
                                                && !protectedBy(structureBoxes, x, y + 2, z)
                                                && chunk.getBlockState(pos.set(x, y + 2, z)).isAir()) {
                                                chunk.setBlockState(
                                                    pos.set(x, y + 1, z),
                                                    (BlockState)Blocks.TALL_GRASS
                                                        .defaultBlockState()
                                                        .setValue(BlockStateProperties.DOUBLE_BLOCK_HALF, DoubleBlockHalf.LOWER)
                                                );
                                                chunk.setBlockState(
                                                    pos.set(x, y + 2, z),
                                                    (BlockState)Blocks.TALL_GRASS
                                                        .defaultBlockState()
                                                        .setValue(BlockStateProperties.DOUBLE_BLOCK_HALF, DoubleBlockHalf.UPPER)
                                                );
                                            }
                                        } else {
                                            BlockState plant = switch (p) {
                                                case SHORT -> soil ? Blocks.SHORT_GRASS.defaultBlockState() : null;
                                                case FERN -> soil ? Blocks.FERN.defaultBlockState() : null;
                                                case DRY -> {
                                                    if (!soil && !ground.is(Blocks.SAND)) {
                                                        yield null;
                                                    }

                                                    yield Blocks.SHORT_DRY_GRASS.defaultBlockState();
                                                }
                                                case SEDGE -> soil ? sedgeState() : null;
                                                default -> null;
                                                case SHRUB -> soil ? Blocks.FIREFLY_BUSH.defaultBlockState() : null;
                                                case ROOTS -> {
                                                    if (!soil && !mineral) {
                                                        yield null;
                                                    }

                                                    yield ClutterBlocks.DRIFTWOOD_ROOTS.withCount(1, false);
                                                }
                                                case PEBBLES -> {
                                                    if (!soil && !mineral) {
                                                        yield null;
                                                    }

                                                    yield ClutterBlocks.RIVER_PEBBLES.withCount(2, false);
                                                }
                                                case MOSS -> !soil && !mineral ? null : Blocks.MOSS_CARPET.defaultBlockState();
                                            };
                                            if (plant != null) {
                                                chunk.setBlockState(pos.set(x, y + 1, z), plant);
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

    private static boolean placeDriftwood(
        ChunkAccess chunk, TerrainEngine terrain, TerrainEngine.Column source, List<BoundingBox> boxes, long seed, int x, int y, int z, MutableBlockPos pos
    ) {
        long bits = TerrainNoise.hash(seed ^ 137280418742557L, x, z);
        boolean xAxis = (bits & 1L) == 0L;
        int direction = (bits & 2L) == 0L ? 1 : -1;
        int length = (bits & 4L) == 0L ? 2 : 3;
        int dx = xAxis ? direction : 0;
        int dz = xAxis ? 0 : direction;
        int end = (xAxis ? x : z) + direction * (length - 1);
        if (Math.floorDiv(end, 16) != Math.floorDiv(xAxis ? x : z, 16)) {
            return false;
        }

        int i = 1;

        while (i < length) {
            int bx = x + dx * i;
            int bz = z + dz * i;
            if (!protectedBy(boxes, bx, y + 1, bz) && grassSoil(chunk.getBlockState(pos.set(bx, y, bz))) && chunk.getBlockState(pos.set(bx, y + 1, bz)).isAir()
                )
             {
                TerrainEngine.Column col = terrain.sample(bx, bz);
                if (col.height() == y && eligible(col) && !(col.slope() > 0.2)) {
                    i++;
                    continue;
                }

                return false;
            }

            return false;
        }
        BlockState log = switch (source.biome()) {
            case JUNGLE, BAMBOO_JUNGLE -> Blocks.JUNGLE_LOG.defaultBlockState();
            case BIRCH_FOREST -> Blocks.BIRCH_LOG.defaultBlockState();
            case TAIGA, OLD_GROWTH_PINE_TAIGA, LARCH_WOODLAND, SNOWY_TAIGA -> Blocks.SPRUCE_LOG.defaultBlockState();
            case MANGROVE_SWAMP -> Blocks.MANGROVE_LOG.defaultBlockState();
            default -> Blocks.OAK_LOG.defaultBlockState();
        };
        BlockState var23 = (BlockState)log.setValue(BlockStateProperties.AXIS, xAxis ? Axis.X : Axis.Z);

        for (int ix = 0; ix < length; ix++) {
            chunk.setBlockState(pos.set(x + dx * ix, y + 1, z + dz * ix), var23);
        }

        return true;
    }

    private static BlockState sedgeState() {
        Optional<Reference<Block>> entry = BuiltInRegistries.BLOCK.get(Identifier.fromNamespaceAndPath("stratafront_wgo", "sedge"));
        return entry.isPresent() ? ((Block)entry.get().value()).defaultBlockState() : Blocks.SHORT_GRASS.defaultBlockState();
    }

    private static boolean grassSoil(BlockState b) {
        return b.is(Blocks.GRASS_BLOCK)
            || b.is(Blocks.DIRT)
            || b.is(Blocks.COARSE_DIRT)
            || b.is(Blocks.ROOTED_DIRT)
            || b.is(Blocks.PODZOL)
            || b.is(Blocks.MOSS_BLOCK);
    }

    static boolean protectedBy(List<BoundingBox> boxes, int x, int y, int z) {
        for (BoundingBox b : boxes) {
            if (x >= b.minX() - 3 && x <= b.maxX() + 3 && z >= b.minZ() - 3 && z <= b.maxZ() + 3 && y >= b.minY() - 2 && y <= b.maxY() + 2) {
                return true;
            }
        }

        return false;
    }

    static boolean eligible(TerrainEngine.Column c) {
        if (!c.river()
            && !c.lake()
            && !c.waterfall()
            && c.waterLevel() < c.height()
            && !c.underground().present()
            && !(c.coastalDrop() > 0.1)
            && c.height() >= 65
            && c.height() <= 265
            && !(c.lakeInfluence() >= 0.05)
            && !(c.lakeShoreline() >= 0.03)
            && !(c.riverInfluence() < 0.38)
            && !(c.deposition() < 0.15)
            && !(c.slope() >= 0.51)) {
            return switch (c.biome()) {
                case JUNGLE, BAMBOO_JUNGLE, BIRCH_FOREST, TAIGA, OLD_GROWTH_PINE_TAIGA, LARCH_WOODLAND, SNOWY_TAIGA, MANGROVE_SWAMP, PLAINS, MEADOW, FOREST, FLOWER_FOREST, DARK_FOREST, DAPPLED_FOREST, SAVANNA, SNOWY_PLAINS, GROVE, CHERRY_GROVE, DESERT, BADLANDS, WOODED_BADLANDS, ALDER_CARR, SWAMP, SHIELD, STONY_PEAKS, JAGGED_PEAKS, FROZEN_PEAKS, DESERT_OASIS, BRYCE_HOODOOS, YOSEMITE_VALLEY, TSINGY_SPIRES -> true;
                default -> false;
            };
        } else {
            return false;
        }
    }

    static RiverBankHabitat.Patch choose(long seed, int x, int z, TerrainEngine.Column c) {
        return choose(seed, x, z, c, 1.0);
    }

    private static boolean sandy(TerrainEngine.Column c) {
        return c.dryLandscape() > 0.25 || c.humidity() < 0.39 && c.temperature() > 0.07 && c.mineral() < 0.07;
    }

    private static boolean submergedBed(TerrainEngine.Column c) {
        int depth = c.waterLevel() - c.height();
        return c.river()
            && !c.waterfall()
            && !c.lake()
            && !c.underground().present()
            && c.lakeInfluence() < 0.025
            && c.waterLevel() >= 63
            && depth >= 1
            && depth <= 8;
    }

    static RiverBankHabitat.Patch choose(long seed, int x, int z, TerrainEngine.Column c, double density) {
        boolean wet = submergedBed(c);
        if (!wet && !eligible(c)) {
            return RiverBankHabitat.Patch.KEEP;
        }

        double bend = TerrainNoise.simplex(seed ^ 1390136244067506017L, x, z, 83.0) * 9.0;
        double corridor = TerrainNoise.simplex(seed ^ 86782731069417L, x + bend, z - bend, 39.0);
        if (Math.abs(corridor) < 0.17) {
            return RiverBankHabitat.Patch.KEEP;
        }

        double patch = 0.77 * TerrainNoise.simplex(seed ^ 1359199102429604299L, x, z, 28.0)
            + 0.23 * TerrainNoise.simplex(seed ^ -5323954565343940631L, x, z, 9.0);
        if (wet) {
            if (c.waterLevel() - c.height() > 1 && c.slope() > 0.31 && patch > 0.35) {
                return RiverBankHabitat.Patch.ROCK;
            }

            if (c.slope() < 0.18 && c.deposition() > 0.29 && c.humidity() > 0.12 && patch > 0.49) {
                return RiverBankHabitat.Patch.CLAY;
            }

            if (c.deposition() > 0.4 && c.waterLevel() - c.height() <= 4 && c.slope() < 0.22 && patch > 0.4) {
                if (sandy(c) && patch > 0.43) {
                    return RiverBankHabitat.Patch.SAND_BAR;
                }

                if (c.mineral() > 0.14 && c.slope() > 0.1 && patch > 0.48) {
                    return RiverBankHabitat.Patch.GRAVEL_BAR;
                }
            }

            return RiverBankHabitat.Patch.KEEP;
        } else if (patch > 0.29 && c.slope() < 0.23 && c.deposition() > 0.39) {
            if (sandy(c) && patch > 0.41) {
                return RiverBankHabitat.Patch.SAND_BAR;
            } else if (c.mineral() > 0.14 && c.slope() > 0.1 && patch > 0.46) {
                return RiverBankHabitat.Patch.GRAVEL_BAR;
            } else {
                return c.humidity() > 0.15 && patch > 0.41 ? RiverBankHabitat.Patch.SILT : RiverBankHabitat.Patch.ALLUVIUM;
            }
        } else {
            if (patch > 0.46 && c.slope() > 0.28 && c.fold() > 0.07) {
                return RiverBankHabitat.Patch.ROCK;
            }

            if (density <= 0.0) {
                return RiverBankHabitat.Patch.KEEP;
            }

            double roll = TerrainNoise.unit(TerrainNoise.hash(seed ^ 603090929383150667L, x, z));

            boolean forest = switch (c.biome()) {
                case JUNGLE, BAMBOO_JUNGLE, BIRCH_FOREST, TAIGA, OLD_GROWTH_PINE_TAIGA, LARCH_WOODLAND, SNOWY_TAIGA, MANGROVE_SWAMP, FOREST, FLOWER_FOREST, DARK_FOREST, DAPPLED_FOREST, ALDER_CARR, SWAMP -> true;
                default -> false;
            };
            if (patch < -0.22 && roll < 0.29 * density && c.slope() < 0.36) {
                if (c.temperature() <= -0.32) {
                    return c.humidity() > 0.1 && roll < 0.09 * density ? RiverBankHabitat.Patch.MOSS : RiverBankHabitat.Patch.PEBBLES;
                }

                if ((c.humidity() <= -0.24 || c.dryLandscape() > 0.38) && c.temperature() > -0.12) {
                    return RiverBankHabitat.Patch.DRY;
                }

                if (c.humidity() > 0.26 && c.deposition() > 0.35 && roll < 0.12 * density) {
                    return RiverBankHabitat.Patch.SEDGE;
                }

                if (forest && c.humidity() > 0.14) {
                    if (roll < 0.055 * density && patch < -0.36) {
                        if (c.slope() < 0.2 && c.riverInfluence() < 0.96 && roll < 0.028 * density) {
                            return RiverBankHabitat.Patch.LOG;
                        }

                        return RiverBankHabitat.Patch.ROOTS;
                    }

                    if (roll < 0.078 * density && c.temperature() > 0.27 && c.humidity() > 0.24) {
                        return RiverBankHabitat.Patch.SHRUB;
                    }

                    return RiverBankHabitat.Patch.FERN;
                }

                if (c.humidity() > -0.24
                    && c.temperature() > -0.28
                    && (c.biome() == BiomeKind.PLAINS || c.biome() == BiomeKind.MEADOW)
                    && patch < -0.36
                    && c.slope() < 0.22
                    && roll < 0.13 * density) {
                    return RiverBankHabitat.Patch.TALL;
                }

                if (c.humidity() > -0.25) {
                    return RiverBankHabitat.Patch.SHORT;
                }
            }

            return patch < -0.31 && roll < 0.083 * density && c.slope() > 0.2 ? RiverBankHabitat.Patch.PEBBLES : RiverBankHabitat.Patch.KEEP;
        }
    }

    enum Patch {
        KEEP,
        SILT,
        ALLUVIUM,
        CLAY,
        SAND_BAR,
        GRAVEL_BAR,
        ROCK,
        SHORT,
        FERN,
        DRY,
        SEDGE,
        TALL,
        SHRUB,
        ROOTS,
        LOG,
        PEBBLES,
        MOSS;
    }
}
