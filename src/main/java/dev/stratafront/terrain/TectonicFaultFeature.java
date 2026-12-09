package dev.stratafront.terrain;

import java.util.List;

import static dev.stratafront.terrain.TerrainNoise.*;
import static dev.stratafront.terrain.WorldOption.*;

/** Finite en-echelon tectonic faults clustered in folded stress zones. */
final class TectonicFaultFeature implements CaveFeature {
    private final CaveContext ctx;
    private final double chance;
    private final int minY;
    private final int maxY;
    private final double rotationX;
    private final double rotationZ;

    TectonicFaultFeature(CaveContext ctx, TerrainSettings world) {
        this.ctx = ctx;
        this.chance = clamp(world.option(FAULT_CHANCE), 0, 3);
        this.minY = (int) Math.round(Math.min(world.option(FAULT_MIN_Y), world.option(FAULT_MAX_Y)));
        this.maxY = (int) Math.round(Math.max(world.option(FAULT_MIN_Y), world.option(FAULT_MAX_Y)));
        double angle = unit(mix(ctx.seed ^ 0x92be)) * Math.PI * 2;
        this.rotationX = Math.cos(angle);
        this.rotationZ = Math.sin(angle);
    }

    boolean enabled() {
        return chance > 0.01;
    }

    TectonicCaveGenerator.Field field(double x, double z) {
        double spacing = ctx.settings.faultSpacing();
        var waves = ctx.settings.waves();
        double wavelength = spacing / waves.frequency();
        double amplitude = spacing * waves.amplitude();
        double a = x * rotationX + z * rotationZ + amplitude * 0.37 * simplex(ctx.seed + 1, x, z, wavelength * 2.8);
        double b = z * rotationX - x * rotationZ + a * 0.29 + amplitude * 0.32 * simplex(ctx.seed + 2, x, z, wavelength * 2.4);
        double dip = ctx.settings.dip();
        double variation = waves.dipVariation();
        return new TectonicCaveGenerator.Field(a, b,
            dip * (0.90 + variation * 0.18 * noise(ctx.seed + 3, x, z, wavelength * 2)),
            -dip * (0.74 + variation * 0.14 * noise(ctx.seed + 4, x, z, wavelength * 2.3)));
    }

    @Override
    public void sample(List<TectonicCaveGenerator.Interval> output, int x, int z, double wx, double wz,
                       TerrainEngine.Column surface, int bottom, int ceiling, double dryScale,
                       double wallRough, Object prepared) {
        int fBottom = Math.max(bottom, minY);
        int fCeiling = Math.min(ceiling, maxY);
        if (fCeiling - fBottom < 4) return;

        var waves = ctx.settings.waves();
        double foldStress = 0.65 + 0.55 * smoother(0.05, 0.72, Math.abs(surface.fold()));
        TectonicCaveGenerator.Field field = field(x, z);
        double faultWidth = ctx.settings.faultWidth() * dryScale * foldStress;
        double stratum = ctx.bounds.seaLevel() - ctx.settings.faultSpacing() * 0.23 + surface.strataOffset() * 0.16;
        double spacing = ctx.settings.faultSpacing() * 1.15;
        double crossSpacing = spacing * waves.crossSpacing();
        double weathering = noise(ctx.seed + 13, x, z, 46);
        double tip = fBottom + 12 + 5 * weathering + 4 * simplex(ctx.seed + 14, x, z, 105);
        projectFiniteFaults(output, field.a(), field.dipA(), spacing, field.b(), field.dipB(), crossSpacing,
            stratum, faultWidth, tip, weathering, wallRough, fCeiling, 17);
        projectFiniteFaults(output, field.b(), field.dipB(), crossSpacing, field.a(), field.dipA(), spacing,
            stratum, faultWidth * 0.85, tip, -weathering, wallRough, fCeiling, 29);
    }

    private void projectFiniteFaults(List<TectonicCaveGenerator.Interval> output, double phase, double dip,
                                     double spacing, double otherPhase, double otherDip, double otherSpacing,
                                     double stratum, double faultWidth, double tip, double weathering,
                                     double wallRough, int max, int salt) {
        double y0 = ctx.bounds.seaLevel();
        double lower = phase + dip * (tip - y0);
        double upper = phase + dip * (max - y0);
        double reach = faultWidth * 1.25 + ctx.settings.hallSize();
        int start = (int) Math.ceil((Math.min(lower, upper) - reach) / spacing);
        int end = (int) Math.floor((Math.max(lower, upper) + reach) / spacing);
        double strikeShift = clamp((1.0 - chance) * 0.36, -0.45, 0.45);
        for (int ridge = start; ridge <= end; ridge++) {
            double strike = simplex(ctx.seed + salt, otherPhase, ridge * 137.0, spacing * 0.82);
            double strikeMask = smoother(0.32 + strikeShift, 0.68 + strikeShift, strike);
            if (strikeMask <= 0.02) continue;

            double center = y0 + (ridge * spacing - phase) / dip + 2.8 * wallRough;
            double bandCenter = y0 - 15 + 120 * simplex(ctx.seed + salt + 5, otherPhase * 0.6, ridge * 89.0, spacing * 1.4);
            double bandHalf = 45 + 34 * (0.5 + 0.5 * strike);
            double verticalEnv = 1 - smoother(bandHalf * 0.65, bandHalf, Math.abs(center - bandCenter));
            double envelope = strikeMask * verticalEnv;
            if (envelope <= 0.03) continue;

            double other = otherPhase + otherDip * (center - y0);
            double intersection = 1 - smoother(9, otherSpacing * 0.21, Math.abs(Math.IEEEremainder(other, otherSpacing)));
            double seam = 1 - smoother(2, 19, Math.abs(Math.IEEEremainder(center - stratum, 38)));
            double half = envelope * (faultWidth * (0.95 + 0.25 * weathering + 0.18 * wallRough)
                + ctx.settings.hallSize() * 0.85 * intersection * (0.45 + 0.55 * seam))
                / Math.abs(dip);
            if (half < 1.5) continue;

            double low = center - half;
            double high = center + half;
            double taper = ctx.settings.faultEndTaper() * (0.85 + 0.2 * weathering);
            double shoulder = tip + taper;
            if (low < shoulder) {
                double taperSquared = taper * taper;
                double halfSquared = half * half;
                double delta = center - shoulder;
                double denominator = taperSquared + halfSquared;
                double discriminant = denominator - delta * delta;
                if (discriminant <= 0) continue;
                double radius = half * taper * Math.sqrt(discriminant);
                double middle = delta * taperSquared;
                low = shoulder + (middle - radius) / denominator;
                if (high < shoulder) high = shoulder + (middle + radius) / denominator;
            }
            int floor = Math.max((int) Math.ceil(tip), (int) Math.ceil(low));
            int roof = Math.min(max, (int) Math.floor(high));
            if (roof - floor >= 2) output.add(new TectonicCaveGenerator.Interval(floor, roof));
        }
    }
}
