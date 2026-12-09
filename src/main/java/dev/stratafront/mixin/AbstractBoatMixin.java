package dev.stratafront.mixin;

import dev.stratafront.terrain.BoatHydrology;
import dev.stratafront.world.SlopedRiverBoatPhysics;
import net.minecraft.world.entity.vehicle.boat.AbstractBoat;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Adapts {@link AbstractBoat} (all vanilla boats, chest boats, and rafts) to StrataFront's 8-level sloped rivers
 * and {@code STATIC} water blocks while preserving 100% vanilla physics on ordinary lakes, oceans, and waterfalls.
 *
 * <p>Runs identically on both client and server (common mixin) using only synchronized block/fluid states so
 * multiplayer driver prediction and server validation stay in lockstep, and guards every lookup with
 * {@code hasChunkAt} for safe C2ME / chunk-boundary traversal.
 */
@Mixin(AbstractBoat.class)
abstract class AbstractBoatMixin {
    @Shadow private double waterLevel;
    @Shadow private AbstractBoat.Status status;
    @Shadow private AbstractBoat.Status oldStatus;
    @Shadow private float deltaRotation;
    @Shadow private double lastYd;

    @Unique
    private BoatHydrology.WaterEnvelope stratafront$riverEnvelope;

    @Inject(method = "getStatus", at = @At("HEAD"), cancellable = true)
    private void stratafront$customRiverStatus(CallbackInfoReturnable<AbstractBoat.Status> cir) {
        AbstractBoat self = (AbstractBoat) (Object) this;
        boolean wasInWater = this.oldStatus == AbstractBoat.Status.IN_WATER;
        BoatHydrology.WaterEnvelope env = SlopedRiverBoatPhysics.sample(self, wasInWater);
        if (BoatHydrology.shouldFloatOnCustomRiver(env)) {
            this.stratafront$riverEnvelope = env;
            this.waterLevel = env.effectiveSurfaceY();
            cir.setReturnValue(AbstractBoat.Status.IN_WATER);
        } else {
            this.stratafront$riverEnvelope = null;
        }
    }

    @Inject(method = "floatBoat", at = @At("HEAD"), cancellable = true)
    private void stratafront$smoothSlopedRiverBuoyancy(CallbackInfo ci) {
        BoatHydrology.WaterEnvelope env = this.stratafront$riverEnvelope;
        if (env == null || this.status != AbstractBoat.Status.IN_WATER) return;
        // Let vanilla handle high cliff/waterfall splash landings cleanly.
        if (this.oldStatus == AbstractBoat.Status.IN_AIR && this.lastYd <= -0.25) return;

        AbstractBoat self = (AbstractBoat) (Object) this;
        Vec3 motion = self.getDeltaMovement();
        double nextVy = BoatHydrology.computeVerticalVelocity(
            self.getY(), self.getBbHeight(), env.effectiveSurfaceY(), motion.y);

        // Never push the boat upward into a solid bridge, overhang, or cave ceiling.
        if (nextVy > 0.0 && !self.level().noCollision(self, self.getBoundingBox().move(0.0, nextVy, 0.0))) {
            nextVy = 0.0;
        }

        final double invFriction = 0.9;
        self.setDeltaMovement(motion.x * invFriction, nextVy, motion.z * invFriction);
        self.resetFallDistance();
        this.deltaRotation *= (float) invFriction;
        ci.cancel();
    }
}
