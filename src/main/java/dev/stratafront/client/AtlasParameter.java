package dev.stratafront.client;

import dev.stratafront.terrain.BiomeKind;
import dev.stratafront.terrain.NaturalSettings;
import dev.stratafront.terrain.RegionalBiomes;
import dev.stratafront.terrain.TerrainSettings;
import dev.stratafront.terrain.WaterfallSettings;
import dev.stratafront.terrain.WoodlandBiomes;
import dev.stratafront.terrain.WorldOption;
import dev.stratafront.terrain.CaveSettings.CaveControl;
import dev.stratafront.terrain.CaveSettings.FaultControl;
import dev.stratafront.terrain.CaveZoneSettings.ZoneControl;
import dev.stratafront.terrain.WaterfallSettings.Control;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

enum AtlasParameter {
    REGIONAL_IDENTITY(AtlasParameter.Tab.UPDATES, WorldOption.REGIONAL_IDENTITY),
    REGIONAL_BIOMES(AtlasParameter.Tab.UPDATES, WorldOption.REGIONAL_BIOMES),
    RIVER_REWORK(AtlasParameter.Tab.UPDATES, WorldOption.RIVER_REWORK),
    OCEAN_REWORK(AtlasParameter.Tab.UPDATES, WorldOption.OCEAN_REWORK),
    ISLAND_PROFILE(AtlasParameter.Tab.UPDATES, WorldOption.ISLAND_PROFILE),
    TEMPERATURE(AtlasParameter.Tab.CLIMATE, AtlasParameter.Sign.ANY),
    HUMIDITY(AtlasParameter.Tab.CLIMATE, AtlasParameter.Sign.ANY),
    SCALE(AtlasParameter.Tab.GEOMETRY, AtlasParameter.Sign.POSITIVE),
    LAND_FILL(AtlasParameter.Tab.GEOMETRY, AtlasParameter.Sign.NON_NEGATIVE),
    SCENIC_DETAIL(AtlasParameter.Tab.RELIEF, WorldOption.SCENIC_DETAIL),
    EROSION(AtlasParameter.Tab.RELIEF, AtlasParameter.Sign.NON_NEGATIVE),
    MOUNTAINS(AtlasParameter.Tab.RELIEF, AtlasParameter.Sign.NON_NEGATIVE),
    RELIEF(AtlasParameter.Tab.RELIEF, AtlasParameter.Sign.NON_NEGATIVE),
    RIDGE_LENGTH(AtlasParameter.Tab.RELIEF, AtlasParameter.Sign.POSITIVE),
    RIDGE_SECTIONS(AtlasParameter.Tab.RELIEF, AtlasParameter.Sign.POSITIVE, WorldOption.RIDGE_SECTIONS),
    RIDGE_COUNT_MIN(AtlasParameter.Tab.RELIEF, AtlasParameter.Sign.POSITIVE, WorldOption.RIDGE_COUNT_MIN),
    RIDGE_COUNT_MAX(AtlasParameter.Tab.RELIEF, AtlasParameter.Sign.POSITIVE, WorldOption.RIDGE_COUNT_MAX),
    RIDGE_GAP_WIDTH(AtlasParameter.Tab.RELIEF, WorldOption.RIDGE_GAP_WIDTH),
    RIDGE_GAP_DEPTH(AtlasParameter.Tab.RELIEF, WorldOption.RIDGE_GAP_DEPTH),
    PEAK_SHARPNESS(AtlasParameter.Tab.RELIEF, AtlasParameter.Sign.POSITIVE),
    DUNE_HEIGHT(AtlasParameter.Tab.RELIEF, AtlasParameter.Sign.NON_NEGATIVE),
    DRY_HOLLOWS(AtlasParameter.Tab.RELIEF, WorldOption.DRY_HOLLOWS),
    LOCAL_BOULDERS(AtlasParameter.Tab.RELIEF, WorldOption.LOCAL_BOULDERS),
    TERRAIN_HETEROGENEITY(AtlasParameter.Tab.DETAILS, AtlasParameter.Sign.NON_NEGATIVE),
    BOUNDARY_WARP(AtlasParameter.Tab.DETAILS, AtlasParameter.Sign.NON_NEGATIVE),
    FOOTHILLS(AtlasParameter.Tab.DETAILS, AtlasParameter.Sign.NON_NEGATIVE),
    SLOPE_COMPLEXITY(AtlasParameter.Tab.DETAILS, AtlasParameter.Sign.NON_NEGATIVE),
    PLAINS_MICRORELIEF(AtlasParameter.Tab.DETAILS, AtlasParameter.Sign.NON_NEGATIVE),
    SHORELINE_BLEND(AtlasParameter.Tab.DETAILS, AtlasParameter.Sign.NON_NEGATIVE),
    STRATA_THICKNESS(AtlasParameter.Tab.DETAILS, AtlasParameter.Sign.POSITIVE, WorldOption.STRATA_THICKNESS),
    WATER_WIND_TRACES(AtlasParameter.Tab.DETAILS, WorldOption.WATER_WIND_TRACES),
    SPRINGS_ENABLED(AtlasParameter.Tab.DETAILS, WorldOption.SPRINGS_ENABLED),
    SPRINGS_FREQUENCY(AtlasParameter.Tab.DETAILS, AtlasParameter.Sign.NON_NEGATIVE, WorldOption.SPRINGS_FREQUENCY),
    SPRINGS_SCALE(AtlasParameter.Tab.DETAILS, AtlasParameter.Sign.POSITIVE, WorldOption.SPRINGS_SCALE),
    GULLIES_ENABLED(AtlasParameter.Tab.DETAILS, WorldOption.GULLIES_ENABLED),
    GULLIES_FREQUENCY(AtlasParameter.Tab.DETAILS, AtlasParameter.Sign.NON_NEGATIVE, WorldOption.GULLIES_FREQUENCY),
    GULLIES_SCALE(AtlasParameter.Tab.DETAILS, AtlasParameter.Sign.POSITIVE, WorldOption.GULLIES_SCALE),
    DRY_STREAMS_ENABLED(AtlasParameter.Tab.DETAILS, WorldOption.DRY_STREAMS_ENABLED),
    DRY_STREAMS_FREQUENCY(AtlasParameter.Tab.DETAILS, AtlasParameter.Sign.NON_NEGATIVE, WorldOption.DRY_STREAMS_FREQUENCY),
    DRY_STREAMS_SCALE(AtlasParameter.Tab.DETAILS, AtlasParameter.Sign.POSITIVE, WorldOption.DRY_STREAMS_SCALE),
    ALPINE_SHALLOWS(AtlasParameter.Tab.RIVERS, WorldOption.ALPINE_SHALLOWS),
    WATERFALL_STRATA(AtlasParameter.Tab.RIVERS, WorldOption.WATERFALL_STRATA),
    RIVER_WIDTH(AtlasParameter.Tab.RIVERS, AtlasParameter.Sign.NON_NEGATIVE),
    RIVER_DEPTH(AtlasParameter.Tab.RIVERS, AtlasParameter.Sign.NON_NEGATIVE),
    RIVER_DENSITY(AtlasParameter.Tab.RIVERS, AtlasParameter.Sign.NON_NEGATIVE),
    RIVER_MIN_LENGTH(AtlasParameter.Tab.RIVERS, WorldOption.RIVER_MIN_LENGTH),
    RIVER_MAX_LENGTH(AtlasParameter.Tab.RIVERS, WorldOption.RIVER_MAX_LENGTH),
    RIVER_SINUOSITY(AtlasParameter.Tab.RIVERS, AtlasParameter.Sign.NON_NEGATIVE),
    RIVER_GRADE_VARIATION(AtlasParameter.Tab.RIVERS, AtlasParameter.Sign.NON_NEGATIVE),
    LAKE_RADIUS(AtlasParameter.Tab.LAKES, AtlasParameter.Sign.NON_NEGATIVE),
    LAKE_DEPTH(AtlasParameter.Tab.LAKES, AtlasParameter.Sign.NON_NEGATIVE),
    LAKE_DENSITY(AtlasParameter.Tab.LAKES, AtlasParameter.Sign.NON_NEGATIVE),
    REED_DENSITY(AtlasParameter.Tab.LAKES, AtlasParameter.Sign.NON_NEGATIVE),
    LOTUS_DENSITY(AtlasParameter.Tab.LAKES, AtlasParameter.Sign.NON_NEGATIVE),
    LITTORAL_DENSITY(AtlasParameter.Tab.LAKES, AtlasParameter.Sign.NON_NEGATIVE),
    EDGE_CROWNS(AtlasParameter.Tab.FORESTS, WorldOption.EDGE_CROWNS),
    TREE_SILHOUETTES(AtlasParameter.Tab.FORESTS, WorldOption.TREE_SILHOUETTES),
    WOODLAND_MIX(AtlasParameter.Tab.FORESTS, WorldOption.WOODLAND_MIX),
    WOODLAND_BIOMES(AtlasParameter.Tab.FORESTS, WorldOption.WOODLAND_BIOMES),
    JUNGLE_SOIL(AtlasParameter.Tab.FORESTS, WorldOption.JUNGLE_SOIL),
    JUNGLE_FERNS(AtlasParameter.Tab.FORESTS, WorldOption.JUNGLE_FERNS),
    FOREST_DENSITY(AtlasParameter.Tab.FORESTS, AtlasParameter.Sign.NON_NEGATIVE),
    FOREST_MATURITY_DISTANCE(AtlasParameter.Tab.FORESTS, AtlasParameter.Sign.POSITIVE),
    WILLOW_DENSITY(AtlasParameter.Tab.FORESTS, AtlasParameter.Sign.NON_NEGATIVE),
    WILLOW_SIZE(AtlasParameter.Tab.FORESTS, AtlasParameter.Sign.POSITIVE),
    LAKE_PLANT_DENSITY(AtlasParameter.Tab.PLANTS, AtlasParameter.Sign.NON_NEGATIVE),
    FIELD_SHRUB_DENSITY(AtlasParameter.Tab.PLANTS, AtlasParameter.Sign.NON_NEGATIVE),
    WEIGHT(AtlasParameter.Tab.BIOMES, AtlasParameter.Sign.NON_NEGATIVE),
    STRETCH_X(AtlasParameter.Tab.BIOMES, AtlasParameter.Sign.POSITIVE),
    STRETCH_Z(AtlasParameter.Tab.BIOMES, AtlasParameter.Sign.POSITIVE),
    BIOME_TEMPERATURE(AtlasParameter.Tab.BIOMES, AtlasParameter.Sign.ANY),
    BIOME_HUMIDITY(AtlasParameter.Tab.BIOMES, AtlasParameter.Sign.ANY),
    VERTICAL_SCALE(AtlasParameter.Tab.GEOMETRY, WorldOption.VERTICAL_SCALE),
    COAST_SHELF_WIDTH(AtlasParameter.Tab.OCEANS, WorldOption.COAST_SHELF_WIDTH),
    COAST_ROUGHNESS(AtlasParameter.Tab.GEOMETRY, WorldOption.COAST_ROUGHNESS),
    COAST_APRON(AtlasParameter.Tab.OCEANS, WorldOption.COAST_APRON),
    OCEAN_RELIEF(AtlasParameter.Tab.OCEANS, WorldOption.OCEAN_RELIEF),
    FJORD_FREQUENCY(AtlasParameter.Tab.GEOMETRY, WorldOption.FJORD_FREQUENCY),
    COASTAL_PLATEAU_MAX(AtlasParameter.Tab.GEOMETRY, WorldOption.COASTAL_PLATEAU_MAX),
    COASTAL_FORMATION_FREQUENCY(AtlasParameter.Tab.GEOMETRY, WorldOption.COASTAL_FORMATION_FREQUENCY),
    COASTAL_FORMATION_HEIGHT(AtlasParameter.Tab.GEOMETRY, WorldOption.COASTAL_FORMATION_HEIGHT),
    LOWLAND_WAVE_SCALE(AtlasParameter.Tab.GEOMETRY, WorldOption.LOWLAND_WAVE_SCALE),
    LOWLAND_BROAD_WEIGHT(AtlasParameter.Tab.GEOMETRY, WorldOption.LOWLAND_BROAD_WEIGHT),
    LOWLAND_ROLL_WEIGHT(AtlasParameter.Tab.GEOMETRY, WorldOption.LOWLAND_ROLL_WEIGHT),
    LOWLAND_FLOOR(AtlasParameter.Tab.GEOMETRY, WorldOption.LOWLAND_FLOOR),
    DEEPSLATE_Y(AtlasParameter.Tab.GEOMETRY, WorldOption.DEEPSLATE_Y),
    MASSIF_VARIATION(AtlasParameter.Tab.RELIEF, WorldOption.MASSIF_VARIATION),
    CLIFF_FREQUENCY(AtlasParameter.Tab.RELIEF, WorldOption.CLIFF_FREQUENCY),
    CLIFF_HEIGHT(AtlasParameter.Tab.RELIEF, WorldOption.CLIFF_HEIGHT),
    SHELF_SIZE(AtlasParameter.Tab.RELIEF, WorldOption.SHELF_SIZE),
    SHELF_HEIGHT(AtlasParameter.Tab.RELIEF, WorldOption.SHELF_HEIGHT),
    SHELF_FREQUENCY(AtlasParameter.Tab.RELIEF, WorldOption.SHELF_FREQUENCY),
    GORGE_DEPTH(AtlasParameter.Tab.RELIEF, WorldOption.GORGE_DEPTH),
    GORGE_WIDTH(AtlasParameter.Tab.RELIEF, WorldOption.GORGE_WIDTH),
    VOLCANO_FREQUENCY(AtlasParameter.Tab.RELIEF, WorldOption.VOLCANO_FREQUENCY),
    ROCK_EXPOSURE(AtlasParameter.Tab.RELIEF, WorldOption.ROCK_EXPOSURE),
    SPUR_STRENGTH(AtlasParameter.Tab.RELIEF, WorldOption.SPUR_STRENGTH),
    RIVER_MIN_WIDTH(AtlasParameter.Tab.RIVERS, WorldOption.RIVER_MIN_WIDTH),
    RIVER_MEAN_WIDTH(AtlasParameter.Tab.RIVERS, WorldOption.RIVER_MEAN_WIDTH),
    RIVER_MIN_DEPTH(AtlasParameter.Tab.RIVERS, WorldOption.RIVER_MIN_DEPTH),
    RIVER_MEAN_DEPTH(AtlasParameter.Tab.RIVERS, WorldOption.RIVER_MEAN_DEPTH),
    RIVER_MAX_GRADE(AtlasParameter.Tab.RIVERS, WorldOption.RIVER_MAX_GRADE),
    RIVER_INCISION(AtlasParameter.Tab.RIVERS, WorldOption.RIVER_INCISION),
    RIVER_FLOODPLAIN(AtlasParameter.Tab.RIVERS, WorldOption.RIVER_FLOODPLAIN),
    RIVER_ASYMMETRY(AtlasParameter.Tab.RIVERS, WorldOption.RIVER_ASYMMETRY),
    RIVER_TERRACES(AtlasParameter.Tab.RIVERS, WorldOption.RIVER_TERRACES),
    FALL_CHANCE(AtlasParameter.Tab.RIVERS, WorldOption.FALL_CHANCE),
    FALL_MIN_DROP(AtlasParameter.Tab.RIVERS, WorldOption.FALL_MIN_DROP),
    FALL_MAX_DROP(AtlasParameter.Tab.RIVERS, WorldOption.FALL_MAX_DROP),
    FALL_POOL_DEPTH(AtlasParameter.Tab.RIVERS, WorldOption.FALL_POOL_DEPTH),
    WATERFALL_POOL_RADIUS(Control.POOL_RADIUS),
    WATERFALL_PRESSURE(Control.PRESSURE),
    CASCADE_MIN_DROP(AtlasParameter.Tab.RIVERS, WorldOption.CASCADE_MIN_DROP),
    FALL_SLOT_WIDTH(AtlasParameter.Tab.RIVERS, WorldOption.FALL_SLOT_WIDTH),
    LAKE_BAYS(AtlasParameter.Tab.LAKES, WorldOption.LAKE_BAYS),
    LAKE_ISLANDS(AtlasParameter.Tab.LAKES, WorldOption.LAKE_ISLANDS),
    LAKE_SHAPE(AtlasParameter.Tab.LAKES, WorldOption.LAKE_SHAPE),
    LAKE_SHELF(AtlasParameter.Tab.LAKES, WorldOption.LAKE_SHELF),
    LAKE_BOTTOM_RELIEF(AtlasParameter.Tab.LAKES, WorldOption.LAKE_BOTTOM_RELIEF),
    FOREST_PATCH_SCALE(AtlasParameter.Tab.FORESTS, WorldOption.FOREST_PATCH_SCALE),
    FOREST_EDGE_WIDTH(AtlasParameter.Tab.FORESTS, WorldOption.FOREST_EDGE_WIDTH),
    FOREST_AGE_POWER(AtlasParameter.Tab.FORESTS, WorldOption.FOREST_AGE_POWER),
    FOREST_OLD_SHARE(AtlasParameter.Tab.FORESTS, WorldOption.FOREST_OLD_SHARE),
    FOREST_GAPS(AtlasParameter.Tab.FORESTS, WorldOption.FOREST_GAPS),
    WILLOW_SHORE_REACH(AtlasParameter.Tab.FORESTS, WorldOption.WILLOW_SHORE_REACH),
    NATURAL_MEADOWS(AtlasParameter.Tab.PLANTS, WorldOption.NATURAL_MEADOWS),
    MEADOW_FLOWERS(AtlasParameter.Tab.PLANTS, WorldOption.MEADOW_FLOWERS),
    CATTAIL_SHARE(AtlasParameter.Tab.PLANTS, WorldOption.CATTAIL_SHARE),
    LOTUS_SHARE(AtlasParameter.Tab.PLANTS, WorldOption.LOTUS_SHARE),
    SUBMERGED_GREENS(AtlasParameter.Tab.PLANTS, WorldOption.SUBMERGED_GREENS),
    REED_HEIGHT(AtlasParameter.Tab.PLANTS, WorldOption.REED_HEIGHT),
    TEMPERATURE_NOISE_SCALE(AtlasParameter.Tab.CLIMATE, WorldOption.TEMPERATURE_NOISE_SCALE),
    HUMIDITY_NOISE_SCALE(AtlasParameter.Tab.CLIMATE, WorldOption.HUMIDITY_NOISE_SCALE),
    ALTITUDE_COOLING(AtlasParameter.Tab.CLIMATE, WorldOption.ALTITUDE_COOLING),
    ALTITUDE_RAIN(AtlasParameter.Tab.CLIMATE, WorldOption.ALTITUDE_RAIN),
    CONTINENTALITY(AtlasParameter.Tab.CLIMATE, WorldOption.CONTINENTALITY),
    OROGRAPHIC_MOISTURE(AtlasParameter.Tab.CLIMATE, WorldOption.OROGRAPHIC_MOISTURE),
    SNOW_LINE_Y(AtlasParameter.Tab.CLIMATE, WorldOption.SNOW_LINE_Y),
    BIOME_PATCH_SCALE(AtlasParameter.Tab.BIOMES, WorldOption.BIOME_PATCH_SCALE),
    BIOME_PATCH_WEIGHT(AtlasParameter.Tab.BIOMES, WorldOption.BIOME_PATCH_WEIGHT),
    BIOME_HABITAT_WEIGHT(AtlasParameter.Tab.BIOMES, WorldOption.BIOME_HABITAT_WEIGHT),
    BIOME_TEMPERATURE_WEIGHT(AtlasParameter.Tab.BIOMES, WorldOption.BIOME_TEMPERATURE_WEIGHT),
    BIOME_HUMIDITY_WEIGHT(AtlasParameter.Tab.BIOMES, WorldOption.BIOME_HUMIDITY_WEIGHT),
    BIOME_PEAK_THRESHOLD(AtlasParameter.Tab.BIOMES, WorldOption.BIOME_PEAK_THRESHOLD),
    VERTICAL_BIOMES(AtlasParameter.Tab.UNDERGROUND, WorldOption.VERTICAL_BIOMES),
    CAVE_ROOF_COVER(CaveControl.ROOF_COVER),
    CAVE_WATER_BUFFER(CaveControl.WATER_BUFFER),
    CAVE_RIVER_PROTECTION(AtlasParameter.Tab.UNDERGROUND, WorldOption.CAVE_RIVER_PROTECTION),
    FAULT_CHANCE(AtlasParameter.Tab.UNDERGROUND, WorldOption.FAULT_CHANCE),
    FAULT_MIN_Y(AtlasParameter.Tab.UNDERGROUND, WorldOption.FAULT_MIN_Y),
    FAULT_MAX_Y(AtlasParameter.Tab.UNDERGROUND, WorldOption.FAULT_MAX_Y),
    FAULT_SPACING(FaultControl.SPACING),
    FAULT_WIDTH(FaultControl.WIDTH),
    FAULT_DIP(FaultControl.DIP),
    FAULT_HALL_SIZE(FaultControl.HALL_SIZE),
    FAULT_END_TAPER(FaultControl.END_TAPER),
    FAULT_WAVE_FREQUENCY(FaultControl.FREQUENCY),
    FAULT_WAVE_AMPLITUDE(FaultControl.AMPLITUDE),
    FAULT_CROSS_SPACING(FaultControl.CROSS_SPACING),
    FAULT_DIP_VARIATION(FaultControl.DIP_VARIATION),
    KARST_DENSITY(AtlasParameter.Tab.UNDERGROUND, WorldOption.KARST_DENSITY),
    KARST_SIZE(AtlasParameter.Tab.UNDERGROUND, WorldOption.KARST_SIZE),
    KARST_MIN_Y(AtlasParameter.Tab.UNDERGROUND, WorldOption.KARST_MIN_Y),
    KARST_MAX_Y(AtlasParameter.Tab.UNDERGROUND, WorldOption.KARST_MAX_Y),
    CHAMBER_SCALE(AtlasParameter.Tab.UNDERGROUND, WorldOption.CHAMBER_SCALE),
    CHAMBER_CHANCE(AtlasParameter.Tab.UNDERGROUND, WorldOption.CHAMBER_CHANCE),
    CHAMBER_MIN_Y(AtlasParameter.Tab.UNDERGROUND, WorldOption.CHAMBER_MIN_Y),
    CHAMBER_MAX_Y(AtlasParameter.Tab.UNDERGROUND, WorldOption.CHAMBER_MAX_Y),
    CAVE_WATER_LAKE_CHANCE(AtlasParameter.Tab.UNDERGROUND, WorldOption.CAVE_WATER_LAKE_CHANCE),
    VADOSE_SHAFT_SCALE(AtlasParameter.Tab.UNDERGROUND, WorldOption.VADOSE_SHAFT_SCALE),
    VADOSE_SHAFT_CHANCE(AtlasParameter.Tab.UNDERGROUND, WorldOption.VADOSE_SHAFT_CHANCE),
    VADOSE_SHAFT_MIN_Y(AtlasParameter.Tab.UNDERGROUND, WorldOption.VADOSE_SHAFT_MIN_Y),
    VADOSE_SHAFT_MAX_Y(AtlasParameter.Tab.UNDERGROUND, WorldOption.VADOSE_SHAFT_MAX_Y),
    SEA_CAVE_SCALE(AtlasParameter.Tab.UNDERGROUND, WorldOption.SEA_CAVE_SCALE),
    SEA_CAVE_CHANCE(AtlasParameter.Tab.UNDERGROUND, WorldOption.SEA_CAVE_CHANCE),
    SEA_CAVE_MIN_Y(AtlasParameter.Tab.UNDERGROUND, WorldOption.SEA_CAVE_MIN_Y),
    SEA_CAVE_MAX_Y(AtlasParameter.Tab.UNDERGROUND, WorldOption.SEA_CAVE_MAX_Y),
    CAVE_RIVER_CHANCE(AtlasParameter.Tab.UNDERGROUND, WorldOption.CAVE_RIVER_CHANCE),
    CAVE_RIVER_ROOF(AtlasParameter.Tab.UNDERGROUND, WorldOption.CAVE_RIVER_ROOF),
    CAVE_RIVER_AIR(AtlasParameter.Tab.UNDERGROUND, WorldOption.CAVE_RIVER_AIR),
    CAVE_RIVER_WIDTH(AtlasParameter.Tab.UNDERGROUND, WorldOption.CAVE_RIVER_WIDTH),
    CAVE_POCKETS(AtlasParameter.Tab.UNDERGROUND, WorldOption.CAVE_POCKETS),
    KARST_ENTRANCE_CHANCE(AtlasParameter.Tab.UNDERGROUND, WorldOption.KARST_ENTRANCE_CHANCE),
    ENTRANCE_RIVER_RELIEF(CaveControl.ENTRANCE_RIVER_RELIEF),
    ENTRANCE_MEGA_RELIEF(CaveControl.ENTRANCE_MEGA_RELIEF),
    ENTRANCE_MEGA_DIAMETER(CaveControl.ENTRANCE_MEGA_DIAMETER),
    ENTRANCE_MEGA_CHANCE(CaveControl.ENTRANCE_MEGA_CHANCE),
    MOUNTAIN_CAVE_SCALE(AtlasParameter.Tab.CAVERNS, WorldOption.MOUNTAIN_CAVE_SCALE),
    MOUNTAIN_CAVE_CHANCE(AtlasParameter.Tab.CAVERNS, WorldOption.MOUNTAIN_CAVE_CHANCE),
    MOUNTAIN_CAVE_MIN_Y(AtlasParameter.Tab.CAVERNS, WorldOption.MOUNTAIN_CAVE_MIN_Y),
    MOUNTAIN_CAVE_MAX_Y(AtlasParameter.Tab.CAVERNS, WorldOption.MOUNTAIN_CAVE_MAX_Y),
    MOUNTAIN_CAVE_PORTAL_SCALE(AtlasParameter.Tab.CAVERNS, WorldOption.MOUNTAIN_CAVE_PORTAL_SCALE),
    GLACIAL_CAVE_SCALE(AtlasParameter.Tab.CAVERNS, WorldOption.GLACIAL_CAVE_SCALE),
    GLACIAL_CAVE_CHANCE(AtlasParameter.Tab.CAVERNS, WorldOption.GLACIAL_CAVE_CHANCE),
    GLACIAL_CAVE_MIN_Y(AtlasParameter.Tab.CAVERNS, WorldOption.GLACIAL_CAVE_MIN_Y),
    GLACIAL_CAVE_MAX_Y(AtlasParameter.Tab.CAVERNS, WorldOption.GLACIAL_CAVE_MAX_Y),
    GLACIAL_CAVE_PORTAL_SCALE(AtlasParameter.Tab.CAVERNS, WorldOption.GLACIAL_CAVE_PORTAL_SCALE),
    LAVA_LAKE_CHANCE(AtlasParameter.Tab.CAVERNS, WorldOption.LAVA_LAKE_CHANCE),
    LAVA_LAKE_MIN_Y(AtlasParameter.Tab.CAVERNS, WorldOption.LAVA_LAKE_MIN_Y),
    LAVA_LAKE_MAX_Y(AtlasParameter.Tab.CAVERNS, WorldOption.LAVA_LAKE_MAX_Y),
    LAVA_TUBE_SCALE(AtlasParameter.Tab.CAVERNS, WorldOption.LAVA_TUBE_SCALE),
    LAVA_TUBE_CHANCE(AtlasParameter.Tab.CAVERNS, WorldOption.LAVA_TUBE_CHANCE),
    LAVA_TUBE_MIN_Y(AtlasParameter.Tab.CAVERNS, WorldOption.LAVA_TUBE_MIN_Y),
    LAVA_TUBE_MAX_Y(AtlasParameter.Tab.CAVERNS, WorldOption.LAVA_TUBE_MAX_Y),
    MANTLE_CAVERN_SCALE(AtlasParameter.Tab.CAVERNS, WorldOption.MANTLE_CAVERN_SCALE),
    MANTLE_CAVERN_CHANCE(AtlasParameter.Tab.CAVERNS, WorldOption.MANTLE_CAVERN_CHANCE),
    MANTLE_MIN_Y(AtlasParameter.Tab.CAVERNS, WorldOption.MANTLE_MIN_Y),
    MANTLE_MAX_Y(AtlasParameter.Tab.CAVERNS, WorldOption.MANTLE_MAX_Y),
    MANTLE_LAVA_DEPTH(AtlasParameter.Tab.CAVERNS, WorldOption.MANTLE_LAVA_DEPTH),
    MEGACAVERN_ROOF_COVER(AtlasParameter.Tab.CAVERNS, CaveControl.MEGACAVERN_ROOF_COVER),
    MEGACAVERN_SCALE(AtlasParameter.Tab.CAVERNS, CaveControl.MEGACAVERN_SCALE),
    MEGACAVERN_HEIGHT(AtlasParameter.Tab.CAVERNS, CaveControl.MEGACAVERN_HEIGHT),
    MEGACAVERN_PILLAR_CHANCE(AtlasParameter.Tab.CAVERNS, CaveControl.MEGACAVERN_PILLAR_CHANCE),
    MEGACAVERN_LAVA_OFFSET(AtlasParameter.Tab.CAVERNS, CaveControl.MEGACAVERN_LAVA_OFFSET),
    CAVE_MOSS(AtlasParameter.Tab.CAVERNS, WorldOption.CAVE_MOSS),
    CAVE_LICHEN(AtlasParameter.Tab.CAVERNS, WorldOption.CAVE_LICHEN),
    CAVE_DRIPSTONE(AtlasParameter.Tab.CAVERNS, WorldOption.CAVE_DRIPSTONE),
    CAVE_WETNESS(AtlasParameter.Tab.CAVERNS, WorldOption.CAVE_WETNESS),
    CAVE_VINES(AtlasParameter.Tab.CAVERNS, WorldOption.CAVE_VINES),
    CAVE_ICICLES(AtlasParameter.Tab.CAVERNS, WorldOption.CAVE_ICICLES),
    CAVE_ZONE_WET_WEIGHT(ZoneControl.WET_WEIGHT),
    CAVE_ZONE_DRY_WEIGHT(ZoneControl.DRY_WEIGHT),
    CAVE_ZONE_RICH_WEIGHT(ZoneControl.RICH_WEIGHT),
    CAVE_ZONE_GLACIAL_WEIGHT(ZoneControl.GLACIAL_WEIGHT),
    CAVE_ZONE_THERMAL_WEIGHT(ZoneControl.THERMAL_WEIGHT),
    CAVE_ZONE_ALPINE_RELIEF(ZoneControl.ALPINE_RELIEF),
    CAVE_ZONE_COLD_THRESHOLD(ZoneControl.COLD_THRESHOLD),
    CAVE_ZONE_PUDDLE_CHANCE(ZoneControl.PUDDLE_CHANCE),
    CAVE_ZONE_RICH_ORE(ZoneControl.RICH_ORE),
    CAVE_ZONE_THERMAL_ORE(ZoneControl.THERMAL_ORE),
    CAVE_ZONE_MEGA_GOLD(ZoneControl.MEGA_GOLD),
    CAVE_ZONE_MEGA_DIAMOND(ZoneControl.MEGA_DIAMOND),
    HIGH_ORE_CHANCE(AtlasParameter.Tab.CAVERNS, WorldOption.HIGH_ORE_CHANCE),
    HIGH_ORE_MIN_Y(AtlasParameter.Tab.CAVERNS, WorldOption.HIGH_ORE_MIN_Y),
    HYDRO_SURVEY_STEPS(AtlasParameter.Tab.PERFORMANCE, WorldOption.HYDRO_SURVEY_STEPS),
    HYDRO_SMOOTH_PASSES(AtlasParameter.Tab.PERFORMANCE, WorldOption.HYDRO_SMOOTH_PASSES),
    TERRAIN_DETAIL(AtlasParameter.Tab.PERFORMANCE, WorldOption.TERRAIN_DETAIL),
    HYDRO_GRID_SPACING(AtlasParameter.Tab.PERFORMANCE, WorldOption.HYDRO_GRID_SPACING),
    RIVER_WIDTH_VARIATION(AtlasParameter.Tab.RIVERS, WorldOption.RIVER_WIDTH_VARIATION),
    RIVER_BANK_IRREGULARITY(AtlasParameter.Tab.RIVERS, WorldOption.RIVER_BANK_IRREGULARITY),
    RIVER_BRAIDING_FREQUENCY(AtlasParameter.Tab.RIVERS, WorldOption.RIVER_BRAIDING_FREQUENCY),
    RIVER_RIPARIAN_DENSITY(AtlasParameter.Tab.RIVERS, WorldOption.RIVER_RIPARIAN_DENSITY),
    CORAL_REEF_DENSITY(AtlasParameter.Tab.OCEANS, WorldOption.CORAL_REEF_DENSITY),
    MARINE_VEGETATION_DENSITY(AtlasParameter.Tab.OCEANS, WorldOption.MARINE_VEGETATION_DENSITY),
    OCEAN_DEPTH(AtlasParameter.Tab.OCEANS, WorldOption.OCEAN_DEPTH),
    SHELF_DEPTH(AtlasParameter.Tab.OCEANS, WorldOption.SHELF_DEPTH),
    SEAFLOOR_ROUGHNESS(AtlasParameter.Tab.OCEANS, WorldOption.SEAFLOOR_ROUGHNESS),
    TRENCH_FREQUENCY(AtlasParameter.Tab.OCEANS, WorldOption.TRENCH_FREQUENCY),
    SEAMOUNT_FREQUENCY(AtlasParameter.Tab.OCEANS, WorldOption.SEAMOUNT_FREQUENCY),
    PROFILE_LAND_COVERAGE(AtlasParameter.Tab.GEOMETRY, WorldOption.PROFILE_LAND_COVERAGE),
    LAND_SPACING(AtlasParameter.Tab.GEOMETRY, WorldOption.LAND_SPACING),
    CLIMATE_TRANSITION_WIDTH(AtlasParameter.Tab.CLIMATE, WorldOption.CLIMATE_TRANSITION_WIDTH),
    REGIONAL_CLIMATE_VARIATION(AtlasParameter.Tab.CLIMATE, WorldOption.REGIONAL_CLIMATE_VARIATION),
    MIN_BIOME_WIDTH(AtlasParameter.Tab.CLIMATE, WorldOption.MIN_BIOME_WIDTH),
    MIN_BIOME_AREA(AtlasParameter.Tab.CLIMATE, WorldOption.MIN_BIOME_AREA),
    TEMPERATURE_MODE(AtlasParameter.Tab.CLIMATE, WorldOption.TEMPERATURE_MODE),
    TEMPERATURE_BAND_LENGTH(AtlasParameter.Tab.CLIMATE, WorldOption.TEMPERATURE_BAND_LENGTH);

