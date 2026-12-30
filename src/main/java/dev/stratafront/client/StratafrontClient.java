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
                    pendingRemoteTintChunks.add(net.minecraft.world.level.ChunkPos.pack(payload.chunkX(), payload.chunkZ()));
                }
            })
        );
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> {
            activeSession = null;
            pendingRemoteTintChunks.clear();
            RegionalAtmosphere.clearState();
            clearGeothermalVentCache();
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

    private static final java.util.Set<Long> pendingRemoteTintChunks = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private static int steamTickCounter = 0;
    private static final int MAX_DRY_VENTS = 16;
    private static final int MAX_WET_VENTS = 16;
    private static final long[] dryVentPos = new long[MAX_DRY_VENTS];
    private static int dryVentCount = 0;
    private static final long[] wetVentPos = new long[MAX_WET_VENTS];
    private static int wetVentCount = 0;
    private static int ventCacheScanTick = 0;
    private static int ventCachePlayerX = Integer.MIN_VALUE;
    private static int ventCachePlayerY = Integer.MIN_VALUE;
    private static int ventCachePlayerZ = Integer.MIN_VALUE;
    private static net.minecraft.resources.ResourceKey<net.minecraft.world.level.Level> ventCacheDimension = null;

    private static void clearGeothermalVentCache() {
        dryVentCount = 0;
        wetVentCount = 0;
        ventCacheScanTick = 0;
        ventCachePlayerX = Integer.MIN_VALUE;
        ventCachePlayerY = Integer.MIN_VALUE;
        ventCachePlayerZ = Integer.MIN_VALUE;
        ventCacheDimension = null;
    }

    private static void onClientTick(Minecraft mc) {
        if (!pendingRemoteTintChunks.isEmpty()) {
            if (mc.level != null && RegionalAtmosphere.isRemoteRegional()) {
                mc.level.clearTintCaches();
                int minSec = Math.floorDiv(mc.level.getMinY(), 16);
                int maxSec = Math.floorDiv(mc.level.getMaxY() - 1, 16);
                var it = pendingRemoteTintChunks.iterator();
                while (it.hasNext()) {
                    long packed = it.next();
                    it.remove();
                    int cx = net.minecraft.world.level.ChunkPos.getX(packed);
                    int cz = net.minecraft.world.level.ChunkPos.getZ(packed);
                    mc.level.setSectionRangeDirty(cx, minSec, cz, cx, maxSec, cz);
                }
            } else {
                pendingRemoteTintChunks.clear();
            }
        }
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
     * Pure client-side geothermal steam &amp; geyser plumes around loaded Overworld thermal pools,
     * layered travertine terraces, and Yellowstone geyser cones. Works identically in Singleplayer
     * and Multiplayer with zero custom network packets and zero false positives on vanilla magma blocks.
     */
    private static void tickGeothermalSteam(Minecraft mc) {
        if ((++steamTickCounter & 1) != 0) {
            return;
        }
        var level = mc.level;
        var player = mc.player;
        if (!net.minecraft.world.level.Level.OVERWORLD.equals(level.dimension())) {
            if (dryVentCount > 0 || wetVentCount > 0) {
                clearGeothermalVentCache();
            }
            return;
        }
        if (ventCacheDimension != level.dimension()) {
            clearGeothermalVentCache();
            ventCacheDimension = level.dimension();
        }
        var rand = level.getRandom();
        int px = player.getBlockX();
        int py = player.getBlockY();
        int pz = player.getBlockZ();
        net.minecraft.core.BlockPos.MutableBlockPos pos = new net.minecraft.core.BlockPos.MutableBlockPos();
        net.minecraft.core.BlockPos.MutableBlockPos probe = new net.minecraft.core.BlockPos.MutableBlockPos();
        net.minecraft.core.BlockPos.MutableBlockPos above = new net.minecraft.core.BlockPos.MutableBlockPos();

        // 1. Emit reliable synchronized plumes from cached nearby dry geyser chimneys & active thermal vents
        boolean firstScan = ventCachePlayerX == Integer.MIN_VALUE;
        long dpx = (long) px - ventCachePlayerX;
        long dpy = (long) py - ventCachePlayerY;
        long dpz = (long) pz - ventCachePlayerZ;
        if (firstScan || dpx * dpx + dpy * dpy + dpz * dpz > 49L || ++ventCacheScanTick >= 15) {
            ventCacheScanTick = 0;
            ventCachePlayerX = px;
            ventCachePlayerY = py;
            ventCachePlayerZ = pz;
            // Prune stale or out-of-range cached dry geyser vents
            int keptDry = 0;
            for (int i = 0; i < dryVentCount; i++) {
                long packed = dryVentPos[i];
                int vx = net.minecraft.core.BlockPos.getX(packed);
                int vy = net.minecraft.core.BlockPos.getY(packed);
                int vz = net.minecraft.core.BlockPos.getZ(packed);
                int dx = vx - px;
                int dy = vy - py;
                int dz = vz - pz;
                if (dx * dx + dz * dz <= 32 * 32 && Math.abs(dy) <= 18) {
                    pos.set(vx, vy, vz);
                    above.set(vx, vy + 1, vz);
                    if (level.isLoaded(pos) && level.getBlockState(above).isAir()) {
                        var st = level.getBlockState(pos);
                        if (isDryGeyserVent(level, vx, vy, vz, st, probe)) {
                            dryVentPos[keptDry++] = packed;
                        }
                    }
                }
            }
            dryVentCount = keptDry;
            // Prune stale or out-of-range cached wet hot-spring magma vents (re-verify underwater MAGMA_BLOCK still exists!)
            int keptWet = 0;
            for (int i = 0; i < wetVentCount; i++) {
                long packed = wetVentPos[i];
                int vx = net.minecraft.core.BlockPos.getX(packed);
                int vy = net.minecraft.core.BlockPos.getY(packed);
                int vz = net.minecraft.core.BlockPos.getZ(packed);
                int dx = vx - px;
                int dy = vy - py;
                int dz = vz - pz;
                if (dx * dx + dz * dz <= 32 * 32 && Math.abs(dy) <= 18) {
                    pos.set(vx, vy, vz);
                    above.set(vx, vy + 1, vz);
                    if (level.isLoaded(pos) && level.getBlockState(above).isAir()
                        && level.getBlockState(pos).is(net.minecraft.world.level.block.Blocks.WATER)
                        && hasUnderwaterMagmaVent(level, vx, vy, vz, probe)) {
                        wetVentPos[keptWet++] = packed;
                    }
                }
            }
            wetVentCount = keptWet;
        }

        for (int i = 0; i < dryVentCount; i++) {
            long packed = dryVentPos[i];
            emitDryGeyserPlume(level, rand, net.minecraft.core.BlockPos.getX(packed), net.minecraft.core.BlockPos.getY(packed), net.minecraft.core.BlockPos.getZ(packed));
        }
        for (int i = 0; i < wetVentCount; i++) {
            if (rand.nextFloat() < 0.72F) {
                long packed = wetVentPos[i];
                emitHotSpringVentSteam(level, rand, net.minecraft.core.BlockPos.getX(packed), net.minecraft.core.BlockPos.getY(packed), net.minecraft.core.BlockPos.getZ(packed));
            }
        }

        // 2. Stochastic surface scan for diffuse pool mist + discovering new nearby geyser/thermal vents
        for (int i = 0; i < 32; i++) {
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
                // Fast-skip deep open-ocean / sea-level water probing outside thermal/volcanic biomes
                // to avoid ~1,280 wasted getBlockState/sec calls when flying over oceans.
                if (by <= 63) {
                    var bKey = level.getBiome(pos).unwrapKey();
                    boolean thermalSeaHost = bKey.isPresent()
                        && "stratafront_wgo".equals(bKey.get().identifier().getNamespace())
                        && ("yellowstone_basin".equals(bKey.get().identifier().getPath())
                            || "volcanic_caldera".equals(bKey.get().identifier().getPath())
                            || "salt_desert".equals(bKey.get().identifier().getPath()));
                    if (!thermalSeaHost) {
                        continue;
                    }
                }
                // Probe downward 1..6 blocks through deep Yellowstone sapphire pools or shallow travertine basins
                net.minecraft.world.level.block.state.BlockState floor = null;
                int floorY = by - 1;
                for (int d = 1; d <= 6; d++) {
                    floorY = by - d;
                    probe.set(bx, floorY, bz);
                    var sub = level.getBlockState(probe);
                    if (!sub.is(net.minecraft.world.level.block.Blocks.WATER)) {
                        floor = sub;
                        break;
                    }
                }
                if (floor == null) {
                    continue;
                }
                boolean isTravertineFloor = dev.stratafront.world.StrataSpecialBlocks.isTravertine(floor);
                boolean isThermalFloor = isTravertineFloor;
                boolean isMagmaVent = floor.is(net.minecraft.world.level.block.Blocks.MAGMA_BLOCK);
                if (!isThermalFloor) {
                    boolean candidateFloor = isMagmaVent
                        || floor.is(net.minecraft.world.level.block.Blocks.CALCITE)
                        || floor.is(net.minecraft.world.level.block.Blocks.PRISMARINE)
                        || floor.is(net.minecraft.world.level.block.Blocks.DARK_PRISMARINE)
                        || floor.is((net.minecraft.world.level.block.Block) net.minecraft.world.level.block.Blocks.DYED_TERRACOTTA.yellow())
                        || floor.is(net.minecraft.world.level.block.Blocks.SMOOTH_SANDSTONE);
                    if (candidateFloor) {
                        probe.set(bx, floorY - 1, bz);
                        if (dev.stratafront.world.StrataSpecialBlocks.isTravertine(level.getBlockState(probe))) {
                            isThermalFloor = true;
                        } else {
                            var biomeKey = level.getBiome(pos).unwrapKey();
                            if (biomeKey.isPresent()
                                && "stratafront_wgo".equals(biomeKey.get().identifier().getNamespace())
                                && "yellowstone_basin".equals(biomeKey.get().identifier().getPath())) {
                                isThermalFloor = true;
                            }
                        }
                    }
                }
                if (isThermalFloor) {
                    if (isMagmaVent) {
                        registerCachedVent(bx, by, bz, px, py, pz, false);
                        emitHotSpringVentSteam(level, rand, bx, by, bz);
                    } else if (rand.nextFloat() < 0.62F) {
                        double sx = bx + 0.15 + rand.nextDouble() * 0.70;
                        double sz = bz + 0.15 + rand.nextDouble() * 0.70;
                        level.addParticle(
                            net.minecraft.core.particles.ParticleTypes.CAMPFIRE_COSY_SMOKE,
                            sx, by + 0.98, sz,
                            (rand.nextDouble() - 0.5) * 0.009, 0.032 + rand.nextDouble() * 0.022, (rand.nextDouble() - 0.5) * 0.009
                        );
                    }
                }
            } else if (isDryGeyserVent(level, bx, by, bz, state, probe)) {
                registerCachedVent(bx, by, bz, px, py, pz, true);
                emitDryGeyserPlume(level, rand, bx, by, bz);
            }
        }
    }

    private static boolean isDryGeyserVent(
        net.minecraft.world.level.Level level,
        int bx,
        int by,
        int bz,
        net.minecraft.world.level.block.state.BlockState state,
        net.minecraft.core.BlockPos.MutableBlockPos probe
    ) {
        if (!state.is(net.minecraft.world.level.block.Blocks.MAGMA_BLOCK)) {
            return false;
        }
        // Strictly require layered_travertine directly below or orthogonally adjacent (zero vanilla cave false triggers)
        if (dev.stratafront.world.StrataSpecialBlocks.isTravertine(level.getBlockState(probe.set(bx, by - 1, bz)))) {
            return true;
        }
        return dev.stratafront.world.StrataSpecialBlocks.isTravertine(level.getBlockState(probe.set(bx + 1, by, bz)))
            || dev.stratafront.world.StrataSpecialBlocks.isTravertine(level.getBlockState(probe.set(bx - 1, by, bz)))
            || dev.stratafront.world.StrataSpecialBlocks.isTravertine(level.getBlockState(probe.set(bx, by, bz + 1)))
            || dev.stratafront.world.StrataSpecialBlocks.isTravertine(level.getBlockState(probe.set(bx, by, bz - 1)));
    }

    private static boolean hasUnderwaterMagmaVent(
        net.minecraft.world.level.Level level,
        int bx,
        int by,
        int bz,
        net.minecraft.core.BlockPos.MutableBlockPos probe
    ) {
        for (int d = 1; d <= 6; d++) {
            probe.set(bx, by - d, bz);
            var sub = level.getBlockState(probe);
            if (!sub.is(net.minecraft.world.level.block.Blocks.WATER)) {
                return sub.is(net.minecraft.world.level.block.Blocks.MAGMA_BLOCK);
            }
        }
        return false;
    }

    private static void registerCachedVent(int x, int y, int z, int px, int py, int pz, boolean dry) {
        long packed = net.minecraft.core.BlockPos.asLong(x, y, z);
        long[] arr = dry ? dryVentPos : wetVentPos;
        int count = dry ? dryVentCount : wetVentCount;
        int limit = dry ? MAX_DRY_VENTS : MAX_WET_VENTS;
        for (int i = 0; i < count; i++) {
            if (arr[i] == packed) {
                return;
            }
        }
        if (count < limit) {
            arr[count] = packed;
            if (dry) {
                dryVentCount = count + 1;
            } else {
                wetVentCount = count + 1;
            }
            return;
        }
        long newDistSq = (long) (x - px) * (x - px) + (long) (y - py) * (y - py) + (long) (z - pz) * (z - pz);
        int farthestIdx = -1;
        long farthestDistSq = newDistSq;
        for (int i = 0; i < count; i++) {
            long p = arr[i];
            long dx = net.minecraft.core.BlockPos.getX(p) - px;
            long dy = net.minecraft.core.BlockPos.getY(p) - py;
            long dz = net.minecraft.core.BlockPos.getZ(p) - pz;
            long d2 = dx * dx + dy * dy + dz * dz;
            if (d2 > farthestDistSq) {
                farthestDistSq = d2;
                farthestIdx = i;
            }
        }
        if (farthestIdx >= 0) {
            arr[farthestIdx] = packed;
        }
    }

    private static void emitHotSpringVentSteam(
        net.minecraft.world.level.Level level, net.minecraft.util.RandomSource rand, int bx, int by, int bz
    ) {
        double sx = bx + 0.15 + rand.nextDouble() * 0.70;
        double sz = bz + 0.15 + rand.nextDouble() * 0.70;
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
    }

    private static void emitDryGeyserPlume(
        net.minecraft.world.level.Level level, net.minecraft.util.RandomSource rand, int bx, int by, int bz
    ) {
        // Quantize by YellowstoneGeothermal.CELL where geyser centers are padded to [24..48] -> 100% unison per geyser!
        int cell = dev.stratafront.terrain.YellowstoneGeothermal.CELL;
        long geyserKey = (Math.floorDiv(bx, cell) * 31L) ^ (Math.floorDiv(bz, cell) * 17L);
        long phase = Math.floorMod(level.getGameTime() + geyserKey, 220L);
        boolean erupting = phase < 55L;
        int count = erupting ? 3 : 1;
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
