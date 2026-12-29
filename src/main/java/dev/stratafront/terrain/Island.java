package dev.stratafront.terrain;

import java.util.Arrays;
import java.util.List;
import java.util.function.DoubleBinaryOperator;

final class Island {
    static final int SIZE = 15360;
    private static final double LOW_SEA_FLOOR = -46.0;
    private static final double MAX_SOLID_Y = 1696.0;
    private final double maxSolidY;
    private final GlacialValley glacialValley;
    private final IslandProfiles landProfile;
    private final int landProfileId;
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
    private final double verticalScale;
    private final double coastShelf;
    private final double coastRoughness;
    private final double coastApron;
    private final double plainsWaveScale;
    private final double plainsBroadWeight;
    private final double plainsRollWeight;
    private final double plainsFloor;
    private final double massifVariation;
    private final double cliffFrequency;
    private final double cliffHeight;
    private final double shelfSize;
    private final double shelfHeight;
    private final double shelfFrequency;
    private final double gorgeDepth;
    private final double gorgeWidth;
    private final double spurStrength;
    private final double terrainDetail;
    private final double ridgeGapDepth;
    private final double ridgeGapHalfWidth;
    private final double[] ridgeBreaks;
    private final double coastalPlateauMax;
    private final Island.RidgeSpec[] ridges;
    private final Island.MountainRift[] rifts;
    private final MountainErosionField mountainField;
    private final AlpineErosionTiles erosionTiles;
    private final boolean v3Mountains;
    private final boolean v4Glaciers;
    private final double dipCos;
    private final double dipSin;
    private final double oceanRelief;
    private final MarineRelief.Config marineRelief;
    private final double resistanceThickness;
    private final Island.VolcanoSpec volcano;
    private volatile List<NaturalWonders.Spec> wonders;
    private static final ThreadLocal<double[]> SAMPLE_SCRATCH = ThreadLocal.withInitial(() -> new double[8]);
    private static final ThreadLocal<Boolean> COARSE_PREVIEW = ThreadLocal.withInitial(() -> Boolean.FALSE);

    static void setCoarsePreview(boolean coarse) {
        if (coarse) {
            COARSE_PREVIEW.set(Boolean.TRUE);
        } else {
            COARSE_PREVIEW.remove();
        }
    }
    private final DoubleBinaryOperator siblingHeight;

    Island(long worldSeed, int cellX, int cellZ, TerrainSettings settings) {
        this(worldSeed, cellX, cellZ, settings, TerrainEngine.DEFAULT_BOUNDS);
    }

    Island(long worldSeed, int cellX, int cellZ, TerrainSettings settings, WorldBounds bounds) {
        this(worldSeed, cellX, cellZ, settings, bounds, null);
    }

    Island(long worldSeed, int cellX, int cellZ, TerrainSettings settings, WorldBounds bounds, DoubleBinaryOperator siblingHeight) {
        this.maxSolidY = Math.max(bounds.seaLevel() + 32, bounds.maxY() - 32);
        this.cellX = cellX;
        this.cellZ = cellZ;
        this.worldSeed = worldSeed;
        this.originX = cellX * 15360.0;
        this.originZ = cellZ * 15360.0;
        this.landProfileId = settings.islandProfile();
        this.seed = TerrainNoise.hash(worldSeed ^ 1939667474L, cellX, cellZ);
        this.centerX = this.originX + 7680.0 + TerrainNoise.signed(TerrainNoise.mix(this.seed + 13L)) * 510.0;
        this.centerZ = this.originZ + 7680.0 + TerrainNoise.signed(TerrainNoise.mix(this.seed + 15L)) * 510.0;
        double rotation = TerrainNoise.unit(TerrainNoise.mix(this.seed + 19L)) * (Math.PI * 2);
        this.cosRotation = Math.cos(rotation);
        this.sinRotation = Math.sin(rotation);
        this.radiusX = 5350.0 + TerrainNoise.unit(TerrainNoise.mix(this.seed + 31L)) * 1050.0;
        this.radiusZ = 4100.0 + TerrainNoise.unit(TerrainNoise.mix(this.seed + 35L)) * 2050.0;
        this.erosion = -Math.expm1(settings.erosion() * (Math.log(0.45) / 0.55));
        this.mountains = Math.min(settings.mountains(), this.maxSolidY);
        this.ridgeStrength = 0.88 + TerrainNoise.unit(TerrainNoise.mix(this.seed + 63L)) * 0.13;
        this.relief = Math.min(settings.landscape().relief(), this.maxSolidY);
        this.scale = settings.effectiveScale();
        this.ridgeGapDepth = TerrainNoise.clamp(settings.option(WorldOption.RIDGE_GAP_DEPTH), 0.0, 1.0);
        int sections = (int)Math.round(TerrainNoise.clamp(settings.option(WorldOption.RIDGE_SECTIONS), 1.0, 24.0));
        double span = this.radiusX * 1.53;
        double spacing = span / sections;
        this.ridgeGapHalfWidth = Math.min(spacing * 0.21, settings.option(WorldOption.RIDGE_GAP_WIDTH) / this.scale * 0.5);
        this.ridgeBreaks = new double[sections - 1];

        for (int i = 0; i < this.ridgeBreaks.length; i++) {
            double irregularity = TerrainNoise.signed(TerrainNoise.mix(this.seed + 174L + i)) * spacing * 0.18;
            this.ridgeBreaks[i] = -span * 0.5 + (i + 1) * spacing + irregularity;
        }

        this.ridgeStretch = Math.max(0.001, settings.landscape().ridgeLength() / this.scale / 3400.0);
        this.peakShape = Math.log(settings.landscape().peakSharpness());
        this.landFill = this.landProfileId == 0 ? Math.min(settings.landscape().landFill(), 1.0) : 0.0;
        this.heterogeneity = Math.min(settings.natural().terrainHeterogeneity(), 4.0);
        this.boundaryWarp = Math.min(settings.natural().boundaryWarp(), 4.0);
        this.foothills = Math.min(settings.natural().foothills(), 4.0);
        this.slopeComplexity = Math.min(settings.natural().slopeComplexity(), 4.0);
        this.plainsMicrorelief = Math.min(settings.natural().plainsMicrorelief(), 4.0);
        this.detailScale = Math.sqrt(this.scale);
        this.verticalScale = TerrainNoise.clamp(settings.option(WorldOption.VERTICAL_SCALE), 0.0, 6.0);
        this.coastShelf = TerrainNoise.clamp(settings.option(WorldOption.COAST_SHELF_WIDTH), 0.1, 4.0);
        this.coastRoughness = TerrainNoise.clamp(settings.option(WorldOption.COAST_ROUGHNESS), 0.0, 2.5);
        this.landProfile = this.landProfileId == 0
            ? null
            : new IslandProfiles(
                worldSeed,
                this.landProfileId,
                cellX,
                cellZ,
                this.coastRoughness,
                this.boundaryWarp,
                settings.option(WorldOption.PROFILE_LAND_COVERAGE),
                settings.option(WorldOption.LAND_SPACING)
            );
        this.coastApron = TerrainNoise.clamp(settings.option(WorldOption.COAST_APRON), 0.15, 3.8);
        this.coastalPlateauMax = TerrainNoise.clamp(settings.option(WorldOption.COASTAL_PLATEAU_MAX), 0.0, 140.0);
        this.plainsWaveScale = TerrainNoise.clamp(settings.option(WorldOption.LOWLAND_WAVE_SCALE), 0.07, 15.0);
        this.plainsBroadWeight = TerrainNoise.clamp(settings.option(WorldOption.LOWLAND_BROAD_WEIGHT), 0.0, 8.0);
        this.plainsRollWeight = TerrainNoise.clamp(settings.option(WorldOption.LOWLAND_ROLL_WEIGHT), 0.0, 8.0);
        this.plainsFloor = TerrainNoise.clamp(settings.option(WorldOption.LOWLAND_FLOOR), 0.0, 480.0);
        this.massifVariation = TerrainNoise.clamp(settings.option(WorldOption.MASSIF_VARIATION), 0.0, 2.0);
        this.cliffFrequency = TerrainNoise.clamp(settings.option(WorldOption.CLIFF_FREQUENCY), 0.0, 1.0);
        this.cliffHeight = TerrainNoise.clamp(settings.option(WorldOption.CLIFF_HEIGHT), 0.0, 350.0);
        this.shelfSize = TerrainNoise.clamp(settings.option(WorldOption.SHELF_SIZE), 0.0, 3.0);
        this.shelfHeight = TerrainNoise.clamp(settings.option(WorldOption.SHELF_HEIGHT), 0.0, 170.0);
        this.shelfFrequency = TerrainNoise.clamp(settings.option(WorldOption.SHELF_FREQUENCY), 0.0, 1.0);
        this.gorgeDepth = TerrainNoise.clamp(settings.option(WorldOption.GORGE_DEPTH), 0.0, 330.0);
        this.gorgeWidth = TerrainNoise.clamp(settings.option(WorldOption.GORGE_WIDTH), 0.08, 3.5);
        this.spurStrength = TerrainNoise.clamp(settings.option(WorldOption.SPUR_STRENGTH), 0.0, 3.0);
        this.terrainDetail = TerrainNoise.clamp(settings.option(WorldOption.TERRAIN_DETAIL), 0.0, 4.0);
        boolean v3 = settings.isV3OrLater();
        double maxRidgeLimit = v3 ? 5.0 : 4.0;
        int minRidges = (int)Math.round(TerrainNoise.clamp(settings.option(WorldOption.RIDGE_COUNT_MIN), 1.0, maxRidgeLimit));
        int maxRidges = (int)Math.round(TerrainNoise.clamp(settings.option(WorldOption.RIDGE_COUNT_MAX), minRidges, maxRidgeLimit));
        int count = minRidges + (maxRidges > minRidges ? (int)Long.remainderUnsigned(TerrainNoise.mix(this.seed + 41L), maxRidges - minRidges + 1L) : 0);
        double widthBudget = count == 1 ? 1.0 : 1.0 / Math.pow(count, v3 ? 0.42 : 0.48);
        this.ridges = new Island.RidgeSpec[count];

        for (int i = 0; i < count; i++) {
            long rSalt = TerrainNoise.mix(this.seed + 1009L * (i + 1));
            double ang;
            double offX;
            double offZ;
            double str;
            double wScale;
            double lScale;
            boolean coastal;
            if (i == 0) {
                ang = TerrainNoise.signed(TerrainNoise.mix(rSalt + 1L)) * 0.48;
                offX = TerrainNoise.signed(TerrainNoise.mix(rSalt + 2L)) * this.radiusX * (v3 ? (count == 1 ? 0.28 : 0.36) : (count == 1 ? 0.3 : 0.38));
                offZ = TerrainNoise.signed(TerrainNoise.mix(rSalt + 3L)) * this.radiusZ * (v3 ? (count == 1 ? 0.32 : 0.42) : (count == 1 ? 0.36 : 0.46));
                str = 1.0;
                wScale = count == 1 ? 1.0 : widthBudget * (v3 ? 0.96 : 1.02);
                lScale = count == 1 ? 1.0 : TerrainNoise.lerp(1.0, v3 ? 0.88 : 0.72, (count - 1) / 3.0);
                coastal = TerrainNoise.unit(TerrainNoise.mix(rSalt + 4L)) < 0.44;
            } else {
                double sector = (i - 1) * ((Math.PI * 2) / Math.max(1, count - 1)) + TerrainNoise.unit(TerrainNoise.mix(rSalt + 1L)) * 1.15;
                double distFrac = (v3 ? 0.50 : 0.38) + (v3 ? 0.34 : 0.36) * TerrainNoise.unit(TerrainNoise.mix(rSalt + 2L));
                offX = Math.cos(sector) * this.radiusX * distFrac;
                offZ = Math.sin(sector) * this.radiusZ * distFrac;
                ang = sector + (Math.PI / 2) + TerrainNoise.signed(TerrainNoise.mix(rSalt + 3L)) * 0.65;
                str = 0.68 + 0.3 * TerrainNoise.unit(TerrainNoise.mix(rSalt + 5L));
                wScale = widthBudget * ((v3 ? 0.56 : 0.52) + (v3 ? 0.24 : 0.26) * TerrainNoise.unit(TerrainNoise.mix(rSalt + 6L)));
                lScale = (v3 ? 0.66 : 0.46) + (v3 ? 0.36 : 0.34) * TerrainNoise.unit(TerrainNoise.mix(rSalt + 7L));
                coastal = distFrac > 0.48 || TerrainNoise.unit(TerrainNoise.mix(rSalt + 8L)) < 0.55;
            }

            double halfSpan = this.radiusX * (i == 0
                ? (count == 1 ? (v3 ? 1.24 : 1.15) : TerrainNoise.lerp(v3 ? 1.20 : 1.05, v3 ? 0.96 : 0.72, (count - 1) / 3.0))
                : (v3 ? 0.52 + 0.32 * lScale : 0.38 + 0.28 * lScale));
            this.ridges[i] = new Island.RidgeSpec(offX, offZ, Math.cos(ang), Math.sin(ang), str, wScale, this.ridgeStretch * lScale, halfSpan, coastal, rSalt);
        }

        int riftCount = this.mountains > 0.01 ? 2 + (int)Long.remainderUnsigned(TerrainNoise.mix(this.seed + 777L), 2L) : 0;
        this.rifts = new Island.MountainRift[riftCount];

        for (int r = 0; r < riftCount; r++) {
            long fSalt = TerrainNoise.mix(this.seed + 4099L * (r + 1));
            Island.RidgeSpec host = this.ridges[r % this.ridges.length];
            double along = TerrainNoise.signed(TerrainNoise.mix(fSalt + 1L)) * host.halfSpan * 0.55;
            double across = TerrainNoise.signed(TerrainNoise.mix(fSalt + 2L)) * 320.0 * host.widthScale;
            double cx = host.offX + host.cos * along - host.sin * across;
            double cz = host.offZ + host.sin * along + host.cos * across;
            double hostAng = Math.atan2(host.sin, host.cos);
            double ang = hostAng + (Math.PI / 2) + TerrainNoise.signed(TerrainNoise.mix(fSalt + 3L)) * 0.62;
            double halfLen = (440.0 + TerrainNoise.unit(TerrainNoise.mix(fSalt + 4L)) * 520.0) / Math.max(0.5, this.scale);
            double halfWid = (15.0 + TerrainNoise.unit(TerrainNoise.mix(fSalt + 5L)) * 18.0) / Math.max(0.5, this.scale);
            double riftDepth = (110.0 + TerrainNoise.unit(TerrainNoise.mix(fSalt + 6L)) * 130.0) * Math.min(1.6, this.mountains);
            this.rifts[r] = new Island.MountainRift(cx, cz, Math.cos(ang), Math.sin(ang), halfLen, halfWid, riftDepth, fSalt);
        }

        double dipAngle = TerrainNoise.unit(TerrainNoise.mix(this.seed + 881L)) * (Math.PI * 2);
        this.dipCos = Math.cos(dipAngle);
        this.dipSin = Math.sin(dipAngle);
        this.oceanRelief = TerrainNoise.clamp(settings.option(WorldOption.OCEAN_RELIEF), 0.0, 2.0);
        this.marineRelief = settings.oceanReworkEnabled() ? new MarineRelief.Config(settings) : null;
        double configuredStrata = TerrainNoise.clamp(settings.option(WorldOption.STRATA_THICKNESS), 8.0, 200.0);
        this.resistanceThickness = settings.isV2OrLater() && settings.waterWindTracesEnabled() ? configuredStrata : 38.0;
        this.v3Mountains = settings.isV3OrLater();
        if (this.mountains > 0.001) {
            this.mountainField = new MountainErosionField(
                this.seed, this.originX, this.originZ, this.erosion, this.peakShape, this.scale,
                this::sampleTectonicUplift, settings.isV2OrLater(), this.v3Mountains
            );
            this.erosionTiles = this.v3Mountains && !this.mountainField.isEmpty()
                ? new AlpineErosionTiles(this.seed, this.originX, this.originZ, this.erosion, this.scale, this.mountainField)
                : null;
        } else {
            this.mountainField = null;
            this.erosionTiles = null;
        }

        double volcanoFreq = TerrainNoise.clamp(settings.option(WorldOption.VOLCANO_FREQUENCY), 0.0, 1.0);
        if (this.mountains > 0.05 && volcanoFreq > 0.001 && TerrainNoise.unit(TerrainNoise.mix(this.seed + 911L)) < volcanoFreq) {
            long vSalt = TerrainNoise.mix(this.seed + 913L);
            double vAng = TerrainNoise.unit(TerrainNoise.mix(vSalt + 1L)) * (Math.PI * 2);
            double vDist = 0.24 + 0.36 * TerrainNoise.unit(TerrainNoise.mix(vSalt + 2L));
            double vLocalX = Math.cos(vAng) * this.radiusX * vDist;
            double vLocalZ = Math.sin(vAng) * this.radiusZ * vDist;
            double vWorldX = this.centerX + vLocalX * this.cosRotation - vLocalZ * this.sinRotation;
            double vWorldZ = this.centerZ + vLocalX * this.sinRotation + vLocalZ * this.cosRotation;
            double ceiling = this.heightCeiling();
            double safeScale = Math.max(0.25, this.verticalScale);
            double headroom = Math.max(180.0, (ceiling - 90.0 - 63.0) / safeScale);
            double baseMtn = this.mountainField != null && !this.mountainField.isEmpty() ? this.mountainField.sampleUpliftFast(vWorldX, vWorldZ) : 0.0;
            double baseElev = 105.0 + baseMtn * 0.55;
            double vHeight = TerrainNoise.clamp(
                (200.0 + TerrainNoise.unit(TerrainNoise.mix(vSalt + 5L)) * 150.0) * Math.min(1.25, this.mountains), 130.0, headroom * 0.5
            );
            // Keep the entire volcano rim below the soft-cap start so ceiling compression never
            // flattens the crater wall below fluidY and extrudes a towering lava/water cylinder.
            double maxRimUnscaled = 63.0 + (ceiling - 90.0 - 63.0) / safeScale;
            double availHeight = maxRimUnscaled - baseElev;
            boolean fitsCeiling = availHeight >= 130.0;
            if (fitsCeiling && vHeight > availHeight) {
                vHeight = availHeight;
            }
            double vRadius = TerrainNoise.clamp(
                (vHeight * 2.45 + TerrainNoise.unit(TerrainNoise.mix(vSalt + 3L)) * 140.0) / Math.max(0.55, Math.sqrt(this.scale)), 380.0, 920.0
            );
            double vCalderaR = vRadius * (0.18 + 0.05 * TerrainNoise.unit(TerrainNoise.mix(vSalt + 4L)));
            double vCalderaDepth = TerrainNoise.clamp(vHeight * (0.42 + 0.08 * TerrainNoise.unit(TerrainNoise.mix(vSalt + 6L))), 68.0, 165.0);
            double vNotch = TerrainNoise.unit(TerrainNoise.mix(vSalt + 7L)) * (Math.PI * 2);
            boolean vActive = TerrainNoise.unit(TerrainNoise.mix(vSalt + 8L)) < 0.52;
            boolean fitsStarter = this.landProfile == null
                || Math.hypot(vWorldX - 6500.0, vWorldZ - 10400.0) >= 560.0 + vCalderaR * 1.25;
            this.volcano = !fitsCeiling
                    || !fitsStarter
                    || (this.landProfile != null && !this.profileVolcanoFits(vWorldX, vWorldZ, vRadius))
                ? null
                : new Island.VolcanoSpec(vWorldX, vWorldZ, vRadius, vCalderaR, baseElev, vHeight, vCalderaDepth, vNotch, vActive, vSalt);
        } else {
            this.volcano = null;
        }

        this.v4Glaciers = settings.isV4OrLater();
        this.glacialValley = (this.landProfile == null || this.v4Glaciers)
                && this.landFill == 0.0
                && this.scale >= 0.25
                && this.mountainField != null
                && !this.mountainField.isEmpty()
            ? GlacialValley.survey(this, settings.option(WorldOption.FJORD_FREQUENCY), this.v4Glaciers)
            : null;
        this.wonders = settings.isV4OrLater() ? null : List.of();
        this.siblingHeight = siblingHeight;
    }

