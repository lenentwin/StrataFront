package dev.stratafront.terrain;

import java.util.ArrayList;
import java.util.List;

import static dev.stratafront.terrain.TerrainNoise.*;
import static dev.stratafront.terrain.WorldOption.*;

/** Scorching sealed mantle magma vaults right above bedrock — must be mined into through solid rock. */
final class MantleCavernFeature implements CaveFeature {
    private static final int CELL = 288;
    private static final int MAX_RADIUS = 168;
    static final int VAULT_SHELL = 10;

    private final CaveContext ctx;
    private final double scale;
    private final double chance;
    private final int minY;
    private final int maxY;
    private final boolean customMaxY;
    private final int lavaDepth;

    MantleCavernFeature(CaveContext ctx, TerrainSettings world) {
        this.ctx = ctx;
        this.scale = clamp(world.option(MANTLE_CAVERN_SCALE), 0, 4);
        this.chance = clamp(world.option(MANTLE_CAVERN_CHANCE), 0, 1);
        this.minY = (int) Math.round(Math.min(world.option(MANTLE_MIN_Y), world.option(MANTLE_MAX_Y)));
        this.maxY = (int) Math.round(Math.max(world.option(MANTLE_MIN_Y), world.option(MANTLE_MAX_Y)));
        this.customMaxY = world.option(MANTLE_MAX_Y) != MANTLE_MAX_Y.defaultValue();
        this.lavaDepth = (int) Math.round(clamp(world.option(MANTLE_LAVA_DEPTH), 0, 64));
    }

    boolean enabled() {
        return scale > 0.01 && chance > 0.001;
    }

    int topY() {
        if (!enabled()) return ctx.bounds.minY();
        int mantleSpan = (int) Math.round(48 * clamp(Math.sqrt(scale), 0.6, 1.8));
        if (ctx.deep && !customMaxY) {
            return ctx.bounds.minY() + mantleSpan;
        }
        return customMaxY ? maxY : Math.max(maxY, ctx.bounds.minY() + mantleSpan);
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
        int effMax = Math.min(ceiling, topY());
        if (effMax < effMin + 8) return;

        Prepared[] mantles = prepared != null ? (Prepared[]) prepared : collect(x, z, x, z);
        if (mantles == null) return;

        double wobble = 1.0 + 0.20 * wallRough;
        double invWobble2 = 1.0 / (wobble * wobble);
        for (Prepared m : mantles) {
            double ox = x - m.cx, oz = z - m.cz;
            if (ox * ox + oz * oz > m.maxRSq) continue;
            double lx = ox * m.cos + oz * m.sin;
            double lz = -ox * m.sin + oz * m.cos;
            double r2 = ((lx * lx) / (m.rx * m.rx) + (lz * lz) / (m.rz * m.rz)) * invWobble2;
            if (r2 >= 1.0) continue;

            double dome = Math.pow(1.0 - r2, 0.62);
            double islandNoise = simplex(ctx.seed + 1789L, x, z, 28) * 0.70 + simplex(ctx.seed + 1791L, x, z, 11) * 0.30;
            double rimLift = 7.5 * r2 * r2;
            double islandLift = smoother(0.08, 0.58, islandNoise) * (6.5 + 3.5 * (1 - r2));
            double floorY = effMin + rimLift + islandLift + 1.2 * wallRough;
            double roofY = effMin + 6 + m.domeHeight * dome + 2.8 * wallRough;
            int floor = Math.max(effMin, (int) Math.ceil(floorY));
            int roof = Math.min(effMax, (int) Math.floor(roofY));
            if (roof - floor < 4) continue;

            float pillarCore = 0f;
            int pillarSalt = 0;
            if (r2 < 0.72) {
                int count = 2 + (int) (mix(m.bits + 8) & 1);
                double minR = Math.min(m.rx, m.rz);
                for (int p = 0; p < count; p++) {
                    double pa = m.angle + p * (2 * Math.PI / count) + 0.5;
                    double pr = (0.30 + 0.16 * unit(mix(m.bits + 12 + p))) * minR;
                    double px = m.cx + Math.cos(pa) * pr;
                    double pz = m.cz + Math.sin(pa) * pr;
                    double pRad = (2.6 + 2.0 * unit(mix(m.bits + 16 + p))) * (1 + 0.22 * wallRough);
                    double pdx = x - px, pdz = z - pz;
                    float candidate = TectonicCaveGenerator.pillarCore(pdx * pdx + pdz * pdz, pRad);
                    if (candidate > pillarCore) {
                        pillarCore = candidate;
                        pillarSalt = (int) (mix(m.bits + 41L + p) ^ (m.bits >>> 32));
                    }
                }
            }
            int localLava = m.lavaLevel != TerrainEngine.NO_WATER && m.lavaLevel <= roof - 3 ? m.lavaLevel : TerrainEngine.NO_WATER;
            output.add(new TectonicCaveGenerator.Interval(
                floor, roof, TectonicCaveGenerator.KIND_MANTLE, TerrainEngine.NO_WATER, localLava, pillarCore, pillarSalt));
        }
    }

