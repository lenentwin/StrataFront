package dev.stratafront.compat.sgvk;

import dev.stratafront.client.RegionalAtmospherePalette;
import dev.stratafront.terrain.BiomeKind;
import dev.stratafront.terrain.BiomeTransitions;
import dev.stratafront.terrain.CaveEntrances.Passage;
import dev.stratafront.terrain.RegionalHabitat;
import dev.stratafront.terrain.TectonicCaveGenerator.ChunkCaves;
import dev.stratafront.terrain.TerrainEngine;
import dev.stratafront.trees.FieldShrubs;
import dev.stratafront.trees.ForestDecorator;
import dev.stratafront.world.CoastalCliffDecorator;
import dev.stratafront.world.ColumnBlocks;
import dev.stratafront.world.MarineKarst;
import dev.stratafront.world.RegionalIce;
import dev.stratafront.world.StrataGenerator;
import dev.stratafront.world.StrataLodSurfaceDecorator;
import dev.stratafront.world.StrataSurfaceProvider;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.Holder;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Full-fidelity StrataFront tile builder targeting SGVK's 32x32 {@code ColumnBuffer} contract.
 *
 * <p>Provides native LOD parity across all detail levels:</p>
 * <ul>
 *   <li><b>Stride 1 (LOD 0):</b> Exact 1:1 {@link ColumnBlocks} vertical runs (folded geological
 *       rock strata, caves, overhangs, underground rivers, volcano lava, riverbank archetypes,
 *       coastal cliffs, marine karst, exact sloped water {@code LEVEL=0..7}), exact 3D
 *       {@link ForestDecorator} trees (including {@code SizedWoodParts}, branches, roots, crowns),
 *       exact {@link FieldShrubs}, full grass/flowers/{@link dev.stratafront.world.RegionalPlants}/
 *       wetland/riparian/marine vegetation, snow layers, structures, and AO skylight shading.</li>
 *   <li><b>Stride 2–4 (LOD 1–2):</b> {@link StrataSurfaceProvider} surface &amp; water/ice/lava +
 *       folded rock strata bands on exposed mountain cliffs + {@link StrataLodSurfaceDecorator}
 *       species-accurate volumetric trees &amp; structures + mid-LOD shrubs/reeds/tall flora at stride 2
 *       (promoting thin stems to full blocks so mid-LOD thinning keeps shrubs visible).</li>
 *   <li><b>Stride 8+ (LOD 3+):</b> Supersampled {@link StrataSurfaceProvider} terrain + mountain
 *       rock strata bands + coarse forests &amp; landmark structures out to the horizon.</li>
 * </ul>
 */
public final class StrataSgvkTileBuilder {
    private static final int TILE_SIDE = 32;
    private static final int TILE_COLS = TILE_SIDE * TILE_SIDE;

    private static final BlockState BEDROCK = Blocks.BEDROCK.defaultBlockState();
    private static final BlockState DEEPSLATE = Blocks.DEEPSLATE.defaultBlockState();
    private static final BlockState STONE = Blocks.STONE.defaultBlockState();
    private static final BlockState ICE = Blocks.ICE.defaultBlockState();
    private static final BlockState OAK_LOG = Blocks.OAK_LOG.defaultBlockState();
    private static final BlockState[] CANONICAL_WATER = buildCanonicalLiquid(Blocks.WATER.defaultBlockState());
    private static final BlockState[] CANONICAL_LAVA = buildCanonicalLiquid(Blocks.LAVA.defaultBlockState());

    private static BlockState[] buildCanonicalLiquid(BlockState base) {
        BlockState[] table = new BlockState[16];
        for (int lvl = 0; lvl < 16; lvl++) {
            table[lvl] = base.setValue(net.minecraft.world.level.block.LiquidBlock.LEVEL, lvl);
        }
        return table;
    }

    private static final ThreadLocal<TileScratch> SCRATCH = ThreadLocal.withInitial(TileScratch::new);

    private final TerrainEngine terrain;
    private final long seed;
    private final StrataSurfaceProvider surfaceProvider;
    private final StrataLodSurfaceDecorator lodDecorator;
    private final Map<BiomeKind, Holder<Biome>> biomeHolders;
    private final Holder<Biome> fallbackBiome;
    private final boolean proxyFeaturesEnabled;
    private final boolean legacySteppeTint;
    private final boolean serverMode;
    private final java.util.function.BooleanSupplier cavesEnabled;

    public StrataSgvkTileBuilder(ServerLevel level, StrataGenerator generator) {
        this(level, generator, () -> false, false);
    }

    public StrataSgvkTileBuilder(
        ServerLevel level, StrataGenerator generator, java.util.function.BooleanSupplier cavesEnabled
    ) {
        this(level, generator, cavesEnabled, false);
    }

    public StrataSgvkTileBuilder(
        ServerLevel level, StrataGenerator generator, java.util.function.BooleanSupplier cavesEnabled, boolean serverMode
    ) {
        this.seed = level.getSeed();
        this.terrain = generator.terrain(this.seed);
        this.surfaceProvider = StrataSurfaceProvider.forGenerator(level, generator);
        Registry<Biome> biomeRegistry = level.registryAccess().lookupOrThrow(Registries.BIOME);
        this.biomeHolders = resolveBiomeHolders(biomeRegistry);
        this.fallbackBiome = biomeRegistry.get(Biomes.PLAINS)
            .map(h -> (Holder<Biome>) h)
            .orElseGet(() -> this.biomeHolders.values().stream().findFirst().orElse(null));
        this.lodDecorator = new StrataLodSurfaceDecorator(level, this.terrain, this.biomeHolders, this.fallbackBiome);
        this.proxyFeaturesEnabled = !"false".equalsIgnoreCase(System.getProperty("stratafront.sgvk.features", "true"));
        this.legacySteppeTint = this.terrain.settings().regionalIdentityEnabled()
            && !this.terrain.settings().regionalBiomesEnabled();
        this.serverMode = serverMode;
        this.cavesEnabled = cavesEnabled != null ? cavesEnabled : () -> false;
    }

    /**
     * Offline / test constructor requiring no {@link ServerLevel}.
     */
    public StrataSgvkTileBuilder(
        TerrainEngine terrain,
        Map<BiomeKind, Holder<Biome>> biomeHolders,
        Holder<Biome> fallbackBiome
    ) {
        this(terrain, biomeHolders, fallbackBiome, () -> false);
    }

