package dev.stratafront.terrain;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReferenceArray;

import static dev.stratafront.terrain.BiomeKind.*;
import static dev.stratafront.terrain.TerrainNoise.*;
import static dev.stratafront.terrain.WorldOption.*;

public final class TerrainEngine {
    public static final int MIN_Y = -64;
    public static final int HEIGHT = 1792;
    public static final int SEA_LEVEL = 63;
    public static final int NO_WATER = Integer.MIN_VALUE;
    public static final WorldBounds DEFAULT_BOUNDS = new WorldBounds(MIN_Y, MIN_Y + HEIGHT, SEA_LEVEL);
    private static final int ISLAND_CACHE_SIZE = 32;
    private static final int COLUMN_CACHE_SIDE = 256;
    private static final int COLUMN_CACHE_MASK = COLUMN_CACHE_SIDE - 1;
    private static final int COLUMN_CACHE_SIZE = COLUMN_CACHE_SIDE * COLUMN_CACHE_SIDE;
    private static final int HABITAT_CACHE_SIZE = 4096;
    private static final int HABITAT_CACHE_MASK = HABITAT_CACHE_SIZE - 1;
    static final double ORIGIN_X = 6500;
    static final double ORIGIN_Z = 10_400;

    private static final Climate[] LAND = {
        new Climate(PLAINS,           0.12, -0.22, 5300, 0.19),
        new Climate(MEADOW,           0.04,  0.06, 4300, 0.12),
        new Climate(FLOWER_FOREST,    0.18,  0.39, 1700, -0.02),
        new Climate(FOREST,           0.16,  0.26, 2050, 0.06),
        new Climate(BIRCH_FOREST,     0.00,  0.43, 2500, 0.065),
        new Climate(DARK_FOREST,      0.02,  0.72, 1760, 0.01),
        new Climate(TAIGA,           -0.45,  0.24, 2750, 0.04),
        new Climate(OLD_GROWTH_PINE_TAIGA, -0.38, 0.52, 2090, 0.01),
        new Climate(SNOWY_TAIGA,     -0.76,  0.42, 2500, 0.02),
        new Climate(SAVANNA,          0.58, -0.28, 3300, 0.01),
        new Climate(DESERT,           0.75, -0.68, 3900, 0.04),
        new Climate(BADLANDS,         0.94, -0.50, 3200, 0.00),
        new Climate(WOODED_BADLANDS,  0.84, -0.30, 2300, -0.02),
        new Climate(JUNGLE,           0.66,  0.66, 3100, 0.01),
        new Climate(BAMBOO_JUNGLE,    0.87,  0.83, 2200, 0.00),
        new Climate(SWAMP,            0.24,  0.68, 2100, 0.13),
        new Climate(MANGROVE_SWAMP,   0.63,  0.75, 1820, 0.09),
        new Climate(CHERRY_GROVE,     0.25,  0.20, 2300, 0.04),
        new Climate(GROVE,           -0.46,  0.44, 2300, 0.06),
        new Climate(SNOWY_PLAINS,    -0.72, -0.21, 3900, 0.10),
        // StrataFront 0.11.0 signature realistic geo-biomes (note: DAPPLED_FOREST and Pale Garden excluded)
        new Climate(SHIELD,          -0.24,  0.34, 2400, 0.03),
        new Climate(DESERT_OASIS,     0.78, -0.62,  950, -0.18),
        new Climate(BRYCE_HOODOOS,    0.88, -0.44, 1850, 0.01),
        new Climate(YOSEMITE_VALLEY,  0.08,  0.22, 1900, 0.02),
        new Climate(TSINGY_SPIRES,    0.72,  0.58, 1700, 0.00),
        new Climate(WHITE_CLIFFS,     0.06,  0.32, 1750, -0.12)
    };
    private static final Climate[] PEAKS = {
        new Climate(JAGGED_PEAKS, -0.39, 0.30, 2000, 0.09),
        new Climate(STONY_PEAKS,   0.13, -0.33, 1800, 0.00),
        new Climate(FROZEN_PEAKS, -0.92, 0.19, 2150, 0.01)
    };
    private static final Climate[] COAST = {
        new Climate(BEACH, 0.35, -0.24, 2500, 0.20), new Climate(STONY_SHORE, -0.31, 0.22, 1600, 0.00)
    };
    private static final Climate[] WATER = {
        new Climate(OCEAN, 0.31, 0.20, 3500, 0.00), new Climate(DEEP_OCEAN, 0.25, -0.10, 4100, 0.00),
        new Climate(FROZEN_OCEAN, -0.88, 0.18, 2800, 0.00)
    };
    private static final Climate[] STREAM = {
        new Climate(RIVER, 0.30, 0.20, 2900, 0.10), new Climate(FROZEN_RIVER, -0.88, 0.20, 2100, 0.00)
    };

    private static final Rock[] FOLD = {
        Rock.STONE, Rock.ANDESITE, Rock.STONE, Rock.DIORITE, Rock.GRANITE, Rock.STONE,
        Rock.TUFF, Rock.ANDESITE, Rock.STONE, Rock.DIORITE, Rock.STONE, Rock.COBBLESTONE,
        Rock.STONE, Rock.GRANITE, Rock.ANDESITE, Rock.STONE
    };

