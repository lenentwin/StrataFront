package dev.stratafront.terrain;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.PriorityQueue;
import java.util.function.DoubleBinaryOperator;

import static dev.stratafront.terrain.TerrainNoise.*;
import static dev.stratafront.terrain.WorldOption.*;

final class Drainage {
    private static final int SEA = TerrainEngine.SEA_LEVEL;
    static final double WIDTH_MARGIN = 1.32;
    static final double MIN_WATER_BLEND = 108;
    private static final double OUTER_BANK = 1.55;
    private static final double CORE_BANK = 1.04;
    private static final double TWI_MIN = 0.0;
    private static final double TWI_MAX = 14.0;
    private static final double TWI_MIN_SLOPE = 0.01;
    private static final double DIVIDE_ELEVATION_LIMIT = 28.0;
    private static final double OROG_FACTOR_MIN = 0.8;
    private static final double OROG_FACTOR_MAX = 1.2;
    private static final int CHUTE_GRID_SIDE = 64;
    private static final double CHUTE_CELL_SIZE = (double) Island.SIZE / CHUTE_GRID_SIDE;

    static final Channel NO_CHANNEL = new Channel(0, OUTER_BANK, SEA, 0, 0, 0, 0, 0, 0, 0, false, false);
    private static final ThreadLocal<Match> MATCH = ThreadLocal.withInitial(Match::new);
    private static final ThreadLocal<double[]> TERRACE_WATER = ThreadLocal.withInitial(() -> new double[1]);
    private static final ThreadLocal<RockMixProbe> ROCK_MIX_PROBE = ThreadLocal.withInitial(RockMixProbe::new);

    private final Island island;
    private final RiverReach[] indexedSegments;
    private final Node index;
    private final List<RiverOxbow> oxbows;
    private final List<RiverChute> chutes;
    private final RiverChute[][] chuteBuckets;
    private final RiverChute.SurveyStats chuteStats;
    private final HydroFields hydroFields;
    private final OreProspecting.RockMix[] reachRockMix;
    private final List<ConfluenceInfo> confluences;

    List<RiverOxbow> oxbows() {
        return oxbows;
    }

    List<RiverChute> chutes() {
        return chutes;
    }

    RiverChute.SurveyStats chuteStats() {
        return chuteStats;
    }

    double outer() {
        return outer;
    }

    double terraceGravelAt(double worldX, double worldZ) {
        RiverChute[] bucket = chuteBucketAt(worldX, worldZ);
        if (bucket == null) return 0.0;
        double best = 0.0;
        for (int i = 0; i < bucket.length; i++) {
            RiverChute chute = bucket[i];
            if (!chute.containsBounds(worldX, worldZ)) continue;
            double pocket = chute.gravelPocket(worldX, worldZ);
            if (pocket > best) best = pocket;
        }
        return best;
    }

    private RiverChute[] chuteBucketAt(double worldX, double worldZ) {
        if (chuteBuckets == null) return null;
        int gx = (int) Math.floor((worldX - island.originX) / CHUTE_CELL_SIZE);
        int gz = (int) Math.floor((worldZ - island.originZ) / CHUTE_CELL_SIZE);
        if (gx < 0 || gx >= CHUTE_GRID_SIDE || gz < 0 || gz >= CHUTE_GRID_SIDE) return null;
        return chuteBuckets[(gz << 6) | gx];
    }

    private RiverChute[][] buildChuteBuckets(List<RiverChute> list) {
        if (list == null || list.isEmpty()) return null;
        RiverChute[][] grid = new RiverChute[CHUTE_GRID_SIDE * CHUTE_GRID_SIDE][];
        for (int c = 0; c < list.size(); c++) {
            RiverChute chute = list.get(c);
            int gx0 = Math.clamp((int) Math.floor((chute.minX() - island.originX) / CHUTE_CELL_SIZE), 0, CHUTE_GRID_SIDE - 1);
            int gx1 = Math.clamp((int) Math.floor((chute.maxX() - island.originX) / CHUTE_CELL_SIZE), 0, CHUTE_GRID_SIDE - 1);
            int gz0 = Math.clamp((int) Math.floor((chute.minZ() - island.originZ) / CHUTE_CELL_SIZE), 0, CHUTE_GRID_SIDE - 1);
            int gz1 = Math.clamp((int) Math.floor((chute.maxZ() - island.originZ) / CHUTE_CELL_SIZE), 0, CHUTE_GRID_SIDE - 1);
            for (int gz = gz0; gz <= gz1; gz++) {
                for (int gx = gx0; gx <= gx1; gx++) {
                    int idx = (gz << 6) | gx;
                    RiverChute[] prev = grid[idx];
                    if (prev == null) {
                        grid[idx] = new RiverChute[]{chute};
                    } else {
                        RiverChute[] next = Arrays.copyOf(prev, prev.length + 1);
                        next[prev.length] = chute;
                        grid[idx] = next;
                    }
                }
            }
        }
        return grid;
    }

    RiverOxbow oxbowAt(double x, double z) {
        for (int i = 0; i < oxbows.size(); i++) {
            var site = oxbows.get(i);
            double reach = site.reach() / scale;
            double dx = x - site.x(), dz = z - site.z();
            if (dx * dx + dz * dz <= reach * reach) return site;
        }
        return null;
    }
    private final LakeBasins.LakeIndex lakes;
    private final List<SourcePoint> undergroundSources;
    private final double maximumWidth;
    private final double maximumDepth;
    private final double scale;
    private final double wideRiverProfile;
    private final int side;
    private final int cells;
    private final double outer;
    private final double searchLimit;
    private final double mixSearchLimit;
    private final double minimumWidth;
    private final double minimumDepth;
    private final double meanWidth;
    private final double meanDepth;
    private final double asymmetry;
    private final double terraces;
    private final double incision;
    private final double caveWidth;
    private final double caveCeiling;
    private final double cavePockets;

    Drainage(Island island, TerrainSettings settings) {
        this(island, settings, new LakeBasins(island.worldSeed, settings), null);
    }

    Drainage(Island island, TerrainSettings settings, LakeBasins lakeSurvey) {
        this(island, settings, lakeSurvey, null);
    }

