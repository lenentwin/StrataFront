package dev.stratafront.world;

import dev.stratafront.clutter.ClutterBlocks;
import dev.stratafront.clutter.GroundClutterBlock;
import dev.stratafront.terrain.BiomeKind;
import dev.stratafront.terrain.CaveEntrances;
import dev.stratafront.terrain.CaveZoneSettings;
import dev.stratafront.terrain.CaveZones;
import dev.stratafront.terrain.TectonicCaveGenerator;
import dev.stratafront.terrain.TerrainEngine;
import dev.stratafront.terrain.WorldOption;
import java.util.BitSet;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CaveVines;
import net.minecraft.world.level.block.GlowLichenBlock;
import net.minecraft.world.level.block.SpeleothemBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.SpeleothemThickness;
import net.minecraft.world.level.chunk.ChunkAccess;

final class CaveDecorator {
    private static final Direction[] DIRECTIONS = {Direction.WEST, Direction.EAST, Direction.NORTH, Direction.SOUTH};
    private static final int GRID = 18;

    static void place(ChunkAccess chunk, TerrainEngine terrain, ColumnBlocks[] columns,
                      List<CaveEntrances.Passage> passages, TectonicCaveGenerator.ChunkCaves chunkCaves,
                      long seed, int x0, int z0) {
        CaveZoneSettings config = terrain.settings().caves().zones();
        if (!config.enabled()) return;
        int mantleTopY = terrain.caves().mantleTopY();
        double mossFactor = Math.clamp(terrain.settings().option(WorldOption.CAVE_MOSS) / WorldOption.CAVE_MOSS.defaultValue(), 0, 4);
        double dripFactor = Math.clamp(terrain.settings().option(WorldOption.CAVE_DRIPSTONE) / WorldOption.CAVE_DRIPSTONE.defaultValue(), 0, 4);
        double vineFactor = Math.clamp(terrain.settings().option(WorldOption.CAVE_VINES), 0, 4);
        double icicleFactor = Math.clamp(terrain.settings().option(WorldOption.CAVE_ICICLES), 0, 4);
        double wetnessFactor = Math.clamp(terrain.settings().option(WorldOption.CAVE_WETNESS), 0, 4);
        int min = chunk.getMinY();
        BitSet[] air = new BitSet[GRID * GRID];
        boolean any = false;
        for (int z = 0; z < 16; z++) {
            for (int x = 0; x < 16; x++) {
                BitSet mask = columns[z * 16 + x].caveAir(min);
                air[index(x, z)] = mask;
                any |= !mask.isEmpty();
            }
        }
        if (!any) return;
        for (Direction side : DIRECTIONS) {
            int dx = side.getStepX(), dz = side.getStepZ();
            for (int step = 0; step < 16; step++) {
                int x = dx == 0 ? step : dx < 0 ? -1 : 16;
                int z = dz == 0 ? step : dz < 0 ? -1 : 16;
                air[index(x, z)] = ColumnBlocks.caveAirOnly(terrain, seed, x0 + x, z0 + z, passages, chunkCaves, min);
            }
        }
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        BlockPos.MutableBlockPos adjPos = new BlockPos.MutableBlockPos();
        BitSet wall = new BitSet();
        for (int z = 0; z < 16; z++) {
            for (int x = 0; x < 16; x++) {
                ColumnBlocks blocks = columns[z * 16 + x];
                BitSet here = air[index(x, z)];
                BitSet[] neighbor = {air[index(x - 1, z)], air[index(x + 1, z)],
                    air[index(x, z - 1)], air[index(x, z + 1)]};
                wall.clear();
                for (BitSet mask : neighbor) wall.or(mask);
                wall.andNot(here);
                if (here.isEmpty() && wall.isEmpty()) continue;
                CaveZones zone = CaveZones.sample(seed, x0 + x, z0 + z, blocks.terrainColumn(), terrain.bounds(), config, wetnessFactor);
                BiomeKind surfaceBiome = blocks.terrainColumn().biome();
                CaveZones.SurfaceCaveStyle surfaceStyle = CaveZones.surfaceCaveStyle(surfaceBiome);
                for (int first = here.nextSetBit(1); first >= 0;) {
                    int end = here.nextClearBit(first);
                    wall.set(first - 1);
                    wall.set(end);
                    first = here.nextSetBit(end);
                }
                for (int bit = wall.nextSetBit(1); bit >= 0; bit = wall.nextSetBit(bit + 1)) {
                    int y = min + bit;
                    if (y >= blocks.terrainColumn().height() - 1) break;
                    pos.set(x0 + x, y, z0 + z);
                    BlockState old = chunk.getBlockState(pos);
                    if (!rock(old)) continue;
                    boolean mega = blocks.nearMegacavern(y);
                    boolean mantle = y <= mantleTopY;
                    int wx = pos.getX();
                    int wz = pos.getZ();
                    long patch = organicPatch(seed, wx, y, wz, mega);
                    double pick = unit(patch);
                    boolean floor = here.get(bit + 1);
                    boolean ceiling = bit > 0 && here.get(bit - 1);
                    BlockState next = mantle && !mega
                        ? mantleMaterial(seed, wx, y, wz, config, old, zone.flora(), floor, ceiling, pick, patch)
                        : material(seed, wx, y, wz, zone.coupledAt(surfaceStyle, y, mega),
                            surfaceStyle, surfaceBiome, config, old, zone.flora(), floor, ceiling, pick, patch, wetnessFactor);
                    if (next != old) chunk.setBlockState(pos, next, 0);
                }
                for (int first = here.nextSetBit(1); first >= 0;) {
                    int end = here.nextClearBit(first);
                    int clearance = end - first;
                    if (!blocks.nearMegacavern(min + first)) {
                        decorateFloor(chunk, zone, surfaceStyle, pos.set(x0 + x, min + first, z0 + z), seed, clearance, mantleTopY, mossFactor, dripFactor, wetnessFactor);
                    }
                    if (!blocks.nearMegacavern(min + end - 1)) {
                        decorateCeiling(chunk, zone, surfaceStyle, pos.set(x0 + x, min + end - 1, z0 + z), seed, clearance, mantleTopY, dripFactor, vineFactor, icicleFactor);
                    }
                    first = here.nextSetBit(end);
                }
                // Place wall lichen only where interior cave air exposes an in-chunk solid rock wall face
                // (never across chunk borders, never on water/lava, and never at daylight cave/river mouths).
                if (config.lichenChance() == 0) continue;
                int lichenMaxY = blocks.terrainColumn().height() - 3;
                for (int i = 0; i < DIRECTIONS.length; i++) {
                    Direction face = DIRECTIONS[i];
                    int nx = x + face.getStepX();
                    int nz = z + face.getStepZ();
                    if (nx < 0 || nx >= 16 || nz < 0 || nz >= 16) continue;
                    wall.clear();
                    wall.or(here);
                    wall.andNot(neighbor[i]);
                    for (int bit = wall.nextSetBit(1); bit >= 0; bit = wall.nextSetBit(bit + 1)) {
                        int y = min + bit;
                        if (y >= lichenMaxY) break;
                        var kind = zone.at(y, blocks.nearMegacavern(y));
                        if (kind != CaveZones.Zone.WET && kind != CaveZones.Zone.NEUTRAL) continue;
                        double rate = kind == CaveZones.Zone.WET ? 0.42 : 0.14;
                        if (unit(hash(seed + i, x0 + x, y, z0 + z)) >= config.lichenChance() * rate) continue;
                        if (!rock(chunk.getBlockState(adjPos.set(x0 + nx, y, z0 + nz)))) continue;
                        pos.set(x0 + x, y, z0 + z);
                        lichen(chunk, pos, face);
                    }
                }
            }
        }
    }

