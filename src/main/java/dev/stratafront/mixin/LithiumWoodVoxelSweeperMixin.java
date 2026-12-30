package dev.stratafront.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Constant;
import org.spongepowered.asm.mixin.injection.ModifyConstant;
import org.spongepowered.asm.mixin.injection.Slice;

@Pseudo
@Mixin(targets = "net.caffeinemc.mods.lithium.common.entity.movement.ChunkAwareBlockCollisionSweeperVoxelShape", remap = false)
abstract class LithiumWoodVoxelSweeperMixin {
    @ModifyConstant(
        method = "computeNext()Lnet/minecraft/world/phys/shapes/VoxelShape;",
        constant = @Constant(intValue = 3),
        slice = @Slice(
            from = @At(
                value = "FIELD",
                target = "Lnet/caffeinemc/mods/lithium/common/entity/movement/ChunkAwareBlockCollisionSweeperVoxelShape;sectionOversizedBlocks:Z",
                remap = false
            ),
            to = @At(
                value = "INVOKE",
                target = "Lnet/caffeinemc/mods/lithium/common/entity/movement/ChunkAwareBlockCollisionSweeperVoxelShape;canInteractWithBlock(Lnet/minecraft/world/level/block/state/BlockState;I)Z",
                remap = false
            )
        ),
        remap = false,
        require = 0
    )
    private int stratafront$allowCornerCheck(int original) {
        return 4;
    }
}
