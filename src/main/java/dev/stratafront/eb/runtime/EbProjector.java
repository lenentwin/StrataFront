package dev.stratafront.eb.runtime;

import dev.stratafront.eb.core.EbCoords;
import dev.stratafront.eb.core.EbProfile;
import dev.stratafront.eb.core.EbProfile.ProjectionMode;
import dev.stratafront.eb.runtime.EbDomainSolver.OwnerSnapshot;
import dev.stratafront.eb.science.EbEcology;
import dev.stratafront.eb.science.EbEcology.ChunkFloraPlan;
import dev.stratafront.eb.science.EbGeology.BedrockType;
import dev.stratafront.eb.science.EbHydrology.ExitKind;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;

/**
 * Pure-Java EB-S1 Voxel Projector (Architecture §6.1–6.5):
 * <ul>
 *   <li>Nonlinear vertical compression {@code b(h) = S + roundTiesEven(A * h / (16 * A + |h|))} and exact inverse;</li>
 *   <li>Bilinear {@code Hdisplay} terrain base (C0-continuous across domain seams via frozen {@code L_inf <= 2} belt);</li>
 *   <li>Both {@code STRICT_B0} (16 m/block first-acceptance scientific mode) and {@code CARTOGRAPHIC_B0}
 *       (>=1-block playable surface water adapter with explicit {@link ProjectionLoss} accounting);</li>
 *   <li>Stratigraphic layer & surface cover classification plus {@code P-E1} flora placement plan.</li>
 * </ul>
 */
public final class EbProjector {
    public static final int LOWER_HEADROOM_R_MINUS = 8;
    public static final int UPPER_HEADROOM_R_PLUS = 32;
    public static final double VERTICAL_METERS_PER_BLOCK_V = 16.0;

    // Surface material codes (pure Java, mapped to Minecraft BlockStates by the Fabric adapter)
    public static final byte SURF_GRASS = 0;
    public static final byte SURF_PODZOL = 1;
    public static final byte SURF_COARSE_DIRT = 2;
    public static final byte SURF_SAND = 3;
    public static final byte SURF_GRAVEL = 4;
    public static final byte SURF_EXPOSED_ROCK = 5;
    public static final byte SURF_GLACIER_ICE = 6;
    public static final byte SURF_SNOW = 7;
    public static final byte SURF_SEAFLOOR = 8;
    public static final byte SURF_RIVERBED = 9;
    public static final byte SURF_LAKEBED = 10;
    public static final byte SURF_CALCAREOUS_KARST = 11;

    public static final byte WATER_KIND_NONE = 0;
    public static final byte WATER_KIND_OCEAN = 1;
    public static final byte WATER_KIND_LAKE = 2;
    public static final byte WATER_KIND_RIVER = 3;

    /** Quantifies resolution losses and symbolic cartographic expansions for a projected 16x16 chunk. */
    public record ProjectionLoss(
            int subgridUnresolvedRiverColumns,
            int diagnosticSuppressedWaterColumns,
            int oceanCapSuppressedColumns,
            int symbolicWidenedRiverColumns,
            int symbolicDeepenedWaterColumns,
            double symbolicExcavatedVolumeM3,
            int rejectedTreesBounds
    ) {}

    /** Immutable 16x16 chunk plan produced cleanly before touching any Minecraft ChunkAccess. */
    public static final class ChunkProjectionPlan {
        public final int chunkX;
        public final int chunkZ;
        public final int yMin;
        public final int yMaxExclusive;
        public final int seaPlane;

        // Per-column [z * 16 + x] vertical intervals: solid is [yMin, solidTopYExclusive), water is [waterBottomY, waterTopYExclusive)
        public final int[] solidTopYExclusive;
        public final int[] regolithBottomY;
        public final int[] waterBottomY;
        public final int[] waterTopYExclusive;
        public final byte[] waterKind;
        public final byte[] surfaceMaterial;
        public final byte[] topBedrockClassId;

        // Sampled physical elevation & diagnostics at each column
        public final double[] physicalHDisplayM;
        public final OwnerSnapshot[] primaryOwners; // 4 corners/unique owners used
        public final ChunkFloraPlan floraPlan;
        public final ProjectionLoss loss;

