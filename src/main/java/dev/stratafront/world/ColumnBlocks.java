package dev.stratafront.world;

import dev.stratafront.terrain.BiomeKind;
import dev.stratafront.terrain.Rock;
import dev.stratafront.terrain.CaveEntrances;
import java.util.List;
import java.util.BitSet;
import dev.stratafront.terrain.TerrainEngine;
import dev.stratafront.terrain.TectonicCaveGenerator;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.GlowLichenBlock;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.PointedDripstoneBlock;
import net.minecraft.core.Direction;

import static dev.stratafront.terrain.WorldOption.*;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.Fluids;

public final class ColumnBlocks {
    private static final BlockState AIR = Blocks.AIR.defaultBlockState();
    private static final BlockState WATER = Blocks.WATER.defaultBlockState();
    private static final BlockState RIVER_SOURCE = WATER.setValue(RiverWater.GENERATED, true);
    private static final BlockState[] SLOPED_RIVER = new BlockState[8];
    private static final BlockState FALLING_WATER = Fluids.WATER.getFlowing(8, true).createLegacyBlock();
    private static final BlockState SPILLING_WATER = Fluids.WATER.getFlowing(7, false).createLegacyBlock();
    private static final BlockState BEDROCK = Blocks.BEDROCK.defaultBlockState();
    private static final BlockState[] ROCK = new BlockState[Rock.values().length];

    static {
        SLOPED_RIVER[0] = RIVER_SOURCE;
        for (int level = 1; level <= 7; level++) {
            SLOPED_RIVER[level] = Fluids.WATER.getFlowing(8 - level, false).createLegacyBlock()
                .setValue(RiverWater.GENERATED, true)
                .setValue(CaveLiquids.STATIC, true);
        }
        for (Rock rock : Rock.values()) {
            ROCK[rock.ordinal()] = switch (rock.name()) {
                case "ANDESITE" -> Blocks.ANDESITE.defaultBlockState();
                case "DIORITE" -> Blocks.DIORITE.defaultBlockState();
                case "GRANITE" -> Blocks.GRANITE.defaultBlockState();
                case "TUFF" -> Blocks.TUFF.defaultBlockState();
                case "CALCITE" -> Blocks.CALCITE.defaultBlockState();
                case "TERRACOTTA" -> Blocks.TERRACOTTA.defaultBlockState();
                case "SANDSTONE" -> Blocks.SANDSTONE.defaultBlockState();
                case "RED_SANDSTONE" -> Blocks.RED_SANDSTONE.defaultBlockState();
                case "COBBLESTONE" -> Blocks.COBBLESTONE.defaultBlockState();
                case "DEEPSLATE" -> Blocks.DEEPSLATE.defaultBlockState();
                default -> Blocks.STONE.defaultBlockState();
            };
        }
    }

    private final TerrainEngine terrain;
    private final long seed;
    private final int x;
    private final int z;
    private final TerrainEngine.Column column;
    private final int waterfallFoot;
    private final BlockState waterCap;
    private final BlockState surface;
    private final BlockState subsoil;
    private final int soilDepth;
    private final int bedrockThickness;
    private final TectonicCaveGenerator.Column tectonic;
    private final TectonicCaveGenerator.Interval entrance;
    private final BlockState caveHanging;
    private final boolean caveMoss;
    private final boolean glacialCave;
    private final double highOreChance;
    private final int highOreMinY;

    private int oreCellY = Integer.MIN_VALUE;
    private double oreHorizontal;
    private double oreCenterY;
    private BlockState ore;

    ColumnBlocks(TerrainEngine terrain, long seed, int x, int z, List<CaveEntrances.Passage> passages) {
        this(terrain, seed, x, z, passages, null);
    }

    ColumnBlocks(TerrainEngine terrain, long seed, int x, int z, List<CaveEntrances.Passage> passages,
                 TectonicCaveGenerator.ChunkCaves chunkCaves) {
        this.terrain = terrain;
        this.seed = seed;
        this.x = x;
        this.z = z;
        column = terrain.sample(x, z);
        int height = column.height();
        boolean submerged = column.waterLevel() > height;
        waterfallFoot = column.waterfall() ? Math.max(height + 1, column.waterLevel() - column.waterfallDrop()) :
            column.waterLevel();
        waterCap = column.waterfall() && suppliedByLip() ? SPILLING_WATER : slopedRiverCap();
        SurfaceLayer layer = computeSurfaceLayer(terrain, seed, column, x, z);
        surface = layer.surface();
        subsoil = layer.subsoil();
        soilDepth = layer.soilDepth();
        bedrockThickness = 1 + (int) (mix(seed ^ x * 8191L ^ z * 131071L) & 3);
        tectonic = terrain.caves().sample(x, z, column, chunkCaves);
        TectonicCaveGenerator.Interval opening = null;
        for (var passage : passages) {
            var sampled = passage.sample(x, z, column, terrain.bounds());
            if (sampled != null) {
                opening = opening == null ? sampled
                    : new TectonicCaveGenerator.Interval(Math.min(opening.bottom(), sampled.bottom()),
                        Math.max(opening.top(), sampled.top()));
            }
        }
        entrance = opening;
        var zoneSettings = terrain.settings().caves().zones();
        highOreChance = Math.clamp(terrain.settings().option(HIGH_ORE_CHANCE), 0, 4);
        highOreMinY = (int) Math.round(terrain.settings().option(HIGH_ORE_MIN_Y));
        glacialCave = zoneSettings.enabled()
            && column.temperature() <= zoneSettings.coldThreshold()
            && column.height() - terrain.bounds().seaLevel() >= zoneSettings.alpineRelief();
        if (column.underground().present()) {
            var river = column.underground();
            double moss = terrain.settings().option(CAVE_MOSS);
            caveMoss = moss > 0 && noise(seed ^ 0x765221L, x / 7.0, z / 7.0) + 1 < moss;
            if (canHangUnderRiverRoof(column, tectonic, entrance, river)) {
                long details = hash(seed ^ 0x9fe5adL, x, river.ceiling(), z);
                double pick = (unit(details) + 1) * 0.5;
                if (pick < 0.075 * terrain.settings().option(CAVE_LICHEN)) {
                    caveHanging = Blocks.GLOW_LICHEN.defaultBlockState().setValue(GlowLichenBlock.getFaceProperty(Direction.UP), true);
                } else if (pick > 1 - 0.075 * terrain.settings().option(CAVE_DRIPSTONE)) {
                    caveHanging = Blocks.POINTED_DRIPSTONE.defaultBlockState().setValue(PointedDripstoneBlock.TIP_DIRECTION, Direction.DOWN);
                } else {
                    caveHanging = AIR;
                }
            } else {
                caveHanging = AIR;
            }
        } else {
            caveHanging = AIR;
            caveMoss = false;
        }
    }

