// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.client.hologram;

import java.util.function.Supplier;

import com.miaokatze.miaokatzecore.api.camera.CameraPose;

/** Passive placement preview updates independently of the modifier required to commit a placement click. */
final class HologramPlacementPointer {

    private int[] anchor;
    private boolean held;
    private int heldX, heldY, heldPlane;

    // Reframing changes the ray under a stationary cursor. Resume passive targeting on the next aiming input.
    void hold(int x, int y, int plane) {
        held = anchor != null;
        heldX = x;
        heldY = y;
        heldPlane = plane;
    }

    boolean held() {
        return held;
    }

    boolean holding(int x, int y, int plane, boolean floating) {
        if (floating || x != heldX || y != heldY || plane != heldPlane) resume();
        return held;
    }

    void resume() {
        held = false;
    }

    int[] preview(boolean navigating, Supplier<int[]> target) {
        if (!navigating) {
            int[] next = target.get();
            anchor = next == null ? null : next.clone();
        }
        return anchor == null ? null : anchor.clone();
    }

    void clear() {
        resume();
        anchor = null;
    }

    /** Core faces -Z at yaw zero, while vanilla faces +Z. Keep the same clockwise 45° tie for all arrows. */
    static double nudgeYaw(CameraPose pose) {
        return pose.yawDegrees() % 360 + 180;
    }

    static boolean allowsClick(boolean cameraActive, boolean placement, boolean control) {
        return !cameraActive || !placement || control;
    }
}