        ChunkProjectionPlan(
                int chunkX,
                int chunkZ,
                int yMin,
                int yMaxExclusive,
                int seaPlane,
                int[] solidTopYExclusive,
                int[] regolithBottomY,
                int[] waterBottomY,
                int[] waterTopYExclusive,
                byte[] waterKind,
                byte[] surfaceMaterial,
                byte[] topBedrockClassId,
                double[] physicalHDisplayM,
                OwnerSnapshot[] primaryOwners,
                ChunkFloraPlan floraPlan,
                ProjectionLoss loss
        ) {
            this.chunkX = chunkX;
            this.chunkZ = chunkZ;
            this.yMin = yMin;
            this.yMaxExclusive = yMaxExclusive;
            this.seaPlane = seaPlane;
            this.solidTopYExclusive = solidTopYExclusive;
            this.regolithBottomY = regolithBottomY;
            this.waterBottomY = waterBottomY;
            this.waterTopYExclusive = waterTopYExclusive;
            this.waterKind = waterKind;
            this.surfaceMaterial = surfaceMaterial;
            this.topBedrockClassId = topBedrockClassId;
            this.physicalHDisplayM = physicalHDisplayM;
            this.primaryOwners = primaryOwners;
            this.floraPlan = floraPlan;
            this.loss = loss;
        }

        public int maxTouchedY() {
            int max = yMin;
            for (int i = 0; i < 256; i++) {
                max = StrictMath.max(max, solidTopYExclusive[i]);
                if (waterKind[i] != WATER_KIND_NONE) {
                    max = StrictMath.max(max, waterTopYExclusive[i]);
                }
            }
            for (EbEcology.AcceptedTree tree : floraPlan.treesIntersectingC()) {
                int bx = (int) (tree.bx() - (chunkX * 16L));
                int bz = (int) (tree.bz() - (chunkZ * 16L));
                int clampedX = EbCoords.clamp(bx, 0, 15) == bx ? bx : StrictMath.max(0, StrictMath.min(15, bx));
                int clampedZ = StrictMath.max(0, StrictMath.min(15, bz));
                max = StrictMath.max(max, solidTopYExclusive[clampedZ * 16 + clampedX] + tree.heightBlocks() + 2);
            }
            return StrictMath.min(yMaxExclusive - 1, max);
        }
    }

    private EbProjector() {}

    /**
     * Nonlinear vertical compression b(h) per Architecture §6.1:
     * d(h) = A * h / (16 * A + |h|), b(h) = S + roundTiesEven(d(h)).
     * Returns the first UNOCCUPIED block Y; solid terrain occupies [Ymin, b(h)).
     */
    public static int projectElevationToBlockY(double hMeters, int yMin, int yMaxExclusive, int seaPlane) {
        EbProfile.validateProjectionBounds(yMin, yMaxExclusive, seaPlane);
        double aPlus = yMaxExclusive - UPPER_HEADROOM_R_PLUS - seaPlane;
        double aMinus = seaPlane - yMin - LOWER_HEADROOM_R_MINUS;
        double a = hMeters >= 0.0 ? aPlus : aMinus;
        double d = (a * hMeters) / (VERTICAL_METERS_PER_BLOCK_V * a + StrictMath.abs(hMeters));
        // Math.rint implements exact IEEE-754 roundTiesEven
        int rounded = (int) StrictMath.rint(d);
        return seaPlane + rounded;
    }

    /**
     * Exact inverse vertical mapping h(d) = 16 * A * d / (A - |d|) at the center of block interval blockY
     * per Architecture §6.1 and Geology ALGORITHM §2.
     */
    public static double inverseBlockCenterMeters(int blockY, int yMin, int yMaxExclusive, int seaPlane) {
        double aPlus = yMaxExclusive - UPPER_HEADROOM_R_PLUS - seaPlane;
        double aMinus = seaPlane - yMin - LOWER_HEADROOM_R_MINUS;
        double d = (blockY + 0.5) - seaPlane;
        double a = d >= 0.0 ? aPlus : aMinus;
        double absD = StrictMath.abs(d);
        if (absD >= a - 1.0e-6) {
            absD = a - 1.0e-6;
            d = d >= 0.0 ? absD : -absD;
        }
        return (VERTICAL_METERS_PER_BLOCK_V * a * d) / (a - absD);
    }

