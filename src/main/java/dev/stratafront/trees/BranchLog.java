package dev.stratafront.trees;

import java.util.function.Function;
import java.util.function.UnaryOperator;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Direction.Axis;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.ScheduledTickAccess;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

final class BranchLog extends SizedWoodParts.Log {
    private static final BooleanProperty[] CONNECTIONS = {
        BooleanProperty.create("branch_a"), BooleanProperty.create("branch_b"),
        BooleanProperty.create("branch_c"), BooleanProperty.create("branch_d")
    };
    private static final BooleanProperty END_NEG = BooleanProperty.create("end_neg");
    private static final BooleanProperty END_POS = BooleanProperty.create("end_pos");
    // Socket order also defines the multipart model conditions for each axis.
    private static final Direction[][] SIDES = {
        {Direction.DOWN, Direction.NORTH, Direction.UP, Direction.SOUTH},
        {Direction.NORTH, Direction.EAST, Direction.SOUTH, Direction.WEST},
        {Direction.DOWN, Direction.EAST, Direction.UP, Direction.WEST}
    };
    private static final Direction[][] ENDS = {
        {Direction.WEST, Direction.EAST},
        {Direction.DOWN, Direction.UP},
        {Direction.NORTH, Direction.SOUTH}
    };
    private final Function<BlockState, VoxelShape> shapes;

