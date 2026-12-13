package dev.stratafront.trees;

import dev.stratafront.terrain.BiomeKind;
import dev.stratafront.terrain.TerrainEngine;
import dev.stratafront.trees.ForestDecorator.Plant;
import dev.stratafront.trees.TreeShapes.Site;
import dev.stratafront.trees.TreeShapes.Size;
import dev.stratafront.trees.TreeShapes.Wood;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class ForestEdgePlacementTest {
    @Test
    void nonWoodlandAndSpecialHabitatsNeverRequestCrownRotation() {
        var dry = ground(TerrainEngine.NO_WATER, false, false);
        assertTrue(Plant.eligible(Wood.OAK, Site.TEMPERATE, dry, true, 0.8));
        assertTrue(Plant.eligible(Wood.DARK_OAK, Site.ANCIENT, dry, true, 0.8));
        assertFalse(Plant.eligible(Wood.OAK, Site.TEMPERATE, dry, false, 1));
        assertFalse(Plant.eligible(Wood.OAK, Site.TEMPERATE, dry, true, 0));
        assertFalse(Plant.eligible(Wood.OAK, Site.TROPICAL, dry, true, 1));
        assertFalse(Plant.eligible(Wood.OAK, Site.FLOODPLAIN, dry, true, 1));
        assertFalse(Plant.eligible(Wood.MANGROVE, Site.TEMPERATE, dry, true, 1));
        assertFalse(Plant.eligible(Wood.JUNGLE, Site.TEMPERATE, dry, true, 1));
        assertFalse(Plant.eligible(Wood.BIRCH, Site.TEMPERATE, ground(97, false, false), true, 1));
        assertFalse(Plant.eligible(Wood.BIRCH, Site.TEMPERATE, ground(96, true, false), true, 1));
        assertFalse(Plant.eligible(Wood.BIRCH, Site.TEMPERATE, ground(96, false, true), true, 1));
    }

    private static TerrainEngine.Column ground(int water, boolean river, boolean lake) {
        return new TerrainEngine.Column(96, water, BiomeKind.FOREST, 0.2, 0.3, 0, 0, 0, 0, lake,
            0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, new TerrainEngine.UndergroundRiver(0, 0, 0, 0), river, water, 0);
    }

    @Test
    void willowSnowAndDisabledPathsKeepBothOriginalRotationBits() {
        int biome = "forest".hashCode();
        var willow = TreeShapes.willow(Size.SMALL, biome, 7, TreeShapes.willowScale(1.0));
        var snow = TreeShapes.create(Wood.SPRUCE, Site.ALPINE, Size.SMALL, biome, 7);
        var ordinary = TreeShapes.create(Wood.OAK, Site.TEMPERATE, Size.MEDIUM, biome, 7);
        for (var plant : new Plant[]{new Plant(Wood.OAK, 0, willow), new Plant(Wood.SPRUCE, 0, snow),
                new Plant(Wood.OAK, 0, ordinary)}) {
            for (int i = 0; i < 256; i++) {
                long random = TreeShapes.mix(i);
                assertEquals((int) (random >>> 62), plant.rotation(random));
            }
        }
    }

    @Test
    void edgeTurnChangesOnlyOrientationOfTheSelectedTemplate() {
        int changed = 0, original = 0;
        for (int variant = 0; variant < TreeShapes.VARIANTS; variant++) {
            var shape = TreeShapes.create(Wood.POPLAR, Site.TEMPERATE, Size.MEDIUM,
                "dappled_forest".hashCode(), variant);
            var prior = shape.clone();
            var plain = new Plant(Wood.POPLAR, variant % 3, shape);
            var edge = new Plant(plain.wood(), plain.foliage(), plain.shape(), 1, 0.006, -0.003);
            for (int i = 0; i < 32; i++) {
                long random = TreeShapes.mix(i + 37L * variant);
                int rotation = edge.rotation(random);
                assertTrue(rotation >= 0 && rotation < 4);
                if (rotation == plain.rotation(random)) original++;
                else changed++;
            }
            assertSame(plain.shape(), edge.shape());
            assertEquals(plain.wood(), edge.wood());
            assertEquals(plain.foliage(), edge.foliage());
            assertArrayEquals(prior, shape);
        }
        assertTrue(changed > 0 && original > 0);
    }
}
