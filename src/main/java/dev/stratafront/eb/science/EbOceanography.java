package dev.stratafront.eb.science;

import dev.stratafront.eb.core.EbCoords;
import java.util.ArrayDeque;
import java.util.Arrays;

/**
 * EB-S1 Oceanography (O1): bounded multi-source D4 BFS masks (OceanFine and OceanCoarse),
 * mixed-layer heat capacity & sea-surface/ice-deficit diagnostics, plus the standalone
 * 1D monochromatic linear wave dispersion & shoaling verification problem W
 * per research/oceanography/*.md.
 */
public final class EbOceanography {
    public static final int FINE_MAX_STEPS_K = 16;
    public static final double FINE_DEEP_THRESHOLD_M = 64.0;

    public static final int COARSE_MAX_STEPS_K = 4;
    public static final double COARSE_DEEP_THRESHOLD_M = 256.0;

    public static final double RHO_SEAWATER_THERMAL = 1025.0; // kg/m^3
    public static final double CP_SEAWATER = 3990.0;          // J/(kg*K)
    public static final double C_ATMOSPHERE = 1.0e7;          // J/(m^2*K)
    public static final double FREEZING_POINT_C = -1.8;       // °C

    /** Result of bounded multi-source D4 ocean connectivity BFS over a window [0..nx) x [0..nz). */
    public record OceanMaskWindow(int nx, int nz, boolean[] isOcean, int[] depthDist) {
        public boolean oceanAt(int x, int z) {
            return isOcean[z * nx + x];
        }

        public int distanceAt(int x, int z) {
            return depthDist[z * nx + x];
        }
    }

    /** Monthly marine thermal diagnostics for an OceanCoarse cell per O1 §2. */
    public record MarineThermalState(
            double depthM,
            double mixedDepthM,
            double waterHeatCapacity,
            double totalHeatCapacity,
            double[] sstOpenC,       // 12 months
            double[] sstClampedC,    // 12 months: max(-1.8, thetaBar)
            double[] seaIceDeficitJ, // 12 months: Cw * max(0, -1.8 - thetaBar)
            boolean[] coldPotential  // 12 months: seaIceDeficit > 0
    ) {}

    /** Standalone 1D wave shoaling transect result per O1 §3 (not part of EB-S1 chunk DAG). */
    public record WaveSectionResult(
            double depthM,
            double wavenumberPerM,
            double phaseSpeedMps,
            double groupSpeedMps,
            double heightOutM,
            double fluxInWPerM,
            double fluxOutWPerM,
            double fluxLossWPerM
    ) {}

    private EbOceanography() {}

    /**
     * Evaluates bounded multi-source D4 BFS ocean mask on target window [0..nx) x [0..nz)
     * given H0 on the halo-expanded grid [0..nx+2K) x [0..nz+2K) where core (x, z) maps to (x+K, z+K).
     *
     * <p>Strictly requires {@code H0 < 0} for graph vertices (H0 == 0 is excluded) and {@code H0 <= -deepThresholdM}
     * for distance-0 sources, expanding only across shared D4 faces up to {@code maxStepsK} steps.</p>
     */
    public static OceanMaskWindow computeBoundedMask(
            double[] expandedH0,
            int nx,
            int nz,
            double deepThresholdM,
            int maxStepsK
    ) {
        int expW = nx + 2 * maxStepsK;
        int expH = nz + 2 * maxStepsK;
        if (expandedH0.length != expW * expH) {
            throw new IllegalArgumentException("Expected expandedH0 length " + (expW * expH) + ", got " + expandedH0.length);
        }

        int[] dist = new int[expW * expH];
        Arrays.fill(dist, maxStepsK + 1);
        ArrayDeque<Integer> queue = new ArrayDeque<>();

        for (int ez = 0; ez < expH; ez++) {
            int row = ez * expW;
            for (int ex = 0; ex < expW; ex++) {
                int idx = row + ex;
                if (expandedH0[idx] <= -deepThresholdM) {
                    dist[idx] = 0;
                    queue.addLast(idx);
                }
            }
        }

        final int[] dx4 = { -1, 1, 0, 0 };
        final int[] dz4 = { 0, 0, -1, 1 };

        while (!queue.isEmpty()) {
            int cur = queue.removeFirst();
            int d = dist[cur];
            if (d >= maxStepsK) continue;
            int cx = cur % expW;
            int cz = cur / expW;
            int nextD = d + 1;
            for (int dir = 0; dir < 4; dir++) {
                int nxIdx = cx + dx4[dir];
                int nzIdx = cz + dz4[dir];
                if (nxIdx < 0 || nxIdx >= expW || nzIdx < 0 || nzIdx >= expH) continue;
                int nFlat = nzIdx * expW + nxIdx;
                if (dist[nFlat] <= maxStepsK) continue;
                // Strict H0 < 0 check (H0 == 0 does not conduct ocean connectivity)
                if (expandedH0[nFlat] < 0.0) {
                    dist[nFlat] = nextD;
                    queue.addLast(nFlat);
                }
            }
        }

        boolean[] coreOcean = new boolean[nx * nz];
        int[] coreDist = new int[nx * nz];
        for (int z = 0; z < nz; z++) {
            int expRow = (z + maxStepsK) * expW + maxStepsK;
            int coreRow = z * nx;
            for (int x = 0; x < nx; x++) {
                int d = dist[expRow + x];
                coreDist[coreRow + x] = d;
                coreOcean[coreRow + x] = d <= maxStepsK;
            }
        }
        return new OceanMaskWindow(nx, nz, coreOcean, coreDist);
    }

