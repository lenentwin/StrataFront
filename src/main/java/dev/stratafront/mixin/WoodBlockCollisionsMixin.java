package dev.stratafront.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.stratafront.trees.SizedWoodParts;
import net.minecraft.core.Cursor3D;
import net.minecraft.world.level.BlockCollisions;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(BlockCollisions.class)
abstract class WoodBlockCollisionsMixin {
    // Allow 3D corner neighbors to reach the state check so >1x wood overhangs still collide on corners.
    @WrapOperation(method = "computeNext", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/core/Cursor3D;getNextType()I"))
    private int stratafront$allowCornerOverhang(Cursor3D cursor, Operation<Integer> original) {
        int type = original.call(cursor);
        return type == 3 ? 2 : type;
    }

    // Vanilla already checks one cell beyond the entity's box, but skips diagonal cells for most blocks.
    @WrapOperation(method = "computeNext", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/world/level/block/state/BlockState;is(Lnet/minecraft/world/level/block/Block;)Z"))
    private boolean stratafront$includeWideWood(BlockState state, Block block, Operation<Boolean> original) {
        return original.call(state, block) || SizedWoodParts.extendsPastCell(state);
    }
}