    private static void decorateFloor(ChunkAccess chunk, CaveZones zone, CaveZones.SurfaceCaveStyle style, BlockPos pos, long seed,
                                      int clearance, int mantleTopY, double mossFactor, double dripFactor, double wetnessFactor) {
        if (!chunk.getBlockState(pos).isAir()) return;
        if (pos.getY() <= mantleTopY) {
            // Scorching Mantle Zone: occasional basalt/magma spirelets instead of moss/water.
            long fine = hash(seed + 839, pos.getX(), pos.getY(), pos.getZ());
            if (clearance >= 6 && unit(fine) < 0.014) {
                BlockState below = chunk.getBlockState(pos.below());
                if (below.is(Blocks.BASALT) || below.is(Blocks.BLACKSTONE) || below.is(Blocks.MAGMA_BLOCK)) {
                    int h = 1 + (int) (unit(mix(fine + 3)) * 3);
                    for (int i = 0; i < h; i++) {
                        BlockPos p = pos.above(i);
                        if (!chunk.getBlockState(p).isAir()) break;
                        chunk.setBlockState(p, (i == h - 1 && (fine & 3) == 0
                            ? Blocks.MAGMA_BLOCK : Blocks.BASALT).defaultBlockState(), 0);
                    }
                }
            }
            return;
        }
        var kind = zone.coupledAt(style, pos.getY(), false);
        long fine = hash(seed + 831, pos.getX(), pos.getY(), pos.getZ());
        long patchBits = hash(seed + 830, pos.getX() >> 1, pos.getY(), pos.getZ() >> 1);
        double finePick = unit(fine);
        double patchPick = unit(patchBits);
        BlockState below = chunk.getBlockState(pos.below());
        if (!rock(below) && !below.is(Blocks.MOSS_BLOCK) && !below.is(Blocks.CLAY)
            && !below.is(Blocks.SANDSTONE) && !below.is(Blocks.RED_SANDSTONE) && !below.is(Blocks.TERRACOTTA)) return;

        if (kind == CaveZones.Zone.WET && below.is(Blocks.MOSS_BLOCK)) {
            if (style == CaveZones.SurfaceCaveStyle.LUSH && clearance >= 3 && finePick < 0.032 * mossFactor) {
                chunk.setBlockState(pos, ((fine & 3L) == 0L ? Blocks.FLOWERING_AZALEA : Blocks.AZALEA).defaultBlockState(), 0);
                return;
            }
            if (finePick < 0.068 * mossFactor && patchPick > 0.55) {
                GroundClutterBlock mush = (fine & 3L) == 0L ? ClutterBlocks.RED_MUSHROOM_CLUSTER : ClutterBlocks.BROWN_MUSHROOM_CLUSTER;
                chunk.setBlockState(pos, mush.withCount(1 + (int) (unit(mix(fine + 11)) * 3.2), false), 0);
                return;
            }
            if (finePick < 0.28 * mossFactor) {
                chunk.setBlockState(pos, Blocks.MOSS_CARPET.defaultBlockState(), 0);
                return;
            }
        }
        // Scattered natural cave pebbles on solid cave floors (never blocking tight squeezes).
        if (clearance >= 3 && patchPick > 0.62 && finePick < 0.045) {
            GroundClutterBlock pebble;
            if (below.is(Blocks.SANDSTONE) || below.is(Blocks.RED_SANDSTONE) || below.is(Blocks.TERRACOTTA)) {
                pebble = ClutterBlocks.SANDSTONE_PEBBLES;
            } else if (below.is(Blocks.DEEPSLATE) || below.is(Blocks.COBBLED_DEEPSLATE)
                || below.is(Blocks.TUFF) || below.is(Blocks.BASALT) || below.is(Blocks.BLACKSTONE)) {
                pebble = ClutterBlocks.DEEPSLATE_PEBBLES;
            } else {
                pebble = kind == CaveZones.Zone.WET ? ClutterBlocks.MOSSY_PEBBLES : ClutterBlocks.STONE_PEBBLES;
            }
            int cnt = 1 + (int) (unit(mix(fine + 19)) * 6.4);
            chunk.setBlockState(pos, pebble.withCount(cnt, false), 0);
            return;
        }
        // Standing karst stalagmites on solid cave floors (never blocking tight 3-block squeezes).
        if (dripFactor > 0.01 && clearance >= 5 && (kind == CaveZones.Zone.DRY || kind == CaveZones.Zone.NEUTRAL || kind == CaveZones.Zone.WET)) {
            double stalagmiteChance = (kind == CaveZones.Zone.DRY ? 0.048 : kind == CaveZones.Zone.NEUTRAL ? 0.024 : 0.015) * dripFactor;
            if (zone.flora() > -0.15 && finePick < stalagmiteChance) {
                int maxLen = Math.min(4, clearance / 2 - 1);
                int len = 1 + (int) (unit(mix(fine + 7)) * maxLen);
                placeSpeleothem(chunk, pos, Direction.UP, len);
                return;
            }
        }
        double puddleChance = wetnessFactor == 1.0
            ? zone.settings().puddleChance()
            : Math.clamp(zone.settings().puddleChance() * wetnessFactor, 0.0, 0.95);
        double puddleFloraMin = wetnessFactor == 1.0
            ? 0.32
            : (wetnessFactor > 1.0
                ? Math.max(-0.20, 0.32 - (wetnessFactor - 1.0) * 0.22)
                : 0.32 + (1.0 - wetnessFactor) * 0.25);
        if (wetnessFactor > 0.0 && clearance >= 3 && zone.flora() > puddleFloraMin && patchPick < puddleChance) {
            if (kind == CaveZones.Zone.THERMAL) {
                chunk.setBlockState(pos.below(), Blocks.MAGMA_BLOCK.defaultBlockState(), 0);
                chunk.setBlockState(pos, CaveLiquids.water(), 0);
            } else if (kind == CaveZones.Zone.WET) {
                chunk.setBlockState(pos, CaveLiquids.water(), 0);
            }
        }
    }

