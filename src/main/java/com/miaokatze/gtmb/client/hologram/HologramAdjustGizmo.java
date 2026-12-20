// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.client.hologram;

import net.minecraft.client.Minecraft;

import org.lwjgl.opengl.GL11;

import com.github.bsideup.jabel.Desugar;
import com.miaokatze.gtmb.hologram.HologramPreviewPose;
import com.miaokatze.miaokatzecore.api.camera.ViewportCoordinates;
import com.miaokatze.miaokatzecore.client.camera.CameraFrame;

/** Screen geometry of a locked placement. All distances are scaled GUI pixels. */
final class HologramAdjustGizmo {

    enum Handle {
        NONE,
        BODY,
        X,
        Y,
        Z,
        RING
    }

    @Desugar
    record Point(double x, double y) {

        Point add(Point v, double factor) {
            return new Point(x + factor * v.x, y + factor * v.y);
        }

        double length() {
            return Math.hypot(x, y);
        }

        double cross(Point v) {
            return x * v.y - y * v.x;
        }

        int[] pixels() {
            return new int[] { (int) Math.round(x), (int) Math.round(y) };
        }
    }

    private static final Point[] CIRCLE = new Point[64];
    static {
        for (int i = 0; i < CIRCLE.length; i++) {
            double angle = i * 2 * Math.PI / CIRCLE.length;
            CIRCLE[i] = new Point(Math.cos(angle), Math.sin(angle));
        }
    }

    private static final Handle[] AXES = { Handle.X, Handle.Y, Handle.Z };
    private static final int GOLD = 0xffc54c, CYAN = 0x5be8f4;
    private final Point center;
    private final Point[] unit, tip = new Point[3], corners = new Point[8], ring = new Point[CIRCLE.length];
    private final double[] bounds;
    private final double determinant, radius;
    private final boolean detached;

    HologramAdjustGizmo(CameraFrame frame, HologramState state, int[] anchor, HologramPreviewPose pose) {
        this(
            frame,
            new ViewportCoordinates(0, 0, frame.scaledWidth(), frame.scaledHeight()),
            anchor,
            HologramAdjustPick.bounds(state, anchor, pose));
    }

    private HologramAdjustGizmo(CameraFrame frame, ViewportCoordinates viewport, int[] anchor, double[] bounds) {
        this(
            project(frame, viewport, anchor, 0, 0, 0),
            project(frame, viewport, anchor, 1, 0, 0),
            project(frame, viewport, anchor, 0, 1, 0),
            project(frame, viewport, anchor, 0, 0, 1),
            anchor,
            bounds);
    }

    private static Point project(CameraFrame frame, ViewportCoordinates viewport, int[] anchor, int x, int y, int z) {
        var p = frame.project(anchor[0] + .5 + x, anchor[1] + .5 + y, anchor[2] + .5 + z);
        return new Point(viewport.screenX(p.ndcX()), viewport.screenY(p.ndcY()));
    }

    HologramAdjustGizmo(Point center, Point x, Point y, Point z, int[] anchor, double[] bounds) {
        this.center = center;
        this.bounds = bounds;
        unit = new Point[] { x.add(center, -1), y.add(center, -1), z.add(center, -1) };
        determinant = unit[0].cross(unit[2]);
        double scale = Math.hypot(unit[0].x, unit[2].x);
        boolean lift = unit[1].length() < scale * .24;
        if (lift) unit[1] = new Point(0, -Math.max(8, scale));
        for (int i = 0; i < 3; i++) {
            double length = unit[i].length();
            if (length >= scale * .2) tip[i] = center.add(unit[i], 35 / length);
        }
        // At cardinal yaw a horizontal axis can project straight up over Y. Separate the lift control.
        boolean overlap = false;
        for (int i = 0; i <= 2; i += 2) {
            if (tip[i] != null && tip[i].y < center.y && Math.abs(tip[i].x - center.x) < 14) overlap = true;
        }
        detached = lift || overlap;
        if (detached) tip[1] = new Point(center.x + 38, center.y - 70);
        for (int i = 0; i < corners.length; i++) {
            Point corner = center;
            for (int j = 0; j < 3; j++) {
                Point axis = j == 1 ? y.add(center, -1) : unit[j];
                corner = corner.add(axis, bounds[j + ((i >> j & 1) * 3)] - anchor[j] - .5);
            }
            corners[i] = corner;
        }
        double pitch = Math.abs(determinant) / (scale * scale);
        radius = pitch < .2 ? 0 : Math.min(90, Math.max(58, 43 / pitch)) / scale;
        for (int i = 0; i < ring.length; i++) ring[i] = circle(CIRCLE[i]);
    }

    private Point circle(double angle) {
        return circle(new Point(Math.cos(angle), Math.sin(angle)));
    }

    private Point circle(Point direction) {
        return new Point(
            center.x + radius * (unit[0].x * direction.x + unit[2].x * direction.y),
            center.y + radius * (unit[0].y * direction.x + unit[2].y * direction.y));
    }

