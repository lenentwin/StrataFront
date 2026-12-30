package dev.stratafront.world;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import dev.stratafront.terrain.BiomeKind;
import dev.stratafront.terrain.CaveSettings;
import dev.stratafront.terrain.CaveZoneSettings;
import dev.stratafront.terrain.CaveZones;
import dev.stratafront.terrain.RegionalTintMath;
import dev.stratafront.terrain.TectonicCaveGenerator;
import dev.stratafront.terrain.TerrainEngine;
import dev.stratafront.terrain.TerrainSettings;
import dev.stratafront.terrain.WorldBounds;
import dev.stratafront.terrain.WorldOption;
import dev.stratafront.testing.StrataTestBootstrap;
import dev.stratafront.trees.FieldShrubs;
import dev.stratafront.trees.SizedWoodParts;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.FenceBlock;
import net.minecraft.world.level.block.WallBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.WallSide;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Targeted regression suite verifying Wave 1 (P0) and Wave 2 (P1) audit fixes across
 * concurrency, hydrology, caves, biomes/tags, lang/recipes, trees, SGVK tinting, and decorators.
 */
final class Audit130Wave1And2RegressionTest {

    @BeforeAll
    static void bootstrap() {
        StrataTestBootstrap.ensureBootstrapped();
    }

    private static JsonObject loadJson(String resource) throws Exception {
        try (InputStream in = Audit130Wave1And2RegressionTest.class.getResourceAsStream(resource)) {
            assertNotNull(in, "Missing resource: " + resource);
            return JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
        }
    }

    @Test
    void deferredRunoffReadyFieldIsVolatile() throws Exception {
        Class<?> cls = Class.forName("dev.stratafront.terrain.DeferredRunoff");
        Field ready = cls.getDeclaredField("ready");
        assertTrue(Modifier.isVolatile(ready.getModifiers()), "DeferredRunoff.ready must be volatile for ARM64/JMM safety");
    }

    @Test
    void glacialStreamFlagSurvivesKarstMergeAndClearsUnderLava() throws Exception {
        Method join = TectonicCaveGenerator.class.getDeclaredMethod("join", List.class);
        join.setAccessible(true);

        var glacial = new TectonicCaveGenerator.Interval(100, 120, TectonicCaveGenerator.KIND_GLACIAL, 105, TerrainEngine.NO_WATER, 0f, 0, true);
        var dryKarst = new TectonicCaveGenerator.Interval(100, 118, TectonicCaveGenerator.KIND_KARST, TerrainEngine.NO_WATER, TerrainEngine.NO_WATER, 0f, 0, false);
        var merged = (TectonicCaveGenerator.Interval[]) join.invoke(null, new ArrayList<>(List.of(dryKarst, glacial)));
        assertEquals(1, merged.length);
        assertTrue(merged[0].glacialStream(), "glacialStream flag must survive merge with dry karst");
        var col = new TectonicCaveGenerator.Column(merged, null, TerrainEngine.NO_WATER, 0f, 0, false, 0, 0);
        assertTrue(col.isGlacialStreamAt(104), "isGlacialStreamAt must return true inside merged subglacial stream");

        var lava = new TectonicCaveGenerator.Interval(100, 120, TectonicCaveGenerator.KIND_MANTLE, TerrainEngine.NO_WATER, 106, 0f, 0, false);
        var lavaMerged = (TectonicCaveGenerator.Interval[]) join.invoke(null, new ArrayList<>(List.of(glacial, lava)));
        assertEquals(1, lavaMerged.length);
        assertFalse(lavaMerged[0].glacialStream(), "glacialStream flag must clear when lava overrides water");
    }

