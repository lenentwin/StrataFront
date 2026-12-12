package dev.stratafront.terrain;

import java.util.ArrayList;
import java.util.List;

import static dev.stratafront.terrain.TerrainNoise.*;
import static dev.stratafront.terrain.WorldOption.*;

/** Colossal mountain rift-caverns scaling proportionally with mountain height up to Y=1000+. */
final class MountainRiftFeature implements CaveFeature {
    private static final int CELL = 512;
    private static final double MAX_COARSE_RADIUS = 420.0;

    private final CaveContext ctx;
    final double scale;
    final double chance;
    final double portalScale;
    final int minY;
    final int maxY;

    MountainRiftFeature(CaveContext ctx, TerrainSettings world) {
        this.ctx = ctx;
        this.scale = clamp(world.option(MOUNTAIN_CAVE_SCALE), 0, 4);
        this.chance = clamp(world.option(MOUNTAIN_CAVE_CHANCE), 0, 1);
        this.minY = (int) Math.round(Math.min(world.option(MOUNTAIN_CAVE_MIN_Y), world.option(MOUNTAIN_CAVE_MAX_Y)));
        this.maxY = (int) Math.round(Math.max(world.option(MOUNTAIN_CAVE_MIN_Y), world.option(MOUNTAIN_CAVE_MAX_Y)));
        this.portalScale = clamp(world.option(MOUNTAIN_CAVE_PORTAL_SCALE), 0, 3);
    }

    boolean enabled() {
        return scale > 0.01 && chance > 0.001;
    }

    List<TectonicCaveGenerator.MountainRift> riftsIn(int minX, int minZ, int maxX, int maxZ) {
        if (!ctx.settings.enabled() || !enabled()) return List.of();
        int gx0 = Math.floorDiv(minX, CELL);
        int gx1 = Math.floorDiv(maxX - 1, CELL);
        int gz0 = Math.floorDiv(minZ, CELL);
        int gz1 = Math.floorDiv(maxZ - 1, CELL);
        List<TectonicCaveGenerator.MountainRift> list = List.of();
        for (int gz = gz0; gz <= gz1; gz++) {
            for (int gx = gx0; gx <= gx1; gx++) {
                var rift = riftForCell(gx, gz);
                if (rift == null) continue;
                if (rift.cx() >= minX && rift.cx() < maxX && rift.cz() >= minZ && rift.cz() < maxZ) {
                    if (list.isEmpty()) list = new ArrayList<>(2);
                    list.add(rift);
                }
            }
        }
        return list;
    }

