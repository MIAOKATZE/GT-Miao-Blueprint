// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
package com.miaokatze.gtmb.client.hologram;

import static com.miaokatze.gtmb.hologram.TestLabCommonOps.require;

import java.util.Arrays;

import net.minecraft.client.Minecraft;

import com.google.gson.JsonObject;
import com.miaokatze.gtmb.client.hologram.HologramDockFace.Action;
import com.miaokatze.miaokatzecore.client.camera.CameraFrame;
import com.miaokatze.miaokatzecore.client.camera.WorldCameraHooks;

/** Drive the visible dock through Core's raw input router. Never dispatch a construction or payment action. */
final class HologramIsoPanelProbe implements AutoCloseable {

    private enum Step {

        WARMUP(null),
        FOLD(Action.FOLD),
        EXPAND(Action.FOLD),
        DRAG(Action.HEADER),
        TOP(Action.TOP),
        UNLOCK(Action.UNLOCK),
        PLANE(Action.PLANE),
        RAISE(Action.RAISE),
        LOWER(Action.LOWER),
        AIM(null),
        HOVER(null),
        LOCK(Action.PRIMARY),
        STANDARD(Action.ISO),
        REVIEW(Action.PRIMARY),
        BACK(null),
        RESUME(null),
        END(null);

        final Action action;

        Step(Action action) {
            this.action = action;
        }
    }

    private final Minecraft client = Minecraft.getMinecraft();
    private final HologramIsometricCamera camera = HologramIsometricCamera.INSTANCE;
    private final HologramLocalPlacement local = HologramLocalPlacement.INSTANCE;
    private final HologramDock dock = HologramDock.INSTANCE;
    private final HologramIsoPointer pointer;
    private final JsonObject receipt;
    private final int[] anchor;
    private Step step = Step.WARMUP;
    private long start = System.nanoTime(), down;
    private int fromX, fromY, side;
    private double extent;
    private int[] frozen;
    private boolean targeted;

    HologramIsoPanelProbe(JsonObject receipt, int[] anchor) throws ReflectiveOperationException {
        this.receipt = receipt;
        this.anchor = anchor;
        pointer = new HologramIsoPointer(receipt);
        pointer.at(client.displayWidth / 2, client.displayHeight / 2);
    }

    String advance(CameraFrame frame) throws Exception {
        long elapsed = (System.nanoTime() - start) / 1_000_000;
        require(elapsed < 6000, "Dock stalled at " + step);
        require(camera.active() && !local.submitting(), "Lost lease or entered construction at " + step);
        if (step == Step.BACK) {
            if (!(client.currentScreen instanceof HologramLibraryMaterialReviewScreen review)) return null;
            require(camera.pickFrame() == null, "World picking behind material review");
            if (elapsed < 1900) return null;
            var model = review.localFrame();
            int count = model == null ? 0
                : model.rows()
                    .getTagList("rows", 10)
                    .tagCount();
            require(count > 0 && model.ready(), "Native cathedral review has no material rows");
            receipt.addProperty("reviewRows", count);
            review.localAction(HologramMaterialConfirmationDialog.LocalAction.BACK);
            return next(Step.RESUME, "materials");
        }
        if (step == Step.RESUME) {
            if (client.currentScreen != null) return null;
            // Vanilla's setIngameFocus consults the real desktop, which is inactive throughout this test.
            client.inGameHasFocus = true;
            if (elapsed < 1000 || camera.pickFrame() == null || !dock.visible()) return null;
            require(local.locked() && Arrays.equals(frozen, local.anchor()), "Review return lost locked target");
            receipt.addProperty("reviewReturned", true);
            return next(Step.END, "back");
        }
        require(client.currentScreen == null && frame != null, "Unexpected screen or no displayed frame at " + step);
        if (step == Step.WARMUP) {
            var shown = MiaoVisonLiteRenderer.lastWorldRenderWitness();
            if (elapsed < 1200 || shown == null || shown.state != local.display() || shown.lists == 0) return null;
            require(dock.visible() && !dock.face().collapsed, "Expected expanded desktop dock");
            extent = frame.projection()
                .halfWidth();
            receipt.addProperty("startX", dock.x());
            receipt.addProperty("startY", dock.y());
            return next(Step.FOLD, "panel");
        }
        if (step == Step.END) return elapsed < 550 ? null : "panelDone";
        if (step == Step.DRAG && down != 0) return drag(frame);
        if (step == Step.AIM) {
            if (elapsed < 600) return null;
            require(HologramClient.cameraPlaneY() == anchor[1], "Lower did not restore work plane");
            var point = frame.project(anchor[0] + 3.5, anchor[1] + .5, anchor[2] + 2.5);
            pointer.at(
                (int) ((point.ndcX() + 1) * frame.displayWidth() / 2),
                (int) ((point.ndcY() + 1) * frame.displayHeight() / 2));
            return next(Step.HOVER, null);
        }
        if (step == Step.HOVER) {
            if (elapsed < 850) return null;
            frozen = local.anchor();
            require(
                Arrays.equals(frozen, new int[] { anchor[0] + 3, anchor[1], anchor[2] + 2 }),
                "World cursor did not resume after leaving dock: " + Arrays.toString(frozen));
            point(frame, Action.PRIMARY);
            pointer.event(-1, false, 1);
            extent = frame.projection()
                .halfWidth();
            return next(Step.LOCK, null);
        }
        if (step == Step.LOCK) {
            require(!local.locked() && Arrays.equals(frozen, local.anchor()), "Hover moved or locked the projection");
            require(
                Math.abs(
                    frame.projection()
                        .halfWidth() - extent)
                    < .00001,
                "Wheel escaped into world zoom");
        }
        if (down != 0) {
            if (System.nanoTime() - down < 145_000_000L) {
                pointer.event(-1, false, 0);
                captured();
                return null;
            }
            pointer.event(0, false, 0);
            require(!WorldCameraHooks.pointerCaptured(), "Unreleased dock capture at " + step);
            return next(Step.values()[step.ordinal() + 1], null);
        }
        if (!targeted) {
            if (elapsed < 720) return null;
            require(dock.visible() && camera.pickFrame() != null, "Inactive dock at " + step);
            String shot = verify(frame);
            point(frame, step.action);
            targeted = true;
            return shot;
        }
        if (elapsed < 980) return null;
        pointer.event(0, true, 0);
        captured();
        down = System.nanoTime();
        return null;
    }

