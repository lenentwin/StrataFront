package dev.stratafront.client;

import dev.stratafront.Stratafront;
import dev.stratafront.net.RegionalAtmospherePayloads;
import dev.stratafront.terrain.RegionalBiomes;
import dev.stratafront.terrain.RegionalHabitat;
import dev.stratafront.terrain.TerrainEngine;
import dev.stratafront.terrain.TerrainSettings;
import dev.stratafront.world.StrataGenerator;
import java.lang.ref.WeakReference;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Queue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.function.LongFunction;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.ReportedException;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.renderer.BiomeColors;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.core.Holder;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BiomeTags;
import net.minecraft.world.attribute.EnvironmentAttributes;
import net.minecraft.world.attribute.EnvironmentAttributeSystem.Builder;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.ColorResolver;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.phys.Vec3;

public final class RegionalAtmosphere {
    private RegionalAtmosphere() {
    }

    static final int MAX_STEPPE_CHUNKS = 4096;

    private static volatile java.lang.reflect.Method irisInUseMethod;
    private static volatile Object irisApiInstance;
    private static volatile boolean irisProbed;
    private static volatile boolean irisWarnedInvoke;
    private static volatile TerrainEngine activeRegionalTerrain;
    private static volatile WeakReference<Object> activeRemoteSession;
    private static volatile boolean remoteRegional;
    private static volatile boolean remoteOcean;
    private static final ConcurrentHashMap<Long, byte[]> REMOTE_STEPPE_CHUNKS = new ConcurrentHashMap<>();
    private static final Queue<Long> REMOTE_STEPPE_ORDER = new ConcurrentLinkedQueue<>();

    public static int tintGrassColor(double x, double z, int baseRgb) {
        double w = steppeWeightAt(x, z);
        return w <= 0.001 ? baseRgb : RegionalAtmospherePalette.tintSteppeGrass(baseRgb, w);
    }

    static int tintFoliageColor(double x, double z, int baseRgb) {
        double w = steppeWeightAt(x, z);
        return w <= 0.001 ? baseRgb : RegionalAtmospherePalette.tintSteppeFoliage(baseRgb, w);
    }

    static int tintWaterColor(double x, double z, int baseRgb) {
        if (!Double.isFinite(x) || !Double.isFinite(z)) {
            return baseRgb;
        }
        TerrainEngine terrain = activeRegionalTerrain;
        if (terrain == null || !terrain.settings().isV4OrLater()) {
            return baseRgb;
        }
        int bx = (int) Math.floor(x);
        int bz = (int) Math.floor(z);
        double w = terrain.glacialWaterTintWeight(bx, bz, terrain.sample(bx, bz));
        return w <= 0.05 ? baseRgb : RegionalAtmospherePalette.tintGlacialWater(baseRgb, w);
    }

    private static double steppeWeightAt(double x, double z) {
        if (!Double.isFinite(x) || !Double.isFinite(z)) {
            return 0.0;
        }
        TerrainEngine terrain = activeRegionalTerrain;
        if (terrain != null) {
            if (terrain.settings().regionalBiomesEnabled()) {
                return 0.0;
            }
            return RegionalHabitat.steppeYellowing(terrain, terrain.seed(), (int)Math.floor(x), (int)Math.floor(z));
        }
        if (!remoteRegional || REMOTE_STEPPE_CHUNKS.isEmpty()) {
            return 0.0;
        }
        return interpolateSteppeGrid(x, z, REMOTE_STEPPE_CHUNKS::get);
    }

    public static double interpolateSteppeGrid(double x, double z, LongFunction<byte[]> chunkLookup) {
        double fx = (x - 2.0) * 0.25;
        double fz = (z - 2.0) * 0.25;
        int qx0 = (int)Math.floor(fx);
        int qz0 = (int)Math.floor(fz);
        double tx = fx - qx0;
        double tz = fz - qz0;
        double c00 = sampleSteppeCell(qx0, qz0, chunkLookup);
        double c10 = sampleSteppeCell(qx0 + 1, qz0, chunkLookup);
        double c01 = sampleSteppeCell(qx0, qz0 + 1, chunkLookup);
        double c11 = sampleSteppeCell(qx0 + 1, qz0 + 1, chunkLookup);
        double top = c00 + (c10 - c00) * tx;
        double bot = c01 + (c11 - c01) * tx;
        return (top + (bot - top) * tz) / 255.0;
    }

