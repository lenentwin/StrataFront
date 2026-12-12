package dev.stratafront.terrain;

import java.util.Optional;
import java.util.function.BooleanSupplier;

import static dev.stratafront.terrain.BiomeKind.*;

/** Refine only near the coastline. No chunk loads or access to the live level. */
public final class CliffSearch {
    private static final int STEP = 96;

    private CliffSearch() {}

    public record Hit(int x, int y, int z, BiomeKind biome) {}

    public static Optional<Hit> find(TerrainEngine terrain, int x, int z, int radius, BooleanSupplier cancelled) {
        var settings = terrain.settings();
        if (settings.option(WorldOption.COASTAL_PLATEAU_MAX) < 1
                || (settings.rule(SEA_CLIFFS).weight() == 0 && settings.rule(WHITE_CLIFFS).weight() == 0))
            return Optional.empty();
        int reach = Math.ceilDiv(radius, STEP);
        double limit = (double) radius * radius;
        Hit best = null;
        for (int ring = 0; ring <= reach && ring * STEP - STEP / 2 <= Math.sqrt(limit); ring++) {
            for (int j = -ring; j <= ring; j++) {
                int stride = Math.abs(j) == ring ? 1 : 2 * ring;
                for (int i = -ring; i <= ring; i += stride) {
                    if (cancelled.getAsBoolean()) return Optional.empty();
                    int cx = x + i * STEP, cz = z + j * STEP;
                    double inland = terrain.inlandAt(cx, cz);
                    if (inland < -0.05 || inland > 0.1) continue;
                    // Sample 8-block strips across the coarse cell. Preserve the old center sample.
                    for (int dz = -48; dz < 48; dz += 8) {
                        if (cancelled.getAsBoolean()) return Optional.empty();
                        for (int dx = -48; dx < 48; dx += 8) {
                            int px = cx + dx, pz = cz + dz;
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
                int px = bx + dx, pz = bz + dz;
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
