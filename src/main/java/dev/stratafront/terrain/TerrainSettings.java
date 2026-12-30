package dev.stratafront.terrain;

import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Map.Entry;
import java.util.function.Function;
import java.util.stream.Collectors;

public record TerrainSettings(
    double temperature,
    double humidity,
    double erosion,
    double scale,
    double mountains,
    Map<BiomeKind, TerrainSettings.BiomeRule> biomeRules,
    TerrainSettings.Landscape landscape,
    double fieldShrubDensity,
    NaturalSettings natural,
    Map<String, Double> options,
    Optional<WaterfallSettings> waterfalls,
    CaveSettings caves,
    int algorithmVersion
) {
    public static final int LEGACY_ALGORITHM_VERSION = 0;
    public static final int V1_ALGORITHM_VERSION = 1;
    public static final int V2_ALGORITHM_VERSION = 2;
    public static final int V3_ALGORITHM_VERSION = 3;
    public static final int V4_ALGORITHM_VERSION = 4;
    public static final int CURRENT_ALGORITHM_VERSION = 4;
    private static final Map<String, BiomeKind> BIOMES_BY_KEY = Arrays.stream(BiomeKind.values())
        .collect(Collectors.toUnmodifiableMap(BiomeKind::key, Function.identity()));
    private static final TerrainSettings.BiomeRule STANDARD = new TerrainSettings.BiomeRule(1.0, 1.0, 1.0, 0.0, 0.0);
    private static final TerrainSettings DEFAULTS = new TerrainSettings(
        0.0, 0.0, 0.55, 2.0, 1.1333333333333333, Map.of(), TerrainSettings.Landscape.defaults(), 0.85
    );
    private static final Codec<Integer> VERSION_CODEC = Codec.INT
        .validate(
            value -> {
                if (value < 0) {
                    return DataResult.error(() -> "Expected a non-negative algorithm version, got " + value);
                } else {
                    return value > CURRENT_ALGORITHM_VERSION
                        ? DataResult.error(
                            () -> "Unsupported StrataFront algorithm_version " + value
                                + " (max supported: v" + CURRENT_ALGORITHM_VERSION + "). Please upgrade StrataFront to load this world."
                        )
                        : DataResult.success(value);
                }
            }
        );
    private static final Map<String, WorldOption> OPTIONS_BY_KEY = Arrays.stream(WorldOption.values())
        .collect(Collectors.toUnmodifiableMap(WorldOption::key, Function.identity()));
    private static final Codec<Map<String, Double>> WORLD_OPTIONS = Codec.unboundedMap(Codec.STRING, TerrainSettings.NumberCodecs.FINITE).validate(options -> {
        for (Entry<String, Double> entry : options.entrySet()) {
            WorldOption option = OPTIONS_BY_KEY.get(entry.getKey());
            if (option != null && !option.accepts(entry.getValue())) {
                return DataResult.error(() -> option.isToggle()
                    ? "Expected world_options." + option.key() + " to be 0 or 1"
                    : "Invalid value for world_options." + option.key() + ": " + entry.getValue());
            }
        }

        return DataResult.success(options);
    });
    public static final Codec<TerrainSettings> CODEC = RecordCodecBuilder.create(
        instance -> instance.group(
                TerrainSettings.NumberCodecs.FINITE.optionalFieldOf("temperature", 0.0).forGetter(TerrainSettings::temperature),
                TerrainSettings.NumberCodecs.FINITE.optionalFieldOf("humidity", 0.0).forGetter(TerrainSettings::humidity),
                TerrainSettings.NumberCodecs.NON_NEGATIVE.optionalFieldOf("erosion", 0.55).forGetter(TerrainSettings::erosion),
                TerrainSettings.NumberCodecs.POSITIVE.optionalFieldOf("scale", 2.0).forGetter(TerrainSettings::scale),
                TerrainSettings.NumberCodecs.NON_NEGATIVE.optionalFieldOf("mountains", 1.1333333333333333).forGetter(TerrainSettings::mountains),
                Codec.unboundedMap(Codec.STRING, TerrainSettings.BiomeRule.CODEC)
                    .optionalFieldOf("biomes", Map.of())
                    .forGetter(TerrainSettings::serializedRules),
                TerrainSettings.Landscape.CODEC.optionalFieldOf("landscape", TerrainSettings.Landscape.defaults()).forGetter(TerrainSettings::landscape),
                TerrainSettings.NumberCodecs.NON_NEGATIVE.optionalFieldOf("field_shrub_density", 0.85).forGetter(TerrainSettings::fieldShrubDensity),
                NaturalSettings.CODEC.optionalFieldOf("natural", NaturalSettings.DEFAULTS).forGetter(TerrainSettings::natural),
                WORLD_OPTIONS.optionalFieldOf("world_options", Map.of()).forGetter(TerrainSettings::options),
                WaterfallSettings.CODEC.optionalFieldOf("waterfalls").forGetter(TerrainSettings::waterfalls),
                CaveSettings.CODEC.optionalFieldOf("caves", CaveSettings.DEFAULTS).forGetter(TerrainSettings::caves),
                VERSION_CODEC.optionalFieldOf("algorithm_version").forGetter(settings -> Optional.of(settings.algorithmVersion()))
            )
            .apply(instance, TerrainSettings::fromSerialized)
    );

    public TerrainSettings {
        biomeRules = Map.copyOf(biomeRules);
        options = Map.copyOf(options);
        Objects.requireNonNull(landscape);
        Objects.requireNonNull(natural);
        if (algorithmVersion < 0) {
            throw new IllegalArgumentException("algorithmVersion must be >= 0");
        }
    }

    public TerrainSettings(
        double temperature,
        double humidity,
        double erosion,
        double scale,
        double mountains,
        Map<BiomeKind, TerrainSettings.BiomeRule> biomeRules,
        TerrainSettings.Landscape landscape,
        double fieldShrubDensity,
        NaturalSettings natural,
        Map<String, Double> options,
        Optional<WaterfallSettings> waterfalls,
        CaveSettings caves
    ) {
        this(temperature, humidity, erosion, scale, mountains, biomeRules, landscape, fieldShrubDensity, natural, options, waterfalls, caves, CURRENT_ALGORITHM_VERSION);
    }

    public TerrainSettings(
        double temperature, double humidity, double erosion, double scale, double mountains, Map<BiomeKind, TerrainSettings.BiomeRule> biomeRules
    ) {
        this(temperature, humidity, erosion, scale, mountains, biomeRules, TerrainSettings.Landscape.defaults());
    }

    public TerrainSettings(
        double temperature,
        double humidity,
        double erosion,
        double scale,
        double mountains,
        Map<BiomeKind, TerrainSettings.BiomeRule> biomeRules,
        TerrainSettings.Landscape landscape
    ) {
        this(temperature, humidity, erosion, scale, mountains, biomeRules, landscape, 1.0);
    }

    public TerrainSettings(
        double temperature,
        double humidity,
        double erosion,
        double scale,
        double mountains,
        Map<BiomeKind, TerrainSettings.BiomeRule> biomeRules,
        TerrainSettings.Landscape landscape,
        double fieldShrubDensity
    ) {
        this(temperature, humidity, erosion, scale, mountains, biomeRules, landscape, fieldShrubDensity, NaturalSettings.DEFAULTS);
    }

    public TerrainSettings(
        double temperature,
        double humidity,
        double erosion,
        double scale,
        double mountains,
        Map<BiomeKind, TerrainSettings.BiomeRule> biomeRules,
        TerrainSettings.Landscape landscape,
        double fieldShrubDensity,
        NaturalSettings natural
    ) {
        this(
            temperature,
            humidity,
            erosion,
            scale,
            mountains,
            biomeRules,
            landscape,
            fieldShrubDensity,
            natural,
            Map.of(),
            Optional.empty(),
            CaveSettings.DEFAULTS
        );
    }

    public WaterfallSettings waterfallSettings() {
        return this.waterfalls.orElseGet(() -> WaterfallSettings.legacy(this));
    }

    public double option(WorldOption option) {
        return this.options.getOrDefault(option.key(), option.defaultValue());
    }

    public boolean verticalBiomesEnabled() {
        return this.option(WorldOption.VERTICAL_BIOMES) == 1.0;
    }

    public boolean scenicDetailEnabled() {
        return this.option(WorldOption.SCENIC_DETAIL) == 1.0;
    }

    public boolean alpineShallowsEnabled() {
        return this.option(WorldOption.ALPINE_SHALLOWS) == 1.0;
    }

    public boolean edgeCrownsEnabled() {
        return this.option(WorldOption.EDGE_CROWNS) == 1.0;
    }

    public boolean waterfallStrataEnabled() {
        return this.option(WorldOption.WATERFALL_STRATA) == 1.0;
    }

    public boolean treeSilhouettesEnabled() {
        return this.option(WorldOption.TREE_SILHOUETTES) == 1.0;
    }

    public boolean woodlandMixEnabled() {
        return this.option(WorldOption.WOODLAND_MIX) == 1.0;
    }

    public boolean woodlandBiomesEnabled() {
        return this.option(WorldOption.WOODLAND_BIOMES) == 1.0 && this.woodlandMixEnabled() && this.rule(BiomeKind.SHIELD).weight() > 0.0;
    }

    public boolean woodlandBiomeEnabled(BiomeKind biome) {
        return (biome == BiomeKind.ALDER_CARR || biome == BiomeKind.LARCH_WOODLAND) && this.woodlandBiomesEnabled() && this.rule(biome).weight() > 0.0;
    }

    public boolean naturalMeadowsEnabled() {
        return this.option(WorldOption.NATURAL_MEADOWS) == 1.0;
    }

    public boolean springsEnabled() {
        return this.option(WorldOption.SPRINGS_ENABLED) == 1.0 && this.springsFrequency() > 0.0;
    }

    public double springsFrequency() {
        return Math.clamp(this.option(WorldOption.SPRINGS_FREQUENCY), 0.0, 4.0);
    }

    public double springsScale() {
        return Math.clamp(this.option(WorldOption.SPRINGS_SCALE), 0.35, 2.5);
    }

    public boolean gulliesEnabled() {
        return this.option(WorldOption.GULLIES_ENABLED) == 1.0 && this.gulliesFrequency() > 0.0;
    }

    public double gulliesFrequency() {
        return Math.clamp(this.option(WorldOption.GULLIES_FREQUENCY), 0.0, 4.0);
    }

    public double gulliesScale() {
        return Math.clamp(this.option(WorldOption.GULLIES_SCALE), 0.35, 2.5);
    }

    public boolean dryStreamsEnabled() {
        return this.option(WorldOption.DRY_STREAMS_ENABLED) == 1.0 && this.dryStreamsFrequency() > 0.0;
    }

    public double dryStreamsFrequency() {
        return Math.clamp(this.option(WorldOption.DRY_STREAMS_FREQUENCY), 0.0, 4.0);
    }

    public double dryStreamsScale() {
        return Math.clamp(this.option(WorldOption.DRY_STREAMS_SCALE), 0.35, 2.5);
    }

    public boolean microgeomorphologyEnabled() {
        return this.springsEnabled() || this.gulliesEnabled() || this.dryStreamsEnabled();
    }

    public boolean waterWindTracesEnabled() {
        return this.option(WorldOption.WATER_WIND_TRACES) == 1.0;
    }

    public boolean regionalIdentityEnabled() {
        return this.option(WorldOption.REGIONAL_IDENTITY) == 1.0;
    }

    public boolean regionalBiomesEnabled() {
        return this.option(WorldOption.REGIONAL_BIOMES) == 1.0;
    }

    public boolean riverReworkEnabled() {
        return this.option(WorldOption.RIVER_REWORK) == 1.0;
    }

    public boolean oceanReworkEnabled() {
        return this.option(WorldOption.OCEAN_REWORK) == 1.0;
    }

    public int islandProfile() {
        double value = this.option(WorldOption.ISLAND_PROFILE);
        return WorldOption.ISLAND_PROFILE.accepts(value) ? (int)value : 0;
    }

    public int temperatureMode() {
        double value = this.option(WorldOption.TEMPERATURE_MODE);
        return WorldOption.TEMPERATURE_MODE.accepts(value) ? (int)value : 0;
    }

    public TerrainSettings withExplicitToggle(WorldOption option, boolean enabled) {
        if (!option.isToggle()) {
            throw new IllegalArgumentException(option.key());
        } else {
            return this.withOption(option, enabled ? 1.0 : 0.0, true);
        }
    }

    public TerrainSettings withOption(WorldOption option, double value) {
        return this.withOption(option, value, false);
    }

    private TerrainSettings withOption(WorldOption option, double value, boolean explicit) {
        if (!option.accepts(value)) {
            throw new IllegalArgumentException(option.key());
        }

        HashMap<String, Double> updated = new HashMap<>(this.options);
        if (!explicit && value == option.defaultValue()) {
            updated.remove(option.key());
        } else {
            updated.put(option.key(), value);
        }

        Optional<WaterfallSettings> syncedWaterfalls = this.waterfalls.map(w -> w.withWorldOption(option, value));
        return new TerrainSettings(
            this.temperature,
            this.humidity,
            this.erosion,
            this.scale,
            this.mountains,
            this.biomeRules,
            this.landscape,
            this.fieldShrubDensity,
            this.natural,
            updated,
            syncedWaterfalls,
            this.caves,
            this.algorithmVersion
        );
    }

    public static TerrainSettings defaults() {
        return DEFAULTS;
    }

    public boolean isLegacyAlgorithmVersion() {
        return this.algorithmVersion == 0;
    }

    public boolean isV2OrLater() {
        return this.algorithmVersion >= 2;
    }

    public boolean isV3OrLater() {
        return this.algorithmVersion >= 3;
    }

    public boolean isV4OrLater() {
        return this.algorithmVersion >= 4;
    }

    public boolean isFutureAlgorithmVersion() {
        return this.algorithmVersion > CURRENT_ALGORITHM_VERSION;
    }

    public TerrainSettings withAlgorithmVersion(int updated) {
        return updated == this.algorithmVersion
            ? this
            : new TerrainSettings(
                this.temperature,
                this.humidity,
                this.erosion,
                this.scale,
                this.mountains,
                this.biomeRules,
                this.landscape,
                this.fieldShrubDensity,
                this.natural,
                this.options,
                this.waterfalls,
                this.caves,
                updated
            );
    }

    public boolean sameParametersAs(TerrainSettings other) {
        return other == null ? false : this.withAlgorithmVersion(other.algorithmVersion).equals(other);
    }

    public TerrainSettings.BiomeRule rule(BiomeKind biome) {
        return this.biomeRules.getOrDefault(biome, STANDARD);
    }

    public TerrainSettings withRule(BiomeKind biome, TerrainSettings.BiomeRule rule) {
        EnumMap<BiomeKind, TerrainSettings.BiomeRule> updated = new EnumMap<>(BiomeKind.class);
        updated.putAll(this.biomeRules);
        if (rule.equals(STANDARD)) {
            updated.remove(biome);
        } else {
            updated.put(biome, rule);
        }

        return new TerrainSettings(
            this.temperature,
            this.humidity,
            this.erosion,
            this.scale,
            this.mountains,
            updated,
            this.landscape,
            this.fieldShrubDensity,
            this.natural,
            this.options,
            this.waterfalls,
            this.caves,
            this.algorithmVersion
        );
    }

    public TerrainSettings withLandscape(TerrainSettings.Landscape updated) {
        return new TerrainSettings(
            this.temperature,
            this.humidity,
            this.erosion,
            this.scale,
            this.mountains,
            this.biomeRules,
            updated,
            this.fieldShrubDensity,
            this.natural,
            this.options,
            this.waterfalls,
            this.caves,
            this.algorithmVersion
        );
    }

    public TerrainSettings withCaves(CaveSettings updated) {
        return new TerrainSettings(
            this.temperature,
            this.humidity,
            this.erosion,
            this.scale,
            this.mountains,
            this.biomeRules,
            this.landscape,
            this.fieldShrubDensity,
            this.natural,
            this.options,
            this.waterfalls,
            updated,
            this.algorithmVersion
        );
    }

    public TerrainSettings withWaterfalls(WaterfallSettings updated) {
        return new TerrainSettings(
            this.temperature,
            this.humidity,
            this.erosion,
            this.scale,
            this.mountains,
            this.biomeRules,
            this.landscape,
            this.fieldShrubDensity,
            this.natural,
            this.options,
            Optional.of(updated),
            this.caves,
            this.algorithmVersion
        );
    }

    double effectiveScale() {
        return Math.max(this.scale, 0.0078125);
    }

    private Map<String, TerrainSettings.BiomeRule> serializedRules() {
        return this.biomeRules.entrySet().stream().collect(Collectors.toMap(entry -> entry.getKey().key(), Entry::getValue));
    }

    private static TerrainSettings fromSerialized(
        double temperature,
        double humidity,
        double erosion,
        double scale,
        double mountains,
        Map<String, TerrainSettings.BiomeRule> rules,
        TerrainSettings.Landscape landscape,
        double fieldShrubDensity,
        NaturalSettings natural,
        Map<String, Double> options,
        Optional<WaterfallSettings> waterfalls,
        CaveSettings caves,
        Optional<Integer> algorithmVersion
    ) {
        EnumMap<BiomeKind, TerrainSettings.BiomeRule> parsed = new EnumMap<>(BiomeKind.class);
        rules.forEach((key, rule) -> {
            BiomeKind biome = BIOMES_BY_KEY.get(key);
            if (biome != null) {
                parsed.put(biome, rule);
            }
        });
        return new TerrainSettings(
            temperature,
            humidity,
            erosion,
            scale,
            mountains,
            parsed,
            landscape,
            fieldShrubDensity,
            natural,
            options,
            waterfalls,
            caves,
            algorithmVersion.orElse(0)
        );
    }

    public record BiomeRule(double weight, double stretchX, double stretchZ, double temperature, double humidity) {
        public static final Codec<TerrainSettings.BiomeRule> CODEC = RecordCodecBuilder.create(
            instance -> instance.group(
                    TerrainSettings.NumberCodecs.NON_NEGATIVE.optionalFieldOf("weight", 1.0).forGetter(TerrainSettings.BiomeRule::weight),
                    TerrainSettings.NumberCodecs.POSITIVE.optionalFieldOf("stretch_x", 1.0).forGetter(TerrainSettings.BiomeRule::stretchX),
                    TerrainSettings.NumberCodecs.POSITIVE.optionalFieldOf("stretch_z", 1.0).forGetter(TerrainSettings.BiomeRule::stretchZ),
                    TerrainSettings.NumberCodecs.FINITE.optionalFieldOf("temperature", 0.0).forGetter(TerrainSettings.BiomeRule::temperature),
                    TerrainSettings.NumberCodecs.FINITE.optionalFieldOf("humidity", 0.0).forGetter(TerrainSettings.BiomeRule::humidity)
                )
                .apply(instance, TerrainSettings.BiomeRule::new)
        );
    }

    public record Landscape(
        double relief,
        double ridgeLength,
        double peakSharpness,
        double riverWidth,
        double riverDepth,
        double riverDensity,
        double duneHeight,
        double lakeDensity,
        double lakeRadius,
        double lakeDepth,
        double forestDensity,
        double willowDensity,
        double willowSize,
        double landFill,
        double lakePlantDensity,
        double forestMaturityDistance
    ) {
        private static final TerrainSettings.Landscape DEFAULTS = new TerrainSettings.Landscape(
            1.0, 6000.0, 3.0, 250.0, 22.0, 1.0, 24.0, 1.0, 1500.0, 22.0, 0.56, 0.72, 1.0, 0.0, 1.0, 200.0
        );
        public static final Codec<TerrainSettings.Landscape> CODEC = RecordCodecBuilder.create(
            instance -> instance.group(
                    TerrainSettings.NumberCodecs.NON_NEGATIVE.optionalFieldOf("relief", DEFAULTS.relief()).forGetter(TerrainSettings.Landscape::relief),
                    TerrainSettings.NumberCodecs.POSITIVE
                        .optionalFieldOf("ridge_length", DEFAULTS.ridgeLength())
                        .forGetter(TerrainSettings.Landscape::ridgeLength),
                    TerrainSettings.NumberCodecs.POSITIVE
                        .optionalFieldOf("peak_sharpness", DEFAULTS.peakSharpness())
                        .forGetter(TerrainSettings.Landscape::peakSharpness),
                    TerrainSettings.NumberCodecs.NON_NEGATIVE
                        .optionalFieldOf("river_width", DEFAULTS.riverWidth())
                        .forGetter(TerrainSettings.Landscape::riverWidth),
                    TerrainSettings.NumberCodecs.NON_NEGATIVE
                        .optionalFieldOf("river_depth", DEFAULTS.riverDepth())
                        .forGetter(TerrainSettings.Landscape::riverDepth),
                    TerrainSettings.NumberCodecs.NON_NEGATIVE
                        .optionalFieldOf("river_density", DEFAULTS.riverDensity())
                        .forGetter(TerrainSettings.Landscape::riverDensity),
                    TerrainSettings.NumberCodecs.NON_NEGATIVE
                        .optionalFieldOf("dune_height", DEFAULTS.duneHeight())
                        .forGetter(TerrainSettings.Landscape::duneHeight),
                    TerrainSettings.NumberCodecs.NON_NEGATIVE
                        .optionalFieldOf("lake_density", DEFAULTS.lakeDensity())
                        .forGetter(TerrainSettings.Landscape::lakeDensity),
                    TerrainSettings.NumberCodecs.NON_NEGATIVE
                        .optionalFieldOf("lake_radius", DEFAULTS.lakeRadius())
                        .forGetter(TerrainSettings.Landscape::lakeRadius),
                    TerrainSettings.NumberCodecs.NON_NEGATIVE
                        .optionalFieldOf("lake_depth", DEFAULTS.lakeDepth())
                        .forGetter(TerrainSettings.Landscape::lakeDepth),
                    TerrainSettings.NumberCodecs.NON_NEGATIVE
                        .optionalFieldOf("forest_density", DEFAULTS.forestDensity())
                        .forGetter(TerrainSettings.Landscape::forestDensity),
                    TerrainSettings.NumberCodecs.NON_NEGATIVE
                        .optionalFieldOf("willow_density", DEFAULTS.willowDensity())
                        .forGetter(TerrainSettings.Landscape::willowDensity),
                    TerrainSettings.NumberCodecs.POSITIVE
                        .optionalFieldOf("willow_size", DEFAULTS.willowSize())
                        .forGetter(TerrainSettings.Landscape::willowSize),
                    TerrainSettings.NumberCodecs.NON_NEGATIVE.optionalFieldOf("land_fill", DEFAULTS.landFill()).forGetter(TerrainSettings.Landscape::landFill),
                    TerrainSettings.NumberCodecs.NON_NEGATIVE
                        .optionalFieldOf("lake_plant_density", DEFAULTS.lakePlantDensity())
                        .forGetter(TerrainSettings.Landscape::lakePlantDensity),
                    TerrainSettings.NumberCodecs.POSITIVE
                        .optionalFieldOf("forest_maturity_distance", DEFAULTS.forestMaturityDistance())
                        .forGetter(TerrainSettings.Landscape::forestMaturityDistance)
                )
                .apply(instance, TerrainSettings.Landscape::new)
        );

        public Landscape(
            double relief,
            double ridgeLength,
            double peakSharpness,
            double riverWidth,
            double riverDepth,
            double riverDensity,
            double duneHeight,
            double lakeDensity,
            double lakeRadius,
            double lakeDepth,
            double forestDensity,
            double willowDensity,
            double willowSize,
            double landFill,
            double lakePlantDensity
        ) {
            this(
                relief,
                ridgeLength,
                peakSharpness,
                riverWidth,
                riverDepth,
                riverDensity,
                duneHeight,
                lakeDensity,
                lakeRadius,
                lakeDepth,
                forestDensity,
                willowDensity,
                willowSize,
                landFill,
                lakePlantDensity,
                DEFAULTS.forestMaturityDistance()
            );
        }

        public Landscape(
            double relief,
            double ridgeLength,
            double peakSharpness,
            double riverWidth,
            double riverDepth,
            double riverDensity,
            double duneHeight,
            double lakeDensity,
            double lakeRadius,
            double lakeDepth,
            double forestDensity,
            double willowDensity,
            double willowSize,
            double landFill
        ) {
            this(
                relief,
                ridgeLength,
                peakSharpness,
                riverWidth,
                riverDepth,
                riverDensity,
                duneHeight,
                lakeDensity,
                lakeRadius,
                lakeDepth,
                forestDensity,
                willowDensity,
                willowSize,
                landFill,
                1.0
            );
        }

        public Landscape(
            double relief,
            double ridgeLength,
            double peakSharpness,
            double riverWidth,
            double riverDepth,
            double riverDensity,
            double duneHeight,
            double lakeDensity,
            double lakeRadius,
            double lakeDepth,
            double forestDensity,
            double willowDensity,
            double willowSize
        ) {
            this(
                relief,
                ridgeLength,
                peakSharpness,
                riverWidth,
                riverDepth,
                riverDensity,
                duneHeight,
                lakeDensity,
                lakeRadius,
                lakeDepth,
                forestDensity,
                willowDensity,
                willowSize,
                0.0,
                1.0
            );
        }

        public static TerrainSettings.Landscape defaults() {
            return DEFAULTS;
        }
    }

    static final class NumberCodecs {
        static final Codec<Double> FINITE = Codec.DOUBLE
            .validate(value -> Double.isFinite(value) ? DataResult.success(value) : DataResult.error(() -> "Expected a finite number"));
        static final Codec<Double> NON_NEGATIVE = FINITE.validate(
            value -> value >= 0.0 ? DataResult.success(value) : DataResult.error(() -> "Expected a non-negative number")
        );
        static final Codec<Double> POSITIVE = FINITE.validate(
            value -> value > 0.0 ? DataResult.success(value) : DataResult.error(() -> "Expected a positive number")
        );

        private NumberCodecs() {
        }
    }
}
