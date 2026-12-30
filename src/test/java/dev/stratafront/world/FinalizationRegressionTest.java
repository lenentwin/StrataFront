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
        dev.stratafront.testing.StrataTestBootstrap.ensureBootstrapped();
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
    void regionLocateRadiusReaches60kAndFindsDistantDesertRegions() throws Exception {
        assertEquals(60_000, StrataLocateCommand.REGION_MAX_RADIUS);
        TerrainSettings overworld = overworldPresetSettings();
        assertEquals(5, overworld.islandProfile(), "Default StrataFront overworld preset must use Pangaea (5)");
        // Verify on both legacy RC1 landmass (0) and default Pangaea (5)
        for (int profile : new int[]{0, 5}) {
            TerrainEngine engine = new TerrainEngine(SEED, overworld.withOption(WorldOption.ISLAND_PROFILE, profile));

            long t0 = System.nanoTime();
            int[] hamada = StrataLocateCommand.findLandRegion(engine, SEED, 0, 0, RegionalHabitat.Region.HAMADA, () -> false);
            long hamadaMs = (System.nanoTime() - t0) / 1_000_000L;
            assertNotNull(hamada, "HAMADA must be discoverable within 60k blocks (profile=" + profile + ")");
            assertTrue(Math.max(Math.abs(hamada[0]), Math.abs(hamada[2])) <= 60_000);
            assertEquals(RegionalHabitat.Region.HAMADA,
                RegionalHabitat.classify(engine, SEED, hamada[0], hamada[2], engine.sample(hamada[0], hamada[2])));

            long t1 = System.nanoTime();
            int[] sandSea = StrataLocateCommand.findLandRegion(engine, SEED, 0, 0, RegionalHabitat.Region.SAND_SEA, () -> false);
            long sandSeaMs = (System.nanoTime() - t1) / 1_000_000L;
            assertNotNull(sandSea, "SAND_SEA must be discoverable within 60k blocks (profile=" + profile + ")");
            assertTrue(Math.max(Math.abs(sandSea[0]), Math.abs(sandSea[2])) <= 60_000);
            assertEquals(RegionalHabitat.Region.SAND_SEA,
                RegionalHabitat.classify(engine, SEED, sandSea[0], sandSea[2], engine.sample(sandSea[0], sandSea[2])));

            System.out.println("LOCATE_60K p=" + profile + " hamada=(" + hamada[0] + "," + hamada[2] + ") " + hamadaMs
                + "ms sand_sea=(" + sandSea[0] + "," + sandSea[2] + ") " + sandSeaMs + "ms");
        }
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
    void dendriticFloodIsIsotropicConvergentMonotonicAndDeterministic() throws Exception {
        // 1. Flat 121x121 closed basin: verify all cells settled, strict monotonicity, determinism,
        //    near-isotropic 8-direction distribution, and dendritic convergence (high merge count).
        var flood = Class.forName("dev.stratafront.terrain.Drainage").getDeclaredMethod(
            "floodDendritic", long.class, int.class, double.class,
            double[].class, double[].class, double[].class, double[].class, int[].class, int[].class);
        flood.setAccessible(true);
        int side = 121;
        int cells = side * side;
        double spacing = 128.0;
        double[] x = new double[cells], z = new double[cells], raw = new double[cells];
        var rng = new java.util.SplittableRandom(999L);
        for (int j = 0; j < side; j++) {
            for (int i = 0; i < side; i++) {
                int idx = j * side + i;
                x[idx] = i * spacing + rng.nextDouble(-1.0, 1.0) * spacing * 0.25;
                z[idx] = j * spacing + rng.nextDouble(-1.0, 1.0) * spacing * 0.25;
                if (j == 0 && i == 60) raw[idx] = 60.0;
                else if (i == 0 || j == 0 || i == side - 1 || j == side - 1) raw[idx] = 140.0;
                else raw[idx] = 80.0;
            }
        }
        double[] floorA = new double[cells], floorB = new double[cells];
        int[] dnA = new int[cells], dnB = new int[cells], ordA = new int[cells], ordB = new int[cells];
        java.util.Arrays.fill(dnA, -1);
        java.util.Arrays.fill(dnB, -1);
        int visA = (int) flood.invoke(null, 999L, side, spacing, x, z, raw, floorA, dnA, ordA);
        int visB = (int) flood.invoke(null, 999L, side, spacing, x, z, raw, floorB, dnB, ordB);
        assertEquals(cells, visA);
        assertEquals(visA, visB);
        assertArrayEquals(dnA, dnB, "floodDendritic downstream must be bit-deterministic");
        assertArrayEquals(ordA, ordB, "floodDendritic topological order must be bit-deterministic");
        assertArrayEquals(floorA, floorB, "floodDendritic floor must be bit-deterministic");

        int[] hist = new int[9];
        int[] indeg = new int[cells];
        for (int k = 0; k < visA; k++) {
            int c = ordA[k];
            int d = dnA[c];
            if (d < 0) continue;
            assertTrue(floorA[c] > floorA[d], "floor must increase strictly upstream");
            indeg[d]++;
            hist[((d / side) - (c / side) + 1) * 3 + ((d % side) - (c % side) + 1)]++;
        }
        int merges = 0;
        for (int d : indeg) if (d >= 2) merges++;
        assertTrue(merges >= 3000, "Expected strong dendritic convergence (merges >= 3000), got " + merges);
        int diagMin = Math.min(Math.min(hist[0], hist[2]), Math.min(hist[6], hist[8]));
        int diagMax = Math.max(Math.max(hist[0], hist[2]), Math.max(hist[6], hist[8]));
        int cardMin = Math.min(Math.min(hist[1], hist[3]), Math.min(hist[5], hist[7]));
        int cardMax = Math.max(Math.max(hist[1], hist[3]), Math.max(hist[5], hist[7]));
        assertTrue(diagMax <= diagMin * 1.5, "Diagonal D8 directions must be balanced, got min=" + diagMin + " max=" + diagMax);
        assertTrue(cardMax <= cardMin * 1.5, "Cardinal D8 directions must be balanced, got min=" + cardMin + " max=" + cardMax);

        // 2. Real Pangaea seed 999 basin: river_rework=1 eliminates parallel diagonal comb vs legacy river_rework=0.
        TerrainSettings ow = overworldPresetSettings().withAlgorithmVersion(TerrainSettings.V2_ALGORITHM_VERSION);
        TerrainEngine off = new TerrainEngine(999L, ow.withOption(WorldOption.ISLAND_PROFILE, 5).withOption(WorldOption.RIVER_REWORK, 0));
        TerrainEngine on = new TerrainEngine(999L, ow.withOption(WorldOption.ISLAND_PROFILE, 5).withOption(WorldOption.RIVER_REWORK, 1));
        int combOff = countDiagonalComb(off, 160, 12800);
        int combOn = countDiagonalComb(on, 160, 12800);
        assertTrue(combOn * 2 < combOff, "Dendritic routing must cut parallel comb by >2x on p=5 s=999: OFF=" + combOff + " ON=" + combOn);
    }

    private static int countDiagonalComb(TerrainEngine eng, int n, int span) {
        boolean[][] wet = new boolean[n][n];
        for (int gz = 0; gz < n; gz++) {
            int wz = -span / 2 + gz * span / n;
            for (int gx = 0; gx < n; gx++) {
                int wx = -span / 2 + gx * span / n;
                TerrainEngine.Column c = eng.sample(wx, wz);
                if (c.river() && c.waterLevel() > c.height()) wet[gz][gx] = true;
            }
        }
        int comb = 0;
        for (int z = 2; z < n - 2; z++) {
            for (int x = 2; x < n - 2; x++) {
                if (!wet[z][x]) continue;
                boolean b45 = wet[z - 1][x + 1] && wet[z + 1][x - 1];
                boolean b135 = wet[z + 1][x + 1] && wet[z - 1][x - 1];
                if (b45 && !wet[z + 1][x + 1] && !wet[z - 1][x - 1]) {
                    for (int off = 2; off <= 8; off++) {
                        if (z + off + 1 < n && x + off + 1 < n && wet[z + off][x + off] && wet[z + off - 1][x + off + 1]) { comb++; break; }
                    }
                }
                if (b135 && !wet[z - 1][x + 1] && !wet[z + 1][x - 1]) {
                    for (int off = 2; off <= 8; off++) {
                        if (z - off - 1 >= 0 && x + off + 1 < n && wet[z - off][x + off] && wet[z - off + 1][x + off + 1]) { comb++; break; }
                    }
                }
            }
        }
        return comb;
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
        // Test on the default Pangaea overworld preset (island_profile=5) using dynamically located river reaches.
        TerrainEngine engine = new TerrainEngine(SEED, overworldPresetSettings());
        java.util.EnumSet<RiverBankHabitat.BankArchetype> seen = java.util.EnumSet.noneOf(RiverBankHabitat.BankArchetype.class);
        int checkedBanks = 0;
        for (RiverMorphology.Type wanted : RiverMorphology.Type.values()) {
            int[] hit = StrataLocateCommand.findRiverStyle(engine, 0, 0, wanted, () -> false);
            if (hit == null) continue;
            // Verify open non-cliff bank drop around the discovered river reach stays gradual (skip steep gorge/portal walls).
            int drop = maxOpenBankDropAround(engine, hit[0], hit[2], 24);
            assertTrue(drop <= 4, "Discovered " + wanted + " open river bank at (" + hit[0] + "," + hit[2] + ") must stay gradual, got drop=" + drop);
            for (int dz = -48; dz <= 48; dz += 8) {
                for (int dx = -48; dx <= 48; dx += 8) {
                    int x = hit[0] + dx;
                    int z = hit[2] + dz;
                    TerrainEngine.Column col = engine.sample(x, z);
                    if (col.river()) {
                        var style = engine.riverTypeAt(x, z, col);
                        for (double m : new double[]{-0.55, 0.0, 0.55}) {
                            seen.add(RiverBankHabitat.classifyArchetype(engine, SEED, x, z, col, style, m));
                        }
                    } else if (col.waterLevel() < col.height() && col.riverInfluence() >= 0.45) {
                        checkedBanks++;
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
        assertTrue(checkedBanks > 0, "Expected to inspect dry river bank columns around located reaches");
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

    private static int maxOpenBankDropAround(TerrainEngine engine, int cx, int cz, int radius) {
        int maxDrop = 0;
        for (int z = cz - radius; z <= cz + radius; z++) {
            for (int x = cx - radius; x <= cx + radius; x++) {
                TerrainEngine.Column c = engine.sample(x, z);
                if (!c.river() || c.waterLevel() <= c.height()) continue;
                for (int[] d : new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
                    TerrainEngine.Column n = engine.sample(x + d[0], z + d[1]);
                    if (n.waterLevel() <= n.height() && !n.underground().present() && n.slope() <= 0.45 && n.coastalDrop() <= 4.0) {
                        maxDrop = Math.max(maxDrop, n.height() - c.height());
                    }
                }
            }
        }
        return maxDrop;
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

    @Test
    void regionalBiomeBalanceReducesPlainsMonopolyWithoutForestMonopolyOrInvalidTransitions() throws Exception {
        long seed = -1350236664383810917L;
        TerrainSettings ow = overworldPresetSettings();
        TerrainEngine on = new TerrainEngine(seed, ow);
        TerrainEngine off = new TerrainEngine(seed, ow.withOption(WorldOption.REGIONAL_IDENTITY, 0));

        int grid = 80;
        int step = 448;
        int half = (grid * step) / 2;
        int landOn = 0, plainsOn = 0, forestOn = 0, landOff = 0, plainsOff = 0;
        BiomeKind[][] map = new BiomeKind[grid][grid];
        for (int gz = 0; gz < grid; gz++) {
            int wz = gz * step - half;
            for (int gx = 0; gx < grid; gx++) {
                int wx = gx * step - half;
                TerrainEngine.Column cOn = on.sample(wx, wz);
                TerrainEngine.Column cOff = off.sample(wx, wz);
                map[gz][gx] = cOn.biome();
                if (cOn.height() > 63 && !cOn.river() && !cOn.lake() && cOn.biome() != BiomeKind.BEACH && cOn.biome() != BiomeKind.STONY_SHORE) {
                    landOn++;
                    if (cOn.biome() == BiomeKind.PLAINS) plainsOn++;
                    if (cOn.biome() == BiomeKind.FOREST || cOn.biome() == BiomeKind.BIRCH_FOREST
                        || cOn.biome() == BiomeKind.DARK_FOREST || cOn.biome() == BiomeKind.TAIGA
                        || cOn.biome() == BiomeKind.SHIELD || cOn.biome() == BiomeKind.JUNGLE) {
                        forestOn++;
                    }
                }
                if (cOff.height() > 63 && !cOff.river() && !cOff.lake() && cOff.biome() != BiomeKind.BEACH && cOff.biome() != BiomeKind.STONY_SHORE) {
                    landOff++;
                    if (cOff.biome() == BiomeKind.PLAINS) plainsOff++;
                }
            }
        }
        double plainsOnPct = 100.0 * plainsOn / Math.max(1, landOn);
        double plainsOffPct = 100.0 * plainsOff / Math.max(1, landOff);
        double forestOnPct = 100.0 * forestOn / Math.max(1, landOn);
        assertTrue(plainsOnPct < plainsOffPct - 12.0,
            "Expected regional_identity=1 to cut plains dominance by >12pp: off=" + plainsOffPct + "% on=" + plainsOnPct + "%");
        assertTrue(plainsOnPct >= 15.0 && plainsOnPct <= 42.0,
            "Expected balanced plains share (15..42%), got " + plainsOnPct + "%");
        assertTrue(forestOnPct <= 45.0,
            "Must not replace plains monopoly with forest monopoly, got forest=" + forestOnPct + "%");

        // Zero unphysical desert/badlands <-> snowy transitions
        int bad = 0;
        for (int gz = 0; gz < grid; gz++) {
            for (int gx = 0; gx < grid; gx++) {
                BiomeKind a = map[gz][gx];
                if (gx + 1 < grid && isInvalidClimateJump(a, map[gz][gx + 1])) bad++;
                if (gz + 1 < grid && isInvalidClimateJump(a, map[gz + 1][gx])) bad++;
            }
        }
        assertEquals(0, bad, "Unexpected unphysical hot-dry <-> snowy biome transitions: " + bad);
    }

    @Test
    void riverBarsAndBanksHaveNoCheckerboardPillarShreddingAndStayNavigable() throws Exception {
        TerrainSettings ow = overworldPresetSettings();
        // Verify live v4 river channels/banks on seed -1350236664383810917L (old v2 spots moved into lake/highlands
        // after v4 hydrology + non-folding organic lake shores) AND preserve legacy v2 guard at the historical spots.
        assertRiverBarsSmoothAndNavigable(
            new TerrainEngine(-1350236664383810917L, ow),
            new int[][]{{1484, 2092}, {1400, 2136}, {4364, 3868}, {4652, 4060}, {4902, 3876}}
        );
        assertRiverBarsSmoothAndNavigable(
            new TerrainEngine(-1350236664383810917L, ow.withAlgorithmVersion(TerrainSettings.V2_ALGORITHM_VERSION)),
            new int[][]{{3328, 2128}, {2816, 2192}, {1152, 2384}, {1424, 2384}, {1120, 2400}}
        );
    }

    private static void assertRiverBarsSmoothAndNavigable(TerrainEngine engine, int[][] spots) {
        int isolatedPillars = 0;
        int grid2x2Hits = 0;
        int solidBarCells = 0;
        int navigableWaterCells = 0;

        for (int[] spot : spots) {
            int r = 24;
            int size = 2 * r + 1;
            boolean[][] dry = new boolean[size][size];
            boolean[][] wet = new boolean[size][size];
            boolean[][] inRiver = new boolean[size][size];
            for (int dz = -r; dz <= r; dz++) {
                for (int dx = -r; dx <= r; dx++) {
                    TerrainEngine.Column c = engine.sample(spot[0] + dx, spot[1] + dz);
                    int iz = dz + r, ix = dx + r;
                    boolean isWet = c.waterLevel() > c.height();
                    wet[iz][ix] = isWet;
                    dry[iz][ix] = !isWet;
                    inRiver[iz][ix] = c.riverInfluence() > 0.25;
                    if (isWet && c.river() && c.waterLevel() - c.height() >= 2) {
                        navigableWaterCells++;
                    }
                }
            }
            for (int iz = 1; iz < size - 2; iz++) {
                for (int ix = 1; ix < size - 2; ix++) {
                    if (!inRiver[iz][ix] || !dry[iz][ix]) continue;
                    boolean allFourWet = wet[iz - 1][ix] && wet[iz + 1][ix] && wet[iz][ix - 1] && wet[iz][ix + 1];
                    if (allFourWet) isolatedPillars++;
                    // Exact signature of 2x2 phase thinning: dry at (0,0), (2,0), (0,2) with wet gaps at (1,0), (0,1), (1,1)
                    if (dry[iz][ix + 2] && dry[iz + 2][ix] && wet[iz][ix + 1] && wet[iz + 1][ix] && wet[iz + 1][ix + 1]) {
                        grid2x2Hits++;
                    }
                    int dryNbrs = (dry[iz - 1][ix] ? 1 : 0) + (dry[iz + 1][ix] ? 1 : 0)
                        + (dry[iz][ix - 1] ? 1 : 0) + (dry[iz][ix + 1] ? 1 : 0);
                    if (dryNbrs >= 2) solidBarCells++;
                }
            }
        }
        assertEquals(0, grid2x2Hits, "2x2 pillar shredding grid detected on river banks/bars: hits=" + grid2x2Hits
            + " isolatedPillars=" + isolatedPillars);
        assertTrue(isolatedPillars <= 2, "Too many isolated 1x1 dry pillars inside river water: " + isolatedPillars);
        assertTrue(solidBarCells > 200, "Expected solid smooth bank/bar terrain alongside rivers, got " + solidBarCells);
        assertTrue(navigableWaterCells > 200, "Expected open >=2-block deep navigable river channel, got " + navigableWaterCells);
    }

    @Test
    void riverBankSlopesHaveNoPieSliceCausticDiscontinuities() throws Exception {
        TerrainSettings ow = overworldPresetSettings();
        TerrainEngine engine = new TerrainEngine(-1350236664383810917L, ow);
        // Exact medial-axis / variable-width caustic locations that previously tore 4..10 block vertical pie-slice cliffs:
        int[][] spots = {
            {4902, 3876}, {4866, 4176}, {4398, 3720}, {4560, 3894}, {5304, 3942}, {5304, 3936}
        };
        int maxDryJump = 0;
        int checkedPairs = 0;
        for (int[] spot : spots) {
            for (int dz = -8; dz <= 8; dz++) {
                for (int dx = -8; dx <= 8; dx++) {
                    int wx = spot[0] + dx, wz = spot[1] + dz;
                    TerrainEngine.Column c0 = engine.sample(wx, wz);
                    if (c0.waterLevel() > c0.height() || c0.underground().present() || c0.slope() >= 0.6) continue;
                    for (int[] d : new int[][]{{1, 0}, {0, 1}}) {
                        TerrainEngine.Column c1 = engine.sample(wx + d[0], wz + d[1]);
                        if (c1.waterLevel() > c1.height() || c1.underground().present() || c1.slope() >= 0.6) continue;
                        checkedPairs++;
                        maxDryJump = Math.max(maxDryJump, Math.abs(c0.height() - c1.height()));
                    }
                }
            }
        }
        assertTrue(checkedPairs > 1000, "Expected >1000 checked dry bank pairs, got " + checkedPairs);
        assertTrue(maxDryJump <= 2, "Pie-slice river bank discontinuity detected: max 1-block jump=" + maxDryJump);

        // Also guard representative meander/mouth/braided corridors across additional seeds.
        long[] extraSeeds = {-7282931717569368816L, 42L};
        int[][][] extraSpots = {
            {{-214, -1626}, {-640, 640}, {128, 1984}, {-256, 2240}},
            {{3706, 28431}, {3976, 5979}}
        };
        int extraPairs = 0;
        int extraMaxJump = 0;
        for (int s = 0; s < extraSeeds.length; s++) {
            TerrainEngine extraEngine = new TerrainEngine(extraSeeds[s], ow);
            for (int[] spot : extraSpots[s]) {
                for (int dz = -6; dz <= 6; dz++) {
                    for (int dx = -6; dx <= 6; dx++) {
                        int wx = spot[0] + dx, wz = spot[1] + dz;
                        TerrainEngine.Column c0 = extraEngine.sample(wx, wz);
                        if (c0.waterLevel() > c0.height() || c0.underground().present() || c0.slope() >= 0.6) continue;
                        for (int[] d : new int[][]{{1, 0}, {0, 1}}) {
                            TerrainEngine.Column c1 = extraEngine.sample(wx + d[0], wz + d[1]);
                            if (c1.waterLevel() > c1.height() || c1.underground().present() || c1.slope() >= 0.6) continue;
                            extraPairs++;
                            extraMaxJump = Math.max(extraMaxJump, Math.abs(c0.height() - c1.height()));
                        }
                    }
                }
            }
        }
        assertTrue(extraPairs > 200, "Expected >200 extra multi-seed dry bank pairs, got " + extraPairs);
        assertTrue(extraMaxJump <= 2, "Multi-seed river bank discontinuity detected: max 1-block jump=" + extraMaxJump);
    }

    private static boolean isInvalidClimateJump(BiomeKind a, BiomeKind b) {
        boolean aHot = a == BiomeKind.DESERT || a == BiomeKind.BADLANDS || a == BiomeKind.WOODED_BADLANDS;
        boolean bHot = b == BiomeKind.DESERT || b == BiomeKind.BADLANDS || b == BiomeKind.WOODED_BADLANDS;
        boolean aSnow = a == BiomeKind.SNOWY_PLAINS || a == BiomeKind.SNOWY_TAIGA || a == BiomeKind.FROZEN_PEAKS;
        boolean bSnow = b == BiomeKind.SNOWY_PLAINS || b == BiomeKind.SNOWY_TAIGA || b == BiomeKind.FROZEN_PEAKS;
        return (aHot && bSnow) || (bHot && aSnow);
    }
}
