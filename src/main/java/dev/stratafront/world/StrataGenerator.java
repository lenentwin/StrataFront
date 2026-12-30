package dev.stratafront.world;

import com.mojang.serialization.DataResult;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dev.stratafront.Stratafront;
import dev.stratafront.clutter.AmbientClutterDecorator;
import it.unimi.dsi.fastutil.longs.LongIterator;
import it.unimi.dsi.fastutil.longs.LongSet;
import dev.stratafront.terrain.ExplorationSpawnRanker;
import dev.stratafront.terrain.TerrainEngine;
import dev.stratafront.terrain.TerrainSettings;
import dev.stratafront.terrain.WorldBounds;
import dev.stratafront.terrain.WorldOption;
import dev.stratafront.terrain.CaveEntrances.Passage;
import dev.stratafront.terrain.ExplorationSpawnRanker.Result;
import dev.stratafront.terrain.TectonicCaveGenerator.ChunkCaves;
import dev.stratafront.trees.ForestDecorator;
import dev.stratafront.world.StrataOreBlocks.Host;
import dev.stratafront.world.StrataOreBlocks.Ore;
import dev.stratafront.world.StructurePlacementRules.SurfaceLimits;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumSet;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.Map.Entry;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Predicate;
import java.util.stream.LongStream;
import net.minecraft.ReportedException;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderSet;
import net.minecraft.core.Registry;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.util.Util;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.NaturalSpawner;
import net.minecraft.world.level.NoiseColumn;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeGenerationSettings;
import net.minecraft.world.level.biome.BiomeManager;
import net.minecraft.world.level.biome.BiomeGenerationSettings.PlainBuilder;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.chunk.ChunkGeneratorStructureState;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.PalettedContainer;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.Strategy;
import net.minecraft.world.level.chunk.PalettedContainerRO.PackedData;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.LegacyRandomSource;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.WorldgenRandom;
import net.minecraft.world.level.levelgen.GenerationStep.Decoration;
import net.minecraft.world.level.levelgen.Heightmap.Types;
import net.minecraft.world.level.levelgen.blending.Blender;
import net.minecraft.world.level.levelgen.densityfunction.SamplerContext;
import net.minecraft.world.level.levelgen.feature.FallenTreeFeature;
import net.minecraft.world.level.levelgen.feature.TreeFeature;
import net.minecraft.world.level.levelgen.placement.PlacedFeature;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructurePiece;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import net.minecraft.world.level.levelgen.structure.TerrainAdjustment;
import net.minecraft.world.level.levelgen.structure.structures.RuinedPortalPiece;
import net.minecraft.world.level.levelgen.structure.structures.RuinedPortalStructure;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplateManager;

public final class StrataGenerator extends ChunkGenerator {
    public static final MapCodec<StrataGenerator> CODEC = RecordCodecBuilder.mapCodec(
        instance -> instance.group(StrataBiomeSource.CODEC.fieldOf("biome_source").forGetter(generator -> generator.source))
            .apply(instance, StrataGenerator::new)
    );
    private static final Strategy<BlockState> BLOCK_PALETTE = Strategy.createForBlockStates(Block.BLOCK_STATE_REGISTRY);
    private static final BlockState AIR_STATE = Blocks.AIR.defaultBlockState();
    private static final ThreadLocal<StrataGenerator.SectionFillScratch> SECTION_SCRATCH = ThreadLocal.withInitial(StrataGenerator.SectionFillScratch::new);
    private final StrataBiomeSource source;
    private static final Predicate<BlockState> IS_VANILLA_ORE = state -> StrataOreBlocks.classifyVanillaOre(state) != null;
    private static final Predicate<BlockState> IS_STRATA_HOST = state -> StrataOreBlocks.hostOf(state) != null;
    private static final AtomicBoolean WARNED_UNAVAILABLE_STRUCTURE_CHUNK = new AtomicBoolean();

    private static boolean isDeepslateOre(BlockState state) {
        Block b = state.getBlock();
        return b == Blocks.DEEPSLATE_COAL_ORE
            || b == Blocks.DEEPSLATE_IRON_ORE
            || b == Blocks.DEEPSLATE_COPPER_ORE
            || b == Blocks.DEEPSLATE_GOLD_ORE
            || b == Blocks.DEEPSLATE_REDSTONE_ORE
            || b == Blocks.DEEPSLATE_LAPIS_ORE
            || b == Blocks.DEEPSLATE_DIAMOND_ORE
            || b == Blocks.DEEPSLATE_EMERALD_ORE;
    }

    public StrataGenerator(StrataBiomeSource source) {
        super(source, new StrataGenerator.VanillaDecoration()::get);
        this.source = source;
    }

    public TerrainSettings settings() {
        return this.source.settings();
    }

    public TerrainEngine terrain(long seed) {
        return this.source.terrain(seed);
    }

    public StrataGenerator withSettings(TerrainSettings updated) {
        return new StrataGenerator(this.source.withSettings(updated));
    }

    protected MapCodec<? extends ChunkGenerator> codec() {
        return CODEC;
    }

    public ChunkPos getOrigin(RandomState randomState) {
        TerrainEngine terrain = this.source.terrain(randomState.seed());
        if (this.source.settings().option(WorldOption.SPAWN_CUSTOM) >= 0.5) {
            int px = StrataHeightBypass.spawnCoordinate(this.source.settings().option(WorldOption.SPAWN_X));
            int pz = StrataHeightBypass.spawnCoordinate(this.source.settings().option(WorldOption.SPAWN_Z));
            TerrainEngine.Column pinned = terrain.sample(px, pz);
            if (pinned.waterLevel() < pinned.height()) {
                return new ChunkPos(Math.floorDiv(px, 16), Math.floorDiv(pz, 16));
            }

            for (int r = 1; r <= 12; r++) {
                for (int dz = -r; dz <= r; dz++) {
                    for (int dx = -r; dx <= r; dx++) {
                        if (Math.max(Math.abs(dx), Math.abs(dz)) == r) {
                            int bx = px + dx * 32;
                            int bz = pz + dz * 32;
                            TerrainEngine.Column c = terrain.sample(bx, bz);
                            if (c.waterLevel() < c.height() && c.height() >= this.getSeaLevel() + 1) {
                                return new ChunkPos(Math.floorDiv(bx, 16), Math.floorDiv(bz, 16));
                            }
                        }
                    }
                }
            }

            return new ChunkPos(Math.floorDiv(px, 16), Math.floorDiv(pz, 16));
        } else {
            if (ExplorationSpawnRanker.shouldRank(this.source.settings())) {
                Result ranked = ExplorationSpawnRanker.rank(terrain, this.getSeaLevel());
                return new ChunkPos(Math.floorDiv(ranked.blockX(), 16), Math.floorDiv(ranked.blockZ(), 16));
            }

            int bestX = 0;
            int bestZ = 0;
            double bestScore = Double.NEGATIVE_INFINITY;

            for (int ring = 0; ring <= 24; ring++) {
                for (int z = -ring; z <= ring; z++) {
                    for (int x = -ring; x <= ring; x++) {
                        if (Math.max(Math.abs(x), Math.abs(z)) == ring) {
                            int bx = x * 192;
                            int bz = z * 192;
                            TerrainEngine.Column column = terrain.sample(bx, bz);
                            if (column.waterLevel() < column.height() && column.height() >= this.getSeaLevel() + 4) {
                                double score = -ring * 0.6 - Math.abs(column.height() - 105) / 55.0 - column.slope() * 4.0;
                                if (score > bestScore) {
                                    bestScore = score;
                                    bestX = bx;
                                    bestZ = bz;
                                }
                            }
                        }
                    }
                }

                if (bestScore > -2.0 - ring * 0.6) {
                    break;
                }
            }

            return new ChunkPos(Math.floorDiv(bestX, 16), Math.floorDiv(bestZ, 16));
        }
    }

