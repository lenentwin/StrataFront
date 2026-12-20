package dev.stratafront.terrain;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

/**
 * Immutable directed acyclic hydrology graph representing the unified v3+ drainage network
 * of an island catchment: headwaters, lakes, confluences, bifurcations, sea mouths, and
 * justified endorheic sinks connected by mass-balanced channels.
 *
 * <p>Single source of truth consumed by probes, Atlas inspection, and regression tests.</p>
 */
public record HydrologyGraph(
    long worldSeed,
    int cellX,
    int cellZ,
    double scale,
    List<Node> nodes,
    List<Edge> edges
) {
    public static final HydrologyGraph EMPTY = new HydrologyGraph(0L, 0, 0, 1.0, List.of(), List.of());

    public HydrologyGraph {
        nodes = List.copyOf(nodes);
        edges = List.copyOf(edges);
    }

    public enum NodeKind {
        HEADWATER,
        LAKE,
        CONFLUENCE,
        BIFURCATION,
        MOUTH,
        ENDORHEIC
    }

    public enum EdgeKind {
        MAIN,
        TRIBUTARY,
        DISTRIBUTARY,
        MINI_CHANNEL
    }

    public record Node(
        int id,
        NodeKind kind,
        double sampleX,
        double sampleZ,
        double waterY,
        double localGainQ,
        double lossQ,
        double inflowQ,
        double outflowQ,
        long stableKey
    ) {
    }

    public record Edge(
        int id,
        EdgeKind kind,
        int fromNode,
        int toNode,
        double dischargeQ,
        double widthStartBlocks,
        double widthEndBlocks,
        double depthStartBlocks,
        double depthEndBlocks,
        double waterStartY,
        double waterEndY,
        double lengthBlocks,
        long stableKey
    ) {
    }

    public record ValidationReport(
        boolean acyclic,
        int cycleCount,
        int deadEndCount,
        int uphillEdgeCount,
        int disconnectedEdgeCount,
        double maxBalanceError,
        double maxBalanceRelError,
        int balanceViolations,
        int nodeCount,
        int edgeCount
    ) {
        public boolean ok() {
            return acyclic
                && deadEndCount == 0
                && uphillEdgeCount == 0
                && disconnectedEdgeCount == 0
                && balanceViolations == 0;
        }
    }

    /**
     * Validates DAG invariants on positive-flow edges: acyclicity (Kahn topological sort),
     * endpoint validity, monotonic non-increasing water surface, absence of unjustified dead-ends,
     * and nodal discharge mass balance within {@code absTol + relTol * max(1, inflow + localGain)}.
     */
    public ValidationReport validate(double absTol, double relTol) {
        int n = nodes.size();
        int m = edges.size();
        int[] inDeg = new int[n];
        int[] outDeg = new int[n];
        double[] edgeInQ = new double[n];
        double[] edgeOutQ = new double[n];
        List<List<Integer>> adj = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            adj.add(new ArrayList<>());
        }

        int uphill = 0;
        int disconnected = 0;
        for (Edge e : edges) {
            if (e.fromNode < 0 || e.fromNode >= n || e.toNode < 0 || e.toNode >= n || e.fromNode == e.toNode) {
                disconnected++;
                continue;
            }
            if (e.waterEndY > e.waterStartY + 1.0e-3) {
                uphill++;
            }
            if (e.dischargeQ > 0.0) {
                adj.get(e.fromNode).add(e.toNode);
                inDeg[e.toNode]++;
                outDeg[e.fromNode]++;
                edgeOutQ[e.fromNode] += e.dischargeQ;
                edgeInQ[e.toNode] += e.dischargeQ;
            }
        }

        // Kahn topological sort detects any cycle containing positive-flow edges.
        ArrayDeque<Integer> q = new ArrayDeque<>();
        int[] rem = inDeg.clone();
        for (int i = 0; i < n; i++) {
            if (rem[i] == 0) {
                q.add(i);
            }
        }
        int sorted = 0;
        while (!q.isEmpty()) {
            int u = q.removeFirst();
            sorted++;
            for (int v : adj.get(u)) {
                if (--rem[v] == 0) {
                    q.addLast(v);
                }
            }
        }
        int cycleNodes = n - sorted;
        boolean acyclic = cycleNodes == 0;

        int deadEnds = 0;
        double maxAbsErr = 0.0;
        double maxRelErr = 0.0;
        int balanceViolations = 0;
        for (int i = 0; i < n; i++) {
            Node node = nodes.get(i);
            boolean sinkAllowed = node.kind == NodeKind.MOUTH || node.kind == NodeKind.ENDORHEIC;
            if (!sinkAllowed && node.kind != NodeKind.LAKE && outDeg[i] == 0) {
                deadEnds++;
            }
            if (node.kind == NodeKind.CONFLUENCE || node.kind == NodeKind.BIFURCATION) {
                double expectedOut = Math.max(0.0, edgeInQ[i] + node.localGainQ - node.lossQ);
                double err = Math.abs(expectedOut - edgeOutQ[i]);
                double denom = Math.max(1.0, edgeInQ[i] + node.localGainQ);
                double rel = err / denom;
                if (err > maxAbsErr) maxAbsErr = err;
                if (rel > maxRelErr) maxRelErr = rel;
                if (err > absTol && rel > relTol) {
                    balanceViolations++;
                }
            }
        }

        return new ValidationReport(acyclic, cycleNodes, deadEnds, uphill, disconnected, maxAbsErr, maxRelErr, balanceViolations, n, m);
    }
}
