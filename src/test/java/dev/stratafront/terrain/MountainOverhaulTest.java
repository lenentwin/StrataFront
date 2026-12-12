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

    @Test
    void mountainsHaveNoRazorFinsOrCrestDiscontinuities() {
        long seed = 42L;
        TerrainEngine engine = new TerrainEngine(seed, TerrainSettings.defaults());
        int sea = engine.bounds().seaLevel();
        int razorFins = 0;
        int checked = 0;
        // Scan dense 1-block triplets across high mountain regions (including crests & valleys)
        for (int z = -2200; z <= 1200; z += 40) {
            for (int x = 800; x <= 3200; x += 2) {
                int hC = engine.sample(x, z).height();
                if (hC < sea + 100) continue;
                int hL = engine.sample(x - 1, z).height();
                int hR = engine.sample(x + 1, z).height();
                int hU = engine.sample(x, z - 1).height();
                int hD = engine.sample(x, z + 1).height();
                checked++;
                // A 1-block-wide vertical razor fin protrudes >= 6 blocks above BOTH opposite neighbors
                if ((hC - Math.max(hL, hR)) >= 6 || (hC - Math.max(hU, hD)) >= 6) {
                    razorFins++;
                }
            }
        }
        System.out.println("MountainOverhaul razorFinAudit checked=" + checked + " razorFins=" + razorFins);
        assertTrue(checked >= 2000, "Expected >= 2000 high-mountain triplet checks, got " + checked);
        assertEquals(0, razorFins, "Found " + razorFins + " 1-block-wide razor-fin discontinuities!");
    }

    @Test
    void tsingySpiresHaveNavigableCanyonsAndSolidKarstTowers() {
        long seed = 42L;
        int total = 0;
        int walkableFloor = 0;
        int tallTower = 0;
        int isolatedPins = 0;
        double maxLift = 0.0;
        double[][] grid = new double[256][256];
        for (int z = 0; z < 256; z++) {
            for (int x = 0; x < 256; x++) {
                double lift = TerrainEngine.tsingySpireLift(seed, x, z, 0.08, 0.0, 0.0, 0.0);
                grid[z][x] = lift;
                total++;
                if (lift < 1.25) walkableFloor++;
                if (lift >= 10.0) tallTower++;
                if (lift > maxLift) maxLift = lift;
            }
        }
        for (int z = 1; z < 255; z++) {
            for (int x = 1; x < 255; x++) {
                double c = grid[z][x];
                if (c < 6.0) continue;
                double maxLR = Math.max(grid[z][x - 1], grid[z][x + 1]);
                double maxUD = Math.max(grid[z - 1][x], grid[z + 1][x]);
                if ((c - maxLR) >= 6.0 || (c - maxUD) >= 6.0) {
                    isolatedPins++;
                }
            }
        }
        double floorShare = (double) walkableFloor / total;
        System.out.printf("TsingyAudit floorShare=%.2f%% tallTower=%d maxLift=%.2f isolatedPins=%d%n",
            floorShare * 100.0, tallTower, maxLift, isolatedPins);
        assertTrue(floorShare >= 0.45 && floorShare <= 0.80,
            "Tsingy must balance navigable forest canyons with karst massifs, floorShare=" + floorShare);
        assertTrue(maxLift >= 12.0, "Tsingy must produce monumental karst towers, maxLift=" + maxLift);
        assertEquals(0, isolatedPins, "Tsingy must not generate 1-block toothpick needles, found " + isolatedPins);
        assertEquals(0.0, TerrainEngine.tsingySpireLift(seed, 50, 50, 0.70, 0.0, 0.0, 0.0), 1e-6,
            "Tsingy karst must be suppressed on steep mountainsides");
        assertEquals(0.0, TerrainEngine.tsingySpireLift(seed, 50, 50, 0.08, 0.95, 0.0, 0.0), 1e-6,
            "Tsingy karst must taper smoothly to zero at biome borders");
    }

    @Test
    void cherryGroveSpawnsOnGentleMountainValleys() {
        long[] seeds = {42L, 1337L, 8081056416342854709L};
        int cherryMountainGentle = 0;
        int cherrySteep = 0;
        int cherryNonMountain = 0;
        for (long seed : seeds) {
            TerrainEngine engine = new TerrainEngine(seed, TerrainSettings.defaults());
            for (int z = -5000; z <= 5000; z += 120) {
                for (int x = -5000; x <= 5000; x += 120) {
                    TerrainEngine.Column col = engine.sample(x, z);
                    if (col.biome() != BiomeKind.CHERRY_GROVE) continue;
                    double uplift = engine.mountainUpliftAt(x, z);
                    if (uplift < 18.0 || col.height() < 120) {
                        cherryNonMountain++;
                    } else if (col.slope() > 0.65) {
                        cherrySteep++;
                    } else if (col.slope() <= 0.45) {
                        cherryMountainGentle++;
                    }
                }
            }
        }
        System.out.printf("CherryGroveAudit gentleMountainValleys=%d steep=%d nonMountain=%d%n",
            cherryMountainGentle, cherrySteep, cherryNonMountain);
        assertTrue(cherryMountainGentle >= 25,
            "Cherry Grove must visibly populate gentle mountain valleys, found only " + cherryMountainGentle);
        assertTrue(cherrySteep <= cherryMountainGentle / 5,
            "Cherry Grove should prefer gentle mountain reliefs over sheer cliffs, steep=" + cherrySteep);
        assertEquals(0, cherryNonMountain,
            "Cherry Grove must be strictly bound to real mountains (never coastal plateaus or flat hills)");
    }

    @Test
    void biomeBoundariesNeverCreateArtificialVerticalWalls() {
        long[] seeds = {42L, 8081056416342854709L};
        int checkedBoundaries = 0;
        int artificialWalls = 0;
        int maxBiomeBoundaryStep = 0;
        for (long seed : seeds) {
            TerrainEngine engine = new TerrainEngine(seed, TerrainSettings.defaults());
            // Dense scan specifically covering mountain flanks & biome transitions (including Yosemite/Cherry/Forest borders)
            for (int z = -1200; z <= 1200; z += 40) {
                TerrainEngine.Column prev = engine.sample(-1200, z);
                for (int x = -1199; x <= 1200; x++) {
                    TerrainEngine.Column cur = engine.sample(x, z);
                    if (cur.biome() != prev.biome()
                        && !cur.river() && !prev.river()
                        && !cur.lake() && !prev.lake()
                        && cur.riverInfluence() < 0.05 && prev.riverInfluence() < 0.05
                        && cur.lakeInfluence() < 0.05 && prev.lakeInfluence() < 0.05
                        && cur.coastalDrop() < 20.0 && prev.coastalDrop() < 20.0) {
                        checkedBoundaries++;
                        int step = Math.abs(cur.height() - prev.height());
                        if (step > maxBiomeBoundaryStep) maxBiomeBoundaryStep = step;
                        // Any sudden >= 6-block vertical cliff jump strictly across a 1-block biome switch is an artificial wall!
                        double naturalSlopeCap = Math.max(cur.slope(), prev.slope()) * 2.5 + 3.5;
                        if (step >= 6 && step > naturalSlopeCap) {
                            System.out.printf("  WALL seed=%d (%d,%d) %s(h=%d,sl=%.2f,rv=%.2f,lk=%.2f,ec=%.2f) -> %s(h=%d,sl=%.2f,rv=%.2f,lk=%.2f,ec=%.2f) step=%d%n",
                                seed, x, z,
                                prev.biome(), prev.height(), prev.slope(), prev.riverInfluence(), prev.lakeInfluence(), prev.ecotone(),
                                cur.biome(), cur.height(), cur.slope(), cur.riverInfluence(), cur.lakeInfluence(), cur.ecotone(),
                                step);
                            artificialWalls++;
                        }
                    }
                    prev = cur;
                }
            }
        }
        System.out.printf("BiomeBoundaryAudit checked=%d maxStep=%d artificialWalls=%d%n",
            checkedBoundaries, maxBiomeBoundaryStep, artificialWalls);
        assertTrue(checkedBoundaries >= 100, "Expected >= 100 biome boundary crossings, got " + checkedBoundaries);
        assertEquals(0, artificialWalls,
            "Found " + artificialWalls + " artificial vertical cliff walls along biome boundaries!");
    }
}
