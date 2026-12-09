package dev.stratafront.terrain;

import static dev.stratafront.terrain.TerrainNoise.*;
import static dev.stratafront.terrain.WorldOption.*;

final class Island {
    static final int SIZE = 15_360;
    private static final double LOW_SEA_FLOOR = -46;
    private static final double MAX_SOLID_Y = TerrainEngine.MIN_Y + TerrainEngine.HEIGHT - 32;

    private final double maxSolidY;
    final long seed;
    final int cellX;
    final int cellZ;
    final double originX;
    final double originZ;
    private final double centerX;
    private final double centerZ;
    private final double cosRotation;
    private final double sinRotation;
    private final double radiusX;
    private final double radiusZ;
    private final double erosion;
    private final double mountains;
    private final double ridgeStrength;
    final long worldSeed;
    private final double relief;
    private final double ridgeStretch;
    private final double peakShape;
    private final double landFill;
    private final double scale;
    private final double heterogeneity;
    private final double boundaryWarp;
    private final double foothills;
    private final double slopeComplexity;
    private final double plainsMicrorelief;
    private final double detailScale;
    private final double verticalScale, coastShelf, coastRoughness, coastApron;
    private final double plainsWaveScale, plainsBroadWeight, plainsRollWeight, plainsFloor;
    private final double massifVariation, cliffFrequency, cliffHeight, shelfSize, shelfHeight, shelfFrequency;
    private final double gorgeDepth, gorgeWidth, spurStrength, terrainDetail;
    private final double ridgeGapDepth;
    private final double ridgeGapHalfWidth;
    private final double[] ridgeBreaks;
    private final double coastalPlateauMax;
    private final RidgeSpec[] ridges;
    private final MountainRift[] rifts;

    private record RidgeSpec(double offX, double offZ, double cos, double sin,
                             double strength, double widthScale, double stretch,
                             double halfSpan, boolean coastal, long salt) {}

    private record MountainRift(double cx, double cz, double cos, double sin,
                                double halfLength, double halfWidth, double depth, long salt) {}

    Island(long worldSeed, int cellX, int cellZ, TerrainSettings settings) {
        this(worldSeed, cellX, cellZ, settings, TerrainEngine.DEFAULT_BOUNDS);
    }

