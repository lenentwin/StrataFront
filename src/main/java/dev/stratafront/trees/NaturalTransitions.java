package dev.stratafront.trees;

import dev.stratafront.terrain.BiomeKind;
import dev.stratafront.terrain.TerrainEngine;
import dev.stratafront.terrain.TerrainNoise;
import dev.stratafront.terrain.WorldOption;

/**
 * Ecological transition fields shared by {@link ForestDecorator}, {@link FieldShrubs},
 * and {@link dev.stratafront.clutter.AmbientClutterDecorator}:
 * <ul>
 *   <li>Large, domain-warped organic meadow clearings ({@link #meadowGlade}).</li>
 *   <li>Forest edge belts / ecotones ({@link #edgeBelt}) for pioneer saplings and shrub thickets.</li>
 *   <li>Exposed coastal headland wind-thinning ({@link #headlandExposure}) sparing sheltered bays.</li>
 *   <li>Continuous ecological density modulation by climate and terrain slope.</li>
 * </ul>
 * All methods are pure, stateless, and thread-safe to preserve chunk-order determinism (W02).
 */
public final class NaturalTransitions {
    private static final long GLADE_SALT = 0x61A0DE71C3B5194DL;
    private static final long WARP_SALT = 0x29E1A75B8C4F3219L;
    private static final long BIRCH_ISLAND_SALT = 0x4E81C3A795D20B63L;
    private static final long BIRCH_WARP_SALT = 0x39B7E1D40A62C58FL;
    private static final int GLADE_SCALE = 216;
    private static final double HEADLAND_MAX_INLAND = 0.098;

    private NaturalTransitions() { }

    /**
     * Returns whether this biome supports sweeping meadow clearings and wildflower glades
     * (excludes oceans, beaches, arid deserts/badlands, swamps, and barren alpine peaks).
     */
    public static boolean isMeadowEligible(BiomeKind biome) {
        return switch (biome) {
            case PLAINS, MEADOW, FLOWER_FOREST, FOREST, BIRCH_FOREST,
                 DARK_FOREST, DAPPLED_FOREST, TAIGA, OLD_GROWTH_PINE_TAIGA,
                 CHERRY_GROVE, GROVE, WHITE_CLIFFS, SHIELD, YOSEMITE_VALLEY,
                 ALPINE_VALLEY -> true;
            default -> false;
        };
    }

    /**
     * Returns whether this biome is an open-plain habitat that must stay wide and accessible.
     */
    public static boolean isOpenPlains(BiomeKind biome) {
        return biome == BiomeKind.PLAINS
            || biome == BiomeKind.MEADOW
            || biome == BiomeKind.SNOWY_PLAINS;
    }

    /**
     * Evaluates the large organic meadow-glade field in {@code [0, 1]}.
     * Produces cohesive ~70-150 block sweeping meadow patches on gentle/rolling ground,
     * fading smoothly on steep slopes, wet columns, or ineligible biomes.
     */
    public static double meadowGlade(long seed, int x, int z, TerrainEngine.Column column, double gapsOption) {
        if (gapsOption <= 0.01 || column.waterLevel() > column.height() || column.slope() > 0.38
            || !isMeadowEligible(column.biome())) {
            return 0.0;
        }
        double gapsScale = Math.clamp(gapsOption, 0.0, 2.2);
        double phase = unit(TreeShapes.mix(seed ^ WARP_SALT)) * (2.0 * Math.PI);
        double warpX = 64.0 * Math.sin(z * 0.0105 + phase) + 24.0 * Math.sin((x - z) * 0.018 - phase);
        double warpZ = 58.0 * Math.sin(x * 0.0095 - phase) + 22.0 * Math.sin((x + z) * 0.016 + phase);
        double coarse = valueNoise(seed ^ GLADE_SALT, x + warpX, z + warpZ, GLADE_SCALE);
        double detail = valueNoise(seed ^ (GLADE_SALT + 17L), x + warpX * 0.4, z + warpZ * 0.4, 88);
        double field = 0.80 * coarse + 0.20 * detail;

        // Larger gapsOption gently widens glades; default 1.0 opens ~14-18% of gentle woodland into clearings.
        double threshold = 0.625 - Math.clamp(gapsScale - 1.0, -0.8, 1.2) * 0.075;
        double core = smoother(threshold, threshold + 0.21, field);
        if (core <= 0.0) return 0.0;

        double slopeFade = 1.0 - smoother(0.16, 0.38, column.slope());
        double scaleFade = Math.min(1.0, gapsScale * 1.25);
        return Math.clamp(core * slopeFade * scaleFade, 0.0, 1.0);
    }