    List<NaturalWonders.Spec> ensureWonders(TerrainSettings settings, NaturalWonders.SurveyContext ctx) {
        List<NaturalWonders.Spec> list = this.wonders;
        if (list != null) {
            return list;
        }
        synchronized (this) {
            list = this.wonders;
            if (list == null) {
                list = NaturalWonders.survey(this, settings, ctx);
                this.wonders = list;
            }
            return list;
        }
    }

    List<NaturalWonders.Spec> wonders() {
        List<NaturalWonders.Spec> list = this.wonders;
        return list != null ? list : List.of();
    }

    double centerX() {
        return this.centerX;
    }

    double centerZ() {
        return this.centerZ;
    }

    double radiusX() {
        return this.radiusX;
    }

    double radiusZ() {
        return this.radiusZ;
    }

    NaturalWonders.Sample sampleWonder(double x, double z, double raw) {
        return NaturalWonders.sample(this.wonders, x, z, this.scale, raw);
    }

    boolean hasWonderNear(double x, double z) {
        return this.hasWonderNear(x, z, 16.0);
    }

    boolean hasWonderNear(double x, double z, double extraBlocks) {
        if (this.wonders == null || this.wonders.isEmpty()) {
            return false;
        }
        double pad = extraBlocks / Math.max(0.25, this.scale);
        for (int i = 0; i < this.wonders.size(); i++) {
            NaturalWonders.Spec s = this.wonders.get(i);
            double maxSample = s.maxExtentSample(this.scale) + pad;
            if (Math.abs(x - s.sampleX()) <= maxSample && Math.abs(z - s.sampleZ()) <= maxSample) {
                return true;
            }
        }
        return false;
    }

    GlacialValley glacialValley() {
        return this.glacialValley;
    }

    double glacialMoraine(double x, double z) {
        return this.v4Glaciers && this.glacialValley != null ? this.glacialValley.moraineStrength(x, z) : 0.0;
    }

    double glacialCrevasse(double x, double z) {
        return this.v4Glaciers && this.glacialValley != null ? this.glacialValley.crevasseStrength(x, z) : 0.0;
    }

    double glacialTongue(double x, double z) {
        return this.v4Glaciers && this.glacialValley != null ? this.glacialValley.glacierTongueStrength(x, z) : 0.0;
    }

    double glacialFjordBrash(double x, double z) {
        return this.v4Glaciers && this.glacialValley != null ? this.glacialValley.fjordBrashStrength(x, z) : 0.0;
    }

    AlpineErosionTiles erosionTiles() {
        return this.erosionTiles;
    }

    int ridgeCount() {
        return this.ridges.length;
    }

    double mountainUplift(double x, double z) {
        return !(this.mountains <= 0.001) && this.mountainField != null && !this.mountainField.isEmpty()
            ? this.mountainField.sampleUpliftFast(x, z) * this.verticalScale
            : 0.0;
    }

