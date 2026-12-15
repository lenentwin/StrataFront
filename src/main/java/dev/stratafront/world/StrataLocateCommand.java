package dev.stratafront.world;

import com.mojang.brigadier.CommandDispatcher;
import dev.stratafront.terrain.BiomeKind;
import dev.stratafront.terrain.CliffSearch;
import dev.stratafront.terrain.MountainFallSearch;
import dev.stratafront.terrain.MountainFallView;
import dev.stratafront.terrain.MountainFallView.Cell;
import dev.stratafront.terrain.MountainWaterfalls;
import dev.stratafront.terrain.TerrainEngine;
import dev.stratafront.terrain.TerrainSettings;
import dev.stratafront.terrain.WorldOption;
import java.util.Locale;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.LevelChunk;

/**
 * Exploration & diagnostics command suite ({@code /strata locate ...} and {@code /strata info}).
 * Locates StrataFront's tectonic landmarks (volcanoes, mega-waterfalls, mountain rifts, cherry valleys,
 * Tsingy karst canyons, coastal cliffs, abyssal trenches, coral atolls, and geological provinces).
 */
public final class StrataLocateCommand {
    private StrataLocateCommand() {}

    private static net.minecraft.network.chat.MutableComponent message(String key, Object... args) {
        return Component.translatable("stratafront_wgo.command." + key, args);
    }

    private static String decimal(double value) {
        return String.format(java.util.Locale.ROOT, "%.2f", value);
    }

