package dev.stratafront.client;

import dev.stratafront.terrain.TerrainSettings;
import dev.stratafront.terrain.WorldOption;
import java.util.List;
import java.util.Objects;

/**
 * Editor-only overlay. The unmodified base is authoritative even when all seven flags
 * were already set by hand. Only the effective settings belong in the generated world.
 */
record AtlasLivingEffects(TerrainSettings base, boolean enabled) {
    static final List<WorldOption> FLAGS = List.of(
        WorldOption.SCENIC_DETAIL, WorldOption.ALPINE_SHALLOWS, WorldOption.EDGE_CROWNS,
        WorldOption.WATERFALL_STRATA, WorldOption.TREE_SILHOUETTES,
        WorldOption.WOODLAND_MIX, WorldOption.WOODLAND_BIOMES);

    AtlasLivingEffects {
        Objects.requireNonNull(base);
    }

    static AtlasLivingEffects initial(TerrainSettings settings, boolean freshPreset) {
        if (freshPreset) {
            var start = new AtlasLivingEffects(AtlasPreset.STRATAFRONT.settings(), true);
            if (start.effective().equals(settings)) return start;
        }
        // Never guess intent from seven matching values in a save, code or data pack.
        return new AtlasLivingEffects(settings, false);
    }

    TerrainSettings effective() {
        if (!enabled) return base;
        TerrainSettings result = base;
        for (var flag : FLAGS) result = result.withOption(flag, 1);
        return result;
    }

    AtlasLivingEffects withBase(TerrainSettings selected) {
        return new AtlasLivingEffects(selected, enabled);
    }

    AtlasLivingEffects toggle() {
        return new AtlasLivingEffects(base, !enabled);
    }

    boolean locks(AtlasParameter parameter) {
        if (enabled && parameter.isToggle()) {
            for (var flag : FLAGS) if (flag.key().equals(parameter.key())) return true;
        }
        return false;
    }
}
