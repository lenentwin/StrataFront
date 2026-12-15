package dev.stratafront.world.eb;

import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dev.stratafront.eb.core.EbCoords;
import dev.stratafront.eb.core.EbPhilox;
import dev.stratafront.eb.core.EbProfile;
import dev.stratafront.eb.runtime.EbDomainSolver.OwnerSnapshot;
import dev.stratafront.eb.runtime.EbProjector;
import dev.stratafront.eb.runtime.EbProjector.ChunkProjectionPlan;
import dev.stratafront.eb.science.EbEcology;
import dev.stratafront.eb.science.EbEcology.AcceptedTree;
import dev.stratafront.eb.science.EbGeology.BedrockType;
import dev.stratafront.terrain.TerrainEngine;
import dev.stratafront.terrain.WorldBounds;
import dev.stratafront.world.RiverWater;
import dev.stratafront.world.StrataOreBlocks;
import dev.stratafront.world.StructurePlacementRules;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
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
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.chunk.ChunkGeneratorStructureState;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.PalettedContainer;
import net.minecraft.world.level.chunk.PalettedContainerRO;
import net.minecraft.world.level.chunk.Strategy;
import net.minecraft.world.level.dimension.DimensionType;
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
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplateManager;

/**
 * Fabric/Minecraft ChunkGenerator adapter ("stratafront_wgo:eb_terrain") for the standalone
 * 10-discipline scientific Earth model EB-S1 (StrataFront: WGO — Experimental Beta).
 *
 * <p>Strictly read-only downstream of {@link EbProjector} and {@link dev.stratafront.eb.runtime.EbOwnerCache}:
 * never writes back into physical fields and never reads neighboring chunks during terrain or P-E1 flora materialization.</p>
 */
public final class EbChunkGenerator extends ChunkGenerator {
    public static final MapCodec<EbChunkGenerator> CODEC = RecordCodecBuilder.mapCodec(instance -> instance.group(
        EbBiomeSource.CODEC.fieldOf("biome_source").forGetter(gen -> gen.source)
    ).apply(instance, EbChunkGenerator::new));

    private static final Strategy<BlockState> BLOCK_PALETTE = Strategy.createForBlockStates(Block.BLOCK_STATE_REGISTRY);
    private static final BlockState AIR = Blocks.AIR.defaultBlockState();
    private static final BlockState BEDROCK = Blocks.BEDROCK.defaultBlockState();
    private static final BlockState WATER = Blocks.WATER.defaultBlockState();
    private static final BlockState RIVER_WATER = WATER.setValue(RiverWater.GENERATED, true);

    private static final BlockState GRANITE = Blocks.GRANITE.defaultBlockState();
    private static final BlockState DIORITE = Blocks.DIORITE.defaultBlockState();
    private static final BlockState ANDESITE = Blocks.ANDESITE.defaultBlockState();
    private static final BlockState DEEPSLATE = Blocks.DEEPSLATE.defaultBlockState();
    private static final BlockState SANDSTONE = Blocks.SANDSTONE.defaultBlockState();
    private static final BlockState TUFF = Blocks.TUFF.defaultBlockState();
    private static final BlockState CALCITE = Blocks.CALCITE.defaultBlockState();
    private static final BlockState STONE = Blocks.STONE.defaultBlockState();

    private static final BlockState GRASS_BLOCK = Blocks.GRASS_BLOCK.defaultBlockState();
    private static final BlockState DIRT = Blocks.DIRT.defaultBlockState();
    private static final BlockState PODZOL = Blocks.PODZOL.defaultBlockState();
    private static final BlockState COARSE_DIRT = Blocks.COARSE_DIRT.defaultBlockState();
    private static final BlockState SAND = Blocks.SAND.defaultBlockState();
    private static final BlockState GRAVEL = Blocks.GRAVEL.defaultBlockState();
    private static final BlockState CLAY = Blocks.CLAY.defaultBlockState();
    private static final BlockState PACKED_ICE = Blocks.PACKED_ICE.defaultBlockState();
    private static final BlockState BLUE_ICE = Blocks.BLUE_ICE.defaultBlockState();
    private static final BlockState SNOW_BLOCK = Blocks.SNOW_BLOCK.defaultBlockState();

    private static final ThreadLocal<SectionScratch> SCRATCH = ThreadLocal.withInitial(SectionScratch::new);

    private static final class SectionScratch {
        final BlockState[] palette = new BlockState[16];
        final long[] packed4Bit = new long[256];
    }

    private final EbBiomeSource source;

    public EbChunkGenerator(EbBiomeSource source) {
        super(source, new FilteredVanillaFeatures()::get);
        this.source = source;
    }

    public EbBiomeSource ebBiomeSource() {
        return source;
    }

    public EbCodecSettings settings() {
        return source.settings();
    }

    public EbProfile profile() {
        return source.profile();
    }

