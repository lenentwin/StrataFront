package dev.stratafront.eb.science;

import dev.stratafront.eb.core.EbCoords;
import dev.stratafront.eb.core.EbProfile;
import dev.stratafront.eb.science.EbGeology.BedrockType;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * EB-S1 Hydrology (B0 + optional P2):
 * Priority-Flood minimax spill elevation F, maximal D4 depression folding, multi-source plateau BFS rank,
 * acyclic D4 receiver DAG, piecewise-linear event-driven lake water balance basin(C, I) with SPLIT_POOL
 * & partial-bowl dry reverse-BFS routing, Dudley (2004) + Manning normal-depth hydraulics,
 * and 1000-yr SPACE fluvial erosion/deposition epoch H[1] with protected belts and full-component
 * topological rollback guard per research/hydrology/*.md.
 */
public final class EbHydrology {
    // Dudley (2004) bankfull width coefficient in SI: 3.360 * 0.3048 / sqrt(0.3048^3) = 6.08599795...
    public static final double DUDLEY_WIDTH_COEFF_SI =
        (3.360 * 0.3048) / StrictMath.sqrt(0.028316846592);
    public static final double TRAPEZOID_SIDE_SLOPE_M = 1.5;
    public static final double SHIELDS_CRITICAL = 0.047;
    public static final double MIN_NONCOHESIVE_D50_M = 0.000063;
    public static final double SPACE_H_STAR_M = 0.5;
    public static final double SPACE_KS_SEDIMENT = 0.00002; // m / (yr * Pa)
    public static final double SPACE_VE_MPS = 0.00001;      // m / s
    public static final double SPACE_VBOX_MPS = 0.00001;    // m / s
    public static final double SPACE_EPOCH_YEARS = 1000.0;
    public static final double SPACE_MAX_STEP_EROSION_M = 0.25;

    // Bedrock erodibility kb [m/(yr*Pa)] and critical shear stress tau_b [Pa] indexed by BedrockType.id() 0..5
    private static final double[] BEDROCK_KB = {
        0.0000005, // 0 FELSIC
        0.0000004, // 1 MAFIC
        0.000002,  // 2 SANDSTONE
        0.000003,  // 3 SHALE
        0.000001,  // 4 LIMESTONE
        0.0000005  // 5 METAMORPHIC
    };
    private static final double[] BEDROCK_TAUB_PA = {
        80.0,  // 0 FELSIC
        100.0, // 1 MAFIC
        30.0,  // 2 SANDSTONE
        20.0,  // 3 SHALE
        50.0,  // 4 LIMESTONE
        90.0   // 5 METAMORPHIC
    };

    public enum ExitKind {
        NONE,
        INTERNAL,
        MARINE,
        VIRTUAL,
        PORT
    }

    public enum SectionStatus {
        SUBTHRESHOLD,
        NORMAL,
        SMALL_CONTINUATION,
        RECT_PROXY,
        FLAT,
        OUTSIDE_NORMAL,
        INVALID_SECTION
    }

    /** External boundary exit edge leaving cell localIdx inside the component to neighbor (outGlobalX, outGlobalZ). */
    public record BoundaryExit(
            int inLocalIdx,
            long inGlobalX,
            long inGlobalZ,
            long outGlobalX,
            long outGlobalZ,
            double stageM,
            ExitKind kind
    ) {}

    /** Imported upstream port contribution for P2 mode (hydrology/ALGORITHM.md §6). */
    public record PortImport(
            int targetLocalIdx,
            double aTopoM2,
            double vOutM3Yr,
            double sOutSolidM3
    ) {}

    /** Preliminary topological graph on H[0] (computed BEFORE S1/K1 and lake balance). */
    public static final class TopologyGraph {
        public final int cellCount;
        public final long[] globalX;
        public final long[] globalZ;
        public final double[] hElev;
        public final double[] spillF;
        public final boolean[] depressionD;
        public final boolean[] cutBowlCell;
        public final boolean[] oceanCapCell;

        // Folded supernodes: each cell belongs to nodeOfCell[i] in 0..nodeCount-1
        public final int nodeCount;
        public final int[] nodeOfCell;
        public final int[][] nodeMembers; // sorted by canonical cell order
        public final long[] nodeIdX;
        public final long[] nodeIdZ;
        public final double[] nodeF;
        public final boolean[] nodeIsBowl;
        public final int[] nodeRank;
        public final int[] cellRank; // rank inherited from supernode

        // Outgoing edge of each supernode u
        public final ExitKind[] nodeExitKind;
        public final int[] nodeReceiverNode; // -1 if external exit
        public final int[] nodeOutSrcCell;   // local cell index inside u
        public final long[] nodeOutDstX;
        public final long[] nodeOutDstZ;
        public final double[] nodeOutStage;
        public final int[] topoOrderHighToLow; // supernode indices sorted descending by (F, rank, nodeIdX, nodeIdZ)

        private TopologyGraph(
                int cellCount,
                long[] globalX,
                long[] globalZ,
                double[] hElev,
                double[] spillF,
                boolean[] depressionD,
                boolean[] cutBowlCell,
                boolean[] oceanCapCell,
                int nodeCount,
                int[] nodeOfCell,
                int[][] nodeMembers,
                long[] nodeIdX,
                long[] nodeIdZ,
                double[] nodeF,
                boolean[] nodeIsBowl,
                int[] nodeRank,
                int[] cellRank,
                ExitKind[] nodeExitKind,
                int[] nodeReceiverNode,
                int[] nodeOutSrcCell,
                long[] nodeOutDstX,
                long[] nodeOutDstZ,
                double[] nodeOutStage,
                int[] topoOrderHighToLow
        ) {
            this.cellCount = cellCount;
            this.globalX = globalX;
            this.globalZ = globalZ;
            this.hElev = hElev;
            this.spillF = spillF;
            this.depressionD = depressionD;
            this.cutBowlCell = cutBowlCell;
            this.oceanCapCell = oceanCapCell;
            this.nodeCount = nodeCount;
            this.nodeOfCell = nodeOfCell;
            this.nodeMembers = nodeMembers;
            this.nodeIdX = nodeIdX;
            this.nodeIdZ = nodeIdZ;
            this.nodeF = nodeF;
            this.nodeIsBowl = nodeIsBowl;
            this.nodeRank = nodeRank;
            this.cellRank = cellRank;
            this.nodeExitKind = nodeExitKind;
            this.nodeReceiverNode = nodeReceiverNode;
            this.nodeOutSrcCell = nodeOutSrcCell;
            this.nodeOutDstX = nodeOutDstX;
            this.nodeOutDstZ = nodeOutDstZ;
            this.nodeOutStage = nodeOutStage;
            this.topoOrderHighToLow = topoOrderHighToLow;
        }
    }

    /** Solution of basin(C, I) for a single folded depression supernode per hydrology/ALGORITHM.md §3. */
    public record LakeSolution(
            boolean dry,
            boolean spilling,
            boolean iceProxy,
            boolean splitPool,
            boolean numericThreshold,
            double lakeStageM,
            double wetAreaM2,
            double vStoreM3,
            double vOutM3Yr,
            double balanceResidualM3Yr,
            double[] memberWetFraction // aligned with nodeMembers[u]
    ) {}

    /** Hydraulic cross-section parameters for an active directed channel edge per hydrology/SPECIFICATION.md §3. */
    public record ChannelSection(
            SectionStatus status,
            double slopeS,
            double qMeanM3s,
            double qFormM3s,
            double wFormM,
            double yFormM,
            double bottomWidthBM,
            double sideSlopeM,
            double wMeanM,
            double yMeanM,
            double shearTauPa,
            double froudeForm
    ) {}

    /** Single SPACE fluvial erosion/deposition step result on an edge per hydrology/SPECIFICATION.md §4. */
    public record SpaceStepResult(
            double mRegolithSolidM3,
            double bBedrockSolidM3,
            double dDepositedSolidM3,
            double sOutSolidM3,
            double deltaZM,
            double newRegolithHM,
            boolean saturatedCap,
            boolean cohesionUnknown,
            boolean unresolvedWidth
    ) {}

    /** Complete hydrological & fluvial morphological solution for one connected land component. */
    public static final class ComponentHydrologyResult {
        public final TopologyGraph graph0;
        public final double[] h1Candidate;
        public final double[] hDisplay;
        public final double[] finalRegolithH;
        public final boolean fluvialAccepted;
        public final String fluvialRejectReason;

        // Per-supernode water & lake state
        public final double[] nodeATopoM2;
        public final double[] nodeVOutM3Yr;
        public final double[] nodeQMeanM3s;
        public final double[] nodeQFormM3s;
        public final LakeSolution[] nodeLakes;
        public final ChannelSection[] nodeSections;

        // Per-cell mapped state (length = graph0.cellCount)
        public final double[] cellWetFraction;
        public final double[] cellLakeStage; // NaN if not an active wet lake
        public final int[] cellLakeNodeId;   // -1 if no active lake
        public final int[] cellReceiverLocalIdx; // -1 if external exit or inside wet lake core
        public final long[] cellOutDstX;
        public final long[] cellOutDstZ;
        public final ExitKind[] cellExitKind;
        public final double[] cellEdgeQMeanM3s;
        public final double[] cellEdgeWMeanM;
        public final double[] cellEdgeYMeanM;
        public final double[] cellEdgeBottomBM;
        public final double[] cellEdgeSideSlopeM;
        public final double[] cellWaterSurfaceZ;
        public final boolean[] cellDiagnosticOnly;

        // Domain-wide conservation & diagnostic ledgers
        public final double totalLandRunoffInputM3Yr;
        public final double totalImportedPortWaterM3Yr;
        public final double totalLakeNetEvapLossM3Yr;
        public final double totalMarineWaterExportM3Yr;
        public final double totalVirtualWaterExportM3Yr;
        public final double totalExportedPortWaterM3Yr;
        public final double waterBalanceResidualM3Yr;

        public final double totalErodedSolidM3;
        public final double totalDepositedChannelSolidM3;
        public final double totalLakeTrappedSolidM3;
        public final double totalSeaNearshoreSolidM3;
        public final double totalOpenSeaSolidM3;
        public final double totalVirtualSolidM3;
        public final double sedimentBalanceResidualM3;

