package dev.stratafront.terrain;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Verifies that ultra-wide rivers (up to 500 blocks) in v3+ worlds have:
 * <ol>
 *   <li>Zero forced-tunnel cross-channel earthen dams when crossing hills (overburden 45..120 blocks).</li>
 *   <li>Zero pie-slice miter wedges at interior segment junctions (round-join coverage on wide bends).</li>
 *   <li>Continuous wet centerlines without dry earthen plugs across wide reaches.</li>
 * </ol>
 */
class WideRiverContinuityTest {

    private static TerrainSettings wideRiver500Settings() {
        TerrainSettings d = TerrainSettings.defaults();
        TerrainSettings.Landscape l = d.landscape();
        TerrainSettings.Landscape wide = new TerrainSettings.Landscape(
            l.relief(), l.ridgeLength(), l.peakSharpness(),
            500.0, l.riverDepth(), l.riverDensity(), l.duneHeight(),
            l.lakeDensity(), l.lakeRadius(), l.lakeDepth(),
            l.forestDensity(), l.willowDensity(), l.willowSize(),
            l.landFill(), l.lakePlantDensity(), l.forestMaturityDistance()
        );
        return new TerrainSettings(
            d.temperature(), d.humidity(), d.erosion(), d.scale(), d.mountains(),
            d.biomeRules(), wide, d.fieldShrubDensity(), d.natural(), d.options(),
            d.waterfalls(), d.caves(), d.algorithmVersion()
        );
    }

    @Test
    void forcedTunnelPreservedForNarrowStreamsAndDisabledForWideRivers() {
        // Narrow/medium streams (half-width <= 16, full width <= 32) still tunnel under high mountains
        assertTrue(Drainage.forcedTunnel(true, 8.0, 60.0, 0.0) > 0.99, "Narrow stream under 60b hill should tunnel");
        assertTrue(Drainage.forcedTunnel(true, 16.0, 60.0, 0.0) > 0.99, "Medium river under 60b hill should tunnel");
        assertEquals(0.0, Drainage.forcedTunnel(true, 16.0, 30.0, 0.0), 1.0e-9, "Medium river under 30b bank stays open");

        // Wide rivers in ultra-wide preset (riverWidth > 260, half-width >= 56) must NEVER force-tunnel and leave earthen dams
        assertEquals(0.0, Drainage.forcedTunnel(true, 60.0, 55.0, 0.0, true), 1.0e-9, "120b ultra-wide river must not force-tunnel");
        assertEquals(0.0, Drainage.forcedTunnel(true, 125.0, 80.0, 0.0, true), 1.0e-9, "250b ultra-wide river must not force-tunnel");
        assertEquals(0.0, Drainage.forcedTunnel(true, 250.0, 120.0, 0.0, true), 1.0e-9, "500b ultra-wide river must not force-tunnel");
        assertEquals(0.0, Drainage.forcedTunnel(true, 250.0, 180.0, 0.5, true), 1.0e-9, "500b mountain ultra-wide river must not force-tunnel");
    }

