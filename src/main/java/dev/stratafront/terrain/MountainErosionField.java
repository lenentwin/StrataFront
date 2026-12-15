package dev.stratafront.terrain;

import java.util.Arrays;

import static dev.stratafront.terrain.TerrainNoise.*;

/**
 * Continent-scale geomorphological mountain erosion solver computed once per {@link Island}
 * ({@code 15,360 x 15,360} internal units) and sampled lock-free across all chunk threads.
 *
 * <p>Replaces smooth extruded 1D ridge ribbons with true tectonic + fluvial + thermal + glacial
 * alpine geomorphology:
 * <ol>
 *   <li><b>Tectonic Massif Uplift:</b> breaks ridge belts into irregular multi-peak massifs using
 *       Musgrave ridged multifractal + domain warping + geological province asymmetry (Alpine horns,
 *       Dolomite/Cuesta dipping escarpments, eroded folded massifs).</li>
 *   <li><b>Stream-Power Fluvial Erosion (Braun &amp; Willett):</b> iterative steepest-descent drainage
 *       accumulation and bedrock-weighted incision carves genuine dendritic (tree-branching) valleys
 *       and razor-sharp interconnecting arêtes &amp; spurs.</li>
 *   <li><b>Thermal / Talus Relaxation:</b> over-steepened slopes relax downhill above the critical
 *       angle of repose, building concave talus aprons at cliff bases while sharpening summits.</li>
 *   <li><b>Glacial Cirque Carving:</b> high-altitude amphitheaters cut back-to-back into summits to
 *       sculpt Matterhorn-like pyramidal horns.</li>
 * </ol>
 */
final class MountainErosionField {
    static final int GRID = 384;
    private static final double CELL = (double) Island.SIZE / (GRID - 1);
    private static final double INV_CELL = 1.0 / CELL;
    private static final int TOTAL = GRID * GRID;

    // 8-connected D8 neighbor offsets and inverse distances (in grid units)
    private static final int[] DX = {-1, 0, 1, -1, 1, -1, 0, 1};
    private static final int[] DZ = {-1, -1, -1, 0, 0, 1, 1, 1};
    private static final double[] INV_DIST = {
        0.7071067811865475, 1.0, 0.7071067811865475,
        1.0,                     1.0,
        0.7071067811865475, 1.0, 0.7071067811865475
    };

    private final double originX;
    private final double originZ;
    private final float[] height;
    private final float[] incision;
    private final boolean empty;

    interface UpliftSampler {
        /**
         * Evaluates raw tectonic mountain uplift (in blocks above apron, >= 0), rock hardness [0..1],
         * and alpine/cuesta province weight [0..1] at world-internal coordinates {@code (x, z)}.
         * Writes {@code out[0] = rawRange}, {@code out[1] = rockHardness}, {@code out[2] = alpineWeight}.
         */
        void sample(double x, double z, double[] out);
    }

    MountainErosionField(long seed, double originX, double originZ, double erosionStrength,
                         double peakSharpness, double scale, UpliftSampler sampler) {
        this(seed, originX, originZ, erosionStrength, peakSharpness, scale, sampler, false);
    }