    private final long seed;
    private final WorldBounds bounds;
    private final TectonicCaveGenerator caves;
    private final CaveEntrances entrances;
    private final TerrainSettings settings;
    private final double scale;
    private final double duneHeight;
    private final double boundaryWarp;
    private final double temperatureScale, humidityScale, cooling, altitudeRain, continentality;
    private final double patchScale, patchWeight, habitatWeight, heatWeight, wetWeight, peakThreshold, rockExposure;
    private final double deepslateY, strataThickness;
    private final LakeBasins lakes;
    private final List<Candidate> land;
    private final List<Candidate> peaks;
    private final List<Candidate> coast;
    private final List<Candidate> water;
    private final List<Candidate> stream;
    private final ConcurrentHashMap<Long, Cell> cells = new ConcurrentHashMap<>();
    private final AtomicLong cellClock = new AtomicLong();
    private final AtomicReferenceArray<CachedColumn> columnCache = new AtomicReferenceArray<>(COLUMN_CACHE_SIZE);
    private final AtomicReferenceArray<CachedHabitat> habitatCache = new AtomicReferenceArray<>(HABITAT_CACHE_SIZE);
    private final ThreadLocal<Cell> lastCell = new ThreadLocal<>();
    private final ThreadLocal<ReliefGrid> reliefGrid;

    public TerrainEngine(long seed, TerrainSettings settings) {
        this(seed, settings, DEFAULT_BOUNDS);
    }

    public TerrainEngine(long seed, TerrainSettings settings, WorldBounds bounds) {
        this.bounds = bounds;
        this.settings = settings;
        caves = new TectonicCaveGenerator(seed, bounds, settings, this::surfaceHeight);
        entrances = new CaveEntrances(seed, this);
        this.seed = seed;
        scale = settings.effectiveScale();
        reliefGrid = ThreadLocal.withInitial(() -> new ReliefGrid(scale, settings.mountains() > 0));
        duneHeight = Math.min(HEIGHT, settings.landscape().duneHeight());
        boundaryWarp = Math.min(4, settings.natural().boundaryWarp());
        temperatureScale = clamp(settings.option(TEMPERATURE_NOISE_SCALE), 0.02, 100);
        humidityScale = clamp(settings.option(HUMIDITY_NOISE_SCALE), 0.02, 100);
        cooling = clamp(settings.option(ALTITUDE_COOLING), 0, 6);
        altitudeRain = clamp(settings.option(ALTITUDE_RAIN), 0, 6);
        continentality = clamp(settings.option(CONTINENTALITY), 0, 6);
        patchScale = clamp(settings.option(BIOME_PATCH_SCALE), 0.005, 100);
        patchWeight = clamp(settings.option(BIOME_PATCH_WEIGHT), 0, 20);
        habitatWeight = clamp(settings.option(BIOME_HABITAT_WEIGHT), 0, 20);
        heatWeight = clamp(settings.option(BIOME_TEMPERATURE_WEIGHT), 0, 20);
        wetWeight = clamp(settings.option(BIOME_HUMIDITY_WEIGHT), 0, 20);
        peakThreshold = clamp(settings.option(BIOME_PEAK_THRESHOLD), 0, HEIGHT);
        rockExposure = clamp(settings.option(ROCK_EXPOSURE), 0, 5);
        deepslateY = clamp(settings.option(DEEPSLATE_Y), -2000, 2000);
        strataThickness = clamp(settings.option(STRATA_THICKNESS), 8, 200);
        lakes = new LakeBasins(seed, settings);
        land = candidates(LAND);
        peaks = candidates(PEAKS);
        coast = candidates(COAST);
        water = candidates(WATER);
        stream = candidates(STREAM);
    }

    public CaveEntrances entrances() {
        return entrances;
    }

    public TectonicCaveGenerator caves() {
        return caves;
    }

    public int ridgeCountAt(int x, int z) {
        return cell(x / scale + ORIGIN_X, z / scale + ORIGIN_Z).island.ridgeCount();
    }

    public double coastalCliffDropAt(int x, int z) {
        double sx = x / scale + ORIGIN_X;
        double sz = z / scale + ORIGIN_Z;
        return cell(sx, sz).island.coastalCliffDrop(sx, sz);
    }

    public double inlandAt(int x, int z) {
        double sx = x / scale + ORIGIN_X;
        double sz = z / scale + ORIGIN_Z;
        return cell(sx, sz).island.inlandAt(sx, sz);
    }

    int surfaceHeight(int x, int z) {
        Cell saved = lastCell.get();
        try {
            return sample(x, z).height();
        } finally {
            lastCell.set(saved);
        }
    }

    /** Shared lock-free cache for ForestDecorator's 16x16 wooded-habitat grid probes. */
    public int cachedHabitat(int gx, int gz) {
        int slot = ((gx * 73856093) ^ (gz * 19349663)) & HABITAT_CACHE_MASK;
        CachedHabitat entry = habitatCache.get(slot);
        if (entry != null && entry.gx == gx && entry.gz == gz) {
            return entry.wooded ? 1 : 0;
        }
        return -1;
    }

    public void cacheHabitat(int gx, int gz, boolean wooded) {
        int slot = ((gx * 73856093) ^ (gz * 19349663)) & HABITAT_CACHE_MASK;
        habitatCache.set(slot, new CachedHabitat(gx, gz, wooded));
    }

    public WorldBounds bounds() {
        return bounds;
    }

    public TerrainSettings settings() {
        return settings;
    }