    /** Builds the complete immutable 16x16 chunk projection plan from cached Voronoi macro-owners. */
    public static ChunkProjectionPlan projectChunk(
            EbOwnerCache cache,
            long worldSeed64,
            String dimensionId,
            EbProfile profile,
            int chunkX,
            int chunkZ,
            int yMin,
            int yMaxExclusive,
            int seaPlane
    ) {
        EbProfile.validateProjectionBounds(yMin, yMaxExclusive, seaPlane);
        long minBx = (long) chunkX * 16L;
        long minBz = (long) chunkZ * 16L;
        EbCoords.validateBlockCoords(minBx - 32L, minBz - 32L);
        EbCoords.validateBlockCoords(minBx + 48L, minBz + 48L);

        // Conservative 4-hydrocell expansion around chunk per Architecture §6.5
        long hMinX = EbCoords.blockToHydro(minBx) - 4L;
        long hMaxX = EbCoords.blockToHydro(minBx + 15L) + 4L;
        long hMinZ = EbCoords.blockToHydro(minBz) - 4L;
        long hMaxZ = EbCoords.blockToHydro(minBz + 15L) + 4L;
        int hW = (int) (hMaxX - hMinX + 1L);
        int hH = (int) (hMaxZ - hMinZ + 1L);

        Map<Long, OwnerSnapshot> ownersByMacro = new HashMap<>(8);
        OwnerSnapshot[] cellOwnerGrid = new OwnerSnapshot[hW * hH];
        int[] cellSnapshotIdx = new int[hW * hH];

        for (int hzOff = 0; hzOff < hH; hzOff++) {
            long hz = hMinZ + hzOff;
            for (int hxOff = 0; hxOff < hW; hxOff++) {
                long hx = hMinX + hxOff;
                EbCoords.MacroOwner mo = EbCoords.ownerOfHydroCell(worldSeed64, hx, hz);
                long packedMacro = (mo.kx() << 32) ^ (mo.kz() & 0xFFFFFFFFL);
                // Avoid hash collision on extreme kx/kz by verifying kx,kz
                OwnerSnapshot snap = ownersByMacro.get(packedMacro);
                if (snap == null || snap.owner.kx() != mo.kx() || snap.owner.kz() != mo.kz()) {
                    snap = cache.getOwner(worldSeed64, dimensionId, profile, mo.kx(), mo.kz());
                    ownersByMacro.put(packedMacro, snap);
                }
                int flat = hzOff * hW + hxOff;
                cellOwnerGrid[flat] = snap;
                cellSnapshotIdx[flat] = snap.indexOf(hx, hz);
                if (cellSnapshotIdx[flat] < 0) {
                    throw new IllegalStateException("Hydro cell (" + hx + "," + hz + ") missing in its own OwnerSnapshot");
                }
            }
        }

        // Helper reader over the local hW x hH hydro window
        LocalHydroWindow win = new LocalHydroWindow(
            hMinX, hMinZ, hW, hH, cellOwnerGrid, cellSnapshotIdx, yMin, yMaxExclusive, seaPlane
        );

        // Precompute lake block masks (32x32 ranked columns) for any lake cell overlapping chunk (+) 18
        Map<Integer, boolean[]> lakeMasks = new HashMap<>();
        boolean strictMode = profile.projectionMode() == ProjectionMode.STRICT_B0;

        for (int hzOff = 1; hzOff < hH - 1; hzOff++) {
            for (int hxOff = 1; hxOff < hW - 1; hxOff++) {
                int gFlat = hzOff * hW + hxOff;
                OwnerSnapshot snap = cellOwnerGrid[gFlat];
                int sIdx = cellSnapshotIdx[gFlat];
                if (snap.waterClass[sIdx] != EbDomainSolver.WATER_LAKE) continue;
                if (strictMode && snap.diagnosticOnlyWater[sIdx]) continue;
                float wf = snap.wetFraction[sIdx];
                if (wf <= 0.0f) continue;
                int targetCols = (int) StrictMath.rint(1024.0 * wf);
                if (targetCols <= 0) continue;
                double stageM = snap.lakeStageM[sIdx];
                int lakeTopY = projectElevationToBlockY(stageM, yMin, yMaxExclusive, seaPlane);
                boolean[] mask32 = buildRankedLakeMask(win, hMinX + hxOff, hMinZ + hzOff, targetCols, lakeTopY, strictMode);
                if (mask32 != null) {
                    lakeMasks.put(gFlat, mask32);
                }
            }
        }

        // Evaluate 16x16 chunk columns + 18-block halo eligibility for P-E1 flora
        int halo = EbEcology.TOTAL_CANDIDATE_HALO_BLOCKS; // 18
        int extSide = 16 + 2 * halo; // 52
        long extMinBx = minBx - halo;
        long extMinBz = minBz - halo;

        int[] extSolidTopY = new int[extSide * extSide];
        boolean[] extHasWaterOrIce = new boolean[extSide * extSide];
        boolean[] extRootPositive = new boolean[extSide * extSide];

        int[] solidTop = new int[256];
        int[] regBottom = new int[256];
        int[] watBottom = new int[256];
        int[] watTop = new int[256];
        byte[] watKind = new byte[256];
        byte[] surfMat = new byte[256];
        byte[] topBedId = new byte[256];
        double[] physHDisp = new double[256];

        int unresolvedRiverCols = 0;
        int diagSuppressedCols = 0;
        int oceanCapCols = 0;
        int symbolicWideCols = 0;
        int symbolicDeepCols = 0;
        double symbolicExcavM3 = 0.0;

        for (int ez = 0; ez < extSide; ez++) {
            long bz = extMinBz + ez;
            boolean inChunkZ = ez >= halo && ez < halo + 16;
            for (int ex = 0; ex < extSide; ex++) {
                long bx = extMinBx + ex;
                boolean inChunk = inChunkZ && ex >= halo && ex < halo + 16;

                double hBg = win.bilinearHDisplayAtBlock(bx, bz);
                int baseSolidY = StrictMath.max(yMin + 1,
                    StrictMath.min(yMaxExclusive - 2, projectElevationToBlockY(hBg, yMin, yMaxExclusive, seaPlane)));

                long cellHx = EbCoords.blockToHydro(bx);
                long cellHz = EbCoords.blockToHydro(bz);
                int gFlat = (int) ((cellHz - hMinZ) * hW + (cellHx - hMinX));
                OwnerSnapshot snap = cellOwnerGrid[gFlat];
                int sIdx = cellSnapshotIdx[gFlat];

                boolean isOcean = snap.oceanFine[sIdx];
                boolean isGlacier = snap.glacierMask[sIdx];
                double regM = win.bilinearRegolithAtBlock(bx, bz);

                int colSolidY = baseSolidY;
                int colWatBot = baseSolidY;
                int colWatTop = baseSolidY;
                byte colWatKind = WATER_KIND_NONE;

                // 1. Ocean water projection
                if (isOcean) {
                    if (snap.oceanCap[sIdx]) {
                        if (inChunk) oceanCapCols++;
                    } else if (colSolidY < seaPlane) {
                        colWatKind = WATER_KIND_OCEAN;
                        colWatBot = colSolidY;
                        colWatTop = seaPlane;
                    }
                } else {
                    // 2. Lake water projection
                    boolean[] lakeMask = lakeMasks.get(gFlat);
                    if (lakeMask != null) {
                        int locX = EbCoords.blockLocalInHydro(bx);
                        int locZ = EbCoords.blockLocalInHydro(bz);
                        if (lakeMask[locZ * 32 + locX]) {
                            int lakeTopY = projectElevationToBlockY(snap.lakeStageM[sIdx], yMin, yMaxExclusive, seaPlane);
                            if (strictMode) {
                                if (colSolidY < lakeTopY) {
                                    colWatKind = WATER_KIND_LAKE;
                                    colWatBot = colSolidY;
                                    colWatTop = lakeTopY;
                                }
                            } else {
                                colWatKind = WATER_KIND_LAKE;
                                if (colSolidY >= lakeTopY) {
                                    colSolidY = StrictMath.max(yMin + 2, lakeTopY - 1);
                                    if (inChunk) {
                                        symbolicDeepCols++;
                                        symbolicExcavM3 += EbCoords.BLOCK_AREA_M2 * 2.0;
                                    }
                                }
                                colWatBot = colSolidY;
                                colWatTop = lakeTopY;
                            }
                        } else if (!strictMode && colSolidY < projectElevationToBlockY(snap.lakeStageM[sIdx], yMin, yMaxExclusive, seaPlane)) {
                            // Cartographic shore seal: prevent non-selected columns in partial lake cell from flooding
                            colSolidY = projectElevationToBlockY(snap.lakeStageM[sIdx], yMin, yMaxExclusive, seaPlane);
                        }
                    } else if (inChunk && snap.waterClass[sIdx] == EbDomainSolver.WATER_LAKE && snap.diagnosticOnlyWater[sIdx]) {
                        diagSuppressedCols++;
                    }

                    // 3. River cross-section projection over local 3x3 hydro neighborhood
                    if (colWatKind == WATER_KIND_NONE && !isGlacier) {
                        RiverHit hit = win.evaluateRiverAtBlock(bx, bz, cellHx, cellHz, strictMode);
                        if (hit != null) {
                            if (hit.suppressedByDiagnostic()) {
                                if (inChunk) diagSuppressedCols++;
                            } else if (hit.unresolvedSubgrid()) {
                                if (inChunk) unresolvedRiverCols++;
                            } else if (hit.waterDepthM() > 0.0) {
                                int wTop = projectElevationToBlockY(hit.waterSurfaceZM(), yMin, yMaxExclusive, seaPlane);
                                int wBot = projectElevationToBlockY(hit.waterSurfaceZM() - hit.waterDepthM(), yMin, yMaxExclusive, seaPlane);
                                if (strictMode) {
                                    if (wTop > wBot && wBot >= yMin + 2) {
                                        colWatKind = WATER_KIND_RIVER;
                                        colWatTop = wTop;
                                        colWatBot = wBot;
                                        colSolidY = StrictMath.min(colSolidY, wBot);
                                    } else if (inChunk) {
                                        unresolvedRiverCols++;
                                    }
                                } else {
                                    // Cartographic playable channel: enforce >= 1 voxel depth and prevent air-hanging river above ground
                                    int safeTop = StrictMath.min(wTop, baseSolidY);
                                    int safeBot = StrictMath.min(wBot, safeTop - 1);
                                    safeBot = StrictMath.max(yMin + 2, safeBot);
                                    if (safeTop > safeBot) {
                                        colWatKind = WATER_KIND_RIVER;
                                        colWatTop = safeTop;
                                        colWatBot = safeBot;
                                        if (inChunk) {
                                            if (hit.symbolicallyWidened()) symbolicWideCols++;
                                            if (wTop <= wBot) symbolicDeepCols++;
                                            double cutBlocks = StrictMath.max(0, colSolidY - safeBot);
                                            symbolicExcavM3 += cutBlocks * EbCoords.BLOCK_AREA_M2 * 4.0;
                                        }
                                        colSolidY = StrictMath.min(colSolidY, safeBot);
                                    }
                                }
                            }
                        }
                    }
                }

                int extIdx = ez * extSide + ex;
                extSolidTopY[extIdx] = colSolidY;
                extHasWaterOrIce[extIdx] = (colWatKind != WATER_KIND_NONE) || isOcean || isGlacier;
                extRootPositive[extIdx] = !isOcean && !isGlacier && snap.rootDepthZM[sIdx] > 0.0f && regM > 0.01;

                if (inChunk) {
                    int lx = ex - halo;
                    int lz = ez - halo;
                    int cIdx = lz * 16 + lx;
                    solidTop[cIdx] = colSolidY;
                    int regBot = projectElevationToBlockY(hBg - regM, yMin, yMaxExclusive, seaPlane);
                    regBottom[cIdx] = StrictMath.min(colSolidY, StrictMath.max(yMin + 1, regBot));
                    watBottom[cIdx] = colWatBot;
                    watTop[cIdx] = colWatTop;
                    watKind[cIdx] = colWatKind;
                    physHDisp[cIdx] = hBg;

                    BedrockType rockTop = win.sampleSubgridBedrock(bx, bz, hBg - regM);
                    topBedId[cIdx] = (byte) rockTop.id();
                    surfMat[cIdx] = classifySurfaceMaterial(
                        snap, sIdx, colWatKind, isOcean, isGlacier, regM, rockTop, colSolidY - regBottom[cIdx]
                    );
                }
            }
        }

        // 4. Execute P-E1 discrete Matérn II flora projection
        EbEcology.BlockColumnEligibility eligibility = new EbEcology.BlockColumnEligibility() {
            @Override
            public boolean canHostPlant(long bx, long bz) {
                int ex = (int) (bx - extMinBx);
                int ez = (int) (bz - extMinBz);
                int idx = ez * extSide + ex;
                return !extHasWaterOrIce[idx] && extRootPositive[idx];
            }

            @Override
            public boolean trunkFitsHeight(long bx, long bz, int treeHeightBlocks) {
                int ex = (int) (bx - extMinBx);
                int ez = (int) (bz - extMinBz);
                int idx = ez * extSide + ex;
                return extSolidTopY[idx] + treeHeightBlocks < yMaxExclusive - 2;
            }

            @Override
            public double[] visualDrySharesAt(long bx, long bz) {
                return win.bilinearVisualDryShares(bx, bz);
            }
        };

        ChunkFloraPlan flora = EbEcology.planFloraForRect(worldSeed64, minBx, minBz, 16, 16, eligibility);
        ProjectionLoss loss = new ProjectionLoss(
            unresolvedRiverCols,
            diagSuppressedCols,
            oceanCapCols,
            symbolicWideCols,
            symbolicDeepCols,
            EbCoords.canonicalZero(symbolicExcavM3),
            flora.rejectedTreeBoundsCount()
        );

        OwnerSnapshot[] uniqueOwners = ownersByMacro.values().toArray(new OwnerSnapshot[0]);
        return new ChunkProjectionPlan(
            chunkX, chunkZ, yMin, yMaxExclusive, seaPlane,
            solidTop, regBottom, watBottom, watTop, watKind, surfMat, topBedId,
            physHDisp, uniqueOwners, flora, loss
        );
    }

