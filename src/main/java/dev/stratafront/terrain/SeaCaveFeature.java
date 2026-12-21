package dev.stratafront.terrain;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReferenceArray;

import static dev.stratafront.terrain.TerrainNoise.*;
import static dev.stratafront.terrain.WorldOption.*;

/** Coastal sea-level littoral grottos eroded into seaside cliffs. */
final class SeaCaveFeature implements CaveFeature {
    private static final int CELL = 160;
    private static final int MAX_RADIUS = 72;

    private static final int REACH = 44;
    private static final int[][] AXES = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
    private final AtomicReferenceArray<Survey> cache = new AtomicReferenceArray<>(1024);
    private final TerrainEngine terrain;
    private final CaveContext ctx;
    private final double scale;
    private final double chance;
    private final int minY;
    private final int maxY;

    SeaCaveFeature(CaveContext ctx, TerrainSettings world, TerrainEngine terrain) {
        this.terrain = terrain;
        this.ctx = ctx;
        this.scale = clamp(world.option(SEA_CAVE_SCALE), 0, 4);
        this.chance = clamp(world.option(SEA_CAVE_CHANCE), 0, 1);
        this.minY = (int) Math.round(Math.min(world.option(SEA_CAVE_MIN_Y), world.option(SEA_CAVE_MAX_Y)));
        this.maxY = (int) Math.round(Math.max(world.option(SEA_CAVE_MIN_Y), world.option(SEA_CAVE_MAX_Y)));
    }

    void clearCaches() {
        for (int i = 0; i < cache.length(); i++) {
            cache.set(i, null);
        }
    }

    boolean enabled() {
        int sea = ctx.bounds.seaLevel();
        return terrain != null && scale > 0.01 && chance > 0.001 && minY <= sea && maxY >= sea + 6;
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
        if (surface.height() < sea + 12) return;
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
        return collect(minX, minZ, maxX, maxZ, false);
    }

    List<Site> sitesIn(int x, int z, int endX, int endZ) {
        if (!enabled()) return List.of();
        Prepared[] prepared = collect(x, z, endX, endZ, true);
        if (prepared == null) return List.of();
        List<Site> sites = new ArrayList<>(prepared.length);
        for (Prepared p : prepared) sites.add(p.site);
        return sites;
    }

    private Prepared[] collect(int minX, int minZ, int maxX, int maxZ, boolean centersOnly) {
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
                int x = (int) Math.round(cx), z = (int) Math.round(cz);
                if (centersOnly && (x < minX || x > maxX || z < minZ || z > maxZ)) continue;
                int index = (int) bits & (cache.length() - 1);
                Survey survey = cache.get(index);
                if (survey == null || survey.x != x || survey.z != z) {
                    survey = new Survey(x, z, survey(x, z));
                    cache.set(index, survey);
                }
                Site site = survey.site;
                if (site == null) continue;
                double roofAmp = (7.5 + 4.5 * unit(mix(bits + 6))) * sqrtScale;
                if (list == null) list = new ArrayList<>(2);
                list.add(new Prepared(cx, cz, rx, rz, maxR * maxR, site.dx, site.dz, roofAmp, site));
            }
        }
        return list == null ? null : list.toArray(Prepared[]::new);
    }

    private record Prepared(double cx, double cz, double rx, double rz, double maxRSq,
                            double cos, double sin, double roofAmp, Site site) {}

    private record Survey(int x, int z, Site site) {}
    record Site(int x, int z, int dx, int dz, int distance, CaveEntrances.Passage passage) {}

    // Surface columns never query caves. Both the chamber and its mouth share this immutable survey.
    private Site survey(int x, int z) {
        int sea = ctx.bounds.seaLevel();
        if (terrain.inlandAt(x, z) > 0.06) return null;
        var center = terrain.sample(x, z);
        if (center.height() < sea + Math.max(12, ctx.settings.cover() + 6)) return null;
        directions:
        for (int[] axis : AXES) {
            int dx = axis[0], dz = axis[1];
            if (!terrain.sample(x + REACH * dx, z + REACH * dz).seaWater()) continue;
            int face = -1;
            for (int i = 0; i <= REACH; i++) {
                var c = terrain.sample(x + i * dx, z + i * dz);
                if (c.lake() || c.river() || c.underground().present()) continue directions;
                if (!c.seaWater()) {
                    if (c.height() >= sea + 3) face = i;
                    continue;
                }
                if (face < 6) continue directions;
                for (int j = 1; j <= 10; j++) {
                    if (!terrain.sample(x + (i + j) * dx, z + (i + j) * dz).seaWater()) continue directions;
                }
                // Place the portal at the wall, leaving a low beach between it and the tide intact.
                int y = sea + 4;
                var mouth = new CaveEntrances.Passage(x + dx * (face + 1), z + dz * (face + 1), y,
                    x, z, y, 4.5, false, true, 0);
                for (int j = 0; j <= face; j++) {
                    int px = x + dx * j, pz = z + dz * j;
                    var col = terrain.sample(px, pz);
                    var opening = mouth.sample(px, pz, col, ctx.bounds);
                    if (opening == null || !opening.contains(y) || !opening.contains(y + 1)
                            || (j <= face / 2 && col.height() < y + 6)) continue directions;
                }
                return new Site(x, z, dx, dz, i, mouth);
            }
        }
        return null;
    }
}