    public CompletableFuture<ChunkAccess> buildTerrain(
        ChunkAccess chunk,
        Blender blender,
        RandomState state,
        StructureManager structures,
        BiomeManager biomes,
        WorldGenRegion region,
        Set<Holder<Biome>> possibleBiomes
    ) {
        return CompletableFuture.supplyAsync(
            () -> {
                long seed = state.seed();
                TerrainEngine terrain = this.source.terrain(seed);
                int x0 = chunk.getPos().getMinBlockX();
                int z0 = chunk.getPos().getMinBlockZ();
                List<Passage> passages = terrain.entrances().aroundRegion(x0 - 1, z0 - 1, x0 + 16, z0 + 16);
                ChunkCaves chunkCaves = terrain.caves().prepareChunk(x0 - 1, z0 - 1, x0 + 16, z0 + 16);
                ColumnBlocks[] columns = new ColumnBlocks[256];
                int top = chunk.getMinY();

                for (int z = 0; z < 16; z++) {
                    for (int x = 0; x < 16; x++) {
                        ColumnBlocks blocks = new ColumnBlocks(terrain, seed, x0 + x, z0 + z, passages, chunkCaves);
                        columns[z * 16 + x] = blocks;
                        top = Math.max(top, blocks.top());
                    }
                }

                int lastSection = chunk.getSectionIndex(Math.min(top, chunk.getMaxY()));
                StrataGenerator.SectionFillScratch scratch = SECTION_SCRATCH.get();
                LevelChunkSection[] chunkSections = chunk.getSections();

                for (int index = 0; index <= lastSection; index++) {
                    LevelChunkSection section = chunkSections[index];
                    int startY = chunk.getMinY() + index * 16;
                    if (section.hasOnlyAir()) {
                        if (uniformDeepslate(columns, startY)) {
                            chunkSections[index] = new LevelChunkSection(
                                new PalettedContainer(Blocks.DEEPSLATE.defaultBlockState(), BLOCK_PALETTE), section.getBiomes()
                            );
                            continue;
                        }

                        if (uniformWater(columns, startY)) {
                            chunkSections[index] = new LevelChunkSection(
                                new PalettedContainer(Blocks.WATER.defaultBlockState(), BLOCK_PALETTE), section.getBiomes()
                            );
                            continue;
                        }

                        if (tryDirectFillSection(chunkSections, index, section, columns, startY, scratch)) {
                            continue;
                        }
                    }

                    section.acquire();

                    try {
                        for (int y = 0; y < 16; y++) {
                            int worldY = startY + y;

                            for (int z = 0; z < 16; z++) {
                                int row = z * 16;

                                for (int x = 0; x < 16; x++) {
                                    ColumnBlocks column = columns[row + x];
                                    if (worldY <= column.top()) {
                                        section.setBlockState(x, y, z, column.at(worldY), false);
                                    }
                                }
                            }
                        }
                    } finally {
                        section.release();
                    }
                }

                CoastalCliffDecorator.place(chunk, terrain, columns, seed, x0, z0);
                CaveArchitecturePass.apply(chunk, terrain, columns, chunkCaves, seed, x0, z0);
                CaveDecorator.place(chunk, terrain, columns, passages, chunkCaves, seed, x0, z0);
                MountainWaterfallDecorator.place(chunk, terrain, columns, seed, x0, z0);
                MicrogeomorphologyDecorator.applyTerrain(chunk, terrain, columns, structures, seed, x0, z0);
                StructureTerrainIntegration.apply(chunk, terrain, columns, structures, region, seed, x0, z0);
                LakePlantDecorator.place(chunk, terrain, columns, seed);
                MeadowFlowers.place(chunk, terrain, columns, seed, terrain.settings().naturalMeadowsEnabled());
                Heightmap.primeHeightmaps(chunk, EnumSet.of(Types.OCEAN_FLOOR_WG, Types.WORLD_SURFACE_WG));
                if (chunk instanceof ProtoChunk proto) {
                    markFallingWater(proto, terrain, columns, x0, z0);
                }

                return chunk;
            },
            Util.backgroundExecutor().forName("stratafront terrain")
        );
    }

