package dev.stratafront.eb.science;

import dev.stratafront.eb.core.EbCoords;
import dev.stratafront.eb.core.EbProfile;
import dev.stratafront.eb.science.EbGeology.BedrockType;
import dev.stratafront.eb.science.EbGeology.MixedRegolith;
import dev.stratafront.eb.science.EbGeology.StratigraphicColumn;

/**
 * EB-S1 Geomorphology (M1): 4-step (4 x 250 yr = 1000 yr) mechanical bedrock weathering
 * (Heimsath et al. 1997) and nonlinear regularized D4 hillslope sediment transport
 * (Roering et al. 1999) with halo radius 8 fine cells per research/geomorphology/*.md.
 */
public final class EbGeomorphology {
    public static final int STEPS = 4;
    public static final double STEP_DT_YEARS = 250.0;
    public static final int HALO_PER_STEP = 2;
    public static final int TOTAL_HALO_CELLS = STEPS * HALO_PER_STEP; // 8 fine cells (4096 m)

    // 1 - 2^-40 safety factor against roundoff over-depletion (geomorphology/SPECIFICATION.md §3)
    private static final double DONOR_SAFETY_FACTOR = 1.0 - StrictMath.scalb(1.0, -40);

    /** Complete post-M1 hillslope state for a single 512 m cell. */
    public record SlopeCellState(
            StratigraphicColumn stratigraphy,
            double h0,
            double hs,
            double zr,
            double regolithDepthM,
            double[] solidMassM,
            BedrockType bedrockType,
            double bedrockCarbonateFraction,
            double exposedCarbonateM,
            double distanceToLowerContactM,
            double fractureIndex,
            double d50M,
            double mobileCarbonateFraction,
            boolean hasMobileMixture,
            double grossErosionM,
            double grossDepositionM,
            double bedrockWeatheringSolidM,
            double exposureAgeYr,
            boolean activeInM1,
            boolean crossedContact,
            boolean slopeRegularized,
            boolean donorLimited
    ) {}

    /** Window result over core [0..nx) x [0..nz) plus exact signed boundary solid-mass ledger. */
    public record SlopeWindowResult(
            int nx,
            int nz,
            long minHydroX,
            long minHydroZ,
            SlopeCellState[] cells,
            double[] netBoundaryOutMinusInSolidM3, // length 6: A * sum_boundary(F_out,k - F_in,k)
            double[] totalWeatheredSolidM3         // length 6: A * sum_core(w_k)
    ) {
        public SlopeCellState cellAt(int x, int z) {
            return cells[z * nx + x];
        }
    }

    private EbGeomorphology() {}

    /**
     * Solves 4 x 250-yr hillslope weathering and transport passes over core [minHydroX .. minHydroX+nx-1] x [minHydroZ .. minHydroZ+nz-1]
     * given StratigraphicColumns on the expanded grid [minHydroX-8 .. minHydroX+nx-1+8] x [minHydroZ-8 .. minHydroZ+nz-1+8].
     */
    public static SlopeWindowResult solveWindow(
            EbProfile profile,
            StratigraphicColumn[] expandedColumns,
            long minHydroX,
            long minHydroZ,
            int nx,
            int nz
    ) {
        return solveWindowCustomSteps(profile, expandedColumns, minHydroX, minHydroZ, nx, nz, STEPS, STEP_DT_YEARS);
    }

