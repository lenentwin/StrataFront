package dev.stratafront.terrain;

public final class MarineHabitat {
    private static final MarineHabitat.Sample EXCLUDED = new MarineHabitat.Sample(MarineHabitat.Zone.EXCLUDED, 0, 0.0, 0.0, 0.0);
    public static final int PLANT_DEPTH_LIMIT = 42;
    private static final MarineHabitat.Regional EXCLUDED_REGION = new MarineHabitat.Regional(
        MarineHabitat.Region.EXCLUDED, MarineHabitat.Subzone.NONE, EXCLUDED, MarineHabitat.Substrate.ROCK, 0.0, 0.0, 0.0
    );

    private MarineHabitat() {
    }

    public static boolean openSea(TerrainEngine.Column c) {
        return c.seaWater()
            && c.riverInfluence() < 0.06
            && c.lakeInfluence() < 0.06
            && c.lakeShoreline() < 0.06
            && (c.biome() == BiomeKind.OCEAN
                || c.biome() == BiomeKind.DEEP_OCEAN
                || c.biome() == BiomeKind.FROZEN_OCEAN
                || c.biome() == BiomeKind.COLD_OCEAN
                || c.biome() == BiomeKind.DEEP_COLD_OCEAN);
    }

    public static int depth(TerrainEngine.Column c) {
        return c.waterLevel() - c.height();
    }

    public static boolean reefEligible(TerrainEngine.Column c) {
        int d = depth(c);
        return openSea(c) && c.biome() != BiomeKind.FROZEN_OCEAN && d >= 4 && d <= 22 && c.temperature() >= 0.25 && c.slope() < 0.72;
    }

    public static MarineHabitat.Sample sample(long seed, int x, int z, TerrainEngine.Column c) {
        if (!openSea(c)) {
            return EXCLUDED;
        }

        int d = depth(c);
        if (d > 42) {
            return new MarineHabitat.Sample(MarineHabitat.Zone.DEEP, d, 0.0, 0.0, 0.0);
        }

        double material = TerrainNoise.simplex(seed ^ 5385942955807081903L, x, z, 46.0) + 0.35 * TerrainNoise.simplex(seed ^ 2408463447811205791L, x, z, 19.0);
        if (reefEligible(c)) {
            long key = seed ^ 4170206263596788411L;
            double regional = TerrainNoise.simplex(key, x, z, 290.0);
            double dist = channelDistance(seed, x, z);
            if (dist < 4.5 && regional > -0.23) {
                return new MarineHabitat.Sample(MarineHabitat.Zone.CHANNEL, d, 0.0, material, 0.0);
            }

            double shoals = TerrainNoise.simplex(key + 3L, x, z, 79.0);
            double gardens = smooth(0.13, 0.5, regional + 0.38 * shoals);
            double light = 1.0 - smooth(15.0, 23.0, d);
            double warmth = smooth(0.25, 0.58, c.temperature());
            double reef = (0.25 + 0.75 * gardens) * light * warmth * smooth(4.5, 12.0, dist);
            if (reef > 0.11) {
                return new MarineHabitat.Sample(MarineHabitat.Zone.CORAL, d, reef, material, gardens);
            }
        }

        if (d < 7) {
            return new MarineHabitat.Sample(MarineHabitat.Zone.SHALLOWS, d, 0.0, material, 0.0);
        } else if (d <= 15 && c.slope() < 0.31 && material > -0.11) {
            return new MarineHabitat.Sample(MarineHabitat.Zone.SEAGRASS, d, 0.0, material, 0.0);
        } else {
            return d <= 35 && c.biome() != BiomeKind.FROZEN_OCEAN && material < 0.19
                ? new MarineHabitat.Sample(MarineHabitat.Zone.ROCKY_KELP, d, 0.0, material, 0.0)
                : new MarineHabitat.Sample(MarineHabitat.Zone.SHALLOWS, d, 0.0, material, 0.0);
        }
    }

