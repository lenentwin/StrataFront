package dev.stratafront.world;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.serialization.Codec;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dev.stratafront.Stratafront;
import dev.stratafront.clutter.BiomeShowcaseArena;
import dev.stratafront.trees.FieldShrubs;
import dev.stratafront.trees.ForestDecorator;
import dev.stratafront.trees.WindBrokenTreeDecorator;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.data.worldgen.features.TreeFeatures;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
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
import net.minecraft.world.level.levelgen.feature.Feature;
import net.minecraft.world.level.levelgen.flat.FlatLevelGeneratorSettings;

/** Flat terrain, roads and building plots for the separate tree studio preset. */
public final class TreeStudioGenerator extends FlatLevelSource {
    public static final MapCodec<TreeStudioGenerator> CODEC = RecordCodecBuilder.mapCodec(instance -> instance.group(
        FlatLevelGeneratorSettings.CODEC.fieldOf("settings").forGetter(TreeStudioGenerator::settings),
        Codec.BOOL.optionalFieldOf("compact", false).forGetter(generator -> generator.compact)
    ).apply(instance, TreeStudioGenerator::new));
    public static final int ARENA_X_OFFSET = -48;
    public static final int CLIFF_ARENA_Z0 = -72;
    public static final int CLIFF_CLEAR_MIN_DX = -6;
    public static final int CLIFF_CLEAR_MAX_DX = 86;
    public static final int CLIFF_CLEAR_MIN_DZ = -6;
    public static final int CLIFF_CLEAR_MAX_DZ = 42;
    public static final int BIOME_SHOWCASE_Z0 = -210;
    public static final int SHRUB_SHOWCASE_Z0 = 56;

    private static final int AGES = 5, HUB_Z = 0, COMPACT_ROWS = 4, LEGACY_ROWS = 6;
    private static final int REFERENCE_Z = 24;
    private static final List<String> AGES_RU = List.of("Малыш", "Молодое", "Среднее", "Взрослое", "Старое");
    private static final List<Species> SPECIES = List.of(
        new Species("oak", "Дуб", TreeFeatures.OAK, Blocks.CONCRETE.pick(DyeColor.LIME)),
        new Species("birch", "Берёза", TreeFeatures.BIRCH, Blocks.CONCRETE.pick(DyeColor.WHITE)),
        new Species("spruce", "Ель", TreeFeatures.SPRUCE, Blocks.CONCRETE.pick(DyeColor.GREEN)),
        new Species("jungle", "Джунглевое", TreeFeatures.JUNGLE_TREE, Blocks.CONCRETE.pick(DyeColor.BROWN)),
        new Species("acacia", "Акация", TreeFeatures.ACACIA, Blocks.CONCRETE.pick(DyeColor.ORANGE)),
        new Species("dark_oak", "Тёмный дуб", TreeFeatures.DARK_OAK, Blocks.CONCRETE.pick(DyeColor.BLACK)),
        new Species("mangrove", "Мангр", TreeFeatures.MANGROVE, Blocks.CONCRETE.pick(DyeColor.CYAN)),
        new Species("cherry", "Вишня", TreeFeatures.CHERRY, Blocks.CONCRETE.pick(DyeColor.PINK)),
        new Species("pale_oak", "Бледный дуб", TreeFeatures.PALE_OAK, Blocks.CONCRETE.pick(DyeColor.LIGHT_GRAY)),
        new Species("poplar", "Тополь", TreeFeatures.YELLOW_POPLAR, Blocks.CONCRETE.pick(DyeColor.YELLOW)),
        new Species("azalea", "Азалия", TreeFeatures.AZALEA_TREE, Blocks.CONCRETE.pick(DyeColor.MAGENTA)),
        new Species("willow", "Ива", TreeFeatures.SWAMP_OAK, Blocks.CONCRETE.pick(DyeColor.BLUE)),
        new Species("alder", "Ольха", TreeFeatures.DARK_OAK, Blocks.CONCRETE.pick(DyeColor.GRAY)),
        new Species("larch", "Лиственница", TreeFeatures.SPRUCE, Blocks.CONCRETE.pick(DyeColor.LIGHT_BLUE)),
        new Species("windbroken", "Поломанные ветром", TreeFeatures.SPRUCE, Blocks.CONCRETE.pick(DyeColor.RED))
    );
    private static final List<String> KIT_WOODS = List.of(
        "spruce", "oak", "birch", "dark_oak", "acacia", "jungle", "mangrove", "cherry", "pale_oak", "poplar", "azalea", "alder", "larch"
    );

    private final boolean compact;
    private final int hubX, west, east, rowCount, margin;
    private final List<Section> sections;

