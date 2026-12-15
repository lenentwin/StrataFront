package dev.stratafront.eb.core;

/**
 * Coordinate systems, exact floor division, canonical IEEE-754 binary64 helpers,
 * X-then-Z bilinear interpolation, and 9-probe Voronoi macro-owner resolution
 * per EB-S1 Contracts §1, §5 and Architecture §2.2, §3.1.
 */
public final class EbCoords {
    public static final long MAX_ABS_BLOCK = 1L << 45;
    public static final long CHUNK_BLOCKS = 16L;
    public static final long HYDRO_BLOCKS = 32L;
    public static final long COARSE_HYDRO_CELLS = 32L;
    public static final long COARSE_BLOCKS = HYDRO_BLOCKS * COARSE_HYDRO_CELLS; // 1024
    public static final long MACRO_HYDRO_CELLS = 128L;
    public static final long MACRO_BLOCKS = HYDRO_BLOCKS * MACRO_HYDRO_CELLS; // 4096

    public static final double BLOCK_METERS = 16.0;
    public static final double BLOCK_AREA_M2 = 256.0;
    public static final double HYDRO_DELTA_M = 512.0;
    public static final double HYDRO_AREA_M2 = 262_144.0;
    public static final double COARSE_DELTA_M = 16_384.0;
    public static final double MACRO_STEP_M = 65_536.0;

    public static final int OWNER_MAX_HALF_SPAN = 113; // S ± 113 => 227x227
    public static final int OWNER_BOX_SIDE = 2 * OWNER_MAX_HALF_SPAN + 1; // 227
    public static final long OWNER_MAX_DIST2 = 12_800L; // 80^2 + 80^2

    public static final int YEAR_DAYS = 365;
    public static final double DAY_SECONDS = 86_400.0;
    public static final double YEAR_SECONDS = 31_536_000.0;
    public static final int[] MONTH_DAYS = { 31, 28, 31, 30, 31, 30, 31, 31, 30, 31, 30, 31 };

    private static final long NEGATIVE_ZERO_BITS = Double.doubleToRawLongBits(-0.0d);

    private EbCoords() {}

    public static void validateBlockCoord(long b) {
        if (b <= -MAX_ABS_BLOCK || b >= MAX_ABS_BLOCK) {
            throw new IllegalArgumentException("Block coordinate exceeds EB-S1 limit |b| < 2^45: " + b);
        }
    }

    public static void validateBlockCoords(long bx, long bz) {
        validateBlockCoord(bx);
        validateBlockCoord(bz);
    }

    public static long blockToChunk(long b) {
        validateBlockCoord(b);
        return Math.floorDiv(b, CHUNK_BLOCKS);
    }

    public static int blockLocalInChunk(long b) {
        validateBlockCoord(b);
        return (int) Math.floorMod(b, CHUNK_BLOCKS);
    }

    public static long blockToHydro(long b) {
        validateBlockCoord(b);
        return Math.floorDiv(b, HYDRO_BLOCKS);
    }

    public static int blockLocalInHydro(long b) {
        validateBlockCoord(b);
        return (int) Math.floorMod(b, HYDRO_BLOCKS);
    }

    public static long blockToMacro(long b) {
        validateBlockCoord(b);
        return Math.floorDiv(b, MACRO_BLOCKS);
    }

    public static long hydroToMacro(long hydroIdx) {
        return Math.floorDiv(hydroIdx, MACRO_HYDRO_CELLS);
    }

    public static long hydroToCoarse(long hydroIdx) {
        return Math.floorDiv(hydroIdx, COARSE_HYDRO_CELLS);
    }

    public static double blockCenterMeters(long b) {
        validateBlockCoord(b);
        return (b + 0.5) * BLOCK_METERS;
    }

    public static double hydroCenterMeters(long hydroIdx) {
        return (hydroIdx + 0.5) * HYDRO_DELTA_M;
    }

    public static double coarseCenterMeters(long coarseIdx) {
        return (coarseIdx + 0.5) * COARSE_DELTA_M;
    }

