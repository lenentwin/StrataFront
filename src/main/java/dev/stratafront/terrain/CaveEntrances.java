package dev.stratafront.terrain;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;

import static dev.stratafront.terrain.TerrainNoise.*;

/** Sites are planned in world coordinates and reused by every chunk intersecting a mouth or its passage. */
public final class CaveEntrances {
    private static final int TILE = 128;
    private static final int[][] DIRECTIONS = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}, {1, 1}, {1, -1}, {-1, 1}, {-1, -1}};
    private static final double[][] DIRS_16 = buildDirections(16);
    private static final int[] FAULT_PROBES = {28, 48, 72, 96, 120};
    private static final int[] BRANCH_PROBES = {24, 44, 68, 92};
    private static final int[] HEADWATER_PROBES = {24, 40, 56, 72, 88, 104, 124, 144, 164, 184};
    private static final int MAX_SURFACE_EXIT_DIST = 216;
    private static final int MAX_RIFT_EXIT_DIST = 268;

    private final long seed;
    private final TerrainEngine terrain;
    private final CaveSettings.Entrances config;
    private final ConcurrentHashMap<Long, List<Passage>> cache = new ConcurrentHashMap<>();
    private final ConcurrentLinkedQueue<Long> ages = new ConcurrentLinkedQueue<>();

    CaveEntrances(long seed, TerrainEngine terrain) {
        this.seed = seed;
        this.terrain = terrain;
        this.config = terrain.settings().caves().entrances();
    }

    private static double[][] buildDirections(int count) {
        double[][] dirs = new double[count][2];
        for (int i = 0; i < count; i++) {
            double angle = 2 * Math.PI * i / count;
            dirs[i][0] = Math.cos(angle);
            dirs[i][1] = Math.sin(angle);
        }
        return dirs;
    }

    public List<Passage> aroundChunk(int x, int z) {
        return aroundRegion(x, z, x + 15, z + 15);
    }

    void clearCaches() {
        cache.clear();
        ages.clear();
    }

    public List<Passage> aroundRegion(int minX, int minZ, int maxX, int maxZ) {
        if (!terrain.settings().caves().enabled() || !config.enabled()) return List.of();
        List<Passage> local = null;
        int reach = MAX_RIFT_EXIT_DIST + 44 + config.megaDiameter() / 2;
        for (int gz = Math.floorDiv(minZ - reach, TILE); gz <= Math.floorDiv(maxZ + reach, TILE); gz++) {
            for (int gx = Math.floorDiv(minX - reach, TILE); gx <= Math.floorDiv(maxX + reach, TILE); gx++) {
                long key = ((long) gx << 32) | (gz & 0xFFFFFFFFL);
                List<Passage> tile = cache.get(key);
                if (tile == null) {
                    final int fgx = gx;
                    final int fgz = gz;
                    boolean[] created = new boolean[1];
                    tile = cache.computeIfAbsent(key, k -> {
                        created[0] = true;
                        return plan(fgx, fgz);
                    });
                    if (created[0]) {
                        ages.add(key);
                        int guard = 0;
                        while (cache.size() > 512 && guard++ < 8) {
                            Long oldest = ages.poll();
                            if (oldest != null) cache.remove(oldest);
                            else break;
                        }
                    }
                }
                for (Passage passage : tile) {
                    if (passage.minX <= maxX && passage.maxX >= minX && passage.minZ <= maxZ && passage.maxZ >= minZ) {
                        if (local == null) local = new ArrayList<>(4);
                        local.add(passage);
                    }
                }
            }
        }
        return local == null ? List.of() : local;
    }

    private List<Passage> plan(int gx, int gz) {
        int tileMinX = gx * TILE;
        int tileMinZ = gz * TILE;
        List<Passage> result = null;

        for (var site : terrain.caves().seaCavesIn(tileMinX, tileMinZ, tileMinX + TILE - 1, tileMinZ + TILE - 1)) {
            if (result == null) result = new ArrayList<>(2);
            result.add(site.passage());
        }

        // 1. Giant mountain rift-caverns: only a sparse subset (~32%) punches a grand exterior portal
        //    so mountains stay monolithic instead of turning into Swiss cheese; the rest stay deep interior halls.
        for (var rift : terrain.caves().mountainRiftsIn(tileMinX, tileMinZ, tileMinX + TILE, tileMinZ + TILE)) {
            if (unit(mix(rift.bits() + 907L)) >= 0.32) continue;
            Passage grand = surveyedMountainRiftPortal(rift);
            if (grand != null) {
                if (result == null) result = new ArrayList<>(2);
                result.add(grand);
            }
        }

        // 1b. Giant high-altitude glacial ice cathedrals: only ~28% open a wide icy exterior portal.
        for (var glacial : terrain.caves().glacialCavernsIn(tileMinX, tileMinZ, tileMinX + TILE, tileMinZ + TILE)) {
            if (unit(mix(glacial.bits() + 911L)) >= 0.28) continue;
            Passage icePortal = surveyedGlacialPortal(glacial);
            if (icePortal != null) {
                if (result == null) result = new ArrayList<>(2);
                result.add(icePortal);
            }
        }

        // 2. Guarantee every buried underground river headwater has an open surface entrance
        //    (or, deep under huge peaks, opens directly into a major tectonic cavern).
        for (var source : terrain.undergroundSourcesIn(tileMinX, tileMinZ, tileMinX + TILE, tileMinZ + TILE)) {
            if (source.waterY() <= terrain.bounds().seaLevel()) continue;
            Passage exit = surveyedSurfaceExit(source.x(), source.z(), source.waterY(), 6, -source.dirX(), -source.dirZ());
            if (exit == null) {
                exit = surveyedUndergroundBranch(source.x(), source.z(), source.waterY() + 3, 6, HEADWATER_PROBES, true);
            }
            if (exit == null) {
                exit = connectToMountainRift(source.x(), source.z(), source.waterY() + 3, 6);
            }
            if (exit == null) {
                exit = forcedSurfaceExit(source.x(), source.z(), source.waterY(), 6);
            }
            if (exit != null) {
                if (result == null) result = new ArrayList<>(2);
                result.add(exit);
            }
        }

        // 2. Scan the tile for river-valley karst portals, mountainside exits from underground rivers,
        //    natural karst hillside entrances, and mega-entrances.
        long bits = hash(seed + 319, gx, gz);
        int x0 = tileMinX + 8 + (int) (bits & 7);
        int z0 = tileMinZ + 8 + (int) ((bits >>> 4) & 7);
        // Gate mountainside entrances to at most one tile per 2x2 macro-tile (256x256) so faces never become Swiss cheese.
        long macroPick = hash(seed + 709, Math.floorDiv(gx, 2), Math.floorDiv(gz, 2));
        boolean mountainSlot = (Math.floorMod(gx, 2) == (int) (macroPick & 1L))
            && (Math.floorMod(gz, 2) == (int) ((macroPick >>> 1) & 1L));
        boolean mega = mountainSlot && unit(mix(bits)) < config.megaChance();
        double karstEntranceChance = clamp(terrain.settings().option(WorldOption.KARST_ENTRANCE_CHANCE), 0, 1);
        boolean karstHill = unit(mix(bits + 17)) < karstEntranceChance;
        boolean sideRiverExitAllowed = unit(mix(bits + 53)) < 0.25;
        boolean mountainRiverPortalAllowed = mountainSlot && unit(mix(bits + 71)) < 0.35;
        Passage riverPortal = null;
        Passage hillsidePortal = null;
        Passage large = null;
        for (int z = z0; z < tileMinZ + TILE; z += 16) {
            for (int x = x0; x < tileMinX + TILE; x += 16) {
                var column = terrain.sample(x, z);
                if (riverPortal == null && (column.underground().present() || column.river() && !column.lake())) {
                    int water = column.underground().present() ? column.underground().water() : column.waterLevel();
                    if (water > terrain.bounds().seaLevel()) {
                        boolean mountainWall = column.height() > terrain.bounds().seaLevel() + 85
                            || terrain.mountainUpliftAt(x, z) > 32.0;
                        int relief = column.underground().present() || nearCoveredWater(x, z, water)
                            ? Math.max(10, config.riverRelief() - 6)
                            : Math.max(14, config.riverRelief() - 2);
                        Passage portal = (!mountainWall || mountainRiverPortalAllowed)
                            ? surveyedMouth(x, z, water + 3, 6, relief, false)
                            : null;
                        if (portal == null && sideRiverExitAllowed && column.underground().present()
                            && (!mountainWall || mountainSlot)) {
                            portal = surveyedSurfaceExit(x, z, water, 5, 0, 0);
                        }
                        if (portal == null && column.underground().present()) {
                            portal = surveyedUndergroundBranch(x, z, water + 3, 5, BRANCH_PROBES, false);
                        }
                        if (portal != null) riverPortal = portal;
                    }
                } else if (mega && large == null && column.slope() >= 0.70
                    && column.height() > terrain.bounds().seaLevel() + config.megaDiameter()
                    && !terrain.caves().nearMountainRift(x, z)
                    && !terrain.caves().nearGlacialCavern(x, z)) {
                    int radius = Math.min(24, config.megaDiameter() / 2);
                    large = surveyedMouth(x, z, column.height() - radius - 8, radius,
                        Math.max(config.megaRelief(), radius * 2 + 12), true);
                } else if (karstHill && hillsidePortal == null && riverPortal == null && large == null
                    && column.slope() >= 0.26 && column.waterLevel() <= column.height() && !column.lake()
                    && column.height() > terrain.bounds().seaLevel() + 10
                    && !terrain.caves().nearMountainRift(x, z)) {
                    boolean mountainSlope = column.height() > terrain.bounds().seaLevel() + 85
                        || terrain.mountainUpliftAt(x, z) > 32.0;
                    if (!mountainSlope || (mountainSlot && column.height() <= terrain.bounds().seaLevel() + 220)) {
                        hillsidePortal = surveyedMouth(x, z, column.height() - 1, 6, 12, false);
                    }
                } else if (hillsidePortal == null && riverPortal == null && large == null
                    && column.slope() >= 0.25 && !column.lake()
                    && column.height() >= terrain.bounds().seaLevel() + 1
                    && column.height() <= terrain.bounds().seaLevel() + 12
                    && !terrain.caves().nearMountainRift(x, z)) {
                    // Coastal cliff sea-cave entrance opening right at sea level into littoral grottos / karst.
                    hillsidePortal = surveyedMouth(x, z, terrain.bounds().seaLevel() + 3, 6, 10, false);
                }
            }
        }
        if (riverPortal != null) {
            if (result == null) result = new ArrayList<>(2);
            result.add(riverPortal);
        } else if (large != null) {
            if (result == null) result = new ArrayList<>(1);
            result.add(large);
        } else if (hillsidePortal != null) {
            if (result == null) result = new ArrayList<>(1);
            result.add(hillsidePortal);
        }
        return result == null ? List.of() : List.copyOf(result);
    }

    private boolean nearCoveredWater(int x, int z, int water) {
        for (int[] direction : DIRECTIONS) {
            var river = terrain.sample(x + 12 * direction[0], z + 12 * direction[1]).underground();
            if (river.present() && Math.abs(river.water() - water) <= 4) return true;
        }
        return false;
    }

    private Passage surveyedMouth(int x, int z, int y, int radius, int relief, boolean mega) {
        for (int[] direction : DIRECTIONS) {
            double length = Math.hypot(direction[0], direction[1]);
            double dx = direction[0] / length, dz = direction[1] / length;
            int collar = mega ? radius : 10;
            var front = terrain.sample(round(x - dx * collar), round(z - dz * collar));
            var back = terrain.sample(round(x + dx * (radius + 12)), round(z + dz * (radius + 12)));
            if (back.height() - front.height() < relief || front.height() >= y - 1
                || back.height() < y + radius + 5 || back.waterLevel() > back.height() || back.underground().present()) continue;
            if (mega && (front.river() || back.river() || front.lake() || front.underground().present())) continue;
            int targetY = y - Math.max(12, radius);
            for (int probe : FAULT_PROBES) {
                int tx = round(x + dx * probe), tz = round(z + dz * probe);
                var deep = terrain.sample(tx, tz);
                if (deep.waterLevel() > deep.height() || deep.underground().present()) continue;
                int join = findJoinY(tx, tz, deep, y, targetY, 4);
                if (join == Integer.MIN_VALUE) continue;
                double bend = signed(hash(seed, x, z)) * (mega ? 11 : 14);
                return new Passage(x - dx * (collar + 4), z - dz * (collar + 4), y,
                    tx + dx * 6, tz + dz * 6, join, radius, mega, true, bend);
            }
        }
        return null;
    }

    /**
     * Searches outward in 16 directions from an underground river point to find the nearest open
     * mountainside or valley face, then bores a walkable sloping surface entrance straight into the river vault.
     */
    private Passage surveyedSurfaceExit(int rx, int rz, int waterY, int radius, double preferX, double preferZ) {
        int riverY = waterY + 3;
        double bestScore = Double.POSITIVE_INFINITY;
        double bestDx = 0, bestDz = 0;
        int bestDist = 0, bestExitY = 0;
        boolean hasPreference = Math.hypot(preferX, preferZ) > 0.1;

        for (double[] dir : DIRS_16) {
            double dx = dir[0], dz = dir[1];
            double align = hasPreference ? (dx * preferX + dz * preferZ) : 0;
            for (int dist = 14; dist <= MAX_SURFACE_EXIT_DIST; dist += 8) {
                int ex = round(rx + dx * dist);
                int ez = round(rz + dz * dist);
                var col = terrain.sample(ex, ez);
                if (col.lake()) break;
                if (col.underground().present()) continue;

                boolean wetOutside = col.waterLevel() > col.height();
                int exitY = wetOutside
                    ? Math.max(riverY, col.waterLevel() + 2)
                    : Math.max(riverY, col.height() - 1);
                int climb = exitY - riverY;
                if (climb > 52 || (wetOutside && climb > 20)) continue;
                if (climb > dist * 0.44) continue;
                // Must actually break out of the mountain slope (not still buried deep under rock).
                if (!wetOutside && col.height() > exitY + 3) continue;

                // Confirm open sky/valley 10 blocks further outside so the entrance is visible and unobstructed.
                var outer = terrain.sample(round(ex + dx * 10), round(ez + dz * 10));
                if (outer.underground().present() || outer.lake()) continue;
                int outerTop = Math.max(outer.height(), outer.waterLevel());
                if (outerTop > exitY - 2) continue;

                // Confirm the tunnel stays underground behind the mouth rather than cutting through air.
                if (dist >= 32) {
                    var mid = terrain.sample(round(rx + dx * (dist * 0.5)), round(rz + dz * (dist * 0.5)));
                    int midY = (riverY + exitY) / 2;
                    if (mid.height() < midY + 3) break;
                }

                double score = dist + climb * 0.5 - align * 28;
                if (score < bestScore) {
                    bestScore = score;
                    bestDx = dx;
                    bestDz = dz;
                    bestDist = dist;
                    bestExitY = exitY;
                }
                break;
            }
        }
        if (bestDist == 0) return null;
        double ex = rx + bestDx * bestDist;
        double ez = rz + bestDz * bestDist;
        double bend = signed(hash(seed + 41, rx, rz)) * Math.min(10, bestDist * 0.12);
        // Orient u=0 just outside the cliff face (surfaceMouth=true breaks cleanly into daylight)
        // and u=1 INSIDE the underground river vault (penetrates 6 blocks into the river air).
        return new Passage(ex + bestDx * 6, ez + bestDz * 6, bestExitY,
            rx - bestDx * 6, rz - bestDz * 6, riverY, radius, false, true, bend);
    }

    /**
     * Under colossal massifs no hillside is reachable; real headwaters there are karst springs fed by
     * the mountain's own cave system. Link the source to the nearest point inside a giant mountain rift
     * or glacial cathedral (capped within MAX_RIFT_EXIT_DIST so chunk boundaries never clip the tunnel).
     */
    private Passage connectToMountainRift(int rx, int rz, int y, int radius) {
        int searchSpan = 460;
        int bestTx = 0, bestTz = 0, bestJoin = Integer.MIN_VALUE;
        double bestDist = Double.POSITIVE_INFINITY;

        for (var rift : terrain.caves().mountainRiftsIn(rx - searchSpan, rz - searchSpan, rx + searchSpan, rz + searchSpan)) {
            int[] hit = probeCavernRay(rx, rz, y, rift.cx(), rift.cz(), TectonicCaveGenerator.KIND_MOUNTAIN_RIFT);
            if (hit != null && hit[3] < bestDist) {
                bestDist = hit[3];
                bestTx = hit[0];
                bestTz = hit[1];
                bestJoin = hit[2];
            }
        }
        for (var glacial : terrain.caves().glacialCavernsIn(rx - searchSpan, rz - searchSpan, rx + searchSpan, rz + searchSpan)) {
            int[] hit = probeCavernRay(rx, rz, y, glacial.cx(), glacial.cz(), TectonicCaveGenerator.KIND_GLACIAL);
            if (hit != null && hit[3] < bestDist) {
                bestDist = hit[3];
                bestTx = hit[0];
                bestTz = hit[1];
                bestJoin = hit[2];
            }
        }
        if (bestJoin == Integer.MIN_VALUE) return null;
        double dx = (bestTx - rx) / bestDist, dz = (bestTz - rz) / bestDist;
        if (!staysUnderground(rx, rz, y, dx, dz, (int) bestDist, bestJoin, radius)) return null;
        double bend = signed(hash(seed + 47, rx, rz)) * Math.min(10, bestDist * 0.06);
        return new Passage(rx - dx * 4, rz - dz * 4, y, bestTx + dx * 6, bestTz + dz * 6, bestJoin, radius, false, false, bend);
    }

    private int[] probeCavernRay(int rx, int rz, int y, int cx, int cz, byte targetKind) {
        double total = Math.hypot(cx - rx, cz - rz);
        if (total < 24) return null;
        double dx = (cx - rx) / total, dz = (cz - rz) / total;
        int maxDist = (int) Math.min(total, MAX_RIFT_EXIT_DIST - 4);
        for (int dist = 36; dist <= maxDist; dist += 24) {
            int tx = round(rx + dx * dist);
            int tz = round(rz + dz * dist);
            var col = terrain.sample(tx, tz);
            if (col.lake() || col.waterLevel() > col.height() || col.underground().present()) continue;
            var cave = terrain.caves().sample(tx, tz, col);
            for (var interval : cave.faults()) {
                if (interval.kind() != targetKind || interval.pillar()) continue;
                int low = interval.bottom() + 2;
                if (interval.water() != TerrainEngine.NO_WATER) low = Math.max(low, interval.water() + 1);
                int high = interval.top() - 3;
                if (high < low) continue;
                int join = Math.clamp(y, low, high);
                if (Math.abs(join - y) <= dist * 0.52) {
                    return new int[]{tx, tz, join, dist};
                }
            }
        }
        return null;
    }

    /**
     * Last-resort guarantee for buried headwaters: picks the direction where the terrain falls fastest
     * relative to the river and bores a long climbing ramp (grade <= 0.5) out to daylight.
     */
    private Passage forcedSurfaceExit(int rx, int rz, int waterY, int radius) {
        int riverY = waterY + 3;
        double bestScore = Double.POSITIVE_INFINITY;
        double bestDx = 0, bestDz = 0;
        int bestDist = 0, bestExitY = 0;
        for (double[] dir : DIRS_16) {
            double dx = dir[0], dz = dir[1];
            for (int dist = 24; dist <= MAX_RIFT_EXIT_DIST; dist += 8) {
                var col = terrain.sample(round(rx + dx * dist), round(rz + dz * dist));
                if (col.lake() || col.underground().present()) continue;
                int top = Math.max(col.height(), col.waterLevel());
                int exitY = col.waterLevel() > col.height() ? col.waterLevel() + 2 : col.height() - 1;
                exitY = Math.max(exitY, riverY);
                int climb = exitY - riverY;
                if (climb > dist * 0.5) continue;
                var outer = terrain.sample(round(rx + dx * (dist + 10)), round(rz + dz * (dist + 10)));
                if (Math.max(outer.height(), outer.waterLevel()) > top + 2) continue;
                double score = dist + climb * 0.8;
                if (score < bestScore) {
                    bestScore = score;
                    bestDx = dx;
                    bestDz = dz;
                    bestDist = dist;
                    bestExitY = exitY;
                }
                break;
            }
        }
        if (bestDist == 0) return null;
        double ex = rx + bestDx * bestDist;
        double ez = rz + bestDz * bestDist;
        double bend = signed(hash(seed + 43, rx, rz)) * Math.min(8, bestDist * 0.08);
        return new Passage(ex + bestDx * 6, ez + bestDz * 6, bestExitY,
            rx - bestDx * 6, rz - bestDz * 6, riverY, radius, false, true, bend);
    }

    /**
     * Connects an underground river to a substantial tectonic fault or megacavern,
     * verifying the entire path stays safely underground so it never terminates as a capped cliff stub.
     */
    private Passage surveyedUndergroundBranch(int x, int z, int y, int radius, int[] probes, boolean allowAscend) {
        for (double[] dir : DIRS_16) {
            double dx = dir[0], dz = dir[1];
            var wall = terrain.sample(round(x + dx * 18), round(z + dz * 18));
            if (wall.underground().present() || wall.waterLevel() > wall.height() || wall.height() < y + radius + 6) continue;
            int targetY = allowAscend ? y - 6 : y - 14;
            int maxJoinY = allowAscend ? y + 32 : y;
            for (int probe : probes) {
                int tx = round(x + dx * probe), tz = round(z + dz * probe);
                var deep = terrain.sample(tx, tz);
                if (deep.waterLevel() > deep.height() || deep.underground().present()) continue;
                int join = findJoinY(tx, tz, deep, maxJoinY, targetY, 5);
                if (join == Integer.MIN_VALUE) continue;
                if (allowAscend && join - y > probe * 0.42) continue;
                if (!staysUnderground(x, z, y, dx, dz, probe, join, radius)) continue;
                double bend = signed(hash(seed + 19, x, z)) * Math.min(10, probe * 0.12);
                return new Passage(x - dx * 4, z - dz * 4, y,
                    tx + dx * 6, tz + dz * 6, join, radius, false, false, bend);
            }
        }
        return null;
    }

    private boolean staysUnderground(int x, int z, int y0, double dx, double dz, int probe, int y1, int radius) {
        for (int d = 16; d < probe; d += 12) {
            double u = (double) d / probe;
            double expectedY = lerp(y0, y1, smoother(0.14, 0.88, u));
            var mid = terrain.sample(round(x + dx * d), round(z + dz * d));
            if (mid.lake() || mid.waterLevel() > mid.height() || mid.height() < expectedY + radius + 3) {
                return false;
            }
        }
        return true;
    }

    /**
     * Finds the single best exterior cliffside direction for a giant mountain rift-cavern and bores
     * ONE grand, wide portal (radius 11..18 -> ~22..36 blocks wide, scaling with mountain height).
     */
    private Passage surveyedMountainRiftPortal(TectonicCaveGenerator.MountainRift rift) {
        var caves = terrain.caves();
        double portalScale = caves.mountainPortalScale();
        if (portalScale <= 0.01) return null;
        int sea = terrain.bounds().seaLevel();
        var centerCol = terrain.sample(rift.cx(), rift.cz());
        double aboveSea = centerCol.height() - sea;
        double minRelief = Math.min(78, Math.max(24, caves.mountainMinY() - sea));
        if (aboveSea < minRelief || centerCol.lake()) return null;

        int effMin = Math.max(terrain.bounds().minY() + 8, caves.mountainMinY());
        int effMax = Math.min(centerCol.height() - terrain.settings().caves().cover(), caves.mountainMaxY());
        if (effMax - effMin < 10) return null;
        double cathedralH = clamp((42 + 0.36 * aboveSea) * Math.sqrt(clamp(terrain.settings().option(WorldOption.MOUNTAIN_CAVE_SCALE), 0.1, 4)), 36, 480);
        int floorY = caves.mountainRiftBaseFloor(rift, aboveSea, effMin, effMax, cathedralH);
        int radius = (int) Math.round(clamp((10 + aboveSea / 280.0) * portalScale, 5, 20));
        int joinY = Math.min(effMax - 4, floorY + radius);
        return boreGrandMountainPortal(rift.cx(), rift.cz(), joinY, radius, rift.angle(), 77);
    }

    /**
     * Finds the single best snowy cliffside face for a high-altitude glacial ice cathedral (even above Y=400..1500)
     * and bores ONE wide icy archway straight into the frozen dome.
     */
    private Passage surveyedGlacialPortal(TectonicCaveGenerator.GlacialCavern g) {
        var caves = terrain.caves();
        double portalScale = caves.glacialPortalScale();
        if (portalScale <= 0.01) return null;
        int sea = terrain.bounds().seaLevel();
        var centerCol = terrain.sample(g.cx(), g.cz());
        double aboveSea = centerCol.height() - sea;
        double minRelief = Math.min(155, Math.max(40, caves.glacialMinY() - sea));
        if (aboveSea < minRelief || centerCol.lake()) return null;
        boolean coldPeak = centerCol.temperature() <= terrain.settings().caves().zones().coldThreshold() + 0.25
            || aboveSea >= 320;
        if (!coldPeak) return null;

        int effMin = Math.max(terrain.bounds().minY() + 8, caves.glacialMinY());
        int effMax = Math.min(centerCol.height() - terrain.settings().caves().cover(), caves.glacialMaxY());
        if (effMax - effMin < 10) return null;
        double domeH = clamp((36 + 0.26 * Math.max(0, aboveSea - 140)) * Math.sqrt(clamp(terrain.settings().option(WorldOption.GLACIAL_CAVE_SCALE), 0.1, 4)), 26, 320);
        int floorY = caves.glacialBaseFloor(g, aboveSea, effMin, effMax, domeH);
        int radius = (int) Math.round(clamp((10 + Math.max(0, aboveSea - 140) / 300.0) * portalScale, 5, 20));
        int joinY = Math.min(effMax - 4, floorY + radius);
        return boreGrandMountainPortal(g.cx(), g.cz(), joinY, radius, g.angle(), 93);
    }

    private Passage boreGrandMountainPortal(int cx, int cz, int joinY, int radius, double angle, int salt) {
        double axisX = Math.cos(angle);
        double axisZ = Math.sin(angle);
        double bestScore = Double.POSITIVE_INFINITY;
        double bestDx = 0, bestDz = 0;
        int bestDist = 0, bestExitY = 0;

        for (double[] dir : DIRS_16) {
            double dx = dir[0], dz = dir[1];
            double axisAlign = Math.abs(dx * axisX + dz * axisZ);
            for (int dist = 40; dist <= MAX_RIFT_EXIT_DIST; dist += 12) {
                int ex = round(cx + dx * dist);
                int ez = round(cz + dz * dist);
                var col = terrain.sample(ex, ez);
                if (col.lake() || col.waterLevel() > col.height()) break;
                if (col.underground().present()) continue;

                int exitY = Math.max(joinY - 18, col.height() - Math.min(6, Math.max(2, radius / 3)));
                int delta = exitY - joinY;
                if (delta > 64 || delta < -20) continue;
                if (Math.abs(delta) > dist * 0.46) continue;
                if (col.height() > exitY + Math.max(4, radius / 2)) continue;

                var outer = terrain.sample(round(ex + dx * 16), round(ez + dz * 16));
                if (outer.lake() || outer.underground().present()) continue;
                if (Math.max(outer.height(), outer.waterLevel()) > exitY - 4) continue;

                var mid = terrain.sample(round(cx + dx * (dist * 0.5)), round(cz + dz * (dist * 0.5)));
                if (mid.height() < (joinY + exitY) / 2 + radius + 6) break;

                double score = dist + Math.abs(delta) * 0.6 - axisAlign * 38;
                if (score < bestScore) {
                    bestScore = score;
                    bestDx = dx;
                    bestDz = dz;
                    bestDist = dist;
                    bestExitY = exitY;
                }
                break;
            }
        }
        if (bestDist == 0) return null;
        double ex = cx + bestDx * bestDist;
        double ez = cz + bestDz * bestDist;
        double bend = signed(hash(seed + salt, cx, cz)) * Math.min(14, bestDist * 0.10);
        return new Passage(ex + bestDx * 10, ez + bestDz * 10, bestExitY,
            cx - bestDx * 14, cz - bestDz * 14, joinY, radius, true, true, bend);
    }

    private int findJoinY(int tx, int tz, TerrainEngine.Column deep, int maxY, int targetY, int minClearance) {
        var cave = terrain.caves().sample(tx, tz, deep);
        int bestDistance = Integer.MAX_VALUE;
        int join = Integer.MIN_VALUE;
        for (var fault : cave.faults()) {
            if (fault.pillar()) continue;
            int low = fault.bottom() + 1;
            if (fault.water() != TerrainEngine.NO_WATER) low = Math.max(low, fault.water() + 1);
            if (fault.lava() != TerrainEngine.NO_WATER) low = Math.max(low, fault.lava() + 2);
            int high = fault.top() - 1;
            if (high - low < minClearance - 2) continue;
            int middle = Math.clamp(targetY, low, high);
            int distance = Math.abs(middle - targetY);
            if (middle <= maxY && distance < bestDistance && maxY - middle < 76) {
                bestDistance = distance;
                join = middle;
            }
        }
        var chamber = cave.chamber();
        if (chamber != null && !cave.pillar()) {
            int low = cave.wet() ? Math.max(chamber.bottom() + 2, cave.lava() + 3) : chamber.bottom() + 2;
            int high = chamber.top() - 2;
            if (high - low >= minClearance) {
                int middle = Math.clamp(targetY, low, high);
                int distance = Math.abs(middle - targetY);
                if (middle <= maxY && distance < bestDistance && maxY - middle < 76) {
                    join = middle;
                }
            }
        }
        return join;
    }

    private static int round(double x) {
        return (int) Math.round(x);
    }

    public static final class Passage {
        private static final int STEPS = 8;
        private final double[] x = new double[STEPS + 1], z = new double[STEPS + 1], y = new double[STEPS + 1];
        private final double radius;
        private final boolean mega;
        private final boolean surfaceMouth;
        private final double mouthU;
        private final double minX, minZ, maxX, maxZ;

        Passage(double x0, double z0, int y0, double x1, double z1, int y1, double radius, boolean mega, boolean surfaceMouth, double bend) {
            this.radius = radius;
            this.mega = mega;
            this.surfaceMouth = surfaceMouth;
            double length = Math.max(1e-6, Math.hypot(x1 - x0, z1 - z0));
            this.mouthU = Math.min(0.28, 16.0 / length);
            for (int i = 0; i <= STEPS; i++) {
                double u = (double) i / STEPS;
                // Keep lateral bend zero at both endpoints (u <= 0.08 and u >= 0.88)
                // so the passage never drifts sideways off the surveyed portal or target.
                double lateral = Math.sin(Math.PI * smoother(0.08, 0.88, u)) * bend;
                x[i] = lerp(x0, x1, u) - (z1 - z0) / length * lateral;
                z[i] = lerp(z0, z1, u) + (x1 - x0) / length * lateral;
                y[i] = lerp(y0, y1, smoother(0.14, 0.88, u));
            }
            double margin = radius * 1.55 + Math.abs(bend) + 4.0;
            minX = Math.min(x0, x1) - margin;
            maxX = Math.max(x0, x1) + margin;
            minZ = Math.min(z0, z1) - margin;
            maxZ = Math.max(z0, z1) + margin;
        }

        public TectonicCaveGenerator.Interval sample(int px, int pz, TerrainEngine.Column surface, WorldBounds bounds) {
            if (px < minX || px > maxX || pz < minZ || pz > maxZ) return null;
            if (surface.lake()) return null;
            double nearest = Double.POSITIVE_INFINITY, at = 0;
            int station = 0;
            for (int i = 0; i < STEPS; i++) {
                double dx = x[i + 1] - x[i], dz = z[i + 1] - z[i];
                double u = clamp(((px - x[i]) * dx + (pz - z[i]) * dz) / (dx * dx + dz * dz), 0, 1);
                double ex = px - x[i] - u * dx, ez = pz - z[i] - u * dz;
                double square = ex * ex + ez * ez;
                if (square < nearest) {
                    nearest = square;
                    station = i;
                    at = u;
                }
            }
            double u = (station + at) / STEPS;
            double baseWidth = lerp(radius, mega ? 8.5 : 4.6, smoother(0.20, 1, u));
            // Multi-octave rock roughness breaks up the geometric cylinder into fractured, eroded strata.
            double wallNoise = simplex(0x41B29E31L, px, pz, 11.5) * 0.65 + simplex(0x7C903D5FL, px, pz, 4.7) * 0.35;
            double strataNoise = simplex(0x1F8A24B3L, px, pz, 8.0) * 0.60 + simplex(0x5E31C9A7L, px, pz, 3.6) * 0.40;
            double mouthFlare = surfaceMouth ? (1.0 - smoother(0.0, Math.min(0.42, mouthU + 0.08), u)) : 0.0;
            double localWidth = baseWidth * (1.0 + 0.24 * wallNoise + mouthFlare * (0.14 + 0.10 * strataNoise));
            localWidth = Math.max(baseWidth * 0.64, localWidth);
            if (nearest >= localWidth * localWidth) return null;

            // Smooth parabolic arch profile (zero infinite-slope cliff jump at the outer rim r -> localWidth)
            double edge = Math.max(0.0, 1.0 - nearest / (localWidth * localWidth));
            double archRoof = Math.pow(edge, 0.76);
            double archFloor = Math.pow(edge, 0.84);
            double center = lerp(y[station], y[station + 1], at);
            // Asymmetric cave profile: flatter terraced floor + rougher, higher fractured rock arch.
            double floorDrop = archFloor * (mega ? Math.min(18.0, baseWidth * 0.56) : baseWidth * 0.48) + strataNoise * 1.15 * archFloor;
            floorDrop = Math.max(1.2, Math.round(floorDrop * 0.65) / 0.65);
            double roofRise = archRoof * (mega ? Math.min(26.0, baseWidth * 0.90) : baseWidth * 0.84)
                + (wallNoise * 1.50 + strataNoise * 0.80 + mouthFlare * 1.10) * archRoof;
            int min = Math.max(bounds.minY() + 8, (int) Math.ceil(center - floorDrop));
            int naturalMax = (int) Math.floor(center + roofRise);
            // For surface mouths, break cleanly through the cliff face across the outer portal (u <= mouthU)
            // and restore a solid multi-block rock arch cover inside the mountain (never paper-thin 2-block snow curtains).
            int innerCover = mega ? 8 : 2;
            double roofEnd = Math.min(0.55, mouthU + 0.16);
            int roofCap = !surfaceMouth
                ? surface.height() - innerCover
                : u <= mouthU
                    ? naturalMax
                    : (int) Math.round(lerp(naturalMax, surface.height() - innerCover, smoother(mouthU, roofEnd, u)));
            int max = Math.min(roofCap, naturalMax);
            if (!mega && surfaceMouth && u <= Math.min(0.16, mouthU)) min = Math.max(min, (int) y[0] - 2);
            // Never carve below surface river water, and only protect an underground river if the passage
            // actually intersects the river's vertical band (never erase passages cleanly above or below).
            if (surface.waterLevel() > surface.height() && max >= surface.height()) {
                min = Math.max(min, surface.waterLevel() + 1);
            }
            var river = surface.underground();
            if (river.present() && max >= river.bed() && min <= river.ceiling()) {
                min = Math.max(min, river.water() + 1);
            }
            return max - min < 2 ? null : new TectonicCaveGenerator.Interval(min, max);
        }
    }
}
