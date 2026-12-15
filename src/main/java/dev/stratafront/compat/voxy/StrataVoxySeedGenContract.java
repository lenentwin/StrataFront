package dev.stratafront.compat.voxy;

import dev.stratafront.terrain.BiomeKind;
import dev.stratafront.world.StrataGenerator;
import dev.stratafront.world.StrataSurfaceProvider;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BooleanSupplier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkGenerator;

/**
 * Minimal engine-agnostic SPI contract for upstream Voxy SeedGen foreign-terrain integration.
 *
 * <p>Intentionally contains zero imports from Voxy or Voxy SeedGen so any future SeedGen version
 * (or test harness) can consume StrataFront terrain through a stable contract covering:
 * generator registration by type, algorithmVersion &amp; settings fingerprint verification,
 * Voxy vertical section range validation ({@code [-4096..4095]}), aligned tile sampling, and
 * cooperative cancellation.</p>
 */
public final class StrataVoxySeedGenContract {
    /** Voxy WorldEngine section Y is a signed 8-bit integer (-128..127) of 32-block sections. */
    public static final int VOXY_MIN_SUPPORTED_Y = -128 * 32; // -4096
    public static final int VOXY_MAX_SUPPORTED_Y_EXCLUSIVE = 128 * 32; // +4096 (inclusive maxY = 4095)

    private static final BlockState BEDROCK = Blocks.BEDROCK.defaultBlockState();
    private static final BlockState DEEPSLATE = Blocks.DEEPSLATE.defaultBlockState();
    private static final BlockState STONE = Blocks.STONE.defaultBlockState();
    private static final BlockState ICE = Blocks.ICE.defaultBlockState();
    private static final BlockState AIR = Blocks.AIR.defaultBlockState();

    private StrataVoxySeedGenContract() {}

    public static boolean isWithinVoxyYBounds(int minY, int maxYExclusive) {
        return maxYExclusive > minY
            && minY >= VOXY_MIN_SUPPORTED_Y
            && maxYExclusive <= VOXY_MAX_SUPPORTED_Y_EXCLUSIVE;
    }

    public record ProviderDescriptor(
        String generatorId,
        String dimensionId,
        int algorithmVersion,
        long settingsFingerprint,
        int minY,
        int maxYExclusive
    ) {
        public boolean matchesConfig(int expectedAlgoVersion, long expectedFingerprint) {
            return algorithmVersion == expectedAlgoVersion && settingsFingerprint == expectedFingerprint;
        }
    }

    /**
     * Vertical span in 0-based relative Y ({@code relY = worldY - minY}, half-open
     * {@code [relBottomY, relTopY)}), matching {@code VoxyChunkWriter}'s {@code minY + bottom/top}.
     */
    public record VerticalSpan(
        int relBottomY,
        int relTopY,
        BlockState state,
        BiomeKind biome,
        int blockLight,
        int skyLight
    ) {}

    public interface TileSpanSink {
        boolean wantsChunk(int chunkX, int chunkZ);
        void acceptColumn(int blockX, int blockZ, int stride, List<VerticalSpan> spans);
        void chunkFinished(int chunkX, int chunkZ);
    }

    public interface TerrainSource extends AutoCloseable {
        ProviderDescriptor descriptor();
        long seed();
        boolean buildTile(int x0, int z0, int sizeBlocks, int stride, BooleanSupplier cancelled, TileSpanSink sink);
        @Override
        void close();
    }

    @FunctionalInterface
    public interface ProviderFactory {
        Optional<TerrainSource> create(ServerLevel level);
    }

    public static final class Registry {
        private static final ConcurrentHashMap<Class<? extends ChunkGenerator>, ProviderFactory> FACTORIES =
            new ConcurrentHashMap<>();

        static {
            register(StrataGenerator.class, StrataVoxySeedGenContract::createForStrataLevel);
        }

        private Registry() {}

        public static void register(Class<? extends ChunkGenerator> generatorType, ProviderFactory factory) {
            Objects.requireNonNull(generatorType, "generatorType");
            Objects.requireNonNull(factory, "factory");
            FACTORIES.put(generatorType, factory);
        }

