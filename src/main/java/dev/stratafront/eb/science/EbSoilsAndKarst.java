package dev.stratafront.eb.science;

import dev.stratafront.eb.core.EbCoords;
import dev.stratafront.eb.core.EbProfile;
import dev.stratafront.eb.science.EbGeology.BedrockType;

/**
 * EB-S1 Soils (S1) and Karst/Subsurface Recharge (K1):
 * van Genuchten (1980) / Carsel & Parrish (1988) root-zone water retention,
 * single-pass analytical periodic root-zone water balance, two-branch exact periodic
 * linear reservoirs (tau_slow=90d, tau_fast=5d), two-phase D4 one-hop karst return,
 * Dreybrodt & Gabrovsek (2019) CaCO3 dissolution diagnostic, and post-ecology S1.3 SOC
 * per research/soils/*.md and research/karst/*.md.
 */
public final class EbSoilsAndKarst {
    public static final double RHO_G_PA_PER_M = 9806.65;
    public static final double SUCTION_FC_M = 33_000.0 / RHO_G_PA_PER_M;     // ~3.3650635 m
    public static final double SUCTION_WP_M = 1_500_000.0 / RHO_G_PA_PER_M;  // ~152.95743 m

    // Carsel & Parrish (1988) reference textures: 0=S (sandy loam), 1=L (loam), 2=C (clay loam)
    private static final double[] THETA_R = { 0.065, 0.078, 0.095 };
    private static final double[] THETA_S = { 0.410, 0.430, 0.410 };
    private static final double[] VG_ALPHA_PER_M = { 7.5, 3.6, 1.9 };
    private static final double[] VG_N = { 1.89, 1.56, 1.31 };
    private static final double[] KSAT_MM_HR = { 44.2, 10.4, 2.6 };
    private static final double[] SAND_FRAC = { 0.634, 0.400, 0.298 };
    private static final double[] CLAY_FRAC = { 0.111, 0.197, 0.326 };

    public static final double[] THETA_FC = {
        vanGenuchtenTheta(0, SUCTION_FC_M),
        vanGenuchtenTheta(1, SUCTION_FC_M),
        vanGenuchtenTheta(2, SUCTION_FC_M)
    };
    public static final double[] THETA_WP = {
        vanGenuchtenTheta(0, SUCTION_WP_M),
        vanGenuchtenTheta(1, SUCTION_WP_M),
        vanGenuchtenTheta(2, SUCTION_WP_M)
    };
    public static final double[] THETA_AWC_DIFF = {
        EbCoords.canonicalZero(THETA_FC[0] - THETA_WP[0]),
        EbCoords.canonicalZero(THETA_FC[1] - THETA_WP[1]),
        EbCoords.canonicalZero(THETA_FC[2] - THETA_WP[2])
    };

    // Substrate hypothesis table per soils/SPECIFICATION.md §S1.1 (indexed by BedrockType.id() 0..5)
    // Columns: wS, wL, wC, g0, b0
    private static final double[][] SUBSTRATE_TABLE = {
        { 0.55, 0.40, 0.05, 0.30, 0.25 }, // 0 FELSIC
        { 0.10, 0.50, 0.40, 0.25, 0.30 }, // 1 MAFIC
        { 0.85, 0.15, 0.00, 0.20, 0.65 }, // 2 SANDSTONE
        { 0.05, 0.25, 0.70, 0.10, 0.10 }, // 3 SHALE
        { 0.10, 0.35, 0.55, 0.25, 0.25 }, // 4 LIMESTONE
        { 0.45, 0.45, 0.10, 0.35, 0.15 }  // 5 METAMORPHIC
    };

    // Dreybrodt & Gabrovsek (2019) K1.4 nominal dissolution constants
    public static final double KARST_PATH_LENGTH_M = 512.0;
    public static final double KARST_C_EQ_MOL_M3 = 1.0;
    public static final double KARST_C_IN_RATIO = 0.25;
    public static final double KARST_K_MOL_M2_S = 4.0e-7;
    public static final double KARST_PERIMETER_M = 2.0;
    public static final double CALCITE_MOLAR_MASS_KG = 0.100087;
    public static final double CALCITE_DENSITY_KG_M3 = 2710.0;

