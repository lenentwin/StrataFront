package dev.stratafront.compat.voxy;

import dev.stratafront.Stratafront;
import dev.stratafront.terrain.BiomeKind;
import dev.stratafront.terrain.TerrainEngine;
import dev.stratafront.world.StrataGenerator;
import dev.stratafront.world.StrataLodSurfaceDecorator;
import dev.stratafront.world.StrataSurfaceProvider;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import mobius.voxyseedgen.terrain.ColumnSpans;
import mobius.voxyseedgen.terrain.SeedTerrain;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLevelEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.minecraft.core.Holder;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.biome.Biome;

/**
 * Optional Voxy SeedGen 0.3.1 runtime bridge backed by {@link StrataSurfaceProvider}.
 * Loaded strictly when both {@code voxy} and {@code voxyseedgen} are present at runtime.
 *
 * <p>Never modifies third-party JARs, never disguises {@link StrataGenerator} as a vanilla
 * {@code NoiseBasedChunkGenerator}, and explicitly rejects height tiers exceeding Voxy's 8-bit
 * signed section range ({@code [-4096..4095]}).</p>
 */
public final class StrataVoxyBridge {
    private static final AtomicBoolean INITIALIZED = new AtomicBoolean(false);
    private static final ConcurrentHashMap<ServerLevel, StrataVoxyBridge> ACTIVE = new ConcurrentHashMap<>();

    private static final AtomicLong SESSIONS_CREATED = new AtomicLong();
    private static final AtomicLong REJECTED_HEIGHT = new AtomicLong();
    private static final AtomicLong TILES_BUILT = new AtomicLong();
    private static final AtomicLong COLUMNS_EMITTED = new AtomicLong();
    private static final AtomicLong TILES_CANCELLED = new AtomicLong();
    private static final AtomicInteger INITIAL_LOGS = new AtomicInteger();

    private static final boolean PROXY_FEATURES_ENABLED =
        !"false".equalsIgnoreCase(System.getProperty("stratafront.voxy.proxyFeatures", "true"));

    private final ServerLevel level;
    private final StrataVoxySeedGenContract.TerrainSource source;
    private final int minY;
    private final int maxYExclusive;
    private final int height;
    private final long seed;
    private final Map<BiomeKind, Holder<Biome>> biomeHolders;
    private final Holder<Biome> fallbackBiome;
    private final AtomicBoolean closed = new AtomicBoolean(false);
    private final ThreadLocal<ColumnSpans> scratchSpans;

    private StrataVoxyBridge(
        ServerLevel level,
        StrataVoxySeedGenContract.TerrainSource source,
        Map<BiomeKind, Holder<Biome>> biomeHolders,
        Holder<Biome> fallbackBiome
    ) {
        this.level = level;
        this.source = source;
        this.minY = source.descriptor().minY();
        this.maxYExclusive = source.descriptor().maxYExclusive();
        this.height = maxYExclusive - minY;
        this.seed = source.seed();
        this.biomeHolders = biomeHolders;
        this.fallbackBiome = fallbackBiome;
        this.scratchSpans = ThreadLocal.withInitial(() -> new ColumnSpans(0, 15, height));
    }

    public static void initialize() {
        if (!INITIALIZED.compareAndSet(false, true)) {
            return;
        }
        ServerLifecycleEvents.SERVER_STOPPING.register(server -> closeAll("server stopping"));
        ServerLevelEvents.UNLOAD.register((server, world) -> {
            StrataVoxyBridge removed = ACTIVE.remove(world);
            if (removed != null) {
                removed.close();
            }
        });
        Stratafront.LOGGER.info("[StrataFront VoxySeedGen] Registered optional Voxy SeedGen bridge lifecycle hooks.");
    }

