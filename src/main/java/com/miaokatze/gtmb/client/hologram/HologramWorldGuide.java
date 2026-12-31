// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.client.hologram;

import java.util.ArrayList;
import java.util.List;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.ScaledResolution;
import net.minecraft.nbt.NBTTagCompound;

import org.lwjgl.input.Mouse;

import com.miaokatze.gtmb.hologram.HologramStockNativeWire.Phase;
import com.miaokatze.gtmb.hologram.HologramWorldFlow;
import com.miaokatze.miaokatzecore.api.ui.component.UiRect;
import com.miaokatze.miaokatzecore.api.ui.hud.MiaoTopHUD;
import com.miaokatze.miaokatzecore.api.ui.hud.MiaoTopHUD.Priority;
import com.miaokatze.miaokatzecore.api.ui.hud.MiaoTopHUD.Tone;

/** Contextual world guidance shares one centered, width-bounded top panel. */
final class HologramWorldGuide {

    static final class RenderWitness {

        final int centerX, top, width, height;
        final List<String> rows;

        RenderWitness(int centerX, int top, int width, int height, List<String> rows) {
            this.centerX = centerX;
            this.top = top;
            this.width = width;
            this.height = height;
            this.rows = java.util.Collections.unmodifiableList(new ArrayList<>(rows));
        }
    }

    private static final String ID = "gtmb:projector";
    private static final MiaoTopHUD.Handle HUD = MiaoTopHUD.open(ID);
    private static final UiRect[] NONE = new UiRect[0];
    private static MiaoTopHUD.Card card;
    private static List<String> previous;
    private static String previousResult;
    private static Tone previousTone;

    private static final String[] AXES = { "↑ +Z   → -X", "↑ -X   → -Z", "↑ -Z   → +X", "↑ +X   → +Z" };

    private HologramWorldGuide() {}

    private static void drawNavigation(FontRenderer font, ScaledResolution screen) {
        var camera = HologramIsometricCamera.INSTANCE;
        if (!camera.active()) return;
        var frame = camera.navigationFrame();
        if (frame == null) return;
        String label = HologramClient.text("camera.views", "F Focus · Home ISO · End Top");
        String axes = AXES[(int) camera.nudgeYaw(frame) / 90];
        int axisWidth = font.getStringWidth(axes);
        int width = font.getStringWidth(label) + 14 + axisWidth;
        int x = (screen.getScaledWidth() - width) / 2;
        int y = screen.getScaledHeight() - 54;
        if (x < 5 || y < 100) return;
        var dock = HologramDock.INSTANCE;
        if (dock.visible()) {
            int[] box = HologramDockGuideBox.place(
                screen.getScaledWidth(),
                screen.getScaledHeight(),
                width + 10,
                16,
                y - 4,
                dock.x(),
                dock.y(),
                dock.face()
                    .width(),
                dock.shownHeight());
            if (box == null) return;
            x = box[0] + 5;
            y = box[1] + 4;
        }
        Gui.drawRect(x - 5, y - 4, x + width + 5, y + 12, 0x99000000);
        font.drawStringWithShadow(label, x, y, 0xD8E4ED);
        font.drawStringWithShadow(axes, x + width - axisWidth, y, 0x7FFFFF);
    }

    static void dockGuide(ScaledResolution screen, long now) {
        // One next step, not a duplicate of every dock control. Preserve the cut/selection/task HUD in its own modes.
        var dock = HologramDock.INSTANCE;
        var face = dock.face();
        if (face.structureActive) return;
        String hint = face.guideKey();
        if (hint != null) {
            drawDock(placementGuide(face, hint, screen), screen);
            return;
        }
        clearPlacementGuide();
        var cut = HologramCutClient.INSTANCE;
        NBTTagCompound selection = cut.selecting() ? cut.selectionSnapshot()
            : HologramClient.localAreaRenderSelection();
        String status = selection == null ? "" : selectionCursorText(selection);
        if (cut.cameraContext() && status.isEmpty()) status = cut.cameraStatus();
        if (status.isEmpty()) {
            var progress = HologramClientProgress.view("server", "");
            if (progress != null) status = HologramProgressView.summary(progress, now);
        }
        if (!status.isEmpty()) drawDock(java.util.Collections.singletonList(status), screen);
        else drawNavigation(Minecraft.getMinecraft().fontRenderer, screen);
    }

