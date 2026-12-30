package dev.stratafront.terrain;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

final class VolcanoCalderaFluidTest {
    private static TerrainSettings withMountainsAndVs(TerrainSettings d, double mountains, double vs, int profile) {
        TerrainSettings base = new TerrainSettings(
            d.temperature(),
            d.humidity(),
            d.erosion(),
            d.scale(),
            mountains,
            d.biomeRules(),
            d.landscape(),
            d.fieldShrubDensity(),
            d.natural(),
            d.options(),
            d.waterfalls(),
            d.caves(),
            d.algorithmVersion()
        );
        return base
            .withOption(WorldOption.VOLCANO_FREQUENCY, 1.0)
            .withOption(WorldOption.VERTICAL_SCALE, vs)
            .withOption(WorldOption.ISLAND_PROFILE, profile);
    }

    @Test
    void volcanoFluidNeverRisesAboveCraterRimAcrossHeightTiersAndScales() {
        record Case(String name, WorldBounds bounds, TerrainSettings settings) {}
        TerrainSettings d = TerrainSettings.defaults();
        Case[] cases = {
            new Case("STANDARD_P0", TerrainEngine.DEFAULT_BOUNDS, withMountainsAndVs(d, d.mountains(), 1.12, 0)),
            new Case("STANDARD_P5", TerrainEngine.DEFAULT_BOUNDS, withMountainsAndVs(d, 1.44, 1.12, 5)),
            new Case("GIGAPHILIA_P0", new WorldBounds(-304, 4096, 63), withMountainsAndVs(d, 3500.0 / 1400.0, 1.85, 0)),
            new Case("GIGAPHILIA_P5", new WorldBounds(-304, 4096, 63), withMountainsAndVs(d, 3500.0 / 1400.0, 1.85, 5)),
            new Case("EXTENDED_P0", new WorldBounds(-256, 2288, 63), withMountainsAndVs(d, 1880.0 / 1400.0, 1.15, 0)),
            new Case("OLYMPUS_HIGH_VS", new WorldBounds(-256, 6144, 63), withMountainsAndVs(d, 3.0, 2.5, 0)),
            new Case("VANILLA_320", new WorldBounds(-64, 384, 63), withMountainsAndVs(d, 1.5, 1.0, 0)),
            new Case("VANILLA_VS2", new WorldBounds(-64, 384, 63), withMountainsAndVs(d, 1.5, 2.0, 0)),
            new Case("VOLC_TALL_VS15", TerrainEngine.DEFAULT_BOUNDS, withMountainsAndVs(d, 2.0, 1.5, 0)),
            new Case("VOLC_EXTREME_VS4", TerrainEngine.DEFAULT_BOUNDS, withMountainsAndVs(d, 2.2, 4.0, 0)),
        };

        int verifiedVolcanoes = 0;
        for (Case c : cases) {
            for (long seed : new long[]{42L, -7282931717569368816L, 123456789L, 99999L}) {
                TerrainEngine engine = new TerrainEngine(seed, c.settings(), c.bounds());
                Island island = new Island(seed, 0, 0, c.settings(), c.bounds());
                Island.VolcanoSpec v = island.volcano();
                if (v == null) {
                    continue;
                }
                double calR = v.calderaRadius();
                int centerFluid = island.sampleVolcano(v.worldX(), v.worldZ()).fluidY();
                if (centerFluid == Integer.MIN_VALUE) {
                    continue;
                }
                verifiedVolcanoes++;
                int minRim = Integer.MAX_VALUE;
                double blockScale = c.settings().effectiveScale();
                for (int i = 0; i < 32; i++) {
                    double ang = i * (Math.PI * 2.0 / 32.0);
                    // Probe right outside the caldera fluid boundary where vertical walls would protrude.
                    for (double mul : new double[]{0.955, 1.0, 1.05}) {
                        double sx = v.worldX() + Math.cos(ang) * calR * mul;
                        double sz = v.worldZ() + Math.sin(ang) * calR * mul;
                        Island.VolcanoSample vs = island.sampleVolcano(sx, sz);
                        if (vs.inCaldera()) {
                            continue;
                        }
                        int bx = (int) Math.round((sx - 6500.0) * blockScale);
                        int bz = (int) Math.round((sz - 10400.0) * blockScale);
                        TerrainEngine.Column col = engine.sample(bx, bz);
                        minRim = Math.min(minRim, col.height());
                    }
                }
                if (minRim != Integer.MAX_VALUE) {
                    assertTrue(centerFluid <= minRim,
                        c.name + " seed=" + seed + ": volcano fluidY=" + centerFluid
                            + " exceeds crater rim height=" + minRim + " (towering fluid cylinder!)");
                }
            }
        }
        assertTrue(verifiedVolcanoes >= 4, "Expected at least 4 valid volcanoes verified, got " + verifiedVolcanoes);
    }

