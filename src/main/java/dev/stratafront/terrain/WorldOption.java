package dev.stratafront.terrain;

import java.util.Locale;

/** Additional numeric controls, persisted under stable snake_case names. */
public enum WorldOption {
    VERTICAL_SCALE(1),
    COAST_SHELF_WIDTH(1),
    COAST_ROUGHNESS(1),
    COAST_APRON(1),
    COASTAL_PLATEAU_MAX(50),
    COASTAL_FORMATION_FREQUENCY(1.25),
    COASTAL_FORMATION_HEIGHT(1.35),
    LOWLAND_WAVE_SCALE(1),
    LOWLAND_BROAD_WEIGHT(1),
    LOWLAND_ROLL_WEIGHT(1),
    LOWLAND_FLOOR(81),
    RIDGE_SECTIONS(1),
    RIDGE_COUNT_MIN(2),
    RIDGE_COUNT_MAX(3),
    RIDGE_GAP_WIDTH(500),
    RIDGE_GAP_DEPTH(1),
    MASSIF_VARIATION(1),
    CLIFF_FREQUENCY(0.55),
    CLIFF_HEIGHT(92),
    SHELF_SIZE(1),
    SHELF_HEIGHT(48),
    SHELF_FREQUENCY(0.63),
    GORGE_DEPTH(83),
    GORGE_WIDTH(1),
    ROCK_EXPOSURE(1),
    SPUR_STRENGTH(1),
    RIVER_MIN_WIDTH(5),
    RIVER_MEAN_WIDTH(0.58),
    RIVER_MIN_DEPTH(2),
    RIVER_MEAN_DEPTH(0.5),
    RIVER_MIN_LENGTH(10000),
    RIVER_MAX_LENGTH(0),
    RIVER_MAX_GRADE(0.42),
    RIVER_INCISION(42),
    RIVER_FLOODPLAIN(1.85),
    RIVER_ASYMMETRY(0.57),
    RIVER_TERRACES(0.55),
    FALL_CHANCE(0.85),
    FALL_MIN_DROP(6),
    FALL_MAX_DROP(110),
    FALL_POOL_DEPTH(1.4),
    CASCADE_MIN_DROP(3),
    FALL_SLOT_WIDTH(16),
    LAKE_BAYS(1),
    LAKE_ISLANDS(1),
    LAKE_SHAPE(1),
    LAKE_SHELF(1),
    LAKE_BOTTOM_RELIEF(1),
    FOREST_PATCH_SCALE(1),
    FOREST_EDGE_WIDTH(1),
    FOREST_AGE_POWER(1),
    FOREST_OLD_SHARE(1),
    FOREST_GAPS(1),
    WILLOW_SHORE_REACH(1),
    MEADOW_FLOWERS(1),
    CATTAIL_SHARE(1),
    LOTUS_SHARE(1),
    SUBMERGED_GREENS(1),
    REED_HEIGHT(3),
    TEMPERATURE_NOISE_SCALE(1),
    HUMIDITY_NOISE_SCALE(1),
    ALTITUDE_COOLING(1),
    ALTITUDE_RAIN(1),
    CONTINENTALITY(1),
    OROGRAPHIC_MOISTURE(0),
    BIOME_PATCH_SCALE(1),
    BIOME_PATCH_WEIGHT(1),
    BIOME_HABITAT_WEIGHT(1),
    BIOME_TEMPERATURE_WEIGHT(1),
    BIOME_HUMIDITY_WEIGHT(1),
    BIOME_PEAK_THRESHOLD(535),
    VERTICAL_BIOMES(0),
    CAVE_RIVER_CHANCE(0.92),
    CAVE_RIVER_ROOF(28),
    CAVE_RIVER_AIR(22),
    CAVE_RIVER_WIDTH(46),
    CAVE_RIVER_PROTECTION(1.35),
    CAVE_POCKETS(0.65),
    CAVE_MOSS(0.42),
    CAVE_LICHEN(0.19),
    CAVE_DRIPSTONE(0.38),
    CAVE_WETNESS(1),
    DEEPSLATE_Y(-12, true),
    SNOW_LINE_Y(545, true),
    STRATA_THICKNESS(38),
    HIGH_ORE_CHANCE(1),
    HIGH_ORE_MIN_Y(192, true),
    FAULT_CHANCE(1),
    FAULT_MIN_Y(-512, true),
    FAULT_MAX_Y(320, true),
    KARST_DENSITY(1.15),
    KARST_SIZE(1.65),
    KARST_MIN_Y(-64, true),
    KARST_MAX_Y(260, true),
    CHAMBER_SCALE(1.55),
    CHAMBER_CHANCE(0.36),
    CHAMBER_MIN_Y(-64, true),
    CHAMBER_MAX_Y(320, true),
    CAVE_WATER_LAKE_CHANCE(0.56),
    VADOSE_SHAFT_SCALE(1.50),
    VADOSE_SHAFT_CHANCE(0.44),
    VADOSE_SHAFT_MIN_Y(-64, true),
    VADOSE_SHAFT_MAX_Y(280, true),
    SEA_CAVE_SCALE(1.25),
    SEA_CAVE_CHANCE(0.32),
    SEA_CAVE_MIN_Y(56, true),
    SEA_CAVE_MAX_Y(88, true),
    KARST_ENTRANCE_CHANCE(0.42),
    MOUNTAIN_CAVE_SCALE(1.55),
    MOUNTAIN_CAVE_CHANCE(0.80),
    MOUNTAIN_CAVE_MIN_Y(80, true),
    MOUNTAIN_CAVE_MAX_Y(1620, true),
    MOUNTAIN_CAVE_PORTAL_SCALE(1.25),
    GLACIAL_CAVE_SCALE(1.50),
    GLACIAL_CAVE_CHANCE(0.72),
    GLACIAL_CAVE_MIN_Y(200, true),
    GLACIAL_CAVE_MAX_Y(1680, true),
    GLACIAL_CAVE_PORTAL_SCALE(1.25),
    LAVA_LAKE_CHANCE(0.38),
    LAVA_LAKE_MIN_Y(-512, true),
    LAVA_LAKE_MAX_Y(12, true),
    LAVA_TUBE_SCALE(1.30),
    LAVA_TUBE_CHANCE(0.90),
    LAVA_TUBE_MIN_Y(-64, true),
    LAVA_TUBE_MAX_Y(64, true),
    MANTLE_CAVERN_SCALE(1.50),
    MANTLE_CAVERN_CHANCE(0.34),
    MANTLE_MIN_Y(-512, true),
    MANTLE_MAX_Y(-16, true),
    MANTLE_LAVA_DEPTH(6),
    CAVE_VINES(1),
    CAVE_ICICLES(1),
    HYDRO_SURVEY_STEPS(12),
    HYDRO_SMOOTH_PASSES(2),
    TERRAIN_DETAIL(1),
    HYDRO_GRID_SPACING(128),
    VOLCANO_FREQUENCY(0.55),
    OCEAN_RELIEF(1.0),
    FJORD_FREQUENCY(0),
    SPAWN_CUSTOM(0),
    SPAWN_X(0, true),
    SPAWN_Z(0, true),
    SCENIC_DETAIL(0),
    ALPINE_SHALLOWS(0),
    EDGE_CROWNS(0),
    WATERFALL_STRATA(0),
    TREE_SILHOUETTES(0),
    WOODLAND_MIX(0),
    WOODLAND_BIOMES(0),
    NATURAL_MEADOWS(0),
    DRY_HOLLOWS(0),
    JUNGLE_SOIL(0),
    JUNGLE_FERNS(0),
    LOCAL_BOULDERS(0),
    SPRINGS_ENABLED(0),
    SPRINGS_FREQUENCY(1),
    SPRINGS_SCALE(1),
    GULLIES_ENABLED(0),
    GULLIES_FREQUENCY(1),
    GULLIES_SCALE(1),
    DRY_STREAMS_ENABLED(0),
    DRY_STREAMS_FREQUENCY(1),
    DRY_STREAMS_SCALE(1),
    WATER_WIND_TRACES(0);

    private final String key = name().toLowerCase(Locale.ROOT);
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
        return key;
    }

    public double defaultValue() {
        return defaultValue;
    }

    public boolean signed() {
        return signed;
    }

    public boolean isToggle() {
        return this == VERTICAL_BIOMES || this == SCENIC_DETAIL || this == ALPINE_SHALLOWS
            || this == EDGE_CROWNS || this == WATERFALL_STRATA || this == TREE_SILHOUETTES
            || this == WOODLAND_MIX || this == WOODLAND_BIOMES || this == NATURAL_MEADOWS
            || this == DRY_HOLLOWS || this == JUNGLE_SOIL || this == JUNGLE_FERNS
            || this == LOCAL_BOULDERS || this == SPRINGS_ENABLED || this == GULLIES_ENABLED
            || this == DRY_STREAMS_ENABLED || this == WATER_WIND_TRACES;
    }

    public boolean accepts(double value) {
        if (isToggle()) return value == 0 || value == 1;
        return Double.isFinite(value) && (signed || value >= 0);
    }
}