    /** Convenience overload reading {@link WorldOption#FOREST_GAPS} from the terrain engine. */
    public static double meadowGlade(TerrainEngine terrain, long seed, int x, int z, TerrainEngine.Column column) {
        return meadowGlade(seed, x, z, column, terrain.settings().option(WorldOption.FOREST_GAPS));
    }

    /**
     * Ring-shaped transition belt surrounding each meadow glade (peaks near {@code glade ≈ 0.28}).
     */
    public static double gladeRim(double glade) {
        if (glade <= 0.02 || glade >= 0.72) return 0.0;
        double rising = smoother(0.02, 0.24, glade);
        double falling = 1.0 - smoother(0.32, 0.72, glade);
        return Math.clamp(rising * falling, 0.0, 1.0);
    }

    /**
     * Unified forest-edge (опушка) intensity in {@code [0, 1]} combining canopy margins,
     * biome ecotones, and meadow-glade rims.
     */
    public static double edgeBelt(double cover, double edgeThreshold, double ecotone, double glade,
                                  boolean woodland, boolean openPlains) {
        double rim = gladeRim(glade);
        if (woodland) {
            // Canopy margin straddling edgeThreshold: both outer pioneer fringe and inner sapling collar.
            double delta = cover - edgeThreshold;
            double canopyEdge;
            if (delta >= 0.0) {
                canopyEdge = 1.0 - smoother(0.03, 0.185, delta);
            } else {
                canopyEdge = 1.0 - smoother(0.0, 0.075, -delta);
            }
            double biomeEdge = smoother(0.10, 0.42, ecotone);
            return Math.clamp(Math.max(Math.max(canopyEdge, biomeEdge), rim * 0.95), 0.0, 1.0);
        }
        if (openPlains) {
            // On open plains, only the immediate border adjoining neighboring woodland counts as an edge,
            // keeping open plains cores wide, clear, and easy to traverse.
            double border = smoother(0.18, 0.56, ecotone);
            return Math.clamp(Math.max(border, rim * 0.50), 0.0, 1.0);
        }
        return Math.clamp(Math.max(smoother(0.18, 0.54, ecotone) * 0.80, rim * 0.60), 0.0, 1.0);
    }

