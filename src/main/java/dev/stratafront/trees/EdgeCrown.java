package dev.stratafront.trees;

import java.lang.ref.WeakReference;
import java.util.concurrent.atomic.AtomicReferenceArray;

/** Horizontal offset of a template's upper foliage from its trunk foot, before placement. */
record EdgeCrown(double x, double z) {
    private static final double MIN_EDGE = 0.30;
    private static final double MIN_GRADIENT = 0.0007; // at least ~1.7% cover difference across 24 blocks
    private static final double MIN_LEAN = 0.55;
    private static final long TURN_SALT = 0x786ba4923cf80de1L;
    private static final EdgeCrown CENTERED = new EdgeCrown(0, 0);

    // Templates are immutable shared arrays. A collision or collection can only cause a re-measurement;
    // do not extend the lifetime of shapes evicted from ForestDecorator's bounded cache.
    private record Entry(WeakReference<TreeShapes.Voxel[]> shape, EdgeCrown crown) {}
    private static final AtomicReferenceArray<Entry> CACHE = new AtomicReferenceArray<>(1024);

    static EdgeCrown of(TreeShapes.Voxel[] shape) {
        int slot = System.identityHashCode(shape) & (CACHE.length() - 1);
        var cached = CACHE.get(slot);
        if (cached != null && cached.shape.refersTo(shape)) return cached.crown;
        var crown = measure(shape);
        CACHE.set(slot, new Entry(new WeakReference<>(shape), crown));
        return crown;
    }

    private static EdgeCrown measure(TreeShapes.Voxel[] shape) {
        int low = Integer.MAX_VALUE, high = Integer.MIN_VALUE;
        int bases = 0, baseX = 0, baseZ = 0;
        for (var v : shape) {
            if (v.material() == TreeShapes.Material.LEAVES) {
                low = Math.min(low, v.y());
                high = Math.max(high, v.y());
            } else if (v.y() == 0 && !v.isRoot() && v.material() != TreeShapes.Material.ROOT) {
                bases++;
                baseX += v.x();
                baseZ += v.z();
            }
        }
        if (bases == 0 || low > high) return CENTERED;
        int leaves = 0, leafX = 0, leafZ = 0;
        for (var v : shape) {
            if (v.material() == TreeShapes.Material.LEAVES && 2 * v.y() >= low + high) {
                leaves++;
                leafX += v.x();
                leafZ += v.z();
            }
        }
        // Multi-block trunks need their actual base centre (e.g. +0.5,+0.5), not the lattice pivot.
        return new EdgeCrown((double) leafX / leaves - (double) baseX / bases,
                             (double) leafZ / leaves - (double) baseZ / bases);
    }

    /** dx,dz are the per-block cover increases already sampled by ForestGrowth; light is opposite. */
    static int rotation(TreeShapes.Voxel[] shape, int original, long random, double edge, double dx, double dz) {
        if (edge < MIN_EDGE || dx * dx + dz * dz < MIN_GRADIENT * MIN_GRADIENT) return original;
        // Keep a quarter of candidate trees wild, without drawing from the placement RNG.
        if ((TreeShapes.mix(random ^ TURN_SALT) & 3L) == 0) return original;
        var crown = of(shape);
        if (crown.x * crown.x + crown.z * crown.z < MIN_LEAN * MIN_LEAN) return original;

        // Start from the old quarter turn so exact ties don't cause gratuitous rotations.
        int best = original;
        double score = Double.NEGATIVE_INFINITY;
        for (int i = 0; i < 4; i++) {
            int turn = (original + i) & 3;
            double dot = switch (turn) {
                case 0 -> -crown.x * dx - crown.z * dz;
                case 1 ->  crown.z * dx - crown.x * dz;
                case 2 ->  crown.x * dx + crown.z * dz;
                default -> -crown.z * dx + crown.x * dz;
            };
            if (dot > score) {
                best = turn;
                score = dot;
            }
        }
        return best;
    }

    /**
     * Combines forest-edge light-seeking orientation with leeward prevailing-wind alignment
     * on exposed coastal headlands (V03), while keeping at least 25% of candidate trees wild
     * and leaving symmetric or sheltered templates untouched.
     */
    static int rotation(TreeShapes.Voxel[] shape, int original, long random, double edge, double dx, double dz,
                        double headland, double windX, double windZ) {
        double windLenSq = windX * windX + windZ * windZ;
        if (headland < 0.25 || windLenSq < 1e-6) {
            return rotation(shape, original, random, edge, dx, dz);
        }
        // Keep a quarter of candidate trees wild, without drawing from the placement RNG.
        if ((TreeShapes.mix(random ^ TURN_SALT) & 3L) == 0) return original;
        var crown = of(shape);
        if (crown.x * crown.x + crown.z * crown.z < MIN_LEAN * MIN_LEAN) return original;

        double targetX = 0.0;
        double targetZ = 0.0;
        double gradSq = dx * dx + dz * dz;
        if (edge >= MIN_EDGE && gradSq >= MIN_GRADIENT * MIN_GRADIENT) {
            double invGrad = 1.0 / Math.sqrt(gradSq);
            double edgeWeight = Math.clamp(edge, 0.0, 1.0);
            targetX += (-dx * invGrad) * edgeWeight;
            targetZ += (-dz * invGrad) * edgeWeight;
        }
        double windWeight = 1.45 * smoother(0.25, 0.72, headland);
        if (windWeight > 0.0) {
            double invWind = 1.0 / Math.sqrt(windLenSq);
            targetX += (windX * invWind) * windWeight;
            targetZ += (windZ * invWind) * windWeight;
        }
        if (targetX * targetX + targetZ * targetZ < 1e-9) return original;

        // Start from the old quarter turn so exact ties don't cause gratuitous rotations.
        int best = original;
        double score = Double.NEGATIVE_INFINITY;
        for (int i = 0; i < 4; i++) {
            int turn = (original + i) & 3;
            double dot = switch (turn) {
                case 0 ->  crown.x * targetX + crown.z * targetZ;
                case 1 -> -crown.z * targetX + crown.x * targetZ;
                case 2 -> -crown.x * targetX - crown.z * targetZ;
                default -> crown.z * targetX - crown.x * targetZ;
            };
            if (dot > score) {
                best = turn;
                score = dot;
            }
        }
        return best;
    }

    /**
     * Strictly aligns an asymmetric template's crown lean along {@code (targetX, targetZ)} without
     * the 25% wild-skip used on ordinary forest edges (used for riverbank willows and wind-flagged krummholz).
     */
    static int alignRotation(TreeShapes.Voxel[] shape, int original, double targetX, double targetZ) {
        if (targetX * targetX + targetZ * targetZ < 1e-9) {
            return original & 3;
        }
        var crown = of(shape);
        if (crown.x * crown.x + crown.z * crown.z < 1e-6) {
            return original & 3;
        }
        int best = original & 3;
        double score = Double.NEGATIVE_INFINITY;
        for (int i = 0; i < 4; i++) {
            int turn = (original + i) & 3;
            double dot = switch (turn) {
                case 0 ->  crown.x * targetX + crown.z * targetZ;
                case 1 -> -crown.z * targetX + crown.x * targetZ;
                case 2 -> -crown.x * targetX - crown.z * targetZ;
                default -> crown.z * targetX - crown.x * targetZ;
            };
            if (dot > score) {
                best = turn;
                score = dot;
            }
        }
        return best;
    }

    private static double smoother(double edge0, double edge1, double value) {
        double t = Math.clamp((value - edge0) / (edge1 - edge0), 0.0, 1.0);
        return t * t * (3.0 - 2.0 * t);
    }
}
