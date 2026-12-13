package dev.stratafront.terrain;

import static dev.stratafront.terrain.TerrainNoise.*;

/**
 * A material survey of the existing dune field. No erosion, water, or height updates.
 * The result is a candidate, never permission to replace a real block.
 */
public final class DryHollows {
    public enum Mark { KEEP, CLAY_CORE, PALE_MARGIN, OUTCROP, SHELTER }

    private final long seed;
    private final double scale;
    private final double strength;
    private final int sea;

    public DryHollows(long seed, TerrainSettings settings, int sea) {
        this.seed = seed;
        this.sea = sea;
        scale = settings.effectiveScale();
        // Avoid sub-block bands and respect deliberately disabled or very low dunes.
        strength = settings.option(WorldOption.DRY_HOLLOWS) == 1
            && settings.rule(BiomeKind.DESERT).weight() > 0
            ? smoother(0.25, 1, scale) * smoother(0, 8, settings.landscape().duneHeight()) : 0;
    }

    double coverage(TerrainEngine.Column c) {
        if (strength == 0 || c.biome() != BiomeKind.DESERT || c.waterLevel() != TerrainEngine.NO_WATER
            || c.river() || c.lake() || c.waterfall() || c.underground().present()
            || c.riverInfluence() > 0 || c.lakeInfluence() > 0 || c.lakeShoreline() > 0) return 0;
        return strength * smoother(0.6, 0.95, c.dryLandscape()) * smoother(0.55, 0.18, c.redSediments())
            * smoother(0.88, 0.16, c.ecotone()) * smoother(0.42, 0.12, c.slope())
            * smoother(sea + 14, sea + 39, c.height());
    }

    /**
     * Thin the existing mask only. Exposed clay survives in small pockets within the pale
     * bed. Two local scales keep the sand edge broken without independent per-block noise.
     * Absolute block coordinates keep the patches continuous across chunk boundaries.
     */
    public Mark weathered(int x, int z, Mark raw) {
        if (raw == Mark.KEEP || raw == Mark.SHELTER) return Mark.KEEP;
        if (raw == Mark.CLAY_CORE
            && simplex(seed + 1531, x, z, 11) + 0.23 * simplex(seed + 1539, x, z, 5) > 0.55) {
            return Mark.CLAY_CORE;
        }
        double wind = simplex(seed + 1532, x, z, 12) + 0.26 * simplex(seed + 1533, x, z, 5);
        double cutoff = switch (raw) {
            case CLAY_CORE -> -0.75;
            case OUTCROP -> -0.38;
            default -> -0.28;
        };
        if (wind < cutoff) return Mark.KEEP;
        return raw == Mark.OUTCROP ? Mark.OUTCROP : Mark.PALE_MARGIN;
    }

    public Mark sample(int x, int z, TerrainEngine.Column c) {
        double fade = coverage(c);
        if (fade <= 0.01) return Mark.KEEP;

        double sx = x / scale + TerrainEngine.ORIGIN_X;
        double sz = z / scale + TerrainEngine.ORIGIN_Z;
        double u = sx * 0.831 - sz * 0.556;
        double v = sx * 0.556 + sz * 0.831;
        double bands = TerrainEngine.duneBands(seed, u, v);
        // Signed distance to the nearest trough, including west/south of the noise origin.
        double trough = 83 * (bands - Math.floor(bands + 0.5));
        double q = trough - 6 - 8.5 * simplex(seed + 1521, u * 0.4, v, 71)
            - 2.4 * simplex(seed + 1522, u * 0.75, v, 22);
        if (q <= -9 || q >= 24) return Mark.KEEP;

        double pocket = fade * smoother(-0.80, 0.12, simplex(seed + 1523, u, v * 0.72, 115));
        double halfWidth = pocket * (3 + 1.5 * simplex(seed + 1524, u, v, 38));
        if (Math.abs(q) < halfWidth) {
            double core = 0.38 + 0.16 * simplex(seed + 1527, x, z, 23);
            return Math.abs(q) < halfWidth * core ? Mark.CLAY_CORE : Mark.PALE_MARGIN;
        }

        // Rock outcrops and small sheltered pockets occupy opposite sides, not a gravel carpet.
        double rock = simplex(seed + 1525, x, z, 41) + 0.30 * simplex(seed + 1526, x, z, 12);
        if (q > 0 && (rock + 0.46) * fade * smoother(24, 7, q) * smoother(1, 5, q) > 0.54)
            return Mark.OUTCROP;
        if (q < 0 && pocket > 0.32 && rock < 0.05 && unit(hash(seed + 1528, x, z)) < 0.095)
            return Mark.SHELTER;
        return Mark.KEEP;
    }
}
