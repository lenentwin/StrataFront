package dev.stratafront.client.mixin;

import dev.stratafront.client.RegionalAtmosphere;
import dev.stratafront.terrain.RegionalTintMath;
import net.minecraft.world.level.biome.Biome;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(Biome.class)
abstract class RegionalAtmosphereBiomeMixin {
    @Inject(method = "getGrassColor", at = @At("RETURN"), cancellable = true, require = 0)
    private void stratafront$steppeGrassTint(double x, double z, CallbackInfoReturnable<Integer> cir) {
        if (RegionalTintMath.isBiomeTintSuppressed()) {
            return;
        }
        int base = cir.getReturnValueI();
        int tinted = RegionalAtmosphere.tintGrassColor(x, z, base);
        if (tinted != base) {
            cir.setReturnValue(tinted);
        }
    }
}