    private static byte classifySurfaceMaterial(
            OwnerSnapshot snap,
            int sIdx,
            byte watKind,
            boolean isOcean,
            boolean isGlacier,
            double regM,
            BedrockType topRock,
            int voxelRegolithBlocks
    ) {
        if (watKind == WATER_KIND_OCEAN || isOcean) return SURF_SEAFLOOR;
        if (watKind == WATER_KIND_LAKE) return SURF_LAKEBED;
        if (watKind == WATER_KIND_RIVER) return SURF_RIVERBED;
        if (isGlacier) return SURF_GLACIER_ICE;
        if (snap.tWarmestC[sIdx] <= 0.5f && snap.annualPrecipMm[sIdx] > 120.0f) return SURF_SNOW;
        if (regM < 0.08 && voxelRegolithBlocks == 0) {
            return topRock == BedrockType.LIMESTONE && snap.karstPotentialJ[sIdx] > 0.15f
                ? SURF_CALCAREOUS_KARST
                : SURF_EXPOSED_ROCK;
        }
        float mIdx = snap.moistureIndexM[sIdx];
        float fTree = snap.dryCoverF[0][sIdx] + snap.dryCoverF[1][sIdx] + snap.dryCoverF[2][sIdx];
        float fHerb = snap.dryCoverF[4][sIdx];
        float fConifer = snap.dryCoverF[2][sIdx];
        if (mIdx < 0.16f) {
            return topRock == BedrockType.SANDSTONE ? SURF_SAND : SURF_GRAVEL;
        }
        if (fConifer > 0.35f && snap.tMeanC[sIdx] < 6.0f) {
            return SURF_PODZOL;
        }
        if (fTree + fHerb > 0.28f && mIdx >= 0.24f) {
            return SURF_GRASS;
        }
        return mIdx < 0.24f ? SURF_SAND : SURF_COARSE_DIRT;
    }

