package dev.stratafront.clutter;

import dev.stratafront.trees.ForestDecorator;
import dev.stratafront.wetland.WetlandBlocks;
import dev.stratafront.world.HighlandTerraceDecorator;
import dev.stratafront.world.StrataOreBlocks;
import dev.stratafront.world.TreeStudioGenerator;
import java.util.List;
import java.util.Set;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RotatedPillarBlock;
import net.minecraft.world.level.block.StandingSignBlock;
import net.minecraft.world.level.block.entity.SignBlockEntity;
import net.minecraft.world.level.block.entity.SignText;
import net.minecraft.world.level.block.entity.SignTextSlot;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;

/**
 * Builds a complete superflat showcase polygon with all 8 3D clutter blocks (1..8 / 1..4)
 * plus 6 live mini-biomes (Plains & Forest, Mountain Slopes, River & Swamp, Beach & Ocean,
 * Taiga & Snow, Desert & Savanna) so every ambient feature can be inspected side by side.
 */
public final class BiomeShowcaseArena {
    public static final int CLEAR_MIN_DX = -2;
    public static final int CLEAR_MAX_DX = 100;
    public static final int CLEAR_MIN_DZ = -4;
    public static final int CLEAR_MAX_DZ = 117;
    public static final int CLEAR_TOP_DY = 34;
    public static final int FLOOR_SUB_DEPTH = 4;
    public static final int MIN_BASE_Y_ABOVE_MIN = 19;
    public static final int CAMP_OFFSET_X = 74;
    public static final int CAMP_OFFSET_Y = 2;
    public static final int CAMP_OFFSET_Z = 91;
    public static final int CAMP_RADIUS = 26;

    private static final int FLAGS = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;
    private static final Direction[] HORIZONTAL = {
        Direction.NORTH, Direction.EAST, Direction.SOUTH, Direction.WEST
    };

    private BiomeShowcaseArena() {}

    public static boolean hasValidVerticalBounds(int baseY, int minY, int maxY) {
        return (long) baseY >= (long) minY + MIN_BASE_Y_ABOVE_MIN
            && (long) baseY + CLEAR_TOP_DY <= (long) maxY;
    }

    public static int buildAt(CommandSourceStack source, BlockPos origin)
        throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        if (source == null || !Commands.LEVEL_GAMEMASTERS.check(source.permissions())) {
            if (source != null) {
                source.sendFailure(Component.literal("Недостаточно прав (требуется уровень оператора)."));
            }
            return 0;
        }
        ServerLevel level = source.getLevel();
        if (level == null || !(level.getChunkSource().getGenerator() instanceof TreeStudioGenerator)) {
            source.sendFailure(Component.literal("Эта команда доступна только в мире «Питомник деревьев»."));
            return 0;
        }
        if (origin == null) {
            source.sendFailure(Component.literal("Некорректные координаты полигона."));
            return 0;
        }
        int x0 = origin.getX();
        int baseY = origin.getY();
        int z0 = origin.getZ();
        if (!hasValidVerticalBounds(baseY, level.getMinY(), level.getMaxY())) {
            source.sendFailure(Component.literal(
                "Недостаточно вертикального запаса для полигона (нужно baseY >= minY + "
                    + MIN_BASE_Y_ABOVE_MIN + " и baseY + " + CLEAR_TOP_DY + " <= maxY)."));
            return 0;
        }
        ServerPlayer player = source.getPlayerOrException();

        // Clear footprint (width 103, depth 122, height 35) and build clean stone boardwalk
        clearAndPrepareBase(level, x0, baseY, z0);

        // 0. Front gallery: all 8 new 3D ground clutter blocks across every count (1..8 and 1..4) + waterlogged tank
        buildClutterGallery(level, x0 + 6, baseY, z0 + 4);

        // Row 1 (z0 + 22): Plains & Forest | Mountain Slopes | River & Swamp
        buildPlainsAndForest(level, x0 + 4, baseY, z0 + 22);
        buildMountainSlopes(level, x0 + 34, baseY, z0 + 22);
        buildRiverAndSwamp(level, x0 + 64, baseY, z0 + 22);

        // Row 2 (z0 + 50): Beach & Ocean | Taiga & Snow | Desert & Savanna
        buildBeachAndOcean(level, x0 + 4, baseY, z0 + 50);
        buildTaigaAndSnow(level, x0 + 34, baseY, z0 + 50);
        buildDesertAndSavanna(level, x0 + 64, baseY, z0 + 50);

        // Row 3 (z0 + 78): 0.11.0 Showcase Wing — 6 new 3D clutter items + vanilla 3D mushrooms + 32 strata ores + Pocket Camp + Mini Sea Arches
        buildNewClutterAndOreWall(level, x0 + 4, baseY, z0 + 78);
        buildCustomBiomesStrip(level, x0 + 4, baseY, z0 + 96);
        placeSign(level, x0 + 72, baseY + 1, z0 + 76, "Горный карман", "Плиты + озеро + палатка");
        HighlandTerraceDecorator.buildCampShowcase(level, x0 + CAMP_OFFSET_X, baseY + CAMP_OFFSET_Y, z0 + CAMP_OFFSET_Z, 20260110L);