    private static double sampleSteppeCell(int qx, int qz, LongFunction<byte[]> chunkLookup) {
        int cx = qx >> 2;
        int cz = qz >> 2;
        byte[] grid = chunkLookup.apply(ChunkPos.pack(cx, cz));
        if (grid == null || grid.length != RegionalAtmospherePayloads.STEPPE_GRID_BYTES) {
            return 0.0;
        }
        int lx = qx & 3;
        int lz = qz & 3;
        return grid[lx + lz * RegionalAtmospherePayloads.STEPPE_GRID_SIDE] & 0xFF;
    }

    public static void applyRemoteConfig(boolean regionalIdentity, boolean oceanRework) {
        remoteRegional = regionalIdentity;
        remoteOcean = oceanRework;
        if (!regionalIdentity) {
            clearRemoteSteppeCache();
        }
    }

    public static void putRemoteSteppeChunk(int chunkX, int chunkZ, byte[] grid16) {
        if (grid16 == null || grid16.length != RegionalAtmospherePayloads.STEPPE_GRID_BYTES) {
            return;
        }
        long key = ChunkPos.pack(chunkX, chunkZ);
        byte[] previous = REMOTE_STEPPE_CHUNKS.put(key, grid16.clone());
        if (previous == null) {
            REMOTE_STEPPE_ORDER.add(key);
            while (REMOTE_STEPPE_CHUNKS.size() > MAX_STEPPE_CHUNKS) {
                Long oldest = REMOTE_STEPPE_ORDER.poll();
                if (oldest == null) {
                    break;
                }
                REMOTE_STEPPE_CHUNKS.remove(oldest);
            }
        }
    }

    public static int remoteSteppeCacheSize() {
        return REMOTE_STEPPE_CHUNKS.size();
    }

    static boolean isRemoteRegional() {
        return remoteRegional;
    }

    static boolean isRemoteOcean() {
        return remoteOcean;
    }

    private static void clearRemoteSteppeCache() {
        REMOTE_STEPPE_CHUNKS.clear();
        REMOTE_STEPPE_ORDER.clear();
    }

    public static void clearState() {
        activeRegionalTerrain = null;
        activeRemoteSession = null;
        remoteRegional = false;
        remoteOcean = false;
        clearRemoteSteppeCache();
    }

    /**
     * Reconciles remote SMP atmosphere state when a new Overworld {@code ClientLevel} attaches.
     * Preserves synced flags &amp; steppe cache across same-session Overworld death/respawn, while
     * clearing stale state whenever the client switches to a new server/proxy session.
     */
    static void reconcileRemoteSession(Object sessionIdentity) {
        Object prev = activeRemoteSession == null ? null : activeRemoteSession.get();
        if (prev != sessionIdentity || sessionIdentity == null) {
            clearState();
            if (sessionIdentity != null) {
                activeRemoteSession = new WeakReference<>(sessionIdentity);
            }
        } else {
            activeRegionalTerrain = null;
        }
    }

    public static void clearActiveTerrain() {
        clearState();
    }

    private static boolean isIrisShaderPackActive(FabricLoader loader) {
        if (!loader.isModLoaded("iris")) {
            return false;
        }
        if (!irisProbed) {
            try {
                Class<?> apiClass = Class.forName("net.irisshaders.iris.api.v0.IrisApi");
                irisApiInstance = apiClass.getMethod("getInstance").invoke(null);
                irisInUseMethod = apiClass.getMethod("isShaderPackInUse");
            } catch (Throwable t) {
                irisApiInstance = null;
                irisInUseMethod = null;
                Stratafront.LOGGER.warn("[StrataFront] Failed to probe Iris shaderpack API; yielding atmosphere fallback to Iris.", t);
            } finally {
                irisProbed = true;
            }
        }
        if (irisInUseMethod == null || irisApiInstance == null) {
            // Conservative fallback if Iris API shape changes: yield to Iris.
            return true;
        }
        try {
            return Boolean.TRUE.equals(irisInUseMethod.invoke(irisApiInstance));
        } catch (Throwable t) {
            if (!irisWarnedInvoke) {
                irisWarnedInvoke = true;
                Stratafront.LOGGER.warn("[StrataFront] IrisApi.isShaderPackInUse() failed; yielding atmosphere fallback to Iris.", t);
            }
            return true;
        }
    }

