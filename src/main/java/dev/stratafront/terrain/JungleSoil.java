package dev.stratafront.terrain;

import static dev.stratafront.terrain.TerrainNoise.simplex;
import static dev.stratafront.terrain.TerrainNoise.smoother;

/** A colour field for bare ground, not an additional vegetation pass. */
public final class JungleSoil {
    public enum Finish { KEEP, MOSS, HUMUS, OPEN }

    private final long seed;
    private final boolean enabled;

    public JungleSoil(long seed, TerrainSettings settings) {
        this.seed = seed;
        enabled = settings.option(WorldOption.JUNGLE_SOIL) == 1;
    }

    /** The sky light can still settle at FULL. Use actual leaves above the two air cells. */
    public Finish sample(int x, int z, TerrainEngine.Column c, int leaves, int clearance) {
        if (!enabled || c.biome() != BiomeKind.JUNGLE || clearance <= 0 || c.slope() >= 0.43
            || c.river() || c.lake() || c.waterfall() || c.underground().present()
            || c.waterLevel() >= c.height()) return Finish.KEEP;

        Finish finish;
        double cutoff;
        if (leaves >= 4 && c.humidity() > 0.94) {
            finish = Finish.MOSS;
            cutoff = 0.15;
        } else if (leaves >= 3 && c.humidity() > 0.70) {
            finish = Finish.HUMUS;
            cutoff = 0.35;
        } else if (leaves == 0 && c.humidity() < 0.83) {
            finish = Finish.OPEN;
            cutoff = 0.72;
        } else return Finish.KEEP;

        // One broad patch envelope shared by the three exposures. The second wavelength
        // bends its edge. Fade over eight more blocks beyond the hard structure buffer.
        double cover = simplex(seed + 2231, x, z, 21) + 0.23 * simplex(seed + 2239, x, z, 8);
        double fade = smoother(0.43, 0.30, c.slope()) * smoother(0, 8, clearance);
        return cover > cutoff + (1.4 - cutoff) * (1 - fade) ? finish : Finish.KEEP;
    }
}
