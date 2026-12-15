package dev.stratafront.mixin;

import dev.stratafront.Stratafront;
import dev.stratafront.client.AtlasScreen;
import dev.stratafront.world.StrataGenerator;
import java.util.Optional;
import net.minecraft.client.gui.screens.worldselection.PresetEditor;
import net.minecraft.client.gui.screens.worldselection.WorldCreationContext;
import net.minecraft.client.gui.screens.worldselection.WorldCreationUiState;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.levelgen.presets.WorldPreset;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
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

    @Inject(method = "findPreset", at = @At("RETURN"), cancellable = true)
    private static void stratafront$fallbackToNormalIfAbsent(
        WorldCreationContext context,
        Optional<ResourceKey<WorldPreset>> presetKey,
        CallbackInfoReturnable<Optional<Holder<WorldPreset>>> callback
    ) {
        if (callback.getReturnValue().isEmpty()
            && presetKey.filter(Stratafront.PRESET::equals).isPresent()) {
            Optional<Holder<WorldPreset>> normal = context.worldgenLoadContext()
                .lookup(Registries.WORLD_PRESET)
                .flatMap(lookup -> lookup.get(WorldPresets.NORMAL))
                .map(holder -> holder);
            if (normal.isPresent()) {
                callback.setReturnValue(normal);
            }
        }
    }
}
