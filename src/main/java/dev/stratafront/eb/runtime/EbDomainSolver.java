package dev.stratafront.eb.runtime;

import dev.stratafront.eb.core.EbCanonicalRecord;
import dev.stratafront.eb.core.EbCoords;
import dev.stratafront.eb.core.EbCoords.MacroOwner;
import dev.stratafront.eb.core.EbProfile;
import dev.stratafront.eb.science.EbClimate;
import dev.stratafront.eb.science.EbEcology;
import dev.stratafront.eb.science.EbGeology;
import dev.stratafront.eb.science.EbGeology.BedrockType;
import dev.stratafront.eb.science.EbGeology.StratigraphicColumn;
import dev.stratafront.eb.science.EbGeomorphology;
import dev.stratafront.eb.science.EbGlaciology;
import dev.stratafront.eb.science.EbHydrology;
import dev.stratafront.eb.science.EbHydrology.BoundaryExit;
import dev.stratafront.eb.science.EbHydrology.ComponentHydrologyResult;
import dev.stratafront.eb.science.EbHydrology.ExitKind;
import dev.stratafront.eb.science.EbHydrology.PortImport;
import dev.stratafront.eb.science.EbHydrology.TopologyGraph;
import dev.stratafront.eb.science.EbOceanography;
import dev.stratafront.eb.science.EbSoilsAndKarst;
import dev.stratafront.eb.science.EbSoilsAndKarst.SoilKarstCellState;
import dev.stratafront.eb.science.EbTectonics;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Executes the complete EB-S1 acyclic physical DAG (Contracts §4 & Architecture §4.1)
 * for a single Voronoi macro-owner S(kx, kz), producing a compact immutable {@link OwnerSnapshot}.
 */
public final class EbDomainSolver {
    public static final byte WATER_NONE = 0;
    public static final byte WATER_OCEAN = 1;
    public static final byte WATER_LAKE = 2;
    public static final byte WATER_RIVER = 3;

    /** Compact immutable snapshot of one Voronoi macro-owner S(kx, kz) + 2-cell frozen border halo for C0 bilinear interpolation. */
    public static final class OwnerSnapshot {
        public final long worldSeed64;
        public final String rulesDigestHex;
        public final MacroOwner owner;

        // Stored grid rectangle [minHx .. minHx+nx-1] x [minHz .. minHz+nz-1] covering all owned cells + 2-cell border
        public final long minHx;
        public final long minHz;
        public final int nx;
        public final int nz;

        public final boolean[] ownedByThis;
        public final boolean[] oceanFine;
        public final boolean[] oceanCap;
        public final boolean[] glacierMask;
        public final boolean[] diagnosticOnlyWater;

        public final double[] h0;
        public final double[] hs;
        public final double[] hDisplay;
        public final double[] regolithDepthM;
        public final double[] iceHeightM;

        // Compact geology per cell
        public final byte[] exposedBedrockId;
        public final byte[] basementBedrockId;
        public final double[] b0ContactM;
        public final double[] zRoofM;
        public final float[][] layerContactsOffsetF; // [8][nx*nz] offset above b0 (compact float storage for sub-voxel contacts)
        public final byte[][] layerTypesId;          // [8][nx*nz]
        public final float[] exposedCarbonateM;
        public final float[] fractureIndex;

        // Compact climate, soils, karst, ecology summaries per cell
        public final float[] tMeanC;
        public final float[] tColdestC;
        public final float[] tWarmestC;
        public final float[] annualPrecipMm;
        public final float[] annualEt0Mm;
        public final float[] awcMm;
        public final float[] rootDepthZM;
        public final float[] socGPerKg; // NaN if N/A
        public final float[] karstPotentialJ;
        public final float[] moistureIndexM;
        public final float[][] dryCoverF; // [5][nx*nz] F1..F5
        public final float[] dryFreeF;
        public final boolean[] ecologyApplicable;
        public final boolean[] ecologyAssessable;

        // Hydrology per cell
        public final int[] componentIdx; // -1 if ocean or foreign
        public final long[] domainMinLexX;
        public final long[] domainMinLexZ;
        public final byte[] waterClass;
        public final float[] wetFraction;
        public final double[] lakeStageM; // NaN if not lake
        public final long[] lakeIdMinX;
        public final long[] lakeIdMinZ;

        // Outgoing river edge from cell (if qMean > 0)
        public final byte[] edgeExitKind; // ExitKind ordinal
        public final long[] edgeDstHx;
        public final long[] edgeDstHz;
        public final double[] edgeWaterZUp;
        public final double[] edgeWaterZDown;
        public final float[] edgeQMeanM3s;
        public final float[] edgeWMeanM;
        public final float[] edgeYMeanM;
        public final float[] edgeBottomBM;
        public final float[] edgeSideSlopeM;
        public final float[] drainageAreaKm2;

        // Domain-level audit summary across all owned dry components
        public final int ownedCellCount;
        public final int ownedLandComponentCount;
        public final int fluvialAcceptedCount;
        public final int fluvialRejectedCount;
        public final double totalLandRunoffM3Yr;
        public final double totalMarineExportM3Yr;
        public final double totalVirtualExportM3Yr;
        public final double maxAbsWaterResidualM3Yr;
        public final double maxAbsSedimentResidualM3;
        public final long estimatedBytes;

