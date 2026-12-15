package dev.stratafront.terrain;

import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import dev.stratafront.terrain.TectonicCaveGenerator.Interval;
import dev.stratafront.terrain.VerticalBiomes.Kind;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;

import static dev.stratafront.terrain.CaveZoneSettings.ZoneControl.DRY_WEIGHT;
import static dev.stratafront.terrain.CaveZoneSettings.ZoneControl.WET_WEIGHT;
import static dev.stratafront.terrain.TerrainEngine.NO_WATER;
import static dev.stratafront.terrain.VerticalBiomes.Kind.*;
import static org.junit.jupiter.api.Assertions.*;

/** N06 pure terrain tests: quart anchors, not Minecraft's interpolated biome lookup. */
class VerticalBiomeAuditTest {
    private static final long SECOND = 2236296070635946539L;
    private static final TerrainSettings V1 = TerrainSettings.defaults()
        .withAlgorithmVersion(TerrainSettings.V1_ALGORITHM_VERSION);
    private static final TerrainSettings ON = V1.withOption(WorldOption.VERTICAL_BIOMES, 1);

    @Test
    void beta24WetAndDryVoidsAreOptInAndDoNotReachTheRoofOrMantle() {
        // Original ZoneSurvey controls, in block coordinates, aligned to the quart lattice.
        checkAnchor(42, -6400, 92, -6400, WET);
        checkAnchor(42, -6400, 4, -640, DRY);
        checkAnchor(SECOND, -6336, 40, -5440, WET);
        checkAnchor(SECOND, -6400, 28, -5184, DRY);
    }

    private static void checkAnchor(long seed, int x, int y, int z, Kind expected) {
        var old = new TerrainEngine(seed, V1);
        var terrain = new TerrainEngine(seed, ON);
        var column = VerticalBiomes.sample(terrain, seed, x, z);
        assertEquals(SURFACE, VerticalBiomes.sample(old, seed, x, z).kindAt(y));
        assertEquals(TectonicCaveGenerator.AIR, terrain.caves().sample(x, z, old.sample(x, z)).at(y));
        assertEquals(expected, column.kindAt(y));
        assertTrue(column.maxY() <= column.surface().height() - 16);
        assertEquals(Math.max(terrain.bounds().minY() + 8, terrain.caves().mantleTopY() + 1), column.minY());
        assertEquals(SURFACE, column.kindAt(column.minY() - 1));
        for (int dy = -15; dy <= 4; dy++) assertEquals(SURFACE, column.kindAt(column.surface().height() + dy));
    }

    @Test
    void cliffAnchorsSelectedByVanillaZoomCannotExposeCavesOnTheSurface() {
        // MC 26.3 BiomeManager.getBiome with obfuscateSeed(seed) selects these anchors
        // for the lower shore. Each would be deep enough based on its own height alone.
        long seed = -6246794624753152227L;
        var terrain = new TerrainEngine(seed, ON);
        assertEquals(80, terrain.sample(-27210, 4802).height());
        assertEquals(75, terrain.sample(-27181, 4979).height());
        assertEquals(80, terrain.sample(-27180, 4980).height());
        var first = VerticalBiomes.sample(terrain, seed, -27208, 4800);
        var second = VerticalBiomes.sample(terrain, seed, -27180, 4976);
        assertEquals(96, first.surface().height());
        assertEquals(96, second.surface().height());
        assertEquals(SURFACE, first.kindAt(80));  // selected at (-27210, 81, 4802)
        assertEquals(SURFACE, second.kindAt(72)); // selected at (-27181, 76, 4979)
        assertEquals(SURFACE, second.kindAt(80)); // selected at (-27180, 80..82, 4980)
        // Wet inland ledges: even a locally gentle anchor can overhang the next valley.
        var valley = VerticalBiomes.sample(terrain, seed, 1300, -1068);
        assertTrue(valley.surface().slope() < 1);
        assertEquals(210, terrain.sample(1305, -1066).height());
        assertEquals(SURFACE, valley.kindAt(208)); // selected at (1305, 210, -1066), +5 X
        assertEquals(SURFACE, VerticalBiomes.sample(terrain, seed, 1464, -1296).kindAt(244));
    }