    private static final double NOMINAL_MOUNTAIN_HEIGHT = 1500.0;
    private final AtlasParameter.Tab tab;
    private final AtlasParameter.Sign sign;
    private final String key;
    private final WorldOption option;
    private final FaultControl faultControl;
    private final CaveControl caveControl;
    private final ZoneControl zoneControl;
    private final Control waterfallControl;

    private int displayGroup() {
        return switch (this) {
            case TEMPERATURE, HUMIDITY, TEMPERATURE_MODE, TEMPERATURE_BAND_LENGTH, SCALE, LAND_FILL, ALPINE_SHALLOWS, RIVER_WIDTH, RIVER_DEPTH, RIVER_DENSITY, TEMPERATURE_NOISE_SCALE, HUMIDITY_NOISE_SCALE -> 0;
            case COAST_SHELF_WIDTH, RIVER_WIDTH_VARIATION, RIVER_BANK_IRREGULARITY, RIVER_BRAIDING_FREQUENCY, RIVER_RIPARIAN_DENSITY, OCEAN_DEPTH, SHELF_DEPTH, PROFILE_LAND_COVERAGE, LAND_SPACING, CLIMATE_TRANSITION_WIDTH, REGIONAL_CLIMATE_VARIATION, MIN_BIOME_WIDTH, MIN_BIOME_AREA -> 1;
            case SEAFLOOR_ROUGHNESS, TRENCH_FREQUENCY, SEAMOUNT_FREQUENCY -> 2;
            default -> 3;
        };
    }