        private ComponentHydrologyResult(
                TopologyGraph graph0,
                double[] h1Candidate,
                double[] hDisplay,
                double[] finalRegolithH,
                boolean fluvialAccepted,
                String fluvialRejectReason,
                double[] nodeATopoM2,
                double[] nodeVOutM3Yr,
                double[] nodeQMeanM3s,
                double[] nodeQFormM3s,
                LakeSolution[] nodeLakes,
                ChannelSection[] nodeSections,
                double[] cellWetFraction,
                double[] cellLakeStage,
                int[] cellLakeNodeId,
                int[] cellReceiverLocalIdx,
                long[] cellOutDstX,
                long[] cellOutDstZ,
                ExitKind[] cellExitKind,
                double[] cellEdgeQMeanM3s,
                double[] cellEdgeWMeanM,
                double[] cellEdgeYMeanM,
                double[] cellEdgeBottomBM,
                double[] cellEdgeSideSlopeM,
                double[] cellWaterSurfaceZ,
                boolean[] cellDiagnosticOnly,
                double totalLandRunoffInputM3Yr,
                double totalImportedPortWaterM3Yr,
                double totalLakeNetEvapLossM3Yr,
                double totalMarineWaterExportM3Yr,
                double totalVirtualWaterExportM3Yr,
                double totalExportedPortWaterM3Yr,
                double waterBalanceResidualM3Yr,
                double totalErodedSolidM3,
                double totalDepositedChannelSolidM3,
                double totalLakeTrappedSolidM3,
                double totalSeaNearshoreSolidM3,
                double totalOpenSeaSolidM3,
                double totalVirtualSolidM3,
                double sedimentBalanceResidualM3
        ) {
            this.graph0 = graph0;
            this.h1Candidate = h1Candidate;
            this.hDisplay = hDisplay;
            this.finalRegolithH = finalRegolithH;
            this.fluvialAccepted = fluvialAccepted;
            this.fluvialRejectReason = fluvialRejectReason;
            this.nodeATopoM2 = nodeATopoM2;
            this.nodeVOutM3Yr = nodeVOutM3Yr;
            this.nodeQMeanM3s = nodeQMeanM3s;
            this.nodeQFormM3s = nodeQFormM3s;
            this.nodeLakes = nodeLakes;
            this.nodeSections = nodeSections;
            this.cellWetFraction = cellWetFraction;
            this.cellLakeStage = cellLakeStage;
            this.cellLakeNodeId = cellLakeNodeId;
            this.cellReceiverLocalIdx = cellReceiverLocalIdx;
            this.cellOutDstX = cellOutDstX;
            this.cellOutDstZ = cellOutDstZ;
            this.cellExitKind = cellExitKind;
            this.cellEdgeQMeanM3s = cellEdgeQMeanM3s;
            this.cellEdgeWMeanM = cellEdgeWMeanM;
            this.cellEdgeYMeanM = cellEdgeYMeanM;
            this.cellEdgeBottomBM = cellEdgeBottomBM;
            this.cellEdgeSideSlopeM = cellEdgeSideSlopeM;
            this.cellWaterSurfaceZ = cellWaterSurfaceZ;
            this.cellDiagnosticOnly = cellDiagnosticOnly;
            this.totalLandRunoffInputM3Yr = totalLandRunoffInputM3Yr;
            this.totalImportedPortWaterM3Yr = totalImportedPortWaterM3Yr;
            this.totalLakeNetEvapLossM3Yr = totalLakeNetEvapLossM3Yr;
            this.totalMarineWaterExportM3Yr = totalMarineWaterExportM3Yr;
            this.totalVirtualWaterExportM3Yr = totalVirtualWaterExportM3Yr;
            this.totalExportedPortWaterM3Yr = totalExportedPortWaterM3Yr;
            this.waterBalanceResidualM3Yr = waterBalanceResidualM3Yr;
            this.totalErodedSolidM3 = totalErodedSolidM3;
            this.totalDepositedChannelSolidM3 = totalDepositedChannelSolidM3;
            this.totalLakeTrappedSolidM3 = totalLakeTrappedSolidM3;
            this.totalSeaNearshoreSolidM3 = totalSeaNearshoreSolidM3;
            this.totalOpenSeaSolidM3 = totalOpenSeaSolidM3;
            this.totalVirtualSolidM3 = totalVirtualSolidM3;
            this.sedimentBalanceResidualM3 = sedimentBalanceResidualM3;
        }
    }

    private EbHydrology() {}

