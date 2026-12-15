package dev.stratafront.terrain;

import java.util.Arrays;
import java.util.Objects;

import static dev.stratafront.terrain.TerrainNoise.*;

/**
 * Pure stateless upstream rock-outcrop prospecting along topological drainage networks (P1.4).
 *
 * <p>Classifies world-space exposed building-rock stratigraphy via {@link RockStrata} without
 * altering ore generation, introducing diamond clues, or loading neighbor chunks. Outcrop
 * signatures accumulate upstream-to-downstream along the D8 drainage graph with exponential
 * reach attenuation ({@link #LAMBDA_BLOCKS}) so riverbeds and riverbanks carry readable
 * lithological pebble clues of upstream terrain.
 */
public final class OreProspecting {
    /** Exponential reach attenuation length in world blocks (spec range: [150, 450]). */
    public static final double LAMBDA_BLOCKS = 250.0;

    private static final long PICK_SALT = 0x50e17a3bL;
    private static final float MIN_PRIMARY_SHARE = 0.01f;
    private static final float MIN_MINOR_SHARE = 0.005f;
    private static final double NEUTRAL_FLOOR_FACTOR = 0.28;

    private static final double[] SLOPE_SAMPLE_FRACTIONS = {0.0, 0.35, 0.70};
    private static final double[] SLOPE_SAMPLE_WEIGHTS = {0.40, 0.35, 0.25};
    private static final double[] REACH_SAMPLE_FRACTIONS = {0.20, 0.50, 0.80};
    private static final double[] REACH_SAMPLE_WEIGHTS = {0.25, 0.35, 0.40};

    private OreProspecting() {
    }

    /** Lithological pebble signature classes mapped to existing ambient pebble clutter blocks. */
    public enum PebbleClass {
        /** Default neutral river cobble ({@code RIVER_PEBBLES}). */
        MIXED,
        /** Pale diorite / pale stone outcrop upstream ({@code STONE_PEBBLES}). */
        PALE_DIORITE,
        /** Reddish granite / warm sediment / copper-prone highland outcrop upstream ({@code SANDSTONE_PEBBLES}). */
        WARM_GRANITE,
        /** Dark andesite / tuff / iron-prone dark highland outcrop upstream ({@code DEEPSLATE_PEBBLES}). */
        DARK_ANDESITE_TUFF,
        /** Mossy cobble/stone humid upland outcrop upstream ({@code MOSSY_PEBBLES}). */
        MOSSY_STONE
    }

