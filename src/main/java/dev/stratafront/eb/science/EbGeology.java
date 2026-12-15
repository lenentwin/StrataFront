package dev.stratafront.eb.science;

import dev.stratafront.eb.core.EbCoords;
import dev.stratafront.eb.core.EbProfile;

/**
 * EB-S1 Geology (G1): implicit stratigraphic contacts, 8 paleodepositional episodes
 * with Ferguson & Church (2004) grain settling and Bosscher & Schlager (1992) carbonate growth,
 * 6 bedrock engineering classes, slice intersection, and mobile regolith mixture properties
 * per research/geology/*.md.
 */
public final class EbGeology {
    public static final int FIELD_COVER_THICKNESS = 200;
    public static final int FIELD_BASEMENT_CLASS = 201;
    public static final int FIELD_EPISODE_DEPTH = 202;
    public static final int FIELD_EPISODE_PATH = 203;
    public static final int FIELD_EPISODE_CONC = 204;
    public static final int FIELD_EPISODE_SAND_FRAC = 205;
    public static final int FIELD_EPISODE_DURATION = 206;

    public static final int EPISODE_COUNT = 8;
    public static final int ROCK_CLASS_COUNT = 6;
    public static final double SOLID_DENSITY_KG_M3 = 2650.0;
    public static final double FRESHWATER_DENSITY_KG_M3 = 1000.0;
    public static final double GRAVITY = 9.81;
    public static final double KINEMATIC_VISCOSITY = 1.0e-6;
    public static final double PALEO_SAND_DIAMETER_M = 0.00015;  // 150 um
    public static final double PALEO_FINE_DIAMETER_M = 0.000015; // 15 um
    public static final double PALEO_FLOW_SPEED_MPS = 0.25;
    public static final double PALEO_EVENT_FRAC = 0.001;

    // Precomputed Ferguson-Church settling velocities (C1 = 18.0, C2 = 1.0)
    public static final double SETTLING_VELOCITY_SAND_MPS = fergusonChurchSettlingVelocity(PALEO_SAND_DIAMETER_M);
    public static final double SETTLING_VELOCITY_FINE_MPS = fergusonChurchSettlingVelocity(PALEO_FINE_DIAMETER_M);

    /** Six bedrock engineering classes per geology/SPECIFICATION.md §G1.3. */
    public enum BedrockType {
        FELSIC(0, 0.0, 0.010, 0.8),
        MAFIC(1, 0.0, 0.016, 1.0),
        SANDSTONE(2, 0.03, 0.00060, 1.1),
        SHALE(3, 0.08, 0.000040, 1.4),
        LIMESTONE(4, 0.92, 0.004, 0.7),
        METAMORPHIC(5, 0.01, 0.012, 0.6);

        private static final BedrockType[] BY_ID = values();
        // Fixed ascending-D50 traversal order [3, 2, 4, 0, 5, 1] per geology/ALGORITHM.md
        public static final int[] D50_SORTED_IDS = { 3, 2, 4, 0, 5, 1 };

        private final int id;
        private final double carbonateFraction;
        private final double sourceD50M;
        private final double weatheringFactor;

        BedrockType(int id, double carbonateFraction, double sourceD50M, double weatheringFactor) {
            this.id = id;
            this.carbonateFraction = carbonateFraction;
            this.sourceD50M = sourceD50M;
            this.weatheringFactor = weatheringFactor;
        }

        public int id() { return id; }
        public double carbonateFraction() { return carbonateFraction; }
        public double sourceD50M() { return sourceD50M; }
        public double weatheringFactor() { return weatheringFactor; }

        public static BedrockType byId(int id) {
            return BY_ID[id];
        }
    }

    /** Universal grain settling velocity per Ferguson & Church (2004) Eq. 4 with C1=18, C2=1.0. */
    public static double fergusonChurchSettlingVelocity(double diameterMeters) {
        double r = (SOLID_DENSITY_KG_M3 / FRESHWATER_DENSITY_KG_M3) - 1.0; // 1.65
        double rg = r * GRAVITY;
        double d2 = diameterMeters * diameterMeters;
        double d3 = d2 * diameterMeters;
        double denom = 18.0 * KINEMATIC_VISCOSITY + StrictMath.sqrt(0.75 * 1.0 * rg * d3);
        return EbCoords.canonicalZero((rg * d2) / denom);
    }

