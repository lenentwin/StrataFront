package dev.stratafront.eb.core;

/**
 * Counter-based deterministic random number generator Philox4x32-10 per Salmon et al. (2011)
 * and EB-S1 Architecture §2.1 / Contracts §6.
 *
 * <p>Zero mutable state: every sample is a pure function of
 * {@code (worldSeed64, stream, epoch, field, event, ix, iz, lane)}.</p>
 */
public final class EbPhilox {
    public static final int STREAM_HYDRO_OWNERS = 1;
    public static final int STREAM_TECTONICS_GEOLOGY = 2;
    public static final int STREAM_CLIMATE = 3;
    public static final int STREAM_SOILS_KARST = 4;
    public static final int STREAM_ECOLOGY = 5;
    public static final int STREAM_HYDROLOGY = 6;
    public static final int STREAM_DISPLAY = 7;

    public static final int MAX_STREAM = 0xFFFF;
    public static final int MAX_EPOCH = 0xFF;
    public static final int MAX_FIELD = 0xFFFF;
    public static final int MAX_EVENT = 0xFFFFFF; // 16_777_215

    private static final long M0 = 0xD2511F53L;
    private static final long M1 = 0xCD9E8D57L;
    private static final int W0 = 0x9E3779B9;
    private static final int W1 = 0xBB67AE85;
    private static final double INV_2_POW_32 = 1.0 / 4294967296.0;

    private EbPhilox() {}

    /** Packs (stream:16, epoch:8, field:16, event:24) from MSB to LSB with strict range validation. */
    public static long packKeyOffset(int stream, int epoch, int field, int event) {
        if (stream < 0 || stream > MAX_STREAM) {
            throw new IllegalArgumentException("Philox stream out of range [0..65535]: " + stream);
        }
        if (epoch < 0 || epoch > MAX_EPOCH) {
            throw new IllegalArgumentException("Philox epoch out of range [0..255]: " + epoch);
        }
        if (field < 0 || field > MAX_FIELD) {
            throw new IllegalArgumentException("Philox field out of range [0..65535]: " + field);
        }
        if (event < 0 || event > MAX_EVENT) {
            throw new IllegalArgumentException("Philox event out of range [0..16777215]: " + event);
        }
        return ((long) stream << 48)
            | ((long) epoch << 40)
            | ((long) field << 24)
            | (long) event;
    }

    /** Encodes signed int64 (ix, iz) into two's-complement counter [lo32(ix), hi32(ix), lo32(iz), hi32(iz)]. */
    public static int[] counterWords(long ix, long iz) {
        return new int[] {
            (int) ix,
            (int) (ix >>> 32),
            (int) iz,
            (int) (iz >>> 32)
        };
    }

    /** Raw 10-round Philox4x32 permutation on explicit 4-word counter and 2-word key. */
    public static int[] rawPhilox4x32_10(int c0, int c1, int c2, int c3, int k0, int k1) {
        for (int round = 0; round < 10; round++) {
            long prod0 = M0 * (c0 & 0xFFFFFFFFL);
            int a = (int) (prod0 >>> 32);
            int b = (int) prod0;

            long prod1 = M1 * (c2 & 0xFFFFFFFFL);
            int c = (int) (prod1 >>> 32);
            int d = (int) prod1;

            int next0 = c ^ c1 ^ k0;
            int next1 = d;
            int next2 = a ^ c3 ^ k1;
            int next3 = b;

            c0 = next0;
            c1 = next1;
            c2 = next2;
            c3 = next3;
            k0 += W0;
            k1 += W1;
        }
        return new int[] { c0, c1, c2, c3 };
    }

    /** Computes all 4 raw 32-bit lane words for an addressed EB-S1 coordinate and parameter tuple. */
    public static int[] words(long worldSeed64, int stream, int epoch, int field, int event, long ix, long iz) {
        long p = packKeyOffset(stream, epoch, field, event);
        long k = worldSeed64 ^ p;
        return rawPhilox4x32_10(
            (int) ix,
            (int) (ix >>> 32),
            (int) iz,
            (int) (iz >>> 32),
            (int) k,
            (int) (k >>> 32)
        );
    }

    /** Computes a single raw 32-bit word (interpret unsigned via {@code Integer.toUnsignedLong(word)}). */
    public static int word(long worldSeed64, int stream, int epoch, int field, int event, long ix, long iz, int lane) {
        if (lane < 0 || lane > 3) {
            throw new IllegalArgumentException("Philox lane out of range [0..3]: " + lane);
        }
        return words(worldSeed64, stream, epoch, field, event, ix, iz)[lane];
    }

    /** Converts a raw 32-bit word into open uniform U in (0, 1): (uint32(word) + 0.5) / 2^32. */
    public static double wordToOpenUniform(int word) {
        return ((word & 0xFFFFFFFFL) + 0.5) * INV_2_POW_32;
    }

    /** Computes open uniform U in (0, 1) for the addressed coordinate and lane. */
    public static double uniform(long worldSeed64, int stream, int epoch, int field, int event, long ix, long iz, int lane) {
        return wordToOpenUniform(word(worldSeed64, stream, epoch, field, event, ix, iz, lane));
    }
}
