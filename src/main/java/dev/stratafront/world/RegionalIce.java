package dev.stratafront.world;

import dev.stratafront.terrain.BiomeKind;
import dev.stratafront.terrain.TerrainEngine;
import dev.stratafront.terrain.TerrainNoise;
import java.util.List;
import net.minecraft.core.BlockPos.MutableBlockPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.structure.BoundingBox;

/**
 * Deterministic freshwater lake ice &amp; Glacial Ocean 2.0 sea-ice floes.
 * <p>In StrataFront v4+, glacial ocean ice is pushed cleanly offshore away from beaches and bays
 * ({@code -inlandAt >= 0.055}), actively melts nearshore vanilla {@code freeze_top_layer} ice back to water,
 * and forms sharp angular/triangular brash floes near the open-water margin that progressively coalesce
 * into medium fractured polygonal floes and massive tabular pack-ice plates deeper offshore.</p>
 */
public final class RegionalIce {
    private static final long LAKE_SALT = 4554563727895670107L;
    private static final long POLAR_SALT = 3246081232649931751L;
    private static final long V4_TRI_SALT = 6190442718931048213L;
    private static final double SQRT3 = Math.sqrt(3.0);
    private static final int[][] LAKE_RIM = new int[][]{{5, 0}, {-5, 0}, {0, 5}, {0, -5}, {3, 3}, {3, -3}, {-3, 3}, {-3, -3}};
    private static final int[][] OPEN_SEA = new int[][]{
        {12, 0}, {-12, 0}, {0, 12}, {0, -12}, {24, 0}, {-24, 0}, {0, 24}, {0, -24}, {17, 17}, {17, -17}, {-17, 17}, {-17, -17}
    };

    public record FloeSample(Kind kind, BlockState surfaceBlock, int freeboard, int keelDepth) {
        public static final FloeSample NONE = new FloeSample(Kind.NONE, Blocks.WATER.defaultBlockState(), 0, 0);

        public boolean frozen() {
            return this.kind != Kind.NONE;
        }
    }

    private RegionalIce() {
    }

    public static RegionalIce.Kind kind(TerrainEngine terrain, long seed, int x, int z, TerrainEngine.Column c) {
        return sampleFloe(terrain, seed, x, z, c).kind();
    }

    public static FloeSample sampleFloe(TerrainEngine terrain, long seed, int x, int z, TerrainEngine.Column c) {
        // 1. Cold freshwater alpine/polar lakes (never freeze Natural Wonders such as Cenotes!)
        if (terrain.settings().regionalIdentityEnabled()
            && !(terrain.settings().isV4OrLater() && terrain.wonderAt(x, z).present())
            && lakeInterior(c, c.waterLevel())
            && c.temperature() < -0.67
            && floe(seed ^ LAKE_SALT, x, z, 48, 9.0, 0.3)) {
            for (int[] d : LAKE_RIM) {
                TerrainEngine.Column near = terrain.sample(x + d[0], z + d[1]);
                if (!lakeInterior(near, c.waterLevel()) || near.temperature() > -0.56) {
                    return FloeSample.NONE;
                }
            }
            return new FloeSample(Kind.LAKE, Blocks.ICE.defaultBlockState(), 0, 0);
        }

        if (!terrain.settings().oceanReworkEnabled() || !c.seaWater()) {
            return FloeSample.NONE;
        }

        // 2. Glacial Ocean 2.0 (v4+): offshore coastal clearance + progressive sharp triangular -> massive tabular pack ice
        if (terrain.settings().isV4OrLater()) {
            return sampleV4GlacialOcean(terrain, seed, x, z, c);
        }

        // Legacy v1..v3 polar ocean floes
        if (c.biome() == BiomeKind.FROZEN_OCEAN
            && polarOpen(c, 21)
            && c.temperature() < -0.77
            && floe(seed ^ POLAR_SALT, x, z, 128, 22.0, 0.29)) {
            for (int[] d : OPEN_SEA) {
                TerrainEngine.Column near = terrain.sample(x + d[0], z + d[1]);
                if (!polarOpen(near, 17) || near.temperature() > -0.58) {
                    return FloeSample.NONE;
                }
            }
            return new FloeSample(Kind.POLAR, Blocks.ICE.defaultBlockState(), 0, 0);
        }
        return FloeSample.NONE;
    }

