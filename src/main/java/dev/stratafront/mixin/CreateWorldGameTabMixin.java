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
 * Adds a compact 210x20 StrataFront preset selector button on the first (Game) tab of
 * CreateWorldScreen so players can switch presets without even switching tabs or opening Customize.
 */
@Mixin(targets = "net.minecraft.client.gui.screens.worldselection.CreateWorldScreen$GameTab")
abstract class CreateWorldGameTabMixin {
    @Inject(
        method = "<init>",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/gui/layouts/GridLayout$RowHelper;addChild(Lnet/minecraft/client/gui/layouts/LayoutElement;)Lnet/minecraft/client/gui/layouts/LayoutElement;",
            ordinal = 0,
            shift = At.Shift.AFTER
        )
    )
    private void stratafront$addGameTabPresetButton(
        CreateWorldScreen screen,
        CallbackInfo ci,
        @Local GridLayout.RowHelper rowHelper
    ) {
        rowHelper.addChild(CreateWorldPresets.createGameTabPresetButton(screen.getUiState()));
    }
}