    boolean uniformDeepslate(int startY) {
        int endY = startY + 15;
        if (startY < terrain.bounds().minY() + bedrockThickness || endY >= terrain.deepslateBoundaryFor(column) - 7
            || endY >= column.height() - soilDepth || overlaps(entrance, startY, endY)) return false;
        var dome = tectonic.chamber();
        if (dome != null && dome.bottom() - 1 <= endY && dome.top() >= startY) return false;
        var river = column.underground();
        if (river.present() && river.bed() <= endY && river.ceiling() + 1 >= startY) return false;
        for (var fault : tectonic.faults()) {
            if (overlaps(fault, startY - 1, endY + 1)) return false;
        }
        return true;
    }

    private static boolean overlaps(TectonicCaveGenerator.Interval interval, int min, int max) {
        return interval != null && interval.bottom() <= max && interval.top() >= min;
    }

    BitSet caveAir(int min) {
        return buildCaveAir(tectonic, entrance, column.underground(), caveHanging.isAir(), min);
    }

    /** Lightweight border-column cave-air computation for CaveDecorator (skips soil, ore, waterfall math). */
    static BitSet caveAirOnly(TerrainEngine terrain, long seed, int x, int z,
                              List<CaveEntrances.Passage> passages, TectonicCaveGenerator.ChunkCaves chunkCaves, int min) {
        TerrainEngine.Column col = terrain.sample(x, z);
        TectonicCaveGenerator.Column tec = terrain.caves().sample(x, z, col, chunkCaves);
        TectonicCaveGenerator.Interval opening = null;
        for (int i = 0; i < passages.size(); i++) {
            var sampled = passages.get(i).sample(x, z, col, terrain.bounds());
            if (sampled != null) {
                opening = opening == null ? sampled
                    : new TectonicCaveGenerator.Interval(Math.min(opening.bottom(), sampled.bottom()),
                        Math.max(opening.top(), sampled.top()));
            }
        }
        boolean hangingAir = true;
        if (col.underground().present() && canHangUnderRiverRoof(col, tec, opening, col.underground())) {
            long details = hash(seed ^ 0x9fe5adL, x, col.underground().ceiling(), z);
            double pick = (unit(details) + 1) * 0.5;
            if (pick < 0.075 * terrain.settings().option(CAVE_LICHEN)
                || pick > 1 - 0.075 * terrain.settings().option(CAVE_DRIPSTONE)) {
                hangingAir = false;
            }
        }
        return buildCaveAir(tec, opening, col.underground(), hangingAir, min);
    }

    /** Ensures underground-river ceiling lichen/dripstone never floats at portals, daylight exits, or open caves above. */
    private static boolean canHangUnderRiverRoof(TerrainEngine.Column col,
                                                 TectonicCaveGenerator.Column tec,
                                                 TectonicCaveGenerator.Interval opening,
                                                 TerrainEngine.UndergroundRiver river) {
        int ceil = river.ceiling();
        if (ceil - river.water() < 3) return false;
        if (ceil + 2 > col.height()) return false;
        if (opening != null && (opening.contains(ceil) || opening.contains(ceil + 1))) return false;
        int aboveKind = tec.at(ceil + 1);
        return aboveKind != TectonicCaveGenerator.AIR
            && aboveKind != TectonicCaveGenerator.WATER
            && aboveKind != TectonicCaveGenerator.LAVA;
    }

    private static BitSet buildCaveAir(TectonicCaveGenerator.Column tectonic,
                                       TectonicCaveGenerator.Interval entrance,
                                       TerrainEngine.UndergroundRiver river,
                                       boolean hangingAir, int min) {
        var air = new BitSet();
        for (var interval : tectonic.faults()) {
            int from = interval.bottom();
            if (tectonic.wet()) from = Math.max(from, tectonic.lava() + 2);
            if (interval.water() != TerrainEngine.NO_WATER) from = Math.max(from, interval.water() + 1);
            if (interval.lava() != TerrainEngine.NO_WATER) from = Math.max(from, interval.lava() + 1);
            if (interval.pillar()) {
                for (int y = from; y <= interval.top(); y++) {
                    if (tectonic.at(y) == TectonicCaveGenerator.AIR) {
                        int bit = y - min;
                        if (bit >= 0) air.set(bit);
                    }
                }
            } else {
                setClamped(air, from - min, interval.top() - min + 1);
            }
        }
        var chamber = tectonic.chamber();
        if (chamber != null) {
            clearClamped(air, chamber.bottom() - min, chamber.top() - min + 1);
            int from = tectonic.wet() ? Math.max(chamber.bottom(), tectonic.lava() + 1) : chamber.bottom();
            if (tectonic.pillar()) {
                for (int y = from; y <= chamber.top(); y++) {
                    if (tectonic.at(y) == TectonicCaveGenerator.AIR) {
                        int bit = y - min;
                        if (bit >= 0) air.set(bit);
                    }
                }
            } else {
                setClamped(air, from - min, chamber.top() - min + 1);
            }
        }
        if (entrance != null) setClamped(air, entrance.bottom() - min, entrance.top() - min + 1);
        if (river.present() && river.ceiling() > river.water()) {
            setClamped(air, river.water() + 1 - min, river.ceiling() - min + (hangingAir ? 1 : 0));
        }
        return air;
    }

