package dev.stratafront.mixin;

import net.minecraft.world.level.chunk.storage.SerializableChunkData;
import org.spongepowered.asm.mixin.Mixin;

/**
 * Marker mixin enabling {@link StratafrontMixinPlugin#postApply} to widen chunk section NBT {@code "Y"}
 * serialization/deserialization beyond signed {@code byte} range ({@code [-128..127]} sections = {@code [-2048..2031]}).
 */
@Mixin(SerializableChunkData.class)
abstract class SerializableChunkDataMixin {
}