    public StrataSgvkTileBuilder(
        TerrainEngine terrain,
        Map<BiomeKind, Holder<Biome>> biomeHolders,
        Holder<Biome> fallbackBiome,
        java.util.function.BooleanSupplier cavesEnabled
    ) {
        this.terrain = terrain;
        this.seed = terrain.seed();
        this.surfaceProvider = StrataSurfaceProvider.forEngine("minecraft:overworld", terrain);
        this.biomeHolders = biomeHolders != null ? biomeHolders : Map.of();
        this.fallbackBiome = fallbackBiome;
        this.lodDecorator = new StrataLodSurfaceDecorator(terrain);
        this.proxyFeaturesEnabled = !"false".equalsIgnoreCase(System.getProperty("stratafront.sgvk.features", "true"));
        this.legacySteppeTint = this.terrain.settings().regionalIdentityEnabled()
            && !this.terrain.settings().regionalBiomesEnabled();
        this.serverMode = false;
        this.cavesEnabled = cavesEnabled != null ? cavesEnabled : () -> false;
    }

    public TerrainEngine terrain() {
        return this.terrain;
    }

    public void close() {
        this.surfaceProvider.close();
    }

    public boolean buildTile(SgvkReflect.TileGeometry geom, SgvkReflect.ColumnSink sink, StrataSgvkCompat.Stats stats) {
        long t0 = System.nanoTime();
        int stride = geom.stride();
        int minY = Math.max(geom.minY(), this.terrain.bounds().minY());
        int maxY = Math.min(geom.maxY(), this.terrain.bounds().maxY() + 1);
        if (maxY <= minY) {
            return true;
        }

        if (stride == 1) {
            buildNearTile(geom.originX(), geom.originZ(), minY, maxY, sink, stats);
        } else {
            buildFarTile(geom.originX(), geom.originZ(), stride, geom.lodLevel(), minY, maxY, sink, stats);
        }

        if (stats != null) {
            stats.recordTile(stride, System.nanoTime() - t0);
        }
        return true;
    }