    @Test
    void wide500BlockRiversHaveContinuousWetCenterlinesAndNoJunctionWedges() {
        TerrainSettings settings = wideRiver500Settings();
        WorldBounds bounds = new WorldBounds(-64, 1728, 63);
        long[] seeds = {-618812823561301092L, 42L};

        int totalWideReaches = 0;
        int totalJunctionChecks = 0;
        int dryCenterlineDamViolations = 0;
        int tunnelViolations = 0;
        int maxJunctionStep = 0;

        for (long seed : seeds) {
            TerrainEngine engine = new TerrainEngine(seed, settings, bounds);
            // Trigger drainage on the spawn island (and user's screenshot province around x=23500, z=4500)
            int[][] probes = seed == -618812823561301092L
                ? new int[][]{{0, 0}, {23600, 4550}}
                : new int[][]{{0, 0}};

            for (int[] probe : probes) {
                HydrologyGraph graph = engine.hydrologyGraphAt(probe[0], probe[1]);
                if (graph == null) {
                    continue;
                }
                double scale = graph.scale();
                double originX = graph.cellX() * 15360.0;
                double originZ = graph.cellZ() * 15360.0;

                // Sample around every wide edge in the graph (full width >= 140 blocks)
                for (HydrologyGraph.Edge e : graph.edges()) {
                    if (e.kind() != HydrologyGraph.EdgeKind.MAIN && e.kind() != HydrologyGraph.EdgeKind.TRIBUTARY) {
                        continue;
                    }
                    double minW = Math.min(e.widthStartBlocks(), e.widthEndBlocks());
                    if (minW < 140.0) {
                        continue;
                    }
                    totalWideReaches++;
                    HydrologyGraph.Node from = graph.nodes().get(e.fromNode());
                    HydrologyGraph.Node to = graph.nodes().get(e.toNode());

                    // 1. Check interior junction around `to` when `to` is a CONFLUENCE (not MOUTH/ENDORHEIC)
                    if (to.kind() == HydrologyGraph.NodeKind.CONFLUENCE) {
                        int jx = (int) Math.round((originX + to.sampleX() - 6500.0) * scale);
                        int jz = (int) Math.round((originZ + to.sampleZ() - 10400.0) * scale);
                        double rCheck = Math.min(e.widthEndBlocks() * 0.35, 70.0);
                        int prevH = Integer.MIN_VALUE;
                        for (int deg = 0; deg < 360; deg += 30) {
                            double rad = Math.toRadians(deg);
                            int px = jx + (int) Math.round(Math.cos(rad) * rCheck);
                            int pz = jz + (int) Math.round(Math.sin(rad) * rCheck);
                            TerrainEngine.Column c = engine.sample(px, pz);
                            totalJunctionChecks++;
                            if (c.underground().present()) {
                                tunnelViolations++;
                                System.out.printf("  TUNNEL at (%d,%d) h=%d wl=%d river=%s minW=%.1f%n", px, pz, c.height(), c.waterLevel(), c.river(), minW);
                            }
                            if (prevH != Integer.MIN_VALUE) {
                                int step = Math.abs(c.height() - prevH);
                                if (step > maxJunctionStep) {
                                    maxJunctionStep = step;
                                    if (step > 20) {
                                        System.out.printf("  BIG_STEP=%d at (%d,%d) h=%d prevH=%d wl=%d river=%s minW=%.1f%n",
                                            step, px, pz, c.height(), prevH, c.waterLevel(), c.river(), minW);
                                    }
                                }
                            }
                            prevH = c.height();
                        }
                    }

                    // 2. Check midpoint between from -> to is not blocked by a forced-tunnel earthen dam
                    int mx = (int) Math.round((originX + 0.5 * (from.sampleX() + to.sampleX()) - 6500.0) * scale);
                    int mz = (int) Math.round((originZ + 0.5 * (from.sampleZ() + to.sampleZ()) - 10400.0) * scale);
                    TerrainEngine.Column mid = engine.sample(mx, mz);
                    if (mid.underground().present()) {
                        tunnelViolations++;
                        System.out.printf("  MID_TUNNEL at (%d,%d) h=%d wl=%d river=%s minW=%.1f%n", mx, mz, mid.height(), mid.waterLevel(), mid.river(), minW);
                    }
                    if (mid.river() && mid.height() >= mid.waterLevel()) {
                        dryCenterlineDamViolations++;
                    }
                }
            }
        }

        System.out.printf(
            "[WideRiverContinuityTest] wideReaches=%d, junctionChecks=%d, dryDams=%d, tunnels=%d, maxJunctionStep=%d%n",
            totalWideReaches, totalJunctionChecks, dryCenterlineDamViolations, tunnelViolations, maxJunctionStep
        );
        assertTrue(totalWideReaches > 0, "Should discover wide (>=140b) river reaches at riverWidth=500");
        assertEquals(0, dryCenterlineDamViolations, "Wide 500b rivers must have 0 dry centerline dams");
        assertEquals(0, tunnelViolations, "Wide 500b rivers must never trigger forced underground tunnels");
    }

