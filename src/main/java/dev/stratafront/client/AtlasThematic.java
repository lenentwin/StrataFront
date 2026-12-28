package dev.stratafront.client;

import dev.stratafront.terrain.BiomeKind;
import dev.stratafront.terrain.MarineHabitat;
import dev.stratafront.terrain.MarineRelief;
import dev.stratafront.terrain.RegionalHabitat;
import dev.stratafront.terrain.RiverMorphology;
import dev.stratafront.terrain.TerrainEngine;
import dev.stratafront.terrain.TerrainSettings;
import dev.stratafront.terrain.WorldOption;
import java.util.List;
import java.util.Locale;
import java.util.function.ToIntFunction;

final class AtlasThematic {
    private static final AtlasThematic.Entry[] LAND = palette("region.", RegionalHabitat.Region.values(), kind -> {
        return switch (kind) {
            case OTHER -> 6908773;
            case TUNDRA -> 10268075;
            case SUBARCTIC_WOODLAND -> 5675928;
            case FROSTLANDS -> 15197932;
            case GLACIAL_VALLEYS -> 10275572;
            case THORNLANDS -> 12874841;
            case HAMADA -> 10318172;
            case SAND_SEA -> 16176781;
            case MEDITERRANEAN_SCRUBLAND -> 14718582;
            case TALLGRASS_SAVANNA -> 14593610;
            case STEPPE -> 12294741;
            case PRAIRIE -> 12044137;
            case HEATHLANDS -> 12810403;
            case FOREST_STEPPE -> 5279836;
            case FLOODPLAIN_MEADOWS -> 8112035;
            case LIMESTONE_GRASSLANDS -> 15066301;
        };
    });
    private static final AtlasThematic.Entry[] MARINE = palette("sea_region.", MarineHabitat.Region.values(), kind -> {
        return switch (kind) {
            case EXCLUDED -> 6385015;
            case CORAL_OCEAN -> 16749931;
            case BARRIER_REEF -> 15623053;
            case CORAL_ATOLL -> 16766618;
            case KELP_FOREST -> 2652769;
            case SEAGRASS_MEADOW -> 7519344;
            case ROCKY_OCEAN -> 6781077;
            case SANDY_SHOALS -> 8507582;
            case ABYSSAL_OCEAN -> 2110291;
            case POLAR_OCEAN -> 10140414;
            case VOLCANIC_OCEAN -> 9466034;
        };
    });
    private static final AtlasThematic.Entry[] SEAFLOOR = palette("sea_form.", MarineRelief.Form.values(), kind -> {
        return switch (kind) {
            case OUTSIDE -> 6908773;
            case SHOAL -> 12183768;
            case SHELF -> 5818808;
            case SLOPE -> 3375004;
            case APRON -> 6654899;
            case ABYSS -> 2439505;
            case TRENCH -> 13143791;
            case CANYON -> 7625119;
            case GUYOT -> 11837322;
            case SEAMOUNT -> 15907954;
            case SPIRE -> 12502489;
            case VOLCANO -> 13004376;
        };
    });
    private static final AtlasThematic.Entry[] RIVER = palette("river_style.", RiverMorphology.Type.values(), kind -> {
        return switch (kind) {
            case MOUNTAIN -> 11592442;
            case FOOTHILL -> 6606554;
            case LOWLAND -> 3775463;
            case BRAIDED -> 16698234;
            case ROCK -> 12760044;
            case DRY -> 14062949;
            case WOODED -> 7329429;
            case MOUTH -> 16156325;
            case QUIET -> 8296880;
        };
    });
    private static final AtlasThematic.Entry[] MARINE_ZONE = palette("marine_zone.", MarineHabitat.Zone.values(), kind -> {
        return switch (kind) {
            case EXCLUDED -> 6908773;
            case SHALLOWS -> 10477805;
            case SEAGRASS -> 6992978;
            case ROCKY_KELP -> 1549703;
            case CORAL -> 16620663;
            case CHANNEL -> 12167154;
            case DEEP -> 2311267;
        };
    });
    private static final AtlasThematic.Entry[] VEGETATION = new AtlasThematic.Entry[]{
        new AtlasThematic.Entry("vegetation.sparse", 12168865),
        new AtlasThematic.Entry("vegetation.open", 11123542),
        new AtlasThematic.Entry("vegetation.dry", 14262878),
        new AtlasThematic.Entry("vegetation.heath", 13008554),
        new AtlasThematic.Entry("vegetation.cold", 10337463),
        new AtlasThematic.Entry("vegetation.woods", 4622160),
        new AtlasThematic.Entry("vegetation.conifers", 2124652),
        new AtlasThematic.Entry("vegetation.tropical", 1419638),
        new AtlasThematic.Entry("vegetation.wetland", 7390368),
        new AtlasThematic.Entry("vegetation.seagrass", 8901235),
        new AtlasThematic.Entry("vegetation.kelp", 2725748),
        new AtlasThematic.Entry("vegetation.reef", 16159612),
        new AtlasThematic.Entry("vegetation.bare_sea", 5402002),
        new AtlasThematic.Entry("vegetation.water", 4097194),
        new AtlasThematic.Entry("vegetation.algae", 11911320)
    };
    private static final AtlasThematic.Entry[] TEMPERATURE = new AtlasThematic.Entry[]{
        new AtlasThematic.Entry("climate.cold", 4746434),
        new AtlasThematic.Entry("climate.temperate", 15457722),
        new AtlasThematic.Entry("climate.hot", 12341573)
    };
    private static final AtlasThematic.Entry[] HUMIDITY = new AtlasThematic.Entry[]{
        new AtlasThematic.Entry("climate.dry", 11961161),
        new AtlasThematic.Entry("climate.moderate", 15130308),
        new AtlasThematic.Entry("climate.humid", 2393480)
    };
    private static final AtlasThematic.Entry NO_RIVER = new AtlasThematic.Entry("river_style.none", 8497337);
    private static final AtlasThematic.Entry WATER = new AtlasThematic.Entry("region.water", 2506320);
    private static final int EMPTY = -11249322;

