package dev.stratafront.client;

import dev.stratafront.world.StrataHeightBypass;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class AtlasNavigationTest {
    private static final AtlasNavigation.Limits LIMITS = AtlasNavigation.limits(24576, 719, 241);

    @Test
    void acceptsSignedPairsTriplesAndLocatorTextWithoutUsingY() {
        var target = new AtlasNavigation.Point(53760, -53760);
        for (String input : new String[]{"53760 -53760", "  +53760\t−53760 ", "(53760,-53760)",
                "53760 -1450 -53760", "[53760, 715, -53760]", "/tp @s 53760 715 -53760",
                AtlasRaster.formatTeleportCommand(53760, 1600, -53760)}) {
            assertEquals(target, AtlasNavigation.parse(input, LIMITS).point(), input);
        }
        assertEquals(new AtlasNavigation.Point(-1947, 509), AtlasNavigation.parse("-1947 +509", LIMITS).point());
        assertEquals(new AtlasNavigation.Point(1629, -142),
            AtlasNavigation.parse("[1629, 691, -142]", LIMITS).point());
        assertEquals(new AtlasNavigation.Point(0, 0), AtlasNavigation.parse("0 0", LIMITS).point());
    }

    @Test
    void rejectsMalformedInputOtherCommandsAndOverflowWithoutAPartialTarget() {
        assertEquals(AtlasNavigation.Issue.EMPTY, AtlasNavigation.parse("   ", LIMITS).issue());
        for (String text : new String[]{"1", "1 2 3 4", "1,,3", "1, 2,", "1.5 0", "1,5 0",
                "1e2 2", "1 ~ 9", "NaN 3", "1\n2", "1 2\n/tp @s 0 0 0", "[1,2)", "(1 2",
                "/tp @p 0 0 0", "/tp @s 1 2", "/tp @s 1 2 3 debris", "/say 1 2", "/tp @s ~ ~ ~",
                "1 2" + " ".repeat(128) + "trailing"}) {
            var result = AtlasNavigation.parse(text, LIMITS);
            assertFalse(result.valid(), text);
            assertNull(result.point());
            assertEquals(AtlasNavigation.Issue.FORMAT, result.issue(), text);
        }
        for (String text : new String[]{"99999999999999 0", "-2147483648 0", "0 +2147483648"}) {
            assertEquals(AtlasNavigation.Issue.LIMIT, AtlasNavigation.parse(text, LIMITS).issue());
        }
    }

    @Test
    void limitsMatchTheMapClampAtBothZoomExtremesAndBothScreenSizes() {
        for (int[] screen : new int[][]{{427, 240}, {854, 480}, {960, 540}, {1920, 1080}}) {
            int width = screen[0], height = screen[1];
            var header = AtlasNavigation.header(width, 112, 156);
            assertTrue(header.x() >= AtlasParameterSearch.MARGIN + 112);
            assertTrue(header.x() + header.width() <= width - AtlasParameterSearch.MARGIN - 156);
            assertTrue(header.width() >= 48);
            var dialog = AtlasNavigation.dialog(width, height);
            assertTrue(dialog.x() > 0 && dialog.y() > 0);
            assertTrue(dialog.x() + dialog.width() <= width);
            assertTrue(dialog.inputY() + 19 < dialog.buttonsY());
            assertTrue(dialog.buttonsY() + 20 <= height);
            assertTrue(dialog.left() + dialog.buttonWidth() * 2 + 6 <= dialog.x() + dialog.width());
            var layout = AtlasParameterSearch.computeLayout(width, height, false, false);
            for (double span : new double[]{192, 24576, 65536}) {
                var limits = AtlasNavigation.limits(span, layout.mapWidth(), layout.mapHeight());
                assertEquals(AtlasRaster.clampCenter(StrataHeightBypass.SPAWN_LIMIT, span), limits.x());
                assertEquals(AtlasRaster.clampCenter(StrataHeightBypass.SPAWN_LIMIT,
                    span * layout.mapHeight() / layout.mapWidth()), limits.z());
                for (int sign : new int[]{-1, 1}) {
                    int x = sign * limits.x(), z = sign * limits.z();
                    assertEquals(new AtlasNavigation.Point(x, z), AtlasNavigation.parse(x + " " + z, limits).point());
                    assertEquals(AtlasNavigation.Issue.LIMIT, AtlasNavigation.parse((x + sign) + " 0", limits).issue());
                    assertEquals(AtlasNavigation.Issue.LIMIT, AtlasNavigation.parse("0 " + (z + sign), limits).issue());
                }
            }
        }
    }

    @Test
    void targetMarkerIsMapLocalAndDisappearsWhenPannedOutOfView() {
        var view = new AtlasRaster.View(53760, -53760, 24576, 360, 120, AtlasRaster.Layer.HEIGHT);
        var raster = new AtlasRaster.Raster(view, new int[360 * 120], null, null, null);
        var target = new AtlasNavigation.Point(53760, -53760);
        assertEquals(new AtlasNavigation.Pixel(359, 120),
            AtlasNavigation.marker(target, raster, null, 0.5, 719, 241));
        assertNull(AtlasNavigation.marker(new AtlasNavigation.Point(0, 0), raster, null, 0.5, 719, 241));
    }
}
