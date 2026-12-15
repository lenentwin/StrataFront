package dev.stratafront.eb.science;

import dev.stratafront.eb.core.EbCoords;
import dev.stratafront.eb.core.EbPhilox;
import java.util.ArrayList;
import java.util.List;

/**
 * EB-S1 Ecology (E1) and Local Graphical Point-Process Projection (P-E1):
 * 5 plant functional groups (warm trees, temperate broadleaf, cold conifers, low shrubs, herbs),
 * bioclimatic heat/moisture/root/drought suitability, analytical Tilman habitat equilibrium,
 * and discrete block-grid Matérn II hard-core thinning over halo T = C (+) 18 blocks
 * per research/ecology/*.md.
 */
public final class EbEcology {
    public static final int PFT_WARM_TREE = 0;
    public static final int PFT_TEMP_BROADLEAF = 1;
    public static final int PFT_COLD_CONIFER = 2;
    public static final int PFT_LOW_SHRUB = 3;
    public static final int PFT_HERB = 4;

    public static final int MAX_CROWN_RADIUS_BLOCKS = 6;
    public static final int MAX_CONFLICT_SEARCH_BLOCKS = 12;
    public static final int TOTAL_CANDIDATE_HALO_BLOCKS = MAX_CROWN_RADIUS_BLOCKS + MAX_CONFLICT_SEARCH_BLOCKS; // 18

    private static final double[] LAMBDA_MAX = { 0.28, 0.24, 0.18, 0.10, 0.60 };
    private static final double[] MU_LOSS = { 0.020, 0.020, 0.018, 0.10, 0.30 };

    private static final int[] TREE_RADII = { 2, 4, 6 };
    private static final int[][] TREE_HEIGHTS = {
        { 9, 17, 26 }, // Group 1: warm-loving trees
        { 6, 11, 18 }, // Group 2: temperate broadleaf
        { 8, 15, 23 }  // Group 3: cold-tolerant conifers
    };

    /** Potential equilibrium cover on a 512 m cell per ecology/SPECIFICATION.md. */
    public record EcologyCellState(
            boolean applicableLand,
            boolean demandAssessable,
            double tColdestC,
            double tWarmestC,
            double gdd5,
            double gdd0,
            double moistureIndexM,
            int maxDryStreakD,
            double rootDepthZM,
            double wetFractionW,
            double[] dryCoverF, // length 5: F1..F5 on dry land fraction
            double dryFreeF,    // Ffree on dry land fraction (sum F1..F5 + Ffree == 1)
            int dominantTreeGroup1To3 // 1..3 if Ftree > 0, else 0
    ) {
        public double fTreeDry() {
            return dryCoverF[0] + dryCoverF[1] + dryCoverF[2];
        }

        public double fShrubDry() {
            return dryCoverF[3];
        }

        public double fHerbDry() {
            return dryCoverF[4];
        }
    }

    /** Accepted tree instance produced by P-E1 Matérn II thinning with global anchor (bx, bz). */
    public record AcceptedTree(
            long bx,
            long bz,
            int treeGroup1To3,
            int sizeTier0To2,
            int crownRadiusBlocks,
            int heightBlocks,
            long unsignedPriority,
            double orientationRad
    ) {}

    /** Low-cover outcome on a free block column (bx, bz): 0=none, 1=shrub, 2=herb. */
    public static final byte LOW_COVER_NONE = 0;
    public static final byte LOW_COVER_SHRUB = 1;
    public static final byte LOW_COVER_HERB = 2;

    /** Result of P-E1 over a block rectangle C = [minBx..minBx+sizeX-1] x [minBz..minBz+sizeZ-1]. */
    public record ChunkFloraPlan(
            long minBx,
            long minBz,
            int sizeX,
            int sizeZ,
            List<AcceptedTree> treesIntersectingC,
            byte[] lowCoverOnC,
            int rejectedTreeBoundsCount
    ) {}

    /** Callback supplying block-level static column eligibility for P-E1 before decoration. */
    public interface BlockColumnEligibility {
        /** True if block column (bx, bz) is dry, non-ice, has solid ground support, and Z_root > 0. */
        boolean canHostPlant(long bx, long bz);