    /**
     * Stride = 1 (LOD 0): 1:1 exact ColumnBlocks + caves + sloped water + exact 3D trees + shrubs +
     * full grass &amp; regional/wetland/riparian/marine vegetation + structures.
     */
    private void buildNearTile(
        int x0, int z0, int minY, int maxY, SgvkReflect.ColumnSink sink, StrataSgvkCompat.Stats stats
    ) {
        TileScratch sc = SCRATCH.get();
        sc.resetNear();

        // Check if every column is already locked by real loaded chunks (fast exit)
        int unlockedCount = 0;
        for (int col = 0; col < TILE_COLS; col++) {
            boolean locked = sink.isLocked(col);
            sc.locked[col] = locked;
            if (!locked) {
                unlockedCount++;
            }
        }
        if (unlockedCount == 0) {
            return;
        }

        int maxX = x0 + TILE_SIDE - 1;
        int maxZ = z0 + TILE_SIDE - 1;

        // 1. Structures exclusion & proxy spans
        StrataLodSurfaceDecorator.TileOverlay structOverlay = null;
        try {
            structOverlay = this.proxyFeaturesEnabled
                ? this.lodDecorator.decorateStructuresOnly(x0, z0, TILE_SIDE, 1, (byte) 0)
                : null;
            final StrataLodSurfaceDecorator.TileOverlay activeStructOverlay = structOverlay;

            // 2. Exact 3D trees (exact ForestDecorator grid, species, rotation, roots, sized wood & crowns)
            long treeVoxels = 0;
            if (this.proxyFeaturesEnabled) {
                long[] tv = new long[1];
                ForestDecorator.sampleExactTileTrees(this.terrain, this.seed, x0, z0, maxX, maxZ, (bx, by, bz, state, leaves, thin) -> {
                    if (by < minY || by >= maxY) {
                        return;
                    }
                    int lx = bx - x0;
                    int lz = bz - z0;
                    int col = (lz << 5) | lx;
                    if (sc.locked[col]) {
                        return;
                    }
                    if (activeStructOverlay != null && activeStructOverlay.structMask[col]) {
                        return;
                    }
                    sc.addOverlayVoxel(col, by, state, leaves);
                    if (leaves) {
                        sc.canopyShaded[col] = true;
                    }
                    tv[0]++;
                });
            // 2b. Exact 3D wind-broken & windthrown tree structures (v4+, including user custom .nbt)
            dev.stratafront.trees.WindBrokenTreeDecorator.sampleExactTile(this.terrain, this.seed, x0, z0, maxX, maxZ, (bx, by, bz, state, leaves) -> {
                if (by < minY || by >= maxY) {
                    return;
                }
                int lx = bx - x0;
                int lz = bz - z0;
                int col = (lz << 5) | lx;
                if (sc.locked[col] || (activeStructOverlay != null && activeStructOverlay.structMask[col])) {
                    return;
                }
                sc.addOverlayVoxel(col, by, state, leaves);
                if (leaves) {
                    sc.canopyShaded[col] = true;
                }
                tv[0]++;
            });
            treeVoxels = tv[0];

            // 3. Exact 3D field shrubs
            FieldShrubs.sampleExactTileShrubs(this.terrain, this.seed, x0, z0, maxX, maxZ, (bx, by, bz, state, thinStem) -> {
                if (by < minY || by >= maxY) {
                    return;
                }
                int lx = bx - x0;
                int lz = bz - z0;
                int col = (lz << 5) | lx;
                if (sc.locked[col] || (activeStructOverlay != null && activeStructOverlay.structMask[col])) {
                    return;
                }
                sc.addOverlayVoxelIfEmpty(col, by, state);
            });
        }

        // 4. Prepare cave slices only when SGVK's Caves toggle is enabled (default false)
        boolean caves = this.cavesEnabled.getAsBoolean();
        List<Passage> passages = caves
            ? this.terrain.entrances().aroundRegion(x0 - 1, z0 - 1, x0 + TILE_SIDE, z0 + TILE_SIDE)
            : List.of();
        ChunkCaves chunkCaves = caves
            ? this.terrain.caves().prepareChunk(x0 - 1, z0 - 1, x0 + TILE_SIDE, z0 + TILE_SIDE)
            : null;

        long vegCount = 0;
        for (int lz = 0; lz < TILE_SIDE; lz++) {
            int bz = z0 + lz;
            int row = lz << 5;
            for (int lx = 0; lx < TILE_SIDE; lx++) {
                int colIdx = row | lx;
                if (sc.locked[colIdx]) {
                    continue;
                }
                int bx = x0 + lx;
                ColumnBlocks cb = ColumnBlocks.sampleExact(this.terrain, this.seed, bx, bz, passages, chunkCaves, caves);
                TerrainEngine.Column tCol = cb.terrainColumn();
                BiomeKind surfaceBiome = BiomeTransitions.resolveSurfaceBiome(this.terrain, this.seed, bx, bz, tCol);
                Holder<Biome> biomeHolder = this.biomeHolders.getOrDefault(surfaceBiome, this.fallbackBiome);
                int biomeIdx = resolveBiomeIdx(sink, bx, bz, tCol, surfaceBiome, false);

                // Coastal cliff top lift if present
                CoastalCliffDecorator.Top cliffTop = CoastalCliffDecorator.sampleTop(this.terrain, this.seed, bx, bz, tCol);
                int solidTopY = cliffTop != null ? Math.max(tCol.height(), cliffTop.y()) : tCol.height();
                int baseTopY = Math.max(cb.top(), solidTopY);
                boolean underwater = tCol.waterLevel() > solidTopY && cb.volcanoLavaLevel() <= solidTopY;
                boolean hasLava = cb.volcanoLavaLevel() > solidTopY;
                RegionalIce.FloeSample floe = underwater
                    ? RegionalIce.sampleFloe(this.terrain, this.seed, bx, bz, tCol)
                    : RegionalIce.FloeSample.NONE;
                boolean frozenCap = floe.frozen()
                    || (underwater && (!this.terrain.settings().oceanReworkEnabled() || !tCol.seaWater()) && isFrozenWater(bx, bz, tCol));
                if (floe.frozen() && floe.freeboard() > 0 && tCol.waterLevel() + 1 < maxY) {
                    baseTopY = Math.max(baseTopY, tCol.waterLevel() + floe.freeboard());
                }
                boolean canopyShaded = sc.canopyShaded[colIdx];
                BlockState surfaceBlock = cliffTop != null && cliffTop.y() > tCol.height()
                    ? cliffTop.block()
                    : cb.surfaceBlock();

                // Sample ground/aquatic/riparian/meadow/regional/marine vegetation + snow
                int plantCount = 0;
                if (this.proxyFeaturesEnabled && (structOverlay == null || !structOverlay.structMask[colIdx])) {
                    int[] pc = new int[1];
                    StrataSgvkVegetationSampler.sampleColumn(
                        this.terrain,
                        this.seed,
                        bx,
                        bz,
                        tCol,
                        solidTopY,
                        surfaceBiome,
                        biomeHolder,
                        surfaceBlock,
                        cb.isFullWaterCap(),
                        canopyShaded,
                        1,
                        (py, pState) -> {
                            if (py >= minY && py < maxY && pc[0] < sc.plantY.length) {
                                sc.plantY[pc[0]] = py;
                                sc.plantState[pc[0]] = pState;
                                pc[0]++;
                            }
                        }
                    );
                    plantCount = pc[0];
                    vegCount += plantCount;
                }

                // Determine if surface grass/podzol needs SNOWY=true
                boolean hasSnowAbove = false;
                for (int i = 0; i < plantCount; i++) {
                    if (sc.plantY[i] == solidTopY + 1 && sc.plantState[i].is(Blocks.SNOW)) {
                        hasSnowAbove = true;
                        break;
                    }
                }

                // Collect overlay voxels for this column (sorted ascending by Y)
                int ovCount = sc.sortColumnOverlay(colIdx);

                // Emit column terrain spans from minY .. baseTopY (strictly ascending, merging contiguous runs)
                int runStart = minY;
                int runModel = 0;
                int runLight = 0;
                int topClamp = Math.min(baseTopY, maxY - 1);

                // Fast underground collapse:
                // - When SGVK Caves is OFF (default), collapse the entire unseen underground below
                //   surface/cliff strata into a single solid STONE span (eliminating deep Y-scans and
                //   millions of hidden underground quads in VRAM).
                // - When SGVK Caves is ON, preserve full exact caves when present and bedrock/deepslate
                //   layers otherwise.
                int scanStart = minY;
                if (!caves) {
                    int revealDepth = tCol.slope() > 0.35
                        ? Math.max(cb.soilDepthBlocks() + 10, tCol.slope() > 0.8 ? 48 : 24)
                        : Math.max(cb.soilDepthBlocks() + 4, 8);
                    if (this.terrain.settings().isV4OrLater() && this.terrain.wonderAt(bx, bz).present()) {
                        revealDepth = Math.max(revealDepth, 28);
                    }
                    int strataFloor = Math.clamp(solidTopY - revealDepth, minY, topClamp + 1);
                    if (strataFloor > minY) {
                        runStart = minY;
                        runModel = sink.idFor(STONE);
                        runLight = 0;
                        scanStart = strataFloor;
                    }
                } else if (!cb.hasCaveCarving()) {
                    int bedrockTop = Math.min(topClamp + 1, minY + 1);
                    if (bedrockTop > minY) {
                        sink.appendSpan(colIdx, minY, bedrockTop, sink.idFor(BEDROCK), biomeIdx, 0);
                    }
                    int deepTop = Math.min(Math.max(bedrockTop, Math.min(0, solidTopY - cb.soilDepthBlocks() - 6)), topClamp + 1);
                    if (deepTop > bedrockTop) {
                        sink.appendSpan(colIdx, bedrockTop, deepTop, sink.idFor(DEEPSLATE), biomeIdx, 0);
                    }
                    // Keep exact strata & surface near/above ground or cliff faces
                    int strataFloor = Math.min(topClamp + 1, Math.max(deepTop, solidTopY - Math.max(cb.soilDepthBlocks() + 10, tCol.slope() > 0.35 ? 64 : 16)));
                    if (strataFloor > deepTop) {
                        sink.appendSpan(colIdx, deepTop, strataFloor, sink.idFor(STONE), biomeIdx, 0);
                    }
                    scanStart = strataFloor;
                    runStart = scanStart;
                }

                for (int y = scanStart; y <= topClamp; y++) {
                    BlockState st;
                    if (cliffTop != null && y > tCol.height() && y <= cliffTop.y()) {
                        st = cliffTop.block();
                    } else {
                        st = cb.at(y);
                    }
                    if (!caves && y <= solidTopY && st.isAir()) {
                        st = y == solidTopY ? surfaceBlock : cb.rockAt(y);
                    }

                    // Override surface block for snowy property or marine karst pinnacle
                    if (y == solidTopY && hasSnowAbove) {
                        st = StrataSgvkVegetationSampler.withSnowyIfSupported(st, true);
                    }
                    // Check if a submerged plant (seagrass, kelp, waterlogged reed, aquatic flora) replaces water at y
                    // (evaluated BEFORE ice floe & keel overrides so submerged flora never punches holes through ice keels)
                    if (plantCount > 0 && y > solidTopY && y <= tCol.waterLevel()) {
                        for (int i = 0; i < plantCount; i++) {
                            if (sc.plantY[i] == y) {
                                st = sc.plantState[i];
                                break;
                            }
                        }
                    }

                    if (floe.frozen()) {
                        int wl = tCol.waterLevel();
                        if (floe.freeboard() > 0 && y == wl + 1) {
                            st = floe.surfaceBlock();
                        } else if (y == wl) {
                            st = floe.freeboard() > 0 ? Blocks.PACKED_ICE.defaultBlockState() : floe.surfaceBlock();
                        } else if (floe.keelDepth() > 0 && y < wl && y >= wl - floe.keelDepth() && y > solidTopY) {
                            st = (wl - y) >= 2 ? Blocks.BLUE_ICE.defaultBlockState() : Blocks.PACKED_ICE.defaultBlockState();
                        }
                    } else if (frozenCap && y == tCol.waterLevel()) {
                        st = ICE;
                    }

                    if (st.is(Blocks.WATER)) {
                        st = CANONICAL_WATER[st.getValue(net.minecraft.world.level.block.LiquidBlock.LEVEL) & 15];
                    } else if (st.is(Blocks.LAVA)) {
                        st = CANONICAL_LAVA[st.getValue(net.minecraft.world.level.block.LiquidBlock.LEVEL) & 15];
                    }

                    int model = sink.idFor(st);
                    int light = computeNearLight(y, solidTopY, tCol.waterLevel(), underwater, hasLava, canopyShaded, st);
                    if (model != runModel || light != runLight) {
                        if (runModel != 0 && y > runStart) {
                            sink.appendSpan(colIdx, runStart, y, runModel, biomeIdx, runLight);
                        }
                        runStart = y;
                        runModel = model;
                        runLight = light;
                    }
                }
                if (runModel != 0 && topClamp + 1 > runStart) {
                    sink.appendSpan(colIdx, runStart, topClamp + 1, runModel, biomeIdx, runLight);
                }

                int cursorY = topClamp + 1;

                // Emit above-surface plants (grass, tall grass, flowers, regional plants, emergent reeds, lotuses, snow)
                // Only where not occupied by an exact tree trunk/root/structure
                if (plantCount > 0) {
                    // Sort small plant array (typically 1..3 elements)
                    for (int i = 1; i < plantCount; i++) {
                        int ky = sc.plantY[i];
                        BlockState ks = sc.plantState[i];
                        int j = i - 1;
                        while (j >= 0 && sc.plantY[j] > ky) {
                            sc.plantY[j + 1] = sc.plantY[j];
                            sc.plantState[j + 1] = sc.plantState[j];
                            j--;
                        }
                        sc.plantY[j + 1] = ky;
                        sc.plantState[j + 1] = ks;
                    }
                    int plantLight = canopyShaded ? 12 : 15;
                    for (int i = 0; i < plantCount; i++) {
                        int py = sc.plantY[i];
                        if (py < cursorY || py >= maxY) {
                            continue;
                        }
                        if (ovCount > 0 && sc.hasSortedOverlayAt(ovCount, py)) {
                            continue;
                        }
                        int pm = sink.idFor(sc.plantState[i]);
                        if (pm != 0) {
                            sink.appendSpan(colIdx, py, py + 1, pm, biomeIdx, plantLight);
                            cursorY = py + 1;
                        }
                    }
                }

                // Emit structure proxy spans (when column is inside a structure)
                if (structOverlay != null && structOverlay.structMask[colIdx]) {
                    cursorY = emitOverlayPair(sink, colIdx, structOverlay, cursorY, maxY, biomeIdx, 15);
                    continue;
                }

                // Emit exact 3D tree & shrub voxels (merging contiguous identical vertical runs!)
                if (ovCount > 0) {
                    int ovRunStart = -1;
                    int ovRunEnd = -1;
                    int ovRunModel = 0;
                    int ovRunLight = 15;
                    for (int i = 0; i < ovCount; i++) {
                        int vy = sc.sortedY[i];
                        if (vy < cursorY || vy >= maxY) {
                            continue;
                        }
                        BlockState vs = sc.sortedState[i];
                        int vm = sink.idFor(vs);
                        if (vm == 0) {
                            continue;
                        }
                        int vLight = (vy <= solidTopY + 3 && canopyShaded) ? 12 : 15;
                        if (ovRunModel == vm && ovRunLight == vLight && vy == ovRunEnd) {
                            ovRunEnd = vy + 1;
                        } else {
                            if (ovRunModel != 0 && ovRunEnd > ovRunStart) {
                                sink.appendSpan(colIdx, ovRunStart, ovRunEnd, ovRunModel, biomeIdx, ovRunLight);
                            }
                            ovRunStart = vy;
                            ovRunEnd = vy + 1;
                            ovRunModel = vm;
                            ovRunLight = vLight;
                        }
                    }
                    if (ovRunModel != 0 && ovRunEnd > ovRunStart) {
                        sink.appendSpan(colIdx, ovRunStart, ovRunEnd, ovRunModel, biomeIdx, ovRunLight);
                    }
                }
            }
        }

        if (stats != null) {
            stats.recordFeatures(treeVoxels, vegCount);
        }
        } finally {
            if (structOverlay != null) {
                structOverlay.clearRefs(TILE_COLS);
            }
            sc.clearRefs();
            if (sc.voxY.length > 16384) {
                SCRATCH.remove();
            }
        }
    }

