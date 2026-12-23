package dev.stratafront.client;

import dev.stratafront.terrain.BiomeKind;
import dev.stratafront.terrain.RegionalBiomes;
import dev.stratafront.terrain.TerrainSettings;
import dev.stratafront.terrain.TerrainSettings.BiomeRule;
import dev.stratafront.terrain.WoodlandBiomes;
import java.util.Locale;

import static dev.stratafront.client.AtlasParameter.*;

/**
 * Curated, deeply tuned built-in world presets. Each preset pairs its own full terrain,
 * hydrology, underground-river, waterfall, entrance-relief, cave-network, and forest
 * configuration with a matching {@link AtlasHeightTier}.
 */
enum AtlasPreset {
    STRATAFRONT(AtlasHeightTier.STANDARD, false),
    CHILL(AtlasHeightTier.STANDARD, false),
    SMALL_WORLD(AtlasHeightTier.COMPACT, false),
    EXTENDED(AtlasHeightTier.EXTENDED, false),
    GIGAPHILIA(AtlasHeightTier.ABYSS_4K, true),
    EXTREME_HILLS(AtlasHeightTier.TALL, false),
    INFINITE_PLAINS(AtlasHeightTier.COMPACT, false);

    private final AtlasHeightTier heightTier;
    private final boolean heavyWarning;

    AtlasPreset(AtlasHeightTier heightTier, boolean heavyWarning) {
        this.heightTier = heightTier;
        this.heavyWarning = heavyWarning;
    }

    AtlasHeightTier heightTier() {
        return heightTier;
    }

    boolean hasHeavyWarning() {
        return heavyWarning;
    }

    String titleKey() {
        return "stratafront_wgo.preset." + name().toLowerCase(Locale.ROOT);
    }

    String descriptionKey() {
        return "stratafront_wgo.preset." + name().toLowerCase(Locale.ROOT) + ".desc";
    }

