// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.client.hologram;

import org.lwjgl.input.Keyboard;

import com.miaokatze.gtmb.hologram.HologramWorldFlow;
import com.miaokatze.gtmb.testutil.SimpleAssert;
import com.miaokatze.miaokatzecore.api.camera.CameraBasis;
import com.miaokatze.miaokatzecore.api.camera.CameraPose;
import com.miaokatze.miaokatzecore.api.camera.HeightSlice;
import com.miaokatze.miaokatzecore.api.camera.OrthographicProjection;
import com.miaokatze.miaokatzecore.client.camera.CameraControl;
import com.miaokatze.miaokatzecore.client.camera.CameraControls;
import com.miaokatze.miaokatzecore.client.camera.CameraSettings;
import com.miaokatze.miaokatzecore.client.camera.WorldCameras;

/** Headless adapter contract checks; does not claim to exercise a live OpenGL camera. */
public final class HologramIsometricCameraRegression {

    private HologramIsometricCameraRegression() {}

    public static void framing() {
        for (int yaw = -720; yaw <= 720; yaw++) {
            double endYaw = HologramIsometricCamera.nearestYaw(yaw);
            if (Math.abs(endYaw - yaw) > 45 || (endYaw - 45) % 90 != 0) throw new AssertionError("long turn");
        }
        double[] bounds = { -51, 4, -2, 150, 74, 14 };
        for (int yaw = 45; yaw < 360; yaw += 90) {
            var pose = HologramIsometricCamera.entryPose(yaw - 180, bounds);
            if (pose.yawDegrees() != yaw || pose.anchorX() != 49.5 || pose.anchorY() != 39 || pose.anchorZ() != 6)
                throw new AssertionError("inset lost ISO orientation or centre");
            double inset = HologramIsometricCamera.fitScale(pose, bounds, 320, 180, 24);
            if (Math.abs(2 * inset - HologramIsometricCamera.entryScale(pose, bounds, 640, 360)) > 1e-6)
                throw new AssertionError("inconsistent camera span");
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
        }
    }

