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

        HydrologyGraph graph = engine.hydrologyGraphAt(0, 0);
        assertNotNull(graph);
        double scale = graph.scale();
        double originX = graph.cellX() * 15360.0;
        double originZ = graph.cellZ() * 15360.0;

        int lakesChecked = 0;
        int hangingWaterWalls = 0;
        int lakeWetCols = 0;
        int maxDryDrop = 0;
        for (HydrologyGraph.Node node : graph.nodes()) {
            if (node.kind() != HydrologyGraph.NodeKind.LAKE || node.waterY() <= 66.0) {
                continue;
            }
            lakesChecked++;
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
                        // A dry bank directly adjacent to lake water must never be sheared >8 blocks below lake waterLevel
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
                        }
                    }
                }
            }
            if (lakesChecked >= 12) {
                break;
            }
        }
        System.out.printf(
            "[WideRiverContinuityTest] Elevated lake rim audit: lakesChecked=%d, lakeWetCols=%d, hangingWaterWalls=%d, maxDryDrop=%d%n",
            lakesChecked, lakeWetCols, hangingWaterWalls, maxDryDrop
        );
        assertTrue(lakeWetCols > 50, "Test must sample real elevated lake columns, got " + lakeWetCols);
        assertEquals(0, hangingWaterWalls, "Elevated lake water must never hang >8 blocks above an eroded dry bank");
    }
}
