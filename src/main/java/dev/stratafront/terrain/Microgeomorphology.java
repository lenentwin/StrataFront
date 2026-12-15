package dev.stratafront.terrain;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicReferenceArray;

import static dev.stratafront.terrain.BiomeKind.*;
import static dev.stratafront.terrain.TerrainNoise.*;

/**
 * Deterministic, chunk-order-independent microgeomorphology engine driven by StrataFront's
 * existing relief, hydrology, climate, and geology fields.
 *
 * <p>Generates three sparse, eye-level natural landforms without any disconnected surface noise:
 * <ol>
 *   <li><b>Natural Springs</b> ({@link SpringSite}): 2–7 block foothill/hollow water sources with
 *       physically sealed basins, optional gradient-following outflow rills flowing into existing
 *       lakes/rivers or forming small terminal ponds (with optional shore willows on larger ponds),
 *       and spaced mossy boulders/pebbles.</li>
 *   <li><b>Erosion Gullies</b> ({@link GullySite}): 1–4 block wide, 1–3 block deep slope-aligned
 *       surface runoff channels with smooth tapering ends, irregular banks, exposed subsoil/rock,
 *       and dendritic branching/merging tributaries.</li>
 *   <li><b>Dry Streams</b> ({@link DryStreamSite}): 2–6 block wide meandering ephemeral channels
 *       and arid wadis following natural terrain depressions, lined with geology-matched sediments,
 *       uneven bank vegetation, and rare watertight residual puddles.</li>
 * </ol>
 *
 * <p>Each feature is pre-rasterized once per cell onto a compact bounding box and stored in a
 * lock-free direct-mapped cache so chunk terrain/feature queries execute in O(1) with zero seams.
 */
public final class Microgeomorphology {
    public static final int SPRING_CELL = 160;
    public static final int SPRING_REACH = 62;
    public static final int GULLY_CELL = 144;
    public static final int GULLY_REACH = 54;
    public static final int DRY_CELL = 208;
    public static final int DRY_REACH = 76;

    public static final short NO_VALUE = Short.MIN_VALUE;

    // SpringSite cell kinds
    public static final byte SPRING_NONE = 0;
    public static final byte SPRING_HEAD_WATER = 1;
    public static final byte SPRING_RILL_WATER = 2;
    public static final byte SPRING_POND_WATER = 3;
    public static final byte SPRING_ROCKY_NICHE = 4;
    public static final byte SPRING_WET_BANK = 5;
    public static final byte SPRING_MOIST_MARGIN = 6;

    // SpringSite accents (deliberately spaced to stay subtle and natural)
    public static final byte ACCENT_NONE = 0;
    public static final byte ACCENT_MOSSY_BOULDER_SMALL = 1;
    public static final byte ACCENT_MOSSY_BOULDER_TALL = 2;
    public static final byte ACCENT_MOSSY_PEBBLES = 3;
    public static final byte ACCENT_RIVER_PEBBLES_WET = 4;
    public static final byte ACCENT_REED = 5;
    public static final byte ACCENT_LILY_PAD = 6;

    // GullySite cell kinds
    public static final byte GULLY_NONE = 0;
    public static final byte GULLY_CORE = 1;
    public static final byte GULLY_BANK = 2;
    public static final byte GULLY_RIM = 3;

    // DryStreamSite cell kinds
    public static final byte DRY_NONE = 0;
    public static final byte DRY_BED_CENTER = 1;
    public static final byte DRY_BED_EDGE = 2;
    public static final byte DRY_BANK = 3;
    public static final byte DRY_PUDDLE_WATER = 4;
    public static final byte DRY_PUDDLE_RIM = 5;

    private static final int CACHE_SIZE = 512;
    private static final int CACHE_MASK = CACHE_SIZE - 1;
    private static final int[][] DIR4 = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
    private static final int[][] DIR8 = {
        {1, 0}, {-1, 0}, {0, 1}, {0, -1},
        {1, 1}, {1, -1}, {-1, 1}, {-1, -1}
    };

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

    private final AtomicReferenceArray<CachedSpring> springCache;
    private final AtomicReferenceArray<CachedGully> gullyCache;
    private final AtomicReferenceArray<CachedDryStream> dryStreamCache;

    private record CachedSpring(int gx, int gz, SpringSite site) {}
    private record CachedGully(int gx, int gz, GullySite site) {}
    private record CachedDryStream(int gx, int gz, DryStreamSite site) {}

    public record SpringSite(
        int cellX, int cellZ, long salt,
        int minX, int minZ, int maxX, int maxZ, int width, int height,
        int sourceX, int sourceZ, int sourceWaterY, double headRadius,
        int rillLength, boolean flowsIntoWaterBody,
        int pondX, int pondZ, int pondWaterY, double pondRadius,
        boolean hasWillow, int willowX, int willowY, int willowZ, long willowSalt,
        BiomeKind biome,
        short[] waterY, short[] surfaceY, byte[] kind, byte[] accent
    ) {
        public boolean intersectsChunk(int x0, int z0) {
            return maxX >= x0 && minX <= x0 + 15 && maxZ >= z0 && minZ <= z0 + 15;
        }

        public boolean intersectsRegion(int rx0, int rz0, int rx1, int rz1) {
            return maxX >= rx0 && minX <= rx1 && maxZ >= rz0 && minZ <= rz1;
        }

        public boolean contains(int x, int z) {
            return x >= minX && x <= maxX && z >= minZ && z <= maxZ;
        }

        public int index(int x, int z) {
            return (z - minZ) * width + (x - minX);
        }

        public boolean isWaterAt(int x, int z) {
            if (!contains(x, z)) return false;
            return waterY[index(x, z)] != NO_VALUE;
        }

        public byte kindAt(int x, int z) {
            return contains(x, z) ? kind[index(x, z)] : SPRING_NONE;
        }

        public short waterYAt(int x, int z) {
            return contains(x, z) ? waterY[index(x, z)] : NO_VALUE;
        }

        public short surfaceYAt(int x, int z) {
            return contains(x, z) ? surfaceY[index(x, z)] : NO_VALUE;
        }

        public byte accentAt(int x, int z) {
            return contains(x, z) ? accent[index(x, z)] : ACCENT_NONE;
        }
    }

    public record GullySite(
        int cellX, int cellZ, long salt,
        int minX, int minZ, int maxX, int maxZ, int width, int height,
        int branchCount, int mainLength,
        byte[] cutBlocks, byte[] kind
    ) {
        public boolean intersectsChunk(int x0, int z0) {
            return maxX >= x0 && minX <= x0 + 15 && maxZ >= z0 && minZ <= z0 + 15;
        }

        public boolean contains(int x, int z) {
            return x >= minX && x <= maxX && z >= minZ && z <= maxZ;
        }

        public int index(int x, int z) {
            return (z - minZ) * width + (x - minX);
        }

        public int cutAt(int x, int z) {
            return contains(x, z) ? cutBlocks[index(x, z)] : 0;
        }

        public byte kindAt(int x, int z) {
            return contains(x, z) ? kind[index(x, z)] : GULLY_NONE;
        }
    }

    public record DryStreamSite(
        int cellX, int cellZ, long salt,
        int minX, int minZ, int maxX, int maxZ, int width, int height,
        boolean arid, int channelLength, int puddleCount,
        byte[] cutBlocks, short[] puddleWaterY, short[] surfaceY, byte[] kind
    ) {
        public boolean intersectsChunk(int x0, int z0) {
            return maxX >= x0 && minX <= x0 + 15 && maxZ >= z0 && minZ <= z0 + 15;
        }

        public boolean contains(int x, int z) {
            return x >= minX && x <= maxX && z >= minZ && z <= maxZ;
        }

        public int index(int x, int z) {
            return (z - minZ) * width + (x - minX);
        }

        public int cutAt(int x, int z) {
            return contains(x, z) ? cutBlocks[index(x, z)] : 0;
        }

        public short puddleWaterAt(int x, int z) {
            return contains(x, z) ? puddleWaterY[index(x, z)] : NO_VALUE;
        }

        public short surfaceYAt(int x, int z) {
            return contains(x, z) ? surfaceY[index(x, z)] : NO_VALUE;
        }

        public byte kindAt(int x, int z) {
            return contains(x, z) ? kind[index(x, z)] : DRY_NONE;
        }
    }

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

