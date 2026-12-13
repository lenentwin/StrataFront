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
    void localCompatibilityNoticeHasNoPromoCopyOrIconMetadata() throws IOException {
        assertFalse(json("/fabric.mod.json").has("icon"));
        String prefix = "stratafront_wgo.welcome.";
        for (String lang : List.of("ru_ru", "en_us")) {
            var strings = json(LANG + lang + ".json");
            assertEquals(Set.of("title", "incompat.detected", "advice", "ignore", "dont_show"),
                strings.keySet().stream().filter(k -> k.startsWith(prefix)).map(k -> k.substring(prefix.length()))
                    .collect(java.util.stream.Collectors.toSet()));
            assertTrue(strings.get(prefix + "incompat.detected").getAsString().contains("%s"));
        }
    }

    private static JsonObject json(String path) throws IOException {
        try (var stream = VerticalBiomeResourcesTest.class.getResourceAsStream(path)) {
            assertNotNull(stream, path);
            return JsonParser.parseReader(new InputStreamReader(stream, StandardCharsets.UTF_8)).getAsJsonObject();
        }
    }
}