    public void createStructures(
        RegistryAccess registries,
        ChunkGeneratorStructureState structureState,
        StructureManager structures,
        ChunkAccess chunk,
        StructureTemplateManager templates,
        ResourceKey<Level> levelKey
    ) {
        boolean sealMarine = this.settings().oceanReworkEnabled() && Level.OVERWORLD.equals(levelKey);
        Map<Structure, StructureStart> existing = sealMarine && !chunk.getAllStarts().isEmpty() ? Map.copyOf(chunk.getAllStarts()) : Map.of();
        super.createStructures(registries, structureState, structures, chunk, templates, levelKey);
        Map<Structure, StructureStart> starts = chunk.getAllStarts();
        if (!starts.isEmpty()) {
            TerrainEngine terrain = this.source.terrain(structureState.getLevelSeed());
            Registry<Structure> structureRegistry = registries.lookupOrThrow(Registries.STRUCTURE);
            List<Structure> rejected = null;
            List<Map.Entry<Structure, StructureStart>> updated = null;

            for (Entry<Structure, StructureStart> entry : starts.entrySet()) {
                Structure structure = entry.getKey();
                StructureStart start = entry.getValue();
                if (start.isValid()) {
                    Identifier id = structureRegistry.getKey(structure);
                    if (sealMarine && existing.get(structure) != start && OceanStructureGeology.target(id, structure.terrainAdaptation())) {
                        StructureStart protectedStart = OceanStructureGeology.prepare(terrain, structureState, id, start, chunk.getMinY());
                        if (protectedStart != start) {
                            if (updated == null) {
                                updated = new ArrayList<>(2);
                            }
                            updated.add(Map.entry(structure, protectedStart));
                        }
                    } else if (sealMarine && existing.get(structure) != start && OceanStructureGeology.emptyMarineMine(terrain, id, start)) {
                        if (rejected == null) {
                            rejected = new ArrayList<>(2);
                        }

                        rejected.add(structure);
                    } else if (structure.step() == Decoration.SURFACE_STRUCTURES) {
                        if (StructurePlacementRules.isVanillaOceanMonument(id)) {
                            StructureStart grounded = groundOceanMonument(terrain, start);
                            if (grounded == null) {
                                if (rejected == null) {
                                    rejected = new ArrayList<>(2);
                                }
                                rejected.add(structure);
                            } else if (grounded != start) {
                                if (updated == null) {
                                    updated = new ArrayList<>(2);
                                }
                                updated.add(Map.entry(structure, grounded));
                            }
                        } else if (StructurePlacementRules.shouldFilterSurfaceTerrain(id)
                            && !StructurePlacementRules.isExemptSurfaceStructure(id)
                            && !fitsSurfaceTerrain(terrain, start, id)) {
                            if (rejected == null) {
                                rejected = new ArrayList<>(2);
                            }

                            rejected.add(structure);
                        }
                    }
                }
            }

            if (updated != null) {
                for (Map.Entry<Structure, StructureStart> u : updated) {
                    structures.setStartForStructure(u.getKey(), u.getValue(), chunk);
                }
            }

            if (rejected != null) {
                for (Structure structure : rejected) {
                    structures.setStartForStructure(structure, StructureStart.INVALID_START, chunk);
                }
            }
        }
    }

    public void applyBiomeDecoration(WorldGenLevel level, ChunkAccess chunk, StructureManager structures) {
        super.applyBiomeDecoration(level, chunk, structures);
        long seed = level.getSeed();
        TerrainEngine terrain = this.source.terrain(seed);
        boolean protectPlants = terrain.settings().regionalIdentityEnabled()
            || terrain.settings().riverReworkEnabled()
            || terrain.settings().oceanReworkEnabled();
        List<BoundingBox> portalHalos = protectPlants ? new ArrayList<>(1) : null;
        boolean marine = terrain.settings().oceanReworkEnabled() && MarineDecorator.hasHabitat(chunk, terrain);
        boolean glacialMelt = terrain.settings().regionalIdentityEnabled()
            && RegionalGlacialMelt.hasCandidate(terrain, seed, chunk.getPos().getMinBlockX(), chunk.getPos().getMinBlockZ());
        boolean needWetBoxes = marine || glacialMelt;
        StructureBoxSet boxSet = collectStructureBoxSet(level, chunk, structures, terrain, needWetBoxes, portalHalos);
        List<BoundingBox> structureBoxes = boxSet.surfaceBoxes();
        List<BoundingBox> plantBoxes = withPortalHalos(structureBoxes, portalHalos);
        ForestDecorator.place(chunk, terrain, seed, structureBoxes);
        dev.stratafront.trees.WindBrokenTreeDecorator.place(chunk, terrain, seed, structureBoxes);
        List<BoundingBox> wetBoxes = needWetBoxes ? withPortalHalos(boxSet.wetBoxes(), portalHalos) : plantBoxes;
        if (marine) {
            MarineKarst.place(level, chunk, structures, terrain, seed, wetBoxes);
            MarineDecorator.place(chunk, terrain, seed, wetBoxes);
        }

        HighlandTerraceDecorator.place(level, chunk, structures, terrain, seed, structureBoxes);
        AmbientClutterDecorator.place(chunk, terrain, seed, structureBoxes);
        NaturalWondersDecorator.place(chunk, terrain, seed, structureBoxes);
        MicrogeomorphologyDecorator.decorateSurface(chunk, terrain, seed, structureBoxes);
        if (glacialMelt) {
            RegionalGlacialMelt.place(chunk, terrain, seed, wetBoxes);
        }

        if (terrain.settings().riverReworkEnabled()) {
            RiverBankHabitat.place(chunk, terrain, seed, plantBoxes);
        }

        RiverBridgeDecorator.place(level, chunk, structures, terrain, seed, structureBoxes);

        if (terrain.settings().regionalIdentityEnabled()) {
            RegionalGroundCover.place(chunk, terrain, seed, plantBoxes);
        }

        if (marine || terrain.settings().oceanReworkEnabled() || terrain.settings().regionalIdentityEnabled()) {
            RegionalIce.place(chunk, terrain, seed, wetBoxes);
        }

        remapVanillaOresToStrata(chunk);
    }

    private static void remapVanillaOresToStrata(ChunkAccess chunk) {
        remapVanillaOresToStrata(chunk.getSections());
    }

    static void remapVanillaOresToStrata(LevelChunkSection[] sections) {
        for (int sIdx = 0; sIdx < sections.length; sIdx++) {
            LevelChunkSection section = sections[sIdx];
            if (section == null || section.hasOnlyAir() || !section.maybeHas(IS_VANILLA_ORE)) {
                continue;
            }

            LevelChunkSection below = sIdx > 0 ? sections[sIdx - 1] : null;
            LevelChunkSection above = sIdx + 1 < sections.length ? sections[sIdx + 1] : null;
            boolean selfHost = section.maybeHas(IS_STRATA_HOST);
            boolean belowHost = below != null && !below.hasOnlyAir() && below.maybeHas(IS_STRATA_HOST);
            boolean aboveHost = above != null && !above.hasOnlyAir() && above.maybeHas(IS_STRATA_HOST);
            if (!selfHost && !belowHost && !aboveHost) {
                continue;
            }

            section.acquire();

            try {
                int yStart = selfHost ? 0 : (belowHost ? 0 : 15);
                int yEnd = selfHost ? 15 : (aboveHost ? 15 : 0);
                for (int y = yStart; y <= yEnd; y++) {
                    if (!selfHost && ((y != 0 && y != 15) || (y == 0 && !belowHost) || (y == 15 && !aboveHost))) {
                        continue;
                    }
                    for (int z = 0; z < 16; z++) {
                        for (int x = 0; x < 16; x++) {
                            BlockState cur = section.getBlockState(x, y, z);
                            Ore ore = StrataOreBlocks.classifyVanillaOre(cur);
                            if (ore != null) {
                                Host host = findAdjacentHost(section, below, above, x, y, z, isDeepslateOre(cur));
                                if (host != null) {
                                    section.setBlockState(x, y, z, StrataOreBlocks.get(host, ore).defaultBlockState(), false);
                                }
                            }
                        }
                    }
                }
            } finally {
                section.release();
            }
        }
    }

