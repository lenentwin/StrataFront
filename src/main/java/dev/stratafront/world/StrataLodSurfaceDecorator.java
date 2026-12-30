package dev.stratafront.world;

import dev.stratafront.Stratafront;
import dev.stratafront.terrain.BiomeKind;
import dev.stratafront.terrain.TerrainEngine;
import dev.stratafront.trees.ForestDecorator;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderSet;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkGeneratorStructureState;
import net.minecraft.world.level.levelgen.GenerationStep;
import net.minecraft.world.level.levelgen.LegacyRandomSource;
import net.minecraft.world.level.levelgen.WorldgenRandom;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructureSet;
import net.minecraft.world.level.levelgen.structure.placement.AbstractSpreadingStructurePlacement;
import net.minecraft.world.level.levelgen.structure.placement.ConcentricRingsStructurePlacement;
import net.minecraft.world.level.levelgen.structure.placement.StructurePlacement;

/**
 * Engine-agnostic, chunk-free, deterministic tree canopy and surface structure proxy overlay
 * generator shared by Distant Horizons and Voxy SeedGen LOD bridges.
 *
 * <p>Thread-safe: all instance fields are immutable after construction, and mutable scratch
 * buffers live strictly in {@link ThreadLocal}. Contains zero DH or Voxy imports.</p>
 */
public final class StrataLodSurfaceDecorator {
    public static final int EMPTY_Y = Integer.MIN_VALUE;

    // Ordinal constants matching TreeShapes.Wood (append-only order).
    public static final int WOOD_OAK = 0;
    public static final int WOOD_BIRCH = 1;
    public static final int WOOD_SPRUCE = 2;
    public static final int WOOD_JUNGLE = 3;
    public static final int WOOD_ACACIA = 4;
    public static final int WOOD_DARK_OAK = 5;
    public static final int WOOD_MANGROVE = 6;
    public static final int WOOD_CHERRY = 7;
    public static final int WOOD_PALE_OAK = 8;
    public static final int WOOD_POPLAR = 9;
    public static final int WOOD_AZALEA = 10;
    public static final int WOOD_ALDER = 11;
    public static final int WOOD_LARCH = 12;

    // Crown shape codes matching ForestDecorator.LodTreeSink contract.
    public static final int SHAPE_ROUND = 0;
    public static final int SHAPE_COLUMN = 1;
    public static final int SHAPE_CONIFER = 2;
    public static final int SHAPE_EMERGENT = 3;
    public static final int SHAPE_UMBRELLA = 4;
    public static final int SHAPE_MANGROVE = 5;
    public static final int SHAPE_BLOSSOM = 6;
    public static final int SHAPE_WILLOW = 7;

    // Ordinal constant matching TreeShapes.Size.LARGE.
    private static final int SIZE_LARGE = 4;
    private static final double GOLDEN_ANGLE = 2.399963229728653;

    private static final BlockState OAK_PLANKS = Blocks.OAK_PLANKS.defaultBlockState();
    private static final BlockState OAK_LOG = Blocks.OAK_LOG.defaultBlockState();
    private static final BlockState SPRUCE_PLANKS = Blocks.SPRUCE_PLANKS.defaultBlockState();
    private static final BlockState SPRUCE_LOG = Blocks.SPRUCE_LOG.defaultBlockState();
    private static final BlockState DARK_OAK_PLANKS = Blocks.DARK_OAK_PLANKS.defaultBlockState();
    private static final BlockState DARK_OAK_LOG = Blocks.DARK_OAK_LOG.defaultBlockState();
    private static final BlockState ACACIA_PLANKS = Blocks.ACACIA_PLANKS.defaultBlockState();
    private static final BlockState TERRACOTTA = Blocks.TERRACOTTA.defaultBlockState();
    private static final BlockState SANDSTONE = Blocks.SANDSTONE.defaultBlockState();
    private static final BlockState CUT_SANDSTONE = Blocks.CUT_SANDSTONE.defaultBlockState();
    private static final BlockState COBBLESTONE = Blocks.COBBLESTONE.defaultBlockState();
    private static final BlockState MOSSY_COBBLE = Blocks.MOSSY_COBBLESTONE.defaultBlockState();
    private static final BlockState SNOW_BLOCK = Blocks.SNOW_BLOCK.defaultBlockState();
    private static final BlockState OBSIDIAN = Blocks.OBSIDIAN.defaultBlockState();
    private static final BlockState PRISMARINE = Blocks.PRISMARINE.defaultBlockState();
    private static final BlockState PRISMARINE_BRICKS = Blocks.PRISMARINE_BRICKS.defaultBlockState();
    private static final BlockState CALCITE = Blocks.CALCITE.defaultBlockState();
    private static final BlockState STONE_BRICKS = Blocks.STONE_BRICKS.defaultBlockState();
    private static final BlockState MANGROVE_ROOTS = Blocks.MANGROVE_ROOTS.defaultBlockState();

    private static final ThreadLocal<TileOverlay> OVERLAY_POOL = ThreadLocal.withInitial(() -> new TileOverlay(64 * 64));
    private static final AtomicBoolean WARNED_EXCLUSION_ZONE_REFLECT = new AtomicBoolean(false);

    private final TerrainEngine terrain;
    private final long seed;
    private final ForestDecorator.LodForestSampler forestSampler;
    private final ChunkGeneratorStructureState structureState;
    private final List<SurfaceSetEntry> structureSets;
    private final Map<BiomeKind, Holder<Biome>> biomeHolders;
    private final Holder<Biome> fallbackBiome;

    public StrataLodSurfaceDecorator(
        ServerLevel serverLevel,
        TerrainEngine terrain,
        Map<BiomeKind, Holder<Biome>> biomeHolders,
        Holder<Biome> fallbackBiome
    ) {
        this.terrain = terrain;
        this.seed = terrain.seed();
        this.forestSampler = ForestDecorator.LodForestSampler.create(terrain);
        this.biomeHolders = biomeHolders != null ? biomeHolders : Map.of();
        this.fallbackBiome = fallbackBiome;
        this.structureState = serverLevel != null ? serverLevel.getChunkSource().getGeneratorState() : null;
        this.structureSets = (serverLevel != null && this.structureState != null)
            ? collectSurfaceStructureSets(serverLevel, this.structureState, this.biomeHolders, this.fallbackBiome)
            : List.of();
    }

    /**
     * Tree-only constructor (no {@link ServerLevel} structure sets), primarily for offline tests.
     */
    public StrataLodSurfaceDecorator(TerrainEngine terrain) {
        this(null, terrain, Map.of(), null);
    }

    private static List<SurfaceSetEntry> collectSurfaceStructureSets(
        ServerLevel serverLevel,
        ChunkGeneratorStructureState state,
        Map<BiomeKind, Holder<Biome>> biomeHolders,
        Holder<Biome> fallbackBiome
    ) {
        List<SurfaceSetEntry> out = new ArrayList<>();
        try {
            Registry<Structure> reg = serverLevel.registryAccess().lookupOrThrow(Registries.STRUCTURE);
            for (Holder<StructureSet> setHolder : state.possibleStructureSets()) {
                StructureSet set = setHolder.value();
                if (touchesConcentricRings(set.placement())) {
                    // ConcentricRingsStructurePlacement triggers unsynchronized ChunkGeneratorStructureState.ensureStructuresGenerated()
                    continue;
                }
                List<StructureCandidate> candidates = new ArrayList<>();
                int maxDetail = -1;
                for (StructureSet.StructureSelectionEntry entry : set.structures()) {
                    Structure structure = entry.structure().value();
                    Identifier id = reg.getKey(structure);
                    if (id == null) {
                        continue;
                    }
                    StructureKind kind = classifyStructure(id, structure);
                    if (kind != null) {
                        EnumSet<BiomeKind> allowedBiomes = resolveAllowedBiomes(structure.biomes(), biomeHolders, fallbackBiome);
                        if (!allowedBiomes.isEmpty()) {
                            candidates.add(new StructureCandidate(id, structure, entry.weight(), kind, allowedBiomes));
                            maxDetail = Math.max(maxDetail, kind.maxDetail);
                        }
                    }
                }
                if (!candidates.isEmpty()) {
                    out.add(new SurfaceSetEntry(set.placement(), List.copyOf(candidates), maxDetail));
                }
            }
        } catch (Throwable t) {
            Stratafront.LOGGER.warn("[StrataFront LOD] Failed to collect surface structure sets for proxy overlays; continuing without structure proxies.", t);
            return List.of();
        }
        return List.copyOf(out);
    }