    /**
     * Detects wind-exposed coastal headlands / promontories (ветреные мысы) in {@code [0, 1]}.
     * Fast-exits to {@code 0} for landlocked worlds ({@code landFill >= 0.95}) and all columns
     * beyond the narrow coastal band ({@code inland > 0.115}), so >85% of land pays near-zero cost.
     * Distinguishes protruding capes (high sea wrap-around & positive coastline convexity) from
     * sheltered bays/coves (low sea wrap-around & concave coastline).
     */
    public static double headlandExposure(TerrainEngine terrain, int x, int z, TerrainEngine.Column column) {
        if (terrain.settings().landscape().landFill() >= 0.95) return 0.0;
        if (column.waterLevel() > column.height()) return 0.0;
        double inland = terrain.inlandAt(x, z);
        if (inland <= 0.0 || inland > HEADLAND_MAX_INLAND) return 0.0;

        double scale = Math.max(terrain.settings().scale(), 1.0 / 128.0);
        int r1 = (int) Math.clamp(Math.round(68.0 * scale), 44, 220);
        int r2 = (int) Math.clamp(Math.round(145.0 * scale), 96, 360);
        int d1 = (int) Math.round(r1 * 0.70710678);
        int d2 = (int) Math.round(r2 * 0.70710678);

        double sea1 = 0.0;
        double sea2 = 0.0;
        double sumInland2 = 0.0;
        for (int i = 0; i < 8; i++) {
            int ox1, oz1, ox2, oz2;
            switch (i) {
                case 0 -> { ox1 = r1;  oz1 = 0;   ox2 = r2;  oz2 = 0; }
                case 1 -> { ox1 = -r1; oz1 = 0;   ox2 = -r2; oz2 = 0; }
                case 2 -> { ox1 = 0;   oz1 = r1;  ox2 = 0;   oz2 = r2; }
                case 3 -> { ox1 = 0;   oz1 = -r1; ox2 = 0;   oz2 = -r2; }
                case 4 -> { ox1 = d1;  oz1 = d1;  ox2 = d2;  oz2 = d2; }
                case 5 -> { ox1 = -d1; oz1 = d1;  ox2 = -d2; oz2 = d2; }
                case 6 -> { ox1 = d1;  oz1 = -d1; ox2 = d2;  oz2 = -d2; }
                default -> { ox1 = -d1; oz1 = -d1; ox2 = -d2; oz2 = -d2; }
            }
            double v1 = terrain.inlandAt(x + ox1, z + oz1);
            double v2 = terrain.inlandAt(x + ox2, z + oz2);
            sea1 += 1.0 - smoother(-0.016, 0.016, v1);
            sea2 += 1.0 - smoother(-0.022, 0.022, v2);
            sumInland2 += v2;
        }
        double avgInland2 = sumInland2 * 0.125;
        double weightedSea = sea1 * 0.45 + sea2 * 0.55;
        double convexity = inland - avgInland2;

        // Protruding capes have sea wrapping >= 3.3 of 8 directions AND positive convexity;
        // sheltered coves have <= 2.5 sea directions and negative convexity -> stay sheltered (0).
        double seaWrap = smoother(2.4, 5.6, weightedSea);
        double capeConvexity = smoother(0.001, 0.036, convexity);
        double cliffBoost = Math.clamp(column.coastalDrop() / 34.0, 0.0, 1.0);
        double elevBoost = smoother(TerrainEngine.SEA_LEVEL + 8.0, TerrainEngine.SEA_LEVEL + 62.0, column.height());
        double exposureSignal = 0.54 * seaWrap + 0.28 * capeConvexity + 0.18 * Math.max(cliffBoost, elevBoost * 0.65);

        // Require genuine ocean exposure (either strong sea wrap-around or elevated coastal bluff near sea).
        double openOceanGate = Math.max(smoother(2.0, 3.6, weightedSea), cliffBoost * smoother(1.2, 2.8, weightedSea));
        double coastBand = 1.0 - smoother(0.010, HEADLAND_MAX_INLAND, inland);
        return Math.clamp(coastBand * openOceanGate * exposureSignal * 1.28, 0.0, 1.0);
    }

    /**
     * Smooth ecological density multiplier based on temperature and humidity.
     * Drier and frigid boreal margins thin gradually; mesic-to-humid mild climates sustain richer canopy.
     */
    public static double climateTreeFactor(TerrainEngine.Column column) {
        return climateTreeFactor(column.temperature(), column.humidity());
    }