    private static boolean[] buildRankedLakeMask(
            LocalHydroWindow win,
            long cellHx,
            long cellHz,
            int targetCols,
            int lakeTopY,
            boolean strictMode
    ) {
        if (targetCols >= 1024) {
            boolean[] all = new boolean[1024];
            Arrays.fill(all, true);
            return all;
        }
        long baseBx = cellHx * 32L;
        long baseBz = cellHz * 32L;
        Integer[] order = new Integer[1024];
        double[] hVals = new double[1024];
        for (int lz = 0; lz < 32; lz++) {
            for (int lx = 0; lx < 32; lx++) {
                int idx = lz * 32 + lx;
                order[idx] = idx;
                hVals[idx] = win.bilinearHDisplayAtBlock(baseBx + lx, baseBz + lz);
            }
        }
        Arrays.sort(order, (a, b) -> {
            int ch = Double.compare(hVals[a], hVals[b]);
            if (ch != 0) return ch;
            int ax = a & 31, az = a >>> 5;
            int bx = b & 31, bz = b >>> 5;
            int cx = Integer.compare(ax, bx);
            return cx != 0 ? cx : Integer.compare(az, bz);
        });

        boolean[] mask = new boolean[1024];
        for (int k = 0; k < targetCols; k++) {
            int chosen = order[k];
            if (strictMode) {
                int solidY = projectElevationToBlockY(hVals[chosen], win.yMin, win.yMaxExclusive, win.seaPlane);
                if (solidY >= lakeTopY) {
                    return null; // Cannot represent positive water depth for target area in strict mode
                }
            }
            mask[chosen] = true;
        }
        return mask;
    }

