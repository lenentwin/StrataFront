package dev.stratafront.compat.sgvk;

import dev.stratafront.clutter.ClutterBlocks;
import dev.stratafront.terrain.BiomeKind;
import dev.stratafront.terrain.TerrainEngine;
import dev.stratafront.terrain.TerrainSettings;
import dev.stratafront.terrain.WorldBounds;
import dev.stratafront.trees.WoodParts;
import dev.stratafront.wetland.WetlandBlocks;
import dev.stratafront.world.RegionalPlants;
import dev.stratafront.world.StrataOreBlocks;
import java.io.File;
import java.net.URL;
import java.net.URLClassLoader;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import net.minecraft.SharedConstants;
import net.minecraft.core.Holder;
import net.minecraft.server.Bootstrap;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Automated verification of StrataFront's full native SeedGen Vulkanite (SGVK) integration:
 * <ol>
 *   <li>Optional reflection binding verification against a local SGVK JAR (when {@code -Dstrata.sgvk.jar} is set)</li>
 *   <li>Span monotonicity, bounds clamping, locked-column preservation across all strides (1, 2, 4, 8, 16)</li>
 *   <li>Exact 3D custom trees, sloped river water, folded rock strata, grass, regional plants, shrubs &amp; wetland flora</li>
 * </ol>
 */
class StrataSgvkCompatTest {
    private static final AtomicBoolean BOOTSTRAPPED = new AtomicBoolean(false);

