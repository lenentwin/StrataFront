package dev.stratafront.client;

import dev.stratafront.client.AtlasParameterSearch.FieldKey;
import dev.stratafront.client.AtlasPresetHistory.State;
import dev.stratafront.terrain.BiomeKind;
import dev.stratafront.terrain.WorldOption;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class AtlasPresetHistoryTest {
    private static final FieldKey TEMP = new FieldKey(AtlasParameter.TEMPERATURE, null);
    private static final FieldKey WEIGHT = new FieldKey(AtlasParameter.WEIGHT, BiomeKind.PLAINS);

    private State state(AtlasPreset preset, boolean enabled) {
        return new State(new AtlasLivingEffects(preset.settings(), enabled), preset.heightTier(), Map.of());
    }

    @Test void builtinThenCustomRemembersOnlyTheLastPick() {
        var history = new AtlasPresetHistory();
        var original = state(AtlasPreset.STRATAFRONT, true);
        var builtin = state(AtlasPreset.EXTENDED, true);
        var custom = new State(new AtlasLivingEffects(
            AtlasPreset.CHILL.settings().withOption(WorldOption.NATURAL_MEADOWS, 1), true),
            AtlasHeightTier.DEEP, Map.of());
        assertNull(history.target());
        assertFalse(history.edited());
        assertTrue(history.select(original, builtin, true));
        assertTrue(history.select(builtin, custom, true));
        assertEquals(builtin, history.reverse(custom, true));
        assertTrue(history.redo());
        assertEquals(custom, history.reverse(builtin, true));
        assertFalse(history.redo());
        assertEquals(builtin, history.target());
    }

    @Test void everyLivingOverrideSurvivesEvenWhenMaskedByTheSameEffectiveFlags() {
        var history = new AtlasPresetHistory();
        for (int mask = 0; mask < 128; mask++) {
            var base = AtlasPreset.STRATAFRONT.settings();
            for (int i = 0; i < 7; i++) base = base.withOption(AtlasLivingEffects.FLAGS.get(i), (mask >> i) & 1);
            var effects = new AtlasLivingEffects(base, true);
            var before = new State(effects, AtlasHeightTier.STANDARD, Map.of());
            var target = new State(effects.withBase(base.withOption(WorldOption.EDGE_CROWNS, 1 - ((mask >> 2) & 1))),
                AtlasHeightTier.STANDARD, Map.of());
            assertEquals(effects.effective(), target.effects().effective());
            assertTrue(history.select(before, target, true));
            assertEquals(base, history.reverse(target, true).effects().toggle().effective());
            assertEquals(target, history.reverse(before, true));
        }
    }

    @Test void heightAloneCountsAndKeepsBiomeDraftsVerbatim() {
        var history = new AtlasPresetHistory();
        var fields = new HashMap<>(Map.of(TEMP, "-0.5000", WEIGHT, "1.0230",
            new FieldKey(AtlasParameter.WEIGHT, BiomeKind.JUNGLE), "1.250"));
        var base = state(AtlasPreset.SMALL_WORLD, false).effects();
        var old = new State(base, AtlasHeightTier.TITAN_4K, fields);
        var next = new State(base, AtlasHeightTier.ABYSS_4K, Map.of());
        assertEquals(old.height().height(), next.height().height());
        assertTrue(history.select(old, next, true));
        fields.clear();
        var restored = history.reverse(next, true);
        assertEquals(AtlasHeightTier.TITAN_4K, restored.height());
        assertEquals("-0.5000", restored.drafts().get(TEMP));
        assertEquals("1.0230", restored.drafts().get(WEIGHT));
        assertEquals(3, restored.drafts().size());
        assertThrows(UnsupportedOperationException.class, () -> restored.drafts().clear());
    }

    @Test void invalidTextAndNoOpDoNotConsumeHistory() {
        var history = new AtlasPresetHistory();
        var a = new State(state(AtlasPreset.CHILL, false).effects(), AtlasHeightTier.STANDARD, Map.of(TEMP, "0.500"));
        var b = state(AtlasPreset.EXTENDED, false);
        assertTrue(history.select(a, b, true));
        assertFalse(history.select(b, a, false));
        var invalid = new State(b.effects(), b.height(), Map.of(TEMP, "-"));
        assertNull(history.reverse(invalid, false));
        assertEquals(a, history.reverse(b, true));
        assertFalse(history.select(a, new State(a.effects(), a.height(), Map.of()), true));
        assertTrue(history.redo());
        assertEquals(b, history.reverse(a, true));
    }

    @Test void invalidateOnDraftSpellingNewEditOrExplicitReset() {
        var a = new State(state(AtlasPreset.STRATAFRONT, false).effects(), AtlasHeightTier.STANDARD, Map.of(TEMP, "0.00"));
        var b = state(AtlasPreset.SMALL_WORLD, false);
        var history = new AtlasPresetHistory();
        history.select(a, b, true);
        history.reverse(b, true);
        history.checkDraft(TEMP, "0.00");
        assertEquals(b, history.target());
        history.checkDraft(TEMP, "0.0");
        assertNull(history.target());
        assertTrue(history.edited());
        history.select(a, b, true);
        assertFalse(history.edited());
        assertNull(history.reverse(new State(b.effects().toggle(), b.height(), b.drafts()), true));
        assertNull(history.target());
        history.select(a, b, true);
        history.invalidate();
        assertNull(history.reverse(b, true));
    }

    @Test void historyIsIsolatedPerScreen() {
        var first = new AtlasPresetHistory();
        var a = state(AtlasPreset.CHILL, false);
        var b = state(AtlasPreset.GIGAPHILIA, false);
        first.select(a, b, true);
        assertNull(new AtlasPresetHistory().target());
        assertEquals(a, first.reverse(b, true));
    }
}
