// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.client.hologram;

import static com.miaokatze.gtmb.hologram.TestLabCommonOps.require;

import java.util.Arrays;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.miaokatze.gtmb.client.hologram.HologramAdjustGizmo.Handle;
import com.miaokatze.gtmb.client.hologram.HologramDockFace.Action;
import com.miaokatze.miaokatzecore.client.camera.CameraFrame;
import com.miaokatze.miaokatzecore.client.camera.WorldCameraHooks;

/** Continue from the review's locked cathedral. All changes go through Core pointer events. */
final class HologramIsoAdjustProbe implements AutoCloseable {

    private enum Step {

        ENTER(Action.ADJUST, null, "start"),
        X(null, Handle.X, "selected"),
        Y(null, Handle.Y, "axis-x"),
        Z(null, Handle.Z, "axis-y"),
        CANCEL(null, Handle.X, "axis-z"),
        UNDO(Action.UNDO, null, "cancelled"),
        REDO(Action.REDO, null, "undo"),
        COPY(Action.COPY, null, "redo"),
        PASTE(Action.PASTE, null, "copied"),
        SET(null, null, "paste"),
        GROUP(Action.GROUP, null, "pair"),
        MOVE_GROUP(null, Handle.Y, "grouped"),
        UNDO_GROUP(Action.UNDO, null, "moved-group"),
        UNGROUP(Action.UNGROUP, null, "returned-group"),
        REMOVE(Action.REMOVE, null, "ungrouped"),
        CENTER(Action.CENTER, null, "single"),
        CROSSING(Action.CROSSING, null, "chunk-center"),
        RETURN_CENTER(Action.UNDO, null, "chunk-crossing"),
        STEP_SIZE(Action.STEP, null, "undo-crossing"),
        UNDO_STEP(Action.UNDO, null, "step-ten"),
        UNDO_CENTER(Action.UNDO, null, "undo-step"),
        DONE(Action.ADJUST, null, "restored-anchor"),
        RETURN(null, null, "adjust-return"),
        END(null, null, "adjustDone");

        final Action action;
        final Handle handle;
        final String before;

        Step(Action action, Handle handle, String before) {
            this.action = action;
            this.handle = handle;
            this.before = before;
        }
    }

    private final HologramAdjust adjust = HologramAdjust.INSTANCE;
    private final HologramLocalPlacement local = HologramLocalPlacement.INSTANCE;
    private final HologramDock dock = HologramDock.INSTANCE;
    private final HologramIsoPointer pointer;
    private final JsonObject receipt;
    private final int[] expected = local.anchor()
        .clone();
    private Step step = Step.ENTER;
    private long start = System.nanoTime(), down;
    private int[] origin, centered, beforeGrid;
    private double dx, dy;
    private boolean targeted;

    HologramIsoAdjustProbe(JsonObject receipt) throws ReflectiveOperationException {
        this.receipt = receipt;
        pointer = new HologramIsoPointer(receipt);
    }

    String advance(CameraFrame frame) throws Exception {
        long elapsed = (System.nanoTime() - start) / 1_000_000;
        require(elapsed < 6000 && local.locked() && !local.submitting(), "Lost locked projection at " + step);
        if (step == Step.END) return elapsed < 350 ? null : step.before;
        if (down != 0) return hold(frame);
        if (!targeted) {
            if (elapsed < 600 || frame == null || !frame.pickReady() || !dock.visible()) return null;
            boolean editing = step != Step.ENTER && step != Step.RETURN;
            require(adjust.active() == editing && (!editing || adjust.selected()), "Wrong adjustment mode at " + step);
            if (step == Step.MOVE_GROUP || step == Step.UNDO_GROUP || step == Step.UNGROUP) {
                var queue = local.queue();
                require(
                    queue.groups()
                        .select(0).picked == 3 && queue.others()
                            .get(0)
                            .y() == expected[1],
                    "Lost grouped copy or relative height at " + step);
            }
            if (step == Step.REMOVE) require(
                local.queue()
                    .groups()
                    .select(0).picked == 1,
                "Group not dissolved");
            if (step == Step.REMOVE || step == Step.DONE) {
                require(
                    local.queue()
                        .others()
                        .size() == (step == Step.REMOVE ? 1 : 0),
                    "Wrong copy count at " + step);
            }
            int[] actual = local.anchor();
            require(
                Arrays.equals(expected, actual),
                step.before + " expected " + Arrays.toString(expected) + " got " + Arrays.toString(actual));
            JsonArray anchor = new JsonArray();
            for (int coordinate : actual) anchor.add(new JsonPrimitive(coordinate));
            receipt.add(step.before, anchor);
            System.out.println("GTMB_ISO adjust " + step.before + " " + anchor);
            String shot = step.before;
            if (step == Step.RETURN) next();
            else {
                if (step.action != null) pointer.dockPoint(frame, step.action);
                else if (step == Step.SET) {
                    var at = frame.project(expected[0] + 52.5, expected[1] + .5, expected[2] + .5);
                    pointer.gui(
                        frame,
                        (at.ndcX() + 1) * frame.scaledWidth() / 2 - .5,
                        (1 - at.ndcY()) * frame.scaledHeight() / 2 - .5);
                } else axis(frame);
                targeted = true;
            }
            return shot;
        }
        if (elapsed < 850) return null;
        pointer.event(0, true, 0);
        require(WorldCameraHooks.pointerCaptured(), "Missing pointer capture at " + step);
        down = System.nanoTime();
        return null;
    }

