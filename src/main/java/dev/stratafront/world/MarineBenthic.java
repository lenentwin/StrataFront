package dev.stratafront.world;

import dev.stratafront.clutter.GroundClutterBlock;
import dev.stratafront.terrain.MarineHabitat;
import dev.stratafront.terrain.TerrainEngine;
import dev.stratafront.terrain.TerrainNoise;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.BlockPos.MutableBlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;

final class MarineBenthic {
    private MarineBenthic() {
    }

    static MarineBenthic.Form plan(MarineHabitat.Regional r, long bits, double coral, double vegetation) {
        if (!r.preserveWater() && r.region() != MarineHabitat.Region.EXCLUDED) {
            double pick = TerrainNoise.unit(bits);
            double variant = TerrainNoise.unit(TerrainNoise.mix(bits + -7159038785670160461L));
            MarineHabitat.Subzone zone = r.subzone();

            return switch (r.region()) {
                case CORAL_OCEAN, BARRIER_REEF, CORAL_ATOLL -> r.reefCover() > 0.18 && pick < 0.023 * coral * r.reefCover()
                    ? (variant > 0.38 ? MarineBenthic.Form.CORAL_RUBBLE : MarineBenthic.Form.ANEMONE)
                    : (
                        r.reefCover() > 0.32 && pick < 0.042 * coral * r.reefCover() && variant > 0.71
                            ? MarineBenthic.Form.SPONGE
                            : (
                                r.plantCover() > 0.08 && pick < 0.17 * vegetation * r.plantCover()
                                    ? (variant > 0.8 ? MarineBenthic.Form.TALL_GRASS : MarineBenthic.Form.LOW_GRASS)
                                    : (
                                        pick < 0.029 && variant < 0.32
                                            ? MarineBenthic.Form.SHELLS
                                            : (
                                                zone == MarineHabitat.Subzone.GARDEN && pick < 0.014 && variant > 0.82
                                                    ? MarineBenthic.Form.BOULDER
                                                    : MarineBenthic.Form.NONE
                                            )
                                    )
                            )
                    );
                case KELP_FOREST -> pick < 0.19 * vegetation * r.plantCover()
                    ? (
                        variant < 0.15
                            ? MarineBenthic.Form.ALGAE_BRANCH
                            : (zone == MarineHabitat.Subzone.CANOPY && variant > 0.28 ? MarineBenthic.Form.KELP_CANOPY : MarineBenthic.Form.KELP_FRINGE)
                    )
                    : (
                        pick < 0.047 * vegetation && variant > 0.82
                            ? MarineBenthic.Form.ALGAL_FILM
                            : (pick < 0.032 && variant < 0.53 ? MarineBenthic.Form.PEBBLES : MarineBenthic.Form.NONE)
                    );
                case SEAGRASS_MEADOW -> r.substrate() == MarineHabitat.Substrate.ROCK && pick < 0.095 * vegetation * r.plantCover() && variant > 0.41
                    ? (variant > 0.77 ? MarineBenthic.Form.ALGAL_FILM : MarineBenthic.Form.ALGAE_TUFT)
                    : (
                        pick < 0.21 * vegetation * r.plantCover()
                            ? (variant > 0.49 ? MarineBenthic.Form.TALL_GRASS : MarineBenthic.Form.LOW_GRASS)
                            : (
                                pick < 0.039 && variant > 0.68
                                    ? MarineBenthic.Form.PEBBLES
                                    : (pick < 0.027 && variant < 0.38 ? MarineBenthic.Form.SHELLS : MarineBenthic.Form.NONE)
                            )
                    );
                case ROCKY_OCEAN -> pick < 0.21 * vegetation * r.plantCover()
                    ? (variant > 0.73 ? MarineBenthic.Form.ALGAE_BRANCH : (variant > 0.35 ? MarineBenthic.Form.ALGAL_FILM : MarineBenthic.Form.ALGAE_TUFT))
                    : (
                        pick < 0.042 && variant < 0.68
                            ? MarineBenthic.Form.PEBBLES
                            : (
                                pick < 0.018 && variant > 0.8
                                    ? MarineBenthic.Form.BOULDER
                                    : (
                                        pick < 0.013 && variant > 0.69
                                            ? MarineBenthic.Form.MINERAL
                                            : (
                                                r.habitat().depth() <= 39 && pick < 0.026 && variant > 0.33
                                                    ? MarineBenthic.Form.SPONGE
                                                    : MarineBenthic.Form.NONE
                                            )
                                    )
                            )
                    );
                case SANDY_SHOALS -> pick < 0.18 * vegetation * r.plantCover()
                    ? MarineBenthic.Form.LOW_GRASS
                    : (pick < 0.041 && variant > 0.44 ? MarineBenthic.Form.SHELLS : (pick < 0.024 ? MarineBenthic.Form.PEBBLES : MarineBenthic.Form.NONE));
                case ABYSSAL_OCEAN -> zone == MarineHabitat.Subzone.OUTCROP && pick < 0.008 && variant > 0.73
                    ? MarineBenthic.Form.BOULDER
                    : (
                        zone == MarineHabitat.Subzone.OUTCROP && pick < 0.014 && variant < 0.32
                            ? MarineBenthic.Form.MINERAL
                            : (pick < 0.015 && variant > 0.41 ? MarineBenthic.Form.PEBBLES : MarineBenthic.Form.NONE)
                    );
                case POLAR_OCEAN -> pick < 0.07 * vegetation * r.plantCover()
                    ? MarineBenthic.Form.ALGAE_TUFT
                    : (
                        pick < 0.021 && variant > 0.61
                            ? MarineBenthic.Form.PEBBLES
                            : (pick < 0.003 && variant < 0.18 ? MarineBenthic.Form.BOULDER : MarineBenthic.Form.NONE)
                    );
                case VOLCANIC_OCEAN -> zone == MarineHabitat.Subzone.VENT_FIELD && pick < 0.038 && variant > 0.21
                    ? MarineBenthic.Form.MINERAL
                    : (
                        pick < 0.013 && variant > 0.63
                            ? MarineBenthic.Form.BOULDER
                            : (pick < 0.019 && variant < 0.19 ? MarineBenthic.Form.PEBBLES : MarineBenthic.Form.NONE)
                    );
                case EXCLUDED -> MarineBenthic.Form.NONE;
            };
        } else {
            return MarineBenthic.Form.NONE;
        }
    }