    private record RiverHit(
            double waterSurfaceZM,
            double waterDepthM,
            boolean unresolvedSubgrid,
            boolean suppressedByDiagnostic,
            boolean symbolicallyWidened
    ) {}

    /** Local read-only view over the (chunk + 4 hydrocells) window for fast bilinear & segment queries. */
    static final class LocalHydroWindow {
        final long minHx;
        final long minHz;
        final int w;
        final int h;
        final OwnerSnapshot[] snaps;
        final int[] sIndices;
        final int yMin;
        final int yMaxExclusive;
        final int seaPlane;

        LocalHydroWindow(
                long minHx, long minHz, int w, int h,
                OwnerSnapshot[] snaps, int[] sIndices,
                int yMin, int yMaxExclusive, int seaPlane
        ) {
            this.minHx = minHx;
            this.minHz = minHz;
            this.w = w;
            this.h = h;
            this.snaps = snaps;
            this.sIndices = sIndices;
            this.yMin = yMin;
            this.yMaxExclusive = yMaxExclusive;
            this.seaPlane = seaPlane;
        }

        int flat(long hx, long hz) {
            return (int) ((hz - minHz) * w + (hx - minHx));
        }

        double bilinearHDisplayAtBlock(long bx, long bz) {
            EbCoords.GridSample1D sx = EbCoords.blockOnFine(bx);
            EbCoords.GridSample1D sz = EbCoords.blockOnFine(bz);
            int f00 = flat(sx.index(), sz.index());
            int f10 = f00 + 1;
            int f01 = f00 + w;
            int f11 = f01 + 1;
            return EbCoords.bilinear(
                snaps[f00].hDisplay[sIndices[f00]],
                snaps[f10].hDisplay[sIndices[f10]],
                snaps[f01].hDisplay[sIndices[f01]],
                snaps[f11].hDisplay[sIndices[f11]],
                sx.frac(), sz.frac()
            );
        }

