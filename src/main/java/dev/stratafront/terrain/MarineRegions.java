package dev.stratafront.terrain;

import java.util.List;

final class MarineRegions {
    private static final ThreadLocal<MarineRegions.Province> LOCAL = new ThreadLocal<>();

    private MarineRegions() {
    }

    static int atollSector(TerrainEngine terrain, long seed, int x, int z, double inland, int depth) {
        TerrainSettings settings = terrain.settings();
        double scale = settings.effectiveScale();
        double sx = x / scale + 6500.0;
        double sz = z / scale + 10400.0;
        if (inland < -0.14 && settings.option(WorldOption.OCEAN_RELIEF) > 0.05) {
            OceanAtolls.Reef r = OceanAtolls.reef(seed, (int)Math.floor(sx / 2560.0), (int)Math.floor(sz / 2560.0));
            if (r != null) {
                double dx = sx - r.x();
                double dz = sz - r.z();
                if (dx * dx + dz * dz < 57600.0) {
                    double distance = Math.hypot(dx, dz) / r.radius() + 0.13 * TerrainNoise.simplex(seed + 1434L, sx, sz, 83.0);
                    if (distance < 1.46) {
                        return sector(seed, sx, sz, distance, depth);
                    }
                }
            }
        }

        if (settings.islandProfile() != 10) {
            return 0;
        }

        int cellX = (int)Math.floor(sx / 15360.0);
        int cellZ = (int)Math.floor(sz / 15360.0);
        int rx = Math.floorDiv(cellX, 2);
        int rz = Math.floorDiv(cellZ, 2);
        double coast = Math.clamp(settings.option(WorldOption.COAST_ROUGHNESS), 0.0, 2.5);
        double warp = Math.min(settings.natural().boundaryWarp(), 4.0);
        double coverage = Math.clamp(settings.option(WorldOption.PROFILE_LAND_COVERAGE), 0.65, 1.35);
        double spacing = Math.clamp(settings.option(WorldOption.LAND_SPACING), 0.75, 1.25);
        long coastBits = Double.doubleToLongBits(coast);
        long warpBits = Double.doubleToLongBits(warp);
        long covBits = Double.doubleToLongBits(coverage);
        long spBits = Double.doubleToLongBits(spacing);
        MarineRegions.Province p = LOCAL.get();
        if (p == null || p.seed != seed || p.x != rx || p.z != rz || p.coast != coastBits || p.warp != warpBits
            || p.coverage != covBits || p.spacing != spBits) {
            IslandProfiles g = new IslandProfiles(seed, 10, rx * 2, rz * 2, coast, warp, coverage, spacing);
            p = new MarineRegions.Province(seed, rx, rz, coastBits, warpBits, covBits, spBits, List.copyOf(g.lagoons()));
            LOCAL.set(p);
        }

        double best = 1.38;

        for (IslandProfiles.Lagoon lag : p.lagoons) {
            double q = Math.hypot(sx - lag.x(), sz - lag.z()) / lag.radius();
            best = Math.min(best, q);
        }

        return best >= 1.38 ? 0 : sector(seed, sx, sz, best, depth);
    }

    private static int sector(long seed, double x, double z, double distance, int depth) {
        if (distance < 0.72) {
            return 1;
        } else if (!(distance < 1.19)) {
            return 4;
        } else {
            return depth < 6 || depth <= 10 && !(TerrainNoise.simplex(seed + 9007L, x, z, 37.0) > 0.24) ? 2 : 3;
        }
    }

    private record Province(long seed, int x, int z, long coast, long warp, long coverage, long spacing, List<IslandProfiles.Lagoon> lagoons) {
    }
}
