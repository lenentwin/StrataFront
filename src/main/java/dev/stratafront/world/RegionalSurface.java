package dev.stratafront.world;

import dev.stratafront.terrain.BiomeKind;
import dev.stratafront.terrain.BiomeTransitions;
import dev.stratafront.terrain.RegionalHabitat;
import dev.stratafront.terrain.TerrainEngine;
import dev.stratafront.terrain.TerrainNoise;
import dev.stratafront.terrain.WorldOption;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

public final class RegionalSurface {
    private RegionalSurface() {
    }

    public static ColumnBlocks.SurfaceLayer adjust(TerrainEngine terrain, long seed, TerrainEngine.Column c, int x, int z, ColumnBlocks.SurfaceLayer existing) {
        if (terrain.settings().regionalIdentityEnabled()
            && c.height() > c.waterLevel()
            && !c.river()
            && !c.lake()
            && !c.waterfall()
            && c.height() > 68
            && !(c.riverInfluence() > 0.19)
            && !(c.lakeInfluence() > 0.21)
            && !(c.lakeShoreline() > 0.24)
            && !(c.coastalDrop() > 0.0)
            && (!c.underground().present() || (terrain.settings().isV3OrLater() && c.height() - c.underground().ceiling() >= 5))) {
            BiomeKind b = c.biome();
            switch (b) {
                case VOLCANIC_CALDERA:
                case TSINGY_SPIRES:
                case DESERT_OASIS:
                case WHITE_CLIFFS:
                case SEA_CLIFFS:
                case STONY_SHORE:
                case BEACH:
                case BRYCE_HOODOOS:
                case SHIELD:
                case SWAMP:
                case MANGROVE_SWAMP:
                case ALPINE_VALLEY:
                case ALPINE_CRAGS:
                case SALT_DESERT:
                    return existing;
                case YELLOWSTONE_BASIN:
                    // Allow Yellowstone outer ecotone border to blend neighboring regional surfaces seamlessly!
                    if (c.ecotone() <= 0.45) {
                        return existing;
                    }
                    // fall through to smooth regional surface blending on outer fringe
                default:
                    RegionalHabitat.Region region = BiomeTransitions.resolveSurfaceRegion(terrain, seed, x, z, c);
                    BlockState top = existing.surface();
                    double slope = c.slope();
                    boolean earth = isEarth(top);
                    int altitude = c.height() - 63;
                    if ((
                            region == RegionalHabitat.Region.TUNDRA
                                || region == RegionalHabitat.Region.FROSTLANDS
                                || region == RegionalHabitat.Region.SUBARCTIC_WOODLAND
                                || region == RegionalHabitat.Region.GLACIAL_VALLEYS
                                || altitude > 90 && c.temperature() < -0.2
                        )
                        && (earth || isStone(top) || top.is(Blocks.SNOW_BLOCK))) {
                        BlockState cold = coldTop(terrain, seed, c, x, z, region, top, earth);
                        if (cold != top) {
                            if (terrain.settings().isV4OrLater() && (cold.is(Blocks.PACKED_ICE) || cold.is(Blocks.BLUE_ICE))) {
                                BlockState subIce = cold.is(Blocks.BLUE_ICE)
                                    ? Blocks.BLUE_ICE.defaultBlockState()
                                    : Blocks.PACKED_ICE.defaultBlockState();
                                return new ColumnBlocks.SurfaceLayer(cold, subIce, 14);
                            }
                            return replace(existing, cold);
                        }

                        if (top.is(Blocks.SNOW_BLOCK)) {
                            return existing;
                        }
                    }

                    // Glaciers 2.0 (v4+): positive terminal & lateral moraines -> boulder till / gravel / andesite
                    if (terrain.settings().isV4OrLater()) {
                        double moraine = terrain.glacialMoraineAt(x, z);
                        if (moraine > 0.22) {
                            double clasts = texture(seed ^ 16325854338L, x, z, 7.5);
                            BlockState till = clasts > 0.34
                                ? Blocks.ANDESITE.defaultBlockState()
                                : (clasts > 0.02
                                    ? Blocks.GRAVEL.defaultBlockState()
                                    : (clasts > -0.28 ? Blocks.COBBLESTONE.defaultBlockState() : Blocks.COARSE_DIRT.defaultBlockState()));
                            return new ColumnBlocks.SurfaceLayer(till, Blocks.GRAVEL.defaultBlockState(), 4);
                        }
                        double vTongue = terrain.glacialTongueAt(x, z);
                        if (vTongue > 0.24 && c.temperature() < -0.15) {
                            double crev = terrain.glacialCrevasseAt(x, z);
                            BlockState ice = crev > 0.22
                                ? Blocks.BLUE_ICE.defaultBlockState()
                                : Blocks.PACKED_ICE.defaultBlockState();
                            return new ColumnBlocks.SurfaceLayer(ice, Blocks.PACKED_ICE.defaultBlockState(), 16);
                        }
                    }

                    switch (region) {
                        case STEPPE:
                            if (earth && !(slope > 0.32) && !(c.deposition() > 0.055)) {
                                double patch = texture(seed, x, z, 28.0);
                                double parched = Math.clamp((-0.15 - c.humidity()) * 1.65, 0.0, 0.24);
                                if (patch > 0.21 - parched) {
                                    return replace(existing, Blocks.COARSE_DIRT.defaultBlockState());
                                }

                                return existing;
                            }

                            return existing;
                        case HAMADA:
                            if ((earth || isSand(top) || isStone(top))
                                && !(slope > 0.76)
                                && !(terrain.settings().isV3OrLater() && altitude > 72)) {
                                double patch = texture(seed, x, z, 42.0);
                                if (patch < -0.42) {
                                    return existing;
                                } else {
                                    double cobble = texture(seed ^ 2627977855L, x, z, 8.0);
                                    return patch + 0.27 * c.weatheredSlope() > 0.01
                                        ? replace(
                                            existing,
                                            (cobble > 0.38 ? Blocks.COBBLESTONE : (c.redSediments() > 0.5 ? Blocks.RED_SANDSTONE : Blocks.SANDSTONE))
                                                .defaultBlockState()
                                        )
                                        : replace(existing, Blocks.GRAVEL.defaultBlockState());
                                }
                            } else {
                                return existing;
                            }
                        case SAND_SEA:
                            if (isSand(top) && !(slope > 0.76) && !(c.riverInfluence() > 0.075) && !(c.lakeInfluence() > 0.09)) {
                                double island = texture(seed ^ 2561888085L, x * 0.72 + z * 0.42, z - x * 0.35, 57.0);
                                if (island > 0.4 && c.weatheredSlope() + 0.6 * c.fold() > 0.16) {
                                    return replace(existing, (top.is(Blocks.RED_SAND) ? Blocks.RED_SANDSTONE : Blocks.SANDSTONE).defaultBlockState());
                                }

                                return existing;
                            }

                            return existing;
                        case THORNLANDS:
                            if (earth && !(slope > 0.47)) {
                                double patch = texture(seed, x, z, 21.0);
                                return patch > 0.24 ? replace(existing, (patch > 0.5 ? Blocks.GRAVEL : Blocks.COARSE_DIRT).defaultBlockState()) : existing;
                            }

                            return existing;
                        case PRAIRIE:
                            if (earth && !(slope > 0.28) && (top.is(Blocks.PODZOL) || top.is(Blocks.COARSE_DIRT))) {
                                return replace(existing, Blocks.GRASS_BLOCK.defaultBlockState());
                            }

                            return existing;
                        case MEDITERRANEAN_SCRUBLAND:
                        case LIMESTONE_GRASSLANDS:
                            if (earth
                                && !(c.lakeInfluence() > 0.083)
                                && !(c.riverInfluence() > 0.1)
                                && !(terrain.settings().isV3OrLater() && altitude > 72)) {
                                double patch = texture(seed, x, z, 29.0);
                                double rockThreshold = region == RegionalHabitat.Region.LIMESTONE_GRASSLANDS ? 0.28 : 0.42;
                                double minSlope = region == RegionalHabitat.Region.LIMESTONE_GRASSLANDS ? 0.075 : 0.105;
                                if (patch + 0.32 * c.weatheredSlope() > rockThreshold && slope > minSlope) {
                                    Block rock = region == RegionalHabitat.Region.LIMESTONE_GRASSLANDS ? Blocks.CALCITE : Blocks.DIORITE;
                                    return replace(existing, (patch > rockThreshold + 0.10 ? rock : Blocks.GRAVEL).defaultBlockState());
                                }

                                if (region == RegionalHabitat.Region.MEDITERRANEAN_SCRUBLAND && patch < -0.33) {
                                    return replace(existing, Blocks.COARSE_DIRT.defaultBlockState());
                                }

                                return existing;
                            }

                            return existing;
                        case HEATHLANDS:
                            if (earth && !(slope > 0.49)) {
                                double patch = texture(seed, x, z, 28.0);
                                if (patch > 0.4 && slope > 0.12) {
                                    return replace(existing, Blocks.ANDESITE.defaultBlockState());
                                }

                                if (patch < -0.34) {
                                    return replace(existing, Blocks.PODZOL.defaultBlockState());
                                }

                                return existing;
                            }

                            return existing;
                        default:
                            return existing;
                    }
            }
        } else {
            return existing;
        }
    }

