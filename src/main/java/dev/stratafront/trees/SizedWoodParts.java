package dev.stratafront.trees;

import dev.stratafront.Stratafront;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import net.fabricmc.fabric.api.creativetab.v1.FabricCreativeModeTab;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction.Axis;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.RotatedPillarBlock;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.state.BlockBehaviour.Properties;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

public final class SizedWoodParts {
    private static final List<Item> ITEMS = new ArrayList<>();
    private static final Block[][] NATURAL_LOGS = new Block[TreeShapes.Wood.values().length][Width.values().length];
    private static final Block[][] BARK_LOGS = new Block[TreeShapes.Wood.values().length][Width.values().length];

    private SizedWoodParts() { }

    public static void initialize() {
        Registry.register(BuiltInRegistries.CREATIVE_MODE_TAB, Stratafront.id("sized_wood"), FabricCreativeModeTab.builder()
            .title(Component.translatable("itemGroup.stratafront_wgo.sized_wood"))
            .icon(() -> new ItemStack(ITEMS.getFirst()))
            .displayItems((parameters, output) -> ITEMS.forEach(output::accept))
            .build());
    }

    static void registerSpecies(TreeShapes.Wood wood, String species, Block strippedLog, Block bark, Block vanillaSlab,
                                Block vanillaStairs, BlockState[] smoothParts, BlockState[] barkParts) {
        Block log = BuiltInRegistries.BLOCK.getValue(Identifier.withDefaultNamespace(species + "_log"));
        for (Width width : Width.values()) {
            if (width == Width.SMALL) {
                ITEMS.add(log.asItem());
                addStandardSize(strippedLog, smoothParts);
                addStandardSize(bark, barkParts);
            }
            NATURAL_LOGS[wood.ordinal()][width.ordinal()] = register("natural_" + species + "_log_" + width.suffix, key -> log(width, properties(log, key)));
            registerFinish("smooth_" + species, strippedLog, vanillaSlab, vanillaStairs, width);
            BARK_LOGS[wood.ordinal()][width.ordinal()] = registerFinish("bark_" + species, bark, vanillaSlab, vanillaStairs, width);
        }
    }

    static void alias(TreeShapes.Wood target, TreeShapes.Wood source) {
        NATURAL_LOGS[target.ordinal()] = NATURAL_LOGS[source.ordinal()];
        BARK_LOGS[target.ordinal()] = BARK_LOGS[source.ordinal()];
    }

    /**
     * Returns a natural log blockstate at the given tier:
     * {@code -1} = 0.5x, {@code 0} = 0.75x, {@code 1} = 1.0x (standard log), {@code 2} = 1.25x, {@code 3} = 1.5x.
     */
    public static BlockState naturalLogByTier(String speciesId, int tier, Axis axis, BlockState standardFallback) {
        if (tier == 1) {
            return standardFallback.setValue(RotatedPillarBlock.AXIS, axis);
        }
        TreeShapes.Wood wood = switch (speciesId) {
            case "birch" -> TreeShapes.Wood.BIRCH;
            case "spruce" -> TreeShapes.Wood.SPRUCE;
            case "dark_oak" -> TreeShapes.Wood.DARK_OAK;
            case "alder" -> TreeShapes.Wood.ALDER;
            case "larch" -> TreeShapes.Wood.LARCH;
            case "jungle" -> TreeShapes.Wood.JUNGLE;
            case "acacia" -> TreeShapes.Wood.ACACIA;
            case "cherry" -> TreeShapes.Wood.CHERRY;
            case "mangrove" -> TreeShapes.Wood.MANGROVE;
            case "pale_oak" -> TreeShapes.Wood.PALE_OAK;
            case "poplar" -> TreeShapes.Wood.POPLAR;
            case "azalea" -> TreeShapes.Wood.AZALEA;
            case null, default -> TreeShapes.Wood.OAK;
        };
        Width w = switch (Math.clamp(tier, -1, 3)) {
            case -1 -> Width.THIN;
            case 0 -> Width.SMALL;
            case 2 -> Width.LARGE;
            case 3 -> Width.WIDE;
            default -> null;
        };
        if (w == null) return standardFallback.setValue(RotatedPillarBlock.AXIS, axis);
        Block block = NATURAL_LOGS[wood.ordinal()][w.ordinal()];
        if (block == null) return standardFallback.setValue(RotatedPillarBlock.AXIS, axis);
        return block.defaultBlockState().setValue(RotatedPillarBlock.AXIS, axis);
    }