    /**
     * Stride >= 2 (LOD 1..N): fast StrataSurfaceProvider + exposed cliff geological strata bands +
     * StrataLodSurfaceDecorator trees/structures + stride=2 shrubs &amp; tall flora.
     */
    private void buildFarTile(
        int x0, int z0, int stride, int lodLevel, int minY, int maxY, SgvkReflect.ColumnSink sink, StrataSgvkCompat.Stats stats
    ) {
        TileScratch sc = SCRATCH.get();
        int unlockedCount = 0;
        for (int col = 0; col < TILE_COLS; col++) {
            boolean locked = sink.isLocked(col);
            sc.locked[col] = locked;
            if (!locked) {
                unlockedCount++;
            }
        }
        if (unlockedCount == 0) {
            return;
        }

        boolean horizonFast = stride >= 8;
        if (horizonFast) {
            TerrainEngine.setHorizonFastMode(true);
        }
        StrataLodSurfaceDecorator.TileOverlay overlay = null;
        try {
            // 1. Sample 32x32 surface grid.
            // - stride >= 8: fused single-pass inside the emit loop below (avoids computing terrain.sample twice!)
            // - stride == 2: exact single center point per unlocked column, caching TerrainEngine.Column for Pass 2
            // - stride == 4: StrataSurfaceProvider.sampleTile (ridge/coast supersampling)
            StrataSurfaceProvider.SurfaceSample[] samples = sc.samples;
            TerrainEngine.Column[] cols = sc.columns;
            int half = stride >> 1;
            if (stride == 2) {
                for (int lz = 0; lz < TILE_SIDE; lz++) {
                    int bz = z0 + lz * stride + half;
                    int row = lz << 5;
                    for (int lx = 0; lx < TILE_SIDE; lx++) {
                        int colIdx = row | lx;
                        if (sc.locked[colIdx]) {
                            samples[colIdx] = null;
                            cols[colIdx] = null;
                            continue;
                        }
                        int bx = x0 + lx * stride + half;
                        TerrainEngine.Column col = this.terrain.sample(bx, bz);
                        cols[colIdx] = col;
                        samples[colIdx] = this.surfaceProvider.sampleFromColumn(bx, bz, col);
                    }
                }
            } else if (!horizonFast) {
                this.surfaceProvider.sampleTile(x0, z0, TILE_SIDE, TILE_SIDE, stride, (lx, lz, bx, bz, sample) -> {
                    samples[(lz << 5) | lx] = sample;
                });
            }

            // 2. Decorate volumetric species trees + structures (stride <= 4); stride >= 8 uses O(1) coarse canopy
            if (this.proxyFeaturesEnabled && stride <= 4) {
                byte detailLevel = (byte) Math.clamp(lodLevel, 0, 12);
                overlay = this.lodDecorator.decorateTile(x0, z0, TILE_SIDE, stride, detailLevel, samples);
            }

        // 3. At stride == 2, also collect FieldShrubs (subsampled to tile columns, promoting 0.5x thin stems)
        if (this.proxyFeaturesEnabled && stride == 2) {
            sc.resetFarShrubs();
            int maxX = x0 + TILE_SIDE * 2 - 1;
            int maxZ = z0 + TILE_SIDE * 2 - 1;
            FieldShrubs.sampleExactTileShrubs(this.terrain, this.seed, x0, z0, maxX, maxZ, (bx, by, bz, state, thinStem) -> {
                if (((bx - x0) & 1) != 0 || ((bz - z0) & 1) != 0 || by < minY || by >= maxY) {
                    return;
                }
                int lx = (bx - x0) >> 1;
                int lz = (bz - z0) >> 1;
                if (lx < 0 || lx >= TILE_SIDE || lz < 0 || lz >= TILE_SIDE) {
                    return;
                }
                int col = (lz << 5) | lx;
                if (sc.locked[col]) {
                    return;
                }
                // Promote thin stems to full oak log blocks so mid-LOD thinning at stride>1 keeps shrubs visible
                BlockState safe = thinStem ? OAK_LOG : state;
                sc.addOverlayVoxelIfEmpty(col, by, safe);
            });
        }

        long vegCount = 0;

        for (int lz = 0; lz < TILE_SIDE; lz++) {
            int cellZ0 = z0 + lz * stride;
            int bz = cellZ0 + half;
            int row = lz << 5;
            for (int lx = 0; lx < TILE_SIDE; lx++) {
                int colIdx = row | lx;
                if (sc.locked[colIdx]) {
                    continue;
                }
                int cellX0 = x0 + lx * stride;
                int bx = cellX0 + half;
                TerrainEngine.Column tCol;
                StrataSurfaceProvider.SurfaceSample sample;
                if (horizonFast) {
                    tCol = this.terrain.sample(bx, bz);
                    sample = this.surfaceProvider.sampleFromColumn(bx, bz, tCol);
                } else {
                    sample = samples[colIdx];
                    if (sample == null) {
                        continue;
                    }
                    tCol = stride == 2 ? cols[colIdx] : this.terrain.sample(bx, bz);
                }
                int biomeIdx = resolveBiomeIdx(sink, bx, bz, tCol, sample.biome(), horizonFast);

                int topSolidY = Math.clamp(sample.topSolidY(), minY, maxY - 1);
                int soilDepth = Math.max(1, sample.soilDepth());
                boolean shaded = overlay != null && overlay.hasUpper(colIdx);

                // Collapsed underground spans for far/mid LODs (no unseen BEDROCK/DEEPSLATE clutter):
                // - stride >= 16: single solid STONE base [minY..topSolidY) + 1-block surface (2 spans total)
                // - stride 2..8: single STONE base + optional folded cliff strata bands on steep slopes
                //                + subsoil (merged into STONE when identical) + 1-block surface
                int cursor = minY;
                int stoneModel = sink.idFor(STONE);
                boolean glacialIceSurface = sample.surfaceBlock().is(Blocks.PACKED_ICE)
                    || sample.surfaceBlock().is(Blocks.BLUE_ICE);
                int iceWallModel = glacialIceSurface ? sink.idFor(sample.surfaceBlock()) : 0;
                if (stride >= 16) {
                    if (glacialIceSurface && topSolidY > cursor) {
                        int iceBot = Math.max(cursor, topSolidY - 22);
                        if (iceBot > cursor) {
                            sink.appendSpan(colIdx, cursor, iceBot, stoneModel, biomeIdx, 0);
                            cursor = iceBot;
                        }
                        if (topSolidY > cursor) {
                            sink.appendSpan(colIdx, cursor, topSolidY, iceWallModel, biomeIdx, 15);
                            cursor = topSolidY;
                        }
                    } else if (topSolidY > cursor) {
                        sink.appendSpan(colIdx, cursor, topSolidY, stoneModel, biomeIdx, 0);
                        cursor = topSolidY;
                    }
                } else {
                    int subsoilBot = Math.max(minY, topSolidY - soilDepth + 1);
                    int subModel = sink.idFor(sample.subsurfaceBlock());
                    if (glacialIceSurface && topSolidY > cursor) {
                        int iceBot = Math.max(cursor, topSolidY - 20);
                        if (iceBot > cursor) {
                            sink.appendSpan(colIdx, cursor, iceBot, stoneModel, biomeIdx, 0);
                            cursor = iceBot;
                        }
                        if (topSolidY > cursor) {
                            sink.appendSpan(colIdx, cursor, topSolidY, iceWallModel, biomeIdx, 15);
                            cursor = topSolidY;
                        }
                    } else if (subsoilBot > cursor) {
                        if (sample.slope() >= 0.42 && topSolidY >= 78) {
                            int bandStart = Math.max(cursor, subsoilBot - 72);
                            if (bandStart > cursor) {
                                sink.appendSpan(colIdx, cursor, bandStart, stoneModel, biomeIdx, 0);
                                cursor = bandStart;
                            }
                            int stepY = stride <= 4 ? 4 : 8;
                            int runStart = cursor;
                            int runModel = sink.idFor(ColumnBlocks.bedrockAt(this.terrain, bx, cursor, bz, tCol));
                            for (int y = cursor + stepY; y < subsoilBot; y += stepY) {
                                int m = sink.idFor(ColumnBlocks.bedrockAt(this.terrain, bx, y, bz, tCol));
                                if (m != runModel) {
                                    if (runModel != 0 && y > runStart) {
                                        sink.appendSpan(colIdx, runStart, y, runModel, biomeIdx, 15);
                                    }
                                    runStart = y;
                                    runModel = m;
                                }
                            }
                            if (runModel != 0 && subsoilBot > runStart) {
                                sink.appendSpan(colIdx, runStart, subsoilBot, runModel, biomeIdx, 15);
                            }
                            cursor = subsoilBot;
                        } else if (subModel == stoneModel) {
                            if (topSolidY > cursor) {
                                sink.appendSpan(colIdx, cursor, topSolidY, stoneModel, biomeIdx, 0);
                                cursor = topSolidY;
                            }
                        } else {
                            sink.appendSpan(colIdx, cursor, subsoilBot, stoneModel, biomeIdx, 0);
                            cursor = subsoilBot;
                        }
                    }

                    // Emit subsoil (if not already merged into the STONE base)
                    if (topSolidY > cursor) {
                        sink.appendSpan(colIdx, cursor, topSolidY, subModel, biomeIdx, 0);
                        cursor = topSolidY;
                    }
                }

                // Emit surface block
                Holder<Biome> farBiomeHolder = this.biomeHolders.getOrDefault(sample.biome(), this.fallbackBiome);
                boolean snowy = !sample.hasLiquid() && StrataSgvkVegetationSampler.shouldSnowOnColumn(
                    this.terrain, bx, bz, tCol, topSolidY, sample.biome(), farBiomeHolder, sample.surfaceBlock());
                BlockState surf = StrataSgvkVegetationSampler.withSnowyIfSupported(sample.surfaceBlock(), snowy);
                int surfLight = sample.hasLiquid()
                    ? Math.max(2, 15 - Math.max(1, sample.liquidTopY() - topSolidY) * 2)
                    : (shaded ? 12 : 15);
                if (topSolidY + 1 > cursor && topSolidY + 1 <= maxY) {
                    sink.appendSpan(colIdx, topSolidY, topSolidY + 1, sink.idFor(surf), biomeIdx, surfLight);
                    cursor = topSolidY + 1;
                }

                // Emit liquid / lava / frozen ice cap
                if (sample.hasLiquid() && sample.liquidTopY() > topSolidY) {
                    int liqTopExcl = Math.min(sample.liquidTopY() + 1, maxY);
                    boolean isLava = sample.liquidBlock().is(Blocks.LAVA);
                    int liqLight = isLava ? (15 << 4 | 15) : 15;
                    if (sample.frozenLiquidCap() && !isLava && liqTopExcl > cursor) {
                        RegionalIce.FloeSample farFloe = this.terrain.settings().isV4OrLater() && tCol.seaWater()
                            ? RegionalIce.sampleFloe(this.terrain, this.seed, bx, bz, tCol)
                            : RegionalIce.FloeSample.NONE;
                        if (farFloe.frozen()) {
                            int keelTop = Math.max(cursor, liqTopExcl - 1 - farFloe.keelDepth());
                            if (keelTop > cursor) {
                                sink.appendSpan(colIdx, cursor, keelTop, sink.idFor(sample.liquidBlock()), biomeIdx, 11);
                            }
                            if (farFloe.freeboard() > 0 && liqTopExcl < maxY) {
                                sink.appendSpan(colIdx, keelTop, liqTopExcl, sink.idFor(Blocks.PACKED_ICE.defaultBlockState()), biomeIdx, 15);
                                sink.appendSpan(colIdx, liqTopExcl, liqTopExcl + 1, sink.idFor(farFloe.surfaceBlock()), biomeIdx, 15);
                                liqTopExcl++;
                            } else {
                                sink.appendSpan(colIdx, keelTop, liqTopExcl, sink.idFor(farFloe.surfaceBlock()), biomeIdx, 15);
                            }
                        } else if (!this.terrain.settings().isV4OrLater() || !tCol.seaWater()) {
                            if (liqTopExcl - 1 > cursor) {
                                sink.appendSpan(colIdx, cursor, liqTopExcl - 1, sink.idFor(sample.liquidBlock()), biomeIdx, 11);
                            }
                            sink.appendSpan(colIdx, liqTopExcl - 1, liqTopExcl, sink.idFor(ICE), biomeIdx, 15);
                        } else {
                            // In v4+, if sub-corner supersampling saw ice but center sea column is open water, keep open water cleanly
                            sink.appendSpan(colIdx, cursor, liqTopExcl, sink.idFor(sample.liquidBlock()), biomeIdx, liqLight);
                        }
                    } else if (liqTopExcl > cursor) {
                        sink.appendSpan(colIdx, cursor, liqTopExcl, sink.idFor(sample.liquidBlock()), biomeIdx, liqLight);
                    }
                    cursor = Math.max(cursor, liqTopExcl);
                }

                // Mid-LOD (stride == 2) tall flora, reeds, snow layer & shrubs
                if (this.proxyFeaturesEnabled && stride == 2 && (overlay == null || !overlay.structMask[colIdx])) {
                    if (overlay == null || !overlay.hasLower(colIdx)) {
                        int[] curRef = new int[]{cursor};
                        int[] vc = new int[1];
                        StrataSgvkVegetationSampler.sampleColumn(
                            this.terrain,
                            this.seed,
                            bx,
                            bz,
                            tCol,
                            topSolidY,
                            sample.biome(),
                            farBiomeHolder,
                            sample.surfaceBlock(),
                            true,
                            shaded,
                            2,
                            (py, pState) -> {
                                if (py >= curRef[0] && py < maxY) {
                                    int pm = sink.idFor(pState);
                                    if (pm != 0) {
                                        sink.appendSpan(colIdx, py, py + 1, pm, biomeIdx, shaded ? 12 : 15);
                                        curRef[0] = py + 1;
                                        vc[0]++;
                                    }
                                }
                            }
                        );
                        cursor = curRef[0];
                        vegCount += vc[0];
                    }
                    int shCount = sc.sortColumnOverlay(colIdx);
                    if (shCount > 0 && (overlay == null || !overlay.hasLower(colIdx))) {
                        for (int i = 0; i < shCount; i++) {
                            int vy = sc.sortedY[i];
                            if (vy >= cursor && vy < maxY) {
                                int sm = sink.idFor(sc.sortedState[i]);
                                if (sm != 0) {
                                    sink.appendSpan(colIdx, vy, vy + 1, sm, biomeIdx, 15);
                                    cursor = vy + 1;
                                }
                            }
                        }
                    }
                } else if (snowy && cursor < maxY && (overlay == null || !overlay.hasLower(colIdx))) {
                    sink.appendSpan(colIdx, cursor, cursor + 1, sink.idFor(Blocks.SNOW.defaultBlockState()), biomeIdx, 15);
                    cursor++;
                }

                // Emit volumetric trees / structures from StrataLodSurfaceDecorator
                if (overlay != null) {
                    emitOverlayPair(sink, colIdx, overlay, cursor, maxY, biomeIdx, 15);
                } else if (this.proxyFeaturesEnabled && stride >= 8) {
                    int[] curRef = new int[]{cursor};
                    this.lodDecorator.decorateCoarseColumn(cellX0, cellZ0, stride, sample, tCol, (lBot, lTop, lBlock, uBot, uTop, uBlock) -> {
                        if (lBot != StrataLodSurfaceDecorator.EMPTY_Y && lBlock != null) {
                            int b = Math.max(curRef[0], lBot);
                            int t = Math.min(maxY, lTop);
                            if (t > b) {
                                sink.appendSpan(colIdx, b, t, sink.idFor(lBlock), biomeIdx, 15);
                                curRef[0] = t;
                            }
                        }
                        if (uBot != StrataLodSurfaceDecorator.EMPTY_Y && uBlock != null) {
                            int b = Math.max(curRef[0], uBot);
                            int t = Math.min(maxY, uTop);
                            if (t > b) {
                                sink.appendSpan(colIdx, b, t, sink.idFor(uBlock), biomeIdx, 15);
                                curRef[0] = t;
                            }
                        }
                    });
                }
            }
        }

        if (stats != null && vegCount > 0) {
            stats.recordFeatures(0, vegCount);
        }
        } finally {
            if (overlay != null) {
                overlay.clearRefs(TILE_COLS);
            }
            sc.clearRefs();
            if (sc.voxY.length > 16384) {
                SCRATCH.remove();
            }
            if (horizonFast) {
                TerrainEngine.setHorizonFastMode(false);
            }
        }
    }

