package dev.stratafront.world;

import dev.stratafront.client.RegionalAtmospherePalette;
import dev.stratafront.terrain.BiomeKind;
import dev.stratafront.terrain.NaturalWonders;
import dev.stratafront.terrain.TerrainEngine;
import dev.stratafront.terrain.TerrainSettings;
import dev.stratafront.terrain.WorldBounds;
import dev.stratafront.terrain.WorldOption;
import dev.stratafront.terrain.YellowstoneGeothermal;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * End-to-end verification suite for StrataFront 1.3.0 (v4 generator):
 * Natural Wonders, Yellowstone Geothermal Basin, Glacial Ocean 2.0, Glaciers 2.0,
 * Geologic Ore Belts, SF13 short share codes, and Tree/Root upgrades.
 */
final class Strata130V4SuiteTest {

    @BeforeAll
    static void bootstrapMinecraft() throws Exception {
        synchronized (Bootstrap.class) {
            if (!Boolean.getBoolean("stratafront.test.bootstrapped")) {
                SharedConstants.tryDetectVersion();
                Bootstrap.bootStrap();
                unfreezeForTest(net.minecraft.core.registries.BuiltInRegistries.BLOCK, true);
                unfreezeForTest(net.minecraft.core.registries.BuiltInRegistries.ITEM, true);
                unfreezeForTest(net.minecraft.core.registries.BuiltInRegistries.CREATIVE_MODE_TAB, false);
                dev.stratafront.wetland.WetlandBlocks.initialize();
                dev.stratafront.clutter.ClutterBlocks.initialize();
                StrataOreBlocks.initialize();
                StrataSpecialBlocks.initialize();
                dev.stratafront.trees.WoodParts.initialize();
                RegionalPlants.initialize();
                System.setProperty("stratafront.test.bootstrapped", "true");
            }
        }
    }

    private static void unfreezeForTest(Object registry, boolean intrusive) throws Exception {
        Class<?> cls = registry.getClass();
        while (cls != null && cls != Object.class) {
            for (java.lang.reflect.Field f : cls.getDeclaredFields()) {
                if (f.getType() == boolean.class && f.getName().toLowerCase(java.util.Locale.ROOT).contains("frozen")) {
                    f.setAccessible(true);
                    f.setBoolean(registry, false);
                } else if (intrusive && java.util.Map.class.isAssignableFrom(f.getType())
                    && f.getName().toLowerCase(java.util.Locale.ROOT).contains("intrusive")) {
                    f.setAccessible(true);
                    if (f.get(registry) == null) {
                        f.set(registry, new java.util.IdentityHashMap<>());
                    }
                }
            }
            cls = cls.getSuperclass();
        }
    }

    private static TerrainSettings v4OverworldSettings() {
        return TerrainSettings.defaults()
            .withOption(WorldOption.FJORD_FREQUENCY, 0.65)
            .withOption(WorldOption.VOLCANO_FREQUENCY, 0.75)
            .withOption(WorldOption.REGIONAL_IDENTITY, 1.0)
            .withOption(WorldOption.OCEAN_REWORK, 1.0)
            .withOption(WorldOption.RIVER_REWORK, 1.0);
    }