    private TreeStudioGenerator(FlatLevelGeneratorSettings settings, boolean compact) {
        super(settings);
        this.compact = compact;
        hubX = compact ? -255 : -735;
        west = compact ? -160 : -640;
        rowCount = compact ? COMPACT_ROWS : LEGACY_ROWS;
        margin = compact ? 4 : 8;
        List<Section> layout = new ArrayList<>();
        int startZ = 0;
        for (Species species : SPECIES) {
            List<Plot> plots = new ArrayList<>(AGES);
            int left = west;
            int pitch = 0;
            for (int age = 0; age < AGES; age++) {
                int size = plotSize(species, age, compact);
                plots.add(new Plot(left + margin, size));
                left += size + 2 * margin;
                pitch = Math.max(pitch, size + 2 * margin);
            }
            layout.add(new Section(species, startZ, pitch, left, List.copyOf(plots)));
            startZ += rowCount * pitch;
        }
        sections = List.copyOf(layout);
        east = sections.stream().mapToInt(Section::east).max().orElseThrow();
    }

    private static int plotSize(Species species, int age, boolean compact) {
        if (!compact) return 240;
        return species.reference() == TreeFeatures.JUNGLE_TREE
            || (species.reference() == TreeFeatures.SPRUCE && age == AGES - 1) ? 100 : 50;
    }

    @Override
    protected MapCodec<? extends ChunkGenerator> codec() {
        return CODEC;
    }

    public int groundY(int minY) {
        return minY + settings().getLayers().size() - 1;
    }

    public BlockPos hubSpawn(int minY) {
        return new BlockPos(hubX, groundY(minY) + 1, HUB_Z);
    }

    @Override
    public CompletableFuture<ChunkAccess> buildTerrain(ChunkAccess chunk, Blender blender, RandomState random,
                                                       StructureManager structures, BiomeManager biomes,
                                                       WorldGenRegion region, Set<Holder<Biome>> possibleBiomes) {
        return super.buildTerrain(chunk, blender, random, structures, biomes, region, possibleBiomes).thenApply(flat -> {
            var pos = flat.getPos();
            var marker = new BlockPos.MutableBlockPos();
            int y = groundY(flat.getMinY());
            for (int z = pos.getMinBlockZ(); z <= pos.getMaxBlockZ(); z++) {
                Section section = sectionAt(z);
                for (int x = pos.getMinBlockX(); x <= pos.getMaxBlockX(); x++) {
                    Block block = ground(x, z, section);
                    if (block != null) flat.setBlockState(marker.set(x, y, z), block.defaultBlockState());
                }
            }
            return flat;
        });
    }

    private Section sectionAt(int z) {
        if (z < 0) return null;
        for (Section section : sections) {
            if (z < section.startZ() + rowCount * section.pitch()) return section;
        }
        return null;
    }

    private Block ground(int x, int z, Section section) {
        if (x >= hubX - 16 && x < hubX + 19 && z >= -12 && z < 44) {
            return x == hubX || z == 8 ? Blocks.CONCRETE.white() : Blocks.POLISHED_ANDESITE;
        }
        int referenceX = west - 24;
        if (section == null || x < referenceX - 10 || x >= section.east()) return null;
        int localZ = (z - section.startZ()) % section.pitch();
        if (x < west) {
            if (localZ < margin || x >= west - 5) return Blocks.SMOOTH_STONE;
            int dx = Math.abs(x - referenceX), dz = Math.abs(localZ - REFERENCE_Z);
            return dx <= 9 && dz <= 11 && (dx == 9 || dz == 11) ? section.species().stripe() : null;
        }
        for (Plot plot : section.plots()) {
            int dx = x - plot.minX();
            if (dx >= plot.size() + margin) continue;
            int dz = localZ - plot.insetZ(section.pitch());
            if (dx < -1 || dx > plot.size() || dz < -1 || dz > plot.size()) return Blocks.SMOOTH_STONE;
            if (dx == -1 || dx == plot.size() || dz == -1 || dz == plot.size()) return section.species().stripe();
            int center = plot.size() / 2;
            if ("windbroken".equals(section.species().id())) {
                if ((dx >= center + 4 && dx <= center + 7 && dz == center)
                    || (dx == center + 6 && Math.abs(dz - center) == 1)) {
                    return Blocks.CONCRETE.pick(DyeColor.ORANGE);
                }
            }
            return (dx == center && Math.abs(dz - center) <= 3) || (dz == center && Math.abs(dx - center) <= 3)
                ? Blocks.POLISHED_ANDESITE : null;
        }
        return null;
    }