    private static void setClamped(BitSet bits, int from, int to) {
        int start = Math.max(0, from);
        if (to > start) bits.set(start, to);
    }

    private static void clearClamped(BitSet bits, int from, int to) {
        int start = Math.max(0, from);
        if (to > start) bits.clear(start, to);
    }

    boolean nearMegacavern(int y) {
        var dome = tectonic.chamber();
        return dome != null && y >= dome.bottom() - 2 && y <= dome.top() + 2;
    }

    TerrainEngine.Column terrainColumn() {
        return column;
    }

    TectonicCaveGenerator.Column tectonic() {
        return tectonic;
    }

    boolean isGlacialCave() {
        return glacialCave;
    }

    BlockState rockAt(int y) {
        return bedrockMaterial(y);
    }

    BlockState surfaceBlock() {
        return surface;
    }

    BlockState subsoilBlock() {
        return subsoil;
    }

    int soilDepthBlocks() {
        return soilDepth;
    }

    boolean isFullWaterCap() {
        return waterCap.is(Blocks.WATER) && waterCap.getValue(LiquidBlock.LEVEL) == 0;
    }

    private BlockState slopedRiverCap() {
        if (!column.river() || column.waterfall() || column.lake()
            || column.waterLevel() <= TerrainEngine.SEA_LEVEL
            || column.lakeInfluence() >= 0.08
            || column.biome() == BiomeKind.FROZEN_RIVER) {
            return waterSource();
        }
        double frac = Math.clamp(column.hydraulicHead() - column.waterLevel(), 0.0, 0.999999);
        int step = Math.clamp((int) Math.floor((1.0 - frac) * 8.0), 0, 7);
        return SLOPED_RIVER[step];
    }

    int top() {
        return Math.max(column.waterLevel(), column.height());
    }

    BlockState at(int y) {
        int depth = column.height() - y;
        if (depth < 0) {
            if (y > column.waterLevel()) return AIR;
            if (y == column.waterLevel()) return waterCap;
            return y >= waterfallFoot ? FALLING_WATER : waterSource();
        }
        if (y < terrain.bounds().minY() + bedrockThickness) return BEDROCK;
        TerrainEngine.UndergroundRiver river = column.underground();
        if (river.present() && y > river.bed() && y <= river.ceiling()) {
            if (y <= river.water()) {
                if (y < river.water() && river.waterfallDrop() > 0 && y > river.water() - river.waterfallDrop()) {
                    return FALLING_WATER;
                }
                return RIVER_SOURCE;
            }
            return y == river.ceiling() && y - river.water() >= 3 ? caveHanging : AIR;
        }
        if (entrance != null && entrance.contains(y)) return AIR;
        if (river.present() && caveMoss && (y == river.bed() || y == river.ceiling() + 1)) {
            return Blocks.MOSSY_COBBLESTONE.defaultBlockState();
        }
        switch (tectonic.at(y)) {
            case TectonicCaveGenerator.AIR: return AIR;
            case TectonicCaveGenerator.WATER:
                return (glacialCave || tectonic.hasKind(TectonicCaveGenerator.KIND_GLACIAL)) && y == tectonic.waterSurfaceAt(y)
                    ? Blocks.ICE.defaultBlockState() : CaveLiquids.water();
            case TectonicCaveGenerator.GLACIAL_PILLAR:
                return (organicCell(seed ^ 0x1ce11L, x, y, z, 2) & 3) <= 1
                    ? Blocks.BLUE_ICE.defaultBlockState() : Blocks.PACKED_ICE.defaultBlockState();
            case TectonicCaveGenerator.GLACIAL_CRUST: {
                long bits = organicCell(seed ^ 0x1ce77L, x, y, z, 2);
                int pick = (int) (bits & 15);
                if (pick < 7) return Blocks.PACKED_ICE.defaultBlockState();
                if (pick < 11) return Blocks.BLUE_ICE.defaultBlockState();
                if (pick < 14) return Blocks.SNOW_BLOCK.defaultBlockState();
                return Blocks.CALCITE.defaultBlockState();
            }
            case TectonicCaveGenerator.SPELEOTHEM:
                if (glacialCave) {
                    return (organicCell(seed ^ 0x1ce22L, x, y, z, 2) & 3) == 0
                        ? Blocks.BLUE_ICE.defaultBlockState() : Blocks.PACKED_ICE.defaultBlockState();
                }
                return switch ((int) (organicCell(seed ^ 0x51e7L, x, y, z, 3) & 7)) {
                    case 0, 1, 2 -> Blocks.DRIPSTONE_BLOCK.defaultBlockState();
                    case 3, 4 -> Blocks.CALCITE.defaultBlockState();
                    default -> Blocks.TUFF.defaultBlockState();
                };
            case TectonicCaveGenerator.TUBE_WALL: {
                long bits = organicCell(seed ^ 0x4a7aL, x, y, z, 2);
                if ((bits & 31) == 0 && y < TerrainEngine.SEA_LEVEL - 10) return Blocks.MAGMA_BLOCK.defaultBlockState();
                return switch ((int) (bits & 7)) {
                    case 0, 1, 2 -> Blocks.BASALT.defaultBlockState();
                    case 3, 4 -> Blocks.BLACKSTONE.defaultBlockState();
                    case 5 -> Blocks.SMOOTH_BASALT.defaultBlockState();
                    default -> Blocks.TUFF.defaultBlockState();
                };
            }
            case TectonicCaveGenerator.MANTLE_CRUST: {
                long bits = organicCell(seed ^ 0x9a17eL, x, y, z, 2);
                int pick = (int) (bits & 63);
                if (pick < 26) return Blocks.MAGMA_BLOCK.defaultBlockState();
                if (pick < 40) return Blocks.BLACKSTONE.defaultBlockState();
                if (pick < 52) return Blocks.BASALT.defaultBlockState();
                if (pick < 59) return Blocks.OBSIDIAN.defaultBlockState();
                if (pick < 62) return Blocks.CRYING_OBSIDIAN.defaultBlockState();
                return Blocks.GILDED_BLACKSTONE.defaultBlockState();
            }
            case TectonicCaveGenerator.LAVA: return CaveLiquids.lava();
            case TectonicCaveGenerator.PILLAR: return (organicCell(seed ^ 0x71a2L, x, y, z, 3) & 7) < 5
                ? Blocks.BASALT.defaultBlockState() : Blocks.BLACKSTONE.defaultBlockState();
            case TectonicCaveGenerator.CRUST: return switch ((int) (organicCell(seed ^ 0x91c3L, x, y, z, 3) & 3)) {
                case 0 -> Blocks.OBSIDIAN.defaultBlockState();
                case 1 -> Blocks.BASALT.defaultBlockState();
                default -> Blocks.MAGMA_BLOCK.defaultBlockState();
            };
            default: break;
        }
        if (depth == 0) return surface;
        if (depth <= soilDepth) {
            // Keep overhanging cave-river arch undersides carved from solid bedrock rather than exposed floating dirt.
            if (column.underground().present() && y <= column.underground().ceiling() + 2) {
                return bedrockMaterial(y);
            }
            return subsoil;
        }
        BlockState host = bedrockMaterial(y);
        BlockState deposit = highOreChance > 0.01 && y >= highOreMinY ? highOre(y, host) : null;
        return deposit != null ? deposit : host;
    }

