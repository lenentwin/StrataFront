package dev.stratafront.world;

import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BooleanProperty;

/** Saved on vanilla water blocks placed by the terrain generator. */
public final class RiverWater {
    public static final BooleanProperty GENERATED = BooleanProperty.create("stratafront_river_source");

    private RiverWater() {
    }

    public static boolean generated(BlockState state) {
        return state.hasProperty(GENERATED) && state.getValue(GENERATED);
    }
}
