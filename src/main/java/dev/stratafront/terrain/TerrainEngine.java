package dev.stratafront.terrain;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReferenceArray;
import java.util.function.DoubleBinaryOperator;

import static dev.stratafront.terrain.BiomeKind.*;
import static dev.stratafront.terrain.TerrainNoise.*;
import static dev.stratafront.terrain.WorldOption.*;

public final class TerrainEngine {
    public static final int MIN_Y = -64;
    public static final int HEIGHT = 1792;
    public static final int SEA_LEVEL = 63;
    public static final int NO_WATER = Integer.MIN_VALUE;
    public static final WorldBounds DEFAULT_BOUNDS = new WorldBounds(MIN_Y, MIN_Y + HEIGHT, SEA_LEVEL);
    private static final int ISLAND_CACHE_SIZE = 32;
    private static final int COLUMN_CACHE_SIDE = 256;
    private static final int COLUMN_CACHE_MASK = COLUMN_CACHE_SIDE - 1;
    private static final int COLUMN_CACHE_SIZE = COLUMN_CACHE_SIDE * COLUMN_CACHE_SIDE;
    private static final int HABITAT_CACHE_SIZE = 4096;
    private static final int HABITAT_CACHE_MASK = HABITAT_CACHE_SIZE - 1;
    static final double ORIGIN_X = 6500;
    static final double ORIGIN_Z = 10_400;

    private static final Climate[] LAND = {
        new Climate(PLAINS,           0.12, -0.22, 5300, 0.19),
        new Climate(MEADOW,           0.04,  0.06, 4300, 0.12),
        new Climate(FLOWER_FOREST,    0.18,  0.39, 1700, -0.02),
        new Climate(FOREST,           0.16,  0.26, 2050, 0.06),
        new Climate(BIRCH_FOREST,     0.00,  0.43, 2500, 0.065),
        new Climate(DARK_FOREST,      0.02,  0.72, 1760, 0.01),
        new Climate(TAIGA,           -0.45,  0.24, 2750, 0.04),
        new Climate(OLD_GROWTH_PINE_TAIGA, -0.38, 0.52, 2090, 0.01),
        new Climate(SNOWY_TAIGA,     -0.76,  0.42, 2500, 0.02),
        new Climate(SAVANNA,          0.58, -0.28, 3300, 0.01),
        new Climate(DESERT,           0.75, -0.68, 3900, 0.04),
        new Climate(BADLANDS,         0.94, -0.50, 3200, 0.00),
        new Climate(WOODED_BADLANDS,  0.84, -0.30, 2300, -0.02),
        new Climate(JUNGLE,           0.66,  0.66, 3100, 0.01),
        new Climate(BAMBOO_JUNGLE,    0.87,  0.83, 2200, 0.00),
        new Climate(SWAMP,            0.24,  0.68, 2100, 0.13),
        new Climate(MANGROVE_SWAMP,   0.63,  0.75, 1820, 0.09),
        new Climate(CHERRY_GROVE,     0.08,  0.24, 2100, 0.09),
        new Climate(GROVE,           -0.46,  0.44, 2300, 0.06),
        new Climate(SNOWY_PLAINS,    -0.72, -0.21, 3900, 0.10),
        // StrataFront 0.11.0 signature realistic geo-biomes (note: DAPPLED_FOREST and Pale Garden excluded)
        new Climate(SHIELD,          -0.24,  0.34, 2400, 0.03),
        new Climate(DESERT_OASIS,     0.78, -0.62,  950, -0.18),
        new Climate(BRYCE_HOODOOS,    0.88, -0.44, 1850, 0.01),
        new Climate(YOSEMITE_VALLEY,  0.08,  0.22, 1900, 0.02),
        new Climate(TSINGY_SPIRES,    0.72,  0.58, 1550, -0.02)
    };
    private static final Climate[] PEAKS = {
        new Climate(JAGGED_PEAKS, -0.39, 0.30, 2000, 0.09),
        new Climate(STONY_PEAKS,   0.13, -0.33, 1800, 0.00),
        new Climate(FROZEN_PEAKS, -0.92, 0.19, 2150, 0.01)
    };
    private static final Climate[] COAST = {
        new Climate(BEACH, 0.35, -0.24, 2500, 0.20), new Climate(STONY_SHORE, -0.31, 0.22, 1600, 0.00)
    };
    private static final Climate[] WATER = {
        new Climate(OCEAN, 0.31, 0.20, 3500, 0.00), new Climate(DEEP_OCEAN, 0.25, -0.10, 4100, 0.00),
        new Climate(FROZEN_OCEAN, -0.88, 0.18, 2800, 0.00)
    };
    private static final Climate[] STREAM = {
        new Climate(RIVER, 0.30, 0.20, 2900, 0.10), new Climate(FROZEN_RIVER, -0.88, 0.20, 2100, 0.00)
    };

    public enum GeologicalProvince {
        ALPINE_GRANITE,
        DOLOMITE_LIMESTONE,
        RED_OROGEN,
        BASALT_SHIELD,
        SLATE_HIGHLANDS
    }

    private final long seed;
    private final WorldBounds bounds;
    private final TectonicCaveGenerator caves;
    private final CaveEntrances entrances;
    private final TerrainSettings settings;
    private final boolean scenicDetail;
    private final boolean waterWindTraces;
    private final boolean alderCarr, larchWoodland;
    private final double scale;
    private final RegionalClimate regionalClimate;
    private final double moistureStrength;
    private final DoubleBinaryOperator orographicMoisture;
    private final double duneHeight;
    private final double boundaryWarp;
    private final double temperatureScale, humidityScale, cooling, altitudeRain, continentality;
    private final double patchScale, patchWeight, habitatWeight, heatWeight, wetWeight, peakThreshold, rockExposure;
    private final double deepslateY, strataThickness, resistanceThickness;
    private final LakeBasins lakes;
    private final Microgeomorphology microgeomorphology;
    private final List<Candidate> land;
    private final List<Candidate> peaks;
    private final List<Candidate> coast;
    private final List<Candidate> water;
    private final List<Candidate> stream;
    private final ConcurrentHashMap<Long, Cell> cells = new ConcurrentHashMap<>();
    private final AtomicLong cellClock = new AtomicLong();
    private final AtomicReferenceArray<CachedColumn> columnCache = new AtomicReferenceArray<>(COLUMN_CACHE_SIZE);
    private final AtomicReferenceArray<CachedHabitat> habitatCache = new AtomicReferenceArray<>(HABITAT_CACHE_SIZE);
    private final ThreadLocal<Cell> lastCell = new ThreadLocal<>();
    private final ThreadLocal<ReliefGrid> reliefGrid;

    public TerrainEngine(long seed, TerrainSettings settings) {
        this(seed, settings, DEFAULT_BOUNDS);
    }

    public TerrainEngine(long seed, TerrainSettings settings, WorldBounds bounds) {
        this.bounds = bounds;
        this.settings = settings;
        scenicDetail = settings.scenicDetailEnabled();
        waterWindTraces = settings.waterWindTracesEnabled();
        alderCarr = settings.woodlandBiomeEnabled(ALDER_CARR);
        larchWoodland = settings.woodlandBiomeEnabled(LARCH_WOODLAND);
        caves = new TectonicCaveGenerator(seed, bounds, settings, this::surfaceHeight, this);
        entrances = new CaveEntrances(seed, this);
        this.seed = seed;
        scale = settings.effectiveScale();
        moistureStrength = clamp(settings.option(OROGRAPHIC_MOISTURE), 0.0, 1.0);
        regionalClimate = moistureStrength == 0 ? null
            : new RegionalClimate(seed, (x, z) -> cell(x, z).island.height(x, z));
        orographicMoisture = regionalClimate == null ? null : this::orographicMoistureRaw;
        reliefGrid = ThreadLocal.withInitial(() -> new ReliefGrid(scale, settings.mountains() > 0));
        int verticalBudget = Math.max(HEIGHT, bounds.height());
        duneHeight = Math.min(verticalBudget, settings.landscape().duneHeight());
        boundaryWarp = Math.min(4, settings.natural().boundaryWarp());
        temperatureScale = clamp(settings.option(TEMPERATURE_NOISE_SCALE), 0.02, 100);
        humidityScale = clamp(settings.option(HUMIDITY_NOISE_SCALE), 0.02, 100);
        cooling = clamp(settings.option(ALTITUDE_COOLING), 0, 6);
        altitudeRain = clamp(settings.option(ALTITUDE_RAIN), 0, 6);
        continentality = clamp(settings.option(CONTINENTALITY), 0, 6);
        patchScale = clamp(settings.option(BIOME_PATCH_SCALE), 0.005, 100);
        patchWeight = clamp(settings.option(BIOME_PATCH_WEIGHT), 0, 20);
        habitatWeight = clamp(settings.option(BIOME_HABITAT_WEIGHT), 0, 20);
        heatWeight = clamp(settings.option(BIOME_TEMPERATURE_WEIGHT), 0, 20);
        wetWeight = clamp(settings.option(BIOME_HUMIDITY_WEIGHT), 0, 20);
        peakThreshold = clamp(settings.option(BIOME_PEAK_THRESHOLD), 0, verticalBudget);
        rockExposure = clamp(settings.option(ROCK_EXPOSURE), 0, 5);
        deepslateY = clamp(settings.option(DEEPSLATE_Y), -2000, 2000);
        strataThickness = clamp(settings.option(STRATA_THICKNESS), 8, 200);
        resistanceThickness = settings.isV2OrLater() && waterWindTraces
            ? strataThickness : RockStrata.LEGACY_THICKNESS;
        lakes = new LakeBasins(seed, settings);
        microgeomorphology = new Microgeomorphology(this, seed, settings);
        land = candidates(LAND);
        peaks = candidates(PEAKS);
        coast = candidates(COAST);
        water = candidates(WATER);
        stream = candidates(STREAM);
    }

