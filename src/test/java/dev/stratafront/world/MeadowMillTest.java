package dev.stratafront.world;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.HashSet;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

final class MeadowMillTest {
    @Test void signedGridHasOneInteriorCandidateAndStableTurns() {
        var turns = new HashSet<Integer>();
        for (int i = -10; i <= 10; i++) for (int j = -10; j <= 10; j++) {
            int count = 0;
            for (int u = 0; u < 6; u++) for (int v = 0; v < 6; v++) {
                int turn = MeadowMill.rotation(42, 6 * i + u, 6 * j + v);
                if (turn < 0) continue;
                assertTrue(u >= 1 && u <= 4 && v >= 1 && v <= 4);
                turns.add(turn);
                count++;
            }
            assertEquals(1, count);
        }
        assertEquals(4, turns.size());
        assertEquals(0, MeadowMill.rotation(42, -464, -389));
        assertEquals(1, MeadowMill.rotation(42, -431, -332));
    }

    private record Point(int x, int y, int z) {}

    @Test void planFitsWriteWindowAndProtectsIrrigation() throws Exception {
        var plan = new HashMap<Point, String>();
        try (var in = new BufferedReader(new InputStreamReader(
                getClass().getResourceAsStream("/stratafront_wgo/mill12.txt"), StandardCharsets.UTF_8))) {
            for (String line : in.lines().toList()) {
                var parts = line.split(" ");
                var p = new Point(Integer.parseInt(parts[0]), Integer.parseInt(parts[1]), Integer.parseInt(parts[2]));
                assertTrue(Math.abs(p.x) <= 12 && Math.abs(p.z) <= 12 && p.y >= -2 && p.y <= MeadowMill.TOP);
                assertNull(plan.put(p, parts[3]), line);
            }
        }
        assertEquals(894, plan.size());
        // A level side path from the landing to the outdoor barrel, including headroom.
        for (int x = -5; x <= -2; x++) {
            assertEquals("support", plan.get(new Point(x, -1, -2)));
            assertEquals("air", plan.get(new Point(x, 0, -2)));
            assertEquals("air", plan.get(new Point(x, 1, -2)));
        }
        assertEquals(1, plan.values().stream().filter("water"::equals).count());
        assertEquals("water", plan.get(new Point(7, -1, 3)));
        for (var p : new Point[]{new Point(7,-2,3), new Point(6,-1,3), new Point(8,-1,3),
                                 new Point(7,-1,2), new Point(7,-1,4)}) {
            assertEquals("support", plan.get(p));
        }
        int plots = 0, crops = 0;
        for (var entry : plan.entrySet()) {
            Point p = entry.getKey();
            if (entry.getValue().startsWith("minecraft:wheat[")) {
                assertEquals("minecraft:farmland[moisture=7]", plan.get(new Point(p.x, p.y - 1, p.z)));
                crops++;
            } else if (entry.getValue().startsWith("minecraft:farmland[")) {
                assertTrue(Math.abs(p.x - 7) <= 4 && Math.abs(p.z - 3) <= 4 && p.y == -1);
                plots++;
            }
        }
        assertEquals(34, plots);
        assertEquals(17, crops);
    }
    @Test void stonePlanHasClearEntryAndContainedSource() throws Exception {
        var plan = new HashMap<Point, String>();
        try (var in = new BufferedReader(new InputStreamReader(
                getClass().getResourceAsStream("/stratafront_wgo/mill13.txt"), StandardCharsets.UTF_8))) {
            for (String line : in.lines().toList()) {
                var parts = line.split(" ");
                var point = new Point(Integer.parseInt(parts[0]), Integer.parseInt(parts[1]), Integer.parseInt(parts[2]));
                assertTrue(Math.abs(point.x) <= 14 && Math.abs(point.z) <= 14);
                assertTrue(point.y >= -2 && point.y <= MeadowMill.TOP);
                assertNull(plan.put(point, parts[3]), line);
            }
        }
        assertEquals(1, plan.values().stream().filter("water"::equals).count());
        assertEquals("water", plan.get(new Point(5, -1, 4)));
        for (var point : new Point[]{new Point(5,-2,4), new Point(4,-1,4), new Point(6,-1,4),
                                     new Point(5,-1,3), new Point(5,-1,5)}) {
            assertEquals("support", plan.get(point));
        }
        for (int z = -14; z < -1; z++) for (int y = 0; y <= 1; y++) {
            assertEquals("air", plan.get(new Point(-7, y, z)));
        }
        assertTrue(plan.get(new Point(-7, 0, -1)).startsWith("minecraft:spruce_door"));
        assertTrue(plan.get(new Point(-7, 7, -3)).startsWith("minecraft:dark_oak_log"));
        int crops = 0, plots = 0;
        for (var entry : plan.entrySet()) {
            Point at = entry.getKey();
            if (entry.getValue().startsWith("minecraft:wheat[")) {
                assertEquals("minecraft:farmland[moisture=7]", plan.get(new Point(at.x, at.y - 1, at.z)));
                crops++;
            } else if (entry.getValue().startsWith("minecraft:farmland[")) {
                assertTrue(Math.abs(at.x - 5) <= 4 && Math.abs(at.z - 4) <= 4 && at.y == -1);
                plots++;
            }
        }
        assertEquals(54, plots);
        assertEquals(49, crops);
    }

    @Test void everyChunkInCellAgreesOnOneCandidate() {
        for (long seed : new long[]{42L, -1L, Long.MAX_VALUE}) {
            for (int i = -10; i <= 10; i++) {
                var expected = MeadowMill.candidate(seed, i * 6, -6);
                for (int u = 0; u < 6; u++) for (int v = 0; v < 6; v++) {
                    assertEquals(expected, MeadowMill.candidate(seed, i * 6 + u, -6 + v));
                }
            }
        }
    }
}
