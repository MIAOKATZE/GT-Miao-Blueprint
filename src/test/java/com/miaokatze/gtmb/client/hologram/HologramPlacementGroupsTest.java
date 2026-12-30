// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.client.hologram;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

import com.miaokatze.gtmb.client.hologram.HologramAdjustGizmo.Handle;
import com.miaokatze.gtmb.client.hologram.HologramAdjustGizmo.Point;
import com.miaokatze.gtmb.client.hologram.HologramPlacementQueue.Spot;
import com.miaokatze.gtmb.hologram.HologramPreviewPose;

class HologramPlacementGroupsTest {

    private static Spot at(int x, int y, int z) {
        return new Spot(x, y, z, new HologramPreviewPose());
    }

    @Test
    void independentGroupsCanBeChosenRegroupedAndDissolved() {
        var g = HologramPlacementGroups.SINGLE.toggle(1)
            .group(false);
        var two = g.selection(12)
            .group(false);
        assertEquals(3, two.select(1).picked);
        assertEquals(12, two.select(2).picked);
        var move = two.select(3)
            .swapActive(3);
        assertEquals(5, move.picked);
        assertEquals(10, move.members(1));
        var dissolve = move.group(true);
        assertEquals(0, dissolve.members(2));
        assertEquals(1, dissolve.picked);
        assertEquals(10, dissolve.members(1));
        assertEquals(5, move.members(0));
        var split = two.selection(6)
            .group(false);
        assertEquals(6, split.members(1));
        assertEquals(0, split.members(0));
        assertEquals(0, split.members(3));
    }

    @Test
    void groupIdentitySurvivesFocusPasteAdvanceAndHistoryRestore() {
        var g = HologramPlacementGroups.SINGLE.toggle(2)
            .group(false);
        var layout = new HologramGroupLayout(at(4, 2, 8), Arrays.asList(at(10, 5, 4), at(8, 7, 2)), g);
        var focused = layout.focus(2, g.select(2));
        assertEquals(
            8,
            focused.current()
                .x());
        assertEquals(5, focused.groups().picked);
        assertEquals(
            4,
            focused.others()
                .get(1)
                .x());
        var pasted = focused.groups()
            .paste(3);
        assertEquals(1, pasted.picked);
        assertEquals(0, pasted.members(0));
        assertEquals(12, pasted.members(3));
        assertEquals(
            6,
            pasted.advance()
                .members(2));
        AtomicInteger changes = new AtomicInteger();
        var q = new HologramPlacementQueue(changes::incrementAndGet);
        q.setLayout(focused.others(), focused.groups());
        q.setLayout(
            focused.others(),
            focused.groups()
                .group(true));
        assertEquals(1, changes.get()); // selection metadata cannot invalidate a frozen material receipt
        q.setLayout(layout.others(), layout.groups());
        assertEquals(
            5,
            q.groups()
                .members(0));
        q.advance();
        assertEquals(
            0,
            q.groups()
                .members(1));
    }

    @Test
    void fixedPivotRotationAndTranslationChangeOnlySelectedSlots() {
        var g = HologramPlacementGroups.SINGLE.toggle(1)
            .group(false);
        var old = new HologramGroupLayout(at(-2, 64, 5), Arrays.asList(at(1, 65, 3), at(10, 60, 15)), g);
        var turn = old.transform(g.picked, 0, 0, 0, 1, false);
        assertEquals(
            0,
            turn.spot(1)
                .x());
        assertEquals(
            65,
            turn.spot(1)
                .y());
        assertEquals(
            8,
            turn.spot(1)
                .z());
        var four = turn.transform(g.picked, 0, 0, 0, 3, false);
        assertTrue(HologramAdjust.same(old.spot(1), four.spot(1)));
        var lift = old.transform(g.picked, -1, 3, 4, 1, true);
        assertEquals(
            0,
            lift.spot(1)
                .x());
        assertEquals(
            69,
            lift.spot(1)
                .y());
        assertEquals(
            10,
            lift.spot(1)
                .z());
        assertSame(old.spot(2), lift.spot(2));
    }

    private static double[] box(Spot s) {
        return new double[] { s.x(), s.y(), s.z(), s.x() + 2, s.y() + 2, s.z() + 2 };
    }