    private static FloeSample sampleV4GlacialOcean(TerrainEngine terrain, long seed, int x, int z, TerrainEngine.Column c) {
        // 2a. Calved glacial fjord brash ice right outside glacier fjord mouths (small sharp angular shards)
        double fjordBrash = terrain.glacialFjordBrashAt(x, z);
        if (fjordBrash > 0.14 && c.waterLevel() - c.height() >= 7 && !c.river() && !c.lake() && !c.waterfall()) {
            double triEdge = triangularFloeEdge(seed ^ V4_TRI_SALT ^ 0x464A4F5244L, x, z, 11.0, fjordBrash * 0.62);
            if (triEdge > 0.0) {
                BlockState blk = triEdge > 0.42 ? Blocks.PACKED_ICE.defaultBlockState() : Blocks.ICE.defaultBlockState();
                return new FloeSample(Kind.POLAR, blk, 0, triEdge > 0.55 ? 1 : 0);
            }
        }

        if (!polarOpen(c, 12)) {
            return FloeSample.NONE;
        }

        // Organic thermal front wave so the sea-ice boundary undulates into natural bays & drift tongues
        double tempWave = 0.055 * TerrainNoise.simplex(seed ^ 0x54454D50L, x, z, 520.0)
            + 0.025 * TerrainNoise.simplex(seed ^ 0x54454D51L, x, z, 190.0);
        double effTemp = c.temperature() + tempWave;
        if (effTemp > -0.46) {
            return FloeSample.NONE;
        }

        // Push sea ice cleanly offshore away from beaches, coves, and islands!
        double offshore = -terrain.inlandAt(x, z);
        // Gentle organic front drift wave so the ice edge isn't a mathematical contour
        double frontWave = 0.016 * TerrainNoise.simplex(seed ^ 0x46524F4E54L, x, z, 340.0)
            + 0.007 * TerrainNoise.simplex(seed ^ 0x46524F4E55L, x, z, 130.0);
        double effOffshore = offshore + frontWave;
        if (effOffshore < 0.052) {
            return FloeSample.NONE;
        }

        // Strictly continuous multiplicative pack progression p in [0..1] anchored at 0 along ALL axes:
        // temperature (aligned with snowy land coasts ~ -0.48..-0.86), offshore distance, and bathymetric depth.
        // Zero discontinuity jump at the thermal front -> smooth fade from sparse small triangles -> mid floes -> deep pack plates!
        double coldProg = smoother(-0.46, -0.88, effTemp);
        double offshoreProg = smoother(0.052, 0.23, effOffshore);
        double depthProg = smoother(12.0, 22.0, c.waterLevel() - c.height());
        double pack = coldProg * Math.pow(offshoreProg, 0.85) * depthProg;
        if (pack <= 0.015) {
            return FloeSample.NONE;
        }

        // Stage 3 (Deep offshore, pack >= 0.48): Massive multi-chunk tabular polygonal/triangular pack-ice plates
        // separated by crisp straight dark-water fracture leads (Voronoi F2-F1 + diagonal cleavage)
        if (pack >= 0.48) {
            double plateProg = smoother(0.48, 0.88, pack);
            double leadWidth = lerp(0.185, 0.052, plateProg);
            double plateFill = 0.96 * smoother(0.0, 0.85, plateProg);
            double plateEdge = voronoiFracturePlate(seed ^ V4_TRI_SALT ^ 0x504C415445L, x, z, 118.0, leadWidth, plateFill);
            if (plateEdge > 0.0) {
                // Secondary sharp triangular fracture crack slicing across massive plates
                double crack = voronoiEdgeDist(seed ^ V4_TRI_SALT ^ 0x435241434BL, x, z, 54.0);
                double crackWidth = lerp(0.085, 0.025, plateProg);
                if (crack > crackWidth) {
                    boolean deepCore = plateEdge > 0.12 && crack > crackWidth + 0.07;
                    if (deepCore && plateProg > 0.24) {
                        // Raised snow-capped tabular ice floe (+1 freeboard, 1-2 block packed/blue ice keel)
                        return new FloeSample(Kind.POLAR, Blocks.SNOW_BLOCK.defaultBlockState(), 1, plateProg > 0.56 ? 2 : 1);
                    }
                    BlockState surf = plateEdge > 0.06 ? Blocks.PACKED_ICE.defaultBlockState() : Blocks.ICE.defaultBlockState();
                    return new FloeSample(Kind.POLAR, surf, 0, 1);
                }
            }
        }

        // Stage 2 (Mid-pack, pack >= 0.20): Medium sharp angular triangular & polygonal floes (24..55 blocks)
        if (pack >= 0.20) {
            double midProg = smoother(0.20, 0.64, pack);
            double midFill = 0.80 * midProg;
            double midTri = triangularFloeEdge(seed ^ V4_TRI_SALT ^ 0x4D49445452L, x, z, 44.0, midFill);
            if (midTri > 0.0) {
                boolean thickCore = midTri > 0.30 && midProg > 0.28;
                if (thickCore) {
                    return new FloeSample(Kind.POLAR, Blocks.PACKED_ICE.defaultBlockState(), midTri > 0.54 ? 1 : 0, 1);
                }
                BlockState surf = midTri > 0.20 ? Blocks.PACKED_ICE.defaultBlockState() : Blocks.ICE.defaultBlockState();
                return new FloeSample(Kind.POLAR, surf, 0, midTri > 0.24 ? 1 : 0);
            }
        }

        // Stage 1 (Outer marginal zone, pack > 0.015): Sparse -> denser crisp small triangular ice shards (8..20 blocks)
        double smallProb = 0.64 * smoother(0.015, 0.44, pack);
        double smallTri = triangularFloeEdge(seed ^ V4_TRI_SALT ^ 0x534D414C4CL, x, z, 17.5, smallProb);
        if (smallTri > 0.0) {
            BlockState surf = smallTri > 0.36 ? Blocks.PACKED_ICE.defaultBlockState() : Blocks.ICE.defaultBlockState();
            return new FloeSample(Kind.POLAR, surf, 0, 0);
        }

        return FloeSample.NONE;
    }

