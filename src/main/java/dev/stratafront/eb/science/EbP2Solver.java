package dev.stratafront.eb.science;

import dev.stratafront.eb.core.EbCoords;
import dev.stratafront.eb.core.EbProfile;
import dev.stratafront.eb.science.EbGeology.BedrockType;
import dev.stratafront.eb.science.EbHydrology.BoundaryExit;
import dev.stratafront.eb.science.EbHydrology.ComponentHydrologyResult;
import dev.stratafront.eb.science.EbHydrology.ExitKind;
import dev.stratafront.eb.science.EbHydrology.PortImport;
import dev.stratafront.eb.science.EbHydrology.TopologyGraph;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * EB-S1 Hydrology Extension P2 (hydrology/ALGORITHM.md §6):
 * Depth-bounded (K <= 2) acyclic inter-domain dry saddle port coupling (Class 2 -> Class 1 -> Class 0 -> Ocean).
 *
 * <p>Guarantees zero cycles via strict integer class ordering (2 -> 1 -> 0), exact order-independence
 * regardless of owner query order, and single-count port transfer of (A_topo, Vout, S_out).</p>
 */
public final class EbP2Solver {

    /** Minimal domain input required to couple a collection of dry components under B0 or P2. */
    public record MultiDomainComponentInput(
            int domainId,
            long[] globalX,
            long[] globalZ,
            double[] hElev,
            boolean[] glacierMask,
            boolean[] protectedFromFluvial,
            double[] rRunoffM,
            double[] pWaterM,
            double[] eLakeEvapM,
            double[] vReturnM3Yr,
            double[] regolithHM,
            double[] d50M,
            BedrockType[] bedrockTypes,
            double[] distanceToLowerContactTbM
    ) {}

    /** Coupled P2 (or B0) multi-domain solution across an ensemble of neighboring components. */
    public record CoupledMultiDomainResult(
            int[] p2Class, // 0, 1, 2, or -1 (virtual fallback)
            BoundaryExit[] chosenPortOrVirtualExit,
            ComponentHydrologyResult[] results
    ) {}

    private EbP2Solver() {}