    private BlockState waterSource() {
        return column.river() ? RIVER_SOURCE : WATER;
    }

    int waterfallFoot() {
        return waterfallFoot;
    }

    private boolean suppliedByLip() {
        double flowX = column.waterfallX();
        double flowZ = column.waterfallZ();
        if (Math.abs(flowX) > 0.35 && isCrest(terrain.sample(x - (int) Math.signum(flowX), z))) return true;
        return Math.abs(flowZ) > 0.35 && isCrest(terrain.sample(x, z - (int) Math.signum(flowZ)));
    }

    private boolean isCrest(TerrainEngine.Column neighbor) {
        return !neighbor.waterfall() && neighbor.waterLevel() == column.waterLevel() &&
            neighbor.height() < neighbor.waterLevel();
    }

    private BlockState bedrockMaterial(int y) {
        return bedrockMaterial(terrain, x, y, z, column);
    }

    private static BlockState bedrockMaterial(TerrainEngine terrain, int x, int y, int z, TerrainEngine.Column column) {
        BiomeKind kind = column.biome();
        int depth = column.height() - y;
        if (depth >= 0 && depth <= 56 && y >= TerrainEngine.SEA_LEVEL - 12) {
            if (kind == BiomeKind.WHITE_CLIFFS) {
                int band = Math.floorMod(y + (int) Math.round(column.strataOffset() * 0.25), 14);
                if (band == 0) return Blocks.TUFF.defaultBlockState();
                return (band % 3 == 0) ? Blocks.DIORITE.defaultBlockState() : Blocks.CALCITE.defaultBlockState();
            }
            if (kind == BiomeKind.BRYCE_HOODOOS) {
                int band = Math.floorMod(y + (int) Math.round(column.strataOffset() * 0.18), 15);
                return switch (band) {
                    case 0, 1 -> Blocks.DYED_TERRACOTTA.red().defaultBlockState();
                    case 2, 3, 4 -> Blocks.DYED_TERRACOTTA.orange().defaultBlockState();
                    case 5 -> Blocks.DYED_TERRACOTTA.white().defaultBlockState();
                    case 6, 7 -> Blocks.PACKED_MUD.defaultBlockState();
                    case 8, 9 -> Blocks.DYED_TERRACOTTA.yellow().defaultBlockState();
                    case 10, 11 -> Blocks.TERRACOTTA.defaultBlockState();
                    default -> Blocks.RED_SANDSTONE.defaultBlockState();
                };
            }
            if (kind == BiomeKind.TSINGY_SPIRES && depth <= 28) {
                int band = Math.floorMod(y + (x ^ z & 3), 9);
                return band <= 4 ? Blocks.TUFF.defaultBlockState()
                    : (band <= 7 ? Blocks.STONE.defaultBlockState() : Blocks.CALCITE.defaultBlockState());
            }
            if (kind == BiomeKind.YOSEMITE_VALLEY && column.slope() > 0.34) {
                int band = Math.floorMod(y >> 2, 7);
                return switch (band) {
                    case 0, 1 -> Blocks.GRANITE.defaultBlockState();
                    case 2, 3 -> Blocks.ANDESITE.defaultBlockState();
                    case 4 -> Blocks.DIORITE.defaultBlockState();
                    default -> Blocks.STONE.defaultBlockState();
                };
            }
            if (kind == BiomeKind.SEA_CLIFFS) {
                boolean warmDry = column.temperature() > 0.42 && column.humidity() < -0.05;
                int band = Math.floorMod(y + (int) Math.round(column.strataOffset() * 0.2), 11);
                if (warmDry) {
                    return switch (band) {
                        case 0, 1 -> Blocks.PACKED_MUD.defaultBlockState();
                        case 2 -> Blocks.TERRACOTTA.defaultBlockState();
                        case 3, 4 -> Blocks.SMOOTH_SANDSTONE.defaultBlockState();
                        default -> Blocks.SANDSTONE.defaultBlockState();
                    };
                }
                return switch (band) {
                    case 0, 1 -> Blocks.TUFF.defaultBlockState();
                    case 2, 3, 4 -> Blocks.ANDESITE.defaultBlockState();
                    default -> Blocks.STONE.defaultBlockState();
                };
            }
        }
        return ROCK[terrain.rock(x, y, z, column).ordinal()];
    }

    public record SurfaceLayer(BlockState surface, BlockState subsoil, int soilDepth) {}