    Drainage(Island island, TerrainSettings settings, LakeBasins lakeSurvey,
             DoubleBinaryOperator orographicMoisture) {
        this.island = island;
        TerrainSettings.Landscape landscape = settings.landscape();
        scale = settings.effectiveScale();
        int subdivisions = Math.max(12, (int) Math.round(Island.SIZE / clamp(settings.option(HYDRO_GRID_SPACING), 72, 960)));
        double spacing = (double) Island.SIZE / subdivisions;
        side = subdivisions + 1;
        cells = side * side;
        outer = clamp(settings.option(RIVER_FLOODPLAIN), 1.15, 3.8);
        searchLimit = outer * outer;
        double mixBoundRatio = (1.15 * outer / WIDTH_MARGIN) + (18.0 / MIN_WATER_BLEND);
        mixSearchLimit = Math.max(searchLimit, mixBoundRatio * mixBoundRatio);
        asymmetry = clamp(settings.option(RIVER_ASYMMETRY), 0, 1.5);
        terraces = clamp(settings.option(RIVER_TERRACES), 0, 2);
        incision = clamp(settings.option(RIVER_INCISION), 0, 170);
        caveWidth = clamp(settings.option(CAVE_RIVER_WIDTH), 0, 260);
        caveCeiling = clamp(settings.option(CAVE_RIVER_AIR), 3, 72);
        cavePockets = clamp(settings.option(CAVE_POCKETS), 0, 2);
        maximumWidth = Math.min(Island.SIZE * 0.48, landscape.riverWidth() * 0.5 / scale);
        maximumDepth = Math.min(TerrainEngine.HEIGHT, landscape.riverDepth());
        minimumWidth = Math.min(maximumWidth, settings.option(RIVER_MIN_WIDTH) * 0.5 / scale);
        minimumDepth = Math.min(maximumDepth, settings.option(RIVER_MIN_DEPTH));
        meanWidth = clamp(settings.option(RIVER_MEAN_WIDTH), 0, 1);
        meanDepth = clamp(settings.option(RIVER_MEAN_DEPTH), 0, 1);
        wideRiverProfile = smooth(94, 550, landscape.riverWidth());
        double sourceFlow = Math.max(0.7, 8.5 / landscape.riverDensity());
        double humidity = clamp(settings.humidity(), -1.5, 1.5);
        if (!(maximumWidth > 0) || !(maximumDepth > 0) || landscape.riverDensity() == 0) {
            oxbows = List.of();
            chutes = List.of();
            chuteBuckets = null;
            chuteStats = RiverChute.SurveyStats.EMPTY;
            indexedSegments = new RiverReach[0];
            index = null;
            lakes = lakeSurvey.index(island, lakeSurvey.survey(island));
            undergroundSources = List.of();
            hydroFields = null;
            reachRockMix = null;
            confluences = List.of();
            return;
        }
        double[] x = new double[cells];
        double[] z = new double[cells];
        double[] raw = new double[cells];
        double[] floor = new double[cells];
        double[] flow = new double[cells];
        int[] downstream = new int[cells];
        int[] order = new int[cells];
        RiverReach[] segments = new RiverReach[cells];
        Arrays.fill(floor, Double.POSITIVE_INFINITY);
        Arrays.fill(downstream, -1);
        PriorityQueue<Integer> open = new PriorityQueue<>(Comparator.<Integer>comparingDouble(index -> floor[index])
            .thenComparingInt(Integer::intValue));

        for (int j = 0; j < side; j++) {
            for (int i = 0; i < side; i++) {
                int index = index(i, j);
                long location = hash(island.seed, i, j);
                x[index] = i * spacing + signed(mix(location + 413)) * spacing * 0.25;
                z[index] = j * spacing + signed(mix(location + 417)) * spacing * 0.25;
                raw[index] = island.height(island.originX + x[index], island.originZ + z[index]);
                if (raw[index] <= SEA - 1) {
                    floor[index] = raw[index];
                    open.add(index);
                }
                double rainfall = 0.94 + humidity * 0.22 + 0.36 * noise(island.seed + 420, x[index], z[index], 1130);
                flow[index] = Math.max(0.24, rainfall);
            }
        }

        // Flood from the sea. Even a closed depression gets a monotonic route across its lowest spill saddle.
        int visited = 0;
        while (!open.isEmpty()) {
            int current = open.remove();
            order[visited++] = current;
            int i = current % side;
            int j = current / side;
            for (int dz = -1; dz <= 1; dz++) {
                for (int dx = -1; dx <= 1; dx++) {
                    if ((dx == 0 && dz == 0) || i + dx < 0 || i + dx >= side || j + dz < 0 || j + dz >= side) {
                        continue;
                    }
                    int next = index(i + dx, j + dz);
                    if (floor[next] == Double.POSITIVE_INFINITY) {
                        floor[next] = Math.max(raw[next], floor[current] + 0.04);
                        downstream[next] = current;
                        open.add(next);
                    }
                }
            }
        }

        double maxLength = settings.option(RIVER_MAX_LENGTH);
        double minLength = settings.option(RIVER_MIN_LENGTH);
        if (maxLength > 0) minLength = Math.min(minLength, maxLength);
        if (minLength > 0) extendMainStem(x, z, raw, floor, order, visited, downstream, minLength);

        boolean hydroEnabled = settings.waterWindTracesEnabled();
        double[] gridX = hydroEnabled ? x.clone() : null;
        double[] gridZ = hydroEnabled ? z.clone() : null;
        double[] basePrecip = hydroEnabled ? flow.clone() : null;

        for (int k = visited - 1; k >= 0; k--) {
            int current = order[k];
            int drain = downstream[current];
            if (drain < 0) {
                continue;
            }
            flow[drain] += flow[current];
        }

        TrunkPlan plan = minLength > 0 ? planTrunks(x, z, raw, order, visited, downstream, minLength) : null;
        int[] mainInlet = new int[cells];
        Arrays.fill(mainInlet, -1);
        for (int k = 0; k < visited; k++) {
            int current = order[k];
            int drain = downstream[current];
            if (drain >= 0 && active(current, flow, sourceFlow, plan) &&
                preferredInlet(current, mainInlet[drain], flow, plan)) {
                mainInlet[drain] = current;
            }
        }

        double[] waterLevels = new double[cells];
        for (int k = 0; k < visited; k++) {
            int current = order[k];
            int drain = downstream[current];
            double heightAboveSea = Math.max(0, floor[current] - channelCut(flow[current]) - SEA);
            double backwater = lerp(3, 10, wideRiverProfile);
            double level = SEA + heightAboveSea * smooth(backwater, backwater + 19, heightAboveSea);
            if (drain < 0) {
                waterLevels[current] = level;
                continue;
            }
            double horizontal = Math.hypot(x[current] - x[drain], z[current] - z[drain]) * scale;
            double highland = smooth(SEA + 16, SEA + 138, level);
            double broad = smooth(22, 100, width(flow[current], level) * scale);
            double maximumGrade = lerp(0.20, 0.79, highland) * lerp(1, 0.55, broad);
            waterLevels[current] = clamp(level, waterLevels[drain], waterLevels[drain] + horizontal * maximumGrade);
        }
        double sinuosity = clamp(settings.natural().riverSinuosity(), 0, 3);
        shapeCenterline(x, z, waterLevels, flow, downstream, mainInlet, sourceFlow, plan, sinuosity,
            (int) clamp(settings.option(HYDRO_SMOOTH_PASSES), 0, 8));

        Direction[] tangents = new Direction[cells];
        for (int k = 0; k < visited; k++) {
            int current = order[k];
            if (mainInlet[current] >= 0 || downstream[current] >= 0 && active(current, flow, sourceFlow, plan)) {
                tangents[current] = tangent(x, z, mainInlet[current], current, downstream[current]);
            }
        }

        double[] distanceFromMouth = maxLength == 0 && plan == null ? null : new double[cells];
        for (int k = 0; k < visited; k++) {
            int current = order[k];
            int drain = downstream[current];
            if (drain < 0 || !active(current, flow, sourceFlow, plan) ||
                plan != null && !plan.mouths()[plan.outlets()[current]] ||
                downstream[drain] >= 0 && segments[drain] == null) continue;
            if (maxLength > 0 && distanceFromMouth[drain] >= maxLength) continue;
            RiverReach receiving = segments[drain];
            double outlet = receiving == null ? SEA : receiving.water(0);
            double outletBed = receiving == null ? Math.min(SEA - 2, raw[drain]) : receiving.bed(0);
            boolean trunk = plan != null && plan.promoted()[current];
            double width = width(flow[current], waterLevels[current]);
            boolean mainStem = mainInlet[drain] == current;
            if (!mainStem) width = Math.min(width, width(flow[drain], waterLevels[drain]) * 0.63);
            double destinationWidth = receiving == null ? width(flow[drain], SEA) : receiving.width(0);
            if (!mainStem) destinationWidth = Math.min(width * 1.15, destinationWidth);
            Direction chord = Direction.between(x[current], z[current], x[drain], z[drain]);
            Direction exit = tangents[current].forReach(chord, false);
            Direction entry = tangents[drain].forReach(chord, !mainStem);
            long reachSeed = hash(island.seed + 520, current, drain);
            double depth = channelCut(flow[current]);
            double ceiling = trunk ? plan.ceilings()[current] : Double.POSITIVE_INFINITY;
            boolean spring = mainInlet[current] < 0;
            RiverReach reach = new RiverReach(x[current], z[current], x[drain], z[drain],
                exit.x * exit.length, exit.z * exit.length, entry.x * entry.length, entry.z * entry.length,
                width, destinationWidth, spring, island, settings, scale, flow[current], reachSeed, outlet, outletBed, depth, sinuosity, ceiling);
            if (!reach.routed()) {
                // A chord bypasses an unsupported bend. Persist neither candidate when both surveys fail.
                double dx = chord.x * chord.length;
                double dz = chord.z * chord.length;
                reach = new RiverReach(x[current], z[current], x[drain], z[drain], dx, dz, dx, dz,
                    width, destinationWidth, spring, island, settings, scale, flow[current], reachSeed, outlet, outletBed, depth, 0, ceiling);
            }
            if (!reach.routed() && trunk) {
                // In a low saddle, favor a narrower crossing with the same downstream outlet.
                double narrow = Math.min(width, 10 / scale);
                double dx = chord.x * chord.length;
                double dz = chord.z * chord.length;
                reach = new RiverReach(x[current], z[current], x[drain], z[drain], dx, dz, dx, dz,
                    narrow, Math.min(destinationWidth, narrow * 1.35), spring, island, settings, scale, flow[current],
                    reachSeed, outlet, outletBed, depth, 0, ceiling);
            }
            if (!reach.routed()) continue;
            if (distanceFromMouth != null) {
                double available = maxLength == 0 ? Double.POSITIVE_INFINITY : maxLength - distanceFromMouth[drain];
                double length = reach.limitLength(available, scale);
                distanceFromMouth[current] = distanceFromMouth[drain] + length;
                if (reach.start() > 0) distanceFromMouth[current] = maxLength;
            }
            segments[current] = reach;
        }
        if (plan != null) keepLongBasins(segments, plan.outlets(), distanceFromMouth, minLength);
        indexedSegments = Arrays.stream(segments).filter(segment -> segment != null).toArray(RiverReach[]::new);
        index = indexedSegments.length == 0 ? null : index(0, indexedSegments.length, true);
        checkWaterfallClearance();
        lakes = lakeSurvey.index(island, RiverNetwork.solve(island, settings, segments, downstream, lakeSurvey));
        for (int i = 0; i < segments.length; i++) {
            if (segments[i] != null && downstream[i] >= 0 && downstream[downstream[i]] < 0) {
                segments[i].delta = RiverDelta.survey(island, segments[i], scale);
            }
        }
        oxbows = RiverOxbow.survey(island, indexedSegments, this, scale, outer);
        List<SourcePoint> buried = new ArrayList<>();
        for (RiverReach reach : indexedSegments) {
            if (!reach.isHeadwater()) continue;
            double t0 = reach.start();
            double hx = reach.x(t0);
            double hz = reach.z(t0);
            double waterY = reach.water(t0);
            double worldX = island.originX + hx;
            double worldZ = island.originZ + hz;
            double rawH = island.height(worldX, worldZ);
            boolean insideLake = false;
            for (var basin : lakes.basins()) {
                if (basin.sample(worldX, worldZ, rawH).interior()) {
                    insideLake = true;
                    break;
                }
            }
            if (insideLake) continue;
            double overburden = rawH - waterY;
            if (reach.tunnel(t0) > 0.20 || overburden > 36) {
                double dx = reach.directionX(t0);
                double dz = reach.directionZ(t0);
                double len = Math.max(1e-6, Math.hypot(dx, dz));
                buried.add(new SourcePoint(hx, hz, (int) Math.floor(waterY + 1e-8), dx / len, dz / len));
            }
        }
        undergroundSources = List.copyOf(buried);
        if (hydroEnabled) {
            var chuteSurvey = RiverChute.survey(island, indexedSegments, this, scale, oxbows);
            chutes = chuteSurvey.chutes();
            chuteBuckets = buildChuteBuckets(chutes);
            chuteStats = chuteSurvey.stats();
            hydroFields = buildHydroFields(spacing, gridX, gridZ, raw, downstream, order, visited,
                segments, basePrecip, flow, settings, orographicMoisture);
            OreProspecting.RockMix[] rockMixGrid = OreProspecting.propagate(
                island, settings, scale, gridX, gridZ, raw, flow, downstream, order, visited, segments);
            reachRockMix = mapReachRockMix(segments, rockMixGrid);
            confluences = buildConfluences(segments, downstream, mainInlet, flow, rockMixGrid);
        } else {
            chutes = List.of();
            chuteBuckets = null;
            chuteStats = RiverChute.SurveyStats.EMPTY;
            hydroFields = null;
            reachRockMix = null;
            confluences = List.of();
        }
    }

