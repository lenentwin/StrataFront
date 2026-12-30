package dev.stratafront.terrain;

import dev.stratafront.terrain.OreProspecting.RockMix;
import dev.stratafront.terrain.RockStrata.Contact;
import dev.stratafront.terrain.WoodlandBiomes.Weights;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Map.Entry;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicLongArray;
import java.util.concurrent.atomic.AtomicReferenceArray;
import java.util.function.BooleanSupplier;
import java.util.function.DoubleBinaryOperator;

public final class TerrainEngine {
    public static final int MIN_Y = -64;
    public static final int HEIGHT = 1792;
    public static final int SEA_LEVEL = 63;
    public static final int NO_WATER = Integer.MIN_VALUE;
    public static final WorldBounds DEFAULT_BOUNDS = new WorldBounds(-64, 1728, 63);
    private static final int ISLAND_CACHE_SIZE = 32;
    private static final int COLUMN_CACHE_SIDE = 256;
    private static final int COLUMN_CACHE_MASK = 255;
    private static final int COLUMN_CACHE_SIZE = 65536;
    private static final int HABITAT_CACHE_SIZE = 4096;
    private static final int HABITAT_CACHE_MASK = 4095;
    static final double ORIGIN_X = 6500.0;
    static final double ORIGIN_Z = 10400.0;
    private static final TerrainEngine.Climate[] LAND = new TerrainEngine.Climate[]{
        new TerrainEngine.Climate(BiomeKind.PLAINS, 0.12, -0.22, 5300.0, 0.19),
        new TerrainEngine.Climate(BiomeKind.MEADOW, 0.04, 0.06, 4300.0, 0.12),
        new TerrainEngine.Climate(BiomeKind.FLOWER_FOREST, 0.18, 0.39, 1700.0, -0.02),
        new TerrainEngine.Climate(BiomeKind.FOREST, 0.16, 0.26, 2050.0, 0.06),
        new TerrainEngine.Climate(BiomeKind.BIRCH_FOREST, 0.0, 0.43, 2500.0, 0.065),
        new TerrainEngine.Climate(BiomeKind.DARK_FOREST, 0.02, 0.72, 1760.0, 0.01),
        new TerrainEngine.Climate(BiomeKind.TAIGA, -0.45, 0.24, 2750.0, 0.04),
        new TerrainEngine.Climate(BiomeKind.OLD_GROWTH_PINE_TAIGA, -0.38, 0.52, 2090.0, 0.01),
        new TerrainEngine.Climate(BiomeKind.SNOWY_TAIGA, -0.76, 0.42, 2500.0, 0.02),
        new TerrainEngine.Climate(BiomeKind.SAVANNA, 0.58, -0.28, 3300.0, 0.01),
        new TerrainEngine.Climate(BiomeKind.DESERT, 0.75, -0.68, 3900.0, 0.04),
        new TerrainEngine.Climate(BiomeKind.BADLANDS, 0.94, -0.5, 3200.0, 0.0),
        new TerrainEngine.Climate(BiomeKind.WOODED_BADLANDS, 0.84, -0.3, 2300.0, -0.02),
        new TerrainEngine.Climate(BiomeKind.JUNGLE, 0.66, 0.66, 3100.0, 0.01),
        new TerrainEngine.Climate(BiomeKind.BAMBOO_JUNGLE, 0.87, 0.83, 2200.0, 0.0),
        new TerrainEngine.Climate(BiomeKind.SWAMP, 0.24, 0.68, 2100.0, 0.13),
        new TerrainEngine.Climate(BiomeKind.MANGROVE_SWAMP, 0.63, 0.75, 1820.0, 0.09),
        new TerrainEngine.Climate(BiomeKind.CHERRY_GROVE, 0.08, 0.24, 2100.0, 0.09),
        new TerrainEngine.Climate(BiomeKind.GROVE, -0.46, 0.44, 2300.0, 0.06),
        new TerrainEngine.Climate(BiomeKind.SNOWY_PLAINS, -0.72, -0.21, 3900.0, 0.1),
        new TerrainEngine.Climate(BiomeKind.SHIELD, -0.24, 0.34, 2400.0, 0.03),
        new TerrainEngine.Climate(BiomeKind.DESERT_OASIS, 0.78, -0.62, 950.0, -0.18),
        new TerrainEngine.Climate(BiomeKind.BRYCE_HOODOOS, 0.88, -0.44, 1850.0, 0.01),
        new TerrainEngine.Climate(BiomeKind.YOSEMITE_VALLEY, 0.08, 0.22, 1900.0, 0.02),
        new TerrainEngine.Climate(BiomeKind.TSINGY_SPIRES, 0.72, 0.58, 1550.0, -0.02)
    };
    private static final TerrainEngine.Climate[] LAND_REGIONAL = new TerrainEngine.Climate[]{
        new TerrainEngine.Climate(BiomeKind.PLAINS, 0.12, -0.22, 4300.0, 0.14),
        new TerrainEngine.Climate(BiomeKind.MEADOW, 0.04, 0.05, 4200.0, 0.115),
        new TerrainEngine.Climate(BiomeKind.FLOWER_FOREST, 0.18, 0.35, 1800.0, -0.005),
        new TerrainEngine.Climate(BiomeKind.FOREST, 0.16, 0.22, 2200.0, 0.07),
        new TerrainEngine.Climate(BiomeKind.BIRCH_FOREST, 0.0, 0.37, 2550.0, 0.072),
        new TerrainEngine.Climate(BiomeKind.DARK_FOREST, 0.02, 0.67, 1800.0, 0.02),
        new TerrainEngine.Climate(BiomeKind.TAIGA, -0.42, 0.20, 2750.0, 0.045),
        new TerrainEngine.Climate(BiomeKind.OLD_GROWTH_PINE_TAIGA, -0.38, 0.50, 2090.0, 0.015),
        new TerrainEngine.Climate(BiomeKind.SNOWY_TAIGA, -0.75, 0.40, 2500.0, 0.02),
        new TerrainEngine.Climate(BiomeKind.SAVANNA, 0.53, -0.27, 3350.0, 0.035),
        new TerrainEngine.Climate(BiomeKind.DESERT, 0.71, -0.63, 3900.0, 0.055),
        new TerrainEngine.Climate(BiomeKind.BADLANDS, 0.90, -0.48, 3200.0, 0.015),
        new TerrainEngine.Climate(BiomeKind.WOODED_BADLANDS, 0.80, -0.29, 2300.0, -0.005),
        new TerrainEngine.Climate(BiomeKind.JUNGLE, 0.62, 0.60, 3100.0, 0.035),
        new TerrainEngine.Climate(BiomeKind.BAMBOO_JUNGLE, 0.83, 0.77, 2200.0, 0.01),
        new TerrainEngine.Climate(BiomeKind.SWAMP, 0.24, 0.63, 2100.0, 0.13),
        new TerrainEngine.Climate(BiomeKind.MANGROVE_SWAMP, 0.60, 0.71, 1820.0, 0.095),
        new TerrainEngine.Climate(BiomeKind.CHERRY_GROVE, 0.08, 0.23, 2100.0, 0.09),
        new TerrainEngine.Climate(BiomeKind.GROVE, -0.46, 0.43, 2300.0, 0.06),
        new TerrainEngine.Climate(BiomeKind.SNOWY_PLAINS, -0.70, -0.20, 3900.0, 0.095),
        new TerrainEngine.Climate(BiomeKind.SHIELD, -0.23, 0.28, 2400.0, 0.035),
        new TerrainEngine.Climate(BiomeKind.DESERT_OASIS, 0.75, -0.59, 950.0, -0.175),
        new TerrainEngine.Climate(BiomeKind.BRYCE_HOODOOS, 0.85, -0.43, 1850.0, 0.015),
        new TerrainEngine.Climate(BiomeKind.YOSEMITE_VALLEY, 0.08, 0.22, 1900.0, 0.02),
        new TerrainEngine.Climate(BiomeKind.TSINGY_SPIRES, 0.69, 0.55, 1550.0, -0.015)
    };
    private static final TerrainEngine.Climate[] PEAKS = new TerrainEngine.Climate[]{
        new TerrainEngine.Climate(BiomeKind.JAGGED_PEAKS, -0.39, 0.3, 2000.0, 0.09),
        new TerrainEngine.Climate(BiomeKind.STONY_PEAKS, 0.13, -0.33, 1800.0, 0.0),
        new TerrainEngine.Climate(BiomeKind.FROZEN_PEAKS, -0.92, 0.19, 2150.0, 0.01)
    };
    private static final TerrainEngine.Climate[] COAST = new TerrainEngine.Climate[]{
        new TerrainEngine.Climate(BiomeKind.BEACH, 0.35, -0.24, 2500.0, 0.2), new TerrainEngine.Climate(BiomeKind.STONY_SHORE, -0.31, 0.22, 1600.0, 0.0)
    };
    private static final TerrainEngine.Climate[] WATER = new TerrainEngine.Climate[]{
        new TerrainEngine.Climate(BiomeKind.OCEAN, 0.31, 0.2, 3500.0, 0.0),
        new TerrainEngine.Climate(BiomeKind.DEEP_OCEAN, 0.25, -0.1, 4100.0, 0.0),
        new TerrainEngine.Climate(BiomeKind.FROZEN_OCEAN, -0.88, 0.18, 2800.0, 0.0)
    };
    private static final TerrainEngine.Climate[] WATER_V4 = new TerrainEngine.Climate[]{
        new TerrainEngine.Climate(BiomeKind.OCEAN, 0.34, 0.18, 3500.0, 0.0),
        new TerrainEngine.Climate(BiomeKind.DEEP_OCEAN, 0.30, 0.18, 4100.0, 0.0),
        new TerrainEngine.Climate(BiomeKind.COLD_OCEAN, -0.22, 0.18, 3200.0, 0.04),
        new TerrainEngine.Climate(BiomeKind.DEEP_COLD_OCEAN, -0.24, 0.18, 3800.0, 0.04),
        new TerrainEngine.Climate(BiomeKind.FROZEN_OCEAN, -0.84, 0.18, 2800.0, -0.02)
    };
    private static final TerrainEngine.Climate SALT_DESERT_CLIMATE =
        new TerrainEngine.Climate(BiomeKind.SALT_DESERT, 0.65, -0.47, 1850.0, 0.036);
    private static final TerrainEngine.Climate[] STREAM = new TerrainEngine.Climate[]{
        new TerrainEngine.Climate(BiomeKind.RIVER, 0.3, 0.2, 2900.0, 0.1), new TerrainEngine.Climate(BiomeKind.FROZEN_RIVER, -0.88, 0.2, 2100.0, 0.0)
    };
    private final long seed;
    private final WorldBounds bounds;
    private final TectonicCaveGenerator caves;
    private final CaveEntrances entrances;
    private final TerrainSettings settings;
    private final boolean scenicDetail;
    private final boolean waterWindTraces;
    private final boolean regionalIdentity;
    private final boolean regionalBiomes;
    private final boolean alderCarr;
    private final boolean larchWoodland;
    private final double scale;
    private final RegionalClimate regionalClimate;
    private final double moistureStrength;
    private final DoubleBinaryOperator orographicMoisture;
    private final double duneHeight;
    private final double boundaryWarp;
    private final double temperatureScale;
    private final double humidityScale;
    private final int temperatureMode;
    private final double temperatureBandLength;
    private final double cooling;
    private final double altitudeRain;
    private final double continentality;
    private final boolean climateInWorldBlocks;
    private final boolean groupedRelief;
    private final double regionalVariation;
    private final double transitionWidth;
    private final RegionalSupport regionalSupport;
    private final RegionalSupport.Probe provisionalColumn;
    private final TsingySupport spireSupport;
    private final RegionalSupport.Probe naturalColumn;
    private final double patchScale;
    private final double patchWeight;
    private final double habitatWeight;
    private final double heatWeight;
    private final double wetWeight;
    private final double peakThreshold;
    private final double rockExposure;
    private final double deepslateY;
    private final double strataThickness;
    private final double resistanceThickness;
    private final LakeBasins lakes;
    private final Microgeomorphology microgeomorphology;
    private final List<TerrainEngine.Candidate> land;
    private final List<TerrainEngine.Candidate> peaks;
    private final List<TerrainEngine.Candidate> coast;
    private final List<TerrainEngine.Candidate> water;
    private final List<TerrainEngine.Candidate> stream;
    private final NaturalWonders.SurveyContext wonderSurveyContext;
    private static final java.util.Map<TerrainEngine, Boolean> LIVE_ENGINES =
        java.util.Collections.synchronizedMap(new java.util.WeakHashMap<>());
    private static final long TRIM_INTERVAL_NANOS = 30_000_000_000L;
    private static final long PERIODIC_FULL_TRIM_NANOS = 180_000_000_000L;
    private static final long CELL_IDLE_EVICT_NANOS = 90_000_000_000L;
    private static final long PRESSURE_CHECK_NANOS = 15_000_000_000L;
    private static final double SOFT_HEAP_RATIO = 0.85;
    private static final double HARD_HEAP_RATIO = 0.92;
    private static volatile java.util.function.Consumer<Boolean> pressureCleanupHook;
    private static final AtomicLong LAST_GLOBAL_PRESSURE_CHECK_NANOS = new AtomicLong();
    private final ConcurrentHashMap<Long, TerrainEngine.Cell> cells = new ConcurrentHashMap<>();
    private final AtomicLong cellClock = new AtomicLong();
    private final AtomicLong lastTrimNanos = new AtomicLong(System.nanoTime());
    private final AtomicLong lastFullTrimNanos = new AtomicLong(System.nanoTime());
    private final java.util.concurrent.atomic.AtomicBoolean trimming = new java.util.concurrent.atomic.AtomicBoolean();
    private final AtomicReferenceArray<TerrainEngine.CachedColumn> columnCache = new AtomicReferenceArray<>(65536);
    private final AtomicReferenceArray<TerrainEngine.CachedHabitat> habitatCache = new AtomicReferenceArray<>(4096);
    final AtomicLongArray regionCache;
    final AtomicLongArray regionRawCache;
    private final ThreadLocal<java.lang.ref.WeakReference<TerrainEngine.Cell>> lastCell = new ThreadLocal<>();
    private final ThreadLocal<ReliefGrid> reliefGrid;
    private static final int[] FAN_X = new int[]{9, 6, 0, -6, -9, -6, 0, 6};
    private static final int[] FAN_Z = new int[]{0, 6, 9, 6, 0, -6, -9, -6};

    public TerrainEngine(long seed, TerrainSettings settings) {
        this(seed, settings, DEFAULT_BOUNDS);
    }

    public TerrainEngine(long seed, TerrainSettings settings, WorldBounds bounds) {
        this.bounds = bounds;
        this.settings = settings;
        boolean regOn = settings.regionalIdentityEnabled();
        this.regionalIdentity = regOn;
        this.regionalBiomes = settings.regionalBiomesEnabled();
        this.regionCache = regOn ? new AtomicLongArray(16384) : null;
        this.regionRawCache = regOn ? new AtomicLongArray(16384) : null;
        this.scenicDetail = settings.scenicDetailEnabled();
        this.waterWindTraces = settings.waterWindTracesEnabled();
        this.alderCarr = settings.woodlandBiomeEnabled(BiomeKind.ALDER_CARR);
        this.larchWoodland = settings.woodlandBiomeEnabled(BiomeKind.LARCH_WOODLAND);
        this.caves = new TectonicCaveGenerator(seed, bounds, settings, this::surfaceHeight, this);
        this.entrances = new CaveEntrances(seed, this);
        this.seed = seed;
        this.scale = settings.effectiveScale();
        this.groupedRelief = settings.islandProfile() != 0;
        this.climateInWorldBlocks = settings.regionalIdentityEnabled() && this.scale != 2.0;
        this.regionalVariation = settings.regionalIdentityEnabled()
            ? TerrainNoise.clamp(settings.option(WorldOption.REGIONAL_CLIMATE_VARIATION), 0.0, 2.0)
            : 1.0;
        this.transitionWidth = settings.regionalIdentityEnabled() ? TerrainNoise.clamp(settings.option(WorldOption.CLIMATE_TRANSITION_WIDTH), 0.25, 3.0) : 1.0;
        this.regionalSupport = RegionalSupport.optional(settings);
        this.provisionalColumn = this.regionalSupport == null ? null : (x, z) -> this.computeColumn(x, z, false);
        this.spireSupport = settings.regionalIdentityEnabled() ? new TsingySupport(seed, settings) : null;
        this.naturalColumn = this.spireSupport == null ? null : (x, z) -> this.computeColumn(x, z, true, false);
        this.moistureStrength = TerrainNoise.clamp(settings.option(WorldOption.OROGRAPHIC_MOISTURE), 0.0, 1.0);
        this.regionalClimate = this.moistureStrength == 0.0 ? null : new RegionalClimate(seed, (x, z) -> this.cell(x, z, false).island.height(x, z));
        this.orographicMoisture = this.regionalClimate == null ? null : this::orographicMoistureRaw;
        this.reliefGrid = ThreadLocal.withInitial(() -> new ReliefGrid(this.scale, settings.mountains() > 0.0));
        int verticalBudget = Math.max(1792, bounds.height());
        this.duneHeight = Math.min(verticalBudget, settings.landscape().duneHeight());
        this.boundaryWarp = Math.min(4.0, settings.natural().boundaryWarp());
        this.temperatureScale = TerrainNoise.clamp(settings.option(WorldOption.TEMPERATURE_NOISE_SCALE), 0.02, 100.0);
        this.humidityScale = TerrainNoise.clamp(settings.option(WorldOption.HUMIDITY_NOISE_SCALE), 0.02, 100.0);
        this.temperatureMode = settings.temperatureMode();
        this.temperatureBandLength = TerrainNoise.clamp(settings.option(WorldOption.TEMPERATURE_BAND_LENGTH), 2000.0, 120000.0);
        this.cooling = TerrainNoise.clamp(settings.option(WorldOption.ALTITUDE_COOLING), 0.0, 6.0);
        this.altitudeRain = TerrainNoise.clamp(settings.option(WorldOption.ALTITUDE_RAIN), 0.0, 6.0);
        this.continentality = TerrainNoise.clamp(settings.option(WorldOption.CONTINENTALITY), 0.0, 6.0);
        this.patchScale = TerrainNoise.clamp(settings.option(WorldOption.BIOME_PATCH_SCALE), 0.005, 100.0);
        this.patchWeight = TerrainNoise.clamp(settings.option(WorldOption.BIOME_PATCH_WEIGHT), 0.0, 20.0);
        this.habitatWeight = TerrainNoise.clamp(settings.option(WorldOption.BIOME_HABITAT_WEIGHT), 0.0, 20.0);
        this.heatWeight = TerrainNoise.clamp(settings.option(WorldOption.BIOME_TEMPERATURE_WEIGHT), 0.0, 20.0);
        this.wetWeight = TerrainNoise.clamp(settings.option(WorldOption.BIOME_HUMIDITY_WEIGHT), 0.0, 20.0);
        this.peakThreshold = TerrainNoise.clamp(settings.option(WorldOption.BIOME_PEAK_THRESHOLD), 0.0, verticalBudget);
        this.rockExposure = TerrainNoise.clamp(settings.option(WorldOption.ROCK_EXPOSURE), 0.0, 5.0);
        this.deepslateY = TerrainNoise.clamp(settings.option(WorldOption.DEEPSLATE_Y), -2000.0, 2000.0);
        this.strataThickness = TerrainNoise.clamp(settings.option(WorldOption.STRATA_THICKNESS), 8.0, 200.0);
        this.resistanceThickness = settings.isV2OrLater() && this.waterWindTraces ? this.strataThickness : 38.0;
        this.lakes = new LakeBasins(seed, settings);
        this.microgeomorphology = new Microgeomorphology(this, seed, settings);
        TerrainEngine.Climate[] baseLand = regOn ? LAND_REGIONAL : LAND;
        if (settings.isV4OrLater()) {
            TerrainEngine.Climate[] v4Land = new TerrainEngine.Climate[baseLand.length + 1];
            System.arraycopy(baseLand, 0, v4Land, 0, baseLand.length);
            v4Land[baseLand.length] = SALT_DESERT_CLIMATE;
            this.land = this.candidates(v4Land);
        } else {
            this.land = this.candidates(baseLand);
        }
        this.peaks = this.candidates(PEAKS);
        this.coast = this.candidates(COAST);
        this.water = this.candidates(settings.isV4OrLater() ? WATER_V4 : WATER);
        this.stream = this.candidates(STREAM);
        this.wonderSurveyContext = new NaturalWonders.SurveyContext() {
            @Override
            public boolean isSaltDesert(int blockX, int blockZ, double rawHeight, double slope) {
                return TerrainEngine.this.fastLandBiomeAt(blockX, blockZ, rawHeight, slope) == BiomeKind.SALT_DESERT;
            }

            @Override
            public boolean isNearSaltDesert(int blockX, int blockZ, double rawHeight, double slope) {
                if (this.isSaltDesert(blockX, blockZ, rawHeight, slope)) {
                    return true;
                }
                int r = 180;
                return TerrainEngine.this.fastLandBiomeAt(blockX + r, blockZ, rawHeight, 0.08) == BiomeKind.SALT_DESERT
                    || TerrainEngine.this.fastLandBiomeAt(blockX - r, blockZ, rawHeight, 0.08) == BiomeKind.SALT_DESERT
                    || TerrainEngine.this.fastLandBiomeAt(blockX, blockZ + r, rawHeight, 0.08) == BiomeKind.SALT_DESERT
                    || TerrainEngine.this.fastLandBiomeAt(blockX, blockZ - r, rawHeight, 0.08) == BiomeKind.SALT_DESERT;
            }

            @Override
            public boolean isVolcanicCoast(int blockX, int blockZ) {
                return TerrainEngine.this.geologicalProvinceAt(blockX, blockZ) == TerrainEngine.GeologicalProvince.BASALT_SHIELD;
            }

            @Override
            public double temperatureAt(int blockX, int blockZ, double rawHeight) {
                return TerrainEngine.this.fastTemperatureAt(blockX, blockZ, rawHeight);
            }
        };
        LIVE_ENGINES.put(this, Boolean.TRUE);
    }