    private static boolean touchesConcentricRings(StructurePlacement placement) {
        if (placement instanceof ConcentricRingsStructurePlacement) {
            return true;
        }
        if (placement instanceof AbstractSpreadingStructurePlacement) {
            try {
                var m = AbstractSpreadingStructurePlacement.class.getDeclaredMethod("exclusionZone");
                m.setAccessible(true);
                @SuppressWarnings("unchecked")
                Optional<AbstractSpreadingStructurePlacement.ExclusionZone> ez =
                    (Optional<AbstractSpreadingStructurePlacement.ExclusionZone>) m.invoke(placement);
                if (ez != null && ez.isPresent()) {
                    StructureSet other = ez.get().otherSet().value();
                    if (other != null && other.placement() instanceof ConcentricRingsStructurePlacement) {
                        return true;
                    }
                }
            } catch (Throwable t) {
                if (WARNED_EXCLUSION_ZONE_REFLECT.compareAndSet(false, true)) {
                    Stratafront.LOGGER.warn(
                        "[StrataFront LOD] Failed to inspect StructurePlacement exclusionZone via reflection; skipping concentric-ring exclusion-zone check (logged once).",
                        t
                    );
                }
            }
        }
        return false;
    }

    private static EnumSet<BiomeKind> resolveAllowedBiomes(
        HolderSet<Biome> biomes, Map<BiomeKind, Holder<Biome>> biomeHolders, Holder<Biome> fallbackBiome
    ) {
        EnumSet<BiomeKind> allowed = EnumSet.noneOf(BiomeKind.class);
        if (biomes == null) {
            return allowed;
        }
        for (BiomeKind kind : BiomeKind.values()) {
            Holder<Biome> holder = biomeHolders.getOrDefault(kind, fallbackBiome);
            if (holder != null && biomes.contains(holder)) {
                allowed.add(kind);
            }
        }
        return allowed;
    }

    private static StructureKind classifyStructure(Identifier id, Structure structure) {
        String path = id.getPath().toLowerCase(Locale.ROOT);
        if (StructurePlacementRules.isVanillaStructure(id)) {
            if (path.startsWith("village_plains")) return StructureKind.VILLAGE_PLAINS;
            if (path.startsWith("village_taiga")) return StructureKind.VILLAGE_TAIGA;
            if (path.startsWith("village_snowy")) return StructureKind.VILLAGE_SNOWY;
            if (path.startsWith("village_savanna")) return StructureKind.VILLAGE_SAVANNA;
            if (path.startsWith("village_desert")) return StructureKind.VILLAGE_DESERT;
            if (path.equals("pillager_outpost")) return StructureKind.OUTPOST_TOWER;
            if (path.equals("mansion")) return StructureKind.MANSION;
            if (path.equals("desert_pyramid")) return StructureKind.DESERT_PYRAMID;
            if (path.equals("jungle_pyramid")) return StructureKind.JUNGLE_TEMPLE;
            if (path.equals("igloo")) return StructureKind.IGLOO;
            if (path.equals("swamp_hut")) return StructureKind.SWAMP_HUT;
            if (path.startsWith("ruined_portal") && !path.equals("ruined_portal_ocean")) return StructureKind.RUINED_PORTAL;
            if (path.equals("monument")) return StructureKind.MONUMENT;
            return null;
        }
        // Custom StrataFront or datapack surface structures (skip underground/exempt ones)
        if (structure.step() != GenerationStep.Decoration.SURFACE_STRUCTURES) {
            return null;
        }
        if (path.contains("mineshaft") || path.contains("stronghold") || path.contains("trial")
            || path.contains("dungeon") || path.contains("cave") || path.contains("ancient_city")
            || path.contains("shipwreck") || path.contains("ocean_ruin") || path.contains("treasure")
            || path.contains("trail_ruin") || path.contains("fossil") || path.contains("bastion")) {
            return null;
        }
        if (path.contains("village") || path.contains("town") || path.contains("hamlet")) {
            if (path.contains("desert")) return StructureKind.VILLAGE_DESERT;
            if (path.contains("savanna")) return StructureKind.VILLAGE_SAVANNA;
            if (path.contains("snow") || path.contains("ice")) return StructureKind.VILLAGE_SNOWY;
            if (path.contains("taiga") || path.contains("spruce")) return StructureKind.VILLAGE_TAIGA;
            return StructureKind.VILLAGE_PLAINS;
        }
        if (path.contains("mill") || path.contains("windmill")) return StructureKind.WINDMILL;
        if (path.contains("tower") || path.contains("lighthouse") || path.contains("outpost") || path.contains("watch")) {
            return StructureKind.OUTPOST_TOWER;
        }
        if (path.contains("castle") || path.contains("mansion") || path.contains("keep") || path.contains("fortress") || path.contains("citadel")) {
            return StructureKind.MANSION;
        }
        if (path.contains("pyramid")) return StructureKind.DESERT_PYRAMID;
        if (path.contains("temple") || path.contains("ruin") || path.contains("shrine")) return StructureKind.JUNGLE_TEMPLE;
        return StructureKind.SMALL_CABIN;
    }

    /**
     * Populates a pooled {@link TileOverlay} for a tile of size {@code width x width} columns,
     * covering world coordinates {@code [originX .. originX + width * step - 1]}.
     * Caller owns the returned pooled instance only until the next call on the same thread.
     */
    public TileOverlay decorateTile(
        int originX,
        int originZ,
        int width,
        int stepBlocks,
        byte detailLevel,
        StrataSurfaceProvider.SurfaceSample[] samples
    ) {
        int size = width * width;
        TileOverlay overlay = OVERLAY_POOL.get();
        overlay.reset(size);

        int spanBlocks = width * stepBlocks;
        int maxX = originX + spanBlocks - 1;
        int maxZ = originZ + spanBlocks - 1;

        // 1. Place surface structure proxies first so trees never sprout through roofs.
        if (detailLevel <= 2 && !this.structureSets.isEmpty()) {
            decorateStructures(originX, originZ, maxX, maxZ, width, stepBlocks, detailLevel, overlay);
        }

        // 2. Place deterministic forest & riverside willow proxies matching ForestDecorator.
        if (this.forestSampler.hasTrees()) {
            if (stepBlocks <= 2) {
                this.forestSampler.sampleTileTrees(originX, originZ, maxX, maxZ,
                    (tx, tz, groundY, log, leaves, woodOrdinal, crownShape, sizeOrdinal, variantHash, totalH, crownR, crownBot) ->
                        paintTree(
                            overlay, originX, originZ, width, stepBlocks,
                            tx, tz, groundY, log, leaves,
                            woodOrdinal, crownShape, sizeOrdinal, variantHash,
                            totalH, crownR, crownBot
                        ));
            } else {
                decorateCoarseForests(originX, originZ, width, stepBlocks, samples, overlay);
            }
        }

        return overlay;
    }

    /**
     * Populates a pooled {@link TileOverlay} with surface structure proxies and exclusion masks only
     * (without proxy trees), used when the caller places exact 3D trees at stride = 1.
     */
    public TileOverlay decorateStructuresOnly(
        int originX,
        int originZ,
        int width,
        int stepBlocks,
        byte detailLevel
    ) {
        int size = width * width;
        TileOverlay overlay = OVERLAY_POOL.get();
        overlay.reset(size);
        if (detailLevel <= 2 && !this.structureSets.isEmpty()) {
            int spanBlocks = width * stepBlocks;
            decorateStructures(originX, originZ, originX + spanBlocks - 1, originZ + spanBlocks - 1, width, stepBlocks, detailLevel, overlay);
        }
        return overlay;
    }

    /**
     * O(1) coarse canopy proxy overlay for large strides ({@code stepBlocks > 16}).
     * Invokes {@code sink} strictly when returning {@code true}.
     */
    public boolean decorateCoarseColumn(
        int cellX0,
        int cellZ0,
        int stepBlocks,
        StrataSurfaceProvider.SurfaceSample sample,
        CoarseColumnSink sink
    ) {
        return decorateCoarseColumn(cellX0, cellZ0, stepBlocks, sample, null, sink);
    }

    public boolean decorateCoarseColumn(
        int cellX0,
        int cellZ0,
        int stepBlocks,
        StrataSurfaceProvider.SurfaceSample sample,
        TerrainEngine.Column col,
        CoarseColumnSink sink
    ) {
        if (!this.forestSampler.hasTrees() || sample == null || sample.hasLiquid()) {
            return false;
        }
        int half = stepBlocks >> 1;
        return computeCoarseColumn(cellX0 + half, cellZ0 + half, stepBlocks, sample, col, sink);
    }

