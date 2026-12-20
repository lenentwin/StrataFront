package dev.stratafront.terrain;

import org.junit.jupiter.api.Test;

import static dev.stratafront.terrain.BiomeKind.*;
import static dev.stratafront.terrain.TerrainEngine.SEA_LEVEL;
import static org.junit.jupiter.api.Assertions.*;

final class CoastalReliefTest {
    private static final long REGRESSION_SEED = -6246794624753152227L;

    @Test
    void dryPlateauStaysUnbrokenEvenWhereTheIslandFieldIsCloseToZero() {
        TerrainEngine engine = new TerrainEngine(REGRESSION_SEED, TerrainSettings.defaults().withAlgorithmVersion(TerrainSettings.V2_ALGORITHM_VERSION));
        int[][] sites = {{-26177, 3514}, {-26533, 3966}, {-26645, 4714}};
        for (int[] site : sites) {
            int worstCut = 0;
            int dryShore = 0;
            for (int z = site[1] - 192; z <= site[1] + 192; z += 4) {
                for (int x = site[0] - 192; x <= site[0] + 192; x += 4) {
                    TerrainEngine.Column c = engine.sample(x, z);
                    if (isShore(c.biome())) dryShore++;
                    // A narrow trench has high ground on BOTH sides. A one-way drop is fine.
                    int acrossX = Math.min(engine.sample(x - 24, z).height(), engine.sample(x + 24, z).height());
                    int acrossZ = Math.min(engine.sample(x, z - 24).height(), engine.sample(x, z + 24).height());
                    worstCut = Math.max(worstCut, Math.max(acrossX, acrossZ) - c.height());
                }
            }
            assertEquals(0, dryShore, "Coastal biomes on dry plateau at X=" + site[0]);
            assertTrue(worstCut < 16, "Inland incision of " + worstCut + " blocks at X=" + site[0]);
        }
    }

    @Test
    void cliffsRiseDirectlyBehindTheSurfAndSurviveWithoutBeachBiomes() {
        TerrainSettings settings = TerrainSettings.defaults();
        TerrainSettings.BiomeRule disabled = new TerrainSettings.BiomeRule(0, 1, 1, 0, 0);
        TerrainEngine engine = new TerrainEngine(REGRESSION_SEED,
            settings.withRule(BEACH, disabled).withRule(STONY_SHORE, disabled));
        int walls = 0;
        for (int z = 4800; z <= 5000; z += 8) {
            for (int x = -27340; x <= -27100; x++) {
                if (!isSea(engine.sample(x, z)) || isSea(engine.sample(x + 1, z))) continue;
                TerrainEngine.Column top = engine.sample(x + 32, z);
                if (top.biome() == SEA_CLIFFS && top.height() >= SEA_LEVEL + 48) walls++;
                break;
            }
        }
        assertTrue(walls >= 16, "The continuous coastal wall disappeared: " + walls + " transects");
    }

    @Test
    void shoreBiomesHaveRealWaterNearbyAtDifferentWorldScales() {
        int cliffs = 0, chalk = 0, shore = 0;
        for (double scale : new double[]{0.48, 2.0, 3.5}) {
            TerrainSettings s = TerrainSettings.defaults();
            TerrainEngine engine = new TerrainEngine(42L, new TerrainSettings(
                s.temperature(), s.humidity(), s.erosion(), scale, s.mountains(), s.biomeRules(),
                s.landscape(), s.fieldShrubDensity(), s.natural(), s.options(), s.waterfalls(), s.caves()));
            int hits = 0;
            for (int iz = -7200; iz <= 1800; iz += 54) {
                for (int ix = -4600; ix <= 5900; ix += 54) {
                    int x = (int) Math.round(ix * scale), z = (int) Math.round(iz * scale);
                    BiomeKind biome = engine.sample(x, z).biome();
                    if (!isShore(biome)) continue;
                    if (biome == SEA_CLIFFS) cliffs++;
                    else if (biome == WHITE_CLIFFS) chalk++;
                    else shore++;
                    hits++;
                    int radius = biome == BEACH || biome == STONY_SHORE ? 28 : 60;
                    assertTrue(hasWater(engine, x, z, radius), biome + " dry at " + x + ", " + z);
                }
            }
            assertTrue(hits > 0, "No coast at scale " + scale);
        }
        assertTrue(cliffs > 0 && chalk > 0 && shore > 0, "Missing a coastal biome family");
    }

    @Test
    void diagonalBeachTracksTheWaterlineAtBlockResolution() {
        TerrainEngine engine = new TerrainEngine(2236296070635946539L, TerrainSettings.defaults());
        int wet = 0;
        for (int z = 3135; z <= 3168; z++) {
            for (int x = -3260; x <= -3212; x++) {
                boolean sea = engine.sample(x, z).seaWater();
                if (sea) wet++;
                assertEquals(engine.inlandAt(x, z) < 0, sea, "Waterline at " + x + ", " + z);
            }
        }
        assertTrue(wet > 100 && wet < 1500);
    }

    @Test
    void shallowWaterExtendsOffshoreAndDeepensGradually() {
        TerrainEngine engine = new TerrainEngine(2236296070635946539L, TerrainSettings.defaults());
        int shallow = 0, previousDepth = 0;
        for (int z = 3150; z <= 3270; z++) {
            TerrainEngine.Column c = engine.sample(-3235, z);
            if (!isSea(c)) {
                assertEquals(0, previousDepth);
                continue;
            }
            int depth = SEA_LEVEL - c.height();
            if (depth <= 2) shallow++;
            assertTrue(depth >= previousDepth && depth <= previousDepth + 1, "Depth step at Z=" + z);
            previousDepth = depth;
        }
        assertTrue(shallow >= 32 && shallow <= 55, "Shallows width " + shallow);
        assertTrue(previousDepth >= 4, "No transition to deeper water");
    }

