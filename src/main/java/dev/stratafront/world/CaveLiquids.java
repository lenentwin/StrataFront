package dev.stratafront.world;

import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.material.Fluids;

/** Only liquids explicitly placed with this saved property are quiescent. */
public final class CaveLiquids {
    public static final BooleanProperty STATIC = BooleanProperty.create("stratafront_static");
    private CaveLiquids() {}

    public static BlockState water() {
        BlockState base = Blocks.WATER.defaultBlockState();
        return base.hasProperty(STATIC) ? base.setValue(STATIC, true) : base;
    }

    public static BlockState flowingWater(int level, boolean falling) {
        BlockState state = Fluids.WATER.getFlowing(level, falling).createLegacyBlock();
        return state.hasProperty(STATIC) ? state.setValue(STATIC, true) : state;
    }

    public static BlockState lava() {
        BlockState base = Blocks.LAVA.defaultBlockState();
        return base.hasProperty(STATIC) ? base.setValue(STATIC, true) : base;
    }
}
