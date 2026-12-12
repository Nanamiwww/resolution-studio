package resstudio.ui;

import java.util.ArrayDeque;
import java.util.Deque;

/** Per-mode edit history. Entries restore geometry and annotation parameters, never pixel or curve buffers. */
final class SelectionHistory {
    private static final int LIMIT = 40;
    private final Mode mode;
    private final Deque<Runnable> undo = new ArrayDeque<>(), redo = new ArrayDeque<>();
    private Runnable pending;

    SelectionHistory(Mode mode) { this.mode = mode; }

    boolean available(boolean forward) { return pending == null && !(forward ? redo : undo).isEmpty(); }

    void clear() {
        pending = null;
        undo.clear();
        redo.clear();
        mode.app.updateSelectionActions();
    }

    void begin() {
        if (pending == null) pending = mode.selectionSnapshot();
    }

    void finish() {
        if (pending == null) return;
        Runnable before = pending;
        pending = null;
        remember(before);
    }

    void cancel() {
        Runnable before = pending;
        pending = null;
        if (before != null) before.run();
        mode.app.updateSelectionActions();
    }

    void remember(Runnable before) {
        if (mode.app.restoring || mode.app.img == null || pending != null) return;
        undo.push(before);
        if (undo.size() > LIMIT) undo.removeLast();
        redo.clear();
        mode.app.updateSelectionActions();
    }

    void apply(boolean forward) {
        if (!available(forward)) return;
        Deque<Runnable> from = forward ? redo : undo, to = forward ? undo : redo;
        to.push(mode.selectionSnapshot());
        from.pop().run();
        mode.app.updateSelectionActions();
    }
}