    private void decorateStructures(
        int originX, int originZ, int maxX, int maxZ, int width, int stepBlocks, byte detailLevel, TileOverlay overlay
    ) {
        int padBlocks = 28;
        int minCx = Math.floorDiv(originX - padBlocks, 16);
        int maxCx = Math.floorDiv(maxX + padBlocks, 16);
        int minCz = Math.floorDiv(originZ - padBlocks, 16);
        int maxCz = Math.floorDiv(maxZ + padBlocks, 16);

        WorldgenRandom rng = new WorldgenRandom(new LegacyRandomSource(0L));
        long structureSeed = this.structureState.getLevelSeed();

        for (SurfaceSetEntry entry : this.structureSets) {
            if (detailLevel > entry.maxDetail) {
                continue;
            }
            for (int cz = minCz; cz <= maxCz; cz++) {
                for (int cx = minCx; cx <= maxCx; cx++) {
                    if (!entry.placement.isStructureChunk(this.structureState, cx, cz)) {
                        continue;
                    }
                    int bx = (cx << 4) + 8;
                    int bz = (cz << 4) + 8;
                    TerrainEngine.Column col = this.terrain.sample(bx, bz);
                    BiomeKind surfaceBiome = this.terrain.surfaceBiome(bx, bz, col);

                    StructureCandidate picked = pickCandidate(entry.candidates, surfaceBiome, rng, structureSeed, cx, cz);
                    if (picked == null || detailLevel > picked.kind.maxDetail) {
                        continue;
                    }
                    if (!fitsProxySite(picked, bx, bz, col)) {
                        continue;
                    }
                    long siteHash = mix64(this.seed ^ (cx * 341873128712L) ^ (cz * 132897987541L) ^ picked.id.getPath().hashCode());
                    paintStructure(overlay, originX, originZ, width, stepBlocks, bx, bz, col.height(), picked.kind, siteHash);
                    if (bx >= originX && bx <= maxX && bz >= originZ && bz <= maxZ) {
                        overlay.structuresPlaced++;
                    }
                }
            }
        }
    }

    private static StructureCandidate pickCandidate(
        List<StructureCandidate> candidates, BiomeKind surfaceBiome, WorldgenRandom rng, long seed, int cx, int cz
    ) {
        if (surfaceBiome == null) {
            return null;
        }
        if (candidates.size() == 1) {
            StructureCandidate only = candidates.get(0);
            return only.allowedBiomes.contains(surfaceBiome) ? only : null;
        }
        int totalWeight = 0;
        for (int i = 0; i < candidates.size(); i++) {
            StructureCandidate c = candidates.get(i);
            if (c.allowedBiomes.contains(surfaceBiome)) {
                totalWeight += Math.max(1, c.weight);
            }
        }
        if (totalWeight <= 0) {
            return null;
        }
        rng.setLargeFeatureSeed(seed, cx, cz);
        int roll = rng.nextInt(totalWeight);
        for (int i = 0; i < candidates.size(); i++) {
            StructureCandidate c = candidates.get(i);
            if (c.allowedBiomes.contains(surfaceBiome)) {
                roll -= Math.max(1, c.weight);
                if (roll < 0) {
                    return c;
                }
            }
        }
        return null;
    }

    private boolean overlapsV4SpecialFeature(int x, int z, TerrainEngine.Column col) {
        return this.terrain.wonderAt(x, z).present()
            || this.terrain.yellowstoneAt(x, z, col).present()
            || this.terrain.saltDesertLakeAt(x, z, col).present();
    }

    private boolean fitsProxySite(StructureCandidate candidate, int bx, int bz, TerrainEngine.Column center) {
        if (candidate.kind == StructureKind.MONUMENT) {
            return center.seaWater() && center.waterLevel() > center.height() && center.waterLevel() - center.height() >= 18;
        }
        boolean v4 = this.terrain.settings().isV4OrLater();
        if (v4 && overlapsV4SpecialFeature(bx, bz, center)) {
            return false;
        }
        if (candidate.kind == StructureKind.SWAMP_HUT) {
            if (center.seaWater() || center.river() || center.lake()) {
                return false;
            }
            int depth = center.waterLevel() > center.height() ? center.waterLevel() - center.height() : 0;
            if (depth > 2 || center.slope() > 0.35 || center.height() > 74) {
                return false;
            }
            int minH = center.height();
            int maxH = center.height();
            int[][] probes = {{6, 0}, {-6, 0}, {0, 6}, {0, -6}};
            for (int[] off : probes) {
                int px = bx + off[0];
                int pz = bz + off[1];
                TerrainEngine.Column n = this.terrain.sample(px, pz);
                if (n.seaWater() || n.river() || (v4 && overlapsV4SpecialFeature(px, pz, n))) {
                    return false;
                }
                int nd = n.waterLevel() > n.height() ? n.waterLevel() - n.height() : 0;
                if (nd > 3) {
                    return false;
                }
                if (n.height() < minH) minH = n.height();
                if (n.height() > maxH) maxH = n.height();
            }
            return (maxH - minH) <= 6;
        }
        if (center.waterLevel() > center.height() || center.river() || center.lake()) {
            return false;
        }
        // Reject steep incised river/lake contact slopes where StrataGenerator's per-piece check prunes starts.
        if (!candidate.kind.isVillage() && candidate.kind != StructureKind.RUINED_PORTAL
            && (center.riverInfluence() > 0.35 || center.lakeInfluence() > 0.40)) {
            return false;
        }
        StructurePlacementRules.SurfaceLimits limits = StructurePlacementRules.surfaceLimits(candidate.id);
        double maxSlope = candidate.kind.isVillage() ? 0.50
            : (candidate.kind == StructureKind.OUTPOST_TOWER ? 0.45 : limits.maxSlope());
        if (center.slope() > maxSlope) {
            return false;
        }
        int r = switch (candidate.kind) {
            case MANSION -> 14;
            case VILLAGE_PLAINS, VILLAGE_TAIGA, VILLAGE_SNOWY, VILLAGE_SAVANNA, VILLAGE_DESERT -> 14;
            case OUTPOST_TOWER, WINDMILL, DESERT_PYRAMID -> 10;
            case JUNGLE_TEMPLE -> 8;
            default -> 6;
        };
        int minH = center.height();
        int maxH = center.height();
        int wetHits = 0;
        int[][] probes = {{r, 0}, {-r, 0}, {0, r}, {0, -r}, {r, r}, {-r, r}, {r, -r}, {-r, -r}};
        for (int[] off : probes) {
            int px = bx + off[0];
            int pz = bz + off[1];
            TerrainEngine.Column n = this.terrain.sample(px, pz);
            if (v4 && overlapsV4SpecialFeature(px, pz, n)) {
                return false;
            }
            if (n.waterLevel() > n.height()) {
                wetHits++;
            }
            if (n.height() < minH) minH = n.height();
            if (n.height() > maxH) maxH = n.height();
        }
        int maxRelief = candidate.kind.isVillage() ? 14
            : (candidate.kind == StructureKind.OUTPOST_TOWER ? 8 : limits.maxRelief());
        return (maxH - minH) <= maxRelief && wetHits <= (candidate.kind.isVillage() ? 2 : 0);
    }