    Island(long worldSeed, int cellX, int cellZ, TerrainSettings settings, WorldBounds bounds) {
        this.maxSolidY = Math.max(bounds.seaLevel() + 32, bounds.maxY() - 32);
        this.cellX = cellX;
        this.cellZ = cellZ;
        this.worldSeed = worldSeed;
        this.originX = (double) cellX * SIZE;
        this.originZ = (double) cellZ * SIZE;
        seed = hash(worldSeed ^ 0x739cfa12L, cellX, cellZ);
        centerX = originX + SIZE * 0.5 + signed(mix(seed + 13)) * 510;
        centerZ = originZ + SIZE * 0.5 + signed(mix(seed + 15)) * 510;
        double rotation = unit(mix(seed + 19)) * (Math.PI * 2);
        cosRotation = Math.cos(rotation);
        sinRotation = Math.sin(rotation);
        radiusX = 5350 + unit(mix(seed + 31)) * 1050;
        radiusZ = 4100 + unit(mix(seed + 35)) * 2050;
        erosion = -Math.expm1(settings.erosion() * (Math.log(0.45) / 0.55));
        mountains = Math.min(settings.mountains(), maxSolidY);
        ridgeStrength = 0.88 + unit(mix(seed + 63)) * 0.13;
        relief = Math.min(settings.landscape().relief(), maxSolidY);
        scale = settings.effectiveScale();
        ridgeGapDepth = clamp(settings.option(RIDGE_GAP_DEPTH), 0, 1);
        int sections = (int) Math.round(clamp(settings.option(RIDGE_SECTIONS), 1, 24));
        double span = radiusX * 1.53;
        double spacing = span / sections;
        ridgeGapHalfWidth = Math.min(spacing * 0.21, settings.option(RIDGE_GAP_WIDTH) / scale * 0.5);
        ridgeBreaks = new double[sections - 1];
        for (int i = 0; i < ridgeBreaks.length; i++) {
            double irregularity = signed(mix(seed + 174 + i)) * spacing * 0.18;
            ridgeBreaks[i] = -span * 0.5 + (i + 1) * spacing + irregularity;
        }
        ridgeStretch = Math.max(1.0 / 1000, settings.landscape().ridgeLength() / scale / 3400);
        peakShape = Math.log(settings.landscape().peakSharpness());
        landFill = Math.min(settings.landscape().landFill(), 1);
        heterogeneity = Math.min(settings.natural().terrainHeterogeneity(), 4);
        boundaryWarp = Math.min(settings.natural().boundaryWarp(), 4);
        foothills = Math.min(settings.natural().foothills(), 4);
        slopeComplexity = Math.min(settings.natural().slopeComplexity(), 4);
        plainsMicrorelief = Math.min(settings.natural().plainsMicrorelief(), 4);
        detailScale = Math.sqrt(scale);
        verticalScale = clamp(settings.option(VERTICAL_SCALE), 0, 6);
        coastShelf = clamp(settings.option(COAST_SHELF_WIDTH), 0.1, 4);
        coastRoughness = clamp(settings.option(COAST_ROUGHNESS), 0, 2.5);
        coastApron = clamp(settings.option(COAST_APRON), 0.15, 3.8);
        coastalPlateauMax = clamp(settings.option(COASTAL_PLATEAU_MAX), 0, 140);
        plainsWaveScale = clamp(settings.option(LOWLAND_WAVE_SCALE), 0.07, 15);
        plainsBroadWeight = clamp(settings.option(LOWLAND_BROAD_WEIGHT), 0, 8);
        plainsRollWeight = clamp(settings.option(LOWLAND_ROLL_WEIGHT), 0, 8);
        plainsFloor = clamp(settings.option(LOWLAND_FLOOR), 0, 480);
        massifVariation = clamp(settings.option(MASSIF_VARIATION), 0, 2);
        cliffFrequency = clamp(settings.option(CLIFF_FREQUENCY), 0, 1);
        cliffHeight = clamp(settings.option(CLIFF_HEIGHT), 0, 350);
        shelfSize = clamp(settings.option(SHELF_SIZE), 0, 3);
        shelfHeight = clamp(settings.option(SHELF_HEIGHT), 0, 170);
        shelfFrequency = clamp(settings.option(SHELF_FREQUENCY), 0, 1);
        gorgeDepth = clamp(settings.option(GORGE_DEPTH), 0, 330);
        gorgeWidth = clamp(settings.option(GORGE_WIDTH), 0.08, 3.5);
        spurStrength = clamp(settings.option(SPUR_STRENGTH), 0, 3);
        terrainDetail = clamp(settings.option(TERRAIN_DETAIL), 0, 4);

        // Multi-ridge island generator (1..4 independent ranges, free to offset or run straight to the sea).
        // Scale individual ridge footprint widths when placing multiple ranges so distinct mountain chains
        // remain separated by wide open plains, forests, meadows, lakes, and valleys instead of merging into one wall.
        int minRidges = (int) Math.round(clamp(settings.option(RIDGE_COUNT_MIN), 1, 4));
        int maxRidges = (int) Math.round(clamp(settings.option(RIDGE_COUNT_MAX), minRidges, 4));
        int count = minRidges + (maxRidges > minRidges
            ? (int) Long.remainderUnsigned(mix(seed + 41L), (maxRidges - minRidges + 1L)) : 0);
        double widthBudget = count == 1 ? 1.0 : 1.0 / Math.pow(count, 0.48);
        ridges = new RidgeSpec[count];
        for (int i = 0; i < count; i++) {
            long rSalt = mix(seed + 1009L * (i + 1));
            double ang;
            double offX;
            double offZ;
            double str;
            double wScale;
            double lScale;
            boolean coastal;
            if (i == 0) {
                ang = signed(mix(rSalt + 1)) * 0.48;
                offX = signed(mix(rSalt + 2)) * radiusX * (count == 1 ? 0.30 : 0.38);
                offZ = signed(mix(rSalt + 3)) * radiusZ * (count == 1 ? 0.36 : 0.46);
                str = 1.0;
                wScale = count == 1 ? 1.0 : widthBudget * 1.02;
                lScale = count == 1 ? 1.0 : lerp(1.0, 0.72, (count - 1) / 3.0);
                coastal = unit(mix(rSalt + 4)) < 0.44;
            } else {
                // Place secondary ridges across diverse island quadrants & coastal margins
                double sector = (i - 1) * (Math.PI * 2.0 / Math.max(1, count - 1))
                    + unit(mix(rSalt + 1)) * 1.15;
                double distFrac = 0.38 + 0.36 * unit(mix(rSalt + 2));
                offX = Math.cos(sector) * radiusX * distFrac;
                offZ = Math.sin(sector) * radiusZ * distFrac;
                ang = sector + Math.PI * 0.5 + signed(mix(rSalt + 3)) * 0.65;
                str = 0.68 + 0.30 * unit(mix(rSalt + 5));
                wScale = widthBudget * (0.52 + 0.26 * unit(mix(rSalt + 6)));
                lScale = 0.46 + 0.34 * unit(mix(rSalt + 7));
                coastal = distFrac > 0.48 || unit(mix(rSalt + 8)) < 0.55;
            }
            double halfSpan = radiusX * (i == 0
                ? (count == 1 ? 1.15 : lerp(1.05, 0.72, (count - 1) / 3.0))
                : 0.38 + 0.28 * lScale);
            ridges[i] = new RidgeSpec(offX, offZ, Math.cos(ang), Math.sin(ang),
                str, wScale, ridgeStretch * lScale, halfSpan, coastal, rSalt);
        }

        // 2-3 dramatic tectonic mountain rifts ("разломы") slicing obliquely across the island's mountain chains
        int riftCount = mountains > 0.01 ? (2 + (int) Long.remainderUnsigned(mix(seed + 777L), 2L)) : 0;
        rifts = new MountainRift[riftCount];
        for (int r = 0; r < riftCount; r++) {
            long fSalt = mix(seed + 4099L * (r + 1));
            RidgeSpec host = ridges[r % ridges.length];
            double along = signed(mix(fSalt + 1)) * host.halfSpan * 0.55;
            double across = signed(mix(fSalt + 2)) * 320.0 * host.widthScale;
            double cx = host.offX + host.cos * along - host.sin * across;
            double cz = host.offZ + host.sin * along + host.cos * across;
            double hostAng = Math.atan2(host.sin, host.cos);
            double ang = hostAng + Math.PI * 0.5 + signed(mix(fSalt + 3)) * 0.62;
            double halfLen = (440.0 + unit(mix(fSalt + 4)) * 520.0) / Math.max(0.5, scale);
            double halfWid = (15.0 + unit(mix(fSalt + 5)) * 18.0) / Math.max(0.5, scale);
            double riftDepth = (110.0 + unit(mix(fSalt + 6)) * 130.0) * Math.min(1.6, mountains);
            rifts[r] = new MountainRift(cx, cz, Math.cos(ang), Math.sin(ang), halfLen, halfWid, riftDepth, fSalt);
        }
    }