    @Test
    void worldOptionValidationAndCaveSettingsDefaultsAreConsistent() {
        assertTrue(WorldOption.SPAWN_CUSTOM.isToggle(), "SPAWN_CUSTOM must be marked as toggle");
        assertFalse(WorldOption.VERTICAL_SCALE.accepts(-1.0));
        assertFalse(WorldOption.ISLAND_PROFILE.accepts(99.0));
        assertTrue(WorldOption.ISLAND_PROFILE.accepts(5.0));

        JsonObject negScale = JsonParser.parseString("{\"world_options\":{\"vertical_scale\":-1.0}}").getAsJsonObject();
        assertTrue(TerrainSettings.CODEC.parse(JsonOps.INSTANCE, negScale).error().isPresent(),
            "TerrainSettings.CODEC must reject negative vertical_scale");
        JsonObject badProfile = JsonParser.parseString("{\"world_options\":{\"island_profile\":99}}").getAsJsonObject();
        assertTrue(TerrainSettings.CODEC.parse(JsonOps.INSTANCE, badProfile).error().isPresent(),
            "TerrainSettings.CODEC must reject out-of-range island_profile");
        JsonObject futureKey = JsonParser.parseString("{\"world_options\":{\"future_unknown_opt\":42.0}}").getAsJsonObject();
        assertTrue(TerrainSettings.CODEC.parse(JsonOps.INSTANCE, futureKey).result().isPresent(),
            "TerrainSettings.CODEC must continue tolerating unknown future option keys");

        CaveSettings decodedEmpty = CaveSettings.CODEC.parse(JsonOps.INSTANCE, new JsonObject()).getOrThrow();
        assertEquals(CaveSettings.DEFAULTS, decodedEmpty, "Decoding {} must match CaveSettings.DEFAULTS");
    }

    @Test
    void caveWetnessOptionIsBitIdenticalAtDefaultAndDriesCavesAtZero() {
        TerrainEngine engine = new TerrainEngine(42L, TerrainSettings.defaults(), new WorldBounds(-64, 1728, 63));
        CaveZoneSettings cfg = engine.settings().caves().zones();
        int wetDefaultCount = 0;
        for (int z = -800; z <= 800; z += 64) {
            for (int x = -800; x <= 800; x += 64) {
                TerrainEngine.Column col = engine.sample(x, z);
                CaveZones zLegacy = CaveZones.sample(42L, x, z, col, engine.bounds(), cfg);
                CaveZones zDefault = CaveZones.sample(42L, x, z, col, engine.bounds(), cfg, 1.0);
                CaveZones zDry = CaveZones.sample(42L, x, z, col, engine.bounds(), cfg, 0.0);
                for (int y : new int[]{-20, 20, 60}) {
                    CaveZones.Zone a = zLegacy.at(y, false);
                    CaveZones.Zone b = zDefault.at(y, false);
                    assertEquals(a, b, "CAVE_WETNESS=1.0 must be 100% identical to legacy CaveZones.sample");
                    if (a == CaveZones.Zone.WET) wetDefaultCount++;
                    assertNotEquals(CaveZones.Zone.WET, zDry.at(y, false), "CAVE_WETNESS=0.0 must suppress WET zones");
                }
            }
        }
        assertTrue(wetDefaultCount > 0, "Expected at least some WET zones at default wetness");
        engine.clearCaches();
    }

    @Test
    void staticBiomesIncludeSlimeAndZombieVillagerAndLangHasRegionalBiomesShort() throws Exception {
        for (String path : new String[]{
            "/data/stratafront_wgo/worldgen/biome/dry_caves.json",
            "/data/stratafront_wgo/worldgen/biome/wet_caves.json"
        }) {
            Set<String> monsters = monsterTypes(loadJson(path));
            assertTrue(monsters.contains("minecraft:slime"), path + " must include minecraft:slime for slime chunks");
            assertTrue(monsters.contains("minecraft:zombie_villager"), path + " must include minecraft:zombie_villager");
        }
        for (String path : new String[]{
            "/data/stratafront_wgo/worldgen/biome/alder_carr.json",
            "/data/stratafront_wgo/worldgen/biome/larch_woodland.json"
        }) {
            Set<String> monsters = monsterTypes(loadJson(path));
            assertTrue(monsters.contains("minecraft:zombie_villager"), path + " must include minecraft:zombie_villager");
        }

        JsonObject en = loadJson("/assets/stratafront_wgo/lang/en_us.json");
        JsonObject ru = loadJson("/assets/stratafront_wgo/lang/ru_ru.json");
        assertTrue(en.has("stratafront_wgo.editor.regional_biomes.short"));
        assertTrue(ru.has("stratafront_wgo.editor.regional_biomes.short"));
        assertFalse(en.get("stratafront_wgo.editor.regional_biomes.short").getAsString().isBlank());
        assertFalse(ru.get("stratafront_wgo.editor.regional_biomes.short").getAsString().isBlank());
    }

