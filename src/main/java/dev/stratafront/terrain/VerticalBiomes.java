package dev.stratafront.terrain;

/**
 * N06: cave anchors for the biome lattice. Coordinates here are in blocks,
 * never in quarts. A column is sampled once, not once per vertical quart.
 * Only analytical cavities participate: solid rock retains its surface biome.
 */
public final class VerticalBiomes {
    public enum Kind { SURFACE, WET, DRY }

    private VerticalBiomes() {}

    public static boolean enabled(TerrainSettings settings) {
        CaveSettings caves = settings.caves();
        double wetness = Math.clamp(settings.option(WorldOption.CAVE_WETNESS), 0.0, 4.0);
        double wetWeight = wetness == 1.0 ? caves.zones().weights().wet() : Math.clamp(caves.zones().weights().wet() * wetness, 0.0, 1.0);
        return settings.verticalBiomesEnabled() && caves.enabled() && caves.zones().enabled()
            && (wetWeight > 0 || caves.zones().weights().dry() > 0);
    }

    /** Keep the floor, mantle, and a full roof above even the last voxel of the quart. */
    public static int floor(TerrainEngine terrain) {
        return Math.max(terrain.bounds().minY() + 8, terrain.caves().mantleTopY() + 1);
    }

    public static int ceiling(TerrainEngine.Column surface, CaveSettings settings) {
        return surface.height() - Math.max(16, settings.cover() + 3);
    }

    public static Column sample(TerrainEngine terrain, long seed, int x, int z) {
        TerrainEngine.Column surface = terrain.sample(x, z);
        CaveSettings settings = terrain.settings().caves();
        int bottom = floor(terrain);
        int top = ceiling(surface, settings);
        if (!enabled(terrain.settings()) || top < bottom) return new Column(surface, null, null, 1, 0);
        double wetness = Math.clamp(terrain.settings().option(WorldOption.CAVE_WETNESS), 0.0, 4.0);
        CaveZones zones = CaveZones.sample(seed, x, z, surface, terrain.bounds(), settings.zones(), wetness);
        if (zones.patch() >= Math.max(zones.effectiveWetWeight(), zones.effectiveDryWeight())) {
            return new Column(surface, null, null, 1, 0);
        }
        return new Column(surface, zones, terrain.caves().sample(x, z, surface), bottom, top, terrain, x, z);
    }

    /** Inclusive interval. Empty columns never materialize cave data. */
    public static final class Column {
        private final TerrainEngine.Column surface;
        private final CaveZones zones;
        private final TectonicCaveGenerator.Column caves;
        private final int minY, maxY;
        private final TerrainEngine terrain;
        private final int x, z;
        private volatile int zoomRoof = Integer.MAX_VALUE;

        Column(TerrainEngine.Column surface, CaveZones zones, TectonicCaveGenerator.Column caves,
               int minY, int maxY) {
            this(surface, zones, caves, minY, maxY, null, 0, 0);
        }

        private Column(TerrainEngine.Column surface, CaveZones zones, TectonicCaveGenerator.Column caves,
                       int minY, int maxY, TerrainEngine terrain, int x, int z) {
            this.surface = surface;
            this.zones = zones;
            this.caves = caves;
            this.minY = minY;
            this.maxY = maxY;
            this.terrain = terrain;
            this.x = x;
            this.z = z;
        }

        public TerrainEngine.Column surface() { return surface; }
        public CaveZones zones() { return zones; }
        public TectonicCaveGenerator.Column caves() { return caves; }
        public int minY() { return minY; }
        public int maxY() { return maxY; }

        public Kind kindAt(int y) {
            if (y < minY || y > maxY || y > zoomRoof) return Kind.SURFACE;
            Kind kind = cavity(y);
            return kind == Kind.SURFACE || y > protectedRoof() ? Kind.SURFACE : kind;
        }

        // Minecraft's biome zoom can select an anchor for any offset in [-2,+5]
        // on EACH axis. Protect the entire footprint, including the low side of
        // cliffs. Only real wet/dry candidates pay this cost. Neighbouring anchors
        // share TerrainEngine's cached columns (at most 20x20 sites per chunk).
        private int protectedRoof() {
            int roof = zoomRoof;
            if (roof != Integer.MAX_VALUE || terrain == null) return roof;
            roof = maxY;
            int cover = Math.max(1, terrain.settings().caves().cover());
            for (int dz = -2; dz <= 5; dz++) {
                for (int dx = -2; dx <= 5; dx++) {
                    roof = Math.min(roof, terrain.sample(x + dx, z + dz).height() - 5 - cover);
                }
            }
            zoomRoof = roof;
            return roof;
        }

        private Kind cavity(int y) {
            // Underground rivers are carved separately from tectonic voids, and have
            // the same precedence here as in ColumnBlocks.at.
            TerrainEngine.UndergroundRiver river = surface.underground();
            if (river.present() && y > river.bed() && y <= river.ceiling()) return wet();
            if (caves.chamber() != null && caves.chamber().contains(y)) return Kind.SURFACE;
            int material = caves.at(y);
            if (material != TectonicCaveGenerator.AIR && material != TectonicCaveGenerator.WATER) {
                return Kind.SURFACE;
            }
            CaveZones.Zone zone = zones.coupledAt(
                CaveZones.surfaceCaveStyle(surface.biome()), y, false);
            return switch (zone) {
                case GLACIAL, THERMAL, RICH, MEGA -> Kind.SURFACE;
                case WET -> wet();
                case DRY, NEUTRAL -> {
                    if (material == TectonicCaveGenerator.WATER) yield wet();
                    yield zone == CaveZones.Zone.DRY && zones.patch() < zones.effectiveDryWeight()
                        ? Kind.DRY : Kind.SURFACE;
                }
            };
        }

        // Surface coupling can force a zone even when its weight is zero. Keep the
        // biome opt-out authoritative and never turn a disabled wet pool into dry land.
        private Kind wet() {
            return zones.patch() < zones.effectiveWetWeight() ? Kind.WET : Kind.SURFACE;
        }
    }
}
