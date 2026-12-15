package dev.stratafront.terrain;

import static dev.stratafront.terrain.TerrainNoise.*;

/**
 * Pure stateless geological stratigraphy, mechanical resistance, and finite world-space dipping
 * rock contact lenses shared across terrain hardness, cliff rock blocks, coastal formations,
 * and mountain waterfalls.
 *
 * <p>Zero Minecraft imports and zero per-block heap allocations: {@link Contact} instances are
 * served from a pre-allocated flyweight table and {@link Contact#NONE} is returned immediately
 * outside any active contact band.
 */
public final class RockStrata {
    /** Legacy v0/v1 resistance thickness kept bit-exact when water_wind_traces is disabled. */
    public static final double LEGACY_THICKNESS = 38.0;

    private static final Rock[] FOLD = {
        Rock.STONE, Rock.ANDESITE, Rock.STONE, Rock.DIORITE, Rock.GRANITE, Rock.STONE,
        Rock.TUFF, Rock.ANDESITE, Rock.STONE, Rock.DIORITE, Rock.STONE, Rock.COBBLESTONE,
        Rock.STONE, Rock.GRANITE, Rock.ANDESITE, Rock.STONE
    };

    // Rotated hexagonal lattice constants for isolated finite dipping lenses (guaranteed non-merging
    // on the same stratum band: 2 * MAX_REACH = 85.86 < HEX_SPACING - 2 * CENTER_JITTER = 87.0,
    // and CENTER_JITTER + MAX_REACH = 46.43 < HEX_SPACING * 0.5 = 47.0).
    private static final double HEX_SPACING = 94.0;
    private static final double HEX_ROW_HEIGHT = HEX_SPACING * (Math.sqrt(3.0) * 0.5);
    private static final double CENTER_JITTER = 3.5;
    private static final double MIN_SEMI_MAJOR = 29.0;
    private static final double MAX_SEMI_MAJOR = 40.5;
    private static final double MIN_SEMI_MINOR = 24.0;
    private static final double MAX_SEMI_MINOR = 35.0;
    private static final double MAX_WOBBLE = 0.06;
    private static final double MAX_REACH = MAX_SEMI_MAJOR * (1.0 + MAX_WOBBLE);
    private static final double MAX_REACH_SQ = MAX_REACH * MAX_REACH;
    private static final double MAX_CELL_REACH = CENTER_JITTER + MAX_REACH;

    // Vertical lens geometry: peak core thickness 2.6..4.2 blocks (2..5 integer blocks),
    // tapering smoothly to a connected 1-block wedge tip at half-thickness 0.50 and zero outside.
    private static final double MIN_PEAK_HALF_THICK = 1.30;
    private static final double MAX_PEAK_HALF_THICK = 2.10;
    private static final double TIP_HALF_THICK = 0.50;
    private static final double MAX_CONTACT_DELTA_F = MAX_PEAK_HALF_THICK * 1.25 + 0.18;
    private static final double RECESS_DEPTH = 3.4;
    private static final double MAX_RECESS_BELOW_F = (MAX_PEAK_HALF_THICK + RECESS_DEPTH) * 1.25 + 0.25;
    private static final double MAX_RECESS_BLOCKS = 1.6;

    private static final long BAND_SALT = 0x5E3A1C9D4B7F2063L;
    private static final long BAND_STEP = 0x9E3779B97F4A7C15L;
    private static final long CELL_SALT = 0x3C6EF372FE94F82BL;

    private RockStrata() {}

    /** Compact immutable rock-contact sample with zero-allocation flyweight lookup. */
    public record Contact(boolean inLens, boolean darkAccent, double strength, boolean nearCap) {
        public static final Contact NONE = new Contact(false, false, 0.0, false);

        private static final int STRENGTH_STEPS = 128;
        private static final Contact[] POOL = new Contact[4 * STRENGTH_STEPS];

