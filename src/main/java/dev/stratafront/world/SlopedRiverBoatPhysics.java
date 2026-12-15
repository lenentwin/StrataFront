package dev.stratafront.world;

import dev.stratafront.terrain.BoatHydrology;
import dev.stratafront.terrain.BoatHydrology.WaterEnvelope;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.vehicle.Boat;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FlowingFluid;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.AABB;

/**
 * Minecraft level adapter for {@link BoatHydrology}.
 * Samples actual water surface height across a boat's footprint using only synchronized client/server
 * block and fluid states, with {@code hasChunkAt} guards for C2ME and chunk-boundary safety.
 */
public final class SlopedRiverBoatPhysics {
    private SlopedRiverBoatPhysics() {}

    public static WaterEnvelope sample(Boat boat, boolean wasInWater) {
        Level level = boat.level();
        AABB bb = boat.getBoundingBox();
        int minX = Mth.floor(bb.minX);
        int maxX = Mth.floor(bb.maxX - 1.0e-7);
        int minZ = Mth.floor(bb.minZ);
        int maxZ = Mth.floor(bb.maxZ - 1.0e-7);
        int scanBottom = Mth.floor(bb.minY) - 1;
        int scanTop = Mth.floor(bb.maxY) + 1;

        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        BlockPos.MutableBlockPos abovePos = new BlockPos.MutableBlockPos();

        boolean hasCustom = false;
        boolean hasFalling = false;
        boolean deeplySubmerged = false;
        double weightedSum = 0.0;
        double totalArea = 0.0;
        double minSurf = Double.POSITIVE_INFINITY;
        double maxSurf = Double.NEGATIVE_INFINITY;

        for (int bx = minX; bx <= maxX; bx++) {
            double ox = Math.min(bb.maxX, bx + 1.0) - Math.max(bb.minX, bx);
            if (ox <= 1.0e-6) continue;
            for (int bz = minZ; bz <= maxZ; bz++) {
                double oz = Math.min(bb.maxZ, bz + 1.0) - Math.max(bb.minZ, bz);
                if (oz <= 1.0e-6) continue;

                pos.set(bx, scanBottom, bz);
                if (!level.hasChunkAt(pos)) continue;

                for (int by = scanTop; by >= scanBottom; by--) {
                    pos.set(bx, by, bz);
                    FluidState fluid = level.getFluidState(pos);
                    if (!fluid.is(FluidTags.WATER)) continue;

                    BlockState state = level.getBlockState(pos);
                    boolean falling = isFallingWater(fluid);
                    boolean custom = !falling && isCustomRiverWater(state);

                    if (by == scanTop) {
                        abovePos.set(bx, by + 1, bz);
                        if (level.getFluidState(abovePos).is(FluidTags.WATER)) {
                            deeplySubmerged = true;
                        }
                    }

                    double surfaceY = by + (double) fluid.getOwnHeight();
                    double area = ox * oz;
                    weightedSum += surfaceY * area;
                    totalArea += area;
                    if (surfaceY < minSurf) minSurf = surfaceY;
                    if (surfaceY > maxSurf) maxSurf = surfaceY;
                    if (custom) hasCustom = true;
                    if (falling) hasFalling = true;
                    break;
                }
            }
        }

        return BoatHydrology.summarize(hasCustom, hasFalling, deeplySubmerged, weightedSum, totalArea,
            minSurf, maxSurf, bb.minY, bb.maxY, wasInWater);
    }

    public static boolean isCustomRiverWater(BlockState state) {
        return RiverWater.generated(state) || (state.hasProperty(CaveLiquids.STATIC) && state.getValue(CaveLiquids.STATIC));
    }

    private static boolean isFallingWater(FluidState fluid) {
        return fluid.hasProperty(FlowingFluid.FALLING) && fluid.getValue(FlowingFluid.FALLING);
    }
}