    AtlasParameter(AtlasParameter.Tab tab, AtlasParameter.Sign sign) {
        this(tab, sign, null);
    }

    AtlasParameter(AtlasParameter.Tab tab, WorldOption option) {
        this(tab, option.signed() ? AtlasParameter.Sign.ANY : AtlasParameter.Sign.NON_NEGATIVE, option);
    }

    AtlasParameter(AtlasParameter.Tab tab, AtlasParameter.Sign sign, WorldOption option) {
        this(tab, sign, option, null, null, null, null);
    }

    AtlasParameter(FaultControl faultControl) {
        this(AtlasParameter.Tab.UNDERGROUND, AtlasParameter.Sign.NON_NEGATIVE, null, faultControl, null, null, null);
    }

    AtlasParameter(CaveControl caveControl) {
        this(AtlasParameter.Tab.UNDERGROUND, caveControl);
    }

    AtlasParameter(AtlasParameter.Tab tab, CaveControl caveControl) {
        this(tab, AtlasParameter.Sign.NON_NEGATIVE, null, null, caveControl, null, null);
    }

    AtlasParameter(ZoneControl zoneControl) {
        this(AtlasParameter.Tab.CAVERNS, AtlasParameter.Sign.ANY, null, null, null, zoneControl, null);
    }

