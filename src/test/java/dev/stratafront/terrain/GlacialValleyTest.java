package dev.stratafront.terrain;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class GlacialValleyTest {
    private static final TerrainSettings ACTIVE = TerrainSettings.defaults().withOption(WorldOption.FJORD_FREQUENCY, 1);

    @Test
    void bothCoastsHaveAnUnbrokenNavigableChannelAndRisingSides() {
        checkOutlet(42L);
        checkOutlet(2236296070635946539L);
    }

    private void checkOutlet(long seed) {
        Island island = new Island(seed, 0, 0, ACTIVE);
        GlacialValley f = island.glacialValley();
        assertNotNull(f);
        assertEquals(f, new Island(seed, 0, 0, ACTIVE).glacialValley());
        var terrain = new TerrainEngine(seed, ACTIVE);
        int prevX = 0, prevZ = 0;
        int deepest = 0, steep = 0;
        for (int step = -160; step < f.length() * 2.32; step++) {
            double u = step * 0.25;
            int x = (int) Math.round((f.centerX(u) - TerrainEngine.ORIGIN_X) * ACTIVE.effectiveScale());
            int z = (int) Math.round((f.centerZ(u) - TerrainEngine.ORIGIN_Z) * ACTIVE.effectiveScale());
            if (step > -160) assertTrue(Math.max(Math.abs(prevX - x), Math.abs(prevZ - z)) <= 1);
            for (int i = -1; i <= 1; i++) for (int j = -1; j <= 1; j++) {
                var col = terrain.sample(x + i, z + j);
                assertEquals(TerrainEngine.SEA_LEVEL, col.waterLevel());
                assertTrue(col.height() <= TerrainEngine.SEA_LEVEL - 2);
                assertFalse(col.lake());
                deepest = Math.max(deepest, TerrainEngine.SEA_LEVEL - col.height());
            }
            prevX = x;
            prevZ = z;
            if (u > 0.35 * f.length() && step % 16 == 0) {
                double lateral = 1.15 * f.width();
                double left = island.height(f.centerX(u) - lateral * f.dz(), f.centerZ(u) + lateral * f.dx());
                double right = island.height(f.centerX(u) + lateral * f.dz(), f.centerZ(u) - lateral * f.dx());
                if (Math.min(left, right) > 125) steep++;
            }
        }
        assertTrue(deepest >= 40);
        assertTrue(steep > 0);
    }

    @Test
    void existingCliffsAndDryPlainsRemainIntact() {
        long seed = -6246794624753152227L;
        var baseline = new TerrainEngine(seed, TerrainSettings.defaults());
        var enabled = new TerrainEngine(seed, ACTIVE);
        for (int[] site : new int[][]{{-27178,4900},{-26177,3514},{-26533,3966},{-26645,4714}}) {
            for (int x = site[0]-48; x <= site[0]+48; x+=4)
                for (int z = site[1]-48; z <= site[1]+48; z+=4)
                    assertEquals(baseline.sample(x,z), enabled.sample(x,z));
        }
        assertNull(new Island(42,0,0,TerrainSettings.defaults()).glacialValley());
        assertNull(new Island(42,0,0,new TerrainSettings(0,0,0.55,2,0,java.util.Map.of())
            .withOption(WorldOption.FJORD_FREQUENCY,1)).glacialValley());
    }
}
