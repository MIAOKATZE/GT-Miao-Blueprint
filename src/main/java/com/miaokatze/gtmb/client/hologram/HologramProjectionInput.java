// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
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

    static boolean firstPerson(Minecraft mc, int button) {
        if (!LOCAL.locked() || !LOCAL.carried()
            || mc.currentScreen != null
            || mc.gameSettings.hideGUI
            || mc.gameSettings.thirdPersonView != 0
            || HologramIsometricCamera.INSTANCE.active()
            || HologramClient.shiftHeld()
            || HologramClient.altHeld()
            || HologramClient.controlHeld()
            || HologramBackgroundTasks.busy()) return false;
        boolean hatch = button == 1 && LOCAL.hatchShortcut(mc);
        if (!hatch && (button != 0 || !HologramIsoStructure.INSTANCE.available())) return false;
        var shown = MiaoVisonLiteRenderer.lastWorldRenderWitness();
        var state = LOCAL.display();
        if (shown == null || shown.state != state
            || shown.lists == 0
            || !java.util.Arrays.equals(shown.anchor(), LOCAL.anchor())) return false;
        var eye = mc.thePlayer.getPosition(1f);
        var look = mc.thePlayer.getLook(1f);
        var ray = new CameraRay(eye.xCoord, eye.yCoord, eye.zCoord, look.xCoord, look.yCoord, look.zCoord);
        double limit = 64;
        if (mc.objectMouseOver != null && mc.objectMouseOver.hitVec != null)
            limit = Math.min(limit, eye.distanceTo(mc.objectMouseOver.hitVec) + .001);
        var hit = HologramAdjustPick
            .pick(state, LOCAL.anchor(), LOCAL.previewPose(), new RayInterval(ray, 0, limit), HeightSlice.disabled());
        if (hit == null) return false;
        var inventory = mc.thePlayer.inventory;
        int slot = inventory.currentItem;
        var choice = hatch ? mc.thePlayer.getHeldItem()
            .copy() : null;
        if (hatch) inventory.currentItem = LOCAL.projectorSlot();
        var editor = HologramIsoStructure.INSTANCE;
        if (editor.available()) HologramFieldScreen.begin();
        if (HologramFieldScreen.open()) editor.pickFromWorld(hit, choice);
        else if (hatch) inventory.currentItem = slot;
        return true;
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
        var ray = HologramAdjust.interval(f, x, y);
        if (ray == null || !Double.isFinite(HologramAdjustPick.hit(LOCAL, ray, f.displayedSlice()))) {
            first = null;
            return false;
        }
        long now = System.nanoTime();
        if (firstEpoch == f.ownerEpoch()
            && doubleClick(first, LOCAL.dockIdentity(), deadline - now, x - firstX, y - firstY)) {
            first = null;
            HologramAdjust.INSTANCE.action(HologramDockFace.Action.ADJUST);
        } else {
            firstEpoch = f.ownerEpoch();
            first = LOCAL.dockIdentity();
            deadline = now + DOUBLE_NS;
            firstX = x;
            firstY = y;
        }
        return true;
    }
}