    public static RegionalAtmosphere.Context attach(ClientLevel level, ClientPacketListener listener, Builder layers) {
        if (layers == null || listener == null || !Level.OVERWORLD.equals(level.dimension())) {
            clearState();
            return null;
        }
        FabricLoader loader = FabricLoader.getInstance();
        boolean irisLoaded = loader.isModLoaded("iris");
        boolean blockTints = !loader.isModLoaded("sodium") && !irisLoaded;
        Registry<Biome> registry = (Registry<Biome>)level.registryAccess().lookup(Registries.BIOME).orElse(null);
        if (registry == null) {
            clearState();
            return null;
        }
        IdentityHashMap<Biome, RegionalAtmospherePalette.Climate> climates = new IdentityHashMap<>();
        registry.listElements().forEach(holder -> {
            // Native regional biomes bake their own MC 26.3 visual attributes and grass/foliage/water palettes;
            // omitting them avoids double-tinting on vanilla, Sodium/Iris, and remote SMP clients without wire changes.
            if (isNativeRegionalBiome(holder)) {
                return;
            }
            climates.put((Biome)holder.value(), climate(holder));
        });
        if (climates.isEmpty()) {
            clearState();
            return null;
        }

        if (listener.getConnection().isMemoryConnection()) {
            activeRemoteSession = null;
            remoteRegional = false;
            remoteOcean = false;
            clearRemoteSteppeCache();
            Minecraft minecraft = Minecraft.getInstance();
            IntegratedServer integrated = minecraft == null ? null : minecraft.getSingleplayerServer();
            ServerLevel serverLevel = integrated == null ? null : integrated.getLevel(level.dimension());
            if (serverLevel != null && serverLevel.getChunkSource().getGenerator() instanceof StrataGenerator generator) {
                TerrainSettings settings = generator.settings();
                boolean regional = settings.regionalIdentityEnabled();
                boolean ocean = settings.oceanReworkEnabled();
                boolean v4 = settings.isV4OrLater();
                activeRegionalTerrain = (regional || v4) ? generator.terrain(serverLevel.getSeed()) : null;
                if (!RegionalAtmospherePalette.allows(true, regional, ocean, false) && !v4) {
                    return null;
                }
                RegionalAtmosphere.Context ctx = new RegionalAtmosphere.Context(
                    Collections.unmodifiableMap(climates), regional, ocean, v4, blockTints, false
                );
                addEnvironmentLayers(layers, level, ctx, loader, irisLoaded, regional, ocean, false);
                return ctx;
            } else {
                activeRegionalTerrain = null;
                return null;
            }
        }

        // Seed-safe multiplayer path: preserve synced config across same-listener Overworld respawns,
        // reset stale remote state on new connections / proxy server switches, and register dynamic layers.
        reconcileRemoteSession(listener);
        RegionalAtmosphere.Context ctx = new RegionalAtmosphere.Context(
            Collections.unmodifiableMap(climates), true, true, false, blockTints, true
        );
        addEnvironmentLayers(layers, level, ctx, loader, irisLoaded, true, true, true);
        return ctx;
    }

