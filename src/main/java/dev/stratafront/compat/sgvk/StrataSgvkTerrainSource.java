package dev.stratafront.compat.sgvk;

import dev.stratafront.Stratafront;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Dynamic {@link InvocationHandler} implementing SGVK's {@code TerrainSource} interface at runtime.
 */
public final class StrataSgvkTerrainSource implements InvocationHandler {
    private static final String SOURCE_NAME = "StrataFront Native (surface+caves+trees+flora)";

    private final SgvkReflect reflect;
    private final StrataSgvkTileBuilder builder;
    private final StrataSgvkCompat.Stats stats;
    private final ThreadLocal<SgvkReflect.LiveColumnSink> liveSink;
    private final AtomicBoolean closed = new AtomicBoolean(false);
    private final AtomicBoolean loggedError = new AtomicBoolean(false);

    public StrataSgvkTerrainSource(
        SgvkReflect reflect, StrataSgvkTileBuilder builder, StrataSgvkCompat.Stats stats
    ) {
        this.reflect = reflect;
        this.builder = builder;
        this.stats = stats;
        this.liveSink = ThreadLocal.withInitial(() -> new SgvkReflect.LiveColumnSink(reflect));
    }

    public boolean isClosed() {
        return this.closed.get();
    }

    public boolean generateInto(Object columnBuffer, Object blockIds, Object biomeTintPalette) {
        if (this.closed.get()) {
            return false;
        }
        SgvkReflect.LiveColumnSink sink = this.liveSink.get();
        try {
            SgvkReflect.TileGeometry geom = this.reflect.readTileGeometry(columnBuffer);
            sink.bind(columnBuffer, blockIds, biomeTintPalette);
            return this.builder.buildTile(geom, sink, this.stats);
        } catch (Throwable t) {
            if (this.loggedError.compareAndSet(false, true)) {
                Stratafront.LOGGER.error("[StrataFront SGVK] Error while building LOD tile (logged once)", t);
            }
            return false;
        } finally {
            if (this.closed.get()) {
                sink.clearAllCaches();
                this.liveSink.remove();
            } else {
                sink.unbind();
            }
        }
    }

    public void close() {
        if (this.closed.compareAndSet(false, true)) {
            this.liveSink.remove();
            this.builder.close();
        }
    }

    @Override
    public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
        String name = method.getName();
        return switch (name) {
            case "name" -> SOURCE_NAME;
            case "generate" -> generateInto(args[0], args[1], args[2]);
            case "ready", "askData", "lastComplete", "prefetchDone" -> Boolean.TRUE;
            case "queueDepth" -> args != null && args.length == 1 && args[0] instanceof Integer n ? n * 3 : 12;
            case "gpuStatus" -> null;
            case "remakes", "prefetch", "forget", "pump" -> null;
            case "close" -> {
                close();
                yield null;
            }
            case "toString" -> SOURCE_NAME;
            case "hashCode" -> System.identityHashCode(proxy);
            case "equals" -> args != null && args.length == 1 && proxy == args[0];
            default -> null;
        };
    }
}
