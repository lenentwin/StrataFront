package dev.stratafront.terrain;

import java.util.ArrayList;
import java.util.List;

import static dev.stratafront.terrain.TerrainNoise.*;
import static dev.stratafront.terrain.WorldOption.*;

/** Cellular breakdown domes with central talus mounds, flat water or lava lakes, and speleothem columns. */
final class BreakdownChamberFeature implements CaveFeature {
    private static final int CELL = 304;
    private static final int MAX_RADIUS = 180;

    private final CaveContext ctx;
    private final double scale;
    private final double chance;
    private final int minY;
    private final int maxY;
    private final boolean customRange;

    BreakdownChamberFeature(CaveContext ctx, TerrainSettings world) {
        this.ctx = ctx;
        this.scale = clamp(world.option(CHAMBER_SCALE), 0, 4);
        this.chance = clamp(world.option(CHAMBER_CHANCE), 0, 1);
        this.minY = (int) Math.round(Math.min(world.option(CHAMBER_MIN_Y), world.option(CHAMBER_MAX_Y)));
        this.maxY = (int) Math.round(Math.max(world.option(CHAMBER_MIN_Y), world.option(CHAMBER_MAX_Y)));
        this.customRange = world.option(CHAMBER_MIN_Y) != CHAMBER_MIN_Y.defaultValue()
            || world.option(CHAMBER_MAX_Y) != CHAMBER_MAX_Y.defaultValue();
    }

    boolean enabled() {
        return scale > 0.01 && chance > 0.001;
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
        int effMin = Math.max(bottom, minY);
        int effMax = Math.min(ceiling, maxY);
        if (effMax - effMin < 6) return;

        Prepared[] chambers = prepared != null ? (Prepared[]) prepared : collect(x, z, x, z, surface.height());
        if (chambers == null) return;

        double wobble = 1.0 + 0.17 * wallRough;
        double invWobble2 = 1.0 / (wobble * wobble);
        for (Prepared c : chambers) {
            if (c.baseY - 12 > effMax || c.baseY + c.domeHeight + 4.0 < effMin) continue;
            double ox = x - c.cx, oz = z - c.cz;
            if (ox * ox + oz * oz > c.maxRSq) continue;
            double lx = ox * c.cos + oz * c.sin;
            double lz = -ox * c.sin + oz * c.cos;
            double r2 = ((lx * lx) / (c.rx * c.rx) + (lz * lz) / (c.rz * c.rz)) * invWobble2;
            if (r2 >= 1.0) continue;

            double dome = Math.pow(1.0 - r2, 0.72);
            double roofY = c.baseY + c.domeHeight * dome + 2.6 * wallRough;
            double rimFloor = c.baseY - (4.0 + 3.4 * (1.0 - r2));
            double talus = Math.pow(Math.max(0, 1.0 - r2 * 1.45), 1.65) * c.talusAmp;
            double floorY = rimFloor + talus + 1.05 * wallRough;
            int floor = Math.max(effMin, (int) Math.ceil(floorY));
            int roof = Math.min(effMax, (int) Math.floor(roofY));
            if (roof - floor < 3) continue;

            float pillarCore = 0f;
            int pillarSalt = 0;
            if (c.rx > 20 && r2 < 0.68) {
                int pillarCount = 1 + (int) (mix(c.bits + 10) & 1);
                double pr = 0.36 * Math.min(c.rx, c.rz);
                for (int p = 0; p < pillarCount; p++) {
                    double pa = c.angle + p * Math.PI + 0.8;
                    double px = c.cx + Math.cos(pa) * pr;
                    double pz = c.cz + Math.sin(pa) * pr;
                    double pRadius = (2.2 + 1.5 * unit(mix(c.bits + 11 + p))) * (1 + 0.22 * wallRough);
                    double pdx = x - px, pdz = z - pz;
                    float candidate = TectonicCaveGenerator.pillarCore(pdx * pdx + pdz * pdz, pRadius);
                    if (candidate > pillarCore) {
                        pillarCore = candidate;
                        pillarSalt = (int) (mix(c.bits + 31L + p) ^ (c.bits >>> 32));
                    }
                }
            }
            int lavaLvl = (c.candidateLava != TerrainEngine.NO_WATER && c.candidateLava >= floor && c.candidateLava <= roof - 3)
                ? c.candidateLava : TerrainEngine.NO_WATER;
            int waterLvl = (c.candidatePool != TerrainEngine.NO_WATER && c.candidatePool >= floor && c.candidatePool <= roof - 3)
                ? c.candidatePool : TerrainEngine.NO_WATER;
            output.add(new TectonicCaveGenerator.Interval(
                floor, roof, TectonicCaveGenerator.KIND_CHAMBER, waterLvl, lavaLvl, pillarCore, pillarSalt));
        }
    }

