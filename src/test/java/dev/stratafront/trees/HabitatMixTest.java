package dev.stratafront.trees;

import dev.stratafront.terrain.BiomeKind;
import dev.stratafront.terrain.TerrainEngine;
import dev.stratafront.terrain.WoodlandBiomes;
import dev.stratafront.trees.ForestDecorator.Template;
import dev.stratafront.trees.TreeShapes.Site;
import dev.stratafront.trees.TreeShapes.Size;
import dev.stratafront.trees.TreeShapes.Wood;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class HabitatMixTest {
    private static final long SEED = -7282931717569368816L;

    @Test
    void wetBanksFavorAlderCoolDrainedSlopesFavorLarchAndMostTreesStay() {
        var bank = ground(BiomeKind.SHIELD, -0.18, 0.43, 0.08, 0.95, 0);
        var shore = ground(BiomeKind.SHIELD, -0.18, 0.43, 0.08, 0, 0.95);
        var valley = ground(BiomeKind.SHIELD, -0.18, 0.43, 0.08, 0, 0);
        var ridge = ground(BiomeKind.SHIELD, -0.37, 0.19, 0.22, 0, 0);
        int draws = 0, alders = 0, larches = 0;
        for (int z = -200; z < 200; z += 4) {
            for (int x = -200; x < 200; x += 4) {
                var wet = HabitatMix.weights(SEED, x, z, bank);
                var dry = HabitatMix.weights(SEED, x, z, ridge);
                assertEquals(wet, HabitatMix.weights(SEED, x, z, shore));
                assertTrue(wet.alder() > 4 * HabitatMix.weights(SEED, x, z, valley).alder());
                assertEquals(0, wet.larch());
                assertTrue(dry.larch() > 4 * dry.alder());
                if (HabitatMix.choose(SEED, x, z, bank, Wood.BIRCH) == Wood.ALDER) alders++;
                if (HabitatMix.choose(SEED, x, z, ridge, Wood.SPRUCE) == Wood.LARCH) larches++;
                draws++;
            }
        }
        assertTrue(alders > draws * 0.20 && alders < draws * 0.5);
        assertTrue(larches > draws * 0.20 && larches < draws * 0.5);
    }

    @Test
    void weightsAreBoundedAndContinuousAcrossNegativeAndPositiveChunkSeams() {
        double largest = 0, smallest = 1;
        var bank = ground(BiomeKind.FOREST, 0.10, 0.55, 0.10, 1, 0);
        for (int x = -512; x <= 512; x++) {
            double a = HabitatMix.weights(SEED, x, -16, bank).alder();
            largest = Math.max(a, largest);
            smallest = Math.min(a, smallest);
            assertTrue(Math.abs(a - HabitatMix.weights(SEED, x - 1, -16, bank).alder()) < 0.06);
            assertTrue(Math.abs(a - HabitatMix.weights(SEED, x, -17, bank).alder()) < 0.06);
            for (int i = 0; i <= 20; i++) {
                var mixed = ground(BiomeKind.TAIGA, -0.65 + i * 0.04, x / 780.0, 0.15, i / 20.0, 0);
                var w = HabitatMix.weights(SEED, x, 16, mixed);
                assertTrue(w.alder() >= 0 && w.larch() >= 0 && w.alder() + w.larch() <= 0.50);
            }
        }
        assertTrue(largest - smallest > 0.20);
    }

    @Test
    void excludedBiomesWaterAndSteepOrHighGroundAreNeverReplaced() {
        var wet = ground(BiomeKind.FOREST, 0.15, 0.48, 0.10, 0.91, 0);
        var none = new WoodlandBiomes.Weights(0, 0);
        for (var biome : new BiomeKind[]{BiomeKind.PLAINS, BiomeKind.MEADOW, BiomeKind.MANGROVE_SWAMP,
                BiomeKind.JUNGLE, BiomeKind.RIVER, BiomeKind.SNOWY_TAIGA}) {
            assertEquals(none, HabitatMix.weights(SEED, 1, 2, ground(biome, 0.15, 0.48, 0.10, 0.91, 0)));
        }
        assertEquals(none, HabitatMix.weights(SEED, 1, 2, ground(BiomeKind.FOREST, 0.15, 0.48, 0.63, 1, 0)));
        for (var c : new TerrainEngine.Column[]{
            restricted(80, 90, false, false, 0), restricted(80, 80, true, false, 0),
            restricted(80, 80, false, true, 0), restricted(80, 80, false, false, 12),
            restricted(550, 80, false, false, 0)
        }) assertEquals(none, HabitatMix.weights(SEED, 1, 2, c));
        for (var wood : Wood.values()) {
            if (wood == Wood.OAK || wood == Wood.BIRCH || wood == Wood.SPRUCE) continue;
            for (int x = 0; x < 80; x++) assertEquals(wood, HabitatMix.choose(SEED, x, 0, wet, wood));
        }
    }

    @Test
    void wholeTemplateFallbackRetainsTheOriginalAgeSiteVariantAndIndependentSilhouette() {
        for (var species : new Wood[]{Wood.ALDER, Wood.LARCH}) {
            for (Size age : Size.values()) {
                var original = new Template(Wood.BIRCH, Site.ANCIENT, age, "shield".hashCode(), 27);
                var previous = original.legacy();
                var shaped = original.silhouette(80, 320);
                var mixed = original.substitute(species, 80, 320);
                assertNotNull(mixed);
                assertEquals(new Template(species, original.site(), age, original.biome(), 27), mixed.template());
                assertArrayEquals(TreeShapes.create(species, original.site(), age, original.biome(), 27), mixed.shape());
                assertSame(mixed, original.substitute(species, 320 - mixed.height(), 320));
                assertNull(original.substitute(species, 321 - mixed.height(), 320));
                assertNull(original.substitute(Wood.BIRCH, 80, 320));
                assertArrayEquals(shaped, original.silhouette(80, 320));
                assertSame(previous, original.legacy());
            }
        }
    }

    private static TerrainEngine.Column ground(BiomeKind biome, double temp, double humidity, double slope,
                                                double river, double lake) {
        return new TerrainEngine.Column(96, TerrainEngine.NO_WATER, biome, temp, humidity, slope, river, 0, lake, false,
            0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, new TerrainEngine.UndergroundRiver(0, 0, 0, 0), false, 0, 0);
    }

    private static TerrainEngine.Column restricted(int y, int water, boolean river, boolean lake, int drop) {
        return new TerrainEngine.Column(y, water, BiomeKind.FOREST, 0.15, 0.48, 0.1, 0.91, 0, 0, lake,
            0, 0, 0, drop, 0, 0, 0, 0, 0, 0, 0, 0, new TerrainEngine.UndergroundRiver(0, 0, 0, 0), river, 0, 0);
    }
}