    @Test
    void naturalWondersLocateGeometryWatertightnessAndMaterials() {
        TerrainSettings settings = v4OverworldSettings();
        assertTrue(settings.isV4OrLater(), "Default settings must be v4+");
        long seed = 5145329789208801956L;
        TerrainEngine engine = new TerrainEngine(seed, settings, new WorldBounds(-64, 1728, 63));

        for (NaturalWonders.Kind kind : NaturalWonders.Kind.values()) {
            int[] hit = engine.nearestWonder(kind, 0, 0, 3);
            assertNotNull(hit, "Must locate wonder " + kind + " within 3 cells");
            int wx = hit[0];
            int wy = hit[1];
            int wz = hit[2];
            System.out.printf("[Strata130V4] Seed %d wonder %-14s -> /tp @s %d %d %d%n", seed, kind.key(), wx, wy + 12, wz);

            if (kind == NaturalWonders.Kind.CENOTE) {
                int oculusWet = 0;
                int overhangCols = 0;
                for (int dz = -40; dz <= 40; dz += 2) {
                    for (int dx = -40; dx <= 40; dx += 2) {
                        NaturalWonders.Sample s = engine.wonderAt(wx + dx, wz + dz);
                        if (s.kind() != NaturalWonders.Kind.CENOTE) continue;
                        assertTrue(s.suppressCaves(), "Cenote must suppress caves inside radius");
                        if (s.hasOverhang()) {
                            overhangCols++;
                            ColumnBlocks cb = ColumnBlocks.sampleExact(engine, seed, wx + dx, wz + dz, List.of(), null, true);
                            assertTrue(cb.top() >= s.overhangTopY(), "ColumnBlocks.top() must include 3D cenote overhang");
                        } else if (s.waterY() != TerrainEngine.NO_WATER) {
                            oculusWet++;
                        }
                    }
                }
                assertTrue(oculusWet > 20, "Cenote must have open sunlit oculus water columns, got " + oculusWet);
                assertTrue(overhangCols > 20, "Cenote must have 3D overhanging roof columns, got " + overhangCols);
            } else if (kind == NaturalWonders.Kind.TRAVERTINE) {
                int travertineBlocks = 0;
                int poolCols = 0;
                int leaks = 0;
                for (int dz = -55; dz <= 55; dz += 1) {
                    for (int dx = -55; dx <= 55; dx += 1) {
                        int x = wx + dx;
                        int z = wz + dz;
                        NaturalWonders.Sample s = engine.wonderAt(x, z);
                        if (s.kind() != NaturalWonders.Kind.TRAVERTINE) continue;
                        TerrainEngine.Column col = engine.sample(x, z);
                        ColumnBlocks.SurfaceLayer layer = ColumnBlocks.computeSurfaceLayer(engine, seed, col, x, z);
                        if (StrataSpecialBlocks.isTravertine(layer.surface()) || StrataSpecialBlocks.isTravertine(layer.subsoil())) {
                            travertineBlocks++;
                        }
                        if (s.waterY() != TerrainEngine.NO_WATER && col.waterLevel() > col.height()) {
                            poolCols++;
                            int wl = col.waterLevel();
                            // Verify every water pixel is watertight against all 4 cardinal neighbors
                            int[][] dirs = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
                            for (int[] d : dirs) {
                                TerrainEngine.Column nb = engine.sample(x + d[0], z + d[1]);
                                boolean sameWater = nb.waterLevel() >= wl && nb.waterLevel() != TerrainEngine.NO_WATER;
                                boolean solidRim = nb.height() >= wl;
                                if (!sameWater && !solidRim) {
                                    leaks++;
                                }
                            }
                        }
                    }
                }
                assertTrue(travertineBlocks > 100, "Travertine wonder must use layered_travertine block, got " + travertineBlocks);
                assertTrue(poolCols > 40, "Travertine wonder must have enclosed thermal pools, got " + poolCols);
                assertEquals(0, leaks, "Travertine thermal terrace pools must be 100% watertight");
            } else if (kind == NaturalWonders.Kind.SALT_FLAT) {
                int mirrorCols = 0;
                int ridgeCols = 0;
                for (int dz = -110; dz <= 110; dz += 3) {
                    for (int dx = -110; dx <= 110; dx += 3) {
                        int x = wx + dx;
                        int z = wz + dz;
                        NaturalWonders.Sample s = engine.wonderAt(x, z);
                        if (s.kind() != NaturalWonders.Kind.SALT_FLAT) continue;
                        TerrainEngine.Column col = engine.sample(x, z);
                        if (s.materialCode() == NaturalWonders.MAT_SALT_FLOOR && col.waterLevel() == col.height() + 1) {
                            mirrorCols++;
                        } else if (s.materialCode() == NaturalWonders.MAT_SALT_RIDGE) {
                            ridgeCols++;
                        }
                    }
                }
                assertTrue(mirrorCols > 50, "Salt flat must have thin 1-block reflective mirror water film, got " + mirrorCols);
                assertTrue(ridgeCols > 15, "Salt flat must have hexagonal salt crust ridges, got " + ridgeCols);
            } else if (kind == NaturalWonders.Kind.BASALT_COLUMNS) {
                int basaltCols = 0;
                for (int dz = -55; dz <= 55; dz += 3) {
                    for (int dx = -55; dx <= 55; dx += 3) {
                        int x = wx + dx;
                        int z = wz + dz;
                        NaturalWonders.Sample s = engine.wonderAt(x, z);
                        if (s.kind() != NaturalWonders.Kind.BASALT_COLUMNS) continue;
                        TerrainEngine.Column col = engine.sample(x, z);
                        BlockState surf = ColumnBlocks.computeSurfaceLayer(engine, seed, col, x, z).surface();
                        if (surf.is(Blocks.BASALT) || surf.is(Blocks.SMOOTH_BASALT)
                            || surf.is(Blocks.POLISHED_BASALT) || surf.is(Blocks.BLACKSTONE)
                            || surf.is(Blocks.POLISHED_BLACKSTONE)) {
                            basaltCols++;
                        }
                    }
                }
                assertTrue(basaltCols > 40, "Basalt columns wonder must emit hexagonal basalt/blackstone columns, got " + basaltCols);
            }
        }
    }