    private void extendMainStem(double[] x, double[] z, double[] raw, double[] floor, int[] order, int visited,
                                int[] downstream, double minimum) {
        double[] distances = new double[cells];
        int tip = -1;
        for (int k = 0; k < visited; k++) {
            int current = order[k];
            int next = downstream[current];
            if (next < 0) continue;
            distances[current] = distances[next] + Math.hypot(x[current] - x[next], z[current] - z[next]) * scale;
            if (tip < 0 || distances[current] > distances[tip]) tip = current;
        }
        if (tip < 0 || distances[tip] >= minimum * 1.04) return;

        boolean[] used = new boolean[cells];
        for (int current = tip; current >= 0; current = downstream[current]) used[current] = true;
        int[] extension = new int[cells];
        int[] longest = new int[cells];
        int longestCount = 0;
        double longestLength = distances[tip];
        // Centerline relaxation shortens the grid route in tight meanders.
        double target = minimum * 1.30;
        // Continue the surveyed outlet upstream across unoccupied land. Reward lateral
        // turns and low saddles so a short watershed can still have a long trunk.
        for (int attempt = 0; attempt < 18 && longestLength < target; attempt++) {
            int current = tip;
            int count = 0;
            double length = distances[tip];
            long course = mix(island.seed + 819 + attempt);
            while (length < target) {
                int next = nextCourseNode(current, x, z, raw, floor, used, course, attempt);
                if (next < 0) break;
                used[next] = true;
                extension[count++] = next;
                length += Math.hypot(x[current] - x[next], z[current] - z[next]) * scale;
                current = next;
            }
            if (length > longestLength) {
                longestLength = length;
                longestCount = count;
                System.arraycopy(extension, 0, longest, 0, count);
            }
            for (int i = 0; i < count; i++) used[extension[i]] = false;
        }
        if (longestCount == 0) return;
        for (int i = 0; i < longestCount; i++) {
            downstream[longest[i]] = tip;
            tip = longest[i];
        }

        reorderDrainage(raw, floor, order, visited, downstream);
    }

    private int nextCourseNode(int tip, double[] x, double[] z, double[] raw, double[] floor, boolean[] used,
                               long course, int attempt) {
        int best = -1;
        double bestScore = Double.NEGATIVE_INFINITY;
        int col = tip % side;
        int row = tip / side;
        for (int j = Math.max(0, row - 1); j <= Math.min(side - 1, row + 1); j++) {
            for (int i = Math.max(0, col - 1); i <= Math.min(side - 1, col + 1); i++) {
                int next = index(i, j);
                if (used[next] || raw[next] <= SEA + 0.75 || !Double.isFinite(floor[next])) continue;
                double score = Math.hypot(x[tip] - x[next], z[tip] - z[next]) * (attempt % 2 == 0 ? 0.72 : 0.22)
                    - Math.max(0, raw[next] - raw[tip]) * (attempt % 3 == 0 ? 1.65 : 0.48)
                    + (35 + 13 * attempt) * signed(hash(course, tip, next));
                if (score > bestScore) {
                    bestScore = score;
                    best = next;
                }
            }
        }
        return best;
    }

    private void reorderDrainage(double[] raw, double[] floor, int[] order, int visited, int[] downstream) {
        // Reorder the graph from the outlets after making new upstream links.
        int[] first = new int[cells];
        int[] siblings = new int[cells];
        Arrays.fill(first, -1);
        int roots = 0;
        for (int k = 0; k < visited; k++) {
            int current = order[k];
            int parent = downstream[current];
            if (parent < 0) {
                order[roots++] = current;
            } else {
                siblings[current] = first[parent];
                first[parent] = current;
            }
        }
        for (int k = 0; k < roots; k++) {
            int parent = order[k];
            for (int current = first[parent]; current >= 0; current = siblings[current]) {
                order[roots++] = current;
                floor[current] = Math.max(raw[current], floor[parent] + 0.04);
            }
        }
    }

    private static boolean active(int i, double[] flow, double sourceFlow, TrunkPlan plan) {
        return flow[i] >= sourceFlow || plan != null && plan.promoted()[i];
    }

    private static boolean preferredInlet(int candidate, int previous, double[] flow, TrunkPlan plan) {
        if (previous < 0) return true;
        if (plan != null && plan.promoted()[candidate] != plan.promoted()[previous]) return plan.promoted()[candidate];
        return flow[candidate] > flow[previous];
    }

    private TrunkPlan planTrunks(double[] x, double[] z, double[] raw, int[] order, int visited,
                                 int[] downstream, double wanted) {
        int[] outlets = new int[cells];
        int[] sources = new int[cells];
        Arrays.fill(sources, -1);
        double[] distance = new double[cells];
        double[] ceilings = new double[cells];
        Arrays.fill(ceilings, Double.POSITIVE_INFINITY);
        double longest = 0;
        for (int k = 0; k < visited; k++) {
            int node = order[k];
            int parent = downstream[node];
            if (parent < 0) {
                outlets[node] = node;
                continue;
            }
            int mouth = outlets[parent];
            outlets[node] = mouth;
            distance[node] = distance[parent] + Math.hypot(x[node] - x[parent], z[node] - z[parent]) * scale;
            if (sources[mouth] < 0 || distance[node] > distance[sources[mouth]]) sources[mouth] = node;
            longest = Math.max(longest, distance[node]);
        }
        // Curvature and the terrain survey can change the final length.
        double threshold = Math.min(wanted * 0.86, longest * 0.88);
        boolean[] promoted = new boolean[cells];
        boolean[] mouths = new boolean[cells];
        for (int mouth = 0; mouth < cells; mouth++) {
            int node = sources[mouth];
            if (node < 0 || distance[node] < threshold) continue;
            mouths[mouth] = true;
            double lowGround = Double.POSITIVE_INFINITY;
            while (downstream[node] >= 0) {
                promoted[node] = true;
                int parent = downstream[node];
                // An upstream saddle constrains the water surface downstream of it.
                lowGround = Math.max(SEA, Math.min(lowGround, raw[node] - 4.5));
                ceilings[parent] = lowGround;
                node = parent;
            }
        }
        return new TrunkPlan(outlets, mouths, promoted, ceilings);
    }

    private static void keepLongBasins(RiverReach[] segments, int[] outlets, double[] distance, double wanted) {
        double[] longest = new double[segments.length];
        int bestMouth = -1;
        for (int i = 0; i < segments.length; i++) {
            if (segments[i] == null) continue;
            int mouth = outlets[i];
            longest[mouth] = Math.max(longest[mouth], distance[i]);
            if (bestMouth < 0 || longest[mouth] > longest[bestMouth]) bestMouth = mouth;
        }
        if (bestMouth < 0) return;
        for (int i = 0; i < segments.length; i++) {
            if (segments[i] == null) continue;
            int mouth = outlets[i];
            if (mouth != bestMouth && longest[mouth] + 0.001 < wanted) segments[i] = null;
        }
    }

    private record TrunkPlan(int[] outlets, boolean[] mouths, boolean[] promoted, double[] ceilings) {
    }

    private void checkWaterfallClearance() {
        List<RiverReach> obstructed = new ArrayList<>();
        Match match = new Match();
        for (RiverReach reach : indexedSegments) {
            double lip = reach.waterfallSite();
            if (lip < 0) {
                continue;
            }
            match.reset();
            find(index, match, reach.x(lip), reach.z(lip));
            if (match.reach != reach || match.competitor > match.score * 0.55) {
                obstructed.add(reach);
            }
        }
        // A stepped bed in an overlapping reach spreads its head into a separate water body.
        // Keep the continuous surveyed grade at these confluences.
        obstructed.forEach(RiverReach::convertToRapids);
    }