        public static Optional<TerrainSource> createFor(ServerLevel level) {
            Objects.requireNonNull(level, "level");
            ChunkGenerator generator = level.getChunkSource().getGenerator();
            ProviderFactory factory = FACTORIES.get(generator.getClass());
            return factory != null ? factory.create(level) : Optional.empty();
        }
    }

    public static Optional<TerrainSource> createForStrataLevel(ServerLevel level) {
        if (!(level.getChunkSource().getGenerator() instanceof StrataGenerator strataGenerator)) {
            return Optional.empty();
        }
        int minY = level.getMinY();
        int maxYExclusive = minY + level.getHeight();
        if (!isWithinVoxyYBounds(minY, maxYExclusive)) {
            return Optional.empty();
        }
        StrataSurfaceProvider provider = StrataSurfaceProvider.forGenerator(level, strataGenerator);
        return Optional.of(wrapProvider(provider));
    }

    public static TerrainSource wrapProvider(StrataSurfaceProvider provider) {
        Objects.requireNonNull(provider, "provider");
        StrataSurfaceProvider.Identity id = provider.identity();
        int minY = id.bounds().minY();
        int maxYExclusive = minY + id.bounds().height();
        if (!isWithinVoxyYBounds(minY, maxYExclusive)) {
            throw new IllegalArgumentException(
                "Bounds [" + minY + ".." + (maxYExclusive - 1) + "] exceed Voxy 8-bit signed section range [-4096..4095]");
        }
        ProviderDescriptor descriptor = new ProviderDescriptor(
            "stratafront_wgo:terrain",
            id.dimensionId(),
            id.algorithmVersion(),
            id.settingsFingerprint(),
            minY,
            maxYExclusive
        );
        return new SurfaceTerrainSource(provider, descriptor);
    }

    /**
     * Converts a {@link StrataSurfaceProvider.SurfaceSample} into ascending, gap-free 0-based
     * relative-Y vertical spans {@code [0 .. height)}.
     */
    public static void fillRelativeSpans(
        StrataSurfaceProvider.SurfaceSample sample,
        int minY,
        int height,
        List<VerticalSpan> out
    ) {
        out.clear();
        int relSolidTop = Math.clamp((sample.topSolidY() - minY) + 1, 1, height);
        int relLiquidTop = sample.hasLiquid()
            ? Math.clamp((sample.liquidTopY() - minY) + 1, relSolidTop, height)
            : relSolidTop;
        int liquidDepth = relLiquidTop - relSolidTop;
        int solidSkyLight = liquidDepth > 0 ? Math.max(0, 15 - liquidDepth) : 15;
        BiomeKind biome = sample.biome();

        int cursor = 0;
        if (relSolidTop >= 2) {
            out.add(new VerticalSpan(0, 1, BEDROCK, biome, 0, 0));
            cursor = 1;
        }

        int soilDepth = Math.max(0, Math.min(sample.soilDepth(), 4));
        int relSurfaceBottom = Math.max(cursor, relSolidTop - 1);
        int relSubBottom = Math.max(cursor, relSurfaceBottom - soilDepth);

        if (relSubBottom > cursor) {
            int relDeepslateTop = Math.clamp(-minY, cursor, relSubBottom);
            if (relDeepslateTop > cursor) {
                out.add(new VerticalSpan(cursor, relDeepslateTop, DEEPSLATE, biome, 0, 0));
                cursor = relDeepslateTop;
            }
            if (relSubBottom > cursor) {
                out.add(new VerticalSpan(cursor, relSubBottom, STONE, biome, 0, 0));
                cursor = relSubBottom;
            }
        }

        if (relSurfaceBottom > cursor) {
            out.add(new VerticalSpan(cursor, relSurfaceBottom, sample.subsurfaceBlock(), biome, 0, 0));
            cursor = relSurfaceBottom;
        }

        if (relSolidTop > cursor) {
            out.add(new VerticalSpan(cursor, relSolidTop, sample.surfaceBlock(), biome, 0, solidSkyLight));
            cursor = relSolidTop;
        }

        if (relLiquidTop > cursor) {
            int blockLight = sample.liquidBlock().is(Blocks.LAVA) ? 15 : 0;
            if (sample.frozenLiquidCap() && blockLight == 0) {
                if (relLiquidTop - cursor >= 2) {
                    out.add(new VerticalSpan(cursor, relLiquidTop - 1, sample.liquidBlock(), biome, 0, 14));
                    out.add(new VerticalSpan(relLiquidTop - 1, relLiquidTop, ICE, biome, 0, 15));
                } else {
                    out.add(new VerticalSpan(cursor, relLiquidTop, ICE, biome, 0, 15));
                }
            } else {
                out.add(new VerticalSpan(cursor, relLiquidTop, sample.liquidBlock(), biome, blockLight, 15));
            }
            cursor = relLiquidTop;
        }

        if (cursor < height) {
            out.add(new VerticalSpan(cursor, height, AIR, biome, 0, 15));
        }
    }

