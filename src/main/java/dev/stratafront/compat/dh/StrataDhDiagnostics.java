package dev.stratafront.compat.dh;

import java.util.Arrays;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicLongArray;

/**
 * Toggleable, thread-safe diagnostics counters and p95 latency ring buffer for the Distant Horizons
 * surface adapter. Never records or emits world seeds.
 */
public final class StrataDhDiagnostics {
    private static final int LATENCY_RING = 512;

    public static final boolean VERBOSE_LOG = Boolean.getBoolean("stratafront.dh.debug");

    private final AtomicLong registrations = new AtomicLong();
    private final AtomicLong skippedNonStrata = new AtomicLong();
    private final AtomicLong skippedChunksOnly = new AtomicLong();
    private final AtomicLong skippedDisabled = new AtomicLong();
    private final AtomicLong rejectedHeight = new AtomicLong();
    private final AtomicLong rejectedOccupied = new AtomicLong();
    private final AtomicLong generateLodEntries = new AtomicLong();
    private final AtomicLong surfaceQueries = new AtomicLong();
    private final AtomicLong tilesFilled = new AtomicLong();
    private final AtomicLong tilesCancelled = new AtomicLong();
    private final AtomicLong tileErrors = new AtomicLong();
    private final AtomicLong unloads = new AtomicLong();
    private final AtomicLong treesPlaced = new AtomicLong();
    private final AtomicLong structuresPlaced = new AtomicLong();
    private final AtomicInteger firstRequestLogs = new AtomicInteger();

    private final AtomicLongArray tileNanos = new AtomicLongArray(LATENCY_RING);
    private final AtomicInteger latencyCursor = new AtomicInteger();
    private final AtomicInteger latencyCount = new AtomicInteger();

    public void recordRegistration() { registrations.incrementAndGet(); }
    public void recordSkippedNonStrata() { skippedNonStrata.incrementAndGet(); }
    public void recordSkippedChunksOnly() { skippedChunksOnly.incrementAndGet(); }
    public void recordSkippedDisabled() { skippedDisabled.incrementAndGet(); }
    public void recordRejectedHeight() { rejectedHeight.incrementAndGet(); }
    public void recordRejectedOccupied() { rejectedOccupied.incrementAndGet(); }
    public void recordGenerateLodEntry() { generateLodEntries.incrementAndGet(); }
    public void addSurfaceQueries(long count) { surfaceQueries.addAndGet(count); }
    public void recordTileFilled(long elapsedNanos) {
        tilesFilled.incrementAndGet();
        int idx = Math.floorMod(latencyCursor.getAndIncrement(), LATENCY_RING);
        tileNanos.set(idx, elapsedNanos);
        latencyCount.updateAndGet(c -> Math.min(LATENCY_RING, c + 1));
    }
    public void recordTileCancelled() { tilesCancelled.incrementAndGet(); }
    public void recordTileError() { tileErrors.incrementAndGet(); }
    public void recordUnload() { unloads.incrementAndGet(); }
    public void addTreesPlaced(long count) { if (count > 0) treesPlaced.addAndGet(count); }
    public void addStructuresPlaced(long count) { if (count > 0) structuresPlaced.addAndGet(count); }
    public boolean shouldLogInitialRequest() { return firstRequestLogs.getAndIncrement() < 5; }

    public long registrations() { return registrations.get(); }
    public long skippedNonStrata() { return skippedNonStrata.get(); }
    public long skippedChunksOnly() { return skippedChunksOnly.get(); }
    public long skippedDisabled() { return skippedDisabled.get(); }
    public long rejectedHeight() { return rejectedHeight.get(); }
    public long rejectedOccupied() { return rejectedOccupied.get(); }
    public long generateLodEntries() { return generateLodEntries.get(); }
    public long surfaceQueries() { return surfaceQueries.get(); }
    public long tilesFilled() { return tilesFilled.get(); }
    public long tilesCancelled() { return tilesCancelled.get(); }
    public long tileErrors() { return tileErrors.get(); }
    public long unloads() { return unloads.get(); }
    public long treesPlaced() { return treesPlaced.get(); }
    public long structuresPlaced() { return structuresPlaced.get(); }

    public double p95TileMillis() {
        int n = latencyCount.get();
        if (n <= 0) return 0.0;
        long[] copy = new long[n];
        for (int i = 0; i < n; i++) {
            copy[i] = tileNanos.get(i);
        }
        Arrays.sort(copy);
        int p95Idx = Math.min(n - 1, (int) Math.ceil(n * 0.95) - 1);
        return copy[p95Idx] / 1_000_000.0;
    }

    public String summary() {
        return "reg=" + registrations()
            + " entries=" + generateLodEntries()
            + " tilesFilled=" + tilesFilled()
            + " surfaceQueries=" + surfaceQueries()
            + " cancelled=" + tilesCancelled()
            + " errors=" + tileErrors()
            + " rejectedHeight=" + rejectedHeight()
            + " rejectedOccupied=" + rejectedOccupied()
            + " skippedChunksOnly=" + skippedChunksOnly()
            + " skippedDisabled=" + skippedDisabled()
            + " unloads=" + unloads()
            + " trees=" + treesPlaced()
            + " structs=" + structuresPlaced()
            + String.format(java.util.Locale.ROOT, " p95TileMs=%.2f", p95TileMillis());
    }

    public void resetForTest() {
        registrations.set(0);
        skippedNonStrata.set(0);
        skippedChunksOnly.set(0);
        skippedDisabled.set(0);
        rejectedHeight.set(0);
        rejectedOccupied.set(0);
        generateLodEntries.set(0);
        surfaceQueries.set(0);
        tilesFilled.set(0);
        tilesCancelled.set(0);
        tileErrors.set(0);
        unloads.set(0);
        treesPlaced.set(0);
        structuresPlaced.set(0);
        firstRequestLogs.set(0);
        latencyCursor.set(0);
        latencyCount.set(0);
    }
}