    private void shapeCenterline(double[] x, double[] z, double[] water, double[] flow, int[] downstream,
                                 int[] mainInlet, double sourceFlow, TrunkPlan plan, double sinuosity, int passes) {
        // Relax the surveyed path before building shared tangents. Water elevations and outlets cannot move.
        double[] adjustedX = x.clone();
        double[] adjustedZ = z.clone();
        for (int pass = 0; pass < passes; pass++) {
            for (int i = 0; i < cells; i++) {
                int previous = mainInlet[i];
                int next = downstream[i];
                if (previous < 0 || next < 0 || downstream[next] < 0 || !active(i, flow, sourceFlow, plan)) {
                    continue;
                }
                adjustedX[i] = lerp(x[i], (x[previous] + x[next]) * 0.5, 0.23);
                adjustedZ[i] = lerp(z[i], (z[previous] + z[next]) * 0.5, 0.23);
            }
            System.arraycopy(adjustedX, 0, x, 0, cells);
            System.arraycopy(adjustedZ, 0, z, 0, cells);
        }

        for (int i = 0; i < cells; i++) {
            int previous = mainInlet[i];
            int next = downstream[i];
            if (previous < 0 || next < 0 || downstream[next] < 0 || !active(i, flow, sourceFlow, plan)) {
                continue;
            }
            Direction direction = Direction.between(x[previous], z[previous], x[next], z[next]);
            double grade = (water[previous] - water[next]) / Math.max(18, direction.length * scale);
            double flat = 1 - smooth(0.018, 0.31, grade);
            double channelWidth = width(flow[i], water[i]);
            double wavelength = 475 + 185 * unit(mix(island.seed + 516));
            double resistance = island.resistance(island.originX + x[i], (int) water[i] - 3, island.originZ + z[i], scale);
            double amplitude = Math.min(94, sinuosity * lerp(7, Math.min(70, 27 + 0.61 * channelWidth), flat)
                * lerp(1, 0.50, resistance));
            double lateral = amplitude * (1.3 * noise(island.seed + 510, x[i], z[i], wavelength)
                + 0.4 * noise(island.seed + 512, x[i], z[i], wavelength * 0.51));
            double coastal = lerp(0.60, 1, smooth(SEA, SEA + 5, water[i]));
            adjustedX[i] = x[i] - direction.z * lateral * coastal;
            adjustedZ[i] = z[i] + direction.x * lateral * coastal;
        }
        System.arraycopy(adjustedX, 0, x, 0, cells);
        System.arraycopy(adjustedZ, 0, z, 0, cells);
    }

    private static Direction tangent(double[] x, double[] z, int previous, int current, int next) {
        if (previous < 0) {
            return Direction.between(x[current], z[current], x[next], z[next]);
        }
        Direction incoming = Direction.between(x[previous], z[previous], x[current], z[current]);
        if (next < 0) {
            return incoming;
        }
        Direction outgoing = Direction.between(x[current], z[current], x[next], z[next]);
        Direction direction = Direction.between(0, 0, incoming.x + outgoing.x, incoming.z + outgoing.z);
        return new Direction(direction.x, direction.z, Math.min(incoming.length, outgoing.length) * 0.88);
    }

    Channel channel(double worldX, double worldZ) {
        return channel(worldX, worldZ, Double.NaN);
    }

    Channel channel(double worldX, double worldZ, double surface) {
        if (index == null) {
            return NO_CHANNEL;
        }
        double x = worldX - island.originX;
        double z = worldZ - island.originZ;
        Match match = MATCH.get();
        match.reset();
        match.surface = surface;
        find(index, match, x, z);
        if (match.reach == null) {
            if (!Double.isNaN(surface) && chuteBuckets != null) {
                RiverChute[] bucket = chuteBucketAt(worldX, worldZ);
                if (bucket != null) {
                    double[] waterOut = TERRACE_WATER.get();
                    double terraced = shapeTerraces(bucket, worldX, worldZ, surface, surface, Double.NaN, 1.0, waterOut);
                    if (!Double.isNaN(terraced) && terraced < surface) {
                        return new Channel(0, OUTER_BANK, waterOut[0], 0, 0, 0, 0, 0, 0, surface - terraced, false, false);
                    }
                }
            }
            return NO_CHANNEL;
        }
        double carve = (!Double.isNaN(surface) && surface - match.water >= 48.0) ? 0.0 : match.carve;
        if (!Double.isNaN(surface) && !match.wet && match.caveCeiling <= 0 && match.distance > 1.05
                && surface - match.water < 48.0 && chuteBuckets != null) {
            RiverChute[] bucket = chuteBucketAt(worldX, worldZ);
            if (bucket != null) {
                double bankFade = smoother(1.05, 1.20, match.distance);
                double shaped = surface - carve;
                double terraced = shapeTerraces(bucket, worldX, worldZ, surface, shaped, match.water, bankFade, null);
                if (!Double.isNaN(terraced) && terraced >= match.water + 1.5) {
                    carve = Math.max(0.0, surface - terraced);
                }
            }
        }
        return new Channel(match.influence, match.distance, match.water, match.bedOffset, match.drop,
            match.directionX, match.directionZ, match.caveCeiling, match.caveDepth,
            carve, match.passageCore, match.wet);
    }

    private static double shapeTerraces(RiverChute[] bucket, double worldX, double worldZ, double rawSurface, double shaped,
                                        double channelWater, double bankFade, double[] waterOut) {
        for (int i = 0; i < bucket.length; i++) {
            RiverChute chute = bucket[i];
            if (!chute.containsBounds(worldX, worldZ)) continue;
            double terraced = chute.shapeChannelColumn(worldX, worldZ, rawSurface, shaped, channelWater, bankFade, waterOut);
            if (!Double.isNaN(terraced)) {
                return terraced;
            }
        }
        return Double.NaN;
    }

    LakeBasins.LakeIndex lakes() {
        return lakes;
    }

    List<SourcePoint> undergroundSources() {
        return undergroundSources;
    }

    record SourcePoint(double x, double z, int waterY, double dirX, double dirZ) {
    }

    private Node index(int start, int end, boolean sortX) {
        double minX = Double.POSITIVE_INFINITY;
        double maxX = Double.NEGATIVE_INFINITY;
        double minZ = Double.POSITIVE_INFINITY;
        double maxZ = Double.NEGATIVE_INFINITY;
        double width = 0;
        for (int i = start; i < end; i++) {
            RiverReach segment = indexedSegments[i];
            minX = Math.min(minX, segment.minX);
            maxX = Math.max(maxX, segment.maxX);
            minZ = Math.min(minZ, segment.minZ);
            maxZ = Math.max(maxZ, segment.maxZ);
            width = Math.max(width, Math.max(segment.startWidth, segment.endWidth));
        }
        Node left = null;
        Node right = null;
        if (end - start > 10) {
            Arrays.sort(indexedSegments, start, end, Comparator.comparingDouble(segment -> sortX ? segment.x : segment.z));
            int middle = (start + end) / 2;
            left = index(start, middle, !sortX);
            right = index(middle, end, !sortX);
        }
        double bound = Math.max(width * WIDTH_MARGIN, MIN_WATER_BLEND / scale);
        return new Node(start, end, minX, maxX, minZ, maxZ, 1 / (bound * bound), left, right);
    }

    /**
     * The channel solver hides bank influence over buried runs. Its resulting 0/1
     * transition is unsuitable for a height mask, so taper against the actual course,
     * independently of water ownership, tunnel mode and the currently winning reach.
     * Read-only: never touches Match or the routing/path generation code.
     */
    double scenicClearance(double worldX, double worldZ) {
        if (index == null) return 1;
        double margin = 72 / scale;
        double gap = scenicGap(index, worldX - island.originX, worldZ - island.originZ, margin);
        return smoother(0, margin, gap);
    }

    private double scenicGap(Node node, double x, double z, double best) {
        // Existing bounds use max(1.32 * width, 108 / scale); twice that radius
        // always contains the widest 1.15 * width tunnel plus our 72-block margin.
        if (node.distanceSquared(x, z) >= 4) return best;
        if (node.left != null) {
            best = scenicGap(node.left, x, z, best);
            return best <= 0 ? 0 : scenicGap(node.right, x, z, best);
        }
        for (int i = node.start; i < node.end; i++) {
            RiverReach reach = indexedSegments[i];
            if (reach.lowerBound(x, z) >= 4) continue;
            double t = reach.project(x, z);
            double dx = x - reach.x(t), dz = z - reach.z(t);
            double gap = Math.sqrt(dx * dx + dz * dz) - 1.32 * Math.max(reach.startWidth, reach.endWidth);
            if (gap <= 0) return 0;
            best = Math.min(best, gap);
        }
        return best;
    }

    private void find(Node node, Match match, double x, double z) {
        if (node.distanceSquared(x, z) >= searchLimit) {
            return;
        }
        if (node.left != null) {
            find(node.left, match, x, z);
            find(node.right, match, x, z);
            return;
        }
        for (int i = node.start; i < node.end; i++) {
            RiverReach segment = indexedSegments[i];
            if (segment.lowerBound(x, z) < searchLimit) {
                accumulate(segment, match, x, z);
            }
        }
    }

