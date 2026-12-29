package dev.stratafront.mixin;

import dev.stratafront.compat.sgvk.SgvkReflect;
import dev.stratafront.compat.sgvk.StrataSgvkCompat;
import dev.stratafront.world.StrataGenerator;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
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
import org.spongepowered.asm.mixin.Unique;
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
    @Unique
    private static final Object STRATAFRONT_LOCK = new Object();
    @Unique
    private static volatile boolean stratafront$fieldsResolved;
    @Unique
    private static Field stratafront$fBuffers;
    @Unique
    private static Field stratafront$fStateIds;
    @Unique
    private static Field stratafront$fWriters;
    @Unique
    private static Field stratafront$fBuilt;
    @Unique
    private static Field stratafront$fKept;
    @Unique
    private static Field stratafront$fBiomes;
    @Unique
    private static Constructor<?> stratafront$tileDataCtor;
    @Unique
    private static Method stratafront$mKeep;
    @Unique
    private static Method stratafront$mHeapAwait;
    @Unique
    private static Method stratafront$mHolderOf;
    @Unique
    private static Method stratafront$mFromColumns;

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
            stratafront$ensureLodServerFields(terrain, reflect);
            if (stratafront$fBuffers == null || stratafront$fStateIds == null || stratafront$fWriters == null
                || stratafront$fKept == null || stratafront$fBiomes == null || stratafront$tileDataCtor == null
                || stratafront$mHolderOf == null || stratafront$mFromColumns == null) {
                return;
            }
            @SuppressWarnings("unchecked")
            Map<Long, byte[]> kept = (Map<Long, byte[]>) stratafront$fKept.get(terrain);
            byte[] cached = kept.get(tileKey);
            if (cached != null) {
                cir.setReturnValue(stratafront$tileDataCtor.newInstance(tileKey, true, cached));
                return;
            }

            if (stratafront$mHeapAwait != null) {
                stratafront$mHeapAwait.invoke(null);
            }

            if (reflect.colReset == null) {
                return;
            }
            ThreadLocal<?> buffersTl = (ThreadLocal<?>) stratafront$fBuffers.get(null);
            Object colBuf = buffersTl.get();
            reflect.colReset.invoke(colBuf, tileKey, level.getMinY(), level.getMinY() + level.getHeight());

            Object biomes = stratafront$fBiomes.get(terrain);
            Object stateIds = stratafront$fStateIds.get(null);

            if (!StrataSgvkCompat.generateForServer(level, colBuf, stateIds, biomes)) {
                return;
            }
            reflect.colFinish.invoke(colBuf);

            ThreadLocal<?> writersTl = (ThreadLocal<?>) stratafront$fWriters.get(null);
            Object writer = writersTl.get();
            Method holderOf = stratafront$mHolderOf;
            IntFunction<BlockState> stateLookup = id -> id == 0
                ? Blocks.AIR.defaultBlockState()
                : Block.BLOCK_STATE_REGISTRY.byId(id - 1);
            IntFunction<Object> biomeLookup = id -> {
                try {
                    return holderOf.invoke(biomes, id);
                } catch (Throwable t) {
                    if (t instanceof Error err) {
                        throw err;
                    }
                    return null;
                }
            };
            byte[] bytes = (byte[]) stratafront$mFromColumns.invoke(writer, colBuf, stateLookup, biomeLookup);
            if (stratafront$fBuilt != null) {
                ((AtomicLong) stratafront$fBuilt.get(null)).incrementAndGet();
            }
            if (bytes.length < 1048576) {
                if (stratafront$mKeep != null) {
                    stratafront$mKeep.invoke(null, terrain, tileKey, bytes);
                }
                cir.setReturnValue(stratafront$tileDataCtor.newInstance(tileKey, true, bytes));
            } else {
                cir.setReturnValue(stratafront$tileDataCtor.newInstance(tileKey, true, new byte[0]));
            }
        } catch (Error err) {
            throw err;
        } catch (InvocationTargetException ite) {
            Throwable cause = ite.getCause();
            if (cause instanceof Error err) {
                throw err;
            }
            if (cause instanceof InterruptedException) {
                Thread.currentThread().interrupt();
                cir.setReturnValue(null);
            }
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
            cir.setReturnValue(null);
        } catch (Throwable ignored) {
            // Fall through cleanly to SGVK's default handler
        }
    }

    @Unique
    private static void stratafront$ensureLodServerFields(Object terrain, SgvkReflect reflect) {
        if (stratafront$fieldsResolved) {
            return;
        }
        synchronized (STRATAFRONT_LOCK) {
            if (stratafront$fieldsResolved) {
                return;
            }
            try {
                ClassLoader loader = terrain.getClass().getClassLoader();
                Class<?> lodServer = Class.forName("mobius.sgvulkanite.net.LodServer", false, loader);
                stratafront$fBuffers = lodServer.getDeclaredField("BUFFERS");
                stratafront$fBuffers.setAccessible(true);
                stratafront$fStateIds = lodServer.getDeclaredField("STATE_IDS");
                stratafront$fStateIds.setAccessible(true);
                stratafront$fWriters = lodServer.getDeclaredField("WRITERS");
                stratafront$fWriters.setAccessible(true);
                stratafront$fBuilt = lodServer.getDeclaredField("BUILT");
                stratafront$fBuilt.setAccessible(true);
                for (Method m : lodServer.getDeclaredMethods()) {
                    if ("keep".equals(m.getName()) && m.getParameterCount() == 3) {
                        m.setAccessible(true);
                        stratafront$mKeep = m;
                        break;
                    }
                }
                stratafront$fKept = terrain.getClass().getDeclaredField("kept");
                stratafront$fKept.setAccessible(true);
                stratafront$fBiomes = terrain.getClass().getDeclaredField("biomes");
                stratafront$fBiomes.setAccessible(true);
                Class<?> tileDataClass = Class.forName("mobius.sgvulkanite.net.LodStream$TileData", false, loader);
                stratafront$tileDataCtor = tileDataClass.getDeclaredConstructor(long.class, boolean.class, byte[].class);
                stratafront$tileDataCtor.setAccessible(true);
                Object sampleBiomes = stratafront$fBiomes.get(terrain);
                if (sampleBiomes != null) {
                    stratafront$mHolderOf = sampleBiomes.getClass().getMethod("holderOf", int.class);
                }
                ThreadLocal<?> writersTl = (ThreadLocal<?>) stratafront$fWriters.get(null);
                Object sampleWriter = writersTl != null ? writersTl.get() : null;
                if (sampleWriter != null) {
                    stratafront$mFromColumns = sampleWriter.getClass().getMethod(
                        "fromColumns", reflect.columnBufferClass, IntFunction.class, IntFunction.class
                    );
                }
                Class<?> heapGate = Class.forName("mobius.seedgen.core.HeapGate", false, loader);
                stratafront$mHeapAwait = heapGate.getMethod("await");
            } catch (Throwable ignored) {
            } finally {
                stratafront$fieldsResolved = true;
            }
        }
    }
}
