package dev.stratafront.world.eb;

import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dev.stratafront.eb.core.EbProfile;
import dev.stratafront.eb.core.EbProfile.HydrologyMode;
import dev.stratafront.eb.core.EbProfile.ProjectionMode;
import java.util.Locale;

/**
 * Mojang Codec wrapper for persisting an immutable {@link EbProfile} inside Minecraft's
 * {@code world_gen_settings.dat} and datapack {@code world_preset} JSON without coupling
 * {@code dev.stratafront.eb.*} to Minecraft/DFU classes.
 */
public record EbCodecSettings(
        String modelRevision,
        HydrologyMode hydrologyMode,
        ProjectionMode projectionMode,
        boolean tectonicResidual
) {
    private static final Codec<HydrologyMode> HYDRO_MODE_CODEC = Codec.STRING.comapFlatMap(
        raw -> {
            try {
                return DataResult.success(HydrologyMode.valueOf(raw.trim().toUpperCase(Locale.ROOT)));
            } catch (IllegalArgumentException ex) {
                return DataResult.error(() -> "Unknown EB-S1 hydrology_mode: " + raw);
            }
        },
        HydrologyMode::name
    );

    private static final Codec<ProjectionMode> PROJ_MODE_CODEC = Codec.STRING.comapFlatMap(
        raw -> {
            try {
                return DataResult.success(ProjectionMode.valueOf(raw.trim().toUpperCase(Locale.ROOT)));
            } catch (IllegalArgumentException ex) {
                return DataResult.error(() -> "Unknown EB-S1 projection_mode: " + raw);
            }
        },
        ProjectionMode::name
    );

    public static final Codec<EbCodecSettings> CODEC = RecordCodecBuilder.<EbCodecSettings>create(instance -> instance.group(
        Codec.STRING.optionalFieldOf("model_revision", EbProfile.MODEL_REVISION).forGetter(EbCodecSettings::modelRevision),
        HYDRO_MODE_CODEC.optionalFieldOf("hydrology_mode", HydrologyMode.B0).forGetter(EbCodecSettings::hydrologyMode),
        PROJ_MODE_CODEC.optionalFieldOf("projection_mode", ProjectionMode.CARTOGRAPHIC_B0).forGetter(EbCodecSettings::projectionMode),
        Codec.BOOL.optionalFieldOf("tectonic_residual", true).forGetter(EbCodecSettings::tectonicResidual)
    ).apply(instance, EbCodecSettings::new)).comapFlatMap(
        settings -> {
            if (!EbProfile.MODEL_REVISION.equals(settings.modelRevision())) {
                return DataResult.error(() -> "Unsupported EB-S1 model_revision: " + settings.modelRevision()
                    + " (expected " + EbProfile.MODEL_REVISION + ")");
            }
            if (settings.hydrologyMode() != HydrologyMode.B0) {
                return DataResult.error(() -> "EB-S1.0 live worldgen budget requires hydrology_mode=B0 "
                    + "(P2 7-hop multi-domain DAG exceeds the 384 MiB / 2-envelope B0 budget per ARCHITECTURE.md §3.3 & hydrology/ALGORITHM.md §6.4)");
            }
            try {
                settings.toProfile();
                return DataResult.success(settings);
            } catch (RuntimeException ex) {
                return DataResult.error(ex::getMessage);
            }
        },
        settings -> settings
    );

    public static EbCodecSettings playableDefault() {
        return new EbCodecSettings(
            EbProfile.MODEL_REVISION,
            HydrologyMode.B0,
            ProjectionMode.CARTOGRAPHIC_B0,
            true
        );
    }

    public static EbCodecSettings strictScientific() {
        return new EbCodecSettings(
            EbProfile.MODEL_REVISION,
            HydrologyMode.B0,
            ProjectionMode.STRICT_B0,
            true
        );
    }

    public EbProfile toProfile() {
        return EbProfile.nominal(hydrologyMode, projectionMode, tectonicResidual);
    }

    public EbCodecSettings withHydrologyMode(HydrologyMode next) {
        return new EbCodecSettings(modelRevision, next, projectionMode, tectonicResidual);
    }

    public EbCodecSettings withProjectionMode(ProjectionMode next) {
        return new EbCodecSettings(modelRevision, hydrologyMode, next, tectonicResidual);
    }

    public EbCodecSettings withTectonicResidual(boolean next) {
        return new EbCodecSettings(modelRevision, hydrologyMode, projectionMode, next);
    }
}