    public static void main(String[] args) {
        placementPointer();
        nudgeProjection();
        selectionGestures();
        HologramSelectionOutlineRegression.run();
        HologramWorldTargetRegression.run();
        HologramLoadedRayTraceRegression.run();
        HologramIsometricCamera camera = HologramIsometricCamera.INSTANCE;
        SimpleAssert.that(!camera.active(), "loading the blueprint client does not acquire a world camera");
        SimpleAssert
            .eq(WorldCameras.GuiPolicy.RELEASE, camera.guiPolicy(), "inactive camera does not retain GUI control");
        CameraSettings settings = camera.settings();
        SimpleAssert.that(
            settings.navigation()
                .minScale() == .4
                && settings.navigation()
                    .maxScale() == 128,
            "world camera has the GTSWN engineering .4..128 pixels-per-block zoom range");
        SimpleAssert.that(
            settings.input()
                .freeCursor(),
            "world selection uses a free pointer owned and restored by Core");
        SimpleAssert.that(
            !settings.input()
                .consumeHotbarScroll(),
            "Core navigation owns direct wheel zoom while Alt scroll remains a consumer input");
        SimpleAssert.that(
            settings.input()
                .exclusiveKeyboard(),
            "camera blocks non-whitelisted raw key events");
        SimpleAssert.eq(
            WorldCameras.MovementPolicy.ALL,
            settings.input()
                .movement(),
            "camera panning never moves the player");
        SimpleAssert.eq(
            CameraSettings.Hud.Crosshair.HIDDEN,
            settings.hud()
                .crosshair(),
            "the orthographic world does not show vanilla's eye-based crosshair");
        SimpleAssert.that(
            !settings.hud()
                .panelVisible(),
            "camera hides the large generic controls panel");
        SimpleAssert.that(
            settings.hud()
                .sliceBarVisible(),
            "X-ray retains its independent height strip");
        SimpleAssert.that(
            settings.hud()
                .sliceDirectionVisible()
                && settings.hud()
                    .sliceLabelVisible(),
            "the X-ray strip includes a hide-above/below switch and its Y value");
        SimpleAssert.eq(
            2,
            settings.navigation()
                .panButton(),
            "middle drag pans without selecting points");
        SimpleAssert.eq(
            1,
            settings.navigation()
                .rotateButton(),
            "right drag orbits without consuming left clicks");
        SimpleAssert.that(
            settings.navigation()
                .panExcludesControl(),
            "Ctrl reserves the pointer for selection");
        SimpleAssert.that(
            settings.navigation()
                .rotateExcludesControl(),
            "Ctrl+right sets the opposite corner instead of rotating");
        SimpleAssert.eq(
            0,
            settings.navigation()
                .rotateKey(),
            "right drag rotates without a keyboard modifier");
        SimpleAssert.that(
            settings.navigation()
                .rotationClickThreshold() >= 4,
            "short free-selection clicks are separated from camera dragging");
        SimpleAssert.that(
            settings.navigation()
                .wheelSensitivity() >= 50,
            "wheel zoom requests at least fifty-fold sensitivity");
        SimpleAssert.eq(
            CameraSettings.Navigation.WheelDeltaUnit.AUTO,
            settings.navigation()
                .wheelDeltaUnit(),
            "wheel zoom adapts to both classic and lwjgl3ify delta units");
        SimpleAssert.eq(
            CameraSettings.Navigation.WheelZoom.DIRECT_EXCEPT_ALT,
            settings.navigation()
                .wheelZoom(),
            "plain scroll zooms directly");
        for (int key : new int[] { Keyboard.KEY_V, Keyboard.KEY_ESCAPE, Keyboard.KEY_R, Keyboard.KEY_X,
            Keyboard.KEY_LMENU, Keyboard.KEY_RMENU, Keyboard.KEY_C, Keyboard.KEY_Z, Keyboard.KEY_Y,
            Keyboard.KEY_LCONTROL, Keyboard.KEY_RCONTROL, Keyboard.KEY_LSHIFT, Keyboard.KEY_RSHIFT, Keyboard.KEY_DELETE,
            Keyboard.KEY_UP, Keyboard.KEY_DOWN, Keyboard.KEY_LEFT, Keyboard.KEY_RIGHT, Keyboard.KEY_W, Keyboard.KEY_E,
            Keyboard.KEY_F3, Keyboard.KEY_NUMPAD5 }) {
            SimpleAssert.that(!camera.allowKey(key), "raw polling keeps native KeyBindings blocked " + key);
            SimpleAssert.that(!camera.allowRawKey(key), "raw polling keeps FML key events blocked " + key);
        }
        CameraControls controls = camera.controls();
        for (CameraControl control : CameraControl.values())
            SimpleAssert.that(controls.supports(control), "blueprint camera supports its advertised Core controls");
        CameraPose before = camera.sample(0, 800, 600).pose;
        controls.panWorld(2, 3, -4);
        controls.rotate(30, 1000);
        controls.zoom(1000);
        WorldCameras.View after = camera.sample(0, 800, 600);
        SimpleAssert.that(
            after.pose.anchorX() == before.anchorX() + 2 && after.pose.anchorY() == before.anchorY() + 3
                && after.pose.anchorZ() == before.anchorZ() - 4,
            "Core pan commands update only the consumer camera request");
        SimpleAssert.that(
            after.pose.pitchDegrees() == settings.navigation()
                .maxPitch(),
            "Core pitch commands respect the blueprint camera's upper bound");
        controls.rotate(0, -2000);
        SimpleAssert.that(
            camera.sample(0, 800, 600).pose.pitchDegrees() == settings.navigation()
                .minPitch(),
            "Core pitch commands respect the blueprint camera's lower bound");
        SimpleAssert.that(
            800 / (2 * after.projection.halfWidth()) == settings.navigation()
                .maxScale(),
            "zoom commands retain the configured maximum scale");
        SimpleAssert.that(camera.settings() == settings, "view commands reuse the immutable settings instance");
        controls.zoom(1e-12);
        SimpleAssert.that(
            800 / (2 * camera.sample(0, 800, 600).projection.halfWidth()) == .4,
            "zoom-out commands reach the shared engineering minimum without changing the default fit");
        camera.resumeAutomatic();
        controls.requestSlice(HeightSlice.disabled());
        SimpleAssert.that(camera.automaticSlice(), "disabled manual requests respect the automatic preference");
        camera.resumeAutomatic();
        camera.toggleSlice();
        SimpleAssert.that(!camera.automaticSlice(), "manual X-ray temporarily overrides automatic cutaway");
        HeightSlice defaultSlice = camera.settings()
            .slice();
        SimpleAssert.that(
            defaultSlice.enabled() && defaultSlice.featherWidth() == 1 && defaultSlice.featheredCaps(),
            "X starts X-ray with one block of feather coverage including cap faces");
        SimpleAssert.that(defaultSlice.lightCompensation(), "X-ray opts into local cut-face light compensation");
        camera.toggleSlice();
        SimpleAssert.that(
            !camera.settings()
                .slice()
                .enabled(),
            "X disables the entire X-ray height strip");
        SimpleAssert.that(camera.automaticSlice(), "automatic resumes after manual X-ray closes");
        HeightSlice slice = HeightSlice.between(60, 80, 2);
        controls.requestSlice(slice);
        CameraSettings sliced = camera.settings();
        SimpleAssert.that(
            sliced != settings && !settings.slice()
                .enabled(),
            "slice requests publish new settings without mutating an earlier frame's policy");
        SimpleAssert.eq(slice, sliced.slice(), "Core's slice request reaches the consumer's next sample");
        controls.requestSlice(HeightSlice.between(60, 80, 2));
        SimpleAssert.that(camera.settings() == sliced, "equivalent slice requests preserve settings identity");
        camera.resumeAutomatic();
        SimpleAssert.that(camera.automaticSlice() && !camera.sliceEnabled(), "rearm clears an inverted manual cut");
        camera.close();
        SimpleAssert
            .that(!camera.automaticSlice() && !camera.sliceEnabled(), "closing discards the previous selection");
        SimpleAssert.that(!camera.active(), "closing an inactive camera is safe");
        HologramSliceRegression.run();
        System.out.println("HologramIsometricCameraRegression passed");
    }

