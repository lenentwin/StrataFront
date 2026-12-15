package dev.stratafront.world.eb;

import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dev.stratafront.eb.core.EbCoords;
import dev.stratafront.eb.core.EbProfile;
import dev.stratafront.eb.runtime.EbDomainSolver;
import dev.stratafront.eb.runtime.EbDomainSolver.OwnerSnapshot;
import dev.stratafront.eb.runtime.EbOwnerCache;
import dev.stratafront.eb.science.EbGeology.BedrockType;
import dev.stratafront.terrain.BiomeKind;
import dev.stratafront.terrain.TerrainEngine;
import dev.stratafront.terrain.WorldBounds;
import dev.stratafront.world.SeededSampler;
import java.util.EnumMap;
import java.util.Map;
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
import net.minecraft.world.level.dimension.DimensionType;

/**
 * Deterministic BiomeSource for EB-S1 ("stratafront_wgo:eb_climate") deriving biomes strictly
 * as a read-only projection of physical EB-S1 fields (OceanFine, IceH, T2m, Moisture M,
 * E1 PFT shares, G1 bedrock lithology, K1 karst potential, Qmean, and Hdisplay).
 */
public final class EbBiomeSource extends BiomeSource {
    public static final MapCodec<EbBiomeSource> CODEC = RecordCodecBuilder.mapCodec(instance -> instance.group(
        RegistryOps.<Biome, EbBiomeSource>retrieveGetter(Registries.BIOME),
        EbCodecSettings.CODEC.optionalFieldOf("settings", EbCodecSettings.playableDefault()).forGetter(EbBiomeSource::settings)
    ).apply(instance, EbBiomeSource::new));

    private static final EbOwnerCache SHARED_OWNER_CACHE = new EbOwnerCache();

    private final HolderGetter<Biome> registry;
    private final EbCodecSettings settings;
    private final EbProfile profile;
    private final Map<BiomeKind, Holder<Biome>> biomes;
    private volatile WorldBounds bounds = TerrainEngine.DEFAULT_BOUNDS;
    private volatile String dimensionId = "stratafront_wgo:overworld";
    private volatile Holder<DimensionType> pendingDimension;

    public EbBiomeSource(HolderGetter<Biome> registry, EbCodecSettings settings) {
        this.registry = registry;
        this.settings = settings;
        this.profile = settings.toProfile();
        Map<BiomeKind, Holder<Biome>> map = new EnumMap<>(BiomeKind.class);
        for (BiomeKind kind : BiomeKind.values()) {
            if (kind == BiomeKind.DAPPLED_FOREST) continue;
            ResourceKey<Biome> key = ResourceKey.create(Registries.BIOME, Identifier.parse(kind.id()));
            map.put(kind, registry.getOrThrow(key));
        }
        this.biomes = Map.copyOf(map);
    }

    public static EbOwnerCache sharedCache() {
        return SHARED_OWNER_CACHE;
    }

    public EbCodecSettings settings() {
        return settings;
    }

    public EbProfile profile() {
        return profile;
    }

    public EbOwnerCache cache() {
        return SHARED_OWNER_CACHE;
    }

    public EbBiomeSource withSettings(EbCodecSettings updated) {
        EbBiomeSource copy = new EbBiomeSource(registry, updated);
        copy.bounds = bounds();
        copy.dimensionId = dimensionId;
        copy.pendingDimension = pendingDimension;
        return copy;
    }

    public WorldBounds bounds() {
        resolvePendingDimension();
        return bounds;
    }

    public String dimensionId() {
        resolvePendingDimension();
        return dimensionId;
    }

    public void bindDimensionHolder(Holder<DimensionType> holder) {
        if (holder == null) return;
        if (holder.isBound()) {
            applyBoundDimension(holder);
            pendingDimension = null;
        } else {
            pendingDimension = holder;
        }
    }

    public synchronized void bindBounds(WorldBounds updated, String dimId) {
        EbProfile.validateProjectionBounds(updated.minY(), updated.maxY(), updated.seaLevel());
        this.bounds = updated;
        if (dimId != null && !dimId.isBlank()) {
            this.dimensionId = dimId;
        }
    }

    private void resolvePendingDimension() {
        Holder<DimensionType> holder = pendingDimension;
        if (holder != null && holder.isBound()) {
            applyBoundDimension(holder);
            pendingDimension = null;
        }
    }