    TerrainSettings settings() {
        return switch (this) {
            // Base Stratafront preset: grander, taller mountains (~1400-1650m peaks inside -64..1728),
            // wider foothills & 7.4km multi-chain ridges, plus all experimental features & microgeomorphology enabled.
            case STRATAFRONT -> withAllExperimental(profile(
                at(ISLAND_PROFILE, 5), // Pangaea
                at(VERTICAL_SCALE, 1.12),
                at(AtlasParameter.MOUNTAINS, 2460),
                at(RELIEF, 1.22),
                at(RIDGE_LENGTH, 11200),
                at(RIDGE_COUNT_MIN, 2),
                at(RIDGE_COUNT_MAX, 3),
                at(PEAK_SHARPNESS, 2.0),
                at(FOOTHILLS, 1.65),
                at(MASSIF_VARIATION, 1.25),
                at(SPUR_STRENGTH, 1.55),
                at(SLOPE_COMPLEXITY, 0.90),
                at(CLIFF_FREQUENCY, 0.45),
                at(CLIFF_HEIGHT, 88),
                at(GORGE_DEPTH, 56),
                at(GORGE_WIDTH, 1.15),
                at(STRATA_THICKNESS, 76),
                at(SNOW_LINE_Y, 585),
                at(BIOME_PEAK_THRESHOLD, 575),
                at(KARST_ENTRANCE_CHANCE, 0.16),
                at(ENTRANCE_MEGA_CHANCE, 0.07),
                at(MOUNTAIN_CAVE_MAX_Y, 1640),
                at(MOUNTAIN_CAVE_PORTAL_SCALE, 1.0),
                at(GLACIAL_CAVE_MAX_Y, 1680),
                at(GLACIAL_CAVE_PORTAL_SCALE, 1.0)
            ), 0.75, 0.65, 1.0, 1.0, 1.0, 1.0, 1.0, 1.0);

            // Balanced, comfortable exploration world: smooth ~1100m mountains, scenic valleys, huge navigable caves.
            case CHILL -> withAllExperimental(profile(
                at(ISLAND_PROFILE, 6), // Inland Seas
                at(SCALE, 1.25),
                at(VERTICAL_SCALE, 1.0),
                at(LAND_FILL, 0),
                at(AtlasParameter.MOUNTAINS, 1100),
                at(RELIEF, 0.90),
                at(EROSION, 0.78),
                at(RIDGE_LENGTH, 4400),
                at(RIDGE_SECTIONS, 2),
                at(RIDGE_COUNT_MIN, 2),
                at(RIDGE_COUNT_MAX, 3),
                at(COASTAL_PLATEAU_MAX, 42),
                at(RIDGE_GAP_WIDTH, 320),
                at(PEAK_SHARPNESS, 0.95),
                at(MASSIF_VARIATION, 0.85),
                at(CLIFF_FREQUENCY, 0.42),
                at(CLIFF_HEIGHT, 68),
                at(GORGE_DEPTH, 58),
                at(SPUR_STRENGTH, 0.85),
                at(ROCK_EXPOSURE, 0.85),
                at(SNOW_LINE_Y, 490),
                at(BIOME_PEAK_THRESHOLD, 480),
                at(DEEPSLATE_Y, -12),
                // Rivers, waterfalls & lakes
                at(RIVER_WIDTH, 125),
                at(RIVER_DEPTH, 14),
                at(RIVER_DENSITY, 1.0),
                at(RIVER_MIN_LENGTH, 2500),
                at(RIVER_INCISION, 28),
                at(RIVER_FLOODPLAIN, 1.95),
                at(RIVER_MAX_GRADE, 0.36),
                at(FALL_CHANCE, 0.72),
                at(FALL_MAX_DROP, 72),
                at(FALL_SLOT_WIDTH, 11),
                at(FALL_POOL_DEPTH, 1.1),
                at(WATERFALL_POOL_RADIUS, 15),
                at(WATERFALL_PRESSURE, 1.0),
                at(LAKE_DENSITY, 1.25),
                at(LAKE_RADIUS, 240),
                at(LAKE_DEPTH, 15),
                // Underground rivers & entrance relief limits scaled to 125m rivers
                at(CAVE_RIVER_CHANCE, 0.88),
                at(CAVE_RIVER_WIDTH, 28),
                at(CAVE_RIVER_AIR, 16),
                at(CAVE_RIVER_ROOF, 18),
                at(CAVE_RIVER_PROTECTION, 1.15),
                at(ENTRANCE_RIVER_RELIEF, 36),
                at(ENTRANCE_MEGA_RELIEF, 80),
                at(ENTRANCE_MEGA_DIAMETER, 68),
                at(ENTRANCE_MEGA_CHANCE, 0.06),
                at(KARST_ENTRANCE_CHANCE, 0.16),
                // Large interconnected caves + rare sealed lava vaults
                at(CAVE_ROOF_COVER, 11),
                at(CAVE_WATER_BUFFER, 5),
                at(FAULT_SPACING, 300),
                at(FAULT_WIDTH, 11),
                at(FAULT_HALL_SIZE, 34),
                at(FAULT_MAX_Y, 320),
                at(KARST_DENSITY, 1.25),
                at(KARST_SIZE, 1.45),
                at(KARST_MAX_Y, 220),
                at(CHAMBER_SCALE, 1.45),
                at(CHAMBER_CHANCE, 0.44),
                at(CHAMBER_MAX_Y, 260),
                at(VADOSE_SHAFT_SCALE, 1.35),
                at(VADOSE_SHAFT_CHANCE, 0.38),
                at(VADOSE_SHAFT_MAX_Y, 240),
                at(MOUNTAIN_CAVE_SCALE, 1.35),
                at(MOUNTAIN_CAVE_MAX_Y, 1060),
                at(MOUNTAIN_CAVE_PORTAL_SCALE, 0.95),
                at(GLACIAL_CAVE_SCALE, 1.30),
                at(GLACIAL_CAVE_MAX_Y, 1080),
                at(GLACIAL_CAVE_PORTAL_SCALE, 0.95),
                at(MANTLE_CAVERN_SCALE, 1.35),
                at(MANTLE_CAVERN_CHANCE, 0.30),
                at(LAVA_LAKE_CHANCE, 0.34),
                // Forests & flora (<= 0.66)
                at(FOREST_DENSITY, 0.62),
                at(WILLOW_DENSITY, 0.85),
                at(LAKE_PLANT_DENSITY, 1.15),
                at(FIELD_SHRUB_DENSITY, 0.90)
            ), 0.65, 0.55, 1.15, 1.0, 0.75, 0.90, 0.85, 0.95);

            // Compact casual world (-64..704): cozy ~600m peaks, short travel distances, normal-sized connected caves.
            case SMALL_WORLD -> withAllExperimental(profile(
                at(ISLAND_PROFILE, 3), // Mixed
                at(SCALE, 0.48),
                at(VERTICAL_SCALE, 1.0),
                at(LAND_FILL, 0),
                at(AtlasParameter.MOUNTAINS, 600),
                at(RELIEF, 0.78),
                at(EROSION, 0.68),
                at(RIDGE_LENGTH, 1900),
                at(RIDGE_SECTIONS, 2),
                at(RIDGE_COUNT_MIN, 1),
                at(RIDGE_COUNT_MAX, 2),
                at(COASTAL_PLATEAU_MAX, 38),
                at(RIDGE_GAP_WIDTH, 160),
                at(PEAK_SHARPNESS, 1.05),
                at(MASSIF_VARIATION, 0.80),
                at(CLIFF_FREQUENCY, 0.38),
                at(CLIFF_HEIGHT, 48),
                at(GORGE_DEPTH, 42),
                at(SPUR_STRENGTH, 0.80),
                at(SNOW_LINE_Y, 355),
                at(BIOME_PEAK_THRESHOLD, 335),
                at(DEEPSLATE_Y, -8),
                at(HIGH_ORE_MIN_Y, 140),
                // Cozy rivers, waterfalls & lakes
                at(RIVER_WIDTH, 46),
                at(RIVER_DEPTH, 9),
                at(RIVER_DENSITY, 1.05),
                at(RIVER_MIN_LENGTH, 0),
                at(RIVER_INCISION, 18),
                at(RIVER_FLOODPLAIN, 1.45),
                at(RIVER_MAX_GRADE, 0.38),
                at(FALL_CHANCE, 0.70),
                at(FALL_MAX_DROP, 42),
                at(FALL_SLOT_WIDTH, 7),
                at(FALL_POOL_DEPTH, 0.85),
                at(WATERFALL_POOL_RADIUS, 9),
                at(WATERFALL_PRESSURE, 0.85),
                at(LAKE_DENSITY, 1.05),
                at(LAKE_RADIUS, 105),
                at(LAKE_DEPTH, 10),
                // Compact underground rivers & gentle relief limits
                at(CAVE_RIVER_CHANCE, 0.82),
                at(CAVE_RIVER_WIDTH, 14),
                at(CAVE_RIVER_AIR, 9),
                at(CAVE_RIVER_ROOF, 11),
                at(CAVE_RIVER_PROTECTION, 1.0),
                at(ENTRANCE_RIVER_RELIEF, 18),
                at(ENTRANCE_MEGA_RELIEF, 42),
                at(ENTRANCE_MEGA_DIAMETER, 38),
                at(ENTRANCE_MEGA_CHANCE, 0.05),
                at(KARST_ENTRANCE_CHANCE, 0.14),
                // Normal-sized connected caves (the ONLY preset without giant caverns)
                at(CAVE_ROOF_COVER, 9),
                at(CAVE_WATER_BUFFER, 4),
                at(FAULT_SPACING, 290),
                at(FAULT_WIDTH, 6.5),
                at(FAULT_HALL_SIZE, 18),
                at(FAULT_MAX_Y, 200),
                at(KARST_DENSITY, 1.05),
                at(KARST_SIZE, 0.88),
                at(KARST_MAX_Y, 150),
                at(CHAMBER_SCALE, 0.85),
                at(CHAMBER_CHANCE, 0.34),
                at(CHAMBER_MAX_Y, 190),
                at(VADOSE_SHAFT_SCALE, 0.85),
                at(VADOSE_SHAFT_CHANCE, 0.34),
                at(VADOSE_SHAFT_MAX_Y, 170),
                at(SEA_CAVE_SCALE, 0.85),
                at(MOUNTAIN_CAVE_SCALE, 0.82),
                at(MOUNTAIN_CAVE_MIN_Y, 72),
                at(MOUNTAIN_CAVE_MAX_Y, 560),
                at(MOUNTAIN_CAVE_PORTAL_SCALE, 0.75),
                at(GLACIAL_CAVE_SCALE, 0.80),
                at(GLACIAL_CAVE_MIN_Y, 180),
                at(GLACIAL_CAVE_MAX_Y, 590),
                at(GLACIAL_CAVE_PORTAL_SCALE, 0.75),
                at(LAVA_TUBE_SCALE, 0.85),
                at(MANTLE_CAVERN_SCALE, 0.85),
                at(MANTLE_CAVERN_CHANCE, 0.28),
                at(LAVA_LAKE_CHANCE, 0.32),
                // Forests & flora (<= 0.66)
                at(FOREST_DENSITY, 0.58),
                at(FOREST_PATCH_SCALE, 0.72),
                at(WILLOW_DENSITY, 0.65),
                at(FIELD_SHRUB_DENSITY, 0.78)
            ), 0.55, 0.45, 0.80, 0.78, 0.72, 0.75, 0.75, 0.78);

            // Extended ~2K world (-256..2032, height 2288): stepping stone toward Gigaphilia with deep megacaverns.
            case EXTENDED -> withAllExperimental(profile(
                at(ISLAND_PROFILE, 1), // Continental
                at(SCALE, 2.6),
                at(VERTICAL_SCALE, 1.15),
                at(LAND_FILL, 0),
                at(AtlasParameter.MOUNTAINS, 1880),
                at(RELIEF, 1.18),
                at(EROSION, 0.52),
                at(RIDGE_LENGTH, 7600),
                at(RIDGE_SECTIONS, 2),
                at(RIDGE_COUNT_MIN, 3),
                at(RIDGE_COUNT_MAX, 4),
                at(COASTAL_PLATEAU_MAX, 60),
                at(RIDGE_GAP_WIDTH, 640),
                at(PEAK_SHARPNESS, 2.15),
                at(MASSIF_VARIATION, 1.25),
                at(CLIFF_FREQUENCY, 0.64),
                at(CLIFF_HEIGHT, 135),
                at(GORGE_DEPTH, 125),
                at(GORGE_WIDTH, 1.25),
                at(SPUR_STRENGTH, 1.25),
                at(SNOW_LINE_Y, 680),
                at(BIOME_PEAK_THRESHOLD, 650),
                at(DEEPSLATE_Y, -48),
                at(STRATA_THICKNESS, 48),
                at(HIGH_ORE_MIN_Y, 240),
                // Grand rivers, tall waterfalls & huge lakes
                at(RIVER_WIDTH, 320),
                at(RIVER_DEPTH, 28),
                at(RIVER_DENSITY, 1.0),
                at(RIVER_MIN_LENGTH, 13000),
                at(RIVER_INCISION, 56),
                at(RIVER_FLOODPLAIN, 2.15),
                at(RIVER_MAX_GRADE, 0.48),
                at(FALL_CHANCE, 0.88),
                at(FALL_MAX_DROP, 148),
                at(FALL_SLOT_WIDTH, 22),
                at(FALL_POOL_DEPTH, 1.8),
                at(WATERFALL_POOL_RADIUS, 28),
                at(WATERFALL_PRESSURE, 1.35),
                at(LAKE_DENSITY, 1.05),
                at(LAKE_RADIUS, 920),
                at(LAKE_DEPTH, 28),
                // Massive vaulted underground rivers & generous entrance relief limits
                at(CAVE_RIVER_CHANCE, 0.94),
                at(CAVE_RIVER_WIDTH, 72),
                at(CAVE_RIVER_AIR, 32),
                at(CAVE_RIVER_ROOF, 38),
                at(CAVE_RIVER_PROTECTION, 1.60),
                at(ENTRANCE_RIVER_RELIEF, 78),
                at(ENTRANCE_MEGA_RELIEF, 140),
                at(ENTRANCE_MEGA_DIAMETER, 104),
                at(ENTRANCE_MEGA_CHANCE, 0.08),
                at(KARST_ENTRANCE_CHANCE, 0.16),
                // Very large interconnected caves spanning -256..2032 + deep sealed lava vaults
                at(CAVE_ROOF_COVER, 16),
                at(CAVE_WATER_BUFFER, 8),
                at(FAULT_SPACING, 270),
                at(FAULT_WIDTH, 16),
                at(FAULT_HALL_SIZE, 48),
                at(FAULT_MIN_Y, -240),
                at(FAULT_MAX_Y, 620),
                at(KARST_DENSITY, 1.45),
                at(KARST_SIZE, 2.05),
                at(KARST_MIN_Y, -220),
                at(KARST_MAX_Y, 440),
                at(CHAMBER_SCALE, 2.05),
                at(CHAMBER_CHANCE, 0.52),
                at(CHAMBER_MIN_Y, -220),
                at(CHAMBER_MAX_Y, 520),
                at(VADOSE_SHAFT_SCALE, 1.85),
                at(VADOSE_SHAFT_CHANCE, 0.48),
                at(VADOSE_SHAFT_MIN_Y, -220),
                at(VADOSE_SHAFT_MAX_Y, 480),
                at(SEA_CAVE_SCALE, 1.45),
                at(MOUNTAIN_CAVE_SCALE, 1.95),
                at(MOUNTAIN_CAVE_MIN_Y, 90),
                at(MOUNTAIN_CAVE_MAX_Y, 1900),
                at(MOUNTAIN_CAVE_PORTAL_SCALE, 1.10),
                at(GLACIAL_CAVE_SCALE, 1.90),
                at(GLACIAL_CAVE_MIN_Y, 260),
                at(GLACIAL_CAVE_MAX_Y, 1950),
                at(GLACIAL_CAVE_PORTAL_SCALE, 1.10),
                at(LAVA_TUBE_SCALE, 1.60),
                at(LAVA_TUBE_MIN_Y, -180),
                at(LAVA_TUBE_MAX_Y, 80),
                at(MANTLE_CAVERN_SCALE, 1.85),
                at(MANTLE_CAVERN_CHANCE, 0.30),
                at(MANTLE_MIN_Y, -248),
                at(MANTLE_MAX_Y, -140),
                at(MANTLE_LAVA_DEPTH, 12),
                at(LAVA_LAKE_CHANCE, 0.34),
                at(MEGACAVERN_ROOF_COVER, 64),
                at(MEGACAVERN_SCALE, 640),
                at(MEGACAVERN_HEIGHT, 108),
                at(MEGACAVERN_PILLAR_CHANCE, 0.36),
                at(MEGACAVERN_LAVA_OFFSET, 28),
                // Forests & flora (<= 0.66)
                at(FOREST_DENSITY, 0.64),
                at(FOREST_PATCH_SCALE, 1.35),
                at(WILLOW_DENSITY, 0.72),
                at(FIELD_SHRUB_DENSITY, 0.85)
            ), 0.80, 0.70, 1.05, 1.12, 1.10, 1.12, 1.10, 1.15);

            // GIGAPHILIA 4K (-304..+3792, height 4096 — powered by StrataFront's Y=2032 bypass!):
            // Redirects ~1760 blocks of excessive underground void straight into the sky for colossal 2600..3550m alpine
            // massifs & stratovolcanoes while keeping deep, navigable -304m cave networks you can actually escape from!
            case GIGAPHILIA -> withAllExperimental(profile(
                at(ISLAND_PROFILE, 11), // Rift
                at(SCALE, 3.5),
                at(VERTICAL_SCALE, 1.85),
                at(LAND_FILL, 0),
                at(AtlasParameter.MOUNTAINS, 3500),
                at(RELIEF, 1.45),
                at(EROSION, 0.56),
                at(RIDGE_LENGTH, 11500),
                at(RIDGE_SECTIONS, 2),
                at(RIDGE_COUNT_MIN, 3),
                at(RIDGE_COUNT_MAX, 4),
                at(COASTAL_PLATEAU_MAX, 72),
                at(RIDGE_GAP_WIDTH, 920),
                at(PEAK_SHARPNESS, 2.25),
                at(MASSIF_VARIATION, 1.45),
                at(CLIFF_FREQUENCY, 0.72),
                at(CLIFF_HEIGHT, 240),
                at(SHELF_SIZE, 1.55),
                at(SHELF_HEIGHT, 92),
                at(GORGE_DEPTH, 215),
                at(GORGE_WIDTH, 1.65),
                at(SPUR_STRENGTH, 1.50),
                at(VOLCANO_FREQUENCY, 0.72),
                at(OCEAN_RELIEF, 1.35),
                at(SNOW_LINE_Y, 1050),
                at(BIOME_PEAK_THRESHOLD, 950),
                at(DEEPSLATE_Y, -48),
                at(STRATA_THICKNESS, 72),
                at(HIGH_ORE_MIN_Y, 420),
                // Continental mega-rivers (460m wide, >=18km long), giant waterfalls & inland seas (1550m radius)
                at(RIVER_WIDTH, 460),
                at(RIVER_DEPTH, 42),
                at(RIVER_DENSITY, 1.0),
                at(RIVER_MIN_LENGTH, 18000),
                at(RIVER_MIN_WIDTH, 14),
                at(RIVER_INCISION, 88),
                at(RIVER_FLOODPLAIN, 2.60),
                at(RIVER_MAX_GRADE, 0.55),
                at(FALL_CHANCE, 0.90),
                at(FALL_MIN_DROP, 12),
                at(FALL_MAX_DROP, 260),
                at(FALL_SLOT_WIDTH, 34),
                at(FALL_POOL_DEPTH, 2.8),
                at(WATERFALL_POOL_RADIUS, 44),
                at(WATERFALL_PRESSURE, 1.75),
                at(LAKE_DENSITY, 0.95),
                at(LAKE_RADIUS, 1550),
                at(LAKE_DEPTH, 44),
                // Colossal vaulted underground rivers & 118-block river-entrance relief limit
                at(CAVE_RIVER_CHANCE, 0.96),
                at(CAVE_RIVER_WIDTH, 124),
                at(CAVE_RIVER_AIR, 50),
                at(CAVE_RIVER_ROOF, 62),
                at(CAVE_RIVER_PROTECTION, 2.10),
                at(ENTRANCE_RIVER_RELIEF, 118),
                at(ENTRANCE_MEGA_RELIEF, 185),
                at(ENTRANCE_MEGA_DIAMETER, 136),
                at(ENTRANCE_MEGA_CHANCE, 0.09),
                at(KARST_ENTRANCE_CHANCE, 0.16),
                // Playable -304m deep crust + colossal high-altitude alpine & glacial caverns up to Y=3550!
                at(CAVE_ROOF_COVER, 22),
                at(CAVE_WATER_BUFFER, 10),
                at(FAULT_SPACING, 260),
                at(FAULT_WIDTH, 19),
                at(FAULT_HALL_SIZE, 54),
                at(FAULT_END_TAPER, 64),
                at(FAULT_MIN_Y, -280),
                at(FAULT_MAX_Y, 1600),
                at(KARST_DENSITY, 1.55),
                at(KARST_SIZE, 2.35),
                at(KARST_MIN_Y, -260),
                at(KARST_MAX_Y, 1200),
                at(CHAMBER_SCALE, 2.30),
                at(CHAMBER_CHANCE, 0.52),
                at(CHAMBER_MIN_Y, -260),
                at(CHAMBER_MAX_Y, 1350),
                at(VADOSE_SHAFT_SCALE, 2.10),
                at(VADOSE_SHAFT_CHANCE, 0.48),
                at(VADOSE_SHAFT_MIN_Y, -260),
                at(VADOSE_SHAFT_MAX_Y, 1200),
                at(SEA_CAVE_SCALE, 1.75),
                at(MOUNTAIN_CAVE_SCALE, 2.55),
                at(MOUNTAIN_CAVE_CHANCE, 0.86),
                at(MOUNTAIN_CAVE_MIN_Y, 100),
                at(MOUNTAIN_CAVE_MAX_Y, 3400),
                at(MOUNTAIN_CAVE_PORTAL_SCALE, 1.25),
                at(GLACIAL_CAVE_SCALE, 2.45),
                at(GLACIAL_CAVE_CHANCE, 0.82),
                at(GLACIAL_CAVE_MIN_Y, 480),
                at(GLACIAL_CAVE_MAX_Y, 3550),
                at(GLACIAL_CAVE_PORTAL_SCALE, 1.25),
                at(LAVA_TUBE_SCALE, 1.85),
                at(LAVA_TUBE_MIN_Y, -260),
                at(LAVA_TUBE_MAX_Y, 120),
                at(MANTLE_CAVERN_SCALE, 1.95),
                at(MANTLE_CAVERN_CHANCE, 0.28),
                at(MANTLE_MIN_Y, -296),
                at(MANTLE_MAX_Y, -192),
                at(MANTLE_LAVA_DEPTH, 14),
                at(LAVA_LAKE_CHANCE, 0.30),
                at(LAVA_LAKE_MIN_Y, -288),
                at(LAVA_LAKE_MAX_Y, -120),
                at(MEGACAVERN_ROOF_COVER, 68),
                at(MEGACAVERN_SCALE, 720),
                at(MEGACAVERN_HEIGHT, 110),
                at(MEGACAVERN_PILLAR_CHANCE, 0.36),
                at(MEGACAVERN_LAVA_OFFSET, 28),
                // Forests & flora (<= 0.66)
                at(FOREST_DENSITY, 0.64),
                at(FOREST_PATCH_SCALE, 1.85),
                at(BIOME_PATCH_SCALE, 1.45),
                at(WILLOW_DENSITY, 0.70),
                at(FIELD_SHRUB_DENSITY, 0.80)
            ), 0.85, 0.80, 1.0, 1.22, 1.20, 1.25, 1.20, 1.25);

            // Razor-sharp dramatic alpine peaks, spires, cliffs, deep gorges & colossal alpine rift caverns.
            case EXTREME_HILLS -> withAllExperimental(profile(
                at(ISLAND_PROFILE, 12), // Fjord Coast
                at(SCALE, 1.45),
                at(VERTICAL_SCALE, 1.22),
                at(LAND_FILL, 0),
                at(AtlasParameter.MOUNTAINS, 1950),
                at(RELIEF, 1.75),
                at(EROSION, 0.22),
                at(RIDGE_LENGTH, 3200),
                at(RIDGE_SECTIONS, 4),
                at(RIDGE_COUNT_MIN, 3),
                at(RIDGE_COUNT_MAX, 4),
                at(COASTAL_PLATEAU_MAX, 65),
                at(RIDGE_GAP_WIDTH, 280),
                at(PEAK_SHARPNESS, 4.6),
                at(MASSIF_VARIATION, 1.85),
                at(CLIFF_FREQUENCY, 0.86),
                at(CLIFF_HEIGHT, 185),
                at(GORGE_DEPTH, 175),
                at(GORGE_WIDTH, 0.72),
                at(SPUR_STRENGTH, 2.15),
                at(ROCK_EXPOSURE, 1.85),
                at(SLOPE_COMPLEXITY, 1.90),
                at(FOOTHILLS, 1.45),
                at(SNOW_LINE_Y, 520),
                at(BIOME_PEAK_THRESHOLD, 440),
                at(DEEPSLATE_Y, -12),
                // Steep gorge rivers & plunging alpine waterfalls
                at(RIVER_WIDTH, 110),
                at(RIVER_DEPTH, 24),
                at(RIVER_DENSITY, 1.0),
                at(RIVER_MIN_LENGTH, 3000),
                at(RIVER_INCISION, 62),
                at(RIVER_FLOODPLAIN, 1.15),
                at(RIVER_MAX_GRADE, 0.75),
                at(FALL_CHANCE, 0.95),
                at(FALL_MAX_DROP, 180),
                at(FALL_SLOT_WIDTH, 14),
                at(FALL_POOL_DEPTH, 2.0),
                at(WATERFALL_POOL_RADIUS, 22),
                at(WATERFALL_PRESSURE, 1.55),
                at(LAKE_DENSITY, 0.90),
                at(LAKE_RADIUS, 190),
                at(LAKE_DEPTH, 22),
                // Underground rivers carved deep under knife-edge peaks
                at(CAVE_RIVER_CHANCE, 0.94),
                at(CAVE_RIVER_WIDTH, 36),
                at(CAVE_RIVER_AIR, 22),
                at(CAVE_RIVER_ROOF, 24),
                at(CAVE_RIVER_PROTECTION, 1.30),
                at(ENTRANCE_RIVER_RELIEF, 74),
                at(ENTRANCE_MEGA_RELIEF, 130),
                at(ENTRANCE_MEGA_DIAMETER, 92),
                at(ENTRANCE_MEGA_CHANCE, 0.09),
                at(KARST_ENTRANCE_CHANCE, 0.18),
                // Colossal interconnected alpine rift & glacial cathedrals + sealed lava vaults
                at(CAVE_ROOF_COVER, 12),
                at(CAVE_WATER_BUFFER, 6),
                at(FAULT_SPACING, 260),
                at(FAULT_WIDTH, 15),
                at(FAULT_HALL_SIZE, 44),
                at(FAULT_MAX_Y, 580),
                at(KARST_DENSITY, 1.35),
                at(KARST_SIZE, 1.85),
                at(KARST_MAX_Y, 460),
                at(CHAMBER_SCALE, 1.75),
                at(CHAMBER_CHANCE, 0.50),
                at(CHAMBER_MAX_Y, 480),
                at(VADOSE_SHAFT_SCALE, 1.70),
                at(VADOSE_SHAFT_CHANCE, 0.50),
                at(VADOSE_SHAFT_MAX_Y, 480),
                at(MOUNTAIN_CAVE_SCALE, 2.15),
                at(MOUNTAIN_CAVE_CHANCE, 0.88),
                at(MOUNTAIN_CAVE_MIN_Y, 80),
                at(MOUNTAIN_CAVE_MAX_Y, 1940),
                at(MOUNTAIN_CAVE_PORTAL_SCALE, 1.15),
                at(GLACIAL_CAVE_SCALE, 2.10),
                at(GLACIAL_CAVE_CHANCE, 0.85),
                at(GLACIAL_CAVE_MIN_Y, 220),
                at(GLACIAL_CAVE_MAX_Y, 1960),
                at(GLACIAL_CAVE_PORTAL_SCALE, 1.15),
                at(MANTLE_CAVERN_SCALE, 1.50),
                at(MANTLE_CAVERN_CHANCE, 0.30),
                at(LAVA_LAKE_CHANCE, 0.34),
                // Sparse rugged alpine timber (<= 0.66)
                at(FOREST_DENSITY, 0.44),
                at(WILLOW_DENSITY, 0.45),
                at(FIELD_SHRUB_DENSITY, 0.68)
            ), 0.80, 0.75, 0.95, 0.95, 1.30, 1.15, 0.90, 1.0);

            // Endless gently rolling open plains with huge hidden interconnected caverns underneath.
            case INFINITE_PLAINS -> withAllExperimental(plains(), 0.40, 0.35, 0.65, 0.90, 0.40, 0.75, 0.70, 0.90);
        };
    }

