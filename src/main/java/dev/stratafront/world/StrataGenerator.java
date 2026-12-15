package dev.stratafront.world;

import com.mojang.datafixers.util.Pair;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dev.stratafront.clutter.AmbientClutterDecorator;
import dev.stratafront.terrain.TerrainEngine;
import dev.stratafront.terrain.TerrainSettings;
import dev.stratafront.terrain.WorldBounds;
import net.minecraft.world.level.dimension.DimensionType;
import dev.stratafront.trees.ForestDecorator;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.LongStream;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderSet;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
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
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.chunk.ChunkGeneratorStructureState;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.PalettedContainer;
import net.minecraft.world.level.chunk.PalettedContainerRO;
import net.minecraft.world.level.chunk.Strategy;
import net.minecraft.world.level.levelgen.GenerationStep;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.LegacyRandomSource;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.WorldgenRandom;
import net.minecraft.world.level.levelgen.blending.Blender;
import net.minecraft.world.level.levelgen.densityfunction.SamplerContext;
import net.minecraft.world.level.levelgen.feature.FallenTreeFeature;
import net.minecraft.world.level.levelgen.feature.TreeFeature;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructurePiece;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import net.minecraft.world.level.levelgen.structure.TerrainAdjustment;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplateManager;

public final class StrataGenerator extends ChunkGenerator {
    public static final MapCodec<StrataGenerator> CODEC = RecordCodecBuilder.mapCodec(instance -> instance.group(
        StrataBiomeSource.CODEC.fieldOf("biome_source").forGetter(generator -> generator.source),
        com.mojang.serialization.Codec.BOOL.optionalFieldOf("meadow_mills", false).forGetter(g -> g.meadowMills),
        com.mojang.serialization.Codec.BOOL.optionalFieldOf("stone_mills", false).forGetter(g -> g.stoneMills),
        com.mojang.serialization.Codec.BOOL.optionalFieldOf("settlement_layouts", false).forGetter(g -> g.settlementLayouts)
    ).apply(instance, StrataGenerator::new));

    private static final Strategy<BlockState> BLOCK_PALETTE = Strategy.createForBlockStates(Block.BLOCK_STATE_REGISTRY);
    private static final BlockState AIR_STATE = Blocks.AIR.defaultBlockState();
    private static final ThreadLocal<SectionFillScratch> SECTION_SCRATCH = ThreadLocal.withInitial(SectionFillScratch::new);
    private final StrataBiomeSource source;
    private final boolean meadowMills;
    private final boolean stoneMills;
    private final boolean settlementLayouts;

    private static final class SectionFillScratch {
        final BlockState[] palette = new BlockState[16];
        final long[] packed4Bit = new long[256];
    }

    public StrataGenerator(StrataBiomeSource source) {
        this(source, false, false, false);
    }

    private StrataGenerator(StrataBiomeSource source, boolean meadowMills, boolean stoneMills, boolean settlementLayouts) {
        super(source, new VanillaDecoration()::get);
        this.meadowMills = meadowMills;
        this.stoneMills = stoneMills;
        this.settlementLayouts = settlementLayouts;
        this.source = source;
    }

    public TerrainSettings settings() {
        return source.settings();
    }

    public TerrainEngine terrain(long seed) {
        return source.terrain(seed);
    }

    public StrataGenerator withSettings(TerrainSettings updated) {
        return new StrataGenerator(source.withSettings(updated), meadowMills, stoneMills, settlementLayouts);
    }

    @Override
    protected MapCodec<? extends ChunkGenerator> codec() {
        return CODEC;
    }

