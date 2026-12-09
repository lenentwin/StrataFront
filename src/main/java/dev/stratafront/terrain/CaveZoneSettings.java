package dev.stratafront.terrain;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

public record CaveZoneSettings(boolean enabled, double wetThreshold, double dryThreshold, double coldThreshold,
                               int alpineRelief, double richDepth, double geothermalThreshold, Weights weights,
                               double lichenChance, double puddleChance, double dryOreKeep,
                               double richOre, double thermalOre, double megaGold, double megaDiamond) {
    private static final Codec<Double> CHANCE = Codec.doubleRange(0, 1);
    public static final CaveZoneSettings DEFAULTS = new CaveZoneSettings(true, 0.38, -0.25, -0.30,
        125, 0.52, 0.56, Weights.DEFAULTS, 0.08, 0.14, 0.19, 0.13, 0.10, 0.075, 0.012);
    public static final Codec<CaveZoneSettings> CODEC = RecordCodecBuilder.create(i -> i.group(
        Codec.BOOL.optionalFieldOf("enabled", true).forGetter(CaveZoneSettings::enabled),
        Codec.doubleRange(-1.5, 1.5).optionalFieldOf("wet_threshold", 0.38).forGetter(CaveZoneSettings::wetThreshold),
        Codec.doubleRange(-1.5, 1.5).optionalFieldOf("dry_threshold", -0.25).forGetter(CaveZoneSettings::dryThreshold),
        Codec.doubleRange(-1.5, 1.5).optionalFieldOf("cold_threshold", -0.30).forGetter(CaveZoneSettings::coldThreshold),
        Codec.intRange(32, 800).optionalFieldOf("alpine_relief", 125).forGetter(CaveZoneSettings::alpineRelief),
        CHANCE.optionalFieldOf("rich_depth_fraction", 0.52).forGetter(CaveZoneSettings::richDepth),
        Codec.doubleRange(-1, 1).optionalFieldOf("geothermal_threshold", 0.56).forGetter(CaveZoneSettings::geothermalThreshold),
        Weights.CODEC.optionalFieldOf("weights", Weights.DEFAULTS).forGetter(CaveZoneSettings::weights),
        CHANCE.optionalFieldOf("lichen_chance", 0.08).forGetter(CaveZoneSettings::lichenChance),
        CHANCE.optionalFieldOf("puddle_chance", 0.14).forGetter(CaveZoneSettings::puddleChance),
        CHANCE.optionalFieldOf("dry_ore_keep", 0.19).forGetter(CaveZoneSettings::dryOreKeep),
        CHANCE.optionalFieldOf("rich_ore", 0.13).forGetter(CaveZoneSettings::richOre),
        CHANCE.optionalFieldOf("thermal_ore", 0.10).forGetter(CaveZoneSettings::thermalOre),
        CHANCE.optionalFieldOf("mega_gold", 0.075).forGetter(CaveZoneSettings::megaGold),
        CHANCE.optionalFieldOf("mega_diamond", 0.012).forGetter(CaveZoneSettings::megaDiamond)
    ).apply(i, CaveZoneSettings::new));

    public record Weights(double wet, double dry, double rich, double glacial, double geothermal) {
        static final Weights DEFAULTS = new Weights(1, 1, 1, 1, 1);
        static final Codec<Weights> CODEC = RecordCodecBuilder.create(i -> i.group(
            CHANCE.optionalFieldOf("wet", 1.0).forGetter(Weights::wet),
            CHANCE.optionalFieldOf("dry", 1.0).forGetter(Weights::dry),
            CHANCE.optionalFieldOf("rich", 1.0).forGetter(Weights::rich),
            CHANCE.optionalFieldOf("glacial", 1.0).forGetter(Weights::glacial),
            CHANCE.optionalFieldOf("geothermal", 1.0).forGetter(Weights::geothermal)
        ).apply(i, Weights::new));
    }

    public enum ZoneControl {
        WET_WEIGHT(0, 1, false),
        DRY_WEIGHT(0, 1, false),
        RICH_WEIGHT(0, 1, false),
        GLACIAL_WEIGHT(0, 1, false),
        THERMAL_WEIGHT(0, 1, false),
        ALPINE_RELIEF(32, 800, true),
        COLD_THRESHOLD(-1.5, 1.5, false),
        RICH_ORE(0, 1, false),
        THERMAL_ORE(0, 1, false),
        MEGA_GOLD(0, 1, false),
        MEGA_DIAMOND(0, 1, false),
        PUDDLE_CHANCE(0, 1, false);

        private final double min;
        private final double max;
        private final boolean integer;

        ZoneControl(double min, double max, boolean integer) {
            this.min = min;
            this.max = max;
            this.integer = integer;
        }

        public boolean accepts(double value) {
            return Double.isFinite(value) && value >= min && value <= max && (!integer || value == Math.rint(value));
        }

        public double read(CaveSettings c) {
            CaveZoneSettings z = c.zones();
            Weights w = z.weights();
            return switch (this) {
                case WET_WEIGHT -> w.wet();
                case DRY_WEIGHT -> w.dry();
                case RICH_WEIGHT -> w.rich();
                case GLACIAL_WEIGHT -> w.glacial();
                case THERMAL_WEIGHT -> w.geothermal();
                case ALPINE_RELIEF -> z.alpineRelief();
                case COLD_THRESHOLD -> z.coldThreshold();
                case RICH_ORE -> z.richOre();
                case THERMAL_ORE -> z.thermalOre();
                case MEGA_GOLD -> z.megaGold();
                case MEGA_DIAMOND -> z.megaDiamond();
                case PUDDLE_CHANCE -> z.puddleChance();
            };
        }

        public CaveSettings write(CaveSettings c, double value) {
            CaveZoneSettings z = c.zones();
            Weights w = z.weights();
            Weights updatedWeights = new Weights(
                this == WET_WEIGHT ? value : w.wet(),
                this == DRY_WEIGHT ? value : w.dry(),
                this == RICH_WEIGHT ? value : w.rich(),
                this == GLACIAL_WEIGHT ? value : w.glacial(),
                this == THERMAL_WEIGHT ? value : w.geothermal());
            CaveZoneSettings updatedZones = new CaveZoneSettings(
                z.enabled(), z.wetThreshold(), z.dryThreshold(),
                this == COLD_THRESHOLD ? value : z.coldThreshold(),
                this == ALPINE_RELIEF ? (int) value : z.alpineRelief(),
                z.richDepth(), z.geothermalThreshold(), updatedWeights,
                z.lichenChance(),
                this == PUDDLE_CHANCE ? value : z.puddleChance(),
                z.dryOreKeep(),
                this == RICH_ORE ? value : z.richOre(),
                this == THERMAL_ORE ? value : z.thermalOre(),
                this == MEGA_GOLD ? value : z.megaGold(),
                this == MEGA_DIAMOND ? value : z.megaDiamond());
            return new CaveSettings(c.enabled(), c.faultSpacing(), c.faultWidth(), c.dip(), c.hallSize(),
                c.cover(), c.waterBuffer(), c.megacaverns(), c.entrances(), updatedZones, c.faultEndTaper(), c.waves());
        }
    }
}
