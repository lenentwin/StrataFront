package dev.stratafront.terrain;

import java.util.ArrayList;
import java.util.List;

final class IslandProfiles {
    private static final double HALF = 15360.0;
    static final int CELLS = 2;
    private final double centerX;
    private final double centerZ;
    private final long seed;
    private final long regionalSeed;
    private final int profile;
    private final double cos;
    private final double sin;
    private final double coastRoughness;
    private final double warp;
    private final IslandProfiles.Feature[] land;
    private final IslandProfiles.Feature[] cuts;

    IslandProfiles(long seed, int profile, int cellX, int cellZ) {
        this(seed, profile, cellX, cellZ, 1.0, 1.0);
    }

    IslandProfiles(long seed, int profile, int cellX, int cellZ, double roughness, double warp) {
        this(seed, profile, cellX, cellZ, roughness, warp, 1.0, 1.0);
    }

    IslandProfiles(long seed, int profile, int cellX, int cellZ, double roughness, double warp, double coverage, double spacing) {
        this.coastRoughness = roughness;
        this.warp = warp;
        if (profile >= 1 && profile <= 14) {
            this.seed = seed;
            this.profile = profile;
            int rx = Math.floorDiv(cellX, 2);
            int rz = Math.floorDiv(cellZ, 2);
            this.centerX = (2.0 * rx + 1.0) * 15360.0;
            this.centerZ = (2.0 * rz + 1.0) * 15360.0;
            this.regionalSeed = TerrainNoise.hash(seed ^ 1060747661L, rx, rz);
            double theta = Math.PI * TerrainNoise.signed(TerrainNoise.mix(this.regionalSeed + 11L));
            this.cos = Math.cos(theta);
            this.sin = Math.sin(theta);
            ArrayList<IslandProfiles.Feature> l = new ArrayList<>();
            ArrayList<IslandProfiles.Feature> w = new ArrayList<>();
            switch (profile) {
                case 1:
                    add(l, -0.15, 0.03, 0.62, 0.49, 0.3);
                    add(l, 0.22, 0.03, 0.3, 0.34, -0.6);
                    add(l, -0.42, -0.31, 0.3, 0.12, 0.65);
                    add(w, -0.48, 0.33, 0.23, 0.12, 0.4);
                    add(w, 0.43, -0.34, 0.19, 0.1, -0.65);
                    break;
                case 2:
                    double[][] anchors = new double[][]{{-0.44, -0.36}, {0.45, -0.25}, {0.04, 0.49}};

                    for (int i = 0; i < anchors.length; i++) {
                        int n = 1300 + 10 * i;
                        double x = anchors[i][0] + this.j(n, 0.068);
                        double z = anchors[i][1] + this.j(n + 1, 0.055);
                        double a = (i == 2 ? 0.39 : 0.32) + this.j(n + 2, 0.065);
                        double b = 0.23 + this.j(n + 3, 0.048);
                        double theta0 = this.j(n + 4, 0.85);
                        add(l, x, z, a, b, theta0);
                        double phi = theta0 + this.j(n + 5, Math.PI);
                        add(l, x + 0.83 * b * Math.cos(phi), z + 0.83 * b * Math.sin(phi), 0.67 * a, 0.55 * b, phi);
                        double cut = phi + 1.5 + this.j(n + 6, 0.6);
                        add(w, x + 0.97 * b * Math.cos(cut), z + 0.97 * b * Math.sin(cut), 0.45 * b, 0.21 * b, cut);
                    }
                    break;
                case 3:
                    add(l, -0.4, -0.03, 0.47, 0.56, 0.25);
                    add(l, 0.37, 0.13, 0.19, 0.26, -0.5);
                    add(l, 0.64, -0.42, 0.11, 0.14, 0.0);
                    add(l, 0.47, -0.61, 0.075, 0.09, 0.0);
                    add(l, 0.68, 0.56, 0.09, 0.13, 0.0);

                    for (int i = 0; i < 5; i++) {
                        add(l, 0.35 + this.j(21 + i * 3, 0.2), 0.37 + this.j(22 + i * 3, 0.27), 0.031, 0.047, this.j(23 + i * 3, 3.0));
                    }
                    break;
                case 4:
                    this.archipelago(l);
                    break;
                case 5:
                    add(l, -0.41, -0.24, 0.49, 0.56, -0.58);
                    add(l, 0.28, 0.11, 0.57, 0.55, 0.3);
                    add(l, -0.17, 0.48, 0.48, 0.36, -0.4);
                    add(l, -0.04, -0.23, 0.56, 0.43, 0.0);
                    add(w, 0.22, 0.83, 0.26, 0.15, 0.5);
                    add(w, 0.68, -0.54, 0.24, 0.14, -0.5);
                    break;
                case 6:
                    add(l, 0.0, 0.0, 0.81, 0.72, 0.1);
                    add(w, -0.26, -0.08, 0.29, 0.26, 0.52);
                    add(w, 0.37, 0.21, 0.2, 0.22, -0.5);
                    add(w, -0.48, -0.41, 0.1, 0.53, -0.42);
                    add(w, 0.39, 0.61, 0.087, 0.6, -0.12);
                    break;
                case 7:
                    add(l, -0.33, 0.03, 0.46, 0.55, 0.38);
                    add(l, 0.24, 0.17, 0.48, 0.42, -0.5);
                    add(l, 0.1, -0.28, 0.49, 0.27, 0.0);

                    for (int i = 0; i < 8; i++) {
                        int n = 260 + 5 * i;
                        add(w, -0.59 + 0.157 * i, 0.62 + this.j(n, 0.04), 0.064 + this.j(n + 1, 0.018), 0.32 + this.j(n + 2, 0.07), this.j(n + 3, 0.35));
                    }

                    for (int i = 0; i < 4; i++) {
                        add(w, -0.53 + i * 0.29, -0.61 + this.j(380 + i, 0.07), 0.065, 0.24, this.j(395 + i, 0.6));
                    }
                    break;
                case 8:
                    double[][] points = new double[][]{{-0.68, -0.58}, {0.04, 0.04}, {0.58, 0.58}, {0.67, -0.51}, {-0.59, 0.66}};

                    for (int i = 0; i < points.length; i++) {
                        int n = 420 + 5 * i;
                        add(
                            l,
                            points[i][0] + this.j(n, 0.08),
                            points[i][1] + this.j(n + 1, 0.1),
                            0.12 + this.j(n + 2, 0.025),
                            0.089 + this.j(n + 3, 0.022),
                            this.j(n + 4, 3.0)
                        );
                    }
                    break;
                case 9:
                    for (int i = 0; i < 9; i++) {
                        double x = -0.74 + 0.181 * i;

                        for (int t = 0; t < 2; t++) {
                            int n = 500 + i * 10 + 5 * t;
                            add(
                                l,
                                x,
                                0.2 * Math.sin(3.0 * x + 0.4) + (t == 0 ? -0.32 : 0.3) + this.j(n, 0.026),
                                0.089 + this.j(n + 1, 0.014),
                                0.073 + this.j(n + 2, 0.014),
                                this.j(n + 3, 3.0)
                            );
                        }
                    }
                    break;
                case 10:
                    double[][] rings = new double[][]{{-0.57, -0.41}, {-0.24, 0.24}, {0.22, -0.22}, {0.55, 0.38}, {0.54, -0.55}, {-0.58, 0.65}};

                    for (int i = 0; i < rings.length; i++) {
                        int n = 610 + i * 4;
                        l.add(
                            IslandProfiles.Feature.ring(
                                rings[i][0] + this.j(n, 0.055), rings[i][1] + this.j(n + 1, 0.055), 0.118 + this.j(n + 2, 0.024), this.j(n + 3, Math.PI)
                            )
                        );
                    }
                    break;
                case 11:
                    add(l, -0.29, -0.1, 0.5, 0.64, -0.36);
                    add(l, 0.33, 0.1, 0.43, 0.58, -0.36);
                    break;
                case 12:
                    add(l, -0.42, 0.02, 0.46, 0.69, 0.08);
                    add(l, -0.18, -0.34, 0.37, 0.31, -0.4);

                    for (int i = 0; i < 7; i++) {
                        int n = 660 + i * 5;
                        add(
                            w,
                            0.02 + this.j(n, 0.05),
                            -0.5 + i * 0.168 + this.j(n + 1, 0.041),
                            0.34 + this.j(n + 2, 0.115),
                            0.044 + this.j(n + 3, 0.018),
                            this.j(n + 4, 0.37)
                        );
                    }
                    break;
                case 13:
                    for (int i = 0; i < 10; i++) {
                        double x = -0.73 + i * 0.161;
                        int n = 710 + 5 * i;
                        add(l, x, -0.34 + 0.87 * x * x + this.j(n, 0.029), 0.083 + this.j(n + 1, 0.013), 0.074 + this.j(n + 2, 0.015), 0.38 * x);
                    }
                    break;
                case 14:
                    add(l, -0.57, -0.01, 0.31, 0.71, -0.08);
                    add(l, -0.39, 0.33, 0.31, 0.29, 0.52);

                    for (int i = 0; i < 48; i++) {
                        int n = 780 + i * 5;
                        add(l, 0.04 + this.j(n, 0.28), this.j(n + 1, 0.64), 0.034 + this.j(n + 2, 0.014), 0.025 + this.j(n + 3, 0.01), this.j(n + 4, 3.0));
                    }
                    break;
                default:
                    throw new AssertionError(profile);
            }

            this.land = l.toArray(IslandProfiles.Feature[]::new);
            this.cuts = w.toArray(IslandProfiles.Feature[]::new);
            if (coverage != 1.0 || spacing != 1.0) {
                double area = Double.isFinite(coverage) ? Math.clamp(coverage, 0.65, 1.35) : 1.0;
                double offset = Double.isFinite(spacing) ? Math.clamp(spacing, 0.75, 1.25) : 1.0;
                transform(this.land, Math.sqrt(area), offset);
                transform(this.cuts, Math.sqrt(2.0 - area), offset);
            }
        } else {
            throw new IllegalArgumentException("profile " + profile);
        }
    }

