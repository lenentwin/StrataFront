package dev.stratafront.world;

import dev.stratafront.terrain.BiomeKind;
import dev.stratafront.terrain.CaveZoneSettings;
import dev.stratafront.terrain.Rock;
import dev.stratafront.terrain.TerrainEngine;
import dev.stratafront.terrain.TerrainNoise;
import dev.stratafront.terrain.WorldOption;
import dev.stratafront.terrain.CaveEntrances.Passage;
import dev.stratafront.terrain.RockStrata.Contact;
import dev.stratafront.terrain.TectonicCaveGenerator;
import dev.stratafront.terrain.TectonicCaveGenerator.ChunkCaves;
import dev.stratafront.terrain.TectonicCaveGenerator.Column;
import dev.stratafront.terrain.TectonicCaveGenerator.Interval;
import java.lang.ref.WeakReference;
import java.util.BitSet;
import java.util.List;
import java.util.concurrent.atomic.AtomicReferenceArray;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.GlowLichenBlock;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.PointedDripstoneBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.Fluids;

public final class ColumnBlocks {
    private static final double RIB_SECTOR_SIZE = 256.0;
    private static final double RIB_ALONG_WAVELENGTH = 52.0;
    private static final double RIB_ACROSS_WAVELENGTH = 18.0;
    private static final double RIB_ANISOTROPY = 2.888888888888889;
    private static final int VOLCANO_CACHE_SIZE = 64;
    private static final int VOLCANO_CACHE_MASK = 63;
    static final long HIGH_ORE_GATE_MASK = 15L;
    static final int HIGH_ORE_DX_SHIFT = 4;
    static final long HIGH_ORE_DX_MASK = 63L;
    static final int HIGH_ORE_DZ_SHIFT = 10;
    static final long HIGH_ORE_DZ_MASK = 63L;
    static final int HIGH_ORE_DY_SHIFT = 16;
    static final long HIGH_ORE_DY_MASK = 63L;
    static final int HIGH_ORE_ROLL_SHIFT = 24;
    static final long HIGH_ORE_ROLL_MASK = 0xFFFL;
    static final long DEEP_ORE_GATE_MASK = 31L;
    static final int DEEP_ORE_DX_SHIFT = 5;
    static final long DEEP_ORE_DX_MASK = 63L;
    static final int DEEP_ORE_DZ_SHIFT = 11;
    static final long DEEP_ORE_DZ_MASK = 63L;
    static final int DEEP_ORE_DY_SHIFT = 17;
    static final long DEEP_ORE_DY_MASK = 63L;
    static final int DEEP_ORE_ROLL_SHIFT = 24;
    static final long DEEP_ORE_ROLL_MASK = 0xFFFL;
    private static final AtomicReferenceArray<ColumnBlocks.CachedVolcanoAnchor> VOLCANO_CACHE = new AtomicReferenceArray<>(64);
    private static final ThreadLocal<double[]> PROV_SCRATCH = ThreadLocal.withInitial(() -> new double[2]);
    private static final long NO_LAKE_PROBE = Long.MIN_VALUE;
    private static final int[][] CALDERA_LAKE_RING_1 = new int[][]{{2, 0}, {-2, 0}, {0, 2}, {0, -2}, {2, 2}, {2, -2}, {-2, 2}, {-2, -2}};
    private static final int[][] CALDERA_LAKE_RING_2 = new int[][]{{6, 0}, {-6, 0}, {0, 6}, {0, -6}, {4, 4}, {4, -4}, {-4, 4}, {-4, -4}};
    private static final int[][] CALDERA_LAKE_RING_3 = new int[][]{{12, 0}, {-12, 0}, {0, 12}, {0, -12}, {9, 9}, {9, -9}, {-9, 9}, {-9, -9}};
    private final TerrainEngine terrain;
    private final long seed;
    private final int x;
    private final int z;
    private final TerrainEngine.Column column;
    private final dev.stratafront.terrain.NaturalWonders.Sample wonder;
    private final int waterfallFoot;
    private final BlockState waterCap;
    private final BlockState surface;
    private final BlockState subsoil;
    private final int soilDepth;
    private final int bedrockThickness;
    private final boolean includeCaves;
    private final Column tectonic;
    private final Interval entrance;
    private final BlockState caveHanging;
    private final boolean caveMoss;
    private final boolean glacialCave;
    private final double highOreChance;
    private final int highOreMinY;
    private final boolean deepOreActive;
    private final int deepOreMinY;
    private final double volcanoOreWeight;
    private final boolean alluvialGoldZone;
    private final int volcanoLavaLevel;
    private int oreCellY = Integer.MIN_VALUE;
    private boolean oreCellEligible;
    private double oreHorizontal;
    private double oreCenterY;
    private int oreCellRoll;
    private int deepOreCellY = Integer.MIN_VALUE;
    private boolean deepOreCellEligible;
    private double deepOreHorizontal;
    private double deepOreCenterY;
    private int deepOreCellRoll;

    public static ColumnBlocks sampleExact(
        TerrainEngine terrain, long seed, int x, int z, List<Passage> passages, ChunkCaves chunkCaves
    ) {
        return new ColumnBlocks(terrain, seed, x, z, passages, chunkCaves, true);
    }

    public static ColumnBlocks sampleExact(
        TerrainEngine terrain, long seed, int x, int z, List<Passage> passages, ChunkCaves chunkCaves, boolean includeCaves
    ) {
        return new ColumnBlocks(terrain, seed, x, z, passages, chunkCaves, includeCaves);
    }

    ColumnBlocks(TerrainEngine terrain, long seed, int x, int z, List<Passage> passages) {
        this(terrain, seed, x, z, passages, null, true);
    }

    ColumnBlocks(TerrainEngine terrain, long seed, int x, int z, List<Passage> passages, ChunkCaves chunkCaves) {
        this(terrain, seed, x, z, passages, chunkCaves, true);
    }

    ColumnBlocks(
        TerrainEngine terrain, long seed, int x, int z, List<Passage> passages, ChunkCaves chunkCaves, boolean includeCaves
    ) {
        this.terrain = terrain;
        this.seed = seed;
        this.x = x;
        this.z = z;
        this.includeCaves = includeCaves;
        this.column = terrain.sample(x, z);
        this.wonder = terrain.settings().isV4OrLater() ? terrain.wonderAt(x, z) : dev.stratafront.terrain.NaturalWonders.Sample.NONE;
        int height = this.column.height();
        boolean submerged = this.column.waterLevel() > height;
        this.waterfallFoot = this.column.waterfall() ? Math.max(height + 1, this.column.waterLevel() - this.column.waterfallDrop()) : this.column.waterLevel();
        this.waterCap = this.column.waterfall() && this.suppliedByLip() ? ColumnBlocks.RiverPalette.SPILLING_WATER : this.slopedRiverCap();
        boolean checkCrater = this.column.biome() == BiomeKind.VOLCANIC_CALDERA
            || !submerged && terrain.settings().rule(BiomeKind.VOLCANIC_CALDERA).weight() == 0.0;
        this.volcanoLavaLevel = checkCrater ? terrain.volcanoActiveLavaY(x, z) : Integer.MIN_VALUE;
        ColumnBlocks.SurfaceLayer layer = computeSurfaceLayer(terrain, seed, this.column, x, z);
        this.surface = layer.surface();
        this.subsoil = layer.subsoil();
        this.soilDepth = layer.soilDepth();
        this.bedrockThickness = 1 + (int)(mix(seed ^ x * 8191L ^ z * 131071L) & 3L);
        this.highOreChance = Math.clamp(terrain.settings().option(WorldOption.HIGH_ORE_CHANCE), 0.0, 4.0);
        this.highOreMinY = (int)Math.round(terrain.settings().option(WorldOption.HIGH_ORE_MIN_Y));
        this.deepOreActive = terrain.bounds().minY() < -64;
        this.deepOreMinY = terrain.bounds().minY() + 8;
        if (terrain.settings().isV4OrLater()) {
            this.volcanoOreWeight = terrain.volcanoInfluenceAt(x, z);
            this.alluvialGoldZone = (this.column.riverInfluence() > 0.14 || terrain.terraceGravelAt(x, z) > 0.12)
                && height >= 76;
        } else {
            this.volcanoOreWeight = 0.0;
            this.alluvialGoldZone = false;
        }
        if (!includeCaves || this.wonder.suppressCaves()) {
            this.tectonic = TectonicCaveGenerator.EMPTY_COLUMN;
            this.entrance = null;
            this.glacialCave = false;
            this.caveHanging = ColumnBlocks.Palette.AIR;
            this.caveMoss = false;
            return;
        }
        this.tectonic = terrain.caves().sample(x, z, this.column, chunkCaves);
        Interval opening = null;

        for (Passage passage : passages) {
            Interval sampled = passage.sample(x, z, this.column, terrain.bounds());
            if (sampled != null) {
                opening = opening == null ? sampled : new Interval(Math.min(opening.bottom(), sampled.bottom()), Math.max(opening.top(), sampled.top()));
            }
        }

        this.entrance = opening;
        CaveZoneSettings zoneSettings = terrain.settings().caves().zones();
        this.glacialCave = zoneSettings.enabled()
            && this.column.temperature() <= zoneSettings.coldThreshold()
            && this.column.height() - terrain.bounds().seaLevel() >= zoneSettings.alpineRelief();
        if (this.column.underground().present()) {
            TerrainEngine.UndergroundRiver river = this.column.underground();
            double moss = terrain.settings().option(WorldOption.CAVE_MOSS);
            this.caveMoss = moss > 0.0 && noise(seed ^ 7754273L, x / 7.0, z / 7.0) + 1.0 < moss;
            if (canHangUnderRiverRoof(this.column, this.tectonic, this.entrance, river)) {
                long details = hash(seed ^ 10479021L, x, river.ceiling(), z);
                double pick = (unit(details) + 1.0) * 0.5;
                if (pick < 0.075 * terrain.settings().option(WorldOption.CAVE_LICHEN)) {
                    this.caveHanging = (BlockState)Blocks.GLOW_LICHEN.defaultBlockState().setValue(GlowLichenBlock.getFaceProperty(Direction.UP), true);
                } else if (pick > 1.0 - 0.075 * terrain.settings().option(WorldOption.CAVE_DRIPSTONE)) {
                    this.caveHanging = (BlockState)Blocks.POINTED_DRIPSTONE.defaultBlockState().setValue(PointedDripstoneBlock.TIP_DIRECTION, Direction.DOWN);
                } else {
                    this.caveHanging = ColumnBlocks.Palette.AIR;
                }
            } else {
                this.caveHanging = ColumnBlocks.Palette.AIR;
            }
        } else {
            this.caveHanging = ColumnBlocks.Palette.AIR;
            this.caveMoss = false;
        }
    }

    boolean uniformDeepslate(int startY) {
        int endY = startY + 15;
        if (this.deepOreActive && startY <= -65 && endY >= this.deepOreMinY) {
            return false;
        }
        // Keep deep volcanogenic Cu/Fe veins, wonder rock, alluvial gold, and high ores active (never skip via uniformDeepslate!)
        if (this.volcanoOreWeight > 0.20) {
            return false;
        }
        if (this.wonder.present() && this.wonder.materialCode() != dev.stratafront.terrain.NaturalWonders.MAT_NONE
            && endY >= this.column.height() - 48) {
            return false;
        }
        if (this.alluvialGoldZone && endY >= this.column.height() - 8) {
            return false;
        }
        if (this.highOreChance > 0.01 && endY >= this.highOreMinY) {
            return false;
        }
        double deepslateMargin = this.terrain.settings().isV4OrLater() && this.terrain.settings().waterWindTracesEnabled() ? 10.5 : 7.0;
        if (startY >= this.terrain.bounds().minY() + this.bedrockThickness
            && !(endY >= this.terrain.deepslateBoundaryFor(this.column) - deepslateMargin)
            && (endY < 51 || this.column.height() - endY > 260)
            && endY < this.column.height() - this.soilDepth
            && !overlaps(this.entrance, startY, endY)) {
            if (this.tectonic != null) {
                Interval dome = this.tectonic.chamber();
                if (dome != null && dome.bottom() - 1 <= endY && dome.top() >= startY) {
                    return false;
                }
            }

            TerrainEngine.UndergroundRiver river = this.column.underground();
            if (!this.wonder.suppressCaves() && river.present() && river.bed() <= endY && river.ceiling() + 1 >= startY) {
                return false;
            }

            if (this.tectonic != null) {
                for (Interval fault : this.tectonic.faults()) {
                    if (overlaps(fault, startY - 1, endY + 1)) {
                        return false;
                    }
                }
            }

            return true;
        } else {
            return false;
        }
    }

    boolean uniformWater(int startY) {
        int endY = startY + 15;
        return startY > this.column.height()
            && endY < this.column.waterLevel()
            && endY < this.waterfallFoot
            && this.volcanoLavaLevel <= this.column.height()
            && !this.column.river();
    }

    private static boolean overlaps(Interval interval, int min, int max) {
        return interval != null && interval.bottom() <= max && interval.top() >= min;
    }

    BitSet caveAir(int min) {
        if (this.wonder.suppressCaves()) {
            return new BitSet();
        }
        return buildCaveAir(this.tectonic, this.entrance, this.column.underground(), this.caveHanging.isAir(), min);
    }

    static BitSet caveAirOnly(TerrainEngine terrain, long seed, int x, int z, List<Passage> passages, ChunkCaves chunkCaves, int min) {
        if (terrain.settings().isV4OrLater() && terrain.wonderAt(x, z).suppressCaves()) {
            return new BitSet();
        }
        TerrainEngine.Column col = terrain.sample(x, z);
        Column tec = terrain.caves().sample(x, z, col, chunkCaves);
        Interval opening = null;

        for (int i = 0; i < passages.size(); i++) {
            Interval sampled = passages.get(i).sample(x, z, col, terrain.bounds());
            if (sampled != null) {
                opening = opening == null ? sampled : new Interval(Math.min(opening.bottom(), sampled.bottom()), Math.max(opening.top(), sampled.top()));
            }
        }

        boolean hangingAir = true;
        if (col.underground().present() && canHangUnderRiverRoof(col, tec, opening, col.underground())) {
            long details = hash(seed ^ 10479021L, x, col.underground().ceiling(), z);
            double pick = (unit(details) + 1.0) * 0.5;
            if (pick < 0.075 * terrain.settings().option(WorldOption.CAVE_LICHEN) || pick > 1.0 - 0.075 * terrain.settings().option(WorldOption.CAVE_DRIPSTONE)
                )
             {
                hangingAir = false;
            }
        }

        return buildCaveAir(tec, opening, col.underground(), hangingAir, min);
    }

    private static boolean canHangUnderRiverRoof(TerrainEngine.Column col, Column tec, Interval opening, TerrainEngine.UndergroundRiver river) {
        int ceil = river.ceiling();
        if (ceil - river.water() < 3) {
            return false;
        } else if (ceil + 2 > col.height()) {
            return false;
        } else if (opening == null || !opening.contains(ceil) && !opening.contains(ceil + 1)) {
            int aboveKind = tec.at(ceil + 1);
            return aboveKind != 1 && aboveKind != 5 && aboveKind != 2;
        } else {
            return false;
        }
    }

    private static BitSet buildCaveAir(Column tectonic, Interval entrance, TerrainEngine.UndergroundRiver river, boolean hangingAir, int min) {
        BitSet air = new BitSet();
        if (tectonic == null) {
            return air;
        }

        for (Interval interval : tectonic.faults()) {
            int from = interval.bottom();
            if (tectonic.wet()) {
                from = Math.max(from, tectonic.lava() + 2);
            }

            if (interval.water() != Integer.MIN_VALUE) {
                from = Math.max(from, interval.water() + 1);
            }

            if (interval.lava() != Integer.MIN_VALUE) {
                from = Math.max(from, interval.lava() + 1);
            }

            if (interval.pillar()) {
                for (int y = from; y <= interval.top(); y++) {
                    if (tectonic.at(y) == 1) {
                        int bit = y - min;
                        if (bit >= 0) {
                            air.set(bit);
                        }
                    }
                }
            } else {
                setClamped(air, from - min, interval.top() - min + 1);
            }
        }

        Interval chamber = tectonic.chamber();
        if (chamber != null) {
            clearClamped(air, chamber.bottom() - min, chamber.top() - min + 1);
            int from = tectonic.wet() ? Math.max(chamber.bottom(), tectonic.lava() + 1) : chamber.bottom();
            if (tectonic.pillar()) {
                for (int y = from; y <= chamber.top(); y++) {
                    if (tectonic.at(y) == 1) {
                        int bit = y - min;
                        if (bit >= 0) {
                            air.set(bit);
                        }
                    }
                }
            } else {
                setClamped(air, from - min, chamber.top() - min + 1);
            }
        }

        if (entrance != null) {
            setClamped(air, entrance.bottom() - min, entrance.top() - min + 1);
        }

        if (river.present() && river.ceiling() > river.water()) {
            setClamped(air, river.water() + 1 - min, river.ceiling() - min + (hangingAir ? 1 : 0));
        }

        return air;
    }

    private static void setClamped(BitSet bits, int from, int to) {
        int start = Math.max(0, from);
        if (to > start) {
            bits.set(start, to);
        }
    }

    private static void clearClamped(BitSet bits, int from, int to) {
        int start = Math.max(0, from);
        if (to > start) {
            bits.clear(start, to);
        }
    }

    boolean nearMegacavern(int y) {
        if (this.tectonic == null) {
            return false;
        }
        Interval dome = this.tectonic.chamber();
        return dome != null && y >= dome.bottom() - 2 && y <= dome.top() + 2;
    }

    public TerrainEngine.Column terrainColumn() {
        return this.column;
    }

    Column tectonic() {
        return this.tectonic;
    }

    boolean isGlacialCave() {
        return this.glacialCave;
    }

    public BlockState rockAt(int y) {
        return this.bedrockMaterial(y);
    }

    public BlockState surfaceBlock() {
        return this.surface;
    }

    public BlockState subsoilBlock() {
        return this.subsoil;
    }

    public int soilDepthBlocks() {
        return this.soilDepth;
    }

    public boolean isFullWaterCap() {
        return this.waterCap.is(Blocks.WATER) && (Integer)this.waterCap.getValue(LiquidBlock.LEVEL) == 0;
    }

    public int volcanoLavaLevel() {
        return this.volcanoLavaLevel;
    }

    public boolean hasCaveCarving() {
        if (!this.includeCaves || this.wonder.suppressCaves()) {
            return false;
        }
        return this.entrance != null
            || this.column.underground().present()
            || (this.tectonic != null && (this.tectonic.chamber() != null || this.tectonic.faults().length > 0));
    }

    private BlockState slopedRiverCap() {
        if (this.column.river()
            && !this.column.waterfall()
            && !this.column.lake()
            && this.column.waterLevel() > 63
            && this.column.biome() != BiomeKind.FROZEN_RIVER) {
            double rawFrac = Math.clamp(this.column.hydraulicHead() - this.column.waterLevel(), 0.0, 0.999999);
            double lakeBlend;
            if (this.terrain.settings().isV3OrLater()) {
                // v3: enlarged tiered lakes cast radius-proportional lakeInfluence halos up to hundreds of blocks
                // beyond the shore. Only flatten sloped river surfaces when physically adjacent to a wet lake at
                // the same or higher water level (not across dry outer aprons above a lower lake).
                lakeBlend = this.column.lakeInfluence() > 0.0
                    ? this.terrain.riverLakeMouthBlend(this.x, this.z, this.column.waterLevel())
                    : 0.0;
            } else {
                if (this.column.lakeInfluence() >= 0.08) {
                    return this.waterSource();
                }
                // Smoothly raise sloped river surfaces toward full block height when approaching a lake mouth
                // instead of snapping at lakeInfluence == 0.08.
                double lakeT = Math.clamp(this.column.lakeInfluence() / 0.08, 0.0, 1.0);
                lakeBlend = lakeT * lakeT * lakeT * (lakeT * (lakeT * 6.0 - 15.0) + 10.0);
            }
            double frac = rawFrac + (0.999999 - rawFrac) * lakeBlend;
            int step = Math.clamp((int)Math.floor((1.0 - frac) * 8.0), 0, 7);
            return RiverPalette.SLOPED_RIVER[step];
        } else {
            return this.waterSource();
        }
    }

