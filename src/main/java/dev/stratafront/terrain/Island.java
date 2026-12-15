package dev.stratafront.terrain;

import static dev.stratafront.terrain.TerrainNoise.*;
import static dev.stratafront.terrain.WorldOption.*;

final class Island {
    static final int SIZE = 15_360;
    private static final double LOW_SEA_FLOOR = -46;
    private static final double MAX_SOLID_Y = TerrainEngine.MIN_Y + TerrainEngine.HEIGHT - 32;

    private final double maxSolidY;
    private final GlacialValley glacialValley;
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
    private final MountainErosionField mountainField;
    private final double dipCos;
    private final double dipSin;
    private final double oceanRelief;
    private final double resistanceThickness;
    private final VolcanoSpec volcano;
    private static final ThreadLocal<double[]> SAMPLE_SCRATCH = ThreadLocal.withInitial(() -> new double[8]);

    private record RidgeSpec(double offX, double offZ, double cos, double sin,
                             double strength, double widthScale, double stretch,
                             double halfSpan, boolean coastal, long salt) {}

    record MountainRift(double cx, double cz, double cos, double sin,
                        double halfLength, double halfWidth, double depth, long salt) {}

    record VolcanoSpec(double worldX, double worldZ, double radius, double calderaRadius,
                       double baseElevation, double height, double calderaDepth, double notchAngle,
                       boolean active, long salt) {}

    record VolcanoSample(double influence, double calderaMask, double lavaChannel, boolean inCaldera, boolean active, int fluidY) {
        static final VolcanoSample NONE = new VolcanoSample(0.0, 0.0, 0.0, false, false, TerrainEngine.NO_WATER);
    }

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

        // Regional tectonic dip direction (for Dolomite / Cuesta asymmetric cliff faces)
        double dipAngle = unit(mix(seed + 881L)) * (Math.PI * 2.0);
        this.dipCos = Math.cos(dipAngle);
        this.dipSin = Math.sin(dipAngle);
        this.oceanRelief = clamp(settings.option(OCEAN_RELIEF), 0.0, 2.0);
        double configuredStrata = clamp(settings.option(STRATA_THICKNESS), 8, 200);
        this.resistanceThickness = settings.isV2OrLater() && settings.waterWindTracesEnabled()
            ? configuredStrata : RockStrata.LEGACY_THICKNESS;

        // Precompute continent-scale eroded mountain geomorphology (Stream-Power + Thermal + Glacial Cirques)
        if (mountains > 0.001) {
            this.mountainField = new MountainErosionField(
                seed, originX, originZ, erosion, peakShape, scale, this::sampleTectonicUplift,
                settings.isV2OrLater());
        } else {
            this.mountainField = null;
        }

