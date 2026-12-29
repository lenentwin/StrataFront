package dev.stratafront.world;

import dev.stratafront.terrain.BiomeKind;
import dev.stratafront.terrain.BiomeTransitions;
import dev.stratafront.terrain.TerrainEngine;
import dev.stratafront.terrain.TerrainSettings;
import dev.stratafront.terrain.WorldBounds;
import dev.stratafront.terrain.WorldOption;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

public interface StrataSurfaceProvider extends AutoCloseable {
    StrataSurfaceProvider.Identity identity();

    StrataSurfaceProvider.SurfaceSample sample(int var1, int var2);

    default StrataSurfaceProvider.SurfaceSample sampleFromColumn(int blockX, int blockZ, TerrainEngine.Column column) {
        return this.sample(blockX, blockZ);
    }

    boolean sampleTile(int var1, int var2, int var3, int var4, int var5, StrataSurfaceProvider.SurfaceSink var6);

    StrataSurfaceProvider.SurfaceSample[] sampleTileCoalesced(int var1, int var2, int var3, int var4, int var5);

    @Override
    void close();

    boolean isClosed();

    static StrataSurfaceProvider forEngine(String dimensionId, TerrainEngine terrain) {
        Objects.requireNonNull(dimensionId, "dimensionId");
        Objects.requireNonNull(terrain, "terrain");
        return new StrataSurfaceProvider.EngineBacked(dimensionId, terrain);
    }

    static StrataSurfaceProvider forGenerator(ServerLevel level, StrataGenerator generator) {
        Objects.requireNonNull(level, "level");
        Objects.requireNonNull(generator, "generator");
        String dimId = level.dimension().identifier().toString();
        TerrainEngine engine = generator.terrain(level.getSeed());
        return new StrataSurfaceProvider.EngineBacked(dimId, engine);
    }

    static long fingerprintSettings(TerrainSettings settings, WorldBounds bounds) {
        long h = -7046029254386353131L;
        h = mix64(h ^ settings.algorithmVersion());
        h = mix64(h ^ Double.doubleToLongBits(settings.scale()));
        h = mix64(h ^ Double.doubleToLongBits(settings.mountains()));
        h = mix64(h ^ Double.doubleToLongBits(settings.temperature()));
        h = mix64(h ^ Double.doubleToLongBits(settings.humidity()));
        h = mix64(h ^ Double.doubleToLongBits(settings.erosion()));
        h = mix64(h ^ settings.landscape().hashCode());
        h = mix64(h ^ settings.natural().hashCode());
        h = mix64(h ^ settings.caves().hashCode());
        for (WorldOption opt : WorldOption.values()) {
            h = mix64(h ^ (opt.ordinal() * 31L) ^ Double.doubleToLongBits(settings.option(opt)));
        }
        for (BiomeKind kind : BiomeKind.values()) {
            TerrainSettings.BiomeRule r = settings.rule(kind);
            h = mix64(h ^ (kind.ordinal() * 131L) ^ Double.doubleToLongBits(r.weight())
                ^ Double.doubleToLongBits(r.stretchX()) ^ Double.doubleToLongBits(r.stretchZ()));
            h = mix64(h ^ Double.doubleToLongBits(r.temperature()) ^ Double.doubleToLongBits(r.humidity()));
        }
        h = mix64(h ^ bounds.minY());
        h = mix64(h ^ bounds.height());
        return mix64(h ^ bounds.seaLevel());
    }

    private static long mix64(long z) {
        z = (z ^ z >>> 30) * -4658895280553007687L;
        z = (z ^ z >>> 27) * -7723592293110705685L;
        return z ^ z >>> 31;
    }