    public static void register() {
        CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) -> registerCommands(dispatcher));
        ServerLifecycleEvents.SERVER_STOPPING.register(server -> ACTIVE.forEach((key, job) -> {
            if (key.server == server && ACTIVE.remove(key, job)) SEARCHES.remove(job);
        }));
    }

    static final int BIOME_STEP = 96;
    static final int BIOME_MAX_RING = 140;
    static final int TRENCH_STEP = 128;
    static final int TRENCH_MAX_RING = 120;
    static final int PROVINCE_STEP = 192;
    static final int PROVINCE_MAX_RING = 100;
    private static final int CLIFF_RADIUS = 13_440;
    private static final int ATOLL_RADIUS = 15_360;
    private static final int VOLCANO_CELL_RADIUS = 3;
    private static final int RIFT_CELL_RADIUS = 2;

    static void registerCommands(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal("strata")
            .then(Commands.literal("info").executes(ctx -> showInfo(ctx.getSource())))
            .then(Commands.literal("locate")
                .requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS))
                .then(Commands.literal("volcano").executes(ctx -> startSearch(ctx.getSource(), SearchTarget.VOLCANO)))
                .then(Commands.literal("waterfall").executes(ctx -> startSearch(ctx.getSource(), SearchTarget.WATERFALL)))
                .then(Commands.literal("rift").executes(ctx -> startSearch(ctx.getSource(), SearchTarget.RIFT)))
                .then(Commands.literal("cherry_valley").executes(ctx -> startSearch(ctx.getSource(), SearchTarget.CHERRY_VALLEY)))
                .then(Commands.literal("tsingy").executes(ctx -> startSearch(ctx.getSource(), SearchTarget.TSINGY)))
                .then(Commands.literal("cancel").executes(ctx -> cancelSearch(ctx.getSource())))
                .then(Commands.literal("cliff").executes(ctx -> startSearch(ctx.getSource(), SearchTarget.CLIFF)))
                .then(Commands.literal("trench").executes(ctx -> startSearch(ctx.getSource(), SearchTarget.TRENCH)))
                .then(Commands.literal("atoll").executes(ctx -> startSearch(ctx.getSource(), SearchTarget.ATOLL)))
                .then(Commands.literal("province")
                    .then(Commands.literal("granite").executes(ctx -> startSearch(ctx.getSource(), SearchTarget.PROVINCE_GRANITE)))
                    .then(Commands.literal("dolomite").executes(ctx -> startSearch(ctx.getSource(), SearchTarget.PROVINCE_DOLOMITE)))
                    .then(Commands.literal("red").executes(ctx -> startSearch(ctx.getSource(), SearchTarget.PROVINCE_RED)))
                    .then(Commands.literal("basalt").executes(ctx -> startSearch(ctx.getSource(), SearchTarget.PROVINCE_BASALT)))
                    .then(Commands.literal("slate").executes(ctx -> startSearch(ctx.getSource(), SearchTarget.PROVINCE_SLATE)))
                )
            )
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
        if (engine == null) return 0;
        BlockPos p = BlockPos.containing(source.getPosition());
        TerrainEngine.Column col = engine.sample(p.getX(), p.getZ());
        TerrainEngine.GeologicalProvince prov = engine.geologicalProvinceAt(p.getX(), p.getZ());
        double uplift = engine.mountainUpliftAt(p.getX(), p.getZ());
        double incision = engine.mountainIncisionAt(p.getX(), p.getZ());
        double vInf = engine.volcanoInfluenceAt(p.getX(), p.getZ());
        var b = engine.bounds();
        BiomeKind surface = engine.surfaceBiome(p.getX(), p.getZ(), col);
        source.sendSuccess(() -> message("info", surface.id(), prov.name().toLowerCase(Locale.ROOT),
            col.height(), b.minY(), b.maxY() - 1, decimal(col.slope()), Math.round(uplift), decimal(incision),
            decimal(vInf)).withStyle(ChatFormatting.AQUA), false);
        var report = SurfaceReport.sample(engine, source.getLevel().getSeed(), p.getX(), p.getZ());
        int algoVer = engine.settings().algorithmVersion();
        Component versionTag = engine.settings().isLegacyAlgorithmVersion()
            ? message("algorithm_legacy")
            : message("algorithm_version", algoVer);
        source.sendSuccess(() -> message("surface", message("water_" + report.water()),
            report.depth() > 0 ? Integer.toString(report.level()) : "—", report.depth(),
            net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(report.material().getBlock()).toString(),
            report.marineShore() ? message("yes") : message("no"))
            .append(Component.literal(" | ")).append(versionTag).withStyle(ChatFormatting.AQUA), false);
        return 1;
    }

    private record SearchKey(net.minecraft.server.MinecraftServer server, Object sender) {
        static SearchKey of(CommandSourceStack source) {
            var entity = source.getEntity();
            return new SearchKey(source.getServer(), entity == null ? source.getTextName() : entity.getUUID());
        }
    }

    enum SearchTarget {
        VOLCANO(null, null, null),
        WATERFALL(null, null, null),
        RIFT(null, null, null),
        CHERRY_VALLEY(BiomeKind.CHERRY_GROVE, "cherry", null),
        TSINGY(BiomeKind.TSINGY_SPIRES, "tsingy", null),
        CLIFF(null, null, null),
        TRENCH(null, null, null),
        ATOLL(null, null, null),
        PROVINCE_GRANITE(null, null, TerrainEngine.GeologicalProvince.ALPINE_GRANITE),
        PROVINCE_DOLOMITE(null, null, TerrainEngine.GeologicalProvince.DOLOMITE_LIMESTONE),
        PROVINCE_RED(null, null, TerrainEngine.GeologicalProvince.RED_OROGEN),
        PROVINCE_BASALT(null, null, TerrainEngine.GeologicalProvince.BASALT_SHIELD),
        PROVINCE_SLATE(null, null, TerrainEngine.GeologicalProvince.SLATE_HIGHLANDS);

        final BiomeKind biome;
        final String labelKey;
        final TerrainEngine.GeologicalProvince province;

        SearchTarget(BiomeKind biome, String labelKey, TerrainEngine.GeologicalProvince province) {
            this.biome = biome;
            this.labelKey = labelKey;
            this.province = province;
        }

        Component startedMessage() {
            return switch (this) {
                case WATERFALL -> message("fall_search", MountainFallSearch.RADIUS);
                case CLIFF -> message("search");
                default -> message("locate_search");
            };
        }

        Component errorMessage() {
            return switch (this) {
                case WATERFALL -> message("fall_error");
                case CLIFF -> message("error");
                default -> message("locate_error");
            };
        }
    }

    /**
     * Rejects targets that are mathematically impossible under {@code settings} before touching
     * {@link #ACTIVE}, queuing work, or allocating a {@link TerrainEngine}.
     */
    static Component earlyRejection(TerrainSettings settings, SearchTarget target) {
        return switch (target) {
            case VOLCANO -> (settings.mountains() <= 0.05 || settings.option(WorldOption.VOLCANO_FREQUENCY) <= 0.001)
                ? message("no_volcano") : null;
            case RIFT -> settings.mountains() <= 0.01 ? message("no_rift") : null;
            case CHERRY_VALLEY, TSINGY -> settings.rule(target.biome).weight() <= 0
                ? message("no_biome", message(target.labelKey)) : null;
            case CLIFF -> (settings.option(WorldOption.COASTAL_PLATEAU_MAX) < 1
                || (settings.rule(BiomeKind.SEA_CLIFFS).weight() <= 0 && settings.rule(BiomeKind.WHITE_CLIFFS).weight() <= 0))
                ? message("no_cliff") : null;
            case ATOLL -> (settings.option(WorldOption.OCEAN_RELIEF) <= 0.001 || settings.landscape().landFill() >= 0.999)
                ? message("no_atoll") : null;
            case PROVINCE_GRANITE, PROVINCE_DOLOMITE, PROVINCE_RED, PROVINCE_BASALT, PROVINCE_SLATE ->
                settings.mountains() <= 0.001
                    ? message("no_province", target.province.name().toLowerCase(Locale.ROOT)) : null;
            case WATERFALL, TRENCH -> null;
        };
    }

    static boolean withinHorizontalLimit(long x, long z) {
        return x > -StrataHeightBypass.SAFE_HORIZONTAL_LIMIT && x < StrataHeightBypass.SAFE_HORIZONTAL_LIMIT
            && z > -StrataHeightBypass.SAFE_HORIZONTAL_LIMIT && z < StrataHeightBypass.SAFE_HORIZONTAL_LIMIT;
    }

    private static boolean boxIntersectsHorizontalLimit(int originX, int originZ, long maxReach) {
        long limit = StrataHeightBypass.SAFE_HORIZONTAL_LIMIT;
        return (long) originX - maxReach < limit && (long) originX + maxReach > -limit
            && (long) originZ - maxReach < limit && (long) originZ + maxReach > -limit;
    }

    /** Perimeter-only ring scan preserving exact (r, dz, dx) visit order and stopping cooperatively on cancel. */
    static int[] findBiome(TerrainEngine engine, int originX, int originZ, BiomeKind target, BooleanSupplier cancelled) {
        if (engine.settings().rule(target).weight() <= 0
            || !boxIntersectsHorizontalLimit(originX, originZ, (long) BIOME_MAX_RING * BIOME_STEP)) {
            return null;
        }
        for (int r = 0; r <= BIOME_MAX_RING; r++) {
            for (int dz = -r; dz <= r; dz++) {
                int stride = Math.abs(dz) == r ? 1 : 2 * r;
                for (int dx = -r; dx <= r; dx += stride) {
                    if (cancelled.getAsBoolean()) return null;
                    long lx = (long) originX + (long) dx * BIOME_STEP;
                    long lz = (long) originZ + (long) dz * BIOME_STEP;
                    if (!withinHorizontalLimit(lx, lz)) continue;
                    int x = (int) lx;
                    int z = (int) lz;
                    TerrainEngine.Column col = engine.sample(x, z);
                    if (col.biome() == target) {
                        return new int[]{x, col.height(), z};
                    }
                }
            }
        }
        return null;
    }

    /** Perimeter-only deep-ocean trench scan preserving exact (r, dz, dx) visit order. */
    static int[] findTrench(TerrainEngine engine, int originX, int originZ, BooleanSupplier cancelled) {
        if (!boxIntersectsHorizontalLimit(originX, originZ, (long) TRENCH_MAX_RING * TRENCH_STEP)) {
            return null;
        }
        for (int r = 0; r <= TRENCH_MAX_RING; r++) {
            for (int dz = -r; dz <= r; dz++) {
                int stride = Math.abs(dz) == r ? 1 : 2 * r;
                for (int dx = -r; dx <= r; dx += stride) {
                    if (cancelled.getAsBoolean()) return null;
                    long lx = (long) originX + (long) dx * TRENCH_STEP;
                    long lz = (long) originZ + (long) dz * TRENCH_STEP;
                    if (!withinHorizontalLimit(lx, lz)) continue;
                    int x = (int) lx;
                    int z = (int) lz;
                    if (engine.inlandAt(x, z) > -0.10) continue;
                    TerrainEngine.Column col = engine.sample(x, z);
                    if (col.height() <= -50) {
                        return new int[]{x, col.height(), z};
                    }
                }
            }
        }
        return null;
    }

    /** Perimeter-only geological province scan preserving exact (r, dz, dx) visit order. */
    static int[] findProvince(TerrainEngine engine, int originX, int originZ,
                              TerrainEngine.GeologicalProvince target, BooleanSupplier cancelled) {
        if (engine.settings().mountains() <= 0.001
            || !boxIntersectsHorizontalLimit(originX, originZ, (long) PROVINCE_MAX_RING * PROVINCE_STEP)) {
            return null;
        }
        for (int r = 0; r <= PROVINCE_MAX_RING; r++) {
            for (int dz = -r; dz <= r; dz++) {
                int stride = Math.abs(dz) == r ? 1 : 2 * r;
                for (int dx = -r; dx <= r; dx += stride) {
                    if (cancelled.getAsBoolean()) return null;
                    long lx = (long) originX + (long) dx * PROVINCE_STEP;
                    long lz = (long) originZ + (long) dz * PROVINCE_STEP;
                    if (!withinHorizontalLimit(lx, lz)) continue;
                    int x = (int) lx;
                    int z = (int) lz;
                    if (engine.geologicalProvinceAt(x, z) == target && engine.mountainUpliftAt(x, z) > 60.0) {
                        TerrainEngine.Column col = engine.sample(x, z);
                        return new int[]{x, col.height(), z};
                    }
                }
            }
        }
        return null;
    }

    private static final ConcurrentHashMap<SearchKey, Search> ACTIVE = new ConcurrentHashMap<>();
    private static final ThreadPoolExecutor SEARCHES = new ThreadPoolExecutor(0, 1, 15, TimeUnit.SECONDS,
        new ArrayBlockingQueue<>(4), Thread.ofPlatform().daemon().name("StrataFront-locate").factory());

    private static int cancelSearch(CommandSourceStack source) {
        var job = ACTIVE.remove(SearchKey.of(source));
        if (job != null) SEARCHES.remove(job);
        source.sendSuccess(() -> job != null ? message("cancel") : message("idle"), false);
        return job != null ? 1 : 0;
    }

    private static int startSearch(CommandSourceStack source, SearchTarget target) {
        var level = source.getLevel();
        if (level == null || !(level.getChunkSource().getGenerator() instanceof StrataGenerator generator)) {
            source.sendFailure(message("wrong_world"));
            return 0;
        }
        Component rejected = earlyRejection(generator.settings(), target);
        if (rejected != null) {
            source.sendFailure(rejected);
            return 0;
        }
        var job = new Search(source, target, generator, level.getSeed());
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
    }

    /** The job itself is the identity token. Keep it active until delivery, even on failure or Error. */
    private static final class Search implements Runnable {
        private final SearchKey key;
        private final CommandSourceStack source;
        private final BlockPos from;
        private final SearchTarget target;
        private final StrataGenerator generator;
        private final long seed;

        Search(CommandSourceStack source, SearchTarget target, StrataGenerator generator, long seed) {
            this.key = SearchKey.of(source);
            this.source = source;
            this.from = BlockPos.containing(source.getPosition()).immutable();
            this.target = target;
            this.generator = generator;
            this.seed = seed;
        }

        private boolean cancelled() {
            return ACTIVE.get(key) != this || !key.server.isRunning();
        }

        @Override public void run() {
            if (cancelled()) {
                ACTIVE.remove(key, this);
                return;
            }
            boolean handedOff = false;
            try {
                Runnable reply;
                try {
                    reply = lookup();
                } catch (RuntimeException error) {
                    System.getLogger("StrataFront").log(System.Logger.Level.ERROR, target + " search failed", error);
                    reply = () -> source.sendFailure(target.errorMessage());
                }
                if (reply != null) {
                    handedOff = deliver(reply);
                }
            } finally {
                if (!handedOff) {
                    ACTIVE.remove(key, this);
                }
            }
        }

        // Worker: no live level, chunk, entity, registry or chat access. Build all messages on the server thread.
        private Runnable lookup() {
            var engine = generator.terrain(seed);
            int fx = from.getX(), fz = from.getZ();
            return switch (target) {
                case VOLCANO -> {
                    int[] hit = engine.nearestVolcano(fx, fz, VOLCANO_CELL_RADIUS, this::cancelled);
                    yield () -> {
                        if (hit == null) {
                            source.sendFailure(message("no_volcano"));
                        } else {
                            Component kind = hit[3] == 1 ? message("active") : message("dormant");
                            sendFound(source, kind, from, hit[0], hit[1] + 24, hit[2]);
                        }
                    };
                }
                case WATERFALL -> {
                    var hit = MountainFallSearch.find(engine, seed, fx, fz,
                        MountainFallSearch.RADIUS, this::cancelled);
                    yield () -> hit.ifPresentOrElse(h -> sendWaterfall(source, from, h),
                        () -> source.sendFailure(message("no_falls", MountainFallSearch.RADIUS)));
                }
                case RIFT -> {
                    int[] hit = engine.nearestRift(fx, fz, RIFT_CELL_RADIUS, this::cancelled);
                    yield () -> {
                        if (hit == null) {
                            source.sendFailure(message("no_rift"));
                        } else {
                            sendFound(source, message("rift"), from, hit[0], hit[1] + 20, hit[2]);
                        }
                    };
                }
                case CHERRY_VALLEY, TSINGY -> {
                    int[] hit = findBiome(engine, fx, fz, target.biome, this::cancelled);
                    yield () -> {
                        Component label = message(target.labelKey);
                        if (hit == null) {
                            source.sendFailure(message("no_biome", label));
                        } else {
                            sendFound(source, label, from, hit[0], hit[1] + 10, hit[2]);
                        }
                    };
                }
                case CLIFF -> {
                    var hit = CliffSearch.find(engine, fx, fz, CLIFF_RADIUS, this::cancelled);
                    yield () -> hit.ifPresentOrElse(h -> sendFound(source, h.biome() == BiomeKind.WHITE_CLIFFS
                            ? message("white") : message("sea"), from, h.x(), h.y() + 12, h.z()),
                        () -> source.sendFailure(message("no_cliff")));
                }
                case TRENCH -> {
                    int[] hit = findTrench(engine, fx, fz, this::cancelled);
                    yield () -> {
                        if (hit == null) {
                            source.sendFailure(message("no_trench"));
                        } else {
                            sendFound(source, message("trench", hit[1]), from, hit[0], TerrainEngine.SEA_LEVEL + 4, hit[2]);
                        }
                    };
                }
                case ATOLL -> {
                    var hit = engine.nearestAtoll(fx, fz, ATOLL_RADIUS, this::cancelled);
                    yield () -> hit.ifPresentOrElse(atoll -> sendFound(source, message("atoll"), from,
                            atoll.x(), TerrainEngine.SEA_LEVEL + 4, atoll.z()),
                        () -> source.sendFailure(message("no_atoll")));
                }
                case PROVINCE_GRANITE, PROVINCE_DOLOMITE, PROVINCE_RED, PROVINCE_BASALT, PROVINCE_SLATE -> {
                    int[] hit = findProvince(engine, fx, fz, target.province, this::cancelled);
                    yield () -> {
                        String name = target.province.name().toLowerCase(Locale.ROOT);
                        if (hit == null) {
                            source.sendFailure(message("no_province", name));
                        } else {
                            sendFound(source, message("province", name), from, hit[0], hit[1] + 16, hit[2]);
                        }
                    };
                }
            };
        }

        private boolean deliver(Runnable reply) {
            if (cancelled()) {
                ACTIVE.remove(key, this);
                return false;
            }
            try {
                key.server.execute(() -> {
                    if (!ACTIVE.remove(key, this) || !key.server.isRunning()) return;
                    var level = source.getLevel();
                    if (level == null || key.server.getLevel(level.dimension()) != level) return;
                    var entity = source.getEntity();
                    if (entity != null && (entity.isRemoved() || entity.level() != level)) return;
                    reply.run();
                });
                return true;
            } catch (RejectedExecutionException stopped) {
                ACTIVE.remove(key, this);
                return false;
            }
        }
    }

    /** Called only by Search.deliver, after cancellation, server, level and sender checks. */
    private static void sendWaterfall(CommandSourceStack source, BlockPos from, MountainWaterfalls.Site site) {
        int distance = (int) Math.round(Math.hypot(site.upperX() - from.getX(), site.upperZ() - from.getZ()));
        var lower = MountainFallView.lower(site, new LoadedShore(source.getLevel()));
        Component upperLink = waterfallLink("fall_upper", site.upperX(), site.upperWaterY() + 8, site.upperZ());
        Component shore = switch (lower.status()) {
            case READY -> waterfallLink("fall_lower", lower.x(), lower.feetY().orElseThrow(), lower.z());
            case UNLOADED -> message("fall_unloaded", lower.x(), lower.z()).withStyle(ChatFormatting.GRAY);
            case OBSTRUCTED -> message("fall_obstructed", lower.x(), lower.z()).withStyle(ChatFormatting.GRAY);
        };
        source.sendSuccess(() -> message("found", message("falls", site.drop()), distance)
            .withStyle(ChatFormatting.GOLD).append("\n").append(upperLink).append("\n").append(shore), false);
    }

    private static Component waterfallLink(String label, int x, int y, int z) {
        String tp = "/tp @s " + x + " " + y + " " + z;
        return message(label).append(" [" + x + ", " + y + ", " + z + "]")
            .withStyle(style -> style.withColor(ChatFormatting.GREEN).withUnderlined(true)
                .withClickEvent(new ClickEvent.SuggestCommand(tp))
                .withHoverEvent(new HoverEvent.ShowText(message(label + "_hover", tp))));
    }

    /** Server thread only. No level.getBlockState/getChunk: never load or generate missing chunks. */
    private static final class LoadedShore implements MountainFallView.Probe {
        private final ServerLevel level;
        private final BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        private int chunkX = Integer.MIN_VALUE, chunkZ;
        private LevelChunk chunk;

        LoadedShore(ServerLevel level) {
            this.level = level;
        }

        @Override public Cell at(int x, int y, int z) {
            int cx = x >> 4, cz = z >> 4;
            if (cx != chunkX || cz != chunkZ) {
                chunkX = cx;
                chunkZ = cz;
                chunk = level.getChunkSource().getChunkNow(cx, cz);
            }
            if (chunk == null) return Cell.UNKNOWN;
            pos.set(x, y, z);
            if (!level.getWorldBorder().isWithinBounds(pos)) return Cell.BLOCKED;
            var state = chunk.getBlockState(pos);
            if (state.isAir()) return Cell.AIR;
            // Deliberately narrow: no plants, fluids, falling blocks, ice or hot surfaces.
            if (state.is(Blocks.STONE) || state.is(Blocks.ANDESITE) || state.is(Blocks.TUFF)
                || state.is(Blocks.COBBLESTONE) || state.is(Blocks.MOSSY_COBBLESTONE)
                || state.is(Blocks.MOSS_BLOCK) || state.is(Blocks.DIRT) || state.is(Blocks.GRASS_BLOCK)
                || state.is(Blocks.GRANITE) || state.is(Blocks.DIORITE)) return Cell.FLOOR;
            return Cell.BLOCKED;
        }
    }

    private static int sendFound(CommandSourceStack source, Component label, BlockPos from, int x, int y, int z) {
        int dist = (int) Math.round(Math.hypot(x - from.getX(), z - from.getZ()));
        String tp = "/tp @s " + x + " " + y + " " + z;
        Component coords = Component.literal("[" + x + ", " + y + ", " + z + "]")
            .withStyle(style -> style
                .withColor(ChatFormatting.GREEN)
                .withUnderlined(true)
                .withClickEvent(new ClickEvent.SuggestCommand(tp))
                .withHoverEvent(new HoverEvent.ShowText(message("hover", tp))));
        source.sendSuccess(() -> message("found", label, dist)
            .withStyle(ChatFormatting.GOLD).append(coords), false);
        return 1;
    }
}
