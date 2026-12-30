package dev.stratafront.world;

import dev.stratafront.clutter.ClutterBlocks;
import dev.stratafront.terrain.BiomeKind;
import dev.stratafront.terrain.RegionalHabitat;
import dev.stratafront.terrain.RiverMorphology;
import dev.stratafront.terrain.TerrainEngine;
import dev.stratafront.terrain.TerrainNoise;
import dev.stratafront.terrain.WorldOption;
import dev.stratafront.wetland.WetlandBlocks;
import java.util.List;
import java.util.Optional;
import net.minecraft.core.BlockPos.MutableBlockPos;
import net.minecraft.core.Direction.Axis;
import net.minecraft.core.Holder.Reference;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.Heightmap.Types;
import net.minecraft.world.level.levelgen.structure.BoundingBox;

/**
 * Zoned, reach-coherent river bank substrates and riparian ecology.
 *
 * <p>Assigns each river reach one of 9 geologically grounded {@link BankArchetype}s using
 * {@link RiverMorphology.Type}, climate, geology, biome, and low-frequency coherent reach noise
 * (no noisy block checkerboard), then layers three bands outward from the waterline:
 * shallow bed &amp; wet rim (0–2 blocks), beach/bar shelf (2–6 blocks), and cut-bank valley slope.</p>
 */
public final class RiverBankHabitat {
    private static final int[] COARSE_RADII = new int[]{1, 2, 4, 6, 8};
    private static final int[][] CARDINAL = new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
    private static final int[][] DIAGONAL = new int[][]{{1, 1}, {1, -1}, {-1, 1}, {-1, -1}};

    private static final BlockState SAND = Blocks.SAND.defaultBlockState();
    private static final BlockState RED_SAND = Blocks.RED_SAND.defaultBlockState();
    private static final BlockState SANDSTONE = Blocks.SANDSTONE.defaultBlockState();
    private static final BlockState RED_SANDSTONE = Blocks.RED_SANDSTONE.defaultBlockState();
    private static final BlockState GRAVEL = Blocks.GRAVEL.defaultBlockState();
    private static final BlockState CLAY = Blocks.CLAY.defaultBlockState();
    private static final BlockState MUD = Blocks.MUD.defaultBlockState();
    private static final BlockState PACKED_MUD = Blocks.PACKED_MUD.defaultBlockState();
    private static final BlockState COARSE_DIRT = Blocks.COARSE_DIRT.defaultBlockState();
    private static final BlockState ROOTED_DIRT = Blocks.ROOTED_DIRT.defaultBlockState();
    private static final BlockState PODZOL = Blocks.PODZOL.defaultBlockState();
    private static final BlockState MOSS_BLOCK = Blocks.MOSS_BLOCK.defaultBlockState();
    private static final BlockState GRASS_BLOCK = Blocks.GRASS_BLOCK.defaultBlockState();
    private static final BlockState STONE = Blocks.STONE.defaultBlockState();
    private static final BlockState ANDESITE = Blocks.ANDESITE.defaultBlockState();
    private static final BlockState DIORITE = Blocks.DIORITE.defaultBlockState();
    private static final BlockState CALCITE = Blocks.CALCITE.defaultBlockState();
    private static final BlockState TUFF = Blocks.TUFF.defaultBlockState();
    private static final BlockState COBBLESTONE = Blocks.COBBLESTONE.defaultBlockState();
    private static final BlockState MOSSY_COBBLESTONE = Blocks.MOSSY_COBBLESTONE.defaultBlockState();
    private static final BlockState COBBLED_DEEPSLATE = Blocks.COBBLED_DEEPSLATE.defaultBlockState();
    private static final double BANK_LAKE_INFLUENCE_LIMIT = 0.16;
    private static final double CUT_BANK_RIVER_INFLUENCE_MIN = 0.19;
    private static final BlockState TERRACOTTA = Blocks.TERRACOTTA.defaultBlockState();
    private static final BlockState BROWN_TERRACOTTA = Blocks.DYED_TERRACOTTA.brown().defaultBlockState();
    private static final BlockState ORANGE_TERRACOTTA = Blocks.DYED_TERRACOTTA.orange().defaultBlockState();
    private static final BlockState DRIPSTONE_BLOCK = Blocks.DRIPSTONE_BLOCK.defaultBlockState();

    // Cached optional regional plant lookups (resolved once lazily after registry freeze/init).
    private static volatile BlockState cachedSedge;
    private static volatile BlockState cachedWoodlandShoots;
    private static volatile BlockState cachedWormwood;
    private static volatile BlockState cachedHeather;
    private static volatile BlockState cachedAlpineTuft;
    private static volatile BlockState cachedStoneLichen;
    private static volatile BlockState cachedThornScrub;
    private static volatile BlockState cachedTundraShrub;

    private RiverBankHabitat() {
    }

    public enum BankArchetype {
        SANDY_BEACH,
        GRAVEL_BAR,
        REED_MARSH,
        MOSSY_WOODLAND,
        ROCKY_BOULDER,
        LIMESTONE_CHALK,
        CLAY_BLUFF,
        ARID_WADI,
        TUNDRA_FROST
    }

    private record EdgeInfo(double dist, int waterY, RiverMorphology.Type style) {
        static final EdgeInfo FAR = new EdgeInfo(99.0, Integer.MIN_VALUE, null);
    }

