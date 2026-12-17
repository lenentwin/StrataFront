package dev.stratafront.compat.dh;

import com.seibel.distanthorizons.api.DhApi;
import com.seibel.distanthorizons.api.enums.worldGeneration.EDhApiGeneratorPlan;
import com.seibel.distanthorizons.api.interfaces.world.IDhApiLevelWrapper;
import com.seibel.distanthorizons.api.methods.events.abstractEvents.DhApiLevelLoadEvent;
import com.seibel.distanthorizons.api.methods.events.abstractEvents.DhApiLevelUnloadEvent;
import com.seibel.distanthorizons.api.methods.events.sharedParameterObjects.DhApiEventParam;
import com.seibel.distanthorizons.api.objects.DhApiResult;
import dev.stratafront.Stratafront;
import dev.stratafront.world.StrataGenerator;
import dev.stratafront.world.StrataSurfaceProvider;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.minecraft.server.level.ServerLevel;

/**
 * Optional Distant Horizons 3.3.4 integration entry point.
 * Loaded strictly via reflection ONLY when {@code distanthorizons} is present at runtime.
 */
public final class StrataDhCompat {
    private static final AtomicBoolean INITIALIZED = new AtomicBoolean(false);
    private static final StrataDhDiagnostics DIAGNOSTICS = new StrataDhDiagnostics();
    private static final ConcurrentHashMap<IDhApiLevelWrapper, StrataDhWorldGenerator> ACTIVE =
        new ConcurrentHashMap<>();

    private StrataDhCompat() {}

    public static StrataDhDiagnostics diagnostics() {
        return DIAGNOSTICS;
    }

    public static void initialize() {
        if (!INITIALIZED.compareAndSet(false, true)) {
            return;
        }

        DhApi.events.bind(DhApiLevelLoadEvent.class, new DhApiLevelLoadEvent() {
            @Override
            public void onLevelLoad(DhApiEventParam<EventParam> event) {
                if (event == null || event.value == null || event.value.levelWrapper == null) {
                    return;
                }
                onDhLevelLoad(event.value.levelWrapper);
            }
        });

        DhApi.events.bind(DhApiLevelUnloadEvent.class, new DhApiLevelUnloadEvent() {
            @Override
            public void onLevelUnload(DhApiEventParam<EventParam> event) {
                if (event == null || event.value == null || event.value.levelWrapper == null) {
                    return;
                }
                onDhLevelUnload(event.value.levelWrapper);
            }
        });

        ServerLifecycleEvents.SERVER_STOPPING.register(server -> closeAll("server stopping"));

        Stratafront.LOGGER.info(
            "[StrataFront DH] Registered optional Distant Horizons API hooks (DH mod={} api={}.{}.{})",
            DhApi.getModVersion(), DhApi.getApiMajorVersion(), DhApi.getApiMinorVersion(), DhApi.getApiPatchVersion()
        );
    }

    static EDhApiGeneratorPlan readGeneratorPlan() {
        try {
            if (DhApi.Delayed.configs == null) return null;
            return DhApi.Delayed.configs.worldGenerator().GeneratorPlan().getValue();
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static void onDhLevelLoad(IDhApiLevelWrapper levelWrapper) {
        Object wrapped = levelWrapper.getWrappedMcObject();
        if (!(wrapped instanceof ServerLevel serverLevel)) {
            return;
        }
        if (!(serverLevel.getChunkSource().getGenerator() instanceof StrataGenerator strataGenerator)) {
            DIAGNOSTICS.recordSkippedNonStrata();
            return;
        }

        EDhApiGeneratorPlan plan = readGeneratorPlan();
        if (plan == EDhApiGeneratorPlan.CHUNKS_ONLY) {
            DIAGNOSTICS.recordSkippedChunksOnly();
            Stratafront.LOGGER.info(
                "[StrataFront DH] Plan is CHUNKS_ONLY for {}; leaving DH native chunk generator active.",
                serverLevel.dimension().identifier()
            );
            return;
        }
        if (plan == EDhApiGeneratorPlan.DISABLED) {
            DIAGNOSTICS.recordSkippedDisabled();
            Stratafront.LOGGER.info(
                "[StrataFront DH] Plan is DISABLED for {}; preserving DH disabled state.",
                serverLevel.dimension().identifier()
            );
            return;
        }

        int height = serverLevel.getHeight();
        int minY = serverLevel.getMinY();
        if (!StrataDhWorldGenerator.isHeightSupported(height)) {
            DIAGNOSTICS.recordRejectedHeight();
            Stratafront.LOGGER.warn(
                "[StrataFront DH] Declining DH surface override for {} (minY={}, height={}): "
                    + "Distant Horizons 3.3.4 FullDataPointUtil uses 12-bit height/minY fields (max 4096 blocks); "
                    + "higher tiers such as Olympus 6K would silently wrap modulo 4096. "
                    + "Use standard (1792) or Abyss 4K (4096) height tier for Distant Horizons.",
                serverLevel.dimension().identifier(), minY, height
            );
            return;
        }

        StrataSurfaceProvider provider = StrataSurfaceProvider.forGenerator(serverLevel, strataGenerator);
        StrataDhWorldGenerator generator = new StrataDhWorldGenerator(
            levelWrapper, serverLevel, strataGenerator.terrain(serverLevel.getSeed()), provider, DIAGNOSTICS
        );
        DhApiResult<Void> result = DhApi.worldGenOverrides.registerWorldGeneratorOverride(levelWrapper, generator);
        if (!result.success) {
            DIAGNOSTICS.recordRejectedOccupied();
            generator.close();
            Stratafront.LOGGER.warn(
                "[StrataFront DH] Could not register world generator override for {}: {}",
                provider.identity().toSafeString(), result.message
            );
            return;
        }

        StrataDhWorldGenerator previous = ACTIVE.put(levelWrapper, generator);
        if (previous != null) {
            previous.close();
        }
        DIAGNOSTICS.recordRegistration();
        Stratafront.LOGGER.info(
            "[StrataFront DH] Registered surface adapter for {} (plan={}, maxDetail={})",
            provider.identity().toSafeString(), plan, generator.getLargestDataDetailLevel()
        );
    }

    private static void onDhLevelUnload(IDhApiLevelWrapper levelWrapper) {
        StrataDhWorldGenerator removed = ACTIVE.remove(levelWrapper);
        if (removed != null) {
            removed.close();
            DIAGNOSTICS.recordUnload();
            Stratafront.LOGGER.info(
                "[StrataFront DH] Unloaded surface adapter; stats: {}", DIAGNOSTICS.summary()
            );
        }
    }

    private static void closeAll(String reason) {
        for (var entry : ACTIVE.entrySet()) {
            if (ACTIVE.remove(entry.getKey(), entry.getValue())) {
                entry.getValue().close();
                DIAGNOSTICS.recordUnload();
            }
        }
        if (DIAGNOSTICS.registrations() > 0) {
            Stratafront.LOGGER.info(
                "[StrataFront DH] Closed active adapters ({}); stats: {}", reason, DIAGNOSTICS.summary()
            );
        }
    }
}
