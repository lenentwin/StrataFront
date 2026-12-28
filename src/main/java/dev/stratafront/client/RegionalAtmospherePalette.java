package dev.stratafront.client;

import org.joml.Vector3f;
import org.joml.Vector3fc;

public final class RegionalAtmospherePalette {
    private static final double R_LUMA = 0.2126;
    private static final double G_LUMA = 0.7152;
    private static final double B_LUMA = 0.0722;

    private RegionalAtmospherePalette() {
    }

    static boolean allows(boolean confirmedLocal, boolean regional, boolean ocean, boolean irisPresent) {
        return confirmedLocal && (regional || ocean) && !irisPresent;
    }

    private static double red(RegionalAtmospherePalette.Surface surface, RegionalAtmospherePalette.Climate k) {
        return switch (surface) {
            case SKY -> 0.046 * k.warmth - 0.015 * k.moisture;
            case AIR_FOG -> 0.034 * k.warmth - 0.012 * k.moisture;
            case GRASS -> 0.046 * k.warmth - 0.072 * k.moisture;
            case LEAVES -> 0.041 * k.warmth - 0.057 * k.moisture;
            case DRY_LEAVES -> 0.028 * k.warmth - 0.034 * k.moisture;
            case WATER -> (-0.022 - 0.023 * k.warmth) * k.ocean;
            case WATER_FOG -> (-0.018 - 0.02 * k.warmth) * k.ocean;
        };
    }

    private static double blue(RegionalAtmospherePalette.Surface surface, RegionalAtmospherePalette.Climate k) {
        return switch (surface) {
            case SKY -> -0.061 * k.warmth + 0.018 * k.moisture;
            case AIR_FOG -> -0.039 * k.warmth + 0.014 * k.moisture;
            case GRASS -> -0.026 * k.warmth + 0.023 * k.moisture;
            case LEAVES -> -0.021 * k.warmth + 0.031 * k.moisture;
            case DRY_LEAVES -> -0.018 * k.warmth + 0.021 * k.moisture;
            case WATER -> (0.021 - 0.074 * k.warmth) * k.ocean;
            case WATER_FOG -> (0.016 - 0.057 * k.warmth) * k.ocean;
        };
    }

    static int tint(int argb, RegionalAtmospherePalette.Surface surface, RegionalAtmospherePalette.Climate climate) {
        double dr = red(surface, climate);
        double db = blue(surface, climate);
        if (dr == 0.0 && db == 0.0) {
            return argb;
        }

        double r = (argb >>> 16 & 0xFF) / 255.0;
        double g = (argb >>> 8 & 0xFF) / 255.0;
        double b = (argb & 0xFF) / 255.0;
        double dg = green(dr, db);
        double strength = strength(r, g, b, dr, dg, db);
        return strength == 0.0 ? argb : argb & 0xFF000000 | quantize(r + strength * dr) << 16 | quantize(g + strength * dg) << 8 | quantize(b + strength * db);
    }

    static Vector3fc tint(Vector3fc base, RegionalAtmospherePalette.Surface surface, RegionalAtmospherePalette.Climate climate) {
        if (base == null) {
            return null;
        } else {
            double dr = red(surface, climate);
            double db = blue(surface, climate);
            if (dr == 0.0 && db == 0.0) {
                return base;
            } else {
                double r = base.x();
                double g = base.y();
                double b = base.z();
                if (valid(r) && valid(g) && valid(b)) {
                    double dg = green(dr, db);
                    double strength = strength(r, g, b, dr, dg, db);
                    return (Vector3fc)(strength == 0.0
                        ? base
                        : new Vector3f(
                            (float)Math.clamp(r + strength * dr, 0.0, 1.0),
                            (float)Math.clamp(g + strength * dg, 0.0, 1.0),
                            (float)Math.clamp(b + strength * db, 0.0, 1.0)
                        ));
                } else {
                    return base;
                }
            }
        }
    }

    public static int tintSteppeGrass(int rgb, double weight) {
        if (weight <= 0.001) {
            return rgb;
        }
        double w = Math.clamp(weight, 0.0, 1.0);
        double r = (rgb >>> 16 & 0xFF) / 255.0;
        double g = (rgb >>> 8 & 0xFF) / 255.0;
        double b = (rgb & 0xFF) / 255.0;
        // Shift lush plains green slightly warmer/yellower (sunlit olive-straw) while keeping natural turf feel.
        double nr = Math.clamp(r + 0.135 * w, 0.0, 1.0);
        double ng = Math.clamp(g + 0.006 * w, 0.0, 1.0);
        double nb = Math.clamp(b - 0.055 * w, 0.0, 1.0);
        return (rgb & 0xFF000000) | (quantize(nr) << 16) | (quantize(ng) << 8) | quantize(nb);
    }