    double scenicShoulder(double x, double z, double uplift) {
        double envelope = TerrainNoise.smoother(56.0, 230.0, uplift) * TerrainNoise.smoother(0.25, 1.25, this.scale);
        if (!(envelope <= 0.0) && (this.massifVariation != 0.0 || this.spurStrength != 0.0)) {
            double delta = 0.0;
            if (this.massifVariation > 0.0) {
                double massif = TerrainNoise.simplex(this.seed + 1831L, x, z, 510.0) * 0.78 + TerrainNoise.simplex(this.seed + 1832L, x, z, 215.0) * 0.22;
                delta = 14.0 * this.massifVariation * massif;
            }

            if (this.spurStrength > 0.0) {
                double reach = TerrainNoise.clamp(136.0 / this.scale, 48.0, 116.0);
                double dx = this.mountainUplift(x + reach, z) - this.mountainUplift(x - reach, z);
                double dz = this.mountainUplift(x, z + reach) - this.mountainUplift(x, z - reach);
                double factor = reach / Math.sqrt(dx * dx + dz * dz + 4096.0);
                double acrossX = -dz * factor;
                double acrossZ = dx * factor;
                double left = this.mountainUplift(x + acrossX, z + acrossZ);
                double right = this.mountainUplift(x - acrossX, z - acrossZ);
                double convexity = uplift - (left + right) * 0.5;
                double rib = convexity / Math.sqrt(convexity * convexity + 1296.0);
                delta += 12.0 * this.spurStrength * rib * (0.72 + 0.28 * rib);
            }

            return envelope * delta / Math.sqrt(1.0 + delta * delta / 576.0);
        } else {
            return 0.0;
        }
    }

    /** Fast macro-only incision from MountainField (never triggers per-chunk AlpineErosionTiles droplet builds). */
    double macroMountainIncision(double x, double z) {
        if (this.mountains <= 0.001 || this.mountainField == null || this.mountainField.isEmpty()) {
            return 0.0;
        }
        return this.mountainField.sampleIncisionFast(x, z);
    }

    double mountainIncision(double x, double z) {
        if (this.mountains <= 0.001 || this.mountainField == null || this.mountainField.isEmpty()) {
            return 0.0;
        }
        double macro = this.mountainField.sampleIncisionFast(x, z);
        if (this.erosionTiles != null && !COARSE_PREVIEW.get()) {
            return Math.max(macro, this.erosionTiles.sampleErosionFast(x, z));
        }
        return macro;
    }

    double mountainSediment(double x, double z) {
        return this.erosionTiles != null && !COARSE_PREVIEW.get() ? this.erosionTiles.sampleSedimentFast(x, z) : 0.0;
    }

    void clearErosionTiles() {
        if (this.erosionTiles != null) {
            this.erosionTiles.clear();
        }
    }

    double mountainValley(double x, double z) {
        return !(this.mountains <= 0.001) && this.mountainField != null && !this.mountainField.isEmpty() ? this.mountainField.sampleValleyFast(x, z) : 0.0;
    }

    Island.VolcanoSpec volcano() {
        return this.volcano;
    }

    double[] riftWorldCenters() {
        if (this.landProfile != null) {
            return this.visibleRiftCenters();
        }

        double[] out = new double[this.rifts.length * 2];

        for (int i = 0; i < this.rifts.length; i++) {
            double lx = this.rifts[i].cx;
            double lz = this.rifts[i].cz;
            out[i * 2] = this.centerX + lx * this.cosRotation - lz * this.sinRotation;
            out[i * 2 + 1] = this.centerZ + lx * this.sinRotation + lz * this.cosRotation;
        }

        return out;
    }

    private double[] visibleRiftCenters() {
        double[] found = new double[this.rifts.length * 2];
        int n = 0;

        for (Island.MountainRift rift : this.rifts) {
            double best = 0.0;
            double bx = 0.0;
            double bz = 0.0;

            for (int i = -4; i <= 4; i++) {
                double along = i * 0.19 * rift.halfLength;
                double kink = riftOffset(rift, along);
                double lx = rift.cx + along * rift.cos - kink * rift.sin;
                double lz = rift.cz + along * rift.sin + kink * rift.cos;
                double x = this.centerX + lx * this.cosRotation - lz * this.sinRotation;
                double z = this.centerZ + lx * this.sinRotation + lz * this.cosRotation;
                x = Math.round((x - 6500.0) * this.scale) / this.scale + 6500.0;
                z = Math.round((z - 10400.0) * this.scale) / this.scale + 10400.0;
                if (!(x < this.originX)
                    && !(x >= this.originX + 15360.0)
                    && !(z < this.originZ)
                    && !(z >= this.originZ + 15360.0)
                    && !(this.landProfile.inland(x, z) <= 0.018)) {
                    double gap = this.profiledHeight(x, z, false) - this.profiledHeight(x, z, true);
                    double score = gap / (1.0 + 0.14 * Math.abs(i));
                    if (gap >= 8.0 && score > best) {
                        best = score;
                        bx = x;
                        bz = z;
                    }
                }
            }

            if (best > 0.0) {
                found[n++] = bx;
                found[n++] = bz;
            }
        }

        return Arrays.copyOf(found, n);
    }

    Island.VolcanoSample sampleVolcano(double x, double z) {
        if (this.volcano == null) {
            return Island.VolcanoSample.NONE;
        }

        double dx = x - this.volcano.worldX;
        double dz = z - this.volcano.worldZ;
        double dist2 = dx * dx + dz * dz;
        double maxR = this.volcano.radius * 1.32;
        if (dist2 > maxR * maxR) {
            return Island.VolcanoSample.NONE;
        }

        double dist = Math.sqrt(dist2);
        double warpR = 1.0
            + 0.16 * TerrainNoise.simplex(this.volcano.salt + 21L, x, z, this.volcano.radius * 0.58)
            + 0.06 * TerrainNoise.simplex(this.volcano.salt + 22L, x, z, this.volcano.radius * 0.24);
        double r = dist / (this.volcano.radius * warpR);
        if (r >= 1.24) {
            return Island.VolcanoSample.NONE;
        }

        double inf = 1.0 - TerrainNoise.smoother(0.18, 1.16, r);
        double calRatio = this.volcano.calderaRadius / this.volcano.radius;
        double calderaMask = 1.0 - TerrainNoise.smoother(calRatio * 0.65, calRatio * 1.18, r);
        boolean inCaldera = r < calRatio * 0.95;
        double ang = Math.atan2(dz, dx);
        double lavaChannel = this.lavaChannelMask(r, dist, ang, calRatio);
        int fluidY = Integer.MIN_VALUE;
        if (inCaldera && this.volcanoRimMarginClear(x, z)) {
            double fluidRise = this.volcanoFluidRise();
            double floorUnscaled = this.volcano.baseElevation + this.volcano.height - this.volcano.calderaDepth;
            double fluidUnscaled = floorUnscaled + fluidRise;
            double maxNotch = Math.min(this.volcano.calderaDepth * 0.34, Math.max(24.0, this.volcano.calderaDepth - fluidRise) * 0.45);
            // Reserve worst-case notch and rim crag dip so lava/water stays strictly enclosed inside the bowl.
            double minRimUnscaled = this.volcano.baseElevation + this.volcano.height - maxNotch - 8.5;
            double rawFluidCapped = this.applyHeightCap(63.0 + (fluidUnscaled - 63.0) * this.verticalScale);
            double minRimCapped = this.applyHeightCap(63.0 + (minRimUnscaled - 63.0) * this.verticalScale);
            double floorCapped = this.applyHeightCap(63.0 + (floorUnscaled - 63.0) * this.verticalScale);
            double clamped = Math.min(rawFluidCapped, minRimCapped - 6.0);
            if (clamped >= floorCapped + 2.0 && minRimCapped - floorCapped >= 10.0) {
                fluidY = (int)Math.floor(clamped);
            }
        }

        return new Island.VolcanoSample(inf, calderaMask, lavaChannel, inCaldera, this.volcano.active, fluidY);
    }

    private double heightCeiling() {
        return this.maxSolidY > 1800.0
            ? this.maxSolidY - 12.0
            : Math.min(this.maxSolidY - 8.0, 1480.0 + 480.0 * Math.max(0.0, this.mountains - 1.0));
    }

    private double applyHeightCap(double height) {
        double capStart = this.heightCeiling() - 90.0;
        if (height > capStart) {
            height = capStart + 90.0 * Math.tanh((height - capStart) / 140.0);
        }
        return Math.min(this.maxSolidY, height);
    }

    private boolean volcanoRimMarginClear(double x, double z) {
        if (this.landProfile != null) {
            return Math.hypot(x - 6500.0, z - 10400.0) >= 560.0;
        }
        double margin = Math.min(Math.min(x - this.originX, this.originX + 15360.0 - x), Math.min(z - this.originZ, this.originZ + 15360.0 - z));
        return margin >= 780.0;
    }

    private double volcanoFluidRise() {
        return this.volcano.active ? 20.0 : 26.0;
    }

    private double lavaChannelMask(double r, double dist, double ang, double calRatio) {
        if (this.volcano.active && !(r <= calRatio * 1.02) && !(r >= 0.84)) {
            double startFade = TerrainNoise.smoother(calRatio * 1.02, calRatio * 1.18, r);
            double endFade = 1.0 - TerrainNoise.smoother(0.56, 0.84, r);
            double alongFade = startFade * endFade;
            if (alongFade <= 0.001) {
                return 0.0;
            }

            double progress = TerrainNoise.clamp((r - calRatio * 1.04) / Math.max(0.05, 0.8 - calRatio * 1.04), 0.0, 1.0);
            double coreHalfBlocks = TerrainNoise.lerp(4.8, 2.1, progress);
            double bankHalfBlocks = coreHalfBlocks + TerrainNoise.lerp(4.0, 2.2, progress);
            double rRaw = dist / this.volcano.radius;
            double d0 = this.radialChannelDistBlocks(rRaw, dist, ang, this.volcano.notchAngle, this.volcano.salt + 31L);
            double d1 = this.radialChannelDistBlocks(rRaw, dist, ang, this.volcano.notchAngle + 2.25, this.volcano.salt + 47L);
            double bestDist = Math.min(d0, d1);
            if (bestDist >= bankHalfBlocks) {
                return 0.0;
            }

            double core = 1.0 - TerrainNoise.smoother(coreHalfBlocks * 0.45, coreHalfBlocks * 1.05, bestDist);
            double bank = 1.0 - TerrainNoise.smoother(coreHalfBlocks * 0.75, bankHalfBlocks, bestDist);
            return TerrainNoise.clamp((core * 0.62 + bank * 0.38) * alongFade, 0.0, 1.0);
        } else {
            return 0.0;
        }
    }

    private double radialChannelDistBlocks(double rRaw, double dist, double ang, double baseAng, long chSalt) {
        double meander = 0.095 * TerrainNoise.simplex(chSalt + 1L, rRaw * 300.0, 17.0, 145.0)
            + 0.04 * TerrainNoise.simplex(chSalt + 2L, rRaw * 300.0, 91.0, 58.0);
        double dAng = Math.abs(Math.atan2(Math.sin(ang - (baseAng + meander)), Math.cos(ang - (baseAng + meander))));
        return dAng * dist * this.scale;
    }

