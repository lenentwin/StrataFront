package dev.stratafront.client;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.stratafront.net.RegionalAtmospherePayloads;
import dev.stratafront.net.RegionalAtmospherePayloads.AtmosphereConfigPayload;
import dev.stratafront.net.RegionalAtmospherePayloads.SteppeChunkTintPayload;
import io.netty.buffer.Unpooled;
import java.lang.reflect.RecordComponent;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.world.level.ChunkPos;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

final class RegionalAtmosphereSmpTest {
    @AfterEach
    void tearDown() {
        RegionalAtmosphere.clearState();
    }

    @Test
    void payloadsNeverCarryWorldSeedFields() {
        for (RecordComponent component : AtmosphereConfigPayload.class.getRecordComponents()) {
            assertFalse(component.getName().toLowerCase().contains("seed"), "AtmosphereConfigPayload must not leak seed");
            assertEquals(boolean.class, component.getType(), "Config payload carries only feature booleans");
        }
        assertEquals(2, AtmosphereConfigPayload.class.getRecordComponents().length);
        for (RecordComponent component : SteppeChunkTintPayload.class.getRecordComponents()) {
            assertFalse(component.getName().toLowerCase().contains("seed"), "SteppeChunkTintPayload must not leak seed");
            assertNotEquals(long.class, component.getType(), "No 64-bit seed fields allowed");
        }
    }

    @Test
    void payloadCodecsRoundTripAndValidateGridLength() {
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        AtmosphereConfigPayload cfg = new AtmosphereConfigPayload(true, false);
        AtmosphereConfigPayload.CODEC.encode(buf, cfg);
        AtmosphereConfigPayload decodedCfg = AtmosphereConfigPayload.CODEC.decode(buf);
        assertEquals(cfg, decodedCfg);

        byte[] grid = new byte[RegionalAtmospherePayloads.STEPPE_GRID_BYTES];
        for (int i = 0; i < grid.length; i++) {
            grid[i] = (byte) (i * 17);
        }
        buf.clear();
        SteppeChunkTintPayload tint = new SteppeChunkTintPayload(-7, 13, grid);
        SteppeChunkTintPayload.CODEC.encode(buf, tint);
        SteppeChunkTintPayload decodedTint = SteppeChunkTintPayload.CODEC.decode(buf);
        assertEquals(-7, decodedTint.chunkX());
        assertEquals(13, decodedTint.chunkZ());
        assertArrayEquals(grid, decodedTint.grid());

        grid[0] = 99;
        assertEquals(0, tint.grid()[0], "Payload defensively copies grid");

        assertThrows(IllegalArgumentException.class, () -> new SteppeChunkTintPayload(0, 0, new byte[15]));
        assertThrows(IllegalArgumentException.class, () -> new SteppeChunkTintPayload(0, 0, new byte[17]));
    }

    @Test
    void bilinearSteppeInterpolationCrossesChunkBordersSmoothly() {
        Map<Long, byte[]> chunks = new HashMap<>();
        byte[] west = new byte[16];
        west[3 + 0 * 4] = (byte) 200; // qx=3, qz=0 (center x=14, z=2)
        byte[] east = new byte[16];
        east[0 + 0 * 4] = (byte) 100; // qx=4, qz=0 (center x=18, z=2)
        chunks.put(ChunkPos.pack(0, 0), west);
        chunks.put(ChunkPos.pack(1, 0), east);

        double atWest = RegionalAtmosphere.interpolateSteppeGrid(14.0, 2.0, chunks::get);
        double atMid = RegionalAtmosphere.interpolateSteppeGrid(16.0, 2.0, chunks::get);
        double atEast = RegionalAtmosphere.interpolateSteppeGrid(18.0, 2.0, chunks::get);
        assertEquals(200.0 / 255.0, atWest, 1.0e-6);
        assertEquals(150.0 / 255.0, atMid, 1.0e-6);
        assertEquals(100.0 / 255.0, atEast, 1.0e-6);
    }

    @Test
    void remoteCacheIsBoundedAndClearedOnDisconnect() {
        RegionalAtmosphere.applyRemoteConfig(true, true);
        assertTrue(RegionalAtmosphere.isRemoteRegional());
        assertTrue(RegionalAtmosphere.isRemoteOcean());

        byte[] grid = new byte[16];
        grid[0] = (byte) 128;
        for (int i = 0; i < RegionalAtmosphere.MAX_STEPPE_CHUNKS + 250; i++) {
            RegionalAtmosphere.putRemoteSteppeChunk(i, 0, grid);
        }
        assertEquals(RegionalAtmosphere.MAX_STEPPE_CHUNKS, RegionalAtmosphere.remoteSteppeCacheSize());

        RegionalAtmosphere.applyRemoteConfig(false, true);
        assertFalse(RegionalAtmosphere.isRemoteRegional());
        assertTrue(RegionalAtmosphere.isRemoteOcean());
        assertEquals(0, RegionalAtmosphere.remoteSteppeCacheSize());

        RegionalAtmosphere.putRemoteSteppeChunk(5, 5, grid);
        RegionalAtmosphere.clearState();
        assertFalse(RegionalAtmosphere.isRemoteOcean());
        assertEquals(0, RegionalAtmosphere.remoteSteppeCacheSize());
    }

    @Test
    void sameSessionOverworldRespawnPreservesRemoteConfigWhileNewSessionClearsIt() {
        Object sessionA = new Object();
        Object sessionB = new Object();
        RegionalAtmosphere.reconcileRemoteSession(sessionA);
        RegionalAtmosphere.applyRemoteConfig(true, true);
        byte[] grid = new byte[16];
        grid[0] = (byte) 180;
        RegionalAtmosphere.putRemoteSteppeChunk(3, -4, grid);

        // Same ClientPacketListener re-attaching a new ClientLevel (Overworld death/respawn):
        RegionalAtmosphere.reconcileRemoteSession(sessionA);
        assertTrue(RegionalAtmosphere.isRemoteRegional(), "Overworld respawn on same session must keep remoteRegional");
        assertTrue(RegionalAtmosphere.isRemoteOcean(), "Overworld respawn on same session must keep remoteOcean");
        assertEquals(1, RegionalAtmosphere.remoteSteppeCacheSize(), "Same-session respawn should retain cached steppe chunks");

        // Switching to a new server / proxy listener must wipe all previous remote state:
        RegionalAtmosphere.reconcileRemoteSession(sessionB);
        assertFalse(RegionalAtmosphere.isRemoteRegional(), "New server session must clear stale remoteRegional");
        assertFalse(RegionalAtmosphere.isRemoteOcean(), "New server session must clear stale remoteOcean");
        assertEquals(0, RegionalAtmosphere.remoteSteppeCacheSize(), "New server session must clear stale steppe chunks");
    }

    @Test
    void steppeFoliageTintLeavesNonSteppeUntouchedAndWarmsSteppe() {
        int base = 0x59AE30;
        assertEquals(base, RegionalAtmospherePalette.tintSteppeFoliage(base, 0.0));
        int warmed = RegionalAtmospherePalette.tintSteppeFoliage(base, 1.0);
        int baseR = (base >>> 16) & 0xFF;
        int baseB = base & 0xFF;
        int warmR = (warmed >>> 16) & 0xFF;
        int warmB = warmed & 0xFF;
        assertTrue(warmR > baseR, "Steppe foliage should shift subtly warmer (more red/yellow)");
        assertTrue(warmB < baseB, "Steppe foliage should reduce cool blue component");
    }
}
