package dev.stratafront.terrain;

/**
 * Pure RGB tint mathematics shared between client atmosphere rendering and common/LOD
 * tile builders without introducing any {@code net.minecraft.client.*} dependency.
 */
public final class RegionalTintMath {
    private static final double R_LUMA = 0.2126;
    private static final double G_LUMA = 0.7152;
    private static final double B_LUMA = 0.0722;

    private static final ThreadLocal<Boolean> SUPPRESS_BIOME_TINT = new ThreadLocal<>();

    private RegionalTintMath() {
    }

    /**
     * Suppresses client-side {@code Biome#getGrassColor} steppe grass tinting on the current thread
     * so callers that apply {@link #tintSteppeGrass(int, double)} explicitly (such as SGVK LOD tile
     * builders) read the raw untinted biome color and never double-tint.
     *
     * @return the previous suppression flag to pass to {@link #endRawBiomeColor(boolean)}
     */
    public static boolean beginRawBiomeColor() {
        boolean previous = Boolean.TRUE.equals(SUPPRESS_BIOME_TINT.get());
        if (!previous) {
            SUPPRESS_BIOME_TINT.set(Boolean.TRUE);
        }
        return previous;
    }

    /** Restores the suppression state returned by {@link #beginRawBiomeColor()}. */
    public static void endRawBiomeColor(boolean previous) {
        if (previous) {
            SUPPRESS_BIOME_TINT.set(Boolean.TRUE);
        } else {
            SUPPRESS_BIOME_TINT.remove();
        }
    }

    /** Clears the current thread's biome tint suppression flag. */
    public static void endRawBiomeColor() {
        SUPPRESS_BIOME_TINT.remove();
    }

    /** Returns {@code true} while raw untinted biome color sampling is active on this thread. */
    public static boolean isBiomeTintSuppressed() {
        return Boolean.TRUE.equals(SUPPRESS_BIOME_TINT.get());
    }

    public static int tintLuminancePreserving(int argb, double dr, double db) {
        if (dr == 0.0 && db == 0.0) {
            return argb;
        }
        double r = (argb >>> 16 & 0xFF) / 255.0;
        double g = (argb >>> 8 & 0xFF) / 255.0;
        double b = (argb & 0xFF) / 255.0;
        double dg = lumaBalancedGreen(dr, db);
        double strength = clampStrength(r, g, b, dr, dg, db);
        return strength == 0.0
            ? argb
            : (argb & 0xFF000000)
                | (quantize(r + strength * dr) << 16)
                | (quantize(g + strength * dg) << 8)
                | quantize(b + strength * db);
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

    public static boolean validUnit(double c) {
        return Double.isFinite(c) && c >= 0.0 && c <= 1.0;
    }

    public static int quantize(double x) {
        return (int) Math.round(Math.clamp(x, 0.0, 1.0) * 255.0);
    }

    public static double lumaBalancedGreen(double dr, double db) {
        return -(R_LUMA * dr + B_LUMA * db) / G_LUMA;
    }

    public static double clampStrength(double r, double g, double b, double dr, double dg, double db) {
        double luma = R_LUMA * r + G_LUMA * g + B_LUMA * b;
        double strength = Math.min(1.0, 2.4 * Math.min(luma, 1.0 - luma));
        strength = Math.min(strength, maxStep(r, dr));
        strength = Math.min(strength, maxStep(g, dg));
        return Math.max(0.0, Math.min(strength, maxStep(b, db)));
    }

    private static double maxStep(double c, double delta) {
        return delta > 0.0 ? (1.0 - c) / delta : (delta < 0.0 ? -c / delta : Double.POSITIVE_INFINITY);
    }

    public static double spatialWeight(double block) {
        double quart = (block - 2.0) * 0.25;
        double v = quart - Math.floor(quart);
        return v * v * (3.0 - 2.0 * v);
    }
}