    private static int emitOverlayPair(
        SgvkReflect.ColumnSink sink,
        int colIdx,
        StrataLodSurfaceDecorator.TileOverlay overlay,
        int cursorY,
        int maxY,
        int biomeIdx,
        int light
    ) {
        int cur = cursorY;
        if (overlay.hasLower(colIdx)) {
            int b = Math.max(cur, overlay.lowerBot[colIdx]);
            int t = Math.min(maxY, overlay.lowerTop[colIdx]);
            if (t > b) {
                int m = sink.idFor(overlay.lowerBlock[colIdx]);
                if (m != 0) {
                    sink.appendSpan(colIdx, b, t, m, biomeIdx, light);
                    cur = t;
                }
            }
        }
        if (overlay.hasUpper(colIdx)) {
            int b = Math.max(cur, overlay.upperBot[colIdx]);
            int t = Math.min(maxY, overlay.upperTop[colIdx]);
            if (t > b) {
                int m = sink.idFor(overlay.upperBlock[colIdx]);
                if (m != 0) {
                    sink.appendSpan(colIdx, b, t, m, biomeIdx, light);
                    cur = t;
                }
            }
        }
        return cur;
    }

    private int resolveBiomeIdx(SgvkReflect.ColumnSink sink, int x, int z, TerrainEngine.Column col) {
        BiomeKind surfaceBiome = BiomeTransitions.resolveSurfaceBiome(this.terrain, this.seed, x, z, col);
        return resolveBiomeIdx(sink, x, z, col, surfaceBiome, false);
    }