    static boolean place(
        MarineBenthic.Form form,
        ChunkAccess chunk,
        TerrainEngine terrain,
        long seed,
        TerrainEngine.Column c,
        MarineHabitat.Regional region,
        int x,
        int z,
        long bits,
        List<BoundingBox> boxes,
        MutableBlockPos scratch
    ) {
        if (form == MarineBenthic.Form.NONE) {
            return false;
        }

        int y = c.height() + 1;
        if (y > chunk.getMinY() && y < chunk.getMaxY() - 2 && y < c.waterLevel() - 1 && !MarineDecorator.protectedAt(boxes, scratch.set(x, y - 1, z))) {
            BlockState floor = chunk.getBlockState(scratch);
            boolean rock = MarineDecorator.foundation(floor);
            boolean sand = floor.is(Blocks.SAND) || floor.is(Blocks.RED_SAND) || floor.is(Blocks.GRAVEL) || floor.is(Blocks.CLAY);
            if (!rock && !sand) {
                return false;
            }

            if (MarineDecorator.protectedAt(boxes, scratch.set(x, y, z))
                || !MarineDecorator.sourceWater(chunk.getBlockState(scratch))
                || !MarineDecorator.waterColumn(chunk, x, z, y, c.waterLevel(), scratch)) {
                return false;
            }

            if (form != MarineBenthic.Form.KELP_FRINGE && form != MarineBenthic.Form.KELP_CANOPY) {
                if (form != MarineBenthic.Form.BOULDER && form != MarineBenthic.Form.MINERAL) {
                    if (form == MarineBenthic.Form.TALL_GRASS) {
                        if (y + 1 <= c.waterLevel() - 2
                            && !MarineDecorator.protectedAt(boxes, scratch.set(x, y + 1, z))
                            && MarineDecorator.sourceWater(chunk.getBlockState(scratch))) {
                            BlockState tall = Blocks.TALL_SEAGRASS.defaultBlockState();
                            chunk.setBlockState(scratch.set(x, y, z), (BlockState)tall.setValue(BlockStateProperties.DOUBLE_BLOCK_HALF, DoubleBlockHalf.LOWER));
                            chunk.setBlockState(
                                scratch.set(x, y + 1, z), (BlockState)tall.setValue(BlockStateProperties.DOUBLE_BLOCK_HALF, DoubleBlockHalf.UPPER)
                            );
                            return true;
                        } else {
                            return false;
                        }
                    } else {
                        BlockState chosen = switch (form) {
                            case LOW_GRASS -> Blocks.SEAGRASS.defaultBlockState();
                            default -> null;
                            case ALGAE_TUFT -> rock ? soft("seaweed_tuft", Blocks.SEAGRASS) : null;
                            case ALGAE_BRANCH -> rock ? soft("branched_seaweed", Blocks.SEAGRASS) : null;
                            case ALGAL_FILM -> rock ? soft("algal_film", Blocks.SEAGRASS) : null;
                            case SPONGE -> rock ? soft("decorative_sponge", null) : null;
                            case ANEMONE -> rock ? soft("decorative_anemone", Blocks.BRAIN_CORAL_FAN) : null;
                            case PEBBLES -> {
                                String type = floor.is(Blocks.SAND) || floor.is(Blocks.SANDSTONE)
                                    ? "sandstone_pebbles"
                                    : (
                                        !floor.is(Blocks.DEEPSLATE) && !floor.is(Blocks.COBBLED_DEEPSLATE)
                                            ? (rLitVegetation(region) && TerrainNoise.unit(TerrainNoise.mix(bits)) > 0.57 ? "mossy_pebbles" : "stone_pebbles")
                                            : "deepslate_pebbles"
                                    );
                                yield scatter(type, 1 + (int)(TerrainNoise.mix(bits + 1L) >>> 62));
                            }
                            case SHELLS -> sand
                                ? scatter(
                                    TerrainNoise.unit(TerrainNoise.mix(bits)) > 0.945 ? "starfish" : "seashells", 1 + (int)(TerrainNoise.mix(bits + 1L) >>> 62)
                                )
                                : null;
                            case CORAL_RUBBLE -> scatter("coral_rubble", 1 + (int)(TerrainNoise.mix(bits + 1L) >>> 62));
                        };
                        if (chosen == null) {
                            return false;
                        } else {
                            FluidState fluid = chosen.getFluidState();
                            if (fluid.is(Fluids.WATER) && fluid.isSource()) {
                                chunk.setBlockState(scratch.set(x, y, z), chosen);
                                return true;
                            } else {
                                return false;
                            }
                        }
                    }
                } else {
                    return rock || form != MarineBenthic.Form.MINERAL && !floor.is(Blocks.GRAVEL)
                        ? rockForm(form, chunk, terrain, seed, c, region, x, y, z, bits, boxes, scratch)
                        : false;
                }
            } else {
                if (!rock) {
                    return false;
                }

                int height = form == MarineBenthic.Form.KELP_CANOPY ? 7 + (int)(TerrainNoise.mix(bits) >>> 61) : 3 + (int)(TerrainNoise.mix(bits) >>> 62);
                int top = Math.min(y + height - 1, c.waterLevel() - 3);
                if (top - y < 2) {
                    return false;
                }

                for (int i = y; i <= top; i++) {
                    if (MarineDecorator.protectedAt(boxes, scratch.set(x, i, z)) || !MarineDecorator.sourceWater(chunk.getBlockState(scratch))) {
                        return false;
                    }
                }

                for (int i = y; i < top; i++) {
                    chunk.setBlockState(scratch.set(x, i, z), Blocks.KELP_PLANT.defaultBlockState());
                }

                chunk.setBlockState(
                    scratch.set(x, top, z),
                    (BlockState)Blocks.KELP.defaultBlockState().setValue(BlockStateProperties.AGE_25, 23 + (int)(TerrainNoise.mix(bits + 1L) & 1L))
                );
                return true;
            }
        } else {
            return false;
        }
    }