    public long seed() {
        return this.seed;
    }

    public CaveEntrances entrances() {
        return this.entrances;
    }

    public TectonicCaveGenerator caves() {
        return this.caves;
    }

    public Microgeomorphology microgeomorphology() {
        return this.microgeomorphology;
    }

    public int ridgeCountAt(int x, int z) {
        return this.cell(x / this.scale + 6500.0, z / this.scale + 10400.0).island.ridgeCount();
    }

    public double coastalCliffDropAt(int x, int z) {
        double sx = x / this.scale + 6500.0;
        double sz = z / this.scale + 10400.0;
        return this.cell(sx, sz).island.coastalCliffDrop(sx, sz);
    }

    public Optional<OceanAtolls.Hit> nearestAtoll(int x, int z, int radius) {
        return OceanAtolls.locate(this, this.seed, x, z, radius);
    }

    public Optional<OceanAtolls.Hit> nearestAtoll(int x, int z, int radius, BooleanSupplier cancelled) {
        return OceanAtolls.locate(this, this.seed, x, z, radius, cancelled);
    }

    public double inlandAt(int x, int z) {
        double sx = x / this.scale + 6500.0;
        double sz = z / this.scale + 10400.0;
        return this.cell(sx, sz).island.inlandAt(sx, sz);
    }

    public double terraceGravelAt(int x, int z) {
        if (!this.waterWindTraces) {
            return 0.0;
        }

        double sx = x / this.scale + 6500.0;
        double sz = z / this.scale + 10400.0;
        Drainage drainage = this.runoffOrCached(this.cell(sx, sz));
        return drainage == null ? 0.0 : drainage.terraceGravelAt(sx, sz);
    }

    public double handAt(int x, int z) {
        if (!this.waterWindTraces) {
            return Double.NaN;
        }

        double sx = x / this.scale + 6500.0;
        double sz = z / this.scale + 10400.0;
        TerrainEngine.Cell cell = this.cell(sx, sz);
        Drainage drainage = this.runoffOrCached(cell);
        return drainage == null ? Double.NaN : drainage.handAt(sx, sz, cell.island.height(sx, sz));
    }

    public double twiAt(int x, int z) {
        if (!this.waterWindTraces) {
            return Double.NaN;
        }

        double sx = x / this.scale + 6500.0;
        double sz = z / this.scale + 10400.0;
        TerrainEngine.Cell cell = this.cell(sx, sz);
        double raw = cell.island.height(sx, sz);
        if (raw <= 63.0) {
            return Double.NaN;
        }

        Drainage drainage = this.runoffOrCached(cell);
        if (drainage == null) {
            return Double.NaN;
        }
        return this.isLakeSurface(sx, sz, raw, cell.island, drainage) ? Double.NaN : drainage.twiGridAt(sx, sz);
    }

    public double orographicRunoffFactorAt(int x, int z) {
        if (!this.waterWindTraces) {
            return 1.0;
        }

        double sx = x / this.scale + 6500.0;
        double sz = z / this.scale + 10400.0;
        Drainage drainage = this.runoffOrCached(this.cell(sx, sz));
        return drainage == null ? 1.0 : drainage.orographicRunoffFactorAt(sx, sz, this.orographicMoisture);
    }

    public RockMix upstreamRockMixAt(int x, int z) {
        if (!this.waterWindTraces) {
            return RockMix.NONE;
        }

        double sx = x / this.scale + 6500.0;
        double sz = z / this.scale + 10400.0;
        Drainage drainage = this.runoffOrCached(this.cell(sx, sz));
        return drainage == null ? RockMix.NONE : drainage.upstreamRockMixAt(sx, sz);
    }

    public double wetlandSoilCueAt(int x, int z) {
        if (!this.waterWindTraces) {
            return 0.0;
        }

        double sx = x / this.scale + 6500.0;
        double sz = z / this.scale + 10400.0;
        TerrainEngine.Cell cell = this.cell(sx, sz);
        double raw = cell.island.height(sx, sz);
        if (raw <= 63.0) {
            return 0.0;
        }

        Drainage drainage = this.runoffOrCached(cell);
        if (drainage == null || this.isLakeSurface(sx, sz, raw, cell.island, drainage)) {
            return 0.0;
        }

        double hand = drainage.handAt(sx, sz, raw);
        double twi = drainage.twiGridAt(sx, sz);
        if (Double.isFinite(hand) && Double.isFinite(twi)) {
            double handCue = 1.0 - TerrainNoise.smoother(1.5, 10.0, hand);
            if (handCue <= 0.0) {
                return 0.0;
            }

            double twiCue = TerrainNoise.smoother(7.5, 13.2, twi);
            if (twiCue <= 0.0) {
                return 0.0;
            }

            double runoff = drainage.orographicRunoffFactorAt(sx, sz, this.orographicMoisture);
            double runoffMod = TerrainNoise.lerp(0.75, 1.15, TerrainNoise.clamp((runoff - 0.8) / 0.4, 0.0, 1.0));
            return TerrainNoise.clamp(handCue * Math.pow(twiCue, 1.25) * runoffMod, 0.0, 1.0);
        } else {
            return 0.0;
        }
    }

    private boolean isLakeSurface(double sx, double sz, double raw, Island island, Drainage drainage) {
        LakeBasins.Sample basin = this.lakes.sample(sx, sz, raw, drainage.catchment(), drainage.lakes(), this::neighborLakes);
        if (basin.interior()) {
            return true;
        }

        RiverOxbow oxbow = drainage.oxbowAt(sx, sz);
        if (oxbow != null) {
            double d = oxbow.distance(sx, sz);
            if (d < 1.4 && oxbow.bed(d, raw) < oxbow.water()) {
                return true;
            }
        }

        Island.VolcanoSample vs = island.sampleVolcano(sx, sz);
        return vs.influence() > 0.3 && vs.inCaldera() && !vs.active() && raw < vs.fluidY();
    }

    private double orographicMoistureRaw(double islandX, double islandZ) {
        if (this.regionalClimate == null) {
            return 0.0;
        }

        java.lang.ref.WeakReference<TerrainEngine.Cell> prev = this.lastCell.get();

        try {
            return this.regionalClimate.moisture(islandX, islandZ);
        } finally {
            this.lastCell.set(prev);
        }
    }

    public RiverMorphology.Type riverTypeAt(int x, int z, TerrainEngine.Column c) {
        if (this.settings.riverReworkEnabled() && c.river()) {
            double sx = x / this.scale + 6500.0;
            double sz = z / this.scale + 10400.0;
            TerrainEngine.Cell cell = this.cell(sx, sz);
            Drainage drainage = this.runoffOrCached(cell);
            if (drainage == null) {
                return null;
            }
            ReliefGrid relief = this.reliefGrid.get();
            relief.sample(cell.island, sx, sz, this.scale);
            return drainage.riverTypeAt(sx, sz, relief.height());
        } else {
            return null;
        }
    }

    /** Returns the unified v3+ hydrology DAG for the catchment containing block coordinate {@code (x, z)}. */
    public HydrologyGraph hydrologyGraphAt(int x, int z) {
        double sx = x / this.scale + 6500.0;
        double sz = z / this.scale + 10400.0;
        Drainage drainage = this.runoffOrCached(this.cell(sx, sz));
        return drainage == null ? null : drainage.hydrologyGraph();
    }

    public double mountainUpliftAt(int x, int z) {
        double sx = x / this.scale + 6500.0;
        double sz = z / this.scale + 10400.0;
        return this.cell(sx, sz).island.mountainUplift(sx, sz);
    }

    public double mountainIncisionAt(int x, int z) {
        double sx = x / this.scale + 6500.0;
        double sz = z / this.scale + 10400.0;
        return this.cell(sx, sz).island.mountainIncision(sx, sz);
    }

    private static final ThreadLocal<Boolean> HORIZON_FAST = ThreadLocal.withInitial(() -> Boolean.FALSE);
    private static final ThreadLocal<TerrainEngine.HorizonCachedColumn> HORIZON_LAST = new ThreadLocal<>();
    private final java.util.concurrent.atomic.AtomicInteger horizonEpoch = new java.util.concurrent.atomic.AtomicInteger();

    public static void setCoarsePreview(boolean coarse) {
        Island.setCoarsePreview(coarse);
    }

    /**
     * Enables ultra-fast horizon LOD mode on the calling worker thread:
     * skips cold multi-second {@link Drainage} watershed builds for unvisited distant islands
     * (still using already-cached {@code Drainage} whenever available) and skips droplet erosion tiles,
     * without polluting {@link #columnCache}.
     */
    public static boolean isHorizonFastMode() {
        return HORIZON_FAST.get();
    }

    public static void setHorizonFastMode(boolean fast) {
        if (fast) {
            HORIZON_FAST.set(Boolean.TRUE);
        } else {
            HORIZON_FAST.remove();
            HORIZON_LAST.remove();
        }
        Island.setCoarsePreview(fast);
    }

    public double mountainSedimentAt(int x, int z) {
        double sx = x / this.scale + 6500.0;
        double sz = z / this.scale + 10400.0;
        return this.cell(sx, sz).island.mountainSediment(sx, sz);
    }

    public double volcanoInfluenceAt(int x, int z) {
        double sx = x / this.scale + 6500.0;
        double sz = z / this.scale + 10400.0;
        return this.cell(sx, sz).island.sampleVolcano(sx, sz).influence();
    }

    public double volcanoLavaChannelAt(int x, int z) {
        double sx = x / this.scale + 6500.0;
        double sz = z / this.scale + 10400.0;
        return this.cell(sx, sz).island.sampleVolcano(sx, sz).lavaChannel();
    }

    public boolean isVolcanoActiveAt(int x, int z) {
        double sx = x / this.scale + 6500.0;
        double sz = z / this.scale + 10400.0;
        Island.VolcanoSample vs = this.cell(sx, sz).island.sampleVolcano(sx, sz);
        return vs.influence() > 0.12 && vs.active();
    }

    public int volcanoActiveLavaY(int x, int z) {
        double sx = x / this.scale + 6500.0;
        double sz = z / this.scale + 10400.0;
        Island.VolcanoSample vs = this.cell(sx, sz).island.sampleVolcano(sx, sz);
        return vs.inCaldera() && vs.active() ? vs.fluidY() : Integer.MIN_VALUE;
    }

    public TerrainEngine.GeologicalProvince geologicalProvinceAt(int x, int z) {
        double sx = x / this.scale + 6500.0;
        double sz = z / this.scale + 10400.0;
        double wx = sx + 520.0 * TerrainNoise.simplex(this.seed + 1511L, sx, sz, 4200.0);
        double wz = sz + 520.0 * TerrainNoise.simplex(this.seed + 1513L, sx + 731.0, sz - 419.0, 4200.0);
        double a = TerrainNoise.simplex(this.seed + 1517L, wx, wz, 5400.0);
        double b = TerrainNoise.simplex(this.seed + 1519L, wx + 1300.0, wz - 900.0, 4900.0);
        if (a > 0.34) {
            return TerrainEngine.GeologicalProvince.DOLOMITE_LIMESTONE;
        } else if (a < -0.36 && b > -0.1) {
            return TerrainEngine.GeologicalProvince.RED_OROGEN;
        } else if (b < -0.34) {
            return TerrainEngine.GeologicalProvince.BASALT_SHIELD;
        } else {
            return b > 0.34 ? TerrainEngine.GeologicalProvince.SLATE_HIGHLANDS : TerrainEngine.GeologicalProvince.ALPINE_GRANITE;
        }
    }

    /**
     * Smooth, continuous geological province tone & basaltic character in v3+ mountains so neighboring
     * rock provinces interleave and fade seamlessly over hundreds of blocks with zero hard cutoff seams.
     * Writes {@code out[0] = toneBias (-0.34 dark basalt/slate .. +0.26 pale limestone/granite)},
     * {@code out[1] = basaltWeight (0..1 smooth basalt presence)}.
     */
    public void geologicalBlendAt(int x, int z, double[] out) {
        double sx = x / this.scale + 6500.0;
        double sz = z / this.scale + 10400.0;
        double wx = sx + 520.0 * TerrainNoise.simplex(this.seed + 1511L, sx, sz, 4200.0);
        double wz = sz + 520.0 * TerrainNoise.simplex(this.seed + 1513L, sx + 731.0, sz - 419.0, 4200.0);
        double a = TerrainNoise.simplex(this.seed + 1517L, wx, wz, 5400.0);
        double b = TerrainNoise.simplex(this.seed + 1519L, wx + 1300.0, wz - 900.0, 4900.0);
        double wPale = TerrainNoise.smoother(0.10, 0.56, a);
        double wDarkOrogen = TerrainNoise.smoother(-0.12, -0.56, a) * TerrainNoise.smoother(-0.30, 0.14, b);
        double wBasalt = TerrainNoise.smoother(-0.10, -0.56, b) * (1.0 - wPale);
        double wSlate = TerrainNoise.smoother(0.10, 0.56, b) * (1.0 - wPale);
        out[0] = wPale * 0.24 - wBasalt * 0.30 - wSlate * 0.18 - wDarkOrogen * 0.16;
        out[1] = TerrainNoise.clamp(wBasalt + 0.35 * wSlate, 0.0, 1.0);
    }

    public int[] nearestVolcano(int originBlockX, int originBlockZ, int maxCellRadius) {
        return this.nearestVolcano(originBlockX, originBlockZ, maxCellRadius, () -> false);
    }

    public NaturalWonders.Sample wonderAt(int x, int z) {
        if (!this.settings.isV4OrLater()) {
            return NaturalWonders.Sample.NONE;
        }
        double sx = x / this.scale + 6500.0;
        double sz = z / this.scale + 10400.0;
        Island isl = this.cell(sx, sz).island;
        if (isl.wonders().isEmpty() || !isl.hasWonderNear(sx, sz)) {
            return NaturalWonders.Sample.NONE;
        }
        ReliefGrid grid = this.reliefGrid.get();
        grid.sample(isl, sx, sz, this.scale);
        return isl.sampleWonder(sx, sz, grid.height());
    }

    public boolean hasWonderNear(int x, int z) {
        if (!this.settings.isV4OrLater()) {
            return false;
        }
        double sx = x / this.scale + 6500.0;
        double sz = z / this.scale + 10400.0;
        return this.cell(sx, sz).island.hasWonderNear(sx, sz);
    }

    /**
     * Fast O(1) coastal shoreline character in {@code [0..1]} matching {@link Island#coastalApron}:
     * {@code out[0] = beachStyle} (0 = narrow rocky shore, 1 = wide sandy dune beach),
     * {@code out[1] = covePocket} (0 = exposed headland, 1 = sheltered sandy cove).
     */
    public void coastalStyleAt(int x, int z, double[] out) {
        double wx = x + 6500.0 * this.scale;
        double wz = z + 10400.0 * this.scale;
        double macroCoast = 0.5 + 0.36 * TerrainNoise.simplex(this.seed + 8811L, wx, wz, 560.0)
            + 0.14 * TerrainNoise.simplex(this.seed + 8813L, wx, wz, 220.0);
        double coveRaw = TerrainNoise.simplex(this.seed + 8817L, wx, wz, 280.0);
        out[0] = TerrainNoise.clamp(macroCoast, 0.0, 1.0);
        out[1] = TerrainNoise.smoother(0.24, 0.88, coveRaw);
    }

    private double fastTemperatureAt(int x, int z, double raw) {
        double sx = x / this.scale + 6500.0;
        double sz = z / this.scale + 10400.0;
        double regionX = this.climateInWorldBlocks ? x * 0.5 + 6500.0 : sx;
        double regionZ = this.climateInWorldBlocks ? z * 0.5 + 10400.0 : sz;
        double climateX = regionX
            + this.boundaryWarp
                * (
                    230.0 * TerrainNoise.simplex(this.seed + 513L, regionX, regionZ, 2600.0)
                        + 62.0 * TerrainNoise.simplex(this.seed + 514L, regionX, regionZ, 1090.0)
                );
        double climateZ = regionZ
            + this.boundaryWarp
                * (
                    196.0 * TerrainNoise.simplex(this.seed + 515L, regionX, regionZ, 2260.0)
                        + 56.0 * TerrainNoise.simplex(this.seed + 516L, regionX, regionZ, 970.0)
                );
        double tNoise = 0.9 * TerrainNoise.noise(this.seed + 500L, climateX, climateZ, 7800.0 * this.temperatureScale)
            + (this.regionalIdentity ? 0.24 : 0.19) * this.regionalVariation
                * TerrainNoise.noise(this.seed + 501L, climateX, climateZ, 2960.0 * this.temperatureScale);
        if (this.regionalIdentity) {
            tNoise = expandClimate(tNoise);
        }
        if (this.temperatureMode != 0) {
            double latWarp = 1800.0 * TerrainNoise.simplex(this.seed + 521L, x, z, 6400.0)
                + 520.0 * TerrainNoise.simplex(this.seed + 522L, x, z, 2100.0);
            double latTemp = switch (this.temperatureMode) {
                case 1 -> Math.sin(Math.PI * (z + latWarp) / this.temperatureBandLength);
                case 2 -> Math.tanh((z + latWarp) / (this.temperatureBandLength * 0.55));
                case 3 -> {
                    double radial = Math.hypot(x, z) + 1200.0 * TerrainNoise.simplex(this.seed + 521L, x, z, 5200.0);
                    yield TerrainNoise.lerp(
                        0.62,
                        -1.08,
                        TerrainNoise.smoother(this.temperatureBandLength * 0.18, this.temperatureBandLength * 1.40, radial)
                    );
                }
                default -> 0.0;
            };
            tNoise = latTemp * 0.88 + tNoise * 0.24;
        }
        return TerrainNoise.clamp(
            this.settings.temperature()
                + tNoise
                - 0.66 * this.cooling * TerrainNoise.smoother(95.0, 1550.0, raw),
            -1.5,
            1.5
        );
    }

