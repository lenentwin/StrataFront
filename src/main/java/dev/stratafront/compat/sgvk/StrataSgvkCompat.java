package dev.stratafront.compat.sgvk;

import dev.stratafront.Stratafront;
import dev.stratafront.world.StrataGenerator;
import java.lang.reflect.Proxy;
import java.util.Collection;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLevelEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.minecraft.server.level.ServerLevel;

/**
 * Full native SeedGen Vulkanite (SGVK) integration controller for StrataFront.
 *
 * <p>Loaded strictly when {@code sgvulkanite} is present at runtime. Installs a native
 * {@link StrataSgvkTerrainSource} directly into SGVK's {@code LodSession} (and side sessions)
 * on the client and provides direct tile generation to SGVK's {@code LodServer} on dedicated
 * multiplayer servers, bypassing SGVK's slow chunk-learning fallback while delivering exact
 * surface strata, caves, sloped water, exact 3D custom trees, shrubs, grass, regional plants,
 * wetland/riparian/marine flora, structures, and regional biome tints.</p>
 */
public final class StrataSgvkCompat {
    private static final AtomicBoolean INITIALIZED = new AtomicBoolean(false);
    private static final AtomicBoolean CLIENT_INITIALIZED = new AtomicBoolean(false);
    private static final AtomicBoolean SERVER_ACTIVE = new AtomicBoolean(true);
    private static final Stats STATS = new Stats();

    // Active client session -> installed proxy (synchronized identity map)
    private static final Map<Object, StrataSgvkTerrainSource> BOUND_SESSIONS =
        Collections.synchronizedMap(new IdentityHashMap<>());

    // Active dedicated-server level -> tile builder
    private static final ConcurrentHashMap<ServerLevel, StrataSgvkTerrainSource> SERVER_SOURCES =
        new ConcurrentHashMap<>();

    private StrataSgvkCompat() {
    }

    public static void initialize() {
        if (!INITIALIZED.compareAndSet(false, true)) {
            return;
        }
        SgvkReflect reflect = SgvkReflect.get();
        if (reflect == null) {
            Stratafront.LOGGER.warn("[StrataFront SGVK] Could not bind SGVK runtime symbols; falling back to vanilla ChunkGenerator contract.");
            return;
        }
        ServerLifecycleEvents.SERVER_STARTING.register(server -> SERVER_ACTIVE.set(true));
        ServerLifecycleEvents.SERVER_STOPPING.register(server -> {
            SERVER_ACTIVE.set(false);
            closeAll("server stopping");
        });
        ServerLevelEvents.UNLOAD.register((server, world) -> {
            StrataSgvkTerrainSource removed = SERVER_SOURCES.remove(world);
            if (removed != null) {
                removed.close();
            }
        });
        Stratafront.LOGGER.info(
            "[StrataFront SGVK] Native SGVK bridge ready ({}).",
            reflect.describeBindings()
        );
    }

    /**
     * Called from {@code StratafrontClient.onInitializeClient()} when {@code sgvulkanite} is loaded.
     * Registers a lightweight per-tick watcher that binds our native {@code TerrainSource} into
     * any active SGVK {@code LodSession} running on a {@link StrataGenerator} world.
     */
    public static void initializeClient() {
        if (!CLIENT_INITIALIZED.compareAndSet(false, true)) {
            return;
        }
        initialize();
    }

    /**
     * Invoked each client tick from {@code StratafrontClient} when {@code sgvulkanite} is loaded.
     * Fast O(1) identity check when already bound to the active session.
     */
    public static void onClientTick() {
        SgvkReflect reflect = SgvkReflect.get();
        if (reflect == null) {
            return;
        }
        Object mainSession = reflect.currentSession();
        if (mainSession != null) {
            ensureSessionBound(reflect, mainSession);
        }
        Collection<Object> sides = reflect.sideSessions();
        if (!sides.isEmpty()) {
            for (Object side : sides) {
                if (side != null) {
                    ensureSessionBound(reflect, side);
                }
            }
        }
        if (!BOUND_SESSIONS.isEmpty()) {
            synchronized (BOUND_SESSIONS) {
                var it = BOUND_SESSIONS.entrySet().iterator();
                while (it.hasNext()) {
                    var entry = it.next();
                    Object s = entry.getKey();
                    if (s != mainSession && (sides.isEmpty() || !sides.contains(s))) {
                        entry.getValue().close();
                        it.remove();
                    }
                }
            }
        }
    }

    public static void onClientDisconnect() {
        closeAll("client disconnect");
    }