    private static void decorateCeiling(ChunkAccess chunk, CaveZones zone, CaveZones.SurfaceCaveStyle style, BlockPos pos, long seed,
                                        int clearance, int mantleTopY, double dripFactor, double vineFactor, double icicleFactor) {
        if (!chunk.getBlockState(pos).isAir()) return;
        BlockState above = chunk.getBlockState(pos.above());
        boolean iceRoof = above.is(Blocks.PACKED_ICE) || above.is(Blocks.BLUE_ICE) || above.is(Blocks.SNOW_BLOCK);
        boolean sandRoof = above.is(Blocks.SANDSTONE) || above.is(Blocks.RED_SANDSTONE) || above.is(Blocks.TERRACOTTA);
        if (!rock(above) && !above.is(Blocks.MOSS_BLOCK) && !iceRoof && !sandRoof) return;

        long bits = hash(seed + 852, pos.getX(), pos.getY(), pos.getZ());
        double pick = unit(bits);
        // Hanging volcanic basalt/blackstone fangs in the scorching Mantle Zone.
        if (pos.getY() <= mantleTopY) {
            if (clearance >= 6 && pick < 0.026) {
                int len = 2 + (int) (unit(mix(bits + 23)) * Math.min(clearance - 4, 4));
                for (int i = 0; i < len; i++) {
                    BlockPos tip = pos.below(i);
                    if (!chunk.getBlockState(tip).isAir()) break;
                    chunk.setBlockState(tip, (i == len - 1 && (bits & 3) == 0 ? Blocks.MAGMA_BLOCK
                        : i < len - 1 ? Blocks.BASALT : Blocks.BLACKSTONE).defaultBlockState(), 0);
                }
            }
            return;
        }
        var kind = iceRoof ? CaveZones.Zone.GLACIAL : zone.coupledAt(style, pos.getY(), false);
        switch (kind) {
            case WET -> {
                if (vineFactor > 0.01 && clearance >= 6 && above.is(Blocks.MOSS_BLOCK) && pick < 0.008 * vineFactor) {
                    chunk.setBlockState(pos, Blocks.SPORE_BLOSSOM.defaultBlockState(), 0);
                } else if (vineFactor > 0.01 && clearance >= 6 && zone.flora() > 0.18 && pick < 0.036 * vineFactor) {
                    placeCaveVines(chunk, pos, Math.min(clearance - 3, 2 + (int) (unit(mix(bits + 3)) * 5)), bits);
                } else if (dripFactor > 0.01 && clearance >= 5 && pick < 0.068 * dripFactor) {
                    int len = 1 + (int) (unit(mix(bits + 5)) * Math.min(4, clearance / 2 - 1));
                    placeSpeleothem(chunk, pos, Direction.DOWN, len);
                } else if (zone.settings().lichenChance() > 0 && pos.getY() < zone.surface().height() - 3
                    && unit(mix(bits + 7)) < zone.settings().lichenChance()) {
                    lichen(chunk, pos, Direction.UP);
                }
            }
            case DRY, NEUTRAL -> {
                double rate = (kind == CaveZones.Zone.DRY ? 0.065 : 0.035) * dripFactor;
                if (dripFactor > 0.01 && clearance >= 5 && pick < rate) {
                    int maxLen = Math.min(5, clearance / 2 - 1);
                    int len = 1 + (int) (unit(mix(bits + 11)) * maxLen);
                    placeSpeleothem(chunk, pos, Direction.DOWN, len);
                }
            }
            case GLACIAL -> {
                if (icicleFactor > 0.01 && clearance >= 5 && (iceRoof || zone.flora() > 0.10) && pick < (iceRoof ? 0.045 : 0.032) * icicleFactor) {
                    int maxIcicle = clearance >= 16 ? 8 : Math.min(clearance - 3, 4);
                    int len = 2 + (int) (unit(mix(bits + 13)) * maxIcicle);
                    for (int i = 0; i < len; i++) {
                        BlockPos tip = pos.below(i);
                        if (!chunk.getBlockState(tip).isAir()) break;
                        chunk.setBlockState(tip, (i < len - 1 ? Blocks.PACKED_ICE : Blocks.BLUE_ICE).defaultBlockState(), 0);
                    }
                }
            }
            case THERMAL -> {
                if (dripFactor > 0.01 && clearance >= 6 && pick < 0.028 * dripFactor) {
                    int len = 1 + (int) (unit(mix(bits + 17)) * Math.min(3, clearance / 2 - 1));
                    placeSpeleothem(chunk, pos, Direction.DOWN, len);
                }
            }
            default -> {}
        }
    }

