package dev.stratafront.terrain;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.JsonOps;
import dev.stratafront.world.StrataBiomeSource;
import java.io.InputStreamReader;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Optional;
import net.minecraft.SharedConstants;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderGetter;
import net.minecraft.core.HolderSet;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.Bootstrap;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.biome.Biome;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class AlgorithmVersionContractTest {

    /**
     * Exact v1.0.0-pre.5 {@code overworld.json} settings block pinned to {@code algorithm_version = 1}
     * so v1 regression fingerprints stay stable even as {@code overworld.json} advances to v2+.
     */
    private static final String PRE5_OVERWORLD_V1_JSON = """
        {
          "algorithm_version": 1,
          "mountains": 1.44,
          "landscape": {
            "relief": 1.22,
            "ridge_length": 7400.0,
            "peak_sharpness": 2.45
          },
          "natural": {
            "foothills": 1.3,
            "slope_complexity": 1.15
          },
          "caves": {
            "roof_cover": 12,
            "water_buffer": 6,
            "entrances": {
              "mega_chance": 0.07
            }
          },
          "world_options": {
            "vertical_scale": 1.12,
            "ridge_count_max": 4,
            "massif_variation": 1.25,
            "cliff_frequency": 0.62,
            "cliff_height": 118,
            "gorge_depth": 105,
            "gorge_width": 1.15,
            "spur_strength": 1.25,
            "snow_line_y": 620,
            "biome_peak_threshold": 590,
            "karst_entrance_chance": 0.16,
            "mountain_cave_max_y": 1640,
            "mountain_cave_portal_scale": 1.0,
            "glacial_cave_portal_scale": 1.0,
            "orographic_moisture": 0.75,
            "vertical_biomes": 1,
            "fjord_frequency": 0.65,
            "scenic_detail": 1,
            "alpine_shallows": 1,
            "edge_crowns": 1,
            "waterfall_strata": 1,
            "tree_silhouettes": 1,
            "woodland_mix": 1,
            "woodland_biomes": 1,
            "natural_meadows": 1,
            "dry_hollows": 1,
            "jungle_soil": 1,
            "jungle_ferns": 1,
            "local_boulders": 1,
            "springs_enabled": 1,
            "gullies_enabled": 1,
            "dry_streams_enabled": 1
          }
        }
        """;

    private static TerrainSettings pre5V1Settings() {
        return TerrainSettings.CODEC
            .parse(JsonOps.INSTANCE, JsonParser.parseString(PRE5_OVERWORLD_V1_JSON))
            .getOrThrow();
    }

    private static String sha256Grid(long seed, TerrainSettings settings) throws Exception {
        TerrainEngine engine = new TerrainEngine(seed, settings);
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        ByteBuffer buf = ByteBuffer.allocate(64);
        for (int gx = -32; gx < 32; gx++) {
            for (int gz = -32; gz < 32; gz++) {
                TerrainEngine.Column col = engine.sample(gx * 16, gz * 16);
                buf.clear();
                buf.putInt(col.height());
                buf.putInt(col.waterLevel());
                buf.putInt(col.biome().ordinal());
                buf.putInt(col.river() ? 1 : 0);
                buf.putInt(col.seaWater() ? 1 : 0);
                buf.putDouble(col.temperature());
                buf.putDouble(col.humidity());
                buf.putDouble(col.slope());
                md.update(buf.array(), 0, buf.position());
            }
        }
        return HexFormat.of().formatHex(md.digest());
    }

    @Test
    void v1MatchesExactPre5Sha256BaselineAcrossAllFourSeeds() throws Exception {
        TerrainSettings v1 = pre5V1Settings();
        assertEquals(TerrainSettings.V1_ALGORITHM_VERSION, v1.algorithmVersion());
        assertFalse(v1.isLegacyAlgorithmVersion());
        assertFalse(v1.isV2OrLater());
        assertFalse(v1.isFutureAlgorithmVersion());
        assertFalse(v1.waterWindTracesEnabled());

        assertEquals("b7f63251978b24676ca22ce90c0f089264b0122d06205e3c9c30b1cfcf4c828e", sha256Grid(42L, v1));
        assertEquals("78c3864b96bdce783188716dcd296b1ba16ce488c37358c17249fcae165a2d66", sha256Grid(20261215L, v1));
        assertEquals("7750c4f673945599dca405cada0e2ea9b4a75e33c1077a0ea464cfba8e0d179c", sha256Grid(-7282931717569368816L, v1));
        assertEquals("2f6d647b0d909c4467a28307ebb6fa566608a56e53913b4d9c63cbc3aaded314", sha256Grid(0L, v1));
    }

    @Test
    void legacyV0IsBitIdenticalToV1Compatibility() throws Exception {
        TerrainSettings v1 = pre5V1Settings();
        TerrainSettings v0 = v1.withAlgorithmVersion(TerrainSettings.LEGACY_ALGORITHM_VERSION);
        assertTrue(v0.isLegacyAlgorithmVersion());
        assertFalse(v0.isV2OrLater());
        assertFalse(v0.isFutureAlgorithmVersion());

        assertEquals(sha256Grid(42L, v1), sha256Grid(42L, v0));
        assertEquals(sha256Grid(0L, v1), sha256Grid(0L, v0));
    }

    @Test
    void codecAcceptsV0V1V2AndRejectsNegativeAndFutureVersions() throws Exception {
        assertEquals(0, TerrainSettings.LEGACY_ALGORITHM_VERSION);
        assertEquals(1, TerrainSettings.V1_ALGORITHM_VERSION);
        assertEquals(2, TerrainSettings.V2_ALGORITHM_VERSION);
        assertEquals(3, TerrainSettings.V3_ALGORITHM_VERSION);
        assertEquals(4, TerrainSettings.V4_ALGORITHM_VERSION);
        assertEquals(TerrainSettings.V4_ALGORITHM_VERSION, TerrainSettings.CURRENT_ALGORITHM_VERSION);

        // Omitted version -> v0 legacy
        TerrainSettings omitted = TerrainSettings.CODEC.parse(JsonOps.INSTANCE, new JsonObject()).getOrThrow();
        assertEquals(TerrainSettings.LEGACY_ALGORITHM_VERSION, omitted.algorithmVersion());
        assertTrue(omitted.isLegacyAlgorithmVersion());
        assertFalse(omitted.isV2OrLater());
        assertFalse(omitted.isV3OrLater());
        assertFalse(omitted.isV4OrLater());

        // Valid versions 0, 1, 2, 3, 4 round-trip cleanly
        for (int ver : new int[]{0, 1, 2, 3, 4}) {
            JsonObject obj = new JsonObject();
            obj.addProperty("algorithm_version", ver);
            TerrainSettings parsed = TerrainSettings.CODEC.parse(JsonOps.INSTANCE, obj).getOrThrow();
            assertEquals(ver, parsed.algorithmVersion());
            assertEquals(ver >= 2, parsed.isV2OrLater());
            assertEquals(ver >= 3, parsed.isV3OrLater());
            assertEquals(ver >= 4, parsed.isV4OrLater());
            assertFalse(parsed.isFutureAlgorithmVersion());

            JsonElement encoded = TerrainSettings.CODEC.encodeStart(JsonOps.INSTANCE, parsed).getOrThrow();
            assertEquals(parsed, TerrainSettings.CODEC.parse(JsonOps.INSTANCE, encoded).getOrThrow());
        }

        // Negative version rejected
        JsonObject neg = new JsonObject();
        neg.addProperty("algorithm_version", -1);
        DataResult<TerrainSettings> negResult = TerrainSettings.CODEC.parse(JsonOps.INSTANCE, neg);
        assertTrue(negResult.error().isPresent(), "Negative algorithm_version must be rejected by CODEC");

        // Future versions (3 and 999) rejected with an upgrade message
        for (int futureVer : new int[]{TerrainSettings.CURRENT_ALGORITHM_VERSION + 1, 999}) {
            JsonObject future = new JsonObject();
            future.addProperty("algorithm_version", futureVer);
            DataResult<TerrainSettings> futureResult = TerrainSettings.CODEC.parse(JsonOps.INSTANCE, future);
            assertTrue(futureResult.error().isPresent(),
                "Future algorithm_version " + futureVer + " must be rejected by CODEC");
            String msg = futureResult.error().orElseThrow().message();
            assertTrue(msg.contains(Integer.toString(futureVer)), "Error message must include version: " + msg);
            assertTrue(msg.toLowerCase(java.util.Locale.ROOT).contains("upgrade"),
                "Error message must advise upgrading StrataFront: " + msg);
        }

        // Compact constructor still allows non-negative in-memory versions (for FieldAtlas/source guards)
        TerrainSettings futureInMemory = TerrainSettings.defaults().withAlgorithmVersion(999);
        assertEquals(999, futureInMemory.algorithmVersion());
        assertTrue(futureInMemory.isFutureAlgorithmVersion());
        assertTrue(futureInMemory.isV2OrLater());

        // Packaged overworld.json stamps algorithm_version = 3
        try (var stream = getClass().getResourceAsStream("/data/stratafront_wgo/worldgen/world_preset/overworld.json")) {
            assertNotNull(stream);
            JsonObject preset = JsonParser.parseReader(new InputStreamReader(stream, StandardCharsets.UTF_8)).getAsJsonObject();
            JsonObject raw = preset.getAsJsonObject("dimensions")
                .getAsJsonObject("minecraft:overworld")
                .getAsJsonObject("generator")
                .getAsJsonObject("biome_source")
                .getAsJsonObject("settings");
            TerrainSettings packaged = TerrainSettings.CODEC.parse(JsonOps.INSTANCE, raw).getOrThrow();
            assertEquals(TerrainSettings.V4_ALGORITHM_VERSION, packaged.algorithmVersion());
            assertTrue(packaged.isV2OrLater());
            assertTrue(packaged.isV3OrLater());
            assertTrue(packaged.isV4OrLater());
        }
    }

    @Test
    void waterWindTracesToggleIsSparseBinaryAndOffByDefault() {
        assertTrue(WorldOption.WATER_WIND_TRACES.isToggle());
        assertEquals(0.0, WorldOption.WATER_WIND_TRACES.defaultValue());
        TerrainSettings base = TerrainSettings.defaults();
        assertFalse(base.waterWindTracesEnabled());
        assertFalse(base.options().containsKey("water_wind_traces"));

        TerrainSettings enabled = base.withOption(WorldOption.WATER_WIND_TRACES, 1);
        assertTrue(enabled.waterWindTracesEnabled());
        JsonElement encoded = TerrainSettings.CODEC.encodeStart(JsonOps.INSTANCE, enabled).getOrThrow();
        assertEquals(enabled, TerrainSettings.CODEC.parse(JsonOps.INSTANCE, encoded).getOrThrow());
        assertEquals(base, enabled.withOption(WorldOption.WATER_WIND_TRACES, 0));

        for (double bad : new double[]{-1, 0.5, 2}) {
            assertThrows(IllegalArgumentException.class, () -> base.withOption(WorldOption.WATER_WIND_TRACES, bad));
            JsonObject badJson = JsonParser.parseString(
                "{\"world_options\":{\"water_wind_traces\":" + bad + "}}").getAsJsonObject();
            assertTrue(TerrainSettings.CODEC.parse(JsonOps.INSTANCE, badJson).error().isPresent());
        }
    }

    @Test
    void strataBiomeSourceRejectsFutureAlgorithmVersionBeforeConstructingEngine() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();

        HolderGetter<Biome> stubBiomes = new HolderGetter<>() {
            @Override
            public Optional<Holder.Reference<Biome>> get(ResourceKey<Biome> key) {
                return Optional.of(Holder.Reference.createStandAlone(this, key));
            }

            @Override
            public Optional<HolderSet.Named<Biome>> get(TagKey<Biome> tag) {
                return Optional.empty();
            }
        };

        TerrainSettings future = TerrainSettings.defaults().withAlgorithmVersion(999);
        StrataBiomeSource source = new StrataBiomeSource(stubBiomes, future);
        IllegalStateException ex = assertThrows(IllegalStateException.class, () -> source.terrain(42L));
        assertTrue(ex.getMessage().contains("999"), "Exception message must mention version 999: " + ex.getMessage());
        assertTrue(ex.getMessage().contains("v" + TerrainSettings.CURRENT_ALGORITHM_VERSION),
            "Exception message must mention max supported version: " + ex.getMessage());
    }
}