    private static void ensureSessionBound(SgvkReflect reflect, Object session) {
        Object currentGen = reflect.getSessionGenerator(session);
        if (currentGen != null && Proxy.isProxyClass(currentGen.getClass())
            && Proxy.getInvocationHandler(currentGen) instanceof StrataSgvkTerrainSource) {
            return;
        }

        ServerLevel level = reflect.getSessionServerLevel(session);
        if (level == null || !(level.getChunkSource().getGenerator() instanceof StrataGenerator strataGen)) {
            return;
        }

        synchronized (session) {
            Object existing = reflect.getSessionGenerator(session);
            if (existing != null && Proxy.isProxyClass(existing.getClass())
                && Proxy.getInvocationHandler(existing) instanceof StrataSgvkTerrainSource) {
                return;
            }

            boolean replacedNonNull = existing != null;
            StrataSgvkTileBuilder builder = new StrataSgvkTileBuilder(level, strataGen, reflect::isCavesEnabled);
            StrataSgvkTerrainSource handler = new StrataSgvkTerrainSource(reflect, builder, STATS);
            Object proxy = reflect.newTerrainSourceProxy(handler);
            try {
                synchronized (BOUND_SESSIONS) {
                    if (!SERVER_ACTIVE.get()) {
                        handler.close();
                        return;
                    }
                    reflect.setSessionGenerator(session, proxy);
                    BOUND_SESSIONS.put(session, handler);
                }
            } catch (Throwable t) {
                handler.close();
                Stratafront.LOGGER.error("[StrataFront SGVK] Failed to install native TerrainSource into LodSession", t);
                return;
            }

            // Stop any background fallback surface learner thread on the replaced generator
            reflect.interruptSurfaceLearner(session);

            if (existing instanceof AutoCloseable closeable) {
                try {
                    closeable.close();
                } catch (Throwable ignored) {
                }
            }

            if (replacedNonNull) {
                reflect.remakeAllTiles(session);
            }

            Stratafront.LOGGER.info(
                "[StrataFront SGVK] Attached native TerrainSource to {} (seed={}, y=[{}..{}], replacedExisting={}).",
                level.dimension().identifier(),
                level.getSeed(),
                level.getMinY(),
                level.getMinY() + level.getHeight() - 1,
                replacedNonNull
            );
        }
    }

    /**
     * Entry point called by {@link dev.stratafront.mixin.SgvkLodServerMixin} on dedicated servers
     * to fill SGVK's {@code ColumnBuffer} directly with native StrataFront terrain, trees, and flora.
     */
    public static boolean generateForServer(
        ServerLevel level, Object columnBuffer, Object blockIds, Object biomeTintPalette
    ) {
        if (!SERVER_ACTIVE.get() || level == null || !(level.getChunkSource().getGenerator() instanceof StrataGenerator strataGen)) {
            return false;
        }
        SgvkReflect reflect = SgvkReflect.get();
        if (reflect == null) {
            return false;
        }
        StrataSgvkTerrainSource source = SERVER_SOURCES.computeIfAbsent(level, lvl -> {
            StrataSgvkTileBuilder builder = new StrataSgvkTileBuilder(lvl, strataGen, reflect::isCavesEnabled, true);
            Stratafront.LOGGER.info(
                "[StrataFront SGVK] Attached native dedicated-server LodServer generator to {}.",
                lvl.dimension().identifier()
            );
            return new StrataSgvkTerrainSource(reflect, builder, STATS);
        });
        if (!SERVER_ACTIVE.get()) {
            if (SERVER_SOURCES.remove(level, source)) {
                source.close();
            }
            return false;
        }
        return source.generateInto(columnBuffer, blockIds, biomeTintPalette);
    }

    public static void closeAll(String reason) {
        synchronized (BOUND_SESSIONS) {
            for (StrataSgvkTerrainSource src : BOUND_SESSIONS.values()) {
                src.close();
            }
            BOUND_SESSIONS.clear();
        }
        for (Map.Entry<ServerLevel, StrataSgvkTerrainSource> entry : SERVER_SOURCES.entrySet()) {
            if (SERVER_SOURCES.remove(entry.getKey(), entry.getValue())) {
                entry.getValue().close();
            }
        }
        if (STATS.tilesBuilt() > 0) {
            Stratafront.LOGGER.info(
                "[StrataFront SGVK] Closed native bridge ({}): tiles={} (near={}, far={}), avgMs={}, treeVoxels={}, vegBlocks={}.",
                reason,
                STATS.tilesBuilt(),
                STATS.nearTiles(),
                STATS.farTiles(),
                String.format(java.util.Locale.ROOT, "%.2f", STATS.avgTileMillis()),
                STATS.treeVoxels(),
                STATS.vegetationBlocks()
            );
            STATS.reset();
        }
    }

    public static Stats stats() {
        return STATS;
    }

    public static final class Stats {
        private final AtomicLong nearTiles = new AtomicLong();
        private final AtomicLong farTiles = new AtomicLong();
        private final AtomicLong totalNanos = new AtomicLong();
        private final AtomicLong treeVoxels = new AtomicLong();
        private final AtomicLong vegBlocks = new AtomicLong();

        public void recordTile(int stride, long nanos) {
            if (stride <= 1) {
                this.nearTiles.incrementAndGet();
            } else {
                this.farTiles.incrementAndGet();
            }
            this.totalNanos.addAndGet(nanos);
        }

        public void recordFeatures(long treeVoxels, long vegBlocks) {
            if (treeVoxels > 0) {
                this.treeVoxels.addAndGet(treeVoxels);
            }
            if (vegBlocks > 0) {
                this.vegBlocks.addAndGet(vegBlocks);
            }
        }

        public long nearTiles() {
            return this.nearTiles.get();
        }

        public long farTiles() {
            return this.farTiles.get();
        }

        public long tilesBuilt() {
            return this.nearTiles.get() + this.farTiles.get();
        }

        public double avgTileMillis() {
            long n = tilesBuilt();
            return n <= 0 ? 0.0 : (this.totalNanos.get() / 1_000_000.0) / n;
        }

        public long treeVoxels() {
            return this.treeVoxels.get();
        }

        public long vegetationBlocks() {
            return this.vegBlocks.get();
        }

        public void reset() {
            this.nearTiles.set(0);
            this.farTiles.set(0);
            this.totalNanos.set(0);
            this.treeVoxels.set(0);
            this.vegBlocks.set(0);
        }
    }
}
