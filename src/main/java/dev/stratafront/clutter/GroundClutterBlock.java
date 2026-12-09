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
import net.minecraft.world.level.block.SimpleWaterloggedBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * Stackable, zero-collision, waterloggable 3D ground clutter (pebbles 1-8, twigs/pinecones/seashells 1-4).
 * Visual layout & rotation variety (12 random states per count) is driven by blockstate weighted variants.
 */
public abstract class GroundClutterBlock extends Block implements SimpleWaterloggedBlock {
    public static final IntegerProperty COUNT_8 = IntegerProperty.create("count", 1, 8);
    public static final IntegerProperty COUNT_4 = IntegerProperty.create("count", 1, 4);
    public static final BooleanProperty WATERLOGGED = BlockStateProperties.WATERLOGGED;

    private static final VoxelShape SHAPE_LOW = Block.box(1.0, 0.0, 1.0, 15.0, 2.0, 15.0);
    private static final VoxelShape SHAPE_MID = Block.box(1.0, 0.0, 1.0, 15.0, 3.0, 15.0);

    protected GroundClutterBlock(Properties properties) {
        super(properties);
        registerDefaultState(stateDefinition.any()
            .setValue(countProperty(), 1)
            .setValue(WATERLOGGED, false));
    }

    public abstract IntegerProperty countProperty();

    public abstract int maxCount();

    public BlockState withCount(int count, boolean waterlogged) {
        int clamped = Math.clamp(count, 1, maxCount());
        return defaultBlockState()
            .setValue(countProperty(), clamped)
            .setValue(WATERLOGGED, waterlogged);
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(countProperty(), WATERLOGGED);
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return state.getValue(countProperty()) >= 5 ? SHAPE_MID : SHAPE_LOW;
    }

    @Override
    protected boolean canBeReplaced(BlockState state, BlockPlaceContext context) {
        if (context.getItemInHand().is(asItem())) {
            return !context.isSecondaryUseActive() && state.getValue(countProperty()) < maxCount();
        }
        return super.canBeReplaced(state, context);
    }

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        BlockState existing = context.getLevel().getBlockState(context.getClickedPos());
        if (existing.is(this)) {
            int next = Math.min(maxCount(), existing.getValue(countProperty()) + 1);
            return existing.setValue(countProperty(), next);
        }
        FluidState fluid = context.getLevel().getFluidState(context.getClickedPos());
        boolean wet = fluid.is(Fluids.WATER) && fluid.isSource();
        return defaultBlockState()
            .setValue(countProperty(), 1)
            .setValue(WATERLOGGED, wet);
    }

    @Override
    protected boolean canSurvive(BlockState state, LevelReader level, BlockPos pos) {
        BlockPos below = pos.below();
        return Block.canSupportCenter(level, below, Direction.UP);
    }

    @Override
    protected FluidState getFluidState(BlockState state) {
        return state.getValue(WATERLOGGED) ? Fluids.WATER.getSource(false) : super.getFluidState(state);
    }

    @Override
    protected BlockState updateShape(BlockState state, LevelReader level, ScheduledTickAccess ticks, BlockPos pos,
                                     Direction direction, BlockPos neighbor, BlockState neighborState, RandomSource random) {
        if (state.getValue(WATERLOGGED)) {
            ticks.scheduleTick(pos, Fluids.WATER, Fluids.WATER.getTickDelay(level));
        }
        if (direction == Direction.DOWN && !canSurvive(state, level, pos)) {
            return (state.getValue(WATERLOGGED) ? Blocks.WATER : Blocks.AIR).defaultBlockState();
        }
        return super.updateShape(state, level, ticks, pos, direction, neighbor, neighborState, random);
    }

    public static final class Pebbles extends GroundClutterBlock {
        public Pebbles(Properties properties) {
            super(properties);
        }

        @Override
        public IntegerProperty countProperty() {
            return COUNT_8;
        }

        @Override
        public int maxCount() {
            return 8;
        }
    }

    public static final class Scatter4 extends GroundClutterBlock {
        public Scatter4(Properties properties) {
            super(properties);
        }

        @Override
        public IntegerProperty countProperty() {
            return COUNT_4;
        }

        @Override
        public int maxCount() {
            return 4;
        }
    }
}