    @Test
    void yellowstoneGeothermalBasinGeneratesHotSpringsAndGeysers() {
        TerrainSettings settings = v4OverworldSettings();
        long seed = 5145329789208801956L;
        TerrainEngine engine = new TerrainEngine(seed, settings, new WorldBounds(-64, 1728, 63));

        int foundX = Integer.MIN_VALUE;
        int foundZ = Integer.MIN_VALUE;
        // Fast search: find a genuine open Yellowstone geothermal basin (prefer gentle upland slope < 0.20)
        TerrainEngine.setHorizonFastMode(true);
        try {
            outer:
            for (int r = 2; r <= 64; r++) {
                for (int k = 0; k < 16; k++) {
                    double ang = k * (Math.PI * 2.0 / 16.0);
                    int x = (int) Math.round(Math.cos(ang) * r * 128);
                    int z = (int) Math.round(Math.sin(ang) * r * 128);
                    TerrainEngine.Column c = engine.sample(x, z);
                    if (c.biome() == BiomeKind.YELLOWSTONE_BASIN && c.slope() < 0.20) {
                        foundX = x;
                        foundZ = z;
                        break outer;
                    }
                }
            }
            if (foundX == Integer.MIN_VALUE) {
                int[] vol = engine.nearestVolcano(0, 0, 2);
                if (vol != null) {
                    volSearch:
                    for (int r = 320; r <= 1400; r += 80) {
                        for (int k = 0; k < 16; k++) {
                            double ang = k * (Math.PI * 2.0 / 16.0);
                            int x = vol[0] + (int) Math.round(Math.cos(ang) * r);
                            int z = vol[2] + (int) Math.round(Math.sin(ang) * r);
                            if (engine.sample(x, z).biome() == BiomeKind.YELLOWSTONE_BASIN) {
                                foundX = x;
                                foundZ = z;
                                break volSearch;
                            }
                        }
                    }
                }
            }
        } finally {
            TerrainEngine.setHorizonFastMode(false);
        }
        assertNotEquals(Integer.MIN_VALUE, foundX, "Must find YELLOWSTONE_BASIN biome in v4 world");
        System.out.printf("[Strata130V4] Seed %d YELLOWSTONE_BASIN -> /tp @s %d %d %d%n",
            seed, foundX, engine.sample(foundX, foundZ).height() + 18, foundZ);

        int springs = 0;
        int geysers = 0;
        int travertine = 0;
        int springX = Integer.MIN_VALUE, springY = 0, springZ = 0;
        int geyserX = Integer.MIN_VALUE, geyserY = 0, geyserZ = 0;
        for (int dz = -260; dz <= 260; dz += 4) {
            for (int dx = -260; dx <= 260; dx += 4) {
                int x = foundX + dx;
                int z = foundZ + dz;
                TerrainEngine.Column col = engine.sample(x, z);
                if (col.biome() != BiomeKind.YELLOWSTONE_BASIN) continue;
                YellowstoneGeothermal.Sample ys = engine.yellowstoneAt(x, z);
                if (ys.materialCode() == YellowstoneGeothermal.MAT_POOL_DEEP
                    || ys.materialCode() == YellowstoneGeothermal.MAT_POOL_YELLOW) {
                    springs++;
                    if (springX == Integer.MIN_VALUE) {
                        springX = x; springY = Math.max(col.height(), col.waterLevel()) + 12; springZ = z;
                    }
                } else if (ys.materialCode() == YellowstoneGeothermal.MAT_GEYSER_CONE
                    || ys.materialCode() == YellowstoneGeothermal.MAT_GEYSER_VENT) {
                    geysers++;
                    if (geyserX == Integer.MIN_VALUE) {
                        geyserX = x; geyserY = col.height() + 12; geyserZ = z;
                    }
                }
                BlockState surf = ColumnBlocks.computeSurfaceLayer(engine, seed, col, x, z).surface();
                if (StrataSpecialBlocks.isTravertine(surf)) {
                    travertine++;
                }
            }
        }
        System.out.printf("[Strata130V4] Yellowstone audit: springs=%d (%d,%d,%d), geysers=%d (%d,%d,%d), travertine=%d%n",
            springs, springX, springY, springZ, geysers, geyserX, geyserY, geyserZ, travertine);
        assertTrue(springs > 0 || geysers > 0, "Yellowstone basin should generate hot springs or geyser cones");
        assertTrue(travertine > 0, "Yellowstone basin should feature layered_travertine sinter");
    }

