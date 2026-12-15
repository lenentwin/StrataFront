package dev.stratafront.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import dev.stratafront.world.StrataGenerator;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.biome.Climate;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(MinecraftServer.class)
abstract class MinecraftServerSpawnMixin {
    @WrapOperation(
        method = "setInitialSpawn",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/world/level/biome/Climate$Sampler;findSpawnPosition()Lnet/minecraft/core/BlockPos;"
        )
    )
    private static BlockPos stratafront$useStrataOrigin(Climate.Sampler sampler, Operation<BlockPos> original,
                                                        @Local(argsOnly = true) ServerLevel level) {
        if (level.getChunkSource().getGenerator() instanceof StrataGenerator strata) {
            return strata.getOrigin(level.getChunkSource().randomState()).getWorldPosition();
        }
        return original.call(sampler);
    }
}
