package dev.stratafront.terrain;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class GeologicalCaveSystemTest {

    @Test
    void multiProcessCaveSystemProducesMountainRiftsLavaLakesMantleAndRespectsCover() {
        TerrainEngine engine = new TerrainEngine(2026101L, TerrainSettings.defaults());
        CaveSettings cfg = engine.settings().caves();

        int sampledLandColumns = 0;
        int columnsWithVoids = 0;
        long totalRockHeight = 0;
        long totalVoidHeight = 0;
        int waterLakeColumns = 0;
        int lavaLakeColumns = 0;
        int speleothemColumns = 0;
        int lavaTubeColumns = 0;
        int mountainRiftColumns = 0;
        int tallMountainRiftColumns = 0;
        int mantleColumns = 0;
        int mantleCrustVerified = 0;

        for (int z = -2600; z <= 2600; z += 16) {
            for (int x = -2600; x <= 2600; x += 16) {
                TerrainEngine.Column col = engine.sample(x, z);
                if (col.height() > TerrainEngine.SEA_LEVEL + 12) sampledLandColumns++;
                totalRockHeight += Math.max(0, col.height() - engine.bounds().minY());
                TectonicCaveGenerator.Column cave = engine.caves().sample(x, z, col);
                if (cave.faults().length == 0) continue;
                columnsWithVoids++;

                int maxAllowedY = col.height() - cfg.cover();
                if (col.waterLevel() > col.height()) {
                    maxAllowedY = Math.min(maxAllowedY, col.height() - cfg.waterBuffer() - 1);
                }
                var river = col.underground();
                int shell = river.present() ? engine.caves().riverProtectionShell(river) : 0;
                for (var interval : cave.faults()) {
                    assertTrue(interval.top() <= maxAllowedY,
                        "Cave void breached roof/water cover at (" + x + "," + z + "): top=" + interval.top() + " > " + maxAllowedY);
                    if (river.present() && shell > 0) {
                        boolean outsideRiverSleeve = interval.top() < river.bed() - shell || interval.bottom() > river.ceiling() + shell;
                        assertTrue(outsideRiverSleeve,
                            "Cave void breached underground river sleeve at (" + x + "," + z + "): ["
                                + interval.bottom() + ".." + interval.top() + "] overlaps ["
                                + (river.bed() - shell) + ".." + (river.ceiling() + shell) + "]");
                    }
                    assertTrue(interval.top() - interval.bottom() >= 2, "Every cave interval must be navigable (>=2 blocks)");
                    totalVoidHeight += (interval.top() - interval.bottom() + 1);

                    if (interval.kind() == TectonicCaveGenerator.KIND_MOUNTAIN_RIFT) {
                        mountainRiftColumns++;
                        if (interval.top() - interval.bottom() >= 25) tallMountainRiftColumns++;
                    }
                    if (interval.kind() == TectonicCaveGenerator.KIND_MANTLE) {
                        mantleColumns++;
                        if (cave.at(interval.bottom() - 1) == TectonicCaveGenerator.MANTLE_CRUST) {
                            mantleCrustVerified++;
                        }
                    }
                    if (interval.kind() == TectonicCaveGenerator.KIND_LAVA_TUBE) {
                        lavaTubeColumns++;
                    }
                    if (interval.pillar()) {
                        boolean sawPillarBlock = false;
                        for (int y = interval.bottom(); y <= interval.top(); y++) {
                            int block = cave.at(y);
                            if (block == TectonicCaveGenerator.SPELEOTHEM
                                || block == TectonicCaveGenerator.PILLAR
                                || block == TectonicCaveGenerator.GLACIAL_PILLAR) {
                                sawPillarBlock = true;
                                break;
                            }
                        }
                        if (sawPillarBlock) {
                            speleothemColumns++;
                        }
                    }
                    if (interval.water() != TerrainEngine.NO_WATER && !interval.pillar() && interval.contains(interval.water())) {
                        waterLakeColumns++;
                        assertEquals(TectonicCaveGenerator.WATER, cave.at(interval.water()));
                    }
                    if (interval.lava() != TerrainEngine.NO_WATER && !interval.pillar() && interval.contains(interval.lava())) {
                        lavaLakeColumns++;
                        assertEquals(TectonicCaveGenerator.LAVA, cave.at(interval.lava()));
                        if (interval.contains(interval.lava() + 1)) {
                            assertEquals(TectonicCaveGenerator.AIR, cave.at(interval.lava() + 1));
                        }
                    }
                }
            }
        }

        assertTrue(columnsWithVoids > 200, "Expected cave coverage, got " + columnsWithVoids);
        assertTrue(mountainRiftColumns > 20, "Expected giant mountain rift-caverns inside tall peaks, got " + mountainRiftColumns);
        assertTrue(tallMountainRiftColumns > 10, "Expected tall cathedral mountain rifts (>=25 blocks), got " + tallMountainRiftColumns);
        assertTrue(mantleColumns > 50, "Expected scorching mantle caverns near bedrock, got " + mantleColumns);
        assertTrue(mantleCrustVerified > 30, "Expected magma/obsidian mantle crusts, got " + mantleCrustVerified);
        assertTrue(lavaLakeColumns > 30, "Expected glowing lava lakes in deep/mantle caves, got " + lavaLakeColumns);
        assertTrue(waterLakeColumns > 15, "Expected subterranean karst water lakes, got " + waterLakeColumns);
        assertTrue(speleothemColumns > 5, "Expected natural speleothem/basalt columns, got " + speleothemColumns);
        assertTrue(lavaTubeColumns > 5, "Expected volcanic lava tubes, got " + lavaTubeColumns);
        // Ensure low-spaghetti tuning: v3/v4 alpine stacks are ~100m taller than v0..v2 (meanH ~289m vs ~188m),
        // adding upper mountain karst/rift/glacial tiers; verify both 2D column footprint and 3D volumetric void ratio.
        double voidRatio = sampledLandColumns > 0 ? (double) columnsWithVoids / sampledLandColumns : 1.0;
        double volumetricRatio = totalRockHeight > 0 ? (double) totalVoidHeight / totalRockHeight : 1.0;
        assertTrue(sampledLandColumns > 0 && voidRatio < 0.78,
            "Cave 2D footprint should stay clean rather than saturated spaghetti (ratio=" + String.format("%.3f", voidRatio) + ")");
        assertTrue(volumetricRatio < 0.18,
            "Cave 3D volumetric void ratio should stay well below spaghetti saturation (vol=" + String.format("%.3f", volumetricRatio) + ")");
    }

    @Test
    void mountainRiftsReceiveWideExteriorPortal() {
        TerrainEngine engine = new TerrainEngine(2026101L, TerrainSettings.defaults());
        var rifts = engine.caves().mountainRiftsIn(-3200, -3200, 3200, 3200);
        int mountainRiftsInPeaks = 0;
        int riftsWithPortal = 0;
        for (var rift : rifts) {
            var center = engine.sample(rift.cx(), rift.cz());
            if (center.height() < TerrainEngine.SEA_LEVEL + 78 || center.lake()) continue;
            mountainRiftsInPeaks++;
            var passages = engine.entrances().aroundChunk(rift.cx() & -16, rift.cz() & -16);
            if (!passages.isEmpty()) riftsWithPortal++;
        }
        assertTrue(mountainRiftsInPeaks > 0, "Expected mountain rifts inside tall mountains");
        assertTrue(riftsWithPortal > 0, "Expected wide exterior portals connecting into giant mountain rifts");
    }

    @Test
    void caveZonesTransitionSmoothlyAcross96BlockBoundaries() {
        TerrainEngine engine = new TerrainEngine(909090L, TerrainSettings.defaults());
        CaveZoneSettings cfg = engine.settings().caves().zones();
        for (int z = 0; z < 512; z += 64) {
            CaveZones left = CaveZones.sample(909090L, 95, z, engine.sample(95, z), engine.bounds(), cfg);
            CaveZones right = CaveZones.sample(909090L, 96, z, engine.sample(96, z), engine.bounds(), cfg);
            assertTrue(Math.abs(left.patch() - right.patch()) < 0.08,
                "Cave zone patch must vary smoothly across 96-block boundary");
        }
    }

    @Test
    void entrancesLinkRiversAndHillsidesIntoNewCaveSystem() {
        TerrainEngine engine = new TerrainEngine(2026101L, TerrainSettings.defaults());
        int chunksWithEntrances = 0;
        for (int cz = -160; cz <= 160; cz += 8) {
            for (int cx = -160; cx <= 160; cx += 8) {
                if (!engine.entrances().aroundChunk(cx * 16, cz * 16).isEmpty()) {
                    chunksWithEntrances++;
                }
            }
        }
        assertTrue(chunksWithEntrances > 10,
            "Expected rivers, mountain rifts, and hillsides to connect into the cave system, got " + chunksWithEntrances);
    }

    @Test
    void glacialAndMountainCavernsScaleAboveY400InsideTallPeaks() {
        TerrainEngine engine = new TerrainEngine(2026102L, TerrainSettings.defaults());
        int glacialAbove400 = 0;
        int massiveCathedralColumns = 0;
        int maxCaveY = Integer.MIN_VALUE;

        for (int z = -3600; z <= 3600; z += 24) {
            for (int x = -3600; x <= 3600; x += 24) {
                TerrainEngine.Column col = engine.sample(x, z);
                if (col.height() < 550) continue;
                TectonicCaveGenerator.Column cave = engine.caves().sample(x, z, col);
                for (var interval : cave.faults()) {
                    if (interval.top() > maxCaveY) maxCaveY = interval.top();
                    if (interval.kind() == TectonicCaveGenerator.KIND_GLACIAL && interval.top() > 400) {
                        glacialAbove400++;
                        assertEquals(TectonicCaveGenerator.GLACIAL_CRUST, cave.at(interval.top() + 1),
                            "Glacial caverns must line their vaulted roof with GLACIAL_CRUST");
                    }
                    if ((interval.kind() == TectonicCaveGenerator.KIND_MOUNTAIN_RIFT
                        || interval.kind() == TectonicCaveGenerator.KIND_GLACIAL)
                        && interval.top() - interval.bottom() >= 100) {
                        massiveCathedralColumns++;
                    }
                }
            }
        }
        assertTrue(maxCaveY > 500, "Caves inside tall mountains must generate well above Y=400, got maxCaveY=" + maxCaveY);
        assertTrue(glacialAbove400 > 20, "Expected high-altitude glacial caverns above Y=400, got " + glacialAbove400);
        assertTrue(massiveCathedralColumns > 15,
            "Expected truly massive (>=100 blocks tall) mountain/glacial caverns inside tall peaks, got " + massiveCathedralColumns);
    }

    @Test
    void undergroundRiversProtectOnlyTheirSleeveWithoutCreatingWallAbove() {
        TerrainEngine engine = new TerrainEngine(2026102L, TerrainSettings.defaults());
        int riverColumnsChecked = 0;
        int cavesAboveUndergroundRiver = 0;

        for (int z = -3600; z <= 3600; z += 16) {
            for (int x = -3600; x <= 3600; x += 16) {
                TerrainEngine.Column col = engine.sample(x, z);
                var river = col.underground();
                if (!river.present()) continue;
                riverColumnsChecked++;
                int shell = engine.caves().riverProtectionShell(river);
                assertTrue(shell >= engine.settings().caves().waterBuffer(),
                    "Protective sleeve must scale with river size and water buffer");
                TectonicCaveGenerator.Column cave = engine.caves().sample(x, z, col);
                for (var interval : cave.faults()) {
                    assertTrue(interval.top() < river.bed() - shell || interval.bottom() > river.ceiling() + shell,
                        "Cave must not breach the underground river's protective rock sleeve");
                    if (interval.bottom() > river.ceiling() + shell) {
                        cavesAboveUndergroundRiver++;
                    }
                }
            }
        }
        assertTrue(riverColumnsChecked > 50, "Expected underground river columns to verify, got " + riverColumnsChecked);
        assertTrue(cavesAboveUndergroundRiver > 10,
            "Caves above underground rivers must NOT be blocked by a solid vertical wall, got " + cavesAboveUndergroundRiver);

        // Verify shell scales with CAVE_RIVER_PROTECTION and river dimensions.
        var smallRiver = new TerrainEngine.UndergroundRiver(80, 82, 88, 0);
        var hugeRiver = new TerrainEngine.UndergroundRiver(80, 90, 104, 0);
        assertTrue(engine.caves().riverProtectionShell(hugeRiver) > engine.caves().riverProtectionShell(smallRiver),
            "Larger rivers must receive a thicker protective rock sleeve");
        TerrainEngine zeroProtect = new TerrainEngine(2026102L,
            TerrainSettings.defaults().withOption(WorldOption.CAVE_RIVER_PROTECTION, 0));
        assertEquals(0, zeroProtect.caves().riverProtectionShell(hugeRiver));
    }

    @Test
    void perCaveHeightBoundsAndDisableTogglesAreRespected() {
        TerrainSettings disabled = TerrainSettings.defaults()
            .withOption(WorldOption.MOUNTAIN_CAVE_SCALE, 0)
            .withOption(WorldOption.GLACIAL_CAVE_SCALE, 0)
            .withOption(WorldOption.MANTLE_CAVERN_SCALE, 0)
            .withOption(WorldOption.LAVA_TUBE_SCALE, 0)
            .withOption(WorldOption.LAVA_LAKE_CHANCE, 0);
        TerrainEngine offEngine = new TerrainEngine(2026101L, disabled);
        for (int z = -1600; z <= 1600; z += 32) {
            for (int x = -1600; x <= 1600; x += 32) {
                TerrainEngine.Column col = offEngine.sample(x, z);
                TectonicCaveGenerator.Column cave = offEngine.caves().sample(x, z, col);
                for (var iv : cave.faults()) {
                    assertNotEquals(TectonicCaveGenerator.KIND_MOUNTAIN_RIFT, iv.kind());
                    assertNotEquals(TectonicCaveGenerator.KIND_GLACIAL, iv.kind());
                    assertNotEquals(TectonicCaveGenerator.KIND_MANTLE, iv.kind());
                    assertNotEquals(TectonicCaveGenerator.KIND_LAVA_TUBE, iv.kind());
                    assertEquals(TerrainEngine.NO_WATER, iv.lava());
                }
            }
        }

        TerrainSettings bounded = TerrainSettings.defaults()
            .withOption(WorldOption.KARST_DENSITY, 0)
            .withOption(WorldOption.CHAMBER_SCALE, 0)
            .withOption(WorldOption.FAULT_CHANCE, 0)
            .withOption(WorldOption.VADOSE_SHAFT_SCALE, 0)
            .withOption(WorldOption.LAVA_TUBE_SCALE, 0)
            .withOption(WorldOption.SEA_CAVE_SCALE, 0)
            .withOption(WorldOption.MOUNTAIN_CAVE_SCALE, 0)
            .withOption(WorldOption.GLACIAL_CAVE_MIN_Y, 500)
            .withOption(WorldOption.GLACIAL_CAVE_MAX_Y, 750)
            .withOption(WorldOption.MANTLE_MIN_Y, -48)
            .withOption(WorldOption.MANTLE_MAX_Y, 10);
        TerrainEngine boundedEngine = new TerrainEngine(2026102L, bounded);
        int boundedGlacial = 0;
        int boundedMantle = 0;
        for (int z = -2400; z <= 2400; z += 32) {
            for (int x = -2400; x <= 2400; x += 32) {
                TerrainEngine.Column col = boundedEngine.sample(x, z);
                TectonicCaveGenerator.Column cave = boundedEngine.caves().sample(x, z, col);
                for (var iv : cave.faults()) {
                    if (iv.kind() == TectonicCaveGenerator.KIND_GLACIAL) {
                        boundedGlacial++;
                        assertTrue(iv.bottom() >= 500 && iv.top() <= 750,
                            "Glacial cavern escaped custom Y bounds [500..750]: [" + iv.bottom() + ".." + iv.top() + "]");
                    }
                    if (iv.kind() == TectonicCaveGenerator.KIND_MANTLE) {
                        boundedMantle++;
                        assertTrue(iv.bottom() >= -48 && iv.top() <= 10,
                            "Mantle cavern escaped custom Y bounds [-48..10]: [" + iv.bottom() + ".." + iv.top() + "]");
                    }
                }
            }
        }
        assertTrue(boundedGlacial > 5, "Expected glacial caverns inside custom [500..750] Y band, got " + boundedGlacial);
        assertTrue(boundedMantle > 10, "Expected mantle caverns inside custom [-48..10] Y band, got " + boundedMantle);
    }

    @Test
    void caveLakesAreStrictlyFlatInsideMountainRifts() {
        TerrainSettings riftsOnly = TerrainSettings.defaults()
            .withOption(WorldOption.KARST_DENSITY, 0)
            .withOption(WorldOption.CHAMBER_SCALE, 0)
            .withOption(WorldOption.FAULT_CHANCE, 0)
            .withOption(WorldOption.VADOSE_SHAFT_SCALE, 0)
            .withOption(WorldOption.LAVA_TUBE_SCALE, 0)
            .withOption(WorldOption.SEA_CAVE_SCALE, 0)
            .withOption(WorldOption.GLACIAL_CAVE_SCALE, 0)
            .withOption(WorldOption.MANTLE_CAVERN_SCALE, 0)
            .withOption(WorldOption.CAVE_WATER_LAKE_CHANCE, 1.0);
        TerrainEngine engine = new TerrainEngine(2026102L, riftsOnly);
        var rifts = engine.caves().mountainRiftsIn(-3000, -3000, 3000, 3000);
        int checkedPools = 0;
        for (var rift : rifts) {
            int expectedWater = TerrainEngine.NO_WATER;
            int wetColumns = 0;
            for (int dz = -60; dz <= 60; dz += 4) {
                for (int dx = -60; dx <= 60; dx += 4) {
                    int x = rift.cx() + dx;
                    int z = rift.cz() + dz;
                    TerrainEngine.Column col = engine.sample(x, z);
                    TectonicCaveGenerator.Column cave = engine.caves().sample(x, z, col);
                    for (var iv : cave.faults()) {
                        if (iv.kind() == TectonicCaveGenerator.KIND_MOUNTAIN_RIFT && iv.water() != TerrainEngine.NO_WATER) {
                            if (expectedWater == TerrainEngine.NO_WATER) {
                                expectedWater = iv.water();
                            } else {
                                assertEquals(expectedWater, iv.water(),
                                    "Mountain rift lake surface must be strictly flat, not wavy/sloped!");
                            }
                            wetColumns++;
                        }
                    }
                }
            }
            if (wetColumns >= 10) checkedPools++;
        }
        assertTrue(checkedPools > 0, "Expected at least one mountain rift lake to verify flatness");
    }

    @Test
    void perchedCaveFluidsAlwaysSitOnSolidStoneBowl() {
        TerrainEngine engine = new TerrainEngine(2026101L, TerrainSettings.defaults());
        int checkedFluidColumns = 0;
        for (int z = -2000; z <= 2000; z += 16) {
            for (int x = -2000; x <= 2000; x += 16) {
                TerrainEngine.Column col = engine.sample(x, z);
                if (col.waterLevel() > col.height()) continue;
                TectonicCaveGenerator.Column cave = engine.caves().sample(x, z, col);
                for (var iv : cave.faults()) {
                    int fTop = iv.lava() != TerrainEngine.NO_WATER ? iv.lava() : iv.water();
                    if (fTop == TerrainEngine.NO_WATER) continue;
                    checkedFluidColumns++;
                    for (int dy = 1; dy <= 3; dy++) {
                        int yBelow = iv.bottom() - dy;
                        int belowCell = cave.at(yBelow);
                        assertNotEquals(TectonicCaveGenerator.AIR, belowCell,
                            "Perched cave fluid at (" + x + "," + iv.bottom() + "," + z
                                + ") must have a >=3-block stone bowl floor underneath, found AIR at y=" + yBelow);
                    }
                }
            }
        }
        assertTrue(checkedFluidColumns > 40, "Expected >=40 cave fluid columns sampled, got " + checkedFluidColumns);
    }
}
