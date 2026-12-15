package dev.stratafront.terrain;

import static dev.stratafront.terrain.TerrainNoise.mix;
import static dev.stratafront.terrain.TerrainNoise.simplex;
import static dev.stratafront.terrain.TerrainNoise.unit;

/** Material only: tilted bedding planes on the carved mountain-waterfall faces. */
public final class WaterfallStrata {
    public enum Rock { STONE, ANDESITE, TUFF, COBBLESTONE, MOSSY_COBBLE }

    private static final long BED_STEP = 0xD4E12C77B9874E53L;

    private WaterfallStrata() {}

    /** Evaluate spatial fields once per wall column, never once per buried block. */
    public static Column sample(MountainWaterfalls.Site site, int x, int z) {
        long seed = mix(site.bits() ^ 0x62F472E23965D185L);
        double dx = x - site.lipX(), dz = z - site.lipZ();
        double across = dz * site.dirX() - dx * site.dirZ();
        double along = dx * site.dirX() + dz * site.dirZ();
        double tilt = (seed < 0 ? -1 : 1) * (0.13 + 0.12 * unit(mix(seed + 1)));
        double pitch = 0.16 * TerrainNoise.signed(mix(seed + 2));
        double longWave = simplex(seed + 3, x, z, 63.0);
        double fold = 2.7 * longWave + 0.55 * simplex(seed + 4, x, z, 17.0);
        double rise = across * tilt + along * pitch + fold + 13.0 * unit(mix(seed + 5));
        double scale = 1.0 / (8.5 + 2.5 * unit(mix(seed + 6)));
        double broad = simplex(seed + 7, x, z, 37.0);
        double fine = simplex(seed + 8, x, z, 21.0);
        return new Column(seed, site.lowerWaterY(), rise, scale, broad, fine, longWave);
    }

    /**
     * Terrain-coupled overload used when {@code water_wind_traces} is enabled: softly anchors
     * the local waterfall contact vertical phase and dip to the regional {@link RockStrata}
     * contact height at {@code (x, z)} while preserving local tilted bedding and splash-zone moss.
     */
    public static Column sample(MountainWaterfalls.Site site, TerrainEngine terrain, int x, int z) {
        Column base = sample(site, x, z);
        if (terrain == null || !terrain.settings().waterWindTracesEnabled()) {
            return base;
        }
        double poolY = site.lowerWaterY();
        double period = RockStrata.contactPeriod(terrain.strataThickness());
        double regionalHere = terrain.regionalStrataLevel(x, z, poolY);
        double regionalLip = terrain.regionalStrataLevel(site.lipX(), site.lipZ(), poolY);
        double regionalDip = TerrainNoise.clamp((regionalHere - regionalLip) * 0.45, -18.0, 18.0);
        double bandHeight = 1.0 / base.scale();
        double contactMod = regionalLip - Math.floor(regionalLip / period) * period;
        double phaseAnchor = ((contactMod / period) - 0.5) * bandHeight * 0.65;
        return new Column(base.seed(), base.poolY(), base.rise() + regionalDip + phaseAnchor,
            base.scale(), base.broad(), base.fine(), base.longWave());
    }

    /** Immutable; adjacent chunks evaluate the same column independently in any Y order. */
    public record Column(long seed, int poolY, double rise, double scale, double broad, double fine, double longWave) {
        public Rock at(int y) {
            double level = (y - poolY + rise) * scale;
            int band = (int) Math.floor(level);
            long bits = mix(seed + band * BED_STEP);

            // One independently displaced contact per band. Both sides of an interval boundary
            // use the same host bed; the nominal grid never becomes a material boundary.
            double direction = weight(bits >>> 32);
            double contact = Math.clamp(0.28 + 0.44 * unit(bits) + 0.09 * direction * broad, 0.18, 0.82);
            double distance = level - band - contact;

            // Finite lenses pinch out along the contact rather than running around the whole cliff.
            double lens = direction * fine + weight(bits >>> 4) * broad + weight(bits >>> 20) * longWave;
            double width = Math.min(0.16, (lens - 0.07) * 0.29);
            if (Math.abs(distance) < width) {
                if (y > poolY && y - poolY <= 10.0 + 5.0 * fine) return Rock.MOSSY_COBBLE;
                return ((bits >>> 19) & 1L) == 0 ? Rock.TUFF : Rock.COBBLESTONE;
            }

            // Shuffle the three hosts independently per succession. Adjoining beds may merge,
            // but no long wall collapses into a single material or repeats a fixed colour sequence.
            int bed = distance < 0 ? band - 1 : band;
            int group = Math.floorDiv(bed, 3);
            int position = bed - 3 * group;
            long order = mix((seed ^ 0x96a40aab0dd2b2f3L) + group * BED_STEP);
            if (order < 0) position = 2 - position;
            return switch (((int) (order >>> 48) + position) % 3) {
                case 0 -> Rock.STONE;
                case 1 -> Rock.ANDESITE;
                default -> Rock.TUFF;
            };
        }

        private static double weight(long bits) {
            return (bits & 255) / 127.5 - 1.0;
        }
    }
}
