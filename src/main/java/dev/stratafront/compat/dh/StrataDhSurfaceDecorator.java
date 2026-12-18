package dev.stratafront.compat.dh;

import dev.stratafront.Stratafront;
import dev.stratafront.terrain.BiomeKind;
import dev.stratafront.terrain.TerrainEngine;
import dev.stratafront.trees.ForestDecorator;
import dev.stratafront.world.StrataSurfaceProvider;
import dev.stratafront.world.StructurePlacementRules;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import net.minecraft.core.Holder;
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
import net.minecraft.world.level.levelgen.structure.placement.StructurePlacement;

/**
 * Generates lightweight, chunk-free, deterministic tree canopy and surface structure proxy overlays
 * for Distant Horizons {@code SURFACE_ONLY} and {@code SURFACE_THEN_CHUNKS} tiles.
 *
 * <p>Real loaded chunks remain at {@code EDhApiWorldGenerationStep.LIGHT} and immediately replace
 * these approximate {@code SURFACE}/{@code FEATURES} proxies as the player approaches.</p>
 */
final class StrataDhSurfaceDecorator {
    private static final int EMPTY_Y = Integer.MIN_VALUE;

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

    private static final ThreadLocal<TileOverlay> OVERLAY_POOL = ThreadLocal.withInitial(() -> new TileOverlay(64 * 64));

    private final TerrainEngine terrain;
    private final long seed;
    private final ForestDecorator.LodForestSampler forestSampler;
    private final ChunkGeneratorStructureState structureState;
    private final List<SurfaceSetEntry> structureSets;
    private final Map<BiomeKind, Holder<Biome>> biomeHolders;
    private final Holder<Biome> fallbackBiome;

    StrataDhSurfaceDecorator(
        ServerLevel serverLevel,
        TerrainEngine terrain,
        Map<BiomeKind, Holder<Biome>> biomeHolders,
        Holder<Biome> fallbackBiome
    ) {
        this.terrain = terrain;
        this.seed = terrain.seed();
        this.forestSampler = ForestDecorator.LodForestSampler.create(terrain);
        this.biomeHolders = biomeHolders;
        this.fallbackBiome = fallbackBiome;
        this.structureState = serverLevel.getChunkSource().getGeneratorState();
        this.structureSets = collectSurfaceStructureSets(serverLevel, this.structureState);
    }

