package dev.stratafront.client;

import com.mojang.serialization.JsonOps;
import dev.stratafront.terrain.BiomeKind;
import dev.stratafront.terrain.TectonicCaveGenerator;
import dev.stratafront.terrain.TerrainEngine;
import dev.stratafront.terrain.TerrainSettings;
import dev.stratafront.terrain.WorldOption;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class AtlasPresetTest {

    @Test
    void infinitePlainsStillMatchesThePreWoodlandRuleMap() {
        var current = AtlasPreset.INFINITE_PLAINS.settings();
        var old = TerrainSettings.CODEC.encodeStart(JsonOps.INSTANCE, current).getOrThrow().getAsJsonObject();
        var rules = old.getAsJsonObject("biomes");
        rules.remove("alder_carr");
        rules.remove("larch_woodland");
        assertEquals(current, TerrainSettings.CODEC.parse(JsonOps.INSTANCE, old).getOrThrow());
        old.remove("algorithm_version");
        assertTrue(current.sameParametersAs(TerrainSettings.CODEC.parse(JsonOps.INSTANCE, old).getOrThrow()));
        assertEquals(0, current.rule(BiomeKind.SHIELD).weight());
        assertFalse(current.withOption(WorldOption.WOODLAND_MIX, 1)
            .withOption(WorldOption.WOODLAND_BIOMES, 1).woodlandBiomesEnabled());
    }

    @Test
    void allEightPresetsBuildValidSettingsAndRespectForestDensityCap() {
        AtlasPreset[] presets = AtlasPreset.values();
        assertArrayEquals(new AtlasPreset[]{
            AtlasPreset.STRATAFRONT, AtlasPreset.CHILL, AtlasPreset.SMALL_WORLD, AtlasPreset.EXTENDED,
            AtlasPreset.GIGAPHILIA, AtlasPreset.EXTREME_HILLS, AtlasPreset.INFINITE_PLAINS, AtlasPreset.LIVING_WORLD
        }, presets);

        for (AtlasPreset preset : presets) {
            TerrainSettings s = preset.settings();
            assertNotNull(s, preset.name());
            assertNotNull(preset.heightTier(), preset.name());
            assertTrue(s.landscape().forestDensity() <= 0.66,
                preset.name() + " forestDensity must be <= 0.66, was " + s.landscape().forestDensity());

            var encoded = TerrainSettings.CODEC.encodeStart(JsonOps.INSTANCE, s).result();
            assertTrue(encoded.isPresent(), preset.name() + " failed CODEC encode");
            var decoded = TerrainSettings.CODEC.parse(JsonOps.INSTANCE, encoded.get()).result();
            assertTrue(decoded.isPresent(), preset.name() + " failed CODEC decode");
            assertEquals(s, decoded.get(), preset.name() + " CODEC round-trip mismatch");

            assertEquals(preset == AtlasPreset.GIGAPHILIA, preset.hasHeavyWarning(), preset.name());
        }
    }

    @Test
    void livingWorldIsStandardPlusExactlySevenExplicitOptions() {
        var standard = AtlasPreset.STRATAFRONT.settings();
        var living = AtlasPreset.LIVING_WORLD;
        assertEquals(AtlasHeightTier.STANDARD, living.heightTier());
        assertFalse(living.hasHeavyWarning());
        var expected = standard;
        for (var flag : new WorldOption[]{WorldOption.SCENIC_DETAIL, WorldOption.ALPINE_SHALLOWS,
            WorldOption.EDGE_CROWNS, WorldOption.WATERFALL_STRATA, WorldOption.TREE_SILHOUETTES,
            WorldOption.WOODLAND_MIX, WorldOption.WOODLAND_BIOMES}) {
            expected = expected.withOption(flag, 1);
        }
        assertEquals(expected, living.settings());
        assertEquals(7, living.settings().options().size());
        assertFalse(living.settings().verticalBiomesEnabled());
        assertTrue(living.settings().woodlandBiomesEnabled());
        assertEquals(0, living.settings().option(WorldOption.SPAWN_CUSTOM));
        assertEquals(TerrainSettings.defaults(), AtlasPreset.STRATAFRONT.settings());
    }

    @Test
    void livingWorldGuardsInvalidDraftsWithoutChangingLegacyConfirmations() {
        for (var preset : AtlasPreset.values()) {
            assertEquals(preset == AtlasPreset.LIVING_WORLD || preset == AtlasPreset.GIGAPHILIA, preset.needsConfirmation());
            assertTrue(preset.canReplaceDrafts(false));
            assertEquals(preset != AtlasPreset.LIVING_WORLD, preset.canReplaceDrafts(true));
        }
    }

    @Test
    void defaultStratafrontPresetMatchesSkibidiCoreTuning() {
        TerrainSettings s = TerrainSettings.defaults();
        assertEquals(2.0, s.scale(), 1e-9);
        assertEquals(1700.0 / 1500.0, s.mountains(), 1e-9);
        assertEquals(6000.0, s.landscape().ridgeLength(), 1e-9);
        assertEquals(3.0, s.landscape().peakSharpness(), 1e-9);
        assertEquals(250.0, s.landscape().riverWidth(), 1e-9);
        assertEquals(1500.0, s.landscape().lakeRadius(), 1e-9);
        assertEquals(500.0, s.option(WorldOption.RIDGE_GAP_WIDTH), 1e-9);
        assertEquals(10000.0, s.option(WorldOption.RIVER_MIN_LENGTH), 1e-9);
        assertEquals(s, AtlasPreset.STRATAFRONT.settings());
    }

    @Test
    void autumnDappledForestNeverSpawns() {
        TerrainEngine engine = new TerrainEngine(20261208L, TerrainSettings.defaults());
        for (int z = -6000; z <= 6000; z += 160) {
            for (int x = -6000; x <= 6000; x += 160) {
                assertNotEquals(BiomeKind.DAPPLED_FOREST, engine.sample(x, z).biome(),
                    "Autumn DAPPLED_FOREST must never spawn at " + x + "," + z);
            }
        }
    }

    @Test
    void mantleLavaVaultsStaySealedFromNonLavaCaves() {
        TerrainEngine engine = new TerrainEngine(20261208L, TerrainSettings.defaults());
        int mantleSeen = 0;
        for (int z = -1200; z <= 1200; z += 24) {
            for (int x = -1200; x <= 1200; x += 24) {
                var col = engine.sample(x, z);
                var cave = engine.caves().sample(x, z, col);
                var intervals = cave.faults();
                for (int i = 0; i < intervals.length; i++) {
                    var a = intervals[i];
                    if (a.kind() != TectonicCaveGenerator.KIND_MANTLE) continue;
                    mantleSeen++;
                    for (int j = 0; j < intervals.length; j++) {
                        if (i == j) continue;
                        var b = intervals[j];
                        if (b.kind() == TectonicCaveGenerator.KIND_MANTLE || b.kind() == TectonicCaveGenerator.KIND_LAVA_TUBE) {
                            continue;
                        }
                        int gap = b.bottom() > a.top() ? b.bottom() - a.top() : a.bottom() - b.top();
                        assertTrue(gap >= 10,
                            "Non-lava cave breached sealed mantle vault at " + x + "," + z + " gap=" + gap);
                    }
                }
            }
        }
        assertTrue(mantleSeen > 0, "Expected to encounter at least one sealed mantle vault");
    }

    @Test
    void gigaphiliaUsesPost2032Sky4kHeightBoundsAndColossalPeaks() throws Exception {
        var tier = AtlasPreset.GIGAPHILIA.heightTier();
        assertEquals(-304, tier.minY());
        assertEquals(3792, tier.maxY());
        assertEquals(4096, tier.height());

        // Verify GIGAPHILIA actually drives colossal alpine peaks way above vanilla Y=2032!
        TerrainEngine engine = new TerrainEngine(42L, AtlasPreset.GIGAPHILIA.settings(), tier.toWorldBounds());
        int maxY = 0;
        for (int z = -14000; z <= 14000; z += 360) {
            for (int x = -14000; x <= 14000; x += 360) {
                int h = engine.sample(x, z).height();
                if (h > maxY) maxY = h;
            }
        }
        System.out.println("GigaphiliaSkyAudit maxPeakY=" + maxY);
        assertTrue(maxY > 2500, "Gigaphilia 4K Sky must generate colossal peaks above Y=2500, got " + maxY);
        assertTrue(maxY <= 3775, "Gigaphilia peaks must remain safely under +3792 ceiling, got " + maxY);

        // Verify shareable SF2: preset code round-trip with pinned spawn coordinates
        TerrainSettings custom = AtlasPreset.GIGAPHILIA.settings()
            .withOption(WorldOption.SPAWN_CUSTOM, 1)
            .withOption(WorldOption.SPAWN_X, 1234)
            .withOption(WorldOption.SPAWN_Z, -5678);
        String code = AtlasPresetLibrary.encodeShareCode(custom, AtlasHeightTier.ABYSS_4K);
        assertTrue(code.startsWith("SF2:"));
        var decoded = AtlasPresetLibrary.decodeShareCode(code);
        assertEquals(custom, decoded.settings());
        assertEquals(AtlasHeightTier.ABYSS_4K, decoded.resolveHeight(AtlasHeightTier.STANDARD));

        // Verify 3D Atlas Relief layer renders cleanly
        var raster = AtlasRaster.render(engine, new AtlasRaster.View(0, 0, 12000, 96, 64, AtlasRaster.Layer.RELIEF_3D), () -> false);
        assertNotNull(raster);
        assertEquals(96 * 64, raster.pixels().length);
    }

    @Test
    void extendedAndGigaphiliaKeepMantleSealedFromMegacavernsAndReasonableVoidRatio() {
        for (AtlasPreset preset : new AtlasPreset[]{AtlasPreset.EXTENDED, AtlasPreset.GIGAPHILIA}) {
            var bounds = preset.heightTier().toWorldBounds();
            TerrainEngine engine = new TerrainEngine(20261208L, preset.settings(), bounds);
            int mantleSeen = 0;
            long sampled = 0;
            long open = 0;
            for (int z = -768; z <= 768; z += 48) {
                for (int x = -768; x <= 768; x += 48) {
                    var col = engine.sample(x, z);
                    var cave = engine.caves().sample(x, z, col);
                    var prepared = engine.caves().prepareChunk(x, z, x, z);
                    var fast = engine.caves().sample(x, z, col, prepared);
                    assertEquals(cave.chamber(), fast.chamber(), preset.name() + " chamber mismatch at " + x + "," + z);
                    assertArrayEquals(cave.faults(), fast.faults(), preset.name() + " faults mismatch at " + x + "," + z);

                    var mega = cave.chamber();
                    for (var iv : cave.faults()) {
                        if (iv.kind() != TectonicCaveGenerator.KIND_MANTLE) continue;
                        mantleSeen++;
                        if (mega != null) {
                            int gap = mega.bottom() > iv.top() ? mega.bottom() - iv.top() : iv.bottom() - mega.top();
                            assertTrue(gap >= 10,
                                preset.name() + " megacavern breached mantle vault at " + x + "," + z + " gap=" + gap);
                        }
                    }

                    int yMin = bounds.minY() + 16;
                    int yMax = Math.min(col.height() - 16, 400);
                    int step = Math.max(12, (yMax - yMin) / 28);
                    for (int y = yMin; y < yMax; y += step) {
                        sampled++;
                        if (cave.at(y) != TectonicCaveGenerator.SOLID) open++;
                    }
                }
            }
            double voidRatio = sampled == 0 ? 0.0 : (double) open / sampled;
            System.out.printf("PRESET_CAVE_AUDIT %s mantleSeen=%d voidRatio=%.3f%n", preset.name(), mantleSeen, voidRatio);
            assertTrue(mantleSeen > 0, preset.name() + " should contain at least one sealed mantle vault");
            assertTrue(voidRatio > 0.08 && voidRatio < 0.78,
                preset.name() + " voidRatio out of healthy range: " + String.format("%.3f", voidRatio));
        }
    }

    @Test
    void lavaBreakdownChambersStayLaterallySealedFromNonLavaCaves() {
        TerrainEngine engine = new TerrainEngine(20261208L, TerrainSettings.defaults());
        int lavaVaultCols = 0;
        for (int z = -1200; z <= 1200; z += 16) {
            for (int x = -1200; x <= 1200; x += 16) {
                var col = engine.sample(x, z);
                var cave = engine.caves().sample(x, z, col);
                for (var iv : cave.faults()) {
                    if (iv.kind() != TectonicCaveGenerator.KIND_CHAMBER || iv.lava() == TerrainEngine.NO_WATER) continue;
                    lavaVaultCols++;
                    for (int[] d : new int[][]{{6, 0}, {-6, 0}, {0, 6}, {0, -6}}) {
                        int nx = x + d[0], nz = z + d[1];
                        var ncol = engine.sample(nx, nz);
                        var ncave = engine.caves().sample(nx, nz, ncol);
                        for (var niv : ncave.faults()) {
                            boolean isLava = niv.kind() == TectonicCaveGenerator.KIND_MANTLE
                                || niv.kind() == TectonicCaveGenerator.KIND_LAVA_TUBE
                                || (niv.kind() == TectonicCaveGenerator.KIND_CHAMBER && niv.lava() != TerrainEngine.NO_WATER);
                            if (isLava) continue;
                            boolean overlaps = niv.bottom() <= iv.top() && niv.top() >= iv.bottom();
                            assertFalse(overlaps,
                                "Non-lava cave breached lava chamber laterally near " + x + "," + z
                                    + " -> " + nx + "," + nz + " vault=[" + iv.bottom() + "," + iv.top()
                                    + "] other=[" + niv.bottom() + "," + niv.top() + "] kind=" + niv.kind());
                        }
                    }
                }
            }
        }
        System.out.println("LAVA_CHAMBER_AUDIT cols=" + lavaVaultCols);
    }
}
