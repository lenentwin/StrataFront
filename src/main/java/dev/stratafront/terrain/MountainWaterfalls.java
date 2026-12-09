package dev.stratafront.terrain;

/**
 * Deterministic site finder for high-altitude alpine lake-to-lake waterfalls
 * (100 to 650 block vertical drop from an upper cirque lake into a fully enclosed lower catch lake).
 * Pure Java with zero Minecraft runtime dependencies so JUnit tests can verify site geometry directly.
 */
public final class MountainWaterfalls {
    public static final int CELL = 240;
    public static final int REACH = 84;
    public static final int MIN_DROP = 100;
    public static final int MAX_DROP = 650;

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
        long bits
    ) {
        public boolean intersectsChunk(int x0, int z0) {
            int cx1 = x0 + 15;
            int cz1 = z0 + 15;
            int maxR = (int) Math.ceil(lowerRadius + 20.0);
            int uMaxR = (int) Math.ceil(upperRadius + 6.0);
            int minX = Math.min(upperX - uMaxR, lowerX - maxR);
            int maxX = Math.max(upperX + uMaxR, lowerX + maxR);
            int minZ = Math.min(upperZ - uMaxR, lowerZ - maxR);
            int maxZ = Math.max(upperZ + uMaxR, lowerZ + maxR);
            return maxX >= x0 && minX <= cx1 && maxZ >= z0 && minZ <= cz1;
        }
    }

    private MountainWaterfalls() {}

    public static Site siteAtCell(TerrainEngine terrain, long seed, int gx, int gz) {
        long bits = TerrainNoise.hash(seed ^ 0x57a7e4f1L, gx, gz);
        if (TerrainNoise.unit(bits) > 0.72) return null;

        int sea = terrain.bounds().seaLevel();
        int maxY = terrain.bounds().maxY();
        int minUpperY = sea + 145;

        // Sample 6 deterministic jittered probes inside the cell and pick the highest dry ridge point
        int bestX = 0;
        int bestZ = 0;
        int bestY = Integer.MIN_VALUE;
        TerrainEngine.Column bestCol = null;
        for (int i = 0; i < 6; i++) {
            int px = gx * CELL + 26 + (int) (TerrainNoise.unit(TerrainNoise.mix(bits + 1 + i * 2L)) * (CELL - 52));
            int pz = gz * CELL + 26 + (int) (TerrainNoise.unit(TerrainNoise.mix(bits + 2 + i * 2L)) * (CELL - 52));
            TerrainEngine.Column col = terrain.sample(px, pz);
            if (col.river() || col.lake() || col.waterLevel() > col.height()) continue;
            if (col.height() > bestY) {
                bestY = col.height();
                bestX = px;
                bestZ = pz;
                bestCol = col;
            }
        }
        if (bestCol == null || bestY < minUpperY || bestY > maxY - 24) return null;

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
            int p1x = (int) Math.round(bestX + dx * 28.0);
            int p1z = (int) Math.round(bestZ + dz * 28.0);
            int p2x = (int) Math.round(bestX + dx * 52.0);
            int p2z = (int) Math.round(bestZ + dz * 52.0);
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

        double upperR = 11.0 + TerrainNoise.unit(TerrainNoise.mix(bits + 31L)) * 4.5;
        int upperWaterY = Math.min(maxY - 18, bestY - 2);
        double lipDist = upperR + 1.5;
        double lipX = bestX + bestDirX * lipDist;
        double lipZ = bestZ + bestDirZ * lipDist;
        double fallHalfWidth = 1.6 + TerrainNoise.unit(TerrainNoise.mix(bits + 32L)) * 1.1;

        int lowerX = (int) Math.round(lipX + bestDirX * 7.5);
        int lowerZ = (int) Math.round(lipZ + bestDirZ * 7.5);
        double lowerR = 14.0 + TerrainNoise.unit(TerrainNoise.mix(bits + 33L)) * 5.5;

        int minLowerWaterY = sea + 14;
        int avail = upperWaterY - minLowerWaterY;
        if (avail < MIN_DROP) return null;

        int maxDrop = Math.min(MAX_DROP, avail);
        int natDrop = Math.max(0, upperWaterY - bestNatLower);
        double u = TerrainNoise.unit(TerrainNoise.mix(bits + 34L));
        int rolledDrop = MIN_DROP + (int) Math.round(Math.pow(u, 0.85) * (maxDrop - MIN_DROP));
        int drop = Math.max(MIN_DROP, Math.min(maxDrop, Math.max(natDrop, rolledDrop)));
        int lowerWaterY = upperWaterY - drop;

        return new Site(
            bestX, bestZ, upperWaterY, upperR,
            bestDirX, bestDirZ, lipX, lipZ, fallHalfWidth,
            lowerX, lowerZ, lowerWaterY, lowerR, drop, bits
        );
    }
}