    private static void placeSpeleothem(ChunkAccess chunk, BlockPos origin, Direction tipDirection, int length) {
        int step = tipDirection == Direction.DOWN ? -1 : 1;
        int actual = 0;
        for (int i = 0; i < length; i++) {
            BlockPos p = origin.offset(0, i * step, 0);
            if (!chunk.getBlockState(p).isAir()) break;
            actual++;
        }
        if (actual == 0) return;
        for (int i = 0; i < actual; i++) {
            BlockPos p = origin.offset(0, i * step, 0);
            SpeleothemThickness thickness;
            if (i == actual - 1) {
                thickness = SpeleothemThickness.TIP;
            } else if (i == actual - 2) {
                thickness = SpeleothemThickness.FRUSTUM;
            } else if (i == 0) {
                thickness = SpeleothemThickness.BASE;
            } else {
                thickness = SpeleothemThickness.MIDDLE;
            }
            BlockState state = Blocks.POINTED_DRIPSTONE.defaultBlockState()
                .setValue(SpeleothemBlock.TIP_DIRECTION, tipDirection)
                .setValue(SpeleothemBlock.THICKNESS, thickness);
            chunk.setBlockState(p, state, 0);
        }
    }

    private static void placeCaveVines(ChunkAccess chunk, BlockPos origin, int length, long bits) {
        int actual = 0;
        for (int i = 0; i < length; i++) {
            if (!chunk.getBlockState(origin.below(i)).isAir()) break;
            actual++;
        }
        if (actual == 0) return;
        for (int i = 0; i < actual; i++) {
            BlockPos p = origin.below(i);
            boolean berries = unit(mix(bits + i * 31L)) < 0.24;
            BlockState state = (i == actual - 1 ? Blocks.CAVE_VINES : Blocks.CAVE_VINES_PLANT)
                .defaultBlockState().setValue(CaveVines.BERRIES, berries);
            chunk.setBlockState(p, state, 0);
        }
    }