    private void paintStructure(
        TileOverlay ov, int ox, int oz, int width, int step, int cx, int cz, int baseY, StructureKind kind, long hash
    ) {
        switch (kind) {
            case VILLAGE_PLAINS -> paintVillage(ov, ox, oz, width, step, cx, cz, baseY, COBBLESTONE, OAK_PLANKS, OAK_LOG, hash);
            case VILLAGE_TAIGA -> paintVillage(ov, ox, oz, width, step, cx, cz, baseY, SPRUCE_LOG, SPRUCE_PLANKS, SPRUCE_PLANKS, hash);
            case VILLAGE_SNOWY -> paintVillage(ov, ox, oz, width, step, cx, cz, baseY, SNOW_BLOCK, SPRUCE_PLANKS, SPRUCE_LOG, hash);
            case VILLAGE_SAVANNA -> paintVillage(ov, ox, oz, width, step, cx, cz, baseY, ACACIA_PLANKS, TERRACOTTA, ACACIA_PLANKS, hash);
            case VILLAGE_DESERT -> paintVillage(ov, ox, oz, width, step, cx, cz, baseY, SANDSTONE, CUT_SANDSTONE, SANDSTONE, hash);
            case OUTPOST_TOWER -> {
                paintGabledBox(ov, ox, oz, width, step, cx, cz, baseY, 3, 3, 13, 3, COBBLESTONE, DARK_OAK_PLANKS, false);
                markStructureExclusion(ov, ox, oz, width, step, cx, cz, 8);
            }
            case WINDMILL -> {
                paintGabledBox(ov, ox, oz, width, step, cx, cz, baseY, 3, 3, 15, 3, STONE_BRICKS, DARK_OAK_PLANKS, false);
                // Sails bar on one face
                paintColumnBox(ov, ox, oz, width, step, cx - 7, cz + 4, cx + 7, cz + 4, baseY + 12, baseY + 15, CALCITE, false);
                paintColumnBox(ov, ox, oz, width, step, cx - 1, cz + 4, cx + 1, cz + 4, baseY + 7, baseY + 21, CALCITE, false);
                markStructureExclusion(ov, ox, oz, width, step, cx, cz, 9);
            }
            case MANSION -> {
                paintGabledBox(ov, ox, oz, width, step, cx, cz, baseY, 11, 13, 12, 4, DARK_OAK_PLANKS, DARK_OAK_LOG, false);
                markStructureExclusion(ov, ox, oz, width, step, cx, cz, 18);
            }
            case DESERT_PYRAMID -> {
                for (int layer = 0; layer < 9; layer++) {
                    int r = 8 - layer;
                    paintColumnBox(ov, ox, oz, width, step, cx - r, cz - r, cx + r, cz + r, baseY + 1 + layer, baseY + 2 + layer, SANDSTONE, true);
                }
                paintColumnBox(ov, ox, oz, width, step, cx - 8, cz + 5, cx - 6, cz + 8, baseY + 1, baseY + 10, CUT_SANDSTONE, true);
                paintColumnBox(ov, ox, oz, width, step, cx + 6, cz + 5, cx + 8, cz + 8, baseY + 1, baseY + 10, CUT_SANDSTONE, true);
                markStructureExclusion(ov, ox, oz, width, step, cx, cz, 12);
            }
            case JUNGLE_TEMPLE -> {
                paintGabledBox(ov, ox, oz, width, step, cx, cz, baseY, 5, 6, 7, 2, MOSSY_COBBLE, STONE_BRICKS, false);
                markStructureExclusion(ov, ox, oz, width, step, cx, cz, 9);
            }
            case IGLOO -> {
                paintGabledBox(ov, ox, oz, width, step, cx, cz, baseY, 3, 3, 2, 2, SNOW_BLOCK, SNOW_BLOCK, false);
                markStructureExclusion(ov, ox, oz, width, step, cx, cz, 6);
            }
            case SWAMP_HUT -> {
                paintGabledBox(ov, ox, oz, width, step, cx, cz, baseY, 2, 3, 4, 2, SPRUCE_PLANKS, SPRUCE_LOG, false);
                markStructureExclusion(ov, ox, oz, width, step, cx, cz, 5);
            }
            case SMALL_CABIN -> {
                paintGabledBox(ov, ox, oz, width, step, cx, cz, baseY, 3, 3, 4, 2, OAK_PLANKS, SPRUCE_PLANKS, false);
                markStructureExclusion(ov, ox, oz, width, step, cx, cz, 6);
            }
            case RUINED_PORTAL -> {
                paintColumnBox(ov, ox, oz, width, step, cx - 2, cz, cx - 2, cz, baseY + 1, baseY + 6, OBSIDIAN, false);
                paintColumnBox(ov, ox, oz, width, step, cx + 1, cz, cx + 1, cz, baseY + 1, baseY + 6, OBSIDIAN, false);
                paintColumnBox(ov, ox, oz, width, step, cx - 1, cz, cx, cz, baseY + 5, baseY + 6, OBSIDIAN, false);
                markStructureExclusion(ov, ox, oz, width, step, cx, cz, 5);
            }
            case MONUMENT -> {
                for (int layer = 0; layer < 8; layer++) {
                    int r = 17 - layer * 2;
                    BlockState mat = (layer & 1) == 0 ? PRISMARINE : PRISMARINE_BRICKS;
                    paintColumnBox(ov, ox, oz, width, step, cx - r, cz - r, cx + r, cz + r, baseY + 1 + layer * 2, baseY + 3 + layer * 2, mat, true);
                }
            }
        }
    }

    private void paintVillage(
        TileOverlay ov, int ox, int oz, int width, int step, int cx, int cz, int centerY,
        BlockState wall, BlockState roof, BlockState accent, long hash
    ) {
        paintGabledBox(ov, ox, oz, width, step, cx, cz, centerY, 3, 3, 6, 3, wall, accent, false);
        markStructureExclusion(ov, ox, oz, width, step, cx, cz, 26);

        int count = 4 + (int) Long.remainderUnsigned(hash, 3L);
        double baseAngle = ((hash >>> 8) & 0xFFL) * (Math.PI * 2.0 / 256.0);
        for (int i = 0; i < count; i++) {
            long h = mix64(hash + (i + 1) * 0x9E3779B97F4A7C15L);
            double angle = baseAngle + i * (Math.PI * 2.0 / count) + (((h & 0xFFL) / 255.0) - 0.5) * 0.45;
            double dist = 12.0 + ((h >>> 8) & 0x7L) * 1.8;
            int hx = cx + (int) Math.round(Math.cos(angle) * dist);
            int hz = cz + (int) Math.round(Math.sin(angle) * dist);
            TerrainEngine.Column hc = this.terrain.sample(hx, hz);
            if (hc.waterLevel() > hc.height() || hc.slope() > 0.58 || Math.abs(hc.height() - centerY) > 12
                || (this.terrain.settings().isV4OrLater() && overlapsV4SpecialFeature(hx, hz, hc))) {
                continue;
            }
            int rx = 2 + (int) ((h >>> 16) & 1L);
            int rz = 2 + (int) ((h >>> 17) & 1L);
            int wallH = 3 + (int) ((h >>> 18) & 1L);
            int roofH = (i == 0) ? 4 : 2;
            paintGabledBox(ov, ox, oz, width, step, hx, hz, hc.height(), rx, rz, wallH, roofH, wall, roof, (h & 1L) != 0L);
        }
    }

    private static void paintGabledBox(
        TileOverlay ov, int ox, int oz, int width, int step, int cx, int cz, int groundY,
        int rx, int rz, int wallH, int roofH, BlockState wall, BlockState roof, boolean ridgeAlongX
    ) {
        int x0 = cx - rx;
        int x1 = cx + rx;
        int z0 = cz - rz;
        int z1 = cz + rz;
        int lx0 = Math.max(0, Math.floorDiv(x0 - ox, step));
        int lx1 = Math.min(width - 1, Math.floorDiv(x1 - ox, step));
        int lz0 = Math.max(0, Math.floorDiv(z0 - oz, step));
        int lz1 = Math.min(width - 1, Math.floorDiv(z1 - oz, step));
        int wallBot = groundY - 8; // foundation plinth prevents floating edges on slopes
        int wallTop = groundY + 1 + wallH;
        for (int lz = lz0; lz <= lz1; lz++) {
            int wz = oz + lz * step + (step >> 1);
            int dz = Math.abs(wz - cz);
            for (int lx = lx0; lx <= lx1; lx++) {
                int wx = ox + lx * step + (step >> 1);
                int dx = Math.abs(wx - cx);
                double frac = ridgeAlongX
                    ? (rz > 0 ? (double) dz / rz : 0.0)
                    : (rx > 0 ? (double) dx / rx : 0.0);
                int rTop = wallTop + Math.max(1, (int) Math.round(roofH * (1.0 - frac * 0.85)));
                int idx = lz * width + lx;
                ov.structMask[idx] = true;
                ov.putLower(idx, wallBot, wallTop, wall);
                ov.putUpper(idx, wallTop, rTop, roof);
            }
        }
    }

    private static void paintColumnBox(
        TileOverlay ov, int ox, int oz, int width, int step, int x0, int z0, int x1, int z1,
        int botY, int topY, BlockState block, boolean mergeUp
    ) {
        int lx0 = Math.max(0, Math.floorDiv(x0 - ox, step));
        int lx1 = Math.min(width - 1, Math.floorDiv(x1 - ox, step));
        int lz0 = Math.max(0, Math.floorDiv(z0 - oz, step));
        int lz1 = Math.min(width - 1, Math.floorDiv(z1 - oz, step));
        for (int lz = lz0; lz <= lz1; lz++) {
            for (int lx = lx0; lx <= lx1; lx++) {
                int idx = lz * width + lx;
                ov.structMask[idx] = true;
                if (mergeUp) {
                    ov.putUpper(idx, botY, topY, block);
                } else {
                    ov.putLower(idx, botY, topY, block);
                }
            }
        }
    }

    private static void markStructureExclusion(TileOverlay ov, int ox, int oz, int width, int step, int cx, int cz, int radius) {
        int lx0 = Math.max(0, Math.floorDiv(cx - radius - ox, step));
        int lx1 = Math.min(width - 1, Math.floorDiv(cx + radius - ox, step));
        int lz0 = Math.max(0, Math.floorDiv(cz - radius - oz, step));
        int lz1 = Math.min(width - 1, Math.floorDiv(cz + radius - oz, step));
        for (int lz = lz0; lz <= lz1; lz++) {
            int row = lz * width;
            for (int lx = lx0; lx <= lx1; lx++) {
                ov.structMask[row + lx] = true;
            }
        }
    }

