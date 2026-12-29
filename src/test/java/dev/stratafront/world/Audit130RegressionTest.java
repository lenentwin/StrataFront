package dev.stratafront.world;

import dev.stratafront.compat.sgvk.StrataSgvkVegetationSampler;
import dev.stratafront.terrain.TerrainEngine;
import dev.stratafront.terrain.TerrainSettings;
import dev.stratafront.terrain.WorldBounds;
import dev.stratafront.trees.WoodParts;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.zip.Deflater;
import java.util.zip.GZIPOutputStream;
import net.minecraft.SharedConstants;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Regression suite locking in every security, memory, parity, and geometry bug caught in the 1.3.0 deep audit.
 */
final class Audit130RegressionTest {

    @BeforeAll
    static void bootstrapMinecraft() throws Exception {
        synchronized (Bootstrap.class) {
            if (!Boolean.getBoolean("stratafront.test.bootstrapped")) {
                SharedConstants.tryDetectVersion();
                Bootstrap.bootStrap();
                for (Object reg : new Object[]{BuiltInRegistries.BLOCK, BuiltInRegistries.ITEM, BuiltInRegistries.CREATIVE_MODE_TAB}) {
                    boolean intr = reg != BuiltInRegistries.CREATIVE_MODE_TAB;
                    for (Class<?> c = reg.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
                        for (var f : c.getDeclaredFields()) {
                            if (f.getType() == boolean.class && f.getName().toLowerCase(java.util.Locale.ROOT).contains("frozen")) {
                                f.setAccessible(true);
                                f.setBoolean(reg, false);
                            } else if (intr && java.util.Map.class.isAssignableFrom(f.getType())
                                && f.getName().toLowerCase(java.util.Locale.ROOT).contains("intrusive")) {
                                f.setAccessible(true);
                                if (f.get(reg) == null) {
                                    f.set(reg, new java.util.IdentityHashMap<>());
                                }
                            }
                        }
                    }
                }
                dev.stratafront.wetland.WetlandBlocks.initialize();
                dev.stratafront.clutter.ClutterBlocks.initialize();
                dev.stratafront.world.StrataOreBlocks.initialize();
                dev.stratafront.world.StrataSpecialBlocks.initialize();
                WoodParts.initialize();
                dev.stratafront.world.RegionalPlants.initialize();
                System.setProperty("stratafront.test.bootstrapped", "true");
            }
        }
    }

    @Test
    void deepNestedJsonInShareCodesThrowsIoExceptionInsteadOfStackOverflow() throws Exception {
        StringBuilder deep = new StringBuilder();
        deep.append("{\"b\":\"CONTINENTS\",\"t\":\"overworld\",\"d\":");
        int depth = 1500;
        for (int i = 0; i < depth; i++) deep.append("{\"a\":");
        deep.append("1");
        for (int i = 0; i < depth; i++) deep.append("}");
        deep.append("}");
        byte[] utf8 = deep.toString().getBytes(StandardCharsets.UTF_8);

        // 1. SF13- raw-deflate payload
        Deflater deflater = new Deflater(Deflater.BEST_COMPRESSION, true);
        deflater.setInput(utf8);
        deflater.finish();
        ByteArrayOutputStream rawOut = new ByteArrayOutputStream();
        byte[] buf = new byte[256];
        while (!deflater.finished()) {
            int n = deflater.deflate(buf);
            if (n <= 0) break;
            rawOut.write(buf, 0, n);
        }
        deflater.end();
        String sf13 = "SF13-" + Base64.getUrlEncoder().withoutPadding().encodeToString(rawOut.toByteArray());

        // 2. SF2: gzip payload
        ByteArrayOutputStream gzOut = new ByteArrayOutputStream();
        try (GZIPOutputStream gz = new GZIPOutputStream(gzOut)) {
            gz.write(utf8);
        }
        String sf2 = "SF2:" + Base64.getUrlEncoder().withoutPadding().encodeToString(gzOut.toByteArray());

        var decodeMethod = Class.forName("dev.stratafront.client.AtlasPresetLibrary")
            .getDeclaredMethod("decodeShareCode", String.class);
        decodeMethod.setAccessible(true);

        var ex1 = assertThrows(java.lang.reflect.InvocationTargetException.class, () -> decodeMethod.invoke(null, sf13));
        assertInstanceOf(IOException.class, ex1.getCause(), "SF13 deep JSON must fail with IOException, not StackOverflowError");

        var ex2 = assertThrows(java.lang.reflect.InvocationTargetException.class, () -> decodeMethod.invoke(null, sf2));
        assertInstanceOf(IOException.class, ex2.getCause(), "SF2 deep JSON must fail with IOException, not StackOverflowError");
    }

