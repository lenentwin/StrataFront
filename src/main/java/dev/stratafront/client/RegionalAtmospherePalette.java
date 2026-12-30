package dev.stratafront.client;

import dev.stratafront.terrain.RegionalTintMath;
import org.joml.Vector3f;
import org.joml.Vector3fc;

public final class RegionalAtmospherePalette {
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
        return RegionalTintMath.tintLuminancePreserving(argb, red(surface, climate), blue(surface, climate));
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
                if (RegionalTintMath.validUnit(r) && RegionalTintMath.validUnit(g) && RegionalTintMath.validUnit(b)) {
                    double dg = RegionalTintMath.lumaBalancedGreen(dr, db);
                    double strength = RegionalTintMath.clampStrength(r, g, b, dr, dg, db);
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
        return RegionalTintMath.tintSteppeGrass(rgb, weight);
    }

    public static int tintSteppeFoliage(int rgb, double weight) {
        return RegionalTintMath.tintSteppeFoliage(rgb, weight);
    }

    /** Blends base water color toward luminous glacial rock-flour turquoise (#44CBD2). */
    public static int tintGlacialWater(int rgb, double weight) {
        return RegionalTintMath.tintGlacialWater(rgb, weight);
    }

    static double spatialWeight(double block) {
        return RegionalTintMath.spatialWeight(block);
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
