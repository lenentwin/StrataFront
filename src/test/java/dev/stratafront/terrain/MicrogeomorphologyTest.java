package dev.stratafront.terrain;

import com.mojang.serialization.JsonOps;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class MicrogeomorphologyTest {

    private static TerrainSettings allMicroEnabled() {
        return TerrainSettings.defaults()
            .withOption(WorldOption.SPRINGS_ENABLED, 1)
            .withOption(WorldOption.GULLIES_ENABLED, 1)
            .withOption(WorldOption.DRY_STREAMS_ENABLED, 1);
    }

    @Test
    void disabledByDefaultForLegacyCompatibilityAndZeroOverhead() {
        TerrainSettings legacy = TerrainSettings.defaults();
        assertFalse(legacy.springsEnabled());
        assertFalse(legacy.gulliesEnabled());
        assertFalse(legacy.dryStreamsEnabled());
        assertFalse(legacy.microgeomorphologyEnabled());

        TerrainEngine engine = new TerrainEngine(42L, legacy);
        Microgeomorphology micro = engine.microgeomorphology();
        assertFalse(micro.enabled());
        assertTrue(micro.springsForChunk(0, 0).isEmpty());
        assertTrue(micro.gulliesForChunk(0, 0).isEmpty());
        assertTrue(micro.dryStreamsForChunk(0, 0).isEmpty());
        assertFalse(micro.blocksTreeAt(0, 0));
    }

    @Test
    void springsAreWatertightNaturalSparseWithPondsWillowsAndSpacedBoulders() {
        long seed = 20261215L;
        TerrainEngine engine = new TerrainEngine(seed, allMicroEnabled());
        Microgeomorphology micro = engine.microgeomorphology();

        int cellsChecked = 0;
        int springsFound = 0;
        int withRill = 0;
        int withPond = 0;
        int withWillow = 0;
        int flowsIntoWater = 0;
        int totalBoulders = 0;
        int totalPebbles = 0;

        for (int gz = -14; gz <= 14; gz++) {
            for (int gx = -14; gx <= 14; gx++) {
                cellsChecked++;
                Microgeomorphology.SpringSite s = micro.springAtCell(gx, gz);
                if (s == null) continue;
                springsFound++;
                assertTrue(s.headRadius() >= 1.0 && s.headRadius() <= 4.0,
                    "Spring head radius should correspond to ~2-7 block basin, got " + s.headRadius());
                if (s.rillLength() >= 4) withRill++;
                if (s.pondRadius() >= 2.0) withPond++;
                if (s.hasWillow()) withWillow++;
                if (s.flowsIntoWaterBody()) flowsIntoWater++;

                // STRICT WATERTIGHT INVARIANT: every water cell must have all 4 orthogonal neighbors
                // either inside water (site or natural river/lake) OR a solid sealed bank >= waterY!
                int w = s.width();
                int h = s.height();
                int siteBoulders = 0;
                int siteWater = 0;
                for (int lz = 0; lz < h; lz++) {
                    for (int lx = 0; lx < w; lx++) {
                        int wx = s.minX() + lx;
                        int wz = s.minZ() + lz;
                        byte acc = s.accentAt(wx, wz);
                        if (acc == Microgeomorphology.ACCENT_MOSSY_BOULDER_SMALL
                            || acc == Microgeomorphology.ACCENT_MOSSY_BOULDER_TALL) {
                            totalBoulders++;
                            siteBoulders++;
                        } else if (acc == Microgeomorphology.ACCENT_MOSSY_PEBBLES) {
                            totalPebbles++;
                        }
                        short wy = s.waterYAt(wx, wz);
                        if (wy == Microgeomorphology.NO_VALUE) continue;
                        siteWater++;
                        short bed = s.surfaceYAt(wx, wz);
                        assertTrue(bed != Microgeomorphology.NO_VALUE && bed < wy,
                            "Water cell must have solid bed below waterY at " + wx + "," + wz);

                        for (int[] d : new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
                            int nx = wx + d[0];
                            int nz = wz + d[1];
                            short nwy = s.waterYAt(nx, nz);
                            if (nwy != Microgeomorphology.NO_VALUE) {
                                // Stepped rill drop between adjacent water blocks must stay silky (<= 1 block)
                                assertTrue(Math.abs(wy - nwy) <= 1,
                                    "Abrupt water drop between adjacent spring water blocks: " + wy + " -> " + nwy);
                                continue;
                            }
                            TerrainEngine.Column nc = engine.sample(nx, nz);
                            if (nc.waterLevel() > nc.height()) continue; // merges into lake/river
                            short bankY = s.surfaceYAt(nx, nz);
                            int effBank = bankY != Microgeomorphology.NO_VALUE ? bankY : nc.height();
                            assertTrue(effBank >= wy,
                                "Unsupported/leaking spring water at (" + wx + "," + wz + ") wy=" + wy
                                    + " next to lower dry cell (" + nx + "," + nz + ") bank=" + effBank);
                        }
                    }
                }
                assertTrue(siteWater >= 3, "Spring must have >= 3 water blocks, got " + siteWater);
                // Restrained boulder count: never cluttered ("чтобы не жрало глаза")
                assertTrue(siteBoulders <= 8, "Too many mossy boulders on a single spring: " + siteBoulders);

                if (s.hasWillow()) {
                    assertTrue(s.pondRadius() >= 3.8, "Willows should grow beside larger spring ponds");
                    assertFalse(s.isWaterAt(s.willowX(), s.willowZ()), "Willow trunk must sit on dry bank, not in water");
                }
            }
        }
        double density = (double) springsFound / cellsChecked;
        System.out.printf("MicroSpringsAudit cells=%d springs=%d (%.1f%%) rills=%d ponds=%d willows=%d intoWater=%d boulders=%d pebbles=%d%n",
            cellsChecked, springsFound, density * 100.0, withRill, withPond, withWillow, flowsIntoWater, totalBoulders, totalPebbles);

        assertTrue(springsFound >= 12, "Expected natural springs across sampled region, got " + springsFound);
        assertTrue(density <= 0.35, "Springs must stay sparse natural discoveries, got density=" + density);
        assertTrue(withRill >= 4, "Expected springs with outflow rills, got " + withRill);
        assertTrue(withPond >= 3, "Expected springs forming small terminal ponds, got " + withPond);
        assertTrue(withWillow >= 1, "Expected at least one large spring pond with a shore willow");
        assertTrue(totalBoulders >= 5 && totalPebbles >= 5, "Expected spaced mossy boulders and mossy pebbles");
    }

    @Test
    void erosionGulliesFollowSlopesBranchAndStayWithinTargetDimensions() {
        long seed = 20261215L;
        TerrainEngine engine = new TerrainEngine(seed, allMicroEnabled());
        Microgeomorphology micro = engine.microgeomorphology();

        int cellsChecked = 0;
        int gulliesFound = 0;
        int branchingGullies = 0;
        int maxCutSeen = 0;

        for (int gz = -14; gz <= 14; gz++) {
            for (int gx = -14; gx <= 14; gx++) {
                cellsChecked++;
                Microgeomorphology.GullySite g = micro.gullyAtCell(gx, gz);
                if (g == null) continue;
                gulliesFound++;
                if (g.branchCount() >= 2) branchingGullies++;
                for (byte c : g.cutBlocks()) {
                    assertTrue(c >= 0 && c <= 3, "Gully cut must stay in [0..3], got " + c);
                    if (c > maxCutSeen) maxCutSeen = c;
                }
            }
        }
        double density = (double) gulliesFound / cellsChecked;
        System.out.printf("MicroGulliesAudit cells=%d gullies=%d (%.1f%%) branching=%d maxCut=%d%n",
            cellsChecked, gulliesFound, density * 100.0, branchingGullies, maxCutSeen);

        assertTrue(gulliesFound >= 15, "Expected slope-aligned erosion gullies, got " + gulliesFound);
        assertTrue(density <= 0.38, "Gullies must stay restrained and not grid the surface, density=" + density);
        assertTrue(branchingGullies >= 4, "Expected branching/merging gullies, got " + branchingGullies);
        assertTrue(maxCutSeen >= 2 && maxCutSeen <= 3, "Expected 1-3 block depth, maxCut=" + maxCutSeen);
    }

    @Test
    void dryStreamsFollowDepressionsAreStrongerInAridZonesAndHaveSealedPuddles() {
        long seed = 20261215L;
        TerrainEngine engine = new TerrainEngine(seed, allMicroEnabled());
        Microgeomorphology micro = engine.microgeomorphology();

        int cellsChecked = 0;
        int dryFound = 0;
        int aridFound = 0;
        int temperateFound = 0;
        int totalPuddles = 0;

        // Scan wide macro stride (every 3rd cell across ~17km) so both arid and temperate macro zones are sampled
        for (int gz = -14; gz <= 14; gz++) {
            for (int gx = -14; gx <= 14; gx++) {
                cellsChecked++;
                Microgeomorphology.DryStreamSite d = micro.dryStreamAtCell(gx * 3, gz * 3);
                if (d == null) continue;
                dryFound++;
                if (d.arid()) aridFound++;
                else temperateFound++;
                totalPuddles += d.puddleCount();

                // Verify every residual puddle is 100% sealed on all 4 sides
                for (int lz = 0; lz < d.height(); lz++) {
                    for (int lx = 0; lx < d.width(); lx++) {
                        int wx = d.minX() + lx;
                        int wz = d.minZ() + lz;
                        short pw = d.puddleWaterAt(wx, wz);
                        if (pw == Microgeomorphology.NO_VALUE) continue;
                        short bed = d.surfaceYAt(wx, wz);
                        assertEquals(pw - 1, bed, "Residual puddle must be 1 block deep");
                        for (int[] dir : new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
                            int nx = wx + dir[0], nz = wz + dir[1];
                            if (d.puddleWaterAt(nx, nz) != Microgeomorphology.NO_VALUE) continue;
                            short ns = d.surfaceYAt(nx, nz);
                            int effRim = ns != Microgeomorphology.NO_VALUE ? ns : engine.sample(nx, nz).height();
                            assertTrue(effRim >= pw,
                                "Leaking residual puddle at (" + wx + "," + wz + ") pw=" + pw + " rim=" + effRim);
                        }
                    }
                }
            }
        }
        double density = (double) dryFound / cellsChecked;
        System.out.printf("MicroDryStreamsAudit cells=%d dry=%d (%.1f%%) arid=%d temperate=%d puddles=%d%n",
            cellsChecked, dryFound, density * 100.0, aridFound, temperateFound, totalPuddles);

        assertTrue(dryFound >= 10, "Expected meandering dry streams across sampled region, got " + dryFound);
        assertTrue(aridFound >= 2, "Expected arid wadis/ephemeral washes across macro climate zones, got " + aridFound);
        assertTrue(temperateFound >= 2, "Expected temperate dry streams, got " + temperateFound);
        assertTrue(density <= 0.40, "Dry streams must remain sparse natural features, density=" + density);
        assertTrue(totalPuddles >= 1, "Expected rare climate-gated residual puddles in dry beds");
    }

    @Test
    void generationIsBitForBitDeterministicAndIndependentOfQueryOrder() {
        long seed = 77712345L;
        TerrainSettings settings = allMicroEnabled();
        TerrainEngine forward = new TerrainEngine(seed, settings);
        TerrainEngine reverse = new TerrainEngine(seed, settings);

        // Query in opposite spatial orders to guarantee zero cache/order coupling
        for (int gz = -6; gz <= 6; gz++) {
            for (int gx = -6; gx <= 6; gx++) {
                forward.microgeomorphology().springAtCell(gx, gz);
                forward.microgeomorphology().gullyAtCell(gx, gz);
                forward.microgeomorphology().dryStreamAtCell(gx, gz);
            }
        }
        for (int gz = 6; gz >= -6; gz--) {
            for (int gx = 6; gx >= -6; gx--) {
                reverse.microgeomorphology().springAtCell(gx, gz);
                reverse.microgeomorphology().gullyAtCell(gx, gz);
                reverse.microgeomorphology().dryStreamAtCell(gx, gz);
            }
        }

        for (int gz = -6; gz <= 6; gz++) {
            for (int gx = -6; gx <= 6; gx++) {
                var sA = forward.microgeomorphology().springAtCell(gx, gz);
                var sB = reverse.microgeomorphology().springAtCell(gx, gz);
                assertEquals(sA == null, sB == null, "Spring presence mismatch at " + gx + "," + gz);
                if (sA != null) {
                    assertArrayEquals(sA.waterY(), sB.waterY());
                    assertArrayEquals(sA.surfaceY(), sB.surfaceY());
                    assertArrayEquals(sA.kind(), sB.kind());
                    assertArrayEquals(sA.accent(), sB.accent());
                }

                var gA = forward.microgeomorphology().gullyAtCell(gx, gz);
                var gB = reverse.microgeomorphology().gullyAtCell(gx, gz);
                assertEquals(gA == null, gB == null, "Gully presence mismatch at " + gx + "," + gz);
                if (gA != null) {
                    assertArrayEquals(gA.cutBlocks(), gB.cutBlocks());
                    assertArrayEquals(gA.kind(), gB.kind());
                }

                var dA = forward.microgeomorphology().dryStreamAtCell(gx, gz);
                var dB = reverse.microgeomorphology().dryStreamAtCell(gx, gz);
                assertEquals(dA == null, dB == null, "DryStream presence mismatch at " + gx + "," + gz);
                if (dA != null) {
                    assertArrayEquals(dA.cutBlocks(), dB.cutBlocks());
                    assertArrayEquals(dA.puddleWaterY(), dB.puddleWaterY());
                    assertArrayEquals(dA.kind(), dB.kind());
                }
            }
        }
    }

    @Test
    void codecRoundTripPreservesAllNineMicrogeomorphologyParameters() {
        TerrainSettings custom = TerrainSettings.defaults()
            .withOption(WorldOption.SPRINGS_ENABLED, 1)
            .withOption(WorldOption.SPRINGS_FREQUENCY, 1.35)
            .withOption(WorldOption.SPRINGS_SCALE, 0.85)
            .withOption(WorldOption.GULLIES_ENABLED, 1)
            .withOption(WorldOption.GULLIES_FREQUENCY, 0.72)
            .withOption(WorldOption.GULLIES_SCALE, 1.15)
            .withOption(WorldOption.DRY_STREAMS_ENABLED, 1)
            .withOption(WorldOption.DRY_STREAMS_FREQUENCY, 1.25)
            .withOption(WorldOption.DRY_STREAMS_SCALE, 0.90);

        var encoded = TerrainSettings.CODEC.encodeStart(JsonOps.INSTANCE, custom).getOrThrow();
        var decoded = TerrainSettings.CODEC.parse(JsonOps.INSTANCE, encoded).getOrThrow();
        assertEquals(custom, decoded);
        assertTrue(decoded.springsEnabled());
        assertEquals(1.35, decoded.springsFrequency(), 1e-9);
        assertEquals(0.85, decoded.springsScale(), 1e-9);
        assertTrue(decoded.gulliesEnabled());
        assertEquals(0.72, decoded.gulliesFrequency(), 1e-9);
        assertEquals(1.15, decoded.gulliesScale(), 1e-9);
        assertTrue(decoded.dryStreamsEnabled());
        assertEquals(1.25, decoded.dryStreamsFrequency(), 1e-9);
        assertEquals(0.90, decoded.dryStreamsScale(), 1e-9);
    }

    @Test
    void mountainEntrancesAreSparseRatherThanSwissCheese() {
        // Test with realistic rare mountain entrance tuning
        TerrainSettings tuned = TerrainSettings.defaults()
            .withOption(WorldOption.KARST_ENTRANCE_CHANCE, 0.16)
            .withCaves(CaveSettings.CaveControl.ENTRANCE_MEGA_CHANCE.write(CaveSettings.DEFAULTS, 0.07));
        TerrainEngine engine = new TerrainEngine(2026101L, tuned);

        int mountainTiles = 0;
        int tilesWithEntrance = 0;
        for (int gz = -14; gz <= 14; gz++) {
            for (int gx = -14; gx <= 14; gx++) {
                int cx = gx * 128 + 64;
                int cz = gz * 128 + 64;
                var col = engine.sample(cx, cz);
                if (col.height() < TerrainEngine.SEA_LEVEL + 120) continue;
                mountainTiles++;
                if (!engine.entrances().aroundRegion(gx * 128, gz * 128, gx * 128 + 127, gz * 128 + 127).isEmpty()) {
                    tilesWithEntrance++;
                }
            }
        }
        double share = mountainTiles > 0 ? (double) tilesWithEntrance / mountainTiles : 0.0;
        System.out.printf("MountainEntranceSparsityAudit mountainTiles=%d tilesWithEntrance=%d (%.1f%%)%n",
            mountainTiles, tilesWithEntrance, share * 100.0);
        assertTrue(mountainTiles > 20, "Expected mountain tiles in audit area");
        assertTrue(tilesWithEntrance > 0, "Mountains must still have occasional grand cave entrances");
        assertTrue(share < 0.55, "Mountain entrances must stay sparse (not Swiss cheese), share=" + share);
    }

    @Test
    void chunkQueryPerformanceStaysFastWithMicrogeomorphologyEnabled() {
        TerrainEngine engine = new TerrainEngine(20260405L, allMicroEnabled());
        Microgeomorphology micro = engine.microgeomorphology();

        // Warmup
        for (int cz = -4; cz < 4; cz++) {
            for (int cx = -4; cx < 4; cx++) {
                micro.springsForChunk(cx * 16, cz * 16);
                micro.gulliesForChunk(cx * 16, cz * 16);
                micro.dryStreamsForChunk(cx * 16, cz * 16);
            }
        }

        // Fresh 16x16 = 256 chunk grid benchmark (prime macro Island/Drainage/AlpineErosionTiles/CaveEntrances
        // that base chunk fillFromNoise already populates, leaving coldMicro 100% cold so the timer measures
        // genuine Microgeomorphology per-chunk overhead)
        TerrainEngine cold = new TerrainEngine(20260405L, allMicroEnabled());
        for (int pz = 0; pz <= 768; pz += 128) {
            for (int px = 0; px <= 768; px += 128) {
                cold.sample(px, pz);
                cold.entrances().aroundChunk(px, pz);
            }
        }
        Microgeomorphology coldMicro = cold.microgeomorphology();
        long t0 = System.nanoTime();
        int hits = 0;
        for (int cz = 16; cz < 32; cz++) {
            for (int cx = 16; cx < 32; cx++) {
                int x0 = cx * 16, z0 = cz * 16;
                List<?> sp = coldMicro.springsForChunk(x0, z0);
                List<?> gu = coldMicro.gulliesForChunk(x0, z0);
                List<?> dr = coldMicro.dryStreamsForChunk(x0, z0);
                hits += sp.size() + gu.size() + dr.size();
                if (!sp.isEmpty() || !gu.isEmpty() || !dr.isEmpty()) {
                    for (int z = 0; z < 16; z += 4) {
                        for (int x = 0; x < 16; x += 4) {
                            if (coldMicro.blocksTreeAt(x0 + x, z0 + z)) hits++;
                        }
                    }
                }
            }
        }
        double elapsedMs = (System.nanoTime() - t0) / 1e6;
        double msPerChunk = elapsedMs / 256.0;
        System.out.printf("MicroPerfBench chunks=256 elapsedMs=%.1f msPerChunk=%.3f hits=%d%n",
            elapsedMs, msPerChunk, hits);
        assertTrue(msPerChunk < 4.0, "Microgeomorphology per-chunk overhead too high: " + msPerChunk + " ms");
    }
}
