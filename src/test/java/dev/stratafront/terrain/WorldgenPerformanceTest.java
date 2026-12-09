package dev.stratafront.terrain;

import java.util.Arrays;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class WorldgenPerformanceTest {
    @Test
    void preparedChunkCavesMatchPerColumnSamplingExactly() {
        TerrainEngine engine = new TerrainEngine(20260405L, TerrainSettings.defaults());
        for (int cz = 0; cz < 8; cz++) {
            for (int cx = 0; cx < 8; cx++) {
                int x0 = cx * 16;
                int z0 = cz * 16;
                var prepared = engine.caves().prepareChunk(x0 - 1, z0 - 1, x0 + 16, z0 + 16);
                for (int z = 0; z < 16; z += 2) {
                    for (int x = 0; x < 16; x += 2) {
                        int wx = x0 + x;
                        int wz = z0 + z;
                        TerrainEngine.Column col = engine.sample(wx, wz);
                        TectonicCaveGenerator.Column direct = engine.caves().sample(wx, wz, col);
                        TectonicCaveGenerator.Column fast = engine.caves().sample(wx, wz, col, prepared);
                        assertEquals(direct.chamber(), fast.chamber(), "Chamber mismatch at " + wx + "," + wz);
                        assertEquals(direct.pillar(), fast.pillar(), "Pillar mismatch at " + wx + "," + wz);
                        assertEquals(direct.wet(), fast.wet(), "Wet mismatch at " + wx + "," + wz);
                        assertTrue(Arrays.equals(direct.faults(), fast.faults()),
                            "Fault intervals mismatch at " + wx + "," + wz);
                    }
                }
            }
        }
    }

    @Test
    void measureTerrainAndCaveChunkThroughput() {
        TerrainEngine engine = new TerrainEngine(20260405L, TerrainSettings.defaults());
        // Warmup JIT thoroughly (64 chunks)
        for (int cz = -8; cz < 0; cz++) {
            for (int cx = 0; cx < 8; cx++) {
                sampleChunk(engine, cx, cz, true);
                sampleChunk(engine, cx, cz, false);
            }
        }

        // Verify exact bit-for-bit checksum on the 8x8 reference grid (2..10, 0..8)
        long checksumDirect = 0;
        long checksumPrepared = 0;
        for (int cz = 2; cz < 10; cz++) {
            for (int cx = 0; cx < 8; cx++) {
                checksumDirect += sampleChunk(engine, cx, cz, false);
                checksumPrepared += sampleChunk(engine, cx, cz, true);
            }
        }
        assertEquals(7162169L, checksumDirect, "Direct terrain/cave output must match baseline checksum");
        assertEquals(checksumDirect, checksumPrepared, "Prepared chunk caves must match direct checksum bit-for-bit");

        // Fresh cold-column benchmark on 16x16 = 256 chunks (direct vs prepared)
        int chunksX = 16;
        int chunksZ = 16;
        int totalChunks = chunksX * chunksZ;

        TerrainEngine engineDirect = new TerrainEngine(20260405L, TerrainSettings.defaults());
        long startDirect = System.nanoTime();
        long sumA = 0;
        for (int cz = 10; cz < 10 + chunksZ; cz++) {
            for (int cx = 10; cx < 10 + chunksX; cx++) {
                sumA += sampleChunk(engineDirect, cx, cz, false);
            }
        }
        long nsDirect = System.nanoTime() - startDirect;

        TerrainEngine enginePrepared = new TerrainEngine(20260405L, TerrainSettings.defaults());
        long startPrepared = System.nanoTime();
        long sumB = 0;
        for (int cz = 10; cz < 10 + chunksZ; cz++) {
            for (int cx = 10; cx < 10 + chunksX; cx++) {
                sumB += sampleChunk(enginePrepared, cx, cz, true);
            }
        }
        long nsPrepared = System.nanoTime() - startPrepared;

        assertEquals(sumA, sumB);
        double cpsDirect = totalChunks / (nsDirect / 1e9);
        double cpsPrepared = totalChunks / (nsPrepared / 1e9);
        System.out.printf("PERF_BENCH_DIRECT   chunks=%d elapsedMs=%.1f msPerChunk=%.2f CPS=%.1f%n",
            totalChunks, nsDirect / 1e6, (nsDirect / 1e6) / totalChunks, cpsDirect);
        System.out.printf("PERF_BENCH_PREPARED chunks=%d elapsedMs=%.1f msPerChunk=%.2f CPS=%.1f speedup=%.2fx%n",
            totalChunks, nsPrepared / 1e6, (nsPrepared / 1e6) / totalChunks, cpsPrepared, (double) nsDirect / nsPrepared);
    }

    private static long sampleChunk(TerrainEngine engine, int chunkX, int chunkZ, boolean usePrepared) {
        int x0 = chunkX * 16;
        int z0 = chunkZ * 16;
        var passages = engine.entrances().aroundChunk(x0, z0);
        var prepared = usePrepared ? engine.caves().prepareChunk(x0, z0, x0 + 15, z0 + 15) : null;
        long acc = passages.size();
        for (int z = 0; z < 16; z++) {
            for (int x = 0; x < 16; x++) {
                int wx = x0 + x;
                int wz = z0 + z;
                TerrainEngine.Column col = engine.sample(wx, wz);
                TectonicCaveGenerator.Column cave = usePrepared
                    ? engine.caves().sample(wx, wz, col, prepared)
                    : engine.caves().sample(wx, wz, col);
                acc += col.height() + cave.faults().length;
                for (int y = -48; y < Math.min(col.height(), 120); y += 8) {
                    acc += cave.at(y);
                }
            }
        }
        return acc;
    }
}
