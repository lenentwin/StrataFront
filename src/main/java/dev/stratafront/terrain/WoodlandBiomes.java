package dev.stratafront.terrain;

/** Continuous beta.31 habitat probabilities, plus a separate surface-only ID decision. */
public final class WoodlandBiomes {
    private static final long GROVE_SALT = 0x7FC52E7D0964EAC1L;
    public static final Weights NONE = new Weights(0, 0);

    public record Weights(double alder, double larch) { }

    private WoodlandBiomes() { }

    public static boolean isWoodland(BiomeKind biome) {
        return biome == BiomeKind.ALDER_CARR || biome == BiomeKind.LARCH_WOODLAND;
    }

    /** Gate each surface habitat separately, leaving the original tree draw untouched. */
    static Weights surfaceWeights(long seed, int x, int z, TerrainEngine.Column c,
                                  boolean alderEnabled, boolean larchEnabled) {
        if (c.biome() != BiomeKind.SHIELD || (!alderEnabled && !larchEnabled)) return NONE;
        Weights raw = weights(seed, x, z, c);
        if (raw == NONE || alderEnabled && larchEnabled) return raw;
        return new Weights(alderEnabled ? raw.alder() : 0, larchEnabled ? raw.larch() : 0);
    }

    /** Only the cores receive a registry ID. Tree and understory density taper past this boundary. */
    static BiomeKind core(Weights weights) {
        if (Math.max(weights.alder(), weights.larch()) < 0.24) return null;
        return weights.alder() > weights.larch() ? BiomeKind.ALDER_CARR : BiomeKind.LARCH_WOODLAND;
    }

    /** Keep this raw field independent of the biome option, rules and registry. */
    public static Weights weights(long seed, int x, int z, TerrainEngine.Column c) {
        if (c.river() || c.lake() || c.waterfall() || c.waterLevel() > c.height()
            || c.slope() >= 0.60 || c.height() < TerrainEngine.SEA_LEVEL) return NONE;
        switch (c.biome()) {
            case FOREST, FLOWER_FOREST, BIRCH_FOREST, DARK_FOREST, TAIGA, OLD_GROWTH_PINE_TAIGA,
                 GROVE, SHIELD, YOSEMITE_VALLEY -> { }
            default -> { return NONE; }
        }

        double elevation = c.height() - TerrainEngine.SEA_LEVEL;
        double shelter = (1 - smooth(0.31, 0.60, c.slope())) * (1 - smooth(180, 340, elevation))
            * (1 - smooth(0.18, 0.62, c.dryLandscape())) * (1 - smooth(0.35, 1, c.ecotone()));
        if (shelter <= 0) return NONE;

        // River and lake influence also extend over dry ground. No adjacent column probes.
        double shore = Math.max(c.riverInfluence(), Math.max(c.lakeShoreline(), c.lakeInfluence() * 0.75));
        double moisture = smooth(-0.16, 0.38, c.humidity());
        double temperate = smooth(-0.55, -0.12, c.temperature()) * (1 - smooth(0.36, 0.72, c.temperature()));
        double cool = smooth(-0.92, -0.58, c.temperature()) * (1 - smooth(-0.23, 0.14, c.temperature()));
        double wet = temperate * moisture * (0.19 + 0.81 * smooth(0.04, 0.82, shore))
            * (1 - smooth(0.14, 0.46, c.slope())) * (1 - smooth(75, 186, elevation));
        double drained = cool * (1 - smooth(0.08, 0.61, shore)) * (1 - smooth(0.29, 0.77, c.humidity()))
            * (0.73 + 0.27 * smooth(0.02, 0.21, c.slope()));
        if (wet + drained <= 0) return NONE;

        // World-space groves cross chunk boundaries. Two scales break up the margins.
        double stand = 0.72 * TerrainNoise.simplex(seed ^ GROVE_SALT, x, z, 178)
            + 0.28 * TerrainNoise.simplex(seed ^ (GROVE_SALT + 1), x, z, 61);
        double patch = 0.30 + 0.70 * smooth(-0.59, 0.48, stand);
        double scale = 0.50 * shelter * patch / Math.max(1, wet + drained);
        double alder = wet * scale;
        return new Weights(alder, Math.min(0.50 - alder, drained * scale));
    }

    private static double smooth(double low, double high, double value) {
        double t = Math.clamp((value - low) / (high - low), 0.0, 1.0);
        return t * t * (3 - 2 * t);
    }
}
