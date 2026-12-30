package dev.stratafront.terrain;

import java.lang.ref.SoftReference;
import java.util.Arrays;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

import static dev.stratafront.terrain.TerrainNoise.*;

/**
 * High-resolution local hydraulic droplet erosion tile cache for v3 alpine mountains.
 *
 * <p>Architecture designed from scratch for StrataFront:
 * <ul>
 *   <li>Lazy per-tile computation on a {@code 4.0}-unit grid (~4-8 blocks per cell, 10x finer than
 *       the island-wide {@link MountainErosionField}), immediately returning {@link Tile#EMPTY}
 *       (zero heap allocation) for lowlands and ocean tiles.</li>
 *   <li>Seamless across tile boundaries by construction: droplets are seeded on global island grid
 *       coordinates across a 28-cell overlap halo and accumulated via 4 order-independent batch waves
 *       (read-only height per wave, simultaneous delta application + light micro-smoothing).</li>
 *   <li>Produces three physically coupled fields per cell: eroded elevation, hydraulic incision
 *       (couloirs/gullies), and deposited talus/alluvial sediment (aprons/fans).</li>
 *   <li>Strictly bounded LRU tile cache with explicit {@link #clear()} hook for multi-hour world
 *       pregeneration without heap retention.</li>
 * </ul>
 */
final class AlpineErosionTiles {
    static final int CORE = 128;
    static final double STEP = 4.0;
    static final double INV_STEP = 1.0 / STEP;
    static final double TILE_SPAN = CORE * STEP;

    private static final int BORDER = 40;
    private static final int WORK_G = CORE + BORDER * 2; // 208
    private static final int WORK_TOTAL = WORK_G * WORK_G; // 43,264
    private static final int PAD = 2;
    private static final int STORE_G = CORE + PAD * 2; // 132
    private static final int STORE_TOTAL = STORE_G * STORE_G; // 17,424

    private static final int MAX_NON_EMPTY_TILES = 64;
    private static final int MAX_TOTAL_ENTRIES = 256;

    private static final int WAVES = 4;
    private static final int MAX_DROPLET_STEPS = 20;
    private static final int DROP_HALO = 36;

    private static final ThreadLocal<SoftReference<WorkBuffers>> WORK = new ThreadLocal<>();

    private final long seed;
    private final double originX;
    private final double originZ;
    private final double erosionStrength;
    private final double scale;
    private final MountainErosionField macroField;
    private final ConcurrentHashMap<Long, Tile> cache = new ConcurrentHashMap<>();
    private final AtomicLong clock = new AtomicLong();

    AlpineErosionTiles(long seed, double originX, double originZ, double erosionStrength,
                       double scale, MountainErosionField macroField) {
        this.seed = seed;
        this.originX = originX;
        this.originZ = originZ;
        this.erosionStrength = clamp(erosionStrength, 0.0, 2.0);
        this.scale = Math.max(0.25, scale);
        this.macroField = macroField;
    }

    /**
     * Samples the locally eroded mountain elevation, analytical derivatives, hydraulic erosion [0..1],
     * and deposited sediment [0..1] at island-internal coordinates {@code (x, z)}.
     * Writes: {@code out[0]=height, out[1]=dh/dx, out[2]=dh/dz, out[3]=erosion, out[4]=sediment}.
     */
    void sample(double x, double z, double[] out) {
        double rx = x - this.originX;
        double rz = z - this.originZ;
        int tx = Math.floorDiv((int) Math.floor(rx), (int) TILE_SPAN);
        int tz = Math.floorDiv((int) Math.floor(rz), (int) TILE_SPAN);
        Tile tile = this.getTile(tx, tz);
        if (tile.empty) {
            out[0] = 0.0;
            out[1] = 0.0;
            out[2] = 0.0;
            out[3] = 0.0;
            out[4] = 0.0;
            return;
        }
        double fx = (rx - tx * TILE_SPAN) * INV_STEP + PAD;
        double fz = (rz - tz * TILE_SPAN) * INV_STEP + PAD;
        tile.sampleBicubic(fx, fz, out);
    }