    int[] ringPoint(double degrees) {
        return radius == 0 ? null : circle(Math.toRadians(degrees)).pixels();
    }

    int[] point(Handle handle) {
        if (handle == Handle.RING) return ringPoint(45);
        if (handle == Handle.BODY) return corners[0].pixels();
        for (int i = 0; i < 3; i++) if (AXES[i] == handle && tip[i] != null) return tip[i].pixels();
        return null;
    }

    int[] offset(int dx, int dy, int dz) {
        return new Point(0, 0).add(unit[0], dx)
            .add(unit[1], dy)
            .add(unit[2], dz)
            .pixels();
    }

    private Point start(int i) {
        if (detached && i == 1) return new Point(tip[i].x, tip[i].y + 16);
        return center.add(unit[i], 8 / unit[i].length());
    }

    private static double distance(int x, int y, Point a, Point b) {
        return HologramGizmo.distance(x, y, a.x, a.y, b.x, b.y);
    }

    Handle hit(int x, int y, boolean selected) {
        if (selected) {
            Handle result = Handle.NONE;
            double best = 5;
            for (int i = 0; i < 3; i++) {
                if (tip[i] == null) continue;
                double d = distance(x, y, start(i), tip[i]);
                Point text = label(i);
                d = Math.min(d, distance(x, y, text, text));
                if (d < best) {
                    best = d;
                    result = AXES[i];
                }
            }
            if (result != Handle.NONE) return result;
            if (radius > 0) for (int i = 0; i < ring.length; i++) {
                if (distance(x, y, ring[i], ring[(i + 1) % ring.length]) <= 4) return Handle.RING;
            }
            if (distance(x, y, center, center) <= 5) return Handle.BODY;
        }
        for (int i = 0; i < 8; i++) for (int bit = 1; bit <= 4; bit <<= 1) {
            if ((i & bit) == 0 && distance(x, y, corners[i], corners[i | bit]) <= 3) return Handle.BODY;
        }
        return Handle.NONE;
    }

    Drag begin(Handle handle, int x, int y, boolean shift) {
        return new Drag(handle, x, y, shift);
    }

    private double angle(int x, int y) {
        Point delta = new Point(x - center.x, y - center.y);
        if (delta.length() < 5) return Double.NaN;
        return Math.atan2(unit[0].cross(delta) / determinant, delta.cross(unit[2]) / determinant);
    }

    final class Drag {

        final Handle handle;
        int dx, dy, dz, turns;
        boolean snapped;
        private boolean fine, resumeOnMotion;
        private int lastX, lastY;
        private final double startAngle;
        private double rawX, rawY, rawZ, radians, previous;
        private final Snap snapX = new Snap(0), snapZ = new Snap(2);

        private Drag(Handle handle, int x, int y, boolean shift) {
            this.handle = handle;
            lastX = x;
            lastY = y;
            fine = shift;
            startAngle = previous = angle(x, y);
        }

        void update(int x, int y, boolean shift, boolean snap) {
            Point move = new Point(x - lastX, y - lastY);
            lastX = x;
            lastY = y;
            if (handle == Handle.RING) {
                double current = angle(x, y);
                if (Double.isFinite(current) && Double.isFinite(previous)) {
                    radians += Math.IEEEremainder(current - previous, 2 * Math.PI);
                    double degrees = Math.toDegrees(radians);
                    while (degrees > turns * 90 + 50) turns++;
                    while (degrees < turns * 90 - 50) turns--;
                }
                previous = current;
                return;
            }
            if (fine != shift) {
                rawX = dx;
                rawY = dy;
                rawZ = dz;
                fine = shift;
                resumeOnMotion = !shift;
            }
            if (resumeOnMotion && move.x == 0 && move.y == 0) return;
            resumeOnMotion = false;
            double speed = fine ? .25 : 1;
            // Orthographic rays are parallel. Inverting this projected basis cancels the grab height exactly.
            if (handle == Handle.BODY && radius > 0) {
                rawX += speed * move.cross(unit[2]) / determinant;
                rawZ += speed * unit[0].cross(move) / determinant;
            } else {
                for (int i = 0; i < 3; i++) if (handle == AXES[i] && tip[i] != null) {
                    Point v = unit[i];
                    double distance = speed * (move.x * v.x + move.y * v.y) / (v.x * v.x + v.y * v.y);
                    if (i == 0) rawX += distance;
                    if (i == 1) rawY += distance;
                    if (i == 2) rawZ += distance;
                }
            }
            dx = snapX.resolve(rawX, snap && !fine && (handle == Handle.BODY || handle == Handle.X));
            dy = (int) Math.round(rawY);
            dz = snapZ.resolve(rawZ, snap && !fine && (handle == Handle.BODY || handle == Handle.Z));
            snapped = snapX.active || snapZ.active;
        }
    }