    final class EngineBacked implements StrataSurfaceProvider {
        private static final BlockState AIR = Blocks.AIR.defaultBlockState();
        private static final BlockState WATER = Blocks.WATER.defaultBlockState();
        private static final BlockState LAVA = Blocks.LAVA.defaultBlockState();
        private final TerrainEngine terrain;
        private final StrataSurfaceProvider.Identity identity;
        private final AtomicBoolean closed = new AtomicBoolean(false);
        private final ConcurrentHashMap<StrataSurfaceProvider.EngineBacked.TileKey, CompletableFuture<StrataSurfaceProvider.SurfaceSample[]>> inFlight = new ConcurrentHashMap<>();

        EngineBacked(String dimensionId, TerrainEngine terrain) {
            this.terrain = terrain;
            TerrainSettings settings = terrain.settings();
            WorldBounds bounds = terrain.bounds();
            this.identity = new StrataSurfaceProvider.Identity(
                dimensionId, terrain.seed(), settings.algorithmVersion(), StrataSurfaceProvider.fingerprintSettings(settings, bounds), bounds
            );
        }

        @Override
        public StrataSurfaceProvider.Identity identity() {
            return this.identity;
        }

        @Override
        public void close() {
            this.closed.set(true);
            this.inFlight.clear();
        }

        @Override
        public boolean isClosed() {
            return this.closed.get();
        }

        @Override
        public StrataSurfaceProvider.SurfaceSample sample(int blockX, int blockZ) {
            return this.sampleExact(blockX, blockZ);
        }

        @Override
        public StrataSurfaceProvider.SurfaceSample sampleFromColumn(int blockX, int blockZ, TerrainEngine.Column column) {
            return this.sampleExact(blockX, blockZ, column != null ? column : this.terrain.sample(blockX, blockZ));
        }

        @Override
        public boolean sampleTile(int x0, int z0, int width, int depth, int stepBlocks, StrataSurfaceProvider.SurfaceSink out) {
            if (width > 0 && depth > 0) {
                if (stepBlocks <= 0) {
                    throw new IllegalArgumentException("stepBlocks must be > 0, got " + stepBlocks);
                }

                Objects.requireNonNull(out, "out");

                for (int lz = 0; lz < depth; lz++) {
                    if (this.closed.get()) {
                        return false;
                    }

                    int cellZ0 = z0 + lz * stepBlocks;

                    for (int lx = 0; lx < width; lx++) {
                        if (this.closed.get()) {
                            return false;
                        }

                        int cellX0 = x0 + lx * stepBlocks;
                        StrataSurfaceProvider.SurfaceSample sample = this.sampleCell(cellX0, cellZ0, stepBlocks);
                        out.accept(lx, lz, cellX0, cellZ0, sample);
                    }
                }

                return !this.closed.get();
            } else {
                return !this.closed.get();
            }
        }

        @Override
        public StrataSurfaceProvider.SurfaceSample[] sampleTileCoalesced(int x0, int z0, int width, int depth, int stepBlocks) {
            if (this.closed.get()) {
                return null;
            }

            StrataSurfaceProvider.EngineBacked.TileKey key = new StrataSurfaceProvider.EngineBacked.TileKey(x0, z0, width, depth, stepBlocks);
            CompletableFuture<StrataSurfaceProvider.SurfaceSample[]> created = new CompletableFuture<>();
            CompletableFuture<StrataSurfaceProvider.SurfaceSample[]> existing = this.inFlight.putIfAbsent(key, created);
            if (existing != null) {
                return existing.join();
            }

            try {
                StrataSurfaceProvider.SurfaceSample[] grid = new StrataSurfaceProvider.SurfaceSample[width * depth];
                boolean ok = this.sampleTile(x0, z0, width, depth, stepBlocks, (lx, lz, bx, bz, sample) -> grid[lz * width + lx] = sample);
                StrataSurfaceProvider.SurfaceSample[] result = ok ? grid : null;
                created.complete(result);
                return result;
            } catch (Throwable t) {
                created.completeExceptionally(t);
                throw t;
            } finally {
                this.inFlight.remove(key, created);
            }
        }