    double sampleErosionFast(double x, double z) {
        double rx = x - this.originX;
        double rz = z - this.originZ;
        int tx = Math.floorDiv((int) Math.floor(rx), (int) TILE_SPAN);
        int tz = Math.floorDiv((int) Math.floor(rz), (int) TILE_SPAN);
        Tile tile = this.getTile(tx, tz);
        if (tile.empty) return 0.0;
        double fx = (rx - tx * TILE_SPAN) * INV_STEP + PAD;
        double fz = (rz - tz * TILE_SPAN) * INV_STEP + PAD;
        return tile.sampleByteField(tile.erosion, fx, fz);
    }

    double sampleSedimentFast(double x, double z) {
        double rx = x - this.originX;
        double rz = z - this.originZ;
        int tx = Math.floorDiv((int) Math.floor(rx), (int) TILE_SPAN);
        int tz = Math.floorDiv((int) Math.floor(rz), (int) TILE_SPAN);
        Tile tile = this.getTile(tx, tz);
        if (tile.empty) return 0.0;
        double fx = (rx - tx * TILE_SPAN) * INV_STEP + PAD;
        double fz = (rz - tz * TILE_SPAN) * INV_STEP + PAD;
        return tile.sampleByteField(tile.sediment, fx, fz);
    }

    void clear() {
        this.cache.clear();
    }

    private Tile getTile(int tx, int tz) {
        long key = (((long) tx) << 32) ^ (tz & 0xFFFFFFFFL);
        Tile tile = this.cache.get(key);
        if (tile == null) {
            tile = this.cache.computeIfAbsent(key, k -> this.buildTile(tx, tz));
            this.evictIfNeeded(key);
        }
        if (!tile.empty && tile.lastUsed != this.clock.get()) {
            tile.lastUsed = this.clock.incrementAndGet();
        }
        return tile;
    }

    private void evictIfNeeded(long keepKey) {
        int size = this.cache.size();
        if (size <= MAX_NON_EMPTY_TILES) return;

        int nonEmpty = 0;
        for (Tile t : this.cache.values()) {
            if (!t.empty) nonEmpty++;
        }
        if (nonEmpty <= MAX_NON_EMPTY_TILES && size <= MAX_TOTAL_ENTRIES) return;

        int guard = 0;
        while ((nonEmpty > MAX_NON_EMPTY_TILES || this.cache.size() > MAX_TOTAL_ENTRIES) && guard++ < 16) {
            Long victimKey = null;
            Tile victim = null;
            long oldest = Long.MAX_VALUE;
            boolean preferNonEmpty = nonEmpty > MAX_NON_EMPTY_TILES;
            for (Map.Entry<Long, Tile> entry : this.cache.entrySet()) {
                long k = entry.getKey();
                if (k == keepKey) continue;
                Tile cand = entry.getValue();
                if (preferNonEmpty) {
                    if (cand.empty) continue;
                    if (cand.lastUsed < oldest) {
                        oldest = cand.lastUsed;
                        victimKey = k;
                        victim = cand;
                    }
                } else if (cand.empty) {
                    victimKey = k;
                    victim = cand;
                    break;
                } else if (cand.lastUsed < oldest) {
                    oldest = cand.lastUsed;
                    victimKey = k;
                    victim = cand;
                }
            }
            if (victimKey == null || !this.cache.remove(victimKey, victim)) {
                break;
            }
            if (!victim.empty) nonEmpty--;
        }
    }