    public static MarineHabitat.Regional regional(TerrainEngine terrain, long seed, int x, int z, TerrainEngine.Column c) {
        if (!openSea(c)) {
            if (c.seaWater() && c.riverInfluence() >= 0.06 && c.riverInfluence() < 0.32 && c.lakeInfluence() < 0.06 && c.lakeShoreline() < 0.06) {
                int d = depth(c);
                if (d >= 2 && d <= 15 && c.slope() < 0.36) {
                    double sorting = TerrainNoise.simplex(seed ^ 3706927616299872603L, x, z, 33.0);
                    MarineHabitat.Substrate substrate = sorting > 0.18
                        ? MarineHabitat.Substrate.CLAY
                        : (sorting > -0.33 ? MarineHabitat.Substrate.SAND : MarineHabitat.Substrate.GRAVEL);
                    return new MarineHabitat.Regional(MarineHabitat.Region.EXCLUDED, MarineHabitat.Subzone.ESTUARY_EDGE, EXCLUDED, substrate, 0.0, 0.0, 0.0);
                }
            }

            return EXCLUDED_REGION;
        } else {
            int d = depth(c);
            long k = seed ^ 3450753633948217582L;
            double patch = TerrainNoise.simplex(k, x, z, 66.0) + 0.22 * TerrainNoise.simplex(k + 1L, x, z, 25.0);
            double material = TerrainNoise.simplex(k + 2L, x, z, 105.0) + 0.3 * TerrainNoise.simplex(k + 3L, x, z, 32.0);
            double oceanSide = d < 55 ? -terrain.inlandAt(x, z) : 0.25;
            double exposure = Math.clamp(oceanSide * 8.0 + c.slope() + Math.max(0.0, material) * 0.26, 0.0, 1.0);
            MarineHabitat.Sample base = sample(seed, x, z, c);
            TerrainEngine.GeologicalProvince geology = terrain.geologicalProvinceAt(x, z);
            boolean cold;
            if (terrain.settings().isV4OrLater()) {
                double polarWave = 0.075 * TerrainNoise.simplex(k + 12L, x, z, 280.0)
                    + 0.032 * TerrainNoise.simplex(k + 13L, x, z, 82.0);
                cold = c.temperature() + polarWave < -0.52;
            } else {
                cold = c.biome() == BiomeKind.FROZEN_OCEAN || c.temperature() < -0.43;
            }
            boolean volcanic = d >= 14
                && (
                    geology == TerrainEngine.GeologicalProvince.BASALT_SHIELD
                            && TerrainNoise.simplex(k + 4L, x, z, 390.0) > 0.35
                            && (c.slope() > 0.27 || material > 0.4)
                        || terrain.volcanoInfluenceAt(x, z) > 0.5 && material > -0.1
                );
            if (cold && (!terrain.settings().isV4OrLater() || d < 55 || c.biome() == BiomeKind.FROZEN_OCEAN)) {
                MarineHabitat.Substrate host = material > 0.45 && c.slope() < 0.18 ? MarineHabitat.Substrate.GRAVEL : MarineHabitat.Substrate.ROCK;
                return region(
                    MarineHabitat.Region.POLAR_OCEAN,
                    d < 19 ? MarineHabitat.Subzone.ICE_MARGIN : MarineHabitat.Subzone.OUTCROP,
                    base,
                    host,
                    exposure,
                    d <= 21 ? 0.07 * smooth(0.0, 0.6, patch) : 0.0,
                    0.0
                );
            }

            if (volcanic) {
                boolean vent = material > 0.47 && patch > 0.31 && d >= 24;
                return region(
                    MarineHabitat.Region.VOLCANIC_OCEAN,
                    vent ? MarineHabitat.Subzone.VENT_FIELD : MarineHabitat.Subzone.BEDROCK,
                    base,
                    material < 0.09 ? MarineHabitat.Substrate.TALUS : MarineHabitat.Substrate.BASALT,
                    exposure,
                    0.0,
                    0.0
                );
            }

            if (d >= 55) {
                boolean outcrop = c.slope() > 0.31 || material > 0.57;
                MarineHabitat.Substrate host = outcrop
                    ? MarineHabitat.Substrate.ROCK
                    : (material > 0.1 ? MarineHabitat.Substrate.CLAY : MarineHabitat.Substrate.GRAVEL);
                return region(
                    MarineHabitat.Region.ABYSSAL_OCEAN, outcrop ? MarineHabitat.Subzone.OUTCROP : MarineHabitat.Subzone.BASIN, base, host, exposure, 0.0, 0.0
                );
            }

            if (d < 55 && c.temperature() > 0.24) {
                int atoll = MarineRegions.atollSector(terrain, seed, x, z, -oceanSide, d);
                if (atoll != 0) {
                    MarineHabitat.Subzone sub = switch (atoll) {
                        case 1 -> MarineHabitat.Subzone.LAGOON;
                        case 2 -> MarineHabitat.Subzone.RIM;
                        case 3 -> MarineHabitat.Subzone.PASS;
                        default -> MarineHabitat.Subzone.SHOULDER;
                    };
                    double growth = sub == MarineHabitat.Subzone.PASS ? 0.0 : reefGain(c, base, patch, sub == MarineHabitat.Subzone.RIM ? 0.82 : 0.55);
                    MarineHabitat.Substrate host = sub != MarineHabitat.Subzone.PASS && (sub != MarineHabitat.Subzone.LAGOON || !(material > -0.17))
                        ? MarineHabitat.Substrate.CARBONATE
                        : MarineHabitat.Substrate.SAND;
                    return region(MarineHabitat.Region.CORAL_ATOLL, sub, base, host, exposure, sub == MarineHabitat.Subzone.LAGOON ? 0.28 : 0.0, growth);
                }

                double ridges = TerrainNoise.simplex(k + 8L, x, z, 610.0);
                double contour = 0.035 + 0.012 * ridges;
                boolean barrier = oceanSide > 0.012 && oceanSide < 0.083 && ridges > -0.05 && (d <= 27 || oceanSide > contour - 0.004 && d <= 48);
                if (barrier) {
                    boolean pass = channelDistance(seed, x, z) < 4.4 || TerrainNoise.simplex(k + 9L, x, z, 108.0) > 0.63;
                    MarineHabitat.Subzone sub = pass
                        ? MarineHabitat.Subzone.PASS
                        : (
                            oceanSide < contour - 0.009
                                ? MarineHabitat.Subzone.LAGOON
                                : (oceanSide > contour + 0.011 ? MarineHabitat.Subzone.SHOULDER : MarineHabitat.Subzone.RIM)
                        );
                    double growth = pass
                        ? 0.0
                        : reefGain(c, base, patch, sub == MarineHabitat.Subzone.RIM ? 0.83 : (sub == MarineHabitat.Subzone.LAGOON ? 0.32 : 0.54));
                    MarineHabitat.Substrate host = !pass && sub != MarineHabitat.Subzone.LAGOON
                        ? MarineHabitat.Substrate.CARBONATE
                        : MarineHabitat.Substrate.SAND;
                    return region(MarineHabitat.Region.BARRIER_REEF, sub, base, host, exposure, sub == MarineHabitat.Subzone.LAGOON ? 0.31 : 0.0, growth);
                }

                if (base.zone() == MarineHabitat.Zone.CORAL || base.zone() == MarineHabitat.Zone.CHANNEL) {
                    boolean pass = base.zone() == MarineHabitat.Zone.CHANNEL;
                    boolean garden = !pass && base.reef() > 0.37 && base.gardens() > 0.56;
                    return region(
                        MarineHabitat.Region.CORAL_OCEAN,
                        pass ? MarineHabitat.Subzone.PASS : (garden ? MarineHabitat.Subzone.GARDEN : MarineHabitat.Subzone.SHOULDER),
                        base,
                        !pass && (garden || !(material < -0.42)) ? MarineHabitat.Substrate.CARBONATE : MarineHabitat.Substrate.SAND,
                        exposure,
                        garden ? 0.03 : 0.13,
                        pass ? 0.0 : base.reef()
                    );
                }
            }

            double meadow = smooth(-0.23, 0.1, patch) * smooth(-0.2, 0.19, material);
            if (d >= 2 && d <= 16 && c.slope() < 0.31 && meadow > 0.13 && exposure < 0.64) {
                return region(
                    MarineHabitat.Region.SEAGRASS_MEADOW,
                    meadow > 0.42 ? MarineHabitat.Subzone.MEADOW : MarineHabitat.Subzone.GLADE,
                    base,
                    material > 0.69 && patch < 0.3
                        ? MarineHabitat.Substrate.ROCK
                        : (material > 0.62 ? MarineHabitat.Substrate.GRAVEL : MarineHabitat.Substrate.SAND),
                    exposure,
                    0.77 * meadow,
                    0.0
                );
            } else if (d >= 7 && d <= 35 && material < 0.24 && (base.zone() == MarineHabitat.Zone.ROCKY_KELP || c.slope() > 0.23)) {
                double kelp = smooth(-0.24, 0.44, -material) * smooth(-0.4, 0.26, patch);
                return region(
                    MarineHabitat.Region.KELP_FOREST,
                    kelp > 0.31 ? MarineHabitat.Subzone.CANOPY : MarineHabitat.Subzone.GLADE,
                    base,
                    c.slope() < 0.18 && kelp < 0.1 ? MarineHabitat.Substrate.GRAVEL : MarineHabitat.Substrate.ROCK,
                    exposure,
                    kelp,
                    0.0
                );
            } else if (d >= 30 || !(c.slope() < 0.31) && !(material > 0.25)) {
                MarineHabitat.Substrate host = material > -0.16 && c.slope() > 0.32
                    ? MarineHabitat.Substrate.ROCK
                    : (material < -0.35 ? MarineHabitat.Substrate.TALUS : MarineHabitat.Substrate.GRAVEL);
                return region(
                    MarineHabitat.Region.ROCKY_OCEAN,
                    host == MarineHabitat.Substrate.TALUS ? MarineHabitat.Subzone.TALUS : MarineHabitat.Subzone.BEDROCK,
                    base,
                    host,
                    exposure,
                    d <= 35 ? 0.24 * smooth(-0.3, 0.63, patch) : 0.0,
                    0.0
                );
            } else {
                double wave = TerrainNoise.simplex(k + 10L, x, z, 46.0) + 0.33 * TerrainNoise.simplex(k + 11L, x, z, 13.0);
                MarineHabitat.Subzone sub = wave < -0.34 ? MarineHabitat.Subzone.PASS : MarineHabitat.Subzone.RIPPLES;
                return region(
                    MarineHabitat.Region.SANDY_SHOALS,
                    sub,
                    base,
                    wave > 0.54 ? MarineHabitat.Substrate.GRAVEL : MarineHabitat.Substrate.SAND,
                    exposure,
                    sub == MarineHabitat.Subzone.PASS ? 0.0 : 0.08 * (1.0 - exposure),
                    0.0
                );
            }
        }
    }