    private int resolveBiomeIdx(
        SgvkReflect.ColumnSink sink, int x, int z, TerrainEngine.Column col, BiomeKind surfaceBiome, boolean horizonFast
    ) {
        Holder<Biome> holder = this.biomeHolders.getOrDefault(surfaceBiome, this.fallbackBiome);
        if (holder == null) {
            return 0;
        }
        int baseSlot = sink.biomeBaseSlot(holder);
        if (this.serverMode) {
            // Dedicated servers only serialize biome Holders (client colormaps are all-zero on dedicated servers)
            return baseSlot;
        }
        int qx = x & ~31;
        int qz = z & ~31;
        double steppeW = this.legacySteppeTint ? RegionalHabitat.steppeYellowing(this.terrain, this.seed, qx, qz) : 0.0;
        double glacialW = this.terrain.settings().isV4OrLater() && col.waterLevel() > col.height()
            ? Math.round(this.terrain.glacialWaterTintWeight(x, z, col) * 4.0) * 0.25
            : 0.0;
        if (steppeW > 0.05 || glacialW > 0.05) {
            Biome b = holder.value();
            int grass = steppeW > 0.05 ? RegionalAtmospherePalette.tintSteppeGrass(b.getGrassColor(qx, qz), steppeW) : b.getGrassColor(qx, qz);
            int foliage = steppeW > 0.05 ? RegionalAtmospherePalette.tintSteppeFoliage(b.getFoliageColor(), steppeW) : b.getFoliageColor();
            int water = glacialW > 0.05 ? RegionalAtmospherePalette.tintGlacialWater(b.getWaterColor(), glacialW) : b.getWaterColor();
            return sink.biomeDirectSlot(holder, grass, foliage, water);
        }
        if (horizonFast) {
            return baseSlot;
        }
        return sink.biomeSlotAt(holder, baseSlot, x, z);
    }

