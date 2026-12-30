// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.client.hologram;

import java.io.IOException;

import net.minecraft.client.renderer.Tessellator;

import org.lwjgl.input.Keyboard;
import org.lwjgl.opengl.GL11;

import com.miaokatze.gtmb.hologram.HologramPreviewPose;
import com.miaokatze.miaokatzecore.api.camera.Cutaway;
import com.miaokatze.miaokatzecore.api.camera.HeightSlice;
import com.miaokatze.miaokatzecore.client.camera.CameraFrame;
import com.miaokatze.miaokatzecore.client.camera.CameraOverlay;

/** Routes editor commands only inside a live controller projection. The host still owns mouse capture. */
final class HologramWorldTools implements CameraOverlay {

    static final HologramWorldTools BOX = new HologramWorldTools();
    private static final HologramPreviewPose IDENTITY = new HologramPreviewPose();
    private HologramControllerSelection captured;
    private int from, startX, startY, endX, endY;
    private long revision;
    private boolean additive, sample;
    private HologramHatchDrag gesture;

    static void releaseLayer() {
        if (!HologramLocalPlacement.INSTANCE.active() && !HologramIsoSite.hasTarget())
            HologramProjectionLayers.WORLD.bind(null, 0, 0);
    }

    private HologramWorldTools() {}

    static boolean sameHeld() {
        return Keyboard.isCreated() && (held("sameType") || held("sameTypeAdd"));
    }

    private static boolean held(String name) {
        var bindings = HologramEditorBindings.shared();
        var cmd = bindings.get(name);
        return cmd != null && cmd.key != Keyboard.KEY_NONE
            && Keyboard.isKeyDown(cmd.key)
            && bindings.matches(name, cmd.key, HologramKeyBindings.modifiers());
    }

    private static HologramControllerSelection live(HologramIsoSite site) {
        var carried = HologramIsoStructure.INSTANCE;
        if (site != null) {
            if (site.editable()) return site.editor.selection();
            return HologramHatchTrayModel.WORLD.armed() ? site.editor.presented(site.displayed()) : null;
        }
        return carried.ready() || HologramHatchTrayModel.WORLD.armed() && carried.state() != null ? carried.selection()
            : null;
    }

    /** Only confirmed locks and selections qualify. A moving cursor must never steer terrain removal. */
    static Cutaway.Focus workFocus() {
        var site = HologramIsoSite.get();
        if (site != null) {
            var selection = site.editor.selection();
            var cell = selection == null ? null : selection.primary();
            return cell == null ? new Cutaway.Focus(site.x, site.y, site.z) : new Cutaway.Focus(cell.x, cell.y, cell.z);
        }
        var local = HologramLocalPlacement.INSTANCE;
        if (!local.locked() || !local.activeHeld()) return null;
        int[] at = local.presentedAnchor();
        if (at == null) return null;
        var selection = HologramIsoStructure.INSTANCE.selection();
        var cell = selection == null ? null : selection.primary();
        if (cell == null) return new Cutaway.Focus(at[0], at[1], at[2]);
        var pivot = local.pivot();
        var offset = local.previewPose()
            .apply(cell.dx - pivot[0], cell.dy - pivot[1], cell.dz - pivot[2]);
        return new Cutaway.Focus(at[0] + offset[0], at[1] + offset[1], at[2] + offset[2]);
    }

    static boolean changed(HologramIsoSite site) {
        HologramDockActions.interacted();
        try {
            if (site == null) HologramIsoStructure.INSTANCE.selectionChanged();
            else site.editor.selectionChanged();
            return true;
        } catch (IOException invalid) {
            HologramClient.selectionNotice(HologramIsoSite.tr("recheck", "候选或现场已变化，请重新选择。"));
            return false;
        }
    }

    // A second press on the same cell starts a facing drag with the pending model.
    static boolean point(HologramControllerSelection selection, int rank, boolean same, boolean additive) {
        if (HologramHatchTrayModel.WORLD.armed()) selection.pick(rank, false, false);
        else if (!same && HologramClient.shiftHeld()) selection.range(rank, additive);
        else if (!same && !additive && !selection.multi() && selection.cells.first() == rank) return false;
        else selection.pick(rank, same, additive);
        return true;
    }

