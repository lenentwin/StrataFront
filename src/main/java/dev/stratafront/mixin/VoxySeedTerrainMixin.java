package dev.stratafront.mixin;

import dev.stratafront.Stratafront;
import dev.stratafront.compat.voxy.StrataSeedTerrainAccess;
import dev.stratafront.compat.voxy.StrataVoxyBridge;
import java.lang.reflect.Field;
import mobius.voxyseedgen.terrain.SeedTerrain;
import mobius.voxyseedgen.terrain.TerrainSettings;
import net.minecraft.server.level.ServerLevel;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import sun.misc.Unsafe;

/**
 * Strictly optional client mixin applied ONLY when both {@code voxy} and {@code voxyseedgen}
 * are loaded (guarded by {@link StratafrontMixinPlugin}).
 *
 * <p>Replaces Voxy SeedGen's {@link SeedTerrain} with a {@link StrataVoxyBridge} backed by
 * {@link dev.stratafront.world.StrataSurfaceProvider} strictly on confirmed {@code StrataGenerator}
 * worlds within Voxy's vertical range {@code [-4096..4095]}. Vanilla and other third-party
 * dimensions remain completely untouched.</p>
 */
@Pseudo
@Mixin(value = SeedTerrain.class, remap = false)
public abstract class VoxySeedTerrainMixin implements StrataSeedTerrainAccess {
    @Unique
    private static final Unsafe STRATAFRONT_UNSAFE = resolveUnsafe();

    @Unique
    private volatile StrataVoxyBridge stratafront$bridge;

    @Unique
    private volatile boolean stratafront$shell;

    @Override
    public void stratafront$setBridge(StrataVoxyBridge bridge) {
        this.stratafront$bridge = bridge;
        this.stratafront$shell = true;
    }

    @Unique
    private static Unsafe resolveUnsafe() {
        try {
            Field f = Unsafe.class.getDeclaredField("theUnsafe");
            f.setAccessible(true);
            return (Unsafe) f.get(null);
        } catch (Throwable t) {
            Stratafront.LOGGER.error("[StrataFront VoxySeedGen] Could not acquire Unsafe for SeedTerrain shell", t);
            return null;
        }
    }

    @Inject(
        method = "createOrNull(Lnet/minecraft/server/level/ServerLevel;)Lmobius/voxyseedgen/terrain/SeedTerrain;",
        at = @At("HEAD"),
        cancellable = true,
        remap = false,
        require = 0
    )
    private static void stratafront$createForStrataLevel(ServerLevel level, CallbackInfoReturnable<SeedTerrain> cir) {
        if (STRATAFRONT_UNSAFE == null) {
            return;
        }
        StrataVoxyBridge bridge = StrataVoxyBridge.createForLevel(level);
        if (bridge == null) {
            return;
        }
        try {
            SeedTerrain shell = (SeedTerrain) STRATAFRONT_UNSAFE.allocateInstance(SeedTerrain.class);
            ((StrataSeedTerrainAccess) (Object) shell).stratafront$setBridge(bridge);
            cir.setReturnValue(shell);
        } catch (Throwable t) {
            bridge.close();
            Stratafront.LOGGER.error("[StrataFront VoxySeedGen] Failed allocating StrataFront SeedTerrain shell", t);
        }
    }

    @Inject(method = "seed()J", at = @At("HEAD"), cancellable = true, remap = false, require = 0)
    private void stratafront$seed(CallbackInfoReturnable<Long> cir) {
        StrataVoxyBridge bridge = this.stratafront$bridge;
        if (bridge != null) {
            cir.setReturnValue(bridge.seed());
        } else if (this.stratafront$shell) {
            cir.setReturnValue(0L);
        }
    }

    @Inject(method = "minY()I", at = @At("HEAD"), cancellable = true, remap = false, require = 0)
    private void stratafront$minY(CallbackInfoReturnable<Integer> cir) {
        StrataVoxyBridge bridge = this.stratafront$bridge;
        if (bridge != null) {
            cir.setReturnValue(bridge.minY());
        } else if (this.stratafront$shell) {
            cir.setReturnValue(0);
        }
    }

    @Inject(method = "maxY()I", at = @At("HEAD"), cancellable = true, remap = false, require = 0)
    private void stratafront$maxY(CallbackInfoReturnable<Integer> cir) {
        StrataVoxyBridge bridge = this.stratafront$bridge;
        if (bridge != null) {
            cir.setReturnValue(bridge.maxYExclusive());
        } else if (this.stratafront$shell) {
            cir.setReturnValue(0);
        }
    }

    @Inject(
        method = "buildTile(IIIILmobius/voxyseedgen/terrain/TerrainSettings;Lmobius/voxyseedgen/terrain/SeedTerrain$ColumnSink;)Z",
        at = @At("HEAD"),
        cancellable = true,
        remap = false,
        require = 0
    )
    private void stratafront$buildTile(
        int x0, int z0, int size, int stride, TerrainSettings settings, SeedTerrain.ColumnSink sink,
        CallbackInfoReturnable<Boolean> cir
    ) {
        StrataVoxyBridge bridge = this.stratafront$bridge;
        if (bridge != null) {
            cir.setReturnValue(bridge.buildTile(x0, z0, size, stride, sink));
        } else if (this.stratafront$shell) {
            cir.setReturnValue(false);
        }
    }
}