    private double applyVolcano(double x, double z, double terrainHeight) {
        if (this.volcano == null) {
            return terrainHeight;
        }

        double dx = x - this.volcano.worldX;
        double dz = z - this.volcano.worldZ;
        double dist2 = dx * dx + dz * dz;
        double maxR = this.volcano.radius * 1.32;
        if (dist2 > maxR * maxR) {
            return terrainHeight;
        }

        double dist = Math.sqrt(dist2);
        double warpR = 1.0
            + 0.16 * TerrainNoise.simplex(this.volcano.salt + 21L, x, z, this.volcano.radius * 0.58)
            + 0.06 * TerrainNoise.simplex(this.volcano.salt + 22L, x, z, this.volcano.radius * 0.24);
        double r = dist / (this.volcano.radius * warpR);
        if (r >= 1.24) {
            return terrainHeight;
        }

        double calR = this.volcano.calderaRadius / this.volcano.radius;
        double rOuter = Math.max(0.0, r - calR) / Math.max(0.15, 1.18 - calR);
        double t = TerrainNoise.clamp(1.0 - rOuter, 0.0, 1.0);
        double concaveCone = t * t * (0.35 + 0.65 * Math.pow(t, 0.65)) * this.volcano.height;
        double cragA = 1.0 - Math.abs(TerrainNoise.simplex(this.volcano.salt + 23L, x, z, 145.0));
        double cragB = 1.0 - Math.abs(TerrainNoise.simplex(this.volcano.salt + 24L, x * 0.86 - z * 0.51, x * 0.51 + z * 0.86, 62.0));
        double rimRough = (cragA * cragA - 0.35) * 18.0 + (cragB * cragB - 0.35) * 6.5;
        double flankEnv = TerrainNoise.smoother(calR * 0.65, calR * 1.15, r) * (1.0 - TerrainNoise.smoother(0.74, 1.12, r));
        double ang = Math.atan2(dz, dx);
        double rimRing = TerrainNoise.smoother(calR * 0.86, calR * 1.04, r) * (1.0 - TerrainNoise.smoother(calR * 1.1, calR * 1.85, r));
        double angDiff = Math.atan2(Math.sin(ang - this.volcano.notchAngle), Math.cos(ang - this.volcano.notchAngle));
        double lakeHeadroom = Math.max(24.0, this.volcano.calderaDepth - this.volcanoFluidRise());
        double maxNotch = Math.min(this.volcano.calderaDepth * 0.34, lakeHeadroom * 0.45);
        double breachNotch = (1.0 - TerrainNoise.smoother(0.12, 0.46, Math.abs(angDiff))) * rimRing * maxNotch;
        double calderaBowl = 1.0 - TerrainNoise.smoother(calR * 0.45, calR * 0.94, r);
        double craterCut = calderaBowl * this.volcano.calderaDepth;
        double centerCone = 1.0 - TerrainNoise.smoother(0.0, calR * 0.32, r);
        double centralIsland = centerCone * centerCone * (this.volcano.active ? 34.0 : 44.0);
        if (this.volcano.active && r < calR * 0.09) {
            centralIsland -= (1.0 - TerrainNoise.smoother(0.0, calR * 0.09, r)) * 12.0;
        }

        double volcanoSurface = this.volcano.baseElevation + concaveCone + rimRough * flankEnv - craterCut - breachNotch + centralIsland;
        double lavaCh = this.lavaChannelMask(r, dist, ang, calR);
        if (lavaCh > 0.02) {
            double trench = TerrainNoise.smoother(0.42, 0.78, lavaCh) * 5.2;
            double levee = TerrainNoise.smoother(0.05, 0.32, lavaCh) * (1.0 - TerrainNoise.smoother(0.38, 0.66, lavaCh)) * 2.2;
            volcanoSurface += levee - trench;
        }

        double skirtBlend = 1.0 - TerrainNoise.smoother(0.68, 1.18, r);
        double mergedOuter = TerrainNoise.lerp(terrainHeight, TerrainNoise.smoothMaximum(terrainHeight, volcanoSurface, 52.0), skirtBlend);
        double calderaOverride = 1.0 - TerrainNoise.smoother(calR * 1.05, calR * 1.45, r);
        return TerrainNoise.lerp(mergedOuter, volcanoSurface, calderaOverride);
    }

    private double oceanFloor(double x, double z, double inland, double edge) {
        double shelfT = TerrainNoise.clamp(-inland / Math.max(0.01, 0.16 * this.coastShelf), 0.0, 1.0);
        double shelfCurve = TerrainNoise.lerp(shelfT * (1.55 - 0.55 * shelfT), TerrainNoise.smoother(0.0, 1.0, shelfT), 0.35);
        double depth = 109.0 * shelfCurve;
        if (depth < 50.0) {
            double remaining = 1.0 - depth / 50.0;
            depth *= 1.0 - 0.6 * remaining * remaining;
        }

        if (this.marineRelief != null) {
            depth = MarineShelf.depth(this.worldSeed, x, z, depth, this.oceanRelief);
            return MarineRelief.elevation(this.worldSeed, x, z, inland, depth, edge, this.oceanRelief, this.marineRelief);
        }

        double shelf = 63.0 - depth;
        if (this.oceanRelief <= 0.001) {
            return TerrainNoise.lerp(-46.0, shelf, edge);
        }

        double deepSea = TerrainNoise.smoother(0.06, 0.24, -inland);
        double shelfBand = TerrainNoise.smoother(0.02, 0.08, -inland) * (1.0 - TerrainNoise.smoother(0.14, 0.26, -inland));
        double floor = shelf;
        double twx = x + 340.0 * TerrainNoise.simplex(this.worldSeed + 1401L, x, z, 2800.0);
        double twz = z + 340.0 * TerrainNoise.simplex(this.worldSeed + 1402L, x + 517.0, z - 291.0, 2800.0);
        double trenchLine = Math.abs(TerrainNoise.simplex(this.worldSeed + 1403L, twx, twz, 3600.0));
        double trench = (1.0 - TerrainNoise.smoother(0.025, 0.13, trenchLine)) * deepSea;
        floor -= trench * 14.0 * this.oceanRelief;
        double canyonLine = Math.abs(TerrainNoise.simplex(this.worldSeed + 1405L, x, z, 520.0));
        double subCanyon = (1.0 - TerrainNoise.smoother(0.04, 0.22, canyonLine)) * shelfBand;
        floor -= subCanyon * 16.0 * this.oceanRelief;
        double mountField = TerrainNoise.simplex(this.worldSeed + 1411L, x, z, 1180.0) * 0.72
            + TerrainNoise.simplex(this.worldSeed + 1412L, x, z, 420.0) * 0.28;
        double seamount = TerrainNoise.smoother(0.38, 0.86, mountField) * deepSea;
        if (seamount > 0.0) {
            double peakLift = seamount * 68.0 * this.oceanRelief;
            double atollLagoon = TerrainNoise.smoother(0.76, 0.96, seamount) * 14.0 * this.oceanRelief;
            floor += Math.max(0.0, peakLift - atollLagoon);
        }

        floor += (5.0 * TerrainNoise.simplex(this.worldSeed + 1415L, x, z, 360.0) + 2.2 * TerrainNoise.simplex(this.worldSeed + 1416L, x, z, 110.0))
            * deepSea
            * this.oceanRelief;
        floor = OceanAtolls.shape(this.worldSeed, x, z, floor, inland, this.oceanRelief);
        double clamped = TerrainNoise.clamp(floor, -58.0, 74.0);
        return TerrainNoise.lerp(-46.0, clamped, edge);
    }

    Island.CoastalSample sampleCoastal(double x, double z) {
        if (this.landProfile != null) {
            double inland = this.landProfile.inland(x, z);
            if (!(inland < -0.045) && !(inland > 0.085)) {
                double local = this.profileCellBlend(x, z);
                double province = this.plateauProvince(x, z) * local * this.profileRelief();
                double drop = province <= 0.15 ? 0.0 : this.coastalPlateauLift(x, z, province) * this.verticalScale;
                return new Island.CoastalSample(drop, inland);
            } else {
                return Island.CoastalSample.NONE;
            }
        } else {
            if (this.landFill >= 0.99) {
                return Island.CoastalSample.NONE;
            }

            double relativeX = x - this.centerX;
            double relativeZ = z - this.centerZ;
            double localX = relativeX * this.cosRotation + relativeZ * this.sinRotation;
            double localZ = relativeZ * this.cosRotation - relativeX * this.sinRotation;
            double nx = localX / this.radiusX;
            double nz = localZ / this.radiusZ;
            double r2 = nx * nx + nz * nz;
            if (!(r2 > 1.95) && !(r2 < 0.32)) {
                double coastX = localX
                    + this.boundaryWarp
                        * (
                            270.0 * TerrainNoise.simplex(this.seed + 104L, localX, localZ, 3250.0)
                                + 82.0 * TerrainNoise.simplex(this.seed + 105L, localX, localZ, 930.0)
                        );
                double coastZ = localZ + this.boundaryWarp * 170.0 * TerrainNoise.simplex(this.seed + 106L, localX, localZ, 2460.0);
                double coastline = 1.0
                    + this.coastRoughness
                        * (
                            TerrainNoise.simplex(this.seed + 101L, coastX, coastZ, 2710.0) * 0.19
                                + TerrainNoise.simplex(this.seed + 102L, coastX, coastZ, 870.0) * 0.075
                                + TerrainNoise.simplex(this.seed + 103L, coastX, coastZ, 262.0) * 0.017
                                + TerrainNoise.simplex(this.seed + 109L, coastX, coastZ, 135.0) * 0.0028
                        );
                double inland = this.coastOffset(coastline, Math.sqrt(r2));
                if (!(inland < -0.045) && !(inland > 0.085)) {
                    double province = this.plateauProvince(coastX, coastZ);
                    if (!(this.coastalPlateauMax < 1.0) && !(province <= 0.15)) {
                        double lift = this.coastalPlateauLift(coastX, coastZ, province);
                        double drop = (lift + Math.max(0.0, this.plainsFloor - 63.0) * 0.55) * this.verticalScale;
                        return new Island.CoastalSample(drop, inland);
                    } else {
                        return new Island.CoastalSample(0.0, inland);
                    }
                } else {
                    return Island.CoastalSample.NONE;
                }
            } else {
                return Island.CoastalSample.NONE;
            }
        }
    }

    double coastalCliffDrop(double x, double z) {
        return this.sampleCoastal(x, z).drop();
    }

    double inlandAt(double x, double z) {
        if (this.landProfile != null) {
            return this.landProfile.inland(x, z);
        }

        double relativeX = x - this.centerX;
        double relativeZ = z - this.centerZ;
        double localX = relativeX * this.cosRotation + relativeZ * this.sinRotation;
        double localZ = relativeZ * this.cosRotation - relativeX * this.sinRotation;
        double nx = localX / this.radiusX;
        double nz = localZ / this.radiusZ;
        if (nx * nx + nz * nz > 2.25) {
            return -1.0;
        }

        double coastX = localX
            + this.boundaryWarp
                * (
                    270.0 * TerrainNoise.simplex(this.seed + 104L, localX, localZ, 3250.0)
                        + 82.0 * TerrainNoise.simplex(this.seed + 105L, localX, localZ, 930.0)
                );
        double coastZ = localZ + this.boundaryWarp * 170.0 * TerrainNoise.simplex(this.seed + 106L, localX, localZ, 2460.0);
        double coastline = 1.0
            + this.coastRoughness
                * (
                    TerrainNoise.simplex(this.seed + 101L, coastX, coastZ, 2710.0) * 0.19
                        + TerrainNoise.simplex(this.seed + 102L, coastX, coastZ, 870.0) * 0.075
                        + TerrainNoise.simplex(this.seed + 103L, coastX, coastZ, 262.0) * 0.017
                        + TerrainNoise.simplex(this.seed + 109L, coastX, coastZ, 135.0) * 0.0028
                );
        return this.coastOffset(coastline, Math.sqrt(nx * nx + nz * nz));
    }

    private double plateauProvince(double coastX, double coastZ) {
        if (this.coastalPlateauMax <= 0.01) {
            return 0.0;
        }

        double p = TerrainNoise.simplex(this.seed + 311L, coastX, coastZ, 1920.0) + 0.3 * TerrainNoise.simplex(this.seed + 313L, coastX, coastZ, 780.0);
        return TerrainNoise.smoother(0.14, 0.46, p);
    }

    private double coastalPlateauLift(double coastX, double coastZ, double province) {
        double variation = 0.62 + 0.38 * TerrainNoise.smoother(-0.35, 0.55, TerrainNoise.simplex(this.seed + 317L, coastX, coastZ, 880.0));
        return this.coastalPlateauMax * province * variation;
    }

    double resistance(double x, int y, double z, double scale) {
        return RockStrata.bedrockResistance(this.worldSeed, (x - 6500.0) * scale, y, (z - 10400.0) * scale, this.resistanceThickness);
    }