    private static void nudgeProjection() {
        for (int pitch : new int[] { 15, 35, 85 }) for (int yaw = -720; yaw <= 720; yaw++) {
            var pose = new CameraPose(0, 0, 0, yaw, pitch);
            var basis = new CameraBasis(pose);
            double angle = HologramPlacementPointer.nudgeYaw(pose);
            int[] forward = HologramWorldFlow.nudgeOffset(angle, HologramWorldFlow.Nudge.FORWARD);
            int[] right = HologramWorldFlow.nudgeOffset(angle, HologramWorldFlow.Nudge.RIGHT);
            SimpleAssert.that(
                Math.abs(forward[0]) + Math.abs(forward[2]) == 1 && forward[1] == 0
                    && right[0] == -forward[2]
                    && right[2] == forward[0]
                    && right[1] == 0,
                "screen arrows form two perpendicular single-block steps");
            SimpleAssert.that(
                forward[0] * basis.upX() + forward[2] * basis.upZ()
                    >= Math.max(Math.abs(basis.upX()), Math.abs(basis.upZ())) - 1e-10
                    && right[0] * basis.rightX() + right[2] * basis.rightZ()
                        >= Math.max(Math.abs(basis.rightX()), Math.abs(basis.rightZ())) - 1e-10,
                "horizontal arrows follow the displayed camera even after a full turn");
            if (Math.floorMod(yaw, 90) == 45) {
                int[] clockwise = HologramWorldFlow.nudgeOffset(angle + .01, HologramWorldFlow.Nudge.FORWARD);
                SimpleAssert.that(java.util.Arrays.equals(forward, clockwise), "exact diagonals break ties clockwise");
            }
        }
        var nudge = new HologramCutNudge();
        int[] anchor = { 0, 64, 0 };
        boolean[] held = { true, false, false, false };
        SimpleAssert.that(
            nudge.sample(anchor, true, 0, held, false, Double.NaN, 1, 256) == anchor
                && nudge.sample(anchor, true, 0, held, false, 180, 2, 256) == anchor,
            "an unavailable camera frame cannot move the anchor or leak a held arrow into the next frame");
    }