    private static void transform(IslandProfiles.Feature[] features, double radius, double spacing) {
        for (int i = 0; i < features.length; i++) {
            IslandProfiles.Feature f = features[i];
            features[i] = new IslandProfiles.Feature(f.x * spacing, f.z * spacing, f.a * radius, f.b * radius, f.c, f.s, f.width * radius, f.gl, f.gz);
        }
    }

    private void archipelago(List<IslandProfiles.Feature> land) {
        int wanted = 4 + (int)(TerrainNoise.unit(TerrainNoise.mix(this.regionalSeed + 1390L)) * 4.0);
        double[] x = new double[wanted];
        double[] z = new double[wanted];
        int groups = 0;

        for (int turn = 0; turn < 96 && groups < wanted; turn++) {
            double xx = this.j(1400 + turn * 2, 0.76);
            double zz = this.j(1401 + turn * 2, 0.76);
            if (!(xx * xx + zz * zz > 0.67)) {
                boolean ok = true;

                for (int b = 0; b < groups; b++) {
                    double dx = xx - x[b];
                    double dz = zz - z[b];
                    if (dx * dx + dz * dz < 0.145) {
                        ok = false;
                        break;
                    }
                }

                if (ok) {
                    x[groups] = xx;
                    z[groups] = zz;
                    groups++;
                }
            }
        }

        if (groups == 0) {
            groups = 1;
        }

        for (int i = 0; i < groups; i++) {
            int n = 1700 + 40 * i;
            int count = 3 + (int)(4.0 * TerrainNoise.unit(TerrainNoise.mix(this.regionalSeed + n)));
            double strike = this.j(n + 1, Math.PI);
            double elongation = 0.78 + this.j(n + 2, 0.24);

            for (int k = 0; k < count; k++) {
                int f = n + 4 + 5 * k;
                double angle = k * 2.399963 + this.j(f, 0.48);
                double radius = k == 0 ? 0.0 : 0.165 + this.j(f + 1, 0.076);
                double u = radius * Math.cos(angle);
                double v = radius * Math.sin(angle) * elongation;
                add(
                    land,
                    x[i] + u * Math.cos(strike) - v * Math.sin(strike),
                    z[i] + u * Math.sin(strike) + v * Math.cos(strike),
                    0.085 + this.j(f + 2, 0.032),
                    0.054 + this.j(f + 3, 0.021),
                    strike + this.j(f + 4, 1.3)
                );
            }
        }
    }

