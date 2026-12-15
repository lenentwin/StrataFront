package dev.stratafront.terrain;

import java.util.ArrayDeque;
import java.util.HashSet;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class RiverOxbowTest {
    private static final long SECOND = 2236296070635946539L;
    private static final TerrainSettings V1 = TerrainSettings.defaults()
        .withAlgorithmVersion(TerrainSettings.V1_ALGORITHM_VERSION);

    @Test
    void abandonedChannelsAreEnclosedAndSeparateFromTheActiveRiver() {
        checkBasin(42, 3706, 28431, 72);
        checkBasin(SECOND, -32148, -13390, 83);
    }

    private static void checkBasin(long seed, int x, int z, int level) {
        var terrain = new TerrainEngine(seed, V1);
        var wet = new HashSet<Integer>();
        int river = 0, shelf = 0, maxDepth = 0;
        for (int dz = -120; dz <= 120; dz++) {
            for (int dx = -120; dx <= 120; dx++) {
                var c = terrain.sample(x + dx, z + dz);
                if (c.river()) river++;
                if (!c.lake()) {
                    if (c.lakeShoreline() > 0.6 && c.height() >= level && c.height() <= level + 2) shelf++;
                    continue;
                }
                assertEquals(level, c.waterLevel());
                assertTrue(c.height() < level);
                assertFalse(c.underground().present() || c.river());
                maxDepth = Math.max(maxDepth, level - c.height());
                wet.add(dx + 512 * dz);
                for (int dir = 0; dir < 4; dir++) {
                    var n = terrain.sample(x + dx + (dir == 0 ? 1 : dir == 1 ? -1 : 0),
                        z + dz + (dir == 2 ? 1 : dir == 3 ? -1 : 0));
                    assertFalse(n.river(), "active channel and old channel must be separated");
                    assertTrue(n.height() >= level || n.lake() && n.waterLevel() == level, "uncontained water");
                }
            }
        }
        assertTrue(wet.size() > 400 && shelf > 100 && river > 100);
        assertTrue(maxDepth >= 2 && maxDepth <= 4);
        var queue = new ArrayDeque<Integer>();
        queue.add(wet.iterator().next());
        while (!queue.isEmpty()) {
            int point = queue.removeFirst();
            if (!wet.remove(point)) continue;
            queue.add(point - 1);
            queue.add(point + 1);
            queue.add(point - 512);
            queue.add(point + 512);
        }
        assertTrue(wet.isEmpty(), "no detached puddles");
    }

    @Test
    void surveyUsesFlowAndProtectsSteepTerrain() {
        var settings = V1;
        var island = new Island(42, 0, 1, settings);
        var sites = new Drainage(island, settings).oxbows();
        assertTrue(sites.size() >= 2);
        for (int i = 0; i < sites.size(); i++) {
            var a = sites.get(i);
            for (int j = 0; j < i; j++) {
                var b = sites.get(j);
                assertTrue(Math.hypot(a.x() - b.x(), a.z() - b.z()) * a.scale() >= 360);
            }
        }
        assertEquals(sites, new Drainage(island, settings).oxbows());
        assertTrue(new Drainage(island, settings.withOption(WorldOption.RIVER_FLOODPLAIN, 0)).oxbows().isEmpty());
    }

    @Test
    void canyonControlsPreserveExistingTerrainAndWater() {
        // Hash height, fluid level and type on the original 160x160 beta.21 controls.
        // The second canyon already contained a natural lake (119 columns).
        var first = new TerrainEngine(42, V1);
        var second = new TerrainEngine(SECOND, V1);
        assertEquals(0xfc78c2ea, fingerprint(first, -1380, -33018));
        assertEquals(0xc11e4df0, fingerprint(first, 26027, 23543));
        assertEquals(0xe784f36f, fingerprint(second, 37108, 30488));
        assertEquals(0xcd693687, fingerprint(second, 8706, -40091));
    }

    private static int fingerprint(TerrainEngine terrain, int x, int z) {
        int hash = 1;
        for (int dz = -80; dz < 80; dz++) for (int dx = -80; dx < 80; dx++) {
            var c = terrain.sample(x + dx, z + dz);
            hash = 31 * hash + c.height();
            hash = 31 * hash + c.waterLevel();
            hash = 31 * hash + (c.lake() ? 1 : c.river() ? 2 : 0);
        }
        return hash;
    }
}
