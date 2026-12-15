package dev.stratafront.eb.science;

import dev.stratafront.eb.core.EbCoords;
import dev.stratafront.eb.core.EbProfile;

/**
 * EB-S1 Glaciology (G1): analytical repeating seasonal snowpack fixed-point,
 * 20-year local positive mass balance spin-up initialization, and 4 explicit annual
 * Chebyshev-halo Shallow Ice Approximation (SIA, Glen's flow law n=3) steps
 * per research/glaciology/*.md.
 */
public final class EbGlaciology {
    public static final double RHO_ICE = 900.0;        // kg / m^3
    public static final double RHO_WATER = 1000.0;     // kg / m^3
    public static final double KAPPA_MM_PER_M = 900.0; // 1000 * rho_i / rho_w [mm w.e. / m ice]
    public static final double GLEN_A = 2.4e-24;       // Pa^-3 s^-1
    public static final int GLEN_N = 3;
    public static final double GRAVITY = 9.81;
    public static final double GLACIER_MASK_THRESHOLD_M = 1.0;

    /** Repeating snow-year fixed-point result for a single land cell (glaciology/SPECIFICATION.md §1). */
    public record SnowYearBalance(
            double s0Jan1Mm,
            double annualSurplusCMm,
            double[] rainMm,
            double[] snowMm,
            double[] snowmeltMm,
            double[] potIceMeltMm
    ) {}

    /** Final glaciological state on a core 512 m cell after year 4 (t = 3). */
    public record GlacierCellState(
            boolean isOcean,
            boolean glacierMask,
            double iceHeightM,
            double finalIceMassMm,
            double s0Jan1Mm,
            double annualSurplusCMm,
            double[] rainMm,
            double[] snowMm,
            double[] snowmeltMm,
            double[] icemeltYear4Mm,
            double[] lWaterYear4Mm,
            boolean steepOrThickWarning,
            boolean fluxLimited
    ) {}

    /** Window result over core [0..nx) x [0..nz) with year-4 marine export & conservation diagnostics. */
    public record GlacierWindowResult(
            int nx,
            int nz,
            GlacierCellState[] cells,
            double totalMarineIceExportYear4M3We,
            double totalBoundarySignedIceYear4M3We // positive into core, negative out of core
    ) {
        public GlacierCellState cellAt(int x, int z) {
            return cells[z * nx + x];
        }
    }

    private EbGlaciology() {}

    /** Solves the repeating seasonal snow year in two O(12) passes per glaciology/SPECIFICATION.md §1. */
    public static SnowYearBalance solveRepeatingSnowYear(
            EbProfile profile,
            double[] t2mC,
            double[] precipMm
    ) {
        double t0 = profile.meltThresholdC();
        double ks = profile.snowMeltFactor();
        double ki = profile.iceMeltFactor();

        double[] rain = new double[12];
        double[] snow = new double[12];
        double[] dm = new double[12];
        double bSum = 0.0;
        double vPass = 0.0;
        double sumP = 0.0;
        double sumKiD = 0.0;

        for (int m = 0; m < 12; m++) {
            double fs = EbCoords.clamp((2.0 - t2mC[m]) / 2.0, 0.0, 1.0);
            double p = precipMm[m];
            double sn = fs * p;
            double rn = p - sn;
            double d = EbCoords.MONTH_DAYS[m] * StrictMath.max(t2mC[m] - t0, 0.0);
            double bm = sn - ks * d;

            snow[m] = EbCoords.canonicalZero(sn);
            rain[m] = EbCoords.canonicalZero(rn);
            dm[m] = d;
            bSum += bm;
            vPass = StrictMath.max(0.0, vPass + bm);
            sumP += p;
            sumKiD += ki * d;
        }

        double surplusC = StrictMath.max(0.0, bSum);
        double s0 = StrictMath.max(0.0, vPass - surplusC);

        double[] snowmelt = new double[12];
        double[] potIce = new double[12];
        double sCur = s0;
        double potIceAnnual = 0.0;

        for (int m = 0; m < 12; m++) {
            double sm = StrictMath.min(sCur + snow[m], ks * dm[m]);
            sCur = sCur + snow[m] - sm;
            double pi = ki * StrictMath.max(0.0, dm[m] - (sm / ks));
            snowmelt[m] = EbCoords.canonicalZero(sm);
            potIce[m] = EbCoords.canonicalZero(pi);
            potIceAnnual += pi;
        }

        if (surplusC > 0.0) {
            double maxScale = StrictMath.max(1.0, StrictMath.max(sumP, sumKiD));
            if (potIceAnnual > 1.0e-9 * maxScale) {
                throw new IllegalStateException(
                    "Snow-year fixed-point violation: C=" + surplusC + " > 0 but sum(PotIce)=" + potIceAnnual);
            }
            for (int m = 0; m < 12; m++) {
                potIce[m] = 0.0;
            }
        }

        return new SnowYearBalance(
            EbCoords.canonicalZero(s0),
            EbCoords.canonicalZero(surplusC),
            rain,
            snow,
            snowmelt,
            potIce
        );
    }