    public Column sample(int x, int z) {
        int slot = (x & COLUMN_CACHE_MASK) | ((z & COLUMN_CACHE_MASK) << 8);
        CachedColumn cached = columnCache.get(slot);
        if (cached != null && cached.x() == x && cached.z() == z) {
            return cached.column();
        }
        Column computed = computeColumn(x, z);
        columnCache.set(slot, new CachedColumn(x, z, computed));
        return computed;
    }

    Column computeColumn(int x, int z) {
        double sampleX = x / scale + ORIGIN_X;
        double sampleZ = z / scale + ORIGIN_Z;
        Cell cell = cell(sampleX, sampleZ);
        Island island = cell.island;
        ReliefGrid relief = reliefGrid.get();
        relief.sample(island, sampleX, sampleZ, scale);
        double raw = relief.height();
        double slope = relief.slope();
        Island.CoastalSample coastal = island.sampleCoastal(sampleX, sampleZ);
        double coastalDrop = coastal.drop();
        double inland = coastal.inland();

        double climateX = sampleX + boundaryWarp * (230 * simplex(seed + 513, sampleX, sampleZ, 2600)
            + 62 * simplex(seed + 514, sampleX, sampleZ, 1090));
        double climateZ = sampleZ + boundaryWarp * (196 * simplex(seed + 515, sampleX, sampleZ, 2260)
            + 56 * simplex(seed + 516, sampleX, sampleZ, 970));
        double temperature = clamp(settings.temperature() + 0.90 * noise(seed + 500, climateX, climateZ, 7800 * temperatureScale)
            + 0.19 * noise(seed + 501, climateX, climateZ, 2960 * temperatureScale) - 0.66 * cooling * smoother(95, 1550, raw), -1.5, 1.5);
        double humidity = clamp(settings.humidity() + 0.91 * noise(seed + 505, climateX, climateZ, 5600 * humidityScale)
            + 0.21 * noise(seed + 506, climateX, climateZ, 1920 * humidityScale) + 0.14 * continentality * (1 - smoother(63, 154, raw))
            - 0.095 * altitudeRain * smoother(310, 950, raw), -1.5, 1.5);

        BiomeKind biome;
        int waterLevel = NO_WATER;
        double surface = raw;
        double channelInfluence = 0;
        double lakeInfluence = 0;
        double lakeShoreline = 0;
        double lakeFlora = 0;
        boolean lake = false;
        boolean river = false;
        int waterfallDrop = 0;
        double waterfallX = 0;
        double waterfallZ = 0;
        double hydraulicHead = NO_WATER;
        Selection selected = Selection.NONE;
        UndergroundRiver underground = UndergroundRiver.NONE;
        if (raw < SEA_LEVEL - 9) {
            waterLevel = SEA_LEVEL;
            biome = choose(water, OCEAN, climateX, climateZ, temperature, humidity, raw, slope).biome();
        } else {
            Drainage drainage = cell.drainage(settings, lakes);
            LakeBasins.Sample basin = lakes.sample(sampleX, sampleZ, raw, island, drainage.lakes(), this::neighborLakes);
            Drainage.Channel channel = drainage.channel(sampleX, sampleZ, raw);
            channelInfluence = channel.influence();
            lakeInfluence = basin.influence();
            lakeShoreline = basin.shoreline();
            lakeFlora = basin.flora();
            double resolved = channel.water();
            int head = (int) Math.floor(resolved + 1e-8);
            int vault = head + (int) Math.floor(channel.caveCeiling());
            double regionalHumidity = humidity;
            humidity = terrainHumidity(humidity, slope, channelInfluence, lakeShoreline);
            // Water changes the local undergrowth, but a single bank cannot redraw a climate region.
            selected = choose(land, PLAINS, climateX, climateZ, temperature, lerp(regionalHumidity, humidity, 0.40), raw, slope);
            biome = selected.biome();
            // Signature geo-biome micro-relief sculpting (Desert Oasis, Bryce Hoodoos, Tsingy Spires, Yosemite Valley)
            if (biome == DESERT_OASIS && channelInfluence < 0.2 && lakeInfluence < 0.2 && raw > SEA_LEVEL + 4) {
                double oasisPocket = 0.5 + 0.5 * simplex(seed + 601, x, z, 52.0);
                double dip = smoother(0.56, 0.86, oasisPocket) * 7.5;
                surface -= dip;
                if (dip > 3.2 && slope < 0.32) {
                    int oasisWater = (int) Math.floor(raw - 3.0);
                    if (surface < oasisWater) {
                        waterLevel = oasisWater;
                        lake = true;
                        lakeFlora = Math.max(lakeFlora, 0.72);
                    }
                }
            } else if (biome == BRYCE_HOODOOS && channelInfluence < 0.25 && lakeInfluence < 0.25) {
                double cellRidge = Math.abs(simplex(seed + 611, x, z, 26.0)) * 0.65
                    + Math.abs(simplex(seed + 612, x, z, 11.5)) * 0.35;
                double spire = Math.pow(smoother(0.32, 0.76, cellRidge), 1.65);
                double stepped = Math.floor(spire * 6.0) / 6.0 * 0.45 + spire * 0.55;
                surface += stepped * 22.0 * (1.0 - smooth(0.45, 1.1, slope));
            } else if (biome == TSINGY_SPIRES && channelInfluence < 0.25 && lakeInfluence < 0.25) {
                double needleA = 1.0 - Math.abs(simplex(seed + 621, x, z, 14.0));
                double needleB = 1.0 - Math.abs(simplex(seed + 622, x * 1.15, z * 0.92, 9.5));
                double spike = Math.pow(clamp(needleA * needleB, 0.0, 1.0), 2.8);
                surface += spike * 20.0 * (1.0 - smooth(0.50, 1.15, slope));
            } else if (biome == YOSEMITE_VALLEY && slope > 0.36 && slope < 1.4) {
                // Accentuate sheer granite monolith walls around a calm forested valley floor
                surface += smoother(0.36, 0.95, slope) * 18.0;
            }
            if (duneHeight > 0 && selected.dryLandscape() > 0 && biome != DESERT_OASIS) {
                double duneCover = selected.dryLandscape() * lerp(1, 0.42, selected.redSediments());
                surface += dunes(sampleX, sampleZ) * duneCover * (1 - smooth(0.15, 0.55, slope))
                    * smooth(SEA_LEVEL + 2, SEA_LEVEL + 30, raw) * (1 - Math.max(channelInfluence, lakeInfluence));
            }
            double landApron = smoother(SEA_LEVEL - 9, SEA_LEVEL + 2, raw);
            double lakeCut = lakeInfluence == 0 ? 0 : raw - basin.bed();
            double riverCut = channel.carve() * (1 - basin.interiorBlend());
            surface -= landApron * Math.max(riverCut, lakeCut);
            if (channel.caveCeiling() >= 1.5 && channel.caveDepth() > 0) {
                double lipJitter = simplex(seed + 733, x, z, 9.5) * 1.65
                    + simplex(seed + 739, x, z, 3.8) * 0.65;
                double roofThreshold = basin.interior() ? 5.5 : 3.5;
                double effectiveCover = (surface - vault) + lipJitter;
                if (effectiveCover >= roofThreshold) {
                    // Gently arch the ceiling slightly higher near portal mouths for an organic stone vault.
                    int archLift = (int) Math.round(smoother(roofThreshold + 4.5, roofThreshold, effectiveCover) * 1.8);
                    int maxSafeVault = (int) Math.floor(surface - (basin.interior() ? 4.0 : 2.5));
                    int carvedVault = Math.min(maxSafeVault, vault + archLift);
                    if (carvedVault >= head + 2) {
                        int bed = Math.min(head - 1, (int) Math.floor(resolved - channel.caveDepth()));
                        underground = new UndergroundRiver(bed, head, carvedVault, channel.waterfallDrop());
                        channelInfluence = 0;
                    }
                } else if (!basin.interior()) {
                    // Smoothly taper the portal brow down into the open river channel over ~7 blocks instead of a knife-edge cut.
                    double openBlend = smoother(roofThreshold, roofThreshold - 7.0, effectiveCover);
                    double invert = resolved - Math.max(1, channel.caveDepth());
                    surface = lerp(surface, Math.min(surface, invert), landApron * openBlend);
                }
            }
            if (basin.interior() && surface < basin.waterLevel() && raw > SEA_LEVEL) {
                lake = true;
                waterLevel = basin.waterLevel();
                biome = choose(stream, biome, climateX, climateZ, temperature, humidity, raw, slope).biome();
            } else if (channelInfluence > 0 && channel.wet() && surface < head && raw > SEA_LEVEL) {
                waterLevel = head;
                hydraulicHead = resolved;
                river = true;
                if (head > SEA_LEVEL) {
                    waterfallDrop = Math.min(channel.waterfallDrop(), waterLevel - (int) Math.floor(surface));
                }
                waterfallX = channel.waterfallX();
                waterfallZ = channel.waterfallZ();
                biome = waterfallDrop > 0 ? RIVER
                    : choose(stream, biome, climateX, climateZ, temperature, humidity, raw, slope).biome();
            }
            if (surface < SEA_LEVEL && waterLevel == NO_WATER) {
                waterLevel = SEA_LEVEL;
                biome = choose(water, OCEAN, climateX, climateZ, temperature, humidity, raw, slope).biome();
            } else if (waterLevel == NO_WATER) {
                double boundary = simplex(seed + 519, climateX, climateZ, 380) * boundaryWarp;
                double shoreLimit = SEA_LEVEL + 4.5 + 2.8 * boundary;
                double summitLimit = peakThreshold + 126 * temperature + 61 * boundary;
                if (coastalDrop >= 29.0 && inland >= -0.004 && inland <= 0.048
                    && (surface >= SEA_LEVEL + 12 || (inland >= 0.0 && slope >= 0.20) || (inland >= 0.004 && surface >= SEA_LEVEL + 1))) {
                    // Dramatic >=30 block coastal plateau drop -> dedicated SEA_CLIFFS or WHITE_CLIFFS biome
                    // including the rocky shingle foot right below the cliff wall (never on offshore flat shoals).
                    double chalkPatch = simplex(seed + 533, climateX, climateZ, 2100);
                    boolean chalkClimate = temperature > -0.35 && temperature < 0.50 && humidity > -0.10 && chalkPatch > 0.08;
                    biome = chalkClimate ? WHITE_CLIFFS : SEA_CLIFFS;
                } else if (surface < shoreLimit) {
                    biome = choose(coast, biome, climateX, climateZ, temperature, humidity, raw, slope).biome();
                } else if (surface > summitLimit - 160 * smoother(0.51, 1.12, slope)) {
                    biome = choose(peaks, biome, climateX, climateZ, temperature, humidity, surface, slope).biome();
                }
            }
        }

        int height = (int) Math.floor(clamp(surface, bounds.minY() + 4, bounds.maxY() - 32));
        double strataOffset = strataOffset(seed, x, z);
        double mineral = mineral(seed, x, z);
        double fold = fold(seed, x, z);
        double hardness = bedrockResistance(seed, surface, strataOffset, mineral, fold);
        double exposure = slope + 0.29 * (hardness - 0.57) + 0.23 * fold;
        double weatheredSlope = rockExposure * smoother(0.35, 0.95, exposure) * smoother(SEA_LEVEL + 9, SEA_LEVEL + 39, surface);
        double deposition = Math.max(channelInfluence * 0.93, lakeShoreline)
            * (1 - smoother(0.12, 0.61, slope)) * (0.77 + 0.23 * (1 - hardness));
        return new Column(height, waterLevel, biome, temperature, humidity, slope, channelInfluence,
            lakeInfluence, lakeShoreline, lake, strataOffset, mineral, fold, waterfallDrop, waterfallX, waterfallZ,
            selected.ecotone(), selected.dryLandscape(), selected.redSediments(), weatheredSlope, deposition, lakeFlora,
            underground, river, hydraulicHead, coastalDrop);
    }