    private static Host findAdjacentHost(
        LevelChunkSection section, LevelChunkSection below, LevelChunkSection above, int x, int y, int z, boolean deepOre
    ) {
        if (!deepOre) {
            Host h;
            if (x > 0 && (h = StrataOreBlocks.hostOf(section.getBlockState(x - 1, y, z))) != null) {
                return h;
            }
            if (x < 15 && (h = StrataOreBlocks.hostOf(section.getBlockState(x + 1, y, z))) != null) {
                return h;
            }
            if (z > 0 && (h = StrataOreBlocks.hostOf(section.getBlockState(x, y, z - 1))) != null) {
                return h;
            }
            if (z < 15 && (h = StrataOreBlocks.hostOf(section.getBlockState(x, y, z + 1))) != null) {
                return h;
            }
            if (y > 0) {
                if ((h = StrataOreBlocks.hostOf(section.getBlockState(x, y - 1, z))) != null) {
                    return h;
                }
            } else if (below != null && !below.hasOnlyAir() && (h = StrataOreBlocks.hostOf(below.getBlockState(x, 15, z))) != null) {
                return h;
            }
            if (y < 15) {
                if ((h = StrataOreBlocks.hostOf(section.getBlockState(x, y + 1, z))) != null) {
                    return h;
                }
            } else if (above != null && !above.hasOnlyAir() && (h = StrataOreBlocks.hostOf(above.getBlockState(x, 0, z))) != null) {
                return h;
            }
            return null;
        }

        // For deepslate ores, remap only when adjacent strata rock outweighs vanilla deep hosts (deepslate/tuff),
        // keeping veins embedded inside deep andesite/diorite/granite/cobblestone consistent without contact speckles.
        int cAndesite = 0;
        int cDiorite = 0;
        int cGranite = 0;
        int cCobble = 0;
        int vanillaDeep = 0;
        Host firstHost = null;
        for (int i = 0; i < 6; i++) {
            BlockState s = switch (i) {
                case 0 -> x > 0 ? section.getBlockState(x - 1, y, z) : null;
                case 1 -> x < 15 ? section.getBlockState(x + 1, y, z) : null;
                case 2 -> z > 0 ? section.getBlockState(x, y, z - 1) : null;
                case 3 -> z < 15 ? section.getBlockState(x, y, z + 1) : null;
                case 4 -> y > 0 ? section.getBlockState(x, y - 1, z)
                    : (below != null && !below.hasOnlyAir() ? below.getBlockState(x, 15, z) : null);
                default -> y < 15 ? section.getBlockState(x, y + 1, z)
                    : (above != null && !above.hasOnlyAir() ? above.getBlockState(x, 0, z) : null);
            };
            if (s == null) {
                continue;
            }
            Host h = StrataOreBlocks.hostOf(s);
            if (h != null) {
                if (firstHost == null) {
                    firstHost = h;
                }
                switch (h) {
                    case ANDESITE -> cAndesite++;
                    case DIORITE -> cDiorite++;
                    case GRANITE -> cGranite++;
                    case COBBLESTONE -> cCobble++;
                }
            } else if (s.is(Blocks.DEEPSLATE) || s.is(Blocks.COBBLED_DEEPSLATE) || s.is(Blocks.TUFF)) {
                vanillaDeep++;
            }
        }
        if (firstHost == null) {
            return null;
        }
        Host best = Host.ANDESITE;
        int bestCount = cAndesite;
        if (cDiorite > bestCount) {
            best = Host.DIORITE;
            bestCount = cDiorite;
        }
        if (cGranite > bestCount) {
            best = Host.GRANITE;
            bestCount = cGranite;
        }
        if (cCobble > bestCount) {
            best = Host.COBBLESTONE;
            bestCount = cCobble;
        }
        return bestCount > vanillaDeep ? best : null;
    }

    private static StructureStart groundOceanMonument(TerrainEngine terrain, StructureStart start) {
        List<StructurePiece> pieces = start.getPieces();
        if (pieces.isEmpty()) {
            return start;
        }
        BoundingBox box = pieces.get(0).getBoundingBox();
        int cx = (box.minX() + box.maxX()) / 2;
        int cz = (box.minZ() + box.maxZ()) / 2;
        int[] xs = new int[]{box.minX() + 4, cx, box.maxX() - 4};
        int[] zs = new int[]{box.minZ() + 4, cz, box.maxZ() - 4};
        int sumH = 0;
        int minH = Integer.MAX_VALUE;
        int maxH = Integer.MIN_VALUE;
        int samples = 0;

        for (int pz : zs) {
            for (int px : xs) {
                TerrainEngine.Column c = terrain.sample(px, pz);
                int h = c.height();
                sumH += h;
                if (h < minH) minH = h;
                if (h > maxH) maxH = h;
                samples++;
            }
        }

        int avgFloor = sumH / Math.max(1, samples);
        // Reject extreme trench/canyon walls where a monument would stand on >28m stilts or bury walls in cliffs.
        if (terrain.settings().oceanReworkEnabled() && (maxH - minH > 28 || avgFloor > 42)) {
            return null;
        }
        int desiredFloor = (avgFloor + maxH) / 2 + 1;
        int minAllowed = terrain.bounds().minY() + 10;
        int maxAllowed = 37;
        int targetMinY = Math.clamp(desiredFloor, minAllowed, maxAllowed);
        int dy = targetMinY - box.minY();
        if (dy != 0) {
            for (StructurePiece piece : pieces) {
                piece.move(0, dy, 0);
            }
            return new StructureStart(
                start.getStructure(),
                start.getChunkPos(),
                start.getReferences(),
                new net.minecraft.world.level.levelgen.structure.pieces.PiecesContainer(pieces)
            );
        }
        return start;
    }

    private static boolean overlapsWonderOrYellowstone(TerrainEngine terrain, BoundingBox pb) {
        if (!terrain.settings().isV4OrLater()) {
            return false;
        }
        int x0 = pb.minX();
        int x1 = pb.maxX();
        int z0 = pb.minZ();
        int z1 = pb.maxZ();
        int xm = (x0 + x1) / 2;
        int zm = (z0 + z1) / 2;
        int[] xs = x1 - x0 <= 2 ? new int[]{xm} : new int[]{x0, xm, x1};
        int[] zs = z1 - z0 <= 2 ? new int[]{zm} : new int[]{z0, zm, z1};
        for (int pz : zs) {
            for (int px : xs) {
                if (terrain.wonderAt(px, pz).present()
                    || terrain.yellowstoneAt(px, pz).present()
                    || terrain.saltDesertLakeAt(px, pz).present()) {
                    return true;
                }
            }
        }
        return false;
    }