    int ridgeCount() {
        return ridges.length;
    }

    record CoastalSample(double drop, double inland) {
        static final CoastalSample NONE = new CoastalSample(0, 1.0);
    }

    /** Single-pass evaluation of coastal plateau drop height and signed inland depth (avoids duplicate simplex work). */
    CoastalSample sampleCoastal(double x, double z) {
        if (coastalPlateauMax < 1.0 || landFill >= 0.99) return CoastalSample.NONE;
        double relativeX = x - centerX;
        double relativeZ = z - centerZ;
        double localX = relativeX * cosRotation + relativeZ * sinRotation;
        double localZ = relativeZ * cosRotation - relativeX * sinRotation;
        double nx = localX / radiusX;
        double nz = localZ / radiusZ;
        double r2 = nx * nx + nz * nz;
        if (r2 > 1.95 || r2 < 0.32) return CoastalSample.NONE;
        double coastX = localX + boundaryWarp * (270 * simplex(seed + 104, localX, localZ, 3250)
            + 82 * simplex(seed + 105, localX, localZ, 930));
        double coastZ = localZ + boundaryWarp * 170 * simplex(seed + 106, localX, localZ, 2460);
        double coastline = 1 + coastRoughness * (simplex(seed + 101, coastX, coastZ, 2710) * 0.19
            + simplex(seed + 102, coastX, coastZ, 870) * 0.075
            + simplex(seed + 103, coastX, coastZ, 262) * 0.017
            + simplex(seed + 109, coastX, coastZ, 135) * 0.0028);
        double inland = coastline - Math.sqrt(r2);
        if (inland < -0.045 || inland > 0.085) return CoastalSample.NONE;
        double province = plateauProvince(coastX, coastZ);
        if (province <= 0.15) return CoastalSample.NONE;
        double lift = coastalPlateauLift(coastX, coastZ, province);
        double drop = (lift + Math.max(0, plainsFloor - TerrainEngine.SEA_LEVEL) * 0.55) * verticalScale;
        return new CoastalSample(drop, inland);
    }

