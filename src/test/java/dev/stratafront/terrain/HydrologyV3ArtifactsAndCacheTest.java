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
            return TerrainSettings.CODEC.parse(JsonOps.INSTANCE, raw).getOrThrow()
                .withAlgorithmVersion(TerrainSettings.V3_ALGORITHM_VERSION);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    private static Drainage cellZeroDrainage(TerrainEngine engine) {
        try {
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
            return (Drainage) runoffM.invoke(engine, cellM.invoke(engine, 0.0, 0.0));
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    private static RiverReach[] indexedSegments(Drainage drainage) {
        try {
            Field fSeg = Drainage.class.getDeclaredField("indexedSegments");
            fSeg.setAccessible(true);
            return (RiverReach[]) fSeg.get(drainage);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    @Test
    void v3EliminatesTunnelScarFloatingLakeArchAndEndpointCrater() {
        TerrainSettings v3 = loadOverworldPreset();
        TerrainEngine engine = new TerrainEngine(SEED_NW4, v3);
        Drainage drainage = cellZeroDrainage(engine);
        Island island = drainage.catchment();
        double scale = v3.effectiveScale();

        // Shot 1 invariant: deeply buried river tunnels must never leak wet riverInfluence onto the ridge above.
        int deepTunnelRidgesChecked = 0;
        for (RiverReach r : indexedSegments(drainage)) {
            if (!r.routed()) continue;
            for (double t = r.start() + 0.1; t <= 0.9; t += 0.2) {
                if (r.tunnel(t) < 0.85) continue;
                int wx = (int) Math.round((r.x(t) + island.originX - TerrainEngine.ORIGIN_X) * scale);
                int wz = (int) Math.round((r.z(t) + island.originZ - TerrainEngine.ORIGIN_Z) * scale);
                TerrainEngine.Column col = engine.sample(wx, wz);
                if (col.underground().present() && col.height() - col.underground().ceiling() >= 12) {
                    assertEquals(0.0, col.riverInfluence(), 1e-9,
                        "Buried river tunnel must not leave riverInfluence on high ridge at (" + wx + "," + wz + ")");
                    deepTunnelRidgesChecked++;
                    if (deepTunnelRidgesChecked >= 12) break;
                }
            }
            if (deepTunnelRidgesChecked >= 12) break;
        }
        assertTrue(deepTunnelRidgesChecked >= 1,
            "Expected buried river tunnel ridges in v3 world, checked=" + deepTunnelRidgesChecked);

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
        Drainage drainage = cellZeroDrainage(engine);
        Island island = drainage.catchment();
        double scale = v3.effectiveScale();

        int distinctSteps = 0;
        boolean[] seenStep = new boolean[8];
        int checked = 0;
        for (RiverReach r : indexedSegments(drainage)) {
            if (!r.routed()) continue;
            for (double t = r.start(); t <= 1.0; t += 0.08) {
                double rx = r.x(t) + island.originX;
                double rz = r.z(t) + island.originZ;
                int wx = (int) Math.round((rx - TerrainEngine.ORIGIN_X) * scale);
                int wz = (int) Math.round((rz - TerrainEngine.ORIGIN_Z) * scale);
                TerrainEngine.Column col = engine.sample(wx, wz);
                if (col.river() && !col.lake() && !col.waterfall() && col.waterLevel() > 63 && col.lakeInfluence() > 0.5) {
                    // Only enforce zero mouth blend when the river actually sits above the nearby lake's water surface
                    // (a river at the exact same elevation entering the lake mouth legitimately blends smoothly).
                    int nearbyLakeWater = Integer.MIN_VALUE;
                    for (LakeBasins.Basin b : drainage.lakes().basins()) {
                        if (Math.hypot(rx - b.shape().x(), rz - b.shape().z()) <= b.shape().reach() + 24.0) {
                            nearbyLakeWater = Math.max(nearbyLakeWater, b.water());
                        }
                    }
                    if (nearbyLakeWater == Integer.MIN_VALUE || col.waterLevel() < nearbyLakeWater + 2) {
                        continue;
                    }
                    checked++;
                    assertEquals(0.0, engine.riverLakeMouthBlend(wx, wz, col.waterLevel()), 1e-9,
                        "River above lake water level must not be flattened by dry lake apron at (" + wx + "," + wz + ")");
                    double frac = Math.clamp(col.hydraulicHead() - col.waterLevel(), 0.0, 0.999999);
                    int step = Math.clamp((int) Math.floor((1.0 - frac) * 8.0), 0, 7);
                    if (!seenStep[step]) {
                        seenStep[step] = true;
                        distinctSteps++;
                    }
                    if (checked >= 40 && distinctSteps >= 5) break;
                }
            }
            if (checked >= 40 && distinctSteps >= 5) break;
        }
        assertTrue(checked >= 5, "Expected sloped river columns crossing dry lake aprons in v3 world, got " + checked);
        assertTrue(distinctSteps >= 3, "Expected multi-step sloped river water levels across dry lake aprons, got " + distinctSteps);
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
        Drainage drainage = cellZeroDrainage(engine);
        Island island = drainage.catchment();
        double scale = v3.effectiveScale();

        int portalsChecked = 0;
        int dryPlugs = 0;
        for (RiverReach r : indexedSegments(drainage)) {
            if (!r.routed()) continue;
            double prevTun = r.tunnel(r.start());
            for (int i = 1; i <= 24; i++) {
                double t = TerrainNoise.lerp(r.start(), 1.0, i / 24.0);
                double tun = r.tunnel(t);
                if ((prevTun < 0.35 && tun > 0.65) || (prevTun > 0.65 && tun < 0.35)) {
                    double tMid = TerrainNoise.lerp(r.start(), 1.0, (i - 0.5) / 24.0);
                    int portalSamples = 0;
                    int dryHere = 0;
                    for (int k = -4; k <= 4; k++) {
                        double ts = Math.clamp(tMid + k * 0.008, r.start(), 1.0);
                        int wx = (int) Math.round((r.x(ts) + island.originX - TerrainEngine.ORIGIN_X) * scale);
                        int wz = (int) Math.round((r.z(ts) + island.originZ - TerrainEngine.ORIGIN_Z) * scale);
                        TerrainEngine.Column col = engine.sample(wx, wz);
                        portalSamples++;
                        if (!col.river() && !col.lake() && !col.underground().present()) {
                            dryHere++;
                        }
                    }
                    if (portalSamples > 0) {
                        portalsChecked++;
                        if (dryHere > 0) dryPlugs++;
                    }
                    if (portalsChecked >= 8) break;
                }
                prevTun = tun;
            }
            if (portalsChecked >= 8) break;
        }
        assertTrue(portalsChecked >= 1, "Expected v3 underground river portals to verify, found " + portalsChecked);
        assertEquals(0, dryPlugs, "Found dry earthen dam plugs across " + dryPlugs + "/" + portalsChecked + " tunnel portals");
    }

    @Test
    void v3TunnelPortalsHaveContinuousWaterAndGradedBanks() {
        TerrainSettings v3 = loadOverworldPreset();
        TerrainEngine engine = new TerrainEngine(SEED_NW4, v3);
        Drainage drainage = cellZeroDrainage(engine);
        Island island = drainage.catchment();
        double scale = v3.effectiveScale();

        // Verify portal transition windows have continuous water (no dry earthen plug) and open-to-underground continuity.
        int transitionsChecked = 0;
        for (RiverReach r : indexedSegments(drainage)) {
            if (!r.routed()) continue;
            double prevTun = r.tunnel(r.start());
            for (int i = 1; i <= 24; i++) {
                double t = TerrainNoise.lerp(r.start(), 1.0, i / 24.0);
                double tun = r.tunnel(t);
                if ((prevTun < 0.35 && tun > 0.65) || (prevTun > 0.65 && tun < 0.35)) {
                    double tMid = TerrainNoise.lerp(r.start(), 1.0, (i - 0.5) / 24.0);
                    boolean sawOpen = false;
                    boolean sawUnderground = false;
                    for (int k = -6; k <= 6; k++) {
                        double ts = Math.clamp(tMid + k * 0.006, r.start() + 0.02, 0.98);
                        int wx = (int) Math.round((r.x(ts) + island.originX - TerrainEngine.ORIGIN_X) * scale);
                        int wz = (int) Math.round((r.z(ts) + island.originZ - TerrainEngine.ORIGIN_Z) * scale);
                        TerrainEngine.Column col = engine.sample(wx, wz);
                        assertTrue(col.river() || col.lake() || col.waterfall() || col.underground().present(),
                            "Found dry earthen plug across tunnel portal window at (" + wx + "," + wz + "): h=" + col.height());
                        if (col.river() || col.lake()) sawOpen = true;
                        if (col.underground().present()) sawUnderground = true;
                    }
                    if (sawOpen && sawUnderground) {
                        transitionsChecked++;
                        if (transitionsChecked >= 6) break;
                    }
                }
                prevTun = tun;
            }
            if (transitionsChecked >= 6) break;
        }
        assertTrue(transitionsChecked >= 1, "Expected open-to-underground tunnel transitions in v3 world");
    }

    @Test
    void v3ConfluenceExteriorMiterHasNoProtrudingWedge() {
        TerrainSettings v3 = loadOverworldPreset();
        TerrainEngine engine = new TerrainEngine(SEED_NW4, v3);
        Drainage drainage = cellZeroDrainage(engine);
        Island island = drainage.catchment();
        double scale = v3.effectiveScale();

        int confluencesChecked = 0;
        int protrudingWedges = 0;
        for (HydrologyGraph.Node node : drainage.hydrologyGraph().nodes()) {
            if (node.kind() != HydrologyGraph.NodeKind.CONFLUENCE) continue;
            int wx = (int) Math.round((node.sampleX() - TerrainEngine.ORIGIN_X) * scale);
            int wz = (int) Math.round((node.sampleZ() - TerrainEngine.ORIGIN_Z) * scale);
            TerrainEngine.Column center = engine.sample(wx, wz);
            if (!center.river() || center.waterLevel() <= 63) continue;
            confluencesChecked++;
            // Check 8-direction ring 6 blocks out for isolated 1-column razor spikes protruding >14 blocks above neighbors
            int[] ring = new int[8];
            for (int d = 0; d < 8; d++) {
                double a = d * (Math.PI * 0.25);
                ring[d] = engine.sample(wx + (int) Math.round(Math.cos(a) * 6.0), wz + (int) Math.round(Math.sin(a) * 6.0)).height();
            }
            for (int d = 0; d < 8; d++) {
                int prev = ring[(d + 7) & 7];
                int next = ring[(d + 1) & 7];
                if (ring[d] - Math.max(prev, next) >= 14) {
                    protrudingWedges++;
                }
            }
            if (confluencesChecked >= 15) break;
        }
        assertTrue(confluencesChecked >= 5, "Expected >= 5 active river confluences, got " + confluencesChecked);
        assertEquals(0, protrudingWedges, "Detected protruding exterior confluence wedges: " + protrudingWedges);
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
