package dev.stratafront.compat.dh;

import com.seibel.distanthorizons.api.DhApi;
import com.seibel.distanthorizons.api.enums.EDhApiDetailLevel;
import com.seibel.distanthorizons.api.enums.worldGeneration.EDhApiDistantGeneratorMode;
import com.seibel.distanthorizons.api.enums.worldGeneration.EDhApiGeneratorPlan;
import com.seibel.distanthorizons.api.enums.worldGeneration.EDhApiWorldGenerationStep;
import com.seibel.distanthorizons.api.enums.worldGeneration.EDhApiWorldGeneratorReturnType;
import com.seibel.distanthorizons.api.interfaces.block.IDhApiBiomeWrapper;
import com.seibel.distanthorizons.api.interfaces.block.IDhApiBlockStateWrapper;
import com.seibel.distanthorizons.api.interfaces.override.worldGenerator.IDhApiWorldGenerator;
import com.seibel.distanthorizons.api.interfaces.world.IDhApiLevelWrapper;
import com.seibel.distanthorizons.api.objects.data.DhApiTerrainDataPoint;
import com.seibel.distanthorizons.api.objects.data.IDhApiFullDataSource;
import dev.stratafront.Stratafront;
import dev.stratafront.terrain.BiomeKind;
import dev.stratafront.terrain.TerrainEngine;
import dev.stratafront.world.StrataSurfaceProvider;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import net.minecraft.core.Holder;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Optional Distant Horizons 3.3.4 {@link IDhApiWorldGenerator} override backed by
 * {@link StrataSurfaceProvider}.
 *
 * <p>Contract facts verified from DH 3.3.4 bytecode:
 * <ul>
 *   <li>{@code FullDataSourceV2.setApiDataPointColumn} passes {@code minYOffset = 0} into
 *       {@code LodDataBuilder.convertApiDataPointListToPackedLongArray}, so {@code bottomYBlockPos}
 *       and {@code topYBlockPos} MUST be 0-based relative to {@code level.getMinY()}
 *       ({@code relY = worldY - minY}, half-open {@code [bottomY, topY)}).</li>
 *   <li>{@code FullDataPointUtil.encode} stores both {@code bottomY} and {@code height} in 12 bits
 *       ({@code 0..4095}). Any level with {@code height > 4096} (e.g. Olympus 6K = 6144) wraps
 *       modulo 4096 and is explicitly rejected at registration instead of silently clipping peaks.
 *       For height == 4096 (Abyss 4K), every individual span must stay {@code <= 4095} with distinct
 *       adjacent block IDs so DH's span merger never creates a 4096-tall span.</li>
 *   <li>Horizontal world block coordinate for column {@code (relX, relZ)} is
 *       {@code (chunkPosMinX * 16) + relX * (1 << dataDetailLevel)}.</li>
 * </ul>
 */
public final class StrataDhWorldGenerator implements IDhApiWorldGenerator {
    /** Maximum vertical dimension height representable without 12-bit bottomY wrap in DH 3.3.4. */
    public static final int MAX_DH_SAFE_HEIGHT = 4096;
    /** Maximum height of any single encoded datapoint span in DH 3.3.4 (12-bit unsigned mask = 4095). */
    public static final int MAX_DH_SINGLE_SPAN = 4095;

    private static final BlockState BEDROCK = Blocks.BEDROCK.defaultBlockState();
    private static final BlockState DEEPSLATE = Blocks.DEEPSLATE.defaultBlockState();
    private static final BlockState STONE = Blocks.STONE.defaultBlockState();
    private static final BlockState ICE = Blocks.ICE.defaultBlockState();
    private static final boolean PROXY_FEATURES_ENABLED =
        !"false".equalsIgnoreCase(System.getProperty("stratafront.dh.proxyFeatures", "true"));
    private static final ThreadLocal<StrataSurfaceProvider.SurfaceSample[]> SAMPLE_POOL =
        ThreadLocal.withInitial(() -> new StrataSurfaceProvider.SurfaceSample[64 * 64]);

