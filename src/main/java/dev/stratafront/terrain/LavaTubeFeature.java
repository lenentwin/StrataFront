package dev.stratafront.terrain;

import java.util.List;

import static dev.stratafront.terrain.TerrainNoise.*;
import static dev.stratafront.terrain.WorldOption.*;

/** Volcanic lava tubes carved through geothermal/mineral provinces. */
final class LavaTubeFeature implements CaveFeature {
    private final CaveContext ctx;
    private final double scale;
    private final double chance;
    private final int minY;
    private final int maxY;

    LavaTubeFeature(CaveContext ctx, TerrainSettings world) {
        this.ctx = ctx;
        this.scale = clamp(world.option(LAVA_TUBE_SCALE), 0, 4);
        this.chance = clamp(world.option(LAVA_TUBE_CHANCE), 0, 3);
        this.minY = (int) Math.round(Math.min(world.option(LAVA_TUBE_MIN_Y), world.option(LAVA_TUBE_MAX_Y)));
        this.maxY = (int) Math.round(Math.max(world.option(LAVA_TUBE_MIN_Y), world.option(LAVA_TUBE_MAX_Y)));
    }

    boolean enabled() {
        return scale > 0.01 && chance > 0.01;
    }

    @Override
    public void sample(List<TectonicCaveGenerator.Interval> output, int x, int z, double wx, double wz,
                       TerrainEngine.Column surface, int bottom, int ceiling, double dryScale,
                       double wallRough, Object prepared) {
        int effMin = Math.max(bottom, minY);
        int effMax = Math.min(ceiling, maxY);
        if (effMax - effMin < 5) return;

        double volcanic = 0.68 * noise(ctx.seed + 5011, x, z, 310) + 0.32 * surface.mineral();
        double shift = clamp((1.0 - chance) * 0.30, -0.45, 0.35);
        double province = smoother(0.18 + shift, 0.48 + shift, volcanic);
        if (province <= 0.02) return;

        double spacing = clamp(240.0 / Math.sqrt(clamp(chance, 0.3, 3.0)), 120, 380);
        double tubeField = simplex(ctx.seed + 1101L, wx * 0.92, wz * 0.92, spacing);
        double radius = clamp((4.6 + 2.8 * province) * scale, 2.2, 22.0)
            * (0.85 + 0.25 * (0.5 + 0.5 * simplex(ctx.seed + 1102L, x, z, 110)));
        double threshold = radius * 2.55 / spacing;
        double d = Math.abs(tubeField) / threshold;
        if (d >= 1.0) return;

        double sea = ctx.bounds.seaLevel();
        double slopeY = 16 * simplex(ctx.seed + 1103L, x, z, 460) + 0.06 * surface.strataOffset();
        double naturalY = sea - 36 + slopeY;
        double centerY = clamp(naturalY, effMin + 4, effMax - 4);
        if (centerY - 10 > effMax || centerY + 12 < effMin) return;

        double arch = Math.sqrt(Math.max(0, 1.0 - d * d));
        double halfH = radius * 0.90;
        double floorY = centerY - halfH * (0.52 + 0.18 * arch) + 0.35 * wallRough;
        double roofY = centerY + halfH * arch + 0.45 * wallRough;
        int floor = Math.max(effMin, (int) Math.ceil(floorY));
        int roof = Math.min(effMax, (int) Math.floor(roofY));
        if (roof - floor < 3) return;
        int lavaStream = ctx.lavaLakeChance > 0.01 && centerY >= ctx.lavaLakeMinY
            && centerY <= Math.max(ctx.lavaLakeMaxY, 16) && d < 0.42
            ? floor : TerrainEngine.NO_WATER;
        output.add(new TectonicCaveGenerator.Interval(
            floor, roof, TectonicCaveGenerator.KIND_LAVA_TUBE, TerrainEngine.NO_WATER, lavaStream, false));
    }
}
