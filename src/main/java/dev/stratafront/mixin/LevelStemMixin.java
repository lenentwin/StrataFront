package dev.stratafront.mixin;

import dev.stratafront.world.StrataGenerator;
import dev.stratafront.world.eb.EbChunkGenerator;
import net.minecraft.core.Holder;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.level.dimension.LevelStem;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(LevelStem.class)
abstract class LevelStemMixin {
    @Inject(method = "<init>", at = @At("RETURN"))
    private void stratafront$bindBounds(Holder<DimensionType> type, ChunkGenerator generator, CallbackInfo ci) {
        if (generator instanceof StrataGenerator stratafront) {
            // Holder may still be unbound during parallel RegistryDataLoader world_preset decoding;
            // bindDimensionHolder binds immediately if ready, or resolves lazily once bound.
            stratafront.bindDimensionHolder(type);
        } else if (generator instanceof EbChunkGenerator ebGen) {
            ebGen.bindDimensionHolder(type);
        }
    }
}