    AtlasParameter(Control waterfallControl) {
        this(AtlasParameter.Tab.RIVERS, AtlasParameter.Sign.NON_NEGATIVE, null, null, null, null, waterfallControl);
    }

    AtlasParameter(
        AtlasParameter.Tab tab,
        AtlasParameter.Sign sign,
        WorldOption option,
        FaultControl faultControl,
        CaveControl caveControl,
        ZoneControl zoneControl,
        Control waterfallControl
    ) {
        this.tab = tab;
        this.option = option;
        this.sign = sign;
        this.faultControl = faultControl;
        this.caveControl = caveControl;
        this.zoneControl = zoneControl;
        this.waterfallControl = waterfallControl;
        this.key = this.name().toLowerCase(Locale.ROOT);
    }

    AtlasParameter.Tab tab() {
        return this.tab;
    }

    boolean biomeSpecific() {
        return this.tab == AtlasParameter.Tab.BIOMES && this.option == null;
    }

    boolean inheritedFromShield(BiomeKind biome) {
        return this.biomeSpecific() && (RegionalBiomes.isRegionalBiome(biome) || (this != WEIGHT && WoodlandBiomes.isWoodland(biome)));
    }

    boolean woodlandWeight(BiomeKind biome) {
        return this == WEIGHT && WoodlandBiomes.isWoodland(biome);
    }