    public EbChunkGenerator withSettings(EbCodecSettings updated) {
        return new EbChunkGenerator(source.withSettings(updated));
    }

    public void bindDimensionHolder(Holder<DimensionType> type) {
        source.bindDimensionHolder(type);
    }

    @Override
    protected MapCodec<? extends ChunkGenerator> codec() {
        return CODEC;
    }

    @Override
    public ChunkPos getOrigin(RandomState randomState) {
        long seed = randomState.seed();
        WorldBounds b = source.bounds();
        String dim = source.dimensionId();
        EbProfile prof = source.profile();
        var tectonics = source.cache().tectonics();

        // Stage 1: Fast O(1) tectonic-prior search over Earth-scale plate wavelength (up to ±65,536 blocks = ±1,048 km)
        // with zero owner-cache churn, guaranteeing a dry continental spawn even when (0, 0) lies mid-ocean.
        int bestPriorX = 0;
        int bestPriorZ = 0;
        double bestPriorScore = Double.NEGATIVE_INFINITY;
        boolean foundContinent = false;

        int stride = 1024; // 2 hydro-cells = 16.4 km per probe
        for (int ring = 0; ring <= 64; ring++) {
            for (int z = -ring; z <= ring; z++) {
                for (int x = -ring; x <= ring; x++) {
                    if (StrictMath.max(StrictMath.abs(x), StrictMath.abs(z)) != ring) continue;
                    int bx = x * stride + 256;
                    int bz = z * stride + 256;
                    var pt = dev.stratafront.eb.science.EbTectonics.MeterPoint.fromBlockCenter(bx, bz);
                    var pr = tectonics.prior(seed, prof, pt);
                    if (pr.h0() < 36.0 || pr.h0() > 950.0 || pr.continentFraction() < 0.50) {
                        continue;
                    }
                    double latDeg = StrictMath.abs(dev.stratafront.eb.science.EbClimate.pseudoLatitudeRad(seed, bz * 16L + 8L)) * 180.0 / StrictMath.PI;
                    if (latDeg > 58.0) continue; // Avoid polar ice sheet spawn
                    double score = -ring * 0.25 - StrictMath.abs(pr.h0() - 180.0) / 400.0 - StrictMath.abs(latDeg - 36.0) / 45.0;
                    if (score > bestPriorScore) {
                        bestPriorScore = score;
                        bestPriorX = bx;
                        bestPriorZ = bz;
                        foundContinent = true;
                    }
                }
            }
            if (foundContinent && ring >= 4) {
                break;
            }
        }

        // Stage 2: Confirm exact dry non-glacial non-lake hydro-cell on the single selected macro-owner
        int bestX = bestPriorX;
        int bestZ = bestPriorZ;
        double bestScore = Double.NEGATIVE_INFINITY;
        long baseHx = EbCoords.blockToHydro(bestPriorX);
        long baseHz = EbCoords.blockToHydro(bestPriorZ);

        for (int r = 0; r <= 12; r++) {
            for (int dz = -r; dz <= r; dz++) {
                for (int dx = -r; dx <= r; dx++) {
                    if (StrictMath.max(StrictMath.abs(dx), StrictMath.abs(dz)) != r) continue;
                    long hx = baseHx + dx * 2L;
                    long hz = baseHz + dz * 2L;
                    OwnerSnapshot snap = source.cache().getForHydroCell(seed, dim, prof, hx, hz);
                    int idx = snap.indexOf(hx, hz);
                    if (idx < 0 || snap.oceanFine[idx] || snap.glacierMask[idx] || snap.wetFraction[idx] >= 0.20f) {
                        continue;
                    }
                    double hDisp = snap.hDisplay[idx];
                    if (hDisp < 20.0 || hDisp > 900.0) continue;
                    int blockY = EbProjector.projectElevationToBlockY(hDisp, b.minY(), b.maxY(), b.seaLevel());
                    if (blockY <= b.seaLevel() + 1) continue;
                    double comfort = -StrictMath.abs(snap.tMeanC[idx] - 13.0) * 0.08 + snap.moistureIndexM[idx] * 0.7;
                    double score = -r * 0.30 - StrictMath.abs(hDisp - 160.0) / 350.0 + comfort;
                    if (score > bestScore) {
                        bestScore = score;
                        bestX = (int) (hx * EbCoords.HYDRO_BLOCKS + 16L);
                        bestZ = (int) (hz * EbCoords.HYDRO_BLOCKS + 16L);
                    }
                }
            }
            if (bestScore > -1.2 - r * 0.30) {
                break;
            }
        }
        return new ChunkPos(Math.floorDiv(bestX, 16), Math.floorDiv(bestZ, 16));
    }

