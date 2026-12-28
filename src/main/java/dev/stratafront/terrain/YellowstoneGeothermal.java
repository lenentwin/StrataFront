package dev.stratafront.terrain;

/**
 * Deterministic pure-(x, z) geothermal micro-landforms inside {@link BiomeKind#YELLOWSTONE_BASIN} (v4+):
 * <ul>
 *   <li><b>Grand Prismatic Hot Springs:</b> watertight turquoise-cyan pools with deep magma steam vents and concentric
 *       thermophilic rings (sulfur yellow -&gt; burnt orange/amber -&gt; white layered travertine/calcite sinter).</li>
 *   <li><b>Steaming Geyser Cones:</b> sculpted travertine/calcite/tuff sinter chimneys capped with a glowing magma vent
 *       that triggers periodic tall steam eruptions on the client.</li>
 * </ul>
 */
public final class YellowstoneGeothermal {
    public static final int MAT_NONE = 0;
    public static final int MAT_POOL_DEEP = 1;
    public static final int MAT_POOL_VENT = 2;
    public static final int MAT_POOL_YELLOW = 3;
    public static final int MAT_RING_ORANGE = 4;
    public static final int MAT_SINTER = 5;
    public static final int MAT_GEYSER_CONE = 6;
    public static final int MAT_GEYSER_VENT = 7;

    private static final int CELL = 72;

    public record Sample(
        double influence,
        double surfaceY,
        int waterY,
        boolean lake,
        int materialCode,
        boolean suppressTrees
    ) {
        public static final Sample NONE = new Sample(0.0, Double.NaN, TerrainEngine.NO_WATER, false, MAT_NONE, false);

        public boolean present() {
            return this.influence > 0.0;
        }
    }

    private YellowstoneGeothermal() {
    }

    @FunctionalInterface
    interface ZoneCheck {
        boolean inside(int blockX, int blockZ);
    }

    public static Sample sample(long seed, Island island, double scale, int x, int z, double raw, double slope) {
        return sample(seed, island, null, null, scale, x, z, raw, slope);
    }

    static Sample sample(long seed, Island island, Drainage drainage, double scale, int x, int z, double raw, double slope) {
        return sample(seed, island, drainage, null, scale, x, z, raw, slope);
    }