        this.springCache = springsEnabled ? new AtomicReferenceArray<>(CACHE_SIZE) : null;
        this.gullyCache = gulliesEnabled ? new AtomicReferenceArray<>(CACHE_SIZE) : null;
        this.dryStreamCache = dryStreamsEnabled ? new AtomicReferenceArray<>(CACHE_SIZE) : null;
    }

    public boolean enabled() {
        return springsEnabled || gulliesEnabled || dryStreamsEnabled;
    }

    public boolean springsEnabled() {
        return springsEnabled;
    }

    public boolean gulliesEnabled() {
        return gulliesEnabled;
    }

    public boolean dryStreamsEnabled() {
        return dryStreamsEnabled;
    }

    /** Cached lookup for all springs intersecting the chunk {@code [x0..x0+15] x [z0..z0+15]}. */
    public List<SpringSite> springsForChunk(int x0, int z0) {
        return springsForRegion(x0, z0, x0 + 15, z0 + 15);
    }

    /** Cached lookup for all springs intersecting an arbitrary world block rectangle (used by willow rendering). */
    public List<SpringSite> springsForRegion(int rx0, int rz0, int rx1, int rz1) {
        if (!springsEnabled) return List.of();
        int gx0 = Math.floorDiv(rx0 - SPRING_REACH, SPRING_CELL);
        int gx1 = Math.floorDiv(rx1 + SPRING_REACH, SPRING_CELL);
        int gz0 = Math.floorDiv(rz0 - SPRING_REACH, SPRING_CELL);
        int gz1 = Math.floorDiv(rz1 + SPRING_REACH, SPRING_CELL);
        List<SpringSite> out = List.of();
        for (int gz = gz0; gz <= gz1; gz++) {
            for (int gx = gx0; gx <= gx1; gx++) {
                SpringSite site = springAtCell(gx, gz);
                if (site != null && site.intersectsRegion(rx0, rz0, rx1, rz1)) {
                    if (out.isEmpty()) out = new ArrayList<>(2);
                    out.add(site);
                }
            }
        }
        return out;
    }

    /** Cached lookup for all erosion gullies intersecting the chunk {@code [x0..x0+15] x [z0..z0+15]}. */
    public List<GullySite> gulliesForChunk(int x0, int z0) {
        if (!gulliesEnabled) return List.of();
        int gx0 = Math.floorDiv(x0 - GULLY_REACH, GULLY_CELL);
        int gx1 = Math.floorDiv(x0 + 15 + GULLY_REACH, GULLY_CELL);
        int gz0 = Math.floorDiv(z0 - GULLY_REACH, GULLY_CELL);
        int gz1 = Math.floorDiv(z0 + 15 + GULLY_REACH, GULLY_CELL);
        List<GullySite> out = List.of();
        for (int gz = gz0; gz <= gz1; gz++) {
            for (int gx = gx0; gx <= gx1; gx++) {
                GullySite site = gullyAtCell(gx, gz);
                if (site != null && site.intersectsChunk(x0, z0)) {
                    if (out.isEmpty()) out = new ArrayList<>(2);
                    out.add(site);
                }
            }
        }
        return out;
    }

    /** Cached lookup for all dry streams intersecting the chunk {@code [x0..x0+15] x [z0..z0+15]}. */
    public List<DryStreamSite> dryStreamsForChunk(int x0, int z0) {
        if (!dryStreamsEnabled) return List.of();
        int gx0 = Math.floorDiv(x0 - DRY_REACH, DRY_CELL);
        int gx1 = Math.floorDiv(x0 + 15 + DRY_REACH, DRY_CELL);
        int gz0 = Math.floorDiv(z0 - DRY_REACH, DRY_CELL);
        int gz1 = Math.floorDiv(z0 + 15 + DRY_REACH, DRY_CELL);
        List<DryStreamSite> out = List.of();
        for (int gz = gz0; gz <= gz1; gz++) {
            for (int gx = gx0; gx <= gx1; gx++) {
                DryStreamSite site = dryStreamAtCell(gx, gz);
                if (site != null && site.intersectsChunk(x0, z0)) {
                    if (out.isEmpty()) out = new ArrayList<>(2);
                    out.add(site);
                }
            }
        }
        return out;
    }

    /**
     * Fast cached check used by {@code ForestDecorator} so wild trees never sprout inside spring water,
     * terminal ponds, carved dry stream channels, or deep erosion gullies.
     */
    public boolean blocksTreeAt(int x, int z) {
        if (!enabled()) return false;
        if (springsEnabled) {
            int gx0 = Math.floorDiv(x - SPRING_REACH, SPRING_CELL);
            int gx1 = Math.floorDiv(x + SPRING_REACH, SPRING_CELL);
            int gz0 = Math.floorDiv(z - SPRING_REACH, SPRING_CELL);
            int gz1 = Math.floorDiv(z + SPRING_REACH, SPRING_CELL);
            for (int gz = gz0; gz <= gz1; gz++) {
                for (int gx = gx0; gx <= gx1; gx++) {
                    SpringSite s = springAtCell(gx, gz);
                    if (s == null || !s.contains(x, z)) continue;
                    byte k = s.kindAt(x, z);
                    if (k == SPRING_HEAD_WATER || k == SPRING_RILL_WATER || k == SPRING_POND_WATER
                        || k == SPRING_ROCKY_NICHE) {
                        return true;
                    }
                    // Keep space immediately around a planned pond willow clear so trees don't collide into its trunk.
                    if (s.hasWillow() && Math.abs(x - s.willowX()) <= 3 && Math.abs(z - s.willowZ()) <= 3) {
                        return true;
                    }
                }
            }
        }
        if (dryStreamsEnabled) {
            int gx0 = Math.floorDiv(x - DRY_REACH, DRY_CELL);
            int gx1 = Math.floorDiv(x + DRY_REACH, DRY_CELL);
            int gz0 = Math.floorDiv(z - DRY_REACH, DRY_CELL);
            int gz1 = Math.floorDiv(z + DRY_REACH, DRY_CELL);
            for (int gz = gz0; gz <= gz1; gz++) {
                for (int gx = gx0; gx <= gx1; gx++) {
                    DryStreamSite d = dryStreamAtCell(gx, gz);
                    if (d == null || !d.contains(x, z)) continue;
                    byte k = d.kindAt(x, z);
                    if (k == DRY_BED_CENTER || k == DRY_BED_EDGE || k == DRY_PUDDLE_WATER) {
                        return true;
                    }
                }
            }
        }
        if (gulliesEnabled) {
            int gx0 = Math.floorDiv(x - GULLY_REACH, GULLY_CELL);
            int gx1 = Math.floorDiv(x + GULLY_REACH, GULLY_CELL);
            int gz0 = Math.floorDiv(z - GULLY_REACH, GULLY_CELL);
            int gz1 = Math.floorDiv(z + GULLY_REACH, GULLY_CELL);
            for (int gz = gz0; gz <= gz1; gz++) {
                for (int gx = gx0; gx <= gx1; gx++) {
                    GullySite g = gullyAtCell(gx, gz);
                    if (g != null && g.cutAt(x, z) >= 2) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    public SpringSite springAtCell(int gx, int gz) {
        if (!springsEnabled) return null;
        int slot = cacheSlot(gx, gz);
        CachedSpring cached = springCache.get(slot);
        if (cached != null && cached.gx == gx && cached.gz == gz) {
            return cached.site;
        }
        SpringSite built = computeSpringSite(gx, gz);
        springCache.set(slot, new CachedSpring(gx, gz, built));
        return built;
    }

    public GullySite gullyAtCell(int gx, int gz) {
        if (!gulliesEnabled) return null;
        int slot = cacheSlot(gx, gz);
        CachedGully cached = gullyCache.get(slot);
        if (cached != null && cached.gx == gx && cached.gz == gz) {
            return cached.site;
        }
        GullySite built = computeGullySite(gx, gz);
        gullyCache.set(slot, new CachedGully(gx, gz, built));
        return built;
    }

    public DryStreamSite dryStreamAtCell(int gx, int gz) {
        if (!dryStreamsEnabled) return null;
        int slot = cacheSlot(gx, gz);
        CachedDryStream cached = dryStreamCache.get(slot);
        if (cached != null && cached.gx == gx && cached.gz == gz) {
            return cached.site;
        }
        DryStreamSite built = computeDryStreamSite(gx, gz);
        dryStreamCache.set(slot, new CachedDryStream(gx, gz, built));
        return built;
    }

    private static int cacheSlot(int gx, int gz) {
        return ((gx * 73856093) ^ (gz * 19349663)) & CACHE_MASK;
    }

    // =========================================================================
    // 1. NATURAL SPRINGS (2-7 block basins + outflow rills + terminal ponds + willows)
    // =========================================================================

    private SpringSite computeSpringSite(int gx, int gz) {
        long bits = hash(seed ^ 0x51b9e2a74d31c803L, gx, gz);
        // Deliberately sparse: ~28% cell activation at freq=1.0 (filtered further by relief & climate).
        double activeChance = clamp(0.28 * springsFreq, 0.0, 0.90);
        if (unit(bits) >= activeChance) return null;

        int sea = terrain.bounds().seaLevel();
        double snowLineBase = terrain.settings().option(WorldOption.SNOW_LINE_Y);

        int bestX = 0, bestZ = 0;
        double bestScore = Double.NEGATIVE_INFINITY;
        TerrainEngine.Column bestCol = null;
        double bestDownX = 1.0, bestDownZ = 0.0;

        // Probe 6 deterministic candidates inside cell interior (padded away from cell borders)
        int pad = 28;
        int span = SPRING_CELL - pad * 2;
        for (int i = 0; i < 6; i++) {
            long pb = mix(bits + 17L * (i + 1));
            int px = gx * SPRING_CELL + pad + (int) (unit(pb) * span);
            int pz = gz * SPRING_CELL + pad + (int) (unit(mix(pb + 3)) * span);
            TerrainEngine.Column col = terrain.sample(px, pz);
            if (!isSpringCandidateColumn(col, px, pz, sea, snowLineBase)) continue;

            // Sample 8-point ring (r=8) to identify foothill base or natural moist hollow.
            // Allow nearby lakes/rivers downhill so outflow rills can naturally feed into them!
            int h = col.height();
            int minH = h, maxH = h;
            int sumH = 0;
            double gradX = 0.0, gradZ = 0.0;
            boolean badRing = false;
            for (int k = 0; k < 8; k++) {
                double ang = k * (Math.PI / 4.0);
                // Keep immediate 4-block collar dry so head basin never overlaps water directly
                TerrainEngine.Column nearC = terrain.sample(
                    px + (int) Math.round(Math.cos(ang) * 4.0),
                    pz + (int) Math.round(Math.sin(ang) * 4.0));
                if (nearC.waterLevel() > nearC.height()) {
                    badRing = true;
                    break;
                }
                int rx = px + (int) Math.round(Math.cos(ang) * 8.0);
                int rz = pz + (int) Math.round(Math.sin(ang) * 8.0);
                TerrainEngine.Column rc = terrain.sample(rx, rz);
                int rh = rc.waterLevel() > rc.height() ? Math.min(rc.height(), rc.waterLevel()) : rc.height();
                if (rh < minH) minH = rh;
                if (rh > maxH) maxH = rh;
                sumH += rh;
                double diff = h - rh; // positive toward lower ground / nearby lake or river
                gradX += Math.cos(ang) * diff;
                gradZ += Math.sin(ang) * diff;
            }
            if (badRing) continue;

            double avgH = sumH / 8.0;
            double concavity = avgH - h;
            boolean foothill = (maxH - h) >= 3 && (h - minH) <= 5 && col.slope() >= 0.06 && col.slope() <= 0.40;
            boolean hollow = concavity >= 0.35 && col.slope() <= 0.28 && col.humidity() > -0.04;
            if (!foothill && !hollow) continue;

            if (isEntranceThreat(px, pz, h)) continue;

            double score = col.humidity() * 2.2
                + (foothill ? 1.4 + Math.min(2.0, (maxH - h) * 0.25) : 0.0)
                + (hollow ? 1.1 + Math.min(1.8, concavity * 0.9) : 0.0)
                + (isWoodedSpringBiome(col.biome()) ? 0.9 : 0.2)
                + col.weatheredSlope() * 0.6
                - Math.abs(col.slope() - 0.18) * 2.4;

            if (score > bestScore) {
                bestScore = score;
                bestX = px;
                bestZ = pz;
                bestCol = col;
                double glen = Math.hypot(gradX, gradZ);
                if (glen > 0.25) {
                    bestDownX = gradX / glen;
                    bestDownZ = gradZ / glen;
                } else {
                    double a = unit(mix(pb + 9)) * Math.PI * 2.0;
                    bestDownX = Math.cos(a);
                    bestDownZ = Math.sin(a);
                }
            }
        }
        if (bestCol == null) return null;
        if (isCaveThreat(bestX, bestZ, bestCol.height())) return null;

        // 1. Organic head basin radius: diameter typically 2..7 blocks (radius 1.15..3.25 * scale)
        double scaleClamp = clamp(springsScale, 0.50, 1.85);
        double headR = clamp(lerp(1.15, 2.85, unit(mix(bits + 101))) * Math.sqrt(scaleClamp), 1.05, 3.6);
        int centerH = bestCol.height();

        // Compute recessed natural water level so the spring sits cleanly inside terrain (never perched above ground)
        int minRimH = centerH;
        for (int k = 0; k < 8; k++) {
            double ang = k * (Math.PI / 4.0);
            int rx = bestX + (int) Math.round(Math.cos(ang) * (headR + 1.4));
            int rz = bestZ + (int) Math.round(Math.sin(ang) * (headR + 1.4));
            int rh = terrain.sample(rx, rz).height();
            if (rh < minRimH) minRimH = rh;
        }
        int sourceWaterY = Math.min(centerH - 1, Math.max(centerH - 2, minRimH));
        if (sourceWaterY <= sea + 2) return null;

        // 2. Trace downhill outflow rill following actual terrain gradient
        List<int[]> rillPoints = new ArrayList<>(48); // [wx, wz, waterY]
        double curX = bestX + bestDownX * (headR + 0.5);
        double curZ = bestZ + bestDownZ * (headR + 0.5);
        double dirX = bestDownX;
        double dirZ = bestDownZ;
        int curWaterY = sourceWaterY;
        int maxSteps = (int) Math.round(clamp(lerp(16, 40, unit(mix(bits + 109))) * scaleClamp, 10, SPRING_REACH - 14));
        boolean flowsIntoWater = false;
        int flatSteps = 0;

        // Only launch an outflow rill if downhill terrain accepts water (~72% of springs; others stay quiet forest pools)
        int outletGround = terrain.sample((int) Math.round(curX), (int) Math.round(curZ)).height();
        boolean nearWaterBody = bestCol.lakeInfluence() > 0.15 || bestCol.riverInfluence() > 0.18;
        boolean canFlowOut = outletGround <= sourceWaterY + 1 && bestCol.slope() >= 0.05
            && (nearWaterBody || unit(mix(bits + 113L)) < 0.72);
        if (canFlowOut) {
            int lastPx = bestX;
            int lastPz = bestZ;
            for (int step = 0; step < maxSteps; step++) {
                int px = (int) Math.round(curX);
                int pz = (int) Math.round(curZ);
                if (Math.abs(px - bestX) > SPRING_REACH - 12 || Math.abs(pz - bestZ) > SPRING_REACH - 12) break;

                TerrainEngine.Column pc = terrain.sample(px, pz);
                int ph = pc.height();

                // Reached an existing river, lake, or ocean -> merge cleanly into it!
                if (pc.waterLevel() > ph) {
                    if (pc.waterLevel() <= curWaterY) {
                        int mergeY = Math.max(curWaterY - 1, pc.waterLevel());
                        rillPoints.add(new int[]{px, pz, mergeY});
                        flowsIntoWater = true;
                    }
                    break;
                }
                if (ph > curWaterY + 2 || ph <= sea + 1) break;
                if (isEntranceThreat(px, pz, ph) || ((step & 7) == 0 && isCaveThreat(px, pz, ph))
                    || MountainWaterfalls.carvesColumn(terrain, seed, px, pz)) break;

                // Monotonic 1-block max drop per step so water never forms floating vertical walls
                int desiredY = ph - 1;
                int nextWaterY;
                if (desiredY < curWaterY) {
                    if (curWaterY - desiredY > 2) break; // too sheer a cliff drop — stop cleanly before cliff
                    nextWaterY = curWaterY - 1;
                    flatSteps = 0;
                } else {
                    nextWaterY = curWaterY;
                    flatSteps++;
                }

                if (px != lastPx || pz != lastPz) {
                    // Insert orthogonal bridge step if moving diagonally so the channel is strictly 4-connected
                    if (px != lastPx && pz != lastPz && !rillPoints.isEmpty()) {
                        int bridgeY = Math.min(curWaterY, nextWaterY);
                        int bx = terrain.sample(px, lastPz).height() <= terrain.sample(lastPx, pz).height() ? px : lastPx;
                        int bz = bx == px ? lastPz : pz;
                        rillPoints.add(new int[]{bx, bz, bridgeY});
                    }
                    rillPoints.add(new int[]{px, pz, nextWaterY});
                    lastPx = px;
                    lastPz = pz;
                }
                curWaterY = nextWaterY;

                // If the stream reached a gentle flat depression for several blocks, form a natural pond here
                if (flatSteps >= 5 && pc.slope() < 0.22 && step >= 6) {
                    break;
                }

                // Compute smooth downhill gradient (r=3) blended with momentum for organic curving path
                double gxSlope = terrain.sample(px - 3, pz).height() - terrain.sample(px + 3, pz).height();
                double gzSlope = terrain.sample(px, pz - 3).height() - terrain.sample(px, pz + 3).height();
                double glen = Math.hypot(gxSlope, gzSlope);
                if (glen > 0.35) {
                    double nx = gxSlope / glen;
                    double nz = gzSlope / glen;
                    double bx = dirX * 0.44 + nx * 0.56;
                    double bz = dirZ * 0.44 + nz * 0.56;
                    double blen = Math.hypot(bx, bz);
                    if (blen > 1e-4) {
                        dirX = bx / blen;
                        dirZ = bz / blen;
                    }
                }
                // Gentle natural meander wobble so straight slopes still curve slightly
                double wobble = simplex(bits + 131, curX, curZ, 13.0) * 0.16;
                double wx = dirX - dirZ * wobble;
                double wz = dirZ + dirX * wobble;
                double wlen = Math.hypot(wx, wz);
                dirX = wx / wlen;
                dirZ = wz / wlen;

                curX += dirX * 1.05;
                curZ += dirZ * 1.05;
            }
        }

        // 3. Optional terminal pond (when rill did not flow into an existing lake/river and ended on gentle terrain)
        int pondX = 0, pondZ = 0, pondWaterY = NO_VALUE;
        double pondRadius = 0.0;
        if (!flowsIntoWater) {
            int endX = rillPoints.isEmpty() ? bestX : rillPoints.get(rillPoints.size() - 1)[0];
            int endZ = rillPoints.isEmpty() ? bestZ : rillPoints.get(rillPoints.size() - 1)[1];
            int endWaterY = rillPoints.isEmpty() ? sourceWaterY : rillPoints.get(rillPoints.size() - 1)[2];
            TerrainEngine.Column endCol = terrain.sample(endX, endZ);
            boolean pondEligible = ((rillPoints.size() >= 5 && endCol.slope() <= 0.25 && unit(mix(bits + 151L)) < 0.62)
                || (rillPoints.isEmpty() && endCol.slope() <= 0.15 && unit(mix(bits + 149L)) < 0.34));
            if (pondEligible && endWaterY > sea + 2 && !isCaveThreat(endX, endZ, endCol.height())) {
                double candidateR = clamp(lerp(2.4, 5.4, unit(mix(bits + 157))) * Math.sqrt(scaleClamp), 2.2, 6.4);
                int candX = endX;
                int candZ = endZ;
                if (rillPoints.isEmpty()) {
                    // Pond directly at the spring head -> make it cleanly wider than the head basin
                    candidateR = clamp(Math.max(candidateR, headR + 0.9), 2.4, 6.4);
                } else {
                    // Offset pond forward along the outflow direction so the rill feeds into its rim
                    // instead of the pond swallowing higher upstream rill steps.
                    candX = endX + (int) Math.round(dirX * (candidateR * 0.65));
                    candZ = endZ + (int) Math.round(dirZ * (candidateR * 0.65));
                }
                boolean separatedFromHead = rillPoints.isEmpty()
                    || Math.hypot(candX - bestX, candZ - bestZ) >= headR + candidateR + 2.0;
                TerrainEngine.Column candCol = terrain.sample(candX, candZ);
                // Verify natural basin enclosure around the pond so we never build a tall artificial dam
                int minPondEdge = Math.min(endCol.height(), candCol.height());
                boolean safePond = separatedFromHead && candCol.waterLevel() <= candCol.height()
                    && candCol.slope() <= 0.28 && !isCaveThreat(candX, candZ, candCol.height());
                for (int k = 0; k < 8 && safePond; k++) {
                    double ang = k * (Math.PI / 4.0);
                    int rx = candX + (int) Math.round(Math.cos(ang) * (candidateR + 1.5));
                    int rz = candZ + (int) Math.round(Math.sin(ang) * (candidateR + 1.5));
                    TerrainEngine.Column rc = terrain.sample(rx, rz);
                    if (rc.river() || rc.lake() || rc.waterLevel() > rc.height()) {
                        safePond = false;
                        break;
                    }
                    if (rc.height() < minPondEdge) minPondEdge = rc.height();
                }
                int candidateWaterY = Math.min(endWaterY, minPondEdge);
                if (safePond && candidateWaterY >= endWaterY - 1 && candidateWaterY > sea + 1
                    && Math.abs(candX - bestX) + candidateR < SPRING_REACH - 4
                    && Math.abs(candZ - bestZ) + candidateR < SPRING_REACH - 4) {
                    pondX = candX;
                    pondZ = candZ;
                    pondWaterY = candidateWaterY;
                    pondRadius = candidateR;
                    if (rillPoints.isEmpty()) {
                        // Mirror-flat spring-fed tarn: head basin shares pondWaterY
                        sourceWaterY = pondWaterY;
                    } else if (rillPoints.get(rillPoints.size() - 1)[2] > pondWaterY + 1) {
                        rillPoints.get(rillPoints.size() - 1)[2] = pondWaterY + 1;
                    }
                }
            }
        }

        // 4. Compute tight bounding box covering head + rill + pond + 3-block shore margin
        int padBox = 4;
        int bMinX = bestX - (int) Math.ceil(headR) - padBox;
        int bMaxX = bestX + (int) Math.ceil(headR) + padBox;
        int bMinZ = bestZ - (int) Math.ceil(headR) - padBox;
        int bMaxZ = bestZ + (int) Math.ceil(headR) + padBox;
        for (int[] pt : rillPoints) {
            if (pt[0] - padBox < bMinX) bMinX = pt[0] - padBox;
            if (pt[0] + padBox > bMaxX) bMaxX = pt[0] + padBox;
            if (pt[1] - padBox < bMinZ) bMinZ = pt[1] - padBox;
            if (pt[1] + padBox > bMaxZ) bMaxZ = pt[1] + padBox;
        }
        if (pondRadius > 0.0) {
            int pr = (int) Math.ceil(pondRadius) + padBox;
            bMinX = Math.min(bMinX, pondX - pr);
            bMaxX = Math.max(bMaxX, pondX + pr);
            bMinZ = Math.min(bMinZ, pondZ - pr);
            bMaxZ = Math.max(bMaxZ, pondZ + pr);
        }
        int w = bMaxX - bMinX + 1;
        int h = bMaxZ - bMinZ + 1;
        if (w <= 2 || h <= 2 || w > SPRING_REACH * 2 + 12 || h > SPRING_REACH * 2 + 12) return null;

        int area = w * h;
        short[] natH = new short[area];
        byte[] existW = new byte[area]; // 0=unfetched, 1=dry, 2=existing water
        short[] waterY = new short[area];
        short[] surfY = new short[area];
        byte[] kind = new byte[area];
        byte[] accent = new byte[area];
        Arrays.fill(natH, NO_VALUE);
        Arrays.fill(waterY, NO_VALUE);
        Arrays.fill(surfY, NO_VALUE);

        // 5. Rasterize organic spring head (2-7 blocks wide, elongated slightly along contour, never square)
        double phase1 = unit(mix(bits + 211)) * Math.PI * 2.0;
        double phase2 = unit(mix(bits + 213)) * Math.PI * 2.0;
        double perpX = -bestDownZ;
        double perpZ = bestDownX;
        int headReach = (int) Math.ceil(headR * 1.95) + 1;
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
                if (norm > 1.55) continue;
                int idx = lz * w + lx;
                ensureNat(wx, wz, idx, natH, existW);
                if (norm <= 1.0 && existW[idx] != 2) {
                    int depth = norm < 0.56 && headR >= 1.8 ? 2 : 1;
                    waterY[idx] = (short) sourceWaterY;
                    surfY[idx] = (short) (sourceWaterY - depth);
                    kind[idx] = SPRING_HEAD_WATER;
                } else if (norm <= 1.55 && along < -0.25 && natH[idx] >= sourceWaterY) {
                    // Rocky mossy spring head niche on the uphill side
                    kind[idx] = SPRING_ROCKY_NICHE;
                    surfY[idx] = natH[idx];
                }
            }
        }

        // 6. Rasterize outflow rill (1-2 blocks wide, strictly 4-connected)
        for (int i = 0; i < rillPoints.size(); i++) {
            int[] pt = rillPoints.get(i);
            int px = pt[0], pz = pt[1], wy = pt[2];
            int lx = px - bMinX, lz = pz - bMinZ;
            if (lx <= 0 || lx >= w - 1 || lz <= 0 || lz >= h - 1) continue;
            int idx = lz * w + lx;
            ensureNat(px, pz, idx, natH, existW);
            if (existW[idx] != 2 && kind[idx] != SPRING_HEAD_WATER) {
                waterY[idx] = (short) wy;
                surfY[idx] = (short) (wy - 1);
                kind[idx] = SPRING_RILL_WATER;
            }
            // Gently widen to 2 blocks on select slower sections for natural width variation
            double widenNoise = simplex(bits + 241, px, pz, 9.0);
            if (widenNoise > 0.32 && scaleClamp >= 0.85 && i > 1 && i + 1 < rillPoints.size()) {
                int[] prev = rillPoints.get(i - 1);
                int sdx = -(pz - prev[1]);
                int sdz = px - prev[0];
                if (Math.abs(sdx) + Math.abs(sdz) == 1) {
                    int nlx = lx + sdx, nlz = lz + sdz;
                    if (nlx > 0 && nlx < w - 1 && nlz > 0 && nlz < h - 1) {
                        int nIdx = nlz * w + nlx;
                        ensureNat(bMinX + nlx, bMinZ + nlz, nIdx, natH, existW);
                        if (existW[nIdx] != 2 && kind[nIdx] == SPRING_NONE && natH[nIdx] >= wy - 1) {
                            waterY[nIdx] = (short) wy;
                            surfY[nIdx] = (short) (wy - 1);
                            kind[nIdx] = SPRING_RILL_WATER;
                        }
                    }
                }
            }
        }

        // 7. Rasterize terminal pond (organic 2-harmonic shape, 1-3 blocks deep)
        if (pondRadius > 0.0) {
            double pPhase1 = unit(mix(bits + 261)) * Math.PI * 2.0;
            double pPhase2 = unit(mix(bits + 263)) * Math.PI * 2.0;
            double pAng = unit(mix(bits + 269)) * Math.PI;
            double pc = Math.cos(pAng), ps = Math.sin(pAng);
            int pReach = (int) Math.ceil(pondRadius * 1.45) + 1;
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
                    if (norm > 1.0) continue;
                    int idx = lz * w + lx;
                    ensureNat(wx, wz, idx, natH, existW);
                    if (existW[idx] != 2) {
                        // Never create an abrupt cliff by colliding with a higher upstream rill/head cell
                        if (waterY[idx] != NO_VALUE && Math.abs(waterY[idx] - pondWaterY) > 1) continue;
                        int depth = norm < 0.42 && pondRadius >= 3.6 ? 3 : (norm < 0.72 ? 2 : 1);
                        waterY[idx] = (short) pondWaterY;
                        surfY[idx] = (short) (pondWaterY - depth);
                        kind[idx] = SPRING_POND_WATER;
                    }
                }
            }
        }

        // 8. Watertight terrain-conformity & smooth-cascade relaxation:
        //    (a) Never leave water perched > 2 blocks above an adjacent dry drop-off (no dams, zero leaks!)
        //    (b) Never leave two adjacent water blocks differing by > 1 block (silky 1-block cascade steps!)
        for (int pass = 0; pass < 8; pass++) {
            boolean changed = false;
            for (int lz = 1; lz < h - 1; lz++) {
                int wz = bMinZ + lz;
                for (int lx = 1; lx < w - 1; lx++) {
                    int idx = lz * w + lx;
                    short wy = waterY[idx];
                    if (wy == NO_VALUE) continue;
                    boolean prune = false;
                    for (int[] d : DIR4) {
                        int nlx = lx + d[0], nlz = lz + d[1];
                        int nIdx = nlz * w + nlx;
                        short nwy = waterY[nIdx];
                        if (nwy != NO_VALUE) {
                            int diff = wy - nwy;
                            if (diff > 1) {
                                // Smoothly step down a rill cell if possible; otherwise prune the abrupt contact
                                if (kind[idx] == SPRING_RILL_WATER) {
                                    waterY[idx] = (short) (nwy + 1);
                                    surfY[idx] = (short) Math.min(surfY[idx], nwy);
                                    wy = waterY[idx];
                                    changed = true;
                                } else {
                                    prune = true;
                                    break;
                                }
                            } else if (diff < -1) {
                                if (kind[idx] == SPRING_RILL_WATER) {
                                    prune = true;
                                    break;
                                }
                            }
                            continue;
                        }
                        ensureNat(bMinX + nlx, bMinZ + nlz, nIdx, natH, existW);
                        if (existW[nIdx] == 2) continue;
                        if (wy - natH[nIdx] > 2) {
                            prune = true;
                            break;
                        }
                    }
                    if (prune) {
                        waterY[idx] = NO_VALUE;
                        surfY[idx] = NO_VALUE;
                        kind[idx] = SPRING_NONE;
                        changed = true;
                    }
                }
            }
            if (!changed) break;
        }

        // Verify at least 3 water blocks survive (never emit a 1-block stray puddle!)
        int waterCells = 0;
        int pondCells = 0;
        for (int i = 0; i < area; i++) {
            if (waterY[i] != NO_VALUE) {
                waterCells++;
                if (kind[i] == SPRING_POND_WATER) pondCells++;
            }
        }
        if (waterCells < 3) return null;
        if (pondCells < 6) {
            pondRadius = 0.0;
            pondWaterY = NO_VALUE;
        }

        // 9. Build sealed watertight banks (all 4-neighbors of every water block guaranteed >= waterY)
        //    and soft 1-2 block moist margin around banks.
        for (int lz = 1; lz < h - 1; lz++) {
            for (int lx = 1; lx < w - 1; lx++) {
                int idx = lz * w + lx;
                short wy = waterY[idx];
                if (wy == NO_VALUE) continue;
                for (int[] d : DIR4) {
                    int nlx = lx + d[0], nlz = lz + d[1];
                    int nIdx = nlz * w + nlx;
                    if (waterY[nIdx] != NO_VALUE) continue;
                    ensureNat(bMinX + nlx, bMinZ + nlz, nIdx, natH, existW);
                    if (existW[nIdx] == 2) continue;
                    int required = Math.max(natH[nIdx], wy);
                    if (surfY[nIdx] == NO_VALUE || required > surfY[nIdx]) {
                        surfY[nIdx] = (short) required;
                    }
                    if (kind[nIdx] == SPRING_NONE || kind[nIdx] == SPRING_MOIST_MARGIN) {
                        kind[nIdx] = SPRING_WET_BANK;
                    }
                }
                for (int[] d : DIR8) {
                    if (d[0] == 0 || d[1] == 0) continue; // diagonals
                    int nlx = lx + d[0], nlz = lz + d[1];
                    int nIdx = nlz * w + nlx;
                    if (waterY[nIdx] != NO_VALUE) continue;
                    ensureNat(bMinX + nlx, bMinZ + nlz, nIdx, natH, existW);
                    if (existW[nIdx] == 2) continue;
                    if (kind[nIdx] == SPRING_NONE) {
                        kind[nIdx] = SPRING_MOIST_MARGIN;
                        if (natH[nIdx] < wy - 1) {
                            surfY[nIdx] = (short) (wy - 1);
                        }
                    }
                }
            }
        }
        // Second soft collar around WET_BANK for natural moisture fade & tapered embankment
        for (int lz = 1; lz < h - 1; lz++) {
            for (int lx = 1; lx < w - 1; lx++) {
                int idx = lz * w + lx;
                if (kind[idx] != SPRING_WET_BANK && kind[idx] != SPRING_ROCKY_NICHE) continue;
                ensureNat(bMinX + lx, bMinZ + lz, idx, natH, existW);
                int bankH = surfY[idx] != NO_VALUE ? surfY[idx] : natH[idx];
                for (int[] d : DIR4) {
                    int nlx = lx + d[0], nlz = lz + d[1];
                    if (nlx < 0 || nlx >= w || nlz < 0 || nlz >= h) continue;
                    int nIdx = nlz * w + nlx;
                    if (kind[nIdx] != SPRING_NONE) continue;
                    ensureNat(bMinX + nlx, bMinZ + nlz, nIdx, natH, existW);
                    if (existW[nIdx] != 2) {
                        kind[nIdx] = SPRING_MOIST_MARGIN;
                        if (bankH - natH[nIdx] >= 2) {
                            surfY[nIdx] = (short) (bankH - 1);
                        }
                    }
                }
            }
        }

        // 10. Choose a shore willow site if this spring formed a larger pond (radius >= 3.8)
        boolean hasWillow = false;
        int willowX = 0, willowY = 0, willowZ = 0;
        long willowSalt = mix(bits + 389L);
        if (pondRadius >= 3.8 && terrain.settings().landscape().willowDensity() > 0.0
            && isWillowPondBiome(bestCol.biome())
            && bestCol.temperature() > -0.45 && bestCol.humidity() > -0.35
            && unit(mix(bits + 397L)) < 0.72) {
            double bestWScore = Double.NEGATIVE_INFINITY;
            for (int k = 0; k < 12; k++) {
                double ang = (k / 12.0) * Math.PI * 2.0 + unit(mix(bits + 401 + k)) * 0.25;
                double dist = pondRadius + 1.9 + unit(mix(bits + 421 + k)) * 1.1;
                int wx = pondX + (int) Math.round(Math.cos(ang) * dist);
                int wz = pondZ + (int) Math.round(Math.sin(ang) * dist);
                int lx = wx - bMinX, lz = wz - bMinZ;
                if (lx < 1 || lx >= w - 1 || lz < 1 || lz >= h - 1) continue;
                int idx = lz * w + lx;
                if (waterY[idx] != NO_VALUE) continue;
                ensureNat(wx, wz, idx, natH, existW);
                if (existW[idx] == 2) continue;
                TerrainEngine.Column wc = terrain.sample(wx, wz);
                if (wc.slope() > 0.30 || wc.waterLevel() > wc.height()) continue;
                int wy = surfY[idx] != NO_VALUE ? surfY[idx] : wc.height();
                if (wy < pondWaterY || wy > pondWaterY + 2) continue;
                if (isCaveThreat(wx, wz, wy)) continue;
                // Prefer dry bank adjacent to water/wet bank
                boolean nearWater = false;
                for (int[] d : DIR8) {
                    int nIdx = (lz + d[1]) * w + (lx + d[0]);
                    if (waterY[nIdx] != NO_VALUE || kind[nIdx] == SPRING_WET_BANK) {
                        nearWater = true;
                        break;
                    }
                }
                if (!nearWater) continue;
                double score = -wc.slope() * 3.0 - Math.abs(wy - pondWaterY) * 0.8 + unit(mix(bits + 449 + k)) * 0.5;
                if (score > bestWScore) {
                    bestWScore = score;
                    hasWillow = true;
                    willowX = wx;
                    willowY = wy + 1;
                    willowZ = wz;
                }
            }
        }

        // 11. Spaced mossy boulders & mossy pebbles (at spring head + lightly broken up along the rill/pond shore)
        //     Keep them genuinely sparse so they feel natural and never clutter the player's view.
        placeSpringAccents(bits, bMinX, bMinZ, w, h, bestX, bestZ, bestDownX, bestDownZ, headR,
            rillPoints, pondX, pondZ, pondRadius, hasWillow, willowX, willowZ,
            natH, waterY, surfY, kind, accent);

        return new SpringSite(
            gx, gz, bits, bMinX, bMinZ, bMaxX, bMaxZ, w, h,
            bestX, bestZ, sourceWaterY, headR, rillPoints.size(), flowsIntoWater,
            pondX, pondZ, pondWaterY, pondRadius,
            hasWillow, willowX, willowY, willowZ, willowSalt, bestCol.biome(),
            waterY, surfY, kind, accent
        );
    }

    private static void placeSpringAccents(long bits, int bMinX, int bMinZ, int w, int h,
                                           int headX, int headZ, double downX, double downZ, double headR,
                                           List<int[]> rillPoints, int pondX, int pondZ, double pondRadius,
                                           boolean hasWillow, int willowX, int willowZ,
                                           short[] natH, short[] waterY, short[] surfY, byte[] kind, byte[] accent) {
        List<int[]> placedBoulders = new ArrayList<>(8);

        // A. 1 mossy boulder right at the spring head (uphill rocky lip) + 1-2 pebble clusters
        int headBoulders = 0;
        int headPebbles = 0;
        for (int k = 0; k < 10 && (headBoulders < 1 || headPebbles < 2); k++) {
            double ang = Math.atan2(-downZ, -downX) + ((k & 1) == 0 ? 1 : -1) * (0.25 + (k / 2) * 0.45);
            int rx = headX + (int) Math.round(Math.cos(ang) * (headR + 1.2));
            int rz = headZ + (int) Math.round(Math.sin(ang) * (headR + 1.2));
            int lx = rx - bMinX, lz = rz - bMinZ;
            if (lx < 1 || lx >= w - 1 || lz < 1 || lz >= h - 1) continue;
            int idx = lz * w + lx;
            if (waterY[idx] != NO_VALUE || accent[idx] != ACCENT_NONE) continue;
            if (kind[idx] != SPRING_ROCKY_NICHE && kind[idx] != SPRING_WET_BANK) continue;
            if (hasWillow && Math.abs(rx - willowX) <= 3 && Math.abs(rz - willowZ) <= 3) continue;

            long hb = mix(bits + 501L + k * 19L);
            if (headBoulders < 1 && farFromAll(placedBoulders, rx, rz, 3)) {
                accent[idx] = unit(hb) < 0.48 ? ACCENT_MOSSY_BOULDER_TALL : ACCENT_MOSSY_BOULDER_SMALL;
                placedBoulders.add(new int[]{rx, rz});
                headBoulders++;
            } else if (headPebbles < 2 && farFromAll(placedBoulders, rx, rz, 2)) {
                accent[idx] = ACCENT_MOSSY_PEBBLES;
                headPebbles++;
            }
        }

        // B. Spaced accents along the outflow rill: intermittent rhythm (every 8..13 blocks, alternating sides)
        int nextAt = 6 + (int) (unit(mix(bits + 557L)) * 5.0);
        int sideSign = (bits & 1L) == 0L ? 1 : -1;
        for (int i = 2; i + 2 < rillPoints.size(); i++) {
            if (i < nextAt) continue;
            nextAt = i + 8 + (int) (unit(mix(bits + 563L + i * 13L)) * 6.0);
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
            // Step 1 or 2 blocks onto the bank
            int offset = 1 + (int) ((mix(bits + 577L + i) >>> 3) & 1L);
            int ax = pt[0] + Integer.signum(sx) * offset;
            int az = pt[1] + Integer.signum(sz) * offset;
            int lx = ax - bMinX, lz = az - bMinZ;
            if (lx < 1 || lx >= w - 1 || lz < 1 || lz >= h - 1) continue;
            int idx = lz * w + lx;
            if (waterY[idx] != NO_VALUE || accent[idx] != ACCENT_NONE) continue;
            if (kind[idx] != SPRING_WET_BANK && kind[idx] != SPRING_MOIST_MARGIN) continue;
            if (hasWillow && Math.abs(ax - willowX) <= 3 && Math.abs(az - willowZ) <= 3) continue;

            double roll = unit(mix(bits + 593L + i * 29L));
            if (roll < 0.28 && farFromAll(placedBoulders, ax, az, 7)) {
                accent[idx] = ACCENT_MOSSY_BOULDER_SMALL;
                placedBoulders.add(new int[]{ax, az});
            } else if (roll < 0.64) {
                accent[idx] = ACCENT_MOSSY_PEBBLES;
            }
        }

        // C. Terminal pond: 1-2 quiet shore boulders/pebbles + small reed cluster + occasional lily pads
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
                    if (accent[idx] != ACCENT_NONE) continue;
                    double dist = Math.hypot(wx - pondX, wz - pondZ);
                    if (dist > pondRadius + 2.8) continue;

                    long pb = hash(bits ^ 0x29c5a1L, wx, wz);
                    double r = unit(pb);
                    if (kind[idx] == SPRING_POND_WATER) {
                        int depth = waterY[idx] - surfY[idx];
                        if (depth == 1 && pondReeds < maxReeds && r < 0.14) {
                            accent[idx] = ACCENT_REED;
                            pondReeds++;
                        } else if (depth >= 1 && pondLilies < maxLilies && dist < pondRadius * 0.78 && r > 0.90) {
                            accent[idx] = ACCENT_LILY_PAD;
                            pondLilies++;
                        } else if (depth == 1 && r > 0.42 && r < 0.50) {
                            accent[idx] = ACCENT_RIVER_PEBBLES_WET;
                        }
                    } else if (kind[idx] == SPRING_WET_BANK || kind[idx] == SPRING_MOIST_MARGIN) {
                        if (hasWillow && Math.abs(wx - willowX) <= 3 && Math.abs(wz - willowZ) <= 3) continue;
                        if (pondBoulders < 1 && r < 0.055 && farFromAll(placedBoulders, wx, wz, 6)) {
                            accent[idx] = pondRadius >= 4.2 ? ACCENT_MOSSY_BOULDER_TALL : ACCENT_MOSSY_BOULDER_SMALL;
                            placedBoulders.add(new int[]{wx, wz});
                            pondBoulders++;
                        } else if (pondPebbles < 2 && r >= 0.055 && r < 0.115 && farFromAll(placedBoulders, wx, wz, 3)) {
                            accent[idx] = ACCENT_MOSSY_PEBBLES;
                            pondPebbles++;
                        }
                    }
                }
            }
        }

        // D. Rare submerged river pebbles inside the spring head / rill (very subtle)
        for (int i = 0; i < w * h; i++) {
            if (accent[i] != ACCENT_NONE) continue;
            if ((kind[i] == SPRING_HEAD_WATER || kind[i] == SPRING_RILL_WATER)
                && waterY[i] - surfY[i] == 1) {
                int wx = bMinX + (i % w);
                int wz = bMinZ + (i / w);
                if (unit(hash(bits ^ 0x61a2dL, wx, wz)) < 0.09) {
                    accent[i] = ACCENT_RIVER_PEBBLES_WET;
                }
            }
        }
    }

    private static boolean farFromAll(List<int[]> pts, int x, int z, int minDist) {
        int min2 = minDist * minDist;
        for (int i = 0; i < pts.size(); i++) {
            int dx = pts.get(i)[0] - x;
            int dz = pts.get(i)[1] - z;
            if (dx * dx + dz * dz < min2) return false;
        }
        return true;
    }

    // =========================================================================
    // 2. EROSION GULLIES (1-4 wide, 1-3 deep, slope-guided, branching & merging)
    // =========================================================================

    private record PathNode(double x, double z, double t, double halfWidth, double maxDepth, boolean mergesAtEnd) {}

    private GullySite computeGullySite(int gx, int gz) {
        long bits = hash(seed ^ 0x7c3e91a58b214f67L, gx, gz);
        double activeChance = clamp(0.32 * gulliesFreq, 0.0, 0.90);
        if (unit(bits) >= activeChance) return null;

        int sea = terrain.bounds().seaLevel();
        int pad = 26;
        int span = GULLY_CELL - pad * 2;

        int bestX = 0, bestZ = 0;
        double bestScore = Double.NEGATIVE_INFINITY;
        for (int i = 0; i < 4; i++) {
            long pb = mix(bits + 23L * (i + 1));
            int px = gx * GULLY_CELL + pad + (int) (unit(pb) * span);
            int pz = gz * GULLY_CELL + pad + (int) (unit(mix(pb + 5)) * span);
            TerrainEngine.Column col = terrain.sample(px, pz);
            if (!isGullyCandidateColumn(col, px, pz, sea)) continue;

            // Prefer classic erosional hillside slopes (0.16..0.52) with real downhill drop
            double score = 1.0 - Math.abs(col.slope() - 0.30) * 2.2
                + (col.humidity() > -0.25 ? 0.35 : 0.15)
                + terrain.mountainIncisionAt(px, pz) * 0.55;
            if (score > bestScore) {
                bestScore = score;
                bestX = px;
                bestZ = pz;
            }
        }
        if (bestScore == Double.NEGATIVE_INFINITY) return null;

        double scaleClamp = clamp(gulliesScale, 0.45, 2.0);
        double baseHalfW = clamp(lerp(0.75, 1.85, unit(mix(bits + 107))) * Math.sqrt(scaleClamp), 0.55, 2.35);
        double baseDepth = clamp(lerp(1.25, 2.75, unit(mix(bits + 113))) * Math.pow(scaleClamp, 0.45), 1.0, 3.25);
        int maxSteps = (int) Math.round(clamp(lerp(16, 36, unit(mix(bits + 127))) * scaleClamp, 10, 44));

        // Trace main gully stem strictly downhill along real terrain gradient
        List<double[]> mainRaw = traceDownhillPath(bestX, bestZ, maxSteps, 1.45, bits + 131L,
            GULLY_REACH - 8, 0.06, 0.78, sea + 4, false);
        if (mainRaw.size() < 9) return null;
        double startH = terrain.sample((int) Math.round(mainRaw.get(0)[0]), (int) Math.round(mainRaw.get(0)[1])).height();
        double endH = terrain.sample((int) Math.round(mainRaw.get(mainRaw.size() - 1)[0]),
            (int) Math.round(mainRaw.get(mainRaw.size() - 1)[1])).height();
        if (startH - endH < 3.0) return null;

        List<List<PathNode>> branches = new ArrayList<>(3);
        branches.add(decorateBranch(mainRaw, baseHalfW, baseDepth, bits + 149L, false));

        // 1-2 branching tributaries that merge cleanly into the main gully stem (~70% chance)
        int wantedBranches = unit(mix(bits + 163L)) < 0.70 ? (unit(mix(bits + 167L)) < 0.42 ? 2 : 1) : 0;
        for (int b = 0; b < wantedBranches; b++) {
            double frac = lerp(0.32, 0.68, unit(mix(bits + 173L + b * 31L)));
            int joinIdx = Math.clamp((int) Math.round(frac * (mainRaw.size() - 1)), 3, mainRaw.size() - 4);
            double[] joinPt = mainRaw.get(joinIdx);
            double[] prevPt = mainRaw.get(joinIdx - 1);
            double upX = prevPt[0] - joinPt[0];
            double upZ = prevPt[1] - joinPt[1];
            double upLen = Math.hypot(upX, upZ);
            if (upLen < 1e-4) continue;
            upX /= upLen;
            upZ /= upLen;

            // Fork uphill at +/- 34..50 deg from the main stem, then follow uphill gradient
            double side = (b == 0 ? ((bits & 1L) == 0L ? 1.0 : -1.0) : ((bits & 1L) == 0L ? -1.0 : 1.0));
            double angle = side * lerp(0.58, 0.88, unit(mix(bits + 181L + b * 29L)));
            double cos = Math.cos(angle), sin = Math.sin(angle);
            double fDirX = upX * cos - upZ * sin;
            double fDirZ = upX * sin + upZ * cos;

            int tribSteps = (int) Math.round(clamp(lerp(8, 18, unit(mix(bits + 191L + b * 17L))) * scaleClamp, 6, 22));
            List<double[]> tribUp = traceUphillTributary(joinPt[0], joinPt[1], fDirX, fDirZ, tribSteps, 1.4,
                bestX, bestZ, GULLY_REACH - 8, bits + 211L + b * 43L, sea + 5);
            if (tribUp.size() >= 6) {
                // Reverse so t=0 is the tapering headwater and t=1 is the clean confluence with the main stem
                List<double[]> tribDown = new ArrayList<>(tribUp.size());
                for (int k = tribUp.size() - 1; k >= 0; k--) {
                    tribDown.add(tribUp.get(k));
                }
                double subW = baseHalfW * lerp(0.58, 0.78, unit(mix(bits + 223L + b * 19L)));
                double subD = baseDepth * lerp(0.62, 0.82, unit(mix(bits + 227L + b * 19L)));
                branches.add(decorateBranch(tribDown, subW, subD, bits + 239L + b * 37L, true));
            }
        }

        // Compute tight bounding box across all branches
        int bMinX = Integer.MAX_VALUE, bMaxX = Integer.MIN_VALUE;
        int bMinZ = Integer.MAX_VALUE, bMaxZ = Integer.MIN_VALUE;
        int margin = (int) Math.ceil(baseHalfW) + 3;
        for (List<PathNode> branch : branches) {
            for (PathNode n : branch) {
                int nx = (int) Math.round(n.x);
                int nz = (int) Math.round(n.z);
                if (nx - margin < bMinX) bMinX = nx - margin;
                if (nx + margin > bMaxX) bMaxX = nx + margin;
                if (nz - margin < bMinZ) bMinZ = nz - margin;
                if (nz + margin > bMaxZ) bMaxZ = nz + margin;
            }
        }
        int w = bMaxX - bMinX + 1;
        int h = bMaxZ - bMinZ + 1;
        if (w <= 2 || h <= 2 || w > GULLY_REACH * 2 + 12 || h > GULLY_REACH * 2 + 12) return null;

        byte[] cutBlocks = new byte[w * h];
        byte[] kind = new byte[w * h];

        for (int lz = 0; lz < h; lz++) {
            int wz = bMinZ + lz;
            int row = lz * w;
            for (int lx = 0; lx < w; lx++) {
                int wx = bMinX + lx;
                double bestCut = 0.0;
                double bestRim = 0.0;
                for (int b = 0; b < branches.size(); b++) {
                    List<PathNode> br = branches.get(b);
                    double[] hit = projectOntoPolyline(br, wx, wz);
                    if (hit == null) continue;
                    double dist = hit[0];
                    double hw = hit[1];
                    double depth = hit[2];
                    // Irregular organic edges so gullies never look straight or ruler-cut
                    double edgeJitter = simplex(bits + 307L, wx, wz, 3.8) * 0.42
                        + simplex(bits + 311L, wx, wz, 9.5) * 0.22;
                    double effDist = Math.max(0.0, dist + edgeJitter);
                    double outerW = hw + 0.95;
                    if (effDist >= outerW) continue;

                    if (effDist < hw) {
                        double u = effDist / Math.max(0.25, hw);
                        // Smooth parabolic-V erosion cross-section
                        double profile = Math.pow(1.0 - u * u, 1.15);
                        double cut = depth * profile;
                        if (cut > bestCut) bestCut = cut;
                    } else {
                        double rim = 1.0 - (effDist - hw) / 0.95;
                        if (rim > bestRim) bestRim = rim;
                    }
                }
                if (bestCut <= 0.05 && bestRim <= 0.15) continue;

                TerrainEngine.Column col = terrain.sample(wx, wz);
                if (col.waterLevel() > col.height() || col.river() || col.lake()
                    || col.riverInfluence() > 0.55 || col.lakeInfluence() > 0.35
                    || col.height() <= sea + 2) {
                    continue;
                }
                // Fade out smoothly near rivers/lakes
                double waterFade = (1.0 - smoother(0.25, 0.55, col.riverInfluence()))
                    * (1.0 - smoother(0.15, 0.35, col.lakeInfluence()));
                double effCut = bestCut * waterFade;
                int intCut = (int) Math.round(effCut);
                if (intCut > 3) intCut = 3;
                if (intCut >= 1) {
                    cutBlocks[row + lx] = (byte) intCut;
                    kind[row + lx] = effCut >= 1.45 ? GULLY_CORE : GULLY_BANK;
                } else if (bestRim * waterFade > 0.35) {
                    kind[row + lx] = GULLY_RIM;
                }
            }
        }

        // Confirm at least 10 carved blocks exist so tiny noise specks are discarded
        int carved = 0;
        for (byte c : cutBlocks) {
            if (c > 0) carved++;
        }
        if (carved < 10) return null;

        return new GullySite(gx, gz, bits, bMinX, bMinZ, bMaxX, bMaxZ, w, h,
            branches.size(), mainRaw.size(), cutBlocks, kind);
    }

    private List<PathNode> decorateBranch(List<double[]> raw, double baseHalfW, double baseDepth,
                                          long salt, boolean mergesAtEnd) {
        int n = raw.size();
        List<PathNode> out = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            double t = (double) i / Math.max(1, n - 1);
            // Smooth start & finish tapering (tributary keeps full profile at t=1 so confluence is seamless)
            double startFade = smoother(0.0, 0.24, t);
            double endFade = mergesAtEnd ? 1.0 : (1.0 - smoother(0.74, 1.0, t));
            double env = startFade * endFade;
            double x = raw.get(i)[0];
            double z = raw.get(i)[1];
            double var = 0.78 + 0.42 * (0.5 + 0.5 * simplex(salt + 17, x, z, 11.0));
            double hw = Math.max(0.45, baseHalfW * var * (0.45 + 0.55 * env));
            double depth = baseDepth * var * env;
            out.add(new PathNode(x, z, t, hw, depth, mergesAtEnd));
        }
        return out;
    }

    // =========================================================================
    // 3. DRY STREAMS / EPHEMERAL WASHES (2-6 wide, depression-following, rare puddles)
    // =========================================================================

    private DryStreamSite computeDryStreamSite(int gx, int gz) {
        long bits = hash(seed ^ 0x3b8e4c19a762d415L, gx, gz);
        // Fast upper-bound rejection BEFORE any terrain.sample() calls (saves ~58% of empty cell work!)
        double maxChance = clamp(0.42 * dryStreamsFreq, 0.0, 0.92);
        if (unit(bits) >= maxChance) return null;
        int sea = terrain.bounds().seaLevel();
        int pad = 34;
        int span = DRY_CELL - pad * 2;

        // First pick best depression candidate to evaluate climate-weighted spawn chance
        int bestX = 0, bestZ = 0;
        double bestScore = Double.NEGATIVE_INFINITY;
        TerrainEngine.Column bestCol = null;
        boolean bestArid = false;

        for (int i = 0; i < 6; i++) {
            long pb = mix(bits + 31L * (i + 1));
            int px = gx * DRY_CELL + pad + (int) (unit(pb) * span);
            int pz = gz * DRY_CELL + pad + (int) (unit(mix(pb + 7)) * span);
            TerrainEngine.Column col = terrain.sample(px, pz);
            if (!isDryStreamCandidateColumn(col, px, pz, sea)) continue;

            boolean arid = isAridDryStream(col);
            int h = col.height();
            // Measure valley concavity on a 12-block ring
            int sum12 = 0;
            boolean wetRing = false;
            for (int k = 0; k < 8; k++) {
                double ang = k * (Math.PI / 4.0);
                TerrainEngine.Column rc = terrain.sample(
                    px + (int) Math.round(Math.cos(ang) * 12.0),
                    pz + (int) Math.round(Math.sin(ang) * 12.0));
                if (rc.river() || rc.lake() || rc.waterLevel() > rc.height()) {
                    wetRing = true;
                    break;
                }
                sum12 += rc.height();
            }
            if (wetRing) continue;

            double concavity = (sum12 / 8.0) - h;
            if (!arid && concavity < 0.25) continue;
            if (arid && concavity < -0.25) continue;

            double score = concavity * 1.6 + (arid ? 1.4 : 0.3) - col.slope() * 2.2 - col.humidity() * 0.9;
            if (score > bestScore) {
                bestScore = score;
                bestX = px;
                bestZ = pz;
                bestCol = col;
                bestArid = arid;
            }
        }
        if (bestCol == null) return null;
        if (isCaveThreat(bestX, bestZ, bestCol.height())) return null;

        // Climate-calibrated sparsity: more pronounced/frequent in arid zones, rarer in temperate valleys
        double baseChance = bestArid ? 0.42 : 0.19;
        double activeChance = clamp(baseChance * dryStreamsFreq, 0.0, 0.92);
        if (unit(bits) >= activeChance) return null;

        double scaleClamp = clamp(dryStreamsScale, 0.45, 2.0);
        // Width 2..6 blocks -> halfWidth 1.05..3.0 (wider & deeper in arid washes/wadis)
        double baseHalfW = clamp(lerp(bestArid ? 1.55 : 1.10, bestArid ? 2.95 : 2.25, unit(mix(bits + 101)))
            * Math.sqrt(scaleClamp), 0.95, 3.6);
        double baseDepth = clamp(lerp(bestArid ? 1.85 : 1.15, bestArid ? 3.35 : 2.25, unit(mix(bits + 109)))
            * Math.pow(scaleClamp, 0.45), 1.0, 4.0);

        int downSteps = (int) Math.round(clamp(lerp(24, 48, unit(mix(bits + 113))) * scaleClamp, 14, 56));
        List<double[]> downRaw = traceDownhillPath(bestX, bestZ, downSteps, 1.75, bits + 127L,
            DRY_REACH - 10, 0.015, 0.46, sea + 3, true);
        if (downRaw.size() < 10) return null;

        // Also trace a short headwater reach upstream so the channel starts smoothly up the trough
        double[] p0 = downRaw.get(0);
        double[] p1 = downRaw.get(1);
        double ux = p0[0] - p1[0];
        double uz = p0[1] - p1[1];
        double ulen = Math.hypot(ux, uz);
        List<double[]> fullRaw = new ArrayList<>(downRaw.size() + 14);
        if (ulen > 1e-4) {
            List<double[]> upPart = traceUphillTributary(p0[0], p0[1], ux / ulen, uz / ulen,
                (int) Math.round(clamp(10 * scaleClamp, 5, 14)), 1.75,
                bestX, bestZ, DRY_REACH - 10, bits + 139L, sea + 4);
            for (int k = upPart.size() - 1; k >= 1; k--) {
                fullRaw.add(upPart.get(k));
            }
        }
        fullRaw.addAll(downRaw);
        if (fullRaw.size() < 12) return null;

        List<List<PathNode>> branches = new ArrayList<>(2);
        branches.add(decorateDryBranch(fullRaw, baseHalfW, baseDepth, bits + 151L, false));

        // Optional dry side-wash merging into an arid main channel (~38% in arid regions)
        if (bestArid && unit(mix(bits + 163L)) < 0.38 && fullRaw.size() >= 16) {
            int joinIdx = Math.clamp((int) Math.round(lerp(0.35, 0.65, unit(mix(bits + 167L))) * (fullRaw.size() - 1)),
                4, fullRaw.size() - 5);
            double[] jp = fullRaw.get(joinIdx);
            double[] prev = fullRaw.get(joinIdx - 1);
            double ax = prev[0] - jp[0], az = prev[1] - jp[1];
            double alen = Math.hypot(ax, az);
            if (alen > 1e-4) {
                double ang = ((bits & 2L) == 0L ? 1.0 : -1.0) * lerp(0.62, 0.92, unit(mix(bits + 173L)));
                double cos = Math.cos(ang), sin = Math.sin(ang);
                double fx = (ax / alen) * cos - (az / alen) * sin;
                double fz = (ax / alen) * sin + (az / alen) * cos;
                List<double[]> tribUp = traceUphillTributary(jp[0], jp[1], fx, fz,
                    (int) Math.round(clamp(13 * scaleClamp, 6, 18)), 1.7,
                    bestX, bestZ, DRY_REACH - 10, bits + 181L, sea + 4);
                if (tribUp.size() >= 6) {
                    List<double[]> tribDown = new ArrayList<>(tribUp.size());
                    for (int k = tribUp.size() - 1; k >= 0; k--) tribDown.add(tribUp.get(k));
                    branches.add(decorateDryBranch(tribDown, baseHalfW * 0.66, baseDepth * 0.72, bits + 193L, true));
                }
            }
        }

        // Compute tight bounding box
        int margin = (int) Math.ceil(baseHalfW) + 4;
        int bMinX = Integer.MAX_VALUE, bMaxX = Integer.MIN_VALUE;
        int bMinZ = Integer.MAX_VALUE, bMaxZ = Integer.MIN_VALUE;
        for (List<PathNode> br : branches) {
            for (PathNode n : br) {
                int nx = (int) Math.round(n.x);
                int nz = (int) Math.round(n.z);
                if (nx - margin < bMinX) bMinX = nx - margin;
                if (nx + margin > bMaxX) bMaxX = nx + margin;
                if (nz - margin < bMinZ) bMinZ = nz - margin;
                if (nz + margin > bMaxZ) bMaxZ = nz + margin;
            }
        }
        int w = bMaxX - bMinX + 1;
        int h = bMaxZ - bMinZ + 1;
        if (w <= 3 || h <= 3 || w > DRY_REACH * 2 + 16 || h > DRY_REACH * 2 + 16) return null;

        int area = w * h;
        short[] natH = new short[area];
        byte[] existW = new byte[area];
        byte[] cutBlocks = new byte[area];
        short[] puddleWaterY = new short[area];
        short[] surfY = new short[area];
        byte[] kind = new byte[area];
        Arrays.fill(natH, NO_VALUE);
        Arrays.fill(puddleWaterY, NO_VALUE);
        Arrays.fill(surfY, NO_VALUE);

        int carvedCells = 0;
        for (int lz = 0; lz < h; lz++) {
            int wz = bMinZ + lz;
            int row = lz * w;
            for (int lx = 0; lx < w; lx++) {
                int wx = bMinX + lx;
                double bestCut = 0.0;
                double bestNorm = 99.0;
                boolean hitBank = false;
                for (int b = 0; b < branches.size(); b++) {
                    double[] hit = projectOntoPolyline(branches.get(b), wx, wz);
                    if (hit == null) continue;
                    double dist = hit[0];
                    double hw = hit[1];
                    double depth = hit[2];
                    double edgeJitter = simplex(bits + 331L, wx, wz, 5.2) * 0.48
                        + simplex(bits + 337L, wx, wz, 13.0) * 0.25;
                    double effDist = Math.max(0.0, dist + edgeJitter);
                    double bankOuter = hw + 1.65;
                    if (effDist >= bankOuter) continue;

                    if (effDist < hw) {
                        double u = effDist / Math.max(0.35, hw);
                        // Flat-bottomed U-shaped wadi / dry creek cross-section
                        double profile = 1.0 - smoother(0.32, 1.0, u);
                        double cut = depth * (0.30 + 0.70 * profile);
                        if (cut > bestCut) {
                            bestCut = cut;
                            bestNorm = u;
                        }
                    } else {
                        hitBank = true;
                    }
                }
                if (bestCut <= 0.05 && !hitBank) continue;

                // Only sample terrain for columns actually intersecting the channel or its 1-block bank!
                TerrainEngine.Column col = terrain.sample(wx, wz);
                int idx = row + lx;
                natH[idx] = (short) col.height();
                existW[idx] = (byte) (col.waterLevel() > col.height() ? 2 : 1);
                if (existW[idx] == 2 || col.river() || col.lake()
                    || col.riverInfluence() > 0.50 || col.lakeInfluence() > 0.35
                    || col.height() <= sea + 2) {
                    continue;
                }
                double waterFade = (1.0 - smoother(0.22, 0.50, col.riverInfluence()))
                    * (1.0 - smoother(0.14, 0.35, col.lakeInfluence()));
                double effCut = bestCut * waterFade;
                int intCut = Math.min(4, (int) Math.round(effCut));
                if (intCut >= 1) {
                    cutBlocks[idx] = (byte) intCut;
                    surfY[idx] = (short) (col.height() - intCut);
                    kind[idx] = bestNorm < 0.62 ? DRY_BED_CENTER : DRY_BED_EDGE;
                    carvedCells++;
                } else if (hitBank && waterFade > 0.35) {
                    kind[idx] = DRY_BANK;
                    surfY[idx] = (short) col.height();
                }
            }
        }
        if (carvedCells < 16) return null;

        // Rare watertight residual puddles under suitable climatic conditions
        int puddleCount = 0;
        boolean puddleClimate = bestCol.temperature() > -0.38
            && (bestArid ? bestCol.humidity() > -0.52 : bestCol.humidity() > -0.25);
        double puddleChance = bestArid ? 0.34 : 0.50;
        if (puddleClimate && unit(mix(bits + 409L)) < puddleChance) {
            List<PathNode> main = branches.get(0);
            int attempts = unit(mix(bits + 419L)) < 0.30 ? 2 : 1;
            for (int a = 0; a < attempts; a++) {
                double frac = attempts == 1 ? lerp(0.32, 0.72, unit(mix(bits + 431L)))
                    : (a == 0 ? lerp(0.28, 0.48, unit(mix(bits + 431L))) : lerp(0.58, 0.78, unit(mix(bits + 433L))));
                int idxNode = Math.clamp((int) Math.round(frac * (main.size() - 1)), 3, main.size() - 4);
                PathNode pn = main.get(idxNode);
                int cx = (int) Math.round(pn.x);
                int cz = (int) Math.round(pn.z);
                if (tryCarveResidualPuddle(cx, cz, bMinX, bMinZ, w, h, natH, existW, cutBlocks, puddleWaterY, surfY, kind, bits + 457L + a * 31L)) {
                    puddleCount++;
                }
            }
        }

        return new DryStreamSite(gx, gz, bits, bMinX, bMinZ, bMaxX, bMaxZ, w, h,
            bestArid, fullRaw.size(), puddleCount, cutBlocks, puddleWaterY, surfY, kind);
    }

    private List<PathNode> decorateDryBranch(List<double[]> raw, double baseHalfW, double baseDepth,
                                             long salt, boolean mergesAtEnd) {
        int n = raw.size();
        List<PathNode> out = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            double t = (double) i / Math.max(1, n - 1);
            double startFade = smoother(0.0, 0.20, t);
            double endFade = mergesAtEnd ? 1.0 : (1.0 - smoother(0.76, 1.0, t));
            double env = startFade * endFade;
            double x = raw.get(i)[0];
            double z = raw.get(i)[1];
            double var = 0.78 + 0.44 * (0.5 + 0.5 * simplex(salt + 23, x, z, 15.0));
            double hw = Math.max(0.85, baseHalfW * var * (0.52 + 0.48 * env));
            double depth = baseDepth * var * env;
            out.add(new PathNode(x, z, t, hw, depth, mergesAtEnd));
        }
        return out;
    }

    private boolean tryCarveResidualPuddle(int cx, int cz, int bMinX, int bMinZ, int w, int h,
                                           short[] natH, byte[] existW, byte[] cutBlocks,
                                           short[] puddleWaterY, short[] surfY, byte[] kind, long salt) {
        int clx = cx - bMinX, clz = cz - bMinZ;
        if (clx < 2 || clx >= w - 2 || clz < 2 || clz >= h - 2) return false;
        int cIdx = clz * w + clx;
        ensureNat(cx, cz, cIdx, natH, existW);
        if (kind[cIdx] != DRY_BED_CENTER || existW[cIdx] == 2) return false;
        int centerBedY = surfY[cIdx] != NO_VALUE ? surfY[cIdx] : natH[cIdx];
        if (centerBedY <= terrain.bounds().seaLevel() + 2 || isCaveThreat(cx, cz, centerBedY)) return false;

        // Collect 2..5 connected dry-bed cells at almost identical floor elevation
        List<Integer> cells = new ArrayList<>(6);
        int waterLevel = centerBedY;
        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                if (Math.abs(dx) + Math.abs(dz) > 1 && unit(mix(salt + dx * 13L + dz * 29L)) > 0.35) continue;
                int lx = clx + dx, lz = clz + dz;
                if (lx < 1 || lx >= w - 1 || lz < 1 || lz >= h - 1) continue;
                int idx = lz * w + lx;
                if (kind[idx] != DRY_BED_CENTER && kind[idx] != DRY_BED_EDGE) continue;
                ensureNat(bMinX + lx, bMinZ + lz, idx, natH, existW);
                if (existW[idx] == 2 || puddleWaterY[idx] != NO_VALUE) continue;
                int bed = surfY[idx] != NO_VALUE ? surfY[idx] : natH[idx];
                if (Math.abs(bed - centerBedY) <= 1) {
                    cells.add(idx);
                    if (bed < waterLevel) waterLevel = bed;
                }
            }
        }
        if (cells.size() < 2) return false;

        // Strictly verify that every 4-neighbor outside the puddle has bed >= waterLevel (100% sealed, zero spill!)
        boolean[] inPuddle = new boolean[w * h];
        for (int idx : cells) inPuddle[idx] = true;
        for (int idx : cells) {
            int lx = idx % w, lz = idx / w;
            for (int[] d : DIR4) {
                int nlx = lx + d[0], nlz = lz + d[1];
                int nIdx = nlz * w + nlx;
                if (inPuddle[nIdx]) continue;
                ensureNat(bMinX + nlx, bMinZ + nlz, nIdx, natH, existW);
                if (existW[nIdx] == 2) return false;
                int nBed = surfY[nIdx] != NO_VALUE ? surfY[nIdx] : natH[nIdx];
                if (nBed < waterLevel) return false; // refuses to place puddle where rim would be lower than water
            }
        }

        // Commit sealed puddle (1 block deep below waterLevel) and damp mud rim
        for (int idx : cells) {
            puddleWaterY[idx] = (short) waterLevel;
            surfY[idx] = (short) (waterLevel - 1);
            kind[idx] = DRY_PUDDLE_WATER;
            int cut = natH[idx] - (waterLevel - 1);
            cutBlocks[idx] = (byte) Math.clamp(cut, 1, 5);
        }
        for (int idx : cells) {
            int lx = idx % w, lz = idx / w;
            for (int[] d : DIR4) {
                int nlx = lx + d[0], nlz = lz + d[1];
                int nIdx = nlz * w + nlx;
                if (!inPuddle[nIdx] && kind[nIdx] != DRY_PUDDLE_WATER) {
                    kind[nIdx] = DRY_PUDDLE_RIM;
                    int cur = surfY[nIdx] != NO_VALUE ? surfY[nIdx] : natH[nIdx];
                    if (cur < waterLevel) surfY[nIdx] = (short) waterLevel;
                }
            }
        }
        return true;
    }

    private void ensureNat(int wx, int wz, int idx, short[] natH, byte[] existW) {
        if (existW[idx] != 0) return;
        TerrainEngine.Column c = terrain.sample(wx, wz);
        natH[idx] = (short) c.height();
        existW[idx] = (byte) (c.waterLevel() > c.height() ? 2 : 1);
    }

    // =========================================================================
    // SHARED GRADIENT TRACING & GEOMETRY HELPERS
    // =========================================================================

    private List<double[]> traceDownhillPath(int startX, int startZ, int maxSteps, double stepLen,
                                             long salt, int maxRadius, double minSlope, double maxSlope,
                                             int minElevation, boolean meander) {
        List<double[]> pts = new ArrayList<>(maxSteps + 1);
        double cx = startX;
        double cz = startZ;
        int gradR = meander ? 5 : 3;

        double dx = terrain.sample(startX - gradR, startZ).height() - terrain.sample(startX + gradR, startZ).height();
        double dz = terrain.sample(startX, startZ - gradR).height() - terrain.sample(startX, startZ + gradR).height();
        double len = Math.hypot(dx, dz);
        if (len < 0.25) {
            double ang = unit(mix(salt + 3)) * Math.PI * 2.0;
            dx = Math.cos(ang);
            dz = Math.sin(ang);
        } else {
            dx /= len;
            dz /= len;
        }

        pts.add(new double[]{cx, cz});
        int flatRun = 0;
        double prevH = terrain.sample(startX, startZ).height();
        for (int step = 0; step < maxSteps; step++) {
            double nx = cx + dx * stepLen;
            double nz = cz + dz * stepLen;
            if (Math.hypot(nx - startX, nz - startZ) > maxRadius) break;
            int ix = (int) Math.round(nx);
            int iz = (int) Math.round(nz);
            TerrainEngine.Column c = terrain.sample(ix, iz);
            if (c.waterLevel() > c.height() || c.river() || c.lake()) {
                pts.add(new double[]{nx, nz});
                break;
            }
            if (c.height() < minElevation || c.slope() > maxSlope) break;
            if (c.height() > prevH + 2) break;
            if (isEntranceThreat(ix, iz, c.height()) || MountainWaterfalls.carvesColumn(terrain, seed, ix, iz)) break;

            if (c.slope() < minSlope) {
                if (++flatRun >= 4) break;
            } else {
                flatRun = 0;
            }

            pts.add(new double[]{nx, nz});
            cx = nx;
            cz = nz;
            prevH = Math.min(prevH, c.height());

            double gx = terrain.sample(ix - gradR, iz).height() - terrain.sample(ix + gradR, iz).height();
            double gz = terrain.sample(ix, iz - gradR).height() - terrain.sample(ix, iz + gradR).height();
            double glen = Math.hypot(gx, gz);
            if (glen > 0.30) {
                double mx = dx * (meander ? 0.54 : 0.38) + (gx / glen) * (meander ? 0.46 : 0.62);
                double mz = dz * (meander ? 0.54 : 0.38) + (gz / glen) * (meander ? 0.46 : 0.62);
                double mlen = Math.hypot(mx, mz);
                if (mlen > 1e-4) {
                    dx = mx / mlen;
                    dz = mz / mlen;
                }
            }
            // Natural meander bend (stronger on gentle valley troughs for dry streams, subtle on gullies)
            double meanderAmp = meander ? lerp(0.30, 0.10, smoother(0.05, 0.30, c.slope())) : 0.14;
            double bend = simplex(salt + 41, cx, cz, meander ? 19.0 : 12.0) * meanderAmp;
            double bx = dx - dz * bend;
            double bz = dz + dx * bend;
            double blen = Math.hypot(bx, bz);
            dx = bx / blen;
            dz = bz / blen;
        }
        return pts;
    }

    private List<double[]> traceUphillTributary(double startX, double startZ, double initDirX, double initDirZ,
                                                int maxSteps, double stepLen, int anchorX, int anchorZ,
                                                int maxRadius, long salt, int minElevation) {
        List<double[]> pts = new ArrayList<>(maxSteps + 1);
        double cx = startX, cz = startZ;
        double dx = initDirX, dz = initDirZ;
        pts.add(new double[]{cx, cz});
        int prevH = terrain.sample((int) Math.round(cx), (int) Math.round(cz)).height();

        for (int step = 0; step < maxSteps; step++) {
            double nx = cx + dx * stepLen;
            double nz = cz + dz * stepLen;
            if (Math.hypot(nx - anchorX, nz - anchorZ) > maxRadius) break;
            int ix = (int) Math.round(nx);
            int iz = (int) Math.round(nz);
            TerrainEngine.Column c = terrain.sample(ix, iz);
            if (c.waterLevel() > c.height() || c.river() || c.lake() || c.height() < minElevation
                || c.slope() > 0.74 || c.height() < prevH - 1) {
                break;
            }
            if (isEntranceThreat(ix, iz, c.height()) || MountainWaterfalls.carvesColumn(terrain, seed, ix, iz)) break;

            pts.add(new double[]{nx, nz});
            cx = nx;
            cz = nz;
            if (c.height() > prevH) prevH = c.height();

            // Follow uphill gradient after initial fork step so tributary stays aligned with terrain slope
            double gx = terrain.sample(ix + 3, iz).height() - terrain.sample(ix - 3, iz).height();
            double gz = terrain.sample(ix, iz + 3).height() - terrain.sample(ix, iz - 3).height();
            double glen = Math.hypot(gx, gz);
            if (glen > 0.35 && step >= 2) {
                double ux = gx / glen;
                double uz = gz / glen;
                // Keep moving uphill without turning back onto the main stem
                if (ux * dx + uz * dz > -0.15) {
                    double mx = dx * 0.56 + ux * 0.44;
                    double mz = dz * 0.56 + uz * 0.44;
                    double mlen = Math.hypot(mx, mz);
                    if (mlen > 1e-4) {
                        dx = mx / mlen;
                        dz = mz / mlen;
                    }
                }
            }
            double bend = simplex(salt + 59, cx, cz, 12.0) * 0.14;
            double bx = dx - dz * bend;
            double bz = dz + dx * bend;
            double blen = Math.hypot(bx, bz);
            dx = bx / blen;
            dz = bz / blen;
        }
        return pts;
    }

    /** Projects {@code (x, z)} onto a polyline branch, returning {@code [dist, halfWidth, depth]} or null. */
    private static double[] projectOntoPolyline(List<PathNode> branch, double x, double z) {
        double bestDist2 = Double.POSITIVE_INFINITY;
        double bestHw = 0.0;
        double bestDepth = 0.0;
        for (int i = 0; i < branch.size() - 1; i++) {
            PathNode a = branch.get(i);
            PathNode b = branch.get(i + 1);
            double abx = b.x - a.x;
            double abz = b.z - a.z;
            double ab2 = abx * abx + abz * abz;
            double t = ab2 < 1e-6 ? 0.0 : clamp(((x - a.x) * abx + (z - a.z) * abz) / ab2, 0.0, 1.0);
            double px = a.x + abx * t;
            double pz = a.z + abz * t;
            double d2 = (x - px) * (x - px) + (z - pz) * (z - pz);
            if (d2 < bestDist2) {
                bestDist2 = d2;
                bestHw = lerp(a.halfWidth, b.halfWidth, t);
                bestDepth = lerp(a.maxDepth, b.maxDepth, t);
            }
        }
        if (bestDist2 > 64.0) return null;
        return new double[]{Math.sqrt(bestDist2), bestHw, bestDepth};
    }

    // =========================================================================
    // BIOME / CAVE / CLIMATE PREDICATES
    // =========================================================================

    private boolean isSpringCandidateColumn(TerrainEngine.Column col, int x, int z, int sea, double snowLineBase) {
        if (col.waterLevel() > col.height() || col.river() || col.lake() || col.waterfall()
            || col.underground().present()) return false;
        if (col.height() < sea + 4 || col.height() > snowLineBase + col.temperature() * 470.0 - 28.0) return false;
        if (col.riverInfluence() > 0.68 || col.lakeInfluence() > 0.62 || col.lakeShoreline() > 0.68) return false;
        if (col.temperature() < -0.56 || col.humidity() < -0.24) return false;
        if (col.slope() < 0.03 || col.slope() > 0.44) return false;
        if (!isSpringBiome(col.biome())) return false;
        return !MountainWaterfalls.carvesColumn(terrain, seed, x, z);
    }

    private boolean isGullyCandidateColumn(TerrainEngine.Column col, int x, int z, int sea) {
        if (col.waterLevel() > col.height() || col.river() || col.lake() || col.waterfall()
            || col.underground().present()) return false;
        if (col.height() < sea + 10) return false;
        if (col.riverInfluence() > 0.28 || col.lakeInfluence() > 0.22) return false;
        if (col.slope() < 0.14 || col.slope() > 0.62) return false;
        if (!isGullyBiome(col.biome())) return false;
        return !isEntranceThreat(x, z, col.height()) && !MountainWaterfalls.carvesColumn(terrain, seed, x, z);
    }

    private boolean isDryStreamCandidateColumn(TerrainEngine.Column col, int x, int z, int sea) {
        if (col.waterLevel() > col.height() || col.river() || col.lake() || col.waterfall()
            || col.underground().present()) return false;
        if (col.height() < sea + 5) return false;
        if (col.riverInfluence() > 0.26 || col.lakeInfluence() > 0.20) return false;
        if (col.slope() < 0.015 || col.slope() > 0.34) return false;
        if (!isDryStreamBiome(col.biome())) return false;
        return !isEntranceThreat(x, z, col.height()) && !MountainWaterfalls.carvesColumn(terrain, seed, x, z);
    }

    /** Fast surface cave-entrance check (no heavy deep-tectonic fault sampling). */
    private boolean isEntranceThreat(int x, int z, int surfaceY) {
        var passages = terrain.entrances().aroundChunk(x & ~15, z & ~15);
        if (passages.isEmpty()) return false;
        TerrainEngine.Column col = terrain.sample(x, z);
        for (int i = 0; i < passages.size(); i++) {
            var iv = passages.get(i).sample(x, z, col, terrain.bounds());
            if (iv != null && iv.top() >= surfaceY - 5 && iv.bottom() <= surfaceY + 2) {
                return true;
            }
        }
        return false;
    }

    private boolean isCaveThreat(int x, int z, int surfaceY) {
        if (isEntranceThreat(x, z, surfaceY)) return true;
        TerrainEngine.Column col = terrain.sample(x, z);
        TectonicCaveGenerator.Column cave = terrain.caves().sample(x, z, col);
        for (int dy = 0; dy <= 5; dy++) {
            int k = cave.at(surfaceY - dy);
            if (k == TectonicCaveGenerator.AIR || k == TectonicCaveGenerator.WATER || k == TectonicCaveGenerator.LAVA) {
                return true;
            }
        }
        return false;
    }

    private static boolean isSpringBiome(BiomeKind b) {
        return switch (b) {
            case PLAINS, MEADOW, FLOWER_FOREST, FOREST, BIRCH_FOREST, DARK_FOREST,
                 TAIGA, OLD_GROWTH_PINE_TAIGA, GROVE, CHERRY_GROVE, SWAMP,
                 SHIELD, YOSEMITE_VALLEY, JUNGLE, BAMBOO_JUNGLE, ALDER_CARR, LARCH_WOODLAND -> true;
            default -> false;
        };
    }

    private static boolean isWoodedSpringBiome(BiomeKind b) {
        return switch (b) {
            case FOREST, BIRCH_FOREST, DARK_FOREST, FLOWER_FOREST, TAIGA, OLD_GROWTH_PINE_TAIGA,
                 SHIELD, YOSEMITE_VALLEY, CHERRY_GROVE, GROVE, ALDER_CARR, LARCH_WOODLAND -> true;
            default -> false;
        };
    }

    private static boolean isWillowPondBiome(BiomeKind b) {
        return switch (b) {
            case PLAINS, MEADOW, FLOWER_FOREST, FOREST, BIRCH_FOREST, DARK_FOREST,
                 TAIGA, OLD_GROWTH_PINE_TAIGA, SWAMP, CHERRY_GROVE, GROVE,
                 SHIELD, YOSEMITE_VALLEY, JUNGLE, BAMBOO_JUNGLE, ALDER_CARR, LARCH_WOODLAND -> true;
            default -> false;
        };
    }

    private static boolean isGullyBiome(BiomeKind b) {
        return switch (b) {
            case PLAINS, MEADOW, FLOWER_FOREST, FOREST, BIRCH_FOREST, DARK_FOREST,
                 TAIGA, OLD_GROWTH_PINE_TAIGA, SNOWY_TAIGA, SAVANNA, BADLANDS, WOODED_BADLANDS,
                 CHERRY_GROVE, GROVE, SHIELD, YOSEMITE_VALLEY, JAGGED_PEAKS, STONY_PEAKS,
                 ALDER_CARR, LARCH_WOODLAND -> true;
            default -> false;
        };
    }

    private static boolean isDryStreamBiome(BiomeKind b) {
        return switch (b) {
            case DESERT, BADLANDS, WOODED_BADLANDS, BRYCE_HOODOOS, SAVANNA,
                 PLAINS, MEADOW, FOREST, BIRCH_FOREST, TAIGA, SHIELD, YOSEMITE_VALLEY -> true;
            default -> false;
        };
    }

    private static boolean isAridDryStream(TerrainEngine.Column col) {
        BiomeKind b = col.biome();
        return b == DESERT || b == BADLANDS || b == WOODED_BADLANDS || b == BRYCE_HOODOOS
            || b == SAVANNA || col.dryLandscape() > 0.40 || col.humidity() < -0.12;
    }
}