    /** Pure temperature/humidity overload for direct testing and auditing. */
    public static double climateTreeFactor(double temperature, double humidity) {
        // Dry thinning: humidity below -0.05 reduces woodland vigor smoothly down to ~0.68.
        double dryPenalty = 1.0 - 0.32 * smoother(-0.05, -0.60, humidity);
        // Moisture bonus: humid climates (> +0.06) thicken canopy up to ~1.22.
        double humidBoost = 1.0 + 0.22 * smoother(0.06, 0.62, humidity);
        // Subarctic cold limit: very cold sites (temp < -0.35) thin gradually to ~0.78.
        double coldPenalty = 1.0 - 0.22 * smoother(-0.35, -0.88, temperature);
        // Hot + dry evaporative stress compounds aridity thinning.
        double heatAridity = 1.0 - 0.14 * smoother(0.32, 0.80, temperature) * smoother(0.02, -0.45, humidity);
        return Math.clamp(dryPenalty * humidBoost * coldPenalty * heatAridity, 0.52, 1.28);
    }

    /**
     * Smooth slope suitability factor in {@code [0, 1]} replacing the flat-until-0.32 cutoff.
     * Gentle valleys stay lush (1.0), rolling slopes thin gracefully (0.14..0.32 -> 1.0..0.80),
     * and steep hillsides thin sharply down to the 0.62 cliff cutoff.
     */
    public static double slopeTreeFactor(double slope) {
        if (slope > 0.62) return 0.0;
        if (slope <= 0.12) return 1.0;
        double midThin = 1.0 - 0.20 * smoother(0.12, 0.32, slope);
        double steepThin = 1.0 - 0.84 * smoother(0.32, 0.62, slope);
        return Math.clamp(midThin * steepThin, 0.0, 1.0);
    }

    /**
     * Combined tree-density multiplier for a candidate column from meadow clearings,
     * forest edge softening, windy headlands, and climate.
     */
    public static double treeDensityMultiplier(TerrainEngine.Column column, double glade, double edge,
                                               double headland, boolean woodland, boolean openPlains) {
        double climate = climateTreeFactor(column);
        double windThin = 1.0 - 0.72 * headland;
        if (woodland) {
            double gladeCut = 1.0 - 0.94 * smoother(0.24, 0.68, glade);
            double edgeFeather = 1.0 - 0.22 * edge;
            return Math.max(0.0, climate * windThin * gladeCut * edgeFeather);
        }
        if (openPlains) {
            // Preserve open plains accessibility: keep glade centers virtually treeless and avoid thickening cores.
            double gladeOpen = 1.0 - 0.72 * smoother(0.18, 0.62, glade);
            return Math.max(0.0, Math.min(1.05, climate) * windThin * gladeOpen);
        }
        return Math.max(0.0, climate * windThin * (1.0 - 0.55 * smoother(0.30, 0.72, glade)));
    }

    /**
     * Additive shift to tree maturity in {@code [-0.65, 0.0]}:
     * forest edges, windy coastal headlands, steep slopes, and harsh dry/cold margins favor
     * young saplings and wind-stunted growth instead of ancient towering trunks.
     */
    public static double maturityShift(TerrainEngine.Column column, double edge, double headland, boolean woodland) {
        double shift = 0.0;
        // Edge young-growth (молодняк на опушках)
        shift -= (woodland ? 0.42 : 0.26) * edge;
        // Wind-stunted trees on coastal capes
        shift -= 0.44 * headland;
        // Steep slopes hold lighter, younger trees
        shift -= 0.22 * smoother(0.22, 0.58, column.slope());
        // Harsh cold/dry microclimates subtly stunt canopy height
        shift -= 0.10 * smoother(-0.45, -0.88, column.temperature());
        shift -= 0.08 * smoother(-0.18, -0.62, column.humidity());
        return Math.clamp(shift, -0.70, 0.0);
    }

