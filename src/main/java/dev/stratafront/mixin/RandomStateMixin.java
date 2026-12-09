package dev.stratafront.mixin;

import dev.stratafront.world.SeededSampler;
import net.minecraft.world.level.biome.Climate;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.densityfunction.SamplerContext;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(RandomState.class)
abstract class RandomStateMixin {
    @Shadow
    public abstract long seed();

    @Inject(method = "createClimateSampler", at = @At("RETURN"))
    private void stratafront$recordSeed(SamplerContext context, CallbackInfoReturnable<Climate.Sampler> callback) {
        ((SeededSampler) (Object) callback.getReturnValue()).stratafront$setSeed(seed());
    }
}