    private static boolean rLitVegetation(MarineHabitat.Regional r) {
        return r.plantCover() > 0.15 && r.habitat().depth() < 22;
    }

    private static BlockState scatter(String id, int count) {
        return block(id) instanceof GroundClutterBlock scatterer ? scatterer.withCount(count, true) : null;
    }

    private static BlockState soft(String id, Block fallback) {
        Block b = block(id);
        if (b == null) {
            b = fallback;
        }

        if (b == null) {
            return null;
        }

        BlockState s = b.defaultBlockState();
        return s.hasProperty(BlockStateProperties.WATERLOGGED) ? (BlockState)s.setValue(BlockStateProperties.WATERLOGGED, true) : s;
    }

    private static Block block(String id) {
        return (Block)BuiltInRegistries.BLOCK.getOptional(Identifier.fromNamespaceAndPath("stratafront_wgo", id)).orElse(null);
    }

    private static boolean rockForm(
        MarineBenthic.Form form,
        ChunkAccess chunk,
        TerrainEngine terrain,
        long seed,
        TerrainEngine.Column c,
        MarineHabitat.Regional r,
        int x,
        int y,
        int z,
        long bits,
        List<BoundingBox> boxes,
        MutableBlockPos p
    ) {
        int yCap = c.waterLevel() - 4;
        if (y > yCap) {
            return false;
        }

        boolean volcanic = r.region() == MarineHabitat.Region.VOLCANIC_OCEAN;
        int vertical = form == MarineBenthic.Form.MINERAL && volcanic && r.subzone() == MarineHabitat.Subzone.VENT_FIELD
            ? 2 + (int)(TerrainNoise.mix(bits) >>> 62)
            : 1 + (int)(TerrainNoise.mix(bits) >>> 63);
        int high = Math.min(yCap, y + vertical - 1);
        Block floor = chunk.getBlockState(p.set(x, y - 1, z)).getBlock();
        Block primary = volcanic ? Blocks.BASALT : (floor == Blocks.SAND ? Blocks.SANDSTONE : (floor == Blocks.CLAY ? Blocks.TUFF : floor));
        Block peak = form == MarineBenthic.Form.MINERAL
            ? (volcanic ? Blocks.SMOOTH_BASALT : (TerrainNoise.unit(TerrainNoise.mix(bits + 1L)) > 0.5 ? Blocks.CALCITE : Blocks.TUFF))
            : primary;
        ArrayList<BlockPos> writes = new ArrayList<>(5);

        for (int i = y; i <= high; i++) {
            if (MarineDecorator.protectedAt(boxes, p.set(x, i, z)) || !MarineDecorator.sourceWater(chunk.getBlockState(p))) {
                return false;
            }

            writes.add(p.immutable());
        }

        if (form == MarineBenthic.Form.BOULDER || volcanic && high > y + 1) {
            Direction[] plane = new Direction[]{Direction.NORTH, Direction.EAST, Direction.SOUTH, Direction.WEST};
            int localX = chunk.getPos().getMinBlockX();
            int localZ = chunk.getPos().getMinBlockZ();

            for (int i = 0; i < 2; i++) {
                Direction side = plane[(int)(bits & 3L) + i * 3 & 3];
                int xx = x + side.getStepX();
                int zz = z + side.getStepZ();
                if (xx > localX && xx < localX + 15 && zz > localZ && zz < localZ + 15) {
                    TerrainEngine.Column neighbor = terrain.sample(xx, zz);
                    if (neighbor.height() == y - 1
                        && MarineHabitat.openSea(neighbor)
                        && !MarineHabitat.regional(terrain, seed, xx, zz, neighbor).preserveWater()
                        && !MarineDecorator.protectedAt(boxes, p.set(xx, y - 1, zz))) {
                        BlockState neighborFloor = chunk.getBlockState(p);
                        if ((MarineDecorator.foundation(neighborFloor) || neighborFloor.is(Blocks.SAND))
                            && !MarineDecorator.protectedAt(boxes, p.set(xx, y, zz))
                            && MarineDecorator.sourceWater(chunk.getBlockState(p))
                            && MarineDecorator.waterColumn(chunk, xx, zz, y, c.waterLevel(), p)) {
                            writes.add(new BlockPos(xx, y, zz));
                        }
                    }
                }
            }
        }

        for (BlockPos b : writes) {
            chunk.setBlockState(b, (b.getX() == x && b.getZ() == z && b.getY() == high ? peak : primary).defaultBlockState());
        }

        return true;
    }

    enum Form {
        NONE,
        LOW_GRASS,
        TALL_GRASS,
        KELP_FRINGE,
        KELP_CANOPY,
        ALGAE_TUFT,
        ALGAE_BRANCH,
        ALGAL_FILM,
        SPONGE,
        ANEMONE,
        PEBBLES,
        SHELLS,
        CORAL_RUBBLE,
        BOULDER,
        MINERAL;
    }
}
