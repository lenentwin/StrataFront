package dev.stratafront.terrain;

import static dev.stratafront.terrain.TerrainEngine.SEA_LEVEL;
import static dev.stratafront.terrain.TerrainNoise.*;

/**
 * Low-gradient river delta and estuary shaping:
 * 1. Smoothly flares the channel width into a bell-shaped estuary funnel approaching the sea.
 * 2. Shapes a vegetated central depositional island with a submerged teardrop shoal tail.
 * 3. Preserves twin deep navigable distributary arms while grading outer flared banks into
 *    submerged intertidal mud/sand flats and a navigable seaward estuarine sediment fan.
 */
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

    /** Smoothly widens a low-gradient mouth into a bell-shaped estuary funnel (1.0 outside mouth zone). */
    double flare(double x, double z) {
        double rx = (x - mouthX) * scale, rz = (z - mouthZ) * scale;
        double u = -(rx * dx + rz * dz) / length;
        if (u <= -0.60 || u >= 1.25) return 1.0;
        double bell = u >= 0.0 ? (1.0 - smoother(0.0, 1.25, u)) : (1.0 - smoother(0.0, 0.60, -u));
        double organic = 1.0 + 0.10 * simplex(seed + 7, x, z, 64);
        return 1.0 + 0.30 * bell * bell * organic;
    }

    /**
     * Grades the estuary floor across three continuous zones:
     * - Central bar & teardrop submerged shoal tail (distance < 0.56)
     * - Twin deep navigable distributary channels (distance ~0.46..0.72, always >= 3 blocks deep)
     * - Marginal intertidal shoal flats (distance ~0.72..0.98, always submerged >= 1 block) & seaward fan
     */
    double deposit(double x, double z, double bed, double distance) {
        double rx = (x - mouthX) * scale, rz = (z - mouthZ) * scale;
        double u = -(rx * dx + rz * dz) / length;
        if (u <= -0.65 || u >= 1.15) return bed;

        double basinEnv = u >= 0.0 ? (1.0 - smoother(0.15, 1.15, u)) : (1.0 - smoother(0.0, 0.65, -u));
        double grain = simplex(seed + 11, x, z, 32);
        double fine = simplex(seed + 13, x, z, 15);
        double shaped = bed;

        // 1. Alluvial basin grading: soften abrupt deep canal dropoff into a realistic estuarine shelf
        //    while preserving twin deeper navigable distributary troughs around distance ~0.58.
        double channelGroove = Math.exp(-Math.pow((distance - 0.57) / 0.15, 2.0));
        double basinTarget = lerp(-3.2, -4.8, channelGroove) + 0.45 * grain;
        if (shaped < basinTarget) {
            shaped = lerp(shaped, basinTarget, basinEnv * 0.72);
        }

        // 2. Flared marginal tidal flats / estuarine shoals (submerged 1..2.5 blk mud/sand shelves along outer banks)
        //    Strictly kept < -0.85 so no dry side pockets or disconnected branches ever form.
        double outerBand = smoother(0.66, 0.82, distance) * (1.0 - smoother(0.92, 1.02, distance));
        if (outerBand > 0.0) {
            double flatStrength = basinEnv * outerBand * (0.72 + 0.28 * smoother(-0.35, 0.55, grain));
            double flatTarget = Math.min(-0.95, -1.55 + 0.55 * grain + 0.25 * fine);
            if (shaped < flatTarget) {
                shaped = lerp(shaped, flatTarget, flatStrength * 0.85);
            }
        }

        // 3. Central depositional island (Stage 1) + teardrop submerged seaward shoal tail
        double innerMask = 1.0 - smoother(0.42, 0.56, distance);
        if (innerMask > 0.0) {
            double lateral = (rz * dx - rx * dz) / halfWidth;
            double drift = 0.38 * simplex(seed, x, z, 46);
            double edge = Math.abs(lateral + drift) + 0.14 * simplex(seed + 1, x, z, 18);

            // Emergent central island (u in 0..1)
            if (u > 0.0 && u < 1.0) {
                double longitudinal = (u - 0.5) * 2.0;
                double radius = Math.hypot(longitudinal, edge * (0.83 + u * 0.48));
                double bar = 1.0 - smoother(0.18, 1.0, radius);
                if (bar > 0.0) {
                    double crest = 1.5 + 0.9 * simplex(seed + 2, x, z, 29);
                    double islandY = lerp(shaped, crest, 1.0 - (1.0 - bar) * (1.0 - bar));
                    shaped = lerp(shaped, islandY, innerMask);
                }
                // Broad submerged sandy collar hugging the island base (depth 1..2.5 blocks)
                double collar = (1.0 - smoother(0.70, 1.32, radius)) * smoother(0.45, 0.88, radius);
                if (collar > 0.0 && shaped < -1.15) {
                    double collarTarget = -1.35 + 0.35 * fine;
                    shaped = lerp(shaped, Math.max(shaped, collarTarget), collar * innerMask * 0.80);
                }
            }

            // Submerged seaward teardrop shoal tail extending past the island tip (u in -0.34..0.28),
            // strictly submerged (<= -1.25) so boats glide smoothly across or around the spit.
            if (u > -0.34 && u < 0.28) {
                double tailU = (u + 0.04) / 0.30;
                double tailR = Math.hypot(tailU, edge * 1.05);
                double tail = 1.0 - smoother(0.15, 1.0, tailR);
                if (tail > 0.0) {
                    double tailTarget = Math.min(-1.25, -1.65 + 0.35 * grain + 0.20 * fine);
                    if (shaped < tailTarget) {
                        shaped = lerp(shaped, tailTarget, tail * innerMask * 0.78);
                    }
                }
            }
        }

        // 4. Seaward estuarine sediment fan (u in -0.58..0.04): gently rises from deep ocean floor
        //    to a navigable submerged delta bar (depth >= 2.6 blocks everywhere).
        if (u < 0.04 && u > -0.58) {
            double fanU = 1.0 - smoother(0.0, 0.58, Math.max(0.0, -u));
            double fanLat = 1.0 - smoother(0.55, 1.02, distance);
            double fan = fanU * fanLat * (1.0 - 0.55 * channelGroove);
            double fanTarget = Math.min(-2.55, -2.85 + 0.40 * grain);
            if (fan > 0.0 && shaped < fanTarget) {
                shaped = lerp(shaped, fanTarget, fan * 0.65);
            }
        }

        return shaped;
    }
}
