package dev.stratafront.terrain;

import static dev.stratafront.terrain.TerrainNoise.*;

/** One ice-carved trough following a coastal outlet of an existing eroded massif. */
record GlacialValley(double mouthX, double mouthZ, double dx, double dz,
                     double length, double width, long seed) {
    private static final int SEA = TerrainEngine.SEA_LEVEL;

    static GlacialValley survey(Island island, double frequency) {
        if (frequency <= 0 || unit(mix(island.seed + 3086)) >= frequency) return null;
        double cx = island.originX + Island.SIZE * 0.5;
        double cz = island.originZ + Island.SIZE * 0.5;
        double best = 0;
        GlacialValley chosen = null;
        for (int ray = 0; ray < 256; ray++) {
            double theta = ray * Math.PI / 128;
            double vx = Math.cos(theta), vz = Math.sin(theta);
            double lo = 0, hi = 7800;
            if (island.inlandAt(cx - hi * vx, cz - hi * vz) >= 0) continue;
            for (int j = 0; j < 14; j++) {
                double d = (lo + hi) / 2;
                if (island.inlandAt(cx - d * vx, cz - d * vz) < 0) hi = d;
                else lo = d;
            }
            double x = cx - lo * vx, z = cz - lo * vz;
            // Keep the entire footprint inside a single island and clear of established cliffs.
            if (Math.abs(x - cx) > 7160 || Math.abs(z - cz) > 7160 || island.coastalCliffDrop(x, z) > 25) continue;
            for (int turn = -2; turn <= 2; turn++) {
                double dx = Math.cos(theta + turn * 0.28), dz = Math.sin(theta + turn * 0.28);
                double uplift = 0, ice = 0;
                for (int i = 3; i <= 9; i++) {
                    double px = x + dx * 100 * i, pz = z + dz * 100 * i;
                    uplift = Math.max(uplift, island.mountainUplift(px, pz));
                    ice = Math.max(ice, island.mountainIncision(px, pz));
                }
                if (uplift < 140 || ice < 0.30) continue;
                long bits = hash(island.seed + 3087, ray, turn);
                var site = new GlacialValley(x, z, dx, dz, 930 + unit(bits) * 145,
                    122 + unit(mix(bits + 1)) * 56, bits);
                double score = site.score(island, ice);
                if (score > best) {
                    best = score;
                    chosen = site;
                }
            }
        }
        return chosen;
    }

    private double score(Island island, double ice) {
        double relief = 0;
        int steep = 0;
        for (int i = -4; i <= 20; i++) {
            double along = i * length / 20;
            double cx = centerX(along), cz = centerZ(along);
            double h = island.uncutHeight(cx, cz);
            if (i < 0) {
                if (h >= SEA || island.inlandAt(cx, cz) >= 0) return 0;
                continue;
            }
            if (i == 0) continue;
            if (h < SEA || h > 650 || island.sampleVolcano(cx, cz).influence() > 0) return 0;
            double left = island.uncutHeight(cx - dz * width, cz + dx * width);
            double right = island.uncutHeight(cx + dz * width, cz - dx * width);
            if (i >= 7 && i <= 17 && Math.min(left, right) > 160) steep++;
            if (i >= 7 && i <= 17) relief = Math.max(relief, Math.min(left, right) - h);
        }
        return steep >= 3 && relief > 25 ? relief + ice * 100 + steep * 4 : 0;
    }

    private double bend(double along) {
        return width * (0.32 * simplex(seed, along, 0, 465)
            + 0.11 * simplex(seed + 1, along, 20, 193)) * smoother(0, 200, along);
    }

    double centerX(double along) { return mouthX + along * dx - bend(along) * dz; }
    double centerZ(double along) { return mouthZ + along * dz + bend(along) * dx; }

    double shape(double x, double z, double raw) {
        double rx = x - mouthX, rz = z - mouthZ;
        double along = rx * dx + rz * dz;
        double u = along / length;
        if (u <= -0.18 || u >= 1.0) return raw;
        double offset = rz * dx - rx * dz;
        if (Math.abs(offset) > width * 2) return raw;
        double grit = simplex(seed + 2, x, z, 92);
        double span = width * (1.05 - 0.23 * u + 0.18 * simplex(seed + 3, along, 0, 258) + 0.065 * grit);
        double side = Math.abs(offset - bend(along)) / span;
        if (side >= 1.07) return raw;
        double envelope = smoother(-0.18, -0.03, u) * (1 - smoother(0.82, 1, u));
        // A shallow submerged sill, deeper inner basin and a climbing glacial floor.
        double waterDepth = 10 + 46 * smoother(0.08, 0.49, u) + 3 * grit;
        double floor = SEA - waterDepth + 185 * smoother(0.52, 1.0, u);
        double cut = Math.max(0, raw - floor);
        double wall = smoother(0.27, 1.07, side);
        double moraine = smoother(0.68, 0.79, u) * (1 - smoother(0.81, 0.92, u))
            * smoother(0.30, 0.47, side) * (1 - smoother(0.47, 0.72, side));
        double bed = floor + cut * (0.12 * side * side + 0.88 * wall) + moraine * (9 + 5 * grit);
        return lerp(raw, Math.min(raw, bed), envelope * (1 - smoother(0.9, 1.07, side)));
    }
}
