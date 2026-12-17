package dev.stratafront.terrain;

import java.util.Objects;
import java.util.Optional;
import java.util.function.BooleanSupplier;

public final class OceanAtolls {
    static final int CELL = 2560;
    private static final int SEA = 63;
    private static final long SAFE_HORIZONTAL_LIMIT = 8000000L;

    private OceanAtolls() {
    }

    static OceanAtolls.Reef reef(long seed, int gx, int gz) {
        long h = TerrainNoise.hash(seed + 1433L, gx, gz);
        if (TerrainNoise.unit(h) >= 0.32) {
            return null;
        }

        double x = (gx + 0.5) * 2560.0 + 220.0 * TerrainNoise.signed(TerrainNoise.mix(h + 1L));
        double z = (gz + 0.5) * 2560.0 + 220.0 * TerrainNoise.signed(TerrainNoise.mix(h + 2L));
        return new OceanAtolls.Reef(x, z, 66.0 + 44.0 * TerrainNoise.unit(TerrainNoise.mix(h + 3L)));
    }

    static double shape(long seed, double x, double z, double floor, double inland, double relief) {
        if (inland >= -0.12) {
            return floor;
        }

        OceanAtolls.Reef r = reef(seed, (int)Math.floor(x / 2560.0), (int)Math.floor(z / 2560.0));
        if (r == null) {
            return floor;
        }

        double dx = x - r.x;
        double dz = z - r.z;
        if (dx * dx + dz * dz > 57600.0) {
            return floor;
        }

        double distance = Math.hypot(dx, dz) / r.radius + 0.13 * TerrainNoise.simplex(seed + 1434L, x, z, 83.0);
        double rim = 1.0 - TerrainNoise.smoother(0.06, 0.45, Math.abs(distance - 1.0));
        double foundation = 1.0 - TerrainNoise.smoother(1.13, 1.94, distance);
        double lagoon = 44.0 + 3.0 * TerrainNoise.simplex(seed + 1435L, x, z, 61.0);
        double crest = 61.3 + 3.6 * TerrainNoise.simplex(seed + 1436L, x, z, 54.0);
        double strength = TerrainNoise.smoother(0.12, 0.22, -inland) * TerrainNoise.smoother(0.0, 1.0, relief);
        return TerrainNoise.lerp(floor, TerrainNoise.lerp(lagoon, crest, rim), foundation * strength);
    }

    public static boolean canGenerate(TerrainSettings s) {
        return s.islandProfile() == 10 || s.option(WorldOption.OCEAN_RELIEF) > 0.001 && (s.islandProfile() != 0 || s.landscape().landFill() < 0.999);
    }

    static Optional<OceanAtolls.Hit> locate(TerrainEngine terrain, long seed, int x, int z, int radius) {
        return locate(terrain, seed, x, z, radius, () -> false);
    }

