package dev.stratafront.terrain;

import java.util.ArrayList;
import java.util.List;

import static dev.stratafront.terrain.TerrainNoise.*;
import static dev.stratafront.terrain.WorldOption.*;

/** High-altitude glacial ice cathedrals scaling with snowy peaks up to Y=400..1550+. */
final class GlacialCavernFeature implements CaveFeature {
    private static final int CELL = 448;
    private static final double MAX_COARSE_RADIUS = 260.0;

    private final CaveContext ctx;
    final double scale;
    final double chance;
    final double portalScale;
    final int minY;
    final int maxY;

    GlacialCavernFeature(CaveContext ctx, TerrainSettings world) {
        this.ctx = ctx;
        this.scale = clamp(world.option(GLACIAL_CAVE_SCALE), 0, 4);
        this.chance = clamp(world.option(GLACIAL_CAVE_CHANCE), 0, 1);
        this.minY = (int) Math.round(Math.min(world.option(GLACIAL_CAVE_MIN_Y), world.option(GLACIAL_CAVE_MAX_Y)));
        this.maxY = (int) Math.round(Math.max(world.option(GLACIAL_CAVE_MIN_Y), world.option(GLACIAL_CAVE_MAX_Y)));
        this.portalScale = clamp(world.option(GLACIAL_CAVE_PORTAL_SCALE), 0, 3);
    }

    boolean enabled() {
        return scale > 0.01 && chance > 0.001;
    }

    List<TectonicCaveGenerator.GlacialCavern> cavernsIn(int minX, int minZ, int maxX, int maxZ) {
        if (!ctx.settings.enabled() || !enabled()) return List.of();
        int gx0 = Math.floorDiv(minX, CELL);
        int gx1 = Math.floorDiv(maxX - 1, CELL);
        int gz0 = Math.floorDiv(minZ, CELL);
        int gz1 = Math.floorDiv(maxZ - 1, CELL);
        List<TectonicCaveGenerator.GlacialCavern> list = List.of();
        for (int gz = gz0; gz <= gz1; gz++) {
            for (int gx = gx0; gx <= gx1; gx++) {
                var g = cavernForCell(gx, gz);
                if (g == null) continue;
                if (g.cx() >= minX && g.cx() < maxX && g.cz() >= minZ && g.cz() < maxZ) {
                    if (list.isEmpty()) list = new ArrayList<>(2);
                    list.add(g);
                }
            }
        }
        return list;
    }