    @Test
    void generatedTagsAndSmoothWoodRecipesAndAdvancementsExist() throws Exception {
        Set<String> shovel = tagValues(loadJson("/data/minecraft/tags/block/mineable/shovel.json"));
        assertTrue(shovel.contains("stratafront_wgo:sand_drift"), "sand_drift must be in mineable/shovel");

        Set<String> goldRabbits = tagValues(loadJson("/data/minecraft/tags/worldgen/biome/spawns_gold_rabbits.json"));
        assertTrue(goldRabbits.contains("stratafront_wgo:salt_desert"));
        Set<String> coldAnimals = tagValues(loadJson("/data/minecraft/tags/worldgen/biome/spawns_cold_variant_farm_animals.json"));
        assertTrue(coldAnimals.contains("stratafront_wgo:alpine_crags"));
        assertTrue(coldAnimals.contains("stratafront_wgo:yellowstone_basin"));

        Set<String> blockLogs = tagValues(loadJson("/data/minecraft/tags/block/logs.json"));
        Set<String> burnLogs = tagValues(loadJson("/data/minecraft/tags/item/logs_that_burn.json"));
        assertEquals(120, blockLogs.size(), "Expected all 120 sized logs in minecraft:logs");
        assertEquals(120, burnLogs.size(), "Expected all 120 sized logs in minecraft:logs_that_burn");

        for (String wood : new String[]{
            "oak", "birch", "spruce", "jungle", "acacia", "dark_oak", "mangrove", "cherry", "pale_oak", "poplar"
        }) {
            for (String part : new String[]{"slab", "stairs"}) {
                String name = "smooth_" + wood + "_" + part + "_to_planks";
                JsonObject recipe = loadJson("/data/stratafront_wgo/recipe/" + name + ".json");
                assertEquals("minecraft:crafting_shapeless", recipe.get("type").getAsString());
                JsonObject adv = loadJson("/data/stratafront_wgo/advancement/recipes/building_blocks/" + name + ".json");
                assertNotNull(adv.getAsJsonObject("rewards"));
            }
        }
    }

    @Test
    void regionalPlantsTerrestrialFilterExcludesMarineAndLiquidsSafeWithoutMixins() {
        for (RegionalPlants.Kind kind : RegionalPlants.Kind.values()) {
            BlockState st = RegionalPlants.state(kind);
            assertNotNull(st, "Missing registered plant state for " + kind);
            assertEquals(!kind.marine, RegionalPlants.isRegionalTerrestrial(st),
                "isRegionalTerrestrial mismatch for " + kind + " (marine=" + kind.marine + ")");
        }
        assertNotNull(CaveLiquids.flowingWater(7, false));
        assertNotNull(CaveLiquids.flowingWater(8, true));
        assertDoesNotThrow(MarineKarst::clearCaches);
        assertDoesNotThrow(MicrogeomorphologyDecorator::clearCaches);
    }