    /** Immutable stratigraphic column recipe + initial regolith state at a coordinate. */
    public static final class StratigraphicColumn {
        private final BedrockType basementType;
        private final double b0;
        private final double zRoof;
        private final double[] contacts;     // length 9: b[0]=b0, b[1..8]=episodes
        private final BedrockType[] layerTypes; // length 8: episode 1..8 types
        private final double initialZr;
        private final double[] initialSolidMassM; // length 6
        private final double fractureIndex;
        private final double h0;

        public StratigraphicColumn(
                BedrockType basementType,
                double b0,
                double zRoof,
                double[] contacts,
                BedrockType[] layerTypes,
                double h0,
                double initialZr,
                double[] initialSolidMassM,
                double fractureIndex
        ) {
            this.basementType = basementType;
            this.b0 = b0;
            this.zRoof = zRoof;
            this.contacts = contacts.clone();
            this.layerTypes = layerTypes.clone();
            this.h0 = h0;
            this.initialZr = initialZr;
            this.initialSolidMassM = initialSolidMassM.clone();
            this.fractureIndex = fractureIndex;
        }

        public BedrockType basementType() { return basementType; }
        public double b0() { return b0; }
        public double zRoof() { return zRoof; }
        public double coverThicknessD() { return zRoof - b0; }
        public double contact(int idx) { return contacts[idx]; }
        public BedrockType episodeType(int episode1Based) { return layerTypes[episode1Based - 1]; }
        public double h0() { return h0; }
        public double initialZr() { return initialZr; }
        public double[] copyInitialSolidMassM() { return initialSolidMassM.clone(); }
        public double fractureIndex() { return fractureIndex; }

        /** Substance immediately below elevation y: intervals (b_{j-1}, b_j], basement for y <= b0. */
        public BedrockType rockBelow(double y) {
            if (y > zRoof + 1e-9) {
                throw new IllegalArgumentException("rockBelow query y=" + y + " exceeds Z_roof=" + zRoof);
            }
            if (y <= b0) {
                return basementType;
            }
            for (int j = 1; j <= EPISODE_COUNT; j++) {
                if (contacts[j] > contacts[j - 1] && y <= contacts[j]) {
                    return layerTypes[j - 1];
                }
            }
            return basementType;
        }

        /** Continuous vertical thickness of exposed LIMESTONE downward from z_r until the first different class. */
        public double exposedCarbonateThickness(double zr) {
            if (rockBelow(zr) != BedrockType.LIMESTONE) {
                return 0.0;
            }
            double bottom = zr;
            if (zr > b0) {
                for (int j = EPISODE_COUNT; j >= 1; j--) {
                    double lo = contacts[j - 1];
                    double hi = contacts[j];
                    if (hi <= lo || lo >= zr) continue;
                    if (layerTypes[j - 1] == BedrockType.LIMESTONE) {
                        bottom = lo;
                    } else {
                        return EbCoords.canonicalZero(zr - hi);
                    }
                }
            }
            // Note: basementType can only be MAFIC, METAMORPHIC, or FELSIC (never LIMESTONE).
            return EbCoords.canonicalZero(zr - bottom);
        }

        /**
         * Distance t_b downward from z_r to the next positive-thickness contact of a different or underlying unit,
         * or Double.POSITIVE_INFINITY if z_r is already inside the semi-infinite basement.
         */
        public double distanceToNextLowerContact(double zr) {
            if (zr <= b0) {
                return Double.POSITIVE_INFINITY;
            }
            for (int j = 1; j <= EPISODE_COUNT; j++) {
                double lo = contacts[j - 1];
                double hi = contacts[j];
                if (hi > lo && zr <= hi && zr > lo) {
                    return EbCoords.canonicalZero(zr - lo);
                }
            }
            return Double.POSITIVE_INFINITY;
        }