        player.teleportTo(level, x0 + 36.5, baseY + 6.0, z0 - 4.5,
            Set.of(), 0.0f, 16.0f, false);
        source.sendSystemMessage(Component.literal(
            "Полигон 0.11.0 готов! Спереди 14 видов 3D-декора + камыш/рогоз, далее 6 базовых сред, а в 3-м ряду: новые 3D-грибы/звёзды/кораллы/коряги/ягоды, стена из 32 геологических руд, 7 новых биомов (вкл. мини-Этрету и Парус) и горный карман с озером и палаткой!")
            .withStyle(ChatFormatting.GREEN));
        return 1;
    }

    private static void clearAndPrepareBase(ServerLevel level, int x0, int baseY, int z0) {
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        BlockState air = Blocks.AIR.defaultBlockState();
        BlockState floor = Blocks.POLISHED_ANDESITE.defaultBlockState();
        BlockState sub = Blocks.STONE.defaultBlockState();
        int minFillY = Math.max(level.getMinY(), baseY - FLOOR_SUB_DEPTH);
        int maxY = Math.min(level.getMaxY(), baseY + CLEAR_TOP_DY);
        for (int z = z0 + CLEAR_MIN_DZ; z <= z0 + CLEAR_MAX_DZ; z++) {
            for (int x = x0 + CLEAR_MIN_DX; x <= x0 + CLEAR_MAX_DX; x++) {
                for (int y = minFillY; y < baseY - 1; y++) {
                    level.setBlock(pos.set(x, y, z), sub, FLAGS);
                }
                if (baseY - 1 >= level.getMinY()) {
                    level.setBlock(pos.set(x, baseY - 1, z), floor, FLAGS);
                }
                for (int y = baseY; y <= maxY; y++) {
                    if (!level.getBlockState(pos.set(x, y, z)).isAir()) {
                        level.setBlock(pos, air, FLAGS);
                    }
                }
            }
        }
    }

    private static void buildNewClutterAndOreWall(ServerLevel level, int x0, int baseY, int z0) {
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        record NewRow(GroundClutterBlock block, BlockState pad, boolean wet, String title) {}
        NewRow[] rows = {
            new NewRow(ClutterBlocks.RED_MUSHROOM_CLUSTER, Blocks.PODZOL.defaultBlockState(), false, "Мухоморы 3D (1-4)"),
            new NewRow(ClutterBlocks.BROWN_MUSHROOM_CLUSTER, Blocks.MOSS_BLOCK.defaultBlockState(), false, "Боровики 3D (1-4)"),
            new NewRow(ClutterBlocks.STARFISH, Blocks.SAND.defaultBlockState(), true, "Звёзды 3D (1-4)"),
            new NewRow(ClutterBlocks.CORAL_RUBBLE, Blocks.SAND.defaultBlockState(), true, "Кораллы 3D (1-4)"),
            new NewRow(ClutterBlocks.DRIFTWOOD_ROOTS, Blocks.SAND.defaultBlockState(), false, "Плавник 3D (1-4)"),
            new NewRow(ClutterBlocks.WILD_BERRY_CLUMP, Blocks.GRASS_BLOCK.defaultBlockState(), false, "Ягоды 3D (1-4)")
        };
        for (int r = 0; r < rows.length; r++) {
            int rx = x0 + r * 6;
            placeSign(level, rx + 1, baseY, z0 - 2, rows[r].title(), "0.11.0 3D");
            for (int c = 1; c <= 4; c++) {
                int dz = z0 + (c - 1) * 2;
                if (rows[r].wet() && c % 2 == 0) {
                    level.setBlock(pos.set(rx + 1, baseY - 2, dz), rows[r].pad(), FLAGS);
                    level.setBlock(pos.set(rx + 1, baseY - 1, dz), rows[r].block().withCount(c, true), FLAGS);
                } else {
                    level.setBlock(pos.set(rx + 1, baseY - 1, dz), rows[r].pad(), FLAGS);
                    level.setBlock(pos.set(rx + 1, baseY, dz), rows[r].block().withCount(c, false), FLAGS);
                }
            }
        }
        // Vanilla overridden 3D red & brown mushrooms right beside the cluster stands
        placeSign(level, x0 + 37, baseY, z0 - 2, "Ванил. грибы", "теперь в 3D!");
        level.setBlock(pos.set(x0 + 37, baseY - 1, z0), Blocks.MYCELIUM.defaultBlockState(), FLAGS);
        level.setBlock(pos.set(x0 + 37, baseY, z0), Blocks.RED_MUSHROOM.defaultBlockState(), FLAGS);
        level.setBlock(pos.set(x0 + 37, baseY - 1, z0 + 2), Blocks.MYCELIUM.defaultBlockState(), FLAGS);
        level.setBlock(pos.set(x0 + 37, baseY, z0 + 2), Blocks.BROWN_MUSHROOM.defaultBlockState(), FLAGS);

        // Connected Sand Drift + smooth beach transition mini-stand (0.11.4)
        placeSign(level, x0 + 38, baseY, z0 + 4, "Песч. насыпь", "Переход пляжа");
        for (int dx = 0; dx < 5; dx++) {
            int sx = x0 + 36 + dx;
            level.setBlock(pos.set(sx, baseY - 1, z0 + 5), Blocks.GRASS_BLOCK.defaultBlockState(), FLAGS);
            level.setBlock(pos.set(sx, baseY - 1, z0 + 6), Blocks.COARSE_DIRT.defaultBlockState(), FLAGS);
            level.setBlock(pos.set(sx, baseY - 1, z0 + 7), Blocks.COARSE_DIRT.defaultBlockState(), FLAGS);
            level.setBlock(pos.set(sx, baseY - 1, z0 + 8), Blocks.SAND.defaultBlockState(), FLAGS);
            level.setBlock(pos.set(sx, baseY - 1, z0 + 9), Blocks.SAND.defaultBlockState(), FLAGS);
        }
        level.setBlock(pos.set(x0 + 36, baseY, z0 + 6), ClutterBlocks.SANDSTONE_PEBBLES.withCount(3, false), FLAGS);
        level.setBlock(pos.set(x0 + 37, baseY, z0 + 6), ClutterBlocks.SAND_DRIFT.withState(1, false, false, false, false), FLAGS);
        level.setBlock(pos.set(x0 + 38, baseY, z0 + 6), ClutterBlocks.SAND_DRIFT.withState(1, false, false, false, false), FLAGS);
        level.setBlock(pos.set(x0 + 37, baseY, z0 + 7), ClutterBlocks.SAND_DRIFT.withState(2, false, false, false, false), FLAGS);
        level.setBlock(pos.set(x0 + 38, baseY, z0 + 7), ClutterBlocks.SAND_DRIFT.withState(2, false, false, false, false), FLAGS);
        level.setBlock(pos.set(x0 + 39, baseY, z0 + 7), ClutterBlocks.SAND_DRIFT.withState(1, false, false, false, false), FLAGS);
        level.setBlock(pos.set(x0 + 38, baseY, z0 + 8), ClutterBlocks.SAND_DRIFT.withState(3, false, false, false, false), FLAGS);
        level.setBlock(pos.set(x0 + 39, baseY, z0 + 8), ClutterBlocks.SAND_DRIFT.withState(2, false, false, false, false), FLAGS);
        for (int dz = z0 + 6; dz <= z0 + 8; dz++) {
            for (int sx = x0 + 36; sx <= x0 + 40; sx++) {
                pos.set(sx, baseY, dz);
                BlockState st = level.getBlockState(pos);
                if (st.getBlock() instanceof SandDriftBlock) {
                    level.setBlock(pos, ClutterBlocks.SAND_DRIFT.connectedState(level, pos, st.getValue(SandDriftBlock.LAYERS)), FLAGS);
                }
            }
        }
        BlockState driftLog = Blocks.STRIPPED_BIRCH_LOG.defaultBlockState().setValue(RotatedPillarBlock.AXIS, Direction.Axis.X);
        level.setBlock(pos.set(x0 + 37, baseY, z0 + 9), driftLog, FLAGS);
        level.setBlock(pos.set(x0 + 38, baseY, z0 + 9), driftLog, FLAGS);
        level.setBlock(pos.set(x0 + 39, baseY, z0 + 9), driftLog, FLAGS);
        level.setBlock(pos.set(x0 + 38, baseY + 1, z0 + 9), ClutterBlocks.STARFISH.withCount(2, false), FLAGS);

        // 32 Geological Strata Ores Display Wall (4 host columns x 8 ore rows + host stone base)
        int wx = x0 + 42;
        placeSign(level, wx + 6, baseY, z0 - 2, "32 гео-руды", "And/Dio/Gra/Cob");
        StrataOreBlocks.Host[] hosts = StrataOreBlocks.Host.values();
        Block[] hostBlocks = { Blocks.ANDESITE, Blocks.DIORITE, Blocks.GRANITE, Blocks.COBBLESTONE };
        StrataOreBlocks.Ore[] ores = StrataOreBlocks.Ore.values();
        for (int h = 0; h < hosts.length; h++) {
            int hx = wx + h * 4;
            for (int o = 0; o < ores.length; o++) {
                int y = baseY + o;
                level.setBlock(pos.set(hx, y, z0 + 4), hostBlocks[h].defaultBlockState(), FLAGS);
                level.setBlock(pos.set(hx + 1, y, z0 + 4), StrataOreBlocks.get(hosts[h], ores[o]).defaultBlockState(), FLAGS);
                level.setBlock(pos.set(hx + 2, y, z0 + 4), hostBlocks[h].defaultBlockState(), FLAGS);
            }
        }
    }

    private static void buildCustomBiomesStrip(ServerLevel level, int x0, int baseY, int z0) {
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        // 1. White Cliffs + Mini Etretat Chalk Arch
        placeSign(level, x0 + 4, baseY, z0 - 2, "White Cliffs", "Кальцит + Этрета");
        for (int dz = 0; dz < 10; dz++) {
            for (int dx = 0; dx < 8; dx++) {
                int x = x0 + dx, z = z0 + dz;
                level.setBlock(pos.set(x, baseY - 2, z), Blocks.GRAVEL.defaultBlockState(), FLAGS);
                level.setBlock(pos.set(x, baseY - 1, z), Blocks.WATER.defaultBlockState(), FLAGS);
                if (dz >= 3 && dz <= 6) {
                    for (int y = 0; y <= 7; y++) {
                        boolean hole = dx >= 2 && dx <= 5 && y <= 4 && !(dx == 2 && y == 4) && !(dx == 5 && y == 4);
                        if (hole) continue;
                        BlockState b = y == 7 ? Blocks.MOSS_BLOCK.defaultBlockState()
                            : (y == 3 ? Blocks.TUFF : (y % 2 == 0 ? Blocks.CALCITE : Blocks.DIORITE)).defaultBlockState();
                        level.setBlock(pos.set(x, baseY + y, z), b, FLAGS);
                    }
                }
            }
        }
        // 2. Sea Cliffs + Mini Sail Rock ("Скала Парус")
        int sx = x0 + 11;
        placeSign(level, sx + 4, baseY, z0 - 2, "Sea Cliffs", "Скала Парус");
        for (int dz = 0; dz < 10; dz++) {
            for (int dx = 0; dx < 8; dx++) {
                level.setBlock(pos.set(sx + dx, baseY - 1, z0 + dz), Blocks.WATER.defaultBlockState(), FLAGS);
                if (dz == 5 && dx >= 1 && dx <= 6) {
                    for (int y = 0; y <= 8; y++) {
                        if (dx >= 3 && dx <= 4 && y >= 1 && y <= 2) continue; // wave-cut sail hole!
                        BlockState b = (y % 3 == 0 ? Blocks.ANDESITE : Blocks.STONE).defaultBlockState();
                        level.setBlock(pos.set(sx + dx, baseY + y, z0 + dz), b, FLAGS);
                    }
                }
            }
        }
        // 3. Bryce Hoodoos
        int bx = x0 + 22;
        placeSign(level, bx + 4, baseY, z0 - 2, "Bryce Hoodoos", "Терракота-шпили");
        Block[] strata = { Blocks.RED_SANDSTONE, Blocks.DYED_TERRACOTTA.orange(), Blocks.TERRACOTTA,
            Blocks.DYED_TERRACOTTA.white(), Blocks.PACKED_MUD, Blocks.DYED_TERRACOTTA.yellow() };
        for (int dz = 0; dz < 8; dz++) {
            for (int dx = 0; dx < 8; dx++) {
                level.setBlock(pos.set(bx + dx, baseY - 1, z0 + dz), Blocks.RED_SAND.defaultBlockState(), FLAGS);
            }
        }
        for (int[] p : new int[][]{{2, 2, 7}, {5, 3, 5}, {3, 6, 8}, {6, 6, 4}}) {
            for (int y = 0; y < p[2]; y++) {
                level.setBlock(pos.set(bx + p[0], baseY + y, z0 + p[1]), strata[y % strata.length].defaultBlockState(), FLAGS);
            }
        }
        // 4. Tsingy Spires
        int tx = x0 + 33;
        placeSign(level, tx + 4, baseY, z0 - 2, "Tsingy Spires", "Иглы из туфа");
        for (int dz = 0; dz < 8; dz++) {
            for (int dx = 0; dx < 8; dx++) {
                level.setBlock(pos.set(tx + dx, baseY - 1, z0 + dz), Blocks.MOSS_BLOCK.defaultBlockState(), FLAGS);
            }
        }
        for (int[] p : new int[][]{{1, 2, 7}, {3, 1, 9}, {5, 4, 8}, {2, 6, 6}, {6, 6, 7}}) {
            for (int y = 0; y < p[2]; y++) {
                level.setBlock(pos.set(tx + p[0], baseY + y, z0 + p[1]),
                    (y % 3 == 0 ? Blocks.STONE : Blocks.TUFF).defaultBlockState(), FLAGS);
            }
        }
        // 5. Canadian Shield & Yosemite & Oasis mini swatch
        int ox = x0 + 44;
        placeSign(level, ox + 5, baseY, z0 - 2, "Shield/Oasis/Yos", "Слои + плиты");
        for (int dz = 0; dz < 8; dz++) {
            for (int dx = 0; dx < 10; dx++) {
                BlockState g = dx < 4 ? (dz % 2 == 0 ? Blocks.PODZOL : Blocks.ANDESITE).defaultBlockState()
                    : (dx < 7 ? Blocks.GRASS_BLOCK.defaultBlockState() : Blocks.GRANITE.defaultBlockState());
                level.setBlock(pos.set(ox + dx, baseY - 1, z0 + dz), g, FLAGS);
                if (dx == 2 && dz == 4) level.setBlock(pos.set(ox + dx, baseY, z0 + dz), Blocks.STONE_SLAB.defaultBlockState(), FLAGS);
                if (dx == 5 && dz == 4) level.setBlock(pos.set(ox + dx, baseY - 1, z0 + dz), Blocks.WATER.defaultBlockState(), FLAGS);
            }
        }
    }

    private static void buildClutterGallery(ServerLevel level, int x0, int baseY, int z0) {
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        record Row(GroundClutterBlock block, BlockState pad, boolean wet, String title) {}
        Row[] rows = {
            new Row(ClutterBlocks.STONE_PEBBLES, Blocks.GRASS_BLOCK.defaultBlockState(), false, "Камушки 1-8"),
            new Row(ClutterBlocks.RIVER_PEBBLES, Blocks.GRAVEL.defaultBlockState(), true, "Галька 1-8 (вода)"),
            new Row(ClutterBlocks.MOSSY_PEBBLES, Blocks.GRASS_BLOCK.defaultBlockState(), false, "Замшелые 1-8"),
            new Row(ClutterBlocks.DEEPSLATE_PEBBLES, Blocks.DEEPSLATE.defaultBlockState(), false, "Сланцевые 1-8"),
            new Row(ClutterBlocks.SANDSTONE_PEBBLES, Blocks.SAND.defaultBlockState(), false, "Песчаник 1-8"),
            new Row(ClutterBlocks.FALLEN_TWIGS, Blocks.GRASS_BLOCK.defaultBlockState(), false, "Ветки 1-4"),
            new Row(ClutterBlocks.PINECONES, Blocks.PODZOL.defaultBlockState(), false, "Шишки 1-4"),
            new Row(ClutterBlocks.SEASHELLS, Blocks.SAND.defaultBlockState(), true, "Ракушки 1-4 (вода)")
        };

        for (int r = 0; r < rows.length; r++) {
            Row row = rows[r];
            int rx = x0 + r * 8;
            placeSign(level, rx + 1, baseY, z0 - 2, row.title(), "ПКМ стакает");
            int max = row.block().maxCount();
            for (int c = 1; c <= max; c++) {
                int dz = z0 + (c - 1) * 2;
                if (row.wet() && c % 2 == 0) {
                    // Mini water basin so waterlogged rendering is immediately visible
                    for (int bx = rx - 1; bx <= rx + 3; bx++) {
                        for (int bz = dz - 1; bz <= dz + 1; bz++) {
                            if (bx == rx + 1 && bz == dz) continue;
                            level.setBlock(pos.set(bx, baseY - 1, bz), Blocks.SMOOTH_STONE.defaultBlockState(), FLAGS);
                        }
                    }
                    level.setBlock(pos.set(rx + 1, baseY - 2, dz), row.pad(), FLAGS);
                    level.setBlock(pos.set(rx + 1, baseY - 1, dz), row.block().withCount(c, true), FLAGS);
                } else {
                    level.setBlock(pos.set(rx + 1, baseY - 1, dz), row.pad(), FLAGS);
                    level.setBlock(pos.set(rx + 1, baseY, dz), row.block().withCount(c, false), FLAGS);
                }
            }
        }

        // Dedicated shallow water gallery for dense 3D Reeds & Cattails (count 1..4 across heights)
        Block[] marshPlants = { WetlandBlocks.REED, WetlandBlocks.CATTAIL };
        String[] marshTitles = { "Камыш 3D (1-4)", "Рогоз 3D (1-4)" };
        for (int m = 0; m < marshPlants.length; m++) {
            int rx = x0 + 66 + m * 10;
            placeSign(level, rx + 2, baseY, z0 - 2, marshTitles[m], "ПКМ в воду стакает");
            // 5x11 shallow water trough
            for (int bz = z0; bz <= z0 + 11; bz++) {
                for (int bx = rx; bx <= rx + 4; bx++) {
                    boolean border = bx == rx || bx == rx + 4 || bz == z0 || bz == z0 + 11;
                    if (border) {
                        level.setBlock(pos.set(bx, baseY - 1, bz), Blocks.MUD_BRICKS.defaultBlockState(), FLAGS);
                    } else {
                        level.setBlock(pos.set(bx, baseY - 2, bz), Blocks.MUD.defaultBlockState(), FLAGS);
                        level.setBlock(pos.set(bx, baseY - 1, bz), Blocks.WATER.defaultBlockState(), FLAGS);
                    }
                }
            }
            for (int c = 1; c <= 4; c++) {
                int dz = z0 + 1 + (c - 1) * 2;
                int age = c == 1 ? 1 : 2;
                int style = WetlandBlocks.reedStyle(rx + 2, dz);
                for (int p = 0; p <= age; p++) {
                    level.setBlock(pos.set(rx + 2, baseY - 1 + p, dz),
                        WetlandBlocks.reedSegment(marshPlants[m], age, p, c, style), FLAGS);
                }
            }
            // Young shoot sample at the back of the trough
            level.setBlock(pos.set(rx + 2, baseY - 1, z0 + 9),
                WetlandBlocks.reedSegment(marshPlants[m], 0, 0, 2, WetlandBlocks.reedStyle(rx + 2, z0 + 9)), FLAGS);
        }
    }

    private static void buildPlainsAndForest(ServerLevel level, int x0, int baseY, int z0) {
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        placeSign(level, x0 + 11, baseY, z0 - 2, "Равнины и Лес", "Ветки, бревно, пень");
        for (int dz = 0; dz < 22; dz++) {
            for (int dx = 0; dx < 22; dx++) {
                int x = x0 + dx, z = z0 + dz;
                BlockState ground = (dx > 13 && ((dx + dz) % 5 == 0))
                    ? Blocks.ROOTED_DIRT.defaultBlockState()
                    : Blocks.GRASS_BLOCK.defaultBlockState();
                level.setBlock(pos.set(x, baseY - 1, z), ground, FLAGS);
            }
        }
        // Studio trees on one side
        ForestDecorator.placeStudioTree(level, null, new BlockPos(x0 + 5, baseY, z0 + 6), "oak", 2, 0);
        ForestDecorator.placeStudioTree(level, null, new BlockPos(x0 + 16, baseY, z0 + 16), "birch", 2, 1);

        // Fallen mossy log with mushrooms
        for (int i = 0; i < 5; i++) {
            level.setBlock(pos.set(x0 + 10 + i, baseY, z0 + 8),
                Blocks.OAK_LOG.defaultBlockState().setValue(RotatedPillarBlock.AXIS, Direction.Axis.X), FLAGS);
            if (i == 1 || i == 3) {
                level.setBlock(pos.set(x0 + 10 + i, baseY + 1, z0 + 8), Blocks.MOSS_CARPET.defaultBlockState(), FLAGS);
            } else if (i == 2) {
                level.setBlock(pos.set(x0 + 10 + i, baseY + 1, z0 + 8), Blocks.BROWN_MUSHROOM.defaultBlockState(), FLAGS);
            }
        }
        // Old forest stump
        level.setBlock(pos.set(x0 + 6, baseY, z0 + 16), Blocks.OAK_LOG.defaultBlockState(), FLAGS);
        level.setBlock(pos.set(x0 + 6, baseY + 1, z0 + 16), Blocks.RED_MUSHROOM.defaultBlockState(), FLAGS);

        // Mossy boulder
        level.setBlock(pos.set(x0 + 15, baseY, z0 + 4), Blocks.MOSSY_COBBLESTONE.defaultBlockState(), FLAGS);
        level.setBlock(pos.set(x0 + 16, baseY, z0 + 4), Blocks.COBBLESTONE.defaultBlockState(), FLAGS);
        level.setBlock(pos.set(x0 + 15, baseY + 1, z0 + 4), Blocks.MOSS_CARPET.defaultBlockState(), FLAGS);

        // Clustered clutter: twigs, leaf litter, wildflowers, pebbles, bushes
        for (int dz = 1; dz < 21; dz++) {
            for (int dx = 1; dx < 21; dx++) {
                int x = x0 + dx, z = z0 + dz;
                if (!level.getBlockState(pos.set(x, baseY, z)).isAir()) continue;
                long h = hash(11L, x, z);
                double r = unit(h);
                if (dx <= 12 && dz <= 12) {
                    if (r < 0.14) {
                        level.setBlock(pos.set(x, baseY, z), ClutterBlocks.FALLEN_TWIGS.withCount(1 + (int) (r * 25) % 4, false), FLAGS);
                    } else if (r < 0.30) {
                        level.setBlock(pos.set(x, baseY, z), leafLitter(h), FLAGS);
                    } else if (r < 0.37) {
                        level.setBlock(pos.set(x, baseY, z), ClutterBlocks.MOSSY_PEBBLES.withCount(2 + (int) (r * 40) % 5, false), FLAGS);
                    }
                } else {
                    if (r < 0.14) {
                        level.setBlock(pos.set(x, baseY, z), wildflowers(h), FLAGS);
                    } else if (r < 0.21) {
                        level.setBlock(pos.set(x, baseY, z), ClutterBlocks.STONE_PEBBLES.withCount(1 + (int) (r * 35) % 5, false), FLAGS);
                    } else if (r < 0.25) {
                        level.setBlock(pos.set(x, baseY, z), Blocks.BUSH.defaultBlockState(), FLAGS);
                    }
                }
            }
        }
    }

    private static void buildMountainSlopes(ServerLevel level, int x0, int baseY, int z0) {
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        placeSign(level, x0 + 11, baseY, z0 - 2, "Горы и Склоны", "Плавный переход + камушки");
        for (int dz = 0; dz < 22; dz++) {
            for (int dx = 0; dx < 22; dx++) {
                int x = x0 + dx, z = z0 + dz;
                double d = Math.hypot(dx - 11.0, dz - 11.0) / 11.0;
                int h = Math.max(0, (int) Math.round((1.0 - d) * 12.0));
                long bits = hash(22L, x, z);
                double mix = (unit(bits) - 0.5) * 0.24;
                double t = Math.clamp(h / 11.0 + mix, 0.0, 1.0);
                BlockState top;
                if (t < 0.18) top = Blocks.GRASS_BLOCK.defaultBlockState();
                else if (t < 0.34) top = (bits & 1L) == 0L ? Blocks.ROOTED_DIRT.defaultBlockState() : Blocks.COARSE_DIRT.defaultBlockState();
                else if (t < 0.52) top = (bits & 3L) == 0L ? Blocks.COARSE_DIRT.defaultBlockState() : Blocks.GRAVEL.defaultBlockState();
                else if (t < 0.74) top = (bits & 1L) == 0L ? Blocks.COBBLESTONE.defaultBlockState() : Blocks.ANDESITE.defaultBlockState();
                else if (t < 0.90) top = Blocks.STONE.defaultBlockState();
                else top = Blocks.DEEPSLATE.defaultBlockState();

                for (int y = baseY - 1; y < baseY + h; y++) {
                    level.setBlock(pos.set(x, y, z), y == baseY + h - 1 ? top : Blocks.STONE.defaultBlockState(), FLAGS);
                }
                // Scatter pebbles on benches & foothills
                double r = unit(mix(bits + 7));
                if (h > 0 && r < 0.24) {
                    GroundClutterBlock pebble = t > 0.80 ? ClutterBlocks.DEEPSLATE_PEBBLES : ClutterBlocks.STONE_PEBBLES;
                    int cnt = 2 + (int) (unit(mix(bits + 11)) * 6.5);
                    level.setBlock(pos.set(x, baseY + h, z), pebble.withCount(cnt, false), FLAGS);
                }
            }
        }
    }

    private static void buildRiverAndSwamp(ServerLevel level, int x0, int baseY, int z0) {
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        placeSign(level, x0 + 11, baseY, z0 - 2, "Река и Болото", "Галька, камыш, светлячки");
        for (int dz = 0; dz < 22; dz++) {
            for (int dx = 0; dx < 22; dx++) {
                int x = x0 + dx, z = z0 + dz;
                double riverCenter = 11.0 + Math.sin(dz * 0.35) * 3.0;
                double dist = Math.abs(dx - riverCenter);
                long bits = hash(33L, x, z);
                double r = unit(bits);
                if (dist < 4.2) {
                    int depth = dist < 2.0 ? 2 : 1;
                    BlockState bed = depth == 2 ? Blocks.GRAVEL.defaultBlockState()
                        : ((bits & 1L) == 0L ? Blocks.CLAY : Blocks.MUD).defaultBlockState();
                    level.setBlock(pos.set(x, baseY - 1 - depth, z), bed, FLAGS);
                    for (int d = 1; d <= depth; d++) {
                        level.setBlock(pos.set(x, baseY - 1 - depth + d, z), Blocks.WATER.defaultBlockState(), FLAGS);
                    }
                    if (r < 0.34) {
                        int cnt = 2 + (int) (unit(mix(bits + 5)) * 6.5);
                        level.setBlock(pos.set(x, baseY - depth, z), ClutterBlocks.RIVER_PEBBLES.withCount(cnt, true), FLAGS);
                    } else if (depth == 1 && (dz % 11 < 6) && r < 0.78) {
                        Block plant = dz < 11 ? WetlandBlocks.CATTAIL : WetlandBlocks.REED;
                        int clumpCount = 2 + (int) (unit(mix(bits + 9)) * 2.9);
                        int age = r < 0.22 ? 1 : 2;
                        int style = WetlandBlocks.reedStyle(x, z);
                        for (int p = 0; p <= age; p++) {
                            level.setBlock(pos.set(x, baseY - 1 + p, z),
                                WetlandBlocks.reedSegment(plant, age, p, clumpCount, style), FLAGS);
                        }
                    } else if (depth == 2 && r > 0.84) {
                        Block lotus = r > 0.94 ? WetlandBlocks.PINK_LOTUS : r > 0.89 ? WetlandBlocks.WHITE_LOTUS : WetlandBlocks.BLOOMING_LILY_PAD;
                        level.setBlock(pos.set(x, baseY, z), lotus.defaultBlockState(), FLAGS);
                    }
                } else {
                    BlockState bank = dist < 5.6
                        ? ((bits & 1L) == 0L ? Blocks.MUD : Blocks.GRAVEL).defaultBlockState()
                        : Blocks.GRASS_BLOCK.defaultBlockState();
                    level.setBlock(pos.set(x, baseY - 1, z), bank, FLAGS);
                    if (dist < 6.2 && r < 0.25) {
                        level.setBlock(pos.set(x, baseY, z), ClutterBlocks.RIVER_PEBBLES.withCount(2 + (int) (r * 25) % 6, false), FLAGS);
                    } else if (dist < 7.0 && r < 0.36) {
                        level.setBlock(pos.set(x, baseY, z), ClutterBlocks.FALLEN_TWIGS.withCount(1 + (int) (r * 19) % 3, false), FLAGS);
                    } else if (dist >= 6.5 && r > 0.90) {
                        level.setBlock(pos.set(x, baseY, z), Blocks.FIREFLY_BUSH.defaultBlockState(), FLAGS);
                    } else if (dist >= 6.5 && r < 0.12) {
                        level.setBlock(pos.set(x, baseY, z), ClutterBlocks.MOSSY_PEBBLES.withCount(2 + (int) (r * 30) % 5, false), FLAGS);
                    }
                }
            }
        }
    }

    private static void buildBeachAndOcean(ServerLevel level, int x0, int baseY, int z0) {
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        placeSign(level, x0 + 11, baseY, z0 - 2, "Пляж и Океан", "Ракушки, плавник, галька");
        for (int dz = 0; dz < 22; dz++) {
            for (int dx = 0; dx < 22; dx++) {
                int x = x0 + dx, z = z0 + dz;
                long bits = hash(44L, x, z);
                double r = unit(bits);
                if (dz < 9) {
                    int lift = dz < 3 ? 1 : 0;
                    for (int y = baseY - 1; y <= baseY - 1 + lift; y++) {
                        level.setBlock(pos.set(x, y, z), Blocks.SAND.defaultBlockState(), FLAGS);
                    }
                    int topY = baseY + lift;
                    if (dz < 3 && r < 0.22) {
                        level.setBlock(pos.set(x, topY, z), Blocks.SHORT_DRY_GRASS.defaultBlockState(), FLAGS);
                    } else if (r < 0.16) {
                        level.setBlock(pos.set(x, topY, z), ClutterBlocks.SEASHELLS.withCount(1 + (int) (r * 25) % 4, false), FLAGS);
                    } else if (r < 0.24) {
                        level.setBlock(pos.set(x, topY, z), ClutterBlocks.FALLEN_TWIGS.withCount(1 + (int) (r * 17) % 3, false), FLAGS);
                    }
                } else {
                    int depth = dz < 14 ? 1 : dz < 18 ? 2 : 3;
                    BlockState floor = depth >= 3 && (bits & 1L) == 0L
                        ? Blocks.GRAVEL.defaultBlockState() : Blocks.SAND.defaultBlockState();
                    level.setBlock(pos.set(x, baseY - 1 - depth, z), floor, FLAGS);
                    for (int d = 1; d <= depth; d++) {
                        level.setBlock(pos.set(x, baseY - 1 - depth + d, z), Blocks.WATER.defaultBlockState(), FLAGS);
                    }
                    if (r < 0.18) {
                        level.setBlock(pos.set(x, baseY - depth, z), ClutterBlocks.SEASHELLS.withCount(1 + (int) (r * 22) % 4, true), FLAGS);
                    } else if (r < 0.34) {
                        level.setBlock(pos.set(x, baseY - depth, z), ClutterBlocks.RIVER_PEBBLES.withCount(2 + (int) (r * 28) % 6, true), FLAGS);
                    }
                }
            }
        }
        // Small coastal stone sea-stack
        for (int dy = -2; dy <= 3; dy++) {
            level.setBlock(pos.set(x0 + 18, baseY + dy, z0 + 17), Blocks.ANDESITE.defaultBlockState(), FLAGS);
            if (dy <= 1) level.setBlock(pos.set(x0 + 17, baseY + dy, z0 + 17), Blocks.COBBLESTONE.defaultBlockState(), FLAGS);
        }
    }

    private static void buildTaigaAndSnow(ServerLevel level, int x0, int baseY, int z0) {
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        placeSign(level, x0 + 11, baseY, z0 - 2, "Тайга и Снег", "Шишки, валуны, ели");
        for (int dz = 0; dz < 22; dz++) {
            for (int dx = 0; dx < 22; dx++) {
                int x = x0 + dx, z = z0 + dz;
                long bits = hash(55L, x, z);
                BlockState ground = dz > 14 ? Blocks.SNOW_BLOCK.defaultBlockState()
                    : ((bits & 3L) == 0L ? Blocks.COARSE_DIRT : Blocks.PODZOL).defaultBlockState();
                level.setBlock(pos.set(x, baseY - 1, z), ground, FLAGS);
            }
        }
        ForestDecorator.placeStudioTree(level, null, new BlockPos(x0 + 6, baseY, z0 + 6), "spruce", 2, 0);
        ForestDecorator.placeStudioTree(level, null, new BlockPos(x0 + 16, baseY, z0 + 15), "spruce", 1, 1);

        // Downed spruce log + red mushrooms
        for (int i = 0; i < 4; i++) {
            level.setBlock(pos.set(x0 + 12, baseY, z0 + 4 + i),
                Blocks.SPRUCE_LOG.defaultBlockState().setValue(RotatedPillarBlock.AXIS, Direction.Axis.Z), FLAGS);
            if (i == 1) level.setBlock(pos.set(x0 + 12, baseY + 1, z0 + 4 + i), Blocks.RED_MUSHROOM.defaultBlockState(), FLAGS);
            if (i == 2) level.setBlock(pos.set(x0 + 12, baseY + 1, z0 + 4 + i), Blocks.MOSS_CARPET.defaultBlockState(), FLAGS);
        }
        // Taiga mossy boulder
        level.setBlock(pos.set(x0 + 5, baseY, z0 + 15), Blocks.MOSSY_COBBLESTONE.defaultBlockState(), FLAGS);
        level.setBlock(pos.set(x0 + 6, baseY, z0 + 15), Blocks.MOSSY_COBBLESTONE.defaultBlockState(), FLAGS);
        level.setBlock(pos.set(x0 + 5, baseY + 1, z0 + 15), Blocks.COBBLESTONE.defaultBlockState(), FLAGS);
        level.setBlock(pos.set(x0 + 5, baseY + 2, z0 + 15), Blocks.MOSS_CARPET.defaultBlockState(), FLAGS);

        for (int dz = 1; dz < 21; dz++) {
            for (int dx = 1; dx < 21; dx++) {
                int x = x0 + dx, z = z0 + dz;
                if (!level.getBlockState(pos.set(x, baseY, z)).isAir()) continue;
                long bits = hash(56L, x, z);
                double r = unit(bits);
                if (r < 0.16) {
                    level.setBlock(pos.set(x, baseY, z), ClutterBlocks.PINECONES.withCount(1 + (int) (r * 25) % 4, false), FLAGS);
                } else if (r < 0.25) {
                    level.setBlock(pos.set(x, baseY, z), ClutterBlocks.FALLEN_TWIGS.withCount(1 + (int) (r * 19) % 3, false), FLAGS);
                } else if (r < 0.33) {
                    level.setBlock(pos.set(x, baseY, z), ClutterBlocks.MOSSY_PEBBLES.withCount(2 + (int) (r * 30) % 5, false), FLAGS);
                } else if (dz <= 14 && r > 0.90) {
                    level.setBlock(pos.set(x, baseY, z), Blocks.FERN.defaultBlockState(), FLAGS);
                }
            }
        }
    }

    private static void buildDesertAndSavanna(ServerLevel level, int x0, int baseY, int z0) {
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        placeSign(level, x0 + 11, baseY, z0 - 2, "Пустыня и Саванна", "Песчаник, сухая трава");
        for (int dz = 0; dz < 22; dz++) {
            for (int dx = 0; dx < 22; dx++) {
                int x = x0 + dx, z = z0 + dz;
                long bits = hash(66L, x, z);
                BlockState ground = dx < 11
                    ? ((bits & 3L) == 0L ? Blocks.SANDSTONE : Blocks.SAND).defaultBlockState()
                    : ((bits & 3L) == 0L ? Blocks.COARSE_DIRT : Blocks.GRASS_BLOCK).defaultBlockState();
                level.setBlock(pos.set(x, baseY - 1, z), ground, FLAGS);
            }
        }
        // Cactus + cactus flower
        level.setBlock(pos.set(x0 + 5, baseY, z0 + 6), Blocks.CACTUS.defaultBlockState(), FLAGS);
        level.setBlock(pos.set(x0 + 5, baseY + 1, z0 + 6), Blocks.CACTUS.defaultBlockState(), FLAGS);
        level.setBlock(pos.set(x0 + 5, baseY + 2, z0 + 6), Blocks.CACTUS_FLOWER.defaultBlockState(), FLAGS);

        // Sandstone outcrop
        level.setBlock(pos.set(x0 + 7, baseY, z0 + 15), Blocks.SANDSTONE.defaultBlockState(), FLAGS);
        level.setBlock(pos.set(x0 + 8, baseY, z0 + 15), Blocks.SMOOTH_SANDSTONE.defaultBlockState(), FLAGS);
        level.setBlock(pos.set(x0 + 7, baseY + 1, z0 + 15), Blocks.SANDSTONE.defaultBlockState(), FLAGS);

        // Savanna acacia
        ForestDecorator.placeStudioTree(level, null, new BlockPos(x0 + 16, baseY, z0 + 11), "acacia", 2, 0);

        for (int dz = 1; dz < 21; dz++) {
            for (int dx = 1; dx < 21; dx++) {
                int x = x0 + dx, z = z0 + dz;
                if (!level.getBlockState(pos.set(x, baseY, z)).isAir()) continue;
                long bits = hash(67L, x, z);
                double r = unit(bits);
                if (r < 0.16) {
                    level.setBlock(pos.set(x, baseY, z), ClutterBlocks.SANDSTONE_PEBBLES.withCount(1 + (int) (r * 45) % 7, false), FLAGS);
                } else if (dx >= 11 && r < 0.30) {
                    level.setBlock(pos.set(x, baseY, z),
                        (r < 0.25 ? Blocks.SHORT_DRY_GRASS : Blocks.TALL_DRY_GRASS).defaultBlockState(), FLAGS);
                } else if (dx >= 11 && r < 0.37) {
                    level.setBlock(pos.set(x, baseY, z), ClutterBlocks.FALLEN_TWIGS.withCount(1 + (int) (r * 21) % 3, false), FLAGS);
                }
            }
        }
    }

    private static BlockState leafLitter(long h) {
        BlockState s = Blocks.LEAF_LITTER.defaultBlockState();
        if (s.hasProperty(BlockStateProperties.HORIZONTAL_FACING)) {
            s = s.setValue(BlockStateProperties.HORIZONTAL_FACING, HORIZONTAL[(int) Math.floorMod(h >>> 8, 4)]);
        }
        if (s.hasProperty(BlockStateProperties.SEGMENT_AMOUNT)) {
            s = s.setValue(BlockStateProperties.SEGMENT_AMOUNT, 1 + (int) Math.floorMod(h >>> 12, 4));
        }
        return s;
    }

    private static BlockState wildflowers(long h) {
        BlockState s = Blocks.WILDFLOWERS.defaultBlockState();
        if (s.hasProperty(BlockStateProperties.HORIZONTAL_FACING)) {
            s = s.setValue(BlockStateProperties.HORIZONTAL_FACING, HORIZONTAL[(int) Math.floorMod(h >>> 8, 4)]);
        }
        if (s.hasProperty(BlockStateProperties.FLOWER_AMOUNT)) {
            s = s.setValue(BlockStateProperties.FLOWER_AMOUNT, 1 + (int) Math.floorMod(h >>> 12, 4));
        }
        return s;
    }

    private static void placeSign(ServerLevel level, int x, int y, int z, String line1, String line2) {
        BlockPos pos = new BlockPos(x, y, z);
        level.setBlock(pos, Blocks.OAK_SIGN.defaultBlockState().setValue(StandingSignBlock.ROTATION, 8), FLAGS);
        if (level.getBlockEntity(pos) instanceof SignBlockEntity sign) {
            List<Component> lines = List.of(
                Component.literal(line1), Component.literal(line2), Component.empty(), Component.empty());
            sign.setText(new SignText(lines, lines, DyeColor.BLACK, true), SignTextSlot.FRONT);
            sign.setChanged();
        }
    }

    private static long hash(long seed, int x, int z) {
        return mix(seed ^ x * 0x9e3779b97f4a7c15L ^ z * 0xd1b54a32d192ed03L);
    }

    private static long mix(long bits) {
        bits = (bits ^ (bits >>> 30)) * 0xbf58476d1ce4e5b9L;
        bits = (bits ^ (bits >>> 27)) * 0x94d049bb133111ebL;
        return bits ^ (bits >>> 31);
    }

    private static double unit(long bits) {
        return (bits >>> 11) * 0x1.0p-53;
    }
}
