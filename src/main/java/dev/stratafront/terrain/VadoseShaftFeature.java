package dev.stratafront.terrain;

import java.util.ArrayList;
import java.util.List;

import static dev.stratafront.terrain.TerrainNoise.*;
import static dev.stratafront.terrain.WorldOption.*;

/** Vertical vadose shafts linking cave tiers. */
final class VadoseShaftFeature implements CaveFeature {
    private static final int CELL = 128;
    private static final int MAX_RADIUS = 44;

    private final CaveContext ctx;
    private final double scale;
    private final double chance;
    private final int minY;
    private final int maxY;

    VadoseShaftFeature(CaveContext ctx, TerrainSettings world) {
        this.ctx = ctx;
        this.scale = clamp(world.option(VADOSE_SHAFT_SCALE), 0, 4);
        this.chance = clamp(world.option(VADOSE_SHAFT_CHANCE), 0, 1);
        this.minY = (int) Math.round(Math.min(world.option(VADOSE_SHAFT_MIN_Y), world.option(VADOSE_SHAFT_MAX_Y)));
        this.maxY = (int) Math.round(Math.max(world.option(VADOSE_SHAFT_MIN_Y), world.option(VADOSE_SHAFT_MAX_Y)));
    }

    boolean enabled() {
        return scale > 0.01 && chance > 0.001;
    }

    @Override
    public Object prepareChunk(int minX, int minZ, int maxX, int maxZ) {
        if (!enabled()) return EMPTY_SLICE;
        Prepared[] items = collect(minX, minZ, maxX, maxZ);
        return items == null ? EMPTY_SLICE : items;
    }

    @Override
    public void sample(List<TectonicCaveGenerator.Interval> output, int x, int z, double wx, double wz,
                       TerrainEngine.Column surface, int bottom, int ceiling, double dryScale,
                       double wallRough, Object prepared) {
        if (prepared == EMPTY_SLICE || !enabled()) return;
        int effMin = Math.max(bottom, minY);
        int effMax = Math.min(ceiling, maxY);
        if (effMax - effMin < 8) return;

        Prepared[] shafts = prepared != null ? (Prepared[]) prepared : collect(x, z, x, z);
        if (shafts == null) return;

        double sea = ctx.bounds.seaLevel();
        for (Prepared s : shafts) {
            double radius = s.baseRadius * (1 + 0.24 * wallRough);
            double ox = x - s.sx, oz = z - s.sz;
            double distSq = ox * ox + oz * oz;
            if (distSq >= radius * radius) continue;

            double edge = Math.sqrt(Math.max(0, 1.0 - distSq / (radius * radius)));
            double strata = 0.10 * surface.strataOffset();
            double topY, botY;
            if (s.link == 0 && effMax > sea + 75) {
                topY = Math.min(effMax, sea + 165 + strata);
                botY = Math.max(effMin, sea - 32 + strata);
            } else if (s.link <= 2) {
                topY = Math.min(effMax, sea + 28 + strata);
                botY = Math.max(effMin, sea - 96 + strata);
            } else {
                topY = Math.min(effMax, sea - 38 + strata);
                botY = Math.max(effMin + 12, ctx.deep ? effMin + 32 : ctx.bounds.minY() + 28);
            }
            if (topY < effMin + 6 || botY > effMax - 6) {
                topY = effMax;
                botY = effMin;
            }
            double span = Math.max(8, topY - botY);
            double cap = Math.min(7, span * 0.18) * (1.0 - edge);
            int floor = Math.max(effMin, (int) Math.ceil(botY + cap + wallRough));
            int roof = Math.min(effMax, (int) Math.floor(topY - cap + wallRough));
            if (roof - floor >= 3) output.add(new TectonicCaveGenerator.Interval(floor, roof));
        }
    }

    private Prepared[] collect(int minX, int minZ, int maxX, int maxZ) {
        int gx0 = Math.floorDiv(minX - MAX_RADIUS, CELL);
        int gx1 = Math.floorDiv(maxX + MAX_RADIUS, CELL);
        int gz0 = Math.floorDiv(minZ - MAX_RADIUS, CELL);
        int gz1 = Math.floorDiv(maxZ + MAX_RADIUS, CELL);
        List<Prepared> list = null;
        for (int gz = gz0; gz <= gz1; gz++) {
            for (int gx = gx0; gx <= gx1; gx++) {
                long bits = hash(ctx.seed + 911L, gx, gz);
                if (unit(bits) >= chance) continue;
                double sx = (gx + 0.18 + 0.64 * unit(mix(bits + 1))) * CELL;
                double sz = (gz + 0.18 + 0.64 * unit(mix(bits + 2))) * CELL;
                double baseRadius = clamp((4.2 + 4.2 * unit(mix(bits + 3))) * scale, 2.0, 32.0);
                if (!CaveContext.circleIntersectsBox(sx, sz, baseRadius * 1.25, minX, minZ, maxX, maxZ)) continue;
                int link = (int) (mix(bits + 4) & 3);
                if (list == null) list = new ArrayList<>(2);
                list.add(new Prepared(sx, sz, baseRadius, link));
            }
        }
        return list == null ? null : list.toArray(Prepared[]::new);
    }

    private record Prepared(double sx, double sz, double baseRadius, int link) {}
}