    /**
     * Builds the minimax Priority-Flood spill elevation F, depression folding, plateau BFS rank,
     * and canonical acyclic receiver DAG for a connected component of N dry cells.
     *
     * @param d4Neighbors int[N][4] giving local neighbor index in (-X, +X, -Z, +Z), or -1 if outside component
     * @param externalDryMaxH double[N][4] giving max(H[i], H[ext]) if that D4 neighbor is foreign dry land, else NaN
     * @param hasMarineNeighbor boolean[N] true if cell touches OceanFine across a D4 face
     */
    public static TopologyGraph buildTopologyGraph(
            long[] globalX,
            long[] globalZ,
            double[] hElev,
            int[][] d4Neighbors,
            double[][] externalDryMaxH,
            boolean[] hasMarineNeighbor,
            List<BoundaryExit> exits
    ) {
        int n = hElev.length;
        if (n == 0) {
            throw new IllegalArgumentException("Empty component in buildTopologyGraph");
        }
        if (exits == null || exits.isEmpty()) {
            throw new IllegalStateException("NO_BOUNDARY: component has zero exits");
        }

        // 1. Indexed binary min-heap Priority-Flood spill(H, exits) ordered by (F, globalX, globalZ)
        double[] spillF = new double[n];
        boolean[] discovered = new boolean[n];
        boolean[] finalized = new boolean[n];
        IndexedMinHeap heap = new IndexedMinHeap(n, globalX, globalZ);

        for (BoundaryExit ex : exits) {
            int i = ex.inLocalIdx();
            double cand = StrictMath.max(hElev[i], ex.stageM());
            if (!discovered[i] || cand < spillF[i]) {
                discovered[i] = true;
                spillF[i] = cand;
                heap.insertOrDecrease(i, cand);
            }
        }

        while (!heap.isEmpty()) {
            int i = heap.extractMin();
            finalized[i] = true;
            double fi = spillF[i];
            int[] nbrs = d4Neighbors[i];
            for (int d = 0; d < 4; d++) {
                int j = nbrs[d];
                if (j < 0 || finalized[j]) continue;
                double cand = StrictMath.max(fi, hElev[j]);
                if (!discovered[j] || cand < spillF[j]) {
                    discovered[j] = true;
                    spillF[j] = cand;
                    heap.insertOrDecrease(j, cand);
                }
            }
        }

        for (int i = 0; i < n; i++) {
            if (!finalized[i]) {
                throw new IllegalStateException("INVALID_COMPONENT: unreachable cell " + i + " in spill()");
            }
            spillF[i] = EbCoords.canonicalFinite(spillF[i], "spillF");
        }

        boolean[] depressionD = new boolean[n];
        boolean[] cutBowl = new boolean[n];
        boolean[] oceanCap = new boolean[n];
        for (int i = 0; i < n; i++) {
            depressionD[i] = hElev[i] < spillF[i];
            if (depressionD[i] && externalDryMaxH != null) {
                for (int d = 0; d < 4; d++) {
                    double extSaddle = externalDryMaxH[i][d];
                    if (!Double.isNaN(extSaddle) && extSaddle < spillF[i]) {
                        cutBowl[i] = true;
                    }
                }
            }
            if (hasMarineNeighbor != null && hasMarineNeighbor[i] && hElev[i] < 0.0) {
                oceanCap[i] = true;
            }
        }

        // 2. Fold maximal D4-connected groups of (depressionD == true && exact same binary64 spillF)
        int[] rawGroup = new int[n];
        Arrays.fill(rawGroup, -1);
        List<int[]> rawMembers = new ArrayList<>();
        ArrayDeque<Integer> bfs = new ArrayDeque<>();

        for (int i = 0; i < n; i++) {
            if (rawGroup[i] >= 0) continue;
            if (!depressionD[i]) {
                rawGroup[i] = rawMembers.size();
                rawMembers.add(new int[] { i });
                continue;
            }
            int gId = rawMembers.size();
            long targetBits = Double.doubleToRawLongBits(spillF[i]);
            List<Integer> comp = new ArrayList<>();
            rawGroup[i] = gId;
            bfs.addLast(i);
            while (!bfs.isEmpty()) {
                int cur = bfs.removeFirst();
                comp.add(cur);
                for (int d = 0; d < 4; d++) {
                    int nb = d4Neighbors[cur][d];
                    if (nb >= 0 && rawGroup[nb] < 0 && depressionD[nb]
                            && Double.doubleToRawLongBits(spillF[nb]) == targetBits) {
                        rawGroup[nb] = gId;
                        bfs.addLast(nb);
                    }
                }
            }
            comp.sort((a, b) -> EbCoords.compareLex(globalX[a], globalZ[a], globalX[b], globalZ[b]));
            int[] arr = new int[comp.size()];
            for (int k = 0; k < comp.size(); k++) arr[k] = comp.get(k);
            rawMembers.add(arr);
        }

        // Canonicalize supernode indices by sorting supernodes in signed-lex order of their minimum member (nodeIdX, nodeIdZ)
        int nodeCount = rawMembers.size();
        Integer[] nodeOrder = new Integer[nodeCount];
        for (int u = 0; u < nodeCount; u++) nodeOrder[u] = u;
        Arrays.sort(nodeOrder, (u1, u2) -> {
            int c1 = rawMembers.get(u1)[0];
            int c2 = rawMembers.get(u2)[0];
            return EbCoords.compareLex(globalX[c1], globalZ[c1], globalX[c2], globalZ[c2]);
        });

        int[] nodeOfCell = new int[n];
        int[][] nodeMembers = new int[nodeCount][];
        long[] nodeIdX = new long[nodeCount];
        long[] nodeIdZ = new long[nodeCount];
        double[] nodeF = new double[nodeCount];
        boolean[] nodeIsBowl = new boolean[nodeCount];

        for (int newU = 0; newU < nodeCount; newU++) {
            int[] members = rawMembers.get(nodeOrder[newU]);
            nodeMembers[newU] = members;
            int minCell = members[0];
            nodeIdX[newU] = globalX[minCell];
            nodeIdZ[newU] = globalZ[minCell];
            nodeF[newU] = spillF[minCell];
            nodeIsBowl[newU] = depressionD[minCell];
            for (int c : members) {
                nodeOfCell[c] = newU;
            }
        }

        // Index boundary exits by supernode
        @SuppressWarnings("unchecked")
        List<BoundaryExit>[] exitsByNode = new List[nodeCount];
        for (BoundaryExit ex : exits) {
            int u = nodeOfCell[ex.inLocalIdx()];
            if (exitsByNode[u] == null) exitsByNode[u] = new ArrayList<>(2);
            exitsByNode[u].add(ex);
        }

        // 3. Multi-source plateau BFS for rank on equal-F plateaus
        int[] nodeRank = new int[nodeCount];
        Arrays.fill(nodeRank, -1);

        for (int u = 0; u < nodeCount; u++) {
            double fu = nodeF[u];
            boolean isSource = false;
            if (exitsByNode[u] != null) {
                for (BoundaryExit ex : exitsByNode[u]) {
                    if (StrictMath.max(hElev[ex.inLocalIdx()], ex.stageM()) <= fu) {
                        isSource = true;
                        break;
                    }
                }
            }
            if (!isSource) {
                outer:
                for (int c : nodeMembers[u]) {
                    for (int d = 0; d < 4; d++) {
                        int nb = d4Neighbors[c][d];
                        if (nb >= 0) {
                            int v = nodeOfCell[nb];
                            if (v != u && nodeF[v] < fu) {
                                isSource = true;
                                break outer;
                            }
                        }
                    }
                }
            }
            if (isSource) {
                nodeRank[u] = 0;
                bfs.addLast(u);
            }
        }

        while (!bfs.isEmpty()) {
            int u = bfs.removeFirst();
            long fuBits = Double.doubleToRawLongBits(nodeF[u]);
            int nextRank = nodeRank[u] + 1;
            for (int c : nodeMembers[u]) {
                for (int d = 0; d < 4; d++) {
                    int nb = d4Neighbors[c][d];
                    if (nb < 0) continue;
                    int v = nodeOfCell[nb];
                    if (v != u && nodeRank[v] < 0 && Double.doubleToRawLongBits(nodeF[v]) == fuBits) {
                        nodeRank[v] = nextRank;
                        bfs.addLast(v);
                    }
                }
            }
        }

        int[] cellRank = new int[n];
        for (int u = 0; u < nodeCount; u++) {
            if (nodeRank[u] < 0) {
                throw new IllegalStateException("Unassigned plateau rank on supernode " + u);
            }
            for (int c : nodeMembers[u]) {
                cellRank[c] = nodeRank[u];
            }
        }

        // 4. Deterministic receiver selection per hydrology/ALGORITHM.md §2.3
        ExitKind[] nodeExitKind = new ExitKind[nodeCount];
        int[] nodeReceiver = new int[nodeCount];
        int[] nodeOutSrcCell = new int[nodeCount];
        long[] nodeOutDstX = new long[nodeCount];
        long[] nodeOutDstZ = new long[nodeCount];
        double[] nodeOutStage = new double[nodeCount];

        for (int u = 0; u < nodeCount; u++) {
            double fu = nodeF[u];
            long fuBits = Double.doubleToRawLongBits(fu);
            int ru = nodeRank[u];

            if (ru > 0) {
                int bestV = -1;
                int bestSrc = -1;
                long bestDstX = 0L;
                long bestDstZ = 0L;
                for (int c : nodeMembers[u]) {
                    for (int d = 0; d < 4; d++) {
                        int nb = d4Neighbors[c][d];
                        if (nb < 0) continue;
                        int v = nodeOfCell[nb];
                        if (v == u || Double.doubleToRawLongBits(nodeF[v]) != fuBits || nodeRank[v] != ru - 1) {
                            continue;
                        }
                        boolean take = false;
                        if (bestV < 0) {
                            take = true;
                        } else {
                            int cmpNode = EbCoords.compareLex(nodeIdX[v], nodeIdZ[v], nodeIdX[bestV], nodeIdZ[bestV]);
                            if (cmpNode != 0) take = cmpNode < 0;
                            else {
                                int cmpSrc = EbCoords.compareLex(globalX[c], globalZ[c], globalX[bestSrc], globalZ[bestSrc]);
                                if (cmpSrc != 0) take = cmpSrc < 0;
                                else take = EbCoords.compareLex(globalX[nb], globalZ[nb], bestDstX, bestDstZ) < 0;
                            }
                        }
                        if (take) {
                            bestV = v;
                            bestSrc = c;
                            bestDstX = globalX[nb];
                            bestDstZ = globalZ[nb];
                        }
                    }
                }
                if (bestV < 0) {
                    throw new IllegalStateException("No rank-1 receiver found for plateau supernode " + u);
                }
                nodeExitKind[u] = ExitKind.INTERNAL;
                nodeReceiver[u] = bestV;
                nodeOutSrcCell[u] = bestSrc;
                nodeOutDstX[u] = bestDstX;
                nodeOutDstZ[u] = bestDstZ;
                nodeOutStage[u] = fu;
            } else {
                // rank == 0: choose among valid external exits (max(H[src], stage) <= F) and internal neighbors with F[v] < F[u]
                // Priority: smallest receiving stage -> external before internal -> receiving coords -> outgoing coords
                boolean found = false;
                double bestStage = Double.POSITIVE_INFINITY;
                boolean bestExternal = false;
                ExitKind bestKind = ExitKind.NONE;
                int bestV = -1;
                int bestSrc = -1;
                long bestDstX = 0L;
                long bestDstZ = 0L;

                if (exitsByNode[u] != null) {
                    for (BoundaryExit ex : exitsByNode[u]) {
                        int src = ex.inLocalIdx();
                        if (StrictMath.max(hElev[src], ex.stageM()) > fu) continue;
                        double st = ex.stageM();
                        boolean take = false;
                        if (!found) {
                            take = true;
                        } else {
                            int cmpSt = Double.compare(st, bestStage);
                            if (cmpSt != 0) take = cmpSt < 0;
                            else if (!bestExternal) take = true;
                            else {
                                int cmpDst = EbCoords.compareLex(ex.outGlobalX(), ex.outGlobalZ(), bestDstX, bestDstZ);
                                if (cmpDst != 0) take = cmpDst < 0;
                                else take = EbCoords.compareLex(globalX[src], globalZ[src], globalX[bestSrc], globalZ[bestSrc]) < 0;
                            }
                        }
                        if (take) {
                            found = true;
                            bestStage = st;
                            bestExternal = true;
                            bestKind = ex.kind();
                            bestV = -1;
                            bestSrc = src;
                            bestDstX = ex.outGlobalX();
                            bestDstZ = ex.outGlobalZ();
                        }
                    }
                }

                for (int c : nodeMembers[u]) {
                    for (int d = 0; d < 4; d++) {
                        int nb = d4Neighbors[c][d];
                        if (nb < 0) continue;
                        int v = nodeOfCell[nb];
                        if (v == u || !(nodeF[v] < fu)) continue;
                        double st = nodeF[v];
                        boolean take = false;
                        if (!found) {
                            take = true;
                        } else {
                            int cmpSt = Double.compare(st, bestStage);
                            if (cmpSt != 0) take = cmpSt < 0;
                            else if (bestExternal) take = false; // External wins ties on stage
                            else {
                                int cmpDst = EbCoords.compareLex(globalX[nb], globalZ[nb], bestDstX, bestDstZ);
                                if (cmpDst != 0) take = cmpDst < 0;
                                else take = EbCoords.compareLex(globalX[c], globalZ[c], globalX[bestSrc], globalZ[bestSrc]) < 0;
                            }
                        }
                        if (take) {
                            found = true;
                            bestStage = st;
                            bestExternal = false;
                            bestKind = ExitKind.INTERNAL;
                            bestV = v;
                            bestSrc = c;
                            bestDstX = globalX[nb];
                            bestDstZ = globalZ[nb];
                        }
                    }
                }

                if (!found) {
                    throw new IllegalStateException("No receiver or exit found for rank-0 supernode " + u);
                }
                nodeExitKind[u] = bestKind;
                nodeReceiver[u] = bestV;
                nodeOutSrcCell[u] = bestSrc;
                nodeOutDstX[u] = bestDstX;
                nodeOutDstZ[u] = bestDstZ;
                nodeOutStage[u] = bestStage;
            }
        }

        // 5. Sort supernodes descending by (F, rank, nodeIdX, nodeIdZ) and verify strict decrease on every internal edge
        Integer[] topoBoxed = new Integer[nodeCount];
        for (int u = 0; u < nodeCount; u++) topoBoxed[u] = u;
        Arrays.sort(topoBoxed, (a, b) -> {
            int cf = Double.compare(nodeF[b], nodeF[a]);
            if (cf != 0) return cf;
            int cr = Integer.compare(nodeRank[b], nodeRank[a]);
            if (cr != 0) return cr;
            return EbCoords.compareLex(nodeIdX[b], nodeIdZ[b], nodeIdX[a], nodeIdZ[a]);
        });
        int[] topoOrder = new int[nodeCount];
        for (int k = 0; k < nodeCount; k++) {
            int u = topoBoxed[k];
            topoOrder[k] = u;
            int v = nodeReceiver[u];
            if (v >= 0) {
                boolean strictDecrease = (nodeF[v] < nodeF[u]) || (nodeF[v] == nodeF[u] && nodeRank[v] < nodeRank[u]);
                if (!strictDecrease) {
                    throw new IllegalStateException("Cycle / non-decreasing (F, rank) edge " + u + " -> " + v);
                }
            }
        }

        return new TopologyGraph(
            n, globalX, globalZ, hElev, spillF, depressionD, cutBowl, oceanCap,
            nodeCount, nodeOfCell, nodeMembers, nodeIdX, nodeIdZ, nodeF, nodeIsBowl, nodeRank, cellRank,
            nodeExitKind, nodeReceiver, nodeOutSrcCell, nodeOutDstX, nodeOutDstZ, nodeOutStage, topoOrder
        );
    }

