package dev.stratafront.terrain;

public final class MarineRelief {
    private MarineRelief() {
    }

    private static double factor(TerrainSettings s, WorldOption option) {
        double v = s.option(option);
        return Double.isFinite(v) ? TerrainNoise.clamp(v, option.minimum(), option.maximum()) : option.defaultValue();
    }

    private static double hinge(double x, double a, double b) {
        if (x <= a) {
            return 0.0;
        }

        if (x >= b) {
            return x - (a + b) * 0.5;
        }

        double t = (x - a) / (b - a);
        return (b - a) * (t * t * t * (1.0 - 0.5 * t));
    }

    static double rescaleDepth(double d, MarineRelief.Config config) {
        double near = hinge(d, 4.0, 12.0);
        double far = hinge(d, 24.0, 50.0);
        double deepTarget = 109.0 + (config.depth() - 1.0) * (config.depth() > 1.0 ? 14 : 86);
        double deepSlope = (deepTarget - (8.0 + 29.0 * config.shelf())) / 72.0;
        return d + (config.shelf() - 1.0) * near + (deepSlope - config.shelf()) * far;
    }

    private static double basaltBelt(long seed, double x, double z) {
        double wx = x + 520.0 * TerrainNoise.simplex(seed + 1511L, x, z, 4200.0);
        double wz = z + 520.0 * TerrainNoise.simplex(seed + 1513L, x + 731.0, z - 419.0, 4200.0);
        return 1.0 - TerrainNoise.smoother(-0.51, -0.18, TerrainNoise.simplex(seed + 1519L, wx + 1300.0, wz - 900.0, 4900.0));
    }

    static double elevation(long seed, double x, double z, double inland, double depth, double edge, double intensity, MarineRelief.Config config) {
        double scaled = rescaleDepth(depth, config);
        double shelf = 63.0 - scaled;
        if (intensity <= 0.001) {
            return TerrainNoise.lerp(63.0 - rescaleDepth(109.0, config), shelf, edge);
        }

        MarineRelief.Relief s = sample(seed, x, z, inland, shelf, intensity, config);
        double floor = s.y;
        if (inland < -0.12) {
            double atoll = OceanAtolls.shape(seed, x, z, floor, inland, intensity);
            if (atoll != floor) {
                floor = reefPass(seed, x, z, floor, atoll, inland, intensity);
            }
        }

        if (floor < -54.0) {
            floor = -58.0 + 4.0 / (1.0 + (-54.0 - floor) * 0.25);
        }

        floor = TerrainNoise.clamp(floor, -58.0, 74.0);
        if (edge < 1.0) {
            double background = elevation(seed, x, z, -1.0, 109.0, 1.0, intensity, config);
            return TerrainNoise.lerp(background, floor, edge);
        } else {
            return floor;
        }
    }

    private static double reefPass(long seed, double x, double z, double floor, double reef, double inland, double intensity) {
        int gx = (int)Math.floor(x / 2560.0);
        int gz = (int)Math.floor(z / 2560.0);
        OceanAtolls.Reef r = OceanAtolls.reef(seed, gx, gz);
        if (r == null) {
            return reef;
        }

        double u = (x - r.x()) / r.radius();
        double v = (z - r.z()) / r.radius();
        long key = TerrainNoise.hash(seed + 19610L, gx, gz);
        double a = TerrainNoise.unit(key) * Math.PI * 2.0;
        double t = u * Math.cos(a) + v * Math.sin(a);
        double w = v * Math.cos(a) - u * Math.sin(a) + 0.069 * TerrainNoise.simplex(seed + 19611L, x, z, 39.0);
        double narrow = 0.045 + 0.056 * TerrainNoise.unit(TerrainNoise.mix(key + 1L));
        double pass = (1.0 - TerrainNoise.smoother(narrow, narrow + 0.168, Math.abs(w)))
            * TerrainNoise.smoother(0.4, 0.79, t)
            * (1.0 - TerrainNoise.smoother(1.05, 1.48, t));
        double side = TerrainNoise.unit(TerrainNoise.mix(key + 2L)) > 0.64
            ? (1.0 - TerrainNoise.smoother(0.032, 0.163, Math.abs(t))) * TerrainNoise.smoother(0.46, 0.83, w) * (1.0 - TerrainNoise.smoother(1.06, 1.46, w))
            : 0.0;
        double depth = 11.0 + 4.0 * TerrainNoise.unit(TerrainNoise.mix(key + 3L));
        double amount = Math.max(pass, side) * TerrainNoise.smoother(0.12, 0.22, -inland) * TerrainNoise.smoother(0.0, 1.0, intensity);
        return TerrainNoise.lerp(reef, Math.min(reef, Math.max(floor, 63.0 - depth)), amount);
    }