    public long seed() {
        return seed;
    }

    public CaveEntrances entrances() {
        return entrances;
    }

    public TectonicCaveGenerator caves() {
        return caves;
    }

    public Microgeomorphology microgeomorphology() {
        return microgeomorphology;
    }

    public int ridgeCountAt(int x, int z) {
        return cell(x / scale + ORIGIN_X, z / scale + ORIGIN_Z).island.ridgeCount();
    }

    public double coastalCliffDropAt(int x, int z) {
        double sx = x / scale + ORIGIN_X;
        double sz = z / scale + ORIGIN_Z;
        return cell(sx, sz).island.coastalCliffDrop(sx, sz);
    }

    public java.util.Optional<OceanAtolls.Hit> nearestAtoll(int x, int z, int radius) {
        return OceanAtolls.locate(this, seed, x, z, radius);
    }

    public java.util.Optional<OceanAtolls.Hit> nearestAtoll(int x, int z, int radius,
                                                            java.util.function.BooleanSupplier cancelled) {
        return OceanAtolls.locate(this, seed, x, z, radius, cancelled);
    }

    public double inlandAt(int x, int z) {
        double sx = x / scale + ORIGIN_X;
        double sz = z / scale + ORIGIN_Z;
        return cell(sx, sz).island.inlandAt(sx, sz);
    }

    /** Rounded old-river terrace gravel pocket strength [0..1] for V01/P1.2 (0 when Water & Wind Traces is off). */
    public double terraceGravelAt(int x, int z) {
        if (!waterWindTraces) return 0.0;
        double sx = x / scale + ORIGIN_X;
        double sz = z / scale + ORIGIN_Z;
        return cell(sx, sz).drainage(settings, lakes, orographicMoisture).terraceGravelAt(sx, sz);
    }

    /**
     * Height Above Nearest Drainage (Nobre et al., 2011; water-surface approximation) in blocks.
     * Returns {@code Double.NaN} when {@link WorldOption#WATER_WIND_TRACES} is disabled or the column
     * lies in an isolated closed basin without a connected drainage receiver.
     */
    public double handAt(int x, int z) {
        if (!waterWindTraces) return Double.NaN;
        double sx = x / scale + ORIGIN_X;
        double sz = z / scale + ORIGIN_Z;
        Cell cell = cell(sx, sz);
        Drainage drainage = cell.drainage(settings, lakes, orographicMoisture);
        return drainage.handAt(sx, sz, cell.island.height(sx, sz));
    }

    /**
     * Topographic Wetness Index (Beven &amp; Kirkby) clamped to {@code [0.0, 14.0]}.
     * Returns {@code Double.NaN} when {@link WorldOption#WATER_WIND_TRACES} is disabled or on sea/lake surfaces.
     */
    public double twiAt(int x, int z) {
        if (!waterWindTraces) return Double.NaN;
        double sx = x / scale + ORIGIN_X;
        double sz = z / scale + ORIGIN_Z;
        Cell cell = cell(sx, sz);
        double raw = cell.island.height(sx, sz);
        if (raw <= SEA_LEVEL) return Double.NaN;
        Drainage drainage = cell.drainage(settings, lakes, orographicMoisture);
        if (isLakeSurface(sx, sz, raw, cell.island, drainage)) return Double.NaN;
        return drainage.twiGridAt(sx, sz);
    }

    /**
     * Accumulated orographic runoff modulation factor in {@code [0.8, 1.2]} relative to base drainage flow.
     * Returns {@code 1.0} when {@link WorldOption#WATER_WIND_TRACES} is disabled or
     * {@link WorldOption#OROGRAPHIC_MOISTURE} is {@code 0}.
     */
    public double orographicRunoffFactorAt(int x, int z) {
        if (!waterWindTraces) return 1.0;
        double sx = x / scale + ORIGIN_X;
        double sz = z / scale + ORIGIN_Z;
        return cell(sx, sz).drainage(settings, lakes, orographicMoisture).orographicRunoffFactorAt(sx, sz);
    }

    /**
     * Upstream rock composition carried down the nearest routed drainage reach at world column {@code (x, z)}.
     * Returns {@link OreProspecting.RockMix#NONE} when {@link WorldOption#WATER_WIND_TRACES} is disabled
     * or outside any routed river corridor.
     */
    public OreProspecting.RockMix upstreamRockMixAt(int x, int z) {
        if (!waterWindTraces) return OreProspecting.RockMix.NONE;
        double sx = x / scale + ORIGIN_X;
        double sz = z / scale + ORIGIN_Z;
        return cell(sx, sz).drainage(settings, lakes, orographicMoisture).upstreamRockMixAt(sx, sz);
    }

    /**
     * Bounded {@code [0.0, 1.0]} soil/wetland tendency cue combining low HAND ({@code <= 10} blocks),
     * high convergent TWI ({@code >= 7.5}), and the accumulated orographic runoff factor.
     * Returns {@code 0.0} when {@link WorldOption#WATER_WIND_TRACES} is disabled, on sea/lakes,
     * or on dry high ridges; stays modest on ordinary non-convergent flat plains.
     */
    public double wetlandSoilCueAt(int x, int z) {
        if (!waterWindTraces) return 0.0;
        double sx = x / scale + ORIGIN_X;
        double sz = z / scale + ORIGIN_Z;
        Cell cell = cell(sx, sz);
        double raw = cell.island.height(sx, sz);
        if (raw <= SEA_LEVEL) return 0.0;
        Drainage drainage = cell.drainage(settings, lakes, orographicMoisture);
        if (isLakeSurface(sx, sz, raw, cell.island, drainage)) return 0.0;
        double hand = drainage.handAt(sx, sz, raw);
        double twi = drainage.twiGridAt(sx, sz);
        if (!Double.isFinite(hand) || !Double.isFinite(twi)) return 0.0;
        double handCue = 1.0 - smoother(1.5, 10.0, hand);
        if (handCue <= 0.0) return 0.0;
        double twiCue = smoother(7.5, 13.2, twi);
        if (twiCue <= 0.0) return 0.0;
        double runoff = drainage.orographicRunoffFactorAt(sx, sz);
        double runoffMod = lerp(0.75, 1.15, clamp((runoff - 0.8) / 0.4, 0.0, 1.0));
        return clamp(handCue * Math.pow(twiCue, 1.25) * runoffMod, 0.0, 1.0);
    }

    private boolean isLakeSurface(double sx, double sz, double raw, Island island, Drainage drainage) {
        LakeBasins.Sample basin = lakes.sample(sx, sz, raw, island, drainage.lakes(), this::neighborLakes);
        if (basin.interior()) return true;
        RiverOxbow oxbow = drainage.oxbowAt(sx, sz);
        if (oxbow != null) {
            double d = oxbow.distance(sx, sz);
            if (d < 1.4 && oxbow.bed(d, raw) < oxbow.water()) return true;
        }
        Island.VolcanoSample vs = island.sampleVolcano(sx, sz);
        return vs.influence() > 0.30 && vs.inCaldera() && !vs.active() && raw < vs.fluidY();
    }

    /**
     * Safe moisture callback for {@link Drainage}: reads only uncut {@link Island#height(double, double)}
     * via {@link RegionalClimate} without acquiring any {@link Cell} lock or disturbing {@link #lastCell}.
     */
    private double orographicMoistureRaw(double islandX, double islandZ) {
        if (regionalClimate == null) return 0.0;
        Cell prev = lastCell.get();
        try {
            return regionalClimate.moisture(islandX, islandZ);
        } finally {
            lastCell.set(prev);
        }
    }

    public double mountainUpliftAt(int x, int z) {
        double sx = x / scale + ORIGIN_X;
        double sz = z / scale + ORIGIN_Z;
        return cell(sx, sz).island.mountainUplift(sx, sz);
    }