    private static double channelDistance(long seed, int x, int z) {
        long key = seed ^ 4170206263596788411L;
        double bend = TerrainNoise.simplex(key + 1L, x, z, 100.0);
        double phase = (x * 0.835 + z * 0.55 + (TerrainNoise.unit(TerrainNoise.mix(key)) - 0.5) * 140.0 + 25.0 * bend) / 46.0;
        return Math.abs(phase - Math.rint(phase)) * 46.0;
    }

    private static double reefGain(TerrainEngine.Column c, MarineHabitat.Sample base, double patch, double abundance) {
        if (!reefEligible(c)) {
            return 0.0;
        }

        double light = 1.0 - smooth(15.0, 23.0, depth(c));
        double warmth = smooth(0.23, 0.6, c.temperature());
        return Math.max(0.6 * base.reef(), abundance * light * warmth * smooth(-0.5, 0.38, patch));
    }

    private static MarineHabitat.Regional region(
        MarineHabitat.Region region,
        MarineHabitat.Subzone sub,
        MarineHabitat.Sample habitat,
        MarineHabitat.Substrate substrate,
        double exposure,
        double plant,
        double reef
    ) {
        return new MarineHabitat.Regional(region, sub, habitat, substrate, exposure, plant, reef);
    }

    private static double smooth(double a, double b, double x) {
        double f = Math.clamp((x - a) / (b - a), 0.0, 1.0);
        return f * f * (3.0 - 2.0 * f);
    }

