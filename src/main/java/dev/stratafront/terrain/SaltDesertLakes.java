package dev.stratafront.terrain;

import java.lang.ref.WeakReference;
import java.util.concurrent.atomic.AtomicReferenceArray;

/**
 * Deterministic pure-(x, z) pink brine lakes and crystalline salt-crust lagoons inside
 * {@link BiomeKind#SALT_DESERT} (v4+).
 *
 * <p>Uses a lock-free 2048-slot cell cache ({@code WeakReference<Island>}) for O(1) hot-path
 * sampling in both chunk generation and SGVK / DH / Voxy LODs. Every brine pool is strictly
 * recessed below the lowest verified perimeter point ({@code poolY = floor(minRim) - 1}),
 * guaranteeing 100% watertight rims with organic multi-lobed shorelines, delicate pink-salt
 * crust spits, and smooth evaporite transitions into the surrounding desert/savanna corridor.</p>
 */
public final class SaltDesertLakes {
    public static final int MAT_NONE = 0;
    public static final int MAT_BRINE_BED = 1;
    public static final int MAT_PINK_CRUST = 2;
    public static final int MAT_PINK_RIM = 3;
    public static final int MAT_ALKALI_SKIRT = 4;

    // CELL=128 with center jitter in [48..80] guarantees minimum center-to-center distance 96b,
    // strictly exceeding 2 * max warped skirt (2 * (1.52 * 23 + 8.9) = 87.7b < 96b) -> 0 adjacent overlaps!
    private static final int CELL = 128;
    private static final byte KIND_EMPTY = 0;
    private static final byte KIND_LAGOON = 1;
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
        double refRaw,
        double rx,
        double rz,
        double cosAng,
        double sinAng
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

    @FunctionalInterface
    interface ZoneCheck {
        boolean inside(int blockX, int blockZ);
    }

    private SaltDesertLakes() {
    }