    private final IDhApiLevelWrapper levelWrapper;
    private final StrataSurfaceProvider provider;
    private final StrataDhDiagnostics diagnostics;
    private final StrataDhSurfaceDecorator decorator;
    private final int levelMinY;
    private final int levelHeight;
    private final Map<BiomeKind, Holder<Biome>> biomeHolders;
    private final Holder<Biome> fallbackBiomeHolder;
    private final AtomicBoolean closed = new AtomicBoolean(false);
    private final AtomicBoolean warnedBlockFallback = new AtomicBoolean(false);
    private final AtomicBoolean warnedBiomeFallback = new AtomicBoolean(false);

    private final ConcurrentHashMap<BlockState, IDhApiBlockStateWrapper> blockCache = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<BiomeKind, IDhApiBiomeWrapper> biomeCache = new ConcurrentHashMap<>();

    public StrataDhWorldGenerator(
        IDhApiLevelWrapper levelWrapper,
        ServerLevel serverLevel,
        TerrainEngine terrain,
        StrataSurfaceProvider provider,
        StrataDhDiagnostics diagnostics
    ) {
        this.levelWrapper = Objects.requireNonNull(levelWrapper, "levelWrapper");
        this.provider = Objects.requireNonNull(provider, "provider");
        this.diagnostics = Objects.requireNonNull(diagnostics, "diagnostics");
        this.levelMinY = provider.identity().bounds().minY();
        this.levelHeight = provider.identity().bounds().height();

        if (!isHeightSupported(levelHeight)) {
            throw new IllegalArgumentException(
                "DH 3.3.4 12-bit FullDataPointUtil cannot safely encode level height " + levelHeight
                    + " (max supported: " + MAX_DH_SAFE_HEIGHT + ")");
        }

        Registry<Biome> biomeRegistry = serverLevel.registryAccess().lookupOrThrow(Registries.BIOME);
        EnumMap<BiomeKind, Holder<Biome>> resolved = new EnumMap<>(BiomeKind.class);
        for (BiomeKind kind : BiomeKind.values()) {
            ResourceKey<Biome> key = ResourceKey.create(Registries.BIOME, Identifier.parse(kind.id()));
            biomeRegistry.get(key).ifPresent(holder -> resolved.put(kind, holder));
        }
        this.biomeHolders = Map.copyOf(resolved);
        this.fallbackBiomeHolder = resolved.getOrDefault(
            BiomeKind.PLAINS,
            biomeRegistry.get(ResourceKey.create(Registries.BIOME, Identifier.withDefaultNamespace("plains")))
                .orElseThrow()
        );
        this.decorator = (PROXY_FEATURES_ENABLED && terrain != null)
            ? new StrataDhSurfaceDecorator(serverLevel, terrain, this.biomeHolders, this.fallbackBiomeHolder)
            : null;
    }

    public static boolean isHeightSupported(int height) {
        return height > 0 && height <= MAX_DH_SAFE_HEIGHT;
    }

    @Override
    public byte getSmallestDataDetailLevel() {
        return EDhApiDetailLevel.BLOCK.detailLevel;
    }

    @Override
    public byte getLargestDataDetailLevel() {
        EDhApiGeneratorPlan plan = StrataDhCompat.readGeneratorPlan();
        if (plan != null && !plan.surfaceGenEnabled) {
            return EDhApiDetailLevel.BLOCK.detailLevel;
        }
        return (byte) (EDhApiDetailLevel.BLOCK.detailLevel + 12);
    }

    @Override
    public EDhApiWorldGeneratorReturnType getReturnType() {
        return EDhApiWorldGeneratorReturnType.API_DATA_SOURCES;
    }

    @Override
    public boolean runApiValidation() {
        return false;
    }

    @Override
    public void preGeneratorTaskStart() {
        // Pure deterministic terrain reads need no main-thread pre-tick.
    }

