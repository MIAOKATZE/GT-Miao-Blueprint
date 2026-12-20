// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.client.hologram;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import net.minecraft.client.Minecraft;

import org.lwjgl.input.Keyboard;

import com.github.bsideup.jabel.Desugar;
import com.miaokatze.gtmb.client.hologram.HologramAdjustGizmo.Handle;
import com.miaokatze.gtmb.client.hologram.HologramDockFace.Action;
import com.miaokatze.gtmb.client.hologram.HologramPlacementQueue.Spot;
import com.miaokatze.gtmb.hologram.HologramWorldFlow;
import com.miaokatze.miaokatzecore.api.camera.RayInterval;
import com.miaokatze.miaokatzecore.client.camera.CameraFrame;
import com.miaokatze.miaokatzecore.client.camera.CameraOverlay;
import com.miaokatze.miaokatzecore.client.camera.WorldCameraHooks;

/** A gesture owns a reversible layout, never a material receipt or a placement request. */
final class HologramAdjust implements CameraOverlay {

    static final HologramAdjust INSTANCE = new HologramAdjust();

    @Desugar
    private record Layout(Spot current, List<Spot> others) {}

    private final HologramLocalPlacement local = HologramLocalPlacement.INSTANCE;
    private final ArrayDeque<Layout> undo = new ArrayDeque<>(), redo = new ArrayDeque<>();
    private HologramState source;
    private int completed;
    private Spot clipboard, painted;
    private boolean selected, snap, pending, valid, pressed;
    private int previewX, previewY;
    private long previewRevision;
    private HologramAdjustGizmo gizmo;
    private HologramAdjustGizmo.Drag drag;
    private Layout before;
    private long revision, lastClick, until;
    private int lastX, lastY;
    private String message;

    private HologramAdjust() {}

    private boolean current() {
        return source != null && source == local.display()
            && completed == local.completed()
            && local.locked()
            && !local.submitting();
    }

    boolean active() {
        return current() && local.activeHeld();
    }

    boolean selected() {
        return selected;
    }

    boolean dragging() {
        return drag != null;
    }

    HologramAdjustGizmo gizmo() {
        return gizmo;
    }

    void finish() {
        if (source == null) return;
        cancel();
        source = null;
        selected = false;
        undo.clear();
        redo.clear();
        clipboard = painted = null;
        gizmo = null;
        lastClick = until = 0;
    }

    private Layout layout() {
        return new Layout(
            local.spot(),
            local.queue()
                .others());
    }

    private void restore(Layout layout) {
        local.queue()
            .setOthers(layout.others());
        local.adjust(layout.current());
    }

    private void record(Layout old) {
        if (!active()) return;
        if (undo.size() >= 64) undo.removeFirst();
        undo.addLast(old);
        redo.clear();
        until = 0;
    }

    private void history(ArrayDeque<Layout> from, ArrayDeque<Layout> to) {
        if (from.isEmpty()) return;
        Layout target = from.peekLast();
        if (!loaded(bounds(target.current())) || target.others()
            .stream()
            .anyMatch(s -> !loaded(bounds(s)))) {
            note("outside");
            return;
        }
        to.addLast(layout());
        restore(from.removeLast());
        selected = true;
        until = 0;
    }

    private void note(String hint) {
        message = hint;
        until = System.nanoTime() + 1_800_000_000L;
    }

    void draw(HologramDockFace face, int x, int y, long now) {
        if (!face.adjustable || !active()) finish();
        face.editing = source != null;
        face.count = face.adjustable ? 1 + local.queue()
            .others()
            .size() : 0;
        if (!face.editing) {
            face.pending = false;
            return;
        }
        CameraFrame frame = HologramIsometricCamera.INSTANCE.navigationFrame();
        if (frame == null || drag != null && frame.transformRevision() != revision) cancel();
        if (frame != null) {
            boolean panel = HologramDock.INSTANCE.contains(x, y);
            if (pending && !pressed
                && !panel
                && (x != previewX || y != previewY || previewRevision != frame.transformRevision())) {
                previewX = x;
                previewY = y;
                previewRevision = frame.transformRevision();
                place(frame, x, y);
            }
            Spot at = local.spot();
            if (gizmo == null || revision != frame.transformRevision() || !at.equals(painted)) {
                revision = frame.transformRevision();
                painted = at;
                gizmo = new HologramAdjustGizmo(frame, source, at.anchor(), at.pose());
            }
            gizmo.draw(panel ? -10000 : x, y, selected && !pending, drag);
        } else gizmo = null;
        face.selected = selected;
        face.pending = pending;
        face.snap = snap;
        face.undo = !pending && !undo.isEmpty();
        face.redo = !pending && !redo.isEmpty();
        face.copy = selected && !pending && local.canCopy();
        face.paste = !pending && clipboard != null && face.count < HologramPlacementQueue.MAX && local.canCopy();
        face.message = now < until ? message
            : pending ? "placeCopy"
                : !selected ? "pick"
                    : drag != null && drag.snapped ? "aligned" : face.count > 1 ? "reviewEach" : "move";
    }

