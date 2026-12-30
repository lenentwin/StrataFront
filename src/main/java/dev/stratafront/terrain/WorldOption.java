package dev.stratafront.terrain;

import java.util.Locale;

public enum WorldOption {
    VERTICAL_SCALE(1.0),
    COAST_SHELF_WIDTH(1.0),
    COAST_ROUGHNESS(1.0),
    COAST_APRON(1.0),
    COASTAL_PLATEAU_MAX(50.0),
    COASTAL_FORMATION_FREQUENCY(1.25),
    COASTAL_FORMATION_HEIGHT(1.35),
    LOWLAND_WAVE_SCALE(1.0),
    LOWLAND_BROAD_WEIGHT(1.0),
    LOWLAND_ROLL_WEIGHT(1.0),
    LOWLAND_FLOOR(81.0),
    RIDGE_SECTIONS(1.0),
    RIDGE_COUNT_MIN(2.0),
    RIDGE_COUNT_MAX(3.0),
    RIDGE_GAP_WIDTH(500.0),
    RIDGE_GAP_DEPTH(1.0),
    MASSIF_VARIATION(1.0),
    CLIFF_FREQUENCY(0.55),
    CLIFF_HEIGHT(92.0),
    SHELF_SIZE(1.0),
    SHELF_HEIGHT(48.0),
    SHELF_FREQUENCY(0.63),
    GORGE_DEPTH(83.0),
    GORGE_WIDTH(1.0),
    ROCK_EXPOSURE(1.0),
    SPUR_STRENGTH(1.0),
    RIVER_MIN_WIDTH(5.0),
    RIVER_MEAN_WIDTH(0.58),
    RIVER_MIN_DEPTH(2.0),
    RIVER_MEAN_DEPTH(0.5),
    RIVER_MIN_LENGTH(10000.0),
    RIVER_MAX_LENGTH(0.0),
    RIVER_MAX_GRADE(0.42),
    RIVER_INCISION(42.0),
    RIVER_FLOODPLAIN(1.85),
    RIVER_ASYMMETRY(0.57),
    RIVER_TERRACES(0.55),
    FALL_CHANCE(0.85),
    FALL_MIN_DROP(6.0),
    FALL_MAX_DROP(110.0),
    FALL_POOL_DEPTH(1.4),
    CASCADE_MIN_DROP(3.0),
    FALL_SLOT_WIDTH(16.0),
    LAKE_BAYS(1.0),
    LAKE_ISLANDS(1.0),
    LAKE_SHAPE(1.0),
    LAKE_SHELF(1.0),
    LAKE_BOTTOM_RELIEF(1.0),
    FOREST_PATCH_SCALE(1.0),
    FOREST_EDGE_WIDTH(1.0),
    FOREST_AGE_POWER(1.0),
    FOREST_OLD_SHARE(1.0),
    FOREST_GAPS(1.0),
    WILLOW_SHORE_REACH(1.0),
    MEADOW_FLOWERS(1.0),
    CATTAIL_SHARE(1.0),
    LOTUS_SHARE(1.0),
    SUBMERGED_GREENS(1.0),
    REED_HEIGHT(3.0),
    TEMPERATURE_NOISE_SCALE(1.0),
    HUMIDITY_NOISE_SCALE(1.0),
    ALTITUDE_COOLING(1.0),
    ALTITUDE_RAIN(1.0),
    CONTINENTALITY(1.0),
    OROGRAPHIC_MOISTURE(0.0),
    BIOME_PATCH_SCALE(1.0),
    BIOME_PATCH_WEIGHT(1.0),
    BIOME_HABITAT_WEIGHT(1.0),
    BIOME_TEMPERATURE_WEIGHT(1.0),
    BIOME_HUMIDITY_WEIGHT(1.0),
    BIOME_PEAK_THRESHOLD(535.0),
    VERTICAL_BIOMES(0.0),
    CAVE_RIVER_CHANCE(0.92),
    CAVE_RIVER_ROOF(28.0),
    CAVE_RIVER_AIR(22.0),
    CAVE_RIVER_WIDTH(46.0),
    CAVE_RIVER_PROTECTION(1.35),
    CAVE_POCKETS(0.65),
    CAVE_MOSS(0.42),
    CAVE_LICHEN(0.19),
    CAVE_DRIPSTONE(0.38),
    CAVE_WETNESS(1.0),
    DEEPSLATE_Y(-12.0, true),
    SNOW_LINE_Y(545.0, true),
    STRATA_THICKNESS(38.0),
    HIGH_ORE_CHANCE(1.0),
    HIGH_ORE_MIN_Y(192.0, true),
    FAULT_CHANCE(1.0),
    FAULT_MIN_Y(-512.0, true),
    FAULT_MAX_Y(320.0, true),
    KARST_DENSITY(1.15),
    KARST_SIZE(1.65),
    KARST_MIN_Y(-64.0, true),
    KARST_MAX_Y(260.0, true),
    CHAMBER_SCALE(1.55),
    CHAMBER_CHANCE(0.36),
    CHAMBER_MIN_Y(-64.0, true),
    CHAMBER_MAX_Y(320.0, true),
    CAVE_WATER_LAKE_CHANCE(0.56),
    VADOSE_SHAFT_SCALE(1.5),
    VADOSE_SHAFT_CHANCE(0.44),
    VADOSE_SHAFT_MIN_Y(-64.0, true),
    VADOSE_SHAFT_MAX_Y(280.0, true),
    SEA_CAVE_SCALE(1.25),
    SEA_CAVE_CHANCE(0.32),
    SEA_CAVE_MIN_Y(56.0, true),
    SEA_CAVE_MAX_Y(88.0, true),
    KARST_ENTRANCE_CHANCE(0.42),
    MOUNTAIN_CAVE_SCALE(1.55),
    MOUNTAIN_CAVE_CHANCE(0.8),
    MOUNTAIN_CAVE_MIN_Y(80.0, true),
    MOUNTAIN_CAVE_MAX_Y(1620.0, true),
    MOUNTAIN_CAVE_PORTAL_SCALE(1.25),
    GLACIAL_CAVE_SCALE(1.5),
    GLACIAL_CAVE_CHANCE(0.72),
    GLACIAL_CAVE_MIN_Y(200.0, true),
    GLACIAL_CAVE_MAX_Y(1680.0, true),
    GLACIAL_CAVE_PORTAL_SCALE(1.25),
    LAVA_LAKE_CHANCE(0.38),
    LAVA_LAKE_MIN_Y(-512.0, true),
    LAVA_LAKE_MAX_Y(12.0, true),
    LAVA_TUBE_SCALE(1.3),
    LAVA_TUBE_CHANCE(0.9),
    LAVA_TUBE_MIN_Y(-64.0, true),
    LAVA_TUBE_MAX_Y(64.0, true),
    MANTLE_CAVERN_SCALE(1.5),
    MANTLE_CAVERN_CHANCE(0.34),
    MANTLE_MIN_Y(-512.0, true),
    MANTLE_MAX_Y(-16.0, true),
    MANTLE_LAVA_DEPTH(6.0),
    CAVE_VINES(1.0),
    CAVE_ICICLES(1.0),
    HYDRO_SURVEY_STEPS(12.0),
    HYDRO_SMOOTH_PASSES(2.0),
    TERRAIN_DETAIL(1.0),
    HYDRO_GRID_SPACING(128.0),
    VOLCANO_FREQUENCY(0.55),
    OCEAN_RELIEF(1.0),
    FJORD_FREQUENCY(0.0),
    SPAWN_CUSTOM(0.0),
    SPAWN_X(0.0, true),
    SPAWN_Z(0.0, true),
    SCENIC_DETAIL(0.0),
    ALPINE_SHALLOWS(0.0),
    EDGE_CROWNS(0.0),
    WATERFALL_STRATA(0.0),
    TREE_SILHOUETTES(0.0),
    WOODLAND_MIX(0.0),
    WOODLAND_BIOMES(0.0),
    NATURAL_MEADOWS(0.0),
    DRY_HOLLOWS(0.0),
    JUNGLE_SOIL(0.0),
    JUNGLE_FERNS(0.0),
    LOCAL_BOULDERS(0.0),
    SPRINGS_ENABLED(0.0),
    SPRINGS_FREQUENCY(1.0),
    SPRINGS_SCALE(1.0),
    GULLIES_ENABLED(0.0),
    GULLIES_FREQUENCY(1.0),
    GULLIES_SCALE(1.0),
    DRY_STREAMS_ENABLED(0.0),
    DRY_STREAMS_FREQUENCY(1.0),
    DRY_STREAMS_SCALE(1.0),
    WATER_WIND_TRACES(0.0),
    REGIONAL_IDENTITY(0.0),
    RIVER_REWORK(0.0),
    OCEAN_REWORK(0.0),
    ISLAND_PROFILE(0.0),
    RIVER_WIDTH_VARIATION(1.0),
    RIVER_BANK_IRREGULARITY(1.0),
    RIVER_BRAIDING_FREQUENCY(1.0),
    RIVER_RIPARIAN_DENSITY(1.0),
    CORAL_REEF_DENSITY(1.0),
    MARINE_VEGETATION_DENSITY(1.0),
    OCEAN_DEPTH(1.0),
    SHELF_DEPTH(1.0),
    SEAFLOOR_ROUGHNESS(1.0),
    TRENCH_FREQUENCY(1.0),
    SEAMOUNT_FREQUENCY(1.0),
    PROFILE_LAND_COVERAGE(1.0),
    LAND_SPACING(1.0),
    CLIMATE_TRANSITION_WIDTH(1.0),
    REGIONAL_CLIMATE_VARIATION(1.0),
    MIN_BIOME_WIDTH(0.0),
    MIN_BIOME_AREA(0.0),
    // Appended at the end to preserve existing enum ordinals and settingsFingerprint across 1.1.0 -> 1.2.0.
    REGIONAL_BIOMES(0.0),
    TEMPERATURE_MODE(0.0),
    TEMPERATURE_BAND_LENGTH(16000.0);