    /** Output of S1 + K1 for a single 512 m cell. */
    public record SoilKarstCellState(
            boolean validSoil,
            double rootDepthZM,
            double awcMm,
            double coarseFragmentsG,
            double sandFraction,
            double clayFraction,
            double s0RootMm,
            double[] etaMm,         // 12 months actual evapotranspiration [mm/month]
            double[] rLocalMm,      // 12 months local runoff + slow + unexported fast [mm/month]
            double[] vOutM3,        // 12 months exported fast karst volume [m^3/month]
            double[] vReturnM3,     // 12 months incoming fast karst return [m^3/month]
            double[] ySlowMm,       // 12 months slow reservoir yield [mm/month]
            double[] yFastMm,       // 12 months fast reservoir yield [mm/month]
            boolean carbonateMask,
            boolean shallowCarbonate,
            double karstPotentialJ,
            double fastBypassFracP,
            int karstReceiverDir,   // 0=self, 1=-X, 2=+X, 3=-Z, 4=+Z
            double vPotDissolutionM3Yr,
            double rEq10kYrM
    ) {
        public double annualRLocalM() {
            double s = 0.0;
            for (double v : rLocalMm) s += v;
            return 1.0e-3 * s;
        }

        public double annualVReturnM3() {
            double s = 0.0;
            for (double v : vReturnM3) s += v;
            return s;
        }
    }

    private EbSoilsAndKarst() {}

    /** Van Genuchten volumetric water content theta(H) for texture idx in {0=S, 1=L, 2=C} and suction H > 0 [m]. */
    public static double vanGenuchtenTheta(int textureIdx, double suctionMeters) {
        double tr = THETA_R[textureIdx];
        double ts = THETA_S[textureIdx];
        double alpha = VG_ALPHA_PER_M[textureIdx];
        double n = VG_N[textureIdx];
        double m = 1.0 - (1.0 / n);
        double base = 1.0 + StrictMath.pow(alpha * suctionMeters, n);
        return tr + (ts - tr) * StrictMath.pow(base, -m);
    }

    /**
     * Analytical periodic initial root-zone water storage S0 in [0, W] without multi-year spin-up
     * per soils/ALGORITHM.md §1.
     */
    public static double solvePeriodicRootInitialStorage(double[] iInMm, double[] et0Mm, double capacityWMm) {
        if (capacityWMm <= 0.0) {
            return 0.0;
        }
        double lo = 0.0;
        double hi = capacityWMm;
        double delta = 0.0;
        for (int m = 0; m < 12; m++) {
            double d = iInMm[m] - et0Mm[m];
            delta += d;
            lo = EbCoords.clamp(lo + d, 0.0, capacityWMm);
            hi = EbCoords.clamp(hi + d, 0.0, capacityWMm);
        }
        final double eps = 1.0e-10;
        if (delta > eps) return hi;
        if (delta < -eps) return lo;
        return EbCoords.canonicalZero(0.5 * (lo + hi));
    }

