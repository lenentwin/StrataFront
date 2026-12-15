package dev.stratafront.eb.core;

import java.util.Objects;

/**
 * Fully disclosed, versioned configuration profile for EB-S1 (StrataFront: WGO — Experimental Beta),
 * validated before reading any world state per Contracts §6 and Architecture §2.3, §6.1.
 */
public final class EbProfile {
    public static final String MODEL_REVISION = "EB-S1.0";
    public static final String NUMERICAL_ABI = "JAVA25-BINARY64-STRICTMATH-1";
    public static final String PROJECTION_REVISION_STRICT = "EB-P1-STRICT-B0";
    public static final String PROJECTION_REVISION_CARTOGRAPHIC = "EB-P1-CARTOGRAPHIC-B0";

    public enum HydrologyMode {
        /** Canonical EB-S1 isolated macro-owner components (virtual saddle outlet on landlocked domains). */
        B0,
        /** Optional depth<=2 acyclic dry saddle port extension (hydrology/ALGORITHM.md §6). */
        P2
    }

    public enum ProjectionMode {
        /** First-acceptance strict voxel discretization (16 m/block; unresolved networks become DIAGNOSTIC_ONLY). */
        STRICT_B0,
        /** Cartographic playable voxel adapter (>=1-block water representation with explicit ProjectionLoss tracking). */
        CARTOGRAPHIC_B0
    }

    private final HydrologyMode hydrologyMode;
    private final ProjectionMode projectionMode;
    private final boolean tectonicResidualEnabled;

    // Tectonics T1
    private final double plateLatticeMeters;       // L = 524288 m
    private final double deformationHalfWidthM;    // W = 65536 m (must be <= 98304 m)
    private final double tectonicEpisodeYears;     // tau = 800000 yr
    private final double spreadingCutoffMeters;    // R = 786432 m

    // Geomorphology M1
    private final double hillslopeDiffusivity;     // K = 0.0032 m^2/yr
    private final double criticalSlope;            // Sc = 1.25 m/m
    private final double slopeRegThreshold;        // c = 0.85
    private final double baseWeatheringRate;       // P0 = 0.00006 m/yr
    private final double weatheringDecayDepthM;    // h* = 0.45 m
    private final double exposureResetMeters;      // d_reset = 0.02 m
    private final double regolithPorosity;         // phi = 0.35

    // Oceanography O1 & Climate C1
    private final double mixedLayerDepthM;         // h_m = 30 m
    private final double lapseRateKPerM;           // Gamma = 0.006 K/m
    private final double vaporScaleHeightM;        // H_v = 2000 m
    private final double advectionSpeedMps;        // U_eff = 0.5 m/s
    private final int advectionSteps;              // N = 16

    // Glaciology G1
    private final double meltThresholdC;           // T0 = -1.0 C
    private final double snowMeltFactor;           // k_s = 3.0 mm/(K*day)
    private final double iceMeltFactor;            // k_i = 8.0 mm/(K*day)
    private final int iceSpinupYears;              // 20
    private final int iceSiaSteps;                 // 4

    // Karst K1 & Soils S1
    private final double karstMaxBypass;           // pMax = 0.45
    private final double karstCoverScaleM;         // hK = 5.0 m
    private final double slowReservoirDays;        // tau_slow = 90 d
    private final double fastReservoirDays;        // tau_fast = 5 d
    private final double maxRootDepthM;            // Z_max = 1.0 m
    private final double typicalIntensityMmPerHr;  // i* = 8.0 mm/hr

    // Hydrology B0/P2
    private final double lakeEvapFactor;           // kL = 1.0
    private final double channelMinAreaM2;         // 2.0e6 m^2
    private final double channelMinQformM3s;       // 0.10 m^3/s
    private final double qFormMultiplier;          // gamma = 4.0
    private final double manningN;                 // n = 0.035

    // Cached canonical record and SHA-256 digest
    private final EbCanonicalRecord canonicalRecord;
    private final String rulesDigestHex;

