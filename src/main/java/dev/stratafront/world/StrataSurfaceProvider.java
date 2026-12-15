package dev.stratafront.world;

import dev.stratafront.terrain.BiomeKind;
import dev.stratafront.terrain.TerrainEngine;
import dev.stratafront.terrain.TerrainSettings;
import dev.stratafront.terrain.WorldBounds;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Engine-agnostic read-only surface provider for distant LOD systems (Distant Horizons, Voxy, etc.).
 *
 * <p>Intentionally has zero imports from Distant Horizons or Voxy. Instances are bound to a
 * specific dimension, seed, algorithm version, effective {@link TerrainSettings}, and {@link WorldBounds},
 * reusing the world's active {@link TerrainEngine} without touching live chunks or allocating
 * full-height column arrays.</p>
 */
public interface StrataSurfaceProvider extends AutoCloseable {

    /**
     * Immutable binding identity of a surface provider. {@link #toSafeString()} deliberately omits
     * the numeric world seed so logs never leak server seeds.
     */
    record Identity(
        String dimensionId,
        long seed,
        int algorithmVersion,
        long settingsFingerprint,
        WorldBounds bounds
    ) {
        public Identity {
            Objects.requireNonNull(dimensionId, "dimensionId");
            Objects.requireNonNull(bounds, "bounds");
        }

        public String toSafeString() {
            return "dim=" + dimensionId
                + " algo=v" + algorithmVersion
                + " cfg=" + Long.toUnsignedString(settingsFingerprint, 16)
                + " y=[" + bounds.minY() + ".." + bounds.maxY() + "]"
                + " h=" + bounds.height();
        }
    }

    /**
     * Single-column surface description in Minecraft world-Y coordinates.
     *
     * <ul>
     *   <li>{@code topSolidY}: inclusive world Y of the highest solid terrain block, clamped to {@code [minY, maxY]}.</li>
     *   <li>{@code hasLiquid}: explicit boolean indicating surface water/lava above {@code topSolidY}
     *       (never uses {@link Integer#MIN_VALUE} as a height).</li>
     *   <li>{@code liquidTopY}: inclusive world Y of the liquid surface when {@code hasLiquid} is true,
     *       otherwise equal to {@code topSolidY}.</li>
     *   <li>{@code firstAirY}: first open air world Y above solid/liquid, equal to
     *       {@code min(maxY + 1, (hasLiquid ? liquidTopY : topSolidY) + 1)}.</li>
     * </ul>
     */
    record SurfaceSample(
        int topSolidY,
        int liquidTopY,
        boolean hasLiquid,
        int firstAirY,
        BlockState surfaceBlock,
        BlockState subsurfaceBlock,
        int soilDepth,
        BlockState liquidBlock,
        boolean frozenLiquidCap,
        BiomeKind biome,
        double slope
    ) {
        public int surfaceTopY() {
            return hasLiquid ? liquidTopY : topSolidY;
        }
    }

    @FunctionalInterface
    interface SurfaceSink {
        void accept(int localX, int localZ, int blockX, int blockZ, SurfaceSample sample);
    }

    Identity identity();

    SurfaceSample sample(int blockX, int blockZ);

    /**
     * Samples a {@code width x depth} grid of columns starting at world block {@code (x0, z0)}
     * spaced by {@code stepBlocks} blocks per column.
     *
     * @return {@code true} if the tile completed, {@code false} if aborted because this provider was closed.
     */
    boolean sampleTile(int x0, int z0, int width, int depth, int stepBlocks, SurfaceSink out);

    /**
     * Coalesced tile sampling: concurrent threads requesting the identical tile coordinates and step
     * share one computation instead of duplicating {@link TerrainEngine} work.
     */
    SurfaceSample[] sampleTileCoalesced(int x0, int z0, int width, int depth, int stepBlocks);

    @Override
    void close();

    boolean isClosed();

    static StrataSurfaceProvider forEngine(String dimensionId, TerrainEngine terrain) {
        Objects.requireNonNull(dimensionId, "dimensionId");
        Objects.requireNonNull(terrain, "terrain");
        return new EngineBacked(dimensionId, terrain);
    }

    static StrataSurfaceProvider forGenerator(ServerLevel level, StrataGenerator generator) {
        Objects.requireNonNull(level, "level");
        Objects.requireNonNull(generator, "generator");
        String dimId = level.dimension().identifier().toString();
        TerrainEngine engine = generator.terrain(level.getSeed());
        return new EngineBacked(dimId, engine);
    }