    public static final int MAX_ISLAND_PROFILE = 14;
    public static final int MAX_TEMPERATURE_MODE = 3;
    private final String key = this.name().toLowerCase(Locale.ROOT);
    private final double defaultValue;
    private final boolean signed;

    WorldOption(double defaultValue) {
        this(defaultValue, false);
    }

    WorldOption(double defaultValue, boolean signed) {
        this.defaultValue = defaultValue;
        this.signed = signed;
    }

    public String key() {
        return this.key;
    }

    public double defaultValue() {
        return this.defaultValue;
    }

    public boolean signed() {
        return this.signed;
    }

    public boolean isToggle() {
        return this == VERTICAL_BIOMES
            || this == SPAWN_CUSTOM
            || this == SCENIC_DETAIL
            || this == ALPINE_SHALLOWS
            || this == EDGE_CROWNS
            || this == WATERFALL_STRATA
            || this == TREE_SILHOUETTES
            || this == WOODLAND_MIX
            || this == WOODLAND_BIOMES
            || this == NATURAL_MEADOWS
            || this == DRY_HOLLOWS
            || this == JUNGLE_SOIL
            || this == JUNGLE_FERNS
            || this == LOCAL_BOULDERS
            || this == SPRINGS_ENABLED
            || this == GULLIES_ENABLED
            || this == DRY_STREAMS_ENABLED
            || this == WATER_WIND_TRACES
            || this == REGIONAL_IDENTITY
            || this == REGIONAL_BIOMES
            || this == RIVER_REWORK
            || this == OCEAN_REWORK;
    }

