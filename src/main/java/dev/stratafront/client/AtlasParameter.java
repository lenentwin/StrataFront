package dev.stratafront.client;

import dev.stratafront.terrain.BiomeKind;
import dev.stratafront.terrain.CaveSettings.CaveControl;
import dev.stratafront.terrain.CaveSettings.FaultControl;
import dev.stratafront.terrain.CaveZoneSettings.ZoneControl;
import dev.stratafront.terrain.NaturalSettings;
import dev.stratafront.terrain.TerrainSettings;
import dev.stratafront.terrain.WaterfallSettings;
import dev.stratafront.terrain.WoodlandBiomes;
import dev.stratafront.terrain.WorldOption;
import dev.stratafront.terrain.TerrainSettings.BiomeRule;
import dev.stratafront.terrain.TerrainSettings.Landscape;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

enum AtlasParameter {
    TEMPERATURE(Tab.CLIMATE, Sign.ANY),
    HUMIDITY(Tab.CLIMATE, Sign.ANY),
    SCALE(Tab.GEOMETRY, Sign.POSITIVE),
    LAND_FILL(Tab.GEOMETRY, Sign.NON_NEGATIVE),
    SCENIC_DETAIL(Tab.RELIEF, WorldOption.SCENIC_DETAIL),
    EROSION(Tab.RELIEF, Sign.NON_NEGATIVE),
    MOUNTAINS(Tab.RELIEF, Sign.NON_NEGATIVE),
    RELIEF(Tab.RELIEF, Sign.NON_NEGATIVE),
    RIDGE_LENGTH(Tab.RELIEF, Sign.POSITIVE),
    RIDGE_SECTIONS(Tab.RELIEF, Sign.POSITIVE, WorldOption.RIDGE_SECTIONS),
    RIDGE_COUNT_MIN(Tab.RELIEF, Sign.POSITIVE, WorldOption.RIDGE_COUNT_MIN),
    RIDGE_COUNT_MAX(Tab.RELIEF, Sign.POSITIVE, WorldOption.RIDGE_COUNT_MAX),
    RIDGE_GAP_WIDTH(Tab.RELIEF, WorldOption.RIDGE_GAP_WIDTH),
    RIDGE_GAP_DEPTH(Tab.RELIEF, WorldOption.RIDGE_GAP_DEPTH),
    PEAK_SHARPNESS(Tab.RELIEF, Sign.POSITIVE),
    DUNE_HEIGHT(Tab.RELIEF, Sign.NON_NEGATIVE),
    DRY_HOLLOWS(Tab.RELIEF, WorldOption.DRY_HOLLOWS),
    LOCAL_BOULDERS(Tab.RELIEF, WorldOption.LOCAL_BOULDERS),
    TERRAIN_HETEROGENEITY(Tab.DETAILS, Sign.NON_NEGATIVE),
    BOUNDARY_WARP(Tab.DETAILS, Sign.NON_NEGATIVE),
    FOOTHILLS(Tab.DETAILS, Sign.NON_NEGATIVE),
    SLOPE_COMPLEXITY(Tab.DETAILS, Sign.NON_NEGATIVE),
    PLAINS_MICRORELIEF(Tab.DETAILS, Sign.NON_NEGATIVE),
    SHORELINE_BLEND(Tab.DETAILS, Sign.NON_NEGATIVE),
    STRATA_THICKNESS(Tab.DETAILS, Sign.POSITIVE, WorldOption.STRATA_THICKNESS),
    WATER_WIND_TRACES(Tab.DETAILS, WorldOption.WATER_WIND_TRACES),
    SPRINGS_ENABLED(Tab.DETAILS, WorldOption.SPRINGS_ENABLED),
    SPRINGS_FREQUENCY(Tab.DETAILS, Sign.NON_NEGATIVE, WorldOption.SPRINGS_FREQUENCY),
    SPRINGS_SCALE(Tab.DETAILS, Sign.POSITIVE, WorldOption.SPRINGS_SCALE),
    GULLIES_ENABLED(Tab.DETAILS, WorldOption.GULLIES_ENABLED),
    GULLIES_FREQUENCY(Tab.DETAILS, Sign.NON_NEGATIVE, WorldOption.GULLIES_FREQUENCY),
    GULLIES_SCALE(Tab.DETAILS, Sign.POSITIVE, WorldOption.GULLIES_SCALE),
    DRY_STREAMS_ENABLED(Tab.DETAILS, WorldOption.DRY_STREAMS_ENABLED),
    DRY_STREAMS_FREQUENCY(Tab.DETAILS, Sign.NON_NEGATIVE, WorldOption.DRY_STREAMS_FREQUENCY),
    DRY_STREAMS_SCALE(Tab.DETAILS, Sign.POSITIVE, WorldOption.DRY_STREAMS_SCALE),
    ALPINE_SHALLOWS(Tab.RIVERS, WorldOption.ALPINE_SHALLOWS),
    WATERFALL_STRATA(Tab.RIVERS, WorldOption.WATERFALL_STRATA),
    RIVER_WIDTH(Tab.RIVERS, Sign.NON_NEGATIVE),
    RIVER_DEPTH(Tab.RIVERS, Sign.NON_NEGATIVE),
    RIVER_DENSITY(Tab.RIVERS, Sign.NON_NEGATIVE),
    RIVER_MIN_LENGTH(Tab.RIVERS, WorldOption.RIVER_MIN_LENGTH),
    RIVER_MAX_LENGTH(Tab.RIVERS, WorldOption.RIVER_MAX_LENGTH),
    RIVER_SINUOSITY(Tab.RIVERS, Sign.NON_NEGATIVE),
    RIVER_GRADE_VARIATION(Tab.RIVERS, Sign.NON_NEGATIVE),
    LAKE_RADIUS(Tab.LAKES, Sign.NON_NEGATIVE),
    LAKE_DEPTH(Tab.LAKES, Sign.NON_NEGATIVE),
    LAKE_DENSITY(Tab.LAKES, Sign.NON_NEGATIVE),
    REED_DENSITY(Tab.LAKES, Sign.NON_NEGATIVE),
    LOTUS_DENSITY(Tab.LAKES, Sign.NON_NEGATIVE),
    LITTORAL_DENSITY(Tab.LAKES, Sign.NON_NEGATIVE),
    EDGE_CROWNS(Tab.FORESTS, WorldOption.EDGE_CROWNS),
    TREE_SILHOUETTES(Tab.FORESTS, WorldOption.TREE_SILHOUETTES),
    WOODLAND_MIX(Tab.FORESTS, WorldOption.WOODLAND_MIX),
    WOODLAND_BIOMES(Tab.FORESTS, WorldOption.WOODLAND_BIOMES),
    JUNGLE_SOIL(Tab.FORESTS, WorldOption.JUNGLE_SOIL),
    JUNGLE_FERNS(Tab.FORESTS, WorldOption.JUNGLE_FERNS),
    FOREST_DENSITY(Tab.FORESTS, Sign.NON_NEGATIVE),
    FOREST_MATURITY_DISTANCE(Tab.FORESTS, Sign.POSITIVE),
    WILLOW_DENSITY(Tab.FORESTS, Sign.NON_NEGATIVE),
    WILLOW_SIZE(Tab.FORESTS, Sign.POSITIVE),
    LAKE_PLANT_DENSITY(Tab.PLANTS, Sign.NON_NEGATIVE),
    FIELD_SHRUB_DENSITY(Tab.PLANTS, Sign.NON_NEGATIVE),
    WEIGHT(Tab.BIOMES, Sign.NON_NEGATIVE),
    STRETCH_X(Tab.BIOMES, Sign.POSITIVE),
    STRETCH_Z(Tab.BIOMES, Sign.POSITIVE),
    BIOME_TEMPERATURE(Tab.BIOMES, Sign.ANY),
    BIOME_HUMIDITY(Tab.BIOMES, Sign.ANY),
    VERTICAL_SCALE(Tab.GEOMETRY, WorldOption.VERTICAL_SCALE),
    COAST_SHELF_WIDTH(Tab.GEOMETRY, WorldOption.COAST_SHELF_WIDTH),
    COAST_ROUGHNESS(Tab.GEOMETRY, WorldOption.COAST_ROUGHNESS),
    COAST_APRON(Tab.GEOMETRY, WorldOption.COAST_APRON),
    OCEAN_RELIEF(Tab.GEOMETRY, WorldOption.OCEAN_RELIEF),
    FJORD_FREQUENCY(Tab.GEOMETRY, WorldOption.FJORD_FREQUENCY),
    COASTAL_PLATEAU_MAX(Tab.GEOMETRY, WorldOption.COASTAL_PLATEAU_MAX),
    COASTAL_FORMATION_FREQUENCY(Tab.GEOMETRY, WorldOption.COASTAL_FORMATION_FREQUENCY),
    COASTAL_FORMATION_HEIGHT(Tab.GEOMETRY, WorldOption.COASTAL_FORMATION_HEIGHT),
    LOWLAND_WAVE_SCALE(Tab.GEOMETRY, WorldOption.LOWLAND_WAVE_SCALE),
    LOWLAND_BROAD_WEIGHT(Tab.GEOMETRY, WorldOption.LOWLAND_BROAD_WEIGHT),
    LOWLAND_ROLL_WEIGHT(Tab.GEOMETRY, WorldOption.LOWLAND_ROLL_WEIGHT),
    LOWLAND_FLOOR(Tab.GEOMETRY, WorldOption.LOWLAND_FLOOR),
    DEEPSLATE_Y(Tab.GEOMETRY, WorldOption.DEEPSLATE_Y),
    MASSIF_VARIATION(Tab.RELIEF, WorldOption.MASSIF_VARIATION),
    CLIFF_FREQUENCY(Tab.RELIEF, WorldOption.CLIFF_FREQUENCY),
    CLIFF_HEIGHT(Tab.RELIEF, WorldOption.CLIFF_HEIGHT),
    SHELF_SIZE(Tab.RELIEF, WorldOption.SHELF_SIZE),
    SHELF_HEIGHT(Tab.RELIEF, WorldOption.SHELF_HEIGHT),
    SHELF_FREQUENCY(Tab.RELIEF, WorldOption.SHELF_FREQUENCY),
    GORGE_DEPTH(Tab.RELIEF, WorldOption.GORGE_DEPTH),
    GORGE_WIDTH(Tab.RELIEF, WorldOption.GORGE_WIDTH),
    VOLCANO_FREQUENCY(Tab.RELIEF, WorldOption.VOLCANO_FREQUENCY),
    ROCK_EXPOSURE(Tab.RELIEF, WorldOption.ROCK_EXPOSURE),
    SPUR_STRENGTH(Tab.RELIEF, WorldOption.SPUR_STRENGTH),
    RIVER_MIN_WIDTH(Tab.RIVERS, WorldOption.RIVER_MIN_WIDTH),
    RIVER_MEAN_WIDTH(Tab.RIVERS, WorldOption.RIVER_MEAN_WIDTH),
    RIVER_MIN_DEPTH(Tab.RIVERS, WorldOption.RIVER_MIN_DEPTH),
    RIVER_MEAN_DEPTH(Tab.RIVERS, WorldOption.RIVER_MEAN_DEPTH),
    RIVER_MAX_GRADE(Tab.RIVERS, WorldOption.RIVER_MAX_GRADE),
    RIVER_INCISION(Tab.RIVERS, WorldOption.RIVER_INCISION),
    RIVER_FLOODPLAIN(Tab.RIVERS, WorldOption.RIVER_FLOODPLAIN),
    RIVER_ASYMMETRY(Tab.RIVERS, WorldOption.RIVER_ASYMMETRY),
    RIVER_TERRACES(Tab.RIVERS, WorldOption.RIVER_TERRACES),
    FALL_CHANCE(Tab.RIVERS, WorldOption.FALL_CHANCE),
    FALL_MIN_DROP(Tab.RIVERS, WorldOption.FALL_MIN_DROP),
    FALL_MAX_DROP(Tab.RIVERS, WorldOption.FALL_MAX_DROP),
    FALL_POOL_DEPTH(Tab.RIVERS, WorldOption.FALL_POOL_DEPTH),
    WATERFALL_POOL_RADIUS(WaterfallSettings.Control.POOL_RADIUS),
    WATERFALL_PRESSURE(WaterfallSettings.Control.PRESSURE),
    CASCADE_MIN_DROP(Tab.RIVERS, WorldOption.CASCADE_MIN_DROP),
    FALL_SLOT_WIDTH(Tab.RIVERS, WorldOption.FALL_SLOT_WIDTH),
    LAKE_BAYS(Tab.LAKES, WorldOption.LAKE_BAYS),
    LAKE_ISLANDS(Tab.LAKES, WorldOption.LAKE_ISLANDS),
    LAKE_SHAPE(Tab.LAKES, WorldOption.LAKE_SHAPE),
    LAKE_SHELF(Tab.LAKES, WorldOption.LAKE_SHELF),
    LAKE_BOTTOM_RELIEF(Tab.LAKES, WorldOption.LAKE_BOTTOM_RELIEF),
    FOREST_PATCH_SCALE(Tab.FORESTS, WorldOption.FOREST_PATCH_SCALE),
    FOREST_EDGE_WIDTH(Tab.FORESTS, WorldOption.FOREST_EDGE_WIDTH),
    FOREST_AGE_POWER(Tab.FORESTS, WorldOption.FOREST_AGE_POWER),
    FOREST_OLD_SHARE(Tab.FORESTS, WorldOption.FOREST_OLD_SHARE),
    FOREST_GAPS(Tab.FORESTS, WorldOption.FOREST_GAPS),
    WILLOW_SHORE_REACH(Tab.FORESTS, WorldOption.WILLOW_SHORE_REACH),
    NATURAL_MEADOWS(Tab.PLANTS, WorldOption.NATURAL_MEADOWS),
    MEADOW_FLOWERS(Tab.PLANTS, WorldOption.MEADOW_FLOWERS),
    CATTAIL_SHARE(Tab.PLANTS, WorldOption.CATTAIL_SHARE),
    LOTUS_SHARE(Tab.PLANTS, WorldOption.LOTUS_SHARE),
    SUBMERGED_GREENS(Tab.PLANTS, WorldOption.SUBMERGED_GREENS),
    REED_HEIGHT(Tab.PLANTS, WorldOption.REED_HEIGHT),
    TEMPERATURE_NOISE_SCALE(Tab.GEOMETRY, WorldOption.TEMPERATURE_NOISE_SCALE),
    HUMIDITY_NOISE_SCALE(Tab.GEOMETRY, WorldOption.HUMIDITY_NOISE_SCALE),
    ALTITUDE_COOLING(Tab.CLIMATE, WorldOption.ALTITUDE_COOLING),
    ALTITUDE_RAIN(Tab.CLIMATE, WorldOption.ALTITUDE_RAIN),
    CONTINENTALITY(Tab.CLIMATE, WorldOption.CONTINENTALITY),
    OROGRAPHIC_MOISTURE(Tab.CLIMATE, WorldOption.OROGRAPHIC_MOISTURE),
    SNOW_LINE_Y(Tab.CLIMATE, WorldOption.SNOW_LINE_Y),
    BIOME_PATCH_SCALE(Tab.BIOMES, WorldOption.BIOME_PATCH_SCALE),
    BIOME_PATCH_WEIGHT(Tab.BIOMES, WorldOption.BIOME_PATCH_WEIGHT),
    BIOME_HABITAT_WEIGHT(Tab.BIOMES, WorldOption.BIOME_HABITAT_WEIGHT),
    BIOME_TEMPERATURE_WEIGHT(Tab.BIOMES, WorldOption.BIOME_TEMPERATURE_WEIGHT),
    BIOME_HUMIDITY_WEIGHT(Tab.BIOMES, WorldOption.BIOME_HUMIDITY_WEIGHT),
    BIOME_PEAK_THRESHOLD(Tab.BIOMES, WorldOption.BIOME_PEAK_THRESHOLD),
    VERTICAL_BIOMES(Tab.UNDERGROUND, WorldOption.VERTICAL_BIOMES),
    CAVE_ROOF_COVER(CaveControl.ROOF_COVER),
    CAVE_WATER_BUFFER(CaveControl.WATER_BUFFER),
    CAVE_RIVER_PROTECTION(Tab.UNDERGROUND, WorldOption.CAVE_RIVER_PROTECTION),
    FAULT_CHANCE(Tab.UNDERGROUND, WorldOption.FAULT_CHANCE),
    FAULT_MIN_Y(Tab.UNDERGROUND, WorldOption.FAULT_MIN_Y),
    FAULT_MAX_Y(Tab.UNDERGROUND, WorldOption.FAULT_MAX_Y),
    FAULT_SPACING(FaultControl.SPACING),
    FAULT_WIDTH(FaultControl.WIDTH),
    FAULT_DIP(FaultControl.DIP),
    FAULT_HALL_SIZE(FaultControl.HALL_SIZE),
    FAULT_END_TAPER(FaultControl.END_TAPER),
    FAULT_WAVE_FREQUENCY(FaultControl.FREQUENCY),
    FAULT_WAVE_AMPLITUDE(FaultControl.AMPLITUDE),
    FAULT_CROSS_SPACING(FaultControl.CROSS_SPACING),
    FAULT_DIP_VARIATION(FaultControl.DIP_VARIATION),
    KARST_DENSITY(Tab.UNDERGROUND, WorldOption.KARST_DENSITY),
    KARST_SIZE(Tab.UNDERGROUND, WorldOption.KARST_SIZE),
    KARST_MIN_Y(Tab.UNDERGROUND, WorldOption.KARST_MIN_Y),
    KARST_MAX_Y(Tab.UNDERGROUND, WorldOption.KARST_MAX_Y),
    CHAMBER_SCALE(Tab.UNDERGROUND, WorldOption.CHAMBER_SCALE),
    CHAMBER_CHANCE(Tab.UNDERGROUND, WorldOption.CHAMBER_CHANCE),
    CHAMBER_MIN_Y(Tab.UNDERGROUND, WorldOption.CHAMBER_MIN_Y),
    CHAMBER_MAX_Y(Tab.UNDERGROUND, WorldOption.CHAMBER_MAX_Y),
    CAVE_WATER_LAKE_CHANCE(Tab.UNDERGROUND, WorldOption.CAVE_WATER_LAKE_CHANCE),
    VADOSE_SHAFT_SCALE(Tab.UNDERGROUND, WorldOption.VADOSE_SHAFT_SCALE),
    VADOSE_SHAFT_CHANCE(Tab.UNDERGROUND, WorldOption.VADOSE_SHAFT_CHANCE),
    VADOSE_SHAFT_MIN_Y(Tab.UNDERGROUND, WorldOption.VADOSE_SHAFT_MIN_Y),
    VADOSE_SHAFT_MAX_Y(Tab.UNDERGROUND, WorldOption.VADOSE_SHAFT_MAX_Y),
    SEA_CAVE_SCALE(Tab.UNDERGROUND, WorldOption.SEA_CAVE_SCALE),
    SEA_CAVE_CHANCE(Tab.UNDERGROUND, WorldOption.SEA_CAVE_CHANCE),
    SEA_CAVE_MIN_Y(Tab.UNDERGROUND, WorldOption.SEA_CAVE_MIN_Y),
    SEA_CAVE_MAX_Y(Tab.UNDERGROUND, WorldOption.SEA_CAVE_MAX_Y),
    CAVE_RIVER_CHANCE(Tab.UNDERGROUND, WorldOption.CAVE_RIVER_CHANCE),
    CAVE_RIVER_ROOF(Tab.UNDERGROUND, WorldOption.CAVE_RIVER_ROOF),
    CAVE_RIVER_AIR(Tab.UNDERGROUND, WorldOption.CAVE_RIVER_AIR),
    CAVE_RIVER_WIDTH(Tab.UNDERGROUND, WorldOption.CAVE_RIVER_WIDTH),
    CAVE_POCKETS(Tab.UNDERGROUND, WorldOption.CAVE_POCKETS),
    KARST_ENTRANCE_CHANCE(Tab.UNDERGROUND, WorldOption.KARST_ENTRANCE_CHANCE),
    ENTRANCE_RIVER_RELIEF(CaveControl.ENTRANCE_RIVER_RELIEF),
    ENTRANCE_MEGA_RELIEF(CaveControl.ENTRANCE_MEGA_RELIEF),
    ENTRANCE_MEGA_DIAMETER(CaveControl.ENTRANCE_MEGA_DIAMETER),
    ENTRANCE_MEGA_CHANCE(CaveControl.ENTRANCE_MEGA_CHANCE),
    MOUNTAIN_CAVE_SCALE(Tab.CAVERNS, WorldOption.MOUNTAIN_CAVE_SCALE),
    MOUNTAIN_CAVE_CHANCE(Tab.CAVERNS, WorldOption.MOUNTAIN_CAVE_CHANCE),
    MOUNTAIN_CAVE_MIN_Y(Tab.CAVERNS, WorldOption.MOUNTAIN_CAVE_MIN_Y),
    MOUNTAIN_CAVE_MAX_Y(Tab.CAVERNS, WorldOption.MOUNTAIN_CAVE_MAX_Y),
    MOUNTAIN_CAVE_PORTAL_SCALE(Tab.CAVERNS, WorldOption.MOUNTAIN_CAVE_PORTAL_SCALE),
    GLACIAL_CAVE_SCALE(Tab.CAVERNS, WorldOption.GLACIAL_CAVE_SCALE),
    GLACIAL_CAVE_CHANCE(Tab.CAVERNS, WorldOption.GLACIAL_CAVE_CHANCE),
    GLACIAL_CAVE_MIN_Y(Tab.CAVERNS, WorldOption.GLACIAL_CAVE_MIN_Y),
    GLACIAL_CAVE_MAX_Y(Tab.CAVERNS, WorldOption.GLACIAL_CAVE_MAX_Y),
    GLACIAL_CAVE_PORTAL_SCALE(Tab.CAVERNS, WorldOption.GLACIAL_CAVE_PORTAL_SCALE),
    LAVA_LAKE_CHANCE(Tab.CAVERNS, WorldOption.LAVA_LAKE_CHANCE),
    LAVA_LAKE_MIN_Y(Tab.CAVERNS, WorldOption.LAVA_LAKE_MIN_Y),
    LAVA_LAKE_MAX_Y(Tab.CAVERNS, WorldOption.LAVA_LAKE_MAX_Y),
    LAVA_TUBE_SCALE(Tab.CAVERNS, WorldOption.LAVA_TUBE_SCALE),
    LAVA_TUBE_CHANCE(Tab.CAVERNS, WorldOption.LAVA_TUBE_CHANCE),
    LAVA_TUBE_MIN_Y(Tab.CAVERNS, WorldOption.LAVA_TUBE_MIN_Y),
    LAVA_TUBE_MAX_Y(Tab.CAVERNS, WorldOption.LAVA_TUBE_MAX_Y),
    MANTLE_CAVERN_SCALE(Tab.CAVERNS, WorldOption.MANTLE_CAVERN_SCALE),
    MANTLE_CAVERN_CHANCE(Tab.CAVERNS, WorldOption.MANTLE_CAVERN_CHANCE),
    MANTLE_MIN_Y(Tab.CAVERNS, WorldOption.MANTLE_MIN_Y),
    MANTLE_MAX_Y(Tab.CAVERNS, WorldOption.MANTLE_MAX_Y),
    MANTLE_LAVA_DEPTH(Tab.CAVERNS, WorldOption.MANTLE_LAVA_DEPTH),
    MEGACAVERN_ROOF_COVER(Tab.CAVERNS, CaveControl.MEGACAVERN_ROOF_COVER),
    MEGACAVERN_SCALE(Tab.CAVERNS, CaveControl.MEGACAVERN_SCALE),
    MEGACAVERN_HEIGHT(Tab.CAVERNS, CaveControl.MEGACAVERN_HEIGHT),
    MEGACAVERN_PILLAR_CHANCE(Tab.CAVERNS, CaveControl.MEGACAVERN_PILLAR_CHANCE),
    MEGACAVERN_LAVA_OFFSET(Tab.CAVERNS, CaveControl.MEGACAVERN_LAVA_OFFSET),
    CAVE_MOSS(Tab.CAVERNS, WorldOption.CAVE_MOSS),
    CAVE_LICHEN(Tab.CAVERNS, WorldOption.CAVE_LICHEN),
    CAVE_DRIPSTONE(Tab.CAVERNS, WorldOption.CAVE_DRIPSTONE),
    CAVE_WETNESS(Tab.CAVERNS, WorldOption.CAVE_WETNESS),
    CAVE_VINES(Tab.CAVERNS, WorldOption.CAVE_VINES),
    CAVE_ICICLES(Tab.CAVERNS, WorldOption.CAVE_ICICLES),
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
    HIGH_ORE_CHANCE(Tab.CAVERNS, WorldOption.HIGH_ORE_CHANCE),
    HIGH_ORE_MIN_Y(Tab.CAVERNS, WorldOption.HIGH_ORE_MIN_Y),
    HYDRO_SURVEY_STEPS(Tab.PERFORMANCE, WorldOption.HYDRO_SURVEY_STEPS),
    HYDRO_SMOOTH_PASSES(Tab.PERFORMANCE, WorldOption.HYDRO_SMOOTH_PASSES),
    TERRAIN_DETAIL(Tab.PERFORMANCE, WorldOption.TERRAIN_DETAIL),
    HYDRO_GRID_SPACING(Tab.PERFORMANCE, WorldOption.HYDRO_GRID_SPACING);