    static BlockState barkLog(TreeShapes.Wood wood, Width width, Axis axis) {
        return BARK_LOGS[wood.ordinal()][width.ordinal()].defaultBlockState().setValue(RotatedPillarBlock.AXIS, axis);
    }

    private static void addStandardSize(Block log, BlockState[] parts) {
        ITEMS.add(log.asItem());
        ITEMS.add(parts[TreeShapes.Part.LOWER_SLAB.ordinal()].getBlock().asItem());
        ITEMS.add(parts[TreeShapes.Part.LOWER_NORTH.ordinal()].getBlock().asItem());
    }

    private static Block registerFinish(String name, Block full, Block baseSlab, Block baseStairs, Width width) {
        Block logBlock = register(name + "_log_" + width.suffix, key -> log(width, properties(full, key)));
        register(name + "_slab_" + width.suffix, key -> new Slab(width, properties(baseSlab, key)));
        register(name + "_stairs_" + width.suffix, key -> new Stairs(full, width, properties(baseStairs, key)));
        return logBlock;
    }

    private static Block register(String id, Function<ResourceKey<Block>, Block> factory) {
        var key = ResourceKey.create(Registries.BLOCK, Stratafront.id(id));
        return WoodParts.register(key, factory.apply(key), ITEMS);
    }

    private static Block log(Width width, Properties properties) {
        return width.blocks < 1 ? new BranchLog(width, properties) : new Log(width, properties);
    }

    static boolean isSizedLog(BlockState state) {
        return state.getBlock() instanceof Log;
    }

    private static Properties properties(Block source, ResourceKey<Block> key) {
        return Properties.ofFullCopy(source).setId(key);
    }

    public static boolean extendsPastCell(BlockState state) {
        return state.getBlock() instanceof Sized sized && sized.width().blocks > 1;
    }

    private interface Sized {
        Width width();
    }

    enum Width {
        WIDE("15", 1.5), LARGE("125", 1.25), SMALL("075", 0.75), THIN("05", 0.5);

        private final String suffix;
        final double blocks;
        private final VoxelShape[] logs = new VoxelShape[Axis.values().length];

        Width(String suffix, double blocks) {
            this.suffix = suffix;
            this.blocks = blocks;
            double edge = (1 - blocks) / 2;
            double verticalInset = Math.max(0, edge);
            logs[Axis.X.ordinal()] = Shapes.box(0, verticalInset, edge, 1, 1 - verticalInset, 1 - edge);
            logs[Axis.Y.ordinal()] = Shapes.box(edge, 0, edge, 1 - edge, 1, 1 - edge);
            logs[Axis.Z.ordinal()] = Shapes.box(edge, verticalInset, 0, 1 - edge, 1 - verticalInset, 1);
        }

        private VoxelShape scaleFootprint(VoxelShape shape) {
            VoxelShape scaled = Shapes.empty();
            for (var box : shape.toAabbs()) {
                scaled = Shapes.or(scaled, Shapes.box(scale(box.minX), box.minY, scale(box.minZ),
                    scale(box.maxX), box.maxY, scale(box.maxZ)));
            }
            return scaled;
        }

        private double scale(double coordinate) {
            return 0.5 + (coordinate - 0.5) * blocks;
        }
    }

    static class Log extends RotatedPillarBlock implements Sized {
        private final Width width;

        Log(Width width, Properties properties) {
            super(properties);
            this.width = width;
        }

        @Override public Width width() { return width; }

        @Override
        protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
            return width.logs[state.getValue(AXIS).ordinal()];
        }
    }

    private static final class Slab extends SlabBlock implements Sized {
        private final Width width;
        private final Function<BlockState, VoxelShape> shapes;

        private Slab(Width width, Properties properties) {
            super(properties);
            this.width = width;
            shapes = getShapeForEachState(state -> width.scaleFootprint(
                super.getShape(state, EmptyBlockGetter.INSTANCE, BlockPos.ZERO, CollisionContext.empty())), WATERLOGGED);
        }

        @Override public Width width() { return width; }

        @Override
        protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
            return shapes.apply(state);
        }
    }

    private static final class Stairs extends StairBlock implements Sized {
        private final Width width;
        private final Function<BlockState, VoxelShape> shapes;

        private Stairs(Block full, Width width, Properties properties) {
            super(full.defaultBlockState(), properties);
            this.width = width;
            shapes = getShapeForEachState(state -> width.scaleFootprint(
                super.getShape(state, EmptyBlockGetter.INSTANCE, BlockPos.ZERO, CollisionContext.empty())), WATERLOGGED);
        }

        @Override public Width width() { return width; }

        @Override
        protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
            return shapes.apply(state);
        }
    }
}
