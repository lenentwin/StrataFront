package dev.stratafront.terrain;

import java.util.Locale;

public enum BiomeKind {
    OCEAN(0x397d9f), DEEP_OCEAN(0x244864), FROZEN_OCEAN(0x759cbb),
    BEACH(0xe4c688), STONY_SHORE(0x989381), RIVER(0x49a8c0), FROZEN_RIVER(0xa6c9df),
    PLAINS(0xa9bd67), MEADOW(0x8cbe77), FLOWER_FOREST(0x8ea977), FOREST(0x577d3b),
    BIRCH_FOREST(0x82a15f), DARK_FOREST(0x335636), TAIGA(0x50746a),
    OLD_GROWTH_PINE_TAIGA(0x3e675e), SNOWY_TAIGA(0x8ba9a5), DAPPLED_FOREST(0x80a67f),
    SAVANNA(0xcbb276), DESERT(0xe5bd73), BADLANDS(0xbf7654), WOODED_BADLANDS(0x956b4d),
    JUNGLE(0x31784c), BAMBOO_JUNGLE(0x549755), SWAMP(0x778950), MANGROVE_SWAMP(0x496b4f),
    CHERRY_GROVE(0xd485a4), GROVE(0xa1baa9), JAGGED_PEAKS(0xcbd1ce), STONY_PEAKS(0xa2a093),
    FROZEN_PEAKS(0xd1e4e9), SNOWY_PLAINS(0xc2d8d6),
    // StrataFront 0.11.0 signature realistic geo-biomes (full custom datapack biomes)
    WHITE_CLIFFS("stratafront_wgo", 0xdce2de),
    SEA_CLIFFS("stratafront_wgo", 0x868a84),
    SHIELD("stratafront_wgo", 0x5c7c66),
    DESERT_OASIS("stratafront_wgo", 0x4ca66b),
    BRYCE_HOODOOS("stratafront_wgo", 0xc86e46),
    YOSEMITE_VALLEY("stratafront_wgo", 0x5a8c58),
    TSINGY_SPIRES("stratafront_wgo", 0x4b7054),
    VOLCANIC_CALDERA("stratafront_wgo", 0x524844),
    // Surface overlays, never candidates in the terrain/climate competition.
    ALDER_CARR("stratafront_wgo", 0x386f59),
    LARCH_WOODLAND("stratafront_wgo", 0x9dae57),
    // Regional surface/marine overlays (1.2.0, gated by regional_biomes).
    STEPPE("stratafront_wgo", 0xb8ae5f),
    PRAIRIE("stratafront_wgo", 0x86b54f),
    MEDITERRANEAN_SCRUBLAND("stratafront_wgo", 0x95a14d),
    TALLGRASS_SAVANNA("stratafront_wgo", 0xbfb158),
    TUNDRA("stratafront_wgo", 0x70876b),
    CORAL_ATOLL("stratafront_wgo", 0x28c4cf),
    BARRIER_REEF("stratafront_wgo", 0x2cb3c2),
    ABYSSAL_OCEAN("stratafront_wgo", 0x162d47),
    VOLCANIC_OCEAN("stratafront_wgo", 0x244d59),
    // Alpine mountain zonation biomes (v3 mountain overhaul).
    ALPINE_VALLEY("stratafront_wgo", 0x5d9c66),
    ALPINE_CRAGS("stratafront_wgo", 0x8c9399),
    // Geothermal basin biome (v4).
    YELLOWSTONE_BASIN("stratafront_wgo", 0x4ec3c7),
    // Saline evaporite desert & pink brine lakes biome (v4).
    SALT_DESERT("stratafront_wgo", 0xe8dfd3),
    // Boreal/cool non-freezing ocean transition biomes (v4, vanilla MC IDs appended at end to preserve v0..v3 ordinals).
    COLD_OCEAN(0x3d57d6),
    DEEP_COLD_OCEAN(0x2038a2);

    private final String namespace;
    private final String key = name().toLowerCase(Locale.ROOT);
    private final int color;

    BiomeKind(int color) {
        this("minecraft", color);
    }

    BiomeKind(String namespace, int color) {
        this.namespace = namespace;
        this.color = color;
    }

    public String namespace() {
        return namespace;
    }

    public boolean isCustom() {
        return !"minecraft".equals(namespace);
    }

    public String key() {
        return key;
    }

    public String id() {
        return namespace + ":" + key;
    }

    public String translationKey() {
        return "biome." + namespace + "." + key;
    }

    public int color() {
        return color;
    }
}