    enum Tab {
        GEOMETRY, CLIMATE, RELIEF, DETAILS, RIVERS, LAKES, FORESTS, PLANTS, BIOMES, UNDERGROUND, CAVERNS, PERFORMANCE;

        String key() {
            return "tab." + name().toLowerCase(Locale.ROOT);
        }

        List<AtlasParameter> parameters() {
            return Arrays.stream(AtlasParameter.values()).filter(parameter -> parameter.tab == this).toList();
        }
    }

    private enum Sign { ANY, NON_NEGATIVE, POSITIVE }

    private static final double NOMINAL_MOUNTAIN_HEIGHT = 1500;
    private final Tab tab;
    private final Sign sign;
    private final String key;
    private final WorldOption option;
    private final FaultControl faultControl;
    private final CaveControl caveControl;
    private final ZoneControl zoneControl;
    private final WaterfallSettings.Control waterfallControl;

    AtlasParameter(Tab tab, Sign sign) {
        this(tab, sign, null);
    }

    AtlasParameter(Tab tab, WorldOption option) {
        this(tab, option.signed() ? Sign.ANY : Sign.NON_NEGATIVE, option);
    }

    AtlasParameter(Tab tab, Sign sign, WorldOption option) {
        this(tab, sign, option, null, null, null, null);
    }