    private static final HologramProjectionHud measurement = new HologramProjectionHud();
    private static HologramProjectionHud.Size size;
    private static List<String> guideRows;
    private static int shownCompleted;
    private static boolean shownCompact;
    private static String shownHint, shownKey, shownLanguage;

    static void clearPlacementGuide() {
        measurement.changed(null, null, null, null, null);
        guideRows = null;
        size = null;
    }

    private static List<String> placementGuide(HologramDockFace face, String hint, ScaledResolution screen) {
        boolean moving = "guide.moving".equals(hint);
        var local = HologramLocalPlacement.INSTANCE;
        HologramState source = (moving || "LOCKED".equals(face.context)) ? local.display() : null;
        int[] at = source == null ? null : face.anchor;
        boolean group = face.editing && face.selected && !face.pending;
        boolean changed = measurement.changed(
            source,
            source == null ? null : local.previewPose(),
            group ? local.queue()
                .others() : null,
            group ? local.queue()
                .groups() : null,
            at);
        if (changed) {
            // Moving uses the position the renderer actually showed, never a fresh ray through the sidebar.
            double[] bounds = at == null ? null
                : moving ? HologramAdjustPick.bounds(source, at, local.previewPose())
                    : HologramAdjust.INSTANCE.selectionBounds();
            size = HologramProjectionHud.measure(bounds);
        }
        boolean compact = face.collapsed || screen.getScaledWidth() < 460 || screen.getScaledHeight() < 270;
        int completed = at == null || moving ? 0 : local.completed();
        String language = Minecraft.getMinecraft().gameSettings.language;
        if (!changed && guideRows != null
            && shownCompact == compact
            && completed == shownCompleted
            && hint.equals(shownHint)
            && face.toggleKey.equals(shownKey)
            && java.util.Objects.equals(language, shownLanguage)) return guideRows;
        shownHint = hint;
        shownKey = face.toggleKey;
        shownLanguage = language;
        shownCompact = compact;
        shownCompleted = completed;
        return guideRows = HologramProjectionHud.rows(
            hint,
            compact,
            face.editing,
            HologramClient.isoKeyBound(shownKey) ? shownKey : null,
            size,
            at,
            completed,
            HologramWorldGuide::guide);
    }

    /** The old read-only placement display has no dock; measure exactly the snapshot and landing that were drawn. */
    static void snapshotReadout(List<String> lines, MiaoVisonLiteRenderer.WorldRenderWitness shown) {
        int[] at = { shown.anchorX, shown.anchorY, shown.anchorZ };
        var measured = HologramProjectionHud.measure(HologramWorldMesh.projectionBounds(shown.state, at));
        if (measured == null) return;
        HologramProjectionHud.addSize(lines, measured, false, HologramWorldGuide::guide);
        lines.add(targetLine(0, at));
    }

    static String targetLine(int completed, int[] at) {
        return HologramProjectionHud.targetLine(completed, at, HologramWorldGuide::guide);
    }

    private static String guide(String suffix, String fallback) {
        return HologramClient.text("dock.guide." + suffix, fallback);
    }

    static RenderWitness lastRenderWitness() {
        var layout = MiaoTopHUD.lastLayout();
        if (layout == null || !ID.equals(MiaoTopHUD.lastOwner())) return null;
        var box = layout.bounds;
        return new RenderWitness(
            (int) (box.x + box.width / 2),
            (int) box.y,
            (int) box.width,
            (int) box.height,
            java.util.Arrays.asList(layout.rows));
    }

    static String selectionCursorKey(NBTTagCompound selection) {
        int pending = selection.getInteger("areaPendingCorner");
        if (pending == 1) return "worldGuideSelectionSecond";
        if (pending == 2) return "worldGuideSelectionFirst";
        if (selection.getIntArray("areaPoints").length == 6) return "worldGuideSelectionDone";
        return selection.getBoolean("areaMore") ? "worldGuideSelectionMore" : "worldGuideSelectionBoth";
    }