    public static Optional<OceanAtolls.Hit> locate(TerrainEngine terrain, long seed, int x, int z, int radius, BooleanSupplier cancelled) {
        Objects.requireNonNull(cancelled, "cancelled");
        double scale = terrain.settings().effectiveScale();
        if (radius < 0 || !canGenerate(terrain.settings())) {
            return Optional.empty();
        }

        if (!boxIntersectsHorizontalLimit(x, z, radius)) {
            return Optional.empty();
        }

        int gx = (int)Math.floor((x / scale + 6500.0) / 2560.0);
        int gz = (int)Math.floor((z / scale + 10400.0) / 2560.0);
        int reach = terrain.settings().option(WorldOption.OCEAN_RELIEF) <= 0.001 ? -1 : (int)Math.ceil(radius / (scale * 2560.0));
        OceanAtolls.Hit best = null;
        double limit = (double)radius * radius;

        for (int ring = 0; ring <= reach && (ring - 1) * 2560 * scale <= Math.sqrt(limit); ring++) {
            for (int j = gz - ring; j <= gz + ring; j++) {
                int step = Math.abs(j - gz) == ring ? 1 : 2 * ring;

                for (int i = gx - ring; i <= gx + ring; i += step) {
                    if (cancelled.getAsBoolean()) {
                        return Optional.empty();
                    }

                    OceanAtolls.Reef r = reef(seed, i, j);
                    if (r != null) {
                        long cxLong = Math.round((r.x - 6500.0) * scale);
                        long czLong = Math.round((r.z - 10400.0) * scale);
                        if (withinHorizontalLimit(cxLong, czLong)) {
                            int cx = (int)cxLong;
                            int cz = (int)czLong;
                            double dx = (double)cx - x;
                            double dz = (double)cz - z;
                            double d2 = dx * dx + dz * dz;
                            if (!(d2 > limit) && !(terrain.inlandAt(cx, cz) > -0.2)) {
                                TerrainEngine.Column lagoon = terrain.sample(cx, cz);
                                if (lagoon.seaWater() && lagoon.height() <= 53
                                    && (!terrain.settings().oceanReworkEnabled() || lagoon.temperature() > 0.05)) {
                                    int shallow = 0;
                                    int highest = Integer.MIN_VALUE;

                                    for (int k = 0; k < 12; k++) {
                                        double a = k * Math.PI / 6.0;
                                        long pxLong = cx + Math.round(Math.cos(a) * r.radius * scale);
                                        long pzLong = cz + Math.round(Math.sin(a) * r.radius * scale);
                                        if (!withinHorizontalLimit(pxLong, pzLong)) {
                                            shallow = 0;
                                            break;
                                        }

                                        int px = (int)pxLong;
                                        int pz = (int)pzLong;
                                        TerrainEngine.Column rim = terrain.sample(px, pz);
                                        if (rim.height() >= 55 && rim.height() <= 66 && rim.height() >= lagoon.height() + 8 && !rim.river() && !rim.lake()) {
                                            highest = Math.max(highest, rim.height());
                                            shallow++;
                                        }
                                    }

                                    int requiredRim = terrain.settings().oceanReworkEnabled() ? 8 : 10;
                                    if (shallow >= requiredRim) {
                                        best = new OceanAtolls.Hit(cx, cz, lagoon.height(), highest);
                                        limit = d2;
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        return terrain.settings().islandProfile() == 10 ? regional(terrain, seed, x, z, scale, limit, best, cancelled) : Optional.ofNullable(best);
    }

    private static Optional<OceanAtolls.Hit> regional(
        TerrainEngine terrain, long seed, int x, int z, double scale, double limit, OceanAtolls.Hit best, BooleanSupplier cancelled
    ) {
        int side = 2;
        int span = side * 15360;
        int rx = (int)Math.floor((x / scale + 6500.0) / span);
        int rz = (int)Math.floor((z / scale + 10400.0) / span);
        TerrainSettings s = terrain.settings();
        double warp = Math.min(s.natural().boundaryWarp(), 4.0);
        double coast = TerrainNoise.clamp(s.option(WorldOption.COAST_ROUGHNESS), 0.0, 2.5);
        double coverage = TerrainNoise.clamp(s.option(WorldOption.PROFILE_LAND_COVERAGE), 0.65, 1.35);
        double spacing = TerrainNoise.clamp(s.option(WorldOption.LAND_SPACING), 0.75, 1.25);

        for (int ring = 0; (ring - 1.0) * span * scale <= Math.sqrt(limit); ring++) {
            for (int j = rz - ring; j <= rz + ring; j++) {
                int stride = Math.abs(j - rz) == ring ? 1 : 2 * ring;

                for (int i = rx - ring; i <= rx + ring; i += stride) {
                    if (cancelled.getAsBoolean()) {
                        return Optional.empty();
                    }

                    IslandProfiles province = new IslandProfiles(seed, 10, i * side, j * side, coast, warp, coverage, spacing);

                    for (IslandProfiles.Lagoon desc : province.lagoons()) {
                        long px = Math.round((desc.x() - 6500.0) * scale);
                        long pz = Math.round((desc.z() - 10400.0) * scale);
                        if (withinHorizontalLimit(px, pz)) {
                            double dx = (double)px - x;
                            double dz = (double)pz - z;
                            double d2 = dx * dx + dz * dz;
                            if (!(d2 > limit)) {
                                int cx = (int)px;
                                int cz = (int)pz;
                                TerrainEngine.Column center = terrain.sample(cx, cz);
                                if (center.seaWater() && center.height() <= 53) {
                                    int high = Integer.MIN_VALUE;
                                    int rim = 0;

                                    for (int ray = 0; ray < 16; ray++) {
                                        if (cancelled.getAsBoolean()) {
                                            return Optional.empty();
                                        }

                                        double a = ray * (Math.PI / 8);
                                        double ux = Math.cos(a);
                                        double uz = Math.sin(a);
                                        double score = 0.0;
                                        int bx = 0;
                                        int bz = 0;

                                        for (int k = 0; k <= 18; k++) {
                                            double reach = desc.radius() * (0.34 + 0.075 * k);
                                            double xx = desc.x() + ux * reach;
                                            double zz = desc.z() + uz * reach;
                                            double q = province.inland(xx, zz);
                                            if (!(q <= score)) {
                                                long wx = Math.round((xx - 6500.0) * scale);
                                                long wz = Math.round((zz - 10400.0) * scale);
                                                if (withinHorizontalLimit(wx, wz)) {
                                                    score = q;
                                                    bx = (int)wx;
                                                    bz = (int)wz;
                                                }
                                            }
                                        }

                                        if (!(score <= 0.0)) {
                                            TerrainEngine.Column edge = terrain.sample(bx, bz);
                                            if (edge.height() >= 61 && edge.height() >= center.height() + 8 && !edge.river() && !edge.lake()) {
                                                rim++;
                                                high = Math.max(high, edge.height());
                                            }
                                        }
                                    }

                                    if (rim >= 10) {
                                        best = new OceanAtolls.Hit(cx, cz, center.height(), high);
                                        limit = d2;
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        return Optional.ofNullable(best);
    }

    private static boolean withinHorizontalLimit(long x, long z) {
        return x > -8000000L && x < 8000000L && z > -8000000L && z < 8000000L;
    }

    private static boolean boxIntersectsHorizontalLimit(int ox, int oz, long reach) {
        return ox - reach < 8000000L && ox + reach > -8000000L && oz - reach < 8000000L && oz + reach > -8000000L;
    }

    public record Hit(int x, int z, int lagoonBed, int rimBed) {
    }

    record Reef(double x, double z, double radius) {
    }
}