    public enum Region {
        EXCLUDED,
        CORAL_OCEAN,
        BARRIER_REEF,
        CORAL_ATOLL,
        KELP_FOREST,
        SEAGRASS_MEADOW,
        ROCKY_OCEAN,
        SANDY_SHOALS,
        ABYSSAL_OCEAN,
        POLAR_OCEAN,
        VOLCANIC_OCEAN;
    }

    public record Regional(
        MarineHabitat.Region region,
        MarineHabitat.Subzone subzone,
        MarineHabitat.Sample habitat,
        MarineHabitat.Substrate substrate,
        double exposure,
        double plantCover,
        double reefCover
    ) {
        public boolean preserveWater() {
            return this.subzone == MarineHabitat.Subzone.PASS;
        }
    }

    public record Sample(MarineHabitat.Zone zone, int depth, double reef, double material, double gardens) {
    }

    public enum Substrate {
        SAND,
        GRAVEL,
        CLAY,
        ROCK,
        TALUS,
        BASALT,
        CARBONATE;
    }

    public enum Subzone {
        NONE,
        GARDEN,
        RIM,
        LAGOON,
        PASS,
        SHOULDER,
        CANOPY,
        GLADE,
        MEADOW,
        BEDROCK,
        RIPPLES,
        TALUS,
        BASIN,
        OUTCROP,
        ICE_MARGIN,
        VENT_FIELD,
        ESTUARY_EDGE;
    }

    public enum Zone {
        EXCLUDED,
        SHALLOWS,
        SEAGRASS,
        ROCKY_KELP,
        CORAL,
        CHANNEL,
        DEEP;
    }
}
