package dev.stratafront.client;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.platform.Window;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import dev.stratafront.net.RegionalAtmospherePayloads;
import java.io.File;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Camera;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.network.chat.Component;

/**
 * Client-side utilities for StrataFront, including a Sodium/Iris-safe tick-paced
 * 360-degree title-screen panorama capture command ({@code /sfpanorama [warmupTicks]}).
 *
 * <p>Unlike vanilla's single-frame synchronous {@code grabPanoramixScreenshot}, this rotates
 * the camera one face at a time and waits several full rendered ticks per direction so Sodium
 * finishes frustum/chunk visibility updates and Iris settles shader reflections &amp; TAA cleanly
 * before capturing each 2x-supersampled {@code 2048 -> 1024} face.</p>
 */
public final class StratafrontClient implements ClientModInitializer {
    private static final int DEFAULT_WARMUP_TICKS = 10;
    private static final int CAPTURE_RENDER_SIZE = 2048;
    private static final int CAPTURE_DOWNSCALE = 2; // 2048 / 2 = crisp 1024x1024

    private static PanoramaSession activeSession;

    private static final class PanoramaSession {
        final FabricClientCommandSource source;
        final float origYaw;
        final float origPitch;
        final float baseYaw;
        final int warmupTicks;
        int face = 0;
        int ticksOnFace = 0;

        PanoramaSession(FabricClientCommandSource source, float origYaw, float origPitch, int warmupTicks) {
            this.source = source;
            this.origYaw = origYaw;
            this.origPitch = origPitch;
            this.baseYaw = origYaw;
            this.warmupTicks = warmupTicks;
        }
    }