    public static StrataVoxyBridge createForLevel(ServerLevel level) {
        if (level == null || !(level.getChunkSource().getGenerator() instanceof StrataGenerator generator)) {
            return null;
        }
        int minY = level.getMinY();
        int maxYExclusive = minY + level.getHeight();
        if (!StrataVoxySeedGenContract.isWithinVoxyYBounds(minY, maxYExclusive)) {
            REJECTED_HEIGHT.incrementAndGet();
            Stratafront.LOGGER.warn(
                "[StrataFront VoxySeedGen] Declining SeedGen bridge for {} (y=[{}..{}]): "
                    + "exceeds Voxy 8-bit signed section Y range [-4096..4095]. "
                    + "Voxy SeedGen will stand down safely while Voxy renders loaded chunks.",
                level.dimension().identifier(), minY, maxYExclusive - 1
            );
            return null;
        }

        Registry<Biome> biomeRegistry = level.registryAccess().lookupOrThrow(Registries.BIOME);
        EnumMap<BiomeKind, Holder<Biome>> resolved = new EnumMap<>(BiomeKind.class);
        for (BiomeKind kind : BiomeKind.values()) {
            ResourceKey<Biome> key = ResourceKey.create(Registries.BIOME, Identifier.parse(kind.id()));
            biomeRegistry.get(key).ifPresent(holder -> resolved.put(kind, holder));
        }
        Holder<Biome> fallback = resolved.getOrDefault(
            BiomeKind.PLAINS,
            biomeRegistry.get(ResourceKey.create(Registries.BIOME, Identifier.withDefaultNamespace("plains")))
                .orElseThrow()
        );
        Map<BiomeKind, Holder<Biome>> biomeHolders = Map.copyOf(resolved);

        TerrainEngine terrain = generator.terrain(level.getSeed());
        StrataLodSurfaceDecorator decorator = (PROXY_FEATURES_ENABLED && terrain != null)
            ? new StrataLodSurfaceDecorator(level, terrain, biomeHolders, fallback)
            : null;
        StrataSurfaceProvider provider = StrataSurfaceProvider.forEngine(
            level.dimension().identifier().toString(), terrain
        );
        StrataVoxySeedGenContract.TerrainSource source = StrataVoxySeedGenContract.wrapProvider(provider, decorator);

        StrataVoxyBridge bridge = new StrataVoxyBridge(level, source, biomeHolders, fallback);
        StrataVoxyBridge previous = ACTIVE.put(level, bridge);
        if (previous != null) {
            previous.close();
        }
        SESSIONS_CREATED.incrementAndGet();
        Stratafront.LOGGER.info(
            "[StrataFront VoxySeedGen] Activated StrataFront surface source for {} (Voxy SeedGen 0.3.1 bridge, proxyFeatures={})",
            provider.identity().toSafeString(), decorator != null
        );
        return bridge;
    }

    public long seed() {
        return seed;
    }

    public int minY() {
        return minY;
    }

    public int maxYExclusive() {
        return maxYExclusive;
    }

    public boolean buildTile(int x0, int z0, int size, int stride, SeedTerrain.ColumnSink sink) {
        if (closed.get() || Thread.currentThread().isInterrupted()) {
            TILES_CANCELLED.incrementAndGet();
            return false;
        }
        if (INITIAL_LOGS.getAndIncrement() < 5) {
            Stratafront.LOGGER.info(
                "[StrataFront VoxySeedGen] buildTile origin=({},{}) size={} stride={} closed={}",
                x0, z0, size, stride, closed.get()
            );
        }

        ColumnSpans columnSpans = scratchSpans.get();
        boolean built;
        try {
            built = source.buildTile(
                x0, z0, size, stride,
                () -> closed.get() || Thread.currentThread().isInterrupted(),
                new StrataVoxySeedGenContract.TileSpanSink() {
                    @Override
                    public boolean wantsChunk(int chunkX, int chunkZ) {
                        return sink.wantsChunk(chunkX, chunkZ);
                    }

                    @Override
                    public void acceptColumn(int blockX, int blockZ, int step, List<StrataVoxySeedGenContract.VerticalSpan> spans) {
                        columnSpans.clear();
                        for (int i = 0; i < spans.size(); i++) {
                            StrataVoxySeedGenContract.VerticalSpan s = spans.get(i);
                            Holder<Biome> biomeHolder = biomeHolders.getOrDefault(s.biome(), fallbackBiome);
                            columnSpans.add(s.relBottomY(), s.relTopY(), s.state(), biomeHolder, s.blockLight(), s.skyLight());
                        }
                        sink.column(blockX, blockZ, step, columnSpans);
                        COLUMNS_EMITTED.incrementAndGet();
                    }

                    @Override
                    public void chunkFinished(int chunkX, int chunkZ) {
                        sink.chunkFinished(chunkX, chunkZ);
                    }
                }
            );
        } finally {
            if (closed.get()) {
                scratchSpans.remove();
            }
        }
        if (built) {
            TILES_BUILT.incrementAndGet();
        } else {
            TILES_CANCELLED.incrementAndGet();
        }
        return built;
    }

    public void close() {
        if (closed.compareAndSet(false, true)) {
            ACTIVE.remove(level, this);
            scratchSpans.remove();
            source.close();
        }
    }

    private static void closeAll(String reason) {
        for (Map.Entry<ServerLevel, StrataVoxyBridge> entry : ACTIVE.entrySet()) {
            if (ACTIVE.remove(entry.getKey(), entry.getValue())) {
                entry.getValue().close();
            }
        }
        if (SESSIONS_CREATED.get() > 0) {
            Stratafront.LOGGER.info(
                "[StrataFront VoxySeedGen] Closed bridges ({}); stats: {}", reason, diagnosticsSummary()
            );
        }
    }

    public static String diagnosticsSummary() {
        return "sessions=" + SESSIONS_CREATED.get()
            + " tilesBuilt=" + TILES_BUILT.get()
            + " columns=" + COLUMNS_EMITTED.get()
            + " cancelled=" + TILES_CANCELLED.get()
            + " rejectedHeight=" + REJECTED_HEIGHT.get();
    }

    public static long tilesBuilt() { return TILES_BUILT.get(); }
    public static long columnsEmitted() { return COLUMNS_EMITTED.get(); }
    public static long sessionsCreated() { return SESSIONS_CREATED.get(); }
}
