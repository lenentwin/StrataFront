package dev.stratafront.terrain;

record RiverDelta(double mouthX, double mouthZ, double dx, double dz, double scale, double length, double halfWidth, long seed) {
    static RiverDelta survey(Island island, RiverReach river, double scale) {
        return survey(island, river, scale, false);
    }

    static RiverDelta survey(Island island, RiverReach river, double scale, boolean v3) {
        double minMouthW = v3 ? 18.0 : 32.0;
        double minFlow = v3 ? 55.0 : 80.0;
        if (!(river.water(1.0) >= 64.0) && !(river.width(1.0) * scale < minMouthW) && !(river.flow < minFlow)) {
            double low = river.start();
            double high = 1.0;
            if (!(inland(island, river, low) <= 0.0) && !(inland(island, river, high) >= 0.0)) {
                for (int i = 0; i < 16; i++) {
                    double mid = (low + high) / 2.0;
                    if (inland(island, river, mid) > 0.0) {
                        low = mid;
                    } else {
                        high = mid;
                    }
                }

                double x = river.x(low);
                double z = river.z(low);
                double tx = river.directionX(low);
                double tz = river.directionZ(low);
                double speed = Math.hypot(tx, tz);
                double width = river.width(low) * scale;
                if (!(speed < 1.0E-5) && !(width < minMouthW) && !(river.tunnel(low) > 0.01) && !(river.water(low) >= 64.0)) {
                    double dx = tx / speed;
                    double dz = tz / speed;
                    long mouthSeed = v3
                        ? TerrainNoise.hash(island.seed ^ 0x2F6E2B15D3A7L, Math.round(x * 16.0), Math.round(z * 16.0))
                        : island.seed + 1597L;
                    // v3: selective delta formation (skip steep rocky mouths so they stay estuaries) and shelf-aware 3-6W length.
                    if (v3 && TerrainNoise.unit(TerrainNoise.mix(mouthSeed + 91L)) > 0.72) {
                        return null;
                    }
                    double maxLength = v3 ? Math.clamp(width * TerrainNoise.lerp(3.0, 5.2, TerrainNoise.unit(TerrainNoise.mix(mouthSeed + 5L))), 90.0, 320.0) : Math.min(140.0, width * 1.15);
                    double length = maxLength;
                    if (v3) {
                        // Measure actual shallow shelf distance offshore and shorten delta length if deep water starts close.
                        double validShelf = 0.0;
                        for (int step = 1; step <= 8; step++) {
                            double probe = step * maxLength / 8.0;
                            double sx = island.originX + x + dx * probe / scale;
                            double sz = island.originZ + z + dz * probe / scale;
                            double h = island.height(sx, sz);
                            if (h >= 63.0 || h < 53.0) {
                                break;
                            }
                            validShelf = probe;
                        }
                        if (validShelf < Math.max(48.0, width * 1.2)) {
                            return null;
                        }
                        length = Math.min(maxLength, validShelf);
                    }

                    for (int i = -3; i <= 8; i++) {
                        if (i != 0) {
                            double along = i * length / 8.0;
                            double sx = island.originX + x - dx * along / scale;
                            double sz = island.originZ + z - dz * along / scale;
                            double h = island.height(sx, sz);
                            if (i < 0 && (h >= 63.0 || island.inlandAt(sx, sz) >= 0.0)) {
                                return null;
                            }

                            if (i > 0 && (h <= 63.0 || h > 66.0 + along * (v3 ? 0.12 : 0.16))) {
                                return null;
                            }
                        }
                    }

                    return new RiverDelta(x, z, dx, dz, scale, length, width * (v3 ? TerrainNoise.lerp(0.24, 0.36, TerrainNoise.unit(TerrainNoise.mix(mouthSeed + 17L))) : 0.31), mouthSeed);
                } else {
                    return null;
                }
            } else {
                return null;
            }
        } else {
            return null;
        }
    }

    private static double inland(Island island, RiverReach river, double t) {
        return island.inlandAt(island.originX + river.x(t), island.originZ + river.z(t));
    }

