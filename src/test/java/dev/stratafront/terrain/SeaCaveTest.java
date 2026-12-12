package dev.stratafront.terrain;

import org.junit.jupiter.api.Test;

import static dev.stratafront.terrain.TerrainEngine.SEA_LEVEL;
import static org.junit.jupiter.api.Assertions.*;

final class SeaCaveTest {
    @Test
    void dryInlandPlateauDoesNotGenerateAGrotto() {
        for (double chance : new double[]{0, 0.32, 1}) {
            var engine = new TerrainEngine(42, TerrainSettings.defaults().withOption(WorldOption.SEA_CAVE_CHANCE, chance));
            var col = engine.sample(-3784, -3976);
            assertEquals(TectonicCaveGenerator.SOLID, engine.caves().sample(-3784, -3976, col).at(64));
        }
    }

    @Test
    void mouthOpensTowardsTheSeaAndAgreesAcrossChunks() {
        var terrain = new TerrainEngine(-6246794624753152227L, TerrainSettings.defaults());
        var caves = terrain.caves();
        var sites = caves.seaCavesIn(-30000, 2000, -24000, 8000);
        assertFalse(sites.isEmpty());
        for (var site : sites) {
            System.out.println("GROTTO " + site);
            for (int i = 0; i <= site.distance() + 10; i++) {
                int x = site.x() + i * site.dx(), z = site.z() + i * site.dz();
                var col = terrain.sample(x, z);
                if (i >= site.distance()) {
                    assertTrue(col.seaWater());
                    continue;
                }
                if (col.height() > SEA_LEVEL + 2) {
                    var passage = site.passage().sample(x, z, col, terrain.bounds());
                    assertNotNull(passage);
                    assertTrue(passage.contains(SEA_LEVEL + 4) && passage.contains(SEA_LEVEL + 5));
                }
                int ax = x & ~15, az = z & ~15;
                var slice = caves.prepareChunk(ax, az, ax + 15, az + 15);
                var direct = caves.sample(x, z, col);
                var prepared = caves.sample(x, z, col, slice);
                for (int y = 56; y <= 88; y++) assertEquals(direct.at(y), prepared.at(y));
                if (i == 0) assertEquals(TectonicCaveGenerator.AIR, direct.at(SEA_LEVEL + 2));
            }
        }
    }
}