    static boolean key(int key) {
        if (HologramAdjust.INSTANCE.active() || HologramBackgroundTasks.busy()) return false;
        var site = HologramIsoSite.get();
        var carried = HologramIsoStructure.INSTANCE;
        String command = HologramEditorBindings.shared()
            .match(key, HologramKeyBindings.modifiers());
        if (("layerUp".equals(command) || "layerDown".equals(command)
            || "allLayers".equals(command) && (site != null && site.editable() || carried.ready()))
            && HologramFieldScreen.layerControls()
                .bindCurrent()) {
            var target = live(site);
            var cell = target == null ? null : target.primary();
            HologramFieldScreen.layerControls()
                .command(command, cell == null ? null : cell.dy);
            HologramDockActions.interacted();
            return true;
        }
        if (site == null ? !carried.available() : !site.editable()) return false;
        if ("sameType".equals(command) || "sameTypeAdd".equals(command)) return true;
        boolean channels = "channels".equals(command);
        if (channels || "candidates".equals(command)) {
            if (site != null) site.editor
                .action(channels ? HologramDockFace.Action.SITE_CHANNEL : HologramDockFace.Action.SITE_HATCH);
            else carried.openTool(channels);
            HologramDockActions.interacted();
            return true;
        }
        var selection = live(site);
        if (selection == null) return false;
        if ("editUndo".equals(command) || "editRedo".equals(command)) {
            boolean forward = "editRedo".equals(command);
            if (site == null) carried.travel(forward);
            else site.editor.travel(forward);
            HologramDockActions.interacted();
            return true;
        }
        if (selection.command(command)) {
            changed(site);
            return true;
        }
        if ("hatchFacing".equals(command) && selection.primary() != null) {
            if (site != null && site.page == HologramIsoSite.Page.HATCH)
                site.editor.action(HologramDockFace.Action.SITE_GROUP);
            else if (site == null && carried.hatchTab) carried.control(false);
            else return false;
            HologramDockActions.interacted();
            return true;
        }
        return false;
    }

    static HologramAdjustPick.Pick hit(CameraFrame frame, int x, int y, HologramIsoSite site) {
        var ray = HologramAdjust.interval(frame, x, y);
        if (ray == null) return null;
        if (site == null) {
            var local = HologramLocalPlacement.INSTANCE;
            if (!local.locked() || !local.activeHeld()) return null;
            return HologramAdjustPick
                .pick(local.display(), local.anchor(), local.previewPose(), ray, HeightSlice.disabled());
        }
        var pick = HologramAdjustPick
            .pick(site.displayed(), new int[] { site.x, site.y, site.z }, IDENTITY, ray, HeightSlice.disabled());
        return pick != null && HologramIsometricCamera.INSTANCE.visibleSiteCell(frame, ray, pick, x, y) ? pick : null;
    }

    private static java.lang.ref.WeakReference<HologramState> rejected;
    private static HologramAdjustPick.Pick rejectedCell;
    private static long rejectedUntil;

    static void clearRejection() {
        rejected = null;
        rejectedCell = null;
    }

    static void reject(HologramState state, HologramAdjustPick.Pick hit) {
        rejected = new java.lang.ref.WeakReference<>(state);
        rejectedCell = hit;
        rejectedUntil = System.nanoTime() + 1_200_000_000L;
    }

