package dev.stratafront.terrain;

final class EstuaryRelief {
    static final double LOWEST_SAMPLE = 54.5;
    static final double MAX_DROP = 13.0;
    static final double MAX_SLOPE = 0.31;

    private EstuaryRelief() {
    }

    static EstuaryRelief.Plan survey(Island island, RiverDelta delta, TerrainSettings settings) {
        if (enabled(settings) && settings.islandProfile() != 10) {
            long key = TerrainNoise.hash(
                island.worldSeed ^ 2335926564617852205L,
                Math.round((island.originX + delta.mouthX()) * delta.scale()),
                Math.round((island.originZ + delta.mouthZ()) * delta.scale())
            );
            if (TerrainNoise.unit(key) > 0.36) {
                return null;
            }

            double width = delta.halfWidth() / 0.31;
            if (width < 32.0) {
                return null;
            }

            double keep = Math.max(24.0, width * 0.9);
            double root = keep + 5.0 + 3.0 * TerrainNoise.unit(TerrainNoise.mix(key + 6L));
            double run = Math.clamp(width * 0.54, 22.0, 78.0);
            double breadth = Math.clamp(width * 0.2, 9.0, 23.0);
            double base = 14.0 + Math.min(11.0, width * 0.078);
            int chosen = (key & 1L) == 0L ? 1 : -1;

            for (int bank = 0; bank < 2; bank++) {
                for (double shift : new double[]{0.0, 6.0, 12.0}) {
                    int side = bank == 0 ? chosen : -chosen;
                    EstuaryRelief.Plan p = new EstuaryRelief.Plan(
                        delta.mouthX(),
                        delta.mouthZ(),
                        delta.dx(),
                        delta.dz(),
                        delta.scale(),
                        side,
                        key,
                        keep,
                        root,
                        run,
                        base + shift,
                        breadth,
                        6.0 + 8.0 * TerrainNoise.unit(TerrainNoise.mix(key + 11L))
                    );
                    if (surveyBank(island, p)) {
                        EstuaryRelief.Anchor anchor = surveyAnchor(island, p);
                        if (anchor != null) {
                            return p.anchored(anchor);
                        }
                    }
                }
            }

            return null;
        } else {
            return null;
        }
    }

    static boolean enabled(TerrainSettings s) {
        return s.oceanReworkEnabled() && s.option(WorldOption.OCEAN_RELIEF) > 0.001;
    }

    private static EstuaryRelief.Anchor surveyAnchor(Island island, EstuaryRelief.Plan p) {
        for (double t : new double[]{0.23, 0.28, 0.71, 0.76}) {
            if (!(gapAt(p, t) > 0.36)) {
                double v = p.root + p.run * t;
                double u0 = p.crestAxis(t);

                for (double u = u0; u >= u0 - 70.0; u -= 0.7) {
                    double x = island.originX + p.local(u, p.side * v);
                    double z = island.originZ + p.localZ(u, p.side * v);
                    double raw = island.height(x, z);
                    double inland = island.inlandAt(x, z);
                    if (island.coastalCliffDrop(x, z) > 13.0 || raw < 58.0 || inland < -0.11) {
                        break;
                    }

                    if (raw >= 63.0) {
                        if (inland >= -8.0E-4 && u0 - u > 4.0 && raw <= 64.6) {
                            return new EstuaryRelief.Anchor(u, v, u0);
                        }
                        break;
                    }
                }
            }
        }

        return null;
    }

