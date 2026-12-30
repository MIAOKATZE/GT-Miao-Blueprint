// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.client.hologram;

import java.util.ArrayDeque;

/** Bounded history for immutable draft versions. Commit only after successful publication. */
class HologramEditHistory<T> {

    private final ArrayDeque<T> undo = new ArrayDeque<>(), redo = new ArrayDeque<>();

    void record(T before) {
        if (undo.size() >= 64) undo.removeFirst();
        undo.addLast(before);
        redo.clear();
    }

    T peek(boolean forward) {
        return (forward ? redo : undo).peekLast();
    }

    T travel(boolean forward, T current) {
        var source = forward ? redo : undo;
        if (source.isEmpty()) return current;
        (forward ? undo : redo).addLast(current);
        return source.removeLast();
    }

    void clear() {
        undo.clear();
        redo.clear();
    }
}
