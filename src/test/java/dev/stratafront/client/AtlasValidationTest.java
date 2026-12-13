package dev.stratafront.client;

import dev.stratafront.client.AtlasParameterSearch.FieldKey;
import dev.stratafront.terrain.BiomeKind;
import java.util.Map;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class AtlasValidationTest {
    @Test
    void cyclesTwoErrorsAcrossTabsWithoutLosingEitherRawDraft() {
        var climate = new FieldKey(AtlasParameter.TEMPERATURE, null);
        var biome = new FieldKey(AtlasParameter.BIOME_HUMIDITY, BiomeKind.PLAINS);
        var drafts = Map.of(climate, " 1,,25 ", biome, "-");
        var invalid = new TreeSet<>(AtlasParameterSearch.FIELD_ORDER);
        for (var key : new FieldKey[]{biome, climate}) {
            assertThrows(NumberFormatException.class, () -> key.parameter().parseDraft(drafts.get(key)));
            invalid.add(key);
        }
        assertEquals(climate, AtlasParameterSearch.nextInvalid(invalid, null));
        assertEquals(biome, AtlasParameterSearch.nextInvalid(invalid, climate));
        assertEquals(climate, AtlasParameterSearch.nextInvalid(invalid, biome));
        assertEquals(2, invalid.size());
        assertEquals(" 1,,25 ", drafts.get(climate));
        assertEquals("-", drafts.get(biome));
        assertEquals(1.25, climate.parameter().parseDraft(" 1,25 "));
        invalid.remove(climate);
        assertEquals(biome, AtlasParameterSearch.nextInvalid(invalid, climate));
        assertEquals(biome, AtlasParameterSearch.nextInvalid(invalid, biome));
        assertEquals(-0.2, biome.parameter().parseDraft("-0.2"));
        invalid.remove(biome);
        assertNull(AtlasParameterSearch.nextInvalid(invalid, biome));
    }

    @Test
    void sameParameterInDifferentBiomesRemainsTwoTargetsWithDeterministicOrder() {
        var forest = new FieldKey(AtlasParameter.WEIGHT, BiomeKind.FOREST);
        var desert = new FieldKey(AtlasParameter.WEIGHT, BiomeKind.DESERT);
        var invalid = new TreeSet<>(AtlasParameterSearch.FIELD_ORDER);
        invalid.add(desert);
        invalid.add(forest);
        assertEquals(2, invalid.size());
        assertEquals(forest, AtlasParameterSearch.nextInvalid(invalid, null));
        assertEquals(desert, AtlasParameterSearch.nextInvalid(invalid, forest));
        assertEquals(forest, AtlasParameterSearch.nextInvalid(invalid, desert));
        for (String text : new String[]{"", " -1 ", "NaN", "Infinity", "0e500x"}) {
            assertThrows(NumberFormatException.class, () -> AtlasParameter.WEIGHT.parseDraft(text));
        }
    }

    @Test
    void guideFitsBetweenPagerAndFooterAndCanReachEveryRow() {
        for (int[] size : new int[][]{{427, 240}, {854, 480}, {960, 540}, {1920, 1080}}) {
            for (var tab : AtlasParameter.Tab.values()) {
                var layout = AtlasParameterSearch.computeLayout(size[0], size[1],
                    tab == AtlasParameter.Tab.BIOMES, false);
                assertTrue(layout.validationY() > layout.pagerY() + 20);
                assertTrue(layout.validationY() + AtlasParameterSearch.VALIDATION_HEIGHT < layout.footerY());
                var rows = tab.parameters();
                for (int i = 0; i < rows.size(); i++) {
                    int page = AtlasParameterSearch.pageOf(rows.get(i), layout.fit());
                    int offset = i - page * layout.fit();
                    assertTrue(offset >= 0 && offset < layout.fit());
                    assertTrue(layout.fieldsStartY() + (offset + 1) * layout.rowHeight() <= layout.pagerY());
                }
            }
        }
    }
}