    /** Drainage-free fast land biome check used by NaturalWonders & SaltDesertLakes cell validation. */
    private BiomeKind fastLandBiomeAt(int x, int z, double raw, double slope) {
        double sx = x / this.scale + 6500.0;
        double sz = z / this.scale + 10400.0;
        double regionX = this.climateInWorldBlocks ? x * 0.5 + 6500.0 : sx;
        double regionZ = this.climateInWorldBlocks ? z * 0.5 + 10400.0 : sz;
        double climateX = regionX
            + this.boundaryWarp
                * (
                    230.0 * TerrainNoise.simplex(this.seed + 513L, regionX, regionZ, 2600.0)
                        + 62.0 * TerrainNoise.simplex(this.seed + 514L, regionX, regionZ, 1090.0)
                );
        double climateZ = regionZ
            + this.boundaryWarp
                * (
                    196.0 * TerrainNoise.simplex(this.seed + 515L, regionX, regionZ, 2260.0)
                        + 56.0 * TerrainNoise.simplex(this.seed + 516L, regionX, regionZ, 970.0)
                );
        double temperature = this.fastTemperatureAt(x, z, raw);
        double hNoise = 0.91 * TerrainNoise.noise(this.seed + 505L, climateX, climateZ, 5600.0 * this.humidityScale)
            + (this.regionalIdentity ? 0.26 : 0.21) * this.regionalVariation
                * TerrainNoise.noise(this.seed + 506L, climateX, climateZ, 1920.0 * this.humidityScale);
        if (this.regionalIdentity) {
            hNoise = expandClimate(hNoise);
        }
        double humidity = TerrainNoise.clamp(
            this.settings.humidity()
                + hNoise
                + 0.14 * this.continentality * (1.0 - TerrainNoise.smoother(63.0, 154.0, raw))
                - 0.095 * this.altitudeRain * TerrainNoise.smoother(310.0, 950.0, raw),
            -1.5,
            1.5
        );
        if (this.regionalClimate != null && raw > 63.0) {
            double moisture = this.regionalClimate.moisture(sx, sz);
            humidity = TerrainNoise.clamp(humidity + moisture * this.moistureStrength * TerrainNoise.smoother(63.0, 88.0, raw), -1.5, 1.5);
        }
        return this.choose(this.land, BiomeKind.PLAINS, climateX, climateZ, temperature, humidity, raw, slope, 0.0).biome();
    }

    private boolean isSaltDesertFieldAt(Island island, int bx, int bz) {
        double sx = bx / this.scale + 6500.0;
        double sz = bz / this.scale + 10400.0;
        double margin = 44.0 / this.scale;
        if (sx < island.originX + margin || sx > island.originX + Island.SIZE - margin
            || sz < island.originZ + margin || sz > island.originZ + Island.SIZE - margin) {
            return false;
        }
        if (island.inlandAt(sx, sz) < 0.08 || island.sampleVolcano(sx, sz).influence() > 0.14) {
            return false;
        }
        double rawH = island.height(sx, sz);
        if (rawH < 66.0 || rawH > 168.0) {
            return false;
        }
        // Check real finite-difference slope so lagoons stay strictly on flat evaporite floors and never lose rim columns to slope-induced biome flips.
        double ds = 4.0 / this.scale;
        double dhx = island.height(sx + ds, sz) - island.height(sx - ds, sz);
        double dhz = island.height(sx, sz + ds) - island.height(sx, sz - ds);
        double estSlope = Math.hypot(dhx, dhz) / 8.0;
        if (estSlope > 0.16) {
            return false;
        }
        return this.fastLandBiomeAt(bx, bz, rawH, Math.max(0.08, estSlope + 0.05)) == BiomeKind.SALT_DESERT;
    }

    public static boolean canHostSaltLagoonRim(TerrainEngine.Column c) {
        return c != null && canHostSaltLagoonRim(c.biome(), c.temperature(), c.humidity());
    }

    private static boolean canHostSaltLagoonRim(BiomeKind b, double temperature, double humidity) {
        return b == BiomeKind.SALT_DESERT
            || (temperature > 0.25 && humidity < -0.15
                && (b == BiomeKind.DESERT || b == BiomeKind.SAVANNA || b == BiomeKind.TALLGRASS_SAVANNA
                    || b == BiomeKind.PLAINS || b == BiomeKind.STEPPE || b == BiomeKind.BADLANDS
                    || b == BiomeKind.WOODED_BADLANDS || b == BiomeKind.DESERT_OASIS));
    }

    public SaltDesertLakes.Sample saltDesertLakeAt(int x, int z) {
        if (!this.settings.isV4OrLater()) {
            return SaltDesertLakes.Sample.NONE;
        }
        return this.saltDesertLakeAt(x, z, this.sample(x, z));
    }

    public SaltDesertLakes.Sample saltDesertLakeAt(int x, int z, TerrainEngine.Column c) {
        if (!this.settings.isV4OrLater() || c == null) {
            return SaltDesertLakes.Sample.NONE;
        }
        if (!canHostSaltLagoonRim(c.biome(), c.temperature(), c.humidity())
            || c.river()
            || c.underground().present()
            || c.riverInfluence() >= 0.18
            || c.lakeInfluence() >= 0.22
            || c.lakeShoreline() >= 0.18
            || this.wonderAt(x, z).present()) {
            return SaltDesertLakes.Sample.NONE;
        }
        double sx = x / this.scale + 6500.0;
        double sz = z / this.scale + 10400.0;
        TerrainEngine.Cell cell = this.cell(sx, sz);
        ReliefGrid grid = this.reliefGrid.get();
        grid.sample(cell.island, sx, sz, this.scale);
        Drainage dr = this.runoffOrCached(cell);
        return SaltDesertLakes.sample(
            this.seed,
            cell.island,
            dr,
            (bx, bz) -> this.isSaltDesertFieldAt(cell.island, bx, bz),
            this.scale,
            x,
            z,
            grid.height()
        );
    }

    /**
     * Smooth continuous core weight in {@code [0..1]} for {@link BiomeKind#YELLOWSTONE_BASIN} so surface
     * soils, podzol/travertine veins, bedrock, and trees fade seamlessly into neighboring plains/meadows/taiga.
     */
    public double yellowstoneStrengthAt(int x, int z, TerrainEngine.Column c) {
        if (!this.settings.isV4OrLater() || c == null || c.biome() != BiomeKind.YELLOWSTONE_BASIN) {
            return 0.0;
        }
        return TerrainNoise.clamp(1.0 - c.ecotone(), 0.0, 1.0);
    }

    public double glacialMoraineAt(int x, int z) {
        if (!this.settings.isV4OrLater()) {
            return 0.0;
        }
        double sx = x / this.scale + 6500.0;
        double sz = z / this.scale + 10400.0;
        return this.cell(sx, sz).island.glacialMoraine(sx, sz);
    }

    public double glacialCrevasseAt(int x, int z) {
        if (!this.settings.isV4OrLater()) {
            return 0.0;
        }
        double sx = x / this.scale + 6500.0;
        double sz = z / this.scale + 10400.0;
        double vCrev = this.cell(sx, sz).island.glacialCrevasse(sx, sz);
        if (vCrev > 0.0) {
            return vCrev;
        }
        // Also evaluate alpine glacier-tongue transverse crevasse field
        double inc = this.cell(sx, sz).island.mountainIncision(sx, sz);
        if (inc <= 0.42) {
            return 0.0;
        }
        double ridge = 1.0 - Math.abs(TerrainNoise.simplex(this.seed ^ 0x43524556L, x * 0.72, z * 0.24, 13.0));
        return TerrainNoise.smoother(0.81, 0.96, ridge) * TerrainNoise.smoother(0.42, 0.58, inc);
    }

    public double glacialTongueAt(int x, int z) {
        if (!this.settings.isV4OrLater()) {
            return 0.0;
        }
        double sx = x / this.scale + 6500.0;
        double sz = z / this.scale + 10400.0;
        return this.cell(sx, sz).island.glacialTongue(sx, sz);
    }

    public double glacialFjordBrashAt(int x, int z) {
        if (!this.settings.isV4OrLater()) {
            return 0.0;
        }
        double sx = x / this.scale + 6500.0;
        double sz = z / this.scale + 10400.0;
        return this.cell(sx, sz).island.glacialFjordBrash(sx, sz);
    }

    /** Turquoise glacial rock-flour water tint weight in [0..1] for glacial valleys, cirques, fjords, and meltwater. */
    public double glacialWaterTintWeight(int x, int z, TerrainEngine.Column c) {
        if (!this.settings.isV4OrLater() || c == null) {
            return 0.0;
        }
        double fjord = this.glacialFjordBrashAt(x, z);
        if (fjord > 0.05) {
            return TerrainNoise.clamp(fjord * 0.92, 0.0, 0.92);
        }
        if (c.temperature() < -0.22 && (c.lake() || c.river() || c.waterLevel() > c.height())) {
            double sx = x / this.scale + 6500.0;
            double sz = z / this.scale + 10400.0;
            double inc = this.cell(sx, sz).island.macroMountainIncision(sx, sz);
            double alt = TerrainNoise.smoother(125.0, 240.0, Math.max(c.height(), c.waterLevel()));
            double cold = TerrainNoise.smoother(-0.22, -0.58, c.temperature());
            double w = cold * Math.max(alt * 0.85, TerrainNoise.smoother(0.24, 0.52, inc));
            return TerrainNoise.clamp(w, 0.0, 0.92);
        }
        return 0.0;
    }

    public boolean wonderSuppressesTrees(int x, int z) {
        return this.wonderSuppressesTrees(x, z, null);
    }

    public boolean wonderSuppressesTrees(int x, int z, TerrainEngine.Column preSampled) {
        if (!this.settings.isV4OrLater()) {
            return false;
        }
        if (this.wonderAt(x, z).suppressTrees()) {
            return true;
        }
        if (preSampled != null) {
            if (preSampled.biome() == BiomeKind.YELLOWSTONE_BASIN) {
                return this.yellowstoneAt(x, z, preSampled).suppressTrees();
            }
            if (canHostSaltLagoonRim(preSampled)) {
                return this.saltDesertLakeAt(x, z, preSampled).suppressTrees();
            }
            return false;
        }
        return this.yellowstoneAt(x, z).suppressTrees() || this.saltDesertLakeAt(x, z).suppressTrees();
    }

    private boolean isYellowstoneFieldAt(Island island, int bx, int bz) {
        double sx = bx / this.scale + 6500.0;
        double sz = bz / this.scale + 10400.0;
        double margin = 26.0 / this.scale;
        if (sx < island.originX + margin || sx > island.originX + Island.SIZE - margin
            || sz < island.originZ + margin || sz > island.originZ + Island.SIZE - margin) {
            return false;
        }
        if (island.inlandAt(sx, sz) <= 0.10) {
            return false;
        }
        Island.VolcanoSample vs = island.sampleVolcano(sx, sz);
        if (vs.influence() >= 0.30) {
            return false;
        }
        double rawY = island.height(sx, sz);
        if (rawY < 74.0 || rawY > 214.0) {
            return false;
        }
        double ds = 4.0 / this.scale;
        double dhx = island.height(sx + ds, sz) - island.height(sx - ds, sz);
        double dhz = island.height(sx, sz + ds) - island.height(sx, sz - ds);
        double estSlope = Math.hypot(dhx, dhz) / 8.0;
        if (estSlope > 0.36) {
            return false;
        }
        double regionX = this.climateInWorldBlocks ? bx * 0.5 + 6500.0 : sx;
        double regionZ = this.climateInWorldBlocks ? bz * 0.5 + 10400.0 : sz;
        double climateX = regionX
            + this.boundaryWarp
                * (
                    230.0 * TerrainNoise.simplex(this.seed + 513L, regionX, regionZ, 2600.0)
                        + 62.0 * TerrainNoise.simplex(this.seed + 514L, regionX, regionZ, 1090.0)
                );
        double climateZ = regionZ
            + this.boundaryWarp
                * (
                    196.0 * TerrainNoise.simplex(this.seed + 515L, regionX, regionZ, 2260.0)
                        + 56.0 * TerrainNoise.simplex(this.seed + 516L, regionX, regionZ, 970.0)
                );
        double haloWeight = vs.influence() > 0.04 && vs.influence() < 0.31
            ? TerrainNoise.smoother(0.04, 0.14, vs.influence())
                * (1.0 - TerrainNoise.smoother(0.22, 0.31, vs.influence()))
                * (1.0 - TerrainNoise.smoother(182.0, 206.0, rawY))
            : 0.0;
        if (haloWeight <= 0.25) {
            double edgeWarp = TerrainNoise.simplex(this.seed + 13007L, bx, bz, 220.0) * 0.65
                + TerrainNoise.simplex(this.seed + 13009L, bx, bz, 68.0) * 0.35;
            double basinField = TerrainNoise.simplex(this.seed + 13001L, climateX, climateZ, 2300.0)
                + 0.24 * TerrainNoise.simplex(this.seed + 13003L, climateX, climateZ, 760.0)
                + 0.07 * edgeWarp;
            if (basinField <= 0.51) {
                return false;
            }
        }
        double hNoise = 0.91 * TerrainNoise.noise(this.seed + 505L, climateX, climateZ, 5600.0 * this.humidityScale)
            + (this.regionalIdentity ? 0.26 : 0.21) * this.regionalVariation
                * TerrainNoise.noise(this.seed + 506L, climateX, climateZ, 1920.0 * this.humidityScale);
        if (this.regionalIdentity) {
            hNoise = expandClimate(hNoise);
        }
        double humidity = TerrainNoise.clamp(
            this.settings.humidity()
                + hNoise
                + 0.14 * this.continentality * (1.0 - TerrainNoise.smoother(63.0, 154.0, rawY))
                - 0.095 * this.altitudeRain * TerrainNoise.smoother(310.0, 950.0, rawY),
            -1.5,
            1.5
        );
        if (this.regionalClimate != null && rawY > 63.0) {
            double moisture = this.regionalClimate.moisture(sx, sz);
            humidity = TerrainNoise.clamp(humidity + moisture * this.moistureStrength * TerrainNoise.smoother(63.0, 88.0, rawY), -1.5, 1.5);
        }
        if (humidity <= -0.44) {
            return false;
        }
        double tNoise = 0.9 * TerrainNoise.noise(this.seed + 500L, climateX, climateZ, 7800.0 * this.temperatureScale)
            + (this.regionalIdentity ? 0.24 : 0.19) * this.regionalVariation
                * TerrainNoise.noise(this.seed + 501L, climateX, climateZ, 2960.0 * this.temperatureScale);
        if (this.regionalIdentity) {
            tNoise = expandClimate(tNoise);
        }
        if (this.temperatureMode != 0) {
            double latWarp = 1800.0 * TerrainNoise.simplex(this.seed + 521L, bx, bz, 6400.0)
                + 520.0 * TerrainNoise.simplex(this.seed + 522L, bx, bz, 2100.0);
            double latTemp = switch (this.temperatureMode) {
                case 1 -> Math.sin(Math.PI * (bz + latWarp) / this.temperatureBandLength);
                case 2 -> Math.tanh((bz + latWarp) / (this.temperatureBandLength * 0.55));
                case 3 -> {
                    double radial = Math.hypot(bx, bz) + 1200.0 * TerrainNoise.simplex(this.seed + 521L, bx, bz, 5200.0);
                    yield TerrainNoise.lerp(
                        0.62,
                        -1.08,
                        TerrainNoise.smoother(this.temperatureBandLength * 0.18, this.temperatureBandLength * 1.40, radial)
                    );
                }
                default -> 0.0;
            };
            tNoise = latTemp * 0.88 + tNoise * 0.24;
        }
        double temperature = TerrainNoise.clamp(
            this.settings.temperature()
                + tNoise
                - 0.66 * this.cooling * TerrainNoise.smoother(95.0, 1550.0, rawY),
            -1.5,
            1.5
        );
        if (this.settings.isV4OrLater() && this.fastLandBiomeAt(bx, bz, rawY, Math.max(0.08, estSlope + 0.05)) == BiomeKind.SALT_DESERT) {
            return false;
        }
        return temperature > -0.48 && temperature < 0.62;
    }

    public YellowstoneGeothermal.Sample yellowstoneAt(int x, int z) {
        if (!this.settings.isV4OrLater()) {
            return YellowstoneGeothermal.Sample.NONE;
        }
        return this.yellowstoneAt(x, z, this.sample(x, z));
    }

    public YellowstoneGeothermal.Sample yellowstoneAt(int x, int z, TerrainEngine.Column c) {
        if (!this.settings.isV4OrLater() || c == null) {
            return YellowstoneGeothermal.Sample.NONE;
        }
        if (c.biome() != BiomeKind.YELLOWSTONE_BASIN
            || c.river()
            || c.underground().present()
            || c.riverInfluence() >= 0.04
            || c.lakeInfluence() >= 0.04
            || c.lakeShoreline() >= 0.04
            || this.wonderAt(x, z).present()) {
            return YellowstoneGeothermal.Sample.NONE;
        }
        double sx = x / this.scale + 6500.0;
        double sz = z / this.scale + 10400.0;
        TerrainEngine.Cell cell = this.cell(sx, sz);
        ReliefGrid grid = this.reliefGrid.get();
        grid.sample(cell.island, sx, sz, this.scale);
        Drainage dr = this.runoffOrCached(cell);
        return YellowstoneGeothermal.sample(
            this.seed,
            cell.island,
            dr,
            (bx, bz) -> this.isYellowstoneFieldAt(cell.island, bx, bz),
            this.scale,
            x,
            z,
            grid.height(),
            c.slope()
        );
    }

    public int[] nearestWonder(NaturalWonders.Kind kind, int originBlockX, int originBlockZ, int maxCellRadius) {
        return this.nearestWonder(kind, originBlockX, originBlockZ, maxCellRadius, () -> false);
    }

    public int[] nearestWonder(NaturalWonders.Kind kind, int originBlockX, int originBlockZ, int maxCellRadius, BooleanSupplier cancelled) {
        Objects.requireNonNull(cancelled, "cancelled");
        if (!this.settings.isV4OrLater() || maxCellRadius < 0) {
            return null;
        }
        double sx = originBlockX / this.scale + 6500.0;
        double sz = originBlockZ / this.scale + 10400.0;
        long baseCx = (long) Math.floor(sx / 15360.0);
        long baseCz = (long) Math.floor(sz / 15360.0);
        double bestDist2 = Double.POSITIVE_INFINITY;
        int[] best = null;

        for (int r = 0; r <= maxCellRadius; r++) {
            for (int dz = -r; dz <= r; dz++) {
                int stride = Math.abs(dz) == r ? 1 : 2 * r;
                for (int dx = -r; dx <= r; dx += stride) {
                    if (cancelled.getAsBoolean()) {
                        return null;
                    }
                    long cx = baseCx + dx;
                    long cz = baseCz + dz;
                    if (this.cellOutsideHorizontalLimit(cx, cz)) {
                        continue;
                    }
                    Island isl = this.cell((cx + 0.5) * 15360.0, (cz + 0.5) * 15360.0).island;
                    List<NaturalWonders.Spec> specs = isl.wonders();
                    for (int i = 0; i < specs.size(); i++) {
                        NaturalWonders.Spec spec = specs.get(i);
                        if (kind != null && spec.kind() != kind) {
                            continue;
                        }
                        long wxLong = Math.round((spec.sampleX() - 6500.0) * this.scale);
                        long wzLong = Math.round((spec.sampleZ() - 10400.0) * this.scale);
                        if (wxLong <= -8000000L || wxLong >= 8000000L || wzLong <= -8000000L || wzLong >= 8000000L) {
                            continue;
                        }
                        int wx = (int) wxLong;
                        int wz = (int) wzLong;
                        double ddx = (double) wx - originBlockX;
                        double ddz = (double) wz - originBlockZ;
                        double d2 = ddx * ddx + ddz * ddz;
                        if (d2 < bestDist2) {
                            bestDist2 = d2;
                            int wy = (int) Math.floor(isl.height(spec.sampleX(), spec.sampleZ()));
                            if (spec.kind() == NaturalWonders.Kind.CENOTE) {
                                wy = Math.max(wy, spec.baseY() + 2);
                            } else if (spec.kind() == NaturalWonders.Kind.SALT_FLAT) {
                                wy = Math.max(spec.waterY(), wy);
                            } else {
                                wy = Math.max(wy, Math.max(63, spec.baseY()));
                            }
                            best = new int[]{wx, wy, wz, spec.kind().ordinal()};
                        }
                    }
                }
            }
            if (best != null && bestDist2 < (r + 1) * 15360.0 * this.scale * ((r + 1) * 15360.0 * this.scale) * 0.25) {
                break;
            }
        }
        return best;
    }