    private static BlockState mantleMaterial(long seed, int x, int y, int z, CaveZoneSettings config, BlockState old,
                                             double flora, boolean floor, boolean ceiling, double pick, long patch) {
        // Preserve already-placed magma/obsidian/gilded crusts from ColumnBlocks.
        if (old.is(Blocks.MAGMA_BLOCK) || old.is(Blocks.OBSIDIAN) || old.is(Blocks.CRYING_OBSIDIAN)
            || old.is(Blocks.GILDED_BLACKSTONE)) return old;
        // Organic vanilla-like diamond veins in lava/mantle vaults (rarer than before, still richer than vanilla caves).
        if (oreVeinHit(seed ^ 0x5d1a9L, x, y, z, config.megaDiamond() * 1.45, 0.90, 1.32) != 0L) {
            return Blocks.DEEPSLATE_DIAMOND_ORE.defaultBlockState();
        }
        long metalVein = oreVeinHit(seed ^ 0x6a01dL, x, y, z, config.megaGold() * 1.35, 1.05, 1.62);
        if (metalVein != 0L) {
            return ((metalVein & 1) == 0 ? Blocks.DEEPSLATE_GOLD_ORE : Blocks.DEEPSLATE_REDSTONE_ORE).defaultBlockState();
        }
        if (floor) {
            if (flora > 0.10 && pick < 0.45) return Blocks.MAGMA_BLOCK.defaultBlockState();
            return pick < 0.68 ? Blocks.BLACKSTONE.defaultBlockState() : Blocks.BASALT.defaultBlockState();
        }
        if (ceiling && flora > 0.35 && pick < 0.22) return Blocks.MAGMA_BLOCK.defaultBlockState();
        if (pick < 0.42) return Blocks.BLACKSTONE.defaultBlockState();
        if (pick < 0.72) return Blocks.BASALT.defaultBlockState();
        if (pick < 0.84) return Blocks.SMOOTH_BASALT.defaultBlockState();
        return old;
    }

