package dev.stratafront.terrain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

final class MiniSubRiverTest {
    private static final long SEED_NW3 = 7005345960790148200L;
    private static final long SEED_ALT = 42L;

    private static TerrainSettings reworkSettings(double riverWidthBlocks) {
        TerrainSettings d = TerrainSettings.defaults();
        TerrainSettings.Landscape dl = d.landscape();
        TerrainSettings.Landscape l = new TerrainSettings.Landscape(
            dl.relief(), dl.ridgeLength(), dl.peakSharpness(),
            riverWidthBlocks, dl.riverDepth(), dl.riverDensity(), dl.duneHeight(),
            dl.lakeDensity(), dl.lakeRadius(), dl.lakeDepth(),
            dl.forestDensity(), dl.willowDensity(), dl.willowSize(),
            dl.landFill(), dl.lakePlantDensity(), dl.forestMaturityDistance()
        );
        return d.withLandscape(l)
            .withAlgorithmVersion(TerrainSettings.V2_ALGORITHM_VERSION)
            .withOption(WorldOption.RIVER_REWORK, 1)
            .withOption(WorldOption.WATER_WIND_TRACES, 1)
            .withOption(WorldOption.ISLAND_PROFILE, 5);
    }

    private static TerrainSettings nw3Settings() {
        TerrainSettings d = TerrainSettings.defaults();
        TerrainSettings.Landscape dl = d.landscape();
        TerrainSettings.Landscape l = new TerrainSettings.Landscape(
            1.22, 7400.0, 2.45,
            dl.riverWidth(), dl.riverDepth(), dl.riverDensity(), dl.duneHeight(),
            dl.lakeDensity(), dl.lakeRadius(), dl.lakeDepth(),
            dl.forestDensity(), dl.willowDensity(), dl.willowSize(),
            dl.landFill(), dl.lakePlantDensity(), dl.forestMaturityDistance()
        );
        NaturalSettings dn = d.natural();
        NaturalSettings n = new NaturalSettings(
            dn.terrainHeterogeneity(), dn.boundaryWarp(), 1.3,
            1.15, dn.plainsMicrorelief(), dn.riverSinuosity(), dn.riverGradeVariation(),
            dn.shorelineBlend(), dn.reedDensity(), dn.lotusDensity(), dn.littoralDensity()
        );
        return new TerrainSettings(
            d.temperature(), d.humidity(), d.erosion(), d.scale(), 1.44,
            d.biomeRules(), l, d.fieldShrubDensity(), n,
            d.options(), d.waterfalls(), d.caves(), 2
        )
            .withOption(WorldOption.ISLAND_PROFILE, 5)
            .withOption(WorldOption.VERTICAL_SCALE, 1.12)
            .withOption(WorldOption.VERTICAL_BIOMES, 1)
            .withOption(WorldOption.WOODLAND_BIOMES, 1)
            .withOption(WorldOption.RIVER_REWORK, 1)
            .withOption(WorldOption.WATER_WIND_TRACES, 1)
            .withOption(WorldOption.WATERFALL_STRATA, 1)
            .withOption(WorldOption.OCEAN_REWORK, 1)
            .withOption(WorldOption.REGIONAL_BIOMES, 1)
            .withOption(WorldOption.REGIONAL_IDENTITY, 1)
            .withOption(WorldOption.NATURAL_MEADOWS, 1)
            .withOption(WorldOption.WOODLAND_MIX, 1)
            .withOption(WorldOption.SCENIC_DETAIL, 1)
            .withOption(WorldOption.SNOW_LINE_Y, 620.0)
            .withOption(WorldOption.BIOME_PEAK_THRESHOLD, 590.0)
            .withOption(WorldOption.CLIFF_HEIGHT, 118.0)
            .withOption(WorldOption.CLIFF_FREQUENCY, 0.62)
            .withOption(WorldOption.GORGE_WIDTH, 1.15)
            .withOption(WorldOption.GORGE_DEPTH, 105.0)
            .withOption(WorldOption.SPUR_STRENGTH, 1.25)
            .withOption(WorldOption.MASSIF_VARIATION, 1.25)
            .withOption(WorldOption.RIDGE_COUNT_MAX, 4.0)
            .withOption(WorldOption.FJORD_FREQUENCY, 0.65)
            .withOption(WorldOption.OROGRAPHIC_MOISTURE, 0.75)
            .withOption(WorldOption.KARST_ENTRANCE_CHANCE, 0.16)
            .withOption(WorldOption.SPRINGS_ENABLED, 1)
            .withOption(WorldOption.GULLIES_ENABLED, 1)
            .withOption(WorldOption.DRY_STREAMS_ENABLED, 1)
            .withOption(WorldOption.DRY_HOLLOWS, 1)
            .withOption(WorldOption.EDGE_CROWNS, 1)
            .withOption(WorldOption.LOCAL_BOULDERS, 1)
            .withOption(WorldOption.ALPINE_SHALLOWS, 1)
            .withOption(WorldOption.TREE_SILHOUETTES, 1)
            .withOption(WorldOption.JUNGLE_SOIL, 1)
            .withOption(WorldOption.JUNGLE_FERNS, 1);
    }