        OwnerSnapshot(
                long worldSeed64,
                String rulesDigestHex,
                MacroOwner owner,
                long minHx,
                long minHz,
                int nx,
                int nz,
                boolean[] ownedByThis,
                boolean[] oceanFine,
                boolean[] oceanCap,
                boolean[] glacierMask,
                boolean[] diagnosticOnlyWater,
                double[] h0,
                double[] hs,
                double[] hDisplay,
                double[] regolithDepthM,
                double[] iceHeightM,
                byte[] exposedBedrockId,
                byte[] basementBedrockId,
                double[] b0ContactM,
                double[] zRoofM,
                float[][] layerContactsOffsetF,
                byte[][] layerTypesId,
                float[] exposedCarbonateM,
                float[] fractureIndex,
                float[] tMeanC,
                float[] tColdestC,
                float[] tWarmestC,
                float[] annualPrecipMm,
                float[] annualEt0Mm,
                float[] awcMm,
                float[] rootDepthZM,
                float[] socGPerKg,
                float[] karstPotentialJ,
                float[] moistureIndexM,
                float[][] dryCoverF,
                float[] dryFreeF,
                boolean[] ecologyApplicable,
                boolean[] ecologyAssessable,
                int[] componentIdx,
                long[] domainMinLexX,
                long[] domainMinLexZ,
                byte[] waterClass,
                float[] wetFraction,
                double[] lakeStageM,
                long[] lakeIdMinX,
                long[] lakeIdMinZ,
                byte[] edgeExitKind,
                long[] edgeDstHx,
                long[] edgeDstHz,
                double[] edgeWaterZUp,
                double[] edgeWaterZDown,
                float[] edgeQMeanM3s,
                float[] edgeWMeanM,
                float[] edgeYMeanM,
                float[] edgeBottomBM,
                float[] edgeSideSlopeM,
                float[] drainageAreaKm2,
                int ownedCellCount,
                int ownedLandComponentCount,
                int fluvialAcceptedCount,
                int fluvialRejectedCount,
                double totalLandRunoffM3Yr,
                double totalMarineExportM3Yr,
                double totalVirtualExportM3Yr,
                double maxAbsWaterResidualM3Yr,
                double maxAbsSedimentResidualM3
        ) {
            this.worldSeed64 = worldSeed64;
            this.rulesDigestHex = rulesDigestHex;
            this.owner = owner;
            this.minHx = minHx;
            this.minHz = minHz;
            this.nx = nx;
            this.nz = nz;
            this.ownedByThis = ownedByThis;
            this.oceanFine = oceanFine;
            this.oceanCap = oceanCap;
            this.glacierMask = glacierMask;
            this.diagnosticOnlyWater = diagnosticOnlyWater;
            this.h0 = h0;
            this.hs = hs;
            this.hDisplay = hDisplay;
            this.regolithDepthM = regolithDepthM;
            this.iceHeightM = iceHeightM;
            this.exposedBedrockId = exposedBedrockId;
            this.basementBedrockId = basementBedrockId;
            this.b0ContactM = b0ContactM;
            this.zRoofM = zRoofM;
            this.layerContactsOffsetF = layerContactsOffsetF;
            this.layerTypesId = layerTypesId;
            this.exposedCarbonateM = exposedCarbonateM;
            this.fractureIndex = fractureIndex;
            this.tMeanC = tMeanC;
            this.tColdestC = tColdestC;
            this.tWarmestC = tWarmestC;
            this.annualPrecipMm = annualPrecipMm;
            this.annualEt0Mm = annualEt0Mm;
            this.awcMm = awcMm;
            this.rootDepthZM = rootDepthZM;
            this.socGPerKg = socGPerKg;
            this.karstPotentialJ = karstPotentialJ;
            this.moistureIndexM = moistureIndexM;
            this.dryCoverF = dryCoverF;
            this.dryFreeF = dryFreeF;
            this.ecologyApplicable = ecologyApplicable;
            this.ecologyAssessable = ecologyAssessable;
            this.componentIdx = componentIdx;
            this.domainMinLexX = domainMinLexX;
            this.domainMinLexZ = domainMinLexZ;
            this.waterClass = waterClass;
            this.wetFraction = wetFraction;
            this.lakeStageM = lakeStageM;
            this.lakeIdMinX = lakeIdMinX;
            this.lakeIdMinZ = lakeIdMinZ;
            this.edgeExitKind = edgeExitKind;
            this.edgeDstHx = edgeDstHx;
            this.edgeDstHz = edgeDstHz;
            this.edgeWaterZUp = edgeWaterZUp;
            this.edgeWaterZDown = edgeWaterZDown;
            this.edgeQMeanM3s = edgeQMeanM3s;
            this.edgeWMeanM = edgeWMeanM;
            this.edgeYMeanM = edgeYMeanM;
            this.edgeBottomBM = edgeBottomBM;
            this.edgeSideSlopeM = edgeSideSlopeM;
            this.drainageAreaKm2 = drainageAreaKm2;
            this.ownedCellCount = ownedCellCount;
            this.ownedLandComponentCount = ownedLandComponentCount;
            this.fluvialAcceptedCount = fluvialAcceptedCount;
            this.fluvialRejectedCount = fluvialRejectedCount;
            this.totalLandRunoffM3Yr = totalLandRunoffM3Yr;
            this.totalMarineExportM3Yr = totalMarineExportM3Yr;
            this.totalVirtualExportM3Yr = totalVirtualExportM3Yr;
            this.maxAbsWaterResidualM3Yr = maxAbsWaterResidualM3Yr;
            this.maxAbsSedimentResidualM3 = maxAbsSedimentResidualM3;
            // Conservative per-cell footprint (~268 bytes/cell + object headers)
            this.estimatedBytes = 4096L + (long) nx * nz * 280L;
        }

        public int indexOf(long hx, long hz) {
            if (hx < minHx || hx >= minHx + nx || hz < minHz || hz >= minHz + nz) {
                return -1;
            }
            return (int) ((hz - minHz) * nx + (hx - minHx));
        }

        /** Reconstructs bedrock class at physical elevation yMeters in cell idx. */
        public BedrockType rockBelowAtCell(int idx, double yMeters) {
            double b0 = b0ContactM[idx];
            if (yMeters <= b0) {
                return BedrockType.byId(basementBedrockId[idx]);
            }
            for (int j = 0; j < 8; j++) {
                double top = j == 7 ? zRoofM[idx] : (b0 + layerContactsOffsetF[j][idx]);
                double prev = j == 0 ? b0 : (b0 + layerContactsOffsetF[j - 1][idx]);
                if (top > prev && yMeters <= top) {
                    return BedrockType.byId(layerTypesId[j][idx]);
                }
            }
            return BedrockType.byId(exposedBedrockId[idx]);
        }

        /** Canonical EBS1 binary record of all owned cells for byte-identity verification (Validation §7.1). */
        public EbCanonicalRecord toOwnedCanonicalRecord() {
            double[] ownedH0 = new double[ownedCellCount];
            double[] ownedHs = new double[ownedCellCount];
            double[] ownedHDisp = new double[ownedCellCount];
            double[] ownedQMean = new double[ownedCellCount];
            double[] ownedIceH = new double[ownedCellCount];
            double[] ownedAwc = new double[ownedCellCount];
            double[] ownedFTree = new double[ownedCellCount];
            long[] ownedCoords = new long[ownedCellCount * 2];

            int cursor = 0;
            for (int z = 0; z < nz; z++) {
                int row = z * nx;
                for (int x = 0; x < nx; x++) {
                    int idx = row + x;
                    if (!ownedByThis[idx]) continue;
                    ownedCoords[2 * cursor] = minHx + x;
                    ownedCoords[2 * cursor + 1] = minHz + z;
                    ownedH0[cursor] = h0[idx];
                    ownedHs[cursor] = hs[idx];
                    ownedHDisp[cursor] = hDisplay[idx];
                    ownedQMean[cursor] = edgeQMeanM3s[idx];
                    ownedIceH[cursor] = iceHeightM[idx];
                    ownedAwc[cursor] = awcMm[idx];
                    ownedFTree[cursor] = dryCoverF[0][idx] + dryCoverF[1][idx] + dryCoverF[2][idx];
                    cursor++;
                }
            }

            return EbCanonicalRecord.builder()
                .putInt64("seed", worldSeed64)
                .putString("rules_digest", rulesDigestHex)
                .putInt64("owner_kx", owner.kx())
                .putInt64("owner_kz", owner.kz())
                .putInt64("owned_count", ownedCellCount)
                .putInt64Array("owned_coords", ownedCoords)
                .putFloat64Array("h0", ownedH0)
                .putFloat64Array("hs", ownedHs)
                .putFloat64Array("h_display", ownedHDisp)
                .putFloat64Array("q_mean", ownedQMean)
                .putFloat64Array("ice_h", ownedIceH)
                .putFloat64Array("awc_mm", ownedAwc)
                .putFloat64Array("f_tree", ownedFTree)
                .build();
        }
    }

