package dev.stratafront.world;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dev.stratafront.Stratafront;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeManager;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.StandingSignBlock;
import net.minecraft.world.level.block.entity.SignText;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.FlatLevelSource;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.blending.Blender;
import net.minecraft.world.level.levelgen.flat.FlatLevelGeneratorSettings;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructurePlaceSettings;

/**
 * Flat showcase preset ({@code stratafront_wgo:structure_studio}) laying out all 16 custom 0.17.0 structures
 * (8 villages, 3 redesigned outposts, 2 mills, 3 landmarks) on labelled avenues, plus {@code /stratatest}
 * to teleport or spawn any custom structure on demand in any world.
 */
public final class StructureStudioGenerator extends FlatLevelSource {
    public static final MapCodec<StructureStudioGenerator> CODEC = RecordCodecBuilder.mapCodec(instance -> instance.group(
        FlatLevelGeneratorSettings.CODEC.fieldOf("settings").forGetter(StructureStudioGenerator::settings)
    ).apply(instance, StructureStudioGenerator::new));

    private static final int PLOT_W = 76;
    private static final int PLOT_D = 54;
    private static final int STRIDE_X = 84;
    private static final int STRIDE_Z = 64;
    private static final int ORIGIN_X = -168;
    private static final int ORIGIN_Z = 16;

    enum Category {
        VILLAGE("Деревня", DyeColor.LIME, ChatFormatting.GREEN),
        OUTPOST("Аванпост", DyeColor.RED, ChatFormatting.RED),
        LANDMARK("Ориентир", DyeColor.YELLOW, ChatFormatting.GOLD);

        final String label;
        final DyeColor borderColor;
        final ChatFormatting color;

        Category(String label, DyeColor borderColor, ChatFormatting color) {
            this.label = label;
            this.borderColor = borderColor;
            this.color = color;
        }

        Block borderBlock() {
            return Blocks.CONCRETE.pick(borderColor);
        }
    }

    record Entry(String id, String title, Category category, int col, int row, int sx, int sz, boolean isMill, boolean stoneMill) {
        int plotMinX() { return ORIGIN_X + col * STRIDE_X; }
        int plotMinZ() { return ORIGIN_Z + row * STRIDE_Z; }
        int viewX() { return plotMinX() + PLOT_W / 2; }
        int viewZ() { return plotMinZ() - 4; }
    }

    static final List<Entry> CATALOG = List.of(
        // Row 0: Custom Villages A (4)
        new Entry("market_green",    "№01 Рынок равнин",    Category.VILLAGE,  0, 0, 69, 45, false, false),
        new Entry("terrace_village", "№02 Террасная",       Category.VILLAGE,  1, 0, 27, 25, false, false),
        new Entry("desert_well",     "№03 Колодец пустыни", Category.VILLAGE,  2, 0, 30, 43, false, false),
        new Entry("savanna_square",  "№04 Площадь саванны", Category.VILLAGE,  3, 0, 50, 29, false, false),
        // Row 1: Custom Villages B (4)
        new Entry("taiga_yard",      "№05 Таёжный двор",    Category.VILLAGE,  0, 1, 36, 32, false, false),
        new Entry("snowy_lane",      "№06 Снежная улочка",  Category.VILLAGE,  1, 1, 31, 32, false, false),
        new Entry("jungle_crowns",   "№07 Кроны джунглей",  Category.VILLAGE,  2, 1, 13, 31, false, false),
        new Entry("jungle_tiers",    "№08 Ярусы джунглей",  Category.VILLAGE,  3, 1, 16, 30, false, false),
        // Row 2: Redesigned Outposts (3) + Hill Home (1)
        new Entry("plains_watch",    "№09 Дозор равнин",    Category.OUTPOST,  0, 2, 17, 25, false, false),
        new Entry("slope_watch",     "№10 Дозор на склоне", Category.OUTPOST,  1, 2, 19, 24, false, false),
        new Entry("arid_outpost",    "№11 Касба пустыни",   Category.OUTPOST,  2, 2, 23, 20, false, false),
        new Entry("hill_home",       "№16 Дом в холме",     Category.LANDMARK, 3, 2, 16, 15, false, false),
        // Row 3: Mills & Landmarks (4)
        new Entry("meadow_mill",     "№12 Луговая мельница",Category.LANDMARK, 0, 3, 25, 25, true,  false),
        new Entry("stone_mill",      "№13 Каменная мельница",Category.LANDMARK,1, 3, 29, 29, true,  true),
        new Entry("old_ferry",       "№14 Старый причал",   Category.LANDMARK, 2, 3,  8,  8, false, false),
        new Entry("caravanserai",    "№15 Караван-сарай",   Category.LANDMARK, 3, 3, 17, 23, false, false)
    );

