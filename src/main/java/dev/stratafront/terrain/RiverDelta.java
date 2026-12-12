package dev.stratafront.terrain;

import static dev.stratafront.terrain.TerrainEngine.SEA_LEVEL;
import static dev.stratafront.terrain.TerrainNoise.*;

/** A depositional bar splits an existing wide, low-gradient outlet into two navigable arms. */
record RiverDelta(double mouthX, double mouthZ, double dx, double dz, double scale,
                  double length, double halfWidth, long seed) {

    static RiverDelta survey(Island island, RiverReach river, double scale) {
        if (river.water(1) >= SEA_LEVEL + 1 || river.width(1) * scale < 32 || river.flow < 80) return null;
        double low = river.start(), high = 1;
        if (inland(island, river, low) <= 0 || inland(island, river, high) >= 0) return null;
        for (int i = 0; i < 16; i++) {
            double mid = (low + high) / 2;
            if (inland(island, river, mid) > 0) low = mid;
            else high = mid;
        }
        double x = river.x(low), z = river.z(low);
        double tx = river.directionX(low), tz = river.directionZ(low);
        double speed = Math.hypot(tx, tz);
        double width = river.width(low) * scale;
        if (speed < 1e-5 || width < 32 || river.tunnel(low) > 0.01 || river.water(low) >= SEA_LEVEL + 1) return null;
        double dx = tx / speed, dz = tz / speed;
        double length = Math.min(140, width * 1.15);
        // Survey uncut ground. River beds alone would make a steep fjord look flat.
        for (int i = -3; i <= 8; i++) {
            if (i == 0) continue;
            double along = i * length / 8;
            double sx = island.originX + x - dx * along / scale;
            double sz = island.originZ + z - dz * along / scale;
            double h = island.height(sx, sz);
            if (i < 0 && (h >= SEA_LEVEL || island.inlandAt(sx, sz) >= 0)) return null;
            if (i > 0 && (h <= SEA_LEVEL || h > SEA_LEVEL + 3 + along * 0.16)) return null;
        }
        return new RiverDelta(x, z, dx, dz, scale, length, width * 0.31, island.seed + 1597);
    }

    private static double inland(Island island, RiverReach river, double t) {
        return island.inlandAt(island.originX + river.x(t), island.originZ + river.z(t));
    }

    double deposit(double x, double z, double bed) {
        double rx = (x - mouthX) * scale, rz = (z - mouthZ) * scale;
        double u = -(rx * dx + rz * dz) / length;
        if (u <= 0 || u >= 1) return bed;
        double lateral = (rz * dx - rx * dz) / halfWidth;
        double drift = 0.38 * simplex(seed, x, z, 46);
        double edge = Math.abs(lateral + drift) + 0.14 * simplex(seed + 1, x, z, 18);
        double longitudinal = (u - 0.5) * 2.0;
        double radius = Math.hypot(longitudinal, edge * (0.83 + u * 0.48));
        double bar = 1 - smoother(0.18, 1, radius);
        double crest = 1.5 + 0.9 * simplex(seed + 2, x, z, 29);
        return lerp(bed, crest, 1 - (1 - bar) * (1 - bar));
    }
}