        /** True if central trunk at (bx, bz) fits cleanly within allowed Y projection without hitting static obstructions. */
        boolean trunkFitsHeight(long bx, long bz, int treeHeightBlocks);

        /** Masked visual dry PFT shares [f1, f2, f3, f4, f5] interpolated from 4 fine centers, or null if inapplicable. */
        double[] visualDrySharesAt(long bx, long bz);
    }

    private EbEcology() {}

    /** Evaluates E1 potential equilibrium vegetation cover on a single 512 m cell. */
    public static EcologyCellState evaluateCell(
            boolean isOcean,
            boolean isGlacier,
            double wetFractionW,
            double[] t2mC,
            double[] et0Mm,
            double[] etaMm,
            double rootDepthZM
    ) {
        if (isOcean || isGlacier || wetFractionW >= 1.0) {
            return new EcologyCellState(
                false, false, 0.0, 0.0, 0.0, 0.0, 0.0, 0, 0.0,
                isOcean ? 1.0 : EbCoords.clamp(wetFractionW, 0.0, 1.0),
                new double[5], 0.0, 0
            );
        }

        double tc = Double.POSITIVE_INFINITY;
        double tw = Double.NEGATIVE_INFINITY;
        double g5 = 0.0;
        double g0 = 0.0;
        double eWarmSum = 0.0;
        double etaWarmSum = 0.0;
        boolean[] dryMonth = new boolean[12];

        for (int m = 0; m < 12; m++) {
            double tm = t2mC[m];
            int dm = EbCoords.MONTH_DAYS[m];
            if (tm < tc) tc = tm;
            if (tm > tw) tw = tm;
            if (tm > 5.0) g5 += dm * (tm - 5.0);
            if (tm > 0.0) {
                g0 += dm * tm;
                eWarmSum += et0Mm[m];
                etaWarmSum += etaMm[m];
            }
            dryMonth[m] = (tm > 5.0) && (et0Mm[m] > 1.0e-9) && (etaMm[m] < 0.35 * et0Mm[m]);
        }

        int maxDryStreak = computeCyclicStreak(dryMonth);
        if (eWarmSum <= 1.0e-9) {
            // No assessable evaporative demand -> return zeros with explicit demandAssessable=false flag (NOT desert)
            return new EcologyCellState(
                true, false, tc, tw, EbCoords.canonicalZero(g5), EbCoords.canonicalZero(g0),
                0.0, maxDryStreak, rootDepthZM, wetFractionW,
                new double[5], 1.0, 0
            );
        }

        double mIndex = EbCoords.clamp(etaWarmSum / eWarmSum, 0.0, 1.0);
        double[] fDry = new double[5];
        double fFree = 1.0;

        if (rootDepthZM > 0.0 && mIndex > 0.0) {
            double s1 = ramp(tc, 10.0, 18.0) * ramp(tw, 15.0, 22.0)
                * ramp(mIndex, 0.35, 0.82) * ramp(rootDepthZM, 0.10, 0.60)
                * (1.0 - ramp(maxDryStreak, 2.0, 8.0));

            double s2 = ramp(tc, -19.0, -11.0) * (1.0 - ramp(tc, 10.0, 18.0)) * ramp(g5, 1000.0, 1400.0)
                * ramp(mIndex, 0.32, 0.75) * ramp(rootDepthZM, 0.08, 0.55)
                * (1.0 - ramp(maxDryStreak, 3.0, 9.0));

            double s3 = ramp(tc, -37.0, -28.0) * (1.0 - ramp(tc, -5.0, 4.0)) * ramp(g5, 250.0, 450.0)
                * ramp(mIndex, 0.30, 0.68) * ramp(rootDepthZM, 0.05, 0.40)
                * (1.0 - ramp(maxDryStreak, 3.0, 9.0));

            double s4 = ramp(g0, 40.0, 180.0)
                * ramp(mIndex, 0.08, 0.38) * ramp(rootDepthZM, 0.01, 0.20);

            double s5 = ramp(g0, 20.0, 160.0)
                * ramp(mIndex, 0.10, 0.50) * ramp(rootDepthZM, 0.0, 0.12);

            double[] s = { s1, s2, s3, s4, s5 };
            double[] v = new double[5];
            double vSum = 0.0;
            for (int i = 0; i < 5; i++) {
                v[i] = (LAMBDA_MAX[i] * s[i]) / MU_LOSS[i];
                vSum += v[i];
            }
            fFree = EbCoords.canonicalZero(1.0 / (1.0 + vSum));
            for (int i = 0; i < 5; i++) {
                fDry[i] = EbCoords.canonicalZero(v[i] * fFree);
            }
        }

        int domTree = 0;
        double bestTree = 0.0;
        for (int i = 0; i < 3; i++) {
            if (fDry[i] > bestTree) {
                bestTree = fDry[i];
                domTree = i + 1;
            }
        }

        return new EcologyCellState(
            true,
            true,
            EbCoords.canonicalZero(tc),
            EbCoords.canonicalZero(tw),
            EbCoords.canonicalZero(g5),
            EbCoords.canonicalZero(g0),
            mIndex,
            maxDryStreak,
            rootDepthZM,
            wetFractionW,
            fDry,
            fFree,
            domTree
        );
    }