    boolean key(int code) {
        if (!active()) return false;
        Action command = HologramClient.controlHeld() ? switch (code) {
            case Keyboard.KEY_Z -> HologramClient.shiftHeld() ? Action.REDO : Action.UNDO;
            case Keyboard.KEY_Y -> Action.REDO;
            case Keyboard.KEY_C -> Action.COPY;
            case Keyboard.KEY_V -> Action.PASTE;
            default -> Action.NONE;
        } : code == Keyboard.KEY_DELETE ? Action.REMOVE : Action.NONE;
        if (command == Action.NONE) return false;
        action(command);
        return true;
    }

    boolean escape() {
        if (!active()) return false;
        if (before != null) cancel();
        else if (selected) selected = false;
        else finish();
        return true;
    }

    void action(Action action) {
        if (HologramDockActions.context() != HologramDockActions.Context.LOCKED) return;
        if (action == Action.ADJUST) {
            if (pending) cancel();
            else if (active()) finish();
            else {
                finish();
                source = local.display();
                completed = local.completed();
                selected = true;
            }
            return;
        }
        if (!active() || before != null) return;
        switch (action) {
            case UNDO -> history(undo, redo);
            case REDO -> history(redo, undo);
            case SNAP -> snap = !snap;
            case COPY -> {
                if (selected && local.canCopy()) {
                    clipboard = local.spot();
                    note("copied");
                } else note(selected ? "blocked" : "pick");
            }
            case PASTE -> {
                if (clipboard == null || !local.canCopy()) {
                    note("copyFirst");
                    return;
                }
                if (local.queue()
                    .others()
                    .size() >= HologramPlacementQueue.MAX - 1) {
                    note("full");
                    return;
                }
                before = layout();
                previewX = Integer.MIN_VALUE;
                pending = selected = true;
                valid = false;
                until = 0;
            }
            case REMOVE -> {
                if (!selected || local.queue()
                    .others()
                    .isEmpty()) return;
                record(layout());
                local.adjust(
                    local.queue()
                        .advance());
            }
            default -> {}
        }
    }

    private static RayInterval interval(CameraFrame f, int x, int y) {
        return WorldCameraHooks.pixelRayInterval(
            HologramIsometricCamera.OWNER,
            Minecraft.getMinecraft().theWorld,
            (int) ((x + .5) * f.displayWidth() / f.scaledWidth()),
            f.displayHeight() - 1 - (int) ((y + .5) * f.displayHeight() / f.scaledHeight()));
    }

    private void place(CameraFrame f, int x, int y) {
        var ray = interval(f, x, y);
        var world = Minecraft.getMinecraft().theWorld;
        int[] at = ray == null ? null
            : HologramWorldTarget
                .horizontal(ray, f.displayedSlice(), clipboard.y(), world.getHeight(), world::blockExists).anchor;
        valid = at != null;
        if (!valid) return;
        if (local.queue()
            .others() == before.others()) {
            var others = new ArrayList<>(before.others());
            others.add(before.current());
            local.queue()
                .setOthers(others);
        }
        preview(new Spot(at[0], at[1], at[2], clipboard.pose()));
    }

    @Override
    public boolean contains(int x, int y) {
        return active();
    }

    @Override
    public void press(int x, int y, int button) {
        var frame = HologramIsometricCamera.INSTANCE.navigationFrame();
        if (!active() || frame == null || gizmo == null || button != 0) return;
        if (pending) {
            pressed = true;
            place(frame, x, y);
            return;
        }
        if (revision != frame.transformRevision() || !local.spot()
            .equals(painted)) return;
        Handle hit = gizmo.hit(x, y, selected);
        if (hit == Handle.NONE || hit == Handle.BODY) {
            RayInterval ray = interval(frame, x, y);
            double nearest = HologramAdjustPick.hit(local, ray, frame.displayedSlice());
            int index = -1;
            var others = local.queue()
                .others();
            for (int i = 0; i < others.size(); i++) {
                Spot s = others.get(i);
                double distance = HologramAdjustPick.hit(source, s.anchor(), s.pose(), ray, frame.displayedSlice());
                if (Double.isFinite(distance) && (!Double.isFinite(nearest) || distance < nearest)) {
                    index = i;
                    nearest = distance;
                }
            }
            if (index >= 0) {
                var changed = new ArrayList<>(others);
                local.adjust(changed.set(index, local.spot()));
                local.queue()
                    .setOthers(changed);
                gizmo = new HologramAdjustGizmo(frame, source, local.anchor(), local.previewPose());
                lastClick = 0;
            }
            selected = hit == Handle.BODY || Double.isFinite(nearest);
            if (!selected) {
                lastClick = 0;
                return;
            }
            long now = System.nanoTime();
            if (now - lastClick < 300_000_000L && Math.abs(x - lastX) + Math.abs(y - lastY) <= 4) {
                lastClick = 0;
                HologramIsometricCamera.INSTANCE.focusTarget();
                return;
            }
            lastClick = now;
            lastX = x;
            lastY = y;
            hit = Handle.BODY;
        }
        before = layout();
        drag = gizmo.begin(hit, x, y, HologramClient.shiftHeld());
    }

