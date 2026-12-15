package dev.stratafront.eb.science;

import dev.stratafront.eb.core.EbCoords;
import dev.stratafront.eb.core.EbPhilox;
import dev.stratafront.eb.core.EbProfile;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;

/**
 * EB-S1 Tectonics (T1): synthetic plate kinematics, exact rational Voronoi ridge clipping,
 * thin-sheet divergence/shear (England & McKenzie 1982), Airy/oceanic isostasy, and
 * Parsons & Sclater (1977) young oceanic cooling per research/tectonics/*.md.
 */
public final class EbTectonics {
    public static final int FIELD_PLATE = 100;
    public static final int FIELD_CONT_BROAD = 101;
    public static final int FIELD_CONT_FINE = 102;
    public static final int FIELD_THICK_BROAD = 103;
    public static final int FIELD_THICK_FINE = 104;
    public static final int FIELD_OCEAN_OLD_AGE = 105;
    public static final int FIELD_RESIDUAL_16K = 106;
    public static final int FIELD_RESIDUAL_4K = 107;
    public static final int FIELD_RESIDUAL_2K = 108;

    public static final double RHO_MANTLE = 3300.0;
    public static final double RHO_CRUST = 2800.0;
    public static final double RHO_SEAWATER_ISO = 1030.0;
    public static final double T_REF_M = 35_000.0;
    public static final double MIN_SPREADING_UN = 0.005; // m/yr
    public static final double MAX_SPREADING_C = 0.20;

    private static final int MAX_CACHED_SQUARES = 4096;

    /** Exact meter + sub-meter coordinate to avoid precision loss at large global addresses. */
    public record MeterPoint(long xInt, double xFrac, long zInt, double zFrac) {
        public static MeterPoint fromExactMeters(long xMeters, long zMeters) {
            return new MeterPoint(xMeters, 0.0, zMeters, 0.0);
        }

        public static MeterPoint fromHydroCell(long hx, long hz) {
            return new MeterPoint(hx * 512L + 256L, 0.0, hz * 512L + 256L, 0.0);
        }

        public static MeterPoint fromCoarseCell(long cx, long cz) {
            return new MeterPoint(cx * 16_384L + 8_192L, 0.0, cz * 16_384L + 8_192L, 0.0);
        }

        public static MeterPoint fromBlockCenter(long bx, long bz) {
            EbCoords.validateBlockCoords(bx, bz);
            return new MeterPoint(bx * 16L + 8L, 0.0, bz * 16L + 8L, 0.0);
        }

        public static MeterPoint fromOffset(long baseXM, long baseZM, double dxM, double dzM) {
            long fx = (long) StrictMath.floor(dxM);
            long fz = (long) StrictMath.floor(dzM);
            return new MeterPoint(baseXM + fx, dxM - fx, baseZM + fz, dzM - fz);
        }
    }

    /** Synthetic plate center and velocity vector in m/yr. */
    public record PlateSite(long ix, long iz, long cxM, long czM, double vx, double vz) implements Comparable<PlateSite> {
        @Override
        public int compareTo(PlateSite o) {
            return EbCoords.compareLex(this.ix, this.iz, o.ix, o.iz);
        }
    }

    /** Clipped Voronoi boundary edge between plates i < j. */
    public record VoronoiEdge(
            PlateSite plateI,
            PlateSite plateJ,
            long dcx,
            long dcz,
            double loS,
            double hiS,
            double lengthM,
            double unMPerYr,
            double utMPerYr,
            boolean activeSpreading
    ) {
        /** Distance in meters from point p to this Voronoi segment. */
        public double distanceTo(MeterPoint p) {
            double px = (p.xInt() - plateI.cxM()) + p.xFrac();
            double pz = (p.zInt() - plateI.czM()) + p.zFrac();
            double mx = 0.5 * dcx;
            double mz = 0.5 * dcz;
            double tx = -dcz;
            double tz = dcx;
            double tNorm2 = tx * tx + tz * tz;
            double s = EbCoords.clamp(((px - mx) * tx + (pz - mz) * tz) / tNorm2, loS, hiS);
            double qx = mx + s * tx;
            double qz = mz + s * tz;
            return StrictMath.hypot(px - qx, pz - qz);
        }
    }

