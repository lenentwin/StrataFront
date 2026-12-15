package dev.stratafront.terrain;

import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import java.util.Arrays;
import java.util.EnumMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

import static dev.stratafront.terrain.TerrainSettings.NumberCodecs.*;

public record TerrainSettings(double temperature, double humidity, double erosion, double scale,
                              double mountains, Map<BiomeKind, BiomeRule> biomeRules, Landscape landscape,
                              double fieldShrubDensity, NaturalSettings natural, Map<String, Double> options,
                              Optional<WaterfallSettings> waterfalls, CaveSettings caves, int algorithmVersion) {
    /** Sentinel for legacy worlds/presets created before algorithm_version was recorded. */
    public static final int LEGACY_ALGORITHM_VERSION = 0;
    /** StrataFront v1 terrain algorithm schema version (1.0.0-pre.5 baseline). */
    public static final int V1_ALGORITHM_VERSION = 1;
    /** StrataFront v2 terrain algorithm schema version (topological D8 mountain drainage + v2 features). */
    public static final int V2_ALGORITHM_VERSION = 2;
    /** Current StrataFront terrain algorithm schema version stamped onto newly created worlds. */
    public static final int CURRENT_ALGORITHM_VERSION = V2_ALGORITHM_VERSION;

    private static final Map<String, BiomeKind> BIOMES_BY_KEY = Arrays.stream(BiomeKind.values())
        .collect(Collectors.toUnmodifiableMap(BiomeKind::key, Function.identity()));
    private static final BiomeRule STANDARD = new BiomeRule(1, 1, 1, 0, 0);
    private static final TerrainSettings DEFAULTS = new TerrainSettings(0, 0, 0.55, 2.0, 1700.0 / 1500.0, Map.of(), Landscape.defaults(), 0.85);
    private static final Codec<Integer> VERSION_CODEC = Codec.INT.validate(value -> {
        if (value < 0) {
            return DataResult.error(() -> "Expected a non-negative algorithm version, got " + value);
        }
        if (value > CURRENT_ALGORITHM_VERSION) {
            return DataResult.error(() -> "Unsupported StrataFront algorithm_version " + value
                + " (max supported: v" + CURRENT_ALGORITHM_VERSION
                + "). Please upgrade StrataFront to load this world.");
        }
        return DataResult.success(value);
    });
    private static final WorldOption[] TOGGLES = Arrays.stream(WorldOption.values())
        .filter(WorldOption::isToggle).toArray(WorldOption[]::new);
    private static final Codec<Map<String, Double>> WORLD_OPTIONS = Codec.unboundedMap(Codec.STRING, FINITE)
        .validate(options -> {
            for (WorldOption toggle : TOGGLES) {
                if (!toggle.accepts(options.getOrDefault(toggle.key(), toggle.defaultValue()))) {
                    return DataResult.error(() -> "Expected world_options." + toggle.key() + " to be 0 or 1");
                }
            }
            return DataResult.success(options);
        });

    public static final Codec<TerrainSettings> CODEC = RecordCodecBuilder.create(instance -> instance.group(
        FINITE.optionalFieldOf("temperature", 0.0).forGetter(TerrainSettings::temperature),
        FINITE.optionalFieldOf("humidity", 0.0).forGetter(TerrainSettings::humidity),
        NON_NEGATIVE.optionalFieldOf("erosion", 0.55).forGetter(TerrainSettings::erosion),
        POSITIVE.optionalFieldOf("scale", 2.0).forGetter(TerrainSettings::scale),
        NON_NEGATIVE.optionalFieldOf("mountains", 1700.0 / 1500.0).forGetter(TerrainSettings::mountains),
        Codec.unboundedMap(Codec.STRING, BiomeRule.CODEC).optionalFieldOf("biomes", Map.of())
            .forGetter(TerrainSettings::serializedRules),
        Landscape.CODEC.optionalFieldOf("landscape", Landscape.defaults()).forGetter(TerrainSettings::landscape),
        NON_NEGATIVE.optionalFieldOf("field_shrub_density", 0.85).forGetter(TerrainSettings::fieldShrubDensity),
        NaturalSettings.CODEC.optionalFieldOf("natural", NaturalSettings.DEFAULTS).forGetter(TerrainSettings::natural),
        WORLD_OPTIONS.optionalFieldOf("world_options", Map.of())
            .forGetter(TerrainSettings::options),
        WaterfallSettings.CODEC.optionalFieldOf("waterfalls").forGetter(TerrainSettings::waterfalls),
        CaveSettings.CODEC.optionalFieldOf("caves", CaveSettings.DEFAULTS).forGetter(TerrainSettings::caves),
        VERSION_CODEC.optionalFieldOf("algorithm_version").forGetter(settings -> Optional.of(settings.algorithmVersion()))
    ).apply(instance, TerrainSettings::fromSerialized));

    public TerrainSettings {
        biomeRules = Map.copyOf(biomeRules);
        options = Map.copyOf(options);
        Objects.requireNonNull(landscape);
        Objects.requireNonNull(natural);
        if (algorithmVersion < 0) throw new IllegalArgumentException("algorithmVersion must be >= 0");
    }

    public TerrainSettings(double temperature, double humidity, double erosion, double scale,
                           double mountains, Map<BiomeKind, BiomeRule> biomeRules, Landscape landscape,
                           double fieldShrubDensity, NaturalSettings natural, Map<String, Double> options,
                           Optional<WaterfallSettings> waterfalls, CaveSettings caves) {
        this(temperature, humidity, erosion, scale, mountains, biomeRules, landscape, fieldShrubDensity, natural,
            options, waterfalls, caves, CURRENT_ALGORITHM_VERSION);
    }

    public TerrainSettings(double temperature, double humidity, double erosion, double scale,
                           double mountains, Map<BiomeKind, BiomeRule> biomeRules) {
        this(temperature, humidity, erosion, scale, mountains, biomeRules, Landscape.defaults());
    }

    public TerrainSettings(double temperature, double humidity, double erosion, double scale,
                           double mountains, Map<BiomeKind, BiomeRule> biomeRules, Landscape landscape) {
        this(temperature, humidity, erosion, scale, mountains, biomeRules, landscape, 1);
    }

    public TerrainSettings(double temperature, double humidity, double erosion, double scale,
                           double mountains, Map<BiomeKind, BiomeRule> biomeRules, Landscape landscape,
                           double fieldShrubDensity) {
        this(temperature, humidity, erosion, scale, mountains, biomeRules, landscape, fieldShrubDensity, NaturalSettings.DEFAULTS);
    }

    public TerrainSettings(double temperature, double humidity, double erosion, double scale,
                           double mountains, Map<BiomeKind, BiomeRule> biomeRules, Landscape landscape,
                           double fieldShrubDensity, NaturalSettings natural) {
        this(temperature, humidity, erosion, scale, mountains, biomeRules, landscape, fieldShrubDensity, natural, Map.of(), Optional.empty(), CaveSettings.DEFAULTS);
    }

    public WaterfallSettings waterfallSettings() {
        return waterfalls.orElseGet(() -> WaterfallSettings.legacy(this));
    }

    public double option(WorldOption option) {
        return options.getOrDefault(option.key(), option.defaultValue());
    }

    /** Old worlds and presets have no flag: never infer cave biomes from the algorithm version. */
    public boolean verticalBiomesEnabled() {
        return option(WorldOption.VERTICAL_BIOMES) == 1;
    }

    /** Only explicit opt-in changes mountain profiles and lake planting. */
    public boolean scenicDetailEnabled() {
        return option(WorldOption.SCENIC_DETAIL) == 1;
    }

    /** Opt-in, independent of scenic detail. Old worlds keep the original waterfall basins. */
    public boolean alpineShallowsEnabled() {
        return option(WorldOption.ALPINE_SHALLOWS) == 1;
    }

    /** Old worlds retain their original tree rotations unless explicitly opted in. */
    public boolean edgeCrownsEnabled() {
        return option(WorldOption.EDGE_CROWNS) == 1;
    }

    /** Changes only the exposed stone palette of mountain waterfalls. */
    public boolean waterfallStrataEnabled() {
        return option(WorldOption.WATERFALL_STRATA) == 1;
    }

    /** New wild tree shapes are opt-in, independent of edge-facing rotations. */
    public boolean treeSilhouettesEnabled() {
        return option(WorldOption.TREE_SILHOUETTES) == 1;
    }

    /** Wild alder and larch forms are opt-in, independent of crown shape and orientation. */
    public boolean woodlandMixEnabled() {
        return option(WorldOption.WOODLAND_MIX) == 1;
    }

    /** Existing mixed woods keep their original biome IDs until explicitly opted in. */
    public boolean woodlandBiomesEnabled() {
        return option(WorldOption.WOODLAND_BIOMES) == 1 && woodlandMixEnabled()
            && rule(BiomeKind.SHIELD).weight() > 0;
    }

    /** Children of the Shield are habitat overlays: zero excludes, any positive weight allows. */
    public boolean woodlandBiomeEnabled(BiomeKind biome) {
        return (biome == BiomeKind.ALDER_CARR || biome == BiomeKind.LARCH_WOODLAND)
            && woodlandBiomesEnabled() && rule(biome).weight() > 0;
    }

    /** Placement pattern only. The numeric meadow flower density remains independent. */
    public boolean naturalMeadowsEnabled() {
        return option(WorldOption.NATURAL_MEADOWS) == 1;
    }

    /** Natural hillside and hollow springs with outflow rills, ponds and shore flora. */
    public boolean springsEnabled() {
        return option(WorldOption.SPRINGS_ENABLED) == 1 && springsFrequency() > 0;
    }

    public double springsFrequency() {
        return Math.clamp(option(WorldOption.SPRINGS_FREQUENCY), 0.0, 4.0);
    }

    public double springsScale() {
        return Math.clamp(option(WorldOption.SPRINGS_SCALE), 0.35, 2.5);
    }

    /** Slope-guided branching erosion gullies and runoff rills. */
    public boolean gulliesEnabled() {
        return option(WorldOption.GULLIES_ENABLED) == 1 && gulliesFrequency() > 0;
    }

    public double gulliesFrequency() {
        return Math.clamp(option(WorldOption.GULLIES_FREQUENCY), 0.0, 4.0);
    }

    public double gulliesScale() {
        return Math.clamp(option(WorldOption.GULLIES_SCALE), 0.35, 2.5);
    }

    /** Meandering ephemeral dry stream beds and arid wadi channels. */
    public boolean dryStreamsEnabled() {
        return option(WorldOption.DRY_STREAMS_ENABLED) == 1 && dryStreamsFrequency() > 0;
    }

    public double dryStreamsFrequency() {
        return Math.clamp(option(WorldOption.DRY_STREAMS_FREQUENCY), 0.0, 4.0);
    }

    public double dryStreamsScale() {
        return Math.clamp(option(WorldOption.DRY_STREAMS_SCALE), 0.35, 2.5);
    }

    public boolean microgeomorphologyEnabled() {
        return springsEnabled() || gulliesEnabled() || dryStreamsEnabled();
    }

    /** Opt-in water and wind geomorphological traces (fluvial bars, aeolian ripples, coastal notches). */
    public boolean waterWindTracesEnabled() {
        return option(WorldOption.WATER_WIND_TRACES) == 1;
    }

    /** Preserve a manual OFF in a preset/world even when the ordinary sparse default is zero. */
    public TerrainSettings withExplicitToggle(WorldOption option, boolean enabled) {
        if (!option.isToggle()) throw new IllegalArgumentException(option.key());
        return withOption(option, enabled ? 1 : 0, true);
    }

    public TerrainSettings withOption(WorldOption option, double value) {
        return withOption(option, value, false);
    }

    private TerrainSettings withOption(WorldOption option, double value, boolean explicit) {
        if (!option.accepts(value)) throw new IllegalArgumentException(option.key());
        var updated = new java.util.HashMap<>(options);
        if (!explicit && value == option.defaultValue()) updated.remove(option.key());
        else updated.put(option.key(), value);
        Optional<WaterfallSettings> syncedWaterfalls = waterfalls.map(w -> w.withWorldOption(option, value));
        return new TerrainSettings(temperature, humidity, erosion, scale, mountains, biomeRules,
            landscape, fieldShrubDensity, natural, updated, syncedWaterfalls, caves, algorithmVersion);
    }

    public static TerrainSettings defaults() {
        return DEFAULTS;
    }

    public boolean isLegacyAlgorithmVersion() {
        return algorithmVersion == LEGACY_ALGORITHM_VERSION;
    }

    public boolean isV2OrLater() {
        return algorithmVersion >= V2_ALGORITHM_VERSION;
    }

    public boolean isFutureAlgorithmVersion() {
        return algorithmVersion > CURRENT_ALGORITHM_VERSION;
    }

    public TerrainSettings withAlgorithmVersion(int updated) {
        if (updated == algorithmVersion) return this;
        return new TerrainSettings(temperature, humidity, erosion, scale, mountains, biomeRules,
            landscape, fieldShrubDensity, natural, options, waterfalls, caves, updated);
    }

    public boolean sameParametersAs(TerrainSettings other) {
        if (other == null) return false;
        return withAlgorithmVersion(other.algorithmVersion).equals(other);
    }

    public BiomeRule rule(BiomeKind biome) {
        return biomeRules.getOrDefault(biome, STANDARD);
    }

    public TerrainSettings withRule(BiomeKind biome, BiomeRule rule) {
        EnumMap<BiomeKind, BiomeRule> updated = new EnumMap<>(BiomeKind.class);
        updated.putAll(biomeRules);
        if (rule.equals(STANDARD)) {
            updated.remove(biome);
        } else {
            updated.put(biome, rule);
        }
        return new TerrainSettings(temperature, humidity, erosion, scale, mountains, updated, landscape, fieldShrubDensity, natural, options, waterfalls, caves, algorithmVersion);
    }

    public TerrainSettings withLandscape(Landscape updated) {
        return new TerrainSettings(temperature, humidity, erosion, scale, mountains, biomeRules, updated, fieldShrubDensity, natural, options, waterfalls, caves, algorithmVersion);
    }

    public TerrainSettings withCaves(CaveSettings updated) {
        return new TerrainSettings(temperature, humidity, erosion, scale, mountains, biomeRules, landscape, fieldShrubDensity, natural, options, waterfalls, updated, algorithmVersion);
    }

    public TerrainSettings withWaterfalls(WaterfallSettings updated) {
        return new TerrainSettings(temperature, humidity, erosion, scale, mountains, biomeRules, landscape, fieldShrubDensity, natural, options, Optional.of(updated), caves, algorithmVersion);
    }

    double effectiveScale() {
        // Keep sub-block terrain features on a representable coordinate grid.
        return Math.max(scale, 1.0 / 128);
    }

    private Map<String, BiomeRule> serializedRules() {
        return biomeRules.entrySet().stream()
            .collect(Collectors.toMap(entry -> entry.getKey().key(), Map.Entry::getValue));
    }

    private static TerrainSettings fromSerialized(double temperature, double humidity, double erosion, double scale,
                                                   double mountains, Map<String, BiomeRule> rules, Landscape landscape,
                                                   double fieldShrubDensity, NaturalSettings natural, Map<String, Double> options,
                                                   Optional<WaterfallSettings> waterfalls, CaveSettings caves,
                                                   Optional<Integer> algorithmVersion) {
        EnumMap<BiomeKind, BiomeRule> parsed = new EnumMap<>(BiomeKind.class);
        rules.forEach((key, rule) -> {
            BiomeKind biome = BIOMES_BY_KEY.get(key);
            if (biome != null) {
                parsed.put(biome, rule);
            }
        });
        return new TerrainSettings(temperature, humidity, erosion, scale, mountains, parsed, landscape, fieldShrubDensity,
            natural, options, waterfalls, caves, algorithmVersion.orElse(LEGACY_ALGORITHM_VERSION));
    }

    public record BiomeRule(double weight, double stretchX, double stretchZ, double temperature, double humidity) {
        public static final Codec<BiomeRule> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            NON_NEGATIVE.optionalFieldOf("weight", 1.0).forGetter(BiomeRule::weight),
            POSITIVE.optionalFieldOf("stretch_x", 1.0).forGetter(BiomeRule::stretchX),
            POSITIVE.optionalFieldOf("stretch_z", 1.0).forGetter(BiomeRule::stretchZ),
            FINITE.optionalFieldOf("temperature", 0.0).forGetter(BiomeRule::temperature),
            FINITE.optionalFieldOf("humidity", 0.0).forGetter(BiomeRule::humidity)
        ).apply(instance, BiomeRule::new));
    }

    public record Landscape(double relief, double ridgeLength, double peakSharpness, double riverWidth,
                            double riverDepth, double riverDensity, double duneHeight, double lakeDensity,
                            double lakeRadius, double lakeDepth, double forestDensity, double willowDensity,
                            double willowSize, double landFill, double lakePlantDensity, double forestMaturityDistance) {
        private static final Landscape DEFAULTS = new Landscape(1, 6000, 3.0, 250, 22, 1, 24, 1, 1500, 22, 0.56, 0.72, 1, 0, 1, 200);

        public static final Codec<Landscape> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            NON_NEGATIVE.optionalFieldOf("relief", DEFAULTS.relief()).forGetter(Landscape::relief),
            POSITIVE.optionalFieldOf("ridge_length", DEFAULTS.ridgeLength()).forGetter(Landscape::ridgeLength),
            POSITIVE.optionalFieldOf("peak_sharpness", DEFAULTS.peakSharpness()).forGetter(Landscape::peakSharpness),
            NON_NEGATIVE.optionalFieldOf("river_width", DEFAULTS.riverWidth()).forGetter(Landscape::riverWidth),
            NON_NEGATIVE.optionalFieldOf("river_depth", DEFAULTS.riverDepth()).forGetter(Landscape::riverDepth),
            NON_NEGATIVE.optionalFieldOf("river_density", DEFAULTS.riverDensity()).forGetter(Landscape::riverDensity),
            NON_NEGATIVE.optionalFieldOf("dune_height", DEFAULTS.duneHeight()).forGetter(Landscape::duneHeight),
            NON_NEGATIVE.optionalFieldOf("lake_density", DEFAULTS.lakeDensity()).forGetter(Landscape::lakeDensity),
            NON_NEGATIVE.optionalFieldOf("lake_radius", DEFAULTS.lakeRadius()).forGetter(Landscape::lakeRadius),
            NON_NEGATIVE.optionalFieldOf("lake_depth", DEFAULTS.lakeDepth()).forGetter(Landscape::lakeDepth),
            NON_NEGATIVE.optionalFieldOf("forest_density", DEFAULTS.forestDensity()).forGetter(Landscape::forestDensity),
            NON_NEGATIVE.optionalFieldOf("willow_density", DEFAULTS.willowDensity()).forGetter(Landscape::willowDensity),
            POSITIVE.optionalFieldOf("willow_size", DEFAULTS.willowSize()).forGetter(Landscape::willowSize),
            NON_NEGATIVE.optionalFieldOf("land_fill", DEFAULTS.landFill()).forGetter(Landscape::landFill),
            NON_NEGATIVE.optionalFieldOf("lake_plant_density", DEFAULTS.lakePlantDensity())
                .forGetter(Landscape::lakePlantDensity),
            POSITIVE.optionalFieldOf("forest_maturity_distance", DEFAULTS.forestMaturityDistance())
                .forGetter(Landscape::forestMaturityDistance)
        ).apply(instance, Landscape::new));

        public Landscape(double relief, double ridgeLength, double peakSharpness, double riverWidth,
                         double riverDepth, double riverDensity, double duneHeight, double lakeDensity,
                         double lakeRadius, double lakeDepth, double forestDensity, double willowDensity,
                         double willowSize, double landFill, double lakePlantDensity) {
            this(relief, ridgeLength, peakSharpness, riverWidth, riverDepth, riverDensity, duneHeight,
                lakeDensity, lakeRadius, lakeDepth, forestDensity, willowDensity, willowSize, landFill, lakePlantDensity,
                DEFAULTS.forestMaturityDistance());
        }

        public Landscape(double relief, double ridgeLength, double peakSharpness, double riverWidth,
                         double riverDepth, double riverDensity, double duneHeight, double lakeDensity,
                         double lakeRadius, double lakeDepth, double forestDensity, double willowDensity,
                         double willowSize, double landFill) {
            this(relief, ridgeLength, peakSharpness, riverWidth, riverDepth, riverDensity, duneHeight,
                lakeDensity, lakeRadius, lakeDepth, forestDensity, willowDensity, willowSize, landFill, 1);
        }

        public Landscape(double relief, double ridgeLength, double peakSharpness, double riverWidth,
                         double riverDepth, double riverDensity, double duneHeight, double lakeDensity,
                         double lakeRadius, double lakeDepth, double forestDensity, double willowDensity,
                         double willowSize) {
            this(relief, ridgeLength, peakSharpness, riverWidth, riverDepth, riverDensity, duneHeight,
                lakeDensity, lakeRadius, lakeDepth, forestDensity, willowDensity, willowSize, 0, 1);
        }

        public static Landscape defaults() {
            return DEFAULTS;
        }
    }

    static final class NumberCodecs {
        static final Codec<Double> FINITE = Codec.DOUBLE.validate(value -> Double.isFinite(value)
            ? DataResult.success(value) : DataResult.error(() -> "Expected a finite number"));
        static final Codec<Double> NON_NEGATIVE = FINITE.validate(value -> value >= 0
            ? DataResult.success(value) : DataResult.error(() -> "Expected a non-negative number"));
        static final Codec<Double> POSITIVE = FINITE.validate(value -> value > 0
            ? DataResult.success(value) : DataResult.error(() -> "Expected a positive number"));

        private NumberCodecs() {
        }
    }
}