    private EbProfile(
            HydrologyMode hydrologyMode,
            ProjectionMode projectionMode,
            boolean tectonicResidualEnabled,
            double plateLatticeMeters,
            double deformationHalfWidthM,
            double tectonicEpisodeYears,
            double spreadingCutoffMeters,
            double hillslopeDiffusivity,
            double criticalSlope,
            double slopeRegThreshold,
            double baseWeatheringRate,
            double weatheringDecayDepthM,
            double exposureResetMeters,
            double regolithPorosity,
            double mixedLayerDepthM,
            double lapseRateKPerM,
            double vaporScaleHeightM,
            double advectionSpeedMps,
            int advectionSteps,
            double meltThresholdC,
            double snowMeltFactor,
            double iceMeltFactor,
            int iceSpinupYears,
            int iceSiaSteps,
            double karstMaxBypass,
            double karstCoverScaleM,
            double slowReservoirDays,
            double fastReservoirDays,
            double maxRootDepthM,
            double typicalIntensityMmPerHr,
            double lakeEvapFactor,
            double channelMinAreaM2,
            double channelMinQformM3s,
            double qFormMultiplier,
            double manningN
    ) {
        this.hydrologyMode = Objects.requireNonNull(hydrologyMode, "hydrologyMode");
        this.projectionMode = Objects.requireNonNull(projectionMode, "projectionMode");
        this.tectonicResidualEnabled = tectonicResidualEnabled;
        this.plateLatticeMeters = plateLatticeMeters;
        this.deformationHalfWidthM = deformationHalfWidthM;
        this.tectonicEpisodeYears = tectonicEpisodeYears;
        this.spreadingCutoffMeters = spreadingCutoffMeters;
        this.hillslopeDiffusivity = hillslopeDiffusivity;
        this.criticalSlope = criticalSlope;
        this.slopeRegThreshold = slopeRegThreshold;
        this.baseWeatheringRate = baseWeatheringRate;
        this.weatheringDecayDepthM = weatheringDecayDepthM;
        this.exposureResetMeters = exposureResetMeters;
        this.regolithPorosity = regolithPorosity;
        this.mixedLayerDepthM = mixedLayerDepthM;
        this.lapseRateKPerM = lapseRateKPerM;
        this.vaporScaleHeightM = vaporScaleHeightM;
        this.advectionSpeedMps = advectionSpeedMps;
        this.advectionSteps = advectionSteps;
        this.meltThresholdC = meltThresholdC;
        this.snowMeltFactor = snowMeltFactor;
        this.iceMeltFactor = iceMeltFactor;
        this.iceSpinupYears = iceSpinupYears;
        this.iceSiaSteps = iceSiaSteps;
        this.karstMaxBypass = karstMaxBypass;
        this.karstCoverScaleM = karstCoverScaleM;
        this.slowReservoirDays = slowReservoirDays;
        this.fastReservoirDays = fastReservoirDays;
        this.maxRootDepthM = maxRootDepthM;
        this.typicalIntensityMmPerHr = typicalIntensityMmPerHr;
        this.lakeEvapFactor = lakeEvapFactor;
        this.channelMinAreaM2 = channelMinAreaM2;
        this.channelMinQformM3s = channelMinQformM3s;
        this.qFormMultiplier = qFormMultiplier;
        this.manningN = manningN;

        validatePhysicalParameters();
        this.canonicalRecord = buildPhysicalCanonicalRecord();
        this.rulesDigestHex = this.canonicalRecord.sha256Hex();
    }

    /** Nominal EB-S1 scientific profile (B0 hydrology, STRICT_B0 voxel projection). */
    public static EbProfile strictB0() {
        return nominal(HydrologyMode.B0, ProjectionMode.STRICT_B0, true);
    }

    /** Default playable Minecraft world-preset profile (identical EB-S1 physics + CARTOGRAPHIC_B0 voxel adapter). */
    public static EbProfile playableDefault() {
        return nominal(HydrologyMode.B0, ProjectionMode.CARTOGRAPHIC_B0, true);
    }

