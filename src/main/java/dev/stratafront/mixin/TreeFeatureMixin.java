package dev.stratafront.mixin;

import dev.stratafront.trees.GrownTrees;
import dev.stratafront.world.StrataGenerator;
import net.minecraft.core.BlockPos;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.feature.TreeFeature;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Replaces vanilla worldgen/structure TreeFeature placements (e.g. village oak, spruce, pine, acacia trees
 * and abandoned camp trees) inside StrataFront worlds with StrataFront's custom procedural trees.
 */
@Mixin(TreeFeature.class)
abstract class TreeFeatureMixin {
    @Inject(method = "place", at = @At("HEAD"), cancellable = true)
    private void stratafront$replaceWorldGenTree(WorldGenLevel level, ChunkGenerator generator,
                                                 RandomSource random, BlockPos origin,
                                                 CallbackInfoReturnable<Boolean> cir) {
        if (!(generator instanceof StrataGenerator)) return;
        Boolean placed = GrownTrees.placeWorldGen((TreeFeature) (Object) this, level, generator, random, origin);
        if (placed != null) {
            cir.setReturnValue(placed);
        }
    }
}