    /**
     * Chunk-free deterministic riparian flora sampler for LOD/SGVK renderers.
     * Mirrors {@link #placeShallowWaterDecor} and {@link #placeDryBankDecor} for emergent reeds,
     * lotuses, sedges, tall grass, ferns, regional bank flora, and sugar cane.
     */
    public static void sampleRiparianColumn(
        TerrainEngine terrain,
        long seed,
        int x,
        int z,
        TerrainEngine.Column c,
        BlockState surfaceBlock,
        boolean fullWaterCap,
        LakePlantDecorator.LakePlantSink sink
    ) {
        if (!terrain.settings().riverReworkEnabled() || c == null || surfaceBlock == null || sink == null) {
            return;
        }
        double density = Math.clamp(terrain.settings().option(WorldOption.RIVER_RIPARIAN_DENSITY), 0.0, 2.0);
        if (density <= 0.0 || c.waterfall() || c.lake() || c.underground().present() || c.coastalDrop() > 0.1) {
            return;
        }
        int maxY = terrain.bounds().maxY();

        // 1. Shallow river edge emergent reeds, cattails & calm-water lotuses (depth 1..2, source water only)
        if (c.river() && c.waterLevel() > c.height()) {
            int depth = c.waterLevel() - c.height();
            int waterY = c.waterLevel();
            if (depth < 1 || depth > 2 || !fullWaterCap || waterY + 3 >= maxY || c.lakeInfluence() >= BANK_LAKE_INFLUENCE_LIMIT) {
                return;
            }
            int landDist = distanceToDryLand(terrain, x, z, waterY) <= 3.2 ? 2 : 9;
            if (landDist > 3) {
                return;
            }
            if (terrain.settings().waterWindTracesEnabled() && LakePlantDecorator.isBoatLandingGap(seed, x, z)) {
                return;
            }
            double macro = reachNoise(seed, x, z);
            double grain = detailNoise(seed, x, z);
            RiverMorphology.Type style = terrain.riverTypeAt(x, z, c);
            BankArchetype arch = classifyArchetype(terrain, seed, x, z, c, style, macro);
            long bits = TerrainNoise.hash(seed ^ 0x3C79AC492BA7B653L, x, z);
            double roll = TerrainNoise.unit(bits);

            if (depth == 1 && landDist <= 2 && c.temperature() > -0.22 && WetlandBlocks.suitableSediment(surfaceBlock)) {
                double reedChance = switch (arch) {
                    case REED_MARSH -> 0.44;
                    case MOSSY_WOODLAND -> 0.16;
                    case CLAY_BLUFF, LIMESTONE_CHALK -> 0.10;
                    case ARID_WADI -> 0.14;
                    case SANDY_BEACH, GRAVEL_BAR -> 0.05;
                    default -> 0.0;
                };
                double clump = smoothstep(-0.08, 0.42, grain);
                if (reedChance > 0.0 && roll < reedChance * clump * density) {
                    int age = 1 + (int) ((bits >>> 16) & 1L);
                    if (arch == BankArchetype.REED_MARSH && ((bits >>> 18) & 3L) == 0L) {
                        age = 2;
                    }
                    int count = 1 + (int) Long.remainderUnsigned(bits >>> 20, 3L);
                    Block plant = (arch == BankArchetype.REED_MARSH && ((bits >>> 22) & 3L) < 2L)
                        ? WetlandBlocks.CATTAIL
                        : WetlandBlocks.REED;
                    int rStyle = WetlandBlocks.reedStyle(x, z);
                    for (int i = 0; i <= age; i++) {
                        sink.accept(waterY + i, WetlandBlocks.reedSegment(plant, age, i, count, rStyle));
                    }
                    return;
                }
            }

            boolean calm = style == RiverMorphology.Type.QUIET || style == RiverMorphology.Type.LOWLAND
                || style == RiverMorphology.Type.MOUTH || style == RiverMorphology.Type.WOODED
                || arch == BankArchetype.REED_MARSH;
            if (calm && c.temperature() > -0.05 && WetlandBlocks.suitableSediment(surfaceBlock)) {
                double lotusChance = arch == BankArchetype.REED_MARSH ? 0.14 : (arch == BankArchetype.MOSSY_WOODLAND ? 0.05 : 0.025);
                double padCluster = smoothstep(0.18, 0.58, TerrainNoise.simplex(seed ^ 0x1A2B3C4D5E6FL, x, z, 18.0));
                if (roll > 0.55 && (roll - 0.55) < lotusChance * padCluster * density) {
                    int pick = (int) ((bits >>> 24) & 7L);
                    Block blossom = switch (pick) {
                        case 0 -> c.temperature() > 0.18 ? WetlandBlocks.PINK_LOTUS : WetlandBlocks.BLOOMING_LILY_PAD;
                        case 1 -> WetlandBlocks.WHITE_LOTUS;
                        case 2, 3 -> WetlandBlocks.BLOOMING_LILY_PAD;
                        default -> Blocks.LILY_PAD;
                    };
                    sink.accept(waterY + 1, blossom.defaultBlockState());
                }
            }
            return;
        }

        // 2. Dry riparian bank flora (within ~8.4 blocks of river waterline)
        if (c.riverInfluence() < 0.28 || c.lakeInfluence() >= BANK_LAKE_INFLUENCE_LIMIT || c.height() + 2 >= maxY) {
            return;
        }
        if (!isDecorGround(surfaceBlock)) {
            return;
        }
        EdgeInfo edge = probeWaterEdge(terrain, x, z);
        int y = c.height();
        if (edge.dist > 8.4 || (y - edge.waterY) > 6) {
            return;
        }
        double macro = reachNoise(seed, x, z);
        double grain = detailNoise(seed, x, z);
        BankArchetype arch = classifyArchetype(terrain, seed, x, z, c, edge.style, macro);
        long bits = TerrainNoise.hash(seed ^ 0x517CC1B727220A95L, x, z);
        double roll = TerrainNoise.unit(bits);
        boolean soil = grassSoil(surfaceBlock);
        boolean sand = surfaceBlock.is(Blocks.SAND) || surfaceBlock.is(Blocks.RED_SAND);
        boolean gravel = surfaceBlock.is(Blocks.GRAVEL);
        boolean stone = isStoneDecorGround(surfaceBlock);
        boolean lichenRock = RegionalPlants.rock(surfaceBlock);
        boolean rim = edge.dist <= 2.1 && (y - edge.waterY) <= 1;
        double fade = 1.0 - smoothstep(2.0, 8.2, edge.dist);
        double d = density * (0.45 + 0.55 * fade);

        // Sugar cane strictly adjacent to water
        if ((arch == BankArchetype.REED_MARSH || arch == BankArchetype.SANDY_BEACH || arch == BankArchetype.ARID_WADI)
            && edge.dist <= 1.45 && (soil || sand) && c.temperature() > -0.15
            && roll < (arch == BankArchetype.ARID_WADI ? 0.09 : 0.055) * d) {
            int h = 1 + (int) ((bits >>> 20) % 3L);
            for (int i = 1; i <= h && y + i < maxY; i++) {
                sink.accept(y + i, Blocks.SUGAR_CANE.defaultBlockState());
            }
            return;
        }

        // Preserve exact clutter roll intervals from placeDryBankDecor so LOD flora density matches chunk placement 1:1.
        BlockState decor = null;
        switch (arch) {
            case SANDY_BEACH -> {
                if (sand && roll < 0.14 * d && grain > 0.1) {
                    // clutter: SAND_DRIFT
                } else if (rim && (sand || gravel) && roll < 0.20 * d) {
                    // clutter: SEASHELLS
                } else if (roll < 0.25 * d) {
                    // clutter: RIVER_PEBBLES / DRIFTWOOD_ROOTS
                } else if (sand && edge.dist >= 3 && roll < 0.29 * d && grain < -0.15) {
                    decor = Blocks.SHORT_DRY_GRASS.defaultBlockState();
                }
            }
            case GRAVEL_BAR -> {
                if ((gravel || stone || soil) && roll < 0.26 * d) {
                    // clutter: STONE_PEBBLES / RIVER_PEBBLES
                } else if (roll < 0.31 * d) {
                    // clutter: DRIFTWOOD_ROOTS
                } else if (soil && edge.dist >= 3 && roll < 0.38 * d && grain < -0.1) {
                    decor = sedgeState();
                }
            }
            case REED_MARSH -> {
                if (soil && roll < 0.34 * d && grain > -0.25) {
                    if (roll < 0.16 * d) {
                        decor = sedgeState();
                    } else if (roll < 0.25 * d && y + 2 < maxY) {
                        sink.accept(y + 1, Blocks.TALL_GRASS.defaultBlockState().setValue(BlockStateProperties.DOUBLE_BLOCK_HALF, DoubleBlockHalf.LOWER));
                        sink.accept(y + 2, Blocks.TALL_GRASS.defaultBlockState().setValue(BlockStateProperties.DOUBLE_BLOCK_HALF, DoubleBlockHalf.UPPER));
                        return;
                    } else if (roll < 0.30 * d) {
                        decor = Blocks.FERN.defaultBlockState();
                    } else {
                        decor = c.temperature() > 0.18 ? Blocks.BLUE_ORCHID.defaultBlockState() : Blocks.FIREFLY_BUSH.defaultBlockState();
                    }
                }
            }
            case MOSSY_WOODLAND -> {
                if (roll < 0.12 * d && grain > 0.05) {
                    decor = Blocks.MOSS_CARPET.defaultBlockState();
                } else if (soil && roll < 0.22 * d) {
                    decor = (bits & 1L) == 0L ? Blocks.FERN.defaultBlockState() : woodlandShootsState();
                }
            }
            case ROCKY_BOULDER -> {
                if (roll < 0.20 * d) {
                    // clutter: MOSSY_PEBBLES / RIVER_PEBBLES
                } else if (roll < 0.27 * d && grain > 0.05 && (c.humidity() > 0.05 ? (stone || lichenRock) : lichenRock)) {
                    decor = c.humidity() > 0.05 ? Blocks.MOSS_CARPET.defaultBlockState() : stoneLichenState();
                } else if (soil && roll < 0.32 * d) {
                    decor = c.temperature() < -0.15 ? alpineTuftState() : Blocks.FERN.defaultBlockState();
                }
            }
            case LIMESTONE_CHALK -> {
                if (roll < 0.18 * d) {
                    // clutter: STONE_PEBBLES
                } else if (soil && roll < 0.29 * d) {
                    int p = (int) ((bits >>> 16) & 3L);
                    decor = switch (p) {
                        case 0 -> Blocks.OXEYE_DAISY.defaultBlockState();
                        case 1 -> Blocks.AZURE_BLUET.defaultBlockState();
                        case 2 -> heatherState();
                        default -> sedgeState();
                    };
                }
            }
            case CLAY_BLUFF -> {
                if (roll < 0.14 * d) {
                    // clutter: SANDSTONE_PEBBLES
                } else if (roll < 0.20 * d) {
                    // clutter: DRIFTWOOD_ROOTS
                } else if ((soil || sand) && roll < 0.27 * d) {
                    boolean desertDry = isTrueDesertDryGrass(terrain, seed, x, z, c);
                    decor = (bits & 1L) == 0L
                        ? (desertDry ? Blocks.SHORT_DRY_GRASS.defaultBlockState() : (soil ? Blocks.SHORT_GRASS.defaultBlockState() : null))
                        : wormwoodState();
                }
            }
            case ARID_WADI -> {
                if (rim && soil && roll < 0.26 * d) {
                    decor = (bits & 1L) == 0L ? Blocks.SHORT_GRASS.defaultBlockState() : sedgeState();
                } else if (sand && roll < 0.12 * d && grain > 0.15) {
                    // clutter: SAND_DRIFT
                } else if (roll < 0.19 * d) {
                    // clutter: SANDSTONE_PEBBLES
                } else if ((soil || sand) && roll < 0.25 * d) {
                    boolean desertDry = isTrueDesertDryGrass(terrain, seed, x, z, c);
                    int p = (int) ((bits >>> 16) & 3L);
                    decor = switch (p) {
                        case 0 -> desertDry ? Blocks.DEAD_BUSH.defaultBlockState() : wormwoodState();
                        case 1 -> thornScrubState();
                        case 2 -> wormwoodState();
                        default -> desertDry ? Blocks.SHORT_DRY_GRASS.defaultBlockState() : (soil ? Blocks.SHORT_GRASS.defaultBlockState() : null);
                    };
                }
            }
            case TUNDRA_FROST -> {
                if (roll < 0.20 * d) {
                    // clutter: DEEPSLATE_PEBBLES / RIVER_PEBBLES
                } else if (soil && roll < 0.28 * d) {
                    decor = (bits & 1L) == 0L ? tundraShrubState() : alpineTuftState();
                }
            }
        }
        if (decor != null) {
            sink.accept(y + 1, decor);
        }
    }

    public static ColumnBlocks.SurfaceLayer adjust(
        TerrainEngine terrain, long seed, TerrainEngine.Column c, int x, int z, ColumnBlocks.SurfaceLayer existing
    ) {
        if (!terrain.settings().riverReworkEnabled() || existing.soilDepth() < 1) {
            return existing;
        }
        if (c.waterfall() || c.lake() || c.underground().present() || c.coastalDrop() > 0.1) {
            return existing;
        }
        BlockState old = existing.surface();
        if (!isAdjustableSurface(old)) {
            return existing;
        }

        // 1. Shallow submerged river bed & waterline sediment (depth 1..7)
        if (c.river() && c.waterLevel() > c.height()) {
            int depth = c.waterLevel() - c.height();
            if (depth > 7 || c.lakeInfluence() >= BANK_LAKE_INFLUENCE_LIMIT) {
                return existing;
            }
            double macro = reachNoise(seed, x, z);
            double grain = detailNoise(seed, x, z);
            double micro = microNoise(seed, x, z);
            RiverMorphology.Type style = terrain.riverTypeAt(x, z, c);
            BankArchetype arch = classifyArchetype(terrain, seed, x, z, c, style, macro);
            double landDist = depth <= 2 ? distanceToDryLand(terrain, x, z, c.waterLevel()) : 9.0;
            return adjustWetBed(arch, c, existing, old, depth, landDist, grain + micro * 0.25);
        }

        // 2. Dry river valley & banks
        if (c.waterLevel() >= c.height() || c.height() < 63 || c.height() > 280) {
            return existing;
        }
        if (c.riverInfluence() < 0.08) {
            return existing;
        }

        // Fast actual cut-bank slope check (c.slope() is pre-carve raw terrain slope).
        double cutSlope = c.slope();
        if (c.riverInfluence() >= 0.08 && c.riverInfluence() <= 0.99) {
            int h = c.height();
            int maxDiff = Math.max(
                Math.max(Math.abs(h - terrain.sample(x + 2, z).height()), Math.abs(h - terrain.sample(x - 2, z).height())),
                Math.max(Math.abs(h - terrain.sample(x, z + 2).height()), Math.abs(h - terrain.sample(x, z - 2).height()))
            );
            cutSlope = Math.max(cutSlope, maxDiff * 0.5);
        }

        // Probe exact Euclidean waterline proximity across the entire inner valley apron (no hard 0.62 snap).
        EdgeInfo edge = (c.riverInfluence() >= 0.28 && c.lakeInfluence() < BANK_LAKE_INFLUENCE_LIMIT)
            ? probeWaterEdge(terrain, x, z)
            : EdgeInfo.FAR;

        boolean steepCutBank = cutSlope >= 0.85 && c.riverInfluence() >= CUT_BANK_RIVER_INFLUENCE_MIN && c.lakeInfluence() < 0.18;
        if (edge.dist > 8.6 && !steepCutBank) {
            return existing;
        }

        double macro = reachNoise(seed, x, z);
        double grain = detailNoise(seed, x, z);
        double micro = microNoise(seed, x, z);
        RiverMorphology.Type style = edge.style != null ? edge.style : probeNearbyStyle(terrain, x, z);
        BankArchetype arch = classifyArchetype(terrain, seed, x, z, c, style, macro);
        int aboveWater = edge.waterY != Integer.MIN_VALUE ? (c.height() - edge.waterY) : 99;

        // Zone A: Steep cut-bank valley wall -> expose dipping, warped geological strata instead of flat zebra stripes.
        if (steepCutBank && (edge.dist > 2.2 || aboveWater >= 3)) {
            ColumnBlocks.SurfaceLayer bluff = adjustSteepCutBank(arch, c, existing, seed, x, c.height(), z, cutSlope, macro, grain, micro);
            if (bluff != null) {
                return bluff;
            }
        }

        if (edge.dist > 8.6 || aboveWater > 7) {
            return existing;
        }

        // Zone B: Continuous 4-belt transition (wet rim -> active bar -> feathered bank -> wispy outer blend).
        double effectiveReach = edge.dist - grain * 2.15 - macro * 0.45 - micro * 0.60;
        boolean red = old.is(Blocks.RED_SAND) || c.biome() == BiomeKind.BADLANDS || c.biome() == BiomeKind.WOODED_BADLANDS || c.biome() == BiomeKind.BRYCE_HOODOOS;
        return adjustDryBank(arch, c, existing, old, edge.dist, aboveWater, effectiveReach, macro, grain, micro, red, x, z, seed);
    }