    boolean nearRift(int x, int z) {
        if (!ctx.settings.enabled() || !enabled()) return false;
        int gx = Math.floorDiv(x, CELL);
        int gz = Math.floorDiv(z, CELL);
        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                var rift = riftForCell(gx + dx, gz + dz);
                if (rift == null) continue;
                double rx = x - rift.cx(), rz = z - rift.cz();
                double limit = rift.baseHalfLength() + 80;
                if (rx * rx + rz * rz <= limit * limit) return true;
            }
        }
        return false;
    }

    int baseFloor(TectonicCaveGenerator.MountainRift rift, double aboveSea, int effMin, int effMax, double cathedralH) {
        double naturalFloor = ctx.bounds.seaLevel() + 24 + rift.floorFrac() * aboveSea;
        double maxFloor = Math.max(effMin, effMax - Math.min(cathedralH * 0.45, 28));
        return (int) Math.round(clamp(naturalFloor, effMin, maxFloor));
    }

    private TectonicCaveGenerator.MountainRift riftForCell(int cxCell, int czCell) {
        long bits = hash(ctx.seed + 1511L, cxCell, czCell);
        if (unit(bits) >= chance) return null;
        double cx = (cxCell + 0.22 + 0.56 * unit(mix(bits + 1))) * CELL;
        double cz = (czCell + 0.22 + 0.56 * unit(mix(bits + 2))) * CELL;
        double baseHalfLength = 105 + 85 * unit(mix(bits + 3));
        double baseHalfWidth = 26 + 22 * unit(mix(bits + 4));
        double angle = unit(mix(bits + 5)) * Math.PI;
        double curve = signed(mix(bits + 6)) * (22 + 24 * unit(mix(bits + 7)));
        boolean hasPool = unit(mix(bits + 8)) < ctx.waterLakeChance;
        double floorFrac = 0.18 + 0.14 * unit(mix(bits + 11));
        return new TectonicCaveGenerator.MountainRift((int) Math.round(cx), (int) Math.round(cz),
            baseHalfLength, baseHalfWidth, angle, curve, hasPool, floorFrac, bits);
    }

    @Override
    public Object prepareChunk(int minX, int minZ, int maxX, int maxZ) {
        if (!enabled() || ctx.surfaceHeightSampler == null) return null;
        Prepared[] items = collect(minX, minZ, maxX, maxZ, ctx.bounds.seaLevel());
        return items == null ? EMPTY_SLICE : items;
    }

    @Override
    public void sample(List<TectonicCaveGenerator.Interval> output, int x, int z, double wx, double wz,
                       TerrainEngine.Column surface, int bottom, int ceiling, double dryScale,
                       double wallRough, Object prepared) {
        if (prepared == EMPTY_SLICE || !enabled()) return;
        int safeCover = Math.max(ctx.settings.cover(), 10 + (int) Math.round(surface.slope() * 14.0));
        int slopeCeiling = Math.min(ceiling, surface.height() - safeCover);
        int effMin = Math.max(bottom, minY);
        int effMax = Math.min(slopeCeiling, maxY);
        if (effMax - effMin < 8) return;

        Prepared[] rifts = prepared != null ? (Prepared[]) prepared : collect(x, z, x, z, surface.height());
        if (rifts == null) return;

        double wobble = 1.0 + 0.17 * wallRough;
        double invWobble2 = 1.0 / (wobble * wobble);
        for (Prepared r : rifts) {
            double ox = x - r.cx, oz = z - r.cz;
            if (ox * ox + oz * oz > r.boundSq) continue;
            double lx = ox * r.cos + oz * r.sin;
            double lz = -ox * r.sin + oz * r.cos;
            double along = clamp(lx / r.halfLen, -1, 1);
            lz -= r.curve * Math.sin(Math.PI * along);
            double r2 = ((lx * lx) / (r.halfLen * r.halfLen) + (lz * lz) / (r.halfW * r.halfW)) * invWobble2;
            if (r2 >= 1.0) continue;

            double arch = Math.pow(1.0 - r2, 0.86);
            double ledge = 3.2 * Math.sin(lx * 0.045) * r2;
            double floorY = r.baseFloor + (16 + 0.03 * r.anchorAboveSea) * r2 * r2 + ledge + 3.0 * wallRough;
            double roofY = r.baseFloor + r.cathedralH * arch + 5.2 * wallRough;
            int floor = Math.max(effMin, (int) Math.ceil(floorY));
            int roof = Math.min(effMax, (int) Math.floor(roofY));
            if (roof - floor < 5) continue;

            float pillarCore = 0f;
            int pillarSalt = 0;
            if (r2 < 0.68) {
                for (int p = -1; p <= 1; p += 2) {
                    double px = p * r.halfLen * 0.32;
                    double pz = p * r.halfW * 0.24;
                    double pRad = (4.2 + 3.4 * unit(mix(r.bits + 20 + p))) * r.sqrtM * (1 + 0.20 * wallRough);
                    double pdx = lx - px, pdz = lz - pz;
                    float candidate = TectonicCaveGenerator.pillarCore(pdx * pdx + pdz * pdz, pRad);
                    if (candidate > pillarCore) {
                        pillarCore = candidate;
                        pillarSalt = (int) (mix(r.bits + 61L + p) ^ (r.bits >>> 32));
                    }
                }
            }
            int waterLvl = TerrainEngine.NO_WATER;
            if (r.hasPool && pillarCore < 0.42f) {
                int candidatePool = (int) Math.floor(r.baseFloor + 5.0);
                if (candidatePool >= floor && candidatePool <= roof - 3) waterLvl = candidatePool;
            }
            output.add(new TectonicCaveGenerator.Interval(
                floor, roof, TectonicCaveGenerator.KIND_MOUNTAIN_RIFT, waterLvl, TerrainEngine.NO_WATER, pillarCore, pillarSalt));
        }
    }

    private Prepared[] collect(int minX, int minZ, int maxX, int maxZ, int fallbackHeight) {
        int sea = ctx.bounds.seaLevel();
        double minRelief = Math.min(75, Math.max(24, minY - sea));
        if (ctx.surfaceHeightSampler == null && fallbackHeight - sea < minRelief) return null;
        int effMin = Math.max(ctx.bounds.minY() + 8, minY);
        int gx0 = Math.floorDiv(minX - (int) MAX_COARSE_RADIUS, CELL);
        int gx1 = Math.floorDiv(maxX + (int) MAX_COARSE_RADIUS, CELL);
        int gz0 = Math.floorDiv(minZ - (int) MAX_COARSE_RADIUS, CELL);
        int gz1 = Math.floorDiv(maxZ + (int) MAX_COARSE_RADIUS, CELL);
        List<Prepared> list = null;
        double sqrtRel = Math.sqrt(ctx.reliefLink);
        double sqrtScale = Math.sqrt(scale);
        for (int gz = gz0; gz <= gz1; gz++) {
            for (int gx = gx0; gx <= gx1; gx++) {
                var rift = riftForCell(gx, gz);
                if (rift == null || !CaveContext.circleIntersectsBox(rift.cx(), rift.cz(), MAX_COARSE_RADIUS, minX, minZ, maxX, maxZ)) continue;
                int centerHeight = ctx.anchorSurfaceHeight(rift.cx(), rift.cz(), fallbackHeight);
                double anchorAboveSea = centerHeight - sea;
                if (anchorAboveSea < minRelief) continue;
                int anchorEffMax = Math.min(Math.min(ctx.bounds.maxY() - 2, centerHeight - ctx.settings.cover()), maxY);
                if (anchorEffMax - effMin < 8) continue;

                double mFactor = clamp((0.52 + anchorAboveSea / 720.0) * scale * sqrtRel, 0.35, 2.4);
                double halfLen = clamp(rift.baseHalfLength() * mFactor, 55, 235);
                double halfW = clamp(rift.baseHalfWidth() * mFactor, 14, 96);
                double curve = rift.curve() * Math.min(1.4, mFactor);
                double bound = halfLen + Math.abs(curve) + halfW + 18;
                if (!CaveContext.circleIntersectsBox(rift.cx(), rift.cz(), bound, minX, minZ, maxX, maxZ)) continue;

                double cathedralH = clamp((42 + 0.36 * anchorAboveSea) * sqrtScale, 36, 480);
                double floor = baseFloor(rift, anchorAboveSea, effMin, anchorEffMax, cathedralH);
                if (list == null) list = new ArrayList<>(2);
                list.add(new Prepared(rift.cx(), rift.cz(), halfLen, halfW, curve, bound * bound,
                    Math.cos(rift.angle()), Math.sin(rift.angle()), anchorAboveSea, cathedralH, floor,
                    Math.sqrt(mFactor), rift.hasPool(), rift.bits()));
            }
        }
        return list == null ? null : list.toArray(Prepared[]::new);
    }

    private record Prepared(int cx, int cz, double halfLen, double halfW, double curve, double boundSq,
                            double cos, double sin, double anchorAboveSea, double cathedralH, double baseFloor,
                            double sqrtM, boolean hasPool, long bits) {}
}