    private final EbTectonics tectonics;

    public EbDomainSolver(EbTectonics tectonics) {
        this.tectonics = tectonics;
    }

    /** Solves macro-owner S(kx, kz) from scratch without reading any mutable chunk state. */
    public OwnerSnapshot resolveOwner(long worldSeed64, EbProfile profile, long kx, long kz) {
        if (profile.hydrologyMode() != EbProfile.HydrologyMode.B0) {
            throw new IllegalArgumentException(
                "EB-S1 live single-owner runtime requires hydrologyMode=B0 (<=2 scratch envelopes, <=384 MiB cache); "
                    + "P2 (7-hop multi-domain DAG) exceeds the B0 live runtime budget per ARCHITECTURE.md §3.3 & "
                    + "hydrology/ALGORITHM.md §6.4 — use EbP2Solver for bounded multi-domain ensembles"
            );
        }
        MacroOwner targetOwner = EbCoords.macroAnchor(worldSeed64, kx, kz);

        // 1. Scan theoretical bound S ± 113 (227x227) to find exact owned cells C and tight bounding box
        long scanMinX = targetOwner.sx() - EbCoords.OWNER_MAX_HALF_SPAN;
        long scanMaxX = targetOwner.sx() + EbCoords.OWNER_MAX_HALF_SPAN;
        long scanMinZ = targetOwner.sz() - EbCoords.OWNER_MAX_HALF_SPAN;
        long scanMaxZ = targetOwner.sz() + EbCoords.OWNER_MAX_HALF_SPAN;

        long cMinX = Long.MAX_VALUE;
        long cMaxX = Long.MIN_VALUE;
        long cMinZ = Long.MAX_VALUE;
        long cMaxZ = Long.MIN_VALUE;
        int ownedCount = 0;

        for (long hz = scanMinZ; hz <= scanMaxZ; hz++) {
            long dz = hz - targetOwner.sz();
            long dz2 = dz * dz;
            if (dz2 > EbCoords.OWNER_MAX_DIST2) continue;
            for (long hx = scanMinX; hx <= scanMaxX; hx++) {
                long dx = hx - targetOwner.sx();
                if (dx * dx + dz2 > EbCoords.OWNER_MAX_DIST2) continue;
                MacroOwner actual = EbCoords.ownerOfHydroCell(worldSeed64, hx, hz);
                if (actual.kx() == kx && actual.kz() == kz) {
                    ownedCount++;
                    if (hx < cMinX) cMinX = hx;
                    if (hx > cMaxX) cMaxX = hx;
                    if (hz < cMinZ) cMinZ = hz;
                    if (hz > cMaxZ) cMaxZ = hz;
                }
            }
        }

        if (ownedCount == 0) {
            throw new IllegalStateException("Voronoi macro-owner (" + kx + "," + kz + ") owns zero cells");
        }

        // Work box includes 2-cell border around C so L_inf <= 2 protection belt, external Hs saddles,
        // and cross-domain bilinear interpolation need zero neighbor hydro-solutions (Contracts §4.5, §5).
        int workPad = 2;
        long wMinX = cMinX - workPad;
        long wMaxX = cMaxX + workPad;
        long wMinZ = cMinZ - workPad;
        long wMaxZ = cMaxZ + workPad;
        int wNx = (int) (wMaxX - wMinX + 1);
        int wNz = (int) (wMaxZ - wMinZ + 1);

        // Halo chain backward from workRect:
        // Glaciology needs +4 around workRect => glacRect
        int iceHalo = profile.iceSiaSteps(); // 4
        long gMinX = wMinX - iceHalo;
        long gMinZ = wMinZ - iceHalo;
        int gNx = wNx + 2 * iceHalo;
        int gNz = wNz + 2 * iceHalo;

        // Slope M1 needs +8 around glacRect => slopeInRect
        int slopeHalo = EbGeomorphology.TOTAL_HALO_CELLS; // 8
        long sMinX = gMinX - slopeHalo;
        long sMinZ = gMinZ - slopeHalo;
        int sNx = gNx + 2 * slopeHalo;
        int sNz = gNz + 2 * slopeHalo;

        // OceanFine needs +16 around glacRect => oceanInRect (note 16 >= 8, so oceanInRect covers slopeInRect!)
        int oceanHalo = EbOceanography.FINE_MAX_STEPS_K; // 16
        long oMinX = gMinX - oceanHalo;
        long oMinZ = gMinZ - oceanHalo;
        int oNx = gNx + 2 * oceanHalo;
        int oNz = gNz + 2 * oceanHalo;

        // 2. Evaluate Tectonics prior H0 across oceanInRect
        double[] h0OnOceanIn = new double[oNx * oNz];
        EbTectonics.PriorSample[] priorOnSlopeIn = new EbTectonics.PriorSample[sNx * sNz];
        int slopeOffX = (int) (sMinX - oMinX);
        int slopeOffZ = (int) (sMinZ - oMinZ);

        for (int oz = 0; oz < oNz; oz++) {
            long hz = oMinZ + oz;
            int oRow = oz * oNx;
            boolean inSlopeZ = oz >= slopeOffZ && oz < slopeOffZ + sNz;
            int sz = oz - slopeOffZ;
            for (int ox = 0; ox < oNx; ox++) {
                long hx = oMinX + ox;
                EbTectonics.MeterPoint pt = EbTectonics.MeterPoint.fromHydroCell(hx, hz);
                EbTectonics.PriorSample prior = tectonics.prior(worldSeed64, profile, pt);
                h0OnOceanIn[oRow + ox] = prior.h0();
                if (inSlopeZ && ox >= slopeOffX && ox < slopeOffX + sNx) {
                    int sx = ox - slopeOffX;
                    priorOnSlopeIn[sz * sNx + sx] = prior;
                }
            }
        }

        // 3. OceanFine mask on glacRect (check bit-exact pure-ocean fast-path before building land halos!)
        EbOceanography.OceanMaskWindow oceanOnGlac = EbOceanography.computeBoundedMask(
            h0OnOceanIn, gNx, gNz, EbOceanography.FINE_DEEP_THRESHOLD_M, oceanHalo
        );
        boolean allOceanGlac = true;
        for (int i = 0; i < gNx * gNz; i++) {
            if (!oceanOnGlac.isOcean()[i]) {
                allOceanGlac = false;
                break;
            }
        }
        if (allOceanGlac) {
            return buildPureOceanSnapshot(
                worldSeed64, profile, targetOwner,
                wMinX, wMinZ, wNx, wNz,
                sMinX, sMinZ, sNx, priorOnSlopeIn, ownedCount
            );
        }

        // Build full stratigraphic columns across slopeInRect for M1 hillslope weathering & transport
        StratigraphicColumn[] stratOnSlopeIn = new StratigraphicColumn[sNx * sNz];
        for (int sz = 0; sz < sNz; sz++) {
            long hz = sMinZ + sz;
            int row = sz * sNx;
            for (int sx = 0; sx < sNx; sx++) {
                long hx = sMinX + sx;
                int idx = row + sx;
                EbTectonics.MeterPoint pt = EbTectonics.MeterPoint.fromHydroCell(hx, hz);
                stratOnSlopeIn[idx] = EbGeology.buildColumn(worldSeed64, profile, pt, priorOnSlopeIn[idx]);
            }
        }

        EbGeomorphology.SlopeWindowResult slopesOnGlac = EbGeomorphology.solveWindow(
            profile, stratOnSlopeIn, gMinX, gMinZ, gNx, gNz
        );

        // 4. Coarse Climate C1 covering glacRect bilinear corners, downscaled to glacRect, then Glaciology on workRect
        long minCoarseX = EbCoords.fineOnCoarse(gMinX).index();
        long maxCoarseX = EbCoords.fineOnCoarse(gMinX + gNx - 1).index() + 1L;
        long minCoarseZ = EbCoords.fineOnCoarse(gMinZ).index();
        long maxCoarseZ = EbCoords.fineOnCoarse(gMinZ + gNz - 1).index() + 1L;
        int cNx = (int) (maxCoarseX - minCoarseX + 1);
        int cNz = (int) (maxCoarseZ - minCoarseZ + 1);

        EbClimate.CoarseClimateWindow coarseClimate = EbClimate.solveCoarseWindow(
            worldSeed64, profile, tectonics, minCoarseX, minCoarseZ, cNx, cNz
        );

        double[] hsOnGlac = new double[gNx * gNz];
        boolean[] oceanBoolOnGlac = new boolean[gNx * gNz];
        EbClimate.FineClimateColumn[] fineClimOnGlac = new EbClimate.FineClimateColumn[gNx * gNz];

        for (int gz = 0; gz < gNz; gz++) {
            long hz = gMinZ + gz;
            int gRow = gz * gNx;
            for (int gx = 0; gx < gNx; gx++) {
                long hx = gMinX + gx;
                int gIdx = gRow + gx;
                boolean isOcean = oceanOnGlac.oceanAt(gx, gz);
                double hsVal = slopesOnGlac.cells()[gIdx].hs();
                oceanBoolOnGlac[gIdx] = isOcean;
                hsOnGlac[gIdx] = hsVal;
                fineClimOnGlac[gIdx] = coarseClimate.downscaleToFine(worldSeed64, profile, hx, hz, hsVal, isOcean);
            }
        }

        EbGlaciology.GlacierWindowResult glacierOnWork = EbGlaciology.solveWindow(
            profile, hsOnGlac, oceanBoolOnGlac, fineClimOnGlac, wNx, wNz
        );

        // Extract workRect arrays
        int wTotal = wNx * wNz;
        boolean[] ownedMask = new boolean[wTotal];
        boolean[] wOcean = new boolean[wTotal];
        boolean[] wGlacier = new boolean[wTotal];
        double[] wH0 = new double[wTotal];
        double[] wHs = new double[wTotal];
        EbGeomorphology.SlopeCellState[] wSlope = new EbGeomorphology.SlopeCellState[wTotal];
        EbClimate.FineClimateColumn[] wClim = new EbClimate.FineClimateColumn[wTotal];
        EbGlaciology.GlacierCellState[] wGlacCells = glacierOnWork.cells();

        for (int wz = 0; wz < wNz; wz++) {
            long hz = wMinZ + wz;
            int gz = wz + iceHalo;
            int wRow = wz * wNx;
            int gRow = gz * gNx;
            for (int wx = 0; wx < wNx; wx++) {
                long hx = wMinX + wx;
                int gx = wx + iceHalo;
                int wIdx = wRow + wx;
                int gIdx = gRow + gx;
                MacroOwner cellOwner = EbCoords.ownerOfHydroCell(worldSeed64, hx, hz);
                ownedMask[wIdx] = (cellOwner.kx() == kx && cellOwner.kz() == kz);
                wOcean[wIdx] = oceanBoolOnGlac[gIdx];
                wGlacier[wIdx] = wGlacCells[wIdx].glacierMask();
                EbGeomorphology.SlopeCellState sc = slopesOnGlac.cells()[gIdx];
                wSlope[wIdx] = sc;
                wH0[wIdx] = sc.h0();
                wHs[wIdx] = sc.hs();
                wClim[wIdx] = fineClimOnGlac[gIdx];
            }
        }

        // 5. Partition {p in workRect : ownedByThis && !OceanFine} into 4-connected land components
        int[] compIdOnWork = new int[wTotal];
        Arrays.fill(compIdOnWork, -1);
        List<int[]> rawComps = new ArrayList<>();
        ArrayDeque<Integer> q = new ArrayDeque<>();
        final int[] dx4 = { -1, +1, 0, 0 };
        final int[] dz4 = { 0, 0, -1, +1 };

        for (int wz = 0; wz < wNz; wz++) {
            for (int wx = 0; wx < wNx; wx++) {
                int start = wz * wNx + wx;
                if (!ownedMask[start] || wOcean[start] || compIdOnWork[start] >= 0) continue;
                int cid = rawComps.size();
                List<Integer> members = new ArrayList<>();
                compIdOnWork[start] = cid;
                q.addLast(start);
                while (!q.isEmpty()) {
                    int cur = q.removeFirst();
                    members.add(cur);
                    int cx = cur % wNx;
                    int cz = cur / wNx;
                    for (int d = 0; d < 4; d++) {
                        int nxCell = cx + dx4[d];
                        int nzCell = cz + dz4[d];
                        if (nxCell < 0 || nxCell >= wNx || nzCell < 0 || nzCell >= wNz) continue;
                        int nFlat = nzCell * wNx + nxCell;
                        if (ownedMask[nFlat] && !wOcean[nFlat] && compIdOnWork[nFlat] < 0) {
                            compIdOnWork[nFlat] = cid;
                            q.addLast(nFlat);
                        }
                    }
                }
                // Sort members in canonical signed-lex (hx, hz) order -> members.get(0) is minLex(component)!
                members.sort((a, b) -> {
                    long ax = wMinX + (a % wNx);
                    long az = wMinZ + (a / wNx);
                    long bx = wMinX + (b % wNx);
                    long bz = wMinZ + (b / wNx);
                    return EbCoords.compareLex(ax, az, bx, bz);
                });
                int[] arr = new int[members.size()];
                for (int k = 0; k < members.size(); k++) arr[k] = members.get(k);
                rawComps.add(arr);
            }
        }

        // Order components canonically by their minLex(component)
        rawComps.sort((a, b) -> {
            long ax = wMinX + (a[0] % wNx);
            long az = wMinZ + (a[0] / wNx);
            long bx = wMinX + (b[0] % wNx);
            long bz = wMinZ + (b[0] / wNx);
            return EbCoords.compareLex(ax, az, bx, bz);
        });
        Arrays.fill(compIdOnWork, -1);
        for (int cid = 0; cid < rawComps.size(); cid++) {
            for (int wIdx : rawComps.get(cid)) {
                compIdOnWork[wIdx] = cid;
            }
        }

        // 6. Build preliminary topology graphs F[0], rank[0], D[0] on H[0]=Hs for all components
        int compCount = rawComps.size();
        TopologyGraph[] graphs0 = new TopologyGraph[compCount];
        int[][][] compNeighbors = new int[compCount][][];
        double[][][] compExtDryMaxH = new double[compCount][][];
        boolean[][] compHasMarine = new boolean[compCount][];
        @SuppressWarnings("unchecked")
        List<BoundaryExit>[] compExits = new List[compCount];

        double[] wSpillF0 = new double[wTotal];
        int[] wRank0 = new int[wTotal];
        boolean[] wDepD0 = new boolean[wTotal];

        for (int cid = 0; cid < compCount; cid++) {
            int[] members = rawComps.get(cid);
            int mLen = members.length;
            Map<Integer, Integer> workToLocal = new HashMap<>(mLen * 2);
            long[] gx = new long[mLen];
            long[] gz = new long[mLen];
            double[] hElev = new double[mLen];
            for (int k = 0; k < mLen; k++) {
                int wIdx = members[k];
                workToLocal.put(wIdx, k);
                gx[k] = wMinX + (wIdx % wNx);
                gz[k] = wMinZ + (wIdx / wNx);
                hElev[k] = wHs[wIdx];
            }

            int[][] d4 = new int[mLen][4];
            double[][] extMaxH = new double[mLen][4];
            boolean[] hasMarine = new boolean[mLen];
            List<BoundaryExit> marineExits = new ArrayList<>();

            BoundaryExit bestVirtual = null;

            for (int k = 0; k < mLen; k++) {
                int wIdx = members[k];
                int wx = wIdx % wNx;
                int wz = wIdx / wNx;
                for (int d = 0; d < 4; d++) {
                    int nwx = wx + dx4[d];
                    int nwz = wz + dz4[d];
                    int nwIdx = nwz * wNx + nwx;
                    long outHx = wMinX + nwx;
                    long outHz = wMinZ + nwz;
                    if (compIdOnWork[nwIdx] == cid) {
                        d4[k][d] = workToLocal.get(nwIdx);
                        extMaxH[k][d] = Double.NaN;
                    } else {
                        d4[k][d] = -1;
                        if (wOcean[nwIdx]) {
                            hasMarine[k] = true;
                            extMaxH[k][d] = Double.NaN;
                            marineExits.add(new BoundaryExit(k, gx[k], gz[k], outHx, outHz, 0.0, ExitKind.MARINE));
                        } else {
                            double saddle = StrictMath.max(hElev[k], wHs[nwIdx]);
                            extMaxH[k][d] = saddle;
                            if (bestVirtual == null || compareVirtualExit(saddle, gx[k], gz[k], outHx, outHz, bestVirtual) < 0) {
                                bestVirtual = new BoundaryExit(k, gx[k], gz[k], outHx, outHz, saddle, ExitKind.VIRTUAL);
                            }
                        }
                    }
                }
            }

            List<BoundaryExit> chosenExits;
            if (!marineExits.isEmpty()) {
                chosenExits = marineExits;
            } else if (bestVirtual != null) {
                chosenExits = List.of(bestVirtual);
            } else {
                throw new IllegalStateException("Component " + cid + " in owner (" + kx + "," + kz + ") has no boundary exit");
            }

            TopologyGraph g0 = EbHydrology.buildTopologyGraph(gx, gz, hElev, d4, extMaxH, hasMarine, chosenExits);
            graphs0[cid] = g0;
            compNeighbors[cid] = d4;
            compExtDryMaxH[cid] = extMaxH;
            compHasMarine[cid] = hasMarine;
            compExits[cid] = chosenExits;

            for (int k = 0; k < mLen; k++) {
                int wIdx = members[k];
                wSpillF0[wIdx] = g0.spillF[k];
                wRank0[wIdx] = g0.cellRank[k];
                wDepD0[wIdx] = g0.depressionD[k];
            }
        }

        // 7. Solve Soils S1 + Karst K1 across workRect (isolated by compIdOnWork)
        SoilKarstCellState[] wSoilKarst = EbSoilsAndKarst.solveGrid(
            profile, wMinX, wMinZ, wNx, wNz,
            wOcean, wGlacier, compIdOnWork, wHs, wSpillF0, wRank0, wDepD0,
            wSlope, wClim, wGlacCells
        );

        // Precompute L_inf <= 2 distance from foreign owner or OceanFine on workRect (Contracts §4.5)
        boolean[] nearForeignOrSeaLInf2 = new boolean[wTotal];
        for (int wz = 0; wz < wNz; wz++) {
            for (int wx = 0; wx < wNx; wx++) {
                int wIdx = wz * wNx + wx;
                if (!ownedMask[wIdx] || wOcean[wIdx]) {
                    nearForeignOrSeaLInf2[wIdx] = true;
                    continue;
                }
                boolean near = false;
                outer:
                for (int dz = -2; dz <= 2; dz++) {
                    int nzCell = wz + dz;
                    if (nzCell < 0 || nzCell >= wNz) { near = true; break; }
                    for (int dx = -2; dx <= 2; dx++) {
                        int nxCell = wx + dx;
                        if (nxCell < 0 || nxCell >= wNx) { near = true; break outer; }
                        int nIdx = nzCell * wNx + nxCell;
                        if (!ownedMask[nIdx] || wOcean[nIdx]) {
                            near = true;
                            break outer;
                        }
                    }
                }
                nearForeignOrSeaLInf2[wIdx] = near;
            }
        }

        // 8. Solve Hydrology + Fluvial Epoch per component
        ComponentHydrologyResult[] compResults = new ComponentHydrologyResult[compCount];
        double[] wHDisplay = wHs.clone();
        double[] wRegFinal = new double[wTotal];
        for (int i = 0; i < wTotal; i++) {
            wRegFinal[i] = wSlope[i].regolithDepthM();
        }

        int fluvAccepted = 0;
        int fluvRejected = 0;
        double sumRunoff = 0.0;
        double sumSea = 0.0;
        double sumVirt = 0.0;
        double maxWatRes = 0.0;
        double maxSedRes = 0.0;

        for (int cid = 0; cid < compCount; cid++) {
            int[] members = rawComps.get(cid);
            int mLen = members.length;
            TopologyGraph g0 = graphs0[cid];
            int[][] d4 = compNeighbors[cid];

            boolean[] glac = new boolean[mLen];
            boolean[] prot = new boolean[mLen];
            double[] rRun = new double[mLen];
            double[] pWat = new double[mLen];
            double[] eEvap = new double[mLen];
            double[] vRet = new double[mLen];
            double[] regH = new double[mLen];
            double[] d50 = new double[mLen];
            BedrockType[] rocks = new BedrockType[mLen];
            double[] tbDist = new double[mLen];

            for (int k = 0; k < mLen; k++) {
                int wIdx = members[k];
                glac[k] = wGlacier[wIdx];
                SoilKarstCellState sk = wSoilKarst[wIdx];
                rRun[k] = sk.annualRLocalM();
                vRet[k] = sk.annualVReturnM3();

                double lSumMm = 0.0;
                double et0SumMm = 0.0;
                double[] lw = wGlacCells[wIdx].lWaterYear4Mm();
                double[] et0 = wClim[wIdx].et0Mm();
                for (int m = 0; m < 12; m++) {
                    lSumMm += lw[m];
                    et0SumMm += et0[m];
                }
                pWat[k] = 1.0e-3 * lSumMm;
                eEvap[k] = 1.0e-3 * profile.lakeEvapFactor() * et0SumMm;

                EbGeomorphology.SlopeCellState sc = wSlope[wIdx];
                regH[k] = sc.regolithDepthM();
                d50[k] = sc.d50M();
                rocks[k] = sc.bedrockType();
                tbDist[k] = sc.distanceToLowerContactM();

                // Protected cells: L_inf <= 2 from foreign/sea, D[0], D4 neighbors of D[0], glaciers, exits
                boolean isProt = nearForeignOrSeaLInf2[wIdx] || glac[k] || g0.depressionD[k];
                if (!isProt) {
                    for (int d = 0; d < 4; d++) {
                        int nb = d4[k][d];
                        if (nb >= 0 && g0.depressionD[nb]) {
                            isProt = true;
                            break;
                        }
                    }
                }
                prot[k] = isProt;
            }
            for (BoundaryExit ex : compExits[cid]) {
                prot[ex.inLocalIdx()] = true;
            }

            ComponentHydrologyResult res = EbHydrology.solveComponent(
                profile, g0, d4, compExtDryMaxH[cid], compHasMarine[cid], compExits[cid],
                glac, prot, rRun, pWat, eEvap, vRet, regH, d50, rocks, tbDist, List.<PortImport>of()
            );
            compResults[cid] = res;

            if (res.fluvialAccepted) fluvAccepted++;
            else fluvRejected++;
            sumRunoff += res.totalLandRunoffInputM3Yr;
            sumSea += res.totalMarineWaterExportM3Yr;
            sumVirt += res.totalVirtualWaterExportM3Yr;
            maxWatRes = StrictMath.max(maxWatRes, StrictMath.abs(res.waterBalanceResidualM3Yr));
            maxSedRes = StrictMath.max(maxSedRes, StrictMath.abs(res.sedimentBalanceResidualM3));

            for (int k = 0; k < mLen; k++) {
                int wIdx = members[k];
                wHDisplay[wIdx] = res.hDisplay[k];
                wRegFinal[wIdx] = res.finalRegolithH[k];
            }
        }

        // 9. Pack compact OwnerSnapshot arrays over workRect
        boolean[] oceanCap = new boolean[wTotal];
        boolean[] diagOnly = new boolean[wTotal];
        double[] iceHM = new double[wTotal];
        byte[] expBedId = new byte[wTotal];
        byte[] baseBedId = new byte[wTotal];
        double[] b0Arr = new double[wTotal];
        double[] zRoofArr = new double[wTotal];
        float[][] layerOffF = new float[8][wTotal];
        byte[][] layerTypId = new byte[8][wTotal];
        float[] expCarbF = new float[wTotal];
        float[] fracIdxF = new float[wTotal];

        float[] tMeanF = new float[wTotal];
        float[] tColdF = new float[wTotal];
        float[] tWarmF = new float[wTotal];
        float[] pAnnF = new float[wTotal];
        float[] et0AnnF = new float[wTotal];
        float[] awcF = new float[wTotal];
        float[] rootZF = new float[wTotal];
        float[] socF = new float[wTotal];
        Arrays.fill(socF, Float.NaN);
        float[] karstJF = new float[wTotal];
        float[] moistMF = new float[wTotal];
        float[][] dryCovF = new float[5][wTotal];
        float[] dryFreeF = new float[wTotal];
        boolean[] ecoApp = new boolean[wTotal];
        boolean[] ecoAss = new boolean[wTotal];

        long[] domMinX = new long[wTotal];
        long[] domMinZ = new long[wTotal];
        byte[] watClass = new byte[wTotal];
        float[] wetFracF = new float[wTotal];
        double[] lakeStg = new double[wTotal];
        Arrays.fill(lakeStg, Double.NaN);
        long[] lakeMinX = new long[wTotal];
        long[] lakeMinZ = new long[wTotal];

        byte[] edgeKind = new byte[wTotal];
        long[] edgeDstX = new long[wTotal];
        long[] edgeDstZ = new long[wTotal];
        double[] edgeZUp = new double[wTotal];
        double[] edgeZDown = new double[wTotal];
        float[] edgeQM = new float[wTotal];
        float[] edgeWM = new float[wTotal];
        float[] edgeYM = new float[wTotal];
        float[] edgeBB = new float[wTotal];
        float[] edgeSM = new float[wTotal];
        float[] drainKm2 = new float[wTotal];

        for (int i = 0; i < wTotal; i++) {
            EbGeomorphology.SlopeCellState sc = wSlope[i];
            StratigraphicColumn st = sc.stratigraphy();
            iceHM[i] = wGlacCells[i].iceHeightM();
            expBedId[i] = (byte) sc.bedrockType().id();
            baseBedId[i] = (byte) st.basementType().id();
            b0Arr[i] = st.b0();
            zRoofArr[i] = st.zRoof();
            for (int j = 0; j < 8; j++) {
                layerOffF[j][i] = (float) (st.contact(j + 1) - st.b0());
                layerTypId[j][i] = (byte) st.episodeType(j + 1).id();
            }
            expCarbF[i] = (float) sc.exposedCarbonateM();
            fracIdxF[i] = (float) sc.fractureIndex();

            if (wOcean[i]) {
                watClass[i] = WATER_OCEAN;
                wetFracF[i] = 1.0f;
            } else {
                // Check OCEAN_CAP on border dry cells touching OceanFine with H < 0
                int wx = i % wNx;
                int wz = i / wNx;
                if (wHs[i] < 0.0) {
                    for (int d = 0; d < 4; d++) {
                        int nwx = wx + dx4[d];
                        int nwz = wz + dz4[d];
                        if (nwx >= 0 && nwx < wNx && nwz >= 0 && nwz < wNz && wOcean[nwz * wNx + nwx]) {
                            oceanCap[i] = true;
                            break;
                        }
                    }
                }

                EbClimate.FineClimateColumn clim = wClim[i];
                double tWeighted = 0.0;
                double tMin = Double.POSITIVE_INFINITY;
                double tMax = Double.NEGATIVE_INFINITY;
                double pSum = 0.0;
                double et0Sum = 0.0;
                for (int m = 0; m < 12; m++) {
                    double tm = clim.t2mC()[m];
                    tWeighted += EbCoords.MONTH_DAYS[m] * tm;
                    if (tm < tMin) tMin = tm;
                    if (tm > tMax) tMax = tm;
                    pSum += clim.precipMm()[m];
                    et0Sum += clim.et0Mm()[m];
                }
                tMeanF[i] = (float) (tWeighted / EbCoords.YEAR_DAYS);
                tColdF[i] = (float) tMin;
                tWarmF[i] = (float) tMax;
                pAnnF[i] = (float) pSum;
                et0AnnF[i] = (float) et0Sum;

                // Evaluate Ecology E1 even on 2-cell border (with wetFrac=0 fallback on foreign cells) so P-E1 bilinear visual shares never hit gaps
                SoilKarstCellState sk = wSoilKarst[i];
                awcF[i] = (float) sk.awcMm();
                rootZF[i] = (float) sk.rootDepthZM();
                karstJF[i] = (float) sk.karstPotentialJ();
            }
        }

        // Populate component hydrology & owned Ecology + SOC
        for (int cid = 0; cid < compCount; cid++) {
            int[] members = rawComps.get(cid);
            ComponentHydrologyResult res = compResults[cid];
            TopologyGraph g0 = res.graph0;
            long dMinX = g0.globalX[0];
            long dMinZ = g0.globalZ[0];

            for (int k = 0; k < members.length; k++) {
                int wIdx = members[k];
                domMinX[wIdx] = dMinX;
                domMinZ[wIdx] = dMinZ;
                oceanCap[wIdx] = oceanCap[wIdx] || g0.oceanCapCell[k];
                diagOnly[wIdx] = res.cellDiagnosticOnly[k];

                double wf = res.cellWetFraction[k];
                wetFracF[wIdx] = (float) wf;
                int uNode = g0.nodeOfCell[k];
                drainKm2[wIdx] = (float) (res.nodeATopoM2[uNode] * 1.0e-6);

                if (res.cellLakeNodeId[k] >= 0 && wf > 0.0) {
                    watClass[wIdx] = WATER_LAKE;
                    lakeStg[wIdx] = res.cellLakeStage[k];
                    int lNode = res.cellLakeNodeId[k];
                    lakeMinX[wIdx] = g0.nodeIdX[lNode];
                    lakeMinZ[wIdx] = g0.nodeIdZ[lNode];
                }

                ExitKind ek = res.cellExitKind[k];
                edgeKind[wIdx] = (byte) ek.ordinal();
                if (ek != ExitKind.NONE && res.cellEdgeQMeanM3s[k] > 0.0) {
                    if (watClass[wIdx] == WATER_NONE) {
                        watClass[wIdx] = WATER_RIVER;
                    }
                    edgeDstX[wIdx] = res.cellOutDstX[k];
                    edgeDstZ[wIdx] = res.cellOutDstZ[k];
                    edgeZUp[wIdx] = res.cellWaterSurfaceZ[k];
                    if (ek == ExitKind.MARINE) {
                        edgeZDown[wIdx] = 0.0;
                    } else if (ek == ExitKind.INTERNAL && res.cellReceiverLocalIdx[k] >= 0) {
                        edgeZDown[wIdx] = res.cellWaterSurfaceZ[res.cellReceiverLocalIdx[k]];
                    } else {
                        edgeZDown[wIdx] = StrictMath.min(res.cellWaterSurfaceZ[k], g0.nodeOutStage[uNode]);
                    }
                    edgeQM[wIdx] = (float) res.cellEdgeQMeanM3s[k];
                    edgeWM[wIdx] = (float) res.cellEdgeWMeanM[k];
                    edgeYM[wIdx] = (float) res.cellEdgeYMeanM[k];
                    edgeBB[wIdx] = (float) res.cellEdgeBottomBM[k];
                    edgeSM[wIdx] = (float) res.cellEdgeSideSlopeM[k];
                }
            }
        }

        // Evaluate E1 and S1.3 SOC across all non-ocean workRect cells (for foreign 2-cell border cells, run local S1 water balance if needed)
        for (int i = 0; i < wTotal; i++) {
            if (wOcean[i]) continue;
            double wf = wetFracF[i];
            double[] eta = wSoilKarst[i].etaMm();
            double rootZ = wSoilKarst[i].rootDepthZM();
            double gCoarse = wSoilKarst[i].coarseFragmentsG();

            if (!ownedMask[i] && !wGlacier[i]) {
                // Local S1 root-zone evaluation on border cell so visual P-E1 interpolation across owner boundary is seamless
                EbGeomorphology.SlopeCellState sc = wSlope[i];
                SoilKarstCellState localBorderSk = evaluateSingleCellBorderSoil(profile, sc, wClim[i], wGlacCells[i]);
                eta = localBorderSk.etaMm();
                rootZ = localBorderSk.rootDepthZM();
                gCoarse = localBorderSk.coarseFragmentsG();
                awcF[i] = (float) localBorderSk.awcMm();
                rootZF[i] = (float) rootZ;
            }

            EbEcology.EcologyCellState eco = EbEcology.evaluateCell(
                false, wGlacier[i], wf, wClim[i].t2mC(), wClim[i].et0Mm(), eta, rootZ
            );
            ecoApp[i] = eco.applicableLand();
            ecoAss[i] = eco.demandAssessable();
            moistMF[i] = (float) eco.moistureIndexM();
            for (int p = 0; p < 5; p++) {
                dryCovF[p][i] = (float) eco.dryCoverF()[p];
            }
            dryFreeF[i] = (float) eco.dryFreeF();

            double soc = EbSoilsAndKarst.computeDiagnosticSocGPerKg(
                profile, wRegFinal[i], gCoarse, wSlope[i].exposureAgeYr(),
                wClim[i].t2mC(), wf, wGlacier[i], eco.demandAssessable(),
                eco.moistureIndexM(), eco.fTreeDry(), eco.fShrubDry(), eco.fHerbDry()
            );
            socF[i] = Double.isNaN(soc) ? Float.NaN : (float) soc;
        }

        return new OwnerSnapshot(
            worldSeed64,
            profile.rulesDigestHex(),
            targetOwner,
            wMinX,
            wMinZ,
            wNx,
            wNz,
            ownedMask,
            wOcean,
            oceanCap,
            wGlacier,
            diagOnly,
            wH0,
            wHs,
            wHDisplay,
            wRegFinal,
            iceHM,
            expBedId,
            baseBedId,
            b0Arr,
            zRoofArr,
            layerOffF,
            layerTypId,
            expCarbF,
            fracIdxF,
            tMeanF,
            tColdF,
            tWarmF,
            pAnnF,
            et0AnnF,
            awcF,
            rootZF,
            socF,
            karstJF,
            moistMF,
            dryCovF,
            dryFreeF,
            ecoApp,
            ecoAss,
            compIdOnWork,
            domMinX,
            domMinZ,
            watClass,
            wetFracF,
            lakeStg,
            lakeMinX,
            lakeMinZ,
            edgeKind,
            edgeDstX,
            edgeDstZ,
            edgeZUp,
            edgeZDown,
            edgeQM,
            edgeWM,
            edgeYM,
            edgeBB,
            edgeSM,
            drainKm2,
            ownedCount,
            compCount,
            fluvAccepted,
            fluvRejected,
            sumRunoff,
            sumSea,
            sumVirt,
            maxWatRes,
            maxSedRes
        );
    }

