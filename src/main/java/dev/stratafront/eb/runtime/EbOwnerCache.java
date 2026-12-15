package dev.stratafront.eb.runtime;

import dev.stratafront.eb.core.EbCoords;
import dev.stratafront.eb.core.EbCoords.MacroOwner;
import dev.stratafront.eb.core.EbProfile;
import dev.stratafront.eb.runtime.EbDomainSolver.OwnerSnapshot;
import dev.stratafront.eb.science.EbTectonics;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Deadlock-free bounded macro-owner snapshot cache and single-flight dispatcher
 * per EB-S1 Architecture §5.1–5.2 and Contracts §6.
 *
 * <p>Memory budget:
 * <ul>
 *   <li>Ready snapshot cache: {@code <= 384 MiB} (LRU eviction by exact byte weight)</li>
 *   <li>Concurrent solver scratch envelopes: {@code <= 2} (semaphore-gated outside ready/inFlight locks)</li>
 * </ul>
 */
public final class EbOwnerCache {
    public static final long DEFAULT_MAX_CACHE_BYTES = 384L * 1024L * 1024L; // 384 MiB
    public static final int DEFAULT_MAX_CONCURRENT_SOLVERS = 2;

    /** Full canonical storage key per Contracts §6 (excludes thread count, cache size, logging, and projection mode). */
    public record OwnerKey(
            long worldSeed64,
            String dimensionId,
            String modelRevision,
            String rulesDigestHex,
            String numericalAbi,
            long kx,
            long kz
    ) {
        public static OwnerKey of(long worldSeed64, String dimensionId, EbProfile profile, long kx, long kz) {
            return new OwnerKey(
                worldSeed64,
                Objects.requireNonNull(dimensionId, "dimensionId"),
                EbProfile.MODEL_REVISION,
                profile.rulesDigestHex(),
                EbProfile.NUMERICAL_ABI,
                kx,
                kz
            );
        }
    }

    private final long maxCacheBytes;
    private final Semaphore solverEnvelopes;
    private final EbTectonics tectonics;
    private final EbDomainSolver domainSolver;

    private final Object readyLock = new Object();
    private final LinkedHashMap<OwnerKey, OwnerSnapshot> readyLru = new LinkedHashMap<>(64, 0.75f, true);
    private long currentCacheBytes = 0L;

    private final ConcurrentHashMap<OwnerKey, CompletableFuture<OwnerSnapshot>> inFlight = new ConcurrentHashMap<>();

    private final AtomicLong cacheHits = new AtomicLong();
    private final AtomicLong cacheMisses = new AtomicLong();
    private final AtomicLong deduplicatedJoins = new AtomicLong();
    private final AtomicLong evictions = new AtomicLong();

    public EbOwnerCache() {
        this(DEFAULT_MAX_CACHE_BYTES, DEFAULT_MAX_CONCURRENT_SOLVERS);
    }

    public EbOwnerCache(long maxCacheBytes, int maxConcurrentSolvers) {
        if (maxCacheBytes <= 0L || maxConcurrentSolvers <= 0) {
            throw new IllegalArgumentException("Invalid EbOwnerCache limits");
        }
        this.maxCacheBytes = maxCacheBytes;
        this.solverEnvelopes = new Semaphore(maxConcurrentSolvers, true);
        this.tectonics = new EbTectonics();
        this.domainSolver = new EbDomainSolver(this.tectonics);
    }

    public EbTectonics tectonics() {
        return tectonics;
    }

    /** Resolves the Voronoi macro-owner containing hydro-cell (hx, hz) and returns its immutable snapshot. */
    public OwnerSnapshot getForHydroCell(long worldSeed64, String dimensionId, EbProfile profile, long hx, long hz) {
        MacroOwner owner = EbCoords.ownerOfHydroCell(worldSeed64, hx, hz);
        return getOwner(worldSeed64, dimensionId, profile, owner.kx(), owner.kz());
    }

