// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.client.hologram;

import java.util.function.Supplier;

import com.miaokatze.miaokatzecore.api.camera.CameraPose;

/** Passive placement preview updates independently of the modifier required to commit a placement click. */
final class HologramPlacementPointer {

    private int[] anchor;

    int[] preview(boolean navigating, Supplier<int[]> target) {
        if (!navigating) {
            int[] next = target.get();
            anchor = next == null ? null : next.clone();
        }
        return anchor == null ? null : anchor.clone();
    }

    void clear() {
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