    private static ColumnBlocks.SurfaceLayer adjustWetBed(
        BankArchetype arch, TerrainEngine.Column c, ColumnBlocks.SurfaceLayer existing, BlockState old, int depth, double landDist, double grain
    ) {
        boolean nearShore = landDist <= 3.2;
        boolean red = old.is(Blocks.RED_SAND)
            || c.biome() == BiomeKind.BADLANDS
            || c.biome() == BiomeKind.WOODED_BADLANDS
            || c.biome() == BiomeKind.BRYCE_HOODOOS;
        BlockState sand = red ? RED_SAND : SAND;
        BlockState subSand = red ? RED_SANDSTONE : COARSE_DIRT;
        BlockState top = null;
        BlockState sub = existing.subsoil();

        switch (arch) {
            case SANDY_BEACH, ARID_WADI -> {
                if (nearShore || (depth <= 4 && grain > -0.25)) {
                    top = (arch == BankArchetype.ARID_WADI && grain < -0.35) ? PACKED_MUD : sand;
                    sub = subSand;
                } else if (depth <= 6 && grain > 0.28) {
                    top = GRAVEL;
                    sub = COARSE_DIRT;
                }
            }
            case GRAVEL_BAR -> {
                if (nearShore || depth <= 4) {
                    if (grain > 0.42) {
                        top = ANDESITE;
                        sub = STONE;
                    } else if (grain < -0.38 && depth >= 2) {
                        top = CLAY;
                        sub = CLAY;
                    } else {
                        top = GRAVEL;
                        sub = STONE;
                    }
                }
            }
            case REED_MARSH -> {
                if (nearShore && depth <= 2) {
                    top = grain > 0.22 ? CLAY : MUD;
                    sub = MUD;
                } else if (depth <= 5 && grain > 0.1) {
                    top = grain > 0.48 ? CLAY : MUD;
                    sub = COARSE_DIRT;
                }
            }
            case MOSSY_WOODLAND -> {
                if (nearShore && depth <= 2) {
                    top = grain > 0.35 ? CLAY : (grain < -0.2 ? GRAVEL : MUD);
                    sub = COARSE_DIRT;
                } else if (depth <= 4 && grain > 0.25) {
                    top = GRAVEL;
                    sub = COARSE_DIRT;
                }
            }
            case ROCKY_BOULDER -> {
                if (nearShore || grain > -0.1) {
                    top = grain > 0.45 ? TUFF : (grain > 0.05 ? ANDESITE : (grain < -0.35 ? GRAVEL : STONE));
                    sub = STONE;
                }
            }
            case LIMESTONE_CHALK -> {
                if (nearShore || depth <= 4) {
                    top = grain > 0.3 ? CALCITE : (grain < -0.25 ? CLAY : GRAVEL);
                    sub = DIORITE;
                }
            }
            case CLAY_BLUFF -> {
                if (nearShore || depth <= 4) {
                    top = grain > 0.25 ? CLAY : (grain < -0.3 ? GRAVEL : PACKED_MUD);
                    sub = PACKED_MUD;
                }
            }
            case TUNDRA_FROST -> {
                if (nearShore || depth <= 4) {
                    top = grain > 0.35 ? TUFF : (grain < -0.35 ? COBBLED_DEEPSLATE : GRAVEL);
                    sub = TUFF;
                }
            }
        }
        return top != null && (!top.equals(old) || !sub.equals(existing.subsoil()))
            ? new ColumnBlocks.SurfaceLayer(top, safeSubsoil(top, sub), Math.max(2, existing.soilDepth()))
            : existing;
    }

    private static ColumnBlocks.SurfaceLayer adjustDryBank(
        BankArchetype arch, TerrainEngine.Column c, ColumnBlocks.SurfaceLayer existing, BlockState old,
        double edgeDist, int aboveWater, double effReach, double macro, double grain, double micro, boolean red, int x, int z, long seed
    ) {
        BlockState sand = red ? RED_SAND : SAND;
        BlockState sandstone = red ? RED_SANDSTONE : SANDSTONE;
        boolean rim = edgeDist <= 1.85 && aboveWater <= 2;
        boolean outerWisps = edgeDist >= 5.2 && aboveWater <= 6;
        double warp = grain * 0.72 + micro * 0.28;
        double edgeBias = TerrainNoise.unit(TerrainNoise.hash(seed ^ 0x62A9D9ED799705F5L, x, z));
        BlockState top = null;
        BlockState sub = existing.subsoil();

        switch (arch) {
            case SANDY_BEACH -> {
                if (rim && effReach <= 2.35) {
                    top = warp < -0.45 ? GRAVEL : sand;
                    sub = sandstone;
                } else if (effReach <= 4.3 && aboveWater <= 3) {
                    top = (effReach > 3.0 && warp < -0.05) ? COARSE_DIRT : sand;
                    sub = COARSE_DIRT;
                } else if (effReach <= 6.1 && aboveWater <= 4 && warp > 0.12) {
                    top = (effReach > 4.9 && macro < -0.1) ? ROOTED_DIRT : COARSE_DIRT;
                    sub = COARSE_DIRT;
                } else if (outerWisps && effReach <= 7.4 && warp > 0.34 && c.humidity() > -0.15) {
                    top = COARSE_DIRT;
                    sub = existing.subsoil();
                }
            }
            case GRAVEL_BAR -> {
                if (rim) {
                    top = warp > 0.48 ? ANDESITE : (warp < -0.44 ? CLAY : GRAVEL);
                    sub = COARSE_DIRT;
                } else if (effReach <= 4.6 && aboveWater <= 3) {
                    top = warp > 0.44 ? ANDESITE : (warp < -0.22 && effReach > 2.6 ? COARSE_DIRT : GRAVEL);
                    sub = COARSE_DIRT;
                } else if (effReach <= 6.4 && aboveWater <= 5 && warp > 0.08) {
                    top = (edgeBias < 0.3 && effReach < 5.6 && warp > 0.28) ? GRAVEL : COARSE_DIRT;
                    sub = COARSE_DIRT;
                } else if (outerWisps && effReach <= 7.5 && warp > 0.36) {
                    top = ROOTED_DIRT;
                    sub = existing.subsoil();
                }
            }
            case REED_MARSH -> {
                if (edgeDist <= 1.45 && aboveWater <= 1) {
                    top = warp > 0.32 ? CLAY : MUD;
                    sub = MUD;
                } else if (effReach <= 3.3 && aboveWater <= 2) {
                    top = warp > 0.24 ? PACKED_MUD : (warp < -0.24 ? ROOTED_DIRT : MUD);
                    sub = MUD;
                } else if (effReach <= 5.8 && aboveWater <= 4 && warp > 0.08) {
                    top = c.humidity() > 0.12 && effReach < 4.9 ? MOSS_BLOCK : ROOTED_DIRT;
                    sub = ROOTED_DIRT;
                } else if (outerWisps && effReach <= 7.3 && warp > 0.32 && c.humidity() > 0.1) {
                    top = ROOTED_DIRT;
                    sub = existing.subsoil();
                }
            }
            case MOSSY_WOODLAND -> {
                boolean taiga = c.biome() == BiomeKind.TAIGA || c.biome() == BiomeKind.OLD_GROWTH_PINE_TAIGA
                    || c.biome() == BiomeKind.SNOWY_TAIGA || c.biome() == BiomeKind.LARCH_WOODLAND;
                if (edgeDist <= 1.45 && aboveWater <= 1) {
                    top = warp > 0.30 ? MUD : (warp < -0.32 ? GRAVEL : ROOTED_DIRT);
                    sub = ROOTED_DIRT;
                } else if (effReach <= 3.7 && aboveWater <= 2) {
                    if (warp > 0.20) {
                        top = MOSS_BLOCK;
                        sub = ROOTED_DIRT;
                    } else if (warp < -0.20) {
                        top = taiga ? PODZOL : COARSE_DIRT;
                        sub = ROOTED_DIRT;
                    } else {
                        top = ROOTED_DIRT;
                        sub = ROOTED_DIRT;
                    }
                } else if (effReach <= 6.2 && aboveWater <= 4 && warp > 0.10) {
                    top = taiga ? PODZOL : (effReach < 4.8 && warp > 0.32 ? MOSS_BLOCK : ROOTED_DIRT);
                    sub = ROOTED_DIRT;
                } else if (outerWisps && effReach <= 7.6 && warp > 0.36) {
                    top = taiga ? PODZOL : COARSE_DIRT;
                    sub = existing.subsoil();
                }
            }
            case ROCKY_BOULDER -> {
                if (rim || (effReach <= 4.1 && aboveWater <= 4)) {
                    if (warp > 0.40 && c.humidity() > -0.1) {
                        top = c.mineral() > 0.25 ? TUFF : ANDESITE;
                    } else if (warp > 0.08) {
                        top = ANDESITE;
                    } else if (warp < -0.36) {
                        top = GRAVEL;
                    } else {
                        top = c.mineral() > 0.25 ? TUFF : STONE;
                    }
                    sub = STONE;
                } else if (effReach <= 6.5 && aboveWater <= 5 && warp > 0.12) {
                    top = effReach < 5.1 && warp > 0.34 ? ANDESITE : (edgeBias < 0.35 && effReach < 5.5 ? GRAVEL : COARSE_DIRT);
                    sub = STONE;
                } else if (outerWisps && effReach <= 7.8 && warp > 0.38) {
                    top = COARSE_DIRT;
                    sub = existing.subsoil();
                }
            }
            case LIMESTONE_CHALK -> {
                if (rim) {
                    top = warp > 0.18 ? CALCITE : (warp < -0.34 ? GRAVEL : DIORITE);
                    sub = DIORITE;
                } else if (effReach <= 4.4 && aboveWater <= 4) {
                    top = warp > 0.14 ? CALCITE : (warp < -0.30 ? SAND : DIORITE);
                    sub = CALCITE;
                } else if (effReach <= 6.4 && aboveWater <= 5 && warp > 0.14) {
                    top = effReach < 5.2 && warp > 0.34 ? DIORITE : COARSE_DIRT;
                    sub = CALCITE;
                } else if (outerWisps && effReach <= 7.5 && warp > 0.38) {
                    top = COARSE_DIRT;
                    sub = existing.subsoil();
                }
            }
            case CLAY_BLUFF -> {
                if (edgeDist <= 1.45 && aboveWater <= 1) {
                    top = warp > 0.14 ? CLAY : PACKED_MUD;
                    sub = PACKED_MUD;
                } else if (effReach <= 3.9 && aboveWater <= 3) {
                    top = warp > 0.34 ? TERRACOTTA : (warp < -0.22 ? COARSE_DIRT : PACKED_MUD);
                    sub = PACKED_MUD;
                } else if (effReach <= 6.0 && aboveWater <= 4 && warp > 0.16) {
                    top = COARSE_DIRT;
                    sub = PACKED_MUD;
                }
            }
            case ARID_WADI -> {
                // Subtle lush oasis fringe right against the water in arid/savanna rivers
                if (edgeDist <= 1.45 && aboveWater <= 1) {
                    if (warp > -0.06 && c.biome() != BiomeKind.BADLANDS) {
                        top = warp > 0.40 ? MUD : GRASS_BLOCK;
                        sub = MUD;
                    } else {
                        top = PACKED_MUD;
                        sub = PACKED_MUD;
                    }
                } else if (edgeDist <= 2.35 && aboveWater <= 1 && warp > 0.32 && c.biome() != BiomeKind.BADLANDS) {
                    top = GRASS_BLOCK;
                    sub = COARSE_DIRT;
                } else if (effReach <= 5.0 && aboveWater <= 3) {
                    top = warp > 0.38 ? PACKED_MUD : (warp < -0.40 ? sandstone : sand);
                    sub = sandstone;
                } else if (outerWisps && effReach <= 6.8 && warp > 0.28) {
                    top = COARSE_DIRT;
                    sub = sandstone;
                }
            }
            case TUNDRA_FROST -> {
                if (rim) {
                    top = warp > 0.28 ? TUFF : (warp < -0.34 ? COBBLED_DEEPSLATE : GRAVEL);
                    sub = TUFF;
                } else if (effReach <= 4.3 && aboveWater <= 3) {
                    top = warp > 0.22 ? COARSE_DIRT : GRAVEL;
                    sub = TUFF;
                } else if (effReach <= 6.2 && aboveWater <= 4 && warp > 0.15) {
                    top = COARSE_DIRT;
                    sub = TUFF;
                }
            }
        }

        if (top == null) {
            return existing;
        }
        BlockState finalSub = safeSubsoil(top, sub);
        if (top.equals(old) && finalSub.equals(existing.subsoil())) {
            return existing;
        }
        return new ColumnBlocks.SurfaceLayer(top, finalSub, Math.max(2, existing.soilDepth()));
    }

