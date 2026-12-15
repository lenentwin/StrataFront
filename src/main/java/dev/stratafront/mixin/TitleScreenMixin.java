package dev.stratafront.mixin;

import dev.stratafront.client.StrataWelcomeScreen;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Open the StrataFront welcome & companion-mod screen once on TitleScreen launch
 * (skipped if permanently dismissed and no incompatible Overworld generator is loaded).
 */
@Mixin(TitleScreen.class)
public abstract class TitleScreenMixin {
    @Inject(method = "init", at = @At("TAIL"))
    private void stratafront$showWelcomeOnce(CallbackInfo ci) {
        TitleScreen self = (TitleScreen) (Object) this;
        StrataWelcomeScreen welcome = StrataWelcomeScreen.onTitleScreen(self);
        if (welcome != null) {
            Minecraft mc = Minecraft.getInstance();
            mc.execute(() -> mc.gui.setScreen(welcome));
        }
    }
}