    @Test
    void horizonLastCacheNeverPoisonsAcrossDistinctTerrainEngines() {
        TerrainEngine engineA = new TerrainEngine(1111111L, TerrainSettings.defaults(), new WorldBounds(-64, 1728, 63));
        TerrainEngine engineB = new TerrainEngine(9999999L, TerrainSettings.defaults(), new WorldBounds(-64, 1728, 63));

        TerrainEngine.setHorizonFastMode(true);
        try {
            TerrainEngine.Column colA = engineA.sample(1234, -5678);
            TerrainEngine.Column colB = engineB.sample(1234, -5678);
            // Reset HORIZON_LAST and sample engineB again in the exact same HORIZON_FAST mode
            TerrainEngine.setHorizonFastMode(false);
            TerrainEngine.setHorizonFastMode(true);
            TerrainEngine.Column freshB = engineB.sample(1234, -5678);
            assertEquals(freshB.height(), colB.height(), "HORIZON_LAST must never return another engine's column");
            assertEquals(freshB.biome(), colB.biome(), "HORIZON_LAST must never poison biome across engines");
            assertNotEquals(colA.height(), colB.height(), "Distinct seeds should produce distinct heights at (1234,-5678)");
        } finally {
            TerrainEngine.setHorizonFastMode(false);
            engineA.clearCaches();
            engineB.clearCaches();
        }
    }

    @Test
    void uniformDeepslateMatchesExactColumnBlocksAcrossV4UndulationBoundary() {
        TerrainEngine engine = new TerrainEngine(6626602349175956275L, TerrainSettings.defaults(), new WorldBounds(-64, 1728, 63));
        BlockState deepslate = Blocks.DEEPSLATE.defaultBlockState();
        int checkedUniformSections = 0;
        for (int i = 0; i < 120; i++) {
            int x = -1500 + i * 37;
            int z = 800 - i * 29;
            ColumnBlocks cb = ColumnBlocks.sampleExact(engine, engine.seed(), x, z, List.of(), null, false);
            for (int secY = -64; secY <= 48; secY += 16) {
                int endY = secY + 15;
                if (cb.uniformDeepslate(secY)) {
                    checkedUniformSections++;
                    for (int y = secY; y <= endY; y++) {
                        assertEquals(deepslate, cb.at(y),
                            "uniformDeepslate(" + secY + ".." + endY + ") disagreed with cb.at(" + y + ") at (" + x + "," + z + ")");
                    }
                }
            }
        }
        assertTrue(checkedUniformSections > 50, "Expected to verify >50 uniform deepslate sections");
        engine.clearCaches();
    }

