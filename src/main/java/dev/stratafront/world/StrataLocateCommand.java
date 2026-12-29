package dev.stratafront.world;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import dev.stratafront.terrain.BiomeKind;
import dev.stratafront.terrain.CliffSearch;
import dev.stratafront.terrain.MarineHabitat;
import dev.stratafront.terrain.MarineRelief;
import dev.stratafront.terrain.MountainFallSearch;
import dev.stratafront.terrain.MountainFallView;
import dev.stratafront.terrain.OceanAtolls;
import dev.stratafront.terrain.RegionalHabitat;
import dev.stratafront.terrain.RiverMorphology;
import dev.stratafront.terrain.TerrainEngine;
import dev.stratafront.terrain.TerrainSettings;
import dev.stratafront.terrain.WorldBounds;
import dev.stratafront.terrain.WorldOption;
import dev.stratafront.terrain.CliffSearch.Hit;
import dev.stratafront.terrain.MountainFallView.Cell;
import dev.stratafront.terrain.MountainFallView.Probe;
import dev.stratafront.terrain.MountainFallView.Result;
import dev.stratafront.terrain.MountainWaterfalls.Site;
import java.lang.System.Logger.Level;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents.ServerStopping;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.BlockPos.MutableBlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.ClickEvent.SuggestCommand;
import net.minecraft.network.chat.HoverEvent.ShowText;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;

public final class StrataLocateCommand {
    static final int BIOME_STEP = 96;
    static final int BIOME_MAX_RING = 140;
    static final int TRENCH_STEP = 128;
    static final int TRENCH_MAX_RING = 120;
    static final int PROVINCE_STEP = 192;
    static final int PROVINCE_MAX_RING = 100;
    static final int REGION_STEP = 96;
    static final int REGION_MAX_RING = 160;
    static final int REGION_MID_STEP = 240;
    static final int REGION_MID_MIN_RING = 65;   // 15,600
    static final int REGION_MID_MAX_RING = 145;  // 34,800
    static final int REGION_FAR_STEP = 480;
    static final int REGION_FAR_MIN_RING = 73;   // 35,040
    static final int REGION_FAR_MAX_RING = 125;  // 60,000
    static final int REGION_MAX_RADIUS = REGION_FAR_STEP * REGION_FAR_MAX_RING;
    private static final int[][] REGION_STAGES = new int[][]{
        {REGION_STEP, 0, REGION_MAX_RING},
        {REGION_MID_STEP, REGION_MID_MIN_RING, REGION_MID_MAX_RING},
        {REGION_FAR_STEP, REGION_FAR_MIN_RING, REGION_FAR_MAX_RING}
    };
    private static final int[][] REGION_PATCH_OFFSETS = new int[][]{{16, 0}, {-16, 0}, {0, 16}, {0, -16}};
    static final int RIVER_STYLE_STEP = 64;
    static final int RIVER_STYLE_MAX_RING = 180;
    private static final int CLIFF_RADIUS = 13440;
    private static final int ATOLL_RADIUS = 15360;
    private static final int VOLCANO_CELL_RADIUS = 3;
    private static final int RIFT_CELL_RADIUS = 2;
    private static final ConcurrentHashMap<StrataLocateCommand.SearchKey, StrataLocateCommand.Search> ACTIVE = new ConcurrentHashMap<>();
    private static final ThreadPoolExecutor SEARCHES = new ThreadPoolExecutor(
        0, 1, 15L, TimeUnit.SECONDS, new ArrayBlockingQueue<>(4), Thread.ofPlatform().daemon().name("StrataFront-locate").factory()
    );

    private StrataLocateCommand() {
    }

    private static MutableComponent message(String key, Object... args) {
        return Component.translatable("stratafront_wgo.command." + key, args);
    }

    private static String decimal(double value) {
        return String.format(Locale.ROOT, "%.2f", value);
    }

    public static void register() {
        CommandRegistrationCallback.EVENT.register((CommandRegistrationCallback)(dispatcher, registryAccess, environment) -> registerCommands(dispatcher));
        ServerLifecycleEvents.SERVER_STOPPING.register((ServerStopping)server -> ACTIVE.forEach((key, job) -> {
            if (key.server == server && ACTIVE.remove(key, job)) {
                SEARCHES.remove(job);
            }
        }));
    }