        /**
         * Computes solid thicknesses removed from each of the 6 bedrock classes across slice [lo, hi] (lo <= hi <= Z_roof),
         * with 16-ULP machine-rounding reconciliation per geomorphology/ALGORITHM.md.
         */
        public double[] intersectSlice(double lo, double hi) {
            double[] out = new double[ROCK_CLASS_COUNT];
            double target = hi - lo;
            if (target <= 0.0) {
                return out;
            }
            if (hi > zRoof + 1e-9) {
                throw new IllegalArgumentException("Slice hi=" + hi + " exceeds Z_roof=" + zRoof);
            }

            int lastTouchedClass = -1;
            double baseThick = StrictMath.max(0.0, StrictMath.min(hi, b0) - lo);
            if (baseThick > 0.0) {
                out[basementType.id()] += baseThick;
                lastTouchedClass = basementType.id();
            }
            for (int j = 1; j <= EPISODE_COUNT; j++) {
                double cLo = contacts[j - 1];
                double cHi = contacts[j];
                if (cHi <= cLo) continue;
                double overlap = StrictMath.min(hi, cHi) - StrictMath.max(lo, cLo);
                if (overlap > 0.0) {
                    int id = layerTypes[j - 1].id();
                    out[id] += overlap;
                    lastTouchedClass = id;
                }
            }

            double sum = 0.0;
            int largestId = 0;
            double largestVal = -1.0;
            for (int k = 0; k < ROCK_CLASS_COUNT; k++) {
                sum += out[k];
                if (out[k] > largestVal) {
                    largestVal = out[k];
                    largestId = k;
                }
            }
            double rem = target - sum;
            double maxScale = StrictMath.max(1.0, StrictMath.max(StrictMath.abs(hi), target));
            double tol = 16.0 * StrictMath.ulp(maxScale);
            if (StrictMath.abs(rem) > tol) {
                throw new IllegalStateException("Stratigraphic slice sum error exceeds 16 ULP: rem=" + rem + " tol=" + tol);
            }
            if (rem != 0.0 && lastTouchedClass >= 0) {
                if (out[lastTouchedClass] + rem >= 0.0) {
                    out[lastTouchedClass] = EbCoords.canonicalZero(out[lastTouchedClass] + rem);
                } else {
                    out[largestId] = EbCoords.canonicalZero(out[largestId] + rem);
                }
            }
            return out;
        }
    }

    /** Derived properties of the mobile regolith mixture m[0..5] per geology/ALGORITHM.md. */
    public record MixedRegolith(
            double solidTotalM,
            double regolithDepthM,
            double d50M,
            double mobileCarbonateFraction,
            boolean hasMobileMixture
    ) {}

    private EbGeology() {}

