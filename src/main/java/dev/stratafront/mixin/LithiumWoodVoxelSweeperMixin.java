package dev.stratafront.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.Constant;
import org.spongepowered.asm.mixin.injection.ModifyConstant;

@Pseudo
@Mixin(targets = "net.caffeinemc.mods.lithium.common.entity.movement.ChunkAwareBlockCollisionSweeperVoxelShape", remap = false)
abstract class LithiumWoodVoxelSweeperMixin {
    @ModifyConstant(method = "computeNext", constant = @Constant(intValue = 3), remap = false)
    private int stratafront$allowCornerCheck(int original) {
        return 4;
    }
}