    /** Computes mixed-layer water heat capacity Cw and total column heat capacity C = Ca + Cw for an OceanCoarse cell. */
    public static double totalHeatCapacity(double h0Meters, double maxMixedLayerDepthM) {
        double depth = StrictMath.max(0.0, -h0Meters);
        double hm = StrictMath.min(depth, maxMixedLayerDepthM);
        return C_ATMOSPHERE + RHO_SEAWATER_THERMAL * CP_SEAWATER * hm;
    }

    /** Derives monthly SST and sea-ice energy deficit diagnostics from raw pre-exchange monthly temperatures thetaBar[12]. */
    public static MarineThermalState buildMarineThermalState(double h0Meters, double maxMixedLayerDepthM, double[] rawThetaBar12) {
        double depth = StrictMath.max(0.0, -h0Meters);
        double hm = StrictMath.min(depth, maxMixedLayerDepthM);
        double cw = RHO_SEAWATER_THERMAL * CP_SEAWATER * hm;
        double cTot = C_ATMOSPHERE + cw;

        double[] sstOpen = new double[12];
        double[] sst = new double[12];
        double[] deficit = new double[12];
        boolean[] cold = new boolean[12];
        for (int m = 0; m < 12; m++) {
            double tb = EbCoords.canonicalFinite(rawThetaBar12[m], "thetaBar");
            sstOpen[m] = tb;
            sst[m] = EbCoords.canonicalZero(StrictMath.max(FREEZING_POINT_C, tb));
            double def = cw * StrictMath.max(0.0, FREEZING_POINT_C - tb);
            deficit[m] = EbCoords.canonicalZero(def);
            cold[m] = def > 0.0;
        }
        return new MarineThermalState(depth, hm, cw, cTot, sstOpen, sst, deficit, cold);
    }

    /**
     * Standalone verification problem W (oceanography/SPECIFICATION.md §3 & ALGORITHM.md):
     * 1D monochromatic linear wave shoaling & depth-limited breaking dissipation with 48-step bisection.
     */
    public static WaveSectionResult[] solveWaveProfile(double[] depthsM, double initialHeightM, double periodSec) {
        if (depthsM == null || depthsM.length == 0) {
            return new WaveSectionResult[0];
        }
        if (depthsM[0] < 50.0) {
            throw new IllegalArgumentException("Wave profile initial depth must be >= 50 m: " + depthsM[0]);
        }
        double omega = (2.0 * StrictMath.PI) / periodSec;
        double g = 9.81;

        int validCount = 0;
        while (validCount < depthsM.length && depthsM[validCount] >= 0.05) {
            validCount++;
        }

        WaveSectionResult[] results = new WaveSectionResult[validCount];
        double wIn = 0.0;
        for (int idx = 0; idx < validCount; idx++) {
            double h = depthsM[idx];
            double y = (omega * omega * h) / g;
            // Solve u * tanh(u) = y on [0, 1 + y] with 48 fixed bisection iterations
            double lo = 0.0;
            double hi = 1.0 + y;
            for (int iter = 0; iter < 48; iter++) {
                double mid = 0.5 * (lo + hi);
                double val = mid * StrictMath.tanh(mid);
                if (val < y) {
                    lo = mid;
                } else {
                    hi = mid;
                }
            }
            double u = 0.5 * (lo + hi);
            double k = u / h;
            double c = omega / k;
            double twoU = 2.0 * u;
            double ratio;
            if (twoU > 40.0) {
                ratio = 0.0;
            } else if (twoU < 1.0e-4) {
                double sq = twoU * twoU;
                ratio = 1.0 - sq / 6.0 + (7.0 * sq * sq) / 360.0;
            } else {
                ratio = twoU / StrictMath.sinh(twoU);
            }
            double cg = 0.5 * c * (1.0 + ratio);

            if (idx == 0) {
                double e0 = (RHO_SEAWATER_THERMAL * g * initialHeightM * initialHeightM) / 8.0;
                wIn = e0 * cg;
            }

            double hFree = StrictMath.sqrt((8.0 * wIn) / (RHO_SEAWATER_THERMAL * g * cg));
            double hCap = 0.78 * h;
            double hOut;
            double wOut;
            double wLoss;
            if (hFree <= hCap) {
                hOut = hFree;
                wOut = wIn;
                wLoss = 0.0;
            } else {
                hOut = hCap;
                wOut = (RHO_SEAWATER_THERMAL * g * hOut * hOut * cg) / 8.0;
                wLoss = wIn - wOut;
            }

            results[idx] = new WaveSectionResult(h, k, c, cg, hOut, wIn, wOut, EbCoords.canonicalZero(wLoss));
            wIn = wOut;
        }
        return results;
    }
}