    MountainErosionField(long seed, double originX, double originZ, double erosionStrength,
                         double peakSharpness, double scale, UpliftSampler sampler,
                         boolean topologicalDrainage) {
        this.originX = originX;
        this.originZ = originZ;

        float[] h = new float[TOTAL];
        float[] initH = new float[TOTAL];
        float[] hardness = new float[TOTAL];
        float[] alpine = new float[TOTAL];
        float[] inc = new float[TOTAL];
        double[] tmp = new double[3];

        int activeCount = 0;
        double maxInit = 0.0;

        // 1) Sample tectonic massif uplift across the island grid (keep 2-cell border pinned to 0)
        for (int gz = 2; gz < GRID - 2; gz++) {
            double wz = originZ + gz * CELL;
            int row = gz * GRID;
            for (int gx = 2; gx < GRID - 2; gx++) {
                double wx = originX + gx * CELL;
                sampler.sample(wx, wz, tmp);
                double u = tmp[0];
                if (u > 0.25) {
                    int idx = row + gx;
                    h[idx] = (float) u;
                    initH[idx] = (float) u;
                    hardness[idx] = (float) clamp(tmp[1], 0.15, 1.0);
                    alpine[idx] = (float) clamp(tmp[2], 0.0, 1.0);
                    if (u > maxInit) maxInit = u;
                    activeCount++;
                }
            }
        }

        if (activeCount < 16 || maxInit < 8.0) {
            this.height = h;
            this.incision = inc;
            this.empty = true;
            return;
        }
        this.empty = false;

        // Build compact list of active cells (mountains + 2-cell piedmont halo for talus aprons)
        boolean[] inRegion = new boolean[TOTAL];
        for (int gz = 2; gz < GRID - 2; gz++) {
            int row = gz * GRID;
            for (int gx = 2; gx < GRID - 2; gx++) {
                if (initH[row + gx] > 0.25f) {
                    for (int dz = -2; dz <= 2; dz++) {
                        int nr = (gz + dz) * GRID;
                        for (int dx = -2; dx <= 2; dx++) {
                            int nx = gx + dx;
                            if (nx >= 2 && nx < GRID - 2 && gz + dz >= 2 && gz + dz < GRID - 2) {
                                inRegion[nr + nx] = true;
                            }
                        }
                    }
                }
            }
        }
        int regionCount = 0;
        for (int i = 0; i < TOTAL; i++) {
            if (inRegion[i]) regionCount++;
        }
        int[] active = new int[regionCount];
        int ptr = 0;
        for (int i = 0; i < TOTAL; i++) {
            if (inRegion[i]) active[ptr++] = i;
        }

        // Precompute subtle per-cell directional bias to eliminate 45/90-degree D8 grid bias
        float[] flowJitter = new float[TOTAL];
        for (int k = 0; k < regionCount; k++) {
            int idx = active[k];
            int gx = idx % GRID;
            int gz = idx / GRID;
            flowJitter[idx] = (float) (0.86 + 0.28 * unit(hash(seed ^ 0x51A7E1L, gx, gz)));
        }

        int[] receiver = new int[TOTAL];
        float[] recvSlope = new float[TOTAL];
        float[] area = new float[TOTAL];
        float[] delta = new float[TOTAL];

        // Bucket-sort scratch for legacy v0/v1 descending height order (no boxed Integer allocations!)
        final int BUCKETS = 1024;
        int[] bucketCount = topologicalDrainage ? null : new int[BUCKETS];
        int[] bucketOffset = topologicalDrainage ? null : new int[BUCKETS];
        int[] sorted = topologicalDrainage ? null : new int[regionCount];

        // Kahn topological-queue scratch for v2+ exact D8 drainage accumulation (preallocated once outside the loop)
        int[] indegree = topologicalDrainage ? new int[TOTAL] : null;
        int[] topo = topologicalDrainage ? new int[regionCount] : null;

        double cellBlocks = CELL * Math.max(0.75, scale);
        double erosionScale = lerp(0.72, 1.38, clamp(erosionStrength, 0.0, 1.0));
        double sharpnessBoost = clamp(0.85 + 0.22 * peakSharpness, 0.55, 1.45);
        // Critical talus slope (tan(39 deg) ~= 0.81 in world blocks -> scaled per grid step)
        double talusDiffMax = cellBlocks * lerp(0.78, 1.08, clamp(0.5 + 0.2 * peakSharpness, 0.0, 1.0));

        // 2) Coupled Tectonic Uplift + Stream-Power Fluvial Erosion + Glacial Cirques (30 passes)
        final int FLUVIAL_PASSES = 30;
        for (int iter = 0; iter < FLUVIAL_PASSES; iter++) {
            double progress = (double) iter / FLUVIAL_PASSES;

            final int[] order;
            final int orderCount;
            if (topologicalDrainage) {
                // Step 1: Compute D8 steepest-descent receivers across active cells
                for (int k = 0; k < regionCount; k++) {
                    computeReceiver(active[k], h, flowJitter, receiver, recvSlope);
                }
                // Steps 2 & 3: Reset area/indegree, build in-region indegrees, drain Kahn queue in stable active[] order
                orderCount = accumulateTopological(active, regionCount, inRegion, receiver, area, indegree, topo);
                order = topo;
            } else {
                // Legacy v0/v1 O(N) bucket sort + top-down accumulation (preserved bit-identically)
                float curMax = 1.0f;
                for (int k = 0; k < regionCount; k++) {
                    float v = h[active[k]];
                    if (v > curMax) curMax = v;
                }
                float invMax = (BUCKETS - 1) / curMax;

                // O(N) counting sort descending (highest peaks first -> valleys last)
                Arrays.fill(bucketCount, 0);
                for (int k = 0; k < regionCount; k++) {
                    int idx = active[k];
                    int b = (BUCKETS - 1) - Math.min(BUCKETS - 1, Math.max(0, (int) (h[idx] * invMax)));
                    bucketCount[b]++;
                }
                int acc = 0;
                for (int b = 0; b < BUCKETS; b++) {
                    bucketOffset[b] = acc;
                    acc += bucketCount[b];
                }
                for (int k = 0; k < regionCount; k++) {
                    int idx = active[k];
                    int b = (BUCKETS - 1) - Math.min(BUCKETS - 1, Math.max(0, (int) (h[idx] * invMax)));
                    sorted[bucketOffset[b]++] = idx;
                }

                // Compute D8 steepest-descent receiver with deterministic jitter to prevent axis locking
                for (int k = 0; k < regionCount; k++) {
                    int idx = sorted[k];
                    area[idx] = 1.0f;
                    computeReceiver(idx, h, flowJitter, receiver, recvSlope);
                }

                // Top-down drainage area accumulation (high -> low)
                for (int k = 0; k < regionCount; k++) {
                    int idx = sorted[k];
                    int rec = receiver[idx];
                    if (rec >= 0) {
                        area[rec] += area[idx];
                    }
                }
                order = sorted;
                orderCount = regionCount;
            }

            // Step 4: Bottom-up Stream-Power incision + dynamic uplift + glacial cirques
            double streamK = 0.042 * erosionScale * (1.0 - 0.30 * progress);
            double upliftFrac = iter < 18 ? (0.038 * (1.0 - iter / 19.0)) : 0.0;

            for (int k = orderCount - 1; k >= 0; k--) {
                int idx = order[k];
                float hi = h[idx];
                if (hi <= 0.25f) continue;

                int rec = receiver[idx];
                double cut = 0.0;
                if (rec >= 0) {
                    double a = area[idx];
                    double slopeNorm = recvSlope[idx] / cellBlocks;
                    double hard = hardness[idx];
                    double alp = alpine[idx];
                    // Stream-power law: E = K * A^0.48 * S^1.10, modulated by rock resistance
                    double power = Math.pow(a, 0.48) * Math.pow(Math.max(0.01, slopeNorm), 1.08);
                    double erodibility = (1.32 - 0.62 * hard) * (0.78 + 0.44 * alp);
                    cut = streamK * cellBlocks * power * erodibility;

                    // Glacial cirque bowl carving near upper valley heads (small-to-medium A, high elevation)
                    if (alp > 0.25 && hi > maxInit * 0.40 && a >= 2.0 && a <= 18.0 && slopeNorm > 0.14) {
                        double cirqueFactor = (alp - 0.25) * 0.018 * cellBlocks * Math.sqrt(a) * (1.15 - 0.45 * hard);
                        cut += cirqueFactor;
                    }

                    // Never carve below receiver's elevation (implicit stability guarantee — zero oscillation!)
                    double maxAllowedCut = (hi - h[rec]) * 0.68;
                    if (cut > maxAllowedCut) cut = maxAllowedCut;
                }

                // Dynamic tectonic uplift on original massif cores creates dramatic sharp arêtes between valleys
                double uplift = upliftFrac * initH[idx] * (0.70 + 0.30 * hardness[idx]) * sharpnessBoost;
                // Slightly suppress uplift directly inside deep active river channels so valleys stay crisp
                if (area[idx] > 10.0) {
                    uplift *= 1.0 / (1.0 + 0.14 * Math.sqrt(area[idx] - 10.0));
                }

                double nextH = Math.max(0.0, hi - cut + uplift);
                h[idx] = (float) nextH;
                if (cut > 0.0) {
                    inc[idx] += (float) cut;
                }
            }

            // Every 3 fluvial passes, run a thermal/talus creep pass to build realistic concave scree aprons
            if ((iter % 3) == 2) {
                relaxThermalTalus(active, regionCount, h, hardness, delta, talusDiffMax, 0.24);
            }
        }

        // 3) Final thermal / talus settling passes for smooth concave piedmont fans + crisp upper walls
        for (int t = 0; t < 5; t++) {
            relaxThermalTalus(active, regionCount, h, hardness, delta, talusDiffMax * 1.04, 0.24);
        }

        // 3b) Dampen isolated 1-cell grid pin-spikes (protruding above ALL 8 neighbors) while keeping continuous ridges crisp
        Arrays.fill(delta, 0.0f);
        for (int k = 0; k < regionCount; k++) {
            int idx = active[k];
            float hi = h[idx];
            if (hi <= 2.0f) continue;
            int gx = idx % GRID;
            int gz = idx / GRID;
            float maxN = 0.0f;
            float sumN = 0.0f;
            for (int d = 0; d < 8; d++) {
                float nv = h[(gz + DZ[d]) * GRID + (gx + DX[d])];
                if (nv > maxN) maxN = nv;
                sumN += nv;
            }
            float excess = hi - maxN;
            if (excess > cellBlocks * 0.45) {
                delta[idx] = (float) (maxN + cellBlocks * 0.45 + (excess - cellBlocks * 0.45) * 0.35 - hi);
            }
        }
        for (int k = 0; k < regionCount; k++) {
            int idx = active[k];
            if (delta[idx] != 0.0f) h[idx] += delta[idx];
        }

        // 4) Gentle peak-preserving height normalization so overall peak scale matches StrataFront bounds
        float finalMax = 1.0f;
        for (int k = 0; k < regionCount; k++) {
            float v = h[active[k]];
            if (v > finalMax) finalMax = v;
        }
        // Keep peak elevations bold and dramatic (~1.02x..1.08x of raw uplift) without runaway inflation
        double targetMax = maxInit * lerp(0.96, 1.06, clamp(0.5 + 0.15 * peakSharpness, 0.0, 1.0));
        if (finalMax > targetMax * 1.05 || finalMax < targetMax * 0.85) {
            float normScale = (float) (targetMax / finalMax);
            for (int k = 0; k < regionCount; k++) {
                int idx = active[k];
                h[idx] *= normScale;
            }
        }

        // Normalize incision map into [0, 1] for downstream valley/ridge shading & micro-detail modulation
        float maxInc = 1.0f;
        for (int k = 0; k < regionCount; k++) {
            float v = inc[active[k]];
            if (v > maxInc) maxInc = v;
        }
        float invInc = 1.0f / Math.max(25.0f, maxInc * 0.55f);
        for (int k = 0; k < regionCount; k++) {
            int idx = active[k];
            inc[idx] = (float) clamp(inc[idx] * invInc, 0.0, 1.0);
        }

        // Strictly pin 2-cell border to 0 for seamless inter-island transitions
        for (int i = 0; i < GRID; i++) {
            for (int b = 0; b < 2; b++) {
                h[b * GRID + i] = 0f;
                h[(GRID - 1 - b) * GRID + i] = 0f;
                h[i * GRID + b] = 0f;
                h[i * GRID + (GRID - 1 - b)] = 0f;
            }
        }

        this.height = h;
        this.incision = inc;
    }

