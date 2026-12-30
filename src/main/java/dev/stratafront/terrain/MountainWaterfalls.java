package dev.stratafront.terrain;

import java.lang.ref.WeakReference;
import java.util.concurrent.atomic.AtomicReferenceArray;

/**
 * Deterministic site finder for colossal high-altitude alpine lake-to-lake waterfalls:
 * - Large upper alpine cirque lake (radius 26..38, diameter 52..76 blocks)
 * - 100 to 650 block vertical animated waterfall curtain (width 7..11 blocks)
 * - Huge 360-degree enclosed lower plunge-pool catch lake (radius 34..48, diameter 68..96 blocks)
 * - A grand navigable cave tunnel opening directly off the lower lake into the mountain's cave network,
 *   plus a wet grotto behind the waterfall curtain.
 * Pure Java with zero Minecraft runtime dependencies so JUnit tests verify site geometry directly.
 */
public final class MountainWaterfalls {
    public static final int CELL = 448;
    public static final int REACH = 176;
    public static final int MIN_DROP = 100;
    public static final int MAX_DROP = 700;

    public record Site(
        int upperX,
        int upperZ,
        int upperWaterY,
        double upperRadius,
        double dirX,
        double dirZ,
        double lipX,
        double lipZ,
        double fallHalfWidth,
        int lowerX,
        int lowerZ,
        int lowerWaterY,
        double lowerRadius,
        int drop,
        double caveDirX,
        double caveDirZ,
        double caveLength,
        double caveRadius,
        double caveSlope,
        int minX,
        int maxX,
        int minZ,
        int maxZ,
        long bits
    ) {
        public boolean intersectsChunk(int x0, int z0) {
            return maxX >= x0 && minX <= x0 + 15 && maxZ >= z0 && minZ <= z0 + 15;
        }
    }

    private static final int SITE_CACHE_SIZE = 1024;
    private static final int SITE_CACHE_MASK = SITE_CACHE_SIZE - 1;
    private static final AtomicReferenceArray<CachedSite> SITE_CACHE = new AtomicReferenceArray<>(SITE_CACHE_SIZE);

    private record CachedSite(WeakReference<TerrainEngine> engineRef, long seed, int gx, int gz, Site site) {}

    public static void clearCaches() {
        for (int i = 0; i < SITE_CACHE_SIZE; i++) {
            SITE_CACHE.set(i, null);
        }
    }

    private MountainWaterfalls() {}

    public static Site siteAtCell(TerrainEngine terrain, long seed, int gx, int gz) {
        int slot = ((gx * 73856093) ^ (gz * 19349663) ^ (int) (seed ^ (seed >>> 32))) & SITE_CACHE_MASK;
        CachedSite cached = SITE_CACHE.get(slot);
        if (cached != null
            && cached.gx() == gx
            && cached.gz() == gz
            && cached.seed() == seed
            && cached.engineRef().refersTo(terrain)) {
            return cached.site();
        }
        Site computed = computeSiteAtCell(terrain, seed, gx, gz);
        SITE_CACHE.set(slot, new CachedSite(new WeakReference<>(terrain), seed, gx, gz, computed));
        return computed;
    }

