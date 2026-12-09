package dev.stratafront.world;

import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BooleanProperty;

/** Only liquids explicitly placed with this saved property are quiescent. */
public final class CaveLiquids {
    public static final BooleanProperty STATIC = BooleanProperty.create("stratafront_static");
    private CaveLiquids() {}
    
    public static BlockState water() {
        return Blocks.WATER.defaultBlockState().setValue(STATIC, true);
    }

    public static BlockState lava() {
        return Blocks.LAVA.defaultBlockState().setValue(STATIC, true);
    }
}
