package dev.stratafront.client;

import dev.stratafront.terrain.TerrainSettings;
import dev.stratafront.world.StrataGenerator;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Map;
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

    public static RegionalAtmosphere.Context attach(ClientLevel level, ClientPacketListener listener, Builder layers) {
        if (layers != null && listener != null && listener.getConnection().isMemoryConnection() && Level.OVERWORLD.equals(level.dimension())) {
            FabricLoader loader = FabricLoader.getInstance();
            if (loader.isModLoaded("iris")) {
                return null;
            }

            Minecraft minecraft = Minecraft.getInstance();
            IntegratedServer integrated = minecraft == null ? null : minecraft.getSingleplayerServer();
            ServerLevel serverLevel = integrated == null ? null : integrated.getLevel(level.dimension());
            if (serverLevel != null && serverLevel.getChunkSource().getGenerator() instanceof StrataGenerator generator) {
                TerrainSettings settings = generator.settings();
                boolean regional = settings.regionalIdentityEnabled();
                boolean ocean = settings.oceanReworkEnabled();
                if (!RegionalAtmospherePalette.allows(true, regional, ocean, false)) {
                    return null;
                }

                Registry<Biome> registry = (Registry<Biome>)level.registryAccess().lookup(Registries.BIOME).orElse(null);
                if (registry == null) {
                    return null;
                }

                IdentityHashMap<Biome, RegionalAtmospherePalette.Climate> climates = new IdentityHashMap<>();
                registry.listElements().forEach(holder -> climates.put((Biome)holder.value(), climate(holder)));
                if (climates.isEmpty()) {
                    return null;
                }

                RegionalAtmosphere.Context ctx = new RegionalAtmosphere.Context(
                    Collections.unmodifiableMap(climates), regional, ocean, !loader.isModLoaded("sodium")
                );
                if (regional) {
                    layers.addPositionalLayer(
                        EnvironmentAttributes.SKY_COLOR,
                        (base, pos, lerp) -> RegionalAtmospherePalette.tint(base, RegionalAtmospherePalette.Surface.SKY, ctx.loadedClimate(level, pos))
                    );
                    layers.addPositionalLayer(
                        EnvironmentAttributes.FOG_COLOR,
                        (base, pos, lerp) -> RegionalAtmospherePalette.tint(base, RegionalAtmospherePalette.Surface.AIR_FOG, ctx.loadedClimate(level, pos))
                    );
                }

                if (ocean) {
                    layers.addPositionalLayer(
                        EnvironmentAttributes.WATER_FOG_COLOR,
                        (base, pos, lerp) -> RegionalAtmospherePalette.tint(base, RegionalAtmospherePalette.Surface.WATER_FOG, ctx.loadedClimate(level, pos))
                    );
                }

                return ctx;
            } else {
                return null;
            }
        } else {
            return null;
        }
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
        private final ColorResolver grass;
        private final ColorResolver foliage;
        private final ColorResolver dryFoliage;
        private final ColorResolver water;

        Context(Map<Biome, RegionalAtmospherePalette.Climate> climates, boolean regional, boolean ocean, boolean blockTints) {
            this.climates = climates;
            this.grass = blockTints && regional
                ? this.wrap(BiomeColors.GRASS_COLOR_RESOLVER, RegionalAtmospherePalette.Surface.GRASS)
                : BiomeColors.GRASS_COLOR_RESOLVER;
            this.foliage = blockTints && regional
                ? this.wrap(BiomeColors.FOLIAGE_COLOR_RESOLVER, RegionalAtmospherePalette.Surface.LEAVES)
                : BiomeColors.FOLIAGE_COLOR_RESOLVER;
            this.dryFoliage = blockTints && regional
                ? this.wrap(BiomeColors.DRY_FOLIAGE_COLOR_RESOLVER, RegionalAtmospherePalette.Surface.DRY_LEAVES)
                : BiomeColors.DRY_FOLIAGE_COLOR_RESOLVER;
            this.water = blockTints && ocean
                ? this.wrap(BiomeColors.WATER_COLOR_RESOLVER, RegionalAtmospherePalette.Surface.WATER)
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

        private ColorResolver wrap(ColorResolver original, RegionalAtmospherePalette.Surface surface) {
            return (biome, x, z) -> {
                int base = original.getColor(biome, x, z);
                RegionalAtmospherePalette.Climate k = this.climates.get(biome);
                return k == null ? base : RegionalAtmospherePalette.tint(base, surface, k);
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