    private static ColumnBlocks.SurfaceLayer adjustSteepCutBank(
        BankArchetype arch, TerrainEngine.Column c, ColumnBlocks.SurfaceLayer existing,
        long seed, int x, int y, int z, double cutSlope, double macro, double grain, double micro
    ) {
        double threshold = (arch == BankArchetype.ROCKY_BOULDER || arch == BankArchetype.CLAY_BLUFF || arch == BankArchetype.LIMESTONE_CHALK)
            ? 0.80
            : 1.00;
        if (cutSlope + grain * 0.22 + micro * 0.08 < threshold) {
            return null;
        }
        // Dipping, domain-warped geological strata so cut-banks never read as horizontal zebra stripes.
        long angleBits = TerrainNoise.mix(seed ^ 0x3197A42D95B1C63FL);
        double strike = TerrainNoise.unit(angleBits) * (Math.PI * 2.0);
        double dipRate = 0.035 + 0.045 * TerrainNoise.unit(TerrainNoise.mix(angleBits + 17L));
        double tiltedY = y + (x * Math.cos(strike) + z * Math.sin(strike)) * dipRate
            + macro * 3.8 + grain * 2.6 + micro * 0.85;
        int band = Math.floorMod((int) Math.floor(tiltedY), 12);
        boolean red = c.biome() == BiomeKind.BADLANDS || c.biome() == BiomeKind.WOODED_BADLANDS || c.biome() == BiomeKind.BRYCE_HOODOOS;
        BlockState face = switch (arch) {
            case ROCKY_BOULDER -> switch (band) {
                case 0, 1, 2, 7 -> ANDESITE;
                case 3, 4 -> c.mineral() > 0.15 ? TUFF : STONE;
                case 5, 8 -> c.humidity() > 0.08 && grain > 0.18 ? TUFF : STONE;
                case 9 -> macro > 0.1 ? STONE : ANDESITE;
                default -> STONE;
            };
            case LIMESTONE_CHALK -> (band == 3 || band == 4 || band == 9) ? DIORITE : CALCITE;
            case CLAY_BLUFF -> switch (band) {
                case 0, 1, 2, 6 -> PACKED_MUD;
                case 3, 8 -> TERRACOTTA;
                case 4, 5 -> red ? ORANGE_TERRACOTTA : BROWN_TERRACOTTA;
                case 9 -> DRIPSTONE_BLOCK;
                default -> COARSE_DIRT;
            };
            case ARID_WADI -> (band == 2 || band == 3 || band == 7 || band == 10)
                ? (red ? ORANGE_TERRACOTTA : TERRACOTTA)
                : (red ? RED_SANDSTONE : SANDSTONE);
            case TUNDRA_FROST -> (band <= 3 || band == 7) ? TUFF : (band == 5 || band == 10 ? COBBLED_DEEPSLATE : ANDESITE);
            case SANDY_BEACH -> (band <= 4 || band == 8) ? (red ? RED_SANDSTONE : SANDSTONE) : PACKED_MUD;
            case GRAVEL_BAR -> (band <= 3 || band == 7) ? ANDESITE : (band == 4 || band == 8 ? STONE : COARSE_DIRT);
            case MOSSY_WOODLAND -> switch (band) {
                case 0, 1, 5 -> ROOTED_DIRT;
                case 2, 3, 8 -> ANDESITE;
                case 4, 9 -> grain > 0.12 ? TUFF : STONE;
                default -> COARSE_DIRT;
            };
            case REED_MARSH -> (band <= 3 || band == 7) ? PACKED_MUD : (band == 5 || band == 10 ? CLAY : ROOTED_DIRT);
        };
        return new ColumnBlocks.SurfaceLayer(face, safeSubsoil(face, face), Math.max(3, existing.soilDepth()));
    }

    private static BlockState safeSubsoil(BlockState top, BlockState proposed) {
        if (proposed == null || proposed.is(Blocks.SAND) || proposed.is(Blocks.RED_SAND) || proposed.is(Blocks.GRAVEL)) {
            if (top.is(Blocks.RED_SAND)) return RED_SANDSTONE;
            if (top.is(Blocks.SAND)) return SANDSTONE;
            return COARSE_DIRT;
        }
        return proposed;
    }

    public static void place(ChunkAccess chunk, TerrainEngine terrain, long seed, List<BoundingBox> structureBoxes) {
        if (!terrain.settings().riverReworkEnabled()) {
            return;
        }
        double density = Math.clamp(terrain.settings().option(WorldOption.RIVER_RIPARIAN_DENSITY), 0.0, 2.0);
        if (density <= 0.0) {
            return;
        }
        Types type = chunk.hasPrimedHeightmap(Types.WORLD_SURFACE) ? Types.WORLD_SURFACE : Types.WORLD_SURFACE_WG;
        if (!chunk.hasPrimedHeightmap(type)) {
            return;
        }

        int x0 = chunk.getPos().getMinBlockX();
        int z0 = chunk.getPos().getMinBlockZ();
        MutableBlockPos pos = new MutableBlockPos();
        boolean waterWind = terrain.settings().waterWindTracesEnabled();

        for (int dz = 0; dz < 16; dz++) {
            for (int dx = 0; dx < 16; dx++) {
                int x = x0 + dx;
                int z = z0 + dz;
                TerrainEngine.Column column = terrain.sample(x, z);
                if (column.waterfall() || column.lake() || column.underground().present() || column.coastalDrop() > 0.1) {
                    continue;
                }

                // A. Shallow river edge water flora (reeds, cattails, lotuses, waterlogged pebbles)
                if (column.river() && column.waterLevel() > column.height()) {
                    int depth = column.waterLevel() - column.height();
                    if (depth >= 1 && depth <= 2 && column.lakeInfluence() < BANK_LAKE_INFLUENCE_LIMIT) {
                        placeShallowWaterDecor(chunk, terrain, column, structureBoxes, seed, x, z, depth, density, waterWind, pos);
                    }
                    continue;
                }

                // B. Dry bank flora, pebbles, sand drifts, driftwood & boulders
                if (column.riverInfluence() < 0.28 || column.lakeInfluence() >= BANK_LAKE_INFLUENCE_LIMIT || column.waterLevel() >= column.height()) {
                    continue;
                }
                int y = chunk.getHeight(type, dx, dz);
                if (y < chunk.getMinY() || y + 1 >= chunk.getMaxY() || column.height() != y) {
                    continue;
                }
                if (protectedBy(structureBoxes, x, y + 1, z) || !chunk.getBlockState(pos.set(x, y + 1, z)).isAir()) {
                    continue;
                }
                BlockState ground = chunk.getBlockState(pos.set(x, y, z));
                if (!isDecorGround(ground)) {
                    continue;
                }
                EdgeInfo edge = probeWaterEdge(terrain, x, z);
                if (edge.dist > 8.4 || (y - edge.waterY) > 6) {
                    continue;
                }

                double macro = reachNoise(seed, x, z);
                double grain = detailNoise(seed, x, z);
                BankArchetype arch = classifyArchetype(terrain, seed, x, z, column, edge.style, macro);
                long bits = TerrainNoise.hash(seed ^ 0x517CC1B727220A95L, x, z);
                double roll = TerrainNoise.unit(bits);

                placeDryBankDecor(chunk, terrain, column, arch, edge, ground, structureBoxes, seed, x, y, z, x0, z0, density, grain, roll, bits, pos);
            }
        }
    }