    public double minimum() {
        return switch (this) {
            case RIVER_WIDTH_VARIATION, RIVER_BANK_IRREGULARITY, RIVER_BRAIDING_FREQUENCY, RIVER_RIPARIAN_DENSITY, CORAL_REEF_DENSITY, MARINE_VEGETATION_DENSITY, SEAFLOOR_ROUGHNESS, TRENCH_FREQUENCY, SEAMOUNT_FREQUENCY, REGIONAL_CLIMATE_VARIATION, MIN_BIOME_WIDTH, MIN_BIOME_AREA -> 0.0;
            case OCEAN_DEPTH, SHELF_DEPTH, PROFILE_LAND_COVERAGE -> 0.65;
            case LAND_SPACING -> 0.75;
            case CLIMATE_TRANSITION_WIDTH -> 0.25;
            case ISLAND_PROFILE, TEMPERATURE_MODE -> 0.0;
            case TEMPERATURE_BAND_LENGTH -> 2000.0;
            default -> this.signed ? -Double.MAX_VALUE : 0.0;
        };
    }

    public double maximum() {
        return switch (this) {
            case RIVER_WIDTH_VARIATION, RIVER_BANK_IRREGULARITY, RIVER_BRAIDING_FREQUENCY, RIVER_RIPARIAN_DENSITY, CORAL_REEF_DENSITY, MARINE_VEGETATION_DENSITY, SEAFLOOR_ROUGHNESS, TRENCH_FREQUENCY, SEAMOUNT_FREQUENCY, REGIONAL_CLIMATE_VARIATION -> 2.0;
            case OCEAN_DEPTH, SHELF_DEPTH, PROFILE_LAND_COVERAGE -> 1.35;
            case LAND_SPACING -> 1.25;
            case CLIMATE_TRANSITION_WIDTH -> 3.0;
            case MIN_BIOME_WIDTH -> 512.0;
            case MIN_BIOME_AREA -> 262144.0;
            case ISLAND_PROFILE -> MAX_ISLAND_PROFILE;
            case TEMPERATURE_MODE -> MAX_TEMPERATURE_MODE;
            case TEMPERATURE_BAND_LENGTH -> 120000.0;
            default -> Double.MAX_VALUE;
        };
    }

    public boolean accepts(double value) {
        if (!Double.isFinite(value)) {
            return false;
        }
        if (this.isToggle()) {
            return value == 0.0 || value == 1.0;
        }
        return switch (this) {
            case ISLAND_PROFILE -> value >= 0.0 && value <= MAX_ISLAND_PROFILE && value == Math.rint(value);
            case TEMPERATURE_MODE -> value >= 0.0 && value <= MAX_TEMPERATURE_MODE && value == Math.rint(value);
            default -> value >= this.minimum() && value <= this.maximum();
        };
    }
}