    /**
     * Compact immutable summary of up to 3 leading upstream non-mixed lithological classes with
     * normalized shares ({@code primaryShare >= secondaryShare >= tertiaryShare >= 0}, summing to
     * {@code <= 1.0}). Any remaining share up to {@code 1.0} represents neutral {@link PebbleClass#MIXED}
     * river cobble.
     */
    public record RockMix(PebbleClass primary, float primaryShare,
                          PebbleClass secondary, float secondaryShare,
                          PebbleClass tertiary, float tertiaryShare) {
        public static final RockMix NONE = new RockMix(
            PebbleClass.MIXED, 0f,
            PebbleClass.MIXED, 0f,
            PebbleClass.MIXED, 0f
        );

        public RockMix {
            Objects.requireNonNull(primary, "primary");
            Objects.requireNonNull(secondary, "secondary");
            Objects.requireNonNull(tertiary, "tertiary");
            if (!Float.isFinite(primaryShare) || primaryShare < 0f) primaryShare = 0f;
            if (!Float.isFinite(secondaryShare) || secondaryShare < 0f) secondaryShare = 0f;
            if (!Float.isFinite(tertiaryShare) || tertiaryShare < 0f) tertiaryShare = 0f;
        }

        /**
         * Deterministically samples a pebble class from this mix using pure world coordinates
         * {@code (x, z)} so results are 100% invariant across chunk {@code 15|16} boundaries.
         */
        public PebbleClass pickPebble(long seed, int x, int z) {
            if (primaryShare <= MIN_PRIMARY_SHARE || primary == PebbleClass.MIXED) {
                return PebbleClass.MIXED;
            }
            double roll = TerrainNoise.unit(TerrainNoise.hash(seed ^ PICK_SALT, x, z));
            if (roll < primaryShare) {
                return primary;
            }
            roll -= primaryShare;
            if (secondaryShare > 0f && secondary != PebbleClass.MIXED && roll < secondaryShare) {
                return secondary;
            }
            roll -= secondaryShare;
            if (tertiaryShare > 0f && tertiary != PebbleClass.MIXED && roll < tertiaryShare) {
                return tertiary;
            }
            return PebbleClass.MIXED;
        }

        /** Returns the normalized share of {@code pebbleClass} in {@code [0, 1]}. */
        public float shareOf(PebbleClass pebbleClass) {
            Objects.requireNonNull(pebbleClass, "pebbleClass");
            if (pebbleClass == PebbleClass.MIXED) {
                return Math.max(0f, 1.0f - primaryShare - secondaryShare - tertiaryShare);
            }
            if (primary == pebbleClass) return primaryShare;
            if (secondary == pebbleClass) return secondaryShare;
            if (tertiary == pebbleClass) return tertiaryShare;
            return 0f;
        }

        public boolean isEmpty() {
            return primaryShare <= MIN_PRIMARY_SHARE || primary == PebbleClass.MIXED;
        }

        static RockMix fromBuckets(double paleDiorite, double warmGranite,
                                   double darkAndesiteTuff, double mossyStone,
                                   double neutralWeight) {
            double b0 = Math.max(0.0, paleDiorite);
            double b1 = Math.max(0.0, warmGranite);
            double b2 = Math.max(0.0, darkAndesiteTuff);
            double b3 = Math.max(0.0, mossyStone);
            double nonMixedSum = b0 + b1 + b2 + b3;
            double total = nonMixedSum + Math.max(0.0, neutralWeight);
            if (nonMixedSum <= 1e-12 || total <= 1e-12) {
                return NONE;
            }

            // Rank the 4 non-mixed buckets descending without heap allocations.
            PebbleClass c0 = PebbleClass.PALE_DIORITE;
            PebbleClass c1 = PebbleClass.WARM_GRANITE;
            PebbleClass c2 = PebbleClass.DARK_ANDESITE_TUFF;
            PebbleClass c3 = PebbleClass.MOSSY_STONE;
            double w0 = b0, w1 = b1, w2 = b2, w3 = b3;

            // 4-element sorting network (descending; ties keep stable enum order).
            if (w1 > w0) { double tw = w0; w0 = w1; w1 = tw; PebbleClass tc = c0; c0 = c1; c1 = tc; }
            if (w3 > w2) { double tw = w2; w2 = w3; w3 = tw; PebbleClass tc = c2; c2 = c3; c3 = tc; }
            if (w2 > w0) { double tw = w0; w0 = w2; w2 = tw; PebbleClass tc = c0; c0 = c2; c2 = tc; }
            if (w3 > w1) { double tw = w1; w1 = w3; w3 = tw; PebbleClass tc = c1; c1 = c3; c3 = tc; }
            if (w2 > w1) { double tw = w1; w1 = w2; w2 = tw; PebbleClass tc = c1; c1 = c2; c2 = tc; }

            float s0 = (float) (w0 / total);
            if (s0 <= MIN_PRIMARY_SHARE) {
                return NONE;
            }
            float s1 = (float) (w1 / total);
            float s2 = (float) (w2 / total);
            if (s1 <= MIN_MINOR_SHARE) {
                c1 = PebbleClass.MIXED;
                s1 = 0f;
                c2 = PebbleClass.MIXED;
                s2 = 0f;
            } else if (s2 <= MIN_MINOR_SHARE) {
                c2 = PebbleClass.MIXED;
                s2 = 0f;
            }

            float sum = s0 + s1 + s2;
            if (sum > 1.0f) {
                float inv = 1.0f / sum;
                s0 *= inv;
                s1 *= inv;
                s2 *= inv;
            }
            return new RockMix(c0, s0, c1, s1, c2, s2);
        }
    }