    private StructureStudioGenerator(FlatLevelGeneratorSettings settings) {
        super(settings);
    }

    @Override
    protected MapCodec<? extends ChunkGenerator> codec() {
        return CODEC;
    }

    public int groundY(int minY) {
        return minY + settings().getLayers().size() - 1;
    }

    @Override
    public ChunkPos getOrigin(RandomState randomState) {
        return new ChunkPos(0, 0);
    }

    @Override
    public CompletableFuture<ChunkAccess> buildTerrain(ChunkAccess chunk, Blender blender, RandomState random,
                                                       StructureManager structures, BiomeManager biomes,
                                                       WorldGenRegion region, Set<Holder<Biome>> possibleBiomes) {
        return super.buildTerrain(chunk, blender, random, structures, biomes, region, possibleBiomes).thenApply(flat -> {
            var pos = flat.getPos();
            var cursor = new BlockPos.MutableBlockPos();
            int y = groundY(flat.getMinY());
            for (int z = pos.getMinBlockZ(); z <= pos.getMaxBlockZ(); z++) {
                for (int x = pos.getMinBlockX(); x <= pos.getMaxBlockX(); x++) {
                    Block b = groundBlock(x, z);
                    if (b != null) flat.setBlockState(cursor.set(x, y, z), b.defaultBlockState());
                }
            }
            return flat;
        });
    }

    private static Block groundBlock(int x, int z) {
        // Spawn hub plaza around (0, 0)
        if (Math.abs(x) <= 7 && Math.abs(z) <= 7) {
            return (Math.abs(x) == 7 || Math.abs(z) == 7) ? Blocks.STONE_BRICKS : Blocks.POLISHED_ANDESITE;
        }
        // Central North-South boulevard x=-2..2 from z=-7..280
        if (Math.abs(x) <= 2 && z >= -7 && z <= ORIGIN_Z + 4 * STRIDE_Z) {
            return Math.abs(x) == 2 ? Blocks.STONE_BRICKS : Blocks.SMOOTH_STONE;
        }
        // Cross avenues between rows & plot borders
        int maxX = ORIGIN_X + 4 * STRIDE_X;
        int maxZ = ORIGIN_Z + 4 * STRIDE_Z;
        if (x < ORIGIN_X - 6 || x > maxX || z < ORIGIN_Z - 6 || z > maxZ) return null;

        for (Entry e : CATALOG) {
            int x0 = e.plotMinX(), z0 = e.plotMinZ();
            int x1 = x0 + PLOT_W - 1, z1 = z0 + PLOT_D - 1;
            if (x >= x0 - 1 && x <= x1 + 1 && z >= z0 - 1 && z <= z1 + 1) {
                if (x == x0 - 1 || x == x1 + 1 || z == z0 - 1 || z == z1 + 1) {
                    return e.category().borderBlock();
                }
                return null;
            }
            // Cross avenue right in front of each row
            if (z >= z0 - 6 && z <= z0 - 2 && x >= ORIGIN_X - 4 && x <= maxX - 4) {
                return (z == z0 - 6 || z == z0 - 2) ? Blocks.STONE_BRICKS : Blocks.SMOOTH_STONE;
            }
        }
        return null;
    }