    public static EbProfile nominal(HydrologyMode hydrologyMode, ProjectionMode projectionMode, boolean residualEnabled) {
        return new EbProfile(
            hydrologyMode,
            projectionMode,
            residualEnabled,
            524_288.0,
            65_536.0,
            800_000.0,
            786_432.0,
            0.0032,
            1.25,
            0.85,
            0.00006,
            0.45,
            0.02,
            0.35,
            30.0,
            0.006,
            2000.0,
            0.5,
            16,
            -1.0,
            3.0,
            8.0,
            20,
            4,
            0.45,
            5.0,
            90.0,
            5.0,
            1.0,
            8.0,
            1.0,
            2_000_000.0,
            0.10,
            4.0,
            0.035
        );
    }

    public EbProfile withHydrologyMode(HydrologyMode mode) {
        return nominal(mode, this.projectionMode, this.tectonicResidualEnabled);
    }

    public EbProfile withProjectionMode(ProjectionMode mode) {
        return nominal(this.hydrologyMode, mode, this.tectonicResidualEnabled);
    }

    public EbProfile withTectonicResidualEnabled(boolean enabled) {
        return nominal(this.hydrologyMode, this.projectionMode, enabled);
    }

    public EbProfile withDeformationHalfWidthM(double widthM) {
        return new EbProfile(
            hydrologyMode, projectionMode, tectonicResidualEnabled,
            plateLatticeMeters, widthM, tectonicEpisodeYears, spreadingCutoffMeters,
            hillslopeDiffusivity, criticalSlope, slopeRegThreshold, baseWeatheringRate,
            weatheringDecayDepthM, exposureResetMeters, regolithPorosity,
            mixedLayerDepthM, lapseRateKPerM, vaporScaleHeightM, advectionSpeedMps, advectionSteps,
            meltThresholdC, snowMeltFactor, iceMeltFactor, iceSpinupYears, iceSiaSteps,
            karstMaxBypass, karstCoverScaleM, slowReservoirDays, fastReservoirDays,
            maxRootDepthM, typicalIntensityMmPerHr,
            lakeEvapFactor, channelMinAreaM2, channelMinQformM3s, qFormMultiplier, manningN
        );
    }

    private void validatePhysicalParameters() {
        // Tectonics search bound proof (tectonics/ALGORITHM.md §1): W <= 98304 m for L = 524288 m
        if (plateLatticeMeters < 524_288.0) {
            throw new IllegalArgumentException("EB-S1 plateLatticeMeters L cannot be decreased below 524288 m: " + plateLatticeMeters);
        }
        if (deformationHalfWidthM <= 0.0 || deformationHalfWidthM > 98_304.0) {
            throw new IllegalArgumentException("EB-S1 deformationHalfWidthM W exceeds proven ±2 search limit 98304 m: " + deformationHalfWidthM);
        }
        // Geomorphology M1 stability & explicit step checks (geomorphology/SPECIFICATION.md §2, §4)
        if (regolithPorosity <= 0.0 || regolithPorosity >= 0.64) {
            // S1.3 requires max g0 (0.35) < 1 - phi => phi < 0.65
            throw new IllegalArgumentException("EB-S1 regolithPorosity invalid for S1.3 coarse fragment bound: " + regolithPorosity);
        }
        double maxPmax = baseWeatheringRate * 1.4 * 1.5; // SHALE a_weather=1.4, max(1 + 0.5*f)=1.5
        double etaW = (250.0 * maxPmax) / ((1.0 - regolithPorosity) * weatheringDecayDepthM);
        if (etaW > 0.25) {
            throw new IllegalArgumentException("EB-S1 weathering explicit step ratio eta_w > 0.25: " + etaW);
        }
        if (slopeRegThreshold <= 0.0 || slopeRegThreshold >= 1.0 || criticalSlope <= 0.0) {
            throw new IllegalArgumentException("EB-S1 invalid slope regularization parameters");
        }
        double c2 = slopeRegThreshold * slopeRegThreshold;
        double oneMinusC2 = 1.0 - c2;
        double bBound = (1.0 + c2) / (oneMinusC2 * oneMinusC2);
        double cflSlope = (4.0 * hillslopeDiffusivity * 250.0 * bBound) / (EbCoords.HYDRO_DELTA_M * EbCoords.HYDRO_DELTA_M);
        if (cflSlope > 1.0) {
            throw new IllegalArgumentException("EB-S1 hillslope explicit stability bound 4*K*dt*B/Delta^2 > 1: " + cflSlope);
        }
        // Fine halo budget check (Contracts §5): max(OceanFine=16, Slopes 4*2 + Ice 4 = 12) <= 32 reserve
        int requiredFineHalo = Math.max(16, 8 + iceSiaSteps);
        if (requiredFineHalo > 32) {
            throw new IllegalArgumentException("EB-S1 fine halo exceeds 32-cell reserve: " + requiredFineHalo);
        }
        // Coarse halo check: advectionSteps + 2 air exchange + 4 OceanCoarse + 1 interp <= 25
        int requiredCoarseHalo = advectionSteps + 2 + 4 + 1;
        if (requiredCoarseHalo > 25) {
            throw new IllegalArgumentException("EB-S1 coarse halo exceeds 25-cell reserve: " + requiredCoarseHalo);
        }
        if (advectionSpeedMps <= 0.0 || advectionSteps <= 0 || manningN <= 0.0 || qFormMultiplier <= 0.0) {
            throw new IllegalArgumentException("EB-S1 non-positive transport/hydraulics parameter");
        }
    }

