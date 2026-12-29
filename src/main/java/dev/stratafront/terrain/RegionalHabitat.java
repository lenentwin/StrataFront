package dev.stratafront.terrain;

public final class RegionalHabitat {
    private static final RegionalHabitat.Region[] REGIONS = RegionalHabitat.Region.values();
    private static final long COORD_MASK = 0x0FFFFFFFL;
    private static final long KEY_MASK = 0x00FFFFFFFFFFFFFFL;
    private static final int MAX_CACHED_COORD = 134_217_727;

    private RegionalHabitat() {
    }

    private static int cacheSlot(int x, int z) {
        return (int)((x * -7046029254386353131L ^ z * -4658895280553007687L) >>> 50);
    }

    private static long cacheKey(int x, int z) {
        return ((long)x & COORD_MASK) | (((long)z & COORD_MASK) << 28);
    }

    public static RegionalHabitat.Region classify(TerrainEngine terrain, long seed, int x, int z, TerrainEngine.Column c) {
        var finalCache = seed == terrain.seed()
            && Math.abs(x) <= MAX_CACHED_COORD
            && Math.abs(z) <= MAX_CACHED_COORD
            ? terrain.regionCache
            : null;
        int slot = 0;
        long key = 0L;
        if (finalCache != null) {
            slot = cacheSlot(x, z);
            key = cacheKey(x, z);
            long entry = finalCache.getOpaque(slot);
            if ((entry & KEY_MASK) == key && (entry >>> 56) != 0L) {
                return REGIONS[(int)((entry >>> 56) - 1L)];
            }
        }

        RegionalHabitat.Region raw = classifyRaw(terrain, seed, x, z, c);
        if (TerrainEngine.isHorizonFastMode()) {
            return raw;
        }
        RegionalHabitat.Region result;
        if (raw == RegionalHabitat.Region.OTHER
            || raw == RegionalHabitat.Region.FLOODPLAIN_MEADOWS
            || raw == RegionalHabitat.Region.GLACIAL_VALLEYS) {
            result = raw;
        } else {
            // Deterministic spatial coherence pass (r=12, snapped to 4-block world grid for O(1) cache sharing):
            // eliminates isolated <24-block micro-fragments without chunk-order or chunk-border dependence.
            int qx = x & ~3;
            int qz = z & ~3;
            RegionalHabitat.Region n0 = classifyRawCached(terrain, seed, qx + 12, qz);
            RegionalHabitat.Region n1 = classifyRawCached(terrain, seed, qx - 12, qz);
            RegionalHabitat.Region n2 = classifyRawCached(terrain, seed, qx, qz + 12);
            RegionalHabitat.Region n3 = classifyRawCached(terrain, seed, qx, qz - 12);
            if (n0 == raw || n1 == raw || n2 == raw || n3 == raw) {
                result = raw;
            } else {
                RegionalHabitat.Region candidate = null;
                int count = 0;
                if (n0 != RegionalHabitat.Region.OTHER && compatibleFamily(raw, n0)) {
                    int c0 = 1 + (n1 == n0 ? 1 : 0) + (n2 == n0 ? 1 : 0) + (n3 == n0 ? 1 : 0);
                    if (c0 >= 3) { candidate = n0; count = c0; }
                }
                if (count < 3 && n1 != RegionalHabitat.Region.OTHER && n1 != n0 && compatibleFamily(raw, n1)) {
                    int c1 = 1 + (n2 == n1 ? 1 : 0) + (n3 == n1 ? 1 : 0);
                    if (c1 >= 3) { candidate = n1; count = c1; }
                }
                result = candidate != null ? candidate : raw;
            }
        }

        if (finalCache != null) {
            finalCache.setOpaque(slot, key | (((long)(result.ordinal() + 1)) << 56));
        }
        return result;
    }

    private static RegionalHabitat.Region classifyRawCached(TerrainEngine terrain, long seed, int x, int z) {
        var rawCache = seed == terrain.seed()
            && Math.abs(x) <= MAX_CACHED_COORD
            && Math.abs(z) <= MAX_CACHED_COORD
            ? terrain.regionRawCache
            : null;
        if (rawCache != null) {
            int slot = cacheSlot(x, z);
            long key = cacheKey(x, z);
            long entry = rawCache.getOpaque(slot);
            if ((entry & KEY_MASK) == key && (entry >>> 56) != 0L) {
                return REGIONS[(int)((entry >>> 56) - 1L)];
            }
            RegionalHabitat.Region r = classifyRaw(terrain, seed, x, z, terrain.sample(x, z));
            rawCache.setOpaque(slot, key | (((long)(r.ordinal() + 1)) << 56));
            return r;
        }
        return classifyRaw(terrain, seed, x, z, terrain.sample(x, z));
    }

    private static boolean compatibleFamily(RegionalHabitat.Region a, RegionalHabitat.Region b) {
        return climateGroup(a) == climateGroup(b);
    }

    private static int climateGroup(RegionalHabitat.Region r) {
        return switch (r) {
            case TUNDRA, SUBARCTIC_WOODLAND, FROSTLANDS, GLACIAL_VALLEYS -> 1;
            case THORNLANDS, HAMADA, SAND_SEA, MEDITERRANEAN_SCRUBLAND, TALLGRASS_SAVANNA -> 2;
            case STEPPE, PRAIRIE, HEATHLANDS, FOREST_STEPPE, FLOODPLAIN_MEADOWS, LIMESTONE_GRASSLANDS -> 3;
            case OTHER -> 0;
        };
    }

    private static RegionalHabitat.Region classifyRaw(TerrainEngine terrain, long seed, int x, int z, TerrainEngine.Column c) {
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
                case ALPINE_VALLEY:
                case ALPINE_CRAGS:
                case SALT_DESERT:
                    break;
                case YELLOWSTONE_BASIN:
                    if (c.ecotone() <= 0.45) {
                        break;
                    }
                    return false;
                default:
                    return false;
            }
        }

        return true;
    }

    public static double steppeYellowing(TerrainEngine terrain, long seed, int x, int z) {
        if (terrain == null || !terrain.settings().regionalIdentityEnabled()) {
            return 0.0;
        }
        TerrainEngine.Column c = terrain.sample(x, z);
        if (excluded(c)) {
            return 0.0;
        }
        BiomeKind b = c.biome();
        if (b != BiomeKind.PLAINS && b != BiomeKind.MEADOW) {
            return 0.0;
        }
        double facies = landscape(seed, x, z);
        double threshold = -0.18 + 0.067 * facies;
        double dry = TerrainNoise.smoother(threshold + 0.14, threshold - 0.12, c.humidity());
        if (dry <= 0.0) {
            return 0.0;
        }
        double tempOk = TerrainNoise.smoother(-0.44, -0.30, c.temperature());
        double dampMargin = 1.0 - TerrainNoise.smoother(0.30, 0.68, Math.max(c.riverInfluence(), c.lakeShoreline()));
        return dry * tempOk * dampMargin;
    }

    private static double landscape(long seed, int x, int z) {
        double skew = 108.0 * TerrainNoise.simplex(seed ^ 25870201986L, x, z, 540.0);
        return 0.82 * TerrainNoise.simplex(seed ^ 8481326108244981229L, x + skew, z - skew * 0.5, 360.0)
            + 0.18 * TerrainNoise.simplex(seed ^ 51111438467L, x, z, 148.0);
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
