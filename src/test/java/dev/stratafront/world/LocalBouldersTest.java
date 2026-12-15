package dev.stratafront.world;

import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import dev.stratafront.terrain.TerrainEngine;
import dev.stratafront.terrain.TerrainSettings;
import org.junit.jupiter.api.Test;

import static dev.stratafront.terrain.WorldOption.LOCAL_BOULDERS;
import static org.junit.jupiter.api.Assertions.*;

final class LocalBouldersTest {
    private static final long SEED = -7282931717569368816L;

    @Test
    void oneChunkForBothSignsAndNoSelfVotes() {
        for (int origin : new int[]{-11216, -16, 0, 432}) {
            for (int i = 0; i < 16; i++) {
                int x = origin + i;
                assertEquals(i >= 4 && i <= 11, LocalBoulders.fits(x));
                if (LocalBoulders.fits(x)) {
                    assertEquals(x >> 4, (x - 4) >> 4);
                    assertEquals(x >> 4, (x + 4) >> 4);
                }
            }
        }
        for (int x = -1; x <= 1; x++) for (int z = -1; z <= 1; z++)
            assertFalse(LocalBoulders.outsideFootprint(x, z));
        assertTrue(LocalBoulders.outsideFootprint(-4, 2));
        assertFalse(LocalBoulders.outsideFootprint(4, -3));
    }

    @Test
    void sixWitnessesNeedFourTouchingEdgesAndNoVerticalJump() {
        var p = new LocalBoulders.Patch();
        for (int x = -2; x <= 1; x++) p.mark(x, 3, 110 + x);
        p.mark(3, -2, 108);
        p.mark(3, -2, 108);
        assertFalse(p.connected()); // Five unique columns.
        p.mark(4, -2, 109);
        assertTrue(p.connected());
        p.mark(0, 3, 122);
        assertFalse(p.connected());
    }

    @Test
    void noDiagonalOrWrappedConnections() {
        var p = new LocalBoulders.Patch();
        for (int d = 0; d < 3; d++) {
            p.mark(4 - d, 0, 120);
            p.mark(-4 + d, 1, 120);
        }
        p.mark(1, -2, 120);
        assertFalse(p.connected()); // Grid row end is not the next row's first column.
    }

    @Test
    void measuredDryBouldersButNoRiverbankOrAridAndMossySites() {
        var v1 = TerrainSettings.defaults().withAlgorithmVersion(TerrainSettings.V1_ALGORITHM_VERSION);
        var engine = new TerrainEngine(SEED, v1);
        var on = new TerrainEngine(SEED, v1.withOption(LOCAL_BOULDERS, 1));
        for (var site : new int[][]{{437, -11208}, {-1621, -7078}, {-3995, -3495}}) {
            for (int x = -4; x <= 4; x++) for (int z = -4; z <= 4; z++) {
                if (x*x + z*z > 20) continue;
                var cell = engine.sample(site[0]+x, site[1]+z);
                assertEquals(cell, on.sample(site[0]+x, site[1]+z));
                assertTrue(LocalBoulders.dry(cell));
                if (Math.max(Math.abs(x), Math.abs(z)) <= 1) assertTrue(LocalBoulders.eligible(cell));
            }
        }
        var bank = engine.sample(-1417, -3338);
        assertTrue(LocalBoulders.eligible(bank));
        assertFalse(LocalBoulders.dry(bank));
        assertFalse(LocalBoulders.dry(engine.sample(0, 0)));
        assertFalse(LocalBoulders.eligible(engine.sample(-48363, 55497)));
        assertFalse(LocalBoulders.eligible(engine.sample(7402, -7052)));
    }

    @Test
    void legacyIsOffAndToggleSurvivesCodec() {
        var base = TerrainSettings.CODEC.parse(JsonOps.INSTANCE, JsonParser.parseString("{}")).getOrThrow();
        assertEquals(0, base.option(LOCAL_BOULDERS));
        var on = base.withOption(LOCAL_BOULDERS, 1);
        var json = TerrainSettings.CODEC.encodeStart(JsonOps.INSTANCE, on).getOrThrow();
        assertEquals(on, TerrainSettings.CODEC.parse(JsonOps.INSTANCE, json).getOrThrow());
        assertEquals(base, on.withOption(LOCAL_BOULDERS, 0));
        for (double bad : new double[]{-1, .5, 2}) {
            assertThrows(IllegalArgumentException.class, () -> base.withOption(LOCAL_BOULDERS, bad));
            json.getAsJsonObject().getAsJsonObject("world_options").addProperty("local_boulders", bad);
            assertTrue(TerrainSettings.CODEC.parse(JsonOps.INSTANCE, json).error().isPresent());
        }
    }
}