    /** Validates vertical dimension projection bounds per Architecture §6.1: Ymin + r- < S < Ymax - r+. */
    public static void validateProjectionBounds(int yMin, int yMaxExclusive, int seaPlane) {
        int rMinus = 8;
        int rPlus = 32;
        if (yMin + rMinus >= seaPlane || seaPlane >= yMaxExclusive - rPlus) {
            throw new IllegalArgumentException(
                "Invalid EB-S1 vertical bounds [Ymin=" + yMin + ", Ymax=" + yMaxExclusive + ", S=" + seaPlane
                    + "]: requires Ymin+8 < S < Ymax-32");
        }
    }

    /**
     * Canonical record of the physical ruleset ONLY (projectionMode is deliberately excluded from physical
     * rulesDigest per Architecture §4.2 & Validation §6.2.5 so changing voxel projection never invalidates
     * or alters physical field identity).
     */
    private EbCanonicalRecord buildPhysicalCanonicalRecord() {
        return EbCanonicalRecord.builder()
            .putString("model_revision", MODEL_REVISION)
            .putString("numerical_abi", NUMERICAL_ABI)
            .putString("hydrology_mode", hydrologyMode.name())
            .putBool("tectonic_residual_enabled", tectonicResidualEnabled)
            .putInt64("calendar_days", EbCoords.YEAR_DAYS)
            .putFloat64("block_meters", EbCoords.BLOCK_METERS)
            .putFloat64("hydro_delta_m", EbCoords.HYDRO_DELTA_M)
            .putFloat64("coarse_delta_m", EbCoords.COARSE_DELTA_M)
            .putFloat64("plate_lattice_m", plateLatticeMeters)
            .putFloat64("deformation_half_width_m", deformationHalfWidthM)
            .putFloat64("tectonic_episode_yr", tectonicEpisodeYears)
            .putFloat64("spreading_cutoff_m", spreadingCutoffMeters)
            .putFloat64("hillslope_diffusivity_m2_yr", hillslopeDiffusivity)
            .putFloat64("critical_slope", criticalSlope)
            .putFloat64("slope_reg_threshold", slopeRegThreshold)
            .putFloat64("base_weathering_m_yr", baseWeatheringRate)
            .putFloat64("weathering_decay_m", weatheringDecayDepthM)
            .putFloat64("exposure_reset_m", exposureResetMeters)
            .putFloat64("regolith_porosity", regolithPorosity)
            .putFloat64("mixed_layer_depth_m", mixedLayerDepthM)
            .putFloat64("lapse_rate_k_per_m", lapseRateKPerM)
            .putFloat64("vapor_scale_height_m", vaporScaleHeightM)
            .putFloat64("advection_speed_mps", advectionSpeedMps)
            .putInt64("advection_steps", advectionSteps)
            .putFloat64("melt_threshold_c", meltThresholdC)
            .putFloat64("snow_melt_factor", snowMeltFactor)
            .putFloat64("ice_melt_factor", iceMeltFactor)
            .putInt64("ice_spinup_yr", iceSpinupYears)
            .putInt64("ice_sia_steps", iceSiaSteps)
            .putFloat64("karst_max_bypass", karstMaxBypass)
            .putFloat64("karst_cover_scale_m", karstCoverScaleM)
            .putFloat64("slow_reservoir_days", slowReservoirDays)
            .putFloat64("fast_reservoir_days", fastReservoirDays)
            .putFloat64("max_root_depth_m", maxRootDepthM)
            .putFloat64("typical_intensity_mm_hr", typicalIntensityMmPerHr)
            .putFloat64("lake_evap_factor", lakeEvapFactor)
            .putFloat64("channel_min_area_m2", channelMinAreaM2)
            .putFloat64("channel_min_qform_m3s", channelMinQformM3s)
            .putFloat64("qform_multiplier", qFormMultiplier)
            .putFloat64("manning_n", manningN)
            .build();
    }

