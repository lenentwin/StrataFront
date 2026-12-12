package dev.stratafront.world;

import com.mojang.brigadier.CommandDispatcher;
import dev.stratafront.terrain.BiomeKind;
import dev.stratafront.terrain.CliffSearch;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import dev.stratafront.terrain.MountainWaterfalls;
import dev.stratafront.terrain.TerrainEngine;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.server.level.ServerLevel;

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
    }

    private static void registerCommands(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal("strata")
            .then(Commands.literal("info").executes(ctx -> showInfo(ctx.getSource())))
            .then(Commands.literal("locate")
                .then(Commands.literal("volcano").executes(ctx -> locateVolcano(ctx.getSource())))
                .then(Commands.literal("waterfall").executes(ctx -> locateWaterfall(ctx.getSource())))
                .then(Commands.literal("rift").executes(ctx -> locateRift(ctx.getSource())))
                .then(Commands.literal("cherry_valley").executes(ctx -> locateBiome(ctx.getSource(), BiomeKind.CHERRY_GROVE, message("cherry"))))
                .then(Commands.literal("tsingy").executes(ctx -> locateBiome(ctx.getSource(), BiomeKind.TSINGY_SPIRES, message("tsingy"))))
                .then(Commands.literal("cancel").executes(ctx -> cancelSearch(ctx.getSource())))
                .then(Commands.literal("cliff").executes(ctx -> locateCoastalCliff(ctx.getSource())))
                .then(Commands.literal("trench").executes(ctx -> locateOceanFeature(ctx.getSource(), true)))
                .then(Commands.literal("atoll").executes(ctx -> locateOceanFeature(ctx.getSource(), false)))
                .then(Commands.literal("province")
                    .then(Commands.literal("granite").executes(ctx -> locateProvince(ctx.getSource(), TerrainEngine.GeologicalProvince.ALPINE_GRANITE)))
                    .then(Commands.literal("dolomite").executes(ctx -> locateProvince(ctx.getSource(), TerrainEngine.GeologicalProvince.DOLOMITE_LIMESTONE)))
                    .then(Commands.literal("red").executes(ctx -> locateProvince(ctx.getSource(), TerrainEngine.GeologicalProvince.RED_OROGEN)))
                    .then(Commands.literal("basalt").executes(ctx -> locateProvince(ctx.getSource(), TerrainEngine.GeologicalProvince.BASALT_SHIELD)))
                    .then(Commands.literal("slate").executes(ctx -> locateProvince(ctx.getSource(), TerrainEngine.GeologicalProvince.SLATE_HIGHLANDS)))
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
        source.sendSuccess(() -> message("info", col.biome().id(), prov.name().toLowerCase(java.util.Locale.ROOT),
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

    private static int locateVolcano(CommandSourceStack source) {
        TerrainEngine engine = engineFor(source);
        if (engine == null) return 0;
        BlockPos p = BlockPos.containing(source.getPosition());
        int[] hit = engine.nearestVolcano(p.getX(), p.getZ(), 3);
        if (hit == null) {
            source.sendFailure(message("no_volcano"));
            return 0;
        }
        Component kind = hit[3] == 1 ? message("active") : message("dormant");
        return sendFound(source, kind, p, hit[0], hit[1] + 24, hit[2]);
    }

    private static int locateRift(CommandSourceStack source) {
        TerrainEngine engine = engineFor(source);
        if (engine == null) return 0;
        BlockPos p = BlockPos.containing(source.getPosition());
        int[] hit = engine.nearestRift(p.getX(), p.getZ(), 2);
        if (hit == null) {
            source.sendFailure(message("no_rift"));
            return 0;
        }
        return sendFound(source, message("rift"), p, hit[0], hit[1] + 20, hit[2]);
    }

    private static int locateWaterfall(CommandSourceStack source) {
        TerrainEngine engine = engineFor(source);
        if (engine == null) return 0;
        long seed = source.getLevel().getSeed();
        BlockPos p = BlockPos.containing(source.getPosition());
        int baseGx = Math.floorDiv(p.getX(), 384);
        int baseGz = Math.floorDiv(p.getZ(), 384);
        MountainWaterfalls.Site best = null;
        double bestDist2 = Double.POSITIVE_INFINITY;
        for (int r = 0; r <= 18; r++) {
            for (int dz = -r; dz <= r; dz++) {
                for (int dx = -r; dx <= r; dx++) {
                    if (Math.max(Math.abs(dx), Math.abs(dz)) != r) continue;
                    MountainWaterfalls.Site site = MountainWaterfalls.siteAtCell(engine, seed, baseGx + dx, baseGz + dz);
                    if (site == null) continue;
                    double d2 = (double) (site.upperX() - p.getX()) * (site.upperX() - p.getX())
                        + (double) (site.upperZ() - p.getZ()) * (site.upperZ() - p.getZ());
                    if (d2 < bestDist2) {
                        bestDist2 = d2;
                        best = site;
                    }
                }
            }
            if (best != null) break;
        }
        if (best == null) {
            source.sendFailure(message("no_falls"));
            return 0;
        }
        return sendFound(source, message("falls", best.drop()), p, best.upperX(), best.upperWaterY() + 8, best.upperZ());
    }

    private static int locateBiome(CommandSourceStack source, BiomeKind target, Component label) {
        TerrainEngine engine = engineFor(source);
        if (engine == null) return 0;
        BlockPos p = BlockPos.containing(source.getPosition());
        int step = 96;
        for (int r = 0; r <= 140; r++) {
            for (int dz = -r; dz <= r; dz++) {
                for (int dx = -r; dx <= r; dx++) {
                    if (Math.max(Math.abs(dx), Math.abs(dz)) != r) continue;
                    int x = p.getX() + dx * step;
                    int z = p.getZ() + dz * step;
                    TerrainEngine.Column col = engine.sample(x, z);
                    if (col.biome() == target) {
                        return sendFound(source, label, p, x, col.height() + 10, z);
                    }
                }
            }
        }
        source.sendFailure(message("no_biome", label));
        return 0;
    }

    private record SearchKey(net.minecraft.server.MinecraftServer server, Object sender) {
        static SearchKey of(CommandSourceStack source) {
            var entity = source.getEntity();
            return new SearchKey(source.getServer(), entity == null ? source.getTextName() : entity.getUUID());
        }
    }

    private static final ConcurrentHashMap<SearchKey, Object> ACTIVE = new ConcurrentHashMap<>();
    private static final ThreadPoolExecutor SEARCHES = new ThreadPoolExecutor(0, 1, 15, TimeUnit.SECONDS,
        new ArrayBlockingQueue<>(4), Thread.ofPlatform().daemon().name("StrataFront-locate").factory());

    private static int cancelSearch(CommandSourceStack source) {
        boolean cancelled = ACTIVE.remove(SearchKey.of(source)) != null;
        source.sendSuccess(() -> cancelled ? message("cancel") : message("idle"), false);
        return cancelled ? 1 : 0;
    }

    private static int locateCoastalCliff(CommandSourceStack source) {
        TerrainEngine engine = engineFor(source);
        if (engine == null) return 0;
        var from = BlockPos.containing(source.getPosition());
        var key = SearchKey.of(source);
        var token = new Object();
        if (ACTIVE.putIfAbsent(key, token) != null) {
            source.sendFailure(message("busy"));
            return 0;
        }
        try {
            SEARCHES.execute(() -> {
                try {
                    var hit = CliffSearch.find(engine, from.getX(), from.getZ(), 13_440,
                        () -> ACTIVE.get(key) != token || !key.server.isRunning());
                    if (!key.server.isRunning()) {
                        ACTIVE.remove(key, token);
                        return;
                    }
                    key.server.execute(() -> {
                        if (!ACTIVE.remove(key, token)) return;
                        var entity = source.getEntity();
                        if (entity != null && (entity.isRemoved() || entity.level() != source.getLevel())) return;
                        hit.ifPresentOrElse(h -> sendFound(source, h.biome() == BiomeKind.WHITE_CLIFFS
                                ? message("white") : message("sea"), from, h.x(), h.y() + 12, h.z()),
                            () -> source.sendFailure(message("no_cliff")));
                    });
                } catch (RuntimeException error) {
                    if (ACTIVE.remove(key, token) && key.server.isRunning()) {
                        key.server.execute(() -> source.sendFailure(message("error")));
                    }
                    System.getLogger("StrataFront").log(System.Logger.Level.ERROR, "Cliff search failed", error);
                }
            });
        } catch (RejectedExecutionException full) {
            ACTIVE.remove(key, token);
            source.sendFailure(message("full"));
            return 0;
        }
        source.sendSuccess(() -> message("search"), false);
        return 1;
    }

    private static int locateOceanFeature(CommandSourceStack source, boolean trench) {
        TerrainEngine engine = engineFor(source);
        if (engine == null) return 0;
        BlockPos p = BlockPos.containing(source.getPosition());
        if (!trench) {
            var hit = engine.nearestAtoll(p.getX(), p.getZ(), 15_360);
            if (hit.isEmpty()) {
                source.sendFailure(message("no_atoll"));
                return 0;
            }
            var atoll = hit.get();
            return sendFound(source, message("atoll"), p, atoll.x(), TerrainEngine.SEA_LEVEL + 4, atoll.z());
        }
        int step = 128;
        for (int r = 0; r <= 120; r++) {
            for (int dz = -r; dz <= r; dz++) {
                for (int dx = -r; dx <= r; dx++) {
                    if (Math.max(Math.abs(dx), Math.abs(dz)) != r) continue;
                    int x = p.getX() + dx * step;
                    int z = p.getZ() + dz * step;
                    if (engine.inlandAt(x, z) > -0.10) continue;
                    TerrainEngine.Column col = engine.sample(x, z);
                    if (col.height() <= -50) {
                        return sendFound(source, message("trench", col.height()), p, x, TerrainEngine.SEA_LEVEL + 4, z);
                    }
                }
            }
        }
        source.sendFailure(message("no_trench"));
        return 0;
    }

    private static int locateProvince(CommandSourceStack source, TerrainEngine.GeologicalProvince target) {
        TerrainEngine engine = engineFor(source);
        if (engine == null) return 0;
        BlockPos p = BlockPos.containing(source.getPosition());
        int step = 192;
        for (int r = 0; r <= 100; r++) {
            for (int dz = -r; dz <= r; dz++) {
                for (int dx = -r; dx <= r; dx++) {
                    if (Math.max(Math.abs(dx), Math.abs(dz)) != r) continue;
                    int x = p.getX() + dx * step;
                    int z = p.getZ() + dz * step;
                    if (engine.geologicalProvinceAt(x, z) == target && engine.mountainUpliftAt(x, z) > 60.0) {
                        TerrainEngine.Column col = engine.sample(x, z);
                        return sendFound(source, message("province", target.name().toLowerCase(java.util.Locale.ROOT)), p, x, col.height() + 16, z);
                    }
                }
            }
        }
        source.sendFailure(message("no_province", target.name().toLowerCase(java.util.Locale.ROOT)));
        return 0;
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