    private static BlockState material(long seed, int x, int y, int z, CaveZones.Zone zone,
                                       CaveZones.SurfaceCaveStyle surfaceStyle, BiomeKind surfaceBiome,
                                       CaveZoneSettings config, BlockState old, double flora,
                                       boolean floor, boolean ceiling, double pick, long patch, double wetnessFactor) {
        boolean deep = old.is(Blocks.DEEPSLATE) || old.is(Blocks.TUFF) || zone == CaveZones.Zone.MEGA;
        // Surface-coupled Sandy / Sandstone Caves under deserts, badlands, and Bryce Hoodoos (solid sandstone on ceilings, never falling sand!)
        if (surfaceStyle == CaveZones.SurfaceCaveStyle.SANDY && y >= 4 && zone != CaveZones.Zone.RICH
            && zone != CaveZones.Zone.THERMAL && zone != CaveZones.Zone.MEGA) {
            boolean red = surfaceBiome == BiomeKind.BADLANDS || surfaceBiome == BiomeKind.WOODED_BADLANDS
                || surfaceBiome == BiomeKind.BRYCE_HOODOOS;
            if (red) {
                int band = Math.floorMod(y, 9);
                if (band <= 1) return Blocks.DYED_TERRACOTTA.orange().defaultBlockState();
                if (band == 2) return Blocks.TERRACOTTA.defaultBlockState();
                return pick < 0.72 ? Blocks.RED_SANDSTONE.defaultBlockState() : Blocks.PACKED_MUD.defaultBlockState();
            }
            if (pick < 0.62) return Blocks.SANDSTONE.defaultBlockState();
            if (pick < 0.84) return Blocks.SMOOTH_SANDSTONE.defaultBlockState();
            return Blocks.TERRACOTTA.defaultBlockState();
        }
        return switch (zone) {
            case DRY -> {
                if (ceiling && flora > 0.05 && pick < 0.42) yield Blocks.DRIPSTONE_BLOCK.defaultBlockState();
                if (floor && pick < 0.36) yield (deep ? Blocks.COBBLED_DEEPSLATE : Blocks.COBBLESTONE).defaultBlockState();
                if (flora > 0.22 && pick < 0.56) yield Blocks.CALCITE.defaultBlockState();
                yield pick >= config.dryOreKeep() && pick < config.dryOreKeep() + 0.32
                    ? Blocks.DRIPSTONE_BLOCK.defaultBlockState() : old;
            }
            case WET -> {
                double lushBoost = surfaceStyle == CaveZones.SurfaceCaveStyle.LUSH ? 0.18 : 0.0;
                if (wetnessFactor != 1.0) {
                    lushBoost += Math.clamp((wetnessFactor - 1.0) * 0.16, -0.22, 0.28);
                }
                if (floor && flora > (0.05 - lushBoost) && pick < 0.66 + lushBoost * 0.6) {
                    yield (flora < 0.20 ? Blocks.CLAY : Blocks.MOSS_BLOCK).defaultBlockState();
                }
                if (ceiling && flora > (0.14 - lushBoost) && pick < 0.52 + lushBoost * 0.6) {
                    yield Blocks.MOSS_BLOCK.defaultBlockState();
                }
                if (flora > 0.20 && pick < 0.34) yield Blocks.CALCITE.defaultBlockState();
                yield old;
            }
            case GLACIAL -> {
                if (floor && flora > -0.15) {
                    yield (pick < 0.58 ? Blocks.PACKED_ICE : pick < 0.80 ? Blocks.SNOW_BLOCK : Blocks.BLUE_ICE).defaultBlockState();
                }
                if (flora > 0.12 && pick < 0.38) {
                    yield (pick < 0.22 ? Blocks.CALCITE : Blocks.PACKED_ICE).defaultBlockState();
                }
                yield old;
            }
            case RICH -> {
                long vein = oreVeinHit(seed ^ 0x71c40L, x, y, z, config.richOre() * 2.1, 1.05, 1.72);
                if (vein != 0L) {
                    StrataOreBlocks.Ore ore = switch ((int) (vein & 3)) {
                        case 0 -> StrataOreBlocks.Ore.IRON;
                        case 1 -> StrataOreBlocks.Ore.GOLD;
                        case 2 -> StrataOreBlocks.Ore.COPPER;
                        default -> StrataOreBlocks.Ore.LAPIS;
                    };
                    yield StrataOreBlocks.forHost(old, ore, y);
                }
                if (deep && flora > 0.55 && pick > 0.92) yield Blocks.AMETHYST_BLOCK.defaultBlockState();
                yield old;
            }
            case THERMAL -> {
                long vein = oreVeinHit(seed ^ 0x4e4a1L, x, y, z, config.thermalOre() * 2.0, 1.05, 1.65);
                if (vein != 0L) {
                    yield StrataOreBlocks.forHost(old, (vein & 1) == 0 ? StrataOreBlocks.Ore.REDSTONE : StrataOreBlocks.Ore.COPPER, y);
                }
                if (flora > 0.08) {
                    yield (floor && pick < 0.45 ? Blocks.CALCITE
                        : pick < 0.68 ? Blocks.TUFF : Blocks.BASALT).defaultBlockState();
                }
                yield old;
            }
            case MEGA -> {
                if (oreVeinHit(seed ^ 0x3e6a1L, x, y, z, config.megaDiamond() * 1.65, 0.90, 1.35) != 0L) {
                    yield StrataOreBlocks.forHost(old, StrataOreBlocks.Ore.DIAMOND, y);
                }
                if (oreVeinHit(seed ^ 0x3e6a2L, x, y, z, config.megaGold() * 1.55, 1.05, 1.65) != 0L) {
                    yield StrataOreBlocks.forHost(old, StrataOreBlocks.Ore.GOLD, y);
                }
                yield old;
            }
            case NEUTRAL -> {
                if (ceiling && flora > 0.30 && pick < 0.28) yield Blocks.DRIPSTONE_BLOCK.defaultBlockState();
                if (floor && flora < -0.25 && pick < 0.26) yield (deep ? Blocks.COBBLED_DEEPSLATE : Blocks.COBBLESTONE).defaultBlockState();
                yield old;
            }
        };
    }