        private StrataSurfaceProvider.SurfaceSample sampleCell(int cellX0, int cellZ0, int stepBlocks) {
            if (stepBlocks == 1) {
                return this.sampleExact(cellX0, cellZ0);
            }

            int half = stepBlocks >> 1;
            int cx = cellX0 + half;
            int cz = cellZ0 + half;
            StrataSurfaceProvider.SurfaceSample center = this.sampleExact(cx, cz);
            if (stepBlocks < 4) {
                return center;
            }

            int seaLevel = this.identity.bounds().seaLevel();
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
            boolean prevSuppressed = BiomeTransitions.isSurfaceBlendSuppressed();
            BiomeTransitions.setSurfaceBlendSuppressed(true);
            StrataSurfaceProvider.SurfaceSample s0;
            StrataSurfaceProvider.SurfaceSample s1;
            StrataSurfaceProvider.SurfaceSample s2;
            StrataSurfaceProvider.SurfaceSample s3;
            try {
                s0 = this.sampleExact(x1, z1);
                s1 = this.sampleExact(x2, z1);
                s2 = this.sampleExact(x1, z2);
                s3 = this.sampleExact(x2, z2);
            } finally {
                BiomeTransitions.setSurfaceBlendSuppressed(prevSuppressed);
            }
            if (steepRidge) {
                StrataSurfaceProvider.SurfaceSample highest = center;
                if (s0.topSolidY() > highest.topSolidY()) {
                    highest = s0;
                }

                if (s1.topSolidY() > highest.topSolidY()) {
                    highest = s1;
                }

                if (s2.topSolidY() > highest.topSolidY()) {
                    highest = s2;
                }

                if (s3.topSolidY() > highest.topSolidY()) {
                    highest = s3;
                }

                return highest;
            } else {
                int wetCount = (center.hasLiquid() ? 1 : 0)
                    + (s0.hasLiquid() ? 1 : 0)
                    + (s1.hasLiquid() ? 1 : 0)
                    + (s2.hasLiquid() ? 1 : 0)
                    + (s3.hasLiquid() ? 1 : 0);
                boolean majorityWet = wetCount >= 3;
                if (center.hasLiquid() == majorityWet) {
                    return center;
                }

                StrataSurfaceProvider.SurfaceSample[] subs = new StrataSurfaceProvider.SurfaceSample[]{s0, s1, s2, s3};
                StrataSurfaceProvider.SurfaceSample best = null;

                for (StrataSurfaceProvider.SurfaceSample sub : subs) {
                    if (sub.hasLiquid() == majorityWet && (best == null || sub.surfaceTopY() > best.surfaceTopY())) {
                        best = sub;
                    }
                }

                return best != null ? best : center;
            }
        }

        private StrataSurfaceProvider.SurfaceSample sampleExact(int x, int z) {
            return this.sampleExact(x, z, this.terrain.sample(x, z));
        }

