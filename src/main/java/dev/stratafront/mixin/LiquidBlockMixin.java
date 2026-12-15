package dev.stratafront.mixin;

import dev.stratafront.world.RiverWater;
import dev.stratafront.world.CaveLiquids;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(LiquidBlock.class)
abstract class LiquidBlockMixin extends Block {
    private LiquidBlockMixin(Properties properties) {
        super(properties);
    }

    @Inject(method = "<init>", at = @At("TAIL"))
    private void stratafront$ordinaryWaterByDefault(CallbackInfo callback) {
        if (defaultBlockState().hasProperty(RiverWater.GENERATED)) {
            registerDefaultState(defaultBlockState().setValue(RiverWater.GENERATED, false));
        }
        if (defaultBlockState().hasProperty(CaveLiquids.STATIC)) {
            registerDefaultState(defaultBlockState().setValue(CaveLiquids.STATIC, false));
        }
    }

    @Inject(method = "createBlockStateDefinition", at = @At("TAIL"))
    private void stratafront$trackGeneratedWater(StateDefinition.Builder<Block, BlockState> builder, CallbackInfo callback) {
        var key = ((BlockPropertiesAccessor) (Object) properties()).stratafront$id();
        if (key != null && key.location().equals(ResourceLocation.withDefaultNamespace("water"))) {
            builder.add(RiverWater.GENERATED, CaveLiquids.STATIC);
        } else if (key != null && key.location().equals(ResourceLocation.withDefaultNamespace("lava"))) {
            builder.add(CaveLiquids.STATIC);
        }
    }
}