    /**
     * Exact periodic 12-month linear reservoir solution Y[12] [mm/month] for recharge I[12] [mm/month]
     * and residence time tauDays per karst/SPECIFICATION.md §K1.2 & ALGORITHM.md §1.
     */
    public static double[] solvePeriodicLinearReservoir(double[] rechargeMm, double tauDays) {
        double[] a = new double[12];
        double[] b = new double[12];
        double s = 0.0;
        for (int m = 0; m < 12; m++) {
            int d = EbCoords.MONTH_DAYS[m];
            double ratio = d / tauDays;
            a[m] = StrictMath.exp(-ratio);
            b[m] = (rechargeMm[m] / d) * tauDays * (-StrictMath.expm1(-ratio));
            s = a[m] * s + b[m];
        }
        double denom = -StrictMath.expm1(-365.0 / tauDays);
        double s0 = s / denom;
        s = s0;

        double[] yield = new double[12];
        double sumI = 0.0;
        double sumY = 0.0;
        for (int m = 0; m < 12; m++) {
            double next = a[m] * s + b[m];
            double ym = (s + rechargeMm[m]) - next;
            if (ym < 0.0) {
                if (ym >= -1.0e-10) {
                    ym = 0.0;
                } else {
                    throw new IllegalStateException("Negative linear reservoir yield in K1: " + ym);
                }
            }
            yield[m] = EbCoords.canonicalZero(ym);
            s = next;
            sumI += rechargeMm[m];
            sumY += yield[m];
        }

        double maxScale = StrictMath.max(1.0, sumI);
        if (StrictMath.abs(s - s0) > 1.0e-8 * maxScale || StrictMath.abs(sumY - sumI) > 1.0e-8 * maxScale) {
            throw new IllegalStateException(
                "K1 periodic reservoir closure error: |s-s0|=" + StrictMath.abs(s - s0)
                    + ", |sumY-sumI|=" + StrictMath.abs(sumY - sumI));
        }
        return yield;
    }

    /** Dreybrodt & Gabrovsek (2019) single-conduit calcite dissolution volume [m^3/yr] per karst/SPECIFICATION.md §K1.4. */
    public static double computeAnnualCalciteDissolutionM3(
            double[] monthlyExportVolumeM3,
            double pathLengthM,
            double perimeterM,
            double kineticKMolM2S,
            double cEqMolM3,
            double cInMolM3
    ) {
        double undersat = StrictMath.max(0.0, cEqMolM3 - cInMolM3);
        if (undersat <= 0.0 || kineticKMolM2S <= 0.0 || perimeterM <= 0.0) {
            return 0.0;
        }
        double totalMassKg = 0.0;
        for (int m = 0; m < 12; m++) {
            double v = monthlyExportVolumeM3[m];
            if (v <= 0.0) continue; // Check V == 0 BEFORE division
            double tm = EbCoords.DAY_SECONDS * EbCoords.MONTH_DAYS[m];
            double q = v / tm;
            double da = (perimeterM * kineticKMolM2S * pathLengthM) / (q * cEqMolM3);
            double deltaC = undersat * (-StrictMath.expm1(-da));
            double deltaMKg = CALCITE_MOLAR_MASS_KG * v * deltaC;
            totalMassKg += deltaMKg;
        }
        return EbCoords.canonicalZero(totalMassKg / CALCITE_DENSITY_KG_M3);
    }