    private AtlasThematic() {
    }

    private static <E extends Enum<E>> AtlasThematic.Entry[] palette(String prefix, E[] values, ToIntFunction<E> color) {
        AtlasThematic.Entry[] palette = new AtlasThematic.Entry[values.length];

        for (E value : values) {
            palette[value.ordinal()] = new AtlasThematic.Entry(prefix + value.name().toLowerCase(Locale.ROOT), color.applyAsInt(value));
        }

        return palette;
    }

    static AtlasThematic.Entry landEntry(RegionalHabitat.Region region) {
        return region == null || region == RegionalHabitat.Region.OTHER ? null : LAND[region.ordinal()];
    }

    /** Subtle cartographic tint for the main Biomes layer so ecological subregions remain visually distinct. */
    static int biomeSubregionColor(BiomeKind biome, RegionalHabitat.Region region) {
        int base = biome.color();
        if (region == null || region == RegionalHabitat.Region.OTHER) {
            return base;
        }
        int target;
        double weight;
        switch (region) {
            case STEPPE -> { target = 0xc5bc64; weight = 0.72; }
            case PRAIRIE -> { target = 0xa2bd5e; weight = 0.35; }
            case HEATHLANDS -> { target = 0x9c8878; weight = 0.65; }
            case FOREST_STEPPE -> { target = 0x7b9f56; weight = 0.58; }
            case FLOODPLAIN_MEADOWS -> { target = 0x6fb86c; weight = 0.58; }
            case LIMESTONE_GRASSLANDS -> { target = 0xc8cea4; weight = 0.65; }
            case TUNDRA -> { target = 0x99a37b; weight = 0.58; }
            case SUBARCTIC_WOODLAND -> { target = 0x648377; weight = 0.46; }
            case FROSTLANDS -> { target = 0xdbe9ee; weight = 0.48; }
            case GLACIAL_VALLEYS -> { target = 0x9fd0dc; weight = 0.58; }
            case THORNLANDS -> { target = 0xc29960; weight = 0.58; }
            case HAMADA -> { target = 0xb5956a; weight = 0.60; }
            case SAND_SEA -> { target = 0xf2cf76; weight = 0.58; }
            case MEDITERRANEAN_SCRUBLAND -> { target = 0xb8a35d; weight = 0.58; }
            case TALLGRASS_SAVANNA -> { target = 0xd8b862; weight = 0.48; }
            default -> { return base; }
        }
        int r = (int)Math.round(((base >> 16) & 255) + (((target >> 16) & 255) - ((base >> 16) & 255)) * weight);
        int g = (int)Math.round(((base >> 8) & 255) + (((target >> 8) & 255) - ((base >> 8) & 255)) * weight);
        int b = (int)Math.round((base & 255) + ((target & 255) - (base & 255)) * weight);
        return (Math.clamp(r, 0, 255) << 16) | (Math.clamp(g, 0, 255) << 8) | Math.clamp(b, 0, 255);
    }