    private static boolean surveyBank(Island island, EstuaryRelief.Plan p) {
        int shallows = 0;
        int gates = 0;

        for (int i = 0; i < 5; i++) {
            double t = 0.08 + i * 0.21;
            double v = p.side * (p.root + p.run * t);
            double center = p.crestAxis(t);

            for (double k : new double[]{-0.78, 0.0, 0.78}) {
                double x = island.originX + p.local(center + k * p.breadth, v);
                double z = island.originZ + p.localZ(center + k * p.breadth, v);
                double h = island.height(x, z);
                double inland = island.inlandAt(x, z);
                if (h >= 63.0 || h < 54.5 || inland > -7.0E-4 || inland < -0.11) {
                    return false;
                }

                if (island.coastalCliffDrop(x, z) > 13.0) {
                    return false;
                }

                if (k == 0.0 && h >= 58.0) {
                    shallows++;
                }

                if (k < 0.0 && h <= 60.3) {
                    gates++;
                }
            }
        }

        return shallows >= 3 && gates >= 2;
    }

    static EstuaryRelief.Part part(EstuaryRelief.Plan p, double x, double z) {
        double u = p.along(x, z);
        double v = p.across(x, z);
        if (v > p.keep && bridge(p, u, v) > 0.0) {
            return EstuaryRelief.Part.SPIT;
        }

        if (!(v <= p.keep) && !(u <= 0.0) && !(v < p.root - 4.0) && !(v > p.root + p.run + 4.0)) {
            double t = (v - p.root) / p.run;
            if (!(t <= 0.0) && !(t >= 1.0)) {
                double cross = u - p.crestAxis(t);
                if (cross > p.breadth || cross < -p.breadth * 1.65) {
                    return EstuaryRelief.Part.NONE;
                } else if (t < 0.18 || t > 0.82) {
                    return EstuaryRelief.Part.GATE;
                } else {
                    return cross < -p.breadth * 0.33 ? EstuaryRelief.Part.LAGOON : EstuaryRelief.Part.SPIT;
                }
            } else {
                return EstuaryRelief.Part.NONE;
            }
        } else {
            return EstuaryRelief.Part.NONE;
        }
    }

    static double adjust(
        EstuaryRelief.Plan p, double x, double z, double raw, double floor, double inland, double slope, double cliffDrop, boolean protectedWater
    ) {
        if (p != null
            && !protectedWater
            && !(raw >= 63.0)
            && !(raw < 54.5)
            && !(floor >= 63.0)
            && !(inland > 0.0)
            && !(inland < -0.11)
            && !(slope >= 0.31)
            && !(cliffDrop > 13.0)
            && !(floor < 52.9)) {
            double u = p.along(x, z);
            double v = p.across(x, z);
            if (v <= p.keep) {
                return floor;
            }

            double link = bridge(p, u, v);
            double shored = 1.0 - TerrainNoise.smoother(0.21, 0.31, slope);
            double anchorTarget = Math.min(63.6, raw + 5.25);
            double attached = link > 0.0 ? TerrainNoise.lerp(floor, Math.max(floor, anchorTarget), link * shored) : floor;
            if (!(u <= 0.0) && !(v < p.root) && !(v > p.root + p.run)) {
                double t = (v - p.root) / p.run;
                double cross = u - p.crestAxis(t);
                double bounds = TerrainNoise.smoother(0.0, 0.14, t) * (1.0 - TerrainNoise.smoother(0.86, 1.0, t));
                if (bounds <= 0.0) {
                    return attached;
                }

                double sideNoise = TerrainNoise.simplex(p.salt + 37L, x * p.scale, z * p.scale, 43.0);
                double shoreWeight = 1.0 - TerrainNoise.smoother(0.21, 0.31, slope);
                double relief = shoreWeight * bounds;
                double gap = gapAt(p, t);
                double corridor = Math.max(
                    gap * (1.0 - TerrainNoise.smoother(0.21, 1.35, Math.abs(cross) / p.breadth)),
                    1.0 - TerrainNoise.smoother(0.1, 1.0, Math.abs(cross / p.breadth + 0.78))
                );
                double down = relief * corridor;
                double shaped = floor;
                if (down > 0.0 && floor > 58.9) {
                    double goal = Math.max(58.4, floor - 1.45 * down);
                    shaped = Math.min(floor, goal);
                }

                double spread = p.breadth * (0.91 + 0.14 * sideNoise);
                double crown = 1.0 - TerrainNoise.smoother(0.1, 0.74, Math.abs(cross) / spread);
                double longitudinal = TerrainNoise.smoother(0.15, 0.26, t) * (1.0 - TerrainNoise.smoother(0.74, 0.87, t));
                double wetShelf = TerrainNoise.smoother(55.5, 59.9, raw);
                double shoreSide = TerrainNoise.smoother(-0.59, -0.19, cross / spread);
                double uninterrupted = 1.0 - gap;
                double amount = crown * longitudinal * shoreWeight * wetShelf * shoreSide * uninterrupted;
                if (amount <= 0.0) {
                    return attached > floor ? attached : shaped;
                }

                double high = Math.min(62.45, Math.min(raw + 5.25, 62.31 + sideNoise * 0.22));
                double raised = TerrainNoise.lerp(shaped, Math.max(floor, high), amount);
                return attached > floor ? Math.max(attached, raised) : raised;
            } else {
                return attached;
            }
        } else {
            return floor;
        }
    }

