package dev.stratafront.world;

import dev.stratafront.terrain.BiomeKind;
import dev.stratafront.terrain.TerrainEngine;
import dev.stratafront.terrain.TerrainSettings;
import dev.stratafront.terrain.WorldBounds;
import dev.stratafront.terrain.WorldOption;
import java.util.EnumSet;
import java.util.Set;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class TectonicFeaturesTest {

    @Test
    void stratovolcanoesGenerateWithCalderaRimAndCustomBiome() {
        TerrainSettings settings = TerrainSettings.defaults().withOption(WorldOption.VOLCANO_FREQUENCY, 1.0);
        TerrainEngine engine = new TerrainEngine(42L, settings);
        int[] v = engine.nearestVolcano(0, 0, 2);
        assertNotNull(v, "Expected a stratovolcano when VOLCANO_FREQUENCY = 1.0");
        int vx = v[0], vz = v[2];
        TerrainEngine.Column center = engine.sample(vx, vz);
        assertEquals(BiomeKind.VOLCANIC_CALDERA, center.biome(),
            "Stratovolcano caldera must claim the dedicated VOLCANIC_CALDERA custom biome");
        // Check caldera moat around the central vent island (radius 30..100) actually holds lava (active) or water (dormant)!
        int minMoatH = Integer.MAX_VALUE;
        int fluidCells = 0;
        int maxRimH = center.height();
        for (int r = 24; r <= 340; r += 16) {
            for (int k = 0; k < 16; k++) {
                double a = k * (Math.PI * 2.0 / 16.0);
                int px = vx + (int) Math.round(Math.cos(a) * r);
                int pz = vz + (int) Math.round(Math.sin(a) * r);
                TerrainEngine.Column col = engine.sample(px, pz);
                int h = col.height();
                if (r <= 140 && h < minMoatH) minMoatH = h;
                if (h > maxRimH) maxRimH = h;
                int lavaY = engine.volcanoActiveLavaY(px, pz);
                if (lavaY > h || (col.waterLevel() > h && col.lake())) {
                    fluidCells++;
                }
            }
        }
        System.out.printf("VolcanoAudit center=(%d,%d) biome=%s centerH=%d minMoatH=%d maxRimH=%d fluidCells=%d active=%d%n",
            vx, vz, center.biome(), center.height(), minMoatH, maxRimH, fluidCells, v[3]);
        assertTrue(maxRimH >= minMoatH + 35,
            "Caldera rim (" + maxRimH + ") must tower >=35 blocks above sunken crater moat (" + minMoatH + ")");
        assertTrue(fluidCells >= 12,
            "Volcano caldera must contain an actual lava lake or crater lake, found only " + fluidCells + " fluid cells!");
    }

    @Test
    void volcanoCalderaRimIsStrictlyWatertight360DegreesWithNarrowLavaChannels() {
        TerrainSettings settings = TerrainSettings.defaults().withOption(WorldOption.VOLCANO_FREQUENCY, 1.0);
        long[] seeds = {42L, 101L, 777L, 2026L};
        int checkedVolcanoes = 0;
        int checkedActiveChannels = 0;

        for (long seed : seeds) {
            TerrainEngine engine = new TerrainEngine(seed, settings);
            int[] v = engine.nearestVolcano(0, 0, 2);
            if (v == null) continue;
            checkedVolcanoes++;
            int vx = v[0], vz = v[2];
            boolean active = v[3] == 1;

            // Find the exact caldera fluid surface level from the inner moat ring
            int fluidY = TerrainEngine.NO_WATER;
            for (int r = 40; r <= 240 && fluidY == TerrainEngine.NO_WATER; r += 16) {
                for (int k = 0; k < 16; k++) {
                    double a = k * (Math.PI * 2.0 / 16.0);
                    int px = vx + (int) Math.round(Math.cos(a) * r);
                    int pz = vz + (int) Math.round(Math.sin(a) * r);
                    int fy = active ? engine.volcanoActiveLavaY(px, pz)
                        : (engine.sample(px, pz).lake() ? engine.sample(px, pz).waterLevel() : TerrainEngine.NO_WATER);
                    if (fy != TerrainEngine.NO_WATER) {
                        fluidY = fy;
                        break;
                    }
                }
            }
            assertNotEquals(TerrainEngine.NO_WATER, fluidY, "Volcano on seed " + seed + " must have a crater lake fluid level");

            // Walk 72 rays (every 5 degrees) from center outward: the last in-caldera fluid column MUST be enclosed by rim rock >= fluidY + 6!
            for (int deg = 0; deg < 360; deg += 5) {
                double rad = Math.toRadians(deg);
                double cos = Math.cos(rad);
                double sin = Math.sin(rad);
                int maxRimOnRay = Integer.MIN_VALUE;
                boolean sawFluidEdge = false;
                for (int r = 16; r <= 520; r += 4) {
                    int px = vx + (int) Math.round(cos * r);
                    int pz = vz + (int) Math.round(sin * r);
                    int h = engine.sample(px, pz).height();
                    if (h > maxRimOnRay) maxRimOnRay = h;
                    int cellFluid = active ? engine.volcanoActiveLavaY(px, pz)
                        : (engine.sample(px, pz).lake() ? engine.sample(px, pz).waterLevel() : TerrainEngine.NO_WATER);
                    if (cellFluid == TerrainEngine.NO_WATER && r > 60) {
                        // First step outside inCaldera: terrain MUST already be solid rock >= fluidY (zero suspended vertical lava/water walls!)
                        if (!sawFluidEdge) {
                            sawFluidEdge = true;
                            assertTrue(h >= fluidY,
                                String.format("Seed %d deg=%d r=%d: caldera fluid boundary leaks into mid-air! terrain=%d < fluidY=%d",
                                    seed, deg, r, h, fluidY));
                        }
                    }
                }
                assertTrue(maxRimOnRay >= fluidY + 6,
                    String.format("Seed %d deg=%d: caldera rim too low (%d) vs fluidY (%d) — risk of leaking lake!",
                        seed, deg, maxRimOnRay, fluidY));
            }

            // On active volcanoes, verify lava flank channels stay narrow (<= 16 blocks molten width, never 60-block highways!)
            if (active) {
                int maxRunBlocks = 0;
                int totalMoltenHits = 0;
                for (int r = 340; r <= 660; r += 80) {
                    int steps = Math.max(180, (int) Math.round(2.0 * Math.PI * r / 2.0));
                    double stepArc = (2.0 * Math.PI * r) / steps;
                    int curRun = 0;
                    for (int s = 0; s < steps; s++) {
                        double a = s * (2.0 * Math.PI / steps);
                        int px = vx + (int) Math.round(Math.cos(a) * r);
                        int pz = vz + (int) Math.round(Math.sin(a) * r);
                        if (engine.volcanoLavaChannelAt(px, pz) > 0.56) {
                            curRun++;
                            totalMoltenHits++;
                            int runBlocks = (int) Math.round(curRun * stepArc);
                            if (runBlocks > maxRunBlocks) maxRunBlocks = runBlocks;
                        } else {
                            curRun = 0;
                        }
                    }
                }
                if (totalMoltenHits > 0) checkedActiveChannels++;
                assertTrue(maxRunBlocks <= 18,
                    "Active volcano lava channel too wide on seed " + seed + ": " + maxRunBlocks + " blocks");
            }
        }
        assertTrue(checkedVolcanoes >= 3, "Expected >= 3 volcanoes audited across seeds");
        assertTrue(checkedActiveChannels >= 1, "Expected >= 1 active volcano flank lava channel audited");
    }

    @Test
    void oceanFloorHasTrenchesAndSeamountsInsteadOfFlatBathtub() {
        TerrainEngine engine = new TerrainEngine(42L, TerrainSettings.defaults());
        int minOceanY = Integer.MAX_VALUE;
        int maxOceanY = Integer.MIN_VALUE;
        int oceanSamples = 0;
        for (int z = -12000; z <= 12000; z += 180) {
            for (int x = -12000; x <= 12000; x += 180) {
                if (engine.inlandAt(x, z) > -0.14) continue;
                int h = engine.sample(x, z).height();
                oceanSamples++;
                if (h < minOceanY) minOceanY = h;
                if (h > maxOceanY) maxOceanY = h;
            }
        }
        System.out.printf("OceanReliefAudit samples=%d minY=%d maxY=%d%n", oceanSamples, minOceanY, maxOceanY);
        assertTrue(oceanSamples >= 500, "Expected >= 500 deep-ocean samples");
        assertTrue(minOceanY <= -50, "Expected abyssal subduction trenches <= -50, got min=" + minOceanY);
        assertTrue(maxOceanY >= 10, "Expected mid-ocean seamounts/atolls rising >= Y=10, got max=" + maxOceanY);
    }

    @Test
    void allFiveRegionalGeologicalProvincesAppearAcrossWorld() {
        TerrainEngine engine = new TerrainEngine(42L, TerrainSettings.defaults());
        Set<TerrainEngine.GeologicalProvince> seen = EnumSet.noneOf(TerrainEngine.GeologicalProvince.class);
        for (int z = -20000; z <= 20000; z += 600) {
            for (int x = -20000; x <= 20000; x += 600) {
                seen.add(engine.geologicalProvinceAt(x, z));
            }
        }
        System.out.println("GeologicalProvinces seen=" + seen);
        assertEquals(5, seen.size(), "Expected all 5 regional geological provinces to spawn");
    }

    @Test
    void heightBypassSupportsWorldsAboveY2032AndSectionYBounds() {
        // 1. Verify section-Y routing: vanilla ByteTag inside [-128..127], IntTag beyond Y=2032 / Y=-2048
        assertTrue(StrataHeightBypass.fitsInVanillaSectionByte(12));
        assertTrue(StrataHeightBypass.fitsInVanillaSectionByte(-128));
        assertTrue(StrataHeightBypass.fitsInVanillaSectionByte(127));
        assertFalse(StrataHeightBypass.fitsInVanillaSectionByte(128));  // Y = 2048 (> 2032!)
        assertFalse(StrataHeightBypass.fitsInVanillaSectionByte(220));  // Y = 3520
        assertFalse(StrataHeightBypass.fitsInVanillaSectionByte(-129)); // Y = -2064

        // 2. Verify TerrainEngine scales cleanly above Y=2032 on TITAN_4K bounds (-64..4032)
        TerrainSettings titanSettings = TerrainSettings.defaults()
            .withOption(WorldOption.VERTICAL_SCALE, 2.2);
        TerrainEngine titanEngine = new TerrainEngine(42L, titanSettings, new WorldBounds(-64, 4032, 63));
        int maxH = 0;
        for (int z = -4500; z <= 4500; z += 140) {
            for (int x = -4500; x <= 4500; x += 140) {
                int h = titanEngine.sample(x, z).height();
                if (h > maxH) maxH = h;
            }
        }
        System.out.println("Post2032TitanAudit maxPeakY=" + maxH);
        assertTrue(maxH > 2200, "Expected Titan 4K world to generate peaks well above Y=2032, got maxH=" + maxH);
        assertTrue(maxH <= 4010, "Peaks must remain safely below 4032 ceiling, got " + maxH);
    }

    @Test
    void undergroundStrongholdsAreExemptFromSurfaceTerrainRejection() {
        assertTrue(StructurePlacementRules.isExemptSurfaceStructure("stronghold"),
            "Strongholds use step=surface_structures in vanilla MC 26.3 and must never be rejected by surface bury checks");
        assertTrue(StructurePlacementRules.isExemptSurfaceStructure("monument"));
        assertTrue(StructurePlacementRules.isExemptSurfaceStructure("shipwreck"));
        assertFalse(StructurePlacementRules.isExemptSurfaceStructure("village_plains"));
        assertFalse(StructurePlacementRules.isExemptSurfaceStructure("pillager_outpost"));
        assertFalse(StructurePlacementRules.isExemptSurfaceStructure("desert_pyramid"));
    }
}
