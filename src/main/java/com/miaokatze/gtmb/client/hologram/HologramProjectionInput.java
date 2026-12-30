// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.
package com.miaokatze.gtmb.client.hologram;

import net.minecraft.client.Minecraft;

import com.miaokatze.miaokatzecore.api.camera.CameraRay;
import com.miaokatze.miaokatzecore.api.camera.HeightSlice;
import com.miaokatze.miaokatzecore.api.camera.RayInterval;

/** Only clicks on visible locked cells participate. A pending click is bound to a single lock generation. */
final class HologramProjectionInput {

    private static final HologramLocalPlacement LOCAL = HologramLocalPlacement.INSTANCE;
    private static final long DOUBLE_NS = 280_000_000L;
    private static Object first;
    private static int firstX, firstY;
    private static long deadline, firstEpoch;

    private HologramProjectionInput() {}

    private static final com.miaokatze.gtmb.hologram.HologramPreviewPose IDENTITY = new com.miaokatze.gtmb.hologram.HologramPreviewPose();

    static double reach(double vanilla, double obstacle) {
        if (!Double.isFinite(vanilla) || vanilla <= 0 || Double.isNaN(obstacle) || obstacle <= 0) return 0;
        return Math.min(vanilla, obstacle);
    }

    static HologramAdjustPick.Pick aim(Minecraft mc, HologramState state, boolean site) {
        if (state == null || mc.playerController == null
            || mc.thePlayer == null
            || mc.currentScreen != null
            || mc.gameSettings.hideGUI
            || mc.gameSettings.thirdPersonView != 0
            || HologramIsometricCamera.INSTANCE.active()
            || !mc.inGameHasFocus
            || HologramClient.shiftHeld()
            || HologramClient.altHeld()
            || HologramClient.controlHeld()
            || HologramBackgroundTasks.busy()) return null;
        var eye = mc.thePlayer.getPosition(1f);
        var look = mc.thePlayer.getLook(1f);
        double obstacle = Double.POSITIVE_INFINITY;
        var block = mc.objectMouseOver;
        if (block != null && block.hitVec != null
            && block.typeOfHit != net.minecraft.util.MovingObjectPosition.MovingObjectType.MISS)
            obstacle = eye.distanceTo(block.hitVec);
        var ray = new CameraRay(eye.xCoord, eye.yCoord, eye.zCoord, look.xCoord, look.yCoord, look.zCoord);
        return pick(state, site, ray, mc.playerController.getBlockReachDistance(), obstacle);
    }

    static HologramAdjustPick.Pick pick(HologramState state, boolean site, CameraRay ray, double range,
        double obstacle) {
        double limit = reach(range, obstacle);
        if (limit <= 0 || !site && LOCAL.anchor() == null) return null;
        var hit = pick(state, site, new RayInterval(ray, 0, limit));
        return hit != null && hit.distance + .0001 < obstacle ? hit : null;
    }

    static HologramAdjustPick.Pick pick(HologramState state, boolean site, RayInterval ray) {
        return pick(state, site, ray, HologramProjectionLayers.WORLD.layer(state));
    }

    static HologramAdjustPick.Pick pick(HologramState state, boolean site, RayInterval ray, int layer) {
        int[] at = site
            ? new int[] { state.data.getInteger("x"), state.data.getInteger("y"), state.data.getInteger("z") }
            : LOCAL.anchor();
        return HologramAdjustPick
            .pick(state, at, site ? IDENTITY : LOCAL.previewPose(), ray, HeightSlice.disabled(), layer);
    }