    private void applyBoundDimension(Holder<DimensionType> holder) {
        DimensionType type = holder.value();
        String id = holder.unwrapKey().map(k -> k.identifier().toString()).orElse("minecraft:overworld");
        bindBounds(new WorldBounds(type.minY(), type.minY() + type.height(), TerrainEngine.SEA_LEVEL), id);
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
        long seed = ((SeededSampler) (Object) sampler).stratafront$getSeed();
        String dim = dimensionId();
        return (qx, qy, qz) -> resolveBiomeAtBlock(seed, dim, QuartPos.toBlock(qx), QuartPos.toBlock(qz));
    }

    @Override
    public BiomeResolver createResolverForChunk(
            Climate.Sampler sampler, int minX, int minY, int minZ, int sizeX, int sizeY, int sizeZ
    ) {
        long seed = ((SeededSampler) (Object) sampler).stratafront$getSeed();
        String dim = dimensionId();
        @SuppressWarnings("unchecked")
        Holder<Biome>[] cols = (Holder<Biome>[]) new Holder<?>[sizeX * sizeZ];
        for (int z = 0; z < sizeZ; z++) {
            for (int x = 0; x < sizeX; x++) {
                cols[z * sizeX + x] = resolveBiomeAtBlock(seed, dim, QuartPos.toBlock(minX + x), QuartPos.toBlock(minZ + z));
            }
        }
        return (qx, qy, qz) -> {
            int lx = qx - minX;
            int lz = qz - minZ;
            if (lx >= 0 && lx < sizeX && lz >= 0 && lz < sizeZ) {
                return cols[lz * sizeX + lx];
            }
            return resolveBiomeAtBlock(seed, dim, QuartPos.toBlock(qx), QuartPos.toBlock(qz));
        };
    }

    public Holder<Biome> resolveBiomeAtBlock(long seed, String dimId, int bx, int bz) {
        return biomes.get(classifyBiomeKindAtBlock(SHARED_OWNER_CACHE, seed, dimId, profile, bx, bz));
    }