    private static TerrainSettings withAllExperimental(TerrainSettings base,
                                                       double orographicMoisture,
                                                       double fjordFrequency,
                                                       double springsFrequency,
                                                       double springsScale,
                                                       double gulliesFrequency,
                                                       double gulliesScale,
                                                       double dryStreamsFrequency,
                                                       double dryStreamsScale) {
        Adjustment[] extras = {
            at(VERTICAL_BIOMES, 1),
            at(OROGRAPHIC_MOISTURE, orographicMoisture),
            at(FJORD_FREQUENCY, fjordFrequency),
            at(SCENIC_DETAIL, 1),
            at(ALPINE_SHALLOWS, 1),
            at(EDGE_CROWNS, 1),
            at(WATERFALL_STRATA, 1),
            at(TREE_SILHOUETTES, 1),
            at(WOODLAND_MIX, 1),
            at(WOODLAND_BIOMES, 1),
            at(NATURAL_MEADOWS, 1),
            at(DRY_HOLLOWS, 1),
            at(JUNGLE_SOIL, 1),
            at(JUNGLE_FERNS, 1),
            at(LOCAL_BOULDERS, 1),
            at(SPRINGS_ENABLED, 1),
            at(SPRINGS_FREQUENCY, springsFrequency),
            at(SPRINGS_SCALE, springsScale),
            at(GULLIES_ENABLED, 1),
            at(GULLIES_FREQUENCY, gulliesFrequency),
            at(GULLIES_SCALE, gulliesScale),
            at(DRY_STREAMS_ENABLED, 1),
            at(DRY_STREAMS_FREQUENCY, dryStreamsFrequency),
            at(DRY_STREAMS_SCALE, dryStreamsScale),
            at(WATER_WIND_TRACES, 1),
            at(REGIONAL_IDENTITY, 1),
            at(REGIONAL_BIOMES, 1),
            at(RIVER_REWORK, 1),
            at(OCEAN_REWORK, 1)
        };
        TerrainSettings settings = base;
        for (Adjustment adjustment : extras) {
            settings = adjustment.parameter().write(settings, BiomeKind.PLAINS, adjustment.value());
        }
        return settings;
    }

