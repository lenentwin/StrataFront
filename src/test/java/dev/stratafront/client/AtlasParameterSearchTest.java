package dev.stratafront.client;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class AtlasParameterSearchTest {
    @Test
    void findsParametersByRussianEnglishAndKeyQueries() {
        List<AtlasParameter> ruPlateau = AtlasParameterSearch.search("прибрежное плато");
        assertFalse(ruPlateau.isEmpty());
        assertEquals(AtlasParameter.COASTAL_PLATEAU_MAX, ruPlateau.getFirst());

        List<AtlasParameter> enPlateau = AtlasParameterSearch.search("coastal plateau");
        assertFalse(enPlateau.isEmpty());
        assertEquals(AtlasParameter.COASTAL_PLATEAU_MAX, enPlateau.getFirst());

        List<AtlasParameter> ruVolcano = AtlasParameterSearch.search("вулканов");
        assertTrue(ruVolcano.contains(AtlasParameter.VOLCANO_FREQUENCY));

        List<AtlasParameter> enVolcano = AtlasParameterSearch.search("volcano frequency");
        assertEquals(AtlasParameter.VOLCANO_FREQUENCY, enVolcano.getFirst());

        // Folding ё -> е matches Russian labels cleanly
        List<AtlasParameter> lakes = AtlasParameterSearch.search("радиус озер");
        assertFalse(lakes.isEmpty());
        assertEquals(AtlasParameter.LAKE_RADIUS, lakes.getFirst());

        // Blank query returns empty
        assertTrue(AtlasParameterSearch.search("   ").isEmpty());
        assertTrue(AtlasParameterSearch.search(null).isEmpty());
    }

    @Test
    void everyParameterIsDiscoverableInBothRussianAndEnglish() throws Exception {
        JsonObject en = loadLang("/assets/stratafront_wgo/lang/en_us.json");
        JsonObject ru = loadLang("/assets/stratafront_wgo/lang/ru_ru.json");
        for (AtlasParameter param : AtlasParameter.values()) {
            String key = "stratafront_wgo.editor." + param.key();
            String enName = en.get(key).getAsString();
            String ruName = ru.get(key).getAsString();
            assertTrue(AtlasParameterSearch.search(enName).contains(param),
                "EN label did not match " + param + ": " + enName);
            assertTrue(AtlasParameterSearch.search(ruName).contains(param),
                "RU label did not match " + param + ": " + ruName);
        }
    }

    @Test
    void layoutFitsWithoutOverlapAt854x480And1920x1080() {
        // Test both raw and GUI-scaled viewports corresponding to 854x480 (scale 1, 2) and 1920x1080 (scale 2, 3, 4)
        int[][] viewports = {
            {427, 240},   // 854x480 @ GUI scale 2
            {854, 480},   // 854x480 @ GUI scale 1
            {480, 270},   // 1920x1080 @ GUI scale 4
            {640, 360},   // 1920x1080 @ GUI scale 3
            {960, 540},   // 1920x1080 @ GUI scale 2
            {1920, 1080}  // 1920x1080 @ GUI scale 1
        };
        for (int[] vp : viewports) {
            for (boolean biome : new boolean[]{false, true}) {
                for (boolean searching : new boolean[]{false, true}) {
                    var l = AtlasParameterSearch.computeLayout(vp[0], vp[1], biome, searching);
                    assertTrue(l.mapWidth() >= 70, "mapWidth too small for " + vp[0] + "x" + vp[1]);
                    assertTrue(l.mapHeight() >= 55, "mapHeight too small for " + vp[0] + "x" + vp[1]);
                    assertTrue(l.fit() >= 1, "fit must be >= 1 for " + vp[0] + "x" + vp[1]);
                    assertTrue(l.searchY() + l.searchHeight() < l.fieldsStartY(),
                        "Search box overlaps fields at " + vp[0] + "x" + vp[1]);
                    int fieldsEnd = l.fieldsStartY() + l.fit() * l.rowHeight();
                    assertTrue(fieldsEnd <= l.pagerY(),
                        "Fields end " + fieldsEnd + " overlaps pager " + l.pagerY() + " at " + vp[0] + "x" + vp[1]);
                    assertTrue(l.pagerY() + 20 < l.footerY(),
                        "Pager overlaps footer at " + vp[0] + "x" + vp[1]);
                    for (AtlasParameter p : AtlasParameter.values()) {
                        int page = AtlasParameterSearch.pageOf(p, l.fit());
                        int totalPages = (p.tab().parameters().size() + l.fit() - 1) / l.fit();
                        assertTrue(page >= 0 && page < totalPages, "Invalid page " + page + " for " + p);
                    }
                    // Verify A01 layer bar and 4-button map footer never overlap or overflow mapWidth
                    var layerBar = AtlasParameterSearch.computeLayerBar(
                        AtlasParameterSearch.MARGIN, l.mapWidth(), AtlasRaster.Layer.values().length);
                    assertFalse(layerBar.slots().isEmpty());
                    int prevRight = AtlasParameterSearch.MARGIN - 1;
                    for (var slot : layerBar.slots()) {
                        assertTrue(slot.width() >= 20, "Layer slot too narrow at " + vp[0] + "x" + vp[1]);
                        assertTrue(slot.x() > prevRight, "Layer slot overlap at " + vp[0] + "x" + vp[1]);
                        prevRight = slot.x() + slot.width();
                    }
                    assertTrue(prevRight <= AtlasParameterSearch.MARGIN + l.mapWidth(),
                        "Layer bar overflow at " + vp[0] + "x" + vp[1]);

                    var footer = AtlasParameterSearch.computeMapFooter(AtlasParameterSearch.MARGIN, l.mapWidth());
                    var fSlots = List.of(footer.center(), footer.measure(), footer.copy(), footer.compare(), footer.cancel());
                    int fPrev = AtlasParameterSearch.MARGIN - 1;
                    for (var slot : fSlots) {
                        assertTrue(slot.width() >= 36, "Footer slot too narrow at " + vp[0] + "x" + vp[1] + ": " + slot.width());
                        assertTrue(slot.x() > fPrev, "Footer slot overlap at " + vp[0] + "x" + vp[1]);
                        fPrev = slot.x() + slot.width();
                    }
                    assertTrue(fPrev <= AtlasParameterSearch.MARGIN + l.mapWidth(),
                        "Footer overflow at " + vp[0] + "x" + vp[1]);
                    assertEquals(l.mapWidth() < 280, footer.compact(),
                        "Footer compact mode mismatch at " + vp[0] + "x" + vp[1]);
                }
            }
        }
    }

    private static JsonObject loadLang(String resource) throws Exception {
        try (var stream = AtlasParameterSearchTest.class.getResourceAsStream(resource)) {
            assertNotNull(stream);
            return JsonParser.parseReader(new InputStreamReader(stream, StandardCharsets.UTF_8)).getAsJsonObject();
        }
    }
}
