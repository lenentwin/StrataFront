package dev.stratafront.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import dev.stratafront.world.RiverWater;
import dev.stratafront.world.CaveLiquids;
import dev.stratafront.world.StrataGenerator;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.LevelAccessor;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FlowingFluid;
import net.minecraft.world.level.material.FluidState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(FlowingFluid.class)
abstract class FlowingFluidMixin {
    @Inject(method = "tick", at = @At("HEAD"), cancellable = true)
    private void stratafront$tickStillWater(ServerLevel level, BlockPos pos, BlockState block,
                                           FluidState fluid, CallbackInfo callback) {
        if (!(level.getChunkSource().getGenerator() instanceof StrataGenerator)) return;
        if (block.getValueOrElse(CaveLiquids.STATIC, false)) callback.cancel();
    }

    @Inject(method = "spreadTo", at = @At("HEAD"), cancellable = true)
    private void stratafront$preserveStaticSlopeWater(LevelAccessor level, BlockPos pos, BlockState targetState,
                                                      Direction direction, FluidState incoming, CallbackInfo callback) {
        if (level instanceof ServerLevel serverLevel
                && !(serverLevel.getChunkSource().getGenerator() instanceof StrataGenerator)) return;
        if (targetState.getValueOrElse(CaveLiquids.STATIC, false)) callback.cancel();
    }

    // The neighbor still contributes its normal fluid amount and can flow downhill.
    @WrapOperation(method = "getNewLiquid", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/world/level/material/FluidState;isSource()Z"))
    private boolean stratafront$eligibleNeighbor(FluidState fluid, Operation<Boolean> original,
                                                  @Local(ordinal = 1) BlockState neighbor) {
        return original.call(fluid) && !RiverWater.generated(neighbor);
    }

    @WrapOperation(method = "getNewLiquid", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/world/level/material/FlowingFluid;isSourceBlockOfThisType(Lnet/minecraft/world/level/material/FluidState;)Z"))
    private boolean stratafront$eligibleSupport(FlowingFluid flow, FluidState fluid, Operation<Boolean> original,
                                                 @Local(ordinal = 1) BlockState below) {
        return original.call(flow, fluid) && !RiverWater.generated(below);
    }
}