    AtlasParameter(FaultControl faultControl) {
        this(Tab.UNDERGROUND, Sign.NON_NEGATIVE, null, faultControl, null, null, null);
    }

    AtlasParameter(CaveControl caveControl) {
        this(Tab.UNDERGROUND, caveControl);
    }

    AtlasParameter(Tab tab, CaveControl caveControl) {
        this(tab, Sign.NON_NEGATIVE, null, null, caveControl, null, null);
    }

    AtlasParameter(ZoneControl zoneControl) {
        this(Tab.CAVERNS, Sign.ANY, null, null, null, zoneControl, null);
    }

    AtlasParameter(WaterfallSettings.Control waterfallControl) {
        this(Tab.RIVERS, Sign.NON_NEGATIVE, null, null, null, null, waterfallControl);
    }

    AtlasParameter(Tab tab, Sign sign, WorldOption option, FaultControl faultControl, CaveControl caveControl,
                   ZoneControl zoneControl, WaterfallSettings.Control waterfallControl) {
        this.tab = tab;
        this.option = option;
        this.sign = sign;
        this.faultControl = faultControl;
        this.caveControl = caveControl;
        this.zoneControl = zoneControl;
        this.waterfallControl = waterfallControl;
        key = name().toLowerCase(Locale.ROOT);
    }