    /**
     * Paints a single species-distinct organic tree proxy into {@code ov}.
     * Uses coherent per-tree angular lobes rather than white-noise jitter, anchors apexes on the
     * center cell at {@code step >= 2}, and restricts 2x2 trunks strictly to {@code step == 1}.
     */
    public void paintTree(
        TileOverlay ov, int ox, int oz, int width, int step,
        int tx, int tz, int groundY, BlockState log, BlockState leaves,
        int woodOrdinal, int crownShape, int sizeOrdinal, long variantHash,
        int totalH, int crownR, int crownBotOffset
    ) {
        int centerLx = Math.floorDiv(tx - ox, step);
        int centerLz = Math.floorDiv(tz - oz, step);
        if (centerLx >= 0 && centerLx < width && centerLz >= 0 && centerLz < width) {
            if (ov.structMask[centerLz * width + centerLx]) {
                return;
            }
        }

        int pad = switch (crownShape) {
            case SHAPE_UMBRELLA, SHAPE_EMERGENT -> 3;
            case SHAPE_WILLOW, SHAPE_BLOSSOM -> 2;
            default -> 1;
        };
        int reach = Math.max(crownR, 2) + pad;
        int lx0 = Math.max(0, Math.floorDiv(tx - reach - ox, step));
        int lx1 = Math.min(width - 1, Math.floorDiv(tx + reach - ox, step));
        int lz0 = Math.max(0, Math.floorDiv(tz - reach - oz, step));
        int lz1 = Math.min(width - 1, Math.floorDiv(tz + reach - oz, step));
        if (lx0 > lx1 || lz0 > lz1) {
            return;
        }

        int baseY = groundY + 1;
        int crownH = Math.max(2, totalH - crownBotOffset);
        double invR = 1.0 / Math.max(1.0, crownR);

        long treeHash = mix64(this.seed ^ variantHash ^ (tx * 0x9E3779B97F4A7C15L) ^ (tz * 0xBF58476D1CE4E5B9L));
        double phase = ((treeHash & 0xFFFFL) / 65536.0) * (Math.PI * 2.0);
        double phase2 = (((treeHash >>> 16) & 0xFFFFL) / 65536.0) * (Math.PI * 2.0);
        double leanAngle = phase + GOLDEN_ANGLE;
        double leanCos = Math.cos(leanAngle);
        double leanSin = Math.sin(leanAngle);
        int lobes = 3 + (int) Long.remainderUnsigned(treeHash >>> 32, 3L); // 3..5 coherent lobes

        // Strictly 2x2 blocks at step=1 only; step>=2 ALWAYS uses a 1-cell trunk.
        boolean thickTrunk = (step == 1) && (
            (crownShape == SHAPE_EMERGENT && totalH >= 20)
                || (woodOrdinal == WOOD_DARK_OAK && totalH >= 12)
                || (sizeOrdinal >= SIZE_LARGE && (crownShape == SHAPE_ROUND || crownShape == SHAPE_CONIFER) && totalH >= 16)
        );

        int cellCenterX = ox + centerLx * step + (step >> 1);
        int cellCenterZ = oz + centerLz * step + (step >> 1);
        boolean isAncientPine = (crownShape == SHAPE_CONIFER && woodOrdinal == WOOD_SPRUCE && crownBotOffset * 10 >= totalH * 4);
        boolean isLarch = (crownShape == SHAPE_CONIFER && woodOrdinal == WOOD_LARCH);
        int spireBonus = 3 + (int) ((treeHash >>> 40) & 1L); // +3..4 blocks for poplar candle tip
        int acaciaDrop = 2 + (int) Long.remainderUnsigned(treeHash >>> 38, 3L); // 2..4 blocks
        int willowCurtains = 5 + (int) ((treeHash >>> 36) & 3L); // 5..8 strands

        boolean touched = false;
        for (int lz = lz0; lz <= lz1; lz++) {
            int wz = oz + lz * step + (step >> 1);
            int dz = wz - tz;
            double cdz = (step >= 2) ? (wz - cellCenterZ) : dz;
            for (int lx = lx0; lx <= lx1; lx++) {
                int idx = lz * width + lx;
                if (ov.structMask[idx]) {
                    continue;
                }
                int wx = ox + lx * step + (step >> 1);
                int dx = wx - tx;
                double cdx = (step >= 2) ? (wx - cellCenterX) : dx;
                double cDistBlocks = Math.hypot(cdx, cdz);
                double rawDist = cDistBlocks * invR;
                double theta = Math.atan2(cdz, cdx);
                boolean isCenter = (lx == centerLx && lz == centerLz);

                boolean hasLeaves = false;
                int cBot = 0;
                int cTop = 0;

                if (crownShape == SHAPE_CONIFER) {
                    double radScale = isAncientPine ? 0.72 : (isLarch ? 1.05 : (step >= 2 ? 0.90 : 0.96));
                    double scallop = isCenter ? 0.0
                        : (0.14 * Math.cos(lobes * theta + phase) + 0.07 * Math.cos((lobes + 2) * theta + phase2));
                    double d = rawDist / radScale;
                    double effD = isCenter ? 0.0 : d - scallop * Math.min(1.0, d * 1.4);
                    if (effD <= 1.0) {
                        double frac = isCenter ? 1.0 : Math.max(0.0, 1.0 - effD);
                        if (isAncientPine) {
                            // Tall bare trunk + narrow sharp peak
                            int droop = isCenter ? 0 : (int) Math.round(Math.min(1.0, d) * 1.0);
                            cBot = Math.max(baseY + crownBotOffset - 1, baseY + crownBotOffset - droop);
                            cTop = isCenter ? (baseY + totalH)
                                : (baseY + crownBotOffset + Math.max(1, (int) Math.round(crownH * Math.pow(frac, 1.45))));
                            hasLeaves = cTop > cBot;
                        } else if (isLarch) {
                            double shelfWave = Math.cos(frac * Math.PI * 4.0 + phase2 * 0.2);
                            if (step >= 2 || isCenter || d <= 0.35 || shelfWave >= -0.25) {
                                double profile = Math.pow(frac, 1.38);
                                int droop = isCenter ? 0 : (int) Math.round(Math.min(1.0, d) * 1.4);
                                cTop = isCenter ? (baseY + totalH)
                                    : (baseY + crownBotOffset + Math.max(1, (int) Math.round(crownH * profile)));
                                cBot = Math.max(baseY + 1, Math.min(cTop - 1,
                                    baseY + crownBotOffset + (int) Math.round(crownH * profile * 0.42) - droop));
                                hasLeaves = cTop > cBot;
                            }
                        } else {
                            // Multi-tier scalloped spruce skirts drooping slightly downward
                            double tierWave = Math.sin(frac * Math.PI * 3.5);
                            double tierBoost = (!isCenter && d > 0.25) ? 0.10 * tierWave : 0.0;
                            double profile = Math.clamp(Math.pow(frac, 1.45) + tierBoost * frac, 0.0, 1.0);
                            if (step >= 2 && !isCenter) {
                                profile *= 0.85;
                            }
                            int droop = isCenter ? 0
                                : (int) Math.round(Math.min(1.0, d) * 2.2 + 0.6 * Math.max(0.0, Math.cos(lobes * theta + phase)));
                            cBot = Math.max(baseY + 1, baseY + crownBotOffset - droop);
                            cTop = isCenter ? (baseY + totalH)
                                : (baseY + crownBotOffset + Math.max(1, (int) Math.round(crownH * profile)));
                            hasLeaves = cTop > cBot;
                        }
                    }
                } else if (crownShape == SHAPE_COLUMN) {
                    if (woodOrdinal == WOOD_POPLAR) {
                        // Very narrow tall candle spire (~0.32-0.38H base, sharp center peak +3..4)
                        double radScale = (step >= 2) ? 0.44 : 0.48;
                        int pLobes = 2 + (int) (treeHash & 1L);
                        double scallop = isCenter ? 0.0 : 0.11 * Math.cos(pLobes * theta + phase);
                        double d = rawDist / radScale;
                        double effD = isCenter ? 0.0 : d - scallop * Math.min(1.0, d);
                        if (effD <= 1.0) {
                            int pBot = Math.max(baseY + 2, Math.min(baseY + crownBotOffset, baseY + (int) Math.round(totalH * 0.36)));
                            int pH = Math.max(3, (baseY + totalH) - pBot);
                            double frac = isCenter ? 1.0 : Math.pow(Math.max(0.0, 1.0 - effD), 1.35);
                            int tip = isCenter ? spireBonus : (int) Math.round(spireBonus * Math.pow(frac, 2.2));
                            cBot = pBot + (int) Math.round((1.0 - frac) * pH * 0.22);
                            cTop = pBot + Math.max(2, (int) Math.round(pH * (0.35 + 0.65 * frac))) + tip;
                            hasLeaves = cTop > cBot;
                        }
                    } else {
                        // Birch: slender tall spindle (~0.48-0.52H base), keeps white trunk visible
                        double radScale = (step >= 2) ? 0.52 : 0.62;
                        int bLobes = 3 + (int) (treeHash & 1L);
                        double scallop = isCenter ? 0.0 : 0.14 * Math.cos(bLobes * theta + phase);
                        double d = rawDist / radScale;
                        double effD = isCenter ? 0.0 : d - scallop * Math.min(1.0, d);
                        if (effD <= 1.0) {
                            int spBot = Math.max(baseY + crownBotOffset, baseY + (int) Math.round(totalH * 0.48));
                            spBot = Math.min(spBot, baseY + Math.max(2, totalH - 2));
                            int spH = Math.max(2, (baseY + totalH) - spBot);
                            double frac = isCenter ? 1.0 : Math.pow(Math.max(0.0, 1.0 - effD * effD), 0.75);
                            cBot = spBot + (int) Math.round((1.0 - frac) * spH * 0.32);
                            cTop = isCenter ? (baseY + totalH)
                                : (spBot + Math.max(1, (int) Math.round(spH * (0.28 + 0.72 * frac))));
                            hasLeaves = cTop > cBot;
                        }
                    }
                } else if (crownShape == SHAPE_UMBRELLA) {
                    // Acacia: lean-shifted flat cap (1-2 blocks thick) + smaller secondary cap 2-4 blocks lower
                    double leanAmt = Math.min(2.2, Math.max(1.0, crownR * 0.36));
                    double u1x = cdx - leanCos * leanAmt;
                    double u1z = cdz - leanSin * leanAmt;
                    double d1 = Math.hypot(u1x, u1z) / Math.max(1.8, crownR * 0.92);
                    double t1 = Math.atan2(u1z, u1x);
                    double eff1 = d1 - 0.12 * Math.cos(3.0 * t1 + phase) * Math.min(1.0, d1);
                    if (eff1 <= 1.0) {
                        int thick = eff1 < 0.55 ? 2 : 1;
                        cTop = baseY + totalH;
                        cBot = Math.max(baseY + 2, cTop - thick);
                        hasLeaves = cTop > cBot;
                    } else {
                        double sAmt = Math.min(2.5, Math.max(1.2, crownR * 0.45));
                        double u2x = cdx + leanCos * sAmt;
                        double u2z = cdz + leanSin * sAmt;
                        double d2 = Math.hypot(u2x, u2z) / Math.max(1.5, crownR * 0.58);
                        if (d2 <= 1.0) {
                            int thick = d2 < 0.50 ? 2 : 1;
                            cTop = Math.max(baseY + 3, baseY + totalH - acaciaDrop);
                            cBot = Math.max(baseY + 2, cTop - thick);
                            hasLeaves = cTop > cBot;
                        }
                    }
                } else if (crownShape == SHAPE_EMERGENT) {
                    // Jungle: high wide multi-lobed emergent umbrella (~0.58-0.68H) + 1-2 lower side sub-crowns
                    int jBot = Math.max(baseY + crownBotOffset, baseY + (int) Math.round(totalH * 0.62));
                    jBot = Math.min(jBot, baseY + Math.max(3, totalH - 2));
                    int jH = Math.max(2, (baseY + totalH) - jBot);
                    int jLobes = 4 + (int) (treeHash & 1L);
                    double scallop = isCenter ? 0.0
                        : (0.16 * Math.cos(jLobes * theta + phase) + 0.08 * Math.cos((jLobes + 2) * theta + phase2));
                    double effD = isCenter ? 0.0 : rawDist - scallop * Math.min(1.0, rawDist * 1.2);
                    if (effD <= 1.0) {
                        double frac = isCenter ? 1.0 : Math.pow(Math.max(0.0, 1.0 - effD * effD), 0.48);
                        cBot = jBot + (int) Math.round((1.0 - frac) * jH * 0.22);
                        cTop = jBot + Math.max(2, (int) Math.round(jH * (0.48 + 0.52 * frac)));
                        hasLeaves = cTop > cBot;
                    }
                    // Lower side sub-crown 1
                    double s1Dist = crownR * 0.62;
                    double s1Rad = Math.max(2.0, crownR * 0.48);
                    double dSub1 = Math.hypot(cdx - leanCos * s1Dist, cdz - leanSin * s1Dist) / s1Rad;
                    if (dSub1 <= 1.0) {
                        double f1 = Math.sqrt(Math.max(0.0, 1.0 - dSub1 * dSub1));
                        int st1 = jBot + 1;
                        int sb1 = Math.max(baseY + 3, st1 - Math.max(2, (int) Math.round((jH * 0.55 + 1.0) * (0.55 + 0.45 * f1))));
                        if (st1 > sb1) {
                            ov.putUpper(idx, sb1, st1, leaves);
                            touched = true;
                        }
                    }
                    // Optional lower side sub-crown 2 on tall emergents
                    if (totalH >= 15) {
                        double a2 = leanAngle + GOLDEN_ANGLE;
                        double s2Dist = crownR * 0.55;
                        double s2Rad = Math.max(1.8, crownR * 0.42);
                        double dSub2 = Math.hypot(cdx - Math.cos(a2) * s2Dist, cdz - Math.sin(a2) * s2Dist) / s2Rad;
                        if (dSub2 <= 1.0) {
                            double f2 = Math.sqrt(Math.max(0.0, 1.0 - dSub2 * dSub2));
                            int st2 = jBot + 2;
                            int sb2 = Math.max(baseY + 3, st2 - Math.max(2, (int) Math.round((jH * 0.50 + 1.0) * (0.55 + 0.45 * f2))));
                            if (st2 > sb2) {
                                ov.putUpper(idx, sb2, st2, leaves);
                                touched = true;
                            }
                        }
                    }
                } else if (crownShape == SHAPE_WILLOW) {
                    // Lean-offset dome with coherent hanging curtain strands (sin(k*theta + phase) > 0.25)
                    double leanAmt = (step == 1) ? Math.min(1.8, crownR * 0.28) : 0.0;
                    double wdx = cdx - leanCos * leanAmt;
                    double wdz = cdz - leanSin * leanAmt;
                    double wd = Math.hypot(wdx, wdz) * invR;
                    double wTheta = Math.atan2(wdz, wdx);
                    double scallop = 0.14 * Math.cos(lobes * wTheta + phase);
                    double effD = (isCenter && leanAmt == 0.0) ? 0.0 : wd - scallop * Math.min(1.0, wd);
                    if (effD <= 1.0) {
                        double clamped = Math.max(0.0, effD);
                        double frac = Math.sqrt(Math.max(0.0, 1.0 - clamped * clamped));
                        double strand = Math.sin(willowCurtains * wTheta + phase2);
                        int drape = (wd > 0.50 && strand > 0.25)
                            ? Math.max(1, (int) Math.round(1.5 + 3.5 * (strand - 0.25) * Math.min(1.0, (wd - 0.40) * 1.8)))
                            : 0;
                        cBot = Math.max(baseY + 1, baseY + crownBotOffset - drape);
                        cTop = baseY + crownBotOffset + Math.max(2, (int) Math.round(crownH * (0.38 + 0.62 * frac)));
                        hasLeaves = cTop > cBot;
                    }
                } else if (crownShape == SHAPE_BLOSSOM) {
                    // Cherry: wide flat layered cloud disks (thickness 2.5..4.5), offset asymmetric profile
                    double shift = (step == 1) ? Math.min(1.6, crownR * 0.26) : 0.0;
                    double bdx = cdx - leanCos * shift;
                    double bdz = cdz - leanSin * shift;
                    double dMain = Math.hypot(bdx, bdz) * invR;
                    double bTheta = Math.atan2(bdz, bdx);
                    double scallop = 0.19 * Math.cos(lobes * bTheta + phase);
                    double effMain = (isCenter && shift == 0.0) ? 0.0 : (dMain / 1.08) - scallop * Math.min(1.0, dMain);
                    int chTop = baseY + totalH;
                    if (effMain <= 1.0) {
                        double clamped = Math.max(0.0, effMain);
                        double f = Math.sqrt(Math.max(0.0, 1.0 - clamped * clamped));
                        int thick = Math.max(2, (int) Math.round(2.5 + 2.0 * f));
                        cTop = chTop - (int) Math.round((1.0 - f) * 1.2);
                        cBot = Math.max(baseY + 2, cTop - thick);
                        hasLeaves = cTop > cBot;
                    }
                    // Secondary offset cloud disk lowered by 2 blocks
                    double s2Amt = Math.min(2.0, crownR * 0.42);
                    double dSub = Math.hypot(cdx + leanCos * s2Amt, cdz + leanSin * s2Amt) / Math.max(1.8, crownR * 0.72);
                    if (dSub <= 1.0) {
                        double f2 = Math.sqrt(Math.max(0.0, 1.0 - dSub * dSub));
                        int subTop = Math.max(baseY + 4, chTop - 2);
                        int subThick = Math.max(2, (int) Math.round(2.5 + 1.2 * f2));
                        int subBot = Math.max(baseY + 2, subTop - subThick);
                        if (subTop > subBot) {
                            ov.putUpper(idx, subBot, subTop, leaves);
                            touched = true;
                        }
                    }
                } else if (crownShape == SHAPE_MANGROVE) {
                    // Mangrove: flat low umbrella + MANGROVE_ROOTS prop cluster around center
                    int mBot = Math.max(baseY + 2, Math.min(baseY + crownBotOffset, baseY + (int) Math.round(totalH * 0.42)));
                    int mH = Math.max(2, (baseY + totalH) - mBot);
                    double scallop = isCenter ? 0.0 : 0.16 * Math.cos(lobes * theta + phase);
                    double effD = isCenter ? 0.0 : rawDist - scallop * Math.min(1.0, rawDist);
                    if (effD <= 1.0) {
                        double frac = isCenter ? 1.0 : Math.pow(Math.max(0.0, 1.0 - effD * effD), 0.45);
                        cBot = mBot + (int) Math.round((1.0 - frac) * 1.2);
                        cTop = mBot + Math.max(2, (int) Math.round(mH * (0.52 + 0.48 * frac)));
                        hasLeaves = cTop > cBot;
                    }
                    double rootReach = (step == 1) ? 2.25 : 2.15;
                    if (!isCenter && cDistBlocks <= rootReach) {
                        int rootTop = Math.max(baseY + 1, mBot - (int) Math.round(cDistBlocks * 0.55));
                        if (rootTop > baseY) {
                            ov.putLower(idx, baseY, rootTop, MANGROVE_ROOTS);
                            touched = true;
                        }
                    }
                } else {
                    // SHAPE_ROUND split by wood species
                    if (woodOrdinal == WOOD_DARK_OAK) {
                        // Wider mushroom crown with heavy even base
                        double scallop = isCenter ? 0.0
                            : (0.13 * Math.cos(lobes * theta + phase) + 0.06 * Math.cos((lobes - 1) * theta + phase2));
                        double d = rawDist / 1.12;
                        double effD = isCenter ? 0.0 : d - scallop * Math.min(1.0, d);
                        if (effD <= 1.0) {
                            double frac = isCenter ? 1.0 : Math.pow(Math.max(0.0, 1.0 - effD * effD), 0.42);
                            cBot = baseY + crownBotOffset;
                            cTop = baseY + crownBotOffset + Math.max(2, (int) Math.round(crownH * (0.58 + 0.42 * frac)));
                            hasLeaves = cTop > cBot;
                        }
                    } else if (woodOrdinal == WOOD_PALE_OAK) {
                        // Taller narrow pillows with wispy hanging fringe
                        int pLobes = 2 + (int) Long.remainderUnsigned(treeHash >>> 32, 3L);
                        double scallop = isCenter ? 0.0 : 0.16 * Math.cos(pLobes * theta + phase);
                        double d = rawDist / 0.80;
                        double effD = isCenter ? 0.0 : d - scallop * Math.min(1.0, d);
                        if (effD <= 1.0) {
                            double frac = isCenter ? 1.0 : Math.pow(Math.max(0.0, 1.0 - effD * effD), 0.68);
                            double fringeWave = Math.sin((pLobes + 3) * theta + phase2);
                            int fringe = (!isCenter && d > 0.55 && fringeWave > 0.30)
                                ? (1 + (int) Math.round(2.5 * (fringeWave - 0.30)))
                                : 0;
                            cBot = Math.max(baseY + 2, baseY + crownBotOffset + (int) Math.round((1.0 - frac) * crownH * 0.18) - fringe);
                            cTop = baseY + crownBotOffset + Math.max(2, (int) Math.round(crownH * (0.48 + 0.52 * frac)));
                            hasLeaves = cTop > cBot;
                        }
                    } else {
                        // Oak / Azalea / Alder: 3-5 asymmetric lobes, flattened broadleaf top
                        double shift = (step == 1) ? ((woodOrdinal == WOOD_OAK) ? 0.55 : 0.35) : 0.0;
                        double adx = cdx - leanCos * shift;
                        double adz = cdz - leanSin * shift;
                        double aDist = Math.hypot(adx, adz) * invR;
                        double aTheta = Math.atan2(adz, adx);
                        double radScale = (woodOrdinal == WOOD_ALDER) ? 0.88 : 1.0;
                        double scallop = isCenter ? 0.0
                            : (0.18 * Math.cos(lobes * aTheta + phase) + 0.09 * Math.cos((lobes + 1) * aTheta + phase2));
                        double d = aDist / radScale;
                        double effD = (isCenter && shift == 0.0) ? 0.0 : d - scallop * Math.min(1.0, d * 1.2);
                        if (effD <= 1.0) {
                            double clamped = Math.max(0.0, effD);
                            double rawFrac = isCenter ? 1.0 : Math.sqrt(Math.max(0.0, 1.0 - clamped * clamped));
                            double flatFrac = Math.min(0.88, rawFrac) / 0.88;
                            cBot = baseY + crownBotOffset + (int) Math.round((1.0 - rawFrac) * crownH * 0.25);
                            cTop = baseY + crownBotOffset + Math.max(2, (int) Math.round(crownH * (0.40 + 0.60 * flatFrac)));
                            hasLeaves = cTop > cBot;
                        }
                    }
                }

                if (hasLeaves && cTop > cBot) {
                    ov.putUpper(idx, cBot, cTop, leaves);
                    touched = true;
                }

                boolean isTrunk = thickTrunk
                    ? (dx >= 0 && dx <= 1 && dz >= 0 && dz <= 1)
                    : isCenter;
                if (isTrunk) {
                    int trunkTop = (hasLeaves && cTop > cBot)
                        ? Math.min(cTop - 1, Math.max(cBot, baseY + crownBotOffset + 1))
                        : (baseY + crownBotOffset + 1);
                    if (crownShape == SHAPE_UMBRELLA) {
                        trunkTop = Math.max(trunkTop, baseY + totalH - 2);
                    }
                    if (trunkTop > baseY) {
                        ov.putLower(idx, baseY, trunkTop, log);
                        touched = true;
                    }
                }
            }
        }
        if (touched && centerLx >= 0 && centerLx < width && centerLz >= 0 && centerLz < width) {
            ov.treesPlaced++;
        }
    }