    private static void placeShallowWaterDecor(
        ChunkAccess chunk, TerrainEngine terrain, TerrainEngine.Column c, List<BoundingBox> boxes,
        long seed, int x, int z, int depth, double density, boolean waterWind, MutableBlockPos pos
    ) {
        int waterY = c.waterLevel();
        int bedY = c.height();
        if (bedY < chunk.getMinY() || waterY + 3 >= chunk.getMaxY()) {
            return;
        }
        int landDist = distanceToDryLand(terrain, x, z, waterY) <= 3.2 ? 2 : 9;
        if (landDist > 3 || (depth == 2 && landDist > 3)) {
            return;
        }
        if (protectedBy(boxes, x, waterY + 1, z)) {
            return;
        }
        // Only place waterlogged reeds/pebbles and floating lily pads on full-height source water;
        // placing them on SLOPED_RIVER[1..7] either pops the surface up to a full block or floats pads above water.
        BlockState waterState = chunk.getBlockState(pos.set(x, waterY, z));
        if (!waterState.is(Blocks.WATER) || !waterState.getFluidState().isSource()) {
            return;
        }
        if (waterWind && LakePlantDecorator.isBoatLandingGap(seed, x, z)) {
            return;
        }

        double macro = reachNoise(seed, x, z);
        double grain = detailNoise(seed, x, z);
        RiverMorphology.Type style = terrain.riverTypeAt(x, z, c);
        BankArchetype arch = classifyArchetype(terrain, seed, x, z, c, style, macro);
        long bits = TerrainNoise.hash(seed ^ 0x3C79AC492BA7B653L, x, z);
        double roll = TerrainNoise.unit(bits);
        BlockState bed = chunk.getBlockState(pos.set(x, bedY, z));

        // 1. Emergent reeds & cattails (strictly depth == 1 and right along the shore, clustered in natural tufts)
        if (depth == 1 && landDist <= 2 && c.temperature() > -0.22 && WetlandBlocks.suitableSediment(bed)) {
            double reedChance = switch (arch) {
                case REED_MARSH -> 0.44;
                case MOSSY_WOODLAND -> 0.16;
                case CLAY_BLUFF, LIMESTONE_CHALK -> 0.10;
                case ARID_WADI -> 0.14;
                case SANDY_BEACH, GRAVEL_BAR -> 0.05;
                default -> 0.0;
            };
            double clump = smoothstep(-0.08, 0.42, grain);
            if (reedChance > 0.0 && roll < reedChance * clump * density && chunk.getBlockState(pos.set(x, waterY + 1, z)).isAir()) {
                int age = 1 + (int) ((bits >>> 16) & 1L);
                if (arch == BankArchetype.REED_MARSH && ((bits >>> 18) & 3L) == 0L && chunk.getBlockState(pos.set(x, waterY + 2, z)).isAir()) {
                    age = 2;
                }
                if (age == 1 || chunk.getBlockState(pos.set(x, waterY + 2, z)).isAir()) {
                    int count = 1 + (int) Long.remainderUnsigned(bits >>> 20, 3L);
                    Block plant = (arch == BankArchetype.REED_MARSH && ((bits >>> 22) & 3L) < 2L)
                        ? WetlandBlocks.CATTAIL
                        : WetlandBlocks.REED;
                    int rStyle = WetlandBlocks.reedStyle(x, z);
                    for (int i = 0; i <= age; i++) {
                        chunk.setBlockState(pos.set(x, waterY + i, z), WetlandBlocks.reedSegment(plant, age, i, count, rStyle));
                    }
                    return;
                }
            }
        }

        // 2. Floating lily pads & lotuses in calm marginal shallows (depth 1..2, never in central channel)
        boolean calm = style == RiverMorphology.Type.QUIET || style == RiverMorphology.Type.LOWLAND
            || style == RiverMorphology.Type.MOUTH || style == RiverMorphology.Type.WOODED
            || arch == BankArchetype.REED_MARSH;
        if (calm && c.temperature() > -0.05 && WetlandBlocks.suitableSediment(bed)
            && chunk.getBlockState(pos.set(x, waterY + 1, z)).isAir()) {
            double lotusChance = arch == BankArchetype.REED_MARSH ? 0.14 : (arch == BankArchetype.MOSSY_WOODLAND ? 0.05 : 0.025);
            double padCluster = smoothstep(0.18, 0.58, TerrainNoise.simplex(seed ^ 0x1A2B3C4D5E6FL, x, z, 18.0));
            if (roll > 0.55 && (roll - 0.55) < lotusChance * padCluster * density) {
                int pick = (int) ((bits >>> 24) & 7L);
                Block blossom = switch (pick) {
                    case 0 -> c.temperature() > 0.18 ? WetlandBlocks.PINK_LOTUS : WetlandBlocks.BLOOMING_LILY_PAD;
                    case 1 -> WetlandBlocks.WHITE_LOTUS;
                    case 2, 3 -> WetlandBlocks.BLOOMING_LILY_PAD;
                    default -> Blocks.LILY_PAD;
                };
                chunk.setBlockState(pos.set(x, waterY + 1, z), blossom.defaultBlockState());
                return;
            }
        }

        // 3. Waterlogged pebbles on rocky/gravel shallows (depth == 1)
        if (depth == 1 && landDist <= 2 && (arch == BankArchetype.GRAVEL_BAR || arch == BankArchetype.ROCKY_BOULDER || arch == BankArchetype.TUNDRA_FROST)) {
            if (roll < 0.18 * density && (bed.is(Blocks.GRAVEL) || bed.is(Blocks.ANDESITE) || bed.is(Blocks.STONE) || bed.is(Blocks.COBBLESTONE) || bed.is(Blocks.TUFF))) {
                int cnt = 1 + (int) ((bits >>> 28) % 3L);
                BlockState peb = (arch == BankArchetype.ROCKY_BOULDER && c.humidity() > 0.05 && (bits & 1L) == 0L)
                    ? ClutterBlocks.MOSSY_PEBBLES.withCount(cnt, true)
                    : ClutterBlocks.RIVER_PEBBLES.withCount(cnt, true);
                chunk.setBlockState(pos.set(x, waterY, z), peb);
            }
        }
    }

