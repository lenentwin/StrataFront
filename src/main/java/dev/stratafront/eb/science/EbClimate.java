package dev.stratafront.eb.science;

import dev.stratafront.eb.core.EbCoords;
import dev.stratafront.eb.core.EbPhilox;
import dev.stratafront.eb.core.EbProfile;

/**
 * EB-S1 Climate (C1): FAO-56 extraterrestrial insolation, exact 12-month periodic seasonal
 * energy balance (North & Coakley 1979 reduction), 2-pass symmetric air exchange,
 * Murphy & Koop (2005) ice/water saturation vapor pressure, 16-step bidirectional (±X)
 * moisture advection & orographic condensation, and 512 m Hargreaves-Samani ET0 downscaling
 * per research/climate/*.md.
 */
public final class EbClimate {
    public static final double C_LAND = 3.0e7;           // J / (m^2 * K)
    public static final double ALBEDO_ALPHA = 0.30;
    public static final double OLR_A = 210.0;            // W / m^2 (at °C)
    public static final double OLR_B = 2.0;              // W / (m^2 * K)
    public static final double RESERVOIR_K = 3.0;        // W / (m^2 * K)
    public static final double RESERVOIR_THETA_R = 14.0; // °C
    public static final double RV_VAPOR = 461.5;         // J / (kg * K)
    public static final long LATITUDE_PERIOD_M = 40_000_000L;

    /** Fine-grid (512 m) 12-month climate forcing for a single cell. */
    public record FineClimateColumn(
            boolean validLand,
            boolean elevationClamped,
            boolean vaporTempClamped,
            double latitudeRad,
            double[] t2mC,      // 12 months [°C]
            double[] precipMm,  // 12 months [mm/month]
            double[] et0Mm      // 12 months [mm/month]
    ) {}

    /** Single-step moisture advection result & conservation diagnostics (climate/SPECIFICATION.md §3). */
    public record MoistureStepDiagnostic(
            double vCapped,
            double orographicCondensationMm,
            double backgroundLossMm,
            double externalExchangeMm,
            double wNewMm,
            double precipRateMmPerDay,
            double stepBalanceResidualMm
    ) {}

    /** Coarse-grid (16384 m) precomputed window covering target coarse box [minCx..minCx+nx-1] x [minCz..minCz+nz-1]. */
    public static final class CoarseClimateWindow {
        private final long minCx;
        private final long minCz;
        private final int nx;
        private final int nz;
        private final double[][] u2AirSeaLevelC; // [12][nx * nz]
        private final double[][] precipCoarseMm; // [12][nx * nz]
        private final double[][] insolationMjDay; // [12][nz]
        private final double[] marineInfluenceM2; // [nx * nz]
        private final boolean[] oceanCoarse;      // [nx * nz]
        private final EbOceanography.MarineThermalState[] marineStates; // [nx * nz], null on land
        private final boolean anyElevationClamped;
        private final boolean anyVaporTempClamped;

        private CoarseClimateWindow(
                long minCx,
                long minCz,
                int nx,
                int nz,
                double[][] u2AirSeaLevelC,
                double[][] precipCoarseMm,
                double[][] insolationMjDay,
                double[] marineInfluenceM2,
                boolean[] oceanCoarse,
                EbOceanography.MarineThermalState[] marineStates,
                boolean anyElevationClamped,
                boolean anyVaporTempClamped
        ) {
            this.minCx = minCx;
            this.minCz = minCz;
            this.nx = nx;
            this.nz = nz;
            this.u2AirSeaLevelC = u2AirSeaLevelC;
            this.precipCoarseMm = precipCoarseMm;
            this.insolationMjDay = insolationMjDay;
            this.marineInfluenceM2 = marineInfluenceM2;
            this.oceanCoarse = oceanCoarse;
            this.marineStates = marineStates;
            this.anyElevationClamped = anyElevationClamped;
            this.anyVaporTempClamped = anyVaporTempClamped;
        }

        public long minCx() { return minCx; }
        public long minCz() { return minCz; }
        public int nx() { return nx; }
        public int nz() { return nz; }
        public boolean anyElevationClamped() { return anyElevationClamped; }
        public boolean anyVaporTempClamped() { return anyVaporTempClamped; }