    static String selectionCursorText(NBTTagCompound selection) {
        if (selection.getBoolean("areaContinuous")) {
            String stage = selection.getBoolean("areaPolygonClosed")
                ? selection.getBoolean("areaPolygonHeightChosen") ? "continuousReady" : "continuousHeight"
                : "continuousLine";
            if (HologramIsometricCamera.INSTANCE.active()) stage += "Camera";
            return modeText(selection.getString("areaPolygonMode")) + " · "
                + String.format(
                    java.util.Locale.ROOT,
                    HologramClient.text(stage, "%s / %s"),
                    HologramSelectionInput.continuousLabel(),
                    HologramSelectionInput.continuousLabel());
        }
        if (HologramIsometricCamera.INSTANCE.active()) {
            return HologramClient
                .text(cameraSelectionKey(selection, HologramClient.controlHeld()), "Hold Ctrl to select");
        }
        String key = selectionCursorKey(selection);
        String fallback = "worldGuideSelectionSecond".equals(key) ? "Right: point 2"
            : "worldGuideSelectionFirst".equals(key) ? "Left: point 1"
                : "worldGuideSelectionDone".equals(key) ? "Selected"
                    : "worldGuideSelectionMore".equals(key) ? "More boxes · Left: point 1 · Right: point 2"
                        : "Left: point 1 · Right: point 2";
        return modeText(selection.getString("areaInputMode")) + " · " + HologramClient.text(key, fallback);
    }

    static String cameraSelectionKey(NBTTagCompound selection, boolean control) {
        if (selection.getIntArray("areaPoints").length == 6) return "camera.selectionDone";
        if (!control) return "camera.selectionHold";
        int pending = selection.getInteger("areaPendingCorner");
        if (pending == 1) return "camera.selectionSecond";
        if (pending == 2) return "camera.selectionFirst";
        return "camera.selectionBoth";
    }

    private static String modeText(String mode) {
        return HologramClient.text("selectionMode." + (mode.isEmpty() ? "replace" : mode), mode);
    }

    static void selectionGuide(List<String> lines, NBTTagCompound selection) {
        if (selection == null) return;
        boolean camera = HologramIsometricCamera.INSTANCE.active();
        String free = HologramSelectionInput.continuousLabel();
        if (selection.getBoolean("areaContinuous")) {
            boolean closed = selection.getBoolean("areaPolygonClosed");
            boolean height = selection.getBoolean("areaPolygonHeightChosen");
            String stage = !closed ? "guide.polygonVertices" : height ? "guide.polygonReady" : "guide.polygonHeight";
            lines.add(
                String.format(
                    java.util.Locale.ROOT,
                    HologramClient.text(stage, "Left: polygon point · %s: finish"),
                    free));
            if (!closed) lines.add(
                String.format(
                    java.util.Locale.ROOT,
                    HologramClient
                        .text("guide.polygonCount", "Vertices %d · Click the first point to close (at least 3)"),
                    selection.getIntArray("areaPolygon").length / 3));
            lines.add(
                HologramClient.text("guide.selectionUndo", "Ctrl+Z: undo · Ctrl+Y: redo · Delete: remove last point"));
            lines.add(
                String.format(
                    java.util.Locale.ROOT,
                    camera
                        ? HologramClient
                            .text("guide.polygonCamera", "Ctrl+left: vertex / height · %s / Esc: normal view")
                        : HologramClient.text(
                            "guide.selectionExit",
                            "Alt+wheel: depth · %s: isometric view · Esc: cancel selection"),
                    HologramIsometricCamera.INSTANCE.toggleLabel()));
            return;
        }
        boolean complete = selection.getIntArray("areaPoints").length == 6;
        if (complete) {
            lines.add(
                camera
                    ? HologramClient.text(
                        "guide.selectionConfirmCamera",
                        "Release Ctrl, Shift+left: confirm · Arrows: move · Alt+Up/Down: height")
                    : HologramClient
                        .text("guide.selectionConfirm", "Shift+right: confirm · Arrows: move · Alt+Up/Down: height"));
            if (HologramClient.controlHeld()) lines.add(
                HologramClient
                    .text("guide.selectionUndoEdit", "Ctrl+Z: undo · Ctrl+Y: redo · Delete: remove latest selection"));
            else if (HologramClient.shiftHeld()) lines.add(
                String.format(
                    java.util.Locale.ROOT,
                    HologramClient.text(
                        "guide.selectionShiftEdit",
                        "Shift+Z: merge regions · Shift+%s: subtract polygon · Delete: remove latest selection"),
                    free));
            else lines.add(
                String.format(
                    java.util.Locale.ROOT,
                    HologramClient.text(
                        "guide.selectionEdit",
                        "Z / Alt+Z: add / subtract · %s: polygon · Hold Shift / Ctrl for more controls"),
                    free));
        } else {
            lines.add(
                camera
                    ? HologramClient.text("guide.selectionCorners", "Hold Ctrl + left: point 1 · Ctrl + right: point 2")
                    : HologramClient.text("guide.selectionCornersNormal", "Left: point 1 · Right: point 2"));
            lines.add(
                String.format(
                    java.util.Locale.ROOT,
                    HologramClient.text("guide.selectionStartPolygon", "%s: free polygon · Ctrl+Z: undo a point"),
                    free));
        }
        lines.add(
            camera
                ? String.format(
                    java.util.Locale.ROOT,
                    HologramClient.text("guide.selectionCameraExit", "Alt+wheel: depth · %s / Esc: normal view"),
                    HologramIsometricCamera.INSTANCE.toggleLabel())
                : String.format(
                    java.util.Locale.ROOT,
                    HologramClient.text(
                        "guide.selectionNormalExit",
                        "Alt+wheel: depth · %s: isometric view · Esc: cancel selection"),
                    HologramIsometricCamera.INSTANCE.toggleLabel()));
    }

