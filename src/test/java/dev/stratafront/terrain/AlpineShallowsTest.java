package dev.stratafront.terrain;

import dev.stratafront.terrain.AlpineShallows.Profile;
import dev.stratafront.terrain.AlpineShallows.Sediment;
import dev.stratafront.terrain.MountainWaterfalls.Site;
import org.junit.jupiter.api.Test;

import java.util.EnumSet;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

final class AlpineShallowsTest {
    private static final List<Site> SITES = sites();

    private static List<Site> sites() {
        var terrain = new TerrainEngine(42L, TerrainSettings.defaults()
            .withAlgorithmVersion(TerrainSettings.V1_ALGORITHM_VERSION));
        return List.of(MountainWaterfalls.siteAtCell(terrain, 42L, 4, 1),
            MountainWaterfalls.siteAtCell(terrain, 42L, 6, -8),
            MountainWaterfalls.siteAtCell(terrain, 42L, 2, 8));
    }

    @Test
    void offMatchesOriginalBasinContoursAndDepthsIncludingScenicDetail() {
        var scenic = TerrainSettings.defaults().withOption(WorldOption.SCENIC_DETAIL, 1);
        assertFalse(scenic.alpineShallowsEnabled());
        var first = SITES.getFirst();
        assertEquals(520, first.upperWaterY());
        assertEquals(420, first.lowerWaterY());
        // Row-major 120 x 120 depth grids from the original 3be08bb formulas.
        assertEquals(0x04c4ff1d65d82556L, originalHash(first, true));
        assertEquals(0xad601cf3f19b21aeL, originalHash(first, false));
        assertEquals(0xd0f646e6b6a3525aL, originalHash(SITES.get(1), true));
        assertEquals(0x36e86667c759a365L, originalHash(SITES.get(1), false));
        assertEquals(0xbf793b040de80233L, originalHash(SITES.get(2), true));
        assertEquals(0x6b552b36c0ce8ee1L, originalHash(SITES.get(2), false));
    }

    private static long originalHash(Site site, boolean upper) {
        int cx = upper ? site.upperX() : site.lowerX();
        int cz = upper ? site.upperZ() : site.lowerZ();
        long hash = 1;
        for (int z = cz - 60; z < cz + 60; z++) for (int x = cx - 60; x < cx + 60; x++) {
            double distance = AlpineShallows.distance(site, upper, x, z);
            var p = AlpineShallows.sample(site, upper, x, z, distance, false);
            assertFalse(p.changed());
            assertEquals(Sediment.NATURAL, p.sediment());
            hash = 31 * hash + p.depth();
        }
        return hash;
    }

    @Test
    void shelvesStayInsideOldWaterAndLeavePlungeGrottoAndTunnelUntouched() {
        for (Site s : SITES) {
            for (boolean upper : new boolean[]{true, false}) {
                int cx = upper ? s.upperX() : s.lowerX();
                int cz = upper ? s.upperZ() : s.lowerZ();
                double radius = upper ? s.upperRadius() : s.lowerRadius();
                int water = 0, shallow = 0;
                int[] depths = new int[4];
                var stones = EnumSet.noneOf(Sediment.class);
                for (int z = cz - 60; z < cz + 60; z++) for (int x = cx - 60; x < cx + 60; x++) {
                    var p = AlpineShallows.sample(s, upper, x, z);
                    assertEquals(p.originalDepth() > 0, p.depth() > 0);
                    assertTrue(p.depth() <= p.originalDepth());
                    assertEquals(p.changed(), p.sediment() != Sediment.NATURAL);
                    if (p.depth() > 0) water++;
                    if (!p.changed()) continue;
                    assertTrue(AlpineShallows.distance(s, upper, x, z) > radius * 0.6);
                    double along = (x - s.lipX()) * s.dirX() + (z - s.lipZ()) * s.dirZ();
                    double across = Math.abs((z - s.lipZ()) * s.dirX() - (x - s.lipX()) * s.dirZ());
                    if (upper) {
                        assertTrue(along < -3);
                        assertTrue(along < -13.5 || across > s.fallHalfWidth() + 5.5);
                    } else {
                        assertTrue(along > 10);
                        double dx = x - s.lowerX(), dz = z - s.lowerZ();
                        double mouth = dx * s.caveDirX() + dz * s.caveDirZ() - (radius - 6);
                        double side = Math.abs(dz * s.caveDirX() - dx * s.caveDirZ());
                        assertTrue(mouth < -8 || side > s.caveRadius() + 14);
                    }
                    stones.add(p.sediment());
                    if (p.depth() <= 3) {
                        shallow++;
                        depths[p.depth()]++;
                    }
                }
                assertEquals(4, stones.size());
                assertTrue(depths[1] > 0 && depths[2] > 0 && depths[3] > 0);
                assertTrue(shallow > 100 && shallow < water * 0.35);
            }
        }
    }

    @Test
    void depositsAreClusteredAndProfilesRepeatInReverseChunkOrder() {
        for (Site s : SITES) for (boolean upper : new boolean[]{true, false}) {
            int x0 = ((upper ? s.upperX() : s.lowerX()) & ~15) - 64;
            int z0 = ((upper ? s.upperZ() : s.lowerZ()) & ~15) - 64;
            Profile[][] raster = new Profile[144][144];
            for (int z = 0; z < 144; z++) for (int x = 0; x < 144; x++)
                raster[z][x] = AlpineShallows.sample(s, upper, x0 + x, z0 + z);

            int pairs = 0, matching = 0, steps = 0, gentle = 0, sharedEdges = 0;
            for (int chunk = 80; chunk >= 0; chunk--) for (int i = 0; i < 256; i++) {
                int x = (chunk % 9) * 16 + i % 16;
                int z = (chunk / 9) * 16 + i / 16;
                Profile p = raster[z][x];
                assertEquals(p, AlpineShallows.sample(s, upper, x0 + x, z0 + z));
                if (!p.changed() || z == 0 || x == 0) continue;
                for (Profile q : new Profile[]{raster[z - 1][x], raster[z][x - 1]}) {
                    if (q.depth() == 0) continue;
                    steps++;
                    if (Math.abs(p.depth() - q.depth()) <= 1) gentle++;
                    if (!q.changed()) continue;
                    pairs++;
                    if (p.sediment() == q.sediment()) matching++;
                }
                if (x % 16 == 0 && raster[z][x - 1].changed()) sharedEdges++;
            }
            assertTrue(sharedEdges > 0);
            assertTrue(gentle > steps * 0.85);
            assertTrue(matching > pairs * 0.55);
        }
    }
}