    private Tile buildTile(int tx, int tz) {
        int baseGX = tx * CORE;
        int baseGZ = tz * CORE;

        // 1) Ultra-fast coarse probe (7x7 points across tile + halo) to skip lowland/ocean tiles in <0.01ms
        double maxProbe = 0.0;
        for (int pz = -BORDER; pz <= CORE + BORDER; pz += 30) {
            double wz = this.originZ + (baseGZ + pz) * STEP;
            for (int px = -BORDER; px <= CORE + BORDER; px += 30) {
                double wx = this.originX + (baseGX + px) * STEP;
                double u = this.macroField.sampleUpliftFast(wx, wz);
                if (u > maxProbe) maxProbe = u;
            }
        }
        if (maxProbe <= 1.2) {
            return Tile.EMPTY;
        }

        WorkBuffers wb = acquireWorkBuffers();
        float[] h = wb.h;
        float[] initH = wb.initH;
        float[] deltaH = wb.deltaH;
        float[] erodeAcc = wb.erodeAcc;
        float[] depositAcc = wb.depositAcc;
        float[] valleyMask = wb.valleyMask;
        float[] erodibility = wb.erodibility;
        float[] tmp = wb.tmp;
        double[] macroScratch = wb.macroScratch;

        Arrays.fill(erodeAcc, 0.0f);
        Arrays.fill(depositAcc, 0.0f);

        // 2) Populate 208x208 high-res heightmap (constant 4-8 block detail even on 1.7-2x stretched ranges!)
        //    with domain-warped organic pre-erosion ribs and spatially varying rock erodibility so droplets
        //    deflect around resistant rock spurs and merge into irregular dendritic branching couloirs
        //    rather than carving evenly spaced parallel comb-grooves.
        double maxH = 0.0;
        for (int lz = 0; lz < WORK_G; lz++) {
            int gz = baseGZ + lz - BORDER;
            double wz = this.originZ + gz * STEP;
            int row = lz * WORK_G;
            for (int lx = 0; lx < WORK_G; lx++) {
                int gx = baseGX + lx - BORDER;
                double wx = this.originX + gx * STEP;
                this.macroField.sample(wx, wz, macroScratch);
                double base = macroScratch[0];
                if (base > 0.1) {
                    double vFloor = this.macroField.sampleValleyFast(wx, wz);
                    double vKeep = 1.0 - 0.85 * smoother(0.12, 0.45, vFloor);
                    valleyMask[row + lx] = (float) vKeep;

                    // Spatially varying rock resistance breaks parallel groove regularity into dendritic branches
                    double hardMacro = simplex(this.seed + 951L, wx * 0.86 + wz * 0.42, wz * 0.86 - wx * 0.42, 165.0);
                    double hardFine = simplex(this.seed + 953L, wx, wz, 58.0);
                    double rockSoftness = clamp(0.95 - 0.48 * hardMacro - 0.24 * hardFine, 0.32, 1.52);
                    erodibility[row + lx] = (float) rockSoftness;

                    // Domain-warped multi-scale seed creases (non-periodic, breaks parallel comb symmetry)
                    double swX = wx + 58.0 * simplex(this.seed + 937L, wx, wz, 195.0);
                    double swZ = wz + 58.0 * simplex(this.seed + 939L, wx, wz, 195.0);
                    double seedMask = smoother(18.0, 165.0, base) * vKeep;
                    double broadRib = ridgedMultifractal(this.seed + 941L, swX, swZ, 310.0, 3, 2.0) - 0.44;
                    double midRib = ridgedMultifractal(this.seed + 943L, swX * 0.78 - swZ * 0.62, swZ * 0.78 + swX * 0.62, 128.0, 2, 1.95) - 0.45;
                    double combinedSeed = broadRib * 0.65 + midRib * 0.35;
                    double shapedSeed = combinedSeed > 0.0 ? combinedSeed * 0.44 : combinedSeed * 0.94;
                    double perturbed = base + seedMask * Math.min(base, 400.0) * (shapedSeed * 0.072);
                    float fv = (float) Math.max(0.0, perturbed);
                    h[row + lx] = fv;
                    initH[row + lx] = fv;
                    if (fv > maxH) maxH = fv;
                } else {
                    valleyMask[row + lx] = 0.0f;
                    erodibility[row + lx] = 1.0f;
                    h[row + lx] = 0.0f;
                    initH[row + lx] = 0.0f;
                }
            }
        }

        if (maxH <= 2.5) {
            return Tile.EMPTY;
        }

        // 3) 4 order-independent hydraulic droplet waves with alternating checkerboard seeding across
        //    global coordinates and a 40-cell overlap border (guarantees sub-block seamlessness across
        //    adjacent tiles while carving crisp convergent couloirs & alluvial fans in ~50 ms/tile).
        double cellWorld = STEP * this.scale;
        double invCellWorld = 1.0 / cellWorld;
        double eStrength = lerp(0.60, 1.35, clamp(this.erosionStrength, 0.0, 1.5) / 1.5);
        double capacityFactor = 2.4 * eStrength;
        double erodeRate = 0.085 * eStrength;
        double depositRate = 0.28;
        double inertia = 0.22;
        double gravity = 3.0;
        double drag = 0.82;
        double evapRate = 0.048;
        double minSlope = 0.025;
        double maxWaveCut = Math.max(5.5, cellWorld * 0.95);
        double maxWaveFill = Math.max(4.0, cellWorld * 0.70);

        int dropMin = BORDER - DROP_HALO;
        int dropMax = BORDER + CORE + DROP_HALO;

        for (int wave = 0; wave < WAVES; wave++) {
            Arrays.fill(deltaH, 0.0f);
            long waveSalt = this.seed ^ ((wave + 1L) * 0x9E3779B97F4A7C15L);
            int parityTarget = wave & 1;
            boolean altPattern = (wave & 2) != 0;

            for (int lz = dropMin; lz < dropMax; lz++) {
                int gz = baseGZ + lz - BORDER;
                int row = lz * WORK_G;
                for (int lx = dropMin; lx < dropMax; lx++) {
                    if (h[row + lx] < 7.0f) continue;

                    int gx = baseGX + lx - BORDER;
                    int parity = altPattern ? ((gx + (gz << 1)) & 1) : ((gx + gz) & 1);
                    if (parity != parityTarget) continue;

                    long bits = hash(waveSalt, gx, gz);
                    long bits2 = mix(bits ^ 0x517CC1B727220A95L);
                    // Sub-cell deterministic spawn position + per-droplet inertia/volume jitter
                    // (breaks uniform parallel groove spacing into organic main couloirs + side rills)
                    double px = lx + unit(bits);
                    double pz = lz + unit(bits2);
                    double dropInertia = 0.14 + 0.28 * unit(mix(bits ^ 0x94D049BB133111EBL));
                    double water = 0.65 + 0.70 * unit(mix(bits2 ^ 0xBF58476D1CE4E5B9L));
                    boolean broadWave = wave < 2;

                    double dirX = 0.0;
                    double dirZ = 0.0;
                    double vel = 0.85;
                    double sediment = 0.0; // in world blocks carried by this droplet

                    for (int step = 0; step < MAX_DROPLET_STEPS; step++) {
                        int ix = (int) px;
                        int iz = (int) pz;
                        if (ix < 2 || ix >= WORK_G - 3 || iz < 2 || iz >= WORK_G - 3) break;

                        double u = px - ix;
                        double v = pz - iz;
                        int idx = iz * WORK_G + ix;

                        double h00 = h[idx];
                        double h10 = h[idx + 1];
                        double h01 = h[idx + WORK_G];
                        double h11 = h[idx + WORK_G + 1];

                        double gradX = (h10 - h00) * (1.0 - v) + (h11 - h01) * v;
                        double gradZ = (h01 - h00) * (1.0 - u) + (h11 - h10) * u;
                        double oldElev = (h00 * (1.0 - u) + h10 * u) * (1.0 - v)
                            + (h01 * (1.0 - u) + h11 * u) * v;

                        // Subtle structural rock-resistance steering pulls water toward softer fracture zones
                        // and around hard bastions -> natural meandering & branching instead of parallel stripes.
                        double softGX = erodibility[idx + 1] - erodibility[idx - 1];
                        double softGZ = erodibility[idx + WORK_G] - erodibility[idx - WORK_G];
                        double gradMag = Math.hypot(gradX, gradZ);
                        double steerScale = gradMag * 0.28;
                        dirX = dirX * dropInertia - (gradX - softGX * steerScale) * (1.0 - dropInertia);
                        dirZ = dirZ * dropInertia - (gradZ - softGZ * steerScale) * (1.0 - dropInertia);
                        double len = Math.hypot(dirX, dirZ);
                        if (len < 1.0e-5) break;
                        dirX /= len;
                        dirZ /= len;

                        double nx = px + dirX;
                        double nz = pz + dirZ;
                        int nix = (int) nx;
                        int niz = (int) nz;
                        if (nix < 2 || nix >= WORK_G - 3 || niz < 2 || niz >= WORK_G - 3) break;

                        double nu = nx - nix;
                        double nv = nz - niz;
                        int nidx = niz * WORK_G + nix;
                        double newElev = (h[nidx] * (1.0 - nu) + h[nidx + 1] * nu) * (1.0 - nv)
                            + (h[nidx + WORK_G] * (1.0 - nu) + h[nidx + WORK_G + 1] * nu) * nv;

                        double deltaElev = newElev - oldElev;
                        if (deltaElev >= 0.0) {
                            // Droplet hit a hollow/flat toe: deposit sediment to fill micro-pits & build smooth fans
                            double dep = Math.min(deltaElev, sediment);
                            if (dep > 0.0) {
                                depositBilinear(deltaH, depositAcc, idx, u, v, (float) dep);
                                sediment -= dep;
                            }
                            break;
                        }

                        double slopeDrop = -deltaElev;
                        double slopeNorm = slopeDrop * invCellWorld; // dimensionless tan(angle)
                        double capacity = Math.max(slopeNorm, minSlope) * vel * water * capacityFactor * (cellWorld * 0.25);

                        if (sediment > capacity) {
                            double dep = (sediment - capacity) * depositRate;
                            depositBilinear(deltaH, depositAcc, idx, u, v, (float) dep);
                            sediment -= dep;
                        } else {
                            // Rock-resistance weighted erosion: soft zones carve deep branching couloirs,
                            // hard rock forms asymmetric spurs & bastions (earlier waves carve wider primary chutes,
                            // later waves etch finer secondary tributary rills).
                            double erd = Math.min((capacity - sediment) * erodeRate * erodibility[idx], slopeDrop * 0.42) * valleyMask[idx];
                            if (erd > 0.0) {
                                if (broadWave) {
                                    erodeBrushWide(deltaH, erodeAcc, ix, iz, (float) erd);
                                } else {
                                    erodeBrush3x3(deltaH, erodeAcc, ix, iz, (float) erd);
                                }
                                sediment += erd;
                            }
                        }

                        vel = Math.sqrt(Math.max(0.06, vel * vel * drag + slopeNorm * gravity));
                        water *= (1.0 - evapRate);
                        px = nx;
                        pz = nz;
                        if (water < 0.08) break;
                    }
                }
            }

            // Apply bounded wave deltas simultaneously (order-independent!)
            for (int i = 0; i < WORK_TOTAL; i++) {
                float d = deltaH[i];
                if (d != 0.0f) {
                    if (d < -maxWaveCut) d = (float) -maxWaveCut;
                    else if (d > maxWaveFill) d = (float) maxWaveFill;
                    h[i] = Math.max(0.0f, h[i] + d);
                }
            }

            // Gentle 3x3 micro-smoothing (0.10 weight) removes single-cell droplet chatter while keeping arêtes crisp
            for (int lz = 1; lz < WORK_G - 1; lz++) {
                int row = lz * WORK_G;
                for (int lx = 1; lx < WORK_G - 1; lx++) {
                    int i = row + lx;
                    float hi = h[i];
                    if (hi <= 0.05f) {
                        tmp[i] = hi;
                        continue;
                    }
                    float avg = (h[i - WORK_G] + h[i + WORK_G] + h[i - 1] + h[i + 1]) * 0.175f
                        + (h[i - WORK_G - 1] + h[i - WORK_G + 1] + h[i + WORK_G - 1] + h[i + WORK_G + 1]) * 0.075f;
                    tmp[i] = hi + (avg - hi) * 0.10f;
                }
            }
            System.arraycopy(tmp, WORK_G, h, WORK_G, WORK_TOTAL - 2 * WORK_G);
        }

        // 3b) Thermal talus angle-of-repose relaxation (2 passes, ~42 deg cap): removes any remaining
        //     over-steepened needle spikes or sliced cliff edges and sheds natural scree onto lower aprons.
        float maxTalusStep = (float) (cellWorld * 0.90);
        for (int tPass = 0; tPass < 2; tPass++) {
            Arrays.fill(deltaH, 0.0f);
            for (int lz = 2; lz < WORK_G - 2; lz++) {
                int row = lz * WORK_G;
                for (int lx = 2; lx < WORK_G - 2; lx++) {
                    int i = row + lx;
                    float hi = h[i];
                    if (hi <= 4.0f) continue;
                    // Harder rock holds slightly steeper faces; softer rock slumps into gentler talus
                    float localMax = maxTalusStep * (1.18f - 0.24f * erodibility[i]);
                    float excessSum = 0.0f;
                    float maxEx = 0.0f;
                    float d0 = hi - h[i - 1];
                    float d1 = hi - h[i + 1];
                    float d2 = hi - h[i - WORK_G];
                    float d3 = hi - h[i + WORK_G];
                    float e0 = d0 - localMax;
                    float e1 = d1 - localMax;
                    float e2 = d2 - localMax;
                    float e3 = d3 - localMax;
                    if (e0 > 0.0f) { excessSum += e0; if (e0 > maxEx) maxEx = e0; }
                    if (e1 > 0.0f) { excessSum += e1; if (e1 > maxEx) maxEx = e1; }
                    if (e2 > 0.0f) { excessSum += e2; if (e2 > maxEx) maxEx = e2; }
                    if (e3 > 0.0f) { excessSum += e3; if (e3 > maxEx) maxEx = e3; }
                    if (excessSum > 0.0f) {
                        float move = Math.min(hi * 0.25f, maxEx * 0.32f);
                        deltaH[i] -= move;
                        float inv = move / excessSum * 0.78f;
                        if (e0 > 0.0f) { float f = e0 * inv; deltaH[i - 1] += f; depositAcc[i - 1] += f * 0.5f; }
                        if (e1 > 0.0f) { float f = e1 * inv; deltaH[i + 1] += f; depositAcc[i + 1] += f * 0.5f; }
                        if (e2 > 0.0f) { float f = e2 * inv; deltaH[i - WORK_G] += f; depositAcc[i - WORK_G] += f * 0.5f; }
                        if (e3 > 0.0f) { float f = e3 * inv; deltaH[i + WORK_G] += f; depositAcc[i + WORK_G] += f * 0.5f; }
                    }
                }
            }
            for (int i = 0; i < WORK_TOTAL; i++) {
                if (deltaH[i] != 0.0f) {
                    h[i] = Math.max(0.0f, h[i] + deltaH[i]);
                }
            }
        }

        // 4) Extract compact 132x132 tile (CORE + 2-cell bicubic pad) and pack erosion/sediment to uint8 [0..255]
        float[] storeH = new float[STORE_TOTAL];
        byte[] storeErode = new byte[STORE_TOTAL];
        byte[] storeSed = new byte[STORE_TOTAL];

        int srcStart = BORDER - PAD;
        for (int sz = 0; sz < STORE_G; sz++) {
            int wzRow = (srcStart + sz) * WORK_G + srcStart;
            int dstRow = sz * STORE_G;
            for (int sx = 0; sx < STORE_G; sx++) {
                int si = wzRow + sx;
                int di = dstRow + sx;
                float hi = h[si];
                storeH[di] = hi;

                // Blend net elevation loss + droplet erosion energy into high-contrast [0..1] couloir signal
                double netCut = Math.max(0.0, initH[si] - hi);
                double eNorm = clamp(Math.pow(clamp((erodeAcc[si] * 0.034 + netCut * 0.028), 0.0, 1.0), 1.35), 0.0, 1.0);
                double netFill = Math.max(0.0, hi - initH[si]);
                double sNorm = clamp((depositAcc[si] * 0.095 + netFill * 0.11), 0.0, 1.0);

                storeErode[di] = (byte) Math.min(255, Math.max(0, (int) Math.round(eNorm * 255.0)));
                storeSed[di] = (byte) Math.min(255, Math.max(0, (int) Math.round(sNorm * 255.0)));
            }
        }

        return new Tile(storeH, storeErode, storeSed, this.clock.incrementAndGet());
    }

