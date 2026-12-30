package dev.stratafront.clutter;

import java.util.function.BooleanSupplier;
import net.minecraft.ReportedException;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.ScheduledTickAccess;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.status.ChunkStatus;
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

    static final class Links {
        private Links() {}

        static boolean atRim(int x, int z) {
            return (x & 15) == 0 || (x & 15) == 15 || (z & 15) == 0 || (z & 15) == 15;
        }

        static boolean joins(boolean sameLevel, boolean air, BooleanSupplier sandBelow) {
            return sameLevel || (air && sandBelow.getAsBoolean());
        }

        // A ChunkAccess masks x/z to local coordinates. Never let a position wrap
        // onto the opposite edge. For live placement/shape updates do not load chunks.
        private static BlockGetter available(BlockGetter view, BlockPos pos) {
            if (view instanceof ChunkAccess chunk) return chunk.getPos().contains(pos) ? chunk : null;
            if (view instanceof Level level) {
                return level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
            }
            if (view instanceof LevelReader reader) {
                int cx = pos.getX() >> 4;
                int cz = pos.getZ() >> 4;
                if (!reader.hasChunk(cx, cz)) return null;
                try {
                    return reader.getChunk(cx, cz, ChunkStatus.EMPTY, false);
                } catch (ReportedException | IllegalStateException e) {
                    return null;
                }
            }
            return view;
        }

        private static boolean isSand(BlockState state) {
            return state.is(Blocks.SAND) || state.is(Blocks.RED_SAND);
        }

        static boolean at(BlockGetter view, BlockPos neighbor) {
            BlockGetter column = available(view, neighbor);
            return column != null && at(column, neighbor, column.getBlockState(neighbor));
        }

        static boolean at(BlockGetter view, BlockPos neighbor, BlockState state) {
            return joins(connectsTo(state), state.isAir(), () -> {
                BlockGetter column = available(view, neighbor);
                return column != null && isSand(column.getBlockState(neighbor.below()));
            });
        }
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
            Links.at(level, pos.north()),
            Links.at(level, pos.east()),
            Links.at(level, pos.south()),
            Links.at(level, pos.west())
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
            case NORTH -> state.setValue(NORTH, Links.at(level, neighbor, neighborState));
            case EAST -> state.setValue(EAST, Links.at(level, neighbor, neighborState));
            case SOUTH -> state.setValue(SOUTH, Links.at(level, neighbor, neighborState));
            case WEST -> state.setValue(WEST, Links.at(level, neighbor, neighborState));
            default -> state;
        };
    }
}
