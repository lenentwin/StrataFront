package dev.stratafront.terrain;

public final class RegionalHabitat {
    private RegionalHabitat() {
    }

    public static RegionalHabitat.Region classify(TerrainEngine terrain, long seed, int x, int z, TerrainEngine.Column c) {
        RegionalHabitat.Region base = classify(seed, x, z, c);
        if (base == RegionalHabitat.Region.GLACIAL_VALLEYS && terrain.mountainIncisionAt(x, z) < 0.17) {
            return RegionalHabitat.Region.FROSTLANDS;
        } else {
            boolean heath = base == RegionalHabitat.Region.HEATHLANDS;
            boolean limestone = (
                    base == RegionalHabitat.Region.PRAIRIE || heath || base == RegionalHabitat.Region.FOREST_STEPPE || base == RegionalHabitat.Region.STEPPE
                )
                && limestoneCandidate(c);
            if ((limestone || heath) && terrain.geologicalProvinceAt(x, z) == TerrainEngine.GeologicalProvince.DOLOMITE_LIMESTONE) {
                return limestone ? RegionalHabitat.Region.LIMESTONE_GRASSLANDS : RegionalHabitat.Region.OTHER;
            } else {
                return base;
            }
        }
    }

    public static RegionalHabitat.Region classify(long seed, int x, int z, TerrainEngine.Column c) {
        BiomeKind b = c.biome();
        int y = c.height();
        double t = c.temperature();
        double wet = c.humidity();
        if (excluded(c)) {
            return RegionalHabitat.Region.OTHER;
        }

        int aboveSea = y - 63;
        double slope = c.slope();
        boolean frozenSlope = b == BiomeKind.FROZEN_PEAKS || b == BiomeKind.JAGGED_PEAKS && t < -0.29;
        boolean coldMeadow = (b == BiomeKind.MEADOW || b == BiomeKind.PLAINS || b == BiomeKind.GROVE) && t < -0.37;
        boolean coldLand = b == BiomeKind.SNOWY_PLAINS || b == BiomeKind.SNOWY_TAIGA || frozenSlope || coldMeadow;
        if (coldLand) {
            double facies = landscape(seed, x, z);
            if (t < -0.39 && aboveSea > 135 && (frozenSlope || aboveSea > 194) && slope < 0.76 && wet > -0.43 && c.coastalDrop() <= 0.0) {
                return RegionalHabitat.Region.GLACIAL_VALLEYS;
            } else if (b != BiomeKind.SNOWY_TAIGA && (b != BiomeKind.GROVE || !(wet > 0.01) || aboveSea >= 135)) {
                return !frozenSlope && !(t + 0.3 * facies < -0.69) && !(aboveSea > 112.0 + 45.0 * facies)
                    ? RegionalHabitat.Region.TUNDRA
                    : RegionalHabitat.Region.FROSTLANDS;
            } else {
                return RegionalHabitat.Region.SUBARCTIC_WOODLAND;
            }
        } else if (aboveSea <= 7
            || !(t > -0.35)
            || !(t < 0.57)
            || !(wet > -0.02)
            || !(slope < 0.27)
            || b != BiomeKind.PLAINS && b != BiomeKind.MEADOW && b != BiomeKind.FLOWER_FOREST && b != BiomeKind.YOSEMITE_VALLEY
            || !(c.deposition() > 0.09)
            || !(Math.max(c.lakeShoreline(), c.riverInfluence()) > 0.19)
            || c.hydraulicHead() != -2.1474836E9F && !(y - c.hydraulicHead() < 12.0)) {
            if (b == BiomeKind.DESERT
                || b == BiomeKind.SAVANNA
                || b == BiomeKind.WOODED_BADLANDS
                || (b == BiomeKind.PLAINS || b == BiomeKind.FOREST || b == BiomeKind.MEADOW) && t > 0.29) {
                double facies = landscape(seed, x, z);
                if (b == BiomeKind.DESERT) {
                    double sand = -wet + c.dryLandscape() * 0.28 + facies * 0.52;
                    if (sand > 0.68) {
                        return RegionalHabitat.Region.SAND_SEA;
                    }

                    if (!(sand > 0.37) && !(slope > 0.23)) {
                        return RegionalHabitat.Region.THORNLANDS;
                    }

                    return RegionalHabitat.Region.HAMADA;
                }

                if ((b == BiomeKind.SAVANNA || b == BiomeKind.WOODED_BADLANDS) && wet + facies * 0.2 < -0.29) {
                    return RegionalHabitat.Region.THORNLANDS;
                }

                if (wet > -0.3 && wet < 0.4 && t < 0.62 && facies + slope * 0.42 > -0.09) {
                    return RegionalHabitat.Region.MEDITERRANEAN_SCRUBLAND;
                }

                if (b == BiomeKind.SAVANNA) {
                    return RegionalHabitat.Region.TALLGRASS_SAVANNA;
                }
            }

            if (b != BiomeKind.PLAINS && b != BiomeKind.MEADOW && b != BiomeKind.FOREST && b != BiomeKind.FLOWER_FOREST && b != BiomeKind.BIRCH_FOREST) {
                return RegionalHabitat.Region.OTHER;
            }

            double facies = landscape(seed, x, z);
            if (!(wet < -0.18 + 0.067 * facies) || !(t > -0.37) || b != BiomeKind.PLAINS && b != BiomeKind.MEADOW) {
                if (b != BiomeKind.PLAINS && b != BiomeKind.MEADOW
                    || !(t < 0.18)
                    || !(wet > -0.2)
                    || !(wet < 0.35)
                    || (aboveSea <= 36 || !(facies > 0.06)) && (!(slope > 0.22) || !(facies > -0.05))) {
                    if (b == BiomeKind.FOREST || b == BiomeKind.BIRCH_FOREST) {
                        return wet < 0.18 + 0.2 * facies && t > -0.25 && c.ecotone() > 0.4
                            ? RegionalHabitat.Region.FOREST_STEPPE
                            : RegionalHabitat.Region.OTHER;
                    } else {
                        return wet < 0.14 + 0.1 * facies && t > -0.25 && c.ecotone() > 0.42 && facies < 0.01
                            ? RegionalHabitat.Region.FOREST_STEPPE
                            : RegionalHabitat.Region.PRAIRIE;
                    }
                } else {
                    return RegionalHabitat.Region.HEATHLANDS;
                }
            } else {
                return RegionalHabitat.Region.STEPPE;
            }
        } else {
            return RegionalHabitat.Region.FLOODPLAIN_MEADOWS;
        }
    }