    @Override
    public void onInitializeClient() {
        // FieldAtlas (клавиша M / построение маршрута) временно отключён.
        TuffOreModel.register();
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) -> {
            dispatcher.register(ClientCommands.literal("sfpanorama")
                .executes(ctx -> startPanorama(ctx.getSource(), DEFAULT_WARMUP_TICKS))
                .then(ClientCommands.argument("warmupTicks", IntegerArgumentType.integer(2, 40))
                    .executes(ctx -> startPanorama(ctx.getSource(), IntegerArgumentType.getInteger(ctx, "warmupTicks")))));
            dispatcher.register(ClientCommands.literal("stratafront_panorama")
                .executes(ctx -> startPanorama(ctx.getSource(), DEFAULT_WARMUP_TICKS)));
        });

        ClientTickEvents.END_CLIENT_TICK.register(StratafrontClient::onClientTick);
        ClientPlayNetworking.registerGlobalReceiver(
            RegionalAtmospherePayloads.AtmosphereConfigPayload.TYPE,
            (payload, context) -> context.client().execute(() -> {
                Minecraft mc = context.client();
                boolean changed = RegionalAtmosphere.isRemoteRegional() != payload.regionalIdentity()
                    || RegionalAtmosphere.isRemoteOcean() != payload.oceanRework();
                RegionalAtmosphere.applyRemoteConfig(payload.regionalIdentity(), payload.oceanRework());
                if (changed && mc.level != null) {
                    mc.level.clearTintCaches();
                    if (mc.levelRenderer != null && mc.gameRenderer != null) {
                        mc.levelRenderer.invalidateCompiledGeometry(mc.level, mc.options, mc.gameRenderer.mainCamera(), mc.getBlockColors());
                    }
                }
            })
        );
        ClientPlayNetworking.registerGlobalReceiver(
            RegionalAtmospherePayloads.SteppeChunkTintPayload.TYPE,
            (payload, context) -> context.client().execute(() -> {
                RegionalAtmosphere.putRemoteSteppeChunk(payload.chunkX(), payload.chunkZ(), payload.grid());
                Minecraft mc = context.client();
                if (mc.level != null && RegionalAtmosphere.isRemoteRegional()) {
                    mc.level.clearTintCaches();
                    int minSec = Math.floorDiv(mc.level.getMinY(), 16);
                    int maxSec = Math.floorDiv(mc.level.getMaxY() - 1, 16);
                    mc.level.setSectionRangeDirty(payload.chunkX(), minSec, payload.chunkZ(), payload.chunkX(), maxSec, payload.chunkZ());
                }
            })
        );
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> {
            RegionalAtmosphere.clearState();
            if (dev.stratafront.compat.CompatDiagnostics.isModLoaded("sgvulkanite")) {
                dev.stratafront.compat.sgvk.StrataSgvkCompat.onClientDisconnect();
            }
        });
        if (dev.stratafront.compat.CompatDiagnostics.isModLoaded("sgvulkanite")) {
            dev.stratafront.compat.sgvk.StrataSgvkCompat.initializeClient();
        }
    }

    private static int startPanorama(FabricClientCommandSource source, int warmupTicks) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null) {
            source.sendError(Component.literal("StrataFront: нужно находиться в мире, чтобы снять панораму."));
            return 0;
        }
        if (activeSession != null) {
            source.sendError(Component.literal("StrataFront: съёмка панорамы уже идёт, подожди пару секунд."));
            return 0;
        }
        activeSession = new PanoramaSession(source, mc.player.getYRot(), mc.player.getXRot(), warmupTicks);
        source.sendFeedback(Component.literal(
            "StrataFront: снимаю 360° панораму пошагово (" + warmupTicks
                + " тиков прогрева на грань для Sodium/Iris) — не двигай мышкой ~3 сек...")
            .withStyle(ChatFormatting.AQUA));
        return 1;
    }

    private static int steamTickCounter = 0;

    private static void onClientTick(Minecraft mc) {
        if (dev.stratafront.compat.CompatDiagnostics.isModLoaded("sgvulkanite")) {
            dev.stratafront.compat.sgvk.StrataSgvkCompat.onClientTick();
        }
        if (mc.level != null && mc.player != null && !mc.isPaused()) {
            tickGeothermalSteam(mc);
        }
        PanoramaSession s = activeSession;
        if (s == null) return;
        if (mc.player == null || mc.level == null) {
            activeSession = null;
            return;
        }

        float yaw = faceYaw(s.baseYaw, s.face);
        float pitch = facePitch(s.face);
        lockCamera(mc, yaw, pitch);

        s.ticksOnFace++;
        if (s.ticksOnFace < s.warmupTicks) {
            return;
        }

        try {
            captureFace(mc, s.face);
        } catch (Throwable t) {
            restoreCamera(mc, s.origYaw, s.origPitch);
            s.source.sendError(Component.literal("Ошибка съёмки грани " + s.face + ": " + t.getMessage()));
            activeSession = null;
            return;
        }

        s.face++;
        s.ticksOnFace = 0;

        if (s.face >= 6) {
            restoreCamera(mc, s.origYaw, s.origPitch);
            File outDir = new File(mc.gameDirectory, "screenshots");
            s.source.sendFeedback(Component.literal(
                "Готово! Бесшовная панорама (panorama_0..5.png, 1024×1024) сохранена в: " + outDir.getAbsolutePath())
                .withStyle(ChatFormatting.GREEN));
            activeSession = null;
        } else {
            // Immediately aim at next face so the very next rendered frame starts warming up Sodium/Iris
            lockCamera(mc, faceYaw(s.baseYaw, s.face), facePitch(s.face));
        }
    }

    /**
     * Pure client-side geothermal steam & geyser plumes around loaded thermal water / layered travertine /
     * magma vents. Works identically in Singleplayer and Multiplayer with zero custom network packets.
     */
    private static void tickGeothermalSteam(Minecraft mc) {
        if ((++steamTickCounter & 1) != 0) {
            return;
        }
        var level = mc.level;
        var player = mc.player;
        var rand = level.getRandom();
        int px = player.getBlockX();
        int py = player.getBlockY();
        int pz = player.getBlockZ();
        net.minecraft.core.BlockPos.MutableBlockPos pos = new net.minecraft.core.BlockPos.MutableBlockPos();
        net.minecraft.core.BlockPos.MutableBlockPos below = new net.minecraft.core.BlockPos.MutableBlockPos();
        net.minecraft.core.BlockPos.MutableBlockPos above = new net.minecraft.core.BlockPos.MutableBlockPos();

        for (int i = 0; i < 24; i++) {
            int bx = px + rand.nextInt(45) - 22;
            int bz = pz + rand.nextInt(45) - 22;
            int by = py + rand.nextInt(21) - 10;
            pos.set(bx, by, bz);
            if (!level.isLoaded(pos)) {
                continue;
            }
            var state = level.getBlockState(pos);
            above.set(bx, by + 1, bz);
            if (!level.getBlockState(above).isAir()) {
                continue;
            }
            if (state.is(net.minecraft.world.level.block.Blocks.WATER)) {
                below.set(bx, by - 1, bz);
                var under = level.getBlockState(below);
                boolean travertinePool = dev.stratafront.world.StrataSpecialBlocks.isTravertine(under)
                    || under.is(net.minecraft.world.level.block.Blocks.MAGMA_BLOCK);
                if (!travertinePool && under.is(net.minecraft.world.level.block.Blocks.CALCITE)) {
                    // Check if surrounded by layered_travertine (travertine terrace or Yellowstone hot spring)
                    below.set(bx, by - 2, bz);
                    travertinePool = dev.stratafront.world.StrataSpecialBlocks.isTravertine(level.getBlockState(below));
                }
                if (travertinePool) {
                    double sx = bx + 0.15 + rand.nextDouble() * 0.70;
                    double sz = bz + 0.15 + rand.nextDouble() * 0.70;
                    boolean magmaVent = under.is(net.minecraft.world.level.block.Blocks.MAGMA_BLOCK);
                    if (magmaVent) {
                        level.addParticle(
                            net.minecraft.core.particles.ParticleTypes.CAMPFIRE_COSY_SMOKE,
                            sx, by + 1.05, sz,
                            (rand.nextDouble() - 0.5) * 0.014, 0.065 + rand.nextDouble() * 0.045, (rand.nextDouble() - 0.5) * 0.014
                        );
                        if (rand.nextFloat() < 0.45F) {
                            level.addParticle(
                                net.minecraft.core.particles.ParticleTypes.CLOUD,
                                sx, by + 1.10, sz,
                                (rand.nextDouble() - 0.5) * 0.025, 0.095 + rand.nextDouble() * 0.05, (rand.nextDouble() - 0.5) * 0.025
                            );
                        }
                    } else if (rand.nextFloat() < 0.55F) {
                        level.addParticle(
                            net.minecraft.core.particles.ParticleTypes.CAMPFIRE_COSY_SMOKE,
                            sx, by + 0.98, sz,
                            (rand.nextDouble() - 0.5) * 0.009, 0.032 + rand.nextDouble() * 0.022, (rand.nextDouble() - 0.5) * 0.009
                        );
                    }
                }
            } else if (state.is(net.minecraft.world.level.block.Blocks.MAGMA_BLOCK)) {
                // Dry geyser chimney vent (Yellowstone geyser cone!) — periodic tall steam eruption plume
                below.set(bx, by - 1, bz);
                var under = level.getBlockState(below);
                if (dev.stratafront.world.StrataSpecialBlocks.isTravertine(under)
                    || under.is(net.minecraft.world.level.block.Blocks.TUFF)
                    || under.is(net.minecraft.world.level.block.Blocks.CALCITE)) {
                    long phase = (level.getGameTime() + (bx * 31L ^ bz * 17L)) % 220L;
                    boolean erupting = phase < 55L;
                    int count = erupting ? 4 : 1;
                    for (int p = 0; p < count; p++) {
                        double sx = bx + 0.30 + rand.nextDouble() * 0.40;
                        double sz = bz + 0.30 + rand.nextDouble() * 0.40;
                        double vy = erupting ? (0.26 + rand.nextDouble() * 0.14) : (0.06 + rand.nextDouble() * 0.03);
                        level.addParticle(
                            erupting ? net.minecraft.core.particles.ParticleTypes.CLOUD : net.minecraft.core.particles.ParticleTypes.CAMPFIRE_COSY_SMOKE,
                            sx, by + 1.08, sz,
                            (rand.nextDouble() - 0.5) * 0.03, vy, (rand.nextDouble() - 0.5) * 0.03
                        );
                    }
                }
            }
        }
    }

    private static void captureFace(Minecraft mc, int face) {
        Window window = mc.getWindow();
        GameRenderer gameRenderer = mc.gameRenderer;
        RenderTarget target = gameRenderer.mainRenderTarget();
        Camera camera = gameRenderer.mainCamera();
        int origW = window.getWidth();
        int origH = window.getHeight();

        try {
            gameRenderer.setRenderBlockOutline(false);
            camera.enablePanoramicMode();
            window.setWidth(CAPTURE_RENDER_SIZE);
            window.setHeight(CAPTURE_RENDER_SIZE);
            target.resize(CAPTURE_RENDER_SIZE, CAPTURE_RENDER_SIZE);

            // Render two passes at the square capture resolution so Iris shader FBOs resize & settle cleanly
            for (int pass = 0; pass < 2; pass++) {
                gameRenderer.update(DeltaTracker.ONE);
                gameRenderer.extract(DeltaTracker.ONE, true);
                gameRenderer.renderLevel();
            }

            Screenshot.grab(mc.gameDirectory, "panorama_" + face + ".png", target, CAPTURE_DOWNSCALE, msg -> {});
        } finally {
            camera.disablePanoramicMode();
            gameRenderer.setRenderBlockOutline(true);
            window.setWidth(origW);
            window.setHeight(origH);
            target.resize(origW, origH);
        }
    }

    private static void lockCamera(Minecraft mc, float yaw, float pitch) {
        mc.player.setYRot(yaw);
        mc.player.setXRot(pitch);
        mc.player.yRotO = yaw;
        mc.player.xRotO = pitch;
    }

    private static void restoreCamera(Minecraft mc, float yaw, float pitch) {
        if (mc.player != null) {
            lockCamera(mc, yaw, pitch);
        }
    }

    private static float faceYaw(float baseYaw, int face) {
        return switch (face) {
            case 1 -> (baseYaw + 90.0f) % 360.0f;
            case 2 -> (baseYaw + 180.0f) % 360.0f;
            case 3 -> (baseYaw - 90.0f) % 360.0f;
            default -> baseYaw;
        };
    }

    private static float facePitch(int face) {
        return switch (face) {
            case 4 -> -90.0f;
            case 5 -> 90.0f;
            default -> 0.0f;
        };
    }
}