    /**
     * Deterministic multi-octave dithered surface grading:
     * grass/biome soil -> non-spreading earth (rooted/coarse dirt) -> gravel -> scree/cobble -> mountain bedrock,
     * with overlapping mixed bands (A / A+B / B / B+C / C) so several materials naturally interleave along slopes.
     */
    public static SurfaceLayer computeSurfaceLayer(TerrainEngine terrain, long seed, TerrainEngine.Column column, int x, int z) {
        double patches = noise(seed ^ 0x13d09L, x / 43.0, z / 43.0);
        int height = column.height();
        boolean submerged = column.waterLevel() > height;
        double grains = noise(seed ^ 0xabba77L, x / 11.0, z / 11.0);
        double blendPatch = noise(seed ^ 0x5c3a91L, x / 6.5, z / 6.5);
        double dither = unit(hash(seed ^ 0x29f4d7L, x, 0, z));
        double pick = unit01(hash(seed ^ 0x61a3f5L, x, 0, z));
        double edges = Math.min(3, terrain.settings().natural().shorelineBlend());
        double transition = patches * (0.25 + 0.25 * edges) + grains * 0.12 * edges;
        double outcrop = column.weatheredSlope() + 0.14 * patches + 0.08 * grains;
        boolean cliff = outcrop > 0.72 && height > TerrainEngine.SEA_LEVEL + 16;
        double dryness = column.dryLandscape() + transition * (0.10 + 0.22 * column.ecotone());
        String biome = column.biome().id();

        double coherent = 0.5 + 0.34 * noise(seed ^ 0x5ea8edL, x / 14.0, z / 14.0)
            + 0.16 * noise(seed ^ 0x91e7aL, x / 5.5, z / 5.5);

        if (column.waterfall() && submerged) {
            BlockState rock = bedrockMaterial(terrain, x, height, z, column);
            return new SurfaceLayer(rock, rock, 0);
        }
        if (column.lake() || column.lakeShoreline() + transition * 0.30 > 0.24 ||
            column.riverInfluence() > 0.20 && submerged) {
            double silt = transition + column.humidity() * 0.26 + column.deposition() * 0.31 - outcrop * 0.34
                + blendPatch * 0.14 + (coherent - 0.5) * 0.22;
            int depth = submerged ? column.waterLevel() - height : 0;
            BlockState surf;
            if (silt > 0.30 && depth < 4) {
                surf = Blocks.MUD.defaultBlockState();
            } else if (silt > 0.16 && depth < 4) {
                double t = (silt - 0.16) / 0.14;
                surf = (coherent + dither * 0.04 < t ? Blocks.MUD : Blocks.CLAY).defaultBlockState();
            } else if (silt > -0.02) {
                surf = Blocks.CLAY.defaultBlockState();
            } else if (silt > -0.18) {
                double t = (silt + 0.18) / 0.16;
                BlockState edge = (depth > 6 || outcrop > 0.44) ? Blocks.GRAVEL.defaultBlockState() : Blocks.SAND.defaultBlockState();
                double c = coherent + dither * 0.04;
                surf = c < t * 0.85 ? Blocks.CLAY.defaultBlockState()
                    : (c < t * 0.85 + 0.35 ? Blocks.GRAVEL.defaultBlockState() : edge);
            } else if (silt < -0.44 || depth > 8 || outcrop > 0.52) {
                surf = Blocks.GRAVEL.defaultBlockState();
            } else if (silt < -0.28 || depth > 6 || outcrop > 0.42) {
                double t = Math.clamp((-0.28 - silt) / 0.16, 0.0, 1.0);
                surf = (coherent + dither * 0.04 < 0.30 + t * 0.55 ? Blocks.GRAVEL : Blocks.SAND).defaultBlockState();
            } else {
                surf = Blocks.SAND.defaultBlockState();
            }
            BlockState sub = surf.is(Blocks.SAND) ? Blocks.SANDSTONE.defaultBlockState() : surf;
            return new SurfaceLayer(surf, sub, 1 + (int) (column.deposition() * 3));
        }
        if (submerged) {
            // Smooth, coherent marine sediment bands: Sand <-> Gravel bars <-> soft Clay lenses (zero per-block TV static!)
            double depthFactor = Math.max(0, TerrainEngine.SEA_LEVEL - height - 12) / 46.0;
            double sand = transition - depthFactor + blendPatch * 0.16 + (coherent - 0.5) * 0.24;
            double c = coherent + dither * 0.035;
            BlockState surf;
            if (sand > 0.02) {
                surf = Blocks.SAND.defaultBlockState();
            } else if (sand > -0.26) {
                double t = (0.02 - sand) / 0.28; // 0 = sand outer edge, 1 = gravel/clay interior
                if (c > t * 0.92) {
                    surf = Blocks.SAND.defaultBlockState();
                } else if (t > 0.64 && grains + blendPatch * 0.45 > 0.36) {
                    surf = Blocks.CLAY.defaultBlockState();
                } else {
                    surf = Blocks.GRAVEL.defaultBlockState();
                }
            } else if (sand > -0.58) {
                double clayDrive = grains * 0.48 + blendPatch * 0.42 + (coherent - 0.5) * 0.22;
                if (clayDrive > 0.26) {
                    surf = Blocks.CLAY.defaultBlockState();
                } else if (clayDrive > 0.10) {
                    double ct = (clayDrive - 0.10) / 0.16;
                    surf = (c < ct * 0.85 ? Blocks.CLAY : Blocks.GRAVEL).defaultBlockState();
                } else {
                    surf = Blocks.GRAVEL.defaultBlockState();
                }
            } else {
                double clayDrive = grains * 0.46 + blendPatch * 0.40 + (coherent - 0.5) * 0.18;
                if (column.slope() > 0.34 && c < 0.45) {
                    surf = (grains > 0.0 ? Blocks.ANDESITE : Blocks.STONE).defaultBlockState();
                } else if (clayDrive > 0.30) {
                    surf = Blocks.CLAY.defaultBlockState();
                } else {
                    surf = Blocks.GRAVEL.defaultBlockState();
                }
            }
            BlockState sub = surf.is(Blocks.SAND) ? Blocks.SANDSTONE.defaultBlockState() : surf;
            return new SurfaceLayer(surf, sub, 2);
        }
        BiomeKind kind = column.biome();
        if (kind == BiomeKind.DESERT_OASIS && !submerged) {
            BlockState oasisSurf = (grains > 0.25 ? Blocks.MOSS_BLOCK : Blocks.GRASS_BLOCK).defaultBlockState();
            return new SurfaceLayer(oasisSurf, Blocks.DIRT.defaultBlockState(), 3);
        }
        if (kind == BiomeKind.WHITE_CLIFFS) {
            BlockState rock = bedrockMaterial(terrain, x, height, z, column);
            if (height <= TerrainEngine.SEA_LEVEL + 4) {
                BlockState shore = coherent > 0.48 ? Blocks.SAND.defaultBlockState()
                    : (coherent > 0.24 ? Blocks.GRAVEL.defaultBlockState() : Blocks.CALCITE.defaultBlockState());
                return new SurfaceLayer(shore, rock, 1);
            }
            if (column.slope() > 0.30 || height < TerrainEngine.SEA_LEVEL + 10) {
                return new SurfaceLayer(rock, bedrockMaterial(terrain, x, height - 1, z, column), 0);
            }
            BlockState cap = (grains + 0.35 * blendPatch > 0.05 ? Blocks.MOSS_BLOCK : Blocks.GRASS_BLOCK).defaultBlockState();
            return new SurfaceLayer(cap, Blocks.CALCITE.defaultBlockState(), 2);
        }
        if (kind == BiomeKind.SEA_CLIFFS) {
            BlockState rock = bedrockMaterial(terrain, x, height, z, column);
            if (height <= TerrainEngine.SEA_LEVEL + 4) {
                BlockState shore = coherent > 0.56 ? Blocks.SAND.defaultBlockState()
                    : (coherent > 0.26 ? Blocks.GRAVEL.defaultBlockState() : Blocks.COBBLESTONE.defaultBlockState());
                return new SurfaceLayer(shore, rock, 1);
            }
            if (column.slope() > 0.26 || height < TerrainEngine.SEA_LEVEL + 10) {
                return new SurfaceLayer(rock, bedrockMaterial(terrain, x, height - 1, z, column), 0);
            }
            BlockState cap = column.temperature() > 0.45 && column.humidity() < -0.10
                ? (grains > 0.2 ? Blocks.SAND : Blocks.PACKED_MUD).defaultBlockState()
                : Blocks.GRASS_BLOCK.defaultBlockState();
            return new SurfaceLayer(cap, rock, 2);
        }
        if (kind == BiomeKind.BRYCE_HOODOOS) {
            BlockState strata = bedrockMaterial(terrain, x, height, z, column);
            if (column.slope() < 0.24 && grains > 0.32) {
                return new SurfaceLayer(Blocks.RED_SAND.defaultBlockState(), strata, 1);
            }
            return new SurfaceLayer(strata, bedrockMaterial(terrain, x, height - 1, z, column), 0);
        }
        if (kind == BiomeKind.TSINGY_SPIRES) {
            if (column.slope() > 0.42 || height > TerrainEngine.SEA_LEVEL + 48 && blendPatch > 0.12) {
                BlockState needle = bedrockMaterial(terrain, x, height, z, column);
                return new SurfaceLayer(needle, bedrockMaterial(terrain, x, height - 1, z, column), 0);
            }
            BlockState floor = (grains > 0.1 ? Blocks.MOSS_BLOCK : Blocks.GRASS_BLOCK).defaultBlockState();
            return new SurfaceLayer(floor, Blocks.DIRT.defaultBlockState(), 2);
        }
        if (kind == BiomeKind.SHIELD && column.slope() <= 0.42) {
            if (patches + 0.4 * blendPatch > 0.48) {
                BlockState exposed = (grains > 0.15 ? Blocks.ANDESITE : Blocks.STONE).defaultBlockState();
                return new SurfaceLayer(exposed, Blocks.STONE.defaultBlockState(), 0);
            }
            BlockState soil = grains > 0.18 ? Blocks.PODZOL.defaultBlockState()
                : (blendPatch < -0.35 ? Blocks.MOSS_BLOCK.defaultBlockState() : Blocks.GRASS_BLOCK.defaultBlockState());
            return new SurfaceLayer(soil, Blocks.DIRT.defaultBlockState(), 3);
        }
        if (kind == BiomeKind.YOSEMITE_VALLEY && column.slope() > 0.34) {
            BlockState mono = bedrockMaterial(terrain, x, height, z, column);
            return new SurfaceLayer(mono, bedrockMaterial(terrain, x, height - 1, z, column), 0);
        }
        if (kind == BiomeKind.BEACH || (height <= TerrainEngine.SEA_LEVEL + 8 && dryness <= 0.62
            && kind != BiomeKind.STONY_SHORE && kind != BiomeKind.SEA_CLIFFS && kind != BiomeKind.WHITE_CLIFFS
            && kind != BiomeKind.SWAMP && kind != BiomeKind.MANGROVE_SWAMP && kind != BiomeKind.DESERT_OASIS)) {
            // Smooth, coherent coastal beach transition (sweeping sand -> coarse/rooted dirt collar -> grass, zero sawtooth static!)
            double shoreHeight = Math.max(0.0, (height - TerrainEngine.SEA_LEVEL) / 6.5);
            double beachDrive = (kind == BiomeKind.BEACH ? 0.92 : 0.62) - shoreHeight * 0.64
                + (coherent - 0.5) * 0.30 + transition * 0.16 + column.deposition() * 0.12 + dither * 0.025;
            if (beachDrive > 0.52) {
                return new SurfaceLayer(Blocks.SAND.defaultBlockState(), Blocks.SANDSTONE.defaultBlockState(), 3 + (int) (patches * 2));
            }
            if (beachDrive > 0.32) {
                BlockState collar = (grains + blendPatch * 0.4 > 0.25)
                    ? Blocks.ROOTED_DIRT.defaultBlockState()
                    : Blocks.COARSE_DIRT.defaultBlockState();
                return new SurfaceLayer(collar, Blocks.DIRT.defaultBlockState(), 2);
            }
            if (beachDrive > 0.22) {
                return new SurfaceLayer(
                    coherent > 0.55 ? Blocks.COARSE_DIRT.defaultBlockState() : Blocks.GRASS_BLOCK.defaultBlockState(),
                    Blocks.DIRT.defaultBlockState(), 3);
            }
        }
        if (dryness > 0.62) {
            boolean redAllowed = kind == BiomeKind.BADLANDS || kind == BiomeKind.WOODED_BADLANDS
                || kind == BiomeKind.BRYCE_HOODOOS || (kind == BiomeKind.DESERT && height > TerrainEngine.SEA_LEVEL + 18);
            boolean red = redAllowed && column.redSediments() + transition * 0.22 > 0.56;
            BlockState surf = (red ? Blocks.RED_SAND : Blocks.SAND).defaultBlockState();
            BlockState sub = (red ? Blocks.RED_SANDSTONE : Blocks.SANDSTONE).defaultBlockState();
            return new SurfaceLayer(surf, sub, 3 + (int) (patches * 2));
        }

        SurfaceLayer slopeLayer = computeSlopeBlendedLayer(
            terrain, column, x, z, height, biome, patches, grains, blendPatch, dither, pick, transition, outcrop, cliff, dryness);

        double snowLine = terrain.settings().option(SNOW_LINE_Y) + column.temperature() * 470 + patches * 87;
        double snowOver = height - snowLine;
        if (snowOver > -10.0) {
            double snowAlt = Math.clamp((snowOver + 10.0) / 28.0, 0.0, 1.0);
            double snowSlope = Math.clamp((0.76 - outcrop) / 0.28, 0.0, 1.0);
            double snowChance = snowAlt * snowSlope + 0.14 * blendPatch + 0.10 * dither;
            if (snowChance > 0.52) {
                return new SurfaceLayer(Blocks.SNOW_BLOCK.defaultBlockState(), bedrockMaterial(terrain, x, height - 1, z, column), 0);
            }
        }
        return slopeLayer;
    }