    double adaptFanBed(double x, double z, double distance, double head, double raw, double cut, double variation) {
        if (!(variation <= 0.0) && !(distance <= 0.72) && !(distance >= 1.04)) {
            double rx = (x - this.mouthX) * this.scale;
            double rz = (z - this.mouthZ) * this.scale;
            double u = -(rx * this.dx + rz * this.dz) / this.length;
            if (!(u <= -0.58) && !(u >= 0.57)) {
                double old = raw - cut;
                double h0 = Math.floor(head + 1.0E-8);
                if (old > h0 - 2.65) {
                    return cut;
                }

                double side = Math.signum(rz * this.dx - rx * this.dz);
                double envelope = TerrainNoise.smoother(0.72, 0.83, distance)
                    * (1.0 - TerrainNoise.smoother(0.9, 1.04, distance))
                    * TerrainNoise.smoother(-0.58, -0.29, u)
                    * (1.0 - TerrainNoise.smoother(0.17, 0.57, u));
                double lobes = 0.72 * TerrainNoise.simplex(this.seed + (side < 0.0 ? 143 : 151), x * this.scale, z * this.scale, 47.0)
                    + 0.28 * TerrainNoise.simplex(this.seed + 163L, x * this.scale, z * this.scale, 19.0);
                double delta = 1.48 * variation * envelope * lobes;
                double next = Math.min(h0 - 2.58, old + delta);
                return Math.max(0.0, raw - Math.min(raw, next));
            } else {
                return cut;
            }
        } else {
            return cut;
        }
    }

    double flare(double x, double z) {
        return this.flare(x, z, false);
    }

    double flare(double x, double z, boolean organic) {
        double rx = (x - this.mouthX) * this.scale;
        double rz = (z - this.mouthZ) * this.scale;
        double u = -(rx * this.dx + rz * this.dz) / this.length;
        if (!(u <= -0.6) && !(u >= 1.25)) {
            double bell = u >= 0.0 ? 1.0 - TerrainNoise.smoother(0.0, 1.25, u) : 1.0 - TerrainNoise.smoother(0.0, 0.6, -u);
            double wave = 0.1 * TerrainNoise.simplex(this.seed + 7L, x, z, 64.0);
            if (organic) {
                wave += 0.065 * TerrainNoise.simplex(this.seed + 19L, x * this.scale, z * this.scale, 28.0)
                    + 0.025 * TerrainNoise.simplex(this.seed + 23L, x * this.scale, z * this.scale, 11.0);
            }
            return 1.0 + 0.3 * bell * bell * (1.0 + wave);
        } else {
            return 1.0;
        }
    }

    double deposit(double x, double z, double bed, double distance) {
        return this.deposit(x, z, bed, distance, false);
    }

