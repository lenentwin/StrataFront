package dev.stratafront.world;

import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dev.stratafront.Stratafront;
import dev.stratafront.terrain.BiomeKind;
import dev.stratafront.terrain.BiomeTransitions;
import dev.stratafront.terrain.RegionalBiomes;
import dev.stratafront.terrain.TerrainEngine;
import dev.stratafront.terrain.TerrainSettings;
import dev.stratafront.terrain.VerticalBiomes;
import dev.stratafront.terrain.WoodlandBiomes;
import dev.stratafront.terrain.WorldBounds;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReferenceArray;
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
    private final boolean vertical;
    private final boolean woodland;
    private final boolean surfaceOverlay;
    private volatile CaveBiomePalette palette;
    private volatile SeededTerrain cachedTerrain;
    private volatile WorldBounds bounds = TerrainEngine.DEFAULT_BOUNDS;
    private volatile Holder<net.minecraft.world.level.dimension.DimensionType> pendingDimension;

    public StrataBiomeSource(HolderGetter<Biome> registry, TerrainSettings settings) {
        this.registry = registry;
        this.settings = settings;
        this.vertical = VerticalBiomes.enabled(settings);
        Map<BiomeKind, Holder<Biome>> found = new EnumMap<>(BiomeKind.class);
        for (BiomeKind biome : BiomeKind.values()) {
            // Old sources need neither holder and must not advertise disabled children.
            if (WoodlandBiomes.isWoodland(biome) && !settings.woodlandBiomeEnabled(biome)) continue;
            if (RegionalBiomes.isRegionalBiome(biome) && !settings.regionalBiomesEnabled()) continue;
            if ((biome == BiomeKind.YELLOWSTONE_BASIN
                || biome == BiomeKind.SALT_DESERT
                || biome == BiomeKind.COLD_OCEAN
                || biome == BiomeKind.DEEP_COLD_OCEAN) && !settings.isV4OrLater()) continue;
            ResourceKey<Biome> key = ResourceKey.create(Registries.BIOME, Identifier.parse(biome.id()));
            found.put(biome, registry.getOrThrow(key));
        }
        biomes = Collections.unmodifiableMap(found);
        woodland = found.containsKey(BiomeKind.ALDER_CARR) || found.containsKey(BiomeKind.LARCH_WOODLAND);
        surfaceOverlay = woodland
            || (settings.regionalBiomesEnabled() && (settings.regionalIdentityEnabled() || settings.oceanReworkEnabled()));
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
        SeededTerrain previous = cachedTerrain;
        cachedTerrain = null;
        if (previous != null) {
            previous.terrain().clearCaches();
        }
        bounds = updated;
    }

    public TerrainEngine terrain(long seed) {
        if (settings.isFutureAlgorithmVersion()) {
            throw new IllegalStateException(
                "Unsupported StrataFront algorithm_version " + settings.algorithmVersion()
                    + " (max supported: v" + TerrainSettings.CURRENT_ALGORITHM_VERSION
                    + "). Please upgrade StrataFront to load this world."
            );
        }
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
                        "Loaded legacy StrataFront world without algorithm_version; existing chunks are preserved unchanged and newly generated chunks run in v{} compatibility mode.",
                        TerrainSettings.V1_ALGORITHM_VERSION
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
        Stream<Holder<Biome>> surface = Arrays.stream(BiomeKind.values()).map(biomes::get).filter(Objects::nonNull);
        return vertical ? Stream.concat(surface, cavePalette().available()).distinct() : surface.distinct();
    }

    private CaveBiomePalette cavePalette() {
        var ready = palette;
        if (ready != null) return ready;
        synchronized (this) {
            if (palette == null) palette = new CaveBiomePalette(registry, biomes);
            return palette;
        }
    }

    @Override
    public BiomeResolver createResolver(Climate.Sampler sampler) {
        long seed = ((SeededSampler) (Object) sampler).stratafront$getSeed();
        TerrainEngine engine = terrain(seed);
        if (!vertical && !surfaceOverlay) return (quartX, quartY, quartZ) -> biomeAt(engine, quartX, quartZ);

        // General resolvers also serve structure checks and /locate. Never walk
        // a cave graph just to answer a surface query. Bounded and resolver-local
        // so neither the seed nor the dimension can leak across snapshots.
        CaveBiomePalette available = vertical ? cavePalette() : null;
        AtomicReferenceArray<BiomeColumn> cache = new AtomicReferenceArray<>(64);
        int floor = vertical ? VerticalBiomes.floor(engine) : Integer.MAX_VALUE;
        return (qx, qy, qz) -> {
            int x = QuartPos.toBlock(qx), y = QuartPos.toBlock(qy), z = QuartPos.toBlock(qz);
            int i = (qx & 7) | ((qz & 7) << 3);
            BiomeColumn column = cache.get(i);
            if (column == null || column.x() != x || column.z() != z) {
                TerrainEngine.Column top = engine.sample(x, z);
                boolean belowRoof = vertical && y >= floor && y <= VerticalBiomes.ceiling(top, settings.caves());
                if (!surfaceOverlay && !belowRoof) return biomes.get(top.biome());
                column = biomeColumn(engine, seed, x, z, top, belowRoof ? VerticalBiomes.sample(engine, seed, x, z) : null);
                cache.set(i, column);
            } else if (vertical && column.caves() == null && y >= floor && y <= column.ceiling()) {
                // A surface lookup may have populated this slot before the first cave query.
                column = column.withCaves(VerticalBiomes.sample(engine, seed, x, z));
                cache.set(i, column);
            }
            return column.at(available, seed, y);
        };
    }

    @Override
    public BiomeResolver createResolverForChunk(
        Climate.Sampler sampler, int minX, int minY, int minZ, int sizeX, int sizeY, int sizeZ
    ) {
        long seed = ((SeededSampler) (Object) sampler).stratafront$getSeed();
        TerrainEngine engine = terrain(seed);
        if (vertical || surfaceOverlay) {
            // Exactly sizeX * sizeZ columns (16 per chunk), independent of the
            // dimension height. No per-Y surface, climate or graph resampling.
            CaveBiomePalette available = vertical ? cavePalette() : null;
            BiomeColumn[] columns = new BiomeColumn[sizeX * sizeZ];
            for (int z = 0; z < sizeZ; z++) {
                for (int x = 0; x < sizeX; x++) {
                    columns[z * sizeX + x] = verticalColumn(engine, seed,
                        QuartPos.toBlock(minX + x), QuartPos.toBlock(minZ + z));
                }
            }
            return (qx, qy, qz) -> {
                int x = qx - minX, z = qz - minZ;
                var column = x >= 0 && x < sizeX && z >= 0 && z < sizeZ
                    ? columns[z * sizeX + x]
                    : verticalColumn(engine, seed, QuartPos.toBlock(qx), QuartPos.toBlock(qz));
                return column.at(available, seed, QuartPos.toBlock(qy));
            };
        }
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

    private BiomeColumn verticalColumn(TerrainEngine engine, long seed, int x, int z) {
        VerticalBiomes.Column caves = vertical ? VerticalBiomes.sample(engine, seed, x, z) : null;
        TerrainEngine.Column top = caves == null ? engine.sample(x, z) : caves.surface();
        return biomeColumn(engine, seed, x, z, top, caves);
    }

    private BiomeColumn biomeColumn(TerrainEngine engine, long seed, int x, int z, TerrainEngine.Column top, VerticalBiomes.Column caves) {
        Holder<Biome> base = biomes.get(top.biome());
        Holder<Biome> surface = surfaceOverlay ? biomes.get(BiomeTransitions.resolveSurfaceBiome(engine, seed, x, z, top)) : base;
        return new BiomeColumn(x, z, base, surface, VerticalBiomes.ceiling(top, settings.caves()), caves);
    }

    private record BiomeColumn(int x, int z, Holder<Biome> base, Holder<Biome> surface, int ceiling,
                               VerticalBiomes.Column caves) {
        BiomeColumn withCaves(VerticalBiomes.Column sampled) {
            return new BiomeColumn(x, z, base, surface, ceiling, sampled);
        }

        Holder<Biome> at(CaveBiomePalette palette, long seed, int y) {
            // The late woodland ID belongs only above the nominal cave roof, even
            // with vertical caves disabled. Solid rock below keeps the parent.
            if (y > ceiling) return surface;
            if (caves == null) return base;
            var kind = caves.kindAt(y);
            return kind == VerticalBiomes.Kind.SURFACE ? base : palette.choose(kind, seed, x, z);
        }
    }

    private record SeededTerrain(long seed, TerrainEngine terrain) {}
}