        // Rare monumental tectonic stratovolcano with broad concave skirt, jagged caldera rim & real lava/water crater lake
        double volcanoFreq = clamp(settings.option(VOLCANO_FREQUENCY), 0.0, 1.0);
        if (mountains > 0.05 && volcanoFreq > 0.001 && unit(mix(seed + 911L)) < volcanoFreq) {
            long vSalt = mix(seed + 913L);
            double vAng = unit(mix(vSalt + 1)) * (Math.PI * 2.0);
            double vDist = 0.24 + 0.36 * unit(mix(vSalt + 2));
            double vLocalX = Math.cos(vAng) * radiusX * vDist;
            double vLocalZ = Math.sin(vAng) * radiusZ * vDist;
            double vWorldX = centerX + vLocalX * cosRotation - vLocalZ * sinRotation;
            double vWorldZ = centerZ + vLocalX * sinRotation + vLocalZ * cosRotation;
            double headroom = Math.max(180.0, (maxSolidY - TerrainEngine.SEA_LEVEL - 120.0) / Math.max(0.25, verticalScale));
            // Sample the real base mountain+apron height underneath so the caldera floor & lava lake ALWAYS sit accurately!
            double baseMtn = mountainField != null && !mountainField.isEmpty()
                ? mountainField.sampleUpliftFast(vWorldX, vWorldZ) : 0.0;
            double baseElev = TerrainEngine.SEA_LEVEL + 42.0 + baseMtn * 0.55;
            // Broad Fuji/Etna footprint (radius ~2.2x height) so flanks sweep naturally into the surrounding world!
            double vHeight = clamp((200.0 + unit(mix(vSalt + 5)) * 150.0) * Math.min(1.25, mountains), 130.0, headroom * 0.50);
            double vRadius = clamp((vHeight * 2.45 + unit(mix(vSalt + 3)) * 140.0) / Math.max(0.55, Math.sqrt(scale)), 380.0, 920.0);
            double vCalderaR = vRadius * (0.18 + 0.05 * unit(mix(vSalt + 4)));
            double vCalderaDepth = clamp(vHeight * (0.42 + 0.08 * unit(mix(vSalt + 6))), 68.0, 165.0);
            double vNotch = unit(mix(vSalt + 7)) * (Math.PI * 2.0);
            boolean vActive = unit(mix(vSalt + 8)) < 0.52;
            this.volcano = new VolcanoSpec(vWorldX, vWorldZ, vRadius, vCalderaR, baseElev, vHeight, vCalderaDepth, vNotch, vActive, vSalt);
        } else {
            this.volcano = null;
        }
        glacialValley = landFill == 0 && scale >= 0.25 && mountainField != null && !mountainField.isEmpty()
            ? GlacialValley.survey(this, settings.option(FJORD_FREQUENCY)) : null;
    }

    GlacialValley glacialValley() {
        return glacialValley;
    }

    int ridgeCount() {
        return ridges.length;
    }

    /** Eroded mountain uplift above the lowland/plateau apron (in blocks; 0 outside true mountain ranges). */
    double mountainUplift(double x, double z) {
        if (mountains <= 0.001 || mountainField == null || mountainField.isEmpty()) return 0.0;
        return mountainField.sampleUpliftFast(x, z) * verticalScale;
    }

    /**
     * A dry, post-drainage displacement, never an input to Island.height or runoff routing.
     * Follow the existing erosion field: a shoulder stands above the two flanking gullies
     * measured across the fall line. Broad samples keep the direction stable on rocky slopes.
     * All distances here are in island coordinates; uplift and the return value are blocks.
     */
    double scenicShoulder(double x, double z, double uplift) {
        double envelope = smoother(56, 230, uplift) * smoother(0.25, 1.25, scale);
        if (envelope <= 0 || (massifVariation == 0 && spurStrength == 0)) return 0;

        // Wide groups of high points alternate with lower saddles; no periodic ridge comb.
        double delta = 0;
        if (massifVariation > 0) {
            double massif = simplex(seed + 1831, x, z, 510) * 0.78
                + simplex(seed + 1832, x, z, 215) * 0.22;
            delta = 14 * massifVariation * massif;
        }
        if (spurStrength > 0) {
            double reach = clamp(136 / scale, 48, 116);
            double dx = mountainUplift(x + reach, z) - mountainUplift(x - reach, z);
            double dz = mountainUplift(x, z + reach) - mountainUplift(x, z - reach);
            // A soft normal, not a division by gradient magnitude. Flat plateaus and
            // saddles therefore shrink both cross-slope offsets smoothly to zero.
            double factor = reach / Math.sqrt(dx * dx + dz * dz + 64 * 64);
            double acrossX = -dz * factor, acrossZ = dx * factor;
            double left = mountainUplift(x + acrossX, z + acrossZ);
            double right = mountainUplift(x - acrossX, z - acrossZ);
            double convexity = uplift - (left + right) * 0.5;
            double rib = convexity / Math.sqrt(convexity * convexity + 36 * 36);
            // Lift projecting ribs more than we deepen the neighbouring couloirs.
            delta += 12 * spurStrength * rib * (0.72 + 0.28 * rib);
        }
        return envelope * delta / Math.sqrt(1 + delta * delta / (24 * 24));
    }

    /** Fluvial & glacial couloir incision [0..1] from the continent erosion solver (0 outside mountains). */
    double mountainIncision(double x, double z) {
        if (mountains <= 0.001 || mountainField == null || mountainField.isEmpty()) return 0.0;
        return mountainField.sampleIncisionFast(x, z);
    }

    VolcanoSpec volcano() {
        return volcano;
    }

    double[] riftWorldCenters() {
        double[] out = new double[rifts.length * 2];
        for (int i = 0; i < rifts.length; i++) {
            double lx = rifts[i].cx;
            double lz = rifts[i].cz;
            out[i * 2] = centerX + lx * cosRotation - lz * sinRotation;
            out[i * 2 + 1] = centerZ + lx * sinRotation + lz * cosRotation;
        }
        return out;
    }

    /** Evaluates stratovolcano influence, caldera mask, glowing lava fissure channels, and guaranteed crater fluid level. */
    VolcanoSample sampleVolcano(double x, double z) {
        if (volcano == null) return VolcanoSample.NONE;
        double dx = x - volcano.worldX;
        double dz = z - volcano.worldZ;
        double dist2 = dx * dx + dz * dz;
        double maxR = volcano.radius * 1.32;
        if (dist2 > maxR * maxR) return VolcanoSample.NONE;
        double dist = Math.sqrt(dist2);
        // Organic irregular footprint (2D domain-warped simplex, NEVER periodic sin(5*ang) cupcake pleats!)
        double warpR = 1.0 + 0.16 * simplex(volcano.salt + 21, x, z, volcano.radius * 0.58)
            + 0.06 * simplex(volcano.salt + 22, x, z, volcano.radius * 0.24);
        double r = dist / (volcano.radius * warpR);
        if (r >= 1.24) return VolcanoSample.NONE;

        double inf = 1.0 - smoother(0.18, 1.16, r);
        double calRatio = volcano.calderaRadius / volcano.radius;
        double calderaMask = 1.0 - smoother(calRatio * 0.65, calRatio * 1.18, r);
        // Strictly inside the inner caldera wall (where rim terrain already towers well above fluidY)
        boolean inCaldera = r < calRatio * 0.95;

        // 2 narrow, monotonically downhill winding lava-flow gullies on the outer flanks of active volcanoes
        double ang = Math.atan2(dz, dx);
        double lavaChannel = lavaChannelMask(r, dist, ang, calRatio);

        int fluidY = TerrainEngine.NO_WATER;
        if (inCaldera) {
            // Caldera floor sits at baseElevation + height - calderaDepth; fluid fills 20-26 blocks above floor,
            // staying strictly below the lowest point of the 360-degree watertight caldera rim & breach saddle!
            double floorUnscaled = volcano.baseElevation + volcano.height - volcano.calderaDepth;
            double fluidUnscaled = floorUnscaled + volcanoFluidRise();
            fluidY = (int) Math.floor(TerrainEngine.SEA_LEVEL + (fluidUnscaled - TerrainEngine.SEA_LEVEL) * verticalScale);
        }
        return new VolcanoSample(inf, calderaMask, lavaChannel, inCaldera, volcano.active, fluidY);
    }

    private double volcanoFluidRise() {
        return volcano.active ? 20.0 : 26.0;
    }

    /**
     * Evaluates 2 narrow, monotonically downhill winding lava-flow gullies on the outer flanks
     * of an active stratovolcano (pure radial meander so channels never fold sideways into T-elbows).
     */
    private double lavaChannelMask(double r, double dist, double ang, double calRatio) {
        if (!volcano.active || r <= calRatio * 1.02 || r >= 0.84) return 0.0;
        double startFade = smoother(calRatio * 1.02, calRatio * 1.18, r);
        double endFade = 1.0 - smoother(0.56, 0.84, r);
        double alongFade = startFade * endFade;
        if (alongFade <= 0.001) return 0.0;

        // Narrow natural lava stream (~4..9 world blocks molten core + cooled obsidian/basalt levees)
        double progress = clamp((r - calRatio * 1.04) / Math.max(0.05, 0.80 - calRatio * 1.04), 0.0, 1.0);
        double coreHalfBlocks = lerp(4.8, 2.1, progress);
        double bankHalfBlocks = coreHalfBlocks + lerp(4.0, 2.2, progress);
        double rRaw = dist / volcano.radius;

        double d0 = radialChannelDistBlocks(rRaw, dist, ang, volcano.notchAngle, volcano.salt + 31L);
        double d1 = radialChannelDistBlocks(rRaw, dist, ang, volcano.notchAngle + 2.25, volcano.salt + 47L);
        double bestDist = Math.min(d0, d1);
        if (bestDist >= bankHalfBlocks) return 0.0;

        double core = 1.0 - smoother(coreHalfBlocks * 0.45, coreHalfBlocks * 1.05, bestDist);
        double bank = 1.0 - smoother(coreHalfBlocks * 0.75, bankHalfBlocks, bestDist);
        return clamp((core * 0.62 + bank * 0.38) * alongFade, 0.0, 1.0);
    }

    private double radialChannelDistBlocks(double rRaw, double dist, double ang, double baseAng, long chSalt) {
        double meander = 0.095 * simplex(chSalt + 1L, rRaw * 300.0, 17.0, 145.0)
            + 0.040 * simplex(chSalt + 2L, rRaw * 300.0, 91.0, 58.0);
        double dAng = Math.abs(Math.atan2(Math.sin(ang - (baseAng + meander)), Math.cos(ang - (baseAng + meander))));
        return dAng * dist * scale;
    }

    /**
     * Blends the stratovolcano organically into {@code apron + range}:
     * broad concave skirt peaking right at the jagged caldera rim (guaranteeing a 360-degree watertight basin
     * with ZERO floating lava/water dam walls!), deep sunken crater bowl, miniature central cinder-cone island,
     * and recessed narrow volcanic lava gullies flanked by cooled basalt levees.
     */
    private double applyVolcano(double x, double z, double terrainHeight) {
        if (volcano == null) return terrainHeight;
        double dx = x - volcano.worldX;
        double dz = z - volcano.worldZ;
        double dist2 = dx * dx + dz * dz;
        double maxR = volcano.radius * 1.32;
        if (dist2 > maxR * maxR) return terrainHeight;
        double dist = Math.sqrt(dist2);
        double warpR = 1.0 + 0.16 * simplex(volcano.salt + 21, x, z, volcano.radius * 0.58)
            + 0.06 * simplex(volcano.salt + 22, x, z, volcano.radius * 0.24);
        double r = dist / (volcano.radius * warpR);
        if (r >= 1.24) return terrainHeight;

        double calR = volcano.calderaRadius / volcano.radius;

        // 1) Broad concave Fuji/Etna stratovolcano cone peaking right at the caldera rim (r == calR)
        double rOuter = Math.max(0.0, r - calR) / Math.max(0.15, 1.18 - calR);
        double t = clamp(1.0 - rOuter, 0.0, 1.0);
        double concaveCone = t * t * (0.35 + 0.65 * Math.pow(t, 0.65)) * volcano.height;

        // 2) Organic eroded ridges & rough volcanic crags (2D multi-octave ridged noise, ZERO periodic pleats!)
        double cragA = 1.0 - Math.abs(simplex(volcano.salt + 23, x, z, 145.0));
        double cragB = 1.0 - Math.abs(simplex(volcano.salt + 24, x * 0.86 - z * 0.51, x * 0.51 + z * 0.86, 62.0));
        double rimRough = (cragA * cragA - 0.35) * 18.0 + (cragB * cragB - 0.35) * 6.5;
        double flankEnv = smoother(calR * 0.65, calR * 1.15, r) * (1.0 - smoother(0.74, 1.12, r));

        // 3) Asymmetric crater rim peak + breach saddle strictly bounded ABOVE the crater lake level (zero leaks!)
        double ang = Math.atan2(dz, dx);
        double rimRing = smoother(calR * 0.86, calR * 1.04, r) * (1.0 - smoother(calR * 1.10, calR * 1.85, r));
        double angDiff = Math.atan2(Math.sin(ang - volcano.notchAngle), Math.cos(ang - volcano.notchAngle));
        double lakeHeadroom = Math.max(24.0, volcano.calderaDepth - volcanoFluidRise());
        double maxNotch = Math.min(volcano.calderaDepth * 0.34, lakeHeadroom * 0.45);
        double breachNotch = (1.0 - smoother(0.12, 0.46, Math.abs(angDiff))) * rimRing * maxNotch;

        // 4) Deep circular sunken caldera bowl strictly enclosed inside r < 0.94 * calR + central cinder cone!
        double calderaBowl = 1.0 - smoother(calR * 0.45, calR * 0.94, r);
        double craterCut = calderaBowl * volcano.calderaDepth;
        double centerCone = 1.0 - smoother(0.0, calR * 0.32, r);
        double centralIsland = centerCone * centerCone * (volcano.active ? 34.0 : 44.0);
        if (volcano.active && r < calR * 0.09) {
            centralIsland -= (1.0 - smoother(0.0, calR * 0.09, r)) * 12.0;
        }

        double volcanoSurface = volcano.baseElevation + concaveCone + rimRough * flankEnv
            - craterCut - breachNotch + centralIsland;

        // 5) Carve recessed lava gullies with subtle cooled basalt levees along active flank channels
        double lavaCh = lavaChannelMask(r, dist, ang, calR);
        if (lavaCh > 0.02) {
            double trench = smoother(0.42, 0.78, lavaCh) * 5.2;
            double levee = smoother(0.05, 0.32, lavaCh) * (1.0 - smoother(0.38, 0.66, lavaCh)) * 2.2;
            volcanoSurface += levee - trench;
        }

        // Smoothly merge outer skirt above surrounding terrain, while keeping caldera + full rim strictly watertight!
        double skirtBlend = 1.0 - smoother(0.68, 1.18, r);
        double mergedOuter = lerp(terrainHeight, smoothMaximum(terrainHeight, volcanoSurface, 52.0), skirtBlend);
        double calderaOverride = 1.0 - smoother(calR * 1.05, calR * 1.45, r);
        return lerp(mergedOuter, volcanoSurface, calderaOverride);
    }

    /** Living ocean bathymetry: continental shelf canyons, abyssal subduction trenches, seamounts & coral atolls. */
    private double oceanFloor(double x, double z, double inland, double edge) {
        double shelfT = clamp(-inland / Math.max(0.01, 0.16 * coastShelf), 0.0, 1.0);
        // Finite non-zero slope right off the waterline (eliminates flat 63.99 puddle & ReliefGrid shoreline squares)
        double shelfCurve = lerp(shelfT * (1.55 - 0.55 * shelfT), smoother(0.0, 1.0, shelfT), 0.35);
        double depth = (TerrainEngine.SEA_LEVEL - LOW_SEA_FLOOR) * shelfCurve;
        // Stretch the first two submerged blocks without moving the zero crossing.
        // Depth stays strictly increasing. At 50 blocks the original shelf and its
        // derivative are recovered, so deep basins and seamounts keep their shape.
        if (depth < 50.0) {
            double remaining = 1.0 - depth / 50.0;
            depth *= 1.0 - 0.60 * remaining * remaining;
        }
        double shelf = TerrainEngine.SEA_LEVEL - depth;
        if (oceanRelief <= 0.001) {
            return lerp(LOW_SEA_FLOOR, shelf, edge);
        }
        double deepSea = smoother(0.06, 0.24, -inland);
        double shelfBand = smoother(0.02, 0.08, -inland) * (1.0 - smoother(0.14, 0.26, -inland));
        double floor = shelf;

        // 1) Abyssal subduction trenches along curved oceanic arcs (dipping down to Y = -58)
        double twx = x + 340.0 * simplex(worldSeed + 1401, x, z, 2800.0);
        double twz = z + 340.0 * simplex(worldSeed + 1402, x + 517.0, z - 291.0, 2800.0);
        double trenchLine = Math.abs(simplex(worldSeed + 1403, twx, twz, 3600.0));
        double trench = (1.0 - smoother(0.025, 0.13, trenchLine)) * deepSea;
        floor -= trench * 14.0 * oceanRelief;

        // 2) Submarine canyons cutting across the continental shelf drop-off
        double canyonLine = Math.abs(simplex(worldSeed + 1405, x, z, 520.0));
        double subCanyon = (1.0 - smoother(0.04, 0.22, canyonLine)) * shelfBand;
        floor -= subCanyon * 16.0 * oceanRelief;

        // 3) Mid-ocean volcanic seamounts & coral atoll rings (shallow turquoise shelves & rare barrier islets)
        double mountField = simplex(worldSeed + 1411, x, z, 1180.0) * 0.72
            + simplex(worldSeed + 1412, x, z, 420.0) * 0.28;
        double seamount = smoother(0.38, 0.86, mountField) * deepSea;
        if (seamount > 0.0) {
            double peakLift = seamount * 68.0 * oceanRelief;
            // Keep the old depression in the summit of a submerged seamount.
            double atollLagoon = smoother(0.76, 0.96, seamount) * 14.0 * oceanRelief;
            floor += Math.max(0.0, peakLift - atollLagoon);
        }

        // 4) Gentle abyssal plain ripples so seabed is never a flat plane
        floor += (5.0 * simplex(worldSeed + 1415, x, z, 360.0) + 2.2 * simplex(worldSeed + 1416, x, z, 110.0))
            * deepSea * oceanRelief;

        floor = OceanAtolls.shape(worldSeed, x, z, floor, inland, oceanRelief);
        double clamped = clamp(floor, -58.0, TerrainEngine.SEA_LEVEL + 11.0);
        return lerp(LOW_SEA_FLOOR, clamped, edge);
    }

    record CoastalSample(double drop, double inland) {
        static final CoastalSample NONE = new CoastalSample(0, 1.0);
    }

    /** Single-pass evaluation of coastal plateau drop height and signed inland depth (avoids duplicate simplex work). */
    CoastalSample sampleCoastal(double x, double z) {
        if (landFill >= 0.99) return CoastalSample.NONE;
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
        // Beaches use the signed coastline even when the plateau has no uplift.
        double province = plateauProvince(coastX, coastZ);
        if (coastalPlateauMax < 1.0 || province <= 0.15) return new CoastalSample(0, inland);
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
        return RockStrata.bedrockResistance(worldSeed, (x - TerrainEngine.ORIGIN_X) * scale, y,
            (z - TerrainEngine.ORIGIN_Z) * scale, resistanceThickness);
    }

    double height(double x, double z) {
        double ground = uncutHeight(x, z);
        return glacialValley == null ? ground : glacialValley.shape(x, z, ground);
    }

    double uncutHeight(double x, double z) {
        double relativeX = x - centerX;
        double relativeZ = z - centerZ;
        double localX = relativeX * cosRotation + relativeZ * sinRotation;
        double localZ = relativeZ * cosRotation - relativeX * sinRotation;
        double nx = localX / radiusX;
        double nz = localZ / radiusZ;
        double margin = Math.min(Math.min(x - originX, originX + SIZE - x), Math.min(z - originZ, originZ + SIZE - z));
        double edge = smoother(145, 780, margin);
        double plain = landFill > 0 ? plains(x, z) : TerrainEngine.SEA_LEVEL;
        if (edge == 0 || nx * nx + nz * nz > 2.25) {
            return lerp(oceanFloor(x, z, -1.0, 1.0), plain, landFill);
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
            double floor = lerp(LOW_SEA_FLOOR, plain, landFill);
            double coast = oceanFloor(x, z, inland, edge);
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
        double apron = coastalApron(x, z, inland, province, piedmont);

        double range = 0;
        if (mountains > 0 && mountainField != null && !mountainField.isEmpty()) {
            double[] scratch = SAMPLE_SCRATCH.get();
            mountainField.sample(x, z, scratch);
            double eroded = scratch[0];
            if (eroded > 0.05) {
                double dhdx = scratch[1];
                double dhdz = scratch[2];
                double incision = scratch[3];
                range = shapeErodedMountain(eroded, dhdx, dhdz, incision, localX, localZ, coastX, coastZ, x, z, apron);
                if (range > 42 && rifts.length > 0) {
                    range = applyMountainRifts(localX, localZ, range, apron);
                }
            }
        }
        double combined = apron + range;
        if (volcano != null) {
            combined = applyVolcano(x, z, combined);
        }
        double height = TerrainEngine.SEA_LEVEL + (combined - TerrainEngine.SEA_LEVEL) * verticalScale;
        // Gentle asymptotic peak cap only near the true world ceiling so Standard (1728) & Post-2032 4K/6K worlds soar naturally
        double ceiling = maxSolidY > 1800.0
            ? (maxSolidY - 12.0)
            : Math.min(maxSolidY - 8.0, 1480.0 + 480.0 * Math.max(0.0, mountains - 1.0));
        double capStart = ceiling - 90.0;
        if (height > capStart) {
            double excess = height - capStart;
            height = capStart + 90.0 * Math.tanh(excess / 140.0);
        }
        double surface = lerp(LOW_SEA_FLOOR, Math.min(maxSolidY, height), edge);
        double floor = landFill > 0 ? lerp(LOW_SEA_FLOOR, plain, landFill) : LOW_SEA_FLOOR;
        return blendLandFill(floor, surface);
    }

    /**
     * One continuous rise from surf to plateau. A small positive island field can
     * also be a local minimum far inland. Require a sign change towards the sea,
     * then interpolate the crossing distance in world blocks. No crossing means
     * a full plateau, never a trench along an inland contour.
     */
    private double coastalApron(double x, double z, double inland, double province, double piedmont) {
        double sea = TerrainEngine.SEA_LEVEL;
        double width = lerp(0.082 * coastApron, 0.016, province);
        double t = clamp(inland / width, 0, 1);
        double rise = lerp(t * (1.85 - 0.85 * t), smoother(0, 1, t), province);
        double cliff = smoother(0.16, 0.70, province) * smoother(0, 22, coastalPlateauMax)
            * (1 - smoother(0.65, 1, landFill));
        if (cliff > 0) {
            double face = 1;
            if (inland < 0.04) {
                double seaward = 0;
                for (int dx = -1; dx <= 1; dx++) {
                    for (int dz = -1; dz <= 1; dz++) {
                        if (dx == 0 && dz == 0) continue;
                        double step = (dx != 0 && dz != 0 ? 34 : 48) / scale;
                        seaward = Math.min(seaward, inlandAt(x + dx * step, z + dz * step));
                    }
                }
                if (seaward < 0) {
                    double distance = 48 * inland / (inland - seaward);
                    double wx = x * scale, wz = z * scale;
                    double weathering = simplex(seed + 341, wx, wz, 126) * 0.65
                        + simplex(seed + 343, wx, wz, 42) * 0.25 + simplex(seed + 344, wx, wz, 15) * 0.10;
                    double cove = smoother(-0.65, 0.70, weathering);
                    double toe = 1.5 + 6 * cove;
                    double span = clamp((10 + 19 * cove) * Math.sqrt(coastApron), 8, 36);
                    face = lerp(smoother(toe, toe + span, distance), 1, smoother(0.022, 0.04, inland));
                }
            }
            rise = lerp(rise, face, cliff);
        }
        return lerp(sea, Math.max(sea, piedmont), rise);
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

    /**
     * Evaluates the broad tectonic massif uplift field used to seed {@link MountainErosionField}.
     * Breaks each ridge belt into irregular multi-peak tectonic massifs with domain warping,
     * Musgrave ridged multifractal peaks, broad piedmont aprons, and geological province styles
     * (Alpine horns, Dolomite/Cuesta tilted slabs, eroded folded highlands).
     */
    private void sampleTectonicUplift(double x, double z, double[] out) {
        double relativeX = x - centerX;
        double relativeZ = z - centerZ;
        double localX = relativeX * cosRotation + relativeZ * sinRotation;
        double localZ = relativeZ * cosRotation - relativeX * sinRotation;
        double nx = localX / radiusX;
        double nz = localZ / radiusZ;
        double margin = Math.min(Math.min(x - originX, originX + SIZE - x), Math.min(z - originZ, originZ + SIZE - z));
        double edge = smoother(260, 960, margin);
        if (edge <= 0.0 || nx * nx + nz * nz > 1.95) {
            out[0] = 0.0;
            out[1] = 0.5;
            out[2] = 0.5;
            return;
        }
        double coastX = localX + boundaryWarp * (270 * simplex(seed + 104, localX, localZ, 3250)
            + 82 * simplex(seed + 105, localX, localZ, 930));
        double coastZ = localZ + boundaryWarp * 170 * simplex(seed + 106, localX, localZ, 2460);
        double coastline = 1 + coastRoughness * (simplex(seed + 101, coastX, coastZ, 2710) * 0.19
            + simplex(seed + 102, coastX, coastZ, 870) * 0.075
            + simplex(seed + 103, coastX, coastZ, 262) * 0.017);
        double inland = coastline - Math.sqrt(nx * nx + nz * nz);
        if (inland <= 0.008) {
            out[0] = 0.0;
            out[1] = 0.5;
            out[2] = 0.5;
            return;
        }

        // Domain-warped tectonic coordinates so mountain chains curve, fork, and cluster organically
        double warpX = coastX + 420.0 * simplex(seed + 711, localX, localZ, 2350)
            + 165.0 * simplex(seed + 712, localX, localZ, 890);
        double warpZ = coastZ + 420.0 * simplex(seed + 713, localX, localZ, 2350)
            + 165.0 * simplex(seed + 714, localX, localZ, 890);

        // Multi-scale Musgrave ridged multifractal creates irregular peaks, cols, and radiating spurs
        double macroRidges = ridgedMultifractal(seed + 721, warpX, warpZ, 1950.0, 4, 2.15);
        double clusterMod = 0.42 + 0.58 * smoother(-0.35, 0.55, simplex(seed + 729, warpX, warpZ, 2650));

        // Geological province blend: alpine (>0.55) vs Dolomite cuesta (<0.45)
        double alpineWeight = smoother(-0.38, 0.48, simplex(seed + 735, warpX, warpZ, 3100));

        // Scale peak amplitude gracefully to the active world height tier (Classic 384, Standard 1792, or Post-2032 Titan/Gigaphilia 4K..6K!)
        double headroom = Math.max(140.0, (maxSolidY - TerrainEngine.SEA_LEVEL - 90.0) / Math.max(0.25, verticalScale));
        double tierScale = headroom <= 1550.0
            ? clamp(headroom / 1180.0, 0.18, 1.0)
            : clamp(headroom / 1180.0, 1.0, 3.2);

        double range = 0.0;
        for (int i = 0; i < ridges.length; i++) {
            RidgeSpec spec = ridges[i];
            double interior = spec.coastal ? smoother(0.008, 0.16, inland) : smoother(0.045, 0.28, inland);
            if (interior <= 0.0) continue;

            double dx = localX - spec.offX;
            double dz = localZ - spec.offZ;
            double rx = dx * spec.cos + dz * spec.sin;
            double rz = dz * spec.cos - dx * spec.sin;
            double endTaper = 1.0 - smoother(spec.halfSpan * 0.65, spec.halfSpan * 1.22, Math.abs(rx));
            if (endTaper <= 0.0) continue;

            long rs = spec.salt;
            double along = rx / Math.max(1e-3, spec.stretch);
            double crest = 1080 * simplex(rs + 120, along, 410, 4200)
                + 420 * simplex(rs + 121, along, 1270, 1780)
                + 190 * heterogeneity * simplex(rs + 125, along, 270, 740);
            double crestOffset = rz - crest;
            double maxFoot = 4800.0 * spec.widthScale + 2400.0;
            if (Math.abs(crestOffset) > maxFoot) continue;

            // Broad tectonic belt envelope (wide enough for full dendritic watersheds + foothill fans!)
            double beltWidth = clamp(lerp(1520.0, 2350.0, smoother(0.08, 0.65, inland)) * spec.widthScale
                * Math.exp(-0.22 * peakShape), 240.0, SIZE * 0.55);

            // Tectonic dip asymmetry (Dolomite/Cuesta style: steeper scarp on one flank, gentler dip on the other)
            double asym = simplex(rs + 132, along, crest * 0.45, 2600);
            double cuestaFactor = (1.0 - alpineWeight) * 0.42;
            double effWidth = beltWidth * (1.0 + (0.28 * asym + cuestaFactor) * Math.tanh(crestOffset / 520.0));
            double normDist = Math.abs(crestOffset) / Math.max(180.0, effWidth);
            if (normDist >= 1.35) continue;

            // Concave broad envelope (gentle foothills rising smoothly into steep tectonic cores)
            double env = 1.0 - smoother(0.0, 1.28, normDist);
            double concaveEnv = env * env * (0.45 + 0.55 * env);

            // Break the continuous belt into distinct massifs & passes instead of one uniform wall
            double massifMask = 0.28 + 0.72 * smoother(-0.30, 0.58,
                simplex(rs + 122, along, 170, 2650) + 0.35 * simplex(rs + 126, warpX, warpZ, 1180));

            // Combine broad massif core with fractal ridged summits & broad foothill apron
            double peakCore = concaveEnv * (0.34 + 0.66 * macroRidges) * massifMask * clusterMod;
            double foothillApron = foothills * env * (1.0 - concaveEnv) * (0.45 + 0.55 * macroRidges) * 0.22;
            double candidate = (peakCore * 1120.0 + foothillApron * 420.0)
                * tierScale * mountains * ridgeStrength * spec.strength * interior * endTaper;
            if (i == 0 && candidate > 0.0) {
                candidate *= ridgeConnection(localX - spec.offX, localZ - spec.offZ);
            }
            if (candidate > 0.0) {
                range = range == 0.0 ? candidate : smoothMaximum(range, candidate, 75.0 * tierScale);
            }
        }

        // Rock hardness field on the island grid (controls differential erosion & steep cliffs!)
        double worldX = (x - TerrainEngine.ORIGIN_X) * scale;
        double worldZ = (z - TerrainEngine.ORIGIN_Z) * scale;
        double rock = RockStrata.bedrockResistance(worldSeed, worldX, TerrainEngine.SEA_LEVEL + range, worldZ, resistanceThickness);
        double provinceRock = clamp(rock * 0.72 + 0.28 * (0.5 + 0.5 * simplex(seed + 741, warpX, warpZ, 1600)), 0.15, 1.0);

        out[0] = Math.max(0.0, range * edge);
        out[1] = provinceRock;
        out[2] = alpineWeight;
    }

    /**
     * Adds sub-grid gradient-aligned micro-geomorphology (downhill rock chutes/couloirs,
     * Swiss derivative-weighted alpine crags, dipping Dolomite/Cuesta strata ledges, and ravines)
     * directly on top of the eroded {@link MountainErosionField} surface.
     */
    private double shapeErodedMountain(double base, double dhdx, double dhdz, double incision,
                                       double localX, double localZ, double warpX, double warpZ,
                                       double x, double z, double apron) {
        double activeSlope = slopeComplexity * smoother(22.0, 240.0, base);
        if (activeSlope <= 0.0) {
            return base;
        }

        double worldX = (x - TerrainEngine.ORIGIN_X) * scale;
        double worldZ = (z - TerrainEngine.ORIGIN_Z) * scale;
        double rock = RockStrata.bedrockResistance(worldSeed, worldX, apron + base, worldZ, resistanceThickness);

        // Smooth C1-bounded downhill vector (passes smoothly through 0 across every ridge crest & valley trough
        // — NEVER divides by tiny gradMag, completely eliminating 1-block razor fins & discontinuity walls!)
        double gradMag = Math.hypot(dhdx, dhdz);
        double slopeSteep = smoother(0.10, 0.58, gradMag / Math.max(0.5, scale));
        double softNorm = Math.hypot(gradMag, 0.55 * Math.max(0.5, scale));
        double dirX = -dhdx / softNorm;
        double dirZ = -dhdz / softNorm;

        // 1) Gentle C1-continuous downhill-advected rock ribs & alpine facets (zero sign-flip jumps!)
        double advX = warpX + dirX * 14.0;
        double advZ = warpZ + dirZ * 14.0;
        double[] gradScratch = SAMPLE_SCRATCH.get();
        // Clean 3-octave derivative-weighted Swiss ridged multifractal: crisp granite facets on peaks,
        // naturally smooth concave scree & snow bowls in eroded valleys
        double ridgeMask = (1.0 - 0.58 * incision) * smoother(35.0, 240.0, base);
        double swiss = swissRidged(seed + 821, advX, advZ, 260.0, 3, 10.0, 0.58, gradScratch);
        double alpineFacets = (swiss - 0.42) * 30.0 * ridgeMask * terrainDetail * (0.65 + 0.50 * rock);

        // Secondary meso-scale rock buttresses & shallow avalanche chutes on steep faces
        double buttress = 1.0 - Math.abs(simplex(seed + 811, advX, advZ, 175.0));
        double microChute = 1.0 - Math.abs(simplex(seed + 812, advX * 0.92 + advZ * 0.38, advZ * 0.92 - advX * 0.38, 84.0));
        double couloirDetail = ((buttress * buttress - 0.38) * 12.0 + (microChute * microChute - 0.35) * 4.0)
            * slopeSteep * terrainDetail * (0.55 + 0.55 * rock);
        double valleyScour = incision * slopeSteep * (9.0 + 13.0 * erosion) * (1.10 - 0.50 * rock) * (1.0 - buttress);

        // 2) Tectonic Dip-Slope Cuesta & Stratified Rock Bands (Dolomites / Rockies asymmetry!)
        // Uses smooth C1 dirX/dirZ so crest transitions are completely seamless
        double dipFacing = dirX * dipCos + dirZ * dipSin;
        double scarpExposure = smoother(-0.15, 0.65, dipFacing) * slopeSteep;
        double strataBand = simplex(seed + 831, warpX * 0.85, warpZ * 0.85, 115.0) * 0.65
            + simplex(seed + 832, localX, localZ, 52.0) * 0.25;
        double strataCrag = rock * scarpExposure * (10.0 + 8.0 * terrainDetail) * strataBand;

        // Scale micro-relief proportionally to mountain height so Classic (384) & Colossal (1792) both stay balanced
        double heightScale = clamp(base / 320.0, 0.22, 1.25);
        double shaped = base + activeSlope * heightScale * (alpineFacets + couloirDetail - valleyScour + strataCrag);

        // 3) Oblique geological fault scarps on high rock massifs (broad enough to stay natural, never 1-block walls)
        double uplands = smoother(95.0, 310.0, base);
        if (cliffFrequency > 0.0 && uplands > 0.0) {
            double fault = simplex(seed + 153, warpX * 0.72 + warpZ * 0.36, warpZ * 1.49, 360);
            double fracture = simplex(seed + 154, warpX, warpZ, 108) * 0.10;
            double scarp = smoother(-0.075, 0.095, fault + fracture)
                * (1 - smoother(0.22, 0.66, fault)) - 0.20 * smoother(-0.40, -0.075, fault);
            double wallProvince = smoother(1 - 2 * cliffFrequency, 1.28 - 2 * cliffFrequency,
                simplex(seed + 155, warpX, warpZ, 1540) + (rock - 0.54) * 0.9);
            shaped += uplands * cliffHeight * 0.44 * heightScale * wallProvince * scarp * (0.55 + 0.45 * scarpExposure);
        }

        // 4) Stratified rock benches / Dolomite ledges on exposed steep rock walls
        if (shelfHeight >= 1 && shelfSize > 0 && shelfFrequency > 0 && uplands > 0.0) {
            double benchProvince = smoother(1 - 2 * shelfFrequency, 1.25 - 2 * shelfFrequency,
                simplex(seed + 157, warpX, warpZ, 1720) + 0.12 * strataBand);
            double dipTilt = (localX * dipCos + localZ * dipSin) * 0.045;
            double benchSlope = dipTilt + 16 * simplex(seed + 158, warpX, warpZ, 640)
                + 5 * simplex(seed + 159, warpX, warpZ, 337);
            double levels = (shaped - benchSlope) / shelfHeight;
            double floor = Math.floor(levels);
            double fraction = levels - floor;
            double ledgeWidth = 0.35 * Math.tanh(shelfSize * 1.25);
            double terrace = (floor + lerp(fraction, smoother(ledgeWidth, 1 - ledgeWidth, fraction), 0.90))
                * shelfHeight + benchSlope;
            double benchWeight = uplands * benchProvince * (0.25 + 0.45 * scarpExposure) * (1.0 - 0.65 * incision) * slopeSteep;
            shaped = lerp(shaped, terrace, clamp(benchWeight, 0.0, 0.42));
        }

        // 5) Narrow structural gorges deepening along geological fracture lines (natural V-chasm width)
        if (gorgeDepth > 0 && uplands > 0.0) {
            double line = Math.abs(simplex(seed + 161, warpX * 0.60, warpZ + 0.4 * warpX, 520) + 0.09 * strataBand);
            double ravine = 1 - smoother(0.032 * gorgeWidth, 0.22 * gorgeWidth, line);
            double run = smoother(-0.28, 0.43, simplex(seed + 162, warpX, warpZ, 870));
            shaped -= uplands * gorgeDepth * 0.56 * heightScale * ravine * run * lerp(1, 0.55, rock);
        }

        return Math.max(0.0, shaped);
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
