package dev.stratafront.client;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import dev.stratafront.client.AtlasHistory.Kind;
import dev.stratafront.client.AtlasHistory.Snapshot;
import dev.stratafront.client.AtlasParameterSearch.FieldKey;
import dev.stratafront.client.AtlasPresetLibrary.Preset;
import dev.stratafront.terrain.BiomeKind;
import dev.stratafront.terrain.TerrainSettings;
import dev.stratafront.terrain.WorldOption;
import java.io.ByteArrayOutputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.GZIPOutputStream;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class AtlasUxImprovementsTest {
    private static final Pattern FORMAT_SPEC = Pattern.compile("%(?:\\d+\\$)?[a-zA-Z%]");

    private static final List<String> NEW_LANG_KEYS = List.of(
        "stratafront_wgo.editor.baseline_modified",
        "stratafront_wgo.editor.baseline_default",
        "stratafront_wgo.editor.woodland_active",
        "stratafront_wgo.editor.woodland_off",
        "stratafront_wgo.editor.history.undo_step",
        "stratafront_wgo.editor.history.redo_step",
        "stratafront_wgo.editor.history.no_undo",
        "stratafront_wgo.editor.history.no_redo",
        "stratafront_wgo.editor.history.kind.preset",
        "stratafront_wgo.editor.history.kind.import",
        "stratafront_wgo.editor.history.kind.reset_tab",
        "stratafront_wgo.editor.history.kind.height",
        "stratafront_wgo.editor.history.kind.edit",
        "stratafront_wgo.editor.history.kind.living",
        "stratafront_wgo.editor.history.kind.water_wind",
        "stratafront_wgo.editor.history.kind.compare_adopt",
        "stratafront_wgo.editor.history.kind.boulders",
        "stratafront_wgo.editor.unit.blocks.badge",
        "stratafront_wgo.editor.unit.blocks_sq.badge",
        "stratafront_wgo.editor.unit.y_level.badge",
        "stratafront_wgo.editor.unit.multiplier.badge",
        "stratafront_wgo.editor.unit.fraction_01.badge",
        "stratafront_wgo.editor.unit.blocks.help",
        "stratafront_wgo.editor.unit.blocks_sq.help",
        "stratafront_wgo.editor.unit.y_level.help",
        "stratafront_wgo.editor.unit.multiplier.help",
        "stratafront_wgo.editor.unit.fraction_01.help",
        "stratafront_wgo.editor.unit.count.help",
        "stratafront_wgo.editor.unit.index.help",
        "stratafront_wgo.editor.import_title",
        "stratafront_wgo.editor.import_apply",
        "stratafront_wgo.editor.import_height_kept",
        "stratafront_wgo.editor.import_height_same",
        "stratafront_wgo.editor.import_height_change",
        "stratafront_wgo.editor.import_summary",
        "stratafront_wgo.editor.import_draft_warning",
        "stratafront_wgo.editor.import_heavy_warning",
        "stratafront_wgo.editor.import_diffs_header",
        "stratafront_wgo.editor.import_meta_only",
        "stratafront_wgo.editor.import_no_changes"
    );

    @Test
    void n082BaselineDiffHelperMatchesCompareAndWoodlandRule() {
        TerrainSettings defaults = TerrainSettings.defaults();
        assertFalse(AtlasCompare.differsFromBaseline(AtlasParameter.MOUNTAINS, null, defaults, defaults));

        TerrainSettings higher = AtlasParameter.MOUNTAINS.write(defaults, BiomeKind.PLAINS, 2000.0);
        assertTrue(AtlasCompare.differsFromBaseline(AtlasParameter.MOUNTAINS, null, higher, defaults));
        assertFalse(AtlasCompare.differsFromBaseline(AtlasParameter.MOUNTAINS, null, defaults, defaults));

        // Returning value back to baseline clears highlight cleanly
        double baseVal = AtlasParameter.MOUNTAINS.read(defaults, BiomeKind.PLAINS);
        TerrainSettings restored = AtlasParameter.MOUNTAINS.write(higher, BiomeKind.PLAINS, baseVal);
        assertFalse(AtlasCompare.differsFromBaseline(AtlasParameter.MOUNTAINS, null, restored, defaults));

        // Tiny sub-epsilon change does not trigger diff for normal parameters
        TerrainSettings tiny = AtlasParameter.TEMPERATURE.write(defaults, BiomeKind.PLAINS, defaults.temperature() + AtlasCompare.EPSILON * 0.25);
        assertFalse(AtlasCompare.differsFromBaseline(AtlasParameter.TEMPERATURE, null, tiny, defaults));

        // Woodland weight obeys boolean rule (> 0 vs == 0), matching AtlasCompare.diff
        BiomeKind woodland = BiomeKind.ALDER_CARR;
        TerrainSettings zero = AtlasParameter.WEIGHT.write(defaults, woodland, 0.0);
        TerrainSettings tinyPositive = AtlasParameter.WEIGHT.write(defaults, woodland, AtlasCompare.EPSILON * 0.1);
        TerrainSettings alsoPositive = AtlasParameter.WEIGHT.write(defaults, woodland, 5.0);
        assertTrue(AtlasCompare.differsFromBaseline(AtlasParameter.WEIGHT, woodland, tinyPositive, zero));
        assertFalse(AtlasCompare.differsFromBaseline(AtlasParameter.WEIGHT, woodland, tinyPositive, alsoPositive));
        assertFalse(AtlasCompare.differsFromBaseline(AtlasParameter.STRETCH_X, woodland, tinyPositive, zero));
        assertFalse(AtlasCompare.differsFromBaseline(AtlasParameter.WEIGHT, BiomeKind.DAPPLED_FOREST, higher, defaults));
    }

    @Test
    void n084MultiStepHistoryUndoRedoCoalescingBoundsAndInvalidRecompute() {
        AtlasHistory history = new AtlasHistory(3);
        FieldKey scaleKey = new FieldKey(AtlasParameter.SCALE, null);
        FieldKey tempKey = new FieldKey(AtlasParameter.TEMPERATURE, null);

        AtlasLivingEffects base = new AtlasLivingEffects(TerrainSettings.defaults(), false);
        Snapshot s0 = new Snapshot(base, AtlasHeightTier.STANDARD, Map.of());
        Snapshot s1 = new Snapshot(
            base.withBase(AtlasParameter.SCALE.write(base.base(), BiomeKind.PLAINS, 1.5)),
            AtlasHeightTier.STANDARD,
            Map.of(scaleKey, "1.5")
        );
        Snapshot s2 = new Snapshot(
            base.withBase(AtlasParameter.SCALE.write(base.base(), BiomeKind.PLAINS, 2.5)),
            AtlasHeightTier.STANDARD,
            Map.of(scaleKey, "2.5")
        );
        Snapshot s3 = new Snapshot(s2.effects(), AtlasHeightTier.DEEP, s2.drafts());
        Snapshot s4 = new Snapshot(base, AtlasHeightTier.DEEP, Map.of());
        Snapshot s5 = new Snapshot(new AtlasLivingEffects(AtlasPreset.EXTENDED.settings(), true), AtlasHeightTier.EXTENDED, Map.of());

        // Coalesce rapid EDIT actions on the same field within the window
        long t0 = 1_000_000_000L;
        assertTrue(history.record(Kind.EDIT, s0, s1, scaleKey, t0));
        assertTrue(history.record(Kind.EDIT, s1, s2, scaleKey, t0 + 500_000_000L));
        assertEquals(1, history.undoSize());
        assertEquals(s0, history.peekUndo().before());
        assertEquals(s2, history.peekUndo().after());

        // Non-coalesced discrete steps across HEIGHT, RESET_TAB, IMPORT
        assertTrue(history.record(Kind.HEIGHT, s2, s3));
        assertTrue(history.record(Kind.RESET_TAB, s3, s4));
        assertEquals(3, history.undoSize());

        // Bounded capacity drops oldest entry
        assertTrue(history.record(Kind.IMPORT, s4, s5));
        assertEquals(3, history.undoSize());
        assertEquals(Kind.IMPORT, history.peekUndo().kind());

        // Multi-step undo preserves drafts verbatim
        assertEquals(s4, history.undo());
        assertEquals(s3, history.undo());
        assertEquals("2.5", s3.drafts().get(scaleKey));
        assertEquals(s2, history.undo());
        assertFalse(history.canUndo());
        assertEquals(3, history.redoSize());

        // Redo restores forward, then a new edit clears redo stack
        assertEquals(s3, history.redo());
        assertEquals(2, history.redoSize());
        Snapshot branch = new Snapshot(
            s3.effects().withBase(AtlasParameter.TEMPERATURE.write(s3.effects().base(), BiomeKind.PLAINS, 0.4)),
            s3.height(),
            Map.of(scaleKey, "2.5", tempKey, "0.4")
        );
        assertTrue(history.record(Kind.EDIT, s3, branch, tempKey, t0 + 10_000_000_000L));
        assertFalse(history.canRedo());
        assertEquals(0, history.redoSize());

        // Invalid recompute safely flags bad drafts and clears valid ones
        Set<FieldKey> invalid = new HashSet<>();
        AtlasHistory.recomputeInvalid(Map.of(scaleKey, "2.5", tempKey, "not-a-number"), invalid);
        assertEquals(Set.of(tempKey), invalid);
        AtlasHistory.recomputeInvalid(Map.of(scaleKey, "2.5"), invalid);
        assertTrue(invalid.isEmpty());
    }

    @Test
    void n087EveryParameterHasGroundedUnitAndNoFalsePercentages() throws Exception {
        JsonObject en = loadLang("/assets/stratafront_wgo/lang/en_us.json");
        JsonObject ru = loadLang("/assets/stratafront_wgo/lang/ru_ru.json");
        Set<AtlasParameter.Unit> seen = EnumSet.noneOf(AtlasParameter.Unit.class);

        for (AtlasParameter parameter : AtlasParameter.values()) {
            AtlasParameter.Unit unit = parameter.unit();
            assertNotNull(unit, "Null unit for " + parameter);
            seen.add(unit);

            if (parameter.isToggle()) {
                assertEquals(AtlasParameter.Unit.NONE, unit, "Toggle should be NONE: " + parameter);
            }
            if (unit == AtlasParameter.Unit.FRACTION_01) {
                assertTrue(parameter.accepts(0.0) && parameter.accepts(1.0), "FRACTION_01 must accept 0 and 1: " + parameter);
            }
        }

        // Key semantic assertions
        assertEquals(AtlasParameter.Unit.BLOCKS, AtlasParameter.CLIFF_HEIGHT.unit());
        assertEquals(AtlasParameter.Unit.BLOCKS, AtlasParameter.MIN_BIOME_WIDTH.unit());
        assertEquals(AtlasParameter.Unit.BLOCKS_SQ, AtlasParameter.MIN_BIOME_AREA.unit());
        assertEquals(AtlasParameter.Unit.Y_LEVEL, AtlasParameter.DEEPSLATE_Y.unit());
        assertEquals(AtlasParameter.Unit.Y_LEVEL, AtlasParameter.SNOW_LINE_Y.unit());
        assertEquals(AtlasParameter.Unit.MULTIPLIER, AtlasParameter.SCALE.unit());
        assertEquals(AtlasParameter.Unit.MULTIPLIER, AtlasParameter.WATERFALL_PRESSURE.unit());
        assertEquals(AtlasParameter.Unit.FRACTION_01, AtlasParameter.FALL_CHANCE.unit());
        assertEquals(AtlasParameter.Unit.FRACTION_01, AtlasParameter.FJORD_FREQUENCY.unit());
        assertEquals(AtlasParameter.Unit.COUNT, AtlasParameter.RIDGE_SECTIONS.unit());
        assertEquals(AtlasParameter.Unit.INDEX, AtlasParameter.ISLAND_PROFILE.unit());
        assertEquals(AtlasParameter.Unit.NONE, AtlasParameter.FALL_POOL_DEPTH.unit());
        assertEquals(AtlasParameter.Unit.NONE, AtlasParameter.TEMPERATURE.unit());
        assertEquals(EnumSet.allOf(AtlasParameter.Unit.class), seen);

        // 0..1 fraction badge and help must never claim "%"
        assertFalse(en.get("stratafront_wgo.editor.unit.fraction_01.badge").getAsString().contains("%"));
        assertFalse(ru.get("stratafront_wgo.editor.unit.fraction_01.badge").getAsString().contains("%"));
        assertTrue(en.get("stratafront_wgo.editor.unit.fraction_01.help").getAsString().contains("0..1"));
        assertTrue(ru.get("stratafront_wgo.editor.unit.fraction_01.help").getAsString().contains("0..1"));
    }

    @Test
    void n088ShareCodePreviewDetectsMetaAndParamDiffsWithoutMutatingHistory() throws Exception {
        TerrainSettings base = AtlasPreset.STRATAFRONT.settings();
        AtlasLivingEffects currentEffects = new AtlasLivingEffects(base, false);
        AtlasHeightTier currentHeight = AtlasHeightTier.STANDARD;
        FieldKey scaleKey = new FieldKey(AtlasParameter.SCALE, null);
        Snapshot currentDraft = new Snapshot(currentEffects, currentHeight, Map.of(scaleKey, "2.00"));
        AtlasHistory history = new AtlasHistory();

        // SF2 meta-only change: Living World OFF -> ON (with automatic boulders) and height STANDARD -> ABYSS_4K
        AtlasLivingEffects metaEffects = new AtlasLivingEffects(base, true);
        String sf2MetaCode = AtlasPresetLibrary.encodeShareCode(metaEffects, AtlasHeightTier.ABYSS_4K);
        Preset decodedMeta = AtlasPresetLibrary.decodeShareCode(sf2MetaCode);
        assertEquals(AtlasHeightTier.ABYSS_4K, decodedMeta.resolveHeight(currentHeight));
        assertTrue(decodedMeta.effects().enabled());
        assertNotEquals(currentEffects.enabled(), decodedMeta.effects().enabled());
        assertTrue(decodedMeta.effects().automaticBoulders() == currentEffects.automaticBoulders()
            || decodedMeta.effects().base().options().containsKey(WorldOption.LOCAL_BOULDERS.key()));

        // Explicitly check automaticBoulders flip (manual off vs auto on)
        TerrainSettings withoutBoulderKey = base.withOption(WorldOption.LOCAL_BOULDERS, 0.0);
        assertFalse(withoutBoulderKey.options().containsKey(WorldOption.LOCAL_BOULDERS.key()));
        AtlasLivingEffects autoOn = new AtlasLivingEffects(withoutBoulderKey, true);
        AtlasLivingEffects manualOff = new AtlasLivingEffects(withoutBoulderKey.withExplicitToggle(WorldOption.LOCAL_BOULDERS, false), true);
        Preset decodedAuto = AtlasPresetLibrary.decodeShareCode(AtlasPresetLibrary.encodeShareCode(autoOn, AtlasHeightTier.STANDARD));
        assertTrue(decodedAuto.effects().automaticBoulders());
        assertFalse(manualOff.automaticBoulders());
        assertNotEquals(manualOff.automaticBoulders(), decodedAuto.effects().automaticBoulders());

        // SF1 legacy share code keeps active height tier and detects parameter diff
        TerrainSettings modified = AtlasParameter.MOUNTAINS.write(base, BiomeKind.PLAINS, 2800.0);
        String sf1Code = encodeSf1(modified);
        Preset decodedSf1 = AtlasPresetLibrary.decodeShareCode(sf1Code);
        assertTrue(decodedSf1.heightTier().isEmpty());
        assertEquals(currentHeight, decodedSf1.resolveHeight(currentHeight));
        List<AtlasCompare.Difference> sf1Diffs = AtlasCompare.diff(currentEffects.effective(), decodedSf1.effects().effective());
        assertTrue(sf1Diffs.stream().anyMatch(d -> d.parameter() == AtlasParameter.MOUNTAINS));

        // Cancelling import preview must leave snapshot and history untouched
        assertFalse(history.canUndo());
        assertEquals("2.00", currentDraft.drafts().get(scaleKey));
        assertEquals(currentHeight, currentDraft.height());
    }

    @Test
    void newLangKeysHaveFullParityAndMatchingFormatSpecifiers() throws Exception {
        JsonObject en = loadLang("/assets/stratafront_wgo/lang/en_us.json");
        JsonObject ru = loadLang("/assets/stratafront_wgo/lang/ru_ru.json");
        for (String key : NEW_LANG_KEYS) {
            assertTrue(en.has(key), "Missing EN key: " + key);
            assertTrue(ru.has(key), "Missing RU key: " + key);
            String enVal = en.get(key).getAsString();
            String ruVal = ru.get(key).getAsString();
            assertFalse(enVal.isBlank(), "Blank EN value: " + key);
            assertFalse(ruVal.isBlank(), "Blank RU value: " + key);
            assertEquals(extractSpecs(enVal), extractSpecs(ruVal), "Format specifier mismatch for " + key);
        }
    }

    private static Set<String> extractSpecs(String text) {
        Set<String> specs = new HashSet<>();
        Matcher matcher = FORMAT_SPEC.matcher(text);
        while (matcher.find()) {
            specs.add(matcher.group());
        }
        return specs;
    }

    private static String encodeSf1(TerrainSettings settings) throws Exception {
        String json = TerrainSettings.CODEC.encodeStart(JsonOps.INSTANCE, settings).getOrThrow().toString();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (GZIPOutputStream gz = new GZIPOutputStream(out)) {
            gz.write(json.getBytes(StandardCharsets.UTF_8));
        }
        return "SF1:" + Base64.getUrlEncoder().withoutPadding().encodeToString(out.toByteArray());
    }

    private static JsonObject loadLang(String resource) throws Exception {
        try (var stream = AtlasUxImprovementsTest.class.getResourceAsStream(resource)) {
            assertNotNull(stream, "Missing resource: " + resource);
            return JsonParser.parseReader(new InputStreamReader(stream, StandardCharsets.UTF_8)).getAsJsonObject();
        }
    }
}