    BranchLog(SizedWoodParts.Width width, Properties properties) {
        super(width, properties);
        var state = defaultBlockState().setValue(END_NEG, true).setValue(END_POS, true);
        for (var connection : CONNECTIONS) state = state.setValue(connection, false);
        registerDefaultState(state);
        shapes = getShapeForEachState(this::shape);
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        super.createBlockStateDefinition(builder);
        builder.add(CONNECTIONS);
        builder.add(END_NEG, END_POS);
    }

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        BlockState state = super.getStateForPlacement(context);
        return refreshAll(state, context.getLevel(), context.getClickedPos());
    }

    @Override
    protected BlockState updateShape(BlockState state, LevelReader level, ScheduledTickAccess ticks, BlockPos pos,
                                     Direction side, BlockPos neighborPos, BlockState neighbor, RandomSource random) {
        // Update ONLY the socket facing the changed neighbor so precomputed v4 explicitSockets on
        // untouched faces are never wiped by nearby leaf decay, snow, torches, or parallel branches.
        Direction[] ends = ends(state);
        BooleanProperty prop;
        boolean isEnd;
        if (side == ends[0]) {
            prop = END_NEG;
            isEnd = true;
        } else if (side == ends[1]) {
            prop = END_POS;
            isEnd = true;
        } else {
            int idx = socket(sides(state), side);
            if (idx < 0) {
                return state;
            }
            prop = CONNECTIONS[idx];
            isEnd = false;
        }

        boolean wasConnected = state.getValue(prop);
        boolean nowConnected = wasConnected
            ? supportsExistingConnection(neighbor, side, isEnd)
            : connectsOnNewNeighbor(neighbor, side, isEnd);
        if (nowConnected == wasConnected) {
            return state;
        }
        BlockState updated = state.setValue(prop, nowConnected);
        if (!nowConnected && !hasAnySocket(updated)) {
            return updated.setValue(END_NEG, true).setValue(END_POS, true);
        }
        return updated;
    }

    private static boolean hasAnySocket(BlockState state) {
        if (state.getValue(END_NEG) || state.getValue(END_POS)) {
            return true;
        }
        for (BooleanProperty connection : CONNECTIONS) {
            if (state.getValue(connection)) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasSocketToward(BlockState branchState, Direction dir) {
        Direction[] ends = ends(branchState);
        if (dir == ends[0]) return branchState.getValue(END_NEG);
        if (dir == ends[1]) return branchState.getValue(END_POS);
        int idx = socket(sides(branchState), dir);
        return idx >= 0 && branchState.getValue(CONNECTIONS[idx]);
    }

    private static boolean supportsExistingConnection(BlockState neighbor, Direction side, boolean isEnd) {
        if (neighbor.isAir()) return false;
        if (neighbor.getBlock() instanceof BranchLog
            || SizedWoodParts.isSizedLog(neighbor)
            || neighbor.is(BlockTags.LOGS)
            || neighbor.is(Blocks.MANGROVE_ROOTS)) {
            return true;
        }
        return isEnd && (neighbor.is(BlockTags.LEAVES) || (side == Direction.DOWN && neighbor.isSolid()));
    }

    private static boolean connectsOnNewNeighbor(BlockState neighbor, Direction side, boolean isEnd) {
        if (neighbor.isAir()) return false;
        if (neighbor.getBlock() instanceof BranchLog) {
            // Only connect to a neighbor BranchLog that actually points a socket back into us
            // (prevents parallel v4 branches from welding sideways on neighbor updates).
            return hasSocketToward(neighbor, side.getOpposite());
        }
        if (isEnd) {
            if (SizedWoodParts.isSizedLog(neighbor) || neighbor.is(BlockTags.LOGS) || neighbor.is(Blocks.MANGROVE_ROOTS)) {
                return true;
            }
            return side == Direction.DOWN && neighbor.isSolid();
        }
        return neighbor.getOptionalValue(AXIS).orElse(null) == side.getAxis()
            && (SizedWoodParts.isSizedLog(neighbor) || neighbor.is(BlockTags.LOGS));
    }

    private static BlockState refreshAll(BlockState state, LevelReader level, BlockPos pos) {
        Direction[] sides = sides(state);
        boolean anySide = false;
        for (int i = 0; i < sides.length; i++) {
            Direction side = sides[i];
            boolean connected = pointsInto(level.getBlockState(pos.relative(side)), side);
            state = state.setValue(CONNECTIONS[i], connected);
            anySide |= connected;
        }
        Direction[] ends = ends(state);
        boolean neg = supportsAxialEnd(level.getBlockState(pos.relative(ends[0])), ends[0]);
        boolean posEnd = supportsAxialEnd(level.getBlockState(pos.relative(ends[1])), ends[1]);
        if (!anySide && !neg && !posEnd) {
            return state.setValue(END_NEG, true).setValue(END_POS, true);
        }
        return state.setValue(END_NEG, neg).setValue(END_POS, posEnd);
    }

    private static boolean supportsAxialEnd(BlockState neighbor, Direction side) {
        if (neighbor.isAir()) return false;
        if (neighbor.getBlock() instanceof BranchLog || SizedWoodParts.isSizedLog(neighbor)
            || neighbor.is(BlockTags.LOGS) || neighbor.is(BlockTags.LEAVES)) return true;
        return side == Direction.DOWN && neighbor.isSolid();
    }

    private static boolean pointsInto(BlockState neighbor, Direction side) {
        if (neighbor.getBlock() instanceof BranchLog) return true;
        return neighbor.getOptionalValue(AXIS).orElse(null) == side.getAxis()
            && (SizedWoodParts.isSizedLog(neighbor) || neighbor.is(BlockTags.LOGS));
    }

    @Override
    protected BlockState rotate(BlockState state, Rotation rotation) {
        return remap(state, super.rotate(state, rotation), rotation::rotate);
    }

    @Override
    protected BlockState mirror(BlockState state, Mirror mirror) {
        return remap(state, state, mirror::mirror);
    }

    private static BlockState remap(BlockState previous, BlockState transformed, UnaryOperator<Direction> transform) {
        Direction[] from = sides(previous);
        Direction[] to = sides(transformed);
        for (int i = 0; i < from.length; i++) {
            int socket = socket(to, transform.apply(from[i]));
            transformed = transformed.setValue(CONNECTIONS[socket], previous.getValue(CONNECTIONS[i]));
        }
        Direction[] oldEnds = ends(previous);
        Direction[] newEnds = ends(transformed);
        Direction mappedNeg = transform.apply(oldEnds[0]);
        boolean negVal = previous.getValue(END_NEG);
        boolean posVal = previous.getValue(END_POS);
        if (mappedNeg == newEnds[0]) {
            transformed = transformed.setValue(END_NEG, negVal).setValue(END_POS, posVal);
        } else {
            transformed = transformed.setValue(END_NEG, posVal).setValue(END_POS, negVal);
        }
        return transformed;
    }

    private static Direction[] sides(BlockState state) {
        return SIDES[state.getValue(AXIS).ordinal()];
    }

    private static Direction[] ends(BlockState state) {
        return ENDS[state.getValue(AXIS).ordinal()];
    }

    private static int socket(Direction[] sides, Direction side) {
        for (int i = 0; i < sides.length; i++) {
            if (sides[i] == side) return i;
        }
        return -1;
    }

    static BlockState withConnections(BlockState state, int localDirMask, int rotation) {
        if (!(state.getBlock() instanceof BranchLog)) return state;
        int rotatedMask = rotateDirMask(localDirMask, rotation & 3);
        Direction[] sides = sides(state);
        boolean anySide = false;
        for (int i = 0; i < sides.length; i++) {
            boolean connected = (rotatedMask & (1 << sides[i].ordinal())) != 0;
            state = state.setValue(CONNECTIONS[i], connected);
            anySide |= connected;
        }
        Direction[] ends = ends(state);
        boolean neg = (rotatedMask & (1 << ends[0].ordinal())) != 0;
        boolean posEnd = (rotatedMask & (1 << ends[1].ordinal())) != 0;
        if (anySide || neg || posEnd) {
            state = state.setValue(END_NEG, neg).setValue(END_POS, posEnd);
        }
        return state;
    }

    private static int rotateDirMask(int mask, int rotation) {
        if (rotation == 0) return mask;
        int result = mask & ((1 << Direction.DOWN.ordinal()) | (1 << Direction.UP.ordinal()));
        for (Direction dir : Direction.Plane.HORIZONTAL) {
            if ((mask & (1 << dir.ordinal())) != 0) {
                Direction turned = dir;
                for (int r = 0; r < rotation; r++) turned = turned.getClockWise();
                result |= 1 << turned.ordinal();
            }
        }
        return result;
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return shapes.apply(state);
    }

    private VoxelShape shape(BlockState state) {
        double edge = (1 - width().blocks) / 2;
        double far = 1 - edge;
        var shape = Shapes.box(edge, edge, edge, far, far, far);
        Direction[] ends = ends(state);
        if (state.getValue(END_NEG)) shape = Shapes.or(shape, arm(ends[0], edge, far));
        if (state.getValue(END_POS)) shape = Shapes.or(shape, arm(ends[1], edge, far));
        Direction[] sides = sides(state);
        for (int i = 0; i < sides.length; i++) {
            if (state.getValue(CONNECTIONS[i])) shape = Shapes.or(shape, arm(sides[i], edge, far));
        }
        return shape;
    }

    private static VoxelShape arm(Direction side, double edge, double far) {
        Axis axis = side.getAxis();
        boolean positive = side.getAxisDirection() == Direction.AxisDirection.POSITIVE;
        double start = positive ? far : 0;
        double end = positive ? 1 : edge;
        return Shapes.box(axis == Axis.X ? start : edge, axis == Axis.Y ? start : edge, axis == Axis.Z ? start : edge,
            axis == Axis.X ? end : far, axis == Axis.Y ? end : far, axis == Axis.Z ? end : far);
    }
}
