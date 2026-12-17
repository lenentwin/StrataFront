package dev.stratafront.terrain;

final class MarineShelf {
    private MarineShelf() {
    }

    static double depth(long seed, double x, double z, double d, double oceanRelief) {
        if (!(d <= 8.0) && !(d >= 93.0) && !(oceanRelief <= 0.001)) {
            double province = Math.clamp(
                0.5 + 0.39 * TerrainNoise.simplex(seed + 19289L, x, z, 1800.0) + 0.18 * TerrainNoise.simplex(seed + 19290L, x, z, 430.0), 0.0, 1.0
            );
            double bench = (2.0 + 3.2 * province) * TerrainNoise.smoother(8.0, 28.0, d) * (1.0 - TerrainNoise.smoother(32.0, 59.0, d));
            double apron = (1.5 + 2.5 * province) * TerrainNoise.smoother(43.0, 65.0, d) * (1.0 - TerrainNoise.smoother(70.0, 93.0, d));
            return d + Math.min(oceanRelief, 1.0) * (apron - bench);
        } else {
            return d;
        }
    }
}