    private static void placeDryBankDecor(
        ChunkAccess chunk, TerrainEngine terrain, TerrainEngine.Column c, BankArchetype arch, EdgeInfo edge,
        BlockState ground, List<BoundingBox> boxes, long seed, int x, int y, int z, int x0, int z0,
        double density, double grain, double roll, long bits, MutableBlockPos pos
    ) {
        boolean soil = grassSoil(ground);
        boolean sand = ground.is(Blocks.SAND) || ground.is(Blocks.RED_SAND);
        boolean gravel = ground.is(Blocks.GRAVEL);
        boolean stone = isStoneDecorGround(ground);
        boolean lichenRock = RegionalPlants.rock(ground);
        boolean rim = edge.dist <= 2.1 && (y - edge.waterY) <= 1;
        double fade = 1.0 - smoothstep(2.0, 8.2, edge.dist);
        double d = density * (0.45 + 0.55 * fade);
        int cnt = 1 + (int) ((bits >>> 12) % 3L);

        // Occasional compact river boulder on rocky/gravel shores (strictly inside chunk bounds, never in deep channel)
        if ((arch == BankArchetype.ROCKY_BOULDER || arch == BankArchetype.GRAVEL_BAR || arch == BankArchetype.TUNDRA_FROST)
            && edge.dist <= 5 && c.slope() < 0.35 && roll < (arch == BankArchetype.ROCKY_BOULDER ? 0.022 : 0.009) * d) {
            if (placeBoulder(chunk, terrain, arch, c, boxes, x, y, z, x0, z0, bits, pos)) {
                return;
            }
        }

        // Occasional washed-up driftwood log on beaches, gravel bars, and mossy woodland shores
        if ((arch == BankArchetype.MOSSY_WOODLAND || arch == BankArchetype.GRAVEL_BAR || arch == BankArchetype.SANDY_BEACH)
            && edge.dist >= 2 && edge.dist <= 5 && c.slope() < 0.22
            && roll > 0.985 - (arch == BankArchetype.MOSSY_WOODLAND ? 0.012 : 0.005) * d) {
            if (placeDriftwood(chunk, terrain, c, boxes, seed, x, y, z, arch == BankArchetype.MOSSY_WOODLAND, pos)) {
                return;
            }
        }

        // Occasional sugar cane strictly 1 block adjacent to water (validated against actual water block!)
        if ((arch == BankArchetype.REED_MARSH || arch == BankArchetype.SANDY_BEACH || arch == BankArchetype.ARID_WADI)
            && edge.dist <= 1.45 && (soil || sand) && c.temperature() > -0.15
            && roll < (arch == BankArchetype.ARID_WADI ? 0.09 : 0.055) * d
            && hasAdjacentWaterInChunk(chunk, x, y, z, x0, z0, pos)) {
            int h = 1 + (int) ((bits >>> 20) % 3L);
            for (int i = 1; i <= h && y + i < chunk.getMaxY(); i++) {
                if (!chunk.getBlockState(pos.set(x, y + i, z)).isAir()) break;
                chunk.setBlockState(pos.set(x, y + i, z), Blocks.SUGAR_CANE.defaultBlockState());
            }
            return;
        }

        BlockState decor = null;
        switch (arch) {
            case SANDY_BEACH -> {
                if (sand && roll < 0.14 * d && grain > 0.1) {
                    int layers = 1 + (int) ((bits >>> 16) & 1L);
                    decor = ClutterBlocks.SAND_DRIFT.withState(layers, false, false, false, false);
                } else if (rim && (sand || gravel) && roll < 0.20 * d) {
                    decor = ClutterBlocks.SEASHELLS.withCount(Math.min(2, cnt), false);
                } else if (roll < 0.25 * d) {
                    decor = (bits & 1L) == 0L ? ClutterBlocks.RIVER_PEBBLES.withCount(cnt, false) : ClutterBlocks.DRIFTWOOD_ROOTS.withCount(1, false);
                } else if (sand && edge.dist >= 3 && roll < 0.29 * d && grain < -0.15) {
                    decor = Blocks.SHORT_DRY_GRASS.defaultBlockState();
                }
            }
            case GRAVEL_BAR -> {
                if ((gravel || stone || soil) && roll < 0.26 * d) {
                    decor = (bits & 3L) == 0L
                        ? ClutterBlocks.STONE_PEBBLES.withCount(cnt, false)
                        : ClutterBlocks.RIVER_PEBBLES.withCount(cnt, false);
                } else if (roll < 0.31 * d) {
                    decor = ClutterBlocks.DRIFTWOOD_ROOTS.withCount(1, false);
                } else if (soil && edge.dist >= 3 && roll < 0.38 * d && grain < -0.1) {
                    decor = sedgeState();
                }
            }
            case REED_MARSH -> {
                if (soil && roll < 0.34 * d && grain > -0.25) {
                    if (roll < 0.16 * d) {
                        decor = sedgeState();
                    } else if (roll < 0.25 * d && y + 2 < chunk.getMaxY() && chunk.getBlockState(pos.set(x, y + 2, z)).isAir()) {
                        placeDoublePlant(chunk, x, y, z, Blocks.TALL_GRASS, pos);
                        return;
                    } else if (roll < 0.30 * d) {
                        decor = Blocks.FERN.defaultBlockState();
                    } else {
                        decor = c.temperature() > 0.18 ? Blocks.BLUE_ORCHID.defaultBlockState() : Blocks.FIREFLY_BUSH.defaultBlockState();
                    }
                } else if (roll < 0.38 * d) {
                    decor = ClutterBlocks.DRIFTWOOD_ROOTS.withCount(1, false);
                }
            }
            case MOSSY_WOODLAND -> {
                boolean taiga = c.biome() == BiomeKind.TAIGA || c.biome() == BiomeKind.OLD_GROWTH_PINE_TAIGA
                    || c.biome() == BiomeKind.SNOWY_TAIGA || c.biome() == BiomeKind.LARCH_WOODLAND;
                if (roll < 0.12 * d && grain > 0.05) {
                    decor = Blocks.MOSS_CARPET.defaultBlockState();
                } else if (soil && roll < 0.22 * d) {
                    decor = (bits & 1L) == 0L ? Blocks.FERN.defaultBlockState() : woodlandShootsState();
                } else if (roll < 0.28 * d) {
                    decor = (bits & 1L) == 0L ? ClutterBlocks.MOSSY_PEBBLES.withCount(cnt, false) : ClutterBlocks.FALLEN_TWIGS.withCount(cnt, false);
                } else if (soil && roll < 0.32 * d) {
                    decor = taiga
                        ? ClutterBlocks.PINECONES.withCount(Math.min(2, cnt), false)
                        : ((bits & 1L) == 0L ? ClutterBlocks.BROWN_MUSHROOM_CLUSTER.withCount(1, false) : Blocks.LEAF_LITTER.defaultBlockState());
                } else if (soil && edge.dist >= 3 && roll < 0.35 * d && c.humidity() > 0.1) {
                    decor = ClutterBlocks.WILD_BERRY_CLUMP.withCount(1, false);
                }
            }
            case ROCKY_BOULDER -> {
                if (roll < 0.20 * d) {
                    decor = c.humidity() > 0.0 && (bits & 1L) == 0L
                        ? ClutterBlocks.MOSSY_PEBBLES.withCount(cnt, false)
                        : ClutterBlocks.RIVER_PEBBLES.withCount(cnt, false);
                } else if (roll < 0.27 * d && grain > 0.05 && (c.humidity() > 0.05 ? (stone || lichenRock) : lichenRock)) {
                    decor = c.humidity() > 0.05 ? Blocks.MOSS_CARPET.defaultBlockState() : stoneLichenState();
                } else if (soil && roll < 0.32 * d) {
                    decor = c.temperature() < -0.15 ? alpineTuftState() : Blocks.FERN.defaultBlockState();
                }
            }
            case LIMESTONE_CHALK -> {
                if (roll < 0.18 * d) {
                    decor = ClutterBlocks.STONE_PEBBLES.withCount(cnt, false);
                } else if (soil && roll < 0.29 * d) {
                    int p = (int) ((bits >>> 16) & 3L);
                    decor = switch (p) {
                        case 0 -> Blocks.OXEYE_DAISY.defaultBlockState();
                        case 1 -> Blocks.AZURE_BLUET.defaultBlockState();
                        case 2 -> heatherState();
                        default -> sedgeState();
                    };
                }
            }
            case CLAY_BLUFF -> {
                if (roll < 0.14 * d) {
                    decor = ClutterBlocks.SANDSTONE_PEBBLES.withCount(cnt, false);
                } else if (roll < 0.20 * d) {
                    decor = ClutterBlocks.DRIFTWOOD_ROOTS.withCount(1, false);
                } else if ((soil || sand) && roll < 0.27 * d) {
                    boolean desertDry = isTrueDesertDryGrass(terrain, seed, x, z, c);
                    if ((bits & 1L) == 0L) {
                        decor = desertDry
                            ? Blocks.SHORT_DRY_GRASS.defaultBlockState()
                            : (soil ? Blocks.SHORT_GRASS.defaultBlockState() : ClutterBlocks.SANDSTONE_PEBBLES.withCount(cnt, false));
                    } else {
                        decor = wormwoodState();
                    }
                }
            }
            case ARID_WADI -> {
                if (rim && soil && roll < 0.26 * d) {
                    decor = (bits & 1L) == 0L ? Blocks.SHORT_GRASS.defaultBlockState() : sedgeState();
                } else if (sand && roll < 0.12 * d && grain > 0.15) {
                    decor = ClutterBlocks.SAND_DRIFT.withState(1, false, false, false, false);
                } else if (roll < 0.19 * d) {
                    decor = ClutterBlocks.SANDSTONE_PEBBLES.withCount(cnt, false);
                } else if ((soil || sand) && roll < 0.25 * d) {
                    boolean desertDry = isTrueDesertDryGrass(terrain, seed, x, z, c);
                    int p = (int) ((bits >>> 16) & 3L);
                    decor = switch (p) {
                        case 0 -> desertDry ? Blocks.DEAD_BUSH.defaultBlockState() : wormwoodState();
                        case 1 -> thornScrubState();
                        case 2 -> wormwoodState();
                        default -> desertDry
                            ? Blocks.SHORT_DRY_GRASS.defaultBlockState()
                            : (soil ? Blocks.SHORT_GRASS.defaultBlockState() : ClutterBlocks.SANDSTONE_PEBBLES.withCount(cnt, false));
                    };
                }
            }
            case TUNDRA_FROST -> {
                if (roll < 0.20 * d) {
                    decor = (bits & 1L) == 0L
                        ? ClutterBlocks.DEEPSLATE_PEBBLES.withCount(cnt, false)
                        : ClutterBlocks.RIVER_PEBBLES.withCount(cnt, false);
                } else if (soil && roll < 0.28 * d) {
                    decor = (bits & 1L) == 0L ? tundraShrubState() : alpineTuftState();
                }
            }
        }

        if (decor != null) {
            chunk.setBlockState(pos.set(x, y + 1, z), decor);
        }
    }

    private static boolean placeBoulder(
        ChunkAccess chunk, TerrainEngine terrain, BankArchetype arch, TerrainEngine.Column c,
        List<BoundingBox> boxes, int x, int y, int z, int x0, int z0, long bits, MutableBlockPos pos
    ) {
        if (x <= x0 || x >= x0 + 14 || z <= z0 || z >= z0 + 14 || y + 3 >= chunk.getMaxY()) {
            return false;
        }
        if (protectedBy(boxes, x, y + 1, z)) {
            return false;
        }
        BlockState primary = switch (arch) {
            case TUNDRA_FROST -> (bits & 1L) == 0L ? TUFF : COBBLED_DEEPSLATE;
            case GRAVEL_BAR -> (bits & 1L) == 0L ? ANDESITE : COBBLESTONE;
            default -> c.humidity() > 0.05 && (bits & 1L) == 0L ? MOSSY_COBBLESTONE : ANDESITE;
        };
        BlockState secondary = arch == BankArchetype.TUNDRA_FROST ? COBBLED_DEEPSLATE : (c.humidity() > 0.1 ? MOSSY_COBBLESTONE : COBBLESTONE);
        chunk.setBlockState(pos.set(x, y + 1, z), primary);
        boolean twoTall = arch == BankArchetype.ROCKY_BOULDER && ((bits >>> 4) & 3L) == 0L;
        if (twoTall && chunk.getBlockState(pos.set(x, y + 2, z)).isAir()) {
            chunk.setBlockState(pos.set(x, y + 2, z), secondary);
            if (c.humidity() > 0.0 && chunk.getBlockState(pos.set(x, y + 3, z)).isAir()) {
                chunk.setBlockState(pos.set(x, y + 3, z), Blocks.MOSS_CARPET.defaultBlockState());
            }
        } else if (c.humidity() > 0.1 && (bits & 8L) == 0L && chunk.getBlockState(pos.set(x, y + 2, z)).isAir()) {
            chunk.setBlockState(pos.set(x, y + 2, z), Blocks.MOSS_CARPET.defaultBlockState());
        }
        // Optional 1-2 side stones for a grounded cluster
        for (int i = 0; i < 4; i++) {
            if (((bits >>> (6 + i)) & 1L) == 0L) continue;
            int bx = x + CARDINAL[i][0];
            int bz = z + CARDINAL[i][1];
            TerrainEngine.Column nc = terrain.sample(bx, bz);
            if (nc.height() == y && nc.waterLevel() < y && chunk.getBlockState(pos.set(bx, y + 1, bz)).isAir()) {
                chunk.setBlockState(pos.set(bx, y + 1, bz), (i & 1) == 0 ? secondary : primary);
            }
        }
        return true;
    }

    private static boolean placeDriftwood(
        ChunkAccess chunk, TerrainEngine terrain, TerrainEngine.Column source, List<BoundingBox> boxes,
        long seed, int x, int y, int z, boolean mossy, MutableBlockPos pos
    ) {
        long bits = TerrainNoise.hash(seed ^ 137280418742557L, x, z);
        boolean xAxis = (bits & 1L) == 0L;
        int direction = (bits & 2L) == 0L ? 1 : -1;
        int length = 2 + (int) ((bits >>> 2) & 1L);
        int dx = xAxis ? direction : 0;
        int dz = xAxis ? 0 : direction;
        int end = (xAxis ? x : z) + direction * (length - 1);
        if (Math.floorDiv(end, 16) != Math.floorDiv(xAxis ? x : z, 16)) {
            return false;
        }
        for (int i = 0; i < length; i++) {
            int bx = x + dx * i;
            int bz = z + dz * i;
            if (protectedBy(boxes, bx, y + 1, bz)
                || !isDecorGround(chunk.getBlockState(pos.set(bx, y, bz)))
                || !chunk.getBlockState(pos.set(bx, y + 1, bz)).isAir()) {
                return false;
            }
            TerrainEngine.Column col = terrain.sample(bx, bz);
            if (col.height() != y || col.waterLevel() >= y || col.slope() > 0.24) {
                return false;
            }
        }
        BlockState log = switch (source.biome()) {
            case JUNGLE, BAMBOO_JUNGLE -> Blocks.JUNGLE_LOG.defaultBlockState();
            case BIRCH_FOREST -> Blocks.BIRCH_LOG.defaultBlockState();
            case TAIGA, OLD_GROWTH_PINE_TAIGA, LARCH_WOODLAND, SNOWY_TAIGA -> Blocks.SPRUCE_LOG.defaultBlockState();
            case MANGROVE_SWAMP -> Blocks.MANGROVE_LOG.defaultBlockState();
            case SAVANNA -> Blocks.ACACIA_LOG.defaultBlockState();
            case DARK_FOREST, ALDER_CARR -> Blocks.DARK_OAK_LOG.defaultBlockState();
            default -> Blocks.OAK_LOG.defaultBlockState();
        };
        BlockState oriented = log.setValue(BlockStateProperties.AXIS, xAxis ? Axis.X : Axis.Z);
        for (int i = 0; i < length; i++) {
            int bx = x + dx * i;
            int bz = z + dz * i;
            chunk.setBlockState(pos.set(bx, y + 1, bz), oriented);
            if (mossy && ((bits >>> (8 + i)) & 1L) == 0L && y + 2 < chunk.getMaxY() && chunk.getBlockState(pos.set(bx, y + 2, bz)).isAir()) {
                chunk.setBlockState(pos.set(bx, y + 2, bz), Blocks.MOSS_CARPET.defaultBlockState());
            }
        }
        return true;
    }

