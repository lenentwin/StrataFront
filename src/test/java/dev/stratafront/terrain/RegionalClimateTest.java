package dev.stratafront.terrain;

import com.mojang.serialization.JsonOps;
import dev.stratafront.trees.NaturalTransitions;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class RegionalClimateTest {
    @Test
    void ridgeDriesItsLeeButNotPastAnotherSea() {
        RegionalClimate.Surface profile = (x, z) -> x < 0 ? 8 : x < 10 || x > 14 ? 110 : 960;
        assertTrue(RegionalClimate.transport(profile, 6, 0, 1, 0, 110) > 0.1);
        assertTrue(RegionalClimate.transport(profile, 10, 0, 1, 0, 960) > 0.2);
        assertTrue(RegionalClimate.transport(profile, 16, 0, 1, 0, 110) < -0.15);
        assertTrue(RegionalClimate.transport((x,z) -> x < 15 ? profile.height(x,z) : 0,
            30, 0, 1, 0, 110) > 0.15);
        assertEquals(0, RegionalClimate.transport((x,z) -> 90, 0, 0, 1, 0, 90));
    }

    @Test
    void gridIsContinuousAtNegativeCoordinatesAndParallelOrderIndependent() {
        var field = new RegionalClimate(11L, (x,z) -> x < -800 ? 0 : Math.abs(x) < 510 ? 740 : 93);
        for (int x = -2048; x <= 2048; x += 128) {
            assertEquals(field.moisture(x - 0.001, -128), field.moisture(x + 0.001, -128), 0.00001);
        }
        var values = IntStream.range(-128, 128).mapToDouble(i -> field.moisture(i * 83, -i * 524)).toArray();
        IntStream.range(-128, 128).parallel().forEach(i ->
            assertEquals(values[i + 128], field.moisture(i * 83, -i * 524)));
    }

    @Test
    void fieldReachesBiomesAndForestAndRoundTripsInWorldSettings() {
        var base = TerrainSettings.defaults();
        assertEquals(0, base.option(WorldOption.OROGRAPHIC_MOISTURE));
        var settings = base.withOption(WorldOption.OROGRAPHIC_MOISTURE, 1);
        var json = TerrainSettings.CODEC.encodeStart(JsonOps.INSTANCE, settings).getOrThrow();
        assertEquals(settings, TerrainSettings.CODEC.parse(JsonOps.INSTANCE, json).getOrThrow());
        var a = new TerrainEngine(42L, base);
        var b = new TerrainEngine(42L, settings);
        int dry = 0, moist = 0, biome = 0, trees = 0;
        for (int z = -17500; z < 6600; z += 600) for (int x = -11000; x < 15000; x += 600) {
            var old = a.sample(x, z);
            var active = b.sample(x, z);
            if (old.seaWater()) {
                assertEquals(old, active);
                continue;
            }
            double delta = active.humidity() - old.humidity();
            if (delta < -0.08) dry++;
            if (delta > 0.08) moist++;
            if (old.biome() != active.biome()) biome++;
            if (Math.abs(NaturalTransitions.climateTreeFactor(old) - NaturalTransitions.climateTreeFactor(active)) > 0.02) trees++;
        }
        assertTrue(dry > 10 && moist > 10);
        assertTrue(biome > 10 && trees > 10);
    }
}