    private static void computeReceiver(int idx, float[] h, float[] flowJitter,
                                        int[] receiver, float[] recvSlope) {
        float hi = h[idx];
        if (hi <= 0.1f) {
            receiver[idx] = -1;
            recvSlope[idx] = 0.0f;
            return;
        }
        int gx = idx % GRID;
        int gz = idx / GRID;
        int bestRec = -1;
        double bestScore = 0.0;
        double bestRawSlope = 0.0;
        for (int d = 0; d < 8; d++) {
            int nIdx = (gz + DZ[d]) * GRID + (gx + DX[d]);
            double drop = hi - h[nIdx];
            if (drop > 0.0) {
                double rawSlope = drop * INV_DIST[d];
                // Slight deterministic jitter along diagonal vs cardinal produces curved dendritic valleys
                double jitter = ((d & 1) == 0 ? 1.0 : flowJitter[nIdx]);
                double score = rawSlope * jitter;
                if (score > bestScore) {
                    bestScore = score;
                    bestRawSlope = rawSlope;
                    bestRec = nIdx;
                }
            }
        }
        receiver[idx] = bestRec;
        recvSlope[idx] = (float) bestRawSlope;
    }

    /**
     * Exact Kahn topological-queue D8 drainage area accumulation over the active region.
     *
     * <p>Resets {@code area[idx] = 1.0f} and {@code indegree[idx] = 0} for all active cells,
     * computes in-region indegrees (guarding {@code rec >= 0 && inRegion[rec]}), enqueues
     * sources ({@code indegree == 0}) in stable {@code active[]} order, accumulates
     * {@code area[rec] += area[idx]} along each in-region edge, and writes the upstream-to-downstream
     * topological ordering into {@code topo[0..return-1]}.
     */
    static int accumulateTopological(int[] active, int regionCount, boolean[] inRegion,
                                     int[] receiver, float[] area, int[] indegree, int[] topo) {
        for (int k = 0; k < regionCount; k++) {
            int idx = active[k];
            area[idx] = 1.0f;
            indegree[idx] = 0;
        }
        for (int k = 0; k < regionCount; k++) {
            int rec = receiver[active[k]];
            if (rec >= 0 && rec < inRegion.length && inRegion[rec]) {
                indegree[rec]++;
            }
        }
        int head = 0;
        int tail = 0;
        for (int k = 0; k < regionCount; k++) {
            int idx = active[k];
            if (indegree[idx] == 0) {
                topo[tail++] = idx;
            }
        }
        while (head < tail) {
            int idx = topo[head++];
            int rec = receiver[idx];
            if (rec >= 0 && rec < inRegion.length && inRegion[rec]) {
                area[rec] += area[idx];
                if (--indegree[rec] == 0) {
                    topo[tail++] = rec;
                }
            }
        }
        return tail;
    }

