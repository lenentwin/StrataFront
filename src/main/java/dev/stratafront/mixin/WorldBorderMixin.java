package dev.stratafront.mixin;

import dev.stratafront.world.StrataHeightBypass;
import net.minecraft.world.level.border.WorldBorder;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Constant;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyConstant;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Caps {@link WorldBorder} radius ({@code ±8,000,000}) and diameter ({@code 16,000,000}) so the world border
 * stays cleanly inside StrataFront's 24-bit packed {@link net.minecraft.core.BlockPos} horizontal range.
 */
@Mixin(WorldBorder.class)
abstract class WorldBorderMixin {
    @ModifyConstant(
        method = "<init>(Lnet/minecraft/world/level/border/WorldBorder$Settings;)V",
        constant = @Constant(intValue = 29999984)
    )
    private int stratafront$capDefaultAbsoluteMaxSize(int original) {
        return Math.min(original, StrataHeightBypass.SAFE_HORIZONTAL_LIMIT);
    }

    @ModifyConstant(
        method = "<init>(Lnet/minecraft/world/level/border/WorldBorder$Settings;)V",
        constant = @Constant(doubleValue = 5.9999968E7D)
    )
    private double stratafront$capDefaultBorderDiameter(double original) {
        return Math.min(original, StrataHeightBypass.SAFE_BORDER_DIAMETER);
    }

    @ModifyVariable(method = "setAbsoluteMaxSize", at = @At("HEAD"), argsOnly = true, ordinal = 0)
    private int stratafront$clampSetAbsoluteMaxSize(int size) {
        return Math.min(size, StrataHeightBypass.SAFE_HORIZONTAL_LIMIT);
    }

    @Inject(method = "getAbsoluteMaxSize", at = @At("RETURN"), cancellable = true)
    private void stratafront$clampGetAbsoluteMaxSize(CallbackInfoReturnable<Integer> cir) {
        if (cir.getReturnValueI() > StrataHeightBypass.SAFE_HORIZONTAL_LIMIT) {
            cir.setReturnValue(StrataHeightBypass.SAFE_HORIZONTAL_LIMIT);
        }
    }

    @ModifyVariable(method = "setSize", at = @At("HEAD"), argsOnly = true, ordinal = 0)
    private double stratafront$clampSetSize(double size) {
        return Math.min(size, StrataHeightBypass.SAFE_BORDER_DIAMETER);
    }

    @ModifyVariable(method = "lerpSizeBetween", at = @At("HEAD"), argsOnly = true, ordinal = 0)
    private double stratafront$clampLerpFrom(double from) {
        return Math.min(from, StrataHeightBypass.SAFE_BORDER_DIAMETER);
    }

    @ModifyVariable(method = "lerpSizeBetween", at = @At("HEAD"), argsOnly = true, ordinal = 1)
    private double stratafront$clampLerpTo(double to) {
        return Math.min(to, StrataHeightBypass.SAFE_BORDER_DIAMETER);
    }

    @ModifyVariable(method = "setCenter", at = @At("HEAD"), argsOnly = true, ordinal = 0)
    private double stratafront$clampCenterX(double x) {
        return Math.clamp(x, (double) -StrataHeightBypass.SAFE_HORIZONTAL_LIMIT, (double) StrataHeightBypass.SAFE_HORIZONTAL_LIMIT);
    }

    @ModifyVariable(method = "setCenter", at = @At("HEAD"), argsOnly = true, ordinal = 1)
    private double stratafront$clampCenterZ(double z) {
        return Math.clamp(z, (double) -StrataHeightBypass.SAFE_HORIZONTAL_LIMIT, (double) StrataHeightBypass.SAFE_HORIZONTAL_LIMIT);
    }
}