    @Test
    void sgvkVegetationSamplerAndWetlandSedimentAreStrictlyTagFree() {
        TerrainEngine engine = new TerrainEngine(424242L, TerrainSettings.defaults(), new WorldBounds(-64, 1728, 63));
        TerrainEngine.Column sampleCol = engine.sample(100, 200);
        // Must not throw IllegalStateException("Tags not bound") on terracotta, dyed terracotta, or dirt
        for (BlockState ground : new BlockState[]{
            Blocks.TERRACOTTA.defaultBlockState(),
            Blocks.DYED_TERRACOTTA.orange().defaultBlockState(),
            Blocks.DYED_TERRACOTTA.red().defaultBlockState(),
            Blocks.SAND.defaultBlockState(),
            Blocks.GRASS_BLOCK.defaultBlockState()
        }) {
            assertDoesNotThrow(() -> StrataSgvkVegetationSampler.sampleColumn(
                engine, engine.seed(), 100, 200, sampleCol, ground, false, false, 1, (y, st) -> {}
            ));
        }
        assertTrue(dev.stratafront.wetland.WetlandBlocks.suitableSediment(Blocks.GRASS_BLOCK.defaultBlockState()));
        assertTrue(dev.stratafront.wetland.WetlandBlocks.suitableSediment(Blocks.MUD.defaultBlockState()));
        assertFalse(dev.stratafront.wetland.WetlandBlocks.suitableSediment(Blocks.STONE.defaultBlockState()));
        engine.clearCaches();
    }

    @Test
    void naturalWondersHandleSmallScaleWithoutClippingOrExceptions() {
        TerrainSettings smallScale = new TerrainSettings(0.0, 0.0, 0.0, 0.125, 0.0, Map.of());
        TerrainEngine engine = new TerrainEngine(6626602349175956275L, smallScale, new WorldBounds(-64, 1728, 63));
        assertTrue(engine.settings().scale() < 0.25, "Expected scale < 0.25");
        for (int x = -1024; x <= 1024; x += 64) {
            for (int z = -1024; z <= 1024; z += 64) {
                TerrainEngine.Column col = engine.sample(x, z);
                assertTrue(col.height() >= -64 && col.height() <= 1728);
            }
        }
        engine.clearCaches();
    }