    private double j(int salt, double amount) {
        return TerrainNoise.signed(TerrainNoise.mix(this.regionalSeed + salt)) * amount;
    }

    private static void add(List<IslandProfiles.Feature> items, double x, double z, double a, double b, double angle) {
        items.add(IslandProfiles.Feature.ellipse(x, z, a, b, angle));
    }

    private static double bend(double t, double noise) {
        return t * (1.0 + (0.22 + 0.06 * noise) * TerrainNoise.smoother(0.6, 0.9, Math.abs(t)));
    }

    private double warpU(double x, double z) {
        return this.warp * (0.031 * TerrainNoise.simplex(this.seed + 71251L, x, z, 3100.0) + 0.012 * TerrainNoise.simplex(this.seed + 71252L, x, z, 740.0));
    }

    private double warpV(double x, double z) {
        return this.warp * (0.031 * TerrainNoise.simplex(this.seed + 71253L, x, z, 2800.0) + 0.012 * TerrainNoise.simplex(this.seed + 71254L, x, z, 810.0));
    }

    List<IslandProfiles.Lagoon> lagoons() {
        if (this.profile != 10) {
            return List.of();
        }

        ArrayList<IslandProfiles.Lagoon> out = new ArrayList<>(this.land.length);

        for (IslandProfiles.Feature f : this.land) {
            double nx = f.x * this.cos - f.z * this.sin;
            double nz = f.x * this.sin + f.z * this.cos;

            for (int k = 0; k < 8; k++) {
                double x = this.centerX + nx * 15360.0;
                double z = this.centerZ + nz * 15360.0;
                double noise = TerrainNoise.simplex(this.seed + 71261L, x, z, 3900.0);
                double xx = bend(nx, noise);
                double zz = bend(nz, -noise);
                double du = xx * this.cos + zz * this.sin + this.warpU(x, z) - f.x;
                double dv = zz * this.cos - xx * this.sin + this.warpV(x, z) - f.z;
                nx -= 0.55 * (du * this.cos - dv * this.sin);
                nz -= 0.55 * (du * this.sin + dv * this.cos);
            }

            if (!(Math.max(Math.abs(nx), Math.abs(nz)) >= 0.91)) {
                out.add(new IslandProfiles.Lagoon(this.centerX + nx * 15360.0, this.centerZ + nz * 15360.0, (f.a + f.b) * 0.5 * 15360.0));
            }
        }

        return out;
    }