    private static final class SurfaceTerrainSource implements TerrainSource {
        private final StrataSurfaceProvider provider;
        private final ProviderDescriptor descriptor;
        private final int minY;
        private final int height;

        SurfaceTerrainSource(StrataSurfaceProvider provider, ProviderDescriptor descriptor) {
            this.provider = provider;
            this.descriptor = descriptor;
            this.minY = descriptor.minY();
            this.height = descriptor.maxYExclusive() - descriptor.minY();
        }

        @Override
        public ProviderDescriptor descriptor() {
            return descriptor;
        }

        @Override
        public long seed() {
            return provider.identity().seed();
        }

        @Override
        public boolean buildTile(
            int x0, int z0, int sizeBlocks, int stride,
            BooleanSupplier cancelled, TileSpanSink sink
        ) {
            if (((x0 | z0 | sizeBlocks) & 15) != 0) {
                throw new IllegalArgumentException(
                    "Tile bounds must be 16-block aligned: x0=" + x0 + " z0=" + z0 + " size=" + sizeBlocks);
            }
            if (stride <= 0 || (stride & (stride - 1)) != 0) {
                throw new IllegalArgumentException("stride must be a positive power of two: " + stride);
            }
            if (provider.isClosed() || (cancelled != null && cancelled.getAsBoolean())) {
                return false;
            }
            List<VerticalSpan> spans = new ArrayList<>(8);

            if (stride > 16) {
                int steps = Math.max(1, sizeBlocks / stride);
                return provider.sampleTile(x0, z0, steps, steps, stride, (lx, lz, bx, bz, sample) -> {
                    if (cancelled != null && cancelled.getAsBoolean()) {
                        provider.close();
                        return;
                    }
                    fillRelativeSpans(sample, minY, height, spans);
                    sink.acceptColumn(bx, bz, stride, spans);
                });
            }

            int chunks = sizeBlocks >> 4;
            int baseCx = x0 >> 4;
            int baseCz = z0 >> 4;
            int perChunk = 16 / stride;
            for (int dcx = 0; dcx < chunks; dcx++) {
                for (int dcz = 0; dcz < chunks; dcz++) {
                    if (provider.isClosed() || (cancelled != null && cancelled.getAsBoolean())) {
                        return false;
                    }
                    int cx = baseCx + dcx;
                    int cz = baseCz + dcz;
                    if (!sink.wantsChunk(cx, cz)) {
                        continue;
                    }
                    boolean ok = provider.sampleTile(cx << 4, cz << 4, perChunk, perChunk, stride,
                        (lx, lz, bx, bz, sample) -> {
                            fillRelativeSpans(sample, minY, height, spans);
                            sink.acceptColumn(bx, bz, stride, spans);
                        });
                    if (!ok) {
                        return false;
                    }
                    sink.chunkFinished(cx, cz);
                }
            }
            return !provider.isClosed();
        }

        @Override
        public void close() {
            provider.close();
        }
    }
}