    @Override
    public CompletableFuture<Void> generateLod(
        int chunkPosMinX,
        int chunkPosMinZ,
        int posX,
        int posZ,
        byte dataDetailLevel,
        IDhApiFullDataSource pooledFullDataSource,
        EDhApiDistantGeneratorMode generatorMode,
        ExecutorService worldGeneratorThreadPool,
        Consumer<IDhApiFullDataSource> resultConsumer
    ) {
        diagnostics.recordGenerateLodEntry();
        if (closed.get() || provider.isClosed()) {
            diagnostics.recordTileCancelled();
            return CompletableFuture.completedFuture(null);
        }
        EDhApiGeneratorPlan plan = StrataDhCompat.readGeneratorPlan();
        if (plan == EDhApiGeneratorPlan.DISABLED) {
            diagnostics.recordSkippedDisabled();
            return CompletableFuture.completedFuture(null);
        }

        final int width = pooledFullDataSource.getWidthInDataColumns();
        final int stepBlocks = 1 << Math.max(0, dataDetailLevel);
        final int originBlockX = chunkPosMinX * 16;
        final int originBlockZ = chunkPosMinZ * 16;
        final EDhApiWorldGenerationStep targetStep = resolveGenerationStep(plan, dataDetailLevel);

        if (diagnostics.shouldLogInitialRequest() || StrataDhDiagnostics.VERBOSE_LOG) {
            Stratafront.LOGGER.info(
                "[StrataFront DH] generateLod origin=({},{}) width={} step={} detail={} plan={} mode={} stepOut={} closed={}",
                originBlockX, originBlockZ, width, stepBlocks, dataDetailLevel, plan, generatorMode, targetStep, closed.get()
            );
        }

        return CompletableFuture.runAsync(() -> {
            if (closed.get() || provider.isClosed() || Thread.currentThread().isInterrupted()) {
                diagnostics.recordTileCancelled();
                return;
            }
            long startNs = System.nanoTime();
            try {
                IDhApiBlockStateWrapper airWrapper = DhApi.Delayed.wrapperFactory.getAirBlockStateWrapper();
                IDhApiBlockStateWrapper bedrockWrapper = wrapBlock(BEDROCK);
                IDhApiBlockStateWrapper deepslateWrapper = wrapBlock(DEEPSLATE);
                IDhApiBlockStateWrapper stoneWrapper = wrapBlock(STONE);
                IDhApiBlockStateWrapper iceWrapper = wrapBlock(ICE);
                List<DhApiTerrainDataPoint> column = new ArrayList<>(12);
                int totalCols = width * width;
                StrataSurfaceProvider.SurfaceSample[] samples = SAMPLE_POOL.get();
                if (samples.length < totalCols) {
                    samples = new StrataSurfaceProvider.SurfaceSample[totalCols];
                    SAMPLE_POOL.set(samples);
                }
                final StrataSurfaceProvider.SurfaceSample[] tileSamples = samples;
                StrataDhSurfaceDecorator.TileOverlay overlay = null;
                try {

                boolean completed = provider.sampleTile(
                    originBlockX, originBlockZ, width, width, stepBlocks,
                    (lx, lz, bx, bz, sample) -> {
                        tileSamples[lz * width + lx] = sample;
                    }
                );

                if (!completed || closed.get() || provider.isClosed() || Thread.currentThread().isInterrupted()) {
                    diagnostics.recordTileCancelled();
                    return;
                }

                if (this.decorator != null && dataDetailLevel <= 5) {
                    overlay = this.decorator.decorateTile(
                        originBlockX, originBlockZ, width, stepBlocks, dataDetailLevel, tileSamples
                    );
                    if (closed.get() || provider.isClosed() || Thread.currentThread().isInterrupted()) {
                        diagnostics.recordTileCancelled();
                        return;
                    }
                }

                for (int lz = 0; lz < width; lz++) {
                    if (closed.get() || Thread.currentThread().isInterrupted()) {
                        diagnostics.recordTileCancelled();
                        return;
                    }
                    int row = lz * width;
                    for (int lx = 0; lx < width; lx++) {
                        int idx = row + lx;
                        StrataSurfaceProvider.SurfaceSample sample = tileSamples[idx];
                        if (sample == null) {
                            continue;
                        }
                        IDhApiBiomeWrapper biomeWrapper = wrapBiome(sample.biome());
                        boolean hasLow = overlay != null && overlay.hasLower(idx);
                        boolean hasHigh = overlay != null && overlay.hasUpper(idx);
                        if (hasLow || hasHigh) {
                            buildRelativeColumnWithOverlay(
                                sample, levelMinY, levelHeight,
                                biomeWrapper, airWrapper, bedrockWrapper, deepslateWrapper, stoneWrapper, iceWrapper,
                                wrapBlock(sample.surfaceBlock()),
                                wrapBlock(sample.subsurfaceBlock()),
                                sample.hasLiquid() ? wrapBlock(sample.liquidBlock()) : airWrapper,
                                sample.hasLiquid() && sample.liquidBlock().is(Blocks.LAVA) ? 15 : 0,
                                hasLow ? overlay.lowerBot[idx] : Integer.MIN_VALUE,
                                hasLow ? overlay.lowerTop[idx] : Integer.MIN_VALUE,
                                hasLow ? wrapBlock(overlay.lowerBlock[idx]) : null,
                                hasHigh ? overlay.upperBot[idx] : Integer.MIN_VALUE,
                                hasHigh ? overlay.upperTop[idx] : Integer.MIN_VALUE,
                                hasHigh ? wrapBlock(overlay.upperBlock[idx]) : null,
                                column
                            );
                        } else {
                            buildRelativeColumn(
                                sample, levelMinY, levelHeight,
                                biomeWrapper, airWrapper, bedrockWrapper, deepslateWrapper, stoneWrapper, iceWrapper,
                                wrapBlock(sample.surfaceBlock()),
                                wrapBlock(sample.subsurfaceBlock()),
                                sample.hasLiquid() ? wrapBlock(sample.liquidBlock()) : airWrapper,
                                sample.hasLiquid() && sample.liquidBlock().is(Blocks.LAVA) ? 15 : 0,
                                column
                            );
                        }
                        pooledFullDataSource.setApiDataPointColumn(lx, lz, targetStep, column);
                    }
                }

                diagnostics.addSurfaceQueries(totalCols);
                if (overlay != null) {
                    diagnostics.addTreesPlaced(overlay.treesPlaced);
                    diagnostics.addStructuresPlaced(overlay.structuresPlaced);
                }
                resultConsumer.accept(pooledFullDataSource);
                diagnostics.recordTileFilled(System.nanoTime() - startNs);
                } finally {
                    if (tileSamples.length > 8192) {
                        SAMPLE_POOL.remove();
                    } else {
                        java.util.Arrays.fill(tileSamples, 0, totalCols, null);
                    }
                    if (overlay != null) {
                        overlay.clearRefs(totalCols);
                    }
                }
            } catch (Throwable t) {
                if (closed.get() || provider.isClosed()) {
                    diagnostics.recordTileCancelled();
                } else {
                    diagnostics.recordTileError();
                    Stratafront.LOGGER.error(
                        "[StrataFront DH] Failed generating surface tile at ({},{}) detail={}",
                        originBlockX, originBlockZ, dataDetailLevel, t
                    );
                }
            }
        }, worldGeneratorThreadPool);
    }