    private static SurfaceLayer computeSlopeBlendedLayer(TerrainEngine terrain, TerrainEngine.Column column,
                                                         int x, int z, int height, String biome,
                                                         double patches, double grains, double blendPatch,
                                                         double dither, double pick, double transition,
                                                         double outcrop, boolean cliff, double dryness) {
        BlockState biomeSoil = (biome.contains("swamp") && patches > 0.24 ? Blocks.MUD :
            biome.contains("old_growth") && transition > -0.06 + column.ecotone() * 0.25 ? Blocks.PODZOL :
            dryness > 0.48 && transition > -0.10 || column.riverInfluence() > 0.52 && patches > 0.38 ? Blocks.COARSE_DIRT :
            Blocks.GRASS_BLOCK).defaultBlockState();

        double rawSlope = column.weatheredSlope();
        double alpine = Math.clamp((height - (TerrainEngine.SEA_LEVEL + 125)) / 150.0, 0.0, 0.45);
        double slopeDrive = rawSlope + alpine;
        // Flat plains, gentle hills, and lowlands stay 100% pure biome soil (never speckled with rooted/coarse dirt)
        if (slopeDrive <= 0.025) {
            return new SurfaceLayer(biomeSoil, Blocks.DIRT.defaultBlockState(), 3 + (int) (patches * 2));
        }

        double slopeMask = Math.clamp(slopeDrive * 3.0, 0.0, 1.0);
        double rockProgress = slopeDrive + (0.10 * patches + 0.06 * grains) * slopeMask;
        double baseBlend = Math.clamp((rockProgress - 0.14) / 0.54, 0.0, 1.0);
        double blended = baseBlend + (0.09 * blendPatch + 0.05 * dither) * slopeMask;

        // Zone 0: Pure lush biome soil
        if (blended < 0.14) {
            return new SurfaceLayer(biomeSoil, Blocks.DIRT.defaultBlockState(), 3 + (int) (patches * 2));
        }
        // Zone 1: Narrow natural grass <-> earth collar strictly at mountain/cliff base
        if (blended < 0.28) {
            double t = (blended - 0.14) / 0.14;
            BlockState surf;
            if (pick < 0.62 * (1.0 - t)) {
                surf = biomeSoil;
            } else if (pick > 0.72 + 0.18 * (1.0 - t)) {
                surf = Blocks.GRAVEL.defaultBlockState();
            } else if (grains + 0.25 * dither > 0.10) {
                surf = Blocks.ROOTED_DIRT.defaultBlockState();
            } else {
                surf = Blocks.COARSE_DIRT.defaultBlockState();
            }
            return new SurfaceLayer(surf, Blocks.DIRT.defaultBlockState(), 2);
        }
        BlockState rock = bedrockMaterial(terrain, x, height, z, column);
        BlockState belowRock = bedrockMaterial(terrain, x, height - 1, z, column);
        // Zone 2: Clean scree & gravel transition (gravel + andesite/cobble + bedrock; zero dirt above lower fringe)
        if (blended < 0.52) {
            double t = (blended - 0.28) / 0.24;
            BlockState surf;
            if (t < 0.22 && pick < 0.20 * (1.0 - t / 0.22)) {
                surf = (grains > 0.0 ? Blocks.ROOTED_DIRT : Blocks.COARSE_DIRT).defaultBlockState();
            } else if (pick < 0.44 * (1.0 - 0.50 * t)) {
                surf = Blocks.GRAVEL.defaultBlockState();
            } else if (pick > 0.48 + 0.24 * (1.0 - t)) {
                surf = rock;
            } else {
                surf = (grains > 0.12 ? Blocks.COBBLESTONE : Blocks.ANDESITE).defaultBlockState();
            }
            return new SurfaceLayer(surf, belowRock, surf.is(Blocks.GRAVEL) || surf.is(Blocks.COARSE_DIRT) || surf.is(Blocks.ROOTED_DIRT) ? 1 : 0);
        }
        // Zone 3: Upper rocky slope — bedrock dominant with subtle talus/gravel veins
        if (blended < 0.72 && !(cliff && baseBlend > 0.68)) {
            double t = (blended - 0.52) / 0.20;
            BlockState surf;
            if (pick < 0.18 * (1.0 - t)) {
                surf = Blocks.GRAVEL.defaultBlockState();
            } else if (pick < 0.36 * (1.0 - t)) {
                surf = (grains > 0.05 ? Blocks.ANDESITE : Blocks.TUFF).defaultBlockState();
            } else {
                surf = rock;
            }
            return new SurfaceLayer(surf, belowRock, 0);
        }
        // Zone 4: Pure clean mountain bedrock (zero dirt on cliffs and high peaks)
        return new SurfaceLayer(rock, belowRock, 0);
    }