    double coastalCliffDrop(double x, double z) {
        return sampleCoastal(x, z).drop();
    }

    double inlandAt(double x, double z) {
        double relativeX = x - centerX;
        double relativeZ = z - centerZ;
        double localX = relativeX * cosRotation + relativeZ * sinRotation;
        double localZ = relativeZ * cosRotation - relativeX * sinRotation;
        double nx = localX / radiusX;
        double nz = localZ / radiusZ;
        if (nx * nx + nz * nz > 2.25) return -1;
        double coastX = localX + boundaryWarp * (270 * simplex(seed + 104, localX, localZ, 3250)
            + 82 * simplex(seed + 105, localX, localZ, 930));
        double coastZ = localZ + boundaryWarp * 170 * simplex(seed + 106, localX, localZ, 2460);
        double coastline = 1 + coastRoughness * (simplex(seed + 101, coastX, coastZ, 2710) * 0.19
            + simplex(seed + 102, coastX, coastZ, 870) * 0.075
            + simplex(seed + 103, coastX, coastZ, 262) * 0.017
            + simplex(seed + 109, coastX, coastZ, 135) * 0.0028);
        return coastline - Math.sqrt(nx * nx + nz * nz);
    }

    private double plateauProvince(double coastX, double coastZ) {
        if (coastalPlateauMax <= 0.01) return 0;
        double p = simplex(seed + 311, coastX, coastZ, 1920) + 0.30 * simplex(seed + 313, coastX, coastZ, 780);
        return smoother(0.14, 0.46, p);
    }

    private double coastalPlateauLift(double coastX, double coastZ, double province) {
        double variation = 0.62 + 0.38 * smoother(-0.35, 0.55, simplex(seed + 317, coastX, coastZ, 880));
        return coastalPlateauMax * province * variation;
    }

    double resistance(double x, int y, double z, double scale) {
        return TerrainEngine.bedrockResistance(worldSeed, (x - TerrainEngine.ORIGIN_X) * scale, y,
            (z - TerrainEngine.ORIGIN_Z) * scale);
    }

