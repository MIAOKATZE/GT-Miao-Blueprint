// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.client.hologram;

import java.nio.FloatBuffer;

import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;

import com.miaokatze.miaokatzecore.api.camera.CameraBasis;
import com.miaokatze.miaokatzecore.api.camera.CameraPose;
import com.miaokatze.miaokatzecore.api.camera.OrthographicProjection;
import com.miaokatze.miaokatzecore.client.camera.WorldCameras;

/** A short non-interactive lens transition. Core owns the pose, render scope and final pickable frame. */
public final class HologramCameraRise {

    static final long DURATION = 950_000_000L;
    private static final double MIN_FOCUS = 4;
    private final FloatBuffer matrix = BufferUtils.createFloatBuffer(16);
    private final CameraBasis start;
    private final double tangent;
    private long began;
    private double focus;
    private boolean sampled, clearOfPlayer;

    boolean clearOfPlayer() {
        return clearOfPlayer;
    }

    HologramCameraRise(CameraPose eye, double fov) {
        start = new CameraBasis(eye);
        tangent = Math.tan(Math.toRadians(Math.max(1, Math.min(175, fov))) / 2);
    }

    static double nearestYaw(double degrees) {
        return 90 * Math.floor(degrees / 90) + 45;
    }

    WorldCameras.View sample(long now, CameraPose target, OrthographicProjection end) {
        CameraPose eye = start.pose();
        if (!sampled) {
            began = now;
            // Keep an already centered building on the focus plane as perspective fades.
            // A fixed near plane would magnify distant blueprints halfway through the rise.
            double depth = (target.anchorX() - eye.anchorX()) * start.forwardX()
                + (target.anchorY() - eye.anchorY()) * start.forwardY()
                + (target.anchorZ() - eye.anchorZ()) * start.forwardZ();
            focus = Math.max(MIN_FOCUS, Math.min(depth, end.depthOffset() * .5));
            sampled = true;
        }
        if (now - began >= DURATION) return null;
        double t = Math.max(0, (double) (now - began) / DURATION);
        double u = t * t * (3 - 2 * t);
        double remaining = 1 - u;
        clearOfPlayer = u > .20;
        double offset = focus * remaining;
        // At the focus plane w=1 throughout. Perspective fades by reducing the slope of w with depth.
        double height = focus * tangent * Math.pow(end.halfHeight() / (focus * tangent), u);
        double slope = remaining * remaining * tangent / height;
        double base = (1 - remaining * remaining) / end.depthOffset();
        double distance = 1 / (slope + base);
        // Drive eye height independently of the initial look angle. Pulling back along an upward
        // sight line would otherwise send the camera down through the player before it rises.
        double tilt = remaining * remaining * remaining;
        double elevation = target.pitchDegrees() * (1 - tilt);
        double pitch = elevation + tilt * start.pose()
            .pitchDegrees();
        double lift = start.forwardY() > 0
            ? distance * (Math.sin(Math.toRadians(elevation)) - Math.sin(Math.toRadians(pitch)))
            : offset * start.forwardY();
        CameraPose pose = new CameraPose(
            eye.anchorX() + u * (target.anchorX() - eye.anchorX()) + offset * start.forwardX(),
            eye.anchorY() + u * (target.anchorY() - eye.anchorY()) + lift,
            eye.anchorZ() + u * (target.anchorZ() - eye.anchorZ()) + offset * start.forwardZ(),
            target.yawDegrees() + remaining * (start.pose()
                .yawDegrees() - target.yawDegrees()),
            pitch);
        double width = height * end.halfWidth() / end.halfHeight();
        double near = end.near(), far = end.far();
        double intercept = distance * base;
        double nearW = intercept + near * slope;
        double depthScale = (nearW + intercept + far * slope) / (far - near);
        matrix.put(0, (float) (1 / width));
        matrix.put(5, (float) (1 / height));
        matrix.put(10, (float) -depthScale);
        matrix.put(11, (float) -slope);
        matrix.put(14, (float) (-nearW - near * depthScale));
        matrix.put(15, (float) intercept);
        return new WorldCameras.View(pose, new OrthographicProjection(width, height, distance, near, far), true);
    }

    FloatBuffer lens() {
        return matrix.asReadOnlyBuffer();
    }

    void applyLens() {
        if (!sampled) return;
        GL11.glMatrixMode(GL11.GL_PROJECTION);
        GL11.glLoadMatrix(matrix);
        GL11.glMatrixMode(GL11.GL_MODELVIEW);
    }

    public static void afterCameraSetup() {
        HologramIsometricCamera.INSTANCE.applyEntryLens();
    }
}