    @Test
    void volcanoConeShieldBlocksExternalRiversLakesTunnelsAndWaterWalls() {
        TerrainSettings settings = TerrainSettings.defaults()
            .withOption(WorldOption.VOLCANO_FREQUENCY, 1.0);
        int checkedVolcanoes = 0;
        int checkedUpperColumns = 0;
        int checkedShieldRing = 0;
        int[][] dirs = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};

        for (long seed : new long[]{42L, 123456789L, -7282931717569368816L, 99999L, 2026090L}) {
            TerrainEngine engine = new TerrainEngine(seed, settings);
            Island island = new Island(seed, 0, 0, settings);
            Island.VolcanoSpec v = island.volcano();
            if (v == null) {
                engine.clearCaches();
                continue;
            }
            checkedVolcanoes++;
            double blockScale = settings.effectiveScale();
            int centerBx = (int) Math.round((v.worldX() - 6500.0) * blockScale);
            int centerBz = (int) Math.round((v.worldZ() - 10400.0) * blockScale);
            int scanR = (int) Math.ceil(v.radius() * 1.15 * blockScale);
            int step = Math.max(8, scanR / 28);
            for (int dz = -scanR; dz <= scanR; dz += step) {
                for (int dx = -scanR; dx <= scanR; dx += step) {
                    int bx = centerBx + dx;
                    int bz = centerBz + dz;
                    double sx = 6500.0 + bx / blockScale;
                    double sz = 10400.0 + bz / blockScale;
                    Island.VolcanoSample vs = island.sampleVolcano(sx, sz);
                    if (vs.influence() >= 0.72 || vs.inCaldera()) {
                        checkedUpperColumns++;
                        TerrainEngine.Column col = engine.sample(bx, bz);
                        assertFalse(col.river(),
                            "External river must not intrude on upper volcano cone (seed=" + seed + ", inf=" + vs.influence() + ")");
                        assertFalse(col.underground().present(),
                            "Underground river must not carve upper volcano cone/caldera (seed=" + seed + ", inf=" + vs.influence() + ")");
                        if (vs.inCaldera() && vs.active()) {
                            assertFalse(col.lake(),
                                "External lake must not flood active lava caldera (seed=" + seed + ")");
                        }
                    } else if (vs.influence() >= 0.34) {
                        checkedShieldRing++;
                        TerrainEngine.Column col = engine.sample(bx, bz);
                        if ((col.river() || col.lake()) && col.waterfallDrop() <= 0 && col.waterLevel() > col.height()) {
                            for (int[] d : dirs) {
                                TerrainEngine.Column nb = engine.sample(bx + d[0], bz + d[1]);
                                if (nb.waterLevel() == TerrainEngine.NO_WATER && !nb.underground().present()) {
                                    assertTrue(nb.height() >= col.waterLevel() - 1,
                                        "Hanging water wall on volcano shield ring at seed=" + seed
                                            + " (" + bx + "," + bz + ") wl=" + col.waterLevel() + " adjDryH=" + nb.height()
                                            + " inf=" + vs.influence());
                                }
                            }
                        }
                    }
                }
            }
            engine.clearCaches();
        }
        assertTrue(checkedVolcanoes >= 2, "Expected >=2 volcanoes checked, got " + checkedVolcanoes);
        assertTrue(checkedUpperColumns >= 100, "Expected >=100 upper cone columns checked, got " + checkedUpperColumns);
        assertTrue(checkedShieldRing >= 100, "Expected >=100 flank shield ring columns checked, got " + checkedShieldRing);
    }
}
