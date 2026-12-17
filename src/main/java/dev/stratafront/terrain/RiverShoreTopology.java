package dev.stratafront.terrain;

import java.util.concurrent.atomic.AtomicReferenceArray;

final class RiverShoreTopology {
    private static final int[] DX = new int[]{0, 1, 1, 1, 0, -1, -1, -1};
    private static final int[] DZ = new int[]{-1, -1, 0, 1, 1, 1, 0, -1};
    private static final boolean[] SIMPLE = new boolean[256];
    private final AtomicReferenceArray<RiverShoreTopology.Entry> cache = new AtomicReferenceArray<>(4096);
    private final RiverShoreTopology.Read read;

    RiverShoreTopology(RiverShoreTopology.Read read) {
        this.read = read;
    }

    static boolean simple(int mask) {
        return SIMPLE[mask & 0xFF];
    }

    private static int phase(int x, int z) {
        return x & 1 | (z & 1) << 1;
    }

    private static int slot(int x, int z) {
        return x & 63 | (z & 63) << 6;
    }

    private RiverShoreTopology.Entry query(int x, int z) {
        int i = slot(x, z);
        RiverShoreTopology.Entry e = this.cache.get(i);
        if (e == null || e.x() != x || e.z() != z) {
            e = new RiverShoreTopology.Entry(x, z, this.read.value(x, z), 0);
            this.cache.set(i, e);
        }

        return e;
    }

    boolean permit(int x, int z, int head) {
        int i = slot(x, z);
        RiverShoreTopology.Entry known = this.cache.get(i);
        if (known != null && known.x() == x && known.z() == z && known.value() == -head && known.decision() != 0) {
            return known.decision() > 0;
        }

        int now = phase(x, z);
        int mask = 0;
        boolean sameGrade = true;

        for (int j = 0; j < 8; j++) {
            int u = x + DX[j];
            int v = z + DZ[j];
            RiverShoreTopology.Entry e = this.query(u, v);
            int value = e.value();
            if (value != 0 && (value >= 0 || phase(u, v) >= now || !this.permit(u, v, -value))) {
                if (Math.abs(value) != head) {
                    if ((j & 1) == 0) {
                        sameGrade = false;
                        break;
                    }
                } else {
                    mask |= 1 << j;
                }
            }
        }

        boolean ok = sameGrade && simple(mask);
        this.cache.set(i, new RiverShoreTopology.Entry(x, z, -head, ok ? 1 : -1));
        return ok;
    }

    static {
        for (int mask = 0; mask < 256; mask++) {
            int incident = mask & 85;
            if (incident != 0) {
                int path = Integer.lowestOneBit(incident);

                for (int j = 0; j < 7; j++) {
                    path = mask & (path | path << 1 | path >>> 1 | path << 7 | path >>> 7);
                }

                SIMPLE[mask] = (path & incident) == incident;
            }
        }
    }

    private record Entry(int x, int z, int value, int decision) {
    }

    static final class Proposal {
        int head;
        int oldDepth;
        int targetDepth;
    }

    @FunctionalInterface
    interface Read {
        int value(int var1, int var2);
    }
}
