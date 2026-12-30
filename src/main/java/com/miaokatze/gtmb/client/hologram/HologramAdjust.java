// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.client.hologram;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import net.minecraft.client.Minecraft;

import org.lwjgl.input.Keyboard;

import com.miaokatze.gtmb.client.hologram.HologramAdjustGizmo.Handle;
import com.miaokatze.gtmb.client.hologram.HologramDockFace.Action;
import com.miaokatze.gtmb.client.hologram.HologramPlacementQueue.Spot;
import com.miaokatze.gtmb.hologram.HologramWorldFlow;
import com.miaokatze.miaokatzecore.api.camera.HeightSlice;
import com.miaokatze.miaokatzecore.api.camera.RayInterval;
import com.miaokatze.miaokatzecore.client.camera.CameraFrame;
import com.miaokatze.miaokatzecore.client.camera.CameraOverlay;
import com.miaokatze.miaokatzecore.client.camera.slice.SliceBackend;

/** A gesture owns a reversible layout, never a material receipt or a placement request. */
final class HologramAdjust implements CameraOverlay {

    static final HologramAdjust INSTANCE = new HologramAdjust();

    private final HologramLocalPlacement local = HologramLocalPlacement.INSTANCE;
    private final HologramGroupLayout.History journal = new HologramGroupLayout.History();
    private HologramState source;
    private int completed;
    private Spot clipboard, painted;
    private boolean selected, snap, pending, valid, pressed;
    private int previewX, previewY;
    private long previewRevision;
    private HologramAdjustGizmo gizmo;
    private HologramAdjustGizmo.Drag drag;
    private HologramPlacementGroups paintedGroups;
    private List<Spot> paintedSiblings;
    private long outlineRevision;
    private HologramAdjustGizmo.Outline[] outlines;
    private int lastDx, lastDy, lastDz, lastTurn;
    private HologramGroupLayout before;
    private HologramAdjustStep stepMode = HologramAdjustStep.ONE;
    private HologramGroupLayout boundedLayout;
    private int boundedMask;
    private double[] groupBounds;
    private long revision, lastClick, until;
    private int lastX, lastY;
    private int shiftSlot = -1, pressX, pressY;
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
        stepMode = HologramAdjustStep.ONE;
        boundedLayout = null;
        groupBounds = null;
        journal.clear();
        clipboard = painted = null;
        gizmo = null;
        paintedGroups = null;
        paintedSiblings = null;
        outlines = null;
        lastClick = until = 0;
    }

    private HologramGroupLayout layout() {
        return new HologramGroupLayout(
            local.spot(),
            local.queue()
                .others(),
            local.queue()
                .groups());
    }

    private void restore(HologramGroupLayout layout) {
        local.queue()
            .setLayout(layout.others(), layout.groups());
        if (!same(local.spot(), layout.current())) local.adjust(layout.current());
    }

    int groupSize() {
        return active() && selected && !pending ? Integer.bitCount(
            local.queue()
                .groups().picked)
            : 0;
    }

    void group(boolean dissolve) {
        if (!active() || !selected || before != null) return;
        HologramGroupLayout old = layout();
        var next = old.groups()
            .group(dissolve);
        if (old.groups() != next) {
            record(old);
            local.queue()
                .setLayout(old.others(), next);
        }
    }

    private void drawMembers(CameraFrame frame) {
        var queue = local.queue();
        var membership = queue.groups();
        var siblings = queue.others();
        if (outlines == null || paintedGroups != membership
            || paintedSiblings != siblings
            || outlineRevision != frame.transformRevision()) {
            paintedGroups = membership;
            paintedSiblings = siblings;
            outlineRevision = frame.transformRevision();
            outlines = new HologramAdjustGizmo.Outline[siblings.size()];
            for (int i = 0; i < siblings.size(); i++) {
                if (membership.picked(i + 1) || membership.members(i + 1) != 0) {
                    outlines[i] = new HologramAdjustGizmo.Outline(frame, bounds(siblings.get(i)));
                }
            }
        }
        HologramAdjustGizmo.drawMembers(outlines, membership, selected && !pending);
    }

    private void record(HologramGroupLayout old) {
        if (!active()) return;
        journal.record(old);
        until = 0;
    }

    private void history(boolean forward) {
        HologramGroupLayout target = journal.peek(forward);
        if (target == null) return;
        if (!loaded(bounds(target.current())) || target.others()
            .stream()
            .anyMatch(s -> !loaded(bounds(s)))) {
            note("outside");
            return;
        }
        restore(journal.travel(forward, layout()));
        selected = target.groups().picked != 0;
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
        if (frame == null || (drag != null || shiftSlot >= 0) && frame.transformRevision() != revision) cancel();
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
            drawMembers(frame);
            gizmo.draw(panel ? -10000 : x, y, selected && !pending, drag);
        } else gizmo = null;
        face.selected = selected;
        face.pending = pending;
        face.snap = snap;
        face.undo = !pending && journal.peek(false) != null;
        face.redo = !pending && journal.peek(true) != null;
        face.copy = selected && !pending && local.canCopy();
        face.paste = !pending && clipboard != null && face.count < HologramPlacementQueue.MAX && local.canCopy();
        face.message = now < until ? message
            : pending ? "placeCopy"
                : !selected ? "pick"
                    : drag != null && drag.snapped ? "aligned" : face.count > 1 ? "reviewEach" : "move";
    }

    boolean key(int code) {
        if (!active()) return false;
        if (code == Keyboard.KEY_G && HologramClient.controlHeld()) {
            group(HologramClient.shiftHeld());
            return true;
        }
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
                var queue = local.queue();
                queue.setLayout(
                    queue.others(),
                    queue.groups()
                        .select(0));
                selected = true;
            }
            return;
        }
        if (!active() || before != null) return;
        switch (action) {
            case UNDO -> history(false);
            case REDO -> history(true);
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

    // Core suspends world picking during pointer capture. The owning overlay still has the
    // displayed navigation frame. The projection ray is uncut; only real terrain uses the world slice.
    static RayInterval interval(CameraFrame f, int x, int y) {
        if (!SliceBackend.canPick(f)) return null;
        int px = (int) ((x + .5) * f.displayWidth() / f.scaledWidth());
        int py = f.displayHeight() - 1 - (int) ((y + .5) * f.displayHeight() / f.scaledHeight());
        return new RayInterval(
            f.ray(px + .5, py + .5),
            0,
            f.projection()
                .far()
                - f.projection()
                    .near());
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
                .setLayout(
                    others,
                    before.groups()
                        .paste(others.size()));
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
        boolean shift = HologramClient.shiftHeld();
        if (hit == Handle.NONE || hit == Handle.BODY) {
            RayInterval ray = interval(frame, x, y);
            double nearest = HologramAdjustPick.hit(local, ray, HeightSlice.disabled());
            int index = -1;
            var others = local.queue()
                .others();
            for (int i = 0; i < others.size(); i++) {
                Spot s = others.get(i);
                double distance = HologramAdjustPick.hit(source, s.anchor(), s.pose(), ray, HeightSlice.disabled());
                if (Double.isFinite(distance) && (!Double.isFinite(nearest) || distance < nearest)) {
                    index = i;
                    nearest = distance;
                }
            }
            boolean found = hit == Handle.BODY || Double.isFinite(nearest);
            if (!found) {
                if (!shift) selected = false;
                lastClick = 0;
                return;
            }
            int slot = index + 1;
            HologramGroupLayout old = layout();
            var groups = old.groups();
            if (shift) {
                // A click toggles on release; dragging the same press retains the existing fine-position gesture.
                before = old;
                shiftSlot = slot;
                pressX = x;
                pressY = y;
                lastClick = 0;
                return;
            }
            restore(old.focus(slot, groups.select(slot)));
            if (slot != 0) {
                gizmo = new HologramAdjustGizmo(frame, source, local.anchor(), local.previewPose());
                lastClick = 0;
            }
            selected = true;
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
        beginDrag(layout(), hit, x, y, shift);
    }

    private void beginDrag(HologramGroupLayout start, Handle hit, int x, int y, boolean shift) {
        before = start;
        drag = gizmo.begin(hit, x, y, shift);
        List<double[]> moving = new ArrayList<>(), fixed = new ArrayList<>();
        for (int i = 0; i <= before.others()
            .size(); i++) {
            (before.groups()
                .picked(i) ? moving : fixed).add(bounds(before.spot(i)));
        }
        drag.buildings(moving.toArray(new double[0][]), fixed.toArray(new double[0][]));
        lastDx = lastDy = lastDz = lastTurn = 0;
    }

    @Override
    public void drag(int x, int y) {
        if (!active()) return;
        if (shiftSlot >= 0) {
            if (!pastClickSlop(x - pressX, y - pressY)) return;
            var frame = HologramIsometricCamera.INSTANCE.navigationFrame();
            if (frame == null || frame.transformRevision() != revision) {
                cancel();
                return;
            }
            int slot = shiftSlot;
            shiftSlot = -1;
            var start = before;
            if (!selected || !start.groups()
                .picked(slot)) {
                start = start.focus(
                    slot,
                    start.groups()
                        .select(slot));
                restore(start);
                if (slot != 0) gizmo = new HologramAdjustGizmo(frame, source, local.anchor(), local.previewPose());
            }
            selected = true;
            beginDrag(start, Handle.BODY, pressX, pressY, true);
        }
        if (drag == null) return;
        drag.update(x, y, HologramClient.shiftHeld(), snap);
        if (lastDx == drag.dx && lastDy == drag.dy && lastDz == drag.dz && lastTurn == drag.turns) return;
        lastDx = drag.dx;
        lastDy = drag.dy;
        lastDz = drag.dz;
        lastTurn = drag.turns;
        restore(before.transform(before.groups().picked, drag.dx, drag.dy, drag.dz, drag.turns, false));
    }

    static boolean pastClickSlop(int dx, int dy) {
        return (long) dx * dx + (long) dy * dy > 9;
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
        } else {
            drag(x, y);
            if (shiftSlot >= 0) {
                var groups = before.groups();
                groups = (selected ? groups : groups.selection(0)).toggle(shiftSlot);
                int focus = !groups.picked(0) && groups.picked != 0 ? Integer.numberOfTrailingZeros(groups.picked) : 0;
                restore(before.focus(focus, groups));
                selected = groups.picked != 0;
                before = null;
                cancel();
                return;
            }
            if (before == null) return;
        }
        if (pending || !same(before.current(), local.spot())) {
            if (!allowed(layout(), pending ? 1 : before.groups().picked)) {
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
        shiftSlot = -1;
        pressed = pending = false;
    }

    private double[] bounds(Spot s) {
        return HologramAdjustPick.bounds(local.display(), s.anchor(), s.pose());
    }

    private double[] bounds(HologramGroupLayout selection, int mask) {
        if (boundedLayout == null || boundedMask != mask
            || boundedLayout.others() != selection.others()
            || !boundedLayout.current()
                .equals(selection.current())) {
            groupBounds = HologramAdjustStep.bounds(selection, mask, this::bounds);
            boundedLayout = selection;
            boundedMask = mask;
        }
        return groupBounds;
    }

    /** Read-only world box [minX,minY,minZ,maxX,maxY,maxZ); an unselected preview is never a command target. */
    double[] selectionBounds() {
        if (!local.activeHeld()) return null;
        if (active()) {
            var selection = layout();
            int picked = selected && !pending ? selection.groups().picked : 0;
            return bounds(selection, picked == 0 ? 1 : picked);
        }
        if (local.locked()) return bounds(local.spot());
        // Match the actual moving ghost; asking for a fresh aim through a sidebar can shift the preview.
        var projection = local.display();
        var shown = MiaoVisonLiteRenderer.lastWorldRenderWitness();
        if (shown == null || shown.state != projection || !shown.moving) return null;
        return HologramWorldMesh.projectionBounds(projection, shown.anchor());
    }

    private boolean hasTarget() {
        return active() && selected
            && !pending
            && before == null
            && local.queue()
                .groups().picked != 0;
    }

    void align(boolean intersection) {
        if (!hasTarget()) return;
        var old = layout();
        int mask = old.groups().picked;
        double[] box = bounds(old, mask);
        var next = HologramAdjustStep.centered(old, box, intersection);
        if (!commitChange(old, next, mask, true)) return;
        boolean x = ((int) (box[3] - box[0]) & 1) != 0;
        boolean z = ((int) (box[5] - box[2]) & 1) != 0;
        note(x || z ? x && z ? "halfXZ" : x ? "halfX" : "halfZ" : "centered");
    }

    void cycleStep() {
        if (hasTarget()) stepMode = stepMode.next();
    }

    String stepLabel() {
        return stepMode.label;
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

    private boolean allowed(HologramGroupLayout layout, int moved) {
        var problem = layout.check(moved, this::bounds, this::loaded);
        if (problem == HologramGroupLayout.Problem.NONE) return true;
        note(problem == HologramGroupLayout.Problem.OUTSIDE ? "outside" : "overlap");
        return false;
    }

    void moveMini(int dx, int dy, int dz) {
        if (!local.activeHeld() || !local.locked() || local.submitting() || active() && !hasTarget()) return;
        if (active() && Math.abs(dx) + Math.abs(dy) + Math.abs(dz) == 1) {
            nudge(new int[] { dx, dy, dz });
            return;
        }
        var old = layout();
        int mask = active() ? old.groups().picked
            : old.groups()
                .select(0).picked;
        commitChange(old, old.transform(mask, dx, dy, dz, 0, false), mask, active());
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
        if (editing && !hasTarget()) return true;
        HologramGroupLayout old = layout();
        int mask = editing ? old.groups().picked
            : old.groups()
                .select(0).picked;
        HologramGroupLayout next;
        if (step == null) next = old.transform(mask, 0, 0, 0, 1, vertical);
        else if (editing) {
            boolean fine = HologramClient.shiftHeld();
            next = stepMode.nudged(old, step, stepMode.needsBounds(fine) ? bounds(old, mask) : null, fine);
        } else next = old.transform(mask, step[0], step[1], step[2], 0, false);
        commitChange(old, next, mask, editing);
        return true;
    }

    private boolean commitChange(HologramGroupLayout old, HologramGroupLayout next, int mask, boolean editing) {
        // A repeated center, rejected sibling, or unloaded target cannot wipe redo or partially move a group.
        if (next == old) return true;
        if (!allowed(next, mask)) return false;
        if (editing) record(old);
        restore(next);
        return true;
    }
}
