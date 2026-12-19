// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.client.hologram;

import net.minecraft.client.renderer.Tessellator;

import org.lwjgl.opengl.GL11;

/** One pointer gesture. A dragged pointer returning to the dead zone cancels instead of becoming a click. */
final class HologramHatchDrag {

    static final int CLICK = -1, CANCEL = -2;
    private static final int THRESHOLD = 7;
    final int index, x, y;
    private final double[] right = new double[6], down = new double[6];
    private int facing = CLICK;

    HologramHatchDrag(int index, int x, int y, double yaw, double pitch, int[] legal) {
        this.index = index;
        this.x = x;
        this.y = y;
        HologramGizmo axes = new HologramGizmo();
        axes.project(0, 0, yaw, pitch);
        for (int face : legal) {
            if (face < 0 || face > 5) continue;
            // Forge pairs down/up, north/south, west/east. The gizmo projects the positive X, Y, Z axes.
            double[] end = axes.end((face / 2 + 1) % 3);
            double length = Math.hypot(end[0], end[1]);
            if (length < 8) continue;
            double sign = face % 2 == 0 ? -1 : 1;
            right[face] = sign * end[0] / length;
            down[face] = sign * end[1] / length;
        }
    }

    int update(int mx, int my) {
        double dx = mx - x, dy = my - y;
        double distance = Math.hypot(dx, dy);
        if (distance < THRESHOLD) return facing = facing == CLICK ? CLICK : CANCEL;
        double best = 0, second = 0;
        int direction = CANCEL;
        for (int i = 0; i < 6; i++) {
            double dot = (dx * right[i] + dy * down[i]) / distance;
            if (dot > best) {
                second = best;
                best = dot;
                direction = i;
            } else second = Math.max(second, dot);
        }
        // Reject off-axis gestures and projections where two faces overlap or the pointer bisects them.
        return facing = best >= .85 && best - second > .035 ? direction : CANCEL;
    }

    int facing() {
        return facing;
    }

    void draw() {
        GL11.glPushAttrib(GL11.GL_ALL_ATTRIB_BITS);
        try {
            GL11.glDisable(GL11.GL_TEXTURE_2D);
            GL11.glDisable(GL11.GL_DEPTH_TEST);
            GL11.glLineWidth(2);
            Tessellator t = Tessellator.instance;
            t.startDrawing(GL11.GL_LINES);
            for (int i = 0; i < 6; i++) {
                double dx = right[i], dy = down[i];
                if (dx == 0 && dy == 0) continue;
                int length = facing == i ? 38 : 26;
                double tx = x + length * dx, ty = y + length * dy;
                t.setColorOpaque_I(facing == i ? 0xffd469 : 0x82dfe4);
                t.addVertex(x + 4 * dx, y + 4 * dy, 22);
                t.addVertex(tx, ty, 22);
                for (int sign = -1; sign <= 1; sign += 2) {
                    t.addVertex(tx, ty, 22);
                    t.addVertex(tx - 6 * dx + sign * 4 * dy, ty - 6 * dy - sign * 4 * dx, 22);
                }
            }
            t.draw();
        } finally {
            GL11.glPopAttrib();
        }
    }
}