    @Override
    public void drag(int x, int y) {
        if (drag == null || !active()) return;
        drag.update(x, y, HologramClient.shiftHeld(), snap);
        Spot start = before.current();
        var pose = start.pose();
        for (int i = 0; i < Math.floorMod(drag.turns, 4); i++) pose = pose.turn(false);
        preview(new Spot(start.x() + drag.dx, start.y() + drag.dy, start.z() + drag.dz, pose));
    }

    private void preview(Spot target) {
        if (!same(local.spot(), target)) local.adjust(target);
    }

    static boolean same(Spot a, Spot b) {
        return a.x() == b.x() && a.y() == b.y()
            && a.z() == b.z()
            && (a.pose() == b.pose() || Arrays.equals(
                a.pose()
                    .recipe(),
                b.pose()
                    .recipe()));
    }

    @Override
    public void release(int x, int y, int button) {
        if (before == null) return;
        var frame = HologramIsometricCamera.INSTANCE.navigationFrame();
        if (!active() || frame == null
            || button != 0
            || HologramDock.INSTANCE.contains(x, y)
            || frame.transformRevision() != revision) {
            cancel();
            return;
        }
        if (pending) {
            if (!pressed) return;
            place(frame, x, y);
            pressed = false;
            if (!valid || !local.canCopy()) {
                note("outside");
                return;
            }
        } else drag(x, y);
        if (pending || !same(before.current(), local.spot())) {
            if (!allowed(local.spot())) {
                if (!pending) cancel();
                return;
            }
            record(before);
            lastClick = 0;
        }
        before = null;
        cancel();
    }

    @Override
    public void cancel() {
        if (before != null && current()) restore(before);
        before = null;
        drag = null;
        pressed = pending = false;
    }

    private double[] bounds(Spot s) {
        return HologramAdjustPick.bounds(local.display(), s.anchor(), s.pose());
    }

    static boolean intersects(double[] a, double[] b) {
        for (int i = 0; i < 3; i++) if (a[i] >= b[i + 3] || b[i] >= a[i + 3]) return false;
        return true;
    }

    private boolean loaded(double[] b) {
        var world = Minecraft.getMinecraft().theWorld;
        return world != null && HologramWorldFlow.worldPosition((int) b[0], (int) b[1], (int) b[2], world.getHeight())
            && HologramWorldFlow.worldPosition((int) b[3] - 1, (int) b[4] - 1, (int) b[5] - 1, world.getHeight())
            && world
                .checkChunksExist((int) b[0], (int) b[1], (int) b[2], (int) b[3] - 1, (int) b[4] - 1, (int) b[5] - 1);
    }

    private boolean allowed(Spot target) {
        double[] box = bounds(target);
        if (!loaded(box)) {
            note("outside");
            return false;
        }
        for (Spot s : local.queue()
            .others()) {
            if (intersects(box, bounds(s))) {
                note("overlap");
                return false;
            }
        }
        return true;
    }

    boolean nudge(int[] step) {
        return change(step, false);
    }

    boolean rotate(boolean vertical) {
        return change(null, vertical);
    }

    private boolean change(int[] step, boolean vertical) {
        boolean editing = active();
        if (!editing && local.queue()
            .others()
            .isEmpty()) return false;
        if (editing && (before != null || !selected)) return true;
        Spot s = local.spot();
        Spot target = step == null ? new Spot(
            s.x(),
            s.y(),
            s.z(),
            s.pose()
                .turn(vertical))
            : new Spot(s.x() + step[0], s.y() + step[1], s.z() + step[2], s.pose());
        if (allowed(target)) {
            if (editing) record(layout());
            local.adjust(target);
        }
        return true;
    }
}
