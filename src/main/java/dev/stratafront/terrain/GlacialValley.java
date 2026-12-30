package dev.stratafront.terrain;

import static dev.stratafront.terrain.TerrainNoise.*;

/** One ice-carved trough following a coastal outlet of an existing eroded massif. */
record GlacialValley(double mouthX, double mouthZ, double dx, double dz,
                     double length, double width, long seed) {
    private static final int SEA = TerrainEngine.SEA_LEVEL;

    static GlacialValley survey(Island island, double frequency) {
        return survey(island, frequency, false);
    }

    private record Scored(GlacialValley valley, double score) { }

    static GlacialValley survey(Island island, double frequency, boolean v4Profiled) {
        if (frequency <= 0 || unit(mix(island.seed + 3086)) >= frequency) return null;
        double cx = island.originX + Island.SIZE * 0.5;
        double cz = island.originZ + Island.SIZE * 0.5;
        if (!v4Profiled || island.inlandAt(cx, cz) > 0.0) {
            Scored direct = surveyFromAnchor(island, cx, cz, 256, 7800.0, v4Profiled);
            if (direct != null || !v4Profiled) {
                return direct == null ? null : direct.valley();
            }
        }
        // On v4+ profiled landmasses (Pangaea/Continents), probe all 16 coastal-band interior anchors
        // symmetrically across the cell (skipping deep inland > 0.48 and open ocean <= 0.01) so S/E coasts are never starved.
        double bestScore = 0;
        GlacialValley chosen = null;
        for (int gz = 0; gz < 4; gz++) {
            for (int gx = 0; gx < 4; gx++) {
                double ax = island.originX + 2560.0 + gx * 3413.0;
                double az = island.originZ + 2560.0 + gz * 3413.0;
                double inl = island.inlandAt(ax, az);
                if (inl <= 0.01 || inl > 0.48) continue;
                Scored cand = surveyFromAnchor(island, ax, az, 64, 5200.0, true);
                if (cand != null && cand.score() > bestScore) {
                    bestScore = cand.score();
                    chosen = cand.valley();
                }
            }
        }
        return chosen;
    }

    private static Scored surveyFromAnchor(
        Island island, double anchorX, double anchorZ, int rays, double maxDist, boolean strictCellMargin
    ) {
        double cellMidX = island.originX + Island.SIZE * 0.5;
        double cellMidZ = island.originZ + Island.SIZE * 0.5;
        double maxMouthOffset = strictCellMargin ? 6200.0 : 7160.0;
        double best = 0;
        GlacialValley chosen = null;
        for (int ray = 0; ray < rays; ray++) {
            double theta = ray * (Math.PI * 2.0) / rays;
            double vx = Math.cos(theta), vz = Math.sin(theta);
            double lo = 0, hi = maxDist;
            if (island.inlandAt(anchorX - hi * vx, anchorZ - hi * vz) >= 0) continue;
            for (int j = 0; j < 14; j++) {
                double d = (lo + hi) / 2;
                if (island.inlandAt(anchorX - d * vx, anchorZ - d * vz) < 0) hi = d;
                else lo = d;
            }
            double x = anchorX - lo * vx, z = anchorZ - lo * vz;
            // Keep the entire footprint inside a single island and clear of established cliffs.
            if (Math.abs(x - cellMidX) > maxMouthOffset || Math.abs(z - cellMidZ) > maxMouthOffset
                || island.coastalCliffDrop(x, z) > 25) continue;
            for (int turn = -2; turn <= 2; turn++) {
                double dx = Math.cos(theta + turn * 0.28), dz = Math.sin(theta + turn * 0.28);
                double uplift = 0, ice = 0;
                for (int i = 3; i <= 9; i++) {
                    double px = x + dx * 100 * i, pz = z + dz * 100 * i;
                    uplift = Math.max(uplift, island.mountainUplift(px, pz));
                    ice = Math.max(ice, island.macroMountainIncision(px, pz));
                }
                if (uplift < 140 || ice < 0.30) continue;
                long bits = hash(island.seed + 3087, ray, turn);
                var site = new GlacialValley(x, z, dx, dz, 930 + unit(bits) * 145,
                    122 + unit(mix(bits + 1)) * 56, bits);
                double score = site.score(island, ice, strictCellMargin);
                if (score > best) {
                    best = score;
                    chosen = site;
                }
            }
        }
        return chosen == null ? null : new Scored(chosen, best);
    }

    private double score(Island island, double ice, boolean strictCellMargin) {
        double relief = 0;
        int steep = 0;
        double cellMargin = strictCellMargin ? width * 2.4 + 60.0 : 0.0;
        for (int i = -4; i <= 20; i++) {
            double along = i * length / 20;
            double cx = centerX(along), cz = centerZ(along);
            if (strictCellMargin && (cx < island.originX + cellMargin || cx > island.originX + Island.SIZE - cellMargin
                || cz < island.originZ + cellMargin || cz > island.originZ + Island.SIZE - cellMargin)) {
                return 0;
            }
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
        return shape(x, z, raw, false);
    }

    double shape(double x, double z, double raw, boolean v4Glaciers) {
        double rx = x - mouthX, rz = z - mouthZ;
        double along = rx * dx + rz * dz;
        double u = along / length;
        if (u <= -0.18 || u >= 1.04) return raw;
        double offset = rz * dx - rx * dz;
        if (Math.abs(offset) > width * 2.2) return raw;
        double grit = simplex(seed + 2, x, z, 92);
        double span = width * (1.05 - 0.23 * u + 0.18 * simplex(seed + 3, along, 0, 258) + 0.065 * grit);
        double side = Math.abs(offset - bend(along)) / span;
        double maxSide = v4Glaciers ? 1.28 : 1.07;
        if (side >= maxSide) return raw;
        double envelope = smoother(-0.18, -0.03, u) * (1 - smoother(0.84, 1.02, u));
        // A shallow submerged sill, deeper inner basin and a climbing glacial floor.
        double waterDepth = 10 + 46 * smoother(0.08, 0.49, u) + 3 * grit;
        double floor = SEA - waterDepth + 185 * smoother(0.52, 1.0, u);
        double cut = Math.max(0, raw - floor);
        double wall = smoother(0.27, 1.07, side);

        if (!v4Glaciers) {
            double moraine = smoother(0.68, 0.79, u) * (1 - smoother(0.81, 0.92, u))
                * smoother(0.30, 0.47, side) * (1 - smoother(0.47, 0.72, side));
            double bed = floor + cut * (0.12 * side * side + 0.88 * wall) + moraine * (9 + 5 * grit);
            return lerp(raw, Math.min(raw, bed), envelope * (1 - smoother(0.9, 1.07, side)));
        }

        // Glaciers 2.0 (v4+):
        // 1. Carve U-shaped glacial trough cleanly
        double troughBed = floor + cut * (0.12 * side * side + 0.88 * wall);
        double troughMask = envelope * (1 - smoother(0.88, 1.07, side));
        double h = lerp(raw, Math.min(raw, troughBed), troughMask);

        // 2. True POSITIVE additive moraine ridges (never clipped by Math.min!)
        double moraineBump = moraineLift(u, side, x, z, grit);
        h += moraineBump;

        // 3. Transverse crevasses (-3..-9b) & raised serac blocks (+1..3b) on upper/mid glacier tongue
        double crevasseDelta = crevasseDelta(u, side, along, offset, x, z, h);
        h += crevasseDelta;

        return h;
    }

    private double moraineLift(double u, double side, double x, double z, double grit) {
        double hummock = 0.75 + 0.35 * simplex(seed + 19, x, z, 22.0) + 0.15 * simplex(seed + 23, x, z, 9.0);
        // Arcuate terminal moraine around the glacier snout (u ~ 0.49..0.64), bowing forward in center,
        // with a natural narrow meltwater breach gap at side < 0.14 so braided outwash exits cleanly!
        double uArc = u + 0.055 * side * side;
        double terminalLong = smoother(0.47, 0.54, uArc) * (1 - smoother(0.55, 0.65, uArc));
        double breachGap = smoother(0.09, 0.19, side);
        double terminalLat = breachGap * (1 - smoother(0.84, 1.12, side));
        double terminal = terminalLong * terminalLat * (12.5 + 5.5 * grit) * hummock;

        // Twin lateral moraine ridges deposited along the upper/mid trough shoulders (side in [0.76..1.25])
        double lateralLong = smoother(0.36, 0.50, u) * (1 - smoother(0.82, 0.96, u));
        double lateralPeak = smoother(0.74, 0.96, side) * (1 - smoother(0.98, 1.26, side));
        double lateral = lateralLong * lateralPeak * (10.0 + 4.5 * grit) * hummock;

        return Math.max(0.0, terminal + lateral);
    }

    private double crevasseDelta(double u, double side, double along, double offset, double x, double z, double currentH) {
        if (u <= 0.56 || u >= 0.95 || side >= 0.80 || currentH <= SEA + 18.0) {
            return 0.0;
        }
        double elevFade = smoother(SEA + 18.0, SEA + 34.0, currentH);
        double zone = smoother(0.56, 0.65, u) * (1 - smoother(0.86, 0.95, u)) * (1 - smoother(0.52, 0.80, side)) * elevFade;
        if (zone <= 0.001) {
            return 0.0;
        }
        // Anisotropic transverse fracture bands stretched across valley (4.5x along vs across)
        double lateralBend = offset - bend(along);
        double warp = 5.5 * simplex(seed + 31, along, lateralBend, 38.0);
        double bandNoise = simplex(seed + 37, (along + warp) * 1.45, lateralBend * 0.24, 15.0);
        double ridge = 1.0 - Math.abs(bandNoise);
        // Sharp transverse fissures where ridge > 0.80 -> carve -3..-9 blocks
        double fissure = smoother(0.79, 0.96, ridge);
        double carve = -fissure * (4.0 + 5.0 * smoother(0.62, 0.82, u)) * zone;
        // Stepped ice serac blocks between fissures -> +0.8..2.6 blocks
        double serac = (1.0 - fissure) * smoother(0.12, 0.68, simplex(seed + 41, x, z, 11.0)) * 2.4 * zone;
        return carve + serac;
    }

    double moraineStrength(double x, double z) {
        double rx = x - mouthX, rz = z - mouthZ;
        double along = rx * dx + rz * dz;
        double u = along / length;
        if (u <= 0.34 || u >= 0.98) return 0.0;
        double offset = rz * dx - rx * dz;
        if (Math.abs(offset) > width * 2.2) return 0.0;
        double grit = simplex(seed + 2, x, z, 92);
        double span = width * (1.05 - 0.23 * u + 0.18 * simplex(seed + 3, along, 0, 258) + 0.065 * grit);
        double side = Math.abs(offset - bend(along)) / span;
        if (side >= 1.28) return 0.0;
        double lift = moraineLift(u, side, x, z, grit);
        return clamp(lift / 6.5, 0.0, 1.0);
    }

    double crevasseStrength(double x, double z) {
        double rx = x - mouthX, rz = z - mouthZ;
        double along = rx * dx + rz * dz;
        double u = along / length;
        if (u <= 0.56 || u >= 0.95) return 0.0;
        double offset = rz * dx - rx * dz;
        if (Math.abs(offset) > width * 1.6) return 0.0;
        double grit = simplex(seed + 2, x, z, 92);
        double span = width * (1.05 - 0.23 * u + 0.18 * simplex(seed + 3, along, 0, 258) + 0.065 * grit);
        double side = Math.abs(offset - bend(along)) / span;
        if (side >= 0.80) return 0.0;
        double floorEst = SEA - (10.0 + 46.0 * smoother(0.08, 0.49, u) + 3.0 * grit) + 185.0 * smoother(0.52, 1.0, u);
        double delta = crevasseDelta(u, side, along, offset, x, z, floorEst);
        return delta < -0.6 ? clamp(-delta / 6.5, 0.0, 1.0) : 0.0;
    }

    double glacierTongueStrength(double x, double z) {
        double rx = x - mouthX, rz = z - mouthZ;
        double along = rx * dx + rz * dz;
        double u = along / length;
        if (u <= 0.52 || u >= 0.98) return 0.0;
        double offset = rz * dx - rx * dz;
        if (Math.abs(offset) > width * 1.5) return 0.0;
        double grit = simplex(seed + 2, x, z, 92);
        double span = width * (1.05 - 0.23 * u + 0.18 * simplex(seed + 3, along, 0, 258) + 0.065 * grit);
        double side = Math.abs(offset - bend(along)) / span;
        if (side >= 0.88) return 0.0;
        return smoother(0.52, 0.62, u) * (1.0 - smoother(0.88, 0.98, u)) * (1.0 - smoother(0.62, 0.88, side));
    }

    /** Brash-ice dispersion zone inside and just seaward of the fjord mouth (u in [-0.35..0.52]). */
    double fjordBrashStrength(double x, double z) {
        double rx = x - mouthX, rz = z - mouthZ;
        double along = rx * dx + rz * dz;
        double u = along / length;
        if (u <= -0.35 || u >= 0.52) return 0.0;
        double offset = rz * dx - rx * dz;
        if (Math.abs(offset) > width * 2.4) return 0.0;
        double span = width * (1.15 + 0.55 * smoother(0.05, -0.30, u));
        double side = Math.abs(offset - bend(Math.max(0.0, along))) / span;
        if (side >= 1.15) return 0.0;
        return smoother(-0.35, -0.05, u) * (1.0 - smoother(0.42, 0.52, u)) * (1.0 - smoother(0.70, 1.15, side));
    }
}
