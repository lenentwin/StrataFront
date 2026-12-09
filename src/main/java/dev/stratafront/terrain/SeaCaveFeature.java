package dev.stratafront.terrain;

import java.util.ArrayList;
import java.util.List;

import static dev.stratafront.terrain.TerrainNoise.*;
import static dev.stratafront.terrain.WorldOption.*;

/** Coastal sea-level littoral grottos eroded into seaside cliffs. */
final class SeaCaveFeature implements CaveFeature {
    private static final int CELL = 160;
    private static final int MAX_RADIUS = 72;

    private final CaveContext ctx;
    private final double scale;
    private final double chance;
    private final int minY;
    private final int maxY;

    SeaCaveFeature(CaveContext ctx, TerrainSettings world) {
        this.ctx = ctx;
        this.scale = clamp(world.option(SEA_CAVE_SCALE), 0, 4);
        this.chance = clamp(world.option(SEA_CAVE_CHANCE), 0, 1);
        this.minY = (int) Math.round(Math.min(world.option(SEA_CAVE_MIN_Y), world.option(SEA_CAVE_MAX_Y)));
        this.maxY = (int) Math.round(Math.max(world.option(SEA_CAVE_MIN_Y), world.option(SEA_CAVE_MAX_Y)));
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
        int sea = ctx.bounds.seaLevel();
        int effMin = Math.max(bottom, minY);
        int effMax = Math.min(ceiling, maxY);
        if (effMax - effMin < 4) return;
        if (surface.height() < sea + 12 || surface.height() > sea + 90) return;
        if (surface.waterLevel() > surface.height()) return;

        Prepared[] seaCaves = prepared != null ? (Prepared[]) prepared : collect(x, z, x, z);
        if (seaCaves == null) return;

        double wobble = 1.0 + 0.18 * wallRough;
        double invWobble2 = 1.0 / (wobble * wobble);
        double waterAnchor = clamp(sea, effMin + 2, effMax - 2);
        for (Prepared s : seaCaves) {
            double ox = x - s.cx, oz = z - s.cz;
            if (ox * ox + oz * oz > s.maxRSq) continue;
            double lx = ox * s.cos + oz * s.sin;
            double lz = -ox * s.sin + oz * s.cos;
            double r2 = ((lx * lx) / (s.rx * s.rx) + (lz * lz) / (s.rz * s.rz)) * invWobble2;
            if (r2 >= 1.0) continue;
            double arch = Math.sqrt(Math.max(0, 1.0 - r2));
            int floor = Math.max(effMin, (int) Math.ceil(waterAnchor - 3.5 * scale * arch + 0.6 * wallRough));
            int roof = Math.min(effMax, (int) Math.floor(waterAnchor + s.roofAmp * arch + 1.2 * wallRough));
            if (roof - floor >= 3 && roof > waterAnchor + 1) {
                int water = ctx.waterLakeChance > 0.001 && sea >= floor && sea <= roof - 2 ? sea : TerrainEngine.NO_WATER;
                output.add(new TectonicCaveGenerator.Interval(
                    floor, roof, TectonicCaveGenerator.KIND_CHAMBER, water, TerrainEngine.NO_WATER, false));
            }
        }
    }

    private Prepared[] collect(int minX, int minZ, int maxX, int maxZ) {
        int gx0 = Math.floorDiv(minX - MAX_RADIUS, CELL);
        int gx1 = Math.floorDiv(maxX + MAX_RADIUS, CELL);
        int gz0 = Math.floorDiv(minZ - MAX_RADIUS, CELL);
        int gz1 = Math.floorDiv(maxZ + MAX_RADIUS, CELL);
        double sqrtScale = Math.sqrt(scale);
        List<Prepared> list = null;
        for (int gz = gz0; gz <= gz1; gz++) {
            for (int gx = gx0; gx <= gx1; gx++) {
                long bits = hash(ctx.seed + 1307L, gx, gz);
                if (unit(bits) >= chance) continue;
                double cx = (gx + 0.25 + 0.50 * unit(mix(bits + 1))) * CELL;
                double cz = (gz + 0.25 + 0.50 * unit(mix(bits + 2))) * CELL;
                double rx = clamp((14 + 12 * unit(mix(bits + 3))) * scale, 6, 56);
                double rz = clamp((8 + 8 * unit(mix(bits + 4))) * scale, 4, 40);
                double maxR = Math.max(rx, rz) * 1.25;
                if (!CaveContext.circleIntersectsBox(cx, cz, maxR, minX, minZ, maxX, maxZ)) continue;
                double angle = unit(mix(bits + 5)) * Math.PI;
                double roofAmp = (7.5 + 4.5 * unit(mix(bits + 6))) * sqrtScale;
                if (list == null) list = new ArrayList<>(2);
                list.add(new Prepared(cx, cz, rx, rz, maxR * maxR, Math.cos(angle), Math.sin(angle), roofAmp));
            }
        }
        return list == null ? null : list.toArray(Prepared[]::new);
    }

    private record Prepared(double cx, double cz, double rx, double rz, double maxRSq,
                            double cos, double sin, double roofAmp) {}
}