    @Override
    public CompletableFuture<ChunkAccess> buildTerrain(
            ChunkAccess chunk,
            Blender blender,
            RandomState state,
            StructureManager structures,
            BiomeManager biomes,
            WorldGenRegion region,
            Set<Holder<Biome>> possibleBiomes
    ) {
        return CompletableFuture.supplyAsync(() -> {
            long seed = state.seed();
            int yMin = chunk.getMinY();
            int yMaxExcl = chunk.getMaxY() + 1;
            int seaPlane = getSeaLevel();

            ChunkProjectionPlan plan = EbProjector.projectChunk(
                source.cache(), seed, source.dimensionId(), source.profile(),
                chunk.getPos().x(), chunk.getPos().z(),
                yMin, yMaxExcl, seaPlane
            );

            int maxTopY = yMin;
            for (int i = 0; i < 256; i++) {
                maxTopY = StrictMath.max(maxTopY, plan.solidTopYExclusive[i]);
                if (plan.waterKind[i] != EbProjector.WATER_KIND_NONE) {
                    maxTopY = StrictMath.max(maxTopY, plan.waterTopYExclusive[i]);
                }
            }

            int lastSection = chunk.getSectionIndex(StrictMath.min(maxTopY, chunk.getMaxY()));
            LevelChunkSection[] sections = chunk.getSections();
            SectionScratch scratch = SCRATCH.get();

            // Pre-resolve owner snapshot for each 16x16 column so vertical rock lookups are O(1)
            long minBx = chunk.getPos().getMinBlockX();
            long minBz = chunk.getPos().getMinBlockZ();
            OwnerSnapshot[] colSnap = new OwnerSnapshot[256];
            int[] colSnapIdx = new int[256];
            for (int lz = 0; lz < 16; lz++) {
                long hz = EbCoords.blockToHydro(minBz + lz);
                for (int lx = 0; lx < 16; lx++) {
                    long hx = EbCoords.blockToHydro(minBx + lx);
                    OwnerSnapshot found = null;
                    int sIdx = -1;
                    for (OwnerSnapshot cand : plan.primaryOwners) {
                        int probe = cand.indexOf(hx, hz);
                        if (probe >= 0 && cand.ownedByThis[probe]) {
                            found = cand;
                            sIdx = probe;
                            break;
                        }
                    }
                    if (found == null) {
                        found = source.cache().getForHydroCell(seed, source.dimensionId(), source.profile(), hx, hz);
                        sIdx = found.indexOf(hx, hz);
                    }
                    int cFlat = lz * 16 + lx;
                    colSnap[cFlat] = found;
                    colSnapIdx[cFlat] = sIdx;
                }
            }

            for (int secIdx = 0; secIdx <= lastSection; secIdx++) {
                LevelChunkSection section = sections[secIdx];
                int startY = yMin + secIdx * 16;
                if (section.hasOnlyAir() && tryDirectPackSection(
                        sections, secIdx, section, plan, colSnap, colSnapIdx, startY, yMin, yMaxExcl, seaPlane, scratch)) {
                    continue;
                }
                section.acquire();
                try {
                    for (int y = 0; y < 16; y++) {
                        int worldY = startY + y;
                        double physY = EbProjector.inverseBlockCenterMeters(worldY, yMin, yMaxExcl, seaPlane);
                        for (int z = 0; z < 16; z++) {
                            int row = z * 16;
                            for (int x = 0; x < 16; x++) {
                                int col = row + x;
                                BlockState bs = blockAtColumn(plan, colSnap[col], colSnapIdx[col], col, worldY, physY, yMin);
                                if (bs != AIR) {
                                    section.setBlockState(x, y, z, bs, false);
                                }
                            }
                        }
                    }
                } finally {
                    section.release();
                }
            }

            Heightmap.primeHeightmaps(chunk, EnumSet.of(Heightmap.Types.OCEAN_FLOOR_WG, Heightmap.Types.WORLD_SURFACE_WG));
            return chunk;
        }, Util.backgroundExecutor().forName("stratafront eb-s1"));
    }

