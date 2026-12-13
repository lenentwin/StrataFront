package dev.stratafront.terrain;

import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import java.util.EnumMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

import static dev.stratafront.terrain.DryHollows.Mark.*;
import static dev.stratafront.terrain.WorldOption.*;
import static org.junit.jupiter.api.Assertions.*;

final class DryHollowsTest {
    private static final long SEED = -7282931717569368816L;

    private static TerrainSettings living() {
        var s = TerrainSettings.defaults().withAlgorithmVersion(1);
        for (var option : new WorldOption[]{SCENIC_DETAIL, ALPINE_SHALLOWS, EDGE_CROWNS, WATERFALL_STRATA,
                TREE_SILHOUETTES, WOODLAND_MIX, WOODLAND_BIOMES}) s = s.withOption(option, 1);
        return s;
    }

    @Test
    void oldWorldsHaveNoImplicitFlagAndOnlyZeroAndOneRoundTrip() {
        var legacy = TerrainSettings.CODEC.parse(JsonOps.INSTANCE, JsonParser.parseString("{}")).getOrThrow();
        for (var initial : new TerrainSettings[]{legacy, living()}) {
            assertEquals(0, initial.option(DRY_HOLLOWS));
            var on = initial.withOption(DRY_HOLLOWS, 1);
            var json = TerrainSettings.CODEC.encodeStart(JsonOps.INSTANCE, on).getOrThrow();
            assertEquals(on, TerrainSettings.CODEC.parse(JsonOps.INSTANCE, json).getOrThrow());
            assertEquals(initial, on.withOption(DRY_HOLLOWS, 0));
            for (double bad : new double[]{-1, 0.5, 2}) {
                assertThrows(IllegalArgumentException.class, () -> initial.withOption(DRY_HOLLOWS, bad));
                json.getAsJsonObject().getAsJsonObject("world_options").addProperty("dry_hollows", bad);
                assertTrue(TerrainSettings.CODEC.parse(JsonOps.INSTANCE, json).error().isPresent());
            }
        }
    }

    @Test
    void candidateDistributionMatchesPreflightWithoutAlteringAnyColumnField() {
        var before = new TerrainEngine(SEED, living());
        var after = new TerrainEngine(SEED, living().withOption(DRY_HOLLOWS, 1));
        var disabled = new DryHollows(SEED, before.settings(), before.bounds().seaLevel());
        var mask = new DryHollows(SEED, after.settings(), after.bounds().seaLevel());
        var counts = new EnumMap<DryHollows.Mark, Integer>(DryHollows.Mark.class);
        var weathered = new EnumMap<DryHollows.Mark, Integer>(DryHollows.Mark.class);
        for (int z = 55488; z < 55600; z++) {
            for (int x = -48448; x < -48320; x++) {
                var cell = after.sample(x, z);
                assertEquals(before.sample(x, z), cell);
                assertEquals(KEEP, disabled.sample(x, z, cell));
                var raw = mask.sample(x, z, cell);
                var finish = mask.weathered(x, z, raw);
                if (raw == KEEP || raw == SHELTER) assertEquals(KEEP, finish);
                if (finish == CLAY_CORE) assertEquals(CLAY_CORE, raw);
                counts.merge(raw, 1, Integer::sum);
                weathered.merge(finish, 1, Integer::sum);
            }
        }
        assertEquals(Map.of(KEEP, 13055, OUTCROP, 889, PALE_MARGIN, 215, CLAY_CORE, 152, SHELTER, 25), counts);
        assertEquals(Map.of(KEEP, 13380, OUTCROP, 684, PALE_MARGIN, 250, CLAY_CORE, 22), weathered);
    }

    @Test
    void savannaContactAndRiverAreNotDryPockets() {
        var settings = living().withOption(DRY_HOLLOWS, 1);
        var terrain = new TerrainEngine(SEED, settings);
        var mask = new DryHollows(SEED, settings, terrain.bounds().seaLevel());
        assertEquals(BiomeKind.DESERT, terrain.sample(-48090, 54400).biome());
        assertEquals(BiomeKind.SAVANNA, terrain.sample(-48089, 54400).biome());
        for (int x = -48144; x < -48048; x++) {
            assertEquals(KEEP, mask.sample(x, 54400, terrain.sample(x, 54400)));
        }
        for (int x = -49552; x < -49504; x++) {
            assertEquals(KEEP, mask.sample(x, 55980, terrain.sample(x, 55980)));
        }
    }
}