    double deposit(double x, double z, double bed, double distance, boolean organic) {
        double rx = (x - this.mouthX) * this.scale;
        double rz = (z - this.mouthZ) * this.scale;
        double u = -(rx * this.dx + rz * this.dz) / this.length;
        if (!(u <= -0.65) && !(u >= 1.15)) {
            double wx = x * this.scale;
            double wz = z * this.scale;
            double basinEnv = u >= 0.0 ? 1.0 - TerrainNoise.smoother(0.15, 1.15, u) : 1.0 - TerrainNoise.smoother(0.0, 0.65, -u);
            double grain = TerrainNoise.simplex(this.seed + 11L, x, z, 32.0);
            double fine = TerrainNoise.simplex(this.seed + 13L, x, z, 15.0);
            double micro = organic ? TerrainNoise.simplex(this.seed + 31L, wx, wz, 14.0) : 0.0;
            double sideSigned = rz * this.dx - rx * this.dz;
            double shaped = bed;
            double grooveCenter = 0.57;
            double grooveDepth = -4.8;
            if (organic) {
                grooveCenter += 0.04 * TerrainNoise.simplex(this.seed + 37L, wx, wz, 46.0);
                double asym = TerrainNoise.simplex(this.seed + 41L, wx, wz, 82.0);
                grooveDepth -= 0.32 * Math.signum(sideSigned) * asym;
            }
            double channelGroove = Math.exp(-Math.pow((distance - grooveCenter) / 0.15, 2.0));
            double basinTarget = TerrainNoise.lerp(-3.2, grooveDepth, channelGroove) + 0.45 * grain + 0.12 * micro;
            if (shaped < basinTarget) {
                shaped = TerrainNoise.lerp(shaped, basinTarget, basinEnv * 0.72);
            }

            double outerBand = TerrainNoise.smoother(0.66, 0.82, distance) * (1.0 - TerrainNoise.smoother(0.92, 1.02, distance));
            if (outerBand > 0.0) {
                double flatStrength = basinEnv * outerBand * (0.72 + 0.28 * TerrainNoise.smoother(-0.35, 0.55, grain + 0.2 * micro));
                double flatTarget = Math.min(-0.95, -1.55 + 0.55 * grain + 0.25 * fine + 0.10 * micro);
                if (shaped < flatTarget) {
                    shaped = TerrainNoise.lerp(shaped, flatTarget, flatStrength * 0.85);
                }
            }

            double innerMask = 1.0 - TerrainNoise.smoother(0.42, 0.56, distance);
            if (innerMask > 0.0) {
                double lateral = sideSigned / this.halfWidth;
                double drift = 0.38 * TerrainNoise.simplex(this.seed, x, z, 46.0);
                double edge = Math.abs(lateral + drift) + 0.14 * TerrainNoise.simplex(this.seed + 1L, x, z, 18.0);
                double uWarp = organic
                    ? 0.10 * TerrainNoise.simplex(this.seed + 43L, wx, wz, 42.0) + 0.03 * micro
                    : 0.0;
                double edgeWarp = organic
                    ? edge + 0.14 * TerrainNoise.simplex(this.seed + 47L, wx, wz, 28.0) + 0.05 * micro
                    : edge;
                if (u > 0.0 && u < 1.0) {
                    double longitudinal = (u + uWarp - 0.5) * 2.0;
                    // Tapered teardrop outline instead of a pure oval when organic mode is enabled.
                    double taper = organic ? (0.86 + Math.max(0.0, u + uWarp) * 0.56 - 0.14 * Math.max(0.0, 0.35 - u)) : (0.83 + u * 0.48);
                    double radius = Math.hypot(longitudinal, Math.max(0.0, edgeWarp) * taper);
                    double bar = 1.0 - TerrainNoise.smoother(0.18, 1.0, radius);
                    if (bar > 0.0) {
                        double crest = 1.5 + 0.9 * TerrainNoise.simplex(this.seed + 2L, x, z, 29.0) + 0.14 * micro;
                        double islandY = TerrainNoise.lerp(shaped, crest, 1.0 - (1.0 - bar) * (1.0 - bar));
                        shaped = TerrainNoise.lerp(shaped, islandY, innerMask);
                    }

                    double collar = (1.0 - TerrainNoise.smoother(0.7, 1.32, radius)) * TerrainNoise.smoother(0.45, 0.88, radius);
                    if (collar > 0.0 && shaped < -1.15) {
                        double collarTarget = -1.35 + 0.35 * fine + 0.12 * micro;
                        shaped = TerrainNoise.lerp(shaped, Math.max(shaped, collarTarget), collar * innerMask * 0.8);
                    }
                }

                if (u > -0.34 && u < 0.28) {
                    double tailU = (u + uWarp * 0.65 + 0.04) / 0.3;
                    double tailR = Math.hypot(tailU, Math.max(0.0, edgeWarp) * 1.05);
                    double tail = 1.0 - TerrainNoise.smoother(0.15, 1.0, tailR);
                    if (tail > 0.0) {
                        double tailTarget = Math.min(-1.25, -1.65 + 0.35 * grain + 0.2 * fine + 0.10 * micro);
                        if (shaped < tailTarget) {
                            shaped = TerrainNoise.lerp(shaped, tailTarget, tail * innerMask * 0.78);
                        }
                    }
                }
            }

            if (u < 0.04 && u > -0.58) {
                double fanU = 1.0 - TerrainNoise.smoother(0.0, 0.58, Math.max(0.0, -u));
                double fanLat = 1.0 - TerrainNoise.smoother(0.55, 1.02, distance);
                double fan = fanU * fanLat * (1.0 - 0.55 * channelGroove);
                double fanTarget = Math.min(-2.55, -2.85 + 0.4 * grain + 0.12 * micro);
                if (fan > 0.0 && shaped < fanTarget) {
                    shaped = TerrainNoise.lerp(shaped, fanTarget, fan * 0.65);
                }
            }

            return shaped;
        } else {
            return bed;
        }
    }
}