        static {
            for (int flags = 0; flags < 4; flags++) {
                boolean dark = (flags & 2) != 0;
                boolean cap = (flags & 1) != 0;
                int base = flags * STRENGTH_STEPS;
                for (int step = 0; step < STRENGTH_STEPS; step++) {
                    POOL[base + step] = new Contact(true, dark, (step + 1) / (double) STRENGTH_STEPS, cap);
                }
            }
        }

        static Contact of(boolean darkAccent, double strength, boolean nearCap) {
            int step = (int) Math.round(clamp(strength, 0.0, 1.0) * (STRENGTH_STEPS - 1));
            int flags = (darkAccent ? 2 : 0) | (nearCap ? 1 : 0);
            return POOL[flags * STRENGTH_STEPS + step];
        }
    }

    public static double strataOffset(long seed, double x, double z) {
        double regionalFold = simplex(seed + 610, x * 0.64 - z * 0.19, z, 1560);
        double buckle = simplex(seed + 611, x + regionalFold * 270, z * 0.68, 563);
        return 138 * regionalFold + 49 * buckle + 13.5 * simplex(seed + 612, x, z + 44 * buckle, 181);
    }

    public static double mineral(long seed, double x, double z) {
        return simplex(seed + 621, x, z, 520) * 0.79 + simplex(seed + 622, x, z, 118) * 0.21;
    }

    public static double fold(long seed, double x, double z) {
        return simplex(seed + 631, x * 0.71 - z * 0.29, z, 281);
    }

    public static double foldedLevel(double y, double offset, double mineral, double fold) {
        double fault = y * 0.013 + fold * 1.25;
        double phase = Math.abs(fault - Math.floor(fault) - 0.5);
        return y + offset + 19 * phase + 7 * mineral;
    }

    public static Rock stratumRock(long seed, int stratum) {
        return FOLD[(stratum + (int) (seed >>> 49)) & (FOLD.length - 1)];
    }

    public static double resistance(Rock rock) {
        return switch (rock) {
            case ANDESITE, GRANITE -> 0.94;
            case DIORITE -> 0.81;
            case STONE -> 0.61;
            case COBBLESTONE -> 0.39;
            default -> 0.24;
        };
    }

    public static double bedrockResistance(long seed, double x, double y, double z) {
        return bedrockResistance(seed, x, y, z, LEGACY_THICKNESS);
    }

    public static double bedrockResistance(long seed, double x, double y, double z, double thickness) {
        return bedrockResistance(seed, y, strataOffset(seed, x, z), mineral(seed, x, z), fold(seed, x, z), thickness);
    }

    public static double bedrockResistance(long seed, double y, double offset, double mineral, double fold,
                                           double thickness) {
        // Blend the strength of the adjacent strata over part of their thickness. Exposed
        // rock keeps its material boundary, but that boundary cannot tear the heightfield.
        double level = foldedLevel(y, offset, mineral, fold) / thickness - 0.5;
        int stratum = (int) Math.floor(level);
        double blend = smoother(0.04, 0.96, level - stratum);
        double primary = resistance(stratumRock(seed, stratum));
        double secondary = resistance(stratumRock(seed, stratum + 1));
        double before = resistance(stratumRock(seed, stratum - 1));
        double after = resistance(stratumRock(seed, stratum + 2));
        double emerging = before * 0.17 + primary * 0.66 + secondary * 0.17;
        double eroding = primary * 0.17 + secondary * 0.66 + after * 0.17;
        return lerp(emerging, eroding, blend);
    }

    /**
     * Vertical stratigraphic spacing between candidate dipping contact planes.
     * Matches {@code thickness} directly for normal and thick strata ({@code >= 24}),
     * and steps by integer multiples for thin strata so walls never turn into zebra stripes.
     */
    public static double contactPeriod(double thickness) {
        double clamped = Math.max(8.0, thickness);
        if (clamped < 24.0) {
            return clamped * Math.ceil(24.0 / clamped);
        }
        return clamped;
    }

    /**
     * Exact real elevation {@code y} of the nearest dipping rock contact plane around {@code referenceY}
     * for the given column geology.
     */
    public static double contactElevation(double referenceY, double strataOffset, double mineral,
                                          double fold, double thickness) {
        double period = contactPeriod(thickness);
        double folded = foldedLevel(referenceY, strataOffset, mineral, fold);
        int band = (int) Math.round(folded / period);
        return contactElevationForBand(band, referenceY, strataOffset, mineral, fold, period);
    }