    /** Builds the stratigraphic column at point p from tectonic prior per geology/SPECIFICATION.md & ALGORITHM.md. */
    public static StratigraphicColumn buildColumn(
            long worldSeed64,
            EbProfile profile,
            EbTectonics.MeterPoint p,
            EbTectonics.PriorSample prior
    ) {
        double eps = prior.epsilon();
        double eMinus = EbCoords.sat(-eps / 0.40);
        double ePlus = EbCoords.sat(eps / 0.55);
        double c = prior.continentFraction();

        double f200 = EbTectonics.inheritedField(worldSeed64, FIELD_COVER_THICKNESS, 65_536L, p, 0);
        double aCover = 180.0 + 500.0 * f200 + 620.0 * eMinus - 820.0 * ePlus - 1150.0 * (1.0 - c);
        double b0 = prior.zIso() - aCover;
        double zRoof = StrictMath.max(b0, prior.zIso() + 512.0);
        double dTotal = zRoof - b0;

        BedrockType basementType;
        if (c < 0.45) {
            basementType = BedrockType.MAFIC;
        } else if (ePlus >= 0.55) {
            basementType = BedrockType.METAMORPHIC;
        } else {
            double f201 = EbTectonics.inheritedField(worldSeed64, FIELD_BASEMENT_CLASS, 131_072L, p, 0);
            basementType = f201 < -0.65 ? BedrockType.MAFIC : BedrockType.FELSIC;
        }

        double[] contacts = new double[EPISODE_COUNT + 1];
        BedrockType[] types = new BedrockType[EPISODE_COUNT];
        contacts[0] = b0;

        if (dTotal > 0.0) {
            double[] weights = new double[EPISODE_COUNT];
            double wSum = 0.0;
            for (int j = 1; j <= EPISODE_COUNT; j++) {
                double qDepth = 0.5 * (1.0 + EbTectonics.inheritedField(worldSeed64, FIELD_EPISODE_DEPTH, 65_536L, p, j));
                double qPath = 0.5 * (1.0 + EbTectonics.inheritedField(worldSeed64, FIELD_EPISODE_PATH, 65_536L, p, j));
                double qConc = 0.5 * (1.0 + EbTectonics.inheritedField(worldSeed64, FIELD_EPISODE_CONC, 65_536L, p, j));
                double qSand = 0.5 * (1.0 + EbTectonics.inheritedField(worldSeed64, FIELD_EPISODE_SAND_FRAC, 65_536L, p, j));
                double qDur = 0.5 * (1.0 + EbTectonics.inheritedField(worldSeed64, FIELD_EPISODE_DURATION, 65_536L, p, j));

                double dj = 5.0 + 150.0 * qDepth;
                double lj = 15_000.0 * qPath * qPath;
                double c0 = 0.005 + 0.075 * qConc;
                double aj = 0.2 + 0.6 * qSand;
                double etaj = 0.3 + 0.7 * qDur;

                double tj = lj / PALEO_FLOW_SPEED_MPS;
                double cSand = (aj * c0) * StrictMath.exp(-(SETTLING_VELOCITY_SAND_MPS * tj) / dj);
                double cFine = ((1.0 - aj) * c0) * StrictMath.exp(-(SETTLING_VELOCITY_FINE_MPS * tj) / dj);

                double factor = (PALEO_EVENT_FRAC * EbCoords.YEAR_SECONDS) / SOLID_DENSITY_KG_M3;
                double pSand = SETTLING_VELOCITY_SAND_MPS * cSand * factor;
                double pFine = SETTLING_VELOCITY_FINE_MPS * cFine * factor;

                double lightRatio = 4.0 * StrictMath.exp(-0.065 * dj);
                double pCarb = 0.00009 * StrictMath.tanh(lightRatio);

                double pTot = pSand + pFine + pCarb;
                double wj = etaj * pTot;
                weights[j - 1] = wj;
                wSum += wj;

                if (pCarb >= 0.50 * pTot) {
                    types[j - 1] = BedrockType.LIMESTONE;
                } else if (pSand >= pFine) {
                    types[j - 1] = BedrockType.SANDSTONE;
                } else {
                    types[j - 1] = BedrockType.SHALE;
                }
            }

            double acc = 0.0;
            for (int j = 1; j < EPISODE_COUNT; j++) {
                acc += weights[j - 1];
                contacts[j] = b0 + dTotal * (acc / wSum);
            }
            contacts[EPISODE_COUNT] = zRoof; // b8 assigned Z_roof exactly
        } else {
            for (int j = 1; j <= EPISODE_COUNT; j++) {
                contacts[j] = b0;
                types[j - 1] = basementType;
            }
        }

        double h0 = prior.h0();
        double hInit = h0 > 0.0 ? 0.40 : 0.0;
        double zr = h0 - hInit;
        double[] m = new double[ROCK_CLASS_COUNT];
        StratigraphicColumn temp = new StratigraphicColumn(
            basementType, b0, zRoof, contacts, types, h0, zr, m, prior.fractureIndex()
        );
        BedrockType exposed = temp.rockBelow(zr);
        if (hInit > 0.0) {
            m[exposed.id()] = (1.0 - profile.regolithPorosity()) * hInit;
        }
        return new StratigraphicColumn(
            basementType, b0, zRoof, contacts, types, h0, zr, m, prior.fractureIndex()
        );
    }

