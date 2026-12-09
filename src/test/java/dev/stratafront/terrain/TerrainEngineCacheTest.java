package dev.stratafront.terrain;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class TerrainEngineCacheTest {
    @Test
    void columnCacheMatchesUncachedComputationIncludingEviction() {
        TerrainEngine engine = new TerrainEngine(123456789L, TerrainSettings.defaults());

        for (int z = -20; z < 20; z += 5) {
            for (int x = -20; x < 20; x += 5) {
                TerrainEngine.Column first = engine.sample(x, z);
                TerrainEngine.Column second = engine.sample(x, z);
                TerrainEngine.Column direct = engine.computeColumn(x, z);
                assertSame(first, second, "Expected cache hit for (" + x + ", " + z + ")");
                assertEquals(direct, first, "Cached column must equal direct computation");
            }
        }

        // Force cache slot collision (+64 on X and Z maps to same slot) and verify correctness.
        TerrainEngine.Column a = engine.sample(10, 10);
        TerrainEngine.Column b = engine.sample(74, 74);
        assertEquals(engine.computeColumn(74, 74), b);
        assertEquals(a, engine.sample(10, 10));
    }

    @Test
    void tectonicCavesRespectEnabledFlagAndMegacavernBounds() {
        CaveSettings disabled = new CaveSettings(
            false, CaveSettings.DEFAULTS.faultSpacing(), CaveSettings.DEFAULTS.faultWidth(),
            CaveSettings.DEFAULTS.dip(), CaveSettings.DEFAULTS.hallSize(), CaveSettings.DEFAULTS.cover(),
            CaveSettings.DEFAULTS.waterBuffer(), CaveSettings.DEFAULTS.megacaverns(),
            CaveSettings.DEFAULTS.entrances(), CaveSettings.DEFAULTS.zones(),
            CaveSettings.DEFAULTS.faultEndTaper(), CaveSettings.DEFAULTS.waves());

        TerrainEngine engine = new TerrainEngine(42L, TerrainSettings.defaults().withCaves(disabled));
        TerrainEngine.Column surface = engine.sample(0, 0);
        TectonicCaveGenerator.Column cave = engine.caves().sample(0, 0, surface);
        assertEquals(0, cave.faults().length);
        assertNull(cave.chamber());

        WorldBounds standard = TerrainEngine.DEFAULT_BOUNDS;
        WorldBounds deep = new WorldBounds(-512, 2032, 63);
        assertFalse(CaveSettings.DEFAULTS.megacaverns().active(standard));
        assertTrue(CaveSettings.DEFAULTS.megacaverns().active(deep));
    }
}
