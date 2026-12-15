package dev.stratafront.client;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import dev.stratafront.terrain.TerrainSettings;
import dev.stratafront.terrain.WorldOption;
import java.io.IOException;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static dev.stratafront.terrain.WorldOption.LOCAL_BOULDERS;
import static org.junit.jupiter.api.Assertions.*;

final class AtlasBoulderInheritanceTest {
    @TempDir Path temp;

    private static void check(AtlasLivingEffects state, boolean auto, boolean on) {
        assertEquals(auto, state.automaticBoulders());
        assertEquals(on ? 1 : 0, state.effective().option(LOCAL_BOULDERS));
        assertFalse(state.locks(AtlasParameter.LOCAL_BOULDERS));
    }

    private static TerrainSettings worldRestart(TerrainSettings raw) {
        var encoded = TerrainSettings.CODEC.encodeStart(JsonOps.INSTANCE, raw).getOrThrow();
        return TerrainSettings.CODEC.parse(JsonOps.INSTANCE, encoded).getOrThrow();
    }

    @Test void cyclingEveryPresetIncludesBothPinnedValuesAndAlwaysReturnsToAuto() {
        for (var preset : AtlasPreset.values()) {
            var autoBase = preset.settings().withOption(LOCAL_BOULDERS, 0);
            for (boolean living : new boolean[]{true, false}) {
                var state = new AtlasLivingEffects(autoBase, living);
                var first = state.cycleBoulders();
                var second = first.cycleBoulders();
                check(state, true, living);
                check(first, false, !living);
                check(second, false, living);
                assertEquals(state, second.cycleBoulders());
                for (var mode : new AtlasLivingEffects[]{state, first, second}) {
                    boolean auto = mode.automaticBoulders();
                    boolean on = mode.effective().option(LOCAL_BOULDERS) == 1;
                    check(mode.toggle(), auto, auto ? !living : on);
                    assertEquals(mode, mode.toggle().toggle());
                    assertEquals(mode.effective(), worldRestart(mode.effective()));
                    if (!auto) assertEquals(on ? 1d : 0d,
                        worldRestart(mode.effective()).options().get(LOCAL_BOULDERS.key()).doubleValue());
                    for (var other : AtlasPreset.values()) {
                        var otherAuto = other.settings().withOption(LOCAL_BOULDERS, 0);
                        var picked = mode.pickBase(otherAuto);
                        check(picked, auto, on);
                        assertEquals(otherAuto, picked.inheritBoulders().base());
                    }
                }
            }
        }
        assertThrows(IllegalArgumentException.class,
            () -> TerrainSettings.defaults().withExplicitToggle(WorldOption.SPAWN_X, true));
    }

    @Test void customCatalogShareCodeDiskAndUndoRetainIntentEvenForIdenticalEffectiveSettings() throws IOException {
        var file = temp.resolve("custom.json");
        var custom = TerrainSettings.defaults().withOption(WorldOption.NATURAL_MEADOWS, 1)
            .withOption(WorldOption.SPAWN_X, -603);
        int n = 0;
        for (boolean living : new boolean[]{true, false}) {
            var auto = new AtlasLivingEffects(custom, living);
            var first = auto.cycleBoulders();
            var second = first.cycleBoulders();
            assertTrue(AtlasCompare.diff(auto.effective(), second.effective()).isEmpty());
            for (var mode : new AtlasLivingEffects[]{auto, first, second}) {
                new AtlasPresetLibrary(file).saveNew("sample" + n++, mode, AtlasHeightTier.COMPACT).orElseThrow();
                var disk = new AtlasPresetLibrary(file).read().getLast().preset();
                var imported = AtlasPresetLibrary.decodeShareCode(
                    AtlasPresetLibrary.encodeShareCode(mode, AtlasHeightTier.COMPACT));
                assertEquals(mode, disk.effects());
                assertEquals(imported, disk);
                for (boolean live : new boolean[]{true, false}) {
                    var current = new AtlasLivingEffects(AtlasPreset.EXTENDED.settings().withOption(LOCAL_BOULDERS, 0), live);
                    var next = current.pickBase(disk.effects().base());
                    check(next, mode.automaticBoulders(),
                        mode.automaticBoulders() ? live : mode.effective().option(LOCAL_BOULDERS) == 1);
                    for (var manual : new AtlasLivingEffects[]{first, second}) {
                        var kept = manual.pickBase(disk.effects().base());
                        assertEquals(manual, kept);
                        assertEquals(custom, kept.inheritBoulders().base());
                    }
                }
            }
            var h = new AtlasPresetHistory();
            var a = new AtlasPresetHistory.State(auto, AtlasHeightTier.COMPACT, Map.of());
            var b = new AtlasPresetHistory.State(second, AtlasHeightTier.COMPACT, Map.of());
            assertTrue(h.select(a, b, true));
            assertEquals(a, h.reverse(b, true));
            assertEquals(b, h.reverse(a, true));
            assertEquals(second, b.effects());
        }
    }

