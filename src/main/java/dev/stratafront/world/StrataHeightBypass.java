package dev.stratafront.world;

import net.minecraft.nbt.CompoundTag;

/**
 * Runtime support for breaking Minecraft's vanilla {@code Y = [-2032 .. +2031]} (12-bit Y) ceiling.
 *
 * <p>By narrowing packed {@link net.minecraft.core.BlockPos} horizontal bits from 26 to 24 (±8,388,608 blocks X/Z),
 * packed Y expands from 12 bits to 16 bits, automatically raising {@link net.minecraft.world.level.dimension.DimensionType}
 * to {@code MIN_Y = -32,752}, {@code MAX_Y = +32,751}, {@code Y_SIZE = 65,504}.
 *
 * <p>Chunk NBT section Y coordinates inside {@code [-128..127]} continue to serialize as vanilla {@code ByteTag} for
 * 100% compatibility with existing worlds, while sections beyond {@code Y = 2032} or {@code Y = -2048} serialize
 * losslessly as {@code IntTag} and are read back via {@code getIntOr}.
 */
public final class StrataHeightBypass {
    /** Passed to {@code BlockPos.<clinit>} so {@code PACKED_HORIZONTAL_LENGTH = 24} and {@code PACKED_Y_LENGTH = 16}. */
    public static final int PACKED_HORIZONTAL_BOUND = 7_500_000;
    /** Safe world horizontal boundary inside 24-bit signed X/Z ({@code ±8,388,607}). */
    public static final int SAFE_HORIZONTAL_LIMIT = 8_000_000;
    /** Safe world border diameter matching {@code ±SAFE_HORIZONTAL_LIMIT}. */
    public static final double SAFE_BORDER_DIAMETER = SAFE_HORIZONTAL_LIMIT * 2.0;

    private StrataHeightBypass() {}

    // Leave room for StrataGenerator's 12 steps of 32 blocks and the containing chunk.
    public static final int SPAWN_LIMIT = SAFE_HORIZONTAL_LIMIT - 400;

    public static boolean withinHorizontalBounds(int x, int z) {
        return x >= -SAFE_HORIZONTAL_LIMIT && x < SAFE_HORIZONTAL_LIMIT
            && z >= -SAFE_HORIZONTAL_LIMIT && z < SAFE_HORIZONTAL_LIMIT;
    }

    public static int spawnCoordinate(double position) {
        return Math.clamp(Math.round(position), -SPAWN_LIMIT, SPAWN_LIMIT);
    }

    public static boolean fitsInVanillaSectionByte(int sectionY) {
        return sectionY >= Byte.MIN_VALUE && sectionY <= Byte.MAX_VALUE;
    }

    public static void putSectionY(CompoundTag sectionTag, String key, int sectionY) {
        if (fitsInVanillaSectionByte(sectionY)) {
            sectionTag.putByte(key, (byte) sectionY);
        } else {
            sectionTag.putInt(key, sectionY);
        }
    }
}