    String key() {
        return this.key;
    }

    boolean isToggle() {
        return this.option != null && this.option.isToggle();
    }

    public Unit unit() {
        return switch (this) {
            case MOUNTAINS, RIDGE_LENGTH, RIDGE_GAP_WIDTH, DUNE_HEIGHT, STRATA_THICKNESS,
                 RIVER_WIDTH, RIVER_DEPTH, RIVER_MIN_LENGTH, RIVER_MAX_LENGTH,
                 LAKE_RADIUS, LAKE_DEPTH, FOREST_MATURITY_DISTANCE, COASTAL_PLATEAU_MAX,
                 LOWLAND_FLOOR, CLIFF_HEIGHT, SHELF_HEIGHT, GORGE_DEPTH,
                 RIVER_MIN_WIDTH, RIVER_MIN_DEPTH, RIVER_INCISION,
                 FALL_MIN_DROP, FALL_MAX_DROP, WATERFALL_POOL_RADIUS, CASCADE_MIN_DROP, FALL_SLOT_WIDTH,
                 REED_HEIGHT, BIOME_PEAK_THRESHOLD,
                 CAVE_ROOF_COVER, CAVE_WATER_BUFFER, FAULT_SPACING, FAULT_WIDTH, FAULT_HALL_SIZE, FAULT_END_TAPER,
                 CAVE_RIVER_ROOF, CAVE_RIVER_AIR, CAVE_RIVER_WIDTH,
                 ENTRANCE_RIVER_RELIEF, ENTRANCE_MEGA_RELIEF, ENTRANCE_MEGA_DIAMETER,
                 MANTLE_LAVA_DEPTH, MEGACAVERN_ROOF_COVER, MEGACAVERN_SCALE, MEGACAVERN_HEIGHT, MEGACAVERN_LAVA_OFFSET,
                 CAVE_ZONE_ALPINE_RELIEF, HYDRO_GRID_SPACING, MIN_BIOME_WIDTH, TEMPERATURE_BAND_LENGTH -> Unit.BLOCKS;
            case MIN_BIOME_AREA -> Unit.BLOCKS_SQ;
            case DEEPSLATE_Y, SNOW_LINE_Y, HIGH_ORE_MIN_Y,
                 FAULT_MIN_Y, FAULT_MAX_Y,
                 KARST_MIN_Y, KARST_MAX_Y,
                 CHAMBER_MIN_Y, CHAMBER_MAX_Y,
                 VADOSE_SHAFT_MIN_Y, VADOSE_SHAFT_MAX_Y,
                 SEA_CAVE_MIN_Y, SEA_CAVE_MAX_Y,
                 MOUNTAIN_CAVE_MIN_Y, MOUNTAIN_CAVE_MAX_Y,
                 GLACIAL_CAVE_MIN_Y, GLACIAL_CAVE_MAX_Y,
                 LAVA_LAKE_MIN_Y, LAVA_LAKE_MAX_Y,
                 LAVA_TUBE_MIN_Y, LAVA_TUBE_MAX_Y,
                 MANTLE_MIN_Y, MANTLE_MAX_Y -> Unit.Y_LEVEL;
            case RIDGE_GAP_DEPTH, FJORD_FREQUENCY, OROGRAPHIC_MOISTURE, VOLCANO_FREQUENCY,
                 RIVER_MEAN_WIDTH, RIVER_MEAN_DEPTH, FALL_CHANCE, CAVE_RIVER_CHANCE,
                 CHAMBER_CHANCE, CAVE_WATER_LAKE_CHANCE, VADOSE_SHAFT_CHANCE, SEA_CAVE_CHANCE,
                 KARST_ENTRANCE_CHANCE, ENTRANCE_MEGA_CHANCE, MOUNTAIN_CAVE_CHANCE, GLACIAL_CAVE_CHANCE,
                 LAVA_LAKE_CHANCE, MANTLE_CAVERN_CHANCE, MEGACAVERN_PILLAR_CHANCE,
                 CAVE_ZONE_WET_WEIGHT, CAVE_ZONE_DRY_WEIGHT, CAVE_ZONE_RICH_WEIGHT,
                 CAVE_ZONE_GLACIAL_WEIGHT, CAVE_ZONE_THERMAL_WEIGHT,
                 CAVE_ZONE_PUDDLE_CHANCE, CAVE_ZONE_RICH_ORE, CAVE_ZONE_THERMAL_ORE,
                 CAVE_ZONE_MEGA_GOLD, CAVE_ZONE_MEGA_DIAMOND -> Unit.FRACTION_01;
            case SCALE, VERTICAL_SCALE, COAST_SHELF_WIDTH, COAST_ROUGHNESS, COAST_APRON,
                 OCEAN_RELIEF, COASTAL_FORMATION_HEIGHT, LOWLAND_WAVE_SCALE,
                 MASSIF_VARIATION, SHELF_SIZE, GORGE_WIDTH, SPUR_STRENGTH, ROCK_EXPOSURE,
                 RIVER_FLOODPLAIN, RIVER_SINUOSITY, RIVER_GRADE_VARIATION,
                 RIVER_WIDTH_VARIATION, RIVER_BANK_IRREGULARITY, RIVER_BRAIDING_FREQUENCY, RIVER_RIPARIAN_DENSITY,
                 CORAL_REEF_DENSITY, MARINE_VEGETATION_DENSITY, OCEAN_DEPTH, SHELF_DEPTH,
                 SEAFLOOR_ROUGHNESS, TRENCH_FREQUENCY, SEAMOUNT_FREQUENCY,
                 PROFILE_LAND_COVERAGE, LAND_SPACING, CLIMATE_TRANSITION_WIDTH, REGIONAL_CLIMATE_VARIATION,
                 SPRINGS_FREQUENCY, SPRINGS_SCALE, GULLIES_FREQUENCY, GULLIES_SCALE,
                 DRY_STREAMS_FREQUENCY, DRY_STREAMS_SCALE,
                 WATERFALL_PRESSURE, STRETCH_X, STRETCH_Z,
                 FOREST_PATCH_SCALE, FOREST_EDGE_WIDTH, WILLOW_SIZE, WILLOW_SHORE_REACH,
                 TEMPERATURE_NOISE_SCALE, HUMIDITY_NOISE_SCALE, ALTITUDE_COOLING, ALTITUDE_RAIN,
                 CONTINENTALITY, BIOME_PATCH_SCALE,
                 CAVE_RIVER_PROTECTION, FAULT_CHANCE,
                 FAULT_WAVE_FREQUENCY, FAULT_WAVE_AMPLITUDE, FAULT_CROSS_SPACING, FAULT_DIP_VARIATION,
                 KARST_SIZE, KARST_DENSITY, CHAMBER_SCALE, VADOSE_SHAFT_SCALE, SEA_CAVE_SCALE,
                 MOUNTAIN_CAVE_SCALE, MOUNTAIN_CAVE_PORTAL_SCALE, GLACIAL_CAVE_SCALE, GLACIAL_CAVE_PORTAL_SCALE,
                 LAVA_TUBE_SCALE, LAVA_TUBE_CHANCE, MANTLE_CAVERN_SCALE,
                 CAVE_VINES, CAVE_ICICLES, CAVE_WETNESS, HIGH_ORE_CHANCE, TERRAIN_DETAIL -> Unit.MULTIPLIER;
            case RIDGE_SECTIONS, RIDGE_COUNT_MIN, RIDGE_COUNT_MAX,
                 HYDRO_SURVEY_STEPS, HYDRO_SMOOTH_PASSES -> Unit.COUNT;
            case ISLAND_PROFILE, TEMPERATURE_MODE -> Unit.INDEX;
            default -> Unit.NONE;
        };
    }