    @Test
    void largeLakeHasAWetShelfAndDryPlainsDoNotGetBeachSand() {
        TerrainEngine engine = new TerrainEngine(2236296070635946539L, TerrainSettings.defaults().withAlgorithmVersion(TerrainSettings.V2_ALGORITHM_VERSION));
        int wetShelf = 0;
        for (int x = -2140; x <= -2044; x++) {
            TerrainEngine.Column c = engine.sample(x, 2902);
            if (c.lake()) {
                assertEquals(68, c.waterLevel());
                assertTrue(c.height() < c.waterLevel());
                if (c.height() >= 66) wetShelf++;
            }
        }
        assertTrue(wetShelf > 68, "Missing shallow lake margin: " + wetShelf);
        for (int x = -1840; x <= -1760; x += 4) {
            TerrainEngine.Column c = engine.sample(x, 4018);
            assertEquals(PLAINS, c.biome());
            assertEquals(TerrainEngine.NO_WATER, c.waterLevel());
            assertFalse(engine.nearSurf(x, 4018));
        }
        assertTrue(engine.nearSurf(-3235, 3153));
    }

    @Test
    void zeroPlateauRetainsOrdinaryBeachesOnlyNextToTheSea() {
        var settings = TerrainSettings.defaults().withOption(WorldOption.COASTAL_PLATEAU_MAX, 0);
        var terrain = new TerrainEngine(REGRESSION_SEED, settings);
        int beaches = 0;
        for (int z = 4800; z <= 5000; z += 4) {
            for (int x = -27340; x <= -27100; x += 2) {
                var c = terrain.sample(x, z);
                assertEquals(0.0, c.coastalDrop());
                assertNotEquals(SEA_CLIFFS, c.biome());
                assertNotEquals(WHITE_CLIFFS, c.biome());
                if (isShore(c.biome())) {
                    beaches++;
                    assertTrue(hasWater(terrain, x, z, 28));
                }
            }
        }
        assertTrue(beaches > 20);
        assertFalse(isShore(terrain.sample(-26177, 3514).biome()));
    }

    @Test
    void zeroWeightSuppressesDirectAssignmentsWithoutFlatteningTerrain() {
        var zero = new TerrainSettings.BiomeRule(0, 1, 1, 0, 0);
        var base = TerrainSettings.defaults().withOption(WorldOption.VOLCANO_FREQUENCY, 1);
        var disabled = base.withRule(SEA_CLIFFS, zero).withRule(WHITE_CLIFFS, zero)
            .withRule(VOLCANIC_CALDERA, zero);
        var json = com.mojang.serialization.JsonOps.INSTANCE;
        var restored = TerrainSettings.CODEC.parse(json, TerrainSettings.CODEC
            .encodeStart(json, disabled).getOrThrow()).getOrThrow();
        assertEquals(disabled, restored);
        var original = new TerrainEngine(42L, base);
        var allOff = new TerrainEngine(42L, restored);
        assertEquals(WHITE_CLIFFS, original.sample(-6452, -12500).biome());
        assertEquals(SEA_CLIFFS, new TerrainEngine(42L, base.withRule(WHITE_CLIFFS, zero))
            .sample(-6452, -12500).biome());
        assertEquals(WHITE_CLIFFS, new TerrainEngine(42L, base.withRule(SEA_CLIFFS, zero))
            .sample(-6452, -12500).biome());
        assertFalse(isShore(allOff.sample(-6452, -12500).biome()));
        assertEquals(VOLCANIC_CALDERA, original.sample(-1839, -6465).biome());
        for (int x = -1970; x <= -1710; x += 2) {
            var a = original.sample(x, -6465);
            var b = allOff.sample(x, -6465);
            assertNotEquals(VOLCANIC_CALDERA, b.biome());
            assertEquals(a.height(), b.height());
            assertEquals(a.waterLevel(), b.waterLevel());
            assertEquals(original.volcanoActiveLavaY(x, -6465), allOff.volcanoActiveLavaY(x, -6465));
        }
        var normal = new TerrainEngine(REGRESSION_SEED, TerrainSettings.defaults());
        var off = new TerrainEngine(REGRESSION_SEED, TerrainSettings.defaults().withRule(SEA_CLIFFS, zero));
        assertEquals(SEA_CLIFFS, normal.sample(-27178, 4900).biome());
        assertNotEquals(SEA_CLIFFS, off.sample(-27178, 4900).biome());
        assertEquals(normal.sample(-27178, 4900).height(), off.sample(-27178, 4900).height());
    }

    private static boolean isShore(BiomeKind b) {
        return b == SEA_CLIFFS || b == WHITE_CLIFFS || b == BEACH || b == STONY_SHORE;
    }

    private static boolean isSea(TerrainEngine.Column c) {
        return c.waterLevel() == SEA_LEVEL && c.height() < SEA_LEVEL && !c.lake() && !c.river();
    }

    private static boolean hasWater(TerrainEngine engine, int x, int z, int radius) {
        for (int dz = -radius; dz <= radius; dz += 4) {
            for (int dx = -radius; dx <= radius; dx += 4) {
                if (dx * dx + dz * dz <= radius * radius && isSea(engine.sample(x + dx, z + dz))) return true;
            }
        }
        return false;
    }
}