    /**
     * Two-phase S1 + K1 solver over a rectangular owner grid [0..nx) x [0..nz) with preliminary
     * hydrology domainId (-1 if not owned land), spill elevation F[0], plateau rank[0], and depression mask D[0].
     */
    public static SoilKarstCellState[] solveGrid(
            EbProfile profile,
            long minHydroX,
            long minHydroZ,
            int nx,
            int nz,
            boolean[] oceanFine,
            boolean[] glacierMask,
            int[] domainId,
            double[] h0Surf,
            double[] spillF0,
            int[] rank0,
            boolean[] depressionD0,
            EbGeomorphology.SlopeCellState[] slopeCells,
            EbClimate.FineClimateColumn[] climateCells,
            EbGlaciology.GlacierCellState[] glacierCells
    ) {
        int total = nx * nz;
        // Phase A intermediate storage
        boolean[] validSoil = new boolean[total];
        double[] rootZ = new double[total];
        double[] awcArr = new double[total];
        double[] gArr = new double[total];
        double[] sandArr = new double[total];
        double[] clayArr = new double[total];
        double[] s0Arr = new double[total];
        double[][] etaArr = new double[total][];
        double[][] rLocalArr = new double[total][];
        double[][] vOutArr = new double[total][];
        double[][] ySlowArr = new double[total][];
        double[][] yFastArr = new double[total][];
        boolean[] carbMaskArr = new boolean[total];
        boolean[] shallowCarbArr = new boolean[total];
        double[] jPotArr = new double[total];
        double[] pFastArr = new double[total];
        int[] receiverDirArr = new int[total]; // 0=self, 1=-X, 2=+X, 3=-Z, 4=+Z
        int[] receiverFlatIdx = new int[total];
        double[] vPotArr = new double[total];
        double[] rEqArr = new double[total];

        // D4 neighbor offsets in canonical signed-lexicographical order: (-1,0), (0,-1), (0,+1), (+1,0)
        final int[] lexDx = { -1, 0, 0, +1 };
        final int[] lexDz = { 0, -1, +1, 0 };
        final int[] lexDirCode = { 1, 3, 4, 2 }; // 1=-X, 3=-Z, 4=+Z, 2=+X

        double phi = profile.regolithPorosity();

        // Phase A: independent per-cell S1 root balance, K1 reservoirs, and K1.3 receiver selection
        for (int z = 0; z < nz; z++) {
            int row = z * nx;
            for (int x = 0; x < nx; x++) {
                int idx = row + x;
                receiverFlatIdx[idx] = idx;
                if (oceanFine[idx] || glacierMask[idx] || domainId[idx] < 0) {
                    etaArr[idx] = new double[12];
                    rLocalArr[idx] = new double[12];
                    vOutArr[idx] = new double[12];
                    ySlowArr[idx] = new double[12];
                    yFastArr[idx] = new double[12];
                    continue;
                }

                validSoil[idx] = true;
                EbGeomorphology.SlopeCellState sc = slopeCells[idx];
                double hMob = sc.regolithDepthM();
                double cb = sc.bedrockCarbonateFraction();
                double fFrac = sc.fractureIndex();

                // K1.1 Karst potential
                double cScaled = EbCoords.clamp((cb - 0.5) / 0.4, 0.0, 1.0);
                double jPot = EbCoords.canonicalZero(cScaled * fFrac * StrictMath.exp(-hMob / profile.karstCoverScaleM()));
                double pBypass = EbCoords.canonicalZero(profile.karstMaxBypass() * jPot);
                boolean carbMask = cb >= 0.5;
                boolean shallowCarb = carbMask && hMob <= 10.0;
                carbMaskArr[idx] = carbMask;
                shallowCarbArr[idx] = shallowCarb;
                jPotArr[idx] = jPot;
                pFastArr[idx] = pBypass;

                // K1.3 Receiver selection (outside D[0] and when J > 0)
                int chosenDir = 0;
                int chosenFlat = idx;
                if (jPot > 0.0 && !depressionD0[idx]) {
                    int myDom = domainId[idx];
                    double myH = h0Surf[idx];
                    double myF = spillF0[idx];
                    int myRank = rank0[idx];

                    double bestH = Double.POSITIVE_INFINITY;
                    double bestF = Double.POSITIVE_INFINITY;
                    int bestRank = Integer.MAX_VALUE;
                    long bestIx = Long.MAX_VALUE;
                    long bestIz = Long.MAX_VALUE;

                    for (int nb = 0; nb < 4; nb++) {
                        int nxCell = x + lexDx[nb];
                        int nzCell = z + lexDz[nb];
                        if (nxCell < 0 || nxCell >= nx || nzCell < 0 || nzCell >= nz) continue;
                        int nIdx = nzCell * nx + nxCell;
                        if (oceanFine[nIdx] || glacierMask[nIdx] || domainId[nIdx] != myDom) continue;

                        double nh = h0Surf[nIdx];
                        if (!(nh < myH)) continue;

                        double nf = spillF0[nIdx];
                        int nRank = rank0[nIdx];
                        boolean strictlyLowerSpillRank = (nf < myF) || (nf == myF && nRank < myRank);
                        if (!strictlyLowerSpillRank) continue;

                        long nix = minHydroX + nxCell;
                        long niz = minHydroZ + nzCell;

                        boolean better = false;
                        if (chosenFlat == idx) {
                            better = true;
                        } else {
                            int cmpH = Double.compare(nh, bestH);
                            if (cmpH != 0) better = cmpH < 0;
                            else {
                                int cmpF = Double.compare(nf, bestF);
                                if (cmpF != 0) better = cmpF < 0;
                                else if (nRank != bestRank) better = nRank < bestRank;
                                else better = EbCoords.compareLex(nix, niz, bestIx, bestIz) < 0;
                            }
                        }
                        if (better) {
                            chosenFlat = nIdx;
                            chosenDir = lexDirCode[nb];
                            bestH = nh;
                            bestF = nf;
                            bestRank = nRank;
                            bestIx = nix;
                            bestIz = niz;
                        }
                    }
                }
                receiverDirArr[idx] = chosenDir;
                receiverFlatIdx[idx] = chosenFlat;

                // S1.1 Substrate weights & water capacity W
                double[] solidM = sc.solidMassM();
                double mRock = 0.0;
                for (double mk : solidM) mRock += mk;

                double zRoot = StrictMath.min(hMob, profile.maxRootDepthM());
                double b0Base = SUBSTRATE_TABLE[sc.bedrockType().id()][4];
                double bDrain = b0Base + (1.0 - b0Base) * (fFrac / 2.0);

                double wCapMm = 0.0;
                double gCoarse = 0.0;
                double fSand = 0.0;
                double fClay = 0.0;
                double aInfil = 0.0;

                if (mRock > 0.0 && hMob > 0.0) {
                    double wS = 0.0;
                    double wL = 0.0;
                    double wC = 0.0;
                    for (int k = 0; k < EbGeology.ROCK_CLASS_COUNT; k++) {
                        double share = solidM[k] / mRock;
                        wS += share * SUBSTRATE_TABLE[k][0];
                        wL += share * SUBSTRATE_TABLE[k][1];
                        wC += share * SUBSTRATE_TABLE[k][2];
                        gCoarse += share * SUBSTRATE_TABLE[k][3];
                    }
                    double thetaFcMix = wS * THETA_FC[0] + wL * THETA_FC[1] + wC * THETA_FC[2];
                    if ((1.0 - gCoarse) * thetaFcMix > phi + 1.0e-9) {
                        throw new IllegalStateException("S1 volume check (1-g)*thetaFC > phi violated");
                    }
                    double awcDiff = wS * THETA_AWC_DIFF[0] + wL * THETA_AWC_DIFF[1] + wC * THETA_AWC_DIFF[2];
                    double kSatMix = wS * KSAT_MM_HR[0] + wL * KSAT_MM_HR[1] + wC * KSAT_MM_HR[2];
                    fSand = wS * SAND_FRAC[0] + wL * SAND_FRAC[1] + wC * SAND_FRAC[2];
                    fClay = wS * CLAY_FRAC[0] + wL * CLAY_FRAC[1] + wC * CLAY_FRAC[2];
                    wCapMm = EbCoords.canonicalZero(1000.0 * zRoot * (1.0 - gCoarse) * awcDiff);
                    if (wCapMm > 0.0) {
                        aInfil = StrictMath.min(1.0, kSatMix / profile.typicalIntensityMmPerHr());
                    }
                }

                rootZ[idx] = EbCoords.canonicalZero(zRoot);
                awcArr[idx] = wCapMm;
                gArr[idx] = EbCoords.canonicalZero(gCoarse);
                sandArr[idx] = EbCoords.canonicalZero(fSand);
                clayArr[idx] = EbCoords.canonicalZero(fClay);

                double[] lWater = glacierCells[idx].lWaterYear4Mm();
                double[] et0 = climateCells[idx].et0Mm();

                double[] bFastIn = new double[12];
                double[] iRootIn = new double[12];
                double[] xReject = new double[12];
                for (int m = 0; m < 12; m++) {
                    double lm = lWater[m];
                    double bm = pBypass * lm;
                    double im = aInfil * (lm - bm);
                    double xm = lm - bm - im;
                    bFastIn[m] = bm;
                    iRootIn[m] = im;
                    xReject[m] = xm;
                }

                double s0 = solvePeriodicRootInitialStorage(iRootIn, et0, wCapMm);
                s0Arr[idx] = s0;

                double[] eta = new double[12];
                double[] gSlowIn = new double[12];
                double[] uQuick = new double[12];

                double sCur = s0;
                for (int m = 0; m < 12; m++) {
                    double etaM;
                    double sNext;
                    double oDrain;
                    if (wCapMm <= 0.0) {
                        etaM = 0.0;
                        sNext = 0.0;
                        oDrain = 0.0;
                    } else {
                        double avail = sCur + iRootIn[m];
                        etaM = StrictMath.min(et0[m], avail);
                        sNext = EbCoords.clamp(avail - et0[m], 0.0, wCapMm);
                        oDrain = StrictMath.max(0.0, avail - etaM - wCapMm);
                    }
                    double gm = bDrain * oDrain;
                    double um = xReject[m] + (oDrain - gm);

                    double closureErr = StrictMath.abs(lWater[m] - (etaM + (sNext - sCur) + um + gm + bFastIn[m]));
                    if (closureErr > 1.0e-8 * StrictMath.max(1.0, lWater[m])) {
                        throw new IllegalStateException("S1.2 monthly water closure error: " + closureErr);
                    }
                    eta[m] = EbCoords.canonicalZero(etaM);
                    gSlowIn[m] = EbCoords.canonicalZero(gm);
                    uQuick[m] = EbCoords.canonicalZero(um);
                    sCur = sNext;
                }

                if (StrictMath.abs(sCur - s0) > 1.0e-8 * StrictMath.max(1.0, wCapMm)) {
                    throw new IllegalStateException("S1.2 annual root storage drift |S12 - S0| = " + StrictMath.abs(sCur - s0));
                }

                double[] ySlow = solvePeriodicLinearReservoir(gSlowIn, profile.slowReservoirDays());
                double[] yFast = solvePeriodicLinearReservoir(bFastIn, profile.fastReservoirDays());

                double[] rLoc = new double[12];
                double[] vOut = new double[12];
                boolean localReturn = (chosenFlat == idx);
                for (int m = 0; m < 12; m++) {
                    if (localReturn) {
                        rLoc[m] = EbCoords.canonicalZero(uQuick[m] + ySlow[m] + yFast[m]);
                        vOut[m] = 0.0;
                    } else {
                        rLoc[m] = EbCoords.canonicalZero(uQuick[m] + ySlow[m]);
                        vOut[m] = EbCoords.canonicalZero((EbCoords.HYDRO_AREA_M2 * yFast[m]) / 1000.0);
                    }
                }

                etaArr[idx] = eta;
                rLocalArr[idx] = rLoc;
                vOutArr[idx] = vOut;
                ySlowArr[idx] = ySlow;
                yFastArr[idx] = yFast;

                if (!localReturn) {
                    double vPot = computeAnnualCalciteDissolutionM3(
                        vOut,
                        KARST_PATH_LENGTH_M,
                        KARST_PERIMETER_M,
                        KARST_K_MOL_M2_S,
                        KARST_C_EQ_MOL_M3,
                        KARST_C_IN_RATIO * KARST_C_EQ_MOL_M3
                    );
                    vPotArr[idx] = vPot;
                    rEqArr[idx] = EbCoords.canonicalZero(
                        StrictMath.sqrt((vPot * 10_000.0) / (StrictMath.PI * KARST_PATH_LENGTH_M))
                    );
                }
            }
        }

        // Phase B: barrier passed; assemble V_return[j, m] in canonical signed-lex neighbor order (-1,0), (0,-1), (0,+1), (+1,0)
        SoilKarstCellState[] out = new SoilKarstCellState[total];
        for (int z = 0; z < nz; z++) {
            int row = z * nx;
            for (int x = 0; x < nx; x++) {
                int idx = row + x;
                double[] vRet = new double[12];
                if (validSoil[idx]) {
                    for (int nb = 0; nb < 4; nb++) {
                        int nxCell = x + lexDx[nb];
                        int nzCell = z + lexDz[nb];
                        if (nxCell < 0 || nxCell >= nx || nzCell < 0 || nzCell >= nz) continue;
                        int nIdx = nzCell * nx + nxCell;
                        if (validSoil[nIdx] && receiverFlatIdx[nIdx] != nIdx && receiverFlatIdx[nIdx] == idx) {
                            double[] donorOut = vOutArr[nIdx];
                            for (int m = 0; m < 12; m++) {
                                vRet[m] = EbCoords.canonicalZero(vRet[m] + donorOut[m]);
                            }
                        }
                    }
                }

                out[idx] = new SoilKarstCellState(
                    validSoil[idx],
                    rootZ[idx],
                    awcArr[idx],
                    gArr[idx],
                    sandArr[idx],
                    clayArr[idx],
                    s0Arr[idx],
                    etaArr[idx],
                    rLocalArr[idx],
                    vOutArr[idx],
                    vRet,
                    ySlowArr[idx],
                    yFastArr[idx],
                    carbMaskArr[idx],
                    shallowCarbArr[idx],
                    jPotArr[idx],
                    pFastArr[idx],
                    receiverDirArr[idx],
                    vPotArr[idx],
                    rEqArr[idx]
                );
            }
        }
        return out;
    }