    double height(double x, double z) {
        double relativeX = x - centerX;
        double relativeZ = z - centerZ;
        double localX = relativeX * cosRotation + relativeZ * sinRotation;
        double localZ = relativeZ * cosRotation - relativeX * sinRotation;
        double nx = localX / radiusX;
        double nz = localZ / radiusZ;
        double margin = Math.min(Math.min(x - originX, originX + SIZE - x), Math.min(z - originZ, originZ + SIZE - z));
        double edge = smoother(145, 780, margin);
        double plain = landFill > 0 ? plains(x, z) : TerrainEngine.SEA_LEVEL;
        double floor = lerp(LOW_SEA_FLOOR, plain, landFill);
        if (edge == 0 || nx * nx + nz * nz > 2.25) {
            return floor;
        }

        double distance = Math.sqrt(nx * nx + nz * nz);
        double coastX = localX + boundaryWarp * (270 * simplex(seed + 104, localX, localZ, 3250)
            + 82 * simplex(seed + 105, localX, localZ, 930));
        double coastZ = localZ + boundaryWarp * 170 * simplex(seed + 106, localX, localZ, 2460);
        double coastline = 1 + coastRoughness * (simplex(seed + 101, coastX, coastZ, 2710) * 0.19
            + simplex(seed + 102, coastX, coastZ, 870) * 0.075
            + simplex(seed + 103, coastX, coastZ, 262) * 0.017
            + simplex(seed + 109, coastX, coastZ, 135) * 0.0028);
        double inland = coastline - distance;
        if (inland <= 0) {
            double shelf = lerp(TerrainEngine.SEA_LEVEL, LOW_SEA_FLOOR, smoother(0, 0.18 * coastShelf, -inland));
            double coast = lerp(LOW_SEA_FLOOR, shelf, edge);
            return blendLandFill(floor, coast);
        }

        if (landFill == 0) {
            plain = plains(x, z);
        }
        double uplift = smoother(-0.17, 0.63, simplex(seed + 114, localX, localZ, 2460));
        double lowHills = 16 * simplex(seed + 110, coastX * 0.66, coastZ, 1280)
            + 13 * simplex(seed + 111, coastX, coastZ * 0.76, 459);
        double slopeSwell = smoother(-0.46, 0.58, simplex(seed + 112, coastX, coastZ, 693));
        double groundX = localX * detailScale;
        double groundZ = localZ * detailScale;
        double lowlandDetail = terrainDetail * plainsMicrorelief * (0.32 + 0.68 * slopeSwell)
            * (5.6 * simplex(seed + 115, groundX, groundZ, 142) + 1.5 * simplex(seed + 116, groundX * 0.79, groundZ, 66));
        double province = plateauProvince(coastX, coastZ);
        double plateauLift = province > 0 ? coastalPlateauLift(coastX, coastZ, province) : 0;
        double piedmont = plain + plateauLift + Math.min(relief, 9)
            * (14 + uplift * (18 + 34 * heterogeneity) + lowHills * (0.45 + 0.55 * heterogeneity) + lowlandDetail);
        // Elevated coastal plateaus drop abruptly into dramatic 30-50+ block sea cliffs instead of tapering gently
        double apronWidth = lerp(0.19 * coastApron, 0.016, province);
        double apron = lerp(TerrainEngine.SEA_LEVEL, piedmont, smoother(0, apronWidth, inland));

        double range = 0;
        if (mountains > 0) {
            for (int i = 0; i < ridges.length; i++) {
                RidgeSpec spec = ridges[i];
                double candidate = evaluateRidge(spec, localX, localZ, coastX, coastZ, x, z, inland, apron);
                if (candidate > 0 && i == 0) {
                    candidate *= ridgeConnection(localX - spec.offX, localZ - spec.offZ);
                }
                if (candidate > 0) {
                    range = range == 0 ? candidate : smoothMaximum(range, candidate, 58);
                }
            }
            if (range > 42 && rifts.length > 0) {
                range = applyMountainRifts(localX, localZ, range, apron);
            }
        }
        double height = TerrainEngine.SEA_LEVEL + (apron + range - TerrainEngine.SEA_LEVEL) * verticalScale;
        double summit = Math.min(maxSolidY, 1450 + 550 * Math.max(0, mountains - 1));
        if (height > summit - 125) {
            double excess = height - summit + 125;
            height = summit - 125 + excess / (1 + excess / 195);
        }
        double surface = lerp(LOW_SEA_FLOOR, Math.min(maxSolidY, height), edge);
        return blendLandFill(floor, surface);
    }

    private double blendLandFill(double floor, double surface) {
        double width = 64 * landFill;
        if (width == 0 || surface <= LOW_SEA_FLOOR) {
            return Math.max(floor, surface);
        }
        // A fully filled lowland already sits above the shelf. Fade any blending out offshore
        // before the local island reaches its cell boundary.
        width *= smoother(LOW_SEA_FLOOR, TerrainEngine.SEA_LEVEL, surface);
        return width < 0.001 ? Math.max(floor, surface) : smoothMaximum(floor, surface, width);
    }

    private double plains(double x, double z) {
        double lowlandRelief = Math.min(relief, 3.2);
        double broad = simplex(worldSeed + 901, x, z, 7150 * plainsWaveScale);
        double quiet = lerp(0.14, 1, smoother(-0.49, 0.66, simplex(worldSeed + 903, x, z, 3230)));
        double u = x * 0.936 + z * 0.352;
        double v = z * 0.936 - x * 0.352;
        double warp = 175 * simplex(worldSeed + 905, x, z, 1650);
        double waves = simplex(worldSeed + 902, u * 0.44, v + warp, 1810 * plainsWaveScale);
        double rise = smoother(-0.19, 0.65, simplex(worldSeed + 906, u, v, 610));
        double hollows = smoother(0.03, 0.69, -simplex(worldSeed + 907, u * 0.62, v + warp, 435));
        double swale = 1 - smoother(0.10, 0.39, Math.abs(simplex(worldSeed + 908, u * 0.36, v + warp, 281)));
        double oldChannel = swale * smoother(-0.37, 0.42, -waves) * (1 - rise);
        double floor = plainsFloor + lowlandRelief * (12 * broad * plainsBroadWeight + 8.5 * waves * plainsRollWeight
            + heterogeneity * quiet * (11 * rise - 7 * hollows - 3.4 * oldChannel));
        double micro = plainsMicrorelief * terrainDetail * (0.40 + 0.60 * quiet)
            * (2.65 * simplex(worldSeed + 909, u * detailScale, v * detailScale, 143)
                + 0.82 * simplex(worldSeed + 910, u * detailScale, v * detailScale, 53));
        return smoothMaximum(floor, TerrainEngine.SEA_LEVEL + 5.2 + 0.72 * waves, 8) + lowlandRelief * micro;
    }

