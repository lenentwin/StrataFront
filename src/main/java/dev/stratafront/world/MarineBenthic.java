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
        if (r.preserveWater() || r.region() == MarineHabitat.Region.EXCLUDED) {
            return MarineBenthic.Form.NONE;
        }

        double pick = TerrainNoise.unit(bits);
        double variant = TerrainNoise.unit(TerrainNoise.mix(bits + -7159038785670160461L));
        double cScale = coral > 0.0 ? coral : 0.0;
        double vScale = vegetation > 0.0 ? vegetation : 0.0;
        double plant = Math.clamp(r.plantCover(), 0.0, 1.0);
        double reef = Math.clamp(r.reefCover(), 0.0, 1.0);
        double exposure = Math.clamp(r.exposure(), 0.0, 1.0);
        MarineHabitat.Subzone zone = r.subzone();
        double cursor = 0.0;

        // Non-overlapping cumulative bands keep marginal feature rates honest across all density options.
        return switch (r.region()) {
            case CORAL_OCEAN, BARRIER_REEF, CORAL_ATOLL -> {
                double boulderP = zone == MarineHabitat.Subzone.GARDEN ? 0.018 : (zone == MarineHabitat.Subzone.RIM ? 0.010 : 0.0);
                if (pick < (cursor += boulderP)) {
                    yield MarineBenthic.Form.BOULDER;
                }
                double rubbleP = reef > 0.10 ? Math.min(0.14, 0.085 * cScale * (0.35 + 0.65 * reef)) : 0.0;
                if (pick < (cursor += rubbleP)) {
                    yield MarineBenthic.Form.CORAL_RUBBLE;
                }
                double anemoneP = reef > 0.10 ? Math.min(0.10, 0.065 * cScale * (0.35 + 0.65 * reef)) : 0.0;
                if (pick < (cursor += anemoneP)) {
                    yield MarineBenthic.Form.ANEMONE;
                }
                double spongeP = reef > 0.18 ? Math.min(0.09, 0.055 * cScale * (0.35 + 0.65 * reef)) : 0.0;
                if (pick < (cursor += spongeP)) {
                    yield MarineBenthic.Form.SPONGE;
                }
                double plantBase = r.habitat().depth() <= MarineHabitat.PLANT_DEPTH_LIMIT
                    ? (zone == MarineHabitat.Subzone.LAGOON
                        ? Math.max(plant, 0.34)
                        : (zone == MarineHabitat.Subzone.SHOULDER ? Math.max(plant, 0.14) : plant))
                    : 0.0;
                double grassP = plantBase > 0.0 ? Math.min(0.30, (0.04 + 0.42 * plantBase) * vScale) : 0.0;
                if (pick < (cursor += grassP)) {
                    yield variant > 0.72 ? MarineBenthic.Form.TALL_GRASS : MarineBenthic.Form.LOW_GRASS;
                }
                double shellsP = r.substrate() == MarineHabitat.Substrate.SAND ? 0.090 : 0.045;
                if (pick < (cursor += shellsP)) {
                    yield MarineBenthic.Form.SHELLS;
                }
                double pebblesP = r.substrate() == MarineHabitat.Substrate.SAND ? 0.030 : 0.020;
                yield pick < cursor + pebblesP ? MarineBenthic.Form.PEBBLES : MarineBenthic.Form.NONE;
            }
            case KELP_FOREST -> {
                double kelpP = Math.min(
                    0.46,
                    (zone == MarineHabitat.Subzone.CANOPY ? 0.18 + 0.24 * plant : 0.06 + 0.18 * plant) * vScale
                );
                if (pick < (cursor += kelpP)) {
                    boolean canopy = zone == MarineHabitat.Subzone.CANOPY ? variant > 0.35 : variant > 0.85;
                    yield canopy ? MarineBenthic.Form.KELP_CANOPY : MarineBenthic.Form.KELP_FRINGE;
                }
                double seaweedP = Math.min(0.18, (zone == MarineHabitat.Subzone.CANOPY ? 0.10 : 0.07) * vScale);
                if (pick < (cursor += seaweedP)) {
                    yield variant < 0.40
                        ? MarineBenthic.Form.ALGAE_BRANCH
                        : (variant < 0.75 ? MarineBenthic.Form.ALGAE_TUFT : MarineBenthic.Form.ALGAL_FILM);
                }
                double grassP = Math.min(0.14, (zone == MarineHabitat.Subzone.GLADE ? 0.10 : 0.04) * vScale);
                if (pick < (cursor += grassP)) {
                    yield MarineBenthic.Form.LOW_GRASS;
                }
                double pebblesP = zone == MarineHabitat.Subzone.GLADE ? 0.055 : 0.035;
                if (pick < (cursor += pebblesP)) {
                    yield MarineBenthic.Form.PEBBLES;
                }
                double boulderP = zone == MarineHabitat.Subzone.GLADE ? 0.012 : 0.008;
                yield pick < cursor + boulderP ? MarineBenthic.Form.BOULDER : MarineBenthic.Form.NONE;
            }
            case SEAGRASS_MEADOW -> {
                double grassP = Math.min(
                    0.56,
                    (zone == MarineHabitat.Subzone.MEADOW ? 0.24 + 0.30 * plant : 0.10 + 0.26 * plant) * vScale
                );
                if (pick < (cursor += grassP)) {
                    double tallThreshold = zone == MarineHabitat.Subzone.MEADOW ? 0.45 : 0.70;
                    yield variant > tallThreshold ? MarineBenthic.Form.TALL_GRASS : MarineBenthic.Form.LOW_GRASS;
                }
                double rockAlgaeP = r.substrate() == MarineHabitat.Substrate.ROCK ? Math.min(0.16, 0.12 * vScale) : 0.0;
                if (pick < (cursor += rockAlgaeP)) {
                    yield variant > 0.60 ? MarineBenthic.Form.ALGAL_FILM : MarineBenthic.Form.ALGAE_TUFT;
                }
                double shellsP = r.substrate() == MarineHabitat.Substrate.SAND ? 0.065 : 0.025;
                if (pick < (cursor += shellsP)) {
                    yield MarineBenthic.Form.SHELLS;
                }
                yield pick < cursor + 0.045 ? MarineBenthic.Form.PEBBLES : MarineBenthic.Form.NONE;
            }
            case ROCKY_OCEAN -> {
                double algaeP = r.habitat().depth() <= 38 ? Math.min(0.28, (0.04 + 0.55 * plant) * vScale) : 0.0;
                if (pick < (cursor += algaeP)) {
                    yield variant > 0.70
                        ? MarineBenthic.Form.ALGAE_BRANCH
                        : (variant > 0.35 ? MarineBenthic.Form.ALGAL_FILM : MarineBenthic.Form.ALGAE_TUFT);
                }
                double pebblesP = 0.065;
                if (pick < (cursor += pebblesP)) {
                    yield MarineBenthic.Form.PEBBLES;
                }
                double boulderP = 0.028;
                if (pick < (cursor += boulderP)) {
                    yield MarineBenthic.Form.BOULDER;
                }
                double mineralP = 0.018;
                if (pick < (cursor += mineralP)) {
                    yield MarineBenthic.Form.MINERAL;
                }
                double spongeP = r.habitat().depth() <= 40 ? 0.025 : 0.0;
                yield pick < cursor + spongeP ? MarineBenthic.Form.SPONGE : MarineBenthic.Form.NONE;
            }
            case SANDY_SHOALS -> {
                // Lift MarineHabitat's <=0.08 plantCover cap so shallow shoals sprout seagrass, shells, and pebbles.
                double grassBase = Math.max(plant * 2.5, 0.16 * (1.0 - 0.45 * exposure));
                double grassP = Math.min(0.26, grassBase * vScale);
                if (pick < (cursor += grassP)) {
                    yield variant > 0.85 ? MarineBenthic.Form.TALL_GRASS : MarineBenthic.Form.LOW_GRASS;
                }
                double shellsP = r.substrate() == MarineHabitat.Substrate.SAND ? 0.105 : 0.035;
                if (pick < (cursor += shellsP)) {
                    yield MarineBenthic.Form.SHELLS;
                }
                yield pick < cursor + 0.055 ? MarineBenthic.Form.PEBBLES : MarineBenthic.Form.NONE;
            }
            case ABYSSAL_OCEAN -> {
                boolean outcrop = zone == MarineHabitat.Subzone.OUTCROP;
                double boulderP = outcrop ? 0.045 : 0.008;
                if (pick < (cursor += boulderP)) {
                    yield MarineBenthic.Form.BOULDER;
                }
                double mineralP = outcrop ? 0.055 : 0.022;
                if (pick < (cursor += mineralP)) {
                    yield MarineBenthic.Form.MINERAL;
                }
                double spongeP = outcrop ? 0.020 : 0.005;
                if (pick < (cursor += spongeP)) {
                    yield MarineBenthic.Form.SPONGE;
                }
                double anemoneP = outcrop ? 0.015 : 0.004;
                if (pick < (cursor += anemoneP)) {
                    yield MarineBenthic.Form.ANEMONE;
                }
                double pebblesP = outcrop ? 0.065 : 0.060;
                yield pick < cursor + pebblesP ? MarineBenthic.Form.PEBBLES : MarineBenthic.Form.NONE;
            }
            case POLAR_OCEAN -> {
                double algaeP = r.habitat().depth() <= 30
                    ? Math.min(
                        0.14,
                        (zone == MarineHabitat.Subzone.ICE_MARGIN ? 0.045 + 0.65 * plant : 0.020 + 0.45 * plant) * vScale
                    )
                    : 0.0;
                if (pick < (cursor += algaeP)) {
                    yield MarineBenthic.Form.ALGAE_TUFT;
                }
                double pebblesP = 0.065;
                if (pick < (cursor += pebblesP)) {
                    yield MarineBenthic.Form.PEBBLES;
                }
                double boulderP = zone == MarineHabitat.Subzone.OUTCROP ? 0.018 : 0.012;
                yield pick < cursor + boulderP ? MarineBenthic.Form.BOULDER : MarineBenthic.Form.NONE;
            }
            case VOLCANIC_OCEAN -> {
                boolean ventField = zone == MarineHabitat.Subzone.VENT_FIELD;
                double mineralP = ventField ? 0.140 : 0.030;
                if (pick < (cursor += mineralP)) {
                    yield MarineBenthic.Form.MINERAL;
                }
                double boulderP = ventField ? 0.055 : 0.035;
                if (pick < (cursor += boulderP)) {
                    yield MarineBenthic.Form.BOULDER;
                }
                double pebblesP = ventField ? 0.085 : 0.065;
                yield pick < cursor + pebblesP ? MarineBenthic.Form.PEBBLES : MarineBenthic.Form.NONE;
            }
            case EXCLUDED -> MarineBenthic.Form.NONE;
        };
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
            ? 3 + (int)(TerrainNoise.mix(bits) >>> 62)
            : 1 + (int)(TerrainNoise.mix(bits) >>> 63);
        int high = Math.min(yCap, y + vertical - 1);
        Block floor = chunk.getBlockState(p.set(x, y - 1, z)).getBlock();
        Block primary = volcanic
            ? Blocks.BASALT
            : (floor == Blocks.SAND ? Blocks.SANDSTONE : (floor == Blocks.RED_SAND ? Blocks.RED_SANDSTONE : (floor == Blocks.CLAY ? Blocks.TUFF : floor)));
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