    public static int tintSteppeFoliage(int rgb, double weight) {
        if (weight <= 0.001) {
            return rgb;
        }
        // Subtle sunlit olive-gold shift matching steppe grass without washing out green canopies.
        double w = Math.clamp(weight, 0.0, 1.0) * 0.62;
        double r = (rgb >>> 16 & 0xFF) / 255.0;
        double g = (rgb >>> 8 & 0xFF) / 255.0;
        double b = (rgb & 0xFF) / 255.0;
        double nr = Math.clamp(r + 0.12 * w, 0.0, 1.0);
        double ng = Math.clamp(g + 0.015 * w, 0.0, 1.0);
        double nb = Math.clamp(b - 0.05 * w, 0.0, 1.0);
        return (rgb & 0xFF000000) | (quantize(nr) << 16) | (quantize(ng) << 8) | quantize(nb);
    }

    /** Blends base water color toward luminous glacial rock-flour turquoise (#44CBD2). */
    public static int tintGlacialWater(int rgb, double weight) {
        if (weight <= 0.001) {
            return rgb;
        }
        double w = Math.clamp(weight, 0.0, 1.0);
        double r = (rgb >>> 16 & 0xFF) / 255.0;
        double g = (rgb >>> 8 & 0xFF) / 255.0;
        double b = (rgb & 0xFF) / 255.0;
        double tr = 0x44 / 255.0;
        double tg = 0xCB / 255.0;
        double tb = 0xD2 / 255.0;
        double nr = r + (tr - r) * w;
        double ng = g + (tg - g) * w;
        double nb = b + (tb - b) * w;
        return (rgb & 0xFF000000) | (quantize(nr) << 16) | (quantize(ng) << 8) | quantize(nb);
    }

    private static boolean valid(double c) {
        return Double.isFinite(c) && c >= 0.0 && c <= 1.0;
    }

    private static int quantize(double x) {
        return (int)Math.round(Math.clamp(x, 0.0, 1.0) * 255.0);
    }

    private static double green(double dr, double db) {
        return -(0.2126 * dr + 0.0722 * db) / 0.7152;
    }

    private static double strength(double r, double g, double b, double dr, double dg, double db) {
        double luma = 0.2126 * r + 0.7152 * g + 0.0722 * b;
        double strength = Math.min(1.0, 2.4 * Math.min(luma, 1.0 - luma));
        strength = Math.min(strength, maxStep(r, dr));
        strength = Math.min(strength, maxStep(g, dg));
        return Math.max(0.0, Math.min(strength, maxStep(b, db)));
    }

    private static double maxStep(double c, double delta) {
        return delta > 0.0 ? (1.0 - c) / delta : (delta < 0.0 ? -c / delta : Double.POSITIVE_INFINITY);
    }

    static double spatialWeight(double block) {
        double quart = (block - 2.0) * 0.25;
        double v = quart - Math.floor(quart);
        return v * v * (3.0 - 2.0 * v);
    }

    record Climate(double warmth, double moisture, double ocean) {
        static final RegionalAtmospherePalette.Climate NEUTRAL = new RegionalAtmospherePalette.Climate(0.0, 0.0, 0.0);

        static RegionalAtmospherePalette.Climate fromBiome(float temperature, boolean precipitates, double moistureBias, boolean ocean) {
            double heat = Double.isFinite(temperature) ? Math.clamp((temperature - 0.53) / 0.86, -1.0, 1.0) : 0.0;
            double moisture = Math.clamp((precipitates ? 0.08 : -0.64) + moistureBias, -1.0, 1.0);
            return new RegionalAtmospherePalette.Climate(heat, moisture, ocean ? 1.0 : 0.0);
        }

        static RegionalAtmospherePalette.Climate mix(RegionalAtmospherePalette.Climate a, RegionalAtmospherePalette.Climate b, double t) {
            return new RegionalAtmospherePalette.Climate(
                a.warmth + (b.warmth - a.warmth) * t, a.moisture + (b.moisture - a.moisture) * t, a.ocean + (b.ocean - a.ocean) * t
            );
        }
    }

    enum Surface {
        SKY,
        AIR_FOG,
        GRASS,
        LEAVES,
        DRY_LEAVES,
        WATER,
        WATER_FOG;
    }
}