    int catchmentSize() {
        return this.siblingHeight == null ? 15360 : 30720;
    }

    double height(double x, double z) {
        if (this.siblingHeight != null
            && (x >= this.originX + 15360.0 || z >= this.originZ + 15360.0)
            && x >= this.originX
            && z >= this.originZ
            && x < this.originX + this.catchmentSize()
            && z < this.originZ + this.catchmentSize()) {
            return this.siblingHeight.applyAsDouble(x, z);
        }

        double ground = this.uncutHeight(x, z, false);
        return this.glacialValley == null ? ground : this.glacialValley.shape(x, z, ground, this.v4Glaciers);
    }

    /** Full-detail height including local hydraulic droplet erosion tiles (used by chunk ReliefGrid, never macro Drainage/Climate). */
    double detailedHeight(double x, double z) {
        if (this.siblingHeight != null
            && (x >= this.originX + 15360.0 || z >= this.originZ + 15360.0)
            && x >= this.originX
            && z >= this.originZ
            && x < this.originX + this.catchmentSize()
            && z < this.originZ + this.catchmentSize()) {
            return this.siblingHeight.applyAsDouble(x, z);
        }

        boolean useTiles = this.erosionTiles != null && !COARSE_PREVIEW.get();
        double ground = this.uncutHeight(x, z, useTiles);
        return this.glacialValley == null ? ground : this.glacialValley.shape(x, z, ground, this.v4Glaciers);
    }

    double uncutHeight(double x, double z) {
        return this.uncutHeight(x, z, false);
    }

    private double uncutHeight(double x, double z, boolean useErosionTiles) {
        if (this.landProfile != null) {
            return this.profiledHeight(x, z, true, useErosionTiles);
        }

        double relativeX = x - this.centerX;
        double relativeZ = z - this.centerZ;
        double localX = relativeX * this.cosRotation + relativeZ * this.sinRotation;
        double localZ = relativeZ * this.cosRotation - relativeX * this.sinRotation;
        double nx = localX / this.radiusX;
        double nz = localZ / this.radiusZ;
        double margin = Math.min(Math.min(x - this.originX, this.originX + 15360.0 - x), Math.min(z - this.originZ, this.originZ + 15360.0 - z));
        double edge = TerrainNoise.smoother(145.0, 780.0, margin);
        double plain = this.landFill > 0.0 ? this.plains(x, z) : 63.0;
        if (edge != 0.0 && !(nx * nx + nz * nz > 2.25)) {
            double distance = Math.sqrt(nx * nx + nz * nz);
            double coastX = localX
                + this.boundaryWarp
                    * (
                        270.0 * TerrainNoise.simplex(this.seed + 104L, localX, localZ, 3250.0)
                            + 82.0 * TerrainNoise.simplex(this.seed + 105L, localX, localZ, 930.0)
                    );
            double coastZ = localZ + this.boundaryWarp * 170.0 * TerrainNoise.simplex(this.seed + 106L, localX, localZ, 2460.0);
            double coastline = 1.0
                + this.coastRoughness
                    * (
                        TerrainNoise.simplex(this.seed + 101L, coastX, coastZ, 2710.0) * 0.19
                            + TerrainNoise.simplex(this.seed + 102L, coastX, coastZ, 870.0) * 0.075
                            + TerrainNoise.simplex(this.seed + 103L, coastX, coastZ, 262.0) * 0.017
                            + TerrainNoise.simplex(this.seed + 109L, coastX, coastZ, 135.0) * 0.0028
                    );
            double inland = this.coastOffset(coastline, distance);
            if (inland <= 0.0) {
                double floor = TerrainNoise.lerp(-46.0, plain, this.landFill);
                double coast = this.oceanFloor(x, z, inland, edge);
                return this.marineRelief == null ? this.blendLandFill(floor, coast) : this.marineFill(coast, plain);
            }

            if (this.landFill == 0.0) {
                plain = this.plains(x, z);
            }

            double uplift = TerrainNoise.smoother(-0.17, 0.63, TerrainNoise.simplex(this.seed + 114L, localX, localZ, 2460.0));
            double lowHills = 16.0 * TerrainNoise.simplex(this.seed + 110L, coastX * 0.66, coastZ, 1280.0)
                + 13.0 * TerrainNoise.simplex(this.seed + 111L, coastX, coastZ * 0.76, 459.0);
            double slopeSwell = TerrainNoise.smoother(-0.46, 0.58, TerrainNoise.simplex(this.seed + 112L, coastX, coastZ, 693.0));
            double groundX = localX * this.detailScale;
            double groundZ = localZ * this.detailScale;
            double lowlandDetail = this.terrainDetail
                * this.plainsMicrorelief
                * (0.32 + 0.68 * slopeSwell)
                * (
                    5.6 * TerrainNoise.simplex(this.seed + 115L, groundX, groundZ, 142.0)
                        + 1.5 * TerrainNoise.simplex(this.seed + 116L, groundX * 0.79, groundZ, 66.0)
                );
            double province = this.plateauProvince(coastX, coastZ);
            double plateauLift = province > 0.0 ? this.coastalPlateauLift(coastX, coastZ, province) : 0.0;
            double piedmont = plain
                + plateauLift
                + Math.min(this.relief, 9.0)
                    * (14.0 + uplift * (18.0 + 34.0 * this.heterogeneity) + lowHills * (0.45 + 0.55 * this.heterogeneity) + lowlandDetail);
            double apron = this.coastalApron(x, z, inland, province, piedmont);
            double range = 0.0;
            if (this.mountains > 0.0 && this.mountainField != null && !this.mountainField.isEmpty()) {
                double[] scratch = SAMPLE_SCRATCH.get();
                if (useErosionTiles && this.erosionTiles != null) {
                    this.erosionTiles.sample(x, z, scratch);
                } else {
                    this.mountainField.sample(x, z, scratch);
                }
                double eroded = scratch[0];
                if (eroded > 0.05) {
                    double dhdx = scratch[1];
                    double dhdz = scratch[2];
                    double incision = (useErosionTiles && this.erosionTiles != null)
                        ? Math.max(scratch[3], this.mountainField.sampleIncisionFast(x, z))
                        : scratch[3];
                    range = this.shapeErodedMountain(eroded, dhdx, dhdz, incision, localX, localZ, coastX, coastZ, x, z, apron);
                    if (range > 42.0 && this.rifts.length > 0) {
                        range = this.applyMountainRifts(localX, localZ, range, apron);
                    }
                }
            }

            double combined = apron + range;
            if (this.volcano != null) {
                combined = this.applyVolcano(x, z, combined);
            }

            double height = this.applyHeightCap(63.0 + (combined - 63.0) * this.verticalScale);
            double surface = TerrainNoise.lerp(-46.0, height, edge);
            double floor = this.landFill > 0.0 ? TerrainNoise.lerp(-46.0, plain, this.landFill) : -46.0;
            return this.blendLandFill(floor, surface);
        } else {
            double background = this.oceanFloor(x, z, -1.0, 1.0);
            return this.marineRelief == null ? TerrainNoise.lerp(background, plain, this.landFill) : this.marineFill(background, plain);
        }
    }

    private double profileCellBlend(double x, double z) {
        double margin = Math.min(Math.min(x - this.originX, this.originX + 15360.0 - x), Math.min(z - this.originZ, this.originZ + 15360.0 - z));
        return TerrainNoise.smoother(120.0, 970.0, margin);
    }

    private boolean profileVolcanoFits(double x, double z, double r) {
        for (int i = 0; i < 8; i++) {
            double rx = x + 1.35 * r * Math.cos(i * Math.PI / 4.0);
            double rz = z + 1.35 * r * Math.sin(i * Math.PI / 4.0);
            if (this.profileCellBlend(rx, rz) < 0.99 || this.landProfile.inland(rx, rz) < 0.045) {
                return false;
            }
        }

        return true;
    }

    private double profileRelief() {
        return this.landProfileId == 10 ? 0.2 : (this.landProfileId != 8 && this.landProfileId != 14 ? 1.0 : 0.5);
    }

    private double profiledHeight(double x, double z) {
        return this.profiledHeight(x, z, true, false);
    }

    private double profiledHeight(double x, double z, boolean includeRifts) {
        return this.profiledHeight(x, z, includeRifts, false);
    }

    private double profiledHeight(double x, double z, boolean includeRifts, boolean useErosionTiles) {
        double sea = 63.0;
        double inland = this.landProfile.inland(x, z);
        if (inland <= 0.0) {
            return Math.min(62.95, this.oceanFloor(x, z, inland, 1.0));
        }

        double local = this.profileCellBlend(x, z);
        double attenuation = this.profileRelief();
        double hills = 12.0 * TerrainNoise.simplex(this.worldSeed + 82173L, x, z, 1650.0) + 4.0 * TerrainNoise.simplex(this.worldSeed + 82174L, x, z, 480.0);
        double uplift = TerrainNoise.smoother(-0.32, 0.67, TerrainNoise.simplex(this.worldSeed + 82175L, x, z, 2360.0));
        double lowland = Math.max(5.0, this.plains(x, z) - 63.0 + Math.min(this.relief, 9.0) * (8.0 + hills + uplift * (10.0 + 16.0 * this.heterogeneity)));
        double province = this.plateauProvince(x, z) * local * attenuation;
        double plateau = province > 0.0 ? this.coastalPlateauLift(x, z, province) : 0.0;
        double apron = this.coastalApron(x, z, inland, province, 63.0 + lowland * attenuation + plateau);
        double range = 0.0;
        if (local > 0.0 && inland > 0.018 && this.mountains > 0.001 && this.mountainField != null && !this.mountainField.isEmpty()) {
            double[] scratch = SAMPLE_SCRATCH.get();
            if (useErosionTiles && this.erosionTiles != null) {
                this.erosionTiles.sample(x, z, scratch);
            } else {
                this.mountainField.sample(x, z, scratch);
            }
            if (scratch[0] > 0.05) {
                double rx = x - this.centerX;
                double rz = z - this.centerZ;
                double lx = rx * this.cosRotation + rz * this.sinRotation;
                double lz = rz * this.cosRotation - rx * this.sinRotation;
                double incision = (useErosionTiles && this.erosionTiles != null)
                    ? Math.max(scratch[3], this.mountainField.sampleIncisionFast(x, z))
                    : scratch[3];
                double shape = this.shapeErodedMountain(scratch[0], scratch[1], scratch[2], incision, lx, lz, lx, lz, x, z, apron);
                if (includeRifts && shape > 42.0 && this.rifts.length > 0) {
                    shape = this.applyMountainRifts(lx, lz, shape, apron);
                }

                range = attenuation * local * TerrainNoise.smoother(0.018, 0.15, inland) * Math.max(0.0, shape);
            }
        }

        double combined = apron + range;
        if (this.volcano != null) {
            combined = this.applyVolcano(x, z, combined);
        }

        double h = 63.0 + Math.max(0.01, (combined - 63.0) * this.verticalScale);
        double starterRadius = Math.hypot(x - 6500.0, z - 10400.0);
        if (starterRadius < 560.0) {
            double strength = (1.0 - TerrainNoise.smoother(220.0, 560.0, starterRadius)) * TerrainNoise.smoother(0.0, 0.026, inland);
            h = TerrainNoise.lerp(h, 71.0 + hills * 0.18, strength);
        }

        return this.applyHeightCap(h);
    }