    /** Pure physical-field-to-BiomeKind classifier (callable headlessly without Minecraft registries). */
    public static BiomeKind classifyBiomeKindAtBlock(
            EbOwnerCache cache,
            long seed,
            String dimId,
            EbProfile profile,
            long bx,
            long bz
    ) {
        long hx = EbCoords.blockToHydro(bx);
        long hz = EbCoords.blockToHydro(bz);
        OwnerSnapshot snap = cache.getForHydroCell(seed, dimId, profile, hx, hz);
        int idx = snap.indexOf(hx, hz);
        if (idx < 0) {
            return BiomeKind.PLAINS;
        }

        if (snap.oceanFine[idx]) {
            double h0 = snap.h0[idx];
            // Check adjacent land temperature or latitude coldness
            double latDeg = StrictMath.abs(dev.stratafront.eb.science.EbClimate.pseudoLatitudeRad(seed, hz * 512L + 256L)) * 180.0 / StrictMath.PI;
            if (latDeg >= 63.0) {
                return BiomeKind.FROZEN_OCEAN;
            }
            return h0 <= -900.0 ? BiomeKind.DEEP_OCEAN : BiomeKind.OCEAN;
        }

        double hDisp = snap.hDisplay[idx];
        float tMean = snap.tMeanC[idx];
        float tCold = snap.tColdestC[idx];
        float tWarm = snap.tWarmestC[idx];
        float moistM = snap.moistureIndexM[idx];
        BedrockType rock = BedrockType.byId(snap.exposedBedrockId[idx]);

        if (snap.glacierMask[idx]) {
            return hDisp > 450.0 ? BiomeKind.FROZEN_PEAKS : BiomeKind.SNOWY_PLAINS;
        }

        // Major river corridor
        if (snap.edgeQMeanM3s[idx] >= 1.5f && snap.waterClass[idx] == EbDomainSolver.WATER_RIVER) {
            return tMean < -1.0f ? BiomeKind.FROZEN_RIVER : BiomeKind.RIVER;
        }

        // Coastal margin check (within 1 hydrocell of OceanFine inside snapshot workRect)
        boolean touchesSea = false;
        int wx = (int) (hx - snap.minHx);
        int wz = (int) (hz - snap.minHz);
        if (wx > 0 && snap.oceanFine[idx - 1]) touchesSea = true;
        else if (wx + 1 < snap.nx && snap.oceanFine[idx + 1]) touchesSea = true;
        else if (wz > 0 && snap.oceanFine[idx - snap.nx]) touchesSea = true;
        else if (wz + 1 < snap.nz && snap.oceanFine[idx + snap.nx]) touchesSea = true;

        if (touchesSea && hDisp < 45.0) {
            if (snap.exposedCarbonateM[idx] >= 18.0f && hDisp >= 16.0) {
                return BiomeKind.WHITE_CLIFFS;
            }
            if (snap.regolithDepthM[idx] < 0.14 && hDisp >= 22.0) {
                return BiomeKind.SEA_CLIFFS;
            }
            return (tMean >= 3.0f && rock != BedrockType.METAMORPHIC) ? BiomeKind.BEACH : BiomeKind.STONY_SHORE;
        }

        float fWarmTree = snap.dryCoverF[0][idx];
        float fBroadTree = snap.dryCoverF[1][idx];
        float fColdTree = snap.dryCoverF[2][idx];
        float fTree = fWarmTree + fBroadTree + fColdTree;

        // Alpine / high mountain peaks above treeline
        if (hDisp >= 1450.0 && fTree < 0.10f) {
            if (tWarm <= 2.5f) return BiomeKind.FROZEN_PEAKS;
            return tMean <= 5.0f ? BiomeKind.JAGGED_PEAKS : BiomeKind.STONY_PEAKS;
        }

        // Exposed tropical/subtropical karst
        if (snap.karstPotentialJ[idx] >= 0.24f && tCold >= 7.0f) {
            return BiomeKind.TSINGY_SPIRES;
        }

        // Arid & semi-arid zones
        if (!snap.ecologyAssessable[idx] || moistM < 0.20f) {
            if (tMean <= -1.5f) return BiomeKind.SNOWY_PLAINS;
            if ((rock == BedrockType.SANDSTONE || rock == BedrockType.SHALE) && hDisp >= 260.0 && tMean >= 9.0f) {
                return hDisp >= 650.0 ? BiomeKind.BRYCE_HOODOOS : BiomeKind.BADLANDS;
            }
            return tMean >= 9.0f ? BiomeKind.DESERT : BiomeKind.PLAINS;
        }

        // Forested equilibrium habitats (E1)
        if (fTree >= 0.28f) {
            if (fWarmTree >= fBroadTree && fWarmTree >= fColdTree) {
                if (moistM >= 0.78f && tCold >= 15.0f) return BiomeKind.BAMBOO_JUNGLE;
                return moistM >= 0.50f ? BiomeKind.JUNGLE : BiomeKind.SAVANNA;
            }
            if (fBroadTree >= fColdTree) {
                if (snap.wetFraction[idx] >= 0.20f && tMean >= 6.0f) return BiomeKind.SWAMP;
                if (moistM >= 0.68f) return BiomeKind.DARK_FOREST;
                if (hDisp >= 650.0 && rock == BedrockType.FELSIC) return BiomeKind.YOSEMITE_VALLEY;
                return tMean < 7.5f ? BiomeKind.BIRCH_FOREST : BiomeKind.FOREST;
            }
            // Cold-tolerant conifers
            if (tMean <= -3.0f) return BiomeKind.SNOWY_TAIGA;
            if (rock == BedrockType.METAMORPHIC || rock == BedrockType.FELSIC) {
                return moistM >= 0.56f ? BiomeKind.SHIELD : BiomeKind.OLD_GROWTH_PINE_TAIGA;
            }
            return hDisp >= 750.0 ? BiomeKind.GROVE : BiomeKind.TAIGA;
        }

        // Open shrubland, steppe, tundra, and alpine meadows
        if (tMean <= -2.0f) return BiomeKind.SNOWY_PLAINS;
        if (tMean >= 15.0f) {
            return (rock == BedrockType.SANDSTONE || rock == BedrockType.SHALE) && hDisp >= 320.0
                ? BiomeKind.WOODED_BADLANDS
                : BiomeKind.SAVANNA;
        }
        return hDisp >= 520.0 ? BiomeKind.MEADOW : BiomeKind.PLAINS;
    }
}
