package dev.stratafront.terrain;

import dev.stratafront.terrain.CaveEntrances.Passage;
import dev.stratafront.terrain.TectonicCaveGenerator.Column;
import dev.stratafront.terrain.TectonicCaveGenerator.Interval;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicReferenceArray;

public final class Microgeomorphology {
    public static final int SPRING_CELL = 160;
    public static final int SPRING_REACH = 62;
    public static final int GULLY_CELL = 144;
    public static final int GULLY_REACH = 54;
    public static final int DRY_CELL = 208;
    public static final int DRY_REACH = 76;
    public static final short NO_VALUE = -32768;
    public static final byte SPRING_NONE = 0;
    public static final byte SPRING_HEAD_WATER = 1;
    public static final byte SPRING_RILL_WATER = 2;
    public static final byte SPRING_POND_WATER = 3;
    public static final byte SPRING_ROCKY_NICHE = 4;
    public static final byte SPRING_WET_BANK = 5;
    public static final byte SPRING_MOIST_MARGIN = 6;
    public static final byte ACCENT_NONE = 0;
    public static final byte ACCENT_MOSSY_BOULDER_SMALL = 1;
    public static final byte ACCENT_MOSSY_BOULDER_TALL = 2;
    public static final byte ACCENT_MOSSY_PEBBLES = 3;
    public static final byte ACCENT_RIVER_PEBBLES_WET = 4;
    public static final byte ACCENT_REED = 5;
    public static final byte ACCENT_LILY_PAD = 6;
    public static final byte GULLY_NONE = 0;
    public static final byte GULLY_CORE = 1;
    public static final byte GULLY_BANK = 2;
    public static final byte GULLY_RIM = 3;
    public static final byte DRY_NONE = 0;
    public static final byte DRY_BED_CENTER = 1;
    public static final byte DRY_BED_EDGE = 2;
    public static final byte DRY_BANK = 3;
    public static final byte DRY_PUDDLE_WATER = 4;
    public static final byte DRY_PUDDLE_RIM = 5;
    private static final int CACHE_SIZE = 256;
    private static final int CACHE_MASK = 255;
    private static final int[][] DIR4 = new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
    private static final int[][] DIR8 = new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}, {1, 1}, {1, -1}, {-1, 1}, {-1, -1}};
    private final TerrainEngine terrain;
    private final long seed;
    private final boolean springsEnabled;
    private final double springsFreq;
    private final double springsScale;
    private final boolean gulliesEnabled;
    private final double gulliesFreq;
    private final double gulliesScale;
    private final boolean dryStreamsEnabled;
    private final double dryStreamsFreq;
    private final double dryStreamsScale;
    private final AtomicReferenceArray<Microgeomorphology.CachedSpring> springCache;
    private final AtomicReferenceArray<Microgeomorphology.CachedGully> gullyCache;
    private final AtomicReferenceArray<Microgeomorphology.CachedDryStream> dryStreamCache;

    Microgeomorphology(TerrainEngine terrain, long seed, TerrainSettings settings) {
        this.terrain = terrain;
        this.seed = seed;
        this.springsEnabled = settings.springsEnabled();
        this.springsFreq = settings.springsFrequency();
        this.springsScale = settings.springsScale();
        this.gulliesEnabled = settings.gulliesEnabled();
        this.gulliesFreq = settings.gulliesFrequency();
        this.gulliesScale = settings.gulliesScale();
        this.dryStreamsEnabled = settings.dryStreamsEnabled();
        this.dryStreamsFreq = settings.dryStreamsFrequency();
        this.dryStreamsScale = settings.dryStreamsScale();
        this.springCache = this.springsEnabled ? new AtomicReferenceArray<>(CACHE_SIZE) : null;
        this.gullyCache = this.gulliesEnabled ? new AtomicReferenceArray<>(CACHE_SIZE) : null;
        this.dryStreamCache = this.dryStreamsEnabled ? new AtomicReferenceArray<>(CACHE_SIZE) : null;
    }

    void clearCaches() {
        if (this.springCache != null) {
            for (int i = 0; i < this.springCache.length(); i++) {
                this.springCache.set(i, null);
            }
        }
        if (this.gullyCache != null) {
            for (int i = 0; i < this.gullyCache.length(); i++) {
                this.gullyCache.set(i, null);
            }
        }
        if (this.dryStreamCache != null) {
            for (int i = 0; i < this.dryStreamCache.length(); i++) {
                this.dryStreamCache.set(i, null);
            }
        }
    }

    public boolean enabled() {
        return this.springsEnabled || this.gulliesEnabled || this.dryStreamsEnabled;
    }

    public boolean springsEnabled() {
        return this.springsEnabled;
    }

    public boolean gulliesEnabled() {
        return this.gulliesEnabled;
    }

    public boolean dryStreamsEnabled() {
        return this.dryStreamsEnabled;
    }

    public List<Microgeomorphology.SpringSite> springsForChunk(int x0, int z0) {
        return this.springsForRegion(x0, z0, x0 + 15, z0 + 15);
    }

    public List<Microgeomorphology.SpringSite> springsForRegion(int rx0, int rz0, int rx1, int rz1) {
        if (!this.springsEnabled) {
            return List.of();
        }

        int gx0 = Math.floorDiv(rx0 - 62, 160);
        int gx1 = Math.floorDiv(rx1 + 62, 160);
        int gz0 = Math.floorDiv(rz0 - 62, 160);
        int gz1 = Math.floorDiv(rz1 + 62, 160);
        List<Microgeomorphology.SpringSite> out = List.of();

        for (int gz = gz0; gz <= gz1; gz++) {
            for (int gx = gx0; gx <= gx1; gx++) {
                Microgeomorphology.SpringSite site = this.springAtCell(gx, gz);
                if (site != null && site.intersectsRegion(rx0, rz0, rx1, rz1)) {
                    if (out.isEmpty()) {
                        out = new ArrayList<>(2);
                    }

                    out.add(site);
                }
            }
        }

        return out;
    }

    public List<Microgeomorphology.GullySite> gulliesForChunk(int x0, int z0) {
        if (!this.gulliesEnabled) {
            return List.of();
        }

        int gx0 = Math.floorDiv(x0 - 54, 144);
        int gx1 = Math.floorDiv(x0 + 15 + 54, 144);
        int gz0 = Math.floorDiv(z0 - 54, 144);
        int gz1 = Math.floorDiv(z0 + 15 + 54, 144);
        List<Microgeomorphology.GullySite> out = List.of();

        for (int gz = gz0; gz <= gz1; gz++) {
            for (int gx = gx0; gx <= gx1; gx++) {
                Microgeomorphology.GullySite site = this.gullyAtCell(gx, gz);
                if (site != null && site.intersectsChunk(x0, z0)) {
                    if (out.isEmpty()) {
                        out = new ArrayList<>(2);
                    }

                    out.add(site);
                }
            }
        }

        return out;
    }

    public List<Microgeomorphology.DryStreamSite> dryStreamsForChunk(int x0, int z0) {
        if (!this.dryStreamsEnabled) {
            return List.of();
        }

        int gx0 = Math.floorDiv(x0 - 76, 208);
        int gx1 = Math.floorDiv(x0 + 15 + 76, 208);
        int gz0 = Math.floorDiv(z0 - 76, 208);
        int gz1 = Math.floorDiv(z0 + 15 + 76, 208);
        List<Microgeomorphology.DryStreamSite> out = List.of();

        for (int gz = gz0; gz <= gz1; gz++) {
            for (int gx = gx0; gx <= gx1; gx++) {
                Microgeomorphology.DryStreamSite site = this.dryStreamAtCell(gx, gz);
                if (site != null && site.intersectsChunk(x0, z0)) {
                    if (out.isEmpty()) {
                        out = new ArrayList<>(2);
                    }

                    out.add(site);
                }
            }
        }

        return out;
    }

    public boolean blocksTreeAt(int x, int z) {
        if (!this.enabled()) {
            return false;
        }

        if (this.springsEnabled) {
            int gx0 = Math.floorDiv(x - 62, 160);
            int gx1 = Math.floorDiv(x + 62, 160);
            int gz0 = Math.floorDiv(z - 62, 160);
            int gz1 = Math.floorDiv(z + 62, 160);

            for (int gz = gz0; gz <= gz1; gz++) {
                for (int gx = gx0; gx <= gx1; gx++) {
                    Microgeomorphology.SpringSite s = this.springAtCell(gx, gz);
                    if (s != null && s.contains(x, z)) {
                        byte k = s.kindAt(x, z);
                        if (k == 1 || k == 2 || k == 3 || k == 4) {
                            return true;
                        }

                        if (s.hasWillow() && Math.abs(x - s.willowX()) <= 3 && Math.abs(z - s.willowZ()) <= 3) {
                            return true;
                        }
                    }
                }
            }
        }

        if (this.dryStreamsEnabled) {
            int gx0 = Math.floorDiv(x - 76, 208);
            int gx1 = Math.floorDiv(x + 76, 208);
            int gz0 = Math.floorDiv(z - 76, 208);
            int gz1 = Math.floorDiv(z + 76, 208);

            for (int gz = gz0; gz <= gz1; gz++) {
                for (int gx = gx0; gx <= gx1; gx++) {
                    Microgeomorphology.DryStreamSite d = this.dryStreamAtCell(gx, gz);
                    if (d != null && d.contains(x, z)) {
                        byte k = d.kindAt(x, z);
                        if (k == 1 || k == 2 || k == 4) {
                            return true;
                        }
                    }
                }
            }
        }

        if (this.gulliesEnabled) {
            int gx0 = Math.floorDiv(x - 54, 144);
            int gx1 = Math.floorDiv(x + 54, 144);
            int gz0 = Math.floorDiv(z - 54, 144);
            int gz1 = Math.floorDiv(z + 54, 144);

            for (int gz = gz0; gz <= gz1; gz++) {
                for (int gx = gx0; gx <= gx1; gx++) {
                    Microgeomorphology.GullySite g = this.gullyAtCell(gx, gz);
                    if (g != null && g.cutAt(x, z) >= 2) {
                        return true;
                    }
                }
            }
        }

        return false;
    }

    public Microgeomorphology.SpringSite springAtCell(int gx, int gz) {
        if (!this.springsEnabled) {
            return null;
        }

        int slot = cacheSlot(gx, gz);
        Microgeomorphology.CachedSpring cached = this.springCache.get(slot);
        if (cached != null && cached.gx == gx && cached.gz == gz) {
            return cached.site;
        }

        Microgeomorphology.SpringSite built = this.computeSpringSite(gx, gz);
        this.springCache.set(slot, new Microgeomorphology.CachedSpring(gx, gz, built));
        return built;
    }

    public Microgeomorphology.GullySite gullyAtCell(int gx, int gz) {
        if (!this.gulliesEnabled) {
            return null;
        }

        int slot = cacheSlot(gx, gz);
        Microgeomorphology.CachedGully cached = this.gullyCache.get(slot);
        if (cached != null && cached.gx == gx && cached.gz == gz) {
            return cached.site;
        }

        Microgeomorphology.GullySite built = this.computeGullySite(gx, gz);
        this.gullyCache.set(slot, new Microgeomorphology.CachedGully(gx, gz, built));
        return built;
    }

    public Microgeomorphology.DryStreamSite dryStreamAtCell(int gx, int gz) {
        if (!this.dryStreamsEnabled) {
            return null;
        }

        int slot = cacheSlot(gx, gz);
        Microgeomorphology.CachedDryStream cached = this.dryStreamCache.get(slot);
        if (cached != null && cached.gx == gx && cached.gz == gz) {
            return cached.site;
        }

        Microgeomorphology.DryStreamSite built = this.computeDryStreamSite(gx, gz);
        this.dryStreamCache.set(slot, new Microgeomorphology.CachedDryStream(gx, gz, built));
        return built;
    }

    private static int cacheSlot(int gx, int gz) {
        return (gx * 73856093 ^ gz * 19349663) & CACHE_MASK;
    }

    private Microgeomorphology.SpringSite computeSpringSite(int gx, int gz) {
        long bits = TerrainNoise.hash(this.seed ^ 5888987195946158083L, gx, gz);
        double activeChance = TerrainNoise.clamp(0.28 * this.springsFreq, 0.0, 0.9);
        if (TerrainNoise.unit(bits) >= activeChance) {
            return null;
        }

        int sea = this.terrain.bounds().seaLevel();
        double snowLineBase = this.terrain.settings().option(WorldOption.SNOW_LINE_Y);
        int bestX = 0;
        int bestZ = 0;
        double bestScore = Double.NEGATIVE_INFINITY;
        TerrainEngine.Column bestCol = null;
        double bestDownX = 1.0;
        double bestDownZ = 0.0;
        int pad = 28;
        int span = 160 - pad * 2;

        for (int i = 0; i < 6; i++) {
            long pb = TerrainNoise.mix(bits + 17L * (i + 1));
            int px = gx * 160 + pad + (int)(TerrainNoise.unit(pb) * span);
            int pz = gz * 160 + pad + (int)(TerrainNoise.unit(TerrainNoise.mix(pb + 3L)) * span);
            TerrainEngine.Column col = this.terrain.sample(px, pz);
            if (this.isSpringCandidateColumn(col, px, pz, sea, snowLineBase)) {
                int h = col.height();
                int minH = h;
                int maxH = h;
                int sumH = 0;
                double gradX = 0.0;
                double gradZ = 0.0;
                boolean badRing = false;

                for (int k = 0; k < 8; k++) {
                    double ang = k * (Math.PI / 4);
                    TerrainEngine.Column nearC = this.terrain.sample(px + (int)Math.round(Math.cos(ang) * 4.0), pz + (int)Math.round(Math.sin(ang) * 4.0));
                    if (nearC.waterLevel() > nearC.height()) {
                        badRing = true;
                        break;
                    }

                    int rx = px + (int)Math.round(Math.cos(ang) * 8.0);
                    int rz = pz + (int)Math.round(Math.sin(ang) * 8.0);
                    TerrainEngine.Column rc = this.terrain.sample(rx, rz);
                    int rh = rc.waterLevel() > rc.height() ? Math.min(rc.height(), rc.waterLevel()) : rc.height();
                    if (rh < minH) {
                        minH = rh;
                    }

                    if (rh > maxH) {
                        maxH = rh;
                    }

                    sumH += rh;
                    double diff = h - rh;
                    gradX += Math.cos(ang) * diff;
                    gradZ += Math.sin(ang) * diff;
                }

                if (!badRing) {
                    double avgH = sumH / 8.0;
                    double concavity = avgH - h;
                    boolean foothill = maxH - h >= 3 && h - minH <= 5 && col.slope() >= 0.06 && col.slope() <= 0.4;
                    boolean hollow = concavity >= 0.35 && col.slope() <= 0.28 && col.humidity() > -0.04;
                    if (foothill || hollow) {
                        double score = col.humidity() * 2.2
                            + (foothill ? 1.4 + Math.min(2.0, (maxH - h) * 0.25) : 0.0)
                            + (hollow ? 1.1 + Math.min(1.8, concavity * 0.9) : 0.0)
                            + (isWoodedSpringBiome(col.biome()) ? 0.9 : 0.2)
                            + col.weatheredSlope() * 0.6
                            - Math.abs(col.slope() - 0.18) * 2.4;
                        if (score > bestScore && !this.isEntranceThreat(px, pz, h)) {
                            bestScore = score;
                            bestX = px;
                            bestZ = pz;
                            bestCol = col;
                            double glen = Math.hypot(gradX, gradZ);
                            if (glen > 0.25) {
                                bestDownX = gradX / glen;
                                bestDownZ = gradZ / glen;
                            } else {
                                double a = TerrainNoise.unit(TerrainNoise.mix(pb + 9L)) * Math.PI * 2.0;
                                bestDownX = Math.cos(a);
                                bestDownZ = Math.sin(a);
                            }
                        }
                    }
                }
            }
        }

        if (bestCol == null) {
            return null;
        }

        if (this.isCaveThreat(bestX, bestZ, bestCol.height())) {
            return null;
        }

        double scaleClamp = TerrainNoise.clamp(this.springsScale, 0.5, 1.85);
        double headR = TerrainNoise.clamp(TerrainNoise.lerp(1.15, 2.85, TerrainNoise.unit(TerrainNoise.mix(bits + 101L))) * Math.sqrt(scaleClamp), 1.05, 3.6);
        int centerH = bestCol.height();
        int minRimH = centerH;

        for (int k = 0; k < 8; k++) {
            double ang = k * (Math.PI / 4);
            int rx = bestX + (int)Math.round(Math.cos(ang) * (headR + 1.4));
            int rz = bestZ + (int)Math.round(Math.sin(ang) * (headR + 1.4));
            int rh = this.terrain.sample(rx, rz).height();
            if (rh < minRimH) {
                minRimH = rh;
            }
        }

        int sourceWaterY = Math.min(centerH - 1, Math.max(centerH - 2, minRimH));
        if (sourceWaterY <= sea + 2) {
            return null;
        }

        List<int[]> rillPoints = new ArrayList<>(48);
        double curX = bestX + bestDownX * (headR + 0.5);
        double curZ = bestZ + bestDownZ * (headR + 0.5);
        double dirX = bestDownX;
        double dirZ = bestDownZ;
        int curWaterY = sourceWaterY;
        int maxSteps = (int)Math.round(
            TerrainNoise.clamp(TerrainNoise.lerp(16.0, 40.0, TerrainNoise.unit(TerrainNoise.mix(bits + 109L))) * scaleClamp, 10.0, 48.0)
        );
        boolean flowsIntoWater = false;
        int flatSteps = 0;
        int outletGround = this.terrain.sample((int)Math.round(curX), (int)Math.round(curZ)).height();
        boolean nearWaterBody = bestCol.lakeInfluence() > 0.15 || bestCol.riverInfluence() > 0.18;
        boolean canFlowOut = outletGround <= sourceWaterY + 1
            && bestCol.slope() >= 0.05
            && (nearWaterBody || TerrainNoise.unit(TerrainNoise.mix(bits + 113L)) < 0.72);
        if (canFlowOut) {
            int lastPx = bestX;
            int lastPz = bestZ;

            for (int step = 0; step < maxSteps; step++) {
                int px = (int)Math.round(curX);
                int pz = (int)Math.round(curZ);
                if (Math.abs(px - bestX) > 50 || Math.abs(pz - bestZ) > 50) {
                    break;
                }

                TerrainEngine.Column pc = this.terrain.sample(px, pz);
                int ph = pc.height();
                if (pc.waterLevel() > ph) {
                    if (pc.waterLevel() <= curWaterY) {
                        int mergeY = Math.max(curWaterY - 1, pc.waterLevel());
                        rillPoints.add(new int[]{px, pz, mergeY});
                        flowsIntoWater = true;
                    }
                    break;
                }

                if (ph > curWaterY + 2
                    || ph <= sea + 1
                    || this.isEntranceThreat(px, pz, ph)
                    || (step & 7) == 0 && this.isCaveThreat(px, pz, ph)
                    || MountainWaterfalls.carvesColumn(this.terrain, this.seed, px, pz)) {
                    break;
                }

                int desiredY = ph - 1;
                int nextWaterY;
                if (desiredY < curWaterY) {
                    if (curWaterY - desiredY > 2) {
                        break;
                    }

                    nextWaterY = curWaterY - 1;
                    flatSteps = 0;
                } else {
                    nextWaterY = curWaterY;
                    flatSteps++;
                }

                if (px != lastPx || pz != lastPz) {
                    if (px != lastPx && pz != lastPz && !rillPoints.isEmpty()) {
                        int bridgeY = Math.min(curWaterY, nextWaterY);
                        int bx = this.terrain.sample(px, lastPz).height() <= this.terrain.sample(lastPx, pz).height() ? px : lastPx;
                        int bz = bx == px ? lastPz : pz;
                        rillPoints.add(new int[]{bx, bz, bridgeY});
                    }

                    rillPoints.add(new int[]{px, pz, nextWaterY});
                    lastPx = px;
                    lastPz = pz;
                }

                curWaterY = nextWaterY;
                if (flatSteps >= 5 && pc.slope() < 0.22 && step >= 6) {
                    break;
                }

                double gxSlope = this.terrain.sample(px - 3, pz).height() - this.terrain.sample(px + 3, pz).height();
                double gzSlope = this.terrain.sample(px, pz - 3).height() - this.terrain.sample(px, pz + 3).height();
                double glen = Math.hypot(gxSlope, gzSlope);
                if (glen > 0.35) {
                    double nx = gxSlope / glen;
                    double nz = gzSlope / glen;
                    double bx = dirX * 0.44 + nx * 0.56;
                    double bz = dirZ * 0.44 + nz * 0.56;
                    double blen = Math.hypot(bx, bz);
                    if (blen > 1.0E-4) {
                        dirX = bx / blen;
                        dirZ = bz / blen;
                    }
                }

                double wobble = TerrainNoise.simplex(bits + 131L, curX, curZ, 13.0) * 0.16;
                double wx = dirX - dirZ * wobble;
                double wz = dirZ + dirX * wobble;
                double wlen = Math.hypot(wx, wz);
                dirX = wx / wlen;
                dirZ = wz / wlen;
                curX += dirX * 1.05;
                curZ += dirZ * 1.05;
            }
        }

        int pondX = 0;
        int pondZ = 0;
        int pondWaterY = -32768;
        double pondRadius = 0.0;
        if (!flowsIntoWater) {
            int endX = rillPoints.isEmpty() ? bestX : rillPoints.get(rillPoints.size() - 1)[0];
            int endZ = rillPoints.isEmpty() ? bestZ : rillPoints.get(rillPoints.size() - 1)[1];
            int endWaterY = rillPoints.isEmpty() ? sourceWaterY : rillPoints.get(rillPoints.size() - 1)[2];
            TerrainEngine.Column endCol = this.terrain.sample(endX, endZ);
            boolean pondEligible = rillPoints.size() >= 5 && endCol.slope() <= 0.25 && TerrainNoise.unit(TerrainNoise.mix(bits + 151L)) < 0.62
                || rillPoints.isEmpty() && endCol.slope() <= 0.15 && TerrainNoise.unit(TerrainNoise.mix(bits + 149L)) < 0.34;
            if (pondEligible && endWaterY > sea + 2 && !this.isCaveThreat(endX, endZ, endCol.height())) {
                double candidateR = TerrainNoise.clamp(
                    TerrainNoise.lerp(2.4, 5.4, TerrainNoise.unit(TerrainNoise.mix(bits + 157L))) * Math.sqrt(scaleClamp), 2.2, 6.4
                );
                int candX = endX;
                int candZ = endZ;
                if (rillPoints.isEmpty()) {
                    candidateR = TerrainNoise.clamp(Math.max(candidateR, headR + 0.9), 2.4, 6.4);
                } else {
                    candX = endX + (int)Math.round(dirX * (candidateR * 0.65));
                    candZ = endZ + (int)Math.round(dirZ * (candidateR * 0.65));
                }

                boolean separatedFromHead = rillPoints.isEmpty() || Math.hypot(candX - bestX, candZ - bestZ) >= headR + candidateR + 2.0;
                TerrainEngine.Column candCol = this.terrain.sample(candX, candZ);
                int minPondEdge = Math.min(endCol.height(), candCol.height());
                boolean safePond = separatedFromHead
                    && candCol.waterLevel() <= candCol.height()
                    && candCol.slope() <= 0.28
                    && !this.isCaveThreat(candX, candZ, candCol.height());

                for (int k = 0; k < 8 && safePond; k++) {
                    double ang = k * (Math.PI / 4);
                    int rx = candX + (int)Math.round(Math.cos(ang) * (candidateR + 1.5));
                    int rz = candZ + (int)Math.round(Math.sin(ang) * (candidateR + 1.5));
                    TerrainEngine.Column rc = this.terrain.sample(rx, rz);
                    if (rc.river() || rc.lake() || rc.waterLevel() > rc.height()) {
                        safePond = false;
                        break;
                    }

                    if (rc.height() < minPondEdge) {
                        minPondEdge = rc.height();
                    }
                }

                int candidateWaterY = Math.min(endWaterY, minPondEdge);
                if (safePond
                    && candidateWaterY >= endWaterY - 1
                    && candidateWaterY > sea + 1
                    && Math.abs(candX - bestX) + candidateR < 58.0
                    && Math.abs(candZ - bestZ) + candidateR < 58.0) {
                    pondX = candX;
                    pondZ = candZ;
                    pondWaterY = candidateWaterY;
                    pondRadius = candidateR;
                    if (rillPoints.isEmpty()) {
                        sourceWaterY = pondWaterY;
                    } else if (rillPoints.get(rillPoints.size() - 1)[2] > pondWaterY + 1) {
                        rillPoints.get(rillPoints.size() - 1)[2] = pondWaterY + 1;
                    }
                }
            }
        }

        int padBox = 4;
        int bMinX = bestX - (int)Math.ceil(headR) - padBox;
        int bMaxX = bestX + (int)Math.ceil(headR) + padBox;
        int bMinZ = bestZ - (int)Math.ceil(headR) - padBox;
        int bMaxZ = bestZ + (int)Math.ceil(headR) + padBox;

        for (int[] pt : rillPoints) {
            if (pt[0] - padBox < bMinX) {
                bMinX = pt[0] - padBox;
            }

            if (pt[0] + padBox > bMaxX) {
                bMaxX = pt[0] + padBox;
            }

            if (pt[1] - padBox < bMinZ) {
                bMinZ = pt[1] - padBox;
            }

            if (pt[1] + padBox > bMaxZ) {
                bMaxZ = pt[1] + padBox;
            }
        }

        if (pondRadius > 0.0) {
            int pr = (int)Math.ceil(pondRadius) + padBox;
            bMinX = Math.min(bMinX, pondX - pr);
            bMaxX = Math.max(bMaxX, pondX + pr);
            bMinZ = Math.min(bMinZ, pondZ - pr);
            bMaxZ = Math.max(bMaxZ, pondZ + pr);
        }

        int w = bMaxX - bMinX + 1;
        int h = bMaxZ - bMinZ + 1;
        if (w > 2 && h > 2 && w <= 136 && h <= 136) {
            int area = w * h;
            short[] natH = new short[area];
            byte[] existW = new byte[area];
            short[] waterY = new short[area];
            short[] surfY = new short[area];
            byte[] kind = new byte[area];
            byte[] accent = new byte[area];
            Arrays.fill(natH, (short)-32768);
            Arrays.fill(waterY, (short)-32768);
            Arrays.fill(surfY, (short)-32768);
            double phase1 = TerrainNoise.unit(TerrainNoise.mix(bits + 211L)) * Math.PI * 2.0;
            double phase2 = TerrainNoise.unit(TerrainNoise.mix(bits + 213L)) * Math.PI * 2.0;
            double perpX = -bestDownZ;
            double perpZ = bestDownX;
            int headReach = (int)Math.ceil(headR * 1.95) + 1;
            int hMinLx = Math.max(1, bestX - headReach - bMinX);
            int hMaxLx = Math.min(w - 2, bestX + headReach - bMinX);
            int hMinLz = Math.max(1, bestZ - headReach - bMinZ);
            int hMaxLz = Math.min(h - 2, bestZ + headReach - bMinZ);

            for (int lz = hMinLz; lz <= hMaxLz; lz++) {
                int wz = bMinZ + lz;

                for (int lx = hMinLx; lx <= hMaxLx; lx++) {
                    int wx = bMinX + lx;
                    double dx = wx - bestX;
                    double dz = wz - bestZ;
                    double along = dx * bestDownX + dz * bestDownZ;
                    double across = dx * perpX + dz * perpZ;
                    double ang = Math.atan2(dz, dx);
                    double deform = 1.0 + 0.18 * Math.cos(2.0 * ang + phase1) + 0.13 * Math.sin(3.0 * ang + phase2);
                    double norm = Math.hypot(along / (headR * 0.92), across / (headR * 1.12)) / deform;
                    if (!(norm > 1.55)) {
                        int idx = lz * w + lx;
                        this.ensureNat(wx, wz, idx, natH, existW);
                        if (norm <= 1.0 && existW[idx] != 2) {
                            int depth = norm < 0.56 && headR >= 1.8 ? 2 : 1;
                            waterY[idx] = (short)sourceWaterY;
                            surfY[idx] = (short)(sourceWaterY - depth);
                            kind[idx] = 1;
                        } else if (norm <= 1.55 && along < -0.25 && natH[idx] >= sourceWaterY) {
                            kind[idx] = 4;
                            surfY[idx] = natH[idx];
                        }
                    }
                }
            }

            for (int i = 0; i < rillPoints.size(); i++) {
                int[] pt = rillPoints.get(i);
                int px = pt[0];
                int pz = pt[1];
                int wy = pt[2];
                int lx = px - bMinX;
                int lz = pz - bMinZ;
                if (lx > 0 && lx < w - 1 && lz > 0 && lz < h - 1) {
                    int idx = lz * w + lx;
                    this.ensureNat(px, pz, idx, natH, existW);
                    if (existW[idx] != 2 && kind[idx] != 1) {
                        waterY[idx] = (short)wy;
                        surfY[idx] = (short)(wy - 1);
                        kind[idx] = 2;
                    }

                    double widenNoise = TerrainNoise.simplex(bits + 241L, px, pz, 9.0);
                    if (widenNoise > 0.32 && scaleClamp >= 0.85 && i > 1 && i + 1 < rillPoints.size()) {
                        int[] prev = rillPoints.get(i - 1);
                        int sdx = -(pz - prev[1]);
                        int sdz = px - prev[0];
                        if (Math.abs(sdx) + Math.abs(sdz) == 1) {
                            int nlx = lx + sdx;
                            int nlz = lz + sdz;
                            if (nlx > 0 && nlx < w - 1 && nlz > 0 && nlz < h - 1) {
                                int nIdx = nlz * w + nlx;
                                this.ensureNat(bMinX + nlx, bMinZ + nlz, nIdx, natH, existW);
                                if (existW[nIdx] != 2 && kind[nIdx] == 0 && natH[nIdx] >= wy - 1) {
                                    waterY[nIdx] = (short)wy;
                                    surfY[nIdx] = (short)(wy - 1);
                                    kind[nIdx] = 2;
                                }
                            }
                        }
                    }
                }
            }

            if (pondRadius > 0.0) {
                double pPhase1 = TerrainNoise.unit(TerrainNoise.mix(bits + 261L)) * Math.PI * 2.0;
                double pPhase2 = TerrainNoise.unit(TerrainNoise.mix(bits + 263L)) * Math.PI * 2.0;
                double pAng = TerrainNoise.unit(TerrainNoise.mix(bits + 269L)) * Math.PI;
                double pc = Math.cos(pAng);
                double ps = Math.sin(pAng);
                int pReach = (int)Math.ceil(pondRadius * 1.45) + 1;
                int pMinLx = Math.max(1, pondX - pReach - bMinX);
                int pMaxLx = Math.min(w - 2, pondX + pReach - bMinX);
                int pMinLz = Math.max(1, pondZ - pReach - bMinZ);
                int pMaxLz = Math.min(h - 2, pondZ + pReach - bMinZ);

                for (int lz = pMinLz; lz <= pMaxLz; lz++) {
                    int wz = bMinZ + lz;

                    for (int lx = pMinLx; lx <= pMaxLx; lx++) {
                        int wx = bMinX + lx;
                        double dx = wx - pondX;
                        double dz = wz - pondZ;
                        double u = dx * pc + dz * ps;
                        double v = -dx * ps + dz * pc;
                        double ang = Math.atan2(dz, dx);
                        double deform = 1.0 + 0.17 * Math.cos(2.0 * ang + pPhase1) + 0.12 * Math.sin(3.0 * ang + pPhase2);
                        double norm = Math.hypot(u / (pondRadius * 1.12), v / (pondRadius * 0.88)) / deform;
                        if (!(norm > 1.0)) {
                            int idx = lz * w + lx;
                            this.ensureNat(wx, wz, idx, natH, existW);
                            if (existW[idx] != 2 && (waterY[idx] == -32768 || Math.abs(waterY[idx] - pondWaterY) <= 1)) {
                                int depth = norm < 0.42 && pondRadius >= 3.6 ? 3 : (norm < 0.72 ? 2 : 1);
                                waterY[idx] = (short)pondWaterY;
                                surfY[idx] = (short)(pondWaterY - depth);
                                kind[idx] = 3;
                            }
                        }
                    }
                }
            }

            for (int pass = 0; pass < 8; pass++) {
                boolean changed = false;

                for (int lz = 1; lz < h - 1; lz++) {
                    int wz = bMinZ + lz;

                    for (int lx = 1; lx < w - 1; lx++) {
                        int idx = lz * w + lx;
                        short wy = waterY[idx];
                        if (wy != -32768) {
                            boolean prune = false;

                            for (int[] d : DIR4) {
                                int nlx = lx + d[0];
                                int nlz = lz + d[1];
                                int nIdx = nlz * w + nlx;
                                short nwy = waterY[nIdx];
                                if (nwy != -32768) {
                                    int diff = wy - nwy;
                                    if (diff > 1) {
                                        if (kind[idx] != 2) {
                                            prune = true;
                                            break;
                                        }

                                        waterY[idx] = (short)(nwy + 1);
                                        surfY[idx] = (short)Math.min(surfY[idx], nwy);
                                        wy = waterY[idx];
                                        changed = true;
                                    } else if (diff < -1 && kind[idx] == 2) {
                                        prune = true;
                                        break;
                                    }
                                } else {
                                    this.ensureNat(bMinX + nlx, bMinZ + nlz, nIdx, natH, existW);
                                    if (existW[nIdx] == 2) {
                                        // Only allow draining into existing water if its level is within 1 block of wy
                                        // (prevents spring rills from hanging above much lower adjacent rivers/lakes!)
                                        TerrainEngine.Column nCol = this.terrain.sample(bMinX + nlx, bMinZ + nlz);
                                        if (wy - nCol.waterLevel() > 1) {
                                            prune = true;
                                            break;
                                        }
                                    } else if (wy - natH[nIdx] > 2) {
                                        prune = true;
                                        break;
                                    }
                                }
                            }

                            if (prune) {
                                waterY[idx] = -32768;
                                surfY[idx] = -32768;
                                kind[idx] = 0;
                                changed = true;
                            }
                        }
                    }
                }

                if (!changed) {
                    break;
                }
            }

            int waterCells = 0;
            int pondCells = 0;

            for (int i = 0; i < area; i++) {
                if (waterY[i] != -32768) {
                    waterCells++;
                    if (kind[i] == 3) {
                        pondCells++;
                    }
                }
            }

            if (waterCells < 3) {
                return null;
            }

            if (pondCells < 6) {
                pondRadius = 0.0;
                pondWaterY = -32768;
            }

            for (int lz = 1; lz < h - 1; lz++) {
                for (int lx = 1; lx < w - 1; lx++) {
                    int idx = lz * w + lx;
                    short wy = waterY[idx];
                    if (wy != -32768) {
                        for (int[] d : DIR4) {
                            int nlx = lx + d[0];
                            int nlz = lz + d[1];
                            int nIdx = nlz * w + nlx;
                            if (waterY[nIdx] == -32768) {
                                this.ensureNat(bMinX + nlx, bMinZ + nlz, nIdx, natH, existW);
                                if (existW[nIdx] != 2) {
                                    int required = Math.max(natH[nIdx], wy);
                                    if (surfY[nIdx] == -32768 || required > surfY[nIdx]) {
                                        surfY[nIdx] = (short)required;
                                    }

                                    if (kind[nIdx] == 0 || kind[nIdx] == 6) {
                                        kind[nIdx] = 5;
                                    }
                                }
                            }
                        }

                        for (int[] d : DIR8) {
                            if (d[0] != 0 && d[1] != 0) {
                                int nlx = lx + d[0];
                                int nlz = lz + d[1];
                                int nIdx = nlz * w + nlx;
                                if (waterY[nIdx] == -32768) {
                                    this.ensureNat(bMinX + nlx, bMinZ + nlz, nIdx, natH, existW);
                                    if (existW[nIdx] != 2 && kind[nIdx] == 0) {
                                        kind[nIdx] = 6;
                                        if (natH[nIdx] < wy - 1) {
                                            surfY[nIdx] = (short)(wy - 1);
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            for (int lz = 1; lz < h - 1; lz++) {
                for (int lx = 1; lx < w - 1; lx++) {
                    int idx = lz * w + lx;
                    if (kind[idx] == 5 || kind[idx] == 4) {
                        this.ensureNat(bMinX + lx, bMinZ + lz, idx, natH, existW);
                        int bankH = surfY[idx] != -32768 ? surfY[idx] : natH[idx];

                        for (int[] d : DIR4) {
                            int nlx = lx + d[0];
                            int nlz = lz + d[1];
                            if (nlx >= 0 && nlx < w && nlz >= 0 && nlz < h) {
                                int nIdx = nlz * w + nlx;
                                if (kind[nIdx] == 0) {
                                    this.ensureNat(bMinX + nlx, bMinZ + nlz, nIdx, natH, existW);
                                    if (existW[nIdx] != 2) {
                                        kind[nIdx] = 6;
                                        if (bankH - natH[nIdx] >= 2) {
                                            surfY[nIdx] = (short)(bankH - 1);
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            boolean hasWillow = false;
            int willowX = 0;
            int willowY = 0;
            int willowZ = 0;
            long willowSalt = TerrainNoise.mix(bits + 389L);
            if (pondRadius >= 3.8
                && this.terrain.settings().landscape().willowDensity() > 0.0
                && isWillowPondBiome(bestCol.biome())
                && bestCol.temperature() > -0.45
                && bestCol.humidity() > -0.35
                && TerrainNoise.unit(TerrainNoise.mix(bits + 397L)) < 0.72) {
                double bestWScore = Double.NEGATIVE_INFINITY;

                for (int k = 0; k < 12; k++) {
                    double ang = k / 12.0 * Math.PI * 2.0 + TerrainNoise.unit(TerrainNoise.mix(bits + 401L + k)) * 0.25;
                    double dist = pondRadius + 1.9 + TerrainNoise.unit(TerrainNoise.mix(bits + 421L + k)) * 1.1;
                    int wx = pondX + (int)Math.round(Math.cos(ang) * dist);
                    int wz = pondZ + (int)Math.round(Math.sin(ang) * dist);
                    int lx = wx - bMinX;
                    int lz = wz - bMinZ;
                    if (lx >= 1 && lx < w - 1 && lz >= 1 && lz < h - 1) {
                        int idx = lz * w + lx;
                        if (waterY[idx] == -32768) {
                            this.ensureNat(wx, wz, idx, natH, existW);
                            if (existW[idx] != 2) {
                                TerrainEngine.Column wc = this.terrain.sample(wx, wz);
                                if (!(wc.slope() > 0.3) && wc.waterLevel() <= wc.height()) {
                                    int wy = surfY[idx] != -32768 ? surfY[idx] : wc.height();
                                    if (wy >= pondWaterY && wy <= pondWaterY + 2 && !this.isCaveThreat(wx, wz, wy)) {
                                        boolean nearWater = false;

                                        for (int[] d : DIR8) {
                                            int nIdx = (lz + d[1]) * w + lx + d[0];
                                            if (waterY[nIdx] != -32768 || kind[nIdx] == 5) {
                                                nearWater = true;
                                                break;
                                            }
                                        }

                                        if (nearWater) {
                                            double score = -wc.slope() * 3.0
                                                - Math.abs(wy - pondWaterY) * 0.8
                                                + TerrainNoise.unit(TerrainNoise.mix(bits + 449L + k)) * 0.5;
                                            if (score > bestWScore) {
                                                bestWScore = score;
                                                hasWillow = true;
                                                willowX = wx;
                                                willowY = wy + 1;
                                                willowZ = wz;
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            placeSpringAccents(
                bits,
                bMinX,
                bMinZ,
                w,
                h,
                bestX,
                bestZ,
                bestDownX,
                bestDownZ,
                headR,
                rillPoints,
                pondX,
                pondZ,
                pondRadius,
                hasWillow,
                willowX,
                willowZ,
                natH,
                waterY,
                surfY,
                kind,
                accent
            );
            return new Microgeomorphology.SpringSite(
                gx,
                gz,
                bits,
                bMinX,
                bMinZ,
                bMaxX,
                bMaxZ,
                w,
                h,
                bestX,
                bestZ,
                sourceWaterY,
                headR,
                rillPoints.size(),
                flowsIntoWater,
                pondX,
                pondZ,
                pondWaterY,
                pondRadius,
                hasWillow,
                willowX,
                willowY,
                willowZ,
                willowSalt,
                bestCol.biome(),
                waterY,
                surfY,
                kind,
                accent
            );
        } else {
            return null;
        }
    }

    private static void placeSpringAccents(
        long bits,
        int bMinX,
        int bMinZ,
        int w,
        int h,
        int headX,
        int headZ,
        double downX,
        double downZ,
        double headR,
        List<int[]> rillPoints,
        int pondX,
        int pondZ,
        double pondRadius,
        boolean hasWillow,
        int willowX,
        int willowZ,
        short[] natH,
        short[] waterY,
        short[] surfY,
        byte[] kind,
        byte[] accent
    ) {
        List<int[]> placedBoulders = new ArrayList<>(8);
        int headBoulders = 0;
        int headPebbles = 0;

        for (int k = 0; k < 10 && (headBoulders < 1 || headPebbles < 2); k++) {
            double ang = Math.atan2(-downZ, -downX) + ((k & 1) == 0 ? 1 : -1) * (0.25 + k / 2 * 0.45);
            int rx = headX + (int)Math.round(Math.cos(ang) * (headR + 1.2));
            int rz = headZ + (int)Math.round(Math.sin(ang) * (headR + 1.2));
            int lx = rx - bMinX;
            int lz = rz - bMinZ;
            if (lx >= 1 && lx < w - 1 && lz >= 1 && lz < h - 1) {
                int idx = lz * w + lx;
                if (waterY[idx] == -32768
                    && accent[idx] == 0
                    && (kind[idx] == 4 || kind[idx] == 5)
                    && (!hasWillow || Math.abs(rx - willowX) > 3 || Math.abs(rz - willowZ) > 3)) {
                    long hb = TerrainNoise.mix(bits + 501L + k * 19L);
                    if (headBoulders < 1 && farFromAll(placedBoulders, rx, rz, 3)) {
                        accent[idx] = (byte)(TerrainNoise.unit(hb) < 0.48 ? 2 : 1);
                        placedBoulders.add(new int[]{rx, rz});
                        headBoulders++;
                    } else if (headPebbles < 2 && farFromAll(placedBoulders, rx, rz, 2)) {
                        accent[idx] = 3;
                        headPebbles++;
                    }
                }
            }
        }

        int nextAt = 6 + (int)(TerrainNoise.unit(TerrainNoise.mix(bits + 557L)) * 5.0);
        int sideSign = (bits & 1L) == 0L ? 1 : -1;

        for (int i = 2; i + 2 < rillPoints.size(); i++) {
            if (i >= nextAt) {
                nextAt = i + 8 + (int)(TerrainNoise.unit(TerrainNoise.mix(bits + 563L + i * 13L)) * 6.0);
                sideSign = -sideSign;
                int[] pt = rillPoints.get(i);
                int[] nxt = rillPoints.get(i + 1);
                int dx = nxt[0] - pt[0];
                int dz = nxt[1] - pt[1];
                int sx = -dz * sideSign;
                int sz = dx * sideSign;
                if (sx == 0 && sz == 0) {
                    sx = sideSign;
                }

                int offset = 1 + (int)(TerrainNoise.mix(bits + 577L + i) >>> 3 & 1L);
                int ax = pt[0] + Integer.signum(sx) * offset;
                int az = pt[1] + Integer.signum(sz) * offset;
                int lx = ax - bMinX;
                int lz = az - bMinZ;
                if (lx >= 1 && lx < w - 1 && lz >= 1 && lz < h - 1) {
                    int idx = lz * w + lx;
                    if (waterY[idx] == -32768
                        && accent[idx] == 0
                        && (kind[idx] == 5 || kind[idx] == 6)
                        && (!hasWillow || Math.abs(ax - willowX) > 3 || Math.abs(az - willowZ) > 3)) {
                        double roll = TerrainNoise.unit(TerrainNoise.mix(bits + 593L + i * 29L));
                        if (roll < 0.28 && farFromAll(placedBoulders, ax, az, 7)) {
                            accent[idx] = 1;
                            placedBoulders.add(new int[]{ax, az});
                        } else if (roll < 0.64) {
                            accent[idx] = 3;
                        }
                    }
                }
            }
        }

        if (pondRadius > 0.0) {
            int pondBoulders = 0;
            int pondPebbles = 0;
            int pondReeds = 0;
            int pondLilies = 0;
            int maxReeds = pondRadius >= 3.8 ? 5 : 3;
            int maxLilies = pondRadius >= 4.0 ? 3 : (pondRadius >= 3.0 ? 1 : 0);

            for (int lz = 1; lz < h - 1; lz++) {
                int wz = bMinZ + lz;

                for (int lx = 1; lx < w - 1; lx++) {
                    int wx = bMinX + lx;
                    int idx = lz * w + lx;
                    if (accent[idx] == 0) {
                        double dist = Math.hypot(wx - pondX, wz - pondZ);
                        if (!(dist > pondRadius + 2.8)) {
                            long pb = TerrainNoise.hash(bits ^ 2737569L, wx, wz);
                            double r = TerrainNoise.unit(pb);
                            if (kind[idx] == 3) {
                                int depth = waterY[idx] - surfY[idx];
                                if (depth == 1 && pondReeds < maxReeds && r < 0.14) {
                                    accent[idx] = 5;
                                    pondReeds++;
                                } else if (depth >= 1 && pondLilies < maxLilies && dist < pondRadius * 0.78 && r > 0.9) {
                                    accent[idx] = 6;
                                    pondLilies++;
                                } else if (depth == 1 && r > 0.42 && r < 0.5) {
                                    accent[idx] = 4;
                                }
                            } else if ((kind[idx] == 5 || kind[idx] == 6) && (!hasWillow || Math.abs(wx - willowX) > 3 || Math.abs(wz - willowZ) > 3)) {
                                if (pondBoulders < 1 && r < 0.055 && farFromAll(placedBoulders, wx, wz, 6)) {
                                    accent[idx] = (byte)(pondRadius >= 4.2 ? 2 : 1);
                                    placedBoulders.add(new int[]{wx, wz});
                                    pondBoulders++;
                                } else if (pondPebbles < 2 && r >= 0.055 && r < 0.115 && farFromAll(placedBoulders, wx, wz, 3)) {
                                    accent[idx] = 3;
                                    pondPebbles++;
                                }
                            }
                        }
                    }
                }
            }
        }

        for (int i = 0; i < w * h; i++) {
            if (accent[i] == 0 && (kind[i] == 1 || kind[i] == 2) && waterY[i] - surfY[i] == 1) {
                int wx = bMinX + i % w;
                int wz = bMinZ + i / w;
                if (TerrainNoise.unit(TerrainNoise.hash(bits ^ 399917L, wx, wz)) < 0.09) {
                    accent[i] = 4;
                }
            }
        }
    }

    private static boolean farFromAll(List<int[]> pts, int x, int z, int minDist) {
        int min2 = minDist * minDist;

        for (int i = 0; i < pts.size(); i++) {
            int dx = pts.get(i)[0] - x;
            int dz = pts.get(i)[1] - z;
            if (dx * dx + dz * dz < min2) {
                return false;
            }
        }

        return true;
    }

    private Microgeomorphology.GullySite computeGullySite(int gx, int gz) {
        long bits = TerrainNoise.hash(this.seed ^ 8952753249448972135L, gx, gz);
        double activeChance = TerrainNoise.clamp(0.32 * this.gulliesFreq, 0.0, 0.9);
        if (TerrainNoise.unit(bits) >= activeChance) {
            return null;
        }

        int sea = this.terrain.bounds().seaLevel();
        int pad = 26;
        int span = 144 - pad * 2;
        int bestX = 0;
        int bestZ = 0;
        double bestScore = Double.NEGATIVE_INFINITY;

        for (int i = 0; i < 4; i++) {
            long pb = TerrainNoise.mix(bits + 23L * (i + 1));
            int px = gx * 144 + pad + (int)(TerrainNoise.unit(pb) * span);
            int pz = gz * 144 + pad + (int)(TerrainNoise.unit(TerrainNoise.mix(pb + 5L)) * span);
            TerrainEngine.Column col = this.terrain.sample(px, pz);
            if (this.isGullyCandidateColumn(col, px, pz, sea)) {
                double score = 1.0
                    - Math.abs(col.slope() - 0.3) * 2.2
                    + (col.humidity() > -0.25 ? 0.35 : 0.15)
                    + this.terrain.mountainIncisionAt(px, pz) * 0.55;
                if (score > bestScore) {
                    bestScore = score;
                    bestX = px;
                    bestZ = pz;
                }
            }
        }

        if (bestScore == Double.NEGATIVE_INFINITY) {
            return null;
        }

        double scaleClamp = TerrainNoise.clamp(this.gulliesScale, 0.45, 2.0);
        double baseHalfW = TerrainNoise.clamp(
            TerrainNoise.lerp(0.75, 1.85, TerrainNoise.unit(TerrainNoise.mix(bits + 107L))) * Math.sqrt(scaleClamp), 0.55, 2.35
        );
        double baseDepth = TerrainNoise.clamp(
            TerrainNoise.lerp(1.25, 2.75, TerrainNoise.unit(TerrainNoise.mix(bits + 113L))) * Math.pow(scaleClamp, 0.45), 1.0, 3.25
        );
        int maxSteps = (int)Math.round(
            TerrainNoise.clamp(TerrainNoise.lerp(16.0, 36.0, TerrainNoise.unit(TerrainNoise.mix(bits + 127L))) * scaleClamp, 10.0, 44.0)
        );
        List<double[]> mainRaw = this.traceDownhillPath(bestX, bestZ, maxSteps, 1.45, bits + 131L, 46, 0.06, 0.78, sea + 4, false);
        if (mainRaw.size() < 9) {
            return null;
        }

        double startH = this.terrain.sample((int)Math.round(mainRaw.get(0)[0]), (int)Math.round(mainRaw.get(0)[1])).height();
        double endH = this.terrain.sample((int)Math.round(mainRaw.get(mainRaw.size() - 1)[0]), (int)Math.round(mainRaw.get(mainRaw.size() - 1)[1])).height();
        if (startH - endH < 3.0) {
            return null;
        }

        List<List<Microgeomorphology.PathNode>> branches = new ArrayList<>(3);
        branches.add(this.decorateBranch(mainRaw, baseHalfW, baseDepth, bits + 149L, false));
        int wantedBranches = TerrainNoise.unit(TerrainNoise.mix(bits + 163L)) < 0.7 ? (TerrainNoise.unit(TerrainNoise.mix(bits + 167L)) < 0.42 ? 2 : 1) : 0;

        for (int b = 0; b < wantedBranches; b++) {
            double frac = TerrainNoise.lerp(0.32, 0.68, TerrainNoise.unit(TerrainNoise.mix(bits + 173L + b * 31L)));
            int joinIdx = Math.clamp((int)Math.round(frac * (mainRaw.size() - 1)), 3, mainRaw.size() - 4);
            double[] joinPt = mainRaw.get(joinIdx);
            double[] prevPt = mainRaw.get(joinIdx - 1);
            double upX = prevPt[0] - joinPt[0];
            double upZ = prevPt[1] - joinPt[1];
            double upLen = Math.hypot(upX, upZ);
            if (!(upLen < 1.0E-4)) {
                upX /= upLen;
                upZ /= upLen;
                double side = b == 0 ? ((bits & 1L) == 0L ? 1.0 : -1.0) : ((bits & 1L) == 0L ? -1.0 : 1.0);
                double angle = side * TerrainNoise.lerp(0.58, 0.88, TerrainNoise.unit(TerrainNoise.mix(bits + 181L + b * 29L)));
                double cos = Math.cos(angle);
                double sin = Math.sin(angle);
                double fDirX = upX * cos - upZ * sin;
                double fDirZ = upX * sin + upZ * cos;
                int tribSteps = (int)Math.round(
                    TerrainNoise.clamp(TerrainNoise.lerp(8.0, 18.0, TerrainNoise.unit(TerrainNoise.mix(bits + 191L + b * 17L))) * scaleClamp, 6.0, 22.0)
                );
                List<double[]> tribUp = this.traceUphillTributary(
                    joinPt[0], joinPt[1], fDirX, fDirZ, tribSteps, 1.4, bestX, bestZ, 46, bits + 211L + b * 43L, sea + 5
                );
                if (tribUp.size() >= 6) {
                    List<double[]> tribDown = new ArrayList<>(tribUp.size());

                    for (int k = tribUp.size() - 1; k >= 0; k--) {
                        tribDown.add(tribUp.get(k));
                    }

                    double subW = baseHalfW * TerrainNoise.lerp(0.58, 0.78, TerrainNoise.unit(TerrainNoise.mix(bits + 223L + b * 19L)));
                    double subD = baseDepth * TerrainNoise.lerp(0.62, 0.82, TerrainNoise.unit(TerrainNoise.mix(bits + 227L + b * 19L)));
                    branches.add(this.decorateBranch(tribDown, subW, subD, bits + 239L + b * 37L, true));
                }
            }
        }

        int bMinX = Integer.MAX_VALUE;
        int bMaxX = Integer.MIN_VALUE;
        int bMinZ = Integer.MAX_VALUE;
        int bMaxZ = Integer.MIN_VALUE;
        int margin = (int)Math.ceil(baseHalfW) + 3;

        for (List<Microgeomorphology.PathNode> branch : branches) {
            for (Microgeomorphology.PathNode n : branch) {
                int nx = (int)Math.round(n.x);
                int nz = (int)Math.round(n.z);
                if (nx - margin < bMinX) {
                    bMinX = nx - margin;
                }

                if (nx + margin > bMaxX) {
                    bMaxX = nx + margin;
                }

                if (nz - margin < bMinZ) {
                    bMinZ = nz - margin;
                }

                if (nz + margin > bMaxZ) {
                    bMaxZ = nz + margin;
                }
            }
        }

        int w = bMaxX - bMinX + 1;
        int h = bMaxZ - bMinZ + 1;
        if (w > 2 && h > 2 && w <= 120 && h <= 120) {
            byte[] cutBlocks = new byte[w * h];
            byte[] kind = new byte[w * h];
            double[] projScratch = new double[3];
            int branchCount = branches.size();
            double[] brMinX = new double[branchCount];
            double[] brMaxX = new double[branchCount];
            double[] brMinZ = new double[branchCount];
            double[] brMaxZ = new double[branchCount];
            double gullyMaxReach = baseHalfW + 1.65;
            for (int b = 0; b < branchCount; b++) {
                double mnX = Double.POSITIVE_INFINITY, mxX = Double.NEGATIVE_INFINITY;
                double mnZ = Double.POSITIVE_INFINITY, mxZ = Double.NEGATIVE_INFINITY;
                for (Microgeomorphology.PathNode n : branches.get(b)) {
                    if (n.x < mnX) mnX = n.x;
                    if (n.x > mxX) mxX = n.x;
                    if (n.z < mnZ) mnZ = n.z;
                    if (n.z > mxZ) mxZ = n.z;
                }
                brMinX[b] = mnX - gullyMaxReach;
                brMaxX[b] = mxX + gullyMaxReach;
                brMinZ[b] = mnZ - gullyMaxReach;
                brMaxZ[b] = mxZ + gullyMaxReach;
            }

            for (int lz = 0; lz < h; lz++) {
                int wz = bMinZ + lz;
                int row = lz * w;

                for (int lx = 0; lx < w; lx++) {
                    int wx = bMinX + lx;
                    double bestCut = 0.0;
                    double bestRim = 0.0;

                    for (int b = 0; b < branchCount; b++) {
                        if (wx < brMinX[b] || wx > brMaxX[b] || wz < brMinZ[b] || wz > brMaxZ[b]) {
                            continue;
                        }
                        List<Microgeomorphology.PathNode> br = branches.get(b);
                        double[] hit = projectOntoPolyline(br, wx, wz, gullyMaxReach, projScratch);
                        if (hit != null) {
                            double dist = hit[0];
                            double hw = hit[1];
                            double depth = hit[2];
                            double outerW = hw + 0.95;
                            if (dist >= outerW + 0.65) {
                                continue;
                            }
                            double edgeJitter = TerrainNoise.simplex(bits + 307L, wx, wz, 3.8) * 0.42 + TerrainNoise.simplex(bits + 311L, wx, wz, 9.5) * 0.22;
                            double effDist = Math.max(0.0, dist + edgeJitter);
                            if (!(effDist >= outerW)) {
                                if (effDist < hw) {
                                    double u = effDist / Math.max(0.25, hw);
                                    double profile = Math.pow(1.0 - u * u, 1.15);
                                    double cut = depth * profile;
                                    if (cut > bestCut) {
                                        bestCut = cut;
                                    }
                                } else {
                                    double rim = 1.0 - (effDist - hw) / 0.95;
                                    if (rim > bestRim) {
                                        bestRim = rim;
                                    }
                                }
                            }
                        }
                    }

                    if (!(bestCut <= 0.05) || !(bestRim <= 0.15)) {
                        TerrainEngine.Column col = this.terrain.sample(wx, wz);
                        if (col.waterLevel() <= col.height()
                            && !col.river()
                            && !col.lake()
                            && !(col.riverInfluence() > 0.55)
                            && !(col.lakeInfluence() > 0.35)
                            && col.height() > sea + 2) {
                            double waterFade = (1.0 - TerrainNoise.smoother(0.25, 0.55, col.riverInfluence()))
                                * (1.0 - TerrainNoise.smoother(0.15, 0.35, col.lakeInfluence()));
                            double effCut = bestCut * waterFade;
                            int intCut = (int)Math.round(effCut);
                            if (intCut > 3) {
                                intCut = 3;
                            }

                            if (intCut >= 1 && (col.riverInfluence() > 0.001 || col.lakeInfluence() > 0.001 || col.lakeShoreline() > 0.001)) {
                                // Never carve a dry bank below an adjacent river/lake water surface (prevents exposed water walls!)
                                int maxSafeCut = intCut;
                                for (int[] d : DIR4) {
                                    TerrainEngine.Column nb = this.terrain.sample(wx + d[0], wz + d[1]);
                                    if (nb.waterLevel() > nb.height()) {
                                        maxSafeCut = Math.min(maxSafeCut, Math.max(0, col.height() - nb.waterLevel()));
                                    }
                                }
                                intCut = maxSafeCut;
                            }
                            if (intCut >= 1) {
                                cutBlocks[row + lx] = (byte)intCut;
                                kind[row + lx] = (byte)(effCut >= 1.45 ? 1 : 2);
                            } else if (bestRim * waterFade > 0.35) {
                                kind[row + lx] = 3;
                            }
                        }
                    }
                }
            }

            int carved = 0;

            for (byte c : cutBlocks) {
                if (c > 0) {
                    carved++;
                }
            }

            return carved < 10
                ? null
                : new Microgeomorphology.GullySite(gx, gz, bits, bMinX, bMinZ, bMaxX, bMaxZ, w, h, branches.size(), mainRaw.size(), cutBlocks, kind);
        } else {
            return null;
        }
    }

    private List<Microgeomorphology.PathNode> decorateBranch(List<double[]> raw, double baseHalfW, double baseDepth, long salt, boolean mergesAtEnd) {
        int n = raw.size();
        List<Microgeomorphology.PathNode> out = new ArrayList<>(n);

        for (int i = 0; i < n; i++) {
            double t = (double)i / Math.max(1, n - 1);
            double startFade = TerrainNoise.smoother(0.0, 0.24, t);
            double endFade = mergesAtEnd ? 1.0 : 1.0 - TerrainNoise.smoother(0.74, 1.0, t);
            double env = startFade * endFade;
            double x = raw.get(i)[0];
            double z = raw.get(i)[1];
            double var = 0.78 + 0.42 * (0.5 + 0.5 * TerrainNoise.simplex(salt + 17L, x, z, 11.0));
            double hw = Math.max(0.45, baseHalfW * var * (0.45 + 0.55 * env));
            double depth = baseDepth * var * env;
            out.add(new Microgeomorphology.PathNode(x, z, t, hw, depth, mergesAtEnd));
        }

        return out;
    }

    private Microgeomorphology.DryStreamSite computeDryStreamSite(int gx, int gz) {
        long bits = TerrainNoise.hash(this.seed ^ 4291451167996826645L, gx, gz);
        double maxChance = TerrainNoise.clamp(0.42 * this.dryStreamsFreq, 0.0, 0.92);
        if (TerrainNoise.unit(bits) >= maxChance) {
            return null;
        }

        int sea = this.terrain.bounds().seaLevel();
        int pad = 34;
        int span = 208 - pad * 2;
        int bestX = 0;
        int bestZ = 0;
        double bestScore = Double.NEGATIVE_INFINITY;
        TerrainEngine.Column bestCol = null;
        boolean bestArid = false;

        for (int i = 0; i < 6; i++) {
            long pb = TerrainNoise.mix(bits + 31L * (i + 1));
            int px = gx * 208 + pad + (int)(TerrainNoise.unit(pb) * span);
            int pz = gz * 208 + pad + (int)(TerrainNoise.unit(TerrainNoise.mix(pb + 7L)) * span);
            TerrainEngine.Column col = this.terrain.sample(px, pz);
            if (this.isDryStreamCandidateColumn(col, px, pz, sea)) {
                boolean arid = isAridDryStream(col);
                int h = col.height();
                int sum12 = 0;
                boolean wetRing = false;

                for (int k = 0; k < 8; k++) {
                    double ang = k * (Math.PI / 4);
                    TerrainEngine.Column rc = this.terrain.sample(px + (int)Math.round(Math.cos(ang) * 12.0), pz + (int)Math.round(Math.sin(ang) * 12.0));
                    if (rc.river() || rc.lake() || rc.waterLevel() > rc.height()) {
                        wetRing = true;
                        break;
                    }

                    sum12 += rc.height();
                }

                if (!wetRing) {
                    double concavity = sum12 / 8.0 - h;
                    if ((arid || !(concavity < 0.25)) && (!arid || !(concavity < -0.25))) {
                        double score = concavity * 1.6 + (arid ? 1.4 : 0.3) - col.slope() * 2.2 - col.humidity() * 0.9;
                        if (score > bestScore) {
                            bestScore = score;
                            bestX = px;
                            bestZ = pz;
                            bestCol = col;
                            bestArid = arid;
                        }
                    }
                }
            }
        }

        if (bestCol == null) {
            return null;
        }

        if (this.isCaveThreat(bestX, bestZ, bestCol.height())) {
            return null;
        }

        double baseChance = bestArid ? 0.42 : 0.19;
        double activeChance = TerrainNoise.clamp(baseChance * this.dryStreamsFreq, 0.0, 0.92);
        if (TerrainNoise.unit(bits) >= activeChance) {
            return null;
        }

        double scaleClamp = TerrainNoise.clamp(this.dryStreamsScale, 0.45, 2.0);
        double baseHalfW = TerrainNoise.clamp(
            TerrainNoise.lerp(bestArid ? 1.55 : 1.1, bestArid ? 2.95 : 2.25, TerrainNoise.unit(TerrainNoise.mix(bits + 101L))) * Math.sqrt(scaleClamp),
            0.95,
            3.6
        );
        double baseDepth = TerrainNoise.clamp(
            TerrainNoise.lerp(bestArid ? 1.85 : 1.15, bestArid ? 3.35 : 2.25, TerrainNoise.unit(TerrainNoise.mix(bits + 109L))) * Math.pow(scaleClamp, 0.45),
            1.0,
            4.0
        );
        int downSteps = (int)Math.round(
            TerrainNoise.clamp(TerrainNoise.lerp(24.0, 48.0, TerrainNoise.unit(TerrainNoise.mix(bits + 113L))) * scaleClamp, 14.0, 56.0)
        );
        List<double[]> downRaw = this.traceDownhillPath(bestX, bestZ, downSteps, 1.75, bits + 127L, 66, 0.015, 0.46, sea + 3, true);
        if (downRaw.size() < 10) {
            return null;
        }

        double[] p0 = downRaw.get(0);
        double[] p1 = downRaw.get(1);
        double ux = p0[0] - p1[0];
        double uz = p0[1] - p1[1];
        double ulen = Math.hypot(ux, uz);
        List<double[]> fullRaw = new ArrayList<>(downRaw.size() + 14);
        if (ulen > 1.0E-4) {
            List<double[]> upPart = this.traceUphillTributary(
                p0[0],
                p0[1],
                ux / ulen,
                uz / ulen,
                (int)Math.round(TerrainNoise.clamp(10.0 * scaleClamp, 5.0, 14.0)),
                1.75,
                bestX,
                bestZ,
                66,
                bits + 139L,
                sea + 4
            );

            for (int k = upPart.size() - 1; k >= 1; k--) {
                fullRaw.add(upPart.get(k));
            }
        }

        fullRaw.addAll(downRaw);
        if (fullRaw.size() < 12) {
            return null;
        }

        List<List<Microgeomorphology.PathNode>> branches = new ArrayList<>(2);
        branches.add(this.decorateDryBranch(fullRaw, baseHalfW, baseDepth, bits + 151L, false));
        if (bestArid && TerrainNoise.unit(TerrainNoise.mix(bits + 163L)) < 0.38 && fullRaw.size() >= 16) {
            int joinIdx = Math.clamp(
                (int)Math.round(TerrainNoise.lerp(0.35, 0.65, TerrainNoise.unit(TerrainNoise.mix(bits + 167L))) * (fullRaw.size() - 1)), 4, fullRaw.size() - 5
            );
            double[] jp = fullRaw.get(joinIdx);
            double[] prev = fullRaw.get(joinIdx - 1);
            double ax = prev[0] - jp[0];
            double az = prev[1] - jp[1];
            double alen = Math.hypot(ax, az);
            if (alen > 1.0E-4) {
                double ang = ((bits & 2L) == 0L ? 1.0 : -1.0) * TerrainNoise.lerp(0.62, 0.92, TerrainNoise.unit(TerrainNoise.mix(bits + 173L)));
                double cos = Math.cos(ang);
                double sin = Math.sin(ang);
                double fx = ax / alen * cos - az / alen * sin;
                double fz = ax / alen * sin + az / alen * cos;
                List<double[]> tribUp = this.traceUphillTributary(
                    jp[0], jp[1], fx, fz, (int)Math.round(TerrainNoise.clamp(13.0 * scaleClamp, 6.0, 18.0)), 1.7, bestX, bestZ, 66, bits + 181L, sea + 4
                );
                if (tribUp.size() >= 6) {
                    List<double[]> tribDown = new ArrayList<>(tribUp.size());

                    for (int k = tribUp.size() - 1; k >= 0; k--) {
                        tribDown.add(tribUp.get(k));
                    }

                    branches.add(this.decorateDryBranch(tribDown, baseHalfW * 0.66, baseDepth * 0.72, bits + 193L, true));
                }
            }
        }

        int margin = (int)Math.ceil(baseHalfW) + 4;
        int bMinX = Integer.MAX_VALUE;
        int bMaxX = Integer.MIN_VALUE;
        int bMinZ = Integer.MAX_VALUE;
        int bMaxZ = Integer.MIN_VALUE;

        for (List<Microgeomorphology.PathNode> br : branches) {
            for (Microgeomorphology.PathNode n : br) {
                int nx = (int)Math.round(n.x);
                int nz = (int)Math.round(n.z);
                if (nx - margin < bMinX) {
                    bMinX = nx - margin;
                }

                if (nx + margin > bMaxX) {
                    bMaxX = nx + margin;
                }

                if (nz - margin < bMinZ) {
                    bMinZ = nz - margin;
                }

                if (nz + margin > bMaxZ) {
                    bMaxZ = nz + margin;
                }
            }
        }

        int w = bMaxX - bMinX + 1;
        int h = bMaxZ - bMinZ + 1;
        if (w > 3 && h > 3 && w <= 168 && h <= 168) {
            int area = w * h;
            short[] natH = new short[area];
            byte[] existW = new byte[area];
            byte[] cutBlocks = new byte[area];
            short[] puddleWaterY = new short[area];
            short[] surfY = new short[area];
            byte[] kind = new byte[area];
            Arrays.fill(natH, (short)-32768);
            Arrays.fill(puddleWaterY, (short)-32768);
            Arrays.fill(surfY, (short)-32768);
            int carvedCells = 0;
            double[] projScratch = new double[3];
            int branchCount = branches.size();
            double[] brMinX = new double[branchCount];
            double[] brMaxX = new double[branchCount];
            double[] brMinZ = new double[branchCount];
            double[] brMaxZ = new double[branchCount];
            double dryMaxReach = 0.0;
            for (int b = 0; b < branchCount; b++) {
                double mnX = Double.POSITIVE_INFINITY, mxX = Double.NEGATIVE_INFINITY;
                double mnZ = Double.POSITIVE_INFINITY, mxZ = Double.NEGATIVE_INFINITY;
                double maxHw = 0.0;
                for (Microgeomorphology.PathNode n : branches.get(b)) {
                    if (n.x < mnX) mnX = n.x;
                    if (n.x > mxX) mxX = n.x;
                    if (n.z < mnZ) mnZ = n.z;
                    if (n.z > mxZ) mxZ = n.z;
                    if (n.halfWidth > maxHw) maxHw = n.halfWidth;
                }
                double padR = maxHw + 2.45;
                if (padR > dryMaxReach) dryMaxReach = padR;
                brMinX[b] = mnX - padR;
                brMaxX[b] = mxX + padR;
                brMinZ[b] = mnZ - padR;
                brMaxZ[b] = mxZ + padR;
            }

            for (int lz = 0; lz < h; lz++) {
                int wz = bMinZ + lz;
                int row = lz * w;

                for (int lx = 0; lx < w; lx++) {
                    int wx = bMinX + lx;
                    double bestCut = 0.0;
                    double bestNorm = 99.0;
                    boolean hitBank = false;

                    for (int b = 0; b < branchCount; b++) {
                        if (wx < brMinX[b] || wx > brMaxX[b] || wz < brMinZ[b] || wz > brMaxZ[b]) {
                            continue;
                        }
                        double[] hit = projectOntoPolyline(branches.get(b), wx, wz, dryMaxReach, projScratch);
                        if (hit != null) {
                            double dist = hit[0];
                            double hw = hit[1];
                            double depth = hit[2];
                            double bankOuter = hw + 1.65;
                            if (dist >= bankOuter + 0.75) {
                                continue;
                            }
                            double edgeJitter = TerrainNoise.simplex(bits + 331L, wx, wz, 5.2) * 0.48 + TerrainNoise.simplex(bits + 337L, wx, wz, 13.0) * 0.25;
                            double effDist = Math.max(0.0, dist + edgeJitter);
                            if (!(effDist >= bankOuter)) {
                                if (effDist < hw) {
                                    double u = effDist / Math.max(0.35, hw);
                                    double profile = 1.0 - TerrainNoise.smoother(0.32, 1.0, u);
                                    double cut = depth * (0.3 + 0.7 * profile);
                                    if (cut > bestCut) {
                                        bestCut = cut;
                                        bestNorm = u;
                                    }
                                } else {
                                    hitBank = true;
                                }
                            }
                        }
                    }

                    if (!(bestCut <= 0.05) || hitBank) {
                        TerrainEngine.Column col = this.terrain.sample(wx, wz);
                        int idx = row + lx;
                        natH[idx] = (short)col.height();
                        existW[idx] = (byte)(col.waterLevel() > col.height() ? 2 : 1);
                        if (existW[idx] != 2
                            && !col.river()
                            && !col.lake()
                            && !(col.riverInfluence() > 0.5)
                            && !(col.lakeInfluence() > 0.35)
                            && col.height() > sea + 2) {
                            double waterFade = (1.0 - TerrainNoise.smoother(0.22, 0.5, col.riverInfluence()))
                                * (1.0 - TerrainNoise.smoother(0.14, 0.35, col.lakeInfluence()));
                            double effCut = bestCut * waterFade;
                            int intCut = Math.min(4, (int)Math.round(effCut));
                            if (intCut >= 1 && (col.riverInfluence() > 0.001 || col.lakeInfluence() > 0.001 || col.lakeShoreline() > 0.001)) {
                                // Never breach a neighbor river/lake bank below its water level
                                int maxSafeCut = intCut;
                                for (int[] d : DIR4) {
                                    TerrainEngine.Column nb = this.terrain.sample(wx + d[0], wz + d[1]);
                                    if (nb.waterLevel() > nb.height()) {
                                        maxSafeCut = Math.min(maxSafeCut, Math.max(0, col.height() - nb.waterLevel()));
                                    }
                                }
                                intCut = maxSafeCut;
                            }
                            if (intCut >= 1) {
                                cutBlocks[idx] = (byte)intCut;
                                surfY[idx] = (short)(col.height() - intCut);
                                kind[idx] = (byte)(bestNorm < 0.62 ? 1 : 2);
                                carvedCells++;
                            } else if (hitBank && waterFade > 0.35) {
                                kind[idx] = 3;
                                surfY[idx] = (short)col.height();
                            }
                        }
                    }
                }
            }

            if (carvedCells < 16) {
                return null;
            }

            int puddleCount = 0;
            boolean puddleClimate = bestCol.temperature() > -0.38 && (bestArid ? bestCol.humidity() > -0.52 : bestCol.humidity() > -0.25);
            double puddleChance = bestArid ? 0.34 : 0.5;
            if (puddleClimate && TerrainNoise.unit(TerrainNoise.mix(bits + 409L)) < puddleChance) {
                List<Microgeomorphology.PathNode> main = branches.get(0);
                int attempts = TerrainNoise.unit(TerrainNoise.mix(bits + 419L)) < 0.3 ? 2 : 1;

                for (int a = 0; a < attempts; a++) {
                    double frac = attempts == 1
                        ? TerrainNoise.lerp(0.32, 0.72, TerrainNoise.unit(TerrainNoise.mix(bits + 431L)))
                        : (
                            a == 0
                                ? TerrainNoise.lerp(0.28, 0.48, TerrainNoise.unit(TerrainNoise.mix(bits + 431L)))
                                : TerrainNoise.lerp(0.58, 0.78, TerrainNoise.unit(TerrainNoise.mix(bits + 433L)))
                        );
                    int idxNode = Math.clamp((int)Math.round(frac * (main.size() - 1)), 3, main.size() - 4);
                    Microgeomorphology.PathNode pn = main.get(idxNode);
                    int cx = (int)Math.round(pn.x);
                    int cz = (int)Math.round(pn.z);
                    if (this.tryCarveResidualPuddle(cx, cz, bMinX, bMinZ, w, h, natH, existW, cutBlocks, puddleWaterY, surfY, kind, bits + 457L + a * 31L)) {
                        puddleCount++;
                    }
                }
            }

            return new Microgeomorphology.DryStreamSite(
                gx, gz, bits, bMinX, bMinZ, bMaxX, bMaxZ, w, h, bestArid, fullRaw.size(), puddleCount, cutBlocks, puddleWaterY, surfY, kind
            );
        } else {
            return null;
        }
    }

    private List<Microgeomorphology.PathNode> decorateDryBranch(List<double[]> raw, double baseHalfW, double baseDepth, long salt, boolean mergesAtEnd) {
        int n = raw.size();
        List<Microgeomorphology.PathNode> out = new ArrayList<>(n);

        for (int i = 0; i < n; i++) {
            double t = (double)i / Math.max(1, n - 1);
            double startFade = TerrainNoise.smoother(0.0, 0.2, t);
            double endFade = mergesAtEnd ? 1.0 : 1.0 - TerrainNoise.smoother(0.76, 1.0, t);
            double env = startFade * endFade;
            double x = raw.get(i)[0];
            double z = raw.get(i)[1];
            double var = 0.78 + 0.44 * (0.5 + 0.5 * TerrainNoise.simplex(salt + 23L, x, z, 15.0));
            double hw = Math.max(0.85, baseHalfW * var * (0.52 + 0.48 * env));
            double depth = baseDepth * var * env;
            out.add(new Microgeomorphology.PathNode(x, z, t, hw, depth, mergesAtEnd));
        }

        return out;
    }

    private boolean tryCarveResidualPuddle(
        int cx,
        int cz,
        int bMinX,
        int bMinZ,
        int w,
        int h,
        short[] natH,
        byte[] existW,
        byte[] cutBlocks,
        short[] puddleWaterY,
        short[] surfY,
        byte[] kind,
        long salt
    ) {
        int clx = cx - bMinX;
        int clz = cz - bMinZ;
        if (clx >= 2 && clx < w - 2 && clz >= 2 && clz < h - 2) {
            int cIdx = clz * w + clx;
            this.ensureNat(cx, cz, cIdx, natH, existW);
            if (kind[cIdx] == 1 && existW[cIdx] != 2) {
                int centerBedY = surfY[cIdx] != -32768 ? surfY[cIdx] : natH[cIdx];
                if (centerBedY > this.terrain.bounds().seaLevel() + 2 && !this.isCaveThreat(cx, cz, centerBedY)) {
                    List<Integer> cells = new ArrayList<>(6);
                    int waterLevel = centerBedY;

                    for (int dz = -1; dz <= 1; dz++) {
                        for (int dx = -1; dx <= 1; dx++) {
                            if (Math.abs(dx) + Math.abs(dz) <= 1 || !(TerrainNoise.unit(TerrainNoise.mix(salt + dx * 13L + dz * 29L)) > 0.35)) {
                                int lx = clx + dx;
                                int lz = clz + dz;
                                if (lx >= 1 && lx < w - 1 && lz >= 1 && lz < h - 1) {
                                    int idx = lz * w + lx;
                                    if (kind[idx] == 1 || kind[idx] == 2) {
                                        this.ensureNat(bMinX + lx, bMinZ + lz, idx, natH, existW);
                                        if (existW[idx] != 2 && puddleWaterY[idx] == -32768) {
                                            int bed = surfY[idx] != -32768 ? surfY[idx] : natH[idx];
                                            if (Math.abs(bed - centerBedY) <= 1) {
                                                cells.add(idx);
                                                if (bed < waterLevel) {
                                                    waterLevel = bed;
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    if (cells.size() < 2) {
                        return false;
                    }

                    boolean[] inPuddle = new boolean[w * h];

                    for (int idx : cells) {
                        inPuddle[idx] = true;
                    }

                    for (int idx : cells) {
                        int lx = idx % w;
                        int lz = idx / w;

                        for (int[] d : DIR4) {
                            int nlx = lx + d[0];
                            int nlz = lz + d[1];
                            int nIdx = nlz * w + nlx;
                            if (!inPuddle[nIdx]) {
                                this.ensureNat(bMinX + nlx, bMinZ + nlz, nIdx, natH, existW);
                                if (existW[nIdx] == 2) {
                                    return false;
                                }

                                int nBed = surfY[nIdx] != -32768 ? surfY[nIdx] : natH[nIdx];
                                if (nBed < waterLevel) {
                                    return false;
                                }
                            }
                        }
                    }

                    for (int idx : cells) {
                        puddleWaterY[idx] = (short)waterLevel;
                        surfY[idx] = (short)(waterLevel - 1);
                        kind[idx] = 4;
                        int cut = natH[idx] - (waterLevel - 1);
                        cutBlocks[idx] = (byte)Math.clamp(cut, 1, 5);
                    }

                    for (int idx : cells) {
                        int lx = idx % w;
                        int lz = idx / w;

                        for (int[] d : DIR4) {
                            int nlx = lx + d[0];
                            int nlz = lz + d[1];
                            int nIdx = nlz * w + nlx;
                            if (!inPuddle[nIdx] && kind[nIdx] != 4) {
                                kind[nIdx] = 5;
                                int cur = surfY[nIdx] != -32768 ? surfY[nIdx] : natH[nIdx];
                                if (cur < waterLevel) {
                                    surfY[nIdx] = (short)waterLevel;
                                }
                            }
                        }
                    }

                    return true;
                } else {
                    return false;
                }
            } else {
                return false;
            }
        } else {
            return false;
        }
    }

    private void ensureNat(int wx, int wz, int idx, short[] natH, byte[] existW) {
        if (existW[idx] == 0) {
            TerrainEngine.Column c = this.terrain.sample(wx, wz);
            natH[idx] = (short)c.height();
            existW[idx] = (byte)(c.waterLevel() > c.height() ? 2 : 1);
        }
    }

    private List<double[]> traceDownhillPath(
        int startX, int startZ, int maxSteps, double stepLen, long salt, int maxRadius, double minSlope, double maxSlope, int minElevation, boolean meander
    ) {
        List<double[]> pts = new ArrayList<>(maxSteps + 1);
        double cx = startX;
        double cz = startZ;
        int gradR = meander ? 5 : 3;
        double dx = this.terrain.sample(startX - gradR, startZ).height() - this.terrain.sample(startX + gradR, startZ).height();
        double dz = this.terrain.sample(startX, startZ - gradR).height() - this.terrain.sample(startX, startZ + gradR).height();
        double len = Math.hypot(dx, dz);
        if (len < 0.25) {
            double ang = TerrainNoise.unit(TerrainNoise.mix(salt + 3L)) * Math.PI * 2.0;
            dx = Math.cos(ang);
            dz = Math.sin(ang);
        } else {
            dx /= len;
            dz /= len;
        }

        pts.add(new double[]{cx, cz});
        int flatRun = 0;
        double prevH = this.terrain.sample(startX, startZ).height();

        for (int step = 0; step < maxSteps; step++) {
            double nx = cx + dx * stepLen;
            double nz = cz + dz * stepLen;
            if (Math.hypot(nx - startX, nz - startZ) > maxRadius) {
                break;
            }

            int ix = (int)Math.round(nx);
            int iz = (int)Math.round(nz);
            TerrainEngine.Column c = this.terrain.sample(ix, iz);
            if (c.waterLevel() > c.height() || c.river() || c.lake()) {
                pts.add(new double[]{nx, nz});
                break;
            }

            if (c.height() < minElevation
                || c.slope() > maxSlope
                || c.height() > prevH + 2.0
                || this.isEntranceThreat(ix, iz, c.height())
                || MountainWaterfalls.carvesColumn(this.terrain, this.seed, ix, iz)) {
                break;
            }

            if (c.slope() < minSlope) {
                if (++flatRun >= 4) {
                    break;
                }
            } else {
                flatRun = 0;
            }

            pts.add(new double[]{nx, nz});
            cx = nx;
            cz = nz;
            prevH = Math.min(prevH, c.height());
            double gx = this.terrain.sample(ix - gradR, iz).height() - this.terrain.sample(ix + gradR, iz).height();
            double gz = this.terrain.sample(ix, iz - gradR).height() - this.terrain.sample(ix, iz + gradR).height();
            double glen = Math.hypot(gx, gz);
            if (glen > 0.3) {
                double mx = dx * (meander ? 0.54 : 0.38) + gx / glen * (meander ? 0.46 : 0.62);
                double mz = dz * (meander ? 0.54 : 0.38) + gz / glen * (meander ? 0.46 : 0.62);
                double mlen = Math.hypot(mx, mz);
                if (mlen > 1.0E-4) {
                    dx = mx / mlen;
                    dz = mz / mlen;
                }
            }

            double meanderAmp = meander ? TerrainNoise.lerp(0.3, 0.1, TerrainNoise.smoother(0.05, 0.3, c.slope())) : 0.14;
            double bend = TerrainNoise.simplex(salt + 41L, cx, cz, meander ? 19.0 : 12.0) * meanderAmp;
            double bx = dx - dz * bend;
            double bz = dz + dx * bend;
            double blen = Math.hypot(bx, bz);
            dx = bx / blen;
            dz = bz / blen;
        }

        return pts;
    }

    private List<double[]> traceUphillTributary(
        double startX,
        double startZ,
        double initDirX,
        double initDirZ,
        int maxSteps,
        double stepLen,
        int anchorX,
        int anchorZ,
        int maxRadius,
        long salt,
        int minElevation
    ) {
        List<double[]> pts = new ArrayList<>(maxSteps + 1);
        double cx = startX;
        double cz = startZ;
        double dx = initDirX;
        double dz = initDirZ;
        pts.add(new double[]{cx, cz});
        int prevH = this.terrain.sample((int)Math.round(cx), (int)Math.round(cz)).height();

        for (int step = 0; step < maxSteps; step++) {
            double nx = cx + dx * stepLen;
            double nz = cz + dz * stepLen;
            if (Math.hypot(nx - anchorX, nz - anchorZ) > maxRadius) {
                break;
            }

            int ix = (int)Math.round(nx);
            int iz = (int)Math.round(nz);
            TerrainEngine.Column c = this.terrain.sample(ix, iz);
            if (c.waterLevel() > c.height()
                || c.river()
                || c.lake()
                || c.height() < minElevation
                || c.slope() > 0.74
                || c.height() < prevH - 1
                || this.isEntranceThreat(ix, iz, c.height())
                || MountainWaterfalls.carvesColumn(this.terrain, this.seed, ix, iz)) {
                break;
            }

            pts.add(new double[]{nx, nz});
            cx = nx;
            cz = nz;
            if (c.height() > prevH) {
                prevH = c.height();
            }

            double gx = this.terrain.sample(ix + 3, iz).height() - this.terrain.sample(ix - 3, iz).height();
            double gz = this.terrain.sample(ix, iz + 3).height() - this.terrain.sample(ix, iz - 3).height();
            double glen = Math.hypot(gx, gz);
            if (glen > 0.35 && step >= 2) {
                double ux = gx / glen;
                double uz = gz / glen;
                if (ux * dx + uz * dz > -0.15) {
                    double mx = dx * 0.56 + ux * 0.44;
                    double mz = dz * 0.56 + uz * 0.44;
                    double mlen = Math.hypot(mx, mz);
                    if (mlen > 1.0E-4) {
                        dx = mx / mlen;
                        dz = mz / mlen;
                    }
                }
            }

            double bend = TerrainNoise.simplex(salt + 59L, cx, cz, 12.0) * 0.14;
            double bx = dx - dz * bend;
            double bz = dz + dx * bend;
            double blen = Math.hypot(bx, bz);
            dx = bx / blen;
            dz = bz / blen;
        }

        return pts;
    }

    private static double[] projectOntoPolyline(List<Microgeomorphology.PathNode> branch, double x, double z, double maxReach, double[] out) {
        double maxDist2 = maxReach * maxReach;
        double bestDist2 = maxDist2 + 1.0E-6;
        double bestHw = 0.0;
        double bestDepth = 0.0;

        for (int i = 0; i < branch.size() - 1; i++) {
            Microgeomorphology.PathNode a = branch.get(i);
            Microgeomorphology.PathNode b = branch.get(i + 1);
            if (x < (a.x < b.x ? a.x : b.x) - maxReach || x > (a.x > b.x ? a.x : b.x) + maxReach
                || z < (a.z < b.z ? a.z : b.z) - maxReach || z > (a.z > b.z ? a.z : b.z) + maxReach) {
                continue;
            }
            double abx = b.x - a.x;
            double abz = b.z - a.z;
            double ab2 = abx * abx + abz * abz;
            double t = ab2 < 1.0E-6 ? 0.0 : TerrainNoise.clamp(((x - a.x) * abx + (z - a.z) * abz) / ab2, 0.0, 1.0);
            double px = a.x + abx * t;
            double pz = a.z + abz * t;
            double d2 = (x - px) * (x - px) + (z - pz) * (z - pz);
            if (d2 < bestDist2) {
                bestDist2 = d2;
                bestHw = TerrainNoise.lerp(a.halfWidth, b.halfWidth, t);
                bestDepth = TerrainNoise.lerp(a.maxDepth, b.maxDepth, t);
            }
        }

        if (bestDist2 > maxDist2) {
            return null;
        }
        out[0] = Math.sqrt(bestDist2);
        out[1] = bestHw;
        out[2] = bestDepth;
        return out;
    }

    private boolean isSpringCandidateColumn(TerrainEngine.Column col, int x, int z, int sea, double snowLineBase) {
        if (col.waterLevel() <= col.height() && !col.river() && !col.lake() && !col.waterfall() && !col.underground().present()) {
            if (col.height() < sea + 4 || col.height() > snowLineBase + col.temperature() * 470.0 - 28.0) {
                return false;
            } else if (col.riverInfluence() > 0.68 || col.lakeInfluence() > 0.62 || col.lakeShoreline() > 0.68) {
                return false;
            } else if (col.temperature() < -0.56 || col.humidity() < -0.24) {
                return false;
            } else if (col.slope() < 0.03 || col.slope() > 0.44) {
                return false;
            } else {
                return !isSpringBiome(col.biome()) ? false : !MountainWaterfalls.carvesColumn(this.terrain, this.seed, x, z);
            }
        } else {
            return false;
        }
    }

    private boolean isGullyCandidateColumn(TerrainEngine.Column col, int x, int z, int sea) {
        if (col.waterLevel() <= col.height() && !col.river() && !col.lake() && !col.waterfall() && !col.underground().present()) {
            if (col.height() < sea + 10) {
                return false;
            } else if (col.riverInfluence() > 0.28 || col.lakeInfluence() > 0.22) {
                return false;
            } else if (col.slope() < 0.14 || col.slope() > 0.62) {
                return false;
            } else {
                return !isGullyBiome(col.biome())
                    ? false
                    : !this.isEntranceThreat(x, z, col.height()) && !MountainWaterfalls.carvesColumn(this.terrain, this.seed, x, z);
            }
        } else {
            return false;
        }
    }

    private boolean isDryStreamCandidateColumn(TerrainEngine.Column col, int x, int z, int sea) {
        if (col.waterLevel() <= col.height() && !col.river() && !col.lake() && !col.waterfall() && !col.underground().present()) {
            if (col.height() < sea + 5) {
                return false;
            } else if (col.riverInfluence() > 0.26 || col.lakeInfluence() > 0.2) {
                return false;
            } else if (col.slope() < 0.015 || col.slope() > 0.34) {
                return false;
            } else {
                return !isDryStreamBiome(col.biome())
                    ? false
                    : !this.isEntranceThreat(x, z, col.height()) && !MountainWaterfalls.carvesColumn(this.terrain, this.seed, x, z);
            }
        } else {
            return false;
        }
    }

    private boolean isEntranceThreat(int x, int z, int surfaceY) {
        List<Passage> passages = this.terrain.entrances().aroundChunk(x & -16, z & -16);
        if (passages.isEmpty()) {
            return false;
        }

        TerrainEngine.Column col = this.terrain.sample(x, z);

        for (int i = 0; i < passages.size(); i++) {
            Interval iv = passages.get(i).sample(x, z, col, this.terrain.bounds());
            if (iv != null && iv.top() >= surfaceY - 5 && iv.bottom() <= surfaceY + 2) {
                return true;
            }
        }

        return false;
    }

    private boolean isCaveThreat(int x, int z, int surfaceY) {
        if (this.isEntranceThreat(x, z, surfaceY)) {
            return true;
        }

        TerrainEngine.Column col = this.terrain.sample(x, z);
        Column cave = this.terrain.caves().sample(x, z, col);

        for (int dy = 0; dy <= 5; dy++) {
            int k = cave.at(surfaceY - dy);
            if (k == 1 || k == 5 || k == 2) {
                return true;
            }
        }

        return false;
    }

    private static boolean isSpringBiome(BiomeKind b) {
        return switch (b) {
            case PLAINS, MEADOW, FLOWER_FOREST, FOREST, BIRCH_FOREST, DARK_FOREST, TAIGA, OLD_GROWTH_PINE_TAIGA, GROVE, CHERRY_GROVE, SWAMP, SHIELD, YOSEMITE_VALLEY, ALPINE_VALLEY, JUNGLE, BAMBOO_JUNGLE, ALDER_CARR, LARCH_WOODLAND -> true;
            default -> false;
        };
    }

    private static boolean isWoodedSpringBiome(BiomeKind b) {
        return switch (b) {
            case FLOWER_FOREST, FOREST, BIRCH_FOREST, DARK_FOREST, TAIGA, OLD_GROWTH_PINE_TAIGA, GROVE, CHERRY_GROVE, SHIELD, YOSEMITE_VALLEY, ALPINE_VALLEY, ALDER_CARR, LARCH_WOODLAND -> true;
            default -> false;
        };
    }

    private static boolean isWillowPondBiome(BiomeKind b) {
        return switch (b) {
            case PLAINS, MEADOW, FLOWER_FOREST, FOREST, BIRCH_FOREST, DARK_FOREST, TAIGA, OLD_GROWTH_PINE_TAIGA, GROVE, CHERRY_GROVE, SWAMP, SHIELD, YOSEMITE_VALLEY, ALPINE_VALLEY, JUNGLE, BAMBOO_JUNGLE, ALDER_CARR, LARCH_WOODLAND -> true;
            default -> false;
        };
    }

    private static boolean isGullyBiome(BiomeKind b) {
        return switch (b) {
            case PLAINS, MEADOW, FLOWER_FOREST, FOREST, BIRCH_FOREST, DARK_FOREST, TAIGA, OLD_GROWTH_PINE_TAIGA, GROVE, CHERRY_GROVE, SHIELD, YOSEMITE_VALLEY, ALPINE_VALLEY, ALPINE_CRAGS, ALDER_CARR, LARCH_WOODLAND, SNOWY_TAIGA, SAVANNA, BADLANDS, WOODED_BADLANDS, JAGGED_PEAKS, STONY_PEAKS -> true;
            default -> false;
        };
    }

    private static boolean isDryStreamBiome(BiomeKind b) {
        return switch (b) {
            case PLAINS, MEADOW, FOREST, BIRCH_FOREST, TAIGA, SHIELD, YOSEMITE_VALLEY, SAVANNA, BADLANDS, WOODED_BADLANDS, DESERT, BRYCE_HOODOOS -> true;
            default -> false;
        };
    }

    private static boolean isAridDryStream(TerrainEngine.Column col) {
        BiomeKind b = col.biome();
        return b == BiomeKind.DESERT
            || b == BiomeKind.BADLANDS
            || b == BiomeKind.WOODED_BADLANDS
            || b == BiomeKind.BRYCE_HOODOOS
            || b == BiomeKind.SAVANNA
            || col.dryLandscape() > 0.4
            || col.humidity() < -0.12;
    }

    private record CachedDryStream(int gx, int gz, Microgeomorphology.DryStreamSite site) {
    }

    private record CachedGully(int gx, int gz, Microgeomorphology.GullySite site) {
    }

    private record CachedSpring(int gx, int gz, Microgeomorphology.SpringSite site) {
    }

    public record DryStreamSite(
        int cellX,
        int cellZ,
        long salt,
        int minX,
        int minZ,
        int maxX,
        int maxZ,
        int width,
        int height,
        boolean arid,
        int channelLength,
        int puddleCount,
        byte[] cutBlocks,
        short[] puddleWaterY,
        short[] surfaceY,
        byte[] kind
    ) {
        public boolean intersectsChunk(int x0, int z0) {
            return this.maxX >= x0 && this.minX <= x0 + 15 && this.maxZ >= z0 && this.minZ <= z0 + 15;
        }

        public boolean contains(int x, int z) {
            return x >= this.minX && x <= this.maxX && z >= this.minZ && z <= this.maxZ;
        }

        public int index(int x, int z) {
            return (z - this.minZ) * this.width + (x - this.minX);
        }

        public int cutAt(int x, int z) {
            return this.contains(x, z) ? this.cutBlocks[this.index(x, z)] : 0;
        }

        public short puddleWaterAt(int x, int z) {
            return this.contains(x, z) ? this.puddleWaterY[this.index(x, z)] : -32768;
        }

        public short surfaceYAt(int x, int z) {
            return this.contains(x, z) ? this.surfaceY[this.index(x, z)] : -32768;
        }

        public byte kindAt(int x, int z) {
            return this.contains(x, z) ? this.kind[this.index(x, z)] : 0;
        }
    }

    public record GullySite(
        int cellX,
        int cellZ,
        long salt,
        int minX,
        int minZ,
        int maxX,
        int maxZ,
        int width,
        int height,
        int branchCount,
        int mainLength,
        byte[] cutBlocks,
        byte[] kind
    ) {
        public boolean intersectsChunk(int x0, int z0) {
            return this.maxX >= x0 && this.minX <= x0 + 15 && this.maxZ >= z0 && this.minZ <= z0 + 15;
        }

        public boolean contains(int x, int z) {
            return x >= this.minX && x <= this.maxX && z >= this.minZ && z <= this.maxZ;
        }

        public int index(int x, int z) {
            return (z - this.minZ) * this.width + (x - this.minX);
        }

        public int cutAt(int x, int z) {
            return this.contains(x, z) ? this.cutBlocks[this.index(x, z)] : 0;
        }

        public byte kindAt(int x, int z) {
            return this.contains(x, z) ? this.kind[this.index(x, z)] : 0;
        }
    }

    private record PathNode(double x, double z, double t, double halfWidth, double maxDepth, boolean mergesAtEnd) {
    }

    public record SpringSite(
        int cellX,
        int cellZ,
        long salt,
        int minX,
        int minZ,
        int maxX,
        int maxZ,
        int width,
        int height,
        int sourceX,
        int sourceZ,
        int sourceWaterY,
        double headRadius,
        int rillLength,
        boolean flowsIntoWaterBody,
        int pondX,
        int pondZ,
        int pondWaterY,
        double pondRadius,
        boolean hasWillow,
        int willowX,
        int willowY,
        int willowZ,
        long willowSalt,
        BiomeKind biome,
        short[] waterY,
        short[] surfaceY,
        byte[] kind,
        byte[] accent
    ) {
        public boolean intersectsChunk(int x0, int z0) {
            return this.maxX >= x0 && this.minX <= x0 + 15 && this.maxZ >= z0 && this.minZ <= z0 + 15;
        }

        public boolean intersectsRegion(int rx0, int rz0, int rx1, int rz1) {
            return this.maxX >= rx0 && this.minX <= rx1 && this.maxZ >= rz0 && this.minZ <= rz1;
        }

        public boolean contains(int x, int z) {
            return x >= this.minX && x <= this.maxX && z >= this.minZ && z <= this.maxZ;
        }

        public int index(int x, int z) {
            return (z - this.minZ) * this.width + (x - this.minX);
        }

        public boolean isWaterAt(int x, int z) {
            return !this.contains(x, z) ? false : this.waterY[this.index(x, z)] != -32768;
        }

        public byte kindAt(int x, int z) {
            return this.contains(x, z) ? this.kind[this.index(x, z)] : 0;
        }

        public short waterYAt(int x, int z) {
            return this.contains(x, z) ? this.waterY[this.index(x, z)] : -32768;
        }

        public short surfaceYAt(int x, int z) {
            return this.contains(x, z) ? this.surfaceY[this.index(x, z)] : -32768;
        }

        public byte accentAt(int x, int z) {
            return this.contains(x, z) ? this.accent[this.index(x, z)] : 0;
        }
    }
}