    Tab tab() {
        return tab;
    }

    boolean biomeSpecific() {
        return tab == Tab.BIOMES && option == null;
    }

    boolean inheritedFromShield(BiomeKind biome) {
        return biomeSpecific() && this != WEIGHT && WoodlandBiomes.isWoodland(biome);
    }

    boolean woodlandWeight(BiomeKind biome) {
        return this == WEIGHT && WoodlandBiomes.isWoodland(biome);
    }

    String key() {
        return key;
    }

    boolean isToggle() {
        return option != null && option.isToggle();
    }

    double parseDraft(String text) {
        double value = Double.parseDouble(text.strip().replace(',', '.'));
        if (!accepts(value)) throw new NumberFormatException();
        return value;
    }

    boolean accepts(double value) {
        if (faultControl != null) return faultControl.accepts(value);
        if (caveControl != null) return caveControl.accepts(value);
        if (zoneControl != null) return zoneControl.accepts(value);
        if (waterfallControl != null) return waterfallControl.accepts(value);
        if (isToggle()) return option.accepts(value);
        if (option == WorldOption.OROGRAPHIC_MOISTURE || option == WorldOption.FJORD_FREQUENCY) return value >= 0 && value <= 1;
        if (option == WorldOption.SPRINGS_FREQUENCY || option == WorldOption.GULLIES_FREQUENCY
            || option == WorldOption.DRY_STREAMS_FREQUENCY) return Double.isFinite(value) && value >= 0 && value <= 4;
        if (option == WorldOption.SPRINGS_SCALE || option == WorldOption.GULLIES_SCALE
            || option == WorldOption.DRY_STREAMS_SCALE) return Double.isFinite(value) && value >= 0.35 && value <= 2.5;
        if (option == WorldOption.RIDGE_SECTIONS) return value >= 1 && value <= 24 && value == Math.rint(value);
        return Double.isFinite(value) && switch (sign) {
            case ANY -> true;
            case NON_NEGATIVE -> value >= 0;
            case POSITIVE -> value > 0;
        };
    }

