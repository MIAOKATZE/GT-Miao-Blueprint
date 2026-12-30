// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.client.hologram;

import net.minecraftforge.common.util.ForgeDirection;

import com.miaokatze.gtmb.testutil.SimpleAssert;

public final class HologramHatchDragRegression {

    private HologramHatchDragRegression() {}

    public static void run() {
        int[] all = { 0, 1, 2, 3, 4, 5 };
        double pitch = Math.atan(1 / Math.sqrt(2));
        for (int quarter = 0; quarter < 4; quarter++) {
            double yaw = Math.PI / 4 + quarter * Math.PI / 2;
            for (double tilt : new double[] { pitch, -pitch }) {
                var frame = new HologramEditorCameraFrame(0, 0, 200, 200, yaw, tilt, 1, 0, 0, 0, 4);
                for (var face : ForgeDirection.VALID_DIRECTIONS) {
                    var drag = new HologramHatchDrag(19, 100, 100, yaw, tilt, all);
                    var end = frame.projectScreen(face.offsetX, face.offsetY, face.offsetZ);
                    SimpleAssert.eq(HologramHatchDrag.CLICK, drag.update(104, 103), "click tolerates small motion");
                    SimpleAssert.eq(
                        face.ordinal(),
                        drag.update((int) Math.round(end[0]), (int) Math.round(end[1])),
                        "drag along the visible face at any isometric quarter turn");
                    SimpleAssert.eq(19, drag.index, "crossing another cell keeps the pressed index");
                    SimpleAssert.eq(HologramHatchDrag.CANCEL, drag.update(100, 100), "dragging back cancels");
                }
            }
        }
        var overlap = new HologramHatchDrag(0, 0, 0, 0, pitch, all);
        SimpleAssert.eq(HologramHatchDrag.CANCEL, overlap.update(0, 42), "coincident axes are ambiguous");
        var invalid = new HologramHatchDrag(0, 0, 0, Math.PI / 4, pitch, new int[] { 1 });
        SimpleAssert.eq(HologramHatchDrag.CANCEL, invalid.update(0, 42), "never snap to the opposite legal face");
        var flat = new HologramHatchDrag(0, 0, 0, 0, 0, new int[] { 2, 3 });
        SimpleAssert.eq(HologramHatchDrag.CANCEL, flat.update(0, 42), "a depth-only face has no screen direction");
        var tied = new HologramHatchDrag(0, 0, 0, Math.PI / 4, pitch, all);
        SimpleAssert.eq(HologramHatchDrag.CANCEL, tied.update(42, 0), "a bisector cannot choose either face");
    }
}
