package dev.stratafront.mixin;

import dev.stratafront.world.StrataHeightBypass;
import net.minecraft.core.BlockPos;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.Constant;
import org.spongepowered.asm.mixin.injection.ModifyConstant;

/**
 * Expands {@link BlockPos#PACKED_Y_LENGTH} from 12 bits (±2032) to 16 bits (±32,752) by trading 2 horizontal bits
 * per axis (X/Z stays ±8,388,608 blocks). {@link net.minecraft.world.level.dimension.DimensionType} derives its
 * {@code BITS_FOR_Y}, {@code Y_SIZE}, {@code MIN_Y}, {@code MAX_Y}, and codecs directly from {@code PACKED_Y_LENGTH}.
 */
@Mixin(BlockPos.class)
abstract class BlockPosHeightMixin {
    @ModifyConstant(method = "<clinit>", constant = @Constant(intValue = 30000000))
    private static int stratafront$expandPackedYBits(int original) {
        return StrataHeightBypass.PACKED_HORIZONTAL_BOUND;
    }
}
