package dev.stratafront.terrain;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

public record CaveSettings(boolean enabled, double faultSpacing, double faultWidth, double dip,
                           double hallSize, int cover, int waterBuffer, Megacaverns megacaverns,
                           Entrances entrances, CaveZoneSettings zones, int faultEndTaper, Waves waves) {
    public static final CaveSettings DEFAULTS = new CaveSettings(true, 336, 13, 0.60, 40, 12, 6,
        Megacaverns.DEFAULTS, Entrances.DEFAULTS, CaveZoneSettings.DEFAULTS, 44, Waves.DEFAULTS);
    public static final Codec<CaveSettings> CODEC = RecordCodecBuilder.create(i -> i.group(
        Codec.BOOL.optionalFieldOf("enabled", DEFAULTS.enabled()).forGetter(CaveSettings::enabled),
        Codec.doubleRange(72, 768).optionalFieldOf("fault_spacing", DEFAULTS.faultSpacing()).forGetter(CaveSettings::faultSpacing),
        Codec.doubleRange(2, 22).optionalFieldOf("fault_width", DEFAULTS.faultWidth()).forGetter(CaveSettings::faultWidth),
        Codec.doubleRange(0.25, 2).optionalFieldOf("dip", DEFAULTS.dip()).forGetter(CaveSettings::dip),
        Codec.doubleRange(0, 64).optionalFieldOf("hall_size", DEFAULTS.hallSize()).forGetter(CaveSettings::hallSize),
        Codec.intRange(6, 96).optionalFieldOf("roof_cover", DEFAULTS.cover()).forGetter(CaveSettings::cover),
        Codec.intRange(4, 48).optionalFieldOf("water_buffer", DEFAULTS.waterBuffer()).forGetter(CaveSettings::waterBuffer),
        Megacaverns.CODEC.optionalFieldOf("megacaverns", Megacaverns.DEFAULTS).forGetter(CaveSettings::megacaverns),
        Entrances.CODEC.optionalFieldOf("entrances", Entrances.DEFAULTS).forGetter(CaveSettings::entrances),
        CaveZoneSettings.CODEC.optionalFieldOf("zones", CaveZoneSettings.DEFAULTS).forGetter(CaveSettings::zones),
        Codec.intRange(12, 96).optionalFieldOf("fault_end_taper", DEFAULTS.faultEndTaper()).forGetter(CaveSettings::faultEndTaper),
        Waves.CODEC.optionalFieldOf("fault_waves", Waves.DEFAULTS).forGetter(CaveSettings::waves)
    ).apply(i, CaveSettings::new));

    public record Waves(double frequency, double amplitude, double crossSpacing, double dipVariation) {
        static final Waves DEFAULTS = new Waves(1, 1, 1.38, 1);
        static final Codec<Waves> CODEC = RecordCodecBuilder.create(i -> i.group(
            FaultControl.FREQUENCY.codec().optionalFieldOf("frequency", DEFAULTS.frequency()).forGetter(Waves::frequency),
            FaultControl.AMPLITUDE.codec().optionalFieldOf("amplitude", DEFAULTS.amplitude()).forGetter(Waves::amplitude),
            FaultControl.CROSS_SPACING.codec().optionalFieldOf("cross_spacing", DEFAULTS.crossSpacing()).forGetter(Waves::crossSpacing),
            FaultControl.DIP_VARIATION.codec().optionalFieldOf("dip_variation", DEFAULTS.dipVariation()).forGetter(Waves::dipVariation)
        ).apply(i, Waves::new));
    }

    public enum FaultControl {
        SPACING(72, 768), WIDTH(2, 22), DIP(0.25, 2), HALL_SIZE(0, 64), END_TAPER(12, 96),
        FREQUENCY(0.05, 8), AMPLITUDE(0, 3), CROSS_SPACING(0.6, 4), DIP_VARIATION(0, 3);

        private final double min;
        private final double max;

        FaultControl(double min, double max) {
            this.min = min;
            this.max = max;
        }

        Codec<Double> codec() {
            return Codec.doubleRange(min, max);
        }

        public boolean accepts(double value) {
            return value >= min && value <= max && (this != END_TAPER || value == Math.rint(value));
        }

        public double read(CaveSettings c) {
            return switch (this) {
                case SPACING -> c.faultSpacing();
                case WIDTH -> c.faultWidth();
                case DIP -> c.dip();
                case HALL_SIZE -> c.hallSize();
                case END_TAPER -> c.faultEndTaper();
                case FREQUENCY -> c.waves().frequency();
                case AMPLITUDE -> c.waves().amplitude();
                case CROSS_SPACING -> c.waves().crossSpacing();
                case DIP_VARIATION -> c.waves().dipVariation();
            };
        }

        public CaveSettings write(CaveSettings c, double value) {
            Waves w = c.waves();
            return new CaveSettings(c.enabled(), this == SPACING ? value : c.faultSpacing(),
                this == WIDTH ? value : c.faultWidth(), this == DIP ? value : c.dip(),
                this == HALL_SIZE ? value : c.hallSize(), c.cover(), c.waterBuffer(), c.megacaverns(),
                c.entrances(), c.zones(), this == END_TAPER ? (int) value : c.faultEndTaper(),
                new Waves(this == FREQUENCY ? value : w.frequency(), this == AMPLITUDE ? value : w.amplitude(),
                    this == CROSS_SPACING ? value : w.crossSpacing(), this == DIP_VARIATION ? value : w.dipVariation()));
        }
    }

    public enum CaveControl {
        ROOF_COVER(6, 96, true),
        WATER_BUFFER(4, 48, true),
        MEGACAVERN_ROOF_COVER(40, 128, true),
        MEGACAVERN_SCALE(160, 1600, false),
        MEGACAVERN_HEIGHT(20, 360, true),
        MEGACAVERN_PILLAR_CHANCE(0, 1, false),
        MEGACAVERN_LAVA_OFFSET(9, 128, true),
        ENTRANCE_RIVER_RELIEF(12, 180, true),
        ENTRANCE_MEGA_RELIEF(30, 320, true),
        ENTRANCE_MEGA_DIAMETER(28, 160, true),
        ENTRANCE_MEGA_CHANCE(0, 1, false);

        private final double min;
        private final double max;
        private final boolean integer;

        CaveControl(double min, double max, boolean integer) {
            this.min = min;
            this.max = max;
            this.integer = integer;
        }

        public boolean accepts(double value) {
            return Double.isFinite(value) && value >= min && value <= max && (!integer || value == Math.rint(value));
        }

        public double read(CaveSettings c) {
            return switch (this) {
                case ROOF_COVER -> c.cover();
                case WATER_BUFFER -> c.waterBuffer();
                case MEGACAVERN_ROOF_COVER -> c.megacaverns().cover();
                case MEGACAVERN_SCALE -> c.megacaverns().scale();
                case MEGACAVERN_HEIGHT -> c.megacaverns().height();
                case MEGACAVERN_PILLAR_CHANCE -> c.megacaverns().pillarChance();
                case MEGACAVERN_LAVA_OFFSET -> c.megacaverns().lavaOffset();
                case ENTRANCE_RIVER_RELIEF -> c.entrances().riverRelief();
                case ENTRANCE_MEGA_RELIEF -> c.entrances().megaRelief();
                case ENTRANCE_MEGA_DIAMETER -> c.entrances().megaDiameter();
                case ENTRANCE_MEGA_CHANCE -> c.entrances().megaChance();
            };
        }

        public CaveSettings write(CaveSettings c, double value) {
            Megacaverns m = c.megacaverns();
            Entrances e = c.entrances();
            return new CaveSettings(
                c.enabled(), c.faultSpacing(), c.faultWidth(), c.dip(), c.hallSize(),
                this == ROOF_COVER ? (int) value : c.cover(),
                this == WATER_BUFFER ? (int) value : c.waterBuffer(),
                new Megacaverns(
                    m.mode(), m.minYThreshold(),
                    this == MEGACAVERN_ROOF_COVER ? (int) value : m.cover(),
                    this == MEGACAVERN_SCALE ? value : m.scale(),
                    this == MEGACAVERN_HEIGHT ? (int) value : m.height(),
                    this == MEGACAVERN_PILLAR_CHANCE ? value : m.pillarChance(),
                    this == MEGACAVERN_LAVA_OFFSET ? (int) value : m.lavaOffset()),
                new Entrances(
                    e.enabled(),
                    this == ENTRANCE_RIVER_RELIEF ? (int) value : e.riverRelief(),
                    this == ENTRANCE_MEGA_RELIEF ? (int) value : e.megaRelief(),
                    this == ENTRANCE_MEGA_DIAMETER ? (int) value : e.megaDiameter(),
                    this == ENTRANCE_MEGA_CHANCE ? value : e.megaChance()),
                c.zones(), c.faultEndTaper(), c.waves());
        }
    }

    public record Entrances(boolean enabled, int riverRelief, int megaRelief, int megaDiameter, double megaChance) {
        static final Entrances DEFAULTS = new Entrances(true, 42, 98, 82, 0.24);
        static final Codec<Entrances> CODEC = RecordCodecBuilder.create(i -> i.group(
            Codec.BOOL.optionalFieldOf("enabled", true).forGetter(Entrances::enabled),
            Codec.intRange(12, 180).optionalFieldOf("river_relief", 42).forGetter(Entrances::riverRelief),
            Codec.intRange(30, 320).optionalFieldOf("mega_relief", 98).forGetter(Entrances::megaRelief),
            Codec.intRange(28, 160).optionalFieldOf("mega_diameter", 82).forGetter(Entrances::megaDiameter),
            Codec.doubleRange(0, 1).optionalFieldOf("mega_chance", 0.24).forGetter(Entrances::megaChance)
        ).apply(i, Entrances::new));
    }

    public record Megacaverns(String mode, int minYThreshold, int cover, double scale, int height,
                              double pillarChance, int lavaOffset) {
        static final Megacaverns DEFAULTS = new Megacaverns("auto", -128, 48, 480, 52, 0.38, 21);
        static final Codec<Megacaverns> CODEC = RecordCodecBuilder.create(i -> i.group(
            Codec.STRING.validate(v -> switch (v) {
                case "auto", "on", "off" -> com.mojang.serialization.DataResult.success(v);
                default -> com.mojang.serialization.DataResult.error(() -> "Expected auto, on, or off");
            }).optionalFieldOf("mode", "auto").forGetter(Megacaverns::mode),
            Codec.intRange(-2032, -16).optionalFieldOf("min_y_threshold", -128).forGetter(Megacaverns::minYThreshold),
            Codec.intRange(40, 128).optionalFieldOf("roof_cover", 48).forGetter(Megacaverns::cover),
            Codec.doubleRange(160, 1600).optionalFieldOf("scale", 480.0).forGetter(Megacaverns::scale),
            Codec.intRange(20, 360).optionalFieldOf("height", 52).forGetter(Megacaverns::height),
            Codec.doubleRange(0, 1).optionalFieldOf("pillar_chance", 0.38).forGetter(Megacaverns::pillarChance),
            Codec.intRange(9, 128).optionalFieldOf("lava_sea_offset", 21).forGetter(Megacaverns::lavaOffset)
        ).apply(i, Megacaverns::new));

        boolean active(WorldBounds bounds) {
            return mode.equals("on") || mode.equals("auto") && bounds.minY() <= minYThreshold;
        }
    }
}
