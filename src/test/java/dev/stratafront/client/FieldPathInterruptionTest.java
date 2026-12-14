package dev.stratafront.client;

import com.google.gson.JsonParser;
import dev.stratafront.client.FieldLine.Point;
import dev.stratafront.client.FieldPath.Status;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class FieldPathInterruptionTest {
    private static final Point A = new Point(-1, -1), B = new Point(0, 0);
    private static final FieldAtlasView VIEW = new FieldAtlasView(-1, -1, 120, 308, 167, AtlasRaster.Layer.HEIGHT);
    private static final BlockPos ORIGIN = new BlockPos(-1, 71, -1);

    private static FieldPathSearch search() {
        return new FieldPathSearch(VIEW, A, B, ORIGIN.getX(), ORIGIN.getY(), ORIGIN.getZ());
    }

    private static FieldPathSearch found() {
        var s = search();
        for (int i = 0; i < 24 && s.result() == null; i++) {
            s.refresh((x, z) -> 70, Runnable::run);
            s.poll();
        }
        assertNotNull(s.result());
        assertEquals(Status.FOUND, s.result().status());
        assertEquals(java.util.List.of(A, B), s.result().steps());
        return s;
    }

    @Test void onlyVerifiedFloorAndLowerSupportRemovalHaveSpecificCause() {
        for (int y : new int[]{69, 70}) {
            var s = found();
            assertTrue(s.mark(-1, y, -1, true));
            assertNull(s.result());
            assertTrue(s.stale(-1, 71, -1));
            assertFalse(s.mark(-1, y, -1, true)); // no stale answer to diagnose further
        }
        var corner = found();
        assertTrue(corner.mark(-1, 69, 0, true)); // required flank, not a rendered step
        assertNull(corner.result());
    }

    @Test void genericEditsStayNeutralButStillHideTheAnswer() {
        var materialChange = found();
        assertFalse(materialChange.mark(-1, 69, -1, false));
        assertNull(materialChange.result());

        var headroomChange = found();
        assertFalse(headroomChange.mark(-1, 71, -1, true));
        assertNull(headroomChange.result());

        var offRoute = found();
        assertFalse(offRoute.mark(-2, 69, -2, true));
        assertNull(offRoute.result()); // conservative existing invalidation
    }

    @Test void outsideAndDeepChangesKeepTheVerifiedAnswer() {
        var s = found();
        var answer = s.result();
        assertFalse(s.mark(-1, 68, -1, true));
        assertFalse(s.mark(200, 70, 200, true));
        assertSame(answer, s.result());
    }

    @Test void unloadRequiresAnActuallyUsedChunkIncludingDiagonalSafetyFlanks() {
        var s = found();
        assertTrue(s.usesChunk(-1, -1));
        assertTrue(s.usesChunk(0, 0));
        assertTrue(s.usesChunk(-1, 0));
        assertTrue(s.usesChunk(0, -1));
        assertFalse(s.usesChunk(-2, 0)); // nearby but unnecessary
        s.cancel();
        assertFalse(s.usesChunk(-1, -1));
        assertNull(s.result());
    }

    @Test void pendingOrFailedSearchCannotDiagnoseAnOldRoute() {
        var s = search();
        assertFalse(s.usesChunk(-1, -1));
        assertFalse(s.mark(-1, 70, -1, true));

        var noPath = search();
        for (int i = 0; i < 24 && noPath.result() == null; i++) {
            noPath.refresh((x, z) -> FieldPath.BLOCKED, Runnable::run);
            noPath.poll();
        }
        assertNotNull(noPath.result());
        assertEquals(Status.NONE, noPath.result().status());
        assertFalse(noPath.usesChunk(-1, -1));
        assertFalse(noPath.mark(-1, 70, -1, true));
        assertNull(noPath.result());
    }

    @Test void pauseIsScopedToUnchangedPlayerAndViewDistance() {
        var p = new FieldAtlasScreen.RoutePause("path_chunk_unloaded", ORIGIN, 5);
        assertTrue(p.appliesTo(ORIGIN, 5));
        assertFalse(p.appliesTo(ORIGIN.above(), 5));
        assertFalse(p.appliesTo(ORIGIN, 4));
    }

    @Test void bothLocalesKeepSpecificCausesAndTheLegacyLimitDistinct() throws Exception {
        translations("ru_ru", "Проверяю сухой путь…", "Чанк пути выгружен. Перепроверяю…",
            "Опора пути изменилась. Перепроверяю…", "Достигнут предел поиска. Выбери B ближе.");
        translations("en_us", "Checking a dry route…", "Route chunk unloaded. Rechecking…",
            "Route support changed. Rechecking…", "Search limit reached. Pick a closer B.");
    }

    private static void translations(String locale, String wait, String unload, String support, String limit)
            throws Exception {
        var stream = FieldPathInterruptionTest.class.getResourceAsStream(
            "/assets/stratafront_wgo/lang/" + locale + ".json");
        assertNotNull(stream);
        try (var reader = new InputStreamReader(stream, StandardCharsets.UTF_8)) {
            var keys = JsonParser.parseReader(reader).getAsJsonObject();
            String root = "stratafront_wgo.field.path_";
            assertEquals(wait, keys.get(root + "wait").getAsString());
            assertEquals(unload, keys.get(root + "chunk_unloaded").getAsString());
            assertEquals(support, keys.get(root + "support_changed").getAsString());
            assertEquals(limit, keys.get(root + "limit").getAsString());
        }
    }
}