    private static Site computeSiteAtCell(TerrainEngine terrain, long seed, int gx, int gz) {
        long bits = TerrainNoise.hash(seed ^ 0x57a7e4f1L, gx, gz);
        if (TerrainNoise.unit(bits) > 0.74) return null;

        int sea = terrain.bounds().seaLevel();
        int maxY = terrain.bounds().maxY();
        int minUpperY = sea + 145;

        // Sample 8 deterministic jittered probes inside the cell and pick the highest dry ridge point
        int bestX = 0;
        int bestZ = 0;
        int bestY = Integer.MIN_VALUE;
        TerrainEngine.Column bestCol = null;
        for (int i = 0; i < 8; i++) {
            int px = gx * CELL + 48 + (int) (TerrainNoise.unit(TerrainNoise.mix(bits + 1 + i * 2L)) * (CELL - 96));
            int pz = gz * CELL + 48 + (int) (TerrainNoise.unit(TerrainNoise.mix(bits + 2 + i * 2L)) * (CELL - 96));
            TerrainEngine.Column col = terrain.sample(px, pz);
            if (col.river() || col.lake() || col.waterLevel() > col.height()) continue;
            if (col.height() > bestY) {
                bestY = col.height();
                bestX = px;
                bestZ = pz;
                bestCol = col;
            }
        }
        if (bestCol == null || bestY < minUpperY || bestY > maxY - 26) return null;

        // Find the steepest downhill compass direction so the waterfall faces outward off the mountainside
        double baseAngle = TerrainNoise.unit(TerrainNoise.mix(bits + 21L)) * (Math.PI / 4.0);
        double bestDirX = 0.0;
        double bestDirZ = 0.0;
        double bestScore = -1.0;
        int bestNatLower = bestY;
        for (int k = 0; k < 8; k++) {
            double ang = baseAngle + k * (Math.PI / 4.0);
            double dx = Math.cos(ang);
            double dz = Math.sin(ang);
            int p1x = (int) Math.round(bestX + dx * 42.0);
            int p1z = (int) Math.round(bestZ + dz * 42.0);
            int p2x = (int) Math.round(bestX + dx * 78.0);
            int p2z = (int) Math.round(bestZ + dz * 78.0);
            TerrainEngine.Column c1 = terrain.sample(p1x, p1z);
            TerrainEngine.Column c2 = terrain.sample(p2x, p2z);
            if (c1.river() || c1.lake() || c2.river() || c2.lake()) continue;
            if (c1.height() < sea + 6 || c2.height() < sea + 4) continue;
            double score = (bestY - c1.height()) * 0.55 + (bestY - c2.height()) * 0.45;
            if (score > bestScore) {
                bestScore = score;
                bestDirX = dx;
                bestDirZ = dz;
                bestNatLower = Math.min(c1.height(), c2.height());
            }
        }
        if (bestScore < 6.0) return null;

        // ~3x larger alpine lakes (upper diameter 52..76, lower diameter 68..96)
        double upperR = 26.0 + TerrainNoise.unit(TerrainNoise.mix(bits + 31L)) * 12.0;
        // Anchor upperWaterY below the LOWEST natural perimeter rim so the upper lake sits nestled INTO the mountain
        // (never perched as an artificial cylindrical stone tower sticking above a narrow ridge!)
        int minRimH = bestY;
        int maxRimH = bestY;
        for (int k = 0; k < 8; k++) {
            double ang = k * (Math.PI / 4.0);
            int rx = (int) Math.round(bestX + Math.cos(ang) * (upperR + 2.0));
            int rz = (int) Math.round(bestZ + Math.sin(ang) * (upperR + 2.0));
            int rh = terrain.sample(rx, rz).height();
            if (rh < minRimH) minRimH = rh;
            if (rh > maxRimH) maxRimH = rh;
        }
        // Reject razor-thin knife peaks where the terrain drops wildly on all sides (prevents hanging bowls!)
        if (bestY - minRimH > 46) return null;
        int upperWaterY = Math.min(maxY - 20, minRimH - 2);
        if (upperWaterY < sea + 120) return null;

        // Reject upper lake sites suspended over hollow glacial caverns or mountain rifts (prevents floating lake bowls!)
        if (!hasSolidFoundation(terrain, bestX, bestZ, upperWaterY)) return null;
        for (int k = 0; k < 4; k++) {
            double ang = k * (Math.PI / 2.0);
            int rx = (int) Math.round(bestX + Math.cos(ang) * (upperR * 0.72));
            int rz = (int) Math.round(bestZ + Math.sin(ang) * (upperR * 0.72));
            if (!hasSolidFoundation(terrain, rx, rz, upperWaterY)) return null;
        }

        double lipDist = upperR + 3.0;
        double lipX = bestX + bestDirX * lipDist;
        double lipZ = bestZ + bestDirZ * lipDist;
        double fallHalfWidth = 3.2 + TerrainNoise.unit(TerrainNoise.mix(bits + 32L)) * 2.2;

        double lowerR = 34.0 + TerrainNoise.unit(TerrainNoise.mix(bits + 33L)) * 14.0;
        // Place lower lake center forward of the lip so the waterfall plunges cleanly into the back rim
        // without the lower amphitheater ever slicing backwards into the upper lake's rock dam.
        int lowerX = (int) Math.round(lipX + bestDirX * (lowerR * 0.88));
        int lowerZ = (int) Math.round(lipZ + bestDirZ * (lowerR * 0.88));

        // Sample actual terrain around the lower plunge pool so lowerWaterY integrates into the real valley floor
        // instead of blasting an unnatural 400m cylindrical shaft or floating as a stone cylinder above a slope!
        int lowerCenterH = terrain.sample(lowerX, lowerZ).height();
        int minLowerRimH = lowerCenterH;
        for (int k = 0; k < 6; k++) {
            double ang = k * (Math.PI / 3.0);
            int rx = (int) Math.round(lowerX + Math.cos(ang) * (lowerR * 0.85));
            int rz = (int) Math.round(lowerZ + Math.sin(ang) * (lowerR * 0.85));
            TerrainEngine.Column rc = terrain.sample(rx, rz);
            if (rc.river() || rc.lake() || rc.waterLevel() > rc.height()) return null;
            if (rc.height() < minLowerRimH) minLowerRimH = rc.height();
        }
        int minLowerWaterY = sea + 14;
        // Nestle lowerWaterY naturally right into the lower slope/valley (at most ~22 blocks recessed, never floating!)
        int naturalLowerWaterY = Math.max(minLowerWaterY, Math.min(lowerCenterH - 4, minLowerRimH + 6));
        int naturalDrop = upperWaterY - naturalLowerWaterY;
        // Allow up to 48 blocks of scenic amphitheater incision beyond natural terrain, never a 350m borehole!
        int maxNaturalDrop = Math.min(MAX_DROP, upperWaterY - minLowerWaterY);
        if (naturalDrop < MIN_DROP - 38) return null;
        int drop = Math.max(MIN_DROP, Math.min(maxNaturalDrop, Math.min(naturalDrop + 38, Math.max(naturalDrop, MIN_DROP))));
        int lowerWaterY = upperWaterY - drop;
        // Guard against floating dam wall on the downhill side (never > 16 blocks above lowest lower-rim terrain)
        if (lowerWaterY > minLowerRimH + 16) return null;
        if (!hasSolidFoundation(terrain, lowerX, lowerZ, lowerWaterY)) return null;

        // Cave passage boring directly out of the lower plunge-pool shoreline back into the mountain core
        double dirAngle = Math.atan2(bestDirZ, bestDirX);
        double sideSign = ((bits & 1L) == 0L) ? 1.0 : -1.0;
        double caveAngle = dirAngle + sideSign * (Math.toRadians(100.0)
            + TerrainNoise.unit(TerrainNoise.mix(bits + 35L)) * Math.toRadians(35.0));
        double caveDirX = Math.cos(caveAngle);
        double caveDirZ = Math.sin(caveAngle);
        double caveLength = 62.0 + TerrainNoise.unit(TerrainNoise.mix(bits + 36L)) * 24.0; // 62..86 blocks deep
        double caveRadius = 6.2 + TerrainNoise.unit(TerrainNoise.mix(bits + 37L)) * 2.4;   // 12..17 blocks wide
        double caveSlope = 0.16 + TerrainNoise.unit(TerrainNoise.mix(bits + 38L)) * 0.14;  // slopes down into deep caves

        // Exact world bounding box covering upper lake, 3D rough lower amphitheater, and full cave tunnel
        int uSpan = (int) Math.ceil(upperR + 22.0);
        int lSpan = (int) Math.ceil(lowerR + 34.0);
        double caveEndX = lowerX + caveDirX * (lowerR + caveLength);
        double caveEndZ = lowerZ + caveDirZ * (lowerR + caveLength);
        int cPad = (int) Math.ceil(caveRadius + 14.0);

        int minX = Math.min(Math.min(bestX - uSpan, lowerX - lSpan), (int) Math.floor(caveEndX) - cPad);
        int maxX = Math.max(Math.max(bestX + uSpan, lowerX + lSpan), (int) Math.ceil(caveEndX) + cPad);
        int minZ = Math.min(Math.min(bestZ - uSpan, lowerZ - lSpan), (int) Math.floor(caveEndZ) - cPad);
        int maxZ = Math.max(Math.max(bestZ + uSpan, lowerZ + lSpan), (int) Math.ceil(caveEndZ) + cPad);

        return new Site(
            bestX, bestZ, upperWaterY, upperR,
            bestDirX, bestDirZ, lipX, lipZ, fallHalfWidth,
            lowerX, lowerZ, lowerWaterY, lowerR, drop,
            caveDirX, caveDirZ, caveLength, caveRadius, caveSlope,
            minX, maxX, minZ, maxZ, bits
        );
    }

