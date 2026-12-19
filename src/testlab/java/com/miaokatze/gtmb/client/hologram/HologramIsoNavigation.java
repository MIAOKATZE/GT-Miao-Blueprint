// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
package com.miaokatze.gtmb.client.hologram;

import static com.miaokatze.gtmb.hologram.TestLabCommonOps.require;

import java.util.Arrays;

import net.minecraft.client.Minecraft;

import org.lwjgl.input.Mouse;

import com.google.gson.JsonObject;
import com.miaokatze.miaokatzecore.api.camera.CameraPose;
import com.miaokatze.miaokatzecore.api.camera.CameraRay;
import com.miaokatze.miaokatzecore.client.camera.CameraFrame;
import com.miaokatze.miaokatzecore.client.camera.WorldCameraHooks;

/** Observe each command on a later presented frame. All coordinates are bottom-left display pixels. */
final class HologramIsoNavigation implements AutoCloseable {

    private enum Step {
        AIM,
        ZOOM,
        ROTATE,
        PAN,
        FOCUS,
        STANDARD,
        OVERHEAD,
        PLANE,
        LIFT,
        MOVE,
        LOCK,
        NUDGE,
        RESTORE
    }

    private final HologramIsometricCamera camera = HologramIsometricCamera.INSTANCE;
    private final HologramLocalPlacement local = HologramLocalPlacement.INSTANCE;
    private final HologramIsoPointer pointer;
    private final JsonObject receipt;
    private final int[] anchor;
    private Step step = Step.AIM;
    private long start = System.nanoTime();
    private CameraRay zoomRay;
    private int samples, notches, zoomFrames;
    private double previousScale, initialScale, peak, worstDrift;
    private CameraPose dragPose;
    private int dragX, dragY;
    private boolean released;

    HologramIsoNavigation(JsonObject receipt, int[] anchor, CameraFrame frame) throws Exception {
        this.receipt = receipt;
        this.anchor = anchor;
        pointer = new HologramIsoPointer(receipt);
        aim(frame, 10, 19, 69);
    }

    private void aim(CameraFrame frame, int dx, int dy, int dz) throws Exception {
        var p = frame.project(anchor[0] + dx + .5, anchor[1] + dy + .5, anchor[2] + dz + .5);
        require(Math.abs(p.ndcX()) < 1 && Math.abs(p.ndcY()) < 1, "Pointer target offscreen");
        pointer
            .at((int) ((p.ndcX() + 1) * frame.displayWidth() / 2), (int) ((p.ndcY() + 1) * frame.displayHeight() / 2));
    }