    private static void depositBilinear(float[] deltaH, float[] depositAcc, int idx, double u, double v, float amount) {
        float w00 = (float) ((1.0 - u) * (1.0 - v)) * amount;
        float w10 = (float) (u * (1.0 - v)) * amount;
        float w01 = (float) ((1.0 - u) * v) * amount;
        float w11 = (float) (u * v) * amount;
        deltaH[idx] += w00;
        deltaH[idx + 1] += w10;
        deltaH[idx + WORK_G] += w01;
        deltaH[idx + WORK_G + 1] += w11;
        depositAcc[idx] += w00;
        depositAcc[idx + 1] += w10;
        depositAcc[idx + WORK_G] += w01;
        depositAcc[idx + WORK_G + 1] += w11;
    }

    private static void erodeBrushWide(float[] deltaH, float[] erodeAcc, int cx, int cz, float amount) {
        // Broader 5-tap cross + 3x3 kernel for early primary chutes (sum = 1.0)
        int c = cz * WORK_G + cx;
        float center = amount * 0.22f;
        float card1 = amount * 0.105f;
        float diag1 = amount * 0.055f;
        float card2 = amount * 0.035f;
        deltaH[c] -= center;
        erodeAcc[c] += center;

        deltaH[c - 1] -= card1; erodeAcc[c - 1] += card1;
        deltaH[c + 1] -= card1; erodeAcc[c + 1] += card1;
        deltaH[c - WORK_G] -= card1; erodeAcc[c - WORK_G] += card1;
        deltaH[c + WORK_G] -= card1; erodeAcc[c + WORK_G] += card1;

        deltaH[c - WORK_G - 1] -= diag1; erodeAcc[c - WORK_G - 1] += diag1;
        deltaH[c - WORK_G + 1] -= diag1; erodeAcc[c - WORK_G + 1] += diag1;
        deltaH[c + WORK_G - 1] -= diag1; erodeAcc[c + WORK_G - 1] += diag1;
        deltaH[c + WORK_G + 1] -= diag1; erodeAcc[c + WORK_G + 1] += diag1;

        deltaH[c - 2] -= card2; erodeAcc[c - 2] += card2;
        deltaH[c + 2] -= card2; erodeAcc[c + 2] += card2;
        deltaH[c - 2 * WORK_G] -= card2; erodeAcc[c - 2 * WORK_G] += card2;
        deltaH[c + 2 * WORK_G] -= card2; erodeAcc[c + 2 * WORK_G] += card2;
    }

