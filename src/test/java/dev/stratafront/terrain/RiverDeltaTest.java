package dev.stratafront.terrain;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class RiverDeltaTest {
    @Test
    void wideMouthHasAnIslandWithTwoOpenRoutesToSea() {
        var terrain = new TerrainEngine(42L, TerrainSettings.defaults());
        checkArms(terrain, 3976, 5979, -0.695, 0.719);
        checkArms(terrain, 8615, -14870, 0.699, -0.715);
    }

    private static void checkArms(TerrainEngine terrain, int x, int z, double dx, double dz) {
        int land = 0, shallow = 0;
        for (int u = -120; u <= 0; u++) {
            for (int v = -35; v <= 35; v++) {
                var c = terrain.sample(x + (int) Math.round(dx * u - dz * v), z + (int) Math.round(dz * u + dx * v));
                if (c.height() >= 63 && c.waterLevel() <= c.height()) land++;
                else if (c.waterLevel() == 63 && c.height() >= 61) shallow++;
            }
        }
        assertTrue(land > 400, "no sediment island");
        assertTrue(shallow > 60, "missing shallow banks");
        for (int side : new int[]{-1, 1}) {
            boolean river = false, ocean = false;
            for (int u = -128; u <= 45; u++) {
                for (int k = 63; k <= 67; k++) {
                    int v = k * side;
                    var c = terrain.sample(x + (int) Math.round(dx * u - dz * v), z + (int) Math.round(dz * u + dx * v));
                    assertTrue(c.waterLevel() - c.height() >= 2 && (c.river() || c.seaWater()));
                    river |= c.river();
                    ocean |= c.seaWater();
                }
            }
            assertTrue(river && ocean);
        }
    }
}