    static List<AtlasThematic.Entry> legend(AtlasRaster.Layer layer) {
        return switch (layer) {
            case REGIONS -> List.of(LAND);
            case MARINE_REGIONS -> List.of(MARINE);
            case SEAFLOOR -> List.of(SEAFLOOR);
            case RIVER_STYLES -> List.of(RIVER);
            case VEGETATION -> List.of(VEGETATION);
            case TEMPERATURE -> List.of(TEMPERATURE);
            case HUMIDITY -> List.of(HUMIDITY);
            default -> List.of();
        };
    }

    static boolean thematic(AtlasRaster.Layer layer) {
        return switch (layer) {
            case REGIONS, MARINE_REGIONS, SEAFLOOR, RIVER_STYLES, VEGETATION, TEMPERATURE, HUMIDITY -> true;
            default -> false;
        };
    }

    static String inactiveFlag(AtlasRaster.Layer layer, TerrainEngine terrain) {
        TerrainSettings settings = terrain.settings();

        return switch (layer) {
            case REGIONS -> settings.regionalIdentityEnabled() ? null : "regional_identity";
            case MARINE_REGIONS, SEAFLOOR -> settings.oceanReworkEnabled() ? null : "ocean_rework";
            case RIVER_STYLES -> settings.riverReworkEnabled() ? null : "river_rework";
            default -> null;
        };
    }

    static AtlasThematic.Entry entry(AtlasRaster.Layer layer, TerrainEngine terrain, int x, int z, TerrainEngine.Column cell, BiomeKind biome) {
        TerrainSettings settings = terrain.settings();
        boolean wet = cell.waterLevel() > cell.height();

        return switch (layer) {
            case REGIONS -> wet
                ? WATER
                : (
                    !settings.regionalIdentityEnabled()
                        ? LAND[RegionalHabitat.Region.OTHER.ordinal()]
                        : LAND[RegionalHabitat.classify(terrain, terrain.seed(), x, z, cell).ordinal()]
                );
            case MARINE_REGIONS -> !cell.seaWater()
                ? null
                : (
                    !settings.oceanReworkEnabled()
                        ? MARINE[MarineHabitat.Region.EXCLUDED.ordinal()]
                        : MARINE[MarineHabitat.regional(terrain, terrain.seed(), x, z, cell).region().ordinal()]
                );
            case SEAFLOOR -> !cell.seaWater()
                ? null
                : (
                    !settings.oceanReworkEnabled()
                        ? SEAFLOOR[MarineRelief.Form.OUTSIDE.ordinal()]
                        : SEAFLOOR[MarineRelief.region(terrain, terrain.seed(), x, z, cell).ordinal()]
                );
            case RIVER_STYLES -> {
                if (cell.river() && wet) {
                    RiverMorphology.Type type = settings.riverReworkEnabled() ? terrain.riverTypeAt(x, z, cell) : null;
                    yield type == null ? NO_RIVER : RIVER[type.ordinal()];
                } else {
                    yield !cell.lake() && !cell.seaWater() ? null : WATER;
                }
            }
            case VEGETATION -> vegetation(terrain, x, z, cell, biome, wet);
            default -> null;
        };
    }