    double read(TerrainSettings s, BiomeKind b) {
        if (faultControl != null) return faultControl.read(s.caves());
        if (caveControl != null) return caveControl.read(s.caves());
        if (zoneControl != null) return zoneControl.read(s.caves());
        if (waterfallControl != null) return waterfallControl.read(s.waterfallSettings());
        if (option != null) {
            if (s.waterfalls().isPresent()) {
                WaterfallSettings w = s.waterfallSettings();
                return switch (option) {
                    case FALL_CHANCE -> w.chance();
                    case FALL_MIN_DROP -> w.minimumDrop();
                    case FALL_MAX_DROP -> w.maximumDrop();
                    case FALL_POOL_DEPTH -> w.poolDepth();
                    case FALL_SLOT_WIDTH -> w.width();
                    default -> s.option(option);
                };
            }
            return s.option(option);
        }
        Landscape l = s.landscape();
        NaturalSettings n = s.natural();
        return switch (this) {
            case TEMPERATURE -> s.temperature();
            case HUMIDITY -> s.humidity();
            case SCALE -> s.scale();
            case LAND_FILL -> l.landFill();
            case EROSION -> s.erosion();
            case MOUNTAINS -> s.mountains() > Double.MAX_VALUE / NOMINAL_MOUNTAIN_HEIGHT ? Double.MAX_VALUE :
                s.mountains() * NOMINAL_MOUNTAIN_HEIGHT;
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
            case RIVER_SINUOSITY -> n.riverSinuosity();
            case RIVER_GRADE_VARIATION -> n.riverGradeVariation();
            case REED_DENSITY -> n.reedDensity();
            case LOTUS_DENSITY -> n.lotusDensity();
            case LITTORAL_DENSITY -> n.littoralDensity();
            case RIVER_WIDTH -> l.riverWidth();
            case RIVER_DEPTH -> l.riverDepth();
            case RIVER_DENSITY -> l.riverDensity();
            case LAKE_RADIUS -> l.lakeRadius();
            case LAKE_DEPTH -> l.lakeDepth();
            case LAKE_DENSITY -> l.lakeDensity();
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
            default -> throw new IllegalStateException(name());
        };
    }

