package dev.stratafront.terrain;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import static dev.stratafront.terrain.TerrainSettings.NumberCodecs.NON_NEGATIVE;

public record NaturalSettings(double terrainHeterogeneity, double boundaryWarp, double foothills,
    double slopeComplexity, double plainsMicrorelief, double riverSinuosity, double riverGradeVariation,
    double shorelineBlend, double reedDensity, double lotusDensity, double littoralDensity) {

    public static final NaturalSettings DEFAULTS = new NaturalSettings(1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1);
    public static final Codec<NaturalSettings> CODEC = RecordCodecBuilder.create(instance -> instance.group(
        NON_NEGATIVE.optionalFieldOf("terrain_heterogeneity", 1.0).forGetter(NaturalSettings::terrainHeterogeneity),
        NON_NEGATIVE.optionalFieldOf("boundary_warp", 1.0).forGetter(NaturalSettings::boundaryWarp),
        NON_NEGATIVE.optionalFieldOf("foothills", 1.0).forGetter(NaturalSettings::foothills),
        NON_NEGATIVE.optionalFieldOf("slope_complexity", 1.0).forGetter(NaturalSettings::slopeComplexity),
        NON_NEGATIVE.optionalFieldOf("plains_microrelief", 1.0).forGetter(NaturalSettings::plainsMicrorelief),
        NON_NEGATIVE.optionalFieldOf("river_sinuosity", 1.0).forGetter(NaturalSettings::riverSinuosity),
        NON_NEGATIVE.optionalFieldOf("river_grade_variation", 1.0).forGetter(NaturalSettings::riverGradeVariation),
        NON_NEGATIVE.optionalFieldOf("shoreline_blend", 1.0).forGetter(NaturalSettings::shorelineBlend),
        NON_NEGATIVE.optionalFieldOf("reed_density", 1.0).forGetter(NaturalSettings::reedDensity),
        NON_NEGATIVE.optionalFieldOf("lotus_density", 1.0).forGetter(NaturalSettings::lotusDensity),
        NON_NEGATIVE.optionalFieldOf("littoral_density", 1.0).forGetter(NaturalSettings::littoralDensity)
    ).apply(instance, NaturalSettings::new));
}