    private static void placementPointer() {
        HologramPlacementPointer pointer = new HologramPlacementPointer();
        java.util.function.Supplier<int[]> navigation = () -> {
            throw new AssertionError("Camera navigation must not query or replace the world placement target");
        };
        int[] target = { 4, 65, -8 };
        int[] first = pointer.preview(false, () -> target);
        pointer.hold(22, 40, -1);
        SimpleAssert.that(pointer.holding(22, 40, -1, false), "F keeps the passive anchor through camera motion");
        for (int i = 0; i < 4; i++) {
            pointer.hold(22, 40, -1);
            SimpleAssert.that(
                !pointer.holding(i == 0 ? 23 : 22, i == 1 ? 41 : 40, i == 2 ? 64 : -1, i == 3)
                    && !pointer.holding(22, 40, -1, false),
                "new aiming input permanently releases the focus hold");
        }
        SimpleAssert.eq(4, first[0], "entering placement shows its first valid target without Ctrl");
        SimpleAssert.that(
            !HologramPlacementPointer.allowsClick(true, true, false),
            "passive preview cannot authorize an isometric placement click");
        target[0] = first[0] = 99;
        SimpleAssert.eq(
            4,
            pointer.preview(true, navigation)[0],
            "camera dragging preserves an owned copy of the visible placement");
        SimpleAssert.eq(
            70,
            pointer.preview(false, () -> new int[] { 5, 70, -9 })[1],
            "passive preview keeps following the target without a modifier");
        SimpleAssert.that(
            HologramPlacementPointer.allowsClick(true, true, true),
            "Ctrl authorizes the separate placement lock or confirmation");
        SimpleAssert.that(
            HologramPlacementPointer.allowsClick(true, false, false),
            "selection keeps its own polygon and corner modifier rules");
        SimpleAssert.that(
            HologramPlacementPointer.allowsClick(false, true, false),
            "ordinary perspective placement keeps its original clicks");
        SimpleAssert.that(
            pointer.preview(false, () -> null) == null,
            "an invalid displayed target cannot lock a stale position");
        pointer.preview(false, () -> new int[] { 1, 2, 3 });
        pointer.clear();
        SimpleAssert.that(pointer.preview(true, navigation) == null, "closing the camera retires its placement target");
    }

    private static void selectionGestures() {
        for (boolean shift : new boolean[] { false, true }) for (boolean alt : new boolean[] { false, true }) {
            SimpleAssert.eq(
                HologramSelectionInput.CameraAction.CORNER_ONE,
                HologramSelectionInput.cameraAction(0, true, shift, alt, false, false),
                "Ctrl+left always fixes corner one");
            SimpleAssert.eq(
                HologramSelectionInput.CameraAction.CORNER_TWO,
                HologramSelectionInput.cameraAction(1, true, shift, alt, false, false),
                "Ctrl+right always fixes corner two");
        }
        SimpleAssert.eq(
            HologramSelectionInput.CameraAction.NONE,
            HologramSelectionInput.cameraAction(0, false, false, false, false, false),
            "plain left cannot alter either box corner");
        SimpleAssert.eq(
            HologramSelectionInput.CameraAction.NONE,
            HologramSelectionInput.cameraAction(1, false, false, false, false, false),
            "plain right belongs to camera rotation");
        SimpleAssert.eq(
            HologramSelectionInput.CameraAction.CORNER_ONE,
            HologramSelectionInput.cameraAction(0, true, false, false, true, false),
            "Ctrl fixes corner one even when R is held");
        SimpleAssert.eq(
            HologramSelectionInput.CameraAction.NONE,
            HologramSelectionInput.cameraAction(0, false, false, false, true, false),
            "R+left cannot select a corner");
        SimpleAssert.eq(
            HologramSelectionInput.CameraAction.SUBMIT,
            HologramSelectionInput.cameraAction(0, false, true, false, false, false),
            "Shift+left explicitly submits the box selection");
        for (boolean shift : new boolean[] { false, true }) for (boolean alt : new boolean[] { false, true }) {
            SimpleAssert.eq(
                HologramSelectionInput.CameraAction.NONE,
                HologramSelectionInput.cameraAction(0, false, shift, alt, false, true),
                "isometric polygon navigation never adds a vertex, closes or changes height without Ctrl");
            SimpleAssert.eq(
                HologramSelectionInput.CameraAction.CONTINUOUS_POINT,
                HologramSelectionInput.cameraAction(0, true, shift, alt, true, true),
                "Ctrl+left selects polygon vertices and height even when R is held");
        }
        SimpleAssert.eq(
            HologramSelectionInput.CameraAction.NONE,
            HologramSelectionInput.cameraAction(1, true, false, false, false, true),
            "Ctrl+right cannot replace a box corner during polygon entry");
    }
}