        double bilinearRegolithAtBlock(long bx, long bz) {
            EbCoords.GridSample1D sx = EbCoords.blockOnFine(bx);
            EbCoords.GridSample1D sz = EbCoords.blockOnFine(bz);
            int f00 = flat(sx.index(), sz.index());
            int f10 = f00 + 1;
            int f01 = f00 + w;
            int f11 = f01 + 1;
            return EbCoords.bilinear(
                snaps[f00].regolithDepthM[sIndices[f00]],
                snaps[f10].regolithDepthM[sIndices[f10]],
                snaps[f01].regolithDepthM[sIndices[f01]],
                snaps[f11].regolithDepthM[sIndices[f11]],
                sx.frac(), sz.frac()
            );
        }

        BedrockType sampleSubgridBedrock(long bx, long bz, double physicalY) {
            EbCoords.GridSample1D sx = EbCoords.blockOnFine(bx);
            EbCoords.GridSample1D sz = EbCoords.blockOnFine(bz);
            double a = sx.frac();
            double b = sz.frac();
            int f00 = flat(sx.index(), sz.index());
            int f10 = f00 + 1;
            int f01 = f00 + w;
            int f11 = f01 + 1;

            double w00 = (1.0 - a) * (1.0 - b);
            double w10 = a * (1.0 - b);
            double w01 = (1.0 - a) * b;
            double w11 = a * b;
            int bestFlat = f00;
            double bestW = w00;
            if (w01 > bestW) { bestW = w01; bestFlat = f01; }
            if (w10 > bestW) { bestW = w10; bestFlat = f10; }
            if (w11 > bestW) { bestFlat = f11; }
            return snaps[bestFlat].rockBelowAtCell(sIndices[bestFlat], physicalY);
        }

        double[] bilinearVisualDryShares(long bx, long bz) {
            EbCoords.GridSample1D sx = EbCoords.blockOnFine(bx);
            EbCoords.GridSample1D sz = EbCoords.blockOnFine(bz);
            int f00 = flat(sx.index(), sz.index());
            int f10 = f00 + 1;
            int f01 = f00 + w;
            int f11 = f01 + 1;

            boolean ok00 = snaps[f00].ecologyApplicable[sIndices[f00]] && snaps[f00].ecologyAssessable[sIndices[f00]];
            boolean ok10 = snaps[f10].ecologyApplicable[sIndices[f10]] && snaps[f10].ecologyAssessable[sIndices[f10]];
            boolean ok01 = snaps[f01].ecologyApplicable[sIndices[f01]] && snaps[f01].ecologyAssessable[sIndices[f01]];
            boolean ok11 = snaps[f11].ecologyApplicable[sIndices[f11]] && snaps[f11].ecologyAssessable[sIndices[f11]];
            if (!ok00 && !ok10 && !ok01 && !ok11) return null;

            double[] out = new double[5];
            for (int p = 0; p < 5; p++) {
                double val = EbCoords.bilinearMasked(
                    snaps[f00].dryCoverF[p][sIndices[f00]], ok00,
                    snaps[f10].dryCoverF[p][sIndices[f10]], ok10,
                    snaps[f01].dryCoverF[p][sIndices[f01]], ok01,
                    snaps[f11].dryCoverF[p][sIndices[f11]], ok11,
                    sx.frac(), sz.frac()
                );
                if (Double.isNaN(val)) return null;
                out[p] = val;
            }
            return out;
        }

