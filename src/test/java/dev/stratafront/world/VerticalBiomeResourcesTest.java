package dev.stratafront.world;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class VerticalBiomeResourcesTest {
    private static final String BIOMES = "/data/stratafront_wgo/worldgen/biome/";
    private static final String TAGS = "/data/minecraft/tags/worldgen/biome/";
    private static final String LANG = "/assets/stratafront_wgo/lang/";
    private static final List<String> ZONES = List.of("wet", "dry");

    @Test
    void caveDefinitionsHaveMatchingCommonOresAndLocalSpawnRules() throws IOException {
        // Shield derives from 26.3 taiga; keep its shared economic ores in feature order.
        List<String> expected = new ArrayList<>();
        for (var entry : json(BIOMES + "shield.json").getAsJsonArray("features").get(6).getAsJsonArray()) {
            String id = entry.getAsString();
            if (id.matches("minecraft:ore_(coal|iron|gold|redstone|diamond|lapis|copper)(_.*)?")) expected.add(id);
        }
        assertEquals(16, expected.size());
        for (String zone : ZONES) {
            String name = zone + "_caves";
            JsonObject data = json(BIOMES + name + ".json");
            assertEquals(0, data.getAsJsonArray("carvers").size());
            var features = data.getAsJsonArray("features");
            assertEquals(7, features.size());
            for (int step = 0; step < 6; step++) assertEquals(0, features.get(step).getAsJsonArray().size());
            List<String> actual = new ArrayList<>();
            features.get(6).getAsJsonArray().forEach(x -> actual.add(x.getAsString()));
            assertEquals(expected, actual, name);

            var spawns = data.getAsJsonObject("attributes").getAsJsonObject("minecraft:gameplay/natural_mob_spawns")
                .getAsJsonObject("argument").getAsJsonObject("spawns_by_category");
            assertTrue(spawns.getAsJsonArray("ambient").size() > 0);
            assertTrue(spawns.getAsJsonArray("monster").size() > 0);
            assertEquals(zone.equals("wet"), spawns.has("underground_water_creature"));
            assertFalse(spawns.has("creature"));
            for (String lang : List.of("ru_ru", "en_us")) {
                assertFalse(json(LANG + lang + ".json").get("biome.stratafront_wgo." + name).getAsString().isBlank());
            }
        }
    }

    @Test
    void caveTagsDoNotRequireExternalModsOrAddVillageEligibility() throws IOException {
        for (String zone : ZONES) {
            var extension = json("/data/stratafront_wgo/tags/worldgen/biome/vertical/" + zone + ".json");
            assertFalse(extension.get("replace").getAsBoolean());
            assertEquals(0, extension.getAsJsonArray("values").size());
            var id = new JsonPrimitive("stratafront_wgo:" + zone + "_caves");
            for (String path : List.of("is_overworld", "has_structure/mineshaft", "has_structure/trial_chambers",
                    "stronghold_biased_to")) {
                var tag = json(TAGS + path + ".json");
                assertFalse(tag.get("replace").getAsBoolean());
                assertTrue(tag.getAsJsonArray("values").contains(id), path);
            }
            for (String path : List.of("village_plains", "village_taiga", "village_desert")) {
                assertFalse(json(TAGS + "has_structure/" + path + ".json").getAsJsonArray("values").contains(id));
            }
        }
    }

    @Test
    void welcomeScreenHasMatchingRuEnKeysAndNoBundledModIcons() throws IOException {
        String prefix = "stratafront_wgo.welcome.";
        var ru = json(LANG + "ru_ru.json");
        var en = json(LANG + "en_us.json");
        var ruKeys = ru.keySet().stream().filter(k -> k.startsWith(prefix)).collect(java.util.stream.Collectors.toSet());
        var enKeys = en.keySet().stream().filter(k -> k.startsWith(prefix)).collect(java.util.stream.Collectors.toSet());
        assertEquals(enKeys, ruKeys, "RU and EN welcome keys must match exactly");
        assertTrue(ruKeys.size() >= 25, "Welcome screen must include recommended & incompatible mod copy");
        for (var strings : List.of(ru, en)) {
            assertTrue(strings.get(prefix + "incompat.detected").getAsString().contains("%s"));
            assertTrue(strings.get(prefix + "tab.performance").getAsString().contains("%s"));
            assertTrue(strings.get(prefix + "tab.immersion").getAsString().contains("%s"));
            assertTrue(strings.has(prefix + "mod.seedgen_vulkanite"), "Missing Seedgen Vulkanite welcome entry");
            assertFalse(strings.has(prefix + "mod.warpgen"), "WarpGen must be removed from welcome screen");
        }
        // Custom 360-degree panorama must be bundled, while mod list stays icon-free
        for (int face = 0; face < 6; face++) {
            assertNotNull(VerticalBiomeResourcesTest.class.getResourceAsStream(
                "/assets/minecraft/textures/gui/title/background/panorama_" + face + ".png"), "Missing panorama_" + face);
        }
        assertNull(VerticalBiomeResourcesTest.class.getResourceAsStream("/assets/stratafront_wgo/textures/gui/mods/voxy.png"));
    }

    private static JsonObject json(String path) throws IOException {
        try (var stream = VerticalBiomeResourcesTest.class.getResourceAsStream(path)) {
            assertNotNull(stream, path);
            return JsonParser.parseReader(new InputStreamReader(stream, StandardCharsets.UTF_8)).getAsJsonObject();
        }
    }
}
