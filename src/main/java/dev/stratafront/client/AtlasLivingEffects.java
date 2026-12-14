package dev.stratafront.client;

import dev.stratafront.terrain.TerrainSettings;
import dev.stratafront.terrain.WorldOption;
import java.util.List;
import java.util.Objects;

import static dev.stratafront.terrain.WorldOption.LOCAL_BOULDERS;

/**
 * Editor-only overlay. The unmodified base is authoritative even when all seven flags
 * were already set by hand. Only the effective settings belong in the generated world.
 */
record AtlasLivingEffects(TerrainSettings base, boolean enabled, boolean legacyBouldersOff) {
    // Pre-.51 Living SF2 codes may have no local_boulders key at all. Keep that exact
    // OFF result for a direct import/B, but do not mistake it for a manual override
    // when using only the base of an old preset in a *new* draft.
    AtlasLivingEffects(TerrainSettings base, boolean enabled) {
        this(base, enabled, false);
    }

    static final List<WorldOption> FLAGS = List.of(
        WorldOption.SCENIC_DETAIL, WorldOption.ALPINE_SHALLOWS, WorldOption.EDGE_CROWNS,
        WorldOption.WATERFALL_STRATA, WorldOption.TREE_SILHOUETTES,
        WorldOption.WOODLAND_MIX, WorldOption.WOODLAND_BIOMES);

    AtlasLivingEffects {
        Objects.requireNonNull(base);
        if (legacyBouldersOff && (!enabled || base.options().containsKey(LOCAL_BOULDERS.key()))) {
            throw new IllegalArgumentException("Invalid legacy boulder intent");
        }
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
        return automaticBoulders() ? result.withOption(LOCAL_BOULDERS, 1) : result;
    }

    boolean automaticBoulders() {
        return !legacyBouldersOff && !base.options().containsKey(LOCAL_BOULDERS.key());
    }

    // One click from Auto always changes the visible result. A second pins the
    // opposite value; the third restores inheritance without changing Living.
    AtlasLivingEffects cycleBoulders() {
        boolean on = base.option(LOCAL_BOULDERS) == 1;
        if (!automaticBoulders() && on == enabled) return inheritBoulders();
        return new AtlasLivingEffects(base.withExplicitToggle(
            LOCAL_BOULDERS, automaticBoulders() ? !enabled : !on), enabled);
    }

    AtlasLivingEffects inheritBoulders() {
        return new AtlasLivingEffects(base.withOption(LOCAL_BOULDERS, 0), enabled);
    }

    AtlasLivingEffects withBase(TerrainSettings selected) {
        return new AtlasLivingEffects(selected, enabled,
            legacyBouldersOff && !selected.options().containsKey(LOCAL_BOULDERS.key()));
    }

    // The active draft's explicit choice outranks a catalog entry. Auto allows
    // a saved manual choice to load, or follows the current checkbox otherwise.
    AtlasLivingEffects pickBase(TerrainSettings selected) {
        if (!automaticBoulders()) {
            selected = selected.withExplicitToggle(LOCAL_BOULDERS, base.option(LOCAL_BOULDERS) == 1);
        }
        return new AtlasLivingEffects(selected, enabled);
    }

    AtlasLivingEffects toggle() {
        var next = legacyBouldersOff ? base.withExplicitToggle(LOCAL_BOULDERS, false) : base;
        return new AtlasLivingEffects(next, !enabled);
    }

    boolean locks(AtlasParameter parameter) {
        if (enabled && parameter.isToggle()) {
            for (var flag : FLAGS) if (flag.key().equals(parameter.key())) return true;
        }
        return false;
    }
}