    public HydrologyMode hydrologyMode() { return hydrologyMode; }
    public ProjectionMode projectionMode() { return projectionMode; }
    public String projectionRevision() {
        return projectionMode == ProjectionMode.STRICT_B0
            ? PROJECTION_REVISION_STRICT
            : PROJECTION_REVISION_CARTOGRAPHIC;
    }
    public boolean tectonicResidualEnabled() { return tectonicResidualEnabled; }
    public double plateLatticeMeters() { return plateLatticeMeters; }
    public double deformationHalfWidthM() { return deformationHalfWidthM; }
    public double tectonicEpisodeYears() { return tectonicEpisodeYears; }
    public double spreadingCutoffMeters() { return spreadingCutoffMeters; }
    public double hillslopeDiffusivity() { return hillslopeDiffusivity; }
    public double criticalSlope() { return criticalSlope; }
    public double slopeRegThreshold() { return slopeRegThreshold; }
    public double baseWeatheringRate() { return baseWeatheringRate; }
    public double weatheringDecayDepthM() { return weatheringDecayDepthM; }
    public double exposureResetMeters() { return exposureResetMeters; }
    public double regolithPorosity() { return regolithPorosity; }
    public double mixedLayerDepthM() { return mixedLayerDepthM; }
    public double lapseRateKPerM() { return lapseRateKPerM; }
    public double vaporScaleHeightM() { return vaporScaleHeightM; }
    public double advectionSpeedMps() { return advectionSpeedMps; }
    public int advectionSteps() { return advectionSteps; }
    public double meltThresholdC() { return meltThresholdC; }
    public double snowMeltFactor() { return snowMeltFactor; }
    public double iceMeltFactor() { return iceMeltFactor; }
    public int iceSpinupYears() { return iceSpinupYears; }
    public int iceSiaSteps() { return iceSiaSteps; }
    public double karstMaxBypass() { return karstMaxBypass; }
    public double karstCoverScaleM() { return karstCoverScaleM; }
    public double slowReservoirDays() { return slowReservoirDays; }
    public double fastReservoirDays() { return fastReservoirDays; }
    public double maxRootDepthM() { return maxRootDepthM; }
    public double typicalIntensityMmPerHr() { return typicalIntensityMmPerHr; }
    public double lakeEvapFactor() { return lakeEvapFactor; }
    public double channelMinAreaM2() { return channelMinAreaM2; }
    public double channelMinQformM3s() { return channelMinQformM3s; }
    public double qFormMultiplier() { return qFormMultiplier; }
    public double manningN() { return manningN; }

    public EbCanonicalRecord physicalCanonicalRecord() { return canonicalRecord; }
    public String rulesDigestHex() { return rulesDigestHex; }
}