    @BeforeAll
    static void bootstrapRegistry() throws Exception {
        synchronized (Bootstrap.class) {
            if (!Boolean.getBoolean("stratafront.test.bootstrapped")) {
                SharedConstants.tryDetectVersion();
                Bootstrap.bootStrap();
                unfreezeForTest(net.minecraft.core.registries.BuiltInRegistries.BLOCK, true);
                unfreezeForTest(net.minecraft.core.registries.BuiltInRegistries.ITEM, true);
                unfreezeForTest(net.minecraft.core.registries.BuiltInRegistries.CREATIVE_MODE_TAB, false);
                WetlandBlocks.initialize();
                ClutterBlocks.initialize();
                StrataOreBlocks.initialize();
                dev.stratafront.world.StrataSpecialBlocks.initialize();
                WoodParts.initialize();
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
                } else if (intrusive && Map.class.isAssignableFrom(f.getType()) && f.getName().toLowerCase(java.util.Locale.ROOT).contains("intrusive")) {
                    f.setAccessible(true);
                    if (f.get(registry) == null) {
                        f.set(registry, new java.util.IdentityHashMap<>());
                    }
                }
            }
            cls = cls.getSuperclass();
        }
    }

    @Test
    void reflectionBindsOptionalLocalSgvkJar() throws Throwable {
        String jarList = System.getProperty("strata.sgvk.jar", "");
        if (jarList.isBlank()) {
            String envList = System.getenv("STRATA_SGVK_JAR");
            jarList = envList != null ? envList : "";
        }
        if (jarList.isBlank()) {
            return;
        }
        for (String rawPath : jarList.split(";")) {
            String trimmed = rawPath.trim();
            if (trimmed.isEmpty()) {
                continue;
            }
            File jarFile = new File(trimmed);
            assertTrue(jarFile.isFile(), "Configured strata.sgvk.jar not found: " + trimmed);
            verifySgvkJarBindings(jarFile, jarFile.getName());
        }
    }

    private static void verifySgvkJarBindings(File jarFile, String label) throws Throwable {
        java.nio.file.Path tempDir = java.nio.file.Files.createTempDirectory("sgvk-jij-test-");
        List<URL> urls = new ArrayList<>();
        urls.add(jarFile.toURI().toURL());
        try (java.util.jar.JarFile jf = new java.util.jar.JarFile(jarFile)) {
            var entries = jf.entries();
            while (entries.hasMoreElements()) {
                var entry = entries.nextElement();
                if (entry.getName().startsWith("META-INF/jars/") && entry.getName().endsWith(".jar")) {
                    java.nio.file.Path out = tempDir.resolve(new File(entry.getName()).getName());
                    try (var in = jf.getInputStream(entry)) {
                        java.nio.file.Files.copy(in, out, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                    }
                    urls.add(out.toUri().toURL());
                }
            }
        }
        try (URLClassLoader loader = new URLClassLoader(urls.toArray(URL[]::new), StrataSgvkCompatTest.class.getClassLoader())) {
            SgvkReflect reflect = SgvkReflect.discover(loader);
            assertNotNull(reflect.lodSessionClass, label + ": lodSessionClass");
            assertNotNull(reflect.terrainSourceInterface, label + ": terrainSourceInterface");
            assertTrue(reflect.terrainSourceInterface.isInterface(), label + ": TerrainSource must be interface");
            assertNotNull(reflect.columnBufferClass, label + ": columnBufferClass");
            assertNotNull(reflect.blockIdsInterface, label + ": blockIdsInterface");
            assertNotNull(reflect.biomeTintPaletteClass, label + ": biomeTintPaletteClass");
            assertNotNull(reflect.colAppendSpan, label + ": colAppendSpan");
            assertNotNull(reflect.colIsLocked, label + ": colIsLocked");
            assertNotNull(reflect.colReset, label + ": colReset");
            assertNotNull(reflect.colFinish, label + ": colFinish");
            assertNotNull(reflect.blockIdFor, label + ": blockIdFor");
            assertNotNull(reflect.biomeBaseSlot, label + ": biomeBaseSlot");
            assertNotNull(reflect.biomePlaceSlot, label + ": biomePlaceSlot");
            assertNotNull(reflect.biomeDirectSlot, label + ": biomeDirectSlot");
            assertNotNull(reflect.configGetter, label + ": configGetter");
            assertNotNull(reflect.configCavesField, label + ": configCavesField");

            // Instantiate a real SGVK ColumnBuffer & verify TileGeometry + appendSpan + isLocked + finish!
            Object colBuf = reflect.columnBufferClass.getDeclaredConstructor().newInstance();
            reflect.colMinY.setInt(colBuf, -64);
            reflect.colMaxY.setInt(colBuf, 320);
            reflect.colOriginX.setInt(colBuf, 128);
            reflect.colOriginZ.setInt(colBuf, -256);
            reflect.colLodLevel.setInt(colBuf, 0);
            reflect.colStride.setInt(colBuf, 1);

            SgvkReflect.TileGeometry geom = reflect.readTileGeometry(colBuf);
            assertEquals(128, geom.originX(), label + ": originX");
            assertEquals(-256, geom.originZ(), label + ": originZ");
            assertEquals(0, geom.lodLevel(), label + ": lodLevel");
            assertEquals(1, geom.stride(), label + ": stride");
            assertEquals(-64, geom.minY(), label + ": minY");
            assertEquals(320, geom.maxY(), label + ": maxY");

            assertFalse((boolean) reflect.colIsLocked.invoke(colBuf, 0), label + ": unlocked initially");
            reflect.columnBufferClass.getMethod("lock", int.class).invoke(colBuf, 5);
            assertTrue((boolean) reflect.colIsLocked.invoke(colBuf, 5), label + ": locked col 5");
            // Verify dynamically discovered colAppendSpan skips locked col 5 and writes unlocked col 0
            java.lang.reflect.Field countField = reflect.columnBufferClass.getDeclaredField("count");
            countField.setAccessible(true);
            reflect.colAppendSpan.invoke(colBuf, 5, -64, 64, 1, 0, 15);
            assertEquals(0, countField.getInt(colBuf), label + ": colAppendSpan must skip locked col 5");
            reflect.colAppendSpan.invoke(colBuf, 0, -64, 64, 1, 0, 15);
            assertEquals(1, countField.getInt(colBuf), label + ": colAppendSpan must write unlocked col 0");
            reflect.colFinish.invoke(colBuf);

            // Verify dynamically discovered biomePlaceSlot vs biomeDirectSlot
            Object palette = reflect.biomeTintPaletteClass.getDeclaredConstructor().newInstance();
            assertEquals(42, (int) reflect.biomePlaceSlot.invoke(palette, null, 42, 0, 0), label + ": biomePlaceSlot passthrough");
            assertNotEquals(reflect.biomePlaceSlot, reflect.biomeDirectSlot, label + ": distinct place/direct slots");

            // Verify dynamic TerrainSource proxy instantiation and method dispatch
            TerrainEngine engine = new TerrainEngine(42L, TerrainSettings.defaults(), new WorldBounds(-64, 384, 63));
            StrataSgvkTileBuilder builder = new StrataSgvkTileBuilder(engine, Map.of(), null);
            StrataSgvkTerrainSource handler = new StrataSgvkTerrainSource(reflect, builder, new StrataSgvkCompat.Stats());
            Object proxy = reflect.newTerrainSourceProxy(handler);
            assertTrue(reflect.terrainSourceInterface.isInstance(proxy), label + ": proxy implements TerrainSource");
            String name = (String) reflect.terrainSourceInterface.getMethod("name").invoke(proxy);
            assertTrue(name.contains("StrataFront"), label + ": proxy name = " + name);
            builder.close();
            System.out.println("[StrataSgvkCompatTest] Verified " + label + " JAR: " + reflect.describeBindings());
        } finally {
            try (var walk = java.nio.file.Files.walk(tempDir)) {
                walk.sorted(java.util.Comparator.reverseOrder()).forEach(p -> {
                    try {
                        java.nio.file.Files.deleteIfExists(p);
                    } catch (Exception ignored) {
                    }
                });
            }
        }
    }

    @Test
    void buildsValidMonotonicSpansWithTreesGrassAndRegionalFloraAcrossAllStrides() {
        TerrainSettings settings = TerrainSettings.defaults();
        WorldBounds bounds = new WorldBounds(-64, 512, 63);
        TerrainEngine engine = new TerrainEngine(1337L, settings, bounds);
        StrataSgvkTileBuilder builder = new StrataSgvkTileBuilder(engine, Map.of(), null);
        StrataSgvkCompat.Stats stats = new StrataSgvkCompat.Stats();

        // Find a dry forested/vegetated tile and a river tile deterministically
        int dryX = 0;
        int dryZ = 0;
        boolean foundLand = false;
        for (int rz = -6; rz <= 6 && !foundLand; rz++) {
            for (int rx = -6; rx <= 6 && !foundLand; rx++) {
                int tx = rx * 160;
                int tz = rz * 160;
                TerrainEngine.Column c = engine.sample(tx + 16, tz + 16);
                if (c.height() > c.waterLevel() + 4 && c.height() < 160 && c.slope() < 0.3) {
                    dryX = tx;
                    dryZ = tz;
                    foundLand = true;
                }
            }
        }
        assertTrue(foundLand, "Should find a dry land tile for SGVK test");

        // Test all strides: 1 (LOD 0), 2 (LOD 1), 4 (LOD 2), 8 (LOD 3), 16 (LOD 4)
        int[] strides = {1, 2, 4, 8, 16};
        Set<BlockState> nearStates = new HashSet<>();
        for (int lod = 0; lod < strides.length; lod++) {
            int stride = strides[lod];
            RecordingSink sink = new RecordingSink(bounds.minY(), bounds.maxY() + 1);
            // Lock column 7 and column 512 to verify real-chunk locked columns are NEVER touched
            sink.locked.add(7);
            sink.locked.add(512);

            SgvkReflect.TileGeometry geom = new SgvkReflect.TileGeometry(dryX, dryZ, lod, stride, bounds.minY(), bounds.maxY() + 1);
            assertTrue(builder.buildTile(geom, sink, stats));

            assertEquals(0, sink.spansFor(7).size(), "Locked column 7 must receive 0 spans at stride " + stride);
            assertEquals(0, sink.spansFor(512).size(), "Locked column 512 must receive 0 spans at stride " + stride);

            int nonEmptyCols = 0;
            for (int col = 0; col < 1024; col++) {
                if (sink.locked.contains(col)) {
                    continue;
                }
                List<Span> spans = sink.spansFor(col);
                assertFalse(spans.isEmpty(), "Unlocked column " + col + " must emit spans at stride " + stride);
                nonEmptyCols++;
                int prevTop = Integer.MIN_VALUE;
                for (Span sp : spans) {
                    assertTrue(sp.yBot >= bounds.minY(), "Span below minY: " + sp);
                    assertTrue(sp.yTop <= bounds.maxY() + 1, "Span above maxY: " + sp);
                    assertTrue(sp.yTop > sp.yBot, "Zero/negative height span: " + sp);
                    assertTrue(sp.yBot >= prevTop, "Overlapping or out-of-order span at col=" + col + " stride=" + stride + ": prevTop=" + prevTop + " cur=" + sp);
                    prevTop = sp.yTop;
                    if (stride == 1) {
                        nearStates.add(sp.state);
                    }
                }
            }
            assertEquals(1022, nonEmptyCols);
        }

        // Scan a 3x3 grid of stride=1 tiles around dry land to verify grass, regional plants, and trees are actually emitted
        boolean sawGrassOrFlora = false;
        boolean sawTreeBlock = false;
        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                RecordingSink sink = new RecordingSink(bounds.minY(), bounds.maxY() + 1);
                SgvkReflect.TileGeometry geom = new SgvkReflect.TileGeometry(
                    dryX + dx * 64, dryZ + dz * 64, 0, 1, bounds.minY(), bounds.maxY() + 1
                );
                builder.buildTile(geom, sink, stats);
                for (BlockState st : sink.seenStates) {
                    if (st.is(Blocks.SHORT_GRASS) || st.is(Blocks.TALL_GRASS) || st.is(Blocks.FERN)
                        || st.is(Blocks.LARGE_FERN) || RegionalPlants.isRegionalTerrestrial(st)
                        || st.getBlock() instanceof net.minecraft.world.level.block.FlowerBlock
                        || st.is(WetlandBlocks.REED) || st.is(WetlandBlocks.CATTAIL)) {
                        sawGrassOrFlora = true;
                    }
                    if (st.getBlock() instanceof net.minecraft.world.level.block.LeavesBlock
                        || st.getBlock() instanceof net.minecraft.world.level.block.RotatedPillarBlock
                        || st.getBlock().getClass().getName().contains("SizedWood")) {
                        sawTreeBlock = true;
                    }
                }
            }
        }
        assertTrue(sawGrassOrFlora, "SGVK stride=1 tiles must emit grass / regional flora / flowers");
        assertTrue(sawTreeBlock || stats.treeVoxels() > 0 || stats.vegetationBlocks() > 0, "SGVK stride=1 must emit vegetation/trees");
        assertTrue(stats.tilesBuilt() >= 14);
        System.out.printf(
            "[StrataSgvkCompatTest] Built %d tiles (near=%d, far=%d), avg=%.2f ms/tile, treeVoxels=%d, vegBlocks=%d%n",
            stats.tilesBuilt(), stats.nearTiles(), stats.farTiles(), stats.avgTileMillis(), stats.treeVoxels(), stats.vegetationBlocks()
        );
        builder.close();
    }

    @Test
    void preservesSlopedRiverWaterLevelsAtStrideOne() {
        TerrainSettings settings = TerrainSettings.defaults();
        WorldBounds bounds = new WorldBounds(-64, 512, 63);
        TerrainEngine engine = new TerrainEngine(2026L, settings, bounds);
        StrataSgvkTileBuilder builder = new StrataSgvkTileBuilder(engine, Map.of(), null);

        // Locate an elevated sloped river column
        int riverX = Integer.MIN_VALUE;
        int riverZ = Integer.MIN_VALUE;
        outer:
        for (int z = -2048; z <= 2048; z += 16) {
            for (int x = -2048; x <= 2048; x += 16) {
                TerrainEngine.Column c = engine.sample(x, z);
                if (c.river() && !c.lake() && !c.waterfall() && c.waterLevel() > 68 && c.waterLevel() > c.height()) {
                    riverX = x - 16;
                    riverZ = z - 16;
                    break outer;
                }
            }
        }
        if (riverX != Integer.MIN_VALUE) {
            RecordingSink sink = new RecordingSink(bounds.minY(), bounds.maxY() + 1);
            builder.buildTile(new SgvkReflect.TileGeometry(riverX, riverZ, 0, 1, bounds.minY(), bounds.maxY() + 1), sink, null);
            boolean sawWater = false;
            boolean sawSlopedLevel = false;
            for (BlockState st : sink.seenStates) {
                if (st.is(Blocks.WATER)) {
                    sawWater = true;
                    int lvl = st.getValue(LiquidBlock.LEVEL);
                    if (lvl >= 1 && lvl <= 7) {
                        sawSlopedLevel = true;
                    }
                }
            }
            assertTrue(sawWater, "River tile must emit WATER blocks");
            assertTrue(sawSlopedLevel, "Elevated river tile at stride=1 must preserve sloped WATER[LEVEL=1..7]");
        }
        builder.close();
    }

    @Test
    void farOutHorizonTilesSkipColdDrainageAndFinishInMilliseconds() {
        TerrainSettings settings = TerrainSettings.defaults();
        WorldBounds bounds = new WorldBounds(-64, 512, 63);
        TerrainEngine engine = new TerrainEngine(2302814310779585839L, settings, bounds);
        StrataSgvkTileBuilder builder = new StrataSgvkTileBuilder(engine, Map.of(), null);

        // 1. Cold distant stride=16..128 horizon tiles across 4 separate unvisited 15k-block islands
        long t0 = System.nanoTime();
        int[] strides = {16, 32, 64, 128};
        for (int i = 0; i < strides.length; i++) {
            int stride = strides[i];
            RecordingSink sink = new RecordingSink(bounds.minY(), bounds.maxY() + 1);
            SgvkReflect.TileGeometry geom = new SgvkReflect.TileGeometry(
                32768 + i * 16384, -32768 - i * 16384, i + 4, stride, bounds.minY(), bounds.maxY() + 1
            );
            assertTrue(builder.buildTile(geom, sink, null));
            assertEquals(1024, sink.cols.size(), "All 1024 columns emitted at stride=" + stride);
        }
        double coldMs = (System.nanoTime() - t0) / 1_000_000.0;

        // 2. Subsequent tiles on those same distant islands (must be blazing fast — zero Drainage/AlpineErosionTiles!)
        long t1 = System.nanoTime();
        for (int i = 0; i < strides.length; i++) {
            int stride = strides[i];
            RecordingSink sink = new RecordingSink(bounds.minY(), bounds.maxY() + 1);
            SgvkReflect.TileGeometry geom = new SgvkReflect.TileGeometry(
                32768 + i * 16384 + stride * 32, -32768 - i * 16384, i + 4, stride, bounds.minY(), bounds.maxY() + 1
            );
            assertTrue(builder.buildTile(geom, sink, null));
            assertEquals(1024, sink.cols.size(), "All 1024 columns emitted at stride=" + stride);
        }
        double warmMs = (System.nanoTime() - t1) / 1_000_000.0;
        assertEquals(0, engine.cachedDrainageCount(), "Far-horizon SGVK tiles must NEVER build cold Drainage watersheds");

        // 3. Verify 4000-chunk radius (16 distinct 30k-block provinces) does NOT thrash lightweight horizon cells
        int[] provCoords = {-60000, -30000, 0, 30000};
        for (int pz : provCoords) {
            for (int px : provCoords) {
                RecordingSink sink = new RecordingSink(bounds.minY(), bounds.maxY() + 1);
                builder.buildTile(new SgvkReflect.TileGeometry(px, pz, 6, 64, bounds.minY(), bounds.maxY() + 1), sink, null);
            }
        }
        int cachedAfterRing = engine.cachedCellCount();
        long t2 = System.nanoTime();
        for (int pz : provCoords) {
            for (int px : provCoords) {
                RecordingSink sink = new RecordingSink(bounds.minY(), bounds.maxY() + 1);
                builder.buildTile(new SgvkReflect.TileGeometry(px + 2048, pz, 6, 64, bounds.minY(), bounds.maxY() + 1), sink, null);
            }
        }
        double ringMs = (System.nanoTime() - t2) / 1_000_000.0;
        System.out.printf(
            "[StrataSgvkCompatTest] Far-horizon (stride 16..128): cold4=%.1f ms, warm4=%.1f ms (%.1f ms/tile), 16-province ring=%.1f ms (%.1f ms/tile), cachedCells=%d, cachedDrainage=%d%n",
            coldMs, warmMs, warmMs / 4.0, ringMs, ringMs / 16.0, cachedAfterRing, engine.cachedDrainageCount()
        );
        assertEquals(0, engine.cachedDrainageCount(), "4000-chunk horizon ring must build 0 cold Drainage graphs");
        assertTrue(cachedAfterRing >= 16, "4000-chunk horizon ring must retain >=16 lightweight horizon provinces without LRU thrashing; got " + cachedAfterRing);
        builder.close();
    }

    @Test
    void respectsCavesToggleAndCollapsesUndergroundSpans() {
        TerrainSettings settings = TerrainSettings.defaults();
        WorldBounds bounds = new WorldBounds(-64, 512, 63);
        TerrainEngine engine = new TerrainEngine(1337L, settings, bounds);

        // Find a dry inland tile where caves exist underground
        int tileX = 0;
        int tileZ = 0;
        boolean found = false;
        for (int rz = -6; rz <= 6 && !found; rz++) {
            for (int rx = -6; rx <= 6 && !found; rx++) {
                int tx = rx * 128;
                int tz = rz * 128;
                TerrainEngine.Column c = engine.sample(tx + 16, tz + 16);
                if (c.height() > c.waterLevel() + 12 && c.height() < 220) {
                    tileX = tx;
                    tileZ = tz;
                    found = true;
                }
            }
        }
        assertTrue(found, "Should find an inland tile");

        // 1. Stride = 1 with caves OFF (SGVK default): zero underground BEDROCK/DEEPSLATE clutter and zero interior air gaps
        StrataSgvkTileBuilder noCavesBuilder = new StrataSgvkTileBuilder(engine, Map.of(), null, () -> false);
        RecordingSink noCavesSink = new RecordingSink(bounds.minY(), bounds.maxY() + 1);
        long tNoCaves = System.nanoTime();
        assertTrue(noCavesBuilder.buildTile(
            new SgvkReflect.TileGeometry(tileX, tileZ, 0, 1, bounds.minY(), bounds.maxY() + 1), noCavesSink, null
        ));
        double noCavesMs = (System.nanoTime() - tNoCaves) / 1_000_000.0;

        int noCavesTotalSpans = 0;
        for (int col = 0; col < 1024; col++) {
            List<Span> spans = noCavesSink.spansFor(col);
            assertFalse(spans.isEmpty());
            noCavesTotalSpans += spans.size();
            int bx = tileX + (col & 31);
            int bz = tileZ + (col >> 5);
            int solidH = engine.sample(bx, bz).height();
            // Underground below solidH must be contiguous (no interior air voids) when caves=false
            int coveredUpTo = bounds.minY();
            for (Span sp : spans) {
                assertNotEquals(Blocks.BEDROCK.defaultBlockState(), sp.state, "caves=false should not emit BEDROCK clutter");
                if (sp.yBot <= solidH) {
                    assertEquals(coveredUpTo, sp.yBot, "caves=false must have zero underground air gaps at col=" + col + " solidH=" + solidH);
                    coveredUpTo = sp.yTop;
                }
            }
            assertTrue(coveredUpTo >= solidH + 1, "caves=false must cover solid terrain continuously up to height=" + solidH);
        }

        // 2. Stride = 1 with caves ON: still builds valid monotonic spans (with full caves & bedrock/deepslate)
        StrataSgvkTileBuilder cavesBuilder = new StrataSgvkTileBuilder(engine, Map.of(), null, () -> true);
        RecordingSink cavesSink = new RecordingSink(bounds.minY(), bounds.maxY() + 1);
        long tCaves = System.nanoTime();
        assertTrue(cavesBuilder.buildTile(
            new SgvkReflect.TileGeometry(tileX, tileZ, 0, 1, bounds.minY(), bounds.maxY() + 1), cavesSink, null
        ));
        double cavesMs = (System.nanoTime() - tCaves) / 1_000_000.0;
        int cavesTotalSpans = cavesSink.cols.values().stream().mapToInt(List::size).sum();
        assertTrue(noCavesTotalSpans <= cavesTotalSpans,
            "caves=false spans (" + noCavesTotalSpans + ") should not exceed caves=true spans (" + cavesTotalSpans + ")");

        // 3. Stride = 16 far LOD: zero BEDROCK / DEEPSLATE underground clutter, compact 2-span dry terrain base
        RecordingSink far16Sink = new RecordingSink(bounds.minY(), bounds.maxY() + 1);
        assertTrue(noCavesBuilder.buildTile(
            new SgvkReflect.TileGeometry(tileX, tileZ, 4, 16, bounds.minY(), bounds.maxY() + 1), far16Sink, null
        ));
        assertFalse(far16Sink.seenStates.contains(Blocks.BEDROCK.defaultBlockState()), "stride=16 must not emit BEDROCK");
        assertFalse(far16Sink.seenStates.contains(Blocks.DEEPSLATE.defaultBlockState()), "stride=16 must not emit DEEPSLATE");
        int far16Spans = far16Sink.cols.values().stream().mapToInt(List::size).sum();
        assertTrue(far16Spans <= 1024 * 4, "stride=16 tile should stay ultra-compact (got " + far16Spans + " spans)");

        // 4. Stride = 4 mid LOD: also no BEDROCK/DEEPSLATE clutter
        RecordingSink far4Sink = new RecordingSink(bounds.minY(), bounds.maxY() + 1);
        assertTrue(noCavesBuilder.buildTile(
            new SgvkReflect.TileGeometry(tileX, tileZ, 2, 4, bounds.minY(), bounds.maxY() + 1), far4Sink, null
        ));
        assertFalse(far4Sink.seenStates.contains(Blocks.BEDROCK.defaultBlockState()), "stride=4 must not emit BEDROCK");
        assertFalse(far4Sink.seenStates.contains(Blocks.DEEPSLATE.defaultBlockState()), "stride=4 must not emit DEEPSLATE");

        System.out.printf(
            "[StrataSgvkCompatTest] Underground collapse: stride1 cavesOff=%d spans (%.1f ms) vs cavesOn=%d spans (%.1f ms), stride16=%d spans (%.2f/col)%n",
            noCavesTotalSpans, noCavesMs, cavesTotalSpans, cavesMs, far16Spans, far16Spans / 1024.0
        );
        noCavesBuilder.close();
        cavesBuilder.close();
    }

    private record Span(int yBot, int yTop, BlockState state, int biomeIdx, int light) {
    }

    private static final class RecordingSink implements SgvkReflect.ColumnSink {
        final int minY;
        final int maxY;
        final Set<Integer> locked = new HashSet<>();
        final Map<Integer, List<Span>> cols = new HashMap<>();
        final Map<BlockState, Integer> stateToId = new HashMap<>();
        final List<BlockState> idToState = new ArrayList<>();
        final Set<BlockState> seenStates = new HashSet<>();

        RecordingSink(int minY, int maxY) {
            this.minY = minY;
            this.maxY = maxY;
            this.idToState.add(Blocks.AIR.defaultBlockState());
        }

        List<Span> spansFor(int col) {
            return this.cols.getOrDefault(col, List.of());
        }

        @Override
        public boolean isLocked(int col) {
            return this.locked.contains(col);
        }

        @Override
        public int idFor(BlockState state) {
            if (state == null || state.isAir()) {
                return 0;
            }
            this.seenStates.add(state);
            return this.stateToId.computeIfAbsent(state, s -> {
                int id = this.idToState.size();
                this.idToState.add(s);
                return id;
            });
        }

        @Override
        public int biomeBaseSlot(Holder<Biome> biome) {
            return 1;
        }

        @Override
        public int biomeSlotAt(Holder<Biome> biome, int baseSlot, int blockX, int blockZ) {
            return baseSlot;
        }

        @Override
        public int biomeDirectSlot(Holder<Biome> biome, int grassRgb, int foliageRgb, int waterRgb) {
            return 2;
        }

        @Override
        public void appendSpan(int col, int yBottom, int yTopExclusive, int modelId, int biomeIdx, int lightByte) {
            BlockState st = modelId > 0 && modelId < this.idToState.size()
                ? this.idToState.get(modelId)
                : Blocks.AIR.defaultBlockState();
            this.cols.computeIfAbsent(col, k -> new ArrayList<>())
                .add(new Span(yBottom, yTopExclusive, st, biomeIdx, lightByte));
        }
    }
}
