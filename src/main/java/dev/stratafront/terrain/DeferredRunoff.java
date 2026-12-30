package dev.stratafront.terrain;

import java.util.Arrays;
import java.util.concurrent.atomic.AtomicIntegerArray;
import java.util.function.DoubleBinaryOperator;

final class DeferredRunoff {
    private static final int COMPLETE = -2;
    private final int side;
    private final double spacing;
    private final double originX;
    private final double originZ;
    private final double strength;
    private double[] gridX;
    private double[] gridZ;
    private double[] totals;
    private double[] baseFlow;
    private int[] first;
    private int[] sibling;
    private final float[] ratio;
    private volatile AtomicIntegerArray ready;
    private volatile boolean complete;
    private int remaining;
    private int[] work = new int[64];

    DeferredRunoff(
        int side,
        double spacing,
        double originX,
        double originZ,
        double strength,
        double[] gridX,
        double[] gridZ,
        int[] downstream,
        int[] order,
        int visited,
        double[] precipitation,
        double[] baseFlow
    ) {
        this.side = side;
        this.spacing = spacing;
        this.originX = originX;
        this.originZ = originZ;
        this.strength = strength;
        this.gridX = gridX;
        this.gridZ = gridZ;
        this.totals = precipitation;
        this.baseFlow = baseFlow;
        int n = side * side;
        this.first = new int[n];
        this.sibling = new int[n];
        this.ratio = new float[n];
        this.ready = new AtomicIntegerArray(n);
        this.remaining = n;
        Arrays.fill(this.first, -1);

        for (int k = 0; k < visited; k++) {
            int c = order[k];
            int to = downstream[c];
            if (to >= 0) {
                this.sibling[c] = this.first[to];
                this.first[to] = c;
            }
        }
    }

    float[] corners(double x, double z, DoubleBinaryOperator moisture) {
        if (this.complete) {
            return this.ratio;
        }
        AtomicIntegerArray r = this.ready;
        if (r == null) {
            // Volatile load of null ready synchronizes-with fill()'s volatile store after complete=true and all ratio[] writes.
            return this.ratio;
        }
        if (this.side == 1) {
            if (r.getAcquire(0) == 0) {
                this.prepare(0, moisture);
            }
            return this.ratio;
        }

        int i = Math.clamp((int)Math.floor(x / this.spacing), 0, this.side - 2);
        int j = Math.clamp((int)Math.floor(z / this.spacing), 0, this.side - 2);
        int corner = i + j * this.side;
        if (r.getAcquire(corner) == 0
            || r.getAcquire(corner + 1) == 0
            || r.getAcquire(corner + this.side) == 0
            || r.getAcquire(corner + this.side + 1) == 0) {
            this.prepare(corner, moisture);
        }

        return this.ratio;
    }

    private synchronized void prepare(int corner, DoubleBinaryOperator moisture) {
        if (this.complete) {
            return;
        }
        this.fill(corner, moisture);
        if (this.side > 1 && !this.complete) {
            this.fill(corner + 1, moisture);
            if (!this.complete) {
                this.fill(corner + this.side, moisture);
            }
            if (!this.complete) {
                this.fill(corner + this.side + 1, moisture);
            }
        }
        if (!this.complete && this.work.length > 4096) {
            this.work = new int[64];
        }
    }

    private void fill(int root, DoubleBinaryOperator moisture) {
        if (this.first[root] != COMPLETE) {
            AtomicIntegerArray r = this.ready;
            this.work[0] = root;
            int count = 1;

            while (count > 0) {
                int c = this.work[count - 1];
                int child = this.first[c];

                while (child >= 0 && this.first[child] == COMPLETE) {
                    child = this.sibling[child];
                }

                if (child >= 0) {
                    if (count >= this.totals.length) {
                        throw new IllegalStateException("Cyclic drainage graph");
                    }

                    if (count == this.work.length) {
                        this.work = Arrays.copyOf(this.work, count << 1);
                    }

                    this.work[count++] = child;
                } else {
                    double m = moisture.applyAsDouble(this.originX + this.gridX[c], this.originZ + this.gridZ[c]);
                    double flow = this.totals[c] * Drainage.orographicPrecipFactor(m, this.strength);

                    for (int n = this.first[c]; n >= 0; n = this.sibling[n]) {
                        flow += this.totals[n];
                    }

                    this.totals[c] = flow;
                    this.ratio[c] = Drainage.runoffRatio(flow, this.baseFlow[c]);
                    this.first[c] = COMPLETE;
                    r.setRelease(c, 1);
                    if (--this.remaining == 0) {
                        this.gridX = null;
                        this.gridZ = null;
                        this.totals = null;
                        this.baseFlow = null;
                        this.first = null;
                        this.sibling = null;
                        this.work = null;
                        this.complete = true;
                        this.ready = null;
                        return;
                    }
                    count--;
                }
            }
        }
    }
}