    /**
     * Combined shrub density multiplier for {@link FieldShrubs}:
     * <ul>
     *   <li>Concentrates lush shrub thickets along forest edges &amp; glade rims ({@code edge}).</li>
     *   <li>Keeps open plains cores wide and navigable ({@code openPlains && edge < 0.2}).</li>
     *   <li>Moderates understory inside deep dark forest so edges read as rich transitional belts.</li>
     *   <li>Retains low wind-swept scrub on exposed coastal headlands.</li>
     * </ul>
     */
    public static double shrubDensityMultiplier(TerrainEngine.Column column, double glade, double edge,
                                                double headland, boolean woodland, boolean openPlains) {
        double climate = 0.84 + 0.32 * Math.clamp((column.humidity() + 0.45) / 1.05, 0.0, 1.0);
        double slopeFade = 1.0 - 0.48 * smoother(0.30, 0.50, column.slope());
        if (woodland) {
            double gladeClear = 1.0 - 0.82 * smoother(0.46, 0.82, glade);
            // Deep forest interior ~0.64, forest edge (опушка) ~3.25!
            double zone = 0.64 + 2.65 * edge;
            double windScrub = headland > 0.25 ? (0.95 + 0.45 * headland) : 1.0;
            return Math.max(0.0, zone * gladeClear * windScrub * climate * slopeFade);
        }
        if (openPlains) {
            // Open plains stay open and traversable; shrubs cluster along the woodland border & meadow rim.
            double coreRestraint = 0.36 * (1.0 - 0.56 * smoother(0.18, 0.65, glade));
            double borderBoost = 2.15 * edge;
            return Math.max(0.0, (coreRestraint + borderBoost) * climate * slopeFade);
        }
        double windScrub = headland > 0.25 ? (0.95 + 0.55 * headland) : 1.0;
        return Math.max(0.0, (0.85 + 1.35 * edge) * windScrub * climate * slopeFade);
    }

    /** Returns true when wind exposure on a coastal headland should force low sparse scrub shapes. */
    public static boolean preferWindSweptShrub(double headland) {
        return headland >= 0.34;
    }

    /**
     * Returns whether this column is eligible for V11 valley birch islands:
     * dry, gentle-slope birch forest outside rivers and lakes.
     */
    public static boolean isBirchValleyEligible(TerrainEngine.Column column) {
        return column.biome() == BiomeKind.BIRCH_FOREST
            && column.waterLevel() <= column.height()
            && column.slope() <= 0.28
            && !column.river()
            && !column.lake();
    }

    /**
     * Smooth domain-warped island field in {@code [-1, +1]} (half-wavelength ~54 blocks) separating
     * mature tall birch islands ({@code > +0.18}) from young pioneer birch islands ({@code < -0.18})
     * with ~8-20 block sunlit light gaps along the zero contour ({@code |signal| < 0.16}).
     */
    public static double birchIslandSignal(long seed, int x, int z) {
        double angle = unit(TreeShapes.mix(seed ^ BIRCH_ISLAND_SALT)) * (2.0 * Math.PI);
        double cos = Math.cos(angle);
        double sin = Math.sin(angle);
        double rx = x * cos - z * sin;
        double rz = x * sin + z * cos;
        double phaseX = unit(TreeShapes.mix(seed ^ BIRCH_WARP_SALT)) * (2.0 * Math.PI);
        double phaseZ = unit(TreeShapes.mix(seed ^ (BIRCH_WARP_SALT + 19L))) * (2.0 * Math.PI);
        double warpX = 14.0 * TerrainNoise.simplex(seed ^ BIRCH_WARP_SALT, x, z, 88.0);
        double warpZ = 14.0 * TerrainNoise.simplex(seed ^ (BIRCH_WARP_SALT + 37L), x, z, 88.0);
        double k = (2.0 * Math.PI) / 108.0;
        double wave = 0.58 * Math.sin((rx + warpX) * k + phaseX)
            + 0.42 * Math.cos((rz + warpZ) * k + phaseZ);
        return Math.clamp(wave, -1.0, 1.0);
    }

    /**
     * V11 birch-island density multiplier: thins the narrow central light gap ({@code ~0.24}) while
     * slightly boosting mature ({@code ~1.18}) and young ({@code ~1.12}) island lobes so the
     * area-averaged birch tree count stays close to baseline. Returns {@code 1.0} if ineligible.
     */
    public static double birchIslandDensityFactor(long seed, int x, int z, TerrainEngine.Column column) {
        if (!isBirchValleyEligible(column)) return 1.0;
        double signal = birchIslandSignal(seed, x, z);
        double abs = Math.abs(signal);
        double island = smoother(0.12, 0.22, abs);
        double lobeBoost = signal >= 0.0 ? 1.18 : 1.12;
        return 0.24 + (lobeBoost - 0.24) * island;
    }