    private static List<SurfaceSetEntry> collectSurfaceStructureSets(
        ServerLevel serverLevel, ChunkGeneratorStructureState state
    ) {
        List<SurfaceSetEntry> out = new ArrayList<>();
        try {
            Registry<Structure> reg = serverLevel.registryAccess().lookupOrThrow(Registries.STRUCTURE);
            for (Holder<StructureSet> setHolder : state.possibleStructureSets()) {
                StructureSet set = setHolder.value();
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
                        candidates.add(new StructureCandidate(id, structure, entry.weight(), kind));
                        maxDetail = Math.max(maxDetail, kind.maxDetail);
                    }
                }
                if (!candidates.isEmpty()) {
                    out.add(new SurfaceSetEntry(set.placement(), List.copyOf(candidates), maxDetail));
                }
            }
        } catch (Throwable t) {
            Stratafront.LOGGER.warn("[StrataFront DH] Failed to collect surface structure sets for proxy overlays; continuing without structure proxies.", t);
            return List.of();
        }
        return List.copyOf(out);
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
     * Populates a pooled {@link TileOverlay} for a DH tile of size {@code width x width} columns,
     * covering world coordinates {@code [originX .. originX + width * step - 1]}.
     * Caller owns the returned pooled instance only until the next call on the same thread.
     */
    TileOverlay decorateTile(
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
                    (tx, tz, groundY, log, leaves, crownShape, totalH, crownR, crownBot) ->
                        paintTree(overlay, originX, originZ, width, stepBlocks, tx, tz, groundY, log, leaves, crownShape, totalH, crownR, crownBot));
            } else {
                decorateCoarseForests(originX, originZ, width, stepBlocks, samples, overlay);
            }
        }

        return overlay;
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
                    Holder<Biome> biomeHolder = this.biomeHolders.getOrDefault(surfaceBiome, this.fallbackBiome);

                    StructureCandidate picked = pickCandidate(entry.candidates, biomeHolder, rng, structureSeed, cx, cz);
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
        List<StructureCandidate> candidates, Holder<Biome> biomeHolder, WorldgenRandom rng, long seed, int cx, int cz
    ) {
        if (candidates.size() == 1) {
            StructureCandidate only = candidates.get(0);
            return only.structure.biomes().contains(biomeHolder) ? only : null;
        }
        int totalWeight = 0;
        for (int i = 0; i < candidates.size(); i++) {
            StructureCandidate c = candidates.get(i);
            if (c.structure.biomes().contains(biomeHolder)) {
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
            if (c.structure.biomes().contains(biomeHolder)) {
                roll -= Math.max(1, c.weight);
                if (roll < 0) {
                    return c;
                }
            }
        }
        return null;
    }

    private boolean fitsProxySite(StructureCandidate candidate, int bx, int bz, TerrainEngine.Column center) {
        if (candidate.kind == StructureKind.MONUMENT) {
            return center.seaWater() && center.waterLevel() > center.height() && center.waterLevel() - center.height() >= 18;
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
                TerrainEngine.Column n = this.terrain.sample(bx + off[0], bz + off[1]);
                if (n.seaWater() || n.river()) {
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
            TerrainEngine.Column n = this.terrain.sample(bx + off[0], bz + off[1]);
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
        // Central meeting house / tower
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
            if (hc.waterLevel() > hc.height() || hc.slope() > 0.58 || Math.abs(hc.height() - centerY) > 12) {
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

    private void paintTree(
        TileOverlay ov, int ox, int oz, int width, int step,
        int tx, int tz, int groundY, BlockState log, BlockState leaves,
        int crownShape, int totalH, int crownR, int crownBotOffset
    ) {
        // Check structure exclusion at tree trunk center if inside tile
        int centerLx = Math.floorDiv(tx - ox, step);
        int centerLz = Math.floorDiv(tz - oz, step);
        if (centerLx >= 0 && centerLx < width && centerLz >= 0 && centerLz < width) {
            if (ov.structMask[centerLz * width + centerLx]) {
                return;
            }
        }

        int lx0 = Math.max(0, Math.floorDiv(tx - crownR - ox, step));
        int lx1 = Math.min(width - 1, Math.floorDiv(tx + crownR - ox, step));
        int lz0 = Math.max(0, Math.floorDiv(tz - crownR - oz, step));
        int lz1 = Math.min(width - 1, Math.floorDiv(tz + crownR - oz, step));
        if (lx0 > lx1 || lz0 > lz1) {
            return;
        }

        int baseY = groundY + 1;
        int crownH = Math.max(2, totalH - crownBotOffset);
        double invR = 1.0 / Math.max(1.0, crownR);
        boolean thickTrunk = (crownShape == 3 && totalH >= 20) || (crownShape == 0 && totalH >= 14 && crownR >= 6);
        boolean touched = false;

        for (int lz = lz0; lz <= lz1; lz++) {
            int wz = oz + lz * step + (step >> 1);
            int dz = wz - tz;
            for (int lx = lx0; lx <= lx1; lx++) {
                int idx = lz * width + lx;
                if (ov.structMask[idx]) {
                    continue;
                }
                int wx = ox + lx * step + (step >> 1);
                int dx = wx - tx;
                double dist = Math.hypot(dx, dz) * invR;
                long jitterBits = mix64(this.seed ^ (wx * 73428767L) ^ (wz * 912931L) ^ (tx * 31L));
                double edgeJitter = (((jitterBits & 15L) / 15.0) - 0.5) * 0.22;
                double effDist = dist + edgeJitter;
                if (effDist > 1.0) {
                    continue;
                }

                int cBot;
                int cTop;
                if (crownShape == 2) { // CONIFER cone
                    double frac = Math.max(0.0, 1.0 - dist * 0.95);
                    cBot = baseY + crownBotOffset + (int) Math.round(dist * 1.2);
                    cTop = baseY + crownBotOffset + Math.max(1, (int) Math.round(crownH * frac));
                } else if (crownShape == 4) { // UMBRELLA acacia
                    double frac = Math.sqrt(Math.max(0.0, 1.0 - effDist * effDist));
                    int thickness = Math.max(1, (int) Math.round(2.5 * frac));
                    cTop = baseY + totalH;
                    cBot = cTop - thickness;
                } else if (crownShape == 3) { // EMERGENT jungle
                    double frac = Math.pow(Math.max(0.0, 1.0 - effDist * effDist), 0.55);
                    cBot = baseY + crownBotOffset + (int) Math.round((1.0 - frac) * crownH * 0.35);
                    cTop = baseY + crownBotOffset + Math.max(2, (int) Math.round(crownH * (0.45 + 0.55 * frac)));
                } else if (crownShape == 7) { // WILLOW drooping skirt
                    double frac = Math.sqrt(Math.max(0.0, 1.0 - effDist * effDist));
                    int drape = dist > 0.62 ? (int) (jitterBits >>> 8 & 3L) + 1 : 0;
                    cBot = Math.max(baseY + 1, baseY + crownBotOffset - drape);
                    cTop = baseY + crownBotOffset + Math.max(2, (int) Math.round(crownH * (0.4 + 0.6 * frac)));
                } else { // ROUND / COLUMN / MANGROVE / BLOSSOM
                    double frac = Math.sqrt(Math.max(0.0, 1.0 - effDist * effDist));
                    cBot = baseY + crownBotOffset + (int) Math.round((1.0 - frac) * crownH * 0.28);
                    cTop = baseY + crownBotOffset + Math.max(2, (int) Math.round(crownH * (0.42 + 0.58 * frac)));
                }

                if (cTop > cBot) {
                    ov.putUpper(idx, cBot, cTop, leaves);
                    touched = true;
                }
                boolean isTrunk = thickTrunk
                    ? (Math.abs(dx) <= Math.max(0, step - 1) + 1 && Math.abs(dz) <= Math.max(0, step - 1) + 1 && dx >= 0 && dz >= 0)
                    : (lx == centerLx && lz == centerLz);
                if (isTrunk) {
                    int trunkTop = Math.min(cTop - 1, Math.max(cBot, baseY + crownBotOffset + 1));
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
                int baseY = s.topSolidY() + 1;
                if (this.forestSampler.sampleCoarseCanopy(wx, wz, step, s.biome(), s.topSolidY(), false, s.slope(),
                    (log, leaves, crownBot, totalH) -> {
                        if (crownBot > 0) {
                            ov.putLower(idx, baseY, baseY + crownBot, log);
                        }
                        ov.putUpper(idx, baseY + crownBot, baseY + totalH, leaves);
                    })) {
                    ov.treesPlaced++;
                }
            }
        }
    }

    private static long mix64(long z) {
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        return z ^ (z >>> 31);
    }

    static final class TileOverlay {
        int[] lowerBot;
        int[] lowerTop;
        BlockState[] lowerBlock;
        int[] upperBot;
        int[] upperTop;
        BlockState[] upperBlock;
        boolean[] structMask;
        int treesPlaced;
        int structuresPlaced;

        TileOverlay(int capacity) {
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

        void reset(int size) {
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

        void putLower(int idx, int bot, int top, BlockState block) {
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

        void putUpper(int idx, int bot, int top, BlockState block) {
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

        boolean hasLower(int idx) {
            return this.lowerBot[idx] != EMPTY_Y && this.lowerBlock[idx] != null;
        }

        boolean hasUpper(int idx) {
            return this.upperBot[idx] != EMPTY_Y && this.upperBlock[idx] != null;
        }
    }

    private record SurfaceSetEntry(StructurePlacement placement, List<StructureCandidate> candidates, int maxDetail) {
    }

    private record StructureCandidate(Identifier id, Structure structure, int weight, StructureKind kind) {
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