    public double mountainIncisionAt(int x, int z) {
        double sx = x / scale + ORIGIN_X;
        double sz = z / scale + ORIGIN_Z;
        return cell(sx, sz).island.mountainIncision(sx, sz);
    }

    public double volcanoInfluenceAt(int x, int z) {
        double sx = x / scale + ORIGIN_X;
        double sz = z / scale + ORIGIN_Z;
        return cell(sx, sz).island.sampleVolcano(sx, sz).influence();
    }

    public double volcanoLavaChannelAt(int x, int z) {
        double sx = x / scale + ORIGIN_X;
        double sz = z / scale + ORIGIN_Z;
        return cell(sx, sz).island.sampleVolcano(sx, sz).lavaChannel();
    }

    public boolean isVolcanoActiveAt(int x, int z) {
        double sx = x / scale + ORIGIN_X;
        double sz = z / scale + ORIGIN_Z;
        Island.VolcanoSample vs = cell(sx, sz).island.sampleVolcano(sx, sz);
        return vs.influence() > 0.12 && vs.active();
    }

    public int volcanoActiveLavaY(int x, int z) {
        double sx = x / scale + ORIGIN_X;
        double sz = z / scale + ORIGIN_Z;
        Island.VolcanoSample vs = cell(sx, sz).island.sampleVolcano(sx, sz);
        return (vs.inCaldera() && vs.active()) ? vs.fluidY() : NO_WATER;
    }

    /** Macro-scale regional geological province (~4800-block domain-warped tectonic belts). */
    public GeologicalProvince geologicalProvinceAt(int x, int z) {
        double sx = x / scale + ORIGIN_X;
        double sz = z / scale + ORIGIN_Z;
        double wx = sx + 520.0 * simplex(seed + 1511L, sx, sz, 4200.0);
        double wz = sz + 520.0 * simplex(seed + 1513L, sx + 731.0, sz - 419.0, 4200.0);
        double a = simplex(seed + 1517L, wx, wz, 5400.0);
        double b = simplex(seed + 1519L, wx + 1300.0, wz - 900.0, 4900.0);
        if (a > 0.34) return GeologicalProvince.DOLOMITE_LIMESTONE;
        if (a < -0.36 && b > -0.10) return GeologicalProvince.RED_OROGEN;
        if (b < -0.34) return GeologicalProvince.BASALT_SHIELD;
        if (b > 0.34) return GeologicalProvince.SLATE_HIGHLANDS;
        return GeologicalProvince.ALPINE_GRANITE;
    }

    /** Finds nearest stratovolcano caldera center (in world block coords [x, y, z, active01]), or null if none in range. */
    public int[] nearestVolcano(int originBlockX, int originBlockZ, int maxCellRadius) {
        return nearestVolcano(originBlockX, originBlockZ, maxCellRadius, () -> false);
    }

    /** Finds nearest stratovolcano caldera center (in world block coords [x, y, z, active01]), or null if none in range or cancelled. */
    public int[] nearestVolcano(int originBlockX, int originBlockZ, int maxCellRadius,
                                java.util.function.BooleanSupplier cancelled) {
        java.util.Objects.requireNonNull(cancelled, "cancelled");
        if (maxCellRadius < 0 || settings.mountains() <= 0.05 || settings.option(VOLCANO_FREQUENCY) <= 0.001) {
            return null;
        }
        double sx = originBlockX / scale + ORIGIN_X;
        double sz = originBlockZ / scale + ORIGIN_Z;
        long baseCx = (long) Math.floor(sx / Island.SIZE);
        long baseCz = (long) Math.floor(sz / Island.SIZE);
        double bestDist2 = Double.POSITIVE_INFINITY;
        int[] best = null;
        for (int r = 0; r <= maxCellRadius; r++) {
            for (int dz = -r; dz <= r; dz++) {
                int stride = Math.abs(dz) == r ? 1 : 2 * r;
                for (int dx = -r; dx <= r; dx += stride) {
                    if (cancelled.getAsBoolean()) return null;
                    long cx = baseCx + dx;
                    long cz = baseCz + dz;
                    if (cellOutsideHorizontalLimit(cx, cz)) continue;
                    Island isl = cell(((double) cx + 0.5) * Island.SIZE,
                        ((double) cz + 0.5) * Island.SIZE).island;
                    Island.VolcanoSpec v = isl.volcano();
                    if (v == null) continue;
                    long wxLong = Math.round((v.worldX() - ORIGIN_X) * scale);
                    long wzLong = Math.round((v.worldZ() - ORIGIN_Z) * scale);
                    if (wxLong <= -8_000_000L || wxLong >= 8_000_000L || wzLong <= -8_000_000L || wzLong >= 8_000_000L) {
                        continue;
                    }
                    int wx = (int) wxLong;
                    int wz = (int) wzLong;
                    double ddx = (double) wx - originBlockX;
                    double ddz = (double) wz - originBlockZ;
                    double d2 = ddx * ddx + ddz * ddz;
                    if (d2 < bestDist2) {
                        bestDist2 = d2;
                        int wy = sample(wx, wz).height();
                        best = new int[]{wx, wy, wz, v.active() ? 1 : 0};
                    }
                }
            }
            if (best != null && bestDist2 < (double) ((r + 1) * Island.SIZE * scale) * ((r + 1) * Island.SIZE * scale) * 0.25) {
                break;
            }
        }
        return best;
    }

    /** Finds nearest tectonic mountain rift center (world block coords [x, y, z]), or null if none in range. */
    public int[] nearestRift(int originBlockX, int originBlockZ, int maxCellRadius) {
        return nearestRift(originBlockX, originBlockZ, maxCellRadius, () -> false);
    }

    /** Finds nearest tectonic mountain rift center (world block coords [x, y, z]), or null if none in range or cancelled. */
    public int[] nearestRift(int originBlockX, int originBlockZ, int maxCellRadius,
                             java.util.function.BooleanSupplier cancelled) {
        java.util.Objects.requireNonNull(cancelled, "cancelled");
        if (maxCellRadius < 0 || settings.mountains() <= 0.01) {
            return null;
        }
        double sx = originBlockX / scale + ORIGIN_X;
        double sz = originBlockZ / scale + ORIGIN_Z;
        long baseCx = (long) Math.floor(sx / Island.SIZE);
        long baseCz = (long) Math.floor(sz / Island.SIZE);
        double bestDist2 = Double.POSITIVE_INFINITY;
        int[] best = null;
        for (int r = 0; r <= maxCellRadius; r++) {
            for (int dz = -r; dz <= r; dz++) {
                int stride = Math.abs(dz) == r ? 1 : 2 * r;
                for (int dx = -r; dx <= r; dx += stride) {
                    if (cancelled.getAsBoolean()) return null;
                    long cx = baseCx + dx;
                    long cz = baseCz + dz;
                    if (cellOutsideHorizontalLimit(cx, cz)) continue;
                    Island isl = cell(((double) cx + 0.5) * Island.SIZE,
                        ((double) cz + 0.5) * Island.SIZE).island;
                    double[] pts = isl.riftWorldCenters();
                    for (int i = 0; i < pts.length; i += 2) {
                        long wxLong = Math.round((pts[i] - ORIGIN_X) * scale);
                        long wzLong = Math.round((pts[i + 1] - ORIGIN_Z) * scale);
                        if (wxLong <= -8_000_000L || wxLong >= 8_000_000L || wzLong <= -8_000_000L || wzLong >= 8_000_000L) {
                            continue;
                        }
                        int wx = (int) wxLong;
                        int wz = (int) wzLong;
                        double ddx = (double) wx - originBlockX;
                        double ddz = (double) wz - originBlockZ;
                        double d2 = ddx * ddx + ddz * ddz;
                        if (d2 < bestDist2) {
                            bestDist2 = d2;
                            best = new int[]{wx, sample(wx, wz).height(), wz};
                        }
                    }
                }
            }
            if (best != null) break;
        }
        return best;
    }

    private boolean cellOutsideHorizontalLimit(long cx, long cz) {
        double minX = (((double) cx - 0.25) * Island.SIZE - ORIGIN_X) * scale;
        double maxX = (((double) cx + 1.25) * Island.SIZE - ORIGIN_X) * scale;
        if (maxX <= -8_000_000.0 || minX >= 8_000_000.0) return true;
        double minZ = (((double) cz - 0.25) * Island.SIZE - ORIGIN_Z) * scale;
        double maxZ = (((double) cz + 1.25) * Island.SIZE - ORIGIN_Z) * scale;
        return maxZ <= -8_000_000.0 || minZ >= 8_000_000.0;
    }

    int surfaceHeight(int x, int z) {
        Cell saved = lastCell.get();
        try {
            return sample(x, z).height();
        } finally {
            lastCell.set(saved);
        }
    }