    private String verify(CameraFrame frame) {
        switch (step) {
            case FOLD -> {
                require(!dock.face().collapsed && local.locked(), "Unexpected initial panel");
                return "expanded";
            }
            case EXPAND -> {
                require(dock.face().collapsed, "Fold did not collapse");
                return "collapsed";
            }
            case DRAG -> {
                require(!dock.face().collapsed, "Folded dock did not expand");
                side = dock.x() + dock.face()
                    .width() / 2 < frame.scaledWidth() / 2 ? -1 : 1;
                return null;
            }
            case TOP -> {
                require(
                    (dock.x() + dock.face()
                        .width() / 2 - frame.scaledWidth() / 2) * side < 0,
                    "No side change");
                require(
                    Math.abs(
                        frame.projection()
                            .halfWidth() - extent)
                        < .00001 && local.locked(),
                    "Dock drag leaked to world");
                receipt.addProperty("endX", dock.x());
                receipt.addProperty("endY", dock.y());
                return "docked";
            }
            case UNLOCK -> {
                require(
                    Math.abs(
                        frame.pose()
                            .pitchDegrees() - 90)
                        < .001,
                    "Top button did not change angle");
                return "top";
            }
            case PLANE -> {
                require(!local.locked() && Arrays.equals(local.anchor(), anchor), "Unlock moved the ghost");
                return "unlocked";
            }
            case RAISE -> {
                require(HologramClient.cameraPlaneY() == anchor[1], "Plane did not use displayed anchor");
                return null;
            }
            case LOWER -> {
                require(
                    HologramClient.cameraPlaneY() == anchor[1] + 1
                        && Arrays.equals(local.anchor(), new int[] { anchor[0], anchor[1] + 1, anchor[2] }),
                    "Raise did not move the ghost one layer in place");
                return "raised";
            }
            case LOCK -> {
                var shown = MiaoVisonLiteRenderer.lastWorldRenderWitness();
                require(
                    shown != null && shown.state == local.display() && Arrays.equals(shown.anchor(), frozen),
                    "Displayed projection moved beneath the dock");
                receipt.addProperty("frozenOnHover", true);
                receipt.addProperty("wheelConsumed", true);
                return "hover";
            }
            case STANDARD -> {
                require(local.locked() && Arrays.equals(frozen, local.anchor()), "Dock lock missed the drawn target");
                return "locked";
            }
            case REVIEW -> {
                require(
                    local.locked() && Math.abs(
                        frame.pose()
                            .pitchDegrees() - 35.26439)
                        < .001,
                    "ISO button did not restore standard angle");
                return null;
            }
            default -> throw new AssertionError(step);
        }
    }

    private void point(CameraFrame frame, Action action) throws Exception {
        var face = dock.face();
        require(face.enabled(action), "Unavailable dock action " + action + " in " + face.context);
        fromX = dock.x() + face.left(action) + face.width(action) / 2;
        fromY = dock.y() + face.top(action) + face.height(action) / 2;
        gui(frame, fromX, fromY);
    }

    private void gui(CameraFrame frame, double x, double y) throws IllegalAccessException {
        pointer.at(
            (int) ((x + .5) * frame.displayWidth() / frame.scaledWidth()),
            frame.displayHeight() - 1 - (int) ((y + .5) * frame.displayHeight() / frame.scaledHeight()));
    }

    private String drag(CameraFrame frame) throws Exception {
        double t = Math.min(1, (System.nanoTime() - down) / 1_400_000_000.0);
        double u = t * t * (3 - 2 * t);
        double endX = side > 0 ? 68 : frame.scaledWidth() - 92;
        gui(frame, fromX + (endX - fromX) * u, fromY + (frame.scaledHeight() * .32 - fromY) * u);
        pointer.event(-1, false, 0);
        captured();
        if (t < 1) return null;
        pointer.event(0, false, 0);
        require(!WorldCameraHooks.pointerCaptured(), "Header release retained capture");
        return next(Step.TOP, null);
    }

    private void captured() {
        require(
            WorldCameraHooks.pointerCaptured() && camera.pickFrame() == null && client.currentScreen == null,
            "Dock did not own press at " + step);
    }

    private String next(Step next, String shot) {
        step = next;
        start = System.nanoTime();
        down = 0;
        targeted = false;
        System.out.println("GTMB_ISO panel " + next);
        return shot;
    }

    @Override
    public void close() throws IllegalAccessException {
        if (client.currentScreen instanceof HologramLibraryMaterialReviewScreen) client.displayGuiScreen(null);
        pointer.close();
    }
}
