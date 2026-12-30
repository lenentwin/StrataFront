package dev.stratafront.terrain;

import dev.stratafront.terrain.OreProspecting.RockMix;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.PriorityQueue;
import java.util.function.DoubleBinaryOperator;

final class Drainage {
    private static final int SEA = 63;
    static final double WIDTH_MARGIN = 1.32;
    static final double MIN_WATER_BLEND = 108.0;
    private static final double OUTER_BANK = 1.55;
    private static final double CORE_BANK = 1.04;
    private static final double TWI_MIN = 0.0;
    private static final double TWI_MAX = 14.0;
    private static final double TWI_MIN_SLOPE = 0.01;
    private static final double DIVIDE_ELEVATION_LIMIT = 28.0;
    private static final double OROG_FACTOR_MIN = 0.8;
    private static final double OROG_FACTOR_MAX = 1.2;
    private static final int CHUTE_GRID_SIDE = 64;
    private final double chuteCellSize;
    static final Drainage.Channel NO_CHANNEL = new Drainage.Channel(0.0, 1.55, 63.0, 0.0, 0, 0.0, 0.0, 0.0, 0.0, 0.0, false, false, 0.0);
    private static final ThreadLocal<Drainage.Match> MATCH = ThreadLocal.withInitial(Drainage.Match::new);
    private static final ThreadLocal<double[]> TERRACE_WATER = ThreadLocal.withInitial(() -> new double[1]);
    private static final ThreadLocal<Drainage.RockMixProbe> ROCK_MIX_PROBE = ThreadLocal.withInitial(Drainage.RockMixProbe::new);
    private final Island island;
    private final RiverReach[] indexedSegments;
    private final Drainage.Node index;
    private final List<RiverOxbow> oxbows;
    private final List<EstuaryRelief.Plan> estuaries;
    private final List<RiverChute> chutes;
    private final RiverChute[][] chuteBuckets;
    private final RiverChute.SurveyStats chuteStats;
    private final List<MiniSubRiver> miniSubRivers;
    private final MiniSubRiver[][] miniBuckets;
    private final Drainage.HydroFields hydroFields;
    private final DeferredRunoff deferredRunoff;
    private final RockMix[] reachRockMix;
    private final List<Drainage.ConfluenceInfo> confluences;
    private final LakeBasins.LakeIndex lakes;
    private final boolean riverRework;
    private final boolean v3Hydrology;
    private final double waterfallPoolScale;
    private final HydrologyGraph hydrologyGraph;
    private final double morphologyBankVariation;
    private final List<Drainage.SourcePoint> undergroundSources;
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

    List<RiverOxbow> oxbows() {
        return this.oxbows;
    }

    List<RiverChute> chutes() {
        return this.chutes;
    }

    List<MiniSubRiver> miniSubRivers() {
        return this.miniSubRivers;
    }

    HydrologyGraph hydrologyGraph() {
        return this.hydrologyGraph;
    }