    private static OwnerSnapshot buildPureOceanSnapshot(
            long worldSeed64,
            EbProfile profile,
            MacroOwner targetOwner,
            long wMinX,
            long wMinZ,
            int wNx,
            int wNz,
            long sMinX,
            long sMinZ,
            int sNx,
            EbTectonics.PriorSample[] priorOnSlopeIn,
            int ownedCount
    ) {
        int wTotal = wNx * wNz;
        boolean[] ownedMask = new boolean[wTotal];
        boolean[] wOcean = new boolean[wTotal];
        Arrays.fill(wOcean, true);
        boolean[] oceanCap = new boolean[wTotal];
        boolean[] wGlacier = new boolean[wTotal];
        boolean[] diagOnly = new boolean[wTotal];

        double[] wH0 = new double[wTotal];
        double[] wHs = new double[wTotal];
        double[] wHDisplay = new double[wTotal];
        double[] wRegFinal = new double[wTotal];
        double[] iceHM = new double[wTotal];

        byte[] expBedId = new byte[wTotal];
        byte[] baseBedId = new byte[wTotal];
        double[] b0Arr = new double[wTotal];
        double[] zRoofArr = new double[wTotal];
        float[][] layerOffF = new float[8][wTotal];
        byte[][] layerTypId = new byte[8][wTotal];
        float[] expCarbF = new float[wTotal];
        float[] fracIdxF = new float[wTotal];

        float[] socF = new float[wTotal];
        Arrays.fill(socF, Float.NaN);
        int[] compId = new int[wTotal];
        Arrays.fill(compId, -1);
        byte[] watClass = new byte[wTotal];
        Arrays.fill(watClass, WATER_OCEAN);
        float[] wetFracF = new float[wTotal];
        Arrays.fill(wetFracF, 1.0f);
        double[] lakeStg = new double[wTotal];
        Arrays.fill(lakeStg, Double.NaN);

        int sOffX = (int) (wMinX - sMinX);
        int sOffZ = (int) (wMinZ - sMinZ);

        for (int wz = 0; wz < wNz; wz++) {
            long hz = wMinZ + wz;
            int wRow = wz * wNx;
            int sRow = (wz + sOffZ) * sNx + sOffX;
            for (int wx = 0; wx < wNx; wx++) {
                long hx = wMinX + wx;
                int i = wRow + wx;
                MacroOwner cellOwner = EbCoords.ownerOfHydroCell(worldSeed64, hx, hz);
                ownedMask[i] = (cellOwner.kx() == targetOwner.kx() && cellOwner.kz() == targetOwner.kz());

                EbTectonics.PriorSample pr = priorOnSlopeIn[sRow + wx];
                EbTectonics.MeterPoint pt = EbTectonics.MeterPoint.fromHydroCell(hx, hz);
                StratigraphicColumn st = EbGeology.buildColumn(worldSeed64, profile, pt, pr);
                double h = pr.h0();
                wH0[i] = h;
                wHs[i] = h;
                wHDisplay[i] = h;

                BedrockType rock = st.rockBelow(st.initialZr());
                expBedId[i] = (byte) rock.id();
                baseBedId[i] = (byte) st.basementType().id();
                b0Arr[i] = st.b0();
                zRoofArr[i] = st.zRoof();
                for (int j = 0; j < 8; j++) {
                    layerOffF[j][i] = (float) (st.contact(j + 1) - st.b0());
                    layerTypId[j][i] = (byte) st.episodeType(j + 1).id();
                }
                expCarbF[i] = (float) st.exposedCarbonateThickness(st.initialZr());
                fracIdxF[i] = (float) st.fractureIndex();
            }
        }

        return new OwnerSnapshot(
            worldSeed64, profile.rulesDigestHex(), targetOwner,
            wMinX, wMinZ, wNx, wNz,
            ownedMask, wOcean, oceanCap, wGlacier, diagOnly,
            wH0, wHs, wHDisplay, wRegFinal, iceHM,
            expBedId, baseBedId, b0Arr, zRoofArr, layerOffF, layerTypId, expCarbF, fracIdxF,
            new float[wTotal], new float[wTotal], new float[wTotal], new float[wTotal], new float[wTotal],
            new float[wTotal], new float[wTotal], socF, new float[wTotal], new float[wTotal],
            new float[5][wTotal], new float[wTotal], new boolean[wTotal], new boolean[wTotal],
            compId, new long[wTotal], new long[wTotal], watClass, wetFracF, lakeStg,
            new long[wTotal], new long[wTotal],
            new byte[wTotal], new long[wTotal], new long[wTotal], new double[wTotal], new double[wTotal],
            new float[wTotal], new float[wTotal], new float[wTotal], new float[wTotal], new float[wTotal],
            new float[wTotal],
            ownedCount, 0, 0, 0, 0.0, 0.0, 0.0, 0.0, 0.0
        );
    }

