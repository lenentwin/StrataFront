package dev.stratafront.mixin;

import dev.stratafront.client.FieldAtlasScreen;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Observe client notifications only. No cancelling, block reads, terrain work or rendering. */
@Mixin(ClientLevel.class)
abstract class FieldPathChangeMixin {
    @Inject(method = "setBlocksDirty", at = @At("HEAD"))
    private void stratafront$markPath(BlockPos pos, BlockState before, BlockState after, CallbackInfo ci) {
        var mc = Minecraft.getInstance();
        if (mc != null && mc.isSameThread() && mc.level == (Object) this && mc.gui.screen() instanceof FieldAtlasScreen map)
            map.markFieldChange(pos, !before.isAir() && after.isAir());
    }
}
