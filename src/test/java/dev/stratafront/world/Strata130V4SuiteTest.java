package dev.stratafront.world;

import dev.stratafront.client.RegionalAtmospherePalette;
import dev.stratafront.terrain.BiomeKind;
import dev.stratafront.terrain.NaturalWonders;
import dev.stratafront.terrain.SaltDesertLakes;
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

import java.nio.file.Files;
import java.nio.file.Path;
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

    private static final long PRIMARY_SEED = 5145329789208801956L;
    private static TerrainEngine sharedV4Engine;

    private static TerrainEngine sharedV4Engine() {
        if (sharedV4Engine == null) {
            sharedV4Engine = new TerrainEngine(PRIMARY_SEED, v4OverworldSettings(), new WorldBounds(-64, 1728, 63));
        }
        return sharedV4Engine;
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
        long seed = PRIMARY_SEED;
        TerrainEngine engine = sharedV4Engine();

        for (NaturalWonders.Kind kind : NaturalWonders.Kind.values()) {
            int[] hit = engine.nearestWonder(kind, 0, 0, 4);
            assertNotNull(hit, "Must locate wonder " + kind + " within 4 cells");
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
                // Verify monumental ~7x scale across full footprint, 100% watertight, smooth rim, and volcanic/salt-desert binding
                int travertineBlocks = 0;
                int poolCols = 0;
                int edgeCols = 0;
                int leaks = 0;
                int maxRimStep = 0;
                boolean boundToVolcanoOrSalt = engine.volcanoInfluenceAt(wx, wz) > 0.10
                    || engine.sample(wx, wz).biome() == BiomeKind.SALT_DESERT;
                int[][] dirs = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
                for (int dz = -210; dz <= 210; dz += 2) {
                    for (int dx = -210; dx <= 210; dx += 2) {
                        int x = wx + dx;
                        int z = wz + dz;
                        NaturalWonders.Sample s = engine.wonderAt(x, z);
                        if (s.kind() != NaturalWonders.Kind.TRAVERTINE) continue;
                        TerrainEngine.Column col = engine.sample(x, z);
                        if (col.biome() == BiomeKind.SALT_DESERT || engine.volcanoInfluenceAt(x, z) > 0.14) {
                            boundToVolcanoOrSalt = true;
                        }
                        if (s.materialCode() == NaturalWonders.MAT_TRAVERTINE_EDGE) {
                            edgeCols++;
                        }
                        ColumnBlocks.SurfaceLayer layer = ColumnBlocks.computeSurfaceLayer(engine, seed, col, x, z);
                        if (StrataSpecialBlocks.isTravertine(layer.surface()) || StrataSpecialBlocks.isTravertine(layer.subsoil())) {
                            travertineBlocks++;
                        }
                        int h = col.height();
                        for (int[] d : dirs) {
                            TerrainEngine.Column nb = engine.sample(x + d[0], z + d[1]);
                            maxRimStep = Math.max(maxRimStep, Math.abs(h - nb.height()));
                            if (s.waterY() != TerrainEngine.NO_WATER && col.waterLevel() > col.height()) {
                                int wl = col.waterLevel();
                                boolean sameWater = nb.waterLevel() >= wl && nb.waterLevel() != TerrainEngine.NO_WATER;
                                boolean solidRim = nb.height() >= wl;
                                if (!sameWater && !solidRim) {
                                    leaks++;
                                }
                            }
                        }
                        if (s.waterY() != TerrainEngine.NO_WATER && col.waterLevel() > col.height()) {
                            poolCols++;
                        }
                    }
                }
                System.out.printf("[Strata130V4] Travertine ~7x audit: travBlocks=%d, pools(step2)=%d, edge=%d, leaks=%d, maxStep=%d, bound=%s%n",
                    travertineBlocks, poolCols, edgeCols, leaks, maxRimStep, boundToVolcanoOrSalt);
                assertTrue(boundToVolcanoOrSalt, "Travertine must be bound to volcanic flank or Salt Desert");
                assertTrue(travertineBlocks > 1200, "Monumental 7x Travertine must cover large travertine footprint, got " + travertineBlocks);
                assertTrue(poolCols > 400, "Monumental 7x Travertine must have expansive enclosed thermal pools, got " + poolCols);
                assertTrue(edgeCols > 150, "Travertine must have broad blended mineral skirt, got " + edgeCols);
                assertEquals(0, leaks, "Travertine thermal terrace pools must be 100% watertight across entire footprint");
                assertTrue(maxRimStep <= 10, "Travertine perimeter must blend smoothly without sheer cliffs, got maxStep=" + maxRimStep);
            } else if (kind == NaturalWonders.Kind.SALT_FLAT) {
                // Verify ~3x organic Salar de Uyuni basin strictly inside SALT_DESERT with custom salt blocks and 0 leaks
                int mirrorCols = 0;
                int ridgeCols = 0;
                int pinkCols = 0;
                int edgeCols = 0;
                int customSaltSurface = 0;
                int leaks = 0;
                int saltDesertCenterHits = 0;
                int[][] dirs = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
                for (int dz = -400; dz <= 400; dz += 5) {
                    for (int dx = -400; dx <= 400; dx += 5) {
                        int x = wx + dx;
                        int z = wz + dz;
                        NaturalWonders.Sample s = engine.wonderAt(x, z);
                        if (s.kind() != NaturalWonders.Kind.SALT_FLAT) continue;
                        TerrainEngine.Column col = engine.sample(x, z);
                        if (col.biome() == BiomeKind.SALT_DESERT) {
                            saltDesertCenterHits++;
                        }
                        BlockState surf = ColumnBlocks.computeSurfaceLayer(engine, seed, col, x, z).surface();
                        if (StrataSpecialBlocks.isSalt(surf)) {
                            customSaltSurface++;
                        }
                        if ((s.materialCode() == NaturalWonders.MAT_SALT_FLOOR || s.materialCode() == NaturalWonders.MAT_SALT_PINK)
                            && col.waterLevel() == col.height() + 1) {
                            mirrorCols++;
                            if (s.materialCode() == NaturalWonders.MAT_SALT_PINK) pinkCols++;
                            int wl = col.waterLevel();
                            for (int[] d : dirs) {
                                TerrainEngine.Column nb = engine.sample(x + d[0], z + d[1]);
                                boolean sameWater = nb.waterLevel() >= wl && nb.waterLevel() != TerrainEngine.NO_WATER;
                                boolean solidRim = nb.height() >= wl;
                                if (!sameWater && !solidRim) {
                                    leaks++;
                                }
                            }
                        } else if (s.materialCode() == NaturalWonders.MAT_SALT_RIDGE) {
                            ridgeCols++;
                        } else if (s.materialCode() == NaturalWonders.MAT_SALT_EDGE) {
                            edgeCols++;
                        }
                    }
                }
                System.out.printf("[Strata130V4] Salt Flat ~3x audit: mirror(step5)=%d, ridge=%d, pink=%d, edge=%d, saltBlocks=%d, saltDesertHits=%d, leaks=%d%n",
                    mirrorCols, ridgeCols, pinkCols, edgeCols, customSaltSurface, saltDesertCenterHits, leaks);
                assertTrue(saltDesertCenterHits > 100, "Salt Flat must generate inside SALT_DESERT biome, got " + saltDesertCenterHits);
                assertTrue(mirrorCols > 400, "3x Salt flat must have vast reflective mirror water sheet, got " + mirrorCols);
                assertTrue(ridgeCols > 40, "Salt flat must have natural broken salt crust ridges/shores, got " + ridgeCols);
                assertTrue(edgeCols > 80, "Salt flat must have wide blended alkali edge, got " + edgeCols);
                assertTrue(customSaltSurface > 200, "Salt flat must use custom salt blocks, got " + customSaltSurface);
                assertEquals(0, leaks, "Salt flat mirror basin must be 100% watertight");
            } else if (kind == NaturalWonders.Kind.BASALT_COLUMNS) {
                int basaltCols = 0;
                int edgeCols = 0;
                boolean volcanicOrigin = engine.volcanoInfluenceAt(wx, wz) > 0.05;
                int[] nearVol = engine.nearestVolcano(wx, wz, 1);
                if (nearVol != null && Math.hypot(nearVol[0] - wx, nearVol[2] - wz) < 4200.0) {
                    volcanicOrigin = true;
                }
                for (int dz = -110; dz <= 110; dz += 3) {
                    for (int dx = -110; dx <= 110; dx += 3) {
                        int x = wx + dx;
                        int z = wz + dz;
                        NaturalWonders.Sample s = engine.wonderAt(x, z);
                        if (s.kind() != NaturalWonders.Kind.BASALT_COLUMNS) continue;
                        if (engine.geologicalProvinceAt(x, z) == TerrainEngine.GeologicalProvince.BASALT_SHIELD) {
                            volcanicOrigin = true;
                        }
                        if (s.materialCode() == NaturalWonders.MAT_BASALT_EDGE) {
                            edgeCols++;
                        }
                        TerrainEngine.Column col = engine.sample(x, z);
                        BlockState surf = ColumnBlocks.computeSurfaceLayer(engine, seed, col, x, z).surface();
                        if (surf.is(Blocks.BASALT) || surf.is(Blocks.SMOOTH_BASALT)
                            || surf.is(Blocks.POLISHED_BASALT) || surf.is(Blocks.BLACKSTONE)
                            || surf.is(Blocks.POLISHED_BLACKSTONE)) {
                            basaltCols++;
                        }
                    }
                }
                System.out.printf("[Strata130V4] Basalt Columns audit: basalt=%d, screeEdge=%d, volcanicOrigin=%s%n",
                    basaltCols, edgeCols, volcanicOrigin);
                assertTrue(volcanicOrigin, "Basalt columns must be bound strictly to volcanic/basalt coastlines");
                assertTrue(basaltCols > 100, "Basalt columns wonder must emit organic basalt/blackstone columns, got " + basaltCols);
                assertTrue(edgeCols > 40, "Basalt columns must have a wide volcanic scree transition ring, got " + edgeCols);
            }
        }
    }

    @Test
    void yellowstoneGeothermalBasinGeneratesHotSpringsAndGeysers() {
        long seed = PRIMARY_SEED;
        TerrainEngine engine = sharedV4Engine();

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
        long seed = PRIMARY_SEED;
        TerrainEngine engine = sharedV4Engine();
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
        long seed = PRIMARY_SEED;
        TerrainEngine engine = sharedV4Engine();
        int[][] dirs = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};

        for (NaturalWonders.Kind kind : NaturalWonders.Kind.values()) {
            int[] loc = engine.nearestWonder(kind, 0, 0, 4);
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
        TerrainEngine engine = sharedV4Engine();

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
        long seed = PRIMARY_SEED;
        TerrainEngine engine = sharedV4Engine();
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
                        if (StrataOreBlocks.classifyVanillaOre(st) != null || StrataOreBlocks.allBlocks().contains(st.getBlock())) {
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

    @Test
    void saltDesertBiomePinkLakesAndSmoothTransitions() throws Exception {
        long seed = PRIMARY_SEED;
        TerrainEngine engine = sharedV4Engine();

        // 1. Verify custom salt blocks & pink-water biome asset exist and register cleanly
        assertNotNull(StrataSpecialBlocks.SALT_BLOCK);
        assertNotNull(StrataSpecialBlocks.SALT_CRUST);
        assertNotNull(StrataSpecialBlocks.PINK_SALT_BLOCK);
        Path saltBiomeJson = Path.of("build/generated/customBiomes/data/stratafront_wgo/worldgen/biome/salt_desert.json");
        assertTrue(Files.exists(saltBiomeJson), "Generated salt_desert.json must exist");
        String biomeText = Files.readString(saltBiomeJson);
        assertTrue(biomeText.contains("#e27fa3"), "salt_desert.json must configure pink brine water tint (#e27fa3)");

        // 2. Locate dry interior SALT_DESERT outside the Salt Flat wonder & LakeBasin footprint
        int[] sf = engine.nearestWonder(NaturalWonders.Kind.SALT_FLAT, 0, 0, 4);
        assertNotNull(sf, "Need Salt Flat anchor in SALT_DESERT");
        int baseX = Integer.MIN_VALUE;
        int baseZ = Integer.MIN_VALUE;
        double bestEco = Double.POSITIVE_INFINITY;
        for (int dz = -1200; dz <= 1200; dz += 48) {
            for (int dx = -1200; dx <= 1200; dx += 48) {
                int x = sf[0] + dx;
                int z = sf[2] + dz;
                if (engine.wonderAt(x, z).present()) continue;
                TerrainEngine.Column c = engine.sample(x, z);
                if (c.biome() == BiomeKind.SALT_DESERT
                    && c.waterLevel() <= c.height()
                    && c.lakeInfluence() < 0.15
                    && c.riverInfluence() < 0.15
                    && c.ecotone() < bestEco) {
                    bestEco = c.ecotone();
                    baseX = x;
                    baseZ = z;
                }
            }
        }
        assertNotEquals(Integer.MIN_VALUE, baseX, "Must locate dry interior SALT_DESERT biome");
        System.out.printf("[Strata130V4] Seed %d SALT_DESERT -> /tp @s %d %d %d%n",
            seed, baseX, engine.sample(baseX, baseZ).height() + 18, baseZ);

        int saltDesertCols = 0;
        int saltBlockSurface = 0;
        int pinkSaltSurface = 0;
        int edgeBlendedCols = 0;
        int desertOrSavannaNeighbors = 0;
        int lakeWetCols = 0;
        int naturalPinkLakes = 0;
        int lakeLeaks = 0;
        int samplePinkX = Integer.MIN_VALUE, samplePinkY = 0, samplePinkZ = 0;
        int[][] dirs = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};

        for (int dz = -900; dz <= 900; dz += 12) {
            for (int dx = -900; dx <= 900; dx += 12) {
                int x = baseX + dx;
                int z = baseZ + dz;
                if (engine.wonderAt(x, z).present()) continue;
                TerrainEngine.Column col = engine.sample(x, z);
                if (col.biome() == BiomeKind.DESERT || col.biome() == BiomeKind.SAVANNA
                    || col.biome() == BiomeKind.TALLGRASS_SAVANNA || col.biome() == BiomeKind.BADLANDS) {
                    desertOrSavannaNeighbors++;
                    continue;
                }
                if (col.biome() != BiomeKind.SALT_DESERT) continue;
                saltDesertCols++;
                if (col.ecotone() > 0.35) {
                    edgeBlendedCols++;
                }
                BlockState surf = ColumnBlocks.computeSurfaceLayer(engine, seed, col, x, z).surface();
                if (StrataSpecialBlocks.isSalt(surf)) {
                    saltBlockSurface++;
                    if (surf.is(StrataSpecialBlocks.PINK_SALT_BLOCK)) {
                        pinkSaltSurface++;
                    }
                }
                SaltDesertLakes.Sample sl = engine.saltDesertLakeAt(x, z, col);
                if (sl.present() && sl.waterY() != TerrainEngine.NO_WATER && col.waterLevel() > col.height()) {
                    lakeWetCols++;
                    if (samplePinkX == Integer.MIN_VALUE) {
                        samplePinkX = x;
                        samplePinkY = col.waterLevel() + 14;
                        samplePinkZ = z;
                    }
                    int wl = col.waterLevel();
                    for (int[] d : dirs) {
                        TerrainEngine.Column nb = engine.sample(x + d[0], z + d[1]);
                        boolean sameWater = nb.waterLevel() >= wl && nb.waterLevel() != TerrainEngine.NO_WATER;
                        boolean solidRim = nb.height() >= wl;
                        if (!sameWater && !solidRim) {
                            lakeLeaks++;
                        }
                    }
                } else if (col.lake() && col.waterLevel() > col.height()) {
                    naturalPinkLakes++;
                }
            }
        }
        System.out.printf(
            "[Strata130V4] Salt Desert audit: cols=%d, saltSurface=%d, pinkSalt=%d, ecotoneEdge=%d, desertSavannaAdj=%d, pinkLagoonWet=%d (sample %d,%d,%d), naturalPinkLakes=%d, leaks=%d%n",
            saltDesertCols, saltBlockSurface, pinkSaltSurface, edgeBlendedCols, desertOrSavannaNeighbors,
            lakeWetCols, samplePinkX, samplePinkY, samplePinkZ, naturalPinkLakes, lakeLeaks
        );
        assertTrue(saltDesertCols > 150, "Must have substantial SALT_DESERT biome region outside wonder, got " + saltDesertCols);
        assertTrue(saltBlockSurface > 80, "SALT_DESERT must emit custom salt_block/salt_crust/pink_salt_block, got " + saltBlockSurface);
        assertTrue(edgeBlendedCols > 20, "SALT_DESERT must have smooth ecotone transition band, got " + edgeBlendedCols);
        assertTrue(desertOrSavannaNeighbors > 20, "SALT_DESERT must sit between Desert and Savanna climates");
        assertTrue(lakeWetCols > 10, "SALT_DESERT must generate organic pink brine lagoons, got " + lakeWetCols);
        assertEquals(0, lakeLeaks, "SALT_DESERT pink brine lagoons must be 100% watertight");
    }

    @Test
    void yellowstoneHasSmoothBoundaryTransitions() {
        long seed = PRIMARY_SEED;
        TerrainEngine engine = sharedV4Engine();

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
                    if (engine.sample(x, z).biome() == BiomeKind.YELLOWSTONE_BASIN) {
                        foundX = x;
                        foundZ = z;
                        break outer;
                    }
                }
            }
        } finally {
            TerrainEngine.setHorizonFastMode(false);
        }
        assertNotEquals(Integer.MIN_VALUE, foundX, "Need YELLOWSTONE_BASIN");

        int ysCore = 0;
        int ysEcotoneBorder = 0;
        int ysBorderGrassBlend = 0;
        for (int dz = -900; dz <= 900; dz += 16) {
            for (int dx = -900; dx <= 900; dx += 16) {
                int x = foundX + dx;
                int z = foundZ + dz;
                TerrainEngine.Column col = engine.sample(x, z);
                if (col.biome() != BiomeKind.YELLOWSTONE_BASIN) continue;
                double strength = engine.yellowstoneStrengthAt(x, z, col);
                if (strength > 0.72) {
                    ysCore++;
                } else if (col.ecotone() > 0.42) {
                    ysEcotoneBorder++;
                    BlockState surf = ColumnBlocks.computeSurfaceLayer(engine, seed, col, x, z).surface();
                    if (surf.is(Blocks.GRASS_BLOCK) || surf.is(Blocks.PODZOL)) {
                        ysBorderGrassBlend++;
                    }
                }
            }
        }
        System.out.printf("[Strata130V4] Yellowstone smooth boundary: core=%d, ecotoneBorder=%d, grassBlend=%d%n",
            ysCore, ysEcotoneBorder, ysBorderGrassBlend);
        assertTrue(ysCore > 30, "Yellowstone must keep solid geothermal core, got " + ysCore);
        assertTrue(ysEcotoneBorder > 25, "Yellowstone must have a wide smooth ecotone border (no hard geometric cutoff), got " + ysEcotoneBorder);
        assertTrue(ysBorderGrassBlend > 10, "Yellowstone outer border must blend smoothly with neighboring grass/podzol, got " + ysBorderGrassBlend);
    }

    @Test
    void universalSurfaceBlendingSmoothsSaltDesertAndContrastingBorders() {
        long seed = PRIMARY_SEED;
        TerrainEngine engine = sharedV4Engine();

        // Dynamically locate a SALT_DESERT basin near a Salt Flat wonder, then find a dry border with a neighboring biome
        int[] sf = engine.nearestWonder(NaturalWonders.Kind.SALT_FLAT, 0, 0, 4);
        assertNotNull(sf, "Need Salt Flat anchor to locate SALT_DESERT border");
        int anchorX = sf[0];
        int anchorZ = sf[2];
        int borderX = Integer.MIN_VALUE;
        int borderZ = Integer.MIN_VALUE;
        BiomeKind foundNeighbor = null;
        TerrainEngine.setHorizonFastMode(true);
        try {
            outer:
            for (int dz = -2200; dz <= 2200; dz += 48) {
                for (int dx = -2200; dx <= 2200; dx += 48) {
                    int x = anchorX + dx;
                    int z = anchorZ + dz;
                    TerrainEngine.Column c = engine.sample(x, z);
                    if (c.biome() != BiomeKind.SALT_DESERT || c.waterLevel() > c.height()
                        || c.river() || c.lake() || c.coastalDrop() > 0.0 || engine.wonderAt(x, z).present()) {
                        continue;
                    }
                    TerrainEngine.Column nb = engine.sample(x + 48, z);
                    BiomeKind nbb = nb.biome();
                    boolean dryLandNeighbor = nbb == BiomeKind.SAVANNA || nbb == BiomeKind.TALLGRASS_SAVANNA
                        || nbb == BiomeKind.PLAINS || nbb == BiomeKind.STEPPE || nbb == BiomeKind.DESERT
                        || nbb == BiomeKind.YELLOWSTONE_BASIN || nbb == BiomeKind.BADLANDS || nbb == BiomeKind.FOREST;
                    if (dryLandNeighbor && nb.waterLevel() <= nb.height() && !nb.river() && !nb.lake()
                        && nb.coastalDrop() == 0.0 && Math.abs(c.height() - nb.height()) <= 16) {
                        borderX = x + 24;
                        borderZ = z;
                        foundNeighbor = nbb;
                        break outer;
                    }
                }
            }
        } finally {
            TerrainEngine.setHorizonFastMode(false);
        }
        assertNotEquals(Integer.MIN_VALUE, borderX, "Expected a dry SALT_DESERT <-> land neighbor border near (" + anchorX + "," + anchorZ + ")");

        int blendedCols = 0;
        int bufferBlocks = 0;
        int saltBlocks = 0;
        int neighborBlocks = 0;
        for (int dz = -96; dz <= 96; dz += 2) {
            for (int dx = -96; dx <= 96; dx += 2) {
                int x = borderX + dx;
                int z = borderZ + dz;
                TerrainEngine.Column col = engine.sample(x, z);
                TerrainEngine.Column surfCol = dev.stratafront.terrain.BiomeTransitions.resolveSurfaceColumn(engine, seed, x, z, col);
                BlockState top = ColumnBlocks.computeSurfaceLayer(engine, seed, col, x, z).surface();
                if (surfCol != col) {
                    blendedCols++;
                    if (top.is(Blocks.SAND) || top.is(Blocks.COARSE_DIRT) || top.is(Blocks.ROOTED_DIRT)
                        || top.is(Blocks.PACKED_MUD) || StrataSpecialBlocks.isSaltCrust(top)) {
                        bufferBlocks++;
                    }
                }
                if (StrataSpecialBlocks.isSalt(top)) saltBlocks++;
                if (top.is(Blocks.GRASS_BLOCK) || top.is(Blocks.SAND) || top.is(Blocks.COARSE_DIRT)) neighborBlocks++;
            }
        }
        System.out.printf("[Strata130V4] Universal 1x1 border blend (%d,%d, neighbor=%s): blended=%d, buffer=%d, salt=%d, neighborBlocks=%d%n",
            borderX, borderZ, foundNeighbor, blendedCols, bufferBlocks, saltBlocks, neighborBlocks);
        assertTrue(blendedCols > 60, "Expected wide 1x1 surface blending across salt_desert border, got " + blendedCols);
        assertTrue(bufferBlocks > 20, "Expected intermediate buffer substrates (salt_crust/sand/coarse_dirt/rooted_dirt), got " + bufferBlocks);
        assertTrue(saltBlocks > 60 && neighborBlocks > 60, "Expected both sides of border in test window");
    }

    @Test
    void frozenOceanHasColdBufferAndSmoothTemperatureIceRamp() {
        long seed = PRIMARY_SEED;
        TerrainEngine engine = sharedV4Engine();

        int coldOceanCols = 0;
        int deepColdOceanCols = 0;
        int frozenOceanCols = 0;
        int warmAdjacentFrozenViolations = 0;
        int temperateCoastFrozenViolations = 0;
        int[][] dirs = {{64, 0}, {-64, 0}, {0, 64}, {0, -64}};

        TerrainEngine.setHorizonFastMode(true);
        try {
            for (int z = -22000; z <= 22000; z += 220) {
                for (int x = -22000; x <= 22000; x += 220) {
                    TerrainEngine.Column c = engine.sample(x, z);
                    if (!c.seaWater()) continue;
                    if (c.biome() == BiomeKind.COLD_OCEAN) coldOceanCols++;
                    else if (c.biome() == BiomeKind.DEEP_COLD_OCEAN) deepColdOceanCols++;
                    else if (c.biome() == BiomeKind.FROZEN_OCEAN) {
                        frozenOceanCols++;
                        if (c.temperature() > -0.35 && -engine.inlandAt(x, z) < 0.08) {
                            temperateCoastFrozenViolations++;
                        }
                        for (int[] d : dirs) {
                            TerrainEngine.Column nb = engine.sample(x + d[0], z + d[1]);
                            if (nb.biome() == BiomeKind.CORAL_ATOLL || nb.biome() == BiomeKind.BARRIER_REEF
                                || (nb.biome() == BiomeKind.OCEAN && nb.temperature() > -0.20)) {
                                warmAdjacentFrozenViolations++;
                            }
                        }
                    }
                }
            }
        } finally {
            TerrainEngine.setHorizonFastMode(false);
        }

        // Verify smooth sea-ice ramp across a thermal gradient (zero discontinuous 0 -> 0.45 jump!)
        TerrainSettings coldBase = v4OverworldSettings().withOption(WorldOption.TEMPERATURE_MODE, 0);
        TerrainSettings transitionSettings = new TerrainSettings(
            -0.38, coldBase.humidity(), coldBase.erosion(), coldBase.scale(), coldBase.mountains(),
            coldBase.biomeRules(), coldBase.landscape(), coldBase.fieldShrubDensity(), coldBase.natural(),
            coldBase.options(), coldBase.waterfalls(), coldBase.caves(), coldBase.algorithmVersion()
        );
        TerrainEngine transEngine = new TerrainEngine(77L, transitionSettings, new WorldBounds(-64, 1728, 63));
        int thinMarginalFloes = 0;
        int openColdWater = 0;
        TerrainEngine.setHorizonFastMode(true);
        try {
            for (int z = -12000; z <= 12000; z += 180) {
                for (int x = -12000; x <= 12000; x += 180) {
                    TerrainEngine.Column c = transEngine.sample(x, z);
                    if (!c.seaWater()) continue;
                    if (c.biome() == BiomeKind.COLD_OCEAN || c.biome() == BiomeKind.DEEP_COLD_OCEAN) {
                        RegionalIce.FloeSample f = RegionalIce.sampleFloe(transEngine, 77L, x, z, c);
                        if (f.frozen()) thinMarginalFloes++;
                        else openColdWater++;
                    }
                }
            }
        } finally {
            TerrainEngine.setHorizonFastMode(false);
        }

        System.out.printf(
            "[Strata130V4] Frozen Ocean transition: cold=%d, deepCold=%d, frozen=%d, warmAdjViolations=%d, tempCoastViolations=%d, coldWater=%d, marginalBrash=%d%n",
            coldOceanCols, deepColdOceanCols, frozenOceanCols, warmAdjacentFrozenViolations,
            temperateCoastFrozenViolations, openColdWater, thinMarginalFloes
        );
        assertTrue(coldOceanCols + deepColdOceanCols > 50, "v4 must generate COLD_OCEAN / DEEP_COLD_OCEAN transition buffer");
        assertEquals(0, warmAdjacentFrozenViolations, "FROZEN_OCEAN must never sit directly adjacent to WARM/LUKEWARM_OCEAN");
        assertEquals(0, temperateCoastFrozenViolations, "FROZEN_OCEAN must never latch onto warm/temperate shallow coasts (T > -0.35)");
        assertTrue(openColdWater > 20, "COLD_OCEAN buffer must remain mostly open navigable sea");
    }

    @Test
    void smallStreamsHaveProtectiveBanksWithZeroHangingWaterWalls() {
        long seed = PRIMARY_SEED;
        TerrainEngine engine = sharedV4Engine();
        int[][] dirs = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};

        int streamWaterChecked = 0;
        int hangingWaterWalls = 0;
        // Scan valley & upland zones across multiple sectors where MiniSubRiver & narrow streams carve
        int[][] probes = {{0, 0}, {2400, 1800}, {-2800, 2200}, {1600, -3200}};
        for (int[] center : probes) {
            for (int dz = -220; dz <= 220; dz += 2) {
                for (int dx = -220; dx <= 220; dx += 2) {
                    int x = center[0] + dx;
                    int z = center[1] + dz;
                    TerrainEngine.Column col = engine.sample(x, z);
                    if (!col.river() || col.waterfall() || col.seaWater() || col.underground().present()) continue;
                    if (col.waterLevel() <= col.height() || col.waterLevel() <= 66) continue;
                    // Focus on upland / valley streams (like alpine_valley Y=80..180)
                    streamWaterChecked++;
                    int wl = col.waterLevel();
                    for (int[] d : dirs) {
                        TerrainEngine.Column nb = engine.sample(x + d[0], z + d[1]);
                        if (nb.waterfall() || nb.underground().present()) continue;
                        boolean nbHasWater = nb.waterLevel() != TerrainEngine.NO_WATER && nb.waterLevel() > nb.height();
                        if (!nbHasWater && nb.height() < wl) {
                            if (hangingWaterWalls < 8) {
                                System.out.printf("[Strata130V4] Hanging bank at (%d,%d) wl=%d h=%d biome=%s -> nb(%d,%d) h=%d wl=%d biome=%s%n",
                                    x, z, wl, col.height(), col.biome(), x + d[0], z + d[1], nb.height(), nb.waterLevel(), nb.biome());
                            }
                            hangingWaterWalls++;
                        }
                    }
                }
            }
        }
        System.out.printf("[Strata130V4] Small stream bank containment: checked=%d, hangingDryBankWalls=%d%n",
            streamWaterChecked, hangingWaterWalls);
        assertTrue(streamWaterChecked > 100, "Must sample upland/valley stream water columns, got " + streamWaterChecked);
        assertEquals(0, hangingWaterWalls, "Streams must never have exposed water walls above lower dry cardinal banks");
    }

    @Test
    void oceanBeachesHaveVariableSubstrateCovesNoGreenStonyShoreAndCoastalFlora() {
        long seed = PRIMARY_SEED;
        TerrainEngine engine = sharedV4Engine();

        int beachSand = 0;
        int beachMixedGravelOrStone = 0;
        int beachTurfPockets = 0;
        int stonyShoreTotal = 0;
        int stonyShoreGrassBug = 0;
        int nonBeachSandyCove = 0;
        int floraDryGrass = 0;
        int floraGreenGrass = 0;
        int floraRegional = 0;
        int floraInvalidSubstrate = 0;
        double[] coastalBuf = new double[2];

        for (int z = -18000; z <= 18000; z += 64) {
            for (int x = -18000; x <= 18000; x += 64) {
                double in = engine.inlandAt(x, z);
                if (in <= 0.0 || in > 0.045) continue;
                TerrainEngine.Column col = engine.sample(x, z);
                if (col.seaWater() || col.waterLevel() > col.height()) continue;
                BlockState surf = ColumnBlocks.computeSurfaceLayer(engine, seed, col, x, z).surface();
                if (col.biome() == BiomeKind.STONY_SHORE) {
                    stonyShoreTotal++;
                    if (surf.is(Blocks.GRASS_BLOCK)) {
                        stonyShoreGrassBug++;
                    }
                } else if (col.biome() == BiomeKind.BEACH) {
                    if (surf.is(Blocks.SAND) || surf.is(Blocks.SANDSTONE)) beachSand++;
                    else if (surf.is(Blocks.GRAVEL) || surf.is(Blocks.COBBLESTONE) || surf.is(Blocks.ANDESITE) || surf.is(Blocks.STONE)) {
                        beachMixedGravelOrStone++;
                    } else if (surf.is(Blocks.GRASS_BLOCK) || surf.is(Blocks.COARSE_DIRT) || surf.is(Blocks.ROOTED_DIRT)) {
                        beachTurfPockets++;
                    }
                } else {
                    engine.coastalStyleAt(x, z, coastalBuf);
                    if (coastalBuf[1] > 0.50 && (surf.is(Blocks.SAND) || surf.is(Blocks.GRAVEL))) {
                        nonBeachSandyCove++;
                    }
                }

                // Verify CoastalFlora emission & MC 26.3 substrate legality
                CoastalFlora.Plant flora = CoastalFlora.sampleColumn(engine, seed, x, z, col, surf, 1);
                if (flora != null) {
                    BlockState fb = flora.lower();
                    if (fb.is(Blocks.SHORT_DRY_GRASS) || fb.is(Blocks.TALL_DRY_GRASS) || fb.is(Blocks.DEAD_BUSH)) {
                        floraDryGrass++;
                        if (!(surf.is(Blocks.SAND) || surf.is(Blocks.RED_SAND) || surf.is(Blocks.DIRT)
                            || surf.is(Blocks.COARSE_DIRT) || surf.is(Blocks.ROOTED_DIRT) || surf.is(Blocks.GRASS_BLOCK))) {
                            floraInvalidSubstrate++;
                        }
                    } else if (fb.is(Blocks.SHORT_GRASS) || fb.is(Blocks.TALL_GRASS)) {
                        floraGreenGrass++;
                        if (!(surf.is(Blocks.GRASS_BLOCK) || surf.is(Blocks.DIRT) || surf.is(Blocks.COARSE_DIRT) || surf.is(Blocks.ROOTED_DIRT))) {
                            floraInvalidSubstrate++;
                        }
                    } else {
                        floraRegional++;
                    }
                }
            }
        }
        System.out.printf(
            "[Strata130V4] Ocean beaches & flora: sand=%d, gravel/stone=%d, turfPockets=%d, stonyShore=%d (grassBug=%d), nonBeachCoves=%d, flora(dry=%d, green=%d, regional=%d, invalid=%d)%n",
            beachSand, beachMixedGravelOrStone, beachTurfPockets, stonyShoreTotal, stonyShoreGrassBug,
            nonBeachSandyCove, floraDryGrass, floraGreenGrass, floraRegional, floraInvalidSubstrate
        );
        assertEquals(0, stonyShoreGrassBug, "STONY_SHORE must NEVER render green GRASS_BLOCK");
        assertTrue(beachSand > 20, "Ocean beaches must still include sandy stretches, got " + beachSand);
        assertTrue(beachMixedGravelOrStone > 5, "Ocean beaches must include heterogeneous gravel/cobble/stone pockets, got " + beachMixedGravelOrStone);
        assertTrue(floraDryGrass + floraRegional + floraGreenGrass > 10, "Ocean coasts must sprout coastal vegetation");
        assertEquals(0, floraInvalidSubstrate, "Every CoastalFlora placement must sit on a legal MC 26.3 substrate");
    }

    @Test
    void coastalApronHasZeroInlandSinkholesAndSaltDesertShareIsBounded() throws Exception {
        long bugSeed = -5557560900848702011L;
        Class<?> presetCls = Class.forName("dev.stratafront.client.AtlasPreset");
        Object strataPreset = Enum.valueOf(presetCls.asSubclass(Enum.class), "STRATAFRONT");
        java.lang.reflect.Method settingsMethod = presetCls.getDeclaredMethod("settings");
        settingsMethod.setAccessible(true);
        TerrainSettings v4 = (TerrainSettings) settingsMethod.invoke(strataPreset);
        TerrainSettings v3 = v4.withAlgorithmVersion(3);
        TerrainEngine e4 = new TerrainEngine(bugSeed, v4, new WorldBounds(-64, 1728, 63));
        TerrainEngine e3 = new TerrainEngine(bugSeed, v3, new WorldBounds(-64, 1728, 63));

        // Regression points from user's New World (4) screenshots where coastalApron previously carved 15-22b dry pits
        int[][] regressionPts = {
            {3066, 6498}, {3080, 6498}, {3084, 6498},
            {1912, -378}, {1912, -384},
            {2005, -366}, {2001, -366},
            {2313, 58}, {2005, -283}
        };
        for (int[] pt : regressionPts) {
            int h4 = e4.sample(pt[0], pt[1]).height();
            int h3 = e3.sample(pt[0], pt[1]).height();
            assertTrue(Math.abs(h4 - h3) <= 2,
                String.format("Inland hill at (%d,%d) must not suffer coastal sinkhole regression: v4=%d vs v3=%d", pt[0], pt[1], h4, h3));
        }
        int maxStepSalt = 0;
        int maxStepSav = 0;
        for (int dz = -64; dz <= 64; dz += 4) {
            for (int dx = -64; dx <= 64; dx += 4) {
                int s0 = e4.sample(3078 + dx, 6498 + dz).height();
                maxStepSalt = Math.max(maxStepSalt, Math.max(
                    Math.abs(s0 - e4.sample(3078 + dx + 4, 6498 + dz).height()),
                    Math.abs(s0 - e4.sample(3078 + dx, 6498 + dz + 4).height())
                ));
                int v0 = e4.sample(1980 + dx, -370 + dz).height();
                maxStepSav = Math.max(maxStepSav, Math.max(
                    Math.abs(v0 - e4.sample(1980 + dx + 4, -370 + dz).height()),
                    Math.abs(v0 - e4.sample(1980 + dx, -370 + dz + 4).height())
                ));
            }
        }
        assertTrue(maxStepSalt <= 4, "Salt hills must have zero step-cliffs, got max4Step=" + maxStepSalt);
        assertTrue(maxStepSav <= 4, "Savanna hills must have zero sinkhole rims, got max4Step=" + maxStepSav);

        // Verify SALT_DESERT global land share stays rare & natural (~0.5%..2.5%, strictly smaller than DESERT & SAVANNA)
        int land = 0;
        int salt = 0;
        int desert = 0;
        int savanna = 0;
        TerrainEngine.setHorizonFastMode(true);
        try {
            for (int z = -24000; z <= 24000; z += 400) {
                for (int x = -24000; x <= 24000; x += 400) {
                    TerrainEngine.Column c = e4.sample(x, z);
                    if (c.seaWater() || c.waterLevel() > c.height()) continue;
                    land++;
                    if (c.biome() == BiomeKind.SALT_DESERT) salt++;
                    else if (c.biome() == BiomeKind.DESERT) desert++;
                    else if (c.biome() == BiomeKind.SAVANNA) savanna++;
                }
            }
        } finally {
            TerrainEngine.setHorizonFastMode(false);
        }
        double saltPct = 100.0 * salt / Math.max(1, land);
        System.out.printf("[Strata130V4] Coastal pit-fix & Salt Desert share: max4Step(salt=%d, sav=%d), land=%d, SALT_DESERT=%d (%.2f%%), DESERT=%d (%.2f%%), SAVANNA=%d (%.2f%%)%n",
            maxStepSalt, maxStepSav, land, salt, saltPct, desert, 100.0 * desert / land, savanna, 100.0 * savanna / land);
        assertTrue(saltPct >= 0.45 && saltPct <= 2.60,
            String.format("SALT_DESERT land share must stay in natural evaporite range [0.45%%..2.60%%], got %.2f%%", saltPct));
        assertTrue(salt < desert && salt < savanna,
            String.format("SALT_DESERT (%d) must remain rarer than DESERT (%d) and SAVANNA (%d)", salt, desert, savanna));
    }
}