    static long fingerprintSettings(TerrainSettings settings, WorldBounds bounds) {
        long h = 0x9e3779b97f4a7c15L;
        h = mix64(h ^ settings.hashCode());
        h = mix64(h ^ settings.algorithmVersion());
        h = mix64(h ^ Double.doubleToLongBits(settings.scale()));
        h = mix64(h ^ Double.doubleToLongBits(settings.mountains()));
        h = mix64(h ^ Double.doubleToLongBits(settings.temperature()));
        h = mix64(h ^ Double.doubleToLongBits(settings.humidity()));
        h = mix64(h ^ Double.doubleToLongBits(settings.erosion()));
        h = mix64(h ^ bounds.minY());
        h = mix64(h ^ bounds.height());
        h = mix64(h ^ bounds.seaLevel());
        return h;
    }

    private static long mix64(long z) {
        z = (z ^ (z >>> 30)) * 0xbf58476d1ce4e5b9L;
        z = (z ^ (z >>> 27)) * 0x94d049bb133111ebL;
        return z ^ (z >>> 31);
    }

    final class EngineBacked implements StrataSurfaceProvider {
        private static final BlockState AIR = Blocks.AIR.defaultBlockState();
        private static final BlockState WATER = Blocks.WATER.defaultBlockState();
        private static final BlockState LAVA = Blocks.LAVA.defaultBlockState();

        private record TileKey(int x0, int z0, int width, int depth, int stepBlocks) {}

        private final TerrainEngine terrain;
        private final Identity identity;
        private final AtomicBoolean closed = new AtomicBoolean(false);
        private final ConcurrentHashMap<TileKey, CompletableFuture<SurfaceSample[]>> inFlight =
            new ConcurrentHashMap<>();

        EngineBacked(String dimensionId, TerrainEngine terrain) {
            this.terrain = terrain;
            TerrainSettings settings = terrain.settings();
            WorldBounds bounds = terrain.bounds();
            this.identity = new Identity(
                dimensionId,
                terrain.seed(),
                settings.algorithmVersion(),
                fingerprintSettings(settings, bounds),
                bounds
            );
        }

        @Override
        public Identity identity() {
            return identity;
        }

        @Override
        public void close() {
            closed.set(true);
            inFlight.clear();
        }

        @Override
        public boolean isClosed() {
            return closed.get();
        }

        @Override
        public SurfaceSample sample(int blockX, int blockZ) {
            return sampleExact(blockX, blockZ);
        }

        @Override
        public boolean sampleTile(int x0, int z0, int width, int depth, int stepBlocks, SurfaceSink out) {
            if (width <= 0 || depth <= 0) return !closed.get();
            if (stepBlocks <= 0) throw new IllegalArgumentException("stepBlocks must be > 0, got " + stepBlocks);
            Objects.requireNonNull(out, "out");

            for (int lz = 0; lz < depth; lz++) {
                if (closed.get()) return false;
                int cellZ0 = z0 + lz * stepBlocks;
                for (int lx = 0; lx < width; lx++) {
                    if (closed.get()) return false;
                    int cellX0 = x0 + lx * stepBlocks;
                    SurfaceSample sample = sampleCell(cellX0, cellZ0, stepBlocks);
                    out.accept(lx, lz, cellX0, cellZ0, sample);
                }
            }
            return !closed.get();
        }

        @Override
        public SurfaceSample[] sampleTileCoalesced(int x0, int z0, int width, int depth, int stepBlocks) {
            if (closed.get()) return null;
            TileKey key = new TileKey(x0, z0, width, depth, stepBlocks);
            CompletableFuture<SurfaceSample[]> created = new CompletableFuture<>();
            CompletableFuture<SurfaceSample[]> existing = inFlight.putIfAbsent(key, created);
            if (existing != null) {
                return existing.join();
            }
            try {
                SurfaceSample[] grid = new SurfaceSample[width * depth];
                boolean ok = sampleTile(x0, z0, width, depth, stepBlocks,
                    (lx, lz, bx, bz, sample) -> grid[lz * width + lx] = sample);
                SurfaceSample[] result = ok ? grid : null;
                created.complete(result);
                return result;
            } catch (Throwable t) {
                created.completeExceptionally(t);
                throw t;
            } finally {
                inFlight.remove(key, created);
            }
        }

