package dev.stratafront.mixin;

import dev.stratafront.client.StrataWelcomeScreen;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Show a local compatibility notice only when a possible conflict is detected.
 */
@Mixin(TitleScreen.class)
public abstract class TitleScreenMixin {
    @Inject(method = "init", at = @At("TAIL"))
    private void stratafront$showWelcomeOnce(CallbackInfo ci) {
        TitleScreen self = (TitleScreen) (Object) this;
        StrataWelcomeScreen notice = StrataWelcomeScreen.noticeFor(self);
        if (notice != null) {
            Minecraft mc = Minecraft.getInstance();
            mc.execute(() -> mc.gui.setScreen(notice));
        }
    }
}
