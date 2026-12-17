package dev.stratafront.world;

import dev.stratafront.terrain.MarineHabitat;
import dev.stratafront.terrain.TerrainEngine;
import dev.stratafront.terrain.TerrainNoise;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;

public final class MarineSurface {
    private MarineSurface() {
    }

    public static ColumnBlocks.SurfaceLayer adjust(TerrainEngine terrain, long seed, TerrainEngine.Column c, int x, int z, ColumnBlocks.SurfaceLayer existing) {
        if (c.seaWater() && MarineHabitat.depth(c) >= 2) {
            MarineHabitat.Regional context = MarineHabitat.regional(terrain, seed, x, z, c);
            if (context.region() == MarineHabitat.Region.EXCLUDED && context.subzone() != MarineHabitat.Subzone.ESTUARY_EDGE) {
                return existing;
            }

            int d = MarineHabitat.depth(c);
            long k = seed ^ -8363670664260592591L;
            double lobe = TerrainNoise.simplex(k, x, z, 62.0);
            double tongues = TerrainNoise.simplex(k + 5L, x, z, 28.0);
            double bank = lobe + 0.35 * tongues;
            if (context.subzone() == MarineHabitat.Subzone.ESTUARY_EDGE) {
                if (c.riverInfluence() > 0.13 && c.slope() < 0.2 && bank > 0.13) {
                    return bank > 0.48 ? layer(Blocks.MUD, Blocks.CLAY, 1) : layer(Blocks.CLAY, Blocks.CLAY, 2);
                }

                return switch (context.substrate()) {
                    case SAND -> bank > -0.18 ? layer(Blocks.SAND, Blocks.SANDSTONE, 2) : existing;
                    case GRAVEL -> bank < -0.26 ? layer(Blocks.GRAVEL, Blocks.STONE, 1) : existing;
                    default -> existing;
                };
            } else {
                if (context.preserveWater()) {
                    return bank > -0.55 ? layer(Blocks.SAND, Blocks.SANDSTONE, 2) : layer(Blocks.GRAVEL, Blocks.STONE, 1);
                }

                return switch (context.substrate()) {
                    case SAND -> c.slope() > 0.47
                        ? rock(terrain, x, z, d, bank)
                        : (
                            !(bank > 0.3) || !(context.exposure() > 0.58) && d <= 14
                                ? layer(Blocks.SAND, Blocks.SANDSTONE, bank > 0.3 ? 3 : 2)
                                : layer(Blocks.GRAVEL, Blocks.SANDSTONE, 1)
                        );
                    case GRAVEL -> c.slope() > 0.45 && bank > 0.16
                        ? rock(terrain, x, z, d, bank)
                        : (
                            bank > 0.4 && d > 27
                                ? layer(Blocks.CLAY, Blocks.CLAY, 2)
                                : (bank < -0.35 ? existing : layer(Blocks.GRAVEL, Blocks.STONE, bank > 0.16 ? 2 : 1))
                        );
                    case CLAY -> c.slope() < 0.29 && bank > -0.26
                        ? layer(Blocks.CLAY, Blocks.CLAY, 2)
                        : (bank > 0.37 ? layer(Blocks.TUFF, Blocks.STONE, 1) : layer(Blocks.GRAVEL, Blocks.STONE, 1));
                    case ROCK -> c.slope() < 0.24 && bank < -0.3 ? layer(Blocks.GRAVEL, Blocks.STONE, 1) : rock(terrain, x, z, d, bank);
                    case TALUS -> bank > 0.28 ? layer(Blocks.GRAVEL, Blocks.STONE, 2) : rock(terrain, x, z, d, bank - 0.16);
                    case BASALT -> bank < -0.33
                        ? layer(Blocks.GRAVEL, Blocks.BASALT, 1)
                        : layer(bank > 0.19 ? Blocks.SMOOTH_BASALT : Blocks.BASALT, Blocks.BASALT, 1);
                    case CARBONATE -> context.reefCover() < 0.26 && bank < -0.33
                        ? layer(Blocks.SAND, Blocks.SANDSTONE, 2)
                        : layer(bank > 0.55 ? Blocks.CALCITE : (bank > 0.21 ? Blocks.ANDESITE : Blocks.STONE), Blocks.STONE, 1);
                };
            }
        } else {
            return existing;
        }
    }

    private static ColumnBlocks.SurfaceLayer rock(TerrainEngine terrain, int x, int z, int d, double bank) {
        Block top = switch (terrain.geologicalProvinceAt(x, z)) {
            case BASALT_SHIELD -> bank > 0.33 ? Blocks.SMOOTH_BASALT : Blocks.BASALT;
            case RED_OROGEN -> bank > 0.23 ? Blocks.GRANITE : Blocks.STONE;
            case SLATE_HIGHLANDS -> d >= 66 ? (bank > 0.31 ? Blocks.COBBLED_DEEPSLATE : Blocks.DEEPSLATE) : (bank > 0.14 ? Blocks.TUFF : Blocks.ANDESITE);
            case DOLOMITE_LIMESTONE -> bank > 0.41 ? Blocks.CALCITE : (bank > -0.18 ? Blocks.STONE : Blocks.ANDESITE);
            case ALPINE_GRANITE -> bank > 0.32 ? Blocks.DIORITE : (bank > -0.27 ? Blocks.GRANITE : Blocks.ANDESITE);
        };
        return layer(top, top, 1);
    }

    private static ColumnBlocks.SurfaceLayer layer(Block top, Block bottom, int depth) {
        return new ColumnBlocks.SurfaceLayer(top.defaultBlockState(), bottom.defaultBlockState(), depth);
    }
}
