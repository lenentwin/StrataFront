package dev.stratafront.world;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import dev.stratafront.clutter.AmbientClutterDecorator;
import dev.stratafront.terrain.AlpineShallows;
import dev.stratafront.terrain.BiomeKind;
import dev.stratafront.terrain.MountainWaterfalls;
import dev.stratafront.terrain.TerrainEngine;
import dev.stratafront.terrain.TerrainSettings;
import dev.stratafront.terrain.WorldOption;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class WaterSnowScenesTest {
    private static final long CONTROL_SEED = -7282931717569368816L;
    private static final int A04_X = 1160;
    private static final int A04_Z = -2320;
    private static final int A06_X = 8840;
    private static final int A06_Z = -12400;
    private static final int A07_X = 1640;
    private static final int A07_Z = 2960;

    private static TerrainSettings overworldSettings() {
        // Use immutable RC1 v2 profile-0 snapshot (audit B-H6) so legacy anchor coordinates A04/A06/A07/R5 stay on their verified landforms.
        return dev.stratafront.testing.TestPresets.legacyRc1Profile0Settings();
    }

    private static TerrainEngine.Column syntheticColumn(BiomeKind biome, int height, int waterLevel,
                                                        double slope, boolean river, boolean lake,
                                                        double lakeShoreline, double lakeInfluence) {
        return new TerrainEngine.Column(
            height, waterLevel, biome, 0.12, 0.38, slope,
            0.0, lakeInfluence, lakeShoreline, lake,
            0.0, 0.0, 0.0, 0, 0.0, 0.0,
            0.0, 0.0, 0.0, 0.0, 0.0, 0.65,
            null, river, 0.0, 0.0
        );
    }

    @Test
    void v06BoatLandingGapAndLakeshoreSnagEligibilityRespectCalmLakesAndOpenSector() throws Exception {
        // 1. Calm lake vs flowing river discrimination (never mistake BiomeKind.RIVER for a flowing river).
        var calmLakeRiverBiome = syntheticColumn(BiomeKind.RIVER, 66, 67, 0.10, false, true, 0.55, 0.85);
        var calmLakeDepth2 = syntheticColumn(BiomeKind.RIVER, 65, 67, 0.22, false, true, 0.40, 0.80);
        var calmLakeTooDeep = syntheticColumn(BiomeKind.RIVER, 64, 67, 0.10, false, true, 0.30, 0.90);
        var calmLakeTooSteep = syntheticColumn(BiomeKind.RIVER, 66, 67, 0.32, false, true, 0.45, 0.85);
        var flowingRiver = syntheticColumn(BiomeKind.RIVER, 66, 67, 0.08, true, false, 0.0, 0.0);
        var flowingLakeOutlet = syntheticColumn(BiomeKind.RIVER, 66, 67, 0.08, true, true, 0.50, 0.80);
        var dryBank = syntheticColumn(BiomeKind.FOREST, 68, TerrainEngine.NO_WATER, 0.12, false, false, 0.30, 0.50);

        assertTrue(LakePlantDecorator.isCalmShallowLakeShore(calmLakeRiverBiome));
        assertTrue(LakePlantDecorator.isCalmShallowLakeShore(calmLakeDepth2));
        assertFalse(LakePlantDecorator.isCalmShallowLakeShore(calmLakeTooDeep));
        assertFalse(LakePlantDecorator.isCalmShallowLakeShore(calmLakeTooSteep));
        assertFalse(LakePlantDecorator.isCalmShallowLakeShore(flowingRiver));
        assertFalse(LakePlantDecorator.isCalmShallowLakeShore(flowingLakeOutlet));
        assertFalse(LakePlantDecorator.isCalmShallowLakeShore(dryBank));

        // 2. Boat-landing open sector geometry: coherent 6..12 block openings without clearing whole shore.
        int gapCells = 0;
        int totalCells = 256 * 256;
        int runsInRange = 0;
        int maxRun = 0;
        for (int z = 0; z < 256; z++) {
            int run = 0;
            for (int x = 0; x < 256; x++) {
                boolean gap = LakePlantDecorator.isBoatLandingGap(CONTROL_SEED, x, z);
                assertEquals(gap, LakePlantDecorator.isBoatLandingGap(CONTROL_SEED, x, z), "Deterministic gap");
                if (gap) {
                    gapCells++;
                    run++;
                    if (run > maxRun) maxRun = run;
                } else {
                    if (run >= 6 && run <= 12) runsInRange++;
                    run = 0;
                }
            }
            if (run >= 6 && run <= 12) runsInRange++;
        }
        double openShare = (double) gapCells / totalCells;
        assertTrue(openShare >= 0.05 && openShare <= 0.22,
            "Boat-landing open share must stay selective, got " + openShare);
        assertTrue(runsInRange >= 20,
            "Expected coherent 6..12 block wide open sectors across world grid, got " + runsInRange);
        assertTrue(maxRun >= 6 && maxRun <= 12,
            "Maximum contiguous landing gap width must stay in 6..12 blocks, got " + maxRun);

        // 3. Synthetic snag eligibility: excluded inside landing gaps, flowing rivers, steep banks, inland, arid.
        var steepBank = syntheticColumn(BiomeKind.FOREST, 68, TerrainEngine.NO_WATER, 0.30, false, false, 0.30, 0.50);
        var inlandForest = syntheticColumn(BiomeKind.FOREST, 88, TerrainEngine.NO_WATER, 0.10, false, false, 0.0, 0.0);
        var desertShore = syntheticColumn(BiomeKind.DESERT, 68, TerrainEngine.NO_WATER, 0.10, false, false, 0.30, 0.50);
        int gapChecked = 0;
        int nonGapChecked = 0;
        for (int x = 0; x < 96; x++) {
            boolean inGap = LakePlantDecorator.isBoatLandingGap(CONTROL_SEED, x, 12);
            boolean eligible = AmbientClutterDecorator.isLakeshoreSnagColumn(CONTROL_SEED, x, 12, dryBank);
            if (inGap) {
                assertFalse(eligible, "Snags must never spawn inside a boat-landing gap");
                gapChecked++;
            } else {
                assertTrue(eligible, "Dry gentle forested lakeshore outside gap must be eligible");
                nonGapChecked++;
            }
            assertFalse(AmbientClutterDecorator.isLakeshoreSnagColumn(CONTROL_SEED, x, 12, flowingRiver));
            assertFalse(AmbientClutterDecorator.isLakeshoreSnagColumn(CONTROL_SEED, x, 12, calmLakeRiverBiome));
            assertFalse(AmbientClutterDecorator.isLakeshoreSnagColumn(CONTROL_SEED, x, 12, steepBank));
            assertFalse(AmbientClutterDecorator.isLakeshoreSnagColumn(CONTROL_SEED, x, 12, inlandForest));
            assertFalse(AmbientClutterDecorator.isLakeshoreSnagColumn(CONTROL_SEED, x, 12, desertShore));
        }
        assertTrue(gapChecked > 0 && nonGapChecked > 0);

        // Macro-cell rarity: exactly 1 snag cluster chunk per 3x3 chunk cell (never a continuous picket fence).
        int selectedChunks = 0;
        for (int cz = -3; cz < 6; cz++) {
            for (int cx = -3; cx < 6; cx++) {
                if (AmbientClutterDecorator.isLakeshoreSnagClusterChunk(CONTROL_SEED, cx, cz)) {
                    selectedChunks++;
                }
            }
        }
        assertEquals(9, selectedChunks, "Expected exactly 1 cluster chunk per 3x3 chunk macro-cell");

        // 4. Real lake margins around A04 (1160, -2320) and A06 (8840, -12400) on CONTROL_SEED.
        TerrainSettings settingsOn = overworldSettings().withOption(WorldOption.WATER_WIND_TRACES, 1);
        TerrainSettings settingsOff = settingsOn.withOption(WorldOption.WATER_WIND_TRACES, 0);
        TerrainEngine terrainOff = new TerrainEngine(CONTROL_SEED, settingsOff);
        TerrainEngine terrainOn = new TerrainEngine(CONTROL_SEED, settingsOn);

        int combinedShallow = 0;
        int combinedGaps = 0;
        int combinedEligibleDrySnagCols = 0;
        int combinedClusterAnchors = 0;

        for (int[] anchor : new int[][] { { A04_X, A04_Z }, { A06_X, A06_Z } }) {
            int[] shore = findNearestCalmShallowLake(terrainOn, anchor[0], anchor[1]);
            assertNotNull(shore, "Expected real calm shallow lake margin near (" + anchor[0] + ", " + anchor[1] + ")");

            int minX = shore[0] - 112;
            int maxX = shore[0] + 112;
            int minZ = shore[1] - 112;
            int maxZ = shore[1] + 112;

            LakePlantDecorator.LakeArcSurvey offSurvey = LakePlantDecorator.surveyLakeArc(
                terrainOff, CONTROL_SEED, minX, maxX, minZ, maxZ);
            LakePlantDecorator.LakeArcSurvey onSurvey = LakePlantDecorator.surveyLakeArc(
                terrainOn, CONTROL_SEED, minX, maxX, minZ, maxZ);

            assertEquals(0, offSurvey.landingGapColumns(), "OFF mode must not activate boat-landing gaps");
            assertTrue(onSurvey.shallowLakeColumns() > 20,
                "Expected substantial calm shallow shoreline around (" + anchor[0] + ", " + anchor[1] + ")");
            assertTrue(onSurvey.landingGapColumns() > 0,
                "Expected boat-landing open sector along calm shallow lake margin near (" + anchor[0] + ", " + anchor[1] + ")");
            assertTrue(onSurvey.landingGapColumns() < onSurvey.shallowLakeColumns() * 0.50,
                "Boat-landing gaps must leave majority of lake shoreline naturally fringed");
            assertTrue(onSurvey.maxContiguousGapRun() <= 12,
                "Contiguous landing gap run must not exceed 12 blocks, got " + onSurvey.maxContiguousGapRun());

            combinedShallow += onSurvey.shallowLakeColumns();
            combinedGaps += onSurvey.landingGapColumns();

            for (int z = minZ; z <= maxZ; z += 2) {
                for (int x = minX; x <= maxX; x += 2) {
                    assertFalse(AmbientClutterDecorator.isLakeshoreSnagEligible(terrainOff, CONTROL_SEED, x, z),
                        "Snags must remain disabled when water_wind_traces == 0");
                    TerrainEngine.Column c = terrainOn.sample(x, z);
                    boolean snagOk = AmbientClutterDecorator.isLakeshoreSnagEligible(terrainOn, CONTROL_SEED, x, z);
                    if (snagOk) {
                        assertFalse(LakePlantDecorator.isBoatLandingGap(CONTROL_SEED, x, z),
                            "Eligible snag column must stay strictly outside boat-landing gaps");
                        assertFalse(c.river(), "Eligible snag column must never be on a flowing river");
                        assertTrue(c.waterLevel() <= c.height(), "Eligible snag column must be dry");
                        assertTrue(c.slope() <= 0.22, "Eligible snag column must have gentle slope");
                        combinedEligibleDrySnagCols++;
                    }
                }
            }

            int cMinX = Math.floorDiv(minX, 16);
            int cMaxX = Math.floorDiv(maxX, 16);
            int cMinZ = Math.floorDiv(minZ, 16);
            int cMaxZ = Math.floorDiv(maxZ, 16);
            for (int cz = cMinZ; cz <= cMaxZ; cz++) {
                for (int cx = cMinX; cx <= cMaxX; cx++) {
                    assertNull(AmbientClutterDecorator.findLakeshoreSnagAnchor(
                        terrainOff, CONTROL_SEED, cx << 4, cz << 4, List.of()));
                    int[] snagAnchor = AmbientClutterDecorator.findLakeshoreSnagAnchor(
                        terrainOn, CONTROL_SEED, cx << 4, cz << 4, List.of());
                    if (snagAnchor != null) {
                        assertFalse(LakePlantDecorator.isBoatLandingGap(CONTROL_SEED, snagAnchor[0], snagAnchor[1]));
                        combinedClusterAnchors++;
                    }
                }
            }
        }

        assertTrue(combinedShallow > 100 && combinedGaps > 10);
        assertTrue(combinedEligibleDrySnagCols > 0, "Expected eligible dry lakeshore snag columns on A04/A06");
        assertTrue(combinedClusterAnchors > 0, "Expected at least one cell-selected snag cluster anchor on A04/A06");
    }

    @Test
    void v07SplitSnowRibModulatesExposedConvexRibsWithoutShiftingGlobalSnowline() throws Exception {
        TerrainSettings settingsOn = overworldSettings().withOption(WorldOption.WATER_WIND_TRACES, 1);
        TerrainSettings settingsOff = settingsOn.withOption(WorldOption.WATER_WIND_TRACES, 0);
        assertEquals(settingsOff.option(WorldOption.SNOW_LINE_Y), settingsOn.option(WorldOption.SNOW_LINE_Y),
            "V07 must never alter global SNOW_LINE_Y");

        TerrainEngine terrainOff = new TerrainEngine(CONTROL_SEED, settingsOff);
        TerrainEngine terrainOn = new TerrainEngine(CONTROL_SEED, settingsOn);

        // 1. Low-altitude, submerged, and extreme-cliff guards always return 0.0.
        var lowAlt = syntheticColumn(BiomeKind.PLAINS, TerrainEngine.SEA_LEVEL + 40, TerrainEngine.NO_WATER, 0.35, false, false, 0, 0);
        var thresholdAlt = syntheticColumn(BiomeKind.MEADOW, TerrainEngine.SEA_LEVEL + 64, TerrainEngine.NO_WATER, 0.35, false, false, 0, 0);
        var submergedHigh = syntheticColumn(BiomeKind.RIVER, TerrainEngine.SEA_LEVEL + 160, TerrainEngine.SEA_LEVEL + 164, 0.30, false, true, 0, 0);
        var sheerCliff = syntheticColumn(BiomeKind.JAGGED_PEAKS, TerrainEngine.SEA_LEVEL + 240, TerrainEngine.NO_WATER, 0.96, false, false, 0, 0);
        assertEquals(0.0, ColumnBlocks.splitSnowRibSignal(terrainOn, CONTROL_SEED, lowAlt, A07_X, A07_Z), 0.0);
        assertEquals(0.0, ColumnBlocks.splitSnowRibSignal(terrainOn, CONTROL_SEED, thresholdAlt, A07_X, A07_Z), 0.0);
        assertEquals(0.0, ColumnBlocks.splitSnowRibSignal(terrainOn, CONTROL_SEED, submergedHigh, A07_X, A07_Z), 0.0);
        assertEquals(0.0, ColumnBlocks.splitSnowRibSignal(terrainOn, CONTROL_SEED, sheerCliff, A07_X, A07_Z), 0.0);

        // 2. Sample real alpine slopes around A07 (1640, 2960) on CONTROL_SEED.
        int strongRibs = 0;
        int strongHollows = 0;
        int splitPairs = 0;
        int lowAltChecked = 0;
        int[][] boxes = {
            { A07_X - 320, A07_X + 320, A07_Z - 320, A07_Z + 320, 4 },
            { A07_X - 640, A07_X + 640, A07_Z - 640, A07_Z + 640, 8 }
        };
        for (int[] box : boxes) {
            for (int z = box[2]; z <= box[3]; z += box[4]) {
                for (int x = box[0]; x <= box[1]; x += box[4]) {
                    TerrainEngine.Column colOff = terrainOff.sample(x, z);
                    assertEquals(0.0, ColumnBlocks.splitSnowRibSignal(terrainOff, CONTROL_SEED, colOff, x, z), 0.0,
                        "splitSnowRibSignal must be exact 0.0 when water_wind_traces == 0");

                    TerrainEngine.Column colOn = terrainOn.sample(x, z);
                    double sig = ColumnBlocks.splitSnowRibSignal(terrainOn, CONTROL_SEED, colOn, x, z);
                    assertTrue(sig >= -0.65 - 1e-12 && sig <= 1.0 + 1e-12,
                        "splitSnowRibSignal out of [-0.65, 1.0]: " + sig);
                    if (colOn.height() < TerrainEngine.SEA_LEVEL + 65 || colOn.waterLevel() > colOn.height()) {
                        assertEquals(0.0, sig, 0.0);
                        lowAltChecked++;
                        continue;
                    }
                    if (sig > 0.25) {
                        strongRibs++;
                        if (splitPairs < 8) {
                            for (int[] off : new int[][] { { 12, 0 }, { -12, 0 }, { 0, 12 }, { 0, -12 }, { 20, 0 }, { -20, 0 }, { 0, 20 }, { 0, -20 } }) {
                                TerrainEngine.Column nc = terrainOn.sample(x + off[0], z + off[1]);
                                if (ColumnBlocks.splitSnowRibSignal(terrainOn, CONTROL_SEED, nc, x + off[0], z + off[1]) < -0.10) {
                                    splitPairs++;
                                    break;
                                }
                            }
                        }
                    } else if (sig < -0.10) {
                        strongHollows++;
                    }
                }
            }
            if (strongRibs >= 12 && strongHollows >= 12 && splitPairs >= 4) break;
        }
        assertTrue(strongRibs >= 4, "Expected high alpine convex ridges with rib signal > 0.25 around A07, got " + strongRibs);
        assertTrue(strongHollows >= 4, "Expected adjacent concave hollows with pooling signal < -0.10 around A07, got " + strongHollows);
        assertTrue(splitPairs >= 1, "Expected visible split snow rib + adjacent flanking hollow pairs around A07");

        // 3. Chunk-boundary continuity across x = 15/16, z = -1/0, and all 16-block seams around A07.
        verifySnowSeamContinuity(terrainOn, true, 15, -2048, 2048, 4, false);
        verifySnowSeamContinuity(terrainOn, false, -1, -2048, 2048, 4, false);
        double[] seamSum = new double[2];
        int[] seamCount = new int[2];
        int activeSeamCrossings = 0;
        for (int z = A07_Z - 128; z < A07_Z + 128; z += 4) {
            for (int x = A07_X - 128; x < A07_X + 128; x++) {
                TerrainEngine.Column col = terrainOn.sample(x, z);
                double sig = ColumnBlocks.splitSnowRibSignal(terrainOn, CONTROL_SEED, col, x, z);
                TerrainEngine.Column prevX = terrainOn.sample(x - 1, z);
                double sigPrevX = ColumnBlocks.splitSnowRibSignal(terrainOn, CONTROL_SEED, prevX, x - 1, z);
                if (sig != 0.0 || sigPrevX != 0.0) {
                    int bin = Math.floorMod(x, 16) == 0 ? 1 : 0;
                    seamSum[bin] += Math.abs(sig - sigPrevX);
                    seamCount[bin]++;
                    if (bin == 1) activeSeamCrossings++;
                }
            }
        }
        assertTrue(activeSeamCrossings >= 20,
            "Expected active split-snow signals crossing alpine chunk seams near A07 (lowAltChecked=" + lowAltChecked + ")");
        double meanSeam = seamSum[1] / seamCount[1];
        double meanInterior = seamSum[0] / seamCount[0];
        assertTrue(meanSeam <= meanInterior * 1.25 + 0.015,
            "Chunk-seam mean delta (" + meanSeam + ") exceeded interior 1-block mean delta (" + meanInterior + ")");
    }

    @Test
    void v12WaterfallSideViewingWindowStaysStrictlyOutsideWatertightBasinsAndCurtain() throws Exception {
        TerrainSettings overworldOn = overworldSettings().withOption(WorldOption.WATER_WIND_TRACES, 1);
        TerrainEngine controlEngine = new TerrainEngine(CONTROL_SEED, overworldOn);

        List<MountainWaterfalls.Site> sites = new ArrayList<>();
        // R5 cell (0, -1) on CONTROL_SEED
        MountainWaterfalls.Site r5 = MountainWaterfalls.siteAtCell(controlEngine, CONTROL_SEED, 0, -1);
        if (r5 == null) {
            TerrainEngine defaultsControl = new TerrainEngine(CONTROL_SEED,
                TerrainSettings.defaults().withOption(WorldOption.WATER_WIND_TRACES, 1));
            r5 = MountainWaterfalls.siteAtCell(defaultsControl, CONTROL_SEED, 0, -1);
        }
        assertNotNull(r5, "Expected R5 MountainWaterfalls site at cell (0, -1) on CONTROL_SEED");
        sites.add(r5);

        // Additional real sites on CONTROL_SEED
        for (int gz = -7; gz <= 7 && sites.size() < 6; gz++) {
            for (int gx = -7; gx <= 7 && sites.size() < 6; gx++) {
                if (gx == 0 && gz == -1) continue;
                MountainWaterfalls.Site s = MountainWaterfalls.siteAtCell(controlEngine, CONTROL_SEED, gx, gz);
                if (s != null) sites.add(s);
            }
        }

        // Known reference sites on seed 42L (v2 defaults) + live v4 defaults
        TerrainEngine seed42Engine = new TerrainEngine(42L,
            TerrainSettings.defaults()
                .withAlgorithmVersion(TerrainSettings.V2_ALGORITHM_VERSION)
                .withOption(WorldOption.WATER_WIND_TRACES, 1));
        for (int[] cell : new int[][] { { 4, 1 }, { 3, -1 }, { 6, -8 }, { 2, 8 } }) {
            MountainWaterfalls.Site s = MountainWaterfalls.siteAtCell(seed42Engine, 42L, cell[0], cell[1]);
            if (s != null) sites.add(s);
        }
        TerrainEngine liveV4Engine = new TerrainEngine(42L,
            TerrainSettings.defaults().withOption(WorldOption.WATER_WIND_TRACES, 1));
        int v4Sites = 0;
        for (int gz = -6; gz <= 6 && v4Sites < 2; gz++) {
            for (int gx = -6; gx <= 6 && v4Sites < 2; gx++) {
                MountainWaterfalls.Site s = MountainWaterfalls.siteAtCell(liveV4Engine, 42L, gx, gz);
                if (s != null) {
                    sites.add(s);
                    v4Sites++;
                }
            }
        }
        assertTrue(v4Sites >= 1, "Expected at least 1 live v4 MountainWaterfalls site");
        assertTrue(sites.size() >= 6, "Expected at least 6 real waterfall sites, found " + sites.size());

        for (MountainWaterfalls.Site site : sites) {
            MountainWaterfallDecorator.ViewWindow win = MountainWaterfallDecorator.viewWindowFor(site);
            assertEquals(win, MountainWaterfallDecorator.viewWindowFor(site),
                "viewWindowFor must be strictly deterministic");
            assertEquals((site.bits() & 1L) == 0L ? 1.0 : -1.0, win.sideSign(), 0.0);
            assertTrue(win.shelfY() > site.lowerWaterY() + 5,
                "Overlook shelfY (" + win.shelfY() + ") must sit > lowerWaterY + 5 (" + (site.lowerWaterY() + 5) + ")");
            assertTrue(win.shelfY() < site.upperWaterY() - 6,
                "Overlook shelfY (" + win.shelfY() + ") must sit < upperWaterY - 6 (" + (site.upperWaterY() - 6) + ")");

            double dx = site.dirX();
            double dz = site.dirZ();
            double px = -dz;
            double pz = dx;

            double cRelX = win.centerX() - site.lipX();
            double cRelZ = win.centerZ() - site.lipZ();
            double cAlong = cRelX * dx + cRelZ * dz;
            double cAcross = cRelX * px + cRelZ * pz;
            double cUDist = AlpineShallows.distance(site, true, win.centerX(), win.centerZ());
            double cLDist = AlpineShallows.distance(site, false, win.centerX(), win.centerZ());

            assertTrue(cUDist >= site.upperRadius() + 4.5,
                "Window center must stay outside upperRadius + 4.5: " + cUDist + " vs " + (site.upperRadius() + 4.5));
            assertTrue(cLDist >= site.lowerRadius() + 2.5,
                "Window center must stay outside lowerRadius + 2.5: " + cLDist + " vs " + (site.lowerRadius() + 2.5));
            assertTrue(Math.abs(cAcross) > site.fallHalfWidth() + 2.5,
                "Window center must stay clear of waterfall curtain: |across|=" + Math.abs(cAcross));
            assertTrue(cAlong >= 3.5 && cAlong <= 11.5,
                "Window center along must lie in [3.5, 11.5], got " + cAlong);
            assertTrue(win.contains(win.centerX(), win.centerZ(), cAlong, cAcross, cUDist, cLDist),
                "ViewWindow must contain its own center column");

            // Sweep neighborhood and verify every accepted column honors basin, curtain, and amphitheater invariants.
            int accepted = 0;
            for (int dzOff = -10; dzOff <= 10; dzOff++) {
                for (int dxOff = -10; dxOff <= 10; dxOff++) {
                    int wx = win.centerX() + dxOff;
                    int wz = win.centerZ() + dzOff;
                    double relX = wx - site.lipX();
                    double relZ = wz - site.lipZ();
                    double along = relX * dx + relZ * dz;
                    double across = relX * px + relZ * pz;
                    double uDist = AlpineShallows.distance(site, true, wx, wz);
                    double lDist = AlpineShallows.distance(site, false, wx, wz);
                    if (!win.contains(wx, wz, along, across, uDist, lDist)) continue;
                    accepted++;
                    assertTrue(uDist >= site.upperRadius() + 4.5);
                    assertTrue(lDist >= site.lowerRadius() + 2.5);
                    assertTrue(Math.abs(across) >= site.fallHalfWidth() + 5.0);
                    assertTrue(along >= 3.5 && along <= 11.5);
                    assertTrue(lDist <= site.lowerRadius() + 30.0,
                        "Viewing window must remain inside the lower amphitheater zone");
                }
            }
            assertTrue(accepted >= 8 && accepted <= 64,
                "Expected compact walkable side viewing shelf (8..64 columns), got " + accepted);

            // Explicit negative boundary checks: never breach either basin rim or waterfall curtain.
            assertFalse(win.contains(win.centerX(), win.centerZ(), cAlong, cAcross,
                site.upperRadius() + 4.4, cLDist));
            assertFalse(win.contains(win.centerX(), win.centerZ(), cAlong, cAcross,
                cUDist, site.lowerRadius() + 2.4));
            assertFalse(win.contains(win.centerX(), win.centerZ(), cAlong,
                win.sideSign() * (site.fallHalfWidth() + 2.5), cUDist, cLDist));
            assertFalse(win.contains(win.centerX(), win.centerZ(), 2.0, cAcross, cUDist, cLDist));
        }
    }

    private static int[] findNearestCalmShallowLake(TerrainEngine terrain, int cx, int cz) {
        int[] near = scanShallowLake(terrain, cx, cz, 160, 2);
        if (near != null) return near;
        return scanShallowLake(terrain, cx, cz, 512, 4);
    }

    private static int[] scanShallowLake(TerrainEngine terrain, int cx, int cz, int maxRadius, int stride) {
        int bestX = 0;
        int bestZ = 0;
        long bestDist2 = Long.MAX_VALUE;
        boolean found = false;
        for (int z = cz - maxRadius; z <= cz + maxRadius; z += stride) {
            for (int x = cx - maxRadius; x <= cx + maxRadius; x += stride) {
                TerrainEngine.Column col = terrain.sample(x, z);
                if (!LakePlantDecorator.isCalmShallowLakeShore(col)) continue;
                long dx = x - cx;
                long dz = z - cz;
                long d2 = dx * dx + dz * dz;
                if (d2 < bestDist2) {
                    bestDist2 = d2;
                    bestX = x;
                    bestZ = z;
                    found = true;
                }
            }
        }
        return found ? new int[] { bestX, bestZ } : null;
    }

    private static int verifySnowSeamContinuity(TerrainEngine terrain, boolean verticalXSeam,
                                                int seamCoord, int from, int to, int step,
                                                boolean checkActiveDeltaRatio) {
        int activeCrossings = 0;
        double seamDeltaSum = 0.0;
        double interiorDeltaSum = 0.0;
        for (int t = from; t <= to; t += step) {
            int xA = verticalXSeam ? seamCoord : t;
            int zA = verticalXSeam ? t : seamCoord;
            int xB = verticalXSeam ? seamCoord + 1 : t;
            int zB = verticalXSeam ? t : seamCoord + 1;
            int xPrev = verticalXSeam ? seamCoord - 1 : t;
            int zPrev = verticalXSeam ? t : seamCoord - 1;
            int xNext = verticalXSeam ? seamCoord + 2 : t;
            int zNext = verticalXSeam ? t : seamCoord + 2;

            TerrainEngine.Column colA = terrain.sample(xA, zA);
            TerrainEngine.Column colB = terrain.sample(xB, zB);
            double sigA = ColumnBlocks.splitSnowRibSignal(terrain, CONTROL_SEED, colA, xA, zA);
            double sigB = ColumnBlocks.splitSnowRibSignal(terrain, CONTROL_SEED, colB, xB, zB);
            double seamDiff = Math.abs(sigB - sigA);

            if (sigA != 0.0 || sigB != 0.0) {
                activeCrossings++;
                TerrainEngine.Column colPrev = terrain.sample(xPrev, zPrev);
                TerrainEngine.Column colNext = terrain.sample(xNext, zNext);
                double sigPrev = ColumnBlocks.splitSnowRibSignal(terrain, CONTROL_SEED, colPrev, xPrev, zPrev);
                double sigNext = ColumnBlocks.splitSnowRibSignal(terrain, CONTROL_SEED, colNext, xNext, zNext);
                seamDeltaSum += seamDiff;
                interiorDeltaSum += 0.5 * (Math.abs(sigA - sigPrev) + Math.abs(sigNext - sigB));

                double convA = convexity8(terrain, colA.height(), xA, zA);
                double convB = convexity8(terrain, colB.height(), xB, zB);
                if (Math.abs(convB - convA) < 0.40 && Math.abs(colB.slope() - colA.slope()) < 0.08
                    && Math.abs(colB.height() - colA.height()) <= 2) {
                    assertTrue(seamDiff < 0.15,
                        "Unexpected chunk-seam jump across (" + xA + "," + zA + ")|(" + xB + "," + zB
                            + "): sigA=" + sigA + " sigB=" + sigB);
                }
            }
        }
        if (checkActiveDeltaRatio && activeCrossings >= 8) {
            double meanSeam = seamDeltaSum / activeCrossings;
            double meanInterior = interiorDeltaSum / activeCrossings;
            assertTrue(meanSeam <= meanInterior * 1.45 + 0.03,
                "Chunk-seam mean delta (" + meanSeam + ") exceeded interior 1-block mean delta (" + meanInterior + ")");
        }
        return activeCrossings;
    }

    private static double convexity8(TerrainEngine terrain, int centerH, int x, int z) {
        double avg4 = 0.25 * (
            terrain.sample(x + 8, z).height()
            + terrain.sample(x - 8, z).height()
            + terrain.sample(x, z + 8).height()
            + terrain.sample(x, z - 8).height()
        );
        return centerH - avg4;
    }
}
