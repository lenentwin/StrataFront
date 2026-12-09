package dev.stratafront.terrain;

import com.google.gson.JsonElement;
import com.mojang.serialization.JsonOps;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class TerrainSettingsTest {
    @Test
    void codecRoundTripPreservesCavesAndWaterfalls() {
        CaveSettings caves = CaveSettings.DEFAULTS;
        caves = CaveSettings.CaveControl.ROOF_COVER.write(caves, 24);
        caves = CaveSettings.CaveControl.WATER_BUFFER.write(caves, 12);
        caves = CaveSettings.CaveControl.MEGACAVERN_HEIGHT.write(caves, 96);
        caves = CaveSettings.CaveControl.MEGACAVERN_PILLAR_CHANCE.write(caves, 0.55);
        caves = CaveSettings.CaveControl.ENTRANCE_MEGA_DIAMETER.write(caves, 72);

        WaterfallSettings falls = WaterfallSettings.Control.POOL_RADIUS.write(WaterfallSettings.DEFAULTS, 28.5);
        falls = WaterfallSettings.Control.PRESSURE.write(falls, 2.25);

        TerrainSettings original = TerrainSettings.defaults()
            .withCaves(caves)
            .withWaterfalls(falls);

        JsonElement encoded = TerrainSettings.CODEC.encodeStart(JsonOps.INSTANCE, original)
            .getOrThrow(IllegalStateException::new);
        TerrainSettings decoded = TerrainSettings.CODEC.parse(JsonOps.INSTANCE, encoded)
            .getOrThrow(IllegalStateException::new);

        assertEquals(original.caves(), decoded.caves());
        assertEquals(original.waterfalls(), decoded.waterfalls());
        assertEquals(28.5, decoded.waterfallSettings().poolRadius(), 1e-9);
        assertEquals(2.25, decoded.waterfallSettings().pressure(), 1e-9);
    }

    @Test
    void legacyWaterfallOptionsStaySyncedWhenExplicitWaterfallsPresent() {
        TerrainSettings settings = TerrainSettings.defaults()
            .withWaterfalls(WaterfallSettings.DEFAULTS)
            .withOption(WorldOption.FALL_CHANCE, 0.42)
            .withOption(WorldOption.FALL_MIN_DROP, 14)
            .withOption(WorldOption.FALL_MAX_DROP, 120)
            .withOption(WorldOption.FALL_POOL_DEPTH, 4)
            .withOption(WorldOption.FALL_SLOT_WIDTH, 18);

        WaterfallSettings resolved = settings.waterfallSettings();
        assertEquals(0.42, resolved.chance(), 1e-9);
        assertEquals(14, resolved.minimumDrop(), 1e-9);
        assertEquals(120, resolved.maximumDrop(), 1e-9);
        assertEquals(4, resolved.poolDepth(), 1e-9);
        assertEquals(18, resolved.width(), 1e-9);
    }

    @Test
    void caveControlRejectsOutOfRangeAndNonIntegerValues() {
        assertTrue(CaveSettings.CaveControl.ROOF_COVER.accepts(16));
        assertFalse(CaveSettings.CaveControl.ROOF_COVER.accepts(16.5));
        assertFalse(CaveSettings.CaveControl.ROOF_COVER.accepts(4));
        assertFalse(CaveSettings.CaveControl.ROOF_COVER.accepts(100));

        assertTrue(CaveSettings.CaveControl.MEGACAVERN_PILLAR_CHANCE.accepts(0.5));
        assertFalse(CaveSettings.CaveControl.MEGACAVERN_PILLAR_CHANCE.accepts(1.5));
        assertFalse(CaveSettings.CaveControl.MEGACAVERN_PILLAR_CHANCE.accepts(Double.NaN));
    }
}
