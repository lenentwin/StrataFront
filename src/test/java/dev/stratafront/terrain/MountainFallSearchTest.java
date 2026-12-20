package dev.stratafront.terrain;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

import static dev.stratafront.terrain.MountainFallSearch.RADIUS;
import static dev.stratafront.terrain.MountainWaterfalls.CELL;
import static dev.stratafront.terrain.MountainWaterfalls.Site;
import static org.junit.jupiter.api.Assertions.*;

final class MountainFallSearchTest {
    private static final long SEED = 42L;

    @Test
    void matchesFullSquareIncludingAnExtraRingAtGridEdgesAndFarFromSpawn() {
        var terrain = new TerrainEngine(SEED, TerrainSettings.defaults().withAlgorithmVersion(TerrainSettings.V2_ALGORITHM_VERSION));
        assertEquals(8064, RADIUS);
        checkNearest(terrain, -1, 447, 1629, 691, -142);
        // The first occupied ring gives (1295,-1452) even with the correct cell size.
        checkNearest(terrain, -2240, 784, 1629, 691, -142);
        // The old divisor 384 moved the search center by twenty cells on each axis.
        checkNearest(terrain, 53760, -53760, 55906, 365, -60270);
    }

    private static void checkNearest(TerrainEngine terrain, int x, int z, int expectedX, int expectedY, int expectedZ) {
        var found = MountainFallSearch.find(terrain, SEED, x, z, RADIUS, () -> false).orElseThrow();
        assertEquals(expectedX, found.upperX());
        assertEquals(expectedY, found.upperWaterY());
        assertEquals(expectedZ, found.upperZ());

        var reference = new ArrayList<Site>();
        int gx = Math.floorDiv(x, CELL), gz = Math.floorDiv(z, CELL);
        for (int j = gz - 19; j <= gz + 19; j++) {
            for (int i = gx - 19; i <= gx + 19; i++) {
                var site = MountainWaterfalls.siteAtCell(terrain, SEED, i, j);
                if (site == null) continue;
                assertEquals(i, Math.floorDiv(site.upperX(), CELL));
                assertEquals(j, Math.floorDiv(site.upperZ(), CELL));
                if (Math.hypot(site.upperX() - x, site.upperZ() - z) <= RADIUS) reference.add(site);
            }
        }
        var order = Comparator.comparingDouble((Site s) -> Math.hypot(s.upperX() - x, s.upperZ() - z))
            .thenComparingInt(Site::upperX).thenComparingInt(Site::upperZ);
        assertEquals(reference.stream().min(order).orElseThrow(), found);
    }

    @Test
    void exactAnchorStopsAfterOneCandidateIncludingNegativeBlockCoordinates() {
        var calls = new AtomicInteger();
        var hit = MountainFallSearch.find(-1, 447, RADIUS, () -> false, (gx, gz) -> {
            calls.incrementAndGet();
            assertEquals(-1, gx);
            assertEquals(0, gz);
            return anchor(-1, 447);
        });
        assertTrue(hit.isPresent());
        assertEquals(1, calls.get());
    }

    @Test
    void circleIncludesBoundaryButNotNextBlockOrSquareCorners() {
        var edge = anchor(-RADIUS, 0);
        var hit = MountainFallSearch.find(0, 0, RADIUS, () -> false,
            (gx, gz) -> gx == -18 && gz == 0 ? edge : null);
        assertEquals(edge, hit.orElseThrow());
        assertTrue(MountainFallSearch.find(0, 0, RADIUS, () -> false,
            (gx, gz) -> gx == 18 && gz == 0 ? anchor(RADIUS, 1) : null).isEmpty());
        assertTrue(MountainFallSearch.find(0, 0, 0, () -> false, (gx, gz) -> null).isEmpty());
    }

    @Test
    void equalBoundCellsStillCompeteAndTiesPreferLowerXThenLowerZ() {
        // The containing cell is sampled first, the adjacent cell's bound equals its exact distance.
        var left = MountainFallSearch.find(100, 100, 101, () -> false,
            (gx, gz) -> gz != 0 ? null : anchor(gx == 0 ? 201 : -1, 100));
        assertEquals(-1, left.orElseThrow().upperX());
        var north = MountainFallSearch.find(100, 100, 101, () -> false,
            (gx, gz) -> gx != 0 ? null : anchor(100, gz == 0 ? 201 : -1));
        assertEquals(-1, north.orElseThrow().upperZ());
    }

    @Test
    void cancellationAvoidsLookupsAndDiscardsPartialHits() {
        var calls = new AtomicInteger();
        assertTrue(MountainFallSearch.find(0, 0, RADIUS, () -> true,
            (gx, gz) -> fail("Must not sample cancelled searches")).isEmpty());
        var partial = MountainFallSearch.find(0, 0, RADIUS, () -> calls.get() > 0, (gx, gz) -> {
            calls.incrementAndGet();
            return anchor(120, 120);
        });
        assertTrue(partial.isEmpty());
        assertEquals(1, calls.get());
    }

    // Only the upper anchor is relevant to the locator; actual terrain plans are exercised above.
    private static Site anchor(int x, int z) {
        return new Site(x, z, 500, 30, 1, 0, x + 33, z, 4, x + 70, z, 400, 40, 100,
            -1, 0, 70, 7, .2, x - 120, x + 130, z - 120, z + 120, 0);
    }
}