    private static double terrainHumidity(double base, double slope, double riverInfluence, double lakeShoreline) {
        double water = Math.max(riverInfluence * 0.87, lakeShoreline);
        double wetlands = smoother(0, 0.87, water) * (1 - 0.74 * smoother(0.08, 0.62, slope));
        return clamp(base + 0.28 * wetlands, -1.5, 1.5);
    }

    static double bedrockResistance(long seed, double x, double y, double z) {
        return bedrockResistance(seed, y, strataOffset(seed, x, z), mineral(seed, x, z), fold(seed, x, z));
    }

    private static double bedrockResistance(long seed, double y, double offset, double mineral, double fold) {
        // Blend the strength of the adjacent strata over part of their thickness. Exposed
        // rock keeps its material boundary, but that boundary cannot tear the heightfield.
        double level = foldedLevel(y, offset, mineral, fold) / 38 - 0.5;
        int stratum = (int) Math.floor(level);
        double blend = smoother(0.04, 0.96, level - stratum);
        double primary = resistance(stratumRock(seed, stratum));
        double secondary = resistance(stratumRock(seed, stratum + 1));
        double before = resistance(stratumRock(seed, stratum - 1));
        double after = resistance(stratumRock(seed, stratum + 2));
        double emerging = before * 0.17 + primary * 0.66 + secondary * 0.17;
        double eroding = primary * 0.17 + secondary * 0.66 + after * 0.17;
        return lerp(emerging, eroding, blend);
    }

