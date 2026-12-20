package dev.stratafront.terrain;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import static dev.stratafront.terrain.WorldOption.*;

public record WaterfallSettings(boolean enabled, double chance, double minimumDrop, double maximumDrop,
                                double width, double poolDepth, double poolRadius, double pressure) {
    public static final WaterfallSettings DEFAULTS = new WaterfallSettings(true, 0.85, 6, 110, 16, 1.4, 20, 1.15);
    public static final Codec<WaterfallSettings> CODEC = RecordCodecBuilder.create(i -> i.group(
        Codec.BOOL.optionalFieldOf("enabled", true).forGetter(WaterfallSettings::enabled),
        Codec.doubleRange(0, 1).optionalFieldOf("chance", 0.85).forGetter(WaterfallSettings::chance),
        Codec.doubleRange(2, 256).optionalFieldOf("minimum_drop", 6.0).forGetter(WaterfallSettings::minimumDrop),
        Codec.doubleRange(0, 256).optionalFieldOf("maximum_drop", 110.0).forGetter(WaterfallSettings::maximumDrop),
        Codec.doubleRange(3, 56).optionalFieldOf("width", 16.0).forGetter(WaterfallSettings::width),
        Codec.doubleRange(0, 24).optionalFieldOf("pool_depth", 1.4).forGetter(WaterfallSettings::poolDepth),
        Codec.doubleRange(2, 64).optionalFieldOf("pool_radius", 20.0).forGetter(WaterfallSettings::poolRadius),
        Codec.doubleRange(0, 4).optionalFieldOf("pressure", 1.15).forGetter(WaterfallSettings::pressure)
    ).apply(i, WaterfallSettings::new));

    static WaterfallSettings legacy(TerrainSettings s) {
        double minDrop = s.options().containsKey(FALL_MIN_DROP.key())
            ? Math.clamp(s.option(FALL_MIN_DROP), 2, 256)
            : Math.max(2, s.option(CASCADE_MIN_DROP));
        return new WaterfallSettings(true, s.option(FALL_CHANCE), minDrop,
            Math.min(256, s.option(FALL_MAX_DROP)), Math.clamp(s.option(FALL_SLOT_WIDTH), 3, 56),
            Math.clamp(s.option(FALL_POOL_DEPTH), 0, 24), 20, 1.15);
    }

    double surveyDropLimit(double proposed, boolean explicit) {
        return surveyDropLimit(proposed, explicit, false);
    }

    double surveyDropLimit(double proposed, boolean explicit, boolean v2OrLater) {
        if (v2OrLater) {
            return Math.min(maximumDrop, proposed);
        }
        return Math.min(explicit ? maximumDrop : 12, proposed);
    }

    /** Unified half-width cap (blocks) shared by RiverProfile and RiverNetwork so proposed falls are not silently dropped. */
    double maxAllowedHalfWidthBlocks(boolean explicit) {
        if (explicit) {
            return Math.clamp(Math.max(24.0, this.width * 1.5), 24.0, 48.0);
        }
        return 48.0;
    }

    WaterfallSettings withWorldOption(WorldOption option, double value) {
        return switch (option) {
            case FALL_CHANCE -> new WaterfallSettings(enabled, Math.clamp(value, 0, 1), minimumDrop, maximumDrop, width, poolDepth, poolRadius, pressure);
            case FALL_MIN_DROP -> new WaterfallSettings(enabled, chance, Math.clamp(value, 2, 256), maximumDrop, width, poolDepth, poolRadius, pressure);
            case FALL_MAX_DROP -> new WaterfallSettings(enabled, chance, minimumDrop, Math.clamp(value, 0, 256), width, poolDepth, poolRadius, pressure);
            case FALL_SLOT_WIDTH -> new WaterfallSettings(enabled, chance, minimumDrop, maximumDrop, Math.clamp(value, 3, 56), poolDepth, poolRadius, pressure);
            case FALL_POOL_DEPTH -> new WaterfallSettings(enabled, chance, minimumDrop, maximumDrop, width, Math.clamp(value, 0, 24), poolRadius, pressure);
            default -> this;
        };
    }

    public enum Control {
        POOL_RADIUS(2, 64),
        PRESSURE(0, 4);

        private final double min;
        private final double max;

        Control(double min, double max) {
            this.min = min;
            this.max = max;
        }

        public boolean accepts(double value) {
            return Double.isFinite(value) && value >= min && value <= max;
        }

        public double read(WaterfallSettings w) {
            return switch (this) {
                case POOL_RADIUS -> w.poolRadius();
                case PRESSURE -> w.pressure();
            };
        }

        public WaterfallSettings write(WaterfallSettings w, double value) {
            return new WaterfallSettings(w.enabled(), w.chance(), w.minimumDrop(), w.maximumDrop(), w.width(),
                w.poolDepth(), this == POOL_RADIUS ? value : w.poolRadius(), this == PRESSURE ? value : w.pressure());
        }
    }
}