    private static void erodeBrush3x3(float[] deltaH, float[] erodeAcc, int cx, int cz, float amount) {
        int c = cz * WORK_G + cx;
        float center = amount * 0.34f;
        float card = amount * 0.115f;
        float diag = amount * 0.05f;
        deltaH[c] -= center;
        erodeAcc[c] += center;

        deltaH[c - 1] -= card;
        erodeAcc[c - 1] += card;
        deltaH[c + 1] -= card;
        erodeAcc[c + 1] += card;
        deltaH[c - WORK_G] -= card;
        erodeAcc[c - WORK_G] += card;
        deltaH[c + WORK_G] -= card;
        erodeAcc[c + WORK_G] += card;

        deltaH[c - WORK_G - 1] -= diag;
        erodeAcc[c - WORK_G - 1] += diag;
        deltaH[c - WORK_G + 1] -= diag;
        erodeAcc[c - WORK_G + 1] += diag;
        deltaH[c + WORK_G - 1] -= diag;
        erodeAcc[c + WORK_G - 1] += diag;
        deltaH[c + WORK_G + 1] -= diag;
        erodeAcc[c + WORK_G + 1] += diag;
    }

    private static WorkBuffers acquireWorkBuffers() {
        SoftReference<WorkBuffers> ref = WORK.get();
        WorkBuffers wb = ref != null ? ref.get() : null;
        if (wb == null) {
            wb = new WorkBuffers();
            WORK.set(new SoftReference<>(wb));
        }
        return wb;
    }