    private void accumulate(RiverReach segment, Match match, double x, double z) {
        double t = segment.project(x, z);
        double height = segment.water(t);
        double width = segment.width(t);
        if (segment.delta != null && height >= SEA && height < SEA + 1 && segment.tunnel(t) < 0.01) {
            width *= segment.delta.flare(x, z);
        }
        double offsetX = x - segment.x(t);
        double offsetZ = z - segment.z(t);
        double separation = Math.hypot(offsetX, offsetZ);
        double radius = separation / width;
        double bankRun = Math.max(width * (outer - 1),
            (Double.isNaN(match.surface) ? 32 : lerp(32, 112, smoother(28, 230, match.surface - height))) / scale);
        if (separation >= width * 1.35 + bankRun) return;

        if (!match.hasGrain) {
            match.bankGrain = 0.68 * simplex(island.seed + 581, x, z, 104)
                + 0.32 * simplex(island.seed + 583, x, z, 37);
            match.bedGrain = simplex(island.seed + 587, x, z, 62);
            if (!Double.isNaN(match.surface) && terraces > 0) {
                match.bench = 0.48 + 0.52 * (1 - smooth(0.22, 0.82, Math.abs(simplex(island.seed + 590, x, z, 238))));
            }
            match.hasGrain = true;
        }

        double dx = segment.directionX(t);
        double dz = segment.directionZ(t);
        double bank = Math.signum(dx * offsetZ - dz * offsetX);
        double bend = bank * segment.bankBend(t, width, dx, dz) * asymmetry;
        double distance = radius / (1 + match.bankGrain * 0.07 + bend * 0.29);
        double bankDistance = distance * width;
        double influence = 1 - smoother(CORE_BANK * width, width + bankRun, bankDistance);
        if (influence <= 0) return;
        double inside = 1 - smooth(0, width + bankRun, bankDistance);
        double flow = Math.log1p(segment.flow);
        double score = inside * inside * (1 + flow * 0.07);
        double centerDepth = Math.max(0, height - segment.bed(t));
        double shelf = lerp(0.13, 0.48, wideRiverProfile) - bend * 0.18;
        double deepWater = 1 - smooth(shelf, 0.97, distance);
        double pool = segment.plunge(t) * 5.2 * smooth(0.12, 0.40, distance) * (1 - smooth(0.51, 0.88, distance));
        double waterLine = smooth(0.84, 1.03, distance);
        double bedOffset = lerp(-0.88 - Math.max(0, centerDepth - 0.88) * deepWater - pool,
            1.3 + match.bankGrain * 0.58, waterLine);
        if (distance < 0.20) bedOffset = Math.min(bedOffset, -centerDepth);

        double localOverburden = Double.isNaN(match.surface) ? 0 : Math.max(0, match.surface - height);
        // Hard mountain protection: if terrain rises > 50 blocks above the river, force cave-river mode
        // instead of slicing an open canyon through the mountainside.
        // Ramp forcedTunnel over 36..48 so tunnel is active before open carving fades (zero stone-plug dead zone).
        double forcedTunnel = Double.isNaN(match.surface) ? 0 : smoother(36, 48, localOverburden);
        double tunnel = Math.max(segment.tunnel(t), forcedTunnel);
        double pocket = cavePockets * smooth(0.12, 0.74, match.bankGrain);
        double effectiveCaveWidth = Math.max(caveWidth, Math.min(48, width * scale * 1.18));
        double tunnelRadius = lerp(width, Math.min(width * 1.15, effectiveCaveWidth * (0.52 + 0.24 * pocket) / scale),
            smooth(0.20, 0.70, tunnel));
        double cross = separation / Math.max(0.001, tunnelRadius);
        double coreRadius = Math.min(tunnelRadius * 0.78, Math.max(width * 0.42, 4.0 / scale));
        boolean core = separation < coreRadius && (centerDepth >= 0.85 || tunnel > 0);
        double bore = tunnel > 0 && cross < 1 ? Math.sqrt(1 - cross * cross) : 0;
        double ceilingWave = simplex(island.seed + 719, x, z, 11.0) * 1.85
            + simplex(island.seed + 723, x, z, 4.5) * 0.85;
        double vault = bore * (Math.max(caveCeiling, 11) * (0.72 + 0.28 * tunnel) * (1 + pocket * 0.55)
            + 2.2 * match.bedGrain + ceilingWave);
        if (!Double.isNaN(match.surface) && bore > 0) {
            // Continuously cap vault height below terrain overburden without any sharp step at a fixed threshold.
            double minRoof = 4.0 + 2.0 * smooth(10, 28, localOverburden);
            double softCap = Math.max(2.5, localOverburden - minRoof);
            if (vault > softCap) {
                double capBlend = smooth(7, 16, localOverburden);
                vault = lerp(vault, softCap, capBlend);
            }
        }
        if (core && bore > 0) {
            double coreMin = 5.0 * smooth(6, 13, localOverburden);
            vault = Math.max(coreMin, vault);
        }
        if (tunnel > 0.35 && vault < 1) influence *= 1 - smooth(0.35, 0.74, tunnel);


        boolean covers = segment.coversStation(t, x, z);
        if (segment.delta != null && covers && tunnel == 0 && height >= SEA && height < SEA + 1
                && bedOffset < 0) {
            double raised = segment.delta.deposit(x, z, bedOffset, distance);
            bedOffset = lerp(raised, bedOffset, smoother(0.92, 1.04, distance));
            if (bedOffset >= 0) core = false;
        }
        if (!Double.isNaN(match.surface)) {
            double floodplain = smooth(0.94, 1.17, distance) * influence;
            double valley = floodplain * incision * (1 - 0.36 * bend) * lerp(0.44, 1, influence) * (1 + terraces * match.bench);
            double surface = match.surface;
            double localGrade = Math.max(0, surface - height);
            double splice = smoother(width, width + bankRun, bankDistance);
            // Fade open carving strictly via tunnel (0.22..0.72) so the cave vault is always active
            // before open cutting stops, and overburden >= 48 (strictly <= 50) guarantees open == 0.
            double open = 1 - smooth(0.22, 0.72, tunnel);
            double effBedOffset = bedOffset;
            if (!covers) {
                // Past a reach's start/end cap (where wet=false), never carve below water level and fade out quickly
                // so a downstream reach cannot undercut an upstream waterfall lip or create a hanging water wall.
                double dirLen = Math.max(1e-8, Math.hypot(dx, dz));
                double past = Math.abs(offsetX * dx + offsetZ * dz) / dirLen;
                open *= 1 - smoother(0, Math.max(3.0 / scale, width * 0.40), past);
                effBedOffset = Math.max(1.25, bedOffset);
            }
            double bankOffset = effBedOffset + Math.max(0, bankDistance - width) * scale * 0.24;
            double shoulder = Math.max(height + 1.15, surface - valley / (1 + localGrade / 140));
            double target = lerp(height + bankOffset, shoulder, splice);
            // Low alluvial benches on the dry banks of large meanders. Fade before
            // junctions, the coast and the transition to steep or buried valleys.
            if (covers && tunnel == 0 && distance > 1 && segment.delta == null && segment.flow >= 45
                    && height > SEA + 1 && height < 140 && localGrade < 16 && segment.waterfallSite() < 0) {
                double lateral = (distance - 1) / (outer - 1);
                double broad = smoother(0, 0.18, lateral) * (1 - smoother(0.35, 0.90, lateral));
                double gentle = (1 - smoother(8, 16, localGrade)) * smoother(SEA + 1, SEA + 6, height)
                    * (1 - smoother(110, 140, height)) * smoother(45, 130, segment.flow);
                double grade = Math.abs(segment.water(Math.min(1, t + 0.05)) - segment.water(Math.max(segment.start(), t - 0.05)))
                    / Math.max(1, 0.10 * Math.hypot(dx, dz) * scale);
                double strength = broad * gentle * (1 - smoother(0.008, 0.018, grade)) * smoother(1.15, 1.65, outer)
                    * smoother(0.03, 0.20, Math.abs(bend)) * smoother(16, 45, width * scale);
                double bench = height + 1.6 + 0.55 * match.bankGrain;
                target = lerp(target, Math.min(target, bench), strength);
            }
            match.carve = Math.max(match.carve, (surface - target) * open);
        }

        // Among wetted reaches, only geometric proximity chooses the centerline.
        // Dry banks may shape the valley but cannot replace the water of another reach.
        boolean wet = ((bedOffset < 0 && tunnel < 0.55) || core || (bore > 0 && bedOffset < 0)) && covers;
        double priority = wet ? 2 + 1 / (1 + separation) : Math.min(1.9, score);
        match.competitor = Math.max(match.competitor, Math.min(match.score, priority));
        if (priority < match.score || priority == match.score && height >= match.water) return;
        match.score = priority;
        match.wet = wet;
        match.reach = segment;
        match.water = height;
        match.influence = influence;
        match.distance = distance;
        match.bedOffset = bedOffset;

        match.drop = (int) Math.floor(segment.curtainDrop(t, distance));
        double length = Math.max(1e-8, Math.hypot(dx, dz));
        match.directionX = dx / length;
        match.directionZ = dz / length;

        match.caveCeiling = vault;
        match.caveDepth = core ? centerDepth : Math.max(0, -match.bedOffset) * bore;
        match.passageCore = core;
    }