    /**
     * Exact 2D skewed equilateral triangle lattice with per-vertex deterministic jitter so every sea-ice floe
     * has genuinely sharp triangular geometry with straight fractured edges (never rounded blobs).
     * Returns inward normalized distance from the nearest triangle edge ({@code > 0} inside floe, {@code 0} outside).
     */
    private static double triangularFloeEdge(long seed, int x, int z, double cellSize, double fillChance) {
        // Transform world (x, z) into skewed simplex-triangle lattice coordinates
        double inv = 1.0 / cellSize;
        double px = x * inv;
        double pz = z * inv;
        double f = 0.5 * (SQRT3 - 1.0);
        double s = (px + pz) * f;
        int baseIx = (int) Math.floor(px + s);
        int baseIz = (int) Math.floor(pz + s);

        // Very light high-frequency fracture bevel along straight edges (keeps crisp triangular silhouette!)
        double bevel = 0.025 * TerrainNoise.simplex(seed + 91L, x, z, Math.max(3.5, cellSize * 0.22));
        double best = 0.0;

        // Scan the 3x3 simplex rhombus neighborhood (both triangle halves) so jittered triangle vertices
        // never get clipped flat along unjittered lattice boundaries.
        for (int dz = -1; dz <= 1; dz++) {
            int iz = baseIz + dz;
            for (int dx = -1; dx <= 1; dx++) {
                int ix = baseIx + dx;
                double ax = vertexX(seed, ix, iz);
                double az = vertexZ(seed, ix, iz);
                double cx = vertexX(seed, ix + 1, iz + 1);
                double cz = vertexZ(seed, ix + 1, iz + 1);

                for (int half = 0; half < 2; half++) {
                    int i1 = half == 0 ? 1 : 0;
                    int j1 = half == 0 ? 0 : 1;
                    long triHash = hash(seed, (ix << 1) | i1, (iz << 1) | j1);
                    double present = (triHash & 0xFFFFL) / 65535.0;
                    if (present >= fillChance) {
                        continue;
                    }
                    double bx = vertexX(seed, ix + i1, iz + j1);
                    double bz = vertexZ(seed, ix + i1, iz + j1);

                    // Fast AABB early rejection before edge-normal projection
                    double minX = Math.min(ax, Math.min(bx, cx)) - 0.04;
                    double maxX = Math.max(ax, Math.max(bx, cx)) + 0.04;
                    if (px < minX || px > maxX) {
                        continue;
                    }
                    double minZ = Math.min(az, Math.min(bz, cz)) - 0.04;
                    double maxZ = Math.max(az, Math.max(bz, cz)) + 0.04;
                    if (pz < minZ || pz > maxZ) {
                        continue;
                    }

                    double area2 = (bx - ax) * (cz - az) - (bz - az) * (cx - ax);
                    if (Math.abs(area2) < 1.0E-5) {
                        continue;
                    }
                    double sign = area2 > 0.0 ? 1.0 : -1.0;
                    double eAB = sign * ((bx - ax) * (pz - az) - (bz - az) * (px - ax)) / Math.max(1.0E-4, Math.hypot(bx - ax, bz - az));
                    if (eAB <= 0.05) {
                        continue;
                    }
                    double eBC = sign * ((cx - bx) * (pz - bz) - (cz - bz) * (px - bx)) / Math.max(1.0E-4, Math.hypot(cx - bx, cz - bz));
                    if (eBC <= 0.05) {
                        continue;
                    }
                    double eCA = sign * ((ax - cx) * (pz - cz) - (az - cz) * (px - cx)) / Math.max(1.0E-4, Math.hypot(ax - cx, az - cz));
                    double minEdge = Math.min(eAB, Math.min(eBC, eCA));

                    // Deterministic margin shrink + smooth probability taper so floes near the thermal front
                    // shrink gracefully into smaller triangular shards instead of getting sliced straight along an isoline.
                    double taper = smoother(0.0, 0.16, fillChance - present);
                    double shrink = 0.09 + 0.14 * (((triHash >>> 16) & 255L) / 255.0) + (1.0 - taper) * 0.22;
                    double rawEdge = minEdge - shrink + bevel;
                    if (rawEdge > 0.0) {
                        double val = Math.clamp(rawEdge / 0.19, 0.0, 1.0);
                        if (val > best) {
                            best = val;
                        }
                    }
                }
            }
        }
        return best;
    }

