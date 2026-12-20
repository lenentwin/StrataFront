package dev.stratafront.terrain;

import org.junit.jupiter.api.Test;

import static dev.stratafront.terrain.BiomeKind.*;
import static dev.stratafront.terrain.WorldOption.*;
import static org.junit.jupiter.api.Assertions.*;

final class WoodlandBiomesTest {
    private static final long SEED = -7282931717569368816L;
    private static final TerrainSettings MIX = TerrainSettings.defaults().withAlgorithmVersion(TerrainSettings.V2_ALGORITHM_VERSION).withOption(WOODLAND_MIX, 1);
    private static final TerrainSettings ON = MIX.withOption(WOODLAND_BIOMES, 1);
    private static final TerrainSettings.BiomeRule ZERO = new TerrainSettings.BiomeRule(0, 1, 1, 0, 0);

    @Test
    void bothCoresAppearAtRealMixedWoodSitesWithoutChangingAnyPhysicalColumn() {
        var old = new TerrainEngine(SEED, MIX);
        var terrain = new TerrainEngine(SEED, ON);
        int alders = 0, larches = 0, transition = 0;
        for (int z = 1120; z < 1248; z += 4) {
            for (int x = 1024; x < 1152; x += 4) {
                var physical = old.sample(x, z);
                assertEquals(physical, terrain.sample(x, z));
                assertSame(physical.biome(), old.surfaceBiome(x, z, physical));
                assertFalse(WoodlandBiomes.isWoodland(physical.biome()));
                var id = terrain.surfaceBiome(x, z);
                if (id == ALDER_CARR) alders++;
                if (id == LARCH_WOODLAND) larches++;
                if (id == SHIELD) transition++;
                if (id != physical.biome()) assertSame(SHIELD, physical.biome());
            }
        }
        // Coherent populations, not a few isolated hits or a wholesale replacement.
        assertTrue(alders > 300 && larches > 80 && transition > 280);
        assertSame(ALDER_CARR, terrain.woodlandAt(1079, 1199));
        assertSame(LARCH_WOODLAND, terrain.woodlandAt(1082, 1149));
        assertSame(ALDER_CARR, terrain.surfaceBiome(1080, 1200));
        assertSame(LARCH_WOODLAND, terrain.surfaceBiome(1080, 1148));
    }

    @Test
    void gatesSuppressTheIdAndItsFringeButNotTheHistoricalTreeDraw() {
        var original = new TerrainEngine(SEED, MIX);
        var bank = original.sample(1080, 1200);
        var slope = original.sample(1080, 1148);
        var raw = WoodlandBiomes.weights(SEED, 1080, 1200, bank);
        assertEquals(0.2971592985191303, raw.alder(), 1e-12);
        assertEquals(0.32852056358962833, WoodlandBiomes.weights(SEED, 1080, 1148, slope).larch(), 1e-12);
        for (var settings : new TerrainSettings[]{MIX, ON.withOption(WOODLAND_MIX, 0),
                ON.withRule(SHIELD, ZERO), ON.withRule(ALDER_CARR, ZERO).withRule(LARCH_WOODLAND, ZERO)}) {
            var disabled = new TerrainEngine(SEED, settings);
            assertNull(disabled.woodlandAt(1080, 1200, bank));
            assertNull(disabled.woodlandAt(1080, 1148, slope));
            assertSame(WoodlandBiomes.NONE, disabled.woodlandWeights(1080, 1200, bank));
            assertSame(SHIELD, disabled.surfaceBiome(1080, 1148, slope));
        }
        var noAlder = new TerrainEngine(SEED, ON.withRule(ALDER_CARR, ZERO));
        assertSame(SHIELD, noAlder.surfaceBiome(1080, 1200, bank));
        assertEquals(0, noAlder.woodlandWeights(1080, 1148, slope).alder());
        assertSame(LARCH_WOODLAND, noAlder.surfaceBiome(1080, 1148, slope));
        var noLarch = new TerrainEngine(SEED, ON.withRule(LARCH_WOODLAND, ZERO));
        assertSame(SHIELD, noLarch.surfaceBiome(1080, 1148, slope));
        assertEquals(0, noLarch.woodlandWeights(1080, 1148, slope).larch());
        assertSame(ALDER_CARR, noLarch.surfaceBiome(1080, 1200, bank));
        assertEquals(raw, noLarch.woodlandWeights(1080, 1200, bank));
    }

    @Test
    void aNegativeQuartAnchorStaysStableAndTheUndergroundInputRemainsShield() {
        long seed = -6246794624753152227L;
        var terrain = new TerrainEngine(seed, ON.withOption(VERTICAL_BIOMES, 1));
        var vertical = VerticalBiomes.sample(terrain, seed, -4240, -4212);
        assertSame(SHIELD, vertical.surface().biome());
        assertSame(LARCH_WOODLAND, terrain.surfaceBiome(-4240, -4212, vertical.surface()));
        assertSame(SHIELD, terrain.sample(-4240, -4212).biome());
        assertNull(WoodlandBiomes.core(new WoodlandBiomes.Weights(0.23999, 0.21)));
        assertSame(ALDER_CARR, WoodlandBiomes.core(new WoodlandBiomes.Weights(0.24, 0.21)));
    }
}
