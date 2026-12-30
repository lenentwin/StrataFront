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
import dev.stratafront.terrain.VerticalBiomes;
import dev.stratafront.terrain.WorldBounds;
import dev.stratafront.terrain.WorldOption;
import dev.stratafront.terrain.YellowstoneGeothermal;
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
        assertFalse(coldAnimals.contains("stratafront_wgo:volcanic_caldera"),
            "Hot volcanic_caldera must not spawn cold-variant farm animals");
        Set<String> warmAnimals = tagValues(loadJson("/data/minecraft/tags/worldgen/biome/spawns_warm_variant_farm_animals.json"));
        assertTrue(warmAnimals.contains("stratafront_wgo:volcanic_caldera"),
            "Hot volcanic_caldera should belong to warm-variant farm animals");
        Set<String> coldFrogs = tagValues(loadJson("/data/minecraft/tags/worldgen/biome/spawns_cold_variant_frogs.json"));
        assertTrue(coldFrogs.contains("stratafront_wgo:tundra"));
        assertTrue(coldFrogs.contains("stratafront_wgo:alpine_crags"));
        assertFalse(coldFrogs.contains("stratafront_wgo:shield"),
            "Temperate shield must not spawn freezing-biome cold frogs");
        assertFalse(coldFrogs.contains("stratafront_wgo:yellowstone_basin"),
            "Temperate yellowstone_basin must not spawn freezing-biome cold frogs");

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

        // NaN / negative / zero tint weights must leave base RGB untouched
        int base = 0x5A8F32;
        assertEquals(base, RegionalTintMath.tintSteppeGrass(base, Double.NaN));
        assertEquals(base, RegionalTintMath.tintSteppeFoliage(base, Double.NaN));
        assertEquals(base, RegionalTintMath.tintGlacialWater(base, Double.NaN));
        assertEquals(base, RegionalTintMath.tintSteppeGrass(base, -1.0));
        assertEquals(base, RegionalTintMath.tintGlacialWater(base, 0.0));
    }

    @Test
    void protectFluidBasinsPreservesOverlappingFluidCavernsAndDryStoneBowls() throws Exception {
        Method protect = TectonicCaveGenerator.class.getDeclaredMethod(
            "protectFluidBasins", List.class, TectonicCaveGenerator.Interval.class, double.class
        );
        protect.setAccessible(true);
        Method join = TectonicCaveGenerator.class.getDeclaredMethod("join", List.class);
        join.setAccessible(true);

        // Case 1: Two overlapping water caverns whose floors differ by 1 block ([50..75, w=55] and [51..60, w=56])
        // plus a deeper dry cave [20..48]. Both fluid intervals must survive (upper dome 61..75 preserved!),
        // while the deeper dry cave is trimmed below the >=3-block stone bowl underneath y=50.
        List<TectonicCaveGenerator.Interval> voids1 = new ArrayList<>(List.of(
            new TectonicCaveGenerator.Interval(20, 48, TectonicCaveGenerator.KIND_KARST, TerrainEngine.NO_WATER, TerrainEngine.NO_WATER, 0f, 0, false),
            new TectonicCaveGenerator.Interval(50, 75, TectonicCaveGenerator.KIND_KARST, 55, TerrainEngine.NO_WATER, 0f, 0, false),
            new TectonicCaveGenerator.Interval(51, 60, TectonicCaveGenerator.KIND_KARST, 56, TerrainEngine.NO_WATER, 0f, 0, false)
        ));
        protect.invoke(null, voids1, null, 0.0);
        voids1.sort((a, b) -> Integer.compare(a.bottom(), b.bottom()));
        var merged1 = (TectonicCaveGenerator.Interval[]) join.invoke(null, voids1);
        assertEquals(2, merged1.length, "Expected trimmed deep dry cave + merged fluid cavern");
        assertTrue(merged1[0].top() <= 46, "Deep dry cave must stay >=3 blocks below merged fluid floor 50, got top=" + merged1[0].top());
        assertEquals(50, merged1[1].bottom());
        assertEquals(75, merged1[1].top(), "Overlapping fluid cavern upper dome [61..75] must never be deleted");
        assertEquals(56, merged1[1].water());

        // Case 2: Same-fluid caverns differing by 2 blocks ([49..75, w=55] and [51..60, w=56]) + deeper dry [20..47].
        List<TectonicCaveGenerator.Interval> voids2 = new ArrayList<>(List.of(
            new TectonicCaveGenerator.Interval(20, 47, TectonicCaveGenerator.KIND_KARST, TerrainEngine.NO_WATER, TerrainEngine.NO_WATER, 0f, 0, false),
            new TectonicCaveGenerator.Interval(49, 75, TectonicCaveGenerator.KIND_KARST, 55, TerrainEngine.NO_WATER, 0f, 0, false),
            new TectonicCaveGenerator.Interval(51, 60, TectonicCaveGenerator.KIND_KARST, 56, TerrainEngine.NO_WATER, 0f, 0, false)
        ));
        protect.invoke(null, voids2, null, 0.0);
        voids2.sort((a, b) -> Integer.compare(a.bottom(), b.bottom()));
        var merged2 = (TectonicCaveGenerator.Interval[]) join.invoke(null, voids2);
        assertEquals(2, merged2.length);
        assertTrue(merged2[0].top() <= 45, "Stone bowl below floor 49 must be >=3 blocks thick");
        assertEquals(49, merged2[1].bottom());
        assertEquals(75, merged2[1].top());

        // Case 3: Dry cave 1 block below perched fluid ([50..65, dry] + [51..60, w=56]) + deeper dry [20..48].
        List<TectonicCaveGenerator.Interval> voids3 = new ArrayList<>(List.of(
            new TectonicCaveGenerator.Interval(20, 48, TectonicCaveGenerator.KIND_KARST, TerrainEngine.NO_WATER, TerrainEngine.NO_WATER, 0f, 0, false),
            new TectonicCaveGenerator.Interval(50, 65, TectonicCaveGenerator.KIND_KARST, TerrainEngine.NO_WATER, TerrainEngine.NO_WATER, 0f, 0, false),
            new TectonicCaveGenerator.Interval(51, 60, TectonicCaveGenerator.KIND_KARST, 56, TerrainEngine.NO_WATER, 0f, 0, false)
        ));
        protect.invoke(null, voids3, null, 0.0);
        voids3.sort((a, b) -> Integer.compare(a.bottom(), b.bottom()));
        var merged3 = (TectonicCaveGenerator.Interval[]) join.invoke(null, voids3);
        assertEquals(2, merged3.length);
        assertTrue(merged3[0].top() <= 46, "Deeper dry cave must not breach stone bowl under dry+fluid junction at y=50");
        assertEquals(50, merged3[1].bottom());
        assertEquals(56, merged3[1].water());
    }

    @Test
    void verticalBiomesAndCoupledZonesHonorCaveWetnessSmoothly() {
        TerrainSettings defaultSettings = TerrainSettings.defaults();
        TerrainSettings drySettings = defaultSettings.withOption(WorldOption.CAVE_WETNESS, 0.0);
        TerrainEngine defaultEngine = new TerrainEngine(42L, defaultSettings, new WorldBounds(-64, 1728, 63));
        TerrainEngine dryEngine = new TerrainEngine(42L, drySettings, new WorldBounds(-64, 1728, 63));

        // Verify coupledAt continuity near wetness=1.0 even when custom weights.wet < 1.0 (e.g. 0.45)
        int maxNonAlpineY = defaultEngine.bounds().seaLevel() + defaultSettings.caves().zones().alpineRelief() - 1;
        TerrainEngine.Column warmCol = null;
        for (int z = -2000; z <= 2000 && warmCol == null; z += 128) {
            for (int x = -2000; x <= 2000 && warmCol == null; x += 128) {
                TerrainEngine.Column c = defaultEngine.sample(x, z);
                if (c.height() >= 65 && c.height() <= maxNonAlpineY && !c.underground().present()) {
                    warmCol = c;
                }
            }
        }
        assertNotNull(warmCol, "Expected a non-alpine lowland column for coupledAt continuity test");
        CaveZoneSettings lowWetCfg = CaveZoneSettings.ZoneControl.WET_WEIGHT.write(defaultSettings.caves(), 0.45).zones();
        CaveZones highPatchNear1 = new CaveZones(warmCol, defaultEngine.bounds(), lowWetCfg, 0.90, -0.5, -0.5, 0.0, 0.99);
        assertEquals(CaveZones.Zone.WET, highPatchNear1.coupledAt(CaveZones.SurfaceCaveStyle.LUSH, 20, false),
            "coupledAt(LUSH) at wetness=0.99 with patch=0.90 and weights.wet=0.45 must remain WET continuously approaching wetness=1.0");

        int dryWetBiomes = 0;
        for (int z = -1200; z <= 1200; z += 48) {
            for (int x = -1200; x <= 1200; x += 48) {
                VerticalBiomes.Column vcDry = VerticalBiomes.sample(dryEngine, 42L, x, z);
                for (int y = vcDry.minY(); y <= vcDry.maxY(); y += 16) {
                    if (vcDry.kindAt(y) == VerticalBiomes.Kind.WET) {
                        dryWetBiomes++;
                    }
                }
            }
        }
        assertEquals(0, dryWetBiomes, "CAVE_WETNESS=0.0 must never emit WET vertical cave biomes");
        defaultEngine.clearCaches();
        dryEngine.clearCaches();
    }

    @Test
    void sgvkPruneOutOfBoundsPlantGroupsDropsOrphanedUpperHalves() throws Exception {
        Class<?> tileBuilder = Class.forName("dev.stratafront.compat.sgvk.StrataSgvkTileBuilder");
        Class<?> scratchCls = Class.forName("dev.stratafront.compat.sgvk.StrataSgvkTileBuilder$TileScratch");
        var ctor = scratchCls.getDeclaredConstructor();
        ctor.setAccessible(true);
        Object sc = ctor.newInstance();
        Field plantYField = scratchCls.getDeclaredField("plantY");
        Field plantStateField = scratchCls.getDeclaredField("plantState");
        plantYField.setAccessible(true);
        plantStateField.setAccessible(true);
        int[] py = (int[]) plantYField.get(sc);
        BlockState[] ps = (BlockState[]) plantStateField.get(sc);

        // Contiguous 2-block tall plant [63, 64] straddling minY=64 -> BOTH must be dropped;
        // intact 2-block plant [66, 67] inside [64, 70) -> kept;
        // upper-clipped 2-block plant [69, 70] straddling maxY=70 -> BOTH dropped.
        py[0] = 63; ps[0] = Blocks.TALL_GRASS.defaultBlockState();
        py[1] = 64; ps[1] = Blocks.TALL_GRASS.defaultBlockState();
        py[2] = 66; ps[2] = Blocks.TALL_GRASS.defaultBlockState();
        py[3] = 67; ps[3] = Blocks.TALL_GRASS.defaultBlockState();
        py[4] = 69; ps[4] = Blocks.TALL_GRASS.defaultBlockState();
        py[5] = 70; ps[5] = Blocks.TALL_GRASS.defaultBlockState();

        Method prune = tileBuilder.getDeclaredMethod("pruneOutOfBoundsPlantGroups", scratchCls, int.class, int.class, int.class);
        prune.setAccessible(true);
        int kept = (int) prune.invoke(null, sc, 6, 64, 70);
        assertEquals(2, kept, "Only the intact [66, 67] plant group should remain");
        assertEquals(66, py[0]);
        assertEquals(67, py[1]);
    }

    @Test
    void largeOrganicLakeBanksAvoidEggCartonOscillationsAndHighPlateauCraters() {
        String presetJson = """
            {
              "caves": { "entrances": { "mega_chance": 0.07 } },
              "natural": { "foothills": 1.65, "slope_complexity": 0.9 },
              "landscape": { "peak_sharpness": 2.0, "relief": 1.22, "ridge_length": 11200.0 },
              "world_options": {
                "vertical_scale": 1.12, "cliff_height": 88.0, "cliff_frequency": 0.45,
                "spur_strength": 1.55, "gorge_width": 1.15, "gorge_depth": 56.0,
                "fjord_frequency": 0.65, "island_profile": 5.0, "massif_variation": 1.25,
                "river_rework": 1.0, "ocean_rework": 1.0, "regional_identity": 1.0,
                "regional_biomes": 1.0, "scenic_detail": 1.0
              },
              "algorithm_version": 4,
              "mountains": 1.64
            }
            """;
        TerrainSettings settings = TerrainSettings.CODEC.parse(JsonOps.INSTANCE, JsonParser.parseString(presetJson)).getOrThrow();
        TerrainEngine te = new TerrainEngine(1604392745606411822L, settings);

        // Regression site (-88377, -172578) previously oscillated 175 -> 157 -> 178 every ~44 blocks
        // from folding LakeBasins fineEdge noise, or carved a 45-block dry crater (175 -> 130) into the plateau.
        int prevH = Integer.MIN_VALUE;
        int minH = Integer.MAX_VALUE;
        int maxStep5 = 0;
        for (int dx = -60; dx <= 60; dx += 5) {
            TerrainEngine.Column col = te.sample(-88377 + dx, -172578);
            int h = col.height();
            minH = Math.min(minH, h);
            if (prevH != Integer.MIN_VALUE) {
                maxStep5 = Math.max(maxStep5, Math.abs(h - prevH));
            }
            prevH = h;
        }
        assertTrue(minH >= 158, "High savanna/plains plateau above sea-level lake must not be excavated into a deep dry crater (minH=" + minH + ")");
        assertTrue(maxStep5 <= 5, "Plateau above large organic lake must stay smooth with zero egg-carton jumps (maxStep5=" + maxStep5 + ")");

        // Same-level river (head=63) crossing deep sea-level lake (wl=63, bed~50) at (-88112, -170969)
        // must NOT trigger RiverLakeContact's tunnel-roof lift into a shallow Y=61 underwater ridge ("worm").
        TerrainEngine.Column midLake = te.sample(-88112, -170969);
        assertTrue(midLake.lake() && midLake.waterLevel() == 63, "Expected open lake water at (-88112, -170969)");
        assertTrue(midLake.height() <= 55,
            "Same-level river passing through deep lake must not raise a shallow Y=61 worm ridge (got h=" + midLake.height() + ")");
        te.clearCaches();
    }

    @Test
    void yellowstoneBasinsReliablySpawnBothHotSpringsAndGeysers() {
        // Seed 2026090 previously spawned 0 springs and 0 geysers across an entire 83-cell Yellowstone basin
        // due to mismatched thresholds between computeColumn and isYellowstoneFieldAt / validateCell.
        long[] seeds = {42L, 2026090L};
        int[][] centers = {{-3547, 1469}, {236, 97}};
        for (int idx = 0; idx < seeds.length; idx++) {
            TerrainEngine te = new TerrainEngine(seeds[idx], TerrainSettings.defaults());
            int springCols = 0;
            int geyserCols = 0;
            for (int dz = -420; dz <= 420; dz += 6) {
                for (int dx = -420; dx <= 420; dx += 6) {
                    int bx = centers[idx][0] + dx;
                    int bz = centers[idx][1] + dz;
                    TerrainEngine.Column col = te.sample(bx, bz);
                    if (col.biome() != BiomeKind.YELLOWSTONE_BASIN) continue;
                    YellowstoneGeothermal.Sample ys = te.yellowstoneAt(bx, bz, col);
                    if (!ys.present()) continue;
                    int m = ys.materialCode();
                    if (m >= YellowstoneGeothermal.MAT_POOL_DEEP && m <= YellowstoneGeothermal.MAT_RING_ORANGE) {
                        springCols++;
                    } else if (m == YellowstoneGeothermal.MAT_GEYSER_CONE || m == YellowstoneGeothermal.MAT_GEYSER_VENT) {
                        geyserCols++;
                    }
                }
            }
            te.clearCaches();
            assertTrue(springCols >= 20, "Seed " + seeds[idx] + " Yellowstone basin must spawn hot springs, got " + springCols);
            assertTrue(geyserCols >= 8, "Seed " + seeds[idx] + " Yellowstone basin must spawn geyser cones, got " + geyserCols);
        }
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