    private static double foldedLevel(double y, double offset, double mineral, double fold) {
        double fault = y * 0.013 + fold * 1.25;
        double phase = Math.abs(fault - Math.floor(fault) - 0.5);
        return y + offset + 19 * phase + 7 * mineral;
    }

    private static Rock stratumRock(long seed, int stratum) {
        return FOLD[(stratum + (int) (seed >>> 49)) & (FOLD.length - 1)];
    }

    private static double resistance(Rock rock) {
        return switch (rock) {
            case ANDESITE, GRANITE -> 0.94;
            case DIORITE -> 0.81;
            case STONE -> 0.61;
            case COBBLESTONE -> 0.39;
            default -> 0.24;
        };
    }

    private static double strataOffset(long seed, double x, double z) {
        double regionalFold = simplex(seed + 610, x * 0.64 - z * 0.19, z, 1560);
        double buckle = simplex(seed + 611, x + regionalFold * 270, z * 0.68, 563);
        return 138 * regionalFold + 49 * buckle + 13.5 * simplex(seed + 612, x, z + 44 * buckle, 181);
    }

    private static double mineral(long seed, double x, double z) {
        return simplex(seed + 621, x, z, 520) * 0.79 + simplex(seed + 622, x, z, 118) * 0.21;
    }

    private static double fold(long seed, double x, double z) {
        return simplex(seed + 631, x * 0.71 - z * 0.29, z, 281);
    }

    public static double deepslateBoundary(Column column) {
        return -12 + column.mineral() * 9 + column.fold() * 6;
    }

    public double deepslateBoundaryFor(Column column) {
        return deepslateY + column.mineral() * 9 + column.fold() * 6;
    }

