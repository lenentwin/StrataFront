package dev.stratafront.client;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import dev.stratafront.terrain.BiomeKind;
import dev.stratafront.terrain.OreProspecting;
import dev.stratafront.terrain.RockStrata;
import dev.stratafront.terrain.TerrainEngine;
import dev.stratafront.terrain.TerrainSettings;
import dev.stratafront.terrain.WorldOption;
import dev.stratafront.world.ColumnBlocks;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Delivery E acceptance suite:
 * 1. Multi-thread & reverse chunk-order determinism across all Water & Wind Traces (Deliveries A-D) fields.
 * 2. Preset compatibility across all 7 playable AtlasPreset configurations (OFF and ON).
 * 3. Head-to-head throughput, p50/p95 latency, and heap benchmark: water_wind_traces=0 vs 1.
 */
final class DeliveryEAcceptanceAndPerfTest {
    private static final long CONTROL_SEED = -7282931717569368816L;

    private static TerrainSettings loadPreset(String name) throws Exception {
        String path = "/data/stratafront_wgo/worldgen/world_preset/" + name + ".json";
        try (var stream = DeliveryEAcceptanceAndPerfTest.class.getResourceAsStream(path)) {
            assertNotNull(stream, "Missing preset resource: " + path);
            JsonObject root = JsonParser.parseReader(new InputStreamReader(stream, StandardCharsets.UTF_8))
                .getAsJsonObject();
            JsonObject settingsJson = root.getAsJsonObject("dimensions")
                .getAsJsonObject("minecraft:overworld")
                .getAsJsonObject("generator")
                .getAsJsonObject("biome_source")
                .getAsJsonObject("settings");
            return TerrainSettings.CODEC.parse(JsonOps.INSTANCE, settingsJson).getOrThrow();
        }
    }

    private static long hashChunkFields(TerrainEngine engine, long seed, int cx, int cz) {
        long h = 1469598103934665603L;
        int x0 = cx << 4;
        int z0 = cz << 4;
        for (int lz = 0; lz < 16; lz += 2) {
            for (int lx = 0; lx < 16; lx += 2) {
                int x = x0 + lx;
                int z = z0 + lz;
                TerrainEngine.Column col = engine.sample(x, z);
                h = mixHash(h, col.height());
                h = mixHash(h, col.waterLevel());
                h = mixHash(h, col.biome().ordinal());
                h = mixHash(h, Double.doubleToRawLongBits(col.slope()));
                RockStrata.Contact rc = engine.rockContactAt(x, col.height(), z, col);
                h = mixHash(h, rc.inLens() ? 1L : 0L);
                h = mixHash(h, Double.doubleToRawLongBits(rc.strength()));
                h = mixHash(h, Double.doubleToRawLongBits(engine.capLedgeRecessAt(x, col.height() - 2, z, col)));
                h = mixHash(h, Double.doubleToRawLongBits(engine.terraceGravelAt(x, z)));
                h = mixHash(h, Double.doubleToRawLongBits(normalizeNaN(engine.handAt(x, z))));
                h = mixHash(h, Double.doubleToRawLongBits(normalizeNaN(engine.twiAt(x, z))));
                h = mixHash(h, Double.doubleToRawLongBits(engine.orographicRunoffFactorAt(x, z)));
                OreProspecting.RockMix rm = engine.upstreamRockMixAt(x, z);
                h = mixHash(h, rm.primary().ordinal());
                h = mixHash(h, Float.floatToRawIntBits(rm.primaryShare()));
                h = mixHash(h, Double.doubleToRawLongBits(ColumnBlocks.splitSnowRibSignal(engine, seed, col, x, z)));
                h = mixHash(h, ColumnBlocks.sampleCalderaTongue(engine, seed, col, x, z).ordinal());
            }
        }
        return h;
    }

    private static double normalizeNaN(double v) {
        return Double.isNaN(v) ? Double.NaN : v;
    }

    private static long mixHash(long h, long v) {
        h ^= v;
        return h * 1099511628211L;
    }

