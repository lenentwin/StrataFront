package dev.stratafront.world;

import com.mojang.brigadier.CommandDispatcher;
import dev.stratafront.terrain.BiomeKind;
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
                .then(Commands.literal("cherry_valley").executes(ctx -> locateBiome(ctx.getSource(), BiomeKind.CHERRY_GROVE, "Cherry Valley")))
                .then(Commands.literal("tsingy").executes(ctx -> locateBiome(ctx.getSource(), BiomeKind.TSINGY_SPIRES, "Tsingy Spires")))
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
        source.sendFailure(Component.literal("[StrataFront] Команда работает только в мире StrataFront."));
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
        source.sendSuccess(() -> Component.literal(String.format(
            "[StrataFront] Biome=%s | Province=%s | SurfaceY=%d (bounds %d..%d) | Slope=%.2f | Uplift=%.0f | Couloir=%.2f | Volcano=%.2f",
            col.biome().id(), prov.name().toLowerCase(), col.height(), b.minY(), b.maxY(),
            col.slope(), uplift, incision, vInf
        )).withStyle(ChatFormatting.AQUA), false);
        return 1;
    }

    private static int locateVolcano(CommandSourceStack source) {
        TerrainEngine engine = engineFor(source);
        if (engine == null) return 0;
        BlockPos p = BlockPos.containing(source.getPosition());
        int[] hit = engine.nearestVolcano(p.getX(), p.getZ(), 3);
        if (hit == null) {
            source.sendFailure(Component.literal("[StrataFront] Вулкан не найден (проверь Volcano Frequency > 0)."));
            return 0;
        }
        String kind = hit[3] == 1 ? "Активный вулкан (лавовая кальдера)" : "Спящий вулкан (кратерное озеро)";
        return sendFound(source, kind, p, hit[0], hit[1] + 24, hit[2]);
    }

    private static int locateRift(CommandSourceStack source) {
        TerrainEngine engine = engineFor(source);
        if (engine == null) return 0;
        BlockPos p = BlockPos.containing(source.getPosition());
        int[] hit = engine.nearestRift(p.getX(), p.getZ(), 2);
        if (hit == null) {
            source.sendFailure(Component.literal("[StrataFront] Горный разлом не найден."));
            return 0;
        }
        return sendFound(source, "Тектонический горный разлом", p, hit[0], hit[1] + 20, hit[2]);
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
            source.sendFailure(Component.literal("[StrataFront] Мега-водопад не найден поблизости."));
            return 0;
        }
        return sendFound(source, "Мега-водопад (перепад " + best.drop() + " бл.)", p, best.upperX(), best.upperWaterY() + 8, best.upperZ());
    }

    private static int locateBiome(CommandSourceStack source, BiomeKind target, String label) {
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
        source.sendFailure(Component.literal("[StrataFront] " + label + " не найден в радиусе 13 км."));
        return 0;
    }

    private static int locateCoastalCliff(CommandSourceStack source) {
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
                    if (col.biome() == BiomeKind.WHITE_CLIFFS || col.biome() == BiomeKind.SEA_CLIFFS) {
                        return sendFound(source, col.biome() == BiomeKind.WHITE_CLIFFS ? "Белые скалы" : "Морские скалы",
                            p, x, col.height() + 12, z);
                    }
                }
            }
        }
        source.sendFailure(Component.literal("[StrataFront] Прибрежные скалы не найдены в радиусе 13 км."));
        return 0;
    }

    private static int locateOceanFeature(CommandSourceStack source, boolean trench) {
        TerrainEngine engine = engineFor(source);
        if (engine == null) return 0;
        BlockPos p = BlockPos.containing(source.getPosition());
        if (!trench) {
            var hit = engine.nearestAtoll(p.getX(), p.getZ(), 15_360);
            if (hit.isEmpty()) {
                source.sendFailure(Component.literal("[StrataFront] Атолл с лагуной не найден в радиусе 15 км."));
                return 0;
            }
            var atoll = hit.get();
            return sendFound(source, "Атолл (лагуна)", p, atoll.x(), TerrainEngine.SEA_LEVEL + 4, atoll.z());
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
                        return sendFound(source, "Глубоководная впадина (дно Y=" + col.height() + ")", p, x, TerrainEngine.SEA_LEVEL + 4, z);
                    }
                }
            }
        }
        source.sendFailure(Component.literal("[StrataFront] Океанский объект не найден в радиусе 15 км."));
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
                        return sendFound(source, "Геопровинция " + target.name().toLowerCase(), p, x, col.height() + 16, z);
                    }
                }
            }
        }
        source.sendFailure(Component.literal("[StrataFront] Провинция " + target.name().toLowerCase() + " не найдена."));
        return 0;
    }

    private static int sendFound(CommandSourceStack source, String label, BlockPos from, int x, int y, int z) {
        int dist = (int) Math.round(Math.hypot(x - from.getX(), z - from.getZ()));
        String tp = "/tp @s " + x + " " + y + " " + z;
        Component coords = Component.literal("[" + x + ", " + y + ", " + z + "]")
            .withStyle(style -> style
                .withColor(ChatFormatting.GREEN)
                .withUnderlined(true)
                .withClickEvent(new ClickEvent.SuggestCommand(tp))
                .withHoverEvent(new HoverEvent.ShowText(Component.literal("Нажми для " + tp))));
        source.sendSuccess(() -> Component.literal("[StrataFront] " + label + " (" + dist + " бл.): ")
            .withStyle(ChatFormatting.GOLD).append(coords), false);
        return 1;
    }
}
