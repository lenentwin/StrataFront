package dev.stratafront.world;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.serialization.JsonOps;
import com.google.gson.JsonObject;
import dev.stratafront.terrain.BiomeKind;
import dev.stratafront.terrain.MarineHabitat;
import dev.stratafront.terrain.MarineRelief;
import dev.stratafront.terrain.OceanAtolls;
import dev.stratafront.terrain.RegionalHabitat;
import dev.stratafront.terrain.RiverMorphology;
import dev.stratafront.terrain.TerrainEngine;
import dev.stratafront.terrain.TerrainSettings;
import dev.stratafront.terrain.WorldBounds;
import dev.stratafront.terrain.WorldOption;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import net.minecraft.SharedConstants;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.server.Bootstrap;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class FinalizationRegressionTest {
    private static final long SEED = -7282931717569368816L;

    @BeforeAll
    static void bootstrapMinecraft() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    private static TerrainSettings allOnSettings() {
        return TerrainSettings.defaults()
            .withOption(WorldOption.WATER_WIND_TRACES, 1)
            .withOption(WorldOption.REGIONAL_IDENTITY, 1)
            .withOption(WorldOption.RIVER_REWORK, 1)
            .withOption(WorldOption.OCEAN_REWORK, 1);
    }

    @Test
    void surfaceProviderFingerprintIsDeterministicAndSensitiveToReworkToggles() {
        TerrainSettings base = TerrainSettings.defaults();
        WorldBounds bounds = TerrainEngine.DEFAULT_BOUNDS;
        long fp0 = StrataSurfaceProvider.fingerprintSettings(base, bounds);
        long fp0Repeat = StrataSurfaceProvider.fingerprintSettings(TerrainSettings.defaults(), bounds);
        assertEquals(fp0, fp0Repeat);

        TerrainSettings withReg = base.withOption(WorldOption.REGIONAL_IDENTITY, 1);
        TerrainSettings withRiv = base.withOption(WorldOption.RIVER_REWORK, 1);
        TerrainSettings withOcn = base.withOption(WorldOption.OCEAN_REWORK, 1);
        assertNotEquals(fp0, StrataSurfaceProvider.fingerprintSettings(withReg, bounds));
        assertNotEquals(fp0, StrataSurfaceProvider.fingerprintSettings(withRiv, bounds));
        assertNotEquals(fp0, StrataSurfaceProvider.fingerprintSettings(withOcn, bounds));
    }

    @Test
    void allEightToggleCombinationsSampleCleanlyAndPreserveLegacyDefaults() {
        TerrainSettings legacy = TerrainSettings.CODEC.parse(JsonOps.INSTANCE, new JsonObject()).getOrThrow();
        assertFalse(legacy.regionalIdentityEnabled());
        assertFalse(legacy.riverReworkEnabled());
        assertFalse(legacy.oceanReworkEnabled());
        assertFalse(legacy.waterWindTracesEnabled());
        assertEquals(0, legacy.islandProfile());
        assertEquals(0.0, legacy.option(WorldOption.MIN_BIOME_WIDTH), 1e-9);
        assertEquals(0.0, legacy.option(WorldOption.MIN_BIOME_AREA), 1e-9);

        for (int mask = 0; mask < 8; mask++) {
            TerrainSettings s = TerrainSettings.defaults()
                .withOption(WorldOption.REGIONAL_IDENTITY, (mask & 1) != 0 ? 1 : 0)
                .withOption(WorldOption.RIVER_REWORK, (mask & 2) != 0 ? 1 : 0)
                .withOption(WorldOption.OCEAN_REWORK, (mask & 4) != 0 ? 1 : 0);
            TerrainEngine engine = new TerrainEngine(SEED, s);
            for (int z = -256; z <= 256; z += 128) {
                for (int x = -256; x <= 256; x += 128) {
                    TerrainEngine.Column c = engine.sample(x, z);
                    assertTrue(c.height() >= engine.bounds().minY() && c.height() < engine.bounds().maxY(),
                        "Out-of-bounds height for mask=" + mask);
                }
            }
        }
    }

    @Test
    void deferredRunoffConcurrentSamplingOnProfiledWorldIsThreadSafeAndDeterministic() throws Exception {
        TerrainSettings s = allOnSettings().withOption(WorldOption.ISLAND_PROFILE, 1);
        TerrainEngine seqEngine = new TerrainEngine(42L, s);
        int[] expected = new int[64];
        for (int i = 0; i < 64; i++) {
            expected[i] = seqEngine.sample((i % 8 - 4) * 320, (i / 8 - 4) * 320).height();
        }

        TerrainEngine mtEngine = new TerrainEngine(42L, s);
        ExecutorService pool = Executors.newFixedThreadPool(8);
        try {
            CountDownLatch start = new CountDownLatch(1);
            Future<int[]>[] futures = new Future[8];
            for (int t = 0; t < 8; t++) {
                final int threadId = t;
                futures[t] = pool.submit(() -> {
                    start.await();
                    int[] out = new int[64];
                    for (int k = 0; k < 64; k++) {
                        int idx = (k + threadId * 7) & 63;
                        out[idx] = mtEngine.sample((idx % 8 - 4) * 320, (idx / 8 - 4) * 320).height();
                    }
                    return out;
                });
            }
            start.countDown();
            for (Future<int[]> f : futures) {
                assertArrayEquals(expected, f.get());
            }
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void coastalCliffPredictorMatchesActualFormationAt2814Minus17160() {
        TerrainEngine engine = new TerrainEngine(SEED, allOnSettings());
        TerrainEngine.Column col = engine.sample(2814, -17160);
        assertEquals(60, col.height());
        assertTrue(col.coastalDrop() >= 26.0);

        CoastalCliffDecorator.Top top = CoastalCliffDecorator.sampleTop(engine, SEED, 2814, -17160, col);
        assertNotNull(top, "CoastalCliffDecorator.sampleTop must detect coastal formation at (2814, -17160)");
        assertTrue(top.y() > 95, "Expected raised cliff formation > Y=95 at (2814, -17160), got Y=" + top.y());

        try (StrataSurfaceProvider prov = StrataSurfaceProvider.forEngine("minecraft:overworld", engine)) {
            StrataSurfaceProvider.SurfaceSample sample = prov.sample(2814, -17160);
            assertEquals(top.y(), sample.topSolidY());
            assertFalse(sample.hasLiquid(), "Emergent cliff formation above Y=63 must not report surface water");
        }
    }

    @Test
    void locateCommandRegistersAllLandMarineRegionsAndRiverStylesAndRejectsWhenDisabled() {
        CommandDispatcher<CommandSourceStack> dispatcher = new CommandDispatcher<>();
        StrataLocateCommand.registerCommands(dispatcher);

        var locateNode = dispatcher.getRoot().getChild("strata").getChild("locate");
        assertNotNull(locateNode);
        var regionNode = locateNode.getChild("region");
        assertNotNull(regionNode, "/strata locate region must be registered");
        for (RegionalHabitat.Region r : RegionalHabitat.Region.values()) {
            if (r == RegionalHabitat.Region.OTHER) continue;
            String id = r.name().toLowerCase(Locale.ROOT);
            assertNotNull(regionNode.getChild(id), "Missing /strata locate region " + id);
            assertNotNull(StrataLocateCommand.earlyRejection(TerrainSettings.defaults(),
                StrataLocateCommand.SearchTarget.forLandRegion(r)));
            assertNull(StrataLocateCommand.earlyRejection(
                TerrainSettings.defaults().withOption(WorldOption.REGIONAL_IDENTITY, 1),
                StrataLocateCommand.SearchTarget.forLandRegion(r)));
        }
        for (MarineHabitat.Region m : MarineHabitat.Region.values()) {
            if (m == MarineHabitat.Region.EXCLUDED) continue;
            String id = m.name().toLowerCase(Locale.ROOT);
            assertNotNull(regionNode.getChild(id), "Missing /strata locate region " + id);
            assertNotNull(StrataLocateCommand.earlyRejection(TerrainSettings.defaults(),
                StrataLocateCommand.SearchTarget.forMarineRegion(m)));
            assertNull(StrataLocateCommand.earlyRejection(
                TerrainSettings.defaults().withOption(WorldOption.OCEAN_REWORK, 1),
                StrataLocateCommand.SearchTarget.forMarineRegion(m)));
        }

        var riverNode = locateNode.getChild("river_style");
        assertNotNull(riverNode, "/strata locate river_style must be registered");
        for (RiverMorphology.Type t : RiverMorphology.Type.values()) {
            String id = t.name().toLowerCase(Locale.ROOT);
            assertNotNull(riverNode.getChild(id), "Missing /strata locate river_style " + id);
            assertNotNull(StrataLocateCommand.earlyRejection(TerrainSettings.defaults(),
                StrataLocateCommand.SearchTarget.forRiverStyle(t)));
            assertNull(StrataLocateCommand.earlyRejection(
                TerrainSettings.defaults().withOption(WorldOption.RIVER_REWORK, 1),
                StrataLocateCommand.SearchTarget.forRiverStyle(t)));
        }
    }

    @Test
    void landMarineRegionsAndRiverStylesAreDiscoverableViaLocatePredictors() {
        TerrainEngine engine = new TerrainEngine(SEED, allOnSettings());
        int[] steppe = StrataLocateCommand.findLandRegion(engine, SEED, 0, 0, RegionalHabitat.Region.STEPPE, () -> false);
        assertNotNull(steppe, "Steppe region must be discoverable");
        assertEquals(RegionalHabitat.Region.STEPPE,
            RegionalHabitat.classify(engine, SEED, steppe[0], steppe[2], engine.sample(steppe[0], steppe[2])));

        int[] kelp = StrataLocateCommand.findMarineRegion(engine, SEED, 0, 0, MarineHabitat.Region.KELP_FOREST, () -> false);
        assertNotNull(kelp, "Kelp forest marine region must be discoverable");
        TerrainEngine.Column kc = engine.sample(kelp[0], kelp[2]);
        assertEquals(MarineHabitat.Region.KELP_FOREST, MarineHabitat.regional(engine, SEED, kelp[0], kelp[2], kc).region());

        int[] lowland = StrataLocateCommand.findRiverStyle(engine, 0, 0, RiverMorphology.Type.LOWLAND, () -> false);
        assertNotNull(lowland, "Lowland river style must be discoverable");
        TerrainEngine.Column rc = engine.sample(lowland[0], lowland[2]);
        assertEquals(RiverMorphology.Type.LOWLAND, engine.riverTypeAt(lowland[0], lowland[2], rc));
    }

    @Test
    void allFifteenContinentalProfilesAreDistinctValidAndHaveDrySpawn() {
        double[] landFractions = new double[15];
        for (int p = 0; p < 15; p++) {
            TerrainSettings s = allOnSettings().withOption(WorldOption.ISLAND_PROFILE, p);
            TerrainEngine engine = new TerrainEngine(12345L, s);
            int dry = 0, total = 0;
            for (int z = -12000; z <= 12000; z += 1500) {
                for (int x = -12000; x <= 12000; x += 1500) {
                    TerrainEngine.Column c = engine.sample(x, z);
                    if (c.waterLevel() <= c.height() && c.height() >= 64) dry++;
                    total++;
                }
            }
            landFractions[p] = (double) dry / total;
            // Verify starter spawn area near origin has reachable dry land
            boolean foundDryOrigin = false;
            for (int r = 0; r <= 640 && !foundDryOrigin; r += 64) {
                TerrainEngine.Column c = engine.sample(r, 0);
                if (c.waterLevel() <= c.height() && c.height() >= 66) foundDryOrigin = true;
            }
            assertTrue(foundDryOrigin, "Profile " + p + " must provide dry land near origin");
        }
        // Oceanic/atoll profiles must have significantly less land than Pangaea/Inland Seas
        assertTrue(landFractions[5] > landFractions[8] + 0.15,
            "Pangaea (" + landFractions[5] + ") must have substantially more land than Oceanic (" + landFractions[8] + ")");
    }

    @Test
    void riverBanksHaveGradualShallowTransitionAtLakeContactsDeltasAndBraids() {
        TerrainEngine engine = new TerrainEngine(SEED, allOnSettings());
        // 1. River-lake contact bank near R10 (-240, -1712): must never drop 12 blocks straight down at the grass edge.
        int maxDropR10 = maxShoreDropAround(engine, -240, -1712, 24);
        assertTrue(maxDropR10 <= 3, "River-lake contact near R10 must have gradual bank slope, got maxDrop=" + maxDropR10);

        // 2. River mouth / delta transition near (-232, 2334): must never drop 16 blocks at height==64.
        int maxDropMouth = maxShoreDropAround(engine, -232, 2334, 24);
        assertTrue(maxDropMouth <= 4, "Delta mouth transition must not have a sheer vertical cliff, got maxDrop=" + maxDropMouth);

        // 3. Braided bar reach near (224, 2038): must not produce 4-block vertical checkerboard spikes.
        int maxDropBraid = maxShoreDropAround(engine, 224, 2038, 24);
        assertTrue(maxDropBraid <= 3, "Braided river bank/bars must have smooth shallow margins, got maxDrop=" + maxDropBraid);
    }

    private static TerrainSettings overworldPresetSettings() throws Exception {
        String raw = java.nio.file.Files.readString(
            java.nio.file.Path.of("src/main/resources/data/stratafront_wgo/worldgen/world_preset/overworld.json"));
        JsonObject setJson = com.google.gson.JsonParser.parseString(raw).getAsJsonObject()
            .getAsJsonObject("dimensions").getAsJsonObject("minecraft:overworld")
            .getAsJsonObject("generator").getAsJsonObject("biome_source").getAsJsonObject("settings");
        return TerrainSettings.CODEC.parse(JsonOps.INSTANCE, setJson).getOrThrow();
    }

    @Test
    void riverBankArchetypesProduceVariedSupportedSurfacesAndGentleR10Embankment() throws Exception {
        TerrainEngine engine = new TerrainEngine(SEED, overworldPresetSettings());
        // Verify R10 outer embankment at z=-1720 drops gently (no 3-block vertical wall) and keeps dry rim at 118.
        assertEquals(118, engine.sample(-236, -1720).height(), "R10 containment rim must stay dry at 118");
        int maxStep = 0;
        for (int x = -235; x <= -206; x++) {
            int step = Math.abs(engine.sample(x, -1720).height() - engine.sample(x - 1, -1720).height());
            maxStep = Math.max(maxStep, step);
        }
        assertTrue(maxStep <= 2, "R10 outer embankment must drop gently (<=2 per block), got " + maxStep);

        // Verify multiple distinct bank archetypes appear across different river styles and never leave unsupported gravity blocks.
        java.util.EnumSet<RiverBankHabitat.BankArchetype> seen = java.util.EnumSet.noneOf(RiverBankHabitat.BankArchetype.class);
        int[][] samples = {{-640, 640}, {-640, 832}, {-2688, -5184}, {3136, -1536}, {-384, 1216}, {-256, 2240}, {128, 1984}, {4992, 7584}, {20864, -128}, {-480, 0}};
        for (int[] s : samples) {
            for (int dz = -60; dz <= 60; dz += 12) {
                for (int dx = -60; dx <= 60; dx += 12) {
                    int x = s[0] + dx;
                    int z = s[1] + dz;
                    TerrainEngine.Column col = engine.sample(x, z);
                    if (col.river()) {
                        var style = engine.riverTypeAt(x, z, col);
                        for (double m : new double[]{-0.55, 0.0, 0.55}) {
                            seen.add(RiverBankHabitat.classifyArchetype(engine, SEED, x, z, col, style, m));
                        }
                    } else if (col.waterLevel() < col.height() && col.riverInfluence() >= 0.45) {
                        ColumnBlocks.SurfaceLayer base = new ColumnBlocks.SurfaceLayer(
                            net.minecraft.world.level.block.Blocks.GRASS_BLOCK.defaultBlockState(),
                            net.minecraft.world.level.block.Blocks.DIRT.defaultBlockState(),
                            2
                        );
                        ColumnBlocks.SurfaceLayer layer = RiverBankHabitat.adjust(engine, SEED, col, x, z, base);
                        if (layer.surface().is(net.minecraft.world.level.block.Blocks.SAND)
                            || layer.surface().is(net.minecraft.world.level.block.Blocks.GRAVEL)) {
                            assertFalse(layer.subsoil().is(net.minecraft.world.level.block.Blocks.SAND)
                                || layer.subsoil().is(net.minecraft.world.level.block.Blocks.GRAVEL),
                                "Gravity river bank block placed by RiverBankHabitat must have solid subsoil at (" + x + "," + z + ")");
                        }
                    }
                }
            }
        }
        assertTrue(seen.size() >= 6, "Expected at least 6 distinct river bank archetypes across sample reaches, got " + seen);
    }

    @Test
    void steppeYellowingAppliesSmoothlyInSteppeOnly() {
        TerrainEngine engine = new TerrainEngine(SEED, allOnSettings());
        double steppe = RegionalHabitat.steppeYellowing(engine, SEED, -4128, -4128);
        assertTrue(steppe > 0.35, "Expected noticeable subtle steppe grass yellowing at (-4128,-4128), got " + steppe);

        double tundra = RegionalHabitat.steppeYellowing(engine, SEED, 4992, 7584);
        assertEquals(0.0, tundra, 1e-9, "Tundra must have zero steppe yellowing");

        TerrainEngine legacy = new TerrainEngine(SEED, TerrainSettings.defaults());
        assertEquals(0.0, RegionalHabitat.steppeYellowing(legacy, SEED, -4128, -4128), 1e-9,
            "Disabled regional_identity must never tint steppe grass");
    }

    private static int maxShoreDropAround(TerrainEngine engine, int cx, int cz, int radius) {
        int maxDrop = 0;
        for (int z = cz - radius; z <= cz + radius; z++) {
            for (int x = cx - radius; x <= cx + radius; x++) {
                TerrainEngine.Column c = engine.sample(x, z);
                if (!c.river() || c.waterLevel() <= c.height()) continue;
                for (int[] d : new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
                    TerrainEngine.Column n = engine.sample(x + d[0], z + d[1]);
                    if (n.waterLevel() <= n.height() && !n.underground().present()) {
                        maxDrop = Math.max(maxDrop, n.height() - c.height());
                    }
                }
            }
        }
        return maxDrop;
    }
}