    /**
     * V11 birch-island maturity shift in {@code [-0.24, +0.22]}: positive island lobes favor taller
     * mature birches and negative lobes favor young pioneer birches. Returns {@code 0.0} if ineligible.
     */
    public static double birchIslandMaturityShift(long seed, int x, int z, TerrainEngine.Column column) {
        if (!isBirchValleyEligible(column)) return 0.0;
        double signal = birchIslandSignal(seed, x, z);
        if (signal > 0.0) {
            return 0.22 * smoother(0.14, 0.52, signal);
        }
        return -0.24 * smoother(0.14, 0.52, -signal);
    }

    /**
     * Evaluates the shared vegetation cover field used by {@link ForestDecorator} and {@link FieldShrubs}
     * so shrubs and pioneer saplings align to the exact same forest edge contour.
     */
    public static double vegetationCover(long seed, int x, int z, int patchScale, double gaps) {
        double phase = unit(TreeShapes.mix(seed ^ ForestDecorator.FOREST_SALT)) * (2.0 * Math.PI);
        int warpX = (int) Math.round(54 * Math.sin(z * 0.011 + phase) + 27 * Math.sin((x + z) * 0.019 - phase));
        int warpZ = (int) Math.round(48 * Math.sin(x * 0.009 - phase) + 23 * Math.sin((x - z) * 0.017 + phase));
        return (1.0 - gaps) * valueNoise(seed ^ ForestDecorator.FOREST_SALT, x + warpX, z + warpZ, patchScale)
            + gaps * valueNoise(seed, x, z, 87);
    }

    static double forestEdgeThreshold(TerrainEngine terrain) {
        return 0.28 + (Math.clamp(terrain.settings().option(WorldOption.FOREST_EDGE_WIDTH), 0, 4) - 1) * 0.042;
    }

    static int forestPatchScale(TerrainEngine terrain) {
        return (int) Math.clamp(terrain.settings().option(WorldOption.FOREST_PATCH_SCALE) * 450, 24, 7200);
    }

    static double forestGaps(TerrainEngine terrain) {
        return Math.clamp(terrain.settings().option(WorldOption.FOREST_GAPS) * 0.16, 0, 0.6);
    }

    private static double valueNoise(long seed, double x, double z, int scale) {
        double fx = x / scale;
        double fz = z / scale;
        int gx = (int) Math.floor(fx);
        int gz = (int) Math.floor(fz);
        double u = fade(fx - gx);
        double v = fade(fz - gz);
        double a = mix(hashUnit(seed, gx, gz), hashUnit(seed, gx + 1, gz), u);
        double b = mix(hashUnit(seed, gx, gz + 1), hashUnit(seed, gx + 1, gz + 1), u);
        return mix(a, b, v);
    }

    private static double hashUnit(long seed, int x, int z) {
        return unit(TreeShapes.mix(seed ^ x * 0x4F9939F508L ^ z * 0x1EF1565BD5L ^ ForestDecorator.FOREST_SALT));
    }

    private static double smoother(double edge0, double edge1, double x) {
        if (edge0 == edge1) return x >= edge1 ? 1.0 : 0.0;
        double t = Math.clamp((x - edge0) / (edge1 - edge0), 0.0, 1.0);
        return t * t * (3.0 - 2.0 * t);
    }

    private static double fade(double value) {
        return value * value * (3.0 - 2.0 * value);
    }

    private static double mix(double a, double b, double t) {
        return a + (b - a) * t;
    }

    private static double unit(long bits) {
        return (bits >>> 11) * 0x1.0p-53;
    }
}
