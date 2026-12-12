package dev.stratafront.world;

import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dev.stratafront.Stratafront;
import dev.stratafront.terrain.BiomeKind;
import dev.stratafront.terrain.TerrainEngine;
import dev.stratafront.terrain.TerrainSettings;
import dev.stratafront.terrain.WorldBounds;
import java.util.EnumMap;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderGetter;
import net.minecraft.core.QuartPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.RegistryOps;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeResolver;
import net.minecraft.world.level.biome.BiomeSource;
import net.minecraft.world.level.biome.Climate;

public final class StrataBiomeSource extends BiomeSource {
    public static final MapCodec<StrataBiomeSource> CODEC = RecordCodecBuilder.mapCodec(instance -> instance.group(
        RegistryOps.<Biome, StrataBiomeSource>retrieveGetter(Registries.BIOME),
        TerrainSettings.CODEC.optionalFieldOf("settings").forGetter(source -> Optional.of(source.settings()))
    ).apply(instance, (registry, settings) -> new StrataBiomeSource(
        registry,
        settings.orElseGet(() -> TerrainSettings.defaults().withAlgorithmVersion(TerrainSettings.LEGACY_ALGORITHM_VERSION))
    )));

    private final HolderGetter<Biome> registry;
    private final TerrainSettings settings;
    private final Map<BiomeKind, Holder<Biome>> biomes;
    private volatile SeededTerrain cachedTerrain;
    private volatile WorldBounds bounds = TerrainEngine.DEFAULT_BOUNDS;
    private volatile Holder<net.minecraft.world.level.dimension.DimensionType> pendingDimension;

    public StrataBiomeSource(HolderGetter<Biome> registry, TerrainSettings settings) {
        this.registry = registry;
        this.settings = settings;
        Map<BiomeKind, Holder<Biome>> found = new EnumMap<>(BiomeKind.class);
        for (BiomeKind biome : BiomeKind.values()) {
            ResourceKey<Biome> key = ResourceKey.create(Registries.BIOME, Identifier.parse(biome.id()));
            found.put(biome, registry.getOrThrow(key));
        }
        biomes = Map.copyOf(found);
    }

    public TerrainSettings settings() {
        return settings;
    }

    public StrataBiomeSource withSettings(TerrainSettings updated) {
        var copy = new StrataBiomeSource(registry, updated);
        copy.bounds = bounds();
        copy.pendingDimension = pendingDimension;
        return copy;
    }

    WorldBounds bounds() {
        resolvePendingDimension();
        return bounds;
    }

    void bindDimensionHolder(Holder<net.minecraft.world.level.dimension.DimensionType> holder) {
        if (holder == null) return;
        if (holder.isBound()) {
            var type = holder.value();
            bindBounds(new WorldBounds(type.minY(), type.minY() + type.height(), TerrainEngine.SEA_LEVEL));
            pendingDimension = null;
        } else {
            pendingDimension = holder;
        }
    }

    private void resolvePendingDimension() {
        var holder = pendingDimension;
        if (holder != null && holder.isBound()) {
            var type = holder.value();
            bindBounds(new WorldBounds(type.minY(), type.minY() + type.height(), TerrainEngine.SEA_LEVEL));
            pendingDimension = null;
        }
    }

    synchronized void bindBounds(WorldBounds updated) {
        if (updated.equals(bounds)) return;
        cachedTerrain = null;
        bounds = updated;
    }

    public TerrainEngine terrain(long seed) {
        resolvePendingDimension();
        SeededTerrain cached = cachedTerrain;
        if (cached != null && cached.seed() == seed) {
            return cached.terrain();
        }
        synchronized (this) {
            resolvePendingDimension();
            cached = cachedTerrain;
            if (cached == null || cached.seed() != seed) {
                if (settings.isLegacyAlgorithmVersion()) {
                    Stratafront.LOGGER.info(
                        "Loaded legacy StrataFront world without algorithm_version; existing chunks are preserved unchanged and newly generated chunks use algorithm v{}.",
                        TerrainSettings.CURRENT_ALGORITHM_VERSION
                    );
                }
                cached = new SeededTerrain(seed, new TerrainEngine(seed, settings, bounds));
                cachedTerrain = cached;
            }
            return cached.terrain();
        }
    }

    @Override
    protected MapCodec<? extends BiomeSource> codec() {
        return CODEC;
    }

    @Override
    protected Stream<Holder<Biome>> collectPossibleBiomes() {
        return biomes.values().stream().distinct();
    }

    @Override
    public BiomeResolver createResolver(Climate.Sampler sampler) {
        TerrainEngine engine = terrain(((SeededSampler) (Object) sampler).stratafront$getSeed());
        return (quartX, quartY, quartZ) -> biomeAt(engine, quartX, quartZ);
    }

    @Override
    public BiomeResolver createResolverForChunk(
        Climate.Sampler sampler, int minX, int minY, int minZ, int sizeX, int sizeY, int sizeZ
    ) {
        TerrainEngine engine = terrain(((SeededSampler) (Object) sampler).stratafront$getSeed());
        @SuppressWarnings("unchecked")
        Holder<Biome>[] columns = (Holder<Biome>[]) new Holder<?>[sizeX * sizeZ];
        for (int z = 0; z < sizeZ; z++) {
            for (int x = 0; x < sizeX; x++) {
                columns[z * sizeX + x] = biomeAt(engine, minX + x, minZ + z);
            }
        }
        return (x, y, z) -> {
            int localX = x - minX;
            int localZ = z - minZ;
            if (localX >= 0 && localX < sizeX && localZ >= 0 && localZ < sizeZ) {
                return columns[localZ * sizeX + localX];
            }
            return biomeAt(engine, x, z);
        };
    }

    private Holder<Biome> biomeAt(TerrainEngine terrain, int quartX, int quartZ) {
        return biomes.get(terrain.sample(QuartPos.toBlock(quartX), QuartPos.toBlock(quartZ)).biome());
    }

    private record SeededTerrain(long seed, TerrainEngine terrain) {}
}