    /**
     * Trims all non-lava cave intervals inside the 3D solid-rock halo ({@link MantleCavernFeature#VAULT_SHELL})
     * around any lava-bearing breakdown chamber so tunnels cannot breach a lava vault laterally either.
     */
    List<TectonicCaveGenerator.Interval> sealLavaHalos(List<TectonicCaveGenerator.Interval> voids, int x, int z,
                                                       int fallbackHeight, int bottom, double wallRough, Object prepared) {
        if (voids.isEmpty() || prepared == EMPTY_SLICE || !enabled() || ctx.lavaLakeChance <= 0.001) return voids;
        Prepared[] chambers = prepared != null ? (Prepared[]) prepared : collect(x, z, x, z, fallbackHeight);
        if (chambers == null) return voids;
        int shell = MantleCavernFeature.VAULT_SHELL;
        double wobble = 1.0 + 0.17 * wallRough;
        List<TectonicCaveGenerator.Interval> current = voids;
        for (Prepared c : chambers) {
            if (c.candidateLava == TerrainEngine.NO_WATER) continue;
            double ox = x - c.cx, oz = z - c.cz;
            if (ox * ox + oz * oz > c.haloRSq) continue;
            double lx = ox * c.cos + oz * c.sin;
            double lz = -ox * c.sin + oz * c.cos;
            double rxW = c.rx * wobble;
            double rzW = c.rz * wobble;
            double hrx = rxW + shell;
            double hrz = rzW + shell;
            if ((lx * lx) / (hrx * hrx) + (lz * lz) / (hrz * hrz) >= 1.0) continue;
            double minAxis = Math.max(1.0, Math.min(rxW, rzW));
            double rNear = Math.max(0.0, Math.hypot(lx / rxW, lz / rzW) - (shell + 1.0) / minAxis);
            double domeNear = Math.pow(Math.max(0.0, 1.0 - rNear * rNear), 0.72);
            int vMin = Math.max(bottom, (int) Math.floor(c.baseY - 9.0 - shell));
            int vMax = (int) Math.ceil(c.baseY + c.domeHeight * domeNear + 3.5 + shell);
            current = TectonicCaveGenerator.excludeNonLavaBand(current, vMin, vMax);
            if (current.isEmpty()) break;
        }
        return current;
    }

    TectonicCaveGenerator.Interval trimMegacavern(TectonicCaveGenerator.Interval mega, int x, int z,
                                                  int fallbackHeight, int bottom, double wallRough, Object prepared) {
        if (mega == null || prepared == EMPTY_SLICE || !enabled() || ctx.lavaLakeChance <= 0.001) return mega;
        Prepared[] chambers = prepared != null ? (Prepared[]) prepared : collect(x, z, x, z, fallbackHeight);
        if (chambers == null) return mega;
        int shell = MantleCavernFeature.VAULT_SHELL;
        double wobble = 1.0 + 0.17 * wallRough;
        for (Prepared c : chambers) {
            if (c.candidateLava == TerrainEngine.NO_WATER) continue;
            double ox = x - c.cx, oz = z - c.cz;
            if (ox * ox + oz * oz > c.haloRSq) continue;
            double lx = ox * c.cos + oz * c.sin;
            double lz = -ox * c.sin + oz * c.cos;
            double rxW = c.rx * wobble;
            double rzW = c.rz * wobble;
            double hrx = rxW + shell;
            double hrz = rzW + shell;
            if ((lx * lx) / (hrx * hrx) + (lz * lz) / (hrz * hrz) >= 1.0) continue;
            double minAxis = Math.max(1.0, Math.min(rxW, rzW));
            double rNear = Math.max(0.0, Math.hypot(lx / rxW, lz / rzW) - (shell + 1.0) / minAxis);
            double domeNear = Math.pow(Math.max(0.0, 1.0 - rNear * rNear), 0.72);
            int vMin = Math.max(bottom, (int) Math.floor(c.baseY - 9.0 - shell));
            int vMax = (int) Math.ceil(c.baseY + c.domeHeight * domeNear + 3.5 + shell);
            if (mega.bottom() <= vMax && mega.top() >= vMin) {
                if (mega.top() > vMax + 3) {
                    mega = new TectonicCaveGenerator.Interval(vMax + 1, mega.top());
                } else if (mega.bottom() < vMin - 3) {
                    mega = new TectonicCaveGenerator.Interval(mega.bottom(), vMin - 1);
                } else {
                    return null;
                }
            }
        }
        return mega;
    }

