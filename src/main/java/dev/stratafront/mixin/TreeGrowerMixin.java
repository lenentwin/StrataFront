package dev.stratafront.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.stratafront.trees.GrownTrees;
import dev.stratafront.world.StrataGenerator;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.grower.TreeGrower;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.feature.ConfiguredFeature;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(TreeGrower.class)
abstract class TreeGrowerMixin {
    @Unique
    private static final String STRATAFRONT_PLACE = "Lnet/minecraft/world/level/levelgen/feature/ConfiguredFeature;place("
        + "Lnet/minecraft/world/level/WorldGenLevel;Lnet/minecraft/world/level/chunk/ChunkGenerator;"
        + "Lnet/minecraft/util/RandomSource;Lnet/minecraft/core/BlockPos;)Z";

    @WrapOperation(method = "growTree", at = @At(value = "INVOKE", target = STRATAFRONT_PLACE, ordinal = 0))
    private boolean stratafront$placeMegaTree(ConfiguredFeature<?, ?> feature, WorldGenLevel level,
        ChunkGenerator generator, RandomSource random, BlockPos origin, Operation<Boolean> original) {
        return stratafront$place(true, feature, level, generator, random, origin, original);
    }

    @WrapOperation(method = "growTree", at = @At(value = "INVOKE", target = STRATAFRONT_PLACE, ordinal = 1))
    private boolean stratafront$placeTree(ConfiguredFeature<?, ?> feature, WorldGenLevel level,
        ChunkGenerator generator, RandomSource random, BlockPos origin, Operation<Boolean> original) {
        return stratafront$place(false, feature, level, generator, random, origin, original);
    }

    @Unique
    private boolean stratafront$place(boolean mega, ConfiguredFeature<?, ?> feature, WorldGenLevel level,
        ChunkGenerator generator, RandomSource random, BlockPos origin, Operation<Boolean> original) {
        if (generator instanceof StrataGenerator && level instanceof ServerLevel serverLevel) {
            Boolean planted = GrownTrees.place((TreeGrower) (Object) this, mega, feature, serverLevel, generator, random, origin);
            if (planted != null) return planted;
        }
        return original.call(feature, level, generator, random, origin);
    }
}
