package dev.stratafront.net;

import dev.stratafront.Stratafront;
import dev.stratafront.terrain.RegionalHabitat;
import dev.stratafront.terrain.TerrainEngine;
import dev.stratafront.terrain.TerrainSettings;
import dev.stratafront.world.StrataGenerator;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.LevelChunk;

/**
 * Seed-safe S2C atmosphere sync for dedicated servers and Open-to-LAN guests.
 *
 * <p>Never transmits the world seed. Only two booleans ({@code regionalIdentity}, {@code oceanRework})
 * and, strictly for chunks containing nonzero steppe yellowing, a quantized 4x4 byte grid are sent.</p>
 */
public final class RegionalAtmospherePayloads {
    public static final int STEPPE_GRID_SIDE = 4;
    public static final int STEPPE_GRID_BYTES = STEPPE_GRID_SIDE * STEPPE_GRID_SIDE;

    private static final Map<UUID, ResourceKey<Level>> LAST_SENT_DIMENSION = new ConcurrentHashMap<>();
    private static volatile boolean registered;

    private RegionalAtmospherePayloads() {
    }

    /** Implemented via mixin on {@code PlayerChunkSender} to avoid sending redundant SMP packets to local SP hosts. */
    public interface MemoryConnectionFlag {
        boolean stratafront$isMemoryConnection();
    }

    public record AtmosphereConfigPayload(boolean regionalIdentity, boolean oceanRework) implements CustomPacketPayload {
        public static final Type<AtmosphereConfigPayload> TYPE = new Type<>(Stratafront.id("atmosphere_config"));
        public static final StreamCodec<FriendlyByteBuf, AtmosphereConfigPayload> CODEC = StreamCodec.composite(
            ByteBufCodecs.BOOL, AtmosphereConfigPayload::regionalIdentity,
            ByteBufCodecs.BOOL, AtmosphereConfigPayload::oceanRework,
            AtmosphereConfigPayload::new
        );

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    public record SteppeChunkTintPayload(int chunkX, int chunkZ, byte[] grid) implements CustomPacketPayload {
        public static final Type<SteppeChunkTintPayload> TYPE = new Type<>(Stratafront.id("steppe_chunk_tint"));
        public static final StreamCodec<FriendlyByteBuf, SteppeChunkTintPayload> CODEC = StreamCodec.composite(
            ByteBufCodecs.VAR_INT, SteppeChunkTintPayload::chunkX,
            ByteBufCodecs.VAR_INT, SteppeChunkTintPayload::chunkZ,
            ByteBufCodecs.byteArray(STEPPE_GRID_BYTES), SteppeChunkTintPayload::grid,
            SteppeChunkTintPayload::new
        );

        public SteppeChunkTintPayload {
            if (grid == null || grid.length != STEPPE_GRID_BYTES) {
                throw new IllegalArgumentException("Expected steppe tint grid of length " + STEPPE_GRID_BYTES);
            }
            grid = grid.clone();
        }

        @Override
        public byte[] grid() {
            return this.grid.clone();
        }

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    public static void register() {
        if (registered) {
            return;
        }
        registered = true;
        PayloadTypeRegistry.clientboundPlay().register(AtmosphereConfigPayload.TYPE, AtmosphereConfigPayload.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(SteppeChunkTintPayload.TYPE, SteppeChunkTintPayload.CODEC);

        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> {
            ServerPlayer player = handler.player;
            if (isMemoryConnection(handler)) {
                return;
            }
            if (player.level() instanceof ServerLevel serverLevel) {
                sendConfig(player, serverLevel);
            }
        });

        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> {
            if (handler.player != null) {
                LAST_SENT_DIMENSION.remove(handler.player.getUUID());
            }
        });

        ServerPlayerEvents.AFTER_RESPAWN.register((oldPlayer, newPlayer, alive) -> {
            if (newPlayer == null || newPlayer.connection == null || isMemoryConnection(newPlayer.connection)) {
                return;
            }
            LAST_SENT_DIMENSION.remove(newPlayer.getUUID());
            if (newPlayer.level() instanceof ServerLevel serverLevel) {
                sendConfig(newPlayer, serverLevel);
            }
        });
    }