    static void drawSelectionCursor(NBTTagCompound selection, ScaledResolution resolution) {
        if (HologramIsometricCamera.INSTANCE.blocksWorldInput()) return;
        Minecraft mc = Minecraft.getMinecraft();
        String message = selectionCursorText(selection);
        int x = resolution.getScaledWidth() / 2 + 12, y = resolution.getScaledHeight() / 2 + 10;
        if (HologramIsometricCamera.INSTANCE.active() && Mouse.isCreated()) {
            x = Mouse.getX() * resolution.getScaledWidth() / mc.displayWidth + 12;
            y = resolution.getScaledHeight() - Mouse.getY() * resolution.getScaledHeight() / mc.displayHeight + 10;
        }
        x = Math.max(4, Math.min(x, resolution.getScaledWidth() - mc.fontRenderer.getStringWidth(message) - 6));
        y = Math.max(4, Math.min(y, resolution.getScaledHeight() - mc.fontRenderer.FONT_HEIGHT - 4));
        mc.fontRenderer.drawStringWithShadow(message, x, y, 0x7FFFFF);
    }

    static void reserve(int x, int y, int width, int height) {
        if (width > 0 && height > 0) MiaoTopHUD.reserve(new UiRect(x, y, width, height));
    }

    static Tone tone(Phase phase) {
        if (phase == Phase.COMPLETE) return Tone.SUCCESS;
        if (phase == Phase.REFUSED) return Tone.ERROR;
        if (phase == Phase.STOPPED || phase == Phase.RECOVERY_PENDING) return Tone.WARNING;
        return Tone.TITLE;
    }

    static void draw(List<String> messages, ScaledResolution screen, String placement, Phase phase) {
        boolean active = HologramClient.worldStage() != HologramWorldFlow.Stage.WORKSPACE
            || HologramCutClient.INSTANCE.active()
            || HologramIsoSite.ownsGuide()
            || HologramIsometricCamera.INSTANCE.active()
            || phase == Phase.ACTIVE;
        Priority priority = active ? Priority.ACTIVE : placement.isEmpty() ? Priority.TOOL : Priority.RESULT;
        offer(messages, placement, tone(phase), priority);
        drawNavigation(Minecraft.getMinecraft().fontRenderer, screen);
    }

    private static void drawDock(List<String> messages, ScaledResolution screen) {
        offer(messages, HologramIsoSite.result(), tone(HologramIsoSite.resultPhase()), Priority.ACTIVE);
        if (!HologramDock.INSTANCE.showingTip()) drawNavigation(Minecraft.getMinecraft().fontRenderer, screen);
    }

    static void offer(List<String> messages, String result, Tone tone, Priority priority) {
        if (messages.isEmpty() && result.isEmpty()) return;
        // The world list is mutable and reused. Compare to a detached snapshot, never its identity.
        if (!messages.equals(previous) || !result.equals(previousResult) || tone != previousTone) {
            var builder = MiaoTopHUD.card()
                .status(tone, result);
            for (String line : messages) builder.line(line);
            card = builder.build();
            previous = new ArrayList<>(messages);
            previousResult = result;
            previousTone = tone;
        }
        HUD.offer(priority, card, NONE);
    }
}