    @Override
    public void applyBiomeDecoration(WorldGenLevel level, ChunkAccess chunk, StructureManager structures) {
        super.applyBiomeDecoration(level, chunk, structures);
        int y = groundY(chunk.getMinY()) + 1;
        sign(level, chunk, new BlockPos(0, y, 4), "Витрина построек", "16 структур 0.17", "/stratatest", "Иди на юг ->");
        for (Entry e : CATALOG) {
            sign(level, chunk, new BlockPos(e.viewX() + 3, y, e.plotMinZ() - 2),
                e.title(), e.id(), e.category().label, "/stratatest " + e.id());
        }
    }

    private static void sign(WorldGenLevel level, ChunkAccess chunk, BlockPos pos, String... words) {
        if (!chunk.getPos().equals(ChunkPos.containing(pos))) return;
        var state = Blocks.OAK_SIGN.defaultBlockState().setValue(StandingSignBlock.ROTATION, 8);
        level.setBlock(pos, state, Block.UPDATE_CLIENTS);
        List<Component> lines = List.of(Component.literal(words[0]), Component.literal(words[1]),
            Component.literal(words[2]), Component.literal(words[3]));
        var data = new CompoundTag();
        data.putString("id", "minecraft:sign");
        data.putInt("x", pos.getX());
        data.putInt("y", pos.getY());
        data.putInt("z", pos.getZ());
        data.putBoolean("is_waxed", true);
        data.put("front_text", SignText.CODEC.encodeStart(NbtOps.INSTANCE,
            new SignText(lines, lines, DyeColor.BLACK, true)).getOrThrow());
        chunk.setBlockEntityNbt(data);
    }

    public void ensureGalleryBuilt(ServerLevel level) {
        int y = groundY(level.getMinY());
        BlockPos marker = new BlockPos(0, y, -5);
        if (level.getBlockState(marker).is(Blocks.GOLD_BLOCK)) {
            return;
        }
        level.setBlock(marker, Blocks.GOLD_BLOCK.defaultBlockState(), Block.UPDATE_CLIENTS);
        int count = buildAllPlots(level);
        Stratafront.LOGGER.info("Structure Studio gallery initialized with {} structures", count);
    }

    public int buildAllPlots(ServerLevel level) {
        int y = groundY(level.getMinY());
        int placed = 0;
        for (Entry e : CATALOG) {
            if (placeEntryOnPlot(level, e, y)) placed++;
        }
        return placed;
    }