    public static void onChunkSent(ServerGamePacketListenerImpl listener, ServerLevel level, LevelChunk chunk) {
        if (listener == null || level == null || chunk == null || isMemoryConnection(listener)) {
            return;
        }
        ServerPlayer player = listener.player;
        if (player == null) {
            return;
        }
        ResourceKey<Level> dim = level.dimension();
        ResourceKey<Level> prev = LAST_SENT_DIMENSION.get(player.getUUID());
        if (!dim.equals(prev)) {
            sendConfig(player, level);
        }
        if (!Level.OVERWORLD.equals(dim) || !ServerPlayNetworking.canSend(player, SteppeChunkTintPayload.TYPE)) {
            return;
        }
        if (!(level.getChunkSource().getGenerator() instanceof StrataGenerator generator)) {
            return;
        }
        if (!generator.settings().regionalIdentityEnabled() || generator.settings().regionalBiomesEnabled()) {
            return;
        }
        ChunkPos pos = chunk.getPos();
        byte[] grid = sampleSteppeGrid(generator.terrain(level.getSeed()), pos.x(), pos.z());
        if (grid != null) {
            ServerPlayNetworking.send(player, new SteppeChunkTintPayload(pos.x(), pos.z(), grid));
        }
    }

    private static void sendConfig(ServerPlayer player, ServerLevel level) {
        ResourceKey<Level> dim = level.dimension();
        LAST_SENT_DIMENSION.put(player.getUUID(), dim);
        if (!ServerPlayNetworking.canSend(player, AtmosphereConfigPayload.TYPE)) {
            return;
        }
        boolean regional = false;
        boolean ocean = false;
        if (Level.OVERWORLD.equals(dim) && level.getChunkSource().getGenerator() instanceof StrataGenerator generator) {
            TerrainSettings settings = generator.settings();
            regional = settings.regionalIdentityEnabled();
            ocean = settings.oceanReworkEnabled();
        }
        ServerPlayNetworking.send(player, new AtmosphereConfigPayload(regional, ocean));
    }

    private static boolean isMemoryConnection(ServerGamePacketListenerImpl listener) {
        return listener.chunkSender instanceof MemoryConnectionFlag flag && flag.stratafront$isMemoryConnection();
    }

    /**
     * Samples a 4x4 quantized steppe yellowing grid for chunk {@code (chunkX, chunkZ)} without exposing the seed.
     *
     * @return a 16-byte array (values {@code 0..255} unsigned), or {@code null} if the entire chunk is non-steppe.
     */
    public static byte[] sampleSteppeGrid(TerrainEngine terrain, int chunkX, int chunkZ) {
        if (terrain == null || !terrain.settings().regionalIdentityEnabled() || terrain.settings().regionalBiomesEnabled()) {
            return null;
        }
        byte[] grid = null;
        int baseX = chunkX << 4;
        int baseZ = chunkZ << 4;
        long seed = terrain.seed();
        for (int gz = 0; gz < STEPPE_GRID_SIDE; gz++) {
            int wz = baseZ + gz * 4 + 2;
            for (int gx = 0; gx < STEPPE_GRID_SIDE; gx++) {
                int wx = baseX + gx * 4 + 2;
                double w = RegionalHabitat.steppeYellowing(terrain, seed, wx, wz);
                int q = quantize(w);
                if (q > 0) {
                    if (grid == null) {
                        grid = new byte[STEPPE_GRID_BYTES];
                    }
                    grid[gx + gz * STEPPE_GRID_SIDE] = (byte) q;
                }
            }
        }
        return grid;
    }

    static int quantize(double weight) {
        if (!Double.isFinite(weight) || weight <= 0.001) {
            return 0;
        }
        return (int) Math.round(Math.clamp(weight, 0.0, 1.0) * 255.0);
    }
}