    private double coastalApron(double x, double z, double inland, double province, double piedmont) {
        double sea = 63.0;
        double width = TerrainNoise.lerp(0.082 * this.coastApron, 0.016, province);
        double wx = x * this.scale;
        double wz = z * this.scale;
        double beachStyle = 0.0;
        double covePocket = 0.0;
        boolean coastalV4 = this.v4Glaciers && province < 0.72 && inland > 0.0 && inland < width * 1.92;
        if (coastalV4) {
            // Variable shoreline beach widths & sheltered sandy coves along ordinary coasts (not just under sea cliffs!)
            double nonCliff = 1.0 - TerrainNoise.smoother(0.14, 0.72, province);
            double macroCoast = 0.5 + 0.36 * TerrainNoise.simplex(this.worldSeed + 8811L, wx, wz, 560.0)
                + 0.14 * TerrainNoise.simplex(this.worldSeed + 8813L, wx, wz, 165.0);
            beachStyle = TerrainNoise.clamp(macroCoast, 0.0, 1.0) * nonCliff;
            double coveRaw = TerrainNoise.simplex(this.worldSeed + 8817L, wx, wz, 118.0)
                + 0.35 * TerrainNoise.simplex(this.worldSeed + 8819L, wx, wz, 46.0);
            covePocket = TerrainNoise.smoother(0.18, 0.86, coveRaw) * nonCliff;
            double widthMul = TerrainNoise.lerp(0.68, 1.55, beachStyle) + 0.35 * covePocket;
            width *= TerrainNoise.lerp(1.0, widthMul, nonCliff);
        }
        double t = TerrainNoise.clamp(inland / width, 0.0, 1.0);
        double rise;
        if (coastalV4 && t < 1.0) {
            // Blend from steep convex shore on rocky headlands -> gentle concave beach shelf on wide beaches & coves
            double convexRise = t * (1.85 - 0.85 * t);
            double concaveRise = Math.pow(t, 1.58);
            double gentleFactor = TerrainNoise.clamp(beachStyle * 0.82 + covePocket * 0.58, 0.0, 1.0);
            double shoreRise = TerrainNoise.lerp(convexRise, concaveRise, gentleFactor);
            rise = TerrainNoise.lerp(shoreRise, TerrainNoise.smoother(0.0, 1.0, t), province);
        } else {
            rise = TerrainNoise.lerp(t * (1.85 - 0.85 * t), TerrainNoise.smoother(0.0, 1.0, t), province);
        }
        double cliff = TerrainNoise.smoother(0.16, 0.7, province)
            * TerrainNoise.smoother(0.0, 22.0, this.coastalPlateauMax)
            * (1.0 - TerrainNoise.smoother(0.65, 1.0, this.landFill));
        if (cliff > 0.0) {
            double face = 1.0;
            if (inland < 0.04) {
                double seaward = 0.0;

                for (int dx = -1; dx <= 1; dx++) {
                    for (int dz = -1; dz <= 1; dz++) {
                        if (dx != 0 || dz != 0) {
                            double step = (dx != 0 && dz != 0 ? 34 : 48) / this.scale;
                            seaward = Math.min(seaward, this.inlandAt(x + dx * step, z + dz * step));
                        }
                    }
                }

                if (seaward < 0.0) {
                    double distance = 48.0 * inland / (inland - seaward);
                    double weathering = TerrainNoise.simplex(this.seed + 341L, wx, wz, 126.0) * 0.65
                        + TerrainNoise.simplex(this.seed + 343L, wx, wz, 42.0) * 0.25
                        + TerrainNoise.simplex(this.seed + 344L, wx, wz, 15.0) * 0.1;
                    double cove = TerrainNoise.smoother(-0.65, 0.7, weathering);
                    double toe = 1.5 + 6.0 * cove;
                    double span = TerrainNoise.clamp((10.0 + 19.0 * cove) * Math.sqrt(this.coastApron), 8.0, 36.0);
                    face = TerrainNoise.lerp(TerrainNoise.smoother(toe, toe + span, distance), 1.0, TerrainNoise.smoother(0.022, 0.04, inland));
                }
            }

            rise = TerrainNoise.lerp(rise, face, cliff);
        }

        double out = TerrainNoise.lerp(sea, Math.max(sea, piedmont), rise);

        // Coastal zone microrelief (v4+): gentle storm berm ridge + backshore dune hummocks/undulations,
        // strictly >= sea + 0.01 so waterline invariant (inland < 0) == seaWater() always holds.
        if (this.v4Glaciers && inland > 0.0 && t < 0.98 && cliff < 0.25) {
            double nonCliff = 1.0 - TerrainNoise.smoother(0.05, 0.25, cliff);
            double fadeEnds = TerrainNoise.smoother(0.03, 0.14, t) * (1.0 - TerrainNoise.smoother(0.55, 0.96, t));
            if (fadeEnds > 0.0) {
                // Gentle foreshore storm berm ridge & shallow back-berm swell (calm slope so sandy beaches stay BEACH!)
                double bermEnv = TerrainNoise.smoother(0.06, 0.16, t) * (1.0 - TerrainNoise.smoother(0.20, 0.40, t));
                double bermWave = 0.65 + 0.35 * TerrainNoise.simplex(this.worldSeed + 8821L, wx, wz, 76.0);
                double berm = bermEnv * (0.28 + 0.52 * beachStyle + 0.28 * covePocket) * bermWave;
                // Broad, gently rolling backshore dune undulations on wider sandy beaches
                double hummockEnv = TerrainNoise.smoother(0.20, 0.42, t) * (1.0 - TerrainNoise.smoother(0.64, 0.95, t));
                double hummock = TerrainNoise.simplex(this.worldSeed + 8823L, wx * 0.85, wz * 1.15, 54.0) * 0.68
                    + TerrainNoise.simplex(this.worldSeed + 8827L, wx, wz, 26.0) * 0.32;
                double duneLift = hummockEnv * (0.22 + 0.95 * beachStyle + 0.42 * covePocket) * hummock;
                // Subtle rocky shore micro-bench on narrow headlands
                double rockStep = (1.0 - beachStyle) * fadeEnds * 0.55 * TerrainNoise.simplex(this.worldSeed + 8831L, wx, wz, 26.0);
                out = Math.max(sea + 0.05, out + nonCliff * (berm + duneLift + rockStep));
            }
        }
        return out;
    }

    private double coastOffset(double coastline, double distance) {
        double inland = coastline - distance;
        return this.marineRelief != null && !(distance <= 1.28) ? TerrainNoise.lerp(inland, -1.0, TerrainNoise.smoother(1.28, 1.5, distance)) : inland;
    }

    private double marineFill(double coast, double plain) {
        if (this.landFill == 0.0) {
            return coast;
        }

        double lower = TerrainNoise.lerp(Math.min(-46.0, coast), plain, this.landFill);
        return this.blendLandFill(lower, coast);
    }

    private double blendLandFill(double floor, double surface) {
        double width = 64.0 * this.landFill;
        if (width != 0.0 && !(surface <= -46.0)) {
            width *= TerrainNoise.smoother(-46.0, 63.0, surface);
            return width < 0.001 ? Math.max(floor, surface) : TerrainNoise.smoothMaximum(floor, surface, width);
        } else {
            return Math.max(floor, surface);
        }
    }

    private double plains(double x, double z) {
        double lowlandRelief = Math.min(this.relief, 3.2);
        double broad = TerrainNoise.simplex(this.worldSeed + 901L, x, z, 7150.0 * this.plainsWaveScale);
        double quiet = TerrainNoise.lerp(0.14, 1.0, TerrainNoise.smoother(-0.49, 0.66, TerrainNoise.simplex(this.worldSeed + 903L, x, z, 3230.0)));
        double u = x * 0.936 + z * 0.352;
        double v = z * 0.936 - x * 0.352;
        double warp = 175.0 * TerrainNoise.simplex(this.worldSeed + 905L, x, z, 1650.0);
        double waves = TerrainNoise.simplex(this.worldSeed + 902L, u * 0.44, v + warp, 1810.0 * this.plainsWaveScale);
        double rise = TerrainNoise.smoother(-0.19, 0.65, TerrainNoise.simplex(this.worldSeed + 906L, u, v, 610.0));
        double hollows = TerrainNoise.smoother(0.03, 0.69, -TerrainNoise.simplex(this.worldSeed + 907L, u * 0.62, v + warp, 435.0));
        double swale = 1.0 - TerrainNoise.smoother(0.1, 0.39, Math.abs(TerrainNoise.simplex(this.worldSeed + 908L, u * 0.36, v + warp, 281.0)));
        double oldChannel = swale * TerrainNoise.smoother(-0.37, 0.42, -waves) * (1.0 - rise);
        double floor = this.plainsFloor
            + lowlandRelief
                * (
                    12.0 * broad * this.plainsBroadWeight
                        + 8.5 * waves * this.plainsRollWeight
                        + this.heterogeneity * quiet * (11.0 * rise - 7.0 * hollows - 3.4 * oldChannel)
                );
        double micro = this.plainsMicrorelief
            * this.terrainDetail
            * (0.4 + 0.6 * quiet)
            * (
                2.65 * TerrainNoise.simplex(this.worldSeed + 909L, u * this.detailScale, v * this.detailScale, 143.0)
                    + 0.82 * TerrainNoise.simplex(this.worldSeed + 910L, u * this.detailScale, v * this.detailScale, 53.0)
            );
        return TerrainNoise.smoothMaximum(floor, 68.2 + 0.72 * waves, 8.0) + lowlandRelief * micro;
    }