    /**
     * Piecewise-linear event-driven lake equilibrium solver basin(C, I) per hydrology/SPECIFICATION.md §2 & ALGORITHM.md §3.
     */
    public static LakeSolution solveLakeBasin(
            double spillF,
            double inflowIM3Yr,
            int[] members,
            long[] globalX,
            long[] globalZ,
            double[] hElev,
            boolean[] glacierMask,
            double[] rRunoffM,
            double[] pWaterM,
            double[] eLakeEvapM,
            int[][] d4Neighbors
    ) {
        int mCount = members.length;
        double area = EbCoords.HYDRO_AREA_M2;
        double[] fMem = new double[mCount];

        int nonGlacierCount = 0;
        double minH = Double.POSITIVE_INFINITY;
        double iceSupplyM = 0.0;
        double dryRunoffSumM = 0.0;

        for (int k = 0; k < mCount; k++) {
            int c = members[k];
            if (glacierMask[c]) {
                iceSupplyM += pWaterM[c];
            } else {
                nonGlacierCount++;
                if (hElev[c] < minH) minH = hElev[c];
                dryRunoffSumM += rRunoffM[c];
            }
        }

        if (nonGlacierCount == 0) {
            double vOut = inflowIM3Yr + area * iceSupplyM;
            return new LakeSolution(false, vOut > 0.0, true, false, false, spillF, 0.0, 0.0, vOut, 0.0, fMem);
        }

        double bCur = inflowIM3Yr + area * (iceSupplyM + dryRunoffSumM);
        if (bCur <= 0.0) {
            return new LakeSolution(true, false, false, false, false, minH, 0.0, 0.0, 0.0, 0.0, fMem);
        }

        record SlopeEvent(double elev, long x, long z, int type, double dSlope) implements Comparable<SlopeEvent> {
            @Override
            public int compareTo(SlopeEvent o) {
                int ce = Double.compare(this.elev, o.elev);
                if (ce != 0) return ce;
                int cl = EbCoords.compareLex(this.x, this.z, o.x, o.z);
                return cl != 0 ? cl : Integer.compare(this.type, o.type);
            }
        }

        List<SlopeEvent> events = new ArrayList<>(2 * nonGlacierCount + 1);
        for (int k = 0; k < mCount; k++) {
            int c = members[k];
            if (glacierMask[c]) continue;
            double hi = hElev[c];
            double deltaI = StrictMath.min(1.0, spillF - hi);
            // Upper breakpoint uses exact spillF when deltaI exhausts depth (ARCHITECTURE.md §6.1 & hydrology/ALGORITHM.md §3)
            double hiTop = (spillF - hi <= 1.0) ? spillF : (hi + 1.0);
            double ci = (area * ((pWaterM[c] - eLakeEvapM[c]) - rRunoffM[c])) / deltaI;
            events.add(new SlopeEvent(hi, globalX[c], globalZ[c], 0, ci));
            events.add(new SlopeEvent(hiTop, globalX[c], globalZ[c], 1, -ci));
        }
        events.add(new SlopeEvent(spillF, Long.MAX_VALUE, Long.MAX_VALUE, 2, 0.0));
        Collections.sort(events);

        double zCur = minH;
        double slopeCur = 0.0;
        boolean foundZero = false;
        double stageL = spillF;

        int idx = 0;
        while (idx < events.size()) {
            double w = events.get(idx).elev();
            long wBits = Double.doubleToRawLongBits(w);
            double dSlopeAtW = 0.0;
            while (idx < events.size() && Double.doubleToRawLongBits(events.get(idx).elev()) == wBits) {
                dSlopeAtW += events.get(idx).dSlope();
                idx++;
            }

            double nextVal = bCur + slopeCur * (w - zCur);
            if (nextVal <= 0.0 && bCur > 0.0 && w > zCur) {
                double root = zCur - (bCur / slopeCur);
                stageL = EbCoords.clamp(root, zCur, w);
                foundZero = true;
                break;
            }
            if (nextVal == 0.0 && w == zCur) {
                stageL = zCur;
                foundZero = true;
                break;
            }
            zCur = w;
            bCur = nextVal;
            slopeCur += dSlopeAtW;
        }

        // Recompute f_i, Aw, Vstore, and N(stageL) directly in canonical member order
        double awSum = 0.0;
        double vStoreSum = 0.0;
        double netBalance = inflowIM3Yr + area * iceSupplyM;

        for (int k = 0; k < mCount; k++) {
            int c = members[k];
            if (glacierMask[c]) continue;
            double hi = hElev[c];
            double deltaI = StrictMath.min(1.0, spillF - hi);
            double ui = stageL - hi;
            double fi = EbCoords.clamp(ui / deltaI, 0.0, 1.0);
            double gi;
            if (ui <= 0.0) {
                gi = 0.0;
            } else if (ui < deltaI) {
                gi = (ui * ui) / (2.0 * deltaI);
            } else {
                gi = ui - 0.5 * deltaI;
            }
            fMem[k] = fi;
            awSum += area * fi;
            vStoreSum += area * gi;
            netBalance += area * ((1.0 - fi) * rRunoffM[c] + fi * (pWaterM[c] - eLakeEvapM[c]));
        }

        double tol = StrictMath.max(1.0e-6, 1.0e-9 * (StrictMath.abs(inflowIM3Yr) + area * mCount));
        boolean numericThresh = false;
        double vOut;
        if (foundZero) {
            if (StrictMath.abs(netBalance) > tol) {
                throw new IllegalStateException("INVALID_BALANCE in closed lake: N(l)=" + netBalance + " tol=" + tol);
            }
            vOut = 0.0;
        } else {
            stageL = spillF;
            if (netBalance < 0.0) {
                if (StrictMath.abs(netBalance) <= tol) {
                    vOut = 0.0;
                    numericThresh = true;
                } else {
                    throw new IllegalStateException("INVALID_BALANCE at spill F: negative N(F)=" + netBalance);
                }
            } else {
                vOut = netBalance;
            }
        }

        double residual = netBalance - vOut;

        // Check SPLIT_POOL: >1 D4-connected wet (f > 0) component inside C
        boolean splitPool = false;
        if (d4Neighbors != null) {
            int wetCount = 0;
            int firstWetK = -1;
            for (int k = 0; k < mCount; k++) {
                if (fMem[k] > 0.0) {
                    wetCount++;
                    if (firstWetK < 0) firstWetK = k;
                }
            }
            if (wetCount > 1) {
                // Map member local cell -> index in members[]
                boolean[] visitedK = new boolean[mCount];
                ArrayDeque<Integer> q = new ArrayDeque<>();
                visitedK[firstWetK] = true;
                q.addLast(firstWetK);
                int reachedWet = 0;
                while (!q.isEmpty()) {
                    int curK = q.removeFirst();
                    reachedWet++;
                    int c = members[curK];
                    for (int d = 0; d < 4; d++) {
                        int nb = d4Neighbors[c][d];
                        if (nb < 0) continue;
                        int nbK = Arrays.binarySearch(members, nb);
                        // members is sorted by (globalX, globalZ), not necessarily local cell index, so scan cleanly
                        if (nbK < 0 || members[nbK] != nb) {
                            nbK = -1;
                            for (int s = 0; s < mCount; s++) {
                                if (members[s] == nb) { nbK = s; break; }
                            }
                        }
                        if (nbK >= 0 && !visitedK[nbK] && fMem[nbK] > 0.0) {
                            visitedK[nbK] = true;
                            q.addLast(nbK);
                        }
                    }
                }
                splitPool = reachedWet < wetCount;
            }
        }

        return new LakeSolution(
            awSum == 0.0 && vOut == 0.0,
            vOut > 0.0,
            false,
            splitPool,
            numericThresh,
            EbCoords.canonicalFinite(stageL, "lakeStage"),
            EbCoords.canonicalZero(awSum),
            EbCoords.canonicalZero(vStoreSum),
            EbCoords.canonicalZero(vOut),
            EbCoords.canonicalZero(residual),
            fMem
        );
    }