    private static BlockState blockAtColumn(
            ChunkProjectionPlan plan,
            OwnerSnapshot snap,
            int sIdx,
            int col,
            int worldY,
            double physY,
            int yMin
    ) {
        if (worldY == yMin) {
            return BEDROCK;
        }
        int solidTop = plan.solidTopYExclusive[col];
        if (worldY < solidTop) {
            int regBot = plan.regolithBottomY[col];
            byte surf = plan.surfaceMaterial[col];
            if (surf == EbProjector.SURF_GLACIER_ICE) {
                if (worldY == solidTop - 1) return PACKED_ICE;
                if (worldY >= solidTop - 3) return BLUE_ICE;
            }
            if (worldY >= regBot || worldY == solidTop - 1) {
                boolean isTop = (worldY == solidTop - 1);
                return switch (surf) {
                    case EbProjector.SURF_GRASS -> isTop ? GRASS_BLOCK : DIRT;
                    case EbProjector.SURF_PODZOL -> isTop ? PODZOL : COARSE_DIRT;
                    case EbProjector.SURF_COARSE_DIRT -> isTop ? COARSE_DIRT : DIRT;
                    case EbProjector.SURF_SAND -> isTop ? SAND : SANDSTONE;
                    case EbProjector.SURF_GRAVEL -> GRAVEL;
                    case EbProjector.SURF_SNOW -> isTop ? SNOW_BLOCK : STONE;
                    case EbProjector.SURF_SEAFLOOR -> physY < -120.0 ? GRAVEL : SAND;
                    case EbProjector.SURF_RIVERBED -> GRAVEL;
                    case EbProjector.SURF_LAKEBED -> CLAY;
                    case EbProjector.SURF_CALCAREOUS_KARST -> CALCITE;
                    default -> mapBedrockToState(BedrockType.byId(plan.topBedrockClassId[col]), physY);
                };
            }
            BedrockType rock = snap.rockBelowAtCell(sIdx, physY);
            return mapBedrockToState(rock, physY);
        }

        byte wk = plan.waterKind[col];
        if (wk != EbProjector.WATER_KIND_NONE && worldY >= plan.waterBottomY[col] && worldY < plan.waterTopYExclusive[col]) {
            return wk == EbProjector.WATER_KIND_RIVER ? RIVER_WATER : WATER;
        }
        return AIR;
    }

    private static BlockState mapBedrockToState(BedrockType rock, double physYMeters) {
        if (physYMeters < -950.0) {
            return DEEPSLATE;
        }
        return switch (rock) {
            case FELSIC -> physYMeters > 350.0 ? GRANITE : DIORITE;
            case MAFIC -> physYMeters < -180.0 ? DEEPSLATE : ANDESITE;
            case SANDSTONE -> SANDSTONE;
            case SHALE -> TUFF;
            case LIMESTONE -> CALCITE;
            case METAMORPHIC -> DEEPSLATE;
        };
    }