    private void axis(CameraFrame frame) throws Exception {
        origin = adjust.gizmo()
            .point(step.handle);
        require(origin != null, "Missing visible handle " + step.handle);
        pointer.gui(frame, origin[0], origin[1]);
        // Derive the displacement independently from the displayed camera, in scaled GUI coordinates.
        var a = frame.project(expected[0], expected[1], expected[2]);
        var b = frame.project(
            expected[0] + (step.handle == Handle.X ? 6 : 0),
            expected[1] + (step.handle == Handle.Y ? 6 : 0),
            expected[2] + (step.handle == Handle.Z ? 6 : 0));
        dx = (b.ndcX() - a.ndcX()) * frame.scaledWidth() / 2;
        dy = (a.ndcY() - b.ndcY()) * frame.scaledHeight() / 2;
    }

    private String hold(CameraFrame frame) throws Exception {
        long ms = (System.nanoTime() - down) / 1_000_000;
        boolean drag = step.handle != null;
        if (drag) {
            double t = Math.min(1, ms / 850.0);
            pointer.gui(frame, origin[0] + dx * t, origin[1] + dy * t);
        }
        pointer.event(-1, false, 0);
        require(WorldCameraHooks.pointerCaptured(), "Lost capture at " + step);
        if (ms < (drag ? 1100 : 150)) return null;
        if (drag) require(adjust.dragging(), "No drag preview at " + step);
        if (step == Step.CANCEL) {
            pointer.gui(frame, dock.x() + 10, dock.y() + 10);
            pointer.event(-1, false, 0);
        }
        if (step == Step.CENTER || step == Step.CROSSING) {
            // Independent geometric oracle, including the half-block bias for an odd footprint.
            if (step == Step.CENTER) beforeGrid = expected.clone();
            double[] box = adjust.selectionBounds();
            int phase = step == Step.CENTER ? 8 : 0;
            for (int axis : new int[] { 0, 2 }) {
                double middle = (box[axis] + box[axis + 3]) / 2;
                double nearest = 16 * Math.ceil((middle - phase) / 16 - .5) + phase;
                expected[axis] += (int) Math.floor(nearest - middle);
            }
            if (step == Step.CENTER) centered = expected.clone();
        }
        pointer.event(0, false, 0);
        require(!WorldCameraHooks.pointerCaptured() && !adjust.dragging(), "Stuck capture at " + step);
        switch (step) {
            case SET -> {
                expected[0] += 52;
                // Seed both members through the same selection model. All subsequent edits are pointer events.
                var queue = local.queue();
                queue.setLayout(
                    queue.others(),
                    queue.groups()
                        .selection(3));
            }
            case RETURN_CENTER, UNDO_STEP -> System.arraycopy(centered, 0, expected, 0, 3);
            case UNDO_CENTER -> System.arraycopy(beforeGrid, 0, expected, 0, 3);
            case STEP_SIZE -> {
                require(
                    "10".equals(adjust.stepLabel()) && adjust.nudge(new int[] { 1, 0, 0 }),
                    "Missing ten-block nudge");
                expected[0] += 10;
            }
            case MOVE_GROUP -> expected[1] += 6;
            case UNDO_GROUP -> expected[1] -= 6;
            case REMOVE -> expected[0] -= 52;
            case X -> expected[0] += 6;
            case Y -> expected[1] += 6;
            case Z, REDO -> expected[2] += 6;
            case UNDO -> expected[2] -= 6;
            default -> {}
        }
        next();
        return null;
    }

    private void next() {
        step = Step.values()[step.ordinal() + 1];
        start = System.nanoTime();
        down = 0;
        targeted = false;
    }

    @Override
    public void close() throws IllegalAccessException {
        pointer.close();
    }
}