    /** Parameterized step count/dt solver (used both for nominal 4x250 yr and 4/8/16 convergence validation). */
    public static SlopeWindowResult solveWindowCustomSteps(
            EbProfile profile,
            StratigraphicColumn[] expandedColumns,
            long minHydroX,
            long minHydroZ,
            int nx,
            int nz,
            int steps,
            double dtYears
    ) {
        int totalHalo = steps * HALO_PER_STEP;
        int fullW = nx + 2 * totalHalo;
        int fullH = nz + 2 * totalHalo;
        if (expandedColumns.length != fullW * fullH) {
            throw new IllegalArgumentException(
                "Expected expandedColumns length " + (fullW * fullH) + " for halo " + totalHalo + ", got " + expandedColumns.length);
        }

        double phi = profile.regolithPorosity();
        double oneMinusPhi = 1.0 - phi;
        double invOneMinusPhi = 1.0 / oneMinusPhi;
        double diffusivityK = profile.hillslopeDiffusivity();
        double sc = profile.criticalSlope();
        double regC = profile.slopeRegThreshold();
        double p0 = profile.baseWeatheringRate();
        double hStar = profile.weatheringDecayDepthM();
        double dReset = profile.exposureResetMeters();
        double delta = EbCoords.HYDRO_DELTA_M;
        double area = EbCoords.HYDRO_AREA_M2;

        int totalCells = fullW * fullH;
        boolean[] active = new boolean[totalCells];
        double[] zr = new double[totalCells];
        double[] hSurf = new double[totalCells];
        double[][] m = new double[totalCells][EbGeology.ROCK_CLASS_COUNT];
        double[] grossErosion = new double[totalCells];
        double[] grossDeposition = new double[totalCells];
        double[] grossWeathered = new double[totalCells];
        double[] exposureAge = new double[totalCells];
        boolean[] crossedContact = new boolean[totalCells];
        boolean[] slopeRegFlag = new boolean[totalCells];
        boolean[] donorLimFlag = new boolean[totalCells];

        for (int idx = 0; idx < totalCells; idx++) {
            StratigraphicColumn col = expandedColumns[idx];
            active[idx] = col.h0() > 0.0;
            zr[idx] = col.initialZr();
            double[] initM = col.copyInitialSolidMassM();
            double mSum = 0.0;
            for (int k = 0; k < EbGeology.ROCK_CLASS_COUNT; k++) {
                m[idx][k] = initM[k];
                mSum += initM[k];
            }
            hSurf[idx] = zr[idx] + mSum * invOneMinusPhi;
            exposureAge[idx] = 0.0;
        }

        double[] zrPrim = new double[totalCells];
        double[] hPrim = new double[totalCells];
        double[] hRegPrim = new double[totalCells];
        double[] mTotPrim = new double[totalCells];
        double[][] mPrim = new double[totalCells][EbGeology.ROCK_CLASS_COUNT];
        boolean[] stepContactChanged = new boolean[totalCells];

        // Potential outgoing bulk regolith thickness r[idx][dir] for dir in {0:-X, 1:+X, 2:-Z, 3:+Z}
        double[][] rPot = new double[totalCells][4];
        boolean[][] regHit = new boolean[totalCells][4];
        double[] lambda = new double[totalCells];

        double[] netBoundaryOutMinusInM3 = new double[EbGeology.ROCK_CLASS_COUNT];
        double[] totalCoreWeatheredM3 = new double[EbGeology.ROCK_CLASS_COUNT];

        final int coreMinEx = totalHalo;
        final int coreMaxEx = totalHalo + nx - 1;
        final int coreMinEz = totalHalo;
        final int coreMaxEz = totalHalo + nz - 1;

        // Incident face traversal order: signed lexicographical neighbor (dx=-1, then dx=0&dz=-1, dx=0&dz=+1, dx=+1)
        final int[] neighborDx = { -1, 0, 0, +1 };
        final int[] neighborDz = { 0, -1, +1, 0 };
        // Direction index from p to neighbor: (-1,0)->0, (0,-1)->2, (0,+1)->3, (+1,0)->1
        final int[] pToNbrDir = { 0, 2, 3, 1 };
        // Direction index from neighbor back to p: (-1,0)->+X(1), (0,-1)->+Z(3), (0,+1)->-Z(2), (+1,0)->-X(0)
        final int[] nbrToPDir = { 1, 3, 2, 0 };

        int curMargin = 0;
        for (int step = 1; step <= steps; step++) {
            int rMinX = curMargin;
            int rMaxX = fullW - 1 - curMargin;
            int rMinZ = curMargin;
            int rMaxZ = fullH - 1 - curMargin;

            // Phase 1: Mechanical bedrock weathering on R
            for (int ez = rMinZ; ez <= rMaxZ; ez++) {
                int row = ez * fullW;
                for (int ex = rMinX; ex <= rMaxX; ex++) {
                    int idx = row + ex;
                    if (!active[idx]) {
                        zrPrim[idx] = zr[idx];
                        hPrim[idx] = hSurf[idx];
                        hRegPrim[idx] = 0.0;
                        mTotPrim[idx] = 0.0;
                        stepContactChanged[idx] = false;
                        System.arraycopy(m[idx], 0, mPrim[idx], 0, EbGeology.ROCK_CLASS_COUNT);
                        continue;
                    }
                    StratigraphicColumn col = expandedColumns[idx];
                    double curM = 0.0;
                    for (int k = 0; k < EbGeology.ROCK_CLASS_COUNT; k++) {
                        curM += m[idx][k];
                    }
                    double curHReg = curM * invOneMinusPhi;
                    BedrockType rockBefore = col.rockBelow(zr[idx]);
                    double pMax = p0 * rockBefore.weatheringFactor() * (1.0 + 0.5 * col.fractureIndex());
                    double wSolid = dtYears * pMax * StrictMath.exp(-curHReg / hStar);

                    double newZr = zr[idx] - wSolid;
                    double[] wk = wSolid > 0.0 ? col.intersectSlice(newZr, zr[idx]) : new double[EbGeology.ROCK_CLASS_COUNT];
                    BedrockType rockAfter = col.rockBelow(newZr);
                    boolean changedClass = rockAfter != rockBefore;
                    stepContactChanged[idx] = changedClass;
                    if (changedClass) {
                        crossedContact[idx] = true;
                    }

                    double newMTot = 0.0;
                    boolean inCore = ex >= coreMinEx && ex <= coreMaxEx && ez >= coreMinEz && ez <= coreMaxEz;
                    for (int k = 0; k < EbGeology.ROCK_CLASS_COUNT; k++) {
                        double updated = m[idx][k] + wk[k];
                        mPrim[idx][k] = updated;
                        newMTot += updated;
                        if (inCore) {
                            totalCoreWeatheredM3[k] += area * wk[k];
                        }
                    }
                    zrPrim[idx] = newZr;
                    mTotPrim[idx] = newMTot;
                    hRegPrim[idx] = newMTot * invOneMinusPhi;
                    hPrim[idx] = newZr + hRegPrim[idx];
                    grossWeathered[idx] += wSolid;
                }
            }

            // Phase 2: Potential outgoing thicknesses & donor limiter lambda on shrink(R, 1)
            int s1MinX = rMinX + 1;
            int s1MaxX = rMaxX - 1;
            int s1MinZ = rMinZ + 1;
            int s1MaxZ = rMaxZ - 1;
            for (int ez = s1MinZ; ez <= s1MaxZ; ez++) {
                int row = ez * fullW;
                for (int ex = s1MinX; ex <= s1MaxX; ex++) {
                    int idx = row + ex;
                    if (!active[idx]) {
                        lambda[idx] = 0.0;
                        for (int d = 0; d < 4; d++) {
                            rPot[idx][d] = 0.0;
                            regHit[idx][d] = false;
                        }
                        continue;
                    }
                    double hi = hPrim[idx];
                    double rSum = 0.0;
                    for (int f = 0; f < 4; f++) {
                        int nIdx = (ez + neighborDz[f]) * fullW + (ex + neighborDx[f]);
                        int dirCode = pToNbrDir[f];
                        if (!active[nIdx] || hi <= hPrim[nIdx]) {
                            rPot[idx][dirCode] = 0.0;
                            regHit[idx][dirCode] = false;
                            continue;
                        }
                        double s = (hi - hPrim[nIdx]) / delta;
                        double ratio = s / sc;
                        boolean capped = ratio > regC;
                        double clampedRatio = capped ? regC : ratio;
                        double q = (diffusivityK * s) / (1.0 - clampedRatio * clampedRatio);
                        double rVal = (q * dtYears) / delta;
                        rPot[idx][dirCode] = rVal;
                        regHit[idx][dirCode] = capped;
                        rSum += rVal;
                    }
                    if (rSum == 0.0) {
                        lambda[idx] = 1.0;
                    } else {
                        double avail = DONOR_SAFETY_FACTOR * StrictMath.min(hRegPrim[idx], hi);
                        if (avail < rSum) {
                            lambda[idx] = StrictMath.max(0.0, avail / rSum);
                            donorLimFlag[idx] = true;
                        } else {
                            lambda[idx] = 1.0;
                        }
                    }
                }
            }

            // Phase 3: Conservative flux assembly on shrink(R, 2) in canonical signed-lex face order
            int s2MinX = rMinX + 2;
            int s2MaxX = rMaxX - 2;
            int s2MinZ = rMinZ + 2;
            int s2MaxZ = rMaxZ - 2;
            double[] inSolid = new double[EbGeology.ROCK_CLASS_COUNT];
            double[] outSolid = new double[EbGeology.ROCK_CLASS_COUNT];

            for (int ez = s2MinZ; ez <= s2MaxZ; ez++) {
                int row = ez * fullW;
                for (int ex = s2MinX; ex <= s2MaxX; ex++) {
                    int idx = row + ex;
                    if (!active[idx]) {
                        continue;
                    }
                    for (int k = 0; k < EbGeology.ROCK_CLASS_COUNT; k++) {
                        inSolid[k] = 0.0;
                        outSolid[k] = 0.0;
                    }
                    double stepBulkIn = 0.0;
                    double stepBulkOut = 0.0;
                    boolean inCore = ex >= coreMinEx && ex <= coreMaxEx && ez >= coreMinEz && ez <= coreMaxEz;

                    for (int f = 0; f < 4; f++) {
                        int nex = ex + neighborDx[f];
                        int nez = ez + neighborDz[f];
                        int nIdx = nez * fullW + nex;
                        if (!active[nIdx]) continue;
                        boolean nbrInCore = nex >= coreMinEx && nex <= coreMaxEx && nez >= coreMinEz && nez <= coreMaxEz;
                        boolean crossesCoreBoundary = inCore && !nbrInCore;

                        double hp = hPrim[idx];
                        double hn = hPrim[nIdx];
                        if (hp > hn) {
                            // idx is donor -> nIdx is recipient
                            int dirCode = pToNbrDir[f];
                            if (regHit[idx][dirCode]) slopeRegFlag[idx] = true;
                            double u = lambda[idx] * rPot[idx][dirCode];
                            stepBulkOut += u;
                            double donorM = mTotPrim[idx];
                            if (donorM > 0.0 && u > 0.0) {
                                double solidScale = (oneMinusPhi * u) / donorM;
                                for (int k = 0; k < EbGeology.ROCK_CLASS_COUNT; k++) {
                                    double fk = solidScale * mPrim[idx][k];
                                    outSolid[k] += fk;
                                    if (crossesCoreBoundary) {
                                        netBoundaryOutMinusInM3[k] += area * fk;
                                    }
                                }
                            }
                        } else if (hn > hp) {
                            // nIdx is donor -> idx is recipient
                            int dirCode = nbrToPDir[f];
                            if (regHit[nIdx][dirCode]) slopeRegFlag[idx] = true;
                            double u = lambda[nIdx] * rPot[nIdx][dirCode];
                            stepBulkIn += u;
                            double donorM = mTotPrim[nIdx];
                            if (donorM > 0.0 && u > 0.0) {
                                double solidScale = (oneMinusPhi * u) / donorM;
                                for (int k = 0; k < EbGeology.ROCK_CLASS_COUNT; k++) {
                                    double fk = solidScale * mPrim[nIdx][k];
                                    inSolid[k] += fk;
                                    if (crossesCoreBoundary) {
                                        netBoundaryOutMinusInM3[k] -= area * fk;
                                    }
                                }
                            }
                        }
                    }

                    double nextMTot = 0.0;
                    for (int k = 0; k < EbGeology.ROCK_CLASS_COUNT; k++) {
                        // Mandatory grouping (m' + in) - out per geomorphology/ALGORITHM.md
                        double updated = (mPrim[idx][k] + inSolid[k]) - outSolid[k];
                        if (updated < 0.0) {
                            if (updated >= -1.0e-14) {
                                updated = 0.0;
                            } else {
                                throw new IllegalStateException("Negative solid mass in M1 at cell " + idx + ": " + updated);
                            }
                        }
                        m[idx][k] = EbCoords.canonicalZero(updated);
                        nextMTot += m[idx][k];
                    }
                    zr[idx] = EbCoords.canonicalFinite(zrPrim[idx], "zr");
                    hSurf[idx] = EbCoords.canonicalFinite(zr[idx] + nextMTot * invOneMinusPhi, "Hs");
                    grossErosion[idx] += stepBulkOut;
                    grossDeposition[idx] += stepBulkIn;

                    if (StrictMath.max(stepBulkIn, stepBulkOut) >= dReset || stepContactChanged[idx]) {
                        exposureAge[idx] = 0.0;
                    } else {
                        exposureAge[idx] = StrictMath.min(steps * dtYears, exposureAge[idx] + dtYears);
                    }
                }
            }
            curMargin += 2;
        }

        SlopeCellState[] coreStates = new SlopeCellState[nx * nz];
        for (int cz = 0; cz < nz; cz++) {
            int ez = coreMinEz + cz;
            for (int cx = 0; cx < nx; cx++) {
                int ex = coreMinEx + cx;
                int idx = ez * fullW + ex;
                StratigraphicColumn col = expandedColumns[idx];
                double curZr = zr[idx];
                BedrockType rock = col.rockBelow(curZr);
                double[] cellM = m[idx].clone();
                MixedRegolith mix = EbGeology.mixedProperties(cellM, rock, phi);
                double hs = active[idx] ? hSurf[idx] : col.h0();
                double expCarb = col.exposedCarbonateThickness(curZr);
                double tb = col.distanceToNextLowerContact(curZr);

                coreStates[cz * nx + cx] = new SlopeCellState(
                    col,
                    col.h0(),
                    EbCoords.canonicalFinite(hs, "Hs"),
                    EbCoords.canonicalFinite(curZr, "zr"),
                    mix.regolithDepthM(),
                    cellM,
                    rock,
                    rock.carbonateFraction(),
                    expCarb,
                    tb,
                    col.fractureIndex(),
                    mix.d50M(),
                    mix.mobileCarbonateFraction(),
                    mix.hasMobileMixture(),
                    EbCoords.canonicalZero(grossErosion[idx]),
                    EbCoords.canonicalZero(grossDeposition[idx]),
                    EbCoords.canonicalZero(grossWeathered[idx]),
                    active[idx] ? EbCoords.canonicalZero(exposureAge[idx]) : 0.0,
                    active[idx],
                    crossedContact[idx],
                    slopeRegFlag[idx],
                    donorLimFlag[idx]
                );
            }
        }

        return new SlopeWindowResult(
            nx, nz, minHydroX, minHydroZ, coreStates, netBoundaryOutMinusInM3, totalCoreWeatheredM3
        );
    }
}
