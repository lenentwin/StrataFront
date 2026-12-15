package dev.stratafront.client;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.stratafront.Stratafront;
import dev.stratafront.terrain.TerrainSettings;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import net.minecraft.resources.Identifier;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class CreateWorldPresetsTest {

    @Test
    void quickPresetsExposeExactlyTheSixNonBasePresets() {
        List<AtlasPreset> quick = CreateWorldPresets.QUICK_PRESETS;
        assertEquals(6, quick.size(), "CreateWorldScreen must expose exactly 6 ready-made presets");
        assertEquals(List.of(
            AtlasPreset.CHILL,
            AtlasPreset.SMALL_WORLD,
            AtlasPreset.EXTENDED,
            AtlasPreset.GIGAPHILIA,
            AtlasPreset.EXTREME_HILLS,
            AtlasPreset.INFINITE_PLAINS
        ), quick);
        assertFalse(quick.contains(AtlasPreset.STRATAFRONT));
        assertEquals(AtlasPreset.values().length - 1, new HashSet<>(quick).size());
    }

    @Test
    void allSevenPresetsAreUniquelyDetectedAndCustomSettingsReturnNull() {
        for (AtlasPreset preset : AtlasPreset.values()) {
            AtlasPreset detected = CreateWorldPresets.detectPreset(preset.settings(), preset.heightTier());
            assertEquals(preset, detected, "Must uniquely detect " + preset.name());
        }

        // Wrong height tier does not falsely match the preset
        assertNull(CreateWorldPresets.detectPreset(AtlasPreset.SMALL_WORLD.settings(), AtlasHeightTier.ABYSS_4K));

        // Customized terrain parameters return null (displayed as Custom)
        TerrainSettings modified = AtlasParameter.MOUNTAINS.write(AtlasPreset.STRATAFRONT.settings(), null, 999);
        assertNull(CreateWorldPresets.detectPreset(modified, AtlasPreset.STRATAFRONT.heightTier()));
    }

    @Test
    void heightTierDimensionLookupRequiresStratafrontNamespace() {
        assertEquals(Optional.of(AtlasHeightTier.STANDARD),
            AtlasHeightTier.fromDimensionId(Stratafront.id("overworld")));
        assertEquals(Optional.of(AtlasHeightTier.OLYMPUS_6K),
            AtlasHeightTier.fromDimensionId(Stratafront.id("overworld_olympus")));
        assertTrue(AtlasHeightTier.fromDimensionId(Identifier.withDefaultNamespace("overworld")).isEmpty(),
            "minecraft:overworld must not match StrataFront preset tier");
        assertTrue(AtlasHeightTier.fromDimensionId(Identifier.fromNamespaceAndPath("othermod", "overworld_olympus")).isEmpty(),
            "Third-party namespace with colliding path must not match StrataFront preset tier");
        assertTrue(AtlasHeightTier.fromDimensionId(null).isEmpty());
    }

    @Test
    void toggleQuickPresetSelectsAndResetsToBaseStrataFront() {
        for (AtlasPreset preset : CreateWorldPresets.QUICK_PRESETS) {
            assertEquals(preset, CreateWorldPresets.toggleQuickPreset(AtlasPreset.STRATAFRONT, preset));
            assertEquals(preset, CreateWorldPresets.toggleQuickPreset(null, preset));
            assertEquals(AtlasPreset.STRATAFRONT, CreateWorldPresets.toggleQuickPreset(preset, preset),
                "Clicking active " + preset.name() + " must return to base StrataFront");
        }
        assertEquals(AtlasPreset.SMALL_WORLD,
            CreateWorldPresets.toggleQuickPreset(AtlasPreset.CHILL, AtlasPreset.SMALL_WORLD));
    }

    @Test
    void cyclePresetWrapsCleanlyForwardAndBackward() {
        AtlasPreset[] all = AtlasPreset.values();
        AtlasPreset cursor = AtlasPreset.STRATAFRONT;
        for (int i = 1; i <= all.length; i++) {
            cursor = CreateWorldPresets.cyclePreset(cursor, false);
            assertEquals(all[i % all.length], cursor);
        }
        assertEquals(AtlasPreset.STRATAFRONT, cursor);

        for (int i = all.length - 1; i >= 0; i--) {
            cursor = CreateWorldPresets.cyclePreset(cursor, true);
            assertEquals(all[i], cursor);
        }
        assertEquals(AtlasPreset.STRATAFRONT, cursor);

        assertEquals(AtlasPreset.STRATAFRONT, CreateWorldPresets.cyclePreset(null, false));
        assertEquals(AtlasPreset.INFINITE_PLAINS, CreateWorldPresets.cyclePreset(null, true));
    }

    @Test
    void quickPresetGridAlignsToWorldTabWidthAndFitsMinimumScreenHeight() {
        assertEquals(CreateWorldPresets.WORLD_TAB_WIDTH, CreateWorldPresets.gridWidth(),
            "3x2 preset grid must match WorldTab 310px width");
        assertEquals(44, CreateWorldPresets.gridHeight());

        // Minimum MC 854x480 at GUI scale 2 -> 427x240, tab area height = 240 - 24 (header) - 33 (footer) = 183px
        int minTabAreaHeight = 183;
        int gameTabHeight = 33 + 8 + 20 + 8 + 20 + 8 + 20 + 8 + CreateWorldPresets.GAME_TAB_BUTTON_HEIGHT;
        int worldTabHeight = 20 + 8 + CreateWorldPresets.gridHeight() + 8 + 33 + 8 + 44;
        assertTrue(gameTabHeight <= minTabAreaHeight, "GameTab height " + gameTabHeight + " exceeds " + minTabAreaHeight);
        assertTrue(worldTabHeight <= minTabAreaHeight, "WorldTab height " + worldTabHeight + " exceeds " + minTabAreaHeight);
    }

    @Test
    void localizationKeysAndMixinRegistrationAreCompleteAndSymmetric() throws IOException {
        JsonObject en = loadJson("/assets/stratafront_wgo/lang/en_us.json");
        JsonObject ru = loadJson("/assets/stratafront_wgo/lang/ru_ru.json");
        assertEquals(en.keySet(), ru.keySet(), "en_us.json and ru_ru.json must have identical key sets");

        String[] requiredKeys = {
            "stratafront_wgo.create_world.preset_button",
            "stratafront_wgo.create_world.preset_default",
            "stratafront_wgo.create_world.preset_custom",
            "stratafront_wgo.create_world.preset_custom.desc",
            "stratafront_wgo.create_world.preset_off",
            "stratafront_wgo.create_world.preset_only_stratafront",
            "stratafront_wgo.create_world.preset_cycle_hint",
            "stratafront_wgo.create_world.preset_click_reset"
        };
        for (String key : requiredKeys) {
            assertTrue(en.has(key) && !en.get(key).getAsString().isBlank(), "Missing EN key: " + key);
            assertTrue(ru.has(key) && !ru.get(key).getAsString().isBlank(), "Missing RU key: " + key);
        }

        JsonObject mixins = loadJson("/stratafront.mixins.json");
        JsonArray client = mixins.getAsJsonArray("client");
        Set<String> registered = new HashSet<>();
        client.forEach(el -> registered.add(el.getAsString()));
        assertTrue(registered.contains("CreateWorldScreenMixin"));
        assertTrue(registered.contains("CreateWorldGameTabMixin"));
        assertTrue(registered.contains("CreateWorldWorldTabMixin"));
        assertTrue(registered.contains("WorldCreationUiMixin"));
    }

    private static JsonObject loadJson(String path) throws IOException {
        try (var stream = CreateWorldPresetsTest.class.getResourceAsStream(path)) {
            assertNotNull(stream, "Missing resource: " + path);
            return JsonParser.parseReader(new InputStreamReader(stream, StandardCharsets.UTF_8)).getAsJsonObject();
        }
    }
}
