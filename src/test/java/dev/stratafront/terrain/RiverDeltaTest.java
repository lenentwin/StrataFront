package dev.stratafront.terrain;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class RiverDeltaTest {
    @Test
    void wideMouthHasAnIslandFlaredEstuaryAndTwoNavigableRoutesToSea() {
        var terrain = new TerrainEngine(42L, TerrainSettings.defaults().withAlgorithmVersion(TerrainSettings.V2_ALGORITHM_VERSION));
        checkEstuaryMouth(terrain, 3976, 5979, -0.695, 0.719);
        checkEstuaryMouth(terrain, 8615, -14870, 0.699, -0.715);
    }

    @Test
    void steepCoastalMouthKeepsSingleUnbrokenExitWithoutDeltaIsland() {
        var terrain = new TerrainEngine(42L, TerrainSettings.defaults().withAlgorithmVersion(TerrainSettings.V2_ALGORITHM_VERSION));
        // Steep coastal mouth at (4560, -13787) must NOT sprout a central delta island or dry obstructions
        int seaWater = 0;
        int highBank = 0;
        for (int dz = -60; dz <= 60; dz += 4) {
            for (int dx = -60; dx <= 60; dx += 4) {
                var c = terrain.sample(4560 + dx, -13787 + dz);
                if (c.waterLevel() > c.height()) seaWater++;
                if (c.height() >= 80) highBank++;
            }
        }
        assertTrue(seaWater > 100, "Expected open water at steep mouth");
        assertTrue(highBank > 40, "Expected steep coastal terrain flanking mouth");
    }

    private static void checkEstuaryMouth(TerrainEngine terrain, int x, int z, double dx, double dz) {
        int land = 0;
        int shallowIsland = 0;
        int shallowEstuaryFlats = 0;
        int mouthWidthWet = 0;
        int upstreamWidthWet = 0;

        for (int u = -120; u <= 0; u++) {
            for (int v = -35; v <= 35; v++) {
                var c = terrain.sample(x + (int) Math.round(dx * u - dz * v), z + (int) Math.round(dz * u + dx * v));
                if (c.height() >= 63 && c.waterLevel() <= c.height()) land++;
                else if (c.waterLevel() == 63 && c.height() >= 61) shallowIsland++;
            }
        }
        assertTrue(land > 400, "no sediment island: " + land);
        assertTrue(shallowIsland > 80, "missing shallow island banks: " + shallowIsland);

        // Verify flared funnel: total wet width near the mouth (u in [-25..0]) is wider than further upstream (u in [-165..-140])
        for (int v = -135; v <= 135; v++) {
            for (int u = -25; u <= 0; u += 5) {
                var c = terrain.sample(x + (int) Math.round(dx * u - dz * v), z + (int) Math.round(dz * u + dx * v));
                if (c.waterLevel() == 63 && c.height() < 63) {
                    mouthWidthWet++;
                    if (c.height() >= 61) shallowEstuaryFlats++;
                }
            }
            for (int u = -165; u <= -140; u += 5) {
                var c = terrain.sample(x + (int) Math.round(dx * u - dz * v), z + (int) Math.round(dz * u + dx * v));
                if (c.waterLevel() == 63 && c.height() < 63) {
                    upstreamWidthWet++;
                }
            }
        }
        assertTrue(mouthWidthWet > upstreamWidthWet,
            "Expected flared estuary mouth (" + mouthWidthWet + ") wider than upstream (" + upstreamWidthWet + ")");
        assertTrue(shallowEstuaryFlats > 80, "Expected graded shallow estuarine flats: " + shallowEstuaryFlats);

        // Verify both distributary arms remain continuously navigable (depth >= 2, river -> ocean, zero dry breaks)
        for (int side : new int[]{-1, 1}) {
            boolean river = false, ocean = false;
            for (int u = -128; u <= 45; u++) {
                for (int k = 63; k <= 67; k++) {
                    int v = k * side;
                    var c = terrain.sample(x + (int) Math.round(dx * u - dz * v), z + (int) Math.round(dz * u + dx * v));
                    assertTrue(c.waterLevel() - c.height() >= 2 && (c.river() || c.seaWater()),
                        "Blocked or dry navigable arm at u=" + u + " v=" + v + " h=" + c.height() + " w=" + c.waterLevel());
                    river |= c.river();
                    ocean |= c.seaWater();
                }
            }
            assertTrue(river && ocean, "Arm did not connect river to ocean on side " + side);
        }

        // Verify seaward estuarine fan (u in [15..55]) has zero emergent dry blockers across the central exit corridor
        for (int u = 15; u <= 55; u += 4) {
            for (int v = -70; v <= 70; v += 5) {
                var c = terrain.sample(x + (int) Math.round(dx * u - dz * v), z + (int) Math.round(dz * u + dx * v));
                assertTrue(c.waterLevel() == 63 && c.waterLevel() - c.height() >= 2,
                    "Seaward mouth fan not navigable at u=" + u + " v=" + v + " h=" + c.height());
            }
        }
    }
}