    static Sample sample(
        long seed,
        Island island,
        Drainage drainage,
        ZoneCheck zoneCheck,
        double scale,
        int x,
        int z,
        double raw,
        double slope
    ) {
        int gx = Math.floorDiv(x, CELL);
        int gz = Math.floorDiv(z, CELL);

        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                int cxCell = gx + dx;
                int czCell = gz + dz;
                long salt = TerrainNoise.hash(seed ^ 0x59454C4C4F57L, cxCell, czCell);
                double roll = TerrainNoise.unit(TerrainNoise.mix(salt + 1L));
                if (roll > 0.78) {
                    continue;
                }
                int centerX = cxCell * CELL + 24 + (int) Math.floor(TerrainNoise.unit(TerrainNoise.mix(salt + 3L)) * (CELL - 48));
                int centerZ = czCell * CELL + 24 + (int) Math.floor(TerrainNoise.unit(TerrainNoise.mix(salt + 5L)) * (CELL - 48));
                double ldx = x - centerX;
                double ldz = z - centerZ;
                if (Math.abs(ldx) > 24.0 || Math.abs(ldz) > 24.0) {
                    continue;
                }

                // Verify the cell center is far from Natural Wonders, carved river valleys, lakes, biome borders, and coastal drops
                double csx = centerX / scale + 6500.0;
                double csz = centerZ / scale + 10400.0;
                if (island.inlandAt(csx, csz) < 0.14 || island.hasWonderNear(csx, csz, 28.0)) {
                    continue;
                }
                if (zoneCheck != null && !zoneCheck.inside(centerX, centerZ)) {
                    continue;
                }
                double cRaw = island.height(csx, csz);
                if (cRaw < 84.0 || cRaw > 228.0) {
                    continue;
                }
                if (drainage != null && (drainage.scenicClearance(csx, csz) < 0.99 || drainage.isNearLake(csx, csz, cRaw))) {
                    continue;
                }

                if (roll < 0.48) {
                    double step = 21.0 / scale;
                    double diag = step * 0.7071067811865476;
                    int diagBlocks = 15;
                    if (zoneCheck != null
                        && (!zoneCheck.inside(centerX + 21, centerZ)
                            || !zoneCheck.inside(centerX - 21, centerZ)
                            || !zoneCheck.inside(centerX, centerZ + 21)
                            || !zoneCheck.inside(centerX, centerZ - 21)
                            || !zoneCheck.inside(centerX + diagBlocks, centerZ + diagBlocks)
                            || !zoneCheck.inside(centerX + diagBlocks, centerZ - diagBlocks)
                            || !zoneCheck.inside(centerX - diagBlocks, centerZ + diagBlocks)
                            || !zoneCheck.inside(centerX - diagBlocks, centerZ - diagBlocks))) {
                        continue;
                    }
                    if (island.inlandAt(csx + step, csz) < 0.12
                        || island.inlandAt(csx - step, csz) < 0.12
                        || island.inlandAt(csx, csz + step) < 0.12
                        || island.inlandAt(csx, csz - step) < 0.12
                        || island.inlandAt(csx + diag, csz + diag) < 0.12
                        || island.inlandAt(csx + diag, csz - diag) < 0.12
                        || island.inlandAt(csx - diag, csz + diag) < 0.12
                        || island.inlandAt(csx - diag, csz - diag) < 0.12) {
                        continue;
                    }
                    double hE = island.height(csx + step, csz);
                    double hW = island.height(csx - step, csz);
                    double hS = island.height(csx, csz + step);
                    double hN = island.height(csx, csz - step);
                    double hNE = island.height(csx + diag, csz - diag);
                    double hNW = island.height(csx - diag, csz - diag);
                    double hSE = island.height(csx + diag, csz + diag);
                    double hSW = island.height(csx - diag, csz + diag);
                    if (drainage != null
                        && (drainage.isNearLake(csx + step, csz, hE)
                            || drainage.isNearLake(csx - step, csz, hW)
                            || drainage.isNearLake(csx, csz + step, hS)
                            || drainage.isNearLake(csx, csz - step, hN)
                            || drainage.isNearLake(csx + diag, csz - diag, hNE)
                            || drainage.isNearLake(csx - diag, csz - diag, hNW)
                            || drainage.isNearLake(csx + diag, csz + diag, hSE)
                            || drainage.isNearLake(csx - diag, csz + diag, hSW))) {
                        continue;
                    }
                    double minRim = Math.min(cRaw, Math.min(Math.min(Math.min(hE, hW), Math.min(hS, hN)),
                        Math.min(Math.min(hNE, hNW), Math.min(hSE, hSW))));
                    double maxRim = Math.max(cRaw, Math.max(Math.max(Math.max(hE, hW), Math.max(hS, hN)),
                        Math.max(Math.max(hNE, hNW), Math.max(hSE, hSW))));
                    if (minRim < 83.0 || maxRim > 230.0 || maxRim - minRim > 7.5) {
                        continue;
                    }
                    Sample spring = sampleHotSpring(salt, ldx, ldz, raw, minRim);
                    if (spring.present()) {
                        return spring;
                    }
                } else {
                    if (Math.abs(ldx) > 13.0 || Math.abs(ldz) > 13.0) {
                        continue;
                    }
                    if (zoneCheck != null
                        && (!zoneCheck.inside(centerX + 11, centerZ)
                            || !zoneCheck.inside(centerX - 11, centerZ)
                            || !zoneCheck.inside(centerX, centerZ + 11)
                            || !zoneCheck.inside(centerX, centerZ - 11)
                            || !zoneCheck.inside(centerX + 8, centerZ + 8)
                            || !zoneCheck.inside(centerX + 8, centerZ - 8)
                            || !zoneCheck.inside(centerX - 8, centerZ + 8)
                            || !zoneCheck.inside(centerX - 8, centerZ - 8))) {
                        continue;
                    }
                    double step = 10.0 / scale;
                    double diag = step * 0.7071067811865476;
                    if (island.inlandAt(csx + step, csz) < 0.12
                        || island.inlandAt(csx - step, csz) < 0.12
                        || island.inlandAt(csx, csz + step) < 0.12
                        || island.inlandAt(csx, csz - step) < 0.12) {
                        continue;
                    }
                    double hE = island.height(csx + step, csz);
                    double hW = island.height(csx - step, csz);
                    double hS = island.height(csx, csz + step);
                    double hN = island.height(csx, csz - step);
                    double hNE = island.height(csx + diag, csz - diag);
                    double hNW = island.height(csx - diag, csz - diag);
                    double hSE = island.height(csx + diag, csz + diag);
                    double hSW = island.height(csx - diag, csz + diag);
                    if (drainage != null
                        && (drainage.isNearLake(csx + step, csz, hE)
                            || drainage.isNearLake(csx - step, csz, hW)
                            || drainage.isNearLake(csx, csz + step, hS)
                            || drainage.isNearLake(csx, csz - step, hN)
                            || drainage.isNearLake(csx + diag, csz - diag, hNE)
                            || drainage.isNearLake(csx - diag, csz - diag, hNW)
                            || drainage.isNearLake(csx + diag, csz + diag, hSE)
                            || drainage.isNearLake(csx - diag, csz + diag, hSW))) {
                        continue;
                    }
                    double maxDiff = Math.max(
                        Math.max(Math.abs(hE - cRaw), Math.abs(hW - cRaw)),
                        Math.max(Math.abs(hS - cRaw), Math.abs(hN - cRaw))
                    );
                    if (maxDiff > 5.0) {
                        continue;
                    }
                    Sample geyser = sampleGeyserCone(salt, ldx, ldz, raw, cRaw);
                    if (geyser.present()) {
                        return geyser;
                    }
                }
            }
        }
        return Sample.NONE;
    }

    private static Sample sampleHotSpring(long salt, double dx, double dz, double raw, double minRimRaw) {
        double rx = TerrainNoise.lerp(9.5, 14.5, TerrainNoise.unit(TerrainNoise.mix(salt + 11L)));
        double rz = rx * TerrainNoise.lerp(0.74, 1.0, TerrainNoise.unit(TerrainNoise.mix(salt + 13L)));
        double ang = TerrainNoise.unit(TerrainNoise.mix(salt + 17L)) * Math.PI * 2.0;
        double cos = Math.cos(ang);
        double sin = Math.sin(ang);
        double u = dx * cos + dz * sin;
        double v = -dx * sin + dz * cos;
        double warp = 0.14 * TerrainNoise.simplex(salt + 19L, u, v, 11.0);
        double r = Math.hypot(u / rx, v / rz) + warp;
        if (r >= 1.32) {
            return Sample.NONE;
        }

        // Strictly recessed below the lowest surrounding perimeter point -> guaranteed watertight & zero cliff pedestals
        int poolY = Math.max(66, (int) Math.floor(minRimRaw) - 1);

        if (r < 0.82) {
            // Watertight turquoise thermal spring bowl (deep sapphire core -> golden-yellow shelf)
            double depthFactor = 1.0 - TerrainNoise.smoother(0.18, 0.80, r);
            double bed = poolY - 1.0 - depthFactor * 4.5;
            boolean vent = r < 0.24 && TerrainNoise.simplex(salt + 23L, dx, dz, 4.5) > 0.20;
            int mat = vent ? MAT_POOL_VENT : (r < 0.62 ? MAT_POOL_DEEP : MAT_POOL_YELLOW);
            return new Sample(1.0, bed, poolY, true, mat, true);
        }

        if (r < 1.14) {
            // Guaranteed watertight mineral rim (>= poolY + 1) that blends gently into upslope banks
            double rimTarget = Math.max(poolY + 1.0, TerrainNoise.lerp(poolY + 1.2, raw, 0.35));
            int mat = r < 0.98 ? MAT_RING_ORANGE : MAT_SINTER;
            return new Sample(1.0, rimTarget, TerrainEngine.NO_WATER, false, mat, true);
        }

        // Smooth sinter skirt blending back into meadow terrain (C0 continuous with r=1.14 rimTarget)
        double skirt = 1.0 - TerrainNoise.smoother(1.14, 1.32, r);
        double rimTarget = Math.max(poolY + 1.0, TerrainNoise.lerp(poolY + 1.2, raw, 0.35));
        double outY = TerrainNoise.lerp(raw, rimTarget, skirt);
        return new Sample(skirt, outY, TerrainEngine.NO_WATER, false, r < 1.22 ? MAT_SINTER : MAT_NONE, r < 1.20);
    }

    private static Sample sampleGeyserCone(long salt, double dx, double dz, double raw, double centerRaw) {
        double radius = TerrainNoise.lerp(5.5, 8.5, TerrainNoise.unit(TerrainNoise.mix(salt + 31L)));
        double dist = Math.hypot(dx, dz);
        double r = dist / radius;
        if (r >= 1.35) {
            return Sample.NONE;
        }

        int baseY = Math.max(66, (int) Math.floor(centerRaw));
        double coneHeight = TerrainNoise.lerp(3.2, 5.4, TerrainNoise.unit(TerrainNoise.mix(salt + 37L)));
        if (dist <= 1.05) {
            // Steaming central vent throat (MAGMA_BLOCK over travertine/tuff -> triggers periodic geyser eruptions!)
            double ventY = Math.floor(baseY + coneHeight - 1.0);
            return new Sample(1.0, ventY, TerrainEngine.NO_WATER, false, MAT_GEYSER_VENT, true);
        }
        if (r < 1.0) {
            double profile = 1.0 - TerrainNoise.smoother(0.14, 1.0, r);
            double rough = 0.35 * TerrainNoise.simplex(salt + 41L, dx, dz, 3.5);
            double coneY = baseY + coneHeight * Math.pow(profile, 1.25) + rough;
            return new Sample(1.0, Math.max(raw, coneY), TerrainEngine.NO_WATER, false, MAT_GEYSER_CONE, true);
        }

        // Sinter runoff apron around the geyser cone
        double skirt = 1.0 - TerrainNoise.smoother(1.0, 1.35, r);
        double outY = TerrainNoise.lerp(raw, Math.max(raw, baseY + 0.4), skirt);
        return new Sample(skirt, outY, TerrainEngine.NO_WATER, false, r < 1.22 ? MAT_SINTER : MAT_NONE, true);
    }
}