        private StrataSurfaceProvider.SurfaceSample sampleExact(int x, int z, TerrainEngine.Column column) {
            WorldBounds bounds = this.identity.bounds();
            int minY = bounds.minY();
            int maxY = bounds.maxY();
            dev.stratafront.terrain.NaturalWonders.Sample wonder = this.terrain.settings().isV4OrLater()
                ? this.terrain.wonderAt(x, z)
                : dev.stratafront.terrain.NaturalWonders.Sample.NONE;
            CoastalCliffDecorator.Top cliffTop = CoastalCliffDecorator.sampleTop(this.terrain, this.identity.seed(), x, z, column);
            int rawHeight = cliffTop != null ? Math.max(column.height(), cliffTop.y()) : column.height();
            int topSolidY = Math.clamp(rawHeight, minY, maxY);
            boolean submergedWater = column.waterLevel() != Integer.MIN_VALUE && column.waterLevel() > rawHeight;
            boolean checkCrater = column.biome() == BiomeKind.VOLCANIC_CALDERA
                || !submergedWater && this.terrain.settings().rule(BiomeKind.VOLCANIC_CALDERA).weight() == 0.0;
            int volcanoLavaLevel = checkCrater ? this.terrain.volcanoActiveLavaY(x, z) : Integer.MIN_VALUE;
            boolean hasLava = volcanoLavaLevel != Integer.MIN_VALUE && volcanoLavaLevel > rawHeight;
            boolean frozenCap = false;
            boolean hasLiquid;
            int liquidTopY;
            BlockState liquidBlock;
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
                    boolean wonderWater = wonder.present();
                    boolean forecast = this.terrain.settings().regionalIdentityEnabled() && column.lake()
                        || this.terrain.settings().oceanReworkEnabled() && column.seaWater();
                    frozenCap = wonderWater
                        ? false
                        : (forecast
                            ? RegionalIce.kind(this.terrain, this.identity.seed(), x, z, column) != RegionalIce.Kind.NONE
                            : b == BiomeKind.FROZEN_OCEAN || b == BiomeKind.FROZEN_RIVER || column.temperature() < -0.58 && column.lake());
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
            ColumnBlocks.SurfaceLayer layer = cliffTop != null && cliffTop.y() > column.height()
                ? new ColumnBlocks.SurfaceLayer(cliffTop.block(), cliffTop.block(), 1)
                : ColumnBlocks.computeSurfaceLayer(this.terrain, this.identity.seed(), column, x, z);
            if (wonder.hasOverhang() && wonder.overhangTopY() > topSolidY) {
                topSolidY = Math.clamp(wonder.overhangTopY(), minY, maxY);
                hasLiquid = false;
                liquidTopY = topSolidY;
                liquidBlock = AIR;
                frozenCap = false;
                firstAirY = Math.min(maxY + 1, topSolidY + 1);
                layer = new ColumnBlocks.SurfaceLayer(
                    net.minecraft.world.level.block.Blocks.MOSS_BLOCK.defaultBlockState(),
                    net.minecraft.world.level.block.Blocks.MOSSY_COBBLESTONE.defaultBlockState(),
                    3
                );
            }
            if (this.terrain.settings().oceanReworkEnabled() && column.seaWater() && hasLiquid && !hasLava && column.waterLevel() - rawHeight >= 44) {
                MarineKarst.Site site = MarineKarst.nearby(this.terrain, this.identity.seed(), x, z);
                MarineKarst.Span span = MarineKarst.span(site, x, z, column);
                if (span != null && span.high() < liquidTopY && span.high() > topSolidY) {
                    topSolidY = span.high();
                    BlockState rock = MarineKarst.top(site, x, topSolidY, z);
                    layer = new ColumnBlocks.SurfaceLayer(rock, rock, 1);
                }
            }

            BiomeKind surfaceBiome = BiomeTransitions.resolveSurfaceBiome(this.terrain, this.identity.seed(), x, z, column);
            return new StrataSurfaceProvider.SurfaceSample(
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

        private record TileKey(int x0, int z0, int width, int depth, int stepBlocks) {
        }
    }

    record Identity(String dimensionId, long seed, int algorithmVersion, long settingsFingerprint, WorldBounds bounds) {
        public Identity {
            Objects.requireNonNull(dimensionId, "dimensionId");
            Objects.requireNonNull(bounds, "bounds");
        }

        public String toSafeString() {
            return "dim="
                + this.dimensionId
                + " algo=v"
                + this.algorithmVersion
                + " cfg="
                + Long.toUnsignedString(this.settingsFingerprint, 16)
                + " y=["
                + this.bounds.minY()
                + ".."
                + this.bounds.maxY()
                + "] h="
                + this.bounds.height();
        }
    }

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
            return this.hasLiquid ? this.liquidTopY : this.topSolidY;
        }
    }

    @FunctionalInterface
    interface SurfaceSink {
        void accept(int var1, int var2, int var3, int var4, StrataSurfaceProvider.SurfaceSample var5);
    }
}