    static boolean firstPerson(Minecraft mc, int button) {
        boolean site = !LOCAL.locked() && HologramIsoSite.hasTarget();
        if (!site && (!LOCAL.locked() || !LOCAL.carried())) return false;
        if (button != 0 && button != 1 || HologramClient.shiftHeld()) return false;
        var held = mc.thePlayer.getHeldItem();
        boolean hatch = button == 1 && HologramLocalControllerEdits.isNativeHatch(held);
        boolean empty = button == 1 && held == null;
        if (!hatch && !empty && (site ? HologramIsoSite.get() == null : !LOCAL.activeHeld())) return false;
        if (!site && (hatch || empty) && !LOCAL.hatchShortcut(mc)) return false;
        var shown = MiaoVisonLiteRenderer.lastWorldRenderWitness();
        var state = site ? HologramIsoSite.retainedDisplay() : LOCAL.worldDisplay(System.nanoTime());
        if (shown == null || shown.state != state
            || shown.lists == 0
            || !site && !java.util.Arrays.equals(shown.anchor(), LOCAL.anchor())) return false;
        var hit = aim(mc, state, site);
        if (hit == null) return false;
        HologramWorldTools.clearRejection();
        if (hatch) return site ? HologramIsoSite.interactCell(state, hit, true)
            : HologramIsoStructure.INSTANCE.useHatch(hit, held);
        if (!site && !HologramIsoStructure.INSTANCE.available() && !empty) return false;
        if (button == 1 && (site ? HologramIsoSite.hatchAt(state, hit) : LOCAL.hatchAt(state, hit))) {
            return site ? HologramIsoSite.interactCell(state, hit, true)
                : HologramIsoStructure.INSTANCE.removeHatch(hit);
        }
        if (empty) HologramFieldScreen.beginEmpty();
        else HologramFieldScreen.begin();
        if (HologramFieldScreen.open() && select(state, site, hit)) HologramFieldScreen.follow(state, site, hit);
        return true;
    }

    static boolean select(HologramState state, boolean site, HologramAdjustPick.Pick hit) {
        return select(state, site, hit, -1);
    }

    private static boolean select(HologramState state, boolean site, HologramAdjustPick.Pick hit, int facing) {
        var tray = HologramHatchTrayModel.WORLD;
        if (!tray.armed() && HologramFieldScreen.open()
            && !HologramWorldTools.sameHeld()
            && !HologramClient.controlHeld()
            && !HologramClient.shiftHeld()
            && !HologramClient.altHeld()) {
            var owner = site ? HologramIsoSite.get() : null;
            var selected = owner == null ? HologramIsoStructure.INSTANCE.selection() : owner.editor.selection();
            if (selected != null && !selected.multi() && matches(selected.primary(), site, hit)) {
                selected.clear();
                HologramWorldTools.changed(owner);
                return false;
            }
        }
        if (tray.armed()) {
            var target = site ? HologramIsoSite.get() : null;
            if (target == null ? tray.defer(hit.x, hit.y, hit.z)
                : tray.defer(hit.x - target.x, hit.y - target.y, hit.z - target.z)) return false;
        }
        if (site) {
            if (!HologramIsoSite.interactCell(state, hit, false)) return false;
        } else {
            var editor = HologramIsoStructure.INSTANCE;
            if (!editor.available()) return false;
            editor.pickFromWorld(hit, null);
        }
        if (tray.armed()) {
            var selection = site ? HologramIsoSite.get().editor.selection() : HologramIsoStructure.INSTANCE.selection();
            var picked = selection == null ? null : selection.primary();
            if (!matches(picked, site, hit)) return false;
            tray.apply(facing);
        }
        return true;
    }

    private static boolean matches(HologramState.Cell cell, boolean site, HologramAdjustPick.Pick hit) {
        return cell != null && (site ? cell.x : cell.dx) == hit.x
            && (site ? cell.y : cell.dy) == hit.y
            && (site ? cell.z : cell.dz) == hit.z;
    }

    static boolean restoreHatch(HologramAdjustPick.Pick hit) {
        var site = HologramIsoSite.get();
        var carried = HologramIsoStructure.INSTANCE;
        if (!HologramFieldScreen.open() || (site == null ? !carried.ready() : !site.editable())) return false;
        var selection = site == null ? carried.selection() : site.editor.selection();
        if (selection == null || selection.cells.size() == 0) return false;
        var state = site == null ? carried.state() : site.displayed();
        boolean found = hit == null;
        for (int index : selection.cells.indices()) {
            var cell = state.cells.get(index);
            if (!HologramLocalControllerEdits.isNativeHatch(cell.targetStack)) return false;
            if (hit != null && matches(cell, site != null, hit)) found = true;
        }
        if (!found) return false;
        var detail = new HologramPaletteDetail();
        detail.pickSample(-1, state);
        HologramHatchTrayModel.WORLD.cancel();
        if (site == null) carried.paletteApply(detail);
        else site.editor.paletteApply(detail);
        return true;
    }