    private static void addEnvironmentLayers(
        Builder layers,
        ClientLevel level,
        RegionalAtmosphere.Context ctx,
        FabricLoader loader,
        boolean irisLoaded,
        boolean regional,
        boolean ocean,
        boolean dynamicRemote
    ) {
        if (regional) {
            layers.addPositionalLayer(
                EnvironmentAttributes.SKY_COLOR,
                (base, pos, lerp) -> (dynamicRemote && !remoteRegional) || (irisLoaded && isIrisShaderPackActive(loader))
                    ? base
                    : RegionalAtmospherePalette.tint(base, RegionalAtmospherePalette.Surface.SKY, ctx.loadedClimate(level, pos))
            );
            layers.addPositionalLayer(
                EnvironmentAttributes.FOG_COLOR,
                (base, pos, lerp) -> (dynamicRemote && !remoteRegional) || (irisLoaded && isIrisShaderPackActive(loader))
                    ? base
                    : RegionalAtmospherePalette.tint(base, RegionalAtmospherePalette.Surface.AIR_FOG, ctx.loadedClimate(level, pos))
            );
        }

        if (ocean) {
            layers.addPositionalLayer(
                EnvironmentAttributes.WATER_FOG_COLOR,
                (base, pos, lerp) -> (dynamicRemote && !remoteOcean) || (irisLoaded && isIrisShaderPackActive(loader))
                    ? base
                    : RegionalAtmospherePalette.tint(base, RegionalAtmospherePalette.Surface.WATER_FOG, ctx.loadedClimate(level, pos))
            );
        }
    }

    static boolean isNativeRegionalBiome(Holder<Biome> holder) {
        return holder != null && holder.unwrapKey()
            .map(key -> {
                if (!"stratafront_wgo".equals(key.identifier().getNamespace())) return false;
                String path = key.identifier().getPath();
                return RegionalBiomes.isRegionalBiomeKey(path)
                    || "alpine_valley".equals(path)
                    || "alpine_crags".equals(path)
                    || "yellowstone_basin".equals(path)
                    || "salt_desert".equals(path);
            })
            .orElse(false);
    }

    private static RegionalAtmospherePalette.Climate climate(Holder<Biome> holder) {
        Biome biome = (Biome)holder.value();
        double wet = !holder.is(Biomes.SWAMP) && !holder.is(Biomes.MANGROVE_SWAMP) && !holder.is(BiomeTags.IS_JUNGLE)
            ? (
                !holder.is(Biomes.DESERT) && !holder.is(BiomeTags.IS_BADLANDS)
                    ? (holder.is(BiomeTags.IS_SAVANNA) ? -0.49 : (holder.is(BiomeTags.IS_FOREST) ? 0.14 : 0.0))
                    : -0.32
            )
            : 0.56;
        return RegionalAtmospherePalette.Climate.fromBiome(biome.getBaseTemperature(), biome.hasPrecipitation(), wet, holder.is(BiomeTags.IS_OCEAN));
    }

    public static final class Context {
        private final Map<Biome, RegionalAtmospherePalette.Climate> climates;
        private final boolean dynamicRemote;
        private final boolean oceanTint;
        private final boolean v4WaterTint;
        private final ColorResolver grass;
        private final ColorResolver foliage;
        private final ColorResolver dryFoliage;
        private final ColorResolver water;

        Context(
            Map<Biome, RegionalAtmospherePalette.Climate> climates,
            boolean regional,
            boolean ocean,
            boolean v4,
            boolean blockTints,
            boolean dynamicRemote
        ) {
            this.climates = climates;
            this.dynamicRemote = dynamicRemote;
            this.oceanTint = ocean;
            this.v4WaterTint = v4;
            this.grass = blockTints && regional
                ? this.wrap(BiomeColors.GRASS_COLOR_RESOLVER, RegionalAtmospherePalette.Surface.GRASS, true, false)
                : BiomeColors.GRASS_COLOR_RESOLVER;
            this.foliage = blockTints && regional
                ? this.wrap(BiomeColors.FOLIAGE_COLOR_RESOLVER, RegionalAtmospherePalette.Surface.LEAVES, true, true)
                : BiomeColors.FOLIAGE_COLOR_RESOLVER;
            this.dryFoliage = blockTints && regional
                ? this.wrap(BiomeColors.DRY_FOLIAGE_COLOR_RESOLVER, RegionalAtmospherePalette.Surface.DRY_LEAVES, true, false)
                : BiomeColors.DRY_FOLIAGE_COLOR_RESOLVER;
            this.water = blockTints && (ocean || v4)
                ? this.wrap(BiomeColors.WATER_COLOR_RESOLVER, RegionalAtmospherePalette.Surface.WATER, false, false)
                : BiomeColors.WATER_COLOR_RESOLVER;
        }