    /**
     * Deterministic check shared with {@code ForestDecorator} so trees only root on real soil
     * (never on stone, andesite, granite, cobblestone, gravel, terracotta, snow, or ice).
     */
    public static boolean isTreePlantableSurface(TerrainEngine terrain, long seed, TerrainEngine.Column column,
                                                 int x, int z, boolean mangrove) {
        BlockState surf = computeSurfaceLayer(terrain, seed, column, x, z).surface();
        return isPlantableSoilBlock(surf, column.slope(), mangrove);
    }

    /** True strictly when this column's natural top surface block is {@link Blocks#SNOW_BLOCK}. */
    public static boolean isSnowSurface(TerrainEngine terrain, long seed, TerrainEngine.Column column, int x, int z) {
        return computeSurfaceLayer(terrain, seed, column, x, z).surface().is(Blocks.SNOW_BLOCK);
    }

    public static boolean isPlantableSoilBlock(BlockState state, double slope, boolean mangrove) {
        if (state.is(Blocks.GRASS_BLOCK) || state.is(Blocks.DIRT) || state.is(Blocks.PODZOL)
            || state.is(Blocks.MOSS_BLOCK) || state.is(Blocks.MYCELIUM)) {
            return slope <= 0.62;
        }
        if (state.is(Blocks.MUD)) {
            return slope <= 0.62;
        }
        if (state.is(Blocks.ROOTED_DIRT)) {
            return slope <= 0.46;
        }
        if (state.is(Blocks.COARSE_DIRT)) {
            return slope <= 0.36;
        }
        if (mangrove && (state.is(Blocks.CLAY) || state.is(Blocks.SAND))) {
            return slope <= 0.45;
        }
        return false;
    }

