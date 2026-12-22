// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.client.hologram;

import java.io.IOException;

import net.minecraft.client.renderer.Tessellator;

import org.lwjgl.input.Keyboard;
import org.lwjgl.opengl.GL11;

import com.miaokatze.gtmb.hologram.HologramPreviewPose;
import com.miaokatze.miaokatzecore.client.camera.CameraFrame;
import com.miaokatze.miaokatzecore.client.camera.CameraOverlay;

/** Routes editor commands only inside a live controller projection. The host still owns mouse capture. */
final class HologramWorldTools implements CameraOverlay {

    static final HologramWorldTools BOX = new HologramWorldTools();
    private static final HologramPreviewPose IDENTITY = new HologramPreviewPose();
    private HologramControllerSelection captured;
    private int from, startX, startY, endX, endY;
    private long revision;
    private boolean additive;
    private static boolean layerOwned;
    private static int priorLayer;

    static void releaseLayer() {
        if (!layerOwned || HologramLocalPlacement.INSTANCE.active() || HologramIsoSite.hasTarget()) return;
        HologramRenderer.projectionLayer = priorLayer;
        layerOwned = false;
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
        if (site != null) return site.editable() ? site.editor.selection() : null;
        return carried.ready() ? carried.selection() : null;
    }

    private static void changed(HologramIsoSite site) {
        HologramDockActions.interacted();
        try {
            if (site == null) HologramIsoStructure.INSTANCE.selectionChanged();
            else site.editor.selectionChanged();
        } catch (IOException invalid) {
            HologramClient.selectionNotice(HologramIsoSite.tr("recheck", "候选或现场已变化，请重新选择。"));
        }
    }

    static boolean key(int key) {
        if (HologramAdjust.INSTANCE.active() || HologramBackgroundTasks.busy()) return false;
        var site = HologramIsoSite.get();
        var carried = HologramIsoStructure.INSTANCE;
        if (site == null ? !carried.available() : !site.editable()) return false;
        String command = HologramEditorBindings.shared()
            .match(key, HologramKeyBindings.modifiers());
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
        if ("allLayers".equals(command) || "layerUp".equals(command) || "layerDown".equals(command)) {
            if (!layerOwned) priorLayer = HologramRenderer.projectionLayer;
            layerOwned = true;
            HologramRenderer.projectionLayer = selection.layer(HologramRenderer.projectionLayer, command);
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
                .pick(local.display(), local.anchor(), local.previewPose(), ray, frame.displayedSlice());
        }
        var pick = HologramAdjustPick
            .pick(site.displayed(), new int[] { site.x, site.y, site.z }, IDENTITY, ray, frame.displayedSlice());
        return pick != null && HologramIsometricCamera.INSTANCE.visibleSiteCell(frame, ray, pick, x, y) ? pick : null;
    }

    /** The mesh owner has installed the precise projection transform and saves GL state. */
    static void outline(HologramState rendered, int layer) {
        var local = HologramLocalPlacement.INSTANCE;
        var site = HologramIsoSite.get();
        var carried = HologramIsoStructure.INSTANCE;
        boolean placed = HologramIsoSite.retainedDisplay() == rendered;
        if (placed || local.locked() && local.carried() && local.display() == rendered) {
            var mc = net.minecraft.client.Minecraft.getMinecraft();
            if (mc.thePlayer.getHeldItem() == null
                || HologramLocalControllerEdits.isNativeHatch(mc.thePlayer.getHeldItem())
                || (placed ? site != null : local.activeHeld())) {
                var hit = HologramFieldScreen.open() ? HologramFieldScreen.hover(rendered)
                    : HologramProjectionInput.aim(mc, rendered, placed);
                if (hit != null) {
                    prepareLines();
                    GL11.glColor4f(.56f, 1f, .87f, .97f);
                    var tess = Tessellator.instance;
                    tess.startDrawing(GL11.GL_LINES);
                    MiaoVisonLiteRenderer.emitSelectionEdges(tess, hit.x, hit.y, hit.z, 0xfff);
                    tess.draw();
                }
            }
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
        return false;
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
        additive = HologramClient.controlHeld();
    }

    @Override
    public void drag(int x, int y) {
        endX = x;
        endY = y;
    }

    void drawBox() {
        if (captured == null) return;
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
        cancel();
        if (before == null || button != 0 || HologramDock.INSTANCE.contains(x, y)) return;
        var frame = HologramIsometricCamera.INSTANCE.navigationFrame();
        var site = HologramIsoSite.get();
        if (frame == null || frame.transformRevision() != revision || before != live(site)) return;
        int to = rank(frame, x, y, site);
        if (to < 0) return;
        before.box(from, to, additive);
        changed(site);
    }

    @Override
    public void cancel() {
        captured = null;
    }
}