    /** Full output of prior(p) per tectonics/SPECIFICATION.md §3-4. */
    public record PriorSample(
            double h0,
            double zIso,
            double residual,
            double continentFraction,
            double tiCrustM,
            double tCrustM,
            double epsilon,
            double divergencePerYr,
            double shearPerYr,
            double fractureIndex,
            double activity,
            double oceanAgeMa,
            boolean legacyAge,
            boolean invalidOcean,
            boolean capEpsilon,
            boolean capT
    ) {}

    private record SquareKey(long seed, long latticeL, long ix, long iz) {}

    private final ConcurrentHashMap<SquareKey, List<VoronoiEdge>> edgeCache = new ConcurrentHashMap<>();

    public EbTectonics() {}

    /**
     * Smooth inherited scalar field F(field, stepL, p, event) in [-1, 1] on Philox stream=2, epoch=0, lane=0.
     * Uses exact integer floorDiv/floorMod before converting fractional offset to binary64.
     */
    public static double inheritedField(long worldSeed64, int field, long stepLMeters, MeterPoint p, int event) {
        long ix = Math.floorDiv(p.xInt(), stepLMeters);
        long iz = Math.floorDiv(p.zInt(), stepLMeters);
        long rx = Math.floorMod(p.xInt(), stepLMeters);
        long rz = Math.floorMod(p.zInt(), stepLMeters);
        double u = EbCoords.smoothstep((rx + p.xFrac()) / (double) stepLMeters);
        double v = EbCoords.smoothstep((rz + p.zFrac()) / (double) stepLMeters);

        double f00 = 2.0 * EbPhilox.uniform(worldSeed64, EbPhilox.STREAM_TECTONICS_GEOLOGY, 0, field, event, ix, iz, 0) - 1.0;
        double f10 = 2.0 * EbPhilox.uniform(worldSeed64, EbPhilox.STREAM_TECTONICS_GEOLOGY, 0, field, event, ix + 1L, iz, 0) - 1.0;
        double f01 = 2.0 * EbPhilox.uniform(worldSeed64, EbPhilox.STREAM_TECTONICS_GEOLOGY, 0, field, event, ix, iz + 1L, 0) - 1.0;
        double f11 = 2.0 * EbPhilox.uniform(worldSeed64, EbPhilox.STREAM_TECTONICS_GEOLOGY, 0, field, event, ix + 1L, iz + 1L, 0) - 1.0;
        return EbCoords.bilinear(f00, f10, f01, f11, u, v);
    }

    /** Continentality C in [0, 1] per tectonics/SPECIFICATION.md §1. */
    public static double continentality(long worldSeed64, MeterPoint p) {
        double f1 = inheritedField(worldSeed64, FIELD_CONT_BROAD, 524_288L, p, 0);
        double f2 = inheritedField(worldSeed64, FIELD_CONT_FINE, 131_072L, p, 0);
        return EbCoords.smoothstep((0.78 * f1 + 0.22 * f2 + 0.05) / 0.38);
    }

    /** Deterministic plate site c_i and velocity v_i in lattice square (ix, iz) of side L meters. */
    public static PlateSite plateSite(long worldSeed64, long latticeL, long ix, long iz) {
        int[] words = EbPhilox.words(worldSeed64, EbPhilox.STREAM_TECTONICS_GEOLOGY, 0, FIELD_PLATE, 0, ix, iz);
        double u0 = EbPhilox.wordToOpenUniform(words[0]);
        double u1 = EbPhilox.wordToOpenUniform(words[1]);
        double u2 = EbPhilox.wordToOpenUniform(words[2]);
        double u3 = EbPhilox.wordToOpenUniform(words[3]);

        long offX = (long) StrictMath.floor(latticeL * (0.25 + 0.5 * u0));
        long offZ = (long) StrictMath.floor(latticeL * (0.25 + 0.5 * u1));
        double speed = 0.005 + 0.040 * u2;
        double angle = 2.0 * StrictMath.PI * u3;
        double vx = speed * StrictMath.cos(angle);
        double vz = speed * StrictMath.sin(angle);
        return new PlateSite(ix, iz, ix * latticeL + offX, iz * latticeL + offZ, vx, vz);
    }