    private static void placeDoublePlant(ChunkAccess chunk, int x, int y, int z, Block block, MutableBlockPos pos) {
        chunk.setBlockState(pos.set(x, y + 1, z), block.defaultBlockState().setValue(BlockStateProperties.DOUBLE_BLOCK_HALF, DoubleBlockHalf.LOWER));
        chunk.setBlockState(pos.set(x, y + 2, z), block.defaultBlockState().setValue(BlockStateProperties.DOUBLE_BLOCK_HALF, DoubleBlockHalf.UPPER));
    }

    private static boolean hasAdjacentWaterInChunk(ChunkAccess chunk, int x, int y, int z, int x0, int z0, MutableBlockPos pos) {
        for (int[] d : CARDINAL) {
            int nx = x + d[0];
            int nz = z + d[1];
            if (nx >= x0 && nx < x0 + 16 && nz >= z0 && nz < z0 + 16 && chunk.getBlockState(pos.set(nx, y, nz)).is(Blocks.WATER)) {
                return true;
            }
        }
        return false;
    }

    private static EdgeInfo probeWaterEdge(TerrainEngine terrain, int x, int z) {
        int bestDistSq = Integer.MAX_VALUE;
        int bestWaterY = Integer.MIN_VALUE;
        RiverMorphology.Type bestStyle = null;
        int hitDx = 0;
        int hitDz = 0;

        // Phase 1: fast radial probe to establish nearest river direction and upper-bound distance.
        for (int r : COARSE_RADII) {
            if (r * r >= bestDistSq) {
                break;
            }
            for (int[] d : CARDINAL) {
                int ox = d[0] * r;
                int oz = d[1] * r;
                int dSq = ox * ox + oz * oz;
                if (dSq >= bestDistSq) {
                    continue;
                }
                TerrainEngine.Column n = terrain.sample(x + ox, z + oz);
                if (n.river() && n.waterLevel() > n.height() && !n.waterfall()) {
                    bestDistSq = dSq;
                    bestWaterY = n.waterLevel();
                    bestStyle = terrain.riverTypeAt(x + ox, z + oz, n);
                    hitDx = ox;
                    hitDz = oz;
                }
            }
            if (bestDistSq == 1) {
                return new EdgeInfo(1.0, bestWaterY, bestStyle);
            }
            if (r >= 2) {
                int dr = Math.max(1, (int) Math.round(r * 0.7071));
                for (int[] d : DIAGONAL) {
                    int ox = d[0] * dr;
                    int oz = d[1] * dr;
                    int dSq = ox * ox + oz * oz;
                    if (dSq >= bestDistSq) {
                        continue;
                    }
                    TerrainEngine.Column n = terrain.sample(x + ox, z + oz);
                    if (n.river() && n.waterLevel() > n.height() && !n.waterfall()) {
                        bestDistSq = dSq;
                        bestWaterY = n.waterLevel();
                        bestStyle = terrain.riverTypeAt(x + ox, z + oz, n);
                        hitDx = ox;
                        hitDz = oz;
                    }
                }
            }
        }

        if (bestDistSq == Integer.MAX_VALUE) {
            return EdgeInfo.FAR;
        }

        // Phase 2: refine along the exact Euclidean ray toward the detected water hit to kill discrete ring bands.
        if (bestDistSq > 2) {
            double hitLen = Math.sqrt(bestDistSq);
            double ux = hitDx / hitLen;
            double uz = hitDz / hitLen;
            int maxStep = (int) Math.ceil(hitLen);
            int lastOx = Integer.MIN_VALUE;
            int lastOz = Integer.MIN_VALUE;
            for (int s = 1; s < maxStep; s++) {
                int ox = (int) Math.round(ux * s);
                int oz = (int) Math.round(uz * s);
                if (ox == lastOx && oz == lastOz) {
                    continue;
                }
                lastOx = ox;
                lastOz = oz;
                int dSq = ox * ox + oz * oz;
                if (dSq > 0 && dSq < bestDistSq) {
                    TerrainEngine.Column n = terrain.sample(x + ox, z + oz);
                    if (n.river() && n.waterLevel() > n.height() && !n.waterfall()) {
                        bestDistSq = dSq;
                        bestWaterY = n.waterLevel();
                        bestStyle = terrain.riverTypeAt(x + ox, z + oz, n);
                        break;
                    }
                }
            }
            // Check 1-block lateral offsets at the inner edge to catch slanted shorelines accurately.
            int perpX = Math.abs(hitDx) >= Math.abs(hitDz) ? 0 : 1;
            int perpZ = Math.abs(hitDx) >= Math.abs(hitDz) ? 1 : 0;
            int rx = (int) Math.round(ux * Math.max(1.0, Math.sqrt(bestDistSq) - 1.0));
            int rz = (int) Math.round(uz * Math.max(1.0, Math.sqrt(bestDistSq) - 1.0));
            for (int side : new int[]{-1, 1}) {
                int ox = rx + perpX * side;
                int oz = rz + perpZ * side;
                int dSq = ox * ox + oz * oz;
                if (dSq > 0 && dSq < bestDistSq) {
                    TerrainEngine.Column n = terrain.sample(x + ox, z + oz);
                    if (n.river() && n.waterLevel() > n.height() && !n.waterfall()) {
                        bestDistSq = dSq;
                        bestWaterY = n.waterLevel();
                        bestStyle = terrain.riverTypeAt(x + ox, z + oz, n);
                    }
                }
            }
        }

        return new EdgeInfo(Math.sqrt(bestDistSq), bestWaterY, bestStyle);
    }

    private static RiverMorphology.Type probeNearbyStyle(TerrainEngine terrain, int x, int z) {
        for (int[] d : new int[][]{{10, 0}, {-10, 0}, {0, 10}, {0, -10}, {16, 16}, {-16, -16}}) {
            TerrainEngine.Column n = terrain.sample(x + d[0], z + d[1]);
            if (n.river()) {
                return terrain.riverTypeAt(x + d[0], z + d[1], n);
            }
        }
        return null;
    }

    private static double distanceToDryLand(TerrainEngine terrain, int x, int z, int waterY) {
        double best = 9.0;
        for (int r = 1; r <= 3; r++) {
            for (int[] d : CARDINAL) {
                if (r >= best) break;
                TerrainEngine.Column n = terrain.sample(x + d[0] * r, z + d[1] * r);
                if (n.waterLevel() <= n.height() && n.height() >= waterY) {
                    best = Math.min(best, r);
                }
            }
            if (r <= 2) {
                double diag = r * 1.41421356;
                if (diag < best) {
                    for (int[] d : DIAGONAL) {
                        TerrainEngine.Column n = terrain.sample(x + d[0] * r, z + d[1] * r);
                        if (n.waterLevel() <= n.height() && n.height() >= waterY) {
                            best = Math.min(best, diag);
                        }
                    }
                }
            }
        }
        return best;
    }

    public static BankArchetype classifyArchetype(
        TerrainEngine terrain, long seed, int x, int z, TerrainEngine.Column c, RiverMorphology.Type style, double macro
    ) {
        BiomeKind b = c.biome();
        // 1. Strong climate/biome identity first
        if (c.temperature() <= -0.38 || b == BiomeKind.SNOWY_PLAINS || b == BiomeKind.SNOWY_TAIGA || b == BiomeKind.FROZEN_RIVER || b == BiomeKind.FROZEN_PEAKS) {
            return macro > 0.45 && c.mineral() > 0.1 ? BankArchetype.ROCKY_BOULDER : BankArchetype.TUNDRA_FROST;
        }
        if (b == BiomeKind.DESERT || b == BiomeKind.BADLANDS || b == BiomeKind.WOODED_BADLANDS || b == BiomeKind.BRYCE_HOODOOS || b == BiomeKind.DESERT_OASIS) {
            return (b == BiomeKind.BADLANDS || b == BiomeKind.WOODED_BADLANDS) && macro > 0.1 ? BankArchetype.CLAY_BLUFF : BankArchetype.ARID_WADI;
        }
        if (b == BiomeKind.WHITE_CLIFFS) {
            return BankArchetype.LIMESTONE_CHALK;
        }
        if (b == BiomeKind.SWAMP || b == BiomeKind.ALDER_CARR || b == BiomeKind.MANGROVE_SWAMP) {
            return BankArchetype.REED_MARSH;
        }
        if (b == BiomeKind.ALPINE_VALLEY) {
            if (style == RiverMorphology.Type.WOODED) {
                return macro > 0.35 ? BankArchetype.GRAVEL_BAR : BankArchetype.MOSSY_WOODLAND;
            }
            return macro < -0.15 ? BankArchetype.GRAVEL_BAR : BankArchetype.ROCKY_BOULDER;
        }
        if (b == BiomeKind.SHIELD || b == BiomeKind.STONY_PEAKS || b == BiomeKind.JAGGED_PEAKS
            || b == BiomeKind.YOSEMITE_VALLEY || b == BiomeKind.ALPINE_CRAGS) {
            return macro < -0.15 ? BankArchetype.GRAVEL_BAR : BankArchetype.ROCKY_BOULDER;
        }

        // Check regional habitat when enabled for limestone/floodplain/arid coherence
        if (terrain.settings().regionalIdentityEnabled()) {
            RegionalHabitat.Region reg = RegionalHabitat.classify(terrain, seed, x, z, c);
            if (reg == RegionalHabitat.Region.LIMESTONE_GRASSLANDS) return BankArchetype.LIMESTONE_CHALK;
            if (reg == RegionalHabitat.Region.FLOODPLAIN_MEADOWS) return macro > 0.3 ? BankArchetype.SANDY_BEACH : BankArchetype.REED_MARSH;
            if (reg == RegionalHabitat.Region.THORNLANDS || reg == RegionalHabitat.Region.HAMADA || reg == RegionalHabitat.Region.SAND_SEA) {
                return macro > 0.35 ? BankArchetype.CLAY_BLUFF : BankArchetype.ARID_WADI;
            }
            if (reg == RegionalHabitat.Region.TUNDRA || reg == RegionalHabitat.Region.FROSTLANDS || reg == RegionalHabitat.Region.GLACIAL_VALLEYS) {
                return BankArchetype.TUNDRA_FROST;
            }
        }

        if (b == BiomeKind.SAVANNA) {
            return macro > 0.25 ? BankArchetype.CLAY_BLUFF : (macro < -0.2 ? BankArchetype.SANDY_BEACH : BankArchetype.ARID_WADI);
        }

        boolean forest = isForestBiome(b);

        // 2. River morphology style + coherent macro reach variation so rivers naturally shift character along their course
        if (style != null) {
            return switch (style) {
                case MOUNTAIN, ROCK -> macro < -0.35 ? BankArchetype.GRAVEL_BAR : BankArchetype.ROCKY_BOULDER;
                case FOOTHILL -> macro > 0.32 ? BankArchetype.ROCKY_BOULDER : (forest && macro < -0.28 ? BankArchetype.MOSSY_WOODLAND : BankArchetype.GRAVEL_BAR);
                case BRAIDED -> (c.temperature() > 0.15 && macro > -0.05) ? BankArchetype.SANDY_BEACH : BankArchetype.GRAVEL_BAR;
                case MOUTH -> macro > 0.15 ? BankArchetype.SANDY_BEACH : BankArchetype.REED_MARSH;
                case DRY -> macro > 0.2 ? BankArchetype.CLAY_BLUFF : (macro < -0.25 ? BankArchetype.GRAVEL_BAR : BankArchetype.ARID_WADI);
                case WOODED -> macro > 0.42 ? BankArchetype.GRAVEL_BAR : (macro < -0.42 && c.humidity() > 0.1 ? BankArchetype.REED_MARSH : BankArchetype.MOSSY_WOODLAND);
                case QUIET -> {
                    if (macro > 0.48) yield BankArchetype.SANDY_BEACH;
                    if (macro < -0.42 && forest) yield BankArchetype.MOSSY_WOODLAND;
                    yield BankArchetype.REED_MARSH;
                }
                case LOWLAND -> classifyLowland(c, forest, macro);
            };
        }

        return classifyLowland(c, forest, macro);
    }