        public boolean isOceanCoarse(long cx, long cz) {
            int ix = (int) (cx - minCx);
            int iz = (int) (cz - minCz);
            return oceanCoarse[iz * nx + ix];
        }

        public EbOceanography.MarineThermalState marineStateAt(long cx, long cz) {
            int ix = (int) (cx - minCx);
            int iz = (int) (cz - minCz);
            return marineStates[iz * nx + ix];
        }

        /** Downscales coarse climate to a 512 m fine cell (hx, hz) with elevation hsMeters and OceanFine flag. */
        public FineClimateColumn downscaleToFine(
                long worldSeed64,
                EbProfile profile,
                long hx,
                long hz,
                double hsMeters,
                boolean isOceanFine
        ) {
            long zMeters = hz * 512L + 256L;
            double latRad = pseudoLatitudeRad(worldSeed64, zMeters);
            if (isOceanFine) {
                return new FineClimateColumn(false, false, false, latRad, new double[12], new double[12], new double[12]);
            }

            EbCoords.GridSample1D sx = EbCoords.fineOnCoarse(hx);
            EbCoords.GridSample1D sz = EbCoords.fineOnCoarse(hz);
            int i0 = (int) (sx.index() - minCx);
            int j0 = (int) (sz.index() - minCz);
            if (i0 < 0 || i0 + 1 >= nx || j0 < 0 || j0 + 1 >= nz) {
                throw new IllegalArgumentException(
                    "Fine cell (" + hx + "," + hz + ") outside coarse climate window [" + minCx + "," + minCz + "]");
            }
            double ax = sx.frac();
            double bz = sz.frac();

            int c00 = j0 * nx + i0;
            int c10 = c00 + 1;
            int c01 = (j0 + 1) * nx + i0;
            int c11 = c01 + 1;

            double m2 = EbCoords.bilinear(
                marineInfluenceM2[c00], marineInfluenceM2[c10],
                marineInfluenceM2[c01], marineInfluenceM2[c11], ax, bz
            );
            double dtr = 10.0 - 4.0 * m2;
            double sqrtDtr = StrictMath.sqrt(dtr);

            boolean clampedElev = hsMeters < -450.0 || hsMeters > 8000.0;
            double zAir = EbCoords.clamp(hsMeters, -450.0, 8000.0);
            double lapseOffset = profile.lapseRateKPerM() * zAir;

            double[] t2m = new double[12];
            double[] pMm = new double[12];
            double[] et0 = new double[12];

            for (int m = 0; m < 12; m++) {
                double[] u2 = u2AirSeaLevelC[m];
                double[] pc = precipCoarseMm[m];
                double[] rmRow = insolationMjDay[m];

                double u2Interp = EbCoords.bilinear(u2[c00], u2[c10], u2[c01], u2[c11], ax, bz);
                double pInterp = EbCoords.bilinear(pc[c00], pc[c10], pc[c01], pc[c11], ax, bz);
                // R_m depends only on Z, so bilinear in X-then-Z reduces identically to 1D linear along Z
                double rmInterp = EbCoords.bilinear(rmRow[j0], rmRow[j0], rmRow[j0 + 1], rmRow[j0 + 1], ax, bz);

                double tVal = EbCoords.canonicalFinite(u2Interp - lapseOffset, "T2m");
                t2m[m] = tVal;
                pMm[m] = EbCoords.canonicalFinite(StrictMath.max(0.0, pInterp), "P");
                et0[m] = computeMonthlyEt0Mm(EbCoords.MONTH_DAYS[m], tVal, sqrtDtr, rmInterp);
            }

            return new FineClimateColumn(
                true,
                clampedElev || anyElevationClamped,
                anyVaporTempClamped,
                latRad,
                t2m,
                pMm,
                et0
            );
        }
    }

    private EbClimate() {}

    /** Latitude phase phi_0 in (0, 2*pi) from Philox stream=3, epoch=0, field=1, event=0, ix=iz=lane=0. */
    public static double latitudePhaseRad(long worldSeed64) {
        int word = EbPhilox.word(worldSeed64, EbPhilox.STREAM_CLIMATE, 0, 1, 0, 0L, 0L, 0);
        return 2.0 * StrictMath.PI * EbPhilox.wordToOpenUniform(word);
    }

