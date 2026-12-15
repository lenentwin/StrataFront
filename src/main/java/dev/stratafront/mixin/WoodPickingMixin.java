package dev.stratafront.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import dev.stratafront.trees.SizedWoodParts;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(BlockGetter.class)
public interface WoodPickingMixin {
    // Targets BlockGetter.clip's per-cell visitor lambda (Intermediary method_17743 on 1.21.x).
    @ModifyReturnValue(method = "method_17743", at = @At("RETURN"), remap = false)
    private BlockHitResult stratafront$pickWoodOverhang(BlockHitResult hit, ClipContext context, BlockPos cell) {
        BlockGetter getter = (BlockGetter) this;
        if (!(getter instanceof Level level)) return hit;

        Vec3 from = context.getFrom();
        Vec3 to = context.getTo();
        double fromX = from.x, fromY = from.y, fromZ = from.z;
        double dirX = to.x - fromX, dirY = to.y - fromY, dirZ = to.z - fromZ;
        double nearest = hit == null ? Double.POSITIVE_INFINITY : from.distanceToSqr(hit.getLocation());
        // The clipped segment bounds each candidate, so a later cell cannot hide a nearer regular block.
        BlockPos.MutableBlockPos owner = null;
        int cellX = cell.getX(), cellY = cell.getY(), cellZ = cell.getZ();
        double x = cellX, y = cellY, z = cellZ;
        for (int dx = -1; dx <= 1; dx++) {
            double minX = x + (dx > 0 ? 0.75 : 0);
            double maxX = x + (dx < 0 ? 0.25 : 1);
            for (int dz = -1; dz <= 1; dz++) {
                if (dx == 0 && dz == 0) continue;
                double minZ = z + (dz > 0 ? 0.75 : 0);
                double maxZ = z + (dz < 0 ? 0.25 : 1);
                if (!stratafront$segmentIntersectsBox(fromX, fromY, fromZ, dirX, dirY, dirZ,
                    minX, y, minZ, maxX, y + 1, maxZ)) continue;
                if (owner == null) owner = new BlockPos.MutableBlockPos();
                owner.set(cellX + dx, cellY, cellZ + dz);
                if (!level.hasChunkAt(owner)) continue;
                var state = level.getBlockState(owner);
                if (!SizedWoodParts.extendsPastCell(state)) continue;
                var shape = context.getBlockShape(state, level, owner);
                var candidate = shape.clip(from, to, owner.immutable());
                if (candidate == null) continue;
                Vec3 point = candidate.getLocation();
                if (point.x < minX - 1e-7 || point.x > maxX + 1e-7
                    || point.y < y - 1e-7 || point.y > y + 1 + 1e-7
                    || point.z < minZ - 1e-7 || point.z > maxZ + 1e-7) continue;
                double distance = from.distanceToSqr(point);
                if (distance < nearest) {
                    nearest = distance;
                    hit = candidate;
                }
            }
        }
        return hit;
    }

    @Unique
    private static boolean stratafront$segmentIntersectsBox(double fromX, double fromY, double fromZ,
                                                            double dirX, double dirY, double dirZ,
                                                            double minX, double minY, double minZ,
                                                            double maxX, double maxY, double maxZ) {
        double tMin = 0.0;
        double tMax = 1.0;

        if (Math.abs(dirX) < 1e-12) {
            if (fromX < minX || fromX > maxX) return false;
        } else {
            double inv = 1.0 / dirX;
            double t1 = (minX - fromX) * inv;
            double t2 = (maxX - fromX) * inv;
            if (t1 > t2) { double tmp = t1; t1 = t2; t2 = tmp; }
            if (t1 > tMin) tMin = t1;
            if (t2 < tMax) tMax = t2;
            if (tMin > tMax) return false;
        }

        if (Math.abs(dirY) < 1e-12) {
            if (fromY < minY || fromY > maxY) return false;
        } else {
            double inv = 1.0 / dirY;
            double t1 = (minY - fromY) * inv;
            double t2 = (maxY - fromY) * inv;
            if (t1 > t2) { double tmp = t1; t1 = t2; t2 = tmp; }
            if (t1 > tMin) tMin = t1;
            if (t2 < tMax) tMax = t2;
            if (tMin > tMax) return false;
        }

        if (Math.abs(dirZ) < 1e-12) {
            if (fromZ < minZ || fromZ > maxZ) return false;
        } else {
            double inv = 1.0 / dirZ;
            double t1 = (minZ - fromZ) * inv;
            double t2 = (maxZ - fromZ) * inv;
            if (t1 > t2) { double tmp = t1; t1 = t2; t2 = tmp; }
            if (t1 > tMin) tMin = t1;
            if (t2 < tMax) tMax = t2;
            if (tMin > tMax) return false;
        }

        return true;
    }
}