    private static BankArchetype classifyLowland(TerrainEngine.Column c, boolean forest, double macro) {
        if (c.mineral() > 0.28 && macro > 0.18) {
            return BankArchetype.LIMESTONE_CHALK;
        }
        if (c.humidity() > 0.24) {
            if (macro < -0.15) return BankArchetype.REED_MARSH;
            if (forest || macro > 0.28) return BankArchetype.MOSSY_WOODLAND;
            return BankArchetype.SANDY_BEACH;
        }
        if (c.humidity() < -0.12) {
            return macro > 0.15 ? BankArchetype.CLAY_BLUFF : BankArchetype.SANDY_BEACH;
        }
        if (macro > 0.35) return BankArchetype.SANDY_BEACH;
        if (macro > -0.05) return BankArchetype.GRAVEL_BAR;
        if (macro > -0.45) return forest ? BankArchetype.MOSSY_WOODLAND : BankArchetype.REED_MARSH;
        return BankArchetype.CLAY_BLUFF;
    }

    private static double reachNoise(long seed, int x, int z) {
        double warpX = TerrainNoise.simplex(seed ^ 0x13579BDF2468ACE0L, x, z, 110.0) * 26.0;
        double warpZ = TerrainNoise.simplex(seed ^ 0x0ECA8642FDB97531L, x, z, 110.0) * 26.0;
        return TerrainNoise.simplex(seed ^ 0x4F1BBCDCBA74C891L, x + warpX, z + warpZ, 195.0);
    }

    private static double smoothstep(double edge0, double edge1, double value) {
        double t = Math.clamp((value - edge0) / (edge1 - edge0), 0.0, 1.0);
        return t * t * (3.0 - 2.0 * t);
    }

    private static double detailNoise(long seed, int x, int z) {
        return 0.72 * TerrainNoise.simplex(seed ^ 1359199102429604299L, x, z, 24.0)
            + 0.28 * TerrainNoise.simplex(seed ^ -5323954565343940631L, x, z, 8.5);
    }

    private static double microNoise(long seed, int x, int z) {
        return TerrainNoise.simplex(seed ^ 0x7A4B1C9E5D2F8361L, x, z, 5.2);
    }

    private static boolean isForestBiome(BiomeKind b) {
        return switch (b) {
            case JUNGLE, BAMBOO_JUNGLE, BIRCH_FOREST, TAIGA, OLD_GROWTH_PINE_TAIGA, LARCH_WOODLAND,
                 SNOWY_TAIGA, MANGROVE_SWAMP, FOREST, FLOWER_FOREST, DARK_FOREST, DAPPLED_FOREST, ALDER_CARR -> true;
            default -> false;
        };
    }

    private static boolean isAdjustableSurface(BlockState old) {
        return old.is(Blocks.GRASS_BLOCK)
            || old.is(Blocks.DIRT)
            || old.is(Blocks.COARSE_DIRT)
            || old.is(Blocks.ROOTED_DIRT)
            || old.is(Blocks.PODZOL)
            || old.is(Blocks.PACKED_MUD)
            || old.is(Blocks.SAND)
            || old.is(Blocks.RED_SAND)
            || old.is(Blocks.GRAVEL)
            || old.is(Blocks.CLAY)
            || old.is(Blocks.MUD);
    }

    private static boolean isStoneDecorGround(BlockState b) {
        return b.is(Blocks.STONE) || b.is(Blocks.ANDESITE) || b.is(Blocks.COBBLESTONE)
            || b.is(Blocks.MOSSY_COBBLESTONE) || b.is(Blocks.TUFF) || b.is(Blocks.CALCITE)
            || b.is(Blocks.DIORITE) || b.is(Blocks.GRANITE) || b.is(Blocks.BASALT)
            || b.is(Blocks.SMOOTH_BASALT) || b.is(Blocks.DEEPSLATE)
            || b.is(Blocks.COBBLED_DEEPSLATE) || b.is(Blocks.SANDSTONE)
            || b.is(Blocks.RED_SANDSTONE) || b.is(Blocks.PACKED_MUD) || b.is(Blocks.CLAY);
    }

    private static boolean isDecorGround(BlockState b) {
        return grassSoil(b) || b.is(Blocks.SAND) || b.is(Blocks.RED_SAND) || b.is(Blocks.GRAVEL)
            || b.is(Blocks.MUD) || isStoneDecorGround(b) || b.is(Blocks.TERRACOTTA);
    }

    private static boolean grassSoil(BlockState b) {
        return b.is(Blocks.GRASS_BLOCK)
            || b.is(Blocks.DIRT)
            || b.is(Blocks.COARSE_DIRT)
            || b.is(Blocks.ROOTED_DIRT)
            || b.is(Blocks.PODZOL)
            || b.is(Blocks.MOSS_BLOCK)
            || b.is(Blocks.MUD);
    }

    private static boolean isTrueDesertDryGrass(TerrainEngine terrain, long seed, int x, int z, TerrainEngine.Column c) {
        BiomeKind b = c.biome();
        if (b == BiomeKind.DESERT || b == BiomeKind.BADLANDS
            || b == BiomeKind.WOODED_BADLANDS || b == BiomeKind.BRYCE_HOODOOS) {
            return true;
        }
        if (b == BiomeKind.STEPPE || b == BiomeKind.MEDITERRANEAN_SCRUBLAND || b == BiomeKind.TALLGRASS_SAVANNA) {
            return false;
        }
        if (terrain.settings().regionalIdentityEnabled()) {
            RegionalHabitat.Region r = RegionalHabitat.classify(terrain, seed, x, z, c);
            return r == RegionalHabitat.Region.THORNLANDS
                || r == RegionalHabitat.Region.HAMADA
                || r == RegionalHabitat.Region.SAND_SEA;
        }
        return b == BiomeKind.SAVANNA;
    }

    static boolean protectedBy(List<BoundingBox> boxes, int x, int y, int z) {
        for (BoundingBox b : boxes) {
            if (x >= b.minX() - 3 && x <= b.maxX() + 3 && z >= b.minZ() - 3 && z <= b.maxZ() + 3 && y >= b.minY() - 2 && y <= b.maxY() + 2) {
                return true;
            }
        }
        return false;
    }

    private static BlockState lookupPlant(String path, BlockState fallback) {
        Optional<Reference<Block>> entry = BuiltInRegistries.BLOCK.get(Identifier.fromNamespaceAndPath("stratafront_wgo", path));
        return entry.map(r -> r.value().defaultBlockState()).orElse(fallback);
    }

    private static BlockState sedgeState() {
        BlockState s = cachedSedge;
        if (s == null) cachedSedge = s = lookupPlant("sedge", Blocks.SHORT_GRASS.defaultBlockState());
        return s;
    }

    private static BlockState woodlandShootsState() {
        BlockState s = cachedWoodlandShoots;
        if (s == null) cachedWoodlandShoots = s = lookupPlant("woodland_shoots", Blocks.FERN.defaultBlockState());
        return s;
    }

    private static BlockState wormwoodState() {
        BlockState s = cachedWormwood;
        if (s == null) cachedWormwood = s = lookupPlant("wormwood", Blocks.SHORT_DRY_GRASS.defaultBlockState());
        return s;
    }

    private static BlockState heatherState() {
        BlockState s = cachedHeather;
        if (s == null) cachedHeather = s = lookupPlant("heather", Blocks.SHORT_GRASS.defaultBlockState());
        return s;
    }

    private static BlockState alpineTuftState() {
        BlockState s = cachedAlpineTuft;
        if (s == null) cachedAlpineTuft = s = lookupPlant("alpine_tuft", Blocks.SHORT_GRASS.defaultBlockState());
        return s;
    }

    private static BlockState stoneLichenState() {
        BlockState s = cachedStoneLichen;
        if (s == null) cachedStoneLichen = s = lookupPlant("stone_lichen", Blocks.MOSS_CARPET.defaultBlockState());
        return s;
    }

    private static BlockState thornScrubState() {
        BlockState s = cachedThornScrub;
        if (s == null) cachedThornScrub = s = lookupPlant("thorn_scrub", Blocks.DEAD_BUSH.defaultBlockState());
        return s;
    }

    private static BlockState tundraShrubState() {
        BlockState s = cachedTundraShrub;
        if (s == null) cachedTundraShrub = s = lookupPlant("tundra_shrub", Blocks.SHORT_DRY_GRASS.defaultBlockState());
        return s;
    }
}