    @Override
    public ChunkPos getOrigin(RandomState randomState) {
        TerrainEngine terrain = source.terrain(randomState.seed());
        if (source.settings().option(dev.stratafront.terrain.WorldOption.SPAWN_CUSTOM) >= 0.5) {
            int px = StrataHeightBypass.spawnCoordinate(source.settings().option(dev.stratafront.terrain.WorldOption.SPAWN_X));
            int pz = StrataHeightBypass.spawnCoordinate(source.settings().option(dev.stratafront.terrain.WorldOption.SPAWN_Z));
            // Snap cleanly to the nearest dry land within a tiny radius if the user clicked just off-shore
            TerrainEngine.Column pinned = terrain.sample(px, pz);
            if (pinned.waterLevel() < pinned.height()) {
                return new ChunkPos(Math.floorDiv(px, 16), Math.floorDiv(pz, 16));
            }
            for (int r = 1; r <= 12; r++) {
                for (int dz = -r; dz <= r; dz++) {
                    for (int dx = -r; dx <= r; dx++) {
                        if (Math.max(Math.abs(dx), Math.abs(dz)) != r) continue;
                        int bx = px + dx * 32;
                        int bz = pz + dz * 32;
                        TerrainEngine.Column c = terrain.sample(bx, bz);
                        if (c.waterLevel() < c.height() && c.height() >= getSeaLevel() + 1) {
                            return new ChunkPos(Math.floorDiv(bx, 16), Math.floorDiv(bz, 16));
                        }
                    }
                }
            }
            return new ChunkPos(Math.floorDiv(px, 16), Math.floorDiv(pz, 16));
        }
        int bestX = 0;
        int bestZ = 0;
        double bestScore = Double.NEGATIVE_INFINITY;
        for (int ring = 0; ring <= 24; ring++) {
            for (int z = -ring; z <= ring; z++) {
                for (int x = -ring; x <= ring; x++) {
                    if (Math.max(Math.abs(x), Math.abs(z)) != ring) continue;
                    int bx = x * 192;
                    int bz = z * 192;
                    TerrainEngine.Column column = terrain.sample(bx, bz);
                    if (column.waterLevel() >= column.height() || column.height() < getSeaLevel() + 4) continue;
                    double score = -ring * 0.6 - Math.abs(column.height() - 105) / 55.0 - column.slope() * 4;
                    if (score > bestScore) {
                        bestScore = score;
                        bestX = bx;
                        bestZ = bz;
                    }
                }
            }
            if (bestScore > -2.0 - ring * 0.6) break;
        }
        return new ChunkPos(Math.floorDiv(bestX, 16), Math.floorDiv(bestZ, 16));
    }