    private static double gapAt(EstuaryRelief.Plan p, double t) {
        double notchAt = 0.31 + 0.23 * TerrainNoise.unit(TerrainNoise.mix(p.salt + 17L));
        double gap = Math.max(1.0 - TerrainNoise.smoother(0.084, 0.2, t), TerrainNoise.smoother(0.8, 0.916, t));
        return Math.max(gap, 1.0 - TerrainNoise.smoother(2.6, 10.6, Math.abs((t - notchAt) * p.run)));
    }

    private static double bridge(EstuaryRelief.Plan p, double u, double v) {
        EstuaryRelief.Anchor a = p.anchor;
        if (a != null && !(u < a.along - 0.7) && !(u > a.atCrest + 8.0)) {
            double shoulder = 1.0 - TerrainNoise.smoother(1.65, 6.6, Math.abs(v - a.across));
            return shoulder * (1.0 - TerrainNoise.smoother(a.atCrest + 1.0, a.atCrest + 8.0, u));
        } else {
            return 0.0;
        }
    }

    record Anchor(double along, double across, double atCrest) {
    }

    enum Part {
        NONE,
        SPIT,
        LAGOON,
        GATE;
    }

    record Plan(
        double mouthX,
        double mouthZ,
        double dx,
        double dz,
        double scale,
        int side,
        long salt,
        double keep,
        double root,
        double run,
        double offshore,
        double breadth,
        double bend,
        EstuaryRelief.Anchor anchor
    ) {
        Plan(
            double mouthX,
            double mouthZ,
            double dx,
            double dz,
            double scale,
            int side,
            long salt,
            double keep,
            double root,
            double run,
            double offshore,
            double breadth,
            double bend
        ) {
            this(mouthX, mouthZ, dx, dz, scale, side, salt, keep, root, run, offshore, breadth, bend, null);
        }

        EstuaryRelief.Plan anchored(EstuaryRelief.Anchor a) {
            return new EstuaryRelief.Plan(
                this.mouthX,
                this.mouthZ,
                this.dx,
                this.dz,
                this.scale,
                this.side,
                this.salt,
                this.keep,
                this.root,
                this.run,
                this.offshore,
                this.breadth,
                this.bend,
                a
            );
        }

        double local(double u, double v) {
            return this.mouthX + (u * this.dx - v * this.dz) / this.scale;
        }

        double localZ(double u, double v) {
            return this.mouthZ + (u * this.dz + v * this.dx) / this.scale;
        }

        double crestAxis(double t) {
            return this.offshore + this.bend * t + 3.4 * Math.sin(t * 2.7);
        }

        double along(double x, double z) {
            return ((x - this.mouthX) * this.dx + (z - this.mouthZ) * this.dz) * this.scale;
        }

        double across(double x, double z) {
            return ((z - this.mouthZ) * this.dx - (x - this.mouthX) * this.dz) * this.scale * this.side;
        }
    }
}
