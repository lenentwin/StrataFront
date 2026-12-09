package dev.stratafront.terrain;

public final class TerrainNoise {
    private static final double SIMPLEX_SKEW = 0.3660254037844386;
    private static final double SIMPLEX_UNSKEW = 0.21132486540518713;
    private static final double HALF_DIAGONAL = 0.7071067811865476;
    private static final double[] GRADIENT_X = {1, HALF_DIAGONAL, 0, -HALF_DIAGONAL, -1, -HALF_DIAGONAL, 0, HALF_DIAGONAL};
    private static final double[] GRADIENT_Z = {0, HALF_DIAGONAL, 1, HALF_DIAGONAL, 0, -HALF_DIAGONAL, -1, -HALF_DIAGONAL};

    private TerrainNoise() {
    }

    public static long hash(long seed, long x, long z) {
        return mix(seed ^ x * 0x9E3779B185EBCA87L ^ z * 0xC2B2AE3D27D4EB4FL);
    }

    public static long mix(long value) {
        value = (value ^ value >>> 30) * 0xBF58476D1CE4E5B9L;
        value = (value ^ value >>> 27) * 0x94D049BB133111EBL;
        return value ^ value >>> 31;
    }

    public static double unit(long bits) {
        return (bits >>> 11) * 0x1.0p-53;
    }

    static double signed(long bits) {
        return unit(bits) * 2 - 1;
    }

    static double noise(long seed, double x, double z, double wavelength) {
        double gx = x / wavelength;
        double gz = z / wavelength;
        long ix = (long) Math.floor(gx);
        long iz = (long) Math.floor(gz);
        double dx = fade(gx - ix);
        double dz = fade(gz - iz);
        double near = lerp(signed(hash(seed, ix, iz)), signed(hash(seed, ix + 1, iz)), dx);
        double far = lerp(signed(hash(seed, ix, iz + 1)), signed(hash(seed, ix + 1, iz + 1)), dx);
        return lerp(near, far, dz);
    }

    public static double simplex(long seed, double x, double z, double wavelength) {
        x /= wavelength;
        z /= wavelength;
        double skew = (x + z) * SIMPLEX_SKEW;
        long i = (long) Math.floor(x + skew);
        long j = (long) Math.floor(z + skew);
        double unskew = (i + j) * SIMPLEX_UNSKEW;
        double u = x - (i - unskew);
        double v = z - (j - unskew);
        int stepX = u > v ? 1 : 0;
        int stepZ = 1 - stepX;
        return 96 * (corner(seed, i, j, u, v)
            + corner(seed, i + stepX, j + stepZ, u - stepX + SIMPLEX_UNSKEW, v - stepZ + SIMPLEX_UNSKEW)
            + corner(seed, i + 1, j + 1, u - 1 + 2 * SIMPLEX_UNSKEW, v - 1 + 2 * SIMPLEX_UNSKEW));
    }

    private static double corner(long seed, long i, long j, double x, double z) {
        double weight = 0.5 - x * x - z * z;
        if (weight <= 0) {
            return 0;
        }
        int direction = (int) hash(seed, i, j) & 7;
        weight *= weight;
        return weight * weight * (x * GRADIENT_X[direction] + z * GRADIENT_Z[direction]);
    }

    static double clamp(double value, double minimum, double maximum) {
        return Math.max(minimum, Math.min(maximum, value));
    }

    static double smooth(double minimum, double maximum, double value) {
        return fade(clamp((value - minimum) / (maximum - minimum), 0, 1));
    }

    static double smoother(double minimum, double maximum, double value) {
        double t = clamp((value - minimum) / (maximum - minimum), 0, 1);
        return t * t * t * (t * (t * 6 - 15) + 10);
    }

    static double smoothMaximum(double a, double b, double width) {
        double overlap = Math.max(0, width - Math.abs(a - b));
        return Math.max(a, b) + overlap * overlap / (4 * width);
    }

    static double lerp(double from, double to, double ratio) {
        return from + (to - from) * ratio;
    }

    private static double fade(double value) {
        return value * value * (3 - 2 * value);
    }
}