    /** Field and inset use different cameras but commit the exact cell captured on press. */
    static final class Stroke {

        private HologramHatchDrag drag;
        private HologramState source;
        private HologramAdjustPick.Pick target;
        private HologramIsoSite site;
        private Object lock;

        boolean begin(HologramState state, boolean onSite, HologramAdjustPick.Pick hit, int x, int y, double yaw,
            double pitch) {
            cancel();
            var sample = HologramHatchTrayModel.WORLD.armedSample();
            if (sample == null || hit == null) return false;
            var owner = onSite ? HologramIsoSite.get() : null;
            if (onSite && owner == null) return false;
            var cell = owner == null
                ? HologramIsoDeclaration.selectedAt(HologramIsoStructure.INSTANCE.state(), hit.x, hit.y, hit.z)
                : HologramIsoDeclaration.selectedAt(state, hit.x - owner.x, hit.y - owner.y, hit.z - owner.z);
            drag = HologramHatchDrag.world(owner, cell, sample, x, y, yaw, pitch);
            if (drag == null) return false;
            source = state;
            target = hit;
            site = owner;
            lock = onSite ? owner : LOCAL.dockIdentity();
            return true;
        }

        void move(int x, int y) {
            if (drag != null) drag.update(x, y);
        }

        void draw() {
            if (drag != null) drag.draw();
        }

        void cancel() {
            drag = null;
            source = null;
            target = null;
            site = null;
            lock = null;
        }

        boolean finish(int x, int y) {
            if (drag == null) return false;
            try {
                int face = drag.update(x, y);
                if (face == HologramHatchDrag.CANCEL || !HologramHatchTrayModel.WORLD.armed()
                    || HologramDock.INSTANCE.contains(x, y)) return true;
                if (site != null ? site != HologramIsoSite.get() || source != site.displayed()
                    : source != LOCAL.display() || lock != LOCAL.dockIdentity() || !LOCAL.locked()) return true;
                if (select(source, site != null, target, face))
                    HologramFieldScreen.follow(source, site != null, target);
                return true;
            } finally {
                cancel();
            }
        }
    }

    static boolean doubleClick(Object prior, Object identity, long remaining, int dx, int dy) {
        return prior != null && prior == identity
            && remaining >= 0
            && remaining <= DOUBLE_NS
            && Math.abs(dx) + Math.abs(dy) <= 5;
    }

    static boolean isoPress(int px, int py) {
        if (!LOCAL.locked() || HologramClient.shiftHeld() || HologramClient.controlHeld() || HologramClient.altHeld()) {
            first = null;
            return false;
        }
        var f = HologramIsometricCamera.INSTANCE.pickFrame();
        if (f == null) return false;
        int x = (int) ((px + .5) * f.scaledWidth() / f.displayWidth());
        int y = (int) ((f.displayHeight() - py - .5) * f.scaledHeight() / f.displayHeight());
        var hit = HologramWorldTools.hit(f, x, y, null);
        if (hit == null) {
            first = null;
            return false;
        }
        if (!moveGesture(f.ownerEpoch(), x, y) && HologramIsoStructure.INSTANCE.available())
            HologramIsoStructure.INSTANCE.pickFromIso(hit);
        return true;
    }

    static boolean moveGesture(long epoch, int x, int y) {
        long now = System.nanoTime();
        if (HologramClient.controlHeld() || HologramClient.shiftHeld() || HologramClient.altHeld()) {
            first = null;
            return false;
        }
        if (firstEpoch == epoch && doubleClick(first, LOCAL.dockIdentity(), deadline - now, x - firstX, y - firstY)) {
            first = null;
            HologramIsoStructure.INSTANCE.finish();
            HologramAdjust.INSTANCE.action(HologramDockFace.Action.ADJUST);
            return true;
        } else {
            firstEpoch = epoch;
            first = LOCAL.dockIdentity();
            deadline = now + DOUBLE_NS;
            firstX = x;
            firstY = y;
        }
        return false;
    }
}