    /** Periodic pseudo-latitude phi in [-75 deg, +75 deg] using exact integer floorMod(zMeters, 40_000_000) first. */
    public static double pseudoLatitudeRad(long worldSeed64, long zMeters) {
        double phi0 = latitudePhaseRad(worldSeed64);
        long rem = Math.floorMod(zMeters, LATITUDE_PERIOD_M);
        double arg = (2.0 * StrictMath.PI * (rem / (double) LATITUDE_PERIOD_M)) + phi0;
        return EbCoords.canonicalZero(((75.0 * StrictMath.PI) / 180.0) * StrictMath.sin(arg));
    }

    /** FAO-56 daily extraterrestrial solar radiation R(J) [MJ m^-2 day^-1] for day J in 1..365 and latitude phiRad. */
    public static double dailyInsolationMjPerM2Day(double phiRad, int dayOfYear1To365) {
        double angle = (2.0 * StrictMath.PI * dayOfYear1To365) / 365.0;
        double dr = 1.0 + 0.033 * StrictMath.cos(angle);
        double decl = 0.409 * StrictMath.sin(angle - 1.39);
        double cosArg = EbCoords.clamp(-StrictMath.tan(phiRad) * StrictMath.tan(decl), -1.0, 1.0);
        double omega = StrictMath.acos(cosArg);
        double term = omega * StrictMath.sin(phiRad) * StrictMath.sin(decl)
            + StrictMath.cos(phiRad) * StrictMath.cos(decl) * StrictMath.sin(omega);
        double rad = (1440.0 / StrictMath.PI) * 0.0820 * dr * term;
        return EbCoords.canonicalZero(StrictMath.max(0.0, rad));
    }

    /** Monthly mean extraterrestrial radiation R_m [12] in MJ m^-2 day^-1 across the 365-day year. */
    public static double[] monthlyMeanInsolationMjPerM2Day(double phiRad) {
        double[] rm = new double[12];
        int day = 1;
        for (int m = 0; m < 12; m++) {
            int days = EbCoords.MONTH_DAYS[m];
            double sum = 0.0;
            for (int d = 0; d < days; d++) {
                sum += dailyInsolationMjPerM2Day(phiRad, day++);
            }
            rm[m] = EbCoords.canonicalZero(sum / days);
        }
        return rm;
    }

    /**
     * Exact periodic 12-month linear thermal reservoir solution per climate/SPECIFICATION.md §2:
     * returns thetaBar[12] (monthly time-means) and populates optional thetaStartOut[0] = theta(Jan 1).
     */
    public static double[] solvePeriodicThermalYear(double heatCapacityC, double[] qWattsPerM2, double[] thetaStartEndOut) {
        double bPlusK = OLR_B + RESERVOIR_K; // 5.0 W/(m^2*K)
        double[] aArr = new double[12];
        double[] bArr = new double[12];
        double[] rArr = new double[12];
        double[] thetaStar = new double[12];

        double xComp = 1.0;
        double yComp = 0.0;
        for (int m = 0; m < 12; m++) {
            double ts = ((1.0 - ALBEDO_ALPHA) * qWattsPerM2[m] - OLR_A + RESERVOIR_K * RESERVOIR_THETA_R) / bPlusK;
            double r = (bPlusK * EbCoords.DAY_SECONDS * EbCoords.MONTH_DAYS[m]) / heatCapacityC;
            double a = StrictMath.exp(-r);
            double b = -StrictMath.expm1(-r);
            thetaStar[m] = ts;
            rArr[m] = r;
            aArr[m] = a;
            bArr[m] = b;
            xComp = a * xComp;
            yComp = a * yComp + b * ts;
        }

        double thetaStart = yComp / (1.0 - xComp);
        if (thetaStartEndOut != null && thetaStartEndOut.length >= 1) {
            thetaStartEndOut[0] = thetaStart;
        }

        double[] thetaBar = new double[12];
        double cur = thetaStart;
        for (int m = 0; m < 12; m++) {
            thetaBar[m] = EbCoords.canonicalFinite(
                thetaStar[m] + (cur - thetaStar[m]) * (bArr[m] / rArr[m]),
                "thetaBar"
            );
            cur = aArr[m] * cur + bArr[m] * thetaStar[m];
        }
        if (thetaStartEndOut != null && thetaStartEndOut.length >= 2) {
            thetaStartEndOut[1] = cur;
        }
        return thetaBar;
    }

