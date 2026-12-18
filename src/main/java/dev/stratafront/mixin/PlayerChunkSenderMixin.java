package dev.stratafront.mixin;

import dev.stratafront.net.RegionalAtmospherePayloads;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.network.PlayerChunkSender;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.level.chunk.LevelChunk;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(PlayerChunkSender.class)
abstract class PlayerChunkSenderMixin implements RegionalAtmospherePayloads.MemoryConnectionFlag {
    @Shadow
    @Final
    private boolean memoryConnection;

    @Override
    public boolean stratafront$isMemoryConnection() {
        return this.memoryConnection;
    }

    @Inject(method = "sendChunk", at = @At("TAIL"))
    private static void stratafront$syncRegionalAtmosphere(
        ServerGamePacketListenerImpl listener, ServerLevel level, LevelChunk chunk, CallbackInfo ci
    ) {
        RegionalAtmospherePayloads.onChunkSent(listener, level, chunk);
    }
}