    /** The mesh owner has installed the precise projection transform and saves GL state. */
    static void outline(HologramState rendered, int layer, boolean inset) {
        var local = HologramLocalPlacement.INSTANCE;
        var site = HologramIsoSite.get();
        var carried = HologramIsoStructure.INSTANCE;
        boolean placed = HologramIsoSite.retainedDisplay() == rendered;
        if (placed || local.locked() && local.carried() && local.display() == rendered) {
            var mc = net.minecraft.client.Minecraft.getMinecraft();
            if (mc.thePlayer.getHeldItem() == null
                || HologramLocalControllerEdits.isNativeHatch(mc.thePlayer.getHeldItem())
                || (placed ? site != null : local.activeHeld())) {
                var hit = inset ? HologramFieldScreen.insetHover(rendered)
                    : HologramFieldScreen.open() ? HologramFieldScreen.hover(rendered)
                        : HologramProjectionInput.aim(mc, rendered, placed);
                if (hit != null) {
                    prepareLines();
                    GL11.glColor4f(.56f, 1f, .87f, .97f);
                    var tess = Tessellator.instance;
                    tess.startDrawing(GL11.GL_LINES);
                    MiaoVisonLiteRenderer.emitSelectionEdges(tess, hit.x, hit.y, hit.z, 0xfff);
                    tess.draw();
                    if (HologramClient.shiftHeld() && !HologramHatchTrayModel.WORLD.armed()) {
                        var state = placed ? rendered : carried.state();
                        var selection = placed ? site == null ? null : site.editor.presented(rendered)
                            : carried.selection();
                        if (selection != null && state != null) {
                            int ox = placed ? 0 : state.data.getInteger("x");
                            int oy = placed ? 0 : state.data.getInteger("y");
                            int oz = placed ? 0 : state.data.getInteger("z");
                            int rank = new HologramRenderGeometry(state).ordinalAt(hit.x + ox, hit.y + oy, hit.z + oz);
                            range(selection.cells.rangeBounds(state, rank), ox, oy, oz);
                        }
                    }
                }
            }
        }
        if (rejected != null && System.nanoTime() >= rejectedUntil) clearRejection();
        if (rejected != null && rejected.get() == rendered) {
            prepareLines();
            GL11.glLineWidth(3f);
            GL11.glColor4f(1f, .22f, .18f, 1f);
            var t = Tessellator.instance;
            t.startDrawing(GL11.GL_LINES);
            MiaoVisonLiteRenderer.emitSelectionEdges(t, rejectedCell.x, rejectedCell.y, rejectedCell.z, 0xfff);
            t.draw();
        }
        if (placed && site == null) return;
        if (!placed && (local.display() != rendered || !local.locked())) return;
        var selection = placed ? site.editor.presented(rendered) : carried.selection();
        if (selection == null
            || placed && site.page != HologramIsoSite.Page.HATCH && site.page != HologramIsoSite.Page.CHANNEL) return;
        var cap = placed ? site.page == HologramIsoSite.Page.CHANNEL ? site.editor.capability() : null
            : carried.hatchTab ? null : carried.capability();
        int[] lines = selection.outlines(cap, layer);
        if (lines.length == 0) return;
        prepareLines();
        if (selection.scope() != null && selection.scope()
            .visibleCount() > 0) GL11.glColor4f(1f, .77f, .28f, .95f);
        else GL11.glColor4f(.24f, .96f, .91f, .93f);
        int x = placed ? site.x : 0, y = placed ? site.y : 0, z = placed ? site.z : 0;
        var tess = Tessellator.instance;
        tess.startDrawing(GL11.GL_LINES);
        for (int i = 0; i < lines.length; i += 4) {
            if (i != 0 && i % 4096 == 0) {
                tess.draw();
                tess.startDrawing(GL11.GL_LINES);
            }
            MiaoVisonLiteRenderer
                .emitSelectionEdges(tess, x + lines[i], y + lines[i + 1], z + lines[i + 2], lines[i + 3]);
        }
        tess.draw();
        if (cap != null) return;
        var conflicts = placed ? site.editor.incompatibleSampleIndices() : carried.incompatibleSampleIndices();
        if (conflicts.isEmpty()) return;
        var state = placed ? rendered : carried.state();
        GL11.glColor4f(1, .25f, .21f, 1);
        GL11.glLineWidth(3f);
        tess.startDrawing(GL11.GL_LINES);
        int batch = 0;
        for (int i = conflicts.nextSetBit(0); i >= 0; i = conflicts.nextSetBit(i + 1)) {
            var cell = state.cells.get(i);
            if (layer != Integer.MAX_VALUE && cell.dy != layer) continue;
            if (batch++ == 4096) {
                tess.draw();
                tess.startDrawing(GL11.GL_LINES);
                batch = 1;
            }
            MiaoVisonLiteRenderer.emitSelectionEdges(tess, x + cell.dx, y + cell.dy, z + cell.dz, 0xfff);
        }
        tess.draw();
    }

    static void range(net.minecraft.world.gen.structure.StructureBoundingBox box, int x, int y, int z) {
        if (box == null) return;
        GL11.glPushMatrix();
        try {
            GL11.glTranslated(box.minX - x, box.minY - y, box.minZ - z);
            GL11.glScaled(box.maxX - box.minX + 1, box.maxY - box.minY + 1, box.maxZ - box.minZ + 1);
            var tess = Tessellator.instance;
            tess.startDrawing(GL11.GL_LINES);
            tess.setColorRGBA_F(.56f, 1f, .87f, .90f);
            MiaoVisonLiteRenderer.emitSelectionEdges(tess, 0, 0, 0, 0xfff);
            tess.draw();
        } finally {
            GL11.glPopMatrix();
        }
    }