    /**
     * Deadlock-free single-flight owner resolution per Architecture §5.1:
     * never executes heavy computation inside map locks, and never waits on a downstream worker pool
     * while holding a solver envelope.
     */
    public OwnerSnapshot getOwner(long worldSeed64, String dimensionId, EbProfile profile, long kx, long kz) {
        OwnerKey key = OwnerKey.of(worldSeed64, dimensionId, profile, kx, kz);

        // 1. Fast check in ready cache
        OwnerSnapshot hit = lookupReady(key);
        if (hit != null) {
            cacheHits.incrementAndGet();
            return hit;
        }

        // 2. Atomic promise registration in separate inFlight table (lightweight allocation only!)
        CompletableFuture<OwnerSnapshot> createdPromise = new CompletableFuture<>();
        CompletableFuture<OwnerSnapshot> existing = inFlight.putIfAbsent(key, createdPromise);
        if (existing != null) {
            deduplicatedJoins.incrementAndGet();
            return awaitPromise(existing);
        }

        // 3. Winner re-checks ready cache to avoid race with concurrent publication
        cacheMisses.incrementAndGet();
        boolean acquired = false;
        try {
            OwnerSnapshot raceHit = lookupReady(key);
            if (raceHit != null) {
                createdPromise.complete(raceHit);
                return raceHit;
            }

            solverEnvelopes.acquireUninterruptibly();
            acquired = true;

            OwnerSnapshot resolved = domainSolver.resolveOwner(worldSeed64, profile, kx, kz);
            publishReady(key, resolved);
            createdPromise.complete(resolved);
            return resolved;
        } catch (Throwable error) {
            createdPromise.completeExceptionally(error);
            if (error instanceof RuntimeException re) throw re;
            if (error instanceof Error err) throw err;
            throw new CompletionException(error);
        } finally {
            if (acquired) {
                solverEnvelopes.release();
            }
            inFlight.remove(key, createdPromise);
        }
    }

    private OwnerSnapshot lookupReady(OwnerKey key) {
        synchronized (readyLock) {
            return readyLru.get(key);
        }
    }

    private void publishReady(OwnerKey key, OwnerSnapshot snapshot) {
        long weight = snapshot.estimatedBytes;
        synchronized (readyLock) {
            // If single snapshot exceeds entire cache budget, deliver directly to subscribers without caching (Architecture §5.1)
            if (weight > maxCacheBytes) {
                return;
            }
            OwnerSnapshot prev = readyLru.put(key, snapshot);
            if (prev != null) {
                currentCacheBytes -= prev.estimatedBytes;
            }
            currentCacheBytes += weight;
            Iterator<Map.Entry<OwnerKey, OwnerSnapshot>> it = readyLru.entrySet().iterator();
            while (currentCacheBytes > maxCacheBytes && it.hasNext()) {
                Map.Entry<OwnerKey, OwnerSnapshot> eldest = it.next();
                if (eldest.getKey().equals(key)) continue;
                currentCacheBytes -= eldest.getValue().estimatedBytes;
                it.remove();
                evictions.incrementAndGet();
            }
        }
    }

    private static OwnerSnapshot awaitPromise(CompletableFuture<OwnerSnapshot> future) {
        try {
            return future.join();
        } catch (CompletionException ce) {
            Throwable cause = ce.getCause();
            if (cause instanceof RuntimeException re) throw re;
            if (cause instanceof Error err) throw err;
            throw ce;
        }
    }

    /** Clears all cached snapshots (used in cold-cache benchmarks and cache-eviction determinism tests). */
    public void clear() {
        synchronized (readyLock) {
            readyLru.clear();
            currentCacheBytes = 0L;
        }
    }

    public long currentCacheBytes() {
        synchronized (readyLock) {
            return currentCacheBytes;
        }
    }

    public int cachedOwnerCount() {
        synchronized (readyLock) {
            return readyLru.size();
        }
    }

    public long cacheHits() { return cacheHits.get(); }
    public long cacheMisses() { return cacheMisses.get(); }
    public long deduplicatedJoins() { return deduplicatedJoins.get(); }
    public long evictions() { return evictions.get(); }
}
