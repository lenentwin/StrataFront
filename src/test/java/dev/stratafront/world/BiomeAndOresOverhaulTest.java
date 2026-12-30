package dev.stratafront.world;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import dev.stratafront.terrain.BiomeKind;
import dev.stratafront.terrain.CaveZones;
import dev.stratafront.terrain.TerrainEngine;
import dev.stratafront.terrain.TerrainSettings;
import dev.stratafront.terrain.WorldOption;
import java.awt.image.BufferedImage;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipFile;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class BiomeAndOresOverhaulTest {
    private static final String[] NEW_REGIONAL_BIOMES = {
        "steppe", "prairie", "mediterranean_scrubland", "tallgrass_savanna",
        "tundra", "coral_atoll", "barrier_reef", "abyssal_ocean", "volcanic_ocean"
    };
    private static final String[] CUSTOM_BIOMES = {
        "white_cliffs", "sea_cliffs", "shield", "desert_oasis",
        "bryce_hoodoos", "yosemite_valley", "tsingy_spires", "volcanic_caldera",
        "alpine_valley", "alpine_crags",
        "alder_carr", "larch_woodland",
        "steppe", "prairie", "mediterranean_scrubland", "tallgrass_savanna",
        "tundra", "coral_atoll", "barrier_reef", "abyssal_ocean", "volcanic_ocean",
        "yellowstone_basin", "salt_desert"
    };
    private static final String[] NEW_CLUTTER = {
        "red_mushroom_cluster", "brown_mushroom_cluster",
        "starfish", "coral_rubble", "driftwood_roots", "wild_berry_clump"
    };
    private static final String[] HOSTS = { "andesite", "diorite", "granite", "cobblestone" };
    private static final String[] ORES = { "coal", "iron", "copper", "gold", "redstone", "lapis", "diamond", "emerald" };

    @Test
    void customSurfaceBiomesAreValid26_3JsonAndExcludedBiomesStayAbsent() throws Exception {
        JsonObject en = loadJson("/assets/stratafront_wgo/lang/en_us.json");
        JsonObject ru = loadJson("/assets/stratafront_wgo/lang/ru_ru.json");
        JsonObject overworldTag = loadJson("/data/minecraft/tags/worldgen/biome/is_overworld.json");
        assertFalse(overworldTag.get("replace").getAsBoolean());
        Set<String> tagged = new HashSet<>();
        for (JsonElement el : overworldTag.getAsJsonArray("values")) tagged.add(el.getAsString());

        for (BiomeKind bk : BiomeKind.values()) {
            assertNotEquals("pale_garden", bk.key(), "Pale Garden must remain excluded");
        }

        for (String id : CUSTOM_BIOMES) {
            assertTrue(en.has("biome.stratafront_wgo." + id), "Missing EN biome name: " + id);
            assertTrue(ru.has("biome.stratafront_wgo." + id), "Missing RU biome name: " + id);
            assertTrue(tagged.contains("stratafront_wgo:" + id), "Custom biome missing from is_overworld tag: " + id);

            JsonObject biome = loadJson("/data/stratafront_wgo/worldgen/biome/" + id + ".json");
            assertTrue(biome.has("temperature"), id + " missing temperature");
            assertTrue(biome.has("downfall"), id + " missing downfall");
            JsonObject attrs = biome.getAsJsonObject("attributes");
            assertNotNull(attrs, id + " missing 26.3 attributes block");
            assertTrue(attrs.has("minecraft:gameplay/natural_mob_spawns"), id + " missing 26.3 natural_mob_spawns");
            assertTrue(attrs.get("minecraft:visual/sky_color").getAsString().startsWith("#"), id + " sky_color must be #hex");
            JsonObject effects = biome.getAsJsonObject("effects");
            assertTrue(effects.get("water_color").getAsString().startsWith("#"), id + " water_color must be #hex");
        }
    }

    @Test
    void woodlandsKeepTheShieldsFilteredFeatureOrderAndDistinctTints() throws Exception {
        String base = "/data/stratafront_wgo/worldgen/biome/";
        var shield = loadJson(base + "shield.json");
        // The Shield has one tree placement. StrataGenerator also suppresses vanilla lakes and springs.
        var skipped = Set.of("minecraft:lake_lava_surface", "minecraft:lake_lava_underground",
            "minecraft:spring_water", "minecraft:spring_lava", "minecraft:trees_taiga");
        var filtered = new JsonArray();
        for (var group : shield.getAsJsonArray("features")) {
            var accepted = new JsonArray();
            for (var feature : group.getAsJsonArray()) {
                if (!skipped.contains(feature.getAsString())) accepted.add(feature);
            }
            filtered.add(accepted);
        }
        var tints = new HashSet<String>();
        for (var biome : new BiomeKind[]{BiomeKind.ALDER_CARR, BiomeKind.LARCH_WOODLAND}) {
            var data = loadJson(base + biome.key() + ".json");
            assertEquals(filtered, data.getAsJsonArray("features"), biome.key());
            assertEquals(shield.get("carvers"), data.get("carvers"));
            assertEquals(shield.get("temperature"), data.get("temperature"));
            assertEquals(shield.get("downfall"), data.get("downfall"));
            for (String key : new String[]{"foliage_color", "grass_color", "water_color"}) {
                assertTrue(tints.add(data.getAsJsonObject("effects").get(key).getAsString()));
            }
            assertTrue(tints.add(data.getAsJsonObject("attributes").get("minecraft:visual/water_fog_color").getAsString()));
        }
    }

    @Test
    void woodlandTagsMatchShieldEligibility() throws Exception {
        for (var tag : new String[]{"is_overworld", "is_forest", "is_taiga", "is_mountain", "is_hill",
                "is_badlands", "is_jungle", "stronghold_biased_to", "has_structure/mineshaft",
                "has_structure/trial_chambers", "has_structure/mineshaft_mesa", "has_structure/stronghold",
                "has_structure/ruined_portal_standard", "has_structure/ruined_portal_desert",
                "has_structure/ruined_portal_jungle", "has_structure/ruined_portal_mountain",
                "has_structure/village_desert", "has_structure/village_taiga", "has_structure/village_plains"}) {
            var data = loadJson("/data/minecraft/tags/worldgen/biome/" + tag + ".json");
            assertFalse(data.get("replace").getAsBoolean());
            var values = data.getAsJsonArray("values");
            boolean shield = values.contains(new JsonPrimitive(BiomeKind.SHIELD.id()));
            for (var biome : new BiomeKind[]{BiomeKind.ALDER_CARR, BiomeKind.LARCH_WOODLAND}) {
                assertEquals(shield, values.contains(new JsonPrimitive(biome.id())), tag + " " + biome);
            }
        }
    }

    @Test
    void regionalBiomesHaveValid26_3VisualAttributesSteppePaletteAndTags() throws Exception {
        JsonObject en = loadJson("/assets/stratafront_wgo/lang/en_us.json");
        JsonObject ru = loadJson("/assets/stratafront_wgo/lang/ru_ru.json");
        for (String key : new String[]{
            "stratafront_wgo.editor.regional_biomes",
            "stratafront_wgo.editor.regional_biomes.help"
        }) {
            assertTrue(en.has(key), "Missing EN key: " + key);
            assertTrue(ru.has(key), "Missing RU key: " + key);
        }

        Set<String> stripDryGrass = Set.of("steppe", "mediterranean_scrubland", "tallgrass_savanna");
        for (String id : NEW_REGIONAL_BIOMES) {
            JsonObject biome = loadJson("/data/stratafront_wgo/worldgen/biome/" + id + ".json");
            JsonObject attrs = biome.getAsJsonObject("attributes");
            assertNotNull(attrs, id + " missing attributes");
            for (String attr : new String[]{
                "minecraft:visual/sky_color",
                "minecraft:visual/fog_color",
                "minecraft:visual/water_fog_color"
            }) {
                assertTrue(attrs.has(attr) && attrs.get(attr).getAsString().startsWith("#"),
                    id + " missing valid hex " + attr);
            }
            JsonObject effects = biome.getAsJsonObject("effects");
            assertNotNull(effects, id + " missing effects");
            for (String eff : new String[]{"water_color", "grass_color", "foliage_color"}) {
                assertTrue(effects.has(eff) && effects.get(eff).getAsString().startsWith("#"),
                    id + " missing valid hex " + eff);
            }
            if (stripDryGrass.contains(id)) {
                for (JsonElement step : biome.getAsJsonArray("features")) {
                    for (JsonElement feature : step.getAsJsonArray()) {
                        assertFalse(feature.getAsString().startsWith("minecraft:patch_dry_grass_"),
                            id + " must not include conflicting dry grass feature: " + feature);
                    }
                }
            }
            if ("volcanic_ocean".equals(id) || "abyssal_ocean".equals(id)) {
                for (JsonElement step : biome.getAsJsonArray("features")) {
                    for (JsonElement feature : step.getAsJsonArray()) {
                        String f = feature.getAsString();
                        assertFalse(f.startsWith("minecraft:seagrass_") || f.startsWith("minecraft:kelp_"),
                            id + " must not inherit vanilla ocean vegetation: " + f);
                    }
                }
            }
            if ("coral_atoll".equals(id)) {
                for (JsonElement step : biome.getAsJsonArray("features")) {
                    for (JsonElement feature : step.getAsJsonArray()) {
                        String f = feature.getAsString();
                        assertFalse("minecraft:warm_ocean_vegetation".equals(f) || "minecraft:sea_pickle".equals(f),
                            id + " must not inherit conflicting vanilla reef feature: " + f);
                    }
                }
            }
        }

        JsonObject steppe = loadJson("/data/stratafront_wgo/worldgen/biome/steppe.json");
        JsonObject steppeEffects = steppe.getAsJsonObject("effects");
        assertEquals("#b8ae5f", steppeEffects.get("grass_color").getAsString(), "steppe grass_color");
        assertEquals("#9f9952", steppeEffects.get("foliage_color").getAsString(), "steppe foliage_color");
        assertEquals("#b29c57", steppeEffects.get("dry_foliage_color").getAsString(), "steppe dry_foliage_color");

        assertTagValues("/data/minecraft/tags/worldgen/biome/is_savanna.json",
            Set.of("stratafront_wgo:tallgrass_savanna", "stratafront_wgo:mediterranean_scrubland"), Set.of());
        assertTagValues("/data/minecraft/tags/worldgen/biome/is_hill.json",
            Set.of("stratafront_wgo:mediterranean_scrubland"), Set.of());
        assertTagValues("/data/minecraft/tags/worldgen/biome/is_ocean.json",
            Set.of("stratafront_wgo:coral_atoll", "stratafront_wgo:barrier_reef",
                "stratafront_wgo:abyssal_ocean", "stratafront_wgo:volcanic_ocean"), Set.of());
        assertTagValues("/data/minecraft/tags/worldgen/biome/is_deep_ocean.json",
            Set.of("stratafront_wgo:abyssal_ocean", "stratafront_wgo:volcanic_ocean"), Set.of());
        assertTagValues("/data/minecraft/tags/worldgen/biome/has_structure/stronghold.json",
            Set.of("stratafront_wgo:steppe", "stratafront_wgo:prairie", "stratafront_wgo:mediterranean_scrubland",
                "stratafront_wgo:tallgrass_savanna", "stratafront_wgo:tundra"),
            Set.of("stratafront_wgo:coral_atoll", "stratafront_wgo:barrier_reef",
                "stratafront_wgo:abyssal_ocean", "stratafront_wgo:volcanic_ocean"));
        assertTagValues("/data/minecraft/tags/worldgen/biome/has_structure/ruined_portal_standard.json",
            Set.of("stratafront_wgo:steppe", "stratafront_wgo:prairie", "stratafront_wgo:mediterranean_scrubland",
                "stratafront_wgo:tallgrass_savanna", "stratafront_wgo:tundra"), Set.of());
        assertTagValues("/data/minecraft/tags/worldgen/biome/has_structure/village_plains.json",
            Set.of("stratafront_wgo:prairie", "stratafront_wgo:steppe"), Set.of());
        assertTagValues("/data/minecraft/tags/worldgen/biome/has_structure/village_savanna.json",
            Set.of("stratafront_wgo:tallgrass_savanna"), Set.of());
        assertTagValues("/data/minecraft/tags/worldgen/biome/has_structure/village_snowy.json",
            Set.of("stratafront_wgo:tundra"), Set.of());
        assertTagValues("/data/minecraft/tags/worldgen/biome/has_structure/ocean_monument.json",
            Set.of("stratafront_wgo:abyssal_ocean"), Set.of("stratafront_wgo:barrier_reef"));
        assertTagValues("/data/minecraft/tags/worldgen/biome/has_structure/igloo.json",
            Set.of("stratafront_wgo:tundra"), Set.of());
        assertTagValues("/data/minecraft/tags/worldgen/biome/has_structure/abandoned_camp_savanna.json",
            Set.of("stratafront_wgo:tallgrass_savanna", "stratafront_wgo:mediterranean_scrubland"), Set.of());
        assertTagValues("/data/minecraft/tags/worldgen/biome/has_structure/pillager_outpost.json",
            Set.of("stratafront_wgo:steppe", "stratafront_wgo:prairie", "stratafront_wgo:mediterranean_scrubland",
                "stratafront_wgo:tallgrass_savanna", "stratafront_wgo:tundra"), Set.of());
        assertTagValues("/data/minecraft/tags/worldgen/biome/produces_corals_from_bonemeal.json",
            Set.of("stratafront_wgo:coral_atoll"), Set.of());
        assertTagValues("/data/minecraft/tags/worldgen/biome/spawns_coral_variant_zombie_nautilus.json",
            Set.of("stratafront_wgo:coral_atoll"), Set.of());
        assertTagValues("/data/minecraft/tags/worldgen/biome/spawns_warm_variant_farm_animals.json",
            Set.of("stratafront_wgo:coral_atoll", "stratafront_wgo:barrier_reef", "stratafront_wgo:volcanic_ocean"), Set.of());
        assertTagValues("/data/minecraft/tags/worldgen/biome/spawns_warm_variant_frogs.json",
            Set.of("stratafront_wgo:coral_atoll"), Set.of());
        assertTagValues("/data/minecraft/tags/worldgen/biome/spawns_cold_variant_farm_animals.json",
            Set.of("stratafront_wgo:tundra", "stratafront_wgo:abyssal_ocean"), Set.of());
        assertTagValues("/data/minecraft/tags/worldgen/biome/spawns_cold_variant_frogs.json",
            Set.of("stratafront_wgo:tundra"), Set.of());
        assertTagValues("/data/minecraft/tags/worldgen/biome/spawns_snow_foxes.json",
            Set.of("stratafront_wgo:tundra"), Set.of());
        assertTagValues("/data/minecraft/tags/worldgen/biome/spawns_white_rabbits.json",
            Set.of("stratafront_wgo:tundra"), Set.of());
        assertTagValues("/data/c/tags/worldgen/biome/is_snowy.json",
            Set.of("stratafront_wgo:tundra"), Set.of());
        assertTagValues("/data/minecraft/tags/worldgen/biome/has_structure/ocean_ruin_warm.json",
            Set.of("stratafront_wgo:coral_atoll", "stratafront_wgo:barrier_reef"), Set.of());
        assertTagValues("/data/minecraft/tags/worldgen/biome/has_structure/ocean_ruin_cold.json",
            Set.of("stratafront_wgo:abyssal_ocean"), Set.of());
        assertTagValues("/data/minecraft/tags/worldgen/biome/has_structure/shipwreck.json",
            Set.of("stratafront_wgo:coral_atoll", "stratafront_wgo:barrier_reef",
                "stratafront_wgo:abyssal_ocean", "stratafront_wgo:volcanic_ocean"), Set.of());
        assertTagValues("/data/minecraft/tags/worldgen/biome/has_structure/ruined_portal_ocean.json",
            Set.of("stratafront_wgo:coral_atoll", "stratafront_wgo:barrier_reef",
                "stratafront_wgo:abyssal_ocean", "stratafront_wgo:volcanic_ocean"), Set.of());

        assertTagValues("/data/c/tags/worldgen/biome/is_plains.json",
            Set.of("stratafront_wgo:steppe", "stratafront_wgo:prairie"), Set.of());
        assertTagValues("/data/c/tags/worldgen/biome/is_savanna.json",
            Set.of("stratafront_wgo:tallgrass_savanna", "stratafront_wgo:mediterranean_scrubland"), Set.of());
        assertTagValues("/data/c/tags/worldgen/biome/is_ocean.json",
            Set.of("stratafront_wgo:coral_atoll", "stratafront_wgo:barrier_reef",
                "stratafront_wgo:abyssal_ocean", "stratafront_wgo:volcanic_ocean"), Set.of());
        assertTagValues("/data/c/tags/worldgen/biome/is_deep_ocean.json",
            Set.of("stratafront_wgo:abyssal_ocean", "stratafront_wgo:volcanic_ocean"), Set.of());
        assertTagValues("/data/c/tags/worldgen/biome/is_cold.json",
            Set.of("stratafront_wgo:tundra", "stratafront_wgo:abyssal_ocean"), Set.of());
        assertTagValues("/data/c/tags/worldgen/biome/is_dry.json",
            Set.of("stratafront_wgo:steppe", "stratafront_wgo:tallgrass_savanna",
                "stratafront_wgo:mediterranean_scrubland"), Set.of());
    }

    private static void assertTagValues(String resource, Set<String> expected, Set<String> forbidden) throws Exception {
        JsonObject tag = loadJson(resource);
        assertFalse(tag.get("replace").getAsBoolean(), resource + " must set replace=false");
        Set<String> actual = new HashSet<>();
        for (JsonElement el : tag.getAsJsonArray("values")) actual.add(el.getAsString());
        for (String id : expected) {
            assertTrue(actual.contains(id), resource + " missing " + id);
        }
        for (String id : forbidden) {
            assertFalse(actual.contains(id), resource + " must not contain " + id);
        }
    }

    @Test
    void multiRidgeIslandsRespectBoundsAndProduceElevatedCoastalCliffs() {
        TerrainSettings settings = TerrainSettings.defaults()
            .withOption(WorldOption.RIDGE_COUNT_MIN, 2)
            .withOption(WorldOption.RIDGE_COUNT_MAX, 4)
            .withOption(WorldOption.COASTAL_PLATEAU_MAX, 50);
        TerrainEngine engine = new TerrainEngine(20260110L, settings);

        Set<Integer> seenCounts = new HashSet<>();
        for (int iz = -4; iz <= 4; iz++) {
            for (int ix = -4; ix <= 4; ix++) {
                int c = engine.ridgeCountAt(ix * 30_720, iz * 30_720);
                assertTrue(c >= 2 && c <= 4, "Island ridge count out of configured [2..4]: " + c);
                seenCounts.add(c);
            }
        }
        assertTrue(seenCounts.size() >= 2, "Expected varied island ridge counts, saw " + seenCounts);

        int highCoastalDrops = 0;
        int cliffBiomes = 0;
        for (int z = -22000; z <= 22000; z += 400) {
            for (int x = -22000; x <= 22000; x += 400) {
                var col = engine.sample(x, z);
                assertNotEquals(BiomeKind.DAPPLED_FOREST, col.biome(), "Autumn forest must never spawn");
                if (col.coastalDrop() >= 29.0) highCoastalDrops++;
                if (col.biome() == BiomeKind.SEA_CLIFFS || col.biome() == BiomeKind.WHITE_CLIFFS) cliffBiomes++;
            }
        }
        assertTrue(highCoastalDrops > 0, "Expected elevated coastal cliff drop zones >= 29 blocks");
        assertTrue(cliffBiomes > 0, "Expected SEA_CLIFFS or WHITE_CLIFFS biomes along steep coastal drops");
    }

    @Test
    void vanillaMushroomPairsTurnWithoutAddingAnyStateOrChangingTheModel() throws Exception {
        for (String id : new String[]{"red_mushroom", "brown_mushroom"}) {
            JsonObject states = loadJson("/assets/minecraft/blockstates/" + id + ".json").getAsJsonObject("variants");
            assertEquals(Set.of(""), states.keySet(), id);
            Set<Integer> turns = new HashSet<>();
            for (JsonElement entry : states.getAsJsonArray("")) {
                JsonObject choice = entry.getAsJsonObject();
                assertEquals(Set.of("model", "y"), choice.keySet(), id);
                assertEquals("minecraft:block/" + id, choice.get("model").getAsString());
                assertTrue(turns.add(choice.get("y").getAsInt()), "Keep the four turns equally likely: " + id);
            }
            assertEquals(Set.of(0, 90, 180, 270), turns, id);
        }
    }

    @Test
    void new3dClutterAndVanilla3dMushroomsHaveValidModelsLootAndExistingPngs() throws Exception {
        JsonObject en = loadJson("/assets/stratafront_wgo/lang/en_us.json");
        JsonObject ru = loadJson("/assets/stratafront_wgo/lang/ru_ru.json");
        Path clientJar = Path.of(System.getProperty("user.home"), ".gradle", "caches", "fabric-loom", "26.3", "minecraft-client.jar");
        try (ZipFile vanillaZip = Files.isRegularFile(clientJar) ? new ZipFile(clientJar.toFile()) : null) {
            // Verify overridden vanilla 3D mushroom models
            for (String m : new String[]{"red_mushroom", "brown_mushroom"}) {
                JsonObject vm = loadJson("/assets/minecraft/models/block/" + m + ".json");
                assertTrue(vm.getAsJsonArray("elements").size() >= 6, "Vanilla 3D " + m + " should have >= 6 cuboids");
                verifyVanillaTextures(m, vm, vanillaZip);
            }

            // Verify all 6 new stackable 3D clutter blocks
            for (String id : NEW_CLUTTER) {
                assertTrue(en.has("block.stratafront_wgo." + id), "Missing EN: " + id);
                assertTrue(ru.has("block.stratafront_wgo." + id), "Missing RU: " + id);
                JsonObject bs = loadJson("/assets/stratafront_wgo/blockstates/" + id + ".json");
                JsonObject variants = bs.getAsJsonObject("variants");
                for (int c = 1; c <= 4; c++) {
                    assertTrue(variants.has("count=" + c + ",waterlogged=false"), id + " missing dry state " + c);
                    assertTrue(variants.has("count=" + c + ",waterlogged=true"), id + " missing wet state " + c);
                    for (int v = 0; v < 3; v++) {
                        JsonObject model = loadJson("/assets/stratafront_wgo/models/block/" + id + "_" + c + "_v" + v + ".json");
                        assertTrue(model.getAsJsonArray("elements").size() >= c * 2, id + " too few 3D cuboids");
                        verifyVanillaTextures(id, model, vanillaZip);
                    }
                }
                JsonObject loot = loadJson("/data/stratafront_wgo/loot_table/blocks/" + id + ".json");
                String dropped = loot.getAsJsonArray("pools").get(0).getAsJsonObject()
                    .getAsJsonArray("entries").get(0).getAsJsonObject().get("name").getAsString();
                if (id.equals("red_mushroom_cluster")) assertEquals("minecraft:red_mushroom", dropped);
                if (id.equals("brown_mushroom_cluster")) assertEquals("minecraft:brown_mushroom", dropped);
                if (id.equals("wild_berry_clump")) assertEquals("minecraft:sweet_berries", dropped);
            }
        }
    }

    @Test
    void all32GeologicalStrataOresHaveTexturesModelsLootRecipesTagsAndLang() throws Exception {
        JsonObject en = loadJson("/assets/stratafront_wgo/lang/en_us.json");
        JsonObject ru = loadJson("/assets/stratafront_wgo/lang/ru_ru.json");
        JsonObject pickaxe = loadJson("/data/minecraft/tags/block/mineable/pickaxe.json");
        assertEquals(36, pickaxe.getAsJsonArray("values").size(), "All 32 strata ores + layered_travertine + 3 salt blocks must be mineable with pickaxe");

        Path clientJar = Path.of(System.getProperty("user.home"), ".gradle", "caches", "fabric-loom", "26.3", "minecraft-client.jar");
        Map<String, BufferedImage> hostImgs = new HashMap<>();
        if (Files.isRegularFile(clientJar)) {
            try (ZipFile vanillaZip = new ZipFile(clientJar.toFile())) {
                for (String host : HOSTS) {
                    var entry = vanillaZip.getEntry("assets/minecraft/textures/block/" + host + ".png");
                    assertNotNull(entry, "Missing vanilla host texture: " + host);
                    hostImgs.put(host, ImageIO.read(vanillaZip.getInputStream(entry)));
                }
            }
        }

        for (String host : HOSTS) {
            BufferedImage hostImg = hostImgs.get(host);
            for (String ore : ORES) {
                String id = host + "_" + ore + "_ore";
                assertTrue(en.has("block.stratafront_wgo." + id), "Missing EN ore: " + id);
                assertTrue(ru.has("block.stratafront_wgo." + id), "Missing RU ore: " + id);

                try (InputStream png = getClass().getResourceAsStream("/assets/stratafront_wgo/textures/block/" + id + ".png")) {
                    assertNotNull(png, "Missing composited ore texture PNG: " + id);
                    BufferedImage img = ImageIO.read(png);
                    assertNotNull(img, "Unreadable ore PNG: " + id);
                    assertEquals(16, img.getWidth(), id + " width");
                    assertEquals(16, img.getHeight(), id + " height");
                    if (hostImg != null) {
                        int exactHost = 0;
                        int changed = 0;
                        for (int y = 0; y < 16; y++) {
                            for (int x = 0; x < 16; x++) {
                                if ((img.getRGB(x, y) & 0xFFFFFF) == (hostImg.getRGB(x, y) & 0xFFFFFF)) exactHost++;
                                else changed++;
                            }
                        }
                        assertTrue(exactHost >= 120, id + " must preserve host rock background (only " + exactHost + "/256 pixels matched " + host + ")");
                        assertTrue(changed >= 35, id + " must contain visible ore nuggets (only " + changed + "/256 pixels differed from " + host + ")");
                    }
                }

                JsonObject bs = loadJson("/assets/stratafront_wgo/blockstates/" + id + ".json");
                JsonObject vars = bs.getAsJsonObject("variants");
                if (ore.equals("redstone")) {
                    assertTrue(vars.has("lit=false") && vars.has("lit=true"), id + " missing redstone lit states");
                } else {
                    assertTrue(vars.has(""), id + " missing default variant");
                }

                JsonObject model = loadJson("/assets/stratafront_wgo/models/block/" + id + ".json");
                JsonObject textures = model.getAsJsonObject("textures");
                String primaryTex = "stratafront_wgo:block/" + id;
                String altTex = primaryTex + "_alt";
                if (textures.has("all")) {
                    assertEquals(primaryTex, textures.get("all").getAsString());
                } else {
                    assertEquals(primaryTex, textures.get("particle").getAsString(), id + " particle texture mismatch");
                    for (String face : new String[]{"up", "down", "north", "south", "east", "west"}) {
                        String faceTex = textures.get(face).getAsString();
                        assertTrue(faceTex.equals(primaryTex) || faceTex.equals(altTex),
                            id + " face " + face + " unexpected texture: " + faceTex);
                    }
                }

                JsonObject loot = loadJson("/data/stratafront_wgo/loot_table/blocks/" + id + ".json");
                String silkDrop = loot.getAsJsonArray("pools").get(0).getAsJsonObject()
                    .getAsJsonArray("entries").get(0).getAsJsonObject()
                    .getAsJsonArray("children").get(0).getAsJsonObject().get("name").getAsString();
                assertEquals("stratafront_wgo:" + id, silkDrop, id + " silk touch must drop itself");

                JsonObject smelt = loadJson("/data/stratafront_wgo/recipe/" + id + "_smelting.json");
                assertEquals("minecraft:smelting", smelt.get("type").getAsString());
                JsonObject blast = loadJson("/data/stratafront_wgo/recipe/" + id + "_blasting.json");
                assertEquals("minecraft:blasting", blast.get("type").getAsString());
            }
        }
    }

    @Test
    void surfaceCaveCouplingMatchesBiomeClimateWithoutPaleCaves() {
        assertEquals(CaveZones.SurfaceCaveStyle.SANDY, CaveZones.surfaceCaveStyle(BiomeKind.DESERT));
        assertEquals(CaveZones.SurfaceCaveStyle.SANDY, CaveZones.surfaceCaveStyle(BiomeKind.BRYCE_HOODOOS));
        assertEquals(CaveZones.SurfaceCaveStyle.LUSH, CaveZones.surfaceCaveStyle(BiomeKind.FOREST));
        assertEquals(CaveZones.SurfaceCaveStyle.LUSH, CaveZones.surfaceCaveStyle(BiomeKind.YOSEMITE_VALLEY));
        assertEquals(CaveZones.SurfaceCaveStyle.LUSH, CaveZones.surfaceCaveStyle(BiomeKind.DESERT_OASIS));
        assertEquals(CaveZones.SurfaceCaveStyle.GLACIAL, CaveZones.surfaceCaveStyle(BiomeKind.SNOWY_TAIGA));
        assertEquals(CaveZones.SurfaceCaveStyle.GLACIAL, CaveZones.surfaceCaveStyle(BiomeKind.FROZEN_PEAKS));

        assertEquals(CaveZones.Zone.DRY, CaveZones.coupledZone(CaveZones.Zone.NEUTRAL, CaveZones.SurfaceCaveStyle.SANDY, 24, false));
        assertEquals(CaveZones.Zone.WET, CaveZones.coupledZone(CaveZones.Zone.NEUTRAL, CaveZones.SurfaceCaveStyle.LUSH, 12, false));
        assertEquals(CaveZones.Zone.GLACIAL, CaveZones.coupledZone(CaveZones.Zone.NEUTRAL, CaveZones.SurfaceCaveStyle.GLACIAL, 30, false));
        assertEquals(CaveZones.Zone.RICH, CaveZones.coupledZone(CaveZones.Zone.RICH, CaveZones.SurfaceCaveStyle.SANDY, 24, false));
        assertEquals(CaveZones.Zone.MEGA, CaveZones.coupledZone(CaveZones.Zone.MEGA, CaveZones.SurfaceCaveStyle.LUSH, -20, true));
    }

    @Test
    void allReferencedVanillaAbandonedCampTentNbtsExistInMinecraft26_3() throws Exception {
        Path clientJar = Path.of(System.getProperty("user.home"), ".gradle", "caches", "fabric-loom", "26.3", "minecraft-client.jar");
        if (!Files.isRegularFile(clientJar)) return;
        String[] families = {
            "taiga", "snowy_taiga", "birch_forest", "meadow", "forest",
            "windswept_forest", "cherry_grove", "savanna", "swamp", "sparse_jungle", "bamboo_jungle"
        };
        try (ZipFile zip = new ZipFile(clientJar.toFile())) {
            for (String family : families) {
                for (int variant = 1; variant <= 10; variant++) {
                    String entry = "data/minecraft/structure/abandoned_camp/tent/" + family + "/tent_" + family + "_" + variant + ".nbt";
                    assertNotNull(zip.getEntry(entry), "Missing vanilla tent NBT in minecraft-client.jar: " + entry);
                }
            }
        }
    }

    @Test
    void sandDriftResourcesAndCoastalFormationOptionsAreValid() throws Exception {
        JsonObject en = loadJson("/assets/stratafront_wgo/lang/en_us.json");
        JsonObject ru = loadJson("/assets/stratafront_wgo/lang/ru_ru.json");
        for (String key : new String[]{
            "block.stratafront_wgo.sand_drift",
            "stratafront_wgo.editor.coastal_formation_frequency",
            "stratafront_wgo.editor.coastal_formation_height"
        }) {
            assertTrue(en.has(key), "Missing EN key: " + key);
            assertTrue(ru.has(key), "Missing RU key: " + key);
        }

        JsonObject bs = loadJson("/assets/stratafront_wgo/blockstates/sand_drift.json");
        assertTrue(bs.has("multipart"), "sand_drift blockstate must be multipart for connected edges");
        assertTrue(bs.getAsJsonArray("multipart").size() >= 27, "sand_drift must have core + 4 side + 4 corner cases x 3 layers");

        Path clientJar = Path.of(System.getProperty("user.home"), ".gradle", "caches", "fabric-loom", "26.3", "minecraft-client.jar");
        try (ZipFile vanillaZip = Files.isRegularFile(clientJar) ? new ZipFile(clientJar.toFile()) : null) {
            for (int l = 1; l <= 3; l++) {
                for (String part : new String[]{"core", "side", "corner"}) {
                    JsonObject model = loadJson("/assets/stratafront_wgo/models/block/sand_drift_" + part + "_" + l + ".json");
                    assertTrue(model.getAsJsonArray("elements").size() >= 1, "sand_drift_" + part + "_" + l + " missing elements");
                    verifyVanillaTextures("sand_drift_" + part + "_" + l, model, vanillaZip);
                }
            }
        }

        assertNotNull(loadJson("/assets/stratafront_wgo/models/item/sand_drift.json"));
        assertNotNull(loadJson("/assets/stratafront_wgo/items/sand_drift.json"));
        assertNotNull(loadJson("/data/stratafront_wgo/loot_table/blocks/sand_drift.json"));

        TerrainSettings s = TerrainSettings.defaults()
            .withOption(WorldOption.COASTAL_FORMATION_FREQUENCY, 1.8)
            .withOption(WorldOption.COASTAL_FORMATION_HEIGHT, 1.5);
        assertEquals(1.8, s.option(WorldOption.COASTAL_FORMATION_FREQUENCY), 1e-6);
        assertEquals(1.5, s.option(WorldOption.COASTAL_FORMATION_HEIGHT), 1e-6);
    }

    private static void verifyVanillaTextures(String label, JsonObject model, ZipFile vanillaZip) {
        if (vanillaZip == null) return;
        JsonObject textures = model.getAsJsonObject("textures");
        for (String key : textures.keySet()) {
            String ref = textures.get(key).getAsString();
            if (ref.startsWith("minecraft:")) {
                String path = "assets/minecraft/textures/" + ref.substring("minecraft:".length()) + ".png";
                assertNotNull(vanillaZip.getEntry(path), "Missing vanilla PNG " + path + " in " + label);
            }
        }
        JsonArray elements = model.getAsJsonArray("elements");
        for (JsonElement el : elements) {
            JsonObject faces = el.getAsJsonObject().getAsJsonObject("faces");
            for (String dir : faces.keySet()) {
                String f = faces.getAsJsonObject(dir).get("texture").getAsString();
                assertTrue(f.startsWith("#") && textures.has(f.substring(1)), "Unresolved face ref " + f + " in " + label);
            }
        }
    }

    private static JsonObject loadJson(String resource) throws Exception {
        try (InputStream stream = BiomeAndOresOverhaulTest.class.getResourceAsStream(resource)) {
            assertNotNull(stream, "Missing resource: " + resource);
            return JsonParser.parseReader(new InputStreamReader(stream, StandardCharsets.UTF_8)).getAsJsonObject();
        }
    }
}