    /** Canonicalizes -0.0 to +0.0 and rejects NaN / Infinity for published EB-S1 physical values. */
    public static double canonicalFinite(double v, String fieldName) {
        if (!Double.isFinite(v)) {
            throw new IllegalStateException("Non-finite EB-S1 value in " + fieldName + ": " + v);
        }
        return Double.doubleToRawLongBits(v) == NEGATIVE_ZERO_BITS ? 0.0d : v;
    }

    /** Canonicalizes -0.0 to +0.0 without throwing. */
    public static double canonicalZero(double v) {
        return Double.doubleToRawLongBits(v) == NEGATIVE_ZERO_BITS ? 0.0d : v;
    }

    public static double clamp(double v, double lo, double hi) {
        if (Double.isNaN(v)) {
            throw new IllegalArgumentException("NaN passed to EbCoords.clamp");
        }
        if (v <= lo) return canonicalZero(lo);
        if (v >= hi) return canonicalZero(hi);
        return canonicalZero(v);
    }

    public static double sat(double v) {
        return clamp(v, 0.0, 1.0);
    }

    /** Cubic smoothstep S(a) = t^2 * (3 - 2t) with t = sat(a). */
    public static double smoothstep(double a) {
        double t = sat(a);
        return canonicalZero(t * t * (3.0 - 2.0 * t));
    }

    /** Derivative S'(a) = 6a(1 - a) strictly inside (0, 1), else 0. */
    public static double smoothstepDerivative(double a) {
        if (a > 0.0 && a < 1.0) {
            return canonicalZero(6.0 * a * (1.0 - a));
        }
        return 0.0;
    }

    /**Signed lexicographical comparison of two integer grid pairs (x1, z1) vs (x2, z2). */
    public static int compareLex(long x1, long z1, long x2, long z2) {
        int cx = Long.compare(x1, x2);
        return cx != 0 ? cx : Long.compare(z1, z2);
    }

    /**
     * Mandatory X-then-Z bilinear interpolation per Contracts §5:
     * p0 = (1 - a) * f00 + a * f10
     * p1 = (1 - a) * f01 + a * f11
     * p  = (1 - b) * p0  + b * p1
     */
    public static double bilinear(double f00, double f10, double f01, double f11, double a, double b) {
        double p0 = (1.0 - a) * f00 + a * f10;
        double p1 = (1.0 - a) * f01 + a * f11;
        return canonicalZero((1.0 - b) * p0 + b * p1);
    }

    /**
     * Masked X-then-Z bilinear interpolation in fixed order (0,0), (1,0), (0,1), (1,1)
     * per Contracts §5. Returns {@code Double.NaN} if no corner is valid (caller marks N/A).
     */
    public static double bilinearMasked(
            double f00, boolean ok00,
            double f10, boolean ok10,
            double f01, boolean ok01,
            double f11, boolean ok11,
            double a, double b
    ) {
        if (ok00 && ok10 && ok01 && ok11) {
            return bilinear(f00, f10, f01, f11, a, b);
        }
        double wSum = 0.0;
        double vSum = 0.0;
        if (ok00) {
            double w = (1.0 - a) * (1.0 - b);
            vSum += w * f00;
            wSum += w;
        }
        if (ok10) {
            double w = a * (1.0 - b);
            vSum += w * f10;
            wSum += w;
        }
        if (ok01) {
            double w = (1.0 - a) * b;
            vSum += w * f01;
            wSum += w;
        }
        if (ok11) {
            double w = a * b;
            vSum += w * f11;
            wSum += w;
        }
        if (wSum <= 0.0) {
            return Double.NaN;
        }
        return canonicalZero(vSum / wSum);
    }

    /**
     * Cell-centered bilinear index & fractional offset for physical coordinate xMeters and step deltaMeters:
     * u = x / d - 1/2, i = floor(u), a = u - i.
     */
    public record GridSample1D(long index, double frac) {}

