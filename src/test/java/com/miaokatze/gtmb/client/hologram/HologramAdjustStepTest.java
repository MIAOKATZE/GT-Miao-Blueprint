// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.client.hologram;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

import java.util.Arrays;

import org.junit.jupiter.api.Test;

import com.miaokatze.gtmb.client.hologram.HologramPlacementQueue.Spot;
import com.miaokatze.gtmb.hologram.HologramPreviewPose;

class HologramAdjustStepTest {

    private static final int[] EAST = { 1, 0, 0 }, WEST = { -1, 0, 0 }, UP = { 0, 1, 0 }, NORTH = { 0, 0, -1 };

    private static Spot at(int x, int y, int z) {
        return new Spot(x, y, z, new HologramPreviewPose());
    }

    private static HologramGroupLayout group() {
        return new HologramGroupLayout(
            at(-5, 64, 1),
            Arrays.asList(at(2, 66, 3), at(200, 180, -300)),
            HologramPlacementGroups.SINGLE.toggle(1)
                .group(false));
    }

    /** Exercise the actual posed half-open mesh box, including the rotation around a block center. */
    private static double[] box(Spot s) {
        var transform = new MiaoVisonLiteRenderer.WorldTransform(s.x(), s.y(), s.z(), s.pose(), new int[3]);
        return HologramWorldMesh.bounds(transform, 0, 0, 0, 4, 2, 2);
    }

    private static double[] bounds(HologramGroupLayout layout) {
        return HologramAdjustStep.bounds(layout, layout.groups().picked, HologramAdjustStepTest::box);
    }

    private static void moved(HologramGroupLayout before, HologramGroupLayout after, int x, int y, int z) {
        for (int slot = 0; slot <= before.others()
            .size(); slot++) {
            Spot a = before.spot(slot), b = after.spot(slot);
            if (before.groups()
                .picked(slot)) {
                assertArrayEquals(new int[] { a.x() + x, a.y() + y, a.z() + z }, b.anchor());
                assertSame(a.pose(), b.pose());
            } else assertSame(a, b);
        }
        assertSame(before.groups(), after.groups());
    }

    @Test
    void negativeAndOddGroupCentersTranslateEveryPickedBuildingOnlyOnceWithoutChangingY() {
        var old = group();
        assertArrayEquals(new double[] { -5, 64, 1, 6, 68, 5 }, bounds(old));
        var crossing = HologramAdjustStep.centered(old, bounds(old), true);
        var center = HologramAdjustStep.centered(old, bounds(old), false);
        moved(old, crossing, -1, 0, -3);
        moved(old, center, 7, 0, 5);
        // A second click on an odd-width group must not consume a journal slot or clear redo.
        assertSame(crossing, HologramAdjustStep.centered(crossing, bounds(crossing), true));
        assertSame(center, HologramAdjustStep.centered(center, bounds(center), false));
        assertArrayEquals(
            new int[] { -5, 64, 1 },
            old.current()
                .anchor());
    }

    @Test
    void rotationExchangesTheWorldAxisPitchesAndGapLeavesTwoBlocksBeyondTheOuterFace() {
        var old = group();
        var rotated = old.transform(3, 0, 0, 0, 1, false);
        assertArrayEquals(new double[] { -8, 64, 1, -4, 68, 12 }, bounds(rotated));
        moved(old, HologramAdjustStep.BUILDING.nudged(old, EAST, bounds(old), false), 11, 0, 0);
        moved(rotated, HologramAdjustStep.BUILDING.nudged(rotated, WEST, bounds(rotated), false), -4, 0, 0);
        moved(rotated, HologramAdjustStep.BUILDING.nudged(rotated, UP, bounds(rotated), false), 0, 4, 0);
        var spaced = HologramAdjustStep.BUILDING_GAP.nudged(rotated, NORTH, bounds(rotated), false);
        moved(rotated, spaced, 0, 0, -13);
        assertEquals(2, bounds(rotated)[2] - bounds(spaced)[5]);
    }

    @Test
    void stepOrderWrapsAndShiftTemporarilyProducesOneBlockInEveryMode() {
        var old = group();
        var mode = HologramAdjustStep.ONE;
        for (String label : new String[] { "1", "10", "16", "×1", "+2" }) {
            assertEquals(label, mode.label);
            moved(old, mode.nudged(old, WEST, null, true), -1, 0, 0);
            mode = mode.next();
        }
        assertSame(HologramAdjustStep.ONE, mode);
        moved(old, mode.nudged(old, EAST, null, false), 1, 0, 0);
        moved(old, HologramAdjustStep.TEN.nudged(old, UP, null, false), 0, 10, 0);
        moved(old, HologramAdjustStep.CHUNK.nudged(old, NORTH, null, false), 0, 0, -16);
    }

    @Test
    void noSelectionOrInvalidDirectionDoesNotImplicitlyMoveTheCurrentProjection() {
        var old = group();
        var empty = old.focus(
            0,
            old.groups()
                .selection(0));
        assertNull(bounds(empty));
        assertArrayEquals(box(empty.current()), HologramAdjustStep.bounds(empty, 1, HologramAdjustStepTest::box));
        assertSame(empty, HologramAdjustStep.centered(empty, box(empty.current()), true));
        assertSame(empty, HologramAdjustStep.ONE.nudged(empty, EAST, null, false));
        assertSame(old, HologramAdjustStep.TEN.nudged(old, new int[] { 1, 0, 1 }, null, false));
        assertSame(old, HologramAdjustStep.BUILDING.nudged(old, EAST, null, false));
    }

    @Test
    void withoutAWorldNeitherDisplayNorCommandsInventAPlacement() {
        var adjust = HologramAdjust.INSTANCE;
        assertNull(adjust.selectionBounds());
        adjust.align(false);
        adjust.align(true);
        adjust.cycleStep();
        assertEquals("1", adjust.stepLabel());
    }

    @Test
    void wholeMoveIsRejectedOnAnUnloadedOrOverlappingSiblingAndReplaysAsOneSnapshot() {
        var old = new HologramGroupLayout(
            at(0, 64, 0),
            Arrays.asList(at(6, 64, 0), at(19, 64, 0)),
            HologramPlacementGroups.SINGLE.toggle(1));
        var conflict = HologramAdjustStep.BUILDING.nudged(old, EAST, bounds(old), false);
        assertEquals(HologramGroupLayout.Problem.OVERLAP, conflict.check(3, HologramAdjustStepTest::box, b -> true));
        var west = HologramAdjustStep.BUILDING.nudged(old, WEST, bounds(old), false);
        assertEquals(HologramGroupLayout.Problem.OUTSIDE, west.check(3, HologramAdjustStepTest::box, b -> b[0] < -6));
        assertEquals(HologramGroupLayout.Problem.NONE, west.check(3, HologramAdjustStepTest::box, b -> true));
        assertArrayEquals(
            new int[] { 0, 64, 0 },
            old.current()
                .anchor());
        assertArrayEquals(
            new int[] { 6, 64, 0 },
            old.spot(1)
                .anchor());
        var history = new HologramGroupLayout.History();
        history.record(old);
        assertSame(old, history.travel(false, west));
        assertNull(history.peek(false));
        assertSame(west, history.travel(true, old));
    }
}
