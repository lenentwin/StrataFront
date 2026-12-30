package dev.stratafront.terrain;

import static dev.stratafront.terrain.TerrainNoise.*;

/** Stable climate provinces sampled once per column, with zones selected by relative depth. */
public record CaveZones(TerrainEngine.Column surface, WorldBounds bounds, CaveZoneSettings settings,
                        double patch, double geothermal, double activity, double flora, double wetness) {
    public CaveZones(TerrainEngine.Column surface, WorldBounds bounds, CaveZoneSettings settings,
                     double patch, double geothermal, double activity, double flora) {
        this(surface, bounds, settings, patch, geothermal, activity, flora, WorldOption.CAVE_WETNESS.defaultValue());
    }

    public static CaveZones sample(long seed, int x, int z, TerrainEngine.Column surface,
                                   WorldBounds bounds, CaveZoneSettings settings) {
        return sample(seed, x, z, surface, bounds, settings, WorldOption.CAVE_WETNESS.defaultValue());
    }

    public static CaveZones sample(long seed, int x, int z, TerrainEngine.Column surface,
                                   WorldBounds bounds, CaveZoneSettings settings, double wetnessScale) {
        double wetness = Double.isFinite(wetnessScale) ? clamp(wetnessScale, 0.0, 4.0) : WorldOption.CAVE_WETNESS.defaultValue();
        return new CaveZones(surface, bounds, settings,
            clamp(0.5 + 0.5 * simplex(seed + 5003, x, z, 260), 0, 1),
            0.76 * noise(seed + 5011, x, z, 310) + 0.24 * surface.fold(),
            0.65 * noise(seed + 5013, x, z, 248) + 0.35 * surface.mineral(),
            noise(seed + 5039, x, z, 12),
            wetness);
    }

    public double effectiveWetWeight() {
        double base = settings.weights().wet();
        return wetness == 1.0 ? base : clamp(base * wetness, 0.0, 1.0);
    }

    public double effectiveDryWeight() {
        double base = settings.weights().dry();
        return wetness > 1.0 ? base / wetness : base;
    }

    public Zone at(int y, boolean megacavern) {
        if (megacavern) return Zone.MEGA;
        double depth = (surface.height() - (double) y) / (surface.height() - (double) bounds.minY());
        var weights = settings.weights();
        if (patch < weights.glacial() && surface.height() - bounds.seaLevel() >= settings.alpineRelief()) {
            boolean highAlpine = y >= bounds.seaLevel() + 260 && surface.temperature() <= settings.coldThreshold() + 0.25;
            boolean normalAlpine = depth < 0.82 && surface.temperature() <= settings.coldThreshold();
            if (highAlpine || normalAlpine) return Zone.GLACIAL;
        }
        if (patch < weights.geothermal() && depth > 0.29 && geothermal >= settings.geothermalThreshold()) return Zone.THERMAL;
        double humidity = surface.humidity() + 0.40 * surface.riverInfluence() + 0.12 * flora;
        if (wetness == 1.0) {
            if (patch < weights.wet() && (humidity >= settings.wetThreshold() || surface.underground().present())) return Zone.WET;
            if (patch < weights.dry() && humidity < settings.dryThreshold()) return Zone.DRY;
        } else {
            double shift = wetness < 1.0 ? (wetness - 1.0) * 0.55 : Math.min(1.1, (wetness - 1.0) * 0.45);
            double adjHumidity = humidity + shift;
            double wetWeight = effectiveWetWeight();
            double dryWeight = effectiveDryWeight();
            if (wetWeight > 0.0 && patch < wetWeight
                && (adjHumidity >= settings.wetThreshold() || (wetness > 0.0 && surface.underground().present()))) {
                return Zone.WET;
            }
            if (patch < dryWeight && adjHumidity < settings.dryThreshold()) return Zone.DRY;
        }
        if (patch < weights.rich() && depth >= settings.richDepth() && activity > -0.10) return Zone.RICH;
        return Zone.NEUTRAL;
    }

    public Zone coupledAt(SurfaceCaveStyle style, int y, boolean mega) {
        Zone base = at(y, mega);
        if (wetness == 1.0) {
            return coupledZone(base, style, y, mega);
        }
        if (mega || base == Zone.THERMAL || base == Zone.RICH) return base;
        if (style == SurfaceCaveStyle.GLACIAL && y >= 8) return Zone.GLACIAL;
        if (style == SurfaceCaveStyle.LUSH && y >= -8 && base != Zone.GLACIAL) {
            if (wetness <= 0.01) return base;
            if (wetness < 1.0) {
                return patch < wetness ? Zone.WET : base;
            }
            return Zone.WET;
        }
        if (style == SurfaceCaveStyle.SANDY && y >= 4) {
            if (wetness > 1.0 && base == Zone.WET) return Zone.WET;
            return Zone.DRY;
        }
        return base;
    }

    public enum Zone { NEUTRAL, WET, DRY, RICH, GLACIAL, THERMAL, MEGA }

    /** Pure-Java surface-to-cave climate coupling (no Pale Caves — Pale Garden is excluded). */
    public enum SurfaceCaveStyle { NONE, SANDY, LUSH, GLACIAL }

    public static SurfaceCaveStyle surfaceCaveStyle(BiomeKind biome) {
        return switch (biome) {
            case DESERT, SALT_DESERT, BADLANDS, WOODED_BADLANDS, BRYCE_HOODOOS -> SurfaceCaveStyle.SANDY;
            case FOREST, BIRCH_FOREST, DARK_FOREST, FLOWER_FOREST, JUNGLE, BAMBOO_JUNGLE,
                 TSINGY_SPIRES, SWAMP, MANGROVE_SWAMP, YOSEMITE_VALLEY, DESERT_OASIS -> SurfaceCaveStyle.LUSH;
            case SNOWY_PLAINS, SNOWY_TAIGA, FROZEN_PEAKS, FROZEN_OCEAN, FROZEN_RIVER -> SurfaceCaveStyle.GLACIAL;
            default -> SurfaceCaveStyle.NONE;
        };
    }

    public static Zone coupledZone(Zone base, SurfaceCaveStyle style, int y, boolean mega) {
        if (mega || base == Zone.THERMAL || base == Zone.RICH) return base;
        if (style == SurfaceCaveStyle.GLACIAL && y >= 8) return Zone.GLACIAL;
        if (style == SurfaceCaveStyle.LUSH && y >= -8 && base != Zone.GLACIAL) return Zone.WET;
        if (style == SurfaceCaveStyle.SANDY && y >= 4) return Zone.DRY;
        return base;
    }
}