    private void decorateCoarseForests(
        int ox, int oz, int width, int step, StrataSurfaceProvider.SurfaceSample[] samples, TileOverlay ov
    ) {
        int half = step >> 1;
        for (int lz = 0; lz < width; lz++) {
            int wz = oz + lz * step + half;
            int row = lz * width;
            for (int lx = 0; lx < width; lx++) {
                int idx = row + lx;
                if (ov.structMask[idx]) {
                    continue;
                }
                StrataSurfaceProvider.SurfaceSample s = samples[idx];
                if (s == null || s.hasLiquid()) {
                    continue;
                }
                int wx = ox + lx * step + half;
                if (computeCoarseColumn(wx, wz, step, s, null, (lBot, lTop, lBlock, uBot, uTop, uBlock) -> {
                    if (lBlock != null) {
                        ov.putLower(idx, lBot, lTop, lBlock);
                    }
                    if (uBlock != null) {
                        ov.putUpper(idx, uBot, uTop, uBlock);
                    }
                })) {
                    ov.treesPlaced++;
                }
            }
        }
    }

    private boolean computeCoarseColumn(
        int wx, int wz, int step, StrataSurfaceProvider.SurfaceSample sample, TerrainEngine.Column col, CoarseColumnSink sink
    ) {
        int baseY = sample.topSolidY() + 1;
        boolean[] emitted = {false};
        this.forestSampler.sampleCoarseCanopy(wx, wz, step, sample.biome(), sample.topSolidY(), false, sample.slope(), col,
            (log, leaves, woodOrdinal, crownShape, variantHash, crownBot, totalH) -> {
                int macroScale = Math.max(24, step * 4);
                int detailScale = Math.max(12, step * 2);
                double n1 = valueNoise2D(this.seed ^ 0x517CC1B727220A95L, wx, wz, macroScale);
                double n2 = valueNoise2D(this.seed ^ 0x2545F4914F6CDD1DL, wx, wz, detailScale);
                double dome = 0.65 * n1 + 0.35 * n2;
                double ridge = 0.60 * (1.0 - Math.abs(n1 * 2.0 - 1.0)) + 0.40 * (1.0 - Math.abs(n2 * 2.0 - 1.0));

                int shapedBot;
                int shapedTop;
                boolean hasTrunk;
                if (crownShape == SHAPE_CONIFER) {
                    // Sharper conifer ridge silhouette
                    double sharp = Math.pow(ridge, 1.35);
                    int baseH = (woodOrdinal == WOOD_LARCH) ? 14 : 15;
                    int h = Math.clamp((int) Math.round(baseH * (0.45 + 0.85 * sharp)), 4, 24);
                    int bot = (step >= 8) ? 0 : Math.max(1, h / 4);
                    shapedBot = baseY + bot;
                    shapedTop = baseY + h;
                    hasTrunk = bot > 0;
                } else if (woodOrdinal == WOOD_BIRCH || crownShape == SHAPE_UMBRELLA || crownShape == SHAPE_BLOSSOM) {
                    // Sparser, thinner lifted canopy layers
                    if (n2 < 0.32 && n1 < 0.58) {
                        return;
                    }
                    int baseH = (crownShape == SHAPE_UMBRELLA) ? 9 : 11;
                    int h = Math.clamp((int) Math.round(baseH * (0.60 + 0.55 * dome)), 5, 16);
                    int thickness = (crownShape == SHAPE_UMBRELLA)
                        ? 2
                        : Math.max(2, (int) Math.round(2.5 + 1.8 * dome));
                    int bot = Math.max(step >= 8 ? 1 : 2, h - thickness);
                    shapedBot = baseY + bot;
                    shapedTop = baseY + h;
                    hasTrunk = step < 8 && bot > 0;
                } else if (crownShape == SHAPE_EMERGENT) {
                    // Dense jungle deck with coherent emergent spikes
                    int canopyH = Math.clamp((int) Math.round(14.0 * (0.68 + 0.42 * dome)), 8, 22);
                    boolean emergent = ridge > 0.72 && n2 > 0.58;
                    int h = emergent ? Math.min(30, canopyH + 4 + (int) Math.round(5.0 * (ridge - 0.72) / 0.28)) : canopyH;
                    int bot = (step >= 8) ? (emergent ? Math.max(0, canopyH - 8) : 0) : Math.max(2, canopyH - 7);
                    shapedBot = baseY + bot;
                    shapedTop = baseY + h;
                    hasTrunk = step < 8 && bot > 0;
                } else if (woodOrdinal == WOOD_POPLAR) {
                    int h = Math.clamp((int) Math.round(14.0 * (0.50 + 0.80 * ridge)), 5, 22);
                    int bot = (step >= 8) ? 0 : Math.max(1, h / 3);
                    shapedBot = baseY + bot;
                    shapedTop = baseY + h;
                    hasTrunk = bot > 0;
                } else {
                    // Coherent rounded dome variation (oak / dark oak / pale oak / mangrove / alder / azalea)
                    int baseH = (woodOrdinal == WOOD_DARK_OAK) ? 13 : 11;
                    int h = Math.clamp((int) Math.round(baseH * (0.55 + 0.65 * dome)), 4, 19);
                    int bot = (step >= 8) ? 0 : Math.max(1, (int) Math.round(h * 0.34));
                    shapedBot = baseY + bot;
                    shapedTop = baseY + h;
                    hasTrunk = bot > 0;
                }

                if (shapedTop <= shapedBot) {
                    return;
                }
                if (hasTrunk && shapedBot > baseY) {
                    sink.accept(baseY, shapedBot, log, shapedBot, shapedTop, leaves);
                } else {
                    sink.accept(EMPTY_Y, EMPTY_Y, null, shapedBot, shapedTop, leaves);
                }
                emitted[0] = true;
            });
        return emitted[0];
    }

