package dev.stratafront.terrain;

import org.junit.jupiter.api.Test;

import static dev.stratafront.terrain.WorldOption.*;
import static org.junit.jupiter.api.Assertions.*;

final class ScenicShoulderTest {
    private static final TerrainSettings BASE = TerrainSettings.defaults().withAlgorithmVersion(TerrainSettings.V2_ALGORITHM_VERSION);
    private static final TerrainSettings ON = BASE.withOption(SCENIC_DETAIL, 1);

    @Test
    void savedControlsStayInertUntilOptInThenEachShapesTheSameMountain() {
        var original = new TerrainEngine(42, BASE);
        var legacy = new TerrainEngine(42, BASE.withOption(MASSIF_VARIATION, 1.85).withOption(SPUR_STRENGTH, 2.15));
        var zero = new TerrainEngine(42, ON.withOption(MASSIF_VARIATION, 0).withOption(SPUR_STRENGTH, 0));
        var massifs = new TerrainEngine(42, ON.withOption(SPUR_STRENGTH, 0));
        var spurs = new TerrainEngine(42, ON.withOption(MASSIF_VARIATION, 0));
        var both = new TerrainEngine(42, ON);
        int massifSites = 0, spurSites = 0, higher = 0, lower = 0;
        for (int z = -512; z < 0; z += 16) {
            for (int x = 1536; x < 2048; x += 16) {
                var old = original.sample(x, z);
                assertEquals(old, legacy.sample(x, z), "old presets did not opt in");
                assertEquals(old, zero.sample(x, z), "both controls disabled");
                int height = old.height();
                if (Math.abs(massifs.sample(x, z).height() - height) >= 2) massifSites++;
                if (Math.abs(spurs.sample(x, z).height() - height) >= 2) spurSites++;
                var now = both.sample(x, z);
                assertEquals(old.biome(), now.biome());
                int delta = now.height() - height;
                assertTrue(Math.abs(delta) <= 24);
                if (delta >= 2) higher++;
                if (delta <= -2) lower++;
            }
        }
        assertTrue(massifSites > 100, "massif variation has no regional effect: " + massifSites);
        assertTrue(spurSites > 100, "spur strength has no flank effect: " + spurSites);
        assertTrue(higher > 20 && lower > 20, "expected both shoulders and saddles: " + higher + "/" + lower);
    }

    @Test
    void maximumSettingsLeaveWaterAndBuriedRiverVaultsIntact() {
        long seed = 2026102L;
        var original = new TerrainEngine(seed, BASE);
        var scenic = new TerrainEngine(seed, ON.withOption(MASSIF_VARIATION, 2).withOption(SPUR_STRENGTH, 3));
        int streams = 0, vaults = 0, changed = 0;
        for (int z = -3600; z <= 3600; z += 32) {
            for (int x = -3600; x <= 3600; x += 32) {
                var old = original.sample(x, z);
                var now = scenic.sample(x, z);
                assertEquals(old.waterLevel(), now.waterLevel());
                assertEquals(old.underground(), now.underground());
                assertEquals(old.biome(), now.biome());
                if (old.waterLevel() != TerrainEngine.NO_WATER || old.underground().present()) {
                    assertEquals(old, now);
                    if (old.river()) streams++;
                    if (old.underground().present()) vaults++;
                }
                int delta = now.height() - old.height();
                assertTrue(Math.abs(delta) <= 24);
                if (delta != 0) changed++;
            }
        }
        assertTrue(streams > 0 && vaults > 0 && changed > 0, "coverage: " + streams + "/" + vaults + "/" + changed);
    }

    @Test
    void buriedRiverDoesNotTraceACliffAcrossTheMountainAboveIt() {
        long seed = -7282931717569368816L;
        var old = new TerrainEngine(seed, BASE);
        var scenic = new TerrainEngine(seed, ON);
        // The channel goes from no influence to a fully buried vault in one block.
        // Using the channel mask alone created a 13-block ledge between these two sites.
        assertFalse(old.sample(5068, -11008).underground().present());
        assertTrue(old.sample(5069, -11008).underground().present());
        int[] previousRow = new int[256];
        int raised = 0, protectedSites = 0;
        for (int z = -11024; z < -10992; z++) {
            int previous = 0;
            for (int x = 4940; x < 5196; x++) {
                var before = old.sample(x, z);
                var after = scenic.sample(x, z);
                if (before.underground().present()) {
                    assertEquals(before, after);
                    protectedSites++;
                }
                int delta = after.height() - before.height();
                if (delta >= 4) raised++;
                if (x > 4940) assertTrue(Math.abs(delta - previous) <= 3);
                if (z > -11024) assertTrue(Math.abs(delta - previousRow[x - 4940]) <= 3);
                previousRow[x - 4940] = previous = delta;
            }
        }
        assertTrue(raised > 0 && protectedSites > 0);
    }

    @Test
    void highShoulderIsContinuousButSeaAndLakeShelvesAreIdentical() {
        long seed = 2236296070635946539L;
        var original = new TerrainEngine(seed, BASE);
        var scenic = new TerrainEngine(seed, ON);
        for (int z = 3150; z <= 3270; z++) assertEquals(original.sample(-3235, z), scenic.sample(-3235, z));
        for (int x = -2140; x <= -2044; x++) assertEquals(original.sample(x, 2902), scenic.sample(x, 2902));

        int[] previousRow = new int[32];
        int raised = 0;
        for (int z = 1024; z < 1056; z++) {
            int previous = 0;
            for (int x = 2816; x < 2848; x++) {
                int delta = scenic.sample(x, z).height() - original.sample(x, z).height();
                if (x > 2816) assertTrue(Math.abs(delta - previous) <= 2);
                if (z > 1024) assertTrue(Math.abs(delta - previousRow[x - 2816]) <= 2);
                previousRow[x - 2816] = previous = delta;
                if (delta >= 4) raised++;
            }
        }
        assertTrue(raised >= 900, "expected a coherent 2x2-chunk shoulder, not isolated spikes");
    }
}
