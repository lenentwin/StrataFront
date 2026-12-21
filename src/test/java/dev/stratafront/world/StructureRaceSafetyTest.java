package dev.stratafront.world;

import java.lang.reflect.Proxy;
import java.util.List;
import net.minecraft.CrashReport;
import net.minecraft.ReportedException;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import net.minecraft.world.level.StructureManager;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import sun.misc.Unsafe;

import java.lang.reflect.Field;

import static org.junit.jupiter.api.Assertions.*;

final class StructureRaceSafetyTest {
    @BeforeAll
    static void bootstrapMinecraft() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    private static StructureManager dummyStructureManager() throws Exception {
        Field f = Unsafe.class.getDeclaredField("theUnsafe");
        f.setAccessible(true);
        Unsafe unsafe = (Unsafe) f.get(null);
        return (StructureManager) unsafe.allocateInstance(StructureManager.class);
    }

    @Test
    void classifiesOnlyUnavailableChunkErrors() {
        IllegalStateException unavailable = new IllegalStateException("Requested chunk unavailable during world generation");
        ReportedException wrapped = new ReportedException(CrashReport.forThrowable(unavailable, "Exception generating new chunk"));

        assertTrue(StrataGenerator.isUnavailableChunkError(unavailable));
        assertTrue(StrataGenerator.isUnavailableChunkError(wrapped));
        assertFalse(StrataGenerator.isUnavailableChunkError(new IllegalStateException("Unrelated state error")));
        assertFalse(StrataGenerator.isUnavailableChunkError(new NullPointerException("boom")));
        assertFalse(StrataGenerator.isUnavailableChunkError(null));
    }

    @Test
    void safeStartsReturnsEmptyWhenNeighborChunkMissingOrUnavailableUnderConcurrency() throws Exception {
        StructureManager structures = dummyStructureManager();

        WorldGenLevel missingNeighbor = (WorldGenLevel) Proxy.newProxyInstance(
            WorldGenLevel.class.getClassLoader(),
            new Class<?>[]{WorldGenLevel.class},
            (proxy, method, args) -> {
                if ("hasChunk".equals(method.getName())) {
                    return false;
                }
                throw new AssertionError("Unexpected call: " + method.getName());
            }
        );
        assertEquals(List.of(), StrataGenerator.safeStartsForStructure(missingNeighbor, null, structures, -337, -362, s -> true));

        WorldGenLevel racingRegion = (WorldGenLevel) Proxy.newProxyInstance(
            WorldGenLevel.class.getClassLoader(),
            new Class<?>[]{WorldGenLevel.class},
            (proxy, method, args) -> {
                if ("hasChunk".equals(method.getName())) {
                    return true;
                }
                if ("getChunk".equals(method.getName()) && args != null && args.length == 4 && args[2] == ChunkStatus.STRUCTURE_REFERENCES) {
                    IllegalStateException cause = new IllegalStateException("Requested chunk unavailable during world generation");
                    throw new ReportedException(CrashReport.forThrowable(cause, "Exception generating new chunk"));
                }
                throw new AssertionError("Unexpected call: " + method.getName());
            }
        );
        List<StructureStart> result = StrataGenerator.safeStartsForStructure(racingRegion, null, structures, -337, -362, s -> true);
        assertTrue(result.isEmpty());

        WorldGenLevel unrelatedFailure = (WorldGenLevel) Proxy.newProxyInstance(
            WorldGenLevel.class.getClassLoader(),
            new Class<?>[]{WorldGenLevel.class},
            (proxy, method, args) -> {
                if ("hasChunk".equals(method.getName())) {
                    return true;
                }
                if ("getChunk".equals(method.getName())) {
                    throw new IllegalStateException("Corrupt state");
                }
                throw new AssertionError("Unexpected call: " + method.getName());
            }
        );
        assertThrows(IllegalStateException.class,
            () -> StrataGenerator.safeStartsForStructure(unrelatedFailure, null, structures, 0, 0, s -> true));
    }
}
