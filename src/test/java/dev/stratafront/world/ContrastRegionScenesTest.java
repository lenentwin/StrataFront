package dev.stratafront.world;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import dev.stratafront.terrain.BiomeKind;
import dev.stratafront.terrain.DryHollows;
import dev.stratafront.terrain.JungleSoil;
import dev.stratafront.terrain.Microgeomorphology;
import dev.stratafront.terrain.TerrainEngine;
import dev.stratafront.terrain.TerrainSettings;
import dev.stratafront.terrain.WorldOption;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class ContrastRegionScenesTest {
    private static final long CONTROL_SEED = -7282931717569368816L;
    private static final int A08_X = 11720;
    private static final int A08_Z = -4240;
    private static final int A09_X = 200;
    private static final int A09_Z = -10480;

    private static TerrainSettings overworldSettings() throws Exception {
        try (var stream = ContrastRegionScenesTest.class.getResourceAsStream(
                "/data/stratafront_wgo/worldgen/world_preset/overworld.json")) {
            assertNotNull(stream, "overworld.json preset resource missing");
            JsonObject root = JsonParser.parseReader(new InputStreamReader(stream, StandardCharsets.UTF_8))
                .getAsJsonObject();
            JsonObject settingsJson = root.getAsJsonObject("dimensions")
                .getAsJsonObject("minecraft:overworld")
                .getAsJsonObject("generator")
                .getAsJsonObject("biome_source")
                .getAsJsonObject("settings");
            // Pin RC1 landmass profile & climate (0) so legacy anchor coordinates A08/A09/R6 stay on their verified landforms.
            return TerrainSettings.CODEC.parse(JsonOps.INSTANCE, settingsJson).getOrThrow()
                .withOption(WorldOption.ISLAND_PROFILE, 0)
                .withOption(WorldOption.REGIONAL_IDENTITY, 0);
        }
    }

    @Test
    void v08TsingyCanyonFloorAddsDampRimWithoutBlockingCorridorsAndOffIsUnchanged() throws Exception {
        TerrainSettings base = overworldSettings();
        TerrainSettings off = base.withOption(WorldOption.WATER_WIND_TRACES, 0);
        TerrainSettings on = base.withOption(WorldOption.WATER_WIND_TRACES, 1);

        TerrainEngine engineOff = new TerrainEngine(CONTROL_SEED, off);
        TerrainEngine engineOn = new TerrainEngine(CONTROL_SEED, on);
        JungleSoil legacySoilOff = new JungleSoil(CONTROL_SEED, off);
        JungleSoil legacySoilOn = new JungleSoil(CONTROL_SEED, on);

        int dampRibBaseCount = 0;
        int openCorridorCount = 0;
        int spirePeakBlockedCount = 0;
        int legacyChecked = 0;

        // Find the Tsingy spire core adjacent to A08 (A08 sits on the JUNGLE <-> TSINGY_SPIRES ecotone border).
        int centerX = A08_X;
        int centerZ = A08_Z;
        double bestLift = -1.0;
        for (int dz = -640; dz <= 640; dz += 16) {
            for (int dx = -640; dx <= 640; dx += 16) {
                int x = A08_X + dx;
                int z = A08_Z + dz;
                TerrainEngine.Column c = engineOn.sample(x, z);
                if (c.biome() != BiomeKind.TSINGY_SPIRES) continue;
                double lift = engineOn.tsingyLiftAt(x, z, c);
                if (lift > bestLift) {
                    bestLift = lift;
                    centerX = x;
                    centerZ = z;
                }
            }
        }

        for (int dz = -180; dz <= 180; dz += 3) {
            for (int dx = -180; dx <= 180; dx += 3) {
                int x = centerX + dx;
                int z = centerZ + dz;
                TerrainEngine.Column colOff = engineOff.sample(x, z);
                TerrainEngine.Column colOn = engineOn.sample(x, z);

                // Legacy JungleSoil.sample(...) must stay 100% bit-exact regardless of water_wind_traces.
                for (int leaves : new int[] { 0, 3, 5 }) {
                    assertEquals(
                        legacySoilOff.sample(x, z, colOff, leaves, 8),
                        legacySoilOn.sample(x, z, colOff, leaves, 8)
                    );
                    legacyChecked++;
                }

                if (colOn.biome() != BiomeKind.TSINGY_SPIRES) continue;
                double lift = engineOn.tsingyLiftAt(x, z, colOn);
                if (lift >= 1.35) {
                    assertEquals(JungleSoil.Finish.KEEP,
                        JungleSoil.sampleTsingyTransition(CONTROL_SEED, x, z, colOn, lift, 4, 8),
                        "High Tsingy spire flanks/peaks must never receive canyon-floor soil finish");
                    spirePeakBlockedCount++;
                    continue;
                }
                if (colOn.waterLevel() >= colOn.height() || colOn.slope() >= 0.36) continue;

                if (lift >= 0.45) {
                    JungleSoil.Finish baseFinish = JungleSoil.sampleTsingyTransition(
                        CONTROL_SEED, x, z, colOn, lift, 3, 8);
                    if (baseFinish == JungleSoil.Finish.MOSS || baseFinish == JungleSoil.Finish.HUMUS) {
                        dampRibBaseCount++;
                    }
                } else {
                    JungleSoil.Finish corridorFinish = JungleSoil.sampleTsingyTransition(
                        CONTROL_SEED, x, z, colOn, lift, 0, 8);
                    assertTrue(corridorFinish == JungleSoil.Finish.OPEN || corridorFinish == JungleSoil.Finish.KEEP,
                        "Sunlit narrow Tsingy corridor must stay bright/open, got " + corridorFinish);
                    if (corridorFinish == JungleSoil.Finish.OPEN) {
                        openCorridorCount++;
                    }
                }
                // Structure clearance == 0 must always yield KEEP.
                assertEquals(JungleSoil.Finish.KEEP,
                    JungleSoil.sampleTsingyTransition(CONTROL_SEED, x, z, colOn, lift, 4, 0));
            }
        }

        assertTrue(legacyChecked > 1000);
        assertTrue(spirePeakBlockedCount > 40, "Expected Tsingy spire peaks around A08, got " + spirePeakBlockedCount);
        assertTrue(dampRibBaseCount >= 12,
            "Expected damp moss/humus base accents along Tsingy canyon ribs at A08, got " + dampRibBaseCount);
        assertTrue(openCorridorCount >= 5,
            "Expected open sunlit Tsingy floor corridor samples at A08, got " + openCorridorCount);
    }

    @Test
    void v09DryWashProducesOneSidedPaleRimAndExpandingMouthFanOnR6AndR7() throws Exception {
        TerrainSettings on = overworldSettings().withOption(WorldOption.WATER_WIND_TRACES, 1);
        TerrainEngine engine = new TerrainEngine(CONTROL_SEED, on);
        Microgeomorphology micro = engine.microgeomorphology();

        Microgeomorphology.DryStreamSite r6 = micro.dryStreamAtCell(-130, -122);
        Microgeomorphology.DryStreamSite r7 = micro.dryStreamAtCell(-127, -121);
        assertNotNull(r6, "Expected R6 dry stream site at cell (-130, -122)");
        assertNotNull(r7, "Expected R7 dry stream site at cell (-127, -121)");
        assertTrue(r6.arid(), "R6 Bryce Hoodoos dry stream must be arid");
        assertTrue(r7.arid(), "R7 Desert dry stream must be arid");

        verifyAridWashSite("R6", r6, 0.85);
        verifyAridWashSite("R7", r7, 0.05);

        // Verify DryHollows remains strictly restricted to DESERT (never leaks into BRYCE_HOODOOS).
        DryHollows dryHollows = new DryHollows(CONTROL_SEED, on, TerrainEngine.SEA_LEVEL);
        int bryceChecked = 0;
        for (int wz = r6.minZ(); wz <= r6.maxZ(); wz += 2) {
            for (int wx = r6.minX(); wx <= r6.maxX(); wx += 2) {
                TerrainEngine.Column col = engine.sample(wx, wz);
                if (col.biome() == BiomeKind.BRYCE_HOODOOS) {
                    assertEquals(DryHollows.Mark.KEEP, dryHollows.sample(wx, wz, col),
                        "DryHollows must never activate in BRYCE_HOODOOS");
                    bryceChecked++;
                }
            }
        }
        assertTrue(bryceChecked >= 20, "Expected BRYCE_HOODOOS columns around R6, got " + bryceChecked);
    }

    private static void verifyAridWashSite(String label, Microgeomorphology.DryStreamSite site, double redSediments) {
        int paleRimCount = 0;
        int fanCount = 0;
        int bedSumX = 0, bedSumZ = 0, bedCount = 0;
        for (int wz = site.minZ(); wz <= site.maxZ(); wz++) {
            for (int wx = site.minX(); wx <= site.maxX(); wx++) {
                byte k = site.kindAt(wx, wz);
                if (k == Microgeomorphology.DRY_BED_CENTER || k == Microgeomorphology.DRY_BED_EDGE) {
                    bedSumX += wx;
                    bedSumZ += wz;
                    bedCount++;
                }
                MicrogeomorphologyDecorator.WashAccent a1 =
                    MicrogeomorphologyDecorator.sampleWashAccent(site, wx, wz, redSediments);
                MicrogeomorphologyDecorator.WashAccent a2 =
                    MicrogeomorphologyDecorator.sampleWashAccent(site, wx, wz, redSediments);
                assertEquals(a1, a2, label + " sampleWashAccent must be deterministic");
                if (a1 == MicrogeomorphologyDecorator.WashAccent.PALE_RIM) paleRimCount++;
                else if (a1 == MicrogeomorphologyDecorator.WashAccent.ALLUVIAL_FAN) fanCount++;
            }
        }
        assertTrue(bedCount >= 20, label + " expected dry bed cells, got " + bedCount);
        assertTrue(paleRimCount >= 8, label + " expected one-sided pale rim cells, got " + paleRimCount);
        assertTrue(fanCount >= 8, label + " expected mouth alluvial fan cells, got " + fanCount);

        // Verify pale rim stays one-sided (significantly fewer than total bank/edge perimeter on both banks).
        int totalBankEdge = 0;
        for (int wz = site.minZ(); wz <= site.maxZ(); wz++) {
            for (int wx = site.minX(); wx <= site.maxX(); wx++) {
                byte k = site.kindAt(wx, wz);
                if (k == Microgeomorphology.DRY_BANK || k == Microgeomorphology.DRY_BED_EDGE) totalBankEdge++;
            }
        }
        assertTrue(paleRimCount < totalBankEdge * 0.65,
            label + " pale rim must be one-sided, not wrap both sides: " + paleRimCount + "/" + totalBankEdge);
    }

    @Test
    void v10CalderaStoneTonguesForkAroundRemnantAndStrictlyExcludeActiveLava() throws Exception {
        TerrainSettings base = overworldSettings();
        TerrainSettings off = base.withOption(WorldOption.WATER_WIND_TRACES, 0);
        TerrainSettings on = base.withOption(WorldOption.WATER_WIND_TRACES, 1);

        TerrainEngine engineOff = new TerrainEngine(CONTROL_SEED, off);
        TerrainEngine engineOn = new TerrainEngine(CONTROL_SEED, on);

        int darkTongues = 0;
        int paleRemnants = 0;
        int calmShoreBeaches = 0;
        int seamMatches = 0;
        int seamSamples = 0;

        // Scan A09 inactive caldera (center 200, -10480) over a broad radius covering shore + rim + flanks.
        for (int dz = -360; dz <= 360; dz += 3) {
            for (int dx = -360; dx <= 360; dx += 3) {
                int x = A09_X + dx;
                int z = A09_Z + dz;
                TerrainEngine.Column colOff = engineOff.sample(x, z);
                TerrainEngine.Column colOn = engineOn.sample(x, z);

                // OFF must always return NONE.
                assertEquals(ColumnBlocks.CalderaTongue.NONE,
                    ColumnBlocks.sampleCalderaTongue(engineOff, CONTROL_SEED, colOff, x, z));

                ColumnBlocks.CalderaTongue tongue =
                    ColumnBlocks.sampleCalderaTongue(engineOn, CONTROL_SEED, colOn, x, z);

                // Safety invariants: NEVER trigger underwater, on active lava channels, or inside active lava bowls.
                if (colOn.waterLevel() > colOn.height()
                    || engineOn.volcanoLavaChannelAt(x, z) > 0.22
                    || engineOn.volcanoActiveLavaY(x, z) != TerrainEngine.NO_WATER) {
                    assertEquals(ColumnBlocks.CalderaTongue.NONE, tongue,
                        "CalderaTongue must never paint underwater or on active lava/channels");
                }

                switch (tongue) {
                    case DARK_TONGUE -> darkTongues++;
                    case PALE_REMNANT -> paleRemnants++;
                    case CALM_SHORE_BEACH -> calmShoreBeaches++;
                    case NONE -> {}
                }
            }
        }

        assertTrue(darkTongues >= 30, "Expected cooled dark stone tongues around A09 caldera, got " + darkTongues);
        assertTrue(paleRemnants >= 6, "Expected pale remnant rock outcrops inside forked tongues at A09, got " + paleRemnants);
        assertTrue(calmShoreBeaches >= 4, "Expected calm lakeshore pebble strips between tongue tips at A09, got " + calmShoreBeaches);

        // Verify chunk-seam continuity across all X chunk borders spanning the A09 caldera.
        for (int seamX = ((A09_X - 320) & ~15) + 15; seamX <= A09_X + 320; seamX += 16) {
            for (int z = A09_Z - 320; z <= A09_Z + 320; z += 4) {
                TerrainEngine.Column cA = engineOn.sample(seamX, z);
                TerrainEngine.Column cB = engineOn.sample(seamX + 1, z);
                ColumnBlocks.CalderaTongue tA = ColumnBlocks.sampleCalderaTongue(engineOn, CONTROL_SEED, cA, seamX, z);
                ColumnBlocks.CalderaTongue tB = ColumnBlocks.sampleCalderaTongue(engineOn, CONTROL_SEED, cB, seamX + 1, z);
                if (tA != ColumnBlocks.CalderaTongue.NONE || tB != ColumnBlocks.CalderaTongue.NONE) {
                    seamSamples++;
                    if (tA == tB) seamMatches++;
                }
            }
        }
        assertTrue(seamSamples >= 10, "Expected caldera tongue features crossing chunk seams at A09");
        assertTrue(seamMatches * 1.0 / seamSamples >= 0.55,
            "Caldera tongues should cross chunk boundaries smoothly without snapping: " + seamMatches + "/" + seamSamples);

        // Scan for an active volcano across nearby cells and verify EVERY active lava/channel column yields NONE.
        int activeLavaChecked = 0;
        for (long seed : new long[] { CONTROL_SEED, 42L, 20261215L }) {
            TerrainEngine activeEng = new TerrainEngine(seed, on);
            for (int probeZ = -12000; probeZ <= 12000 && activeLavaChecked < 40; probeZ += 6000) {
                for (int probeX = -12000; probeX <= 12000 && activeLavaChecked < 40; probeX += 6000) {
                    int[] hit = activeEng.nearestVolcano(probeX, probeZ, 2);
                    if (hit == null || !activeEng.isVolcanoActiveAt(hit[0], hit[2])) continue;
                    for (int dz = -180; dz <= 180; dz += 6) {
                        for (int dx = -180; dx <= 180; dx += 6) {
                            int vx = hit[0] + dx;
                            int vz = hit[2] + dz;
                            if (activeEng.volcanoLavaChannelAt(vx, vz) > 0.22
                                || activeEng.volcanoActiveLavaY(vx, vz) != TerrainEngine.NO_WATER) {
                                TerrainEngine.Column c = activeEng.sample(vx, vz);
                                assertEquals(ColumnBlocks.CalderaTongue.NONE,
                                    ColumnBlocks.sampleCalderaTongue(activeEng, seed, c, vx, vz),
                                    "Active volcano lava/channel must ALWAYS return NONE");
                                activeLavaChecked++;
                            }
                        }
                    }
                }
            }
        }
        assertTrue(activeLavaChecked >= 10,
            "Expected to verify at least 10 active volcanic lava/channel exclusion columns, got " + activeLavaChecked);
    }
}