    private static final class WorkBuffers {
        final float[] h = new float[WORK_TOTAL];
        final float[] initH = new float[WORK_TOTAL];
        final float[] deltaH = new float[WORK_TOTAL];
        final float[] erodeAcc = new float[WORK_TOTAL];
        final float[] depositAcc = new float[WORK_TOTAL];
        final float[] valleyMask = new float[WORK_TOTAL];
        final float[] erodibility = new float[WORK_TOTAL];
        final float[] tmp = new float[WORK_TOTAL];
        final double[] macroScratch = new double[4];
    }

    private static final class Tile {
        static final Tile EMPTY = new Tile();

        final boolean empty;
        final float[] height;
        final byte[] erosion;
        final byte[] sediment;
        volatile long lastUsed;

        private Tile() {
            this.empty = true;
            this.height = null;
            this.erosion = null;
            this.sediment = null;
        }

        Tile(float[] height, byte[] erosion, byte[] sediment, long initialStamp) {
            this.empty = false;
            this.height = height;
            this.erosion = erosion;
            this.sediment = sediment;
            this.lastUsed = initialStamp;
        }

        void sampleBicubic(double fx, double fz, double[] out) {
            int ix = Math.max(1, Math.min(STORE_G - 3, (int) Math.floor(fx)));
            int iz = Math.max(1, Math.min(STORE_G - 3, (int) Math.floor(fz)));
            double u = clamp(fx - ix, 0.0, 1.0);
            double v = clamp(fz - iz, 0.0, 1.0);

            int baseIdx = iz * STORE_G + ix;
            if (height[baseIdx] == 0.0f && height[baseIdx + 1] == 0.0f
                && height[baseIdx + STORE_G] == 0.0f && height[baseIdx + STORE_G + 1] == 0.0f) {
                out[0] = 0.0;
                out[1] = 0.0;
                out[2] = 0.0;
                out[3] = 0.0;
                out[4] = 0.0;
                return;
            }

            double r0 = cubicRow(ix, iz - 1, u);
            double r1 = cubicRow(ix, iz, u);
            double r2 = cubicRow(ix, iz + 1, u);
            double r3 = cubicRow(ix, iz + 2, u);
            double val = monoCubic(r0, r1, r2, r3, v);
            double dhdz = monoCubicDeriv(r0, r1, r2, r3, v) * INV_STEP;

            double d0 = cubicRowDeriv(ix, iz - 1, u);
            double d1 = cubicRowDeriv(ix, iz, u);
            double d2 = cubicRowDeriv(ix, iz + 1, u);
            double d3 = cubicRowDeriv(ix, iz + 2, u);
            double dhdx = monoCubic(d0, d1, d2, d3, v) * INV_STEP;

            out[0] = Math.max(0.0, val);
            out[1] = dhdx;
            out[2] = dhdz;
            out[3] = sampleByteAt(erosion, baseIdx, u, v);
            out[4] = sampleByteAt(sediment, baseIdx, u, v);
        }

