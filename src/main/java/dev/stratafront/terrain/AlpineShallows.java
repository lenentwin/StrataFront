package dev.stratafront.terrain;

import dev.stratafront.terrain.MountainWaterfalls.Site;

import static dev.stratafront.terrain.TerrainNoise.simplex;
import static dev.stratafront.terrain.TerrainNoise.smooth;

/** Seeded bathymetry inside the existing mountain-lake outlines. No neighbor/chunk reads. */
public final class AlpineShallows {
    public enum Sediment { NATURAL, MOSSY_COBBLE, ANDESITE, TUFF, CLAY, GLACIAL_SILT }

    /** Depth zero denotes a point outside the basin, not a dry island. */
    public record Profile(int originalDepth, int depth, Sediment sediment) {
        public boolean changed() { return depth != originalDepth; }
    }

    private static final Profile OUTSIDE = new Profile(0, 0, Sediment.NATURAL);

    private AlpineShallows() {}

    /** Original warped shoreline, also used to locate the outer rim and canyon walls. */
    public static double distance(Site s, boolean upper, int x, int z) {
        long bits = s.bits();
        if (upper) {
            double warp = simplex(bits + 41L, x, z, 15.0) * 3.4 + simplex(bits + 43L, x, z, 6.5) * 1.3;
            return Math.hypot(x - s.upperX(), z - s.upperZ()) + warp;
        }
        double warp = simplex(bits + 42L, x, z, 18.0) * 4.2 + simplex(bits + 44L, x, z, 7.5) * 1.6;
        return Math.hypot(x - s.lowerX(), z - s.lowerZ()) + warp;
    }

    public static Profile sample(Site s, boolean upper, int x, int z) {
        return sample(s, upper, x, z, distance(s, upper, x, z), true);
    }

    /** Reuse the decorator's existing contour sample. Never lower or dry out a water column. */
    public static Profile sample(Site s, boolean upper, int x, int z, double distance, boolean enabled) {
        double radius = upper ? s.upperRadius() : s.lowerRadius();
        if (distance > radius) return OUTSIDE;
        double relX = x - s.lipX(), relZ = z - s.lipZ();
        double along = relX * s.dirX() + relZ * s.dirZ();
        double across = Math.abs(relZ * s.dirX() - relX * s.dirZ());
        if (upper ? across <= s.fallHalfWidth() + 0.6 && along >= -radius * 0.35 && along <= 1.8
                  : along < 0.4) return OUTSIDE;

        double fraction = Math.max(0.0, 1.0 - distance / radius);
        int original = (upper ? 4 : 5) + (int) Math.round(fraction * (upper ? 6.5 : 7.5));
        double inset = radius - distance;
        if (!enabled || inset >= radius * 0.4) return unchanged(original);

        // Stay clear of the outlet, curtain, plunge and grotto. The tunnel bends
        // inside its whole reserved corridor, not just along its nominal axis.
        double shelter;
        if (upper) {
            double outlet = Math.max(across - s.fallHalfWidth() - 7, -along - 15);
            shelter = smooth(3, 10, -along) * smooth(0, 6, outlet);
        } else {
            double dx = x - (s.lowerX() + s.caveDirX() * (radius - 6));
            double dz = z - (s.lowerZ() + s.caveDirZ() * (radius - 6));
            double caveAlong = dx * s.caveDirX() + dz * s.caveDirZ();
            double caveAcross = Math.abs(dz * s.caveDirX() - dx * s.caveDirZ());
            double mouth = Math.max(caveAcross - s.caveRadius() - 14, -8 - caveAlong);
            shelter = smooth(10, 22, along) * smooth(0, 6, mouth);
        }
        if (shelter <= 0) return unchanged(original);

        // Break the shelf into coves, then taper both ends and the lakeward edge.
        long salt = s.bits() ^ (upper ? 0x1dec9e5bf3L : 0x7f45a1d6e3L);
        double cove = simplex(salt, x, z, 42) * 0.70 + simplex(salt + 1, x, z, 21) * 0.30;
        double strength = shelter * smooth(-0.34, 0.17, cove);
        if (strength <= 0) return unchanged(original);
        double width = Math.min(radius * 0.4, (upper ? 9.5 : 11.5) + simplex(salt + 2, x, z, 22) * 2.4);
        int lift = (int) Math.round((original - 1) * strength * (1.0 - smooth(0, width, inset)));
        if (lift == 0) return unchanged(original);
        int depth = original - lift;

        // Coherent patches of water-worn stone giving way to clay. Non-falling
        // materials avoid gravel/sand updates beside the flooded cave system.
        double silt = simplex(salt + 3, x, z, 15) * 0.75 + simplex(salt + 4, x, z, 6) * 0.25
            + (depth - 2) * 0.07;
        Sediment surface;
        if (s.upperWaterY() >= 185 && silt > 0.14) {
            surface = Sediment.GLACIAL_SILT;
        } else {
            surface = silt < -0.30 ? Sediment.MOSSY_COBBLE : silt < 0.02 ? Sediment.ANDESITE
                : silt < 0.33 ? Sediment.TUFF : Sediment.CLAY;
        }
        return new Profile(original, depth, surface);
    }

    private static Profile unchanged(int depth) {
        return new Profile(depth, depth, Sediment.NATURAL);
    }
}