    private static void relaxThermalTalus(int[] active, int count, float[] h, float[] hardness,
                                          float[] delta, double baseTalusDiff, double rate) {
        // Simultaneous symmetric sediment flux (zero allocation, order-independent)
        Arrays.fill(delta, 0.0f);
        for (int k = 0; k < count; k++) {
            int idx = active[k];
            float hi = h[idx];
            if (hi <= 0.25f) continue;
            int gx = idx % GRID;
            int gz = idx / GRID;
            // Harder rock holds steeper cliff faces (Dolomite walls!), softer rock slumps into gentler talus
            double maxDiff = baseTalusDiff * (0.68 + 0.72 * hardness[idx]);
            double maxExcess = 0.0;
            double totalExcess = 0.0;
            for (int d = 0; d < 8; d++) {
                int nIdx = (gz + DZ[d]) * GRID + (gx + DX[d]);
                double diff = (hi - h[nIdx]) * INV_DIST[d];
                double excess = diff - maxDiff;
                if (excess > 0.0) {
                    totalExcess += excess;
                    if (excess > maxExcess) maxExcess = excess;
                }
            }
            if (totalExcess > 0.0) {
                double move = Math.min(hi * 0.42, maxExcess * rate);
                delta[idx] -= (float) move;
                double invTotal = move / totalExcess;
                for (int d = 0; d < 8; d++) {
                    int nIdx = (gz + DZ[d]) * GRID + (gx + DX[d]);
                    double diff = (hi - h[nIdx]) * INV_DIST[d];
                    double excess = diff - maxDiff;
                    if (excess > 0.0) {
                        delta[nIdx] += (float) (excess * invTotal * 0.65);
                    }
                }
            }
        }
        for (int k = 0; k < count; k++) {
            int idx = active[k];
            if (delta[idx] != 0.0f) {
                h[idx] = Math.max(0.0f, h[idx] + delta[idx]);
            }
        }
    }

