package dev.stratafront.mixin;

import dev.stratafront.world.StrataHeightBypass;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.Constant;
import org.spongepowered.asm.mixin.injection.ModifyConstant;

/** Keeps horizontal world bounds cleanly within 24-bit packed {@link net.minecraft.core.BlockPos} X/Z range (±8M). */
@Mixin(Level.class)
abstract class LevelHorizontalBoundsMixin {
    @ModifyConstant(method = "isInWorldBoundsHorizontal", constant = @Constant(intValue = 30000000), require = 0)
    private static int stratafront$clampPositiveBound(int original) {
        return StrataHeightBypass.SAFE_HORIZONTAL_LIMIT;
    }

    @ModifyConstant(method = "isInWorldBoundsHorizontal", constant = @Constant(intValue = -30000000), require = 0)
    private static int stratafront$clampNegativeBound(int original) {
        return -StrataHeightBypass.SAFE_HORIZONTAL_LIMIT;
    }
}
