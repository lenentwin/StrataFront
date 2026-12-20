package dev.stratafront.terrain;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.ByteBuffer;
import java.security.MessageDigest;
import java.util.EnumMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

final class HydrologyP1CoreTest {
    private static final long[] SEEDS = {7005345960790148200L, -7282931717569368816L, 42L};

    private static TerrainSettings v3Settings(double riverWidthBlocks) {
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
            .withAlgorithmVersion(TerrainSettings.V3_ALGORITHM_VERSION)
            .withOption(WorldOption.ISLAND_PROFILE, 5)
            .withOption(WorldOption.RIVER_REWORK, 1)
            .withOption(WorldOption.WATER_WIND_TRACES, 1)
            .withOption(WorldOption.REGIONAL_IDENTITY, 1);
    }

    private static String v2Hash(long seed) throws Exception {
        TerrainSettings s = TerrainSettings.defaults()
            .withAlgorithmVersion(TerrainSettings.V2_ALGORITHM_VERSION)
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
        TerrainSettings.Landscape dl = s.landscape();
        s = s.withLandscape(new TerrainSettings.Landscape(
            1.22, 7400.0, 2.45,
            dl.riverWidth(), dl.riverDepth(), dl.riverDensity(), dl.duneHeight(),
            dl.lakeDensity(), dl.lakeRadius(), dl.lakeDepth(),
            dl.forestDensity(), dl.willowDensity(), dl.willowSize(),
            dl.landFill(), dl.lakePlantDensity(), dl.forestMaturityDistance()
        ));
        NaturalSettings dn = s.natural();
        NaturalSettings nat = new NaturalSettings(
            dn.terrainHeterogeneity(), dn.boundaryWarp(), 1.3,
            1.15, dn.plainsMicrorelief(), dn.riverSinuosity(), dn.riverGradeVariation(),
            dn.shorelineBlend(), dn.reedDensity(), dn.lotusDensity(), dn.littoralDensity()
        );
        TerrainSettings.Landscape fl = s.landscape();
        s = new TerrainSettings(
            s.temperature(), s.humidity(), s.erosion(), s.scale(), 1.44,
            s.biomeRules(), fl, s.fieldShrubDensity(), nat,
            s.options(), s.waterfalls(), s.caves(), TerrainSettings.V2_ALGORITHM_VERSION
        );
        TerrainEngine engine = new TerrainEngine(seed, s);
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        ByteBuffer buf = ByteBuffer.allocate(64);
        for (int gx = -16; gx < 16; gx++) {
            for (int gz = -16; gz < 16; gz++) {
                TerrainEngine.Column col = engine.sample(gx * 64, gz * 64);
                buf.clear();
                buf.putInt(col.height());
                buf.putInt(col.waterLevel());
                buf.putInt(col.biome().ordinal());
                buf.putInt(col.river() ? 1 : 0);
                buf.putInt(col.lake() ? 1 : 0);
                buf.putInt(col.waterfallDrop());
                md.update(buf.array(), 0, buf.position());
            }
        }
        return HexFormat.of().formatHex(md.digest());
    }

    @Test
    void v2SavesRemainBitIdenticalAfterAddingV3() throws Exception {
        assertEquals("d1491be6ede48a3907d381b1264058959f01f9cf1660272fbd5e714379b4a94e", v2Hash(7005345960790148200L));
        assertEquals("a485d28034db6ca7ac6ffef28942afe2d454bfc5dcaa52688339899e57c7a018", v2Hash(-7282931717569368816L));
        assertEquals("684157b3a48510d66cfbe13177fb220ab478c4bd8cf5a6c948d69ff8591d1444", v2Hash(42L));
    }