    @Test
    void fieldShrubsSupportsDappledAndPaleAndDistributesWindSweptUniformly() throws Exception {
        Method biomeSpec = FieldShrubs.class.getDeclaredMethod("biomeSpec", String.class);
        biomeSpec.setAccessible(true);
        Object dappled = biomeSpec.invoke(null, "dappled_forest");
        Object pale = biomeSpec.invoke(null, "pale_garden");
        Object plains = biomeSpec.invoke(null, "plains");
        assertNotNull(dappled, "dappled_forest must resolve to DAPPLED_SPEC");
        assertNotNull(pale, "pale_garden must resolve to PALE_SPEC");
        assertNotEquals(plains, dappled);
        assertNotEquals(plains, pale);

        Method pickShape = FieldShrubs.class.getDeclaredMethod("pickShape", biomeSpec.getReturnType(), boolean.class, long.class);
        pickShape.setAccessible(true);
        Map<Object, Integer> counts = new HashMap<>();
        int samples = 2000;
        for (long i = 0; i < samples; i++) {
            Object sh = pickShape.invoke(null, plains, true, i);
            counts.merge(sh, 1, Integer::sum);
        }
        assertTrue(counts.size() >= 3, "Wind-swept shrub shapes should have >=3 distinct shapes, got " + counts.size());
        int maxCount = counts.values().stream().mapToInt(Integer::intValue).max().orElse(0);
        assertTrue(maxCount < samples * 0.55, "Wind-swept shrub distribution must not collapse onto 1 shape (max=" + maxCount + "/" + samples + ")");

        BlockState paleLog = SizedWoodParts.naturalLogByTier("pale_oak", 2, Direction.Axis.Y, Blocks.PALE_OAK_LOG.defaultBlockState());
        BlockState poplarLog = SizedWoodParts.naturalLogByTier("poplar", 2, Direction.Axis.Y, Blocks.BIRCH_LOG.defaultBlockState());
        assertNotEquals(SizedWoodParts.naturalLogByTier("oak", 2, Direction.Axis.Y, Blocks.OAK_LOG.defaultBlockState()), paleLog);
        assertNotEquals(SizedWoodParts.naturalLogByTier("oak", 2, Direction.Axis.Y, Blocks.OAK_LOG.defaultBlockState()), poplarLog);
    }

    @Test
    void regionalTintMathSuppressionIsReentrantAndBridgeRailingsConnectAlongAxis() throws Exception {
        assertFalse(RegionalTintMath.isBiomeTintSuppressed());
        boolean outer = RegionalTintMath.beginRawBiomeColor();
        assertTrue(RegionalTintMath.isBiomeTintSuppressed());
        boolean inner = RegionalTintMath.beginRawBiomeColor();
        assertTrue(RegionalTintMath.isBiomeTintSuppressed());
        RegionalTintMath.endRawBiomeColor(inner);
        assertTrue(RegionalTintMath.isBiomeTintSuppressed());
        RegionalTintMath.endRawBiomeColor(outer);
        assertFalse(RegionalTintMath.isBiomeTintSuppressed());

        Method connect = RiverBridgeDecorator.class.getDeclaredMethod("connectRailing", BlockState.class, boolean.class, boolean.class, boolean.class);
        connect.setAccessible(true);
        BlockState fenceX = (BlockState) connect.invoke(null, Blocks.OAK_FENCE.defaultBlockState(), true, true, true);
        assertTrue(fenceX.getValue(FenceBlock.WEST) && fenceX.getValue(FenceBlock.EAST));
        assertFalse(fenceX.getValue(FenceBlock.NORTH) || fenceX.getValue(FenceBlock.SOUTH));

        BlockState wallZ = (BlockState) connect.invoke(null, Blocks.STONE_BRICK_WALL.defaultBlockState(), false, true, true);
        assertEquals(WallSide.LOW, wallZ.getValue(WallBlock.NORTH));
        assertEquals(WallSide.LOW, wallZ.getValue(WallBlock.SOUTH));
        assertEquals(WallSide.NONE, wallZ.getValue(WallBlock.EAST));
        assertFalse(wallZ.getValue(WallBlock.UP), "Continuous straight wall railing should clear center post UP");
    }

    private static Set<String> monsterTypes(JsonObject biomeJson) {
        Set<String> result = new HashSet<>();
        JsonArray monsters = biomeJson.getAsJsonObject("attributes")
            .getAsJsonObject("minecraft:gameplay/natural_mob_spawns")
            .getAsJsonObject("argument")
            .getAsJsonObject("spawns_by_category")
            .getAsJsonArray("monster");
        for (JsonElement el : monsters) {
            result.add(el.getAsJsonObject().get("type").getAsString());
        }
        return result;
    }

    private static Set<String> tagValues(JsonObject tagJson) {
        Set<String> result = new HashSet<>();
        for (JsonElement el : tagJson.getAsJsonArray("values")) {
            result.add(el.getAsString());
        }
        return result;
    }
}
