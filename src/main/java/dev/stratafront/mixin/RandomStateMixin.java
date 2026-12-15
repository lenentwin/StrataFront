package dev.stratafront.mixin;

import dev.stratafront.world.SeededSampler;
import net.minecraft.core.HolderGetter;
import net.minecraft.world.level.biome.Climate;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.synth.NormalNoise;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(RandomState.class)
abstract class RandomStateMixin implements SeededSampler {
    @Shadow
    @Final
    private Climate.Sampler sampler;

    @Unique
    private long stratafront$seed;

    @Inject(method = "<init>", at = @At("RETURN"))
    private void stratafront$recordSeed(NoiseGeneratorSettings settings,
                                        HolderGetter<NormalNoise.NoiseParameters> noises,
                                        long seed, CallbackInfo ci) {
        this.stratafront$seed = seed;
        ((SeededSampler) (Object) this.sampler).stratafront$setSeed(seed);
    }

    @Override
    public long stratafront$getSeed() {
        return stratafront$seed;
    }

    @Override
    public void stratafront$setSeed(long seed) {
        this.stratafront$seed = seed;
    }
}