    /**
     * Chooses the DH generation step matching {@code GeneratedFullDataSourceProvider}'s expectations:
     * <ul>
     *   <li>{@code SURFACE_ONLY}: {@link EDhApiWorldGenerationStep#SURFACE} at all detail levels.</li>
     *   <li>{@code SURFACE_THEN_CHUNKS}: {@link EDhApiWorldGenerationStep#SURFACE} for coarse levels
     *       ({@code detail > 0}) and {@link EDhApiWorldGenerationStep#FEATURES} at {@code detail == 0}
     *       so DH considers the distant column satisfied while still allowing real loaded chunks
     *       ({@link EDhApiWorldGenerationStep#LIGHT}) to overwrite it immediately.</li>
     * </ul>
     */
    static EDhApiWorldGenerationStep resolveGenerationStep(EDhApiGeneratorPlan plan, byte dataDetailLevel) {
        if (plan == EDhApiGeneratorPlan.SURFACE_THEN_CHUNKS && dataDetailLevel <= 0) {
            return EDhApiWorldGenerationStep.FEATURES;
        }
        return EDhApiWorldGenerationStep.SURFACE;
    }

    /**
     * Builds a gap-free, 0-based relative-Y column ({@code [0 .. levelHeight)}) safe for DH 3.3.4's
     * 12-bit {@code FullDataPointUtil} encoding (every single span height {@code <= 4095} with
     * distinct adjacent block types so DH's span merger never combines adjacent spans to 4096).
     *
     * <p>Exposed package-privately so unit tests can verify exact round-tripping through DH 3.3.4's
     * {@code FullDataSourceV2} and {@code FullDataPointUtil} at offsets 4094, 4095, and 4096.</p>
     */
    static void buildRelativeColumn(
        StrataSurfaceProvider.SurfaceSample sample,
        int minY,
        int levelHeight,
        IDhApiBiomeWrapper biome,
        IDhApiBlockStateWrapper air,
        IDhApiBlockStateWrapper bedrock,
        IDhApiBlockStateWrapper deepslate,
        IDhApiBlockStateWrapper stone,
        IDhApiBlockStateWrapper ice,
        IDhApiBlockStateWrapper surface,
        IDhApiBlockStateWrapper subsurface,
        IDhApiBlockStateWrapper liquid,
        int liquidBlockLight,
        List<DhApiTerrainDataPoint> out
    ) {
        out.clear();
        // Relative half-open top of solid terrain: [0, relSolidTop), always in [1 .. levelHeight]
        int relSolidTop = Math.clamp((sample.topSolidY() - minY) + 1, 1, levelHeight);
        int relLiquidTop = sample.hasLiquid()
            ? Math.clamp((sample.liquidTopY() - minY) + 1, relSolidTop, levelHeight)
            : relSolidTop;
        int liquidDepth = relLiquidTop - relSolidTop;
        int solidSkyLight = liquidDepth > 0 ? Math.max(0, 15 - liquidDepth) : 15;

        // 1. Always place a 1-block bedrock anchor at [0, 1) when solid reaches >= 2 blocks;
        //    guarantees that even on a 4096-tall level, neither the rock span nor the air span
        //    can ever reach height == 4096 (which wraps to 0 in 12-bit FullDataPointUtil).
        int cursor = 0;
        if (relSolidTop >= 2) {
            out.add(DhApiTerrainDataPoint.create((byte) 0, 0, 0, 0, 1, bedrock, biome));
            cursor = 1;
        }

        // 2. Deep stone / deepslate fill up to subsurface base
        int soilDepth = Math.max(0, Math.min(sample.soilDepth(), 4));
        int relSurfaceBottom = Math.max(cursor, relSolidTop - 1);
        int relSubBottom = Math.max(cursor, relSurfaceBottom - soilDepth);

        if (relSubBottom > cursor) {
            // Split deepslate/stone near world Y=0 (relY = -minY) if inside range so tall columns
            // stay well below MAX_DH_SINGLE_SPAN and show realistic deep strata on vertical cliffs.
            int relDeepslateTop = Math.clamp(-minY, cursor, relSubBottom);
            if (relDeepslateTop > cursor) {
                appendCappedSpan(out, cursor, relDeepslateTop, 0, 0, deepslate, stone, biome);
                cursor = relDeepslateTop;
            }
            if (relSubBottom > cursor) {
                appendCappedSpan(out, cursor, relSubBottom, 0, 0, stone, deepslate, biome);
                cursor = relSubBottom;
            }
        }

        // 3. Subsurface layer (dirt / sandstone / calcite / rock)
        if (relSurfaceBottom > cursor) {
            out.add(DhApiTerrainDataPoint.create((byte) 0, 0, 0, cursor, relSurfaceBottom, subsurface, biome));
            cursor = relSurfaceBottom;
        }

        // 4. Surface cap block [cursor, relSolidTop)
        if (relSolidTop > cursor) {
            out.add(DhApiTerrainDataPoint.create((byte) 0, 0, solidSkyLight, cursor, relSolidTop, surface, biome));
            cursor = relSolidTop;
        }

        // 5. Optional water / lava / frozen ice cap [relSolidTop, relLiquidTop)
        if (relLiquidTop > cursor) {
            if (sample.frozenLiquidCap() && liquidBlockLight == 0) {
                if (relLiquidTop - cursor >= 2) {
                    out.add(DhApiTerrainDataPoint.create((byte) 0, 0, 14, cursor, relLiquidTop - 1, liquid, biome));
                    out.add(DhApiTerrainDataPoint.create((byte) 0, 0, 15, relLiquidTop - 1, relLiquidTop, ice, biome));
                } else {
                    out.add(DhApiTerrainDataPoint.create((byte) 0, 0, 15, cursor, relLiquidTop, ice, biome));
                }
            } else {
                out.add(DhApiTerrainDataPoint.create(
                    (byte) 0, liquidBlockLight, 15, cursor, relLiquidTop, liquid, biome));
            }
            cursor = relLiquidTop;
        }

        // 6. Air column up to levelHeight (since cursor >= 1, height = levelHeight - cursor <= 4095!)
        if (cursor < levelHeight) {
            out.add(DhApiTerrainDataPoint.create((byte) 0, 0, 15, cursor, levelHeight, air, biome));
        }
    }

