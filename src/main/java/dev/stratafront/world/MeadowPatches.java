package dev.stratafront.world;

import dev.stratafront.terrain.TerrainNoise;

/** Stateless in world coordinates: a chunk can be sampled in any order, with no neighbour reads. */
final class MeadowPatches {
    static final int SPECIES = 6; // In MeadowFlowers.MIX order.
    static final int NONE = -1;
    private static final double HOLLOW_STRENGTH = 0.32; // Multiplier in [0.726, 1.377], normalized near 1.0.
    private static final double HOLLOW_MAX_MULT = StrictMath.exp(HOLLOW_STRENGTH);
    private static final double HOLLOW_HUE_SHIFT = 0.18; // Max +/-0.18 species unit toward cool tones in hollows.
    private static final double COOL_TONE_CENTER = 3.75; // Cornflower(3) / Azure Bluet(4) / Allium(5).
    private final long seed;
    private final double density;
    private final double maxChance;
    private final double maxHollowChance;
    private final boolean drifts;
    private final double cos, sin;

    MeadowPatches(long seed, double density, boolean drifts) {
        this.seed = seed;
        this.density = density;
        this.maxChance = -Math.expm1(-(0.006 + 0.11) * density);
        this.maxHollowChance = density <= 0 ? 0 : -Math.expm1(-(0.006 + 0.11) * HOLLOW_MAX_MULT * density);
        this.drifts = drifts;
        // A common wind direction, not a local rotation reset at chunk boundaries.
        double angle = drifts ? TerrainNoise.unit(TerrainNoise.mix(seed ^ 0x7f52198bL)) * Math.PI : 0;
        cos = drifts ? StrictMath.cos(angle) : 1;
        sin = drifts ? StrictMath.sin(angle) : 0;
    }

    /** Called only for permitted, dry, gentle slopes. The block/air check stays in the decorator. */
    int flower(int x, int z, double slope) {
        double roll = TerrainNoise.unit(hash(seed + 83, x, z));
        if (roll >= maxChance || roll >= chance(x, z, slope)) return NONE;
        double hue = hue(x, z);
        int base = (int) hue;
        if (drifts && TerrainNoise.unit(hash(seed ^ 0x5ba9167fL, x, z)) < hue - base) base++;
        return base % SPECIES;
    }

    double chance(int x, int z, double slope) {
        if (density <= 0) return 0;
        double value = drifts ? abundance(x, z) : TerrainNoise.unit(cell(x, z));
        double coverage = 0.006 + 0.11 * Math.pow(value, 4) * Math.max(0.25, 1 - slope);
        return -Math.expm1(-coverage * density);
    }

    /** Hollow-modulated overload (V05): keeps exact 3-arg behavior when off or hollowCue is near zero. */
    int flower(int x, int z, double slope, double hollowCue) {
        if (density <= 0) return NONE;
        if (!drifts || !Double.isFinite(hollowCue) || Math.abs(hollowCue) < 1e-6) return flower(x, z, slope);
        double roll = TerrainNoise.unit(hash(seed + 83, x, z));
        if ((slope >= 0 && roll >= maxHollowChance) || roll >= chance(x, z, slope, hollowCue)) return NONE;
        double hue = hue(x, z, hollowCue);
        int base = (int) hue;
        if (TerrainNoise.unit(hash(seed ^ 0x5ba9167fL, x, z)) < hue - base) base++;
        return base % SPECIES;
    }

    double chance(int x, int z, double slope, double hollowCue) {
        if (density <= 0) return 0;
        if (!drifts || !Double.isFinite(hollowCue) || Math.abs(hollowCue) < 1e-6) return chance(x, z, slope);
        double cue = Math.clamp(hollowCue, -1.0, 1.0);
        double value = abundance(x, z);
        double mult = StrictMath.exp(HOLLOW_STRENGTH * cue);
        double coverage = (0.006 + 0.11 * Math.pow(value, 4) * Math.max(0.25, 1 - slope)) * mult;
        return -Math.expm1(-coverage * density);
    }