    private static SoilKarstCellState evaluateSingleCellBorderSoil(
            EbProfile profile,
            EbGeomorphology.SlopeCellState sc,
            EbClimate.FineClimateColumn clim,
            EbGlaciology.GlacierCellState glac
    ) {
        boolean[] oc = { false };
        boolean[] gl = { false };
        int[] dom = { 0 };
        double[] h0 = { sc.hs() };
        double[] f0 = { sc.hs() };
        int[] r0 = { 0 };
        boolean[] d0 = { false };
        EbGeomorphology.SlopeCellState[] scArr = { sc };
        EbClimate.FineClimateColumn[] clArr = { clim };
        EbGlaciology.GlacierCellState[] glArr = { glac };
        return EbSoilsAndKarst.solveGrid(profile, 0, 0, 1, 1, oc, gl, dom, h0, f0, r0, d0, scArr, clArr, glArr)[0];
    }

    private static int compareVirtualExit(
            double saddle, long inX, long inZ, long outX, long outZ, BoundaryExit other
    ) {
        int cs = Double.compare(saddle, other.stageM());
        if (cs != 0) return cs;
        int cIn = EbCoords.compareLex(inX, inZ, other.inGlobalX(), other.inGlobalZ());
        if (cIn != 0) return cIn;
        return EbCoords.compareLex(outX, outZ, other.outGlobalX(), other.outGlobalZ());
    }
}