    private void sampleTectonicUplift(double x, double z, double[] out) {
        double relativeX = x - this.centerX;
        double relativeZ = z - this.centerZ;
        double localX = relativeX * this.cosRotation + relativeZ * this.sinRotation;
        double localZ = relativeZ * this.cosRotation - relativeX * this.sinRotation;
        double nx = localX / this.radiusX;
        double nz = localZ / this.radiusZ;
        double margin = Math.min(Math.min(x - this.originX, this.originX + 15360.0 - x), Math.min(z - this.originZ, this.originZ + 15360.0 - z));
        double edge = TerrainNoise.smoother(260.0, 960.0, margin);
        if (!(edge <= 0.0) && !(nx * nx + nz * nz > 1.95)) {
            double coastX = localX
                + this.boundaryWarp
                    * (
                        270.0 * TerrainNoise.simplex(this.seed + 104L, localX, localZ, 3250.0)
                            + 82.0 * TerrainNoise.simplex(this.seed + 105L, localX, localZ, 930.0)
                    );
            double coastZ = localZ + this.boundaryWarp * 170.0 * TerrainNoise.simplex(this.seed + 106L, localX, localZ, 2460.0);
            double coastline = 1.0
                + this.coastRoughness
                    * (
                        TerrainNoise.simplex(this.seed + 101L, coastX, coastZ, 2710.0) * 0.19
                            + TerrainNoise.simplex(this.seed + 102L, coastX, coastZ, 870.0) * 0.075
                            + TerrainNoise.simplex(this.seed + 103L, coastX, coastZ, 262.0) * 0.017
                    );
            double inland = coastline - Math.sqrt(nx * nx + nz * nz);
            if (inland <= 0.008) {
                out[0] = 0.0;
                out[1] = 0.5;
                out[2] = 0.5;
            } else {
                double warpX = this.v3Mountains
                    ? coastX
                        + 620.0 * TerrainNoise.simplex(this.seed + 711L, localX, localZ, 3650.0)
                        + 235.0 * TerrainNoise.simplex(this.seed + 712L, localX, localZ, 1480.0)
                    : coastX
                        + 420.0 * TerrainNoise.simplex(this.seed + 711L, localX, localZ, 2350.0)
                        + 165.0 * TerrainNoise.simplex(this.seed + 712L, localX, localZ, 890.0);
                double warpZ = this.v3Mountains
                    ? coastZ
                        + 620.0 * TerrainNoise.simplex(this.seed + 713L, localX, localZ, 3650.0)
                        + 235.0 * TerrainNoise.simplex(this.seed + 714L, localX, localZ, 1480.0)
                    : coastZ
                        + 420.0 * TerrainNoise.simplex(this.seed + 713L, localX, localZ, 2350.0)
                        + 165.0 * TerrainNoise.simplex(this.seed + 714L, localX, localZ, 890.0);
                double macroRidges = this.v3Mountains
                    ? TerrainNoise.ridgedMultifractal(this.seed + 721L, warpX, warpZ, 2950.0, 4, 1.95)
                    : TerrainNoise.ridgedMultifractal(this.seed + 721L, warpX, warpZ, 1950.0, 4, 2.15);
                double spurRidges = this.v3Mountains
                    ? TerrainNoise.ridgedMultifractal(this.seed + 725L, warpX * 0.85 - warpZ * 0.52, warpZ * 0.85 + warpX * 0.52, 1480.0, 3, 1.92)
                    : 0.0;
                double clusterMod = 0.42
                    + 0.58 * TerrainNoise.smoother(-0.35, 0.55, TerrainNoise.simplex(this.seed + 729L, warpX, warpZ, this.v3Mountains ? 4150.0 : 2650.0));
                double alpineWeight = TerrainNoise.smoother(-0.38, 0.48, TerrainNoise.simplex(this.seed + 735L, warpX, warpZ, this.v3Mountains ? 4400.0 : 3100.0));
                double intermontaneKeep = 1.0;
                if (this.v3Mountains) {
                    // Wide longitudinal intermontane troughs separate parallel ranges into breathable alpine valleys
                    double troughSignal = Math.abs(TerrainNoise.simplex(this.seed + 739L, warpX * 0.82 + warpZ * 0.35, warpZ * 0.82 - warpX * 0.35, 3550.0));
                    double troughMask = 1.0 - TerrainNoise.smoother(0.06, 0.28, troughSignal);
                    double troughRegion = TerrainNoise.smoother(-0.15, 0.55, TerrainNoise.simplex(this.seed + 740L, warpX, warpZ, 4800.0));
                    intermontaneKeep = 1.0 - 0.52 * troughMask * troughRegion;
                }
                double headroom = Math.max(140.0, (this.maxSolidY - 63.0 - 90.0) / Math.max(0.25, this.verticalScale));
                double tierScale = headroom <= 1550.0 ? TerrainNoise.clamp(headroom / 1180.0, 0.18, 1.0) : TerrainNoise.clamp(headroom / 1180.0, 1.0, 3.2);
                double range = 0.0;

                for (int i = 0; i < this.ridges.length; i++) {
                    Island.RidgeSpec spec = this.ridges[i];
                    double interior = spec.coastal ? TerrainNoise.smoother(0.008, 0.16, inland) : TerrainNoise.smoother(0.045, 0.28, inland);
                    if (!(interior <= 0.0)) {
                        double dx = localX - spec.offX;
                        double dz = localZ - spec.offZ;
                        double rx = dx * spec.cos + dz * spec.sin;
                        double rz = dz * spec.cos - dx * spec.sin;
                        double endTaper = 1.0 - TerrainNoise.smoother(spec.halfSpan * (this.v3Mountains ? 0.72 : 0.65), spec.halfSpan * (this.v3Mountains ? 1.42 : 1.22), Math.abs(rx));
                        if (!(endTaper <= 0.0)) {
                            long rs = spec.salt;
                            double along = rx / Math.max(0.001, spec.stretch);
                            double crest = this.v3Mountains
                                ? 1480.0 * TerrainNoise.simplex(rs + 120L, along, 410.0, 5800.0)
                                    + 590.0 * TerrainNoise.simplex(rs + 121L, along, 1270.0, 2450.0)
                                    + 260.0 * this.heterogeneity * TerrainNoise.simplex(rs + 125L, along, 270.0, 1120.0)
                                : 1080.0 * TerrainNoise.simplex(rs + 120L, along, 410.0, 4200.0)
                                    + 420.0 * TerrainNoise.simplex(rs + 121L, along, 1270.0, 1780.0)
                                    + 190.0 * this.heterogeneity * TerrainNoise.simplex(rs + 125L, along, 270.0, 740.0);
                            double crestOffset = rz - crest;
                            double maxFoot = (this.v3Mountains ? 9800.0 : 4800.0) * spec.widthScale + (this.v3Mountains ? 3400.0 : 2400.0);
                            if (!(Math.abs(crestOffset) > maxFoot)) {
                                double beltWidth = TerrainNoise.clamp(
                                    TerrainNoise.lerp(this.v3Mountains ? 2050.0 : 1520.0, this.v3Mountains ? 3150.0 : 2350.0, TerrainNoise.smoother(0.08, 0.65, inland))
                                        * spec.widthScale
                                        * Math.exp((this.v3Mountains ? -0.12 : -0.22) * this.peakShape),
                                    240.0,
                                    this.v3Mountains ? 8800.0 : 8448.0
                                );
                                double asym = TerrainNoise.simplex(rs + 132L, along, crest * 0.45, this.v3Mountains ? 3600.0 : 2600.0);
                                double cuestaFactor = (1.0 - alpineWeight) * (this.v3Mountains ? 0.56 : 0.42);
                                double sideSign = Math.tanh(crestOffset / (this.v3Mountains ? 680.0 : 520.0));
                                double asymMult;
                                if (this.v3Mountains) {
                                    // Tectonic scarp-vs-dip asymmetry (0.72x..1.62x): clearly asymmetric ranges
                                    // without compressing the steeper side into an abrupt vertical wall against plains.
                                    double ridgePolarity = TerrainNoise.signed(TerrainNoise.mix(rs + 131L)) * 0.36 + 0.30 * asym;
                                    asymMult = TerrainNoise.clamp(1.0 + (ridgePolarity + cuestaFactor * 0.45) * sideSign, 0.72, 1.62);
                                } else {
                                    asymMult = 1.0 + (0.28 * asym + cuestaFactor) * sideSign;
                                }
                                double effWidth = beltWidth * asymMult;
                                double normDist = Math.abs(crestOffset) / Math.max(180.0, effWidth);
                                double maxNorm = this.v3Mountains ? 2.85 : 1.35;
                                if (!(normDist >= maxNorm)) {
                                    double candidate;
                                    if (this.v3Mountains) {
                                        // Smooth concave alpine-to-lowland transition: pyramidal peaks above,
                                        // followed by a gentle concave power-law pediment (1-t)^2.7 and rolling foothill
                                        // undulations that dissolve seamlessly into surrounding steppes/plains/forests.
                                        double t = TerrainNoise.clamp(normDist / 2.82, 0.0, 1.0);
                                        double oneMinusT = 1.0 - t;
                                        double softToe = oneMinusT * oneMinusT * Math.pow(oneMinusT, 0.75);
                                        double tPeak = Math.sqrt(t * t + 0.0018) - 0.04243;
                                        double flankExp = TerrainNoise.lerp(2.45, 1.75, TerrainNoise.clamp((asymMult - 0.72) / 0.90, 0.0, 1.0));
                                        double concaveSpine = Math.exp(-flankExp * Math.max(0.0, tPeak)) * (1.0 - TerrainNoise.smoother(0.38, 0.96, t));
                                        double massifMask = 0.24
                                            + 0.76
                                                * TerrainNoise.smoother(
                                                    -0.26,
                                                    0.58,
                                                    TerrainNoise.simplex(rs + 122L, along, 170.0, 3900.0)
                                                        + 0.35 * TerrainNoise.simplex(rs + 126L, warpX, warpZ, 1850.0)
                                                );
                                        double ridgeShape = Math.pow(macroRidges, 0.92);
                                        double peakCore = concaveSpine * (0.28 + 0.72 * ridgeShape) * massifMask * clusterMod;

                                        // Wide concave piedmont & rolling foothill transition apron on ALL sides
                                        double dipFoothillBoost = TerrainNoise.lerp(0.92, 1.32, TerrainNoise.clamp((asymMult - 0.72) / 0.90, 0.0, 1.0));
                                        double rollingHills = 0.50 + 0.50 * TerrainNoise.smoother(-0.40, 0.55, TerrainNoise.simplex(rs + 139L, warpX, warpZ, 1450.0));
                                        double spurBlend = 0.34 + 0.66 * (0.50 * macroRidges + 0.50 * spurRidges);
                                        double foothillApron = this.foothills
                                            * dipFoothillBoost
                                            * softToe
                                            * TerrainNoise.smoother(0.04, 0.32, t)
                                            * (0.58 * spurBlend + 0.42 * rollingHills)
                                            * (0.45 + 0.55 * massifMask);
                                        candidate = (peakCore * 1380.0 + foothillApron * 245.0)
                                            * intermontaneKeep
                                            * tierScale
                                            * this.mountains
                                            * this.ridgeStrength
                                            * spec.strength
                                            * interior
                                            * endTaper;
                                    } else {
                                        double env = 1.0 - TerrainNoise.smoother(0.0, 1.28, normDist);
                                        double concaveEnv = env * env * (0.45 + 0.55 * env);
                                        double massifMask = 0.28
                                            + 0.72
                                                * TerrainNoise.smoother(
                                                    -0.3,
                                                    0.58,
                                                    TerrainNoise.simplex(rs + 122L, along, 170.0, 2650.0)
                                                        + 0.35 * TerrainNoise.simplex(rs + 126L, warpX, warpZ, 1180.0)
                                                );
                                        double peakCore = concaveEnv * (0.34 + 0.66 * macroRidges) * massifMask * clusterMod;
                                        double foothillApron = this.foothills * env * (1.0 - concaveEnv) * (0.45 + 0.55 * macroRidges) * 0.22;
                                        candidate = (peakCore * 1120.0 + foothillApron * 420.0)
                                            * tierScale
                                            * this.mountains
                                            * this.ridgeStrength
                                            * spec.strength
                                            * interior
                                            * endTaper;
                                    }
                                    if (i == 0 && candidate > 0.0) {
                                        candidate *= this.ridgeConnection(localX - spec.offX, localZ - spec.offZ);
                                    }

                                    if (candidate > 0.0) {
                                        // Smaller smoothMaximum radius in v3 preserves deep, spacious intermontane valleys
                                        // between neighboring ranges instead of fusing them into a raised saddle.
                                        range = range == 0.0 ? candidate : TerrainNoise.smoothMaximum(range, candidate, (this.v3Mountains ? 48.0 : 75.0) * tierScale);
                                    }
                                }
                            }
                        }
                    }
                }

                double worldX = (x - 6500.0) * this.scale;
                double worldZ = (z - 10400.0) * this.scale;
                double rock = RockStrata.bedrockResistance(this.worldSeed, worldX, 63.0 + range, worldZ, this.resistanceThickness);
                double provinceRock = TerrainNoise.clamp(
                    rock * 0.72 + 0.28 * (0.5 + 0.5 * TerrainNoise.simplex(this.seed + 741L, warpX, warpZ, 1600.0)), 0.15, 1.0
                );
                out[0] = Math.max(0.0, range * edge);
                out[1] = provinceRock;
                out[2] = alpineWeight;
            }
        } else {
            out[0] = 0.0;
            out[1] = 0.5;
            out[2] = 0.5;
        }
    }