    /** Verifies there is real solid mountain rock underneath a lake basin (not a hollow glacial cavern or rift). */
    private static boolean hasSolidFoundation(TerrainEngine terrain, int x, int z, int waterY) {
        TerrainEngine.Column col = terrain.sample(x, z);
        if (col.height() < waterY - 1) return false;
        TectonicCaveGenerator.Column caves = terrain.caves().sample(x, z, col);
        for (int dy = 2; dy <= 20; dy += 4) {
            if (caves.at(waterY - dy) == TectonicCaveGenerator.AIR) return false;
        }
        return true;
    }

    /**
     * Deterministic, chunk-border-invariant check used by ForestDecorator & clutter decorators
     * so trees and ground flora NEVER spawn floating in mid-air over a carved mountain waterfall basin/canyon.
     */
    public static boolean carvesColumn(TerrainEngine terrain, long seed, int x, int z) {
        int gx0 = Math.floorDiv(x - REACH, CELL);
        int gx1 = Math.floorDiv(x + REACH, CELL);
        int gz0 = Math.floorDiv(z - REACH, CELL);
        int gz1 = Math.floorDiv(z + REACH, CELL);
        for (int gz = gz0; gz <= gz1; gz++) {
            for (int gx = gx0; gx <= gx1; gx++) {
                Site s = siteAtCell(terrain, seed, gx, gz);
                if (s == null) continue;
                if (x < s.minX() || x > s.maxX() || z < s.minZ() || z > s.maxZ()) continue;
                double uDist = Math.hypot(x - s.upperX(), z - s.upperZ());
                if (uDist <= s.upperRadius() + 20.0) return true;
                double lDist = Math.hypot(x - s.lowerX(), z - s.lowerZ());
                if (lDist <= s.lowerRadius() + 34.0) return true;
            }
        }
        return false;
    }
}