    /**
     * Variant of {@link #buildRelativeColumn} that splices up to two proxy feature spans (e.g. a tree
     * trunk + canopy, a building wall + roof, or a submerged ocean monument tier) into the column while
     * strictly maintaining gap-free, non-overlapping spans of height {@code <= MAX_DH_SINGLE_SPAN}.
     */
    static void buildRelativeColumnWithOverlay(
        StrataSurfaceProvider.SurfaceSample sample,
        int minY,
        int levelHeight,
        IDhApiBiomeWrapper biome,
        IDhApiBlockStateWrapper air,
        IDhApiBlockStateWrapper bedrock,
        IDhApiBlockStateWrapper deepslate,
        IDhApiBlockStateWrapper stone,
        IDhApiBlockStateWrapper ice,
        IDhApiBlockStateWrapper surface,
        IDhApiBlockStateWrapper subsurface,
        IDhApiBlockStateWrapper liquid,
        int liquidBlockLight,
        int lowerWorldBot,
        int lowerWorldTop,
        IDhApiBlockStateWrapper lowerBlock,
        int upperWorldBot,
        int upperWorldTop,
        IDhApiBlockStateWrapper upperBlock,
        List<DhApiTerrainDataPoint> out
    ) {
        buildRelativeColumn(
            sample, minY, levelHeight,
            biome, air, bedrock, deepslate, stone, ice, surface, subsurface, liquid, liquidBlockLight,
            out
        );
        int relSolidTop = Math.clamp((sample.topSolidY() - minY) + 1, 1, levelHeight);
        int relLiquidTop = sample.hasLiquid()
            ? Math.clamp((sample.liquidTopY() - minY) + 1, relSolidTop, levelHeight)
            : relSolidTop;

        // Convert world-Y spans into clamped relative-Y [bot, top) within [relSolidTop, levelHeight].
        int lBot = lowerBlock != null ? Math.clamp(lowerWorldBot - minY, relSolidTop, levelHeight) : 0;
        int lTop = lowerBlock != null ? Math.clamp(lowerWorldTop - minY, lBot, levelHeight) : 0;
        int uBot = upperBlock != null ? Math.clamp(upperWorldBot - minY, relSolidTop, levelHeight) : 0;
        int uTop = upperBlock != null ? Math.clamp(upperWorldTop - minY, uBot, levelHeight) : 0;
        boolean hasL = lowerBlock != null && lTop > lBot;
        boolean hasU = upperBlock != null && uTop > uBot;
        if (!hasL && !hasU) {
            return;
        }
        // Ensure upper starts at or above lower if both exist (upper/roof takes precedence on overlap).
        if (hasL && hasU && uBot < lTop) {
            lTop = Math.min(lTop, uBot);
            hasL = lTop > lBot;
        }

        // Strip trailing air span (and liquid/ice spans if an overlay enters the liquid column, e.g. monument).
        boolean touchesLiquid = (hasL && lBot < relLiquidTop) || (hasU && uBot < relLiquidTop);
        int trimTo = touchesLiquid ? relSolidTop : relLiquidTop;
        while (!out.isEmpty() && out.getLast().bottomYBlockPos >= trimTo) {
            out.removeLast();
        }
        int cursor = out.isEmpty() ? 0 : out.getLast().topYBlockPos;

        if (hasL) {
            cursor = fillGapWithLiquidOrAir(out, cursor, lBot, relLiquidTop, sample.frozenLiquidCap(), liquidBlockLight, liquid, ice, air, biome);
            if (lTop > cursor) {
                int sky = lTop <= relLiquidTop ? Math.max(0, 15 - (relLiquidTop - lTop)) : 12;
                appendMergedOrNew(out, cursor, lTop, 0, sky, lowerBlock, biome);
                cursor = lTop;
            }
        }
        if (hasU) {
            cursor = fillGapWithLiquidOrAir(out, cursor, uBot, relLiquidTop, sample.frozenLiquidCap(), liquidBlockLight, liquid, ice, air, biome);
            if (uTop > cursor) {
                int sky = uTop <= relLiquidTop ? Math.max(0, 15 - (relLiquidTop - uTop)) : 15;
                appendMergedOrNew(out, cursor, uTop, 0, sky, upperBlock, biome);
                cursor = uTop;
            }
        }
        if (cursor < relLiquidTop) {
            cursor = fillGapWithLiquidOrAir(out, cursor, relLiquidTop, relLiquidTop, sample.frozenLiquidCap(), liquidBlockLight, liquid, ice, air, biome);
        }
        if (cursor < levelHeight) {
            appendCappedSpan(out, cursor, levelHeight, 0, 15, air, stone, biome);
        }
    }