    /**
     * Solves a set of dry land components on a shared coordinate space (with marine cells given by marineCoords)
     * in either B0 (isolated) or P2 (depth <= 2 dry port DAG) mode.
     *
     * <p>Result for every component is strictly independent of the order in which components are supplied or queried.</p>
     */
    public static CoupledMultiDomainResult solveCoupledDomains(
            EbProfile profile,
            List<MultiDomainComponentInput> components,
            Map<Long, Boolean> marineCellLookup // key = packCoord(gx, gz) -> true if OceanFine
    ) {
        int domCount = components.size();
        // Index every dry cell (gx, gz) -> (compIdx, localCellIdx)
        record CellRef(int compIdx, int localIdx) {}
        Map<Long, CellRef> cellDirectory = new HashMap<>();
        for (int c = 0; c < domCount; c++) {
            MultiDomainComponentInput comp = components.get(c);
            for (int i = 0; i < comp.hElev().length; i++) {
                cellDirectory.put(packCoord(comp.globalX()[i], comp.globalZ()[i]), new CellRef(c, i));
            }
        }

        final int[] dx4 = { -1, +1, 0, 0 };
        final int[] dz4 = { 0, 0, -1, +1 };

        int[][][] d4Internal = new int[domCount][][];
        double[][][] extDryMaxH = new double[domCount][][];
        boolean[][] hasMarine = new boolean[domCount][];
        @SuppressWarnings("unchecked")
        List<BoundaryExit>[] marineExits = new List[domCount];
        BoundaryExit[] bestVirtual = new BoundaryExit[domCount];

        for (int c = 0; c < domCount; c++) {
            MultiDomainComponentInput comp = components.get(c);
            int n = comp.hElev().length;
            d4Internal[c] = new int[n][4];
            extDryMaxH[c] = new double[n][4];
            hasMarine[c] = new boolean[n];
            marineExits[c] = new ArrayList<>();

            for (int i = 0; i < n; i++) {
                long gx = comp.globalX()[i];
                long gz = comp.globalZ()[i];
                for (int d = 0; d < 4; d++) {
                    long nx = gx + dx4[d];
                    long nz = gz + dz4[d];
                    long key = packCoord(nx, nz);
                    CellRef ref = cellDirectory.get(key);
                    if (ref != null && ref.compIdx() == c) {
                        d4Internal[c][i][d] = ref.localIdx();
                        extDryMaxH[c][i][d] = Double.NaN;
                    } else {
                        d4Internal[c][i][d] = -1;
                        if (Boolean.TRUE.equals(marineCellLookup.get(key))) {
                            hasMarine[c][i] = true;
                            extDryMaxH[c][i][d] = Double.NaN;
                            marineExits[c].add(new BoundaryExit(i, gx, gz, nx, nz, 0.0, ExitKind.MARINE));
                        } else if (ref != null) {
                            double hOther = components.get(ref.compIdx()).hElev()[ref.localIdx()];
                            double saddle = StrictMath.max(comp.hElev()[i], hOther);
                            extDryMaxH[c][i][d] = saddle;
                            if (bestVirtual[c] == null || compareVirtual(saddle, gx, gz, nx, nz, bestVirtual[c]) < 0) {
                                bestVirtual[c] = new BoundaryExit(i, gx, gz, nx, nz, saddle, ExitKind.VIRTUAL);
                            }
                        } else {
                            extDryMaxH[c][i][d] = Double.NaN;
                        }
                    }
                }
            }
        }

        int[] p2Class = new int[domCount];
        Arrays.fill(p2Class, -1);
        TopologyGraph[] topoGraphs = new TopologyGraph[domCount];
        @SuppressWarnings("unchecked")
        List<BoundaryExit>[] finalExits = new List[domCount];
        BoundaryExit[] chosenPortOrVirt = new BoundaryExit[domCount];
        int[] portTargetComp = new int[domCount];
        int[] portTargetLocalIdx = new int[domCount];
        Arrays.fill(portTargetComp, -1);
        Arrays.fill(portTargetLocalIdx, -1);

        boolean enableP2 = profile.hydrologyMode() == EbProfile.HydrologyMode.P2;

        // Step 1: Class 0 — all components with >= 1 marine exit
        for (int c = 0; c < domCount; c++) {
            if (!marineExits[c].isEmpty()) {
                p2Class[c] = 0;
                finalExits[c] = marineExits[c];
                MultiDomainComponentInput comp = components.get(c);
                topoGraphs[c] = EbHydrology.buildTopologyGraph(
                    comp.globalX(), comp.globalZ(), comp.hElev(),
                    d4Internal[c], extDryMaxH[c], hasMarine[c], finalExits[c]
                );
            }
        }

        // Step 2: Class 1 (draining into Class 0), then Class 2 (draining into Class 1)
        if (enableP2) {
            for (int targetClass = 0; targetClass <= 1; targetClass++) {
                int assignedClass = targetClass + 1;
                for (int c = 0; c < domCount; c++) {
                    if (p2Class[c] != -1) continue;
                    MultiDomainComponentInput comp = components.get(c);
                    int n = comp.hElev().length;

                    BoundaryExit bestPort = null;
                    int bestTargetC = -1;
                    int bestTargetJ = -1;
                    double bestHi = Double.POSITIVE_INFINITY;
                    double bestFj = Double.POSITIVE_INFINITY;

                    for (int i = 0; i < n; i++) {
                        if (comp.glacierMask()[i]) continue;
                        double hi = comp.hElev()[i];
                        long ix = comp.globalX()[i];
                        long iz = comp.globalZ()[i];

                        for (int d = 0; d < 4; d++) {
                            if (d4Internal[c][i][d] >= 0) continue;
                            long jx = ix + dx4[d];
                            long jz = iz + dz4[d];
                            CellRef ref = cellDirectory.get(packCoord(jx, jz));
                            if (ref == null) continue;
                            int nbComp = ref.compIdx();
                            if (p2Class[nbComp] != targetClass) continue;

                            int jLoc = ref.localIdx();
                            MultiDomainComponentInput targetInput = components.get(nbComp);
                            TopologyGraph targetGraph = topoGraphs[nbComp];
                            if (targetInput.glacierMask()[jLoc] || targetGraph.depressionD[jLoc]) continue;

                            double fj = targetGraph.spillF[jLoc];
                            if (!(hi > fj)) continue; // Strict H[i] > F[j] required by hydrology/ALGORITHM.md §6.2

                            boolean take = false;
                            if (bestPort == null) {
                                take = true;
                            } else {
                                int ch = Double.compare(hi, bestHi);
                                if (ch != 0) take = ch < 0;
                                else {
                                    int cf = Double.compare(fj, bestFj);
                                    if (cf != 0) take = cf < 0;
                                    else {
                                        int cIn = EbCoords.compareLex(ix, iz, bestPort.inGlobalX(), bestPort.inGlobalZ());
                                        if (cIn != 0) take = cIn < 0;
                                        else take = EbCoords.compareLex(jx, jz, bestPort.outGlobalX(), bestPort.outGlobalZ()) < 0;
                                    }
                                }
                            }
                            if (take) {
                                bestHi = hi;
                                bestFj = fj;
                                bestPort = new BoundaryExit(i, ix, iz, jx, jz, fj, ExitKind.PORT);
                                bestTargetC = nbComp;
                                bestTargetJ = jLoc;
                            }
                        }
                    }

                    if (bestPort != null) {
                        p2Class[c] = assignedClass;
                        chosenPortOrVirt[c] = bestPort;
                        finalExits[c] = List.of(bestPort);
                        portTargetComp[c] = bestTargetC;
                        portTargetLocalIdx[c] = bestTargetJ;
                        topoGraphs[c] = EbHydrology.buildTopologyGraph(
                            comp.globalX(), comp.globalZ(), comp.hElev(),
                            d4Internal[c], extDryMaxH[c], hasMarine[c], finalExits[c]
                        );
                    }
                }
            }
        }

        // Remaining unclassified components fall back to B0 VIRTUAL exit
        for (int c = 0; c < domCount; c++) {
            if (topoGraphs[c] != null) continue;
            if (bestVirtual[c] == null) {
                throw new IllegalStateException("NO_BOUNDARY for isolated component " + c);
            }
            chosenPortOrVirt[c] = bestVirtual[c];
            finalExits[c] = List.of(bestVirtual[c]);
            MultiDomainComponentInput comp = components.get(c);
            topoGraphs[c] = EbHydrology.buildTopologyGraph(
                comp.globalX(), comp.globalZ(), comp.hElev(),
                d4Internal[c], extDryMaxH[c], hasMarine[c], finalExits[c]
            );
        }

        // Step 3: Solve fluxes in strict class order: (-1 virtual), then 2 -> 1 -> 0
        ComponentHydrologyResult[] results = new ComponentHydrologyResult[domCount];
        @SuppressWarnings("unchecked")
        List<PortImport>[] importsForComp = new List[domCount];
        for (int c = 0; c < domCount; c++) {
            importsForComp[c] = new ArrayList<>();
        }

        int[] classSolveSequence = { -1, 2, 1, 0 };
        // Process donors in canonical ascending component minLex order so PortImports arrive in canonical order
        Integer[] canonicalCompOrder = new Integer[domCount];
        for (int c = 0; c < domCount; c++) canonicalCompOrder[c] = c;
        Arrays.sort(canonicalCompOrder, (a, b) -> {
            MultiDomainComponentInput ca = components.get(a);
            MultiDomainComponentInput cb = components.get(b);
            return EbCoords.compareLex(ca.globalX()[0], ca.globalZ()[0], cb.globalX()[0], cb.globalZ()[0]);
        });

        for (int cls : classSolveSequence) {
            for (int c : canonicalCompOrder) {
                if (p2Class[c] != cls) continue;
                MultiDomainComponentInput comp = components.get(c);
                ComponentHydrologyResult res = EbHydrology.solveComponent(
                    profile,
                    topoGraphs[c],
                    d4Internal[c],
                    extDryMaxH[c],
                    hasMarine[c],
                    finalExits[c],
                    comp.glacierMask(),
                    comp.protectedFromFluvial(),
                    comp.rRunoffM(),
                    comp.pWaterM(),
                    comp.eLakeEvapM(),
                    comp.vReturnM3Yr(),
                    comp.regolithHM(),
                    comp.d50M(),
                    comp.bedrockTypes(),
                    comp.distanceToLowerContactTbM(),
                    importsForComp[c]
                );
                results[c] = res;

                if (cls >= 1 && portTargetComp[c] >= 0) {
                    int outCell = chosenPortOrVirt[c].inLocalIdx();
                    int outNode = topoGraphs[c].nodeOfCell[outCell];
                    if (topoGraphs[c].nodeExitKind[outNode] == ExitKind.PORT) {
                        double vExport = res.nodeVOutM3Yr[outNode];
                        double aExport = res.nodeATopoM2[outNode];
                        double sExport = res.totalVirtualSolidM3;
                        importsForComp[portTargetComp[c]].add(
                            new PortImport(portTargetLocalIdx[c], aExport, vExport, sExport)
                        );
                    }
                }
            }
        }

        return new CoupledMultiDomainResult(p2Class, chosenPortOrVirt, results);
    }

    public static long packCoord(long x, long z) {
        return (x * 0x9E3779B97F4A7C15L) ^ Long.rotateLeft(z * 0xBF58476D1CE4E5B9L, 31) ^ (x << 32) ^ (z & 0xFFFFFFFFL);
    }

    private static int compareVirtual(double saddle, long inX, long inZ, long outX, long outZ, BoundaryExit other) {
        int cs = Double.compare(saddle, other.stageM());
        if (cs != 0) return cs;
        int cIn = EbCoords.compareLex(inX, inZ, other.inGlobalX(), other.inGlobalZ());
        if (cIn != 0) return cIn;
        return EbCoords.compareLex(outX, outZ, other.outGlobalX(), other.outGlobalZ());
    }
}
