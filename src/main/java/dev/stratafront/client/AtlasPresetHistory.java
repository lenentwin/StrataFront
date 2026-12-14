package dev.stratafront.client;

import dev.stratafront.client.AtlasParameterSearch.FieldKey;
import java.util.Map;
import java.util.Objects;

/** One reversible picker action, owned by a single Atlas screen. Never stores B, the seed or library entries. */
final class AtlasPresetHistory {
    record State(AtlasLivingEffects effects, AtlasHeightTier height, Map<FieldKey, String> drafts) {
        State {
            Objects.requireNonNull(effects);
            Objects.requireNonNull(height);
            drafts = Map.copyOf(drafts);
        }

        boolean sameSelection(State other) {
            return height == other.height && effects.equals(other.effects);
        }
    }

    private State before;
    private State after;
    private boolean redo;
    private boolean edited;

    State target() {
        return redo ? after : before;
    }

    boolean redo() {
        return redo;
    }

    boolean edited() {
        return edited;
    }

    // Only called after any heavy-world confirmation. Reselecting a saved preset
    // must not clear draft spellings or replace a previous undo/redo opportunity.
    boolean select(State current, State next, boolean valid) {
        if (!valid || current.sameSelection(next)) return false;
        before = current;
        after = next;
        redo = false;
        edited = false;
        return true;
    }

    State reverse(State current, boolean valid) {
        if (!valid || target() == null) return null;
        if (!current.equals(redo ? before : after)) {
            invalidate();
            return null;
        }
        State result = target();
        redo = !redo;
        return result;
    }

    // A valid edit may only change spelling ("1" to "1.00"). Do not silently
    // replace that text. Invalid intermediate input just disables the action.
    void checkDraft(FieldKey key, String value) {
        if (before != null && !value.equals((redo ? before : after).drafts().get(key))) invalidate();
    }

    void invalidate() {
        if (before != null) edited = true;
        before = after = null;
        redo = false;
    }
}