    enum Unit {
        NONE,
        BLOCKS,
        BLOCKS_SQ,
        Y_LEVEL,
        MULTIPLIER,
        FRACTION_01,
        COUNT,
        INDEX;
    }

    double parseDraft(String text) {
        double value = Double.parseDouble(text.strip().replace(',', '.'));
        if (!this.accepts(value)) {
            throw new NumberFormatException();
        } else {
            return value;
        }
    }

    WorldOption requires() {
        return switch (this) {
            case RIVER_WIDTH_VARIATION, RIVER_BANK_IRREGULARITY, RIVER_BRAIDING_FREQUENCY, RIVER_RIPARIAN_DENSITY -> WorldOption.RIVER_REWORK;
            case CORAL_REEF_DENSITY, MARINE_VEGETATION_DENSITY, OCEAN_DEPTH, SHELF_DEPTH, SEAFLOOR_ROUGHNESS, TRENCH_FREQUENCY, SEAMOUNT_FREQUENCY -> WorldOption.OCEAN_REWORK;
            case PROFILE_LAND_COVERAGE, LAND_SPACING -> WorldOption.ISLAND_PROFILE;
            case CLIMATE_TRANSITION_WIDTH, REGIONAL_CLIMATE_VARIATION, MIN_BIOME_WIDTH, MIN_BIOME_AREA -> WorldOption.REGIONAL_IDENTITY;
            default -> null;
        };
    }

