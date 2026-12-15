package dev.stratafront.mixin;

import dev.stratafront.world.CaveLiquids;
import dev.stratafront.world.RiverWater;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.material.FlowingFluid;
import net.minecraft.world.level.material.Fluids;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(LiquidBlock.class)
abstract class LiquidBlockMixin extends Block {
    @Unique
    private static final ThreadLocal<FlowingFluid> STRATAFRONT_FLUID = new ThreadLocal<>();

    private LiquidBlockMixin(Properties properties) {
        super(properties);
    }

    @ModifyVariable(method = "<init>", at = @At("HEAD"), argsOnly = true)
    private static FlowingFluid stratafront$captureFluid(FlowingFluid fluid) {
        STRATAFRONT_FLUID.set(fluid);
        return fluid;
    }

    @Inject(method = "<init>", at = @At("TAIL"))
    private void stratafront$ordinaryWaterByDefault(CallbackInfo callback) {
        STRATAFRONT_FLUID.remove();
        if (defaultBlockState().hasProperty(RiverWater.GENERATED)) {
            registerDefaultState(defaultBlockState().setValue(RiverWater.GENERATED, false));
        }
        if (defaultBlockState().hasProperty(CaveLiquids.STATIC)) {
            registerDefaultState(defaultBlockState().setValue(CaveLiquids.STATIC, false));
        }
    }

    @Inject(method = "createBlockStateDefinition", at = @At("TAIL"))
    private void stratafront$trackGeneratedWater(StateDefinition.Builder<Block, BlockState> builder, CallbackInfo callback) {
        FlowingFluid fluid = STRATAFRONT_FLUID.get();
        if (fluid == Fluids.WATER) {
            builder.add(RiverWater.GENERATED, CaveLiquids.STATIC);
        } else if (fluid == Fluids.LAVA) {
            builder.add(CaveLiquids.STATIC);
        }
    }
}