    static boolean fitsSurfaceTerrain(TerrainEngine terrain, StructureStart start, Identifier id) {
        BoundingBox box = start.getBoundingBox();
        int cx = (box.minX() + box.maxX()) / 2;
        int cz = (box.minZ() + box.maxZ()) / 2;
        if (overlapsWonderOrYellowstone(terrain, box)) {
            return false;
        }
        TerrainEngine.Column centerCol = terrain.sample(cx, cz);
        boolean vanilla = StructurePlacementRules.isVanillaStructure(id);
        String path = id == null ? "" : id.getPath();
        boolean isVillage = vanilla && path.startsWith("village");
        boolean isIgloo = vanilla && path.equals("igloo");
        boolean isSwampHut = vanilla && path.equals("swamp_hut");
        boolean isPortal = vanilla && path.startsWith("ruined_portal");
        boolean isTrailRuins = vanilla && path.equals("trail_ruins");
        List<StructurePiece> pieces = start.getPieces();
        if (pieces.isEmpty()) {
            return true;
        }

        if (!isSwampHut && centerCol.waterLevel() > centerCol.height()) {
            return false;
        }

        if (isTrailRuins) {
            if (!(centerCol.slope() > 0.34) && centerCol.height() <= 198) {
                for (StructurePiece piece : pieces) {
                    if (overlapsWonderOrYellowstone(terrain, piece.getBoundingBox())) {
                        return false;
                    }
                }
                int minH = centerCol.height();
                int maxH = centerCol.height();
                int[] xs = new int[]{box.minX(), box.maxX()};
                int[] zs = new int[]{box.minZ(), box.maxZ()};

                for (int px : xs) {
                    for (int pz : zs) {
                        TerrainEngine.Column c = terrain.sample(px, pz);
                        if (c.waterLevel() > c.height() || c.slope() > 0.44) {
                            return false;
                        }

                        minH = Math.min(minH, c.height());
                        maxH = Math.max(maxH, c.height());
                    }
                }

                return maxH - minH <= 14;
            } else {
                return false;
            }
        } else {
            if (isSwampHut && centerCol.waterLevel() > centerCol.height() + 4) {
                return false;
            }

            if (isVillage) {
                if (centerCol.slope() > 0.5) {
                    return false;
                }

                int buildings = 0;
                int badBuildings = 0;
                int wetBuildings = 0;

                for (StructurePiece piece : pieces) {
                    BoundingBox pb = piece.getBoundingBox();
                    if (overlapsWonderOrYellowstone(terrain, pb)) {
                        return false;
                    }
                    if (pb.getYSpan() >= 5) {
                        buildings++;
                        StrataGenerator.PieceFit fit = measurePieceFit(terrain, pb);
                        if (fit.waterHits > 2) {
                            return false;
                        }

                        if (fit.waterHits > 0) {
                            wetBuildings++;
                        }

                        if (fit.maxBury > 9 || fit.maxDrop > 14 || fit.relief > 16) {
                            return false;
                        }

                        if (fit.maxBury > 5 || fit.maxDrop > 9 || fit.relief > 11 || fit.maxSlope > 0.65) {
                            badBuildings++;
                        }
                    }
                }

                return wetBuildings > 1 ? false : buildings == 0 || badBuildings * 4 <= buildings;
            } else {
                SurfaceLimits limits = StructurePlacementRules.surfaceLimits(id);
                int maxAllowedBury = limits.maxBury();
                int maxAllowedDrop = limits.maxDrop();
                int maxAllowedRelief = limits.maxRelief();
                double maxAllowedSlope = limits.maxSlope();

                for (StructurePiece piece : pieces) {
                    BoundingBox pb = piece.getBoundingBox();
                    if (!isIgloo || pb.maxY() >= centerCol.height() - 4) {
                        if (overlapsWonderOrYellowstone(terrain, pb)) {
                            return false;
                        }
                        StrataGenerator.PieceFit fit = measurePieceFit(terrain, pb);
                        if (!isSwampHut && fit.waterHits > 0) {
                            return false;
                        }

                        if (isPortal && pb.maxY() <= fit.minH + 2) {
                            return false;
                        }

                        if (fit.maxBury > maxAllowedBury || fit.maxDrop > maxAllowedDrop || fit.relief > maxAllowedRelief || fit.maxSlope > maxAllowedSlope) {
                            return false;
                        }
                    }
                }

                return true;
            }
        }
    }

    private static StrataGenerator.PieceFit measurePieceFit(TerrainEngine terrain, BoundingBox pb) {
        int minH = Integer.MAX_VALUE;
        int maxH = Integer.MIN_VALUE;
        int maxBury = Integer.MIN_VALUE;
        int maxDrop = Integer.MIN_VALUE;
        double maxSlope = 0.0;
        int waterHits = 0;
        int x0 = pb.minX();
        int x1 = pb.maxX();
        int z0 = pb.minZ();
        int z1 = pb.maxZ();
        int xm = (x0 + x1) / 2;
        int zm = (z0 + z1) / 2;
        int[] xs = x1 - x0 <= 2 ? new int[]{xm} : new int[]{x0, xm, x1};
        int[] zs = z1 - z0 <= 2 ? new int[]{zm} : new int[]{z0, zm, z1};

        for (int pz : zs) {
            for (int px : xs) {
                TerrainEngine.Column col = terrain.sample(px, pz);
                if (col.waterLevel() > col.height()) {
                    waterHits++;
                }

                int topSolid = col.height();
                if (terrain.settings().isV4OrLater()) {
                    var w = terrain.wonderAt(px, pz);
                    if (w.hasOverhang()) {
                        topSolid = Math.max(topSolid, w.overhangTopY());
                    }
                }
                int h = Math.max(topSolid, col.waterLevel());
                if (h < minH) {
                    minH = h;
                }

                if (h > maxH) {
                    maxH = h;
                }

                int bury = topSolid - pb.minY();
                int drop = pb.minY() - topSolid;
                if (bury > maxBury) {
                    maxBury = bury;
                }

                if (drop > maxDrop) {
                    maxDrop = drop;
                }

                if (col.slope() > maxSlope) {
                    maxSlope = col.slope();
                }
            }
        }

        return new StrataGenerator.PieceFit(minH, maxH, maxH - minH, maxBury, maxDrop, maxSlope, waterHits);
    }

    private static List<BoundingBox> withPortalHalos(List<BoundingBox> base, List<BoundingBox> halos) {
        if (halos != null && !halos.isEmpty()) {
            ArrayList<BoundingBox> combined = new ArrayList<>(base.size() + halos.size());
            combined.addAll(base);
            combined.addAll(halos);
            return combined;
        } else {
            return base;
        }
    }