    public int[] nearestGlacialValley(int originBlockX, int originBlockZ, int maxCellRadius) {
        if (maxCellRadius < 0 || this.settings.option(WorldOption.FJORD_FREQUENCY) <= 0.001) {
            return null;
        }
        double sx = originBlockX / this.scale + 6500.0;
        double sz = originBlockZ / this.scale + 10400.0;
        long baseCx = (long) Math.floor(sx / 15360.0);
        long baseCz = (long) Math.floor(sz / 15360.0);
        double bestDist2 = Double.POSITIVE_INFINITY;
        int[] best = null;
        for (int r = 0; r <= maxCellRadius; r++) {
            for (int dz = -r; dz <= r; dz++) {
                int stride = Math.abs(dz) == r ? 1 : 2 * r;
                for (int dx = -r; dx <= r; dx += stride) {
                    long cx = baseCx + dx;
                    long cz = baseCz + dz;
                    TerrainEngine.Cell cell = this.cell((cx + 0.5) * 15360.0, (cz + 0.5) * 15360.0);
                    GlacialValley gv = cell.island.glacialValley();
                    if (gv == null) continue;
                    double midS = gv.length() * 0.55;
                    long wxLong = Math.round((gv.centerX(midS) - 6500.0) * this.scale);
                    long wzLong = Math.round((gv.centerZ(midS) - 10400.0) * this.scale);
                    if (wxLong <= -8000000L || wxLong >= 8000000L || wzLong <= -8000000L || wzLong >= 8000000L) continue;
                    int wx = (int) wxLong;
                    int wz = (int) wzLong;
                    double d2 = ((double) wx - originBlockX) * ((double) wx - originBlockX)
                        + ((double) wz - originBlockZ) * ((double) wz - originBlockZ);
                    if (d2 < bestDist2) {
                        bestDist2 = d2;
                        TerrainEngine.Column col = this.sample(wx, wz);
                        int wy = Math.max(col.height(), col.waterLevel() != NO_WATER ? col.waterLevel() : col.height());
                        best = new int[]{wx, wy, wz};
                    }
                }
            }
            if (best != null && bestDist2 < (r + 1) * 15360.0 * this.scale * ((r + 1) * 15360.0 * this.scale) * 0.25) {
                break;
            }
        }
        return best;
    }

    public int[] nearestVolcano(int originBlockX, int originBlockZ, int maxCellRadius, BooleanSupplier cancelled) {
        Objects.requireNonNull(cancelled, "cancelled");
        if (maxCellRadius >= 0 && !(this.settings.mountains() <= 0.05) && !(this.settings.option(WorldOption.VOLCANO_FREQUENCY) <= 0.001)) {
            double sx = originBlockX / this.scale + 6500.0;
            double sz = originBlockZ / this.scale + 10400.0;
            long baseCx = (long)Math.floor(sx / 15360.0);
            long baseCz = (long)Math.floor(sz / 15360.0);
            double bestDist2 = Double.POSITIVE_INFINITY;
            int[] best = null;

            for (int r = 0; r <= maxCellRadius; r++) {
                for (int dz = -r; dz <= r; dz++) {
                    int stride = Math.abs(dz) == r ? 1 : 2 * r;

                    for (int dx = -r; dx <= r; dx += stride) {
                        if (cancelled.getAsBoolean()) {
                            return null;
                        }

                        long cx = baseCx + dx;
                        long cz = baseCz + dz;
                        if (!this.cellOutsideHorizontalLimit(cx, cz)) {
                            Island isl = this.cell((cx + 0.5) * 15360.0, (cz + 0.5) * 15360.0).island;
                            Island.VolcanoSpec v = isl.volcano();
                            if (v != null) {
                                long wxLong = Math.round((v.worldX() - 6500.0) * this.scale);
                                long wzLong = Math.round((v.worldZ() - 10400.0) * this.scale);
                                if (wxLong > -8000000L && wxLong < 8000000L && wzLong > -8000000L && wzLong < 8000000L) {
                                    int wx = (int)wxLong;
                                    int wz = (int)wzLong;
                                    double ddx = (double)wx - originBlockX;
                                    double ddz = (double)wz - originBlockZ;
                                    double d2 = ddx * ddx + ddz * ddz;
                                    if (d2 < bestDist2) {
                                        bestDist2 = d2;
                                        int wy = this.sample(wx, wz).height();
                                        best = new int[]{wx, wy, wz, v.active() ? 1 : 0};
                                    }
                                }
                            }
                        }
                    }
                }

                if (best != null && bestDist2 < (r + 1) * 15360 * this.scale * ((r + 1) * 15360 * this.scale) * 0.25) {
                    break;
                }
            }

            return best;
        } else {
            return null;
        }
    }

    public int[] nearestRift(int originBlockX, int originBlockZ, int maxCellRadius) {
        return this.nearestRift(originBlockX, originBlockZ, maxCellRadius, () -> false);
    }