    private static MarineRelief.Relief sample(long seed, double x, double z, double inland, double shelf, double intensity, MarineRelief.Config cfg) {
        double deep = TerrainNoise.smoother(0.06, 0.24, -inland);
        double band = TerrainNoise.smoother(0.018, 0.075, -inland) * (1.0 - TerrainNoise.smoother(0.14, 0.26, -inland));
        double depth = 63.0 - shelf;
        MarineRelief.Form form = depth < 11.0
            ? MarineRelief.Form.SHOAL
            : (
                depth < 36.0
                    ? MarineRelief.Form.SHELF
                    : (depth < 78.0 ? MarineRelief.Form.SLOPE : (depth < 102.0 ? MarineRelief.Form.APRON : MarineRelief.Form.ABYSS))
            );
        double floor = shelf;
        double texture = cfg.roughness() * intensity;
        if (band > 0.0) {
            double terraces = TerrainNoise.simplex(seed + 19111L, x, z, 460.0);
            double gravel = TerrainNoise.simplex(seed + 19112L, x, z, 118.0);
            double ramp = TerrainNoise.smoother(5.0, 11.0, depth);
            double ledge = TerrainNoise.smoother(0.12, 0.42, terraces)
                * (TerrainNoise.smoother(18.0, 30.0, depth) - 1.47 * TerrainNoise.smoother(41.0, 47.0, depth) + 0.47 * TerrainNoise.smoother(65.0, 87.0, depth));
            double rib = TerrainNoise.simplex(seed + 19113L, x + 40.0 * terraces, z + 24.0 * gravel, 83.0);
            floor += (6.2 * ledge + 2.4 * gravel + 1.6 * rib) * texture * band * ramp;
            double channel = TerrainNoise.simplex(seed + 1405L, x + 26.0 * terraces, z + 16.0 * gravel, 520.0);
            double canyon = (1.0 - TerrainNoise.smoother(0.025, 0.202, Math.abs(channel))) * band;
            floor -= canyon * (15.5 + 6.4 * terraces - 3.4 * gravel) * intensity;
            if (canyon > 0.54 && intensity > 0.15) {
                form = MarineRelief.Form.CANYON;
            }
        }

        if (deep > 0.0) {
            double twx = x + 340.0 * TerrainNoise.simplex(seed + 1401L, x, z, 2800.0);
            double twz = z + 340.0 * TerrainNoise.simplex(seed + 1402L, x + 517.0, z - 291.0, 2800.0);
            double belt = TerrainNoise.simplex(seed + 1403L, twx, twz, 3600.0);
            double mask = TerrainNoise.simplex(seed + 19201L, twx - 250.0, twz + 70.0, 1650.0);
            double active = TerrainNoise.smoother(0.05, 0.28, cfg.trenches()) * TerrainNoise.smoother(0.62 - cfg.trenches(), 1.0 - cfg.trenches(), mask);
            double width = (belt < 0.0 ? 0.074 : 0.163) * (1.0 + 0.26 * mask);
            double incision = active * deep * (1.0 - TerrainNoise.smoother(0.011, width, Math.abs(belt)));
            floor -= incision * (12.8 + 3.7 * mask) * intensity;
            double ripple = TerrainNoise.simplex(seed + 1415L, x, z, 360.0);
            double grit = TerrainNoise.simplex(seed + 1416L, x, z, 110.0);
            floor += (5.0 * ripple + 2.2 * grit) * deep * texture;
            if (incision * intensity > 0.47) {
                form = MarineRelief.Form.TRENCH;
            }

            double field = 0.72 * TerrainNoise.simplex(seed + 1411L, x, z, 1180.0) + 0.28 * TerrainNoise.simplex(seed + 1412L, x, z, 420.0);
            double start = 0.38 - 0.16 * (cfg.mounts() - 1.0);
            double shoulder = TerrainNoise.smoother(start, 0.86, field) * deep * TerrainNoise.smoother(0.03, 0.4, cfg.mounts());
            if (shoulder > 0.0) {
                double fire = basaltBelt(seed, x, z);
                double coast = TerrainNoise.simplex(seed + 19202L, x, z, 2130.0);
                double flat = TerrainNoise.smoother(0.08, 0.53, coast) * (1.0 - fire);
                double cone = TerrainNoise.smoother(0.33, 0.77, fire);
                double towers = (1.0 - TerrainNoise.smoother(-0.62, -0.16, coast)) * (1.0 - fire);
                double shape = 64.0 * shoulder + 4.0 * shoulder * grit;
                double guyot = 44.0 * TerrainNoise.smoother(0.02, 0.61, shoulder) + 1.8 * shoulder * grit;
                double volcano = 78.0 * shoulder - 24.0 * TerrainNoise.smoother(0.63, 0.93, shoulder);
                double needles = 23.0
                    * TerrainNoise.smoother(0.29, 0.72, shoulder)
                    * TerrainNoise.smoother(0.08, 0.7, TerrainNoise.simplex(seed + 19203L, x, z, 79.0));
                double lift = TerrainNoise.lerp(TerrainNoise.lerp(shape, guyot, flat), volcano, cone) + towers * needles;
                floor += lift * intensity;
                if (shoulder * intensity > 0.21) {
                    form = cone > 0.56
                        ? MarineRelief.Form.VOLCANO
                        : (
                            flat > 0.53 && shoulder > 0.49
                                ? MarineRelief.Form.GUYOT
                                : (towers > 0.48 && needles > 3.0 ? MarineRelief.Form.SPIRE : MarineRelief.Form.SEAMOUNT)
                        );
                }
            }
        }

        if (depth > 4.0) {
            floor = Math.min(floor, 60.0);
        }

        return new MarineRelief.Relief(floor, form);
    }

