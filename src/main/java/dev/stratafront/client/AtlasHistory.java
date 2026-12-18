package dev.stratafront.client;

import dev.stratafront.client.AtlasParameterSearch.FieldKey;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Bounded multi-step undo/redo history owned by a single {@link AtlasScreen} (N084).
 * Preserves Living World Effects, height tier, and raw field drafts verbatim.
 * Invalid field status is recomputed safely via {@link #recomputeInvalid(Map, Set)}.
 */
final class AtlasHistory {
    static final int DEFAULT_CAPACITY = 64;
    static final long COALESCE_WINDOW_NANOS = 1_500_000_000L;

    enum Kind {
        PRESET("preset"),
        IMPORT("import"),
        RESET_TAB("reset_tab"),
        HEIGHT("height"),
        EDIT("edit"),
        LIVING("living"),
        WATER_WIND("water_wind"),
        COMPARE_ADOPT("compare_adopt"),
        BOULDERS("boulders");

        private final String key;

        Kind(String key) {
            this.key = key;
        }

        String langKey() {
            return "stratafront_wgo.editor.history.kind." + this.key;
        }
    }

    record Snapshot(AtlasLivingEffects effects, AtlasHeightTier height, Map<FieldKey, String> drafts) {
        Snapshot {
            Objects.requireNonNull(effects);
            Objects.requireNonNull(height);
            drafts = Map.copyOf(drafts);
        }

        boolean sameContent(Snapshot other) {
            return other != null && this.height == other.height && this.effects.equals(other.effects);
        }
    }

    record Entry(Kind kind, Snapshot before, Snapshot after, FieldKey coalesceKey) {
        Entry {
            Objects.requireNonNull(kind);
            Objects.requireNonNull(before);
            Objects.requireNonNull(after);
        }
    }

    private final int capacity;
    private final Deque<Entry> undoStack = new ArrayDeque<>();
    private final Deque<Entry> redoStack = new ArrayDeque<>();
    private long lastEditNanos;

    AtlasHistory() {
        this(DEFAULT_CAPACITY);
    }

    AtlasHistory(int capacity) {
        if (capacity < 1) {
            throw new IllegalArgumentException("History capacity must be >= 1");
        }
        this.capacity = capacity;
    }

    int capacity() {
        return this.capacity;
    }

    boolean canUndo() {
        return !this.undoStack.isEmpty();
    }

    boolean canRedo() {
        return !this.redoStack.isEmpty();
    }

    int undoSize() {
        return this.undoStack.size();
    }

    int redoSize() {
        return this.redoStack.size();
    }

    Entry peekUndo() {
        return this.undoStack.peekLast();
    }

    Entry peekRedo() {
        return this.redoStack.peekLast();
    }

    /** Records a discrete state transition and clears the redo stack. Returns false for no-op transitions. */
    boolean record(Kind kind, Snapshot before, Snapshot after) {
        return this.record(kind, before, after, null, System.nanoTime());
    }

    /**
     * Records a state transition, optionally coalescing rapid consecutive {@link Kind#EDIT} actions
     * on the same {@code coalesceKey} within {@link #COALESCE_WINDOW_NANOS}. Clears redo on any real change.
     */
    boolean record(Kind kind, Snapshot before, Snapshot after, FieldKey coalesceKey, long nowNanos) {
        Objects.requireNonNull(kind);
        Objects.requireNonNull(before);
        Objects.requireNonNull(after);
        if (before.equals(after)) {
            return false;
        }
        this.redoStack.clear();
        Entry top = this.undoStack.peekLast();
        if (kind == Kind.EDIT
            && coalesceKey != null
            && top != null
            && top.kind() == Kind.EDIT
            && coalesceKey.equals(top.coalesceKey())
            && nowNanos >= this.lastEditNanos
            && nowNanos - this.lastEditNanos <= COALESCE_WINDOW_NANOS) {
            this.undoStack.removeLast();
            if (!top.before().equals(after)) {
                this.undoStack.addLast(new Entry(kind, top.before(), after, coalesceKey));
            }
            this.lastEditNanos = nowNanos;
            return true;
        }
        if (this.undoStack.size() >= this.capacity) {
            this.undoStack.removeFirst();
        }
        this.undoStack.addLast(new Entry(kind, before, after, coalesceKey));
        this.lastEditNanos = kind == Kind.EDIT && coalesceKey != null ? nowNanos : 0L;
        return true;
    }

    /** Pops the most recent entry onto redo and returns the snapshot to restore, or null if empty. */
    Snapshot undo() {
        Entry entry = this.undoStack.pollLast();
        if (entry == null) {
            return null;
        }
        this.redoStack.addLast(entry);
        this.lastEditNanos = 0L;
        return entry.before();
    }

    /** Pops the most recent redo entry back onto undo and returns the snapshot to restore, or null if empty. */
    Snapshot redo() {
        Entry entry = this.redoStack.pollLast();
        if (entry == null) {
            return null;
        }
        this.undoStack.addLast(entry);
        this.lastEditNanos = 0L;
        return entry.after();
    }

    /** Clears all undo and redo entries. */
    void clear() {
        this.undoStack.clear();
        this.redoStack.clear();
        this.lastEditNanos = 0L;
    }

    /** Recomputes invalid field keys directly from raw drafts using {@link AtlasParameter#parseDraft(String)}. */
    static void recomputeInvalid(Map<FieldKey, String> drafts, Set<FieldKey> invalidOut) {
        invalidOut.clear();
        for (Map.Entry<FieldKey, String> item : drafts.entrySet()) {
            FieldKey key = item.getKey();
            String value = item.getValue();
            if (value == null) {
                invalidOut.add(key);
                continue;
            }
            try {
                key.parameter().parseDraft(value);
            } catch (NumberFormatException ignored) {
                invalidOut.add(key);
            }
        }
    }
}