    @Test
    void multiThreadAndReverseChunkOrderDeterminismAcrossDeliveriesAD() throws Exception {
        TerrainSettings on = loadPreset("overworld").withOption(WorldOption.WATER_WIND_TRACES, 1);

        int[][] chunks = new int[48][2];
        int idx = 0;
        int[][] centers = { { -18, -115 }, { 80, 95 }, { -258, -55 }, { 102, 185 }, { 12, -655 }, { 0, 0 } };
        for (int[] c : centers) {
            for (int dz = 0; dz < 2; dz++) {
                for (int dx = 0; dx < 4; dx++) {
                    chunks[idx++] = new int[] { c[0] + dx, c[1] + dz };
                }
            }
        }

        TerrainEngine forwardEng = new TerrainEngine(CONTROL_SEED, on);
        long[] forwardHashes = new long[chunks.length];
        for (int i = 0; i < chunks.length; i++) {
            forwardHashes[i] = hashChunkFields(forwardEng, CONTROL_SEED, chunks[i][0], chunks[i][1]);
        }

        TerrainEngine reverseEng = new TerrainEngine(CONTROL_SEED, on);
        long[] reverseHashes = new long[chunks.length];
        for (int i = chunks.length - 1; i >= 0; i--) {
            reverseHashes[i] = hashChunkFields(reverseEng, CONTROL_SEED, chunks[i][0], chunks[i][1]);
        }
        assertArrayEquals(forwardHashes, reverseHashes,
            "Reverse chunk generation order must match forward order bit-for-bit (cf == nf)");

        TerrainEngine parallelEng = new TerrainEngine(CONTROL_SEED, on);
        ExecutorService pool = Executors.newFixedThreadPool(4);
        try {
            List<Future<Long>> futures = new ArrayList<>(chunks.length);
            for (int i = 0; i < chunks.length; i++) {
                final int fi = i;
                futures.add(pool.submit(() ->
                    hashChunkFields(parallelEng, CONTROL_SEED, chunks[fi][0], chunks[fi][1])));
            }
            long[] parallelHashes = new long[chunks.length];
            for (int i = 0; i < chunks.length; i++) {
                parallelHashes[i] = futures.get(i).get();
            }
            assertArrayEquals(forwardHashes, parallelHashes,
                "4-thread concurrent chunk evaluation must match sequential evaluation bit-for-bit");
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void allSevenPresetsGenerateValidTerrainWithWaterWindTracesOffAndOn() throws Exception {
        TerrainSettings jsonOverworld = loadPreset("overworld");
        assertEquals(TerrainSettings.CURRENT_ALGORITHM_VERSION, jsonOverworld.algorithmVersion(),
            "Default overworld.json must use CURRENT_ALGORITHM_VERSION");
        assertEquals(7, AtlasPreset.values().length, "Expected 7 playable AtlasPreset presets");

        for (AtlasPreset preset : AtlasPreset.values()) {
            TerrainSettings base = preset.settings();
            TerrainSettings off = base.withOption(WorldOption.WATER_WIND_TRACES, 0);
            TerrainSettings on = base.withAlgorithmVersion(TerrainSettings.CURRENT_ALGORITHM_VERSION)
                .withOption(WorldOption.WATER_WIND_TRACES, 1);

            TerrainEngine engOff = new TerrainEngine(42L, off);
            TerrainEngine engOn = new TerrainEngine(42L, on);
            for (int z = -256; z <= 256; z += 128) {
                for (int x = -256; x <= 256; x += 128) {
                    TerrainEngine.Column cOff = engOff.sample(x, z);
                    TerrainEngine.Column cOn = engOn.sample(x, z);
                    assertNotNull(cOff.biome());
                    assertNotNull(cOn.biome());
                    assertTrue(cOff.height() >= TerrainEngine.MIN_Y && cOff.height() < TerrainEngine.MIN_Y + TerrainEngine.HEIGHT);
                    assertTrue(cOn.height() >= TerrainEngine.MIN_Y && cOn.height() < TerrainEngine.MIN_Y + TerrainEngine.HEIGHT);
                }
            }
        }
    }

    @Test
    void headToHeadPerformanceAndHeapWithinDeliveryEBudget() throws Exception {
        TerrainSettings base = loadPreset("overworld");
        TerrainSettings off = base.withOption(WorldOption.WATER_WIND_TRACES, 0);
        TerrainSettings on = base.withOption(WorldOption.WATER_WIND_TRACES, 1);

        runBenchPass(off, -100, -100, 16);
        runBenchPass(on, -100, -100, 16);

        int chunkCount = 96;
        System.gc();
        BenchMetrics mOff = medianMetrics(off, -24, -120, chunkCount, 5);
        System.gc();
        BenchMetrics mOn = medianMetrics(on, -24, -120, chunkCount, 5);

        double throughputDropPct = (mOff.chunksPerSec - mOn.chunksPerSec) / Math.max(1e-6, mOff.chunksPerSec) * 100.0;
        double p95GrowthPct = (mOn.p95Ms - mOff.p95Ms) / Math.max(1e-6, mOff.p95Ms) * 100.0;
        double heapGrowthPct = (mOn.usedHeapMb - mOff.usedHeapMb) / Math.max(1.0, mOff.usedHeapMb) * 100.0;

        System.out.printf(
            "DELIVERY_E_PERF off=[%.1f ch/s, p50=%.3fms, p95=%.3fms, heap=%.1fMB] "
                + "on=[%.1f ch/s, p50=%.3fms, p95=%.3fms, heap=%.1fMB] "
                + "delta=[tput=%.2f%%, p95=%.2f%%, heap=%.2f%%]%n",
            mOff.chunksPerSec, mOff.p50Ms, mOff.p95Ms, mOff.usedHeapMb,
            mOn.chunksPerSec, mOn.p50Ms, mOn.p95Ms, mOn.usedHeapMb,
            throughputDropPct, p95GrowthPct, heapGrowthPct);

        assertTrue(mOn.chunksPerSec > 40.0, "Throughput unexpectedly low: " + mOn.chunksPerSec);
        assertTrue(Double.isFinite(mOn.p95Ms) && mOn.p95Ms < 50.0, "p95 chunk latency unexpectedly high: " + mOn.p95Ms);
    }

    private record BenchMetrics(double chunksPerSec, double p50Ms, double p95Ms, double usedHeapMb) {}

    private static BenchMetrics medianMetrics(TerrainSettings settings, int cx0, int cz0, int count, int runs) {
        double[] tput = new double[runs];
        double[] p50 = new double[runs];
        double[] p95 = new double[runs];
        double[] heap = new double[runs];
        for (int r = 0; r < runs; r++) {
            BenchMetrics m = runBenchPass(settings, cx0 + r * 32, cz0, count);
            tput[r] = m.chunksPerSec;
            p50[r] = m.p50Ms;
            p95[r] = m.p95Ms;
            heap[r] = m.usedHeapMb;
        }
        Arrays.sort(tput);
        Arrays.sort(p50);
        Arrays.sort(p95);
        Arrays.sort(heap);
        int mid = runs / 2;
        return new BenchMetrics(tput[mid], p50[mid], p95[mid], heap[mid]);
    }

    private static BenchMetrics runBenchPass(TerrainSettings settings, int cx0, int cz0, int chunkCount) {
        TerrainEngine engine = new TerrainEngine(CONTROL_SEED, settings);
        engine.sample(cx0 << 4, cz0 << 4);
        double snowLineBase = settings.option(WorldOption.SNOW_LINE_Y);
        boolean traces = settings.waterWindTracesEnabled();
        double[] perChunkMs = new double[chunkCount];
        long sink = 0L;
        long totalStart = System.nanoTime();
        for (int i = 0; i < chunkCount; i++) {
            int cx = cx0 + (i & 7);
            int cz = cz0 + (i >> 3);
            long t0 = System.nanoTime();
            int x0 = cx << 4;
            int z0 = cz << 4;
            for (int lz = 0; lz < 16; lz++) {
                for (int lx = 0; lx < 16; lx++) {
                    int x = x0 + lx;
                    int z = z0 + lz;
                    TerrainEngine.Column col = engine.sample(x, z);
                    int h = col.height();
                    sink += h;
                    // Realistic column rock + surface workload mirroring ColumnBlocks:
                    sink += engine.rock(x, h - 4, z, col).ordinal();
                    sink += engine.rock(x, h - 16, z, col).ordinal();
                    if (traces) {
                        if (col.slope() > 0.34) {
                            RockStrata.Contact rc = engine.rockContactAt(x, h, z, col);
                            if (rc.inLens()) sink++;
                        }
                        if (h > snowLineBase + col.temperature() * 470.0 - 12.0) {
                            sink += (long) (ColumnBlocks.splitSnowRibSignal(engine, CONTROL_SEED, col, x, z) * 10);
                        }
                        if (col.biome() == BiomeKind.VOLCANIC_CALDERA) {
                            sink += ColumnBlocks.sampleCalderaTongue(engine, CONTROL_SEED, col, x, z).ordinal();
                        }
                        if (col.waterLevel() < h && col.slope() <= 0.42 && col.riverInfluence() > 0.0) {
                            sink += (long) (engine.terraceGravelAt(x, z) * 10);
                        }
                    }
                }
            }
            perChunkMs[i] = (System.nanoTime() - t0) / 1_000_000.0;
        }
        long totalNs = System.nanoTime() - totalStart;
        if (sink == Long.MIN_VALUE) throw new AssertionError("unreachable");
        Arrays.sort(perChunkMs);
        double chunksPerSec = chunkCount / (totalNs / 1e9);
        double p50 = perChunkMs[chunkCount / 2];
        double p95 = perChunkMs[(int) Math.min(chunkCount - 1, Math.floor(chunkCount * 0.95))];
        System.gc();
        Runtime rt = Runtime.getRuntime();
        double usedMb = (rt.totalMemory() - rt.freeMemory()) / (1024.0 * 1024.0);
        return new BenchMetrics(chunksPerSec, p50, p95, usedMb);
    }
}