    @Test
    void disablingCavesOrZonesOrBothWeightsDisablesSampling() {
        for (String config : List.of("""
                {"enabled":false}
                """, """
                {"zones":{"enabled":false}}
                """, """
                {"zones":{"weights":{"wet":0,"dry":0}}}
                """)) {
            CaveSettings caves = CaveSettings.CODEC.parse(JsonOps.INSTANCE, JsonParser.parseString(config)).getOrThrow();
            var settings = ON.withCaves(caves);
            assertFalse(VerticalBiomes.enabled(settings));
            var terrain = new TerrainEngine(42, settings);
            assertEquals(SURFACE, VerticalBiomes.sample(terrain, 42, -6400, -6400).kindAt(92));
        }
        var thick = ON.withCaves(CaveSettings.CaveControl.ROOF_COVER.write(ON.caves(), 32));
        var roof = VerticalBiomes.sample(new TerrainEngine(42, thick), 42, -6400, -6400);
        assertTrue(roof.maxY() <= roof.surface().height() - 35);
        assertEquals(SURFACE, roof.kindAt(92));
    }

    @Test
    void wetWaterAndRiverOverrideSandButNeverOverrideWeightOptOut() {
        var desert = fixture(BiomeKind.DESERT, -0.8, CaveSettings.DEFAULTS);
        assertEquals(TectonicCaveGenerator.WATER, desert.caves().at(32));
        assertEquals(WET, desert.kindAt(32));
        assertEquals(DRY, desert.kindAt(33));
        // The separate underground river is not part of the tectonic interval list.
        assertEquals(TectonicCaveGenerator.SOLID, desert.caves().at(60));
        assertEquals(SURFACE, desert.kindAt(55));
        for (int y = 56; y <= 67; y++) assertEquals(WET, desert.kindAt(y));
        assertEquals(SURFACE, desert.kindAt(68));
        var noWet = fixture(BiomeKind.DESERT, -0.8, WET_WEIGHT.write(CaveSettings.DEFAULTS, 0));
        assertEquals(SURFACE, noWet.kindAt(32));
        assertEquals(SURFACE, noWet.kindAt(60));
        assertEquals(DRY, noWet.kindAt(33));
        assertEquals(SURFACE, fixture(BiomeKind.DESERT, -0.8, DRY_WEIGHT.write(CaveSettings.DEFAULTS, 0)).kindAt(33));
        assertEquals(SURFACE, fixture(BiomeKind.FOREST, 0.8, WET_WEIGHT.write(CaveSettings.DEFAULTS, 0.1)).kindAt(33));
    }

    @Test
    void humidityOnlyReclassifiesOrdinaryVoids() {
        var wet = fixture(BiomeKind.PLAINS, 0.7, CaveSettings.DEFAULTS);
        assertEquals(WET, wet.kindAt(40));
        assertEquals(DRY, fixture(BiomeKind.PLAINS, -0.7, CaveSettings.DEFAULTS).kindAt(40));
        assertEquals(SURFACE, fixture(BiomeKind.PLAINS, 0, CaveSettings.DEFAULTS).kindAt(40));
        assertEquals(SURFACE, fixture(BiomeKind.FROZEN_RIVER, 0.7, CaveSettings.DEFAULTS).kindAt(32));
        assertEquals(SURFACE, wet.kindAt(52));  // solid
        assertEquals(SURFACE, wet.kindAt(76));  // megacavern
        assertEquals(SURFACE, wet.kindAt(94));  // crust
        assertEquals(SURFACE, wet.kindAt(100)); // lava
        assertEquals(WET, wet.kindAt(102));
        var guarded = new VerticalBiomes.Column(wet.surface(), wet.zones(), wet.caves(), 30, 44);
        assertEquals(SURFACE, guarded.kindAt(29));
        assertEquals(WET, guarded.kindAt(30));
        assertEquals(WET, guarded.kindAt(44));
        assertEquals(SURFACE, guarded.kindAt(45));
    }

    private static VerticalBiomes.Column fixture(BiomeKind biome, double humidity, CaveSettings settings) {
        var river = biome == BiomeKind.DESERT ? new TerrainEngine.UndergroundRiver(55, 60, 67, 0)
            : TerrainEngine.UndergroundRiver.NONE;
        var surface = new TerrainEngine.Column(160, NO_WATER, biome, 0, humidity, 0, 0, 0, 0, false,
            0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, river, false, NO_WATER, 0);
        var zones = new CaveZones(surface, TerrainEngine.DEFAULT_BOUNDS, settings.zones(), 0.12, -0.9, -0.9, 0);
        Interval[] faults = {
            new Interval(20, 50, TectonicCaveGenerator.KIND_KARST, 32, NO_WATER, false),
            new Interval(95, 120, TectonicCaveGenerator.KIND_LAVA_TUBE, NO_WATER, 101, false)
        };
        var caves = new TectonicCaveGenerator.Column(faults, new Interval(70, 80), -40, 0f, 0, false, 0, 0);
        return new VerticalBiomes.Column(surface, zones, caves, 0, 144);
    }

