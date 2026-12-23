package dev.stratafront.client;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.stratafront.terrain.BiomeKind;
import dev.stratafront.terrain.DryHollows;
import dev.stratafront.terrain.TerrainEngine;
import dev.stratafront.terrain.TerrainSettings;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class AtlasParameterTest {
    @Test
    void alderAndLarchAreSearchableAndOffInBasePresets() {
        var toggle = AtlasParameter.WOODLAND_MIX;
        assertTrue(toggle.isToggle());
        assertTrue(toggle.accepts(0));
        assertTrue(toggle.accepts(1));
        assertFalse(toggle.accepts(0.5));
        assertTrue(AtlasParameter.Tab.FORESTS.parameters().contains(toggle));
        for (String query : new String[]{"Ольха и лиственница", "лиственница", "Alder and larch", "larch", "woodland_mix"}) {
            assertEquals(toggle, AtlasParameterSearch.search(query).getFirst());
        }
        assertFalse(TerrainSettings.defaults().woodlandMixEnabled());
        for (var preset : AtlasPreset.values()) {
            var base = preset.settings();
            assertTrue(base.woodlandMixEnabled(), preset.name());
            var off = toggle.write(base, null, 0);
            assertFalse(off.woodlandMixEnabled());
            assertEquals(base, toggle.write(off, null, 1));
        }
    }

    @Test
    void woodlandMixIsOneIndependentComparisonEvenWithBothCrownFeatures() {
        var toggle = AtlasParameter.WOODLAND_MIX;
        for (int mask = 0; mask < 4; mask++) {
            var edges = AtlasParameter.EDGE_CROWNS.write(TerrainSettings.defaults(), null, mask & 1);
            var base = AtlasParameter.TREE_SILHOUETTES.write(edges, null, mask >> 1);
            var enabled = toggle.write(base, null, 1);
            assertTrue(enabled.woodlandMixEnabled());
            assertEquals(List.of(new AtlasCompare.Difference(toggle, null, 0, 1)), AtlasCompare.diff(base, enabled));
            assertEquals(List.of(new AtlasCompare.Difference(toggle, null, 1, 0)), AtlasCompare.diff(enabled, base));
            assertEquals(base, toggle.write(enabled, null, 0));
        }
    }

    @Test
    void naturalTreeSilhouettesAreSearchableAndOffInBasePresets() {
        var toggle = AtlasParameter.TREE_SILHOUETTES;
        assertTrue(toggle.isToggle());
        assertFalse(toggle.accepts(0.5));
        assertTrue(AtlasParameter.Tab.FORESTS.parameters().contains(toggle));
        for (String query : new String[]{"Реалистичные кроны", "Natural tree silhouettes", "tree_silhouettes"}) {
            assertEquals(toggle, AtlasParameterSearch.search(query).getFirst());
        }
        assertFalse(TerrainSettings.defaults().treeSilhouettesEnabled());
        for (var preset : AtlasPreset.values()) {
            assertTrue(preset.settings().treeSilhouettesEnabled(), preset.name());
            var base = toggle.write(preset.settings(), null, 0);
            assertFalse(base.treeSilhouettesEnabled());
            var enabled = toggle.write(base, null, 1);
            assertTrue(enabled.treeSilhouettesEnabled());
            var changes = AtlasCompare.diff(base, enabled);
            assertEquals(1, changes.size());
            assertEquals(new AtlasCompare.Difference(toggle, null, 0, 1), changes.getFirst());
            assertEquals(base, toggle.write(enabled, null, 0));
        }
    }

    @Test
    void waterfallStrataCanBeFoundAndEnabledWithoutChangingExistingPresets() {
        var toggle = AtlasParameter.WATERFALL_STRATA;
        assertTrue(toggle.isToggle());
        assertFalse(toggle.accepts(0.5));
        assertTrue(AtlasParameter.Tab.RIVERS.parameters().contains(toggle));
        for (String query : new String[]{"Пласты водопада", "Waterfall strata", "waterfall_strata"}) {
            assertEquals(toggle, AtlasParameterSearch.search(query).getFirst());
        }
        assertFalse(TerrainSettings.defaults().waterfallStrataEnabled());
        for (var preset : AtlasPreset.values()) {
            assertTrue(preset.settings().waterfallStrataEnabled(), preset.name());
            var base = toggle.write(preset.settings(), null, 0);
            assertFalse(base.waterfallStrataEnabled());
            var active = toggle.write(base, null, 1);
            assertTrue(active.waterfallStrataEnabled());
            assertEquals(1, AtlasCompare.diff(base, active).size());
            assertEquals(base, toggle.write(active, null, 0));
        }
    }

    @Test
    void edgeCrownsAreSearchableAndOffInBasePresets() {
        var toggle = AtlasParameter.EDGE_CROWNS;
        assertTrue(toggle.isToggle());
        assertFalse(toggle.accepts(0.5));
        assertEquals(toggle, AtlasParameter.Tab.FORESTS.parameters().getFirst());
        for (String query : new String[]{"Кроны на опушках", "Edge crowns", "edge_crowns"}) {
            assertEquals(toggle, AtlasParameterSearch.search(query).getFirst());
        }
        assertFalse(TerrainSettings.defaults().edgeCrownsEnabled());
        for (var preset : AtlasPreset.values()) {
            assertTrue(preset.settings().edgeCrownsEnabled(), preset.name());
            var base = toggle.write(preset.settings(), null, 0);
            assertFalse(base.edgeCrownsEnabled());
            var active = toggle.write(base, null, 1);
            assertTrue(active.edgeCrownsEnabled());
            assertEquals(1, AtlasCompare.diff(base, active).size());
            assertEquals(base, toggle.write(active, null, 0));
        }
    }

    @Test
    void shallowsAreSearchableAndOffInBasePresets() {
        var toggle = AtlasParameter.ALPINE_SHALLOWS;
        assertTrue(toggle.isToggle());
        assertFalse(toggle.accepts(0.5));
        assertEquals(toggle, AtlasParameter.Tab.RIVERS.parameters().getFirst());
        for (String query : new String[]{"Горные отмели", "Alpine shallows", "alpine_shallows"}) {
            assertEquals(toggle, AtlasParameterSearch.search(query).getFirst());
        }
        assertFalse(TerrainSettings.defaults().alpineShallowsEnabled());
        for (var preset : AtlasPreset.values()) {
            assertTrue(preset.settings().alpineShallowsEnabled(), preset.name());
            var base = toggle.write(preset.settings(), null, 0);
            assertFalse(base.alpineShallowsEnabled());
            var active = toggle.write(base, null, 1);
            assertTrue(active.alpineShallowsEnabled());
            assertEquals(1, AtlasCompare.diff(base, active).size());
            assertEquals(base, toggle.write(active, null, 0));
        }
    }

    @Test
    void scenicDetailIsSearchableAndDoesNotChangeTheBuiltInPresets() {
        var toggle = AtlasParameter.SCENIC_DETAIL;
        assertTrue(toggle.isToggle());
        assertTrue(AtlasParameter.VERTICAL_BIOMES.isToggle());
        assertFalse(AtlasParameter.SPUR_STRENGTH.isToggle());
        assertFalse(toggle.accepts(0.5));
        assertEquals(toggle, AtlasParameter.Tab.RELIEF.parameters().getFirst());
        for (String query : new String[]{"Живописный рельеф", "Scenic detail", "scenic_detail"}) {
            assertEquals(toggle, AtlasParameterSearch.search(query).getFirst());
        }
        assertFalse(TerrainSettings.defaults().scenicDetailEnabled());
        for (var preset : AtlasPreset.values()) {
            assertTrue(preset.settings().scenicDetailEnabled(), preset.name());
            var base = toggle.write(preset.settings(), null, 0);
            assertFalse(base.scenicDetailEnabled());
            var active = toggle.write(base, null, 1);
            assertTrue(active.scenicDetailEnabled());
            var changes = AtlasCompare.diff(base, active);
            assertEquals(1, changes.size());
            assertEquals(new AtlasCompare.Difference(toggle, null, 0, 1), changes.getFirst());
            assertEquals(base, toggle.write(active, null, 0));
        }
    }

    @Test
    void caveBiomesAreOneGlobalToggleFoundInBothLanguagesAndComparedOnce() {
        var toggle = AtlasParameter.VERTICAL_BIOMES;
        assertEquals(AtlasParameter.Tab.UNDERGROUND, toggle.tab());
        assertFalse(toggle.biomeSpecific());
        assertTrue(toggle.accepts(1));
        assertFalse(toggle.accepts(0.5));
        assertEquals(toggle, AtlasParameterSearch.search("Биомы пещер").getFirst());
        assertEquals(toggle, AtlasParameterSearch.search("Cave biomes").getFirst());
        assertEquals(toggle, AtlasParameterSearch.search("vertical_biomes").getFirst());
        assertFalse(TerrainSettings.defaults().verticalBiomesEnabled());
        for (var preset : AtlasPreset.values()) {
            assertTrue(preset.settings().verticalBiomesEnabled(), preset.name());
            var base = toggle.write(preset.settings(), null, 0);
            assertFalse(base.verticalBiomesEnabled());
            var enabled = toggle.write(base, null, 1);
            assertTrue(enabled.verticalBiomesEnabled());
            var diffs = AtlasCompare.diff(base, enabled);
            assertEquals(1, diffs.size());
            assertEquals(new AtlasCompare.Difference(toggle, null, 0, 1), diffs.getFirst());
            assertEquals(base, toggle.write(enabled, null, 0));
        }
    }

    @Test
    void allParametersRoundTripAndHaveTranslations() throws Exception {
        JsonObject en = loadLang("/assets/stratafront_wgo/lang/en_us.json");
        JsonObject ru = loadLang("/assets/stratafront_wgo/lang/ru_ru.json");
        TerrainSettings defaults = TerrainSettings.defaults();

        for (AtlasParameter.Tab tab : AtlasParameter.Tab.values()) {
            String tabKey = "stratafront_wgo.editor." + tab.key();
            assertTrue(en.has(tabKey), "Missing en_us translation for " + tabKey);
            assertTrue(ru.has(tabKey), "Missing ru_ru translation for " + tabKey);
        }

        for (AtlasParameter parameter : AtlasParameter.values()) {
            String langKey = "stratafront_wgo.editor." + parameter.key();
            assertTrue(en.has(langKey), "Missing en_us translation for " + langKey);
            assertTrue(ru.has(langKey), "Missing ru_ru translation for " + langKey);

            double initial = parameter.read(defaults, BiomeKind.PLAINS);
            assertTrue(parameter.accepts(initial), "Default value rejected for " + parameter.name() + ": " + initial);

            TerrainSettings rewritten = parameter.write(defaults, BiomeKind.PLAINS, initial);
            assertEquals(initial, parameter.read(rewritten, BiomeKind.PLAINS), 1e-6,
                "Round-trip mismatch for " + parameter.name());
        }

        for (AtlasRaster.Layer layer : AtlasRaster.Layer.values()) {
            String suffix = layer.name().toLowerCase(java.util.Locale.ROOT);
            String layerKey = "stratafront_wgo.editor.layer." + suffix;
            String legendKey = "stratafront_wgo.editor.legend." + suffix;
            assertTrue(en.has(layerKey), "Missing en_us translation for " + layerKey);
            assertTrue(ru.has(layerKey), "Missing ru_ru translation for " + layerKey);
            assertTrue(en.has(legendKey), "Missing en_us translation for " + legendKey);
            assertTrue(ru.has(legendKey), "Missing ru_ru translation for " + legendKey);
        }

        for (dev.stratafront.terrain.TerrainEngine.GeologicalProvince province :
            dev.stratafront.terrain.TerrainEngine.GeologicalProvince.values()) {
            String key = "stratafront_wgo.editor." + AtlasRaster.provinceKey(province);
            assertTrue(en.has(key), "Missing en_us translation for " + key);
            assertTrue(ru.has(key), "Missing ru_ru translation for " + key);
        }

        for (String extraKey : new String[]{
            "stratafront_wgo.editor.vertical_biomes.help",
            "stratafront_wgo.editor.scenic_detail.help",
            "stratafront_wgo.editor.alpine_shallows.help",
            "stratafront_wgo.editor.edge_crowns.help",
            "stratafront_wgo.editor.tree_silhouettes.help",
            "stratafront_wgo.editor.woodland_mix.help",
            "stratafront_wgo.editor.living_effects",
            "stratafront_wgo.editor.living_effects.help",
            "stratafront_wgo.editor.living_locked",
            "stratafront_wgo.editor.living_short",
            "stratafront_wgo.editor.living_badge",
            "stratafront_wgo.editor.compare_adopt.help",
            "stratafront_wgo.editor.woodland_biomes.help",
            "stratafront_wgo.editor.woodland_parent",
            "stratafront_wgo.editor.woodland_weight",
            "stratafront_wgo.editor.woodland_inherited",
            "stratafront_wgo.editor.waterfall_strata.help",
            "stratafront_wgo.editor.jump_invalid",
            "stratafront_wgo.editor.jump_invalid.help",
            "stratafront_wgo.editor.navigate",
            "stratafront_wgo.editor.navigate.help",
            "stratafront_wgo.editor.navigate_title",
            "stratafront_wgo.editor.navigate_note",
            "stratafront_wgo.editor.navigate_preview",
            "stratafront_wgo.editor.navigate_format",
            "stratafront_wgo.editor.navigate_limit",
            "stratafront_wgo.editor.navigate_go",
            "stratafront_wgo.editor.navigate_marker",
            "stratafront_wgo.editor.navigate_hidden",
            "stratafront_wgo.command.fall_search",
            "stratafront_wgo.command.fall_upper",
            "stratafront_wgo.command.fall_upper_hover",
            "stratafront_wgo.command.fall_lower",
            "stratafront_wgo.command.fall_lower_hover",
            "stratafront_wgo.command.fall_unloaded",
            "stratafront_wgo.command.fall_obstructed",
            "stratafront_wgo.command.fall_error",
            "stratafront_wgo.command.no_falls",
            "stratafront_wgo.command.falls",
            "stratafront_wgo.editor.hint_3d",
            "stratafront_wgo.editor.hint_3d_short",
            "stratafront_wgo.editor.massif_variation.help",
            "stratafront_wgo.editor.spur_strength.help",
            "stratafront_wgo.command.algorithm_version",
            "stratafront_wgo.command.algorithm_legacy",
            "stratafront_wgo.editor.preset_rename",
            "stratafront_wgo.editor.preset_duplicate_action",
            "stratafront_wgo.editor.preset_delete_title",
            "stratafront_wgo.editor.preset_restore_backup",
            "stratafront_wgo.editor.search_hint",
            "stratafront_wgo.editor.search_return",
            "stratafront_wgo.editor.search_no_results",
            "stratafront_wgo.editor.layer_compact",
            "stratafront_wgo.editor.layer_prev",
            "stratafront_wgo.editor.layer_next",
            "stratafront_wgo.editor.measure",
            "stratafront_wgo.editor.measure.help",
            "stratafront_wgo.editor.measure_distance",
            "stratafront_wgo.editor.measure_distance_km",
            "stratafront_wgo.editor.copy_coords",
            "stratafront_wgo.editor.copy_coords.help",
            "stratafront_wgo.editor.coords_copied",
            "stratafront_wgo.editor.dry_hollows.search_alias",
            "stratafront_wgo.editor.dry_hollows.help",
            "stratafront_wgo.editor.natural_meadows.search_alias",
            "stratafront_wgo.editor.natural_meadows.help",
            "stratafront_wgo.editor.meadow_flowers.help",
            "stratafront_wgo.editor.water_depth",
            "stratafront_wgo.editor.slope_value",
            "stratafront_wgo.editor.province_label",
            "stratafront_wgo.editor.compare",
            "stratafront_wgo.editor.compare_short",
            "stratafront_wgo.editor.compare.help",
            "stratafront_wgo.editor.compare_diffs",
            "stratafront_wgo.editor.compare_edit",
            "stratafront_wgo.editor.compare_snap",
            "stratafront_wgo.editor.compare_snap.help",
            "stratafront_wgo.editor.compare_adopt",
            "stratafront_wgo.editor.compare_adopt.help",
            "stratafront_wgo.editor.compare_snapshot_name",
            "stratafront_wgo.editor.compare_custom_name",
            "stratafront_wgo.editor.compare_identical",
            "stratafront_wgo.editor.compare_hint",
            "stratafront_wgo.editor.compare_hint_short",
            "stratafront_wgo.editor.compare_pinned",
            "stratafront_wgo.editor.compare_delta",
            "stratafront_wgo.editor.compare_prev",
            "stratafront_wgo.editor.compare_next",
            "stratafront_wgo.editor.water_wind_traces_short",
            "stratafront_wgo.editor.water_wind_traces.help",
            "stratafront_wgo.editor.water_wind_traces.search_alias",
            "stratafront_wgo.editor.springs_enabled.help",
            "stratafront_wgo.editor.springs_enabled.search_alias",
            "stratafront_wgo.editor.springs_frequency.help",
            "stratafront_wgo.editor.springs_frequency.search_alias",
            "stratafront_wgo.editor.springs_scale.help",
            "stratafront_wgo.editor.springs_scale.search_alias",
            "stratafront_wgo.editor.gullies_enabled.help",
            "stratafront_wgo.editor.gullies_enabled.search_alias",
            "stratafront_wgo.editor.gullies_frequency.help",
            "stratafront_wgo.editor.gullies_frequency.search_alias",
            "stratafront_wgo.editor.gullies_scale.help",
            "stratafront_wgo.editor.gullies_scale.search_alias",
            "stratafront_wgo.editor.dry_streams_enabled.help",
            "stratafront_wgo.editor.dry_streams_enabled.search_alias",
            "stratafront_wgo.editor.dry_streams_frequency.help",
            "stratafront_wgo.editor.dry_streams_frequency.search_alias",
            "stratafront_wgo.editor.dry_streams_scale.help",
            "stratafront_wgo.editor.dry_streams_scale.search_alias"
        }) {
            assertTrue(en.has(extraKey), "Missing en_us translation for " + extraKey);
            assertTrue(ru.has(extraKey), "Missing ru_ru translation for " + extraKey);
        }
    }

    @Test
    void jungleFernsAreSearchableReversibleAndIndependentOfLivingWorld() {
        var flag = AtlasParameter.JUNGLE_FERNS;
        assertTrue(flag.isToggle());
        assertTrue(AtlasParameter.Tab.FORESTS.parameters().contains(flag));
        for (String query : List.of("Папоротники", "Jungle ferns", "jungle_ferns",
                "Подлесок джунглей", "Understory patches")) {
            assertEquals(flag, AtlasParameterSearch.search(query).getFirst());
        }
        assertFalse(TerrainSettings.defaults().options().containsKey("jungle_ferns"));
        for (var preset : AtlasPreset.values()) {
            assertEquals(1.0, flag.read(preset.settings(), null), preset.name());
            var base = AtlasParameter.JUNGLE_SOIL.write(flag.write(preset.settings(), null, 0), null, 0);
            var living = new AtlasLivingEffects(base, true);
            assertFalse(living.locks(flag));
            assertEquals(0, flag.read(living.effective(), null));
            var on = flag.write(base, null, 1);
            assertEquals(1, flag.read(living.withBase(on).effective(), null));
            assertEquals(List.of(new AtlasCompare.Difference(flag, null, 0, 1)), AtlasCompare.diff(base, on));
            assertEquals(base, flag.write(on, null, 0));
            assertEquals(0, AtlasParameter.JUNGLE_SOIL.read(on, null));
            var both = AtlasParameter.JUNGLE_SOIL.write(on, null, 1);
            assertEquals(1, flag.read(both, null));
            assertEquals(1, AtlasParameter.JUNGLE_SOIL.read(flag.write(both, null, 0), null));
        }
    }

    @Test
    void jungleSoilIsSearchableReversibleAndIndependentOfLivingWorld() {
        var flag = AtlasParameter.JUNGLE_SOIL;
        assertTrue(flag.isToggle());
        assertTrue(AtlasParameter.Tab.FORESTS.parameters().contains(flag));
        for (String query : List.of("Почва джунглей", "Jungle soil", "jungle_soil",
                "Грунт тропического леса", "Tropical forest floor")) {
            assertEquals(flag, AtlasParameterSearch.search(query).getFirst());
        }
        assertFalse(TerrainSettings.defaults().options().containsKey("jungle_soil"));
        for (var preset : AtlasPreset.values()) {
            assertEquals(1.0, flag.read(preset.settings(), null), preset.name());
            var base = flag.write(preset.settings(), null, 0);
            var living = new AtlasLivingEffects(base, true);
            assertFalse(living.locks(flag));
            assertEquals(0, flag.read(living.effective(), null));
            var on = flag.write(base, null, 1);
            assertEquals(1, flag.read(living.withBase(on).effective(), null));
            assertEquals(List.of(new AtlasCompare.Difference(flag, null, 0, 1)), AtlasCompare.diff(base, on));
            assertEquals(base, flag.write(on, null, 0));
        }
    }

    @Test
    void localBouldersAreOptionalForEveryPresetAndEveryLivingState() {
        var flag = AtlasParameter.LOCAL_BOULDERS;
        assertTrue(flag.isToggle());
        assertTrue(AtlasParameter.Tab.RELIEF.parameters().contains(flag));
        for (String query : List.of("Местные валуны", "Камень места", "Local boulders", "local_boulders",
                "Гранит и диорит валунов", "Granite and diorite boulders")) {
            assertEquals(flag, AtlasParameterSearch.search(query).getFirst());
        }
        assertFalse(TerrainSettings.defaults().options().containsKey("local_boulders"));
        for (var preset : AtlasPreset.values()) {
            assertEquals(1.0, flag.read(preset.settings(), null), preset.name());
            var base = flag.write(preset.settings(), null, 0);
            assertFalse(base.options().containsKey("local_boulders"));
            var on = flag.write(base, null, 1);
            for (boolean active : new boolean[]{true, false}) {
                var living = new AtlasLivingEffects(base, active);
                assertFalse(living.locks(flag));
                assertTrue(living.automaticBoulders());
                assertEquals(active ? 1 : 0, flag.read(living.effective(), null));
                assertEquals(1, flag.read(living.withBase(on).effective(), null));
            }
            assertEquals(List.of(new AtlasCompare.Difference(flag, null, 0, 1)), AtlasCompare.diff(base, on));
            assertEquals(base, flag.write(on, null, 0));
        }
    }

    @Test
    void dryHollowsAreSearchableButNotPartOfLivingWorld() {
        var flag = AtlasParameter.DRY_HOLLOWS;
        assertTrue(flag.isToggle());
        var relief = AtlasParameter.Tab.RELIEF.parameters();
        assertEquals(relief.indexOf(AtlasParameter.DUNE_HEIGHT) + 1, relief.indexOf(flag));
        for (String query : List.of("Сухие ложбины", "Dry hollows", "dry_hollows",
                "Песчаник и терракота в пустыне", "Desert sandstone and terracotta")) {
            assertEquals(flag, AtlasParameterSearch.search(query).getFirst());
        }
        assertFalse(TerrainSettings.defaults().options().containsKey("dry_hollows"));
        for (var preset : AtlasPreset.values()) {
            assertEquals(1.0, flag.read(preset.settings(), null), preset.name());
            var base = flag.write(preset.settings(), null, 0);
            var living = new AtlasLivingEffects(base, true);
            assertFalse(living.locks(flag));
            assertEquals(0, flag.read(living.effective(), null));
            var on = flag.write(base, null, 1);
            assertEquals(1, flag.read(living.withBase(on).effective(), null));
            assertEquals(List.of(new AtlasCompare.Difference(flag, null, 0, 1)), AtlasCompare.diff(base, on));
            assertEquals(base, flag.write(on, null, 0));
        }

        var settings = flag.write(TerrainSettings.defaults(), null, 1);
        var flat = AtlasParameter.DUNE_HEIGHT.write(settings, null, 0);
        var terrain = new TerrainEngine(-7282931717569368816L, flat);
        var mask = new DryHollows(-7282931717569368816L, flat, terrain.bounds().seaLevel());
        var site = terrain.sample(-48448, 55488);
        assertEquals(DryHollows.Mark.KEEP, mask.sample(-48448, 55488, site));
    }

    @Test
    void flowerDriftsAreSearchableIndependentAndOffInEveryPreset() {
        var drifts = AtlasParameter.NATURAL_MEADOWS;
        var density = AtlasParameter.MEADOW_FLOWERS;
        var plants = AtlasParameter.Tab.PLANTS.parameters();
        assertTrue(drifts.isToggle());
        assertFalse(drifts.accepts(0.5));
        assertFalse(density.isToggle());
        assertTrue(plants.contains(drifts));
        assertEquals(plants.indexOf(drifts) + 1, plants.indexOf(density));
        for (String query : new String[]{"Цветы группами", "Flower drifts", "Естественные цветочные луга",
                "Natural wildflower meadows", "natural_meadows"}) {
            assertEquals(drifts, AtlasParameterSearch.search(query).getFirst());
        }
        assertEquals(density, AtlasParameterSearch.search("Луговые цветы").getFirst());
        assertEquals(density, AtlasParameterSearch.search("Meadow flowers").getFirst());
        assertFalse(TerrainSettings.defaults().naturalMeadowsEnabled());
        for (var preset : AtlasPreset.values()) {
            assertTrue(preset.settings().naturalMeadowsEnabled(), preset.name());
            var base = drifts.write(preset.settings(), null, 0);
            assertFalse(base.naturalMeadowsEnabled(), preset.name());
            assertFalse(base.options().containsKey("natural_meadows"), preset.name());
            var on = drifts.write(base, null, 1);
            assertTrue(on.naturalMeadowsEnabled());
            assertEquals(density.read(base, null), density.read(on, null));
            assertEquals(List.of(new AtlasCompare.Difference(drifts, null, 0, 1)), AtlasCompare.diff(base, on));
            assertEquals(base, drifts.write(on, null, 0));
        }
    }

    @Test
    void microgeomorphologyParametersAreSearchableInBothLanguagesAndConfiguredInAllPresets() {
        var details = AtlasParameter.Tab.DETAILS.parameters();
        for (var p : new AtlasParameter[]{
            AtlasParameter.SPRINGS_ENABLED, AtlasParameter.SPRINGS_FREQUENCY, AtlasParameter.SPRINGS_SCALE,
            AtlasParameter.GULLIES_ENABLED, AtlasParameter.GULLIES_FREQUENCY, AtlasParameter.GULLIES_SCALE,
            AtlasParameter.DRY_STREAMS_ENABLED, AtlasParameter.DRY_STREAMS_FREQUENCY, AtlasParameter.DRY_STREAMS_SCALE
        }) {
            assertTrue(details.contains(p), p.name() + " must be in DETAILS tab");
        }
        assertTrue(AtlasParameter.SPRINGS_ENABLED.isToggle());
        assertTrue(AtlasParameter.GULLIES_ENABLED.isToggle());
        assertTrue(AtlasParameter.DRY_STREAMS_ENABLED.isToggle());
        assertFalse(AtlasParameter.SPRINGS_FREQUENCY.isToggle());
        assertFalse(AtlasParameter.SPRINGS_SCALE.isToggle());

        assertEquals(AtlasParameter.SPRINGS_ENABLED, AtlasParameterSearch.search("Родники").getFirst());
        assertEquals(AtlasParameter.SPRINGS_ENABLED, AtlasParameterSearch.search("Natural springs").getFirst());
        assertEquals(AtlasParameter.GULLIES_ENABLED, AtlasParameterSearch.search("Эрозионные канавки").getFirst());
        assertEquals(AtlasParameter.GULLIES_ENABLED, AtlasParameterSearch.search("Erosion gullies").getFirst());
        assertEquals(AtlasParameter.DRY_STREAMS_ENABLED, AtlasParameterSearch.search("Высохшие ручьи").getFirst());
        assertEquals(AtlasParameter.DRY_STREAMS_ENABLED, AtlasParameterSearch.search("Dry streams").getFirst());

        assertFalse(TerrainSettings.defaults().microgeomorphologyEnabled());
        for (var preset : AtlasPreset.values()) {
            var s = preset.settings();
            assertTrue(s.springsEnabled(), preset.name());
            assertTrue(s.gulliesEnabled(), preset.name());
            assertTrue(s.dryStreamsEnabled(), preset.name());
            assertTrue(s.springsFrequency() > 0.0 && s.springsScale() > 0.0, preset.name());
            assertTrue(s.gulliesFrequency() > 0.0 && s.gulliesScale() > 0.0, preset.name());
            assertTrue(s.dryStreamsFrequency() > 0.0 && s.dryStreamsScale() > 0.0, preset.name());
        }
    }

    @Test
    void waterWindTracesIsSearchableIndependentOfLivingWorldAndDiffsCleanly() {
        var flag = AtlasParameter.WATER_WIND_TRACES;
        assertTrue(flag.isToggle());
        assertTrue(AtlasParameter.Tab.DETAILS.parameters().contains(flag));
        for (String query : List.of("Следы воды и ветра", "Water & wind traces", "water_wind_traces",
                "старая терраса", "old river terrace")) {
            assertEquals(flag, AtlasParameterSearch.search(query).getFirst(), "Query failed: " + query);
        }
        assertFalse(TerrainSettings.defaults().waterWindTracesEnabled());
        for (var preset : AtlasPreset.values()) {
            var base = preset.settings();
            assertTrue(base.waterWindTracesEnabled(), preset.name());
            var living = new AtlasLivingEffects(base, true);
            assertFalse(living.locks(flag));
            assertEquals(1, flag.read(living.effective(), null));
            var off = flag.write(base, null, 0);
            assertFalse(off.waterWindTracesEnabled());
            assertEquals(0, flag.read(living.withBase(off).effective(), null));
            assertEquals(List.of(new AtlasCompare.Difference(flag, null, 1, 0)), AtlasCompare.diff(base, off));
            assertEquals(base, flag.write(off, null, 1));
        }
    }

    @Test
    void newCaveAndWaterfallParametersPersistThroughAtlas() {
        TerrainSettings settings = TerrainSettings.defaults();
        settings = AtlasParameter.CAVE_ROOF_COVER.write(settings, BiomeKind.PLAINS, 20);
        settings = AtlasParameter.CAVE_WATER_BUFFER.write(settings, BiomeKind.PLAINS, 10);
        settings = AtlasParameter.MEGACAVERN_SCALE.write(settings, BiomeKind.PLAINS, 640);
        settings = AtlasParameter.ENTRANCE_MEGA_CHANCE.write(settings, BiomeKind.PLAINS, 0.35);
        settings = AtlasParameter.WATERFALL_POOL_RADIUS.write(settings, BiomeKind.PLAINS, 22);
        settings = AtlasParameter.WATERFALL_PRESSURE.write(settings, BiomeKind.PLAINS, 1.8);
        settings = AtlasParameter.FALL_CHANCE.write(settings, BiomeKind.PLAINS, 0.65);

        assertEquals(20, AtlasParameter.CAVE_ROOF_COVER.read(settings, BiomeKind.PLAINS), 1e-9);
        assertEquals(10, AtlasParameter.CAVE_WATER_BUFFER.read(settings, BiomeKind.PLAINS), 1e-9);
        assertEquals(640, AtlasParameter.MEGACAVERN_SCALE.read(settings, BiomeKind.PLAINS), 1e-9);
        assertEquals(0.35, AtlasParameter.ENTRANCE_MEGA_CHANCE.read(settings, BiomeKind.PLAINS), 1e-9);
        assertEquals(22, AtlasParameter.WATERFALL_POOL_RADIUS.read(settings, BiomeKind.PLAINS), 1e-9);
        assertEquals(1.8, AtlasParameter.WATERFALL_PRESSURE.read(settings, BiomeKind.PLAINS), 1e-9);
        assertEquals(0.65, AtlasParameter.FALL_CHANCE.read(settings, BiomeKind.PLAINS), 1e-9);
    }

    @Test
    void signedMinMaxHeightsAndZoneControlsRoundTripThroughAtlasAndCodec() {
        TerrainSettings settings = TerrainSettings.defaults();
        settings = AtlasParameter.DEEPSLATE_Y.write(settings, BiomeKind.PLAINS, -32);
        settings = AtlasParameter.FAULT_MIN_Y.write(settings, BiomeKind.PLAINS, -200);
        settings = AtlasParameter.MANTLE_MAX_Y.write(settings, BiomeKind.PLAINS, 24);
        settings = AtlasParameter.LAVA_LAKE_MAX_Y.write(settings, BiomeKind.PLAINS, 90);
        settings = AtlasParameter.GLACIAL_CAVE_MIN_Y.write(settings, BiomeKind.PLAINS, 120);
        settings = AtlasParameter.CAVE_RIVER_PROTECTION.write(settings, BiomeKind.PLAINS, 1.5);
        settings = AtlasParameter.CAVE_ZONE_COLD_THRESHOLD.write(settings, BiomeKind.PLAINS, -0.45);
        settings = AtlasParameter.CAVE_ZONE_MEGA_DIAMOND.write(settings, BiomeKind.PLAINS, 0.08);

        var encoded = TerrainSettings.CODEC.encodeStart(com.mojang.serialization.JsonOps.INSTANCE, settings)
            .getOrThrow(IllegalStateException::new);
        TerrainSettings decoded = TerrainSettings.CODEC.parse(com.mojang.serialization.JsonOps.INSTANCE, encoded)
            .getOrThrow(IllegalStateException::new);

        assertEquals(-32, AtlasParameter.DEEPSLATE_Y.read(decoded, BiomeKind.PLAINS), 1e-9);
        assertEquals(-200, AtlasParameter.FAULT_MIN_Y.read(decoded, BiomeKind.PLAINS), 1e-9);
        assertEquals(24, AtlasParameter.MANTLE_MAX_Y.read(decoded, BiomeKind.PLAINS), 1e-9);
        assertEquals(90, AtlasParameter.LAVA_LAKE_MAX_Y.read(decoded, BiomeKind.PLAINS), 1e-9);
        assertEquals(120, AtlasParameter.GLACIAL_CAVE_MIN_Y.read(decoded, BiomeKind.PLAINS), 1e-9);
        assertEquals(1.5, AtlasParameter.CAVE_RIVER_PROTECTION.read(decoded, BiomeKind.PLAINS), 1e-9);
        assertEquals(-0.45, AtlasParameter.CAVE_ZONE_COLD_THRESHOLD.read(decoded, BiomeKind.PLAINS), 1e-9);
        assertEquals(0.08, AtlasParameter.CAVE_ZONE_MEGA_DIAMOND.read(decoded, BiomeKind.PLAINS), 1e-9);
    }

    @Test
    void temperatureModesAndBandLengthAreSearchableAndValidatedInAtlas() {
        TerrainSettings base = TerrainSettings.defaults();
        for (int mode = 0; mode <= 3; mode++) {
            assertTrue(AtlasParameter.TEMPERATURE_MODE.accepts(mode));
            TerrainSettings updated = AtlasParameter.TEMPERATURE_MODE.write(base, null, mode);
            updated = AtlasParameter.TEMPERATURE_BAND_LENGTH.write(updated, null, 12000.0);
            assertEquals(mode, AtlasParameter.TEMPERATURE_MODE.read(updated, null), 1e-9);
            assertEquals(12000.0, AtlasParameter.TEMPERATURE_BAND_LENGTH.read(updated, null), 1e-9);
        }
        for (double bad : new double[]{-1.0, 0.5, 4.0}) {
            assertFalse(AtlasParameter.TEMPERATURE_MODE.accepts(bad));
        }
        assertEquals(AtlasParameter.TEMPERATURE_MODE, AtlasParameterSearch.search("temperature_mode").getFirst());
        assertEquals(AtlasParameter.TEMPERATURE_BAND_LENGTH, AtlasParameterSearch.search("temperature_band_length").getFirst());
    }

    private static JsonObject loadLang(String resource) throws Exception {
        try (InputStream stream = AtlasParameterTest.class.getResourceAsStream(resource)) {
            assertNotNull(stream, "Missing resource: " + resource);
            return JsonParser.parseReader(new InputStreamReader(stream, StandardCharsets.UTF_8)).getAsJsonObject();
        }
    }
}
