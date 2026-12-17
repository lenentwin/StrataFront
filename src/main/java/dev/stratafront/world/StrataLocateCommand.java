package dev.stratafront.world;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import dev.stratafront.terrain.BiomeKind;
import dev.stratafront.terrain.CliffSearch;
import dev.stratafront.terrain.MountainFallSearch;
import dev.stratafront.terrain.MountainFallView;
import dev.stratafront.terrain.OceanAtolls;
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
        dispatcher.register(
            (LiteralArgumentBuilder)((LiteralArgumentBuilder)Commands.literal("strata")
                    .then(Commands.literal("info").executes(ctx -> showInfo((CommandSourceStack)ctx.getSource()))))
                .then(
                    ((LiteralArgumentBuilder)((LiteralArgumentBuilder)((LiteralArgumentBuilder)((LiteralArgumentBuilder)((LiteralArgumentBuilder)((LiteralArgumentBuilder)((LiteralArgumentBuilder)((LiteralArgumentBuilder)((LiteralArgumentBuilder)((LiteralArgumentBuilder)Commands.literal(
                                                                    "locate"
                                                                )
                                                                .requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS)))
                                                            .then(
                                                                Commands.literal("volcano")
                                                                    .executes(
                                                                        ctx -> startSearch(
                                                                            (CommandSourceStack)ctx.getSource(), StrataLocateCommand.SearchTarget.VOLCANO
                                                                        )
                                                                    )
                                                            ))
                                                        .then(
                                                            Commands.literal("waterfall")
                                                                .executes(
                                                                    ctx -> startSearch(
                                                                        (CommandSourceStack)ctx.getSource(), StrataLocateCommand.SearchTarget.WATERFALL
                                                                    )
                                                                )
                                                        ))
                                                    .then(
                                                        Commands.literal("rift")
                                                            .executes(
                                                                ctx -> startSearch((CommandSourceStack)ctx.getSource(), StrataLocateCommand.SearchTarget.RIFT)
                                                            )
                                                    ))
                                                .then(
                                                    Commands.literal("cherry_valley")
                                                        .executes(
                                                            ctx -> startSearch(
                                                                (CommandSourceStack)ctx.getSource(), StrataLocateCommand.SearchTarget.CHERRY_VALLEY
                                                            )
                                                        )
                                                ))
                                            .then(
                                                Commands.literal("tsingy")
                                                    .executes(ctx -> startSearch((CommandSourceStack)ctx.getSource(), StrataLocateCommand.SearchTarget.TSINGY))
                                            ))
                                        .then(Commands.literal("cancel").executes(ctx -> cancelSearch((CommandSourceStack)ctx.getSource()))))
                                    .then(
                                        Commands.literal("cliff")
                                            .executes(ctx -> startSearch((CommandSourceStack)ctx.getSource(), StrataLocateCommand.SearchTarget.CLIFF))
                                    ))
                                .then(
                                    Commands.literal("trench")
                                        .executes(ctx -> startSearch((CommandSourceStack)ctx.getSource(), StrataLocateCommand.SearchTarget.TRENCH))
                                ))
                            .then(
                                Commands.literal("atoll")
                                    .executes(ctx -> startSearch((CommandSourceStack)ctx.getSource(), StrataLocateCommand.SearchTarget.ATOLL))
                            ))
                        .then(
                            ((LiteralArgumentBuilder)((LiteralArgumentBuilder)((LiteralArgumentBuilder)((LiteralArgumentBuilder)Commands.literal("province")
                                                .then(
                                                    Commands.literal("granite")
                                                        .executes(
                                                            ctx -> startSearch(
                                                                (CommandSourceStack)ctx.getSource(), StrataLocateCommand.SearchTarget.PROVINCE_GRANITE
                                                            )
                                                        )
                                                ))
                                            .then(
                                                Commands.literal("dolomite")
                                                    .executes(
                                                        ctx -> startSearch(
                                                            (CommandSourceStack)ctx.getSource(), StrataLocateCommand.SearchTarget.PROVINCE_DOLOMITE
                                                        )
                                                    )
                                            ))
                                        .then(
                                            Commands.literal("red")
                                                .executes(
                                                    ctx -> startSearch((CommandSourceStack)ctx.getSource(), StrataLocateCommand.SearchTarget.PROVINCE_RED)
                                                )
                                        ))
                                    .then(
                                        Commands.literal("basalt")
                                            .executes(ctx -> startSearch((CommandSourceStack)ctx.getSource(), StrataLocateCommand.SearchTarget.PROVINCE_BASALT))
                                    ))
                                .then(
                                    Commands.literal("slate")
                                        .executes(ctx -> startSearch((CommandSourceStack)ctx.getSource(), StrataLocateCommand.SearchTarget.PROVINCE_SLATE))
                                )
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
        return 1;
    }

    static Component earlyRejection(TerrainSettings settings, StrataLocateCommand.SearchTarget target) {
        return switch (target) {
            case VOLCANO -> !(settings.mountains() <= 0.05) && !(settings.option(WorldOption.VOLCANO_FREQUENCY) <= 0.001) ? null : message("no_volcano");
            case WATERFALL, TRENCH -> null;
            case RIFT -> settings.mountains() <= 0.01 ? message("no_rift") : null;
            case CHERRY_VALLEY, TSINGY -> settings.rule(target.biome).weight() <= 0.0 ? message("no_biome", message(target.labelKey)) : null;
            case CLIFF -> !(settings.option(WorldOption.COASTAL_PLATEAU_MAX) < 1.0)
                    && (!(settings.rule(BiomeKind.SEA_CLIFFS).weight() <= 0.0) || !(settings.rule(BiomeKind.WHITE_CLIFFS).weight() <= 0.0))
                ? null
                : message("no_cliff");
            case ATOLL -> !OceanAtolls.canGenerate(settings) ? message("no_atoll") : null;
            case PROVINCE_GRANITE, PROVINCE_DOLOMITE, PROVINCE_RED, PROVINCE_BASALT, PROVINCE_SLATE -> settings.mountains() <= 0.001
                ? message("no_province", target.province.name().toLowerCase(Locale.ROOT))
                : null;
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
        if (!(engine.settings().rule(target).weight() <= 0.0) && boxIntersectsHorizontalLimit(originX, originZ, 13440L)) {
            for (int r = 0; r <= 140; r++) {
                for (int dz = -r; dz <= r; dz++) {
                    int stride = Math.abs(dz) == r ? 1 : 2 * r;

                    for (int dx = -r; dx <= r; dx += stride) {
                        if (cancelled.getAsBoolean()) {
                            return null;
                        }

                        long lx = originX + dx * 96L;
                        long lz = originZ + dz * 96L;
                        if (withinHorizontalLimit(lx, lz)) {
                            int x = (int)lx;
                            int z = (int)lz;
                            TerrainEngine.Column col = engine.sample(x, z);
                            if (col.biome() == target) {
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
                case CHERRY_VALLEY, TSINGY -> {
                    int[] hit = StrataLocateCommand.findBiome(engine, fx, fz, this.target.biome, this::cancelled);
                    yield () -> {
                        Component label = StrataLocateCommand.message(this.target.labelKey);
                        if (hit == null) {
                            this.source.sendFailure(StrataLocateCommand.message("no_biome", label));
                        } else {
                            StrataLocateCommand.sendFound(this.source, label, this.from, hit[0], hit[1] + 10, hit[2]);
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
