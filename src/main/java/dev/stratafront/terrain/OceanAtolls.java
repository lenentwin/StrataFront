package dev.stratafront.terrain;

import java.util.Objects;
import java.util.Optional;
import java.util.function.BooleanSupplier;

import static dev.stratafront.terrain.TerrainNoise.*;

/** Shared positions for deep-ocean reef rings and the locator. Distances use Island coordinates. */
public final class OceanAtolls {
    private static final int CELL = Island.SIZE / 6;
    private static final int SEA = TerrainEngine.SEA_LEVEL;
    /** Matches {@code StrataHeightBypass.SAFE_HORIZONTAL_LIMIT} without coupling terrain to Minecraft classes. */
    private static final long SAFE_HORIZONTAL_LIMIT = 8_000_000L;

    private OceanAtolls() {}

    public record Hit(int x, int z, int lagoonBed, int rimBed) {}
    private record Reef(double x, double z, double radius) {}

    private static Reef reef(long seed, int gx, int gz) {
        long h = hash(seed + 1433, gx, gz);
        if (unit(h) >= 0.32) return null;
        // The entire reef must fit inside the unfaded part of the parent island tile.
        double x = (gx + 0.5) * CELL + 220 * signed(mix(h + 1));
        double z = (gz + 0.5) * CELL + 220 * signed(mix(h + 2));
        return new Reef(x, z, 66 + 44 * unit(mix(h + 3)));
    }

    static double shape(long seed, double x, double z, double floor, double inland, double relief) {
        if (inland >= -0.12) return floor;
        Reef r = reef(seed, (int) Math.floor(x / CELL), (int) Math.floor(z / CELL));
        if (r == null) return floor;
        double dx = x - r.x, dz = z - r.z;
        if (dx * dx + dz * dz > 240 * 240) return floor;
        double distance = Math.hypot(dx, dz) / r.radius + 0.13 * simplex(seed + 1434, x, z, 83);
        double rim = 1 - smoother(0.06, 0.45, Math.abs(distance - 1));
        double foundation = 1 - smoother(1.13, 1.94, distance);
        double lagoon = SEA - 19 + 3 * simplex(seed + 1435, x, z, 61);
        double crest = SEA - 1.7 + 3.6 * simplex(seed + 1436, x, z, 54);
        double strength = smoother(0.12, 0.22, -inland) * smoother(0, 1, relief);
        return lerp(floor, lerp(lagoon, crest, rim), foundation * strength);
    }

    static Optional<Hit> locate(TerrainEngine terrain, long seed, int x, int z, int radius) {
        return locate(terrain, seed, x, z, radius, () -> false);
    }

    public static Optional<Hit> locate(TerrainEngine terrain, long seed, int x, int z, int radius,
                                       BooleanSupplier cancelled) {
        Objects.requireNonNull(cancelled, "cancelled");
        double scale = terrain.settings().effectiveScale();
        if (radius < 0 || terrain.settings().option(WorldOption.OCEAN_RELIEF) <= 0.001
                || terrain.settings().landscape().landFill() >= 0.999)
            return Optional.empty();
        if (!boxIntersectsHorizontalLimit(x, z, radius))
            return Optional.empty();
        int gx = (int) Math.floor((x / scale + TerrainEngine.ORIGIN_X) / CELL);
        int gz = (int) Math.floor((z / scale + TerrainEngine.ORIGIN_Z) / CELL);
        int reach = (int) Math.ceil(radius / (scale * CELL));
        Hit best = null;
        double limit = (double) radius * radius;
        for (int ring = 0; ring <= reach && (ring - 1) * CELL * scale <= Math.sqrt(limit); ring++) {
            for (int j = gz - ring; j <= gz + ring; j++) {
                int step = Math.abs(j - gz) == ring ? 1 : 2 * ring;
                for (int i = gx - ring; i <= gx + ring; i += step) {
                    if (cancelled.getAsBoolean()) return Optional.empty();
                    Reef r = reef(seed, i, j);
                    if (r == null) continue;
                    long cxLong = Math.round((r.x - TerrainEngine.ORIGIN_X) * scale);
                    long czLong = Math.round((r.z - TerrainEngine.ORIGIN_Z) * scale);
                    if (!withinHorizontalLimit(cxLong, czLong)) continue;
                    int cx = (int) cxLong;
                    int cz = (int) czLong;
                    double dx = (double) cx - x, dz = (double) cz - z, d2 = dx * dx + dz * dz;
                    if (d2 > limit || terrain.inlandAt(cx, cz) > -0.20) continue;
                    var lagoon = terrain.sample(cx, cz);
                    if (!lagoon.seaWater() || lagoon.height() > SEA - 10) continue;
                    int shallow = 0, highest = Integer.MIN_VALUE;
                    for (int k = 0; k < 12; k++) {
                        double a = k * Math.PI / 6;
                        long pxLong = (long) cx + Math.round(Math.cos(a) * r.radius * scale);
                        long pzLong = (long) cz + Math.round(Math.sin(a) * r.radius * scale);
                        if (!withinHorizontalLimit(pxLong, pzLong)) {
                            shallow = 0;
                            break;
                        }
                        int px = (int) pxLong;
                        int pz = (int) pzLong;
                        var rim = terrain.sample(px, pz);
                        if (rim.height() >= SEA - 8 && rim.height() <= SEA + 3
                                && rim.height() >= lagoon.height() + 8 && !rim.river() && !rim.lake()) {
                            highest = Math.max(highest, rim.height());
                            shallow++;
                        }
                    }
                    if (shallow >= 10) {
                        best = new Hit(cx, cz, lagoon.height(), highest);
                        limit = d2;
                    }
                }
            }
        }
        return Optional.ofNullable(best);
    }

    private static boolean withinHorizontalLimit(long x, long z) {
        return x > -SAFE_HORIZONTAL_LIMIT && x < SAFE_HORIZONTAL_LIMIT
            && z > -SAFE_HORIZONTAL_LIMIT && z < SAFE_HORIZONTAL_LIMIT;
    }

    private static boolean boxIntersectsHorizontalLimit(int ox, int oz, long reach) {
        return (long) ox - reach < SAFE_HORIZONTAL_LIMIT && (long) ox + reach > -SAFE_HORIZONTAL_LIMIT
            && (long) oz - reach < SAFE_HORIZONTAL_LIMIT && (long) oz + reach > -SAFE_HORIZONTAL_LIMIT;
    }
}
