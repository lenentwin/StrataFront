package dev.stratafront.client;

import dev.stratafront.terrain.TerrainEngine;
import dev.stratafront.terrain.TerrainSettings;
import dev.stratafront.terrain.WorldOption;
import dev.stratafront.world.StrataHeightBypass;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class FieldAtlasViewTest {
    private static final long SEED = -7282931717569368816L;

    @Test
    void centerIsPlayerEvenAtNegativeCoordinatesAndOddGuiHeights() {
        for (int w : new int[]{308, 627, 1910, 187}) for (int h : new int[]{167, 327, 900}) {
            var view = FieldAtlasView.around(-1937, 64, w, h);
            var v = view.sampleView();
            assertTrue(Math.max(v.width(), v.height()) <= FieldAtlasView.MAX_SIDE);
            assertEquals(1, v.width() & v.height() & 1);
            assertEquals(-1937, v.blockX(v.width() * 0.5));
            assertEquals(64, v.blockZ(v.height() * 0.5));
            assertEquals(w / 2, view.mapX(-1937));
            assertEquals(h / 2, view.mapZ(64));
        }
    }

    @Test
    void zoomAnchorsCursorAndDragMovesNorthWestBeforeReturningToPlayer() {
        var start = FieldAtlasView.around(-100, 25, 600, 300).layer(AtlasRaster.Layer.HEIGHT);
        var moved = start.drag(25, 15);
        assertTrue(moved.x() < -100 && moved.z() < 25);
        var zoom = moved.zoom(450, 110, 2);
        assertEquals(moved.x() + 150 * moved.span() / 600, zoom.x() + 150 * zoom.span() / 600, 1e-8);
        assertEquals(moved.z() - 40 * moved.span() / 600, zoom.z() - 40 * zoom.span() / 600, 1e-8);
        var home = zoom.center(-100, 25).resize(308, 167);
        assertEquals(-100, home.x());
        assertEquals(25, home.z());
        assertEquals(512, home.span());
        assertEquals(AtlasRaster.Layer.HEIGHT, home.layer());
    }

    @Test
    void safeBoundsAndResolutionDoNotGrowWithScrollOrMouseTravel() {
        var view = FieldAtlasView.around(0, 0, 309, 168).zoom(1, 120, 999);
        assertEquals(128, view.span());
        var far = view.zoom(40, 100, -999).zoom(20, 130, -999).drag(-1e10, 1e10);
        assertEquals(8192, far.span());
        assertTrue(far.x() + far.span() / 2 <= StrataHeightBypass.SPAWN_LIMIT);
        assertTrue(far.z() - far.span() * far.height() / far.width() / 2 >= -StrataHeightBypass.SPAWN_LIMIT);
        assertThrows(IllegalArgumentException.class, () -> view.layer(AtlasRaster.Layer.RELIEF_3D));
        assertThrows(IllegalArgumentException.class, () -> view.drag(Double.NaN, 0));
    }

    @Test
    void hitReadsVisibleSampleNotAnOldLocationOrLayer() {
        var engine = new TerrainEngine(SEED, TerrainSettings.defaults()
            .withOption(WorldOption.WOODLAND_MIX, 1).withOption(WorldOption.WOODLAND_BIOMES, 1));
        var window = FieldAtlasView.around(1080, 1200, 25, 17);
        var raster = AtlasRaster.render(engine, window.sampleView(), () -> false);
        var center = window.pick(raster, 12, 8);
        assertEquals(engine.surfaceBiome(1080, 1200), center.biome());
        assertEquals(engine.sample(1080, 1200).height(), center.cell().height());
        assertNull(window.pick(raster, -1, 13));
        assertNull(window.pick(raster, 25, 4));
        assertNull(window.drag(15, 11).pick(raster, 12, 8));
        assertFalse(window.drag(15, 11).canRecolor(raster));
        var heightView = window.layer(AtlasRaster.Layer.HEIGHT);
        assertTrue(heightView.canRecolor(raster));
        assertNull(heightView.pick(raster, 12, 8));
        var recolored = AtlasRaster.recolor(raster, engine, heightView.layer());
        assertEquals(center, heightView.pick(recolored, 12, 8));
        assertNull(AtlasRaster.render(engine, window.sampleView(), () -> true));
    }

    @Test
    void twoLocalSnapshotsUseTheirExactSettingsAndBoundsWithoutSharingTerrain() {
        var old = new FieldAtlasView.Source(SEED,
            TerrainSettings.defaults().withAlgorithmVersion(TerrainSettings.LEGACY_ALGORITHM_VERSION),
            AtlasHeightTier.STANDARD.toWorldBounds());
        var custom = new FieldAtlasView.Source(SEED, AtlasPreset.INFINITE_PLAINS.settings(),
            AtlasHeightTier.DEEP.toWorldBounds());
        assertFalse(old.toString().contains(Long.toString(SEED)));
        var a = old.engine();
        var b = custom.engine();
        assertNotSame(a, old.engine());
        assertSame(old.settings(), a.settings());
        assertSame(custom.settings(), b.settings());
        assertEquals(old.bounds(), a.bounds());
        assertEquals(custom.bounds(), b.bounds());
        assertTrue(a.settings().isLegacyAlgorithmVersion());
        int delta = 0;
        for (int z : new int[]{-1123, 0, 1712}) for (int x : new int[]{-3304, 0, 1080}) {
            if (a.surfaceBiome(x, z) != b.surfaceBiome(x, z) || a.sample(x, z).height() != b.sample(x, z).height())
                delta++;
        }
        assertTrue(delta > 0);
    }

    @Test
    void waterlineRemainsDistinctFromThePredictedGround() {
        var engine = new TerrainEngine(SEED, TerrainSettings.defaults().withAlgorithmVersion(TerrainSettings.V2_ALGORITHM_VERSION));
        var window = FieldAtlasView.around(1080, 1280, 13, 9);
        var raster = AtlasRaster.render(engine, window.sampleView(), () -> false);
        var hit = window.pick(raster, 6, 4);
        assertTrue(hit.cell().waterLevel() > hit.cell().height());
        assertEquals(hit.cell().waterLevel(), hit.surfaceY());
        assertEquals(engine.sample(1080, 1280).height(), hit.cell().height());
    }
}
