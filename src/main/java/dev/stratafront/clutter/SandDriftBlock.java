package dev.stratafront.clutter;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.ScheduledTickAccess;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * Connected, wind-blown layered sand drift ("Песочная насыпь") for smooth organic beach-to-grass transitions.
 * Seamlessly connects horizontally to neighboring SandDriftBlock, Sand, and Sandstone blocks across N/E/S/W.
 */
public final class SandDriftBlock extends Block {
    public static final IntegerProperty LAYERS = IntegerProperty.create("layers", 1, 3);
    public static final BooleanProperty NORTH = BlockStateProperties.NORTH;
    public static final BooleanProperty EAST = BlockStateProperties.EAST;
    public static final BooleanProperty SOUTH = BlockStateProperties.SOUTH;
    public static final BooleanProperty WEST = BlockStateProperties.WEST;

    private static final VoxelShape[] SHAPES = {
        Block.box(0.0, 0.0, 0.0, 16.0, 2.0, 16.0),
        Block.box(0.0, 0.0, 0.0, 16.0, 4.0, 16.0),
        Block.box(0.0, 0.0, 0.0, 16.0, 6.0, 16.0)
    };

    public SandDriftBlock(Properties properties) {
        super(properties);
        registerDefaultState(stateDefinition.any()
            .setValue(LAYERS, 1)
            .setValue(NORTH, false)
            .setValue(EAST, false)
            .setValue(SOUTH, false)
            .setValue(WEST, false));
    }

    public static boolean connectsTo(BlockState state) {
        return state.getBlock() instanceof SandDriftBlock
            || state.is(Blocks.SAND)
            || state.is(Blocks.SANDSTONE)
            || state.is(Blocks.SMOOTH_SANDSTONE)
            || state.is(Blocks.RED_SAND);
    }

    public BlockState withState(int layers, boolean north, boolean east, boolean south, boolean west) {
        return defaultBlockState()
            .setValue(LAYERS, Math.clamp(layers, 1, 3))
            .setValue(NORTH, north)
            .setValue(EAST, east)
            .setValue(SOUTH, south)
            .setValue(WEST, west);
    }

    public BlockState connectedState(BlockGetter level, BlockPos pos, int layers) {
        return withState(
            layers,
            connectsTo(level.getBlockState(pos.north())),
            connectsTo(level.getBlockState(pos.east())),
            connectsTo(level.getBlockState(pos.south())),
            connectsTo(level.getBlockState(pos.west()))
        );
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(LAYERS, NORTH, EAST, SOUTH, WEST);
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return SHAPES[state.getValue(LAYERS) - 1];
    }

    @Override
    protected boolean canBeReplaced(BlockState state, BlockPlaceContext context) {
        if (context.getItemInHand().is(asItem())) {
            return !context.isSecondaryUseActive() && state.getValue(LAYERS) < 3;
        }
        return state.getValue(LAYERS) == 1 && super.canBeReplaced(state, context);
    }

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        BlockPos pos = context.getClickedPos();
        BlockState existing = context.getLevel().getBlockState(pos);
        int layers = existing.is(this) ? Math.min(3, existing.getValue(LAYERS) + 1) : 1;
        return connectedState(context.getLevel(), pos, layers);
    }

    @Override
    protected boolean canSurvive(BlockState state, LevelReader level, BlockPos pos) {
        return Block.canSupportCenter(level, pos.below(), Direction.UP);
    }

    @Override
    protected BlockState updateShape(BlockState state, LevelReader level, ScheduledTickAccess ticks, BlockPos pos,
                                     Direction direction, BlockPos neighbor, BlockState neighborState, RandomSource random) {
        if (direction == Direction.DOWN && !canSurvive(state, level, pos)) {
            return Blocks.AIR.defaultBlockState();
        }
        return switch (direction) {
            case NORTH -> state.setValue(NORTH, connectsTo(neighborState));
            case EAST -> state.setValue(EAST, connectsTo(neighborState));
            case SOUTH -> state.setValue(SOUTH, connectsTo(neighborState));
            case WEST -> state.setValue(WEST, connectsTo(neighborState));
            default -> state;
        };
    }
}