    static void registerCommands(CommandDispatcher<CommandSourceStack> dispatcher) {
        LiteralArgumentBuilder<CommandSourceStack> locate = Commands.literal("locate")
            .requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS))
            .then(Commands.literal("volcano").executes(ctx -> startSearch(ctx.getSource(), SearchTarget.VOLCANO)))
            .then(Commands.literal("waterfall").executes(ctx -> startSearch(ctx.getSource(), SearchTarget.WATERFALL)))
            .then(Commands.literal("rift").executes(ctx -> startSearch(ctx.getSource(), SearchTarget.RIFT)))
            .then(Commands.literal("cherry_valley").executes(ctx -> startSearch(ctx.getSource(), SearchTarget.CHERRY_VALLEY)))
            .then(Commands.literal("tsingy").executes(ctx -> startSearch(ctx.getSource(), SearchTarget.TSINGY)))
            .then(Commands.literal("yellowstone").executes(ctx -> startSearch(ctx.getSource(), SearchTarget.YELLOWSTONE)))
            .then(Commands.literal("salt_desert").executes(ctx -> startSearch(ctx.getSource(), SearchTarget.SALT_DESERT)))
            .then(Commands.literal("cancel").executes(ctx -> cancelSearch(ctx.getSource())))
            .then(Commands.literal("cliff").executes(ctx -> startSearch(ctx.getSource(), SearchTarget.CLIFF)))
            .then(Commands.literal("trench").executes(ctx -> startSearch(ctx.getSource(), SearchTarget.TRENCH)))
            .then(Commands.literal("atoll").executes(ctx -> startSearch(ctx.getSource(), SearchTarget.ATOLL)))
            .then(
                Commands.literal("province")
                    .then(Commands.literal("granite").executes(ctx -> startSearch(ctx.getSource(), SearchTarget.PROVINCE_GRANITE)))
                    .then(Commands.literal("dolomite").executes(ctx -> startSearch(ctx.getSource(), SearchTarget.PROVINCE_DOLOMITE)))
                    .then(Commands.literal("red").executes(ctx -> startSearch(ctx.getSource(), SearchTarget.PROVINCE_RED)))
                    .then(Commands.literal("basalt").executes(ctx -> startSearch(ctx.getSource(), SearchTarget.PROVINCE_BASALT)))
                    .then(Commands.literal("slate").executes(ctx -> startSearch(ctx.getSource(), SearchTarget.PROVINCE_SLATE)))
            )
            .then(
                Commands.literal("wonder")
                    .then(Commands.literal("cenote").executes(ctx -> startSearch(ctx.getSource(), SearchTarget.WONDER_CENOTE)))
                    .then(Commands.literal("travertine").executes(ctx -> startSearch(ctx.getSource(), SearchTarget.WONDER_TRAVERTINE)))
                    .then(Commands.literal("salt_flat").executes(ctx -> startSearch(ctx.getSource(), SearchTarget.WONDER_SALT_FLAT)))
                    .then(Commands.literal("basalt_columns").executes(ctx -> startSearch(ctx.getSource(), SearchTarget.WONDER_BASALT_COLUMNS)))
            );

        LiteralArgumentBuilder<CommandSourceStack> regionBranch = Commands.literal("region");
        for (RegionalHabitat.Region r : RegionalHabitat.Region.values()) {
            if (r == RegionalHabitat.Region.OTHER) continue;
            String id = r.name().toLowerCase(Locale.ROOT);
            SearchTarget target = SearchTarget.forLandRegion(r);
            regionBranch.then(Commands.literal(id).executes(ctx -> startSearch(ctx.getSource(), target)));
        }
        for (MarineHabitat.Region m : MarineHabitat.Region.values()) {
            if (m == MarineHabitat.Region.EXCLUDED) continue;
            String id = m.name().toLowerCase(Locale.ROOT);
            SearchTarget target = SearchTarget.forMarineRegion(m);
            regionBranch.then(Commands.literal(id).executes(ctx -> startSearch(ctx.getSource(), target)));
        }
        locate.then(regionBranch);

        LiteralArgumentBuilder<CommandSourceStack> riverStyleBranch = Commands.literal("river_style");
        for (RiverMorphology.Type t : RiverMorphology.Type.values()) {
            String id = t.name().toLowerCase(Locale.ROOT);
            SearchTarget target = SearchTarget.forRiverStyle(t);
            riverStyleBranch.then(Commands.literal(id).executes(ctx -> startSearch(ctx.getSource(), target)));
        }
        locate.then(riverStyleBranch);

        dispatcher.register(
            Commands.literal("strata")
                .then(Commands.literal("info").executes(ctx -> showInfo(ctx.getSource())))
                .then(locate)
        );
    }

    private static TerrainEngine engineFor(CommandSourceStack source) {
        ServerLevel level = source.getLevel();
        if (level != null && level.getChunkSource().getGenerator() instanceof StrataGenerator gen) {
            return gen.terrain(level.getSeed());
        }

        source.sendFailure(message("wrong_world"));
        return null;
    }

    private static int showInfo(CommandSourceStack source) {
        TerrainEngine engine = engineFor(source);
        if (engine == null) {
            return 0;
        }

        BlockPos p = BlockPos.containing(source.getPosition());
        TerrainEngine.Column col = engine.sample(p.getX(), p.getZ());
        TerrainEngine.GeologicalProvince prov = engine.geologicalProvinceAt(p.getX(), p.getZ());
        double uplift = engine.mountainUpliftAt(p.getX(), p.getZ());
        double incision = engine.mountainIncisionAt(p.getX(), p.getZ());
        double vInf = engine.volcanoInfluenceAt(p.getX(), p.getZ());
        WorldBounds b = engine.bounds();
        BiomeKind surface = engine.surfaceBiome(p.getX(), p.getZ(), col);
        source.sendSuccess(
            () -> message(
                    "info",
                    surface.id(),
                    prov.name().toLowerCase(Locale.ROOT),
                    col.height(),
                    b.minY(),
                    b.maxY() - 1,
                    decimal(col.slope()),
                    Math.round(uplift),
                    decimal(incision),
                    decimal(vInf)
                )
                .withStyle(ChatFormatting.AQUA),
            false
        );
        SurfaceReport report = SurfaceReport.sample(engine, source.getLevel().getSeed(), p.getX(), p.getZ());
        int algoVer = engine.settings().algorithmVersion();
        Component versionTag = engine.settings().isLegacyAlgorithmVersion() ? message("algorithm_legacy") : message("algorithm_version", algoVer);
        source.sendSuccess(
            () -> message(
                    "surface",
                    message("water_" + report.water()),
                    report.depth() > 0 ? Integer.toString(report.level()) : "—",
                    report.depth(),
                    BuiltInRegistries.BLOCK.getKey(report.material().getBlock()).toString(),
                    report.marineShore() ? message("yes") : message("no")
                )
                .append(Component.literal(" | "))
                .append(versionTag)
                .withStyle(ChatFormatting.AQUA),
            false
        );
        long seed = source.getLevel().getSeed();
        TerrainSettings settings = engine.settings();
        Component landRegionComp;
        if (!settings.regionalIdentityEnabled()) {
            landRegionComp = message("feature_off");
        } else {
            RegionalHabitat.Region lr = RegionalHabitat.classify(engine, seed, p.getX(), p.getZ(), col);
            String lrKey = lr.name().toLowerCase(Locale.ROOT);
            landRegionComp = lr == RegionalHabitat.Region.OTHER
                ? Component.literal("—")
                : Component.translatable("stratafront_wgo.editor.region." + lrKey).append(Component.literal(" (" + lrKey + ")"));
        }
        Component marineRegionComp;
        if (!settings.oceanReworkEnabled()) {
            marineRegionComp = message("feature_off");
        } else if (!col.seaWater()) {
            marineRegionComp = Component.literal("—");
        } else {
            MarineHabitat.Regional mr = MarineHabitat.regional(engine, seed, p.getX(), p.getZ(), col);
            MarineRelief.Form sf = MarineRelief.region(engine, seed, p.getX(), p.getZ(), col);
            String mrKey = mr.region().name().toLowerCase(Locale.ROOT);
            String sfKey = sf.name().toLowerCase(Locale.ROOT);
            MutableComponent mText = mr.region() == MarineHabitat.Region.EXCLUDED
                ? Component.literal("—")
                : Component.translatable("stratafront_wgo.editor.sea_region." + mrKey).append(Component.literal(" (" + mrKey + ")"));
            if (sf != MarineRelief.Form.OUTSIDE) {
                mText = mText.append(Component.literal(" / ")).append(Component.translatable("stratafront_wgo.editor.sea_form." + sfKey));
            }
            marineRegionComp = mText;
        }
        Component riverStyleComp;
        if (!settings.riverReworkEnabled()) {
            riverStyleComp = message("feature_off");
        } else if (!col.river()) {
            riverStyleComp = Component.literal("—");
        } else {
            RiverMorphology.Type rt = engine.riverTypeAt(p.getX(), p.getZ(), col);
            if (rt == null) {
                riverStyleComp = Component.literal("—");
            } else {
                String rtKey = rt.name().toLowerCase(Locale.ROOT);
                riverStyleComp = Component.translatable("stratafront_wgo.editor.river_style." + rtKey).append(Component.literal(" (" + rtKey + ")"));
            }
        }
        Component finalLand = landRegionComp;
        Component finalMarine = marineRegionComp;
        Component finalRiver = riverStyleComp;
        source.sendSuccess(
            () -> message("region_info", finalLand, finalMarine, finalRiver).withStyle(ChatFormatting.AQUA),
            false
        );
        return 1;
    }

    static Component earlyRejection(TerrainSettings settings, StrataLocateCommand.SearchTarget target) {
        if (target.landRegion != null) {
            return settings.regionalIdentityEnabled() ? null : message("regional_identity_off");
        }
        if (target.marineRegion != null) {
            return settings.oceanReworkEnabled() ? null : message("ocean_rework_off");
        }
        if (target.riverStyle != null) {
            return settings.riverReworkEnabled() ? null : message("river_rework_off");
        }
        return switch (target) {
            case VOLCANO -> !(settings.mountains() <= 0.05) && !(settings.option(WorldOption.VOLCANO_FREQUENCY) <= 0.001) ? null : message("no_volcano");
            case WATERFALL, TRENCH -> null;
            case RIFT -> settings.mountains() <= 0.01 ? message("no_rift") : null;
            case CHERRY_VALLEY, TSINGY -> settings.rule(target.biome).weight() <= 0.0 ? message("no_biome", message(target.labelKey)) : null;
            case YELLOWSTONE, SALT_DESERT -> !settings.isV4OrLater()
                ? message("requires_v4", message(target.labelKey))
                : (settings.rule(target.biome).weight() <= 0.0 ? message("no_biome", message(target.labelKey)) : null);
            case CLIFF -> !(settings.option(WorldOption.COASTAL_PLATEAU_MAX) < 1.0)
                    && (!(settings.rule(BiomeKind.SEA_CLIFFS).weight() <= 0.0) || !(settings.rule(BiomeKind.WHITE_CLIFFS).weight() <= 0.0))
                ? null
                : message("no_cliff");
            case ATOLL -> !OceanAtolls.canGenerate(settings) ? message("no_atoll") : null;
            case PROVINCE_GRANITE, PROVINCE_DOLOMITE, PROVINCE_RED, PROVINCE_BASALT, PROVINCE_SLATE -> settings.mountains() <= 0.001
                ? message("no_province", target.province.name().toLowerCase(Locale.ROOT))
                : null;
            case WONDER_CENOTE, WONDER_TRAVERTINE, WONDER_SALT_FLAT, WONDER_BASALT_COLUMNS -> !settings.isV4OrLater()
                ? message("requires_v4", message(target.labelKey))
                : null;
            default -> null;
        };
    }

    static boolean withinHorizontalLimit(long x, long z) {
        return x > -8000000L && x < 8000000L && z > -8000000L && z < 8000000L;
    }

    private static boolean boxIntersectsHorizontalLimit(int originX, int originZ, long maxReach) {
        long limit = 8000000L;
        return originX - maxReach < limit && originX + maxReach > -limit && originZ - maxReach < limit && originZ + maxReach > -limit;
    }

    static int[] findBiome(TerrainEngine engine, int originX, int originZ, BiomeKind target, BooleanSupplier cancelled) {
        if (engine.settings().rule(target).weight() <= 0.0) {
            return null;
        }
        boolean extendedRange = target == BiomeKind.SALT_DESERT || target == BiomeKind.YELLOWSTONE_BASIN;
        long maxReach = extendedRange ? 66560L : 13440L;
        if (!boxIntersectsHorizontalLimit(originX, originZ, maxReach)) {
            return null;
        }
        int[] hit = null;
        TerrainEngine.setHorizonFastMode(true);
        try {
            hit = searchBiomeRings(engine, originX, originZ, target, 0, 140, 96L, cancelled);
            if (hit == null && extendedRange && !cancelled.getAsBoolean()) {
                hit = searchBiomeRings(engine, originX, originZ, target, 53, 260, 256L, cancelled);
            }
        } finally {
            TerrainEngine.setHorizonFastMode(false);
        }
        if (hit == null || cancelled.getAsBoolean()) {
            return null;
        }
        TerrainEngine.Column exact = engine.sample(hit[0], hit[2]);
        return new int[]{hit[0], exact.height(), hit[2]};
    }

    private static int[] searchBiomeRings(
        TerrainEngine engine, int originX, int originZ, BiomeKind target, int minRing, int maxRing, long step, BooleanSupplier cancelled
    ) {
        for (int r = minRing; r <= maxRing; r++) {
            for (int dz = -r; dz <= r; dz++) {
                int stride = r == 0 ? 1 : (Math.abs(dz) == r ? 1 : 2 * r);

                for (int dx = -r; dx <= r; dx += stride) {
                    if (cancelled.getAsBoolean()) {
                        return null;
                    }

                    long lx = originX + dx * step;
                    long lz = originZ + dz * step;
                    if (withinHorizontalLimit(lx, lz)) {
                        int x = (int)lx;
                        int z = (int)lz;
                        TerrainEngine.Column col = engine.sample(x, z);
                        if (engine.surfaceBiome(x, z, col) == target) {
                            return new int[]{x, col.height(), z};
                        }
                    }
                }
            }
        }
        return null;
    }

    static int[] findTrench(TerrainEngine engine, int originX, int originZ, BooleanSupplier cancelled) {
        if (!boxIntersectsHorizontalLimit(originX, originZ, 15360L)) {
            return null;
        }

        for (int r = 0; r <= 120; r++) {
            for (int dz = -r; dz <= r; dz++) {
                int stride = Math.abs(dz) == r ? 1 : 2 * r;

                for (int dx = -r; dx <= r; dx += stride) {
                    if (cancelled.getAsBoolean()) {
                        return null;
                    }

                    long lx = originX + dx * 128L;
                    long lz = originZ + dz * 128L;
                    if (withinHorizontalLimit(lx, lz)) {
                        int x = (int)lx;
                        int z = (int)lz;
                        if (!(engine.inlandAt(x, z) > -0.1)) {
                            TerrainEngine.Column col = engine.sample(x, z);
                            if (col.height() <= -50) {
                                return new int[]{x, col.height(), z};
                            }
                        }
                    }
                }
            }
        }

        return null;
    }

    static int[] findProvince(TerrainEngine engine, int originX, int originZ, TerrainEngine.GeologicalProvince target, BooleanSupplier cancelled) {
        if (!(engine.settings().mountains() <= 0.001) && boxIntersectsHorizontalLimit(originX, originZ, 19200L)) {
            for (int r = 0; r <= 100; r++) {
                for (int dz = -r; dz <= r; dz++) {
                    int stride = Math.abs(dz) == r ? 1 : 2 * r;

                    for (int dx = -r; dx <= r; dx += stride) {
                        if (cancelled.getAsBoolean()) {
                            return null;
                        }

                        long lx = originX + dx * 192L;
                        long lz = originZ + dz * 192L;
                        if (withinHorizontalLimit(lx, lz)) {
                            int x = (int)lx;
                            int z = (int)lz;
                            if (engine.geologicalProvinceAt(x, z) == target && engine.mountainUpliftAt(x, z) > 60.0) {
                                TerrainEngine.Column col = engine.sample(x, z);
                                return new int[]{x, col.height(), z};
                            }
                        }
                    }
                }
            }

            return null;
        } else {
            return null;
        }
    }

    @FunctionalInterface
    private interface RegionProbe {
        int[] test(int x, int z);
    }

    private static int[] searchRegionRings(int originX, int originZ, BooleanSupplier cancelled, RegionProbe probe) {
        if (!boxIntersectsHorizontalLimit(originX, originZ, REGION_MAX_RADIUS)) {
            return null;
        }
        for (int[] stage : REGION_STAGES) {
            int step = stage[0];
            int minRing = stage[1];
            int maxRing = stage[2];
            for (int r = minRing; r <= maxRing; r++) {
                for (int dz = -r; dz <= r; dz++) {
                    int stride = Math.abs(dz) == r ? 1 : 2 * r;
                    for (int dx = -r; dx <= r; dx += stride) {
                        if (cancelled.getAsBoolean()) return null;
                        long lx = originX + (long) dx * step;
                        long lz = originZ + (long) dz * step;
                        if (!withinHorizontalLimit(lx, lz)) continue;
                        int[] hit = probe.test((int) lx, (int) lz);
                        if (hit != null) return hit;
                    }
                }
            }
        }
        return null;
    }

    static int[] findLandRegion(TerrainEngine engine, long seed, int originX, int originZ, RegionalHabitat.Region target, BooleanSupplier cancelled) {
        if (!engine.settings().regionalIdentityEnabled() || target == RegionalHabitat.Region.OTHER) {
            return null;
        }
        return searchRegionRings(originX, originZ, cancelled, (x, z) -> {
            TerrainEngine.Column col = engine.sample(x, z);
            if (RegionalHabitat.classify(engine, seed, x, z, col) != target) return null;
            // Verify a coherent multi-column region patch (not a stray single column).
            int matches = 0;
            for (int[] off : REGION_PATCH_OFFSETS) {
                long nx = (long) x + off[0];
                long nz = (long) z + off[1];
                if (withinHorizontalLimit(nx, nz)
                    && RegionalHabitat.classify(engine, seed, (int) nx, (int) nz, engine.sample((int) nx, (int) nz)) == target) {
                    matches++;
                }
            }
            return matches >= 2 ? new int[]{x, col.height(), z} : null;
        });
    }

    static int[] findMarineRegion(TerrainEngine engine, long seed, int originX, int originZ, MarineHabitat.Region target, BooleanSupplier cancelled) {
        if (!engine.settings().oceanReworkEnabled() || target == MarineHabitat.Region.EXCLUDED) {
            return null;
        }
        return searchRegionRings(originX, originZ, cancelled, (x, z) -> {
            TerrainEngine.Column col = engine.sample(x, z);
            if (!MarineHabitat.openSea(col)) return null;
            if (MarineHabitat.regional(engine, seed, x, z, col).region() != target) return null;
            int matches = 0;
            for (int[] off : REGION_PATCH_OFFSETS) {
                long nx = (long) x + off[0];
                long nz = (long) z + off[1];
                if (!withinHorizontalLimit(nx, nz)) continue;
                TerrainEngine.Column nc = engine.sample((int) nx, (int) nz);
                if (MarineHabitat.openSea(nc) && MarineHabitat.regional(engine, seed, (int) nx, (int) nz, nc).region() == target) {
                    matches++;
                }
            }
            return matches >= 2 ? new int[]{x, Math.max(col.waterLevel(), col.height()), z} : null;
        });
    }

    static int[] findRiverStyle(TerrainEngine engine, int originX, int originZ, RiverMorphology.Type target, BooleanSupplier cancelled) {
        if (!engine.settings().riverReworkEnabled() || target == null
            || !boxIntersectsHorizontalLimit(originX, originZ, (long) RIVER_STYLE_MAX_RING * RIVER_STYLE_STEP)) {
            return null;
        }
        for (int r = 0; r <= RIVER_STYLE_MAX_RING; r++) {
            for (int dz = -r; dz <= r; dz++) {
                int stride = Math.abs(dz) == r ? 1 : 2 * r;
                for (int dx = -r; dx <= r; dx += stride) {
                    if (cancelled.getAsBoolean()) return null;
                    long lx = originX + (long) dx * RIVER_STYLE_STEP;
                    long lz = originZ + (long) dz * RIVER_STYLE_STEP;
                    if (!withinHorizontalLimit(lx, lz)) continue;
                    int x = (int) lx;
                    int z = (int) lz;
                    TerrainEngine.Column col = engine.sample(x, z);
                    if (!col.river() || col.waterLevel() <= col.height()) continue;
                    if (engine.riverTypeAt(x, z, col) == target) {
                        return new int[]{x, col.waterLevel(), z};
                    }
                }
            }
        }
        return null;
    }

    private static int cancelSearch(CommandSourceStack source) {
        StrataLocateCommand.Search job = ACTIVE.remove(StrataLocateCommand.SearchKey.of(source));
        if (job != null) {
            SEARCHES.remove(job);
        }

        source.sendSuccess(() -> job != null ? message("cancel") : message("idle"), false);
        return job != null ? 1 : 0;
    }

    private static int startSearch(CommandSourceStack source, StrataLocateCommand.SearchTarget target) {
        ServerLevel level = source.getLevel();
        if (level != null && level.getChunkSource().getGenerator() instanceof StrataGenerator generator) {
            Component rejected = earlyRejection(generator.settings(), target);
            if (rejected != null) {
                source.sendFailure(rejected);
                return 0;
            }

            StrataLocateCommand.Search job = new StrataLocateCommand.Search(source, target, generator, level.getSeed());
            if (ACTIVE.putIfAbsent(job.key, job) != null) {
                source.sendFailure(message("busy"));
                return 0;
            }

            try {
                SEARCHES.execute(job);
            } catch (RejectedExecutionException full) {
                ACTIVE.remove(job.key, job);
                source.sendFailure(message("full"));
                return 0;
            }

            source.sendSuccess(target::startedMessage, false);
            return 1;
        } else {
            source.sendFailure(message("wrong_world"));
            return 0;
        }
    }

    private static void sendWaterfall(CommandSourceStack source, BlockPos from, Site site) {
        int distance = (int)Math.round(Math.hypot(site.upperX() - from.getX(), site.upperZ() - from.getZ()));
        Result lower = MountainFallView.lower(site, new StrataLocateCommand.LoadedShore(source.getLevel()));
        Component upperLink = waterfallLink("fall_upper", site.upperX(), site.upperWaterY() + 8, site.upperZ());

        Component shore = (Component)(switch (lower.status()) {
            case READY -> waterfallLink("fall_lower", lower.x(), lower.feetY().orElseThrow(), lower.z());
            case UNLOADED -> message("fall_unloaded", lower.x(), lower.z()).withStyle(ChatFormatting.GRAY);
            case OBSTRUCTED -> message("fall_obstructed", lower.x(), lower.z()).withStyle(ChatFormatting.GRAY);
            default -> throw new MatchException(null, null);
        });
        source.sendSuccess(
            () -> message("found", message("falls", site.drop()), distance)
                .withStyle(ChatFormatting.GOLD)
                .append("\n")
                .append(upperLink)
                .append("\n")
                .append(shore),
            false
        );
    }

    private static Component waterfallLink(String label, int x, int y, int z) {
        String tp = "/tp @s " + x + " " + y + " " + z;
        return message(label)
            .append(" [" + x + ", " + y + ", " + z + "]")
            .withStyle(
                style -> style.withColor(ChatFormatting.GREEN)
                    .withUnderlined(true)
                    .withClickEvent(new SuggestCommand(tp))
                    .withHoverEvent(new ShowText(message(label + "_hover", tp)))
            );
    }

    private static int sendFound(CommandSourceStack source, Component label, BlockPos from, int x, int y, int z) {
        int dist = (int)Math.round(Math.hypot(x - from.getX(), z - from.getZ()));
        String tp = "/tp @s " + x + " " + y + " " + z;
        Component coords = Component.literal("[" + x + ", " + y + ", " + z + "]")
            .withStyle(
                style -> style.withColor(ChatFormatting.GREEN)
                    .withUnderlined(true)
                    .withClickEvent(new SuggestCommand(tp))
                    .withHoverEvent(new ShowText(message("hover", tp)))
            );
        source.sendSuccess(() -> message("found", label, dist).withStyle(ChatFormatting.GOLD).append(coords), false);
        return 1;
    }

    private static final class LoadedShore implements Probe {
        private final ServerLevel level;
        private final MutableBlockPos pos = new MutableBlockPos();
        private int chunkX = Integer.MIN_VALUE;
        private int chunkZ;
        private LevelChunk chunk;

        LoadedShore(ServerLevel level) {
            this.level = level;
        }

        public Cell at(int x, int y, int z) {
            int cx = x >> 4;
            int cz = z >> 4;
            if (cx != this.chunkX || cz != this.chunkZ) {
                this.chunkX = cx;
                this.chunkZ = cz;
                this.chunk = this.level.getChunkSource().getChunkNow(cx, cz);
            }

            if (this.chunk == null) {
                return Cell.UNKNOWN;
            } else {
                this.pos.set(x, y, z);
                if (!this.level.getWorldBorder().isWithinBounds(this.pos)) {
                    return Cell.BLOCKED;
                } else {
                    BlockState state = this.chunk.getBlockState(this.pos);
                    if (state.isAir()) {
                        return Cell.AIR;
                    } else {
                        return !state.is(Blocks.STONE)
                                && !state.is(Blocks.ANDESITE)
                                && !state.is(Blocks.TUFF)
                                && !state.is(Blocks.COBBLESTONE)
                                && !state.is(Blocks.MOSSY_COBBLESTONE)
                                && !state.is(Blocks.MOSS_BLOCK)
                                && !state.is(Blocks.DIRT)
                                && !state.is(Blocks.GRASS_BLOCK)
                                && !state.is(Blocks.GRANITE)
                                && !state.is(Blocks.DIORITE)
                            ? Cell.BLOCKED
                            : Cell.FLOOR;
                    }
                }
            }
        }
    }

    private static final class Search implements Runnable {
        private final StrataLocateCommand.SearchKey key;
        private final CommandSourceStack source;
        private final BlockPos from;
        private final StrataLocateCommand.SearchTarget target;
        private final StrataGenerator generator;
        private final long seed;

        Search(CommandSourceStack source, StrataLocateCommand.SearchTarget target, StrataGenerator generator, long seed) {
            this.key = StrataLocateCommand.SearchKey.of(source);
            this.source = source;
            this.from = BlockPos.containing(source.getPosition()).immutable();
            this.target = target;
            this.generator = generator;
            this.seed = seed;
        }

        private boolean cancelled() {
            return StrataLocateCommand.ACTIVE.get(this.key) != this || !this.key.server.isRunning();
        }

        @Override
        public void run() {
            if (this.cancelled()) {
                StrataLocateCommand.ACTIVE.remove(this.key, this);
            } else {
                boolean handedOff = false;

                try {
                    Runnable reply;
                    try {
                        reply = this.lookup();
                    } catch (RuntimeException error) {
                        System.getLogger("StrataFront").log(Level.ERROR, this.target + " search failed", error);
                        reply = () -> this.source.sendFailure(this.target.errorMessage());
                    }

                    if (reply != null) {
                        handedOff = this.deliver(reply);
                    }
                } finally {
                    if (!handedOff) {
                        StrataLocateCommand.ACTIVE.remove(this.key, this);
                    }
                }
            }
        }

        private Runnable lookup() {
            TerrainEngine engine = this.generator.terrain(this.seed);
            int fx = this.from.getX();
            int fz = this.from.getZ();

            return switch (this.target) {
                case VOLCANO -> {
                    int[] hit = engine.nearestVolcano(fx, fz, 3, this::cancelled);
                    yield () -> {
                        if (hit == null) {
                            this.source.sendFailure(StrataLocateCommand.message("no_volcano"));
                        } else {
                            Component kind = hit[3] == 1 ? StrataLocateCommand.message("active") : StrataLocateCommand.message("dormant");
                            StrataLocateCommand.sendFound(this.source, kind, this.from, hit[0], hit[1] + 24, hit[2]);
                        }
                    };
                }
                case WATERFALL -> {
                    Optional<Site> hit = MountainFallSearch.find(engine, this.seed, fx, fz, 8064, this::cancelled);
                    yield () -> hit.ifPresentOrElse(
                        h -> StrataLocateCommand.sendWaterfall(this.source, this.from, h),
                        () -> this.source.sendFailure(StrataLocateCommand.message("no_falls", 8064))
                    );
                }
                case RIFT -> {
                    int[] hit = engine.nearestRift(fx, fz, 2, this::cancelled);
                    yield () -> {
                        if (hit == null) {
                            this.source.sendFailure(StrataLocateCommand.message("no_rift"));
                        } else {
                            StrataLocateCommand.sendFound(this.source, StrataLocateCommand.message("rift"), this.from, hit[0], hit[1] + 20, hit[2]);
                        }
                    };
                }
                case CHERRY_VALLEY, TSINGY, YELLOWSTONE, SALT_DESERT -> {
                    int[] hit = StrataLocateCommand.findBiome(engine, fx, fz, this.target.biome, this::cancelled);
                    yield () -> {
                        Component label = StrataLocateCommand.message(this.target.labelKey);
                        if (hit == null) {
                            this.source.sendFailure(StrataLocateCommand.message("no_wonder", label));
                        } else {
                            StrataLocateCommand.sendFound(this.source, label, this.from, hit[0], hit[1] + 10, hit[2]);
                        }
                    };
                }
                case WONDER_CENOTE, WONDER_TRAVERTINE, WONDER_SALT_FLAT, WONDER_BASALT_COLUMNS -> {
                    dev.stratafront.terrain.NaturalWonders.Kind kind = switch (this.target) {
                        case WONDER_CENOTE -> dev.stratafront.terrain.NaturalWonders.Kind.CENOTE;
                        case WONDER_TRAVERTINE -> dev.stratafront.terrain.NaturalWonders.Kind.TRAVERTINE;
                        case WONDER_SALT_FLAT -> dev.stratafront.terrain.NaturalWonders.Kind.SALT_FLAT;
                        default -> dev.stratafront.terrain.NaturalWonders.Kind.BASALT_COLUMNS;
                    };
                    int[] hit = engine.nearestWonder(kind, fx, fz, 5, this::cancelled);
                    yield () -> {
                        Component label = StrataLocateCommand.message(this.target.labelKey);
                        if (hit == null) {
                            this.source.sendFailure(StrataLocateCommand.message("no_wonder", label));
                        } else {
                            StrataLocateCommand.sendFound(this.source, label, this.from, hit[0], hit[1] + 12, hit[2]);
                        }
                    };
                }
                case CLIFF -> {
                    Optional<Hit> hit = CliffSearch.find(engine, fx, fz, 13440, this::cancelled);
                    yield () -> hit.ifPresentOrElse(
                        h -> StrataLocateCommand.sendFound(
                            this.source,
                            h.biome() == BiomeKind.WHITE_CLIFFS ? StrataLocateCommand.message("white") : StrataLocateCommand.message("sea"),
                            this.from,
                            h.x(),
                            h.y() + 12,
                            h.z()
                        ),
                        () -> this.source.sendFailure(StrataLocateCommand.message("no_cliff"))
                    );
                }
                case TRENCH -> {
                    int[] hit = StrataLocateCommand.findTrench(engine, fx, fz, this::cancelled);
                    yield () -> {
                        if (hit == null) {
                            this.source.sendFailure(StrataLocateCommand.message("no_trench"));
                        } else {
                            StrataLocateCommand.sendFound(this.source, StrataLocateCommand.message("trench", hit[1]), this.from, hit[0], 67, hit[2]);
                        }
                    };
                }
                case ATOLL -> {
                    Optional<OceanAtolls.Hit> hit = engine.nearestAtoll(fx, fz, 15360, this::cancelled);
                    yield () -> hit.ifPresentOrElse(
                        atoll -> StrataLocateCommand.sendFound(this.source, StrataLocateCommand.message("atoll"), this.from, atoll.x(), 67, atoll.z()),
                        () -> this.source.sendFailure(StrataLocateCommand.message("no_atoll"))
                    );
                }
                case PROVINCE_GRANITE, PROVINCE_DOLOMITE, PROVINCE_RED, PROVINCE_BASALT, PROVINCE_SLATE -> {
                    int[] hit = StrataLocateCommand.findProvince(engine, fx, fz, this.target.province, this::cancelled);
                    yield () -> {
                        String name = this.target.province.name().toLowerCase(Locale.ROOT);
                        if (hit == null) {
                            this.source.sendFailure(StrataLocateCommand.message("no_province", name));
                        } else {
                            StrataLocateCommand.sendFound(this.source, StrataLocateCommand.message("province", name), this.from, hit[0], hit[1] + 16, hit[2]);
                        }
                    };
                }
                default -> {
                    if (this.target.landRegion != null) {
                        int[] hit = StrataLocateCommand.findLandRegion(engine, this.seed, fx, fz, this.target.landRegion, this::cancelled);
                        yield () -> {
                            String id = this.target.landRegion.name().toLowerCase(Locale.ROOT);
                            Component label = Component.translatable("stratafront_wgo.editor.region." + id);
                            if (hit == null) {
                                this.source.sendFailure(StrataLocateCommand.message("no_region", label));
                            } else {
                                StrataLocateCommand.sendFound(this.source, label, this.from, hit[0], hit[1] + 10, hit[2]);
                            }
                        };
                    } else if (this.target.marineRegion != null) {
                        int[] hit = StrataLocateCommand.findMarineRegion(engine, this.seed, fx, fz, this.target.marineRegion, this::cancelled);
                        yield () -> {
                            String id = this.target.marineRegion.name().toLowerCase(Locale.ROOT);
                            Component label = Component.translatable("stratafront_wgo.editor.sea_region." + id);
                            if (hit == null) {
                                this.source.sendFailure(StrataLocateCommand.message("no_region", label));
                            } else {
                                StrataLocateCommand.sendFound(this.source, label, this.from, hit[0], hit[1] + 6, hit[2]);
                            }
                        };
                    } else if (this.target.riverStyle != null) {
                        int[] hit = StrataLocateCommand.findRiverStyle(engine, fx, fz, this.target.riverStyle, this::cancelled);
                        yield () -> {
                            String id = this.target.riverStyle.name().toLowerCase(Locale.ROOT);
                            Component label = Component.translatable("stratafront_wgo.editor.river_style." + id);
                            if (hit == null) {
                                this.source.sendFailure(StrataLocateCommand.message("no_river_style", label));
                            } else {
                                StrataLocateCommand.sendFound(this.source, label, this.from, hit[0], hit[1] + 8, hit[2]);
                            }
                        };
                    }
                    yield () -> this.source.sendFailure(this.target.errorMessage());
                }
            };
        }

        private boolean deliver(Runnable reply) {
            if (this.cancelled()) {
                StrataLocateCommand.ACTIVE.remove(this.key, this);
                return false;
            }

            try {
                this.key.server.execute(() -> {
                    if (StrataLocateCommand.ACTIVE.remove(this.key, this) && this.key.server.isRunning()) {
                        ServerLevel level = this.source.getLevel();
                        if (level != null && this.key.server.getLevel(level.dimension()) == level) {
                            Entity entity = this.source.getEntity();
                            if (entity == null || !entity.isRemoved() && entity.level() == level) {
                                reply.run();
                            }
                        }
                    }
                });
                return true;
            } catch (RejectedExecutionException stopped) {
                StrataLocateCommand.ACTIVE.remove(this.key, this);
                return false;
            }
        }
    }

    private record SearchKey(MinecraftServer server, Object sender) {
        static StrataLocateCommand.SearchKey of(CommandSourceStack source) {
            Entity entity = source.getEntity();
            return new StrataLocateCommand.SearchKey(source.getServer(), entity == null ? source.getTextName() : entity.getUUID());
        }
    }

    enum SearchTarget {
        VOLCANO(null, null, null, null, null, null),
        WATERFALL(null, null, null, null, null, null),
        RIFT(null, null, null, null, null, null),
        CHERRY_VALLEY(BiomeKind.CHERRY_GROVE, "cherry", null, null, null, null),
        TSINGY(BiomeKind.TSINGY_SPIRES, "tsingy", null, null, null, null),
        YELLOWSTONE(BiomeKind.YELLOWSTONE_BASIN, "yellowstone", null, null, null, null),
        SALT_DESERT(BiomeKind.SALT_DESERT, "salt_desert", null, null, null, null),
        CLIFF(null, null, null, null, null, null),
        TRENCH(null, null, null, null, null, null),
        ATOLL(null, null, null, null, null, null),
        PROVINCE_GRANITE(null, null, TerrainEngine.GeologicalProvince.ALPINE_GRANITE, null, null, null),
        PROVINCE_DOLOMITE(null, null, TerrainEngine.GeologicalProvince.DOLOMITE_LIMESTONE, null, null, null),
        PROVINCE_RED(null, null, TerrainEngine.GeologicalProvince.RED_OROGEN, null, null, null),
        PROVINCE_BASALT(null, null, TerrainEngine.GeologicalProvince.BASALT_SHIELD, null, null, null),
        PROVINCE_SLATE(null, null, TerrainEngine.GeologicalProvince.SLATE_HIGHLANDS, null, null, null),
        REGION_TUNDRA(null, null, null, RegionalHabitat.Region.TUNDRA, null, null),
        REGION_SUBARCTIC_WOODLAND(null, null, null, RegionalHabitat.Region.SUBARCTIC_WOODLAND, null, null),
        REGION_FROSTLANDS(null, null, null, RegionalHabitat.Region.FROSTLANDS, null, null),
        REGION_GLACIAL_VALLEYS(null, null, null, RegionalHabitat.Region.GLACIAL_VALLEYS, null, null),
        REGION_THORNLANDS(null, null, null, RegionalHabitat.Region.THORNLANDS, null, null),
        REGION_HAMADA(null, null, null, RegionalHabitat.Region.HAMADA, null, null),
        REGION_SAND_SEA(null, null, null, RegionalHabitat.Region.SAND_SEA, null, null),
        REGION_MEDITERRANEAN_SCRUBLAND(null, null, null, RegionalHabitat.Region.MEDITERRANEAN_SCRUBLAND, null, null),
        REGION_TALLGRASS_SAVANNA(null, null, null, RegionalHabitat.Region.TALLGRASS_SAVANNA, null, null),
        REGION_STEPPE(null, null, null, RegionalHabitat.Region.STEPPE, null, null),
        REGION_PRAIRIE(null, null, null, RegionalHabitat.Region.PRAIRIE, null, null),
        REGION_HEATHLANDS(null, null, null, RegionalHabitat.Region.HEATHLANDS, null, null),
        REGION_FOREST_STEPPE(null, null, null, RegionalHabitat.Region.FOREST_STEPPE, null, null),
        REGION_FLOODPLAIN_MEADOWS(null, null, null, RegionalHabitat.Region.FLOODPLAIN_MEADOWS, null, null),
        REGION_LIMESTONE_GRASSLANDS(null, null, null, RegionalHabitat.Region.LIMESTONE_GRASSLANDS, null, null),
        MARINE_CORAL_OCEAN(null, null, null, null, MarineHabitat.Region.CORAL_OCEAN, null),
        MARINE_BARRIER_REEF(null, null, null, null, MarineHabitat.Region.BARRIER_REEF, null),
        MARINE_CORAL_ATOLL(null, null, null, null, MarineHabitat.Region.CORAL_ATOLL, null),
        MARINE_KELP_FOREST(null, null, null, null, MarineHabitat.Region.KELP_FOREST, null),
        MARINE_SEAGRASS_MEADOW(null, null, null, null, MarineHabitat.Region.SEAGRASS_MEADOW, null),
        MARINE_ROCKY_OCEAN(null, null, null, null, MarineHabitat.Region.ROCKY_OCEAN, null),
        MARINE_SANDY_SHOALS(null, null, null, null, MarineHabitat.Region.SANDY_SHOALS, null),
        MARINE_ABYSSAL_OCEAN(null, null, null, null, MarineHabitat.Region.ABYSSAL_OCEAN, null),
        MARINE_POLAR_OCEAN(null, null, null, null, MarineHabitat.Region.POLAR_OCEAN, null),
        MARINE_VOLCANIC_OCEAN(null, null, null, null, MarineHabitat.Region.VOLCANIC_OCEAN, null),
        RIVER_MOUNTAIN(null, null, null, null, null, RiverMorphology.Type.MOUNTAIN),
        RIVER_FOOTHILL(null, null, null, null, null, RiverMorphology.Type.FOOTHILL),
        RIVER_LOWLAND(null, null, null, null, null, RiverMorphology.Type.LOWLAND),
        RIVER_BRAIDED(null, null, null, null, null, RiverMorphology.Type.BRAIDED),
        RIVER_ROCK(null, null, null, null, null, RiverMorphology.Type.ROCK),
        RIVER_DRY(null, null, null, null, null, RiverMorphology.Type.DRY),
        RIVER_WOODED(null, null, null, null, null, RiverMorphology.Type.WOODED),
        RIVER_MOUTH(null, null, null, null, null, RiverMorphology.Type.MOUTH),
        RIVER_QUIET(null, null, null, null, null, RiverMorphology.Type.QUIET),
        WONDER_CENOTE(null, "wonder_cenote", null, null, null, null),
        WONDER_TRAVERTINE(null, "wonder_travertine", null, null, null, null),
        WONDER_SALT_FLAT(null, "wonder_salt_flat", null, null, null, null),
        WONDER_BASALT_COLUMNS(null, "wonder_basalt_columns", null, null, null, null);

        final BiomeKind biome;
        final String labelKey;
        final TerrainEngine.GeologicalProvince province;
        final RegionalHabitat.Region landRegion;
        final MarineHabitat.Region marineRegion;
        final RiverMorphology.Type riverStyle;

        SearchTarget(
            BiomeKind biome,
            String labelKey,
            TerrainEngine.GeologicalProvince province,
            RegionalHabitat.Region landRegion,
            MarineHabitat.Region marineRegion,
            RiverMorphology.Type riverStyle
        ) {
            this.biome = biome;
            this.labelKey = labelKey;
            this.province = province;
            this.landRegion = landRegion;
            this.marineRegion = marineRegion;
            this.riverStyle = riverStyle;
        }

        static SearchTarget forLandRegion(RegionalHabitat.Region r) {
            for (SearchTarget t : values()) {
                if (t.landRegion == r) return t;
            }
            throw new IllegalArgumentException("Unknown land region: " + r);
        }

        static SearchTarget forMarineRegion(MarineHabitat.Region m) {
            for (SearchTarget t : values()) {
                if (t.marineRegion == m) return t;
            }
            throw new IllegalArgumentException("Unknown marine region: " + m);
        }

        static SearchTarget forRiverStyle(RiverMorphology.Type s) {
            for (SearchTarget t : values()) {
                if (t.riverStyle == s) return t;
            }
            throw new IllegalArgumentException("Unknown river style: " + s);
        }

        Component startedMessage() {
            return switch (this) {
                case WATERFALL -> StrataLocateCommand.message("fall_search", 8064);
                case CLIFF -> StrataLocateCommand.message("search");
                default -> StrataLocateCommand.message("locate_search");
            };
        }

        Component errorMessage() {
            return switch (this) {
                case WATERFALL -> StrataLocateCommand.message("fall_error");
                case CLIFF -> StrataLocateCommand.message("error");
                default -> StrataLocateCommand.message("locate_error");
            };
        }
    }
}