    /**
     * Solves Dudley bankfull width + Manning trapezoidal/rectangular normal depth for a channel edge
     * per hydrology/SPECIFICATION.md §3.
     */
    public static ChannelSection solveChannelSection(
            EbProfile profile,
            double aTopoM2,
            double qMeanM3s,
            double slopeS,
            boolean forceSmallContinuation
    ) {
        double qForm = profile.qFormMultiplier() * qMeanM3s;
        boolean meetsThreshold = aTopoM2 >= profile.channelMinAreaM2() && qForm >= profile.channelMinQformM3s();
        if (!meetsThreshold && !(forceSmallContinuation && qMeanM3s > 0.0)) {
            return new ChannelSection(SectionStatus.SUBTHRESHOLD, slopeS, qMeanM3s, qForm, 0, 0, 0, 0, 0, 0, 0, 0);
        }
        if (slopeS < 0.0) {
            throw new IllegalStateException("Negative channel water-surface slope S=" + slopeS);
        }
        double wForm = DUDLEY_WIDTH_COEFF_SI * StrictMath.sqrt(qForm);
        if (slopeS == 0.0) {
            return new ChannelSection(SectionStatus.FLAT, 0.0, qMeanM3s, qForm, wForm, 0, wForm, 0, wForm, 0, 0, 0);
        }

        double nManning = profile.manningN();
        double sqrtS = StrictMath.sqrt(slopeS);
        double sideM = TRAPEZOID_SIDE_SLOPE_M;
        double yMaxTrap = wForm / (4.0 * sideM);

        double qAtMaxTrap = manningDischargeForFixedTopWidth(yMaxTrap, wForm, sideM, nManning, sqrtS);
        SectionStatus status = meetsThreshold ? SectionStatus.NORMAL : SectionStatus.SMALL_CONTINUATION;
        double yForm;
        double bottomB;
        double chosenM;

        if (qAtMaxTrap >= qForm) {
            // 48-step bisection on [0, Wform/(4m)] with b(y) = Wform - 2*m*y
            double lo = 0.0;
            double hi = yMaxTrap;
            if (qForm == 0.0) {
                yForm = 0.0;
            } else if (qAtMaxTrap == qForm) {
                yForm = hi;
            } else {
                for (int it = 0; it < 48; it++) {
                    double mid = 0.5 * (lo + hi);
                    double qMid = manningDischargeForFixedTopWidth(mid, wForm, sideM, nManning, sqrtS);
                    if (qMid < qForm) lo = mid;
                    else hi = mid;
                }
                yForm = 0.5 * (lo + hi);
            }
            chosenM = sideM;
            bottomB = wForm - 2.0 * chosenM * yForm;
        } else {
            // Rectangular fallback: m = 0, b = Wform on [0, 128 m]
            double qMaxRect = manningDischargeFixedBottom(128.0, wForm, 0.0, nManning, sqrtS);
            if (qMaxRect < qForm) {
                return new ChannelSection(SectionStatus.INVALID_SECTION, slopeS, qMeanM3s, qForm, wForm, 0, 0, 0, 0, 0, 0, 0);
            }
            status = SectionStatus.RECT_PROXY;
            chosenM = 0.0;
            bottomB = wForm;
            double lo = 0.0;
            double hi = 128.0;
            if (qMaxRect == qForm) {
                yForm = 128.0;
            } else {
                for (int it = 0; it < 48; it++) {
                    double mid = 0.5 * (lo + hi);
                    double qMid = manningDischargeFixedBottom(mid, bottomB, 0.0, nManning, sqrtS);
                    if (qMid < qForm) lo = mid;
                    else hi = mid;
                }
                yForm = 0.5 * (lo + hi);
            }
        }

        // Fix bottomB and chosenM; solve Q(yMean) = Qmean on [0, yForm] with 48 bisections
        double yMean;
        if (qMeanM3s <= 0.0) {
            yMean = 0.0;
        } else if (qMeanM3s >= qForm) {
            yMean = yForm;
        } else {
            double lo = 0.0;
            double hi = yForm;
            for (int it = 0; it < 48; it++) {
                double mid = 0.5 * (lo + hi);
                double qMid = manningDischargeFixedBottom(mid, bottomB, chosenM, nManning, sqrtS);
                if (qMid < qMeanM3s) lo = mid;
                else hi = mid;
            }
            yMean = 0.5 * (lo + hi);
        }

        double wMean = bottomB + 2.0 * chosenM * yMean;
        double areaForm = yForm * (bottomB + chosenM * yForm);
        double pWetForm = bottomB + 2.0 * yForm * StrictMath.sqrt(1.0 + chosenM * chosenM);
        double rForm = areaForm / pWetForm;
        double tau = EbGeology.FRESHWATER_DENSITY_KG_M3 * EbGeology.GRAVITY * rForm * slopeS;
        double froude = areaForm > 0.0
            ? (qForm / areaForm) / StrictMath.sqrt(EbGeology.GRAVITY * (areaForm / wForm))
            : 0.0;

        if (slopeS > 0.05 || froude >= 1.0 || yForm > 128.0) {
            status = SectionStatus.OUTSIDE_NORMAL;
        }

        return new ChannelSection(
            status,
            EbCoords.canonicalZero(slopeS),
            EbCoords.canonicalZero(qMeanM3s),
            EbCoords.canonicalZero(qForm),
            EbCoords.canonicalZero(wForm),
            EbCoords.canonicalZero(yForm),
            EbCoords.canonicalZero(bottomB),
            EbCoords.canonicalZero(chosenM),
            EbCoords.canonicalZero(wMean),
            EbCoords.canonicalZero(yMean),
            EbCoords.canonicalZero(tau),
            EbCoords.canonicalZero(froude)
        );
    }

    private static double manningDischargeForFixedTopWidth(
            double y, double wTop, double mSide, double nManning, double sqrtS
    ) {
        if (y <= 0.0) return 0.0;
        double b = wTop - 2.0 * mSide * y;
        return manningDischargeFixedBottom(y, b, mSide, nManning, sqrtS);
    }

    private static double manningDischargeFixedBottom(
            double y, double b, double mSide, double nManning, double sqrtS
    ) {
        if (y <= 0.0) return 0.0;
        double area = y * (b + mSide * y);
        double pWet = b + 2.0 * y * StrictMath.sqrt(1.0 + mSide * mSide);
        double r = area / pWet;
        return (1.0 / nManning) * area * StrictMath.pow(r, 2.0 / 3.0) * sqrtS;
    }

    /** Single 1000-yr SPACE channel sediment transport step per hydrology/SPECIFICATION.md §4. */
    public static SpaceStepResult executeSpaceChannelStep(
            EbProfile profile,
            double sInSolidM3,
            double qFormM3s,
            double wFormM,
            double shearTauPa,
            double regolithHM,
            double d50M,
            BedrockType bedrockType,
            double distanceToLowerContactTbM
    ) {
        double delta = EbCoords.HYDRO_DELTA_M;
        double areaCell = EbCoords.HYDRO_AREA_M2;
        double phi = profile.regolithPorosity();
        double oneMinusPhi = 1.0 - phi;

        double areaChannel = wFormM * delta;
        if (areaChannel > areaCell) {
            return new SpaceStepResult(0, 0, 0, sInSolidM3, 0, regolithHM, false, false, true);
        }

        double chi = StrictMath.exp(-regolithHM / SPACE_H_STAR_M);
        boolean saturated = false;
        boolean cohesionUnknown = false;

        double mSolid = 0.0;
        if (regolithHM > 0.0) {
            if (d50M < MIN_NONCOHESIVE_D50_M) {
                cohesionUnknown = true;
            } else {
                double tauS = SHIELDS_CRITICAL
                    * (EbGeology.SOLID_DENSITY_KG_M3 - EbGeology.FRESHWATER_DENSITY_KG_M3)
                    * EbGeology.GRAVITY * d50M;
                double rawDepthM = SPACE_KS_SEDIMENT * StrictMath.max(0.0, shearTauPa - tauS) * (1.0 - chi) * SPACE_EPOCH_YEARS;
                if (rawDepthM >= SPACE_MAX_STEP_EROSION_M) saturated = true;
                double dReg = StrictMath.min(regolithHM, StrictMath.min(rawDepthM, SPACE_MAX_STEP_EROSION_M));
                mSolid = oneMinusPhi * areaChannel * dReg;
            }
        }

        double bSolid = 0.0;
        if (bedrockType != null) {
            double kb = BEDROCK_KB[bedrockType.id()];
            double tauB = BEDROCK_TAUB_PA[bedrockType.id()];
            double rawRockM = kb * StrictMath.max(0.0, shearTauPa - tauB) * chi * SPACE_EPOCH_YEARS;
            if (rawRockM >= SPACE_MAX_STEP_EROSION_M) saturated = true;
            double tbLim = Double.isInfinite(distanceToLowerContactTbM)
                ? SPACE_MAX_STEP_EROSION_M
                : StrictMath.min(distanceToLowerContactTbM, SPACE_MAX_STEP_EROSION_M);
            double dRock = StrictMath.min(rawRockM, tbLim);
            bSolid = areaChannel * dRock;
        }

        double eTot = mSolid + bSolid;
        return routeSpaceReach(sInSolidM3, eTot, mSolid, bSolid, qFormM3s, wFormM, regolithHM, phi, saturated, cohesionUnknown);
    }

    /** Analytical exponential reach solution dS/dx = E/Delta - (ve*Wform/Qform)*S per hydrology/SPECIFICATION.md §4. */
    public static SpaceStepResult routeSpaceReach(
            double sInSolidM3,
            double eTotalSolidM3,
            double mRegolithSolidM3,
            double bBedrockSolidM3,
            double qFormM3s,
            double wFormM,
            double regolithHM,
            double porosityPhi,
            boolean saturated,
            boolean cohesionUnknown
    ) {
        double alpha = qFormM3s > 0.0 ? (SPACE_VE_MPS * wFormM * EbCoords.HYDRO_DELTA_M) / qFormM3s : 0.0;
        double pTrap = -StrictMath.expm1(-alpha);
        double pOverAlpha = alpha == 0.0 ? 1.0 : (pTrap / alpha);
        double sOut = (1.0 - pTrap) * sInSolidM3 + eTotalSolidM3 * pOverAlpha;
        double dDep = (sInSolidM3 + eTotalSolidM3) - sOut;

        double oneMinusPhi = 1.0 - porosityPhi;
        double area = EbCoords.HYDRO_AREA_M2;
        double deltaZ = (((dDep - mRegolithSolidM3) / oneMinusPhi) - bBedrockSolidM3) / area;
        double hPrime = regolithHM + (dDep - mRegolithSolidM3) / (oneMinusPhi * area);

        return new SpaceStepResult(
            EbCoords.canonicalZero(mRegolithSolidM3),
            EbCoords.canonicalZero(bBedrockSolidM3),
            EbCoords.canonicalZero(dDep),
            EbCoords.canonicalZero(sOut),
            EbCoords.canonicalZero(deltaZ),
            EbCoords.canonicalZero(hPrime),
            saturated,
            cohesionUnknown,
            false
        );
    }

    /** Well-mixed lake or nearshore sea box sediment retention per hydrology/SPECIFICATION.md §4. */
    public static double computeBoxRetentionFraction(double areaBoxM2, double qBoxM3s) {
        if (areaBoxM2 <= 0.0) return 0.0;
        if (qBoxM3s <= 0.0) return 1.0;
        double vA = SPACE_VBOX_MPS * areaBoxM2;
        return EbCoords.canonicalZero(vA / (qBoxM3s + vA));
    }