    private int index(int i, int j) {
        return i + j * side;
    }

    private double width(double flow, double waterHeight) {
        double demand = Math.min(1, Math.sqrt(flow / 510));
        double typical = lerp(minimumWidth, maximumWidth, meanWidth);
        double width = demand < 0.43
            ? lerp(minimumWidth, typical, demand / 0.43) : lerp(typical, maximumWidth, (demand - 0.43) / 0.57);
        double floodplain = 1 - smooth(SEA + 16, SEA + 176, waterHeight);
        double cap = lerp(Math.min(maximumWidth, 31 / scale), maximumWidth, floodplain);
        return Math.max(Math.ulp(1.0), Math.min(cap, width));
    }

    private double channelCut(double flow) {
        double demand = Math.min(1, Math.sqrt(flow / 570));
        double typical = lerp(minimumDepth, maximumDepth, meanDepth);
        return demand < 0.45 ? lerp(minimumDepth, typical, demand / 0.45)
            : lerp(typical, maximumDepth, (demand - 0.45) / 0.55);
    }

    record Channel(double influence, double distance, double water, double bedOffset, int waterfallDrop,
                   double waterfallX, double waterfallZ, double caveCeiling, double caveDepth, double carve,
                   boolean passageCore, boolean wet) {
    }

    private record Node(int start, int end, double minX, double maxX, double minZ, double maxZ,
                        double invWidthSquared, Node left, Node right) {
        double distanceSquared(double x, double z) {
            double dx = Math.max(0, Math.max(minX - x, x - maxX));
            double dz = Math.max(0, Math.max(minZ - z, z - maxZ));
            return (dx * dx + dz * dz) * invWidthSquared;
        }
    }

    private static final class Match {
        private RiverReach reach;
        private double score;
        private double competitor;
        private double surface;
        private double carve;
        private double influence;
        private double distance;
        private double water;
        private boolean wet;
        private double bedOffset;
        private int drop;
        private double directionX;
        private double directionZ;
        private double bankGrain;
        private double bench;
        private double bedGrain;
        private double caveCeiling;
        private double caveDepth;
        private boolean passageCore;
        private boolean hasGrain;

        private void reset() {
            reach = null;
            score = 0;
            competitor = 0;
            surface = Double.NaN;
            carve = 0;
            wet = false;
            bench = 0;
            hasGrain = false;
        }
    }

    private record Direction(double x, double z, double length) {
        static Direction between(double fromX, double fromZ, double toX, double toZ) {
            double dx = toX - fromX;
            double dz = toZ - fromZ;
            double length = Math.max(Math.ulp(1.0), Math.hypot(dx, dz));
            return new Direction(dx / length, dz / length, length);
        }

        Direction forReach(Direction chord, boolean tributary) {
            double alignment = x * chord.x + z * chord.z;
            double weight = tributary ? lerp(0.61, 1, smooth(-0.26, 0.75, alignment)) : 1;
            Direction blended = between(0, 0, lerp(chord.x, x, weight), lerp(chord.z, z, weight));
            double tributaryHandle = tributary ? lerp(0.41, 1, smooth(-0.48, 0.7, alignment)) : 1;
            return new Direction(blended.x, blended.z, Math.min(chord.length, length) * tributaryHandle);
        }
    }

    HydroFields hydroFields() {
        return hydroFields;
    }

    /**
     * Upstream rock composition carried by the nearest routed {@link RiverReach} at island-world
     * coordinates {@code (islandX, islandZ)}. Returns {@link OreProspecting.RockMix#NONE} when
     * Water &amp; Wind Traces is disabled or outside any routed river corridor.
     */
    OreProspecting.RockMix upstreamRockMixAt(double islandX, double islandZ) {
        if (reachRockMix == null || index == null) {
            return OreProspecting.RockMix.NONE;
        }
        double x = islandX - island.originX;
        double z = islandZ - island.originZ;
        RockMixProbe probe = ROCK_MIX_PROBE.get();
        probe.reset();
        findRockMix(index, x, z, probe);
        return probe.bestIndex >= 0 ? reachRockMix[probe.bestIndex] : OreProspecting.RockMix.NONE;
    }

    /** Package-private confluence survey for deterministic upstream-prospecting verification. */
    List<ConfluenceInfo> surveyConfluences() {
        return confluences;
    }

    private OreProspecting.RockMix[] mapReachRockMix(RiverReach[] segments, OreProspecting.RockMix[] rockMixGrid) {
        if (indexedSegments.length == 0) {
            return new OreProspecting.RockMix[0];
        }
        IdentityHashMap<RiverReach, Integer> cellByReach = new IdentityHashMap<>(indexedSegments.length * 2);
        for (int c = 0; c < segments.length; c++) {
            if (segments[c] != null) {
                cellByReach.put(segments[c], c);
            }
        }
        OreProspecting.RockMix[] mapped = new OreProspecting.RockMix[indexedSegments.length];
        for (int i = 0; i < indexedSegments.length; i++) {
            Integer cellIdx = cellByReach.get(indexedSegments[i]);
            mapped[i] = cellIdx != null ? rockMixGrid[cellIdx] : OreProspecting.RockMix.NONE;
        }
        return mapped;
    }

    private List<ConfluenceInfo> buildConfluences(RiverReach[] segments, int[] downstream, int[] mainInlet,
                                                  double[] flow, OreProspecting.RockMix[] rockMixGrid) {
        int[] bestA = new int[cells];
        int[] bestB = new int[cells];
        Arrays.fill(bestA, -1);
        Arrays.fill(bestB, -1);
        for (int c = 0; c < cells; c++) {
            if (segments[c] == null) continue;
            int j = downstream[c];
            if (j < 0 || segments[j] == null) continue;
            if (bestA[j] < 0 || flow[c] > flow[bestA[j]]) {
                bestB[j] = bestA[j];
                bestA[j] = c;
            } else if (bestB[j] < 0 || flow[c] > flow[bestB[j]]) {
                bestB[j] = c;
            }
        }
        List<ConfluenceInfo> found = new ArrayList<>();
        for (int j = 0; j < cells; j++) {
            int a = bestA[j];
            int b = bestB[j];
            if (a < 0 || b < 0) continue;
            RiverReach reachA = segments[a];
            RiverReach reachB = segments[b];
            RiverReach reachMerged = segments[j];
            RiverReach upstreamA = mainInlet[a] >= 0 ? segments[mainInlet[a]] : null;
            RiverReach upstreamB = mainInlet[b] >= 0 ? segments[mainInlet[b]] : null;
            double tJ = reachMerged.start();
            double tA = lerp(reachA.start(), 1.0, 0.72);
            double tB = lerp(reachB.start(), 1.0, 0.72);
            double tM = lerp(reachMerged.start(), 1.0, 0.28);
            found.add(new ConfluenceInfo(
                j, a, b,
                toWorldBlockX(reachMerged.x(tJ)), toWorldBlockZ(reachMerged.z(tJ)),
                toWorldBlockX(reachA.x(tA)), toWorldBlockZ(reachA.z(tA)),
                toWorldBlockX(reachB.x(tB)), toWorldBlockZ(reachB.z(tB)),
                toWorldBlockX(reachMerged.x(tM)), toWorldBlockZ(reachMerged.z(tM)),
                flow[a], flow[b], flow[j],
                rockMixGrid[a], rockMixGrid[b], rockMixGrid[j],
                reachA, upstreamA, reachB, upstreamB, reachMerged
            ));
        }
        return List.copyOf(found);
    }

    private int toWorldBlockX(double localX) {
        return (int) Math.round((island.originX + localX - TerrainEngine.ORIGIN_X) * scale);
    }

    private int toWorldBlockZ(double localZ) {
        return (int) Math.round((island.originZ + localZ - TerrainEngine.ORIGIN_Z) * scale);
    }

    private void findRockMix(Node node, double x, double z, RockMixProbe probe) {
        if (node.distanceSquared(x, z) >= mixSearchLimit) {
            return;
        }
        if (node.left != null) {
            findRockMix(node.left, x, z, probe);
            findRockMix(node.right, x, z, probe);
            return;
        }
        double pad = 18.0 / scale;
        double minWidth = 4.0 / scale;
        for (int i = node.start; i < node.end; i++) {
            RiverReach segment = indexedSegments[i];
            if (segment.lowerBound(x, z) >= mixSearchLimit) {
                continue;
            }
            double t = segment.project(x, z);
            double width = segment.width(t);
            double dist = Math.hypot(x - segment.x(t), z - segment.z(t));
            if (dist > outer * width + pad) {
                continue;
            }
            boolean covers = segment.coversStation(t, x, z);
            double metric = dist / Math.max(width, minWidth) + (covers ? 0.0 : 4.0);
            if (metric < probe.bestScore) {
                probe.bestScore = metric;
                probe.bestIndex = i;
            }
        }
    }

    private static final class RockMixProbe {
        private int bestIndex;
        private double bestScore;

        private void reset() {
            bestIndex = -1;
            bestScore = Double.POSITIVE_INFINITY;
        }
    }