    private static boolean placeEntryOnPlot(ServerLevel level, Entry e, int groundY) {
        int ox = e.plotMinX() + Math.max(2, (PLOT_W - e.sx()) / 2);
        int oz = e.plotMinZ() + Math.max(2, (PLOT_D - e.sz()) / 2);
        // Clear plot air volume above ground first so re-running gallery is clean
        BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos();
        for (int x = e.plotMinX(); x < e.plotMinX() + PLOT_W; x++) {
            for (int z = e.plotMinZ(); z < e.plotMinZ() + PLOT_D; z++) {
                level.setBlock(m.set(x, groundY, z), Blocks.GRASS_BLOCK.defaultBlockState(), Block.UPDATE_CLIENTS);
                for (int dy = 1; dy <= 28; dy++) {
                    if (!level.getBlockState(m.set(x, groundY + dy, z)).isAir()) {
                        level.setBlock(m, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
                    }
                }
            }
        }
        // Special water pool under old_ferry front apron so it sits over real water!
        if ("old_ferry".equals(e.id())) {
            for (int x = ox - 2; x <= ox + e.sx() + 1; x++) {
                for (int z = oz - 5; z < oz; z++) {
                    level.setBlock(m.set(x, groundY, z), Blocks.WATER.defaultBlockState(), Block.UPDATE_CLIENTS);
                    level.setBlock(m.set(x, groundY - 1, z), Blocks.SAND.defaultBlockState(), Block.UPDATE_CLIENTS);
                }
            }
        }
        return placeStructureAt(level, e, new BlockPos(ox, groundY, oz));
    }

    static boolean placeStructureAt(ServerLevel level, Entry e, BlockPos origin) {
        if (e.isMill()) {
            // Mills are centered at origin (not corner), sitting at groundY + 1
            BlockPos center = origin.offset(e.sx() / 2, 1, e.sz() / 2);
            MeadowMill.placeForStudio(level, center, e.stoneMill() ? MeadowMill.Design.STONE : MeadowMill.Design.TIMBER);
            return true;
        }
        Identifier templateId = Stratafront.id("settlements/" + e.id());
        var opt = level.getStructureTemplateManager().get(templateId);
        if (opt.isEmpty()) {
            Stratafront.LOGGER.warn("Missing structure template: {}", templateId);
            return false;
        }
        var settings = new StructurePlaceSettings().setIgnoreEntities(false);
        return opt.get().placeInWorld(level, origin, origin, settings, RandomSource.create(42L + e.id().hashCode()), Block.UPDATE_CLIENTS);
    }

    static Entry findEntry(String id) {
        for (Entry e : CATALOG) {
            if (e.id().equals(id)) return e;
        }
        return null;
    }

    public static void registerCommands() {
        ServerLifecycleEvents.SERVER_STARTED.register(server -> {
            ServerLevel overworld = server.overworld();
            if (overworld != null && overworld.getChunkSource().getGenerator() instanceof StructureStudioGenerator gen) {
                gen.ensureGalleryBuilt(overworld);
            }
        });
        CommandRegistrationCallback.EVENT.register((dispatcher, registry, environment) -> dispatcher.register(
            Commands.literal("stratatest")
                .executes(ctx -> showMenu(ctx.getSource()))
                .then(Commands.literal("hub").executes(ctx -> tpHub(ctx.getSource())))
                .then(Commands.literal("gallery").executes(ctx -> buildGallery(ctx.getSource())))
                .then(Commands.literal("build").executes(ctx -> buildGallery(ctx.getSource())))
                .then(Commands.literal("spawn")
                    .then(Commands.argument("structure", StringArgumentType.word())
                        .suggests((ctx, b) -> SharedSuggestionProvider.suggest(CATALOG.stream().map(Entry::id), b))
                        .executes(ctx -> spawnInFront(ctx.getSource(), StringArgumentType.getString(ctx, "structure")))))
                .then(Commands.literal("tp")
                    .then(Commands.argument("structure", StringArgumentType.word())
                        .suggests((ctx, b) -> SharedSuggestionProvider.suggest(CATALOG.stream().map(Entry::id), b))
                        .executes(ctx -> tpEntry(ctx.getSource(), StringArgumentType.getString(ctx, "structure")))))
                .then(Commands.argument("structure", StringArgumentType.word())
                    .suggests((ctx, b) -> SharedSuggestionProvider.suggest(CATALOG.stream().map(Entry::id), b))
                    .executes(ctx -> goOrSpawn(ctx.getSource(), StringArgumentType.getString(ctx, "structure"))))
        ));
    }

    private static int showMenu(CommandSourceStack source) {
        boolean inStudio = source.getLevel().getChunkSource().getGenerator() instanceof StructureStudioGenerator;
        source.sendSystemMessage(Component.literal("StrataFront · Витрина построек (16 структур 0.17.0)")
            .withStyle(ChatFormatting.AQUA, ChatFormatting.BOLD));
        source.sendSystemMessage(Component.literal(inStudio
            ? "Кликни на постройку для телепорта, или /stratatest spawn <имя> для спавна перед собой:"
            : "Кликни на постройку, чтобы заспавнить её перед собой (или создай мир «Витрина построек»):"));
        var actions = Component.empty()
            .append(Component.literal("[Построить всю галерею] ").withStyle(s -> s.withColor(ChatFormatting.GOLD)
                .withClickEvent(new ClickEvent.RunCommand("/stratatest gallery"))));
        if (inStudio) {
            actions.append(Component.literal("[В центр (hub)]").withStyle(s -> s.withColor(ChatFormatting.AQUA)
                .withClickEvent(new ClickEvent.RunCommand("/stratatest hub"))));
        }
        source.sendSystemMessage(actions);
        for (Category cat : Category.values()) {
            var line = Component.literal(cat.label + ": ").withStyle(cat.color, ChatFormatting.BOLD);
            for (Entry e : CATALOG) {
                if (e.category() != cat) continue;
                line.append(Component.literal("[" + e.id() + "] ").withStyle(s -> s.withColor(ChatFormatting.WHITE)
                    .withClickEvent(new ClickEvent.RunCommand("/stratatest " + e.id()))));
            }
            source.sendSystemMessage(line);
        }
        return 1;
    }

    private static int tpHub(CommandSourceStack source) throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        ServerLevel level = source.getLevel();
        if (!(level.getChunkSource().getGenerator() instanceof StructureStudioGenerator gen)) {
            source.sendFailure(Component.literal("Хаб доступен в мире «Витрина построек» (Structure Studio)."));
            return 0;
        }
        source.getPlayerOrException().teleportTo(level, 0.5, gen.groundY(level.getMinY()) + 1, 0.5, Set.of(), 0, 0, false);
        source.sendSystemMessage(Component.literal("Витрина построек · Центр").withStyle(ChatFormatting.AQUA));
        return 1;
    }

