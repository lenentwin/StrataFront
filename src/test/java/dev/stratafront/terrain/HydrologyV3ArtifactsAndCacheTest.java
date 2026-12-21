package dev.stratafront.terrain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import dev.stratafront.trees.ForestDecorator;
import java.io.InputStreamReader;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReferenceArray;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import org.junit.jupiter.api.Test;

final class HydrologyV3ArtifactsAndCacheTest {
    private static final long SEED_NW4 = 7005345960790148200L;

    private static TerrainSettings loadOverworldPreset() {
        try (var stream = HydrologyV3ArtifactsAndCacheTest.class.getResourceAsStream(
            "/data/stratafront_wgo/worldgen/world_preset/overworld.json")) {
            JsonObject preset = JsonParser.parseReader(new InputStreamReader(stream, StandardCharsets.UTF_8))
                .getAsJsonObject();
            JsonObject raw = preset.getAsJsonObject("dimensions").getAsJsonObject("minecraft:overworld")
                .getAsJsonObject("generator").getAsJsonObject("biome_source").getAsJsonObject("settings");
            return TerrainSettings.CODEC.parse(JsonOps.INSTANCE, raw).getOrThrow();
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    @Test
    void v3EliminatesTunnelScarFloatingLakeArchAndEndpointCrater() {
        TerrainSettings v3 = loadOverworldPreset();
        TerrainEngine engine = new TerrainEngine(SEED_NW4, v3);

        // Shot 1: buried tunnel ridge around (38336, 16075) and (38416, 15995) must not carry wet surface influence.
        assertEquals(0.0, engine.sample(38336, 16075).riverInfluence(), 1e-9,
            "Buried river tunnel must not leave riverInfluence on high ridge");
        assertEquals(0.0, engine.sample(38416, 15995).riverInfluence(), 1e-9,
            "Buried river tunnel must not leave riverInfluence on high ridge");

        // Shot 2: dry lake skirt beside (38800, 10292) must not spike +20 blocks into a floating dirt arch.
        for (int x = 38794; x <= 38806; x += 2) {
            TerrainEngine.Column col = engine.sample(x, 10292);
            assertTrue(col.height() <= 73 && col.height() >= 68,
                "Unexpected wall/dip on lake skirt at x=" + x + ": h=" + col.height());
        }

        // Shot 3: hillside at (38748, 10457) above narrow headwater tunnel start must not collapse into a 37-block pit.
        for (int x = 38732; x <= 38764; x += 4) {
            TerrainEngine.Column col = engine.sample(x, 10457);
            assertTrue(col.height() >= 115,
                "Unexpected circular endpoint crater at x=" + x + ": h=" + col.height());
        }

        // Unit check on RiverLakeContact: v3 skips dry-skirt tunnel roof lift while v2 preserves legacy behavior.
        LakeBasins.Sample drySkirt = new LakeBasins.Sample(1.0, 63, 70.8, 0.2, 0.0, true, 0.8);
        Drainage.Channel buriedStream = new Drainage.Channel(0.9, 0.3, 63.0, -1.3, 0, 1.0, 0.0, 21.7, 1.4, 0.0, false, true, 5.6);
        assertEquals(drySkirt.bed(), RiverLakeContact.resolve(drySkirt, buriedStream, 113.5, true, true).bed(), 1e-9);
        assertTrue(RiverLakeContact.resolve(drySkirt, buriedStream, 113.5, true, false).bed() > 85.0);
    }

    @Test
    void v3HeadwaterPondsAreSubstantiallyEnlarged() {
        TerrainSettings v3 = loadOverworldPreset();
        Island island = new Island(SEED_NW4, 0, 0, v3, TerrainEngine.DEFAULT_BOUNDS);
        Drainage drainage = new Drainage(island, v3);
        List<Double> pondRadii = new ArrayList<>();
        for (LakeBasins.Basin b : drainage.lakes().basins()) {
            if (b.tier() == LakeBasins.Tier.POND) {
                pondRadii.add(Math.sqrt(b.shape().major() * b.shape().minor()) * v3.effectiveScale());
            }
        }
        assertTrue(pondRadii.size() >= 20, "Expected headwater ponds, got " + pondRadii.size());
        Collections.sort(pondRadii);
        double median = pondRadii.get(pondRadii.size() / 2);
        assertTrue(median >= 55.0, "Expected enlarged v3 headwater pond median eqRadius >= 55 blk, got " + median);
    }

    @Test
    void v3RestoresSlopedRiverWaterAcrossDryLakeAprons() {
        TerrainSettings v3 = loadOverworldPreset();
        TerrainEngine engine = new TerrainEngine(SEED_NW4, v3);
        int distinctSteps = 0;
        boolean[] seenStep = new boolean[8];
        int checked = 0;
        for (int x = 37800; x <= 37840; x += 2) {
            TerrainEngine.Column col = engine.sample(x, 9825);
            if (col.river() && !col.lake() && !col.waterfall() && col.waterLevel() > 63) {
                checked++;
                assertTrue(col.lakeInfluence() > 0.5, "Expected dry lake apron halo at x=" + x);
                assertEquals(0.0, engine.riverLakeMouthBlend(x, 9825, col.waterLevel()), 1e-9,
                    "River above lake water level must not be flattened by dry lake apron at x=" + x);
                double frac = Math.clamp(col.hydraulicHead() - col.waterLevel(), 0.0, 0.999999);
                int step = Math.clamp((int) Math.floor((1.0 - frac) * 8.0), 0, 7);
                if (!seenStep[step]) {
                    seenStep[step] = true;
                    distinctSteps++;
                }
            }
        }
        assertTrue(checked >= 15, "Expected sloped river columns across (37800..37840, 9825), got " + checked);
        assertTrue(distinctSteps >= 5, "Expected smooth multi-step sloped river water levels, got " + distinctSteps);
    }

    @Test
    void v3EliminatesRiverbankParallelMoatAndAddsWallVariation() {
        TerrainSettings v3 = loadOverworldPreset();
        TerrainEngine engine = new TerrainEngine(SEED_NW4, v3);

        // #3 trench scan at z=9868, x=37597 (approaching river southward z=9850..9886):
        // height must descend monotonically without dipping into a moat and climbing back up.
        int minH = Integer.MAX_VALUE;
        for (int z = 9850; z <= 9886; z++) {
            int h = engine.sample(37597, z).height();
            assertTrue(h <= minH, "Detected riverbank moat rebound at (37597," + z + "): h=" + h + " > min=" + minH);
            if (h < minH) {
                minH = h;
            }
        }

        // #2/#3 trench scan at z=9919, x=37450..37506 (approaching river eastward).
        minH = Integer.MAX_VALUE;
        for (int x = 37450; x <= 37506; x++) {
            int h = engine.sample(x, 9919).height();
            assertTrue(h <= minH, "Detected riverbank moat rebound at (" + x + ",9919): h=" + h + " > min=" + minH);
            if (h < minH) {
                minH = h;
            }
        }

        // Verify organic along-wall variation (constant-offset slice should not stay identically flat).
        int wallMin = Integer.MAX_VALUE;
        int wallMax = Integer.MIN_VALUE;
        for (int x = 37470; x <= 37620; x += 10) {
            int h = engine.sample(x, 9900).height();
            wallMin = Math.min(wallMin, h);
            wallMax = Math.max(wallMax, h);
        }
        assertTrue(wallMax - wallMin >= 4,
            "Expected organic elevation variation along valley wall, got range [" + wallMin + "," + wallMax + "]");
    }

    @Test
    void v3EliminatesThinDamWallAtTributaryTunnelPortal() {
        TerrainSettings v3 = loadOverworldPreset();
        TerrainEngine engine = new TerrainEngine(SEED_NW4, v3);
        TerrainEngine.Column prev = engine.sample(37314, 8792);
        int maxSameStateStep = 0;
        int maxPortalArchStep = 0;
        for (int z = 8793; z <= 8825; z++) {
            TerrainEngine.Column col = engine.sample(37314, z);
            int step = Math.abs(col.height() - prev.height());
            boolean portalEdge = prev.underground().present() != col.underground().present();
            if (portalEdge) {
                maxPortalArchStep = Math.max(maxPortalArchStep, step);
            } else {
                maxSameStateStep = Math.max(maxSameStateStep, step);
            }
            if (z <= 8817) {
                assertTrue(col.river() || col.underground().present(),
                    "Dry dam plug across tributary portal/tunnel at (37314," + z + "): h=" + col.height());
            }
            prev = col;
        }
        assertTrue(maxSameStateStep <= 4,
            "Expected smooth tributary portal/roof without vertical dam wall at (37314,8792..8825), maxSameStateStep=" + maxSameStateStep);
        assertTrue(maxPortalArchStep <= 10,
            "Expected navigable cave arch height at (37314,8792..8825), maxPortalArchStep=" + maxPortalArchStep);
    }

    @Test
    void v3TunnelPortalsHaveContinuousWaterAndGradedBanks() {
        TerrainSettings v3 = loadOverworldPreset();
        TerrainEngine engine = new TerrainEngine(SEED_NW4, v3);

        // North portal (37308, 8790..8804): open river enters cave directly with zero dry earthen plug.
        boolean sawNorthOpen = false;
        boolean sawNorthUnderground = false;
        for (int z = 8790; z <= 8804; z++) {
            TerrainEngine.Column col = engine.sample(37308, z);
            assertTrue(col.river() || col.underground().present(),
                "Dry plug across north tunnel portal at (37308," + z + "): h=" + col.height());
            if (col.river()) {
                sawNorthOpen = true;
            }
            if (col.underground().present()) {
                sawNorthUnderground = true;
            }
        }
        assertTrue(sawNorthOpen && sawNorthUnderground,
            "Expected north portal to transition from open river to underground tunnel");

        // South portal (37324, 8814..8838): cave emerges directly into continuous open river with zero dry plug
        // and no skylight roof re-closing downstream.
        boolean sawSouthUnderground = false;
        boolean sawSouthOpen = false;
        for (int z = 8814; z <= 8838; z += 2) {
            TerrainEngine.Column col = engine.sample(37324, z);
            assertTrue(col.river() || col.underground().present(),
                "Dry plug across south tunnel portal at (37324," + z + "): h=" + col.height());
            if (col.underground().present()) {
                assertTrue(!sawSouthOpen, "Tunnel roof re-closed after opening at (37324," + z + ")");
                sawSouthUnderground = true;
            }
            if (col.river()) {
                sawSouthOpen = true;
            }
        }
        assertTrue(sawSouthUnderground && sawSouthOpen,
            "Expected south portal to transition monotonically from underground tunnel to open river");

        // Open outlet cross-section (37316..37340, 8832): gently graded banks without 4-block vertical cutout walls.
        int prevH = engine.sample(37316, 8832).height();
        int maxBankStep = 0;
        for (int x = 37318; x <= 37340; x += 2) {
            int h = engine.sample(x, 8832).height();
            maxBankStep = Math.max(maxBankStep, Math.abs(h - prevH));
            prevH = h;
        }
        assertTrue(maxBankStep <= 3,
            "Expected graded outlet banks without vertical cutout step at z=8832, maxBankStep=" + maxBankStep);
    }

    @Test
    void v3ConfluenceExteriorMiterHasNoProtrudingWedge() {
        TerrainSettings v3 = loadOverworldPreset();
        TerrainEngine engine = new TerrainEngine(SEED_NW4, v3);

        // Confluence exterior riverbank at (37432..37452, 8856): previously spiked +24 blocks to h=91
        // because neither adjacent reach covered the exterior miter sector.
        int prevH = engine.sample(37432, 8856).height();
        int maxH = prevH;
        for (int x = 37434; x <= 37452; x += 2) {
            int h = engine.sample(x, 8856).height();
            assertTrue(h >= prevH, "Detected wedge rebound drop at (" + x + ",8856): h=" + h + " < prev=" + prevH);
            assertTrue(h - prevH <= 4, "Detected sharp wedge step at (" + x + ",8856): " + prevH + "->" + h);
            maxH = Math.max(maxH, h);
            prevH = h;
        }
        assertTrue(maxH <= 76,
            "Expected smooth confluence valley wall without protruding wedge at (37432..37452,8856), maxH=" + maxH);
    }

    @Test
    void v3HeadwaterSourceLakesHaveHighWetCoverage() throws Exception {
        TerrainSettings v3 = loadOverworldPreset();
        TerrainEngine engine = new TerrainEngine(SEED_NW4, v3);
        java.lang.reflect.Method cellM = TerrainEngine.class.getDeclaredMethod("cell", double.class, double.class);
        cellM.setAccessible(true);
        java.lang.reflect.Method runoffM = null;
        for (java.lang.reflect.Method m : TerrainEngine.class.getDeclaredMethods()) {
            if (m.getName().equals("runoff") && m.getParameterCount() == 1) {
                m.setAccessible(true);
                runoffM = m;
                break;
            }
        }
        Drainage drainage = (Drainage) runoffM.invoke(engine, cellM.invoke(engine, 0.0, 0.0));
        Island island = drainage.catchment();
        Field fSeg = Drainage.class.getDeclaredField("indexedSegments");
        fSeg.setAccessible(true);
        RiverReach[] segs = (RiverReach[]) fSeg.get(drainage);
        double scale = v3.effectiveScale();

        int eligible = 0;
        int covered = 0;
        int wet = 0;
        for (RiverReach r : segs) {
            if (!r.isHeadwater()) {
                continue;
            }
            double t0 = r.start();
            double hx = r.x(t0) + island.originX;
            double hz = r.z(t0) + island.originZ;
            double raw = island.height(hx, hz);
            double w = r.water(t0);
            if (raw < 66.0 || r.tunnel(t0) > 0.65 || raw - w > 28.0) {
                continue;
            }
            eligible++;
            for (LakeBasins.Basin b : drainage.lakes().basins()) {
                if (b.shape().radiusAt(hx, hz) <= 1.0) {
                    covered++;
                    int bcx = (int) Math.round((b.shape().x() - TerrainEngine.ORIGIN_X) * scale);
                    int bcz = (int) Math.round((b.shape().z() - TerrainEngine.ORIGIN_Z) * scale);
                    TerrainEngine.Column bcol = engine.sample(bcx, bcz);
                    if (bcol.lake() && bcol.waterLevel() > bcol.height()) {
                        wet++;
                    }
                    break;
                }
            }
        }
        assertTrue(eligible >= 100, "Expected >=100 surface-eligible headwaters, got " + eligible);
        assertTrue(covered * 100 >= eligible * 75,
            "Expected >=75% surface headwater lake coverage, got " + covered + "/" + eligible);
        assertTrue(wet * 100 >= covered * 95,
            "Expected >=95% of covering source lakes to be wet at center, got " + wet + "/" + covered);
    }

    @Test
    void clearAllCachesReleasesTerrainSubCachesAndForestTemplates() throws Exception {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        TerrainSettings v3 = loadOverworldPreset();
        TerrainEngine engine = new TerrainEngine(SEED_NW4, v3);
        for (int z = 0; z < 160; z += 16) {
            for (int x = 0; x < 160; x += 16) {
                TerrainEngine.Column col = engine.sample(x, z);
                engine.caves().sample(x, z, col);
                engine.entrances().aroundChunk(x, z);
                engine.microgeomorphology().springsForChunk(x, z);
            }
        }

        TerrainEngine.clearAllCaches();
        ForestDecorator.clearCaches();

        Field cellsF = TerrainEngine.class.getDeclaredField("cells");
        cellsF.setAccessible(true);
        assertTrue(((Map<?, ?>) cellsF.get(engine)).isEmpty());

        Field regionF = TerrainEngine.class.getDeclaredField("regionCache");
        regionF.setAccessible(true);
        var regionArr = (java.util.concurrent.atomic.AtomicLongArray) regionF.get(engine);
        for (int i = 0; i < regionArr.length(); i++) {
            assertEquals(0L, regionArr.get(i));
        }

        Field entF = CaveEntrances.class.getDeclaredField("cache");
        entF.setAccessible(true);
        assertTrue(((Map<?, ?>) entF.get(engine.entrances())).isEmpty());

        Field microF = Microgeomorphology.class.getDeclaredField("springCache");
        microF.setAccessible(true);
        AtomicReferenceArray<?> springs = (AtomicReferenceArray<?>) microF.get(engine.microgeomorphology());
        if (springs != null) {
            for (int i = 0; i < springs.length(); i++) {
                assertEquals(null, springs.get(i));
            }
        }

        Field willowsF = ForestDecorator.class.getDeclaredField("WILLOWS");
        willowsF.setAccessible(true);
        AtomicReferenceArray<?> willows = (AtomicReferenceArray<?>) willowsF.get(null);
        for (int i = 0; i < willows.length(); i++) {
            assertEquals(null, willows.get(i));
        }
    }

    @Test
    void liveTrimCachesShrinksProvincesAndCompactsDeferredRunoff() throws Exception {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        TerrainSettings v3 = loadOverworldPreset();
        TerrainEngine engine = new TerrainEngine(SEED_NW4, v3);
        for (int p = 0; p < 5; p++) {
            int x = p * 62000;
            TerrainEngine.Column col = engine.sample(x, 0);
            engine.caves().sample(x, 0, col);
            engine.entrances().aroundChunk(x, 0);
            engine.microgeomorphology().springsForChunk(x, 0);
        }

        Field cellsF = TerrainEngine.class.getDeclaredField("cells");
        cellsF.setAccessible(true);
        assertTrue(((Map<?, ?>) cellsF.get(engine)).size() >= 3, "Expected multiple provinces loaded");

        engine.trimCaches(true, true);
        assertTrue(((Map<?, ?>) cellsF.get(engine)).size() <= 2,
            "Hard pressure trim must shrink live provinces to <= 2");

        Field colF = TerrainEngine.class.getDeclaredField("columnCache");
        colF.setAccessible(true);
        AtomicReferenceArray<?> cols = (AtomicReferenceArray<?>) colF.get(engine);
        for (int i = 0; i < cols.length(); i++) {
            assertEquals(null, cols.get(i));
        }

        Field entF = CaveEntrances.class.getDeclaredField("cache");
        entF.setAccessible(true);
        assertTrue(((Map<?, ?>) entF.get(engine.entrances())).isEmpty());

        dev.stratafront.trees.RegionalTrees.clearCaches();
        dev.stratafront.world.HighlandTerraceDecorator.clearCaches();

        // DeferredRunoff self-compacts once every node in the grid completes.
        DeferredRunoff dr = new DeferredRunoff(
            2, 16.0, 0.0, 0.0, 0.5,
            new double[]{0, 16, 0, 16}, new double[]{0, 0, 16, 16},
            new int[]{-1, 0, 0, 1}, new int[]{3, 2, 1, 0}, 4,
            new double[]{1.0, 1.0, 1.0, 1.0}, new double[]{1.0, 2.0, 1.0, 1.0}
        );
        float[] r = dr.corners(4.0, 4.0, (xx, zz) -> 0.2);
        assertEquals(4, r.length);
        Field completeF = DeferredRunoff.class.getDeclaredField("complete");
        completeF.setAccessible(true);
        assertTrue(completeF.getBoolean(dr), "DeferredRunoff must mark complete after all cells finish");
        Field totalsF = DeferredRunoff.class.getDeclaredField("totals");
        totalsF.setAccessible(true);
        assertEquals(null, totalsF.get(dr), "DeferredRunoff must release scratch arrays on completion");
        Field workF = DeferredRunoff.class.getDeclaredField("work");
        workF.setAccessible(true);
        assertEquals(null, workF.get(dr), "DeferredRunoff must release work stack on completion");
    }
}
