package dev.stratafront.mixin;

import dev.stratafront.client.StrataWelcomeScreen;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Client-only mixin that presents {@link StrataWelcomeScreen} once on startup
 * unless the user permanently dismissed it.
 */
@Mixin(TitleScreen.class)
public abstract class TitleScreenMixin {
    @Inject(method = "init", at = @At("TAIL"))
    private void stratafront$showWelcomeOnce(CallbackInfo ci) {
        if (StrataWelcomeScreen.shouldShowOnTitleScreen()) {
            Minecraft mc = Minecraft.getInstance();
            TitleScreen self = (TitleScreen) (Object) this;
            mc.execute(() -> mc.gui.setScreen(new StrataWelcomeScreen(self)));
        }
    }
}