    private static boolean tryDirectPackSection(
            LevelChunkSection[] sections,
            int secIdx,
            LevelChunkSection existing,
            ChunkProjectionPlan plan,
            OwnerSnapshot[] colSnap,
            int[] colSnapIdx,
            int startY,
            int yMin,
            int yMaxExcl,
            int seaPlane,
            SectionScratch scratch
    ) {
        BlockState[] palette = scratch.palette;
        long[] packed = scratch.packed4Bit;
        int paletteSize = 0;
        BlockState lastState = null;
        int lastId = -1;

        for (int y = 0; y < 16; y++) {
            int worldY = startY + y;
            double physY = EbProjector.inverseBlockCenterMeters(worldY, yMin, yMaxExcl, seaPlane);
            int yRow = y << 4;
            for (int z = 0; z < 16; z++) {
                int colRow = z << 4;
                long word = 0L;
                for (int x = 0; x < 16; x++) {
                    int col = colRow + x;
                    BlockState state = blockAtColumn(plan, colSnap[col], colSnapIdx[col], col, worldY, physY, yMin);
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
                            if (paletteSize >= 16) return false;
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
            if (only == AIR) return true;
            sections[secIdx] = new LevelChunkSection(new PalettedContainer<>(only, BLOCK_PALETTE), existing.getBiomes());
            return true;
        }

        List<BlockState> entries = List.of(Arrays.copyOf(palette, paletteSize));
        var unpacked = PalettedContainer.unpack(
            BLOCK_PALETTE,
            new PalettedContainerRO.PackedData<>(entries, Optional.of(LongStream.of(Arrays.copyOf(packed, 256))))
        );
        if (unpacked.isSuccess()) {
            sections[secIdx] = new LevelChunkSection(unpacked.getOrThrow(), existing.getBiomes());
            return true;
        }
        return false;
    }

    @Override
    public void createStructures(
            RegistryAccess registries,
            ChunkGeneratorStructureState structureState,
            StructureManager structures,
            ChunkAccess chunk,
            StructureTemplateManager templates,
            ResourceKey<Level> levelKey
    ) {
        super.createStructures(registries, structureState, structures, chunk, templates, levelKey);
        Map<Structure, StructureStart> starts = chunk.getAllStarts();
        if (starts.isEmpty()) return;

        long seed = structureState.getLevelSeed();
        WorldBounds b = source.bounds();
        var structReg = registries.lookupOrThrow(Registries.STRUCTURE);
        List<Structure> rejected = null;

        for (Map.Entry<Structure, StructureStart> entry : starts.entrySet()) {
            Structure structure = entry.getKey();
            StructureStart start = entry.getValue();
            if (!start.isValid() || structure.step() != GenerationStep.Decoration.SURFACE_STRUCTURES) continue;
            Identifier id = structReg.getKey(structure);
            String path = id == null ? "" : id.getPath();
            if (StructurePlacementRules.isExemptSurfaceStructure(path)) continue;

            BoundingBox box = start.getBoundingBox();
            int cx = (box.minX() + box.maxX()) / 2;
            int cz = (box.minZ() + box.maxZ()) / 2;
            long hx = EbCoords.blockToHydro(cx);
            long hz = EbCoords.blockToHydro(cz);
            OwnerSnapshot snap = source.cache().getForHydroCell(seed, source.dimensionId(), source.profile(), hx, hz);
            int idx = snap.indexOf(hx, hz);
            if (idx < 0) continue;

            if (path.equals("monument")) {
                int floorY = EbProjector.projectElevationToBlockY(snap.hDisplay[idx], b.minY(), b.maxY(), b.seaLevel());
                int targetMinY = Math.clamp(floorY + 1, b.minY() + 10, b.seaLevel() - 26);
                int dy = targetMinY - start.getPieces().getFirst().getBoundingBox().minY();
                if (dy != 0) {
                    for (StructurePiece piece : start.getPieces()) {
                        piece.move(0, dy, 0);
                    }
                }
                continue;
            }

            // Reject land surface structures over open ocean or active lakes
            boolean isSwampHut = path.equals("swamp_hut");
            if (!isSwampHut && (snap.oceanFine[idx] || snap.wetFraction[idx] > 0.35f)) {
                if (rejected == null) rejected = new ArrayList<>(2);
                rejected.add(structure);
            }
        }

        if (rejected != null) {
            for (Structure s : rejected) {
                structures.setStartForStructure(s, StructureStart.INVALID_START, chunk);
            }
        }
    }

    @Override
    public void applyBiomeDecoration(WorldGenLevel level, ChunkAccess chunk, StructureManager structures) {
        super.applyBiomeDecoration(level, chunk, structures);
        long seed = level.getSeed();
        int yMin = chunk.getMinY();
        int yMaxExcl = chunk.getMaxY() + 1;
        int seaPlane = getSeaLevel();

        ChunkProjectionPlan plan = EbProjector.projectChunk(
            source.cache(), seed, source.dimensionId(), source.profile(),
            chunk.getPos().x(), chunk.getPos().z(),
            yMin, yMaxExcl, seaPlane
        );

        materializeFloraPlan(chunk, seed, plan);
        remapVanillaOresToStrata(chunk);
    }

    /**
     * Pure chunk-local P-E1 flora materializer (Architecture §6.5 & Ecology ALGORITHM §2):
     * writes ONLY into the current chunk's 16x16 volume, resolving overlaps deterministically
     * by priority (static ground/water > trunk > crown > low cover, ties broken by smaller P-E1 key).
     */
    private static void materializeFloraPlan(ChunkAccess chunk, long seed, ChunkProjectionPlan plan) {
        long minBx = chunk.getPos().getMinBlockX();
        long minBz = chunk.getPos().getMinBlockZ();
        BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();

        // Sort accepted trees by ascending priority key so first-writer wins within equal categories
        List<AcceptedTree> sortedTrees = new ArrayList<>(plan.floraPlan.treesIntersectingC());
        sortedTrees.sort((a, b) -> {
            int cp = Long.compareUnsigned(a.unsignedPriority(), b.unsignedPriority());
            if (cp != 0) return cp;
            return EbCoords.compareLex(a.bx(), a.bz(), b.bx(), b.bz());
        });

        // Pass 1: Trunks (highest vegetative priority, strictly within [minBx..minBx+15] x [minBz..minBz+15])
        for (AcceptedTree tree : sortedTrees) {
            if (tree.bx() < minBx || tree.bx() >= minBx + 16 || tree.bz() < minBz || tree.bz() >= minBz + 16) {
                continue;
            }
            int lx = (int) (tree.bx() - minBx);
            int lz = (int) (tree.bz() - minBz);
            int baseY = plan.solidTopYExclusive[lz * 16 + lx];
            if (plan.waterKind[lz * 16 + lx] != EbProjector.WATER_KIND_NONE) continue;

            BlockState log = selectTreeLog(seed, tree);
            int topY = StrictMath.min(plan.yMaxExclusive - 2, baseY + tree.heightBlocks());
            for (int y = baseY; y < topY; y++) {
                cursor.set((int) tree.bx(), y, (int) tree.bz());
                BlockState cur = chunk.getBlockState(cursor);
                if (cur.isAir() || (cur.canBeReplaced() && cur.getFluidState().isEmpty())) {
                    chunk.setBlockState(cursor, log, 0);
                }
            }
        }

        // Pass 2: Crowns (strictly bounded inside |dx| <= R, |dz| <= R and clipped to current chunk)
        for (AcceptedTree tree : sortedTrees) {
            int r = tree.crownRadiusBlocks();
            int h = tree.heightBlocks();
            int anchorBaseY = estimateTreeAnchorBaseY(plan, tree.bx(), tree.bz(), minBx, minBz);
            BlockState leaf = selectTreeLeaves(seed, tree);

            long xLo = StrictMath.max(minBx, tree.bx() - r);
            long xHi = StrictMath.min(minBx + 15L, tree.bx() + r);
            long zLo = StrictMath.max(minBz, tree.bz() - r);
            long zHi = StrictMath.min(minBz + 15L, tree.bz() + r);

            int crownStartDy = StrictMath.max(2, h / 2);
            int crownEndDy = h + 1;
            double crownMidY = 0.5 * (crownStartDy + crownEndDy);
            double halfSpanY = StrictMath.max(1.5, 0.5 * (crownEndDy - crownStartDy) + 0.5);

            for (long bz = zLo; bz <= zHi; bz++) {
                long dz = bz - tree.bz();
                for (long bx = xLo; bx <= xHi; bx++) {
                    long dx = bx - tree.bx();
                    double horizNorm = StrictMath.hypot(dx, dz) / (r + 0.35);
                    if (horizNorm > 1.0) continue;

                    for (int dy = crownStartDy; dy <= crownEndDy; dy++) {
                        int wy = anchorBaseY + dy;
                        if (wy <= plan.yMin + 1 || wy >= plan.yMaxExclusive - 1) continue;
                        double vertNorm = (dy - crownMidY) / halfSpanY;
                        double ellip = horizNorm * horizNorm + vertNorm * vertNorm;
                        if (ellip > 1.0) continue;

                        cursor.set((int) bx, wy, (int) bz);
                        BlockState cur = chunk.getBlockState(cursor);
                        if (cur.isAir() || (cur.canBeReplaced() && cur.getFluidState().isEmpty())) {
                            chunk.setBlockState(cursor, leaf, 0);
                        }
                    }
                }
            }
        }

        // Pass 3: Low cover (compact shrubs & herbaceous grass/ferns on free dry columns)
        byte[] low = plan.floraPlan.lowCoverOnC();
        BlockState bushLeaf = Blocks.AZALEA_LEAVES.defaultBlockState().setValue(LeavesBlock.PERSISTENT, true);
        BlockState shortGrass = Blocks.SHORT_GRASS.defaultBlockState();
        BlockState fern = Blocks.FERN.defaultBlockState();
        BlockState deadBush = Blocks.DEAD_BUSH.defaultBlockState();

        for (int lz = 0; lz < 16; lz++) {
            for (int lx = 0; lx < 16; lx++) {
                int col = lz * 16 + lx;
                byte lc = low[col];
                if (lc == EbEcology.LOW_COVER_NONE) continue;
                if (plan.waterKind[col] != EbProjector.WATER_KIND_NONE) continue;
                byte surf = plan.surfaceMaterial[col];
                if (surf != EbProjector.SURF_GRASS
                        && surf != EbProjector.SURF_PODZOL
                        && surf != EbProjector.SURF_COARSE_DIRT
                        && surf != EbProjector.SURF_SAND) {
                    continue;
                }
                int y = plan.solidTopYExclusive[col];
                if (y >= plan.yMaxExclusive - 2) continue;
                cursor.set((int) (minBx + lx), y, (int) (minBz + lz));
                if (!chunk.getBlockState(cursor).isAir()) continue;

                if (lc == EbEcology.LOW_COVER_SHRUB) {
                    chunk.setBlockState(cursor, surf == EbProjector.SURF_SAND ? deadBush : bushLeaf, 0);
                } else if (surf != EbProjector.SURF_SAND) {
                    chunk.setBlockState(cursor, surf == EbProjector.SURF_PODZOL ? fern : shortGrass, 0);
                }
            }
        }
    }

    private static int estimateTreeAnchorBaseY(ChunkProjectionPlan plan, long treeBx, long treeBz, long minBx, long minBz) {
        int clampedX = (int) StrictMath.max(0L, StrictMath.min(15L, treeBx - minBx));
        int clampedZ = (int) StrictMath.max(0L, StrictMath.min(15L, treeBz - minBz));
        return plan.solidTopYExclusive[clampedZ * 16 + clampedX];
    }

    private static BlockState selectTreeLog(long seed, AcceptedTree tree) {
        int pick = EbPhilox.word(seed, EbPhilox.STREAM_DISPLAY, 0, 1, 0, tree.bx(), tree.bz(), 0) & 3;
        return switch (tree.treeGroup1To3()) {
            case 1 -> pick == 0 ? Blocks.ACACIA_LOG.defaultBlockState() : Blocks.JUNGLE_LOG.defaultBlockState();
            case 2 -> pick == 0 ? Blocks.BIRCH_LOG.defaultBlockState()
                : (pick == 1 ? Blocks.DARK_OAK_LOG.defaultBlockState() : Blocks.OAK_LOG.defaultBlockState());
            default -> Blocks.SPRUCE_LOG.defaultBlockState();
        };
    }

    private static BlockState selectTreeLeaves(long seed, AcceptedTree tree) {
        int pick = EbPhilox.word(seed, EbPhilox.STREAM_DISPLAY, 0, 1, 0, tree.bx(), tree.bz(), 0) & 3;
        Block leafBlock = switch (tree.treeGroup1To3()) {
            case 1 -> pick == 0 ? Blocks.ACACIA_LEAVES : Blocks.JUNGLE_LEAVES;
            case 2 -> pick == 0 ? Blocks.BIRCH_LEAVES : (pick == 1 ? Blocks.DARK_OAK_LEAVES : Blocks.OAK_LEAVES);
            default -> Blocks.SPRUCE_LEAVES;
        };
        return leafBlock.defaultBlockState().setValue(LeavesBlock.PERSISTENT, true);
    }

    private static final java.util.function.Predicate<BlockState> IS_VANILLA_STONE_ORE = state -> {
        Block b = state.getBlock();
        return b == Blocks.COAL_ORE || b == Blocks.IRON_ORE || b == Blocks.COPPER_ORE
            || b == Blocks.GOLD_ORE || b == Blocks.REDSTONE_ORE || b == Blocks.LAPIS_ORE
            || b == Blocks.DIAMOND_ORE || b == Blocks.EMERALD_ORE;
    };
    private static final java.util.function.Predicate<BlockState> IS_STRATA_HOST =
        state -> StrataOreBlocks.hostOf(state) != null;

    private static void remapVanillaOresToStrata(ChunkAccess chunk) {
        LevelChunkSection[] sections = chunk.getSections();
        for (LevelChunkSection section : sections) {
            if (section == null || section.hasOnlyAir()) continue;
            if (!section.maybeHas(IS_VANILLA_STONE_ORE) || !section.maybeHas(IS_STRATA_HOST)) continue;
            section.acquire();
            try {
                for (int y = 0; y < 16; y++) {
                    for (int z = 0; z < 16; z++) {
                        for (int x = 0; x < 16; x++) {
                            BlockState cur = section.getBlockState(x, y, z);
                            if (!IS_VANILLA_STONE_ORE.test(cur)) continue;
                            StrataOreBlocks.Ore ore = StrataOreBlocks.classifyVanillaOre(cur);
                            if (ore == null) continue;
                            StrataOreBlocks.Host host = adjacentHost(section, x, y, z);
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

    private static StrataOreBlocks.Host adjacentHost(LevelChunkSection section, int x, int y, int z) {
        if (x > 0) { var h = StrataOreBlocks.hostOf(section.getBlockState(x - 1, y, z)); if (h != null) return h; }
        if (x < 15) { var h = StrataOreBlocks.hostOf(section.getBlockState(x + 1, y, z)); if (h != null) return h; }
        if (z > 0) { var h = StrataOreBlocks.hostOf(section.getBlockState(x, y, z - 1)); if (h != null) return h; }
        if (z < 15) { var h = StrataOreBlocks.hostOf(section.getBlockState(x, y, z + 1)); if (h != null) return h; }
        if (y > 0) { var h = StrataOreBlocks.hostOf(section.getBlockState(x, y - 1, z)); if (h != null) return h; }
        if (y < 15) { var h = StrataOreBlocks.hostOf(section.getBlockState(x, y + 1, z)); if (h != null) return h; }
        return null;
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
        long seed = state.seed();
        long hx = EbCoords.blockToHydro(x);
        long hz = EbCoords.blockToHydro(z);
        OwnerSnapshot snap = source.cache().getForHydroCell(seed, source.dimensionId(), source.profile(), hx, hz);
        int idx = snap.indexOf(hx, hz);
        double hM = idx >= 0 ? snap.hDisplay[idx] : 0.0;
        int yMin = bounds.getMinY();
        int yMaxExcl = bounds.getMaxY() + 1;
        int sea = getSeaLevel();
        int solidTop = EbProjector.projectElevationToBlockY(hM, yMin, yMaxExcl, sea);
        if (type == Heightmap.Types.OCEAN_FLOOR || type == Heightmap.Types.OCEAN_FLOOR_WG) {
            return Math.clamp(solidTop, yMin, yMaxExcl);
        }
        int surfTop = solidTop;
        if (idx >= 0 && snap.oceanFine[idx]) {
            surfTop = StrictMath.max(solidTop, sea);
        } else if (idx >= 0 && !Double.isNaN(snap.lakeStageM[idx])) {
            surfTop = StrictMath.max(solidTop, EbProjector.projectElevationToBlockY(snap.lakeStageM[idx], yMin, yMaxExcl, sea));
        }
        return Math.clamp(surfTop, yMin, yMaxExcl);
    }

    @Override
    public NoiseColumn getBaseColumn(int x, int z, LevelHeightAccessor bounds, RandomState state) {
        long seed = state.seed();
        int yMin = bounds.getMinY();
        int height = bounds.getHeight();
        int yMaxExcl = yMin + height;
        int sea = getSeaLevel();

        long hx = EbCoords.blockToHydro(x);
        long hz = EbCoords.blockToHydro(z);
        OwnerSnapshot snap = source.cache().getForHydroCell(seed, source.dimensionId(), source.profile(), hx, hz);
        int idx = snap.indexOf(hx, hz);
        double hM = idx >= 0 ? snap.hDisplay[idx] : 0.0;
        int solidTop = EbProjector.projectElevationToBlockY(hM, yMin, yMaxExcl, sea);
        boolean isOcean = idx >= 0 && snap.oceanFine[idx];

        BlockState[] states = new BlockState[height];
        for (int i = 0; i < height; i++) {
            int wy = yMin + i;
            if (wy == yMin) {
                states[i] = BEDROCK;
            } else if (wy < solidTop) {
                double physY = EbProjector.inverseBlockCenterMeters(wy, yMin, yMaxExcl, sea);
                BedrockType rock = idx >= 0 ? snap.rockBelowAtCell(idx, physY) : BedrockType.FELSIC;
                states[i] = mapBedrockToState(rock, physY);
            } else if (isOcean && wy < sea) {
                states[i] = WATER;
            } else {
                states[i] = AIR;
            }
        }
        return new NoiseColumn(yMin, states);
    }

    @Override
    public void addDebugScreenInfo(List<String> lines, RandomState state, BlockPos pos, SamplerContext context) {
        long seed = state.seed();
        long hx = EbCoords.blockToHydro(pos.getX());
        long hz = EbCoords.blockToHydro(pos.getZ());
        OwnerSnapshot snap = source.cache().getForHydroCell(seed, source.dimensionId(), source.profile(), hx, hz);
        int idx = snap.indexOf(hx, hz);
        if (idx < 0) return;

        BedrockType rock = BedrockType.byId(snap.exposedBedrockId[idx]);
        lines.add(String.format(
            Locale.ROOT,
            "EB-S1 | H %.1f m (H0 %.1f) | %s | T %.1f C | P %.0f mm | Q %.2f m3/s",
            snap.hDisplay[idx], snap.h0[idx], rock.name(),
            snap.tMeanC[idx], snap.annualPrecipMm[idx], snap.edgeQMeanM3s[idx]
        ));
        lines.add(String.format(
            Locale.ROOT,
            "EB-S1 | owner (%d,%d) | AWC %.0f mm | Ice %.1f m | Ftree %.2f | sha %s",
            snap.owner.kx(), snap.owner.kz(),
            snap.awcMm[idx], snap.iceHeightM[idx],
            snap.dryCoverF[0][idx] + snap.dryCoverF[1][idx] + snap.dryCoverF[2][idx],
            source.profile().rulesDigestHex().substring(0, 12)
        ));
    }

    @Override
    public void spawnOriginalMobs(WorldGenRegion region) {
        ChunkPos center = region.getCenter();
        BlockPos at = center.getWorldPosition().atY(region.getMaxY());
        WorldgenRandom random = new WorldgenRandom(new LegacyRandomSource(region.getSeed()));
        random.setDecorationSeed(region.getSeed(), center.getMinBlockX(), center.getMinBlockZ());
        NaturalSpawner.spawnMobsForChunkGeneration(region, at, center, random);
    }

    private static final class FilteredVanillaFeatures {
        private final ConcurrentHashMap<Holder<Biome>, BiomeGenerationSettings> cache = new ConcurrentHashMap<>();

        BiomeGenerationSettings get(Holder<Biome> biome) {
            return cache.computeIfAbsent(biome, FilteredVanillaFeatures::filter);
        }

        private static BiomeGenerationSettings filter(Holder<Biome> biome) {
            BiomeGenerationSettings.PlainBuilder builder = new BiomeGenerationSettings.PlainBuilder();
            var steps = biome.value().getGenerationSettings().features();
            int vegetalStep = GenerationStep.Decoration.VEGETAL_DECORATION.ordinal();
            for (int i = 0; i < steps.size(); i++) {
                // EB-S1 replaces all vanilla surface vegetal decoration with deterministic P-E1 Matérn II flora
                // so cross-chunk vanilla grass/leaf-litter/flowers never break order-independence (Architecture §6.5).
                if (i == vegetalStep) continue;
                for (var placed : steps.get(i)) {
                    if (placed.unwrapKey().map(key -> switch (key.identifier().getPath()) {
                        case "patch_waterlily", "lake_lava_surface", "lake_lava_underground",
                             "spring_lava", "spring_lava_frozen", "spring_water" -> true;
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