    private double shapeErodedMountain(
        double base, double dhdx, double dhdz, double incision, double localX, double localZ, double warpX, double warpZ, double x, double z, double apron
    ) {
        double activeSlope = this.slopeComplexity * TerrainNoise.smoother(22.0, 240.0, base);
        if (activeSlope <= 0.0) {
            return base;
        }

        double worldX = (x - 6500.0) * this.scale;
        double worldZ = (z - 10400.0) * this.scale;
        double rock = RockStrata.bedrockResistance(this.worldSeed, worldX, apron + base, worldZ, this.resistanceThickness);
        double gradMag = Math.hypot(dhdx, dhdz);
        double slopeSteep = TerrainNoise.smoother(0.1, 0.58, gradMag / Math.max(0.5, this.scale));
        double softNorm = Math.hypot(gradMag, 0.55 * Math.max(0.5, this.scale));
        double dirX = -dhdx / softNorm;
        double dirZ = -dhdz / softNorm;
        double advX = warpX + dirX * 14.0;
        double advZ = warpZ + dirZ * 14.0;
        double[] gradScratch = SAMPLE_SCRATCH.get();
        double shaped;
        double dipFacing = dirX * this.dipCos + dirZ * this.dipSin;
        double scarpExposure = TerrainNoise.smoother(-0.15, 0.65, dipFacing) * slopeSteep;
        double strataBand = TerrainNoise.simplex(this.seed + 831L, warpX * 0.85, warpZ * 0.85, 115.0) * 0.65
            + TerrainNoise.simplex(this.seed + 832L, localX, localZ, 52.0) * 0.25;
        double heightScale = this.v3Mountains
            ? TerrainNoise.clamp(base / 320.0, 0.24, 1.32)
            : TerrainNoise.clamp(base / 320.0, 0.22, 1.25);
        if (this.v3Mountains) {
            // Fine rock micro-relief ONLY — primary arêtes, gullies, couloirs, and concave talus fans are
            // physically carved by AlpineErosionTiles. Skip synthetic fault scarps, shelf terraces, and
            // noise ravines in v3 so cliff faces never look artificially sliced or stepped.
            double advWorldX = worldX + dirX * 12.0;
            double advWorldZ = worldZ + dirZ * 12.0;
            double microRock = (1.0 - Math.abs(TerrainNoise.simplex(this.seed + 812L, advWorldX, advWorldZ, 44.0)) - 0.45) * 3.4
                + TerrainNoise.simplex(this.seed + 815L, advWorldX, advWorldZ, 19.0) * 1.2;
            double rockFace = slopeSteep * TerrainNoise.smoother(50.0, 185.0, base) * this.terrainDetail * (0.55 + 0.45 * rock);
            double strataCrag = rock * scarpExposure * (3.8 + 2.8 * this.terrainDetail) * strataBand * TerrainNoise.smoother(95.0, 240.0, base);
            return Math.max(0.0, base + activeSlope * heightScale * (microRock * rockFace + strataCrag));
        } else {
            double ridgeMask = (1.0 - 0.58 * incision) * TerrainNoise.smoother(35.0, 240.0, base);
            double swiss = TerrainNoise.swissRidged(this.seed + 821L, advX, advZ, 260.0, 3, 10.0, 0.58, gradScratch);
            double alpineFacets = (swiss - 0.42) * 30.0 * ridgeMask * this.terrainDetail * (0.65 + 0.5 * rock);
            double buttress = 1.0 - Math.abs(TerrainNoise.simplex(this.seed + 811L, advX, advZ, 175.0));
            double microChute = 1.0 - Math.abs(TerrainNoise.simplex(this.seed + 812L, advX * 0.92 + advZ * 0.38, advZ * 0.92 - advX * 0.38, 84.0));
            double couloirDetail = ((buttress * buttress - 0.38) * 12.0 + (microChute * microChute - 0.35) * 4.0)
                * slopeSteep
                * this.terrainDetail
                * (0.55 + 0.55 * rock);
            double valleyScour = incision * slopeSteep * (9.0 + 13.0 * this.erosion) * (1.1 - 0.5 * rock) * (1.0 - buttress);
            double strataCrag = rock * scarpExposure * (10.0 + 8.0 * this.terrainDetail) * strataBand;
            shaped = base + activeSlope * heightScale * (alpineFacets + couloirDetail - valleyScour + strataCrag);
        }
        double uplands = TerrainNoise.smoother(this.v3Mountains ? 175.0 : 95.0, this.v3Mountains ? 390.0 : 310.0, base);
        if (this.cliffFrequency > 0.0 && uplands > 0.0) {
            double fault = TerrainNoise.simplex(this.seed + 153L, warpX * 0.72 + warpZ * 0.36, warpZ * 1.49, 360.0);
            double fracture = TerrainNoise.simplex(this.seed + 154L, warpX, warpZ, 108.0) * 0.1;
            double scarp = TerrainNoise.smoother(-0.075, 0.095, fault + fracture) * (1.0 - TerrainNoise.smoother(0.22, 0.66, fault))
                - 0.2 * TerrainNoise.smoother(-0.4, -0.075, fault);
            double wallProvince = TerrainNoise.smoother(
                1.0 - 2.0 * this.cliffFrequency,
                1.28 - 2.0 * this.cliffFrequency,
                TerrainNoise.simplex(this.seed + 155L, warpX, warpZ, 1540.0) + (rock - 0.54) * 0.9
            );
            shaped += uplands * this.cliffHeight * (this.v3Mountains ? 0.28 : 0.44) * heightScale * wallProvince * scarp * (0.55 + 0.45 * scarpExposure);
        }

        if (this.shelfHeight >= 1.0 && this.shelfSize > 0.0 && this.shelfFrequency > 0.0 && uplands > 0.0) {
            double benchProvince = TerrainNoise.smoother(
                1.0 - 2.0 * this.shelfFrequency,
                1.25 - 2.0 * this.shelfFrequency,
                TerrainNoise.simplex(this.seed + 157L, warpX, warpZ, 1720.0) + 0.12 * strataBand
            );
            double dipTilt = (localX * this.dipCos + localZ * this.dipSin) * 0.045;
            double benchSlope = dipTilt
                + 16.0 * TerrainNoise.simplex(this.seed + 158L, warpX, warpZ, 640.0)
                + 5.0 * TerrainNoise.simplex(this.seed + 159L, warpX, warpZ, 337.0);
            double levels = (shaped - benchSlope) / this.shelfHeight;
            double floor = Math.floor(levels);
            double fraction = levels - floor;
            double ledgeWidth = 0.35 * Math.tanh(this.shelfSize * 1.25);
            double terrace = (floor + TerrainNoise.lerp(fraction, TerrainNoise.smoother(ledgeWidth, 1.0 - ledgeWidth, fraction), 0.9)) * this.shelfHeight
                + benchSlope;
            double benchWeight = uplands * benchProvince * (0.25 + 0.45 * scarpExposure) * (1.0 - 0.65 * incision) * slopeSteep;
            shaped = TerrainNoise.lerp(shaped, terrace, TerrainNoise.clamp(benchWeight, 0.0, 0.42));
        }

        if (this.gorgeDepth > 0.0 && uplands > 0.0) {
            double line = Math.abs(TerrainNoise.simplex(this.seed + 161L, warpX * 0.6, warpZ + 0.4 * warpX, 520.0) + 0.09 * strataBand);
            double ravine = 1.0 - TerrainNoise.smoother(0.032 * this.gorgeWidth, 0.22 * this.gorgeWidth, line);
            double run = TerrainNoise.smoother(-0.28, 0.43, TerrainNoise.simplex(this.seed + 162L, warpX, warpZ, 870.0));
            shaped -= uplands * this.gorgeDepth * (this.v3Mountains ? 0.16 : 0.56) * heightScale * ravine * run * TerrainNoise.lerp(1.0, 0.55, rock);
        }

        return Math.max(0.0, shaped);
    }

    private double ridgeConnection(double localX, double localZ) {
        if (this.ridgeBreaks.length != 0 && this.ridgeGapHalfWidth != 0.0 && this.ridgeGapDepth != 0.0) {
            double warp = 145.0 * TerrainNoise.simplex(this.seed + 172L, localZ, 815.0, 1170.0)
                + 45.0 * TerrainNoise.simplex(this.seed + 173L, localZ, 380.0, 420.0);
            double coordinate = localX + warp;
            double nearest = Double.POSITIVE_INFINITY;

            for (double gap : this.ridgeBreaks) {
                nearest = Math.min(nearest, Math.abs(coordinate - gap));
            }

            double flank = this.ridgeGapHalfWidth * (2.1 + 0.24 * TerrainNoise.simplex(this.seed + 177L, localZ, 105.0, 870.0));
            return 1.0 - this.ridgeGapDepth * (1.0 - TerrainNoise.smoother(this.ridgeGapHalfWidth * 0.66, flank, nearest));
        } else {
            return 1.0;
        }
    }

    private static double riftOffset(Island.MountainRift rift, double along) {
        return 92.0 * TerrainNoise.simplex(rift.salt + 11L, along, 17.0, 390.0)
            + 34.0 * TerrainNoise.simplex(rift.salt + 12L, along, 89.0, 132.0)
            + 11.0 * TerrainNoise.simplex(rift.salt + 13L, along, 5.0, 44.0);
    }

    private double applyMountainRifts(double localX, double localZ, double range, double apron) {
        double mountainMask = this.v3Mountains
            ? TerrainNoise.smoother(240.0, 480.0, range)
            : TerrainNoise.smoother(42.0, 130.0, range);
        if (mountainMask <= 0.0) {
            return range;
        }

        double maxCut = 0.0;

        for (Island.MountainRift rift : this.rifts) {
            double dx = localX - rift.cx;
            double dz = localZ - rift.cz;
            double along = dx * rift.cos + dz * rift.sin;
            if (!(Math.abs(along) > rift.halfLength * 1.25)) {
                double across = dz * rift.cos - dx * rift.sin;
                double kink = riftOffset(rift, along);
                double dist = Math.abs(across - kink);
                double widthMult = this.v3Mountains ? 2.4 : 1.0;
                double localHalfW = rift.halfWidth * widthMult * (0.78 + 0.44 * (0.5 + 0.5 * TerrainNoise.simplex(rift.salt + 14L, along, 41.0, 165.0)));
                if (!(dist > localHalfW * 1.65)) {
                    double endFade = 1.0 - TerrainNoise.smoother(rift.halfLength * 0.68, rift.halfLength * 1.18, Math.abs(along));
                    if (!(endFade <= 0.0)) {
                        double wall = 1.0 - TerrainNoise.smoother(
                            localHalfW * (this.v3Mountains ? 0.18 : 0.22),
                            localHalfW * (this.v3Mountains ? 1.55 : 1.5),
                            dist
                        );
                        double wallProfile = Math.pow(wall, this.v3Mountains ? 2.6 : 1.3);
                        double floorJagged = 1.0 + 0.14 * TerrainNoise.simplex(rift.salt + 15L, localX, localZ, 38.0);
                        double depthCap = this.v3Mountains ? Math.min(rift.depth * 0.35, range * 0.22) : rift.depth;
                        double cut = depthCap * wallProfile * endFade * mountainMask * floorJagged;
                        if (cut > maxCut) {
                            maxCut = cut;
                        }
                    }
                }
            }
        }

        if (maxCut <= 0.0) {
            return range;
        }

        double minRange = Math.max(0.0, 81.0 - apron);
        return Math.max(minRange, range - maxCut);
    }

    private double ridgeProfile(double offset, double width) {
        double t = Math.abs(offset) / width;
        double rolling = 1.0 - TerrainNoise.smoother(0.03, 1.0, t);
        double acute = 1.0 - TerrainNoise.smooth(0.0, 1.0, t / 0.63);
        return TerrainNoise.lerp(rolling * rolling, acute, TerrainNoise.clamp(0.25 + this.peakShape * 0.18, 0.0, 0.92));
    }

    record CoastalSample(double drop, double inland) {
        static final Island.CoastalSample NONE = new Island.CoastalSample(0.0, 1.0);
    }

    record MountainRift(double cx, double cz, double cos, double sin, double halfLength, double halfWidth, double depth, long salt) {
    }

    private record RidgeSpec(
        double offX, double offZ, double cos, double sin, double strength, double widthScale, double stretch, double halfSpan, boolean coastal, long salt
    ) {
    }

    record VolcanoSample(double influence, double calderaMask, double lavaChannel, boolean inCaldera, boolean active, int fluidY) {
        static final Island.VolcanoSample NONE = new Island.VolcanoSample(0.0, 0.0, 0.0, false, false, Integer.MIN_VALUE);
    }

    record VolcanoSpec(
        double worldX,
        double worldZ,
        double radius,
        double calderaRadius,
        double baseElevation,
        double height,
        double calderaDepth,
        double notchAngle,
        boolean active,
        long salt
    ) {
    }
}