    private static void prepareLines() {
        GL11.glDisable(GL11.GL_TEXTURE_2D);
        GL11.glDisable(GL11.GL_ALPHA_TEST);
        GL11.glDisable(GL11.GL_FOG);
        GL11.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
        GL11.glLineWidth(2f);
    }

    private static int rank(CameraFrame frame, int x, int y, HologramIsoSite site) {
        var p = hit(frame, x, y, site);
        if (p == null) return -1;
        var cell = site == null
            ? HologramIsoDeclaration.selectedAt(HologramIsoStructure.INSTANCE.state(), p.x, p.y, p.z)
            : HologramIsoDeclaration.selectedAt(site.displayed(), p.x - site.x, p.y - site.y, p.z - site.z);
        return cell == null ? -1 : cell.index;
    }

    @Override
    public boolean contains(int x, int y) {
        var frame = HologramIsometricCamera.INSTANCE.navigationFrame();
        var site = HologramIsoSite.get();
        return frame != null && live(site) != null && rank(frame, x, y, site) >= 0;
    }

    @Override
    public void press(int x, int y, int button) {
        cancel();
        var frame = HologramIsometricCamera.INSTANCE.navigationFrame();
        var site = HologramIsoSite.get();
        if (button != 0 || frame == null || live(site) == null) return;
        from = rank(frame, x, y, site);
        if (from < 0) return;
        revision = frame.transformRevision();
        startX = endX = x;
        startY = endY = y;
        captured = live(site);
        HologramChoicePanel.INSTANCE.blur();
        sample = HologramHatchTrayModel.WORLD.armed();
        if (sample) {
            var state = site == null ? HologramIsoStructure.INSTANCE.state() : site.displayed();
            gesture = HologramHatchDrag
                .iso(frame, site, state.cells.get(from), HologramHatchTrayModel.WORLD.armedSample(), x, y);
        }
        additive = HologramClient.controlHeld();
    }

    @Override
    public void drag(int x, int y) {
        if (gesture != null) gesture.update(x, y);
        endX = x;
        endY = y;
    }

    void drawBox() {
        if (gesture != null) gesture.draw();
        if (captured == null || sample) return;
        int x0 = Math.min(startX, endX), y0 = Math.min(startY, endY);
        int x1 = Math.max(startX, endX) + 1, y1 = Math.max(startY, endY) + 1;
        int line = 0xe265e9db;
        net.minecraft.client.gui.Gui.drawRect(x0, y0, x1, y1, 0x244acbb8);
        net.minecraft.client.gui.Gui.drawRect(x0, y0, x1, y0 + 1, line);
        net.minecraft.client.gui.Gui.drawRect(x0, y1 - 1, x1, y1, line);
        net.minecraft.client.gui.Gui.drawRect(x0, y0, x0 + 1, y1, line);
        net.minecraft.client.gui.Gui.drawRect(x1 - 1, y0, x1, y1, line);
    }

    @Override
    public void release(int x, int y, int button) {
        var before = captured;
        var drag = gesture;
        cancel();
        if (before == null || button != 0 || HologramDock.INSTANCE.contains(x, y)) return;
        var frame = HologramIsometricCamera.INSTANCE.navigationFrame();
        var site = HologramIsoSite.get();
        if (frame == null || frame.transformRevision() != revision || before != live(site)) return;
        int facing = drag == null ? -1 : drag.update(x, y);
        if (facing == HologramHatchDrag.CANCEL) return;
        int to = drag == null ? rank(frame, x, y, site) : from;
        if (to < 0) return;
        var tray = HologramHatchTrayModel.WORLD;
        boolean click = Math.abs(x - startX) + Math.abs(y - startY) <= 3;
        if (sample) {
            if (drag == null && !click || !tray.armed() || to != from) return;
            var state = site == null ? HologramIsoStructure.INSTANCE.state() : site.displayed();
            var cell = state.cells.get(to);
            if (tray.defer(cell.dx, cell.dy, cell.dz)) return;
            before.pick(to, false, false);
        } else if (click) before.range(to, additive);
        else before.box(from, to, additive);
        if (!changed(site)) return;
        if (sample && before.primary() != null && before.primary().index == to) tray.apply(facing);
    }

    @Override
    public void cancel() {
        gesture = null;
        captured = null;
    }
}