    public Rock rock(int x, int y, int z, Column column) {
        long grainSeed = seed ^ (long) y * 0xD6E8FEB86659FD93L;
        double boundary = deepslateBoundaryFor(column);
        if (y < boundary + 6) {
            if (y < boundary - 7) {
                return Rock.DEEPSLATE;
            }
            if (unit(hash(grainSeed, x, z)) < clamp((boundary + 6 - y) / 13, 0, 1)) {
                return Rock.DEEPSLATE;
            }
        }

        double folded = foldedLevel(y, column.strataOffset(), column.mineral(), column.fold());
        int stratum = (int) Math.floor(folded / strataThickness);
        double position = folded - stratum * strataThickness;
        double transitionWidth = Math.min(strataThickness * 0.45, 2.5 + 7 * Math.abs(column.mineral()));
        if (position < transitionWidth || position > strataThickness - transitionWidth) {
            double distance = Math.min(position, strataThickness - position);
            if (unit(hash(grainSeed, x, z)) < 0.5 * (1 - distance / transitionWidth)) {
                stratum += position < strataThickness * 0.5 ? -1 : 1;
            }
        }

        int depth = column.height() - y;
        if (column.dryLandscape() > 0.04 && depth < 75 && y > 45) {
            double sediment = smoother(0.04, 0.88, column.dryLandscape())
                * (1 - smoother(16, 51 + 24 * column.deposition(), depth));
            double localChance = sediment + 0.28 * column.fold() * (1 - sediment) * sediment;
            double grain = unit(hash(grainSeed, x, z));
            if (grain < localChance) {
                int band = Math.floorMod(stratum, 5);
                boolean red = unit(hash(seed ^ 0xD17E50L, x >> 2, z >> 2)) < column.redSediments();
                if (red) {
                    return band == 0 ? Rock.RED_SANDSTONE : Rock.TERRACOTTA;
                }
                return band == 2 && column.mineral() > 0.2 ? Rock.RED_SANDSTONE : Rock.SANDSTONE;
            }
        }

        Rock matrix = stratumRock(seed, stratum);
        if (matrix == Rock.COBBLESTONE && column.slope() < 0.45 && column.mineral() < 0.2) {
            matrix = Rock.STONE;
        }
        double lens = column.mineral() * 0.77 + column.fold() * 0.29 - Math.abs(position - 19) * 0.014;
        if (lens > 0.26 && (matrix == Rock.DIORITE || matrix == Rock.ANDESITE || matrix == Rock.STONE)) {
            double inclusion = unit(hash(grainSeed, x, z));
            if (inclusion < smooth(0.26, 0.60, lens) * 0.67) {
                return matrix == Rock.DIORITE ? Rock.CALCITE : Rock.TUFF;
            }
        }
        if (matrix == Rock.STONE && y > column.height() - 7 && column.slope() > 0.65
            && unit(hash(grainSeed, x, z)) < 0.21) {
            return Rock.COBBLESTONE;
        }
        return matrix;
    }

    private List<Candidate> candidates(Climate[] climates) {
        List<Candidate> available = new ArrayList<>(climates.length);
        for (Climate climate : climates) {
            TerrainSettings.BiomeRule rule = settings.rule(climate.biome());
            if (rule.weight() > 0) {
                long patchSeed = mix(seed + 210L + climate.biome().ordinal() * 131L);
                double minStretch = 1 / climate.wavelength();
                double inverseX = 1 / (Math.max(minStretch, rule.stretchX()) * climate.wavelength() * patchScale);
                double inverseZ = 1 / (Math.max(minStretch, rule.stretchZ()) * climate.wavelength() * patchScale);
                available.add(new Candidate(climate.biome(), climate.temperature() + rule.temperature(),
                    climate.humidity() + rule.humidity(), climate.bias() + 0.24 * Math.log(rule.weight()),
                    patchSeed, inverseX, inverseZ));
            }
        }
        return List.copyOf(available);
    }

    private Selection choose(List<Candidate> candidates, BiomeKind fallback, double x, double z, double temperature,
                             double humidity, double height, double slope) {
        if (candidates.size() == 1) {
            BiomeKind biome = candidates.getFirst().biome();
            return switch (biome) {
                case DESERT -> new Selection(biome, 0, 1, 0);
                case BADLANDS, WOODED_BADLANDS -> new Selection(biome, 0, 1, 1);
                default -> new Selection(biome, 0, 0, 0);
            };
        }
        BiomeKind best = fallback;
        Candidate firstClimate = null;
        Candidate secondClimate = null;
        boolean terrestrial = candidates == land;
        double bestScore = Double.NEGATIVE_INFINITY;
        double secondScore = Double.NEGATIVE_INFINITY;
        double otherScore = Double.NEGATIVE_INFINITY;
        double desertScore = Double.NEGATIVE_INFINITY;
        double badlandsScore = Double.NEGATIVE_INFINITY;
        double patchBase = (terrestrial ? 0.115 : 0.14) * patchWeight;
        for (Candidate candidate : candidates) {
            double heat = temperature - candidate.temperature();
            double wet = humidity - candidate.humidity();
            double habitat = habitat(candidate.biome(), height, slope);
            double climateFit = terrestrial
                ? (1 - 0.82 * smoother(0.24, 0.68, Math.abs(heat)) * Math.min(1, heatWeight))
                    * (1 - 0.60 * smoother(0.32, 0.86, Math.abs(wet)) * Math.min(1, wetWeight))
                : 1;
            double maxPatch = Math.abs(patchBase * climateFit);
            double baseScore = candidate.bias() + habitat * habitatWeight
                - 1.16 * heatWeight * climateDistance(heat) - wetWeight * climateDistance(wet)
                - (terrestrial ? climateLimit(candidate.biome(), heat, wet) : 0);
            double upperBound = baseScore + maxPatch;
            BiomeKind kind = candidate.biome();
            // Exact branch-and-bound: skip noise() when this candidate cannot affect top-2 or its dry/other category.
            if (upperBound <= secondScore) {
                if (kind == DESERT) {
                    if (upperBound <= desertScore) continue;
                } else if (kind == BADLANDS || kind == WOODED_BADLANDS || kind == BRYCE_HOODOOS) {
                    if (upperBound <= badlandsScore) continue;
                } else {
                    if (upperBound <= otherScore) continue;
                }
            }
            double field = noise(candidate.patchSeed(), x * candidate.inverseX(), z * candidate.inverseZ(),
                terrestrial ? 1.65 : 1);
            // Spatial variation decides among climatically plausible candidates. It loses influence
            // outside the habitat envelope instead of flipping individual points across a boundary.
            double patchPreference = field * patchBase * climateFit;
            double score = baseScore + patchPreference;
            switch (kind) {
                case DESERT -> desertScore = score;
                case BADLANDS, WOODED_BADLANDS, BRYCE_HOODOOS -> badlandsScore = Math.max(badlandsScore, score);
                default -> otherScore = Math.max(otherScore, score);
            }
            if (score > bestScore) {
                secondClimate = firstClimate;
                secondScore = bestScore;
                bestScore = score;
                best = kind;
                firstClimate = candidate;
            } else if (score > secondScore) {
                secondClimate = candidate;
                secondScore = score;
            }
        }
        double margin = secondScore == Double.NEGATIVE_INFINITY ? Double.POSITIVE_INFINITY : bestScore - secondScore;
        double mixWidth = (0.065 + 0.035 * boundaryWarp) * (1 - 0.40 * smoother(0.26, 0.8, slope));
        if (firstClimate != null && secondClimate != null) {
            double climateGap = Math.hypot(firstClimate.temperature() - secondClimate.temperature(),
                firstClimate.humidity() - secondClimate.humidity());
            mixWidth *= lerp(1, 0.45, smoother(0.22, 0.90, climateGap));
        }
        double ecotone = 1 - smoother(0, mixWidth, margin);
        double dryScore = Math.max(desertScore, badlandsScore);
        if (dryScore == Double.NEGATIVE_INFINITY) {
            return new Selection(best, ecotone, 0, 0);
        }
        double dryLandscape = smoother(-mixWidth, mixWidth, dryScore - otherScore);
        double redSediments = smoother(-mixWidth, mixWidth, badlandsScore - desertScore);
        return new Selection(best, ecotone, dryLandscape, redSediments);
    }