    /** Murphy & Koop (2005) saturation vapor pressure e_s [Pa] over ice (< 273.15 K) and liquid water (>= 273.15 K). */
    public static double saturationVaporPressurePa(double tempC, boolean[] clampedFlagOut) {
        double tkRaw = tempC + 273.15;
        boolean clamped = tkRaw < 150.0 || tkRaw > 330.0;
        if (clampedFlagOut != null && clampedFlagOut.length > 0 && clamped) {
            clampedFlagOut[0] = true;
        }
        double tk = EbCoords.clamp(tkRaw, 150.0, 330.0);
        double lnTk = StrictMath.log(tk);
        double lnEs;
        if (tk < 273.15) {
            lnEs = 9.550426 - (5723.265 / tk) + 3.53068 * lnTk - 0.00728332 * tk;
        } else {
            lnEs = 54.842763 - (6763.22 / tk) - 4.210 * lnTk + 0.000367 * tk
                + StrictMath.tanh(0.0415 * (tk - 218.8))
                * (53.878 - (1331.22 / tk) - 9.44523 * lnTk + 0.014025 * tk);
        }
        return StrictMath.exp(lnEs);
    }

    /** Column precipitable water capacity W_s [mm = kg/m^2] from air temperature T^c [°C]. */
    public static double saturationColumnWaterMm(double tempC, double scaleHeightHvM, boolean[] clampedFlagOut) {
        double tk = EbCoords.clamp(tempC + 273.15, 150.0, 330.0);
        double es = saturationVaporPressurePa(tempC, clampedFlagOut);
        return EbCoords.canonicalZero((scaleHeightHvM * es) / (RV_VAPOR * tk));
    }

    /** Single advection/condensation step per climate/SPECIFICATION.md §3. */
    public static MoistureStepDiagnostic executeMoistureStep(
            double wUpwindMm,
            double wCurrentOldMm,
            double wsMm,
            double targetFracF,
            double tauPDays,
            double tauXDays,
            double dtDays
    ) {
        double v = StrictMath.min(wUpwindMm, wsMm);
        double oCond = wUpwindMm - v;
        double bp = v * (-StrictMath.expm1(-dtDays / tauPDays));
        double vPrime = v - bp;
        double jx = (targetFracF * wsMm - vPrime) * (-StrictMath.expm1(-dtDays / tauXDays));
        double wNew = vPrime + jx;
        double pRate = (oCond + bp) / dtDays;
        double residual = (wNew - wCurrentOldMm) - ((wUpwindMm - wCurrentOldMm) + jx - dtDays * pRate);
        return new MoistureStepDiagnostic(v, oCond, bp, jx, wNew, pRate, residual);
    }

    /** Hargreaves-Samani monthly reference evapotranspiration ET0 [mm/month] per climate/SPECIFICATION.md §4. */
    public static double computeMonthlyEt0Mm(int monthDays, double t2mC, double sqrtDtr, double rmMjPerM2Day) {
        double daily = 0.0023 * (t2mC + 17.8) * sqrtDtr * 0.408 * rmMjPerM2Day;
        return EbCoords.canonicalZero(monthDays * StrictMath.max(0.0, daily));
    }