    /**
     * Organic 3D warped cell hash for wall/floor stone & moss patches (replaces boxy 2x4x2 / 4x4x4 grids).
     */
    private static long organicPatch(long seed, int x, int y, int z, boolean mega) {
        int scale = mega ? 4 : 3;
        int wx = x + warpDelta(seed ^ 0x11a5bL, y, z);
        int wy = y + warpDelta(seed ^ 0x22c7dL, x, z);
        int wz = z + warpDelta(seed ^ 0x33e9fL, x, y);
        return hash(seed, Math.floorDiv(wx, scale), Math.floorDiv(wy, scale), Math.floorDiv(wz, scale));
    }

    private static int warpDelta(long seed, int a, int b) {
        long h = mix(seed ^ (a >> 1) * 0x9e3779b97f4a7c15L ^ (b >> 1) * 0xbf58476d1ce4e5b9L);
        return (int) ((h & 3L) - 1L);
    }

    /**
     * Vanilla-like 3D irregular ellipsoidal ore vein inside a 4x4x4 cell.
     * Returns non-zero vein seed when (x, y, z) lies inside the organic ore cluster, or 0L otherwise.
     */
    private static long oreVeinHit(long seed, int x, int y, int z, double cellChance, double minRadius, double maxRadius) {
        if (cellChance <= 0.0001) return 0L;
        int gx = x >> 2;
        int gy = y >> 2;
        int gz = z >> 2;
        long bits = hash(seed, gx, gy, gz);
        if (unit(bits) >= Math.min(0.85, cellChance)) return 0L;
        double cx = (gx << 2) + 0.8 + 2.4 * unit(mix(bits + 1));
        double cy = (gy << 2) + 0.8 + 2.4 * unit(mix(bits + 2));
        double cz = (gz << 2) + 0.8 + 2.4 * unit(mix(bits + 3));
        double rx = minRadius + (maxRadius - minRadius) * unit(mix(bits + 4));
        double ry = minRadius + (maxRadius - minRadius) * 0.85 * unit(mix(bits + 5));
        double rz = minRadius + (maxRadius - minRadius) * unit(mix(bits + 6));
        double dx = (x - cx) / rx;
        double dy = (y - cy) / ry;
        double dz = (z - cz) / rz;
        // Per-block edge jitter breaks smooth ellipsoids into jagged, vanilla-like ore veins (2-6 blocks).
        double edgeJitter = 0.72 + 0.42 * unit(hash(seed ^ 0x44f1L, x, y, z));
        return (dx * dx + dy * dy + dz * dz) <= edgeJitter ? (bits == 0L ? 1L : bits) : 0L;
    }

