// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.client.hologram;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import com.miaokatze.gtmb.client.hologram.HologramAdjustGizmo.Handle;
import com.miaokatze.gtmb.client.hologram.HologramAdjustGizmo.Point;

class HologramAdjustGizmoTest {

    @Test
    void layoutsAllowTouchingEdgesAndTreatAFullTurnAsOnePose() {
        for (int n = -8; n <= 8; n++) {
            double[] original = { -3, 0, -5, 3, 4, 5 };
            double[] moved = { n - 3, 0, -5, n + 3, 4, 5 };
            assertEquals(Math.abs(n) < 6, HologramAdjust.intersects(original, moved));
            assertEquals(Math.abs(n) < 6, HologramAdjust.intersects(moved, original));
        }
        var start = new HologramPlacementQueue.Spot(1, 2, 3, new com.miaokatze.gtmb.hologram.HologramPreviewPose());
        var pose = start.pose();
        for (int i = 0; i <= 8; i++) {
            assertEquals(i % 4 == 0, HologramAdjust.same(start, new HologramPlacementQueue.Spot(1, 2, 3, pose)));
            assertFalse(HologramAdjust.same(start, new HologramPlacementQueue.Spot(1, 2, 4, pose)));
            pose = pose.turn(false);
        }
    }

    private static HologramAdjustGizmo view(double scale) {
        return new HologramAdjustGizmo(
            new Point(0, 0),
            new Point(scale, 0),
            new Point(0, 0),
            new Point(0, scale),
            new int[3],
            new double[] { -21, 0, 7, -16, 4, 10 });
    }

    @Test
    void projectedHandlesRemainPickableAtCardinalYawAndOverhead() {
        for (int pitch = 15; pitch <= 90; pitch += 5) for (int yaw = 0; yaw < 360; yaw += 3) {
            double a = Math.toRadians(yaw), b = Math.toRadians(pitch);
            var gizmo = new HologramAdjustGizmo(
                new Point(0, 0),
                new Point(Math.cos(a), Math.sin(a) * Math.sin(b)),
                new Point(0, -Math.cos(b)),
                new Point(-Math.sin(a), Math.cos(a) * Math.sin(b)),
                new int[3],
                new double[6]);
            for (var handle : new Handle[] { Handle.X, Handle.Y, Handle.Z }) {
                int[] p = gizmo.point(handle);
                assertEquals(handle, gizmo.hit(p[0], p[1], true), pitch + " / " + yaw);
            }
            var body = gizmo.begin(Handle.BODY, 31, 22, false);
            body.update(52, 56, false, false);
            assertEquals(0, body.dy);
        }
    }

    @Test
    void shiftRebasesAtVisibleDeltaAndRetainsFractionalMotion() {
        var drag = view(4).begin(Handle.X, 0, 0, false);
        drag.update(9, 13, false, false);
        assertEquals(2, drag.dx);
        for (int x = 10; x <= 25; x++) drag.update(x, 32, true, true);
        assertEquals(3, drag.dx);
        drag.update(29, 48, false, false);
        assertEquals(4, drag.dx);
        assertEquals(0, drag.dz);
        assertEquals(0, drag.dy);
    }

    @Test
    void negativeExclusiveEdgeUsesContinuousReleaseDistanceAndShiftDisablesSnap() {
        var drag = view(4).begin(Handle.X, 0, 0, false);
        drag.update(4, 0, false, true);
        assertTrue(drag.snapped);
        assertEquals(0, drag.dx);
        drag.update(8, 0, false, true);
        assertTrue(drag.snapped);
        drag.update(9, 0, false, true);
        assertFalse(drag.snapped);
        assertEquals(2, drag.dx);
        drag.update(16, 0, false, true);
        assertEquals(5, drag.dx);
        drag.update(16, 0, true, true);
        assertFalse(drag.snapped);
        assertEquals(5, drag.dx);
        drag.update(0, 0, true, true);
        assertEquals(4, drag.dx);
        for (int i = 0; i < 3; i++) {
            drag.update(0, 0, false, true);
            assertFalse(drag.snapped);
            assertEquals(4, drag.dx);
        }
        drag.update(1, 0, false, true);
        assertTrue(drag.snapped);
        assertEquals(5, drag.dx);
    }

    @Test
    void ringUsesWorldHandednessAndHysteresisAcrossAngleWrap() {
        var gizmo = view(8);
        int[] origin = gizmo.ringPoint(170);
        var drag = gizmo.begin(Handle.RING, origin[0], origin[1], false);
        int[] degrees = { 216, 224, 216, 205, 170, 80, -10, -100, -190 };
        int[] turns = { 0, 1, 1, 0, 0, -1, -2, -3, -4 };
        for (int i = 0; i < degrees.length; i++) {
            int[] xy = gizmo.ringPoint(degrees[i]);
            drag.update(xy[0], xy[1], false, false);
            assertEquals(turns[i], drag.turns);
        }
    }
}