    @Test
    void v3GraphIsAcyclicMassBalancedWithTieredLakesAndNarrowHeadwaters() {
        TerrainSettings s = v3Settings(250.0);
        double scale = s.effectiveScale();
        for (long seed : SEEDS) {
            Island island = new Island(seed, 0, 0, s, TerrainEngine.DEFAULT_BOUNDS);
            Drainage drainage = new Drainage(island, s);
            HydrologyGraph graph = drainage.hydrologyGraph();
            assertFalse(graph.nodes().isEmpty(), "Expected non-empty v3 HydrologyGraph for seed " + seed);

            HydrologyGraph.ValidationReport vr = graph.validate(1e-3, 1e-3);
            assertTrue(vr.ok(), "Graph validation failed for seed " + seed + ": " + vr);

            // Check tiered lake hierarchy (major + regional + network all populated naturally)
            Map<LakeBasins.Tier, Integer> tiers = new EnumMap<>(LakeBasins.Tier.class);
            for (LakeBasins.Basin b : drainage.lakes().basins()) {
                tiers.merge(b.tier(), 1, Integer::sum);
                if (b.tier() != LakeBasins.Tier.POND) {
                    assertTrue(b.equivalentRadiusBlocks() >= 200.0 - 1e-6,
                        "Networked/regional/major lakes must have eqRadius >= 200 blk, got " + b.equivalentRadiusBlocks());
                    assertNotNull(b.balance(), "v3 lake must include water balance metadata");
                }
            }
            assertTrue(tiers.getOrDefault(LakeBasins.Tier.NETWORK, 0) > 0,
                "Expected small networked lakes (200-400 blk) for seed " + seed + ", tiers=" + tiers);
            assertTrue(tiers.getOrDefault(LakeBasins.Tier.REGIONAL, 0) > 0,
                "Expected regional lakes (400-800 blk) for seed " + seed + ", tiers=" + tiers);

            // Check narrow headwaters and zero dry dead-end MiniSubRivers
            int hwCount = 0;
            int narrowHw = 0;
            for (HydrologyGraph.Edge e : graph.edges()) {
                if (e.kind() == HydrologyGraph.EdgeKind.MAIN || e.kind() == HydrologyGraph.EdgeKind.TRIBUTARY) {
                    HydrologyGraph.Node from = graph.nodes().get(e.fromNode());
                    if (from.kind() == HydrologyGraph.NodeKind.HEADWATER && e.lengthBlocks() > 30.0) {
                        hwCount++;
                        if (e.widthStartBlocks() <= 10.0) narrowHw++;
                    }
                }
            }
            assertTrue(hwCount > 0 && (double) narrowHw / hwCount >= 0.75,
                "Expected >=75% of v3 headwaters to start narrow (<=10 blk), got " + narrowHw + "/" + hwCount);

            // Verify MiniSubRiver outgoing side-channels are kept and zero end on dry land
            List<MiniSubRiver> minis = drainage.miniSubRivers();
            assertFalse(minis.isEmpty(), "v3 must retain calm MiniSubRiver side-channels / tributaries");
            for (MiniSubRiver ms : minis) {
                double mx = island.originX + 0.5 * (ms.x0 + ms.x1);
                double mz = island.originZ + 0.5 * (ms.z0 + ms.z1);
                double raw = island.height(mx, mz);
                double w = 0.5 * (ms.water0 + ms.water1);
                assertTrue(raw - w <= 3.51, "MiniSubRiver over-cut > 3.5 blk");
                assertTrue(w - raw <= 2.51, "MiniSubRiver floating > 2.5 blk");
                double w0 = ms.halfWidth0 * 2.0 * scale;
                assertTrue(w0 >= MiniSubRiver.MIN_WIDTH_BLOCKS - 1e-6 && w0 <= MiniSubRiver.V3_MAX_WIDTH_BLOCKS + 1e-6);
            }
        }
    }

    @Test
    void manualAtlasWidthUpTo1500IsHonoredInV3() {
        TerrainSettings wide = v3Settings(1500.0);
        Island island = new Island(7005345960790148200L, 0, 0, wide, TerrainEngine.DEFAULT_BOUNDS);
        Drainage drainage = new Drainage(island, wide);
        double maxWidth = 0.0;
        for (HydrologyGraph.Edge e : drainage.hydrologyGraph().edges()) {
            maxWidth = Math.max(maxWidth, Math.max(e.widthStartBlocks(), e.widthEndBlocks()));
        }
        assertTrue(maxWidth > 400.0 && maxWidth <= 1500.01,
            "Setting manual riverWidth=1500 must scale main rivers above 400 blk up to 1500, got " + maxWidth);
    }
}