    /**
     * Solves coarse climate over target window B = [minCx..minCx+nx-1] x [minCz..minCz+nz-1]
     * with full self-contained upstream halos (+22 in X, +6 in Z per climate/ALGORITHM.md §1).
     */
    public static CoarseClimateWindow solveCoarseWindow(
            long worldSeed64,
            EbProfile profile,
            EbTectonics tectonics,
            long minCx,
            long minCz,
            int nx,
            int nz
    ) {
        int nSteps = profile.advectionSteps(); // 16
        int airPasses = 2;
        int oceanHalo = EbOceanography.COARSE_MAX_STEPS_K; // 4

        // Advection window A extends B by nSteps along ±X
        long aMinCx = minCx - nSteps;
        long aMinCz = minCz;
        int aNx = nx + 2 * nSteps;
        int aNz = nz;

        // Air-exchange input U0 extends A by airPasses (2) in all directions
        long u0MinCx = aMinCx - airPasses;
        long u0MinCz = aMinCz - airPasses;
        int u0Nx = aNx + 2 * airPasses;
        int u0Nz = aNz + 2 * airPasses;

        // OceanCoarse BFS input extends U0 by oceanHalo (4) in all directions => +22 in X, +6 in Z around B
        long h0MinCx = u0MinCx - oceanHalo;
        long h0MinCz = u0MinCz - oceanHalo;
        int h0Nx = u0Nx + 2 * oceanHalo;
        int h0Nz = u0Nz + 2 * oceanHalo;

        double[] rawH0 = new double[h0Nx * h0Nz];
        for (int z = 0; z < h0Nz; z++) {
            long cz = h0MinCz + z;
            int row = z * h0Nx;
            for (int x = 0; x < h0Nx; x++) {
                long cx = h0MinCx + x;
                EbTectonics.MeterPoint pt = EbTectonics.MeterPoint.fromCoarseCell(cx, cz);
                rawH0[row + x] = tectonics.prior(worldSeed64, profile, pt).h0();
            }
        }

        EbOceanography.OceanMaskWindow oceanMaskU0 = EbOceanography.computeBoundedMask(
            rawH0, u0Nx, u0Nz, EbOceanography.COARSE_DEEP_THRESHOLD_M, oceanHalo
        );

        // Extract H0 on U0 window and solve 12-month thermal balance per column
        double[] h0OnU0 = new double[u0Nx * u0Nz];
        for (int z = 0; z < u0Nz; z++) {
            int srcRow = (z + oceanHalo) * h0Nx + oceanHalo;
            System.arraycopy(rawH0, srcRow, h0OnU0, z * u0Nx, u0Nx);
        }

        double[] latOnU0Rows = new double[u0Nz];
        double[][] rmOnU0Rows = new double[u0Nz][12];
        double[][] qmOnU0Rows = new double[u0Nz][12];
        for (int z = 0; z < u0Nz; z++) {
            long cz = u0MinCz + z;
            long zMeters = cz * 16_384L + 8_192L;
            double phi = pseudoLatitudeRad(worldSeed64, zMeters);
            latOnU0Rows[z] = phi;
            double[] rm = monthlyMeanInsolationMjPerM2Day(phi);
            rmOnU0Rows[z] = rm;
            for (int m = 0; m < 12; m++) {
                qmOnU0Rows[z][m] = (rm[m] * 1.0e6) / EbCoords.DAY_SECONDS;
            }
        }

        double[][] thetaBarU0 = new double[12][u0Nx * u0Nz];
        double[] m0Indicator = new double[u0Nx * u0Nz];
        EbOceanography.MarineThermalState[] bMarineStates = new EbOceanography.MarineThermalState[nx * nz];
        boolean[] bOceanCoarse = new boolean[nx * nz];

        for (int z = 0; z < u0Nz; z++) {
            long cz = u0MinCz + z;
            int row = z * u0Nx;
            double[] qm = qmOnU0Rows[z];
            for (int x = 0; x < u0Nx; x++) {
                long cx = u0MinCx + x;
                int idx = row + x;
                boolean isOcean = oceanMaskU0.oceanAt(x, z);
                m0Indicator[idx] = isOcean ? 1.0 : 0.0;
                double cHeat = isOcean
                    ? EbOceanography.totalHeatCapacity(h0OnU0[idx], profile.mixedLayerDepthM())
                    : C_LAND;
                double[] tb = solvePeriodicThermalYear(cHeat, qm, null);
                for (int m = 0; m < 12; m++) {
                    thetaBarU0[m][idx] = tb[m];
                }
                if (cx >= minCx && cx < minCx + nx && cz >= minCz && cz < minCz + nz) {
                    int bx = (int) (cx - minCx);
                    int bz = (int) (cz - minCz);
                    int bIdx = bz * nx + bx;
                    bOceanCoarse[bIdx] = isOcean;
                    if (isOcean) {
                        bMarineStates[bIdx] = EbOceanography.buildMarineThermalState(
                            h0OnU0[idx], profile.mixedLayerDepthM(), tb
                        );
                    }
                }
            }
        }

        // Two synchronous 5-point air-exchange passes on marine indicator M: U0 -> U1 (shrink 1) -> A (shrink 2)
        double[] m2OnA = twoPassAirExchange(m0Indicator, u0Nx, u0Nz);
        double[] bMarineM2 = new double[nx * nz];
        for (int bz = 0; bz < nz; bz++) {
            int aRow = bz * aNx + nSteps;
            System.arraycopy(m2OnA, aRow, bMarineM2, bz * nx, nx);
        }

        // Row-dependent latitude parameters on A (rows of A == rows of B: z in 0..nz-1 => u0 row z + airPasses)
        double[] subTropSuppressionS = new double[aNz];
        double[] eastMoveWeightW = new double[aNz];
        double[] tauPDaysRow = new double[aNz];
        double[][] bInsolationMjDay = new double[12][nz];

        for (int az = 0; az < aNz; az++) {
            int u0RowIdx = az + airPasses;
            double absLatDeg = (StrictMath.abs(latOnU0Rows[u0RowIdx]) * 180.0) / StrictMath.PI;
            double diff = (absLatDeg - 27.0) / 10.0;
            double s = StrictMath.exp(-(diff * diff));
            subTropSuppressionS[az] = s;
            eastMoveWeightW[az] = 0.2 + 0.6 * sigmoid((absLatDeg - 30.0) / 4.0) * sigmoid((60.0 - absLatDeg) / 4.0);
            tauPDaysRow[az] = 7.0 + 13.0 * s;
            for (int m = 0; m < 12; m++) {
                bInsolationMjDay[m][az] = rmOnU0Rows[u0RowIdx][m];
            }
        }

        // Extract g^c (0 in ocean, else H0) and OceanCoarse on A
        double[] gcClampedOnA = new double[aNx * aNz];
        boolean[] oceanOnA = new boolean[aNx * aNz];
        boolean anyElevClamped = false;
        for (int az = 0; az < aNz; az++) {
            int u0Z = az + airPasses;
            for (int ax = 0; ax < aNx; ax++) {
                int u0X = ax + airPasses;
                int u0Idx = u0Z * u0Nx + u0X;
                int aIdx = az * aNx + ax;
                boolean isOcean = oceanMaskU0.oceanAt(u0X, u0Z);
                oceanOnA[aIdx] = isOcean;
                double gc = isOcean ? 0.0 : h0OnU0[u0Idx];
                if (gc < -450.0 || gc > 8000.0) {
                    anyElevClamped = true;
                }
                gcClampedOnA[aIdx] = EbCoords.clamp(gc, -450.0, 8000.0);
            }
        }

        double dtDays = EbCoords.COARSE_DELTA_M / (EbCoords.DAY_SECONDS * profile.advectionSpeedMps());
        double[][] bU2AirC = new double[12][nx * nz];
        double[][] bPrecipMm = new double[12][nx * nz];
        boolean[] vaporClampFlag = { false };

        double[] wsOnA = new double[aNx];
        double[] fTargetRow = new double[aNx];
        double[] tauXRow = new double[aNx];

        for (int m = 0; m < 12; m++) {
            double[] u2OnA = twoPassAirExchange(thetaBarU0[m], u0Nx, u0Nz);
            int daysInMonth = EbCoords.MONTH_DAYS[m];

            for (int az = 0; az < aNz; az++) {
                int aRowOffset = az * aNx;
                int bRowOffset = az * nx;
                System.arraycopy(u2OnA, aRowOffset + nSteps, bU2AirC[m], bRowOffset, nx);

                double s = subTropSuppressionS[az];
                double fLand = 0.74 - 0.34 * s;
                double tauP = tauPDaysRow[az];
                double wWeight = eastMoveWeightW[az];

                for (int ax = 0; ax < aNx; ax++) {
                    int aIdx = aRowOffset + ax;
                    double tc = u2OnA[aIdx] - profile.lapseRateKPerM() * gcClampedOnA[aIdx];
                    wsOnA[ax] = saturationColumnWaterMm(tc, profile.vaporScaleHeightM(), vaporClampFlag);
                    boolean isOcean = oceanOnA[aIdx];
                    fTargetRow[ax] = isOcean ? 0.85 : fLand;
                    tauXRow[ax] = isOcean ? 0.7 : 2.0;
                }

                // Branch +X (dir = +1): start over [0 .. nSteps + nx - 1] (16 cells west of B plus B)
                int spanLen = nx + nSteps;
                double[] wCur = new double[spanLen];
                double[] wNext = new double[spanLen];
                double[] pPlusFinal = new double[nx];
                for (int idx = 0; idx < spanLen; idx++) {
                    wCur[idx] = fTargetRow[idx] * wsOnA[idx];
                }
                for (int step = 1; step <= nSteps; step++) {
                    // Active indices shrink from the upwind (west) side by 1 per step: [step .. spanLen - 1]
                    for (int idx = step; idx < spanLen; idx++) {
                        MoistureStepDiagnostic diag = executeMoistureStep(
                            wCur[idx - 1], wCur[idx], wsOnA[idx], fTargetRow[idx], tauP, tauXRow[idx], dtDays
                        );
                        wNext[idx] = diag.wNewMm();
                        if (step == nSteps) {
                            pPlusFinal[idx - nSteps] = diag.precipRateMmPerDay();
                        }
                    }
                    double[] tmp = wCur;
                    wCur = wNext;
                    wNext = tmp;
                }

                // Branch -X (dir = -1): start over [nSteps .. nSteps + nx + nSteps - 1] (B plus 16 cells east of B)
                double[] pMinusFinal = new double[nx];
                for (int idx = 0; idx < spanLen; idx++) {
                    int aCol = nSteps + idx;
                    wCur[idx] = fTargetRow[aCol] * wsOnA[aCol];
                }
                for (int step = 1; step <= nSteps; step++) {
                    // Active indices shrink from the upwind (east) side by 1 per step: [0 .. spanLen - 1 - step]
                    int hiLimit = spanLen - 1 - step;
                    for (int idx = 0; idx <= hiLimit; idx++) {
                        int aCol = nSteps + idx;
                        MoistureStepDiagnostic diag = executeMoistureStep(
                            wCur[idx + 1], wCur[idx], wsOnA[aCol], fTargetRow[aCol], tauP, tauXRow[aCol], dtDays
                        );
                        wNext[idx] = diag.wNewMm();
                        if (step == nSteps) {
                            pMinusFinal[idx] = diag.precipRateMmPerDay();
                        }
                    }
                    double[] tmp = wCur;
                    wCur = wNext;
                    wNext = tmp;
                }

                // Sum +X branch BEFORE -X branch per climate/ALGORITHM.md §2
                for (int bx = 0; bx < nx; bx++) {
                    double combinedRate = wWeight * pPlusFinal[bx] + (1.0 - wWeight) * pMinusFinal[bx];
                    bPrecipMm[m][bRowOffset + bx] = EbCoords.canonicalFinite(daysInMonth * combinedRate, "P_coarse");
                }
            }
        }

        return new CoarseClimateWindow(
            minCx, minCz, nx, nz,
            bU2AirC, bPrecipMm, bInsolationMjDay, bMarineM2, bOceanCoarse, bMarineStates,
            anyElevClamped, vaporClampFlag[0]
        );
    }