    public static MarineRelief.Form region(TerrainEngine terrain, long seed, int x, int z, TerrainEngine.Column c) {
        if (terrain.settings().oceanReworkEnabled() && c.seaWater()) {
            TerrainSettings settings = terrain.settings();
            double scale = settings.effectiveScale();
            double sx = x / scale + 6500.0;
            double sz = z / scale + 10400.0;
            double inland = terrain.inlandAt(x, z);
            double relief = TerrainNoise.clamp(settings.option(WorldOption.OCEAN_RELIEF), 0.0, 2.0);
            double shelfT = TerrainNoise.clamp(-inland / (0.16 * TerrainNoise.clamp(settings.option(WorldOption.COAST_SHELF_WIDTH), 0.1, 4.0)), 0.0, 1.0);
            double d = 109.0 * TerrainNoise.lerp(shelfT * (1.55 - 0.55 * shelfT), TerrainNoise.smoother(0.0, 1.0, shelfT), 0.35);
            if (d < 50.0) {
                d *= 1.0 - 0.6 * (1.0 - d / 50.0) * (1.0 - d / 50.0);
            }

            d = rescaleDepth(MarineShelf.depth(seed, sx, sz, d, relief), new MarineRelief.Config(settings));
            if (relief <= 0.001) {
                return d < 11.0
                    ? MarineRelief.Form.SHOAL
                    : (
                        d < 36.0
                            ? MarineRelief.Form.SHELF
                            : (d < 78.0 ? MarineRelief.Form.SLOPE : (d < 102.0 ? MarineRelief.Form.APRON : MarineRelief.Form.ABYSS))
                    );
            } else {
                MarineRelief.Form sampled = sample(seed, sx, sz, inland, 63.0 - d, relief, new MarineRelief.Config(settings)).form;
                if (c.waterLevel() - c.height() < 7 && d > 45.0
                    && sampled != MarineRelief.Form.SEAMOUNT
                    && sampled != MarineRelief.Form.GUYOT
                    && sampled != MarineRelief.Form.SPIRE
                    && sampled != MarineRelief.Form.VOLCANO) {
                    return MarineRelief.Form.SHOAL;
                }
                return sampled;
            }
        } else {
            return MarineRelief.Form.OUTSIDE;
        }
    }

    record Config(double depth, double shelf, double roughness, double trenches, double mounts) {
        Config(TerrainSettings s) {
            this(
                MarineRelief.factor(s, WorldOption.OCEAN_DEPTH),
                MarineRelief.factor(s, WorldOption.SHELF_DEPTH),
                MarineRelief.factor(s, WorldOption.SEAFLOOR_ROUGHNESS),
                MarineRelief.factor(s, WorldOption.TRENCH_FREQUENCY),
                MarineRelief.factor(s, WorldOption.SEAMOUNT_FREQUENCY)
            );
        }
    }

    public enum Form {
        OUTSIDE,
        SHOAL,
        SHELF,
        SLOPE,
        APRON,
        ABYSS,
        TRENCH,
        CANYON,
        GUYOT,
        SEAMOUNT,
        SPIRE,
        VOLCANO;
    }

    private record Relief(double y, MarineRelief.Form form) {
    }
}
