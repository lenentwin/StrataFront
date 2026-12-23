package dev.stratafront.terrain;

import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class RockStrataTest {
    private static final long R4_SEED = -7282931717569368816L;
    private static final int R4_X = -4120;
    private static final int R4_Z = -880;

    @Test
    void v1AndV2WithoutWaterWindTracesProduceBitIdenticalResistanceAndRock() {
        TerrainSettings v1Default = TerrainSettings.defaults()
            .withAlgorithmVersion(TerrainSettings.V1_ALGORITHM_VERSION);
        TerrainSettings v2OffDefault = TerrainSettings.defaults();
        TerrainSettings v1Thick = v1Default.withOption(WorldOption.STRATA_THICKNESS, 56.0);
        TerrainSettings v1OnThick = v1Thick.withOption(WorldOption.WATER_WIND_TRACES, 1);
        TerrainSettings v2OffThick = v2OffDefault.withOption(WorldOption.STRATA_THICKNESS, 56.0);
        TerrainSettings v2OnThick = v2OffThick.withOption(WorldOption.WATER_WIND_TRACES, 1);

        TerrainEngine engV1 = new TerrainEngine(R4_SEED, v1Default);
        TerrainEngine engV2Off = new TerrainEngine(R4_SEED, v2OffDefault);
        TerrainEngine engV1Thick = new TerrainEngine(R4_SEED, v1Thick);
        TerrainEngine engV1OnThick = new TerrainEngine(R4_SEED, v1OnThick);
        TerrainEngine engV2OffThick = new TerrainEngine(R4_SEED, v2OffThick);
        TerrainEngine engV2OnThick = new TerrainEngine(R4_SEED, v2OnThick);

        int thickDiffs = 0;
        int totalSamples = 0;
        for (int gz = -6; gz <= 6; gz++) {
            for (int gx = -6; gx <= 6; gx++) {
                int x = R4_X + gx * 19;
                int z = R4_Z + gz * 19;
                TerrainEngine.Column refCol = engV1.sample(x, z);
                TerrainEngine.Column v2Col = engV2Off.sample(x, z);
                assertEquals(Double.doubleToRawLongBits(refCol.strataOffset()),
                    Double.doubleToRawLongBits(v2Col.strataOffset()));
                assertEquals(Double.doubleToRawLongBits(refCol.mineral()),
                    Double.doubleToRawLongBits(v2Col.mineral()));
                assertEquals(Double.doubleToRawLongBits(refCol.fold()),
                    Double.doubleToRawLongBits(v2Col.fold()));

                for (int y = -24; y <= 240; y += 17) {
                    totalSamples++;
                    long legacyBits = Double.doubleToRawLongBits(
                        RockStrata.bedrockResistance(R4_SEED, x, y, z, RockStrata.LEGACY_THICKNESS));
                    assertEquals(legacyBits, Double.doubleToRawLongBits(engV1.bedrockResistanceAt(x, y, z)));
                    assertEquals(legacyBits, Double.doubleToRawLongBits(engV2Off.bedrockResistanceAt(x, y, z)));
                    assertEquals(legacyBits, Double.doubleToRawLongBits(engV1Thick.bedrockResistanceAt(x, y, z)));
                    assertEquals(legacyBits, Double.doubleToRawLongBits(engV1OnThick.bedrockResistanceAt(x, y, z)));
                    assertEquals(legacyBits, Double.doubleToRawLongBits(engV2OffThick.bedrockResistanceAt(x, y, z)));

                    long customBits = Double.doubleToRawLongBits(
                        RockStrata.bedrockResistance(R4_SEED, x, y, z, 56.0));
                    assertEquals(customBits, Double.doubleToRawLongBits(engV2OnThick.bedrockResistanceAt(x, y, z)));
                    if (customBits != legacyBits) {
                        thickDiffs++;
                    }

                    // Identical rock() classification for identical column geology when water_wind_traces is off
                    assertEquals(engV1.rock(x, y, z, refCol), engV2Off.rock(x, y, z, refCol));
                    assertEquals(engV1Thick.rock(x, y, z, refCol), engV2OffThick.rock(x, y, z, refCol));

                    // Disabled water_wind_traces always returns NONE and zero recess
                    assertSame(RockStrata.Contact.NONE, engV2Off.rockContactAt(x, y, z, v2Col));
                    assertEquals(0.0, engV2Off.capLedgeRecessAt(x, y, z, v2Col));
                }
            }
        }
        assertTrue(thickDiffs > totalSamples / 4,
            "v2 + water_wind_traces must use configured strataThickness in bedrockResistance: "
                + thickDiffs + "/" + totalSamples);
    }

    @Test
    void waterWindTracesProducesFiniteDippingLensesWithBoundedThicknessAndSpan() {
        TerrainSettings settings = TerrainSettings.defaults().withOption(WorldOption.WATER_WIND_TRACES, 1);
        TerrainEngine engine = new TerrainEngine(R4_SEED, settings);
        double thickness = engine.strataThickness();
        double period = RockStrata.contactPeriod(thickness);

        int lensesChecked = 0;
        int capLensesWithRecess = 0;
        Set<Long> visitedGlobal = new HashSet<>();

        for (int z = -1100; z <= -700 && lensesChecked < 8; z += 18) {
            for (int x = -4350; x <= -3850 && lensesChecked < 8; x += 18) {
                double off = RockStrata.strataOffset(R4_SEED, x, z);
                double min = RockStrata.mineral(R4_SEED, x, z);
                double fold = RockStrata.fold(R4_SEED, x, z);
                double folded = RockStrata.foldedLevel(100.0, off, min, fold);
                int band = (int) Math.round(folded / period);
                double cy = RockStrata.contactElevationForBand(band, 100.0, off, min, fold, period);
                int centerY = (int) Math.round(cy);

                RockStrata.Contact seedContact = RockStrata.contactLens(
                    R4_SEED, x, centerY, z, off, min, fold, thickness);
                if (!seedContact.inLens()) continue;

                long startKey = pack(x, z, band);
                if (!visitedGlobal.add(startKey)) continue;

                // Flood-fill the entire connected lens component on this single stratum band
                Set<Long> component = new HashSet<>();
                ArrayDeque<int[]> queue = new ArrayDeque<>();
                queue.add(new int[]{x, z});
                component.add(pack(x, z, band));

                int minX = x, maxX = x, minZ = z, maxZ = z;
                int maxVertThick = 0;
                double minElev = Double.POSITIVE_INFINITY;
                double maxElev = Double.NEGATIVE_INFINITY;
                boolean expectedDark = seedContact.darkAccent();
                boolean expectedCap = seedContact.nearCap();
                boolean foundRecess = false;

                while (!queue.isEmpty()) {
                    int[] pt = queue.poll();
                    int px = pt[0], pz = pt[1];
                    minX = Math.min(minX, px);
                    maxX = Math.max(maxX, px);
                    minZ = Math.min(minZ, pz);
                    maxZ = Math.max(maxZ, pz);

                    double pOff = RockStrata.strataOffset(R4_SEED, px, pz);
                    double pMin = RockStrata.mineral(R4_SEED, px, pz);
                    double pFold = RockStrata.fold(R4_SEED, px, pz);
                    double pCy = RockStrata.contactElevationForBand(band, 100.0, pOff, pMin, pFold, period);
                    minElev = Math.min(minElev, pCy);
                    maxElev = Math.max(maxElev, pCy);

                    int yBase = (int) Math.round(pCy);
                    int vertCount = 0;
                    for (int y = yBase - 6; y <= yBase + 6; y++) {
                        RockStrata.Contact c = RockStrata.contactLens(
                            R4_SEED, px, y, pz, pOff, pMin, pFold, thickness);
                        if (c.inLens()) {
                            vertCount++;
                            assertEquals(expectedDark, c.darkAccent(), "Polarity must stay uniform across a lens");
                            assertEquals(expectedCap, c.nearCap(), "Cap flag must stay uniform across a lens");
                            assertTrue(c.strength() > 0.0 && c.strength() <= 1.0);
                            assertEquals(0.0, RockStrata.capLedgeRecess(
                                R4_SEED, px, y, pz, pOff, pMin, pFold, thickness),
                                "Cap lens itself must never be recessed");
                        } else {
                            double recess = RockStrata.capLedgeRecess(
                                R4_SEED, px, y, pz, pOff, pMin, pFold, thickness);
                            assertTrue(recess >= 0.0 && recess <= 1.6, "Recess out of [0, 1.6]: " + recess);
                            if (recess > 0.25) {
                                assertTrue(expectedCap, "Only cap lenses may produce soft-bed recess");
                                assertTrue(y < yBase, "Recess must occur beneath the cap lens");
                                foundRecess = true;
                            }
                        }
                    }
                    assertTrue(vertCount >= 1 && vertCount <= 5,
                        "Per-column vertical lens thickness must be in [1, 5], got " + vertCount);
                    maxVertThick = Math.max(maxVertThick, vertCount);

                    // Guard against any infinite stripe runaway
                    assertTrue(component.size() < 6000, "Lens component must remain finite");

                    for (int[] dir : new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
                        int nx = px + dir[0];
                        int nz = pz + dir[1];
                        long nKey = pack(nx, nz, band);
                        if (component.contains(nKey)) continue;
                        if (hasLensOnBand(R4_SEED, nx, nz, band, period, thickness)) {
                            component.add(nKey);
                            visitedGlobal.add(nKey);
                            queue.add(new int[]{nx, nz});
                        }
                    }
                }

                int spanX = maxX - minX + 1;
                int spanZ = maxZ - minZ + 1;
                int maxSpan = Math.max(spanX, spanZ);

                assertTrue(maxVertThick >= 2 && maxVertThick <= 5,
                    "Lens core vertical thickness must be 2..5 blocks, got " + maxVertThick);
                assertTrue(maxSpan >= 30 && maxSpan <= 90,
                    "Lens horizontal span must be 30..90 blocks, got spanX=" + spanX + ", spanZ=" + spanZ);
                assertTrue(maxElev - minElev > 0.25,
                    "Lens must dip across world space rather than staying flat: deltaY=" + (maxElev - minElev));

                // Verify clean pinch-out to zero outside both horizontal ends
                int midZ = (minZ + maxZ) / 2;
                assertFalse(hasLensOnBand(R4_SEED, minX - 2, midZ, band, period, thickness),
                    "Lens must pinch out cleanly west of minX");
                assertFalse(hasLensOnBand(R4_SEED, maxX + 2, midZ, band, period, thickness),
                    "Lens must pinch out cleanly east of maxX");

                if (expectedCap && foundRecess) {
                    capLensesWithRecess++;
                }
                lensesChecked++;
            }
        }

        assertTrue(lensesChecked >= 6, "Expected to discover at least 6 finite dipping lenses, got " + lensesChecked);
        assertTrue(capLensesWithRecess >= 1, "Expected at least one resistant cap lens with soft-bed recess");
    }

    @Test
    void zeroSeamDiscontinuityAcrossChunkBoundaries() {
        TerrainSettings settings = TerrainSettings.defaults().withOption(WorldOption.WATER_WIND_TRACES, 1);
        TerrainEngine engine = new TerrainEngine(R4_SEED, settings);
        double thickness = engine.strataThickness();
        double period = RockStrata.contactPeriod(thickness);

        // Seam 1: x = 15 | x = 16 across z in [-240, 240]
        int xCrossings = verifyChunkSeam(engine, thickness, period, true, 15, -240, 240);
        // Seam 2: z = -1 | z = 0 across x in [-240, 240]
        int zCrossings = verifyChunkSeam(engine, thickness, period, false, -1, -240, 240);

        assertTrue(xCrossings >= 20, "Expected lenses crossing x=15/16 chunk seam, got " + xCrossings);
        assertTrue(zCrossings >= 20, "Expected lenses crossing z=-1/0 chunk seam, got " + zCrossings);
    }

    private static int verifyChunkSeam(TerrainEngine engine, double thickness, double period,
                                       boolean verticalXSeam, int fixedCoord, int from, int to) {
        int crossings = 0;
        for (int t = from; t <= to; t++) {
            int xA = verticalXSeam ? fixedCoord : t;
            int zA = verticalXSeam ? t : fixedCoord;
            int xB = verticalXSeam ? fixedCoord + 1 : t;
            int zB = verticalXSeam ? t : fixedCoord + 1;

            TerrainEngine.Column colA = engine.sample(xA, zA);
            TerrainEngine.Column colB = engine.sample(xB, zB);

            double fA = RockStrata.foldedLevel(100.0, colA.strataOffset(), colA.mineral(), colA.fold());
            int band = (int) Math.round(fA / period);
            double elevA = RockStrata.contactElevationForBand(
                band, 100.0, colA.strataOffset(), colA.mineral(), colA.fold(), period);
            double elevB = RockStrata.contactElevationForBand(
                band, elevA, colB.strataOffset(), colB.mineral(), colB.fold(), period);
            assertEquals(band * period,
                RockStrata.foldedLevel(elevA, colA.strataOffset(), colA.mineral(), colA.fold()), 1e-5);
            assertEquals(band * period,
                RockStrata.foldedLevel(elevB, colB.strataOffset(), colB.mineral(), colB.fold()), 1e-5);
            double seamStep = elevB - elevA;
            assertTrue(Math.abs(seamStep) <= 1.5,
                "Contact elevation jump across chunk seam at " + xA + "," + zA + ": " + seamStep);

            double resA = engine.bedrockResistanceAt(xA, 100, zA);
            double resB = engine.bedrockResistanceAt(xB, 100, zB);
            assertTrue(Math.abs(resB - resA) < 0.06,
                "Bedrock resistance jump across chunk seam: " + Math.abs(resB - resA));

            int ySampleA = (int) Math.round(elevA);
            int ySampleB = (int) Math.round(elevB);
            RockStrata.Contact cA = engine.rockContactAt(xA, ySampleA, zA, colA);
            RockStrata.Contact cB = engine.rockContactAt(xB, ySampleB, zB, colB);
            if (cA.inLens() && cB.inLens()) {
                crossings++;
                assertEquals(cA.darkAccent(), cB.darkAccent(), "Accent flipped across chunk boundary");
                assertEquals(cA.nearCap(), cB.nearCap(), "Cap flag flipped across chunk boundary");
                if (cA.strength() >= 0.40 && cB.strength() >= 0.40) {
                    assertTrue(Math.abs(cA.strength() - cB.strength()) < 0.30,
                        "Core strength jumped along dipping contact across chunk seam: " + cA.strength() + " vs " + cB.strength());
                }

                double peakRecA = 0.0, peakRecB = 0.0;
                for (int dy = -6; dy <= -1; dy++) {
                    peakRecA = Math.max(peakRecA, engine.capLedgeRecessAt(xA, ySampleA + dy, zA, colA));
                    peakRecB = Math.max(peakRecB, engine.capLedgeRecessAt(xB, ySampleB + dy, zB, colB));
                }
                assertTrue(peakRecA >= 0.0 && peakRecA <= 1.6001 && peakRecB >= 0.0 && peakRecB <= 1.6001,
                    "Cap ledge recess out of [0, 1.6]: " + peakRecA + " vs " + peakRecB);
                assertTrue(Math.abs(peakRecA - peakRecB) < 0.50,
                    "Peak cap ledge recess jumped across chunk seam: " + peakRecA + " vs " + peakRecB);
            }
        }
        return crossings;
    }

    @Test
    void contactElevationContinuityBetweenMainlandCliffAndOffshoreStackOnR4() {
        TerrainSettings settings = TerrainSettings.defaults().withOption(WorldOption.WATER_WIND_TRACES, 1);
        TerrainEngine engine = new TerrainEngine(R4_SEED, settings);
        double thickness = engine.strataThickness();
        double period = RockStrata.contactPeriod(thickness);

        // Compute outward sea normal at R4 (-4120, -880)
        double dInX = engine.inlandAt(R4_X + 12, R4_Z) - engine.inlandAt(R4_X - 12, R4_Z);
        double dInZ = engine.inlandAt(R4_X, R4_Z + 12) - engine.inlandAt(R4_X, R4_Z - 12);
        double grad = Math.hypot(dInX, dInZ);
        double seaX = grad > 1e-6 ? -dInX / grad : 1.0;
        double seaZ = grad > 1e-6 ? -dInZ / grad : 0.0;
        double tanX = -seaZ;
        double tanZ = seaX;

        // 1. Verify smooth block-by-block contact plane continuity across a 24-block sea gap at R4
        TerrainEngine.Column mainlandCol = engine.sample(R4_X, R4_Z);
        double refY = TerrainEngine.SEA_LEVEL + 26.0;
        int baseBand = (int) Math.round(
            RockStrata.foldedLevel(refY, mainlandCol.strataOffset(), mainlandCol.mineral(), mainlandCol.fold()) / period);
        double prevY = RockStrata.contactElevationForBand(
            baseBand, refY, mainlandCol.strataOffset(), mainlandCol.mineral(), mainlandCol.fold(), period);
        double startY = prevY;

        for (int step = 1; step <= 24; step++) {
            int sx = (int) Math.round(R4_X + seaX * step);
            int sz = (int) Math.round(R4_Z + seaZ * step);
            TerrainEngine.Column col = engine.sample(sx, sz);
            double curY = RockStrata.contactElevationForBand(
                baseBand, prevY, col.strataOffset(), col.mineral(), col.fold(), period);
            assertEquals(baseBand * period,
                RockStrata.foldedLevel(curY, col.strataOffset(), col.mineral(), col.fold()), 1e-5);
            double stepDelta = curY - prevY;
            assertTrue(Math.abs(stepDelta) <= 2.2,
                "Contact plane jumped between mainland and offshore stack at step " + step + ": " + stepDelta);
            prevY = curY;

            // ColumnBlocks (engine.rockContactAt) and CoastalCliffDecorator (RockStrata.contactAt) must match identically
            int yi = (int) Math.round(curY);
            assertEquals(engine.rockContactAt(sx, yi, sz, col),
                RockStrata.contactAt(R4_SEED, sx, yi, sz, thickness));
        }
        assertTrue(Math.abs(prevY - startY) <= 24.0,
            "24-block sea gap dip should be gradual, got deltaY=" + (prevY - startY));

        // 2. Along the R4 headland stretch, verify a shared finite lens spans BOTH mainland cliff and offshore stack 24 blocks away
        int sharedPairs = 0;
        for (int along = -96; along <= 96; along += 4) {
            int mx = (int) Math.round(R4_X + tanX * along);
            int mz = (int) Math.round(R4_Z + tanZ * along);

            TerrainEngine.Column mCol = engine.sample(mx, mz);
            int localBand = (int) Math.round(
                RockStrata.foldedLevel(refY, mCol.strataOffset(), mCol.mineral(), mCol.fold()) / period);

            for (int bOff = -1; bOff <= 1; bOff++) {
                int band = localBand + bOff;
                double mY = RockStrata.contactElevationForBand(
                    band, refY, mCol.strataOffset(), mCol.mineral(), mCol.fold(), period);
                RockStrata.Contact mContact = engine.rockContactAt(mx, (int) Math.round(mY), mz, mCol);
                if (!mContact.inLens()) continue;

                // Confirm an unbroken single dipping lens spans all 24 blocks across the sea gap
                boolean continuous = true;
                double curY = mY;
                for (int step = 4; step <= 24; step += 4) {
                    int px = (int) Math.round(mx + seaX * step);
                    int pz = (int) Math.round(mz + seaZ * step);
                    TerrainEngine.Column pCol = engine.sample(px, pz);
                    curY = RockStrata.contactElevationForBand(
                        band, curY, pCol.strataOffset(), pCol.mineral(), pCol.fold(), period);
                    RockStrata.Contact pContact = engine.rockContactAt(px, (int) Math.round(curY), pz, pCol);
                    if (!pContact.inLens()) {
                        continuous = false;
                        break;
                    }
                    assertEquals(mContact.darkAccent(), pContact.darkAccent(),
                        "Continuous lens across 24-block sea gap must share accent");
                    assertEquals(mContact.nearCap(), pContact.nearCap(),
                        "Continuous lens across 24-block sea gap must share cap state");
                }
                if (continuous) {
                    sharedPairs++;
                    assertTrue(Math.abs(curY - mY) <= 24.0,
                        "Shared lens elevation drift over 24 blocks too steep: " + (curY - mY));
                }
            }
        }
        assertTrue(sharedPairs >= 4,
            "Expected shared dipping rock contact spanning mainland and 24-block offshore stack on R4, got " + sharedPairs);
    }

    @Test
    void cliffFaceRestraintKeepsMajorityHostRockWithoutZebraStriping() {
        long[] seeds = {R4_SEED, 42L, -6246794624753152227L};
        double[] thicknesses = {38.0, 12.0};
        for (double configuredThickness : thicknesses) {
            TerrainSettings settings = TerrainSettings.defaults()
                .withOption(WorldOption.WATER_WIND_TRACES, 1)
                .withOption(WorldOption.STRATA_THICKNESS, configuredThickness);

            for (long seed : seeds) {
                TerrainEngine engine = new TerrainEngine(seed, settings);
                int totalBlocks = 0;
                int lensBlocks = 0;
                int worstColLens = 0;
                int cliffHeight = 72;

                for (int dx = 0; dx < 220; dx++) {
                    int x = R4_X + dx;
                    int z = R4_Z;
                    TerrainEngine.Column col = engine.sample(x, z);
                    int colLens = 0;
                    for (int y = TerrainEngine.SEA_LEVEL; y < TerrainEngine.SEA_LEVEL + cliffHeight; y++) {
                        totalBlocks++;
                        if (engine.rockContactAt(x, y, z, col).inLens()) {
                            lensBlocks++;
                            colLens++;
                        }
                    }
                    worstColLens = Math.max(worstColLens, colLens);
                }

                double occupancy = (double) lensBlocks / totalBlocks;
                double worstColOccupancy = (double) worstColLens / cliffHeight;
                assertTrue(lensBlocks > 0, "Expected visible dipping contact lenses for seed=" + seed);
                assertTrue(occupancy < 0.25,
                    "Cliff face lens occupancy must stay < 25% (no zebra striping), got " + occupancy);
                assertTrue(worstColOccupancy < 0.25,
                    "Even worst single cliff column must stay < 25%, got " + worstColOccupancy);
            }
        }
    }

    @Test
    void waterfallStrataCoupledOverloadMatchesLegacyWhenOffAndPreservesBeddingWhenOn() {
        TerrainSettings offSettings = TerrainSettings.defaults();
        TerrainSettings onSettings = offSettings.withOption(WorldOption.WATER_WIND_TRACES, 1);
        TerrainEngine offEngine = new TerrainEngine(42L, offSettings);
        TerrainEngine onEngine = new TerrainEngine(42L, onSettings);

        MountainWaterfalls.Site site = null;
        for (int gz = -12; gz <= 12 && site == null; gz++) {
            for (int gx = -12; gx <= 12 && site == null; gx++) {
                site = MountainWaterfalls.siteAtCell(offEngine, 42L, gx, gz);
            }
        }
        assertNotNull(site, "Expected a valid mountain waterfall site on seed 42");

        int[] counts = new int[WaterfallStrata.Rock.values().length];
        int pairs = 0, same = 0, observations = 0, lag3 = 0, lag4 = 0, lag5 = 0;
        int shiftedFromLegacy = 0;
        WaterfallStrata.Column prev = null;

        for (int across = -64; across < 64; across++) {
            int wx = (int) Math.round(site.lipX() - across * site.dirZ());
            int wz = (int) Math.round(site.lipZ() + across * site.dirX());
            WaterfallStrata.Column legacy = WaterfallStrata.sample(site, wx, wz);
            WaterfallStrata.Column coupledOff = WaterfallStrata.sample(site, offEngine, wx, wz);
            WaterfallStrata.Column coupledOn = WaterfallStrata.sample(site, onEngine, wx, wz);
            assertEquals(legacy, coupledOff, "Coupled overload must be identical to legacy when water_wind_traces=0");

            for (int y = site.lowerWaterY() + 1; y <= site.upperWaterY(); y++) {
                WaterfallStrata.Rock rock = coupledOn.at(y);
                counts[rock.ordinal()]++;
                if (rock != legacy.at(y)) shiftedFromLegacy++;
                if (rock == WaterfallStrata.Rock.MOSSY_COBBLE) {
                    assertTrue(y <= site.lowerWaterY() + 16, "MOSSY_COBBLE must stay inside splash zone");
                }
                if (prev != null) {
                    if (rock == prev.at(y)) same++;
                    pairs++;
                }
                if (y + 5 <= site.upperWaterY()) {
                    observations++;
                    if (rock == coupledOn.at(y + 3)) lag3++;
                    if (rock == coupledOn.at(y + 4)) lag4++;
                    if (rock == coupledOn.at(y + 5)) lag5++;
                }
            }
            prev = coupledOn;
        }

        double excess = (lag4 - 0.5 * (lag3 + lag5)) / observations;
        assertTrue(Math.abs(excess) < 0.05, "Four-block lag excess: " + excess);
        assertTrue(same > pairs * 0.80 && same < pairs * 0.995, "Expected continuous dipping beds");
        assertTrue(shiftedFromLegacy > 0, "Expected coupled waterfall strata to anchor softly to regional RockStrata");
        assertTrue(counts[WaterfallStrata.Rock.STONE.ordinal()] > pairs / 10);
        assertTrue(counts[WaterfallStrata.Rock.ANDESITE.ordinal()] > pairs / 10);
        assertTrue(counts[WaterfallStrata.Rock.TUFF.ordinal()] > pairs / 10);
        assertTrue(counts[WaterfallStrata.Rock.COBBLESTONE.ordinal()] > 0);
        assertTrue(counts[WaterfallStrata.Rock.MOSSY_COBBLE.ordinal()] > 0);
    }

    private static boolean hasLensOnBand(long seed, int x, int z, int band, double period, double thickness) {
        double off = RockStrata.strataOffset(seed, x, z);
        double min = RockStrata.mineral(seed, x, z);
        double fold = RockStrata.fold(seed, x, z);
        double cy = RockStrata.contactElevationForBand(band, 100.0, off, min, fold, period);
        int yBase = (int) Math.round(cy);
        for (int y = yBase - 4; y <= yBase + 4; y++) {
            if (RockStrata.contactLens(seed, x, y, z, off, min, fold, thickness).inLens()) {
                return true;
            }
        }
        return false;
    }

    private static long pack(int x, int z, int band) {
        return ((long) (x + 1_000_000) << 40) ^ ((long) (z + 1_000_000) << 16) ^ (band & 0xFFFFL);
    }
}