    @Test void noInferenceFromSevenHistoricalFlagsWorldOrRawImport() throws IOException {
        for (int version : new int[]{0, 1}) {
            var old = TerrainSettings.defaults().withAlgorithmVersion(version);
            for (var flag : AtlasLivingEffects.FLAGS) old = old.withOption(flag, 1);
            for (int raw : new int[]{-1, 0, 1}) {
                var world = raw < 0 ? old : old.withExplicitToggle(LOCAL_BOULDERS, raw == 1);
                var decoded = worldRestart(world);
                assertEquals(world, decoded);
                assertEquals(raw == 1 ? 1 : 0, decoded.option(LOCAL_BOULDERS));
                assertEquals(raw >= 0, decoded.options().containsKey(LOCAL_BOULDERS.key()));
                var reopened = AtlasLivingEffects.initial(decoded, false);
                assertFalse(reopened.enabled());
                assertEquals(world, reopened.effective());
                var json = TerrainSettings.CODEC.encodeStart(JsonOps.INSTANCE, world).getOrThrow();
                var sf1 = AtlasPresetLibrary.decodeShareCode("SF1:" + AtlasPresetLibraryTest.compressed(json.toString()));
                assertEquals(reopened, sf1.effects());
                var sf2 = JsonParser.parseString("""
                    {"height_tier":"overworld","living_effects":{"enabled":true,"base":{}}}
                    """).getAsJsonObject();
                sf2.add("settings", json);
                var effect = decode(sf2);
                check(effect, false, raw == 1);
                assertEquals(world, effect.effective());
                assertEquals(effect, AtlasPresetLibrary.decodeShareCode(
                    AtlasPresetLibrary.encodeShareCode(effect, AtlasHeightTier.STANDARD)).effects());
                // Catalog replaces only the base: an absent historical value was never a pin.
                var picked = new AtlasLivingEffects(TerrainSettings.defaults(), true).pickBase(effect.base());
                check(picked, raw < 0, raw != 0);
                assertEquals(world, effect.withBase(effect.base()).effective());
            }
        }
    }

    private static AtlasLivingEffects decode(JsonObject item) throws IOException {
        return AtlasPresetLibrary.decodeShareCode("SF2:" + AtlasPresetLibraryTest.compressed(item.toString())).effects();
    }

    @Test void automaticMarkerCannotTurnOnAFlagThatWasSerializedOff() {
        var item = JsonParser.parseString("""
            {"height_tier":"overworld","living_effects":{"enabled":true,"base":{},"auto_local_boulders":true}}
            """).getAsJsonObject();
        var living = new AtlasLivingEffects(TerrainSettings.defaults(), true);
        for (var state : new AtlasLivingEffects[]{living.cycleBoulders(), living}) {
            item.add("settings", TerrainSettings.CODEC.encodeStart(JsonOps.INSTANCE, state.effective()).getOrThrow());
            if (state == living) item.getAsJsonObject("living_effects").addProperty("auto_local_boulders", "true");
            assertThrows(IOException.class, () -> decode(item));
        }
    }
}
