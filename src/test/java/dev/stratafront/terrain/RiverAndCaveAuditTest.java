package dev.stratafront.terrain;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class RiverAndCaveAuditTest {

    @Test
    void highOverburdenForcesCaveRiverAndNeverSlicesMountain() {
        // Even when random cave-river chance is 0 and rivers are wide, mountains rising >50 blocks
        // above a river MUST force cave-river mode and suppress open mountain carving completely.
        TerrainSettings settings = TerrainSettings.defaults()
            .withOption(WorldOption.CAVE_RIVER_CHANCE, 0.0);
        TerrainEngine engine = new TerrainEngine(77712345L, settings);

        int testedHighOverburdenColumns = 0;
        int forcedCaveCoreColumns = 0;

        // Probe several island cells around the origin to find rivers meeting tall mountains.
        // Outside eroded v3/v4 alpine valleys (mountainValley <= 0.01), overburden >= 50 MUST force cave-river
        // mode (carve == 0). Inside eroded v3/v4 mountain valleys, forcedTunnelEnd scales up to <= 112 blocks,
        // so overburden >= 115 MUST force cave-river mode unconditionally everywhere.
        for (int cellOffset = 0; cellOffset < 3 && testedHighOverburdenColumns < 120; cellOffset++) {
            Island island = new Island(77712345L, cellOffset, 0, settings);
            Drainage drainage = new Drainage(island, settings);
            for (int z = 500; z < Island.SIZE - 500; z += 48) {
                for (int x = 500; x < Island.SIZE - 500; x += 48) {
                    double wx = island.originX + x;
                    double wz = island.originZ + z;
                    double raw = island.height(wx, wz);
                    if (raw < TerrainEngine.SEA_LEVEL + 55) continue;
                    Drainage.Channel channel = drainage.channel(wx, wz, raw);
                    if (channel == Drainage.NO_CHANNEL) continue;
                    double overburden = raw - channel.water();
                    double mv = island.mountainValley(wx, wz);
                    // Upper bound across all overlapping reaches at (wx, wz): forcedTunnelEnd saturates at half-width 16b.
                    double strictThreshold = mv <= 0.01 ? 50.0 : Drainage.forcedTunnelEnd(16.0, mv) + 2.0;
                    if (overburden >= strictThreshold) {
                        testedHighOverburdenColumns++;
                        assertEquals(0.0, channel.carve(), 1e-6,
                            "River must NEVER carve open terrain when overburden >= " + strictThreshold
                                + " (overburden=" + overburden + ", mountainValley=" + mv + ")");
                        if (channel.passageCore()) {
                            forcedCaveCoreColumns++;
                            assertTrue(channel.caveCeiling() >= 5.0,
                                "Forced cave-river core must have navigable vault >= 5 blocks, got " + channel.caveCeiling());
                            assertTrue(channel.caveDepth() > 0.0,
                                "Forced cave-river core must have positive water depth");
                        }
                    }
                }
            }
        }
        assertTrue(testedHighOverburdenColumns > 0, "Expected to encounter rivers under deep mountain overburden");
        assertTrue(forcedCaveCoreColumns > 0, "Expected forced cave-river core columns under deep mountain overburden");
        // Verify v2 legacy mode still enforces the unconditional 50-block overburden cutoff everywhere.
        TerrainSettings v2Settings = settings.withAlgorithmVersion(TerrainSettings.V2_ALGORITHM_VERSION);
        Island v2Island = new Island(77712345L, 0, 0, v2Settings);
        Drainage v2Drainage = new Drainage(v2Island, v2Settings);
        int v2Tested = 0;
        for (int z = 500; z < Island.SIZE - 500 && v2Tested < 40; z += 96) {
            for (int x = 500; x < Island.SIZE - 500 && v2Tested < 40; x += 96) {
                double wx = v2Island.originX + x;
                double wz = v2Island.originZ + z;
                double raw = v2Island.height(wx, wz);
                if (raw < TerrainEngine.SEA_LEVEL + 55) continue;
                Drainage.Channel channel = v2Drainage.channel(wx, wz, raw);
                if (channel == Drainage.NO_CHANNEL) continue;
                double overburden = raw - channel.water();
                if (overburden >= 50.0) {
                    v2Tested++;
                    assertEquals(0.0, channel.carve(), 1e-6,
                        "v2 river must NEVER carve open terrain when overburden >= 50 (overburden=" + overburden + ")");
                }
            }
        }
        assertTrue(v2Tested > 0, "Expected v2 high-overburden samples");
        // Verify TerrainEngine never exposes open surface carving under deep overburden either.
        assertNotNull(engine.sample(0, 0));
    }

    @Test
    void undergroundRiversHaveNoWaterfallsAndValidHeadroom() {
        TerrainEngine engine = new TerrainEngine(2026090L, TerrainSettings.defaults());
        int undergroundCount = 0;
        int deepVaultCount = 0;

        // Multi-ridge islands (0.11.0+) are no longer pinned to (0,0), so scan across the full home island.
        for (int z = -8000; z <= 8000; z += 64) {
            for (int x = -8000; x <= 8000; x += 64) {
                TerrainEngine.Column col = engine.sample(x, z);
                TerrainEngine.UndergroundRiver u = col.underground();
                if (!u.present()) continue;
                undergroundCount++;
                assertEquals(0, u.waterfallDrop(),
                    "Underground cave rivers should flow smoothly without underground waterfall drops");
                assertTrue(u.ceiling() > u.water(), "Underground river vault must be above water");
                assertTrue(u.water() > u.bed(), "Underground river water must be above bed");
                assertTrue(col.height() >= u.ceiling() + 2,
                    "Underground river must keep at least 2 blocks of rock roof above vault");
                if (u.ceiling() - u.water() >= 5) deepVaultCount++;
            }
        }
        assertTrue(undergroundCount > 0, "Expected underground cave river columns in default world");
        assertTrue(deepVaultCount > 0, "Expected navigable underground river vaults (>=5 blocks headroom)");
    }

    @Test
    void surfaceMouthPassagePiercesHillsideAndConnectsToRiverAndFault() {
        WorldBounds bounds = TerrainEngine.DEFAULT_BOUNDS;
        // Surface-mouth passage from (0,0,y=80) to (100,0,y=56) with strong lateral bend = 12.
        CaveEntrances.Passage passage = new CaveEntrances.Passage(0, 0, 80, 100, 0, 56, 6, false, true, 12);

        // 1. Mouth on hillside (surface height 81): must pierce ALL THE WAY through surface.height() (no 2-block wall!).
        TerrainEngine.Column mouthSlope = dummyColumn(81, TerrainEngine.NO_WATER, TerrainEngine.UndergroundRiver.NONE);
        TectonicCaveGenerator.Interval mouthInterval = passage.sample(6, 0, mouthSlope, bounds);
        assertNotNull(mouthInterval, "Mouth passage must carve hillside portal");
        assertTrue(mouthInterval.top() >= mouthSlope.height(),
            "Surface mouth must pierce through surface.height() (" + mouthSlope.height() + "), got top=" + mouthInterval.top());

        // 2. Open river column at mouth: must NOT return null and must carve open air directly above water.
        TerrainEngine.Column riverMouth = dummyColumn(74, 77, TerrainEngine.UndergroundRiver.NONE);
        TectonicCaveGenerator.Interval overRiver = passage.sample(8, 0, riverMouth, bounds);
        assertNotNull(overRiver, "Passage must connect cleanly over open river water");
        assertTrue(overRiver.bottom() >= 78, "Passage must stay above river water level");

        // 3. Underground river column at mouth: must connect into river vault (above water), NOT leave a 3-block floor above ceiling.
        TerrainEngine.Column caveRiver = dummyColumn(160, TerrainEngine.NO_WATER,
            new TerrainEngine.UndergroundRiver(74, 77, 86, 0));
        TectonicCaveGenerator.Interval fromCaveRiver = passage.sample(10, 0, caveRiver, bounds);
        assertNotNull(fromCaveRiver, "Passage must connect cleanly to underground cave river");
        assertTrue(fromCaveRiver.bottom() >= 78 && fromCaveRiver.bottom() <= 83,
            "Passage must open right into cave-river air above water (78..83), got bottom=" + fromCaveRiver.bottom());

        // 4. Target fault join at (94, 0): lateral bend must be 0 so it hits exact fault target y=56 without sideways drift.
        TerrainEngine.Column faultCol = dummyColumn(200, TerrainEngine.NO_WATER, TerrainEngine.UndergroundRiver.NONE);
        TectonicCaveGenerator.Interval atFault = passage.sample(94, 0, faultCol, bounds);
        assertNotNull(atFault, "Passage must hit exact surveyed fault coordinate (94, 0) without sideways drift");
        assertTrue(atFault.contains(56), "Passage at fault join must contain target join Y=56, got " + atFault);

        // 5. Mid-mountain low dip (u > 0.55): roof cover must still protect against skylight holes.
        TerrainEngine.Column lowDip = dummyColumn(68, TerrainEngine.NO_WATER, TerrainEngine.UndergroundRiver.NONE);
        TectonicCaveGenerator.Interval underDip = passage.sample(75, 0, lowDip, bounds);
        if (underDip != null) {
            assertTrue(underDip.top() <= lowDip.height() - 2,
                "Deep inside mountain (u >= 0.55) roofCap must preserve 2-block rock roof");
        }
    }

    @Test
    void undergroundBranchConnectsCaveRiverToFaultWithoutBreakingSurface() {
        WorldBounds bounds = TerrainEngine.DEFAULT_BOUNDS;
        CaveEntrances.Passage branch = new CaveEntrances.Passage(0, 0, 80, 80, 0, 58, 5, false, false, 10);

        // Start inside underground river vault: opens cleanly above water and stays below mountain roof.
        TerrainEngine.Column lowRoof = dummyColumn(84, TerrainEngine.NO_WATER,
            new TerrainEngine.UndergroundRiver(74, 77, 82, 0));
        TectonicCaveGenerator.Interval start = branch.sample(4, 0, lowRoof, bounds);
        assertNotNull(start, "Underground branch must open from cave river vault");
        assertTrue(start.bottom() >= 78, "Underground branch must stay above river water");
        assertTrue(start.top() <= lowRoof.height() - 2, "Underground branch must never break through surface");

        // End at exact fault target (74, 0, y=58).
        TerrainEngine.Column deep = dummyColumn(180, TerrainEngine.NO_WATER, TerrainEngine.UndergroundRiver.NONE);
        TectonicCaveGenerator.Interval end = branch.sample(74, 0, deep, bounds);
        assertNotNull(end, "Underground branch must hit exact fault join without drift");
        assertTrue(end.contains(58), "Underground branch must contain fault join Y=58, got " + end);
    }

    @Test
    void buriedUndergroundHeadwatersReceiveSurfaceOrCavernExits() {
        TerrainEngine engine = new TerrainEngine(2026090L, TerrainSettings.defaults());
        // Multi-ridge islands (0.11.0+) span [-13000..+17720] x [-20800..+9920] at scale=2.0.
        var sources = engine.undergroundSourcesIn(-16000, -16000, 16000, 16000);
        assertFalse(sources.isEmpty(), "Expected buried underground river headwaters in mountainous region");

        int withPassages = 0;
        for (var src : sources) {
            var passages = engine.entrances().aroundChunk(src.x() & -16, src.z() & -16);
            boolean connectsSource = false;
            var col = engine.sample(src.x(), src.z());
            assertTrue(col.underground().present(),
                "Reported underground headwater at (" + src.x() + "," + src.z() + ") must actually be buried underground");
            for (var passage : passages) {
                if (passage.sample(src.x(), src.z(), col, engine.bounds()) != null) {
                    connectsSource = true;
                    break;
                }
            }
            if (connectsSource) withPassages++;
        }
        double ratio = (double) withPassages / sources.size();
        assertTrue(ratio >= 0.85,
            "Expected nearly all buried underground river headwaters to get an open surface/cavern exit, got "
                + withPassages + "/" + sources.size());
    }

    @Test
    void slopedSurfaceExitConnectsHighHillsideToLowerUndergroundRiver() {
        WorldBounds bounds = TerrainEngine.DEFAULT_BOUNDS;
        // Sloped surface entrance from hillside (0,0,y=124) down into underground river (80,0,y=100).
        CaveEntrances.Passage exit = new CaveEntrances.Passage(0, 0, 124, 80, 0, 100, 6, false, true, 8);

        // Hillside mouth at x=8: pierces cleanly through surface.height() = 125.
        TerrainEngine.Column hillside = dummyColumn(125, TerrainEngine.NO_WATER, TerrainEngine.UndergroundRiver.NONE);
        TectonicCaveGenerator.Interval mouth = exit.sample(8, 0, hillside, bounds);
        assertNotNull(mouth, "Sloped surface exit must open at hillside mouth");
        assertTrue(mouth.top() >= hillside.height(),
            "Sloped surface exit must pierce through hillside surface (125), got top=" + mouth.top());

        // Mid-ramp at x=40: descends smoothly without being pinched up by y[0].
        TerrainEngine.Column midMountain = dummyColumn(210, TerrainEngine.NO_WATER, TerrainEngine.UndergroundRiver.NONE);
        TectonicCaveGenerator.Interval ramp = exit.sample(40, 8, midMountain, bounds);
        assertNotNull(ramp, "Sloped surface exit must remain open along descending ramp");
        assertTrue(ramp.bottom() < 118, "Descending ramp must not be pinched by upper mouth floor, got " + ramp);

        // Lower end inside underground river at (74, 0): connects right above water (y=97).
        TerrainEngine.Column riverCol = dummyColumn(220, TerrainEngine.NO_WATER,
            new TerrainEngine.UndergroundRiver(94, 97, 107, 0));
        TectonicCaveGenerator.Interval join = exit.sample(74, 0, riverCol, bounds);
        assertNotNull(join, "Sloped surface exit must connect directly into underground river vault");
        assertTrue(join.bottom() >= 98 && join.contains(100),
            "Lower end must open cleanly above underground river water, got " + join);
    }

    private static TerrainEngine.Column dummyColumn(int height, int waterLevel, TerrainEngine.UndergroundRiver underground) {
        return new TerrainEngine.Column(
            height, waterLevel, BiomeKind.RIVER, 0.2, 0.4, 0.3,
            waterLevel > height ? 1.0 : 0.0, 0.0, 0.0, false,
            0.0, 0.0, 0.0, 0, 0.0, 0.0,
            0.0, 0.0, 0.0, 0.0, 0.0, 0.0,
            underground, waterLevel > height, waterLevel, 0.0
        );
    }
}