    String advance(CameraFrame frame) throws Exception {
        require(frame != null && camera.active() && !Minecraft.getMinecraft().gameSettings.hideGUI, "Missing ISO HUD");
        long ms = (System.nanoTime() - start) / 1_000_000;
        require(ms < 4_000, "Navigation stalled at " + step);
        switch (step) {
            case AIM -> {
                if (ms < 900) return null;
                require(Math.abs(Mouse.getX() - frame.displayWidth() / 2) > 65, "Expected off-center wheel focus");
                zoomRay = frame.ray(Mouse.getX() + .5, Mouse.getY() + .5);
                previousScale = initialScale = scale(frame);
                wheel();
                return next(Step.ZOOM, null);
            }
            case ZOOM -> {
                if (notches < 4 && ms >= notches * 425L) wheel();
                if (ms < 2000) return null;
                require(
                    samples > 4 && peak > scale(frame) && scale(frame) > initialScale,
                    "Missing smooth wheel steps");
                receipt.addProperty("zoomMaxDriftPixels", worstDrift);
                receipt.addProperty("zoomFrames", zoomFrames);
                receipt.addProperty("zoomChanges", samples);
                receipt.addProperty("zoomPeak", peak);
                beginDrag(frame, 1);
                return next(Step.ROTATE, "zoom");
            }
            case ROTATE -> {
                if (!drag(ms, 1, 270, -78)) return null;
                require(
                    Math.abs(
                        Math.IEEEremainder(
                            frame.pose()
                                .yawDegrees() - dragPose.yawDegrees(),
                            360))
                        > 15
                        && frame.pose()
                            .pitchDegrees() > dragPose.pitchDegrees() + 2,
                    "Right drag did not rotate both axes");
                beginDrag(frame, 2);
                return next(Step.PAN, "rotate");
            }
            case PAN -> {
                if (!drag(ms, 2, -158, 54)) return null;
                var p = frame.project(dragPose.anchorX(), dragPose.anchorY(), dragPose.anchorZ());
                double error = Math
                    .hypot(p.ndcX() * frame.displayWidth() / 2 + 158, p.ndcY() * frame.displayHeight() / 2 - 54);
                require(error < 1, "Middle drag missed by " + error + " pixels");
                receipt.addProperty("panErrorPixels", error);
                camera.focusTarget();
                return next(Step.FOCUS, "pan");
            }
            case FOCUS -> {
                if (ms < 1200) return null;
                var p = frame.project(anchor[0] + 20.5, anchor[1] + 28.5, anchor[2] + 39.5);
                require(Math.hypot(p.ndcX(), p.ndcY()) < .01, "Focus missed locked building");
                camera.standardView();
                return next(Step.STANDARD, "focus");
            }
            case STANDARD -> {
                if (ms < 1100) return null;
                var pose = frame.pose();
                require(
                    Math.abs(Math.IEEEremainder(pose.yawDegrees() - 45, 90)) < .001
                        && Math.abs(pose.pitchDegrees() - 35.26439) < .001,
                    "Standard view did not restore diagonal");
                camera.overheadView();
                return next(Step.OVERHEAD, "standard");
            }
            case OVERHEAD -> {
                if (ms < 1200) return null;
                require(
                    Math.abs(
                        frame.pose()
                            .pitchDegrees() - 90)
                        < .001
                        && Math.abs(
                            Math.IEEEremainder(
                                frame.pose()
                                    .yawDegrees(),
                                90))
                            < .001
                        && camera.pickFrame() != null,
                    "Overhead did not align to a cardinal direction");
                aim(frame, 0, 0, 0);
                local.use(true);
                require(!local.locked(), "Could not release the local placement");
                HologramClient.toggleCameraPlane();
                return next(Step.PLANE, "overhead");
            }
            case PLANE -> {
                if (ms < 1000) return null;
                checkPlane(0, 0, 0);
                HologramClient.scrollCameraPlane(1);
                return next(Step.LIFT, "plane");
            }
            case LIFT -> {
                if (ms < 950) return null;
                checkPlane(0, 1, 0);
                aim(frame, 5, 1, 3);
                return next(Step.MOVE, "lift");
            }
            case MOVE -> {
                if (ms < 900) return null;
                checkPlane(5, 1, 3);
                HologramClient.scrollCameraPlane(-1);
                aim(frame, 0, 0, 0);
                return next(Step.LOCK, null);
            }
            case LOCK -> {
                if (ms < 850) return null;
                checkPlane(0, 0, 0);
                local.use(false);
                HologramClient.toggleCameraPlane();
                require(HologramClient.cameraPlaneY() == -1 && local.locked(), "Plane did not release after lock");
                intact();
                receipt.addProperty("planeY", anchor[1]);
                tap(HologramTestLabKey.Key.UP);
                int[] moved = local.anchor();
                int dx = moved[0] - anchor[0], dz = moved[2] - anchor[2];
                var basis = frame.basis();
                require(Math.abs(dx) + Math.abs(dz) == 1 && dx * basis.upX() + dz * basis.upZ() > .5, "Wrong up nudge");
                receipt.addProperty("nudgeX", dx);
                receipt.addProperty("nudgeZ", dz);
                return next(Step.NUDGE, null);
            }
            case NUDGE -> {
                if (ms < 1250) return null;
                tap(HologramTestLabKey.Key.DOWN);
                intact();
                camera.standardView();
                return next(Step.RESTORE, "nudge");
            }
            case RESTORE -> {
                if (ms < 1150) return null;
                intact();
                return "navigated";
            }
            default -> throw new AssertionError(step);
        }
    }