    static BoundingBox portalPlantHalo(BoundingBox b) {
        BlockPos c = b.getCenter();
        return new BoundingBox(c.getX() - 14, b.minY() - 4, c.getZ() - 14, c.getX() + 14, b.maxY() + 4, c.getZ() + 14);
    }

    private record StructureBoxSet(List<BoundingBox> surfaceBoxes, List<BoundingBox> wetBoxes) {
    }

    static boolean isUnavailableChunkError(Throwable error) {
        Throwable cur = error;
        for (int depth = 0; cur != null && depth < 6; depth++) {
            if (cur instanceof IllegalStateException) {
                String msg = cur.getMessage();
                if (msg != null && msg.contains("Requested chunk unavailable")) {
                    return true;
                }
            }
            cur = cur.getCause();
        }
        return false;
    }

    static List<StructureStart> safeStartsForStructure(
        WorldGenLevel level, ChunkAccess localChunk, StructureManager structures, int cx, int cz, Predicate<Structure> filter
    ) {
        if (structures == null) {
            return List.of();
        }
        if (level == null) {
            if (localChunk == null) {
                return List.of();
            }
            try {
                return structures.startsForStructure(cx, cz, filter);
            } catch (ReportedException | IllegalStateException e) {
                if (!isUnavailableChunkError(e)) {
                    throw e;
                }
                if (WARNED_UNAVAILABLE_STRUCTURE_CHUNK.compareAndSet(false, true)) {
                    Stratafront.LOGGER.warn(
                        "[StrataFront] Skipped unavailable neighbor structure chunk while querying ({}, {}) under concurrent worldgen (logged once).",
                        cx, cz
                    );
                }
                return startsFromLocalChunk(localChunk, structures, filter);
            }
        }
        if (!level.hasChunk(cx, cz)) {
            return List.of();
        }
        ChunkAccess refChunk;
        if (localChunk != null && localChunk.getPos().x() == cx && localChunk.getPos().z() == cz) {
            refChunk = localChunk;
        } else {
            try {
                refChunk = level.getChunk(cx, cz, ChunkStatus.STRUCTURE_REFERENCES, false);
            } catch (ReportedException | IllegalStateException e) {
                if (!isUnavailableChunkError(e)) {
                    throw e;
                }
                return List.of();
            }
            if (refChunk == null) {
                return List.of();
            }
        }
        Map<Structure, LongSet> refs = refChunk.getAllReferences();
        if (refs.isEmpty()) {
            return List.of();
        }
        List<StructureStart> found = List.of();
        for (Entry<Structure, LongSet> entry : refs.entrySet()) {
            Structure structure = entry.getKey();
            if (!filter.test(structure)) {
                continue;
            }
            LongSet positions = entry.getValue();
            if (positions == null || positions.isEmpty()) {
                continue;
            }
            LongIterator it = positions.iterator();
            while (it.hasNext()) {
                ChunkPos refPos = ChunkPos.unpack(it.nextLong());
                int rx = refPos.x();
                int rz = refPos.z();
                ChunkAccess startChunk;
                if (rx == cx && rz == cz) {
                    startChunk = refChunk;
                } else if (!level.hasChunk(rx, rz)) {
                    continue;
                } else {
                    try {
                        startChunk = level.getChunk(rx, rz, ChunkStatus.STRUCTURE_STARTS, false);
                    } catch (ReportedException | IllegalStateException e) {
                        if (!isUnavailableChunkError(e)) {
                            throw e;
                        }
                        if (WARNED_UNAVAILABLE_STRUCTURE_CHUNK.compareAndSet(false, true)) {
                            Stratafront.LOGGER.warn(
                                "[StrataFront] Skipped unavailable structure start chunk ({}, {}) referenced by ({}, {}) during concurrent worldgen (logged once).",
                                rx, rz, cx, cz
                            );
                        }
                        continue;
                    }
                    if (startChunk == null) {
                        continue;
                    }
                }
                StructureStart start = structures.getStartForStructure(structure, startChunk);
                if (start != null && start.isValid()) {
                    if (found.isEmpty()) {
                        found = new ArrayList<>(4);
                    }
                    found.add(start);
                }
            }
        }
        return found;
    }

    private static List<StructureStart> startsFromLocalChunk(ChunkAccess localChunk, StructureManager structures, Predicate<Structure> filter) {
        Map<Structure, StructureStart> starts = localChunk.getAllStarts();
        if (starts.isEmpty()) {
            return List.of();
        }
        List<StructureStart> found = List.of();
        for (Entry<Structure, StructureStart> entry : starts.entrySet()) {
            if (filter.test(entry.getKey())) {
                StructureStart start = entry.getValue();
                if (start != null && start.isValid()) {
                    if (found.isEmpty()) {
                        found = new ArrayList<>(4);
                    }
                    found.add(start);
                }
            }
        }
        return found;
    }

