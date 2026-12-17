package dev.stratafront.client;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import dev.stratafront.terrain.BiomeKind;
import dev.stratafront.terrain.TectonicCaveGenerator;
import dev.stratafront.terrain.TerrainEngine;
import dev.stratafront.terrain.TerrainSettings;
import dev.stratafront.terrain.WorldOption;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class AtlasPresetTest {

    @Test
    void infinitePlainsStillMatchesThePreWoodlandRuleMap() {
        var current = AtlasPreset.INFINITE_PLAINS.settings();
        var old = TerrainSettings.CODEC.encodeStart(JsonOps.INSTANCE, current).getOrThrow().getAsJsonObject();
        var rules = old.getAsJsonObject("biomes");
        rules.remove("alder_carr");
        rules.remove("larch_woodland");
        assertEquals(current, TerrainSettings.CODEC.parse(JsonOps.INSTANCE, old).getOrThrow());
        old.remove("algorithm_version");
        assertTrue(current.sameParametersAs(TerrainSettings.CODEC.parse(JsonOps.INSTANCE, old).getOrThrow()));
        assertEquals(0, current.rule(BiomeKind.SHIELD).weight());
        assertFalse(current.withOption(WorldOption.WOODLAND_MIX, 1)
            .withOption(WorldOption.WOODLAND_BIOMES, 1).woodlandBiomesEnabled());
    }

    @Test
    void allSevenPresetsBuildValidSettingsAndRespectForestDensityCap() {
        AtlasPreset[] presets = AtlasPreset.values();
        assertArrayEquals(new AtlasPreset[]{
            AtlasPreset.STRATAFRONT, AtlasPreset.CHILL, AtlasPreset.SMALL_WORLD, AtlasPreset.EXTENDED,
            AtlasPreset.GIGAPHILIA, AtlasPreset.EXTREME_HILLS, AtlasPreset.INFINITE_PLAINS
        }, presets);

        for (AtlasPreset preset : presets) {
            TerrainSettings s = preset.settings();
            assertNotNull(s, preset.name());
            assertNotNull(preset.heightTier(), preset.name());
            assertTrue(s.landscape().forestDensity() <= 0.66,
                preset.name() + " forestDensity must be <= 0.66, was " + s.landscape().forestDensity());

            var encoded = TerrainSettings.CODEC.encodeStart(JsonOps.INSTANCE, s).result();
            assertTrue(encoded.isPresent(), preset.name() + " failed CODEC encode");
            var decoded = TerrainSettings.CODEC.parse(JsonOps.INSTANCE, encoded.get()).result();
            assertTrue(decoded.isPresent(), preset.name() + " failed CODEC decode");
            assertEquals(s, decoded.get(), preset.name() + " CODEC round-trip mismatch");

            assertEquals(preset == AtlasPreset.GIGAPHILIA, preset.hasHeavyWarning(), preset.name());
        }
    }

    @Test
    void packagedNewWorldMatchesStratafrontPresetWithAllExperimentalAndMicrogeomorphologyEnabled() throws IOException {
        var preset = resource("/data/stratafront_wgo/worldgen/world_preset/overworld.json");
        var overworld = preset.getAsJsonObject("dimensions").getAsJsonObject("minecraft:overworld");
        var generator = overworld.getAsJsonObject("generator");
        assertEquals("stratafront_wgo:terrain", generator.get("type").getAsString());
        var raw = generator.getAsJsonObject("biome_source").getAsJsonObject("settings");
        var decoded = TerrainSettings.CODEC.parse(JsonOps.INSTANCE, raw).getOrThrow();
        var tier = AtlasPreset.STRATAFRONT.heightTier();
        assertEquals(AtlasHeightTier.STANDARD, tier);
        assertEquals("stratafront_wgo:" + tier.dimensionPath(), overworld.get("type").getAsString());
        var dimension = resource("/data/stratafront_wgo/dimension_type/" + tier.dimensionPath() + ".json");
        assertEquals(1, dimension.get("coordinate_scale").getAsDouble());
        assertEquals(tier.minY(), dimension.get("min_y").getAsInt());
        assertEquals(tier.height(), dimension.get("height").getAsInt());
        assertEquals(tier.height(), dimension.get("logical_height").getAsInt());

        var standard = AtlasPreset.STRATAFRONT.settings();
        assertEquals(standard, decoded, "overworld.json must match AtlasPreset.STRATAFRONT.settings() 1:1");
        var living = AtlasLivingEffects.initial(decoded, true);
        assertTrue(living.enabled());
        assertEquals(decoded, living.effective());
        assertEquals(standard, living.toggle().effective());
        assertEquals(new AtlasLivingEffects(decoded, false), AtlasLivingEffects.initial(decoded, false));

        // All 7 built-in presets must enable every experimental toggle + microgeomorphology out of the box
        for (AtlasPreset p : AtlasPreset.values()) {
            TerrainSettings ps = p.settings();
            for (var flag : new WorldOption[]{
                WorldOption.VERTICAL_BIOMES, WorldOption.SCENIC_DETAIL, WorldOption.ALPINE_SHALLOWS,
                WorldOption.EDGE_CROWNS, WorldOption.WATERFALL_STRATA, WorldOption.TREE_SILHOUETTES,
                WorldOption.WOODLAND_MIX, WorldOption.WOODLAND_BIOMES, WorldOption.NATURAL_MEADOWS,
                WorldOption.DRY_HOLLOWS, WorldOption.JUNGLE_SOIL, WorldOption.JUNGLE_FERNS,
                WorldOption.LOCAL_BOULDERS, WorldOption.SPRINGS_ENABLED,
                WorldOption.GULLIES_ENABLED, WorldOption.DRY_STREAMS_ENABLED,
                WorldOption.WATER_WIND_TRACES, WorldOption.REGIONAL_IDENTITY,
                WorldOption.RIVER_REWORK, WorldOption.OCEAN_REWORK
            }) {
                assertEquals(1.0, ps.option(flag), 1e-9, p.name() + " must enable " + flag.key());
            }
            assertTrue(ps.option(WorldOption.OROGRAPHIC_MOISTURE) > 0.0, p.name() + " orographic_moisture");
            assertTrue(ps.option(WorldOption.FJORD_FREQUENCY) > 0.0, p.name() + " fjord_frequency");
        }

        // Small World scales microgeomorphology frequency & scale down cleanly
        TerrainSettings small = AtlasPreset.SMALL_WORLD.settings();
        assertTrue(small.springsFrequency() < 1.0 && small.springsScale() < 1.0);
        assertTrue(small.gulliesFrequency() < 1.0 && small.gulliesScale() < 1.0);
        assertTrue(small.dryStreamsFrequency() < 1.0 && small.dryStreamsScale() < 1.0);

        // Legacy empty JSON / minimal .34 world_gen_settings must still decode cleanly (all opt-ins OFF)
        var legacy34 = new JsonObject();
        legacy34.addProperty("algorithm_version", TerrainSettings.V1_ALGORITHM_VERSION);
        assertEquals(TerrainSettings.defaults().withAlgorithmVersion(TerrainSettings.V1_ALGORITHM_VERSION),
            TerrainSettings.CODEC.parse(JsonOps.INSTANCE, legacy34).getOrThrow());
        var currentMinimal = new JsonObject();
        currentMinimal.addProperty("algorithm_version", TerrainSettings.CURRENT_ALGORITHM_VERSION);
        assertEquals(TerrainSettings.defaults(),
            TerrainSettings.CODEC.parse(JsonOps.INSTANCE, currentMinimal).getOrThrow());
        assertEquals(TerrainSettings.defaults().withAlgorithmVersion(0),
            TerrainSettings.CODEC.parse(JsonOps.INSTANCE, new JsonObject()).getOrThrow());
    }

    private static JsonObject resource(String path) throws IOException {
        try (var stream = AtlasPresetTest.class.getResourceAsStream(path)) {
            assertNotNull(stream, path);
            return JsonParser.parseReader(new InputStreamReader(stream, StandardCharsets.UTF_8)).getAsJsonObject();
        }
    }

    @Test
    void overlayIsReversibleOnEveryPresetAndPreservesOrdinaryEdits() {
        // Verify reversibility on clean base (TerrainSettings.defaults()) as well as all 7 presets
        var clean = new AtlasLivingEffects(TerrainSettings.defaults(), true);
        var cleanEff = clean.effective();
        for (var flag : AtlasLivingEffects.FLAGS) {
            assertEquals(1, cleanEff.option(flag));
            cleanEff = cleanEff.withOption(flag, 0);
        }
        assertEquals(1, cleanEff.option(WorldOption.LOCAL_BOULDERS));
        assertEquals(TerrainSettings.defaults(), cleanEff.withOption(WorldOption.LOCAL_BOULDERS, 0));
        assertEquals(TerrainSettings.defaults(), clean.toggle().effective());

        var state = new AtlasLivingEffects(TerrainSettings.defaults(), true);
        for (var preset : AtlasPreset.values()) {
            state = state.withBase(preset.settings());
            assertTrue(state.enabled());
            var actual = state.effective();
            for (var flag : AtlasLivingEffects.FLAGS) {
                assertEquals(1, actual.option(flag), preset.name());
            }
            assertEquals(1, actual.option(WorldOption.LOCAL_BOULDERS));
            assertEquals(preset.settings(), state.toggle().effective());
        }
        for (var parameter : AtlasParameter.values()) {
            boolean locked = AtlasLivingEffects.FLAGS.stream().anyMatch(flag -> flag.key().equals(parameter.key()));
            assertEquals(locked, state.locks(parameter), parameter.name());
            assertFalse(state.toggle().locks(parameter));
        }
        var edited = state.base().withOption(WorldOption.SPAWN_CUSTOM, 1)
            .withOption(WorldOption.SPAWN_X, -104).withOption(WorldOption.SPAWN_Z, 988)
            .withOption(WorldOption.VERTICAL_BIOMES, 1)
            .withRule(BiomeKind.SHIELD, new TerrainSettings.BiomeRule(0, 3, 5, 1, 0));
        state = state.withBase(edited);
        assertEquals(edited, state.toggle().effective());
        assertFalse(state.effective().woodlandBiomesEnabled(), "Must not override zero Shield weight");
        for (int mask = 0; mask < 128; mask++) {
            var mixed = edited;
            for (int i = 0; i < 7; i++) mixed = mixed.withOption(AtlasLivingEffects.FLAGS.get(i), mask >> i & 1);
            assertEquals(state.effective(), state.withBase(mixed).effective());
            assertEquals(mixed, state.withBase(mixed).toggle().effective());
        }
    }

    @Test
    void stratafrontPresetHasTallerAndGranderMountainsThanLegacyDefaults() {
        TerrainSettings legacy = TerrainSettings.defaults();
        assertEquals(2.0, legacy.scale(), 1e-9);
        assertEquals(1700.0 / 1500.0, legacy.mountains(), 1e-9);
        assertEquals(6000.0, legacy.landscape().ridgeLength(), 1e-9);
        assertEquals(3.0, legacy.landscape().peakSharpness(), 1e-9);
        assertEquals(250.0, legacy.landscape().riverWidth(), 1e-9);
        assertEquals(1500.0, legacy.landscape().lakeRadius(), 1e-9);
        assertEquals(500.0, legacy.option(WorldOption.RIDGE_GAP_WIDTH), 1e-9);
        assertEquals(10000.0, legacy.option(WorldOption.RIVER_MIN_LENGTH), 1e-9);

        TerrainSettings sf = AtlasPreset.STRATAFRONT.settings();
        assertTrue(sf.mountains() > legacy.mountains(), "STRATAFRONT mountains must be higher than legacy defaults");
        assertTrue(sf.option(WorldOption.VERTICAL_SCALE) > legacy.option(WorldOption.VERTICAL_SCALE), "STRATAFRONT verticalScale must be higher");
        assertTrue(sf.landscape().ridgeLength() > legacy.landscape().ridgeLength(), "STRATAFRONT ridges must be longer/larger");
        assertTrue(AtlasParameter.FOOTHILLS.read(sf, null) > AtlasParameter.FOOTHILLS.read(legacy, null));

        // Real terrain height audit comparing STRATAFRONT vs legacy defaults on the same landmass profile & seed
        var bounds = AtlasPreset.STRATAFRONT.heightTier().toWorldBounds();
        TerrainEngine legacyEng = new TerrainEngine(20261215L, legacy.withOption(WorldOption.ISLAND_PROFILE, sf.islandProfile()), bounds);
        TerrainEngine sfEng = new TerrainEngine(20261215L, sf, bounds);
        int legacyMax = 0, sfMax = 0;
        int legacyHigh = 0, sfHigh = 0;
        for (int z = -7000; z <= 7000; z += 350) {
            for (int x = -7000; x <= 7000; x += 350) {
                int lh = legacyEng.sample(x, z).height();
                int sh = sfEng.sample(x, z).height();
                if (lh > legacyMax) legacyMax = lh;
                if (sh > sfMax) sfMax = sh;
                if (lh >= 600) legacyHigh++;
                if (sh >= 600) sfHigh++;
            }
        }
        System.out.printf("StrataFrontMountainAudit legacyMax=%d sfMax=%d legacyHigh600=%d sfHigh600=%d%n",
            legacyMax, sfMax, legacyHigh, sfHigh);
        assertTrue(sfMax >= legacyMax + 80, "STRATAFRONT max peak must be substantially taller: sf=" + sfMax + " legacy=" + legacyMax);
        assertTrue(sfMax <= bounds.maxY() - 24, "STRATAFRONT peaks must stay safely under STANDARD maxY ceiling: " + sfMax);
        assertTrue(sfHigh > legacyHigh, "STRATAFRONT must have more grand >=600 mountain massifs");
    }

    @Test
    void autumnDappledForestNeverSpawns() {
        TerrainEngine engine = new TerrainEngine(20261208L, TerrainSettings.defaults());
        for (int z = -6000; z <= 6000; z += 160) {
            for (int x = -6000; x <= 6000; x += 160) {
                assertNotEquals(BiomeKind.DAPPLED_FOREST, engine.sample(x, z).biome(),
                    "Autumn DAPPLED_FOREST must never spawn at " + x + "," + z);
            }
        }
    }

    @Test
    void mantleLavaVaultsStaySealedFromNonLavaCaves() {
        TerrainEngine engine = new TerrainEngine(20261208L, TerrainSettings.defaults());
        int mantleSeen = 0;
        for (int z = -1200; z <= 1200; z += 24) {
            for (int x = -1200; x <= 1200; x += 24) {
                var col = engine.sample(x, z);
                var cave = engine.caves().sample(x, z, col);
                var intervals = cave.faults();
                for (int i = 0; i < intervals.length; i++) {
                    var a = intervals[i];
                    if (a.kind() != TectonicCaveGenerator.KIND_MANTLE) continue;
                    mantleSeen++;
                    for (int j = 0; j < intervals.length; j++) {
                        if (i == j) continue;
                        var b = intervals[j];
                        if (b.kind() == TectonicCaveGenerator.KIND_MANTLE || b.kind() == TectonicCaveGenerator.KIND_LAVA_TUBE) {
                            continue;
                        }
                        int gap = b.bottom() > a.top() ? b.bottom() - a.top() : a.bottom() - b.top();
                        assertTrue(gap >= 10,
                            "Non-lava cave breached sealed mantle vault at " + x + "," + z + " gap=" + gap);
                    }
                }
            }
        }
        assertTrue(mantleSeen > 0, "Expected to encounter at least one sealed mantle vault");
    }

    @Test
    void gigaphiliaUsesPost2032Sky4kHeightBoundsAndColossalPeaks() throws Exception {
        var tier = AtlasPreset.GIGAPHILIA.heightTier();
        assertEquals(-304, tier.minY());
        assertEquals(3792, tier.maxY());
        assertEquals(4096, tier.height());

        // Verify GIGAPHILIA actually drives colossal alpine peaks way above vanilla Y=2032!
        TerrainEngine engine = new TerrainEngine(42L, AtlasPreset.GIGAPHILIA.settings(), tier.toWorldBounds());
        int maxY = 0;
        for (int z = -14000; z <= 14000; z += 360) {
            for (int x = -14000; x <= 14000; x += 360) {
                int h = engine.sample(x, z).height();
                if (h > maxY) maxY = h;
            }
        }
        System.out.println("GigaphiliaSkyAudit maxPeakY=" + maxY);
        assertTrue(maxY > 2500, "Gigaphilia 4K Sky must generate colossal peaks above Y=2500, got " + maxY);
        assertTrue(maxY <= 3775, "Gigaphilia peaks must remain safely under +3792 ceiling, got " + maxY);

        // Verify shareable SF2: preset code round-trip with pinned spawn coordinates
        TerrainSettings custom = AtlasPreset.GIGAPHILIA.settings()
            .withOption(WorldOption.SPAWN_CUSTOM, 1)
            .withOption(WorldOption.SPAWN_X, 1234)
            .withOption(WorldOption.SPAWN_Z, -5678);
        String code = AtlasPresetLibrary.encodeShareCode(custom, AtlasHeightTier.ABYSS_4K);
        assertTrue(code.startsWith("SF2:"));
        var decoded = AtlasPresetLibrary.decodeShareCode(code);
        assertEquals(custom, decoded.settings());
        assertEquals(AtlasHeightTier.ABYSS_4K, decoded.resolveHeight(AtlasHeightTier.STANDARD));

        // Verify 3D Atlas Relief layer renders cleanly
        var raster = AtlasRaster.render(engine, new AtlasRaster.View(0, 0, 12000, 96, 64, AtlasRaster.Layer.RELIEF_3D), () -> false);
        assertNotNull(raster);
        assertEquals(96 * 64, raster.pixels().length);
    }

    @Test
    void extendedAndGigaphiliaKeepMantleSealedFromMegacavernsAndReasonableVoidRatio() {
        for (AtlasPreset preset : new AtlasPreset[]{AtlasPreset.EXTENDED, AtlasPreset.GIGAPHILIA}) {
            var bounds = preset.heightTier().toWorldBounds();
            TerrainEngine engine = new TerrainEngine(20261208L, preset.settings(), bounds);
            int mantleSeen = 0;
            long sampled = 0;
            long open = 0;
            for (int z = -768; z <= 768; z += 48) {
                for (int x = -768; x <= 768; x += 48) {
                    var col = engine.sample(x, z);
                    var cave = engine.caves().sample(x, z, col);
                    var prepared = engine.caves().prepareChunk(x, z, x, z);
                    var fast = engine.caves().sample(x, z, col, prepared);
                    assertEquals(cave.chamber(), fast.chamber(), preset.name() + " chamber mismatch at " + x + "," + z);
                    assertArrayEquals(cave.faults(), fast.faults(), preset.name() + " faults mismatch at " + x + "," + z);

                    var mega = cave.chamber();
                    for (var iv : cave.faults()) {
                        if (iv.kind() != TectonicCaveGenerator.KIND_MANTLE) continue;
                        mantleSeen++;
                        if (mega != null) {
                            int gap = mega.bottom() > iv.top() ? mega.bottom() - iv.top() : iv.bottom() - mega.top();
                            assertTrue(gap >= 10,
                                preset.name() + " megacavern breached mantle vault at " + x + "," + z + " gap=" + gap);
                        }
                    }

                    int yMin = bounds.minY() + 16;
                    int yMax = Math.min(col.height() - 16, 400);
                    int step = Math.max(12, (yMax - yMin) / 28);
                    for (int y = yMin; y < yMax; y += step) {
                        sampled++;
                        if (cave.at(y) != TectonicCaveGenerator.SOLID) open++;
                    }
                }
            }
            double voidRatio = sampled == 0 ? 0.0 : (double) open / sampled;
            System.out.printf("PRESET_CAVE_AUDIT %s mantleSeen=%d voidRatio=%.3f%n", preset.name(), mantleSeen, voidRatio);
            assertTrue(mantleSeen > 0, preset.name() + " should contain at least one sealed mantle vault");
            assertTrue(voidRatio > 0.08 && voidRatio < 0.78,
                preset.name() + " voidRatio out of healthy range: " + String.format("%.3f", voidRatio));
        }
    }

    @Test
    void lavaBreakdownChambersStayLaterallySealedFromNonLavaCaves() {
        TerrainEngine engine = new TerrainEngine(20261208L, TerrainSettings.defaults());
        int lavaVaultCols = 0;
        for (int z = -1200; z <= 1200; z += 16) {
            for (int x = -1200; x <= 1200; x += 16) {
                var col = engine.sample(x, z);
                var cave = engine.caves().sample(x, z, col);
                for (var iv : cave.faults()) {
                    if (iv.kind() != TectonicCaveGenerator.KIND_CHAMBER || iv.lava() == TerrainEngine.NO_WATER) continue;
                    lavaVaultCols++;
                    for (int[] d : new int[][]{{6, 0}, {-6, 0}, {0, 6}, {0, -6}}) {
                        int nx = x + d[0], nz = z + d[1];
                        var ncol = engine.sample(nx, nz);
                        var ncave = engine.caves().sample(nx, nz, ncol);
                        for (var niv : ncave.faults()) {
                            boolean isLava = niv.kind() == TectonicCaveGenerator.KIND_MANTLE
                                || niv.kind() == TectonicCaveGenerator.KIND_LAVA_TUBE
                                || (niv.kind() == TectonicCaveGenerator.KIND_CHAMBER && niv.lava() != TerrainEngine.NO_WATER);
                            if (isLava) continue;
                            boolean overlaps = niv.bottom() <= iv.top() && niv.top() >= iv.bottom();
                            assertFalse(overlaps,
                                "Non-lava cave breached lava chamber laterally near " + x + "," + z
                                    + " -> " + nx + "," + nz + " vault=[" + iv.bottom() + "," + iv.top()
                                    + "] other=[" + niv.bottom() + "," + niv.top() + "] kind=" + niv.kind());
                        }
                    }
                }
            }
        }
        System.out.println("LAVA_CHAMBER_AUDIT cols=" + lavaVaultCols);
    }
}
