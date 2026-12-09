package dev.stratafront.mixin;

import dev.stratafront.world.SeededSampler;
import net.minecraft.world.level.biome.Climate;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

@Mixin(Climate.Sampler.class)
abstract class ClimateSamplerMixin implements SeededSampler {
    @Unique
    private long stratafront$seed;

    @Override
    public long stratafront$getSeed() {
        return stratafront$seed;
    }

    @Override
    public void stratafront$setSeed(long seed) {
        stratafront$seed = seed;
    }
}
