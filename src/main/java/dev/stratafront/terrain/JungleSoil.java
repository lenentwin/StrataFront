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

    /**
     * V08 Tsingy stone-rib canyon floor & immediate jungle-edge soil transition.
     *
     * <p>Strictly bounded to dry, gentle {@link BiomeKind#TSINGY_SPIRES} canyon floors
     * ({@code tsingyLift < 1.35}, {@code slope < 0.36}, {@code clearance > 0}) or the immediate
     * {@link BiomeKind#JUNGLE} transition border ({@code ecotone > 0.15}). Produces damp moss/humus
     * accents along shaded rock-rib bases ({@code tsingyLift in [0.45, 1.35)} or {@code leaves >= 3})
     * while keeping narrow sunlit floor corridors ({@code leaves == 0 && tsingyLift < 0.45}) bright
     * and open ({@link Finish#OPEN} / {@link Finish#KEEP}) and interrupting dark ribbons in tight
     * narrows so canyon exits always stay unobstructed.
     */
    public static Finish sampleTsingyTransition(long seed, int x, int z, TerrainEngine.Column c,
                                                double tsingyLift, int leaves, int clearance) {
        if (c == null || clearance <= 0 || c.slope() >= 0.36
            || c.river() || c.lake() || c.waterfall() || c.underground().present()
            || c.waterLevel() >= c.height()
            || tsingyLift < 0.0 || tsingyLift >= 1.35) {
            return Finish.KEEP;
        }
        boolean isTsingy = c.biome() == BiomeKind.TSINGY_SPIRES;
        boolean isJungleEdge = c.biome() == BiomeKind.JUNGLE && c.ecotone() > 0.15;
        if (!isTsingy && !isJungleEdge) return Finish.KEEP;

        double cover = simplex(seed + 2267, x, z, 19.0) + 0.25 * simplex(seed + 2273, x, z, 7.0);
        double breakNoise = simplex(seed + 2281, x, z, 13.0);
        double fade = smoother(0.36, 0.24, c.slope()) * smoother(0, 8, clearance);

        // Narrow sunlit canyon floor corridors stay bright and open (never darkened).
        if (leaves == 0 && tsingyLift < 0.45) {
            double openCutoff = 0.38;
            return cover > openCutoff + (1.20 - openCutoff) * (1.0 - fade) ? Finish.OPEN : Finish.KEEP;
        }

        // Shaded limestone rock-rib base skirt along canyon walls.
        if (isTsingy && tsingyLift >= 0.45) {
            // Interrupt dark edges in sunlit tight narrows so passages stay breathable.
            if (leaves == 0 && breakNoise < -0.45) return Finish.KEEP;
            double shadeBoost = leaves >= 3 ? 0.35 : (leaves >= 1 ? 0.15 : 0.0);
            double ribBoost = 0.32 * smoother(0.45, 1.10, tsingyLift);
            double drive = cover + shadeBoost + ribBoost - 0.95 * (1.0 - fade);
            if (drive > 0.30) {
                return (tsingyLift >= 0.80 || leaves >= 4 || breakNoise > 0.22) ? Finish.MOSS : Finish.HUMUS;
            }
            if (drive > -0.05) {
                return Finish.HUMUS;
            }
            return Finish.KEEP;
        }

        // Canopy-shaded floor pockets in Tsingy corridors or immediate Jungle ecotone edge.
        if (leaves >= 3) {
            if (breakNoise < -0.48) return Finish.KEEP;
            double ecotoneFade = isJungleEdge ? smoother(0.15, 0.55, c.ecotone()) : 1.0;
            double drive = cover - 1.05 * (1.0 - fade * ecotoneFade);
            if (leaves >= 4 && drive > 0.18) return Finish.MOSS;
            if (drive > 0.05) return Finish.HUMUS;
        }
        return Finish.KEEP;
    }
}