    private BlockState highOre(int y, BlockState host) {
        int cellY = y >> 3;
        if (cellY != oreCellY) {
            oreCellY = cellY;
            long bits = hash(seed ^ 0x84b316c257L, x >> 3, cellY, z >> 3);
            ore = null;
            int oreCutoff = (int) Math.round(Math.clamp(3.0 * highOreChance, 0, 15));
            if ((bits & 15) < oreCutoff) {
                double dx = (x & 7) - 2.2 - ((bits >>> 4) & 63) / 22.0;
                double dz = (z & 7) - 2.2 - ((bits >>> 10) & 63) / 22.0;
                oreHorizontal = dx * dx * 0.27 + dz * dz * 0.21;
                oreCenterY = (cellY << 3) + 2.2 + ((bits >>> 16) & 63) / 22.0;
                ore = ((bits & 1024) == 0 ? Blocks.IRON_ORE :
                    (bits & 4096) == 0 ? Blocks.COAL_ORE : Blocks.COPPER_ORE).defaultBlockState();
            }
        }
        double dy = y - oreCenterY;
        return ore != null && oreHorizontal + dy * dy * 0.37 < 1 ? StrataOreBlocks.matchHost(host, ore) : null;
    }

    private static long organicCell(long seed, int x, int y, int z, int scale) {
        int wx = x + (int) ((mix(seed ^ (y >> 1) * 0x9e3779b97f4a7c15L ^ (z >> 1) * 0xbf58476d1ce4e5b9L) & 3L) - 1L);
        int wy = y + (int) ((mix(seed ^ (x >> 1) * 0xbf58476d1ce4e5b9L ^ (z >> 1) * 0x94d049bb133111ebL) & 3L) - 1L);
        int wz = z + (int) ((mix(seed ^ (x >> 1) * 0x94d049bb133111ebL ^ (y >> 1) * 0x9e3779b97f4a7c15L) & 3L) - 1L);
        return hash(seed, Math.floorDiv(wx, scale), Math.floorDiv(wy, scale), Math.floorDiv(wz, scale));
    }

    private static double noise(long seed, double x, double z) {
        int xi = (int) Math.floor(x);
        int zi = (int) Math.floor(z);
        double dx = x - xi;
        double dz = z - zi;
        dx = dx * dx * (3 - 2 * dx);
        dz = dz * dz * (3 - 2 * dz);
        double a = unit(hash(seed, xi, 0, zi));
        double b = unit(hash(seed, xi + 1, 0, zi));
        double c = unit(hash(seed, xi, 0, zi + 1));
        double d = unit(hash(seed, xi + 1, 0, zi + 1));
        return (a + (b - a) * dx) * (1 - dz) + (c + (d - c) * dx) * dz;
    }

    private static double unit(long bits) {
        return (bits >>> 11) * 0x1.0p-52 - 1;
    }

    private static double unit01(long bits) {
        return (bits >>> 11) * 0x1.0p-53;
    }

    private static long hash(long seed, int x, int y, int z) {
        return mix(seed ^ x * 0xb69bc03b69785c1bL ^ y * 0x9e3779b97f4a7c15L ^ z * 0xd1b54a32d192ed03L);
    }

    private static long mix(long bits) {
        bits = (bits ^ (bits >>> 30)) * 0xbf58476d1ce4e5b9L;
        bits = (bits ^ (bits >>> 27)) * 0x94d049bb133111ebL;
        return bits ^ (bits >>> 31);
    }
}
