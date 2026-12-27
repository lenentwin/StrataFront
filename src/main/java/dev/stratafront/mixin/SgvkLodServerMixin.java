package dev.stratafront.mixin;

import dev.stratafront.compat.sgvk.SgvkReflect;
import dev.stratafront.compat.sgvk.StrataSgvkCompat;
import dev.stratafront.world.StrataGenerator;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.IntFunction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Dedicated-server SGVK {@code LodServer} bridge (applied strictly when {@code sgvulkanite}
 * is loaded via {@link StratafrontMixinPlugin}).
 *
 * <p>Intercepts {@code LodServer.custom(ServerLevel, LodServer$Terrain, long)} on StrataFront
 * worlds so multiplayer clients receive native StrataFront LOD tiles.</p>
 */
@Pseudo
@Mixin(targets = "mobius.sgvulkanite.net.LodServer", remap = false)
public final class SgvkLodServerMixin {
    private static volatile boolean fieldsResolved;
    private static Field fBuffers;
    private static Field fStateIds;
    private static Field fWriters;
    private static Field fBuilt;
    private static Method mKeep;
    private static Method mHeapAwait;

    @Inject(method = "custom", at = @At("HEAD"), cancellable = true, remap = false, require = 0)
    private static void stratafront$customTile(
        ServerLevel level, @Coerce Object terrain, long tileKey, CallbackInfoReturnable<Object> cir
    ) {
        if (level == null || terrain == null || !(level.getChunkSource().getGenerator() instanceof StrataGenerator)) {
            return;
        }
        SgvkReflect reflect = SgvkReflect.get();
        if (reflect == null) {
            return;
        }
        try {
            ensureLodServerFields(terrain.getClass().getClassLoader());
            if (fBuffers == null || fStateIds == null || fWriters == null) {
                return;
            }
            Field fKept = terrain.getClass().getDeclaredField("kept");
            fKept.setAccessible(true);
            @SuppressWarnings("unchecked")
            Map<Long, byte[]> kept = (Map<Long, byte[]>) fKept.get(terrain);
            byte[] cached = kept.get(tileKey);
            Class<?> tileDataClass = Class.forName("mobius.sgvulkanite.net.LodStream$TileData", false, terrain.getClass().getClassLoader());
            var tileDataCtor = tileDataClass.getDeclaredConstructor(long.class, boolean.class, byte[].class);
            tileDataCtor.setAccessible(true);
            if (cached != null) {
                cir.setReturnValue(tileDataCtor.newInstance(tileKey, true, cached));
                return;
            }

            if (mHeapAwait != null) {
                mHeapAwait.invoke(null);
            }

            if (reflect.colReset == null) {
                return;
            }
            ThreadLocal<?> buffersTl = (ThreadLocal<?>) fBuffers.get(null);
            Object colBuf = buffersTl.get();
            reflect.colReset.invoke(colBuf, tileKey, level.getMinY(), level.getMinY() + level.getHeight());

            Field fBiomes = terrain.getClass().getDeclaredField("biomes");
            fBiomes.setAccessible(true);
            Object biomes = fBiomes.get(terrain);
            Object stateIds = fStateIds.get(null);

            if (!StrataSgvkCompat.generateForServer(level, colBuf, stateIds, biomes)) {
                return;
            }
            reflect.colFinish.invoke(colBuf);

            ThreadLocal<?> writersTl = (ThreadLocal<?>) fWriters.get(null);
            Object writer = writersTl.get();
            Method holderOf = biomes.getClass().getMethod("holderOf", int.class);
            IntFunction<BlockState> stateLookup = id -> id == 0
                ? Blocks.AIR.defaultBlockState()
                : Block.BLOCK_STATE_REGISTRY.byId(id - 1);
            IntFunction<Object> biomeLookup = id -> {
                try {
                    return holderOf.invoke(biomes, id);
                } catch (Throwable t) {
                    return null;
                }
            };
            Method fromColumns = writer.getClass().getMethod(
                "fromColumns", reflect.columnBufferClass, IntFunction.class, IntFunction.class
            );
            byte[] bytes = (byte[]) fromColumns.invoke(writer, colBuf, stateLookup, biomeLookup);
            if (fBuilt != null) {
                ((AtomicLong) fBuilt.get(null)).incrementAndGet();
            }
            if (bytes.length < 1048576) {
                if (mKeep != null) {
                    mKeep.invoke(null, terrain, tileKey, bytes);
                }
                cir.setReturnValue(tileDataCtor.newInstance(tileKey, true, bytes));
            } else {
                cir.setReturnValue(tileDataCtor.newInstance(tileKey, true, new byte[0]));
            }
        } catch (Throwable ignored) {
            // Fall through cleanly to SGVK's default handler
        }
    }

    private static void ensureLodServerFields(ClassLoader loader) {
        if (fieldsResolved) {
            return;
        }
        synchronized (SgvkLodServerMixin.class) {
            if (fieldsResolved) {
                return;
            }
            try {
                Class<?> lodServer = Class.forName("mobius.sgvulkanite.net.LodServer", false, loader);
                fBuffers = lodServer.getDeclaredField("BUFFERS");
                fBuffers.setAccessible(true);
                fStateIds = lodServer.getDeclaredField("STATE_IDS");
                fStateIds.setAccessible(true);
                fWriters = lodServer.getDeclaredField("WRITERS");
                fWriters.setAccessible(true);
                fBuilt = lodServer.getDeclaredField("BUILT");
                fBuilt.setAccessible(true);
                for (Method m : lodServer.getDeclaredMethods()) {
                    if ("keep".equals(m.getName()) && m.getParameterCount() == 3) {
                        m.setAccessible(true);
                        mKeep = m;
                        break;
                    }
                }
                Class<?> heapGate = Class.forName("mobius.seedgen.core.HeapGate", false, loader);
                mHeapAwait = heapGate.getMethod("await");
            } catch (Throwable ignored) {
            } finally {
                fieldsResolved = true;
            }
        }
    }
}