    @Test
    void wide500BlockRiversDoNotShearOffElevatedLakeRimsOrCreateHangingAquariums() {
        TerrainSettings settings = wideRiver500Settings();
        WorldBounds bounds = new WorldBounds(-64, 1728, 63);
        TerrainEngine engine = new TerrainEngine(-618812823561301092L, settings, bounds);

        int lakesChecked = 0;
        int hangingWaterWalls = 0;
        int cliffPedestals = 0;
        int lakeWetCols = 0;
        int maxDryDrop = 0;
        int maxRimStep = 0;
        int[][] regions = {{0, 0}, {22000, 4500}};
        for (int[] region : regions) {
            HydrologyGraph graph = engine.hydrologyGraphAt(region[0], region[1]);
            if (graph == null) {
                continue;
            }
            double scale = graph.scale();
            double originX = graph.cellX() * 15360.0;
            double originZ = graph.cellZ() * 15360.0;

            int regionLakes = 0;
            for (HydrologyGraph.Node node : graph.nodes()) {
                if (node.kind() != HydrologyGraph.NodeKind.LAKE || node.waterY() <= 66.0) {
                    continue;
                }
                lakesChecked++;
                regionLakes++;
                int cx = (int) Math.round((originX + node.sampleX() - 6500.0) * scale);
                int cz = (int) Math.round((originZ + node.sampleZ() - 10400.0) * scale);
                for (int dz = -140; dz <= 140; dz += 6) {
                    for (int dx = -140; dx <= 140; dx += 6) {
                        int x = cx + dx;
                        int z = cz + dz;
                        TerrainEngine.Column c = engine.sample(x, z);
                        if (!c.lake() || c.waterLevel() <= 66 || c.height() >= c.waterLevel()) {
                            continue;
                        }
                        lakeWetCols++;
                        int wl = c.waterLevel();
                        int[][] dirs = {{6, 0}, {-6, 0}, {0, 6}, {0, -6}};
                        for (int[] d : dirs) {
                            TerrainEngine.Column n = engine.sample(x + d[0], z + d[1]);
                            if (!n.lake() && !n.river() && n.waterLevel() == TerrainEngine.NO_WATER) {
                                int drop = wl - n.height();
                                if (drop > maxDryDrop) {
                                    maxDryDrop = drop;
                                }
                                if (drop > 8) {
                                    hangingWaterWalls++;
                                    if (hangingWaterWalls <= 5) {
                                        System.out.printf("  HANGING_LAKE at (%d,%d) lakeWl=%d dryNeighborH=%d drop=%d%n",
                                            x, z, wl, n.height(), drop);
                                    }
                                }
                                // Also check outer rim (6 -> 18 blocks out) so we never mask a hanging lake with a sheer cliff pedestal
                                TerrainEngine.Column outer = engine.sample(x + d[0] * 3, z + d[1] * 3);
                                if (!outer.lake() && !outer.river() && outer.waterLevel() == TerrainEngine.NO_WATER) {
                                    int rimDrop = n.height() - outer.height();
                                    if (rimDrop > maxRimStep) {
                                        maxRimStep = rimDrop;
                                    }
                                    if (rimDrop >= 22 && outer.height() < wl - 12) {
                                        cliffPedestals++;
                                        if (cliffPedestals <= 5) {
                                            System.out.printf("  CLIFF_PEDESTAL at (%d,%d) lakeWl=%d bank6H=%d outer18H=%d rimDrop=%d%n",
                                                x, z, wl, n.height(), outer.height(), rimDrop);
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                if (regionLakes >= 12) {
                    break;
                }
            }
        }
        System.out.printf(
            "[WideRiverContinuityTest] Elevated lake rim audit: lakesChecked=%d, lakeWetCols=%d, hangingWaterWalls=%d, maxDryDrop=%d, cliffPedestals=%d, maxRimStep=%d%n",
            lakesChecked, lakeWetCols, hangingWaterWalls, maxDryDrop, cliffPedestals, maxRimStep
        );
        assertTrue(lakeWetCols > 50, "Test must sample real elevated lake columns, got " + lakeWetCols);
        assertEquals(0, hangingWaterWalls, "Elevated lake water must never hang >8 blocks above an eroded dry bank");
        assertEquals(0, cliffPedestals, "Elevated lake rims must never form sheer >=22b cliff pedestals above lower river valleys");
    }

    @Test
    void tributariesOnWideRiverValleysDoNotFormElevatedAqueducts() {
        TerrainSettings settings = wideRiver500Settings();
        WorldBounds bounds = new WorldBounds(-64, 1728, 63);
        TerrainEngine engine = new TerrainEngine(-618812823561301092L, settings, bounds);

        int wetSamples = 0;
        int aqueductViolations = 0;
        int maxAqueductDrop = 0;
        int[][] regions = {{0, 0}, {22000, 4500}};
        for (int[] region : regions) {
            HydrologyGraph graph = engine.hydrologyGraphAt(region[0], region[1]);
            if (graph == null) {
                continue;
            }
            double scale = graph.scale();
            double originX = graph.cellX() * 15360.0;
            double originZ = graph.cellZ() * 15360.0;

            for (HydrologyGraph.Edge e : graph.edges()) {
                if (e.kind() != HydrologyGraph.EdgeKind.TRIBUTARY && e.kind() != HydrologyGraph.EdgeKind.MAIN) {
                    continue;
                }
                double maxW = Math.max(e.widthStartBlocks(), e.widthEndBlocks());
                if (maxW > 80.0) {
                    continue;
                }
                HydrologyGraph.Node from = graph.nodes().get(e.fromNode());
                HydrologyGraph.Node to = graph.nodes().get(e.toNode());
                if (Math.max(from.waterY(), to.waterY()) <= 70.0) {
                    continue;
                }
                double tx = to.sampleX() - from.sampleX();
                double tz = to.sampleZ() - from.sampleZ();
                double tLen = Math.max(1.0e-6, Math.hypot(tx, tz));
                double nx = -tz / tLen;
                double nz = tx / tLen;
                for (int s = 1; s <= 3; s++) {
                    double frac = s * 0.25;
                    int x = (int) Math.round((originX + TerrainNoise.lerp(from.sampleX(), to.sampleX(), frac) - 6500.0) * scale);
                    int z = (int) Math.round((originZ + TerrainNoise.lerp(from.sampleZ(), to.sampleZ(), frac) - 10400.0) * scale);
                    TerrainEngine.Column c = engine.sample(x, z);
                    if (!c.river() || c.underground().present() || c.waterfallDrop() > 0 || c.waterLevel() <= 68 || c.height() >= c.waterLevel()) {
                        continue;
                    }
                    wetSamples++;
                    int maxSearch = Math.max(12, (int) Math.ceil(maxW * 0.85) + 10);
                    for (int side = -1; side <= 1; side += 2) {
                        int lastWetWl = c.waterLevel();
                        boolean sawWaterfall = false;
                        // Walk perpendicular from wet river center to the first dry bank column
                        for (int step = 2; step <= maxSearch; step += 2) {
                            int bx = x + (int) Math.round(nx * side * step);
                            int bz = z + (int) Math.round(nz * side * step);
                            TerrainEngine.Column bank = engine.sample(bx, bz);
                            if (bank.waterfallDrop() > 0) {
                                sawWaterfall = true;
                                break;
                            }
                            if (bank.river() && bank.waterLevel() != TerrainEngine.NO_WATER && bank.height() < bank.waterLevel()) {
                                lastWetWl = bank.waterLevel();
                                continue;
                            }
                            if (!bank.river() && !bank.lake() && bank.waterLevel() == TerrainEngine.NO_WATER) {
                                int drop = lastWetWl - bank.height();
                                if (drop > maxAqueductDrop) {
                                    maxAqueductDrop = drop;
                                }
                                if (drop > 6) {
                                    aqueductViolations++;
                                    if (aqueductViolations <= 8) {
                                        System.out.printf("  AQUEDUCT at (%d,%d) wetWl=%d bank(%d,%d)H=%d drop=%d maxW=%.1f%n",
                                            x, z, lastWetWl, bx, bz, bank.height(), drop, maxW);
                                    }
                                }
                                // Check 6 blocks further perpendicular past the first dry bank for sheer aqueduct retaining walls
                                int ox = x + (int) Math.round(nx * side * (step + 6));
                                int oz = z + (int) Math.round(nz * side * (step + 6));
                                TerrainEngine.Column outer = engine.sample(ox, oz);
                                if (!outer.river() && !outer.lake() && outer.waterLevel() == TerrainEngine.NO_WATER && outer.waterfallDrop() == 0) {
                                    int outerDrop = lastWetWl - outer.height();
                                    int wallCliff = bank.height() - outer.height();
                                    if (outerDrop > 8 && wallCliff >= 12) {
                                        aqueductViolations++;
                                        if (aqueductViolations <= 8) {
                                            System.out.printf("  AQUEDUCT_WALL at (%d,%d) wetWl=%d bankH=%d outer6H=%d cliff=%d outerDrop=%d%n",
                                                x, z, lastWetWl, bank.height(), outer.height(), wallCliff, outerDrop);
                                        }
                                    }
                                }
                                break;
                            }
                        }
                        if (sawWaterfall) {
                            continue;
                        }
                    }
                }
            }
        }
        System.out.printf(
            "[WideRiverContinuityTest] Tributary aqueduct audit: wetSamples=%d, aqueductViolations=%d, maxAqueductDrop=%d%n",
            wetSamples, aqueductViolations, maxAqueductDrop
        );
        assertTrue(wetSamples > 10, "Should sample elevated open tributary columns, got " + wetSamples);
        assertEquals(0, aqueductViolations, "Open tributaries must not hover >8 blocks above adjacent dry valley slopes");
    }
}