    static Sample sample(
        long seed,
        Island island,
        Drainage drainage,
        ZoneCheck zoneCheck,
        double scale,
        int x,
        int z,
        double raw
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
                long salt = TerrainNoise.hash(seed ^ 0x53414C544C4B45L, cxCell, czCell);
                double roll = TerrainNoise.unit(TerrainNoise.mix(salt + 1L));
                if (roll > 0.85) {
                    continue;
                }
                int centerX = cxCell * CELL + 48 + (int) Math.floor(TerrainNoise.unit(TerrainNoise.mix(salt + 3L)) * 32.0);
                int centerZ = czCell * CELL + 48 + (int) Math.floor(TerrainNoise.unit(TerrainNoise.mix(salt + 5L)) * 32.0);
                double ldx = x - centerX;
                double ldz = z - centerZ;
                if (Math.abs(ldx) > 48.0 || Math.abs(ldz) > 48.0) {
                    continue;
                }

                CachedCell site = resolveCell(
                    seed, island, drainage, zoneCheck, hasDrainage, hasZoneCheck, scale, scaleBits,
                    cxCell, czCell, centerX, centerZ, salt
                );
                if (site.kind() == KIND_LAGOON) {
                    Sample hit = sampleLagoon(salt, site, ldx, ldz, raw);
                    if (hit.present()) {
                        return hit;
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
        long salt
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
            cxCell, czCell, centerX, centerZ, salt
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
        long salt
    ) {
        WeakReference<Island> ref = new WeakReference<>(island);
        double rx = TerrainNoise.lerp(14.0, 23.0, TerrainNoise.unit(TerrainNoise.mix(salt + 11L)));
        double rz = rx * TerrainNoise.lerp(0.65, 0.90, TerrainNoise.unit(TerrainNoise.mix(salt + 13L)));
        double ang = TerrainNoise.unit(TerrainNoise.mix(salt + 17L)) * Math.PI * 2.0;
        double cos = Math.cos(ang);
        double sin = Math.sin(ang);

        double csx = centerX / scale + 6500.0;
        double csz = centerZ / scale + 10400.0;
        if (island.inlandAt(csx, csz) < 0.06 || island.hasWonderNear(csx, csz, rx + 20.0)) {
            return empty(ref, seed, hasDrainage, hasZoneCheck, scaleBits, cxCell, czCell);
        }
        if (zoneCheck != null && !zoneCheck.inside(centerX, centerZ)) {
            return empty(ref, seed, hasDrainage, hasZoneCheck, scaleBits, cxCell, czCell);
        }
        double cRaw = island.height(csx, csz);
        if (cRaw < 67.0 || cRaw > 175.0) {
            return empty(ref, seed, hasDrainage, hasZoneCheck, scaleBits, cxCell, czCell);
        }
        if (drainage != null && (drainage.scenicClearance(csx, csz) < 0.35 || drainage.isNearLake(csx, csz, cRaw, 0.16))) {
            return empty(ref, seed, hasDrainage, hasZoneCheck, scaleBits, cxCell, czCell);
        }

        // Verify full warped footprint (max r=1.14 + +-8.9b domain warp) stays strictly inside flat SALT_DESERT
        double maxR = Math.max(rx, rz);
        double probeDist = maxR * 1.24 + 6.0;
        double zoneRadius = maxR * 1.38 + 10.0;
        double innerRadius = maxR * 0.58;
        if (zoneCheck != null) {
            for (int k = 0; k < 16; k++) {
                double a = k * (Math.PI * 2.0 / 16.0);
                int zx = centerX + (int) Math.round(Math.cos(a) * zoneRadius);
                int zz = centerZ + (int) Math.round(Math.sin(a) * zoneRadius);
                if (!zoneCheck.inside(zx, zz)) {
                    return empty(ref, seed, hasDrainage, hasZoneCheck, scaleBits, cxCell, czCell);
                }
            }
            for (int k = 0; k < 8; k++) {
                double a = k * (Math.PI * 2.0 / 8.0);
                int ix = centerX + (int) Math.round(Math.cos(a) * innerRadius);
                int iz = centerZ + (int) Math.round(Math.sin(a) * innerRadius);
                if (!zoneCheck.inside(ix, iz)) {
                    return empty(ref, seed, hasDrainage, hasZoneCheck, scaleBits, cxCell, czCell);
                }
            }
        }

        double step = probeDist / scale;
        double minRim = cRaw;
        double maxRim = cRaw;
        for (int k = 0; k < 16; k++) {
            double a = k * (Math.PI * 2.0 / 16.0);
            double px = csx + Math.cos(a) * step;
            double pz = csz + Math.sin(a) * step;
            if (island.inlandAt(px, pz) < 0.05) {
                return empty(ref, seed, hasDrainage, hasZoneCheck, scaleBits, cxCell, czCell);
            }
            double h = island.height(px, pz);
            if (drainage != null && (drainage.isNearLake(px, pz, h, 0.14) || drainage.scenicClearance(px, pz) < 0.40)) {
                return empty(ref, seed, hasDrainage, hasZoneCheck, scaleBits, cxCell, czCell);
            }
            if (h < minRim) minRim = h;
            if (h > maxRim) maxRim = h;
        }
        if (minRim < 66.0 || maxRim > 175.0 || maxRim - minRim > 5.0) {
            return empty(ref, seed, hasDrainage, hasZoneCheck, scaleBits, cxCell, czCell);
        }
        return new CachedCell(ref, seed, hasDrainage, hasZoneCheck, scaleBits, cxCell, czCell, KIND_LAGOON, minRim, rx, rz, cos, sin);
    }

    private static CachedCell empty(
        WeakReference<Island> ref, long seed, boolean hasDrainage, boolean hasZoneCheck, long scaleBits, int cxCell, int czCell
    ) {
        return new CachedCell(ref, seed, hasDrainage, hasZoneCheck, scaleBits, cxCell, czCell, KIND_EMPTY, Double.NaN, 0.0, 0.0, 1.0, 0.0);
    }

    private static Sample sampleLagoon(long salt, CachedCell site, double dx, double dz, double raw) {
        double u = dx * site.cosAng() + dz * site.sinAng();
        double v = -dx * site.sinAng() + dz * site.cosAng();
        // Multi-scale organic domain warp so pink salt lakes form natural kidney/lobed evaporite lagoons (never circles)
        double warpU = u + 6.5 * TerrainNoise.simplex(salt + 19L, u, v, 24.0)
            + 2.4 * TerrainNoise.simplex(salt + 23L, u, v, 9.5);
        double warpV = v + 6.5 * TerrainNoise.simplex(salt + 29L, u + 31.0, v - 17.0, 24.0)
            + 2.4 * TerrainNoise.simplex(salt + 31L, u - 13.0, v + 27.0, 9.5);
        double r = Math.hypot(warpU / site.rx(), warpV / site.rz());
        if (r >= 1.52) {
            return Sample.NONE;
        }

        // Recessed strictly below lowest verified perimeter point -> 100% watertight
        int poolY = Math.max(65, (int) Math.floor(site.refRaw()) - 1);
        double crustNoise = TerrainNoise.simplex(salt + 41L, dx, dz, 11.0)
            + 0.42 * TerrainNoise.simplex(salt + 43L, dx, dz, 4.8);

        if (r < 0.84) {
            // Natural lacy pink-salt crust spits / low crystal islands emerging inside shallow lagoon margins
            boolean saltSpit = (r > 0.56 && crustNoise > 0.62) || (r < 0.46 && crustNoise > 0.96);
            if (saltSpit) {
                return new Sample(1.0, poolY, TerrainEngine.NO_WATER, false, MAT_PINK_CRUST, true);
            }
            double depthFactor = 1.0 - TerrainNoise.smoother(0.22, 0.80, r);
            double bed = poolY - 1.0 - depthFactor * 1.35 + 0.25 * TerrainNoise.simplex(salt + 47L, dx, dz, 8.0);
            bed = Math.min(poolY - 1.0, bed);
            return new Sample(1.0, bed, poolY, true, MAT_BRINE_BED, true);
        }

        if (r < 1.16) {
            // Guaranteed watertight flat crystalline pink-salt shelf (r 0.84..0.96 at poolY+1) rising smoothly outward
            double shoreT = TerrainNoise.smoother(0.94, 1.16, r);
            double rimTarget = Math.max(poolY + 1.0, TerrainNoise.lerp(poolY + 1.05, raw, shoreT * 0.58));
            int mat = (r < 0.98 + 0.06 * crustNoise) ? MAT_PINK_RIM : MAT_ALKALI_SKIRT;
            return new Sample(1.0, rimTarget, TerrainEngine.NO_WATER, false, mat, true);
        }

        // Smooth evaporite apron blending seamlessly into the surrounding salt desert
        double skirt = 1.0 - TerrainNoise.smoother(1.16, 1.52, r);
        double rimEdge = Math.max(poolY + 1.0, TerrainNoise.lerp(poolY + 1.05, raw, 0.58));
        double outY = TerrainNoise.lerp(raw, rimEdge, skirt);
        double dither = TerrainNoise.simplex(salt + 53L, dx, dz, 6.5);
        int mat = (r < 1.28 + 0.12 * dither) ? MAT_ALKALI_SKIRT : MAT_NONE;
        return new Sample(skirt, outY, TerrainEngine.NO_WATER, false, mat, r < 1.30);
    }
}