    /** Evaluates prior(p) with nominal search radii (±2 for kinematics, ±3 for spreading ridges). */
    public PriorSample prior(long worldSeed64, EbProfile profile, MeterPoint p) {
        return priorWithSearchRadii(worldSeed64, profile, p, 2, 3);
    }

    /** Evaluates prior(p) with explicit search radii (allows validating ±2/±3 == ±4/±5). */
    public PriorSample priorWithSearchRadii(
            long worldSeed64,
            EbProfile profile,
            MeterPoint p,
            int plateSearchRadius,
            int ridgeSearchRadius
    ) {
        long latticeL = StrictMath.round(profile.plateLatticeMeters());
        double c = continentality(worldSeed64, p);
        double ti = 38_500.0
            + 3_200.0 * inheritedField(worldSeed64, FIELD_THICK_BROAD, 131_072L, p, 0)
            + 900.0 * inheritedField(worldSeed64, FIELD_THICK_FINE, 32_768L, p, 0);
        double tOld = 55.0 + 15.0 * inheritedField(worldSeed64, FIELD_OCEAN_OLD_AGE, 262_144L, p, 0);

        long qx = Math.floorDiv(p.xInt(), latticeL);
        long qz = Math.floorDiv(p.zInt(), latticeL);

        int side = 2 * plateSearchRadius + 1;
        List<PlateSite> candidates = new ArrayList<>(side * side);
        for (int dx = -plateSearchRadius; dx <= plateSearchRadius; dx++) {
            for (int dz = -plateSearchRadius; dz <= plateSearchRadius; dz++) {
                candidates.add(plateSite(worldSeed64, latticeL, qx + dx, qz + dz));
            }
        }

        KinematicsResult kin = evaluateKinematics(candidates, p, profile.deformationHalfWidthM(), profile.tectonicEpisodeYears(), ti);

        double tOcean = 0.0;
        boolean legacyAge = true;
        boolean invalidOcean = false;
        if (c < 1.0) {
            double rCutoff = profile.spreadingCutoffMeters();
            double bestT = tOld;
            for (int dx = -ridgeSearchRadius; dx <= ridgeSearchRadius; dx++) {
                for (int dz = -ridgeSearchRadius; dz <= ridgeSearchRadius; dz++) {
                    List<VoronoiEdge> edges = canonicalEdgesOwnedBy(worldSeed64, latticeL, qx + dx, qz + dz, plateSearchRadius);
                    for (VoronoiEdge edge : edges) {
                        if (!edge.activeSpreading()) continue;
                        double r = edge.distanceTo(p);
                        if (r >= rCutoff) continue;
                        double w = 0.5 * edge.unMPerYr();
                        double tRaw = r / (w * 1_000_000.0);
                        double blend = EbCoords.smoothstep((r / rCutoff - 0.65) / 0.35);
                        double minOldRaw = StrictMath.min(tOld, tRaw);
                        double tEdge = minOldRaw + blend * (tOld - minOldRaw);
                        if (tEdge < bestT) {
                            bestT = tEdge;
                            legacyAge = false;
                        }
                    }
                }
            }
            tOcean = EbCoords.clamp(bestT, 0.0, 70.0);
        } else {
            invalidOcean = true;
            legacyAge = false;
        }

        double dOcean = invalidOcean ? 0.0 : (2500.0 + 350.0 * StrictMath.sqrt(tOcean));
        double buoyancy = c * (RHO_MANTLE - RHO_CRUST) * (kin.tCrustM() - T_REF_M)
            - (1.0 - c) * (RHO_MANTLE - RHO_SEAWATER_ISO) * dOcean;
        double zIso = buoyancy >= 0.0
            ? buoyancy / RHO_MANTLE
            : buoyancy / (RHO_MANTLE - RHO_SEAWATER_ISO);

        double residual = 0.0;
        if (profile.tectonicResidualEnabled() && c > 0.0) {
            double amp = 0.20 + 0.80 * kin.activity();
            double rSum = 240.0 * inheritedField(worldSeed64, FIELD_RESIDUAL_16K, 16_384L, p, 0)
                + 105.0 * inheritedField(worldSeed64, FIELD_RESIDUAL_4K, 4_096L, p, 0)
                + 32.0 * inheritedField(worldSeed64, FIELD_RESIDUAL_2K, 2_048L, p, 0);
            residual = c * amp * rSum;
        }
        double h0 = zIso + residual;

        return new PriorSample(
            EbCoords.canonicalFinite(h0, "H0"),
            EbCoords.canonicalFinite(zIso, "Z_iso"),
            EbCoords.canonicalFinite(residual, "residual"),
            EbCoords.canonicalFinite(c, "C"),
            EbCoords.canonicalFinite(ti, "T_i"),
            EbCoords.canonicalFinite(kin.tCrustM(), "T"),
            EbCoords.canonicalFinite(kin.epsilon(), "epsilon"),
            EbCoords.canonicalFinite(kin.divergence(), "delta"),
            EbCoords.canonicalFinite(kin.shear(), "gamma"),
            EbCoords.canonicalFinite(kin.fractureIndex(), "fractureIndex"),
            EbCoords.canonicalFinite(kin.activity(), "activity"),
            EbCoords.canonicalFinite(tOcean, "tOcean"),
            legacyAge,
            invalidOcean,
            kin.capEpsilon(),
            kin.capT()
        );
    }