    @Override
    public void applyBiomeDecoration(WorldGenLevel level, ChunkAccess chunk, StructureManager structures) {
        int y = groundY(level.getMinY()) + 1;
        var area = chunk.getPos();
        if (area.getMaxBlockX() >= west - 24 && area.getMinBlockX() < east) {
            for (Section section : sections) {
                if (area.getMaxBlockZ() < section.startZ()
                    || area.getMinBlockZ() >= section.startZ() + section.pitch() * rowCount) continue;
                for (int row = 0; row < rowCount; row++) {
                    int z = section.startZ() + row * section.pitch();
                    if (area.getMaxBlockZ() >= z && area.getMinBlockZ() < z + section.pitch()) {
                        decorateRow(level, chunk, section, y, z, row);
                    }
                }
            }
        }
        if (area.getMaxBlockX() < hubX - 8 || area.getMinBlockX() > hubX + 7
            || area.getMaxBlockZ() < 5 || area.getMinBlockZ() > 26) return;
        sign(level, chunk, new BlockPos(hubX, y, 5), "Питомник 1.3", "/treestudio", "Малыши: -X", "Старые: +X");
        sign(level, chunk, new BlockPos(hubX + 3, y, 5), "Свои .nbt", "/treestudio clear", "/treestudio export", "/treestudio reload");
        for (int i = 0; i < SPECIES.size(); i++) {
            Species species = SPECIES.get(i);
            sign(level, chunk, new BlockPos(hubX - 8 + i % 6 * 3, y, 12 + i / 6 * 5), species.name(),
                species.id(), rowCount * AGES + " площадок", "/treestudio");
        }
    }

    private void decorateRow(WorldGenLevel level, ChunkAccess chunk, Section section, int y, int z, int row) {
        int referenceX = west - 24;
        Species species = section.species();
        BlockPos tree = new BlockPos(referenceX, y, z + REFERENCE_Z);
        if (chunk.getPos().equals(ChunkPos.containing(tree))) {
            var feature = level.registryAccess().lookupOrThrow(Registries.FEATURE).getOrThrow(species.reference()).value();
            if (!feature.place(level, this, RandomSource.create(1234L + (compact ? z : z / section.pitch())), tree)) {
                Stratafront.LOGGER.warn("Could not place tree studio reference {} in row {}", species.id(), row + 1);
            }
        }
        boolean windbroken = "windbroken".equals(species.id());
        sign(level, chunk, new BlockPos(referenceX, y, z + 4), species.name(),
            windbroken ? "Ветер -> +X" : (species.id().equals("willow") ? "Болотный дуб" : "Ваниль"),
            "Ряд " + (row + 1), windbroken ? "Стрелка = ветер" : "Рост вдоль +X");
        for (int age = 0; age < AGES; age++) {
            Plot plot = section.plots().get(age);
            int signZ = compact ? z + plot.insetZ(section.pitch()) - 3 : z + 4;
            String label = windbroken ? WindBrokenTreeDecorator.STUDIO_STYLES_RU.get(age) : AGES_RU.get(age);
            sign(level, chunk, new BlockPos(plot.centerX() + 2, y, signZ), species.name(),
                label, "№ " + (age * rowCount + row + 1),
                windbroken ? "/treestudio export" : (compact ? plot.size() + " × " + plot.size() : "Вход на юг"));
            int centerZ = z + plot.insetZ(section.pitch()) + plot.size() / 2;
            ForestDecorator.placeStudioTree(level, chunk, new BlockPos(plot.centerX(), y, centerZ),
                species.id(), age, row);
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

    public static void registerCommands() {
        CommandRegistrationCallback.EVENT.register((dispatcher, registry, environment) -> dispatcher.register(
            Commands.literal("treestudio")
                .requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS))
                .executes(context -> showMenu(context.getSource()))
                .then(Commands.literal("hub").executes(context -> {
                    var generator = studio(context.getSource());
                    return generator == null ? 0 : teleport(context.getSource(), generator.hubX, HUB_Z, "Питомник");
                }))
                .then(Commands.literal("spawn")
                    .executes(context -> spawnStudioTrees(context.getSource(), null))
                    .then(Commands.argument("species", StringArgumentType.word())
                        .suggests((context, builder) -> net.minecraft.commands.SharedSuggestionProvider.suggest(
                            SPECIES.stream().map(Species::id), builder))
                        .executes(context -> spawnStudioTrees(context.getSource(),
                            StringArgumentType.getString(context, "species")))))
                .then(Commands.literal("update")
                    .executes(context -> spawnStudioTrees(context.getSource(), null))
                    .then(Commands.argument("species", StringArgumentType.word())
                        .suggests((context, builder) -> net.minecraft.commands.SharedSuggestionProvider.suggest(
                            SPECIES.stream().map(Species::id), builder))
                        .executes(context -> spawnStudioTrees(context.getSource(),
                            StringArgumentType.getString(context, "species")))))
                .then(Commands.literal("cliffs")
                    .executes(context -> buildCliffArena(context.getSource())))
                .then(Commands.literal("shrubs")
                    .executes(context -> buildShrubShowcase(context.getSource())))
                .then(Commands.literal("biomes")
                    .executes(context -> buildBiomeShowcase(context.getSource())))
                .then(Commands.literal("clear")
                    .executes(context -> clearCurrentPlot(context.getSource())))
                .then(Commands.literal("reload")
                    .executes(context -> reloadCustomStructures(context.getSource())))
                .then(Commands.literal("kit")
                    .then(Commands.argument("wood", StringArgumentType.word())
                        .suggests((context, builder) -> net.minecraft.commands.SharedSuggestionProvider.suggest(KIT_WOODS, builder))
                        .executes(context -> giveKit(context.getSource(), StringArgumentType.getString(context, "wood")))))
                .then(Commands.literal("export")
                    .then(Commands.argument("name", StringArgumentType.word())
                        .executes(context -> exportCurrentPlot(context.getSource(), null, StringArgumentType.getString(context, "name")))
                        .then(Commands.argument("file", StringArgumentType.word())
                            .executes(context -> exportCurrentPlot(
                                context.getSource(),
                                StringArgumentType.getString(context, "name"),
                                StringArgumentType.getString(context, "file")
                            )))))
                .then(Commands.literal("load")
                    .then(Commands.argument("category", StringArgumentType.word())
                        .suggests((context, builder) -> net.minecraft.commands.SharedSuggestionProvider.suggest(
                            SPECIES.stream().map(Species::id), builder))
                        .then(Commands.argument("name", StringArgumentType.word())
                            .suggests((context, builder) -> net.minecraft.commands.SharedSuggestionProvider.suggest(
                                WindBrokenTreeDecorator.listExportedNames(StringArgumentType.getString(context, "category")), builder))
                            .executes(context -> loadToCurrentPlot(
                                context.getSource(),
                                StringArgumentType.getString(context, "category"),
                                StringArgumentType.getString(context, "name")
                            )))))
                .then(Commands.argument("species", StringArgumentType.word())
                    .suggests((context, builder) -> net.minecraft.commands.SharedSuggestionProvider.suggest(
                        SPECIES.stream().map(Species::id), builder))
                    .executes(context -> gotoPlot(context.getSource(), StringArgumentType.getString(context, "species"), 0))
                    .then(Commands.argument("plot", IntegerArgumentType.integer(1, LEGACY_ROWS * AGES))
                        .executes(context -> gotoPlot(context.getSource(), StringArgumentType.getString(context, "species"),
                            IntegerArgumentType.getInteger(context, "plot")))))));
    }