    boolean isEmpty() {
        return empty;
    }

    /**
     * Samples the eroded mountain heightfield with monotone-bounded bicubic interpolation.
     * Writes {@code out[0] = height}, {@code out[1] = dh/dx (per internal unit)},
     * {@code out[2] = dh/dz (per internal unit)}, {@code out[3] = incision [0..1]}.
     */
    void sample(double x, double z, double[] out) {
        if (empty) {
            out[0] = 0.0;
            out[1] = 0.0;
            out[2] = 0.0;
            out[3] = 0.0;
            return;
        }
        double fx = (x - originX) * INV_CELL;
        double fz = (z - originZ) * INV_CELL;
        if (fx <= 1.0 || fx >= GRID - 2 || fz <= 1.0 || fz >= GRID - 2) {
            out[0] = 0.0;
            out[1] = 0.0;
            out[2] = 0.0;
            out[3] = 0.0;
            return;
        }
        int ix = (int) Math.floor(fx);
        int iz = (int) Math.floor(fz);
        double u = fx - ix;
        double v = fz - iz;

        // Fast zero-skip if all 4 surrounding grid corners and immediate halo are 0
        int baseIdx = iz * GRID + ix;
        if (height[baseIdx] == 0f && height[baseIdx + 1] == 0f
            && height[baseIdx + GRID] == 0f && height[baseIdx + GRID + 1] == 0f) {
            out[0] = 0.0;
            out[1] = 0.0;
            out[2] = 0.0;
            out[3] = 0.0;
            return;
        }

        // Monotone cubic Hermite bicubic interpolation (C1 smooth, zero overshoot/ringing!)
        double r0 = cubicRow(ix, iz - 1, u);
        double r1 = cubicRow(ix, iz, u);
        double r2 = cubicRow(ix, iz + 1, u);
        double r3 = cubicRow(ix, iz + 2, u);

        double g0 = cubicRowDeriv(ix, iz - 1, u);
        double g1 = cubicRowDeriv(ix, iz, u);
        double g2 = cubicRowDeriv(ix, iz + 1, u);
        double g3 = cubicRowDeriv(ix, iz + 2, u);

        double val = monoCubic(r0, r1, r2, r3, v);
        double dhdx = monoCubic(g0, g1, g2, g3, v) * INV_CELL;
        double dhdz = monoCubicDeriv(r0, r1, r2, r3, v) * INV_CELL;

        // Bilinear incision lookup
        double i00 = incision[baseIdx];
        double i10 = incision[baseIdx + 1];
        double i01 = incision[baseIdx + GRID];
        double i11 = incision[baseIdx + GRID + 1];
        double incVal = lerp(lerp(i00, i10, u), lerp(i01, i11, u), v);

        out[0] = Math.max(0.0, val);
        out[1] = dhdx;
        out[2] = dhdz;
        out[3] = clamp(incVal, 0.0, 1.0);
    }