    public record KinematicsResult(
            double divergence,
            double shear,
            double epsilon,
            double tCrustM,
            double fractureIndex,
            double activity,
            boolean capEpsilon,
            boolean capT
    ) {}

    /**
     * Evaluates smooth partition-of-unity velocity gradient G = sum (v_i - v_anchor) (x) grad(pi_i)
     * directly on an ordered list of plate sites (usable both procedurally and in analytical fixtures).
     */
    public static KinematicsResult evaluateKinematics(
            List<PlateSite> orderedCandidates,
            MeterPoint p,
            double widthW,
            double tauYears,
            double tiCrustM
    ) {
        int n = orderedCandidates.size();
        double[] dists = new double[n];
        double[] dxToP = new double[n];
        double[] dzToP = new double[n];
        double dMin = Double.POSITIVE_INFINITY;
        double dSecond = Double.POSITIVE_INFINITY;

        for (int idx = 0; idx < n; idx++) {
            PlateSite site = orderedCandidates.get(idx);
            double dx = (p.xInt() - site.cxM()) + p.xFrac();
            double dz = (p.zInt() - site.czM()) + p.zFrac();
            double d = StrictMath.hypot(dx, dz);
            dxToP[idx] = dx;
            dzToP[idx] = dz;
            dists[idx] = d;
            if (d < dMin) {
                dSecond = dMin;
                dMin = d;
            } else if (d < dSecond) {
                dSecond = d;
            }
        }

        double gxx = 0.0;
        double gxz = 0.0;
        double gzx = 0.0;
        double gzz = 0.0;

        // Exact fast-path (ALGORITHM.md §4): if second-closest is > dMin + 2W, only one weight is non-zero => G = 0.
        if (dSecond <= dMin + 2.0 * widthW) {
            double[] aArr = new double[n];
            double[] gxArr = new double[n];
            double[] gzArr = new double[n];
            boolean[] active = new boolean[n];

            double aSum = 0.0;
            double gaX = 0.0;
            double gaZ = 0.0;
            int anchorIdx = -1;

            for (int i = 0; i < n; i++) {
                if (dists[i] > dMin + 2.0 * widthW) continue;
                PlateSite pi = orderedCandidates.get(i);
                double a = 1.0;
                double gx = 0.0;
                double gz = 0.0;

                for (int j = 0; j < n; j++) {
                    if (j == i || dists[j] > dMin + 4.0 * widthW) continue;
                    PlateSite pj = orderedCandidates.get(j);
                    long cijX = pj.cxM() - pi.cxM();
                    long cijZ = pj.czM() - pi.czM();
                    double len = StrictMath.hypot(cijX, cijZ);
                    if (len == 0.0) continue;
                    double nx = cijX / len;
                    double nz = cijZ / len;
                    // b_ij = (|p - c_j|^2 - |p - c_i|^2) / (2 |c_j - c_i|), computed via difference of vectors
                    // |p - c_j|^2 - |p - c_i|^2 = ((p - c_i) - (c_j - c_i))^2 - (p - c_i)^2 = |c_j - c_i|^2 - 2 (p - c_i).(c_j - c_i)
                    double dot = dxToP[i] * cijX + dzToP[i] * cijZ;
                    double bij = 0.5 * len - (dot / len);
                    double u = 0.5 + 0.5 * (bij / widthW);
                    double su = EbCoords.smoothstep(u);
                    double dsu = EbCoords.smoothstepDerivative(u);
                    double coeff = (a * dsu) / (2.0 * widthW);
                    gx = gx * su - coeff * nx;
                    gz = gz * su - coeff * nz;
                    a = a * su;
                    if (a == 0.0 && gx == 0.0 && gz == 0.0) {
                        break;
                    }
                }
                active[i] = true;
                aArr[i] = a;
                gxArr[i] = gx;
                gzArr[i] = gz;
                aSum += a;
                gaX += gx;
                gaZ += gz;
                if (anchorIdx < 0 && a > 0.0) {
                    anchorIdx = i;
                }
            }

            if (aSum <= 0.0 || anchorIdx < 0) {
                throw new IllegalStateException("Partition of unity weight sum A <= 0 in EbTectonics");
            }

            double invA2 = 1.0 / (aSum * aSum);
            PlateSite anchor = orderedCandidates.get(anchorIdx);
            for (int i = 0; i < n; i++) {
                if (!active[i] || i == anchorIdx) continue;
                PlateSite pi = orderedCandidates.get(i);
                double gradPiX = (gxArr[i] * aSum - aArr[i] * gaX) * invA2;
                double gradPiZ = (gzArr[i] * aSum - aArr[i] * gaZ) * invA2;
                double dvx = pi.vx() - anchor.vx();
                double dvz = pi.vz() - anchor.vz();
                gxx += dvx * gradPiX;
                gxz += dvx * gradPiZ;
                gzx += dvz * gradPiX;
                gzz += dvz * gradPiZ;
            }
        }

        double delta = gxx + gzz;
        double diffDiag = gxx - gzz;
        double sumOff = gxz + gzx;
        double gamma = StrictMath.hypot(diffDiag, sumOff);

        double rawEps = -tauYears * delta;
        boolean capEps = rawEps < -0.40 || rawEps > 0.55;
        double eps = EbCoords.clamp(rawEps, -0.40, 0.55);

        double rawT = tiCrustM * StrictMath.exp(eps);
        boolean capT = rawT < 22_000.0 || rawT > 68_000.0;
        double tCrust = EbCoords.clamp(rawT, 22_000.0, 68_000.0);

        double strainMag = tauYears * (StrictMath.abs(delta) + gamma);
        double fracture = -StrictMath.expm1(-strainMag);
        double activity = EbCoords.sat(strainMag);

        return new KinematicsResult(delta, gamma, eps, tCrust, fracture, activity, capEps, capT);
    }