    private static double vertexX(long seed, int ix, int iz) {
        double g = (3.0 - SQRT3) / 6.0;
        double base = ix - (ix + iz) * g;
        long h = hash(seed ^ 0x565458L, ix, iz);
        return base + (((h & 255L) / 255.0) - 0.5) * 0.34;
    }

    private static double vertexZ(long seed, int ix, int iz) {
        double g = (3.0 - SQRT3) / 6.0;
        double base = iz - (ix + iz) * g;
        long h = hash(seed ^ 0x56545AL, ix, iz);
        return base + ((((h >>> 8) & 255L) / 255.0) - 0.5) * 0.34;
    }

    /**
     * Voronoi polygonal ice plate with straight-line fracture leads ({@code F2 - F1}).
     */
    private static double voronoiFracturePlate(long seed, int x, int z, double cellSize, double leadWidth, double fillChance) {
        double px = x / cellSize;
        double pz = z / cellSize;
        int gx = (int) Math.floor(px);
        int gz = (int) Math.floor(pz);
        double d1 = Double.POSITIVE_INFINITY;
        double d2 = Double.POSITIVE_INFINITY;
        long bestHash = 0L;

        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                int cx = gx + dx;
                int cz = gz + dz;
                long h = hash(seed, cx, cz);
                double fx = cx + 0.16 + 0.68 * ((h & 255L) / 255.0);
                double fz = cz + 0.16 + 0.68 * (((h >>> 8) & 255L) / 255.0);
                double ddx = px - fx;
                double ddz = pz - fz;
                double d = Math.hypot(ddx, ddz);
                if (d < d1) {
                    d2 = d1;
                    d1 = d;
                    bestHash = h;
                } else if (d < d2) {
                    d2 = d;
                }
            }
        }
        double roll = ((bestHash >>> 16) & 0xFFFFL) / 65535.0;
        if (roll >= fillChance) {
            return 0.0;
        }
        double taper = smoother(0.0, 0.18, fillChance - roll);
        double edge = (d2 - d1) * 0.5;
        double jag = 0.015 * TerrainNoise.simplex(seed + 71L, x, z, cellSize * 0.18);
        return Math.max(0.0, edge - leadWidth - (1.0 - taper) * 0.18 + jag);
    }

    private static double voronoiEdgeDist(long seed, int x, int z, double cellSize) {
        double px = x / cellSize;
        double pz = z / cellSize;
        int gx = (int) Math.floor(px);
        int gz = (int) Math.floor(pz);
        double d1 = Double.POSITIVE_INFINITY;
        double d2 = Double.POSITIVE_INFINITY;
        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                int cx = gx + dx;
                int cz = gz + dz;
                long h = hash(seed, cx, cz);
                double fx = cx + 0.18 + 0.64 * ((h & 255L) / 255.0);
                double fz = cz + 0.18 + 0.64 * (((h >>> 8) & 255L) / 255.0);
                double d = Math.hypot(px - fx, pz - fz);
                if (d < d1) {
                    d2 = d1;
                    d1 = d;
                } else if (d < d2) {
                    d2 = d;
                }
            }
        }
        return (d2 - d1) * 0.5;
    }

    private static boolean lakeInterior(TerrainEngine.Column c, int waterY) {
        return c.lake()
            && !c.seaWater()
            && c.waterLevel() == waterY
            && waterY >= 66
            && waterY - c.height() >= 3
            && !c.river()
            && !c.waterfall()
            && !c.underground().present()
            && c.riverInfluence() < 0.055
            && c.coastalDrop() <= 0.0
            && c.biome() != BiomeKind.VOLCANIC_CALDERA
            && c.biome() != BiomeKind.YELLOWSTONE_BASIN
            && c.biome() != BiomeKind.SALT_DESERT;
    }

    private static boolean polarOpen(TerrainEngine.Column c, int depth) {
        return c.seaWater()
            && !c.river()
            && !c.lake()
            && !c.waterfall()
            && c.waterLevel() - c.height() >= depth
            && c.riverInfluence() < 0.025
            && c.lakeInfluence() < 0.035
            && c.coastalDrop() <= 0.0;
    }

    private static boolean floe(long seed, int x, int z, int cellSize, double warp, double maxRadius) {
        double wx = x + warp * TerrainNoise.simplex(seed + 317L, x, z, 2.8 * cellSize);
        double wz = z + warp * TerrainNoise.simplex(seed + 331L, x, z, 2.6 * cellSize);
        int gx = (int)Math.floor(wx / cellSize);
        int gz = (int)Math.floor(wz / cellSize);
        long bits = hash(seed, gx, gz);
        double rx = 0.42 + 0.16 * ((bits & 255L) / 255.0);
        double rz = 0.42 + 0.16 * ((bits >>> 8 & 255L) / 255.0);
        double relX = wx / cellSize - gx - rx;
        double relZ = wz / cellSize - gz - rz;
        double skew = ((bits >>> 16 & 255L) / 255.0 - 0.5) * 0.74;
        double r = (0.76 + 0.24 * ((bits >>> 24 & 255L) / 255.0)) * maxRadius;
        double a = (relX + skew * relZ) / r;
        double b = (relZ - 0.5 * skew * relX) / (r * 0.72);
        double dist = a * a + b * b;
        if (dist > 1.21) {
            return false;
        } else {
            return dist < 0.76 ? true : dist < 0.98 + 0.17 * TerrainNoise.simplex(seed + 419L, x, z, cellSize * 0.19);
        }
    }

    public static void place(ChunkAccess chunk, TerrainEngine terrain, long seed, List<BoundingBox> protectedStructures) {
        boolean freshwater = terrain.settings().regionalIdentityEnabled();
        boolean polar = terrain.settings().oceanReworkEnabled();
        boolean v4 = terrain.settings().isV4OrLater();
        if (freshwater || polar) {
            int x0 = chunk.getPos().getMinBlockX();
            int z0 = chunk.getPos().getMinBlockZ();
            MutableBlockPos pos = new MutableBlockPos();

            for (int dz = 0; dz < 16; dz++) {
                for (int dx = 0; dx < 16; dx++) {
                    int x = x0 + dx;
                    int z = z0 + dz;
                    TerrainEngine.Column c = terrain.sample(x, z);
                    boolean coldLake = freshwater && c.lake() && c.temperature() < -0.67;
                    // In v4+, cover ALL cold/frozen sea water (including shallow nearshore depth 1..20 and glacial fjord mouths)
                    // so vanilla freeze_top_layer sheet ice along beaches is actively cleared back to open water AND fjord brash spawns!
                    boolean polarSea = polar && c.seaWater() && (v4
                        ? (c.biome() == BiomeKind.FROZEN_OCEAN
                            || c.biome() == BiomeKind.COLD_OCEAN
                            || c.biome() == BiomeKind.DEEP_COLD_OCEAN
                            || c.temperature() < -0.18
                            || terrain.glacialFjordBrashAt(x, z) > 0.14)
                        : (c.biome() == BiomeKind.FROZEN_OCEAN && polarOpen(c, 21)));
                    if (coldLake || polarSea) {
                        int y = c.waterLevel();
                        if (y > c.height() && y > chunk.getMinY() && y + 2 < chunk.getMaxY()) {
                            BlockState base = chunk.getBlockState(pos.set(x, y, z));
                            BlockState above = chunk.getBlockState(pos.set(x, y + 1, z));
                            if ((above.isAir() || above.is(Blocks.SNOW))
                                && !RegionalGroundCover.protectedBy(protectedStructures, x, y, z)) {
                                FloeSample floe = sampleFloe(terrain, seed, x, z, c);
                                if (floe.frozen()) {
                                    if (base.is(Blocks.WATER) || base.is(Blocks.ICE)) {
                                        if (floe.freeboard() > 0) {
                                            // Raised tabular pack ice: packed ice deck at sea level + snow block top
                                            chunk.setBlockState(pos.set(x, y, z), Blocks.PACKED_ICE.defaultBlockState());
                                            chunk.setBlockState(pos.set(x, y + 1, z), floe.surfaceBlock());
                                        } else {
                                            chunk.setBlockState(pos.set(x, y, z), floe.surfaceBlock());
                                            if (above.is(Blocks.SNOW)) {
                                                chunk.setBlockState(pos.set(x, y + 1, z), Blocks.AIR.defaultBlockState());
                                            }
                                        }
                                        // Submerged pack-ice keel beneath thick tabular floes
                                        int maxKeel = Math.min(floe.keelDepth(), y - c.height() - 1);
                                        for (int k = 1; k <= maxKeel; k++) {
                                            BlockState keelBlock = k >= 2
                                                ? Blocks.BLUE_ICE.defaultBlockState()
                                                : Blocks.PACKED_ICE.defaultBlockState();
                                            chunk.setBlockState(pos.set(x, y - k, z), keelBlock);
                                        }
                                    }
                                } else if (polarSea && base.is(Blocks.ICE)) {
                                    // Clear solid vanilla freeze_top_layer ice (and any snow cap on it) along beaches & between open-sea floes
                                    // so actual chunks match DH/Voxy/SGVK LODs and keep coastal waters ice-free.
                                    chunk.setBlockState(pos.set(x, y, z), Blocks.WATER.defaultBlockState());
                                    if (above.is(Blocks.SNOW)) {
                                        chunk.setBlockState(pos.set(x, y + 1, z), Blocks.AIR.defaultBlockState());
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    private static double smoother(double a, double b, double x) {
        double t = Math.clamp((x - a) / (b - a), 0.0, 1.0);
        return t * t * t * (t * (t * 6.0 - 15.0) + 10.0);
    }

    private static double lerp(double a, double b, double t) {
        return a + (b - a) * t;
    }

    private static long hash(long seed, int x, int z) {
        long h = seed ^ x * -7046029254386353131L ^ z * 7146057691288625177L;
        h = (h ^ h >>> 30) * -4658895280553007687L;
        h = (h ^ h >>> 27) * -7723592293110705685L;
        return h ^ h >>> 31;
    }

    public enum Kind {
        NONE,
        LAKE,
        POLAR;
    }
}