    WorldOption boundedOption() {
        return this.requires() == null ? null : this.option;
    }

    boolean accepts(double value) {
        if (this.faultControl != null) {
            return this.faultControl.accepts(value);
        }

        if (this.caveControl != null) {
            return this.caveControl.accepts(value);
        }

        if (this.zoneControl != null) {
            return this.zoneControl.accepts(value);
        }

        if (this.waterfallControl != null) {
            return this.waterfallControl.accepts(value);
        }

        if (this.isToggle()
            || this.option == WorldOption.ISLAND_PROFILE
            || this.option == WorldOption.TEMPERATURE_MODE
            || this.option == WorldOption.TEMPERATURE_BAND_LENGTH
            || this.boundedOption() != null) {
            return this.option.accepts(value);
        }

        if (this.option == WorldOption.OROGRAPHIC_MOISTURE || this.option == WorldOption.FJORD_FREQUENCY) {
            return value >= 0.0 && value <= 1.0;
        }

        if (this.option == WorldOption.SPRINGS_FREQUENCY || this.option == WorldOption.GULLIES_FREQUENCY || this.option == WorldOption.DRY_STREAMS_FREQUENCY) {
            return Double.isFinite(value) && value >= 0.0 && value <= 4.0;
        }

        if (this.option == WorldOption.SPRINGS_SCALE || this.option == WorldOption.GULLIES_SCALE || this.option == WorldOption.DRY_STREAMS_SCALE) {
            return Double.isFinite(value) && value >= 0.35 && value <= 2.5;
        }

        if (this.option == WorldOption.RIDGE_SECTIONS) {
            return value >= 1.0 && value <= 24.0 && value == Math.rint(value);
        }

        if (Double.isFinite(value)) {
            switch (this.sign) {
                case ANY:
                    return true;
                case NON_NEGATIVE:
                    if (value >= 0.0) {
                        return true;
                    }
                    break;
                case POSITIVE:
                    if (value > 0.0) {
                        return true;
                    }
                    break;
                default:
                    throw new MatchException(null, null);
            }
        }

        return false;
    }