    /** Returns canonical Voronoi edges owned by square (ix, iz) with i < j and |jx - ix| <= clipRadius, |jz - iz| <= clipRadius. */
    public List<VoronoiEdge> canonicalEdgesOwnedBy(long worldSeed64, long latticeL, long ix, long iz, int clipRadius) {
        if (clipRadius == 2) {
            SquareKey key = new SquareKey(worldSeed64, latticeL, ix, iz);
            List<VoronoiEdge> cached = edgeCache.get(key);
            if (cached != null) {
                return cached;
            }
            List<VoronoiEdge> computed = computeEdgesOwnedBy(worldSeed64, latticeL, ix, iz, 2);
            if (edgeCache.size() >= MAX_CACHED_SQUARES) {
                edgeCache.clear();
            }
            edgeCache.put(key, computed);
            return computed;
        }
        return computeEdgesOwnedBy(worldSeed64, latticeL, ix, iz, clipRadius);
    }

    private static List<VoronoiEdge> computeEdgesOwnedBy(long worldSeed64, long latticeL, long ix, long iz, int clipRadius) {
        PlateSite pi = plateSite(worldSeed64, latticeL, ix, iz);
        int side = 2 * clipRadius + 1;
        List<PlateSite> neighbors = new ArrayList<>(side * side - 1);
        for (int dx = -clipRadius; dx <= clipRadius; dx++) {
            for (int dz = -clipRadius; dz <= clipRadius; dz++) {
                if (dx == 0 && dz == 0) continue;
                neighbors.add(plateSite(worldSeed64, latticeL, ix + dx, iz + dz));
            }
        }

        double maxNeighborDist = 2.122 * latticeL;
        List<VoronoiEdge> out = new ArrayList<>(6);
        for (PlateSite pj : neighbors) {
            if (pi.compareTo(pj) >= 0) continue; // Canonical owner: i < j
            long dcx = pj.cxM() - pi.cxM();
            long dcz = pj.czM() - pi.czM();
            if (StrictMath.hypot(dcx, dcz) > maxNeighborDist && clipRadius == 2) continue;

            VoronoiEdge clipped = clipVoronoiEdgeRational(worldSeed64, pi, pj, neighbors);
            if (clipped != null) {
                out.add(clipped);
            }
        }
        return List.copyOf(out);
    }

