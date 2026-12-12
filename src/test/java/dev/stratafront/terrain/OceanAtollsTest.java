package dev.stratafront.terrain;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class OceanAtollsTest {
    @Test
    void locateChecksLagoonAndReefInGeneratedTerrain() {
        for (long seed : new long[]{42L, 2236296070635946539L, -6246794624753152227L}) {
            var terrain = new TerrainEngine(seed, TerrainSettings.defaults());
            var hit = terrain.nearestAtoll(0, 0, 15360).orElseThrow();
            var lagoon = terrain.sample(hit.x(), hit.z());
            assertTrue(lagoon.seaWater());
            assertTrue(lagoon.height() <= 53);
            assertTrue(hit.rimBed() >= 55);
            assertTrue(Math.hypot(hit.x(), hit.z()) <= 15360);
            assertEquals(hit, terrain.nearestAtoll(hit.x(), hit.z(), 0).orElseThrow());
            System.out.println("REEF " + seed + " " + hit);
        }
    }

    @Test
    void disabledOceanReliefAndLandDoNotGiveFalsePositives() {
        var settings = TerrainSettings.defaults();
        assertTrue(new TerrainEngine(42, settings.withOption(WorldOption.OCEAN_RELIEF, 0))
            .nearestAtoll(0, 0, 15360).isEmpty());
        assertTrue(new TerrainEngine(42, settings).nearestAtoll(-3784, -3976, 96).isEmpty());
    }
}