    private double evaluateRidge(RidgeSpec spec, double localX, double localZ, double warpX, double warpZ,
                                 double x, double z, double inland, double apron) {
        // Coastal-reaching ridges can run almost right up to the ocean edge (dramatic coastal mountains & fjords)
        double interior = spec.coastal ? smoother(0.008, 0.14, inland) : smoother(0.05, 0.28, inland);
        if (interior == 0) {
            return 0;
        }
        double dx = localX - spec.offX;
        double dz = localZ - spec.offZ;
        double rx = dx * spec.cos + dz * spec.sin;
        double rz = dz * spec.cos - dx * spec.sin;
        double endTaper = 1 - smoother(spec.halfSpan * 0.72, spec.halfSpan * 1.18, Math.abs(rx));
        if (endTaper <= 0) {
            return 0;
        }
        long rs = spec.salt;
        // A folded backbone controls crest continuity. Branches leave the same backbone, rise
        // through a saddle and taper away, so broad ridges survive variation at shorter wavelengths.
        double along = rx / Math.max(1e-3, spec.stretch);
        double crest = 1120 * simplex(rs + 120, along, 410, 4510)
            + 380 * simplex(rs + 121, along, 1270, 1970)
            + 145 * heterogeneity * simplex(rs + 125, along, 270, 760)
            + 78 * simplex(rs + 181, warpX, warpZ, 360)
            + 28 * simplex(rs + 182, warpX, warpZ, 128);
        double crestOffset = rz - crest;
        if (Math.abs(crestOffset) > 4400 * spec.widthScale + 2200) {
            return 0;
        }
        double asymmetry = simplex(rs + 132, along, crest * 0.45, 2960);
        double mass = simplex(rs + 122, along, 170, 3260);
        double insideWidth = lerp(1080, 1680, smoother(0.10, 0.65, inland)) * spec.widthScale;
        double width = clamp(insideWidth * (1 + 0.19 * mass + 0.24 * asymmetry * Math.tanh(crestOffset / 360))
            * lerp(1, 0.78, erosion) * Math.exp(-0.39 * peakShape), 36, SIZE * 0.66);
        double province = simplex(rs + 151, warpX, warpZ, 2900);
        double needles = smoother(0.06, 0.53, province) * smoother(0.25, 0.77,
            0.5 + 0.5 * simplex(rs + 152, warpX, warpZ, 820));
        double rolling = 1 - smoother(-0.49, -0.02, province);
        double localSharpness = clamp(massifVariation * (needles - rolling * 0.55), -0.8, 1);
        double ridge = ridgeProfile(crestOffset, width * (1 - 0.25 * localSharpness));
        ridge = Math.pow(ridge, 1 + localSharpness * 0.85);
        double elevation = 715 + 880 * smoother(-0.49, 0.59, mass + 0.30);
        double backbone = ridge * elevation;

        double branch = smoother(-0.32, 0.67, simplex(rs + 126, along, 2530, 1810));
        double branchOffset = crestOffset - (420 + 1860 * branch) * spec.widthScale * (0.52 + 0.52 * asymmetry);
        double wing = spurStrength * ridgeProfile(branchOffset, (450 + width * 0.43)) * branch * (385 + 248 * mass);
        double backBranch = smoother(-0.12, 0.72, simplex(rs + 127, along, -1240, 2260));
        double backOffset = crestOffset + (490 + 1380 * backBranch) * spec.widthScale * (0.84 - 0.39 * asymmetry);
        double shoulder = spurStrength * ridgeProfile(backOffset, (540 + width * 0.38)) * backBranch * (420 - 162 * mass);
        double foothillMask = 1 - smoother(width * 0.62, width * 0.96 + 2190 * spec.widthScale, Math.abs(crestOffset));
        double foreland = smoother(-0.42, 0.64, simplex(rs + 133, warpX * 0.71, warpZ, 1180));
        double hillRise = foothills * foothillMask * (1 - 0.78 * ridge) * (12 + 96 * foreland);
        double upland = smoothMaximum(smoothMaximum(backbone, wing, 45), shoulder, 35) + hillRise;
        // Tiny positive tails from smooth maxima must fade with their parent range.
        upland *= (1 - smoother(width * 0.87 + 1500 * spec.widthScale, width * 0.96 + 2490 * spec.widthScale, Math.abs(crestOffset))) * endTaper;

        double base = upland * mountains * ridgeStrength * spec.strength * interior;
        double activeSlope = slopeComplexity * smoother(36, 370, base);
        if (activeSlope == 0) {
            return base;
        }
        double worldX = (x - TerrainEngine.ORIGIN_X) * scale;
        double worldZ = (z - TerrainEngine.ORIGIN_Z) * scale;
        double rock = TerrainEngine.bedrockResistance(worldSeed, worldX, apron + base, worldZ);
        double moisture = 0.48 + 0.38 * simplex(seed + 138, warpX, warpZ, 1052);
        double ribs = 1 - smoother(0.07, 0.44, Math.abs(simplex(seed + 123, warpX, warpZ * 0.69, 299)));
        double incision = 1 - smoother(0.12, 0.52, Math.abs(simplex(seed + 124, warpX, warpZ * 0.40, 236)));
        double glacial = smoother(0.38, 0.74, moisture) * smoother(623, 1190, apron + base)
            * smoother(0.26, 0.72, incision);
        double ledges = simplex(seed + 139, warpX, warpZ, 107) + 0.32 * simplex(seed + 141, localX, localZ, 47);
        // Break up mathematically smooth mountain cones with ridged multifractal aretes, asymmetric spurs, and cirque bowls
        double r1 = 1.0 - Math.abs(simplex(rs + 183, warpX * 0.92, warpZ * 1.08, 175));
        double r2 = 1.0 - Math.abs(simplex(rs + 184, warpX * 1.14, warpZ * 0.86, 68));
        double aretes = (r1 * r1 * 32.0 + r2 * r2 * 16.0) * terrainDetail * smoother(65, 340, base);
        double cirque = smoother(0.30, 0.78, simplex(rs + 185, warpX, warpZ, 295))
            * smoother(110, 390, base) * (1.0 - 0.55 * rock) * 44.0;
        double crag = rock * (ribs * 52 + terrainDetail * ledges * 26) + aretes;
        double scour = ((1 - rock) * (14 + 91 * erosion) * moisture + 36 * glacial) * incision + cirque;
        double talus = (1 - rock) * erosion * 27 * ribs * (1 - smoother(160, 510, base));
        double shaped = base + activeSlope * (crag - scour + talus);
        double uplands = smoother(115, 370, base);
        // Fault scarps cross the ridge on oblique, warped planes. The exposed side is steep,
        // with a broad foot that merges with the rest of the massif.
        double fault = simplex(seed + 153, warpX * 0.72 + warpZ * 0.36, warpZ * 1.49, 340);
        double fracture = simplex(seed + 154, warpX, warpZ, 96) * 0.11;
        double scarp = smoother(-0.022, 0.038, fault + fracture)
            * (1 - smoother(0.19, 0.64, fault)) - 0.22 * smoother(-0.37, -0.022, fault);
        double wallProvince = smoother(1 - 2 * cliffFrequency, 1.28 - 2 * cliffFrequency,
            simplex(seed + 155, warpX, warpZ, 1540) + (rock - 0.54) * 0.9);
        if (cliffFrequency > 0) shaped += uplands * cliffHeight * wallProvince * scarp;

        // Benches occur in massive rock provinces. Each ledge retains a small drainage
        // gradient and is broken by gullies, so neighboring slopes don't follow contour rings.
        if (shelfHeight >= 1 && shelfSize > 0 && shelfFrequency > 0) {
            double benchProvince = smoother(1 - 2 * shelfFrequency, 1.25 - 2 * shelfFrequency,
                simplex(seed + 157, warpX, warpZ, 1720) + 0.10 * ledges);
            double benchSlope = 18 * simplex(seed + 158, warpX, warpZ, 640) + 6 * simplex(seed + 159, warpX, warpZ, 337);
            double levels = (shaped - benchSlope) / shelfHeight;
            double floor = Math.floor(levels);
            double fraction = levels - floor;
            double ledgeWidth = 0.37 * Math.tanh(shelfSize * 1.28);
            double terrace = (floor + lerp(fraction, smoother(ledgeWidth, 1 - ledgeWidth, fraction), 0.96))
                * shelfHeight + benchSlope;
            shaped = lerp(shaped, terrace, uplands * benchProvince * (1 - 0.84 * wallProvince));
        }

        // Narrow tributary gullies deepen toward a structural weakness, without filling
        // neighboring ground. Irregular shoulders and talus remain outside the incision.
        if (gorgeDepth > 0) {
            double line = Math.abs(simplex(seed + 161, warpX * 0.60, warpZ + 0.4 * warpX, 520) + 0.09 * ledges);
            double ravine = 1 - smoother(0.011 * gorgeWidth, 0.17 * gorgeWidth, line);
            double run = smoother(-0.28, 0.43, simplex(seed + 162, warpX, warpZ, 870));
            shaped -= uplands * gorgeDepth * ravine * run * lerp(1, 0.55, rock);
        }
        return Math.max(0, shaped);
    }