    private double climateLimit(BiomeKind biome, double heat, double wet) {
        double warm = Math.min(2, heatWeight);
        double moisture = Math.min(2, wetWeight);
        return switch (biome) {
            case TAIGA, OLD_GROWTH_PINE_TAIGA, SHIELD -> warm * 0.56 * smoother(0.13, 0.33, heat);
            case SNOWY_TAIGA, SNOWY_PLAINS, GROVE -> warm * 0.68 * smoother(0.13, 0.35, heat);
            case DESERT, DESERT_OASIS, BADLANDS, WOODED_BADLANDS, BRYCE_HOODOOS -> warm * 0.45 * smoother(0.22, 0.52, -heat)
                + moisture * 0.55 * smoother(0.19, 0.49, wet);
            case JUNGLE, BAMBOO_JUNGLE, TSINGY_SPIRES, MANGROVE_SWAMP -> warm * 0.58 * smoother(0.17, 0.43, -heat)
                + moisture * 0.53 * smoother(0.19, 0.49, -wet);
            case SWAMP -> moisture * 0.42 * smoother(0.18, 0.45, -wet);
            default -> 0;
        };
    }

    private static double climateDistance(double difference) {
        double magnitude = Math.abs(difference);
        return magnitude <= 4 ? magnitude * magnitude : 16 + 8 * Math.log1p(magnitude - 4);
    }

    private static double habitat(BiomeKind biome, double height, double slope) {
        return switch (biome) {
            case PLAINS -> 0.08 - 0.53 * smooth(0.11, 0.46, slope) - 0.40 * smooth(210, 470, height);
            case MEADOW -> -0.10 + 0.22 * smooth(108, 310, height) - 0.33 * smooth(0.18, 0.55, slope);
            case CHERRY_GROVE, GROVE -> -0.43 + 0.55 * smooth(113, 281, height);
            case SWAMP, MANGROVE_SWAMP -> 0.04 - 0.82 * smooth(71, 155, height) - 0.70 * smooth(0.03, 0.33, slope);
            case DESERT -> -0.33 * smooth(190, 335, height) - 0.24 * smooth(0.19, 0.56, slope);
            case DESERT_OASIS -> -0.35 * smooth(150, 260, height) - 0.65 * smooth(0.08, 0.32, slope);
            case BADLANDS, WOODED_BADLANDS, BRYCE_HOODOOS -> 0.20 * smooth(90, 260, height);
            case SHIELD -> 0.14 * smooth(80, 220, height) - 0.20 * smooth(0.32, 0.72, slope);
            case YOSEMITE_VALLEY -> -0.18 + 0.38 * smooth(115, 290, height) - 0.15 * smooth(0.65, 1.25, slope);
            case TSINGY_SPIRES -> 0.12 * smooth(78, 220, height);
            case WHITE_CLIFFS -> -0.25 + 0.44 * smooth(0.22, 0.72, slope) * (1 - smooth(240, 440, height));
            case DEEP_OCEAN -> 0.78 * (1 - smooth(0, 46, height)) - 0.44;
            case FROZEN_OCEAN -> 0.03;
            case STONY_SHORE -> 0.49 * smooth(0.02, 0.15, slope);
            default -> 0;
        };
    }

    private double dunes(double x, double z) {
        double u = x * 0.831 - z * 0.556;
        double v = x * 0.556 + z * 0.831;
        double exposure = simplex(seed + 805, x, z, 782);
        double warp = 121 * simplex(seed + 803, u * 0.63, v, 574)
            + 29 * simplex(seed + 804, u, v * 0.81, 182);
        double bands = (u + warp) / 83;
        double fraction = bands - Math.floor(bands);
        double windward = 0.73 + 0.12 * exposure;
        double crest = fraction < windward ? smoother(0, windward, fraction)
            : 1 - smoother(windward, 1, fraction);
        double relief = duneHeight * lerp(0.12, 1, smoother(-0.47, 0.66, exposure));
        double ripple = simplex(seed + 806, u, v * 0.38, 48) * 0.094;
        return (crest - 0.47 + ripple) * relief;
    }