    TerrainSettings write(TerrainSettings s, BiomeKind b, double value) {
        if (faultControl != null) return s.withCaves(faultControl.write(s.caves(), value));
        if (caveControl != null) return s.withCaves(caveControl.write(s.caves(), value));
        if (zoneControl != null) return s.withCaves(zoneControl.write(s.caves(), value));
        if (waterfallControl != null) return s.withWaterfalls(waterfallControl.write(s.waterfallSettings(), value));
        if (option != null) return s.withOption(option, value);
        if (biomeSpecific()) {
            BiomeRule r = s.rule(b);
            return s.withRule(b, new BiomeRule(
                this == WEIGHT ? value : r.weight(),
                this == STRETCH_X ? value : r.stretchX(),
                this == STRETCH_Z ? value : r.stretchZ(),
                this == BIOME_TEMPERATURE ? value : r.temperature(),
                this == BIOME_HUMIDITY ? value : r.humidity()));
        }
        Landscape l = s.landscape();
        NaturalSettings n = s.natural();
        return new TerrainSettings(
            this == TEMPERATURE ? value : s.temperature(),
            this == HUMIDITY ? value : s.humidity(),
            this == EROSION ? value : s.erosion(),
            this == SCALE ? value : s.scale(),
            this == MOUNTAINS ? value / NOMINAL_MOUNTAIN_HEIGHT : s.mountains(),
            s.biomeRules(), new Landscape(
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
                this == FOREST_MATURITY_DISTANCE ? value : l.forestMaturityDistance()),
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
                this == LITTORAL_DENSITY ? value : n.littoralDensity()), s.options(), s.waterfalls(), s.caves(), s.algorithmVersion());
    }
}
