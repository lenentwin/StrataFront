package dev.stratafront.world;

import dev.stratafront.terrain.BiomeKind;
import dev.stratafront.terrain.Rock;
import dev.stratafront.terrain.RockStrata;
import dev.stratafront.terrain.CaveEntrances;
import java.lang.ref.WeakReference;
import java.util.List;
import java.util.BitSet;
import java.util.concurrent.atomic.AtomicReferenceArray;
import dev.stratafront.terrain.TerrainEngine;
import dev.stratafront.terrain.TerrainNoise;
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
    /** V10 cooled stone tongues, pale remnant outcrop, and calm pebble shore on volcanic calderas. */
    public enum CalderaTongue { NONE, DARK_TONGUE, PALE_REMNANT, CALM_SHORE_BEACH }

    private static final double RIB_SECTOR_SIZE = 256.0;
    private static final double RIB_ALONG_WAVELENGTH = 52.0;
    private static final double RIB_ACROSS_WAVELENGTH = 18.0;
    private static final double RIB_ANISOTROPY = RIB_ALONG_WAVELENGTH / RIB_ACROSS_WAVELENGTH;

    private static final int VOLCANO_CACHE_SIZE = 64;
    private static final int VOLCANO_CACHE_MASK = VOLCANO_CACHE_SIZE - 1;
    private static final AtomicReferenceArray<CachedVolcanoAnchor> VOLCANO_CACHE =
        new AtomicReferenceArray<>(VOLCANO_CACHE_SIZE);
    private static final long NO_LAKE_PROBE = Long.MIN_VALUE;
    private static final int[][] CALDERA_LAKE_RING_1 = {
        {2, 0}, {-2, 0}, {0, 2}, {0, -2},
        {2, 2}, {2, -2}, {-2, 2}, {-2, -2}
    };
    private static final int[][] CALDERA_LAKE_RING_2 = {
        {6, 0}, {-6, 0}, {0, 6}, {0, -6},
        {4, 4}, {4, -4}, {-4, 4}, {-4, -4}
    };
    private static final int[][] CALDERA_LAKE_RING_3 = {
        {12, 0}, {-12, 0}, {0, 12}, {0, -12},
        {9, 9}, {9, -9}, {-9, 9}, {-9, -9}
    };

    private record CachedVolcanoAnchor(WeakReference<TerrainEngine> engineRef, int tx, int tz,
                                       boolean found, int vx, int vz) {}

    /** Lazy block-state holder so pure terrain helpers run without initializing Minecraft Blocks. */
    private static final class Palette {
        static final BlockState AIR = Blocks.AIR.defaultBlockState();
        static final BlockState WATER = Blocks.WATER.defaultBlockState();
        static final BlockState RIVER_SOURCE = WATER.setValue(RiverWater.GENERATED, true);
        static final BlockState[] SLOPED_RIVER = new BlockState[8];
        static final BlockState FALLING_WATER = Fluids.WATER.getFlowing(8, true).createLegacyBlock();
        static final BlockState SPILLING_WATER = Fluids.WATER.getFlowing(7, false).createLegacyBlock();
        static final BlockState BEDROCK = Blocks.BEDROCK.defaultBlockState();
        static final BlockState[] ROCK = new BlockState[Rock.values().length];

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
    private final int volcanoLavaLevel;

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
        waterCap = column.waterfall() && suppliedByLip() ? Palette.SPILLING_WATER : slopedRiverCap();
        boolean checkCrater = column.biome() == BiomeKind.VOLCANIC_CALDERA
            || (!submerged && terrain.settings().rule(BiomeKind.VOLCANIC_CALDERA).weight() == 0);
        volcanoLavaLevel = checkCrater ? terrain.volcanoActiveLavaY(x, z) : TerrainEngine.NO_WATER;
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
                    caveHanging = Palette.AIR;
                }
            } else {
                caveHanging = Palette.AIR;
            }
        } else {
            caveHanging = Palette.AIR;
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

    boolean uniformWater(int startY) {
        int endY = startY + 15;
        return startY > column.height()
            && endY < column.waterLevel()
            && endY < waterfallFoot
            && volcanoLavaLevel <= column.height()
            && !column.river();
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
        return Palette.SLOPED_RIVER[step];
    }

    int top() {
        return Math.max(Math.max(column.waterLevel(), volcanoLavaLevel), column.height());
    }

    BlockState at(int y) {
        int depth = column.height() - y;
        if (depth < 0) {
            if (volcanoLavaLevel > column.height() && y <= volcanoLavaLevel) {
                return CaveLiquids.lava();
            }
            if (y > column.waterLevel()) return Palette.AIR;
            if (y == column.waterLevel()) return waterCap;
            return y >= waterfallFoot ? Palette.FALLING_WATER : waterSource();
        }
        if (y < terrain.bounds().minY() + bedrockThickness) return Palette.BEDROCK;
        TerrainEngine.UndergroundRiver river = column.underground();
        if (river.present() && y > river.bed() && y <= river.ceiling()) {
            if (y <= river.water()) {
                if (y < river.water() && river.waterfallDrop() > 0 && y > river.water() - river.waterfallDrop()) {
                    return Palette.FALLING_WATER;
                }
                return Palette.RIVER_SOURCE;
            }
            return y == river.ceiling() && y - river.water() >= 3 ? caveHanging : Palette.AIR;
        }
        if (entrance != null && entrance.contains(y)) return Palette.AIR;
        if (river.present() && caveMoss && (y == river.bed() || y == river.ceiling() + 1)) {
            return Blocks.MOSSY_COBBLESTONE.defaultBlockState();
        }
        switch (tectonic.at(y)) {
            case TectonicCaveGenerator.AIR: return Palette.AIR;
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
        return column.river() ? Palette.RIVER_SOURCE : Palette.WATER;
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

    static BlockState bedrockMaterial(TerrainEngine terrain, int x, int y, int z, TerrainEngine.Column column) {
        BiomeKind kind = column.biome();
        int depth = column.height() - y;
        boolean contactActive = terrain.settings().waterWindTracesEnabled() && depth >= 0 && depth <= 160;
        if (depth >= 0 && depth <= 260 && y >= TerrainEngine.SEA_LEVEL - 12) {
            if (kind == BiomeKind.WHITE_CLIFFS && depth <= 140) {
                if (contactActive) {
                    RockStrata.Contact contact = terrain.rockContactAt(x, y, z, column);
                    if (contact.inLens()) {
                        if (contact.darkAccent()) {
                            return contact.strength() > 0.55
                                ? Blocks.TUFF.defaultBlockState() : Blocks.ANDESITE.defaultBlockState();
                        }
                        return contact.strength() > 0.50
                            ? Blocks.ANDESITE.defaultBlockState() : Blocks.STONE.defaultBlockState();
                    }
                }
                // Weathered 3D Dover/Etretat chalk cliffs that feather naturally into grey coastal rock & mountains
                // near biome edges (ecotone) and higher elevations (y > SEA_LEVEL + 110) — zero sharp white walls or stripes!
                double macro = dev.stratafront.terrain.TerrainNoise.simplex(9401L, x * 0.65 + y * 0.30, z * 0.65 - y * 0.22, 42.0);
                double streak = dev.stratafront.terrain.TerrainNoise.simplex(9407L, x * 1.15, z * 1.15 + y * 0.16, 16.0);
                double grain = dev.stratafront.terrain.TerrainNoise.simplex(9411L, x + y * 0.7, z - y * 0.6, 6.0);
                double m = macro * 0.58 + streak * 0.28 + grain * 0.14;
                double highFade = Math.clamp((y - (TerrainEngine.SEA_LEVEL + 108)) / 56.0, 0.0, 1.0);
                double edgeBlend = Math.max(column.ecotone() * 0.85, highFade);
                double chalkDrive = m - edgeBlend * 0.92;
                if (y <= TerrainEngine.SEA_LEVEL + 6 && chalkDrive < -0.10) return Blocks.TUFF.defaultBlockState();
                if (chalkDrive < -0.78) return Blocks.ANDESITE.defaultBlockState();
                if (chalkDrive < -0.48) return Blocks.STONE.defaultBlockState();
                if (chalkDrive < -0.12) return Blocks.DIORITE.defaultBlockState();
                if (m < -0.56) return Blocks.TUFF.defaultBlockState();
                return Blocks.CALCITE.defaultBlockState();
            }
            if (kind == BiomeKind.BRYCE_HOODOOS && depth <= 56) {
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
            if (kind == BiomeKind.TSINGY_SPIRES && depth <= 34) {
                double lift = terrain.tsingyLiftAt(x, z, column);
                int stratum = Math.floorMod(y + (int) Math.round(column.strataOffset() * 0.14), 10);
                // Vertical limestone karst weathering: damp dark tuff/andesite base -> layered stone -> rain-bleached pale crest
                if (lift > 13.5 && depth <= 8) {
                    return switch (stratum) {
                        case 0, 1, 5 -> Blocks.CALCITE.defaultBlockState();
                        case 2, 3, 6, 7 -> Blocks.DIORITE.defaultBlockState();
                        default -> Blocks.STONE.defaultBlockState();
                    };
                }
                if (lift > 5.5 && depth <= 18) {
                    return switch (stratum) {
                        case 0, 1 -> Blocks.TUFF.defaultBlockState();
                        case 2, 3, 4 -> Blocks.ANDESITE.defaultBlockState();
                        case 8 -> Blocks.DIORITE.defaultBlockState();
                        default -> Blocks.STONE.defaultBlockState();
                    };
                }
                return switch (stratum) {
                    case 0, 1, 2, 3 -> Blocks.TUFF.defaultBlockState();
                    case 4, 5, 6 -> Blocks.ANDESITE.defaultBlockState();
                    default -> Blocks.STONE.defaultBlockState();
                };
            }
            if (kind == BiomeKind.YOSEMITE_VALLEY && depth <= 180 && column.slope() > 0.34) {
                if (contactActive) {
                    RockStrata.Contact contact = terrain.rockContactAt(x, y, z, column);
                    if (contact.inLens()) {
                        return contact.darkAccent()
                            ? (contact.strength() > 0.52 ? Blocks.TUFF.defaultBlockState() : Blocks.ANDESITE.defaultBlockState())
                            : Blocks.DIORITE.defaultBlockState();
                    }
                }
                // Monolithic Sierra Nevada pale granite domes & sheer walls (3D batholith patches, zero horizontal stripes!)
                double macro = dev.stratafront.terrain.TerrainNoise.simplex(9301L, x * 0.65 + y * 0.35, z * 0.65 - y * 0.25, 58.0);
                double streak = dev.stratafront.terrain.TerrainNoise.simplex(9307L, x * 1.15, z * 1.15 + y * 0.18, 20.0);
                double grain = dev.stratafront.terrain.TerrainNoise.simplex(9311L, x + y * 0.8, z - y * 0.6, 6.5);
                double mix = macro * 0.62 + streak * 0.26 + grain * 0.12 - terrain.mountainIncisionAt(x, z) * 0.28;
                if (mix > 0.30) return Blocks.DIORITE.defaultBlockState();
                if (mix > -0.18) return Blocks.STONE.defaultBlockState();
                if (mix > -0.48) return Blocks.ANDESITE.defaultBlockState();
                return mix < -0.66 ? Blocks.TUFF.defaultBlockState() : Blocks.GRANITE.defaultBlockState();
            }
            if (kind == BiomeKind.SEA_CLIFFS && depth <= 180) {
                // Weathered 3D coastal basalt/granite/sandstone cliff rock (tilted 3D masses + vertical sea-spray streaks, ZERO zebra stripes!)
                boolean warmDry = column.temperature() > 0.42 && column.humidity() < -0.05;
                if (contactActive) {
                    RockStrata.Contact contact = terrain.rockContactAt(x, y, z, column);
                    if (contact.inLens()) {
                        if (warmDry) {
                            return contact.darkAccent()
                                ? Blocks.TERRACOTTA.defaultBlockState() : Blocks.PACKED_MUD.defaultBlockState();
                        }
                        if (contact.darkAccent()) {
                            return contact.strength() > 0.50
                                ? Blocks.DEEPSLATE.defaultBlockState() : Blocks.TUFF.defaultBlockState();
                        }
                        return contact.strength() > 0.45
                            ? Blocks.DIORITE.defaultBlockState() : Blocks.STONE.defaultBlockState();
                    }
                }
                double tiltY = y * 0.48 + x * 0.22 - z * 0.18 + column.strataOffset() * 0.30;
                double mass = dev.stratafront.terrain.TerrainNoise.simplex(9451L, x * 0.60 + tiltY * 0.38, z * 0.60 - tiltY * 0.30, 48.0);
                double streak = dev.stratafront.terrain.TerrainNoise.simplex(9457L, x * 1.12, z * 1.12 + y * 0.14, 18.0);
                double grain = dev.stratafront.terrain.TerrainNoise.simplex(9461L, x + y * 0.75, z - y * 0.65, 6.5);
                double waveWet = y <= TerrainEngine.SEA_LEVEL + 9 ? -0.34 * (1.0 - Math.max(0.0, (y - TerrainEngine.SEA_LEVEL) / 9.0)) : 0.0;
                double m = mass * 0.58 + streak * 0.28 + grain * 0.14 + waveWet;
                if (warmDry) {
                    if (m < -0.42) return Blocks.TERRACOTTA.defaultBlockState();
                    if (m < -0.12) return Blocks.PACKED_MUD.defaultBlockState();
                    if (m < 0.24) return Blocks.SMOOTH_SANDSTONE.defaultBlockState();
                    return Blocks.SANDSTONE.defaultBlockState();
                }
                if (m < -0.52) return Blocks.DEEPSLATE.defaultBlockState();
                if (m < -0.18) return Blocks.TUFF.defaultBlockState();
                if (m < 0.22) return Blocks.ANDESITE.defaultBlockState();
                if (m > 0.54 && y <= TerrainEngine.SEA_LEVEL + 16) return Blocks.COBBLESTONE.defaultBlockState();
                if (m > 0.44 && column.temperature() > -0.35 && column.temperature() < 0.50 && column.humidity() > -0.10) {
                    return Blocks.DIORITE.defaultBlockState();
                }
                return Blocks.STONE.defaultBlockState();
            }
            // Stratovolcano organic weathered basalt/obsidian/tuff flows (NO horizontal zebra stripes, soft feathered outer edge!)
            if (y >= TerrainEngine.SEA_LEVEL + 30 && depth <= 96) {
                double vInf = terrain.volcanoInfluenceAt(x, z);
                if (vInf > 0.14) {
                    // Organic noise-feathered boundary so volcanic basalt fingers smoothly into surrounding mountain rock
                    double edgeNoise = 0.5 + 0.5 * dev.stratafront.terrain.TerrainNoise.simplex(9117L, x, z, 36.0);
                    double blendDrive = vInf + (edgeNoise - 0.5) * 0.34;
                    if (blendDrive > 0.30) {
                        double patchA = dev.stratafront.terrain.TerrainNoise.simplex(9101L, x * 0.7 + y * 0.25, z * 0.7 - y * 0.20, 26.0);
                        double patchB = dev.stratafront.terrain.TerrainNoise.simplex(9107L, x, z + y * 0.35, 11.0);
                        double rockMix = patchA * 0.68 + patchB * 0.32;
                        double lavaCh = terrain.volcanoLavaChannelAt(x, z);
                        // Recessed molten lava stream (static so it stays neatly inside its carved basalt gully) + organic obsidian/magma levee crust
                        if (lavaCh > 0.56 && depth == 0) {
                            return CaveLiquids.lava();
                        }
                        if (lavaCh > 0.22 && depth <= 1) {
                            if (lavaCh > 0.44 && rockMix > 0.22) return Blocks.MAGMA_BLOCK.defaultBlockState();
                            return rockMix > -0.15 ? Blocks.OBSIDIAN.defaultBlockState() : Blocks.BLACKSTONE.defaultBlockState();
                        }
                        if (terrain.isVolcanoActiveAt(x, z) && depth <= 2 && terrain.volcanoActiveLavaY(x, z) != TerrainEngine.NO_WATER
                            && y <= terrain.volcanoActiveLavaY(x, z) + 3 && rockMix > 0.32) {
                            return Blocks.MAGMA_BLOCK.defaultBlockState();
                        }
                        // Coherent dark volcanic rock patches (smooth basalt, blackstone, basalt, tuff, deepslate)
                        if (rockMix < -0.34) return Blocks.BLACKSTONE.defaultBlockState();
                        if (rockMix < -0.04) return Blocks.SMOOTH_BASALT.defaultBlockState();
                        if (rockMix < 0.24) return Blocks.BASALT.defaultBlockState();
                        if (rockMix < 0.48) return Blocks.TUFF.defaultBlockState();
                        return Blocks.DEEPSLATE.defaultBlockState();
                    }
                }
            }
            // Regional 3D geological mountain rock provinces (dipping batholiths, vertical weathering streaks & dithered blends — ZERO zebra contour rings!)
            // Extended to depth <= 260 so exposed deep glacial caverns, mountain rifts & sheer cliffs never revert to vertical stripes.
            if (y >= TerrainEngine.SEA_LEVEL + 12 && depth <= 260
                && kind != BiomeKind.WHITE_CLIFFS && kind != BiomeKind.BRYCE_HOODOOS
                && kind != BiomeKind.TSINGY_SPIRES && kind != BiomeKind.YOSEMITE_VALLEY
                && kind != BiomeKind.SEA_CLIFFS) {
                TerrainEngine.GeologicalProvince prov = terrain.geologicalProvinceAt(x, z);
                if (contactActive && kind != BiomeKind.VOLCANIC_CALDERA) {
                    RockStrata.Contact contact = terrain.rockContactAt(x, y, z, column);
                    if (contact.inLens()) {
                        return switch (prov) {
                            case ALPINE_GRANITE -> contact.darkAccent()
                                ? (contact.strength() > 0.50 ? Blocks.TUFF.defaultBlockState() : Blocks.ANDESITE.defaultBlockState())
                                : Blocks.DIORITE.defaultBlockState();
                            case DOLOMITE_LIMESTONE -> contact.darkAccent()
                                ? (contact.strength() > 0.52 ? Blocks.TUFF.defaultBlockState() : Blocks.ANDESITE.defaultBlockState())
                                : Blocks.ANDESITE.defaultBlockState();
                            case RED_OROGEN -> contact.darkAccent()
                                ? Blocks.TERRACOTTA.defaultBlockState() : Blocks.PACKED_MUD.defaultBlockState();
                            case BASALT_SHIELD -> contact.darkAccent()
                                ? Blocks.SMOOTH_BASALT.defaultBlockState()
                                : (contact.strength() > 0.50 ? Blocks.STONE.defaultBlockState() : Blocks.ANDESITE.defaultBlockState());
                            case SLATE_HIGHLANDS -> contact.darkAccent()
                                ? Blocks.SMOOTH_BASALT.defaultBlockState() : Blocks.STONE.defaultBlockState();
                        };
                    }
                }
                // Steeply dipping diagonal tectonic coordinate so rock masses cut obliquely across slopes instead of tracing contour lines
                double tiltY = y * 0.56 + x * 0.26 - z * 0.20 + column.strataOffset() * 0.42;
                double batholith = dev.stratafront.terrain.TerrainNoise.simplex(9201L, x * 0.58 + tiltY * 0.42, z * 0.58 - tiltY * 0.34, 72.0);
                double streak = dev.stratafront.terrain.TerrainNoise.simplex(9207L, x * 1.10, z * 1.10 + y * 0.16, 22.0);
                double grain = dev.stratafront.terrain.TerrainNoise.simplex(9211L, x + y * 0.85, z - y * 0.65, 7.0);
                double incision = y > TerrainEngine.SEA_LEVEL + 60 ? terrain.mountainIncisionAt(x, z) : 0.0;
                // Wet couloirs & shaded ravines darken into damp tuff/andesite/deepslate; high exposed ridges bleach lighter
                double exposureLift = Math.clamp((y - (TerrainEngine.SEA_LEVEL + 160)) / 420.0, 0.0, 0.24) - incision * 0.36;
                double m = batholith * 0.60 + streak * 0.26 + grain * 0.14 + exposureLift;
                double vein = dev.stratafront.terrain.TerrainNoise.simplex(9217L, x * 0.85 - z * 0.45, tiltY * 0.70, 38.0);
                return switch (prov) {
                    case ALPINE_GRANITE -> {
                        // Cohesive Swiss/Chamonix silver-grey alpine massifs with broad weathered andesite/granite shoulders
                        if (m < -0.44) yield Blocks.TUFF.defaultBlockState();
                        if (m < -0.10) yield Blocks.ANDESITE.defaultBlockState();
                        if (m > 0.50 && vein > 0.28) yield Blocks.DIORITE.defaultBlockState();
                        if (vein < -0.48 && m > -0.12 && m < 0.34) yield Blocks.GRANITE.defaultBlockState();
                        yield Blocks.STONE.defaultBlockState();
                    }
                    case DOLOMITE_LIMESTONE -> {
                        // Luminous Italian Dolomite pale limestone & diorite crags with subtle dark shadow crevices
                        if (m < -0.46) yield Blocks.TUFF.defaultBlockState();
                        if (m < -0.18) yield Blocks.ANDESITE.defaultBlockState();
                        if (m < 0.14) yield Blocks.STONE.defaultBlockState();
                        if (m < 0.44) yield Blocks.DIORITE.defaultBlockState();
                        yield Blocks.CALCITE.defaultBlockState();
                    }
                    case RED_OROGEN -> {
                        // Cohesive Patagonian / Colorado warm red-rock massifs (zero harsh white-on-orange zebra stripes!)
                        if (m < -0.46) yield Blocks.TUFF.defaultBlockState();
                        if (m < -0.16) yield Blocks.ANDESITE.defaultBlockState();
                        if (m < 0.12) yield (vein > 0.10 ? Blocks.GRANITE : Blocks.PACKED_MUD).defaultBlockState();
                        if (m < 0.42) yield Blocks.TERRACOTTA.defaultBlockState();
                        yield (vein > 0.0 ? Blocks.RED_SANDSTONE : Blocks.GRANITE).defaultBlockState();
                    }
                    case BASALT_SHIELD -> {
                        // Moody dark Icelandic volcanic highland shields
                        if (m < -0.34) yield Blocks.DEEPSLATE.defaultBlockState();
                        if (m < 0.02) yield Blocks.SMOOTH_BASALT.defaultBlockState();
                        if (m < 0.34) yield Blocks.TUFF.defaultBlockState();
                        if (m < 0.56) yield Blocks.ANDESITE.defaultBlockState();
                        yield Blocks.STONE.defaultBlockState();
                    }
                    case SLATE_HIGHLANDS -> {
                        // Cool Nordic/Scottish weathered slate & blue-grey granite highlands
                        if (m < -0.36) yield Blocks.DEEPSLATE.defaultBlockState();
                        if (m < 0.04) yield Blocks.TUFF.defaultBlockState();
                        if (m < 0.38) yield Blocks.ANDESITE.defaultBlockState();
                        yield Blocks.STONE.defaultBlockState();
                    }
                };
            }
        }
        return Palette.ROCK[terrain.rock(x, y, z, column).ordinal()];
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
        // Lake proximity alone does not make dry land part of the lake bed.
        if (submerged && (column.lake() || column.lakeShoreline() + transition * 0.30 > 0.24 ||
            column.riverInfluence() > 0.20)) {
            double silt = transition + column.humidity() * 0.26 + column.deposition() * 0.31 - outcrop * 0.34
                + blendPatch * 0.14 + (coherent - 0.5) * 0.22;
            int depth = column.waterLevel() - height;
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
            double cliffEdge = outcrop + blendPatch * 0.14 + (coherent - 0.5) * 0.20 - column.ecotone() * 0.22;
            if (height <= TerrainEngine.SEA_LEVEL + 5 && cliffEdge < 0.56) {
                BlockState shore = coherent > 0.52 ? Blocks.SAND.defaultBlockState()
                    : (coherent > 0.26 ? Blocks.GRAVEL.defaultBlockState() : Blocks.CALCITE.defaultBlockState());
                return new SurfaceLayer(shore, rock, 1);
            }
            if (cliffEdge > 0.48) {
                return new SurfaceLayer(rock, bedrockMaterial(terrain, x, height - 1, z, column), 0);
            }
            if (cliffEdge > 0.34) {
                // Broken crumbling chalk cliff brow: ragged turf, coarse dirt & chalk scree
                BlockState brow = coherent > 0.62 ? Blocks.GRASS_BLOCK.defaultBlockState()
                    : (coherent > 0.38 ? Blocks.COARSE_DIRT.defaultBlockState()
                        : (grains > 0.15 ? Blocks.GRAVEL.defaultBlockState() : rock));
                return new SurfaceLayer(brow, Blocks.CALCITE.defaultBlockState(), 1);
            }
            BlockState cap = (grains + 0.35 * blendPatch > 0.05 ? Blocks.MOSS_BLOCK : Blocks.GRASS_BLOCK).defaultBlockState();
            return new SurfaceLayer(cap, Blocks.CALCITE.defaultBlockState(), 2);
        }
        if (kind == BiomeKind.SEA_CLIFFS) {
            BlockState rock = bedrockMaterial(terrain, x, height, z, column);
            boolean warmDry = column.temperature() > 0.45 && column.humidity() < -0.10;
            // Noise-feathered cliff exposure + ecotone softening (eliminates ruler-straight grass/sand -> stone borders)
            double cliffEdge = outcrop + blendPatch * 0.15 + (coherent - 0.5) * 0.22 - column.ecotone() * 0.24;
            if (height <= TerrainEngine.SEA_LEVEL + 6 && cliffEdge < 0.58) {
                // Organic rockfall scree, shingle & sandy coves at the foot of the cliff
                double screeDrive = outcrop * 0.70 + (0.5 - coherent) * 0.45 + grains * 0.18;
                BlockState shore;
                if (screeDrive > 0.44) {
                    shore = grains > 0.22 ? Blocks.COBBLESTONE.defaultBlockState()
                        : (grains < -0.25 ? Blocks.MOSSY_COBBLESTONE.defaultBlockState() : rock);
                } else if (screeDrive > 0.24) {
                    shore = Blocks.GRAVEL.defaultBlockState();
                } else {
                    shore = Blocks.SAND.defaultBlockState();
                }
                return new SurfaceLayer(shore, rock, 1);
            }
            if (cliffEdge > 0.48) {
                // Exposed steep cliff wall & fallen boulder scree patches
                if (height <= TerrainEngine.SEA_LEVEL + 14 && grains > 0.34 && coherent < 0.46) {
                    BlockState scree = (pick < 0.55 ? Blocks.COBBLESTONE : Blocks.GRAVEL).defaultBlockState();
                    return new SurfaceLayer(scree, rock, 0);
                }
                return new SurfaceLayer(rock, bedrockMaterial(terrain, x, height - 1, z, column), 0);
            }
            if (cliffEdge > 0.32) {
                // Crumbling irregular plateau brow: grass clumps, coarse/rooted dirt, gravel & fractured cobble
                if (warmDry) {
                    BlockState dryBrow = coherent > 0.56 ? Blocks.PACKED_MUD.defaultBlockState()
                        : (coherent > 0.30 ? Blocks.COARSE_DIRT.defaultBlockState() : rock);
                    return new SurfaceLayer(dryBrow, rock, 1);
                }
                BlockState brow;
                if (coherent > 0.64) {
                    brow = grains > 0.20 ? Blocks.MOSS_BLOCK.defaultBlockState() : Blocks.GRASS_BLOCK.defaultBlockState();
                } else if (coherent > 0.42) {
                    brow = grains > 0.0 ? Blocks.COARSE_DIRT.defaultBlockState() : Blocks.ROOTED_DIRT.defaultBlockState();
                } else if (coherent > 0.24) {
                    brow = grains > 0.10 ? Blocks.GRAVEL.defaultBlockState() : Blocks.COBBLESTONE.defaultBlockState();
                } else {
                    brow = rock;
                }
                return new SurfaceLayer(brow, rock, 1);
            }
            BlockState cap = warmDry
                ? (grains > 0.2 ? Blocks.SAND : Blocks.PACKED_MUD).defaultBlockState()
                : (grains > 0.38 && blendPatch > 0.15 ? Blocks.COARSE_DIRT : Blocks.GRASS_BLOCK).defaultBlockState();
            return new SurfaceLayer(cap, rock, 2);
        }
        if (kind == BiomeKind.BRYCE_HOODOOS) {
            BlockState strata = bedrockMaterial(terrain, x, height, z, column);
            if (terrain.settings().waterWindTracesEnabled()
                && column.slope() < 0.16 && height > TerrainEngine.SEA_LEVEL + 45) {
                RockStrata.Contact contact = terrain.rockContactAt(x, height, z, column);
                if (contact.inLens() && contact.nearCap()) {
                    BlockState cap = contact.strength() > 0.62 && coherent > 0.56
                        ? Blocks.CALCITE.defaultBlockState()
                        : Blocks.SMOOTH_SANDSTONE.defaultBlockState();
                    return new SurfaceLayer(cap, strata, 1);
                }
            }
            if (column.slope() < 0.24 && grains > 0.32) {
                return new SurfaceLayer(Blocks.RED_SAND.defaultBlockState(), strata, 1);
            }
            return new SurfaceLayer(strata, bedrockMaterial(terrain, x, height - 1, z, column), 0);
        }
        if (kind == BiomeKind.TSINGY_SPIRES) {
            double lift = terrain.tsingyLiftAt(x, z, column);
            if (lift >= 2.0 || column.slope() > 0.38) {
                // Exposed sculpted limestone spires; allow occasional damp moss cushion only on low karst benches
                if (lift >= 2.0 && lift < 5.0 && column.slope() <= 0.28 && grains > 0.56) {
                    return new SurfaceLayer(Blocks.MOSS_BLOCK.defaultBlockState(), bedrockMaterial(terrain, x, height - 1, z, column), 0);
                }
                BlockState karst = bedrockMaterial(terrain, x, height, z, column);
                return new SurfaceLayer(karst, bedrockMaterial(terrain, x, height - 1, z, column), 0);
            }
            // Navigable tropical canyon floor: lush moss & grass with subtle damp earth trail veins
            BlockState floor;
            if (lift > 0.85 && grains < -0.25) {
                floor = Blocks.MOSSY_COBBLESTONE.defaultBlockState();
                return new SurfaceLayer(floor, bedrockMaterial(terrain, x, height - 1, z, column), 0);
            }
            if (blendPatch < -0.42 && grains > 0.15) {
                floor = Blocks.ROOTED_DIRT.defaultBlockState();
            } else {
                floor = (grains > 0.08 ? Blocks.MOSS_BLOCK : Blocks.GRASS_BLOCK).defaultBlockState();
            }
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
        if (kind == BiomeKind.VOLCANIC_CALDERA) {
            if (terrain.settings().waterWindTracesEnabled()) {
                CalderaTongue tongue = sampleCalderaTongue(terrain, seed, column, x, z);
                if (tongue != CalderaTongue.NONE) {
                    BlockState below = bedrockMaterial(terrain, x, height - 1, z, column);
                    return switch (tongue) {
                        case DARK_TONGUE -> {
                            BlockState dark = coherent > 0.54
                                ? Blocks.SMOOTH_BASALT.defaultBlockState()
                                : (grains < -0.28 ? Blocks.BLACKSTONE.defaultBlockState()
                                    : (grains > 0.36 ? Blocks.DEEPSLATE.defaultBlockState()
                                        : Blocks.BASALT.defaultBlockState()));
                            yield new SurfaceLayer(dark, below, 0);
                        }
                        case PALE_REMNANT -> {
                            BlockState pale = coherent > 0.52
                                ? Blocks.DIORITE.defaultBlockState()
                                : (grains > 0.18 ? Blocks.ANDESITE.defaultBlockState()
                                    : Blocks.TUFF.defaultBlockState());
                            yield new SurfaceLayer(pale, below, 0);
                        }
                        case CALM_SHORE_BEACH -> {
                            BlockState beach = coherent > 0.50
                                ? Blocks.GRAVEL.defaultBlockState()
                                : (grains > 0.15 ? Blocks.TUFF.defaultBlockState()
                                    : Blocks.COBBLESTONE.defaultBlockState());
                            yield new SurfaceLayer(beach, Blocks.TUFF.defaultBlockState(), 1);
                        }
                        case NONE -> throw new AssertionError();
                    };
                }
            }
            double vInf = terrain.volcanoInfluenceAt(x, z);
            double edgeMix = vInf + (blendPatch * 0.16);
            if (edgeMix > 0.42 || column.slope() > 0.26) {
                BlockState lavaRock = bedrockMaterial(terrain, x, height, z, column);
                return new SurfaceLayer(lavaRock, bedrockMaterial(terrain, x, height - 1, z, column), 0);
            }
            // Feathered ash/scree collar around lower volcanic skirt transitioning into surrounding soil
            BlockState ash = grains > 0.20 ? Blocks.TUFF.defaultBlockState()
                : (grains > -0.15 ? Blocks.GRAVEL.defaultBlockState() : Blocks.COARSE_DIRT.defaultBlockState());
            return new SurfaceLayer(ash, Blocks.TUFF.defaultBlockState(), 1);
        }
        if (kind == BiomeKind.BEACH || (height <= TerrainEngine.SEA_LEVEL + 4 && dryness <= 0.62
            && kind != BiomeKind.STONY_SHORE && kind != BiomeKind.SEA_CLIFFS && kind != BiomeKind.WHITE_CLIFFS
            && kind != BiomeKind.SWAMP && kind != BiomeKind.MANGROVE_SWAMP && kind != BiomeKind.DESERT_OASIS
            && terrain.nearSurf(x, z))) {
            // Compact, coherent coastal beach strip (sand -> coarse/rooted dirt collar -> grass, no giant beach deserts!)
            double shoreHeight = Math.max(0.0, (height - TerrainEngine.SEA_LEVEL) / 3.2);
            double beachDrive = (kind == BiomeKind.BEACH ? 0.86 : 0.58) - shoreHeight * 0.72
                + (coherent - 0.5) * 0.28 + transition * 0.14 + column.deposition() * 0.10 + dither * 0.025;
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
        if (kind == BiomeKind.WOODED_BADLANDS && height > TerrainEngine.SEA_LEVEL + 14 && column.slope() <= 0.42) {
            double mesaSoil = patches + (coherent - 0.5) * 0.35 + (0.36 - column.slope()) * 0.45;
            if (mesaSoil > 0.72 && column.slope() <= 0.28) {
                return new SurfaceLayer(Blocks.GRASS_BLOCK.defaultBlockState(), Blocks.DIRT.defaultBlockState(), 3);
            }
            if (mesaSoil > 0.36) {
                BlockState top = (grains + blendPatch * 0.35 > 0.32)
                    ? Blocks.ROOTED_DIRT.defaultBlockState()
                    : Blocks.COARSE_DIRT.defaultBlockState();
                return new SurfaceLayer(top, Blocks.TERRACOTTA.defaultBlockState(), 3);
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

        double snowLine = terrain.settings().option(SNOW_LINE_Y) + column.temperature() * 470 + patches * 87
            + (kind == BiomeKind.CHERRY_GROVE ? 55.0 : 0.0);
        // Couloir / relief-aware snow: concave gullies & glacial couloirs pool snow up to 88 blocks lower,
        // while wind-scoured exposed rock ribs stay dark stone; active volcanic craters melt snow nearby.
        double incision = height > TerrainEngine.SEA_LEVEL + 90 ? terrain.mountainIncisionAt(x, z) : 0.0;
        double couloirBonus = incision * 88.0 * (1.0 - Math.clamp((column.slope() - 0.65) / 0.50, 0.0, 1.0));
        double volcanoHeat = (height > TerrainEngine.SEA_LEVEL + 60 && terrain.isVolcanoActiveAt(x, z))
            ? terrain.volcanoInfluenceAt(x, z) * 180.0 : 0.0;
        double snowOver = (height + couloirBonus - volcanoHeat) - snowLine;
        if (snowOver > -12.0) {
            double snowAlt = Math.clamp((snowOver + 12.0) / 30.0, 0.0, 1.0);
            double windScour = (1.0 - incision) * Math.clamp((outcrop - 0.56) * 1.35, 0.0, 0.50);
            double snowSlope = Math.clamp((0.80 + 0.16 * incision - outcrop) / 0.28, 0.0, 1.0);
            double snowChance = snowAlt * snowSlope - windScour + 0.14 * blendPatch + 0.10 * dither;
            if (terrain.settings().waterWindTracesEnabled()) {
                double ribSignal = splitSnowRibSignal(terrain, seed, column, x, z);
                snowChance -= ribSignal * 0.42;
            }
            if (snowChance > 0.50) {
                return new SurfaceLayer(Blocks.SNOW_BLOCK.defaultBlockState(), bedrockMaterial(terrain, x, height - 1, z, column), 0);
            }
        }
        if (!submerged && terrain.settings().waterWindTracesEnabled() && column.slope() <= 0.42) {
            double pocket = terrain.terraceGravelAt(x, z);
            if (pocket > 0.28) {
                double edgeMix = pocket + (coherent - 0.5) * 0.24 + grains * 0.10;
                if (edgeMix > 0.62) {
                    BlockState sub = edgeMix > 0.80 ? Blocks.GRAVEL.defaultBlockState() : Blocks.COARSE_DIRT.defaultBlockState();
                    return new SurfaceLayer(Blocks.GRAVEL.defaultBlockState(), sub, 2);
                }
                if (edgeMix > 0.40) {
                    BlockState top = (grains > 0.15 ? Blocks.COARSE_DIRT : Blocks.GRAVEL).defaultBlockState();
                    return new SurfaceLayer(top, Blocks.DIRT.defaultBlockState(), 2);
                }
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
        // Sheltered gentle Cherry Grove mountain valleys stay lush green grass instead of turning into barren gravel/stone
        if (column.biome() == BiomeKind.CHERRY_GROVE) {
            double gentleValley = 1.0 - Math.clamp((column.slope() - 0.24) / 0.22, 0.0, 1.0);
            alpine *= (1.0 - 0.96 * gentleValley);
            rawSlope *= Math.clamp((column.slope() - 0.24) / 0.20, 0.0, 1.0);
        }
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
        if (column.biome() == BiomeKind.TSINGY_SPIRES && terrain.tsingyLiftAt(x, z, column) >= 1.25) {
            return false;
        }
        BlockState surf = computeSurfaceLayer(terrain, seed, column, x, z).surface();
        return isPlantableSoilBlock(surf, column.slope(), mangrove);
    }

    /**
     * V07 Split Snow Hollow modulation signal (pure terrain/geometry query; returns 0.0 when
     * {@code water_wind_traces} is disabled, below {@code SEA_LEVEL + 65}, or submerged).
     *
     * <p>Returns positive exposure in {@code [0, 1]} on already-exposed convex rock ribs
     * ({@code convexity > 1.8}, {@code slope in [0.22, 0.92]}) to scour thin surface snow off the dark
     * rock spine, and negative pooling in {@code [-0.65, 0]} in adjacent slightly unequal concave flanking
     * snow tongues ({@code convexity < -1.0}, {@code slope <= 0.58}) without ever altering global
     * {@code SNOW_LINE_Y}.
     */
    public static double splitSnowRibSignal(TerrainEngine terrain, long seed, TerrainEngine.Column column,
                                            int x, int z) {
        if (!terrain.settings().waterWindTracesEnabled()) return 0.0;
        int centerH = column.height();
        if (centerH < TerrainEngine.SEA_LEVEL + 65 || column.waterLevel() > centerH) return 0.0;
        double slope = column.slope();
        if (slope > 0.92) return 0.0;

        double altMask = smoothRange(TerrainEngine.SEA_LEVEL + 65.0, TerrainEngine.SEA_LEVEL + 80.0, centerH);
        if (altMask <= 0.0) return 0.0;

        double avg4 = 0.25 * (
            terrain.sample(x + 8, z).height()
            + terrain.sample(x - 8, z).height()
            + terrain.sample(x, z + 8).height()
            + terrain.sample(x, z - 8).height()
        );
        double convexity = centerH - avg4;
        if (convexity > 1.8) {
            if (slope < 0.22) return 0.0;
            double convFactor = smoothRange(1.8, 4.2, convexity);
            double slopeWindow = smoothRange(0.22, 0.30, slope) * (1.0 - smoothRange(0.84, 0.92, slope));
            double ribField = anisotropicRibField(seed, x, z);
            double ribAlign = 0.22 + 0.78 * smoothRange(-0.45, 0.45, ribField);
            return Math.clamp(altMask * convFactor * slopeWindow * ribAlign, 0.0, 1.0);
        }
        if (convexity < -1.0 && slope <= 0.58) {
            double hollowFactor = smoothRange(1.0, 3.2, -convexity);
            double slopeWindow = 1.0 - smoothRange(0.48, 0.58, slope);
            double ribField = anisotropicRibField(seed, x, z);
            double asym = TerrainNoise.simplex(seed ^ 0x510a7f31L, x, z, 88.0);
            double tongueBias = 0.55 + 0.45 * smoothRange(-0.65, 0.55, -ribField + 0.22 * asym);
            return -Math.clamp(0.65 * altMask * hollowFactor * slopeWindow * tongueBias, 0.0, 0.65);
        }
        return 0.0;
    }

    private static double anisotropicRibField(long seed, int x, int z) {
        double sx = x / RIB_SECTOR_SIZE;
        double sz = z / RIB_SECTOR_SIZE;
        long ix = (long) Math.floor(sx);
        long iz = (long) Math.floor(sz);
        double fx = sx - ix;
        double fz = sz - iz;
        double ux = fx * fx * (3.0 - 2.0 * fx);
        double uz = fz * fz * (3.0 - 2.0 * fz);

        double w00 = (1.0 - ux) * (1.0 - uz);
        double w10 = ux * (1.0 - uz);
        double w01 = (1.0 - ux) * uz;
        double w11 = ux * uz;

        double n00 = sectorRibNoise(seed, ix, iz, x, z);
        double n10 = sectorRibNoise(seed, ix + 1L, iz, x, z);
        double n01 = sectorRibNoise(seed, ix, iz + 1L, x, z);
        double n11 = sectorRibNoise(seed, ix + 1L, iz + 1L, x, z);

        double norm = Math.sqrt(w00 * w00 + w10 * w10 + w01 * w01 + w11 * w11);
        return Math.clamp((w00 * n00 + w10 * n10 + w01 * n01 + w11 * n11) / norm, -1.0, 1.0);
    }

    private static double sectorRibNoise(long seed, long ix, long iz, int x, int z) {
        double ox = ix * RIB_SECTOR_SIZE;
        double oz = iz * RIB_SECTOR_SIZE;
        double angle = TerrainNoise.simplex(seed ^ 0x51a70b11L, ox, oz, 640.0) * Math.PI;
        double cosA = Math.cos(angle);
        double sinA = Math.sin(angle);
        double dx = x - ox;
        double dz = z - oz;
        double u = dx * cosA + dz * sinA;
        double v = -dx * sinA + dz * cosA;
        long sectorSalt = TerrainNoise.hash(seed ^ 0x51a70b29L, ix, iz);
        double primary = TerrainNoise.simplex(sectorSalt, u / RIB_ANISOTROPY, v, RIB_ACROSS_WAVELENGTH);
        double secondary = TerrainNoise.simplex(sectorSalt ^ 0x9e3779b97f4a7c15L,
            u / (RIB_ANISOTROPY * 0.85), v * 1.35, RIB_ACROSS_WAVELENGTH * 0.65);
        return primary * 0.78 + secondary * 0.22;
    }

    private static double smoothRange(double min, double max, double value) {
        double t = Math.clamp((value - min) / (max - min), 0.0, 1.0);
        return t * t * (3.0 - 2.0 * t);
    }

    /**
     * V10 cooled volcanic stone tongues, compact pale remnant outcrops, and calm lakeshore pebble
     * strips on {@link BiomeKind#VOLCANIC_CALDERA} (pure deterministic world-space query; zero height
     * changes, zero lava simulation, and zero Minecraft bootstrap required).
     *
     * <p>Immediately returns {@link CalderaTongue#NONE} when {@code water_wind_traces} is off, outside
     * {@link BiomeKind#VOLCANIC_CALDERA}, submerged, inside an active lava bowl
     * ({@code volcanoActiveLavaY != NO_WATER}), or on/near active flank lava channels
     * ({@code volcanoLavaChannelAt > 0.22}).
     */
    public static CalderaTongue sampleCalderaTongue(TerrainEngine terrain, long seed,
                                                    TerrainEngine.Column column, int x, int z) {
        if (terrain == null || column == null || !terrain.settings().waterWindTracesEnabled()) {
            return CalderaTongue.NONE;
        }
        if (column.biome() != BiomeKind.VOLCANIC_CALDERA) {
            return CalderaTongue.NONE;
        }
        if (column.waterLevel() > column.height()) {
            return CalderaTongue.NONE;
        }
        if (terrain.volcanoActiveLavaY(x, z) != TerrainEngine.NO_WATER) {
            return CalderaTongue.NONE;
        }
        double lavaCh = terrain.volcanoLavaChannelAt(x, z);
        if (lavaCh > 0.22) {
            return CalderaTongue.NONE;
        }
        double vInf = terrain.volcanoInfluenceAt(x, z);
        if (vInf < 0.18) {
            return CalderaTongue.NONE;
        }
        boolean activeVolcano = terrain.isVolcanoActiveAt(x, z);
        // Never paint anywhere near molten craters, rims, or active lava channel levees on active volcanoes.
        if (activeVolcano && (lavaCh > 0.08 || vInf > 0.86)) {
            return CalderaTongue.NONE;
        }

        CachedVolcanoAnchor anchor = cachedVolcanoCenter(terrain, x, z);
        if (!anchor.found()) {
            return CalderaTongue.NONE;
        }
        int vx = anchor.vx();
        int vz = anchor.vz();
        double dx = x - vx;
        double dz = z - vz;
        double dist = Math.hypot(dx, dz);
        if (dist < 10.0) {
            return CalderaTongue.NONE;
        }

        // 3 well-spaced, gently meandering radial cooled-flow corridors anchored to the caldera center.
        long vSalt = TerrainNoise.hash(seed ^ 0xca1de4a1L, vx, vz);
        double ang = Math.atan2(dz, dx);
        double base0 = TerrainNoise.unit(TerrainNoise.mix(vSalt + 11L)) * (Math.PI * 2.0);
        double bestAbsOffset = Double.POSITIVE_INFINITY;
        long bestFlowSalt = 0L;
        for (int k = 0; k < 3; k++) {
            double jitter = k == 0 ? 0.0
                : (TerrainNoise.unit(TerrainNoise.mix(vSalt + 17L + k * 6L)) - 0.5) * 0.42;
            double sectorAng = base0 + k * (Math.PI * 2.0 / 3.0) + jitter;
            long flowSalt = TerrainNoise.mix(vSalt + 31L * (k + 1));
            double meander = 0.075 * TerrainNoise.simplex(flowSalt + 1L, dist, 19.0, 105.0)
                + 0.028 * TerrainNoise.simplex(flowSalt + 2L, dist, 73.0, 42.0);
            double dAng = Math.atan2(Math.sin(ang - (sectorAng + meander)),
                Math.cos(ang - (sectorAng + meander)));
            double absOff = Math.abs(dAng * dist);
            if (absOff < bestAbsOffset) {
                bestAbsOffset = absOff;
                bestFlowSalt = flowSalt;
            }
        }
        if (bestAbsOffset > 14.5) {
            return CalderaTongue.NONE;
        }

        double wobble = 0.80 * TerrainNoise.simplex(bestFlowSalt + 53L, x, z, 13.0)
            + 0.35 * TerrainNoise.simplex(bestFlowSalt + 59L, x, z, 5.5);

        // Domain A: Inactive inner caldera lakeshore & lower inner rim slopes meeting the calm crater lake.
        if (!activeVolcano && vInf > 0.94) {
            long lakeProbe = nearbyCalmLakeProbe(terrain, x, z);
            if (lakeProbe != NO_LAKE_PROBE) {
                int lakeWaterY = (int) (lakeProbe >> 32);
                int lakeDist = (int) lakeProbe;
                int aboveWater = column.height() - lakeWaterY;
                if (aboveWater >= 0 && aboveWater <= 24) {
                    double splitEdge = 4.3 + wobble * 0.45;
                    double outerEdge = 11.2 + wobble * 0.70;
                    if (lakeDist <= 8 && aboveWater <= 5) {
                        if (bestAbsOffset < splitEdge) {
                            return CalderaTongue.CALM_SHORE_BEACH;
                        }
                        if (bestAbsOffset <= outerEdge) {
                            return CalderaTongue.DARK_TONGUE;
                        }
                        return CalderaTongue.NONE;
                    }
                    if (bestAbsOffset < 3.8 + wobble * 0.40) {
                        return CalderaTongue.PALE_REMNANT;
                    }
                    if (bestAbsOffset >= 4.2 + wobble * 0.40 && bestAbsOffset <= outerEdge) {
                        return CalderaTongue.DARK_TONGUE;
                    }
                }
            }
            return CalderaTongue.NONE;
        }

        // Domain B: Dry caldera flanks (vInf in [0.18, 0.94], slope <= 0.55) widening smoothly downslope
        // and forking into two dark stone tongues around a compact pale remnant rock outcrop.
        double slope = column.slope();
        if (slope > 0.55) {
            return CalderaTongue.NONE;
        }

        double gentle = smoothRange(0.40, 0.14, slope);
        double flankT = smoothRange(0.90, 0.36, vInf);

        // Upper steeper slope: single narrow cooled basalt ribbon (~5..9 blocks wide).
        if (flankT < 0.38) {
            double halfW = 2.5 + 2.0 * (flankT / 0.38) + 1.2 * gentle;
            return bestAbsOffset <= halfW + wobble * 0.70 ? CalderaTongue.DARK_TONGUE : CalderaTongue.NONE;
        }

        // Mid-lower slope: forks into two dark tongues (|offset| in [4.5, 11.5]) around pale remnant (|offset| < 4.0).
        if (flankT <= 0.74) {
            double fork = smoothRange(0.38, 0.58, flankT);
            if (flankT >= 0.42 && flankT <= 0.68) {
                double remT = Math.clamp((flankT - 0.42) / 0.26, 0.0, 1.0);
                double remRadius = 3.7 * Math.sin(Math.PI * remT);
                if (remRadius > 0.55 && bestAbsOffset < remRadius + wobble * 0.40) {
                    return CalderaTongue.PALE_REMNANT;
                }
            }
            double innerEdge = 4.5 * fork;
            double outerEdge = 4.8 + 4.7 * fork + 2.0 * gentle;
            if (bestAbsOffset >= innerEdge + wobble * 0.40 && bestAbsOffset <= outerEdge + wobble * 0.70) {
                return CalderaTongue.DARK_TONGUE;
            }
            return CalderaTongue.NONE;
        }

        // Lower splayed tips & calm dry shoreline beach between the two forked tongue tips.
        double tipFade = 1.0 - smoothRange(0.86, 1.0, flankT);
        double innerEdge = 4.5;
        double outerEdge = (9.5 + 2.0 * gentle) * (0.55 + 0.45 * tipFade);
        if (tipFade > 0.08 && bestAbsOffset >= innerEdge + wobble * 0.40
            && bestAbsOffset <= outerEdge + wobble * 0.70) {
            return CalderaTongue.DARK_TONGUE;
        }
        if (!activeVolcano && bestAbsOffset < innerEdge + wobble * 0.40) {
            boolean calmShore = column.lakeShoreline() > 0.04;
            if (!calmShore && slope <= 0.18) {
                long lakeProbe = nearbyCalmLakeProbe(terrain, x, z);
                if (lakeProbe != NO_LAKE_PROBE) {
                    int lakeWaterY = (int) (lakeProbe >> 32);
                    calmShore = column.height() <= lakeWaterY + 5;
                }
            }
            if (calmShore) {
                return CalderaTongue.CALM_SHORE_BEACH;
            }
        }
        return CalderaTongue.NONE;
    }

    private static CachedVolcanoAnchor cachedVolcanoCenter(TerrainEngine terrain, int x, int z) {
        int tx = Math.floorDiv(x, 128);
        int tz = Math.floorDiv(z, 128);
        int slot = ((tx * 73856093) ^ (tz * 19349663) ^ System.identityHashCode(terrain)) & VOLCANO_CACHE_MASK;
        CachedVolcanoAnchor cached = VOLCANO_CACHE.get(slot);
        if (cached != null && cached.engineRef().get() == terrain && cached.tx() == tx && cached.tz() == tz) {
            return cached;
        }
        int[] hit = terrain.nearestVolcano(tx * 128 + 64, tz * 128 + 64, 1);
        CachedVolcanoAnchor built = hit != null
            ? new CachedVolcanoAnchor(new WeakReference<>(terrain), tx, tz, true, hit[0], hit[2])
            : new CachedVolcanoAnchor(new WeakReference<>(terrain), tx, tz, false, 0, 0);
        VOLCANO_CACHE.set(slot, built);
        return built;
    }

    private static long nearbyCalmLakeProbe(TerrainEngine terrain, int x, int z) {
        int wy = probeCalmLakeRing(terrain, x, z, CALDERA_LAKE_RING_1);
        if (wy != TerrainEngine.NO_WATER) return (((long) wy) << 32) | 2L;
        wy = probeCalmLakeRing(terrain, x, z, CALDERA_LAKE_RING_2);
        if (wy != TerrainEngine.NO_WATER) return (((long) wy) << 32) | 6L;
        wy = probeCalmLakeRing(terrain, x, z, CALDERA_LAKE_RING_3);
        if (wy != TerrainEngine.NO_WATER) return (((long) wy) << 32) | 12L;
        return NO_LAKE_PROBE;
    }

    private static int probeCalmLakeRing(TerrainEngine terrain, int x, int z, int[][] offsets) {
        for (int[] off : offsets) {
            TerrainEngine.Column nc = terrain.sample(x + off[0], z + off[1]);
            if (nc.lake() && nc.waterLevel() > nc.height()) {
                return nc.waterLevel();
            }
        }
        return TerrainEngine.NO_WATER;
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
            return slope <= 0.44;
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