    double inland(double x, double z) {
        double nx = (x - this.centerX) / 15360.0;
        double nz = (z - this.centerZ) / 15360.0;
        double border = 1.0 - Math.max(Math.abs(nx), Math.abs(nz));
        if (border <= 0.085) {
            return -0.22;
        }

        double midBend = TerrainNoise.simplex(this.seed + 71261L, x, z, 3900.0);
        double xx = bend(nx, midBend);
        double zz = bend(nz, -midBend);
        double u = xx * this.cos + zz * this.sin + this.warpU(x, z);
        double v = zz * this.cos - xx * this.sin + this.warpV(x, z);
        double out = -0.22;

        for (IslandProfiles.Feature f : this.land) {
            out = Math.max(out, f.score(u, v));
        }

        for (IslandProfiles.Feature f : this.cuts) {
            out = Math.min(out, -f.score(u, v));
        }

        if (this.profile == 11) {
            double axis = 0.14 * Math.sin(3.2 * v + this.j(842, Math.PI)) + 0.045 * Math.sin(9.0 * v + this.j(843, Math.PI));
            double slit = Math.abs(u - axis) - (0.067 + 0.019 * Math.sin(13.0 * v + this.j(844, Math.PI)));
            out = Math.min(out, slit + Math.clamp((v - 0.39) * 0.9, 0.0, 0.18));
        }

        if (Math.abs(out) < 0.08 && this.coastRoughness > 0.0) {
            double coast = 0.0076 * TerrainNoise.simplex(this.seed + 71265L, x, z, 348.0) + 0.0023 * TerrainNoise.simplex(this.seed + 71266L, x, z, 121.0);
            out += this.coastRoughness * coast * (1.0 - TerrainNoise.smoother(0.03, 0.08, Math.abs(out)));
        }

        if (Math.abs(x - 6500.0) < 1800.0 && Math.abs(z - 10400.0) < 1800.0) {
            double r = Math.hypot(x - 6500.0, z - 10400.0);
            double promontory = 0.011 * TerrainNoise.simplex(this.seed + 71262L, x, z, 350.0) + 0.005 * TerrainNoise.simplex(this.seed + 71263L, x, z, 127.0);
            out = Math.max(out, Math.max(-0.22, 0.066 + promontory - r / 5400.0));
        }

        double inset = 0.167 + 0.047 * midBend + 0.024 * TerrainNoise.simplex(this.seed + 71264L, x, z, 950.0);
        double envelope = Math.min(0.35, 1.8 * (border - inset));
        double blend = TerrainNoise.smoother(0.085, 0.178, border);
        return TerrainNoise.lerp(-0.22, Math.min(out, envelope), blend);
    }

