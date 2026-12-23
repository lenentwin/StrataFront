package dev.stratafront.terrain;

import java.util.Arrays;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

import static dev.stratafront.terrain.MountainWaterfalls.Site;
import static dev.stratafront.terrain.WaterfallStrata.Rock;
import static org.junit.jupiter.api.Assertions.*;

final class WaterfallStrataTest {
    @Test
    void cliffSectionsAreCoherentWithoutTheOldEveryFourthBlockBeat() {
        var terrain = new TerrainEngine(42L, TerrainSettings.defaults());
        int checked = 0;
        for (int gz = -12; gz <= 12 && checked < 3; gz++) {
            for (int gx = -12; gx <= 12 && checked < 3; gx++) {
                var site = MountainWaterfalls.siteAtCell(terrain, 42L, gx, gz);
                if (site == null) continue;
                checkSection(site);
                checked++;
            }
        }
        assertEquals(3, checked, "Expected >= 3 valid waterfall sites across [-12..12] on seed 42");
    }

    // Sample a continuous material section, not a reconstruction of block exposure or cave carving.
    private static void checkSection(Site site) {
        int[] counts = new int[Rock.values().length];
        int pairs = 0, same = 0, observations = 0, lag3 = 0, lag4 = 0, lag5 = 0;
        var previous = crossSection(site, -65);
        for (int across = -64; across < 64; across++) {
            var column = crossSection(site, across);
            for (int y = site.lowerWaterY() + 1; y <= site.upperWaterY(); y++) {
                Rock rock = column.at(y);
                counts[rock.ordinal()]++;
                if (rock == Rock.MOSSY_COBBLE) assertTrue(y <= site.lowerWaterY() + 16);
                if (rock == previous.at(y)) same++;
                pairs++;
                // All three lags use exactly the same origins.
                if (y + 5 > site.upperWaterY()) continue;
                observations++;
                if (rock == column.at(y + 3)) lag3++;
                if (rock == column.at(y + 4)) lag4++;
                if (rock == column.at(y + 5)) lag5++;
            }
            previous = column;
        }
        double excess = (lag4 - 0.5 * (lag3 + lag5)) / observations;
        assertTrue(Math.abs(excess) < 0.05, "Four-block lag excess: " + excess);
        assertTrue(same > pairs * 0.84 && same < pairs * 0.995, "Expected sloping but continuous beds");
        for (var host : new Rock[]{Rock.STONE, Rock.ANDESITE, Rock.TUFF}) {
            assertTrue(counts[host.ordinal()] > pairs / 10, Arrays.toString(counts));
        }
        assertTrue(counts[Rock.COBBLESTONE.ordinal()] > 0);
        assertTrue(counts[Rock.MOSSY_COBBLE.ordinal()] > 0);
    }

    @Test
    void bedsDipAcrossTheFaceRatherThanFormingFlatHorizontalShelves() {
        var site = example(42);
        var left = crossSection(site, -44);
        var right = crossSection(site, 44);
        int best = 0, bestShift = 0;
        for (int shift = -32; shift <= 32; shift++) {
            int matches = 0;
            for (int y = 110; y < 310; y++) {
                if (left.at(y) == right.at(y + shift)) matches++;
            }
            if (matches > best) {
                best = matches;
                bestShift = shift;
            }
        }
        assertTrue(best > 130 && Math.abs(bestShift) >= 5, "Best shift " + bestShift + " matches " + best);
    }

    @Test
    void seedChangesTheSectionButNegativeCoordinatesAndVisitOrderDoNot() {
        var site = example(925);
        var other = example(926);
        Rock[] ordered = IntStream.range(0, 2048).mapToObj(i -> probe(site, i)).toArray(Rock[]::new);
        Rock[] reversed = new Rock[ordered.length];
        IntStream.range(0, ordered.length).parallel().forEach(i -> {
            int j = ordered.length - 1 - i;
            reversed[j] = probe(site, j);
        });
        assertArrayEquals(ordered, reversed);
        long changed = IntStream.range(0, ordered.length).filter(i -> ordered[i] != probe(other, i)).count();
        assertTrue(changed > ordered.length / 4);
    }

    private static Rock probe(Site site, int i) {
        int x = -48 + (i & 31);
        int z = -272 + ((i >> 5) & 31);
        return WaterfallStrata.sample(site, x, z).at(125 + (i * 181) % 192);
    }

    private static WaterfallStrata.Column crossSection(Site site, int across) {
        return WaterfallStrata.sample(site, (int) Math.round(site.lipX() - across * site.dirZ()),
            (int) Math.round(site.lipZ() + across * site.dirX()));
    }

    private static Site example(long bits) {
        return new Site(-32, -288, 362, 29, 0, 1, -32, -256, 4,
            -32, -224, 70, 37, 292, -1, 0, 70, 7, .2, -162, 98, -418, -94, bits);
    }
}
