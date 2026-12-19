// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.client.hologram;

import com.miaokatze.miaokatzecore.api.camera.CameraBasis;
import com.miaokatze.miaokatzecore.api.camera.CameraPose;
import com.miaokatze.miaokatzecore.api.camera.OrthographicProjection;

public final class HologramCameraRiseRegression {

    private HologramCameraRiseRegression() {}

    public static void run() {
        lockedFraming();
        trackCanalCrossing();
        for (int yaw = -720; yaw <= 720; yaw += 15) {
            double endYaw = HologramCameraRise.nearestYaw(yaw);
            if (Math.abs(endYaw - yaw) > 45 || (endYaw - 45) % 90 != 0) throw new AssertionError("long turn");
            for (int pitch : new int[] { -90, 0, 90 }) {
                var target = new CameraPose(-22.5, 71, .25, endYaw, 35.26439);
                var end = OrthographicProjection.scaled(960, 540, 12, 256);
                var rise = new HologramCameraRise(
                    new CameraPose(target.anchorX(), target.anchorY(), target.anchorZ(), yaw, pitch),
                    70);
                long start = Long.MAX_VALUE - 1234;
                double previous = Double.POSITIVE_INFINITY;
                double previousY = target.anchorY();
                for (int i = 0; i <= 100; i++) {
                    long elapsed = Math.min(HologramCameraRise.DURATION - 1, i * HologramCameraRise.DURATION / 100);
                    var frame = rise.sample(start + elapsed, target, end);
                    var matrix = rise.lens();
                    var view = frame.projection;
                    var basis = new CameraBasis(frame.pose);
                    double eyeY = frame.pose.anchorY() - view.depthOffset() * basis.forwardY();
                    if (eyeY + 1e-9 < previousY) throw new AssertionError("camera dipped");
                    previousY = eyeY;
                    double slope = -matrix.get(11), base = matrix.get(15);
                    if (slope > previous || slope < 0) throw new AssertionError("perspective reversed");
                    previous = slope;
                    near(1, base + slope * view.depthOffset());
                    near(1, matrix.get(0) * view.halfWidth());
                    near(1, matrix.get(5) * view.halfHeight());
                    for (double depth : new double[] { view.near(), view.far() }) {
                        near(
                            depth == view.near() ? -1 : 1,
                            (matrix.get(14) - depth * matrix.get(10)) / (base + depth * slope));
                    }
                    if (i == 0) {
                        near(target.anchorX(), frame.pose.anchorX() - view.depthOffset() * basis.forwardX());
                        near(target.anchorY(), frame.pose.anchorY() - view.depthOffset() * basis.forwardY());
                        near(target.anchorZ(), frame.pose.anchorZ() - view.depthOffset() * basis.forwardZ());
                        near(Math.tan(Math.toRadians(35)), view.halfHeight() / view.depthOffset());
                    }
                    if (i == 100) {
                        near(0, slope);
                        near(end.depthOffset(), view.depthOffset());
                        near(end.halfHeight(), view.halfHeight());
                        near(target.yawDegrees(), frame.pose.yawDegrees());
                        near(target.pitchDegrees(), frame.pose.pitchDegrees());
                    }
                }
                if (rise.sample(start + HologramCameraRise.DURATION, target, end) != null)
                    throw new AssertionError("camera handoff");
            }
        }
    }

    private static void trackCanalCrossing() {
        double yaw = 360 - Math.toDegrees(Math.atan2(15, 33));
        double pitch = Math.toDegrees(Math.atan2(5.12, Math.hypot(15, 33)));
        var eye = new CameraPose(15, 6.62, 33, yaw, pitch);
        var target = new CameraPose(0, 0, 0, 315, 35.26439);
        double[] bounds = { -16.5, -12, -6.5, 16.5, 12, 6.5 };
        double scale = HologramIsometricCamera.entryScale(target, bounds, 640, 360);
        var end = OrthographicProjection.scaled(640, 360, scale, 256);
        var rise = new HologramCameraRise(eye, 70);
        for (int i = 0; i < 100; i++) {
            var view = rise.sample(i * HologramCameraRise.DURATION / 100, target, end);
            var matrix = rise.lens();
            var basis = new CameraBasis(view.pose);
            for (int corner = 0; corner < 8; corner++) {
                double x = bounds[(corner & 1) * 3] - view.pose.anchorX();
                double y = bounds[1 + ((corner >> 1) & 1) * 3] - view.pose.anchorY();
                double z = bounds[2 + ((corner >> 2) & 1) * 3] - view.pose.anchorZ();
                double depth = view.projection.depthOffset() + x * basis.forwardX()
                    + y * basis.forwardY()
                    + z * basis.forwardZ();
                double w = matrix.get(15) - matrix.get(11) * depth;
                double up = x * basis.upX() + y * basis.upY() + z * basis.upZ();
                if (Math.abs(up * matrix.get(5)) > w) throw new AssertionError("cropped turbine at " + i);
            }
        }
    }

    private static void lockedFraming() {
        double[] bounds = { -51, 4, -2, 150, 74, 14 };
        for (int yaw = 45; yaw < 360; yaw += 90) {
            var pose = new CameraPose(49.5, 39, 6, yaw, 35.26439);
            double scale = HologramIsometricCamera.entryScale(pose, bounds, 640, 360);
            if (scale >= 12 || scale <= .4) throw new AssertionError("large blueprint did not fit");
            var basis = new CameraBasis(pose);
            var end = OrthographicProjection.scaled(640, 360, scale, 256);
            for (int i = 0; i < 8; i++) {
                double dx = bounds[(i & 1) * 3] - pose.anchorX();
                double dy = bounds[1 + ((i >> 1) & 1) * 3] - pose.anchorY();
                double dz = bounds[2 + ((i >> 2) & 1) * 3] - pose.anchorZ();
                if (Math.abs(dx * basis.rightX() + dz * basis.rightZ()) > end.halfWidth()
                    || Math.abs(dx * basis.upX() + dy * basis.upY() + dz * basis.upZ()) > end.halfHeight())
                    throw new AssertionError("clipped locked projection");
            }
            var rise = new HologramCameraRise(new CameraPose(-4, 16, -2, yaw, 0), 70);
            var first = rise.sample(0, pose, end);
            near(16, first.pose.anchorY());
            var last = rise.sample(HologramCameraRise.DURATION - 1, pose, end);
            near(49.5, last.pose.anchorX());
            near(39, last.pose.anchorY());
            near(6, last.pose.anchorZ());
        }
    }

    private static void near(double expected, double actual) {
        if (!(Math.abs(expected - actual) < .00001)) throw new AssertionError(expected + " != " + actual);
    }
}
