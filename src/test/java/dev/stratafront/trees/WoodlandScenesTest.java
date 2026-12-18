package dev.stratafront.trees;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import dev.stratafront.clutter.AmbientClutterDecorator;
import dev.stratafront.terrain.BiomeKind;
import dev.stratafront.terrain.RegionalClimate;
import dev.stratafront.terrain.TerrainEngine;
import dev.stratafront.terrain.TerrainSettings;
import dev.stratafront.terrain.WorldOption;
import dev.stratafront.trees.ForestDecorator.Plant;
import dev.stratafront.trees.TreeShapes.Material;
import dev.stratafront.trees.TreeShapes.Site;
import dev.stratafront.trees.TreeShapes.Size;
import dev.stratafront.trees.TreeShapes.Voxel;
import dev.stratafront.trees.TreeShapes.Wood;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.stream.IntStream;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class WoodlandScenesTest {
    private static final long CONTROL_SEED = -7282931717569368816L;
    private static final int A01_X = -4120;
    private static final int A01_Z = 80;
    private static final int A02_X = 200;
    private static final int A02_Z = -880;
    private static final int A10_X = 4520;
    private static final int A10_Z = -880;

    private static TerrainSettings overworldSettings() throws Exception {
        try (var stream = WoodlandScenesTest.class.getResourceAsStream(
                "/data/stratafront_wgo/worldgen/world_preset/overworld.json")) {
            assertNotNull(stream, "Packaged overworld.json preset must exist");
            JsonObject preset = JsonParser.parseReader(new InputStreamReader(stream, StandardCharsets.UTF_8))
                .getAsJsonObject();
            JsonObject raw = preset.getAsJsonObject("dimensions")
                .getAsJsonObject("minecraft:overworld")
                .getAsJsonObject("generator")
                .getAsJsonObject("biome_source")
                .getAsJsonObject("settings");
            // Pin RC1 landmass profile & climate (0) so legacy anchor coordinates A01/A02/A10 stay on their verified landforms.
            return TerrainSettings.CODEC.parse(JsonOps.INSTANCE, raw).getOrThrow()
                .withOption(WorldOption.ISLAND_PROFILE, 0)
                .withOption(WorldOption.REGIONAL_IDENTITY, 0);
        }
    }

    private static TerrainEngine.Column column(BiomeKind biome, int height, int waterLevel,
                                               double slope, boolean river, boolean lake) {
        return new TerrainEngine.Column(
            height, waterLevel, biome, 0.12, 0.35, slope,
            0.0, 0.0, 0.0, lake,
            0.0, 0.0, 0.0, 0, 0.0, 0.0,
            0.0, 0.0, 0.0, 0.0, 0.0, 0.0,
            null, river, 0.0, 0.0
        );
    }

    private static double crownAlignment(EdgeCrown crown, int rotation, double dirX, double dirZ) {
        double len = Math.hypot(crown.x(), crown.z());
        double dLen = Math.hypot(dirX, dirZ);
        if (len < 1e-9 || dLen < 1e-9) return 0.0;
        double rx = switch (rotation) {
            case 1 -> -crown.z();
            case 2 -> -crown.x();
            case 3 ->  crown.z();
            default -> crown.x();
        };
        double rz = switch (rotation) {
            case 1 ->  crown.x();
            case 2 -> -crown.z();
            case 3 -> -crown.x();
            default -> crown.z();
        };
        return (rx * dirX + rz * dirZ) / (len * dLen);
    }

    private static Voxel voxel(int x, int y, int z, Material material) {
        return new Voxel(x, y, z, material, (byte) 0, (byte) 0, (byte) 0);
    }

    @Test
    void v03WindSweptHeadlandLeansLeewardMoreThanShelteredAndLeavesQuarterWild() {
        double windX = Math.cos(0.28);
        double windZ = Math.sin(0.28);

        // Verify symmetric shapes stay strictly untouched and shared templates are never mutated.
        Voxel[] symmetric = {
            voxel(0, 0, 0, Material.LOG_Y),
            voxel(-1, 6, 0, Material.LEAVES),
            voxel(1, 6, 0, Material.LEAVES)
        };
        Voxel[] symSnapshot = symmetric.clone();
        for (int i = 0; i < 256; i++) {
            long random = TreeShapes.mix(i + 17L);
            int original = (int) (random >>> 62);
            assertEquals(original, EdgeCrown.rotation(symmetric, original, random, 0.0, 0.0, 0.0, 0.85, windX, windZ));
        }
        assertArrayEquals(symSnapshot, symmetric);

        // Verify exact ~25% wild fraction on a pure east-leaning shape forced to start opposite to wind.
        Voxel[] eastLeaning = { voxel(0, 0, 0, Material.LOG_Y), voxel(2, 7, 0, Material.LEAVES) };
        int wildKept = 0;
        int totalWildChecks = 1024;
        for (int i = 0; i < totalWildChecks; i++) {
            long random = TreeShapes.mix(91L * i + 5L);
            int turned = EdgeCrown.rotation(eastLeaning, 2, random, 0.0, 0.0, 0.0, 0.70, 1.0, 0.0);
            if (turned == 2) wildKept++;
            else assertEquals(0, turned);
        }
        double wildShare = (double) wildKept / totalWildChecks;
        assertTrue(wildShare >= 0.20 && wildShare <= 0.30,
            "Expected ~25% wild trees on exposed headland, got " + wildShare);

        // Verify across real TreeShapes templates: exposed headland aligns strongly leeward vs sheltered near zero.
        double exposedDotSum = 0.0;
        double shelteredDotSum = 0.0;
        int asymmetricSamples = 0;
        Wood[] woods = { Wood.OAK, Wood.BIRCH, Wood.SPRUCE, Wood.POPLAR };
        Size[] sizes = { Size.SMALL, Size.MEDIUM_SMALL, Size.MEDIUM };
        for (Wood wood : woods) {
            for (Size size : sizes) {
                for (int variant = 0; variant < TreeShapes.VARIANTS; variant++) {
                    Voxel[] shape = TreeShapes.create(wood, Site.TEMPERATE, size, "forest".hashCode(), variant);
                    Voxel[] snapshot = shape.clone();
                    EdgeCrown crown = EdgeCrown.of(shape);
                    boolean asymmetric = crown.x() * crown.x() + crown.z() * crown.z() >= 0.55 * 0.55;
                    for (int draw = 0; draw < 16; draw++) {
                        long random = TreeShapes.mix(variant * 131L + wood.ordinal() * 977L + size.ordinal() * 31L + draw);
                        int original = (int) (random >>> 62);
                        int exposedTurn = EdgeCrown.rotation(shape, original, random, 0.0, 0.0, 0.0, 0.70, windX, windZ);
                        int shelteredTurn = EdgeCrown.rotation(shape, original, random, 0.0, 0.0, 0.0, 0.0, windX, windZ);
                        assertTrue(exposedTurn >= 0 && exposedTurn < 4);
                        assertEquals(original, shelteredTurn);
                        if (!asymmetric) {
                            assertEquals(original, exposedTurn);
                        } else {
                            exposedDotSum += crownAlignment(crown, exposedTurn, windX, windZ);
                            shelteredDotSum += crownAlignment(crown, shelteredTurn, windX, windZ);
                            asymmetricSamples++;
                        }
                    }
                    assertArrayEquals(snapshot, shape, "Template Voxel[] array must never be mutated");
                }
            }
        }
        assertTrue(asymmetricSamples > 500, "Expected ample asymmetric real tree templates, got " + asymmetricSamples);
        double meanExposed = exposedDotSum / asymmetricSamples;
        double meanSheltered = shelteredDotSum / asymmetricSamples;
        assertTrue(meanExposed > 0.35, "Exposed headland trees must align strongly leeward, got " + meanExposed);
        assertTrue(Math.abs(meanSheltered) < 0.08, "Sheltered trees must have near-zero wind bias, got " + meanSheltered);

        // Verify Plant.windEligible habitat gating and RegionalClimate wind vector normalization.
        var dry = column(BiomeKind.FOREST, 96, TerrainEngine.NO_WATER, 0.12, false, false);
        assertTrue(Plant.windEligible(Wood.OAK, Site.TEMPERATE, dry, true, 0.50));
        assertFalse(Plant.windEligible(Wood.OAK, Site.TEMPERATE, dry, true, 0.20));
        assertFalse(Plant.windEligible(Wood.OAK, Site.TEMPERATE, dry, false, 0.75));
        assertFalse(Plant.windEligible(Wood.OAK, Site.TROPICAL, dry, true, 0.75));
        assertFalse(Plant.windEligible(Wood.OAK, Site.FLOODPLAIN, dry, true, 0.75));
        assertFalse(Plant.windEligible(Wood.MANGROVE, Site.TEMPERATE, dry, true, 0.75));
        assertFalse(Plant.windEligible(Wood.JUNGLE, Site.TEMPERATE, dry, true, 0.75));
        assertFalse(Plant.windEligible(Wood.BIRCH, Site.TEMPERATE, column(BiomeKind.BIRCH_FOREST, 62, 63, 0.05, false, false), true, 0.75));
        assertFalse(Plant.windEligible(Wood.BIRCH, Site.TEMPERATE, column(BiomeKind.BIRCH_FOREST, 96, TerrainEngine.NO_WATER, 0.05, true, false), true, 0.75));
        assertFalse(Plant.windEligible(Wood.BIRCH, Site.TEMPERATE, column(BiomeKind.BIRCH_FOREST, 96, TerrainEngine.NO_WATER, 0.05, false, true), true, 0.75));

        double rwx = RegionalClimate.windDirX(CONTROL_SEED, A01_X, A01_Z);
        double rwz = RegionalClimate.windDirZ(CONTROL_SEED, A01_X, A01_Z);
        assertEquals(1.0, Math.hypot(rwx, rwz), 1e-12, "Regional wind vector must be unit length");
        assertTrue(rwx > 0.75, "Prevailing westerlies must blow leeward (+X easterly), got wx=" + rwx);
        assertEquals(Math.cos(RegionalClimate.windAngle(CONTROL_SEED, A01_X, A01_Z)), rwx, 1e-15);
        assertEquals(Math.sin(RegionalClimate.windAngle(CONTROL_SEED, A01_X, A01_Z)), rwz, 1e-15);
    }

    @Test
    void v03HeadlandVsShelteredBayPairInRealTerrain() throws Exception {
        TerrainSettings settings = overworldSettings().withOption(WorldOption.WATER_WIND_TRACES, 1);
        TerrainEngine terrain = new TerrainEngine(CONTROL_SEED, settings);
        Voxel[] leaningShape = TreeShapes.create(Wood.OAK, Site.TEMPERATE, Size.MEDIUM_SMALL, "forest".hashCode(), 0);
        // Ensure we pick a genuinely asymmetric real template for crisp measurement.
        for (int v = 0; v < TreeShapes.VARIANTS; v++) {
            Voxel[] candidate = TreeShapes.create(Wood.OAK, Site.TEMPERATE, Size.MEDIUM_SMALL, "forest".hashCode(), v);
            EdgeCrown c = EdgeCrown.of(candidate);
            if (c.x() * c.x() + c.z() * c.z() >= 0.75 * 0.75) {
                leaningShape = candidate;
                break;
            }
        }
        EdgeCrown crown = EdgeCrown.of(leaningShape);
        assertTrue(crown.x() * crown.x() + crown.z() * crown.z() >= 0.55 * 0.55);

        int exposedCount = 0;
        int shelteredCount = 0;
        double exposedAlign = 0.0;
        double shelteredAlign = 0.0;

        // Sweep coast around A01 (-4120, 80) first, plus continental coastal sweep for abundant sheltered bays & capes.
        int[][] boxes = {
            { A01_X - 800, A01_X + 800, A01_Z - 800, A01_Z + 800, 40 },
            { -6400, 2400, -4800, 3200, 200 }
        };
        for (int[] box : boxes) {
            for (int z = box[2]; z <= box[3]; z += box[4]) {
                for (int x = box[0]; x <= box[1]; x += box[4]) {
                    TerrainEngine.Column col = terrain.sample(x, z);
                    if (col.waterLevel() > col.height()) continue;
                    double headland = NaturalTransitions.headlandExposure(terrain, x, z, col);
                    double wx = RegionalClimate.windDirX(CONTROL_SEED, x, z);
                    double wz = RegionalClimate.windDirZ(CONTROL_SEED, x, z);
                    if (headland >= 0.35) {
                        Plant windy = new Plant(Wood.OAK, 0, leaningShape, 0.0, 0.0, 0.0, headland, wx, wz);
                        for (int k = 0; k < 8; k++) {
                            long r = TreeShapes.mix(x * 31L ^ z * 97L ^ k * 13L);
                            exposedAlign += crownAlignment(crown, windy.rotation(r), wx, wz);
                            exposedCount++;
                        }
                    } else if (headland < 0.10) {
                        Plant sheltered = new Plant(Wood.OAK, 0, leaningShape, 0.0, 0.0, 0.0, headland, wx, wz);
                        for (int k = 0; k < 4; k++) {
                            long r = TreeShapes.mix(x * 31L ^ z * 97L ^ k * 13L);
                            int rot = sheltered.rotation(r);
                            assertEquals((int) (r >>> 62), rot, "Sheltered/interior columns must keep original turn");
                            shelteredAlign += crownAlignment(crown, rot, wx, wz);
                            shelteredCount++;
                        }
                    }
                }
            }
            if (exposedCount >= 40 && shelteredCount >= 40) break;
        }

        assertTrue(exposedCount >= 24, "Expected exposed coastal headlands around A01/coast, got " + exposedCount);
        assertTrue(shelteredCount >= 40, "Expected sheltered bays & interior columns, got " + shelteredCount);
        double meanExposed = exposedAlign / exposedCount;
        double meanSheltered = shelteredAlign / shelteredCount;
        assertTrue(meanExposed > 0.35, "Real coastal headlands must align leeward: " + meanExposed);
        assertTrue(Math.abs(meanSheltered) < 0.12, "Sheltered coast/interior must stay unbiased: " + meanSheltered);
        assertTrue(meanExposed > meanSheltered + 0.30,
            "Headlands (" + meanExposed + ") must lean strongly leeward compared to sheltered (" + meanSheltered + ")");
    }

    @Test
    void v04GladeCenterClearanceAndNarrowPassCancellation() throws Exception {
        // 1. Unit-test blocksNarrowPass across synthetic corridors and open rims.
        var flatDry = column(BiomeKind.FOREST, 96, TerrainEngine.NO_WATER, 0.06, false, false);
        var steepWall = column(BiomeKind.FOREST, 100, TerrainEngine.NO_WATER, 0.52, false, false);
        var dropOff = column(BiomeKind.FOREST, 92, TerrainEngine.NO_WATER, 0.18, false, false);
        var submerged = column(BiomeKind.RIVER, 60, 63, 0.05, true, false);

        // Narrow ravine: log along EAST (stepX=1, stepZ=0), both z=+2 and z=-2 are steep walls.
        AmbientClutterDecorator.ColumnSampler narrowRavine = (x, z) -> Math.abs(z) >= 2 ? steepWall : flatDry;
        assertTrue(AmbientClutterDecorator.blocksNarrowPass(narrowRavine, 0, 0, 1, 0, 5),
            "Fallen log spanning between two steep ravine walls must be cancelled");

        // Water-flanked causeway: both z=+2 and z=-2 are submerged.
        AmbientClutterDecorator.ColumnSampler causeway = (x, z) -> Math.abs(z) >= 2 ? submerged : flatDry;
        assertTrue(AmbientClutterDecorator.blocksNarrowPass(causeway, 0, 0, 1, 0, 5),
            "Fallen log spanning a narrow water-flanked causeway must be cancelled");

        // Steep ledge on one side, water on the opposite side -> still pinches the pass.
        AmbientClutterDecorator.ColumnSampler cliffAndWater = (x, z) -> z >= 2 ? dropOff : (z <= -2 ? submerged : flatDry);
        assertTrue(AmbientClutterDecorator.blocksNarrowPass(cliffAndWater, 0, 0, 1, 0, 5),
            "Fallen log pinched between a drop-off and water must be cancelled");

        // One-sided bank (cliff on z=+2, open flat glade on z=-2) -> open rim, allowed!
        AmbientClutterDecorator.ColumnSampler oneSidedBank = (x, z) -> z >= 2 ? steepWall : flatDry;
        assertFalse(AmbientClutterDecorator.blocksNarrowPass(oneSidedBank, 0, 0, 1, 0, 5),
            "Fallen log along a one-sided hillside rim must be allowed");

        // Open glade rim: flat dry ground on both perpendicular sides -> allowed!
        AmbientClutterDecorator.ColumnSampler openGladeRim = (x, z) -> flatDry;
        assertFalse(AmbientClutterDecorator.blocksNarrowPass(openGladeRim, 0, 0, 1, 0, 5),
            "Fallen log on an open flat glade rim must be allowed");
        assertFalse(AmbientClutterDecorator.blocksNarrowPass(openGladeRim, 0, 0, 0, 1, 5));

        // 2. Real terrain around A02 (200, -880): verify sunlit forest glades have buildable 9x9 pads and rim spots.
        TerrainSettings settings = overworldSettings().withOption(WorldOption.WATER_WIND_TRACES, 1);
        TerrainEngine terrain = new TerrainEngine(CONTROL_SEED, settings);
        double gapsOption = settings.option(WorldOption.FOREST_GAPS);

        int openPads = 0;
        int rimSpotsFound = 0;
        int[][] boxes = {
            { A02_X - 480, A02_X + 480, A02_Z - 480, A02_Z + 480, 16 },
            { A02_X - 1120, A02_X + 1120, A02_Z - 1120, A02_Z + 1120, 32 }
        };
        for (int[] box : boxes) {
            for (int z = box[2]; z <= box[3]; z += box[4]) {
                for (int x = box[0]; x <= box[1]; x += box[4]) {
                    TerrainEngine.Column center = terrain.sample(x, z);
                    if (center.waterLevel() > center.height() || center.slope() > 0.22) continue;
                    if (!NaturalTransitions.isMeadowEligible(center.biome())) continue;
                    double glade = NaturalTransitions.meadowGlade(CONTROL_SEED, x, z, center, gapsOption);
                    if (glade >= 0.45) {
                        int baseY = center.height();
                        boolean flatPad = true;
                        for (int oz = -4; oz <= 4 && flatPad; oz++) {
                            for (int ox = -4; ox <= 4; ox++) {
                                TerrainEngine.Column p = terrain.sample(x + ox, z + oz);
                                if (p.waterLevel() > p.height() || Math.abs(p.height() - baseY) > 2) {
                                    flatPad = false;
                                    break;
                                }
                            }
                        }
                        if (flatPad) {
                            openPads++;
                            // Sanity check real-terrain blocksNarrowPass overload on open flat glade pad.
                            assertFalse(AmbientClutterDecorator.blocksNarrowPass(terrain, x, z, Direction.EAST, 5),
                                "Open 9x9 glade floor must not register as a narrow pass");
                        }
                    }
                    int[] rim = AmbientClutterDecorator.findGladeRimSpot(
                        terrain, CONTROL_SEED, x & ~15, z & ~15, gapsOption, List.of());
                    if (rim != null) {
                        TerrainEngine.Column rimCol = terrain.sample(rim[0], rim[1]);
                        double rimGlade = NaturalTransitions.meadowGlade(CONTROL_SEED, rim[0], rim[1], rimCol, gapsOption);
                        assertTrue(rimCol.waterLevel() <= rimCol.height(), "Rim spot must be dry");
                        assertTrue(rimCol.slope() <= 0.24, "Rim spot must have gentle slope");
                        assertTrue(rimGlade < 0.45 && NaturalTransitions.gladeRim(rimGlade) >= 0.30,
                            "Relocated rim spot must lie on the glade rim, not the center: glade=" + rimGlade);
                        rimSpotsFound++;
                    }
                }
            }
            if (openPads >= 4 && rimSpotsFound >= 4) break;
        }
        assertTrue(openPads > 0, "Expected sunlit glade clearings with open 9x9 low-relief pads around A02");
        assertTrue(rimSpotsFound > 0, "Expected valid glade-rim log candidate spots around A02");
    }

    @Test
    void v11BirchValleyIslandsCreateYoungOldContrastAndLightGapWithoutDeforestation() throws Exception {
        var birchFlat = column(BiomeKind.BIRCH_FOREST, 92, TerrainEngine.NO_WATER, 0.08, false, false);
        assertTrue(NaturalTransitions.isBirchValleyEligible(birchFlat));

        // Ineligible biomes and terrain constraints must return exact neutral (1.0, 0.0).
        TerrainEngine.Column[] ineligible = {
            column(BiomeKind.FOREST, 92, TerrainEngine.NO_WATER, 0.08, false, false),
            column(BiomeKind.PLAINS, 92, TerrainEngine.NO_WATER, 0.08, false, false),
            column(BiomeKind.TAIGA, 92, TerrainEngine.NO_WATER, 0.08, false, false),
            column(BiomeKind.DARK_FOREST, 92, TerrainEngine.NO_WATER, 0.08, false, false),
            column(BiomeKind.BIRCH_FOREST, 92, TerrainEngine.NO_WATER, 0.34, false, false),
            column(BiomeKind.BIRCH_FOREST, 60, 63, 0.05, false, false),
            column(BiomeKind.BIRCH_FOREST, 92, TerrainEngine.NO_WATER, 0.08, true, false),
            column(BiomeKind.BIRCH_FOREST, 92, TerrainEngine.NO_WATER, 0.08, false, true)
        };
        for (var col : ineligible) {
            assertFalse(NaturalTransitions.isBirchValleyEligible(col));
            assertEquals(1.0, NaturalTransitions.birchIslandDensityFactor(CONTROL_SEED, A10_X, A10_Z, col), 0.0);
            assertEquals(0.0, NaturalTransitions.birchIslandMaturityShift(CONTROL_SEED, A10_X, A10_Z, col), 0.0);
        }

        // Statistical sweep over birch valley field: no deforestation, crisp 8..24 block light gaps, young vs old contrast.
        for (long seed : new long[] { CONTROL_SEED, 42L, 2236296070635946539L }) {
            double sumDensity = 0.0;
            int total = 0;
            int youngStrong = 0;
            int oldStrong = 0;
            int gapRunsInRange = 0;
            for (int z = -320; z <= 320; z += 16) {
                int run = 0;
                for (int x = -320; x <= 320; x++) {
                    double sig = NaturalTransitions.birchIslandSignal(seed, x, z);
                    assertTrue(sig >= -1.0 && sig <= 1.0, "Signal out of [-1, 1]: " + sig);
                    double factor = NaturalTransitions.birchIslandDensityFactor(seed, x, z, birchFlat);
                    double shift = NaturalTransitions.birchIslandMaturityShift(seed, x, z, birchFlat);
                    assertTrue(shift >= -0.24 - 1e-12 && shift <= 0.22 + 1e-12, "Maturity shift out of bounds: " + shift);
                    sumDensity += factor;
                    total++;
                    if (shift < -0.10) youngStrong++;
                    if (shift > 0.10) oldStrong++;
                    if (factor < 0.45) {
                        run++;
                    } else {
                        if (run >= 8 && run <= 24) gapRunsInRange++;
                        run = 0;
                    }
                }
                if (run >= 8 && run <= 24) gapRunsInRange++;
            }
            double avgDensity = sumDensity / total;
            assertTrue(avgDensity >= 0.85 && avgDensity <= 1.15,
                "Average birch density factor must stay in [0.85, 1.15] (no deforestation), got " + avgDensity + " for seed " + seed);
            assertTrue(gapRunsInRange >= 20, "Expected abundant 8..24 block sunlit light gaps, got " + gapRunsInRange);
            assertTrue(youngStrong > total * 0.15, "Expected substantial young pioneer birch islands, got " + youngStrong);
            assertTrue(oldStrong > total * 0.15, "Expected substantial old tall birch islands, got " + oldStrong);
        }

        // Real terrain sweep around A10 (4520, -880) on CONTROL_SEED.
        TerrainSettings settings = overworldSettings().withOption(WorldOption.WATER_WIND_TRACES, 1);
        TerrainEngine terrain = new TerrainEngine(CONTROL_SEED, settings);
        int eligibleCells = 0;
        int realGapCells = 0;
        int realYoungCells = 0;
        int realOldCells = 0;
        double realDensitySum = 0.0;

        int[][] boxes = {
            { A10_X - 480, A10_X + 480, A10_Z - 480, A10_Z + 480, 12 },
            { A10_X - 1200, A10_X + 1200, A10_Z - 1200, A10_Z + 1200, 32 }
        };
        for (int[] box : boxes) {
            for (int z = box[2]; z <= box[3]; z += box[4]) {
                for (int x = box[0]; x <= box[1]; x += box[4]) {
                    TerrainEngine.Column col = terrain.sample(x, z);
                    if (!NaturalTransitions.isBirchValleyEligible(col)) continue;
                    double f = NaturalTransitions.birchIslandDensityFactor(CONTROL_SEED, x, z, col);
                    double s = NaturalTransitions.birchIslandMaturityShift(CONTROL_SEED, x, z, col);
                    eligibleCells++;
                    realDensitySum += f;
                    if (f < 0.45) realGapCells++;
                    if (s < -0.10) realYoungCells++;
                    if (s > 0.10) realOldCells++;
                }
            }
            if (eligibleCells >= 80) break;
        }
        assertTrue(eligibleCells >= 40, "Expected real birch valley columns around A10, got " + eligibleCells);
        double realAvg = realDensitySum / eligibleCells;
        assertTrue(realAvg >= 0.85 && realAvg <= 1.15, "Real A10 birch valley avg density out of [0.85, 1.15]: " + realAvg);
        assertTrue(realGapCells > 0 && realYoungCells > 0 && realOldCells > 0,
            "Real A10 birch valley must exhibit gap (" + realGapCells + "), young (" + realYoungCells + "), and old (" + realOldCells + ") zones");

        // Verify bit-exact parallel determinism.
        double[] seq = IntStream.range(0, 256)
            .mapToDouble(i -> {
                int x = A10_X + (i & 15) * 11;
                int z = A10_Z + (i >>> 4) * 11;
                return NaturalTransitions.birchIslandSignal(CONTROL_SEED, x, z) * 3.0
                    + NaturalTransitions.birchIslandDensityFactor(CONTROL_SEED, x, z, birchFlat) * 7.0
                    + NaturalTransitions.birchIslandMaturityShift(CONTROL_SEED, x, z, birchFlat) * 11.0;
            }).toArray();
        double[] par = IntStream.range(0, 256).parallel()
            .mapToDouble(i -> {
                int x = A10_X + (i & 15) * 11;
                int z = A10_Z + (i >>> 4) * 11;
                return NaturalTransitions.birchIslandSignal(CONTROL_SEED, x, z) * 3.0
                    + NaturalTransitions.birchIslandDensityFactor(CONTROL_SEED, x, z, birchFlat) * 7.0
                    + NaturalTransitions.birchIslandMaturityShift(CONTROL_SEED, x, z, birchFlat) * 11.0;
            }).toArray();
        assertArrayEquals(seq, par, 0.0, "V11 birch island helpers must be bit-identical under parallel evaluation");
    }

    @Test
    void waterWindTracesOffPreservesExistingBehaviorBitExact() throws Exception {
        assertFalse(TerrainSettings.defaults().waterWindTracesEnabled());
        TerrainSettings presetOn = overworldSettings();
        assertTrue(presetOn.waterWindTracesEnabled());
        TerrainSettings presetOff = presetOn.withOption(WorldOption.WATER_WIND_TRACES, 0);
        assertFalse(presetOff.waterWindTracesEnabled());
        assertTrue(presetOff.withOption(WorldOption.WATER_WIND_TRACES, 1).waterWindTracesEnabled());

        // 6-arg EdgeCrown.rotation must match 9-arg delegation when headland < 0.25 or wind is zero.
        for (int variant = 0; variant < 8; variant++) {
            Voxel[] shape = TreeShapes.create(Wood.POPLAR, Site.TEMPERATE, Size.MEDIUM, "dappled_forest".hashCode(), variant);
            Plant legacy3 = new Plant(Wood.POPLAR, variant % 3, shape);
            Plant legacy6 = new Plant(Wood.POPLAR, variant % 3, shape, 0.85, 0.005, -0.003);
            Plant zeroHeadland = new Plant(Wood.POPLAR, variant % 3, shape, 0.85, 0.005, -0.003, 0.0, 1.0, 0.0);
            for (int i = 0; i < 64; i++) {
                long random = TreeShapes.mix(variant * 67L + i);
                int original = (int) (random >>> 62);
                int expected6 = EdgeCrown.rotation(shape, original, random, 0.85, 0.005, -0.003);
                assertEquals(original, legacy3.rotation(random));
                assertEquals(expected6, legacy6.rotation(random));
                assertEquals(expected6, zeroHeadland.rotation(random));
                assertEquals(expected6, EdgeCrown.rotation(shape, original, random, 0.85, 0.005, -0.003, 0.20, 1.0, 0.0));
                assertEquals(expected6, EdgeCrown.rotation(shape, original, random, 0.85, 0.005, -0.003, 0.80, 0.0, 0.0));
            }
        }

        // Legacy NaturalTransitions contracts remain exact.
        var flatForest = column(BiomeKind.FOREST, 96, TerrainEngine.NO_WATER, 0.06, false, false);
        assertEquals(0.0, NaturalTransitions.meadowGlade(CONTROL_SEED, A02_X, A02_Z, flatForest, 0.0), 0.0);
        assertEquals(0.0, NaturalTransitions.gladeRim(0.0), 0.0);
        assertEquals(0.0, NaturalTransitions.gladeRim(0.80), 0.0);
        assertTrue(NaturalTransitions.gladeRim(0.28) > 0.90);
        assertTrue(NaturalTransitions.preferWindSweptShrub(0.40));
        assertFalse(NaturalTransitions.preferWindSweptShrub(0.20));
    }
}