    boolean inVaultHalo(int x, int z, double wallRough, Object prepared) {
        if (prepared == EMPTY_SLICE || !enabled()) return false;
        Prepared[] mantles = prepared != null ? (Prepared[]) prepared : collect(x, z, x, z);
        if (mantles == null) return false;
        double wobble = 1.0 + 0.20 * wallRough;
        for (Prepared m : mantles) {
            double ox = x - m.cx, oz = z - m.cz;
            if (ox * ox + oz * oz > m.haloRSq) continue;
            double lx = ox * m.cos + oz * m.sin;
            double lz = -ox * m.sin + oz * m.cos;
            double hrx = m.rx * wobble + VAULT_SHELL;
            double hrz = m.rz * wobble + VAULT_SHELL;
            if ((lx * lx) / (hrx * hrx) + (lz * lz) / (hrz * hrz) < 1.0) {
                return true;
            }
        }
        return false;
    }

    private Prepared[] collect(int minX, int minZ, int maxX, int maxZ) {
        int effMin = Math.max(ctx.bounds.minY() + 8, minY);
        if (topY() < effMin + 8) return null;
        double mScale = clamp(scale, 0.35, 3.6);
        double sqrtScale = Math.sqrt(mScale);
        int gx0 = Math.floorDiv(minX - MAX_RADIUS, CELL);
        int gx1 = Math.floorDiv(maxX + MAX_RADIUS, CELL);
        int gz0 = Math.floorDiv(minZ - MAX_RADIUS, CELL);
        int gz1 = Math.floorDiv(maxZ + MAX_RADIUS, CELL);
        List<Prepared> list = null;
        for (int gz = gz0; gz <= gz1; gz++) {
            for (int gx = gx0; gx <= gx1; gx++) {
                long bits = hash(ctx.seed + 1777L, gx, gz);
                if (unit(bits) >= chance) continue;
                double cx = (gx + 0.20 + 0.60 * unit(mix(bits + 1))) * CELL;
                double cz = (gz + 0.20 + 0.60 * unit(mix(bits + 2))) * CELL;
                double rx = clamp((30 + 28 * unit(mix(bits + 3))) * sqrtScale, 16, 122);
                double rz = clamp((24 + 22 * unit(mix(bits + 4))) * sqrtScale, 12, 108);
                double maxR = Math.max(rx, rz) * 1.25;
                double haloR = maxR + VAULT_SHELL + 2.0;
                if (!CaveContext.circleIntersectsBox(cx, cz, haloR, minX, minZ, maxX, maxZ)) continue;
                double angle = unit(mix(bits + 5)) * Math.PI;
                int lavaLevel = lavaDepth <= 0 ? TerrainEngine.NO_WATER
                    : effMin + Math.max(1, lavaDepth - 2) + (int) (mix(bits + 6) & 3);
                double domeHeight = (20 + 18 * unit(mix(bits + 7))) * sqrtScale;
                if (list == null) list = new ArrayList<>(2);
                list.add(new Prepared(cx, cz, rx, rz, maxR * maxR, haloR * haloR, angle, Math.cos(angle), Math.sin(angle),
                    lavaLevel, domeHeight, bits));
            }
        }
        return list == null ? null : list.toArray(Prepared[]::new);
    }

    private record Prepared(double cx, double cz, double rx, double rz, double maxRSq, double haloRSq, double angle,
                            double cos, double sin, int lavaLevel, double domeHeight, long bits) {}
}