    /**
     * Exact rational half-plane clipping per tectonics/ALGORITHM.md §2 using BigInteger cross-products
     * on t' = (-dcz, dcx), s in [-4, 4].
     */
    public static VoronoiEdge clipVoronoiEdgeRational(
            long worldSeed64,
            PlateSite pi,
            PlateSite pj,
            List<PlateSite> allNeighborsAroundI
    ) {
        long dcx = pj.cxM() - pi.cxM();
        long dcz = pj.czM() - pi.czM();
        if (dcx == 0L && dcz == 0L) return null;

        long tx = -dcz;
        long tz = dcx;

        long loNum = -4L;
        long loDen = 1L;
        long hiNum = 4L;
        long hiDen = 1L;

        for (PlateSite pk : allNeighborsAroundI) {
            if (pk.ix() == pj.ix() && pk.iz() == pj.iz()) continue;
            if (pk.ix() == pi.ix() && pk.iz() == pi.iz()) continue;
            long dkx = pk.cxM() - pi.cxM();
            long dkz = pk.czM() - pi.czM();

            // Requirement: a * s <= b where m = (c_j - c_i) / 2 => 2m = (dcx, dcz)
            // a = 2 * (t' . d_k), b = d_k . d_k - (2m . d_k)
            long a = 2L * (tx * dkx + tz * dkz);
            long b = (dkx * dkx + dkz * dkz) - (dcx * dkx + dcz * dkz);

            if (a == 0L) {
                if (b < 0L) return null;
                continue;
            }
            if (a > 0L) {
                // s <= b / a
                if (compareFraction(b, a, hiNum, hiDen) < 0) {
                    hiNum = b;
                    hiDen = a;
                }
            } else {
                // s >= (-b) / (-a)
                long num = -b;
                long den = -a;
                if (compareFraction(num, den, loNum, loDen) > 0) {
                    loNum = num;
                    loDen = den;
                }
            }
            if (compareFraction(hiNum, hiDen, loNum, loDen) <= 0) {
                return null;
            }
        }

        double loS = (double) loNum / (double) loDen;
        double hiS = (double) hiNum / (double) hiDen;
        double distIJ = StrictMath.hypot(dcx, dcz);
        double lengthM = (hiS - loS) * distIJ;
        if (!(lengthM >= 0.001)) {
            return null;
        }

        double nx = dcx / distIJ;
        double nz = dcz / distIJ;
        double dvx = pj.vx() - pi.vx();
        double dvz = pj.vz() - pi.vz();
        double un = dvx * nx + dvz * nz;
        double ut = dvx * (-nz) + dvz * nx;

        boolean activeSpreading = false;
        if (un >= MIN_SPREADING_UN) {
            double sMid = 0.5 * (loS + hiS);
            double midDx = 0.5 * dcx + sMid * tx;
            double midDz = 0.5 * dcz + sMid * tz;
            MeterPoint mid = MeterPoint.fromOffset(pi.cxM(), pi.czM(), midDx, midDz);
            activeSpreading = continentality(worldSeed64, mid) <= MAX_SPREADING_C;
        }

        return new VoronoiEdge(pi, pj, dcx, dcz, loS, hiS, lengthM, un, ut, activeSpreading);
    }

    /** Exact rational comparison of num1/den1 vs num2/den2 with positive denominators den1 > 0, den2 > 0. */
    private static int compareFraction(long num1, long den1, long num2, long den2) {
        BigInteger lhs = BigInteger.valueOf(num1).multiply(BigInteger.valueOf(den2));
        BigInteger rhs = BigInteger.valueOf(num2).multiply(BigInteger.valueOf(den1));
        return lhs.compareTo(rhs);
    }
}
