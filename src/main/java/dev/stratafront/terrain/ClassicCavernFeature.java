package dev.stratafront.terrain;

import java.util.List;

import static dev.stratafront.terrain.TerrainNoise.*;
import static dev.stratafront.terrain.WorldOption.*;

/**
 * Unified sweeping subterranean caverns & winding terraced highways tailored to Stratafront's
 * folded geology. Continuous undulating trunk arteries weave across vertical tiers to connect
 * karst galleries, breakdown domes, tectonic faults, and alpine mountain/glacial caverns into
 * one cohesive underground system (while keeping deep lava vaults sealed).
 */
final class ClassicCavernFeature implements CaveFeature {
    private final CaveContext ctx;
    private final double density;
    private final double size;
    private final int minY;
    private final int maxY;

    ClassicCavernFeature(CaveContext ctx, TerrainSettings world) {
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
        if (effMax - effMin < 10) return;

        double sea = ctx.bounds.seaLevel();
        double strata = surface.strataOffset();
        double sizeScale = clamp(Math.pow(size, 0.78), 0.50, 2.75) * dryScale;
        double densityShift = clamp((1.0 - density) * 0.12, -0.24, 0.28);

        // Band 0: Deep undulating deepslate amphitheaters & continuous trunk arteries.
        double deepCenter = Math.max(effMin + 24.0, sea - 78.0) + 0.14 * strata
            + 30.0 * simplex(ctx.seed + 7101L, x, z, 230.0);
        carveBand(output, 0, x, z, wx, wz, deepCenter, effMin, Math.min(effMax, (int) sea + 24),
            sizeScale * 1.12, densityShift, wallRough, 1.0);

        // Band 1: Mid-elevation lush/stone sweeping caverns undulating between shallow & deep tiers.
        double midCenter = sea - 18.0 + 0.18 * strata
            + 34.0 * simplex(ctx.seed + 7109L, x, z, 250.0);
        carveBand(output, 1, x, z, wx, wz, midCenter, effMin, effMax,
            sizeScale * 1.02, densityShift + 0.02, wallRough, 0.95);

        // Band 2: Ascending alpine connector caverns under tall mountains, tying valleys to mountain/glacial rifts.
        if (effMax > sea + 110) {
            int maxAlpineBands = effMax > sea + 600 ? 3 : 2;
            for (int a = 0; a < maxAlpineBands; a++) {
                double alpineCenter = sea + 95.0 + a * 210.0 + 0.16 * strata
                    + 48.0 * simplex(ctx.seed + 7130L + a * 11L, x, z, 270.0);
                if (alpineCenter - 40.0 * sizeScale > effMax) break;
                carveBand(output, 10 + a, x, z, wx, wz, alpineCenter, Math.max(effMin, (int) sea - 8), effMax,
                    sizeScale * 0.96, densityShift + 0.04, wallRough, 0.88);
            }
        }

        // Band 3: Deep abyssal trunk network for Deep / Extended / 4K worlds (links down to megacaverns).
        if (effMin < sea - 160) {
            double step = Math.max(150.0, 195.0 * clamp(Math.sqrt(size), 0.75, 1.55));
            for (int d = 1; d <= 10; d++) {
                double abyssCenter = sea - 110.0 - d * step + 0.14 * strata
                    + 54.0 * simplex(ctx.seed + 7160L + d * 13L, x, z, 310.0);
                if (abyssCenter + 48.0 * sizeScale < effMin + 24) break;
                carveBand(output, 20 + d, x, z, wx, wz, abyssCenter, effMin, effMax,
                    sizeScale * 1.18, densityShift + 0.03, wallRough, 1.05);
            }
        }
    }