    @Override
    public CompletableFuture<ChunkAccess> buildTerrain(ChunkAccess chunk, Blender blender, RandomState state,
        StructureManager structures, BiomeManager biomes, WorldGenRegion region, Set<Holder<Biome>> possibleBiomes) {
        return CompletableFuture.supplyAsync(() -> {
            long seed = state.seed();
            TerrainEngine terrain = source.terrain(seed);
            int x0 = chunk.getPos().getMinBlockX();
            int z0 = chunk.getPos().getMinBlockZ();
            var passages = terrain.entrances().aroundRegion(x0 - 1, z0 - 1, x0 + 16, z0 + 16);
            var chunkCaves = terrain.caves().prepareChunk(x0 - 1, z0 - 1, x0 + 16, z0 + 16);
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
            SectionFillScratch scratch = SECTION_SCRATCH.get();
            LevelChunkSection[] chunkSections = chunk.getSections();
            for (int index = 0; index <= lastSection; index++) {
                LevelChunkSection section = chunkSections[index];
                int startY = chunk.getMinY() + index * 16;
                if (section.hasOnlyAir()) {
                    if (uniformDeepslate(columns, startY)) {
                        chunkSections[index] = new LevelChunkSection(
                            new PalettedContainer<>(Blocks.DEEPSLATE.defaultBlockState(), BLOCK_PALETTE), section.getBiomes());
                        continue;
                    }
                    if (uniformWater(columns, startY)) {
                        chunkSections[index] = new LevelChunkSection(
                            new PalettedContainer<>(Blocks.WATER.defaultBlockState(), BLOCK_PALETTE), section.getBiomes());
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
            StructureTerrainIntegration.apply(chunk, terrain, columns, structures, region, seed, x0, z0);
            LakePlantDecorator.place(chunk, terrain, columns, seed);
            MeadowFlowers.place(chunk, terrain, columns, seed, terrain.settings().naturalMeadowsEnabled());
            Heightmap.primeHeightmaps(chunk, EnumSet.of(Heightmap.Types.OCEAN_FLOOR_WG, Heightmap.Types.WORLD_SURFACE_WG));
            if (chunk instanceof ProtoChunk proto) {
                markFallingWater(proto, terrain, columns, x0, z0);
            }
            return chunk;
        }, Util.backgroundExecutor().forName("stratafront terrain"));
    }

    @Override
    public void createStructures(RegistryAccess registries, ChunkGeneratorStructureState structureState,
                                 StructureManager structures, ChunkAccess chunk,
                                 StructureTemplateManager templates, ResourceKey<Level> levelKey) {
        super.createStructures(registries, structureState, structures, chunk, templates, levelKey);
        Map<Structure, StructureStart> starts = chunk.getAllStarts();
        if (starts.isEmpty()) return;
        TerrainEngine terrain = source.terrain(structureState.getLevelSeed());
        var structureRegistry = registries.lookupOrThrow(Registries.STRUCTURE);
        List<Structure> rejected = null;
        StructureStart replacement = null;
        for (Map.Entry<Structure, StructureStart> entry : starts.entrySet()) {
            Structure structure = entry.getKey();
            StructureStart start = entry.getValue();
            if (!start.isValid() || structure.step() != GenerationStep.Decoration.SURFACE_STRUCTURES) continue;
            Identifier id = structureRegistry.getKey(structure);
            String path = id == null ? "" : id.getPath();
            if (path.equals("monument")) {
                groundOceanMonument(terrain, start);
                continue;
            }
            if (StructurePlacementRules.isExemptSurfaceStructure(path)) continue;
            if (!fitsSurfaceTerrain(terrain, start, path)) {
                if (rejected == null) rejected = new ArrayList<>(2);
                rejected.add(structure);
            } else if (settlementLayouts && replacement == null) {
                var layout = SettlementLayouts.select(start, id, structureState.getLevelSeed(), terrain, templates);
                if (layout != start && layout.getBoundingBox().maxY() < chunk.getMaxY()) replacement = layout;
            }
        }
        if (replacement != null) {
            structures.setStartForStructure(replacement.getStructure(), replacement, chunk);
        }
        if (rejected != null) {
            for (Structure structure : rejected) {
                structures.setStartForStructure(structure, StructureStart.INVALID_START, chunk);
            }
        }
    }

    @Override
    public Pair<BlockPos, Holder<Structure>> findNearestMapStructure(
        ServerLevel level,
        HolderSet<Structure> structureSet,
        BlockPos pos,
        int radius,
        boolean skipKnownStructures
    ) {
        boolean hasCustom = false;
        boolean hasVanilla = false;
        for (Holder<Structure> holder : structureSet) {
            var key = holder.unwrapKey();
            if (key.isPresent() && "stratafront_wgo".equals(key.get().identifier().getNamespace())) {
                hasCustom = true;
            } else {
                hasVanilla = true;
            }
        }
        if (!hasCustom) {
            return super.findNearestMapStructure(level, structureSet, pos, radius, skipKnownStructures);
        }
        TerrainEngine terrain = source.terrain(level.getSeed());
        Pair<BlockPos, Holder<Structure>> customHit = CustomStructureLocator.findNearest(
            level, source, terrain, meadowMills, stoneMills, settlementLayouts, structureSet, pos, radius);
        if (!hasVanilla) {
            return customHit;
        }
        Pair<BlockPos, Holder<Structure>> vanillaHit = super.findNearestMapStructure(
            level, structureSet, pos, radius, skipKnownStructures);
        if (customHit == null) return vanillaHit;
        if (vanillaHit == null) return customHit;
        return customHit.getFirst().distSqr(pos) <= vanillaHit.getFirst().distSqr(pos) ? customHit : vanillaHit;
    }

    @Override
    public void applyBiomeDecoration(WorldGenLevel level, ChunkAccess chunk, StructureManager structures) {
        super.applyBiomeDecoration(level, chunk, structures);
        long seed = level.getSeed();
        TerrainEngine terrain = source.terrain(seed);
        List<BoundingBox> structureBoxes = collectSurfaceStructureBoxes(level, chunk, structures);
        MeadowMill.Site mill = meadowMills && structures.shouldGenerateStructures() && level instanceof WorldGenRegion
            ? MeadowMill.nearby(seed, chunk.getPos(), terrain, structureBoxes, stoneMills) : null;
        if (mill != null) {
            structureBoxes = new ArrayList<>(structureBoxes);
            structureBoxes.add(mill.bounds());
        }
        if (settlementLayouts && structures.shouldGenerateStructures() && level instanceof WorldGenRegion region) {
            HillSite hill = HillSite.nearby(seed, chunk.getPos(), terrain);
            if (hill != null && !HillHome.conflicts(hill, structureBoxes)) {
                if (hill.chunkX() == chunk.getPos().x() && hill.chunkZ() == chunk.getPos().z()) {
                    BoundingBox home = HillHome.place(region, hill, structureBoxes);
                    if (home != null) {
                        structureBoxes = new ArrayList<>(structureBoxes);
                        structureBoxes.add(home);
                    }
                } else {
                    structureBoxes = new ArrayList<>(structureBoxes);
                    structureBoxes.add(hill.bounds());
                    HillHome.protectClearance(region, chunk.getPos(), hill);
                }
            }
            LandmarkSite ferry = LandmarkSite.nearbyFerry(seed, chunk.getPos(), terrain);
            if (ferry != null && !LandmarkPlacer.conflicts(ferry, structureBoxes)) {
                if (ferry.ownerCx() == chunk.getPos().x() && ferry.ownerCz() == chunk.getPos().z()) {
                    BoundingBox placed = LandmarkPlacer.place(region, chunk.getPos(), ferry, structureBoxes);
                    if (placed != null) {
                        structureBoxes = new ArrayList<>(structureBoxes);
                        structureBoxes.add(placed);
                    }
                } else {
                    structureBoxes = new ArrayList<>(structureBoxes);
                    structureBoxes.add(ferry.bounds());
                    LandmarkPlacer.protectClearance(region, chunk.getPos(), ferry);
                }
            }
            LandmarkSite caravanserai = LandmarkSite.nearbyCaravanserai(seed, chunk.getPos(), terrain);
            if (caravanserai != null && !LandmarkPlacer.conflicts(caravanserai, structureBoxes)) {
                if (caravanserai.ownerCx() == chunk.getPos().x() && caravanserai.ownerCz() == chunk.getPos().z()) {
                    BoundingBox placed = LandmarkPlacer.place(region, chunk.getPos(), caravanserai, structureBoxes);
                    if (placed != null) {
                        structureBoxes = new ArrayList<>(structureBoxes);
                        structureBoxes.add(placed);
                    }
                } else {
                    structureBoxes = new ArrayList<>(structureBoxes);
                    structureBoxes.add(caravanserai.bounds());
                    LandmarkPlacer.protectClearance(region, chunk.getPos(), caravanserai);
                }
            }
            JungleSettlement.Site jungle = JungleSettlement.nearby(seed, chunk.getPos(), terrain);
            if (jungle != null && !JungleSettlement.conflicts(jungle, structureBoxes)) {
                if (jungle.ownerCx() == chunk.getPos().x() && jungle.ownerCz() == chunk.getPos().z()) {
                    BoundingBox placed = JungleSettlement.place(region, chunk.getPos(), jungle, structureBoxes);
                    if (placed != null) {
                        structureBoxes = new ArrayList<>(structureBoxes);
                        structureBoxes.add(placed);
                    }
                } else {
                    structureBoxes = new ArrayList<>(structureBoxes);
                    structureBoxes.add(jungle.bounds());
                    JungleSettlement.protectClearance(region, chunk.getPos(), jungle);
                }
            }
        }
        ForestDecorator.place(chunk, terrain, seed, structureBoxes);
        AmbientClutterDecorator.place(chunk, terrain, seed, structureBoxes);
        HighlandTerraceDecorator.place(chunk, terrain, seed, structureBoxes);
        remapVanillaOresToStrata(chunk);
        if (mill != null && level instanceof WorldGenRegion region) {
            MeadowMill.decorate(region, chunk.getPos(), mill);
        }
    }

    private static final java.util.function.Predicate<BlockState> IS_VANILLA_STONE_ORE = state -> {
        Block b = state.getBlock();
        return b == Blocks.COAL_ORE || b == Blocks.IRON_ORE || b == Blocks.COPPER_ORE
            || b == Blocks.GOLD_ORE || b == Blocks.REDSTONE_ORE || b == Blocks.LAPIS_ORE
            || b == Blocks.DIAMOND_ORE || b == Blocks.EMERALD_ORE;
    };
    private static final java.util.function.Predicate<BlockState> IS_STRATA_HOST =
        state -> StrataOreBlocks.hostOf(state) != null;

    /**
     * Fast palette-gated pass: converts any vanilla stone-hosted ore spawned inside Andesite, Diorite, Granite,
     * or Cobblestone strata during vanilla decoration into the exact matching {@link StrataOreBlocks} variant.
     */
    private static void remapVanillaOresToStrata(ChunkAccess chunk) {
        LevelChunkSection[] sections = chunk.getSections();
        for (int sIdx = 0; sIdx < sections.length; sIdx++) {
            LevelChunkSection section = sections[sIdx];
            if (section == null || section.hasOnlyAir()) continue;
            if (!section.maybeHas(IS_VANILLA_STONE_ORE)) continue;
            if (!section.maybeHas(IS_STRATA_HOST)) continue;
            section.acquire();
            try {
                for (int y = 0; y < 16; y++) {
                    for (int z = 0; z < 16; z++) {
                        for (int x = 0; x < 16; x++) {
                            BlockState cur = section.getBlockState(x, y, z);
                            if (!IS_VANILLA_STONE_ORE.test(cur)) continue;
                            StrataOreBlocks.Ore ore = StrataOreBlocks.classifyVanillaOre(cur);
                            if (ore == null) continue;
                            StrataOreBlocks.Host host = findAdjacentHost(section, x, y, z);
                            if (host != null) {
                                section.setBlockState(x, y, z, StrataOreBlocks.get(host, ore).defaultBlockState(), false);
                            }
                        }
                    }
                }
            } finally {
                section.release();
            }
        }
    }

    private static StrataOreBlocks.Host findAdjacentHost(LevelChunkSection section, int x, int y, int z) {
        if (x > 0) { var h = StrataOreBlocks.hostOf(section.getBlockState(x - 1, y, z)); if (h != null) return h; }
        if (x < 15) { var h = StrataOreBlocks.hostOf(section.getBlockState(x + 1, y, z)); if (h != null) return h; }
        if (z > 0) { var h = StrataOreBlocks.hostOf(section.getBlockState(x, y, z - 1)); if (h != null) return h; }
        if (z < 15) { var h = StrataOreBlocks.hostOf(section.getBlockState(x, y, z + 1)); if (h != null) return h; }
        if (y > 0) { var h = StrataOreBlocks.hostOf(section.getBlockState(x, y - 1, z)); if (h != null) return h; }
        if (y < 15) { var h = StrataOreBlocks.hostOf(section.getBlockState(x, y + 1, z)); if (h != null) return h; }
        return null;
    }

    /**
     * Shifts vanilla Ocean Monuments vertically down from hardcoded Y=39 so they rest close to
     * StrataFront's deeper ocean seabed while keeping the roof cleanly submerged below sea level.
     */
    private static void groundOceanMonument(TerrainEngine terrain, StructureStart start) {
        List<StructurePiece> pieces = start.getPieces();
        if (pieces.isEmpty()) return;
        BoundingBox box = pieces.get(0).getBoundingBox();
        int cx = (box.minX() + box.maxX()) / 2;
        int cz = (box.minZ() + box.maxZ()) / 2;
        int[] xs = { box.minX() + 4, cx, box.maxX() - 4 };
        int[] zs = { box.minZ() + 4, cz, box.maxZ() - 4 };
        int sumH = 0;
        int maxH = Integer.MIN_VALUE;
        int samples = 0;
        for (int pz : zs) {
            for (int px : xs) {
                int h = terrain.sample(px, pz).height();
                sumH += h;
                if (h > maxH) maxH = h;
                samples++;
            }
        }
        int avgFloor = sumH / Math.max(1, samples);
        // Sit 1-3 blocks above the seabed (blend of average & highest corner so the monument never floats high in midwater
        // and its lower pillars anchor firmly into the ocean floor).
        int desiredFloor = (avgFloor + maxH) / 2 + 1;
        int minAllowed = terrain.bounds().minY() + 10;
        int maxAllowed = TerrainEngine.SEA_LEVEL - 26;
        int targetMinY = Math.clamp(desiredFloor, minAllowed, maxAllowed);
        int dy = targetMinY - box.minY();
        if (dy != 0) {
            for (StructurePiece piece : pieces) {
                piece.move(0, dy, 0);
            }
        }
    }

    /**
     * Rejects surface structures (mansions, pillager outposts/tents, abandoned camps, villages, temples, ruined portals)
     * that would spawn on open water (rivers/lakes/oceans), buried inside a mountain/hillside, or hanging off a steep cliff.
     */
    static boolean fitsSurfaceTerrain(TerrainEngine terrain, StructureStart start, String path) {
        BoundingBox box = start.getBoundingBox();
        int cx = (box.minX() + box.maxX()) / 2;
        int cz = (box.minZ() + box.maxZ()) / 2;
        TerrainEngine.Column centerCol = terrain.sample(cx, cz);

        boolean isVillage = path.startsWith("village");
        boolean isIgloo = path.equals("igloo");
        boolean isSwampHut = path.equals("swamp_hut");
        boolean isPortal = path.startsWith("ruined_portal");
        boolean isTrailRuins = path.equals("trail_ruins");
        List<StructurePiece> pieces = start.getPieces();
        if (pieces.isEmpty()) return true;

        // Land surface structures must NEVER spawn over water as if water were empty air (except stilted swamp huts on shallow water).
        if (!isSwampHut && centerCol.waterLevel() > centerCol.height()) {
            return false;
        }
        if (isTrailRuins) {
            // Trail ruins must stay buried in gentle lowland/foothill forests — NEVER poking out of sheer alpine cliffs!
            if (centerCol.slope() > 0.34 || centerCol.height() > TerrainEngine.SEA_LEVEL + 135) {
                return false;
            }
            int minH = centerCol.height();
            int maxH = centerCol.height();
            int[] xs = { box.minX(), box.maxX() };
            int[] zs = { box.minZ(), box.maxZ() };
            for (int px : xs) {
                for (int pz : zs) {
                    TerrainEngine.Column c = terrain.sample(px, pz);
                    if (c.waterLevel() > c.height() || c.slope() > 0.44) return false;
                    minH = Math.min(minH, c.height());
                    maxH = Math.max(maxH, c.height());
                }
            }
            return (maxH - minH) <= 14;
        }
        if (isSwampHut && centerCol.waterLevel() > centerCol.height() + 4) {
            return false;
        }

        if (isVillage) {
            if (centerCol.slope() > 0.50) return false;
            int buildings = 0;
            int badBuildings = 0;
            int wetBuildings = 0;
            for (StructurePiece piece : pieces) {
                BoundingBox pb = piece.getBoundingBox();
                if (pb.getYSpan() < 5) continue; // skip flat road/street pieces
                buildings++;
                PieceFit fit = measurePieceFit(terrain, pb);
                if (fit.waterHits > 2) return false;
                if (fit.waterHits > 0) wetBuildings++;
                if (fit.maxBury > 9 || fit.maxDrop > 14 || fit.relief > 16) return false;
                if (fit.maxBury > 5 || fit.maxDrop > 9 || fit.relief > 11 || fit.maxSlope > 0.65) {
                    badBuildings++;
                }
            }
            if (wetBuildings > 1) return false;
            return buildings == 0 || badBuildings * 4 <= buildings;
        }

        StructurePlacementRules.SurfaceLimits limits = StructurePlacementRules.surfaceLimits(path);
        int maxAllowedBury = limits.maxBury();
        int maxAllowedDrop = limits.maxDrop();
        int maxAllowedRelief = limits.maxRelief();
        double maxAllowedSlope = limits.maxSlope();

        for (StructurePiece piece : pieces) {
            BoundingBox pb = piece.getBoundingBox();
            if (isIgloo && pb.maxY() < centerCol.height() - 4) continue; // ignore igloo underground basement
            PieceFit fit = measurePieceFit(terrain, pb);
            if (!isSwampHut && fit.waterHits > 0) return false;
            if (isPortal && pb.maxY() <= fit.minH + 2) return false; // reject buried underground portals
            if (fit.maxBury > maxAllowedBury || fit.maxDrop > maxAllowedDrop
                || fit.relief > maxAllowedRelief || fit.maxSlope > maxAllowedSlope) {
                return false;
            }
        }
        return true;
    }

    private record PieceFit(int minH, int maxH, int relief, int maxBury, int maxDrop, double maxSlope, int waterHits) {}

    private static PieceFit measurePieceFit(TerrainEngine terrain, BoundingBox pb) {
        int minH = Integer.MAX_VALUE;
        int maxH = Integer.MIN_VALUE;
        int maxBury = Integer.MIN_VALUE;
        int maxDrop = Integer.MIN_VALUE;
        double maxSlope = 0;
        int waterHits = 0;
        int x0 = pb.minX(), x1 = pb.maxX();
        int z0 = pb.minZ(), z1 = pb.maxZ();
        int xm = (x0 + x1) / 2;
        int zm = (z0 + z1) / 2;
        int[] xs = x1 - x0 <= 2 ? new int[] { xm } : new int[] { x0, xm, x1 };
        int[] zs = z1 - z0 <= 2 ? new int[] { zm } : new int[] { z0, zm, z1 };
        for (int pz : zs) {
            for (int px : xs) {
                TerrainEngine.Column col = terrain.sample(px, pz);
                if (col.waterLevel() > col.height()) waterHits++;
                int h = Math.max(col.height(), col.waterLevel());
                if (h < minH) minH = h;
                if (h > maxH) maxH = h;
                int bury = col.height() - pb.minY();
                int drop = pb.minY() - col.height();
                if (bury > maxBury) maxBury = bury;
                if (drop > maxDrop) maxDrop = drop;
                if (col.slope() > maxSlope) maxSlope = col.slope();
            }
        }
        return new PieceFit(minH, maxH, maxH - minH, maxBury, maxDrop, maxSlope, waterHits);
    }

    private static List<BoundingBox> collectSurfaceStructureBoxes(WorldGenLevel level, ChunkAccess chunk,
                                                                  StructureManager structures) {
        ChunkPos pos = chunk.getPos();
        Set<StructureStart> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        List<BoundingBox> boxes = List.of();
        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                int cx = pos.x() + dx;
                int cz = pos.z() + dz;
                if (!level.hasChunk(cx, cz)) continue;
                List<StructureStart> starts = structures.startsForStructure(
                    cx, cz, s -> s.step() == GenerationStep.Decoration.SURFACE_STRUCTURES
                        && s.terrainAdaptation() != TerrainAdjustment.BURY);
                for (StructureStart start : starts) {
                    if (!start.isValid() || !seen.add(start)) continue;
                    for (StructurePiece piece : start.getPieces()) {
                        if (boxes.isEmpty()) boxes = new ArrayList<>(16);
                        boxes.add(piece.getBoundingBox());
                    }
                }
            }
        }
        return boxes;
    }

    private static boolean uniformDeepslate(ColumnBlocks[] columns, int startY) {
        for (ColumnBlocks column : columns) {
            if (!column.uniformDeepslate(startY)) return false;
        }
        return true;
    }

    private static boolean uniformWater(ColumnBlocks[] columns, int startY) {
        for (ColumnBlocks column : columns) {
            if (!column.uniformWater(startY)) return false;
        }
        return true;
    }

    /**
     * Direct-fills an empty section into a 4-bit packed buffer (or 0-bit uniform palette for any
     * single solid block), avoiding 4096 {@code setBlockState} calls and intermediate resizes.
     * Falls back cleanly to {@code setBlockState} if a section exceeds 16 distinct states.
     */
    private static boolean tryDirectFillSection(
            LevelChunkSection[] chunkSections,
            int sectionIndex,
            LevelChunkSection existing,
            ColumnBlocks[] columns,
            int startY,
            SectionFillScratch scratch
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
                    word |= ((long) id) << (x << 2);
                }
                packed[yRow | z] = word;
            }
        }

        if (paletteSize == 1) {
            BlockState only = palette[0];
            if (only == AIR_STATE) {
                return true; // Already an empty air section
            }
            chunkSections[sectionIndex] = new LevelChunkSection(
                new PalettedContainer<>(only, BLOCK_PALETTE), existing.getBiomes());
            return true;
        }

        List<BlockState> entries = List.of(Arrays.copyOf(palette, paletteSize));
        var unpacked = PalettedContainer.unpack(
            BLOCK_PALETTE,
            new PalettedContainerRO.PackedData<>(entries, Optional.of(LongStream.of(Arrays.copyOf(packed, 256))))
        );
        if (unpacked.isSuccess()) {
            chunkSections[sectionIndex] = new LevelChunkSection(unpacked.getOrThrow(), existing.getBiomes());
            return true;
        }
        return false;
    }

    private static void markFallingWater(ProtoChunk chunk, TerrainEngine terrain, ColumnBlocks[] columns, int x0, int z0) {
        for (int z = 0; z < 16; z++) {
            for (int x = 0; x < 16; x++) {
                ColumnBlocks blocks = columns[z * 16 + x];
                TerrainEngine.Column here = blocks.terrainColumn();
                int water = riverSurface(here);
                if (here.lake() || water <= TerrainEngine.SEA_LEVEL) continue;
                if (here.waterfall()) {
                    chunk.markPosForPostProcessing(new BlockPos(x0 + x, here.waterLevel(), z0 + z));
                    if (blocks.waterfallFoot() < here.waterLevel()) {
                        chunk.markPosForPostProcessing(new BlockPos(x0 + x, blocks.waterfallFoot(), z0 + z));
                    }
                    continue;
                }
                if (!here.underground().present()) continue;
                if (here.underground().waterfallDrop() > 0) {
                    chunk.markPosForPostProcessing(new BlockPos(x0 + x, water, z0 + z));
                    continue;
                }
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

    private static boolean lowerWater(int upper, TerrainEngine.Column lower) {
        int water = riverSurface(lower);
        return water != TerrainEngine.NO_WATER && water < upper;
    }

    private static int riverSurface(TerrainEngine.Column column) {
        if (column.underground().present()) return column.underground().water();
        return column.waterLevel() > column.height() ? column.waterLevel() : TerrainEngine.NO_WATER;
    }

    public void bindDimension(DimensionType type) {
        source.bindBounds(new WorldBounds(type.minY(), type.minY() + type.height(), TerrainEngine.SEA_LEVEL));
    }

    public void bindDimensionHolder(Holder<DimensionType> type) {
        source.bindDimensionHolder(type);
    }

    @Override
    public int getGenDepth() {
        return source.bounds().height();
    }

    @Override
    public int getMinY() {
        return source.bounds().minY();
    }

    @Override
    public int getSeaLevel() {
        return source.bounds().seaLevel();
    }

    @Override
    public int getBaseHeight(int x, int z, Heightmap.Types type, LevelHeightAccessor bounds, RandomState state) {
        TerrainEngine.Column c = source.terrain(state.seed()).sample(x, z);
        int y = type == Heightmap.Types.OCEAN_FLOOR || type == Heightmap.Types.OCEAN_FLOOR_WG ? c.height() :
            Math.max(c.height(), c.waterLevel());
        return Math.clamp(y + 1, bounds.getMinY(), bounds.getMaxY() + 1);
    }

    @Override
    public NoiseColumn getBaseColumn(int x, int z, LevelHeightAccessor bounds, RandomState state) {
        TerrainEngine terrain = source.terrain(state.seed());
        ColumnBlocks column = new ColumnBlocks(terrain, state.seed(), x, z,
            terrain.entrances().aroundChunk(x & -16, z & -16));
        BlockState[] blocks = new BlockState[bounds.getHeight()];
        for (int i = 0; i < blocks.length; i++) {
            blocks[i] = column.at(bounds.getMinY() + i);
        }
        return new NoiseColumn(bounds.getMinY(), blocks);
    }

    @Override
    public void addDebugScreenInfo(List<String> lines, RandomState state, BlockPos pos, SamplerContext context) {
        TerrainEngine terrain = source.terrain(state.seed());
        TerrainEngine.Column column = terrain.sample(pos.getX(), pos.getZ());
        lines.add(String.format(Locale.ROOT, "Stratafront | surface %d | %s | T %.2f / H %.2f",
            column.height(), terrain.surfaceBiome(pos.getX(), pos.getZ(), column).id(), column.temperature(), column.humidity()));
        if (column.underground().present()) lines.add("Stratafront | underground river Y " +
            column.underground().water() + " | vault Y " + column.underground().ceiling());
        if (column.waterfall()) lines.add("Stratafront | waterfall drop " + column.waterfallDrop() + " blocks");
    }

    @Override
    public void spawnOriginalMobs(WorldGenRegion region) {
        ChunkPos center = region.getCenter();
        BlockPos at = center.getWorldPosition().atY(region.getMaxY());
        WorldgenRandom random = new WorldgenRandom(new LegacyRandomSource(region.getSeed()));
        random.setDecorationSeed(region.getSeed(), center.getMinBlockX(), center.getMinBlockZ());
        NaturalSpawner.spawnMobsForChunkGeneration(region, at, center, random);
    }

    private static final class VanillaDecoration {
        private final ConcurrentHashMap<Holder<Biome>, BiomeGenerationSettings> cache = new ConcurrentHashMap<>();

        BiomeGenerationSettings get(Holder<Biome> biome) {
            return cache.computeIfAbsent(biome, VanillaDecoration::filter);
        }

        private static BiomeGenerationSettings filter(Holder<Biome> biome) {
            BiomeGenerationSettings.PlainBuilder builder = new BiomeGenerationSettings.PlainBuilder();
            var steps = biome.value().getGenerationSettings().features();
            for (int i = 0; i < steps.size(); i++) {
                for (var placed : steps.get(i)) {
                    if (placed.unwrapKey().map(key -> switch (key.identifier().getPath()) {
                        case "patch_waterlily", "lake_lava_surface", "lake_lava_underground", "spring_lava", "spring_lava_frozen", "spring_water", "flower_plain", "flower_meadow", "patch_sunflower" -> true;
                        default -> false;
                    }).orElse(false)) continue;
                    boolean hasTree = placed.value().getFeatures().anyMatch(feature ->
                        feature.value() instanceof TreeFeature || feature.value() instanceof FallenTreeFeature);
                    if (!hasTree) builder.addFeature(i, placed);
                }
            }
            return builder.build();
        }
    }
}