    private static TerrainSettings plains() {
        TerrainSettings settings = profile(
            at(LAND_FILL, 1),
            at(SCALE, 1.8),
            at(VERTICAL_SCALE, 1.0),
            at(AtlasParameter.MOUNTAINS, 0),
            at(RIDGE_COUNT_MIN, 1),
            at(RIDGE_COUNT_MAX, 1),
            at(COASTAL_PLATEAU_MAX, 0),
            at(RELIEF, 0.42),
            at(LOWLAND_FLOOR, 78),
            at(PLAINS_MICRORELIEF, 0.65),
            at(RIVER_DENSITY, 0),
            at(RIVER_MIN_LENGTH, 0),
            at(LAKE_DENSITY, 0),
            at(CAVE_RIVER_CHANCE, 0),
            at(CAVE_ROOF_COVER, 14),
            at(FAULT_SPACING, 300),
            at(FAULT_WIDTH, 12),
            at(FAULT_HALL_SIZE, 36),
            at(KARST_DENSITY, 1.25),
            at(KARST_SIZE, 1.65),
            at(CHAMBER_SCALE, 1.65),
            at(CHAMBER_CHANCE, 0.45),
            at(VADOSE_SHAFT_SCALE, 1.30),
            at(VADOSE_SHAFT_CHANCE, 0.38),
            at(MANTLE_CAVERN_SCALE, 1.45),
            at(MANTLE_CAVERN_CHANCE, 0.30),
            at(LAVA_LAKE_CHANCE, 0.30),
            at(FOREST_DENSITY, 0.14),
            at(WILLOW_DENSITY, 0),
            at(FIELD_SHRUB_DENSITY, 0.45)
        );
        for (BiomeKind biome : BiomeKind.values()) {
            // The Shield already has zero weight. Keep the pre-woodland preset's sparse rule map.
            if (WoodlandBiomes.isWoodland(biome) || RegionalBiomes.isRegionalBiome(biome)) continue;
            settings = settings.withRule(biome, new BiomeRule(biome == BiomeKind.PLAINS ? 10 : 0, 1, 1, 0, 0));
        }
        return settings;
    }

    private static Adjustment at(AtlasParameter parameter, double value) {
        return new Adjustment(parameter, value);
    }

    private static TerrainSettings profile(Adjustment... adjustments) {
        TerrainSettings settings = TerrainSettings.defaults();
        for (Adjustment adjustment : adjustments) {
            settings = adjustment.parameter().write(settings, BiomeKind.PLAINS, adjustment.value());
        }
        return settings;
    }

    private record Adjustment(AtlasParameter parameter, double value) {}
}
