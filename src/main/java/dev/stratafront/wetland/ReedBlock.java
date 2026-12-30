package dev.stratafront.wetland;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.ScheduledTickAccess;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.BonemealSource;
import net.minecraft.world.level.block.BonemealableBlock;
import net.minecraft.world.level.block.SimpleWaterloggedBlock;
import net.minecraft.world.level.block.VegetationBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

final class ReedBlock extends VegetationBlock implements SimpleWaterloggedBlock, BonemealableBlock {
    static final int MAX_COUNT = 4;
    static final int STYLE_COUNT = 12; // 3 layout variants * 4 Y rotations (0, 90, 180, 270)
    static final IntegerProperty PART = IntegerProperty.create("part", 0, 2);
    static final IntegerProperty COUNT = IntegerProperty.create("count", 1, MAX_COUNT);
    static final IntegerProperty STYLE = IntegerProperty.create("style", 0, STYLE_COUNT - 1);
    private static final VoxelShape YOUNG = Block.box(2, 0, 2, 14, 14, 14);
    private static final VoxelShape FULL = Block.box(1.5, 0, 1.5, 14.5, 16, 14.5);

    ReedBlock(Properties properties) {
        super(properties);
        registerDefaultState(stateDefinition.any()
            .setValue(BlockStateProperties.AGE_2, 0)
            .setValue(BlockStateProperties.WATERLOGGED, false)
            .setValue(PART, 0)
            .setValue(COUNT, 1)
            .setValue(STYLE, 0));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(BlockStateProperties.AGE_2, BlockStateProperties.WATERLOGGED, PART, COUNT, STYLE);
    }

    static int styleFor(int x, int z) {
        long h = x * 0x9e3779b97f4a7c15L ^ z * 0xd1b54a32d192ed03L;
        h = (h ^ (h >>> 30)) * 0xbf58476d1ce4e5b9L;
        h = (h ^ (h >>> 27)) * 0x94d049bb133111ebL;
        h ^= (h >>> 31);
        return Math.floorMod(h, STYLE_COUNT);
    }

    @Override
    protected boolean mayPlaceOn(BlockState ground, BlockGetter level, BlockPos pos) {
        return suitableSediment(ground);
    }

    static boolean suitableSediment(BlockState ground) {
        // Strictly tag-free so LOD worker threads (SGVK/DH/Voxy) never touch Holder$Reference.tags
        return ground.is(Blocks.GRASS_BLOCK) || ground.is(Blocks.DIRT) || ground.is(Blocks.COARSE_DIRT)
            || ground.is(Blocks.PODZOL) || ground.is(Blocks.ROOTED_DIRT) || ground.is(Blocks.MOSS_BLOCK)
            || ground.is(Blocks.PALE_MOSS_BLOCK) || ground.is(Blocks.MYCELIUM)
            || ground.is(Blocks.CLAY) || ground.is(Blocks.MUD)
            || ground.is(Blocks.GRAVEL) || ground.is(Blocks.SAND) || ground.is(Blocks.RED_SAND)
            || ground.is(Blocks.MUDDY_MANGROVE_ROOTS);
    }

    @Override
    protected boolean canSurvive(BlockState state, LevelReader level, BlockPos pos) {
        int part = state.getValue(PART);
        if (part != 0) {
            BlockState support = level.getBlockState(pos.below());
            return support.is(this) && support.getValue(PART) == part - 1;
        }
        return state.getValue(BlockStateProperties.WATERLOGGED)
            && !level.getFluidState(pos.above()).is(Fluids.WATER)
            && super.canSurvive(state, level, pos);
    }