    private boolean isFrozenWater(int x, int z, TerrainEngine.Column col) {
        if (this.terrain.settings().isV4OrLater() && this.terrain.wonderAt(x, z).present()) {
            return false;
        }
        BiomeKind b = col.biome();
        boolean forecast = (this.terrain.settings().regionalIdentityEnabled() && col.lake())
            || (this.terrain.settings().oceanReworkEnabled() && col.seaWater());
        return forecast
            ? RegionalIce.kind(this.terrain, this.seed, x, z, col) != RegionalIce.Kind.NONE
            : (b == BiomeKind.FROZEN_OCEAN || b == BiomeKind.FROZEN_RIVER || (col.temperature() < -0.58 && col.lake()));
    }

    private static int computeNearLight(
        int y, int solidTopY, int waterLevel, boolean underwater, boolean hasLava, boolean canopyShaded, BlockState state
    ) {
        if (state.is(Blocks.LAVA) || state.is(Blocks.MAGMA_BLOCK)) {
            return (15 << 4) | 15;
        }
        if (state.is(Blocks.GLOW_LICHEN)) {
            return (7 << 4);
        }
        if (y > solidTopY) {
            if (hasLava) {
                return (15 << 4) | 15;
            }
            if (underwater) {
                int depth = Math.max(0, waterLevel - y);
                return Math.max(2, 15 - depth * 2);
            }
            return canopyShaded ? 12 : 15;
        }
        if (y == solidTopY) {
            if (underwater) {
                int depth = Math.max(1, waterLevel - solidTopY);
                return Math.max(2, 15 - depth * 2);
            }
            return canopyShaded ? 12 : 15;
        }
        // Subsurface / cave walls
        int below = solidTopY - y;
        return below <= 2 ? (canopyShaded ? 10 : 12) : 0;
    }