    @Test
    void glacialOcean20PushesIceOffshoreAndFormsProgressiveAngularFloes() {
        TerrainSettings settings = v4OverworldSettings().withOption(WorldOption.TEMPERATURE_MODE, 0);
        // Cold bias so frozen oceans appear right around spawn continent for fast deterministic testing
        TerrainSettings cold = new TerrainSettings(
            -0.65, settings.humidity(), settings.erosion(), settings.scale(), settings.mountains(),
            settings.biomeRules(), settings.landscape(), settings.fieldShrubDensity(), settings.natural(),
            settings.options(), settings.waterfalls(), settings.caves(), settings.algorithmVersion()
        );
        long seed = 42L;
        TerrainEngine engine = new TerrainEngine(seed, cold, new WorldBounds(-64, 1728, 63));

        int nearshoreFrozenViolations = 0;
        int nearshoreChecked = 0;
        int outerFloes = 0;
        int deepTabularFreeboard = 0;
        int sampleIceX = Integer.MIN_VALUE;
        int sampleIceZ = Integer.MIN_VALUE;
        TerrainEngine.setHorizonFastMode(true);
        try {
            for (int z = -14000; z <= 14000; z += 180) {
                for (int x = -14000; x <= 14000; x += 180) {
                    TerrainEngine.Column c = engine.sample(x, z);
                    if (!c.seaWater() || c.biome() != BiomeKind.FROZEN_OCEAN) continue;
                    double offshore = -engine.inlandAt(x, z);
                    RegionalIce.FloeSample floe = RegionalIce.sampleFloe(engine, seed, x, z, c);
                    if (offshore < 0.035 && engine.glacialFjordBrashAt(x, z) < 0.14) {
                        nearshoreChecked++;
                        if (floe.frozen()) {
                            nearshoreFrozenViolations++;
                        }
                    } else if (offshore >= 0.06 && offshore < 0.14 && floe.frozen()) {
                        outerFloes++;
                        if (sampleIceX == Integer.MIN_VALUE) {
                            sampleIceX = x;
                            sampleIceZ = z;
                        }
                    } else if (offshore >= 0.20 && floe.frozen() && floe.freeboard() > 0 && floe.keelDepth() > 0) {
                        deepTabularFreeboard++;
                    }
                }
            }
        } finally {
            TerrainEngine.setHorizonFastMode(false);
        }
        System.out.printf(
            "[Strata130V4] Glacial Ocean 2.0: nearshoreChecked=%d, nearshoreViolations=%d, outerTriFloes=%d, deepTabular=%d, sample=(%d,%d)%n",
            nearshoreChecked, nearshoreFrozenViolations, outerFloes, deepTabularFreeboard, sampleIceX, sampleIceZ
        );
        assertEquals(0, nearshoreFrozenViolations, "Glacial Ocean 2.0 must never ram pack ice right onto beaches/coasts");
        assertTrue(outerFloes > 0, "Marginal zone must generate small triangular floes");
        assertTrue(deepTabularFreeboard > 0, "Deep offshore must generate raised tabular pack-ice plates with keel & freeboard");

        // Verify glacial water tint shifts cleanly toward turquoise (#44CBD2)
        int baseWater = 0x3F76E4;
        int tinted = RegionalAtmospherePalette.tintGlacialWater(baseWater, 0.75);
        int gBefore = (baseWater >>> 8) & 0xFF;
        int gAfter = (tinted >>> 8) & 0xFF;
        assertTrue(gAfter > gBefore + 40, "Glacial water tint must shift water strongly toward turquoise");
    }