    private record Feature(double x, double z, double a, double b, double c, double s, double width, double gl, double gz) {
        static IslandProfiles.Feature ellipse(double x, double z, double a, double b, double angle) {
            return new IslandProfiles.Feature(x, z, a, b, Math.cos(angle), Math.sin(angle), 0.0, 0.0, 0.0);
        }

        static IslandProfiles.Feature ring(double x, double z, double r, double angle) {
            double tilt = angle * 0.71;
            return new IslandProfiles.Feature(x, z, r * 1.12, r * 0.88, Math.cos(tilt), Math.sin(tilt), 0.024, Math.cos(angle), Math.sin(angle));
        }

        double score(double xx, double zz) {
            double dx = xx - this.x;
            double dz = zz - this.z;
            double radius = Math.max(this.a, this.b);
            double cutoff = radius * (1.0 + (0.22 + this.width) / Math.min(this.a, this.b));
            if (!(Math.abs(dx) >= cutoff) && !(Math.abs(dz) >= cutoff)) {
                double d = 1.0 - Math.hypot((dx * this.c + dz * this.s) / this.a, (dz * this.c - dx * this.s) / this.b);
                if (this.width == 0.0) {
                    return Math.max(-0.22, d * Math.min(this.a, this.b));
                }

                double notch = (dx * this.gl + dz * this.gz) / this.a - 0.79;
                return Math.max(-0.22, Math.min(this.width - Math.abs(d) * this.a, -notch * 0.16));
            } else {
                return -0.22;
            }
        }
    }

    record Lagoon(double x, double z, double radius) {
    }
}
