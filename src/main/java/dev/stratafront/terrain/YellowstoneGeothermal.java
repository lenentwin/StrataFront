package dev.stratafront.terrain;

import java.lang.ref.WeakReference;
import java.util.concurrent.atomic.AtomicReferenceArray;

/**
 * Deterministic pure-(x, z) geothermal micro-landforms inside {@link BiomeKind#YELLOWSTONE_BASIN} (v4+):
 * <ul>
 *   <li><b>Grand Prismatic Hot Springs:</b> watertight turquoise-cyan pools with deep magma steam vents and concentric
 *       thermophilic rings (sulfur yellow -&gt; burnt orange/amber -&gt; white layered travertine/calcite sinter).</li>
 *   <li><b>Steaming Geyser Cones:</b> sculpted travertine/calcite/tuff sinter chimneys capped with a glowing magma vent
 *       that triggers periodic tall steam eruptions on the client.</li>
 * </ul>
 */
public final class YellowstoneGeothermal {
    public static final int MAT_NONE = 0;
    public static final int MAT_POOL_DEEP = 1;
    public static final int MAT_POOL_VENT = 2;
    public static final int MAT_POOL_YELLOW = 3;
    public static final int MAT_RING_ORANGE = 4;
    public static final int MAT_SINTER = 5;
    public static final int MAT_GEYSER_CONE = 6;
    public static final int MAT_GEYSER_VENT = 7;

    private static final int CELL = 72;
    private static final byte KIND_EMPTY = 0;
    private static final byte KIND_SPRING = 1;
    private static final byte KIND_GEYSER = 2;
    private static final int CELL_CACHE_SIZE = 2048;
    private static final int CELL_CACHE_MASK = CELL_CACHE_SIZE - 1;
    private static final AtomicReferenceArray<CachedCell> CELL_CACHE = new AtomicReferenceArray<>(CELL_CACHE_SIZE);

    private record CachedCell(
        WeakReference<Island> islandRef,
        long seed,
        boolean hasDrainage,
        boolean hasZoneCheck,
        long scaleBits,
        int cxCell,
        int czCell,
        byte kind,
        double refRaw
    ) {}

    public static void clearCaches() {
        for (int i = 0; i < CELL_CACHE_SIZE; i++) {
            CELL_CACHE.set(i, null);
        }
    }

    public record Sample(
        double influence,
        double surfaceY,
        int waterY,
        boolean lake,
        int materialCode,
        boolean suppressTrees
    ) {
        public static final Sample NONE = new Sample(0.0, Double.NaN, TerrainEngine.NO_WATER, false, MAT_NONE, false);

        public boolean present() {
            return this.influence > 0.0;
        }
    }

    private YellowstoneGeothermal() {
    }

    @FunctionalInterface
    interface ZoneCheck {
        boolean inside(int blockX, int blockZ);
    }

    public static Sample sample(long seed, Island island, double scale, int x, int z, double raw, double slope) {
        return sample(seed, island, null, null, scale, x, z, raw, slope);
    }

    static Sample sample(long seed, Island island, Drainage drainage, double scale, int x, int z, double raw, double slope) {
        return sample(seed, island, drainage, null, scale, x, z, raw, slope);
    }