    @Test
    void sgvkSnowParityMatchesRealBiomeAndHeightRulesWithZeroFalseSnow() {
        BlockState grass = Blocks.GRASS_BLOCK.defaultBlockState();
        BlockState stone = Blocks.STONE.defaultBlockState();
        // Temperate / alpine-valley / yellowstone / shield / taiga columns below their real MC snow altitude must NEVER get SGVK snow,
        // even when StrataFront's regional climate coordinate col.temperature() is negative (-0.55)!
        assertFalse(StrataSgvkVegetationSampler.biomeGetsSnowAtHeight(dev.stratafront.terrain.BiomeKind.PLAINS, null, 0, 160, 0, 63));
        assertFalse(StrataSgvkVegetationSampler.biomeGetsSnowAtHeight(dev.stratafront.terrain.BiomeKind.MEADOW, null, 0, 220, 0, 63));
        assertFalse(StrataSgvkVegetationSampler.biomeGetsSnowAtHeight(dev.stratafront.terrain.BiomeKind.ALPINE_VALLEY, null, 0, 240, 0, 63));
        assertTrue(StrataSgvkVegetationSampler.biomeGetsSnowAtHeight(dev.stratafront.terrain.BiomeKind.ALPINE_VALLEY, null, 0, 345, 0, 63));
        assertFalse(StrataSgvkVegetationSampler.biomeGetsSnowAtHeight(dev.stratafront.terrain.BiomeKind.YELLOWSTONE_BASIN, null, 0, 220, 0, 63));
        assertFalse(StrataSgvkVegetationSampler.biomeGetsSnowAtHeight(dev.stratafront.terrain.BiomeKind.CHERRY_GROVE, null, 0, 240, 0, 63));
        assertFalse(StrataSgvkVegetationSampler.biomeGetsSnowAtHeight(dev.stratafront.terrain.BiomeKind.TAIGA, null, 0, 120, 0, 63));
        assertTrue(StrataSgvkVegetationSampler.biomeGetsSnowAtHeight(dev.stratafront.terrain.BiomeKind.TAIGA, null, 0, 175, 0, 63));
        assertFalse(StrataSgvkVegetationSampler.biomeGetsSnowAtHeight(dev.stratafront.terrain.BiomeKind.SHIELD, null, 0, 160, 0, 63));
        assertTrue(StrataSgvkVegetationSampler.biomeGetsSnowAtHeight(dev.stratafront.terrain.BiomeKind.SHIELD, null, 0, 215, 0, 63));
        // Precipitation-free arid biomes never snow at any altitude
        assertFalse(StrataSgvkVegetationSampler.biomeGetsSnowAtHeight(dev.stratafront.terrain.BiomeKind.SALT_DESERT, null, 0, 600, 0, 63));
        assertFalse(StrataSgvkVegetationSampler.biomeGetsSnowAtHeight(dev.stratafront.terrain.BiomeKind.DESERT, null, 0, 600, 0, 63));
        assertFalse(StrataSgvkVegetationSampler.biomeGetsSnowAtHeight(dev.stratafront.terrain.BiomeKind.SAVANNA, null, 0, 600, 0, 63));
        // Truly cold biomes snow at all elevations
        assertTrue(StrataSgvkVegetationSampler.biomeGetsSnowAtHeight(dev.stratafront.terrain.BiomeKind.SNOWY_PLAINS, null, 0, 70, 0, 63));
        assertTrue(StrataSgvkVegetationSampler.biomeGetsSnowAtHeight(dev.stratafront.terrain.BiomeKind.SNOWY_TAIGA, null, 0, 70, 0, 63));
        assertTrue(StrataSgvkVegetationSampler.biomeGetsSnowAtHeight(dev.stratafront.terrain.BiomeKind.TUNDRA, null, 0, 70, 0, 63));
        assertTrue(StrataSgvkVegetationSampler.biomeGetsSnowAtHeight(dev.stratafront.terrain.BiomeKind.GROVE, null, 0, 70, 0, 63));
        assertTrue(StrataSgvkVegetationSampler.biomeGetsSnowAtHeight(dev.stratafront.terrain.BiomeKind.ALPINE_CRAGS, null, 0, 120, 0, 63));
        assertTrue(StrataSgvkVegetationSampler.biomeGetsSnowAtHeight(dev.stratafront.terrain.BiomeKind.FROZEN_PEAKS, null, 0, 150, 0, 63));

        // Verify shouldSnowOnColumn rejects cold col.temperature() in non-snowy biome at low height, and accepts real cold peaks on diorite/stone
        TerrainEngine.Column coldPlains = new TerrainEngine.Column(
            130, TerrainEngine.NO_WATER, dev.stratafront.terrain.BiomeKind.PLAINS, -0.55, 0.1, 0.1,
            0.0, 0.0, 0.0, false, 0.0, 0.0, 0.0, 0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, null, false, 0.0, 0.0
        );
        assertFalse(StrataSgvkVegetationSampler.shouldSnowOnColumn(coldPlains, grass),
            "PLAINS at Y=130 must NOT get fake snow even when StrataFront climate temperature is -0.55");
        TerrainEngine.Column crags = new TerrainEngine.Column(
            240, TerrainEngine.NO_WATER, dev.stratafront.terrain.BiomeKind.ALPINE_CRAGS, -0.40, 0.2, 0.85,
            0.0, 0.0, 0.0, false, 0.0, 0.0, 0.0, 0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, null, false, 0.0, 0.0
        );
        assertTrue(StrataSgvkVegetationSampler.shouldSnowOnColumn(crags, stone));
        assertTrue(StrataSgvkVegetationSampler.shouldSnowOnColumn(crags, Blocks.DIORITE.defaultBlockState()));
        assertFalse(StrataSgvkVegetationSampler.shouldSnowOnColumn(crags, Blocks.PACKED_ICE.defaultBlockState()));
        assertFalse(StrataSgvkVegetationSampler.shouldSnowOnColumn(crags, Blocks.SNOW_BLOCK.defaultBlockState()));
    }
}
