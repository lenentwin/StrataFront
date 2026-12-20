package dev.stratafront.terrain;

import java.util.ArrayList;
import java.util.List;

record RiverOxbow(
    double x, double z, double nx, double nz, double scale, int water, double radius, double halfWidth, double stretch, double start, double end, long seed
) {
    static List<RiverOxbow> survey(Island island, RiverReach[] reaches, Drainage drainage, double scale, double plains) {
        return survey(island, reaches, drainage, scale, plains, false);
    }

    static List<RiverOxbow> survey(Island island, RiverReach[] reaches, Drainage drainage, double scale, double plains, boolean v3) {
        if (plains <= 1.15) {
            return List.of();
        }

        ArrayList<RiverOxbow> sites = new ArrayList<>();
        double minFlow = v3 ? 28.0 : 45.0;
        double minWidth = v3 ? 9.0 : 16.0;
        double maxBankRise = v3 ? 6.5 : 14.0;
        int[] sides = v3 ? new int[]{-1} : new int[]{-1, 1};

        for (RiverReach reach : reaches) {
            if (reach.delta == null && !(reach.flow < minFlow) && !(reach.waterfallSite() >= 0.0)) {
                double a = Math.max(0.15, reach.start());
                double b = 0.85;
                if (!(a >= b)) {
                    double run = scale * Math.hypot(reach.x(a) - reach.x(b), reach.z(a) - reach.z(b));
                    if (!(run < 48.0) && !(Math.abs(reach.water(a) - reach.water(b)) > (v3 ? 0.008 : 0.012) * run)) {
                        double bend = 0.0;
                        double apex = 0.0;

                        for (int i = 2; i <= 8; i++) {
                            double t = TerrainNoise.lerp(reach.start(), 1.0, i / 10.0);
                            double curvature = reach.bankBend(t, reach.width(t), reach.directionX(t), reach.directionZ(t));
                            if (Math.abs(curvature) > Math.abs(bend)) {
                                bend = curvature;
                                apex = t;
                            }
                        }

                        double width = reach.width(apex) * scale;
                        int y = (int)Math.floor(reach.water(apex));
                        if (!(Math.abs(bend) < (v3 ? 0.12 : 0.16)) && !(width < minWidth) && y > 63 && y <= 140) {
                            double wx = island.originX + reach.x(apex);
                            double wz = island.originZ + reach.z(apex);
                            long bits = TerrainNoise.hash(island.seed + 2719L, Math.round(reach.x), Math.round(reach.z));
                            if (!(TerrainNoise.unit(bits) > 0.45) && !(island.inlandAt(wx, wz) < 0.025) && !(island.height(wx, wz) > y + (v3 ? 9 : 18))) {
                                boolean buried = false;

                                for (int i = -3; i <= 3; i++) {
                                    if (reach.tunnel(apex + i * 0.05) > 0.01) {
                                        buried = true;
                                    }
                                }

                                if (!buried) {
                                    double dx = reach.directionX(apex);
                                    double dz = reach.directionZ(apex);
                                    double speed = Math.hypot(dx, dz);
                                    if (!(speed < 1.0E-6)) {
                                        double maxRadius = v3 ? Math.max(76.0, width * 1.45) : 76.0;
                                        double minRadius = v3 ? Math.max(14.0, width * 0.72) : 22.0;
                                        double radius = TerrainNoise.clamp(width * (0.55 + 0.38 * TerrainNoise.unit(TerrainNoise.mix(bits + 1L))), minRadius, maxRadius);
                                        double channel = TerrainNoise.clamp(radius * (0.14 + 0.09 * TerrainNoise.unit(TerrainNoise.mix(bits + 2L))), 3.5, v3 ? Math.max(15.0, width * 0.32) : 15.0);

                                        for (int side : sides) {
                                            double nx = -dz * Math.signum(bend) * side / speed;
                                            double nz = dx * Math.signum(bend) * side / speed;
                                            double offset = (width * Math.min(2.0, plains) + radius * 0.45) / scale;
                                            RiverOxbow site = new RiverOxbow(
                                                wx + nx * offset,
                                                wz + nz * offset,
                                                nx,
                                                nz,
                                                scale,
                                                y,
                                                radius,
                                                channel,
                                                1.05 + 0.32 * TerrainNoise.unit(TerrainNoise.mix(bits + 3L)),
                                                -1.35 - 0.82 * TerrainNoise.unit(TerrainNoise.mix(bits + 4L)),
                                                1.4 + 0.74 * TerrainNoise.unit(TerrainNoise.mix(bits + 5L)),
                                                bits
                                            );
                                            if (!sites.stream()
                                                    .anyMatch(s -> scale * Math.hypot(site.x - s.x, site.z - s.z) < Math.max(360.0, site.reach() + s.reach()))
                                                && site.suitable(island, drainage, maxBankRise)) {
                                                sites.add(site);
                                                break;
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        return List.copyOf(sites);
    }

    private boolean suitable(Island island, Drainage drainage, double maxBankRise) {
        double margin = this.reach() / this.scale;
        if (!(this.x - margin <= island.originX)
            && !(this.x + margin >= island.originX + island.catchmentSize())
            && !(this.z - margin <= island.originZ)
            && !(this.z + margin >= island.originZ + island.catchmentSize())) {
            int steps = (int)Math.ceil((this.end - this.start) * this.radius * this.stretch / 7.0);

            for (int i = 0; i <= steps; i++) {
                double angle = TerrainNoise.lerp(this.start, this.end, (double)i / steps);
                int k = -3;

                while (k <= 3) {
                    double r = (this.radius + k * this.halfWidth) / this.scale;
                    double u = r * Math.cos(angle);
                    double v = r * this.stretch * Math.sin(angle);
                    double px = this.x + u * this.nx - v * this.nz;
                    double pz = this.z + u * this.nz + v * this.nx;
                    double raw = island.height(px, pz);
                    if (!(raw < this.water + 1.2) && !(raw > this.water + maxBankRise) && !(island.inlandAt(px, pz) < 0.015)) {
                        Drainage.Channel channel = drainage.channel(px, pz, raw);
                        if (!channel.wet() && !(channel.caveCeiling() > 0.0) && !(raw - channel.carve() < this.water + 0.75)) {
                            for (LakeBasins.Basin lake : drainage.lakes().basins()) {
                                if (lake.sample(px, pz, raw).influence() > 0.0) {
                                    return false;
                                }
                            }

                            k++;
                            continue;
                        }

                        return false;
                    }

                    return false;
                }
            }

            return true;
        } else {
            return false;
        }
    }

    double reach() {
        return (this.radius * 1.1 + 5.2 * this.halfWidth + 20.0) * this.stretch;
    }

    double distance(double wx, double wz) {
        double dx = (wx - this.x) * this.scale;
        double dz = (wz - this.z) * this.scale;
        double u = dx * this.nx + dz * this.nz;
        double v = (dz * this.nx - dx * this.nz) / this.stretch;
        double angle = Math.atan2(v, u);
        double t = angle >= this.start && angle <= this.end ? angle : (Math.cos(angle - this.start) > Math.cos(angle - this.end) ? this.start : this.end);
        double r = this.radius * (1.0 + 0.08 * Math.sin(3.0 * t + TerrainNoise.signed(this.seed) * 3.0));
        double dist = Math.hypot(u - r * Math.cos(t), v - r * Math.sin(t));
        double tip = TerrainNoise.smoother(0.0, 0.5, Math.min(t - this.start, this.end - t));
        double width = this.halfWidth
            * (
                0.61
                    + 0.39 * tip
                    + 0.14 * TerrainNoise.simplex(this.seed, dx, dz, 26.0)
                    + 0.12 * Math.sin(2.0 * t + TerrainNoise.signed(TerrainNoise.mix(this.seed + 8L)) * 3.0)
            );
        double core = dist / width;
        if (core <= 1.4) {
            return core;
        }

        double apron = (this.halfWidth + 6.0) * (1.0 + 0.18 * TerrainNoise.simplex(this.seed + 9L, dx, dz, 49.0));
        return 1.4 + (dist - width * 1.4) / apron;
    }

    double bed(double distance, double ground) {
        double shelf = this.water + 1.35 + 0.35 * TerrainNoise.signed(TerrainNoise.mix(this.seed + 6L));
        double bottom = this.water - 2.4 - 1.5 * TerrainNoise.unit(TerrainNoise.mix(this.seed + 7L));
        double bank = TerrainNoise.lerp(bottom, shelf, TerrainNoise.smoother(0.13, 1.39, distance));
        return TerrainNoise.lerp(bank, ground, TerrainNoise.smoother(1.75, 3.75, distance));
    }
}