    private static boolean limestoneCandidate(TerrainEngine.Column c) {
        BiomeKind b = c.biome();
        return (b == BiomeKind.PLAINS || b == BiomeKind.MEADOW || b == BiomeKind.FLOWER_FOREST)
            && c.height() > 88
            && c.temperature() > -0.3
            && c.temperature() < 0.49
            && c.humidity() > -0.34
            && c.humidity() < 0.29
            && c.slope() < 0.58
            && c.lakeInfluence() < 0.17
            && c.riverInfluence() < 0.16;
    }

    private static boolean excluded(TerrainEngine.Column c) {
        if (c.height() >= 67 && c.height() > c.waterLevel() && !c.river() && !c.lake() && !c.waterfall() && !(c.coastalDrop() > 0.0)) {
            switch (c.biome()) {
                case OCEAN:
                case DEEP_OCEAN:
                case FROZEN_OCEAN:
                case BEACH:
                case STONY_SHORE:
                case RIVER:
                case FROZEN_RIVER:
                case BRYCE_HOODOOS:
                case TSINGY_SPIRES:
                case VOLCANIC_CALDERA:
                case WHITE_CLIFFS:
                case SEA_CLIFFS:
                case DESERT_OASIS:
                case SWAMP:
                case MANGROVE_SWAMP:
                case SHIELD:
                    break;
                default:
                    return false;
            }
        }

        return true;
    }

    private static double landscape(long seed, int x, int z) {
        double skew = 103.0 * TerrainNoise.simplex(seed ^ 25870201986L, x, z, 520.0);
        return 0.74 * TerrainNoise.simplex(seed ^ 8481326108244981229L, x + skew, z - skew * 0.5, 328.0)
            + 0.26 * TerrainNoise.simplex(seed ^ 51111438467L, x, z, 127.0);
    }

    public enum Region {
        OTHER,
        TUNDRA,
        SUBARCTIC_WOODLAND,
        FROSTLANDS,
        GLACIAL_VALLEYS,
        THORNLANDS,
        HAMADA,
        SAND_SEA,
        MEDITERRANEAN_SCRUBLAND,
        TALLGRASS_SAVANNA,
        STEPPE,
        PRAIRIE,
        HEATHLANDS,
        FOREST_STEPPE,
        FLOODPLAIN_MEADOWS,
        LIMESTONE_GRASSLANDS;
    }
}