    private void wheel() throws Exception {
        pointer.event(-1, false, ++notches < 4 ? 1 : -1);
    }

    private static double scale(CameraFrame frame) {
        return frame.scaledWidth() / (2 * frame.projection()
            .halfWidth());
    }

    void observeZoom() {
        if (step != Step.ZOOM) return;
        var frame = WorldCameraHooks.frame();
        require(frame != null, "Lost displayed frame while zooming");
        zoomFrames++;
        var point = frame.project(zoomRay.originX(), zoomRay.originY(), zoomRay.originZ());
        double dx = (point.ndcX() + 1) * frame.displayWidth() / 2 - Mouse.getX() - .5;
        double dy = (point.ndcY() + 1) * frame.displayHeight() / 2 - Mouse.getY() - .5;
        worstDrift = Math.max(worstDrift, Math.hypot(dx, dy));
        require(worstDrift < 1, "Off-center wheel drifted " + worstDrift + " px");
        double value = scale(frame);
        if (Math.abs(value - previousScale) > .00001) {
            samples++;
            require(notches < 4 ? value > previousScale : value < previousScale, "Zoom reversed in flight");
            previousScale = value;
        }
        peak = Math.max(peak, value);
        intact();
    }

    private void beginDrag(CameraFrame frame, int button) throws Exception {
        released = false;
        dragPose = frame.pose();
        dragX = frame.displayWidth() / 2 - (button == 1 ? 120 : -80);
        dragY = frame.displayHeight() / 2;
        pointer.at(dragX, dragY);
        pointer.event(button, true, 0);
    }

    private boolean drag(long ms, int button, int dx, int dy) throws Exception {
        if (released) return ms >= 1800;
        double t = Math.min(1, ms / 1300.0);
        double u = t * t * (3 - 2 * t);
        pointer.at(dragX + (int) Math.round(dx * u), dragY + (int) Math.round(dy * u));
        pointer.event(-1, false, 0);
        require(
            WorldCameraHooks.pointerCaptured() && camera.pickFrame() == null && HologramClient.cutAnchor(false) == null,
            "Captured pointer escaped into world picking");
        intact();
        if (t >= 1) {
            pointer.event(button, false, 0);
            require(!WorldCameraHooks.pointerCaptured(), "Pointer did not release");
            released = true;
        }
        return false;
    }

    private void checkPlane(int dx, int dy, int dz) {
        int[] expected = { anchor[0] + dx, anchor[1] + dy, anchor[2] + dz };
        int[] pick = HologramClient.cutAnchor(false);
        require(
            HologramClient.cameraPlaneY() == expected[1] && Arrays.equals(pick, expected)
                && Arrays.equals(local.anchor(), expected),
            "Work plane expected " + Arrays
                .toString(expected) + ", got " + Arrays.toString(pick) + " Y=" + HologramClient.cameraPlaneY());
    }

    private void intact() {
        require(
            local.locked() && Arrays.equals(anchor, local.anchor()) && Minecraft.getMinecraft().currentScreen == null,
            "Unexpected placement action during navigation");
    }

    private String next(Step next, String shot) {
        step = next;
        start = System.nanoTime();
        System.out.println("GTMB_ISO navigation " + next);
        return shot;
    }

    static void tap(HologramTestLabKey.Key key) throws Exception {
        var local = HologramLocalPlacement.INSTANCE;
        try (var press = HologramTestLabKey.bind(key)) {
            press.set(false);
            local.input(true, false);
            press.set(true);
            local.input(true, false);
            press.set(false);
            local.input(true, false);
        }
    }

    @Override
    public void close() throws IllegalAccessException {
        pointer.close();
    }
}
