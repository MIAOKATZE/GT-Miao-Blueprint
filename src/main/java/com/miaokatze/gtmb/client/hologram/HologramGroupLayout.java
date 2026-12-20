// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.client.hologram;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.Function;
import java.util.function.Predicate;

import com.github.bsideup.jabel.Desugar;
import com.miaokatze.gtmb.client.hologram.HologramPlacementQueue.Spot;
import com.miaokatze.gtmb.hologram.HologramPreviewPose;

/** Candidate and history snapshot. No receipts or world state; all transformed anchors share the active pivot. */
@Desugar
record HologramGroupLayout(Spot current, List<Spot> others, HologramPlacementGroups groups) {

    Spot spot(int slot) {
        return slot == 0 ? current : others.get(slot - 1);
    }

    HologramGroupLayout focus(int slot, HologramPlacementGroups next) {
        if (slot == 0) return new HologramGroupLayout(current, others, next);
        List<Spot> siblings = new ArrayList<>(others);
        Spot focused = siblings.set(slot - 1, current);
        return new HologramGroupLayout(focused, Collections.unmodifiableList(siblings), next.swapActive(slot));
    }

    HologramGroupLayout transform(int mask, int dx, int dy, int dz, int turns, boolean vertical) {
        int count = Math.floorMod(turns, 4);
        if (count == 0 && dx == 0 && dy == 0 && dz == 0) return this;
        HologramPreviewPose rotation = new HologramPreviewPose();
        for (int i = 0; i < count; i++) rotation = rotation.turn(vertical);
        List<Spot> siblings = others;
        Spot active = current;
        for (int i = 0; i <= others.size(); i++) {
            if ((mask & 1 << i) == 0) continue;
            Spot s = spot(i);
            int[] offset = rotation.apply(s.x() - current.x(), s.y() - current.y(), s.z() - current.z());
            HologramPreviewPose pose = s.pose();
            for (int j = 0; j < count; j++) pose = pose.turn(vertical);
            Spot moved = new Spot(
                current.x() + offset[0] + dx,
                current.y() + offset[1] + dy,
                current.z() + offset[2] + dz,
                pose);
            if (i == 0) active = moved;
            else {
                if (siblings == others) siblings = new ArrayList<>(others);
                siblings.set(i - 1, moved);
            }
        }
        return new HologramGroupLayout(
            active,
            siblings == others ? others : Collections.unmodifiableList(siblings),
            groups);
    }

    /** Each accepted gesture is one bounded history entry, regardless of how many copies it moved. */
    static final class History {

        private final ArrayDeque<HologramGroupLayout> undo = new ArrayDeque<>(), redo = new ArrayDeque<>();

        void record(HologramGroupLayout before) {
            if (undo.size() >= 64) undo.removeFirst();
            undo.addLast(before);
            redo.clear();
        }

        HologramGroupLayout peek(boolean forward) {
            return (forward ? redo : undo).peekLast();
        }

        HologramGroupLayout travel(boolean forward, HologramGroupLayout current) {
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

    enum Problem {
        NONE,
        OUTSIDE,
        OVERLAP
    }

    Problem check(int moved, Function<Spot, double[]> bounds, Predicate<double[]> loaded) {
        double[][] boxes = new double[others.size() + 1][];
        for (int i = 0; i < boxes.length; i++) {
            boxes[i] = bounds.apply(spot(i));
            if ((moved & 1 << i) != 0 && !loaded.test(boxes[i])) return Problem.OUTSIDE;
            for (int j = 0; j < i; j++) {
                if ((moved & (1 << i | 1 << j)) != 0 && HologramAdjust.intersects(boxes[i], boxes[j])) {
                    return Problem.OVERLAP;
                }
            }
        }
        return Problem.NONE;
    }
}