    private static boolean rock(BlockState block) {
        return block.is(BlockTags.BASE_STONE_OVERWORLD) || block.is(Blocks.COBBLESTONE) ||
            block.is(Blocks.BASALT) || block.is(Blocks.BLACKSTONE) || block.is(Blocks.OBSIDIAN) ||
            block.is(Blocks.MAGMA_BLOCK) || block.is(Blocks.COBBLED_DEEPSLATE) ||
            block.is(Blocks.DRIPSTONE_BLOCK) || block.is(Blocks.CALCITE) || block.is(Blocks.TUFF);
    }

    private static void lichen(ChunkAccess chunk, BlockPos pos, Direction face) {
        BlockState existing = chunk.getBlockState(pos);
        if (!existing.isAir() && !existing.is(Blocks.GLOW_LICHEN)) return;
        BlockPos supportPos = pos.relative(face);
        if (!rock(chunk.getBlockState(supportPos))) return;
        BlockState lichen = existing.isAir() ? Blocks.GLOW_LICHEN.defaultBlockState() : existing;
        chunk.setBlockState(pos, lichen.setValue(GlowLichenBlock.getFaceProperty(face), true), 0);
    }

    private static int index(int x, int z) {
        return (z + 1) * GRID + x + 1;
    }

    private static long hash(long seed, int x, int y, int z) {
        return mix(seed ^ x * 0xac0d8c665L ^ y * 0xb69bc03b69785c1bL ^ z * 0xc2b2ae3d27d4eb4fL);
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