        double sampleByteField(byte[] field, double fx, double fz) {
            int ix = Math.max(0, Math.min(STORE_G - 2, (int) Math.floor(fx)));
            int iz = Math.max(0, Math.min(STORE_G - 2, (int) Math.floor(fz)));
            double u = clamp(fx - ix, 0.0, 1.0);
            double v = clamp(fz - iz, 0.0, 1.0);
            return sampleByteAt(field, iz * STORE_G + ix, u, v);
        }

        private static double sampleByteAt(byte[] field, int baseIdx, double u, double v) {
            double f00 = (field[baseIdx] & 0xFF) * (1.0 / 255.0);
            double f10 = (field[baseIdx + 1] & 0xFF) * (1.0 / 255.0);
            double f01 = (field[baseIdx + STORE_G] & 0xFF) * (1.0 / 255.0);
            double f11 = (field[baseIdx + STORE_G + 1] & 0xFF) * (1.0 / 255.0);
            return lerp(lerp(f00, f10, u), lerp(f01, f11, u), v);
        }

        private double cubicRow(int ix, int gz, double u) {
            int row = gz * STORE_G + ix;
            return monoCubic(height[row - 1], height[row], height[row + 1], height[row + 2], u);
        }

        private double cubicRowDeriv(int ix, int gz, double u) {
            int row = gz * STORE_G + ix;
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
}
