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
    static final int V3_GRID = 512;

    // 8-connected D8 neighbor offsets and inverse distances (in grid units)
    private static final int[] DX = {-1, 0, 1, -1, 1, -1, 0, 1};
    private static final int[] DZ = {-1, -1, -1, 0, 0, 1, 1, 1};
    private static final double[] INV_DIST = {
        0.7071067811865475, 1.0, 0.7071067811865475,
        1.0,                     1.0,
        0.7071067811865475, 1.0, 0.7071067811865475
    };

    private final int grid;
    private final double cell;
    private final double invCell;
    private final double originX;
    private final double originZ;
    private final float[] height;
    private final float[] incision;
    private final float[] valley;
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
        this(seed, originX, originZ, erosionStrength, peakSharpness, scale, sampler, false, false);
    }

    MountainErosionField(long seed, double originX, double originZ, double erosionStrength,
                         double peakSharpness, double scale, UpliftSampler sampler,
                         boolean topologicalDrainage) {
        this(seed, originX, originZ, erosionStrength, peakSharpness, scale, sampler, topologicalDrainage, false);
    }

    MountainErosionField(long seed, double originX, double originZ, double erosionStrength,
                         double peakSharpness, double scale, UpliftSampler sampler,
                         boolean topologicalDrainage, boolean v3AlpineOverhaul) {
        this.grid = GRID;
        this.cell = (double) Island.SIZE / (this.grid - 1);
        this.invCell = 1.0 / this.cell;
        this.originX = originX;
        this.originZ = originZ;

        final int g = this.grid;
        final int total = g * g;

        float[] h = new float[total];
        float[] initH = new float[total];
        float[] hardness = new float[total];
        float[] alpine = new float[total];
        float[] inc = new float[total];
        float[] valMap = v3AlpineOverhaul ? new float[total] : null;
        double[] tmp = new double[3];

        int activeCount = 0;
        double maxInit = 0.0;

        // 1) Sample tectonic massif uplift across the island grid (keep 2-cell border pinned to 0)
        for (int gz = 2; gz < g - 2; gz++) {
            double wz = originZ + gz * this.cell;
            int row = gz * g;
            for (int gx = 2; gx < g - 2; gx++) {
                double wx = originX + gx * this.cell;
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
            this.valley = valMap;
            this.empty = true;
            return;
        }
        this.empty = false;

        // Build compact list of active cells (mountains + piedmont halo for sweeping talus aprons)
        int halo = v3AlpineOverhaul ? 3 : 2;
        boolean[] inRegion = new boolean[total];
        for (int gz = 2; gz < g - 2; gz++) {
            int row = gz * g;
            for (int gx = 2; gx < g - 2; gx++) {
                if (initH[row + gx] > 0.25f) {
                    int z0 = Math.max(2, gz - halo);
                    int z1 = Math.min(g - 3, gz + halo);
                    int x0 = Math.max(2, gx - halo);
                    int x1 = Math.min(g - 3, gx + halo);
                    for (int nz = z0; nz <= z1; nz++) {
                        int nr = nz * g;
                        for (int nx = x0; nx <= x1; nx++) {
                            inRegion[nr + nx] = true;
                        }
                    }
                }
            }
        }
        int regionCount = 0;
        for (int i = 0; i < total; i++) {
            if (inRegion[i]) regionCount++;
        }
        int[] active = new int[regionCount];
        int ptr = 0;
        for (int i = 0; i < total; i++) {
            if (inRegion[i]) active[ptr++] = i;
        }

        // Precompute subtle per-cell directional bias to eliminate 45/90-degree D8 grid bias
        float[] flowJitter = new float[total];
        for (int k = 0; k < regionCount; k++) {
            int idx = active[k];
            int gx = idx % g;
            int gz = idx / g;
            flowJitter[idx] = (float) (0.86 + 0.28 * unit(hash(seed ^ 0x51A7E1L, gx, gz)));
        }

        int[] receiver = new int[total];
        float[] recvSlope = new float[total];
        float[] area = new float[total];
        float[] delta = new float[total];

        boolean useTopo = topologicalDrainage || v3AlpineOverhaul;

        // Bucket-sort scratch for legacy v0/v1 descending height order (no boxed Integer allocations!)
        final int BUCKETS = 1024;
        int[] bucketCount = useTopo ? null : new int[BUCKETS];
        int[] bucketOffset = useTopo ? null : new int[BUCKETS];
        int[] sorted = useTopo ? null : new int[regionCount];

        // Kahn topological-queue scratch for v2+ exact D8 drainage accumulation (preallocated once outside the loop)
        int[] indegree = useTopo ? new int[total] : null;
        int[] topo = useTopo ? new int[regionCount] : null;

        double cellBlocks = this.cell * Math.max(0.75, scale);
        double erosionScale = lerp(0.72, 1.38, clamp(erosionStrength, 0.0, 1.0));
        double sharpnessBoost = clamp(0.85 + 0.22 * peakSharpness, 0.55, 1.45);
        // Critical talus slope (tan(39 deg) ~= 0.81 in world blocks -> scaled per grid step)
        double talusDiffMax = cellBlocks * lerp(0.78, 1.08, clamp(0.5 + 0.2 * peakSharpness, 0.0, 1.0));

        // 2) Coupled Tectonic Uplift + Stream-Power Fluvial Erosion + Glacial Cirques
        final int fluvialPasses = v3AlpineOverhaul ? 24 : 30;
        for (int iter = 0; iter < fluvialPasses; iter++) {
            double progress = (double) iter / fluvialPasses;

            final int[] order;
            final int orderCount;
            if (useTopo) {
                // Step 1: Compute D8 steepest-descent receivers across active cells
                for (int k = 0; k < regionCount; k++) {
                    computeReceiver(g, active[k], h, flowJitter, receiver, recvSlope);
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
                    computeReceiver(g, idx, h, flowJitter, receiver, recvSlope);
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
            // In v3, keep coarse-grid erosion clean & broad (no 80-block picket-fence spikes); fine
            // dendritic couloirs and gullies are sculpted cleanly at 4-8 block resolution by AlpineErosionTiles.
            double streamK = (v3AlpineOverhaul ? 0.034 : 0.042) * erosionScale * (1.0 - (v3AlpineOverhaul ? 0.28 : 0.30) * progress);
            double upliftFrac = v3AlpineOverhaul
                ? (iter < 16 ? (0.024 * (1.0 - iter / 17.0)) : 0.0)
                : (iter < 18 ? (0.038 * (1.0 - iter / 19.0)) : 0.0);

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
                    // Stream-power law: E = K * A^m * S^n, modulated by rock resistance
                    double areaExp = v3AlpineOverhaul ? 0.46 : 0.48;
                    double slopeExp = v3AlpineOverhaul ? 1.04 : 1.08;
                    double power = Math.pow(a, areaExp) * Math.pow(Math.max(0.01, slopeNorm), slopeExp);
                    double erodibility = (1.32 - 0.62 * hard) * (0.78 + 0.44 * alp);
                    cut = streamK * cellBlocks * power * erodibility;

                    // Glacial cirque bowl carving near upper valley heads (gentle so it never punches closed pits)
                    double cirqueMinH = maxInit * 0.40;
                    double cirqueAlp = v3AlpineOverhaul ? 0.24 : 0.25;
                    double cirqueMinA = v3AlpineOverhaul ? 1.5 : 2.0;
                    if (alp > cirqueAlp && hi > cirqueMinH && a >= cirqueMinA && a <= 18.0 && slopeNorm > 0.14) {
                        double cirqueFactor = (alp - cirqueAlp) * (v3AlpineOverhaul ? 0.010 : 0.018) * cellBlocks * Math.sqrt(a) * (1.15 - 0.45 * hard);
                        cut += cirqueFactor;
                    }

                    // Never carve below receiver's elevation (implicit stability guarantee — zero oscillation!)
                    double maxAllowedCut = (hi - h[rec]) * (v3AlpineOverhaul ? 0.64 : 0.68);
                    if (cut > maxAllowedCut) cut = maxAllowedCut;
                }

                // Dynamic tectonic uplift on original massif cores creates dramatic sharp arêtes between valleys
                double uplift = upliftFrac * initH[idx] * (0.70 + 0.30 * hardness[idx]) * sharpnessBoost;
                // Suppress uplift inside active drainage channels so valleys carve deep open corridors to the foothills
                if (v3AlpineOverhaul) {
                    if (area[idx] > 4.0) {
                        uplift *= 1.0 / (1.0 + 0.24 * Math.sqrt(area[idx] - 4.0));
                    }
                } else if (area[idx] > 10.0) {
                    uplift *= 1.0 / (1.0 + 0.14 * Math.sqrt(area[idx] - 10.0));
                }

                double nextH = Math.max(0.0, hi - cut + uplift);
                h[idx] = (float) nextH;
                if (cut > 0.0) {
                    inc[idx] += (float) cut;
                }
            }

            // Thermal/talus creep: keep slopes at realistic monumental alpine repose (~36-42 deg) so peaks form
            // broad solid pyramids rather than thin vertical needles.
            if (v3AlpineOverhaul ? ((iter % 4) == 3) : ((iter % 3) == 2)) {
                relaxThermalTalus(g, active, regionCount, h, hardness, delta, v3AlpineOverhaul ? talusDiffMax * 0.80 : talusDiffMax, 0.24);
            }
        }

        // 3) Final talus settling: prevents needle peaks while preserving crisp pyramidal arêtes,
        //    followed by lower-flank concave toe relaxation so mountain bases glide smoothly into lowlands.
        if (v3AlpineOverhaul) {
            for (int t = 0; t < 3; t++) {
                relaxThermalTalus(g, active, regionCount, h, hardness, delta, talusDiffMax * 0.78, 0.22);
            }
            for (int t = 0; t < 3; t++) {
                relaxLowerToeV3(g, active, regionCount, h, delta, cellBlocks * 0.34, 155.0, 0.28);
            }
            // Gently widen main intermontane drainage valley floors (a >= 11) so mountain valleys are spacious
            // and breathable without blunting ridge crests, spurs, or steep upper walls.
            for (int vPass = 0; vPass < 2; vPass++) {
                Arrays.fill(delta, 0.0f);
                double pullGain = vPass == 0 ? 0.28 : 0.20;
                for (int k = 0; k < regionCount; k++) {
                    int idx = active[k];
                    double a = area[idx];
                    if (a < 11.0 || h[idx] <= 2.0f) continue;
                    double valleyW = smoother(11.0, 66.0, a);
                    int gx = idx % g;
                    int gz = idx / g;
                    float floorH = h[idx];
                    for (int d = 0; d < 8; d++) {
                        int nIdx = (gz + DZ[d]) * g + (gx + DX[d]);
                        float nh = h[nIdx];
                        if (nh > floorH + 1.5f && nh < floorH + cellBlocks * 1.15f) {
                            double excess = nh - floorH;
                            double pull = Math.min(excess * pullGain, cellBlocks * 0.34) * valleyW * INV_DIST[d];
                            delta[nIdx] -= (float) pull;
                        }
                    }
                }
                for (int k = 0; k < regionCount; k++) {
                    int idx = active[k];
                    if (delta[idx] < 0.0f) {
                        h[idx] = Math.max(0.0f, h[idx] + delta[idx]);
                    }
                }
            }
            // One very light 3x3 high-frequency polish (0.16 weight) eliminates 1-cell 80-block picket-fence
            // teeth on the macro grid & Atlas while keeping ridges pyramidal and letting AlpineErosionTiles
            // sculpt crisp 4-8 block alpine detail.
            Arrays.fill(delta, 0.0f);
            for (int k = 0; k < regionCount; k++) {
                int idx = active[k];
                float hi = h[idx];
                if (hi <= 2.0f) continue;
                int gx = idx % g;
                int gz = idx / g;
                double sum = 0.0;
                double wSum = 0.0;
                for (int d = 0; d < 8; d++) {
                    double w = INV_DIST[d];
                    sum += h[(gz + DZ[d]) * g + (gx + DX[d])] * w;
                    wSum += w;
                }
                delta[idx] = (float) (((sum / wSum) - hi) * 0.16);
            }
            for (int k = 0; k < regionCount; k++) {
                int idx = active[k];
                if (delta[idx] != 0.0f) {
                    h[idx] = Math.max(0.0f, h[idx] + delta[idx]);
                }
            }
            // Pit-filling pass: eliminate closed local minima ("eye/crater" bowls) on mountain slopes so every
            // point drains smoothly downhill without artificial concentric rings in bicubic interpolation.
            for (int pitPass = 0; pitPass < 6; pitPass++) {
                boolean changed = false;
                Arrays.fill(delta, 0.0f);
                for (int k = 0; k < regionCount; k++) {
                    int idx = active[k];
                    float hi = h[idx];
                    if (hi <= 2.0f) continue;
                    int gx = idx % g;
                    int gz = idx / g;
                    float minN = Float.POSITIVE_INFINITY;
                    for (int d = 0; d < 8; d++) {
                        float nv = h[(gz + DZ[d]) * g + (gx + DX[d])];
                        if (nv < minN) minN = nv;
                    }
                    if (hi < minN + 0.15f) {
                        delta[idx] = (minN + 0.35f) - hi;
                        changed = true;
                    }
                }
                if (!changed) break;
                for (int k = 0; k < regionCount; k++) {
                    int idx = active[k];
                    if (delta[idx] > 0.0f) {
                        h[idx] += delta[idx];
                    }
                }
            }
        } else {
            for (int t = 0; t < 5; t++) {
                relaxThermalTalus(g, active, regionCount, h, hardness, delta, talusDiffMax * 1.04, 0.24);
            }
        }

        // 3b) Dampen isolated 1-cell grid pin-spikes (protruding above ALL 8 neighbors) while keeping continuous ridges crisp
        Arrays.fill(delta, 0.0f);
        for (int k = 0; k < regionCount; k++) {
            int idx = active[k];
            float hi = h[idx];
            if (hi <= 2.0f) continue;
            int gx = idx % g;
            int gz = idx / g;
            float maxN = 0.0f;
            for (int d = 0; d < 8; d++) {
                float nv = h[(gz + DZ[d]) * g + (gx + DX[d])];
                if (nv > maxN) maxN = nv;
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
        // Keep peak elevations bold and dramatic (~0.96x..1.06x of raw uplift) without runaway inflation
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

        // Export smooth drainage-valley floor map [0, 1] in v3 so mountain rivers and ALPINE_VALLEY align 1:1 with carved valleys
        if (v3AlpineOverhaul) {
            for (int k = 0; k < regionCount; k++) {
                computeReceiver(g, active[k], h, flowJitter, receiver, recvSlope);
            }
            accumulateTopological(active, regionCount, inRegion, receiver, area, indegree, topo);
            for (int k = 0; k < regionCount; k++) {
                int idx = active[k];
                double a = area[idx];
                if (a > 4.0) {
                    valMap[idx] = (float) smoother(Math.log(5.0), Math.log(140.0), Math.log(a));
                }
            }
            // Two gentle 3x3 spreads so valley floor mask covers the wide walkable valley bottom, not just a narrow line
            for (int sPass = 0; sPass < 2; sPass++) {
                Arrays.fill(delta, 0.0f);
                float spreadGain = sPass == 0 ? 0.78f : 0.68f;
                for (int k = 0; k < regionCount; k++) {
                    int idx = active[k];
                    float v = valMap[idx];
                    int gx = idx % g;
                    int gz = idx / g;
                    float best = v;
                    for (int d = 0; d < 8; d++) {
                        float nv = valMap[(gz + DZ[d]) * g + (gx + DX[d])] * (float) (spreadGain * INV_DIST[d]);
                        if (nv > best) best = nv;
                    }
                    delta[idx] = best;
                }
                System.arraycopy(delta, 0, valMap, 0, total);
            }
        }

        // Strictly pin 2-cell border to 0 for seamless inter-island transitions
        for (int i = 0; i < g; i++) {
            for (int b = 0; b < 2; b++) {
                h[b * g + i] = 0f;
                h[(g - 1 - b) * g + i] = 0f;
                h[i * g + b] = 0f;
                h[i * g + (g - 1 - b)] = 0f;
                if (valMap != null) {
                    valMap[b * g + i] = 0f;
                    valMap[(g - 1 - b) * g + i] = 0f;
                    valMap[i * g + b] = 0f;
                    valMap[i * g + (g - 1 - b)] = 0f;
                }
            }
        }

        this.height = h;
        this.incision = inc;
        this.valley = valMap;
    }

    private static void computeReceiver(int g, int idx, float[] h, float[] flowJitter,
                                        int[] receiver, float[] recvSlope) {
        float hi = h[idx];
        if (hi <= 0.1f) {
            receiver[idx] = -1;
            recvSlope[idx] = 0.0f;
            return;
        }
        int gx = idx % g;
        int gz = idx / g;
        int bestRec = -1;
        double bestScore = 0.0;
        double bestRawSlope = 0.0;
        for (int d = 0; d < 8; d++) {
            int nIdx = (gz + DZ[d]) * g + (gx + DX[d]);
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

    private static void relaxThermalTalus(int g, int[] active, int count, float[] h, float[] hardness,
                                          float[] delta, double baseTalusDiff, double rate) {
        // Simultaneous symmetric sediment flux (zero allocation, order-independent)
        Arrays.fill(delta, 0.0f);
        for (int k = 0; k < count; k++) {
            int idx = active[k];
            float hi = h[idx];
            if (hi <= 0.25f) continue;
            int gx = idx % g;
            int gz = idx / g;
            // Harder rock holds steeper cliff faces (Dolomite walls!), softer rock slumps into gentler talus
            double maxDiff = baseTalusDiff * (0.68 + 0.72 * hardness[idx]);
            double maxExcess = 0.0;
            double totalExcess = 0.0;
            for (int d = 0; d < 8; d++) {
                int nIdx = (gz + DZ[d]) * g + (gx + DX[d]);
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
                    int nIdx = (gz + DZ[d]) * g + (gx + DX[d]);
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

    /**
     * Elevation-graded thermal/talus relaxation for v3 mountains:
     * upper summits keep steep craggy angles of repose (~42-48 deg) while lower flanks and
     * foothill toes relax to gentle concave alluvial/talus aprons (~20-28 deg) with high deposition.
     */
    /**
     * Strictly lower-flank concave pediment relaxation (active ONLY below {@code maxFootH} above apron):
     * guarantees no steep 45-55 deg wall slams abruptly into flat plains/steppes, while leaving
     * upper peaks and arêtes completely untouched.
     */
    private static void relaxLowerToeV3(int g, int[] active, int count, float[] h, float[] delta,
                                        double toeMaxDiff, double maxFootH, double rate) {
        Arrays.fill(delta, 0.0f);
        for (int k = 0; k < count; k++) {
            int idx = active[k];
            float hi = h[idx];
            if (hi <= 0.25f || hi >= maxFootH) continue;
            double toeWeight = 1.0 - smoother(maxFootH * 0.35, maxFootH, hi);
            if (toeWeight <= 0.01) continue;
            int gx = idx % g;
            int gz = idx / g;
            double localMaxDiff = lerp(toeMaxDiff, toeMaxDiff * 2.1, 1.0 - toeWeight);
            double maxExcess = 0.0;
            double totalExcess = 0.0;
            for (int d = 0; d < 8; d++) {
                int nIdx = (gz + DZ[d]) * g + (gx + DX[d]);
                double diff = (hi - h[nIdx]) * INV_DIST[d];
                double excess = diff - localMaxDiff;
                if (excess > 0.0) {
                    totalExcess += excess;
                    if (excess > maxExcess) maxExcess = excess;
                }
            }
            if (totalExcess > 0.0) {
                double move = Math.min(hi * 0.36, maxExcess * rate * toeWeight);
                delta[idx] -= (float) move;
                double invTotal = move / totalExcess * 0.85;
                for (int d = 0; d < 8; d++) {
                    int nIdx = (gz + DZ[d]) * g + (gx + DX[d]);
                    double diff = (hi - h[nIdx]) * INV_DIST[d];
                    double excess = diff - localMaxDiff;
                    if (excess > 0.0) {
                        delta[nIdx] += (float) (excess * invTotal);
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

    private static void relaxThermalTalusV3(int g, int[] active, int count, float[] h, float[] hardness,
                                            float[] delta, double baseTalusDiff, double maxInit, double rate) {
        Arrays.fill(delta, 0.0f);
        double invMax = 1.0 / Math.max(60.0, maxInit);
        for (int k = 0; k < count; k++) {
            int idx = active[k];
            float hi = h[idx];
            if (hi <= 0.25f) continue;
            int gx = idx % g;
            int gz = idx / g;
            double relH = clamp(hi * invMax, 0.0, 1.0);
            double summitFactor = smoother(0.14, 0.62, relH);
            double slopeMult = lerp(0.46, 0.96, summitFactor);
            double depositFrac = lerp(0.84, 0.58, summitFactor);
            double maxDiff = baseTalusDiff * slopeMult * (0.68 + 0.66 * hardness[idx]);
            double maxExcess = 0.0;
            double totalExcess = 0.0;
            for (int d = 0; d < 8; d++) {
                int nIdx = (gz + DZ[d]) * g + (gx + DX[d]);
                double diff = (hi - h[nIdx]) * INV_DIST[d];
                double excess = diff - maxDiff;
                if (excess > 0.0) {
                    totalExcess += excess;
                    if (excess > maxExcess) maxExcess = excess;
                }
            }
            if (totalExcess > 0.0) {
                double move = Math.min(hi * 0.40, maxExcess * rate);
                delta[idx] -= (float) move;
                double invTotal = move / totalExcess;
                for (int d = 0; d < 8; d++) {
                    int nIdx = (gz + DZ[d]) * g + (gx + DX[d]);
                    double diff = (hi - h[nIdx]) * INV_DIST[d];
                    double excess = diff - maxDiff;
                    if (excess > 0.0) {
                        delta[nIdx] += (float) (excess * invTotal * depositFrac);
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
        final int g = this.grid;
        double fx = (x - originX) * this.invCell;
        double fz = (z - originZ) * this.invCell;
        if (fx <= 1.0 || fx >= g - 2 || fz <= 1.0 || fz >= g - 2) {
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
        int baseIdx = iz * g + ix;
        if (height[baseIdx] == 0f && height[baseIdx + 1] == 0f
            && height[baseIdx + g] == 0f && height[baseIdx + g + 1] == 0f) {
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
        double dhdx = monoCubic(g0, g1, g2, g3, v) * this.invCell;
        double dhdz = monoCubicDeriv(r0, r1, r2, r3, v) * this.invCell;

        // Bilinear incision lookup
        double i00 = incision[baseIdx];
        double i10 = incision[baseIdx + 1];
        double i01 = incision[baseIdx + g];
        double i11 = incision[baseIdx + g + 1];
        double incVal = lerp(lerp(i00, i10, u), lerp(i01, i11, u), v);

        out[0] = Math.max(0.0, val);
        out[1] = dhdx;
        out[2] = dhdz;
        out[3] = clamp(incVal, 0.0, 1.0);
    }

    /** Ultra-fast O(1) bilinear lookup of mountain uplift above apron (0.0 outside real mountain ranges). */
    double sampleUpliftFast(double x, double z) {
        if (empty) return 0.0;
        final int g = this.grid;
        double fx = (x - originX) * this.invCell;
        double fz = (z - originZ) * this.invCell;
        if (fx < 1.0 || fx >= g - 2 || fz < 1.0 || fz >= g - 2) return 0.0;
        int ix = (int) Math.floor(fx);
        int iz = (int) Math.floor(fz);
        double u = fx - ix;
        double v = fz - iz;
        int idx = iz * g + ix;
        double h00 = height[idx];
        double h10 = height[idx + 1];
        double h01 = height[idx + g];
        double h11 = height[idx + g + 1];
        if (h00 == 0.0 && h10 == 0.0 && h01 == 0.0 && h11 == 0.0) return 0.0;
        return Math.max(0.0, lerp(lerp(h00, h10, u), lerp(h01, h11, u), v));
    }

    /** Ultra-fast O(1) bilinear lookup of fluvial/glacial couloir incision [0..1] for relief-aware alpine snow. */
    double sampleIncisionFast(double x, double z) {
        if (empty) return 0.0;
        final int g = this.grid;
        double fx = (x - originX) * this.invCell;
        double fz = (z - originZ) * this.invCell;
        if (fx < 1.0 || fx >= g - 2 || fz < 1.0 || fz >= g - 2) return 0.0;
        int ix = (int) Math.floor(fx);
        int iz = (int) Math.floor(fz);
        double u = fx - ix;
        double v = fz - iz;
        int idx = iz * g + ix;
        double i00 = incision[idx];
        double i10 = incision[idx + 1];
        double i01 = incision[idx + g];
        double i11 = incision[idx + g + 1];
        return clamp(lerp(lerp(i00, i10, u), lerp(i01, i11, u), v), 0.0, 1.0);
    }

    /** Ultra-fast O(1) bilinear lookup of carved mountain drainage valley floor [0..1] (v3+). */
    double sampleValleyFast(double x, double z) {
        if (empty || valley == null) return 0.0;
        final int g = this.grid;
        double fx = (x - originX) * this.invCell;
        double fz = (z - originZ) * this.invCell;
        if (fx < 1.0 || fx >= g - 2 || fz < 1.0 || fz >= g - 2) return 0.0;
        int ix = (int) Math.floor(fx);
        int iz = (int) Math.floor(fz);
        double u = fx - ix;
        double v = fz - iz;
        int idx = iz * g + ix;
        double v00 = valley[idx];
        double v10 = valley[idx + 1];
        double v01 = valley[idx + g];
        double v11 = valley[idx + g + 1];
        if (v00 == 0.0 && v10 == 0.0 && v01 == 0.0 && v11 == 0.0) return 0.0;
        return clamp(lerp(lerp(v00, v10, u), lerp(v01, v11, u), v), 0.0, 1.0);
    }

    /** Exact conservative check: true iff any bilinearly-sampled point in [minX..maxX]x[minZ..maxZ] can exceed threshold. */
    boolean hasValleyAboveInBox(double minX, double maxX, double minZ, double maxZ, double threshold) {
        if (empty || valley == null) return false;
        final int g = this.grid;
        int ix0 = Math.max(1, (int) Math.floor((minX - originX) * this.invCell));
        int ix1 = Math.min(g - 2, (int) Math.floor((maxX - originX) * this.invCell) + 1);
        int iz0 = Math.max(1, (int) Math.floor((minZ - originZ) * this.invCell));
        int iz1 = Math.min(g - 2, (int) Math.floor((maxZ - originZ) * this.invCell) + 1);
        if (ix0 > ix1 || iz0 > iz1) return false;
        for (int iz = iz0; iz <= iz1; iz++) {
            int row = iz * g;
            for (int ix = ix0; ix <= ix1; ix++) {
                if (valley[row + ix] > threshold) {
                    return true;
                }
            }
        }
        return false;
    }

    private double cubicRow(int ix, int gz, double u) {
        int row = gz * this.grid + ix;
        return monoCubic(height[row - 1], height[row], height[row + 1], height[row + 2], u);
    }

    private double cubicRowDeriv(int ix, int gz, double u) {
        int row = gz * this.grid + ix;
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
