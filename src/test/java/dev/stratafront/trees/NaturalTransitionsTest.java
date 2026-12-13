package dev.stratafront.trees;

import dev.stratafront.terrain.BiomeKind;
import dev.stratafront.terrain.TerrainEngine;
import dev.stratafront.terrain.TerrainSettings;
import dev.stratafront.terrain.WorldOption;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class NaturalTransitionsTest {
    private static final long SEED_MAIN = 2236296070635946539L;
    private static final long SEED_ALT = 42L;

    private static TerrainEngine.Column syntheticColumn(BiomeKind biome, int height, int waterLevel,
                                                        double temperature, double humidity,
                                                        double slope, double ecotone, double coastalDrop) {
        return new TerrainEngine.Column(
            height, waterLevel, biome, temperature, humidity, slope,
            0.0, 0.0, 0.0, false,
            0.0, 0.0, 0.0, 0, 0.0, 0.0,
            ecotone, 0.0, 0.0, 0.0, 0.0, 0.0,
            null, false, 0.0, coastalDrop
        );
    }

    @Test
    void largeMeadowGladesOpenClearingsAndRespectOptions() {
        TerrainEngine.Column flatForest = syntheticColumn(BiomeKind.FOREST, 96, TerrainEngine.NO_WATER, 0.15, 0.25, 0.06, 0.0, 0.0);
        TerrainEngine.Column wetForest = syntheticColumn(BiomeKind.FOREST, 60, 63, 0.15, 0.25, 0.04, 0.0, 0.0);
        TerrainEngine.Column steepForest = syntheticColumn(BiomeKind.FOREST, 120, TerrainEngine.NO_WATER, 0.15, 0.25, 0.45, 0.0, 0.0);
        TerrainEngine.Column desert = syntheticColumn(BiomeKind.DESERT, 88, TerrainEngine.NO_WATER, 0.75, -0.65, 0.04, 0.0, 0.0);

        int gladeCells = 0;
        int totalCells = 0;
        int maxRun = 0;
        for (int z = -800; z <= 800; z += 8) {
            int run = 0;
            for (int x = -800; x <= 800; x += 8) {
                double g = NaturalTransitions.meadowGlade(SEED_MAIN, x, z, flatForest, 1.0);
                totalCells++;
                if (g >= 0.45) {
                    gladeCells++;
                    run += 8;
                    if (run > maxRun) maxRun = run;
                } else {
                    run = 0;
                }
                assertEquals(0.0, NaturalTransitions.meadowGlade(SEED_MAIN, x, z, flatForest, 0.0),
                    "FOREST_GAPS=0 must disable meadow glades");
                assertEquals(0.0, NaturalTransitions.meadowGlade(SEED_MAIN, x, z, wetForest, 1.0),
                    "Submerged columns must never form meadow glades");
                assertEquals(0.0, NaturalTransitions.meadowGlade(SEED_MAIN, x, z, steepForest, 1.0),
                    "Steep slopes (>0.38) must never form meadow glades");
                assertEquals(0.0, NaturalTransitions.meadowGlade(SEED_MAIN, x, z, desert, 1.0),
                    "Ineligible desert must never form meadow glades");
            }
        }
        double share = (double) gladeCells / totalCells;
        assertTrue(share >= 0.04 && share <= 0.35, "Expected organic glade share in [4%, 35%], got " + share);
        assertTrue(maxRun >= 48, "Expected large continuous meadow glades (>= 48 blocks wide), got " + maxRun);

        double interiorTree = NaturalTransitions.treeDensityMultiplier(flatForest, 0.0, 0.0, 0.0, true, false);
        double gladeTree = NaturalTransitions.treeDensityMultiplier(flatForest, 0.72, 0.0, 0.0, true, false);
        assertTrue(gladeTree < interiorTree * 0.15,
            "Meadow glade core should suppress woodland trees sharply: glade=" + gladeTree + " interior=" + interiorTree);

        double rimEdge = NaturalTransitions.edgeBelt(0.60, 0.28, 0.0, 0.26, true, false);
        assertTrue(rimEdge >= 0.75, "Glade rim should produce a strong edge belt for shrubs & saplings, got " + rimEdge);
    }

    @Test
    void forestEdgeFavorsShrubsAndYoungGrowthWhilePlainsStayAccessible() {
        TerrainEngine.Column forestCol = syntheticColumn(BiomeKind.FOREST, 94, TerrainEngine.NO_WATER, 0.14, 0.24, 0.08, 0.0, 0.0);
        TerrainEngine.Column ecotoneForest = syntheticColumn(BiomeKind.FOREST, 94, TerrainEngine.NO_WATER, 0.14, 0.24, 0.08, 0.55, 0.0);
        TerrainEngine.Column plainsCol = syntheticColumn(BiomeKind.PLAINS, 90, TerrainEngine.NO_WATER, 0.12, -0.10, 0.06, 0.0, 0.0);
        TerrainEngine.Column plainsEdge = syntheticColumn(BiomeKind.PLAINS, 90, TerrainEngine.NO_WATER, 0.12, -0.10, 0.06, 0.60, 0.0);

        double interiorEdge = NaturalTransitions.edgeBelt(0.70, 0.28, 0.0, 0.0, true, false);
        double marginEdge = NaturalTransitions.edgeBelt(0.30, 0.28, 0.0, 0.0, true, false);
        double ecotoneEdge = NaturalTransitions.edgeBelt(0.65, 0.28, 0.55, 0.0, true, false);
        double plainsCoreEdge = NaturalTransitions.edgeBelt(0.30, 0.28, 0.0, 0.0, false, true);
        double plainsBorderEdge = NaturalTransitions.edgeBelt(0.30, 0.28, 0.60, 0.0, false, true);

        assertEquals(0.0, interiorEdge, 1e-6);
        assertEquals(0.0, plainsCoreEdge, 1e-6);
        assertTrue(marginEdge >= 0.85, "Canopy margin must register strong edge belt: " + marginEdge);
        assertTrue(ecotoneEdge >= 0.90, "Biome ecotone must register strong edge belt: " + ecotoneEdge);
        assertTrue(plainsBorderEdge >= 0.75, "Plains border next to woodland must register edge belt: " + plainsBorderEdge);

        double interiorShrub = NaturalTransitions.shrubDensityMultiplier(forestCol, 0.0, interiorEdge, 0.0, true, false);
        double edgeShrub = NaturalTransitions.shrubDensityMultiplier(ecotoneForest, 0.0, marginEdge, 0.0, true, false);
        double plainsCoreShrub = NaturalTransitions.shrubDensityMultiplier(plainsCol, 0.0, plainsCoreEdge, 0.0, false, true);
        double plainsGladeShrub = NaturalTransitions.shrubDensityMultiplier(plainsCol, 0.70, plainsCoreEdge, 0.0, false, true);
        double plainsBorderShrub = NaturalTransitions.shrubDensityMultiplier(plainsEdge, 0.0, plainsBorderEdge, 0.0, false, true);

        assertTrue(edgeShrub > interiorShrub * 2.2,
            "Forest edge shrubs (" + edgeShrub + ") must be much denser than deep interior (" + interiorShrub + ")");
        assertTrue(edgeShrub > plainsCoreShrub * 2.8,
            "Forest edge shrubs (" + edgeShrub + ") must exceed open plains core (" + plainsCoreShrub + ")");
        assertTrue(plainsCoreShrub < 0.55, "Open plains core must stay lightly bushed for accessibility: " + plainsCoreShrub);
        assertTrue(plainsGladeShrub < plainsCoreShrub * 0.60, "Open plains meadow glades must stay extra open: " + plainsGladeShrub);
        assertTrue(plainsBorderShrub > plainsCoreShrub * 2.5, "Plains-woodland border should collect edge shrubs");

        double interiorShift = NaturalTransitions.maturityShift(forestCol, interiorEdge, 0.0, true);
        double edgeShift = NaturalTransitions.maturityShift(ecotoneForest, marginEdge, 0.0, true);
        assertEquals(0.0, interiorShift, 1e-6);
        assertTrue(edgeShift <= -0.35, "Forest edge must strongly favor young saplings, got shift=" + edgeShift);
    }

    @Test
    void windyCoastalHeadlandsThinAndStuntTreesWhileShelteredBaysStayDense() {
        TerrainEngine terrain = new TerrainEngine(SEED_MAIN, TerrainSettings.defaults());
        TerrainSettings.Landscape defLand = TerrainSettings.Landscape.defaults();
        TerrainSettings.Landscape landlocked = new TerrainSettings.Landscape(
            defLand.relief(), defLand.ridgeLength(), defLand.peakSharpness(), defLand.riverWidth(),
            defLand.riverDepth(), defLand.riverDensity(), defLand.duneHeight(), defLand.lakeDensity(),
            defLand.lakeRadius(), defLand.lakeDepth(), defLand.forestDensity(), defLand.willowDensity(),
            defLand.willowSize(), 1.0, defLand.lakePlantDensity(), defLand.forestMaturityDistance());
        TerrainEngine infinitePlains = new TerrainEngine(SEED_MAIN, TerrainSettings.defaults().withLandscape(landlocked));

        int headlands = 0;
        int shelteredCoast = 0;
        int deepInland = 0;
        double sumHeadlandTree = 0.0;
        double sumShelteredTree = 0.0;
        double sumHeadlandShift = 0.0;
        double sumShelteredShift = 0.0;

        for (int z = -10000; z <= 10000; z += 180) {
            for (int x = -10000; x <= 10000; x += 180) {
                TerrainEngine.Column col = terrain.sample(x, z);
                if (col.waterLevel() > col.height()) continue;
                double inland = terrain.inlandAt(x, z);
                double exp = NaturalTransitions.headlandExposure(terrain, x, z, col);
                assertTrue(exp >= 0.0 && exp <= 1.0, "Exposure out of [0,1]: " + exp);
                if (inland > 0.14) {
                    assertEquals(0.0, exp, "Deep inland must short-circuit to 0 exposure");
                    deepInland++;
                } else if (exp >= 0.42) {
                    headlands++;
                    sumHeadlandTree += NaturalTransitions.treeDensityMultiplier(col, 0.0, 0.0, exp, true, false);
                    sumHeadlandShift += NaturalTransitions.maturityShift(col, 0.0, exp, true);
                    assertTrue(NaturalTransitions.preferWindSweptShrub(exp), "Windy headland should prefer sparse wind-swept scrub");
                } else if (inland > 0.0 && inland <= 0.095 && exp < 0.12) {
                    shelteredCoast++;
                    sumShelteredTree += NaturalTransitions.treeDensityMultiplier(col, 0.0, 0.0, exp, true, false);
                    sumShelteredShift += NaturalTransitions.maturityShift(col, 0.0, exp, true);
                }
                // Infinite plains (landFill == 1.0) must never report coastal headland exposure.
                TerrainEngine.Column ipCol = infinitePlains.sample(x, z);
                assertEquals(0.0, NaturalTransitions.headlandExposure(infinitePlains, x, z, ipCol),
                    "INFINITE_PLAINS must have zero coastal headland exposure");
            }
        }

        assertTrue(deepInland > 200, "Expected ample inland samples: " + deepInland);
        assertTrue(shelteredCoast > 50, "Expected ample sheltered coast samples: " + shelteredCoast);
        assertTrue(headlands >= 12, "Expected protruding coastal headlands on continental sweep, got " + headlands);

        double avgHeadlandTree = sumHeadlandTree / headlands;
        double avgShelteredTree = sumShelteredTree / shelteredCoast;
        double avgHeadlandShift = sumHeadlandShift / headlands;
        double avgShelteredShift = sumShelteredShift / shelteredCoast;

        assertTrue(avgHeadlandTree < avgShelteredTree * 0.65,
            "Windy headlands must thin trees significantly: headland=" + avgHeadlandTree + " sheltered=" + avgShelteredTree);
        assertTrue(avgHeadlandShift < avgShelteredShift - 0.18,
            "Windy headlands must stunt tree maturity: headland=" + avgHeadlandShift + " sheltered=" + avgShelteredShift);
    }

    @Test
    void climateAndSlopeFactorsVarySmoothlyAndMonotonically() {
        for (double temp : new double[] { -0.55, 0.10, 0.55 }) {
            double dry = NaturalTransitions.climateTreeFactor(temp, -0.55);
            double mesic = NaturalTransitions.climateTreeFactor(temp, 0.0);
            double humid = NaturalTransitions.climateTreeFactor(temp, 0.55);
            assertTrue(dry < mesic && mesic < humid,
                "Tree density must rise Dry < Mesic < Humid at temp=" + temp + ": " + dry + ", " + mesic + ", " + humid);
        }
        assertTrue(NaturalTransitions.climateTreeFactor(-0.80, 0.10) < NaturalTransitions.climateTreeFactor(0.10, 0.10),
            "Subarctic cold limit should thin trees compared to mild temperate climate");
        assertTrue(NaturalTransitions.climateTreeFactor(0.70, -0.45) < NaturalTransitions.climateTreeFactor(0.10, -0.45),
            "Hot dry stress should thin trees more than temperate dry");

        double[] sampleSlopes = { 0.0, 0.10, 0.20, 0.30, 0.42, 0.55, 0.62, 0.70 };
        double prev = Double.POSITIVE_INFINITY;
        for (double s : sampleSlopes) {
            double f = NaturalTransitions.slopeTreeFactor(s);
            assertTrue(f >= 0.0 && f <= 1.0, "Slope factor out of range at " + s + ": " + f);
            assertTrue(f <= prev + 1e-9, "Slope factor must be monotonically non-increasing at " + s);
            prev = f;
        }
        assertEquals(1.0, NaturalTransitions.slopeTreeFactor(0.08), 1e-6);
        assertTrue(NaturalTransitions.slopeTreeFactor(0.28) < 0.90, "Moderate slope should already gently thin trees");
        assertTrue(NaturalTransitions.slopeTreeFactor(0.50) < 0.45, "Steep slope should thin trees strongly");
        assertEquals(0.0, NaturalTransitions.slopeTreeFactor(0.65), 1e-6);

        TerrainEngine.Column flat = syntheticColumn(BiomeKind.FOREST, 90, TerrainEngine.NO_WATER, 0.1, 0.2, 0.08, 0.0, 0.0);
        TerrainEngine.Column steep = syntheticColumn(BiomeKind.FOREST, 90, TerrainEngine.NO_WATER, 0.1, 0.2, 0.52, 0.0, 0.0);
        assertTrue(NaturalTransitions.maturityShift(steep, 0.0, 0.0, true)
            < NaturalTransitions.maturityShift(flat, 0.0, 0.0, true) - 0.15,
            "Steep slopes must shift maturity younger than flat ground");
    }

    @Test
    void deterministicAcrossRepeatedAndParallelEvaluations() {
        TerrainEngine terrain = new TerrainEngine(SEED_ALT, TerrainSettings.defaults());
        int patchScale = NaturalTransitions.forestPatchScale(terrain);
        double gaps = NaturalTransitions.forestGaps(terrain);
        double edgeThreshold = NaturalTransitions.forestEdgeThreshold(terrain);
        double gapsOpt = terrain.settings().option(WorldOption.FOREST_GAPS);

        List<int[]> coords = new ArrayList<>();
        for (int z = -2000; z <= 2000; z += 400) {
            for (int x = -2000; x <= 2000; x += 400) {
                coords.add(new int[] { x, z });
            }
        }
        double[] sequential = new double[coords.size()];
        for (int i = 0; i < coords.size(); i++) {
            sequential[i] = evalCombined(terrain, SEED_ALT, coords.get(i)[0], coords.get(i)[1], patchScale, gaps, edgeThreshold, gapsOpt);
        }
        double[] parallel = IntStream.range(0, coords.size()).parallel()
            .mapToDouble(i -> evalCombined(terrain, SEED_ALT, coords.get(i)[0], coords.get(i)[1], patchScale, gaps, edgeThreshold, gapsOpt))
            .toArray();
        assertArrayEquals(sequential, parallel, 0.0, "NaturalTransitions must be bit-identical under parallel evaluation");
    }

    private static double evalCombined(TerrainEngine terrain, long seed, int x, int z,
                                       int patchScale, double gaps, double edgeThreshold, double gapsOpt) {
        TerrainEngine.Column col = terrain.sample(x, z);
        double cover = NaturalTransitions.vegetationCover(seed, x, z, patchScale, gaps);
        double glade = NaturalTransitions.meadowGlade(seed, x, z, col, gapsOpt);
        boolean woodland = col.biome() == BiomeKind.FOREST || col.biome() == BiomeKind.TAIGA || col.biome() == BiomeKind.BIRCH_FOREST;
        boolean openPlains = NaturalTransitions.isOpenPlains(col.biome());
        double edge = NaturalTransitions.edgeBelt(cover, edgeThreshold, col.ecotone(), glade, woodland, openPlains);
        double headland = NaturalTransitions.headlandExposure(terrain, x, z, col);
        double tm = NaturalTransitions.treeDensityMultiplier(col, glade, edge, headland, woodland, openPlains);
        double sm = NaturalTransitions.shrubDensityMultiplier(col, glade, edge, headland, woodland, openPlains);
        double ms = NaturalTransitions.maturityShift(col, edge, headland, woodland);
        return cover * 3.1 + glade * 5.7 + edge * 7.3 + headland * 11.1 + tm * 13.7 + sm * 17.3 + ms * 19.9;
    }
}
