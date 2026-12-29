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

    /**
     * Evaluates 2D simplex noise along with its exact analytical partial derivatives.
     * Writes {@code out[0] = value}, {@code out[1] = dValue/dx}, {@code out[2] = dValue/dz}.
     */
    static void simplexGrad(long seed, double x, double z, double wavelength, double[] out) {
        double invW = 1.0 / wavelength;
        double sx = x * invW;
        double sz = z * invW;
        double skew = (sx + sz) * SIMPLEX_SKEW;
        long i = (long) Math.floor(sx + skew);
        long j = (long) Math.floor(sz + skew);
        double unskew = (i + j) * SIMPLEX_UNSKEW;
        double x0 = sx - (i - unskew);
        double z0 = sz - (j - unskew);
        int stepX = x0 > z0 ? 1 : 0;
        int stepZ = 1 - stepX;
        double x1 = x0 - stepX + SIMPLEX_UNSKEW;
        double z1 = z0 - stepZ + SIMPLEX_UNSKEW;
        double x2 = x0 - 1.0 + 2.0 * SIMPLEX_UNSKEW;
        double z2 = z0 - 1.0 + 2.0 * SIMPLEX_UNSKEW;

        double val = 0.0;
        double dx = 0.0;
        double dz = 0.0;

        double t0 = 0.5 - x0 * x0 - z0 * z0;
        if (t0 > 0.0) {
            int d = (int) hash(seed, i, j) & 7;
            double gx = GRADIENT_X[d];
            double gz = GRADIENT_Z[d];
            double dot = gx * x0 + gz * z0;
            double t2 = t0 * t0;
            double t3 = t2 * t0;
            double t4 = t2 * t2;
            val += t4 * dot;
            double k = -8.0 * t3 * dot;
            dx += k * x0 + t4 * gx;
            dz += k * z0 + t4 * gz;
        }
        double t1 = 0.5 - x1 * x1 - z1 * z1;
        if (t1 > 0.0) {
            int d = (int) hash(seed, i + stepX, j + stepZ) & 7;
            double gx = GRADIENT_X[d];
            double gz = GRADIENT_Z[d];
            double dot = gx * x1 + gz * z1;
            double t2 = t1 * t1;
            double t3 = t2 * t1;
            double t4 = t2 * t2;
            val += t4 * dot;
            double k = -8.0 * t3 * dot;
            dx += k * x1 + t4 * gx;
            dz += k * z1 + t4 * gz;
        }
        double t2c = 0.5 - x2 * x2 - z2 * z2;
        if (t2c > 0.0) {
            int d = (int) hash(seed, i + 1, j + 1) & 7;
            double gx = GRADIENT_X[d];
            double gz = GRADIENT_Z[d];
            double dot = gx * x2 + gz * z2;
            double t2 = t2c * t2c;
            double t3 = t2 * t2c;
            double t4 = t2 * t2;
            val += t4 * dot;
            double k = -8.0 * t3 * dot;
            dx += k * x2 + t4 * gx;
            dz += k * z2 + t4 * gz;
        }
        out[0] = 96.0 * val;
        out[1] = 96.0 * dx * invW;
        out[2] = 96.0 * dz * invW;
    }

    /**
     * Musgrave multiplicative ridged multifractal in [0, 1]. Higher octaves are weighted by the
     * previous octave's ridge signal so peaks stay razor-sharp while valleys stay smooth & concave.
     */
    static double ridgedMultifractal(long seed, double x, double z, double wavelength, int octaves, double gain) {
        double sum = 0.0;
        double norm = 0.0;
        double amp = 1.0;
        double weight = 1.0;
        double wl = wavelength;
        // Irrational-like rotation per octave breaks axis alignment completely
        double rx = x;
        double rz = z;
        for (int o = 0; o < octaves; o++) {
            double n = simplex(seed + o * 137L, rx, rz, wl);
            double signal = 1.0 - Math.abs(n);
            signal *= signal;
            signal *= weight;
            weight = clamp(signal * gain, 0.0, 1.0);
            sum += signal * amp;
            norm += amp;
            amp *= 0.5;
            wl *= 0.48;
            double nx = rx * 0.80 - rz * 0.60;
            double nz = rx * 0.60 + rz * 0.80;
            rx = nx;
            rz = nz;
        }
        return norm > 0.0 ? sum / norm : 0.0;
    }

    /**
     * Derivative-weighted "Swiss" ridged erosion turbulence in [0, 1]. Accumulates analytical
     * derivatives across octaves, warping higher frequencies downhill and damping them in steep
     * gullies/valleys to produce crisp alpine ridges & smooth concave basins.
     */
    static double swissRidged(long seed, double x, double z, double wavelength, int octaves,
                              double warp, double damp, double[] scratch) {
        double sum = 0.0;
        double norm = 0.0;
        double amp = 1.0;
        double wl = wavelength;
        double dSumX = 0.0;
        double dSumZ = 0.0;
        double px = x;
        double pz = z;
        for (int o = 0; o < octaves; o++) {
            simplexGrad(seed + o * 193L, px + warp * dSumX, pz + warp * dSumZ, wl, scratch);
            double n = scratch[0];
            double gX = scratch[1] * wl;
            double gZ = scratch[2] * wl;
            // Ridged signal: 1 - |n|, with matching derivative sign flip
            double sign = n >= 0.0 ? -1.0 : 1.0;
            double ridge = 1.0 - Math.abs(n);
            double signal = ridge * ridge;
            double derivScale = 2.0 * ridge * sign;
            dSumX += amp * derivScale * gX;
            dSumZ += amp * derivScale * gZ;
            double slopeAtten = 1.0 / (1.0 + damp * (dSumX * dSumX + dSumZ * dSumZ));
            sum += amp * signal * slopeAtten;
            norm += amp;
            amp *= 0.5;
            wl *= 0.49;
            // Slight domain rotation per octave
            double nx = px * 0.80 - pz * 0.60;
            double nz = px * 0.60 + pz * 0.80;
            px = nx;
            pz = nz;
            double ndx = dSumX * 0.80 - dSumZ * 0.60;
            double ndz = dSumX * 0.60 + dSumZ * 0.80;
            dSumX = ndx;
            dSumZ = ndz;
        }
        return norm > 0.0 ? clamp(sum / norm, 0.0, 1.0) : 0.0;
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

    public static double clamp(double value, double minimum, double maximum) {
        return Math.max(minimum, Math.min(maximum, value));
    }

    public static double smooth(double minimum, double maximum, double value) {
        return fade(clamp((value - minimum) / (maximum - minimum), 0, 1));
    }

    public static double smoother(double minimum, double maximum, double value) {
        double t = clamp((value - minimum) / (maximum - minimum), 0, 1);
        return t * t * t * (t * (t * 6 - 15) + 10);
    }

    static double smoothMaximum(double a, double b, double width) {
        double overlap = Math.max(0, width - Math.abs(a - b));
        return Math.max(a, b) + overlap * overlap / (4 * width);
    }

    public static double lerp(double from, double to, double ratio) {
        return from + (to - from) * ratio;
    }

    private static double fade(double value) {
        return value * value * (3 - 2 * value);
    }
}
