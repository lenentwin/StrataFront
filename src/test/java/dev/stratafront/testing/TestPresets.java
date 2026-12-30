package dev.stratafront.testing;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import dev.stratafront.terrain.TerrainSettings;
import dev.stratafront.terrain.WorldOption;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

/**
 * Shared immutable preset loaders for JUnit suites (audit finding B-H6).
 *
 * <p>Tests tied to fixed RC1 world coordinates (A04..A10, R2, R5, etc.) must use
 * {@link #legacyRc1Profile0Settings()} or {@link #legacyRc1Settings()} so evolving the live
 * packaged {@code overworld.json} preset across algorithm versions never silently breaks
 * coordinate-anchored regression checks.</p>
 */
public final class TestPresets {
    /**
     * Exact v2 RC1 {@code overworld.json} settings block (snapshot from commit {@code a767d0e},
     * prior to v3 hydrology/mountain overhaul and v4 updates).
     */
    private static final String LEGACY_RC1_V2_JSON = """
        {
          "algorithm_version": 2,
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
            "dry_streams_enabled": 1,
            "water_wind_traces": 1,
            "island_profile": 5,
            "regional_identity": 1,
            "regional_biomes": 1,
            "river_rework": 1,
            "ocean_rework": 1
          }
        }
        """;

    private static volatile TerrainSettings cachedOverworld;
    private static volatile TerrainSettings cachedRc1;
    private static volatile TerrainSettings cachedRc1Profile0;

    private TestPresets() {
    }

    /** Loads the live packaged {@code overworld.json} world preset settings. */
    public static TerrainSettings packagedOverworld() {
        TerrainSettings s = cachedOverworld;
        if (s != null) {
            return s;
        }
        try (var stream = TestPresets.class.getResourceAsStream(
                "/data/stratafront_wgo/worldgen/world_preset/overworld.json")) {
            if (stream == null) {
                throw new IllegalStateException("Packaged overworld.json preset resource missing");
            }
            JsonObject preset = JsonParser.parseReader(new InputStreamReader(stream, StandardCharsets.UTF_8))
                .getAsJsonObject();
            JsonObject raw = preset.getAsJsonObject("dimensions")
                .getAsJsonObject("minecraft:overworld")
                .getAsJsonObject("generator")
                .getAsJsonObject("biome_source")
                .getAsJsonObject("settings");
            s = TerrainSettings.CODEC.parse(JsonOps.INSTANCE, raw).getOrThrow();
            cachedOverworld = s;
            return s;
        } catch (IOException e) {
            throw new IllegalStateException("Failed to read packaged overworld.json", e);
        }
    }

    /** Returns the immutable v2 RC1 overworld preset ({@code island_profile = 5}, {@code strata_thickness = 38}). */
    public static TerrainSettings legacyRc1Settings() {
        TerrainSettings s = cachedRc1;
        if (s != null) {
            return s;
        }
        s = TerrainSettings.CODEC.parse(JsonOps.INSTANCE, JsonParser.parseString(LEGACY_RC1_V2_JSON)).getOrThrow();
        cachedRc1 = s;
        return s;
    }

    /** Returns the immutable v2 RC1 preset pinned to {@code island_profile = 0} for legacy RC1 anchor coordinates. */
    public static TerrainSettings legacyRc1Profile0Settings() {
        TerrainSettings s = cachedRc1Profile0;
        if (s != null) {
            return s;
        }
        s = legacyRc1Settings().withOption(WorldOption.ISLAND_PROFILE, 0);
        cachedRc1Profile0 = s;
        return s;
    }
}
