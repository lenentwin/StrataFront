package dev.stratafront.terrain;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class MountainOverhaulTest {

    @Test
    void mountainWaterfallsFindValidSelfContainedHighAltitudeSites() {
        long seed = 42L;
        TerrainEngine engine = new TerrainEngine(seed, TerrainSettings.defaults());
        int sea = engine.bounds().seaLevel();

        int sitesFound = 0;
        int minDrop = Integer.MAX_VALUE;
        int maxDrop = 0;
        for (int gz = -12; gz <= 12; gz++) {
            for (int gx = -12; gx <= 12; gx++) {
                MountainWaterfalls.Site site = MountainWaterfalls.siteAtCell(engine, seed, gx, gz);
                if (site == null) continue;
                sitesFound++;
                assertTrue(site.drop() >= MountainWaterfalls.MIN_DROP && site.drop() <= MountainWaterfalls.MAX_DROP,
                    "Drop must be in [100..700], got " + site.drop());
                assertEquals(site.upperWaterY() - site.drop(), site.lowerWaterY());
                assertTrue(site.lowerWaterY() >= sea + 14,
                    "Lower catch lake must sit safely above sea level, got " + site.lowerWaterY());
                assertTrue(site.upperRadius() >= 26.0 && site.lowerRadius() >= 34.0,
                    "Expected 3x larger alpine lakes");
                assertTrue(site.caveLength() >= 62.0 && site.caveRadius() >= 6.2,
                    "Expected navigable cave passage opening directly off the lower lake");
                assertTrue(site.intersectsChunk(Math.floorDiv(site.upperX(), 16) * 16, Math.floorDiv(site.upperZ(), 16) * 16));
                assertTrue(site.intersectsChunk(Math.floorDiv(site.lowerX(), 16) * 16, Math.floorDiv(site.lowerZ(), 16) * 16));
                minDrop = Math.min(minDrop, site.drop());
                maxDrop = Math.max(maxDrop, site.drop());
            }
        }
        System.out.println("MountainWaterfalls sitesFound=" + sitesFound + " dropRange=[" + minDrop + ".." + maxDrop + "]");
        assertTrue(sitesFound >= 8, "Expected real mountain waterfall sites across world, found only " + sitesFound);
    }

    @Test
    void mountainsHaveHighPeaksAndRiftCutVariability() {
        long seed = 42L;
        TerrainEngine engine = new TerrainEngine(seed, TerrainSettings.defaults());
        int sea = engine.bounds().seaLevel();

        int highMountainSamples = 0;
        int steepCragSamples = 0;
        int maxHeight = sea;
        for (int z = -4000; z <= 4000; z += 40) {
            for (int x = -4000; x <= 4000; x += 40) {
                TerrainEngine.Column col = engine.sample(x, z);
                if (col.height() > maxHeight) maxHeight = col.height();
                if (col.height() >= sea + 120) {
                    highMountainSamples++;
                    if (col.slope() >= 0.35) steepCragSamples++;
                }
            }
        }
        System.out.println("MountainOverhaul maxHeight=" + maxHeight + " highSamples=" + highMountainSamples
            + " steepCragSamples=" + steepCragSamples);
        assertTrue(highMountainSamples >= 50, "Expected substantial mountain terrain, got " + highMountainSamples);
        assertTrue(steepCragSamples >= 15, "Expected craggy/rift steep mountain faces, got " + steepCragSamples);
    }
}
