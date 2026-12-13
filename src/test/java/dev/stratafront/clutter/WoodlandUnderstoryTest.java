package dev.stratafront.clutter;

import dev.stratafront.clutter.AmbientClutterDecorator.Understory;
import dev.stratafront.terrain.BiomeKind;
import dev.stratafront.terrain.TerrainEngine;
import dev.stratafront.terrain.TerrainSettings;
import dev.stratafront.terrain.WoodlandBiomes;
import dev.stratafront.terrain.WoodlandBiomes.Weights;
import dev.stratafront.terrain.WorldOption;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class WoodlandUnderstoryTest {
    private static final long SEED = -7282931717569368816L;

    @Test
    void bothHabitatsOverlapAndDisablingOneDoesNotReassignItsDraws() {
        var both = new Weights(0.25, 0.25);
        var alderOnly = new Weights(0.25, 0);
        var larchOnly = new Weights(0, 0.25);
        int[] counts = new int[Understory.values().length];
        for (int z = -64; z < 64; z++) {
            for (int x = -64; x < 64; x++) {
                var choice = Understory.pick(SEED, x, z, both);
                counts[choice.ordinal()]++;
                boolean alder = choice == Understory.FERN || choice == Understory.MOSSY_PEBBLES;
                boolean larch = choice == Understory.BERRIES || choice == Understory.PINECONES;
                assertSame(alder ? choice : Understory.KEEP, Understory.pick(SEED, x, z, alderOnly));
                assertSame(larch ? choice : Understory.KEEP, Understory.pick(SEED, x, z, larchOnly));
                assertSame(Understory.KEEP, Understory.pick(SEED, x, z, WoodlandBiomes.NONE));
            }
        }
        for (int count : counts) assertTrue(count > 1800);
        assertEquals(0.20, counts[Understory.KEEP.ordinal()] / 16384.0, 0.015);
    }

    @Test
    void influenceTapersBeforeTheDiscreteBiomeThresholdWithoutChangingExistingSelections() {
        int prior = 0;
        var last = new Understory[4096];
        for (int step = 0; step <= 10; step++) {
            int chosen = 0;
            var weights = new Weights(step * 0.05, 0);
            for (int i = 0; i < last.length; i++) {
                int x = (i & 63) - 48, z = (i >>> 6) - 32;
                var selection = Understory.pick(SEED, x, z, weights);
                if (step > 0 && last[i] != Understory.KEEP) assertSame(last[i], selection);
                last[i] = selection;
                if (selection != Understory.KEEP) chosen++;
            }
            if (step != 0) assertTrue(chosen > prior);
            assertEquals(step * 0.08, chosen / 4096.0, 0.025);
            prior = chosen;
        }
    }

    @Test
    void realShieldTransectHasBothPalettesAndSubthresholdChoicesButNoBypassOfRules() {
        var settings = TerrainSettings.defaults().withOption(WorldOption.WOODLAND_MIX, 1)
            .withOption(WorldOption.WOODLAND_BIOMES, 1);
        var on = new TerrainEngine(SEED, settings);
        var off = new TerrainEngine(SEED, settings.withOption(WorldOption.WOODLAND_BIOMES, 0));
        var zero = new TerrainSettings.BiomeRule(0, 1, 1, 0, 0);
        var noAlder = new TerrainEngine(SEED, settings.withRule(BiomeKind.ALDER_CARR, zero));
        var noLarch = new TerrainEngine(SEED, settings.withRule(BiomeKind.LARCH_WOODLAND, zero));
        int wet = 0, cool = 0, transition = 0;
        for (int z = 1120; z < 1248; z += 2) {
            for (int x = 1024; x < 1152; x += 2) {
                var col = on.sample(x, z);
                var w = on.woodlandWeights(x, z, col);
                var choice = Understory.pick(SEED, x, z, w);
                assertEquals(Understory.KEEP, Understory.pick(SEED, x, z, off.woodlandWeights(x, z, col)));
                assertEquals(0, noAlder.woodlandWeights(x, z, col).alder());
                assertEquals(0, noLarch.woodlandWeights(x, z, col).larch());
                if (choice == Understory.KEEP) continue;
                assertEquals(BiomeKind.SHIELD, col.biome());
                assertFalse(col.river() || col.lake() || col.waterfall() || col.waterLevel() > col.height());
                if (choice == Understory.FERN || choice == Understory.MOSSY_PEBBLES) wet++;
                else cool++;
                if (on.woodlandAt(x, z, col) == null) transition++;
            }
        }
        assertTrue(wet > 0 && cool > 0 && transition > 0);
    }
}
