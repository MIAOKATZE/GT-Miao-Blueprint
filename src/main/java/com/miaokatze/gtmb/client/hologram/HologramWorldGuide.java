// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.client.hologram;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.ScaledResolution;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.MovingObjectPosition;

import org.lwjgl.input.Mouse;
import org.lwjgl.opengl.GL11;

import cpw.mods.fml.common.Loader;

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

    private static RenderWitness lastRenderWitness;

    private static final Pattern KEYS = Pattern.compile(
        "Ctrl\\s*\\+\\s*(?:Shift\\s*\\+\\s*G|G|left-click|左[键鍵])|Shift\\s*\\+\\s*(?:click|点击|點擊)"
            + "|(?:Ctrl\\s*\\+\\s*Shift|Shift\\s*\\+\\s*Alt|Shift|Alt)\\s*\\+\\s*(?:right-click|right|右击|右键|右鍵)"
            + "|Ctrl\\s*\\+\\s*Shift|Ctrl\\s*\\+\\s*[ZYR]|Alt\\s*\\+\\s*(?:Up/Down|上下|滚轮|scroll)"
            + "|Shift(?:\\s*\\+\\s*(?:右击|右键|右鍵)|-right-click)|Alt-right-click"
            + "|Left/right|[Rr]ight-click|左键|右键|右鍵|右击|方向键|Arrows|\\b(?:Ctrl|Shift|Alt|Esc|Delete|B|V|R)\\b");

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
            draw(placementGuide(face, hint, screen), screen, true);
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
        if (!status.isEmpty()) draw(java.util.Collections.singletonList(status), screen, true);
        else drawNavigation(Minecraft.getMinecraft().fontRenderer, screen);
    }

    private static final HologramProjectionHud measurement = new HologramProjectionHud();
    private static HologramProjectionHud.Size size;
    private static List<String> guideRows, paintedSource, paintedRows;
    private static FontRenderer paintedFont;
    private static int paintedWidth, shownCompleted;
    private static boolean shownCompact;
    private static String shownHint, shownKey, shownLanguage;

    static void clearPlacementGuide() {
        measurement.changed(null, null, null, null, null);
        guideRows = paintedSource = paintedRows = null;
        paintedFont = null;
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

    static void clearRenderWitness() {
        lastRenderWitness = null;
    }

    static RenderWitness lastRenderWitness() {
        return lastRenderWitness;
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
        lines.add(selectionCursorText(selection));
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

    static void draw(List<String> messages, ScaledResolution resolution) {
        draw(messages, resolution, false);
    }

    private static void draw(List<String> messages, ScaledResolution resolution, boolean docked) {
        Minecraft mc = Minecraft.getMinecraft();
        FontRenderer font = mc.fontRenderer;
        List<String> rows;
        int width;
        if (docked && paintedSource == messages && paintedFont == font) {
            rows = paintedRows;
            width = paintedWidth;
        } else {
            rows = new ArrayList<>();
            if (!docked && HologramClient.projectorWorld()) {
                HologramCutInput.Mode mode = HologramCutClient.INSTANCE.mode();
                String key = mode == HologramCutInput.Mode.CUT ? "mode"
                    : mode == HologramCutInput.Mode.DEMOLITION ? "demolition" : "blueprint";
                String color = mode == HologramCutInput.Mode.DEMOLITION ? "\u00a7c"
                    : mode == HologramCutInput.Mode.CUT ? "\u00a7e" : "\u00a7b";
                rows.add(
                    color + String.format(
                        java.util.Locale.ROOT,
                        HologramCutClient.text("currentMode"),
                        HologramCutClient.text(key)));
            }
            for (int i = 0; i < messages.size(); i++) {
                String styled = highlight(messages.get(i), i == 0 ? "\u00a7b" : "\u00a77");
                rows.add(styled);
            }
            if (rows.isEmpty()) return;
            width = 0;
            for (String row : rows) width = Math.max(width, font.getStringWidth(row));
            if (docked) {
                paintedSource = messages;
                paintedFont = font;
                paintedRows = rows;
                paintedWidth = width;
            }
        }
        // Match GTSWN's TerminalBaubleController top hint card, including its fit-to-width/height font scale.
        int inset = docked ? 0 : HologramFieldScreen.insetRight();
        int right = resolution.getScaledWidth() - (inset > 0 ? Math.min(100, resolution.getScaledWidth() / 6) : 0);
        int availableWidth = Math.max(1, right - inset - 16);
        int availableHeight = Math.max(20, resolution.getScaledHeight() / 3);
        float scale = Math.min(1, availableWidth / (float) (width + 20));
        scale = Math.min(scale, availableHeight / (float) (rows.size() * 11 + 12));
        // Leave room for Waila's standard top block tooltip without linking its optional renderer.
        boolean blockTooltip = Loader.isModLoaded("Waila") && mc.objectMouseOver != null
            && mc.objectMouseOver.typeOfHit == MovingObjectPosition.MovingObjectType.BLOCK;
        int top = blockTooltip ? 40 : 8;
        int center = (inset + right) / 2;
        int drawnWidth = (int) Math.ceil((width + 16) * scale);
        int drawnHeight = (int) Math.ceil((rows.size() * 11 + 6) * scale);
        boolean navigation = !docked || !HologramDock.INSTANCE.showingTip();
        if (docked) {
            var dock = HologramDock.INSTANCE;
            // Reserve the bottom navigation strip. Prefer the top beside the dock, then below it.
            int bottom = resolution.getScaledHeight();
            if (bottom - 54 >= 100) bottom -= 60;
            int dx = dock.x(), dy = dock.y(), dw = dock.face()
                .width(), dh = dock.shownHeight();
            if (dock.showingTip() && dock.face().collapsed) {
                // The folded-tab tooltip can sit on either side, just above or just below it.
                dx = 0;
                dw = resolution.getScaledWidth();
                dy -= 24;
                dh += 48;
            }
            int[] box = HologramDockGuideBox
                .place(resolution.getScaledWidth(), bottom, drawnWidth, drawnHeight, top, dx, dy, dw, dh);
            if (box == null && !dock.showingTip()) {
                // A tall, expanded sidebar can leave no room underneath. Fit beside it instead.
                int beside = Math.max(dx - 8, resolution.getScaledWidth() - dx - dw - 8);
                float sideScale = Math.min(scale, beside / (float) (width + 16));
                if (sideScale >= 0.65F && sideScale < scale) {
                    scale = sideScale;
                    drawnWidth = (int) Math.ceil((width + 16) * scale);
                    drawnHeight = (int) Math.ceil((rows.size() * 11 + 6) * scale);
                    box = HologramDockGuideBox
                        .place(resolution.getScaledWidth(), bottom, drawnWidth, drawnHeight, top, dx, dy, dw, dh);
                }
            }
            if (box == null && bottom != resolution.getScaledHeight()) {
                // On short screens, the next action takes priority over the decorative navigation strip.
                box = HologramDockGuideBox.place(
                    resolution.getScaledWidth(),
                    resolution.getScaledHeight(),
                    drawnWidth,
                    drawnHeight,
                    top,
                    dx,
                    dy,
                    dw,
                    dh);
                if (box != null) navigation = false;
            }
            if (box == null) {
                if (messages == guideRows && messages.size() > 2) draw(messages.subList(0, 2), resolution, true);
                else if (navigation) drawNavigation(font, resolution);
                return;
            }
            // Keep dimensions visible while hovering the layout row. Suppress only a conflicting tooltip band.
            if (dock.showingTip() && !dock.face().collapsed
                && box[1] < dock.face().tooltipTop + 21
                && box[1] + drawnHeight > dock.face().tooltipTop) return;
            center = box[0] + drawnWidth / 2;
            top = box[1];
        }
        GL11.glPushAttrib(GL11.GL_ALL_ATTRIB_BITS);
        GL11.glPushMatrix();
        try {
            if (navigation) drawNavigation(font, resolution);
            GL11.glTranslatef(center, top, 0);
            GL11.glScalef(scale, scale, 1);
            GL11.glDisable(GL11.GL_DEPTH_TEST);
            GL11.glEnable(GL11.GL_BLEND);
            GL11.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
            int half = (width + 16) / 2;
            Gui.drawRect(-half, 0, half, rows.size() * 11 + 6, 0x99000000);
            for (int i = 0; i < rows.size(); i++) {
                String row = rows.get(i);
                font.drawStringWithShadow(row, -font.getStringWidth(row) / 2, 4 + i * 11, 0xFFFFFF);
            }
        } finally {
            GL11.glPopMatrix();
            GL11.glPopAttrib();
        }
        lastRenderWitness = new RenderWitness(center, top, drawnWidth, drawnHeight, rows);
    }

    static String highlight(String message, String baseColor) {
        Matcher matcher = KEYS.matcher(message);
        StringBuffer highlighted = new StringBuffer();
        while (matcher.find()) matcher.appendReplacement(
            highlighted,
            Matcher.quoteReplacement("\u00a7e" + matcher.group() + "\u00a7r" + baseColor));
        matcher.appendTail(highlighted);
        return baseColor + highlighted;
    }
}