    /** Exact real elevation {@code y} of the specified stratum contact {@code band}. */
    public static double contactElevationForBand(int band, double guessY, double strataOffset,
                                                 double mineral, double fold, double period) {
        double target = band * period;
        double y = guessY;
        for (int i = 0; i < 10; i++) {
            double f = foldedLevel(y, strataOffset, mineral, fold);
            double err = f - target;
            if (Math.abs(err) < 1e-7) break;
            double dfdy = (foldedLevel(y + 0.125, strataOffset, mineral, fold)
                - foldedLevel(y - 0.125, strataOffset, mineral, fold)) * 4.0;
            y -= err / dfdy;
        }
        return y;
    }

    /**
     * Convenience world-space contact query evaluating continuous {@link #strataOffset},
     * {@link #mineral}, and {@link #fold} directly at {@code (x, z)}.
     */
    public static Contact contactAt(long seed, int x, int y, int z, double thickness) {
        return contactLens(seed, x, y, z, strataOffset(seed, x, z), mineral(seed, x, z), fold(seed, x, z), thickness);
    }

    /**
     * Evaluates the finite, world-space dipping rock contact lens at {@code (x, y, z)}.
     *
     * <p>Each active lens aligns with a real stratigraphic boundary ({@code foldedLevel == band * period}),
     * has 2–5 blocks core vertical thickness and 30–90 blocks horizontal extent, pinches out smoothly to
     * zero at both ends, and depends purely on world coordinates so mainland cliffs, detached sea
     * arches/stacks, and cliff-foot talus share the exact same sloping contact plane seamlessly across
     * chunk boundaries.
     */
    public static Contact contactLens(long seed, int x, int y, int z,
                                      double strataOffset, double mineral, double fold, double thickness) {
        double period = contactPeriod(thickness);
        double folded = foldedLevel(y, strataOffset, mineral, fold);
        int band = (int) Math.round(folded / period);
        double deltaF = folded - band * period;
        if (Math.abs(deltaF) > MAX_CONTACT_DELTA_F) {
            return Contact.NONE;
        }

        double dfdy = 0.5 * (foldedLevel(y + 1, strataOffset, mineral, fold)
            - foldedLevel(y - 1, strataOffset, mineral, fold));
        double dyBlocks = deltaF / dfdy;
        double absDy = Math.abs(dyBlocks);
        if (absDy >= MAX_PEAK_HALF_THICK) {
            return Contact.NONE;
        }

        long bandSeed = mix(seed ^ BAND_SALT ^ (long) band * BAND_STEP);
        double phi = unit(bandSeed) * (Math.PI * 2.0);
        double cosP = Math.cos(phi);
        double sinP = Math.sin(phi);
        double shiftX = unit(mix(bandSeed + 1L)) * HEX_SPACING;
        double shiftZ = unit(mix(bandSeed + 2L)) * HEX_ROW_HEIGHT;
        double rx = x * cosP + z * sinP + shiftX;
        double rz = -x * sinP + z * cosP + shiftZ;
        long q0 = (long) Math.floor(rz / HEX_ROW_HEIGHT);

        for (int rowOff = 0; rowOff <= 1; rowOff++) {
            long q = q0 + rowOff;
            double rowZ = q * HEX_ROW_HEIGHT;
            if (Math.abs(rz - rowZ) > MAX_CELL_REACH) continue;

            double xShift = (q & 1L) * (HEX_SPACING * 0.5);
            long p = (long) Math.floor((rx - xShift) / HEX_SPACING + 0.5);
            double colX = p * HEX_SPACING + xShift;
            if (Math.abs(rx - colX) > MAX_CELL_REACH) continue;

            long cellBits = hash(bandSeed ^ CELL_SALT, p, q);
            double cx = colX + signed(mix(cellBits + 1L)) * CENTER_JITTER;
            double cz = rowZ + signed(mix(cellBits + 2L)) * CENTER_JITTER;
            double dx = rx - cx;
            double dz = rz - cz;
            if (dx * dx + dz * dz > MAX_REACH_SQ) continue;

            double theta = unit(mix(cellBits + 3L)) * Math.PI;
            double cosT = Math.cos(theta);
            double sinT = Math.sin(theta);
            double u = dx * cosT + dz * sinT;
            double v = -dx * sinT + dz * cosT;
            double semiMajor = MIN_SEMI_MAJOR + unit(mix(cellBits + 4L)) * (MAX_SEMI_MAJOR - MIN_SEMI_MAJOR);
            double semiMinor = MIN_SEMI_MINOR + unit(mix(cellBits + 5L)) * (MAX_SEMI_MINOR - MIN_SEMI_MINOR);
            double rNorm = Math.hypot(u / semiMajor, v / semiMinor);
            if (rNorm >= 1.0 + MAX_WOBBLE) continue;

            double wobble = clamp(simplex(cellBits + 17L, x, z, 28.0) * MAX_WOBBLE, -MAX_WOBBLE, MAX_WOBBLE);
            double rEff = rNorm + wobble;
            if (rEff >= 1.0) continue;

            double rClamped = Math.max(0.0, rEff);
            double profile = Math.pow(1.0 - rClamped * rClamped, 0.65);
            double peakHalfThick = MIN_PEAK_HALF_THICK
                + unit(mix(cellBits + 7L)) * (MAX_PEAK_HALF_THICK - MIN_PEAK_HALF_THICK);
            double localHalfThick = peakHalfThick * profile;
            if (localHalfThick <= TIP_HALF_THICK || absDy >= localHalfThick) {
                return Contact.NONE;
            }

            double rEdge = Math.sqrt(Math.max(1e-6, 1.0 - Math.pow(TIP_HALF_THICK / peakHalfThick, 1.0 / 0.65)));
            double tipFade = smoother(1.0, 0.0, rClamped / rEdge);
            double verticalCore = 1.0 - absDy / localHalfThick;
            double strength = clamp(tipFade * (0.55 + 0.45 * verticalCore), 0.01, 1.0);
            double resDiff = resistance(stratumRock(seed, band)) - resistance(stratumRock(seed, band - 1));
            boolean capLens = isCapLens(cellBits, resDiff);
            boolean darkAccent = isDarkAccent(cellBits, resDiff);
            return Contact.of(darkAccent, strength, capLens);
        }
        return Contact.NONE;
    }

