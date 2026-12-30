package dev.stratafront.terrain;

import java.util.concurrent.atomic.AtomicReferenceArray;
import java.util.function.IntBinaryOperator;

import static dev.stratafront.terrain.TerrainNoise.clamp;
import static dev.stratafront.terrain.WorldOption.*;

/** Shared immutable world context and lock-free anchor-height cache for all {@link CaveFeature} modules. */
final class CaveContext {
    private static final int ANCHOR_CACHE_SIZE = 4096;
    private static final int ANCHOR_CACHE_MASK = ANCHOR_CACHE_SIZE - 1;

    final long seed;
    final WorldBounds bounds;
    final CaveSettings settings;
    final double reliefLink;
    final double waterLakeChance;
    final double lavaLakeChance;
    final int lavaLakeMinY;
    final int lavaLakeMaxY;
    final boolean deep;
    final boolean v4;
    final IntBinaryOperator surfaceHeightSampler;
    private final AtomicReferenceArray<AnchorHeight> anchorHeightCache = new AtomicReferenceArray<>(ANCHOR_CACHE_SIZE);

    CaveContext(long seed, WorldBounds bounds, TerrainSettings world, IntBinaryOperator surfaceHeightSampler) {
        this.seed = seed;
        this.bounds = bounds;
        this.settings = world.caves();
        this.surfaceHeightSampler = surfaceHeightSampler;
        this.reliefLink = clamp(
            Math.max(0.25, world.mountains())
                * Math.sqrt(Math.max(0.25, world.landscape().relief()))
                * Math.sqrt(Math.max(0.25, world.effectiveScale())),
            0.25, 4.0);
        this.waterLakeChance = clamp(world.option(CAVE_WATER_LAKE_CHANCE), 0, 1);
        this.lavaLakeChance = clamp(world.option(LAVA_LAKE_CHANCE), 0, 1);
        this.lavaLakeMinY = (int) Math.round(Math.min(world.option(LAVA_LAKE_MIN_Y), world.option(LAVA_LAKE_MAX_Y)));
        this.lavaLakeMaxY = (int) Math.round(Math.max(world.option(LAVA_LAKE_MIN_Y), world.option(LAVA_LAKE_MAX_Y)));
        this.deep = this.settings.megacaverns().active(bounds);
        this.v4 = world.isV4OrLater();
    }

    void clearCaches() {
        for (int i = 0; i < anchorHeightCache.length(); i++) {
            anchorHeightCache.set(i, null);
        }
    }

    int anchorSurfaceHeight(int cx, int cz, int fallback) {
        if (surfaceHeightSampler == null) return fallback;
        int slot = ((cx * 73856093) ^ (cz * 19349663)) & ANCHOR_CACHE_MASK;
        AnchorHeight cached = anchorHeightCache.get(slot);
        if (cached != null && cached.x() == cx && cached.z() == cz) return cached.height();
        int h = surfaceHeightSampler.applyAsInt(cx, cz);
        anchorHeightCache.set(slot, new AnchorHeight(cx, cz, h));
        return h;
    }

    static boolean circleIntersectsBox(double cx, double cz, double r, int minX, int minZ, int maxX, int maxZ) {
        double dx = cx < minX ? minX - cx : (cx > maxX ? cx - maxX : 0);
        double dz = cz < minZ ? minZ - cz : (cz > maxZ ? cz - maxZ : 0);
        return dx * dx + dz * dz <= r * r;
    }

    private record AnchorHeight(int x, int z, int height) {}
}