    private final class Snap {

        final int axis;
        boolean active;
        int target, edge;

        Snap(int axis) {
            this.axis = axis;
        }

        int resolve(double raw, boolean enabled) {
            double pixels = unit[axis].length();
            if (enabled && active && Math.abs(raw - target) <= Math.min(2, 10 / pixels)) return target;
            active = false;
            if (enabled) {
                double best = Math.min(1, 6 / pixels);
                for (int i = axis; i <= axis + 3; i += 3) {
                    int candidate = (int) (16 * Math.round((bounds[i] + raw) / 16) - bounds[i]);
                    double distance = Math.abs(candidate - raw);
                    if (distance <= best && (!active || distance < best)) {
                        best = distance;
                        active = true;
                        target = candidate;
                        edge = i;
                    }
                }
            }
            return active ? target : (int) Math.round(raw);
        }
    }

    void draw(int x, int y, boolean selected, Drag drag) {
        Handle hot = drag == null ? hit(x, y, selected) : drag.handle;
        GL11.glPushAttrib(GL11.GL_ALL_ATTRIB_BITS);
        try {
            GL11.glDisable(GL11.GL_TEXTURE_2D);
            GL11.glDisable(GL11.GL_DEPTH_TEST);
            GL11.glDisable(GL11.GL_LIGHTING);
            GL11.glEnable(GL11.GL_BLEND);
            GL11.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
            GL11.glLineWidth(1.5f);
            GL11.glBegin(GL11.GL_LINES);
            color(CYAN, selected || hot == Handle.BODY ? .9f : .45f);
            for (int i = 0; i < 8; i++) for (int bit = 1; bit <= 4; bit <<= 1) {
                if ((i & bit) == 0) line(corners[i], corners[i | bit]);
            }
            GL11.glEnd();
            if (!selected) return;
            GL11.glLineWidth(2.5f);
            GL11.glBegin(GL11.GL_LINES);
            if (drag != null && drag.snapped) {
                color(GOLD, 1);
                guide(drag.snapX, 2);
                guide(drag.snapZ, 0);
            }
            if (radius > 0) {
                color(hot == Handle.RING ? 0xffefae : GOLD, hot == Handle.RING ? 1 : .85f);
                for (int i = 0; i < ring.length; i++) line(ring[i], ring[(i + 1) % ring.length]);
                if (drag != null && drag.handle == Handle.RING) {
                    color(0xffffff, .65f);
                    line(center, circle(drag.startAngle));
                    color(GOLD, 1);
                    line(center, circle(drag.startAngle + drag.turns * Math.PI / 2));
                }
            }
            color(CYAN, 1);
            line(new Point(center.x - 4, center.y), new Point(center.x + 4, center.y));
            line(new Point(center.x, center.y - 4), new Point(center.x, center.y + 4));
            for (int i = 0; i < 3; i++) if (tip[i] != null) {
                color(AXES[i] == hot ? 0xffffff : HologramGizmo.COLORS[i], 1);
                Point a = start(i), b = tip[i];
                line(a, b);
                arrow(a, b);
                if (i == 1 && detached) arrow(b, a);
            }
            GL11.glEnd();
            GL11.glEnable(GL11.GL_TEXTURE_2D);
            var font = Minecraft.getMinecraft().fontRenderer;
            for (int i = 0; i < 3; i++) if (tip[i] != null) {
                Point p = label(i);
                font.drawStringWithShadow(
                    AXES[i].name(),
                    (int) Math.round(p.x) - 3,
                    (int) Math.round(p.y) - 4,
                    AXES[i] == hot ? 0xffffffff : HologramGizmo.COLORS[i]);
            }
        } finally {
            GL11.glPopAttrib();
        }
    }

    private Point label(int i) {
        if (i == 1 && detached) return new Point(tip[i].x + 9, tip[i].y + 8);
        return tip[i].add(unit[i], 8 / unit[i].length());
    }

    private void guide(Snap snap, int along) {
        if (!snap.active) return;
        int corner = snap.edge < 3 ? 0 : 1 << snap.axis;
        Point axis = unit[along];
        double extension = 18 / axis.length();
        line(corners[corner].add(axis, -extension), corners[corner | 1 << along].add(axis, extension));
    }

    private static void arrow(Point a, Point b) {
        Point d = b.add(a, -1);
        Point base = b.add(d, -7 / d.length());
        Point normal = new Point(-d.y, d.x);
        line(b, base.add(normal, 3.5 / d.length()));
        line(b, base.add(normal, -3.5 / d.length()));
    }

    private static void color(int rgb, float alpha) {
        GL11.glColor4f((rgb >> 16 & 255) / 255f, (rgb >> 8 & 255) / 255f, (rgb & 255) / 255f, alpha);
    }

    private static void line(Point a, Point b) {
        GL11.glVertex2d(a.x, a.y);
        GL11.glVertex2d(b.x, b.y);
    }
}
