package dev.stratafront.terrain;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class OrographicDrainageAndHandTwiTest {
    private static final long CONTROL_SEED = -7282931717569368816L;
    private static final long[] TEST_SEEDS = {CONTROL_SEED, 42L};
    private static final int R2_X = -280;
    private static final int R2_Z = -2320;
    private static final int LAKE_CTRL_X = 192;
    private static final int LAKE_CTRL_Z = -1728;

    private static TerrainSettings overworldSettings() throws Exception {
        try (var stream = OrographicDrainageAndHandTwiTest.class.getResourceAsStream(
                "/data/stratafront_wgo/worldgen/world_preset/overworld.json")) {
            assertNotNull(stream, "Packaged overworld.json preset must exist");
            JsonObject preset = JsonParser.parseReader(new InputStreamReader(stream, StandardCharsets.UTF_8))
                .getAsJsonObject();
            JsonObject raw = preset.getAsJsonObject("dimensions")
                .getAsJsonObject("minecraft:overworld")
                .getAsJsonObject("generator")
                .getAsJsonObject("biome_source")
                .getAsJsonObject("settings");
            return TerrainSettings.CODEC.parse(JsonOps.INSTANCE, raw).getOrThrow();
        }
    }

    private static int toBlockX(double sampleX, double scale) {
        return (int) Math.round((sampleX - TerrainEngine.ORIGIN_X) * scale);
    }

    private static int toBlockZ(double sampleZ, double scale) {
        return (int) Math.round((sampleZ - TerrainEngine.ORIGIN_Z) * scale);
    }

    private static double toSampleX(int blockX, double scale) {
        return blockX / scale + TerrainEngine.ORIGIN_X;
    }

    private static double toSampleZ(int blockZ, double scale) {
        return blockZ / scale + TerrainEngine.ORIGIN_Z;
    }

    private static int buildTopologicalOrder(int[] downstream, int[] order) {
        int cells = downstream.length;
        int[] firstChild = new int[cells];
        int[] nextSibling = new int[cells];
        Arrays.fill(firstChild, -1);
        Arrays.fill(nextSibling, -1);
        ArrayDeque<Integer> queue = new ArrayDeque<>();
        for (int c = 0; c < cells; c++) {
            int d = downstream[c];
            if (d < 0) {
                queue.add(c);
            } else {
                nextSibling[c] = firstChild[d];
                firstChild[d] = c;
            }
        }
        int visited = 0;
        while (!queue.isEmpty()) {
            int curr = queue.removeFirst();
            order[visited++] = curr;
            for (int child = firstChild[curr]; child >= 0; child = nextSibling[child]) {
                queue.addLast(child);
            }
        }
        return visited;
    }

    private static Drainage.HydroFields solveSyntheticRidge(double amplitude, double moistureStrength) {
        final double sea = TerrainEngine.SEA_LEVEL;
        final int side = 37;
        final double spacing = 128.0;
        final double scale = 2.0;
        final int ridgeCol = 20;
        final double ridgeX = ridgeCol * spacing;
        final double oceanCutoffX = ridgeX - 1800.0;
        final int cells = side * side;

        RegionalClimate.Surface surface = (px, pz) -> {
            if (px < oceanCutoffX) return sea - 25.0;
            double dx = (px - ridgeX) / 650.0;
            return sea + 30.0 + amplitude * Math.exp(-(dx * dx));
        };

        double[] x = new double[cells];
        double[] z = new double[cells];
        double[] raw = new double[cells];
        double[] baseFlow = new double[cells];
        double[] orogFlow = new double[cells];
        double[] channelWater = new double[cells];
        boolean[] isLake = new boolean[cells];
        int[] downstream = new int[cells];
        int[] order = new int[cells];
        Arrays.fill(channelWater, Double.NaN);
        Arrays.fill(downstream, -1);

        for (int j = 0; j < side; j++) {
            for (int i = 0; i < side; i++) {
                int c = i + j * side;
                x[c] = i * spacing;
                z[c] = j * spacing;
                raw[c] = surface.height(x[c], z[c]);
                baseFlow[c] = 1.0;

                double rawMoisture = raw[c] > sea
                    ? RegionalClimate.transport(surface, x[c], z[c], spacing, 0.0, raw[c])
                    : 0.0;
                orogFlow[c] = baseFlow[c] * Drainage.orographicPrecipFactor(rawMoisture, moistureStrength);

                if (raw[c] <= sea) {
                    channelWater[c] = sea;
                    isLake[c] = true;
                } else if (i < ridgeCol) {
                    downstream[c] = (i - 1) + j * side;
                } else if (i > ridgeCol && i < side - 1) {
                    downstream[c] = (i + 1) + j * side;
                } else if (i == ridgeCol) {
                    downstream[c] = (i - 1) + j * side;
                } else {
                    // East boundary outflow channel
                    channelWater[c] = raw[c] - 2.0;
                }
            }
        }

        int visited = buildTopologicalOrder(downstream, order);
        assertEquals(cells, visited, "Synthetic ridge drainage tree must visit all cells");

        for (int k = visited - 1; k >= 0; k--) {
            int curr = order[k];
            int drain = downstream[curr];
            if (drain >= 0) {
                baseFlow[drain] += baseFlow[curr];
                orogFlow[drain] += orogFlow[curr];
            }
        }

        return Drainage.computeHydroFields(side, spacing, scale, x, z, raw,
            downstream, order, visited, channelWater, isLake, orogFlow, baseFlow);
    }

    @Test
    void syntheticTwinOpposingSlopesShowWindwardWetterThanLeewardAndZeroSettingMatchesBase() {
        final int side = 37;
        final int ridgeCol = 20;
        final int midRow = side / 2;

        // 1. Tall alpine N-S ridge (amplitude 600, ocean west of ridgeX - 1800):
        //    equal-height windward west slope is strictly > 1.0 and leeward east slope is strictly < 1.0.
        Drainage.HydroFields alpine = solveSyntheticRidge(600.0, 0.75);
        for (int offset = 7; offset <= 12; offset++) {
            int windwardIdx = (ridgeCol - offset) + midRow * side;
            int leewardIdx = (ridgeCol + offset) + midRow * side;
            double windward = alpine.runoffFactorNode(windwardIdx);
            double leeward = alpine.runoffFactorNode(leewardIdx);
            assertTrue(windward > 1.05,
                "Windward slope at offset -" + offset + " must exceed 1.05, got " + windward);
            assertTrue(leeward < 1.0,
                "Equal-height leeward slope at offset +" + offset + " must be < 1.0, got " + leeward);
            assertTrue(windward > leeward + 0.12,
                "Windward must be systematically wetter than equal-height leeward (" + windward + " vs " + leeward + ")");
        }

        // 2. Moderate 360-block Gaussian N-S ridge (h = SEA + 30 + 360 * exp(-((x - ridgeX)/650)^2)):
        //    windward slope is systematically wetter than equal-height leeward slope across all pairs.
        Drainage.HydroFields moderate = solveSyntheticRidge(360.0, 0.75);
        double windwardSum = 0.0;
        double leewardSum = 0.0;
        int pairs = 0;
        for (int offset = 3; offset <= 12; offset++) {
            int windwardIdx = (ridgeCol - offset) + midRow * side;
            int leewardIdx = (ridgeCol + offset) + midRow * side;
            double windward = moderate.runoffFactorNode(windwardIdx);
            double leeward = moderate.runoffFactorNode(leewardIdx);
            assertTrue(windward > 1.0,
                "Moderate ridge windward runoff must exceed 1.0 at offset -" + offset + ", got " + windward);
            assertTrue(windward > leeward,
                "Moderate ridge windward must exceed equal-height leeward at offset " + offset
                    + " (" + windward + " vs " + leeward + ")");
            windwardSum += windward;
            leewardSum += leeward;
            pairs++;
        }
        assertTrue(windwardSum / pairs > leewardSum / pairs + 0.05,
            "Mean windward runoff must beat mean leeward runoff by > 0.05");

        // 3. With OROGRAPHIC_MOISTURE = 0.0, every cell equals 1.0 bit-exact.
        Drainage.HydroFields zeroOrog = solveSyntheticRidge(600.0, 0.0);
        long oneBits = Double.doubleToLongBits(1.0);
        for (int j = 0; j < side; j++) {
            for (int i = 0; i < side; i++) {
                int c = i + j * side;
                assertEquals(1.0f, zeroOrog.runoffFactorNode(c));
                assertEquals(oneBits, Double.doubleToLongBits(
                    zeroOrog.orographicRunoffFactorAt(i * 128.0 + 37.0, j * 128.0 + 51.0)),
                    "OROGRAPHIC_MOISTURE=0 must yield 1.0 bit-exact everywhere");
            }
        }
    }

    @Test
    void syntheticClosedBasinReturnsNaNHandAndTerraceAboveRiverMatchesElevation() {
        final int side = 15;
        final double spacing = 128.0;
        final double scale = 2.0;
        final int cells = side * side;

        double[] x = new double[cells];
        double[] z = new double[cells];
        double[] raw = new double[cells];
        double[] channelWater = new double[cells];
        double[] baseFlow = new double[cells];
        double[] orogFlow = new double[cells];
        boolean[] isLake = new boolean[cells];
        int[] downstream = new int[cells];
        int[] order = new int[cells];
        Arrays.fill(channelWater, Double.NaN);
        Arrays.fill(downstream, -1);
        Arrays.fill(baseFlow, 1.0);
        Arrays.fill(orogFlow, 1.0);

        // West open valley (i = 0..7) with river along i = 1 at Z = 80, separated by a ridge at i = 7 (Z = 240)
        // from an isolated closed endorheic depression on the east side (i = 8..14) centered at (11, 7).
        for (int j = 0; j < side; j++) {
            for (int i = 0; i < side; i++) {
                int c = i + j * side;
                x[c] = i * spacing;
                z[c] = j * spacing;

                if (i == 1) {
                    // River channel flowing north (j -> j - 1) at constant Z = 80.0
                    raw[c] = 80.0;
                    channelWater[c] = 80.0;
                    downstream[c] = j == 0 ? -1 : (1 + (j - 1) * side);
                } else if (i == 0) {
                    raw[c] = 95.0;
                    downstream[c] = 1 + j * side;
                } else if (i <= 6) {
                    raw[c] = 80.0 + (i - 1) * 16.0;
                    downstream[c] = (i - 1) + j * side;
                } else if (i == 7) {
                    // Intervening ridge divide at Z = 240 draining west
                    raw[c] = 240.0;
                    downstream[c] = 6 + j * side;
                } else {
                    // East isolated closed basin draining inward to sink (11, 7) with NO channel receiver
                    int sinkI = 11;
                    int sinkJ = 7;
                    int dist = Math.max(Math.abs(i - sinkI), Math.abs(j - sinkJ));
                    raw[c] = 100.0 + dist * 14.0;
                    if (i == sinkI && j == sinkJ) {
                        downstream[c] = -1;
                    } else {
                        int nextI = i + Integer.compare(sinkI, i);
                        int nextJ = j + Integer.compare(sinkJ, j);
                        downstream[c] = nextI + nextJ * side;
                    }
                }
            }
        }

        // 1. Adjacent terrace at (2, 6): elevation 94.0 draining directly into river (1, 6) at Z = 80.0.
        //    Divert (3, 6) north to (2, 5) so (2, 6) is a true 1-cell terrace bench.
        int riverAtTerrace = 1 + 6 * side;
        int terrace = 2 + 6 * side;
        raw[terrace] = 94.0;
        downstream[terrace] = riverAtTerrace;
        downstream[3 + 6 * side] = 2 + 5 * side;

        // 2. Concave convergent foot-slope at (2, 10): elevation 84.0 receiving 12 upstream hillslope cells.
        int footSlope = 2 + 10 * side;
        raw[footSlope] = 84.0;
        downstream[footSlope] = 1 + 10 * side;
        for (int j = 9; j <= 11; j++) {
            for (int i = 3; i <= 6; i++) {
                int c = i + j * side;
                raw[c] = 90.0 + (i - 3) * 14.0;
                downstream[c] = (i == 3) ? footSlope : ((i - 1) + j * side);
            }
        }

        // 3. Lake cells in the open basin at (4, 2) and (4, 3).
        int lakeA = 4 + 2 * side;
        int lakeB = 4 + 3 * side;
        isLake[lakeA] = true;
        isLake[lakeB] = true;

        int visited = buildTopologicalOrder(downstream, order);
        assertEquals(cells, visited, "All open-basin and closed-basin cells must appear in topological order");

        Drainage.HydroFields fields = Drainage.computeHydroFields(side, spacing, scale,
            x, z, raw, downstream, order, visited, channelWater, isLake, orogFlow, baseFlow);

        // Closed basin cells must all return NaN HAND and never steal the river across the i=7 ridge.
        for (int j = 0; j < side; j++) {
            for (int i = 8; i < side; i++) {
                int c = i + j * side;
                assertEquals(-1, fields.receiverNode(c),
                    "Closed basin cell (" + i + "," + j + ") must have receiver == -1");
                assertTrue(Float.isNaN(fields.handNode(c)),
                    "Closed basin node HAND must be NaN at (" + i + "," + j + ")");
                assertTrue(Double.isNaN(fields.handAt(x[c], z[c], raw[c])),
                    "Closed basin spatial HAND must be NaN at (" + i + "," + j + ")");
            }
        }
        // Query just on the closed-basin side of the ridge divide: still NaN, never steals river across ridge.
        assertTrue(Double.isNaN(fields.handAt(8 * spacing - 20.0, 6 * spacing, 156.0)),
            "Query on closed-basin side of ridge must not steal river HAND across divide");

        // River channel has HAND == 0.0; adjacent terrace at Z=94 above Z=80 river has HAND == 14.0.
        assertEquals(0.0, fields.handAt(x[riverAtTerrace], z[riverAtTerrace], 80.0), 1e-4);
        assertEquals(14.0, fields.handNode(terrace), 1e-4);
        assertEquals(14.0, fields.handAt(x[terrace], z[terrace], 94.0), 1e-4);
        assertEquals(14.0, fields.handAt(x[terrace] + 24.0, z[terrace] + 18.0, 94.0), 1e-4);

        // Terrace TWI must be significantly lower than concave convergent foot-slope TWI.
        double terraceTwi = fields.twiAt(x[terrace], z[terrace]);
        double footSlopeTwi = fields.twiAt(x[footSlope], z[footSlope]);
        assertTrue(Double.isFinite(terraceTwi) && terraceTwi >= 0.0 && terraceTwi <= 14.0);
        assertTrue(Double.isFinite(footSlopeTwi) && footSlopeTwi >= 0.0 && footSlopeTwi <= 14.0);
        assertTrue(terraceTwi < footSlopeTwi - 2.0,
            "Terrace TWI (" + terraceTwi + ") must be clearly lower than concave convergent foot-slope TWI ("
                + footSlopeTwi + ")");

        // Lake cells must return NaN TWI.
        assertTrue(Float.isNaN(fields.twiNode(lakeA)));
        assertTrue(Float.isNaN(fields.twiNode(lakeB)));
        assertTrue(Double.isNaN(fields.twiAt(x[lakeA], z[lakeA])));
        assertTrue(Double.isNaN(fields.twiAt(x[lakeB], z[lakeB])));
    }

    @Test
    void realTerrainWindwardRidgesAreSystematicallyWetterWithoutAlteringRiversOrDeadlocking() throws Exception {
        // Pin strata_thickness to LEGACY_THICKNESS (38) when toggling water_wind_traces 0 vs 1 because
        // Island.resistanceThickness intentionally falls back to 38 when water_wind_traces=0 (same as RiverTerraceAndBendTest).
        TerrainSettings base = overworldSettings().withOption(WorldOption.STRATA_THICKNESS, RockStrata.LEGACY_THICKNESS);
        TerrainSettings off = base.withOption(WorldOption.WATER_WIND_TRACES, 0)
            .withOption(WorldOption.OROGRAPHIC_MOISTURE, 0.75);
        TerrainSettings onZeroOrog = base.withOption(WorldOption.WATER_WIND_TRACES, 1)
            .withOption(WorldOption.OROGRAPHIC_MOISTURE, 0.0);
        TerrainSettings onOrog = base.withOption(WorldOption.WATER_WIND_TRACES, 1)
            .withOption(WorldOption.OROGRAPHIC_MOISTURE, 0.75);

        // 1. Verify water_wind_traces=0 contract, OROGRAPHIC_MOISTURE=0 bit-exact 1.0,
        //    and windward > leeward runoff on real mountain ridges for both CONTROL_SEED and 42L.
        for (long seed : TEST_SEEDS) {
            TerrainEngine offEngine = new TerrainEngine(seed, off);
            TerrainEngine zeroOrogEngine = new TerrainEngine(seed, onZeroOrog);
            TerrainEngine orogEngine = new TerrainEngine(seed, onOrog);
            double scale = onOrog.effectiveScale();

            // OFF contract check
            for (int z = -2048; z <= 2048; z += 512) {
                for (int x = -2048; x <= 2048; x += 512) {
                    assertTrue(Double.isNaN(offEngine.handAt(x, z)), "water_wind_traces=0 must return NaN HAND");
                    assertTrue(Double.isNaN(offEngine.twiAt(x, z)), "water_wind_traces=0 must return NaN TWI");
                    assertEquals(Double.doubleToLongBits(1.0),
                        Double.doubleToLongBits(offEngine.orographicRunoffFactorAt(x, z)),
                        "water_wind_traces=0 must return 1.0 runoff factor");
                    assertEquals(0.0, offEngine.wetlandSoilCueAt(x, z),
                        "water_wind_traces=0 must return 0.0 wetlandSoilCueAt");
                }
            }

            // OROGRAPHIC_MOISTURE=0 gives 1.0 everywhere, plus valid HAND/TWI/wetlandSoilCue bounds.
            int finiteHandCount = 0;
            int finiteTwiCount = 0;
            for (int z = -4096; z <= 2048; z += 512) {
                for (int x = -4096; x <= 4096; x += 512) {
                    assertEquals(Double.doubleToLongBits(1.0),
                        Double.doubleToLongBits(zeroOrogEngine.orographicRunoffFactorAt(x, z)),
                        "OROGRAPHIC_MOISTURE=0 must yield 1.0 bit-exact everywhere at (" + x + "," + z + ")");
                    TerrainEngine.Column col = zeroOrogEngine.sample(x, z);
                    double hand = zeroOrogEngine.handAt(x, z);
                    double twi = zeroOrogEngine.twiAt(x, z);
                    double cue = zeroOrogEngine.wetlandSoilCueAt(x, z);
                    assertTrue(Double.isFinite(cue) && cue >= 0.0 && cue <= 1.0);
                    if ((col.seaWater() && col.riverInfluence() == 0.0 && col.lakeInfluence() == 0.0)
                            || (col.lake() && col.lakeInfluence() >= 0.5)) {
                        assertTrue(Double.isNaN(twi), "Sea/lake column must have NaN TWI at (" + x + "," + z + ")");
                        assertEquals(0.0, cue, "Sea/lake column must have 0.0 wetland cue");
                    } else if (!col.seaWater() && !col.lake()) {
                        if (Double.isFinite(hand)) {
                            assertTrue(hand >= 0.0);
                            finiteHandCount++;
                        }
                        if (Double.isFinite(twi)) {
                            assertTrue(twi >= 0.0 && twi <= 14.0);
                            finiteTwiCount++;
                        }
                    }
                }
            }
            assertTrue(finiteHandCount > 20 && finiteTwiCount > 20,
                "Expected dry land samples with finite HAND/TWI on seed " + seed);

            // Real mountain ridge windward vs leeward comparison across home island cell (0, 0).
            double windwardSum = 0.0;
            double leewardSum = 0.0;
            int windwardCount = 0;
            int leewardCount = 0;
            for (int z = -13600; z <= 3200; z += 384) {
                for (int x = -6400; x <= 11200; x += 384) {
                    double uplift = orogEngine.mountainUpliftAt(x, z);
                    if (uplift < 40.0) continue;
                    TerrainEngine.Column col = orogEngine.sample(x, z);
                    if (col.height() <= TerrainEngine.SEA_LEVEL + 80 || col.waterLevel() != TerrainEngine.NO_WATER) {
                        continue;
                    }
                    double sx = toSampleX(x, scale);
                    double sz = toSampleZ(z, scale);
                    double wx = RegionalClimate.windDirX(seed, sx, sz);
                    double wz = RegionalClimate.windDirZ(seed, sx, sz);
                    int hCurr = col.height();
                    int hUp512 = orogEngine.sample(x - (int) Math.round(wx * 512), z - (int) Math.round(wz * 512)).height();
                    int hUp1024 = orogEngine.sample(x - (int) Math.round(wx * 1024), z - (int) Math.round(wz * 1024)).height();
                    int hDown512 = orogEngine.sample(x + (int) Math.round(wx * 512), z + (int) Math.round(wz * 512)).height();

                    double runoff = orogEngine.orographicRunoffFactorAt(x, z);
                    assertTrue(runoff >= 0.8 - 1e-6 && runoff <= 1.2 + 1e-6,
                        "Orographic runoff factor out of [0.8, 1.2]: " + runoff);

                    if (hDown512 > hCurr + 25 && hCurr > hUp512 + 25 && hCurr >= hUp1024) {
                        windwardSum += runoff;
                        windwardCount++;
                    } else if (Math.max(hUp512, hUp1024) > hCurr + 120 && hCurr > hDown512 + 15) {
                        leewardSum += runoff;
                        leewardCount++;
                    }
                }
            }
            assertTrue(windwardCount >= 8 && leewardCount >= 8,
                "Expected >= 8 windward and >= 8 leeward mountain flank samples on seed " + seed
                    + " (got windward=" + windwardCount + ", leeward=" + leewardCount + ")");
            double meanWindward = windwardSum / windwardCount;
            double meanLeeward = leewardSum / leewardCount;
            assertTrue(meanWindward > 1.0,
                "Mean windward mountain runoff must exceed 1.0 on seed " + seed + ", got " + meanWindward);
            assertTrue(meanWindward > meanLeeward + 0.02,
                "Windward flanks must have systematically higher runoff than leeward flanks on seed " + seed
                    + " (windward=" + meanWindward + ", leeward=" + meanLeeward + ")");
        }

        // 2. Verify river water levels and lake levels on CONTROL_SEED control regions (R1/R2/R3 + lake)
        //    stay 100% identical with zero new water leaks.
        TerrainEngine offControl = new TerrainEngine(CONTROL_SEED, off);
        TerrainEngine onControl = new TerrainEngine(CONTROL_SEED, onOrog);
        int riverChecked = 0;
        int lakeChecked = 0;

        // R2 floodplain neighborhood
        for (int dz = -64; dz <= 64; dz += 4) {
            for (int dx = -64; dx <= 64; dx += 4) {
                int x = R2_X + dx;
                int z = R2_Z + dz;
                int[] counts = assertWaterIdentical(offControl, onControl, x, z);
                riverChecked += counts[0];
                lakeChecked += counts[1];
            }
        }
        // Known lake control region
        for (int dz = -48; dz <= 48; dz += 8) {
            for (int dx = -48; dx <= 48; dx += 8) {
                int x = LAKE_CTRL_X + dx;
                int z = LAKE_CTRL_Z + dz;
                int[] counts = assertWaterIdentical(offControl, onControl, x, z);
                riverChecked += counts[0];
                lakeChecked += counts[1];
            }
        }
        // Broad home-island control grid (covering R1, R2, R3 regions)
        for (int z = -3200; z <= 3200; z += 128) {
            for (int x = -3200; x <= 3200; x += 128) {
                int[] counts = assertWaterIdentical(offControl, onControl, x, z);
                riverChecked += counts[0];
                lakeChecked += counts[1];
            }
        }
        assertTrue(riverChecked > 0, "Expected river columns on CONTROL_SEED control regions");
        assertTrue(lakeChecked > 0, "Expected lake columns on CONTROL_SEED control regions");

        // 3. Multi-threaded parallel stress test across 4 threads & 9 neighboring island cells:
        //    zero deadlocks and bit-identical results across all threads.
        TerrainEngine parallelEngine = new TerrainEngine(CONTROL_SEED, onOrog);
        TerrainEngine referenceEngine = new TerrainEngine(CONTROL_SEED, onOrog);
        double scale = onOrog.effectiveScale();

        int[][] probes = new int[36][2];
        int pIdx = 0;
        for (int cz = -1; cz <= 1; cz++) {
            for (int cx = -1; cx <= 1; cx++) {
                double baseSx = (cx + 0.5) * Island.SIZE;
                double baseSz = (cz + 0.5) * Island.SIZE;
                for (int offIdx = 0; offIdx < 4; offIdx++) {
                    double sx = baseSx + (offIdx - 1.5) * 420.0;
                    double sz = baseSz + (offIdx - 1.5) * 360.0;
                    probes[pIdx][0] = toBlockX(sx, scale);
                    probes[pIdx][1] = toBlockZ(sz, scale);
                    pIdx++;
                }
            }
        }

        record ProbeSnapshot(TerrainEngine.Column column, double hand, double twi, double runoff, double cue) {}

        ProbeSnapshot[] expected = new ProbeSnapshot[probes.length];
        for (int i = 0; i < probes.length; i++) {
            int px = probes[i][0];
            int pz = probes[i][1];
            expected[i] = new ProbeSnapshot(
                referenceEngine.sample(px, pz),
                referenceEngine.handAt(px, pz),
                referenceEngine.twiAt(px, pz),
                referenceEngine.orographicRunoffFactorAt(px, pz),
                referenceEngine.wetlandSoilCueAt(px, pz));
        }

        int threads = 4;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            CountDownLatch start = new CountDownLatch(1);
            List<Future<ProbeSnapshot[]>> futures = new ArrayList<>(threads);
            for (int t = 0; t < threads; t++) {
                final int shift = t * 7;
                futures.add(pool.submit(() -> {
                    start.await();
                    ProbeSnapshot[] out = new ProbeSnapshot[probes.length];
                    for (int i = 0; i < probes.length; i++) {
                        int k = (i + shift) % probes.length;
                        int px = probes[k][0];
                        int pz = probes[k][1];
                        // Interleave hydro queries and sample() in different orders across threads.
                        if ((shift & 1) == 0) {
                            double hand = parallelEngine.handAt(px, pz);
                            double twi = parallelEngine.twiAt(px, pz);
                            double runoff = parallelEngine.orographicRunoffFactorAt(px, pz);
                            double cue = parallelEngine.wetlandSoilCueAt(px, pz);
                            TerrainEngine.Column col = parallelEngine.sample(px, pz);
                            out[k] = new ProbeSnapshot(col, hand, twi, runoff, cue);
                        } else {
                            TerrainEngine.Column col = parallelEngine.sample(px, pz);
                            double runoff = parallelEngine.orographicRunoffFactorAt(px, pz);
                            double cue = parallelEngine.wetlandSoilCueAt(px, pz);
                            double hand = parallelEngine.handAt(px, pz);
                            double twi = parallelEngine.twiAt(px, pz);
                            out[k] = new ProbeSnapshot(col, hand, twi, runoff, cue);
                        }
                    }
                    return out;
                }));
            }
            start.countDown();

            for (int t = 0; t < threads; t++) {
                ProbeSnapshot[] actual = futures.get(t).get(30, TimeUnit.SECONDS);
                for (int i = 0; i < probes.length; i++) {
                    assertEquals(expected[i].column(), actual[i].column(),
                        "Thread " + t + " Column mismatch at probe " + i);
                    assertEquals(Double.doubleToLongBits(expected[i].hand()),
                        Double.doubleToLongBits(actual[i].hand()),
                        "Thread " + t + " HAND mismatch at probe " + i);
                    assertEquals(Double.doubleToLongBits(expected[i].twi()),
                        Double.doubleToLongBits(actual[i].twi()),
                        "Thread " + t + " TWI mismatch at probe " + i);
                    assertEquals(Double.doubleToLongBits(expected[i].runoff()),
                        Double.doubleToLongBits(actual[i].runoff()),
                        "Thread " + t + " runoff factor mismatch at probe " + i);
                    assertEquals(Double.doubleToLongBits(expected[i].cue()),
                        Double.doubleToLongBits(actual[i].cue()),
                        "Thread " + t + " wetland cue mismatch at probe " + i);
                }
            }
        } finally {
            pool.shutdownNow();
            assertTrue(pool.awaitTermination(5, TimeUnit.SECONDS));
        }
    }

    private static int[] assertWaterIdentical(TerrainEngine off, TerrainEngine on, int x, int z) {
        TerrainEngine.Column c0 = off.sample(x, z);
        TerrainEngine.Column c1 = on.sample(x, z);
        int rivers = 0;
        int lakes = 0;
        if (c0.river() || c1.river()) {
            rivers = 1;
            assertEquals(c0.river(), c1.river(), "River mask changed at (" + x + "," + z + ")");
            assertEquals(c0.waterLevel(), c1.waterLevel(), "River water level changed at (" + x + "," + z + ")");
            assertEquals(c0.height(), c1.height(), "Riverbed height changed at (" + x + "," + z + ")");
        } else if (c0.lake() || c1.lake() || c0.waterLevel() != TerrainEngine.NO_WATER
                || c1.waterLevel() != TerrainEngine.NO_WATER) {
            if (c0.lake() || c1.lake()) {
                lakes = 1;
                if (c1.lake() && c1.lakeInfluence() >= 0.5) {
                    assertTrue(Double.isNaN(on.twiAt(x, z)), "Lake column must return NaN TWI at (" + x + "," + z + ")");
                    assertEquals(0.0, on.wetlandSoilCueAt(x, z), "Lake column must return 0.0 wetland cue");
                }
            }
            assertEquals(c0.lake(), c1.lake(), "Lake mask changed at (" + x + "," + z + ")");
            assertEquals(c0.waterLevel(), c1.waterLevel(), "Lake/sea water level changed at (" + x + "," + z + ")");
            assertEquals(c0.height(), c1.height(), "Submerged bed changed at (" + x + "," + z + ")");
        }
        return new int[]{rivers, lakes};
    }
}