    public int top() {
        int base = Math.max(Math.max(this.column.waterLevel(), this.volcanoLavaLevel), this.column.height());
        return this.wonder.hasOverhang() ? Math.max(base, this.wonder.overhangTopY()) : base;
    }

    public BlockState at(int y) {
        int depth = this.column.height() - y;
        if (depth < 0) {
            if (this.wonder.hasOverhang() && y >= this.wonder.overhangBottomY() && y <= this.wonder.overhangTopY()) {
                return cenoteOverhangBlock(this.seed, this.x, y, this.z, this.wonder.overhangTopY(), this.wonder.overhangBottomY());
            }
            if (this.volcanoLavaLevel > this.column.height() && y <= this.volcanoLavaLevel) {
                return CaveLiquids.lava();
            } else if (y > this.column.waterLevel()) {
                return ColumnBlocks.Palette.AIR;
            } else if (y == this.column.waterLevel()) {
                return this.waterCap;
            } else {
                return y >= this.waterfallFoot ? ColumnBlocks.RiverPalette.FALLING_WATER : this.waterSource();
            }
        } else {
            if (y < this.terrain.bounds().minY() + this.bedrockThickness) {
                return ColumnBlocks.Palette.BEDROCK;
            }
            if (!this.includeCaves || this.tectonic == null) {
                if (depth == 0) {
                    return this.surface;
                }
                return depth > this.soilDepth ? this.bedrockMaterial(y) : this.subsoil;
            }

            TerrainEngine.UndergroundRiver river = this.column.underground();
            if (!this.wonder.suppressCaves() && river.present() && y > river.bed() && y <= river.ceiling()) {
                if (y <= river.water()) {
                    return y < river.water() && river.waterfallDrop() > 0 && y > river.water() - river.waterfallDrop()
                        ? ColumnBlocks.RiverPalette.FALLING_WATER
                        : RiverPalette.RIVER_SOURCE;
                } else {
                    return y == river.ceiling() && y - river.water() >= 3 ? this.caveHanging : ColumnBlocks.Palette.AIR;
                }
            } else {
                if (this.entrance != null && this.entrance.contains(y)) {
                    return ColumnBlocks.Palette.AIR;
                }

                if (!river.present() || !this.caveMoss || y != river.bed() && y != river.ceiling() + 1) {
                    switch (this.tectonic.at(y)) {
                        case 1:
                            return ColumnBlocks.Palette.AIR;
                        case 2:
                            return CaveLiquids.lava();
                        case 3:
                            return (organicCell(this.seed ^ 29090L, this.x, y, this.z, 3) & 7L) < 5L
                                ? Blocks.BASALT.defaultBlockState()
                                : Blocks.BLACKSTONE.defaultBlockState();
                        case 4:
                            return switch ((int)(organicCell(this.seed ^ 37315L, this.x, y, this.z, 3) & 3L)) {
                                case 0 -> Blocks.OBSIDIAN.defaultBlockState();
                                case 1 -> Blocks.BASALT.defaultBlockState();
                                default -> Blocks.MAGMA_BLOCK.defaultBlockState();
                            };
                        case 5:
                            // In v4+, keep meandering subglacial rivers openly flowing while leaving frozen cavern lakes iced
                            if (this.terrain.settings().isV4OrLater() && this.tectonic.isGlacialStreamAt(y)) {
                                return CaveLiquids.water();
                            }
                            return (this.glacialCave || this.tectonic.hasKindAt(y, (byte)5)) && y == this.tectonic.waterSurfaceAt(y)
                                ? Blocks.ICE.defaultBlockState()
                                : CaveLiquids.water();
                        case 6:
                            if (this.glacialCave) {
                                return (organicCell(this.seed ^ 118306L, this.x, y, this.z, 2) & 3L) == 0L
                                    ? Blocks.BLUE_ICE.defaultBlockState()
                                    : Blocks.PACKED_ICE.defaultBlockState();
                            }
                            if (this.terrain.settings().isV4OrLater() && depth >= 8) {
                                BlockState karstGem = this.karstGemDeposit(y);
                                if (karstGem != null) {
                                    return karstGem;
                                }
                            }
                            return switch ((int)(organicCell(this.seed ^ 20967L, this.x, y, this.z, 3) & 7L)) {
                                case 0, 1, 2 -> Blocks.DRIPSTONE_BLOCK.defaultBlockState();
                                case 3, 4 -> Blocks.CALCITE.defaultBlockState();
                                default -> Blocks.TUFF.defaultBlockState();
                            };
                        case 7:
                            long bitsxx = organicCell(this.seed ^ 19066L, this.x, y, this.z, 2);
                            if ((bitsxx & 31L) == 0L && y < 53) {
                                return Blocks.MAGMA_BLOCK.defaultBlockState();
                            }
                            return switch ((int)(bitsxx & 7L)) {
                                case 0, 1, 2 -> Blocks.BASALT.defaultBlockState();
                                case 3, 4 -> Blocks.BLACKSTONE.defaultBlockState();
                                case 5 -> Blocks.SMOOTH_BASALT.defaultBlockState();
                                default -> Blocks.TUFF.defaultBlockState();
                            };
                        case 8:
                            long bitsx = organicCell(this.seed ^ 631166L, this.x, y, this.z, 2);
                            int pickx = (int)(bitsx & 63L);
                            if (pickx < 26) {
                                return Blocks.MAGMA_BLOCK.defaultBlockState();
                            } else if (pickx < 40) {
                                return Blocks.BLACKSTONE.defaultBlockState();
                            } else if (pickx < 52) {
                                return Blocks.BASALT.defaultBlockState();
                            } else if (pickx < 59) {
                                return Blocks.OBSIDIAN.defaultBlockState();
                            } else {
                                if (pickx < 62) {
                                    return Blocks.CRYING_OBSIDIAN.defaultBlockState();
                                }

                                return Blocks.GILDED_BLACKSTONE.defaultBlockState();
                            }
                        case 9:
                            long bits = organicCell(this.seed ^ 118391L, this.x, y, this.z, 2);
                            int pick = (int)(bits & 15L);
                            if (pick < 7) {
                                return Blocks.PACKED_ICE.defaultBlockState();
                            } else if (pick < 11) {
                                return Blocks.BLUE_ICE.defaultBlockState();
                            } else {
                                if (pick < 14) {
                                    return Blocks.SNOW_BLOCK.defaultBlockState();
                                }

                                return Blocks.CALCITE.defaultBlockState();
                            }
                        case 10:
                            return (organicCell(this.seed ^ 118289L, this.x, y, this.z, 2) & 3L) <= 1L
                                ? Blocks.BLUE_ICE.defaultBlockState()
                                : Blocks.PACKED_ICE.defaultBlockState();
                        default:
                            if (depth == 0) {
                                return this.surface;
                            } else if (depth > this.soilDepth) {
                                BlockState host = this.bedrockMaterial(y);
                                boolean wonderRock = this.wonder.present()
                                    && this.wonder.materialCode() != dev.stratafront.terrain.NaturalWonders.MAT_NONE
                                    && depth <= 48;
                                BlockState deposit = null;
                                if (!wonderRock) {
                                    if (this.terrain.settings().isV4OrLater()) {
                                        if (this.alluvialGoldZone && depth <= 8) {
                                            deposit = this.alluvialGoldDeposit(y, host);
                                        }
                                        if (deposit == null && this.volcanoOreWeight > 0.20 && depth >= 3) {
                                            deposit = this.volcanogenicDeposit(y, host);
                                        }
                                    }
                                    if (deposit == null && this.deepOreActive && y <= -65 && y >= this.deepOreMinY) {
                                        deposit = this.deepOre(y, host);
                                    } else if (deposit == null && this.highOreChance > 0.01) {
                                        if (y >= this.highOreMinY) {
                                            deposit = this.highOre(y, host, false);
                                        } else if (y > 384 && this.terrain.bounds().height() > 1000) {
                                            deposit = this.highOre(y, host, true);
                                        }
                                    }
                                }
                                return deposit != null ? deposit : host;
                            } else {
                                if (this.terrain.settings().isV4OrLater()
                                    && !this.wonder.present()
                                    && this.alluvialGoldZone
                                    && depth >= 1
                                    && depth <= 4) {
                                    BlockState placer = this.alluvialGoldDeposit(y, this.subsoil);
                                    if (placer != null) {
                                        return placer;
                                    }
                                }
                                return !this.wonder.suppressCaves()
                                        && this.column.underground().present()
                                        && y <= this.column.underground().ceiling() + 2
                                    ? this.bedrockMaterial(y)
                                    : this.subsoil;
                            }
                    }
                } else {
                    return Blocks.MOSSY_COBBLESTONE.defaultBlockState();
                }
            }
        }
    }

    private BlockState alluvialGoldDeposit(int y, BlockState host) {
        // Placer gold pay-streaks concentrated in highland river gravel/sand bars & point-bar bends
        BlockState oreHost = resolveAlluvialGoldHost(host);
        if (oreHost == null) {
            return null;
        }
        double streak = TerrainNoise.simplex(this.seed ^ 0x414C4C5556L, this.x, this.z, 15.0);
        if (streak < 0.42) {
            return null;
        }
        long cell = organicCell(this.seed ^ 0x474F4C44L, this.x, y, this.z, 2);
        double chance = 0.085 * Math.clamp((streak - 0.42) / 0.45, 0.25, 1.0);
        if (unit01(hash(this.seed ^ 0x504C4143L, this.x, y, this.z)) < chance && (cell & 3L) == 0L) {
            return StrataOreBlocks.forHost(oreHost, StrataOreBlocks.Ore.GOLD, y);
        }
        return null;
    }

    private static BlockState resolveAlluvialGoldHost(BlockState host) {
        if (host.is(Blocks.GRAVEL)
            || host.is(Blocks.SAND)
            || host.is(Blocks.RED_SAND)
            || host.is(Blocks.DIRT)
            || host.is(Blocks.COARSE_DIRT)
            || host.is(Blocks.ROOTED_DIRT)
            || host.is(Blocks.CLAY)
            || host.is(Blocks.MUD)) {
            return Blocks.COBBLESTONE.defaultBlockState();
        }
        if (host.is(Blocks.STONE)
            || host.is(Blocks.COBBLESTONE)
            || host.is(Blocks.ANDESITE)
            || host.is(Blocks.DIORITE)
            || host.is(Blocks.GRANITE)
            || host.is(Blocks.DEEPSLATE)
            || host.is(Blocks.COBBLED_DEEPSLATE)
            || host.is(Blocks.TUFF)) {
            return host;
        }
        return null;
    }

    private BlockState volcanogenicDeposit(int y, BlockState host) {
        // Never pollute Yellowstone geothermal crusts/pools or incompatible volcanic/ice/wonder hosts
        if (this.column.biome() == BiomeKind.YELLOWSTONE_BASIN && this.column.height() - y <= 16) {
            return null;
        }
        BlockState oreHost = resolveVolcanicOreHost(host);
        if (oreHost == null) {
            return null;
        }
        // Inclined hydrothermal Cu/Fe veins concentrated in volcanic edifices (volcanoInfluence > 0.20)
        double veinPlane = Math.abs(TerrainNoise.simplex(this.seed ^ 0x564F4C434FL, this.x + y * 0.42, this.z - y * 0.35, 18.0));
        if (veinPlane > 0.085) {
            return null;
        }
        double pocket = TerrainNoise.simplex(this.seed ^ 0x564F4C504BL, this.x * 0.8 - y * 0.5, this.z * 0.8 + y * 0.5, 9.5);
        double intensity = Math.clamp((this.volcanoOreWeight - 0.20) / 0.50, 0.20, 1.0);
        if (pocket < 0.54 - 0.24 * intensity) {
            return null;
        }
        double r = unit01(hash(this.seed ^ 0x564F4C4FL, this.x, y, this.z));
        if (r > 0.42 + 0.28 * intensity) {
            return null;
        }
        StrataOreBlocks.Ore ore;
        if (y >= 20) {
            ore = r < 0.28 ? StrataOreBlocks.Ore.COPPER : StrataOreBlocks.Ore.IRON;
        } else {
            ore = r < 0.24 ? StrataOreBlocks.Ore.IRON : (r < 0.36 ? StrataOreBlocks.Ore.COPPER : StrataOreBlocks.Ore.REDSTONE);
        }
        return StrataOreBlocks.forHost(oreHost, ore, y);
    }

    private static BlockState resolveVolcanicOreHost(BlockState host) {
        if (host.is(Blocks.BASALT) || host.is(Blocks.SMOOTH_BASALT) || host.is(Blocks.BLACKSTONE)) {
            return Blocks.DEEPSLATE.defaultBlockState();
        }
        if (host.is(Blocks.STONE)
            || host.is(Blocks.COBBLESTONE)
            || host.is(Blocks.ANDESITE)
            || host.is(Blocks.DIORITE)
            || host.is(Blocks.GRANITE)
            || host.is(Blocks.DEEPSLATE)
            || host.is(Blocks.COBBLED_DEEPSLATE)
            || host.is(Blocks.TUFF)
            || host.is(Blocks.DRIPSTONE_BLOCK)) {
            return host;
        }
        return null;
    }

    private BlockState karstGemDeposit(int y) {
        // Karst geodes (amethyst + calcite rind) and emerald/lapis pockets along tectonic faults & karst walls
        long pocketHash = organicCell(this.seed ^ 0x4B41525354L, this.x, y, this.z, 5);
        int bucket = (int) (pocketHash & 31L);
        if (bucket == 0) {
            // Amethyst geode core lined with calcite
            long fine = hash(this.seed ^ 0x414D455448L, this.x, y, this.z);
            int f = (int) (fine & 15L);
            if (f == 0) {
                return Blocks.BUDDING_AMETHYST.defaultBlockState();
            }
            return f < 10 ? Blocks.AMETHYST_BLOCK.defaultBlockState() : Blocks.CALCITE.defaultBlockState();
        }
        if (bucket == 1) {
            long fine = hash(this.seed ^ 0x47454D53L, this.x, y, this.z);
            if ((fine & 7L) < 3L) {
                BlockState host = this.bedrockMaterial(y);
                StrataOreBlocks.Ore gem = y >= 55 ? StrataOreBlocks.Ore.EMERALD : StrataOreBlocks.Ore.LAPIS;
                return StrataOreBlocks.forHost(host, gem, y);
            }
        }
        return null;
    }

    private BlockState waterSource() {
        return this.column.river() ? RiverPalette.RIVER_SOURCE : ColumnBlocks.Palette.WATER;
    }

    int waterfallFoot() {
        return this.waterfallFoot;
    }

    private boolean suppliedByLip() {
        double flowX = this.column.waterfallX();
        double flowZ = this.column.waterfallZ();
        int stepX = Math.abs(flowX) > 0.25 ? (int)Math.signum(flowX) : 0;
        int stepZ = Math.abs(flowZ) > 0.25 ? (int)Math.signum(flowZ) : 0;
        if (stepX != 0 && this.isCrest(this.terrain.sample(this.x - stepX, this.z))) {
            return true;
        }
        if (stepZ != 0 && this.isCrest(this.terrain.sample(this.x, this.z - stepZ))) {
            return true;
        }
        return stepX != 0 && stepZ != 0 && this.isCrest(this.terrain.sample(this.x - stepX, this.z - stepZ));
    }

    private boolean isCrest(TerrainEngine.Column neighbor) {
        if (neighbor.height() >= neighbor.waterLevel()) {
            return false;
        }
        int deltaY = neighbor.waterLevel() - this.column.waterLevel();
        if (deltaY == 0) {
            return !neighbor.waterfall();
        }
        return deltaY == 1;
    }

    private BlockState bedrockMaterial(int y) {
        return bedrockMaterial(this.terrain, this.x, y, this.z, this.column);
    }

    private static BlockState cenoteOverhangBlock(long seed, int x, int y, int z, int topY, int botY) {
        long h = hash(seed ^ 0x43454E4FL, x, y, z);
        double u = unit01(h);
        if (y == topY) {
            return u < 0.62 ? Blocks.MOSS_BLOCK.defaultBlockState() : Blocks.GRASS_BLOCK.defaultBlockState();
        }
        if (y == topY - 1) {
            return u < 0.45 ? Blocks.MOSSY_COBBLESTONE.defaultBlockState() : Blocks.ROOTED_DIRT.defaultBlockState();
        }
        if (y == botY) {
            return u < 0.35 ? Blocks.DRIPSTONE_BLOCK.defaultBlockState() : (u < 0.65 ? Blocks.MOSSY_COBBLESTONE.defaultBlockState() : Blocks.CALCITE.defaultBlockState());
        }
        return u < 0.28 ? Blocks.CALCITE.defaultBlockState() : (u < 0.60 ? Blocks.STONE.defaultBlockState() : Blocks.DRIPSTONE_BLOCK.defaultBlockState());
    }

    public static BlockState bedrockAt(TerrainEngine terrain, int x, int y, int z, TerrainEngine.Column column) {
        return bedrockMaterial(terrain, x, y, z, column);
    }

