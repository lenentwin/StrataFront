package dev.stratafront.client;

import dev.stratafront.Stratafront;
import dev.stratafront.terrain.TerrainEngine;
import dev.stratafront.terrain.WorldBounds;

import java.util.Locale;
import java.util.Optional;
import net.minecraft.resources.Identifier;

/** Ready-made Overworld vertical bounds presets selectable in the Atlas editor (pure Java, headless-testable). */
enum AtlasHeightTier {
    COMPACT("overworld_compact", -64, 704),
    STANDARD("overworld", -64, 1728),
    DEEP("overworld_deep", -512, 1536),
    TALL("overworld_tall", -64, 2032),
    EXTENDED("overworld_extended", -256, 2032),
    ABYSS_4K("overworld_abyss", -304, 3792),
    TITAN_4K("overworld_titan", -64, 4032),
    OLYMPUS_6K("overworld_olympus", -256, 5888);

    private final String dimensionPath;
    private final int minY;
    private final int maxY;

    AtlasHeightTier(String dimensionPath, int minY, int maxY) {
        this.dimensionPath = dimensionPath;
        this.minY = minY;
        this.maxY = maxY;
    }

    String dimensionPath() {
        return dimensionPath;
    }

    int minY() {
        return minY;
    }

    int maxY() {
        return maxY;
    }

    int height() {
        return maxY - minY;
    }

    WorldBounds toWorldBounds() {
        return new WorldBounds(minY, maxY, TerrainEngine.SEA_LEVEL);
    }

    AtlasHeightTier next() {
        AtlasHeightTier[] all = values();
        return all[(ordinal() + 1) % all.length];
    }

    String tooltipKey() {
        return "stratafront_wgo.editor.world_height." + name().toLowerCase(Locale.ROOT);
    }

    static Optional<AtlasHeightTier> fromDimensionId(Identifier id) {
        if (id == null || !Stratafront.ID.equals(id.getNamespace())) {
            return Optional.empty();
        }
        for (AtlasHeightTier tier : values()) {
            if (tier.dimensionPath.equals(id.getPath())) {
                return Optional.of(tier);
            }
        }
        return Optional.empty();
    }

    static AtlasHeightTier fromDimensionPath(String path) {
        for (AtlasHeightTier tier : values()) {
            if (tier.dimensionPath.equals(path)) {
                return tier;
            }
        }
        return STANDARD;
    }
}