    private static Map<BiomeKind, Holder<Biome>> resolveBiomeHolders(Registry<Biome> registry) {
        EnumMap<BiomeKind, Holder<Biome>> map = new EnumMap<>(BiomeKind.class);
        for (BiomeKind kind : BiomeKind.values()) {
            ResourceKey<Biome> key = ResourceKey.create(Registries.BIOME, Identifier.parse(kind.id()));
            registry.get(key).ifPresent(h -> map.put(kind, h));
        }
        return map;
    }

    /**
     * Reusable per-thread scratch space for building 32x32 tiles with near-zero GC churn.
     */
    private static final class TileScratch {
        final boolean[] locked = new boolean[TILE_COLS];
        final boolean[] canopyShaded = new boolean[TILE_COLS];
        final StrataSurfaceProvider.SurfaceSample[] samples = new StrataSurfaceProvider.SurfaceSample[TILE_COLS];
        final TerrainEngine.Column[] columns = new TerrainEngine.Column[TILE_COLS];

        // Linked-list overlay voxel pool per column (for exact stride=1 trees & shrubs)
        final int[] head = new int[TILE_COLS];
        int[] next = new int[8192];
        int[] voxY = new int[8192];
        BlockState[] voxState = new BlockState[8192];
        boolean[] voxLeaves = new boolean[8192];
        int voxCount;

        // Per-column sorted scratch
        int[] sortedY = new int[128];
        BlockState[] sortedState = new BlockState[128];

        // Per-column vegetation scratch
        final int[] plantY = new int[16];
        final BlockState[] plantState = new BlockState[16];

        void resetNear() {
            Arrays.fill(this.canopyShaded, false);
            Arrays.fill(this.head, -1);
            this.voxCount = 0;
        }

        void resetFarShrubs() {
            Arrays.fill(this.head, -1);
            this.voxCount = 0;
        }

        void clearRefs() {
            Arrays.fill(this.samples, null);
            Arrays.fill(this.columns, null);
            if (this.voxCount > 0) {
                Arrays.fill(this.voxState, 0, Math.min(this.voxCount, this.voxState.length), null);
            }
            Arrays.fill(this.sortedState, null);
            Arrays.fill(this.plantState, null);
            this.voxCount = 0;
        }

        void addOverlayVoxel(int col, int y, BlockState state, boolean leaves) {
            // Solid wood overrides leaves at the same (col, y); leaves never overwrite wood
            for (int e = this.head[col]; e != -1; e = this.next[e]) {
                if (this.voxY[e] == y) {
                    if (!leaves && this.voxLeaves[e]) {
                        this.voxState[e] = state;
                        this.voxLeaves[e] = false;
                    }
                    return;
                }
            }
            pushOverlay(col, y, state, leaves);
        }

        void addOverlayVoxelIfEmpty(int col, int y, BlockState state) {
            for (int e = this.head[col]; e != -1; e = this.next[e]) {
                if (this.voxY[e] == y) {
                    return;
                }
            }
            pushOverlay(col, y, state, true);
        }

        private void pushOverlay(int col, int y, BlockState state, boolean leaves) {
            int idx = this.voxCount++;
            if (idx >= this.voxY.length) {
                int grow = this.voxY.length << 1;
                this.next = Arrays.copyOf(this.next, grow);
                this.voxY = Arrays.copyOf(this.voxY, grow);
                this.voxState = Arrays.copyOf(this.voxState, grow);
                this.voxLeaves = Arrays.copyOf(this.voxLeaves, grow);
            }
            this.voxY[idx] = y;
            this.voxState[idx] = state;
            this.voxLeaves[idx] = leaves;
            this.next[idx] = this.head[col];
            this.head[col] = idx;
        }

        int sortColumnOverlay(int col) {
            int n = 0;
            for (int e = this.head[col]; e != -1; e = this.next[e]) {
                if (n >= this.sortedY.length) {
                    int grow = this.sortedY.length << 1;
                    this.sortedY = Arrays.copyOf(this.sortedY, grow);
                    this.sortedState = Arrays.copyOf(this.sortedState, grow);
                }
                this.sortedY[n] = this.voxY[e];
                this.sortedState[n] = this.voxState[e];
                n++;
            }
            // Insertion sort (almost always <= 32 entries per column)
            for (int i = 1; i < n; i++) {
                int ky = this.sortedY[i];
                BlockState ks = this.sortedState[i];
                int j = i - 1;
                while (j >= 0 && this.sortedY[j] > ky) {
                    this.sortedY[j + 1] = this.sortedY[j];
                    this.sortedState[j + 1] = this.sortedState[j];
                    j--;
                }
                this.sortedY[j + 1] = ky;
                this.sortedState[j + 1] = ks;
            }
            return n;
        }

        boolean hasSortedOverlayAt(int count, int y) {
            int lo = 0;
            int hi = count - 1;
            while (lo <= hi) {
                int mid = (lo + hi) >>> 1;
                int v = this.sortedY[mid];
                if (v == y) {
                    return true;
                }
                if (v < y) {
                    lo = mid + 1;
                } else {
                    hi = mid - 1;
                }
            }
            return false;
        }
    }
}