    /**
     * Returns a small soft-bed undercut recess ({@code 0.0..1.6} blocks) immediately beneath a
     * resistant dipping cap lens, smoothly pinching to zero at the lens tips and below the soft bed.
     */
    public static double capLedgeRecess(long seed, int x, int y, int z,
                                        double strataOffset, double mineral, double fold, double thickness) {
        double period = contactPeriod(thickness);
        double folded = foldedLevel(y, strataOffset, mineral, fold);
        int band = (int) Math.round(folded / period);
        double deltaF = folded - band * period;
        if (deltaF >= 0.0 || deltaF < -MAX_RECESS_BELOW_F) {
            return 0.0;
        }

        double dfdy = 0.5 * (foldedLevel(y + 1, strataOffset, mineral, fold)
            - foldedLevel(y - 1, strataOffset, mineral, fold));
        double dyBlocks = deltaF / dfdy;
        if (dyBlocks <= -(MAX_PEAK_HALF_THICK + RECESS_DEPTH)) {
            return 0.0;
        }

        long bandSeed = mix(seed ^ BAND_SALT ^ (long) band * BAND_STEP);
        double phi = unit(bandSeed) * (Math.PI * 2.0);
        double cosP = Math.cos(phi);
        double sinP = Math.sin(phi);
        double shiftX = unit(mix(bandSeed + 1L)) * HEX_SPACING;
        double shiftZ = unit(mix(bandSeed + 2L)) * HEX_ROW_HEIGHT;
        double rx = x * cosP + z * sinP + shiftX;
        double rz = -x * sinP + z * cosP + shiftZ;
        long q0 = (long) Math.floor(rz / HEX_ROW_HEIGHT);

        for (int rowOff = 0; rowOff <= 1; rowOff++) {
            long q = q0 + rowOff;
            double rowZ = q * HEX_ROW_HEIGHT;
            if (Math.abs(rz - rowZ) > MAX_CELL_REACH) continue;

            double xShift = (q & 1L) * (HEX_SPACING * 0.5);
            long p = (long) Math.floor((rx - xShift) / HEX_SPACING + 0.5);
            double colX = p * HEX_SPACING + xShift;
            if (Math.abs(rx - colX) > MAX_CELL_REACH) continue;

            long cellBits = hash(bandSeed ^ CELL_SALT, p, q);
            double cx = colX + signed(mix(cellBits + 1L)) * CENTER_JITTER;
            double cz = rowZ + signed(mix(cellBits + 2L)) * CENTER_JITTER;
            double dx = rx - cx;
            double dz = rz - cz;
            if (dx * dx + dz * dz > MAX_REACH_SQ) continue;

            double theta = unit(mix(cellBits + 3L)) * Math.PI;
            double cosT = Math.cos(theta);
            double sinT = Math.sin(theta);
            double u = dx * cosT + dz * sinT;
            double v = -dx * sinT + dz * cosT;
            double semiMajor = MIN_SEMI_MAJOR + unit(mix(cellBits + 4L)) * (MAX_SEMI_MAJOR - MIN_SEMI_MAJOR);
            double semiMinor = MIN_SEMI_MINOR + unit(mix(cellBits + 5L)) * (MAX_SEMI_MINOR - MIN_SEMI_MINOR);
            double rNorm = Math.hypot(u / semiMajor, v / semiMinor);
            if (rNorm >= 1.0 + MAX_WOBBLE) continue;

            double wobble = clamp(simplex(cellBits + 17L, x, z, 28.0) * MAX_WOBBLE, -MAX_WOBBLE, MAX_WOBBLE);
            double rEff = rNorm + wobble;
            if (rEff >= 1.0) continue;

            double rClamped = Math.max(0.0, rEff);
            double profile = Math.pow(1.0 - rClamped * rClamped, 0.65);
            double peakHalfThick = MIN_PEAK_HALF_THICK
                + unit(mix(cellBits + 7L)) * (MAX_PEAK_HALF_THICK - MIN_PEAK_HALF_THICK);
            double localHalfThick = peakHalfThick * profile;
            if (localHalfThick <= TIP_HALF_THICK) {
                return 0.0;
            }

            double below = -localHalfThick - dyBlocks;
            if (below <= 0.0 || below >= RECESS_DEPTH) {
                return 0.0;
            }

            double resDiff = resistance(stratumRock(seed, band)) - resistance(stratumRock(seed, band - 1));
            if (!isCapLens(cellBits, resDiff)) {
                return 0.0;
            }

            double rEdge = Math.sqrt(Math.max(1e-6, 1.0 - Math.pow(TIP_HALF_THICK / peakHalfThick, 1.0 / 0.65)));
            double tipFade = smoother(1.0, 0.0, rClamped / rEdge);
            double t = below / RECESS_DEPTH;
            double s = Math.sin(Math.PI * t);
            double vert = s * s * (1.18 - 0.36 * t);
            double recessAmp = 1.05 + 0.55 * unit(mix(cellBits + 15L));
            return clamp(recessAmp * tipFade * vert, 0.0, MAX_RECESS_BLOCKS);
        }
        return 0.0;
    }

    private static boolean isCapLens(long cellBits, double resDiff) {
        double threshold = resDiff > 0.05 ? 0.82 : (resDiff >= -0.05 ? 0.48 : 0.25);
        return unit(mix(cellBits + 11L)) < threshold;
    }

    private static boolean isDarkAccent(long cellBits, double resDiff) {
        double threshold = resDiff > 0.12 ? 0.55 : 0.78;
        return unit(mix(cellBits + 13L)) < threshold;
    }
}