    private long cell(int x, int z) {
        return hash(seed, Math.floorDiv(x, 18), Math.floorDiv(z, 18));
    }

    private double abundance(int x, int z) {
        double along = cos * x + sin * z + 10 * TerrainNoise.simplex(seed ^ 0x320db5a1L, x, z, 130);
        double across = cos * z - sin * x + 7 * TerrainNoise.simplex(seed ^ 0x142831b5L, x, z, 90);
        // Long, bent swathes with a finer, slightly crossing current to break up parallel bands.
        // A 30 x 12 main footprint stays near the former cell area, not its square outline.
        double main = field(seed ^ 0x7e943d69L, along / 30, across / 12);
        double fine = field(seed ^ 0xc179a0d7L, (along + 0.32 * across) / 20, (across - 0.16 * along) / 9);
        return blend(main, fine, 0.35);
    }

    /** A cyclic coordinate: the integer and its successor are the two local species. */
    double hue(int x, int z) {
        if (!drifts) return Long.remainderUnsigned(cell(x, z) >>> 8, SPECIES);
        double u = cos * x + sin * z;
        double v = cos * z - sin * x + 10 * TerrainNoise.simplex(seed ^ 0x4c0dbd83L, x, z, 124);
        return SPECIES * field(seed ^ 0x30aeb48cL, (u - 0.26 * v) / 112, (v + 0.17 * u) / 67);
    }

    /** Subtle downslope moisture hue shift (max +/-0.18 species unit), seamless across chunks and cyclic wrap. */
    double hue(int x, int z, double hollowCue) {
        double h = hue(x, z);
        if (!drifts || !Double.isFinite(hollowCue) || Math.abs(hollowCue) < 1e-6) return h;
        double cue = Math.clamp(hollowCue, -1.0, 1.0);
        double shift = -HOLLOW_HUE_SHIFT * cue * StrictMath.sin((h - COOL_TONE_CENTER) * (2.0 * Math.PI / SPECIES));
        double shifted = h + shift;
        if (shifted < 0.0) {
            shifted += SPECIES;
            if (shifted >= SPECIES) shifted = 0.0;
        } else if (shifted >= SPECIES) {
            shifted -= SPECIES;
        }
        return shifted;
    }

    private static double field(long salt, double x, double z) {
        int i = (int) Math.floor(x), j = (int) Math.floor(z);
        double dx = fade(x - i), dz = fade(z - j);
        double a = blend(knot(salt, i, j), knot(salt, i + 1, j), dx);
        double b = blend(knot(salt, i, j + 1), knot(salt, i + 1, j + 1), dx);
        return blend(a, b, dz);
    }

    private static double knot(long salt, int i, int j) {
        // Add, don't XOR: opposite lattice nodes must not fold together across the origin.
        return TerrainNoise.unit(TerrainNoise.mix(salt + i * 0x9e3779b97f4a7c15L + j * 0xd1b54a32d192ed03L));
    }

    private static double fade(double t) {
        return t * t * (3 - 2 * t);
    }

    /**
     * Linear interpolation would concentrate samples near 0.5 and thin the old fourth-power bloom.
     * Remap the weighted sum of two independent uniform values by its trapezoidal CDF, so the
     * result is uniform at every offset, not just at the lattice points.
     */
    private static double blend(double a, double b, double t) {
        if (t <= 0) return a;
        if (t >= 1) return b;
        double v = a + t * (b - a);
        double lo = Math.min(t, 1 - t), hi = 1 - lo;
        if (v < lo) return v * v / (2 * lo * hi);
        if (v > hi) return 1 - (1 - v) * (1 - v) / (2 * lo * hi);
        return (v - 0.5 * lo) / hi;
    }

    /** Exact legacy meadow constants, different from TerrainNoise.hash. */
    private static long hash(long seed, int x, int z) {
        return TerrainNoise.mix(seed ^ x * 0x9e3779b97f4a7c15L ^ z * 0xd1b54a32d192ed03L);
    }
}
