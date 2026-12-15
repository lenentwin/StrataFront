package dev.stratafront.terrain;

import java.util.Optional;
import java.util.function.BooleanSupplier;

import static dev.stratafront.terrain.BiomeKind.*;

/** Refine only near the coastline. No chunk loads or access to the live level. */
public final class CliffSearch {
    private static final int STEP = 96;
    /** Matches {@code StrataHeightBypass.SAFE_HORIZONTAL_LIMIT} without coupling terrain to Minecraft classes. */
    private static final long SAFE_HORIZONTAL_LIMIT = 8_000_000L;

    private CliffSearch() {}

    public record Hit(int x, int y, int z, BiomeKind biome) {}

    private static boolean withinHorizontalLimit(long x, long z) {
        return x > -SAFE_HORIZONTAL_LIMIT && x < SAFE_HORIZONTAL_LIMIT
            && z > -SAFE_HORIZONTAL_LIMIT && z < SAFE_HORIZONTAL_LIMIT;
    }

    public static Optional<Hit> find(TerrainEngine terrain, int x, int z, int radius, BooleanSupplier cancelled) {
        var settings = terrain.settings();
        if (radius < 0 || settings.option(WorldOption.COASTAL_PLATEAU_MAX) < 1
                || (settings.rule(SEA_CLIFFS).weight() == 0 && settings.rule(WHITE_CLIFFS).weight() == 0))
            return Optional.empty();
        if ((long) x - radius >= SAFE_HORIZONTAL_LIMIT || (long) x + radius <= -SAFE_HORIZONTAL_LIMIT
                || (long) z - radius >= SAFE_HORIZONTAL_LIMIT || (long) z + radius <= -SAFE_HORIZONTAL_LIMIT)
            return Optional.empty();
        int reach = Math.ceilDiv(radius, STEP);
        double limit = (double) radius * radius;
        Hit best = null;
        for (int ring = 0; ring <= reach && ring * STEP - STEP / 2 <= Math.sqrt(limit); ring++) {
            for (int j = -ring; j <= ring; j++) {
                int stride = Math.abs(j) == ring ? 1 : 2 * ring;
                for (int i = -ring; i <= ring; i += stride) {
                    if (cancelled.getAsBoolean()) return Optional.empty();
                    long lcx = (long) x + (long) i * STEP;
                    long lcz = (long) z + (long) j * STEP;
                    if (!withinHorizontalLimit(lcx, lcz)) continue;
                    int cx = (int) lcx, cz = (int) lcz;
                    double inland = terrain.inlandAt(cx, cz);
                    if (inland < -0.05 || inland > 0.1) continue;
                    // Sample 8-block strips across the coarse cell. Preserve the old center sample.
                    for (int dz = -48; dz < 48; dz += 8) {
                        if (cancelled.getAsBoolean()) return Optional.empty();
                        for (int dx = -48; dx < 48; dx += 8) {
                            long lpx = (long) cx + dx, lpz = (long) cz + dz;
                            if (!withinHorizontalLimit(lpx, lpz)) continue;
                            int px = (int) lpx, pz = (int) lpz;
                            double d2 = (double) (px - x) * (px - x) + (double) (pz - z) * (pz - z);
                            if (d2 > limit) continue;
                            double depth = terrain.inlandAt(px, pz);
                            if (depth < -0.004 || depth > 0.085 || terrain.coastalCliffDropAt(px, pz) < 1) continue;
                            var col = terrain.sample(px, pz);
                            if (col.biome() == WHITE_CLIFFS || col.biome() == SEA_CLIFFS) {
                                best = new Hit(px, col.height(), pz, col.biome());
                                limit = d2;
                            }
                        }
                    }
                }
            }
        }
        if (best == null) return Optional.empty();
        int bx = best.x, bz = best.z;
        for (int dz = -7; dz <= 7; dz++) {
            if (cancelled.getAsBoolean()) return Optional.empty();
            for (int dx = -7; dx <= 7; dx++) {
                long lpx = (long) bx + dx, lpz = (long) bz + dz;
                if (!withinHorizontalLimit(lpx, lpz)) continue;
                int px = (int) lpx, pz = (int) lpz;
                double d2 = (double) (px - x) * (px - x) + (double) (pz - z) * (pz - z);
                if (d2 >= limit) continue;
                var col = terrain.sample(px, pz);
                if (col.biome() == WHITE_CLIFFS || col.biome() == SEA_CLIFFS) {
                    best = new Hit(px, col.height(), pz, col.biome());
                    limit = d2;
                }
            }
        }
        return Optional.of(best);
    }
}
