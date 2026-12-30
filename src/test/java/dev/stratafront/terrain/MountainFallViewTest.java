package dev.stratafront.terrain;

import dev.stratafront.terrain.MountainFallView.Status;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

import static dev.stratafront.terrain.MountainFallView.Cell.*;
import static org.junit.jupiter.api.Assertions.*;

final class MountainFallViewTest {
    private static final MountainWaterfalls.Site SITE = findDefaultSite();

    private static MountainWaterfalls.Site findDefaultSite() {
        TerrainEngine engine = new TerrainEngine(42L, TerrainSettings.defaults());
        for (int r = 0; r <= 6; r++) {
            for (int gz = -r; gz <= r; gz++) {
                for (int gx = -r; gx <= r; gx++) {
                    if (Math.max(Math.abs(gx), Math.abs(gz)) != r) continue;
                    MountainWaterfalls.Site site = MountainWaterfalls.siteAtCell(engine, 42L, gx, gz);
                    if (site != null) {
                        return site;
                    }
                }
            }
        }
        throw new IllegalStateException("No MountainWaterfalls site found near origin on seed 42L");
    }

    @Test
    void boundedDistinctCandidatesFollowTheWarpedShore() {
        var points = MountainFallView.candidates(SITE);
        assertEquals(points, MountainFallView.candidates(SITE));
        assertTrue(points.size() >= 2 && points.size() <= 14);
        assertEquals(points.size(), points.stream().distinct().count());
        for (var point : points) {
            double offset = AlpineShallows.distance(SITE, false, point.x(), point.z()) - SITE.lowerRadius();
            assertTrue(offset > 0.75 && offset < 7.5);
            assertTrue((point.x() - SITE.lowerX()) * SITE.dirX() + (point.z() - SITE.lowerZ()) * SITE.dirZ() > 0);
        }
    }

    @Test
    void unloadedColumnsGiveOnlyThePlannedLakeCenter() {
        var calls = new AtomicInteger();
        var result = MountainFallView.lower(SITE, (x, y, z) -> {
            calls.incrementAndGet();
            return UNKNOWN;
        });
        assertEquals(MountainFallView.candidates(SITE).size(), calls.get());
        assertEquals(Status.UNLOADED, result.status());
        assertEquals(SITE.lowerX(), result.x());
        assertEquals(SITE.lowerZ(), result.z());
        assertTrue(result.feetY().isEmpty());
    }

    @Test
    void noSuggestedHeightWithoutProvenSupportAndTwoClearCells() {
        int water = SITE.lowerWaterY();
        for (var probe : new MountainFallView.Probe[]{
                (x, y, z) -> AIR,
                (x, y, z) -> y == water + 13 ? FLOOR : AIR,
                (x, y, z) -> y == water + 4 ? FLOOR : y == water + 6 ? BLOCKED : AIR,
                (x, y, z) -> y == water + 4 ? FLOOR : y == water + 5 ? BLOCKED : AIR}) {
            var calls = new AtomicInteger();
            var result = MountainFallView.lower(SITE, (x, y, z) -> {
                assertTrue(y > water && y <= water + 14);
                calls.incrementAndGet();
                return probe.at(x, y, z);
            });
            assertTrue(calls.get() <= 14 * 14);
            assertEquals(Status.OBSTRUCTED, result.status());
            assertTrue(result.feetY().isEmpty());
            assertEquals(SITE.lowerX(), result.x());
            assertEquals(SITE.lowerZ(), result.z());
        }
    }

    @Test
    void aDryTwoBlockPocketBelowAnOverhangIsNotAnExposedShore() {
        int floor = SITE.lowerWaterY() + 4;
        var result = MountainFallView.lower(SITE, (x, y, z) ->
            y >= floor + 3 || y == floor ? FLOOR : AIR);
        assertEquals(Status.OBSTRUCTED, result.status());
        assertTrue(result.feetY().isEmpty());
        assertEquals(SITE.lowerX(), result.x());
        assertEquals(SITE.lowerZ(), result.z());
    }

    @Test
    void aVerifiedSecondColumnIsUsableEvenIfTheFirstIsUnloaded() {
        var point = MountainFallView.candidates(SITE).get(1);
        int floor = SITE.lowerWaterY() + 3;
        var result = MountainFallView.lower(SITE, (x, y, z) -> {
            if (point.x() != x || point.z() != z) return UNKNOWN;
            return y == floor ? FLOOR : AIR;
        });
        assertEquals(Status.READY, result.status());
        assertEquals(point.x(), result.x());
        assertEquals(point.z(), result.z());
        assertEquals(floor + 1, result.feetY().orElseThrow());
    }
}