    private static int fillGapWithLiquidOrAir(
        List<DhApiTerrainDataPoint> out,
        int cursor,
        int target,
        int relLiquidTop,
        boolean frozenCap,
        int liquidBlockLight,
        IDhApiBlockStateWrapper liquid,
        IDhApiBlockStateWrapper ice,
        IDhApiBlockStateWrapper air,
        IDhApiBiomeWrapper biome
    ) {
        if (target <= cursor) {
            return cursor;
        }
        int liqEnd = Math.min(target, relLiquidTop);
        if (liqEnd > cursor) {
            if (frozenCap && liquidBlockLight == 0 && liqEnd == relLiquidTop) {
                if (liqEnd - cursor >= 2) {
                    appendCappedSpan(out, cursor, liqEnd - 1, 0, 14, liquid, ice, biome);
                    appendMergedOrNew(out, liqEnd - 1, liqEnd, 0, 15, ice, biome);
                } else {
                    appendMergedOrNew(out, cursor, liqEnd, 0, 15, ice, biome);
                }
            } else {
                appendCappedSpan(out, cursor, liqEnd, liquidBlockLight, 15, liquid, ice, biome);
            }
            cursor = liqEnd;
        }
        if (target > cursor) {
            appendCappedSpan(out, cursor, target, 0, 13, air, ice, biome);
            cursor = target;
        }
        return cursor;
    }