    /** Ultra-fast O(1) bilinear lookup of mountain uplift above apron (0.0 outside real mountain ranges). */
    double sampleUpliftFast(double x, double z) {
        if (empty) return 0.0;
        double fx = (x - originX) * INV_CELL;
        double fz = (z - originZ) * INV_CELL;
        if (fx < 1.0 || fx >= GRID - 2 || fz < 1.0 || fz >= GRID - 2) return 0.0;
        int ix = (int) Math.floor(fx);
        int iz = (int) Math.floor(fz);
        double u = fx - ix;
        double v = fz - iz;
        int idx = iz * GRID + ix;
        double h00 = height[idx];
        double h10 = height[idx + 1];
        double h01 = height[idx + GRID];
        double h11 = height[idx + GRID + 1];
        if (h00 == 0.0 && h10 == 0.0 && h01 == 0.0 && h11 == 0.0) return 0.0;
        return Math.max(0.0, lerp(lerp(h00, h10, u), lerp(h01, h11, u), v));
    }

    /** Ultra-fast O(1) bilinear lookup of fluvial/glacial couloir incision [0..1] for relief-aware alpine snow. */
    double sampleIncisionFast(double x, double z) {
        if (empty) return 0.0;
        double fx = (x - originX) * INV_CELL;
        double fz = (z - originZ) * INV_CELL;
        if (fx < 1.0 || fx >= GRID - 2 || fz < 1.0 || fz >= GRID - 2) return 0.0;
        int ix = (int) Math.floor(fx);
        int iz = (int) Math.floor(fz);
        double u = fx - ix;
        double v = fz - iz;
        int idx = iz * GRID + ix;
        double i00 = incision[idx];
        double i10 = incision[idx + 1];
        double i01 = incision[idx + GRID];
        double i11 = incision[idx + GRID + 1];
        return clamp(lerp(lerp(i00, i10, u), lerp(i01, i11, u), v), 0.0, 1.0);
    }

    private double cubicRow(int ix, int gz, double u) {
        int row = gz * GRID + ix;
        return monoCubic(height[row - 1], height[row], height[row + 1], height[row + 2], u);
    }

    private double cubicRowDeriv(int ix, int gz, double u) {
        int row = gz * GRID + ix;
        return monoCubicDeriv(height[row - 1], height[row], height[row + 1], height[row + 2], u);
    }

    private static double monoCubic(double a, double b, double c, double d, double t) {
        double m = monoSlope(a, b, c);
        double n = monoSlope(b, c, d);
        double bend = 3.0 * (c - b) - 2.0 * m - n;
        double curv = 2.0 * (b - c) + m + n;
        return ((curv * t + bend) * t + m) * t + b;
    }

    private static double monoCubicDeriv(double a, double b, double c, double d, double t) {
        double m = monoSlope(a, b, c);
        double n = monoSlope(b, c, d);
        double bend = 3.0 * (c - b) - 2.0 * m - n;
        double curv = 2.0 * (b - c) + m + n;
        return (3.0 * curv * t + 2.0 * bend) * t + m;
    }

    private static double monoSlope(double prev, double cur, double next) {
        double d0 = cur - prev;
        double d1 = next - cur;
        if (d0 * d1 <= 0.0) return 0.0;
        double avg = 0.5 * Math.abs(d0 + d1);
        double cap = 2.0 * Math.min(Math.abs(d0), Math.abs(d1));
        return Math.copySign(Math.min(avg, cap), d0);
    }
}