    boolean nearGlacial(int x, int z) {
        if (!ctx.settings.enabled() || !enabled()) return false;
        int gx = Math.floorDiv(x, CELL);
        int gz = Math.floorDiv(z, CELL);
        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                var g = cavernForCell(gx + dx, gz + dz);
                if (g == null) continue;
                double rx = x - g.cx(), rz = z - g.cz();
                double limit = Math.max(g.baseRx(), g.baseRz()) * 1.45 + 64;
                if (rx * rx + rz * rz <= limit * limit) return true;
            }
        }
        return false;
    }

    int baseFloor(TectonicCaveGenerator.GlacialCavern g, double aboveSea, int effMin, int effMax, double domeH) {
        double naturalFloor = ctx.bounds.seaLevel() + g.tierFrac() * aboveSea;
        double maxFloor = Math.max(effMin, effMax - Math.min(domeH * 0.45, 24));
        return (int) Math.round(clamp(naturalFloor, effMin, maxFloor));
    }

    private TectonicCaveGenerator.GlacialCavern cavernForCell(int cxCell, int czCell) {
        long bits = hash(ctx.seed + 1907L, cxCell, czCell);
        if (unit(bits) >= chance) return null;
        double cx = (cxCell + 0.22 + 0.56 * unit(mix(bits + 1))) * CELL;
        double cz = (czCell + 0.22 + 0.56 * unit(mix(bits + 2))) * CELL;
        double baseRx = 48 + 46 * unit(mix(bits + 3));
        double baseRz = 34 + 34 * unit(mix(bits + 4));
        double angle = unit(mix(bits + 5)) * Math.PI;
        double tierFrac = 0.42 + 0.32 * unit(mix(bits + 6));
        boolean hasLake = unit(mix(bits + 7)) < Math.min(1.0, ctx.waterLakeChance * 1.1);
        return new TectonicCaveGenerator.GlacialCavern((int) Math.round(cx), (int) Math.round(cz),
            baseRx, baseRz, angle, tierFrac, hasLake, bits);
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

        Prepared[] glacials = prepared != null ? (Prepared[]) prepared : collect(x, z, x, z, surface.height());
        if (glacials == null) return;

        double coldLimit = ctx.settings.zones().coldThreshold() + 0.25;
        double wobble = 1.0 + 0.20 * wallRough;
        double invWobble2 = 1.0 / (wobble * wobble);
        for (Prepared g : glacials) {
            // Smooth temperature fade instead of a hard binary cutoff (prevents 100-block sheer vertical guillotine walls)
            double coldFade = g.anchorAboveSea >= 320
                ? 1.0
                : 1.0 - smoother(coldLimit - 0.14, coldLimit + 0.08, surface.temperature());
            if (coldFade <= 0.02) continue;
            double ox = x - g.cx, oz = z - g.cz;
            if (ox * ox + oz * oz > g.maxRSq) continue;
            double lx = ox * g.cos + oz * g.sin;
            double lz = -ox * g.sin + oz * g.cos;
            double r2 = ((lx * lx) / (g.rx * g.rx) + (lz * lz) / (g.rz * g.rz)) * invWobble2;
            if (r2 >= 1.0) continue;

            // Smooth rounded dome profile (exponent 0.90 eliminates vertical cookie-cutter rim walls)
            double arch = Math.pow(1.0 - r2, 0.90) * coldFade;
            double floorY = g.baseFloor + (10 + 0.02 * g.aboveSnow) * r2 * r2
                + Math.pow(Math.max(0, 1.0 - r2 * 1.5), 1.6) * (4.5 + 4.5 * unit(mix(g.bits + 8)))
                + 2.2 * wallRough;
            // Glaciers 2.0 (v4+): meandering subglacial meltwater river channel along dry-floor ice cathedrals
            // (never slice an air trench through higher frozen cavern lakes, and hold solid banks >= baseFloor + 2)
            boolean subglacialChannel = false;
            if (ctx.v4 && !g.hasLake && r2 < 0.82) {
                double riverWave = Math.sin(lx * 0.055 + unit(mix(g.bits + 61)) * Math.PI * 2.0) * (g.rz * 0.24)
                    + Math.cos(lx * 0.11 - 0.8) * 3.8;
                double distToChannel = Math.abs(lz - riverWave);
                double channelHalfW = 4.2 + 1.8 * unit(mix(g.bits + 67));
                if (distToChannel < channelHalfW) {
                    double tChan = 1.0 - smoother(0.0, channelHalfW, distToChannel);
                    if (tChan > 0.18) {
                        floorY = Math.min(floorY, g.baseFloor - 2.6 * tChan + 0.6 * wallRough);
                        subglacialChannel = true;
                    } else {
                        floorY = Math.max(floorY, g.baseFloor + 2.0);
                    }
                } else if (distToChannel < channelHalfW + 3.5) {
                    floorY = Math.max(floorY, g.baseFloor + 2.0);
                }
            }
            double roofY = g.baseFloor + g.domeH * arch + 4.5 * wallRough;
            int floor = Math.max(effMin, (int) Math.ceil(floorY));
            int roof = Math.min(effMax, (int) Math.floor(roofY));
            if (roof - floor < 6) continue;

            float pillarCore = 0f;
            int pillarSalt = 0;
            if (r2 < 0.70 && !subglacialChannel) {
                int count = 2 + (int) (mix(g.bits + 9) & 1);
                double pr = 0.34 * Math.min(g.rx, g.rz);
                for (int p = 0; p < count; p++) {
                    double pa = g.angle + p * (2 * Math.PI / count) + 0.4;
                    double px = g.cx + Math.cos(pa) * pr;
                    double pz = g.cz + Math.sin(pa) * pr;
                    double pRad = (3.8 + 3.2 * unit(mix(g.bits + 12 + p))) * g.sqrtG * (1 + 0.22 * wallRough);
                    double pdx = x - px, pdz = z - pz;
                    float candidate = TectonicCaveGenerator.pillarCore(pdx * pdx + pdz * pdz, pRad);
                    if (candidate > pillarCore) {
                        pillarCore = candidate;
                        pillarSalt = (int) (mix(g.bits + 51L + p) ^ (g.bits >>> 32));
                    }
                }
            }
            int waterLvl = TerrainEngine.NO_WATER;
            boolean openSubglacialStream = false;
            if (subglacialChannel && pillarCore < 0.35f) {
                int streamY = (int) Math.floor(g.baseFloor + 1.5);
                if (streamY >= floor && streamY <= roof - 4) {
                    waterLvl = streamY;
                    openSubglacialStream = true;
                } else if (streamY >= floor) {
                    // Roof dipped too low for the river -> raise floor above streamY so adjacent water never hits dry air
                    floor = Math.max(floor, streamY + 1);
                    if (roof - floor < 6) continue;
                }
            } else if (g.hasLake && pillarCore < 0.42f) {
                int candidateIceLake = (int) Math.floor(g.baseFloor + 4.5);
                if (candidateIceLake >= floor && candidateIceLake <= roof - 3) {
                    waterLvl = candidateIceLake;
                } else if (candidateIceLake >= floor) {
                    floor = Math.max(floor, candidateIceLake + 1);
                    if (roof - floor < 6) continue;
                }
            }
            int encodedSalt = openSubglacialStream ? Integer.MIN_VALUE : pillarSalt;
            output.add(new TectonicCaveGenerator.Interval(
                floor, roof, TectonicCaveGenerator.KIND_GLACIAL, waterLvl, TerrainEngine.NO_WATER, pillarCore, encodedSalt));
        }
    }

    private Prepared[] collect(int minX, int minZ, int maxX, int maxZ, int fallbackHeight) {
        int sea = ctx.bounds.seaLevel();
        double minRelief = Math.min(150, Math.max(40, minY - sea));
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
                var g = cavernForCell(gx, gz);
                if (g == null || !CaveContext.circleIntersectsBox(g.cx(), g.cz(), MAX_COARSE_RADIUS, minX, minZ, maxX, maxZ)) continue;
                int centerHeight = ctx.anchorSurfaceHeight(g.cx(), g.cz(), fallbackHeight);
                double anchorAboveSea = centerHeight - sea;
                if (anchorAboveSea < minRelief) continue;
                int anchorEffMax = Math.min(Math.min(ctx.bounds.maxY() - 2, centerHeight - ctx.settings.cover()), maxY);
                if (anchorEffMax - effMin < 8) continue;

                double aboveSnow = Math.max(0, anchorAboveSea - 140);
                double gFactor = clamp((0.55 + aboveSnow / 540.0) * scale * sqrtRel, 0.38, 2.8);
                double rx = clamp(g.baseRx() * gFactor, 26, 205);
                double rz = clamp(g.baseRz() * gFactor, 20, 145);
                double maxR = Math.max(rx, rz) * 1.25;
                if (!CaveContext.circleIntersectsBox(g.cx(), g.cz(), maxR, minX, minZ, maxX, maxZ)) continue;

                double domeH = clamp((36 + 0.26 * aboveSnow) * sqrtScale, 26, 320);
                double floor = baseFloor(g, anchorAboveSea, effMin, anchorEffMax, domeH);
                if (list == null) list = new ArrayList<>(2);
                list.add(new Prepared(g.cx(), g.cz(), rx, rz, maxR * maxR, Math.cos(g.angle()), Math.sin(g.angle()),
                    g.angle(), anchorAboveSea, aboveSnow, domeH, floor, Math.sqrt(gFactor), g.hasLake(), g.bits()));
            }
        }
        return list == null ? null : list.toArray(Prepared[]::new);
    }

    private record Prepared(int cx, int cz, double rx, double rz, double maxRSq, double cos, double sin,
                            double angle, double anchorAboveSea, double aboveSnow, double domeH,
                            double baseFloor, double sqrtG, boolean hasLake, long bits) {}
}