        /**
         * For step == 1, returns the exact column at (cellX0, cellZ0).
         * For coarse steps (>= 4), samples the cell center and performs bounded sub-sampling near
         * coastlines and steep ridges so narrow shores and sharp alpine peaks are preserved without
         * crossing tile boundaries.
         */
        private SurfaceSample sampleCell(int cellX0, int cellZ0, int stepBlocks) {
            if (stepBlocks == 1) {
                return sampleExact(cellX0, cellZ0);
            }
            int half = stepBlocks >> 1;
            int cx = cellX0 + half;
            int cz = cellZ0 + half;
            SurfaceSample center = sampleExact(cx, cz);
            if (stepBlocks < 4) {
                return center;
            }
            int seaLevel = identity.bounds().seaLevel();
            boolean nearCoast = Math.abs(center.topSolidY() - seaLevel) <= 8;
            boolean steepRidge = !center.hasLiquid() && center.slope() >= 0.42;
            if (!nearCoast && !steepRidge) {
                return center;
            }
            int q = Math.max(1, stepBlocks >> 2);
            int x1 = cellX0 + q;
            int x2 = cellX0 + stepBlocks - 1 - q;
            int z1 = cellZ0 + q;
            int z2 = cellZ0 + stepBlocks - 1 - q;
            SurfaceSample s0 = sampleExact(x1, z1);
            SurfaceSample s1 = sampleExact(x2, z1);
            SurfaceSample s2 = sampleExact(x1, z2);
            SurfaceSample s3 = sampleExact(x2, z2);

            if (steepRidge) {
                // Preserve sharp alpine ridges/spires at coarse detail instead of slicing peaks down.
                SurfaceSample highest = center;
                if (s0.topSolidY() > highest.topSolidY()) highest = s0;
                if (s1.topSolidY() > highest.topSolidY()) highest = s1;
                if (s2.topSolidY() > highest.topSolidY()) highest = s2;
                if (s3.topSolidY() > highest.topSolidY()) highest = s3;
                return highest;
            }

            // Near shorelines: pick majority land/water state so thin beaches & channels stay coherent.
            int wetCount = (center.hasLiquid() ? 1 : 0)
                + (s0.hasLiquid() ? 1 : 0) + (s1.hasLiquid() ? 1 : 0)
                + (s2.hasLiquid() ? 1 : 0) + (s3.hasLiquid() ? 1 : 0);
            boolean majorityWet = wetCount >= 3;
            if (center.hasLiquid() == majorityWet) {
                return center;
            }
            SurfaceSample[] subs = { s0, s1, s2, s3 };
            SurfaceSample best = null;
            for (SurfaceSample sub : subs) {
                if (sub.hasLiquid() != majorityWet) continue;
                if (best == null || sub.surfaceTopY() > best.surfaceTopY()) {
                    best = sub;
                }
            }
            return best != null ? best : center;
        }

        private SurfaceSample sampleExact(int x, int z) {
            WorldBounds bounds = identity.bounds();
            int minY = bounds.minY();
            int maxY = bounds.maxY();
            TerrainEngine.Column column = terrain.sample(x, z);
            int rawHeight = column.height();
            int topSolidY = Math.clamp(rawHeight, minY, maxY);

            boolean submergedWater = column.waterLevel() != TerrainEngine.NO_WATER && column.waterLevel() > rawHeight;
            boolean checkCrater = column.biome() == BiomeKind.VOLCANIC_CALDERA
                || (!submergedWater && terrain.settings().rule(BiomeKind.VOLCANIC_CALDERA).weight() == 0);
            int volcanoLavaLevel = checkCrater ? terrain.volcanoActiveLavaY(x, z) : TerrainEngine.NO_WATER;
            boolean hasLava = volcanoLavaLevel != TerrainEngine.NO_WATER && volcanoLavaLevel > rawHeight;

            boolean hasLiquid;
            int liquidTopY;
            BlockState liquidBlock;
            boolean frozenCap = false;

            if (hasLava) {
                hasLiquid = true;
                liquidTopY = Math.clamp(volcanoLavaLevel, topSolidY, maxY);
                if (liquidTopY <= topSolidY) {
                    hasLiquid = false;
                    liquidBlock = AIR;
                } else {
                    liquidBlock = LAVA;
                }
            } else if (submergedWater) {
                int clampedWater = Math.clamp(column.waterLevel(), topSolidY, maxY);
                if (clampedWater > topSolidY) {
                    hasLiquid = true;
                    liquidTopY = clampedWater;
                    liquidBlock = WATER;
                    BiomeKind b = column.biome();
                    frozenCap = b == BiomeKind.FROZEN_OCEAN || b == BiomeKind.FROZEN_RIVER
                        || (column.temperature() < -0.58 && column.lake());
                } else {
                    hasLiquid = false;
                    liquidTopY = topSolidY;
                    liquidBlock = AIR;
                }
            } else {
                hasLiquid = false;
                liquidTopY = topSolidY;
                liquidBlock = AIR;
            }

            int firstAirY = Math.min(maxY + 1, (hasLiquid ? liquidTopY : topSolidY) + 1);
            ColumnBlocks.SurfaceLayer layer = ColumnBlocks.computeSurfaceLayer(terrain, identity.seed(), column, x, z);
            BiomeKind surfaceBiome = terrain.surfaceBiome(x, z, column);

            return new SurfaceSample(
                topSolidY,
                liquidTopY,
                hasLiquid,
                firstAirY,
                layer.surface(),
                layer.subsoil(),
                layer.soilDepth(),
                liquidBlock,
                frozenCap,
                surfaceBiome,
                column.slope()
            );
        }
    }
}