    private static int showMenu(net.minecraft.commands.CommandSourceStack source) {
        var generator = studio(source);
        if (generator == null) return 0;
        source.sendSystemMessage(Component.literal("Питомник 1.3 · /treestudio <порода> [1–"
            + generator.rowCount * AGES + "] · /treestudio clear | export <имя> | load <категория> <имя> | kit <порода> | reload")
            .withStyle(ChatFormatting.GOLD));
        var menu = Component.empty();
        menu.append(Component.literal("[Поломанные ветром] ")
            .withStyle(style -> style.withColor(ChatFormatting.RED)
                .withClickEvent(new ClickEvent.RunCommand("/treestudio windbroken"))));
        menu.append(Component.literal("[Очистить площадку] ")
            .withStyle(style -> style.withColor(ChatFormatting.GRAY)
                .withClickEvent(new ClickEvent.RunCommand("/treestudio clear"))));
        menu.append(Component.literal("[Экспорт .nbt] ")
            .withStyle(style -> style.withColor(ChatFormatting.GREEN)
                .withClickEvent(new ClickEvent.SuggestCommand("/treestudio export "))));
        menu.append(Component.literal("[Перезагрузить .nbt] ")
            .withStyle(style -> style.withColor(ChatFormatting.AQUA)
                .withClickEvent(new ClickEvent.RunCommand("/treestudio reload"))));
        menu.append(Component.literal("[Набор блоков] ")
            .withStyle(style -> style.withColor(ChatFormatting.LIGHT_PURPLE)
                .withClickEvent(new ClickEvent.SuggestCommand("/treestudio kit spruce"))));
        menu.append(Component.literal("[Обновить всё] ")
            .withStyle(style -> style.withColor(ChatFormatting.AQUA)
                .withClickEvent(new ClickEvent.RunCommand("/treestudio update"))));
        menu.append(Component.literal("[Тест обрывов] ")
            .withStyle(style -> style.withColor(ChatFormatting.YELLOW)
                .withClickEvent(new ClickEvent.RunCommand("/treestudio cliffs"))));
        menu.append(Component.literal("[Тест кустов] ")
            .withStyle(style -> style.withColor(ChatFormatting.LIGHT_PURPLE)
                .withClickEvent(new ClickEvent.RunCommand("/treestudio shrubs"))));
        menu.append(Component.literal("[Полигон биомов] ")
            .withStyle(style -> style.withColor(ChatFormatting.GOLD)
                .withClickEvent(new ClickEvent.RunCommand("/treestudio biomes"))));
        for (Species species : SPECIES) {
            if ("windbroken".equals(species.id())) continue;
            menu.append(Component.literal("[" + species.name() + "] ")
                .withStyle(style -> style.withColor(ChatFormatting.GREEN)
                    .withClickEvent(new ClickEvent.RunCommand("/treestudio " + species.id()))));
        }
        source.sendSystemMessage(menu);
        return 1;
    }