    @Override
    protected boolean canBeReplaced(BlockState state, BlockPlaceContext context) {
        if (!context.isSecondaryUseActive()
            && context.getItemInHand().is(asItem())
            && state.getValue(COUNT) < MAX_COUNT) {
            return true;
        }
        return super.canBeReplaced(state, context);
    }

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        BlockPos pos = context.getClickedPos();
        BlockState existing = context.getLevel().getBlockState(pos);
        if (existing.is(this)) {
            int nextCount = Math.min(MAX_COUNT, existing.getValue(COUNT) + 1);
            return existing.setValue(COUNT, nextCount);
        }
        FluidState at = context.getLevel().getFluidState(pos);
        return defaultBlockState()
            .setValue(BlockStateProperties.WATERLOGGED, at.is(Fluids.WATER) && at.isSource())
            .setValue(COUNT, 1)
            .setValue(STYLE, styleFor(pos.getX(), pos.getZ()));
    }

    @Override
    public void setPlacedBy(Level level, BlockPos pos, BlockState state, LivingEntity placer, ItemStack stack) {
        super.setPlacedBy(level, pos, state, placer, stack);
        if (level.isClientSide()) return;
        int count = state.getValue(COUNT);
        int age = state.getValue(BlockStateProperties.AGE_2);
        BlockPos root = pos.below(state.getValue(PART));
        BlockState rootState = level.getBlockState(root);
        int style = rootState.is(this) ? rootState.getValue(STYLE) : state.getValue(STYLE);
        for (int i = 0; i <= age; i++) {
            BlockPos segPos = root.above(i);
            BlockState seg = level.getBlockState(segPos);
            if (seg.is(this) && seg.getValue(PART) == i
                && (seg.getValue(COUNT) != count || seg.getValue(STYLE) != style)) {
                level.setBlock(segPos, seg.setValue(COUNT, count).setValue(STYLE, style), Block.UPDATE_ALL);
            }
        }
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return state.getValue(BlockStateProperties.AGE_2) == 0 ? YOUNG : FULL;
    }

    @Override
    protected FluidState getFluidState(BlockState state) {
        return state.getValue(BlockStateProperties.WATERLOGGED) ? Fluids.WATER.getSource(false) : super.getFluidState(state);
    }

    @Override
    protected BlockState updateShape(BlockState state, LevelReader level, ScheduledTickAccess ticks, BlockPos pos,
        Direction direction, BlockPos neighbor, BlockState neighborState, RandomSource random) {
        boolean wet = state.getValue(BlockStateProperties.WATERLOGGED);
        if (wet) ticks.scheduleTick(pos, Fluids.WATER, Fluids.WATER.getTickDelay(level));
        int part = state.getValue(PART);
        if ((direction == Direction.DOWN || direction == Direction.UP && part == 0)
            && !canSurvive(state, level, pos)) {
            return (wet ? Blocks.WATER : Blocks.AIR).defaultBlockState();
        }
        // Always inherit exact layout variant + rotation and clump count from the lower segment
        if (direction == Direction.DOWN && part > 0 && neighborState.is(this)) {
            int belowStyle = neighborState.getValue(STYLE);
            int belowCount = neighborState.getValue(COUNT);
            if (state.getValue(STYLE) != belowStyle || state.getValue(COUNT) != belowCount) {
                state = state.setValue(STYLE, belowStyle).setValue(COUNT, belowCount);
            }
        }
        int age = state.getValue(BlockStateProperties.AGE_2);
        if (direction == Direction.UP) {
            if (neighborState.is(this) && neighborState.getValue(PART) == part + 1) {
                int aboveAge = neighborState.getValue(BlockStateProperties.AGE_2);
                if (aboveAge >= part && aboveAge != age) {
                    return state.setValue(BlockStateProperties.AGE_2, aboveAge);
                }
            } else if (part < age) {
                return state.setValue(BlockStateProperties.AGE_2, part);
            }
        }
        return super.updateShape(state, level, ticks, pos, direction, neighbor, neighborState, random);
    }

    @Override
    protected boolean isRandomlyTicking(BlockState state) {
        return state.getValue(PART) == 0 && state.getValue(BlockStateProperties.AGE_2) < 2;
    }

    @Override
    protected void randomTick(BlockState state, ServerLevel level, BlockPos pos, RandomSource random) {
        if (state.getValue(BlockStateProperties.WATERLOGGED) && random.nextInt(5) == 0) grow(level, pos, state);
    }

    @Override
    public boolean isValidBonemealTarget(LevelReader level, BlockPos pos, BlockState state, BonemealSource source) {
        BlockPos rootPos = pos.below(state.getValue(PART));
        BlockState root = level.getBlockState(rootPos);
        return root.is(this) && root.getValue(PART) == 0
            && (canGrow(level, rootPos, root) || root.getValue(COUNT) < MAX_COUNT);
    }

    @Override
    public boolean isBonemealSuccess(Level level, RandomSource random, BlockPos pos, BlockState state, BonemealSource source) {
        return true;
    }

    @Override
    public void performBonemeal(ServerLevel level, RandomSource random, BlockPos pos, BlockState state, BonemealSource source) {
        BlockPos root = pos.below(state.getValue(PART));
        BlockState rootState = level.getBlockState(root);
        if (!rootState.is(this) || rootState.getValue(PART) != 0) return;
        if (canGrow(level, root, rootState)) {
            grow(level, root, rootState);
        } else if (rootState.getValue(COUNT) < MAX_COUNT) {
            int nextCount = rootState.getValue(COUNT) + 1;
            int age = rootState.getValue(BlockStateProperties.AGE_2);
            int style = rootState.getValue(STYLE);
            for (int i = 0; i <= age; i++) {
                BlockPos segPos = root.above(i);
                BlockState seg = level.getBlockState(segPos);
                if (seg.is(this) && seg.getValue(PART) == i) {
                    level.setBlock(segPos, seg.setValue(COUNT, nextCount).setValue(STYLE, style), Block.UPDATE_ALL);
                }
            }
        }
    }

    private static boolean canGrow(LevelReader level, BlockPos pos, BlockState state) {
        int age = state.getValue(BlockStateProperties.AGE_2);
        if (age >= 2 || !state.getValue(BlockStateProperties.WATERLOGGED)) return false;
        BlockPos newTip = pos.above(age + 1);
        if (level.isOutsideBuildHeight(newTip.getY()) || !level.getBlockState(newTip).isAir()) return false;
        for (int i = 1; i <= age; i++) {
            BlockState existing = level.getBlockState(pos.above(i));
            if (!existing.isAir() && !existing.is(state.getBlock())) return false;
        }
        return true;
    }

    private static void grow(ServerLevel level, BlockPos pos, BlockState state) {
        if (!canGrow(level, pos, state)) return;
        int age = state.getValue(BlockStateProperties.AGE_2);
        int count = state.getValue(COUNT);
        int style = state.getValue(STYLE);
        for (int i = 0; i <= age + 1; i++) {
            level.setBlock(pos.above(i), segment(state.getBlock(), age + 1, i, count, style), Block.UPDATE_ALL);
        }
    }

    static BlockState segment(Block plant, int age, int part) {
        return segment(plant, age, part, 1, 0);
    }

    static BlockState segment(Block plant, int age, int part, int count) {
        return segment(plant, age, part, count, 0);
    }

    static BlockState segment(Block plant, int age, int part, int count, int style) {
        return plant.defaultBlockState()
            .setValue(BlockStateProperties.AGE_2, Math.clamp(age, 0, 2))
            .setValue(PART, Math.clamp(part, 0, 2))
            .setValue(BlockStateProperties.WATERLOGGED, part == 0)
            .setValue(COUNT, Math.clamp(count, 1, MAX_COUNT))
            .setValue(STYLE, Math.floorMod(style, STYLE_COUNT));
    }
}
