package dev.stratafront.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.stratafront.Stratafront;
import dev.stratafront.client.CreateWorldPresets;
import java.util.function.Function;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.worldselection.CreateWorldCallback;
import net.minecraft.client.gui.screens.worldselection.CreateWorldScreen;
import net.minecraft.client.gui.screens.worldselection.WorldCreationContextMapper;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.WorldLoader;
import net.minecraft.world.level.levelgen.WorldGenSettings;
import net.minecraft.world.level.levelgen.presets.WorldPreset;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Makes StrataFront ({@code stratafront_wgo:overworld}) the default world type when creating
 * a new singleplayer world, without altering Recreate World or flat test worlds.
 */
@Mixin(CreateWorldScreen.class)
abstract class CreateWorldScreenMixin {
    @WrapOperation(
        method = "openFresh(Lnet/minecraft/client/Minecraft;Ljava/lang/Runnable;Lnet/minecraft/client/gui/screens/worldselection/CreateWorldCallback;)V",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/gui/screens/worldselection/CreateWorldScreen;openCreateWorldScreen(Lnet/minecraft/client/Minecraft;Ljava/lang/Runnable;Ljava/util/function/Function;Lnet/minecraft/client/gui/screens/worldselection/WorldCreationContextMapper;Lnet/minecraft/resources/ResourceKey;Lnet/minecraft/client/gui/screens/worldselection/CreateWorldCallback;)V"
        )
    )
    private static void stratafront$defaultToStrataFront(
        Minecraft minecraft,
        Runnable onClose,
        Function<WorldLoader.DataLoadContext, WorldGenSettings> worldGenSettingsGetter,
        WorldCreationContextMapper mapper,
        ResourceKey<WorldPreset> defaultWorldPreset,
        CreateWorldCallback callback,
        Operation<Void> original
    ) {
        Function<WorldLoader.DataLoadContext, WorldGenSettings> strataSettings =
            dataLoadContext -> CreateWorldPresets.defaultWorldGenSettings(dataLoadContext, worldGenSettingsGetter);
        original.call(minecraft, onClose, strataSettings, mapper, Stratafront.PRESET, callback);
    }
}