    /**
     * Computes signed ice thickness transfer F_ij [m of ice] across a canonical (+X or +Z) face i -> j
     * per glaciology/SPECIFICATION.md §3. Positive F means transfer from i (smaller coord) to j (larger coord).
     */
    public static double computeCanonicalFaceTransferM(
            double hiIceM,
            double hjIceM,
            boolean oceanI,
            boolean oceanJ,
            double siSurfM,
            double sjSurfM,
            double siPlusPerpM,
            double siMinusPerpM,
            double sjPlusPerpM,
            double sjMinusPerpM,
            boolean[] flagsOut // optional [0]=limited, [1]=steepOrThick
    ) {
        double delta = EbCoords.HYDRO_DELTA_M;
        double dt = EbCoords.YEAR_SECONDS;

        double gn = (sjSurfM - siSurfM) / delta;
        double gt = ((siPlusPerpM - siMinusPerpM) + (sjPlusPerpM - sjMinusPerpM)) / (4.0 * delta);
        double hf = 0.5 * (hiIceM + hjIceM);
        double gradSq = gn * gn + gt * gt;

        if (flagsOut != null && flagsOut.length >= 2) {
            if (StrictMath.sqrt(gradSq) > 0.2 || (hf / delta) > 0.1) {
                flagsOut[1] = true;
            }
        }

        if (gn == 0.0 || hf <= 0.0) {
            return 0.0;
        }

        // Exact integer powers for Glen's n = 3: (2*A/(3+2)) * (rho_i * g)^3 * Hf^5 * (gn^2 + gt^2)^1
        double rhoG = RHO_ICE * GRAVITY;
        double rhoG3 = rhoG * rhoG * rhoG;
        double hf2 = hf * hf;
        double hf5 = hf2 * hf2 * hf;
        double dRaw = (2.0 * GLEN_A / (GLEN_N + 2.0)) * rhoG3 * hf5 * gradSq;
        double dCap = (0.03 * delta * delta) / dt;
        boolean dCapped = dRaw > dCap;
        double dLim = dCapped ? dCap : dRaw;

        double q = -dLim * gn; // m^2 / s
        if (q == 0.0) {
            return 0.0;
        }

        boolean donorIsI = q > 0.0;
        if ((donorIsI && oceanI) || (!donorIsI && oceanJ)) {
            return 0.0;
        }
        double hDonor = donorIsI ? hiIceM : hjIceM;
        if (hDonor <= 0.0) {
            return 0.0;
        }

        double rawStepM = (StrictMath.abs(q) * dt) / delta;
        double maxDonorStepM = 0.20 * hDonor;
        boolean fCapped = rawStepM > maxDonorStepM;
        if ((dCapped || fCapped) && flagsOut != null && flagsOut.length >= 1) {
            flagsOut[0] = true;
        }
        double mag = fCapped ? maxDonorStepM : rawStepM;
        return EbCoords.canonicalZero(donorIsI ? mag : -mag);
    }

