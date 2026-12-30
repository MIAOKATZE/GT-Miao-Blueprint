// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.client.hologram;

import net.minecraft.client.renderer.Tessellator;
import net.minecraft.item.ItemStack;
import net.minecraftforge.common.util.ForgeDirection;

import org.lwjgl.opengl.GL11;

import com.miaokatze.gtmb.hologram.HologramPreviewPose;
import com.miaokatze.miaokatzecore.client.camera.CameraFrame;

/** One pointer gesture. A dragged pointer returning to the dead zone cancels instead of becoming a click. */
final class HologramHatchDrag {

    static final int CLICK = -1, CANCEL = -2;
    private static final int THRESHOLD = 7;
    final int index, x, y;
    private final double[] right = new double[6], down = new double[6];
    private int facing = CLICK;

    HologramHatchDrag(int index, int x, int y, double yaw, double pitch, int[] legal) {
        this(index, x, y, yaw, pitch, legal, null);
    }

    private HologramHatchDrag(int index, int x, int y, double yaw, double pitch, int[] legal,
        HologramPreviewPose pose) {
        this.index = index;
        this.x = x;
        this.y = y;
        HologramGizmo axes = new HologramGizmo();
        axes.project(0, 0, yaw, pitch);
        for (int face : legal) {
            if (face < 0 || face > 5) continue;
            // Forge pairs down/up, north/south, west/east. The gizmo projects the positive X, Y, Z axes.
            int shown = face;
            if (pose != null) {
                var d = ForgeDirection.getOrientation(face);
                int[] v = pose.apply(d.offsetX, d.offsetY, d.offsetZ);
                shown = v[0] != 0 ? (v[0] > 0 ? 5 : 4) : v[1] != 0 ? (v[1] > 0 ? 1 : 0) : (v[2] > 0 ? 3 : 2);
            }
            double[] end = axes.end((shown / 2 + 1) % 3);
            double length = Math.hypot(end[0], end[1]);
            if (length < 8) continue;
            double sign = shown % 2 == 0 ? -1 : 1;
            right[face] = sign * end[0] / length;
            down[face] = sign * end[1] / length;
        }
    }

    static HologramHatchDrag iso(CameraFrame frame, HologramIsoSite site, HologramState.Cell cell, ItemStack model,
        int x, int y) {
        return world(
            site,
            cell,
            model,
            x,
            y,
            -Math.toRadians(
                frame.pose()
                    .yawDegrees()),
            Math.toRadians(
                frame.pose()
                    .pitchDegrees()));
    }

    static HologramHatchDrag world(HologramIsoSite site, HologramState.Cell cell, ItemStack model, int x, int y,
        double yaw, double pitch) {
        if (cell == null || cell.anchor || !HologramLocalControllerEdits.isNativeHatch(model)) return null;
        try {
            int[] legal = site == null ? HologramIsoStructure.INSTANCE.dragFacings(cell, model)
                : site.screen.siteFacings(cell, model);
            if (legal.length == 0) return null;
            return new HologramHatchDrag(
                cell.index,
                x,
                y,
                yaw,
                pitch,
                legal,
                site == null ? HologramLocalPlacement.INSTANCE.previewPose() : null);
        } catch (java.io.IOException unavailable) {
            return null;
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
            GL11.glDisable(GL11.GL_LIGHTING);
            GL11.glDisable(GL11.GL_CULL_FACE);
            GL11.glLineWidth(2);
            Tessellator t = Tessellator.instance;
            t.startDrawing(GL11.GL_LINES);
            for (int i = 0; i < 6; i++) {
                double dx = right[i], dy = down[i];
                if (dx == 0 && dy == 0 || facing >= 0 && facing != i) continue;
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
            if (facing >= 0) {
                double dx = right[facing], dy = down[facing];
                t.startDrawing(GL11.GL_TRIANGLES);
                t.setColorOpaque_I(0xffcf54);
                for (int sign : new int[] { -1, 1 }) {
                    t.addVertex(x + 42 * dx, y + 42 * dy, 23);
                    t.addVertex(x + 30 * dx + sign * 6 * dy, y + 30 * dy - sign * 6 * dx, 23);
                    t.addVertex(x + 33 * dx, y + 33 * dy, 23);
                }
                t.draw();
            }
        } finally {
            GL11.glPopAttrib();
        }
    }
}