    @Test
    void geologicOresAndVolcanicUniformDeepslateBypassWorkInV4() {
        TerrainSettings settings = v4OverworldSettings();
        long seed = 5145329789208801956L;
        TerrainEngine engine = new TerrainEngine(seed, settings, new WorldBounds(-64, 1728, 63));
        int[] vol = engine.nearestVolcano(0, 0, 3);
        assertNotNull(vol, "Need a volcano to test volcanogenic Cu/Fe veins");

        int volcanoColsTested = 0;
        int uniformBypassed = 0;
        int volcanicOres = 0;
        for (int dz = -180; dz <= 180; dz += 16) {
            for (int dx = -180; dx <= 180; dx += 16) {
                int x = vol[0] + dx;
                int z = vol[2] + dz;
                if (engine.volcanoInfluenceAt(x, z) <= 0.25) continue;
                volcanoColsTested++;
                ColumnBlocks cb = ColumnBlocks.sampleExact(engine, seed, x, z, List.of(), null, true);
                if (!cb.uniformDeepslate(-48)) {
                    uniformBypassed++;
                }
                int maxY = Math.min(cb.terrainColumn().height() - 4, 240);
                for (int y = -32; y <= maxY; y += 3) {
                    BlockState st = cb.at(y);
                    if (StrataOreBlocks.classifyVanillaOre(st) != null || StrataOreBlocks.hostOf(st) != null) {
                        volcanicOres++;
                    }
                }
            }
        }
        System.out.printf("[Strata130V4] Volcanic ores: cols=%d, uniformDeepslateBypassed=%d, oresFound=%d%n",
            volcanoColsTested, uniformBypassed, volcanicOres);
        assertTrue(volcanoColsTested > 10, "Should test volcanic edifice columns");
        assertEquals(volcanoColsTested, uniformBypassed, "uniformDeepslate must return false under volcanic Cu/Fe zones");
        assertTrue(volcanicOres > 0, "Volcanic edifice must contain volcanogenic Cu/Fe veins");
    }

    @Test
    void naturalWonderColumnsNeverThrowNpePreserveBedrockAndJoinCenoteRimCleanly() {
        TerrainSettings settings = v4OverworldSettings();
        long seed = 5145329789208801956L;
        TerrainEngine engine = new TerrainEngine(seed, settings, new WorldBounds(-64, 1728, 63));
        int[][] dirs = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};

