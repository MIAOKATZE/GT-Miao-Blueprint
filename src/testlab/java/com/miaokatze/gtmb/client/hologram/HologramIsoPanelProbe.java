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
        OPEN_SLICE(Action.SLICE),
        HEIGHT(null),
        DIRECTION(null),
        CLOSE_SLICE(Action.SLICE),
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
    private int[] origin;
    private int side;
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
            return next(Step.OPEN_SLICE, "panel");
        }
        if (step == Step.HEIGHT || step == Step.DIRECTION) {
            if (elapsed < 500 || !frame.pickReady()) return null;
            require(frame.sliceSupported(), frame.sliceUnavailableReason());
            var slice = frame.displayedSlice();
            require(slice.enabled() && slice.hasUpper(), "Expected the Core height bar");
            var hud = camera.settings()
                .hud();
            var bar = new com.miaokatze.miaokatzecore.client.camera.hud.CameraHudLayout(
                frame.scaledWidth(),
                frame.scaledHeight(),
                hud.panelX(),
                hud.panelY(),
                hud.panelWidth(),
                false,
                true,
                true);
            pointer.gui(frame, bar.x + 36 * bar.scale, bar.y + (step == Step.HEIGHT ? 150 : 30) * bar.scale);
            pointer.event(0, true, 0);
            captured();
            if (step == Step.HEIGHT) {
                int initial = camera.settings()
                    .slice()
                    .maximumY();
                pointer.gui(frame, bar.x + 36 * bar.scale, bar.y + 84 * bar.scale);
                pointer.event(-1, false, 0);
                require(
                    camera.settings()
                        .slice()
                        .maximumY() > initial + 80,
                    "Height drag was swallowed");
            }
            pointer.event(0, false, 0);
            require(!WorldCameraHooks.pointerCaptured(), "Core height bar retained capture");
            if (step == Step.HEIGHT) {
                receipt.addProperty(
                    "dragCeiling",
                    camera.settings()
                        .slice()
                        .maximumY());
                return next(Step.DIRECTION, null);
            }
            require(
                slice.maximumY() == receipt.get("dragCeiling")
                    .getAsInt(),
                "Height not displayed");
            return next(Step.CLOSE_SLICE, null);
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
            pointer.dockPoint(frame, Action.PRIMARY);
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
            origin = pointer.dockPoint(frame, step.action);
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
            case OPEN_SLICE -> {
                require(!camera.sliceEnabled(), "Unexpected cut over the open cathedral site");
                return null;
            }
            case CLOSE_SLICE -> {
                require(
                    frame.displayedSlice()
                        .hasLower(),
                    "Direction button did not flip the cut");
                return null;
            }
            case FOLD -> {
                require(
                    !frame.displayedSlice()
                        .enabled() && Arrays.equals(local.anchor(), anchor),
                    "Closing the slice failed or moved the locked projection");
                receipt.addProperty("sliceControls", true);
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

    private String drag(CameraFrame frame) throws Exception {
        double t = Math.min(1, (System.nanoTime() - down) / 1_400_000_000.0);
        double u = t * t * (3 - 2 * t);
        double endX = side > 0 ? 68 : frame.scaledWidth() - 92;
        pointer
            .gui(frame, origin[0] + (endX - origin[0]) * u, origin[1] + (frame.scaledHeight() * .32 - origin[1]) * u);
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