    private static double valueNoise2D(long seed, int x, int z, int scale) {
        int gx = Math.floorDiv(x, scale);
        int gz = Math.floorDiv(z, scale);
        double u = (double) Math.floorMod(x, scale) / scale;
        double v = (double) Math.floorMod(z, scale) / scale;
        u = u * u * (3.0 - 2.0 * u);
        v = v * v * (3.0 - 2.0 * v);
        double a = unit01(mix64(seed ^ (gx * 341873128712L) ^ (gz * 132897987541L)));
        double b = unit01(mix64(seed ^ ((gx + 1) * 341873128712L) ^ (gz * 132897987541L)));
        double c = unit01(mix64(seed ^ (gx * 341873128712L) ^ ((gz + 1) * 132897987541L)));
        double d = unit01(mix64(seed ^ ((gx + 1) * 341873128712L) ^ ((gz + 1) * 132897987541L)));
        double nx0 = a + (b - a) * u;
        double nx1 = c + (d - c) * u;
        return nx0 + (nx1 - nx0) * v;
    }

    private static double unit01(long bits) {
        return (bits >>> 11) * 0x1.0p-53;
    }

    private static long mix64(long z) {
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        return z ^ (z >>> 31);
    }

    @FunctionalInterface
    public interface CoarseColumnSink {
        void accept(int lowerBot, int lowerTop, BlockState lowerBlock, int upperBot, int upperTop, BlockState upperBlock);
    }