    /** Maximum length (<= 12) of consecutive true months wrapping across Dec -> Jan per ecology/SPECIFICATION.md §1. */
    public static int computeCyclicStreak(boolean[] mask12) {
        int cur = 0;
        int best = 0;
        for (int pass = 0; pass < 24; pass++) {
            if (mask12[pass % 12]) {
                cur++;
                if (cur > 12) cur = 12;
                if (cur > best) best = cur;
            } else {
                cur = 0;
            }
        }
        return best;
    }

    private static double ramp(double x, double a, double b) {
        return EbCoords.clamp((x - a) / (b - a), 0.0, 1.0);
    }

    /** Raw tree candidate record on T = C (+) 18 before Matérn II thinning. */
    public record RawTreeCandidate(
            long bx,
            long bz,
            int group1To3,
            int sizeTier0To2,
            int radiusBlocks,
            int heightBlocks,
            long unsignedPriority,
            double orientationRad
    ) {
        public int comparePriorityKey(RawTreeCandidate other) {
            int cp = Long.compareUnsigned(this.unsignedPriority, other.unsignedPriority);
            if (cp != 0) return cp;
            return EbCoords.compareLex(this.bx, this.bz, other.bx, other.bz);
        }
    }

    /** Exact integer Matérn II conflict predicate: 25 * (dx^2 + dz^2) <= 9 * (R_A + R_B)^2. */
    public static boolean treesConflict(long ax, long az, int rA, long bx, long bz, int rB) {
        long dx = ax - bx;
        long dz = az - bz;
        long dist2 = dx * dx + dz * dz;
        long rSum = rA + rB;
        return 25L * dist2 <= 9L * (rSum * rSum);
    }

    /**
     * Executes P-E1 Matérn II thinning on an arbitrary list of raw candidates (exposed directly for analytical tests!).
     * Returns only candidates inside [qMinX..qMaxX] x [qMinZ..qMaxZ] that do not conflict with ANY raw candidate of smaller key.
     */
    public static List<RawTreeCandidate> thinMaternII(
            List<RawTreeCandidate> allRawCandidatesOnT,
            long qMinX,
            long qMaxX,
            long qMinZ,
            long qMaxZ
    ) {
        List<RawTreeCandidate> survivors = new ArrayList<>();
        for (int i = 0; i < allRawCandidatesOnT.size(); i++) {
            RawTreeCandidate a = allRawCandidatesOnT.get(i);
            if (a.bx() < qMinX || a.bx() > qMaxX || a.bz() < qMinZ || a.bz() > qMaxZ) {
                continue;
            }
            boolean defeated = false;
            for (int j = 0; j < allRawCandidatesOnT.size(); j++) {
                if (i == j) continue;
                RawTreeCandidate b = allRawCandidatesOnT.get(j);
                long adx = StrictMath.abs(a.bx() - b.bx());
                long adz = StrictMath.abs(a.bz() - b.bz());
                if (adx > MAX_CONFLICT_SEARCH_BLOCKS || adz > MAX_CONFLICT_SEARCH_BLOCKS) continue;
                if (treesConflict(a.bx(), a.bz(), a.radiusBlocks(), b.bx(), b.bz(), b.radiusBlocks())
                        && b.comparePriorityKey(a) < 0) {
                    defeated = true;
                    break;
                }
            }
            if (!defeated) {
                survivors.add(a);
            }
        }
        return survivors;
    }