    /** Shared lock-free cache for ForestDecorator's 16x16 wooded-habitat grid probes. */
    public int cachedHabitat(int gx, int gz) {
        int slot = ((gx * 73856093) ^ (gz * 19349663)) & HABITAT_CACHE_MASK;
        CachedHabitat entry = habitatCache.get(slot);
        if (entry != null && entry.gx == gx && entry.gz == gz) {
            return entry.wooded ? 1 : 0;
        }
        return -1;
    }

    public void cacheHabitat(int gx, int gz, boolean wooded) {
        int slot = ((gx * 73856093) ^ (gz * 19349663)) & HABITAT_CACHE_MASK;
        habitatCache.set(slot, new CachedHabitat(gx, gz, wooded));
    }

    public WorldBounds bounds() {
        return bounds;
    }

    public TerrainSettings settings() {
        return settings;
    }

    /**
     * Evaluates the limestone karst elevation lift (in blocks) for a {@link BiomeKind#TSINGY_SPIRES} column.
     * Shared across terrain carving, limestone stratification, and forest/shrub placement so spires stay bare
     * sculptural rock while the winding canyon corridors remain open, navigable tropical forest floors.
     */
    public double tsingyLiftAt(int x, int z, Column column) {
        if (column.biome() != TSINGY_SPIRES) return 0.0;
        return tsingySpireLift(seed, x, z, column.slope(), column.ecotone(), column.riverInfluence(), column.lakeInfluence());
    }

    public static double tsingySpireLift(long seed, int x, int z, double slope, double ecotone,
                                         double channelInfluence, double lakeInfluence) {
        double waterMask = (1.0 - smoother(0.08, 0.30, channelInfluence)) * (1.0 - smoother(0.06, 0.28, lakeInfluence));
        double slopeMask = 1.0 - smoother(0.22, 0.54, slope);
        double borderMask = 1.0 - smoother(0.16, 0.86, ecotone);
        double env = waterMask * slopeMask * borderMask;
        if (env <= 0.001) return 0.0;

        // 1. Macro zoning: domain-warped navigable tropical canyon network (~12-20 blocks wide)
        //    plus broad karst massif islands (~110-block scale), leaving ~58-64% walkable forest floor.
        double wx = x + 22.0 * simplex(seed + 620, x, z, 96.0);
        double wz = z + 22.0 * simplex(seed + 621, x + 317.0, z - 193.0, 96.0);
        double canyonField = Math.abs(simplex(seed + 622, wx, wz, 135.0));
        double canyonMask = smoother(0.17, 0.35, canyonField);
        double massifField = 0.5 + 0.5 * simplex(seed + 623, wx, wz, 110.0);
        double massifMask = smoother(0.36, 0.66, massifField);
        double zone = massifMask * canyonMask;
        if (zone <= 0.001) return 0.0;

        // 2. Jointed limestone towers & fluted karst fins (5-9 blocks wide at base, separated by walkable clefts)
        double u = x * 0.82 - z * 0.57;
        double v = x * 0.57 + z * 0.82;
        double jointA = Math.abs(simplex(seed + 624, u, v * 0.58, 40.0));
        double jointB = Math.abs(simplex(seed + 625, u * 0.62, v, 36.0));
        double towerBody = smoother(0.08, 0.62, jointA) * smoother(0.08, 0.60, jointB);

        // 3. Vertical rainwater fluting (rillenkarren) and organic massif height modulation (14..27 blocks)
        double flute = 0.5 + 0.5 * simplex(seed + 626, u * 1.05, v * 0.90, 22.0);
        double pinnacle = towerBody * (0.60 + 0.40 * smoother(0.18, 0.86, flute));
        double heightVar = 0.68 + 0.48 * (0.5 + 0.5 * simplex(seed + 627, x, z, 54.0));
        double apron = smoother(0.04, 0.34, zone) * smoother(0.04, 0.24, Math.min(jointA, jointB)) * 1.6;

        double rawLift = (apron + pinnacle * zone * heightVar * 25.0) * env;
        // Subtle horizontal karst bedding ledges on mid-height flanks for authentic limestone profile
        double ledge = 0.48 * Math.sin(rawLift * 0.82) * smoother(2.5, 6.5, rawLift) * (1.0 - smoother(16.0, 24.0, rawLift));
        return Math.max(0.0, rawLift - ledge);
    }

    public Column sample(int x, int z) {
        int slot = (x & COLUMN_CACHE_MASK) | ((z & COLUMN_CACHE_MASK) << 8);
        CachedColumn cached = columnCache.get(slot);
        if (cached != null && cached.x() == x && cached.z() == z) {
            return cached.column();
        }
        Column computed = computeColumn(x, z);
        columnCache.set(slot, new CachedColumn(x, z, computed));
        return computed;
    }

    /** Display and registry surface; the cached column is always the unchanged physical parent. */
    public BiomeKind surfaceBiome(int x, int z) {
        return surfaceBiome(x, z, sample(x, z));
    }

    public BiomeKind surfaceBiome(int x, int z, Column column) {
        BiomeKind woodland = woodlandAt(x, z, column);
        return woodland == null ? column.biome() : woodland;
    }

    /** Only the optional woodland overlay, or null outside either core. */
    public BiomeKind woodlandAt(int x, int z) {
        return alderCarr || larchWoodland ? woodlandAt(x, z, sample(x, z)) : null;
    }

    public BiomeKind woodlandAt(int x, int z, Column column) {
        return WoodlandBiomes.core(woodlandWeights(x, z, column));
    }

    /** Continuous, opt-in field for the understory, also available outside the discrete cores. */
    public WoodlandBiomes.Weights woodlandWeights(int x, int z, Column column) {
        return WoodlandBiomes.surfaceWeights(seed, x, z, column, alderCarr, larchWoodland);
    }

    /** For sand spilling onto neighbouring land biomes, keep only a narrow fringe. */
    public boolean nearSurf(int x, int z) {
        return inlandAt(x, z) <= 0.06 && nearOpenSea(x, z, 12, 8);
    }