    /** Evaluates h_mob, median D50, and mobile carbonate fraction from solid thicknesses m[0..5]. */
    public static MixedRegolith mixedProperties(double[] m, BedrockType underlyingBedrock, double porosity) {
        double solidTotal = 0.0;
        for (int k = 0; k < ROCK_CLASS_COUNT; k++) {
            solidTotal += m[k];
        }
        double solidFrac = 1.0 - porosity;
        double hMob = EbCoords.canonicalZero(solidTotal / solidFrac);
        if (solidTotal <= 0.0) {
            return new MixedRegolith(0.0, 0.0, underlyingBedrock.sourceD50M(), 0.0, false);
        }
        double carbMass = 0.0;
        for (int k = 0; k < ROCK_CLASS_COUNT; k++) {
            carbMass += m[k] * BedrockType.byId(k).carbonateFraction();
        }
        double mobileCarb = EbCoords.canonicalZero(carbMass / solidTotal);

        double half = 0.5 * solidTotal;
        double acc = 0.0;
        double d50 = BedrockType.MAFIC.sourceD50M();
        for (int id : BedrockType.D50_SORTED_IDS) {
            acc += m[id];
            if (acc >= half) {
                d50 = BedrockType.byId(id).sourceD50M();
                break;
            }
        }
        return new MixedRegolith(EbCoords.canonicalZero(solidTotal), hMob, d50, mobileCarb, true);
    }

    /**
     * Sub-grid stratigraphic lookup from 4 surrounding 512 m cell centers per geology/ALGORITHM.md §2:
     * contacts b0..b8 are interpolated with identical non-negative bilinear weights (preserving b_j - b_{j-1} >= 0),
     * while discrete episode classes are chosen by max(cornerWeight * layerThicknessInCorner).
     */
    public static BedrockType sampleInterpolatedRockAt(
            StratigraphicColumn c00,
            StratigraphicColumn c10,
            StratigraphicColumn c01,
            StratigraphicColumn c11,
            double a,
            double b,
            double physicalElevationM
    ) {
        double w00 = (1.0 - a) * (1.0 - b);
        double w10 = a * (1.0 - b);
        double w01 = (1.0 - a) * b;
        double w11 = a * b;

        double b0 = EbCoords.bilinear(c00.b0(), c10.b0(), c01.b0(), c11.b0(), a, b);
        if (physicalElevationM <= b0) {
            // Choose basement by largest corner weight (ties broken by lexicographical corner order 00, 01, 10, 11)
            BedrockType best = c00.basementType();
            double bestW = w00;
            if (w01 > bestW) { bestW = w01; best = c01.basementType(); }
            if (w10 > bestW) { bestW = w10; best = c10.basementType(); }
            if (w11 > bestW) { best = c11.basementType(); }
            return best;
        }

        double prevContact = b0;
        for (int j = 1; j <= EPISODE_COUNT; j++) {
            double curContact = EbCoords.bilinear(
                c00.contact(j), c10.contact(j), c01.contact(j), c11.contact(j), a, b
            );
            if (curContact > prevContact && physicalElevationM <= curContact) {
                // Pick corner maximizing weight * thickness_j (lex tie-break: 00=(ix,iz), 01=(ix,iz+1), 10=(ix+1,iz), 11=(ix+1,iz+1))
                StratigraphicColumn[] corners = { c00, c01, c10, c11 };
                double[] weights = { w00, w01, w10, w11 };
                BedrockType chosen = null;
                double bestScore = -1.0;
                for (int cIdx = 0; cIdx < 4; cIdx++) {
                    double thick = corners[cIdx].contact(j) - corners[cIdx].contact(j - 1);
                    if (thick <= 0.0) continue;
                    double score = weights[cIdx] * thick;
                    if (chosen == null || score > bestScore) {
                        bestScore = score;
                        chosen = corners[cIdx].episodeType(j);
                    }
                }
                if (chosen != null) return chosen;
            }
            prevContact = curContact;
        }
        return c00.basementType();
    }
}