    double read(TerrainSettings s, BiomeKind b) {
        if (this.faultControl != null) {
            return this.faultControl.read(s.caves());
        }

        if (this.caveControl != null) {
            return this.caveControl.read(s.caves());
        }

        if (this.zoneControl != null) {
            return this.zoneControl.read(s.caves());
        }

        if (this.waterfallControl != null) {
            return this.waterfallControl.read(s.waterfallSettings());
        }

        if (this.option != null) {
            if (s.waterfalls().isPresent()) {
                WaterfallSettings w = s.waterfallSettings();

                return switch (this.option) {
                    case FALL_CHANCE -> w.chance();
                    case FALL_MIN_DROP -> w.minimumDrop();
                    case FALL_MAX_DROP -> w.maximumDrop();
                    case FALL_POOL_DEPTH -> w.poolDepth();
                    case FALL_SLOT_WIDTH -> w.width();
                    default -> s.option(this.option);
                };
            } else {
                if (this.option == WorldOption.ISLAND_PROFILE) {
                    return s.islandProfile();
                } else if (this.option == WorldOption.TEMPERATURE_MODE) {
                    return s.temperatureMode();
                } else {
                    return s.option(this.option);
                }
            }
        } else {
            TerrainSettings.Landscape l = s.landscape();
            NaturalSettings n = s.natural();

            return switch (this) {
                case TEMPERATURE -> s.temperature();
                case HUMIDITY -> s.humidity();
                case SCALE -> s.scale();
                case LAND_FILL -> l.landFill();
                default -> throw new IllegalStateException(this.name());
                case EROSION -> s.erosion();
                case MOUNTAINS -> s.mountains() > 1.1984620899082106E305 ? Double.MAX_VALUE : s.mountains() * 1500.0;
                case RELIEF -> l.relief();
                case RIDGE_LENGTH -> l.ridgeLength();
                case PEAK_SHARPNESS -> l.peakSharpness();
                case DUNE_HEIGHT -> l.duneHeight();
                case TERRAIN_HETEROGENEITY -> n.terrainHeterogeneity();
                case BOUNDARY_WARP -> n.boundaryWarp();
                case FOOTHILLS -> n.foothills();
                case SLOPE_COMPLEXITY -> n.slopeComplexity();
                case PLAINS_MICRORELIEF -> n.plainsMicrorelief();
                case SHORELINE_BLEND -> n.shorelineBlend();
                case RIVER_WIDTH -> l.riverWidth();
                case RIVER_DEPTH -> l.riverDepth();
                case RIVER_DENSITY -> l.riverDensity();
                case RIVER_SINUOSITY -> n.riverSinuosity();
                case RIVER_GRADE_VARIATION -> n.riverGradeVariation();
                case LAKE_RADIUS -> l.lakeRadius();
                case LAKE_DEPTH -> l.lakeDepth();
                case LAKE_DENSITY -> l.lakeDensity();
                case REED_DENSITY -> n.reedDensity();
                case LOTUS_DENSITY -> n.lotusDensity();
                case LITTORAL_DENSITY -> n.littoralDensity();
                case FOREST_DENSITY -> l.forestDensity();
                case FOREST_MATURITY_DISTANCE -> l.forestMaturityDistance();
                case WILLOW_DENSITY -> l.willowDensity();
                case WILLOW_SIZE -> l.willowSize();
                case LAKE_PLANT_DENSITY -> l.lakePlantDensity();
                case FIELD_SHRUB_DENSITY -> s.fieldShrubDensity();
                case WEIGHT -> s.rule(b).weight();
                case STRETCH_X -> s.rule(b).stretchX();
                case STRETCH_Z -> s.rule(b).stretchZ();
                case BIOME_TEMPERATURE -> s.rule(b).temperature();
                case BIOME_HUMIDITY -> s.rule(b).humidity();
            };
        }
    }

    TerrainSettings write(TerrainSettings s, BiomeKind b, double value) {
        if (this.faultControl != null) {
            return s.withCaves(this.faultControl.write(s.caves(), value));
        } else if (this.caveControl != null) {
            return s.withCaves(this.caveControl.write(s.caves(), value));
        } else if (this.zoneControl != null) {
            return s.withCaves(this.zoneControl.write(s.caves(), value));
        } else if (this.waterfallControl != null) {
            return s.withWaterfalls(this.waterfallControl.write(s.waterfallSettings(), value));
        } else if (this.option != null) {
            return s.withOption(this.option, value);
        } else if (this.biomeSpecific()) {
            TerrainSettings.BiomeRule r = s.rule(b);
            return s.withRule(
                b,
                new TerrainSettings.BiomeRule(
                    this == WEIGHT ? value : r.weight(),
                    this == STRETCH_X ? value : r.stretchX(),
                    this == STRETCH_Z ? value : r.stretchZ(),
                    this == BIOME_TEMPERATURE ? value : r.temperature(),
                    this == BIOME_HUMIDITY ? value : r.humidity()
                )
            );
        } else {
            TerrainSettings.Landscape l = s.landscape();
            NaturalSettings n = s.natural();
            return new TerrainSettings(
                this == TEMPERATURE ? value : s.temperature(),
                this == HUMIDITY ? value : s.humidity(),
                this == EROSION ? value : s.erosion(),
                this == SCALE ? value : s.scale(),
                this == MOUNTAINS ? value / 1500.0 : s.mountains(),
                s.biomeRules(),
                new TerrainSettings.Landscape(
                    this == RELIEF ? value : l.relief(),
                    this == RIDGE_LENGTH ? value : l.ridgeLength(),
                    this == PEAK_SHARPNESS ? value : l.peakSharpness(),
                    this == RIVER_WIDTH ? value : l.riverWidth(),
                    this == RIVER_DEPTH ? value : l.riverDepth(),
                    this == RIVER_DENSITY ? value : l.riverDensity(),
                    this == DUNE_HEIGHT ? value : l.duneHeight(),
                    this == LAKE_DENSITY ? value : l.lakeDensity(),
                    this == LAKE_RADIUS ? value : l.lakeRadius(),
                    this == LAKE_DEPTH ? value : l.lakeDepth(),
                    this == FOREST_DENSITY ? value : l.forestDensity(),
                    this == WILLOW_DENSITY ? value : l.willowDensity(),
                    this == WILLOW_SIZE ? value : l.willowSize(),
                    this == LAND_FILL ? value : l.landFill(),
                    this == LAKE_PLANT_DENSITY ? value : l.lakePlantDensity(),
                    this == FOREST_MATURITY_DISTANCE ? value : l.forestMaturityDistance()
                ),
                this == FIELD_SHRUB_DENSITY ? value : s.fieldShrubDensity(),
                new NaturalSettings(
                    this == TERRAIN_HETEROGENEITY ? value : n.terrainHeterogeneity(),
                    this == BOUNDARY_WARP ? value : n.boundaryWarp(),
                    this == FOOTHILLS ? value : n.foothills(),
                    this == SLOPE_COMPLEXITY ? value : n.slopeComplexity(),
                    this == PLAINS_MICRORELIEF ? value : n.plainsMicrorelief(),
                    this == RIVER_SINUOSITY ? value : n.riverSinuosity(),
                    this == RIVER_GRADE_VARIATION ? value : n.riverGradeVariation(),
                    this == SHORELINE_BLEND ? value : n.shorelineBlend(),
                    this == REED_DENSITY ? value : n.reedDensity(),
                    this == LOTUS_DENSITY ? value : n.lotusDensity(),
                    this == LITTORAL_DENSITY ? value : n.littoralDensity()
                ),
                s.options(),
                s.waterfalls(),
                s.caves(),
                s.algorithmVersion()
            );
        }
    }

    private enum Sign {
        ANY,
        NON_NEGATIVE,
        POSITIVE;
    }

    enum Tab {
        GEOMETRY,
        CLIMATE,
        RELIEF,
        DETAILS,
        RIVERS,
        LAKES,
        FORESTS,
        PLANTS,
        BIOMES,
        UNDERGROUND,
        CAVERNS,
        PERFORMANCE,
        UPDATES,
        OCEANS;

        String key() {
            return "tab." + this.name().toLowerCase(Locale.ROOT);
        }

        List<AtlasParameter> parameters() {
            return Arrays.stream(AtlasParameter.values())
                .filter(parameter -> parameter.tab == this)
                .sorted(Comparator.comparingInt(AtlasParameter::displayGroup))
                .toList();
        }
    }
}