    private static int buildGallery(CommandSourceStack source) {
        ServerLevel level = source.getLevel();
        if (level.getChunkSource().getGenerator() instanceof StructureStudioGenerator gen) {
            int n = gen.buildAllPlots(level);
            source.sendSuccess(() -> Component.literal("Галерея обновлена: размещено " + n + "/16 построек.")
                .withStyle(ChatFormatting.GREEN), true);
            return n;
        }
        // Outside Structure Studio: place a compact horizontal showcase line 12 blocks north of the player!
        BlockPos base = BlockPos.containing(source.getPosition()).offset(0, 0, 12);
        int cursorX = base.getX();
        int placed = 0;
        for (Entry e : CATALOG) {
            if (placeStructureAt(level, e, new BlockPos(cursorX, base.getY() - 1, base.getZ()))) {
                placed++;
            }
            cursorX += e.sx() + 10;
        }
        int finalPlaced = placed;
        source.sendSuccess(() -> Component.literal("Рядом размещена тестовая линейка из " + finalPlaced + "/16 построек.")
            .withStyle(ChatFormatting.GREEN), true);
        return placed;
    }

    private static int goOrSpawn(CommandSourceStack source, String id) throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        if (source.getLevel().getChunkSource().getGenerator() instanceof StructureStudioGenerator) {
            return tpEntry(source, id);
        }
        return spawnInFront(source, id);
    }

    private static int tpEntry(CommandSourceStack source, String id) throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        Entry e = findEntry(id);
        if (e == null) {
            source.sendFailure(Component.literal("Неизвестная постройка: " + id + ". Список: /stratatest"));
            return 0;
        }
        ServerLevel level = source.getLevel();
        if (!(level.getChunkSource().getGenerator() instanceof StructureStudioGenerator gen)) {
            source.sendFailure(Component.literal("Телепорт по витрине работает в мире «Витрина построек». Используй /stratatest spawn " + id));
            return 0;
        }
        gen.ensureGalleryBuilt(level);
        int y = gen.groundY(level.getMinY()) + 1;
        source.getPlayerOrException().teleportTo(level, e.viewX() + 0.5, y, e.viewZ() + 0.5, Set.of(), 0, 0, false);
        source.sendSystemMessage(Component.literal(e.title() + " (" + e.id() + ")").withStyle(e.category().color));
        return 1;
    }

    private static int spawnInFront(CommandSourceStack source, String id) {
        Entry e = findEntry(id);
        if (e == null) {
            source.sendFailure(Component.literal("Неизвестная постройка: " + id + ". Список: /stratatest"));
            return 0;
        }
        ServerLevel level = source.getLevel();
        BlockPos pos = BlockPos.containing(source.getPosition()).offset(6, -1, 6);
        boolean ok = placeStructureAt(level, e, pos);
        if (!ok) {
            source.sendFailure(Component.literal("Не удалось загрузить шаблон " + id));
            return 0;
        }
        source.sendSuccess(() -> Component.literal("Размещена постройка " + e.title() + " (" + e.id() + ") на "
            + pos.getX() + " " + pos.getY() + " " + pos.getZ()).withStyle(ChatFormatting.GREEN), true);
        return 1;
    }
}