    /** Post-ecology S1.3 single-pool top-20cm soil organic carbon diagnostic (returns Double.NaN if N/A). */
    public static double computeDiagnosticSocGPerKg(
            EbProfile profile,
            double regolithDepthHM,
            double coarseFragmentsG,
            double exposureAgeYr,
            double[] t2mC,
            double wetFractionLake,
            boolean isOceanOrGlacier,
            boolean demandAssessable,
            double moistureAvailabilityM,
            double fTreeDry,
            double fShrubDry,
            double fHerbDry
    ) {
        if (isOceanOrGlacier || !demandAssessable || regolithDepthHM <= 0.0 || wetFractionLake > 0.0) {
            return Double.NaN;
        }
        double phi = profile.regolithPorosity();
        if (coarseFragmentsG < 0.0 || coarseFragmentsG >= 1.0 - phi) {
            return Double.NaN;
        }

        double weightedTempSum = 0.0;
        for (int m = 0; m < 12; m++) {
            weightedTempSum += EbCoords.MONTH_DAYS[m] * t2mC[m];
        }
        double tMean = weightedTempSum / EbCoords.YEAR_DAYS;
        if (tMean < 0.0) {
            return Double.NaN;
        }

        double depth20 = StrictMath.min(regolithDepthHM, 0.20);
        double jInput = (0.25 * fTreeDry + 0.15 * fShrubDry + 0.12 * fHerbDry) * StrictMath.min(1.0, regolithDepthHM / 0.20);
        double kDecay = 0.04
            * StrictMath.pow(2.0, (EbCoords.clamp(tMean, -5.0, 35.0) - 10.0) / 10.0)
            * (0.3 + 0.7 * moistureAvailabilityM);

        double cPoolKgM2 = (jInput == 0.0 || exposureAgeYr <= 0.0)
            ? 0.0
            : (jInput / kDecay) * (-StrictMath.expm1(-kDecay * exposureAgeYr));
        double denom = EbGeology.SOLID_DENSITY_KG_M3 * depth20 * (1.0 - phi - coarseFragmentsG);
        return EbCoords.canonicalZero((1000.0 * cPoolKgM2) / denom);
    }
}