    private static int gotoPlot(net.minecraft.commands.CommandSourceStack source, String name, int plot)
        throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        var generator = studio(source);
        if (generator == null) return 0;
        int count = generator.rowCount;
        if (plot > count * AGES) {
            source.sendFailure(Component.literal("Номер площадки должен быть от 1 до " + count * AGES + "."));
            return 0;
        }
        for (Section section : generator.sections) {
            Species species = section.species();
            if (!species.id().equals(name)) continue;
            int rowZ = section.startZ();
            if (plot == 0) return teleport(source, generator.west - 24, rowZ + 7, species.name() + " · образец");
            int age = (plot - 1) / count;
            Plot area = section.plots().get(age);
            rowZ += (plot - 1) % count * section.pitch();
            int z = generator.compact ? rowZ + area.insetZ(section.pitch()) - 2 : rowZ + 10;
            String label = "windbroken".equals(species.id())
                ? WindBrokenTreeDecorator.STUDIO_STYLES_RU.get(age)
                : AGES_RU.get(age);
            return teleport(source, area.centerX(), z, species.name() + " · № " + plot + " · " + label);
        }
        source.sendFailure(Component.literal("Неизвестная порода. Список открывается по /treestudio."));
        return 0;
    }

    private static int teleport(net.minecraft.commands.CommandSourceStack source, int x, int z, String label)
        throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        var level = source.getLevel();
        var generator = (TreeStudioGenerator) level.getChunkSource().getGenerator();
        source.getPlayerOrException().teleportTo(level, x + 0.5, generator.groundY(level.getMinY()) + 1, z + 0.5,
            Set.of(), 0, 0, false);
        source.sendSystemMessage(Component.literal(label));
        return 1;
    }

    private static TreeStudioGenerator studio(net.minecraft.commands.CommandSourceStack source) {
        if (source == null || !Commands.LEVEL_GAMEMASTERS.check(source.permissions())) {
            if (source != null) {
                source.sendFailure(Component.literal("Недостаточно прав (требуется уровень оператора)."));
            }
            return null;
        }
        var level = source.getLevel();
        if (level != null && level.getChunkSource().getGenerator() instanceof TreeStudioGenerator generator) return generator;
        source.sendFailure(Component.literal("Эта команда доступна в мире «Питомник деревьев»."));
        return null;
    }

    private static int spawnStudioTrees(net.minecraft.commands.CommandSourceStack source, String filter) {
        var generator = studio(source);
        if (generator == null) return 0;
        var level = source.getLevel();
        int y = generator.groundY(level.getMinY()) + 1;
        int placed = 0;
        for (Section section : generator.sections) {
            Species species = section.species();
            if (filter != null && !species.id().equals(filter)) continue;
            for (int row = 0; row < generator.rowCount; row++) {
                int z = section.startZ() + row * section.pitch();
                for (int age = 0; age < AGES; age++) {
                    Plot plot = section.plots().get(age);
                    int centerZ = z + plot.insetZ(section.pitch()) + plot.size() / 2;
                    BlockPos origin = new BlockPos(plot.centerX(), y, centerZ);
                    if (level.isLoaded(origin)) {
                        clearPlot(level, plot, y, z + plot.insetZ(section.pitch()));
                        ForestDecorator.placeStudioTree(level, null, origin, species.id(), age, row);
                        placed++;
                    }
                }
            }
        }
        source.sendSystemMessage(Component.literal("Поставлено деревьев на загруженных площадках: " + placed)
            .withStyle(ChatFormatting.GREEN));
        return placed;
    }

    private LocatedPlot findPlotAt(int x, int z) {
        Section section = sectionAt(z);
        if (section == null) {
            return null;
        }
        int row = (z - section.startZ()) / section.pitch();
        if (row < 0 || row >= rowCount) {
            return null;
        }
        int rowZ = section.startZ() + row * section.pitch();
        for (int age = 0; age < AGES; age++) {
            Plot plot = section.plots().get(age);
            int minZ = rowZ + plot.insetZ(section.pitch());
            if (x >= plot.minX() && x < plot.minX() + plot.size()
                && z >= minZ && z < minZ + plot.size()) {
                return new LocatedPlot(section, plot, row, age, minZ, minZ + plot.size() / 2);
            }
        }
        return null;
    }

    private static int clearCurrentPlot(net.minecraft.commands.CommandSourceStack source)
        throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        var generator = studio(source);
        if (generator == null) return 0;
        var player = source.getPlayerOrException();
        BlockPos pos = player.blockPosition();
        LocatedPlot located = generator.findPlotAt(pos.getX(), pos.getZ());
        if (located == null) {
            source.sendFailure(Component.literal("Встань внутрь любой площадки (в пределах цветной рамки), чтобы очистить её."));
            return 0;
        }
        var level = source.getLevel();
        int baseY = generator.groundY(level.getMinY()) + 1;
        clearPlot(level, located.plot(), baseY, located.minZ());
        source.sendSystemMessage(Component.literal("Площадка очищена (" + located.section().species().name()
            + " · № " + (located.age() * generator.rowCount + located.row() + 1)
            + "). Центр отмечен крестом из андезита"
            + ("windbroken".equals(located.section().species().id()) ? ", оранжевая стрелка = направление ветра (+X)." : "."))
            .withStyle(ChatFormatting.GREEN));
        return 1;
    }

    private static int exportCurrentPlot(net.minecraft.commands.CommandSourceStack source, String explicitCategory, String name)
        throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        var generator = studio(source);
        if (generator == null) return 0;
        var player = source.getPlayerOrException();
        BlockPos pos = player.blockPosition();
        LocatedPlot located = generator.findPlotAt(pos.getX(), pos.getZ());
        if (located == null) {
            source.sendFailure(Component.literal("Встань внутрь площадки со своей постройкой, затем выполни /treestudio export <имя>."));
            return 0;
        }
        String category = explicitCategory != null ? explicitCategory : located.section().species().id();
        var level = source.getLevel();
        int baseY = generator.groundY(level.getMinY()) + 1;
        try {
            WindBrokenTreeDecorator.ExportResult res = WindBrokenTreeDecorator.exportPlotToNbt(
                level,
                located.plot().minX(),
                located.minZ(),
                located.plot().size(),
                baseY,
                located.plot().centerX(),
                located.centerZ(),
                category,
                name
            );
            source.sendSystemMessage(Component.literal("Сохранено .nbt (" + res.blockCount() + " блоков, "
                + res.sizeX() + "x" + res.sizeY() + "x" + res.sizeZ() + "): " + res.file().toAbsolutePath())
                .withStyle(ChatFormatting.GREEN));
            if (WindBrokenTreeDecorator.CATEGORY_WINDBROKEN.equals(WindBrokenTreeDecorator.sanitizeName(category))) {
                source.sendSystemMessage(Component.literal("Структура сразу подключена в генератор поломанных ветром деревьев! Всего загружено своих .nbt: "
                    + WindBrokenTreeDecorator.customTemplateCount()
                    + ". Префиксы имён: spruce_/oak_/birch_/... — привязка к породе, exact_ — без перекраски дерева.")
                    .withStyle(ChatFormatting.AQUA));
            }
            return 1;
        } catch (IllegalArgumentException | IllegalStateException | IOException e) {
            source.sendFailure(Component.literal("Ошибка экспорта: " + e.getMessage()));
            return 0;
        }
    }

    private static int loadToCurrentPlot(net.minecraft.commands.CommandSourceStack source, String category, String name)
        throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        var generator = studio(source);
        if (generator == null) return 0;
        var player = source.getPlayerOrException();
        BlockPos pos = player.blockPosition();
        LocatedPlot located = generator.findPlotAt(pos.getX(), pos.getZ());
        if (located == null) {
            source.sendFailure(Component.literal("Встань внутрь площадки, куда нужно загрузить .nbt."));
            return 0;
        }
        var level = source.getLevel();
        int baseY = generator.groundY(level.getMinY()) + 1;
        try {
            WindBrokenTreeDecorator.Template tpl = WindBrokenTreeDecorator.loadExportedTemplate(category, name);
            clearPlot(level, located.plot(), baseY, located.minZ());
            int count = WindBrokenTreeDecorator.placeTemplateOnPlot(
                level,
                new BlockPos(located.plot().centerX(), baseY, located.centerZ()),
                tpl
            );
            source.sendSystemMessage(Component.literal("Загружено " + count + " блоков из " + category + "/" + name + ".nbt.")
                .withStyle(ChatFormatting.GREEN));
            return 1;
        } catch (IllegalArgumentException | IOException e) {
            source.sendFailure(Component.literal("Ошибка загрузки: " + e.getMessage()));
            return 0;
        }
    }

    private static int reloadCustomStructures(net.minecraft.commands.CommandSourceStack source) {
        if (source == null || !Commands.LEVEL_GAMEMASTERS.check(source.permissions())) {
            if (source != null) {
                source.sendFailure(Component.literal("Недостаточно прав (требуется уровень оператора)."));
            }
            return 0;
        }
        int loaded = WindBrokenTreeDecorator.reloadCustomStructures();
        source.sendSystemMessage(Component.literal("Перезагружены .nbt поломанных ветром деревьев: " + loaded
            + " шт. Папка: " + WindBrokenTreeDecorator.categoryDir(WindBrokenTreeDecorator.CATEGORY_WINDBROKEN).toAbsolutePath())
            .withStyle(ChatFormatting.AQUA));
        return loaded;
    }

    private static int giveKit(net.minecraft.commands.CommandSourceStack source, String woodId)
        throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        if (source == null || !Commands.LEVEL_GAMEMASTERS.check(source.permissions())) {
            if (source != null) {
                source.sendFailure(Component.literal("Недостаточно прав (требуется уровень оператора)."));
            }
            return 0;
        }
        var player = source.getPlayerOrException();
        if (!WindBrokenTreeDecorator.giveBuilderKit(player, woodId)) {
            source.sendFailure(Component.literal("Неизвестная порода: " + woodId + ". Доступно: " + String.join(", ", KIT_WOODS)));
            return 0;
        }
        source.sendSystemMessage(Component.literal("Выдан строительный набор StrataFront (" + woodId
            + "): бревно, кора, ветки 0.5x/0.75x/1.25x, плита, ступень, верт. полублок, листва.")
            .withStyle(ChatFormatting.LIGHT_PURPLE));
        return 1;
    }

    private static void clearPlot(net.minecraft.server.level.ServerLevel level, Plot plot, int baseY, int minZ) {
        BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
        int maxY = Math.min(level.getMaxY(), baseY + 48);
        int airFlags = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;
        var air = Blocks.AIR.defaultBlockState();
        for (int y = baseY; y <= maxY; y++) {
            for (int dz = 0; dz < plot.size(); dz++) {
                for (int dx = 0; dx < plot.size(); dx++) {
                    cursor.set(plot.minX() + dx, y, minZ + dz);
                    if (!level.getBlockState(cursor).isAir()) {
                        level.setBlock(cursor, air, airFlags);
                    }
                }
            }
        }
    }

    private static int buildCliffArena(net.minecraft.commands.CommandSourceStack source)
        throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        var generator = studio(source);
        if (generator == null) return 0;
        var player = source.getPlayerOrException();
        var level = source.getLevel();
        int baseY = generator.groundY(level.getMinY()) + 1;
        int x0 = generator.hubX + ARENA_X_OFFSET;
        int z0 = CLIFF_ARENA_Z0;
        int flags = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;
        var air = Blocks.AIR.defaultBlockState();
        var stone = Blocks.STONE.defaultBlockState();
        var andesite = Blocks.ANDESITE.defaultBlockState();
        var dirt = Blocks.DIRT.defaultBlockState();
        var grass = Blocks.GRASS_BLOCK.defaultBlockState();
        BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();

        // Clear arena volume first.
        for (int y = baseY; y <= Math.min(level.getMaxY(), baseY + 42); y++) {
            for (int dz = CLIFF_CLEAR_MIN_DZ; dz <= CLIFF_CLEAR_MAX_DZ; dz++) {
                for (int dx = CLIFF_CLEAR_MIN_DX; dx <= CLIFF_CLEAR_MAX_DX; dx++) {
                    cursor.set(x0 + dx, y, z0 + dz);
                    if (!level.getBlockState(cursor).isAir()) {
                        level.setBlock(cursor, air, flags);
                    }
                }
            }
        }

        // 1. Gentle slope (x: 0..18, z: 0..24), rising along -Z.
        for (int dz = 0; dz < 20; dz++) {
            int h = Math.max(1, (20 - dz) / 3);
            for (int dx = 0; dx < 18; dx++) {
                fillColumn(level, cursor, x0 + dx, baseY, z0 + dz, h, stone, andesite, dirt, grass, flags);
            }
        }
        ForestDecorator.placeStudioTree(level, null, new BlockPos(x0 + 6, baseY + 4, z0 + 8), "oak", 2, 0);
        ForestDecorator.placeStudioTree(level, null, new BlockPos(x0 + 13, baseY + 3, z0 + 11), "birch", 3, 1);

        // 2. Sheer 8-block vertical cliff wall (x: 22..52, z: 0..16), cliff edge at z = 15.
        for (int dz = 0; dz < 16; dz++) {
            for (int dx = 22; dx < 52; dx++) {
                fillColumn(level, cursor, x0 + dx, baseY, z0 + dz, 8, stone, andesite, dirt, grass, flags);
            }
        }
        ForestDecorator.placeStudioTree(level, null, new BlockPos(x0 + 27, baseY + 8, z0 + 15), "oak", 3, 2);
        ForestDecorator.placeStudioTree(level, null, new BlockPos(x0 + 37, baseY + 8, z0 + 15), "spruce", 3, 0);
        ForestDecorator.placeStudioTree(level, null, new BlockPos(x0 + 47, baseY + 8, z0 + 15), "cherry", 2, 1);

        // 3. Stepped rock ledges (x: 56..70, z: 0..22): 9 -> 6 -> 3 blocks.
        for (int dz = 0; dz < 22; dz++) {
            int h = dz < 8 ? 9 : dz < 15 ? 6 : 3;
            for (int dx = 56; dx < 70; dx++) {
                fillColumn(level, cursor, x0 + dx, baseY, z0 + dz, h, stone, andesite, dirt, grass, flags);
            }
        }
        ForestDecorator.placeStudioTree(level, null, new BlockPos(x0 + 63, baseY + 9, z0 + 7), "dark_oak", 2, 0);
        ForestDecorator.placeStudioTree(level, null, new BlockPos(x0 + 63, baseY + 6, z0 + 14), "oak", 2, 3);

        // 4. Narrow 3x3 rock spire (x: 76..78, z: 10..12), 7 blocks tall.
        for (int dz = 10; dz <= 12; dz++) {
            for (int dx = 76; dx <= 78; dx++) {
                fillColumn(level, cursor, x0 + dx, baseY, z0 + dz, 7, stone, andesite, dirt, grass, flags);
            }
        }
        ForestDecorator.placeStudioTree(level, null, new BlockPos(x0 + 77, baseY + 7, z0 + 11), "oak", 2, 1);

        player.teleportTo(level, x0 + 37.5, baseY + 6.0, z0 + 29.5,
            Set.of(), 180, 12, false);
        source.sendSystemMessage(Component.literal("Полигон склонов и обрывов построен! Осмотри корни по стенам.")
            .withStyle(ChatFormatting.YELLOW));
        return 1;
    }

    private static int buildBiomeShowcase(net.minecraft.commands.CommandSourceStack source)
        throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        var generator = studio(source);
        if (generator == null) return 0;
        var level = source.getLevel();
        int baseY = Math.max(generator.groundY(level.getMinY()) + 1,
            level.getMinY() + BiomeShowcaseArena.MIN_BASE_Y_ABOVE_MIN);
        return BiomeShowcaseArena.buildAt(source, new BlockPos(generator.hubX + ARENA_X_OFFSET, baseY, BIOME_SHOWCASE_Z0));
    }

    private static int buildShrubShowcase(net.minecraft.commands.CommandSourceStack source)
        throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        var generator = studio(source);
        if (generator == null) return 0;
        var player = source.getPlayerOrException();
        var level = source.getLevel();
        int baseY = generator.groundY(level.getMinY()) + 1;
        int x0 = generator.hubX + ARENA_X_OFFSET;
        int z0 = SHRUB_SHOWCASE_Z0;
        int flags = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;
        var air = Blocks.AIR.defaultBlockState();
        BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
        FieldShrubs.Palette[] palettes = FieldShrubs.Palette.values();
        int cols = 5;
        int cellX = 10;
        int cellZ = 10;
        for (int i = 0; i < palettes.length; i++) {
            FieldShrubs.Palette palette = palettes[i];
            int gx = i % cols;
            int gz = i / cols;
            int px = x0 + gx * cellX * 2;
            int pz = z0 + gz * cellZ;
            var ground = switch (palette) {
                case DESERT_SAGE -> Blocks.SAND.defaultBlockState();
                case BADLANDS_CREOSOTE -> Blocks.RED_SAND.defaultBlockState();
                case SWAMP_WILLOW_BUSH -> Blocks.MUD.defaultBlockState();
                default -> Blocks.GRASS_BLOCK.defaultBlockState();
            };
            for (int dz = -3; dz <= 3; dz++) {
                for (int dx = -3; dx <= 15; dx++) {
                    level.setBlock(cursor.set(px + dx, baseY - 1, pz + dz), ground, flags);
                    for (int dy = 0; dy <= 4; dy++) {
                        level.setBlock(cursor.set(px + dx, baseY + dy, pz + dz), air, flags);
                    }
                }
            }
            for (int v = 0; v < 3; v++) {
                int variant = palette == FieldShrubs.Palette.DESERT_SAGE || palette == FieldShrubs.Palette.BADLANDS_CREOSOTE
                    ? 16 + v : v * 5 + (i % 4);
                FieldShrubs.placeShowcase(level, new BlockPos(px + v * 6, baseY, pz), palette, variant);
            }
        }
        player.teleportTo(level, x0 + 24.5, baseY + 5.0, z0 - 8.0,
            Set.of(), 0, 20, false);
        source.sendSystemMessage(Component.literal("Выставка всех " + palettes.length + " биомных типов кустарников построена!")
            .withStyle(ChatFormatting.LIGHT_PURPLE));
        return palettes.length;
    }

    private static void fillColumn(net.minecraft.server.level.ServerLevel level, BlockPos.MutableBlockPos cursor,
                                   int x, int baseY, int z, int height,
                                   net.minecraft.world.level.block.state.BlockState stone,
                                   net.minecraft.world.level.block.state.BlockState andesite,
                                   net.minecraft.world.level.block.state.BlockState dirt,
                                   net.minecraft.world.level.block.state.BlockState grass, int flags) {
        for (int dy = 0; dy < height; dy++) {
            var block = dy == height - 1 ? grass
                : dy == height - 2 ? dirt
                : ((x + dy + z) & 3) == 0 ? andesite : stone;
            level.setBlock(cursor.set(x, baseY + dy, z), block, flags);
        }
    }

    private record Plot(int minX, int size) {
        int centerX() { return minX + size / 2; }
        int insetZ(int pitch) { return (pitch - size) / 2; }
    }

    private record Section(Species species, int startZ, int pitch, int east, List<Plot> plots) {}
    private record LocatedPlot(Section section, Plot plot, int row, int age, int minZ, int centerZ) {}
    private record Species(String id, String name, ResourceKey<Feature> reference, Block stripe) {}
}