        for (NaturalWonders.Kind kind : NaturalWonders.Kind.values()) {
            int[] loc = engine.nearestWonder(kind, 0, 0, 3);
            assertNotNull(loc, "Must locate wonder " + kind);
            int wx = loc[0], wz = loc[2];

            int checked = 0;
            int detachedRoofSlits = 0;
            int step = kind == NaturalWonders.Kind.CENOTE ? 1 : 4;
            int rad = kind == NaturalWonders.Kind.CENOTE ? 46 : 48;
            for (int dz = -rad; dz <= rad; dz += step) {
                for (int dx = -rad; dx <= rad; dx += step) {
                    int x = wx + dx;
                    int z = wz + dz;
                    NaturalWonders.Sample w = engine.wonderAt(x, z);
                    if (w.kind() != kind) continue;
                    checked++;

                    // Verify ColumnBlocks + uniformDeepslate + caveAir + caveAirOnly NEVER NPE and ALWAYS emit Y=-64 bedrock!
                    ColumnBlocks cb = ColumnBlocks.sampleExact(engine, seed, x, z, List.of(), null, true);
                    assertNotNull(cb.tectonic(), "Natural Wonder column must never have null tectonic column (" + kind + ")");
                    cb.uniformDeepslate(-48);
                    assertTrue(cb.caveAir(-64).isEmpty(), "Wonder column with suppressCaves must have empty caveAir");
                    assertTrue(ColumnBlocks.caveAirOnly(engine, seed, x, z, List.of(), null, -64).isEmpty(),
                        "caveAirOnly must also suppress caves inside Natural Wonders");
                    assertTrue(cb.at(-64).is(Blocks.BEDROCK),
                        "Natural Wonder column MUST preserve bedrock floor at Y=-64 (" + kind + " at " + x + "," + z + ")");

                    // Verify Cenote overhanging roof connects seamlessly to outer hillside with ZERO floating detached slits
                    if (kind == NaturalWonders.Kind.CENOTE && w.hasOverhang()) {
                        for (int[] d : dirs) {
                            NaturalWonders.Sample nb = engine.wonderAt(x + d[0], z + d[1]);
                            if (!nb.hasOverhang() && nb.waterY() == TerrainEngine.NO_WATER) {
                                TerrainEngine.Column nbCol = engine.sample(x + d[0], z + d[1]);
                                if (nbCol.height() < w.overhangBottomY()) {
                                    detachedRoofSlits++;
                                }
                            }
                        }
                    }
                }
            }
            assertTrue(checked > 25, "Must check wonder columns for " + kind + ", got " + checked);
            assertEquals(0, detachedRoofSlits, "Cenote overhang must never form a detached floating roof slit on slopes");
        }
    }

    @Test
    void yellowstoneHotSpringsAre100PercentWatertight() {
        TerrainSettings settings = v4OverworldSettings();
        long seed = 5145329789208801956L;
        TerrainEngine engine = new TerrainEngine(seed, settings, new WorldBounds(-64, 1728, 63));

        int foundX = Integer.MIN_VALUE;
        int foundZ = Integer.MIN_VALUE;
        TerrainEngine.setHorizonFastMode(true);
        try {
            outer:
            for (int r = 2; r <= 64; r++) {
                for (int k = 0; k < 16; k++) {
                    double ang = k * (Math.PI * 2.0 / 16.0);
                    int x = (int) Math.round(Math.cos(ang) * r * 128);
                    int z = (int) Math.round(Math.sin(ang) * r * 128);
                    TerrainEngine.Column c = engine.sample(x, z);
                    if (c.biome() == BiomeKind.YELLOWSTONE_BASIN && c.slope() < 0.20) {
                        foundX = x;
                        foundZ = z;
                        break outer;
                    }
                }
            }
        } finally {
            TerrainEngine.setHorizonFastMode(false);
        }
        assertNotEquals(Integer.MIN_VALUE, foundX, "Need Yellowstone basin");

        int[][] dirs = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
        int wetCols = 0;
        int leaks = 0;
        for (int dz = -240; dz <= 240; dz += 2) {
            for (int dx = -240; dx <= 240; dx += 2) {
                int x = foundX + dx;
                int z = foundZ + dz;
                YellowstoneGeothermal.Sample ys = engine.yellowstoneAt(x, z);
                if (!ys.present() || ys.waterY() == TerrainEngine.NO_WATER) continue;
                TerrainEngine.Column col = engine.sample(x, z);
                if (col.waterLevel() <= col.height()) continue;
                wetCols++;
                int wl = col.waterLevel();
                for (int[] d : dirs) {
                    TerrainEngine.Column nb = engine.sample(x + d[0], z + d[1]);
                    boolean sameWater = nb.waterLevel() >= wl && nb.waterLevel() != TerrainEngine.NO_WATER;
                    boolean solidRim = nb.height() >= wl;
                    if (!sameWater && !solidRim) {
                        leaks++;
                    }
                }
            }
        }
        System.out.printf("[Strata130V4] Yellowstone watertight check: wetCols=%d, leaks=%d%n", wetCols, leaks);
        assertEquals(0, leaks, "Yellowstone hot springs must be 100% watertight with zero rim leaks");
    }

    @Test
    void thirdPassAuditRegressionsAreFixed() {
        TerrainSettings settings = v4OverworldSettings();
        long seed = 5145329789208801956L;
        TerrainEngine engine = new TerrainEngine(seed, settings, new WorldBounds(-64, 1728, 63));
        int[][] dirs = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};

        // 1. Cenote must have ZERO dry air trench columns below its water level around the pool perimeter
        int[] cenote = engine.nearestWonder(NaturalWonders.Kind.CENOTE, 0, 0, 3);
        assertNotNull(cenote, "Need Cenote");
        int cenoteWaterY = Integer.MIN_VALUE;
        for (int dz = -10; dz <= 10 && cenoteWaterY == Integer.MIN_VALUE; dz++) {
            for (int dx = -10; dx <= 10; dx++) {
                NaturalWonders.Sample s = engine.wonderAt(cenote[0] + dx, cenote[2] + dz);
                if (s.kind() == NaturalWonders.Kind.CENOTE && s.waterY() != TerrainEngine.NO_WATER) {
                    cenoteWaterY = s.waterY();
                    break;
                }
            }
        }
        assertTrue(cenoteWaterY > 0, "Cenote must have valid waterY");
        int dryTrenches = 0;
        for (int dz = -44; dz <= 44; dz++) {
            for (int dx = -44; dx <= 44; dx++) {
                int x = cenote[0] + dx;
                int z = cenote[2] + dz;
                NaturalWonders.Sample s = engine.wonderAt(x, z);
                if (s.kind() == NaturalWonders.Kind.CENOTE && s.waterY() == TerrainEngine.NO_WATER) {
                    TerrainEngine.Column col = engine.sample(x, z);
                    if (col.height() < cenoteWaterY) {
                        dryTrenches++;
                    }
                }
            }
        }
        assertEquals(0, dryTrenches, "Cenote must never leave a dry air trench below pool waterY around its perimeter");

        // 2. Travertine terrace perimeter must fit real hillside smoothly (no 15-50b upslope craters or sheer rim cliffs)
        int[] trav = engine.nearestWonder(NaturalWonders.Kind.TRAVERTINE, 0, 0, 3);
        assertNotNull(trav, "Need Travertine");
        int maxRimStep = 0;
        for (int dz = -60; dz <= 60; dz += 2) {
            for (int dx = -60; dx <= 60; dx += 2) {
                int x = trav[0] + dx;
                int z = trav[2] + dz;
                NaturalWonders.Sample s = engine.wonderAt(x, z);
                if (s.kind() != NaturalWonders.Kind.TRAVERTINE) continue;
                int h = engine.sample(x, z).height();
                for (int[] d : dirs) {
                    int nh = engine.sample(x + d[0], z + d[1]).height();
                    maxRimStep = Math.max(maxRimStep, Math.abs(h - nh));
                }
            }
        }
        System.out.printf("[Strata130V4] 3rd-pass checks: cenoteDryTrenches=%d, travertineMaxAdjacentStep=%d%n",
            dryTrenches, maxRimStep);
        assertTrue(maxRimStep <= 10, "Travertine terrace must blend smoothly without sheer upslope/downslope cliffs, got maxStep=" + maxRimStep);

        // 3. Glacial Ocean 2.0 normalized triangular floes must reach PACKED_ICE & keelDepth > 0 in mid-pack
        TerrainSettings coldBase = v4OverworldSettings().withOption(WorldOption.TEMPERATURE_MODE, 0);
        TerrainSettings cold = new TerrainSettings(
            -0.65, coldBase.humidity(), coldBase.erosion(), coldBase.scale(), coldBase.mountains(),
            coldBase.biomeRules(), coldBase.landscape(), coldBase.fieldShrubDensity(), coldBase.natural(),
            coldBase.options(), coldBase.waterfalls(), coldBase.caves(), coldBase.algorithmVersion()
        );
        TerrainEngine coldEngine = new TerrainEngine(42L, cold, new WorldBounds(-64, 1728, 63));
        int midPackedTri = 0;
        int midKeelTri = 0;
        TerrainEngine.setHorizonFastMode(true);
        try {
            for (int z = -14000; z <= 14000; z += 140) {
                for (int x = -14000; x <= 14000; x += 140) {
                    TerrainEngine.Column c = coldEngine.sample(x, z);
                    if (!c.seaWater() || c.biome() != BiomeKind.FROZEN_OCEAN) continue;
                    double offshore = -coldEngine.inlandAt(x, z);
                    if (offshore < 0.09 || offshore > 0.17) continue;
                    RegionalIce.FloeSample floe = RegionalIce.sampleFloe(coldEngine, 42L, x, z, c);
                    if (floe.frozen()) {
                        if (floe.surfaceBlock().is(Blocks.PACKED_ICE)) midPackedTri++;
                        if (floe.keelDepth() > 0) midKeelTri++;
                    }
                }
            }
        } finally {
            TerrainEngine.setHorizonFastMode(false);
        }
        System.out.printf("[Strata130V4] Mid-pack triangular floe cores: packedIce=%d, keel=%d%n", midPackedTri, midKeelTri);
        assertTrue(midPackedTri > 0, "Normalized triangularFloeEdge must produce PACKED_ICE cores in mid-pack");
        assertTrue(midKeelTri > 0, "Normalized triangularFloeEdge must produce keelDepth > 0 in mid-pack");

        // 4. Glaciers 2.0 GlacialValley must be active on v4 profiled landmasses (Pangaea ISLAND_PROFILE=5), not dead code!
        TerrainSettings pangaeaV4 = v4OverworldSettings()
            .withOption(WorldOption.ISLAND_PROFILE, 5.0)
            .withOption(WorldOption.FJORD_FREQUENCY, 1.0);
        TerrainEngine pangaeaEngine = new TerrainEngine(5145329789208801956L, pangaeaV4, new WorldBounds(-64, 1728, 63));
        int[] fjord = pangaeaEngine.nearestGlacialValley(0, 0, 4);
        assertNotNull(fjord, "GlacialValley must be active on v4 default profiled (Pangaea) preset");
        System.out.printf("[Strata130V4] Profiled v4 Pangaea GlacialValley active -> /tp @s %d %d %d%n", fjord[0], fjord[1], fjord[2]);

        // 5. 4th-pass checks: Salt Flat rim smoothness & zero ores leaking inside Basalt Columns / Travertine walls
        int[] saltFlat = engine.nearestWonder(NaturalWonders.Kind.SALT_FLAT, 0, 0, 3);
        assertNotNull(saltFlat, "Need Salt Flat");
        int maxSaltRimStep = 0;
        for (int dz = -135; dz <= 135; dz += 2) {
            for (int dx = -135; dx <= 135; dx += 2) {
                int x = saltFlat[0] + dx;
                int z = saltFlat[2] + dz;
                NaturalWonders.Sample s = engine.wonderAt(x, z);
                if (s.kind() != NaturalWonders.Kind.SALT_FLAT) continue;
                int h = engine.sample(x, z).height();
                for (int[] d : dirs) {
                    int nh = engine.sample(x + d[0], z + d[1]).height();
                    maxSaltRimStep = Math.max(maxSaltRimStep, Math.abs(h - nh));
                }
            }
        }
        int wonderOreLeaks = 0;
        for (NaturalWonders.Kind k : new NaturalWonders.Kind[]{NaturalWonders.Kind.TRAVERTINE, NaturalWonders.Kind.BASALT_COLUMNS}) {
            int[] loc = engine.nearestWonder(k, 0, 0, 3);
            assertNotNull(loc);
            for (int dz = -36; dz <= 36; dz += 6) {
                for (int dx = -36; dx <= 36; dx += 6) {
                    int x = loc[0] + dx, z = loc[2] + dz;
                    NaturalWonders.Sample w = engine.wonderAt(x, z);
                    if (w.kind() != k || w.materialCode() == NaturalWonders.MAT_NONE) continue;
                    ColumnBlocks cb = ColumnBlocks.sampleExact(engine, seed, x, z, List.of(), null, true);
                    assertFalse(cb.hasCaveCarving(), "Wonder column must report hasCaveCarving() == false");
                    int topH = cb.terrainColumn().height();
                    for (int y = Math.max(-32, topH - 24); y <= topH - 1; y += 2) {
                        BlockState st = cb.at(y);
                        if (StrataOreBlocks.classifyVanillaOre(st) != null || StrataOreBlocks.hostOf(st) != null) {
                            wonderOreLeaks++;
                        }
                    }
                }
            }
        }
        System.out.printf("[Strata130V4] 4th-pass checks: saltFlatMaxRimStep=%d, wonderOreLeaks=%d%n",
            maxSaltRimStep, wonderOreLeaks);
        assertTrue(maxSaltRimStep <= 6, "Salt flat rim must blend smoothly without cliff steps, got maxStep=" + maxSaltRimStep);
        assertEquals(0, wonderOreLeaks, "No ores may leak inside exposed Natural Wonder basalt/travertine walls");
    }
}