    private Prepared[] collect(int minX, int minZ, int maxX, int maxZ, int fallbackHeight) {
        double hallScale = clamp(Math.sqrt(ctx.settings.hallSize() / 24.0) * scale, 0.25, 3.2);
        if (hallScale <= 0.05) return null;
        int effMin = Math.max(ctx.bounds.minY() + 8, minY);
        int gx0 = Math.floorDiv(minX - MAX_RADIUS, CELL);
        int gx1 = Math.floorDiv(maxX + MAX_RADIUS, CELL);
        int gz0 = Math.floorDiv(minZ - MAX_RADIUS, CELL);
        int gz1 = Math.floorDiv(maxZ + MAX_RADIUS, CELL);
        double sea = ctx.bounds.seaLevel();
        double sqrtHall = Math.sqrt(hallScale);
        List<Prepared> list = null;
        for (int gz = gz0; gz <= gz1; gz++) {
            for (int gx = gx0; gx <= gx1; gx++) {
                long bits = hash(ctx.seed + 701L, gx, gz);
                if (unit(bits) >= chance) continue;
                double cx = (gx + 0.22 + 0.56 * unit(mix(bits + 1))) * CELL;
                double cz = (gz + 0.22 + 0.56 * unit(mix(bits + 2))) * CELL;
                double rx = clamp((20 + 20 * unit(mix(bits + 3))) * hallScale, 10, 132);
                double rz = clamp((15 + 15 * unit(mix(bits + 4))) * hallScale, 8, 118);
                double maxR = Math.max(rx, rz) * 1.25;
                double haloR = maxR + MantleCavernFeature.VAULT_SHELL + 2.0;
                if (!CaveContext.circleIntersectsBox(cx, cz, haloR, minX, minZ, maxX, maxZ)) continue;

                int centerHeight = ctx.anchorSurfaceHeight((int) Math.round(cx), (int) Math.round(cz), fallbackHeight);
                int anchorEffMax = Math.min(Math.min(ctx.bounds.maxY() - 2, centerHeight - ctx.settings.cover()), maxY);
                if (anchorEffMax - effMin < 6) continue;
                double baseY;
                if (customRange) {
                    double span = Math.max(8, anchorEffMax - effMin - 18);
                    baseY = effMin + 6 + unit(mix(bits + 6)) * span;
                } else {
                    int tierPick = (int) (mix(bits + 6) & 3);
                    double jitter = signed(mix(bits + 15)) * 7.0;
                    baseY = switch (tierPick) {
                        case 0 -> sea - 4 + jitter;
                        case 1 -> sea - 48 + jitter;
                        case 2 -> sea - 74 + jitter;
                        default -> anchorEffMax > sea + 85 ? sea + 42 + jitter : sea - 30 + jitter;
                    };
                }
                double angle = unit(mix(bits + 5)) * Math.PI;
                double domeHeight = (13 + 16 * unit(mix(bits + 7))) * sqrtHall;
                double talusAmp = 3.4 + 4.2 * unit(mix(bits + 8));
                double volcanic = noise(ctx.seed + 5011, cx, cz, 310);
                boolean inLavaBand = baseY >= ctx.lavaLakeMinY && baseY <= ctx.lavaLakeMaxY;
                boolean hotChamber = inLavaBand && (baseY <= ctx.lavaLakeMaxY - 4 || volcanic > 0.15);
                int candidateLava = (ctx.lavaLakeChance > 0.001 && hotChamber && unit(mix(bits + 9)) < ctx.lavaLakeChance)
                    ? (int) Math.floor(baseY - 4.0) : TerrainEngine.NO_WATER;
                int candidatePool = (candidateLava == TerrainEngine.NO_WATER && ctx.waterLakeChance > 0.001
                    && (baseY < sea - 25 || unit(mix(bits + 16)) < 0.72)
                    && unit(mix(bits + 9)) < ctx.waterLakeChance)
                    ? (int) Math.floor(baseY - 4.2) : TerrainEngine.NO_WATER;
                if (list == null) list = new ArrayList<>(2);
                list.add(new Prepared(cx, cz, rx, rz, maxR * maxR, haloR * haloR, angle, Math.cos(angle), Math.sin(angle),
                    baseY, domeHeight, talusAmp, candidateLava, candidatePool, bits));
            }
        }
        return list == null ? null : list.toArray(Prepared[]::new);
    }

    private record Prepared(double cx, double cz, double rx, double rz, double maxRSq, double haloRSq, double angle,
                            double cos, double sin, double baseY, double domeHeight, double talusAmp,
                            int candidateLava, int candidatePool, long bits) {}
}