    static BlockState bedrockMaterial(TerrainEngine terrain, int x, int y, int z, TerrainEngine.Column column) {
        boolean v4 = terrain.settings().isV4OrLater();
        if (v4) {
            dev.stratafront.terrain.NaturalWonders.Sample w = terrain.wonderAt(x, z);
            if (w.present() && w.materialCode() != dev.stratafront.terrain.NaturalWonders.MAT_NONE && column.height() - y <= 48) {
                int mc = w.materialCode();
                if (mc == dev.stratafront.terrain.NaturalWonders.MAT_TRAVERTINE_RIM
                    || mc == dev.stratafront.terrain.NaturalWonders.MAT_TRAVERTINE_POOL
                    || mc == dev.stratafront.terrain.NaturalWonders.MAT_TRAVERTINE_VENT
                    || (mc == dev.stratafront.terrain.NaturalWonders.MAT_TRAVERTINE_EDGE && column.height() - y <= 8)) {
                    double wave = TerrainNoise.simplex(9703L, x * 0.6 + y * 0.3, z * 0.6 - y * 0.25, 11.0) * 1.4
                        + (unit01(hash(9707L, x, y, z)) - 0.5) * 0.7;
                    int band = Math.floorMod((int) Math.round(y + wave), 4);
                    return switch (band) {
                        case 0, 2 -> StrataSpecialBlocks.travertine();
                        case 1 -> Blocks.CALCITE.defaultBlockState();
                        default -> Blocks.SMOOTH_SANDSTONE.defaultBlockState();
                    };
                }
                if (mc == dev.stratafront.terrain.NaturalWonders.MAT_BASALT_COL
                    || mc == dev.stratafront.terrain.NaturalWonders.MAT_BASALT_WET) {
                    double pick = TerrainNoise.unit(TerrainNoise.mix(w.hexSalt() + 19L));
                    if (y <= 65) {
                        return pick < 0.55 ? Blocks.BLACKSTONE.defaultBlockState() : Blocks.POLISHED_BLACKSTONE.defaultBlockState();
                    }
                    return pick < 0.48 ? Blocks.BASALT.defaultBlockState() : (pick < 0.80 ? Blocks.SMOOTH_BASALT.defaultBlockState() : Blocks.POLISHED_BASALT.defaultBlockState());
                }
                if (mc == dev.stratafront.terrain.NaturalWonders.MAT_BASALT_EDGE && column.height() - y <= 10) {
                    double n = TerrainNoise.simplex(9721L, x + y * 0.4, z - y * 0.4, 9.0)
                        + (unit01(hash(9723L, x, y, z)) - 0.5) * 0.22;
                    return n > 0.25 ? Blocks.BASALT.defaultBlockState() : (n < -0.25 ? Blocks.TUFF.defaultBlockState() : Blocks.SMOOTH_BASALT.defaultBlockState());
                }
                if (mc == dev.stratafront.terrain.NaturalWonders.MAT_SALT_RIDGE
                    || mc == dev.stratafront.terrain.NaturalWonders.MAT_SALT_FLOOR
                    || mc == dev.stratafront.terrain.NaturalWonders.MAT_SALT_PINK
                    || (mc == dev.stratafront.terrain.NaturalWonders.MAT_SALT_EDGE && column.height() - y <= 6)) {
                    double sn = TerrainNoise.simplex(9727L, x * 0.7 + y * 0.5, z * 0.7 - y * 0.4, 9.0)
                        + (unit01(hash(9729L, x, y, z)) - 0.5) * 0.35;
                    if (mc == dev.stratafront.terrain.NaturalWonders.MAT_SALT_PINK) {
                        return sn > -0.10 ? StrataSpecialBlocks.pinkSaltBlock() : StrataSpecialBlocks.saltBlock();
                    }
                    return sn > -0.05 ? StrataSpecialBlocks.saltBlock() : Blocks.CALCITE.defaultBlockState();
                }
                if (mc == dev.stratafront.terrain.NaturalWonders.MAT_CENOTE_WALL
                    || mc == dev.stratafront.terrain.NaturalWonders.MAT_CENOTE_BED) {
                    double n = TerrainNoise.simplex(9711L, x + y * 0.6, z - y * 0.4, 10.0)
                        + (unit01(hash(9713L, x, y, z)) - 0.5) * 0.20;
                    return n > 0.25 ? Blocks.CALCITE.defaultBlockState() : (n < -0.25 ? Blocks.DRIPSTONE_BLOCK.defaultBlockState() : Blocks.MOSSY_COBBLESTONE.defaultBlockState());
                }
            }
        }
        BiomeKind kind = column.biome();
        int depth = column.height() - y;
        boolean contactActive = terrain.settings().waterWindTracesEnabled() && depth >= 0 && depth <= 160;
        if (depth >= 0 && depth <= 260 && y >= 51) {
            if (kind == BiomeKind.YELLOWSTONE_BASIN && depth <= 42) {
                double ysCore = terrain.yellowstoneStrengthAt(x, z, column);
                double n = TerrainNoise.simplex(9733L, x * 0.75 + y * 0.45, z * 0.75 - y * 0.35, 14.0);
                // Smoothly fade geothermal rock bands near the basin border (no sudden underground rock wall)
                if (ysCore > 0.32 + 0.18 * n) {
                    if (n > 0.34) {
                        return StrataSpecialBlocks.travertine();
                    }
                    if (n > 0.06) {
                        return Blocks.TUFF.defaultBlockState();
                    }
                    return n < -0.32 ? Blocks.CALCITE.defaultBlockState() : Blocks.ANDESITE.defaultBlockState();
                }
            }
            if (kind == BiomeKind.SALT_DESERT && depth <= 16) {
                double saltCore = 1.0 - TerrainNoise.smoother(0.15, 0.85, column.ecotone());
                double n = TerrainNoise.simplex(9743L, x * 0.7 + y * 0.3, z * 0.7 - y * 0.3, 18.0);
                if (saltCore > 0.30 + 0.20 * n) {
                    if (n > 0.25) {
                        return StrataSpecialBlocks.saltBlock();
                    }
                    return n < -0.35 ? Blocks.SANDSTONE.defaultBlockState() : Blocks.CALCITE.defaultBlockState();
                }
            }
            if (kind == BiomeKind.WHITE_CLIFFS && depth <= 140) {
                if (contactActive) {
                    Contact contact = terrain.rockContactAt(x, y, z, column);
                    if (contact.inLens()) {
                        if (contact.darkAccent()) {
                            return contact.strength() > 0.55 ? Blocks.TUFF.defaultBlockState() : Blocks.ANDESITE.defaultBlockState();
                        }

                        return contact.strength() > 0.5 ? Blocks.ANDESITE.defaultBlockState() : Blocks.STONE.defaultBlockState();
                    }
                }

                double macro = TerrainNoise.simplex(9401L, x * 0.65 + y * 0.3, z * 0.65 - y * 0.22, 42.0);
                double streak = TerrainNoise.simplex(9407L, x * 1.15, z * 1.15 + y * 0.16, 16.0);
                double grain = TerrainNoise.simplex(9411L, x + y * 0.7, z - y * 0.6, 6.0);
                double m = macro * 0.58 + streak * 0.28 + grain * 0.14
                    + (v4 ? (unit01(hash(9413L, x, y, z)) - 0.5) * 0.12 : 0.0);
                double highFade = Math.clamp((y - 171) / 56.0, 0.0, 1.0);
                double edgeBlend = Math.max(column.ecotone() * 0.85, highFade);
                double chalkDrive = m - edgeBlend * 0.92;
                if (y <= 69 && chalkDrive < -0.1) {
                    return Blocks.TUFF.defaultBlockState();
                }

                if (chalkDrive < -0.78) {
                    return Blocks.ANDESITE.defaultBlockState();
                }

                if (chalkDrive < -0.48) {
                    return Blocks.STONE.defaultBlockState();
                }

                if (chalkDrive < -0.12) {
                    return Blocks.DIORITE.defaultBlockState();
                }

                if (m < -0.56) {
                    return Blocks.TUFF.defaultBlockState();
                }

                return Blocks.CALCITE.defaultBlockState();
            }

            if (kind == BiomeKind.BRYCE_HOODOOS && depth <= 56) {
                double bandBlend = v4
                    ? TerrainNoise.simplex(9421L, x * 0.8 + y * 0.35, z * 0.8 - y * 0.25, 11.0) * 0.55
                        + (unit01(hash(9423L, x, y, z)) - 0.5) * 0.70
                    : 0.0;
                int band = Math.floorMod((int) Math.round(y + column.strataOffset() * 0.18 + bandBlend), 15);

                return switch (band) {
                    case 0, 1 -> ((Block)Blocks.DYED_TERRACOTTA.red()).defaultBlockState();
                    case 2, 3, 4 -> ((Block)Blocks.DYED_TERRACOTTA.orange()).defaultBlockState();
                    case 5 -> ((Block)Blocks.DYED_TERRACOTTA.white()).defaultBlockState();
                    case 6, 7 -> Blocks.PACKED_MUD.defaultBlockState();
                    case 8, 9 -> ((Block)Blocks.DYED_TERRACOTTA.yellow()).defaultBlockState();
                    case 10, 11 -> Blocks.TERRACOTTA.defaultBlockState();
                    default -> Blocks.RED_SANDSTONE.defaultBlockState();
                };
            }

            if (kind == BiomeKind.TSINGY_SPIRES && depth <= 34) {
                double lift = terrain.tsingyLiftAt(x, z, column);
                double bandBlend = v4
                    ? TerrainNoise.simplex(9431L, x * 0.8 + y * 0.35, z * 0.8 - y * 0.25, 11.0) * 0.50
                        + (unit01(hash(9433L, x, y, z)) - 0.5) * 0.65
                    : 0.0;
                int stratum = Math.floorMod((int) Math.round(y + column.strataOffset() * 0.14 + bandBlend), 10);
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
                        default -> Blocks.STONE.defaultBlockState();
                        case 8 -> Blocks.DIORITE.defaultBlockState();
                    };
                }
                return switch (stratum) {
                    case 0, 1, 2, 3 -> Blocks.TUFF.defaultBlockState();
                    case 4, 5, 6 -> Blocks.ANDESITE.defaultBlockState();
                    default -> Blocks.STONE.defaultBlockState();
                };
            }

            if (kind == BiomeKind.YOSEMITE_VALLEY && depth <= 180 && column.slope() > 0.34) {
                boolean v3CleanRock = terrain.settings().isV3OrLater();
                if (contactActive && !v3CleanRock) {
                    Contact contact = terrain.rockContactAt(x, y, z, column);
                    if (contact.inLens()) {
                        return contact.darkAccent()
                            ? (contact.strength() > 0.52 ? Blocks.TUFF.defaultBlockState() : Blocks.ANDESITE.defaultBlockState())
                            : Blocks.DIORITE.defaultBlockState();
                    }
                }

                if (v3CleanRock) {
                    double macro = TerrainNoise.simplex(9301L, x * 0.55 + y * 0.32, z * 0.55 - y * 0.24, 135.0);
                    double streak = TerrainNoise.simplex(9307L, x * 0.9, z * 0.9 + y * 0.2, 52.0);
                    double blend3d = v4
                        ? TerrainNoise.simplex(9313L, x + y * 0.65, z - y * 0.55, 12.0) * 0.050
                            + (unit01(hash(9317L, x, y, z)) - 0.5) * 0.105
                        : 0.0;
                    double mix = macro * 0.72 + streak * 0.28 + blend3d - terrain.mountainIncisionAt(x, z) * 0.30;
                    if (mix < -0.45) {
                        return Blocks.DEEPSLATE.defaultBlockState();
                    }
                    if (mix < -0.12) {
                        return Blocks.TUFF.defaultBlockState();
                    }
                    return mix < 0.26 ? Blocks.ANDESITE.defaultBlockState() : Blocks.STONE.defaultBlockState();
                }

                double macro = TerrainNoise.simplex(9301L, x * 0.65 + y * 0.35, z * 0.65 - y * 0.25, 58.0);
                double streak = TerrainNoise.simplex(9307L, x * 1.15, z * 1.15 + y * 0.18, 20.0);
                double grain = TerrainNoise.simplex(9311L, x + y * 0.8, z - y * 0.6, 6.5);
                double mix = macro * 0.62 + streak * 0.26 + grain * 0.12 - terrain.mountainIncisionAt(x, z) * 0.28;
                if (mix > 0.3) {
                    return Blocks.DIORITE.defaultBlockState();
                }

                if (mix > -0.18) {
                    return Blocks.STONE.defaultBlockState();
                }

                if (mix > -0.48) {
                    return Blocks.ANDESITE.defaultBlockState();
                }

                return mix < -0.66 ? Blocks.TUFF.defaultBlockState() : Blocks.GRANITE.defaultBlockState();
            }

            if (kind == BiomeKind.SEA_CLIFFS && depth <= 180) {
                boolean warmDry = column.temperature() > 0.42 && column.humidity() < -0.05;
                if (contactActive) {
                    Contact contact = terrain.rockContactAt(x, y, z, column);
                    if (contact.inLens()) {
                        if (warmDry) {
                            return contact.darkAccent() ? Blocks.TERRACOTTA.defaultBlockState() : Blocks.PACKED_MUD.defaultBlockState();
                        }

                        if (contact.darkAccent()) {
                            return contact.strength() > 0.5 ? Blocks.DEEPSLATE.defaultBlockState() : Blocks.TUFF.defaultBlockState();
                        }

                        return contact.strength() > 0.45 ? Blocks.DIORITE.defaultBlockState() : Blocks.STONE.defaultBlockState();
                    }
                }

                double tiltY = y * 0.48 + x * 0.22 - z * 0.18 + column.strataOffset() * 0.3;
                double mass = TerrainNoise.simplex(9451L, x * 0.6 + tiltY * 0.38, z * 0.6 - tiltY * 0.3, 48.0);
                double streak = TerrainNoise.simplex(9457L, x * 1.12, z * 1.12 + y * 0.14, 18.0);
                double grain = TerrainNoise.simplex(9461L, x + y * 0.75, z - y * 0.65, 6.5);
                double waveWet = y <= 72 ? -0.34 * (1.0 - Math.max(0.0, (y - 63) / 9.0)) : 0.0;
                double m = mass * 0.58 + streak * 0.28 + grain * 0.14 + waveWet
                    + (v4 ? (unit01(hash(9463L, x, y, z)) - 0.5) * 0.11 : 0.0);
                if (warmDry) {
                    if (m < -0.42) {
                        return Blocks.TERRACOTTA.defaultBlockState();
                    }

                    if (m < -0.12) {
                        return Blocks.PACKED_MUD.defaultBlockState();
                    }

                    if (m < 0.24) {
                        return Blocks.SMOOTH_SANDSTONE.defaultBlockState();
                    }

                    return Blocks.SANDSTONE.defaultBlockState();
                }

                if (m < -0.52) {
                    return Blocks.DEEPSLATE.defaultBlockState();
                }

                if (m < -0.18) {
                    return Blocks.TUFF.defaultBlockState();
                }

                if (m < 0.22) {
                    return Blocks.ANDESITE.defaultBlockState();
                }

                if (m > 0.54 && y <= 79) {
                    return Blocks.COBBLESTONE.defaultBlockState();
                }

                if (m > 0.44 && column.temperature() > -0.35 && column.temperature() < 0.5 && column.humidity() > -0.1) {
                    return Blocks.DIORITE.defaultBlockState();
                }

                return Blocks.STONE.defaultBlockState();
            }

            double volCutY = v4
                ? 93.0 + TerrainNoise.simplex(9119L, x * 0.7, z * 0.7, 22.0) * 6.0 + (unit01(hash(9121L, x, y, z)) - 0.5) * 4.0
                : 93.0;
            if (y >= volCutY && depth <= 96) {
                double vInf = terrain.volcanoInfluenceAt(x, z);
                if (vInf > 0.14) {
                    double edgeNoise = 0.5 + 0.5 * TerrainNoise.simplex(9117L, x, z, 36.0);
                    double blendDrive = vInf + (edgeNoise - 0.5) * 0.34;
                    if (blendDrive > 0.3) {
                        double patchA = TerrainNoise.simplex(9101L, x * 0.7 + y * 0.25, z * 0.7 - y * 0.2, 26.0);
                        double patchB = TerrainNoise.simplex(9107L, x, z + y * 0.35, 11.0);
                        double rockMix = patchA * 0.68 + patchB * 0.32
                            + (v4 ? (unit01(hash(9109L, x, y, z)) - 0.5) * 0.12 : 0.0);
                        double lavaCh = terrain.volcanoLavaChannelAt(x, z);
                        if (lavaCh > 0.56 && depth == 0) {
                            return CaveLiquids.lava();
                        }

                        if (lavaCh > 0.22 && depth <= 1) {
                            if (lavaCh > 0.44 && rockMix > 0.22) {
                                return Blocks.MAGMA_BLOCK.defaultBlockState();
                            }

                            return rockMix > -0.15 ? Blocks.OBSIDIAN.defaultBlockState() : Blocks.BLACKSTONE.defaultBlockState();
                        }

                        if (terrain.isVolcanoActiveAt(x, z)
                            && depth <= 2
                            && terrain.volcanoActiveLavaY(x, z) != Integer.MIN_VALUE
                            && y <= terrain.volcanoActiveLavaY(x, z) + 3
                            && rockMix > 0.32) {
                            return Blocks.MAGMA_BLOCK.defaultBlockState();
                        }

                        if (rockMix < -0.34) {
                            return Blocks.BLACKSTONE.defaultBlockState();
                        }

                        if (rockMix < -0.04) {
                            return Blocks.SMOOTH_BASALT.defaultBlockState();
                        }

                        if (rockMix < 0.24) {
                            return Blocks.BASALT.defaultBlockState();
                        }

                        if (rockMix < 0.48) {
                            return Blocks.TUFF.defaultBlockState();
                        }

                        return Blocks.DEEPSLATE.defaultBlockState();
                    }
                }
            }