    /**
     * Full component water balance, hydraulic sections, 1000-yr SPACE epoch, and topological rollback guard
     * per hydrology/ALGORITHM.md §4-5.
     */
    public static ComponentHydrologyResult solveComponent(
            EbProfile profile,
            TopologyGraph graph0,
            int[][] d4Neighbors,
            double[][] externalDryMaxH,
            boolean[] hasMarineNeighbor,
            List<BoundaryExit> exits,
            boolean[] glacierMask,
            boolean[] protectedFromFluvial,
            double[] rRunoffM,
            double[] pWaterM,
            double[] eLakeEvapM,
            double[] vReturnM3Yr,
            double[] regolithHM,
            double[] d50M,
            BedrockType[] bedrockTypes,
            double[] distanceToLowerContactTbM,
            List<PortImport> portImports
    ) {
        int n = graph0.cellCount;
        int nodeCount = graph0.nodeCount;
        double area = EbCoords.HYDRO_AREA_M2;

        // 1. Accumulate upstream water & topographic drainage area in high-to-low topological order
        double[] nodeInflowWater = new double[nodeCount];
        double[] nodeATopo = new double[nodeCount];
        double[] nodeVOut = new double[nodeCount];
        double[] nodeQMean = new double[nodeCount];
        double[] nodeQForm = new double[nodeCount];
        boolean[] nodeHasUpstreamChannel = new boolean[nodeCount];
        LakeSolution[] nodeLakes = new LakeSolution[nodeCount];

        double[] cellWetFrac = new double[n];
        double[] cellLakeStage = new double[n];
        Arrays.fill(cellLakeStage, Double.NaN);
        int[] cellLakeNodeId = new int[n];
        Arrays.fill(cellLakeNodeId, -1);

        for (int u = 0; u < nodeCount; u++) {
            nodeATopo[u] = graph0.nodeMembers[u].length * area;
        }

        double totalImportedWater = 0.0;
        if (portImports != null) {
            for (PortImport imp : portImports) {
                int u = graph0.nodeOfCell[imp.targetLocalIdx()];
                nodeInflowWater[u] += imp.vOutM3Yr();
                nodeATopo[u] += imp.aTopoM2();
                totalImportedWater += imp.vOutM3Yr();
            }
        }

        // Gather inflows per receiver in canonical ascending donor node ID order (hydrology/ALGORITHM.md §2.5)
        @SuppressWarnings("unchecked")
        List<Integer>[] donorsOfNode = new List[nodeCount];
        for (int u = 0; u < nodeCount; u++) {
            int rec = graph0.nodeReceiverNode[u];
            if (rec >= 0) {
                if (donorsOfNode[rec] == null) donorsOfNode[rec] = new ArrayList<>(4);
                donorsOfNode[rec].add(u); // u iterates 0..nodeCount-1 in canonical ascending ID order!
            }
        }

        for (int u : graph0.topoOrderHighToLow) {
            double inflow = nodeInflowWater[u];
            double aTopo = nodeATopo[u];
            boolean upstreamChan = false;
            if (donorsOfNode[u] != null) {
                for (int donor : donorsOfNode[u]) {
                    inflow += nodeVOut[donor];
                    aTopo += nodeATopo[donor];
                    if (nodeHasUpstreamChannel[donor] && nodeVOut[donor] > 0.0) {
                        upstreamChan = true;
                    }
                }
            }
            nodeATopo[u] = EbCoords.canonicalZero(aTopo);

            if (graph0.nodeIsBowl[u]) {
                int[] members = graph0.nodeMembers[u];
                double vRetBowl = 0.0;
                for (int c : members) {
                    if (!glacierMask[c]) {
                        vRetBowl += vReturnM3Yr[c];
                    }
                }
                LakeSolution lake = solveLakeBasin(
                    graph0.nodeF[u], inflow + vRetBowl, members,
                    graph0.globalX, graph0.globalZ, graph0.hElev,
                    glacierMask, rRunoffM, pWaterM, eLakeEvapM, d4Neighbors
                );
                nodeLakes[u] = lake;
                nodeVOut[u] = lake.vOutM3Yr();
                for (int k = 0; k < members.length; k++) {
                    int c = members[k];
                    double wf = lake.memberWetFraction()[k];
                    cellWetFrac[c] = wf;
                    if (wf > 0.0 && !lake.dry()) {
                        cellLakeStage[c] = lake.lakeStageM();
                        cellLakeNodeId[c] = u;
                    }
                }
            } else {
                int c = graph0.nodeMembers[u][0];
                double jLocal = glacierMask[c]
                    ? (area * pWaterM[c])
                    : (area * rRunoffM[c] + vReturnM3Yr[c]);
                nodeVOut[u] = EbCoords.canonicalZero(inflow + jLocal);
            }

            double qMean = nodeVOut[u] / EbCoords.YEAR_SECONDS;
            double qForm = profile.qFormMultiplier() * qMean;
            nodeQMean[u] = EbCoords.canonicalZero(qMean);
            nodeQForm[u] = EbCoords.canonicalZero(qForm);
            boolean qualifies = (aTopo >= profile.channelMinAreaM2() && qForm >= profile.channelMinQformM3s())
                || (upstreamChan && nodeVOut[u] > 0.0);
            nodeHasUpstreamChannel[u] = qualifies;
        }

        // Independent water balance check from local cell inputs
        double wLand = 0.0;
        double wetLoss = 0.0;
        for (int i = 0; i < n; i++) {
            if (glacierMask[i]) {
                wLand += area * pWaterM[i];
            } else {
                double f = cellWetFrac[i];
                wLand += area * ((1.0 - f) * rRunoffM[i] + f * pWaterM[i]) + vReturnM3Yr[i];
                wetLoss += area * f * eLakeEvapM[i];
            }
        }
        double vSea = 0.0;
        double vVirtual = 0.0;
        double vPortOut = 0.0;
        for (int u = 0; u < nodeCount; u++) {
            ExitKind ek = graph0.nodeExitKind[u];
            if (ek == ExitKind.MARINE) vSea += nodeVOut[u];
            else if (ek == ExitKind.VIRTUAL) vVirtual += nodeVOut[u];
            else if (ek == ExitKind.PORT) vPortOut += nodeVOut[u];
        }
        double epsWater = (wLand + totalImportedWater) - wetLoss - vSea - vVirtual - vPortOut;

        // 2. Compute channel sections on epoch-0 water surfaces Z
        ChannelSection[] sections0 = computeNodeSections(profile, graph0, graph0.hElev, nodeLakes, nodeATopo, nodeQMean, nodeHasUpstreamChannel);

        // 3. 1000-yr SPACE fluvial sediment pass & post-epoch topological rollback guard
        double[] nodeSOut = new double[nodeCount];
        double[] deltaZ = new double[n];
        double[] hPrimeReg = regolithHM.clone();
        boolean lakeInfillExceeded = false;
        boolean unresolvedChannelWidth = false;

        double totEroded = 0.0;
        double totDepChannel = 0.0;
        double totLakeTrap = 0.0;
        double totSeaNear = 0.0;
        double totOpenSea = 0.0;
        double totVirtSed = 0.0;
        double totImportSed = 0.0;

        double[] portSedInByNode = new double[nodeCount];
        if (portImports != null) {
            for (PortImport imp : portImports) {
                int u = graph0.nodeOfCell[imp.targetLocalIdx()];
                portSedInByNode[u] += imp.sOutSolidM3();
                totImportSed += imp.sOutSolidM3();
            }
        }

        for (int u : graph0.topoOrderHighToLow) {
            double sIn = portSedInByNode[u];
            if (donorsOfNode[u] != null) {
                for (int donor : donorsOfNode[u]) {
                    sIn += nodeSOut[donor];
                }
            }

            if (graph0.nodeIsBowl[u]) {
                LakeSolution lake = nodeLakes[u];
                double qBox = lake.vOutM3Yr() / EbCoords.YEAR_SECONDS;
                double beta = computeBoxRetentionFraction(lake.wetAreaM2(), qBox);
                if (!lake.spilling()) {
                    beta = 1.0; // Terminal bowl retains all incoming sediment even if dry
                } else if (lake.wetAreaM2() == 0.0) {
                    beta = 0.0; // Ice/zero-area proxy passes sediment through
                }
                double uLake = beta * sIn;
                double sOut = sIn - uLake;
                if (uLake > 0.0 && (uLake / (1.0 - profile.regolithPorosity())) > 0.10 * lake.vStoreM3()) {
                    lakeInfillExceeded = true;
                }
                nodeSOut[u] = sOut;
                totLakeTrap += uLake;
            } else {
                int c = graph0.nodeMembers[u][0];
                ChannelSection sec = sections0[u];
                boolean canErode = !protectedFromFluvial[c]
                    && !glacierMask[c]
                    && !graph0.depressionD[c]
                    && (sec.status() == SectionStatus.NORMAL
                        || sec.status() == SectionStatus.SMALL_CONTINUATION
                        || sec.status() == SectionStatus.RECT_PROXY)
                    && graph0.nodeExitKind[u] != ExitKind.VIRTUAL;

                if (canErode) {
                    SpaceStepResult step = executeSpaceChannelStep(
                        profile, sIn, sec.qFormM3s(), sec.wFormM(), sec.shearTauPa(),
                        regolithHM[c], d50M[c], bedrockTypes[c], distanceToLowerContactTbM[c]
                    );
                    if (step.unresolvedWidth()) {
                        unresolvedChannelWidth = true;
                        nodeSOut[u] = sIn;
                    } else {
                        nodeSOut[u] = step.sOutSolidM3();
                        deltaZ[c] = step.deltaZM();
                        hPrimeReg[c] = step.newRegolithHM();
                        totEroded += (step.mRegolithSolidM3() + step.bBedrockSolidM3());
                        totDepChannel += step.dDepositedSolidM3();
                    }
                } else {
                    nodeSOut[u] = sIn;
                }
            }

            ExitKind ek = graph0.nodeExitKind[u];
            if (ek == ExitKind.MARINE) {
                double aBox = area / 4.0;
                double betaSea = computeBoxRetentionFraction(aBox, nodeQMean[u]);
                double uSea = betaSea * nodeSOut[u];
                totSeaNear += uSea;
                totOpenSea += (nodeSOut[u] - uSea);
            } else if (ek == ExitKind.VIRTUAL || ek == ExitKind.PORT) {
                totVirtSed += nodeSOut[u];
            }
        }

        double epsSed = (totEroded + totImportSed)
            - totDepChannel - totLakeTrap - totSeaNear - totOpenSea - totVirtSed;

        double[] h1Candidate = new double[n];
        boolean anyDeltaZ = false;
        for (int i = 0; i < n; i++) {
            h1Candidate[i] = EbCoords.canonicalFinite(graph0.hElev[i] + deltaZ[i], "H[1]");
            if (deltaZ[i] != 0.0) anyDeltaZ = true;
        }

        // Post-epoch topological guard (CONTRACTS.md §4.5 & hydrology/ALGORITHM.md §4)
        boolean accepted = true;
        String rejectReason = "NONE";
        ChannelSection[] finalSections = sections0;

        if (lakeInfillExceeded) {
            accepted = false;
            rejectReason = "LAKE_INFILL";
        } else if (unresolvedChannelWidth) {
            accepted = false;
            rejectReason = "UNRESOLVED_WIDTH";
        } else if (anyDeltaZ) {
            String guardFailure = checkPostEpochTopologicalGuard(
                profile, graph0, h1Candidate, hPrimeReg, d4Neighbors, externalDryMaxH,
                hasMarineNeighbor, exits, nodeLakes, nodeATopo, nodeQMean, nodeHasUpstreamChannel, sections0
            );
            if (guardFailure != null) {
                accepted = false;
                rejectReason = guardFailure;
            } else {
                finalSections = computeNodeSections(
                    profile, graph0, h1Candidate, nodeLakes, nodeATopo, nodeQMean, nodeHasUpstreamChannel
                );
            }
        }

        double[] hDisplay = accepted ? h1Candidate : graph0.hElev.clone();
        double[] finalReg = accepted ? hPrimeReg : regolithHM.clone();

        // 4. Map node-level hydraulics & partial-bowl reverse-BFS paths onto individual 512 m cells
        int[] cellReceiver = new int[n];
        Arrays.fill(cellReceiver, -1);
        long[] cellDstX = new long[n];
        long[] cellDstZ = new long[n];
        ExitKind[] cellExit = new ExitKind[n];
        Arrays.fill(cellExit, ExitKind.NONE);
        double[] cellQMean = new double[n];
        double[] cellWMean = new double[n];
        double[] cellYMean = new double[n];
        double[] cellBottomB = new double[n];
        double[] cellSideM = new double[n];
        double[] cellSurfZ = new double[n];
        boolean[] cellDiagOnly = new boolean[n];

        for (int i = 0; i < n; i++) {
            cellSurfZ[i] = !Double.isNaN(cellLakeStage[i]) ? cellLakeStage[i] : hDisplay[i];
        }

        // Map outgoing edge of each supernode to its chosen outgoing source cell
        for (int u = 0; u < nodeCount; u++) {
            if (graph0.nodeIsBowl[u]) {
                LakeSolution lake = nodeLakes[u];
                if (!lake.spilling() || lake.vOutM3Yr() <= 0.0) {
                    continue; // Terminal lake has NO outgoing active edge
                }
            } else if (nodeVOut[u] <= 0.0) {
                continue;
            }

            int srcCell = graph0.nodeOutSrcCell[u];
            ExitKind ek = graph0.nodeExitKind[u];
            cellExit[srcCell] = ek;
            cellDstX[srcCell] = graph0.nodeOutDstX[u];
            cellDstZ[srcCell] = graph0.nodeOutDstZ[u];

            if (ek == ExitKind.INTERNAL) {
                int dstNode = graph0.nodeReceiverNode[u];
                // Find exact D4 neighbor cell matching (outDstX, outDstZ)
                for (int d = 0; d < 4; d++) {
                    int nb = d4Neighbors[srcCell][d];
                    if (nb >= 0 && graph0.globalX[nb] == cellDstX[srcCell] && graph0.globalZ[nb] == cellDstZ[srcCell]) {
                        cellReceiver[srcCell] = nb;
                        break;
                    }
                }
            }

            ChannelSection sec = finalSections[u];
            cellQMean[srcCell] = nodeQMean[u];
            cellWMean[srcCell] = sec.wMeanM();
            cellYMean[srcCell] = sec.yMeanM();
            cellBottomB[srcCell] = sec.bottomWidthBM();
            cellSideM[srcCell] = sec.sideSlopeM();
        }

        // Partial-bowl reverse D4 BFS from wet cells (f > 0) across dry cells of the bowl (hydrology/ALGORITHM.md §5)
        boolean[] partialBowlFailedNode = new boolean[nodeCount];
        for (int u = 0; u < nodeCount; u++) {
            if (!graph0.nodeIsBowl[u]) continue;
            LakeSolution lake = nodeLakes[u];
            int[] members = graph0.nodeMembers[u];
            int wetCells = 0;
            for (double wf : lake.memberWetFraction()) {
                if (wf > 0.0) wetCells++;
            }
            if (wetCells == 0 || wetCells == members.length) continue;

            // Reverse BFS inside members of u starting from wet cells (f > 0)
            int mLen = members.length;
            int[] distToWet = new int[mLen];
            Arrays.fill(distToWet, -1);
            int[] nextStepCell = new int[mLen];
            Arrays.fill(nextStepCell, -1);
            ArrayDeque<Integer> q = new ArrayDeque<>();
            for (int k = 0; k < mLen; k++) {
                if (lake.memberWetFraction()[k] > 0.0) {
                    distToWet[k] = 0;
                    q.addLast(k);
                }
            }

            while (!q.isEmpty()) {
                int curK = q.removeFirst();
                int curC = members[curK];
                double downElev = lake.memberWetFraction()[curK] > 0.0 ? lake.lakeStageM() : hDisplay[curC];
                int nextDist = distToWet[curK] + 1;

                for (int d = 0; d < 4; d++) {
                    int nb = d4Neighbors[curC][d];
                    if (nb < 0 || graph0.nodeOfCell[nb] != u || glacierMask[nb]) continue;
                    int nbK = -1;
                    for (int s = 0; s < mLen; s++) {
                        if (members[s] == nb) { nbK = s; break; }
                    }
                    if (nbK < 0 || lake.memberWetFraction()[nbK] > 0.0) continue;
                    if (hDisplay[nb] < downElev) continue; // Reverse step must go to non-lower elevation

                    if (distToWet[nbK] < 0) {
                        distToWet[nbK] = nextDist;
                        nextStepCell[nbK] = curC;
                        q.addLast(nbK);
                    } else if (distToWet[nbK] == nextDist) {
                        int prevTarget = nextStepCell[nbK];
                        if (EbCoords.compareLex(graph0.globalX[curC], graph0.globalZ[curC],
                                graph0.globalX[prevTarget], graph0.globalZ[prevTarget]) < 0) {
                            nextStepCell[nbK] = curC;
                        }
                    }
                }
            }

            // Check if any dry cell of u receiving external tributary inflow lacks a path to wet cells
            for (int uDonor = 0; uDonor < nodeCount; uDonor++) {
                if (graph0.nodeReceiverNode[uDonor] != u || nodeVOut[uDonor] <= 0.0) continue;
                int srcC = graph0.nodeOutSrcCell[uDonor];
                int entryC = cellReceiver[srcC];
                if (entryC < 0) continue;
                int entryK = -1;
                for (int s = 0; s < mLen; s++) {
                    if (members[s] == entryC) { entryK = s; break; }
                }
                if (entryK >= 0 && lake.memberWetFraction()[entryK] == 0.0 && distToWet[entryK] < 0) {
                    partialBowlFailedNode[u] = true;
                }
            }
        }

        // Propagate DIAGNOSTIC_ONLY across connected active network components if VIRTUAL / SPLIT_POOL / CUT_BOWL / OCEAN_CAP
        markDiagnosticOnlyNetworks(
            graph0, nodeVOut, nodeLakes, sections0, partialBowlFailedNode, cellDiagOnly
        );

        return new ComponentHydrologyResult(
            graph0,
            h1Candidate,
            hDisplay,
            finalReg,
            accepted,
            rejectReason,
            nodeATopo,
            nodeVOut,
            nodeQMean,
            nodeQForm,
            nodeLakes,
            finalSections,
            cellWetFrac,
            cellLakeStage,
            cellLakeNodeId,
            cellReceiver,
            cellDstX,
            cellDstZ,
            cellExit,
            cellQMean,
            cellWMean,
            cellYMean,
            cellBottomB,
            cellSideM,
            cellSurfZ,
            cellDiagOnly,
            EbCoords.canonicalZero(wLand),
            EbCoords.canonicalZero(totalImportedWater),
            EbCoords.canonicalZero(wetLoss),
            EbCoords.canonicalZero(vSea),
            EbCoords.canonicalZero(vVirtual),
            EbCoords.canonicalZero(vPortOut),
            EbCoords.canonicalZero(epsWater),
            EbCoords.canonicalZero(totEroded),
            EbCoords.canonicalZero(totDepChannel),
            EbCoords.canonicalZero(totLakeTrap),
            EbCoords.canonicalZero(totSeaNear),
            EbCoords.canonicalZero(totOpenSea),
            EbCoords.canonicalZero(totVirtSed),
            EbCoords.canonicalZero(epsSed)
        );
    }

