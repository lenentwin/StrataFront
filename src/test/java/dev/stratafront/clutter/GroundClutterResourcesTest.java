package dev.stratafront.clutter;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.zip.ZipFile;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class GroundClutterResourcesTest {
    private static final String[] PEBBLE_IDS = {
        "stone_pebbles", "river_pebbles", "mossy_pebbles", "deepslate_pebbles", "sandstone_pebbles"
    };
    private static final String[] SCATTER4_IDS = {
        "fallen_twigs", "pinecones", "seashells"
    };
    private static final String[] REED_IDS = {
        "reed", "cattail"
    };
    private static final Set<String> VERIFIED_VANILLA_BLOCK_TEXTURES = Set.of(
        "minecraft:block/stone", "minecraft:block/andesite", "minecraft:block/cobblestone",
        "minecraft:block/gravel", "minecraft:block/tuff", "minecraft:block/calcite",
        "minecraft:block/mossy_cobblestone", "minecraft:block/moss_block",
        "minecraft:block/deepslate", "minecraft:block/cobbled_deepslate",
        "minecraft:block/sandstone_top", "minecraft:block/sandstone_bottom", "minecraft:block/terracotta",
        "minecraft:block/oak_log", "minecraft:block/spruce_log", "minecraft:block/dark_oak_log",
        "minecraft:block/bone_block_side", "minecraft:block/pink_terracotta", "minecraft:block/white_terracotta",
        "minecraft:block/green_terracotta", "minecraft:block/lime_terracotta", "minecraft:block/bamboo_stalk",
        "minecraft:block/stripped_oak_log", "minecraft:block/hay_block_side", "minecraft:block/packed_mud",
        "minecraft:block/brown_terracotta", "minecraft:block/stripped_dark_oak_log"
    );

    @Test
    void allClutterBlocksHaveValid3dModelsBlockstatesLootRecipesAndLang() throws Exception {
        JsonObject en = loadJson("/assets/stratafront_wgo/lang/en_us.json");
        JsonObject ru = loadJson("/assets/stratafront_wgo/lang/ru_ru.json");
        Path clientJar = Path.of(System.getProperty("user.home"), ".gradle", "caches", "fabric-loom", "26.3", "minecraft-client.jar");
        ZipFile vanillaZip = Files.isRegularFile(clientJar) ? new ZipFile(clientJar.toFile()) : null;
        try {
            for (String id : PEBBLE_IDS) {
                verifyClutterSet(id, 8, en, ru, vanillaZip);
            }
            for (String id : SCATTER4_IDS) {
                verifyClutterSet(id, 4, en, ru, vanillaZip);
            }
            for (String id : REED_IDS) {
                verifyReedSet(id, en, ru, vanillaZip);
            }
        } finally {
            if (vanillaZip != null) {
                vanillaZip.close();
            }
        }
    }

    private static void verifyClutterSet(String id, int maxCount, JsonObject en, JsonObject ru, ZipFile vanillaZip) throws Exception {
        String langKey = "block.stratafront_wgo." + id;
        assertTrue(en.has(langKey), "Missing EN translation: " + langKey);
        assertTrue(ru.has(langKey), "Missing RU translation: " + langKey);

        JsonObject blockstate = loadJson("/assets/stratafront_wgo/blockstates/" + id + ".json");
        JsonObject variants = blockstate.getAsJsonObject("variants");
        assertNotNull(variants, id + " missing variants");
        for (int c = 1; c <= maxCount; c++) {
            for (String wet : new String[]{"false", "true"}) {
                String key = "count=" + c + ",waterlogged=" + wet;
                assertTrue(variants.has(key), id + " missing state " + key);
                JsonArray choices = variants.getAsJsonArray(key);
                assertEquals(12, choices.size(), id + " expected 12 layout*rotation variants for " + key);
            }
            for (int v = 0; v < 3; v++) {
                JsonObject model = loadJson("/assets/stratafront_wgo/models/block/" + id + "_" + c + "_v" + v + ".json");
                JsonArray elements = model.getAsJsonArray("elements");
                assertNotNull(elements, id + " model missing elements");
                assertTrue(elements.size() >= c, id + " count=" + c + " v" + v + " should have >= " + c + " 3D cuboids");
                JsonObject textures = model.getAsJsonObject("textures");
                assertNotNull(textures, id + " model missing textures");
                for (String texKey : textures.keySet()) {
                    String ref = textures.get(texKey).getAsString();
                    assertTrue(VERIFIED_VANILLA_BLOCK_TEXTURES.contains(ref),
                        "Unverified texture " + ref + " referenced by " + id + " (" + texKey + ")");
                    if (vanillaZip != null && ref.startsWith("minecraft:")) {
                        String entryPath = "assets/minecraft/textures/" + ref.substring("minecraft:".length()) + ".png";
                        assertNotNull(vanillaZip.getEntry(entryPath),
                            "Missing vanilla PNG " + entryPath + " in minecraft-client.jar for " + id);
                    }
                }
                for (JsonElement el : elements) {
                    JsonObject faces = el.getAsJsonObject().getAsJsonObject("faces");
                    for (String dir : faces.keySet()) {
                        String faceTex = faces.getAsJsonObject(dir).get("texture").getAsString();
                        assertTrue(faceTex.startsWith("#") && textures.has(faceTex.substring(1)),
                            "Unresolved face texture " + faceTex + " in " + id);
                    }
                }
            }
        }

        JsonObject itemDef = loadJson("/assets/stratafront_wgo/items/" + id + ".json");
        assertNotNull(itemDef.getAsJsonObject("model"), id + " missing item definition");
        JsonObject itemModel = loadJson("/assets/stratafront_wgo/models/item/" + id + ".json");
        assertNotNull(itemModel.getAsJsonObject("display"), id + " item model missing display transforms");

        JsonObject loot = loadJson("/data/stratafront_wgo/loot_table/blocks/" + id + ".json");
        assertEquals("minecraft:block", loot.get("type").getAsString());
        JsonArray modifiers = loot.getAsJsonArray("pools").get(0).getAsJsonObject()
            .getAsJsonArray("entries").get(0).getAsJsonObject()
            .getAsJsonArray("modifier");
        assertEquals(maxCount, modifiers.size(), id + " loot table should cover counts 2.." + maxCount + " + explosion_decay");

        JsonObject recipe = loadJson("/data/stratafront_wgo/recipe/" + id + "_craft.json");
        assertEquals("minecraft:crafting_shapeless", recipe.get("type").getAsString());
    }

    private static void verifyReedSet(String id, JsonObject en, JsonObject ru, ZipFile vanillaZip) throws Exception {
        assertTrue(en.has("block.stratafront_wgo." + id), "Missing EN block translation: " + id);
        assertTrue(ru.has("block.stratafront_wgo." + id), "Missing RU block translation: " + id);
        assertTrue(en.has("item.stratafront_wgo." + id), "Missing EN item translation: " + id);
        assertTrue(ru.has("item.stratafront_wgo." + id), "Missing RU item translation: " + id);

        JsonObject blockstate = loadJson("/assets/stratafront_wgo/blockstates/" + id + ".json");
        JsonObject variants = blockstate.getAsJsonObject("variants");
        assertNotNull(variants, id + " missing variants");
        for (int age = 0; age <= 2; age++) {
            for (int part = 0; part <= 2; part++) {
                for (int c = 1; c <= 4; c++) {
                    for (int style = 0; style < 12; style++) {
                        String key = "age=" + age + ",count=" + c + ",part=" + part + ",style=" + style;
                        assertTrue(variants.has(key), id + " missing state " + key);
                        assertTrue(variants.get(key).isJsonObject(), id + " style state must be deterministic single model: " + key);
                    }
                }
            }
        }

        String[] stages = {"young", "root", "stem", "tip"};
        for (int c = 1; c <= 4; c++) {
            for (String stage : stages) {
                for (int v = 0; v < 3; v++) {
                    JsonObject model = loadJson("/assets/stratafront_wgo/models/block/" + id + "_" + stage + "_c" + c + "_v" + v + ".json");
                    verifyModelTexturesAndElements(id + "_" + stage + "_c" + c + "_v" + v, model, c * 3, vanillaZip);
                }
            }
        }

        JsonObject itemDef = loadJson("/assets/stratafront_wgo/items/" + id + ".json");
        assertNotNull(itemDef.getAsJsonObject("model"), id + " missing item definition");
        JsonObject itemModel = loadJson("/assets/stratafront_wgo/models/item/" + id + ".json");
        assertNotNull(itemModel.getAsJsonObject("display"), id + " item model missing display");
        verifyModelTexturesAndElements(id + "_item", itemModel, 5, vanillaZip);

        // Verify Minecraft 26.3 drop-or-nothing loot table and NO crafting recipe
        JsonObject loot = loadJson("/data/stratafront_wgo/loot_table/blocks/" + id + ".json");
        assertEquals("minecraft:block", loot.get("type").getAsString());
        JsonObject entry = loot.getAsJsonArray("pools").get(0).getAsJsonObject()
            .getAsJsonArray("entries").get(0).getAsJsonObject();
        assertEquals("stratafront_wgo:" + id, entry.get("name").getAsString());
        assertEquals("minecraft:all_of", entry.getAsJsonObject("condition").get("type").getAsString());
        assertNull(GroundClutterResourcesTest.class.getResourceAsStream("/data/stratafront_wgo/recipe/" + id + "_craft.json"),
            id + " must not have a crafting recipe");
    }

    private static void verifyModelTexturesAndElements(String label, JsonObject model, int minElements, ZipFile vanillaZip) {
        JsonArray elements = model.getAsJsonArray("elements");
        assertNotNull(elements, label + " missing elements");
        assertTrue(elements.size() >= minElements, label + " should have >= " + minElements + " 3D cuboids");
        JsonObject textures = model.getAsJsonObject("textures");
        assertNotNull(textures, label + " missing textures");
        for (String texKey : textures.keySet()) {
            String ref = textures.get(texKey).getAsString();
            assertTrue(VERIFIED_VANILLA_BLOCK_TEXTURES.contains(ref),
                "Unverified texture " + ref + " referenced by " + label + " (" + texKey + ")");
            if (vanillaZip != null && ref.startsWith("minecraft:")) {
                String entryPath = "assets/minecraft/textures/" + ref.substring("minecraft:".length()) + ".png";
                assertNotNull(vanillaZip.getEntry(entryPath),
                    "Missing vanilla PNG " + entryPath + " in minecraft-client.jar for " + label);
            }
        }
        for (JsonElement el : elements) {
            JsonObject faces = el.getAsJsonObject().getAsJsonObject("faces");
            for (String dir : faces.keySet()) {
                String faceTex = faces.getAsJsonObject(dir).get("texture").getAsString();
                assertTrue(faceTex.startsWith("#") && textures.has(faceTex.substring(1)),
                    "Unresolved face texture " + faceTex + " in " + label);
            }
        }
    }

    private static JsonObject loadJson(String resource) throws Exception {
        try (InputStream stream = GroundClutterResourcesTest.class.getResourceAsStream(resource)) {
            assertNotNull(stream, "Missing generated resource: " + resource);
            return JsonParser.parseReader(new InputStreamReader(stream, StandardCharsets.UTF_8)).getAsJsonObject();
        }
    }
}
