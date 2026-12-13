package dev.stratafront.terrain;

import java.util.ArrayList;
import java.util.List;

import static dev.stratafront.terrain.TerrainNoise.*;

/** Abandoned river bend in a surveyed lowland. Locations use island coordinates, lengths use blocks. */
record RiverOxbow(double x, double z, double nx, double nz, double scale, int water,
                  double radius, double halfWidth, double stretch, double start, double end, long seed) {

    static List<RiverOxbow> survey(Island island, RiverReach[] reaches, Drainage drainage, double scale, double plains) {
        if (plains <= 1.15) return List.of();
        var sites = new ArrayList<RiverOxbow>();
        for (RiverReach reach : reaches) {
            if (reach.delta != null || reach.flow < 45 || reach.waterfallSite() >= 0) continue;
            double a = Math.max(0.15, reach.start()), b = 0.85;
            if (a >= b) continue;
            double run = scale * Math.hypot(reach.x(a) - reach.x(b), reach.z(a) - reach.z(b));
            if (run < 48 || Math.abs(reach.water(a) - reach.water(b)) > 0.012 * run) continue;

            double bend = 0, apex = 0;
            for (int i = 2; i <= 8; i++) {
                double t = lerp(reach.start(), 1, i / 10.0);
                double curvature = reach.bankBend(t, reach.width(t), reach.directionX(t), reach.directionZ(t));
                if (Math.abs(curvature) > Math.abs(bend)) {
                    bend = curvature;
                    apex = t;
                }
            }
            double width = reach.width(apex) * scale;
            int y = (int) Math.floor(reach.water(apex));
            if (Math.abs(bend) < 0.16 || width < 16 || y <= TerrainEngine.SEA_LEVEL || y > 140) continue;
            double wx = island.originX + reach.x(apex), wz = island.originZ + reach.z(apex);
            long bits = hash(island.seed + 2719, Math.round(reach.x), Math.round(reach.z));
            if (unit(bits) > 0.45 || island.inlandAt(wx, wz) < 0.025 || island.height(wx, wz) > y + 18) continue;
            boolean buried = false;
            for (int i = -3; i <= 3; i++) {
                if (reach.tunnel(apex + i * 0.05) > 0.01) buried = true;
            }
            if (buried) continue;
            double dx = reach.directionX(apex), dz = reach.directionZ(apex);
            double speed = Math.hypot(dx, dz);
            if (speed < 1e-6) continue;
            double radius = clamp(width * (0.50 + 0.30 * unit(mix(bits + 1))), 22, 76);
            double channel = clamp(radius * (0.14 + 0.09 * unit(mix(bits + 2))), 4, 15);
            // Prefer the outside bank. A tributary or lake there may leave the opposite side free.
            for (int side : new int[]{-1, 1}) {
                double nx = -dz * Math.signum(bend) * side / speed;
                double nz = dx * Math.signum(bend) * side / speed;
                double offset = (width * Math.min(2.0, plains) + radius * 0.45) / scale;
                var site = new RiverOxbow(wx + nx * offset, wz + nz * offset, nx, nz, scale, y,
                    radius, channel, 1.05 + 0.32 * unit(mix(bits + 3)),
                    -1.35 - 0.82 * unit(mix(bits + 4)), 1.40 + 0.74 * unit(mix(bits + 5)), bits);
                if (sites.stream().anyMatch(s -> scale * Math.hypot(site.x - s.x, site.z - s.z)
                        < Math.max(360, site.reach() + s.reach()))) continue;
                if (!site.suitable(island, drainage)) continue;
                sites.add(site);
                break;
            }
        }
        return List.copyOf(sites);
    }

    private boolean suitable(Island island, Drainage drainage) {
        double margin = reach() / scale;
        if (x - margin <= island.originX || x + margin >= island.originX + Island.SIZE
                || z - margin <= island.originZ || z + margin >= island.originZ + Island.SIZE) return false;
        // Check the riverbed, both banks and the transition back to uncut terrain.
        int steps = (int) Math.ceil((end - start) * radius * stretch / 7);
        for (int i = 0; i <= steps; i++) {
            double angle = lerp(start, end, (double) i / steps);
            for (int k = -3; k <= 3; k++) {
                double r = (radius + k * halfWidth) / scale;
                double u = r * Math.cos(angle), v = r * stretch * Math.sin(angle);
                double px = x + u * nx - v * nz, pz = z + u * nz + v * nx;
                double raw = island.height(px, pz);
                if (raw < water + 1.2 || raw > water + 14 || island.inlandAt(px, pz) < 0.015) return false;
                var channel = drainage.channel(px, pz, raw);
                if (channel.wet() || channel.caveCeiling() > 0 || raw - channel.carve() < water + 0.75) return false;
                for (var lake : drainage.lakes().basins()) {
                    if (lake.sample(px, pz, raw).influence() > 0) return false;
                }
            }
        }
        return true;
    }

    double reach() {
        return (radius * 1.10 + 5.2 * halfWidth + 20) * stretch;
    }

    double distance(double wx, double wz) {
        double dx = (wx - x) * scale, dz = (wz - z) * scale;
        double u = dx * nx + dz * nz, v = (dz * nx - dx * nz) / stretch;
        double angle = Math.atan2(v, u);
        double t = angle >= start && angle <= end ? angle
            : Math.cos(angle - start) > Math.cos(angle - end) ? start : end;
        double r = radius * (1 + 0.08 * Math.sin(3 * t + signed(seed) * 3));
        double dist = Math.hypot(u - r * Math.cos(t), v - r * Math.sin(t));
        double tip = smoother(0, 0.5, Math.min(t - start, end - t));
        double width = halfWidth * (0.61 + 0.39 * tip + 0.14 * simplex(seed, dx, dz, 26)
            + 0.12 * Math.sin(2 * t + signed(mix(seed + 8)) * 3));
        // Keep the wet core narrow but spread the transition to the valley over
        // a wider, gently varying strip of dry grass on both sides.
        double core = dist / width;
        if (core <= 1.4) return core;
        double apron = (halfWidth + 6.0) * (1 + 0.18 * simplex(seed + 9, dx, dz, 49));
        return 1.4 + (dist - width * 1.4) / apron;
    }

    double bed(double distance, double ground) {
        double shelf = water + 1.35 + 0.35 * signed(mix(seed + 6));
        double bottom = water - 2.4 - 1.5 * unit(mix(seed + 7));
        double bank = lerp(bottom, shelf, smoother(0.13, 1.39, distance));
        return lerp(bank, ground, smoother(1.75, 3.75, distance));
    }
}