    private static AtlasThematic.Entry vegetation(TerrainEngine terrain, int x, int z, TerrainEngine.Column cell, BiomeKind biome, boolean wet) {
        if (wet) {
            if (!cell.seaWater()) {
                return VEGETATION[13];
            }

            if (!terrain.settings().oceanReworkEnabled()) {
                return VEGETATION[12];
            }

            MarineHabitat.Regional regional = MarineHabitat.regional(terrain, terrain.seed(), x, z, cell);
            if (regional.reefCover() > 0.0 && terrain.settings().option(WorldOption.CORAL_REEF_DENSITY) > 0.0) {
                return VEGETATION[11];
            }

            if (regional.plantCover() != 0.0 && terrain.settings().option(WorldOption.MARINE_VEGETATION_DENSITY) != 0.0) {
                return switch (regional.region()) {
                    case CORAL_OCEAN, BARRIER_REEF, CORAL_ATOLL, SEAGRASS_MEADOW, SANDY_SHOALS -> VEGETATION[9];
                    case KELP_FOREST -> VEGETATION[10];
                    case ROCKY_OCEAN, POLAR_OCEAN -> VEGETATION[14];
                    default -> VEGETATION[12];
                };
            } else {
                return VEGETATION[12];
            }
        } else {
            if (terrain.settings().regionalIdentityEnabled()) {
                RegionalHabitat.Region region = RegionalHabitat.classify(terrain, terrain.seed(), x, z, cell);

                AtlasThematic.Entry regional = switch (region) {
                    case OTHER -> null;
                    case TUNDRA, SUBARCTIC_WOODLAND -> VEGETATION[4];
                    case FROSTLANDS, GLACIAL_VALLEYS, HAMADA, SAND_SEA -> VEGETATION[0];
                    case THORNLANDS, MEDITERRANEAN_SCRUBLAND, TALLGRASS_SAVANNA, STEPPE -> VEGETATION[2];
                    case PRAIRIE, LIMESTONE_GRASSLANDS -> VEGETATION[1];
                    case HEATHLANDS -> VEGETATION[3];
                    case FOREST_STEPPE -> VEGETATION[5];
                    case FLOODPLAIN_MEADOWS -> VEGETATION[8];
                };
                if (regional != null) {
                    return regional;
                }
            }
            return switch (biome) {
                case PLAINS, MEADOW, ALPINE_VALLEY -> VEGETATION[1];
                case SAVANNA, WOODED_BADLANDS -> VEGETATION[2];
                case SNOWY_PLAINS -> VEGETATION[4];
                case FOREST, BIRCH_FOREST, FLOWER_FOREST, DARK_FOREST, CHERRY_GROVE, DAPPLED_FOREST -> VEGETATION[5];
                case TAIGA, OLD_GROWTH_PINE_TAIGA, SNOWY_TAIGA, GROVE, SHIELD, LARCH_WOODLAND, YOSEMITE_VALLEY, YELLOWSTONE_BASIN -> VEGETATION[6];
                case JUNGLE, BAMBOO_JUNGLE, TSINGY_SPIRES -> VEGETATION[7];
                case SWAMP, MANGROVE_SWAMP, DESERT_OASIS, ALDER_CARR -> VEGETATION[8];
                default -> VEGETATION[0];
            };
        }
    }

    static AtlasThematic.Entry depthHabitat(MarineHabitat.Zone zone) {
        return zone == MarineHabitat.Zone.EXCLUDED ? null : MARINE_ZONE[zone.ordinal()];
    }

    static int color(AtlasRaster.Layer layer, TerrainEngine.Column c, AtlasThematic.Entry entry, double illumination) {
        if (layer != AtlasRaster.Layer.TEMPERATURE && layer != AtlasRaster.Layer.HUMIDITY) {
            int base = entry == null ? -11249322 : entry.rgb();
            return 0xFF000000 | AtlasRaster.blend(base, illumination >= 0.0 ? 15855069 : 1976626, Math.abs(illumination));
        } else {
            AtlasThematic.Entry[] scale = layer == AtlasRaster.Layer.TEMPERATURE ? TEMPERATURE : HUMIDITY;
            double v = layer == AtlasRaster.Layer.TEMPERATURE ? c.temperature() : c.humidity();
            return 0xFF000000 | (v < 0.0 ? AtlasRaster.blend(scale[1].rgb(), scale[0].rgb(), -v) : AtlasRaster.blend(scale[1].rgb(), scale[2].rgb(), v));
        }
    }

    record Entry(String key, int rgb) {
        int opaque() {
            return 0xFF000000 | this.rgb;
        }
    }
}
