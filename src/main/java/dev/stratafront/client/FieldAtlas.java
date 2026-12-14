package dev.stratafront.client;

import com.mojang.blaze3d.platform.InputConstants;
import dev.stratafront.terrain.TerrainSettings;
import dev.stratafront.terrain.WorldBounds;
import dev.stratafront.world.StrataGenerator;
import java.util.UUID;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientChunkEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingContext;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.Level;

/** Local-only field map. No network handler, world editor, or terrain fallback. */
final class FieldAtlas {
    private static KeyMapping open;
    private static Session opening;

    private FieldAtlas() {}

    static void register() {
        open = KeyMappingHelper.registerKeyMapping(
            new KeyMapping("key.stratafront_wgo.field_atlas", InputConstants.KEY_M, KeyMapping.Category.GAMEPLAY),
            KeyMappingContext.IN_GAME);
        ClientChunkEvents.CHUNK_LOAD.register((level, chunk) -> {
            Minecraft mc = Minecraft.getInstance();
            if (mc.level == level && mc.gui.screen() instanceof FieldAtlasScreen atlas)
                atlas.loaded(chunk.getPos().x(), chunk.getPos().z());
        });
        ClientChunkEvents.CHUNK_UNLOAD.register((level, chunk) -> {
            Minecraft mc = Minecraft.getInstance();
            if (mc.level == level && mc.gui.screen() instanceof FieldAtlasScreen atlas)
                atlas.unloaded(chunk.getPos().x(), chunk.getPos().z());
        });
    }

    static void tick(Minecraft mc, boolean captureActive) {
        boolean pressed = false;
        while (open.consumeClick()) pressed = true;
        if (opening != null && (captureActive || mc.gui.screen() != null || !opening.valid(mc))) opening = null;
        if (!pressed || captureActive || mc.gui.screen() != null || mc.player == null || mc.level == null
                || opening != null || open.isUnbound()) return;
        // Yield rather than stealing another map's binding. Users can rebind either in Controls.
        for (KeyMapping other : mc.options.keyMappings) {
            if (other != open && open.same(other)
                    && KeyMappingContext.conflicts(KeyMappingContext.IN_GAME, KeyMappingContext.of(other))) {
                mc.player.sendOverlayMessage(label("conflict"));
                return;
            }
        }

        IntegratedServer server = mc.getSingleplayerServer();
        var session = new Session(server, mc.level, mc.player);
        if (!session.valid(mc)) {
            mc.player.sendOverlayMessage(label("local_only"));
            return;
        }
        opening = session;
        UUID owner = mc.player.getUUID();
        // Submit before opening the pause screen. Neither side waits on the other.
        server.execute(() -> {
            FieldAtlasView.Source result = capture(server, owner);
            mc.execute(() -> {
                if (opening != session) return;
                opening = null;
                if (mc.gui.screen() != null || !session.valid(mc)) return;
                if (result == null) mc.player.sendOverlayMessage(label("local_only"));
                else mc.gui.setScreen(new FieldAtlasScreen(session, result));
            });
        });
    }

    // Only the server thread resolves the active settings. Do not retain, sample or mutate
    // the generator's shared terrain cache. The map uses an independent per-screen engine.
    private static FieldAtlasView.Source capture(IntegratedServer server, UUID owner) {
        if (!server.isRunning() || server.isPublished() || server.getPlayerCount() != 1) return null;
        var player = server.getPlayerList().getPlayer(owner);
        if (player == null || !server.isSingleplayerOwner(player.nameAndId())) return null;
        var level = server.overworld();
        if (player.level() != level || !(level.getChunkSource().getGenerator() instanceof StrataGenerator gen)) return null;
        TerrainSettings settings = gen.settings();
        if (settings.algorithmVersion() > TerrainSettings.CURRENT_ALGORITHM_VERSION) return null;
        int bottom = level.getMinY();
        int top = bottom + level.getHeight();
        if (gen.getMinY() != bottom || gen.getGenDepth() != top - bottom) return null;
        return new FieldAtlasView.Source(level.getSeed(), settings, new WorldBounds(bottom, top, gen.getSeaLevel()));
    }

    static Component label(String key, Object... args) {
        return Component.translatable("stratafront_wgo.field." + key, args);
    }

    /** Client-thread identity token, never passed to the sampler or stored between openings. */
    record Session(IntegratedServer server, ClientLevel level, LocalPlayer player) {
        boolean valid(Minecraft mc) {
            return server != null && mc.hasSingleplayerServer() && mc.getSingleplayerServer() == server
                && server.isRunning() && !server.isPublished()
                && mc.level == level && mc.player == player && player.isAlive()
                && level.dimension() == Level.OVERWORLD && mc.getConnection() == player.connection
                && player.connection.getConnection().isMemoryConnection()
                && player.connection.getConnection().isConnected();
        }
    }
}