    /** Two synchronous 5-point smoothing passes U' = 0.5*U + 0.125*(U_W + U_E + U_N + U_S), shrinking by 1 per pass. */
    private static double[] twoPassAirExchange(double[] u0, int w0, int h0) {
        int w1 = w0 - 2;
        int h1 = h0 - 2;
        double[] u1 = new double[w1 * h1];
        for (int z = 0; z < h1; z++) {
            int srcZ = z + 1;
            int dstRow = z * w1;
            for (int x = 0; x < w1; x++) {
                int srcX = x + 1;
                int c = srcZ * w0 + srcX;
                double neighbors = (u0[c - 1] + u0[c + 1]) + (u0[c - w0] + u0[c + w0]);
                u1[dstRow + x] = 0.5 * u0[c] + 0.125 * neighbors;
            }
        }

        int w2 = w1 - 2;
        int h2 = h1 - 2;
        double[] u2 = new double[w2 * h2];
        for (int z = 0; z < h2; z++) {
            int srcZ = z + 1;
            int dstRow = z * w2;
            for (int x = 0; x < w2; x++) {
                int srcX = x + 1;
                int c = srcZ * w1 + srcX;
                double neighbors = (u1[c - 1] + u1[c + 1]) + (u1[c - w1] + u1[c + w1]);
                u2[dstRow + x] = EbCoords.canonicalZero(0.5 * u1[c] + 0.125 * neighbors);
            }
        }
        return u2;
    }

    private static double sigmoid(double y) {
        return 1.0 / (1.0 + StrictMath.exp(-y));
    }
}
