package dev.stratafront.terrain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

final class MountainAndClimateOverhaulTest {
    private static final long SEED = 42L;

    static TerrainSettings loadOverworldPreset() {
        try (var stream = MountainAndClimateOverhaulTest.class.getResourceAsStream(
            "/data/stratafront_wgo/worldgen/world_preset/overworld.json")) {
            JsonObject preset = JsonParser.parseReader(new InputStreamReader(stream, StandardCharsets.UTF_8))
                .getAsJsonObject();
            JsonObject raw = preset.getAsJsonObject("dimensions").getAsJsonObject("minecraft:overworld")
                .getAsJsonObject("generator").getAsJsonObject("biome_source").getAsJsonObject("settings");
            return TerrainSettings.CODEC.parse(JsonOps.INSTANCE, raw).getOrThrow();
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    @Test
    void temperatureModesAndBandLengthValidateSerializeAndShiftClimate() {
        TerrainSettings base = loadOverworldPreset();
        assertEquals(0.0, base.option(WorldOption.TEMPERATURE_MODE), 1e-9);
        assertEquals(16000.0, base.option(WorldOption.TEMPERATURE_BAND_LENGTH), 1e-9);

        for (int mode = 0; mode <= 3; mode++) {
            TerrainSettings withMode = base.withOption(WorldOption.TEMPERATURE_MODE, mode)
                .withOption(WorldOption.TEMPERATURE_BAND_LENGTH, 8000.0);
            assertEquals(mode, withMode.temperatureMode());
            assertEquals(8000.0, withMode.option(WorldOption.TEMPERATURE_BAND_LENGTH), 1e-9);
            var encoded = TerrainSettings.CODEC.encodeStart(JsonOps.INSTANCE, withMode).getOrThrow();
            var decoded = TerrainSettings.CODEC.parse(JsonOps.INSTANCE, encoded).getOrThrow();
            assertEquals(withMode, decoded);
        }

        for (double bad : new double[]{-1.0, 0.5, 4.0, Double.NaN}) {
            assertThrows(IllegalArgumentException.class, () -> base.withOption(WorldOption.TEMPERATURE_MODE, bad));
        }

        // Mode 1: South-North-South-North repeating loop along Z (period = 2 * bandLength, peaks at +band/2, 3*band/2, 5*band/2)
        TerrainSettings loopSettings = base
            .withOption(WorldOption.TEMPERATURE_MODE, 1)
            .withOption(WorldOption.TEMPERATURE_BAND_LENGTH, 8000.0)
            .withOption(WorldOption.ALTITUDE_COOLING, 0.0);
        TerrainEngine loopEngine = new TerrainEngine(SEED, loopSettings);
        double tWarm1 = meanBandTemp(loopEngine, 4000);
        double tCold = meanBandTemp(loopEngine, 12000);
        double tWarm2 = meanBandTemp(loopEngine, 20000);
        assertTrue(tWarm1 - tCold > 0.75,
            "South-North loop must swing strongly from warm (+band/2) to cold (+3*band/2): warm1=" + tWarm1 + " cold=" + tCold);
        assertTrue(tWarm2 - tCold > 0.75,
            "South-North loop must repeat warm belt after full 2*band period: warm2=" + tWarm2 + " cold=" + tCold);
        assertTrue(Math.abs(tWarm1 - tWarm2) < 0.35,
            "South-North loop crests must match across full period: warm1=" + tWarm1 + " warm2=" + tWarm2);

        // Mode 2: Monotonic North (cold, -Z) to South (warm, +Z) gradient
        TerrainSettings gradSettings = base
            .withOption(WorldOption.TEMPERATURE_MODE, 2)
            .withOption(WorldOption.TEMPERATURE_BAND_LENGTH, 8000.0)
            .withOption(WorldOption.ALTITUDE_COOLING, 0.0);
        TerrainEngine gradEngine = new TerrainEngine(SEED, gradSettings);
        double tNorth = meanBandTemp(gradEngine, -10000);
        double tSouth = meanBandTemp(gradEngine, 10000);
        assertTrue(tSouth - tNorth > 0.75,
            "North-South gradient must be warm in South and cold in North: north=" + tNorth + " south=" + tSouth);

        // Mode 3: Warm radial core near origin, cold outer rim
        TerrainSettings radialSettings = base
            .withOption(WorldOption.TEMPERATURE_MODE, 3)
            .withOption(WorldOption.TEMPERATURE_BAND_LENGTH, 8000.0)
            .withOption(WorldOption.ALTITUDE_COOLING, 0.0);
        TerrainEngine radialEngine = new TerrainEngine(SEED, radialSettings);
        double tCore = meanBandTemp(radialEngine, 0);
        double tRim = meanBandTemp(radialEngine, 16000);
        assertTrue(tCore - tRim > 0.65,
            "Radial climate must be warmer near core than outer rim: core=" + tCore + " rim=" + tRim);
    }

    private static double meanBandTemp(TerrainEngine engine, int zCenter) {
        double sum = 0.0;
        int n = 0;
        for (int x = -1200; x <= 1200; x += 600) {
            sum += engine.sample(x, zCenter).temperature();
            n++;
        }
        return sum / n;
    }

    @Test
    void alpineErosionTilesAreSeamlessDeterministicAndCutRealCouloirs() {
        TerrainSettings v3 = loadOverworldPreset();
        Island island = new Island(SEED, 0, 0, v3, TerrainEngine.DEFAULT_BOUNDS);
        AlpineErosionTiles tiles = island.erosionTiles();
        assertTrue(tiles != null, "v3 Island must initialize AlpineErosionTiles");

        // Locate a mountain peak inside cell (0,0) in island coordinates
        double peakX = 7680.0;
        double peakZ = 7680.0;
        double bestH = -1e9;
        for (int gz = 1024; gz <= 14336; gz += 256) {
            for (int gx = 1024; gx <= 14336; gx += 256) {
                double h = island.height(gx, gz);
                if (h > bestH) {
                    bestH = h;
                    peakX = gx;
                    peakZ = gz;
                }
            }
        }
        assertTrue(bestH >= 200.0, "Expected real mountain mass in cell (0,0), bestH=" + bestH);

        // Find the nearest tile boundary (multiples of 512.0 = CORE * STEP) around the mountain
        double bx = Math.round(peakX / 512.0) * 512.0;
        double bz = Math.round(peakZ / 512.0) * 512.0;

        double[] sA = new double[5];
        double[] sB = new double[5];
        double maxSeamH = 0.0;
        double maxSeamE = 0.0;
        double maxIncision = 0.0;
        double maxSediment = 0.0;
        int activeSamples = 0;

        for (double t = -256.0; t <= 256.0; t += 8.0) {
            tiles.sample(bx - 0.01, bz + t, sA);
            tiles.sample(bx + 0.01, bz + t, sB);
            maxSeamH = Math.max(maxSeamH, Math.abs(sA[0] - sB[0]));
            maxSeamE = Math.max(maxSeamE, Math.abs(sA[3] - sB[3]));
            maxIncision = Math.max(maxIncision, Math.max(sA[3], sB[3]));
            maxSediment = Math.max(maxSediment, Math.max(sA[4], sB[4]));
            if (Math.abs(sA[0]) > 0.05 || sA[3] > 0.02) activeSamples++;

            tiles.sample(bx + t, bz - 0.01, sA);
            tiles.sample(bx + t, bz + 0.01, sB);
            maxSeamH = Math.max(maxSeamH, Math.abs(sA[0] - sB[0]));
            maxSeamE = Math.max(maxSeamE, Math.abs(sA[3] - sB[3]));
            maxIncision = Math.max(maxIncision, Math.max(sA[3], sB[3]));
            maxSediment = Math.max(maxSediment, Math.max(sA[4], sB[4]));
            if (Math.abs(sA[0]) > 0.05 || sA[3] > 0.02) activeSamples++;
        }

        // Determinism after full cache clear
        tiles.sample(peakX + 37.0, peakZ - 29.0, sA);
        tiles.clear();
        tiles.sample(peakX + 37.0, peakZ - 29.0, sB);
        assertEquals(sA[0], sB[0], 1e-9, "Height must be deterministic after clear()");
        assertEquals(sA[3], sB[3], 1e-9, "Incision must be deterministic after clear()");
        assertEquals(sA[4], sB[4], 1e-9, "Sediment must be deterministic after clear()");

        assertTrue(activeSamples >= 15, "Expected active erosion samples around mountain, got " + activeSamples);
        assertTrue(maxSeamH < 0.65, "Tile seam height jump must stay sub-block (< 0.65), got " + maxSeamH);
        assertTrue(maxSeamE < 0.06, "Tile seam incision jump must stay smooth (< 0.06), got " + maxSeamE);
        assertTrue(maxIncision > 0.20, "Expected carved alpine couloir incision > 0.20, got " + maxIncision);
        assertTrue(maxSediment > 0.03, "Expected talus/sediment deposition > 0.03, got " + maxSediment);
    }

    @Test
    void geologicalProvinceBlendIsContinuousWithoutHardCutoffSeams() {
        TerrainEngine engine = new TerrainEngine(SEED, loadOverworldPreset());
        double[] prev = new double[2];
        double[] cur = new double[2];
        engine.geologicalBlendAt(-4000, 1200, prev);

        double maxToneStep = 0.0;
        double maxBasaltStep = 0.0;
        double minTone = prev[0];
        double maxTone = prev[0];
        for (int x = -3999; x <= 4000; x++) {
            engine.geologicalBlendAt(x, 1200, cur);
            maxToneStep = Math.max(maxToneStep, Math.abs(cur[0] - prev[0]));
            maxBasaltStep = Math.max(maxBasaltStep, Math.abs(cur[1] - prev[1]));
            minTone = Math.min(minTone, cur[0]);
            maxTone = Math.max(maxTone, cur[0]);
            prev[0] = cur[0];
            prev[1] = cur[1];
        }

        assertTrue(maxTone - minTone > 0.15, "Geological blend must span multiple rock provinces across 8km");
        assertTrue(maxToneStep < 0.005, "Province tone blend must be C1-smooth per block, got max step " + maxToneStep);
        assertTrue(maxBasaltStep < 0.01, "Basalt weight blend must be smooth per block, got max step " + maxBasaltStep);
    }

    @Test
    void organicLakesHaveNonCircularShorelinesAndSkipSheerMountainCliffs() {
        TerrainSettings v3 = loadOverworldPreset();
        Island island = new Island(SEED, 0, 0, v3, TerrainEngine.DEFAULT_BOUNDS);
        Drainage drainage = new Drainage(island, v3);
        int organicChecked = 0;
        int nonCircularLakes = 0;
        for (LakeBasins.Basin b : drainage.lakes().basins()) {
            if (b.shape().major() < 35.0) continue;
            // Probe water boundary distance along 16 compass rays from lake center
            double minR = Double.POSITIVE_INFINITY;
            double maxR = 0.0;
            double cx = b.shape().x();
            double cz = b.shape().z();
            for (int a = 0; a < 16; a++) {
                double ang = a * (Math.PI * 2.0 / 16.0);
                double edge = 0.0;
                for (double r = 4.0; r <= b.shape().major() * 2.8; r += 4.0) {
                    double rx = cx + Math.cos(ang) * r;
                    double rz = cz + Math.sin(ang) * r;
                    LakeBasins.Sample s = b.sample(rx, rz, island.height(rx, rz));
                    if (s.interior()) edge = r;
                }
                if (edge > 0.0) {
                    minR = Math.min(minR, edge);
                    maxR = Math.max(maxR, edge);
                }
            }
            if (maxR > 0.0 && minR < Double.POSITIVE_INFINITY) {
                organicChecked++;
                if (maxR / Math.max(1.0, minR) > 1.25) {
                    nonCircularLakes++;
                }
            }
            if (organicChecked >= 12) break;
        }
        assertTrue(organicChecked >= 3, "Expected sizeable lakes to inspect, checked " + organicChecked);
        assertTrue(nonCircularLakes >= Math.max(1, organicChecked / 2),
            "Expected organic non-circular shorelines, got " + nonCircularLakes + "/" + organicChecked);
    }
}
