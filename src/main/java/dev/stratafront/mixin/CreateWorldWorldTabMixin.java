package dev.stratafront.mixin;

import com.llamalad7.mixinextras.sugar.Local;
import dev.stratafront.client.CreateWorldPresets;
import net.minecraft.client.gui.layouts.GridLayout;
import net.minecraft.client.gui.screens.worldselection.CreateWorldScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Places the 6 ready-made StrataFront preset buttons directly beneath World Type / Customize
 * on the World tab of CreateWorldScreen without requiring players to enter the Atlas screen.
 */
@Mixin(targets = "net.minecraft.client.gui.screens.worldselection.CreateWorldScreen$WorldTab")
abstract class CreateWorldWorldTabMixin {
    @Inject(
        method = "<init>",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/gui/layouts/GridLayout$RowHelper;addChild(Lnet/minecraft/client/gui/layouts/LayoutElement;)Lnet/minecraft/client/gui/layouts/LayoutElement;",
            ordinal = 1,
            shift = At.Shift.AFTER
        )
    )
    private void stratafront$addWorldTabPresetGrid(
        CreateWorldScreen screen,
        CallbackInfo ci,
        @Local GridLayout.RowHelper rowHelper
    ) {
        rowHelper.addChild(CreateWorldPresets.createWorldTabPresetGrid(screen.getUiState()), 2);
    }
}