    private static BlockState coldTop(
        TerrainEngine terrain, long seed, TerrainEngine.Column c, int x, int z, RegionalHabitat.Region region, BlockState top, boolean earth
    ) {
        double slope = c.slope();
        if (slope > 0.77) {
            return top;
        }

        int y = c.height();
        double patch = texture(seed, x, z, 36.0);
        boolean glacier = region == RegionalHabitat.Region.GLACIAL_VALLEYS;
        double incision = y > 153 ? terrain.mountainIncisionAt(x, z) : 0.0;
        if (glacier && incision > 0.23 && c.riverInfluence() < 0.075 && c.lakeInfluence() < 0.093 && slope < 0.57 && terrain.volcanoInfluenceAt(x, z) < 0.07) {
            double elevation = Math.clamp((y - 63 - 142.0) / 310.0, 0.0, 1.0);
            double tongue = incision - 0.48 + 0.16 * elevation + 0.13 * patch - 0.18 * slope;
            if (tongue > 0.085 && y >= 221) {
                if (terrain.settings().isV4OrLater()) {
                    if (terrain.glacialCrevasseAt(x, z) > 0.20) {
                        return Blocks.BLUE_ICE.defaultBlockState();
                    }
                    // Keep exposed mid/lower glacier tongues crisp icy blue/packed ice (no bland snow blanket!)
                    if (elevation > 0.84 && patch > 0.15) {
                        return Blocks.SNOW_BLOCK.defaultBlockState();
                    }
                    return patch < -0.24 ? Blocks.BLUE_ICE.defaultBlockState() : Blocks.PACKED_ICE.defaultBlockState();
                }
                if (elevation > 0.72 && patch > -0.18) {
                    return Blocks.SNOW_BLOCK.defaultBlockState();
                }

                return Blocks.PACKED_ICE.defaultBlockState();
            }

            if (tongue > -0.055 && tongue <= 0.085 && patch < 0.35 && slope < 0.43 && elevation < 0.7) {
                double clasts = texture(seed ^ 16325854338L, x, z, 8.5);
                return (clasts > 0.31 ? Blocks.ANDESITE : (clasts < -0.16 ? Blocks.COBBLESTONE : Blocks.GRAVEL)).defaultBlockState();
            }
        }

        if (top.is(Blocks.SNOW_BLOCK)) {
            return top;
        }

        double snowLine = terrain.settings().option(WorldOption.SNOW_LINE_Y) + c.temperature() * 470.0;
        double altitude = Math.clamp((y - snowLine) / 140.0, -0.72, 0.62);
        double coldFloor = Math.clamp((-0.3 - c.temperature()) * 0.86, 0.0, 0.52);
        double sheltered = 0.59 * patch
            + 0.3 * incision
            + 0.22 * c.humidity() * coldFloor
            - 0.36 * slope
            - 0.33 * c.weatheredSlope()
            + altitude * 0.41
            + coldFloor;
        if (!TerrainEngine.isHorizonFastMode() && sheltered > 0.3 && sheltered < 0.9 && slope > 0.05 && y > 75) {
            int north = terrain.sample(x, z - 7).height();
            int south = terrain.sample(x, z + 7).height();
            double relief = Math.clamp((north + south - 2.0 * y) / 12.0, -0.24, 0.24);
            double sunAspect = Math.clamp((north - south) / 18.0, -0.15, 0.15);
            sheltered += 0.55 * relief - 0.65 * sunAspect;
        }
        double wt = Math.clamp((c.temperature() + 0.42) / 0.12, 0.0, 1.0);
        double borderWarmth = wt * wt * wt * (wt * (wt * 6.0 - 15.0) + 10.0);
        double threshold = switch (region) {
            case FROSTLANDS -> 0.36;
            case SUBARCTIC_WOODLAND -> 0.53;
            case TUNDRA -> 0.47 - 0.065 * Math.clamp((-c.temperature() - 0.42) / 0.23, 0.0, 1.0);
            default -> 0.61;
        } + borderWarmth * 0.28;
        if (sheltered > threshold && slope < 0.65 && terrain.volcanoInfluenceAt(x, z) < 0.12) {
            return Blocks.SNOW_BLOCK.defaultBlockState();
        } else {
            return earth && region == RegionalHabitat.Region.TUNDRA && patch < -0.24
                ? (c.humidity() > 0.045 && slope < 0.26 ? Blocks.PALE_MOSS_BLOCK : (patch < -0.42 ? Blocks.GRAVEL : Blocks.COARSE_DIRT)).defaultBlockState()
                : top;
        }
    }