    record ConfluenceInfo(int junctionCell, int tributaryACell, int tributaryBCell,
                          int junctionBlockX, int junctionBlockZ,
                          int branchABlockX, int branchABlockZ,
                          int branchBBlockX, int branchBBlockZ,
                          int mergedBlockX, int mergedBlockZ,
                          double flowA, double flowB, double flowMerged,
                          OreProspecting.RockMix mixA, OreProspecting.RockMix mixB,
                          OreProspecting.RockMix mixMerged,
                          RiverReach reachA, RiverReach upstreamA,
                          RiverReach reachB, RiverReach upstreamB,
                          RiverReach reachMerged) {
    }

    /**
     * Height Above Nearest Drainage (Nobre et al., 2011; water-surface approximation) at island-world
     * coordinates {@code (worldX, worldZ)} using {@code localSurfaceY} as the surface elevation.
     * Returns {@code Double.NaN} when Water &amp; Wind Traces is disabled or the column drains to an
     * isolated closed basin with no connected drainage receiver.
     */
    double handAt(double worldX, double worldZ, double localSurfaceY) {
        if (hydroFields == null) return Double.NaN;
        return hydroFields.handAt(worldX - island.originX, worldZ - island.originZ, localSurfaceY);
    }

    double handAt(double worldX, double worldZ) {
        if (hydroFields == null) return Double.NaN;
        return hydroFields.handAt(worldX - island.originX, worldZ - island.originZ, island.height(worldX, worldZ));
    }

    /**
     * Topographic Wetness Index (Beven &amp; Kirkby) clamped to {@code [0.0, 14.0]}.
     * Returns {@code Double.NaN} when Water &amp; Wind Traces is disabled or on sea / lake surfaces.
     */
    double twiAt(double worldX, double worldZ) {
        if (hydroFields == null) return Double.NaN;
        double raw = island.height(worldX, worldZ);
        if (raw <= SEA || isInsideOwnLake(worldX, worldZ, raw)) return Double.NaN;
        return hydroFields.twiAt(worldX - island.originX, worldZ - island.originZ);
    }

    /**
     * Direct grid TWI query used by {@link TerrainEngine} after verifying sea, lake, and oxbow surfaces.
     */
    double twiGridAt(double worldX, double worldZ) {
        if (hydroFields == null) return Double.NaN;
        return hydroFields.twiAt(worldX - island.originX, worldZ - island.originZ);
    }

    /**
     * Accumulated orographic runoff factor in {@code [0.8, 1.2]} relative to base drainage flow.
     * Returns {@code 1.0} when Water &amp; Wind Traces is disabled or {@code orographic_moisture == 0}.
     */
    double orographicRunoffFactorAt(double worldX, double worldZ) {
        if (hydroFields == null) return 1.0;
        return hydroFields.orographicRunoffFactorAt(worldX - island.originX, worldZ - island.originZ);
    }

    private boolean isInsideOwnLake(double worldX, double worldZ, double rawY) {
        List<List<LakeBasins.Basin>> buckets = lakes.buckets();
        if (buckets.isEmpty()) return false;
        int bucketSide = (int) Math.round(Math.sqrt(buckets.size()));
        double bucketSize = (double) Island.SIZE / bucketSide;
        int bi = Math.clamp((int) Math.floor((worldX - island.originX) / bucketSize), 0, bucketSide - 1);
        int bj = Math.clamp((int) Math.floor((worldZ - island.originZ) / bucketSize), 0, bucketSide - 1);
        List<LakeBasins.Basin> cellBasins = buckets.get(bj * bucketSide + bi);
        for (int i = 0; i < cellBasins.size(); i++) {
            if (cellBasins.get(i).sample(worldX, worldZ, rawY).interior()) return true;
        }
        return false;
    }

    private HydroFields buildHydroFields(double spacing, double[] gridX, double[] gridZ, double[] raw,
                                         int[] downstream, int[] order, int visited,
                                         RiverReach[] segments, double[] basePrecip, double[] baseFlow,
                                         TerrainSettings settings, DoubleBinaryOperator orographicMoisture) {
        double moistureStrength = clamp(settings.option(OROGRAPHIC_MOISTURE), 0.0, 1.0);
        boolean modulateOrographic = orographicMoisture != null && moistureStrength > 0.0;
        double[] orogFlow = new double[cells];
        if (modulateOrographic) {
            for (int idx = 0; idx < cells; idx++) {
                double rawM = orographicMoisture.applyAsDouble(island.originX + gridX[idx], island.originZ + gridZ[idx]);
                orogFlow[idx] = basePrecip[idx] * orographicPrecipFactor(rawM, moistureStrength);
            }
            for (int k = visited - 1; k >= 0; k--) {
                int current = order[k];
                int drain = downstream[current];
                if (drain >= 0) {
                    orogFlow[drain] += orogFlow[current];
                }
            }
        } else {
            System.arraycopy(baseFlow, 0, orogFlow, 0, cells);
        }

        double[] channelWater = new double[cells];
        boolean[] isLake = new boolean[cells];
        Arrays.fill(channelWater, Double.NaN);
        List<List<LakeBasins.Basin>> buckets = lakes.buckets();
        int bucketSide = buckets.isEmpty() ? 0 : (int) Math.round(Math.sqrt(buckets.size()));
        double bucketSize = bucketSide > 0 ? (double) Island.SIZE / bucketSide : 0.0;

        for (int c = 0; c < cells; c++) {
            if (segments[c] != null) {
                channelWater[c] = segments[c].water(0);
            } else if (raw[c] <= SEA) {
                channelWater[c] = SEA;
            }
            if (raw[c] <= SEA) {
                isLake[c] = true;
            } else if (bucketSide > 0) {
                double wx = island.originX + gridX[c];
                double wz = island.originZ + gridZ[c];
                int bi = Math.clamp((int) Math.floor(gridX[c] / bucketSize), 0, bucketSide - 1);
                int bj = Math.clamp((int) Math.floor(gridZ[c] / bucketSize), 0, bucketSide - 1);
                List<LakeBasins.Basin> cellBasins = buckets.get(bj * bucketSide + bi);
                for (int b = 0; b < cellBasins.size(); b++) {
                    if (cellBasins.get(b).sample(wx, wz, raw[c]).interior()) {
                        isLake[c] = true;
                        break;
                    }
                }
            }
        }

        return computeHydroFields(side, spacing, scale, gridX, gridZ, raw, downstream, order, visited,
            channelWater, isLake, orogFlow, baseFlow);
    }

    /**
     * Converts a raw {@link RegionalClimate#moisture(double, double)} value and user-configured
     * {@link WorldOption#OROGRAPHIC_MOISTURE} strength into a bounded local precipitation multiplier
     * in {@code [0.8, 1.2]}.
     */
    static double orographicPrecipFactor(double rawMoisture, double moistureStrength) {
        double strength = clamp(moistureStrength, 0.0, 1.0);
        if (strength <= 0.0 || !Double.isFinite(rawMoisture)) return 1.0;
        double normM = clamp(rawMoisture * strength / 0.25, -1.0, 1.0);
        return clamp(1.0 + 0.2 * normM, OROG_FACTOR_MIN, OROG_FACTOR_MAX);
    }

