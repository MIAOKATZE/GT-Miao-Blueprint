// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.client.hologram;

import com.miaokatze.miaokatzecore.api.camera.CameraPose;
import com.miaokatze.miaokatzecore.client.camera.CameraSmoothing;
import com.miaokatze.miaokatzecore.client.camera.hud.InsetFrustum;

/** A projection-relative pan survives edits. Only the first view samples the player's heading. */
final class HologramInsetView {

    private CameraPose start;
    private int zoom;
    private long last;
    private double dx, dy, dz;
    private int cut;
    private boolean sliced;

    double x, y, z, yaw, pitch, scale;
    double ceiling = Double.POSITIVE_INFINITY;

    void focus() {
        dx = dy = dz = 0;
        zoom = 0;
        if (start != null) {
            yaw = -Math.toRadians(start.yawDegrees());
            pitch = Math.toRadians(start.pitchDegrees());
        }
    }

    void rotate(int mx, int my) {
        yaw -= Math.toRadians(mx * .55);
        pitch = Math.max(.05, Math.min(Math.PI * .5, pitch + Math.toRadians(my * .45)));
    }

    void pan(InsetFrustum image, int mx, int my, int width, int height) {
        var delta = image.pixelDelta(mx, my, width, height);
        dx -= delta.xCoord;
        dy -= delta.yCoord;
        dz -= delta.zCoord;
    }

    void toggleSlice() {
        sliced = !sliced;
    }

    void scroll(int steps, boolean depth) {
        if (depth) {
            sliced = true;
            cut = Math.max(-256, Math.min(256, cut + steps));
        } else zoom = Math.max(-6, Math.min(18, zoom + steps));
    }

    void scrollAt(InsetFrustum image, int px, int py, int width, int height, int steps, boolean depth) {
        int before = zoom;
        scroll(steps, depth);
        if (image == null || before == zoom) return;
        var offset = image.pixelDelta(px + .5 - width * .5, py + .5 - height * .5, width, height);
        double shift = 1 - Math.pow(1.18, before - zoom);
        // Shift both ends of the follow animation so the point under the pointer stays put.
        x += offset.xCoord * shift;
        y += offset.yCoord * shift;
        z += offset.zCoord * shift;
        dx += offset.xCoord * shift;
        dy += offset.yCoord * shift;
        dz += offset.zCoord * shift;
    }

    InsetFrustum frame(float playerYaw, double[] b, int width, int height, long now) {
        return frame(playerYaw, b, width, height, now, false);
    }

    InsetFrustum frame(float playerYaw, double[] b, int width, int height, long now, boolean projection) {
        double ax = (b[0] + b[3]) * .5, ay = (b[1] + b[4]) * .5, az = (b[2] + b[5]) * .5;
        if (start == null) {
            start = HologramIsometricCamera.entryPose(playerYaw, b);
            focus();
            x = ax;
            y = ay;
            z = az;
        }
        double dt = Math.max(0, now - last) * 1e-9;
        last = now;
        x = follow(x, ax + dx, dt);
        y = follow(y, ay + dy, dt);
        z = follow(z, az + dz, dt);
        scale = HologramIsometricCamera.fitScale(start, b, width, height, height / 7.5) * .5 * Math.pow(1.18, zoom);
        ceiling = sliced ? Math.max(1, Math.min(256, Math.floor(ay) + 1 + cut)) : Double.POSITIVE_INFINITY;
        return new InsetFrustum(
            x,
            y,
            z,
            width * .5 / scale,
            height * .5 / scale,
            yaw,
            pitch,
            projection ? Double.POSITIVE_INFINITY : ceiling);
    }

    private static double follow(double from, double to, double dt) {
        return Math.abs(to - from) < .001 ? to : CameraSmoothing.approach(from, to, dt, .065);
    }
}
