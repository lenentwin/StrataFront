package dev.stratafront.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import dev.stratafront.trees.SizedWoodParts;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;

@Pseudo
@Mixin(targets = "net.caffeinemc.mods.lithium.common.entity.movement.ChunkAwareBlockCollisionSweeper", remap = false)
abstract class LithiumWoodCollisionsMixin {
    @ModifyReturnValue(method = "canInteractWithBlock", at = @At("RETURN"), remap = false, require = 0)
    private static boolean stratafront$allowWideWood(boolean original, BlockState state, int edgesHit) {
        if (edgesHit >= 3) return SizedWoodParts.extendsPastCell(state);
        return original || (edgesHit >= 1 && SizedWoodParts.extendsPastCell(state));
    }
}