    private void carveBand(List<TectonicCaveGenerator.Interval> output, int band, int x, int z,
                           double wx, double wz, double centerY, int minY, int maxY,
                           double sizeScale, double densityShift, double wallRough, double spanMult) {
        double maxReach = (26.0 + 14.0 * sizeScale) * spanMult;
        if (centerY - maxReach > maxY || centerY + maxReach < minY) return;

        long s = ctx.seed + 7200L + band * 97L;
        double ox = (band * 173.0) - 210.0;
        double oz = (band * 119.0) + 145.0;
        double warpScale = clamp(128.0 * (0.80 + 0.35 * sizeScale), 96.0, 240.0);
        double warpAmp = 32.0 + 14.0 * sizeScale;
        double lwx = wx + ox + warpAmp * simplex(s + 1, x, z, warpScale);
        double lwz = wz + oz + warpAmp * simplex(s + 2, x, z, warpScale);

        // Large-period crossing continuous trunk ridges give colossal, navigable highways
        // separated by real solid rock massifs (connected 3D network without Swiss-cheese spaghetti).
        double ridgePeriod = clamp(228.0 * (0.82 + 0.36 * sizeScale), 175.0, 420.0);
        double ridgeA = 1.0 - Math.abs(simplex(s + 6, lwx, lwz, ridgePeriod));
        double ridgeB = 1.0 - Math.abs(simplex(s + 8, lwx * 0.72 - lwz * 0.69, lwx * 0.69 + lwz * 0.72, ridgePeriod * 1.44));
        double widthBoost = clamp((sizeScale - 0.85) * 0.035, -0.02, 0.065);
        double galleryA = smoother(0.90 + densityShift * 0.25 - widthBoost, 0.98, ridgeA);
        double galleryB = smoother(0.925 + densityShift * 0.25 - widthBoost, 0.985, ridgeB) * 0.92;
        double junction = galleryA * galleryB;

        // Grand amphitheater halls bloom dramatically along wider intervals of the trunk network.
        double swell = smoother(-0.10, 0.58, simplex(s + 3, x, z, 360.0));
        double hallRaw = simplex(s + 4, lwx, lwz, ridgePeriod * 0.92) * 0.74
            + simplex(s + 5, x, z, 46.0) * 0.26;
        double hallOpen = smoother(0.49 + densityShift * 0.5 - widthBoost * 0.4, 0.83 + densityShift * 0.3, hallRaw) * swell;

        double open = Math.max(Math.max(galleryA, galleryB), hallOpen);
        open = Math.min(1.40, open + 0.42 * junction);
        if (open <= 0.02) return;

        // Asymmetric terraced floor (stepped geological benches) + high vaulted ceiling for lush vines/moss.
        double rawDepth = (5.0 + 16.0 * open * sizeScale) * spanMult + wallRough * 1.25;
        double terracedDepth = Math.round(rawDepth * 0.5) * 2.0;
        double floorOffset = lerp(rawDepth, terracedDepth, 0.56);

        double roofHeight = (6.5 + 22.0 * Math.pow(open, 0.80) * sizeScale) * spanMult + wallRough * 2.35;

        int floor = Math.max(minY, (int) Math.floor(centerY - floorOffset));
        int roof = Math.min(maxY, (int) Math.ceil(centerY + roofHeight));
        if (roof - floor < 4) return;

        // Sculpted flared, weathered, cracked & split rock pillars inside wide halls and artery junctions.
        float pillarCore = 0f;
        int pillarSalt = 0;
        if (open > 0.54) {
            double pScale = 18.0 + 5.0 * sizeScale;
            double pVal = simplex(s + 7, x, z, pScale);
            if (pVal > 0.62) {
                pillarCore = (float) clamp((pVal - 0.62) / 0.34, 0.02, 1.0);
                int pgx = Math.floorDiv(x, (int) pScale);
                int pgz = Math.floorDiv(z, (int) pScale);
                pillarSalt = (int) mix(hash(s + 71L, pgx, pgz));
            }
        }

        // Connected classic caverns stay lava-free; deep lava lakes live inside sealed hard-to-reach vaults.
        output.add(new TectonicCaveGenerator.Interval(
            floor, roof, TectonicCaveGenerator.KIND_KARST, TerrainEngine.NO_WATER, TerrainEngine.NO_WATER, pillarCore, pillarSalt));
    }
}