    private static ChannelSection[] computeNodeSections(
            EbProfile profile,
            TopologyGraph graph,
            double[] hSurface,
            LakeSolution[] nodeLakes,
            double[] nodeATopo,
            double[] nodeQMean,
            boolean[] nodeHasUpstreamChannel
    ) {
        int nodeCount = graph.nodeCount;
        ChannelSection[] out = new ChannelSection[nodeCount];
        for (int u = 0; u < nodeCount; u++) {
            double qMean = nodeQMean[u];
            if (qMean <= 0.0) {
                out[u] = new ChannelSection(SectionStatus.SUBTHRESHOLD, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0);
                continue;
            }
            double zUp;
            if (graph.nodeIsBowl[u]) {
                zUp = nodeLakes[u].lakeStageM();
            } else {
                zUp = hSurface[graph.nodeMembers[u][0]];
            }

            double zDown;
            ExitKind ek = graph.nodeExitKind[u];
            if (ek == ExitKind.MARINE) {
                zDown = 0.0;
            } else if (ek == ExitKind.VIRTUAL || ek == ExitKind.PORT) {
                zDown = StrictMath.min(zUp, graph.nodeOutStage[u]);
            } else {
                int v = graph.nodeReceiverNode[u];
                if (graph.nodeIsBowl[v] && !nodeLakes[v].dry()) {
                    zDown = nodeLakes[v].lakeStageM();
                } else {
                    // Specific entry cell inside v
                    long dstX = graph.nodeOutDstX[u];
                    long dstZ = graph.nodeOutDstZ[u];
                    int dstCell = graph.nodeMembers[v][0];
                    for (int c : graph.nodeMembers[v]) {
                        if (graph.globalX[c] == dstX && graph.globalZ[c] == dstZ) {
                            dstCell = c;
                            break;
                        }
                    }
                    zDown = hSurface[dstCell];
                }
            }

            double slope = (zUp - zDown) / EbCoords.HYDRO_DELTA_M;
            if (slope < 0.0) {
                out[u] = new ChannelSection(SectionStatus.INVALID_SECTION, slope, qMean,
                    profile.qFormMultiplier() * qMean, 0, 0, 0, 0, 0, 0, 0, 0);
            } else {
                out[u] = solveChannelSection(profile, nodeATopo[u], qMean, slope, nodeHasUpstreamChannel[u]);
            }
        }
        return out;
    }