    public int[] nearestRift(int originBlockX, int originBlockZ, int maxCellRadius, BooleanSupplier cancelled) {
        Objects.requireNonNull(cancelled, "cancelled");
        if (maxCellRadius >= 0 && !(this.settings.mountains() <= 0.01)) {
            double sx = originBlockX / this.scale + 6500.0;
            double sz = originBlockZ / this.scale + 10400.0;
            long baseCx = (long)Math.floor(sx / 15360.0);
            long baseCz = (long)Math.floor(sz / 15360.0);
            double bestDist2 = Double.POSITIVE_INFINITY;
            int[] best = null;

            for (int r = 0; r <= maxCellRadius; r++) {
                for (int dz = -r; dz <= r; dz++) {
                    int stride = Math.abs(dz) == r ? 1 : 2 * r;

                    for (int dx = -r; dx <= r; dx += stride) {
                        if (cancelled.getAsBoolean()) {
                            return null;
                        }

                        long cx = baseCx + dx;
                        long cz = baseCz + dz;
                        if (!this.cellOutsideHorizontalLimit(cx, cz)) {
                            Island isl = this.cell((cx + 0.5) * 15360.0, (cz + 0.5) * 15360.0).island;
                            double[] pts = isl.riftWorldCenters();

                            for (int i = 0; i < pts.length; i += 2) {
                                long wxLong = Math.round((pts[i] - 6500.0) * this.scale);
                                long wzLong = Math.round((pts[i + 1] - 10400.0) * this.scale);
                                if (wxLong > -8000000L && wxLong < 8000000L && wzLong > -8000000L && wzLong < 8000000L) {
                                    int wx = (int)wxLong;
                                    int wz = (int)wzLong;
                                    double ddx = (double)wx - originBlockX;
                                    double ddz = (double)wz - originBlockZ;
                                    double d2 = ddx * ddx + ddz * ddz;
                                    if (d2 < bestDist2) {
                                        TerrainEngine.Column witness = this.sample(wx, wz);
                                        if (!this.groupedRelief || witness.height() > 63 && witness.waterLevel() <= witness.height()) {
                                            bestDist2 = d2;
                                            best = new int[]{wx, witness.height(), wz};
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                if (best != null) {
                    break;
                }
            }

            return best;
        } else {
            return null;
        }
    }

    private boolean cellOutsideHorizontalLimit(long cx, long cz) {
        double minX = ((cx - 0.25) * 15360.0 - 6500.0) * this.scale;
        double maxX = ((cx + 1.25) * 15360.0 - 6500.0) * this.scale;
        if (!(maxX <= -8000000.0) && !(minX >= 8000000.0)) {
            double minZ = ((cz - 0.25) * 15360.0 - 10400.0) * this.scale;
            double maxZ = ((cz + 1.25) * 15360.0 - 10400.0) * this.scale;
            return maxZ <= -8000000.0 || minZ >= 8000000.0;
        } else {
            return true;
        }
    }

    int surfaceHeight(int x, int z) {
        java.lang.ref.WeakReference<TerrainEngine.Cell> saved = this.lastCell.get();

        try {
            return this.sample(x, z).height();
        } finally {
            this.lastCell.set(saved);
        }
    }

    public int cachedHabitat(int gx, int gz) {
        int slot = (gx * 73856093 ^ gz * 19349663) & 4095;
        TerrainEngine.CachedHabitat entry = this.habitatCache.get(slot);
        if (entry != null && entry.gx == gx && entry.gz == gz) {
            return entry.wooded ? 1 : 0;
        } else {
            return -1;
        }
    }

    public void cacheHabitat(int gx, int gz, boolean wooded) {
        int slot = (gx * 73856093 ^ gz * 19349663) & 4095;
        this.habitatCache.set(slot, new TerrainEngine.CachedHabitat(gx, gz, wooded));
    }

    public WorldBounds bounds() {
        return this.bounds;
    }

    public TerrainSettings settings() {
        return this.settings;
    }

    public double tsingyLiftAt(int x, int z, TerrainEngine.Column column) {
        return column.biome() != BiomeKind.TSINGY_SPIRES
            ? 0.0
            : tsingySpireLift(this.seed, x, z, column.slope(), column.ecotone(), column.riverInfluence(), column.lakeInfluence());
    }

    public static double tsingySpireLift(long seed, int x, int z, double slope, double ecotone, double channelInfluence, double lakeInfluence) {
        double waterMask = (1.0 - TerrainNoise.smoother(0.08, 0.3, channelInfluence)) * (1.0 - TerrainNoise.smoother(0.06, 0.28, lakeInfluence));
        double slopeMask = 1.0 - TerrainNoise.smoother(0.22, 0.54, slope);
        double borderMask = 1.0 - TerrainNoise.smoother(0.16, 0.86, ecotone);
        double env = waterMask * slopeMask * borderMask;
        if (env <= 0.001) {
            return 0.0;
        }

        double wx = x + 22.0 * TerrainNoise.simplex(seed + 620L, x, z, 96.0);
        double wz = z + 22.0 * TerrainNoise.simplex(seed + 621L, x + 317.0, z - 193.0, 96.0);
        double canyonField = Math.abs(TerrainNoise.simplex(seed + 622L, wx, wz, 135.0));
        double canyonMask = TerrainNoise.smoother(0.17, 0.35, canyonField);
        double massifField = 0.5 + 0.5 * TerrainNoise.simplex(seed + 623L, wx, wz, 110.0);
        double massifMask = TerrainNoise.smoother(0.36, 0.66, massifField);
        double zone = massifMask * canyonMask;
        if (zone <= 0.001) {
            return 0.0;
        }

        double u = x * 0.82 - z * 0.57;
        double v = x * 0.57 + z * 0.82;
        double jointA = Math.abs(TerrainNoise.simplex(seed + 624L, u, v * 0.58, 40.0));
        double jointB = Math.abs(TerrainNoise.simplex(seed + 625L, u * 0.62, v, 36.0));
        double towerBody = TerrainNoise.smoother(0.08, 0.62, jointA) * TerrainNoise.smoother(0.08, 0.6, jointB);
        double flute = 0.5 + 0.5 * TerrainNoise.simplex(seed + 626L, u * 1.05, v * 0.9, 22.0);
        double pinnacle = towerBody * (0.6 + 0.4 * TerrainNoise.smoother(0.18, 0.86, flute));
        double heightVar = 0.68 + 0.48 * (0.5 + 0.5 * TerrainNoise.simplex(seed + 627L, x, z, 54.0));
        double apron = TerrainNoise.smoother(0.04, 0.34, zone) * TerrainNoise.smoother(0.04, 0.24, Math.min(jointA, jointB)) * 1.6;
        double rawLift = (apron + pinnacle * zone * heightVar * 25.0) * env;
        double ledge = 0.48 * Math.sin(rawLift * 0.82) * TerrainNoise.smoother(2.5, 6.5, rawLift) * (1.0 - TerrainNoise.smoother(16.0, 24.0, rawLift));
        return Math.max(0.0, rawLift - ledge);
    }

    public TerrainEngine.Column sample(int x, int z) {
        boolean horizon = HORIZON_FAST.get();
        int epoch = horizon ? this.horizonEpoch.get() : 0;
        if (horizon) {
            TerrainEngine.HorizonCachedColumn last = HORIZON_LAST.get();
            if (last != null && last.x() == x && last.z() == z && last.epoch() == epoch && last.engineRef().refersTo(this)) {
                return last.column();
            }
        }
        int h = (x * 0x9E3779B9) ^ (z * 0x85EBCA6B);
        int slot = (h ^ (h >>> 16)) & 0xFFFF;
        TerrainEngine.CachedColumn cached = this.columnCache.get(slot);
        if (cached != null && cached.x() == x && cached.z() == z) {
            return cached.column();
        }

        TerrainEngine.Column computed = this.computeColumn(x, z);
        if (horizon) {
            HORIZON_LAST.set(new TerrainEngine.HorizonCachedColumn(new java.lang.ref.WeakReference<>(this), epoch, x, z, computed));
        } else {
            this.columnCache.set(slot, new TerrainEngine.CachedColumn(x, z, computed));
        }
        return computed;
    }

    public BiomeKind surfaceBiome(int x, int z) {
        return this.surfaceBiome(x, z, this.sample(x, z));
    }

    public BiomeKind surfaceBiome(int x, int z, TerrainEngine.Column column) {
        BiomeKind woodland = this.woodlandAt(x, z, column);
        if (woodland != null) {
            return woodland;
        }
        if (this.regionalBiomes) {
            BiomeKind regional = RegionalBiomes.overlay(this, this.seed, x, z, column);
            if (regional != null) {
                return regional;
            }
        }
        return column.biome();
    }

    public BiomeKind woodlandAt(int x, int z) {
        return !this.alderCarr && !this.larchWoodland ? null : this.woodlandAt(x, z, this.sample(x, z));
    }

    public BiomeKind woodlandAt(int x, int z, TerrainEngine.Column column) {
        return WoodlandBiomes.core(this.woodlandWeights(x, z, column));
    }

    public Weights woodlandWeights(int x, int z, TerrainEngine.Column column) {
        return WoodlandBiomes.surfaceWeights(this.seed, x, z, column, this.alderCarr, this.larchWoodland);
    }

    public boolean nearSurf(int x, int z) {
        return this.inlandAt(x, z) <= 0.06 && this.nearOpenSea(x, z, 12, 8);
    }

    private boolean nearOpenSea(int x, int z, int reach, int diagonal) {
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                if (dx != 0 || dz != 0) {
                    int step = dx != 0 && dz != 0 ? diagonal : reach;
                    int px = x + dx * step;
                    int pz = z + dz * step;
                    if (this.submergedShelf(px, pz) && this.submergedShelf(px + dx * 16, pz + dz * 16)) {
                        return true;
                    }
                }
            }
        }

        return false;
    }

    private boolean submergedShelf(int x, int z) {
        double sx = x / this.scale + 6500.0;
        double sz = z / this.scale + 10400.0;
        Island island = this.cell(sx, sz).island;
        if (island.inlandAt(sx, sz) >= 0.0) {
            return false;
        }

        ReliefGrid grid = this.reliefGrid.get();
        grid.sample(island, sx, sz, this.scale);
        double bed = grid.height();
        return bed >= 63.0 ? false : bed < 54.0 || this.computeColumn(x, z, false).seaWater();
    }

    TerrainEngine.Column computeColumn(int x, int z) {
        return this.computeColumn(x, z, true);
    }

    private TerrainEngine.Column computeColumn(int x, int z, boolean classifyShore) {
        return this.computeColumn(x, z, classifyShore, classifyShore);
    }

    private TerrainEngine.Column computeColumn(int x, int z, boolean classifyShore, boolean refine) {
        double sampleX = x / this.scale + 6500.0;
        double sampleZ = z / this.scale + 10400.0;
        TerrainEngine.Cell cell = this.cell(sampleX, sampleZ);
        Island island = cell.island;
        ReliefGrid relief = this.reliefGrid.get();
        relief.sample(island, sampleX, sampleZ, this.scale);
        double raw = relief.height();
        double slope = relief.slope();
        Island.CoastalSample coastal = island.sampleCoastal(sampleX, sampleZ);
        double coastalDrop = coastal.drop();
        double inland = coastal.inland();
        double regionX = this.climateInWorldBlocks ? x * 0.5 + 6500.0 : sampleX;
        double regionZ = this.climateInWorldBlocks ? z * 0.5 + 10400.0 : sampleZ;
        double climateX = regionX
            + this.boundaryWarp
                * (
                    230.0 * TerrainNoise.simplex(this.seed + 513L, regionX, regionZ, 2600.0)
                        + 62.0 * TerrainNoise.simplex(this.seed + 514L, regionX, regionZ, 1090.0)
                );
        double climateZ = regionZ
            + this.boundaryWarp
                * (
                    196.0 * TerrainNoise.simplex(this.seed + 515L, regionX, regionZ, 2260.0)
                        + 56.0 * TerrainNoise.simplex(this.seed + 516L, regionX, regionZ, 970.0)
                );
        double tNoise = 0.9 * TerrainNoise.noise(this.seed + 500L, climateX, climateZ, 7800.0 * this.temperatureScale)
            + (this.regionalIdentity ? 0.24 : 0.19) * this.regionalVariation * TerrainNoise.noise(this.seed + 501L, climateX, climateZ, 2960.0 * this.temperatureScale);
        double hNoise = 0.91 * TerrainNoise.noise(this.seed + 505L, climateX, climateZ, 5600.0 * this.humidityScale)
            + (this.regionalIdentity ? 0.26 : 0.21) * this.regionalVariation * TerrainNoise.noise(this.seed + 506L, climateX, climateZ, 1920.0 * this.humidityScale);
        if (this.regionalIdentity) {
            tNoise = expandClimate(tNoise);
            hNoise = expandClimate(hNoise);
        }

        if (this.temperatureMode != 0) {
            double latWarp = 1800.0 * TerrainNoise.simplex(this.seed + 521L, x, z, 6400.0)
                + 520.0 * TerrainNoise.simplex(this.seed + 522L, x, z, 2100.0);
            double latTemp = switch (this.temperatureMode) {
                case 1 -> Math.sin(Math.PI * (z + latWarp) / this.temperatureBandLength);
                case 2 -> Math.tanh((z + latWarp) / (this.temperatureBandLength * 0.55));
                case 3 -> {
                    double radial = Math.hypot(x, z) + 1200.0 * TerrainNoise.simplex(this.seed + 521L, x, z, 5200.0);
                    yield TerrainNoise.lerp(
                        0.62,
                        -1.08,
                        TerrainNoise.smoother(this.temperatureBandLength * 0.18, this.temperatureBandLength * 1.40, radial)
                    );
                }
                default -> 0.0;
            };
            tNoise = latTemp * 0.88 + tNoise * 0.24;
        }

        double temperature = TerrainNoise.clamp(
            this.settings.temperature()
                + tNoise
                - 0.66 * this.cooling * TerrainNoise.smoother(95.0, 1550.0, raw),
            -1.5,
            1.5
        );
        double humidity = TerrainNoise.clamp(
            this.settings.humidity()
                + hNoise
                + 0.14 * this.continentality * (1.0 - TerrainNoise.smoother(63.0, 154.0, raw))
                - 0.095 * this.altitudeRain * TerrainNoise.smoother(310.0, 950.0, raw),
            -1.5,
            1.5
        );
        if (this.regionalClimate != null && raw > 63.0) {
            double moisture = this.regionalClimate.moisture(sampleX, sampleZ);
            humidity = TerrainNoise.clamp(humidity + moisture * this.moistureStrength * TerrainNoise.smoother(63.0, 88.0, raw), -1.5, 1.5);
        }

        int waterLevel = Integer.MIN_VALUE;
        double surface = raw;
        double channelInfluence = 0.0;
        double lakeInfluence = 0.0;
        double lakeShoreline = 0.0;
        double lakeFlora = 0.0;
        boolean lake = false;
        boolean river = false;
        int waterfallDrop = 0;
        double waterfallX = 0.0;
        double waterfallZ = 0.0;
        double hydraulicHead = -2.1474836E9F;
        TerrainEngine.Selection selected = TerrainEngine.Selection.NONE;
        TerrainEngine.UndergroundRiver underground = TerrainEngine.UndergroundRiver.NONE;
        Drainage localDrainage = null;
        BiomeKind biome;
        if (raw < 54.0) {
            waterLevel = 63;
            biome = this.choose(this.water, BiomeKind.OCEAN, climateX, climateZ, temperature, humidity, raw, slope).biome();
        } else {
            Drainage drainage = this.runoffOrCached(cell);
            localDrainage = drainage;
            LakeBasins.Sample basin = drainage != null
                ? this.lakes.sample(sampleX, sampleZ, raw, drainage.catchment(), drainage.lakes(), this::neighborLakes)
                : LakeBasins.drySample();
            Drainage.Channel channel = drainage != null
                ? drainage.channel(sampleX, sampleZ, raw, this.settings.riverReworkEnabled() && basin.influence() <= 0.0)
                : Drainage.NO_CHANNEL;
            if (this.settings.riverReworkEnabled()) {
                basin = RiverLakeContact.resolve(basin, channel, raw, this.settings.isV2OrLater(), this.settings.isV3OrLater());
            }

            channelInfluence = channel.influence();
            lakeInfluence = basin.influence();
            lakeShoreline = basin.shoreline();
            lakeFlora = basin.flora();
            double resolved = channel.water();
            int head = (int)Math.floor(resolved + 1.0E-8);
            int vault = head + (int)Math.floor(channel.caveCeiling());
            double regionalHumidity = humidity;
            humidity = terrainHumidity(humidity, slope, channelInfluence, lakeShoreline);
            double mountainUplift = island.mountainUplift(sampleX, sampleZ);
            selected = this.choose(
                this.land, BiomeKind.PLAINS, climateX, climateZ, temperature, TerrainNoise.lerp(regionalHumidity, humidity, 0.4), raw, slope, mountainUplift
            );
            biome = selected.biome();
            if (biome == BiomeKind.DESERT_OASIS && channelInfluence < 0.25 && lakeInfluence < 0.25 && raw > 67.0) {
                double oasisEnv = (1.0 - TerrainNoise.smoother(0.15, 0.88, selected.ecotone()))
                    * (1.0 - TerrainNoise.smoother(0.08, 0.25, channelInfluence))
                    * (1.0 - TerrainNoise.smoother(0.06, 0.25, lakeInfluence))
                    * (1.0 - TerrainNoise.smoother(0.22, 0.48, slope));
                double oasisPocket = 0.5 + 0.5 * TerrainNoise.simplex(this.seed + 601L, x, z, 52.0);
                double dip = TerrainNoise.smoother(0.56, 0.86, oasisPocket) * 7.5 * oasisEnv;
                surface -= dip;
                if (dip > 3.2 && slope < 0.32) {
                    int oasisWater = (int)Math.floor(raw - 3.0);
                    if (surface < oasisWater) {
                        waterLevel = oasisWater;
                        lake = true;
                        lakeFlora = Math.max(lakeFlora, 0.72);
                    }
                }
            } else if (biome == BiomeKind.BRYCE_HOODOOS && channelInfluence < 0.28 && lakeInfluence < 0.28) {
                double bryceEnv = (1.0 - TerrainNoise.smoother(0.15, 0.88, selected.ecotone()))
                    * (1.0 - TerrainNoise.smoother(0.08, 0.28, channelInfluence))
                    * (1.0 - TerrainNoise.smoother(0.06, 0.28, lakeInfluence))
                    * (1.0 - TerrainNoise.smoother(0.26, 0.62, slope));
                if (bryceEnv > 0.001) {
                    double cellRidge = Math.abs(TerrainNoise.simplex(this.seed + 611L, x, z, 28.0)) * 0.65
                        + Math.abs(TerrainNoise.simplex(this.seed + 612L, x, z, 13.5)) * 0.35;
                    double spire = Math.pow(TerrainNoise.smoother(0.32, 0.78, cellRidge), 1.65);
                    double terraced = spire - 0.035 * Math.sin(spire * 6.0 * Math.PI * 2.0) * TerrainNoise.smoother(0.08, 0.28, spire);
                    surface += Math.max(0.0, terraced) * 20.0 * bryceEnv;
                }
            } else if (biome == BiomeKind.TSINGY_SPIRES && channelInfluence < 0.3 && lakeInfluence < 0.28) {
                surface += tsingySpireLift(this.seed, x, z, slope, selected.ecotone(), channelInfluence, lakeInfluence);
            }

            if (this.duneHeight > 0.0 && selected.dryLandscape() > 0.0) {
                double oasisDamp = (biome == BiomeKind.DESERT_OASIS || biome == BiomeKind.SALT_DESERT)
                    ? TerrainNoise.smoother(0.18, 0.88, selected.ecotone())
                    : 1.0;
                double duneCover = selected.dryLandscape() * TerrainNoise.lerp(1.0, 0.42, selected.redSediments()) * oasisDamp;
                surface += this.dunes(sampleX, sampleZ)
                    * duneCover
                    * (1.0 - TerrainNoise.smooth(0.15, 0.55, slope))
                    * TerrainNoise.smooth(65.0, 93.0, raw)
                    * (1.0 - Math.max(channelInfluence, lakeInfluence));
            }

            Island.VolcanoSample preVs = island.volcano() != null ? island.sampleVolcano(sampleX, sampleZ) : Island.VolcanoSample.NONE;
            double coneShield = this.settings.isV4OrLater() && preVs.influence() > 0.35
                ? 1.0 - TerrainNoise.smoother(0.35, 0.72, preVs.influence())
                : 1.0;
            double landApron = TerrainNoise.smoother(54.0, 65.0, raw);
            double lakeCut = lakeInfluence == 0.0 ? 0.0 : raw - basin.bed();
            double riverCut = channel.carve() * (1.0 - basin.interiorBlend());
            if (coneShield < 1.0) {
                // Protect the upper volcanic cone and caldera rim from external river/lake incision so
                // a passing mountain-valley river can never slice the crater wall below caldera fluidY.
                riverCut *= coneShield;
                lakeCut *= coneShield;
                channelInfluence *= coneShield;
                lakeInfluence *= coneShield;
                lakeShoreline *= coneShield;
                lakeFlora *= coneShield;
            }
            surface -= landApron * Math.max(riverCut, lakeCut);
            if (coneShield < 1.0 && !preVs.inCaldera() && preVs.calderaMask() < 1.0 && raw > 63.0) {
                // If an external river/lake head exceeds a natural flank dip (raw < water), gently lift the
                // channel floor across the shield transition so water shoals cleanly to depth 0 before
                // coneShield reaches 0, preventing hanging vertical water walls.
                double dryLift = 0.0;
                if (channel.wet() && channel.influence() > 0.0 && surface < head + 1.2) {
                    dryLift = Math.max(dryLift, ((head + 1.2) - surface) * TerrainNoise.smoother(0.0, 0.35, channel.influence()));
                }
                if (basin.interior() && surface < basin.waterLevel() + 1.2) {
                    dryLift = Math.max(dryLift, ((basin.waterLevel() + 1.2) - surface) * TerrainNoise.smoother(0.0, 0.35, basin.influence()));
                }
                if (dryLift > 0.0) {
                    surface += landApron * (1.0 - coneShield) * (1.0 - preVs.calderaMask()) * dryLift;
                }
            }
            if (this.settings.isV3OrLater()
                && coneShield > 0.0
                && !basin.interior()
                && (!channel.wet() || surface >= head)
                && channel.waterfallDrop() <= 0
                && channel.caveCeiling() < 1.5
                && raw > 63.0
                && Double.isFinite(channel.bankFloor())
                && surface < channel.bankFloor()) {
                surface = TerrainNoise.lerp(surface, channel.bankFloor(), landApron * coneShield);
            }
            if (channel.caveCeiling() >= 1.5
                && (channel.caveDepth() > 0.0 || this.settings.isV3OrLater())
                && (!this.settings.isV4OrLater() || coneShield > 0.0)) {
                double roofThreshold = basin.interior() ? 5.5 : 3.5;
                if (this.settings.isV3OrLater()) {
                    // Use continuous hydraulic head (resolved) and gentle low-frequency lip jitter so a sloping
                    // valley wall never jumps across integer head boundaries or punches skylight holes in the roof.
                    // Skip simplex evaluation outside the portal transition band [4.5, 6.8] for zero hot-path overhead.
                    double carvedOverburden = surface - resolved;
                    int maxSafeVault = (int)Math.floor(surface - (basin.interior() ? 4.0 : 3.0));
                    int minTunnelVault = head + 2;
                    boolean hasCaveDepth = channel.caveDepth() > 0.0;
                    if (!hasCaveDepth && carvedOverburden >= 6.8) {
                        // Deep above dry tunnel fringe: neither tunnel nor open portal applies.
                    } else {
                        double lipJitter = carvedOverburden > 4.5 && carvedOverburden < 6.8
                            ? TerrainNoise.simplex(this.seed + 733L, x, z, 22.0) * 0.35
                            : 0.0;
                        if (hasCaveDepth && maxSafeVault >= minTunnelVault && carvedOverburden + lipJitter >= 5.5) {
                            if (!this.settings.isV4OrLater() || (coneShield > 0.25 && preVs.calderaMask() <= 0.0)) {
                                int clampedVault = Math.min(maxSafeVault, vault);
                                int bed = Math.min(head - 1, (int)Math.floor(resolved - channel.caveDepth()));
                                underground = new TerrainEngine.UndergroundRiver(bed, head, clampedVault, channel.waterfallDrop());
                                channelInfluence = 0.0;
                            }
                        } else if (!basin.interior()) {
                            // Once the cave roof thins below the minimum arched vault (< 5.5 blocks above water),
                            // open the channel cleanly to the invert across the wetted core and gently grade its
                            // immediate banks (d = 0.68..1.12) so no sharp vertical cutout walls or dry plugs appear.
                            double ceilingFade = TerrainNoise.smoother(1.5, 11.0, channel.caveCeiling());
                            double bankMask = (1.0 - TerrainNoise.smoother(0.72, 1.14, channel.distance())) * ceilingFade;
                            boolean wetCore = channel.wet() && hasCaveDepth;
                            double portalOpen = (wetCore
                                ? bankMask
                                : TerrainNoise.smoother(6.2, 2.2, carvedOverburden + lipJitter) * bankMask) * coneShield;
                            double bankRise = TerrainNoise.smoother(0.68, 1.12, channel.distance()) * 2.4;
                            double invert = resolved - channel.caveDepth() + bankRise;
                            surface = TerrainNoise.lerp(surface, Math.min(surface, invert), landApron * portalOpen);
                            if (wetCore && portalOpen > 0.0) {
                                double restored = portalOpen * (1.0 - TerrainNoise.smoother(0.85, 1.05, channel.distance()));
                                channelInfluence = Math.max(channelInfluence, restored);
                            }
                        }
                    }
                } else {
                    double lipJitter = TerrainNoise.simplex(this.seed + 733L, x, z, 9.5) * 1.65 + TerrainNoise.simplex(this.seed + 739L, x, z, 3.8) * 0.65;
                    double effectiveCover = surface - vault + lipJitter;
                    if (effectiveCover >= roofThreshold) {
                        int archLift = (int)Math.round(TerrainNoise.smoother(roofThreshold + 4.5, roofThreshold, effectiveCover) * 1.8);
                        int maxSafeVault = (int)Math.floor(surface - (basin.interior() ? 4.0 : 2.5));
                        int carvedVault = Math.min(maxSafeVault, vault + archLift);
                        if (carvedVault >= head + 2) {
                            int bed = Math.min(head - 1, (int)Math.floor(resolved - channel.caveDepth()));
                            underground = new TerrainEngine.UndergroundRiver(bed, head, carvedVault, channel.waterfallDrop());
                            channelInfluence = 0.0;
                        }
                    } else if (!basin.interior()) {
                        double openBlend = TerrainNoise.smoother(roofThreshold, roofThreshold - 7.0, effectiveCover);
                        double invert = resolved - Math.max(1.0, channel.caveDepth());
                        surface = TerrainNoise.lerp(surface, Math.min(surface, invert), landApron * openBlend);
                    }
                }
            }

            boolean allowExternalWater = !this.settings.isV4OrLater() || (coneShield > 0.0 && !preVs.inCaldera() && preVs.calderaMask() <= 0.05);
            if (allowExternalWater && basin.interior() && surface < basin.waterLevel() && raw > 63.0) {
                lake = true;
                waterLevel = basin.waterLevel();
                if (!(this.settings.isV4OrLater() && biome == BiomeKind.SALT_DESERT)) {
                    biome = this.choose(this.stream, biome, climateX, climateZ, temperature, humidity, raw, slope).biome();
                }
            } else if (allowExternalWater && channelInfluence > 0.0 && channel.wet() && surface < head && raw > 63.0) {
                waterLevel = head;
                hydraulicHead = resolved;
                river = true;
                if (head > 63) {
                    waterfallDrop = Math.min(channel.waterfallDrop(), waterLevel - (int)Math.floor(surface));
                }

                waterfallX = channel.waterfallX();
                waterfallZ = channel.waterfallZ();
                if (this.settings.isV3OrLater() && mountainUplift > 14.0 && head > 70 && waterfallDrop <= 0
                    && this.settings.rule(BiomeKind.ALPINE_VALLEY).weight() > 0.0) {
                    biome = BiomeKind.ALPINE_VALLEY;
                } else {
                    biome = waterfallDrop > 0 ? BiomeKind.RIVER : this.choose(this.stream, biome, climateX, climateZ, temperature, humidity, raw, slope).biome();
                }
            }

            RiverOxbow oxbow = drainage != null ? drainage.oxbowAt(sampleX, sampleZ) : null;
            if (oxbow != null
                && waterLevel == Integer.MIN_VALUE
                && !underground.present()
                && !basin.interior()
                && (!this.settings.isV4OrLater()
                    || (!preVs.inCaldera() && island.sampleVolcano(oxbow.x(), oxbow.z()).influence() <= 0.25))) {
                double distance = oxbow.distance(sampleX, sampleZ);
                if (distance < 3.75) {
                    surface = oxbow.bed(distance, surface);
                    double shore = 1.0 - TerrainNoise.smoother(0.15, 1.7, Math.abs(distance - 1.0));
                    lakeShoreline = Math.max(lakeShoreline, shore);
                    lakeInfluence = Math.max(lakeInfluence, 1.0 - TerrainNoise.smoother(0.9, 2.9, distance));
                    if (distance < 1.4 && surface < oxbow.water()) {
                        lake = true;
                        waterLevel = oxbow.water();
                        lakeFlora = Math.max(lakeFlora, shore * 0.83);
                        biome = this.choose(this.stream, biome, climateX, climateZ, temperature, humidity, raw, slope).biome();
                    }
                }
            }

            boolean emergedEstuarySpit = false;
            if (drainage != null
                && this.settings.oceanReworkEnabled()
                && this.settings.option(WorldOption.OCEAN_RELIEF) > 0.001
                && raw < 63.0
                && waterLevel == Integer.MIN_VALUE
                && !river
                && !lake
                && !underground.present()
                && lakeInfluence < 0.06) {
                double shaped = drainage.estuaries(sampleX, sampleZ, raw, surface, inland, slope, coastalDrop, channel);
                if (shaped != surface && preVs.influence() < 0.3) {
                    emergedEstuarySpit = shaped >= 63.0 && shaped > surface;
                    surface = shaped;
                }
            }

            Island.VolcanoSample vs = Island.VolcanoSample.NONE;
            if (surface < 63.0 && waterLevel == Integer.MIN_VALUE) {
                waterLevel = 63;
                biome = this.choose(this.water, BiomeKind.OCEAN, climateX, climateZ, temperature, humidity, raw, slope).biome();
            } else {
                vs = preVs;
                if (vs.influence() > 0.3) {
                    if (this.settings.rule(BiomeKind.VOLCANIC_CALDERA).weight() > 0.0) {
                        biome = BiomeKind.VOLCANIC_CALDERA;
                        if (this.settings.isV4OrLater()) {
                            double volcEco = 1.0 - TerrainNoise.smoother(0.30, 0.50, vs.influence());
                            selected = new TerrainEngine.Selection(
                                BiomeKind.VOLCANIC_CALDERA,
                                Math.max(selected.ecotone(), volcEco),
                                selected.dryLandscape(),
                                selected.redSediments()
                            );
                        }
                    }

                    if (vs.inCaldera() && !vs.active() && surface < vs.fluidY()) {
                        waterLevel = vs.fluidY();
                        lake = true;
                        river = false;
                    }
                }
            }

            if (classifyShore && waterLevel == Integer.MIN_VALUE && biome != BiomeKind.VOLCANIC_CALDERA) {
                double boundary = TerrainNoise.simplex(this.seed + 519L, climateX, climateZ, 380.0) * this.boundaryWarp;
                double shoreLimit = 65.6 + 1.4 * boundary;
                double shoreInlandMax = 0.022 + 0.008 * boundary;
                double coastSlope = slope;
                if (this.settings.isV4OrLater() && surface < 72.0 && inland <= 0.06) {
                    double cwx = sampleX * this.scale;
                    double cwz = sampleZ * this.scale;
                    double beachStyle = TerrainNoise.clamp(
                        0.5 + 0.36 * TerrainNoise.simplex(this.seed + 8811L, cwx, cwz, 560.0)
                            + 0.14 * TerrainNoise.simplex(this.seed + 8813L, cwx, cwz, 220.0),
                        0.0,
                        1.0
                    );
                    double coveRaw = TerrainNoise.simplex(this.seed + 8817L, cwx, cwz, 280.0);
                    double cove = TerrainNoise.smoother(0.24, 0.88, coveRaw);
                    shoreLimit = TerrainNoise.lerp(64.8, 67.6, beachStyle) + 1.1 * cove + 0.9 * boundary;
                    shoreInlandMax = TerrainNoise.lerp(0.015, 0.032, beachStyle) + 0.008 * cove + 0.005 * boundary;
                    coastSlope = slope * TerrainNoise.lerp(1.0, 0.45, Math.max(beachStyle, cove));
                }
                double summitLimit = this.peakThreshold + 126.0 * temperature + 61.0 * boundary;
                double cliffWarp = TerrainNoise.simplex(this.seed + 537L, climateX, climateZ, 96.0);
                double dropLimit = 29.0 + 6.5 * boundary + 3.8 * cliffWarp;
                double inlandMax = 0.048 + 0.013 * boundary + 0.007 * cliffWarp;
                if (coastalDrop >= dropLimit
                    && inland >= -0.004
                    && inland <= inlandMax
                    && mountainUplift < 68.0
                    && (surface >= 79.0 || inland >= 0.0 && slope >= 0.28 || inland >= 0.003 && surface >= 65.0 && slope >= 0.22)
                    && this.nearOpenSea(x, z, 56, 39)) {
                    double chalkPatch = TerrainNoise.simplex(this.seed + 533L, climateX, climateZ, 2100.0) + 0.16 * cliffWarp;
                    boolean chalkClimate = temperature > -0.35
                        && temperature < 0.5
                        && humidity > -0.1
                        && chalkPatch > 0.08
                        && mountainUplift < 26.0
                        && surface < 228.0;
                    if (chalkClimate && this.settings.rule(BiomeKind.WHITE_CLIFFS).weight() > 0.0) {
                        biome = BiomeKind.WHITE_CLIFFS;
                    } else if (this.settings.rule(BiomeKind.SEA_CLIFFS).weight() > 0.0) {
                        biome = BiomeKind.SEA_CLIFFS;
                    }
                } else if (surface < shoreLimit && inland <= shoreInlandMax && this.nearOpenSea(x, z, 24, 17)) {
                    biome = this.choose(this.coast, biome, climateX, climateZ, temperature, humidity, raw, coastSlope).biome();
                } else if (surface > summitLimit - 160.0 * TerrainNoise.smoother(0.51, 1.12, slope)) {
                    if (this.settings.isV3OrLater()
                        && mountainUplift > 85.0
                        && temperature > -0.45
                        && this.settings.rule(BiomeKind.ALPINE_CRAGS).weight() > 0.0) {
                        biome = BiomeKind.ALPINE_CRAGS;
                    } else {
                        biome = this.choose(this.peaks, biome, climateX, climateZ, temperature, humidity, surface, slope).biome();
                    }
                } else if (this.settings.isV3OrLater() && mountainUplift > 10.0) {
                    boolean alpineEligible = !(biome == BiomeKind.YOSEMITE_VALLEY && surface < 265.0)
                        && !(biome == BiomeKind.CHERRY_GROVE && surface < 235.0)
                        && biome != BiomeKind.DESERT
                        && biome != BiomeKind.DESERT_OASIS
                        && biome != BiomeKind.BADLANDS
                        && biome != BiomeKind.WOODED_BADLANDS
                        && biome != BiomeKind.BRYCE_HOODOOS
                        && biome != BiomeKind.TSINGY_SPIRES
                        && biome != BiomeKind.YELLOWSTONE_BASIN
                        && biome != BiomeKind.SALT_DESERT
                        && biome != BiomeKind.JUNGLE
                        && biome != BiomeKind.BAMBOO_JUNGLE
                        && biome != BiomeKind.SWAMP
                        && biome != BiomeKind.MANGROVE_SWAMP;
                    if (alpineEligible) {
                        double mountainValley = island.mountainValley(sampleX, sampleZ);
                        double zoneWarp = 58.0 * boundary + 26.0 * cliffWarp;
                        double effY = surface + zoneWarp;
                        if (mountainUplift > 110.0 && slope > 0.56 && effY > 235.0
                            && this.settings.rule(BiomeKind.ALPINE_CRAGS).weight() > 0.0) {
                            biome = BiomeKind.ALPINE_CRAGS;
                        } else if ((mountainValley > 0.16 || (channelInfluence > 0.16 && mountainUplift > 24.0))
                            && slope < 0.46
                            && surface < summitLimit - 55.0
                            && this.settings.rule(BiomeKind.ALPINE_VALLEY).weight() > 0.0) {
                            biome = BiomeKind.ALPINE_VALLEY;
                        } else if (mountainUplift > 82.0 && effY >= 315.0 && surface < summitLimit - 30.0) {
                            // Subalpine & alpine-tundra belt: spruce grove / snowy taiga below treeline,
                            // transitioning to treeless alpine tundra right before bare crags & snow peaks
                            if (effY >= 380.0 && this.regionalBiomes && this.settings.rule(BiomeKind.TUNDRA).weight() > 0.0) {
                                biome = BiomeKind.TUNDRA;
                            } else if (temperature < -0.18 && this.settings.rule(BiomeKind.SNOWY_TAIGA).weight() > 0.0) {
                                biome = BiomeKind.SNOWY_TAIGA;
                            } else if (this.settings.rule(BiomeKind.GROVE).weight() > 0.0) {
                                biome = BiomeKind.GROVE;
                            } else if (this.settings.rule(BiomeKind.TAIGA).weight() > 0.0) {
                                biome = BiomeKind.TAIGA;
                            }
                        } else if (mountainUplift > 68.0 && effY >= 215.0 && effY < 325.0) {
                            // Montane conifer belt: dense pine/spruce woodland wrapping mid-mountain flanks
                            if (humidity > 0.10 && this.settings.rule(BiomeKind.OLD_GROWTH_PINE_TAIGA).weight() > 0.0) {
                                biome = BiomeKind.OLD_GROWTH_PINE_TAIGA;
                            } else if (temperature < -0.05 && humidity < 0.05 && this.larchWoodland) {
                                biome = BiomeKind.LARCH_WOODLAND;
                            } else if (this.settings.rule(BiomeKind.TAIGA).weight() > 0.0) {
                                biome = BiomeKind.TAIGA;
                            }
                        } else if (mountainUplift > 58.0 && effY >= 162.0 && effY < 224.0 && slope < 0.56) {
                            // Upper foothill transition: keeps surrounding steppes/plains naturally climbing
                            // the lower foothills before gradually shifting into montane meadow/woodland.
                            boolean openLowland = biome == BiomeKind.PLAINS
                                || biome == BiomeKind.SAVANNA
                                || biome == BiomeKind.STEPPE
                                || biome == BiomeKind.PRAIRIE
                                || biome == BiomeKind.TALLGRASS_SAVANNA;
                            if (openLowland) {
                                if (humidity > 0.18 && this.settings.rule(BiomeKind.TAIGA).weight() > 0.0) {
                                    biome = BiomeKind.TAIGA;
                                } else if (this.settings.rule(BiomeKind.MEADOW).weight() > 0.0) {
                                    biome = BiomeKind.MEADOW;
                                }
                            }
                        }
                    }
                }
            }

            if (this.scenicDetail && waterLevel == Integer.MIN_VALUE && !underground.present() && mountainUplift > 56.0 && surface > 133.0 && inland > 0.04) {
                double wet = Math.max(lakeInfluence, lakeShoreline);
                double dry = TerrainNoise.smoother(0.62, 0.0, wet)
                    * TerrainNoise.smoother(0.12, 0.0, vs.influence())
                    * TerrainNoise.smoother(0.04, 0.084, inland)
                    * TerrainNoise.smoother(133.0, 259.0, surface);
                if (dry > 0.0 && drainage != null) {
                    dry *= drainage.scenicClearance(sampleX, sampleZ);
                }

                if (dry > 0.0) {
                    surface += dry * island.scenicShoulder(sampleX, sampleZ, mountainUplift);
                }
            }

            if (emergedEstuarySpit && waterLevel == Integer.MIN_VALUE) {
                biome = BiomeKind.BEACH;
            }

            // Yellowstone Geothermal Basin biome (v4+): warm volcanic thermal halos & upland geothermal valleys
            // with smooth organic boundary warp & continuous ecotone fade (matching all other StrataFront biomes!)
            if (this.settings.isV4OrLater()
                && this.settings.rule(BiomeKind.YELLOWSTONE_BASIN).weight() > 0.0
                && waterLevel == Integer.MIN_VALUE
                && !river
                && !lake
                && !underground.present()
                && biome != BiomeKind.VOLCANIC_CALDERA
                && biome != BiomeKind.SALT_DESERT
                && biome != BiomeKind.TSINGY_SPIRES
                && biome != BiomeKind.BRYCE_HOODOOS
                && biome != BiomeKind.WHITE_CLIFFS
                && biome != BiomeKind.SEA_CLIFFS
                && inland > 0.10
                && surface >= 74.0
                && surface <= 212.0
                && slope < 0.42
                && temperature > -0.48
                && temperature < 0.62
                && humidity > -0.44) {
                double haloWeight = vs.influence() > 0.04 && vs.influence() < 0.31
                    ? TerrainNoise.smoother(0.04, 0.14, vs.influence())
                        * (1.0 - TerrainNoise.smoother(0.22, 0.31, vs.influence()))
                        * (1.0 - TerrainNoise.smoother(182.0, 206.0, surface))
                        * (1.0 - TerrainNoise.smoother(0.20, 0.30, slope))
                    : 0.0;
                double coarseBasin = TerrainNoise.simplex(this.seed + 13001L, climateX, climateZ, 2300.0);
                if (haloWeight > 0.22 || coarseBasin > 0.20) {
                    double edgeWarp = TerrainNoise.simplex(this.seed + 13007L, x, z, 220.0) * 0.65
                        + TerrainNoise.simplex(this.seed + 13009L, x, z, 68.0) * 0.35;
                    double basinField = coarseBasin
                        + 0.24 * TerrainNoise.simplex(this.seed + 13003L, climateX, climateZ, 760.0)
                        + 0.07 * edgeWarp;
                    double fieldStrength = Math.max(
                        TerrainNoise.smoother(0.26, 0.44, haloWeight),
                        TerrainNoise.smoother(0.52, 0.62, basinField)
                    );
                    if (fieldStrength > 0.06) {
                        double elevFade = TerrainNoise.smoother(74.0 + 7.0 * edgeWarp, 92.0 + 7.0 * edgeWarp, surface)
                            * (1.0 - TerrainNoise.smoother(188.0 + 6.0 * edgeWarp, 210.0 + 6.0 * edgeWarp, surface));
                        double slopeFade = 1.0 - TerrainNoise.smoother(0.26 + 0.04 * edgeWarp, 0.42 + 0.04 * edgeWarp, slope);
                        double tempFade = TerrainNoise.smoother(-0.48, -0.34, temperature) * (1.0 - TerrainNoise.smoother(0.46, 0.62, temperature));
                        double humFade = TerrainNoise.smoother(-0.44 + 0.04 * edgeWarp, -0.18 + 0.04 * edgeWarp, humidity);
                        double ysStrength = fieldStrength * elevFade * slopeFade * tempFade * humFade;
                        if (ysStrength > 0.06) {
                            biome = BiomeKind.YELLOWSTONE_BASIN;
                            // Replace overwritten biome's stale ecotone with Yellowstone's true smooth border ecotone!
                            double ysEcotone = 1.0 - TerrainNoise.smoother(0.06, 0.36, ysStrength);
                            selected = new TerrainEngine.Selection(
                                BiomeKind.YELLOWSTONE_BASIN,
                                ysEcotone,
                                selected.dryLandscape(),
                                selected.redSediments()
                            );
                        }
                    }
                }
            }
        }

        boolean featurePinned = false;
        if (this.settings.isV4OrLater()) {
            NaturalWonders.Sample wonder = island.sampleWonder(sampleX, sampleZ, raw);
            if (wonder.present()) {
                featurePinned = true;
                surface = wonder.influence() >= 1.0
                    ? wonder.surfaceY()
                    : wonder.surfaceY() + (surface - raw) * (1.0 - wonder.influence());
                if (wonder.waterY() != NO_WATER) {
                    waterLevel = wonder.waterY();
                    lake = wonder.lake();
                    river = false;
                    waterfallDrop = 0;
                    underground = TerrainEngine.UndergroundRiver.NONE;
                    channelInfluence = 0.0;
                } else if (wonder.influence() >= 0.45) {
                    waterfallDrop = 0;
                    underground = TerrainEngine.UndergroundRiver.NONE;
                    channelInfluence = 0.0;
                    if (waterLevel != Integer.MIN_VALUE && surface < waterLevel + 0.6) {
                        double levee = TerrainNoise.smoother(0.45, 0.85, wonder.influence());
                        surface = Math.max(surface, TerrainNoise.lerp(surface, waterLevel + 1.05, levee));
                    }
                    if (wonder.influence() >= 0.85 || waterLevel == Integer.MIN_VALUE || surface >= waterLevel) {
                        waterLevel = Integer.MIN_VALUE;
                        lake = false;
                        river = false;
                    }
                }
            } else if (biome == BiomeKind.YELLOWSTONE_BASIN
                && !river
                && !lake
                && !underground.present()
                && channelInfluence < 0.04
                && lakeInfluence < 0.04
                && lakeShoreline < 0.04) {
                YellowstoneGeothermal.Sample ys = YellowstoneGeothermal.sample(
                    this.seed,
                    island,
                    localDrainage,
                    (bx, bz) -> this.isYellowstoneFieldAt(island, bx, bz),
                    this.scale,
                    x,
                    z,
                    surface,
                    slope
                );
                if (ys.present()) {
                    featurePinned = true;
                    surface = ys.surfaceY();
                    if (ys.waterY() != NO_WATER) {
                        waterLevel = ys.waterY();
                        lake = ys.lake();
                    }
                }
            } else if (canHostSaltLagoonRim(biome, temperature, humidity)
                && !river
                && !lake
                && !underground.present()
                && channelInfluence < 0.18
                && lakeInfluence < 0.22
                && lakeShoreline < 0.18) {
                SaltDesertLakes.Sample sl = SaltDesertLakes.sample(
                    this.seed,
                    island,
                    localDrainage,
                    (bx, bz) -> this.isSaltDesertFieldAt(island, bx, bz),
                    this.scale,
                    x,
                    z,
                    surface
                );
                if (sl.present()) {
                    featurePinned = true;
                    surface = sl.surfaceY();
                    if (sl.waterY() != NO_WATER || sl.influence() >= 0.99) {
                        biome = BiomeKind.SALT_DESERT;
                    }
                    if (sl.waterY() != NO_WATER) {
                        waterLevel = sl.waterY();
                        lake = sl.lake();
                    }
                }
            } else if (waterLevel == Integer.MIN_VALUE
                && !river
                && !lake
                && lakeInfluence < 0.05
                && lakeShoreline < 0.05
                && !underground.present()
                && surface >= 218.0
                && slope >= 0.12
                && slope <= 0.55
                && temperature < -0.34
                && island.sampleVolcano(sampleX, sampleZ).influence() < 0.06) {
                // Alpine glacier-tongue transverse crevasses & seracs (v4+, fast O(1) anisotropic field)
                if (island.macroMountainIncision(sampleX, sampleZ) > 0.32) {
                    double inc = island.mountainIncision(sampleX, sampleZ);
                    if (inc > 0.44) {
                        double mask = TerrainNoise.smoother(0.44, 0.60, inc)
                            * TerrainNoise.smoother(218.0, 250.0, surface)
                            * TerrainNoise.smoother(-0.34, -0.56, temperature)
                            * (1.0 - TerrainNoise.smoother(0.44, 0.55, slope));
                        if (mask > 0.02) {
                            double ridge = 1.0 - Math.abs(TerrainNoise.simplex(this.seed ^ 0x43524556L, x * 0.72, z * 0.24, 13.0));
                            double fiss = TerrainNoise.smoother(0.81, 0.96, ridge);
                            double serac = (1.0 - fiss) * TerrainNoise.smoother(0.18, 0.70, TerrainNoise.simplex(this.seed ^ 0x53455241L, x, z, 10.0));
                            surface += (-fiss * 6.5 + serac * 2.1) * mask;
                        }
                    }
                }
            }
        }

        int height = (int)Math.floor(TerrainNoise.clamp(surface, this.bounds.minY() + 4, this.bounds.maxY() - 32));
        double strataOffset = RockStrata.strataOffset(this.seed, x, z);
        double mineral = RockStrata.mineral(this.seed, x, z);
        double fold = RockStrata.fold(this.seed, x, z);
        double hardness = RockStrata.bedrockResistance(this.seed, surface, strataOffset, mineral, fold, this.resistanceThickness);
        double exposure = slope + 0.29 * (hardness - 0.57) + 0.23 * fold;
        double weatheredSlope = this.rockExposure * TerrainNoise.smoother(0.35, 0.95, exposure) * TerrainNoise.smoother(72.0, 102.0, surface);
        double deposition = Math.max(channelInfluence * 0.93, lakeShoreline)
            * (1.0 - TerrainNoise.smoother(0.12, 0.61, slope))
            * (0.77 + 0.23 * (1.0 - hardness));
        if (refine && this.spireSupport != null && biome == BiomeKind.TSINGY_SPIRES) {
            if (waterLevel == Integer.MIN_VALUE
                && !lake
                && !river
                && waterfallDrop <= 0
                && !underground.present()
                && tsingySpireLift(this.seed, x, z, slope, selected.ecotone(), channelInfluence, lakeInfluence) <= 0.001) {
                biome = this.spireSupport.resolve(x, z, this.naturalColumn);
            }
        } else if (refine
            && !featurePinned
            && this.regionalSupport != null
            && biome == selected.biome()
            && waterLevel == Integer.MIN_VALUE
            && height >= 73
            && height < this.peakThreshold
            && channelInfluence <= 0.15
            && lakeInfluence < 0.1
            && lakeShoreline < 0.1
            && coastalDrop < 0.1
            && !underground.present()
            && slope < 0.48
            && selected.ecotone() >= 0.37) {
            biome = this.regionalSupport.refine(x, z, biome, selected.ecotone(), this.provisionalColumn);
        }

        if (refine
            && !featurePinned
            && this.spireSupport != null
            && biome == BiomeKind.DESERT
            && waterLevel == Integer.MIN_VALUE
            && !river
            && !lake
            && !underground.present()
            && waterfallDrop <= 0
            && slope <= 0.39
            && height > 67
            && channelInfluence < 0.64
            && lakeShoreline > 0.35
            && lakeInfluence > 0.35
            && this.settings.rule(BiomeKind.DESERT_OASIS).weight() > 0.0
            && this.freshwaterFan(x, z, height)) {
            biome = BiomeKind.DESERT_OASIS;
        }

        return new TerrainEngine.Column(
            height,
            waterLevel,
            biome,
            temperature,
            humidity,
            slope,
            channelInfluence,
            lakeInfluence,
            lakeShoreline,
            lake,
            strataOffset,
            mineral,
            fold,
            waterfallDrop,
            waterfallX,
            waterfallZ,
            selected.ecotone(),
            selected.dryLandscape(),
            selected.redSediments(),
            weatheredSlope,
            deposition,
            lakeFlora,
            underground,
            river,
            hydraulicHead,
            coastalDrop
        );
    }

    private boolean freshwaterFan(int x, int z, int height) {
        int first = Integer.MIN_VALUE;
        int previous = Integer.MIN_VALUE;

        for (int i = 0; i < 8; i++) {
            TerrainEngine.Column c = this.naturalColumn.at(x + FAN_X[i], z + FAN_Z[i]);
            int w = c.waterLevel();
            if (!c.lake() || c.river() || w <= c.height() || w > height || w < height - 4) {
                w = Integer.MIN_VALUE;
            }

            if (i == 0) {
                first = w;
            }

            if (w != Integer.MIN_VALUE && (w == previous || i == 7 && w == first)) {
                return true;
            }

            previous = w;
        }

        return false;
    }

    private static double terrainHumidity(double base, double slope, double riverInfluence, double lakeShoreline) {
        double water = Math.max(riverInfluence * 0.87, lakeShoreline);
        double wetlands = TerrainNoise.smoother(0.0, 0.87, water) * (1.0 - 0.74 * TerrainNoise.smoother(0.08, 0.62, slope));
        return TerrainNoise.clamp(base + 0.28 * wetlands, -1.5, 1.5);
    }

    static double bedrockResistance(long seed, double x, double y, double z) {
        return RockStrata.bedrockResistance(seed, x, y, z, 38.0);
    }

    public double bedrockResistanceAt(int x, int y, int z) {
        return RockStrata.bedrockResistance(this.seed, x, y, z, this.resistanceThickness);
    }

    public double strataThickness() {
        return this.strataThickness;
    }

    public Contact rockContactAt(int x, int y, int z, TerrainEngine.Column column) {
        return !this.waterWindTraces
            ? Contact.NONE
            : RockStrata.contactLens(this.seed, x, y, z, column.strataOffset(), column.mineral(), column.fold(), this.strataThickness);
    }

    public double capLedgeRecessAt(int x, int y, int z, TerrainEngine.Column column) {
        return !this.waterWindTraces
            ? 0.0
            : RockStrata.capLedgeRecess(this.seed, x, y, z, column.strataOffset(), column.mineral(), column.fold(), this.strataThickness);
    }

    double regionalStrataLevel(double x, double z, double y) {
        return RockStrata.foldedLevel(y, RockStrata.strataOffset(this.seed, x, z), RockStrata.mineral(this.seed, x, z), RockStrata.fold(this.seed, x, z));
    }

    public static double deepslateBoundary(TerrainEngine.Column column) {
        return -12.0 + column.mineral() * 9.0 + column.fold() * 6.0;
    }

    public double deepslateBoundaryFor(TerrainEngine.Column column) {
        return this.deepslateY + column.mineral() * 9.0 + column.fold() * 6.0;
    }

    public Rock rock(int x, int y, int z, TerrainEngine.Column column) {
        long grainSeed = this.seed ^ y * -2960836687051489901L;
        boolean v4Blend = this.settings.isV4OrLater() && this.settings.waterWindTracesEnabled();
        double boundary = this.deepslateBoundaryFor(column);
        if (v4Blend) {
            boundary += 3.5 * TerrainNoise.simplex(this.seed ^ 0x44454550L, x * 0.85, z * 0.85, 22.0);
        }
        if (y < boundary + 6.0) {
            if (y < boundary - 7.0) {
                return Rock.DEEPSLATE;
            }

            if (TerrainNoise.unit(TerrainNoise.hash(grainSeed, x, z)) < TerrainNoise.clamp((boundary + 6.0 - y) / 13.0, 0.0, 1.0)) {
                return Rock.DEEPSLATE;
            }
        }

        double folded = RockStrata.foldedLevel(y, column.strataOffset(), column.mineral(), column.fold());
        if (v4Blend) {
            // Subtle 3D layer undulation so horizontal/dipping rock strata never form razor-flat planes in caves & cliffs
            folded += 2.2 * TerrainNoise.simplex(this.seed ^ 0x53545241L, x + y * 0.45, z - y * 0.35, 16.0);
        }
        int stratum = (int)Math.floor(folded / this.strataThickness);
        double position = folded - stratum * this.strataThickness;
        double minBand = v4Blend ? 4.2 : 2.5;
        double transitionWidth = Math.min(this.strataThickness * 0.46, minBand + 7.0 * Math.abs(column.mineral()));
        if (position < transitionWidth || position > this.strataThickness - transitionWidth) {
            double distance = Math.min(position, this.strataThickness - position);
            if (TerrainNoise.unit(TerrainNoise.hash(grainSeed, x, z)) < 0.5 * (1.0 - distance / transitionWidth)) {
                stratum += position < this.strataThickness * 0.5 ? -1 : 1;
            }
        }

        int depth = column.height() - y;
        if (column.dryLandscape() > 0.04 && column.temperature() > 0.25 && depth < 75 && y > 45) {
            double sediment = TerrainNoise.smoother(0.04, 0.88, column.dryLandscape())
                * (1.0 - TerrainNoise.smoother(16.0, 51.0 + 24.0 * column.deposition(), depth));
            double localChance = sediment + 0.28 * column.fold() * (1.0 - sediment) * sediment;
            double grain = TerrainNoise.unit(TerrainNoise.hash(grainSeed, x, z));
            if (grain < localChance) {
                int band = Math.floorMod(stratum, 5);
                double redNoise = 0.5 + 0.5 * TerrainNoise.simplex(this.seed ^ 13729360L, x * 0.5 + y * 0.25, z * 0.5 - y * 0.2, 28.0);
                boolean red = redNoise < column.redSediments();
                if (red) {
                    return band == 0 ? Rock.RED_SANDSTONE : Rock.TERRACOTTA;
                }

                return band == 2 && column.mineral() > 0.2 ? Rock.RED_SANDSTONE : Rock.SANDSTONE;
            }
        }

        Rock matrix = RockStrata.stratumRock(this.seed, stratum);
        if (matrix == Rock.COBBLESTONE && column.slope() < 0.45 && column.mineral() < 0.2) {
            matrix = Rock.STONE;
        }

        double lens = column.mineral() * 0.77 + column.fold() * 0.29 - Math.abs(position - 19.0) * 0.014;
        if (lens > 0.26 && (matrix == Rock.DIORITE || matrix == Rock.ANDESITE || matrix == Rock.STONE)) {
            double inclusion = TerrainNoise.unit(TerrainNoise.hash(grainSeed, x, z));
            if (inclusion < TerrainNoise.smooth(0.26, 0.6, lens) * 0.67) {
                return matrix == Rock.DIORITE ? Rock.CALCITE : Rock.TUFF;
            }
        }

        return matrix == Rock.STONE && y > column.height() - 7 && column.slope() > 0.65 && TerrainNoise.unit(TerrainNoise.hash(grainSeed, x, z)) < 0.21
            ? Rock.COBBLESTONE
            : matrix;
    }

    private List<TerrainEngine.Candidate> candidates(TerrainEngine.Climate[] climates) {
        List<TerrainEngine.Candidate> available = new ArrayList<>(climates.length);

        for (TerrainEngine.Climate climate : climates) {
            TerrainSettings.BiomeRule rule = this.settings.rule(climate.biome());
            if (rule.weight() > 0.0) {
                long patchSeed = TerrainNoise.mix(this.seed + 210L + climate.biome().ordinal() * 131L);
                double minStretch = 1.0 / climate.wavelength();
                double inverseX = 1.0 / (Math.max(minStretch, rule.stretchX()) * climate.wavelength() * this.patchScale);
                double inverseZ = 1.0 / (Math.max(minStretch, rule.stretchZ()) * climate.wavelength() * this.patchScale);
                available.add(
                    new TerrainEngine.Candidate(
                        climate.biome(),
                        climate.temperature() + rule.temperature(),
                        climate.humidity() + rule.humidity(),
                        climate.bias() + 0.24 * Math.log(rule.weight()),
                        patchSeed,
                        inverseX,
                        inverseZ
                    )
                );
            }
        }

        return List.copyOf(available);
    }

    private TerrainEngine.Selection choose(
        List<TerrainEngine.Candidate> candidates, BiomeKind fallback, double x, double z, double temperature, double humidity, double height, double slope
    ) {
        return this.choose(candidates, fallback, x, z, temperature, humidity, height, slope, 0.0);
    }

    private TerrainEngine.Selection choose(
        List<TerrainEngine.Candidate> candidates,
        BiomeKind fallback,
        double x,
        double z,
        double temperature,
        double humidity,
        double height,
        double slope,
        double mountainUplift
    ) {
        if (candidates.size() == 1) {
            BiomeKind biome = candidates.getFirst().biome();

            return switch (biome) {
                case DESERT -> new TerrainEngine.Selection(biome, 0.0, 1.0, 0.0);
                case BADLANDS, WOODED_BADLANDS -> new TerrainEngine.Selection(biome, 0.0, 1.0, 1.0);
                default -> new TerrainEngine.Selection(biome, 0.0, 0.0, 0.0);
            };
        } else {
            BiomeKind best = fallback;
            TerrainEngine.Candidate firstClimate = null;
            TerrainEngine.Candidate secondClimate = null;
            boolean terrestrial = candidates == this.land;
            double bestScore = Double.NEGATIVE_INFINITY;
            double secondScore = Double.NEGATIVE_INFINITY;
            double otherScore = Double.NEGATIVE_INFINITY;
            double desertScore = Double.NEGATIVE_INFINITY;
            double badlandsScore = Double.NEGATIVE_INFINITY;
            double patchBase = (terrestrial ? (this.regionalIdentity ? 0.128 : 0.115) : 0.14) * this.patchWeight;

            for (TerrainEngine.Candidate candidate : candidates) {
                double heat = temperature - candidate.temperature();
                double wet = humidity - candidate.humidity();
                double habitat = habitat(candidate.biome(), height, slope, mountainUplift, this.regionalIdentity, this.settings.isV4OrLater());
                double climateFit = terrestrial
                    ? (1.0 - 0.82 * TerrainNoise.smoother(0.24, 0.68, Math.abs(heat)) * Math.min(1.0, this.heatWeight))
                        * (1.0 - 0.6 * TerrainNoise.smoother(0.32, 0.86, Math.abs(wet)) * Math.min(1.0, this.wetWeight))
                    : 1.0;
                double maxPatch = Math.abs(patchBase * climateFit);
                double limitPenalty = terrestrial
                    ? this.climateLimit(candidate.biome(), heat, wet)
                    : (this.settings.isV4OrLater() && candidate.biome() == BiomeKind.FROZEN_OCEAN
                        ? this.climateLimit(candidate.biome(), heat, wet)
                        : 0.0);
                double baseScore = candidate.bias()
                    + habitat * this.habitatWeight
                    - 1.16 * this.heatWeight * climateDistance(heat)
                    - this.wetWeight * climateDistance(wet)
                    - limitPenalty;
                double upperBound = baseScore + maxPatch;
                BiomeKind kind = candidate.biome();
                boolean isDesertGroup = kind == BiomeKind.DESERT || (this.settings.isV4OrLater() && kind == BiomeKind.SALT_DESERT);
                if (!(upperBound <= secondScore)
                    || (
                        isDesertGroup
                            ? !(upperBound <= desertScore)
                            : (
                                kind != BiomeKind.BADLANDS && kind != BiomeKind.WOODED_BADLANDS && kind != BiomeKind.BRYCE_HOODOOS
                                    ? !(upperBound <= otherScore)
                                    : !(upperBound <= badlandsScore)
                            )
                    )) {
                    double field = TerrainNoise.noise(candidate.patchSeed(), x * candidate.inverseX(), z * candidate.inverseZ(), terrestrial ? 1.65 : 1.0);
                    double patchPreference = field * patchBase * climateFit;
                    double score = baseScore + patchPreference;
                    switch (kind) {
                        case DESERT:
                            desertScore = Math.max(desertScore, score);
                            break;
                        case SALT_DESERT:
                            if (this.settings.isV4OrLater()) {
                                desertScore = Math.max(desertScore, score);
                            } else {
                                otherScore = Math.max(otherScore, score);
                            }
                            break;
                        case BADLANDS:
                        case WOODED_BADLANDS:
                        case BRYCE_HOODOOS:
                            badlandsScore = Math.max(badlandsScore, score);
                            break;
                        default:
                            otherScore = Math.max(otherScore, score);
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
            }

            double margin = secondScore == Double.NEGATIVE_INFINITY ? Double.POSITIVE_INFINITY : bestScore - secondScore;
            double mixWidth = (0.065 + 0.035 * this.boundaryWarp) * (1.0 - 0.4 * TerrainNoise.smoother(0.26, 0.8, slope));
            if (firstClimate != null && secondClimate != null) {
                double climateGap = Math.hypot(firstClimate.temperature() - secondClimate.temperature(), firstClimate.humidity() - secondClimate.humidity());
                double gapFloor = this.settings.isV4OrLater() ? 0.68 : 0.45;
                mixWidth *= TerrainNoise.lerp(1.0, gapFloor, TerrainNoise.smoother(0.22, 0.9, climateGap));
            }

            if (terrestrial) {
                mixWidth *= this.transitionWidth;
            }

            double ecotone = 1.0 - TerrainNoise.smoother(0.0, mixWidth, margin);
            double dryScore = Math.max(desertScore, badlandsScore);
            if (dryScore == Double.NEGATIVE_INFINITY) {
                return new TerrainEngine.Selection(best, ecotone, 0.0, 0.0);
            }

            double dryLandscape = TerrainNoise.smoother(-mixWidth, mixWidth, dryScore - otherScore);
            double redSediments = TerrainNoise.smoother(-mixWidth, mixWidth, badlandsScore - desertScore);
            return new TerrainEngine.Selection(best, ecotone, dryLandscape, redSediments);
        }
    }

    private double climateLimit(BiomeKind biome, double heat, double wet) {
        double warm = Math.min(2.0, this.heatWeight);
        double moisture = Math.min(2.0, this.wetWeight);

        return switch (biome) {
            case DESERT, BADLANDS, WOODED_BADLANDS, BRYCE_HOODOOS, DESERT_OASIS -> warm * 0.45 * TerrainNoise.smoother(0.22, 0.52, -heat)
                + moisture * 0.55 * TerrainNoise.smoother(0.19, 0.49, wet);
            case SALT_DESERT -> warm * 0.52 * TerrainNoise.smoother(0.16, 0.42, -heat)
                + moisture * 0.56 * TerrainNoise.smoother(0.14, 0.38, wet);
            case TAIGA, OLD_GROWTH_PINE_TAIGA, SHIELD -> warm * 0.56 * TerrainNoise.smoother(0.13, 0.33, heat);
            case SNOWY_TAIGA, SNOWY_PLAINS, GROVE -> warm * 0.68 * TerrainNoise.smoother(0.13, 0.35, heat);
            case FROZEN_OCEAN -> warm * 0.68 * TerrainNoise.smoother(0.20, 0.42, heat);
            case JUNGLE, BAMBOO_JUNGLE, TSINGY_SPIRES, MANGROVE_SWAMP -> warm * 0.58 * TerrainNoise.smoother(0.17, 0.43, -heat)
                + moisture * 0.53 * TerrainNoise.smoother(0.19, 0.49, -wet);
            case SWAMP -> moisture * 0.42 * TerrainNoise.smoother(0.18, 0.45, -wet);
            default -> 0.0;
        };
    }

    private static double expandClimate(double value) {
        double c = TerrainNoise.clamp(value, -1.5, 1.5);
        return c * (1.13 - 0.05 * c * c);
    }

    private static double climateDistance(double difference) {
        double magnitude = Math.abs(difference);
        return magnitude <= 4.0 ? magnitude * magnitude : 16.0 + 8.0 * Math.log1p(magnitude - 4.0);
    }

    private static double habitat(BiomeKind biome, double height, double slope, double mountainUplift, boolean regionalIdentity, boolean v4) {
        return switch (biome) {
            case DESERT -> -0.33 * TerrainNoise.smooth(190.0, 335.0, height) - 0.24 * TerrainNoise.smooth(0.19, 0.56, slope);
            case SALT_DESERT -> -0.40 * TerrainNoise.smooth(140.0, 250.0, height) - 0.34 * TerrainNoise.smooth(0.20, 0.52, slope);
            case BADLANDS, WOODED_BADLANDS, BRYCE_HOODOOS -> 0.2 * TerrainNoise.smooth(90.0, 260.0, height);
            default -> 0.0;
            case SHIELD -> 0.14 * TerrainNoise.smooth(80.0, 220.0, height) - 0.2 * TerrainNoise.smooth(0.32, 0.72, slope);
            case GROVE -> -0.43 + 0.55 * TerrainNoise.smooth(113.0, 281.0, height);
            case DESERT_OASIS -> -0.35 * TerrainNoise.smooth(150.0, 260.0, height) - 0.65 * TerrainNoise.smooth(0.08, 0.32, slope);
            case TSINGY_SPIRES -> 0.14 * TerrainNoise.smooth(68.0, 125.0, height) * (1.0 - TerrainNoise.smooth(155.0, 235.0, height))
                - 0.54 * TerrainNoise.smooth(0.24, 0.58, slope);
            case MANGROVE_SWAMP, SWAMP -> 0.04 - 0.82 * TerrainNoise.smooth(71.0, 155.0, height) - 0.7 * TerrainNoise.smooth(0.03, 0.33, slope);
            case PLAINS -> (regionalIdentity ? 0.05 : 0.08) - 0.53 * TerrainNoise.smooth(0.11, 0.46, slope) - 0.4 * TerrainNoise.smooth(210.0, 470.0, height);
            case MEADOW -> (regionalIdentity ? -0.06 : -0.1) + 0.22 * TerrainNoise.smooth(108.0, 310.0, height) - 0.33 * TerrainNoise.smooth(0.18, 0.55, slope);
            case CHERRY_GROVE -> {
                double inMountains = TerrainNoise.smoother(20.0, 72.0, mountainUplift);
                double elevation = TerrainNoise.smooth(135.0, 225.0, height) * (1.0 - TerrainNoise.smooth(420.0, 560.0, height));
                double gentleRelief = 1.0 - TerrainNoise.smooth(0.2, 0.5, slope);
                yield -0.62 + 0.92 * inMountains * elevation * gentleRelief - 0.36 * TerrainNoise.smooth(0.4, 0.78, slope);
            }
            case YOSEMITE_VALLEY -> -0.18 + 0.38 * TerrainNoise.smooth(115.0, 290.0, height) - 0.15 * TerrainNoise.smooth(0.65, 1.25, slope);
            case DEEP_OCEAN, DEEP_COLD_OCEAN -> 0.78 * (1.0 - TerrainNoise.smooth(0.0, 46.0, height)) - 0.44;
            case FROZEN_OCEAN -> v4
                ? Math.max(0.0, 0.78 * (1.0 - TerrainNoise.smooth(0.0, 46.0, height)) - 0.44)
                : 0.03;
            case STONY_SHORE -> 0.49 * TerrainNoise.smooth(0.02, 0.15, slope);
        };
    }

    static double duneBands(long seed, double u, double v) {
        double warp = 121.0 * TerrainNoise.simplex(seed + 803L, u * 0.63, v, 574.0) + 29.0 * TerrainNoise.simplex(seed + 804L, u, v * 0.81, 182.0);
        return (u + warp) / 83.0;
    }

    private double dunes(double x, double z) {
        double u = x * 0.831 - z * 0.556;
        double v = x * 0.556 + z * 0.831;
        double exposure = TerrainNoise.simplex(this.seed + 805L, x, z, 782.0);
        double bands = duneBands(this.seed, u, v);
        double fraction = bands - Math.floor(bands);
        double windward = 0.73 + 0.12 * exposure;
        double crest = fraction < windward ? TerrainNoise.smoother(0.0, windward, fraction) : 1.0 - TerrainNoise.smoother(windward, 1.0, fraction);
        double relief = this.duneHeight * TerrainNoise.lerp(0.12, 1.0, TerrainNoise.smoother(-0.47, 0.66, exposure));
        double ripple = TerrainNoise.simplex(this.seed + 806L, u, v * 0.38, 48.0) * 0.094;
        return (crest - 0.47 + ripple) * relief;
    }

    List<TerrainEngine.UndergroundSource> undergroundSourcesIn(int minX, int minZ, int maxX, int maxZ) {
        double sMinX = minX / this.scale + 6500.0;
        double sMaxX = maxX / this.scale + 6500.0;
        double sMinZ = minZ / this.scale + 10400.0;
        double sMaxZ = maxZ / this.scale + 10400.0;
        int span = this.groupedRelief ? 30720 : 15360;
        int cMinX = (int)Math.floor(sMinX / span);
        int cMaxX = (int)Math.floor(sMaxX / span);
        int cMinZ = (int)Math.floor(sMinZ / span);
        int cMaxZ = (int)Math.floor(sMaxZ / span);
        List<TerrainEngine.UndergroundSource> result = List.of();

        for (int cz = cMinZ; cz <= cMaxZ; cz++) {
            for (int cx = cMinX; cx <= cMaxX; cx++) {
                TerrainEngine.Cell cell = this.cell((double)cx * span + 7680.0, (double)cz * span + 7680.0);
                Drainage drainage = this.runoff(cell);
                Island island = drainage.catchment();

                for (Drainage.SourcePoint src : drainage.undergroundSources()) {
                    int wx = (int)Math.round((island.originX + src.x() - 6500.0) * this.scale);
                    int wz = (int)Math.round((island.originZ + src.z() - 10400.0) * this.scale);
                    if (wx >= minX && wx < maxX && wz >= minZ && wz < maxZ) {
                        if (result.isEmpty()) {
                            result = new ArrayList<>(2);
                        }

                        result.add(new TerrainEngine.UndergroundSource(wx, wz, src.waterY(), src.dirX(), src.dirZ()));
                    }
                }
            }
        }

        return result;
    }

    /**
     * Smoothly levels sloped river water caps only within 1-3 blocks of an actual wet lake at the same or higher
     * water level, instead of flattening entire downhill reaches across a large lake's dry outer apron.
     */
    public double riverLakeMouthBlend(int x, int z, int waterLevel) {
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                if (dx == 0 && dz == 0) {
                    continue;
                }
                TerrainEngine.Column n = this.sample(x + dx, z + dz);
                if (n.lake() && n.waterLevel() >= waterLevel) {
                    return (dx == 0 || dz == 0) ? 1.0 : 0.85;
                }
            }
        }
        for (int d : new int[]{-2, 2}) {
            if (isLakeAtLeast(x + d, z, waterLevel) || isLakeAtLeast(x, z + d, waterLevel)) {
                return 0.55;
            }
        }
        for (int d : new int[]{-3, 3}) {
            if (isLakeAtLeast(x + d, z, waterLevel) || isLakeAtLeast(x, z + d, waterLevel)) {
                return 0.22;
            }
        }
        return 0.0;
    }

    private boolean isLakeAtLeast(int x, int z, int waterLevel) {
        TerrainEngine.Column n = this.sample(x, z);
        return n.lake() && n.waterLevel() >= waterLevel;
    }

    private LakeBasins.LakeIndex neighborLakes(int x, int z) {
        Drainage d = this.runoffOrCached(this.cell((x + 0.5) * 15360.0, (z + 0.5) * 15360.0));
        return d != null ? d.lakes() : LakeBasins.emptyIndex();
    }

    private static int rootTile(int tile) {
        return Math.floorDiv(tile, 2) * 2;
    }

    private Drainage runoffOrCached(TerrainEngine.Cell local) {
        TerrainEngine.Cell owner = local.province == null ? local : local.province.root;
        if (HORIZON_FAST.get()) {
            return owner.drainage;
        }
        return this.promoteDrainage(owner);
    }

    private Drainage runoff(TerrainEngine.Cell local) {
        TerrainEngine.Cell owner = local.province == null ? local : local.province.root;
        return this.promoteDrainage(owner);
    }

    private Drainage promoteDrainage(TerrainEngine.Cell owner) {
        Drainage existing = owner.drainage;
        if (existing != null) {
            return existing;
        }
        owner.inFlight.incrementAndGet();
        Drainage built;
        try {
            built = owner.drainage(this.settings, this.lakes, this.orographicMoisture);
            owner.lastUsed = this.cellClock.incrementAndGet();
            owner.lastUsedNanos = System.nanoTime();
        } finally {
            owner.inFlight.decrementAndGet();
        }
        int rx = this.groupedRelief ? rootTile(owner.island.cellX) : owner.island.cellX;
        int rz = this.groupedRelief ? rootTile(owner.island.cellZ) : owner.island.cellZ;
        long keepId = (long) rx << 32 | rz & 4294967295L;
        this.enforceDynamicCellCaps(keepId, false);
        return built;
    }

    private void enforceDynamicCellCaps(long keepId, boolean horizonOnly) {
        double heapRatio = heapUsageRatio();
        int baseHeavyCap = this.groupedRelief ? 8 : 32;
        int heavyCap = heapRatio >= HARD_HEAP_RATIO ? 2 : (heapRatio >= SOFT_HEAP_RATIO ? Math.min(baseHeavyCap, 4) : baseHeavyCap);
        int lightCap = heapRatio >= HARD_HEAP_RATIO ? 12 : (heapRatio >= SOFT_HEAP_RATIO ? 32 : (heapRatio >= 0.70 ? 96 : 192));
        this.enforceCellCaps(keepId, heavyCap, lightCap, horizonOnly, false);
    }

    private TerrainEngine.Cell cell(double x, double z) {
        return this.cell(x, z, true);
    }

    private TerrainEngine.Cell cell(double x, double z, boolean ensureWonders) {
        int cellX = (int)Math.floor(x / 15360.0);
        int cellZ = (int)Math.floor(z / 15360.0);
        java.lang.ref.WeakReference<TerrainEngine.Cell> previousRef = this.lastCell.get();
        TerrainEngine.Cell previous = previousRef == null ? null : previousRef.get();
        if (previous != null && previous.island.cellX == cellX && previous.island.cellZ == cellZ) {
            TerrainEngine.Cell prevOwner = previous.province == null ? previous : previous.province.root;
            if (!prevOwner.evicted) {
                long now = System.nanoTime();
                if (now - prevOwner.lastUsedNanos > 5_000_000_000L) {
                    prevOwner.lastUsed = this.cellClock.incrementAndGet();
                    prevOwner.lastUsedNanos = now;
                }
                return previous;
            }
        }

        int rx = this.groupedRelief ? rootTile(cellX) : cellX;
        int rz = this.groupedRelief ? rootTile(cellZ) : cellZ;
        long id = (long)rx << 32 | rz & 4294967295L;
        TerrainEngine.Cell owner = this.cells.get(id);
        if (owner == null) {
            this.maybeTrimOnPressure();
            owner = this.cells
                .computeIfAbsent(
                    id,
                    key -> {
                        TerrainEngine.Cell created = this.groupedRelief
                            ? (new TerrainEngine.Province(this.seed, rx, rz, this.settings, this.bounds)).root
                            : new TerrainEngine.Cell(new Island(this.seed, rx, rz, this.settings, this.bounds), null);
                        created.lastUsed = this.cellClock.incrementAndGet();
                        created.lastUsedNanos = System.nanoTime();
                        return created;
                    }
                );
            this.enforceDynamicCellCaps(id, HORIZON_FAST.get());
        }

        owner.lastUsed = this.cellClock.incrementAndGet();
        owner.lastUsedNanos = System.nanoTime();
        TerrainEngine.Cell local = owner.province == null ? owner : owner.province.tile(cellX, cellZ);
        if (ensureWonders) {
            if (this.settings.isV4OrLater()) {
                local.island.ensureWonders(this.settings, this.wonderSurveyContext);
            }
            this.lastCell.set(new java.lang.ref.WeakReference<>(local));
        }
        return local;
    }

    private void enforceCellCaps(long keepId, int heavyCap, int lightCap, boolean horizonOnly, boolean pressureTrim) {
        int heavyCount = 0;
        int lightCount = 0;
        for (TerrainEngine.Cell c : this.cells.values()) {
            if (c.drainage != null) {
                heavyCount++;
            } else {
                lightCount++;
            }
        }
        int maxLightEvicts = pressureTrim ? Integer.MAX_VALUE : 32;
        int evicted = 0;
        int retries = 0;
        while (lightCount > lightCap && evicted < maxLightEvicts && retries < 16) {
            int res = this.evictLeastRecentlyUsedCell(keepId, false);
            if (res < 0) {
                break;
            }
            if (res > 0) {
                lightCount--;
                evicted++;
            } else {
                retries++;
            }
        }
        if (!horizonOnly) {
            int maxHeavyEvicts = pressureTrim ? Integer.MAX_VALUE : 16;
            evicted = 0;
            retries = 0;
            while (heavyCount > heavyCap && evicted < maxHeavyEvicts && retries < 16) {
                int res = this.evictLeastRecentlyUsedCell(keepId, true);
                if (res < 0) {
                    break;
                }
                if (res > 0) {
                    heavyCount--;
                    evicted++;
                } else {
                    retries++;
                }
            }
        }
    }

    private int evictLeastRecentlyUsedCell(long keepId, boolean heavyOnly) {
        Long victimKey = null;
        TerrainEngine.Cell victimCell = null;
        long oldestStamp = Long.MAX_VALUE;

        for (Entry<Long, TerrainEngine.Cell> entry : this.cells.entrySet()) {
            if (entry.getKey() != keepId) {
                TerrainEngine.Cell candidate = entry.getValue();
                if (candidate.inFlight.get() > 0) {
                    continue;
                }
                boolean isHeavy = candidate.drainage != null;
                if (isHeavy != heavyOnly) {
                    continue;
                }
                long stamp = candidate.lastUsed;
                if (stamp < oldestStamp) {
                    oldestStamp = stamp;
                    victimKey = entry.getKey();
                    victimCell = candidate;
                }
            }
        }

        if (victimKey == null || victimCell == null) {
            return -1;
        }
        if (victimCell.inFlight.get() > 0) {
            return 0;
        }
        if (this.cells.remove(victimKey, victimCell)) {
            victimCell.evicted = true;
            return 1;
        }
        return 0;
    }

    public int cachedCellCount() {
        return this.cells.size();
    }

    public int cachedDrainageCount() {
        int count = 0;
        for (TerrainEngine.Cell c : this.cells.values()) {
            if (c.drainage != null) {
                count++;
            }
        }
        return count;
    }

    /** Registers a callback (e.g. clearing tree/tent static caches) invoked during live memory-pressure trims. */
    public static void setPressureCleanupHook(java.util.function.Consumer<Boolean> hook) {
        pressureCleanupHook = hook;
    }

    /** Current JVM heap utilization ratio in {@code [0, 1]}, or {@code 0.0} when max heap is unbounded. */
    public static double heapUsageRatio() {
        java.lang.management.MemoryUsage usage = java.lang.management.ManagementFactory.getMemoryMXBean().getHeapMemoryUsage();
        long max = usage.getMax();
        return max > 0L ? (double)usage.getUsed() / (double)max : 0.0;
    }

    private void maybeTrimOnPressure() {
        long now = System.nanoTime();
        long prev = LAST_GLOBAL_PRESSURE_CHECK_NANOS.get();
        if (now - prev < PRESSURE_CHECK_NANOS || !LAST_GLOBAL_PRESSURE_CHECK_NANOS.compareAndSet(prev, now)) {
            return;
        }
        double ratio = heapUsageRatio();
        if (ratio >= SOFT_HEAP_RATIO) {
            boolean hard = ratio >= HARD_HEAP_RATIO;
            trimAllCaches(hard, true);
            java.util.function.Consumer<Boolean> hook = pressureCleanupHook;
            if (hook != null) {
                hook.accept(hard);
            }
        }
    }

    /** Periodic maintenance for long-running Chunky/C2ME/Voxy world generation sessions without stopping the server. */
    public static void maintainAllCaches() {
        double ratio = heapUsageRatio();
        if (ratio >= SOFT_HEAP_RATIO) {
            boolean hard = ratio >= HARD_HEAP_RATIO;
            trimAllCaches(hard, true);
            java.util.function.Consumer<Boolean> hook = pressureCleanupHook;
            if (hook != null) {
                hook.accept(hard);
            }
        } else {
            trimAllCaches(false, false);
        }
    }

    private static void trimAllCaches(boolean aggressive, boolean pressure) {
        java.util.List<TerrainEngine> snapshot;
        synchronized (LIVE_ENGINES) {
            snapshot = new java.util.ArrayList<>(LIVE_ENGINES.keySet());
        }
        for (TerrainEngine engine : snapshot) {
            engine.trimCaches(aggressive, pressure);
        }
    }

    /** Trims idle provinces and periodically clears secondary caches so multi-hour pregen runs do not retain peak RAM. */
    public void trimCaches(boolean aggressive, boolean pressure) {
        if (!this.trimming.compareAndSet(false, true)) {
            return;
        }
        try {
            long now = System.nanoTime();
            boolean duePeriodic = !pressure && (now - this.lastFullTrimNanos.get() >= PERIODIC_FULL_TRIM_NANOS);
            if (!pressure && !duePeriodic && (now - this.lastTrimNanos.get() < TRIM_INTERVAL_NANOS)) {
                return;
            }
            this.lastTrimNanos.set(now);

            int keepMin = aggressive ? 2 : (pressure ? 4 : 2);
            if (pressure) {
                int lightKeep = aggressive ? 8 : 24;
                this.enforceCellCaps(Long.MIN_VALUE, keepMin, lightKeep, false, true);
            } else {
                // Idle eviction: drop provinces unused for >= 90s while keeping at least 2 most recent active.
                int idleRetries = 0;
                while (this.cells.size() > keepMin && idleRetries < 16) {
                    Long victimKey = null;
                    TerrainEngine.Cell victimCell = null;
                    long oldestNanos = Long.MAX_VALUE;
                    for (Entry<Long, TerrainEngine.Cell> entry : this.cells.entrySet()) {
                        TerrainEngine.Cell candidate = entry.getValue();
                        if (candidate.inFlight.get() > 0) {
                            continue;
                        }
                        long stamp = candidate.lastUsedNanos;
                        if (stamp < oldestNanos) {
                            oldestNanos = stamp;
                            victimKey = entry.getKey();
                            victimCell = candidate;
                        }
                    }
                    if (victimKey != null && victimCell != null && now - oldestNanos >= CELL_IDLE_EVICT_NANOS) {
                        if (victimCell.inFlight.get() == 0 && this.cells.remove(victimKey, victimCell)) {
                            victimCell.evicted = true;
                        } else {
                            idleRetries++;
                        }
                    } else {
                        break;
                    }
                }
            }

            if (pressure || duePeriodic) {
                this.lastFullTrimNanos.set(now);
                this.clearSecondaryCaches(aggressive);
            }
        } finally {
            this.trimming.set(false);
        }
    }

    private static void clearCellErosionTiles(TerrainEngine.Cell cell) {
        if (cell == null) {
            return;
        }
        if (cell.province != null) {
            for (int i = 0; i < TerrainEngine.Province.COUNT; i++) {
                TerrainEngine.Cell tile = cell.province.tiles.get(i);
                if (tile != null) {
                    tile.island.clearErosionTiles();
                }
            }
        } else {
            cell.island.clearErosionTiles();
        }
    }

    private void clearSecondaryCaches(boolean clearColumns) {
        if (clearColumns) {
            this.horizonEpoch.incrementAndGet();
            for (int i = 0; i < this.columnCache.length(); i++) {
                this.columnCache.set(i, null);
            }
            for (TerrainEngine.Cell c : this.cells.values()) {
                clearCellErosionTiles(c);
            }
        }
        for (int i = 0; i < this.habitatCache.length(); i++) {
            this.habitatCache.set(i, null);
        }
        if (this.regionCache != null) {
            for (int i = 0; i < this.regionCache.length(); i++) {
                this.regionCache.set(i, 0L);
            }
        }
        if (this.regionRawCache != null) {
            for (int i = 0; i < this.regionRawCache.length(); i++) {
                this.regionRawCache.set(i, 0L);
            }
        }
        if (this.microgeomorphology != null) {
            this.microgeomorphology.clearCaches();
        }
        if (this.regionalClimate != null) {
            this.regionalClimate.clearCaches();
        }
        if (this.entrances != null) {
            this.entrances.clearCaches();
        }
        if (this.caves != null) {
            this.caves.clearCaches();
        }
        YellowstoneGeothermal.clearCaches();
        SaltDesertLakes.clearCaches();
        MountainWaterfalls.clearCaches();
        if (this.spireSupport != null) {
            this.spireSupport.clearCaches();
        }
    }

    /** Clears all cached cells, columns, habitats, sub-system caches, and calling-thread scratch references (e.g. on world exit). */
    public void clearCaches() {
        for (TerrainEngine.Cell c : this.cells.values()) {
            c.evicted = true;
            clearCellErosionTiles(c);
        }
        this.cells.clear();
        this.clearSecondaryCaches(true);
        this.lastCell.remove();
        this.reliefGrid.remove();
        HORIZON_LAST.remove();
    }

    /** Releases caches for all live engines when a server stops to minimize cross-world heap retention. */
    public static void clearAllCaches() {
        java.util.List<TerrainEngine> snapshot;
        synchronized (LIVE_ENGINES) {
            snapshot = new java.util.ArrayList<>(LIVE_ENGINES.keySet());
            LIVE_ENGINES.clear();
        }
        for (TerrainEngine engine : snapshot) {
            engine.clearCaches();
        }
    }

    private record CachedColumn(int x, int z, TerrainEngine.Column column) {
    }

    private record HorizonCachedColumn(java.lang.ref.WeakReference<TerrainEngine> engineRef, int epoch, int x, int z, TerrainEngine.Column column) {
    }

    private record CachedHabitat(int gx, int gz, boolean wooded) {
    }

    private record Candidate(BiomeKind biome, double temperature, double humidity, double bias, long patchSeed, double inverseX, double inverseZ) {
    }

    private static final class Cell {
        private final Island island;
        private volatile Drainage drainage;
        private volatile long lastUsed;
        private volatile long lastUsedNanos = System.nanoTime();
        private volatile boolean evicted;
        private final AtomicInteger inFlight = new AtomicInteger();
        private final TerrainEngine.Province province;

        private Cell(Island island, TerrainEngine.Province province) {
            this.island = island;
            this.province = province;
        }

        private Drainage drainage(TerrainSettings settings, LakeBasins lakes, DoubleBinaryOperator orographicMoisture) {
            Drainage present = this.drainage;
            if (present == null) {
                synchronized (this) {
                    present = this.drainage;
                    if (present == null) {
                        present = new Drainage(this.island, settings, lakes, orographicMoisture);
                        this.drainage = present;
                    }
                }
            }

            return present;
        }
    }

    private record Climate(BiomeKind biome, double temperature, double humidity, double wavelength, double bias) {
    }

    public record Column(
        int height,
        int waterLevel,
        BiomeKind biome,
        double temperature,
        double humidity,
        double slope,
        double riverInfluence,
        double lakeInfluence,
        double lakeShoreline,
        boolean lake,
        double strataOffset,
        double mineral,
        double fold,
        int waterfallDrop,
        double waterfallX,
        double waterfallZ,
        double ecotone,
        double dryLandscape,
        double redSediments,
        double weatheredSlope,
        double deposition,
        double lakeFlora,
        TerrainEngine.UndergroundRiver underground,
        boolean river,
        double hydraulicHead,
        double coastalDrop
    ) {
        public boolean seaWater() {
            return this.waterLevel == 63 && this.height < 63 && !this.lake && !this.river;
        }

        public boolean waterfall() {
            return this.waterfallDrop > 0;
        }

        /**
         * Returns a surface-blended view of this column adopting the donor's biome and transition scalars
         * while preserving this column's exact physical elevation, water, slope, geology, and cave/river state.
         */
        public Column withSurfaceDonor(Column donor) {
            if (donor == null || donor == this) {
                return this;
            }
            return new Column(
                this.height,
                this.waterLevel,
                donor.biome,
                this.temperature,
                this.humidity,
                this.slope,
                this.riverInfluence,
                this.lakeInfluence,
                this.lakeShoreline,
                this.lake,
                this.strataOffset,
                this.mineral,
                this.fold,
                this.waterfallDrop,
                this.waterfallX,
                this.waterfallZ,
                Math.max(this.ecotone, donor.ecotone),
                donor.dryLandscape,
                donor.redSediments,
                this.weatheredSlope,
                this.deposition,
                this.lakeFlora,
                this.underground,
                this.river,
                this.hydraulicHead,
                this.coastalDrop
            );
        }
    }

    public enum GeologicalProvince {
        ALPINE_GRANITE,
        DOLOMITE_LIMESTONE,
        RED_OROGEN,
        BASALT_SHIELD,
        SLATE_HIGHLANDS;
    }

    private static final class Province {
        private static final int SIDE = 2;
        private static final int COUNT = 4;
        private final AtomicReferenceArray<TerrainEngine.Cell> tiles = new AtomicReferenceArray<>(4);
        private final long seed;
        private final TerrainSettings settings;
        private final WorldBounds bounds;
        private final TerrainEngine.Cell root;

        Province(long seed, int x, int z, TerrainSettings settings, WorldBounds bounds) {
            this.seed = seed;
            this.settings = settings;
            this.bounds = bounds;
            this.root = new TerrainEngine.Cell(new Island(seed, x, z, settings, bounds, this::siblingHeight), this);
            this.tiles.set(0, this.root);
        }

        private double siblingHeight(double x, double z) {
            int tileX = (int)Math.floor(x / 15360.0);
            int tileZ = (int)Math.floor(z / 15360.0);
            // Island shares this callback between macro height() (Drainage/Climate) and detailedHeight() (ReliefGrid);
            // must keep macro height() here so Drainage never triggers AlpineErosionTiles on sibling quadrants
            // (and profileCellBlend==0 within 120 units of tile edges, keeping ReliefGrid boundary stencils identical).
            return this.tile(tileX, tileZ).island.height(x, z);
        }

        TerrainEngine.Cell tile(int tileX, int tileZ) {
            int ix = tileX - this.root.island.cellX;
            int iz = tileZ - this.root.island.cellZ;
            if (ix >= 0 && ix < 2 && iz >= 0 && iz < 2) {
                int slot = iz * 2 + ix;
                TerrainEngine.Cell result = this.tiles.get(slot);
                if (result != null) {
                    return result;
                }

                synchronized (this.tiles) {
                    result = this.tiles.get(slot);
                    if (result == null) {
                        result = new TerrainEngine.Cell(new Island(this.seed, tileX, tileZ, this.settings, this.bounds), this);
                        this.tiles.set(slot, result);
                    }

                    return result;
                }
            } else {
                throw new IllegalArgumentException("Outside province");
            }
        }
    }

    private record Selection(BiomeKind biome, double ecotone, double dryLandscape, double redSediments) {
        private static final TerrainEngine.Selection NONE = new TerrainEngine.Selection(BiomeKind.OCEAN, 0.0, 0.0, 0.0);
    }

    public record UndergroundRiver(int bed, int water, int ceiling, int waterfallDrop) {
        static final TerrainEngine.UndergroundRiver NONE = new TerrainEngine.UndergroundRiver(Integer.MIN_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE, 0);

        public boolean present() {
            return this.ceiling > this.water;
        }
    }

    record UndergroundSource(int x, int z, int waterY, double dirX, double dirZ) {
    }
}