    private static void appendMergedOrNew(
        List<DhApiTerrainDataPoint> out,
        int from,
        int to,
        int blockLight,
        int skyLight,
        IDhApiBlockStateWrapper block,
        IDhApiBiomeWrapper biome
    ) {
        if (to <= from) {
            return;
        }
        if (!out.isEmpty()) {
            DhApiTerrainDataPoint prev = out.getLast();
            if (prev.blockStateWrapper == block
                && prev.topYBlockPos == from
                && (to - prev.bottomYBlockPos) <= MAX_DH_SINGLE_SPAN) {
                out.set(out.size() - 1, DhApiTerrainDataPoint.create(
                    (byte) 0, Math.max(prev.blockLightLevel, blockLight), skyLight, prev.bottomYBlockPos, to, block, biome
                ));
                return;
            }
        }
        out.add(DhApiTerrainDataPoint.create((byte) 0, blockLight, skyLight, from, to, block, biome));
    }

    /**
     * Emits {@code [from, to)} splitting if {@code to - from > MAX_DH_SINGLE_SPAN} using an
     * alternate material for the seam block so DH's identical-block merger cannot re-merge above 4095.
     */
    private static void appendCappedSpan(
        List<DhApiTerrainDataPoint> out,
        int from,
        int to,
        int blockLight,
        int skyLight,
        IDhApiBlockStateWrapper primary,
        IDhApiBlockStateWrapper alternate,
        IDhApiBiomeWrapper biome
    ) {
        int cur = from;
        boolean alt = false;
        while (cur < to) {
            int step = Math.min(MAX_DH_SINGLE_SPAN, to - cur);
            IDhApiBlockStateWrapper mat = alt ? alternate : primary;
            out.add(DhApiTerrainDataPoint.create((byte) 0, blockLight, skyLight, cur, cur + step, mat, biome));
            cur += step;
            alt = !alt;
        }
    }