    // Probe at the requested radius, then confirm that water continues seaward.
    private boolean nearOpenSea(int x, int z, int reach, int diagonal) {
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                if (dx == 0 && dz == 0) continue;
                int step = dx != 0 && dz != 0 ? diagonal : reach;
                int px = x + dx * step, pz = z + dz * step;
                if (submergedShelf(px, pz) && submergedShelf(px + dx * 16, pz + dz * 16)) {
                    return true;
                }
            }
        }
        return false;
    }

    private boolean submergedShelf(int x, int z) {
        double sx = x / scale + ORIGIN_X;
        double sz = z / scale + ORIGIN_Z;
        Island island = cell(sx, sz).island;
        if (island.inlandAt(sx, sz) >= 0) return false;
        ReliefGrid grid = reliefGrid.get();
        grid.sample(island, sx, sz, scale);
        double bed = grid.height();
        if (bed >= SEA_LEVEL) return false;
        // Deep ocean is always flooded. On the shallow shelf, karst and hoodoos
        // can raise the bed above sea level. Resolve the final water column without
        // assigning shore biomes recursively or caching an unfinished biome.
        return bed < SEA_LEVEL - 9 || computeColumn(x, z, false).seaWater();
    }

    Column computeColumn(int x, int z) {
        return computeColumn(x, z, true);
    }

    private Column computeColumn(int x, int z, boolean classifyShore) {
        double sampleX = x / scale + ORIGIN_X;
        double sampleZ = z / scale + ORIGIN_Z;
        Cell cell = cell(sampleX, sampleZ);
        Island island = cell.island;
        ReliefGrid relief = reliefGrid.get();
        relief.sample(island, sampleX, sampleZ, scale);
        double raw = relief.height();
        double slope = relief.slope();
        Island.CoastalSample coastal = island.sampleCoastal(sampleX, sampleZ);
        double coastalDrop = coastal.drop();
        double inland = coastal.inland();

        double climateX = sampleX + boundaryWarp * (230 * simplex(seed + 513, sampleX, sampleZ, 2600)
            + 62 * simplex(seed + 514, sampleX, sampleZ, 1090));
        double climateZ = sampleZ + boundaryWarp * (196 * simplex(seed + 515, sampleX, sampleZ, 2260)
            + 56 * simplex(seed + 516, sampleX, sampleZ, 970));
        double temperature = clamp(settings.temperature() + 0.90 * noise(seed + 500, climateX, climateZ, 7800 * temperatureScale)
            + 0.19 * noise(seed + 501, climateX, climateZ, 2960 * temperatureScale) - 0.66 * cooling * smoother(95, 1550, raw), -1.5, 1.5);
        double humidity = clamp(settings.humidity() + 0.91 * noise(seed + 505, climateX, climateZ, 5600 * humidityScale)
            + 0.21 * noise(seed + 506, climateX, climateZ, 1920 * humidityScale) + 0.14 * continentality * (1 - smoother(63, 154, raw))
            - 0.095 * altitudeRain * smoother(310, 950, raw), -1.5, 1.5);

        // Affect biome selection and the same column humidity used by the forest decorator.
        // Taper at sea level so marine shelves retain their existing surface classification.
        if (regionalClimate != null && raw > SEA_LEVEL) {
            double moisture = regionalClimate.moisture(sampleX, sampleZ);
            humidity = clamp(humidity + moisture * moistureStrength * smoother(SEA_LEVEL, SEA_LEVEL + 25, raw), -1.5, 1.5);
        }

        BiomeKind biome;
        int waterLevel = NO_WATER;
        double surface = raw;
        double channelInfluence = 0;
        double lakeInfluence = 0;
        double lakeShoreline = 0;
        double lakeFlora = 0;
        boolean lake = false;
        boolean river = false;
        int waterfallDrop = 0;
        double waterfallX = 0;
        double waterfallZ = 0;
        double hydraulicHead = NO_WATER;
        Selection selected = Selection.NONE;
        UndergroundRiver underground = UndergroundRiver.NONE;
        if (raw < SEA_LEVEL - 9) {
            waterLevel = SEA_LEVEL;
            biome = choose(water, OCEAN, climateX, climateZ, temperature, humidity, raw, slope).biome();
        } else {
            Drainage drainage = cell.drainage(settings, lakes, orographicMoisture);
            LakeBasins.Sample basin = lakes.sample(sampleX, sampleZ, raw, island, drainage.lakes(), this::neighborLakes);
            Drainage.Channel channel = drainage.channel(sampleX, sampleZ, raw);
            channelInfluence = channel.influence();
            lakeInfluence = basin.influence();
            lakeShoreline = basin.shoreline();
            lakeFlora = basin.flora();
            double resolved = channel.water();
            int head = (int) Math.floor(resolved + 1e-8);
            int vault = head + (int) Math.floor(channel.caveCeiling());
            double regionalHumidity = humidity;
            humidity = terrainHumidity(humidity, slope, channelInfluence, lakeShoreline);
            // Water changes the local undergrowth, but a single bank cannot redraw a climate region.
            double mountainUplift = island.mountainUplift(sampleX, sampleZ);
            selected = choose(land, PLAINS, climateX, climateZ, temperature, lerp(regionalHumidity, humidity, 0.40), raw, slope, mountainUplift);
            biome = selected.biome();
            // Signature geo-biome micro-relief sculpting (always smoothly tapered by ecotone, water & slope — NEVER hard biome-edge walls!)
            if (biome == DESERT_OASIS && channelInfluence < 0.25 && lakeInfluence < 0.25 && raw > SEA_LEVEL + 4) {
                double oasisEnv = (1.0 - smoother(0.15, 0.88, selected.ecotone()))
                    * (1.0 - smoother(0.08, 0.25, channelInfluence))
                    * (1.0 - smoother(0.06, 0.25, lakeInfluence))
                    * (1.0 - smoother(0.22, 0.48, slope));
                double oasisPocket = 0.5 + 0.5 * simplex(seed + 601, x, z, 52.0);
                double dip = smoother(0.56, 0.86, oasisPocket) * 7.5 * oasisEnv;
                surface -= dip;
                if (dip > 3.2 && slope < 0.32) {
                    int oasisWater = (int) Math.floor(raw - 3.0);
                    if (surface < oasisWater) {
                        waterLevel = oasisWater;
                        lake = true;
                        lakeFlora = Math.max(lakeFlora, 0.72);
                    }
                }
            } else if (biome == BRYCE_HOODOOS && channelInfluence < 0.28 && lakeInfluence < 0.28) {
                double bryceEnv = (1.0 - smoother(0.15, 0.88, selected.ecotone()))
                    * (1.0 - smoother(0.08, 0.28, channelInfluence))
                    * (1.0 - smoother(0.06, 0.28, lakeInfluence))
                    * (1.0 - smoother(0.26, 0.62, slope));
                if (bryceEnv > 0.001) {
                    double cellRidge = Math.abs(simplex(seed + 611, x, z, 28.0)) * 0.65
                        + Math.abs(simplex(seed + 612, x, z, 13.5)) * 0.35;
                    double spire = Math.pow(smoother(0.32, 0.78, cellRidge), 1.65);
                    double terraced = spire - 0.035 * Math.sin(spire * 6.0 * Math.PI * 2.0) * smoother(0.08, 0.28, spire);
                    surface += Math.max(0.0, terraced) * 20.0 * bryceEnv;
                }
            } else if (biome == TSINGY_SPIRES && channelInfluence < 0.30 && lakeInfluence < 0.28) {
                surface += tsingySpireLift(seed, x, z, slope, selected.ecotone(), channelInfluence, lakeInfluence);
            }
            if (duneHeight > 0 && selected.dryLandscape() > 0) {
                double oasisDamp = biome == DESERT_OASIS ? smoother(0.20, 0.90, selected.ecotone()) : 1.0;
                double duneCover = selected.dryLandscape() * lerp(1, 0.42, selected.redSediments()) * oasisDamp;
                surface += dunes(sampleX, sampleZ) * duneCover * (1 - smooth(0.15, 0.55, slope))
                    * smooth(SEA_LEVEL + 2, SEA_LEVEL + 30, raw) * (1 - Math.max(channelInfluence, lakeInfluence));
            }
            double landApron = smoother(SEA_LEVEL - 9, SEA_LEVEL + 2, raw);
            double lakeCut = lakeInfluence == 0 ? 0 : raw - basin.bed();
            double riverCut = channel.carve() * (1 - basin.interiorBlend());
            surface -= landApron * Math.max(riverCut, lakeCut);
            if (channel.caveCeiling() >= 1.5 && channel.caveDepth() > 0) {
                double lipJitter = simplex(seed + 733, x, z, 9.5) * 1.65
                    + simplex(seed + 739, x, z, 3.8) * 0.65;
                double roofThreshold = basin.interior() ? 5.5 : 3.5;
                double effectiveCover = (surface - vault) + lipJitter;
                if (effectiveCover >= roofThreshold) {
                    // Gently arch the ceiling slightly higher near portal mouths for an organic stone vault.
                    int archLift = (int) Math.round(smoother(roofThreshold + 4.5, roofThreshold, effectiveCover) * 1.8);
                    int maxSafeVault = (int) Math.floor(surface - (basin.interior() ? 4.0 : 2.5));
                    int carvedVault = Math.min(maxSafeVault, vault + archLift);
                    if (carvedVault >= head + 2) {
                        int bed = Math.min(head - 1, (int) Math.floor(resolved - channel.caveDepth()));
                        underground = new UndergroundRiver(bed, head, carvedVault, channel.waterfallDrop());
                        channelInfluence = 0;
                    }
                } else if (!basin.interior()) {
                    // Smoothly taper the portal brow down into the open river channel over ~7 blocks instead of a knife-edge cut.
                    double openBlend = smoother(roofThreshold, roofThreshold - 7.0, effectiveCover);
                    double invert = resolved - Math.max(1, channel.caveDepth());
                    surface = lerp(surface, Math.min(surface, invert), landApron * openBlend);
                }
            }
            if (basin.interior() && surface < basin.waterLevel() && raw > SEA_LEVEL) {
                lake = true;
                waterLevel = basin.waterLevel();
                biome = choose(stream, biome, climateX, climateZ, temperature, humidity, raw, slope).biome();
            } else if (channelInfluence > 0 && channel.wet() && surface < head && raw > SEA_LEVEL) {
                waterLevel = head;
                hydraulicHead = resolved;
                river = true;
                if (head > SEA_LEVEL) {
                    waterfallDrop = Math.min(channel.waterfallDrop(), waterLevel - (int) Math.floor(surface));
                }
                waterfallX = channel.waterfallX();
                waterfallZ = channel.waterfallZ();
                biome = waterfallDrop > 0 ? RIVER
                    : choose(stream, biome, climateX, climateZ, temperature, humidity, raw, slope).biome();
            }
            RiverOxbow oxbow = drainage.oxbowAt(sampleX, sampleZ);
            if (oxbow != null && waterLevel == NO_WATER && !underground.present() && !basin.interior()) {
                double distance = oxbow.distance(sampleX, sampleZ);
                if (distance < 3.75) {
                    surface = oxbow.bed(distance, surface);
                    double shore = 1 - smoother(0.15, 1.7, Math.abs(distance - 1));
                    lakeShoreline = Math.max(lakeShoreline, shore);
                    lakeInfluence = Math.max(lakeInfluence, 1 - smoother(0.9, 2.9, distance));
                    if (distance < 1.4 && surface < oxbow.water()) {
                        lake = true;
                        waterLevel = oxbow.water();
                        lakeFlora = Math.max(lakeFlora, shore * 0.83);
                        biome = choose(stream, biome, climateX, climateZ, temperature, humidity, raw, slope).biome();
                    }
                }
            }
            Island.VolcanoSample vs = Island.VolcanoSample.NONE;
            if (surface < SEA_LEVEL && waterLevel == NO_WATER) {
                waterLevel = SEA_LEVEL;
                biome = choose(water, OCEAN, climateX, climateZ, temperature, humidity, raw, slope).biome();
            } else {
                // Stratovolcanoes claim the dedicated VOLCANIC_CALDERA custom biome (with lava or turquoise crater lakes)
                vs = island.sampleVolcano(sampleX, sampleZ);
                if (vs.influence() > 0.30) {
                    // Biome weights change labels and surfaces, not the crater or its fluid.
                    if (settings.rule(VOLCANIC_CALDERA).weight() > 0) biome = VOLCANIC_CALDERA;
                    if (vs.inCaldera() && !vs.active() && surface < vs.fluidY()) {
                        waterLevel = vs.fluidY();
                        lake = true;
                        river = false;
                    }
                }
            }
            if (classifyShore && waterLevel == NO_WATER && biome != VOLCANIC_CALDERA) {
                double boundary = simplex(seed + 519, climateX, climateZ, 380) * boundaryWarp;
                double shoreLimit = SEA_LEVEL + 2.6 + 1.4 * boundary;
                double shoreInlandMax = 0.022 + 0.008 * boundary;
                double summitLimit = peakThreshold + 126 * temperature + 61 * boundary;
                double cliffWarp = simplex(seed + 537, climateX, climateZ, 96);
                double dropLimit = 29.0 + 6.5 * boundary + 3.8 * cliffWarp;
                double inlandMax = 0.048 + 0.013 * boundary + 0.007 * cliffWarp;
                if (coastalDrop >= dropLimit && inland >= -0.004 && inland <= inlandMax
                    && mountainUplift < 68.0
                    && (surface >= SEA_LEVEL + 16 || (inland >= 0.0 && slope >= 0.28)
                        || (inland >= 0.003 && surface >= SEA_LEVEL + 2 && slope >= 0.22))
                    && nearOpenSea(x, z, 56, 39)) {
                    // Dramatic >=30 block coastal plateau drop -> dedicated SEA_CLIFFS or WHITE_CLIFFS biome
                    // with noise-feathered boundaries; towering coastal mountain massifs keep their mountain biomes.
                    double chalkPatch = simplex(seed + 533, climateX, climateZ, 2100) + 0.16 * cliffWarp;
                    boolean chalkClimate = temperature > -0.35 && temperature < 0.50 && humidity > -0.10
                        && chalkPatch > 0.08 && mountainUplift < 26.0 && surface < SEA_LEVEL + 165;
                    if (chalkClimate && settings.rule(WHITE_CLIFFS).weight() > 0) {
                        biome = WHITE_CLIFFS;
                    } else if (settings.rule(SEA_CLIFFS).weight() > 0) {
                        biome = SEA_CLIFFS;
                    }
                    // If neither fits, retain the underlying land biome.
                } else if (surface < shoreLimit && inland <= shoreInlandMax && nearOpenSea(x, z, 24, 17)) {
                    biome = choose(coast, biome, climateX, climateZ, temperature, humidity, raw, slope).biome();
                } else if (surface > summitLimit - 160 * smoother(0.51, 1.12, slope)) {
                    biome = choose(peaks, biome, climateX, climateZ, temperature, humidity, surface, slope).biome();
                }
            }
            // Keep the original water and biome decisions. Never sculpt a vault or a
            // crater, even if its biome has weight zero. Fade out before banks and sea.
            if (scenicDetail && waterLevel == NO_WATER && !underground.present()
                    && mountainUplift > 56 && surface > SEA_LEVEL + 70 && inland > 0.04) {
                double wet = Math.max(lakeInfluence, lakeShoreline);
                double dry = smoother(0.62, 0.0, wet) * smoother(0.12, 0.0, vs.influence())
                    * smoother(0.04, 0.084, inland) * smoother(SEA_LEVEL + 70, SEA_LEVEL + 196, surface);
                if (dry > 0.0) dry *= drainage.scenicClearance(sampleX, sampleZ);
                if (dry > 0.0) surface += dry * island.scenicShoulder(sampleX, sampleZ, mountainUplift);
            }
        }

        int height = (int) Math.floor(clamp(surface, bounds.minY() + 4, bounds.maxY() - 32));
        double strataOffset = RockStrata.strataOffset(seed, x, z);
        double mineral = RockStrata.mineral(seed, x, z);
        double fold = RockStrata.fold(seed, x, z);
        double hardness = RockStrata.bedrockResistance(seed, surface, strataOffset, mineral, fold, resistanceThickness);
        double exposure = slope + 0.29 * (hardness - 0.57) + 0.23 * fold;
        double weatheredSlope = rockExposure * smoother(0.35, 0.95, exposure) * smoother(SEA_LEVEL + 9, SEA_LEVEL + 39, surface);
        double deposition = Math.max(channelInfluence * 0.93, lakeShoreline)
            * (1 - smoother(0.12, 0.61, slope)) * (0.77 + 0.23 * (1 - hardness));
        return new Column(height, waterLevel, biome, temperature, humidity, slope, channelInfluence,
            lakeInfluence, lakeShoreline, lake, strataOffset, mineral, fold, waterfallDrop, waterfallX, waterfallZ,
            selected.ecotone(), selected.dryLandscape(), selected.redSediments(), weatheredSlope, deposition, lakeFlora,
            underground, river, hydraulicHead, coastalDrop);
    }

    private static double terrainHumidity(double base, double slope, double riverInfluence, double lakeShoreline) {
        double water = Math.max(riverInfluence * 0.87, lakeShoreline);
        double wetlands = smoother(0, 0.87, water) * (1 - 0.74 * smoother(0.08, 0.62, slope));
        return clamp(base + 0.28 * wetlands, -1.5, 1.5);
    }

    static double bedrockResistance(long seed, double x, double y, double z) {
        return RockStrata.bedrockResistance(seed, x, y, z, RockStrata.LEGACY_THICKNESS);
    }

    public double bedrockResistanceAt(int x, int y, int z) {
        return RockStrata.bedrockResistance(seed, x, y, z, resistanceThickness);
    }

    public double strataThickness() {
        return strataThickness;
    }

    public RockStrata.Contact rockContactAt(int x, int y, int z, Column column) {
        if (!waterWindTraces) return RockStrata.Contact.NONE;
        return RockStrata.contactLens(seed, x, y, z,
            column.strataOffset(), column.mineral(), column.fold(), strataThickness);
    }

    public double capLedgeRecessAt(int x, int y, int z, Column column) {
        if (!waterWindTraces) return 0.0;
        return RockStrata.capLedgeRecess(seed, x, y, z,
            column.strataOffset(), column.mineral(), column.fold(), strataThickness);
    }

    double regionalStrataLevel(double x, double z, double y) {
        return RockStrata.foldedLevel(y, RockStrata.strataOffset(seed, x, z),
            RockStrata.mineral(seed, x, z), RockStrata.fold(seed, x, z));
    }

    public static double deepslateBoundary(Column column) {
        return -12 + column.mineral() * 9 + column.fold() * 6;
    }

    public double deepslateBoundaryFor(Column column) {
        return deepslateY + column.mineral() * 9 + column.fold() * 6;
    }

    public Rock rock(int x, int y, int z, Column column) {
        long grainSeed = seed ^ (long) y * 0xD6E8FEB86659FD93L;
        double boundary = deepslateBoundaryFor(column);
        if (y < boundary + 6) {
            if (y < boundary - 7) {
                return Rock.DEEPSLATE;
            }
            if (unit(hash(grainSeed, x, z)) < clamp((boundary + 6 - y) / 13, 0, 1)) {
                return Rock.DEEPSLATE;
            }
        }

        double folded = RockStrata.foldedLevel(y, column.strataOffset(), column.mineral(), column.fold());
        int stratum = (int) Math.floor(folded / strataThickness);
        double position = folded - stratum * strataThickness;
        double transitionWidth = Math.min(strataThickness * 0.45, 2.5 + 7 * Math.abs(column.mineral()));
        if (position < transitionWidth || position > strataThickness - transitionWidth) {
            double distance = Math.min(position, strataThickness - position);
            if (unit(hash(grainSeed, x, z)) < 0.5 * (1 - distance / transitionWidth)) {
                stratum += position < strataThickness * 0.5 ? -1 : 1;
            }
        }

        int depth = column.height() - y;
        if (column.dryLandscape() > 0.04 && column.temperature() > 0.25 && depth < 75 && y > 45) {
            double sediment = smoother(0.04, 0.88, column.dryLandscape())
                * (1 - smoother(16, 51 + 24 * column.deposition(), depth));
            double localChance = sediment + 0.28 * column.fold() * (1 - sediment) * sediment;
            double grain = unit(hash(grainSeed, x, z));
            if (grain < localChance) {
                int band = Math.floorMod(stratum, 5);
                // 3D-warped sediment domain (prevents vertical 4x4 sandstone/terracotta stripes on deep cave walls)
                double redNoise = 0.5 + 0.5 * simplex(seed ^ 0xD17E50L, x * 0.5 + y * 0.25, z * 0.5 - y * 0.20, 28.0);
                boolean red = redNoise < column.redSediments();
                if (red) {
                    return band == 0 ? Rock.RED_SANDSTONE : Rock.TERRACOTTA;
                }
                return band == 2 && column.mineral() > 0.2 ? Rock.RED_SANDSTONE : Rock.SANDSTONE;
            }
        }

        Rock matrix = RockStrata.stratumRock(seed, stratum);
        if (matrix == Rock.COBBLESTONE && column.slope() < 0.45 && column.mineral() < 0.2) {
            matrix = Rock.STONE;
        }
        double lens = column.mineral() * 0.77 + column.fold() * 0.29 - Math.abs(position - 19) * 0.014;
        if (lens > 0.26 && (matrix == Rock.DIORITE || matrix == Rock.ANDESITE || matrix == Rock.STONE)) {
            double inclusion = unit(hash(grainSeed, x, z));
            if (inclusion < smooth(0.26, 0.60, lens) * 0.67) {
                return matrix == Rock.DIORITE ? Rock.CALCITE : Rock.TUFF;
            }
        }
        if (matrix == Rock.STONE && y > column.height() - 7 && column.slope() > 0.65
            && unit(hash(grainSeed, x, z)) < 0.21) {
            return Rock.COBBLESTONE;
        }
        return matrix;
    }

    private List<Candidate> candidates(Climate[] climates) {
        List<Candidate> available = new ArrayList<>(climates.length);
        for (Climate climate : climates) {
            TerrainSettings.BiomeRule rule = settings.rule(climate.biome());
            if (rule.weight() > 0) {
                long patchSeed = mix(seed + 210L + climate.biome().ordinal() * 131L);
                double minStretch = 1 / climate.wavelength();
                double inverseX = 1 / (Math.max(minStretch, rule.stretchX()) * climate.wavelength() * patchScale);
                double inverseZ = 1 / (Math.max(minStretch, rule.stretchZ()) * climate.wavelength() * patchScale);
                available.add(new Candidate(climate.biome(), climate.temperature() + rule.temperature(),
                    climate.humidity() + rule.humidity(), climate.bias() + 0.24 * Math.log(rule.weight()),
                    patchSeed, inverseX, inverseZ));
            }
        }
        return List.copyOf(available);
    }

    private Selection choose(List<Candidate> candidates, BiomeKind fallback, double x, double z, double temperature,
                             double humidity, double height, double slope) {
        return choose(candidates, fallback, x, z, temperature, humidity, height, slope, 0.0);
    }

    private Selection choose(List<Candidate> candidates, BiomeKind fallback, double x, double z, double temperature,
                             double humidity, double height, double slope, double mountainUplift) {
        if (candidates.size() == 1) {
            BiomeKind biome = candidates.getFirst().biome();
            return switch (biome) {
                case DESERT -> new Selection(biome, 0, 1, 0);
                case BADLANDS, WOODED_BADLANDS -> new Selection(biome, 0, 1, 1);
                default -> new Selection(biome, 0, 0, 0);
            };
        }
        BiomeKind best = fallback;
        Candidate firstClimate = null;
        Candidate secondClimate = null;
        boolean terrestrial = candidates == land;
        double bestScore = Double.NEGATIVE_INFINITY;
        double secondScore = Double.NEGATIVE_INFINITY;
        double otherScore = Double.NEGATIVE_INFINITY;
        double desertScore = Double.NEGATIVE_INFINITY;
        double badlandsScore = Double.NEGATIVE_INFINITY;
        double patchBase = (terrestrial ? 0.115 : 0.14) * patchWeight;
        for (Candidate candidate : candidates) {
            double heat = temperature - candidate.temperature();
            double wet = humidity - candidate.humidity();
            double habitat = habitat(candidate.biome(), height, slope, mountainUplift);
            double climateFit = terrestrial
                ? (1 - 0.82 * smoother(0.24, 0.68, Math.abs(heat)) * Math.min(1, heatWeight))
                    * (1 - 0.60 * smoother(0.32, 0.86, Math.abs(wet)) * Math.min(1, wetWeight))
                : 1;
            double maxPatch = Math.abs(patchBase * climateFit);
            double baseScore = candidate.bias() + habitat * habitatWeight
                - 1.16 * heatWeight * climateDistance(heat) - wetWeight * climateDistance(wet)
                - (terrestrial ? climateLimit(candidate.biome(), heat, wet) : 0);
            double upperBound = baseScore + maxPatch;
            BiomeKind kind = candidate.biome();
            // Exact branch-and-bound: skip noise() when this candidate cannot affect top-2 or its dry/other category.
            if (upperBound <= secondScore) {
                if (kind == DESERT) {
                    if (upperBound <= desertScore) continue;
                } else if (kind == BADLANDS || kind == WOODED_BADLANDS || kind == BRYCE_HOODOOS) {
                    if (upperBound <= badlandsScore) continue;
                } else {
                    if (upperBound <= otherScore) continue;
                }
            }
            double field = noise(candidate.patchSeed(), x * candidate.inverseX(), z * candidate.inverseZ(),
                terrestrial ? 1.65 : 1);
            // Spatial variation decides among climatically plausible candidates. It loses influence
            // outside the habitat envelope instead of flipping individual points across a boundary.
            double patchPreference = field * patchBase * climateFit;
            double score = baseScore + patchPreference;
            switch (kind) {
                case DESERT -> desertScore = score;
                case BADLANDS, WOODED_BADLANDS, BRYCE_HOODOOS -> badlandsScore = Math.max(badlandsScore, score);
                default -> otherScore = Math.max(otherScore, score);
            }
            if (score > bestScore) {
                secondClimate = firstClimate;
                secondScore = bestScore;
                bestScore = score;
                best = kind;
                firstClimate = candidate;
            } else if (score > secondScore) {
                secondClimate = candidate;
                secondScore = score;
            }
        }
        double margin = secondScore == Double.NEGATIVE_INFINITY ? Double.POSITIVE_INFINITY : bestScore - secondScore;
        double mixWidth = (0.065 + 0.035 * boundaryWarp) * (1 - 0.40 * smoother(0.26, 0.8, slope));
        if (firstClimate != null && secondClimate != null) {
            double climateGap = Math.hypot(firstClimate.temperature() - secondClimate.temperature(),
                firstClimate.humidity() - secondClimate.humidity());
            mixWidth *= lerp(1, 0.45, smoother(0.22, 0.90, climateGap));
        }
        double ecotone = 1 - smoother(0, mixWidth, margin);
        double dryScore = Math.max(desertScore, badlandsScore);
        if (dryScore == Double.NEGATIVE_INFINITY) {
            return new Selection(best, ecotone, 0, 0);
        }
        double dryLandscape = smoother(-mixWidth, mixWidth, dryScore - otherScore);
        double redSediments = smoother(-mixWidth, mixWidth, badlandsScore - desertScore);
        return new Selection(best, ecotone, dryLandscape, redSediments);
    }

    private double climateLimit(BiomeKind biome, double heat, double wet) {
        double warm = Math.min(2, heatWeight);
        double moisture = Math.min(2, wetWeight);
        return switch (biome) {
            case TAIGA, OLD_GROWTH_PINE_TAIGA, SHIELD -> warm * 0.56 * smoother(0.13, 0.33, heat);
            case SNOWY_TAIGA, SNOWY_PLAINS, GROVE -> warm * 0.68 * smoother(0.13, 0.35, heat);
            case DESERT, DESERT_OASIS, BADLANDS, WOODED_BADLANDS, BRYCE_HOODOOS -> warm * 0.45 * smoother(0.22, 0.52, -heat)
                + moisture * 0.55 * smoother(0.19, 0.49, wet);
            case JUNGLE, BAMBOO_JUNGLE, TSINGY_SPIRES, MANGROVE_SWAMP -> warm * 0.58 * smoother(0.17, 0.43, -heat)
                + moisture * 0.53 * smoother(0.19, 0.49, -wet);
            case SWAMP -> moisture * 0.42 * smoother(0.18, 0.45, -wet);
            default -> 0;
        };
    }

    private static double climateDistance(double difference) {
        double magnitude = Math.abs(difference);
        return magnitude <= 4 ? magnitude * magnitude : 16 + 8 * Math.log1p(magnitude - 4);
    }

    private static double habitat(BiomeKind biome, double height, double slope, double mountainUplift) {
        return switch (biome) {
            case PLAINS -> 0.08 - 0.53 * smooth(0.11, 0.46, slope) - 0.40 * smooth(210, 470, height);
            case MEADOW -> -0.10 + 0.22 * smooth(108, 310, height) - 0.33 * smooth(0.18, 0.55, slope);
            case CHERRY_GROVE -> {
                // Strictly bound to real mountain massifs (mountainUplift > 25) on gentle valleys, saddles & benches!
                // Never spawns on coastal plateaus, flat hills, lowlands, or sheer cliffs.
                double inMountains = smoother(20.0, 72.0, mountainUplift);
                double elevation = smooth(135, 225, height) * (1.0 - smooth(420, 560, height));
                double gentleRelief = 1.0 - smooth(0.20, 0.50, slope);
                yield -0.62 + 0.92 * inMountains * elevation * gentleRelief - 0.36 * smooth(0.40, 0.78, slope);
            }
            case GROVE -> -0.43 + 0.55 * smooth(113, 281, height);
            case SWAMP, MANGROVE_SWAMP -> 0.04 - 0.82 * smooth(71, 155, height) - 0.70 * smooth(0.03, 0.33, slope);
            case DESERT -> -0.33 * smooth(190, 335, height) - 0.24 * smooth(0.19, 0.56, slope);
            case DESERT_OASIS -> -0.35 * smooth(150, 260, height) - 0.65 * smooth(0.08, 0.32, slope);
            case BADLANDS, WOODED_BADLANDS, BRYCE_HOODOOS -> 0.20 * smooth(90, 260, height);
            case SHIELD -> 0.14 * smooth(80, 220, height) - 0.20 * smooth(0.32, 0.72, slope);
            case YOSEMITE_VALLEY -> -0.18 + 0.38 * smooth(115, 290, height) - 0.15 * smooth(0.65, 1.25, slope);
            case TSINGY_SPIRES -> 0.14 * smooth(68, 125, height) * (1.0 - smooth(155, 235, height))
                - 0.54 * smooth(0.24, 0.58, slope);
            case DEEP_OCEAN -> 0.78 * (1 - smooth(0, 46, height)) - 0.44;
            case FROZEN_OCEAN -> 0.03;
            case STONY_SHORE -> 0.49 * smooth(0.02, 0.15, slope);
            default -> 0;
        };
    }

    // Same phase for the height field and the optional surface survey. No block or chunk lookup.
    static double duneBands(long seed, double u, double v) {
        double warp = 121 * simplex(seed + 803, u * 0.63, v, 574)
            + 29 * simplex(seed + 804, u, v * 0.81, 182);
        return (u + warp) / 83;
    }

    private double dunes(double x, double z) {
        double u = x * 0.831 - z * 0.556;
        double v = x * 0.556 + z * 0.831;
        double exposure = simplex(seed + 805, x, z, 782);
        double bands = duneBands(seed, u, v);
        double fraction = bands - Math.floor(bands);
        double windward = 0.73 + 0.12 * exposure;
        double crest = fraction < windward ? smoother(0, windward, fraction)
            : 1 - smoother(windward, 1, fraction);
        double relief = duneHeight * lerp(0.12, 1, smoother(-0.47, 0.66, exposure));
        double ripple = simplex(seed + 806, u, v * 0.38, 48) * 0.094;
        return (crest - 0.47 + ripple) * relief;
    }

    List<UndergroundSource> undergroundSourcesIn(int minX, int minZ, int maxX, int maxZ) {
        double sMinX = minX / scale + ORIGIN_X;
        double sMaxX = maxX / scale + ORIGIN_X;
        double sMinZ = minZ / scale + ORIGIN_Z;
        double sMaxZ = maxZ / scale + ORIGIN_Z;
        int cMinX = (int) Math.floor(sMinX / Island.SIZE);
        int cMaxX = (int) Math.floor(sMaxX / Island.SIZE);
        int cMinZ = (int) Math.floor(sMinZ / Island.SIZE);
        int cMaxZ = (int) Math.floor(sMaxZ / Island.SIZE);
        List<UndergroundSource> result = List.of();
        for (int cz = cMinZ; cz <= cMaxZ; cz++) {
            for (int cx = cMinX; cx <= cMaxX; cx++) {
                Cell cell = cell(((double) cx + 0.5) * Island.SIZE, ((double) cz + 0.5) * Island.SIZE);
                Island island = cell.island;
                Drainage drainage = cell.drainage(settings, lakes, orographicMoisture);
                for (Drainage.SourcePoint src : drainage.undergroundSources()) {
                    int wx = (int) Math.round((island.originX + src.x() - ORIGIN_X) * scale);
                    int wz = (int) Math.round((island.originZ + src.z() - ORIGIN_Z) * scale);
                    if (wx >= minX && wx < maxX && wz >= minZ && wz < maxZ) {
                        if (result.isEmpty()) result = new ArrayList<>(2);
                        result.add(new UndergroundSource(wx, wz, src.waterY(), src.dirX(), src.dirZ()));
                    }
                }
            }
        }
        return result;
    }

    record UndergroundSource(int x, int z, int waterY, double dirX, double dirZ) {
    }

    private LakeBasins.LakeIndex neighborLakes(int x, int z) {
        return cell(((double) x + 0.5) * Island.SIZE, ((double) z + 0.5) * Island.SIZE)
            .drainage(settings, lakes, orographicMoisture).lakes();
    }

    private Cell cell(double x, double z) {
        int cellX = (int) Math.floor(x / Island.SIZE);
        int cellZ = (int) Math.floor(z / Island.SIZE);
        Cell previous = lastCell.get();
        if (previous != null && previous.island.cellX == cellX && previous.island.cellZ == cellZ) {
            return previous;
        }
        long id = ((long) cellX << 32) | (cellZ & 0xFFFFFFFFL);
        Cell cell = cells.get(id);
        if (cell == null) {
            cell = cells.computeIfAbsent(id, key -> new Cell(new Island(seed, cellX, cellZ, settings, bounds)));
            if (cells.size() > ISLAND_CACHE_SIZE) {
                evictLeastRecentlyUsedCell(id);
            }
        }
        cell.lastUsed = cellClock.incrementAndGet();
        lastCell.set(cell);
        return cell;
    }

    private void evictLeastRecentlyUsedCell(long keepId) {
        Long victimKey = null;
        long oldestStamp = Long.MAX_VALUE;
        for (var entry : cells.entrySet()) {
            if (entry.getKey() == keepId) continue;
            long stamp = entry.getValue().lastUsed;
            if (stamp < oldestStamp) {
                oldestStamp = stamp;
                victimKey = entry.getKey();
            }
        }
        if (victimKey != null) {
            cells.remove(victimKey);
        }
    }

    public record Column(int height, int waterLevel, BiomeKind biome, double temperature, double humidity,
                         double slope, double riverInfluence, double lakeInfluence, double lakeShoreline, boolean lake,
                         double strataOffset, double mineral, double fold, int waterfallDrop, double waterfallX,
                         double waterfallZ, double ecotone, double dryLandscape, double redSediments,
                         double weatheredSlope, double deposition, double lakeFlora, UndergroundRiver underground,
                         boolean river, double hydraulicHead, double coastalDrop) {
        public boolean seaWater() {
            return waterLevel == SEA_LEVEL && height < SEA_LEVEL && !lake && !river;
        }

        public boolean waterfall() {
            return waterfallDrop > 0;
        }
    }

    public record UndergroundRiver(int bed, int water, int ceiling, int waterfallDrop) {
        static final UndergroundRiver NONE = new UndergroundRiver(NO_WATER, NO_WATER, NO_WATER, 0);

        public boolean present() {
            return ceiling > water;
        }
    }

    private record CachedColumn(int x, int z, Column column) {
    }

    private record CachedHabitat(int gx, int gz, boolean wooded) {
    }

    private record Climate(BiomeKind biome, double temperature, double humidity, double wavelength, double bias) {
    }

    private record Candidate(BiomeKind biome, double temperature, double humidity, double bias, long patchSeed,
                             double inverseX, double inverseZ) {
    }

    private record Selection(BiomeKind biome, double ecotone, double dryLandscape, double redSediments) {
        private static final Selection NONE = new Selection(OCEAN, 0, 0, 0);
    }

    private static final class Cell {
        private final Island island;
        private volatile Drainage drainage;
        private volatile long lastUsed;

        private Cell(Island island) {
            this.island = island;
        }

        private Drainage drainage(TerrainSettings settings, LakeBasins lakes,
                                  DoubleBinaryOperator orographicMoisture) {
            Drainage present = drainage;
            if (present == null) {
                synchronized (this) {
                    present = drainage;
                    if (present == null) {
                        present = new Drainage(island, settings, lakes, orographicMoisture);
                        drainage = present;
                    }
                }
            }
            return present;
        }
    }
}
