package dev.stratafront.terrain;

/**
 * Surface-only registry biome overlays for distinct regional habitats.
 *
 * <p>Activated only when {@link WorldOption#REGIONAL_BIOMES} is enabled so existing worlds keep
 * their legacy biome IDs unchanged. Underground cave biomes above/below the cave roof are unaffected.</p>
 */
public final class RegionalBiomes {
    private RegionalBiomes() {
    }

    public static boolean isRegionalBiome(BiomeKind biome) {
        return switch (biome) {
            case STEPPE, PRAIRIE, MEDITERRANEAN_SCRUBLAND, TALLGRASS_SAVANNA, TUNDRA,
                 CORAL_ATOLL, BARRIER_REEF, ABYSSAL_OCEAN, VOLCANIC_OCEAN -> true;
            default -> false;
        };
    }

    public static boolean isRegionalBiomeKey(String key) {
        if (key == null) {
            return false;
        }
        return switch (key) {
            case "steppe", "prairie", "mediterranean_scrubland", "tallgrass_savanna", "tundra",
                 "coral_atoll", "barrier_reef", "abyssal_ocean", "volcanic_ocean" -> true;
            default -> false;
        };
    }

    public static BiomeKind overlay(TerrainEngine terrain, long seed, int x, int z, TerrainEngine.Column c) {
        TerrainSettings settings = terrain.settings();
        if (!settings.regionalBiomesEnabled() || c.underground().present()) {
            return null;
        }

        // Marine surface overlays (only open sea outside river/lake plumes).
        if (settings.oceanReworkEnabled() && MarineHabitat.openSea(c)) {
            return switch (MarineHabitat.regional(terrain, seed, x, z, c).region()) {
                case CORAL_ATOLL -> BiomeKind.CORAL_ATOLL;
                case BARRIER_REEF -> BiomeKind.BARRIER_REEF;
                case ABYSSAL_OCEAN -> BiomeKind.ABYSSAL_OCEAN;
                case VOLCANIC_OCEAN -> BiomeKind.VOLCANIC_OCEAN;
                default -> null;
            };
        }

        // Land surface overlays (never overwrite rivers, lakes, waterfalls, beaches, cliffs, or signature geo-biomes).
        if (!settings.regionalIdentityEnabled()
            || c.height() <= c.waterLevel()
            || c.river()
            || c.lake()
            || c.waterfall()) {
            return null;
        }

        BiomeKind base = c.biome();
        return switch (RegionalHabitat.classify(terrain, seed, x, z, c)) {
            case STEPPE -> (base == BiomeKind.PLAINS || base == BiomeKind.MEADOW) ? BiomeKind.STEPPE : null;
            case PRAIRIE -> (base == BiomeKind.PLAINS || base == BiomeKind.MEADOW || base == BiomeKind.FLOWER_FOREST)
                ? BiomeKind.PRAIRIE : null;
            case MEDITERRANEAN_SCRUBLAND -> (base == BiomeKind.PLAINS || base == BiomeKind.MEADOW
                || base == BiomeKind.FOREST || base == BiomeKind.SAVANNA || base == BiomeKind.WOODED_BADLANDS)
                ? BiomeKind.MEDITERRANEAN_SCRUBLAND : null;
            case TALLGRASS_SAVANNA -> base == BiomeKind.SAVANNA ? BiomeKind.TALLGRASS_SAVANNA : null;
            case TUNDRA -> base == BiomeKind.SNOWY_PLAINS ? BiomeKind.TUNDRA : null;
            default -> null;
        };
    }
}
