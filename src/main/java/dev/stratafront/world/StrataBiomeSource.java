package dev.stratafront.world;

import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dev.stratafront.Stratafront;
import dev.stratafront.terrain.BiomeKind;
import dev.stratafront.terrain.TerrainEngine;
import dev.stratafront.terrain.TerrainSettings;
import dev.stratafront.terrain.VerticalBiomes;
import dev.stratafront.terrain.WoodlandBiomes;
import dev.stratafront.terrain.WorldBounds;
import java.util.EnumMap;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderGetter;
import net.minecraft.core.QuartPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.resources.RegistryOps;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeSource;
import net.minecraft.world.level.biome.Biomes;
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
    private volatile CaveBiomePalette palette;
    private volatile SeededTerrain cachedTerrain;
    private volatile WorldBounds bounds = TerrainEngine.DEFAULT_BOUNDS;
    private volatile Holder<net.minecraft.world.level.dimension.DimensionType> pendingDimension;
    private final ThreadLocal<BiomeColumn[]> columnCache = ThreadLocal.withInitial(() -> new BiomeColumn[64]);

    public StrataBiomeSource(HolderGetter<Biome> registry, TerrainSettings settings) {
        this.registry = registry;
        this.settings = settings;
        this.vertical = VerticalBiomes.enabled(settings);
        Map<BiomeKind, Holder<Biome>> found = new EnumMap<>(BiomeKind.class);
        for (BiomeKind biome : BiomeKind.values()) {
            // Old sources need neither holder and must not advertise disabled children.
            if (WoodlandBiomes.isWoodland(biome) && !settings.woodlandBiomeEnabled(biome)) continue;
            if (biome == BiomeKind.DAPPLED_FOREST) {
                found.put(biome, registry.getOrThrow(Biomes.BIRCH_FOREST));
                continue;
            }
            ResourceKey<Biome> key = ResourceKey.create(Registries.BIOME, ResourceLocation.parse(biome.id()));
            found.put(biome, registry.getOrThrow(key));
        }
        biomes = Map.copyOf(found);
        woodland = found.containsKey(BiomeKind.ALDER_CARR) || found.containsKey(BiomeKind.LARCH_WOODLAND);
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
        Stream<Holder<Biome>> surface = biomes.values().stream();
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
    public Holder<Biome> getNoiseBiome(int qx, int qy, int qz, Climate.Sampler sampler) {
        long seed = ((SeededSampler) (Object) sampler).stratafront$getSeed();
        TerrainEngine engine = terrain(seed);
        if (!vertical && !woodland) {
            return biomeAt(engine, qx, qz);
        }

        // General lookups also serve structure checks and /locate. Never walk
        // a cave graph just to answer a surface query. Thread-local cache avoids
        // lock contention under C2ME and keys on seed so worlds never bleed across.
        CaveBiomePalette available = vertical ? cavePalette() : null;
        int floor = vertical ? VerticalBiomes.floor(engine) : Integer.MAX_VALUE;
        int x = QuartPos.toBlock(qx);
        int y = QuartPos.toBlock(qy);
        int z = QuartPos.toBlock(qz);
        BiomeColumn[] cache = columnCache.get();
        int i = (qx & 7) | ((qz & 7) << 3);
        BiomeColumn column = cache[i];
        if (column == null || column.seed() != seed || column.x() != x || column.z() != z) {
            TerrainEngine.Column top = engine.sample(x, z);
            boolean belowRoof = vertical && y >= floor && y <= VerticalBiomes.ceiling(top, settings.caves());
            if (!woodland && !belowRoof) return biomes.get(top.biome());
            column = biomeColumn(engine, seed, x, z, top, belowRoof ? VerticalBiomes.sample(engine, seed, x, z) : null);
            cache[i] = column;
        } else if (vertical && column.caves() == null && y >= floor && y <= column.ceiling()) {
            // A surface lookup may have populated this slot before the first cave query.
            column = column.withCaves(VerticalBiomes.sample(engine, seed, x, z));
            cache[i] = column;
        }
        return column.at(available, seed, y);
    }

    private Holder<Biome> biomeAt(TerrainEngine terrain, int quartX, int quartZ) {
        return biomes.get(terrain.sample(QuartPos.toBlock(quartX), QuartPos.toBlock(quartZ)).biome());
    }

    private BiomeColumn biomeColumn(TerrainEngine engine, long seed, int x, int z, TerrainEngine.Column top,
                                    VerticalBiomes.Column caves) {
        Holder<Biome> base = biomes.get(top.biome());
        Holder<Biome> surface = woodland ? biomes.get(engine.surfaceBiome(x, z, top)) : base;
        return new BiomeColumn(seed, x, z, base, surface, VerticalBiomes.ceiling(top, settings.caves()), caves);
    }

    private record BiomeColumn(long seed, int x, int z, Holder<Biome> base, Holder<Biome> surface, int ceiling,
                               VerticalBiomes.Column caves) {
        BiomeColumn withCaves(VerticalBiomes.Column sampled) {
            return new BiomeColumn(seed, x, z, base, surface, ceiling, sampled);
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