        public ColorResolver resolver(ColorResolver original) {
            if (original == BiomeColors.GRASS_COLOR_RESOLVER) {
                return this.grass;
            } else if (original == BiomeColors.FOLIAGE_COLOR_RESOLVER) {
                return this.foliage;
            } else if (original == BiomeColors.DRY_FOLIAGE_COLOR_RESOLVER) {
                return this.dryFoliage;
            } else {
                return original == BiomeColors.WATER_COLOR_RESOLVER ? this.water : original;
            }
        }

        private ColorResolver wrap(
            ColorResolver original, RegionalAtmospherePalette.Surface surface, boolean regionalLayer, boolean steppeFoliage
        ) {
            return (biome, x, z) -> {
                int base = original.getColor(biome, x, z);
                boolean isWater = surface == RegionalAtmospherePalette.Surface.WATER;
                if (this.dynamicRemote) {
                    if (regionalLayer && !remoteRegional) {
                        return base;
                    }
                    if (!regionalLayer && !remoteOcean && !this.v4WaterTint) {
                        return base;
                    }
                }
                RegionalAtmospherePalette.Climate k = this.climates.get(biome);
                boolean applyPalette = k != null && (!isWater || (this.dynamicRemote ? remoteOcean : this.oceanTint));
                int tinted = applyPalette ? RegionalAtmospherePalette.tint(base, surface, k) : base;
                if (steppeFoliage && k != null) {
                    return tintFoliageColor(x, z, tinted);
                }
                if (isWater && this.v4WaterTint) {
                    return tintWaterColor(x, z, tinted);
                }
                return tinted;
            };
        }

        private RegionalAtmospherePalette.Climate loadedClimate(ClientLevel level, Vec3 pos) {
            if (Double.isFinite(pos.x) && Double.isFinite(pos.y) && Double.isFinite(pos.z)) {
                int x = quartBase(pos.x);
                int y = quartBase(pos.y);
                int z = quartBase(pos.z);
                double a = RegionalAtmospherePalette.spatialWeight(pos.x);
                double b = RegionalAtmospherePalette.spatialWeight(pos.z);
                double c = RegionalAtmospherePalette.spatialWeight(pos.y);
                return RegionalAtmospherePalette.Climate.mix(
                    RegionalAtmospherePalette.Climate.mix(this.loadedClimate(level, x, y, z, c), this.loadedClimate(level, x + 1, y, z, c), a),
                    RegionalAtmospherePalette.Climate.mix(this.loadedClimate(level, x, y, z + 1, c), this.loadedClimate(level, x + 1, y, z + 1, c), a),
                    b
                );
            } else {
                return RegionalAtmospherePalette.Climate.NEUTRAL;
            }
        }

        private static int quartBase(double block) {
            return (int)Math.floor((block - 2.0) * 0.25);
        }

        private RegionalAtmospherePalette.Climate loadedClimate(ClientLevel level, int qx, int qy, int qz, double heightBlend) {
            LevelChunk chunk = level.getChunkSource().getChunk(qx >> 2, qz >> 2, ChunkStatus.FULL, false);
            if (chunk == null) {
                return RegionalAtmospherePalette.Climate.NEUTRAL;
            }

            try {
                RegionalAtmospherePalette.Climate down = this.climates
                    .getOrDefault(chunk.getNoiseBiome(qx, qy, qz).value(), RegionalAtmospherePalette.Climate.NEUTRAL);
                RegionalAtmospherePalette.Climate up = this.climates
                    .getOrDefault(chunk.getNoiseBiome(qx, qy + 1, qz).value(), RegionalAtmospherePalette.Climate.NEUTRAL);
                return RegionalAtmospherePalette.Climate.mix(down, up, heightBlend);
            } catch (ReportedException absentDuringSwap) {
                return RegionalAtmospherePalette.Climate.NEUTRAL;
            }
        }
    }
}