    /**
     * Classifies the world-space stratigraphic outcrop at {@code (worldX, surfaceY, worldZ)} using
     * {@link RockStrata} directly (pure world coordinates, zero chunk dependency).
     */
    public static PebbleClass classifyOutcrop(long seed, double worldX, double surfaceY,
                                              double worldZ, double strataThickness) {
        double thickness = clamp(strataThickness, 8.0, 200.0);
        double offset = RockStrata.strataOffset(seed, worldX, worldZ);
        double mineral = RockStrata.mineral(seed, worldX, worldZ);
        double fold = RockStrata.fold(seed, worldX, worldZ);
        int stratum = (int) Math.floor(RockStrata.foldedLevel(surfaceY, offset, mineral, fold) / thickness - 0.5);
        return mapRock(RockStrata.stratumRock(seed, stratum));
    }

    static PebbleClass mapRock(Rock rock) {
        return switch (rock) {
            case DIORITE, CALCITE -> PebbleClass.PALE_DIORITE;
            case GRANITE, TERRACOTTA, SANDSTONE, RED_SANDSTONE -> PebbleClass.WARM_GRANITE;
            case ANDESITE, TUFF, DEEPSLATE -> PebbleClass.DARK_ANDESITE_TUFF;
            case COBBLESTONE -> PebbleClass.MOSSY_STONE;
            case STONE -> PebbleClass.MIXED;
        };
    }