    /**
     * Strict topological & discrete invariant comparison between H[0] and H[1] per CONTRACTS.md §4.5 & hydrology/ALGORITHM.md §4.
     * Returns null if all invariants hold, or a concise reason code if any invariant changed.
     */
    public static String checkPostEpochTopologicalGuard(
            EbProfile profile,
            TopologyGraph g0,
            double[] h1,
            double[] regolith1,
            int[][] d4Neighbors,
            double[][] externalDryMaxH,
            boolean[] hasMarineNeighbor,
            List<BoundaryExit> exits,
            LakeSolution[] nodeLakes0,
            double[] nodeATopo,
            double[] nodeQMean,
            boolean[] nodeHasUpstreamChannel,
            ChannelSection[] sections0
    ) {
        for (int i = 0; i < g0.cellCount; i++) {
            if (regolith1[i] < 0.0) return "NEGATIVE_REGOLITH";
            if ((g0.hElev[i] < 0.0) != (h1[i] < 0.0)) return "SIGN_CHANGE_BELOW_SEA";
        }

        TopologyGraph g1 = buildTopologyGraph(
            g0.globalX, g0.globalZ, h1, d4Neighbors, externalDryMaxH, hasMarineNeighbor, exits
        );

        for (int i = 0; i < g0.cellCount; i++) {
            if (g0.depressionD[i] != g1.depressionD[i]) return "DEPRESSION_MASK_CHANGED";
            if (g0.cellRank[i] != g1.cellRank[i]) return "PLATEAU_RANK_CHANGED";
            if (g0.cutBowlCell[i] != g1.cutBowlCell[i] || g0.oceanCapCell[i] != g1.oceanCapCell[i]) {
                return "BOUNDARY_HAZARD_CHANGED";
            }
        }

        if (g0.nodeCount != g1.nodeCount) return "SUPERNODE_COUNT_CHANGED";
        for (int u = 0; u < g0.nodeCount; u++) {
            if (g0.nodeIsBowl[u] != g1.nodeIsBowl[u]) return "BOWL_FLAG_CHANGED";
            if (!Arrays.equals(g0.nodeMembers[u], g1.nodeMembers[u])) return "BOWL_MEMBERS_CHANGED";
            if (g0.nodeIsBowl[u] && Double.doubleToRawLongBits(g0.nodeF[u]) != Double.doubleToRawLongBits(g1.nodeF[u])) {
                return "BOWL_SPILL_CHANGED";
            }
            if (g0.nodeExitKind[u] != g1.nodeExitKind[u]
                    || g0.nodeReceiverNode[u] != g1.nodeReceiverNode[u]
                    || g0.nodeOutSrcCell[u] != g1.nodeOutSrcCell[u]
                    || g0.nodeOutDstX[u] != g1.nodeOutDstX[u]
                    || g0.nodeOutDstZ[u] != g1.nodeOutDstZ[u]) {
                return "RECEIVER_OR_EDGE_CHANGED";
            }
        }

        ChannelSection[] sections1 = computeNodeSections(
            profile, g1, h1, nodeLakes0, nodeATopo, nodeQMean, nodeHasUpstreamChannel
        );
        for (int u = 0; u < g0.nodeCount; u++) {
            ChannelSection s0 = sections0[u];
            ChannelSection s1 = sections1[u];
            if (s1.slopeS() < 0.0 || Double.compare(StrictMath.signum(s0.slopeS()), StrictMath.signum(s1.slopeS())) != 0) {
                return "DROP_SIGN_CHANGED";
            }
            boolean valid0 = s0.status() == SectionStatus.NORMAL
                || s0.status() == SectionStatus.SMALL_CONTINUATION
                || s0.status() == SectionStatus.RECT_PROXY;
            boolean valid1 = s1.status() == SectionStatus.NORMAL
                || s1.status() == SectionStatus.SMALL_CONTINUATION
                || s1.status() == SectionStatus.RECT_PROXY;
            if (valid0 != valid1) return "SECTION_VALIDITY_CHANGED";
        }
        return null;
    }

    private static void markDiagnosticOnlyNetworks(
            TopologyGraph g0,
            double[] nodeVOut,
            LakeSolution[] nodeLakes,
            ChannelSection[] sections,
            boolean[] partialBowlFailed,
            boolean[] cellDiagOnly
    ) {
        int nodeCount = g0.nodeCount;
        // Build undirected adjacency over active positive-flow edges (stopping at zero-spill terminal lakes)
        @SuppressWarnings("unchecked")
        List<Integer>[] adj = new List[nodeCount];
        boolean[] nodeBad = new boolean[nodeCount];

        for (int u = 0; u < nodeCount; u++) {
            if (g0.nodeIsBowl[u]) {
                LakeSolution lake = nodeLakes[u];
                if (lake.splitPool() || lake.iceProxy() || partialBowlFailed[u]) {
                    nodeBad[u] = true;
                }
                for (int c : g0.nodeMembers[u]) {
                    if (g0.cutBowlCell[c] || g0.oceanCapCell[c]) nodeBad[u] = true;
                }
                if (!lake.spilling() || lake.vOutM3Yr() <= 0.0) {
                    continue;
                }
            } else {
                int c = g0.nodeMembers[u][0];
                if (g0.oceanCapCell[c]) nodeBad[u] = true;
                if (nodeVOut[u] <= 0.0) continue;
            }

            if (g0.nodeExitKind[u] == ExitKind.VIRTUAL && nodeVOut[u] > 0.0) {
                nodeBad[u] = true;
            }
            if (sections[u].status() == SectionStatus.INVALID_SECTION) {
                nodeBad[u] = true;
            }

            int v = g0.nodeReceiverNode[u];
            if (v >= 0) {
                if (adj[u] == null) adj[u] = new ArrayList<>(4);
                if (adj[v] == null) adj[v] = new ArrayList<>(4);
                adj[u].add(v);
                adj[v].add(u);
            }
        }

        boolean[] visited = new boolean[nodeCount];
        ArrayDeque<Integer> q = new ArrayDeque<>();
        List<Integer> compNodes = new ArrayList<>();

        for (int u = 0; u < nodeCount; u++) {
            if (visited[u]) continue;
            visited[u] = true;
            compNodes.clear();
            q.addLast(u);
            boolean anyBad = false;
            while (!q.isEmpty()) {
                int cur = q.removeFirst();
                compNodes.add(cur);
                if (nodeBad[cur]) anyBad = true;
                if (adj[cur] != null) {
                    for (int nb : adj[cur]) {
                        if (!visited[nb]) {
                            visited[nb] = true;
                            q.addLast(nb);
                        }
                    }
                }
            }
            if (anyBad) {
                for (int badNode : compNodes) {
                    for (int c : g0.nodeMembers[badNode]) {
                        cellDiagOnly[c] = true;
                    }
                }
            }
        }
    }

    /** Indexed binary min-heap keyed lexicographically by (F, globalX, globalZ) with O(log N) decreaseKey. */
    private static final class IndexedMinHeap {
        private final int[] heap;
        private final int[] posInHeap;
        private final double[] keys;
        private final long[] gx;
        private final long[] gz;
        private int size = 0;

        IndexedMinHeap(int capacity, long[] gx, long[] gz) {
            this.heap = new int[capacity];
            this.posInHeap = new int[capacity];
            Arrays.fill(this.posInHeap, -1);
            this.keys = new double[capacity];
            this.gx = gx;
            this.gz = gz;
        }

        boolean isEmpty() {
            return size == 0;
        }

        void insertOrDecrease(int cellIdx, double newKey) {
            keys[cellIdx] = newKey;
            int pos = posInHeap[cellIdx];
            if (pos < 0) {
                pos = size++;
                heap[pos] = cellIdx;
                posInHeap[cellIdx] = pos;
            }
            siftUp(pos);
        }

        int extractMin() {
            int minCell = heap[0];
            posInHeap[minCell] = -1;
            size--;
            if (size > 0) {
                int lastCell = heap[size];
                heap[0] = lastCell;
                posInHeap[lastCell] = 0;
                siftDown(0);
            }
            return minCell;
        }

        private void siftUp(int pos) {
            int cell = heap[pos];
            while (pos > 0) {
                int parent = (pos - 1) >>> 1;
                int pCell = heap[parent];
                if (lessThan(cell, pCell)) {
                    heap[pos] = pCell;
                    posInHeap[pCell] = pos;
                    pos = parent;
                } else {
                    break;
                }
            }
            heap[pos] = cell;
            posInHeap[cell] = pos;
        }

        private void siftDown(int pos) {
            int cell = heap[pos];
            int half = size >>> 1;
            while (pos < half) {
                int left = (pos << 1) + 1;
                int right = left + 1;
                int smallest = left;
                if (right < size && lessThan(heap[right], heap[left])) {
                    smallest = right;
                }
                int sCell = heap[smallest];
                if (lessThan(sCell, cell)) {
                    heap[pos] = sCell;
                    posInHeap[sCell] = pos;
                    pos = smallest;
                } else {
                    break;
                }
            }
            heap[pos] = cell;
            posInHeap[cell] = pos;
        }

        private boolean lessThan(int a, int b) {
            int ck = Double.compare(keys[a], keys[b]);
            if (ck != 0) return ck < 0;
            return EbCoords.compareLex(gx[a], gz[a], gx[b], gz[b]) < 0;
        }
    }
}