    List<UndergroundSource> undergroundSourcesIn(int minX, int minZ, int maxX, int maxZ) {
        double sMinX = minX / scale + ORIGIN_X;
        double sMaxX = maxX / scale + ORIGIN_X;
        double sMinZ = minZ / scale + ORIGIN_Z;
        double sMaxZ = maxZ / scale + ORIGIN_Z;
        int cMinX = (int) Math.floor(sMinX / Island.SIZE);
        int cMaxX = (int) Math.floor(sMaxX / Island.SIZE);
        int cMinZ = (int) Math.floor(sMinZ / Island.SIZE);
        int cMaxZ = (int) Math.floor(sMaxZ / Island.SIZE);
        List<UndergroundSource> result = List.of();
        for (int cz = cMinZ; cz <= cMaxZ; cz++) {
            for (int cx = cMinX; cx <= cMaxX; cx++) {
                Cell cell = cell(((double) cx + 0.5) * Island.SIZE, ((double) cz + 0.5) * Island.SIZE);
                Island island = cell.island;
                Drainage drainage = cell.drainage(settings, lakes);
                for (Drainage.SourcePoint src : drainage.undergroundSources()) {
                    int wx = (int) Math.round((island.originX + src.x() - ORIGIN_X) * scale);
                    int wz = (int) Math.round((island.originZ + src.z() - ORIGIN_Z) * scale);
                    if (wx >= minX && wx < maxX && wz >= minZ && wz < maxZ) {
                        if (result.isEmpty()) result = new ArrayList<>(2);
                        result.add(new UndergroundSource(wx, wz, src.waterY(), src.dirX(), src.dirZ()));
                    }
                }
            }
        }
        return result;
    }

    record UndergroundSource(int x, int z, int waterY, double dirX, double dirZ) {
    }

    private LakeBasins.LakeIndex neighborLakes(int x, int z) {
        return cell(((double) x + 0.5) * Island.SIZE, ((double) z + 0.5) * Island.SIZE)
            .drainage(settings, lakes).lakes();
    }

    private Cell cell(double x, double z) {
        int cellX = (int) Math.floor(x / Island.SIZE);
        int cellZ = (int) Math.floor(z / Island.SIZE);
        Cell previous = lastCell.get();
        if (previous != null && previous.island.cellX == cellX && previous.island.cellZ == cellZ) {
            return previous;
        }
        long id = ((long) cellX << 32) | (cellZ & 0xFFFFFFFFL);
        Cell cell = cells.get(id);
        if (cell == null) {
            cell = cells.computeIfAbsent(id, key -> new Cell(new Island(seed, cellX, cellZ, settings, bounds)));
            if (cells.size() > ISLAND_CACHE_SIZE) {
                evictLeastRecentlyUsedCell(id);
            }
        }
        cell.lastUsed = cellClock.incrementAndGet();
        lastCell.set(cell);
        return cell;
    }

    private void evictLeastRecentlyUsedCell(long keepId) {
        Long victimKey = null;
        long oldestStamp = Long.MAX_VALUE;
        for (var entry : cells.entrySet()) {
            if (entry.getKey() == keepId) continue;
            long stamp = entry.getValue().lastUsed;
            if (stamp < oldestStamp) {
                oldestStamp = stamp;
                victimKey = entry.getKey();
            }
        }
        if (victimKey != null) {
            cells.remove(victimKey);
        }
    }

    public record Column(int height, int waterLevel, BiomeKind biome, double temperature, double humidity,
                         double slope, double riverInfluence, double lakeInfluence, double lakeShoreline, boolean lake,
                         double strataOffset, double mineral, double fold, int waterfallDrop, double waterfallX,
                         double waterfallZ, double ecotone, double dryLandscape, double redSediments,
                         double weatheredSlope, double deposition, double lakeFlora, UndergroundRiver underground,
                         boolean river, double hydraulicHead, double coastalDrop) {
        public boolean waterfall() {
            return waterfallDrop > 0;
        }
    }

    public record UndergroundRiver(int bed, int water, int ceiling, int waterfallDrop) {
        static final UndergroundRiver NONE = new UndergroundRiver(NO_WATER, NO_WATER, NO_WATER, 0);

        public boolean present() {
            return ceiling > water;
        }
    }

    private record CachedColumn(int x, int z, Column column) {
    }

    private record CachedHabitat(int gx, int gz, boolean wooded) {
    }

    private record Climate(BiomeKind biome, double temperature, double humidity, double wavelength, double bias) {
    }

    private record Candidate(BiomeKind biome, double temperature, double humidity, double bias, long patchSeed,
                             double inverseX, double inverseZ) {
    }

    private record Selection(BiomeKind biome, double ecotone, double dryLandscape, double redSediments) {
        private static final Selection NONE = new Selection(OCEAN, 0, 0, 0);
    }

    private static final class Cell {
        private final Island island;
        private volatile Drainage drainage;
        private volatile long lastUsed;

        private Cell(Island island) {
            this.island = island;
        }

        private Drainage drainage(TerrainSettings settings, LakeBasins lakes) {
            Drainage present = drainage;
            if (present == null) {
                synchronized (this) {
                    present = drainage;
                    if (present == null) {
                        present = new Drainage(island, settings, lakes);
                        drainage = present;
                    }
                }
            }
            return present;
        }
    }
}