    public static final class TileOverlay {
        public int[] lowerBot;
        public int[] lowerTop;
        public BlockState[] lowerBlock;
        public int[] upperBot;
        public int[] upperTop;
        public BlockState[] upperBlock;
        public boolean[] structMask;
        public int treesPlaced;
        public int structuresPlaced;

        public TileOverlay(int capacity) {
            allocate(capacity);
        }

        private void allocate(int capacity) {
            this.lowerBot = new int[capacity];
            this.lowerTop = new int[capacity];
            this.lowerBlock = new BlockState[capacity];
            this.upperBot = new int[capacity];
            this.upperTop = new int[capacity];
            this.upperBlock = new BlockState[capacity];
            this.structMask = new boolean[capacity];
        }

        public void reset(int size) {
            if (this.lowerBot.length < size) {
                allocate(size);
            }
            Arrays.fill(this.lowerBot, 0, size, EMPTY_Y);
            Arrays.fill(this.upperBot, 0, size, EMPTY_Y);
            Arrays.fill(this.lowerBlock, 0, size, null);
            Arrays.fill(this.upperBlock, 0, size, null);
            Arrays.fill(this.structMask, 0, size, false);
            this.treesPlaced = 0;
            this.structuresPlaced = 0;
        }

        public void clearRefs(int size) {
            if (this.lowerBlock.length > 8192) {
                OVERLAY_POOL.remove();
                return;
            }
            int n = Math.min(size, this.lowerBlock.length);
            Arrays.fill(this.lowerBlock, 0, n, null);
            Arrays.fill(this.upperBlock, 0, n, null);
        }

        public void putLower(int idx, int bot, int top, BlockState block) {
            if (top <= bot || block == null) return;
            if (this.lowerBot[idx] == EMPTY_Y) {
                this.lowerBot[idx] = bot;
                this.lowerTop[idx] = top;
                this.lowerBlock[idx] = block;
            } else {
                this.lowerBot[idx] = Math.min(this.lowerBot[idx], bot);
                if (top >= this.lowerTop[idx]) {
                    this.lowerTop[idx] = top;
                    this.lowerBlock[idx] = block;
                }
            }
        }

        public void putUpper(int idx, int bot, int top, BlockState block) {
            if (top <= bot || block == null) return;
            if (this.upperBot[idx] == EMPTY_Y) {
                this.upperBot[idx] = bot;
                this.upperTop[idx] = top;
                this.upperBlock[idx] = block;
            } else {
                this.upperBot[idx] = Math.min(this.upperBot[idx], bot);
                if (top >= this.upperTop[idx]) {
                    this.upperTop[idx] = top;
                    this.upperBlock[idx] = block;
                }
            }
        }

        public boolean hasLower(int idx) {
            return this.lowerBot[idx] != EMPTY_Y && this.lowerBlock[idx] != null;
        }

        public boolean hasUpper(int idx) {
            return this.upperBot[idx] != EMPTY_Y && this.upperBlock[idx] != null;
        }
    }

    private record SurfaceSetEntry(StructurePlacement placement, List<StructureCandidate> candidates, int maxDetail) {
    }

    private record StructureCandidate(
        Identifier id, Structure structure, int weight, StructureKind kind, EnumSet<BiomeKind> allowedBiomes
    ) {
    }

    private enum StructureKind {
        VILLAGE_PLAINS(2),
        VILLAGE_TAIGA(2),
        VILLAGE_SNOWY(2),
        VILLAGE_SAVANNA(2),
        VILLAGE_DESERT(2),
        OUTPOST_TOWER(2),
        WINDMILL(2),
        MANSION(2),
        DESERT_PYRAMID(2),
        JUNGLE_TEMPLE(2),
        IGLOO(1),
        SWAMP_HUT(1),
        SMALL_CABIN(1),
        RUINED_PORTAL(0),
        MONUMENT(1);

        final int maxDetail;

        StructureKind(int maxDetail) {
            this.maxDetail = maxDetail;
        }

        boolean isVillage() {
            return this == VILLAGE_PLAINS || this == VILLAGE_TAIGA || this == VILLAGE_SNOWY
                || this == VILLAGE_SAVANNA || this == VILLAGE_DESERT;
        }
    }
}