    /**
     * Pure hydro-topographic field solver operating on the drainage grid:
     * <ul>
     *   <li>Geometric catchment area {@code A} (world blocks^2), accumulated separately from noisy rainfall flow.</li>
     *   <li>HAND (Height Above Nearest Drainage, Nobre et al., 2011) using a water-surface approximation:
     *       propagated strictly upstream along the drainage tree from direct channel / sea receivers
     *       ({@code Double.isFinite(channelWater[c])}) without ever searching across watershed divides.
     *       Isolated closed depressions with {@code downstream[bottom] == -1} and {@code Double.isNaN(channelWater)}
     *       retain {@code Float.NaN}.</li>
     *   <li>TWI (Topographic Wetness Index, Beven &amp; Kirkby) {@code ln(max(1, a) / max(tanBeta, 0.01))}
     *       clamped to {@code [0.0, 14.0]}, set to {@code Float.NaN} on sea and lake cells.</li>
     *   <li>Orographic runoff modulation factor {@code clamp(orogFlow / baseFlow, 0.8, 1.2)}.</li>
     * </ul>
     */
    static HydroFields computeHydroFields(int side, double spacing, double scale,
                                          double[] x, double[] z, double[] raw,
                                          int[] downstream, int[] order, int visited,
                                          double[] channelWater, boolean[] isLake,
                                          double[] orogFlow, double[] baseFlow) {
        int cells = side * side;
        double contourWidth = Math.max(1.0, spacing * scale);
        double cellArea = contourWidth * contourWidth;

        // Geometric catchment area (world blocks^2), strictly separate from noisy rainfall flow.
        double[] area = new double[cells];
        Arrays.fill(area, cellArea);
        for (int k = visited - 1; k >= 0; k--) {
            int current = order[k];
            int drain = downstream[current];
            if (drain >= 0) {
                area[drain] += area[current];
            }
        }

        // Reverse-graph HAND propagation (water-surface approximation, Nobre et al., 2011).
        double[] channelZ = new double[cells];
        int[] receiver = new int[cells];
        Arrays.fill(channelZ, Double.NaN);
        Arrays.fill(receiver, -1);
        for (int c = 0; c < cells; c++) {
            if (Double.isFinite(channelWater[c])) {
                channelZ[c] = channelWater[c];
                receiver[c] = c;
            }
        }
        for (int k = 0; k < visited; k++) {
            int c = order[k];
            if (receiver[c] >= 0) continue;
            int d = downstream[c];
            if (d >= 0 && receiver[d] >= 0) {
                receiver[c] = receiver[d];
                channelZ[c] = channelZ[d];
            }
        }

        float[] gridX = new float[cells];
        float[] gridZ = new float[cells];
        float[] rawGrid = new float[cells];
        float[] channelZGrid = new float[cells];
        float[] handGrid = new float[cells];
        float[] twiGrid = new float[cells];
        float[] runoffFactorGrid = new float[cells];
        boolean anyRunoffModulation = false;

        for (int c = 0; c < cells; c++) {
            gridX[c] = (float) x[c];
            gridZ[c] = (float) z[c];
            rawGrid[c] = (float) raw[c];

            if (Double.isFinite(channelZ[c])) {
                channelZGrid[c] = (float) channelZ[c];
                handGrid[c] = (float) Math.max(0.0, raw[c] - channelZ[c]);
            } else {
                channelZGrid[c] = Float.NaN;
                handGrid[c] = Float.NaN;
            }

            if ((isLake != null && isLake[c]) || raw[c] <= SEA) {
                twiGrid[c] = Float.NaN;
            } else {
                double specificArea = area[c] / contourWidth;
                double tanBeta = 0.0;
                int d = downstream[c];
                if (d >= 0) {
                    double dist = Math.max(1.0, Math.hypot(x[c] - x[d], z[c] - z[d]) * scale);
                    tanBeta = Math.max(0.0, (raw[c] - raw[d]) / dist);
                }
                double rawTwi = Math.log(Math.max(1.0, specificArea) / Math.max(tanBeta, TWI_MIN_SLOPE));
                twiGrid[c] = (float) clamp(rawTwi, TWI_MIN, TWI_MAX);
            }

            float factor = 1.0f;
            if (orogFlow != null && baseFlow != null && baseFlow[c] > 0.0 && Double.isFinite(orogFlow[c])) {
                if (orogFlow[c] != baseFlow[c]) {
                    factor = (float) clamp(orogFlow[c] / Math.max(1e-6, baseFlow[c]), OROG_FACTOR_MIN, OROG_FACTOR_MAX);
                    if (factor != 1.0f) anyRunoffModulation = true;
                }
            }
            runoffFactorGrid[c] = factor;
        }

        return new HydroFields(side, spacing, scale, gridX, gridZ, rawGrid, channelZGrid,
            handGrid, twiGrid, runoffFactorGrid, receiver, anyRunoffModulation);
    }

    /**
     * Compact, immutable, thread-safe hydro-topographic fields (HAND, TWI, and orographic runoff factor)
     * with divide-safe 4-corner spatial lookup.
     */
    static final class HydroFields {
        private final int side;
        private final double spacing;
        private final double scale;
        private final float[] gridX;
        private final float[] gridZ;
        private final float[] rawGrid;
        private final float[] channelZGrid;
        private final float[] handGrid;
        private final float[] twiGrid;
        private final float[] runoffFactorGrid;
        private final int[] receiverGrid;
        private final boolean anyRunoffModulation;

        HydroFields(int side, double spacing, double scale,
                    float[] gridX, float[] gridZ, float[] rawGrid, float[] channelZGrid,
                    float[] handGrid, float[] twiGrid, float[] runoffFactorGrid,
                    int[] receiverGrid, boolean anyRunoffModulation) {
            this.side = side;
            this.spacing = spacing;
            this.scale = scale;
            this.gridX = gridX;
            this.gridZ = gridZ;
            this.rawGrid = rawGrid;
            this.channelZGrid = channelZGrid;
            this.handGrid = handGrid;
            this.twiGrid = twiGrid;
            this.runoffFactorGrid = runoffFactorGrid;
            this.receiverGrid = receiverGrid;
            this.anyRunoffModulation = anyRunoffModulation;
        }

        int side() {
            return side;
        }

        double spacing() {
            return spacing;
        }

        double scale() {
            return scale;
        }

        float handNode(int idx) {
            return handGrid[idx];
        }

        float twiNode(int idx) {
            return twiGrid[idx];
        }

        float runoffFactorNode(int idx) {
            return runoffFactorGrid[idx];
        }

        int receiverNode(int idx) {
            return receiverGrid[idx];
        }

        /**
         * Divide-safe HAND (water-surface approximation, Nobre et al., 2011) computed as
         * {@code max(0, localSurfaceY - connectedReceiverChannelZ)} at local island coordinates {@code (lx, lz)}.
         */
        double handAt(double lx, double lz, double localSurfaceY) {
            if (!Double.isFinite(localSurfaceY)) return handAt(lx, lz);
            double localChannelZ = channelZAt(lx, lz);
            if (!Double.isFinite(localChannelZ)) return Double.NaN;
            return Math.max(0.0, localSurfaceY - localChannelZ);
        }

        double handAt(double lx, double lz) {
            return blendGrid(handGrid, lx, lz, true, 0.0, Double.POSITIVE_INFINITY, Double.NaN);
        }

        double channelZAt(double lx, double lz) {
            return blendGrid(channelZGrid, lx, lz, true, Double.NEGATIVE_INFINITY, Double.POSITIVE_INFINITY, Double.NaN);
        }

        double twiAt(double lx, double lz) {
            return blendGrid(twiGrid, lx, lz, false, TWI_MIN, TWI_MAX, Double.NaN);
        }

        double orographicRunoffFactorAt(double lx, double lz) {
            if (!anyRunoffModulation) return 1.0;
            return blendGrid(runoffFactorGrid, lx, lz, false, OROG_FACTOR_MIN, OROG_FACTOR_MAX, 1.0);
        }

        private double blendGrid(float[] grid, double lx, double lz, boolean requireSameReceiver,
                                 double minVal, double maxVal, double fallback) {
            if (side <= 0) return fallback;
            if (side == 1) {
                float v = grid[0];
                if (!Float.isFinite(v) || (requireSameReceiver && receiverGrid[0] < 0)) return fallback;
                return v;
            }
            int i0 = Math.clamp((int) Math.floor(lx / spacing), 0, side - 2);
            int j0 = Math.clamp((int) Math.floor(lz / spacing), 0, side - 2);
            int c00 = i0 + j0 * side;
            int c10 = c00 + 1;
            int c01 = c00 + side;
            int c11 = c01 + 1;
            double d0 = distSq(lx, lz, c00);
            double d1 = distSq(lx, lz, c10);
            double d2 = distSq(lx, lz, c01);
            double d3 = distSq(lx, lz, c11);

            // Always pick the true nearest corner first so queries inside a closed basin or lake
            // never jump across a watershed divide to steal values from a neighboring basin.
            int anchor = c00;
            double bestD = d0;
            if (d1 < bestD) { bestD = d1; anchor = c10; }
            if (d2 < bestD) { bestD = d2; anchor = c01; }
            if (d3 < bestD) { bestD = d3; anchor = c11; }

            int anchorRecv = receiverGrid[anchor];
            float anchorVal = grid[anchor];
            if (!Float.isFinite(anchorVal) || (requireSameReceiver && anchorRecv < 0)) return fallback;
            if (bestD <= 1e-9) return anchorVal;

            float anchorRaw = rawGrid[anchor];
            boolean anchorClosed = anchorRecv < 0;
            double wSum = 0.0;
            double vSum = 0.0;
            boolean allSame = true;

            if (eligible(grid, c00, anchorRecv, anchorRaw, anchorClosed, requireSameReceiver)) {
                double w = 1.0 / d0;
                wSum += w;
                vSum += w * grid[c00];
                if (grid[c00] != anchorVal) allSame = false;
            }
            if (eligible(grid, c10, anchorRecv, anchorRaw, anchorClosed, requireSameReceiver)) {
                double w = 1.0 / d1;
                wSum += w;
                vSum += w * grid[c10];
                if (grid[c10] != anchorVal) allSame = false;
            }
            if (eligible(grid, c01, anchorRecv, anchorRaw, anchorClosed, requireSameReceiver)) {
                double w = 1.0 / d2;
                wSum += w;
                vSum += w * grid[c01];
                if (grid[c01] != anchorVal) allSame = false;
            }
            if (eligible(grid, c11, anchorRecv, anchorRaw, anchorClosed, requireSameReceiver)) {
                double w = 1.0 / d3;
                wSum += w;
                vSum += w * grid[c11];
                if (grid[c11] != anchorVal) allSame = false;
            }
            if (allSame || wSum <= 0.0) return anchorVal;
            return clamp(vSum / wSum, minVal, maxVal);
        }

        private boolean eligible(float[] grid, int corner, int anchorRecv, float anchorRaw,
                                 boolean anchorClosed, boolean requireSameReceiver) {
            if (!Float.isFinite(grid[corner])) return false;
            if (Math.abs(rawGrid[corner] - anchorRaw) > DIVIDE_ELEVATION_LIMIT) return false;
            return requireSameReceiver ? receiverGrid[corner] == anchorRecv
                : (receiverGrid[corner] < 0) == anchorClosed;
        }

        private double distSq(double lx, double lz, int idx) {
            double dx = lx - gridX[idx];
            double dz = lz - gridZ[idx];
            return dx * dx + dz * dz;
        }
    }
}
