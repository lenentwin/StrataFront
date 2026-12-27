package dev.stratafront.world;

import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BooleanProperty;

/** Only liquids explicitly placed with this saved property are quiescent. */
public final class CaveLiquids {
    public static final BooleanProperty STATIC = BooleanProperty.create("stratafront_static");
    private CaveLiquids() {}
    
    public static BlockState water() {
        BlockState base = Blocks.WATER.defaultBlockState();
        return base.hasProperty(STATIC) ? base.setValue(STATIC, true) : base;
    }

    public static BlockState lava() {
        BlockState base = Blocks.LAVA.defaultBlockState();
        return base.hasProperty(STATIC) ? base.setValue(STATIC, true) : base;
    }
}
