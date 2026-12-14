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
        assertEquals(882, plan.size());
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
}