    private static StructureBoxSet collectStructureBoxSet(
        WorldGenLevel level, ChunkAccess chunk, StructureManager structures, TerrainEngine terrain, boolean needWetBoxes, List<BoundingBox> portals
    ) {
        ChunkPos pos = chunk.getPos();
        Set<StructureStart> seenSurface = Collections.newSetFromMap(new IdentityHashMap<>());
        Set<StructureStart> seenWet = needWetBoxes ? Collections.newSetFromMap(new IdentityHashMap<>()) : null;
        List<BoundingBox> surfaceBoxes = List.of();
        List<BoundingBox> wetBoxes = List.of();

        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                int cx = pos.x() + dx;
                int cz = pos.z() + dz;
                List<StructureStart> starts = safeStartsForStructure(
                    level,
                    chunk,
                    structures,
                    cx,
                    cz,
                    s -> needWetBoxes
                        || portals != null && s instanceof RuinedPortalStructure
                        || s.step() == Decoration.SURFACE_STRUCTURES && s.terrainAdaptation() != TerrainAdjustment.BURY
                );
                for (int i = 0; i < starts.size(); i++) {
                    StructureStart start = starts.get(i);
                    if (!start.isValid()) {
                        continue;
                    }
                    Structure structure = start.getStructure();
                    boolean isSurface = structure.step() == Decoration.SURFACE_STRUCTURES && structure.terrainAdaptation() != TerrainAdjustment.BURY;
                    boolean isPortal = portals != null && structure instanceof RuinedPortalStructure;

                    if ((isSurface || isPortal) && seenSurface.add(start)) {
                        if (isPortal) {
                            for (StructurePiece piece : start.getPieces()) {
                                if (piece instanceof RuinedPortalPiece) {
                                    portals.add(portalPlantHalo(piece.getBoundingBox()));
                                }
                            }
                        }
                        if (isSurface) {
                            for (StructurePiece piece : start.getPieces()) {
                                if (surfaceBoxes.isEmpty()) {
                                    surfaceBoxes = new ArrayList<>(16);
                                }
                                surfaceBoxes.add(piece.getBoundingBox());
                            }
                        }
                    }

                    if (needWetBoxes && seenWet.add(start)) {
                        for (StructurePiece piece : start.getPieces()) {
                            BoundingBox b = piece.getBoundingBox();
                            if (b.maxX() >= pos.getMinBlockX() - 2
                                && b.minX() <= pos.getMinBlockX() + 17
                                && b.maxZ() >= pos.getMinBlockZ() - 2
                                && b.minZ() <= pos.getMinBlockZ() + 17) {
                                if (wetBoxes.isEmpty()) {
                                    wetBoxes = new ArrayList<>(16);
                                }
                                // Shipwreck & Ocean Ruin pieces start at Y=90 before postProcess snaps them to seafloor;
                                // deterministically include the seafloor band so neighbor decoration order never shifts protection.
                                if (b.minY() >= 85 && b.maxY() <= 115) {
                                    TerrainEngine.Column c = terrain.sample((b.minX() + b.maxX()) >> 1, (b.minZ() + b.maxZ()) >> 1);
                                    if (c.seaWater() && c.height() < 60) {
                                        wetBoxes.add(new BoundingBox(b.minX(), Math.min(b.minY(), c.height() - 2), b.minZ(),
                                            b.maxX(), Math.max(b.maxY(), c.height() + 24), b.maxZ()));
                                        continue;
                                    }
                                }
                                wetBoxes.add(b);
                            }
                        }
                    }
                }
            }
        }

        return new StructureBoxSet(surfaceBoxes, needWetBoxes ? wetBoxes : surfaceBoxes);
    }

    private static boolean uniformDeepslate(ColumnBlocks[] columns, int startY) {
        for (ColumnBlocks column : columns) {
            if (!column.uniformDeepslate(startY)) {
                return false;
            }
        }

        return true;
    }

    private static boolean uniformWater(ColumnBlocks[] columns, int startY) {
        for (ColumnBlocks column : columns) {
            if (!column.uniformWater(startY)) {
                return false;
            }
        }

        return true;
    }

    private static boolean tryDirectFillSection(
        LevelChunkSection[] chunkSections,
        int sectionIndex,
        LevelChunkSection existing,
        ColumnBlocks[] columns,
        int startY,
        StrataGenerator.SectionFillScratch scratch
    ) {
        BlockState[] palette = scratch.palette;
        long[] packed = scratch.packed4Bit;
        int paletteSize = 0;
        BlockState lastState = null;
        int lastId = -1;

        for (int y = 0; y < 16; y++) {
            int worldY = startY + y;
            int yRow = y << 4;

            for (int z = 0; z < 16; z++) {
                int colRow = z << 4;
                long word = 0L;

                for (int x = 0; x < 16; x++) {
                    ColumnBlocks col = columns[colRow + x];
                    BlockState state = worldY <= col.top() ? col.at(worldY) : AIR_STATE;
                    int id;
                    if (state == lastState) {
                        id = lastId;
                    } else {
                        id = -1;

                        for (int i = 0; i < paletteSize; i++) {
                            if (palette[i] == state) {
                                id = i;
                                break;
                            }
                        }

                        if (id < 0) {
                            if (paletteSize >= 16) {
                                return false;
                            }

                            id = paletteSize;
                            palette[paletteSize++] = state;
                        }

                        lastState = state;
                        lastId = id;
                    }

                    word |= (long)id << (x << 2);
                }

                packed[yRow | z] = word;
            }
        }

        if (paletteSize == 1) {
            BlockState only = palette[0];
            if (only == AIR_STATE) {
                return true;
            }

            chunkSections[sectionIndex] = new LevelChunkSection(new PalettedContainer(only, BLOCK_PALETTE), existing.getBiomes());
            return true;
        } else {
            List<BlockState> entries = List.of(Arrays.copyOf(palette, paletteSize));
            DataResult<PalettedContainer<BlockState>> unpacked = PalettedContainer.unpack(
                BLOCK_PALETTE, new PackedData(entries, Optional.of(LongStream.of(Arrays.copyOf(packed, 256))))
            );
            if (unpacked.isSuccess()) {
                chunkSections[sectionIndex] = new LevelChunkSection((PalettedContainer)unpacked.getOrThrow(), existing.getBiomes());
                return true;
            } else {
                return false;
            }
        }
    }

    private static void markFallingWater(ProtoChunk chunk, TerrainEngine terrain, ColumnBlocks[] columns, int x0, int z0) {
        for (int z = 0; z < 16; z++) {
            for (int x = 0; x < 16; x++) {
                ColumnBlocks blocks = columns[z * 16 + x];
                TerrainEngine.Column here = blocks.terrainColumn();
                int water = riverSurface(here);
                if (!here.lake() && water > 63) {
                    if (here.waterfall()) {
                        chunk.markPosForPostProcessing(new BlockPos(x0 + x, here.waterLevel(), z0 + z));
                        if (blocks.waterfallFoot() < here.waterLevel()) {
                            chunk.markPosForPostProcessing(new BlockPos(x0 + x, blocks.waterfallFoot(), z0 + z));
                        }
                    } else if (here.underground().present()) {
                        if (here.underground().waterfallDrop() > 0) {
                            chunk.markPosForPostProcessing(new BlockPos(x0 + x, water, z0 + z));
                        } else {
                            TerrainEngine.Column east = x < 15 ? columns[z * 16 + x + 1].terrainColumn() : terrain.sample(x0 + x + 1, z0 + z);
                            TerrainEngine.Column south = z < 15 ? columns[(z + 1) * 16 + x].terrainColumn() : terrain.sample(x0 + x, z0 + z + 1);
                            TerrainEngine.Column west = x > 0 ? columns[z * 16 + x - 1].terrainColumn() : terrain.sample(x0 + x - 1, z0 + z);
                            TerrainEngine.Column north = z > 0 ? columns[(z - 1) * 16 + x].terrainColumn() : terrain.sample(x0 + x, z0 + z - 1);
                            if (lowerWater(water, east) || lowerWater(water, south) || lowerWater(water, west) || lowerWater(water, north)) {
                                chunk.markPosForPostProcessing(new BlockPos(x0 + x, water, z0 + z));
                            }
                        }
                    }
                }
            }
        }
    }

    private static boolean lowerWater(int upper, TerrainEngine.Column lower) {
        int water = riverSurface(lower);
        return water != Integer.MIN_VALUE && water < upper;
    }

    private static int riverSurface(TerrainEngine.Column column) {
        if (column.underground().present()) {
            return column.underground().water();
        } else {
            return column.waterLevel() > column.height() ? column.waterLevel() : Integer.MIN_VALUE;
        }
    }

    public void bindDimension(DimensionType type) {
        this.source.bindBounds(new WorldBounds(type.minY(), type.minY() + type.height(), 63));
    }

    public void bindDimensionHolder(Holder<DimensionType> type) {
        this.source.bindDimensionHolder(type);
    }

    public int getGenDepth() {
        return this.source.bounds().height();
    }

    public int getMinY() {
        return this.source.bounds().minY();
    }

    public int getSeaLevel() {
        return this.source.bounds().seaLevel();
    }

    private static final ThreadLocal<BaseHeightCache> BASE_HEIGHT_CACHE = ThreadLocal.withInitial(BaseHeightCache::new);

    private static final class BaseHeightCache {
        java.lang.ref.WeakReference<TerrainEngine> terrainRef;
        int x = Integer.MIN_VALUE;
        int z = Integer.MIN_VALUE;
        int oceanFloor = Integer.MIN_VALUE;
        int worldSurface = Integer.MIN_VALUE;
    }

    public int getBaseHeight(int x, int z, Types type, LevelHeightAccessor bounds, RandomState state) {
        TerrainEngine terrain = this.source.terrain(state.seed());
        BaseHeightCache cache = BASE_HEIGHT_CACHE.get();
        int y;
        if (cache.terrainRef != null && cache.terrainRef.refersTo(terrain) && cache.x == x && cache.z == z) {
            y = type != Types.OCEAN_FLOOR && type != Types.OCEAN_FLOOR_WG ? cache.worldSurface : cache.oceanFloor;
        } else {
            TerrainEngine.Column c = terrain.sample(x, z);
            int topSolid = c.height();
            if (terrain.settings().isV4OrLater()) {
                var w = terrain.wonderAt(x, z);
                if (w.hasOverhang()) {
                    topSolid = Math.max(topSolid, w.overhangTopY());
                }
            }
            cache.terrainRef = new java.lang.ref.WeakReference<>(terrain);
            cache.x = x;
            cache.z = z;
            cache.oceanFloor = topSolid;
            cache.worldSurface = Math.max(topSolid, c.waterLevel());
            y = type != Types.OCEAN_FLOOR && type != Types.OCEAN_FLOOR_WG ? cache.worldSurface : cache.oceanFloor;
        }
        return Math.clamp(y + 1, bounds.getMinY(), bounds.getMaxY() + 1);
    }

    public NoiseColumn getBaseColumn(int x, int z, LevelHeightAccessor bounds, RandomState state) {
        TerrainEngine terrain = this.source.terrain(state.seed());
        ColumnBlocks column = new ColumnBlocks(terrain, state.seed(), x, z, terrain.entrances().aroundChunk(x & -16, z & -16));
        BlockState[] blocks = new BlockState[bounds.getHeight()];

        for (int i = 0; i < blocks.length; i++) {
            blocks[i] = column.at(bounds.getMinY() + i);
        }

        return new NoiseColumn(bounds.getMinY(), blocks);
    }

    public void addDebugScreenInfo(List<String> lines, RandomState state, BlockPos pos, SamplerContext context) {
        TerrainEngine terrain = this.source.terrain(state.seed());
        TerrainEngine.Column column = terrain.sample(pos.getX(), pos.getZ());
        lines.add(
            String.format(
                Locale.ROOT,
                "Stratafront | surface %d | %s | T %.2f / H %.2f",
                column.height(),
                terrain.surfaceBiome(pos.getX(), pos.getZ(), column).id(),
                column.temperature(),
                column.humidity()
            )
        );
        if (column.underground().present()) {
            lines.add("Stratafront | underground river Y " + column.underground().water() + " | vault Y " + column.underground().ceiling());
        }

        if (column.waterfall()) {
            lines.add("Stratafront | waterfall drop " + column.waterfallDrop() + " blocks");
        }
    }

    public void spawnOriginalMobs(WorldGenRegion region) {
        ChunkPos center = region.getCenter();
        BlockPos at = center.getWorldPosition().atY(region.getMaxY());
        WorldgenRandom random = new WorldgenRandom(new LegacyRandomSource(region.getSeed()));
        random.setDecorationSeed(region.getSeed(), center.getMinBlockX(), center.getMinBlockZ());
        NaturalSpawner.spawnMobsForChunkGeneration(region, at, center, random);
    }

    private record PieceFit(int minH, int maxH, int relief, int maxBury, int maxDrop, double maxSlope, int waterHits) {
    }

    private static final class SectionFillScratch {
        final BlockState[] palette = new BlockState[16];
        final long[] packed4Bit = new long[256];
    }

    static final class VanillaDecoration {
        private final ConcurrentHashMap<Holder<Biome>, BiomeGenerationSettings> cache = new ConcurrentHashMap<>();

        BiomeGenerationSettings get(Holder<Biome> biome) {
            return this.cache.computeIfAbsent(biome, StrataGenerator.VanillaDecoration::filter);
        }

        static boolean isExcludedVanillaPlacedFeature(Identifier id) {
            if (id != null && "minecraft".equals(id.getNamespace())) {
                return switch (id.getPath()) {
                    case "patch_waterlily", "lake_lava_surface", "lake_lava_underground", "spring_lava", "spring_lava_frozen", "spring_water", "flower_plain", "flower_meadow", "patch_sunflower" -> true;
                    default -> false;
                };
            } else {
                return false;
            }
        }

        static boolean shouldStripTreeFeature(Optional<Identifier> placedId, boolean containsVanillaTree) {
            return !containsVanillaTree ? false : placedId.isEmpty() || "minecraft".equals(placedId.get().getNamespace());
        }

        private static BiomeGenerationSettings filter(Holder<Biome> biome) {
            PlainBuilder builder = new PlainBuilder();
            List<HolderSet<PlacedFeature>> steps = ((Biome)biome.value()).getGenerationSettings().features();

            for (int i = 0; i < steps.size(); i++) {
                for (Holder<PlacedFeature> placed : steps.get(i)) {
                    Optional<Identifier> placedId = placed.unwrapKey().map(ResourceKey::identifier);
                    if (!placedId.filter(StrataGenerator.VanillaDecoration::isExcludedVanillaPlacedFeature).isPresent()) {
                        boolean hasTree = ((PlacedFeature)placed.value())
                            .getFeatures()
                            .anyMatch(feature -> feature.value() instanceof TreeFeature || feature.value() instanceof FallenTreeFeature);
                        if (!shouldStripTreeFeature(placedId, hasTree)) {
                            builder.addFeature(i, placed);
                        }
                    }
                }
            }

            return builder.build();
        }
    }
}