        RiverHit evaluateRiverAtBlock(long bx, long bz, long centerHx, long centerHz, boolean strictMode) {
            // Local coordinates relative to (centerHx * 512, centerHz * 512)
            double px = (bx * 16L + 8L) - (centerHx * 512L);
            double pz = (bz * 16L + 8L) - (centerHz * 512L);

            OwnerSnapshot hostSnap = snaps[flat(centerHx, centerHz)];
            boolean foundSuppressed = false;
            boolean foundUnresolved = false;

            double bestAxisDist = Double.POSITIVE_INFINITY;
            double bestWaterZ = 0.0;
            double bestDepth = 0.0;
            boolean bestWidened = false;

            for (long dhZ = -1L; dhZ <= 1L; dhZ++) {
                long hx0Z = centerHz + dhZ;
                for (long dhX = -1L; dhX <= 1L; dhX++) {
                    long hx0X = centerHx + dhX;
                    int fSrc = flat(hx0X, hx0Z);
                    OwnerSnapshot sSrc = snaps[fSrc];
                    int iSrc = sIndices[fSrc];

                    // Never draw an uncoupled foreign owner's river across the 1-block dry boundary guard (Architecture §6.2)
                    if (sSrc.owner.kx() != hostSnap.owner.kx() || sSrc.owner.kz() != hostSnap.owner.kz()) {
                        continue;
                    }

                    byte ekOrd = sSrc.edgeExitKind[iSrc];
                    if (ekOrd == ExitKind.NONE.ordinal() || ekOrd == ExitKind.VIRTUAL.ordinal()) continue;
                    float qMean = sSrc.edgeQMeanM3s[iSrc];
                    if (qMean <= 0.0f) continue;

                    if (strictMode && sSrc.diagnosticOnlyWater[iSrc]) {
                        foundSuppressed = true;
                        continue;
                    }

                    float wMean = sSrc.edgeWMeanM[iSrc];
                    float yMean = sSrc.edgeYMeanM[iSrc];
                    float bBot = sSrc.edgeBottomBM[iSrc];
                    float sideM = sSrc.edgeSideSlopeM[iSrc];

                    if (strictMode) {
                        if (wMean < 16.0f || yMean <= 0.0f || wMean > 512.0f) {
                            foundUnresolved = true;
                            continue;
                        }
                    } else {
                        // Cartographic mode: render physical streams with Qmean >= 0.08 m^3/s (drainage >= ~6 km^2)
                        if (qMean < 0.08f) continue;
                    }

                    boolean widened = false;
                    double effW = wMean;
                    double effY = yMean;
                    double effB = bBot;
                    double effM = sideM;
                    if (!strictMode) {
                        if (effW < 22.0) {
                            effW = 22.0; // Guarantees continuous 4-connected >=1-block (16 m) channel
                            effB = 18.0;
                            effM = 1.0;
                            widened = true;
                        }
                        if (effY < 2.0) {
                            effY = 2.0;
                        }
                    }

                    long dstHx = sSrc.edgeDstHx[iSrc];
                    long dstHz = sSrc.edgeDstHz[iSrc];
                    double c0x = (hx0X - centerHx) * 512.0 + 256.0;
                    double c0z = (hx0Z - centerHz) * 512.0 + 256.0;
                    double c1x = (dstHx - centerHx) * 512.0 + 256.0;
                    double c1z = (dstHz - centerHz) * 512.0 + 256.0;

                    double segDx = c1x - c0x;
                    double segDz = c1z - c0z;
                    double segLen2 = segDx * segDx + segDz * segDz;
                    if (segLen2 <= 0.0) continue;

                    double t = EbCoords.clamp(((px - c0x) * segDx + (pz - c0z) * segDz) / segLen2, 0.0, 1.0);
                    double projX = c0x + t * segDx;
                    double projZ = c0z + t * segDz;
                    double dPerp = StrictMath.hypot(px - projX, pz - projZ);

                    double halfW = 0.5 * effW;
                    if (dPerp >= halfW) continue;

                    double hWater;
                    if (effM <= 0.0 || dPerp <= 0.5 * effB) {
                        hWater = effY;
                    } else {
                        hWater = StrictMath.max(0.0, effY - ((dPerp - 0.5 * effB) / effM));
                    }
                    if (hWater <= 0.0) continue;

                    double zUp = sSrc.edgeWaterZUp[iSrc];
                    double zDown = sSrc.edgeWaterZDown[iSrc];
                    double zSurf = (1.0 - t) * zUp + t * zDown;

                    if (dPerp < bestAxisDist) {
                        bestAxisDist = dPerp;
                        bestWaterZ = zSurf;
                        bestDepth = hWater;
                        bestWidened = widened;
                    }
                }
            }

            if (bestDepth > 0.0) {
                return new RiverHit(bestWaterZ, bestDepth, false, false, bestWidened);
            }
            if (foundSuppressed) return new RiverHit(0, 0, false, true, false);
            if (foundUnresolved) return new RiverHit(0, 0, true, false, false);
            return null;
        }
    }
}
