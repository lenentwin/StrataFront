package dev.stratafront.client.mixin;

import dev.stratafront.client.RegionalAtmosphere;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.world.attribute.EnvironmentAttributeSystem.Builder;
import net.minecraft.world.level.ColorResolver;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(ClientLevel.class)
abstract class RegionalAtmosphereClientLevelMixin {
    @Shadow
    @Final
    private ClientPacketListener connection;
    @Unique
    private RegionalAtmosphere.Context stratafront$atmosphere;

    @Inject(method = "addEnvironmentAttributeLayers", at = @At("RETURN"), require = 0)
    private void stratafront$atmosphereLayers(Builder builder, CallbackInfoReturnable<Builder> cir) {
        this.stratafront$atmosphere = RegionalAtmosphere.attach((ClientLevel)(Object)this, this.connection, cir.getReturnValue());
    }

    @ModifyVariable(method = "calculateBlockTint", at = @At("HEAD"), argsOnly = true, ordinal = 0, require = 0)
    private ColorResolver stratafront$atmosphereTint(ColorResolver resolver) {
        RegionalAtmosphere.Context ctx = this.stratafront$atmosphere;
        return ctx == null ? resolver : ctx.resolver(resolver);
    }
}