    static boolean isEarth(BlockState s) {
        return s.is(Blocks.GRASS_BLOCK) || s.is(Blocks.DIRT) || s.is(Blocks.COARSE_DIRT) || s.is(Blocks.ROOTED_DIRT) || s.is(Blocks.PODZOL);
    }

    static boolean isStone(BlockState s) {
        return s.is(Blocks.STONE)
            || s.is(Blocks.ANDESITE)
            || s.is(Blocks.GRANITE)
            || s.is(Blocks.DIORITE)
            || s.is(Blocks.CALCITE)
            || s.is(Blocks.COBBLESTONE)
            || s.is(Blocks.TUFF)
            || s.is(Blocks.GRAVEL)
            || s.is(Blocks.DEEPSLATE)
            || s.is(Blocks.BASALT)
            || s.is(Blocks.SMOOTH_BASALT);
    }

    static boolean isSand(BlockState s) {
        return s.is(Blocks.SAND) || s.is(Blocks.RED_SAND);
    }

    private static double texture(long seed, double x, double z, double scale) {
        return 0.81 * TerrainNoise.simplex(seed ^ 9680727764771L, x, z, scale) + 0.19 * TerrainNoise.simplex(seed ^ 229122719302L, x, z, scale * 0.39);
    }

    private static ColumnBlocks.SurfaceLayer replace(ColumnBlocks.SurfaceLayer layer, BlockState state) {
        return state == layer.surface() ? layer : new ColumnBlocks.SurfaceLayer(state, layer.subsoil(), layer.soilDepth());
    }
}