    private IDhApiBlockStateWrapper wrapBlock(BlockState state) {
        return blockCache.computeIfAbsent(state, s -> {
            if (s.isAir()) {
                return DhApi.Delayed.wrapperFactory.getAirBlockStateWrapper();
            }
            try {
                return DhApi.Delayed.wrapperFactory.getBlockStateWrapper(new Object[]{ s }, levelWrapper);
            } catch (Throwable t) {
                if (warnedBlockFallback.compareAndSet(false, true)) {
                    Stratafront.LOGGER.warn("[StrataFront DH] BlockState wrapper lookup failed for {}; falling back to stone/air (further warnings suppressed).", s, t);
                }
                try {
                    return DhApi.Delayed.wrapperFactory.getDefaultBlockStateWrapper("minecraft:stone", levelWrapper);
                } catch (Throwable fallbackErr) {
                    return DhApi.Delayed.wrapperFactory.getAirBlockStateWrapper();
                }
            }
        });
    }

    private IDhApiBiomeWrapper wrapBiome(BiomeKind kind) {
        return biomeCache.computeIfAbsent(kind, k -> {
            Holder<Biome> holder = biomeHolders.getOrDefault(k, fallbackBiomeHolder);
            try {
                return DhApi.Delayed.wrapperFactory.getBiomeWrapper(new Object[]{ holder }, levelWrapper);
            } catch (Throwable t) {
                if (warnedBiomeFallback.compareAndSet(false, true)) {
                    Stratafront.LOGGER.warn("[StrataFront DH] Biome wrapper lookup failed for {}; falling back to plains (further warnings suppressed).", k, t);
                }
                try {
                    return DhApi.Delayed.wrapperFactory.getBiomeWrapper("minecraft:plains", levelWrapper);
                } catch (Throwable fallbackErr) {
                    return null;
                }
            }
        });
    }

    @Override
    public void close() {
        if (closed.compareAndSet(false, true)) {
            provider.close();
            blockCache.clear();
            biomeCache.clear();
        }
    }

    public boolean isClosed() {
        return closed.get();
    }
}