    /**
     * Solves 20-year local initialization + 4 annual SIA steps over core [0..nx) x [0..nz)
     * given H[0], OceanFine, and FineClimateColumn on expanded Chebyshev halo B_4 = [0..nx+2*halo) x [0..nz+2*halo).
     */
    public static GlacierWindowResult solveWindow(
            EbProfile profile,
            double[] expandedH0Surf,
            boolean[] expandedOceanFine,
            EbClimate.FineClimateColumn[] expandedClimate,
            int nx,
            int nz
    ) {
        int steps = profile.iceSiaSteps(); // 4
        int expW = nx + 2 * steps;
        int expH = nz + 2 * steps;
        int total = expW * expH;
        if (expandedH0Surf.length != total || expandedOceanFine.length != total || expandedClimate.length != total) {
            throw new IllegalArgumentException("Expanded glaciology arrays must have length " + total);
        }

        SnowYearBalance[] snowBal = new SnowYearBalance[total];
        double[] iceCurMm = new double[total];
        double[] iceNextMm = new double[total];
        double[] iStarMm = new double[total];
        double[] hIceM = new double[total];
        double[] sSurfM = new double[total];

        double[][] icemeltY4 = new double[nx * nz][];
        double[][] lWaterY4 = new double[nx * nz][];
        boolean[] warnCore = new boolean[nx * nz];
        boolean[] limCore = new boolean[nx * nz];

        int coreMinX = steps;
        int coreMaxX = steps + nx - 1;
        int coreMinZ = steps;
        int coreMaxZ = steps + nz - 1;

        for (int idx = 0; idx < total; idx++) {
            if (expandedOceanFine[idx]) {
                iceCurMm[idx] = 0.0;
            } else {
                EbClimate.FineClimateColumn clim = expandedClimate[idx];
                SnowYearBalance sb = solveRepeatingSnowYear(profile, clim.t2mC(), clim.precipMm());
                snowBal[idx] = sb;
                iceCurMm[idx] = profile.iceSpinupYears() * sb.annualSurplusCMm();
            }
        }

        double marineExportYear4M3We = 0.0;
        double boundarySignedYear4M3We = 0.0;
        double areaFactorWe = EbCoords.HYDRO_AREA_M2 * (RHO_ICE / RHO_WATER); // A_cell * 0.9

        for (int t = 0; t < steps; t++) {
            int margin = t;
            int minX = margin;
            int maxX = expW - 1 - margin;
            int minZ = margin;
            int maxZ = expH - 1 - margin;

            // Monthly ablation and post-ablation surface s = H[0] + H on B_(steps - t)
            for (int ez = minZ; ez <= maxZ; ez++) {
                int row = ez * expW;
                for (int ex = minX; ex <= maxX; ex++) {
                    int idx = row + ex;
                    if (expandedOceanFine[idx]) {
                        iStarMm[idx] = 0.0;
                        hIceM[idx] = 0.0;
                        sSurfM[idx] = 0.0;
                        continue;
                    }
                    SnowYearBalance sb = snowBal[idx];
                    double curI = iceCurMm[idx];
                    boolean saveY4 = (t == steps - 1)
                        && ex >= coreMinX && ex <= coreMaxX
                        && ez >= coreMinZ && ez <= coreMaxZ;
                    double[] imArr = saveY4 ? new double[12] : null;
                    double[] lwArr = saveY4 ? new double[12] : null;

                    for (int m = 0; m < 12; m++) {
                        double im = StrictMath.min(curI, sb.potIceMeltMm()[m]);
                        curI = curI - im;
                        if (saveY4) {
                            imArr[m] = EbCoords.canonicalZero(im);
                            lwArr[m] = EbCoords.canonicalZero(sb.rainMm()[m] + sb.snowmeltMm()[m] + im);
                        }
                    }
                    if (saveY4) {
                        int cIdx = (ez - coreMinZ) * nx + (ex - coreMinX);
                        icemeltY4[cIdx] = imArr;
                        lWaterY4[cIdx] = lwArr;
                    }
                    double istar = curI + sb.annualSurplusCMm();
                    double hM = istar / KAPPA_MM_PER_M;
                    iStarMm[idx] = istar;
                    hIceM[idx] = hM;
                    sSurfM[idx] = expandedH0Surf[idx] + hM;
                }
            }

            // SIA face transfers on B_(steps - 1 - t) (requires 1-cell Chebyshev ring around center)
            int cMinX = minX + 1;
            int cMaxX = maxX - 1;
            int cMinZ = minZ + 1;
            int cMaxZ = maxZ - 1;
            boolean[] faceFlags = new boolean[2];

            for (int ez = cMinZ; ez <= cMaxZ; ez++) {
                int row = ez * expW;
                for (int ex = cMinX; ex <= cMaxX; ex++) {
                    int idx = row + ex;
                    boolean inCore = (t == steps - 1)
                        && ex >= coreMinX && ex <= coreMaxX
                        && ez >= coreMinZ && ez <= coreMaxZ;

                    faceFlags[0] = false;
                    faceFlags[1] = false;

                    // West face: (ex-1, ez) -> (ex, ez) oriented +X, transverse +Z
                    int wIdx = idx - 1;
                    double fWest = computeCanonicalFaceTransferM(
                        hIceM[wIdx], hIceM[idx], expandedOceanFine[wIdx], expandedOceanFine[idx],
                        sSurfM[wIdx], sSurfM[idx],
                        sSurfM[wIdx + expW], sSurfM[wIdx - expW], sSurfM[idx + expW], sSurfM[idx - expW],
                        faceFlags
                    );

                    // East face: (ex, ez) -> (ex+1, ez) oriented +X, transverse +Z
                    int eIdx = idx + 1;
                    double fEast = computeCanonicalFaceTransferM(
                        hIceM[idx], hIceM[eIdx], expandedOceanFine[idx], expandedOceanFine[eIdx],
                        sSurfM[idx], sSurfM[eIdx],
                        sSurfM[idx + expW], sSurfM[idx - expW], sSurfM[eIdx + expW], sSurfM[eIdx - expW],
                        faceFlags
                    );

                    // North face: (ex, ez-1) -> (ex, ez) oriented +Z, transverse +X
                    int nIdx = idx - expW;
                    double fNorth = computeCanonicalFaceTransferM(
                        hIceM[nIdx], hIceM[idx], expandedOceanFine[nIdx], expandedOceanFine[idx],
                        sSurfM[nIdx], sSurfM[idx],
                        sSurfM[nIdx + 1], sSurfM[nIdx - 1], sSurfM[idx + 1], sSurfM[idx - 1],
                        faceFlags
                    );

                    // South face: (ex, ez) -> (ex, ez+1) oriented +Z, transverse +X
                    int sIdx = idx + expW;
                    double fSouth = computeCanonicalFaceTransferM(
                        hIceM[idx], hIceM[sIdx], expandedOceanFine[idx], expandedOceanFine[sIdx],
                        sSurfM[idx], sSurfM[sIdx],
                        sSurfM[idx + 1], sSurfM[idx - 1], sSurfM[sIdx + 1], sSurfM[sIdx - 1],
                        faceFlags
                    );

                    if (expandedOceanFine[idx]) {
                        iceNextMm[idx] = 0.0;
                        continue;
                    }

                    // Mandatory left-to-right summation: I* + kappa * (F_west - F_east + F_north - F_south)
                    double netF = (((fWest - fEast) + fNorth) - fSouth);
                    iceNextMm[idx] = EbCoords.canonicalFinite(iStarMm[idx] + KAPPA_MM_PER_M * netF, "iceNextMm");

                    if (inCore) {
                        int cIdx = (ez - coreMinZ) * nx + (ex - coreMinX);
                        limCore[cIdx] = faceFlags[0];
                        warnCore[cIdx] = faceFlags[1];

                        // Outgoing calving to OceanFine recorded once by the donor cell
                        if (fWest < 0.0 && expandedOceanFine[wIdx]) {
                            marineExportYear4M3We += (-fWest) * areaFactorWe;
                        }
                        if (fEast > 0.0 && expandedOceanFine[eIdx]) {
                            marineExportYear4M3We += fEast * areaFactorWe;
                        }
                        if (fNorth < 0.0 && expandedOceanFine[nIdx]) {
                            marineExportYear4M3We += (-fNorth) * areaFactorWe;
                        }
                        if (fSouth > 0.0 && expandedOceanFine[sIdx]) {
                            marineExportYear4M3We += fSouth * areaFactorWe;
                        }

                        // Boundary ice exchange across core perimeter (land-to-land only; ocean calving tracked above)
                        if (ex == coreMinX && !expandedOceanFine[wIdx]) boundarySignedYear4M3We += fWest * areaFactorWe;
                        if (ex == coreMaxX && !expandedOceanFine[eIdx]) boundarySignedYear4M3We -= fEast * areaFactorWe;
                        if (ez == coreMinZ && !expandedOceanFine[nIdx]) boundarySignedYear4M3We += fNorth * areaFactorWe;
                        if (ez == coreMaxZ && !expandedOceanFine[sIdx]) boundarySignedYear4M3We -= fSouth * areaFactorWe;
                    }
                }
            }

            double[] tmp = iceCurMm;
            iceCurMm = iceNextMm;
            iceNextMm = tmp;
        }

        GlacierCellState[] outCells = new GlacierCellState[nx * nz];
        for (int cz = 0; cz < nz; cz++) {
            int ez = coreMinZ + cz;
            for (int cx = 0; cx < nx; cx++) {
                int ex = coreMinX + cx;
                int expIdx = ez * expW + ex;
                int cIdx = cz * nx + cx;
                if (expandedOceanFine[expIdx]) {
                    outCells[cIdx] = new GlacierCellState(
                        true, false, 0.0, 0.0, 0.0, 0.0,
                        new double[12], new double[12], new double[12], new double[12], new double[12],
                        false, false
                    );
                } else {
                    SnowYearBalance sb = snowBal[expIdx];
                    double i4 = iceCurMm[expIdx];
                    double iceH = EbCoords.canonicalZero(i4 / KAPPA_MM_PER_M);
                    boolean mask = iceH >= GLACIER_MASK_THRESHOLD_M;
                    outCells[cIdx] = new GlacierCellState(
                        false,
                        mask,
                        iceH,
                        EbCoords.canonicalZero(i4),
                        sb.s0Jan1Mm(),
                        sb.annualSurplusCMm(),
                        sb.rainMm(),
                        sb.snowMm(),
                        sb.snowmeltMm(),
                        icemeltY4[cIdx],
                        lWaterY4[cIdx],
                        warnCore[cIdx],
                        limCore[cIdx]
                    );
                }
            }
        }

        return new GlacierWindowResult(
            nx, nz, outCells,
            EbCoords.canonicalZero(marineExportYear4M3We),
            EbCoords.canonicalZero(boundarySignedYear4M3We)
        );
    }
}