            double mtnCutY = v4
                ? 75.0 + TerrainNoise.simplex(9229L, x * 0.7, z * 0.7, 24.0) * 6.5 + (unit01(hash(9231L, x, y, z)) - 0.5) * 4.5
                : 75.0;
            if (y >= mtnCutY
                && depth <= 260
                && kind != BiomeKind.WHITE_CLIFFS
                && kind != BiomeKind.BRYCE_HOODOOS
                && kind != BiomeKind.TSINGY_SPIRES
                && kind != BiomeKind.YOSEMITE_VALLEY
                && kind != BiomeKind.SEA_CLIFFS) {
                if (terrain.settings().isV3OrLater()) {
                    // v3 Mountain Lithology & 3D Relief Contouring:
                    // 1) Zero orange/terracotta/granite, zero calcite, zero diorite ("no dalmatian").
                    // 2) Large coherent 3D batholith + flow strata (~140-200 blk) with subtle edge breakup.
                    // 3) Smooth continuous blending across geological provinces (no sharp province borders).
                    // 4) Geomorphological 3D contouring: dark ambient occlusion in eroded couloirs & sheer walls,
                    //    brighter weathered andesite/stone along exposed pyramidal arêtes and sunlit shoulders.
                    double[] provBlend = PROV_SCRATCH.get();
                    terrain.geologicalBlendAt(x, z, provBlend);
                    double provTone = provBlend[0];
                    double basaltWeight = provBlend[1];

                    double tiltY = y * 0.44 + x * 0.22 - z * 0.18 + column.strataOffset() * 0.36;
                    double batholith = TerrainNoise.simplex(9201L, x * 0.52 + tiltY * 0.42, z * 0.52 - tiltY * 0.34, 175.0);
                    double flow = TerrainNoise.simplex(9207L, x * 0.92, z * 0.92 + y * 0.22, 68.0);
                    double edgeBreak = TerrainNoise.simplex(9211L, x + y * 0.6, z - y * 0.5, 24.0);
                    double bedWave = Math.sin(tiltY * 0.085 + batholith * 2.2) * 0.12;

                    double incision = y > 96 ? terrain.mountainIncisionAt(x, z) : 0.0;
                    double sediment = y > 96 ? terrain.mountainSedimentAt(x, z) : 0.0;
                    double slope = column.slope();
                    // Contouring terms: darken deep incised gullies & sheer cliff walls; lighten exposed ridges & high shoulders
                    double couloirAO = -incision * 0.36;
                    double ridgeHighlight = (1.0 - incision) * Math.clamp((y - 150.0) / 360.0, 0.0, 0.26);
                    double wallShade = -Math.clamp((slope - 0.58) * 0.32, 0.0, 0.20);
                    double talusTone = -sediment * 0.08;

                    double blend3d = v4
                        ? TerrainNoise.simplex(9223L, x + y * 0.65, z - y * 0.55, 12.0) * 0.048
                            + (unit01(hash(9227L, x, y, z)) - 0.5) * 0.115
                        : 0.0;
                    double m = batholith * 0.64 + flow * 0.22 + bedWave + edgeBreak * 0.05 + blend3d
                        + provTone + couloirAO + ridgeHighlight + wallShade + talusTone;

                    if (m < -0.46) {
                        return Blocks.DEEPSLATE.defaultBlockState();
                    }
                    if (m < -0.22) {
                        if (basaltWeight > 0.35 && batholith < -0.05) {
                            return Blocks.SMOOTH_BASALT.defaultBlockState();
                        }
                        return m < -0.34 && basaltWeight > 0.18
                            ? Blocks.DEEPSLATE.defaultBlockState()
                            : Blocks.TUFF.defaultBlockState();
                    }
                    if (m < 0.04) {
                        return Blocks.TUFF.defaultBlockState();
                    }
                    if (m < 0.36) {
                        return Blocks.ANDESITE.defaultBlockState();
                    }
                    return Blocks.STONE.defaultBlockState();
                }

                TerrainEngine.GeologicalProvince prov = terrain.geologicalProvinceAt(x, z);
                if (contactActive && kind != BiomeKind.VOLCANIC_CALDERA) {
                    Contact contact = terrain.rockContactAt(x, y, z, column);
                    if (contact.inLens()) {
                        return switch (prov) {
                            case ALPINE_GRANITE -> contact.darkAccent()
                                ? (contact.strength() > 0.5 ? Blocks.TUFF.defaultBlockState() : Blocks.ANDESITE.defaultBlockState())
                                : Blocks.DIORITE.defaultBlockState();
                            case DOLOMITE_LIMESTONE -> contact.darkAccent()
                                ? (contact.strength() > 0.52 ? Blocks.TUFF.defaultBlockState() : Blocks.ANDESITE.defaultBlockState())
                                : Blocks.ANDESITE.defaultBlockState();
                            case RED_OROGEN -> contact.darkAccent() ? Blocks.TERRACOTTA.defaultBlockState() : Blocks.PACKED_MUD.defaultBlockState();
                            case BASALT_SHIELD -> contact.darkAccent()
                                ? Blocks.SMOOTH_BASALT.defaultBlockState()
                                : (contact.strength() > 0.5 ? Blocks.STONE.defaultBlockState() : Blocks.ANDESITE.defaultBlockState());
                            case SLATE_HIGHLANDS -> contact.darkAccent() ? Blocks.SMOOTH_BASALT.defaultBlockState() : Blocks.STONE.defaultBlockState();
                        };
                    }
                }

                double tiltY = y * 0.56 + x * 0.26 - z * 0.2 + column.strataOffset() * 0.42;
                double batholith = TerrainNoise.simplex(9201L, x * 0.58 + tiltY * 0.42, z * 0.58 - tiltY * 0.34, 72.0);
                double streak = TerrainNoise.simplex(9207L, x * 1.1, z * 1.1 + y * 0.16, 22.0);
                double grain = TerrainNoise.simplex(9211L, x + y * 0.85, z - y * 0.65, 7.0);
                double incision = y > 123 ? terrain.mountainIncisionAt(x, z) : 0.0;
                double exposureLift = Math.clamp((y - 223) / 420.0, 0.0, 0.24) - incision * 0.36;
                double m = batholith * 0.6 + streak * 0.26 + grain * 0.14 + exposureLift;
                double vein = TerrainNoise.simplex(9217L, x * 0.85 - z * 0.45, tiltY * 0.7, 38.0);

                return switch (prov) {
                    case ALPINE_GRANITE -> m < -0.44
                        ? Blocks.TUFF.defaultBlockState()
                        : (
                            m < -0.06
                                ? Blocks.ANDESITE.defaultBlockState()
                                : (
                                    m > 0.5 && vein > 0.28
                                        ? Blocks.DIORITE.defaultBlockState()
                                        : (vein < -0.48 && m > -0.12 && m < 0.34 ? Blocks.GRANITE.defaultBlockState() : Blocks.STONE.defaultBlockState())
                                )
                        );
                    case DOLOMITE_LIMESTONE -> m < -0.46
                        ? Blocks.TUFF.defaultBlockState()
                        : (
                            m < -0.18
                                ? Blocks.ANDESITE.defaultBlockState()
                                : (
                                    m < 0.14
                                        ? Blocks.STONE.defaultBlockState()
                                        : (m < 0.44 ? Blocks.DIORITE.defaultBlockState() : Blocks.CALCITE.defaultBlockState())
                                )
                        );
                    case RED_OROGEN -> m < -0.46
                        ? Blocks.TUFF.defaultBlockState()
                        : (
                            m < -0.16
                                ? Blocks.ANDESITE.defaultBlockState()
                                : (
                                    m < 0.12
                                        ? (vein > 0.1 ? Blocks.GRANITE : Blocks.PACKED_MUD).defaultBlockState()
                                        : (
                                            m < 0.42
                                                ? Blocks.TERRACOTTA.defaultBlockState()
                                                : (vein > 0.0 ? Blocks.RED_SANDSTONE : Blocks.GRANITE).defaultBlockState()
                                        )
                                )
                        );
                    case BASALT_SHIELD -> m < -0.34
                        ? Blocks.DEEPSLATE.defaultBlockState()
                        : (
                            m < 0.02
                                ? Blocks.SMOOTH_BASALT.defaultBlockState()
                                : (
                                    m < 0.34
                                        ? Blocks.TUFF.defaultBlockState()
                                        : (m < 0.56 ? Blocks.ANDESITE.defaultBlockState() : Blocks.STONE.defaultBlockState())
                                )
                        );
                    case SLATE_HIGHLANDS -> m < -0.36
                        ? Blocks.DEEPSLATE.defaultBlockState()
                        : (m < 0.04 ? Blocks.TUFF.defaultBlockState() : (m < 0.38 ? Blocks.ANDESITE.defaultBlockState() : Blocks.STONE.defaultBlockState()));
                };
            }
        }

        return ColumnBlocks.Palette.ROCK[terrain.rock(x, y, z, column).ordinal()];
    }

    public static ColumnBlocks.SurfaceLayer computeSurfaceLayer(TerrainEngine terrain, long seed, TerrainEngine.Column column, int x, int z) {
        TerrainEngine.Column surfaceCol = column;
        if (terrain.settings().isV4OrLater()) {
            dev.stratafront.terrain.NaturalWonders.Sample w = terrain.wonderAt(x, z);
            if (w.present() && w.materialCode() != dev.stratafront.terrain.NaturalWonders.MAT_NONE) {
                ColumnBlocks.SurfaceLayer wonderLayer = wonderSurfaceLayer(seed, x, z, column.height(), w);
                if (wonderLayer != null) {
                    return wonderLayer;
                }
            }
            // Pin physically watertight micro-features (hot springs, geyser cones, pink brine lagoons) to exact column
            if (column.biome() == BiomeKind.YELLOWSTONE_BASIN) {
                ColumnBlocks.SurfaceLayer ysFeature = yellowstoneFeatureSurfaceLayer(terrain, seed, column, x, z);
                if (ysFeature != null) {
                    return ysFeature;
                }
            }
            if (TerrainEngine.canHostSaltLagoonRim(column)) {
                ColumnBlocks.SurfaceLayer saltLake = saltDesertLakeSurfaceLayer(terrain, seed, column, x, z);
                if (saltLake != null) {
                    return saltLake;
                }
            }

            // Universal 1x1 biome surface-block blending across ALL dry land biome borders (matches 4x4 biome warp!)
            surfaceCol = dev.stratafront.terrain.BiomeTransitions.resolveSurfaceColumn(terrain, seed, x, z, column);
            ColumnBlocks.SurfaceLayer customLayer = null;
            if (surfaceCol != column) {
                customLayer = contrastingBoundaryBuffer(terrain, seed, x, z, column, surfaceCol);
            }
            if (customLayer == null && surfaceCol.biome() == BiomeKind.YELLOWSTONE_BASIN) {
                customLayer = yellowstoneBackgroundSurfaceLayer(terrain, seed, surfaceCol, x, z);
            }
            if (customLayer == null && surfaceCol.biome() == BiomeKind.SALT_DESERT) {
                customLayer = saltDesertBackgroundSurfaceLayer(terrain, seed, surfaceCol, x, z);
            }
            if (customLayer != null) {
                if (terrain.settings().riverReworkEnabled() && column.riverInfluence() > 0.0) {
                    customLayer = RiverBankHabitat.adjust(terrain, seed, column, x, z, customLayer);
                }
                return customLayer;
            }
        }
        ColumnBlocks.SurfaceLayer layer = defaultSurfaceLayer(terrain, seed, surfaceCol, x, z);
        if (column.seaWater()) {
            return terrain.settings().oceanReworkEnabled() ? MarineSurface.adjust(terrain, seed, column, x, z, layer) : layer;
        }

        if (terrain.settings().riverReworkEnabled() && column.riverInfluence() > 0.0) {
            layer = RiverBankHabitat.adjust(terrain, seed, column, x, z, layer);
        }

        return terrain.settings().regionalIdentityEnabled() ? RegionalSurface.adjust(terrain, seed, surfaceCol, x, z, layer) : layer;
    }

    private static boolean isAridMineralBiome(BiomeKind b) {
        return switch (b) {
            case SALT_DESERT, DESERT, BADLANDS, WOODED_BADLANDS, VOLCANIC_CALDERA -> true;
            default -> false;
        };
    }

    private static boolean isGreenSoilBiome(BiomeKind b) {
        return switch (b) {
            case YELLOWSTONE_BASIN, PLAINS, SAVANNA, TALLGRASS_SAVANNA, STEPPE, PRAIRIE,
                 FOREST, BIRCH_FOREST, DARK_FOREST, FLOWER_FOREST, DAPPLED_FOREST, TAIGA, OLD_GROWTH_PINE_TAIGA,
                 MEADOW, MEDITERRANEAN_SCRUBLAND, CHERRY_GROVE, ALPINE_VALLEY, YOSEMITE_VALLEY,
                 DESERT_OASIS, SWAMP, MANGROVE_SWAMP, SHIELD, LARCH_WOODLAND, ALDER_CARR,
                 JUNGLE, BAMBOO_JUNGLE, GROVE, TUNDRA -> true;
            default -> false;
        };
    }

    /**
     * Soft intermediate substrate ribbon along contrasting arid/mineral <-> green-soil biome borders
     * (e.g. Salt Desert <-> Yellowstone/Savanna/Plains, Desert <-> Plains, Badlands <-> Grass, Caldera <-> Forest)
     * so bright white salt or red sand dissolves organically through crust/sand/coarse-dirt/rooted-dirt into grass.
     */
    private static boolean isAboveSnowLine(TerrainEngine terrain, long seed, TerrainEngine.Column column, int x, int z) {
        double patches = noise(seed ^ 81161L, x / 43.0, z / 43.0);
        double snowLine = terrain.settings().option(WorldOption.SNOW_LINE_Y)
            + column.temperature() * 470.0
            + patches * 87.0;
        double volcanoHeat = column.height() > 123 && terrain.isVolcanoActiveAt(x, z)
            ? terrain.volcanoInfluenceAt(x, z) * 180.0
            : 0.0;
        return column.height() - volcanoHeat - snowLine > -12.0;
    }

    private static ColumnBlocks.SurfaceLayer contrastingBoundaryBuffer(
        TerrainEngine terrain, long seed, int x, int z, TerrainEngine.Column exact, TerrainEngine.Column blended
    ) {
        if (exact.riverInfluence() > 0.19 || exact.lakeShoreline() > 0.24 || isAboveSnowLine(terrain, seed, exact, x, z)) {
            return null;
        }
        BiomeKind a = exact.biome();
        BiomeKind b = blended.biome();
        boolean aArid = isAridMineralBiome(a);
        boolean bArid = isAridMineralBiome(b);
        if (aArid == bArid) {
            return null;
        }
        BiomeKind arid = aArid ? a : b;
        BiomeKind other = aArid ? b : a;
        if (!isGreenSoilBiome(other) || exact.slope() > 0.50) {
            return null;
        }
        double ribbon = noise(seed ^ 0x424C4E44L, x / 13.0, z / 13.0) * 0.65
            + noise(seed ^ 0x424C4E45L, x / 5.2, z / 5.2) * 0.35;
        // ~36% of cross-border tongues become intermediate buffer substrate; the rest show clean interpenetrating pockets
        if (Math.abs(ribbon) > 0.36) {
            return null;
        }
        double grain = noise(seed ^ 0x424C4E46L, x / 6.5, z / 6.5);
        return switch (arid) {
            case SALT_DESERT -> {
                if (aArid) {
                    // On the Salt Desert side: luminous salt_crust -> pale alkali sand (never heavy dark mud!)
                    BlockState top = ribbon > 0.04
                        ? StrataSpecialBlocks.saltCrust()
                        : (ribbon > -0.26 || grain > -0.15
                            ? Blocks.SAND.defaultBlockState()
                            : Blocks.COARSE_DIRT.defaultBlockState());
                    BlockState sub = top.is(Blocks.COARSE_DIRT)
                        ? Blocks.DIRT.defaultBlockState()
                        : Blocks.SANDSTONE.defaultBlockState();
                    yield new ColumnBlocks.SurfaceLayer(top, sub, 2);
                } else {
                    // On the savanna/green side: windblown pale alkali sand drifting into dry coarse/rooted soil
                    BlockState top = ribbon > -0.02
                        ? Blocks.SAND.defaultBlockState()
                        : (grain > 0.22 ? Blocks.ROOTED_DIRT.defaultBlockState() : Blocks.COARSE_DIRT.defaultBlockState());
                    BlockState sub = top.is(Blocks.SAND)
                        ? Blocks.SANDSTONE.defaultBlockState()
                        : Blocks.DIRT.defaultBlockState();
                    yield new ColumnBlocks.SurfaceLayer(top, sub, 2);
                }
            }
            case DESERT -> {
                BlockState top = (aArid && ribbon > -0.04) || (!aArid && ribbon > 0.14)
                    ? Blocks.SAND.defaultBlockState()
                    : (grain > 0.18 ? Blocks.ROOTED_DIRT.defaultBlockState() : Blocks.COARSE_DIRT.defaultBlockState());
                yield new ColumnBlocks.SurfaceLayer(top, top.is(Blocks.SAND) ? Blocks.SANDSTONE.defaultBlockState() : Blocks.DIRT.defaultBlockState(), 2);
            }
            case BADLANDS, WOODED_BADLANDS -> {
                BlockState top = (aArid && ribbon > 0.10)
                    ? Blocks.RED_SAND.defaultBlockState()
                    : (grain > 0.16 ? Blocks.PACKED_MUD.defaultBlockState() : Blocks.COARSE_DIRT.defaultBlockState());
                yield new ColumnBlocks.SurfaceLayer(top, Blocks.TERRACOTTA.defaultBlockState(), 2);
            }
            case VOLCANIC_CALDERA -> {
                BlockState top = (aArid && ribbon > 0.10)
                    ? Blocks.GRAVEL.defaultBlockState()
                    : (grain > 0.15 ? Blocks.ROOTED_DIRT.defaultBlockState() : Blocks.COARSE_DIRT.defaultBlockState());
                yield new ColumnBlocks.SurfaceLayer(top, Blocks.TUFF.defaultBlockState(), 2);
            }
            default -> null;
        };
    }

    private static ColumnBlocks.SurfaceLayer wonderSurfaceLayer(
        long seed, int x, int z, int height, dev.stratafront.terrain.NaturalWonders.Sample w
    ) {
        double p = unit01(hash(seed ^ 0x574F4E44L, x, height, z));
        double n = noise(seed ^ 0x574F4E45L, x / 9.0, z / 9.0);
        return switch (w.materialCode()) {
            case dev.stratafront.terrain.NaturalWonders.MAT_TRAVERTINE_RIM -> {
                BlockState top = n > 0.28
                    ? Blocks.CALCITE.defaultBlockState()
                    : (n < -0.34 ? Blocks.SMOOTH_SANDSTONE.defaultBlockState() : StrataSpecialBlocks.travertine());
                yield new ColumnBlocks.SurfaceLayer(top, StrataSpecialBlocks.travertine(), 4);
            }
            case dev.stratafront.terrain.NaturalWonders.MAT_TRAVERTINE_POOL -> {
                BlockState floor = n > 0.10 ? Blocks.CALCITE.defaultBlockState() : StrataSpecialBlocks.travertine();
                yield new ColumnBlocks.SurfaceLayer(floor, StrataSpecialBlocks.travertine(), 3);
            }
            case dev.stratafront.terrain.NaturalWonders.MAT_TRAVERTINE_VENT ->
                new ColumnBlocks.SurfaceLayer(Blocks.MAGMA_BLOCK.defaultBlockState(), StrataSpecialBlocks.travertine(), 2);
            case dev.stratafront.terrain.NaturalWonders.MAT_TRAVERTINE_EDGE -> {
                BlockState edge = n > 0.25
                    ? StrataSpecialBlocks.travertine()
                    : (n > -0.10
                        ? Blocks.CALCITE.defaultBlockState()
                        : (n > -0.40 ? StrataSpecialBlocks.saltCrust() : Blocks.SMOOTH_SANDSTONE.defaultBlockState()));
                yield new ColumnBlocks.SurfaceLayer(edge, StrataSpecialBlocks.travertine(), 2);
            }
            case dev.stratafront.terrain.NaturalWonders.MAT_SALT_RIDGE -> {
                BlockState crust = p < 0.52
                    ? StrataSpecialBlocks.saltCrust()
                    : (p < 0.84 ? StrataSpecialBlocks.saltBlock() : Blocks.CALCITE.defaultBlockState());
                yield new ColumnBlocks.SurfaceLayer(crust, StrataSpecialBlocks.saltBlock(), 3);
            }
            case dev.stratafront.terrain.NaturalWonders.MAT_SALT_FLOOR -> {
                BlockState mirror = n > 0.22
                    ? StrataSpecialBlocks.saltBlock()
                    : (n < -0.25 ? Blocks.SMOOTH_QUARTZ.defaultBlockState() : Blocks.CALCITE.defaultBlockState());
                yield new ColumnBlocks.SurfaceLayer(mirror, StrataSpecialBlocks.saltBlock(), 3);
            }
            case dev.stratafront.terrain.NaturalWonders.MAT_SALT_PINK -> {
                BlockState pink = p < 0.72 ? StrataSpecialBlocks.pinkSaltBlock() : StrataSpecialBlocks.saltBlock();
                yield new ColumnBlocks.SurfaceLayer(pink, StrataSpecialBlocks.saltBlock(), 3);
            }
            case dev.stratafront.terrain.NaturalWonders.MAT_SALT_EDGE -> {
                BlockState edge = n > 0.15
                    ? StrataSpecialBlocks.saltCrust()
                    : (n < -0.28 ? Blocks.SAND.defaultBlockState() : StrataSpecialBlocks.saltBlock());
                yield new ColumnBlocks.SurfaceLayer(edge, StrataSpecialBlocks.saltBlock(), 2);
            }
            case dev.stratafront.terrain.NaturalWonders.MAT_BASALT_COL -> {
                double hp = TerrainNoise.unit(TerrainNoise.mix(w.hexSalt() + 19L));
                BlockState col = hp < 0.48
                    ? Blocks.BASALT.defaultBlockState()
                    : (hp < 0.80 ? Blocks.SMOOTH_BASALT.defaultBlockState() : Blocks.POLISHED_BASALT.defaultBlockState());
                yield new ColumnBlocks.SurfaceLayer(col, col, 6);
            }
            case dev.stratafront.terrain.NaturalWonders.MAT_BASALT_WET -> {
                double hp = TerrainNoise.unit(TerrainNoise.mix(w.hexSalt() + 19L));
                BlockState wet = hp < 0.55 ? Blocks.BLACKSTONE.defaultBlockState() : Blocks.POLISHED_BLACKSTONE.defaultBlockState();
                yield new ColumnBlocks.SurfaceLayer(wet, Blocks.BASALT.defaultBlockState(), 6);
            }
            case dev.stratafront.terrain.NaturalWonders.MAT_BASALT_EDGE -> {
                // Organic volcanic scree/pebble/tuff transition around basalt columns (no abrupt drop onto bright grass)
                BlockState scree = height <= 65
                    ? (n > 0.10 ? Blocks.BLACKSTONE.defaultBlockState() : Blocks.GRAVEL.defaultBlockState())
                    : (n > 0.34
                        ? Blocks.BASALT.defaultBlockState()
                        : (n > 0.04
                            ? Blocks.TUFF.defaultBlockState()
                            : (n > -0.26 ? Blocks.GRAVEL.defaultBlockState() : Blocks.COARSE_DIRT.defaultBlockState())));
                yield new ColumnBlocks.SurfaceLayer(scree, Blocks.TUFF.defaultBlockState(), 2);
            }
            case dev.stratafront.terrain.NaturalWonders.MAT_CENOTE_RIM -> {
                BlockState rim = p < 0.64 ? Blocks.MOSS_BLOCK.defaultBlockState() : Blocks.MOSSY_COBBLESTONE.defaultBlockState();
                yield new ColumnBlocks.SurfaceLayer(rim, Blocks.MOSSY_COBBLESTONE.defaultBlockState(), 3);
            }
            case dev.stratafront.terrain.NaturalWonders.MAT_CENOTE_WALL -> {
                BlockState wall = n > 0.22 ? Blocks.CALCITE.defaultBlockState() : Blocks.MOSSY_COBBLESTONE.defaultBlockState();
                yield new ColumnBlocks.SurfaceLayer(wall, Blocks.DRIPSTONE_BLOCK.defaultBlockState(), 3);
            }
            case dev.stratafront.terrain.NaturalWonders.MAT_CENOTE_BED -> {
                BlockState bed = n > 0.25
                    ? Blocks.PRISMARINE.defaultBlockState()
                    : (n < -0.25 ? Blocks.SAND.defaultBlockState() : Blocks.CLAY.defaultBlockState());
                yield new ColumnBlocks.SurfaceLayer(bed, Blocks.MOSSY_COBBLESTONE.defaultBlockState(), 3);
            }
            default -> null;
        };
    }

    private static ColumnBlocks.SurfaceLayer yellowstoneFeatureSurfaceLayer(
        TerrainEngine terrain, long seed, TerrainEngine.Column column, int x, int z
    ) {
        dev.stratafront.terrain.YellowstoneGeothermal.Sample ys = terrain.yellowstoneAt(x, z, column);
        if (!ys.present() || ys.materialCode() == dev.stratafront.terrain.YellowstoneGeothermal.MAT_NONE) {
            return null;
        }
        double n = noise(seed ^ 0x59534745L, x / 8.0, z / 8.0);
        double p = unit01(hash(seed ^ 0x59534746L, x, column.height(), z));
        return switch (ys.materialCode()) {
            case dev.stratafront.terrain.YellowstoneGeothermal.MAT_POOL_DEEP -> {
                BlockState floor = n > 0.25
                    ? Blocks.DARK_PRISMARINE.defaultBlockState()
                    : (n < -0.25 ? Blocks.CALCITE.defaultBlockState() : Blocks.PRISMARINE.defaultBlockState());
                yield new ColumnBlocks.SurfaceLayer(floor, StrataSpecialBlocks.travertine(), 3);
            }
            case dev.stratafront.terrain.YellowstoneGeothermal.MAT_POOL_VENT ->
                new ColumnBlocks.SurfaceLayer(Blocks.MAGMA_BLOCK.defaultBlockState(), StrataSpecialBlocks.travertine(), 2);
            case dev.stratafront.terrain.YellowstoneGeothermal.MAT_POOL_YELLOW -> {
                BlockState rim = n > 0.22
                    ? ((Block) Blocks.DYED_TERRACOTTA.yellow()).defaultBlockState()
                    : (n < -0.28 ? Blocks.CALCITE.defaultBlockState() : Blocks.SMOOTH_SANDSTONE.defaultBlockState());
                yield new ColumnBlocks.SurfaceLayer(rim, StrataSpecialBlocks.travertine(), 3);
            }
            case dev.stratafront.terrain.YellowstoneGeothermal.MAT_RING_ORANGE -> {
                BlockState mat = n > 0.18
                    ? ((Block) Blocks.DYED_TERRACOTTA.orange()).defaultBlockState()
                    : (n < -0.25 ? Blocks.TERRACOTTA.defaultBlockState() : Blocks.RED_SANDSTONE.defaultBlockState());
                yield new ColumnBlocks.SurfaceLayer(mat, StrataSpecialBlocks.travertine(), 3);
            }
            case dev.stratafront.terrain.YellowstoneGeothermal.MAT_SINTER -> {
                BlockState sinter = n > 0.24
                    ? Blocks.CALCITE.defaultBlockState()
                    : (n < -0.35 ? Blocks.TUFF.defaultBlockState() : StrataSpecialBlocks.travertine());
                yield new ColumnBlocks.SurfaceLayer(sinter, StrataSpecialBlocks.travertine(), 3);
            }
            case dev.stratafront.terrain.YellowstoneGeothermal.MAT_GEYSER_CONE -> {
                BlockState cone = p < 0.45
                    ? StrataSpecialBlocks.travertine()
                    : (p < 0.78 ? Blocks.CALCITE.defaultBlockState() : Blocks.TUFF.defaultBlockState());
                yield new ColumnBlocks.SurfaceLayer(cone, StrataSpecialBlocks.travertine(), 4);
            }
            case dev.stratafront.terrain.YellowstoneGeothermal.MAT_GEYSER_VENT ->
                new ColumnBlocks.SurfaceLayer(Blocks.MAGMA_BLOCK.defaultBlockState(), StrataSpecialBlocks.travertine(), 3);
            default -> null;
        };
    }

    private static ColumnBlocks.SurfaceLayer yellowstoneBackgroundSurfaceLayer(
        TerrainEngine terrain, long seed, TerrainEngine.Column column, int x, int z
    ) {
        // Background Yellowstone basin meadow with smooth ecotone fade into surrounding plains/meadows/taiga
        if (column.waterLevel() > column.height() || isAboveSnowLine(terrain, seed, column, x, z)) {
            return null;
        }
        double p = unit01(hash(seed ^ 0x59534746L, x, column.height(), z));
        double ysCore = terrain.yellowstoneStrengthAt(x, z, column);
        double coreFade = TerrainNoise.smoother(0.24, 0.82, ysCore);
        if (coreFade <= 0.04) {
            // Outer border zone falls through to defaultSurfaceLayer + RegionalSurface for seamless biome blending!
            return null;
        }
        double sinterStreak = noise(seed ^ 0x59535349L, x / 24.0, z / 24.0)
            + 0.25 * noise(seed ^ 0x5953534AL, x / 8.5, z / 8.5);
        double sinterThreshold = TerrainNoise.lerp(0.95, 0.56, coreFade);
        if (sinterStreak > sinterThreshold && column.slope() < 0.26) {
            BlockState crust = p < 0.55 ? StrataSpecialBlocks.travertine() : Blocks.CALCITE.defaultBlockState();
            return new ColumnBlocks.SurfaceLayer(crust, Blocks.TUFF.defaultBlockState(), 2);
        }
        double podzolThreshold = TerrainNoise.lerp(-0.96, -0.52, coreFade);
        if (sinterStreak < podzolThreshold) {
            return new ColumnBlocks.SurfaceLayer(Blocks.PODZOL.defaultBlockState(), Blocks.DIRT.defaultBlockState(), 3);
        }
        if (column.slope() > 0.42 && coreFade > 0.35) {
            BlockState rock = p < 0.5 ? Blocks.TUFF.defaultBlockState() : StrataSpecialBlocks.travertine();
            return new ColumnBlocks.SurfaceLayer(rock, Blocks.TUFF.defaultBlockState(), 2);
        }
        double coarseRate = 0.14 * coreFade;
        BlockState meadow = p < (1.0 - coarseRate) ? Blocks.GRASS_BLOCK.defaultBlockState() : Blocks.COARSE_DIRT.defaultBlockState();
        return new ColumnBlocks.SurfaceLayer(meadow, Blocks.DIRT.defaultBlockState(), 3);
    }

    private static ColumnBlocks.SurfaceLayer saltDesertLakeSurfaceLayer(
        TerrainEngine terrain, long seed, TerrainEngine.Column column, int x, int z
    ) {
        dev.stratafront.terrain.SaltDesertLakes.Sample sl = terrain.saltDesertLakeAt(x, z, column);
        double n = noise(seed ^ 0x53414C54L, x / 12.0, z / 12.0);
        double fine = noise(seed ^ 0x53414C55L, x / 4.8, z / 4.8);
        double p = unit01(hash(seed ^ 0x53414C56L, x, column.height(), z));

        if (sl.present() && sl.materialCode() != dev.stratafront.terrain.SaltDesertLakes.MAT_NONE) {
            return switch (sl.materialCode()) {
                case dev.stratafront.terrain.SaltDesertLakes.MAT_BRINE_BED -> {
                    BlockState bed = n > 0.18
                        ? StrataSpecialBlocks.pinkSaltBlock()
                        : (n < -0.28 ? Blocks.SAND.defaultBlockState() : StrataSpecialBlocks.saltBlock());
                    yield new ColumnBlocks.SurfaceLayer(bed, StrataSpecialBlocks.saltBlock(), 3);
                }
                case dev.stratafront.terrain.SaltDesertLakes.MAT_PINK_CRUST -> {
                    BlockState spit = (n + 0.4 * fine) > -0.05
                        ? StrataSpecialBlocks.pinkSaltBlock()
                        : StrataSpecialBlocks.saltBlock();
                    yield new ColumnBlocks.SurfaceLayer(spit, StrataSpecialBlocks.saltBlock(), 2);
                }
                case dev.stratafront.terrain.SaltDesertLakes.MAT_PINK_RIM -> {
                    BlockState rim = p < 0.48
                        ? StrataSpecialBlocks.pinkSaltBlock()
                        : (p < 0.80 ? StrataSpecialBlocks.saltBlock() : StrataSpecialBlocks.saltCrust());
                    yield new ColumnBlocks.SurfaceLayer(rim, StrataSpecialBlocks.saltBlock(), 3);
                }
                case dev.stratafront.terrain.SaltDesertLakes.MAT_ALKALI_SKIRT -> {
                    BlockState skirt = (n + 0.3 * fine) > -0.08
                        ? StrataSpecialBlocks.saltCrust()
                        : (p < 0.55 ? StrataSpecialBlocks.saltBlock() : Blocks.SAND.defaultBlockState());
                    yield new ColumnBlocks.SurfaceLayer(skirt, StrataSpecialBlocks.saltBlock(), 2);
                }
                default -> null;
            };
        }

        // Submerged natural LakeBasin inside SALT_DESERT -> crystalline pink-salt / white-salt bed
        if (column.waterLevel() > column.height()) {
            if (column.lake()) {
                BlockState bed = n > 0.12 ? StrataSpecialBlocks.pinkSaltBlock() : StrataSpecialBlocks.saltBlock();
                return new ColumnBlocks.SurfaceLayer(bed, StrataSpecialBlocks.saltBlock(), 3);
            }
        }
        return null;
    }

    private static ColumnBlocks.SurfaceLayer saltDesertBackgroundSurfaceLayer(
        TerrainEngine terrain, long seed, TerrainEngine.Column column, int x, int z
    ) {
        if (column.waterLevel() > column.height()) {
            return null;
        }
        double n = noise(seed ^ 0x53414C54L, x / 12.0, z / 12.0);
        double fine = noise(seed ^ 0x53414C55L, x / 4.8, z / 4.8);
        double p = unit01(hash(seed ^ 0x53414C56L, x, column.height(), z));

        // Smooth luminance-preserving ecotone:
        // White Salt (#ECEAE4) -> Cream Salt Crust (#D6CEBD) -> Pale Alkali Sand (#DBCFA3) -> Savanna Grass (#B5B05C)
        // Keeps the Salt Desert basin luminous white/cream/sand (never turning into a dark brown mud sheet!)
        // while dissolving organically through pale sand + sparse grass/coarse-dirt tufts at the outer border.
        double macro = noise(seed ^ 0x53414C57L, x / 38.0, z / 38.0);
        double core = 1.0 - TerrainNoise.smoother(0.38, 0.985, column.ecotone());
        double saltSignal = core + (macro * 0.24 + n * 0.14 + fine * 0.08);

        if (column.slope() > 0.46 && core > 0.18) {
            BlockState cliffRock = n > 0.20 ? Blocks.CALCITE.defaultBlockState() : Blocks.SANDSTONE.defaultBlockState();
            return new ColumnBlocks.SurfaceLayer(cliffRock, Blocks.SANDSTONE.defaultBlockState(), 2);
        }

        // Interior evaporite salt crust, pure halite pans, and subtle pink alkali flats
        if (saltSignal > 0.42) {
            if (macro > 0.36 && n > 0.18) {
                BlockState pan = p < 0.72 ? StrataSpecialBlocks.saltBlock() : StrataSpecialBlocks.pinkSaltBlock();
                return new ColumnBlocks.SurfaceLayer(pan, StrataSpecialBlocks.saltBlock(), 3);
            }
            BlockState top = (n + 0.35 * fine) > 0.08
                ? StrataSpecialBlocks.saltBlock()
                : (n < -0.50 ? Blocks.CALCITE.defaultBlockState() : StrataSpecialBlocks.saltCrust());
            return new ColumnBlocks.SurfaceLayer(top, StrataSpecialBlocks.saltBlock(), 3);
        }

        // Mid-transition: cracked cream salt crust mingling with warm pale alkali sand
        if (saltSignal > 0.16) {
            BlockState mid = (n + 0.40 * fine) > -0.10
                ? StrataSpecialBlocks.saltCrust()
                : Blocks.SAND.defaultBlockState();
            return new ColumnBlocks.SurfaceLayer(mid, Blocks.SANDSTONE.defaultBlockState(), 2);
        }

        // Outer alkali sand apron: mostly warm pale sand with light crust pockets (never heavy dark mud!)
        if (saltSignal > -0.08) {
            if (column.humidity() < -0.46) {
                BlockState desertEdge = (saltSignal > 0.06 && fine > 0.22)
                    ? StrataSpecialBlocks.saltCrust()
                    : Blocks.SAND.defaultBlockState();
                return new ColumnBlocks.SurfaceLayer(desertEdge, Blocks.SANDSTONE.defaultBlockState(), 3);
            }
            double grassMix = n * 0.55 + fine * 0.45;
            BlockState apron = grassMix > -0.28
                ? Blocks.SAND.defaultBlockState()
                : (grassMix > -0.52 ? Blocks.GRASS_BLOCK.defaultBlockState() : Blocks.COARSE_DIRT.defaultBlockState());
            BlockState sub = apron.is(Blocks.SAND)
                ? Blocks.SANDSTONE.defaultBlockState()
                : Blocks.DIRT.defaultBlockState();
            return new ColumnBlocks.SurfaceLayer(apron, sub, 2);
        }

        // Very outermost fringe (ecotone ~0.95..1.0): pale sand fingers & dry savanna grass dissolving seamlessly
        if (column.humidity() < -0.48) {
            return new ColumnBlocks.SurfaceLayer(Blocks.SAND.defaultBlockState(), Blocks.SANDSTONE.defaultBlockState(), 3);
        }
        double fringeMix = n * 0.60 + fine * 0.40;
        BlockState fringe = fringeMix > 0.10
            ? Blocks.SAND.defaultBlockState()
            : (fringeMix > -0.48 ? Blocks.GRASS_BLOCK.defaultBlockState() : Blocks.COARSE_DIRT.defaultBlockState());
        BlockState sub = fringe.is(Blocks.SAND)
            ? Blocks.SANDSTONE.defaultBlockState()
            : Blocks.DIRT.defaultBlockState();
        return new ColumnBlocks.SurfaceLayer(fringe, sub, 2);
    }

    private static ColumnBlocks.SurfaceLayer defaultSurfaceLayer(TerrainEngine terrain, long seed, TerrainEngine.Column column, int x, int z) {
        double patches = noise(seed ^ 81161L, x / 43.0, z / 43.0);
        int height = column.height();
        boolean submerged = column.waterLevel() > height;
        double grains = noise(seed ^ 11254391L, x / 11.0, z / 11.0);
        double blendPatch = noise(seed ^ 6044305L, x / 6.5, z / 6.5);
        double dither = unit(hash(seed ^ 2749655L, x, 0, z));
        double pick = unit01(hash(seed ^ 6398965L, x, 0, z));
        double edges = Math.min(3.0, terrain.settings().natural().shorelineBlend());
        double transition = patches * (0.25 + 0.25 * edges) + grains * 0.12 * edges;
        double outcrop = column.weatheredSlope() + 0.14 * patches + 0.08 * grains;
        boolean cliff = outcrop > 0.72 && height > 79;
        double dryness = column.dryLandscape() + transition * (0.1 + 0.22 * column.ecotone());
        String biome = column.biome().id();
        double coherent = 0.5 + 0.34 * noise(seed ^ 6203629L, x / 14.0, z / 14.0) + 0.16 * noise(seed ^ 597626L, x / 5.5, z / 5.5);
        if (column.waterfall() && submerged) {
            BlockState rock = bedrockMaterial(terrain, x, height, z, column);
            return new ColumnBlocks.SurfaceLayer(rock, rock, 0);
        }

        if (!submerged || !column.lake() && !(column.lakeShoreline() + transition * 0.3 > 0.24) && !(column.riverInfluence() > 0.2)) {
            if (submerged) {
                double depthFactor = Math.max(0, 63 - height - 12) / 46.0;
                double sand = transition - depthFactor + blendPatch * 0.16 + (coherent - 0.5) * 0.24;
                double c = coherent + dither * 0.035;
                BlockState surf;
                if (sand > 0.02) {
                    surf = Blocks.SAND.defaultBlockState();
                } else if (sand > -0.26) {
                    double t = (0.02 - sand) / 0.28;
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
                    } else if (clayDrive > 0.1) {
                        double ct = (clayDrive - 0.1) / 0.16;
                        surf = (c < ct * 0.85 ? Blocks.CLAY : Blocks.GRAVEL).defaultBlockState();
                    } else {
                        surf = Blocks.GRAVEL.defaultBlockState();
                    }
                } else {
                    double clayDrive = grains * 0.46 + blendPatch * 0.4 + (coherent - 0.5) * 0.18;
                    if (column.slope() > 0.34 && c < 0.45) {
                        surf = (grains > 0.0 ? Blocks.ANDESITE : Blocks.STONE).defaultBlockState();
                    } else if (clayDrive > 0.3) {
                        surf = Blocks.CLAY.defaultBlockState();
                    } else {
                        surf = Blocks.GRAVEL.defaultBlockState();
                    }
                }

                BlockState sub = surf.is(Blocks.SAND) ? Blocks.SANDSTONE.defaultBlockState() : surf;
                return new ColumnBlocks.SurfaceLayer(surf, sub, 2);
            } else {
                BiomeKind kind = column.biome();
                if (kind == BiomeKind.DESERT_OASIS && !submerged) {
                    BlockState oasisSurf = (grains > 0.25 ? Blocks.MOSS_BLOCK : Blocks.GRASS_BLOCK).defaultBlockState();
                    return new ColumnBlocks.SurfaceLayer(oasisSurf, Blocks.DIRT.defaultBlockState(), 3);
                }

                if (kind == BiomeKind.WHITE_CLIFFS) {
                    BlockState rock = bedrockMaterial(terrain, x, height, z, column);
                    double cliffEdge = outcrop + blendPatch * 0.14 + (coherent - 0.5) * 0.2 - column.ecotone() * 0.22;
                    if (height <= 68 && cliffEdge < 0.56) {
                        BlockState shore = coherent > 0.52
                            ? Blocks.SAND.defaultBlockState()
                            : (coherent > 0.26 ? Blocks.GRAVEL.defaultBlockState() : Blocks.CALCITE.defaultBlockState());
                        return new ColumnBlocks.SurfaceLayer(shore, rock, 1);
                    } else if (cliffEdge > 0.48) {
                        return new ColumnBlocks.SurfaceLayer(rock, bedrockMaterial(terrain, x, height - 1, z, column), 0);
                    } else if (cliffEdge > 0.34) {
                        BlockState brow = coherent > 0.62
                            ? Blocks.GRASS_BLOCK.defaultBlockState()
                            : (coherent > 0.38 ? Blocks.COARSE_DIRT.defaultBlockState() : (grains > 0.15 ? Blocks.GRAVEL.defaultBlockState() : rock));
                        return new ColumnBlocks.SurfaceLayer(brow, Blocks.CALCITE.defaultBlockState(), 1);
                    } else {
                        BlockState cap = (grains + 0.35 * blendPatch > 0.05 ? Blocks.MOSS_BLOCK : Blocks.GRASS_BLOCK).defaultBlockState();
                        return new ColumnBlocks.SurfaceLayer(cap, Blocks.CALCITE.defaultBlockState(), 2);
                    }
                } else if (kind == BiomeKind.SEA_CLIFFS) {
                    BlockState rock = bedrockMaterial(terrain, x, height, z, column);
                    boolean warmDry = column.temperature() > 0.45 && column.humidity() < -0.1;
                    double cliffEdge = outcrop + blendPatch * 0.15 + (coherent - 0.5) * 0.22 - column.ecotone() * 0.24;
                    if (height <= 69 && cliffEdge < 0.58) {
                        double screeDrive = outcrop * 0.7 + (0.5 - coherent) * 0.45 + grains * 0.18;
                        BlockState shore;
                        if (screeDrive > 0.44) {
                            shore = grains > 0.22
                                ? Blocks.COBBLESTONE.defaultBlockState()
                                : (grains < -0.25 ? Blocks.MOSSY_COBBLESTONE.defaultBlockState() : rock);
                        } else if (screeDrive > 0.24) {
                            shore = Blocks.GRAVEL.defaultBlockState();
                        } else {
                            shore = Blocks.SAND.defaultBlockState();
                        }

                        return new ColumnBlocks.SurfaceLayer(shore, rock, 1);
                    } else if (cliffEdge > 0.48) {
                        if (height <= 77 && grains > 0.34 && coherent < 0.46) {
                            BlockState scree = (pick < 0.55 ? Blocks.COBBLESTONE : Blocks.GRAVEL).defaultBlockState();
                            return new ColumnBlocks.SurfaceLayer(scree, rock, 0);
                        } else {
                            return new ColumnBlocks.SurfaceLayer(rock, bedrockMaterial(terrain, x, height - 1, z, column), 0);
                        }
                    } else {
                        if (!(cliffEdge > 0.32)) {
                            BlockState cap = warmDry
                                ? (grains > 0.2 ? Blocks.SAND : Blocks.PACKED_MUD).defaultBlockState()
                                : (grains > 0.38 && blendPatch > 0.15 ? Blocks.COARSE_DIRT : Blocks.GRASS_BLOCK).defaultBlockState();
                            return new ColumnBlocks.SurfaceLayer(cap, rock, 2);
                        }

                        if (warmDry) {
                            BlockState dryBrow = coherent > 0.56
                                ? Blocks.PACKED_MUD.defaultBlockState()
                                : (coherent > 0.3 ? Blocks.COARSE_DIRT.defaultBlockState() : rock);
                            return new ColumnBlocks.SurfaceLayer(dryBrow, rock, 1);
                        }

                        BlockState brow;
                        if (coherent > 0.64) {
                            brow = grains > 0.2 ? Blocks.MOSS_BLOCK.defaultBlockState() : Blocks.GRASS_BLOCK.defaultBlockState();
                        } else if (coherent > 0.42) {
                            brow = grains > 0.0 ? Blocks.COARSE_DIRT.defaultBlockState() : Blocks.ROOTED_DIRT.defaultBlockState();
                        } else if (coherent > 0.24) {
                            brow = grains > 0.1 ? Blocks.GRAVEL.defaultBlockState() : Blocks.COBBLESTONE.defaultBlockState();
                        } else {
                            brow = rock;
                        }

                        return new ColumnBlocks.SurfaceLayer(brow, rock, 1);
                    }
                } else if (kind == BiomeKind.BRYCE_HOODOOS) {
                    BlockState strata = bedrockMaterial(terrain, x, height, z, column);
                    if (terrain.settings().waterWindTracesEnabled() && column.slope() < 0.16 && height > 108) {
                        Contact contact = terrain.rockContactAt(x, height, z, column);
                        if (contact.inLens() && contact.nearCap()) {
                            BlockState cap = contact.strength() > 0.62 && coherent > 0.56
                                ? Blocks.CALCITE.defaultBlockState()
                                : Blocks.SMOOTH_SANDSTONE.defaultBlockState();
                            return new ColumnBlocks.SurfaceLayer(cap, strata, 1);
                        }
                    }

                    return column.slope() < 0.24 && grains > 0.32
                        ? new ColumnBlocks.SurfaceLayer(Blocks.RED_SAND.defaultBlockState(), strata, 1)
                        : new ColumnBlocks.SurfaceLayer(strata, bedrockMaterial(terrain, x, height - 1, z, column), 0);
                } else if (kind == BiomeKind.TSINGY_SPIRES) {
                    double lift = terrain.tsingyLiftAt(x, z, column);
                    if (!(lift >= 2.0) && !(column.slope() > 0.38)) {
                        if (lift > 0.85 && grains < -0.25) {
                            BlockState floor = Blocks.MOSSY_COBBLESTONE.defaultBlockState();
                            return new ColumnBlocks.SurfaceLayer(floor, bedrockMaterial(terrain, x, height - 1, z, column), 0);
                        }

                        BlockState floor;
                        if (blendPatch < -0.42 && grains > 0.15) {
                            floor = Blocks.ROOTED_DIRT.defaultBlockState();
                        } else {
                            floor = (grains > 0.08 ? Blocks.MOSS_BLOCK : Blocks.GRASS_BLOCK).defaultBlockState();
                        }

                        return new ColumnBlocks.SurfaceLayer(floor, Blocks.DIRT.defaultBlockState(), 2);
                    } else {
                        if (lift >= 2.0 && lift < 5.0 && column.slope() <= 0.28 && grains > 0.56) {
                            return new ColumnBlocks.SurfaceLayer(Blocks.MOSS_BLOCK.defaultBlockState(), bedrockMaterial(terrain, x, height - 1, z, column), 0);
                        }

                        BlockState karst = bedrockMaterial(terrain, x, height, z, column);
                        return new ColumnBlocks.SurfaceLayer(karst, bedrockMaterial(terrain, x, height - 1, z, column), 0);
                    }
                } else if (kind == BiomeKind.SHIELD && column.slope() <= 0.42) {
                    if (patches + 0.4 * blendPatch > 0.48) {
                        BlockState exposed = (grains > 0.15 ? Blocks.ANDESITE : Blocks.STONE).defaultBlockState();
                        return new ColumnBlocks.SurfaceLayer(exposed, Blocks.STONE.defaultBlockState(), 0);
                    } else {
                        BlockState soil = grains > 0.18
                            ? Blocks.PODZOL.defaultBlockState()
                            : (blendPatch < -0.35 ? Blocks.MOSS_BLOCK.defaultBlockState() : Blocks.GRASS_BLOCK.defaultBlockState());
                        return new ColumnBlocks.SurfaceLayer(soil, Blocks.DIRT.defaultBlockState(), 3);
                    }
                } else {
                    if (kind == BiomeKind.YOSEMITE_VALLEY
                        && column.slope() > (terrain.settings().isV4OrLater() ? 0.34 + 0.16 * column.ecotone() : 0.34)) {
                        BlockState mono = bedrockMaterial(terrain, x, height, z, column);
                        return new ColumnBlocks.SurfaceLayer(mono, bedrockMaterial(terrain, x, height - 1, z, column), 0);
                    }

                    if (kind == BiomeKind.VOLCANIC_CALDERA) {
                        if (terrain.settings().waterWindTracesEnabled()) {
                            ColumnBlocks.CalderaTongue tongue = sampleCalderaTongue(terrain, seed, column, x, z);
                            if (tongue != ColumnBlocks.CalderaTongue.NONE) {
                                BlockState below = bedrockMaterial(terrain, x, height - 1, z, column);

                                return switch (tongue) {
                                    case NONE -> throw new AssertionError();
                                    case DARK_TONGUE -> {
                                        BlockState dark = coherent > 0.54
                                            ? Blocks.SMOOTH_BASALT.defaultBlockState()
                                            : (
                                                grains < -0.28
                                                    ? Blocks.BLACKSTONE.defaultBlockState()
                                                    : (grains > 0.36 ? Blocks.DEEPSLATE.defaultBlockState() : Blocks.BASALT.defaultBlockState())
                                            );
                                        yield new ColumnBlocks.SurfaceLayer(dark, below, 0);
                                    }
                                    case PALE_REMNANT -> {
                                        BlockState pale = coherent > 0.52
                                            ? Blocks.DIORITE.defaultBlockState()
                                            : (grains > 0.18 ? Blocks.ANDESITE.defaultBlockState() : Blocks.TUFF.defaultBlockState());
                                        yield new ColumnBlocks.SurfaceLayer(pale, below, 0);
                                    }
                                    case CALM_SHORE_BEACH -> {
                                        BlockState beach = coherent > 0.5
                                            ? Blocks.GRAVEL.defaultBlockState()
                                            : (grains > 0.15 ? Blocks.TUFF.defaultBlockState() : Blocks.COBBLESTONE.defaultBlockState());
                                        yield new ColumnBlocks.SurfaceLayer(beach, Blocks.TUFF.defaultBlockState(), 1);
                                    }
                                };
                            }
                        }

                        double vInf = terrain.volcanoInfluenceAt(x, z);
                        double edgeMix = vInf + blendPatch * 0.16;
                        if (!(edgeMix > 0.42) && !(column.slope() > 0.26)) {
                            BlockState ash = grains > 0.2
                                ? Blocks.TUFF.defaultBlockState()
                                : (grains > -0.15 ? Blocks.GRAVEL.defaultBlockState() : Blocks.COARSE_DIRT.defaultBlockState());
                            return new ColumnBlocks.SurfaceLayer(ash, Blocks.TUFF.defaultBlockState(), 1);
                        } else {
                            BlockState lavaRock = bedrockMaterial(terrain, x, height, z, column);
                            return new ColumnBlocks.SurfaceLayer(lavaRock, bedrockMaterial(terrain, x, height - 1, z, column), 0);
                        }
                    } else {
                        // Dedicated STONY_SHORE handler (v4+): heterogeneous coastal cobble, bedrock, shingle gravel & sheltered sand coves
                        if (terrain.settings().isV4OrLater() && kind == BiomeKind.STONY_SHORE) {
                            BlockState hostRock = bedrockMaterial(terrain, x, height, z, column);
                            double shingle = noise(seed ^ 0x53544F4EL, x / 17.0, z / 17.0) + 0.35 * grains;
                            double rockBand = column.slope() * 1.15 + (0.5 - coherent) * 0.45 + shingle * 0.28;
                            if (rockBand > 0.42) {
                                BlockState top = grains > 0.24
                                    ? Blocks.COBBLESTONE.defaultBlockState()
                                    : (grains < -0.28 && column.humidity() > -0.05 ? Blocks.MOSSY_COBBLESTONE.defaultBlockState() : hostRock);
                                return new ColumnBlocks.SurfaceLayer(top, hostRock, 1);
                            }
                            if (rockBand > 0.14) {
                                BlockState top = blendPatch > 0.32 ? Blocks.ANDESITE.defaultBlockState() : Blocks.GRAVEL.defaultBlockState();
                                return new ColumnBlocks.SurfaceLayer(top, hostRock, 2);
                            }
                            // Occasional tiny sheltered sandy/pebble pocket even on rocky shores
                            BlockState pocket = (height <= 65 && shingle < -0.22)
                                ? Blocks.SAND.defaultBlockState()
                                : Blocks.GRAVEL.defaultBlockState();
                            return new ColumnBlocks.SurfaceLayer(pocket, hostRock, 2);
                        }

                        // Ocean beaches & small sandy/gravelly coves along ordinary coasts (v4+ heterogeneous overhaul!)
                        if (terrain.settings().isV4OrLater()
                            && (kind == BiomeKind.BEACH
                                || (dryness <= 0.62
                                    && kind != BiomeKind.STONY_SHORE
                                    && kind != BiomeKind.SEA_CLIFFS
                                    && kind != BiomeKind.WHITE_CLIFFS
                                    && kind != BiomeKind.SWAMP
                                    && kind != BiomeKind.MANGROVE_SWAMP
                                    && kind != BiomeKind.DESERT_OASIS
                                    && kind != BiomeKind.SALT_DESERT
                                    && height <= 71
                                    && terrain.inlandAt(x, z) <= 0.048
                                    && (TerrainEngine.isHorizonFastMode() || terrain.nearSurf(x, z))))) {
                            double[] cStyle = new double[2];
                            terrain.coastalStyleAt(x, z, cStyle);
                            double beachStyle = cStyle[0];
                            double cove = cStyle[1];
                            double maxBeachH = 65.5 + 3.2 * beachStyle + 1.8 * cove;
                            double shoreHeight = Math.max(0.0, (height - 63.0) / Math.max(2.6, maxBeachH - 63.0));
                            double baseDrive = kind == BiomeKind.BEACH
                                ? 0.92 + 0.10 * beachStyle
                                : 0.62 + 0.24 * beachStyle + 0.26 * cove;
                            double beachDrive = baseDrive
                                - shoreHeight * 0.78
                                + (coherent - 0.5) * 0.34
                                + transition * 0.16
                                + column.deposition() * 0.10
                                + dither * 0.025;

                            if (beachDrive > 0.38) {
                                // Heterogeneous sand / gravel / coastal rock / embedded dune turf distribution!
                                double sedMacro = noise(seed ^ 0x42434831L, x / 26.0, z / 26.0);
                                double sedMeso = noise(seed ^ 0x42434832L, x / 9.5, z / 9.5);
                                double gravelDrive = (1.0 - beachStyle) * 0.42 + sedMacro * 0.45 + sedMeso * 0.28 + column.slope() * 0.55;
                                double rockDrive = (1.0 - beachStyle) * 0.32 + column.slope() * 1.10 + sedMeso * 0.35 - cove * 0.30;

                                // Embedded upper-beach grass/soil turf hummocks so coastal grass grows organically on dunes!
                                boolean upperDune = height >= 65 && beachDrive < 0.66 && column.slope() < 0.28;
                                double turfPatch = noise(seed ^ 0x42434833L, x / 7.5, z / 7.5) + 0.45 * blendPatch;
                                if (upperDune && turfPatch > 0.46 + (beachDrive - 0.38) * 0.75) {
                                    BlockState turfTop = turfPatch > 0.72
                                        ? Blocks.GRASS_BLOCK.defaultBlockState()
                                        : (grains > 0.1 ? Blocks.ROOTED_DIRT.defaultBlockState() : Blocks.COARSE_DIRT.defaultBlockState());
                                    return new ColumnBlocks.SurfaceLayer(turfTop, Blocks.SAND.defaultBlockState(), 2);
                                }

                                // Rocky cobble/andesite clusters on exposed points & steeper toes
                                if (rockDrive > 0.64 && height <= 67) {
                                    BlockState hostRock = bedrockMaterial(terrain, x, height, z, column);
                                    BlockState stone = sedMeso > 0.25
                                        ? Blocks.COBBLESTONE.defaultBlockState()
                                        : (sedMeso < -0.20 ? Blocks.ANDESITE.defaultBlockState() : hostRock);
                                    return new ColumnBlocks.SurfaceLayer(stone, hostRock, 1);
                                }

                                // Shingle & pebble gravel lenses along tide line and mixed beaches
                                if (gravelDrive > 0.38 && (height <= 65 || gravelDrive > 0.54)) {
                                    BlockState grav = (sedMeso > 0.48 && column.slope() > 0.14)
                                        ? Blocks.COBBLESTONE.defaultBlockState()
                                        : Blocks.GRAVEL.defaultBlockState();
                                    return new ColumnBlocks.SurfaceLayer(grav, Blocks.GRAVEL.defaultBlockState(), 2);
                                }

                                // Pure warm coastal sand over sandstone
                                return new ColumnBlocks.SurfaceLayer(
                                    Blocks.SAND.defaultBlockState(), Blocks.SANDSTONE.defaultBlockState(), 3 + (int)(patches * 2.0)
                                );
                            }

                            if (beachDrive > 0.24) {
                                // Organic sandy-grassy backshore collar (mixes grass, coarse dirt & rooted dirt instead of rigid brown ring)
                                BlockState collar = (coherent + grains * 0.35 > 0.62)
                                    ? Blocks.GRASS_BLOCK.defaultBlockState()
                                    : (grains + blendPatch * 0.4 > 0.20
                                        ? Blocks.ROOTED_DIRT.defaultBlockState()
                                        : Blocks.COARSE_DIRT.defaultBlockState());
                                return new ColumnBlocks.SurfaceLayer(collar, Blocks.DIRT.defaultBlockState(), 2);
                            }
                        } else if (!terrain.settings().isV4OrLater()
                            && (kind == BiomeKind.BEACH
                                || height <= 67
                                    && dryness <= 0.62
                                    && kind != BiomeKind.STONY_SHORE
                                    && kind != BiomeKind.SEA_CLIFFS
                                    && kind != BiomeKind.WHITE_CLIFFS
                                    && kind != BiomeKind.SWAMP
                                    && kind != BiomeKind.MANGROVE_SWAMP
                                    && kind != BiomeKind.DESERT_OASIS
                                    && terrain.nearSurf(x, z))) {
                            double shoreHeight = Math.max(0.0, (height - 63) / 3.2);
                            double beachDrive = (kind == BiomeKind.BEACH ? 0.86 : 0.58)
                                - shoreHeight * 0.72
                                + (coherent - 0.5) * 0.28
                                + transition * 0.14
                                + column.deposition() * 0.1
                                + dither * 0.025;
                            if (beachDrive > 0.52) {
                                return new ColumnBlocks.SurfaceLayer(
                                    Blocks.SAND.defaultBlockState(), Blocks.SANDSTONE.defaultBlockState(), 3 + (int)(patches * 2.0)
                                );
                            }

                            if (beachDrive > 0.32) {
                                BlockState collar = grains + blendPatch * 0.4 > 0.25
                                    ? Blocks.ROOTED_DIRT.defaultBlockState()
                                    : Blocks.COARSE_DIRT.defaultBlockState();
                                return new ColumnBlocks.SurfaceLayer(collar, Blocks.DIRT.defaultBlockState(), 2);
                            }

                            if (beachDrive > 0.22) {
                                return new ColumnBlocks.SurfaceLayer(
                                    coherent > 0.55 ? Blocks.COARSE_DIRT.defaultBlockState() : Blocks.GRASS_BLOCK.defaultBlockState(),
                                    Blocks.DIRT.defaultBlockState(),
                                    3
                                );
                            }
                        }

                        if (kind == BiomeKind.WOODED_BADLANDS && height > 77 && column.slope() <= 0.42) {
                            double mesaSoil = patches + (coherent - 0.5) * 0.35 + (0.36 - column.slope()) * 0.45;
                            if (mesaSoil > 0.72 && column.slope() <= 0.28) {
                                return new ColumnBlocks.SurfaceLayer(Blocks.GRASS_BLOCK.defaultBlockState(), Blocks.DIRT.defaultBlockState(), 3);
                            }

                            if (mesaSoil > 0.36) {
                                BlockState top = grains + blendPatch * 0.35 > 0.32
                                    ? Blocks.ROOTED_DIRT.defaultBlockState()
                                    : Blocks.COARSE_DIRT.defaultBlockState();
                                return new ColumnBlocks.SurfaceLayer(top, Blocks.TERRACOTTA.defaultBlockState(), 3);
                            }
                        }

                        if (dryness > 0.62) {
                            boolean redAllowed = terrain.settings().isV4OrLater()
                                || kind == BiomeKind.BADLANDS
                                || kind == BiomeKind.WOODED_BADLANDS
                                || kind == BiomeKind.BRYCE_HOODOOS
                                || kind == BiomeKind.DESERT && height > 81;
                            boolean red = redAllowed && column.redSediments() + transition * 0.22 > 0.56;
                            BlockState surf = (red ? Blocks.RED_SAND : Blocks.SAND).defaultBlockState();
                            BlockState sub = (red ? Blocks.RED_SANDSTONE : Blocks.SANDSTONE).defaultBlockState();
                            return new ColumnBlocks.SurfaceLayer(surf, sub, 3 + (int)(patches * 2.0));
                        }

                        ColumnBlocks.SurfaceLayer slopeLayer = computeSlopeBlendedLayer(
                            terrain, column, x, z, height, biome, patches, grains, blendPatch, dither, pick, transition, outcrop, cliff, dryness
                        );
                        boolean v3Snow = terrain.settings().isV3OrLater();
                        double snowBiomeFade = terrain.settings().isV4OrLater() ? (1.0 - 0.80 * column.ecotone()) : 1.0;
                        double snowLine = terrain.settings().option(WorldOption.SNOW_LINE_Y)
                            + column.temperature() * 470.0
                            + patches * 87.0
                            + (kind == BiomeKind.CHERRY_GROVE ? 55.0 * snowBiomeFade : 0.0)
                            + (v3Snow && kind == BiomeKind.ALPINE_VALLEY ? 105.0 * snowBiomeFade : 0.0)
                            - (kind == BiomeKind.ALPINE_CRAGS ? (v3Snow ? 55.0 : 95.0) * snowBiomeFade : 0.0);
                        double incision = height > 153 ? terrain.mountainIncisionAt(x, z) : 0.0;
                        double couloirScale = v3Snow
                            ? (kind == BiomeKind.ALPINE_CRAGS ? 74.0 : 48.0)
                            : (kind == BiomeKind.ALPINE_CRAGS ? 156.0 : 104.0);
                        // Keep snow couloir tongues strictly in the high alpine belt near snowLine — never
                        // bleeding down into warm green mountain valleys or subalpine forests.
                        double alpineZoneMask = v3Snow
                            ? Math.clamp((height - (snowLine - 90.0)) / 100.0, 0.0, 1.0)
                            : 1.0;
                        double couloirBonus = incision * couloirScale * alpineZoneMask * (1.0 - Math.clamp((column.slope() - 0.65) / 0.5, 0.0, 1.0));
                        double volcanoHeat = height > 123 && terrain.isVolcanoActiveAt(x, z) ? terrain.volcanoInfluenceAt(x, z) * 180.0 : 0.0;
                        double snowOver = height + couloirBonus - volcanoHeat - snowLine;
                        if (snowOver > -12.0) {
                            double snowAlt = Math.clamp((snowOver + 12.0) / 30.0, 0.0, 1.0);
                            double windScour = (1.0 - incision) * Math.clamp((outcrop - (kind == BiomeKind.ALPINE_CRAGS ? 0.46 : 0.56)) * 1.55, 0.0, 0.64);
                            double slopeCap = kind == BiomeKind.ALPINE_CRAGS ? 0.74 + 0.18 * incision : 0.82 + 0.14 * incision;
                            double snowSlope = Math.clamp((slopeCap - outcrop) / 0.28, 0.0, 1.0);
                            double snowChance = snowAlt * snowSlope - windScour + 0.16 * blendPatch + (v3Snow ? 0.0 : 0.1 * dither);
                            if (terrain.settings().waterWindTracesEnabled()) {
                                double ribSignal = splitSnowRibSignal(terrain, seed, column, x, z);
                                snowChance -= ribSignal * (v3Snow ? 0.28 : 0.42);
                            }

                            if (snowChance > 0.5) {
                                if (v3Snow) {
                                    // 2-3 blocks of snow depth prevent grey rock side-faces from poking through every
                                    // 1-block stair step (which otherwise causes severe striped barcode moire on slopes).
                                    int snowDepth = snowChance > 0.68 ? 3 : 2;
                                    return new ColumnBlocks.SurfaceLayer(
                                        Blocks.SNOW_BLOCK.defaultBlockState(), Blocks.SNOW_BLOCK.defaultBlockState(), snowDepth
                                    );
                                }
                                return new ColumnBlocks.SurfaceLayer(
                                    Blocks.SNOW_BLOCK.defaultBlockState(), bedrockMaterial(terrain, x, height - 1, z, column), 0
                                );
                            }
                        }

                        if (!submerged && terrain.settings().waterWindTracesEnabled() && column.slope() <= 0.42) {
                            double pocket = terrain.terraceGravelAt(x, z);
                            if (pocket > 0.28) {
                                double edgeMix = pocket + (coherent - 0.5) * 0.24 + grains * 0.1;
                                if (edgeMix > 0.62) {
                                    BlockState sub = edgeMix > 0.8 ? Blocks.GRAVEL.defaultBlockState() : Blocks.COARSE_DIRT.defaultBlockState();
                                    return new ColumnBlocks.SurfaceLayer(Blocks.GRAVEL.defaultBlockState(), sub, 2);
                                }

                                if (edgeMix > 0.4) {
                                    BlockState top = (grains > 0.15 ? Blocks.COARSE_DIRT : Blocks.GRAVEL).defaultBlockState();
                                    return new ColumnBlocks.SurfaceLayer(top, Blocks.DIRT.defaultBlockState(), 2);
                                }
                            }
                        }

                        return slopeLayer;
                    }
                }
            }
        } else {
            double silt = transition + column.humidity() * 0.26 + column.deposition() * 0.31 - outcrop * 0.34 + blendPatch * 0.14 + (coherent - 0.5) * 0.22;
            int depth = column.waterLevel() - height;
            BlockState surf;
            if (silt > 0.3 && depth < 4) {
                surf = Blocks.MUD.defaultBlockState();
            } else if (silt > 0.16 && depth < 4) {
                double t = (silt - 0.16) / 0.14;
                surf = (coherent + dither * 0.04 < t ? Blocks.MUD : Blocks.CLAY).defaultBlockState();
            } else if (silt > -0.02) {
                surf = Blocks.CLAY.defaultBlockState();
            } else if (silt > -0.18) {
                double t = (silt + 0.18) / 0.16;
                BlockState edge = depth <= 6 && !(outcrop > 0.44) ? Blocks.SAND.defaultBlockState() : Blocks.GRAVEL.defaultBlockState();
                double c = coherent + dither * 0.04;
                surf = c < t * 0.85 ? Blocks.CLAY.defaultBlockState() : (c < t * 0.85 + 0.35 ? Blocks.GRAVEL.defaultBlockState() : edge);
            } else if (silt < -0.44 || depth > 8 || outcrop > 0.52) {
                surf = Blocks.GRAVEL.defaultBlockState();
            } else if (!(silt < -0.28) && depth <= 6 && !(outcrop > 0.42)) {
                surf = Blocks.SAND.defaultBlockState();
            } else {
                double t = Math.clamp((-0.28 - silt) / 0.16, 0.0, 1.0);
                surf = (coherent + dither * 0.04 < 0.3 + t * 0.55 ? Blocks.GRAVEL : Blocks.SAND).defaultBlockState();
            }

            BlockState sub = surf.is(Blocks.SAND) ? Blocks.SANDSTONE.defaultBlockState() : surf;
            return new ColumnBlocks.SurfaceLayer(surf, sub, 1 + (int)(column.deposition() * 3.0));
        }
    }

    private static ColumnBlocks.SurfaceLayer computeSlopeBlendedLayer(
        TerrainEngine terrain,
        TerrainEngine.Column column,
        int x,
        int z,
        int height,
        String biome,
        double patches,
        double grains,
        double blendPatch,
        double dither,
        double pick,
        double transition,
        double outcrop,
        boolean cliff,
        double dryness
    ) {
        double swampThreshold = terrain.settings().isV4OrLater() ? 0.24 + column.ecotone() * 0.42 : 0.24;
        BlockState biomeSoil = (biome.contains("swamp") && patches > swampThreshold
                ? Blocks.MUD
                : (
                    biome.contains("old_growth") && transition > -0.06 + column.ecotone() * 0.25
                        ? Blocks.PODZOL
                        : (
                            (!(dryness > 0.48) || !(transition > -0.1)) && (!(column.riverInfluence() > 0.52) || !(patches > 0.38))
                                ? Blocks.GRASS_BLOCK
                                : Blocks.COARSE_DIRT
                        )
                ))
            .defaultBlockState();
        boolean v3Smooth = terrain.settings().isV3OrLater();
        double rawSlope = column.weatheredSlope();
        double alpine;
        double sediment = 0.0;
        double erosion = 0.0;
        if (v3Smooth) {
            // Respect real climatic treeline: gentle montane/subalpine slopes keep soil & forest up to ~Y=335+
            // while steep rock faces and true high-alpine elevations expose bare stratified stone.
            double treelineY = 335.0 + column.temperature() * 140.0 + patches * 35.0;
            alpine = Math.clamp((height - treelineY) / 145.0, 0.0, 0.46);
            if (height > 74) {
                sediment = terrain.mountainSedimentAt(x, z);
                erosion = terrain.mountainIncisionAt(x, z);
            }
        } else {
            alpine = Math.clamp((height - 188) / 150.0, 0.0, 0.45);
        }
        if (column.biome() == BiomeKind.CHERRY_GROVE) {
            double gentleValley = 1.0 - Math.clamp((column.slope() - 0.24) / 0.22, 0.0, 1.0);
            alpine *= 1.0 - 0.96 * gentleValley;
            rawSlope *= Math.clamp((column.slope() - 0.24) / 0.2, 0.0, 1.0);
        } else if (column.biome() == BiomeKind.ALPINE_VALLEY) {
            // Keep carved alpine river valleys lush green & walkable even at higher elevations.
            double gentleValley = 1.0 - Math.clamp((column.slope() - 0.26) / 0.22, 0.0, 1.0);
            alpine *= 1.0 - 0.88 * gentleValley;
            rawSlope *= Math.clamp((column.slope() - 0.28) / 0.22, 0.0, 1.0);
        }

        double slopeDrive = v3Smooth
            ? Math.max(0.0, rawSlope + alpine + erosion * 0.14 * rawSlope - sediment * 0.22)
            : (rawSlope + alpine);
        if (slopeDrive <= 0.025) {
            return new ColumnBlocks.SurfaceLayer(biomeSoil, Blocks.DIRT.defaultBlockState(), 3 + (int)(patches * 2.0));
        }

        double slopeMask = Math.clamp(slopeDrive * 3.0, 0.0, 1.0);
        double rockProgress = slopeDrive + (v3Smooth ? (0.11 * patches + 0.025 * grains) : (0.1 * patches + 0.06 * grains)) * slopeMask;
        double baseBlend = Math.clamp((rockProgress - (v3Smooth ? 0.16 : 0.14)) / (v3Smooth ? 0.66 : 0.54), 0.0, 1.0);
        double blended = baseBlend + (v3Smooth ? (0.10 * blendPatch + 0.025 * dither) : (0.09 * blendPatch + 0.05 * dither)) * slopeMask;
        if (blended < 0.14) {
            return new ColumnBlocks.SurfaceLayer(biomeSoil, Blocks.DIRT.defaultBlockState(), 3 + (int)(patches * 2.0));
        }

        if (blended < 0.28) {
            double t = (blended - 0.14) / 0.14;
            BlockState surf;
            if (v3Smooth) {
                double patchRoll = 0.5 + 0.38 * patches + 0.12 * blendPatch;
                if (patchRoll < 0.78 * (1.0 - t) + 0.16) {
                    surf = biomeSoil;
                } else {
                    surf = (biome.contains("taiga") || biome.contains("grove") || height > 175
                        ? Blocks.PODZOL
                        : Blocks.MOSS_BLOCK).defaultBlockState();
                }
            } else if (pick < 0.62 * (1.0 - t)) {
                surf = biomeSoil;
            } else if (pick > 0.72 + 0.18 * (1.0 - t)) {
                surf = Blocks.GRAVEL.defaultBlockState();
            } else if (grains + 0.25 * dither > 0.1) {
                surf = Blocks.ROOTED_DIRT.defaultBlockState();
            } else {
                surf = Blocks.COARSE_DIRT.defaultBlockState();
            }

            return new ColumnBlocks.SurfaceLayer(surf, Blocks.DIRT.defaultBlockState(), 2);
        } else {
            BlockState rock = bedrockMaterial(terrain, x, height, z, column);
            BlockState belowRock = bedrockMaterial(terrain, x, height - 1, z, column);
            if (blended < 0.52) {
                double t = (blended - 0.28) / 0.24;
                BlockState surf;
                if (v3Smooth) {
                    double screeRoll = 0.5 + 0.38 * patches + 0.12 * blendPatch;
                    double talusBoost = sediment * 0.42;
                    if (screeRoll < (0.18 + talusBoost) * (1.0 - 0.65 * t)) {
                        surf = Blocks.GRAVEL.defaultBlockState();
                    } else if (screeRoll < (0.34 + talusBoost * 0.5) * (1.0 - 0.55 * t)) {
                        surf = Blocks.ANDESITE.defaultBlockState();
                    } else {
                        surf = rock;
                    }
                } else if (t < 0.22 && pick < 0.2 * (1.0 - t / 0.22)) {
                    surf = (grains > 0.0 ? Blocks.ROOTED_DIRT : Blocks.COARSE_DIRT).defaultBlockState();
                } else if (pick < 0.44 * (1.0 - 0.5 * t)) {
                    surf = Blocks.GRAVEL.defaultBlockState();
                } else if (pick > 0.48 + 0.24 * (1.0 - t)) {
                    surf = rock;
                } else {
                    surf = (grains > 0.12 ? Blocks.COBBLESTONE : Blocks.ANDESITE).defaultBlockState();
                }

                return new ColumnBlocks.SurfaceLayer(
                    surf, belowRock, !surf.is(Blocks.GRAVEL) && !surf.is(Blocks.COARSE_DIRT) && !surf.is(Blocks.ROOTED_DIRT) ? 0 : 1
                );
            } else if (blended < 0.72 && (!cliff || !(baseBlend > 0.68))) {
                double t = (blended - 0.52) / 0.2;
                BlockState surf;
                if (v3Smooth) {
                    surf = rock;
                } else if (pick < 0.18 * (1.0 - t)) {
                    surf = Blocks.GRAVEL.defaultBlockState();
                } else if (pick < 0.36 * (1.0 - t)) {
                    surf = (grains > 0.05 ? Blocks.ANDESITE : Blocks.TUFF).defaultBlockState();
                } else {
                    surf = rock;
                }

                return new ColumnBlocks.SurfaceLayer(surf, belowRock, 0);
            } else {
                return new ColumnBlocks.SurfaceLayer(rock, belowRock, 0);
            }
        }
    }

    public static boolean isTreePlantableSurface(TerrainEngine terrain, long seed, TerrainEngine.Column column, int x, int z, boolean mangrove) {
        if (column.biome() == BiomeKind.TSINGY_SPIRES && terrain.tsingyLiftAt(x, z, column) >= 1.25) {
            return false;
        }

        BlockState surf = computeSurfaceLayer(terrain, seed, column, x, z).surface();
        return isPlantableSoilBlock(surf, column.slope(), mangrove);
    }

    public static double splitSnowRibSignal(TerrainEngine terrain, long seed, TerrainEngine.Column column, int x, int z) {
        if (!terrain.settings().waterWindTracesEnabled()) {
            return 0.0;
        }

        int centerH = column.height();
        if (centerH >= 128 && column.waterLevel() <= centerH) {
            double slope = column.slope();
            if (slope > 0.92) {
                return 0.0;
            }

            double altMask = smoothRange(128.0, 143.0, centerH);
            if (altMask <= 0.0) {
                return 0.0;
            }

            double avg4 = 0.25
                * (
                    terrain.sample(x + 8, z).height()
                        + terrain.sample(x - 8, z).height()
                        + terrain.sample(x, z + 8).height()
                        + terrain.sample(x, z - 8).height()
                );
            double convexity = centerH - avg4;
            if (convexity > 1.8) {
                if (slope < 0.22) {
                    return 0.0;
                }

                double convFactor = smoothRange(1.8, 4.2, convexity);
                double slopeWindow = smoothRange(0.22, 0.3, slope) * (1.0 - smoothRange(0.84, 0.92, slope));
                double ribField = anisotropicRibField(seed, x, z);
                double ribAlign = 0.22 + 0.78 * smoothRange(-0.45, 0.45, ribField);
                return Math.clamp(altMask * convFactor * slopeWindow * ribAlign, 0.0, 1.0);
            } else if (convexity < -1.0 && slope <= 0.58) {
                double hollowFactor = smoothRange(1.0, 3.2, -convexity);
                double slopeWindow = 1.0 - smoothRange(0.48, 0.58, slope);
                double ribField = anisotropicRibField(seed, x, z);
                double asym = TerrainNoise.simplex(seed ^ 1359642417L, x, z, 88.0);
                double tongueBias = 0.55 + 0.45 * smoothRange(-0.65, 0.55, -ribField + 0.22 * asym);
                return -Math.clamp(0.65 * altMask * hollowFactor * slopeWindow * tongueBias, 0.0, 0.65);
            } else {
                return 0.0;
            }
        } else {
            return 0.0;
        }
    }

    private static double anisotropicRibField(long seed, int x, int z) {
        double sx = x / 256.0;
        double sz = z / 256.0;
        long ix = (long)Math.floor(sx);
        long iz = (long)Math.floor(sz);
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
        double ox = ix * 256.0;
        double oz = iz * 256.0;
        double angle = TerrainNoise.simplex(seed ^ 1369901841L, ox, oz, 640.0) * Math.PI;
        double cosA = Math.cos(angle);
        double sinA = Math.sin(angle);
        double dx = x - ox;
        double dz = z - oz;
        double u = dx * cosA + dz * sinA;
        double v = -dx * sinA + dz * cosA;
        long sectorSalt = TerrainNoise.hash(seed ^ 1369901865L, ix, iz);
        double primary = TerrainNoise.simplex(sectorSalt, u / 2.888888888888889, v, 18.0);
        double secondary = TerrainNoise.simplex(sectorSalt ^ -7046029254386353131L, u / 2.4555555555555553, v * 1.35, 11.700000000000001);
        return primary * 0.78 + secondary * 0.22;
    }

    private static double smoothRange(double min, double max, double value) {
        double t = Math.clamp((value - min) / (max - min), 0.0, 1.0);
        return t * t * (3.0 - 2.0 * t);
    }

    public static ColumnBlocks.CalderaTongue sampleCalderaTongue(TerrainEngine terrain, long seed, TerrainEngine.Column column, int x, int z) {
        if (terrain != null && column != null && terrain.settings().waterWindTracesEnabled()) {
            if (column.biome() != BiomeKind.VOLCANIC_CALDERA) {
                return ColumnBlocks.CalderaTongue.NONE;
            }

            if (column.waterLevel() > column.height()) {
                return ColumnBlocks.CalderaTongue.NONE;
            }

            if (terrain.volcanoActiveLavaY(x, z) != Integer.MIN_VALUE) {
                return ColumnBlocks.CalderaTongue.NONE;
            }

            double lavaCh = terrain.volcanoLavaChannelAt(x, z);
            if (lavaCh > 0.22) {
                return ColumnBlocks.CalderaTongue.NONE;
            }

            double vInf = terrain.volcanoInfluenceAt(x, z);
            if (vInf < 0.18) {
                return ColumnBlocks.CalderaTongue.NONE;
            }

            boolean activeVolcano = terrain.isVolcanoActiveAt(x, z);
            if (!activeVolcano || !(lavaCh > 0.08) && !(vInf > 0.86)) {
                ColumnBlocks.CachedVolcanoAnchor anchor = cachedVolcanoCenter(terrain, x, z);
                if (!anchor.found()) {
                    return ColumnBlocks.CalderaTongue.NONE;
                }

                int vx = anchor.vx();
                int vz = anchor.vz();
                double dx = x - vx;
                double dz = z - vz;
                double dist = Math.hypot(dx, dz);
                if (dist < 10.0) {
                    return ColumnBlocks.CalderaTongue.NONE;
                }

                long vSalt = TerrainNoise.hash(seed ^ 3390956705L, vx, vz);
                double ang = Math.atan2(dz, dx);
                double base0 = TerrainNoise.unit(TerrainNoise.mix(vSalt + 11L)) * (Math.PI * 2);
                double bestAbsOffset = Double.POSITIVE_INFINITY;
                long bestFlowSalt = 0L;

                for (int k = 0; k < 3; k++) {
                    double jitter = k == 0 ? 0.0 : (TerrainNoise.unit(TerrainNoise.mix(vSalt + 17L + k * 6L)) - 0.5) * 0.42;
                    double sectorAng = base0 + k * (Math.PI * 2.0 / 3.0) + jitter;
                    long flowSalt = TerrainNoise.mix(vSalt + 31L * (k + 1));
                    double meander = 0.075 * TerrainNoise.simplex(flowSalt + 1L, dist, 19.0, 105.0)
                        + 0.028 * TerrainNoise.simplex(flowSalt + 2L, dist, 73.0, 42.0);
                    double dAng = Math.atan2(Math.sin(ang - (sectorAng + meander)), Math.cos(ang - (sectorAng + meander)));
                    double absOff = Math.abs(dAng * dist);
                    if (absOff < bestAbsOffset) {
                        bestAbsOffset = absOff;
                        bestFlowSalt = flowSalt;
                    }
                }

                if (bestAbsOffset > 14.5) {
                    return ColumnBlocks.CalderaTongue.NONE;
                }

                double wobble = 0.8 * TerrainNoise.simplex(bestFlowSalt + 53L, x, z, 13.0) + 0.35 * TerrainNoise.simplex(bestFlowSalt + 59L, x, z, 5.5);
                if (!activeVolcano && vInf > 0.94) {
                    long lakeProbe = nearbyCalmLakeProbe(terrain, x, z);
                    if (lakeProbe != Long.MIN_VALUE) {
                        int lakeWaterY = (int)(lakeProbe >> 32);
                        int lakeDist = (int)lakeProbe;
                        int aboveWater = column.height() - lakeWaterY;
                        if (aboveWater >= 0 && aboveWater <= 24) {
                            double splitEdge = 4.3 + wobble * 0.45;
                            double outerEdge = 11.2 + wobble * 0.7;
                            if (lakeDist <= 8 && aboveWater <= 5) {
                                if (bestAbsOffset < splitEdge) {
                                    return ColumnBlocks.CalderaTongue.CALM_SHORE_BEACH;
                                }

                                if (bestAbsOffset <= outerEdge) {
                                    return ColumnBlocks.CalderaTongue.DARK_TONGUE;
                                }

                                return ColumnBlocks.CalderaTongue.NONE;
                            }

                            if (bestAbsOffset < 3.8 + wobble * 0.4) {
                                return ColumnBlocks.CalderaTongue.PALE_REMNANT;
                            }

                            if (bestAbsOffset >= 4.2 + wobble * 0.4 && bestAbsOffset <= outerEdge) {
                                return ColumnBlocks.CalderaTongue.DARK_TONGUE;
                            }
                        }
                    }

                    return ColumnBlocks.CalderaTongue.NONE;
                } else {
                    double slope = column.slope();
                    if (slope > 0.55) {
                        return ColumnBlocks.CalderaTongue.NONE;
                    }

                    double gentle = smoothRange(0.4, 0.14, slope);
                    double flankT = smoothRange(0.9, 0.36, vInf);
                    if (flankT < 0.38) {
                        double halfW = 2.5 + 2.0 * (flankT / 0.38) + 1.2 * gentle;
                        return bestAbsOffset <= halfW + wobble * 0.7 ? ColumnBlocks.CalderaTongue.DARK_TONGUE : ColumnBlocks.CalderaTongue.NONE;
                    }

                    if (flankT <= 0.74) {
                        double fork = smoothRange(0.38, 0.58, flankT);
                        if (flankT >= 0.42 && flankT <= 0.68) {
                            double remT = Math.clamp((flankT - 0.42) / 0.26, 0.0, 1.0);
                            double remRadius = 3.7 * Math.sin(Math.PI * remT);
                            if (remRadius > 0.55 && bestAbsOffset < remRadius + wobble * 0.4) {
                                return ColumnBlocks.CalderaTongue.PALE_REMNANT;
                            }
                        }

                        double innerEdge = 4.5 * fork;
                        double outerEdge = 4.8 + 4.7 * fork + 2.0 * gentle;
                        return bestAbsOffset >= innerEdge + wobble * 0.4 && bestAbsOffset <= outerEdge + wobble * 0.7
                            ? ColumnBlocks.CalderaTongue.DARK_TONGUE
                            : ColumnBlocks.CalderaTongue.NONE;
                    } else {
                        double tipFade = 1.0 - smoothRange(0.86, 1.0, flankT);
                        double innerEdge = 4.5;
                        double outerEdge = (9.5 + 2.0 * gentle) * (0.55 + 0.45 * tipFade);
                        if (tipFade > 0.08 && bestAbsOffset >= innerEdge + wobble * 0.4 && bestAbsOffset <= outerEdge + wobble * 0.7) {
                            return ColumnBlocks.CalderaTongue.DARK_TONGUE;
                        }

                        if (!activeVolcano && bestAbsOffset < innerEdge + wobble * 0.4) {
                            boolean calmShore = column.lakeShoreline() > 0.04;
                            if (!calmShore && slope <= 0.18) {
                                long lakeProbe = nearbyCalmLakeProbe(terrain, x, z);
                                if (lakeProbe != Long.MIN_VALUE) {
                                    int lakeWaterY = (int)(lakeProbe >> 32);
                                    calmShore = column.height() <= lakeWaterY + 5;
                                }
                            }

                            if (calmShore) {
                                return ColumnBlocks.CalderaTongue.CALM_SHORE_BEACH;
                            }
                        }

                        return ColumnBlocks.CalderaTongue.NONE;
                    }
                }
            } else {
                return ColumnBlocks.CalderaTongue.NONE;
            }
        } else {
            return ColumnBlocks.CalderaTongue.NONE;
        }
    }

    private static ColumnBlocks.CachedVolcanoAnchor cachedVolcanoCenter(TerrainEngine terrain, int x, int z) {
        int tx = Math.floorDiv(x, 128);
        int tz = Math.floorDiv(z, 128);
        int slot = (tx * 73856093 ^ tz * 19349663 ^ System.identityHashCode(terrain)) & 63;
        ColumnBlocks.CachedVolcanoAnchor cached = VOLCANO_CACHE.get(slot);
        if (cached != null && cached.engineRef().get() == terrain && cached.tx() == tx && cached.tz() == tz) {
            return cached;
        }

        int[] hit = terrain.nearestVolcano(tx * 128 + 64, tz * 128 + 64, 1);
        ColumnBlocks.CachedVolcanoAnchor built = hit != null
            ? new ColumnBlocks.CachedVolcanoAnchor(new WeakReference<>(terrain), tx, tz, true, hit[0], hit[2])
            : new ColumnBlocks.CachedVolcanoAnchor(new WeakReference<>(terrain), tx, tz, false, 0, 0);
        VOLCANO_CACHE.set(slot, built);
        return built;
    }

    private static long nearbyCalmLakeProbe(TerrainEngine terrain, int x, int z) {
        int wy = probeCalmLakeRing(terrain, x, z, CALDERA_LAKE_RING_1);
        if (wy != Integer.MIN_VALUE) {
            return (long)wy << 32 | 2L;
        }

        wy = probeCalmLakeRing(terrain, x, z, CALDERA_LAKE_RING_2);
        if (wy != Integer.MIN_VALUE) {
            return (long)wy << 32 | 6L;
        }

        wy = probeCalmLakeRing(terrain, x, z, CALDERA_LAKE_RING_3);
        return wy != Integer.MIN_VALUE ? (long)wy << 32 | 12L : Long.MIN_VALUE;
    }

    private static int probeCalmLakeRing(TerrainEngine terrain, int x, int z, int[][] offsets) {
        for (int[] off : offsets) {
            TerrainEngine.Column nc = terrain.sample(x + off[0], z + off[1]);
            if (nc.lake() && nc.waterLevel() > nc.height()) {
                return nc.waterLevel();
            }
        }

        return Integer.MIN_VALUE;
    }

    public static boolean isSnowSurface(TerrainEngine terrain, long seed, TerrainEngine.Column column, int x, int z) {
        return computeSurfaceLayer(terrain, seed, column, x, z).surface().is(Blocks.SNOW_BLOCK);
    }

    public static boolean isPlantableSoilBlock(BlockState state, double slope, boolean mangrove) {
        if (state.is(Blocks.GRASS_BLOCK) || state.is(Blocks.DIRT) || state.is(Blocks.PODZOL) || state.is(Blocks.MOSS_BLOCK) || state.is(Blocks.MYCELIUM)) {
            return slope <= 0.62;
        } else if (state.is(Blocks.MUD)) {
            return slope <= 0.62;
        } else if (state.is(Blocks.ROOTED_DIRT)) {
            return slope <= 0.46;
        } else if (state.is(Blocks.COARSE_DIRT)) {
            return slope <= 0.44;
        } else {
            return mangrove && (state.is(Blocks.CLAY) || state.is(Blocks.SAND)) ? slope <= 0.45 : false;
        }
    }

    private BlockState highOre(int y, BlockState host, boolean ironOnly) {
        int cellY = y >> 3;
        if (cellY != this.oreCellY) {
            this.oreCellY = cellY;
            long bits = hash(this.seed ^ 569940296279L, this.x >> 3, cellY, this.z >> 3);
            int oreCutoff = (int)Math.round(Math.clamp(3.0 * this.highOreChance, 0.0, 15.0));
            this.oreCellEligible = (bits & HIGH_ORE_GATE_MASK) < oreCutoff;
            if (this.oreCellEligible) {
                // Strictly disjoint bit slices: [0..3] gate, [4..9] dx, [10..15] dz, [16..21] dy, [24..35] ore roll.
                double dx = (this.x & 7) - 2.2 - ((bits >>> HIGH_ORE_DX_SHIFT) & HIGH_ORE_DX_MASK) / 22.0;
                double dz = (this.z & 7) - 2.2 - ((bits >>> HIGH_ORE_DZ_SHIFT) & HIGH_ORE_DZ_MASK) / 22.0;
                this.oreHorizontal = dx * dx * 0.27 + dz * dz * 0.21;
                this.oreCenterY = (cellY << 3) + 2.2 + ((bits >>> HIGH_ORE_DY_SHIFT) & HIGH_ORE_DY_MASK) / 22.0;
                this.oreCellRoll = (int)((bits >>> HIGH_ORE_ROLL_SHIFT) & HIGH_ORE_ROLL_MASK);
            }
        }

        if (!this.oreCellEligible) {
            return null;
        }

        double dy = y - this.oreCenterY;
        double distSq = this.oreHorizontal + dy * dy * 0.37;
        if (distSq >= 1.0) {
            return null;
        }

        int roll = this.oreCellRoll;
        if (ironOnly) {
            return roll < 1760 ? StrataOreBlocks.matchHost(host, Blocks.IRON_ORE.defaultBlockState(), y) : null;
        }

        int depth = this.column.height() - y;
        double cellDepth = this.column.height() - this.oreCenterY;
        BiomeKind biome = this.column.biome();
        boolean aridGold = biome == BiomeKind.BADLANDS || biome == BiomeKind.WOODED_BADLANDS || biome == BiomeKind.BRYCE_HOODOOS;
        boolean alpinePeak = biome == BiomeKind.JAGGED_PEAKS
            || biome == BiomeKind.STONY_PEAKS
            || biome == BiomeKind.FROZEN_PEAKS
            || biome == BiomeKind.GROVE
            || biome == BiomeKind.YOSEMITE_VALLEY
            || biome == BiomeKind.VOLCANIC_CALDERA;

        Block selected;
        double maxDistSq;
        if (roll < 1760) {
            selected = Blocks.IRON_ORE;
            maxDistSq = 1.0;
        } else if (roll < 2560) {
            selected = Blocks.COAL_ORE;
            maxDistSq = 1.0;
        } else if (roll < 3080) {
            selected = Blocks.COPPER_ORE;
            maxDistSq = 1.0;
        } else if (roll < 3400) {
            if (aridGold || (depth >= 12 && cellDepth >= 12.0)) {
                selected = Blocks.GOLD_ORE;
                maxDistSq = 0.45;
            } else {
                selected = Blocks.COAL_ORE;
                maxDistSq = 0.75;
            }
        } else if (roll < 3660) {
            if (aridGold) {
                selected = Blocks.GOLD_ORE;
                maxDistSq = 0.48;
            } else if (depth >= 24 && cellDepth >= 24.0) {
                selected = Blocks.REDSTONE_ORE;
                maxDistSq = 0.48;
            } else {
                selected = Blocks.IRON_ORE;
                maxDistSq = 0.70;
            }
        } else if (roll < 3860) {
            if (depth >= 24 && cellDepth >= 24.0) {
                selected = Blocks.LAPIS_ORE;
                maxDistSq = 0.45;
            } else {
                selected = Blocks.COPPER_ORE;
                maxDistSq = 0.70;
            }
        } else if (roll < 3992) {
            if (y >= 480 && (alpinePeak || cellDepth >= 16.0)) {
                selected = Blocks.EMERALD_ORE;
                maxDistSq = 0.16;
            } else {
                return null;
            }
        } else if (depth >= 48 && cellDepth >= 48.0) {
            selected = Blocks.DIAMOND_ORE;
            maxDistSq = 0.30;
        } else {
            return null;
        }

        return distSq < maxDistSq ? StrataOreBlocks.matchHost(host, selected.defaultBlockState(), y) : null;
    }

    private BlockState deepOre(int y, BlockState host) {
        int cellY = y >> 3;
        if (cellY != this.deepOreCellY) {
            this.deepOreCellY = cellY;
            long bits = hash(this.seed ^ 904321876543L, this.x >> 3, cellY, this.z >> 3);
            this.deepOreCellEligible = (bits & DEEP_ORE_GATE_MASK) < 7L;
            if (this.deepOreCellEligible) {
                // Strictly disjoint bit slices: [0..4] gate, [5..10] dx, [11..16] dz, [17..22] dy, [24..35] ore roll.
                double dx = (this.x & 7) - 2.2 - ((bits >>> DEEP_ORE_DX_SHIFT) & DEEP_ORE_DX_MASK) / 22.0;
                double dz = (this.z & 7) - 2.2 - ((bits >>> DEEP_ORE_DZ_SHIFT) & DEEP_ORE_DZ_MASK) / 22.0;
                this.deepOreHorizontal = dx * dx * 0.27 + dz * dz * 0.21;
                this.deepOreCenterY = (cellY << 3) + 2.2 + ((bits >>> DEEP_ORE_DY_SHIFT) & DEEP_ORE_DY_MASK) / 22.0;
                this.deepOreCellRoll = (int)((bits >>> DEEP_ORE_ROLL_SHIFT) & DEEP_ORE_ROLL_MASK);
            }
        }

        if (!this.deepOreCellEligible) {
            return null;
        }

        double dy = y - this.deepOreCenterY;
        double distSq = this.deepOreHorizontal + dy * dy * 0.37;
        if (distSq >= 0.72) {
            return null;
        }

        int roll = this.deepOreCellRoll;
        Block selected;
        double maxDistSq;
        if (roll < 960) {
            selected = Blocks.DEEPSLATE_IRON_ORE;
            maxDistSq = 0.72;
        } else if (roll < 1500) {
            selected = Blocks.DEEPSLATE_COPPER_ORE;
            maxDistSq = 0.72;
        } else if (roll < 2180) {
            selected = Blocks.DEEPSLATE_GOLD_ORE;
            maxDistSq = 0.50;
        } else if (roll < 3020) {
            selected = Blocks.DEEPSLATE_REDSTONE_ORE;
            maxDistSq = 0.50;
        } else if (roll < 3560) {
            selected = Blocks.DEEPSLATE_LAPIS_ORE;
            maxDistSq = 0.38;
        } else {
            double deepSpan = Math.max(1.0, -65.0 - this.deepOreMinY);
            double depthFrac = Math.clamp((-65.0 - this.deepOreCenterY) / deepSpan, 0.0, 1.0);
            int diamondMinRoll = 3840 - (int)Math.round(depthFrac * 280.0);
            if (roll < diamondMinRoll) {
                return null;
            }
            selected = Blocks.DEEPSLATE_DIAMOND_ORE;
            maxDistSq = 0.32;
        }

        return distSq < maxDistSq ? StrataOreBlocks.matchHost(host, selected.defaultBlockState(), y) : null;
    }

    private static long organicCell(long seed, int x, int y, int z, int scale) {
        int wx = x + (int)((mix(seed ^ (y >> 1) * -7046029254386353131L ^ (z >> 1) * -4658895280553007687L) & 3L) - 1L);
        int wy = y + (int)((mix(seed ^ (x >> 1) * -4658895280553007687L ^ (z >> 1) * -7723592293110705685L) & 3L) - 1L);
        int wz = z + (int)((mix(seed ^ (x >> 1) * -7723592293110705685L ^ (y >> 1) * -7046029254386353131L) & 3L) - 1L);
        return hash(seed, Math.floorDiv(wx, scale), Math.floorDiv(wy, scale), Math.floorDiv(wz, scale));
    }

    private static double noise(long seed, double x, double z) {
        int xi = (int)Math.floor(x);
        int zi = (int)Math.floor(z);
        double dx = x - xi;
        double dz = z - zi;
        dx = dx * dx * (3.0 - 2.0 * dx);
        dz = dz * dz * (3.0 - 2.0 * dz);
        double a = unit(hash(seed, xi, 0, zi));
        double b = unit(hash(seed, xi + 1, 0, zi));
        double c = unit(hash(seed, xi, 0, zi + 1));
        double d = unit(hash(seed, xi + 1, 0, zi + 1));
        return (a + (b - a) * dx) * (1.0 - dz) + (c + (d - c) * dx) * dz;
    }

    private static double unit(long bits) {
        return (bits >>> 11) * 2.220446E-16F - 1.0;
    }

    private static double unit01(long bits) {
        return (bits >>> 11) * 1.110223E-16F;
    }

    private static long hash(long seed, int x, int y, int z) {
        return mix(seed ^ x * -5288421976011416549L ^ y * -7046029254386353131L ^ z * -3335678366873096957L);
    }

    private static long mix(long bits) {
        bits = (bits ^ bits >>> 30) * -4658895280553007687L;
        bits = (bits ^ bits >>> 27) * -7723592293110705685L;
        return bits ^ bits >>> 31;
    }

    private record CachedVolcanoAnchor(WeakReference<TerrainEngine> engineRef, int tx, int tz, boolean found, int vx, int vz) {
    }

    public enum CalderaTongue {
        NONE,
        DARK_TONGUE,
        PALE_REMNANT,
        CALM_SHORE_BEACH;
    }

    private static final class Palette {
        static final BlockState AIR = Blocks.AIR.defaultBlockState();
        static final BlockState WATER = Blocks.WATER.defaultBlockState();
        static final BlockState FALLING_WATER = Fluids.WATER.getFlowing(8, true).createLegacyBlock();
        static final BlockState SPILLING_WATER = Fluids.WATER.getFlowing(7, false).createLegacyBlock();
        static final BlockState BEDROCK = Blocks.BEDROCK.defaultBlockState();
        static final BlockState[] ROCK = new BlockState[Rock.values().length];

        static {
            for (Rock rock : Rock.values()) {
                BlockState[] var10000 = ROCK;
                int var10001 = rock.ordinal();

                var10000[var10001] = switch (rock.name()) {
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

    /** Lazy holder so dry-column unit tests outside Mixin runtime do not trigger mixin-injected fluid properties. */
    private static final class RiverPalette {
        static final BlockState RIVER_SOURCE = withRiverProps(Palette.WATER, true, false);
        static final BlockState FALLING_WATER = withRiverProps(Palette.FALLING_WATER, true, false);
        static final BlockState SPILLING_WATER = withRiverProps(Palette.SPILLING_WATER, true, true);
        static final BlockState[] SLOPED_RIVER = new BlockState[8];

        private static BlockState withRiverProps(BlockState base, boolean generated, boolean isStatic) {
            BlockState out = base;
            if (generated && out.hasProperty(RiverWater.GENERATED)) {
                out = out.setValue(RiverWater.GENERATED, true);
            }
            if (isStatic && out.hasProperty(CaveLiquids.STATIC)) {
                out = out.setValue(CaveLiquids.STATIC, true);
            }
            return out;
        }

        static {
            SLOPED_RIVER[0] = RIVER_SOURCE;
            for (int level = 1; level <= 7; level++) {
                BlockState flowing = Fluids.WATER.getFlowing(8 - level, false).createLegacyBlock();
                SLOPED_RIVER[level] = withRiverProps(flowing, true, true);
            }
        }
    }

    public record SurfaceLayer(BlockState surface, BlockState subsoil, int soilDepth) {
    }
}