    /** Exact rational index decomposition when probing fine hydro-cell centers (512 m) on coarse grid (16384 m = 32 * 512 m). */
    public static GridSample1D fineOnCoarse(long fineIdx) {
        // Center of fineIdx is (fineIdx + 1/2) * 512. Dividing by 16384 (= 32 * 512) and subtracting 1/2:
        // u = (2 * fineIdx + 1 - 32) / 64 = (2 * fineIdx - 31) / 64.
        long numer = 2L * fineIdx - 31L;
        long idx = Math.floorDiv(numer, 64L);
        long rem = Math.floorMod(numer, 64L);
        return new GridSample1D(idx, rem / 64.0);
    }

    /** Exact rational index decomposition when probing block centers (16 m) on fine hydro-grid (512 m = 32 * 16 m). */
    public static GridSample1D blockOnFine(long blockIdx) {
        // u = (blockIdx + 0.5) / 32 - 0.5 = (2 * blockIdx - 31) / 64.
        long numer = 2L * blockIdx - 31L;
        long idx = Math.floorDiv(numer, 64L);
        long rem = Math.floorMod(numer, 64L);
        return new GridSample1D(idx, rem / 64.0);
    }

    /** Arbitrary meter coordinate on a cell-centered grid of step deltaMeters. */
    public static GridSample1D metersOnGrid(double coordMeters, double deltaMeters) {
        double u = coordMeters / deltaMeters - 0.5;
        long idx = (long) StrictMath.floor(u);
        double frac = clamp(u - idx, 0.0, 1.0);
        return new GridSample1D(idx, frac);
    }

    /** Voronoi macro-owner anchor S(kx, kz) in hydro-cell indices per Architecture §3.1. */
    public record MacroOwner(long kx, long kz, long sx, long sz) implements Comparable<MacroOwner> {
        @Override
        public int compareTo(MacroOwner other) {
            return compareLex(this.kx, this.kz, other.kx, other.kz);
        }
    }

    /**
     * Computes anchor S(kx, kz) in hydro-cell coordinates using exact integer discretization:
     * j = floor(33 * uint32(word) / 2^32) - 16.
     */
    public static MacroOwner macroAnchor(long worldSeed64, long kx, long kz) {
        int[] words = EbPhilox.words(worldSeed64, EbPhilox.STREAM_HYDRO_OWNERS, 0, 0, 0, kx, kz);
        int j0 = (int) ((33L * (words[0] & 0xFFFFFFFFL)) >>> 32) - 16;
        int j1 = (int) ((33L * (words[1] & 0xFFFFFFFFL)) >>> 32) - 16;
        long sx = MACRO_HYDRO_CELLS * kx + 64L + j0;
        long sz = MACRO_HYDRO_CELLS * kz + 64L + j1;
        return new MacroOwner(kx, kz, sx, sz);
    }

    /**
     * Establishes the Voronoi macro-owner of hydro-cell (ix, iz) in 9 probes (radius = 1),
     * breaking ties by signed lexicographical (kx, kz) per Architecture §3.1.
     */
    public static MacroOwner ownerOfHydroCell(long worldSeed64, long ix, long iz) {
        return ownerOfHydroCellWithRadius(worldSeed64, ix, iz, 1);
    }

    /** Reference owner lookup with configurable square search radius (used to verify radius 1 == radius 3). */
    public static MacroOwner ownerOfHydroCellWithRadius(long worldSeed64, long ix, long iz, int searchRadius) {
        long baseKx = hydroToMacro(ix);
        long baseKz = hydroToMacro(iz);
        MacroOwner best = null;
        long bestDist2 = Long.MAX_VALUE;
        for (int dkX = -searchRadius; dkX <= searchRadius; dkX++) {
            long kx = baseKx + dkX;
            for (int dkZ = -searchRadius; dkZ <= searchRadius; dkZ++) {
                long kz = baseKz + dkZ;
                MacroOwner candidate = macroAnchor(worldSeed64, kx, kz);
                long dx = ix - candidate.sx();
                long dz = iz - candidate.sz();
                long d2 = dx * dx + dz * dz;
                if (best == null || d2 < bestDist2 || (d2 == bestDist2 && candidate.compareTo(best) < 0)) {
                    best = candidate;
                    bestDist2 = d2;
                }
            }
        }
        return best;
    }
}
