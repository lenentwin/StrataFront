package dev.stratafront.mixin;

import dev.stratafront.trees.GrownTrees;
import dev.stratafront.world.StrataGenerator;
import net.minecraft.world.level.levelgen.feature.FeaturePlaceContext;
import net.minecraft.world.level.levelgen.feature.TreeFeature;
import net.minecraft.world.level.levelgen.feature.configurations.TreeConfiguration;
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
    private void stratafront$replaceWorldGenTree(FeaturePlaceContext<TreeConfiguration> context,
                                                 CallbackInfoReturnable<Boolean> cir) {
        if (!(context.chunkGenerator() instanceof StrataGenerator)) return;
        Boolean placed = GrownTrees.placeWorldGen(
            context.config(), context.level(), context.chunkGenerator(), context.random(), context.origin());
        if (placed != null) {
            cir.setReturnValue(placed);
        }
    }
}
