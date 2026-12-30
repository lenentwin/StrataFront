package dev.stratafront.terrain;

import java.util.List;

import static dev.stratafront.terrain.TerrainNoise.*;
import static dev.stratafront.terrain.WorldOption.*;

/** Navigable karst galleries carved along folded bedding planes across configurable vertical tiers. */
final class KarstGalleryFeature implements CaveFeature {
    private final CaveContext ctx;
    private final double density;
    private final double size;
    private final int minY;
    private final int maxY;

    KarstGalleryFeature(CaveContext ctx, TerrainSettings world) {
        this.ctx = ctx;
        this.density = clamp(world.option(KARST_DENSITY), 0, 4);
        this.size = clamp(world.option(KARST_SIZE), 0, 4);
        this.minY = (int) Math.round(Math.min(world.option(KARST_MIN_Y), world.option(KARST_MAX_Y)));
        this.maxY = (int) Math.round(Math.max(world.option(KARST_MIN_Y), world.option(KARST_MAX_Y)));
    }

    boolean enabled() {
        return density > 0.01 && size > 0.01;
    }

    @Override
    public void sample(List<TectonicCaveGenerator.Interval> output, int x, int z, double wx, double wz,
                       TerrainEngine.Column surface, int bottom, int ceiling, double dryScale,
                       double wallRough, Object prepared) {
        int effMin = Math.max(bottom, minY);
        int effMax = Math.min(ceiling, maxY);
        if (effMax - effMin < 4) return;

        double densityInv = 1.0 / Math.sqrt(clamp(density, 0.25, 4.0));
        double spacing = clamp(ctx.settings.faultSpacing() * 0.78 * densityInv, 140, 440);
        double halfWidth = clamp(ctx.settings.faultWidth() * 0.72 * size, 2.2, 44.0) * dryScale;
        double sea = ctx.bounds.seaLevel();
        double strata = surface.strataOffset();

        carveTier(output, 0, x, z, wx, wz,
            sea - 4 + 0.14 * strata + 26 * simplex(ctx.seed + 201, x, z, 280),
            spacing, halfWidth, effMin, effMax, wallRough);

        carveTier(output, 1, x, z, wx, wz,
            sea - 50 + 0.12 * strata + 26 * simplex(ctx.seed + 211, x, z, 260),
            spacing * 1.10, halfWidth * 1.08, Math.max(effMin, ctx.bounds.minY() + 34), effMax, wallRough);

        if (effMax > sea + 85) {
            double upMaxReach = maxTierReach(halfWidth * 0.98);
            for (int upTier = 1; upTier <= 6; upTier++) {
                double tierY = sea + 55 + upTier * 105 + 0.12 * strata + 30 * simplex(ctx.seed + 230 + upTier, x, z, 290);
                if (tierY - upMaxReach > effMax) break;
                carveTier(output, 10 + upTier, x, z, wx, wz, tierY,
                    spacing * 1.15, halfWidth * 0.98, effMin, effMax, wallRough);
            }
        }

        if (ctx.deep || effMin < sea - 100) {
            double depthStep = effMin < -512 ? 175.0 : 105.0;
            double depthMaxReach = maxTierReach(halfWidth * 1.18);
            for (int depthTier = 1; depthTier <= 10; depthTier++) {
                double tierY = sea - 115 - depthTier * depthStep + 0.10 * strata + 34 * simplex(ctx.seed + 250 + depthTier, x, z, 310);
                if (tierY + depthMaxReach < Math.max(effMin, bottom + 36)) break;
                int depthId = depthTier <= 6 ? 4 + depthTier : 14 + depthTier;
                carveTier(output, depthId, x, z, wx, wz, tierY,
                    spacing * 1.24, halfWidth * 1.18, Math.max(effMin, bottom + 36), effMax, wallRough);
            }
        }
    }

    private double maxTierReach(double baseHalfWidth) {
        return (3.4 + 0.42 * baseHalfWidth * 1.20) * 1.65 + ctx.settings.hallSize() * 0.14 + 2.0;
    }

    private void carveTier(List<TectonicCaveGenerator.Interval> output, int tier, int x, int z, double wx, double wz,
                           double centerY, double spacing, double baseHalfWidth,
                           int bottom, int ceiling, double wallRough) {
        double maxReach = maxTierReach(baseHalfWidth);
        if (centerY - maxReach > ceiling || centerY + maxReach < bottom) return;
        long tierSeed = ctx.seed + 300L + tier * 37L;
        double ox = (tier * 97) - 130;
        double oz = (tier * 61) + 85;
        double fieldA = simplex(tierSeed, wx + ox, wz + oz, spacing);
        double fieldB = simplex(tierSeed + 1, wx - oz * 0.7, wz + ox * 0.8, spacing * 1.48);

        double swell = 0.65 + 0.55 * (0.5 + 0.5 * simplex(tierSeed + 2, x, z, 110));
        double cutShift = clamp((1.0 - density) * 0.22, -0.35, 0.35);
        double activeA = smoother(-0.34 + cutShift, 0.14 + cutShift, simplex(tierSeed + 3, x, z, spacing * 1.35));
        double activeB = smoother(0.10 + cutShift, 0.52 + cutShift, simplex(tierSeed + 4, x, z, spacing * 1.45));

        double fieldHalfA = (baseHalfWidth * swell * activeA) * 2.55 / spacing;
        double fieldHalfB = (baseHalfWidth * 0.82 * swell * activeB) * 2.55 / (spacing * 1.48);

        double dA = fieldHalfA > 1e-4 ? Math.abs(fieldA) / fieldHalfA : 2.0;
        double dB = fieldHalfB > 1e-4 ? Math.abs(fieldB) / fieldHalfB : 2.0;
        double d = Math.min(dA, dB);
        if (d >= 1.0) return;

        double arch = Math.sqrt(Math.max(0, 1 - d * d));
        double junction = (1 - smooth(0.35, 1.15, dA)) * (1 - smooth(0.35, 1.15, dB));
        double halfH = (3.4 + 0.42 * baseHalfWidth * swell) * (1 + 0.65 * junction)
            + ctx.settings.hallSize() * 0.14 * junction;

        double floorY = centerY - halfH * (0.40 + 0.60 * arch) + 0.85 * wallRough;
        double roofY = centerY + halfH * arch + 1.55 * wallRough;

        int floor = Math.max(bottom, (int) Math.ceil(floorY));
        int roof = Math.min(ceiling, (int) Math.floor(roofY));
        if (roof - floor >= 2) output.add(new TectonicCaveGenerator.Interval(floor, roof));
    }
}