    boolean nearAnyChute(double worldX, double worldZ, double padSample) {
        if (this.chuteBuckets == null) {
            return false;
        }
        double padBlocks = padSample * this.scale;
        double ox = worldX - this.island.originX;
        double oz = worldZ - this.island.originZ;
        int gx0 = Math.clamp((int)Math.floor((ox - padSample) / this.chuteCellSize), 0, CHUTE_GRID_SIDE - 1);
        int gx1 = Math.clamp((int)Math.floor((ox + padSample) / this.chuteCellSize), 0, CHUTE_GRID_SIDE - 1);
        int gz0 = Math.clamp((int)Math.floor((oz - padSample) / this.chuteCellSize), 0, CHUTE_GRID_SIDE - 1);
        int gz1 = Math.clamp((int)Math.floor((oz + padSample) / this.chuteCellSize), 0, CHUTE_GRID_SIDE - 1);
        for (int gz = gz0; gz <= gz1; gz++) {
            for (int gx = gx0; gx <= gx1; gx++) {
                RiverChute[] bucket = this.chuteBuckets[gz << 6 | gx];
                if (bucket == null) {
                    continue;
                }
                for (int i = 0; i < bucket.length; i++) {
                    RiverChute chute = bucket[i];
                    if (worldX >= chute.minX() - padSample
                        && worldX <= chute.maxX() + padSample
                        && worldZ >= chute.minZ() - padSample
                        && worldZ <= chute.maxZ() + padSample
                        && chute.distanceBlocks(worldX, worldZ) <= padBlocks + chute.totalHalfWidth()) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    boolean isNearMainChannelWet(double lx, double lz) {
        return this.isNearMainChannelWet(lx, lz, this.island.height(this.island.originX + lx, this.island.originZ + lz));
    }

    boolean isNearMainChannelWet(double lx, double lz, double surface) {
        if (this.index == null) {
            return false;
        }
        Drainage.Match probe = MATCH.get();
        probe.reset();
        probe.surface = surface;
        try {
            this.find(this.index, probe, lx, lz);
            if (probe.reach == null) {
                return false;
            }
            // Exclude buried cave reaches so surface mini-rivers do not falsely terminate over underground tunnels.
            if (probe.caveCeiling > 0.0 || probe.reach.tunnel(probe.param) >= 0.35) {
                return false;
            }
            return probe.wet || probe.distance <= 1.05;
        } finally {
            probe.reach = null;
        }
    }

    RiverChute.SurveyStats chuteStats() {
        return this.chuteStats;
    }

    double outer() {
        return this.outer;
    }

    double terraceGravelAt(double worldX, double worldZ) {
        RiverChute[] bucket = this.chuteBucketAt(worldX, worldZ);
        if (bucket == null) {
            return 0.0;
        }

        double best = 0.0;

        for (int i = 0; i < bucket.length; i++) {
            RiverChute chute = bucket[i];
            if (chute.containsBounds(worldX, worldZ)) {
                double pocket = chute.gravelPocket(worldX, worldZ);
                if (pocket > best) {
                    best = pocket;
                }
            }
        }

        return best;
    }

    private RiverChute[] chuteBucketAt(double worldX, double worldZ) {
        if (this.chuteBuckets == null) {
            return null;
        }

        int gx = (int)Math.floor((worldX - this.island.originX) / this.chuteCellSize);
        int gz = (int)Math.floor((worldZ - this.island.originZ) / this.chuteCellSize);
        return gx >= 0 && gx < 64 && gz >= 0 && gz < 64 ? this.chuteBuckets[gz << 6 | gx] : null;
    }

    private RiverChute[][] buildChuteBuckets(List<RiverChute> list) {
        if (list != null && !list.isEmpty()) {
            RiverChute[][] grid = new RiverChute[4096][];

            for (int c = 0; c < list.size(); c++) {
                RiverChute chute = list.get(c);
                int gx0 = Math.clamp((int)Math.floor((chute.minX() - this.island.originX) / this.chuteCellSize), 0, 63);
                int gx1 = Math.clamp((int)Math.floor((chute.maxX() - this.island.originX) / this.chuteCellSize), 0, 63);
                int gz0 = Math.clamp((int)Math.floor((chute.minZ() - this.island.originZ) / this.chuteCellSize), 0, 63);
                int gz1 = Math.clamp((int)Math.floor((chute.maxZ() - this.island.originZ) / this.chuteCellSize), 0, 63);

                for (int gz = gz0; gz <= gz1; gz++) {
                    for (int gx = gx0; gx <= gx1; gx++) {
                        int idx = gz << 6 | gx;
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
        } else {
            return null;
        }
    }

    RiverOxbow oxbowAt(double x, double z) {
        for (int i = 0; i < this.oxbows.size(); i++) {
            RiverOxbow site = this.oxbows.get(i);
            double reach = site.reach() / this.scale;
            double dx = x - site.x();
            double dz = z - site.z();
            if (dx * dx + dz * dz <= reach * reach) {
                return site;
            }
        }

        return null;
    }

    Island catchment() {
        return this.island;
    }

    Drainage(Island island, TerrainSettings settings) {
        this(island, settings, new LakeBasins(island.worldSeed, settings), null);
    }

    Drainage(Island island, TerrainSettings settings, LakeBasins lakeSurvey) {
        this(island, settings, lakeSurvey, null);
    }

    Drainage(Island island, TerrainSettings settings, LakeBasins lakeSurvey, DoubleBinaryOperator orographicMoisture) {
        this.island = island;
        this.chuteCellSize = island.catchmentSize() / 64.0;
        this.riverRework = settings.riverReworkEnabled();
        this.v3Hydrology = settings.isV3OrLater();
        this.waterfallPoolScale = settings.isV2OrLater() ? 1.0 : 5.2;
        this.morphologyBankVariation = this.riverRework ? Math.clamp(settings.option(WorldOption.RIVER_BANK_IRREGULARITY), 0.0, 2.0) : 0.0;
        TerrainSettings.Landscape landscape = settings.landscape();
        this.scale = settings.effectiveScale();
        int subdivisions = Math.max(
            12, (int)Math.round(island.catchmentSize() / TerrainNoise.clamp(settings.option(WorldOption.HYDRO_GRID_SPACING), 72.0, 960.0))
        );
        double spacing = (double)island.catchmentSize() / subdivisions;
        this.side = subdivisions + 1;
        this.cells = this.side * this.side;
        this.outer = TerrainNoise.clamp(settings.option(WorldOption.RIVER_FLOODPLAIN), 1.15, 3.8);
        this.searchLimit = this.outer * this.outer;
        double mixBoundRatio = 1.15 * this.outer / 1.32 + 0.16666666666666666;
        this.mixSearchLimit = Math.max(this.searchLimit, mixBoundRatio * mixBoundRatio);
        this.asymmetry = TerrainNoise.clamp(settings.option(WorldOption.RIVER_ASYMMETRY), 0.0, 1.5);
        this.terraces = TerrainNoise.clamp(settings.option(WorldOption.RIVER_TERRACES), 0.0, 2.0);
        this.incision = TerrainNoise.clamp(settings.option(WorldOption.RIVER_INCISION), 0.0, 170.0);
        this.caveWidth = TerrainNoise.clamp(settings.option(WorldOption.CAVE_RIVER_WIDTH), 0.0, 260.0);
        this.caveCeiling = TerrainNoise.clamp(settings.option(WorldOption.CAVE_RIVER_AIR), 3.0, 72.0);
        this.cavePockets = TerrainNoise.clamp(settings.option(WorldOption.CAVE_POCKETS), 0.0, 2.0);
        this.maximumWidth = Math.min(island.catchmentSize() * 0.48, landscape.riverWidth() * 0.5 / this.scale);
        this.maximumDepth = Math.min(1792.0, landscape.riverDepth());
        this.minimumWidth = Math.min(this.maximumWidth, settings.option(WorldOption.RIVER_MIN_WIDTH) * 0.5 / this.scale);
        this.minimumDepth = Math.min(this.maximumDepth, settings.option(WorldOption.RIVER_MIN_DEPTH));
        this.meanWidth = TerrainNoise.clamp(settings.option(WorldOption.RIVER_MEAN_WIDTH), 0.0, 1.0);
        this.meanDepth = TerrainNoise.clamp(settings.option(WorldOption.RIVER_MEAN_DEPTH), 0.0, 1.0);
        this.wideRiverProfile = TerrainNoise.smooth(94.0, 550.0, landscape.riverWidth());
        double sourceFlow = Math.max(0.7, 8.5 / landscape.riverDensity());
        double humidity = TerrainNoise.clamp(settings.humidity(), -1.5, 1.5);
        if (this.maximumWidth > 0.0 && this.maximumDepth > 0.0 && landscape.riverDensity() != 0.0) {
            double[] x = new double[this.cells];
            double[] z = new double[this.cells];
            double[] raw = new double[this.cells];
            double[] floor = new double[this.cells];
            double[] flow = new double[this.cells];
            int[] downstream = new int[this.cells];
            int[] order = new int[this.cells];
            RiverReach[] segments = new RiverReach[this.cells];
            Arrays.fill(downstream, -1);

            for (int j = 0; j < this.side; j++) {
                for (int i = 0; i < this.side; i++) {
                    int index = this.index(i, j);
                    long location = TerrainNoise.hash(island.seed, i, j);
                    double gx = i * spacing + TerrainNoise.signed(TerrainNoise.mix(location + 413L)) * spacing * 0.25;
                    double gz = j * spacing + TerrainNoise.signed(TerrainNoise.mix(location + 417L)) * spacing * 0.25;
                    double gh = island.height(island.originX + gx, island.originZ + gz);
                    if (this.v3Hydrology && i > 0 && i < this.side - 1 && j > 0 && j < this.side - 1
                        && island.mountainUplift(island.originX + gx, island.originZ + gz) > 14.0) {
                        // Snap mountain drainage nodes toward the deepest nearby carved MountainErosionField thalweg
                        // so mountain rivers run right along the eroded valley floor instead of riding ridges.
                        double bestScore = gh - 42.0 * island.mountainValley(island.originX + gx, island.originZ + gz);
                        double bestX = gx;
                        double bestZ = gz;
                        double bestH = gh;
                        double step = spacing * 0.34;
                        for (int dir = 0; dir < 4; dir++) {
                            double cx = gx + (dir == 0 ? step : (dir == 1 ? -step : 0.0));
                            double cz = gz + (dir == 2 ? step : (dir == 3 ? -step : 0.0));
                            double ch = island.height(island.originX + cx, island.originZ + cz);
                            double score = ch - 42.0 * island.mountainValley(island.originX + cx, island.originZ + cz);
                            if (score < bestScore) {
                                bestScore = score;
                                bestX = cx;
                                bestZ = cz;
                                bestH = ch;
                            }
                        }
                        gx = bestX;
                        gz = bestZ;
                        gh = bestH;
                    }
                    x[index] = gx;
                    z[index] = gz;
                    raw[index] = gh;

                    double rainfall = 0.94 + humidity * 0.22 + 0.36 * TerrainNoise.noise(island.seed + 420L, x[index], z[index], 1130.0);
                    flow[index] = Math.max(0.24, rainfall);
                }
            }

            int visited = 0;
            if (this.riverRework) {
                visited = floodDendritic(island.seed, this.side, spacing, x, z, raw, floor, downstream, order, this.v3Hydrology ? 0.45 : 3.5);
            } else {
                Arrays.fill(floor, Double.POSITIVE_INFINITY);
                PriorityQueue<Integer> open = new PriorityQueue<>(Comparator.<Integer>comparingDouble(index -> floor[index]).thenComparingInt(Integer::intValue));
                for (int index = 0; index < this.cells; index++) {
                    if (raw[index] <= 62.0) {
                        floor[index] = raw[index];
                        open.add(index);
                    }
                }
                while (!open.isEmpty()) {
                    int current = open.remove();
                    order[visited++] = current;
                    int i = current % this.side;
                    int j = current / this.side;

                    for (int dz = -1; dz <= 1; dz++) {
                        for (int dx = -1; dx <= 1; dx++) {
                            if ((dx != 0 || dz != 0) && i + dx >= 0 && i + dx < this.side && j + dz >= 0 && j + dz < this.side) {
                                int next = this.index(i + dx, j + dz);
                                if (floor[next] == Double.POSITIVE_INFINITY) {
                                    floor[next] = Math.max(raw[next], floor[current] + 0.04);
                                    downstream[next] = current;
                                    open.add(next);
                                }
                            }
                        }
                    }
                }
            }

            double maxLength = settings.option(WorldOption.RIVER_MAX_LENGTH);
            double minLength = settings.option(WorldOption.RIVER_MIN_LENGTH);
            if (maxLength > 0.0) {
                minLength = Math.min(minLength, maxLength);
            }

            if (minLength > 0.0 && !this.v3Hydrology) {
                this.extendMainStem(x, z, raw, floor, order, visited, downstream, minLength);
            }

            boolean hydroEnabled = settings.waterWindTracesEnabled();
            double[] gridX = hydroEnabled ? (double[])x.clone() : null;
            double[] gridZ = hydroEnabled ? (double[])z.clone() : null;
            double[] basePrecip = hydroEnabled ? (double[])flow.clone() : null;

            for (int k = visited - 1; k >= 0; k--) {
                int current = order[k];
                int drain = downstream[current];
                if (drain >= 0) {
                    flow[drain] += flow[current];
                }
            }

            Drainage.TrunkPlan plan = minLength > 0.0 && !this.v3Hydrology ? this.planTrunks(x, z, raw, order, visited, downstream, minLength) : null;
            int[] mainInlet = new int[this.cells];
            Arrays.fill(mainInlet, -1);

            for (int k = 0; k < visited; k++) {
                int current = order[k];
                int drain = downstream[current];
                if (drain >= 0 && active(current, flow, sourceFlow, plan) && preferredInlet(current, mainInlet[drain], flow, plan)) {
                    mainInlet[drain] = current;
                }
            }

            double[] waterLevels = new double[this.cells];

            for (int k = 0; k < visited; k++) {
                int current = order[k];
                int drain = downstream[current];
                double heightAboveSea = Math.max(0.0, floor[current] - this.channelCut(flow[current]) - 63.0);
                double backwater = TerrainNoise.lerp(3.0, 10.0, this.wideRiverProfile);
                double level = 63.0 + heightAboveSea * TerrainNoise.smooth(backwater, backwater + 19.0, heightAboveSea);
                if (drain < 0) {
                    waterLevels[current] = level;
                } else {
                    double horizontal = Math.hypot(x[current] - x[drain], z[current] - z[drain]) * this.scale;
                    double highland = TerrainNoise.smooth(79.0, 201.0, level);
                    double broad = TerrainNoise.smooth(22.0, 100.0, this.width(flow[current], level) * this.scale);
                    double maximumGrade = TerrainNoise.lerp(0.2, 0.79, highland) * TerrainNoise.lerp(1.0, 0.55, broad);
                    waterLevels[current] = TerrainNoise.clamp(level, waterLevels[drain], waterLevels[drain] + horizontal * maximumGrade);
                }
            }

            double sinuosity = TerrainNoise.clamp(settings.natural().riverSinuosity(), 0.0, 3.0);
            this.shapeCenterline(
                x,
                z,
                waterLevels,
                flow,
                downstream,
                mainInlet,
                sourceFlow,
                plan,
                sinuosity,
                (int)TerrainNoise.clamp(settings.option(WorldOption.HYDRO_SMOOTH_PASSES), 0.0, 8.0)
            );
            Drainage.Direction[] tangents = new Drainage.Direction[this.cells];

            for (int k = 0; k < visited; k++) {
                int current = order[k];
                if (mainInlet[current] >= 0 || downstream[current] >= 0 && active(current, flow, sourceFlow, plan)) {
                    tangents[current] = tangent(x, z, mainInlet[current], current, downstream[current]);
                }
            }

            double[] distanceFromMouth = maxLength == 0.0 && plan == null && !this.v3Hydrology ? null : new double[this.cells];

            for (int k = 0; k < visited; k++) {
                int current = order[k];
                int drain = downstream[current];
                if (drain >= 0
                    && active(current, flow, sourceFlow, plan)
                    && (plan == null || plan.mouths()[plan.outlets()[current]])
                    && (downstream[drain] < 0 || segments[drain] != null)
                    && (!(maxLength > 0.0) || !(distanceFromMouth[drain] >= maxLength))) {
                    RiverReach receiving = segments[drain];
                    double outlet = receiving == null ? 63.0 : receiving.water(0.0);
                    double outletBed = receiving == null ? Math.min(61.0, raw[drain]) : receiving.bed(0.0);
                    boolean trunk = plan != null && plan.promoted()[current];
                    double localGrade = Math.abs(waterLevels[current] - waterLevels[drain]) / Math.max(12.0, Math.hypot(x[current] - x[drain], z[current] - z[drain]) * this.scale);
                    double localRes = this.v3Hydrology
                        ? this.island.resistance(this.island.originX + x[current], (int)waterLevels[current], this.island.originZ + z[current], this.scale)
                        : 0.5;
                    double width = this.v3Hydrology
                        ? this.widthV3(flow[current], waterLevels[current], localGrade, localRes, mainInlet[current] < 0)
                        : this.width(flow[current], waterLevels[current]);
                    boolean mainStem = mainInlet[drain] == current;
                    if (!mainStem) {
                        double drainW = this.v3Hydrology
                            ? this.widthV3(flow[drain], waterLevels[drain], localGrade, localRes, false)
                            : this.width(flow[drain], waterLevels[drain]);
                        width = Math.min(width, drainW * 0.63);
                    }

                    double destinationWidth = receiving == null
                        ? (this.v3Hydrology ? this.widthV3(flow[drain], 63.0, 0.001, localRes, false) : this.width(flow[drain], 63.0))
                        : (this.v3Hydrology ? receiving.startWidth : receiving.width(0.0));
                    if (!mainStem) {
                        destinationWidth = Math.min(width * 1.15, destinationWidth);
                    }

                    Drainage.Direction chord = Drainage.Direction.between(x[current], z[current], x[drain], z[drain]);
                    Drainage.Direction exit = tangents[current].forReach(chord, false);
                    Drainage.Direction entry = tangents[drain].forReach(chord, !mainStem);
                    long reachSeed = TerrainNoise.hash(island.seed + 520L, current, drain);
                    double depth = this.v3Hydrology
                        ? this.channelCutV3(flow[current], localGrade)
                        : this.channelCut(flow[current]);
                    double ceiling = trunk ? plan.ceilings()[current] : Double.POSITIVE_INFINITY;
                    boolean spring = mainInlet[current] < 0;
                    RiverReach reach = new RiverReach(
                        x[current],
                        z[current],
                        x[drain],
                        z[drain],
                        exit.x * exit.length,
                        exit.z * exit.length,
                        entry.x * entry.length,
                        entry.z * entry.length,
                        width,
                        destinationWidth,
                        spring,
                        island,
                        settings,
                        this.scale,
                        flow[current],
                        reachSeed,
                        outlet,
                        outletBed,
                        depth,
                        sinuosity,
                        ceiling
                    );
                    if (!reach.routed()) {
                        double dx = chord.x * chord.length;
                        double dz = chord.z * chord.length;
                        reach = new RiverReach(
                            x[current],
                            z[current],
                            x[drain],
                            z[drain],
                            dx,
                            dz,
                            dx,
                            dz,
                            width,
                            destinationWidth,
                            spring,
                            island,
                            settings,
                            this.scale,
                            flow[current],
                            reachSeed,
                            outlet,
                            outletBed,
                            depth,
                            0.0,
                            ceiling
                        );
                    }

                    if (!reach.routed() && trunk) {
                        double narrow = Math.min(width, 10.0 / this.scale);
                        double dx = chord.x * chord.length;
                        double dz = chord.z * chord.length;
                        reach = new RiverReach(
                            x[current],
                            z[current],
                            x[drain],
                            z[drain],
                            dx,
                            dz,
                            dx,
                            dz,
                            narrow,
                            Math.min(destinationWidth, narrow * 1.35),
                            spring,
                            island,
                            settings,
                            this.scale,
                            flow[current],
                            reachSeed,
                            outlet,
                            outletBed,
                            depth,
                            0.0,
                            ceiling
                        );
                    }

                    if (reach.routed()) {
                        if (distanceFromMouth != null) {
                            double available = maxLength == 0.0 ? Double.POSITIVE_INFINITY : maxLength - distanceFromMouth[drain];
                            double length = maxLength == 0.0 ? reach.approxLengthBlocks() : reach.limitLength(available, this.scale);
                            distanceFromMouth[current] = distanceFromMouth[drain] + length;
                            if (maxLength > 0.0 && reach.start() > 0.0) {
                                distanceFromMouth[current] = maxLength;
                            }
                        }

                        segments[current] = reach;
                    }
                }
            }

            if (plan != null) {
                keepLongBasins(segments, plan.outlets(), distanceFromMouth, minLength);
            } else if (this.v3Hydrology) {
                keepCoastalAndViableBasinsV3(segments, raw, downstream, distanceFromMouth);
            }

            for (int i = 0; i < segments.length; i++) {
                if (segments[i] != null) {
                    int d = downstream[i];
                    segments[i].setConnectsDownstream(d >= 0 && segments[d] != null);
                }
            }

            this.indexedSegments = Arrays.stream(segments).filter(segment -> segment != null).toArray(RiverReach[]::new);
            this.index = this.indexedSegments.length == 0 ? null : this.index(0, this.indexedSegments.length, true);
            this.checkWaterfallClearance();
            List<LakeBasins.Basin> solvedLakes = RiverNetwork.solve(island, settings, segments, downstream, lakeSurvey, this);
            if (this.v3Hydrology && !solvedLakes.isEmpty()) {
                solvedLakes = this.applyLakeInflowsV3(solvedLakes, segments, downstream);
            }
            this.lakes = lakeSurvey.index(island, solvedLakes);

            for (int i = 0; i < segments.length; i++) {
                if (segments[i] != null && downstream[i] >= 0 && downstream[downstream[i]] < 0) {
                    segments[i].delta = RiverDelta.survey(island, segments[i], this.scale, this.v3Hydrology);
                }
            }

            if (EstuaryRelief.enabled(settings)) {
                ArrayList<EstuaryRelief.Plan> plans = new ArrayList<>();

                for (RiverReach reach : this.indexedSegments) {
                    if (reach.delta != null) {
                        EstuaryRelief.Plan estuaryPlan = EstuaryRelief.survey(island, reach.delta, settings);
                        if (estuaryPlan != null) {
                            plans.add(estuaryPlan);
                        }
                    }
                }

                this.estuaries = List.copyOf(plans);
            } else {
                this.estuaries = List.of();
            }

            this.oxbows = RiverOxbow.survey(island, this.indexedSegments, this, this.scale, this.outer, this.v3Hydrology);
            List<Drainage.SourcePoint> buried = new ArrayList<>();

            for (RiverReach reach : this.indexedSegments) {
                if (reach.isHeadwater()) {
                    double t0 = reach.start();
                    double hx = reach.x(t0);
                    double hz = reach.z(t0);
                    double waterY = reach.water(t0);
                    double worldX = island.originX + hx;
                    double worldZ = island.originZ + hz;
                    double rawH = island.height(worldX, worldZ);
                    boolean insideLake = false;

                    for (LakeBasins.Basin basin : this.lakes.basins()) {
                        LakeBasins.Sample bs = basin.sample(worldX, worldZ, rawH);
                        if (bs.interior() && (!this.v3Hydrology || bs.bed() < bs.waterLevel())) {
                            insideLake = true;
                            break;
                        }
                    }

                    if (!insideLake && (!this.v3Hydrology || (int)Math.floor(waterY + 1.0E-8) > 63)) {
                        double overburden = rawH - waterY;
                        boolean buriedByOverburden = this.v3Hydrology
                            ? forcedTunnel(true, reach.width(t0) * this.scale, overburden, island.mountainValley(worldX, worldZ), this.ultraWideRivers()) > 0.2
                            : overburden > 36.0;
                        if (reach.tunnel(t0) > 0.2 || buriedByOverburden) {
                            double dx = reach.directionX(t0);
                            double dz = reach.directionZ(t0);
                            double len = Math.max(1.0E-6, Math.hypot(dx, dz));
                            buried.add(new Drainage.SourcePoint(hx, hz, (int)Math.floor(waterY + 1.0E-8), dx / len, dz / len));
                        }
                    }
                }
            }

            this.undergroundSources = List.copyOf(buried);
            if (hydroEnabled) {
                RiverChute.SurveyResult chuteSurvey = RiverChute.survey(island, this.indexedSegments, this, this.scale, this.oxbows, this.v3Hydrology);
                this.chutes = chuteSurvey.chutes();
                this.chuteBuckets = this.buildChuteBuckets(this.chutes);
                this.chuteStats = chuteSurvey.stats();
                double moisture = TerrainNoise.clamp(settings.option(WorldOption.OROGRAPHIC_MOISTURE), 0.0, 1.0);
                this.deferredRunoff = settings.islandProfile() > 0 && moisture > 0.0 && orographicMoisture != null
                    ? new DeferredRunoff(
                        this.side, spacing, island.originX, island.originZ, moisture, gridX, gridZ, downstream, order, visited, basePrecip, flow
                    )
                    : null;
                this.hydroFields = this.buildHydroFields(
                    spacing,
                    gridX,
                    gridZ,
                    raw,
                    downstream,
                    order,
                    visited,
                    segments,
                    basePrecip,
                    flow,
                    settings,
                    this.deferredRunoff == null ? orographicMoisture : null
                );
                RockMix[] rockMixGrid = OreProspecting.propagate(island, settings, this.scale, gridX, gridZ, raw, flow, downstream, order, visited, segments);
                this.reachRockMix = this.mapReachRockMix(segments, rockMixGrid);
                this.confluences = this.buildConfluences(segments, downstream, mainInlet, flow, rockMixGrid);
            } else {
                this.chutes = List.of();
                this.chuteBuckets = null;
                this.chuteStats = RiverChute.SurveyStats.EMPTY;
                this.hydroFields = null;
                this.deferredRunoff = null;
                this.reachRockMix = null;
                this.confluences = List.of();
            }

            if (this.riverRework) {
                for (RiverReach reach : this.indexedSegments) {
                    reach.morphology = new RiverMorphology(reach, island, settings);
                }
            }
            if (this.riverRework && hydroEnabled) {
                List<MiniSubRiver> tracedMinis = new ArrayList<>();
                this.miniBuckets = this.v3Hydrology
                    ? MiniSubRiver.buildBucketsV3(island, this.indexedSegments, this, this.lakes, this.scale, tracedMinis)
                    : MiniSubRiver.buildBuckets(island, this.indexedSegments, this, this.lakes, this.scale, tracedMinis);
                this.miniSubRivers = List.copyOf(tracedMinis);
            } else {
                this.miniSubRivers = List.of();
                this.miniBuckets = null;
            }
            this.hydrologyGraph = this.v3Hydrology
                ? this.buildHydrologyGraphV3(segments, downstream, mainInlet, flow, x, z, raw)
                : HydrologyGraph.EMPTY;
        } else {
            this.oxbows = List.of();
            this.estuaries = List.of();
            this.chutes = List.of();
            this.chuteBuckets = null;
            this.chuteStats = RiverChute.SurveyStats.EMPTY;
            this.miniSubRivers = List.of();
            this.miniBuckets = null;
            this.hydrologyGraph = HydrologyGraph.EMPTY;
            this.indexedSegments = new RiverReach[0];
            this.index = null;
            this.lakes = lakeSurvey.index(island, lakeSurvey.survey(island));
            this.undergroundSources = List.of();
            this.hydroFields = null;
            this.deferredRunoff = null;
            this.reachRockMix = null;
            this.confluences = List.of();
        }
    }

    /**
     * Dendritic Priority-Flood (Barnes spill ordering + First-Passage Percolation inside closed
     * depressions + steepest-descent relaxation on slopes). Eliminates the parallel 45-degree
     * diagonal comb artifact caused by unweighted +0.04 D8 flooding with row-major tie-breaks,
     * while preserving strict monotonicity of {@code floor} and deterministic topological {@code order}.
     */
    private static int floodDendritic(
        long seed, int side, double spacing, double[] x, double[] z, double[] raw,
        double[] floor, int[] downstream, int[] order
    ) {
        return floodDendritic(seed, side, spacing, x, z, raw, floor, downstream, order, 3.5);
    }

    private static int floodDendritic(
        long seed, int side, double spacing, double[] x, double[] z, double[] raw,
        double[] floor, int[] downstream, int[] order, double perturbAmp
    ) {
        int cells = side * side;
        double invSpacing = 1.0 / Math.max(1.0, spacing);
        double[] routingRaw = new double[cells];
        double[] costWeight = new double[cells];
        long[] tie = new long[cells];
        double[] bestSpill = new double[cells];
        double[] bestDist = new double[cells];
        boolean[] settled = new boolean[cells];
        Arrays.fill(floor, Double.POSITIVE_INFINITY);
        Arrays.fill(bestSpill, Double.POSITIVE_INFINITY);
        Arrays.fill(bestDist, Double.POSITIVE_INFINITY);

        int cap = Math.max(64, cells * 2);
        int[] heapNode = new int[cap];
        double[] heapSpill = new double[cap];
        double[] heapDist = new double[cap];
        int heapSize = 0;

        for (int idx = 0; idx < cells; idx++) {
            double wx = x[idx];
            double wz = z[idx];
            double r = raw[idx];
            tie[idx] = TerrainNoise.mix(seed + 457L ^ (long) idx * 0x9E3779B97F4A7C15L);
            if (r <= 62.0) {
                routingRaw[idx] = r;
                costWeight[idx] = 1.0;
                bestSpill[idx] = r;
                bestDist[idx] = 0.0;
                int p = heapSize++;
                if (heapSize > heapNode.length) {
                    int nextCap = heapNode.length << 1;
                    heapNode = Arrays.copyOf(heapNode, nextCap);
                    heapSpill = Arrays.copyOf(heapSpill, nextCap);
                    heapDist = Arrays.copyOf(heapDist, nextCap);
                }
                heapNode[p] = idx;
                heapSpill[p] = r;
                heapDist[p] = 0.0;
                while (p > 0) {
                    int parent = (p - 1) >>> 1;
                    if (heapLess(heapSpill[p], heapDist[p], tie[heapNode[p]], heapSpill[parent], heapDist[parent], tie[heapNode[parent]])) {
                        int tn = heapNode[p]; heapNode[p] = heapNode[parent]; heapNode[parent] = tn;
                        double ts = heapSpill[p]; heapSpill[p] = heapSpill[parent]; heapSpill[parent] = ts;
                        double td = heapDist[p]; heapDist[p] = heapDist[parent]; heapDist[parent] = td;
                        p = parent;
                    } else {
                        break;
                    }
                }
            } else {
                // Coherent zero-contour valley filaments steer flooded depressions into single curving trunks
                // with perpendicular converging tributaries instead of parallel comb lines.
                double valley = Math.abs(TerrainNoise.simplex(seed + 431L, wx, wz, spacing * 5.8));
                double valley2 = Math.abs(TerrainNoise.simplex(seed + 439L, wx, wz, spacing * 2.9));
                double detail = 0.5 + 0.5 * TerrainNoise.simplex(seed + 437L, wx, wz, spacing * 1.9);
                double relief = Math.min(1.6, Math.max(0.0, r - 62.0) * 0.012);
                double v = 0.72 * valley + 0.28 * valley2;
                costWeight[idx] = 0.12 + 2.1 * v * v + 0.45 * detail + relief;
                // Gentle perturbation breaks parallel ties on nearly planar slopes without
                // moving rivers across real ridges/mountains (raw elevation is unchanged).
                double perturb = perturbAmp * TerrainNoise.simplex(seed + 449L, wx, wz, spacing * 4.8);
                routingRaw[idx] = Math.max(62.05, r + perturb);
            }
        }

        int visited = 0;
        while (heapSize > 0) {
            int current = heapNode[0];
            double curSpill = heapSpill[0];
            double curDist = heapDist[0];
            heapSize--;
            if (heapSize > 0) {
                heapNode[0] = heapNode[heapSize];
                heapSpill[0] = heapSpill[heapSize];
                heapDist[0] = heapDist[heapSize];
                int p = 0;
                while (true) {
                    int left = (p << 1) + 1;
                    if (left >= heapSize) break;
                    int right = left + 1;
                    int best = (right < heapSize && heapLess(
                        heapSpill[right], heapDist[right], tie[heapNode[right]],
                        heapSpill[left], heapDist[left], tie[heapNode[left]])) ? right : left;
                    if (heapLess(heapSpill[best], heapDist[best], tie[heapNode[best]], heapSpill[p], heapDist[p], tie[heapNode[p]])) {
                        int tn = heapNode[p]; heapNode[p] = heapNode[best]; heapNode[best] = tn;
                        double ts = heapSpill[p]; heapSpill[p] = heapSpill[best]; heapSpill[best] = ts;
                        double td = heapDist[p]; heapDist[p] = heapDist[best]; heapDist[best] = td;
                        p = best;
                    } else {
                        break;
                    }
                }
            }
            if (settled[current] || curSpill != bestSpill[current] || curDist != bestDist[current]) {
                continue;
            }
            settled[current] = true;
            order[visited++] = current;
            int drain = downstream[current];
            floor[current] = drain < 0 ? raw[current] : Math.max(raw[current], floor[drain] + 0.04);

            int i = current % side;
            int j = current / side;
            double cx = x[current];
            double cz = z[current];
            for (int dz = -1; dz <= 1; dz++) {
                int nj = j + dz;
                if (nj < 0 || nj >= side) continue;
                for (int dx = -1; dx <= 1; dx++) {
                    if (dx == 0 && dz == 0) continue;
                    int ni = i + dx;
                    if (ni < 0 || ni >= side) continue;
                    int next = nj * side + ni;
                    if (settled[next]) continue;

                    double stepDist = Math.max(0.25, Math.hypot(x[next] - cx, z[next] - cz) * invSpacing);
                    double nr = routingRaw[next];
                    double candSpill;
                    double candDist;
                    if (nr > curSpill) {
                        // Unfilled slope: keep spill at nr and pick steepest-descent neighbor via inverse slope.
                        candSpill = nr;
                        double dh = Math.max(0.05, nr - Math.min(curSpill, routingRaw[current]));
                        candDist = stepDist / dh;
                    } else {
                        // Closed depression: advance via jittered Euclidean First-Passage Percolation so
                        // flow converges along winding low-cost valley filaments instead of L-inf comb lines.
                        candSpill = curSpill;
                        double edgeCost = stepDist * costWeight[next];
                        double baseDist = curDist;
                        // When entering a depression from a saddle (curSpill > routingRaw[current] is false),
                        // reset base distance to 0 so the spill saddle itself is the FPP root.
                        if (routingRaw[current] >= curSpill) {
                            baseDist = 0.0;
                        }
                        candDist = baseDist + Math.max(1.0E-4, edgeCost);
                    }

                    if (candSpill < bestSpill[next] || (candSpill == bestSpill[next] && candDist < bestDist[next])) {
                        bestSpill[next] = candSpill;
                        bestDist[next] = candDist;
                        downstream[next] = current;
                        if (heapSize == heapNode.length) {
                            int nextCap = heapNode.length << 1;
                            heapNode = Arrays.copyOf(heapNode, nextCap);
                            heapSpill = Arrays.copyOf(heapSpill, nextCap);
                            heapDist = Arrays.copyOf(heapDist, nextCap);
                        }
                        int p = heapSize++;
                        heapNode[p] = next;
                        heapSpill[p] = candSpill;
                        heapDist[p] = candDist;
                        while (p > 0) {
                            int parent = (p - 1) >>> 1;
                            if (heapLess(heapSpill[p], heapDist[p], tie[heapNode[p]], heapSpill[parent], heapDist[parent], tie[heapNode[parent]])) {
                                int tn = heapNode[p]; heapNode[p] = heapNode[parent]; heapNode[parent] = tn;
                                double ts = heapSpill[p]; heapSpill[p] = heapSpill[parent]; heapSpill[parent] = ts;
                                double td = heapDist[p]; heapDist[p] = heapDist[parent]; heapDist[parent] = td;
                                p = parent;
                            } else {
                                break;
                            }
                        }
                    }
                }
            }
        }
        return visited;
    }

    private static boolean heapLess(double s1, double d1, long t1, double s2, double d2, long t2) {
        if (s1 != s2) return s1 < s2;
        if (d1 != d2) return d1 < d2;
        return Long.compareUnsigned(t1, t2) < 0;
    }

    private void extendMainStem(double[] x, double[] z, double[] raw, double[] floor, int[] order, int visited, int[] downstream, double minimum) {
        double[] distances = new double[this.cells];
        int tip = -1;

        for (int k = 0; k < visited; k++) {
            int current = order[k];
            int next = downstream[current];
            if (next >= 0) {
                distances[current] = distances[next] + Math.hypot(x[current] - x[next], z[current] - z[next]) * this.scale;
                if (tip < 0 || distances[current] > distances[tip]) {
                    tip = current;
                }
            }
        }

        if (tip >= 0 && !(distances[tip] >= minimum * 1.04)) {
            boolean[] used = new boolean[this.cells];

            for (int current = tip; current >= 0; current = downstream[current]) {
                used[current] = true;
            }

            int[] extension = new int[this.cells];
            int[] longest = new int[this.cells];
            int longestCount = 0;
            double longestLength = distances[tip];
            double target = minimum * 1.3;

            for (int attempt = 0; attempt < 18 && longestLength < target; attempt++) {
                int current = tip;
                int count = 0;
                double length = distances[tip];
                long course = TerrainNoise.mix(this.island.seed + 819L + attempt);

                while (length < target) {
                    int next = this.nextCourseNode(current, x, z, raw, floor, used, course, attempt);
                    if (next < 0) {
                        break;
                    }

                    used[next] = true;
                    extension[count++] = next;
                    length += Math.hypot(x[current] - x[next], z[current] - z[next]) * this.scale;
                    current = next;
                }

                if (length > longestLength) {
                    longestLength = length;
                    longestCount = count;
                    System.arraycopy(extension, 0, longest, 0, count);
                }

                for (int i = 0; i < count; i++) {
                    used[extension[i]] = false;
                }
            }

            if (longestCount != 0) {
                for (int i = 0; i < longestCount; i++) {
                    downstream[longest[i]] = tip;
                    tip = longest[i];
                }

                this.reorderDrainage(raw, floor, order, visited, downstream);
            }
        }
    }

    private int nextCourseNode(int tip, double[] x, double[] z, double[] raw, double[] floor, boolean[] used, long course, int attempt) {
        int best = -1;
        double bestScore = Double.NEGATIVE_INFINITY;
        int col = tip % this.side;
        int row = tip / this.side;

        for (int j = Math.max(0, row - 1); j <= Math.min(this.side - 1, row + 1); j++) {
            for (int i = Math.max(0, col - 1); i <= Math.min(this.side - 1, col + 1); i++) {
                int next = this.index(i, j);
                if (!used[next] && !(raw[next] <= 63.75) && Double.isFinite(floor[next])) {
                    double score = Math.hypot(x[tip] - x[next], z[tip] - z[next]) * (attempt % 2 == 0 ? 0.72 : 0.22)
                        - Math.max(0.0, raw[next] - raw[tip]) * (attempt % 3 == 0 ? 1.65 : 0.48)
                        + (35 + 13 * attempt) * TerrainNoise.signed(TerrainNoise.hash(course, tip, next));
                    if (score > bestScore) {
                        bestScore = score;
                        best = next;
                    }
                }
            }
        }

        return best;
    }

    private void reorderDrainage(double[] raw, double[] floor, int[] order, int visited, int[] downstream) {
        int[] first = new int[this.cells];
        int[] siblings = new int[this.cells];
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

    private static boolean active(int i, double[] flow, double sourceFlow, Drainage.TrunkPlan plan) {
        return flow[i] >= sourceFlow || plan != null && plan.promoted()[i];
    }

    private static boolean preferredInlet(int candidate, int previous, double[] flow, Drainage.TrunkPlan plan) {
        if (previous < 0) {
            return true;
        } else {
            return plan != null && plan.promoted()[candidate] != plan.promoted()[previous] ? plan.promoted()[candidate] : flow[candidate] > flow[previous];
        }
    }

    private Drainage.TrunkPlan planTrunks(double[] x, double[] z, double[] raw, int[] order, int visited, int[] downstream, double wanted) {
        int[] outlets = new int[this.cells];
        int[] sources = new int[this.cells];
        Arrays.fill(sources, -1);
        double[] distance = new double[this.cells];
        double[] ceilings = new double[this.cells];
        Arrays.fill(ceilings, Double.POSITIVE_INFINITY);
        double longest = 0.0;

        for (int k = 0; k < visited; k++) {
            int node = order[k];
            int parent = downstream[node];
            if (parent < 0) {
                outlets[node] = node;
            } else {
                int mouth = outlets[parent];
                outlets[node] = mouth;
                distance[node] = distance[parent] + Math.hypot(x[node] - x[parent], z[node] - z[parent]) * this.scale;
                if (sources[mouth] < 0 || distance[node] > distance[sources[mouth]]) {
                    sources[mouth] = node;
                }

                longest = Math.max(longest, distance[node]);
            }
        }

        double threshold = Math.min(wanted * 0.86, longest * 0.88);
        boolean[] promoted = new boolean[this.cells];
        boolean[] mouths = new boolean[this.cells];

        for (int mouth = 0; mouth < this.cells; mouth++) {
            int node = sources[mouth];
            if (node >= 0 && !(distance[node] < threshold)) {
                mouths[mouth] = true;
                double lowGround = Double.POSITIVE_INFINITY;

                while (downstream[node] >= 0) {
                    promoted[node] = true;
                    int parent = downstream[node];
                    lowGround = Math.max(63.0, Math.min(lowGround, raw[node] - 4.5));
                    ceilings[parent] = lowGround;
                    node = parent;
                }
            }
        }

        return new Drainage.TrunkPlan(outlets, mouths, promoted, ceilings);
    }

    private static void keepLongBasins(RiverReach[] segments, int[] outlets, double[] distance, double wanted) {
        double[] longest = new double[segments.length];
        int bestMouth = -1;

        for (int i = 0; i < segments.length; i++) {
            if (segments[i] != null) {
                int mouth = outlets[i];
                longest[mouth] = Math.max(longest[mouth], distance[i]);
                if (bestMouth < 0 || longest[mouth] > longest[bestMouth]) {
                    bestMouth = mouth;
                }
            }
        }

        if (bestMouth >= 0) {
            for (int i = 0; i < segments.length; i++) {
                if (segments[i] != null) {
                    int mouth = outlets[i];
                    if (mouth != bestMouth && longest[mouth] + 0.001 < wanted) {
                        segments[i] = null;
                    }
                }
            }
        }
    }

    /** v3+: keeps short/medium coastal rivers (>=1400 blk) and viable inland trunks (>=2800 blk) instead of pruning all basins below 10000 blk. */
    private static void keepCoastalAndViableBasinsV3(RiverReach[] segments, double[] raw, int[] downstream, double[] distanceFromMouth) {
        int[] outlets = new int[segments.length];
        Arrays.fill(outlets, -1);
        double[] longest = new double[segments.length];
        for (int i = 0; i < segments.length; i++) {
            if (segments[i] == null) continue;
            int cur = i;
            int guard = 0;
            while (downstream[cur] >= 0 && guard++ < segments.length) {
                cur = downstream[cur];
            }
            outlets[i] = cur;
            double d = distanceFromMouth != null ? distanceFromMouth[i] : segments[i].approxLengthBlocks();
            if (d > longest[cur]) longest[cur] = d;
        }
        for (int i = 0; i < segments.length; i++) {
            if (segments[i] == null) continue;
            int mouth = outlets[i];
            boolean coastal = raw[mouth] <= 63.5;
            double minKeep = coastal ? 1400.0 : 2800.0;
            if (longest[mouth] < minKeep) {
                segments[i] = null;
            }
        }
    }

    private double widthV3(double flow, double waterHeight, double grade, double resistance, boolean isHeadwater) {
        double userMaxBlocks = Math.max(4.0, 2.0 * this.maximumWidth * this.scale);
        double userScale = TerrainNoise.clamp(userMaxBlocks / 250.0, 0.25, 12.0);
        double q = Math.max(1.0, flow);
        double baseBlocks = 2.35 * Math.pow(q, 0.50);
        double slopeMod = TerrainNoise.lerp(1.0, 0.78, TerrainNoise.smoother(0.015, 0.08, grade));
        double rockMod = TerrainNoise.lerp(1.0, 0.88, TerrainNoise.smoother(0.45, 0.85, resistance));
        double alluvial = isHeadwater
            ? 1.0
            : TerrainNoise.lerp(1.0, 1.38, (1.0 - TerrainNoise.smoother(0.001, 0.006, grade)) * TerrainNoise.smoother(140.0, 850.0, q));
        double lowCap = isHeadwater ? 4.8 : 6.0;
        double blocks = TerrainNoise.clamp(baseBlocks * slopeMod * rockMod * alluvial * userScale, lowCap, userMaxBlocks);
        return Math.max(Math.ulp(1.0), 0.5 * blocks / this.scale);
    }

    private double channelCutV3(double flow, double grade) {
        double q = Math.max(1.0, flow);
        double depthScale = Math.max(0.25, this.maximumDepth / 22.0);
        double slopeDepth = TerrainNoise.lerp(1.0, 1.15, TerrainNoise.smoother(0.015, 0.08, grade));
        double d = 1.20 * Math.pow(q / 8.0, 0.38) * depthScale * slopeDepth;
        return TerrainNoise.clamp(d, Math.max(1.35, this.minimumDepth * 0.68), this.maximumDepth);
    }

    private List<LakeBasins.Basin> applyLakeInflowsV3(
        List<LakeBasins.Basin> solvedLakes, RiverReach[] segments, int[] downstream
    ) {
        if (solvedLakes.isEmpty() || segments.length == 0) {
            return solvedLakes;
        }
        double margin = 12.5 / this.scale;
        boolean[] enters = new boolean[segments.length];
        List<LakeBasins.Basin> updated = new ArrayList<>(solvedLakes.size());
        for (int bIdx = 0; bIdx < solvedLakes.size(); bIdx++) {
            LakeBasins.Basin basin = solvedLakes.get(bIdx);
            LakeBasins.Balance balance = basin.balance();
            if (balance == null) {
                updated.add(basin);
                continue;
            }
            LakeBasins.Shape shape = basin.shape();
            double cx = shape.x() - this.island.originX;
            double cz = shape.z() - this.island.originZ;
            double reach = shape.reach();
            Arrays.fill(enters, false);
            boolean anyEntered = false;
            for (int cell = 0; cell < segments.length; cell++) {
                RiverReach r = segments[cell];
                if (r == null || !Double.isFinite(r.flow) || r.flow <= 0.0) {
                    continue;
                }
                double rad = reach + Math.max(r.startWidth, r.endWidth) + margin;
                if (cx + rad < r.minX || cx - rad > r.maxX || cz + rad < r.minZ || cz - rad > r.maxZ) {
                    continue;
                }
                double tStart = r.start();
                double sx = this.island.originX + r.x(tStart);
                double sz = this.island.originZ + r.z(tStart);
                // Count only reaches entering from outside the basin (avoids double-counting
                // interior segments or counting a lake's own outgoing/headwater outlets as inflow).
                if (shape.radiusAt(sx, sz) <= 1.05) {
                    continue;
                }
                for (int s = 1; s <= 4; s++) {
                    double t = TerrainNoise.lerp(tStart, 1.0, s * 0.25);
                    if (r.tunnel(t) > 0.45) {
                        continue;
                    }
                    double wx = this.island.originX + r.x(t);
                    double wz = this.island.originZ + r.z(t);
                    if (shape.radiusAt(wx, wz) <= 1.05 && r.water(t) >= basin.water() - 1.5) {
                        enters[cell] = true;
                        anyEntered = true;
                        break;
                    }
                }
            }
            double inflow = 0.0;
            if (anyEntered) {
                for (int cell = 0; cell < segments.length; cell++) {
                    if (!enters[cell]) {
                        continue;
                    }
                    // If a reach grazes an indented organic bay, exits, and its downstream continuation
                    // re-enters the same basin, skip the upstream graze so the river isn't double-counted.
                    int d = downstream[cell];
                    if (d >= 0 && d < enters.length && enters[d]) {
                        continue;
                    }
                    inflow += segments[cell].flow;
                }
            }
            updated.add(inflow > 0.0 ? basin.withMetadata(basin.id(), basin.tier(), balance.withInflow(inflow)) : basin);
        }
        return updated;
    }

    private HydrologyGraph buildHydrologyGraphV3(
        RiverReach[] segments, int[] downstream, int[] mainInlet, double[] flow, double[] x, double[] z, double[] raw
    ) {
        int[] inCount = new int[this.cells];
        boolean[] usedCell = new boolean[this.cells];
        for (int i = 0; i < this.cells; i++) {
            if (segments[i] == null) continue;
            usedCell[i] = true;
            int d = downstream[i];
            if (d >= 0) {
                usedCell[d] = true;
                inCount[d]++;
            }
        }
        int[] nodeIds = new int[this.cells];
        Arrays.fill(nodeIds, -1);
        double[] edgeIn = new double[this.cells];
        double[] edgeOut = new double[this.cells];
        for (int i = 0; i < this.cells; i++) {
            if (segments[i] == null) continue;
            int d = downstream[i];
            if (d >= 0) {
                edgeOut[i] += flow[i];
                edgeIn[d] += flow[i];
            }
        }
        List<HydrologyGraph.Node> nodes = new ArrayList<>();
        List<HydrologyGraph.Edge> edges = new ArrayList<>();
        for (int i = 0; i < this.cells; i++) {
            if (!usedCell[i]) continue;
            HydrologyGraph.NodeKind kind;
            if (downstream[i] < 0 || raw[i] <= 63.5 && segments[i] == null) {
                kind = HydrologyGraph.NodeKind.MOUTH;
            } else if (inCount[i] == 0) {
                kind = HydrologyGraph.NodeKind.HEADWATER;
            } else {
                kind = HydrologyGraph.NodeKind.CONFLUENCE;
            }
            double wy = segments[i] != null ? segments[i].water(segments[i].start()) : 63.0;
            double localGain = Math.max(0.0, edgeOut[i] - edgeIn[i]);
            double loss = Math.max(0.0, edgeIn[i] - edgeOut[i]);
            nodeIds[i] = nodes.size();
            nodes.add(new HydrologyGraph.Node(
                nodeIds[i], kind, x[i], z[i], wy, localGain, loss, edgeIn[i], edgeOut[i],
                TerrainNoise.hash(this.island.seed ^ 0x517CC1B727220A95L, i, 0)
            ));
        }
        for (int i = 0; i < this.cells; i++) {
            RiverReach r = segments[i];
            int d = downstream[i];
            if (r == null || d < 0 || nodeIds[i] < 0 || nodeIds[d] < 0) continue;
            HydrologyGraph.EdgeKind ek = (mainInlet[d] == i) ? HydrologyGraph.EdgeKind.MAIN : HydrologyGraph.EdgeKind.TRIBUTARY;
            edges.add(new HydrologyGraph.Edge(
                edges.size(), ek, nodeIds[i], nodeIds[d], flow[i],
                r.width(r.start()) * 2.0 * this.scale, r.width(1.0) * 2.0 * this.scale,
                Math.max(0.1, r.water(r.start()) - r.bed(r.start())), Math.max(0.1, r.water(1.0) - r.bed(1.0)),
                r.water(r.start()), r.water(1.0), r.approxLengthBlocks(), r.morphologySeed()
            ));
        }
        // Add lake nodes from surveyed lake hierarchy.
        for (LakeBasins.Basin b : this.lakes.basins()) {
            boolean endorheic = b.balance() != null && b.balance().endorheic();
            double gain = b.balance() == null ? 0.0 : b.balance().precipQ() + b.balance().snowmeltQ() + b.balance().groundwaterQ();
            double loss = b.balance() == null ? 0.0 : b.balance().evapLossQ() + b.balance().infiltrationLossQ();
            double outQ = b.balance() == null ? 0.0 : b.balance().outflowQ();
            nodes.add(new HydrologyGraph.Node(
                nodes.size(), endorheic ? HydrologyGraph.NodeKind.ENDORHEIC : HydrologyGraph.NodeKind.LAKE,
                b.shape().x() - this.island.originX, b.shape().z() - this.island.originZ, b.water(),
                gain, loss, b.balance() == null ? 0.0 : b.balance().inflowQ(), outQ, b.id()
            ));
        }
        // Add MiniSubRiver streams as balanced typed edges connected into the primary graph nodes where valid.
        if (!this.miniSubRivers.isEmpty()) {
            java.util.Map<Long, List<MiniSubRiver>> byStream = new java.util.LinkedHashMap<>();
            for (MiniSubRiver ms : this.miniSubRivers) {
                byStream.computeIfAbsent(ms.streamSeed, __ -> new ArrayList<>()).add(ms);
            }
            for (var entry : byStream.entrySet()) {
                List<MiniSubRiver> list = entry.getValue();
                MiniSubRiver first = list.getFirst();
                MiniSubRiver last = list.getLast();
                double totalLen = 0.0;
                for (MiniSubRiver s : list) totalLen += Math.hypot(s.dx, s.dz) * this.scale;
                double q = Math.max(0.1, first.dischargeQ);
                int fromId = nodes.size();
                nodes.add(new HydrologyGraph.Node(
                    fromId,
                    first.kind == MiniSubRiver.Kind.DISTRIBUTARY ? HydrologyGraph.NodeKind.BIFURCATION : HydrologyGraph.NodeKind.HEADWATER,
                    first.x0, first.z0, first.water0, q, 0.0, 0.0, q, first.streamSeed
                ));
                int toId = nodes.size();
                nodes.add(new HydrologyGraph.Node(
                    toId,
                    HydrologyGraph.NodeKind.MOUTH,
                    last.x1, last.z1, last.water1, 0.0, q, q, 0.0, TerrainNoise.mix(first.streamSeed + 1L)
                ));
                HydrologyGraph.EdgeKind ek = switch (first.kind) {
                    case DISTRIBUTARY -> HydrologyGraph.EdgeKind.DISTRIBUTARY;
                    case TRIBUTARY -> HydrologyGraph.EdgeKind.TRIBUTARY;
                    case MINI_CHANNEL -> HydrologyGraph.EdgeKind.MINI_CHANNEL;
                };
                edges.add(new HydrologyGraph.Edge(
                    edges.size(), ek, fromId, toId, q,
                    first.halfWidth0 * 2.0 * this.scale, last.halfWidth1 * 2.0 * this.scale,
                    first.depth0, last.depth1, first.water0, last.water1, totalLen, first.streamSeed
                ));
            }
        }
        return new HydrologyGraph(this.island.worldSeed, this.island.cellX, this.island.cellZ, this.scale, nodes, edges);
    }

    private void checkWaterfallClearance() {
        List<RiverReach> obstructed = new ArrayList<>();
        Drainage.Match match = new Drainage.Match();

        for (RiverReach reach : this.indexedSegments) {
            double lip = reach.waterfallSite();
            if (!(lip < 0.0)) {
                match.reset();
                this.find(this.index, match, reach.x(lip), reach.z(lip));
                if (match.reach != reach || match.competitor > match.score * 0.55) {
                    obstructed.add(reach);
                }
            }
        }

        obstructed.forEach(RiverReach::convertToRapids);
    }

    private void shapeCenterline(
        double[] x,
        double[] z,
        double[] water,
        double[] flow,
        int[] downstream,
        int[] mainInlet,
        double sourceFlow,
        Drainage.TrunkPlan plan,
        double sinuosity,
        int passes
    ) {
        double[] adjustedX = (double[])x.clone();
        double[] adjustedZ = (double[])z.clone();

        for (int pass = 0; pass < passes; pass++) {
            for (int i = 0; i < this.cells; i++) {
                int previous = mainInlet[i];
                int next = downstream[i];
                if (previous >= 0 && next >= 0 && downstream[next] >= 0 && active(i, flow, sourceFlow, plan)) {
                    adjustedX[i] = TerrainNoise.lerp(x[i], (x[previous] + x[next]) * 0.5, 0.23);
                    adjustedZ[i] = TerrainNoise.lerp(z[i], (z[previous] + z[next]) * 0.5, 0.23);
                }
            }

            System.arraycopy(adjustedX, 0, x, 0, this.cells);
            System.arraycopy(adjustedZ, 0, z, 0, this.cells);
        }

        for (int i = 0; i < this.cells; i++) {
            int previous = mainInlet[i];
            int next = downstream[i];
            if (previous >= 0 && next >= 0 && downstream[next] >= 0 && active(i, flow, sourceFlow, plan)) {
                Drainage.Direction direction = Drainage.Direction.between(x[previous], z[previous], x[next], z[next]);
                double grade = (water[previous] - water[next]) / Math.max(18.0, direction.length * this.scale);
                double flat = 1.0 - TerrainNoise.smooth(0.018, 0.31, grade);
                double channelWidth = this.v3Hydrology
                    ? this.widthV3(flow[i], water[i], grade, 0.5, mainInlet[i] < 0)
                    : this.width(flow[i], water[i]);
                double wavelength = this.v3Hydrology
                    ? Math.clamp(channelWidth * 2.0 * this.scale * TerrainNoise.lerp(10.0, 14.0, TerrainNoise.unit(TerrainNoise.mix(this.island.seed + 516L + i))), 80.0, 1400.0) / this.scale
                    : 475.0 + 185.0 * TerrainNoise.unit(TerrainNoise.mix(this.island.seed + 516L));
                double resistance = this.island.resistance(this.island.originX + x[i], (int)water[i] - 3, this.island.originZ + z[i], this.scale);
                double amplitude = this.v3Hydrology
                    ? Math.min(130.0, sinuosity * TerrainNoise.lerp(8.0, Math.min(110.0, 28.0 + 1.15 * channelWidth * this.scale / 2.0), flat)) * TerrainNoise.lerp(1.0, 0.5, resistance)
                    : Math.min(94.0, sinuosity * TerrainNoise.lerp(7.0, Math.min(70.0, 27.0 + 0.61 * channelWidth), flat) * TerrainNoise.lerp(1.0, 0.5, resistance));
                double lateral = amplitude
                    * (
                        1.3 * TerrainNoise.noise(this.island.seed + 510L, x[i], z[i], wavelength)
                            + 0.4 * TerrainNoise.noise(this.island.seed + 512L, x[i], z[i], wavelength * 0.51)
                    );
                double coastal = TerrainNoise.lerp(0.6, 1.0, TerrainNoise.smooth(63.0, 68.0, water[i]));
                adjustedX[i] = x[i] - direction.z * lateral * coastal;
                adjustedZ[i] = z[i] + direction.x * lateral * coastal;
            }
        }

        System.arraycopy(adjustedX, 0, x, 0, this.cells);
        System.arraycopy(adjustedZ, 0, z, 0, this.cells);
    }

    private static Drainage.Direction tangent(double[] x, double[] z, int previous, int current, int next) {
        if (previous < 0) {
            return Drainage.Direction.between(x[current], z[current], x[next], z[next]);
        }

        Drainage.Direction incoming = Drainage.Direction.between(x[previous], z[previous], x[current], z[current]);
        if (next < 0) {
            return incoming;
        }

        Drainage.Direction outgoing = Drainage.Direction.between(x[current], z[current], x[next], z[next]);
        Drainage.Direction direction = Drainage.Direction.between(0.0, 0.0, incoming.x + outgoing.x, incoming.z + outgoing.z);
        return new Drainage.Direction(direction.x, direction.z, Math.min(incoming.length, outgoing.length) * 0.88);
    }

    RiverMorphology.Type riverTypeAt(double worldX, double worldZ, double surface) {
        if (this.riverRework && this.index != null) {
            Drainage.Match match = MATCH.get();
            match.reset();
            match.surface = surface;
            try {
                this.find(this.index, match, worldX - this.island.originX, worldZ - this.island.originZ);
                return match.wet && match.reach != null && match.reach.morphology != null ? match.reach.morphology.type(match.param) : null;
            } finally {
                match.reach = null;
            }
        } else {
            return null;
        }
    }

    static double forcedTunnelStart(double widthBlocks) {
        return forcedTunnelStart(widthBlocks, 0.0);
    }

    static double forcedTunnelStart(double widthBlocks, double mountainValley) {
        double base = TerrainNoise.lerp(22.0, 44.0, TerrainNoise.smoother(4.0, 16.0, widthBlocks));
        if (mountainValley <= 0.0) {
            return base;
        }
        return TerrainNoise.lerp(base, TerrainNoise.lerp(68.0, 96.0, TerrainNoise.smoother(4.0, 16.0, widthBlocks)),
            TerrainNoise.smoother(0.08, 0.42, mountainValley));
    }

    static double forcedTunnelEnd(double widthBlocks) {
        return forcedTunnelEnd(widthBlocks, 0.0);
    }

    static double forcedTunnelEnd(double widthBlocks, double mountainValley) {
        double base = TerrainNoise.lerp(30.0, 50.0, TerrainNoise.smoother(4.0, 16.0, widthBlocks));
        if (mountainValley <= 0.0) {
            return base;
        }
        return TerrainNoise.lerp(base, TerrainNoise.lerp(82.0, 112.0, TerrainNoise.smoother(4.0, 16.0, widthBlocks)),
            TerrainNoise.smoother(0.08, 0.42, mountainValley));
    }

    static double forcedTunnel(boolean v3, double widthBlocks, double overburden) {
        return forcedTunnel(v3, widthBlocks, overburden, 0.0, false);
    }

    static double forcedTunnel(boolean v3, double widthBlocks, double overburden, double mountainValley) {
        return forcedTunnel(v3, widthBlocks, overburden, mountainValley, false);
    }

    static double forcedTunnel(boolean v3, double widthBlocks, double overburden, double mountainValley, boolean ultraWideRivers) {
        if (!v3) {
            return TerrainNoise.smoother(36.0, 48.0, overburden);
        }
        double widthFade = ultraWideRivers ? (1.0 - TerrainNoise.smoother(28.0, 56.0, widthBlocks)) : 1.0;
        if (widthFade <= 0.0) {
            return 0.0;
        }
        return widthFade * TerrainNoise.smoother(forcedTunnelStart(widthBlocks, mountainValley), forcedTunnelEnd(widthBlocks, mountainValley), overburden);
    }

    private boolean ultraWideRivers() {
        return this.maximumWidth * 2.0 * this.scale > 260.0;
    }

    private double carveFadeForOverburden(double surface, double water, double widthBlocks, double mountainValley) {
        if (Double.isNaN(surface)) {
            return 1.0;
        }
        double overburden = surface - water;
        if (!this.v3Hydrology) {
            return overburden >= 48.0 ? 0.0 : 1.0;
        }
        return 1.0 - forcedTunnel(true, widthBlocks, overburden, mountainValley, this.ultraWideRivers());
    }

    Drainage.Channel channel(double worldX, double worldZ) {
        return this.channel(worldX, worldZ, Double.NaN);
    }

    Drainage.Channel channel(double worldX, double worldZ, double surface) {
        return this.channel(worldX, worldZ, surface, false);
    }

    Drainage.Channel channel(double worldX, double worldZ, double surface, boolean morphologyAllowed) {
        if (this.index == null) {
            return NO_CHANNEL;
        }

        double x = worldX - this.island.originX;
        double z = worldZ - this.island.originZ;
        Drainage.Match match = MATCH.get();
        match.reset();
        match.surface = surface;
        try {
            return this.evaluateChannelMatch(match, worldX, worldZ, x, z, surface, morphologyAllowed);
        } finally {
            match.reach = null;
        }
    }

    private Drainage.Channel evaluateChannelMatch(
        Drainage.Match match, double worldX, double worldZ, double x, double z, double surface, boolean morphologyAllowed
    ) {
        double mountainValley = this.v3Hydrology ? this.island.mountainValley(worldX, worldZ) : 0.0;
        this.find(this.index, match, x, z);
        if (match.reach == null) {
            if (this.miniBuckets != null) {
                MiniSubRiver.Sample mini = MiniSubRiver.evaluate(this.miniBuckets, this.chuteCellSize, this.scale, x, z, surface, this.v3Hydrology);
                if (mini != null) {
                    double carve = mini.carve() * this.carveFadeForOverburden(surface, mini.water(), mini.span() * 0.5, mountainValley);
                    return new Drainage.Channel(
                        mini.influence(),
                        mini.distance(),
                        mini.water(),
                        mini.bedOffset(),
                        0,
                        mini.directionX(),
                        mini.directionZ(),
                        0.0,
                        0.0,
                        carve,
                        false,
                        mini.wet(),
                        mini.span(),
                        mini.bankFloor()
                    );
                }
            }
            if (!Double.isNaN(surface) && this.chuteBuckets != null) {
                RiverChute[] bucket = this.chuteBucketAt(worldX, worldZ);
                if (bucket != null) {
                    double[] waterOut = TERRACE_WATER.get();
                    double terraced = shapeTerraces(bucket, worldX, worldZ, surface, surface, Double.NaN, 1.0, waterOut);
                    if (!Double.isNaN(terraced) && terraced < surface) {
                        return new Drainage.Channel(0.0, 1.55, waterOut[0], 0.0, 0, 0.0, 0.0, 0.0, 0.0, surface - terraced, false, false, 0.0);
                    }
                }
            }

            return NO_CHANNEL;
        } else {
            double halfWidthBlocks = match.span * 0.5;
            double carve = match.carve;
            double bankFloor = match.bankFloor;
            if (this.miniBuckets != null && !match.wet && match.caveCeiling <= 0.0 && match.score <= 1.9) {
                MiniSubRiver.Sample mini = MiniSubRiver.evaluate(this.miniBuckets, this.chuteCellSize, this.scale, x, z, surface, this.v3Hydrology);
                if (mini != null) {
                    double miniCarve = mini.carve() * this.carveFadeForOverburden(surface, mini.water(), mini.span() * 0.5, mountainValley);
                    if (mini.wet()) {
                        return new Drainage.Channel(
                            mini.influence(),
                            mini.distance(),
                            mini.water(),
                            mini.bedOffset(),
                            0,
                            mini.directionX(),
                            mini.directionZ(),
                            0.0,
                            0.0,
                            Math.max(carve, miniCarve),
                            false,
                            true,
                            mini.span(),
                            Math.max(bankFloor, mini.bankFloor())
                        );
                    }
                    carve = Math.max(carve, miniCarve);
                    if (Double.isFinite(mini.bankFloor())) {
                        bankFloor = Math.max(bankFloor, mini.bankFloor());
                    }
                }
            }
            if (!Double.isNaN(surface)
                && !match.wet
                && match.caveCeiling <= 0.0
                && match.distance > 1.05
                && surface - match.water < (this.v3Hydrology ? forcedTunnelEnd(halfWidthBlocks, mountainValley) : 48.0)
                && this.chuteBuckets != null) {
                RiverChute[] bucket = this.chuteBucketAt(worldX, worldZ);
                if (bucket != null) {
                    double bankFade = TerrainNoise.smoother(1.05, 1.2, match.distance);
                    double shaped = surface - carve;
                    double terraced = shapeTerraces(bucket, worldX, worldZ, surface, shaped, match.water, bankFade, null);
                    if (!Double.isNaN(terraced) && terraced >= match.water + 1.5) {
                        carve = Math.max(0.0, surface - terraced);
                    }
                }
            }

            if (morphologyAllowed
                && this.riverRework
                && match.reach.morphology != null
                && Double.isFinite(surface)
                && match.caveCeiling <= 0.0
                && match.drop == 0
                && match.reach.waterfallSite() < 0.0
                && match.competitor < 2.0
                && match.covers) {
                if (match.reach.delta != null) {
                    if (match.wet) {
                        carve = match.reach.delta.adaptFanBed(x, z, match.distance, match.water, surface, carve, this.morphologyBankVariation);
                    }
                } else {
                    double adapted = match.reach
                        .morphology
                        .adapt(
                            match.param,
                            worldX * this.scale,
                            worldZ * this.scale,
                            match.lateral,
                            match.bend,
                            match.span * 0.5,
                            match.water,
                            surface,
                            carve,
                            match.wet
                        );
                    double compFade = 1.0 - TerrainNoise.smoother(1.2, 2.0, match.competitor);
                    if (!match.wet && match.score > 1.0E-6) {
                        // Fade morphology smoothly toward 0 near the Voronoi divide between two dry riverbanks
                        // so switching winning segment never creates a razor-straight seam across peninsulas.
                        double ratio = match.competitor / match.score;
                        compFade *= 1.0 - TerrainNoise.smoother(0.62, 0.96, ratio);
                    }
                    carve = TerrainNoise.lerp(carve, adapted, compFade);
                }
            }

            return new Drainage.Channel(
                match.influence,
                match.distance,
                match.water,
                match.bedOffset,
                match.drop,
                match.directionX,
                match.directionZ,
                match.caveCeiling,
                match.caveDepth,
                carve,
                match.passageCore,
                match.wet,
                match.span,
                bankFloor
            );
        }
    }

    private static double shapeTerraces(
        RiverChute[] bucket, double worldX, double worldZ, double rawSurface, double shaped, double channelWater, double bankFade, double[] waterOut
    ) {
        for (int i = 0; i < bucket.length; i++) {
            RiverChute chute = bucket[i];
            if (chute.containsBounds(worldX, worldZ)) {
                double terraced = chute.shapeChannelColumn(worldX, worldZ, rawSurface, shaped, channelWater, bankFade, waterOut);
                if (!Double.isNaN(terraced)) {
                    return terraced;
                }
            }
        }

        return Double.NaN;
    }

    LakeBasins.LakeIndex lakes() {
        return this.lakes;
    }

    List<Drainage.SourcePoint> undergroundSources() {
        return this.undergroundSources;
    }

    private Drainage.Node index(int start, int end, boolean sortX) {
        double minX = Double.POSITIVE_INFINITY;
        double maxX = Double.NEGATIVE_INFINITY;
        double minZ = Double.POSITIVE_INFINITY;
        double maxZ = Double.NEGATIVE_INFINITY;
        double bound = 0.0;

        for (int i = start; i < end; i++) {
            RiverReach segment = this.indexedSegments[i];
            minX = Math.min(minX, segment.minX);
            maxX = Math.max(maxX, segment.maxX);
            minZ = Math.min(minZ, segment.minZ);
            maxZ = Math.max(maxZ, segment.maxZ);
            bound = Math.max(bound, segment.pruningBound);
        }

        Drainage.Node left = null;
        Drainage.Node right = null;
        if (end - start > 10) {
            Arrays.sort(this.indexedSegments, start, end, Comparator.comparingDouble(segment -> sortX ? segment.x : segment.z));
            int middle = (start + end) / 2;
            left = this.index(start, middle, !sortX);
            right = this.index(middle, end, !sortX);
        }

        bound = Math.max(bound, 108.0 / this.scale);
        return new Drainage.Node(start, end, minX, maxX, minZ, maxZ, 1.0 / (bound * bound), left, right);
    }

    double estuaries(double sx, double sz, double raw, double floor, double inland, double slope, double cliffDrop, Drainage.Channel c) {
        if (!this.estuaries.isEmpty()
            && !(raw >= 63.0)
            && !(raw < 54.5)
            && !c.passageCore()
            && c.waterfallDrop() <= 0
            && !(c.caveCeiling() > 0.01)
            && (!c.wet() || !(c.distance() < 1.045) && !(c.water() < 63.0) && !(c.water() >= 64.0))) {
            double x = sx - this.island.originX;
            double z = sz - this.island.originZ;
            double best = floor;
            double bestMetric = Double.POSITIVE_INFINITY;
            long key = 0L;

            for (EstuaryRelief.Plan plan : this.estuaries) {
                double next = EstuaryRelief.adjust(plan, x, z, raw, floor, inland, slope, cliffDrop, false);
                if (next != floor) {
                    double du = plan.along(x, z) - plan.offshore();
                    double dv = plan.across(x, z) - plan.root() - 0.5 * plan.run();
                    double metric = du * du + dv * dv;
                    if (metric < bestMetric || metric == bestMetric && Long.compareUnsigned(plan.salt(), key) < 0) {
                        best = next;
                        bestMetric = metric;
                        key = plan.salt();
                    }
                }
            }

            return best;
        } else {
            return floor;
        }
    }

    List<EstuaryRelief.Plan> estuaryPlans() {
        return this.estuaries;
    }

    double scenicClearance(double worldX, double worldZ) {
        if (this.index == null) {
            return 1.0;
        }

        double margin = 72.0 / this.scale;
        double gap = this.scenicGap(this.index, worldX - this.island.originX, worldZ - this.island.originZ, margin);
        return TerrainNoise.smoother(0.0, margin, gap);
    }

    private double scenicGap(Drainage.Node node, double x, double z, double best) {
        if (node.distanceSquared(x, z) >= 4.0) {
            return best;
        }

        if (node.left != null) {
            best = this.scenicGap(node.left, x, z, best);
            return best <= 0.0 ? 0.0 : this.scenicGap(node.right, x, z, best);
        }

        for (int i = node.start; i < node.end; i++) {
            RiverReach reach = this.indexedSegments[i];
            if (!(reach.lowerBound(x, z) >= 4.0)) {
                double t = reach.project(x, z);
                double dx = x - reach.x(t);
                double dz = z - reach.z(t);
                double gap = Math.sqrt(dx * dx + dz * dz) - 1.32 * Math.max(reach.startWidth, reach.endWidth);
                if (gap <= 0.0) {
                    return 0.0;
                }

                best = Math.min(best, gap);
            }
        }

        return best;
    }

    boolean hasOtherSegmentNear(RiverReach exclude, double wx, double wz) {
        return this.hasOtherSegmentNear(exclude, wx, wz, 0.0);
    }

    boolean hasOtherSegmentNear(RiverReach exclude, double wx, double wz, double pad) {
        if (this.index == null) {
            return false;
        }
        return this.hasOtherSegmentNear(this.index, exclude, wx - this.island.originX, wz - this.island.originZ, pad);
    }

    private boolean hasOtherSegmentNear(Drainage.Node node, RiverReach exclude, double x, double z, double pad) {
        if (pad <= 0.0) {
            if (node.distanceSquared(x, z) >= this.searchLimit) {
                return false;
            }
        } else {
            double dx = Math.max(0.0, Math.max(node.minX - pad - x, x - (node.maxX + pad)));
            double dz = Math.max(0.0, Math.max(node.minZ - pad - z, z - (node.maxZ + pad)));
            if ((dx * dx + dz * dz) * node.invWidthSquared >= this.searchLimit) {
                return false;
            }
        }
        if (node.left != null) {
            return this.hasOtherSegmentNear(node.left, exclude, x, z, pad)
                || this.hasOtherSegmentNear(node.right, exclude, x, z, pad);
        }
        for (int i = node.start; i < node.end; i++) {
            RiverReach segment = this.indexedSegments[i];
            if (segment != exclude) {
                double lb = pad <= 0.0 ? segment.lowerBound(x, z) : segment.lowerBoundPadded(x, z, pad);
                if (lb < this.searchLimit) {
                    return true;
                }
            }
        }
        return false;
    }

    boolean hasSegmentNearLake(double wx, double wz, double lakeReach) {
        if (this.index == null) {
            return false;
        }
        return this.hasSegmentNearBox(this.index, wx - this.island.originX, wz - this.island.originZ, lakeReach);
    }

    private boolean hasSegmentNearBox(Drainage.Node node, double x, double z, double pad) {
        double dx = Math.max(0.0, Math.max(node.minX - pad - x, x - (node.maxX + pad)));
        double dz = Math.max(0.0, Math.max(node.minZ - pad - z, z - (node.maxZ + pad)));
        double bound = (dx * dx + dz * dz) * node.invWidthSquared;
        if (bound >= this.searchLimit) {
            return false;
        }
        if (node.left != null) {
            return this.hasSegmentNearBox(node.left, x, z, pad)
                || this.hasSegmentNearBox(node.right, x, z, pad);
        }
        for (int i = node.start; i < node.end; i++) {
            if (this.indexedSegments[i].lowerBoundPadded(x, z, pad) < this.searchLimit) {
                return true;
            }
        }
        return false;
    }

    static final class ValleyCarverGrid {
        private static final int MAX_CELLS = 16384;
        private final int shift;
        private final int minCellX;
        private final int minCellZ;
        private final int dimX;
        private final int dimZ;
        private final RiverReach[][] buckets;
        private final boolean empty;

        @SuppressWarnings("unchecked")
        ValleyCarverGrid(RiverReach[] segments, double scale, double outer) {
            if (segments == null || segments.length == 0) {
                this.shift = 8;
                this.minCellX = 0;
                this.minCellZ = 0;
                this.dimX = 0;
                this.dimZ = 0;
                this.buckets = null;
                this.empty = true;
                return;
            }
            double minX = Double.POSITIVE_INFINITY;
            double maxX = Double.NEGATIVE_INFINITY;
            double minZ = Double.POSITIVE_INFINITY;
            double maxZ = Double.NEGATIVE_INFINITY;
            for (RiverReach seg : segments) {
                double r = outer / Math.sqrt(seg.inverseWidthSquared) + 1.0;
                if (seg.minX - r < minX) minX = seg.minX - r;
                if (seg.maxX + r > maxX) maxX = seg.maxX + r;
                if (seg.minZ - r < minZ) minZ = seg.minZ - r;
                if (seg.maxZ + r > maxZ) maxZ = seg.maxZ + r;
            }
            int s = 8;
            int minCX;
            int maxCX;
            int minCZ;
            int maxCZ;
            int dx;
            int dz;
            while (true) {
                int cellSize = 1 << s;
                minCX = Math.floorDiv((int) Math.floor(minX), cellSize);
                maxCX = Math.floorDiv((int) Math.ceil(maxX), cellSize);
                minCZ = Math.floorDiv((int) Math.floor(minZ), cellSize);
                maxCZ = Math.floorDiv((int) Math.ceil(maxZ), cellSize);
                dx = Math.max(1, maxCX - minCX + 1);
                dz = Math.max(1, maxCZ - minCZ + 1);
                if ((long) dx * (long) dz <= MAX_CELLS || s >= 12) {
                    break;
                }
                s++;
            }
            this.shift = s;
            this.minCellX = minCX;
            this.minCellZ = minCZ;
            this.dimX = dx;
            this.dimZ = dz;
            int total = dx * dz;
            ArrayList<RiverReach>[] temp = new ArrayList[total];
            int cellSize = 1 << s;
            for (RiverReach seg : segments) {
                double r = outer / Math.sqrt(seg.inverseWidthSquared) + 1.0;
                int x0 = Math.clamp(Math.floorDiv((int) Math.floor(seg.minX - r), cellSize) - minCX, 0, dx - 1);
                int x1 = Math.clamp(Math.floorDiv((int) Math.ceil(seg.maxX + r), cellSize) - minCX, 0, dx - 1);
                int z0 = Math.clamp(Math.floorDiv((int) Math.floor(seg.minZ - r), cellSize) - minCZ, 0, dz - 1);
                int z1 = Math.clamp(Math.floorDiv((int) Math.ceil(seg.maxZ + r), cellSize) - minCZ, 0, dz - 1);
                for (int gz = z0; gz <= z1; gz++) {
                    int row = gz * dx;
                    for (int gx = x0; gx <= x1; gx++) {
                        int idx = row + gx;
                        ArrayList<RiverReach> list = temp[idx];
                        if (list == null) {
                            list = new ArrayList<>(4);
                            temp[idx] = list;
                        }
                        list.add(seg);
                    }
                }
            }
            this.empty = false;
            this.buckets = new RiverReach[total][];
            for (int i = 0; i < total; i++) {
                if (temp[i] != null) {
                    this.buckets[i] = temp[i].toArray(RiverReach[]::new);
                }
            }
        }

        boolean isEmpty() {
            return this.empty;
        }

        RiverReach[] bucketAt(double lx, double lz) {
            int gx = Math.floorDiv((int) Math.floor(lx), 1 << this.shift) - this.minCellX;
            int gz = Math.floorDiv((int) Math.floor(lz), 1 << this.shift) - this.minCellZ;
            if (gx < 0 || gx >= this.dimX || gz < 0 || gz >= this.dimZ) {
                return null;
            }
            return this.buckets[gz * this.dimX + gx];
        }
    }

    ValleyCarverGrid buildWideValleyCarverGrid() {
        if (this.indexedSegments == null || this.indexedSegments.length == 0) {
            return null;
        }
        ValleyCarverGrid grid = new ValleyCarverGrid(this.indexedSegments, this.scale, this.outer);
        return grid.isEmpty() ? null : grid;
    }

    boolean hasLowerCarverNear(ValleyCarverGrid grid, RiverReach exclude, double wx, double wz, double pad, double waterCeiling) {
        if (grid == null || grid.isEmpty()) {
            return false;
        }
        double lx = wx - this.island.originX;
        double lz = wz - this.island.originZ;
        if (pad <= 0.0) {
            RiverReach[] bucket = grid.bucketAt(lx, lz);
            if (bucket == null) {
                return false;
            }
            for (int i = 0; i < bucket.length; i++) {
                RiverReach seg = bucket[i];
                if (seg != exclude && seg.minWater < waterCeiling && seg.lowerBound(lx, lz) < this.searchLimit) {
                    return true;
                }
            }
            return false;
        }
        int cellSize = 1 << grid.shift;
        int rawX0 = Math.floorDiv((int) Math.floor(lx - pad), cellSize) - grid.minCellX;
        int rawX1 = Math.floorDiv((int) Math.ceil(lx + pad), cellSize) - grid.minCellX;
        int rawZ0 = Math.floorDiv((int) Math.floor(lz - pad), cellSize) - grid.minCellZ;
        int rawZ1 = Math.floorDiv((int) Math.ceil(lz + pad), cellSize) - grid.minCellZ;
        if (rawX1 < 0 || rawX0 >= grid.dimX || rawZ1 < 0 || rawZ0 >= grid.dimZ) {
            return false;
        }
        int x0 = Math.max(0, rawX0);
        int x1 = Math.min(grid.dimX - 1, rawX1);
        int z0 = Math.max(0, rawZ0);
        int z1 = Math.min(grid.dimZ - 1, rawZ1);
        for (int gz = z0; gz <= z1; gz++) {
            int row = gz * grid.dimX;
            for (int gx = x0; gx <= x1; gx++) {
                RiverReach[] bucket = grid.buckets[row + gx];
                if (bucket == null) {
                    continue;
                }
                for (int i = 0; i < bucket.length; i++) {
                    RiverReach seg = bucket[i];
                    if (seg != exclude && seg.minWater < waterCeiling && seg.lowerBoundPadded(lx, lz, pad) < this.searchLimit) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    boolean hasLowerCarverNear(
        ValleyCarverGrid grid, java.util.Set<RiverReach> excludeSet, double wx, double wz, double pad, double waterCeiling
    ) {
        if (grid == null || grid.isEmpty()) {
            return false;
        }
        double lx = wx - this.island.originX;
        double lz = wz - this.island.originZ;
        if (pad <= 0.0) {
            RiverReach[] bucket = grid.bucketAt(lx, lz);
            if (bucket == null) {
                return false;
            }
            for (int i = 0; i < bucket.length; i++) {
                RiverReach seg = bucket[i];
                if ((excludeSet == null || !excludeSet.contains(seg)) && seg.minWater < waterCeiling && seg.lowerBound(lx, lz) < this.searchLimit) {
                    return true;
                }
            }
            return false;
        }
        int cellSize = 1 << grid.shift;
        int rawX0 = Math.floorDiv((int) Math.floor(lx - pad), cellSize);
        int rawX1 = Math.floorDiv((int) Math.ceil(lx + pad), cellSize);
        int rawZ0 = Math.floorDiv((int) Math.floor(lz - pad), cellSize);
        int rawZ1 = Math.floorDiv((int) Math.ceil(lz + pad), cellSize);
        int gx0 = Math.max(0, rawX0 - grid.minCellX);
        int gx1 = Math.min(grid.dimX - 1, rawX1 - grid.minCellX);
        int gz0 = Math.max(0, rawZ0 - grid.minCellZ);
        int gz1 = Math.min(grid.dimZ - 1, rawZ1 - grid.minCellZ);
        for (int gz = gz0; gz <= gz1; gz++) {
            int row = gz * grid.dimX;
            for (int gx = gx0; gx <= gx1; gx++) {
                RiverReach[] bucket = grid.buckets[row + gx];
                if (bucket == null) {
                    continue;
                }
                for (int i = 0; i < bucket.length; i++) {
                    RiverReach seg = bucket[i];
                    if ((excludeSet == null || !excludeSet.contains(seg)) && seg.minWater < waterCeiling && seg.lowerBoundPadded(lx, lz, pad) < this.searchLimit) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    double lowerValleySurface(
        ValleyCarverGrid grid, java.util.Set<RiverReach> excludeSet, double wx, double wz, double raw, double waterCeiling
    ) {
        if (grid == null || grid.isEmpty() || raw <= 54.0) {
            return Double.NaN;
        }
        double lx = wx - this.island.originX;
        double lz = wz - this.island.originZ;
        RiverReach[] bucket = grid.bucketAt(lx, lz);
        if (bucket == null) {
            return Double.NaN;
        }
        Drainage.Match probe = MATCH.get();
        probe.reset();
        probe.surface = raw;
        probe.excludeReach = null;
        probe.maxWaterCeiling = waterCeiling;
        try {
            for (int i = 0; i < bucket.length; i++) {
                RiverReach seg = bucket[i];
                if ((excludeSet == null || !excludeSet.contains(seg)) && seg.minWater < waterCeiling && seg.lowerBound(lx, lz) < this.searchLimit) {
                    this.accumulate(seg, probe, lx, lz);
                }
            }
            if (probe.carve <= 0.5) {
                return Double.NaN;
            }
            double landApron = TerrainNoise.smoother(54.0, 65.0, raw);
            double cut = landApron * probe.carve;
            return cut <= 0.5 ? Double.NaN : raw - cut;
        } finally {
            probe.reach = null;
            probe.excludeReach = null;
            probe.maxWaterCeiling = Double.POSITIVE_INFINITY;
        }
    }

    double lowerValleySurface(ValleyCarverGrid grid, RiverReach exclude, double wx, double wz, double raw, double waterCeiling) {
        if (grid == null || grid.isEmpty() || raw <= 54.0) {
            return Double.NaN;
        }
        double lx = wx - this.island.originX;
        double lz = wz - this.island.originZ;
        RiverReach[] bucket = grid.bucketAt(lx, lz);
        if (bucket == null) {
            return Double.NaN;
        }
        Drainage.Match probe = MATCH.get();
        probe.reset();
        probe.surface = raw;
        probe.excludeReach = exclude;
        probe.maxWaterCeiling = waterCeiling;
        try {
            for (int i = 0; i < bucket.length; i++) {
                RiverReach seg = bucket[i];
                if (seg != exclude && seg.minWater < waterCeiling && seg.lowerBound(lx, lz) < this.searchLimit) {
                    this.accumulate(seg, probe, lx, lz);
                }
            }
            if (probe.carve <= 0.5) {
                return Double.NaN;
            }
            double landApron = TerrainNoise.smoother(54.0, 65.0, raw);
            double cut = landApron * probe.carve;
            return cut <= 0.5 ? Double.NaN : raw - cut;
        } finally {
            probe.reach = null;
            probe.excludeReach = null;
            probe.maxWaterCeiling = Double.POSITIVE_INFINITY;
        }
    }

    double lowerValleySurface(RiverReach exclude, double wx, double wz, double raw, double waterCeiling) {
        if (this.index == null || raw <= 54.0) {
            return Double.NaN;
        }
        double lx = wx - this.island.originX;
        double lz = wz - this.island.originZ;
        Drainage.Match probe = MATCH.get();
        probe.reset();
        probe.surface = raw;
        probe.excludeReach = exclude;
        probe.maxWaterCeiling = waterCeiling;
        try {
            this.find(this.index, probe, lx, lz);
            if (probe.carve <= 0.5) {
                return Double.NaN;
            }
            double landApron = TerrainNoise.smoother(54.0, 65.0, raw);
            double cut = landApron * probe.carve;
            return cut <= 0.5 ? Double.NaN : raw - cut;
        } finally {
            probe.reach = null;
            probe.excludeReach = null;
            probe.maxWaterCeiling = Double.POSITIVE_INFINITY;
        }
    }

    private void find(Drainage.Node node, Drainage.Match match, double x, double z) {
        if (!(node.distanceSquared(x, z) >= this.searchLimit)) {
            if (node.left != null) {
                this.find(node.left, match, x, z);
                this.find(node.right, match, x, z);
            } else {
                for (int i = node.start; i < node.end; i++) {
                    RiverReach segment = this.indexedSegments[i];
                    if (segment != match.excludeReach
                        && segment.minWater < match.maxWaterCeiling
                        && segment.lowerBound(x, z) < this.searchLimit) {
                        this.accumulate(segment, match, x, z);
                    }
                }
            }
        }
    }

    private void accumulate(RiverReach segment, Drainage.Match match, double x, double z) {
        double t;
        if (this.riverRework && segment.waterfallSite() < 0.0) {
            double maxReach = -1.0;
            if (segment.delta == null) {
                double safeBound = segment.pruningBound * this.outer;
                double runWidth = 0.5 * (segment.startWidth + segment.endWidth);
                maxReach = Math.max(segment.maxPossibleWidth() * 1.35 + runWidth * (this.outer - 1.0), safeBound - 0.5);
            }
            t = segment.projectBankIfWithin(x, z, maxReach);
            if (Double.isNaN(t)) {
                return;
            }
        } else {
            t = segment.project(x, z);
        }
        double height = segment.water(t);
        if (height >= match.maxWaterCeiling) {
            return;
        }
        double width = segment.width(t);
        double deltaFade = 0.0;
        if (segment.delta != null && height >= 63.0 && segment.tunnel(t) < 0.01) {
            if (this.riverRework) {
                if (height < 64.55) {
                    deltaFade = 1.0 - TerrainNoise.smoother(63.45, 64.55, height);
                    width *= TerrainNoise.lerp(1.0, segment.delta.flare(x, z, true), deltaFade);
                }
            } else if (height < 64.0) {
                deltaFade = 1.0;
                width *= segment.delta.flare(x, z, false);
            }
        }

        double wv = segment.waveValue(t);
        double offsetX = x - segment.xWithWave(t, wv);
        double offsetZ = z - segment.zWithWave(t, wv);
        double separation = Math.hypot(offsetX, offsetZ);
        double radius = separation / width;
        double slopeRun = Double.isNaN(match.surface)
            ? 32.0
            : (this.riverRework
                ? TerrainNoise.lerp(36.0, 112.0, TerrainNoise.smoother(12.0, 115.0, match.surface - height))
                : TerrainNoise.lerp(32.0, 112.0, TerrainNoise.smoother(28.0, 230.0, match.surface - height)));
        double mountainValley = 0.0;
        if (this.v3Hydrology) {
            double wx = this.island.originX + x;
            double wz = this.island.originZ + z;
            mountainValley = this.island.mountainValley(wx, wz);
            double widthBlocks = width * this.scale;
            double brookScale = TerrainNoise.smoother(2.0, 18.0, widthBlocks);
            double localGradeHint = Double.isNaN(match.surface) ? 0.0 : Math.max(0.0, match.surface - height);
            double brookCap = Math.max(12.0 + widthBlocks * 2.2, localGradeHint * 1.45);
            slopeRun = TerrainNoise.lerp(Math.min(slopeRun, brookCap), slopeRun, brookScale);
            if (mountainValley > 0.05 && height > 70.0) {
                // Mountain rivers actively broaden their alpine valley into a sweeping U/V corridor
                // with wide, walkable meadows along the channel floor.
                double vMask = TerrainNoise.smoother(0.05, 0.42, mountainValley) * TerrainNoise.smoother(70.0, 104.0, height);
                slopeRun = TerrainNoise.lerp(slopeRun, Math.max(slopeRun, 184.0), vMask);
            }
        }
        double runWidth = this.riverRework ? 0.5 * (segment.startWidth + segment.endWidth) : width;
        double bankRun = Math.max(runWidth * (this.outer - 1.0), slopeRun / this.scale);
        double maxBankRun = bankRun;
        if (this.riverRework) {
            double safeBound = segment.pruningBound * this.outer;
            double maxRun = Math.max(runWidth * (this.outer - 1.0), safeBound - width * 1.35 - 0.5);
            bankRun = Math.min(bankRun, maxRun);
            maxBankRun = bankRun;
        }
        if (!(separation >= width * 1.35 + maxBankRun)) {
            if (!match.hasGrain) {
                match.bankGrain = 0.68 * TerrainNoise.simplex(this.island.seed + 581L, x, z, 104.0)
                    + 0.32 * TerrainNoise.simplex(this.island.seed + 583L, x, z, 37.0);
                match.bedGrain = TerrainNoise.simplex(this.island.seed + 587L, x, z, 62.0);
                if (!Double.isNaN(match.surface) && this.terraces > 0.0) {
                    match.bench = 0.48 + 0.52 * (1.0 - TerrainNoise.smooth(0.22, 0.82, Math.abs(TerrainNoise.simplex(this.island.seed + 590L, x, z, 238.0))));
                }

                match.hasGrain = true;
            }
            if (this.v3Hydrology) {
                // Reuse already-cached per-column grain/bed noises (0 extra simplex evaluations and no
                // expanded search radius) to vary valley wall steepness smoothly within [0.76..1.00].
                double wallVar = 0.65 * match.bankGrain + 0.35 * match.bedGrain;
                bankRun = Math.max(runWidth * (this.outer - 1.0), bankRun * TerrainNoise.clamp(0.88 + 0.14 * wallVar, 0.74, 1.0));
            }

            double vel = segment.waveVelocityValue(t);
            double dx = segment.directionXWithVelocity(t, vel);
            double dz = segment.directionZWithVelocity(t, vel);
            double bank = Math.signum(dx * offsetZ - dz * offsetX);
            double bend = bank * segment.bankBend(t, width, dx, dz) * this.asymmetry;
            if (this.riverRework) {
                // Smoothly fade bend asymmetry beyond the channel edge so medial-axis (caustic) jumps in
                // closest parameter t on inner meander bends never tear vertical pie-slice cliffs up hillsides.
                bend *= 1.0 - TerrainNoise.smoother(0.85, 1.32, radius);
            }
            double edgeWarp = match.bankGrain * 0.07;
            if (this.riverRework && segment.waterfallSite() < 0.0 && this.morphologyBankVariation > 0.0) {
                double wx = x * this.scale;
                double wz = z * this.scale;
                double shoreBand = TerrainNoise.smoother(0.68, 0.92, radius) * (1.0 - TerrainNoise.smoother(1.14, 1.55, radius));
                if (shoreBand > 0.0) {
                    double widthOk = TerrainNoise.smoother(10.0, 26.0, width * this.scale);
                    double gradeOk = Double.isNaN(match.surface)
                        ? 1.0
                        : 1.0 - TerrainNoise.smoother(8.0, 20.0, Math.max(0.0, match.surface - height));
                    double meso = TerrainNoise.simplex(this.island.seed + 593L, wx, wz, 34.0);
                    double micro = TerrainNoise.simplex(this.island.seed + 599L, wx, wz, 16.0);
                    double amp = Math.min(0.052, 0.036 * Math.min(1.4, this.morphologyBankVariation));
                    double tunnelOk = 1.0 - TerrainNoise.smoother(0.02, 0.15, segment.tunnel(t));
                    edgeWarp += (0.76 * meso + 0.24 * micro) * amp * shoreBand * widthOk * gradeOk * tunnelOk;
                }
            }
            if (this.v3Hydrology && segment.waterfallSite() < 0.0 && radius > 1.0) {
                // Keep dry valley walls undulating organically using cached long-wavelength column noises
                // (0 extra simplex calls, caustic-safe amplitude) while leaving wet shores and tunnels untouched.
                double dryMask = TerrainNoise.smoother(1.04, 1.42, radius);
                double tunnelOk = 1.0 - TerrainNoise.smoother(0.02, 0.15, segment.tunnel(t));
                double wallShape = 0.62 * match.bankGrain + 0.38 * match.bedGrain;
                edgeWarp += wallShape * 0.11 * dryMask * tunnelOk;
            }
            double distance = radius / Math.max(0.72, 1.0 + edgeWarp + bend * 0.29);
            double bankDistance = distance * width;
            double influence = 1.0 - TerrainNoise.smoother(1.04 * width, width + bankRun, bankDistance);
            if (!(influence <= 0.0)) {
                double inside = 1.0 - TerrainNoise.smooth(0.0, width + bankRun, bankDistance);
                double flow = Math.log1p(segment.flow);
                double score = inside * inside * (1.0 + flow * 0.07);
                double centerDepth = Math.max(0.0, height - segment.bed(t));
                double shelf = TerrainNoise.lerp(0.13, 0.48, this.wideRiverProfile) - bend * 0.18;
                double deepWater = 1.0 - TerrainNoise.smooth(shelf, 0.97, distance);
                double poolShape = this.waterfallPoolScale == 1.0
                    ? (1.0 - TerrainNoise.smoother(0.08, 0.86, distance))
                    : (TerrainNoise.smooth(0.12, 0.4, distance) * (1.0 - TerrainNoise.smooth(0.51, 0.88, distance)));
                double pool = segment.plunge(t) * this.waterfallPoolScale * poolShape;
                double waterLine = this.v3Hydrology && width * this.scale < 8.0
                    ? TerrainNoise.smooth(0.74, 1.08, distance)
                    : TerrainNoise.smooth(0.84, 1.03, distance);
                double bedOffset = TerrainNoise.lerp(-0.88 - Math.max(0.0, centerDepth - 0.88) * deepWater - pool, 1.3 + match.bankGrain * 0.58, waterLine);
                if (this.v3Hydrology) {
                    if (distance < 0.28) {
                        double coreFloor = 1.0 - TerrainNoise.smoother(0.08, 0.28, distance);
                        bedOffset = Math.min(bedOffset, TerrainNoise.lerp(bedOffset, -centerDepth, coreFloor));
                    }
                } else if (distance < 0.2) {
                    bedOffset = Math.min(bedOffset, -centerDepth);
                }

                double localOverburden = Double.isNaN(match.surface) ? 0.0 : Math.max(0.0, match.surface - height);
                // v3: share width-aware forcedTunnel thresholds across RiverProfile, RiverReach, and Drainage
                // so neither mountain ridges nor narrow hillside headwaters get sliced into trenches or craters.
                double forcedTunnel = Double.isNaN(match.surface)
                    ? 0.0
                    : forcedTunnel(this.v3Hydrology, width * this.scale, localOverburden, mountainValley, this.ultraWideRivers());
                double tunnel = Math.max(segment.tunnel(t), forcedTunnel);
                double pocket = this.cavePockets * TerrainNoise.smooth(0.12, 0.74, match.bankGrain);
                double effectiveCaveWidth = Math.max(this.caveWidth, Math.min(48.0, width * this.scale * 1.18));
                double tunnelRadius = TerrainNoise.lerp(
                    width, Math.min(width * 1.15, effectiveCaveWidth * (0.52 + 0.24 * pocket) / this.scale), TerrainNoise.smooth(0.2, 0.7, tunnel)
                );
                double cross = separation / Math.max(0.001, tunnelRadius);
                double coreRadius = Math.min(tunnelRadius * 0.78, Math.max(width * 0.42, 4.0 / this.scale));
                boolean core = separation < coreRadius && (centerDepth >= 0.85 || tunnel > 0.0);
                double bore = tunnel > 0.0 && cross < 1.0 ? Math.sqrt(1.0 - cross * cross) : 0.0;
                double ceilingWave = TerrainNoise.simplex(this.island.seed + 719L, x, z, 11.0) * 1.85
                    + TerrainNoise.simplex(this.island.seed + 723L, x, z, 4.5) * 0.85;
                double vault = bore * (Math.max(this.caveCeiling, 11.0) * (0.72 + 0.28 * tunnel) * (1.0 + pocket * 0.55) + 2.2 * match.bedGrain + ceilingWave);
                if (!Double.isNaN(match.surface) && bore > 0.0) {
                    double minRoof = 4.0 + 2.0 * TerrainNoise.smooth(10.0, 28.0, localOverburden);
                    double softCap = Math.max(2.5, localOverburden - minRoof);
                    if (vault > softCap) {
                        double capBlend = TerrainNoise.smooth(7.0, 16.0, localOverburden);
                        vault = TerrainNoise.lerp(vault, softCap, capBlend);
                    }
                }

                if (core && bore > 0.0) {
                    double coreMin = 5.0 * TerrainNoise.smooth(6.0, 13.0, localOverburden);
                    vault = Math.max(coreMin, vault);
                }

                if (tunnel > 0.35 && (this.v3Hydrology || vault < 1.0)) {
                    influence *= 1.0 - TerrainNoise.smooth(0.35, 0.74, tunnel);
                }

                boolean covers = segment.coversStation(t, x, z);
                if (segment.delta != null && covers && tunnel == 0.0 && deltaFade > 0.0 && bedOffset < 0.0) {
                    double raised = segment.delta.deposit(x, z, bedOffset, distance, this.riverRework);
                    double blended = TerrainNoise.lerp(raised, bedOffset, TerrainNoise.smoother(0.92, 1.04, distance));
                    bedOffset = TerrainNoise.lerp(bedOffset, blended, deltaFade);
                    if (bedOffset >= 0.0) {
                        core = false;
                    }
                }

                if (!Double.isNaN(match.surface)) {
                    double surface = match.surface;
                    double localGrade = Math.max(0.0, surface - height);
                    double floodplain = TerrainNoise.smooth(0.94, 1.17, distance) * influence;
                    double valley = floodplain
                        * this.incision
                        * (1.0 - 0.36 * bend)
                        * TerrainNoise.lerp(0.44, 1.0, influence)
                        * (1.0 + this.terraces * match.bench);
                    if (this.riverRework) {
                        // On low-relief banks (plains/steppes), full canyon incision + terrace bench multiplier
                        // carves a shoulder lower than the river's own bankOffset, creating a parallel moat.
                        valley *= TerrainNoise.smoother(6.0, 18.0, localGrade);
                    }
                    double splice = TerrainNoise.smoother(width, width + bankRun, bankDistance);
                    double open = this.v3Hydrology
                        ? 1.0 - TerrainNoise.smooth(0.15, 0.55, tunnel)
                        : 1.0 - TerrainNoise.smooth(0.22, 0.72, tunnel);
                    double effBedOffset = bedOffset;
                    if (!covers) {
                        double dirLen = Math.max(1.0E-8, Math.sqrt(dx * dx + dz * dz));
                        double past = Math.abs(offsetX * dx + offsetZ * dz) / dirLen;
                        if (this.v3Hydrology) {
                            // Round valley join around bends and confluences: keep dry valley carving open across
                            // the exterior miter sector (past/separation <= 0.55) so adjacent reaches never leave a
                            // tall triangular wedge protruding into the riverbank, while still closing past mouths.
                            // Start fades at overlapDist so there is zero step discontinuity at the covers boundary.
                            double overlapDist = width * 0.18;
                            double bedCapFade = TerrainNoise.smoother(overlapDist, overlapDist + Math.max(3.0 / this.scale, width * 0.4), past);
                            double capStart = Math.max(overlapDist, separation * 0.55);
                            double capEnd = Math.max(capStart + Math.max(3.0 / this.scale, width * 0.28), separation * 0.90);
                            double valleyCapFade = TerrainNoise.smoother(capStart, capEnd, past);
                            open *= 1.0 - valleyCapFade;
                            effBedOffset = TerrainNoise.lerp(bedOffset, Math.max(1.25, bedOffset), bedCapFade);
                        } else {
                            double bedCapFade = TerrainNoise.smoother(0.0, Math.max(3.0 / this.scale, width * 0.4), past);
                            open *= 1.0 - bedCapFade;
                            effBedOffset = Math.max(1.25, bedOffset);
                        }
                    }

                    double bankSlope = 0.24;
                    double valleyMod = 1.0;
                    if (this.v3Hydrology) {
                        double vNoise = 0.60 * match.bedGrain + 0.40 * match.bankGrain;
                        valleyMod = TerrainNoise.clamp(1.0 + 0.20 * vNoise, 0.78, 1.24);
                        bankSlope = 0.24 * TerrainNoise.clamp(1.0 + 0.20 * match.bedGrain, 0.80, 1.22);
                        if (mountainValley > 0.06 && height > 72.0) {
                            double vMask = TerrainNoise.smoother(0.06, 0.44, mountainValley) * TerrainNoise.smoother(72.0, 108.0, height);
                            valleyMod *= TerrainNoise.lerp(1.0, 1.62, vMask);
                            bankSlope *= TerrainNoise.lerp(1.0, 0.62, vMask);
                        }
                    }
                    double bankOffset = effBedOffset + Math.max(0.0, bankDistance - width) * this.scale * bankSlope;
                    double rawShoulder = surface - valley * valleyMod / (1.0 + localGrade / 140.0);
                    // In v3, floor shoulder monotonically at height + min(localGrade, bankOffset) so lerp(bank, shoulder, splice)
                    // can never climb above the pinned +1.15 shoulder and drop back into a parallel moat at localGrade >= 18.
                    double shoulder = this.v3Hydrology
                        ? Math.max(height + Math.max(1.15, Math.min(localGrade, bankOffset)), rawShoulder)
                        : Math.max(height + 1.15, rawShoulder);
                    double target = TerrainNoise.lerp(height + bankOffset, shoulder, splice);
                    if (covers
                        && tunnel == 0.0
                        && distance > 1.0
                        && segment.delta == null
                        && segment.flow >= (this.v3Hydrology && mountainValley > 0.15 ? 12.0 : 45.0)
                        && height > 64.0
                        && height < (this.v3Hydrology && mountainValley > 0.15 ? 360.0 : 140.0)
                        && localGrade < (this.v3Hydrology && mountainValley > 0.15 ? 28.0 : 16.0)
                        && segment.waterfallSite() < 0.0) {
                        double lateral = (distance - 1.0) / (this.outer - 1.0);
                        double broad = TerrainNoise.smoother(0.0, 0.18, lateral) * (1.0 - TerrainNoise.smoother(0.35, 0.9, lateral));
                        double mvBlend = this.v3Hydrology ? TerrainNoise.smoother(0.15, 0.45, mountainValley) : 0.0;
                        double gradeLo = this.v3Hydrology ? TerrainNoise.lerp(6.0, 12.0, mvBlend) : 8.0;
                        double gradeHi = this.v3Hydrology ? TerrainNoise.lerp(14.0, 28.0, mvBlend) : 16.0;
                        double heightLo = TerrainNoise.lerp(110.0, 260.0, mvBlend);
                        double heightHi = TerrainNoise.lerp(140.0, 360.0, mvBlend);
                        double flowLo = TerrainNoise.lerp(45.0, 12.0, mvBlend);
                        double flowHi = TerrainNoise.lerp(130.0, 75.0, mvBlend);
                        double widthLo = TerrainNoise.lerp(16.0, 6.0, mvBlend);
                        double widthHi = TerrainNoise.lerp(45.0, 22.0, mvBlend);
                        double gentle = (1.0 - TerrainNoise.smoother(gradeLo, gradeHi, localGrade))
                            * TerrainNoise.smoother(64.0, 69.0, height)
                            * (1.0 - TerrainNoise.smoother(heightLo, heightHi, height))
                            * TerrainNoise.smoother(flowLo, flowHi, segment.flow);
                        double grade = Math.abs(segment.water(Math.min(1.0, t + 0.05)) - segment.water(Math.max(segment.start(), t - 0.05)))
                            / Math.max(1.0, 0.1 * Math.hypot(dx, dz) * this.scale);
                        double strength = broad
                            * gentle
                            * (1.0 - TerrainNoise.smoother(0.008, 0.018, grade))
                            * TerrainNoise.smoother(1.15, 1.65, this.outer)
                            * TerrainNoise.smoother(0.03, 0.2, Math.abs(bend))
                            * TerrainNoise.smoother(widthLo, widthHi, width * this.scale);
                        double bench = this.v3Hydrology
                            ? Math.max(height + Math.max(1.2, Math.min(localGrade, effBedOffset)), height + 1.6 + 0.55 * match.bankGrain)
                            : height + 1.6 + 0.55 * match.bankGrain;
                        target = TerrainNoise.lerp(target, Math.min(target, bench), strength);
                    }

                    double segOverburdenFade = this.carveFadeForOverburden(surface, height, width * this.scale, mountainValley);
                    match.carve = Math.max(match.carve, (surface - target) * open * segOverburdenFade);
                    // Protective low-bank containment floor in v3+ for narrow streams (< 18b half-width): prevents small
                    // sloped mountain streams from exposing hanging 1-block water walls without disturbing wide riverbanks.
                    if (this.v3Hydrology
                        && width * this.scale < 18.0
                        && bedOffset >= -0.95
                        && covers
                        && tunnel < 0.55
                        && open > 0.0
                        && segment.waterfallSite() < 0.0
                        && height > 63.0) {
                        double rimTarget = height + 1.05;
                        if (surface - match.carve < rimTarget && rimTarget - surface <= 6.5) {
                            double rimOuter = width * 1.08 + 2.4 / this.scale;
                            double rimFadeEnd = Math.min(width + bankRun, rimOuter + Math.max(5.0 / this.scale, bankRun * 0.40));
                            double rimWeight = (1.0 - TerrainNoise.smoother(rimOuter, Math.max(rimOuter + 1.0E-4, rimFadeEnd), bankDistance))
                                * open
                                * segOverburdenFade;
                            if (rimWeight > 0.0) {
                                double baseY = Math.min(surface, rimTarget);
                                double floorY = TerrainNoise.lerp(baseY, rimTarget, rimWeight);
                                if (floorY > match.bankFloor) {
                                    match.bankFloor = floorY;
                                }
                            }
                        }
                    }
                }

                boolean openWet = bedOffset < 0.0 && tunnel < 0.55 && covers;
                boolean tunnelWet = !openWet && (core || bore > 0.0 && bedOffset < 0.0) && covers;
                boolean wet = openWet || tunnelWet;
                double priority = openWet
                    ? (this.v3Hydrology ? 3.0 : 2.0) + 1.0 / (1.0 + separation)
                    : (tunnelWet ? 2.0 + 1.0 / (1.0 + separation) : Math.min(1.9, score));
                match.competitor = Math.max(match.competitor, Math.min(match.score, priority));
                if (!(priority < match.score) && (priority != match.score || !(height >= match.water))) {
                    match.score = priority;
                    match.wet = wet;
                    match.span = 2.0 * width * this.scale;
                    if (this.riverRework) {
                        match.param = t;
                        match.lateral = bank * distance;
                        match.bend = bend;
                        match.covers = covers;
                    }

                    match.reach = segment;
                    match.water = height;
                    match.influence = influence;
                    match.distance = distance;
                    match.bedOffset = bedOffset;
                    match.drop = (int)Math.floor(segment.curtainDrop(t, distance));
                    double length = Math.max(1.0E-8, Math.hypot(dx, dz));
                    match.directionX = dx / length;
                    match.directionZ = dz / length;
                    match.caveCeiling = vault;
                    match.caveDepth = core ? centerDepth : Math.max(0.0, -match.bedOffset) * bore;
                    match.passageCore = core;
                }
            }
        }
    }

    private int index(int i, int j) {
        return i + j * this.side;
    }

    private double width(double flow, double waterHeight) {
        double demand = Math.min(1.0, Math.sqrt(flow / 510.0));
        double typical = TerrainNoise.lerp(this.minimumWidth, this.maximumWidth, this.meanWidth);
        double width = demand < 0.43
            ? TerrainNoise.lerp(this.minimumWidth, typical, demand / 0.43)
            : TerrainNoise.lerp(typical, this.maximumWidth, (demand - 0.43) / 0.57);
        double floodplain = 1.0 - TerrainNoise.smooth(79.0, 239.0, waterHeight);
        double cap = TerrainNoise.lerp(Math.min(this.maximumWidth, 31.0 / this.scale), this.maximumWidth, floodplain);
        return Math.max(Math.ulp(1.0), Math.min(cap, width));
    }

    private double channelCut(double flow) {
        double demand = Math.min(1.0, Math.sqrt(flow / 570.0));
        double typical = TerrainNoise.lerp(this.minimumDepth, this.maximumDepth, this.meanDepth);
        return demand < 0.45
            ? TerrainNoise.lerp(this.minimumDepth, typical, demand / 0.45)
            : TerrainNoise.lerp(typical, this.maximumDepth, (demand - 0.45) / 0.55);
    }

    Drainage.HydroFields hydroFields() {
        return this.hydroFields;
    }

    RockMix upstreamRockMixAt(double islandX, double islandZ) {
        if (this.reachRockMix != null && this.index != null) {
            double x = islandX - this.island.originX;
            double z = islandZ - this.island.originZ;
            Drainage.RockMixProbe probe = ROCK_MIX_PROBE.get();
            probe.reset();
            this.findRockMix(this.index, x, z, probe);
            return probe.bestIndex >= 0 ? this.reachRockMix[probe.bestIndex] : RockMix.NONE;
        } else {
            return RockMix.NONE;
        }
    }

    List<Drainage.ConfluenceInfo> surveyConfluences() {
        return this.confluences;
    }

    private RockMix[] mapReachRockMix(RiverReach[] segments, RockMix[] rockMixGrid) {
        if (this.indexedSegments.length == 0) {
            return new RockMix[0];
        }

        IdentityHashMap<RiverReach, Integer> cellByReach = new IdentityHashMap<>(this.indexedSegments.length * 2);

        for (int c = 0; c < segments.length; c++) {
            if (segments[c] != null) {
                cellByReach.put(segments[c], c);
            }
        }

        RockMix[] mapped = new RockMix[this.indexedSegments.length];

        for (int i = 0; i < this.indexedSegments.length; i++) {
            Integer cellIdx = cellByReach.get(this.indexedSegments[i]);
            mapped[i] = cellIdx != null ? rockMixGrid[cellIdx] : RockMix.NONE;
        }

        return mapped;
    }

    private List<Drainage.ConfluenceInfo> buildConfluences(RiverReach[] segments, int[] downstream, int[] mainInlet, double[] flow, RockMix[] rockMixGrid) {
        int[] bestA = new int[this.cells];
        int[] bestB = new int[this.cells];
        Arrays.fill(bestA, -1);
        Arrays.fill(bestB, -1);

        for (int c = 0; c < this.cells; c++) {
            if (segments[c] != null) {
                int j = downstream[c];
                if (j >= 0 && segments[j] != null) {
                    if (bestA[j] < 0 || flow[c] > flow[bestA[j]]) {
                        bestB[j] = bestA[j];
                        bestA[j] = c;
                    } else if (bestB[j] < 0 || flow[c] > flow[bestB[j]]) {
                        bestB[j] = c;
                    }
                }
            }
        }

        List<Drainage.ConfluenceInfo> found = new ArrayList<>();

        for (int j = 0; j < this.cells; j++) {
            int a = bestA[j];
            int b = bestB[j];
            if (a >= 0 && b >= 0) {
                RiverReach reachA = segments[a];
                RiverReach reachB = segments[b];
                RiverReach reachMerged = segments[j];
                RiverReach upstreamA = mainInlet[a] >= 0 ? segments[mainInlet[a]] : null;
                RiverReach upstreamB = mainInlet[b] >= 0 ? segments[mainInlet[b]] : null;
                double tJ = reachMerged.start();
                double tA = TerrainNoise.lerp(reachA.start(), 1.0, 0.72);
                double tB = TerrainNoise.lerp(reachB.start(), 1.0, 0.72);
                double tM = TerrainNoise.lerp(reachMerged.start(), 1.0, 0.28);
                found.add(
                    new Drainage.ConfluenceInfo(
                        j,
                        a,
                        b,
                        this.toWorldBlockX(reachMerged.x(tJ)),
                        this.toWorldBlockZ(reachMerged.z(tJ)),
                        this.toWorldBlockX(reachA.x(tA)),
                        this.toWorldBlockZ(reachA.z(tA)),
                        this.toWorldBlockX(reachB.x(tB)),
                        this.toWorldBlockZ(reachB.z(tB)),
                        this.toWorldBlockX(reachMerged.x(tM)),
                        this.toWorldBlockZ(reachMerged.z(tM)),
                        flow[a],
                        flow[b],
                        flow[j],
                        rockMixGrid[a],
                        rockMixGrid[b],
                        rockMixGrid[j],
                        reachA,
                        upstreamA,
                        reachB,
                        upstreamB,
                        reachMerged
                    )
                );
            }
        }

        return List.copyOf(found);
    }

    private int toWorldBlockX(double localX) {
        return (int)Math.round((this.island.originX + localX - 6500.0) * this.scale);
    }

    private int toWorldBlockZ(double localZ) {
        return (int)Math.round((this.island.originZ + localZ - 10400.0) * this.scale);
    }

    private void findRockMix(Drainage.Node node, double x, double z, Drainage.RockMixProbe probe) {
        if (!(node.distanceSquared(x, z) >= this.mixSearchLimit)) {
            if (node.left != null) {
                this.findRockMix(node.left, x, z, probe);
                this.findRockMix(node.right, x, z, probe);
            } else {
                double pad = 18.0 / this.scale;
                double minWidth = 4.0 / this.scale;

                for (int i = node.start; i < node.end; i++) {
                    RiverReach segment = this.indexedSegments[i];
                    if (!(segment.lowerBound(x, z) >= this.mixSearchLimit)) {
                        double t = segment.project(x, z);
                        double width = segment.width(t);
                        double dist = Math.hypot(x - segment.x(t), z - segment.z(t));
                        if (!(dist > this.outer * width + pad)) {
                            boolean covers = segment.coversStation(t, x, z);
                            double metric = dist / Math.max(width, minWidth) + (covers ? 0.0 : 4.0);
                            if (metric < probe.bestScore) {
                                probe.bestScore = metric;
                                probe.bestIndex = i;
                            }
                        }
                    }
                }
            }
        }
    }

    double handAt(double worldX, double worldZ, double localSurfaceY) {
        return this.hydroFields == null ? Double.NaN : this.hydroFields.handAt(worldX - this.island.originX, worldZ - this.island.originZ, localSurfaceY);
    }

    double handAt(double worldX, double worldZ) {
        return this.hydroFields == null
            ? Double.NaN
            : this.hydroFields.handAt(worldX - this.island.originX, worldZ - this.island.originZ, this.island.height(worldX, worldZ));
    }

    double twiAt(double worldX, double worldZ) {
        if (this.hydroFields == null) {
            return Double.NaN;
        }

        double raw = this.island.height(worldX, worldZ);
        return !(raw <= 63.0) && !this.isInsideOwnLake(worldX, worldZ, raw)
            ? this.hydroFields.twiAt(worldX - this.island.originX, worldZ - this.island.originZ)
            : Double.NaN;
    }

    double twiGridAt(double worldX, double worldZ) {
        return this.hydroFields == null ? Double.NaN : this.hydroFields.twiAt(worldX - this.island.originX, worldZ - this.island.originZ);
    }

    double orographicRunoffFactorAt(double worldX, double worldZ, DoubleBinaryOperator moisture) {
        if (this.hydroFields == null) {
            return 1.0;
        }

        double x = worldX - this.island.originX;
        double z = worldZ - this.island.originZ;
        return this.deferredRunoff == null
            ? this.hydroFields.orographicRunoffFactorAt(x, z)
            : this.hydroFields.blendGrid(this.deferredRunoff.corners(x, z, moisture), x, z, false, 0.8, 1.2, 1.0);
    }

    static float runoffRatio(double flow, double base) {
        return base > 0.0 && Double.isFinite(flow) && flow != base ? (float)TerrainNoise.clamp(flow / Math.max(1.0E-6, base), 0.8, 1.2) : 1.0F;
    }

    boolean isNearLake(double worldX, double worldZ, double rawY) {
        return this.isNearLake(worldX, worldZ, rawY, 0.04);
    }

    boolean isNearLake(double worldX, double worldZ, double rawY, double edgeThreshold) {
        if (this.lakes == null) {
            return false;
        }
        List<List<LakeBasins.Basin>> buckets = this.lakes.buckets();
        if (buckets.isEmpty()) {
            return false;
        }
        int bucketSide = (int) Math.round(Math.sqrt(buckets.size()));
        double bucketSize = (double) this.island.catchmentSize() / bucketSide;
        int bi = Math.clamp((int) Math.floor((worldX - this.island.originX) / bucketSize), 0, bucketSide - 1);
        int bj = Math.clamp((int) Math.floor((worldZ - this.island.originZ) / bucketSize), 0, bucketSide - 1);
        List<LakeBasins.Basin> cellBasins = buckets.get(bj * bucketSide + bi);
        for (int i = 0; i < cellBasins.size(); i++) {
            LakeBasins.Sample sample = cellBasins.get(i).sample(worldX, worldZ, rawY);
            if (sample.interior() || sample.influence() >= edgeThreshold || sample.shoreline() >= edgeThreshold) {
                return true;
            }
        }
        return false;
    }

    private boolean isInsideOwnLake(double worldX, double worldZ, double rawY) {
        List<List<LakeBasins.Basin>> buckets = this.lakes.buckets();
        if (buckets.isEmpty()) {
            return false;
        }

        int bucketSide = (int)Math.round(Math.sqrt(buckets.size()));
        double bucketSize = (double)this.island.catchmentSize() / bucketSide;
        int bi = Math.clamp((int)Math.floor((worldX - this.island.originX) / bucketSize), 0, bucketSide - 1);
        int bj = Math.clamp((int)Math.floor((worldZ - this.island.originZ) / bucketSize), 0, bucketSide - 1);
        List<LakeBasins.Basin> cellBasins = buckets.get(bj * bucketSide + bi);

        for (int i = 0; i < cellBasins.size(); i++) {
            if (cellBasins.get(i).sample(worldX, worldZ, rawY).interior()) {
                return true;
            }
        }

        return false;
    }

    private Drainage.HydroFields buildHydroFields(
        double spacing,
        double[] gridX,
        double[] gridZ,
        double[] raw,
        int[] downstream,
        int[] order,
        int visited,
        RiverReach[] segments,
        double[] basePrecip,
        double[] baseFlow,
        TerrainSettings settings,
        DoubleBinaryOperator orographicMoisture
    ) {
        double moistureStrength = TerrainNoise.clamp(settings.option(WorldOption.OROGRAPHIC_MOISTURE), 0.0, 1.0);
        boolean modulateOrographic = orographicMoisture != null && moistureStrength > 0.0;
        double[] orogFlow = new double[this.cells];
        if (modulateOrographic) {
            for (int idx = 0; idx < this.cells; idx++) {
                double rawM = orographicMoisture.applyAsDouble(this.island.originX + gridX[idx], this.island.originZ + gridZ[idx]);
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
            System.arraycopy(baseFlow, 0, orogFlow, 0, this.cells);
        }

        double[] channelWater = new double[this.cells];
        boolean[] isLake = new boolean[this.cells];
        Arrays.fill(channelWater, Double.NaN);
        List<List<LakeBasins.Basin>> buckets = this.lakes.buckets();
        int bucketSide = buckets.isEmpty() ? 0 : (int)Math.round(Math.sqrt(buckets.size()));
        double bucketSize = bucketSide > 0 ? (double)this.island.catchmentSize() / bucketSide : 0.0;

        for (int c = 0; c < this.cells; c++) {
            if (segments[c] != null) {
                channelWater[c] = segments[c].water(0.0);
            } else if (raw[c] <= 63.0) {
                channelWater[c] = 63.0;
            }

            if (raw[c] <= 63.0) {
                isLake[c] = true;
            } else if (bucketSide > 0) {
                double wx = this.island.originX + gridX[c];
                double wz = this.island.originZ + gridZ[c];
                int bi = Math.clamp((int)Math.floor(gridX[c] / bucketSize), 0, bucketSide - 1);
                int bj = Math.clamp((int)Math.floor(gridZ[c] / bucketSize), 0, bucketSide - 1);
                List<LakeBasins.Basin> cellBasins = buckets.get(bj * bucketSide + bi);

                for (int b = 0; b < cellBasins.size(); b++) {
                    if (cellBasins.get(b).sample(wx, wz, raw[c]).interior()) {
                        isLake[c] = true;
                        break;
                    }
                }
            }
        }

        return computeHydroFields(this.side, spacing, this.scale, gridX, gridZ, raw, downstream, order, visited, channelWater, isLake, orogFlow, baseFlow);
    }

    static double orographicPrecipFactor(double rawMoisture, double moistureStrength) {
        double strength = TerrainNoise.clamp(moistureStrength, 0.0, 1.0);
        if (!(strength <= 0.0) && Double.isFinite(rawMoisture)) {
            double normM = TerrainNoise.clamp(rawMoisture * strength / 0.25, -1.0, 1.0);
            return TerrainNoise.clamp(1.0 + 0.2 * normM, 0.8, 1.2);
        } else {
            return 1.0;
        }
    }

    static Drainage.HydroFields computeHydroFields(
        int side,
        double spacing,
        double scale,
        double[] x,
        double[] z,
        double[] raw,
        int[] downstream,
        int[] order,
        int visited,
        double[] channelWater,
        boolean[] isLake,
        double[] orogFlow,
        double[] baseFlow
    ) {
        int cells = side * side;
        double contourWidth = Math.max(1.0, spacing * scale);
        double cellArea = contourWidth * contourWidth;
        double[] area = new double[cells];
        Arrays.fill(area, cellArea);

        for (int k = visited - 1; k >= 0; k--) {
            int current = order[k];
            int drain = downstream[current];
            if (drain >= 0) {
                area[drain] += area[current];
            }
        }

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
            if (receiver[c] < 0) {
                int d = downstream[c];
                if (d >= 0 && receiver[d] >= 0) {
                    receiver[c] = receiver[d];
                    channelZ[c] = channelZ[d];
                }
            }
        }

        float[] gridX = new float[cells];
        float[] gridZ = new float[cells];
        float[] rawGrid = new float[cells];
        float[] channelZGrid = new float[cells];
        float[] twiGrid = new float[cells];
        float[] runoffFactorGrid = new float[cells];
        boolean anyRunoffModulation = false;

        for (int c = 0; c < cells; c++) {
            gridX[c] = (float)x[c];
            gridZ[c] = (float)z[c];
            rawGrid[c] = (float)raw[c];
            if (Double.isFinite(channelZ[c])) {
                channelZGrid[c] = (float)channelZ[c];
            } else {
                channelZGrid[c] = Float.NaN;
            }

            if ((isLake == null || !isLake[c]) && !(raw[c] <= 63.0)) {
                double specificArea = area[c] / contourWidth;
                double tanBeta = 0.0;
                int d = downstream[c];
                if (d >= 0) {
                    double dist = Math.max(1.0, Math.hypot(x[c] - x[d], z[c] - z[d]) * scale);
                    tanBeta = Math.max(0.0, (raw[c] - raw[d]) / dist);
                }

                double rawTwi = Math.log(Math.max(1.0, specificArea) / Math.max(tanBeta, 0.01));
                twiGrid[c] = (float)TerrainNoise.clamp(rawTwi, 0.0, 14.0);
            } else {
                twiGrid[c] = Float.NaN;
            }

            float factor = orogFlow != null && baseFlow != null ? runoffRatio(orogFlow[c], baseFlow[c]) : 1.0F;
            if (factor != 1.0F) {
                anyRunoffModulation = true;
            }

            runoffFactorGrid[c] = factor;
        }

        return new Drainage.HydroFields(
            side, spacing, scale, gridX, gridZ, rawGrid, channelZGrid, twiGrid, runoffFactorGrid, receiver, anyRunoffModulation
        );
    }

    record Channel(
        double influence,
        double distance,
        double water,
        double bedOffset,
        int waterfallDrop,
        double waterfallX,
        double waterfallZ,
        double caveCeiling,
        double caveDepth,
        double carve,
        boolean passageCore,
        boolean wet,
        double span,
        double bankFloor
    ) {
        Channel(
            double influence,
            double distance,
            double water,
            double bedOffset,
            int waterfallDrop,
            double waterfallX,
            double waterfallZ,
            double caveCeiling,
            double caveDepth,
            double carve,
            boolean passageCore,
            boolean wet,
            double span
        ) {
            this(influence, distance, water, bedOffset, waterfallDrop, waterfallX, waterfallZ,
                caveCeiling, caveDepth, carve, passageCore, wet, span, Double.NEGATIVE_INFINITY);
        }
    }

    record ConfluenceInfo(
        int junctionCell,
        int tributaryACell,
        int tributaryBCell,
        int junctionBlockX,
        int junctionBlockZ,
        int branchABlockX,
        int branchABlockZ,
        int branchBBlockX,
        int branchBBlockZ,
        int mergedBlockX,
        int mergedBlockZ,
        double flowA,
        double flowB,
        double flowMerged,
        RockMix mixA,
        RockMix mixB,
        RockMix mixMerged,
        RiverReach reachA,
        RiverReach upstreamA,
        RiverReach reachB,
        RiverReach upstreamB,
        RiverReach reachMerged
    ) {
    }

    private record Direction(double x, double z, double length) {
        static Drainage.Direction between(double fromX, double fromZ, double toX, double toZ) {
            double dx = toX - fromX;
            double dz = toZ - fromZ;
            double length = Math.max(Math.ulp(1.0), Math.hypot(dx, dz));
            return new Drainage.Direction(dx / length, dz / length, length);
        }

        Drainage.Direction forReach(Drainage.Direction chord, boolean tributary) {
            double alignment = this.x * chord.x + this.z * chord.z;
            double weight = tributary ? TerrainNoise.lerp(0.61, 1.0, TerrainNoise.smooth(-0.26, 0.75, alignment)) : 1.0;
            Drainage.Direction blended = between(0.0, 0.0, TerrainNoise.lerp(chord.x, this.x, weight), TerrainNoise.lerp(chord.z, this.z, weight));
            double tributaryHandle = tributary ? TerrainNoise.lerp(0.41, 1.0, TerrainNoise.smooth(-0.48, 0.7, alignment)) : 1.0;
            return new Drainage.Direction(blended.x, blended.z, Math.min(chord.length, this.length) * tributaryHandle);
        }
    }

    static final class HydroFields {
        private final int side;
        private final double spacing;
        private final double scale;
        private final float[] gridX;
        private final float[] gridZ;
        private final float[] rawGrid;
        private final float[] channelZGrid;
        private final float[] twiGrid;
        private final float[] runoffFactorGrid;
        private final int[] receiverGrid;
        private final boolean anyRunoffModulation;

        HydroFields(
            int side,
            double spacing,
            double scale,
            float[] gridX,
            float[] gridZ,
            float[] rawGrid,
            float[] channelZGrid,
            float[] twiGrid,
            float[] runoffFactorGrid,
            int[] receiverGrid,
            boolean anyRunoffModulation
        ) {
            this.side = side;
            this.spacing = spacing;
            this.scale = scale;
            this.gridX = gridX;
            this.gridZ = gridZ;
            this.rawGrid = rawGrid;
            this.channelZGrid = channelZGrid;
            this.twiGrid = twiGrid;
            this.runoffFactorGrid = runoffFactorGrid;
            this.receiverGrid = receiverGrid;
            this.anyRunoffModulation = anyRunoffModulation;
        }

        int side() {
            return this.side;
        }

        double spacing() {
            return this.spacing;
        }

        double scale() {
            return this.scale;
        }

        float handNode(int idx) {
            float ch = this.channelZGrid[idx];
            return Float.isFinite(ch) ? (float)Math.max(0.0, this.rawGrid[idx] - ch) : Float.NaN;
        }

        float twiNode(int idx) {
            return this.twiGrid[idx];
        }

        float runoffFactorNode(int idx) {
            return this.runoffFactorGrid[idx];
        }

        int receiverNode(int idx) {
            return this.receiverGrid[idx];
        }

        double handAt(double lx, double lz, double localSurfaceY) {
            if (!Double.isFinite(localSurfaceY)) {
                return this.handAt(lx, lz);
            }

            double localChannelZ = this.channelZAt(lx, lz);
            return !Double.isFinite(localChannelZ) ? Double.NaN : Math.max(0.0, localSurfaceY - localChannelZ);
        }

        double handAt(double lx, double lz) {
            double localRaw = this.blendGrid(this.rawGrid, lx, lz, true, Double.NEGATIVE_INFINITY, Double.POSITIVE_INFINITY, Double.NaN);
            double localChannelZ = this.channelZAt(lx, lz);
            return !Double.isFinite(localRaw) || !Double.isFinite(localChannelZ) ? Double.NaN : Math.max(0.0, localRaw - localChannelZ);
        }

        double channelZAt(double lx, double lz) {
            return this.blendGrid(this.channelZGrid, lx, lz, true, Double.NEGATIVE_INFINITY, Double.POSITIVE_INFINITY, Double.NaN);
        }

        double twiAt(double lx, double lz) {
            return this.blendGrid(this.twiGrid, lx, lz, false, 0.0, 14.0, Double.NaN);
        }

        double orographicRunoffFactorAt(double lx, double lz) {
            return !this.anyRunoffModulation ? 1.0 : this.blendGrid(this.runoffFactorGrid, lx, lz, false, 0.8, 1.2, 1.0);
        }

        private double blendGrid(float[] grid, double lx, double lz, boolean requireSameReceiver, double minVal, double maxVal, double fallback) {
            if (this.side <= 0) {
                return fallback;
            }

            if (this.side == 1) {
                float v = grid[0];
                return Float.isFinite(v) && (!requireSameReceiver || this.receiverGrid[0] >= 0) ? v : fallback;
            }

            int i0 = Math.clamp((int)Math.floor(lx / this.spacing), 0, this.side - 2);
            int j0 = Math.clamp((int)Math.floor(lz / this.spacing), 0, this.side - 2);
            int c00 = i0 + j0 * this.side;
            int c10 = c00 + 1;
            int c01 = c00 + this.side;
            int c11 = c01 + 1;
            double d0 = this.distSq(lx, lz, c00);
            double d1 = this.distSq(lx, lz, c10);
            double d2 = this.distSq(lx, lz, c01);
            double d3 = this.distSq(lx, lz, c11);
            int anchor = c00;
            double bestD = d0;
            if (d1 < bestD) {
                bestD = d1;
                anchor = c10;
            }

            if (d2 < bestD) {
                bestD = d2;
                anchor = c01;
            }

            if (d3 < bestD) {
                bestD = d3;
                anchor = c11;
            }

            int anchorRecv = this.receiverGrid[anchor];
            float anchorVal = grid[anchor];
            if (Float.isFinite(anchorVal) && (!requireSameReceiver || anchorRecv >= 0)) {
                if (bestD <= 1.0E-9) {
                    return anchorVal;
                }

                float anchorRaw = this.rawGrid[anchor];
                boolean anchorClosed = anchorRecv < 0;
                double wSum = 0.0;
                double vSum = 0.0;
                boolean allSame = true;
                if (this.eligible(grid, c00, anchorRecv, anchorRaw, anchorClosed, requireSameReceiver)) {
                    double w = 1.0 / d0;
                    wSum += w;
                    vSum += w * grid[c00];
                    if (grid[c00] != anchorVal) {
                        allSame = false;
                    }
                }

                if (this.eligible(grid, c10, anchorRecv, anchorRaw, anchorClosed, requireSameReceiver)) {
                    double w = 1.0 / d1;
                    wSum += w;
                    vSum += w * grid[c10];
                    if (grid[c10] != anchorVal) {
                        allSame = false;
                    }
                }

                if (this.eligible(grid, c01, anchorRecv, anchorRaw, anchorClosed, requireSameReceiver)) {
                    double w = 1.0 / d2;
                    wSum += w;
                    vSum += w * grid[c01];
                    if (grid[c01] != anchorVal) {
                        allSame = false;
                    }
                }

                if (this.eligible(grid, c11, anchorRecv, anchorRaw, anchorClosed, requireSameReceiver)) {
                    double w = 1.0 / d3;
                    wSum += w;
                    vSum += w * grid[c11];
                    if (grid[c11] != anchorVal) {
                        allSame = false;
                    }
                }

                return !allSame && !(wSum <= 0.0) ? TerrainNoise.clamp(vSum / wSum, minVal, maxVal) : anchorVal;
            } else {
                return fallback;
            }
        }

        private boolean eligible(float[] grid, int corner, int anchorRecv, float anchorRaw, boolean anchorClosed, boolean requireSameReceiver) {
            if (!Float.isFinite(grid[corner])) {
                return false;
            } else if (Math.abs(this.rawGrid[corner] - anchorRaw) > 28.0) {
                return false;
            } else {
                return requireSameReceiver ? this.receiverGrid[corner] == anchorRecv : this.receiverGrid[corner] < 0 == anchorClosed;
            }
        }

        private double distSq(double lx, double lz, int idx) {
            double dx = lx - this.gridX[idx];
            double dz = lz - this.gridZ[idx];
            return dx * dx + dz * dz;
        }
    }

    private static final class Match {
        private RiverReach reach;
        private double score;
        private double competitor;
        private double surface;
        private double carve;
        private double bankFloor = Double.NEGATIVE_INFINITY;
        private RiverReach excludeReach;
        private double maxWaterCeiling = Double.POSITIVE_INFINITY;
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
        private double span;
        private double param;
        private double lateral;
        private double bend;
        private boolean covers;
        private boolean passageCore;
        private boolean hasGrain;

        private void reset() {
            this.reach = null;
            this.score = 0.0;
            this.competitor = 0.0;
            this.surface = Double.NaN;
            this.carve = 0.0;
            this.bankFloor = Double.NEGATIVE_INFINITY;
            this.excludeReach = null;
            this.maxWaterCeiling = Double.POSITIVE_INFINITY;
            this.wet = false;
            this.bench = 0.0;
            this.hasGrain = false;
        }
    }

    private record Node(int start, int end, double minX, double maxX, double minZ, double maxZ, double invWidthSquared, Drainage.Node left, Drainage.Node right) {
        double distanceSquared(double x, double z) {
            double dx = Math.max(0.0, Math.max(this.minX - x, x - this.maxX));
            double dz = Math.max(0.0, Math.max(this.minZ - z, z - this.maxZ));
            return (dx * dx + dz * dz) * this.invWidthSquared;
        }
    }

    private static final class RockMixProbe {
        private int bestIndex;
        private double bestScore;

        private void reset() {
            this.bestIndex = -1;
            this.bestScore = Double.POSITIVE_INFINITY;
        }
    }

    record SourcePoint(double x, double z, int waterY, double dirX, double dirZ) {
    }

    private record TrunkPlan(int[] outlets, boolean[] mouths, boolean[] promoted, double[] ceilings) {
    }
}
