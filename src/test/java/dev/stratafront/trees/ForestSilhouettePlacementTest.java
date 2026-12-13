package dev.stratafront.trees;

import dev.stratafront.terrain.BiomeKind;
import dev.stratafront.terrain.TerrainSettings;
import dev.stratafront.terrain.WorldOption;
import dev.stratafront.trees.ForestDecorator.Silhouette;
import dev.stratafront.trees.ForestDecorator.Template;
import dev.stratafront.trees.TreeShapes.Site;
import dev.stratafront.trees.TreeShapes.Size;
import dev.stratafront.trees.TreeShapes.Voxel;
import dev.stratafront.trees.TreeShapes.Wood;
import java.util.Arrays;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class ForestSilhouettePlacementTest {
    @Test
    void sameTemplateCanAlternateBetweenWorldsWithoutSharingCachedGeometry() {
        for (Wood wood : new Wood[]{Wood.BIRCH, Wood.SPRUCE, Wood.OAK}) {
            int biome = "forest".hashCode();
            var key = new Template(wood, Site.TEMPERATE, Size.MEDIUM_LARGE, biome, 17);
            var equivalent = new Template(wood, Site.TEMPERATE, Size.MEDIUM_LARGE, biome, 17);
            var old = key.legacy();
            var shaped = key.silhouette(64, 512);
            assertNotSame(old, shaped);
            assertSame(old, equivalent.legacy());
            assertSame(shaped, equivalent.silhouette(200, 768));
            assertArrayEquals(TreeShapes.create(wood, key.site(), key.size(), biome, 17), old);
            assertArrayEquals(TreeShapes.create(wood, key.site(), key.size(), biome, 17, false, true), shaped);
        }
    }

    @Test
    void highestBirchLeafDecidesForTheWholeTreeNotTheFirstChunkThatVisitsIt() {
        int maxY = 320;
        for (Size age : new Size[]{Size.MEDIUM, Size.MEDIUM_LARGE, Size.LARGE}) {
            for (int v = 0; v < TreeShapes.VARIANTS; v++) {
                var key = new Template(Wood.BIRCH, Site.ANCIENT, age, "old_growth_birch_forest".hashCode(), v);
                var shape = TreeShapes.create(key.wood(), key.site(), age, key.biome(), v, false, true);
                int highest = Arrays.stream(shape).mapToInt(Voxel::y).max().orElseThrow();
                int trunkY = maxY - 1 - highest;
                var old = key.legacy();
                // Visit the low-ceiling position first, then an exact fit, then low again.
                assertSame(old, key.silhouette(trunkY + 1, maxY));
                var fit = key.silhouette(trunkY, maxY);
                assertNotSame(old, fit);
                assertArrayEquals(shape, fit);
                assertSame(old, key.silhouette(trunkY + 1, maxY));
                assertSame(fit, key.silhouette(trunkY - 5, maxY));
            }
        }
    }

    @Test
    void ineligibleTreesReuseTheOriginalCache() {
        for (var key : new Template[]{
            new Template(Wood.OAK, Site.TROPICAL, Size.LARGE, 3, 5),
            new Template(Wood.BIRCH, Site.FLOODPLAIN, Size.MEDIUM, 5, 6),
            new Template(Wood.SPRUCE, Site.FLOODPLAIN, Size.MEDIUM_SMALL, 5, 7),
            new Template(Wood.OAK, Site.OPEN, Size.SMALL, 8, 8),
            new Template(Wood.CHERRY, Site.ALPINE, Size.LARGE, 11, 9)
        }) {
            assertSame(key.legacy(), key.silhouette(68, 512));
        }
    }

    @Test
    void youngUplandSpruceGetsItsOwnTaperedTemplateAndStillFallsBack() {
        for (Size age : new Size[]{Size.SMALL, Size.MEDIUM_SMALL}) {
            var key = new Template(Wood.SPRUCE, Site.TEMPERATE, age, 5, 7);
            var old = key.legacy();
            var taper = key.silhouette(68, 512);
            assertNotSame(old, taper);
            assertArrayEquals(TreeShapes.create(Wood.SPRUCE, key.site(), age, key.biome(), 7, false, true), taper);
            assertSame(taper, new Template(Wood.SPRUCE, Site.TEMPERATE, age, 5, 7).silhouette(300, 512));
            var top = Arrays.stream(taper).mapToInt(Voxel::y).max().orElseThrow();
            assertSame(old, key.silhouette(512 - top, 512));
        }
    }

    @Test
    void reachIncludesNegativeOffsetsAndLeafTipsInEitherAxis() {
        var key = new Template(Wood.OAK, Site.TEMPERATE, Size.LARGE, 0, 0);
        int limit = TreeShapes.REACH;
        assertEquals(28, limit);
        for (int sign : new int[]{-1, 1}) {
            Voxel leaf = tip(sign * limit, -sign * limit);
            var fits = Silhouette.measure(key, new Voxel[]{leaf});
            assertTrue(fits.fits(80, 90));
            assertFalse(fits.fits(81, 90));
            assertFalse(Silhouette.measure(key, new Voxel[]{leaf, tip(sign * (limit + 1), 0)}).fits(80, 90));
            assertFalse(Silhouette.measure(key, new Voxel[]{leaf, tip(0, sign * (limit + 1))}).fits(80, 90));
        }
    }

    @Test
    void onlyWildJungleWoodInTheTwoJungleBiomesUsesTheNewCache() {
        var base = TerrainSettings.defaults().withOption(WorldOption.TREE_SILHOUETTES, 0);
        var on = base.withOption(WorldOption.TREE_SILHOUETTES, 1);
        for (var habitat : BiomeKind.values()) {
            int salt = habitat.key().hashCode();
            var oak = new Template(Wood.OAK, Site.TROPICAL, Size.LARGE, salt, 11);
            assertSame(oak.legacy(), oak.wild(habitat, true, 80, 320));
            for (var size : Size.values()) {
                var key = new Template(Wood.JUNGLE, Site.TROPICAL, size, salt, 17);
                var old = key.legacy();
                assertSame(old, key.wild(habitat, base.treeSilhouettesEnabled(), 80, 320));
                var fit = key.wild(habitat, on.treeSilhouettesEnabled(), 80, 320);
                if (habitat != BiomeKind.JUNGLE && habitat != BiomeKind.BAMBOO_JUNGLE) {
                    assertSame(old, fit);
                    continue;
                }
                assertNotSame(old, fit);
                assertArrayEquals(TreeShapes.rainforest(size, salt, 17, habitat == BiomeKind.BAMBOO_JUNGLE), fit);
                int ceiling = 81 + Arrays.stream(fit).mapToInt(Voxel::y).max().orElseThrow();
                assertSame(old, key.wild(habitat, true, 81, ceiling));
                assertSame(fit, key.wild(habitat, true, 80, ceiling));
                assertSame(old, key.wild(BiomeKind.DESERT_OASIS, true, 80, 320));
                assertSame(old, key.wild(BiomeKind.TSINGY_SPIRES, true, 80, 320));
                assertSame(old, key.wild(habitat, false, 80, 320));
                assertArrayEquals(old, TreeShapes.create(Wood.JUNGLE, Site.TROPICAL, size, salt, 17, false, true));
            }
        }
    }

    private static Voxel tip(int x, int z) {
        return new Voxel(x, 9, z, TreeShapes.Material.LEAVES, (byte) 1, (byte) 0, (byte) 0);
    }
}
