package dev.stratafront.world;

import dev.stratafront.terrain.TerrainNoise;
import java.util.List;
import net.minecraft.world.level.levelgen.structure.BoundingBox;

final class MarineRockApron {
    static final int SEARCH_CHUNKS = 8;
    static final int REACH = 68;
    private static final int LIMIT = 126;

    private MarineRockApron() {
    }

    static int top(long seed, int x, int z, int bed, int water, int ownerX, int ownerZ, List<BoundingBox> boxes) {
        if (bed < water - 4 && !boxes.isEmpty()) {
            int rx = Math.abs(x - ownerX);
            int rz = Math.abs(z - ownerZ);
            double rim = Math.max(rx, rz) + 0.24 * Math.min(rx, rz);
            if (rim >= 126.0) {
                return bed;
            }

            double owner = 1.0 - s((rim - 91.0) / 35.0);
            double fold = TerrainNoise.simplex(seed + 174251L, x, z, 36.0);
            double grain = TerrainNoise.simplex(seed + 174252L, x, z, 11.0);
            double xx = x + 5.3 * fold + 2.4 * grain;
            double zz = z + 6.1 * TerrainNoise.simplex(seed + 174253L, x, z, 39.0) + 2.1 * TerrainNoise.simplex(seed + 174254L, x, z, 14.0);
            double rough = TerrainNoise.simplex(seed + 174255L, x, z, 61.0);
            double lift = 8.0 + 4.5 * rough + 4.0 * fold + 2.2 * grain;
            double width = 8.0 * rough + 3.0 * grain;
            double best = 0.0;

            for (int i = 0; i < boxes.size(); i++) {
                BoundingBox b = boxes.get(i);
                double rise = b.maxY() + 3 - bed;
                if (!(rise <= 0.0)) {
                    double radius = Math.clamp(22.0 + 0.42 * rise + width, 18.0, 55.0);
                    double dx = Math.max(0.0, Math.max(xx - b.maxX(), b.minX() - xx));
                    double dz = Math.max(0.0, Math.max(zz - b.maxZ(), b.minZ() - zz));
                    double d2 = dx * dx + dz * dz;
                    if (!(d2 >= radius * radius)) {
                        double desired = Math.min(water - bed - 4, rise + Math.max(1.0, lift) * s(rise / 14.0));
                        if (!(desired <= best)) {
                            double amount = desired * (1.0 - s(Math.sqrt(d2) / radius));
                            if (amount > best) {
                                best = amount;
                            }
                        }
                    }
                }
            }

            return bed + (int)Math.round(best * owner);
        } else {
            return bed;
        }
    }

    private static double s(double t) {
        return t <= 0.0 ? 0.0 : (t >= 1.0 ? 1.0 : t * t * (3.0 - 2.0 * t));
    }
}