    /**
     * Generates the deterministic P-E1 flora plan for block rectangle C = [minBx..minBx+sizeX-1] x [minBz..minBz+sizeZ-1],
     * expanding Q = C (+) 6 and T = C (+) 18 per ecology/ALGORITHM.md §2.
     */
    public static ChunkFloraPlan planFloraForRect(
            long worldSeed64,
            long minBx,
            long minBz,
            int sizeX,
            int sizeZ,
            BlockColumnEligibility eligibility
    ) {
        long qMinX = minBx - MAX_CROWN_RADIUS_BLOCKS;
        long qMaxX = minBx + sizeX - 1 + MAX_CROWN_RADIUS_BLOCKS;
        long qMinZ = minBz - MAX_CROWN_RADIUS_BLOCKS;
        long qMaxZ = minBz + sizeZ - 1 + MAX_CROWN_RADIUS_BLOCKS;

        long tMinX = minBx - TOTAL_CANDIDATE_HALO_BLOCKS;
        long tMaxX = minBx + sizeX - 1 + TOTAL_CANDIDATE_HALO_BLOCKS;
        long tMinZ = minBz - TOTAL_CANDIDATE_HALO_BLOCKS;
        long tMaxZ = minBz + sizeZ - 1 + TOTAL_CANDIDATE_HALO_BLOCKS;

        int tW = (int) (tMaxX - tMinX + 1);
        int tH = (int) (tMaxZ - tMinZ + 1);

        // Dense 2D grid index of raw candidates on T for O(1) 25x25 neighborhood lookup
        RawTreeCandidate[] rawGrid = new RawTreeCandidate[tW * tH];
        int rejectedBounds = 0;

        for (int tz = 0; tz < tH; tz++) {
            long bz = tMinZ + tz;
            int row = tz * tW;
            for (int tx = 0; tx < tW; tx++) {
                long bx = tMinX + tx;
                if (!eligibility.canHostPlant(bx, bz)) continue;
                double[] shares = eligibility.visualDrySharesAt(bx, bz);
                if (shares == null) continue;
                double fT = shares[0] + shares[1] + shares[2];
                if (fT <= 0.0) continue;

                int[] w1 = EbPhilox.words(worldSeed64, EbPhilox.STREAM_ECOLOGY, 0, 1, 0, bx, bz);
                double u0 = EbPhilox.wordToOpenUniform(w1[0]);
                if (!(u0 < 0.065 * fT)) continue;

                double u1 = EbPhilox.wordToOpenUniform(w1[1]);
                double target = u1 * fT;
                int group = 0;
                double acc = 0.0;
                int lastPositive = 1;
                for (int g = 0; g < 3; g++) {
                    if (shares[g] > 0.0) lastPositive = g + 1;
                    acc += shares[g];
                    if (acc > target) {
                        group = g + 1;
                        break;
                    }
                }
                if (group == 0) group = lastPositive;

                double u2 = EbPhilox.wordToOpenUniform(w1[2]);
                int sizeTier = u2 < 0.60 ? 0 : (u2 < 0.95 ? 1 : 2);
                int radius = TREE_RADII[sizeTier];
                int height = TREE_HEIGHTS[group - 1][sizeTier];

                if (!eligibility.trunkFitsHeight(bx, bz, height)) {
                    if (bx >= minBx && bx < minBx + sizeX && bz >= minBz && bz < minBz + sizeZ) {
                        rejectedBounds++;
                    }
                    continue;
                }

                long priority = w1[3] & 0xFFFFFFFFL;
                int orientWord = EbPhilox.word(worldSeed64, EbPhilox.STREAM_ECOLOGY, 0, 2, 0, bx, bz, 2);
                double orientRad = 2.0 * StrictMath.PI * EbPhilox.wordToOpenUniform(orientWord);

                rawGrid[row + tx] = new RawTreeCandidate(bx, bz, group, sizeTier, radius, height, priority, orientRad);
            }
        }

        List<AcceptedTree> accepted = new ArrayList<>();
        boolean[] trunkOccupiedOnC = new boolean[sizeX * sizeZ];

        int qStartTx = (int) (qMinX - tMinX);
        int qEndTx = (int) (qMaxX - tMinX);
        int qStartTz = (int) (qMinZ - tMinZ);
        int qEndTz = (int) (qMaxZ - tMinZ);

        for (int tz = qStartTz; tz <= qEndTz; tz++) {
            int row = tz * tW;
            for (int tx = qStartTx; tx <= qEndTx; tx++) {
                RawTreeCandidate a = rawGrid[row + tx];
                if (a == null) continue;

                boolean defeated = false;
                int nMinZ = StrictMath.max(0, tz - MAX_CONFLICT_SEARCH_BLOCKS);
                int nMaxZ = StrictMath.min(tH - 1, tz + MAX_CONFLICT_SEARCH_BLOCKS);
                int nMinX = StrictMath.max(0, tx - MAX_CONFLICT_SEARCH_BLOCKS);
                int nMaxX = StrictMath.min(tW - 1, tx + MAX_CONFLICT_SEARCH_BLOCKS);

                outer:
                for (int nz = nMinZ; nz <= nMaxZ; nz++) {
                    int nRow = nz * tW;
                    for (int nx = nMinX; nx <= nMaxX; nx++) {
                        if (nx == tx && nz == tz) continue;
                        RawTreeCandidate b = rawGrid[nRow + nx];
                        if (b == null) continue;
                        if (treesConflict(a.bx(), a.bz(), a.radiusBlocks(), b.bx(), b.bz(), b.radiusBlocks())
                                && b.comparePriorityKey(a) < 0) {
                            defeated = true;
                            break outer;
                        }
                    }
                }
                if (defeated) continue;

                // Keep only accepted trees whose crown box [bx-R..bx+R] x [bz-R..bz+R] intersects C
                int r = a.radiusBlocks();
                if (a.bx() + r >= minBx && a.bx() - r < minBx + sizeX
                        && a.bz() + r >= minBz && a.bz() - r < minBz + sizeZ) {
                    accepted.add(new AcceptedTree(
                        a.bx(), a.bz(), a.group1To3(), a.sizeTier0To2(),
                        r, a.heightBlocks(), a.unsignedPriority(), a.orientationRad()
                    ));
                    if (a.bx() >= minBx && a.bx() < minBx + sizeX && a.bz() >= minBz && a.bz() < minBz + sizeZ) {
                        trunkOccupiedOnC[(int) (a.bz() - minBz) * sizeX + (int) (a.bx() - minBx)] = true;
                    }
                }
            }
        }

        // Low cover trials on free columns of C (field = 2, lane 0 = shrub, lane 1 = herb)
        byte[] lowCover = new byte[sizeX * sizeZ];
        for (int lz = 0; lz < sizeZ; lz++) {
            long bz = minBz + lz;
            int cRow = lz * sizeX;
            for (int lx = 0; lx < sizeX; lx++) {
                int cIdx = cRow + lx;
                if (trunkOccupiedOnC[cIdx]) continue;
                long bx = minBx + lx;
                if (!eligibility.canHostPlant(bx, bz)) continue;
                double[] shares = eligibility.visualDrySharesAt(bx, bz);
                if (shares == null) continue;

                int[] w2 = EbPhilox.words(worldSeed64, EbPhilox.STREAM_ECOLOGY, 0, 2, 0, bx, bz);
                double uShrub = EbPhilox.wordToOpenUniform(w2[0]);
                if (uShrub < 0.08 * shares[3]) {
                    lowCover[cIdx] = LOW_COVER_SHRUB;
                } else {
                    double uHerb = EbPhilox.wordToOpenUniform(w2[1]);
                    if (uHerb < 0.45 * shares[4]) {
                        lowCover[cIdx] = LOW_COVER_HERB;
                    }
                }
            }
        }

        return new ChunkFloraPlan(minBx, minBz, sizeX, sizeZ, List.copyOf(accepted), lowCover, rejectedBounds);
    }
}