    static Sample sample(
        long seed,
        Island island,
        Drainage drainage,
        ZoneCheck zoneCheck,
        double scale,
        int x,
        int z,
        double raw,
        double slope
    ) {
        int gx = Math.floorDiv(x, CELL);
        int gz = Math.floorDiv(z, CELL);
        boolean hasDrainage = drainage != null;
        boolean hasZoneCheck = zoneCheck != null;
        long scaleBits = Double.doubleToLongBits(scale);

        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                int cxCell = gx + dx;
                int czCell = gz + dz;
                long salt = TerrainNoise.hash(seed ^ 0x59454C4C4F57L, cxCell, czCell);
                double roll = TerrainNoise.unit(TerrainNoise.mix(salt + 1L));
                if (roll > 0.78) {
                    continue;
                }
                int centerX = cxCell * CELL + 24 + (int) Math.floor(TerrainNoise.unit(TerrainNoise.mix(salt + 3L)) * (CELL - 48));
                int centerZ = czCell * CELL + 24 + (int) Math.floor(TerrainNoise.unit(TerrainNoise.mix(salt + 5L)) * (CELL - 48));
                double ldx = x - centerX;
                double ldz = z - centerZ;
                boolean springCandidate = roll < 0.48;
                double maxReach = springCandidate ? 24.0 : 13.0;
                if (Math.abs(ldx) > maxReach || Math.abs(ldz) > maxReach) {
                    continue;
                }

                CachedCell site = resolveCell(
                    seed, island, drainage, zoneCheck, hasDrainage, hasZoneCheck, scale, scaleBits,
                    cxCell, czCell, centerX, centerZ, springCandidate
                );
                if (site.kind() == KIND_SPRING) {
                    Sample spring = sampleHotSpring(salt, ldx, ldz, raw, site.refRaw());
                    if (spring.present()) {
                        return spring;
                    }
                } else if (site.kind() == KIND_GEYSER) {
                    Sample geyser = sampleGeyserCone(salt, ldx, ldz, raw, site.refRaw());
                    if (geyser.present()) {
                        return geyser;
                    }
                }
            }
        }
        return Sample.NONE;
    }

    private static CachedCell resolveCell(
        long seed,
        Island island,
        Drainage drainage,
        ZoneCheck zoneCheck,
        boolean hasDrainage,
        boolean hasZoneCheck,
        double scale,
        long scaleBits,
        int cxCell,
        int czCell,
        int centerX,
        int centerZ,
        boolean springCandidate
    ) {
        int slot = ((cxCell * 73856093) ^ (czCell * 19349663) ^ (int) (seed ^ (seed >>> 32))
            ^ (hasDrainage ? 0x27D4EB2D : 0) ^ (hasZoneCheck ? 0x165667B1 : 0)) & CELL_CACHE_MASK;
        CachedCell cached = CELL_CACHE.get(slot);
        if (cached != null
            && cached.cxCell() == cxCell
            && cached.czCell() == czCell
            && cached.seed() == seed
            && cached.hasDrainage() == hasDrainage
            && cached.hasZoneCheck() == hasZoneCheck
            && cached.scaleBits() == scaleBits
            && cached.islandRef().refersTo(island)) {
            return cached;
        }

        CachedCell computed = validateCell(
            seed, island, drainage, zoneCheck, hasDrainage, hasZoneCheck, scale, scaleBits,
            cxCell, czCell, centerX, centerZ, springCandidate
        );
        CELL_CACHE.set(slot, computed);
        return computed;
    }

    private static CachedCell validateCell(
        long seed,
        Island island,
        Drainage drainage,
        ZoneCheck zoneCheck,
        boolean hasDrainage,
        boolean hasZoneCheck,
        double scale,
        long scaleBits,
        int cxCell,
        int czCell,
        int centerX,
        int centerZ,
        boolean springCandidate
    ) {
        WeakReference<Island> ref = new WeakReference<>(island);
        // Verify the cell center is far from Natural Wonders, carved river valleys, lakes, biome borders, and coastal drops
        double csx = centerX / scale + 6500.0;
        double csz = centerZ / scale + 10400.0;
        if (island.inlandAt(csx, csz) < 0.14 || island.hasWonderNear(csx, csz, 28.0)) {
            return new CachedCell(ref, seed, hasDrainage, hasZoneCheck, scaleBits, cxCell, czCell, KIND_EMPTY, Double.NaN);
        }
        if (zoneCheck != null && !zoneCheck.inside(centerX, centerZ)) {
            return new CachedCell(ref, seed, hasDrainage, hasZoneCheck, scaleBits, cxCell, czCell, KIND_EMPTY, Double.NaN);
        }
        double cRaw = island.height(csx, csz);
        if (cRaw < 84.0 || cRaw > 228.0) {
            return new CachedCell(ref, seed, hasDrainage, hasZoneCheck, scaleBits, cxCell, czCell, KIND_EMPTY, Double.NaN);
        }
        if (drainage != null && (drainage.scenicClearance(csx, csz) < 0.99 || drainage.isNearLake(csx, csz, cRaw))) {
            return new CachedCell(ref, seed, hasDrainage, hasZoneCheck, scaleBits, cxCell, czCell, KIND_EMPTY, Double.NaN);
        }

        if (springCandidate) {
            double step = 21.0 / scale;
            double diag = step * 0.7071067811865476;
            int diagBlocks = 15;
            if (zoneCheck != null
                && (!zoneCheck.inside(centerX + 21, centerZ)
                    || !zoneCheck.inside(centerX - 21, centerZ)
                    || !zoneCheck.inside(centerX, centerZ + 21)
                    || !zoneCheck.inside(centerX, centerZ - 21)
                    || !zoneCheck.inside(centerX + diagBlocks, centerZ + diagBlocks)
                    || !zoneCheck.inside(centerX + diagBlocks, centerZ - diagBlocks)
                    || !zoneCheck.inside(centerX - diagBlocks, centerZ + diagBlocks)
                    || !zoneCheck.inside(centerX - diagBlocks, centerZ - diagBlocks))) {
                return new CachedCell(ref, seed, hasDrainage, hasZoneCheck, scaleBits, cxCell, czCell, KIND_EMPTY, Double.NaN);
            }
            if (island.inlandAt(csx + step, csz) < 0.12
                || island.inlandAt(csx - step, csz) < 0.12
                || island.inlandAt(csx, csz + step) < 0.12
                || island.inlandAt(csx, csz - step) < 0.12
                || island.inlandAt(csx + diag, csz + diag) < 0.12
                || island.inlandAt(csx + diag, csz - diag) < 0.12
                || island.inlandAt(csx - diag, csz + diag) < 0.12
                || island.inlandAt(csx - diag, csz - diag) < 0.12) {
                return new CachedCell(ref, seed, hasDrainage, hasZoneCheck, scaleBits, cxCell, czCell, KIND_EMPTY, Double.NaN);
            }
            double hE = island.height(csx + step, csz);
            double hW = island.height(csx - step, csz);
            double hS = island.height(csx, csz + step);
            double hN = island.height(csx, csz - step);
            double hNE = island.height(csx + diag, csz - diag);
            double hNW = island.height(csx - diag, csz - diag);
            double hSE = island.height(csx + diag, csz + diag);
            double hSW = island.height(csx - diag, csz + diag);
            if (drainage != null
                && (drainage.isNearLake(csx + step, csz, hE)
                    || drainage.isNearLake(csx - step, csz, hW)
                    || drainage.isNearLake(csx, csz + step, hS)
                    || drainage.isNearLake(csx, csz - step, hN)
                    || drainage.isNearLake(csx + diag, csz - diag, hNE)
                    || drainage.isNearLake(csx - diag, csz - diag, hNW)
                    || drainage.isNearLake(csx + diag, csz + diag, hSE)
                    || drainage.isNearLake(csx - diag, csz + diag, hSW))) {
                return new CachedCell(ref, seed, hasDrainage, hasZoneCheck, scaleBits, cxCell, czCell, KIND_EMPTY, Double.NaN);
            }
            double minRim = Math.min(cRaw, Math.min(Math.min(Math.min(hE, hW), Math.min(hS, hN)),
                Math.min(Math.min(hNE, hNW), Math.min(hSE, hSW))));
            double maxRim = Math.max(cRaw, Math.max(Math.max(Math.max(hE, hW), Math.max(hS, hN)),
                Math.max(Math.max(hNE, hNW), Math.max(hSE, hSW))));
            if (minRim < 83.0 || maxRim > 230.0 || maxRim - minRim > 7.5) {
                return new CachedCell(ref, seed, hasDrainage, hasZoneCheck, scaleBits, cxCell, czCell, KIND_EMPTY, Double.NaN);
            }
            return new CachedCell(ref, seed, hasDrainage, hasZoneCheck, scaleBits, cxCell, czCell, KIND_SPRING, minRim);
        } else {
            if (zoneCheck != null
                && (!zoneCheck.inside(centerX + 11, centerZ)
                    || !zoneCheck.inside(centerX - 11, centerZ)
                    || !zoneCheck.inside(centerX, centerZ + 11)
                    || !zoneCheck.inside(centerX, centerZ - 11)
                    || !zoneCheck.inside(centerX + 8, centerZ + 8)
                    || !zoneCheck.inside(centerX + 8, centerZ - 8)
                    || !zoneCheck.inside(centerX - 8, centerZ + 8)
                    || !zoneCheck.inside(centerX - 8, centerZ - 8))) {
                return new CachedCell(ref, seed, hasDrainage, hasZoneCheck, scaleBits, cxCell, czCell, KIND_EMPTY, Double.NaN);
            }
            double step = 10.0 / scale;
            double diag = step * 0.7071067811865476;
            if (island.inlandAt(csx + step, csz) < 0.12
                || island.inlandAt(csx - step, csz) < 0.12
                || island.inlandAt(csx, csz + step) < 0.12
                || island.inlandAt(csx, csz - step) < 0.12) {
                return new CachedCell(ref, seed, hasDrainage, hasZoneCheck, scaleBits, cxCell, czCell, KIND_EMPTY, Double.NaN);
            }
            double hE = island.height(csx + step, csz);
            double hW = island.height(csx - step, csz);
            double hS = island.height(csx, csz + step);
            double hN = island.height(csx, csz - step);
            double hNE = island.height(csx + diag, csz - diag);
            double hNW = island.height(csx - diag, csz - diag);
            double hSE = island.height(csx + diag, csz + diag);
            double hSW = island.height(csx - diag, csz + diag);
            if (drainage != null
                && (drainage.isNearLake(csx + step, csz, hE)
                    || drainage.isNearLake(csx - step, csz, hW)
                    || drainage.isNearLake(csx, csz + step, hS)
                    || drainage.isNearLake(csx, csz - step, hN)
                    || drainage.isNearLake(csx + diag, csz - diag, hNE)
                    || drainage.isNearLake(csx - diag, csz - diag, hNW)
                    || drainage.isNearLake(csx + diag, csz + diag, hSE)
                    || drainage.isNearLake(csx - diag, csz + diag, hSW))) {
                return new CachedCell(ref, seed, hasDrainage, hasZoneCheck, scaleBits, cxCell, czCell, KIND_EMPTY, Double.NaN);
            }
            double maxDiff = Math.max(
                Math.max(Math.abs(hE - cRaw), Math.abs(hW - cRaw)),
                Math.max(Math.abs(hS - cRaw), Math.abs(hN - cRaw))
            );
            if (maxDiff > 5.0) {
                return new CachedCell(ref, seed, hasDrainage, hasZoneCheck, scaleBits, cxCell, czCell, KIND_EMPTY, Double.NaN);
            }
            return new CachedCell(ref, seed, hasDrainage, hasZoneCheck, scaleBits, cxCell, czCell, KIND_GEYSER, cRaw);
        }
    }

    private static Sample sampleHotSpring(long salt, double dx, double dz, double raw, double minRimRaw) {
        double rx = TerrainNoise.lerp(9.5, 15.0, TerrainNoise.unit(TerrainNoise.mix(salt + 11L)));
        double rz = rx * TerrainNoise.lerp(0.68, 0.96, TerrainNoise.unit(TerrainNoise.mix(salt + 13L)));
        double ang = TerrainNoise.unit(TerrainNoise.mix(salt + 17L)) * Math.PI * 2.0;
        double cos = Math.cos(ang);
        double sin = Math.sin(ang);
        double u = dx * cos + dz * sin;
        double v = -dx * sin + dz * cos;
        // Two-octave domain warp for organic lobed hot-spring rims instead of oval discs
        double warpU = u + 2.4 * TerrainNoise.simplex(salt + 19L, u, v, 13.0)
            + 0.95 * TerrainNoise.simplex(salt + 21L, u, v, 5.2);
        double warpV = v + 2.4 * TerrainNoise.simplex(salt + 25L, u + 19.0, v - 13.0, 13.0)
            + 0.95 * TerrainNoise.simplex(salt + 27L, u - 11.0, v + 23.0, 5.2);
        double r = Math.hypot(warpU / rx, warpV / rz);
        if (r >= 1.40) {
            return Sample.NONE;
        }

        // Strictly recessed below the lowest surrounding perimeter point -> guaranteed watertight & zero cliff pedestals
        int poolY = Math.max(66, (int) Math.floor(minRimRaw) - 1);

        if (r < 0.80) {
            // Watertight turquoise thermal spring bowl (deep sapphire core -> golden-yellow shelf)
            double depthFactor = 1.0 - TerrainNoise.smoother(0.18, 0.78, r);
            double bed = poolY - 1.0 - depthFactor * 4.5;
            boolean vent = r < 0.24 && TerrainNoise.simplex(salt + 23L, dx, dz, 4.5) > 0.20;
            int mat = vent ? MAT_POOL_VENT : (r < 0.60 ? MAT_POOL_DEEP : MAT_POOL_YELLOW);
            return new Sample(1.0, bed, poolY, true, mat, true);
        }

        double edgeFeather = TerrainNoise.simplex(salt + 29L, dx, dz, 5.5) * 0.5
            + TerrainNoise.simplex(salt + 33L, dx, dz, 2.8) * 0.5;
        if (r < 1.12) {
            // Guaranteed watertight mineral rim (>= poolY + 1) that blends gently into upslope banks
            double rimTarget = Math.max(poolY + 1.0, TerrainNoise.lerp(poolY + 1.15, raw, 0.35));
            double orangeEdge = 0.96 + 0.05 * edgeFeather;
            int mat = r < orangeEdge ? MAT_RING_ORANGE : MAT_SINTER;
            return new Sample(1.0, rimTarget, TerrainEngine.NO_WATER, false, mat, true);
        }

        // Smooth dithered sinter skirt fading organically into surrounding meadow grass (zero circular stamps)
        double skirt = 1.0 - TerrainNoise.smoother(1.12, 1.40, r);
        double rimTarget = Math.max(poolY + 1.0, TerrainNoise.lerp(poolY + 1.15, raw, 0.35));
        double outY = TerrainNoise.lerp(raw, rimTarget, skirt);
        double sinterCutoff = 1.18 + 0.16 * edgeFeather;
        return new Sample(skirt, outY, TerrainEngine.NO_WATER, false, r < sinterCutoff ? MAT_SINTER : MAT_NONE, r < 1.22);
    }

    private static Sample sampleGeyserCone(long salt, double dx, double dz, double raw, double centerRaw) {
        double rx = TerrainNoise.lerp(5.2, 8.4, TerrainNoise.unit(TerrainNoise.mix(salt + 31L)));
        double rz = rx * TerrainNoise.lerp(0.68, 0.95, TerrainNoise.unit(TerrainNoise.mix(salt + 35L)));
        double ang = TerrainNoise.unit(TerrainNoise.mix(salt + 39L)) * Math.PI * 2.0;
        double cos = Math.cos(ang);
        double sin = Math.sin(ang);
        double u = dx * cos + dz * sin;
        double v = -dx * sin + dz * cos;
        // Organic domain-warped mound & irregular sinter runoff apron (eliminates geometric white circles!)
        double warpU = u + 1.65 * TerrainNoise.simplex(salt + 43L, u, v, 8.5)
            + 0.65 * TerrainNoise.simplex(salt + 45L, u, v, 3.8);
        double warpV = v + 1.65 * TerrainNoise.simplex(salt + 47L, u + 17.0, v - 11.0, 8.5)
            + 0.65 * TerrainNoise.simplex(salt + 49L, u - 9.0, v + 19.0, 3.8);
        double dist = Math.hypot(dx, dz);
        double r = Math.hypot(warpU / rx, warpV / rz);
        if (r >= 1.46) {
            return Sample.NONE;
        }

        int baseY = Math.max(66, (int) Math.floor(centerRaw));
        double coneHeight = TerrainNoise.lerp(3.0, 5.2, TerrainNoise.unit(TerrainNoise.mix(salt + 37L)));
        if (dist <= 1.05) {
            // Steaming central vent throat (MAGMA_BLOCK over travertine/tuff -> triggers periodic geyser eruptions!)
            double ventY = Math.floor(baseY + coneHeight - 1.0);
            return new Sample(1.0, ventY, TerrainEngine.NO_WATER, false, MAT_GEYSER_VENT, true);
        }
        double feather = TerrainNoise.simplex(salt + 53L, dx, dz, 4.6) * 0.6
            + TerrainNoise.simplex(salt + 59L, dx, dz, 2.3) * 0.4;
        if (r < 0.96) {
            double profile = 1.0 - TerrainNoise.smoother(0.14, 0.96, r);
            double rough = 0.42 * TerrainNoise.simplex(salt + 41L, dx, dz, 3.5);
            double coneY = baseY + coneHeight * Math.pow(profile, 1.32) + rough;
            int mat = (r < 0.80 + 0.14 * feather) ? MAT_GEYSER_CONE : MAT_SINTER;
            return new Sample(1.0, Math.max(raw, coneY), TerrainEngine.NO_WATER, false, mat, true);
        }

        // Irregular, fractured sinter runoff streaks fading naturally into meadow soil/grass
        double skirt = 1.0 - TerrainNoise.smoother(0.96, 1.46, r);
        double outY = TerrainNoise.lerp(raw, Math.max(raw, baseY + 0.35), skirt);
        // Mineral runoff tongue stretches slightly farther along +u than across v
        double runoffBonus = u > 0.0 ? 0.12 * TerrainNoise.smoother(0.0, rx * 0.8, u) * (1.0 - TerrainNoise.smoother(0.2, 0.9, Math.abs(v) / Math.max(1.0, rz))) : 0.0;
        double sinterCutoff = 1.04 + runoffBonus + 0.24 * feather;
        return new Sample(skirt, outY, TerrainEngine.NO_WATER, false, r < sinterCutoff ? MAT_SINTER : MAT_NONE, r < 1.15);
    }
}