    /**
     * Propagates exposed building-rock outcrop signatures upstream-to-downstream along the
     * topological D8 drainage order with exponential reach attenuation ({@link #LAMBDA_BLOCKS}).
     */
    public static RockMix[] propagate(Island island, TerrainSettings settings, double scale,
                                      double[] gridX, double[] gridZ, double[] raw, double[] flow,
                                      int[] downstream, int[] order, int visited, RiverReach[] segments) {
        int cells = raw.length;
        RockMix[] result = new RockMix[cells];
        Arrays.fill(result, RockMix.NONE);
        if (cells == 0 || visited <= 0) {
            return result;
        }

        long seed = island.worldSeed;
        double strataThickness = clamp(settings.option(WorldOption.STRATA_THICKNESS), 8.0, 200.0);
        double[] localFlow = recoverLocalFlow(flow, downstream, order, visited);

        double[] pale = new double[cells];
        double[] warm = new double[cells];
        double[] dark = new double[cells];
        double[] mossy = new double[cells];
        double[] mixed = new double[cells];

        for (int k = visited - 1; k >= 0; k--) {
            int c = order[k];
            int drain = downstream[c];
            double cellFlow = Double.isFinite(flow[c]) ? Math.max(0.0, flow[c]) : 0.0;
            double discharge = Math.sqrt(Math.max(1.0, cellFlow));
            double localInc = Math.max(0.15, localFlow[c]);

            double reachLen = 0.0;
            if (drain >= 0) {
                reachLen = Math.hypot(gridX[c] - gridX[drain], gridZ[c] - gridZ[drain]) * scale;
            }

            if (raw[c] > TerrainEngine.SEA_LEVEL && drain >= 0) {
                RiverReach reach = segments != null ? segments[c] : null;
                if (reach != null) {
                    // For routed river reaches, sample actual riverbank bedrock and immediate valley walls
                    // along the real reach curve so pebbles forecast what the player sees walking upstream.
                    double t0 = reach.start();
                    double w0 = reach.water(t0);
                    if (w0 > TerrainEngine.SEA_LEVEL) {
                        double corridorBase = discharge * (0.45 + localInc);
                        for (int s = 0; s < REACH_SAMPLE_FRACTIONS.length; s++) {
                            double t = lerp(t0, 1.0, REACH_SAMPLE_FRACTIONS[s]);
                            double wy = reach.water(t);
                            if (wy <= TerrainEngine.SEA_LEVEL) continue;
                            double rx = reach.x(t);
                            double rz = reach.z(t);
                            double rdx = reach.directionX(t);
                            double rdz = reach.directionZ(t);
                            double dLen = Math.max(1e-6, Math.hypot(rdx, rdz));
                            double nx = -rdz / dLen;
                            double nz = rdx / dLen;

                            double rawCenter = island.height(island.originX + rx, island.originZ + rz);
                            double bankIncision = Math.max(0.0, rawCenter - wy);
                            double bankWeight = 0.25 + 0.75 * smoother(3.0, 24.0, bankIncision);
                            double cwx = (island.originX + rx - TerrainEngine.ORIGIN_X) * scale;
                            double cwz = (island.originZ + rz - TerrainEngine.ORIGIN_Z) * scale;
                            double stepW = corridorBase * REACH_SAMPLE_WEIGHTS[s];
                            addBucket(classifyOutcrop(seed, cwx, wy + 2.0, cwz, strataThickness),
                                stepW * bankWeight, c, pale, warm, dark, mossy, mixed);

                            for (double latBlocks : new double[]{36.0, 96.0}) {
                                double latIsland = latBlocks / scale;
                                for (int side = -1; side <= 1; side += 2) {
                                    double fx = rx + side * nx * latIsland;
                                    double fz = rz + side * nz * latIsland;
                                    double fy = island.height(island.originX + fx, island.originZ + fz);
                                    if (fy <= TerrainEngine.SEA_LEVEL) continue;
                                    double flankSlope = Math.max(0.0, (fy - wy) / latBlocks);
                                    double flankWeight = smoother(0.08, 0.45, flankSlope);
                                    if (flankWeight <= 1e-6) continue;
                                    double fwx = (island.originX + fx - TerrainEngine.ORIGIN_X) * scale;
                                    double fwz = (island.originZ + fz - TerrainEngine.ORIGIN_Z) * scale;
                                    addBucket(classifyOutcrop(seed, fwx, fy, fwz, strataThickness),
                                        stepW * flankWeight, c, pale, warm, dark, mossy, mixed);
                                }
                            }
                        }
                    }
                } else {
                    double localSlope = Math.max(0.0, (raw[c] - raw[drain]) / Math.max(1.0, reachLen));
                    double outcropArea = smoother(0.10, 0.55, localSlope) * localInc;
                    if (outcropArea > 1e-6) {
                        double hillWeight = discharge * outcropArea * 0.55;
                        for (int s = 0; s < SLOPE_SAMPLE_FRACTIONS.length; s++) {
                            double frac = SLOPE_SAMPLE_FRACTIONS[s];
                            double lx = lerp(gridX[c], gridX[drain], frac);
                            double lz = lerp(gridZ[c], gridZ[drain], frac);
                            double sy = lerp(raw[c], raw[drain], frac);
                            if (sy <= TerrainEngine.SEA_LEVEL) continue;
                            double wx = (island.originX + lx - TerrainEngine.ORIGIN_X) * scale;
                            double wz = (island.originZ + lz - TerrainEngine.ORIGIN_Z) * scale;
                            addBucket(classifyOutcrop(seed, wx, sy, wz, strataThickness),
                                hillWeight * SLOPE_SAMPLE_WEIGHTS[s], c, pale, warm, dark, mossy, mixed);
                        }
                    }
                }
            }

            double neutralFloor = NEUTRAL_FLOOR_FACTOR * discharge;
            result[c] = RockMix.fromBuckets(pale[c], warm[c], dark[c], mossy[c], mixed[c] + neutralFloor);

            if (drain >= 0) {
                double atten = Math.exp(-reachLen / LAMBDA_BLOCKS);
                pale[drain] += pale[c] * atten;
                warm[drain] += warm[c] * atten;
                dark[drain] += dark[c] * atten;
                mossy[drain] += mossy[c] * atten;
                mixed[drain] += mixed[c] * atten;
            }
        }

        return result;
    }

