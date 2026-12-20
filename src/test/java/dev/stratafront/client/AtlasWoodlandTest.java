package dev.stratafront.client;

import dev.stratafront.terrain.BiomeKind;
import dev.stratafront.terrain.TerrainEngine;
import dev.stratafront.terrain.TerrainSettings;
import java.util.EnumSet;
import org.junit.jupiter.api.Test;

import static dev.stratafront.terrain.BiomeKind.*;
import static org.junit.jupiter.api.Assertions.*;

final class AtlasWoodlandTest {
    private static final long SEED = -7282931717569368816L;
    private static final int W = 49, H = 113;
    private static final TerrainSettings MIX = AtlasParameter.WOODLAND_MIX.write(
        TerrainSettings.defaults().withAlgorithmVersion(TerrainSettings.V2_ALGORITHM_VERSION), null, 1);
    private static final TerrainSettings BOTH = AtlasParameter.WOODLAND_BIOMES.write(MIX, null, 1);

    @Test
    void searchableToggleIsSeparateFromTreeMixAndOnlyLocalWeightIsEditable() {
        var toggle = AtlasParameter.WOODLAND_BIOMES;
        assertTrue(toggle.isToggle());
        assertTrue(AtlasParameter.Tab.FORESTS.parameters().contains(toggle));
        for (String query : new String[]{"Лесные биомы Щита", "Ольшаники и лиственничные леса", "Alder carrs and larch woods", "Shield woodland biomes", "woodland_biomes"}) {
            assertEquals(toggle, AtlasParameterSearch.search(query).getFirst());
        }
        assertEquals(0, toggle.read(TerrainSettings.defaults(), null));
        for (var preset : AtlasPreset.values()) {
            assertEquals(1, toggle.read(preset.settings(), null), preset.name());
            assertEquals(1, toggle.read(new AtlasLivingEffects(preset.settings(), true).effective(), null));
        }
        var waiting = toggle.write(TerrainSettings.defaults().withAlgorithmVersion(TerrainSettings.V2_ALGORITHM_VERSION), null, 1);
        assertEquals(1, toggle.read(waiting, null));
        assertFalse(waiting.woodlandBiomesEnabled());
        assertEquals(BOTH, AtlasParameter.WOODLAND_MIX.write(waiting, null, 1));
        for (var kind : new BiomeKind[]{ALDER_CARR, LARCH_WOODLAND}) {
            for (var parameter : AtlasParameter.Tab.BIOMES.parameters()) {
                assertEquals(parameter.biomeSpecific() && parameter != AtlasParameter.WEIGHT,
                    parameter.inheritedFromShield(kind));
                assertFalse(parameter.inheritedFromShield(SHIELD));
            }
            var off = AtlasParameter.WEIGHT.write(BOTH, kind, 0);
            var on = AtlasParameter.WEIGHT.write(BOTH, kind, 1e-10);
            var diff = AtlasCompare.diff(off, on);
            assertEquals(1, diff.size());
            assertEquals(kind, diff.getFirst().biome());
            assertEquals(AtlasParameter.WEIGHT, diff.getFirst().parameter());
        }
    }

    @Test
    void lateIdsDrivePixelsAndTheVisibleSideOfBothProjectionsWithoutReplacingColumns() {
        var left = new TerrainEngine(SEED, MIX);
        var right = new TerrainEngine(SEED, BOTH);
        var view = new AtlasRaster.View(1080, 1174, W, W, H, AtlasRaster.Layer.BIOMES);
        var flat = AtlasCompare.renderPair(left, right, view, () -> false);
        assertNull(flat.left().surfaceBiomes());
        assertNotNull(flat.right().surfaceBiomes());
        assertEquals(ALDER_CARR, flat.right().biomeAt(W / 2, H / 2 + 26)); // 1080,1200
        assertEquals(LARCH_WOODLAND, flat.right().biomeAt(W / 2, H / 2 - 26)); // 1080,1148
        checkVisibleIds(flat, right);
        var relief = AtlasCompare.recolorPair(flat, left, right, AtlasRaster.Layer.RELIEF_3D);
        assertSame(flat.right().columns(), relief.right().columns());
        assertSame(flat.right().surfaceBiomes(), relief.right().surfaceBiomes());
        checkVisibleIds(relief, right);
        var back = AtlasCompare.recolorPair(relief, left, right, AtlasRaster.Layer.BIOMES);
        assertSame(flat.right().surfaceBiomes(), back.right().surfaceBiomes());
        assertArrayEquals(flat.right().pixels(), back.right().pixels());
    }

    private static void checkVisibleIds(AtlasCompare.Pair pair, TerrainEngine right) {
        var seen = EnumSet.noneOf(BiomeKind.class);
        var split = AtlasCompare.composeSplit(pair.left(), pair.right(), 0.5);
        for (int y = 0; y < H; y++) {
            for (int x = 0; x < W; x++) {
                int row = pair.right().sourceRow(x, y);
                if (row < 0) {
                    assertNull(AtlasCompare.pick(pair.left(), pair.right(), 0.5, W, H, x, y));
                    continue;
                }
                var hit = AtlasCompare.pick(pair.left(), pair.right(), 0.5, W, H, x, y);
                assertEquals(split.biomeAt(x, row), hit.biome());
                if (x < W / 4 || x >= 3 * W / 4) continue;
                var a = AtlasCompare.pick(pair.left(), pair.right(), 0.75, W, H, x, y);
                var b = AtlasCompare.pick(pair.left(), pair.right(), 0.25, W, H, x, y);
                assertEquals(right.surfaceBiome(b.blockX(), b.blockZ(), b.cell()), b.biome());
                assertEquals(a.cell(), b.cell());
                if (b.biome() != ALDER_CARR && b.biome() != LARCH_WOODLAND) continue;
                assertEquals(SHIELD, a.biome());
                assertEquals(SHIELD, b.cell().biome());
                assertNotEquals(pair.left().pixels()[y * W + x], pair.right().pixels()[y * W + x]);
                seen.add(b.biome());
            }
        }
        assertEquals(EnumSet.of(ALDER_CARR, LARCH_WOODLAND), seen);
    }
}
