package dev.stratafront.client;

import java.io.File;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

/**
 * Client-side utilities for StrataFront, including the seamless 360-degree
 * title-screen panorama capture command ({@code /sfpanorama}).
 */
public final class StratafrontClient implements ClientModInitializer {
    @Override
    public void onInitializeClient() {
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) -> {
            dispatcher.register(ClientCommands.literal("sfpanorama")
                .executes(ctx -> capturePanorama(ctx.getSource())));
            dispatcher.register(ClientCommands.literal("stratafront_panorama")
                .executes(ctx -> capturePanorama(ctx.getSource())));
        });
    }

    private static int capturePanorama(FabricClientCommandSource source) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null) {
            source.sendError(Component.literal("StrataFront: нужно находиться в мире, чтобы снять панораму."));
            return 0;
        }
        source.sendFeedback(Component.literal("StrataFront: снимаю бесшовную 360° панораму (6 граней 1024×1024)...")
            .withStyle(ChatFormatting.AQUA));

        mc.execute(() -> {
            try {
                File gameDir = mc.gameDirectory;
                // grabPanoramixScreenshot renders only the world (renderLevel, no HUD), 4x supersampled 4096->1024
                Component result = mc.grabPanoramixScreenshot(gameDir);
                File outDir = new File(gameDir, "screenshots");
                source.sendFeedback(result);
                source.sendFeedback(
                    Component.literal("Панорама сохранена (panorama_0..5.png) в: " + outDir.getAbsolutePath())
                        .withStyle(ChatFormatting.GREEN));
            } catch (Throwable t) {
                source.sendError(Component.literal("Ошибка съёмки панорамы: " + t.getMessage()));
            }
        });
        return 1;
    }
}
