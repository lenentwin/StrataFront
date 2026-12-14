package dev.stratafront.client;

import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Set;
import org.junit.jupiter.api.Test;

import static dev.stratafront.client.TuffOreStyle.Neighbor.*;
import static org.junit.jupiter.api.Assertions.*;

class TuffOreStyleTest {
    @Test void exhaustiveNeighborhoodIncludingAmbiguousAndSameIdFaces() {
        var kinds = TuffOreStyle.Neighbor.values();
        var sides = new TuffOreStyle.Neighbor[6];
        int accepted = 0;
        for (int pattern = 0; pattern < 4096; pattern++) {
            for (int i = 0; i < 6; i++) sides[i] = kinds[(pattern >>> (2 * i)) & 3];
            boolean expected = Arrays.stream(sides).filter(s -> s == TUFF).count() >= 4
                    && !Arrays.asList(sides).contains(OTHER);
            boolean actual = TuffOreStyle.applies(104, 6, 67, side -> sides[side]);
            assertEquals(expected, actual, "pattern " + pattern);
            if (actual) accepted++;
        }
        assertEquals(73, accepted); // 1 + 6*2 + 15*4
        assertFalse(TuffOreStyle.applies(99, 2, 249, i -> i == 0 ? null : TUFF));
    }

    @Test void sectionBoundaryNeverEvenReadsASide() {
        for (int edge : new int[]{-80, -65, -16, -1, 0, 15, 16, 31}) {
            assertFalse(TuffOreStyle.applies(edge, 5, 6, i -> fail("X")));
            assertFalse(TuffOreStyle.applies(5, edge, 6, i -> fail("Y")));
            assertFalse(TuffOreStyle.applies(5, 6, edge, i -> fail("Z")));
        }
        assertTrue(TuffOreStyle.applies(-15, -2, -31, i -> TUFF));
    }

    @Test void observedSitesAndTheirNaturalUpdateThresholds() {
        var iron = new TuffOreStyle.Neighbor[]{AIR, TUFF, TUFF, TUFF, SAME_BLOCK, TUFF};
        var lapis = new TuffOreStyle.Neighbor[]{AIR, TUFF, TUFF, TUFF, TUFF, TUFF};
        for (var face : new TuffOreStyle.Neighbor[]{TUFF, AIR, TUFF}) {
            iron[2] = lapis[2] = face;
            assertEquals(face == TUFF, TuffOreStyle.applies(104, 6, 67, i -> iron[i]));
            assertTrue(TuffOreStyle.applies(99, 2, 249, i -> lapis[i]));
        }
    }

    @Test void maskPreservesMineralAndOnlyBevelsAdjacentHostPixels() {
        int[] source = new int[25], host = new int[25];
        Arrays.fill(source, 0xff777777);
        Arrays.fill(host, 0xff778181);
        source[12] = 0xff875124;
        source[11] = 0xff656565;
        source[13] = 0xffaaaaaa;
        int[] image = TuffOreStyle.composite(source, host, 5, false);
        assertEquals(source[12], image[12]);
        assertTrue(image[11] < host[11]);
        assertTrue(image[13] > host[13]);
        assertEquals(host[0], image[0]);
        assertEquals(0xff778181, host[11]);
        source[12] = 0xff303030;
        assertNull(TuffOreStyle.composite(source, host, 5, false));
        assertEquals(source[12], TuffOreStyle.composite(source, host, 5, true)[12]);
        source[0] = 0;
        assertNull(TuffOreStyle.composite(source, host, 5, true));
        assertNull(TuffOreStyle.composite(source, host, 4, true));
    }

    @Test void oneClientAtlasSourceForAllEightPairs() throws IOException {
        var json = JsonParser.parseString(Files.readString(
                Path.of("src/main/resources/assets/minecraft/atlases/blocks.json"))).getAsJsonObject();
        var sources = json.getAsJsonArray("sources");
        assertEquals(1, sources.size());
        assertEquals("stratafront_wgo:tuff_ore_faces", sources.get(0).getAsJsonObject().get("type").getAsString());
        assertEquals(8, TuffOreStyle.ORES.size());
        assertEquals(Set.of("iron", "copper", "gold", "redstone", "diamond", "coal", "lapis", "emerald"),
                Set.copyOf(TuffOreStyle.ORES));
    }
}