    @Test
    void beta24SurfaceFingerprintsStayFixedAndEveryColumnMatchesWithFeatureOn() {
        // Recorded from 79af3c1, 9x9 grid per site. Includes ocean, lake, and steep coastal relief.
        compareSurface(42, new Site(-6400, -6400, 0x664140c0d5d0e173L), new Site(-6400, -640, 0xe30e6d9a269f9bd5L),
            new Site(3976, 5979, 0xfb541fef0ed89887L), new Site(8615, -14870, 0x371b3c1699ca721cL),
            new Site(4560, -13787, 0x41d2162d6ba7ceecL));
        compareSurface(SECOND, new Site(-6336, -5440, 0x6562d3d8ba11d96eL), new Site(-6400, -5184, 0x888db9c8f8489966L),
            new Site(-3235, 3161, 0x6e2b1ec9611bc3adL), new Site(-2139, 2902, 0xa9bac49a196231beL),
            new Site(-1809, 4018, 0xe5099f2b03062adcL));
    }

    private record Site(int x, int z, long fingerprint) {}

    private static void compareSurface(long seed, Site... sites) {
        var legacy = new TerrainEngine(seed, TerrainSettings.defaults().withAlgorithmVersion(0));
        var off = new TerrainEngine(seed, V1);
        var on = new TerrainEngine(seed, ON);
        for (Site site : sites) {
            long hash = 1;
            for (int z = site.z - 16; z <= site.z + 16; z += 4) {
                for (int x = site.x - 16; x <= site.x + 16; x += 4) {
                    var q = off.sample(x, z);
                    var sample = VerticalBiomes.sample(on, seed, x, z);
                    assertEquals(q, legacy.sample(x, z));
                    assertEquals(q, sample.surface());
                    assertEquals(SURFACE, sample.kindAt(q.height()));
                    if (q.waterLevel() != NO_WATER) assertEquals(SURFACE, sample.kindAt(q.waterLevel()));
                    hash = 31 * hash + q.height();
                    hash = 31 * hash + q.waterLevel();
                    hash = 31 * hash + q.biome().id().hashCode();
                    hash = 31 * hash + (q.lake() ? 1 : q.river() ? 2 : 0);
                    hash = 31 * hash + Math.round(q.humidity() * 1_000_000);
                }
            }
            assertEquals(site.fingerprint, hash, site.toString());
        }
    }

    @Test
    void quartDecisionsAreStableAcrossChunkOrder() {
        var chunks = new ArrayList<Integer>();
        for (int i = 0; i < 18; i++) chunks.add(i);
        var reference = decisions(chunks);
        assertTrue(reference.contains(WET));
        assertTrue(reference.contains(DRY));
        Collections.reverse(chunks);
        assertArrayEquals(reference.toArray(), decisions(chunks).toArray());
        Collections.shuffle(chunks, new Random(42));
        assertArrayEquals(reference.toArray(), decisions(chunks).toArray());
    }

    private static List<Kind> decisions(List<Integer> order) {
        var terrain = new TerrainEngine(42, ON);
        // Two 3x3 neighborhoods straddling negative chunk boundaries, every quart from -64 to 192.
        int stride = 4 * 4 * 65;
        Kind[] result = new Kind[order.size() * stride];
        for (int i : order) {
            int originX = -6400 + (i % 3 - 1) * 16;
            int originZ = (i < 9 ? -6400 : -640) + (i / 3 % 3 - 1) * 16;
            int index = i * stride;
            for (int z = originZ; z < originZ + 16; z += 4) {
                for (int x = originX; x < originX + 16; x += 4) {
                    var column = VerticalBiomes.sample(terrain, 42, x, z);
                    for (int y = -64; y <= 192; y += 4) result[index++] = column.kindAt(y);
                }
            }
        }
        return List.of(result);
    }
}
