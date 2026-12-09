package dev.stratafront.mixin;

import dev.stratafront.client.AtlasScreen;
import dev.stratafront.world.StrataGenerator;
import net.minecraft.client.gui.screens.worldselection.PresetEditor;
import net.minecraft.client.gui.screens.worldselection.WorldCreationUiState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(WorldCreationUiState.class)
abstract class WorldCreationUiMixin {
    @Inject(method = "getPresetEditor", at = @At("HEAD"), cancellable = true)
    private void stratafront$atlas(CallbackInfoReturnable<PresetEditor> callback) {
        WorldCreationUiState state = (WorldCreationUiState) (Object) this;
        if (state.getSettings().selectedDimensions().overworld() instanceof StrataGenerator) {
            callback.setReturnValue((parent, context) -> new AtlasScreen(parent, context));
        }
    }
}