    @Test
    void invalidSiblingRejectsEntireCandidateWithoutMutatingTheSavedLayout() {
        var g = HologramPlacementGroups.SINGLE.toggle(1)
            .group(false);
        var old = new HologramGroupLayout(at(1, 64, 5), Arrays.asList(at(6, 64, 5), at(10, 64, 5)), g);
        var touch = old.transform(g.picked, 2, 0, 0, 0, false);
        assertEquals(
            HologramGroupLayout.Problem.NONE,
            touch.check(g.picked, HologramPlacementGroupsTest::box, b -> true));
        var clash = old.transform(g.picked, 3, 0, 0, 0, false);
        assertEquals(
            HologramGroupLayout.Problem.OVERLAP,
            clash.check(g.picked, HologramPlacementGroupsTest::box, b -> true));
        assertEquals(
            HologramGroupLayout.Problem.OUTSIDE,
            touch.check(g.picked, HologramPlacementGroupsTest::box, b -> b[0] < 8));
        assertEquals(
            1,
            old.current()
                .x());
        assertEquals(
            6,
            old.spot(1)
                .x());
    }

    @Test
    void lockUsesAnActualSiblingFaceWithHysteresisAndIgnoresDistantLayers() {
        double[] moving = { 2, 14, 3, 4, 17, 6 }, fixed = { 7, 15, 4, 9, 16, 7 };
        var gizmo = new HologramAdjustGizmo(
            new Point(0, 0),
            new Point(4, 0),
            new Point(0, 0),
            new Point(0, 4),
            new int[3],
            moving);
        var drag = gizmo.begin(Handle.X, 0, 0, false);
        drag.buildings(new double[][] { moving }, new double[][] { fixed });
        drag.update(9, 0, false, true);
        assertTrue(drag.snapped);
        assertEquals(3, drag.dx);
        drag.update(17, 0, false, true);
        assertEquals(3, drag.dx);
        drag.update(17, 0, true, true);
        assertFalse(drag.snapped);
        var miss = gizmo.begin(Handle.X, 0, 0, false);
        miss.buildings(new double[][] { moving }, new double[][] { { 7, 17, 4, 9, 19, 7 } });
        miss.update(9, 0, false, true);
        assertFalse(miss.snapped);
        assertEquals(2, miss.dx);
    }

    @Test
    void undoRedoReplaysGroupingTheWholeMoveAndOneCopyWithoutRebindingOthers() {
        var original = new HologramGroupLayout(
            at(1, 64, 5),
            Arrays.asList(at(6, 64, 5)),
            HologramPlacementGroups.SINGLE.toggle(1));
        var grouped = original.focus(
            0,
            original.groups()
                .group(false));
        var moved = grouped.transform(3, 0, 2, -1, 1, false);
        var copied = new HologramGroupLayout(
            at(30, 64, 5),
            Arrays.asList(moved.spot(1), moved.current()),
            moved.groups()
                .paste(2));
        var h = new HologramGroupLayout.History();
        h.record(original);
        h.record(grouped);
        h.record(moved);
        assertSame(moved, h.travel(false, copied));
        assertEquals(
            3,
            moved.groups()
                .members(0));
        assertSame(grouped, h.travel(false, moved));
        assertSame(original, h.travel(false, grouped));
        assertEquals(
            0,
            original.groups()
                .members(0));
        assertNull(h.peek(false));
        assertSame(grouped, h.travel(true, original));
        assertSame(moved, h.travel(true, grouped));
        assertSame(copied, h.travel(true, moved));
        assertEquals(
            6,
            copied.groups()
                .members(1));
        assertSame(moved, h.travel(false, copied));
        h.record(moved); // a new real edit invalidates the old redo, not the saved snapshots
        assertNull(h.peek(true));
    }

    @Test
    void edgeOfSecondGroupMemberAndTopFaceBothSnapOnlyOnTheEnabledAxis() {
        double[] lead = { 2, 4, 3, 4, 6, 6 };
        double[] member = { 20, 5, 4, 22, 8, 7 };
        var g = new HologramAdjustGizmo(
            new Point(0, 0),
            new Point(4, 0),
            new Point(0, -4),
            new Point(0, 4),
            new int[3],
            lead);
        var dx = g.begin(Handle.X, 0, 0, false);
        dx.buildings(new double[][] { lead, member }, new double[][] { { 25, 6, 5, 27, 8, 7 } });
        dx.update(9, 0, false, true);
        assertTrue(dx.snapped);
        assertEquals(3, dx.dx); // secondary member's 22+3 meets 25; active building is nowhere near it
        assertEquals(0, dx.dy);
        var dy = g.begin(Handle.Y, 0, 0, false);
        dy.buildings(new double[][] { lead, member }, new double[][] { { 20, 11, 4, 22, 14, 7 } });
        dy.update(0, -9, false, true);
        assertTrue(dy.snapped);
        assertEquals(3, dy.dy);
        assertEquals(0, dy.dx);
        assertEquals(0, dy.dz);
        dy.update(0, -9, true, true);
        assertFalse(dy.snapped);
        assertFalse(HologramAdjust.pastClickSlop(2, 1));
        assertTrue(HologramAdjust.pastClickSlop(-3, -1));
    }
}