    /**
     * Pure synthetic propagation solver using explicit per-cell outcrop classes for deterministic
     * unit testing of exponential decay, confluence mixing, and share normalization.
     */
    static RockMix[] propagateSynthetic(double[] gridX, double[] gridZ, double[] raw, double[] flow,
                                        int[] downstream, int[] order, int visited, double scale,
                                        PebbleClass[] cellRock) {
        int cells = raw.length;
        RockMix[] result = new RockMix[cells];
        Arrays.fill(result, RockMix.NONE);
        if (cells == 0 || visited <= 0) {
            return result;
        }

        double[] localFlow = recoverLocalFlow(flow, downstream, order, visited);
        double[] pale = new double[cells];
        double[] warm = new double[cells];
        double[] dark = new double[cells];
        double[] mossy = new double[cells];
        double[] mixed = new double[cells];

        for (int k = visited - 1; k >= 0; k--) {
            int c = order[k];
            int drain = downstream[c];
            double cellFlow = Double.isFinite(flow[c]) ? Math.max(0.0, flow[c]) : 0.0;
            double discharge = Math.sqrt(Math.max(1.0, cellFlow));
            double localInc = Math.max(0.15, localFlow[c]);

            double reachLen = 0.0;
            if (drain >= 0) {
                reachLen = Math.hypot(gridX[c] - gridX[drain], gridZ[c] - gridZ[drain]) * scale;
            }

            if (raw[c] > TerrainEngine.SEA_LEVEL && drain >= 0 && cellRock != null && cellRock[c] != null) {
                double localSlope = Math.max(0.0, (raw[c] - raw[drain]) / Math.max(1.0, reachLen));
                double outcropArea = smoother(0.10, 0.55, localSlope) * localInc;
                if (outcropArea > 1e-6) {
                    addBucket(cellRock[c], discharge * outcropArea, c, pale, warm, dark, mossy, mixed);
                }
            }

            double neutralFloor = NEUTRAL_FLOOR_FACTOR * discharge;
            result[c] = RockMix.fromBuckets(pale[c], warm[c], dark[c], mossy[c], mixed[c] + neutralFloor);

            if (drain >= 0) {
                double atten = Math.exp(-reachLen / LAMBDA_BLOCKS);
                pale[drain] += pale[c] * atten;
                warm[drain] += warm[c] * atten;
                dark[drain] += dark[c] * atten;
                mossy[drain] += mossy[c] * atten;
                mixed[drain] += mixed[c] * atten;
            }
        }

        return result;
    }

    private static double[] recoverLocalFlow(double[] flow, int[] downstream, int[] order, int visited) {
        double[] local = flow.clone();
        for (int k = 0; k < visited; k++) {
            int c = order[k];
            int d = downstream[c];
            if (d >= 0) {
                local[d] -= flow[c];
            }
        }
        return local;
    }

    private static void addBucket(PebbleClass pebbleClass, double weight, int cell,
                                  double[] pale, double[] warm, double[] dark,
                                  double[] mossy, double[] mixed) {
        if (weight <= 0.0) return;
        switch (pebbleClass) {
            case PALE_DIORITE -> pale[cell] += weight;
            case WARM_GRANITE -> warm[cell] += weight;
            case DARK_ANDESITE_TUFF -> dark[cell] += weight;
            case MOSSY_STONE -> mossy[cell] += weight;
            case MIXED -> mixed[cell] += weight;
        }
    }
}