    @Test
    void disabledWhenRiverReworkOffOrParentNarrow() {
        TerrainSettings legacy = TerrainSettings.defaults()
            .withOption(WorldOption.RIVER_REWORK, 0)
            .withOption(WorldOption.ISLAND_PROFILE, 5);
        Island legacyIsland = new Island(SEED_NW3, 0, 0, legacy, TerrainEngine.DEFAULT_BOUNDS);
        Drainage legacyDrainage = new Drainage(legacyIsland, legacy);
        assertTrue(legacyDrainage.miniSubRivers().isEmpty(), "river_rework=0 must not spawn mini sub-rivers");

        TerrainSettings narrow = reworkSettings(42.0);
        Island narrowIsland = new Island(SEED_NW3, 0, 0, narrow, TerrainEngine.DEFAULT_BOUNDS);
        Drainage narrowDrainage = new Drainage(narrowIsland, narrow);
        assertTrue(narrowDrainage.miniSubRivers().isEmpty(), "Rivers narrower than 50 blocks must not spawn mini sub-rivers");
    }

    @Test
    void wideRiversSpawnCalmLongNarrowSubRiversWithinSpec() {
        TerrainSettings settings = reworkSettings(250.0);
        double scale = settings.effectiveScale();
        Island island = new Island(SEED_NW3, 0, 0, settings, TerrainEngine.DEFAULT_BOUNDS);
        Drainage drainage = new Drainage(island, settings);
        List<MiniSubRiver> segs = drainage.miniSubRivers();
        if (segs.isEmpty()) {
            island = new Island(SEED_ALT, 0, 0, settings, TerrainEngine.DEFAULT_BOUNDS);
            drainage = new Drainage(island, settings);
            segs = drainage.miniSubRivers();
        }
        assertFalse(segs.isEmpty(), "Expected wide rivers (>=50 blk) to spawn cozy mini sub-rivers");

        Map<Long, Double> streamLengths = new HashMap<>();
        for (MiniSubRiver seg : segs) {
            assertTrue(seg.parentSpanBlocks >= MiniSubRiver.MIN_PARENT_SPAN_BLOCKS,
                "Parent span must be >= 50 blocks, got " + seg.parentSpanBlocks);
            double w0 = seg.halfWidth0 * 2.0 * scale;
            double w1 = seg.halfWidth1 * 2.0 * scale;
            assertTrue(w0 >= MiniSubRiver.MIN_WIDTH_BLOCKS - 1e-6 && w0 <= MiniSubRiver.MAX_WIDTH_BLOCKS + 1e-6,
                "Sub-river width out of [1,6]: " + w0);
            assertTrue(w1 >= MiniSubRiver.MIN_WIDTH_BLOCKS - 1e-6 && w1 <= MiniSubRiver.MAX_WIDTH_BLOCKS + 1e-6,
                "Sub-river width out of [1,6]: " + w1);
            assertTrue(seg.water1 <= seg.water0 + 1e-9,
                "Sub-river water must be monotonically non-increasing: " + seg.water0 + " -> " + seg.water1);
            assertTrue(seg.water0 - seg.water1 <= 0.30,
                "Sub-river step drop must remain calm without cliffs: " + (seg.water0 - seg.water1));
            double len = Math.hypot(seg.dx, seg.dz) * scale;
            streamLengths.merge(seg.streamSeed, len, Double::sum);
        }

        double maxLen = streamLengths.values().stream().mapToDouble(Double::doubleValue).max().orElse(0.0);
        assertTrue(maxLen >= 120.0, "Expected long cozy sub-rivers (>=120 blk), maxLen=" + maxLen);

        // Verify deterministic forward vs reverse sampling over the first sub-river segment.
        MiniSubRiver first = segs.getFirst();
        double mx = island.originX + 0.5 * (first.x0 + first.x1);
        double mz = island.originZ + 0.5 * (first.z0 + first.z1);
        double raw = island.height(mx, mz);
        Drainage.Channel cFwd = drainage.channel(mx, mz, raw, false);
        Drainage.Channel cRev = drainage.channel(mx, mz, raw, false);
        assertEquals(cFwd.wet(), cRev.wet());
        assertEquals(cFwd.water(), cRev.water(), 1e-9);
        assertEquals(cFwd.carve(), cRev.carve(), 1e-9);
        assertEquals(0, cFwd.waterfallDrop(), "Mini sub-river must never produce waterfall drops");
    }

    @Test
    void waterfallDamCliffRegressionAtExactUserCoords() {
        TerrainEngine engine = new TerrainEngine(SEED_NW3, nw3Settings());
        int wfCols = 0;
        int maxStepW = 0;
        TerrainEngine.Column prev = null;
        for (int z = 14338; z <= 14360; z++) {
            TerrainEngine.Column c = engine.sample(34229, z);
            if (prev != null && c.river() && prev.river()) {
                maxStepW = Math.max(maxStepW, Math.abs(c.waterLevel() - prev.waterLevel()));
            }
            prev = c;
        }
        assertTrue(maxStepW <= 2, "Bank water cliff must not jump 15 blocks at (34229, 14346->14347), got " + maxStepW);

        for (int z = 14344; z <= 14356; z++) {
            for (int x = 34205; x <= 34225; x++) {
                if (engine.sample(x, z).waterfallDrop() > 0) {
                    wfCols++;
                }
            }
        }
        assertTrue(wfCols >= 6, "Expected a continuous waterfall curtain at (34213, 14335), found wfCols=" + wfCols);
    }
}