    // Each transverse pass crosses the backbone, shoulders and tributary spurs.
    // Warping the pass itself produces an irregular valley instead of an axial cut.
    private double ridgeConnection(double localX, double localZ) {
        if (ridgeBreaks.length == 0 || ridgeGapHalfWidth == 0 || ridgeGapDepth == 0) return 1;
        double warp = 145 * simplex(seed + 172, localZ, 815, 1170)
            + 45 * simplex(seed + 173, localZ, 380, 420);
        double coordinate = localX + warp;
        double nearest = Double.POSITIVE_INFINITY;
        for (double gap : ridgeBreaks) nearest = Math.min(nearest, Math.abs(coordinate - gap));
        double flank = ridgeGapHalfWidth * (2.1 + 0.24 * simplex(seed + 177, localZ, 105, 870));
        return 1 - ridgeGapDepth * (1 - smoother(ridgeGapHalfWidth * 0.66, flank, nearest));
    }

    private double applyMountainRifts(double localX, double localZ, double range, double apron) {
        double mountainMask = smoother(42, 130, range);
        if (mountainMask <= 0) return range;
        double maxCut = 0;
        for (MountainRift rift : rifts) {
            double dx = localX - rift.cx;
            double dz = localZ - rift.cz;
            double along = dx * rift.cos + dz * rift.sin;
            if (Math.abs(along) > rift.halfLength * 1.25) continue;
            double across = dz * rift.cos - dx * rift.sin;
            // Jagged multi-octave tectonic fracture path so the chasm zig-zags naturally through rock
            double kink = 92 * simplex(rift.salt + 11, along, 17, 390)
                + 34 * simplex(rift.salt + 12, along, 89, 132)
                + 11 * simplex(rift.salt + 13, along, 5, 44);
            double dist = Math.abs(across - kink);
            double localHalfW = rift.halfWidth * (0.78 + 0.44 * (0.5 + 0.5 * simplex(rift.salt + 14, along, 41, 165)));
            if (dist > localHalfW * 1.65) continue;
            double endFade = 1 - smoother(rift.halfLength * 0.68, rift.halfLength * 1.18, Math.abs(along));
            if (endFade <= 0) continue;
            double wall = 1 - smoother(localHalfW * 0.22, localHalfW * 1.50, dist);
            // Slight stepped fracture ledges inside the chasm walls
            double wallProfile = Math.pow(wall, 1.30);
            double floorJagged = 1.0 + 0.14 * simplex(rift.salt + 15, localX, localZ, 38);
            double cut = rift.depth * wallProfile * endFade * mountainMask * floorJagged;
            if (cut > maxCut) maxCut = cut;
        }
        if (maxCut <= 0) return range;
        // Never carve below valley apron / sea level so rifts stay dramatic alpine fault chasms
        double minRange = Math.max(0.0, TerrainEngine.SEA_LEVEL + 18.0 - apron);
        return Math.max(minRange, range - maxCut);
    }

    private double ridgeProfile(double offset, double width) {
        double t = Math.abs(offset) / width;
        double rolling = 1 - smoother(0.03, 1, t);
        double acute = 1 - smooth(0, 1, t / 0.63);
        return lerp(rolling * rolling, acute, clamp(0.25 + peakShape * 0.18, 0, 0.92));
    }
}
