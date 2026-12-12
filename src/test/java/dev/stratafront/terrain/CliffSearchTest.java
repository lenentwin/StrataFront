package dev.stratafront.terrain;

import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class CliffSearchTest {
    @Test
    void narrowShoreMissedByOldGridCanBeFound() {
        var terrain = new TerrainEngine(-6246794624753152227L, TerrainSettings.defaults());
        int x = -27140, z = 4812;
        for (int i = -1; i <= 1; i++) for (int j = -1; j <= 1; j++) {
            var biome = terrain.sample(x + 96 * i, z + 96 * j).biome();
            assertNotEquals(BiomeKind.SEA_CLIFFS, biome);
            assertNotEquals(BiomeKind.WHITE_CLIFFS, biome);
        }
        var hit = CliffSearch.find(terrain, x, z, 96, () -> false).orElseThrow();
        assertTrue(Math.hypot(x - hit.x(), z - hit.z()) <= 96);
        assertEquals(terrain.sample(hit.x(), hit.z()).biome(), hit.biome());
        assertTrue(hit.biome() == BiomeKind.SEA_CLIFFS || hit.biome() == BiomeKind.WHITE_CLIFFS);
        System.out.println("CLIFF " + hit);
    }

    @Test
    void cancelStopsSearchBeforeMoreColumnsAreComputed() {
        var terrain = new TerrainEngine(42L, TerrainSettings.defaults());
        var checks = new AtomicInteger();
        assertTrue(CliffSearch.find(terrain, 0, 0, 13440, () -> checks.incrementAndGet() >= 4).isEmpty());
        assertEquals(4, checks.get());
    }
}
